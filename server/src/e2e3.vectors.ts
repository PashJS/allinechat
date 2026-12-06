// Frozen test vectors for E2E3.
//
//   npx tsc && node dist/e2e3.vectors.js > src/e2e3-vectors.json
//
// The Android implementation is written against THIS FILE, not against the
// spec prose. A second implementation derived from a written description will
// agree with the first on the happy path and disagree somewhere in the
// out-of-order handling, which is precisely the failure you discover in
// production and cannot debug from a crash report.
//
// Every private key here is generated fresh and thrown away; they exist only
// so a second implementation can reproduce the exact bytes.

import {
  generateIdentity, generateSignedPreKey, generateDhKeyPair,
  initiateSession, receiveSession, ratchetEncrypt, ratchetDecrypt,
  sealEnvelope, safetyNumber, b64, paddedSize, type PreKeyBundle,
  generatePqPreKey,
} from './e2e3';
import fs from 'fs';
import path from 'path';
import vm from 'vm';

// ML-KEM: the SAME vendored file the web page loads.
vm.runInThisContext(fs.readFileSync(path.join(__dirname, '..', 'public', 'web', 'mlkem.js'), 'utf8'));

const subtle = (globalThis as any).crypto.subtle as SubtleCrypto;
const rawPub = async (k: CryptoKey) => b64(new Uint8Array(await subtle.exportKey('raw', k)));
const pkcs8 = async (k: CryptoKey) => b64(new Uint8Array(await subtle.exportKey('pkcs8', k)));

async function main(): Promise<void> {
  const alice = await generateIdentity(true);
  const bob = await generateIdentity(true);
  const bobSpk = await generateSignedPreKey(bob, true);
  const bobOpk = await generateDhKeyPair(true);

  const bundle: PreKeyBundle = {
    identitySignPub: new Uint8Array(await subtle.exportKey('raw', bob.sign.publicKey)),
    identityDhPub: new Uint8Array(await subtle.exportKey('raw', bob.dh.publicKey)),
    signedPreKeyPub: new Uint8Array(await subtle.exportKey('raw', bobSpk.keyPair.publicKey)),
    signedPreKeySig: bobSpk.signature,
    oneTimePreKeyPub: new Uint8Array(await subtle.exportKey('raw', bobOpk.publicKey)),
    oneTimePreKeyId: 'opk-vector-1',
  };

  const { session: aSess, header: handshake } = await initiateSession(alice, bundle);

  // A conversation with the awkward shapes in it: a reply that rotates the
  // ratchet, and a message that arrives after the rotation from the old chain.
  const messages: any[] = [];
  const plaintexts = [
    'first message of the session',
    'second, same chain',
    'third, still the same chain',
  ];

  const sent: any[] = [];
  for (let i = 0; i < plaintexts.length; i++) {
    const extra = i === 0 ? handshake : {};
    const m = await ratchetEncrypt(aSess, plaintexts[i], extra);
    sent.push(m);
    messages.push({
      direction: 'A->B',
      plaintext: plaintexts[i],
      header: m.header,
      ciphertext: b64(m.ciphertext),
      iv: b64(m.iv),
    });
  }

  // One full envelope on the same chain (n = 3), exercising the multi-device
  // wrapper: body sealed once under a random key, that key sealed per device.
  const envelopeVector = await sealEnvelope(
    'alice-device-1',
    [{ deviceId: 'bob-device-1', session: aSess }],
    'sealed in a multi-device envelope',
    undefined,
    false // the older, unpadded format — still has to open
  );
  // ...and the current, padded format right after it (n = 4).
  const paddedPlain = 'padded: Բարեւ — ok ✓';
  const paddedVector = await sealEnvelope(
    'alice-device-1',
    [{ deviceId: 'bob-device-1', session: aSess }],
    paddedPlain
  );

  // Bob establishes and reads the first, then replies (rotating the ratchet).
  const bSess = await receiveSession(bob, bobSpk.keyPair, bobOpk, sent[0].header);
  await ratchetDecrypt(bSess, sent[0].header, sent[0].ciphertext, sent[0].iv);

  const reply = await ratchetEncrypt(bSess, 'bob replies, rotating the ratchet');
  messages.push({
    direction: 'B->A',
    plaintext: 'bob replies, rotating the ratchet',
    header: reply.header,
    ciphertext: b64(reply.ciphertext),
    iv: b64(reply.iv),
  });

  // ── Post-quantum: a separate hybrid session to the same Bob ──
  // Bob's ML-KEM prekey is given as its 64-byte seed. A second implementation
  // must: derive the public key from the seed (and match pqPreKeyPub), verify
  // the prekey signature, rebuild Bob's session from the first header (which
  // carries kid + kc), and decrypt both messages.
  const bobPq = await generatePqPreKey(bob, 'pq-vector-1');
  const pqBundle: PreKeyBundle = {
    identitySignPub: bundle.identitySignPub,
    identityDhPub: bundle.identityDhPub,
    signedPreKeyPub: bundle.signedPreKeyPub,
    signedPreKeySig: bundle.signedPreKeySig,
    pqPreKeyPub: bobPq.pub, pqPreKeyId: bobPq.id, pqPreKeySig: bobPq.sig,
  };
  const { session: pqSess, header: pqHandshake } = await initiateSession(alice, pqBundle);
  const pqMessages: any[] = [];
  for (const [i, text] of ['post-quantum hello', 'still hybrid, same chain'].entries()) {
    const m = await ratchetEncrypt(pqSess, text, i === 0 ? pqHandshake : {});
    pqMessages.push({ plaintext: text, header: m.header, ciphertext: b64(m.ciphertext), iv: b64(m.iv) });
  }

  const vectors = {
    version: 1,
    protocol: 'AllineE2E3',
    curve: 'P-256',
    kdf: 'HKDF-SHA256',
    aead: 'AES-256-GCM',
    note:
      'Given these keys, a conforming implementation must decrypt every A->B ' +
      'message below in order — including the envelope, which sits at n=3 on ' +
      'the same chain — and reproduce the safety number from public keys ' +
      'alone. Ciphertext is not byte-reproducible: IVs are random by design.',
    info_strings: {
      root: 'AllineE2E3 v1 root',
      chain: 'AllineE2E3 v1 chain',
    },
    alice: {
      identitySignPub: await rawPub(alice.sign.publicKey),
      identitySignPriv: await pkcs8(alice.sign.privateKey),
      identityDhPub: await rawPub(alice.dh.publicKey),
      identityDhPriv: await pkcs8(alice.dh.privateKey),
    },
    bob: {
      identitySignPub: await rawPub(bob.sign.publicKey),
      identitySignPriv: await pkcs8(bob.sign.privateKey),
      identityDhPub: await rawPub(bob.dh.publicKey),
      identityDhPriv: await pkcs8(bob.dh.privateKey),
      signedPreKeyPub: await rawPub(bobSpk.keyPair.publicKey),
      signedPreKeyPriv: await pkcs8(bobSpk.keyPair.privateKey),
      signedPreKeySig: b64(bobSpk.signature),
      oneTimePreKeyId: 'opk-vector-1',
      oneTimePreKeyPub: await rawPub(bobOpk.publicKey),
      oneTimePreKeyPriv: await pkcs8(bobOpk.privateKey),
    },
    envelope: {
      from: 'alice-device-1',
      to: 'bob-device-1',
      plaintext: 'sealed in a multi-device envelope',
      wire: envelopeVector,
      note: 'Decrypt after the three A->B messages, on the same session. Unpadded (no "p" in meta): body AAD "AllineE2E3 body|" + from.',
    },
    paddedEnvelope: {
      from: 'alice-device-1',
      to: 'bob-device-1',
      plaintext: paddedPlain,
      wire: paddedVector,
      note: 'Decrypt after "envelope", on the same session (n=4). meta.p = 1: body AAD is "AllineE2E3 padded body|" + from, ' +
        'and the decrypted body is [4-byte BE length][UTF-8 plaintext][zeros] of exactly paddedSize(4 + length) bytes.',
    },
    padding: {
      rule: 'n <= 256 -> 256; n <= 4096 -> next power of two; else Padme: e = floor(log2 n), s = floor(log2 e) + 1, ' +
        'm = 2^(e - s); round n up to a multiple of m. n = 4 + plaintext length. Filler must be zeros.',
      sizes: [1, 4, 255, 256, 257, 300, 512, 513, 1000, 2049, 4096, 4097, 5000, 8191, 8192, 8193, 65537, 1000000]
        .map((n) => [n, paddedSize(n)]),
    },
    pq: {
      kem: 'ML-KEM-768 (FIPS 203)',
      info_root: 'AllineE2E3 v1 root pq',
      note: 'Hybrid X3DH: root = HKDF(DH1||DH2||DH3||ML-KEM shared secret, 0^32, info_root). No DH4 in this vector. ' +
        'The prekey signature is ECDSA-P256-SHA256 (raw r||s) by bob.identitySign over "AllineE2E3 v1 pqkem|" + id + "|" || pub.',
      bobPqPreKeyId: bobPq.id,
      bobPqPreKeySeed: b64(bobPq.seed),
      bobPqPreKeyPub: b64(bobPq.pub),
      bobPqPreKeySig: b64(bobPq.sig),
      messages: pqMessages,
    },
    safetyNumber: await safetyNumber(
      {
        sign: new Uint8Array(await subtle.exportKey('raw', alice.sign.publicKey)),
        dh: new Uint8Array(await subtle.exportKey('raw', alice.dh.publicKey)),
      },
      {
        sign: new Uint8Array(await subtle.exportKey('raw', bob.sign.publicKey)),
        dh: new Uint8Array(await subtle.exportKey('raw', bob.dh.publicKey)),
      }
    ),
    messages,
  };

  console.log(JSON.stringify(vectors, null, 2));
}

main().catch((e) => { console.error(e); process.exit(1); });
