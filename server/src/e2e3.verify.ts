// Replay the frozen vectors the way a SECOND implementation must.
//
//   npx tsc && node dist/e2e3.verify.js
//
// Loads only what the JSON file contains — no shared state with the generator —
// imports the private keys, rebuilds Bob's session from the handshake, and
// decrypts every message including the two from the chain that the reply
// superseded. If this passes, the vectors are sufficient for Android to be
// written against them. If it fails, the vectors are incomplete and would have
// sent someone on a multi-day debugging expedition.

import fs from 'fs';
import path from 'path';
import {
  receiveSession, ratchetDecrypt, parseEnvelope, openEnvelope, safetyNumber, unb64,
  verifyPqPreKey, pqPublicFromSeed, b64, paddedSize,
  decryptMessage, errorCode, E2E3_IDENTITY_MISMATCH, E2E3_IDENTITY_UNKNOWN,
  type E2E3Store, type SessionState,
  type Identity, type MessageHeader,
} from './e2e3';
import vm from 'vm';

vm.runInThisContext(fs.readFileSync(path.join(__dirname, '..', 'public', 'web', 'mlkem.js'), 'utf8'));

const subtle = (globalThis as any).crypto.subtle as SubtleCrypto;

const importDhPriv = (b64s: string) => subtle.importKey(
  'pkcs8', unb64(b64s) as BufferSource, { name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
const importDhPub = (b64s: string) => subtle.importKey(
  'raw', unb64(b64s) as BufferSource, { name: 'ECDH', namedCurve: 'P-256' }, true, []);
const importSignPriv = (b64s: string) => subtle.importKey(
  'pkcs8', unb64(b64s) as BufferSource, { name: 'ECDSA', namedCurve: 'P-256' }, true, ['sign']);
const importSignPub = (b64s: string) => subtle.importKey(
  'raw', unb64(b64s) as BufferSource, { name: 'ECDSA', namedCurve: 'P-256' }, true, ['verify']);

let pass = 0, fail = 0;
const check = (name: string, ok: boolean, detail = '') => {
  if (ok) { pass++; console.log('  PASS  ' + name); }
  else { fail++; console.log('  FAIL  ' + name + (detail ? '  — ' + detail : '')); }
};

async function main(): Promise<void> {
  const file = path.join(__dirname, '..', 'src', 'e2e3-vectors.json');
  const v = JSON.parse(fs.readFileSync(file, 'utf8'));
  console.log('\nE2E3 vector replay — ' + v.protocol + ' / ' + v.curve + '\n');

  // Rebuild Bob purely from the file.
  const bob: Identity = {
    sign: {
      publicKey: await importSignPub(v.bob.identitySignPub),
      privateKey: await importSignPriv(v.bob.identitySignPriv),
    } as CryptoKeyPair,
    dh: {
      publicKey: await importDhPub(v.bob.identityDhPub),
      privateKey: await importDhPriv(v.bob.identityDhPriv),
    } as CryptoKeyPair,
  };
  const bobSpk = {
    publicKey: await importDhPub(v.bob.signedPreKeyPub),
    privateKey: await importDhPriv(v.bob.signedPreKeyPriv),
  } as CryptoKeyPair;
  const bobOpk = {
    publicKey: await importDhPub(v.bob.oneTimePreKeyPub),
    privateKey: await importDhPriv(v.bob.oneTimePreKeyPriv),
  } as CryptoKeyPair;

  const fromA = v.messages.filter((m: any) => m.direction === 'A->B');
  const first = fromA[0];

  const bSess = await receiveSession(bob, bobSpk, bobOpk, first.header as MessageHeader);
  check('handshake reconstructed from the vector file alone', !!bSess);

  // Decrypt in the order they were produced.
  for (let i = 0; i < fromA.length; i++) {
    const m = fromA[i];
    let got = '';
    try {
      got = await ratchetDecrypt(
        bSess, m.header as MessageHeader, unb64(m.ciphertext), unb64(m.iv));
    } catch (e: any) { got = 'THREW: ' + e.message; }
    check('message ' + (i + 1) + ' decrypts to the recorded plaintext',
      got === m.plaintext, got);
  }

  // The multi-device envelope, on the same chain, after the ratchet messages.
  const env = parseEnvelope(v.envelope.wire);
  check('envelope parses and names the sending device', !!env && env.meta.from === v.envelope.from);
  let opened = '';
  try { opened = env ? await openEnvelope(env, v.envelope.to, bSess) : ''; }
  catch (e: any) { opened = 'THREW: ' + e.message; }
  check('envelope opens to the recorded plaintext', opened === v.envelope.plaintext, opened);

  // The padded envelope, next on the same chain.
  const penv = parseEnvelope(v.paddedEnvelope.wire);
  check('padded envelope is flagged p=1', !!penv && penv.meta.p === 1);
  let popened = '';
  try { popened = penv ? await openEnvelope(penv, v.paddedEnvelope.to, bSess) : ''; }
  catch (e: any) { popened = 'THREW: ' + e.message; }
  check('padded envelope opens to the recorded plaintext', popened === v.paddedEnvelope.plaintext, popened);
  check('padded body is one bucket: 256 bytes + 16-byte tag',
    !!penv && penv.body.length === 256 + 16, String(penv && penv.body.length));
  const badSizes = (v.padding.sizes as [number, number][]).filter(([n, want]) => paddedSize(n) !== want);
  check('padding sizes match the table', badSizes.length === 0, JSON.stringify(badSizes));

  // And the safety number must be reproducible from the public keys alone.
  const sn = await safetyNumber(
    { sign: unb64(v.alice.identitySignPub), dh: unb64(v.alice.identityDhPub) },
    { sign: unb64(v.bob.identitySignPub), dh: unb64(v.bob.identityDhPub) }
  );
  check('safety number reproduces from public keys', sn === v.safetyNumber,
    sn + ' vs ' + v.safetyNumber);

  // Post-quantum: rebuild the hybrid session from the file alone.
  const pq = v.pq;
  check('ML-KEM seed reproduces the published prekey', b64(pqPublicFromSeed(unb64(pq.bobPqPreKeySeed))) === pq.bobPqPreKeyPub);
  check('ML-KEM prekey signature verifies',
    await verifyPqPreKey(unb64(v.bob.identitySignPub), pq.bobPqPreKeyId, unb64(pq.bobPqPreKeyPub), unb64(pq.bobPqPreKeySig)));
  const secret = (globalThis as any).AllineMLKEM.keygen(unb64(pq.bobPqPreKeySeed)).secretKey;
  const pqSess = await receiveSession(bob, bobSpk, null, pq.messages[0].header as MessageHeader, secret);
  for (let i = 0; i < pq.messages.length; i++) {
    const m = pq.messages[i];
    let got = '';
    try { got = await ratchetDecrypt(pqSess, m.header as MessageHeader, unb64(m.ciphertext), unb64(m.iv)); }
    catch (e: any) { got = 'THREW: ' + e.message; }
    check('hybrid message ' + (i + 1) + ' decrypts', got === m.plaintext, got);
  }

  // ── The forged-identity vector: the one envelope that must NOT open ──
  // Every other check here asks "does it decrypt". This one asks "is it
  // refused", which is the property a port is most likely to miss, because
  // leaving the check out makes every other check still pass.
  {
    const f = v.forgedIdentity;
    const opks: Record<string, CryptoKeyPair | null> = { [v.bob.oneTimePreKeyId]: bobOpk };
    const saved: Record<string, SessionState[]> = {};
    const store: E2E3Store = {
      identity: async () => bob,
      signedPreKeys: async () => [bobSpk],
      oneTimePreKey: async (id: string) => opks[id] || null,
      deleteOneTimePreKey: async (id: string) => { delete opks[id]; },
      load: async (peer: string) => saved[peer] || [],
      save: async (peer: string, states: SessionState[]) => { saved[peer] = states; },
    };

    let code: string | null = null, got = '';
    try {
      got = await decryptMessage(
        store, f.recipientDeviceId, f.senderUsername, f.wire, { dh: f.expectedIdentityDh });
    } catch (e) { code = errorCode(e); }
    check('forged handshake is refused', code === E2E3_IDENTITY_MISMATCH,
      code === null ? 'DECRYPTED: ' + got : String(code));
    check('the forged sender gets no stored session', Object.keys(saved).length === 0,
      Object.keys(saved).join(','));
    check('the refusal consumed no one-time prekey', Object.keys(opks).length === 1,
      Object.keys(opks).join(','));

    // No expected identity at all is a DIFFERENT, retryable refusal, so a
    // caller can tell "sync the key log and retry" from "this is an attack".
    let code2: string | null = null;
    try { await decryptMessage(store, f.recipientDeviceId, f.senderUsername, f.wire, null); }
    catch (e) { code2 = errorCode(e); }
    check('an unknown identity is a distinct, retryable refusal',
      code2 === E2E3_IDENTITY_UNKNOWN, String(code2));
    check('nothing was consumed while the identity was unknown',
      Object.keys(opks).length === 1 && Object.keys(saved).length === 0);
  }

  console.log('\n' + pass + ' passed, ' + fail + ' failed');
  console.log(fail === 0
    ? '\n=> vectors are self-sufficient; Android can be written against them\n'
    : '\n=> vectors are INCOMPLETE — fix before starting a second implementation\n');
  if (fail > 0) process.exit(1);
}

main().catch((e) => { console.error('REPLAY CRASHED:', e); process.exit(1); });
