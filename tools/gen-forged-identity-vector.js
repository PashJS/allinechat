// Append the forged-identity vector to server/src/e2e3-vectors.json.
//
//   node tools/gen-forged-identity-vector.js
//
// APPEND-ONLY. The v1 sections are read and written back untouched; this script
// only adds (or replaces) the "forgedIdentity" section. It exists as its own
// script, not a block in e2e3.vectors.ts, precisely so that producing this
// vector can never regenerate — and so invalidate — the frozen v1 keys.
//
// What the vector is: Mallory runs a REAL handshake against Bob's prekeys from
// this file, then puts Alice's device id on the envelope. Every byte of it is
// cryptographically valid, so an implementation that does not check the
// handshake identity against the key log will happily decrypt it and promote
// the forged session. A conforming implementation must refuse it, consume no
// one-time prekey, and save no session.
const fs = require('fs');
const path = require('path');
const E = require('../server/dist/e2e3.js');

const subtle = globalThis.crypto.subtle;
const file = path.join(__dirname, '..', 'server', 'src', 'e2e3-vectors.json');

const impDhPub = (s) => subtle.importKey('raw', E.unb64(s), { name: 'ECDH', namedCurve: 'P-256' }, true, []);
const impDhPriv = (s) => subtle.importKey('pkcs8', E.unb64(s), { name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
const impSignPub = (s) => subtle.importKey('raw', E.unb64(s), { name: 'ECDSA', namedCurve: 'P-256' }, true, ['verify']);
const impSignPriv = (s) => subtle.importKey('pkcs8', E.unb64(s), { name: 'ECDSA', namedCurve: 'P-256' }, true, ['sign']);

async function main() {
  const v = JSON.parse(fs.readFileSync(file, 'utf8'));

  // Bob, exactly as the file states him.
  const bob = {
    sign: { publicKey: await impSignPub(v.bob.identitySignPub), privateKey: await impSignPriv(v.bob.identitySignPriv) },
    dh: { publicKey: await impDhPub(v.bob.identityDhPub), privateKey: await impDhPriv(v.bob.identityDhPriv) },
  };
  const bobSpk = {
    publicKey: await impDhPub(v.bob.signedPreKeyPub), privateKey: await impDhPriv(v.bob.signedPreKeyPriv),
  };
  // No one-time prekey: the forged handshake must not touch the one v1 uses.
  const bobBundle = {
    identitySignPub: E.unb64(v.bob.identitySignPub),
    identityDhPub: E.unb64(v.bob.identityDhPub),
    signedPreKeyPub: E.unb64(v.bob.signedPreKeyPub),
    signedPreKeySig: E.unb64(v.bob.signedPreKeySig),
  };

  const mallory = await E.generateIdentity(true);
  const { session, header } = await E.initiateSession(mallory, bobBundle);
  const wire = await E.sealEnvelope('A', [{ deviceId: 'B', session, handshake: header }],
    'I am Alice', undefined, false);

  // Prove the vector bites: without the identity check this DOES open.
  const parsed = E.parseEnvelope(wire);
  const bSess = await E.receiveSession(bob, bobSpk, null, parsed.meta.to.B.h);
  const opened = await E.openEnvelope(parsed, 'B', bSess);
  if (opened !== 'I am Alice') throw new Error('forged envelope does not open — vector would not test anything');
  if (parsed.meta.from !== 'A') throw new Error('forged envelope does not claim Alice’s device');

  v.forgedIdentity = {
    senderUsername: 'alice',
    from: 'A',
    recipientDeviceId: 'B',
    wire,
    // What the key log states for alice/A — the value a receiver must compare
    // the handshake's ik against. It is alice.identityDhPub above, repeated
    // here so this section stands alone.
    expectedIdentityDh: v.alice.identityDhPub,
    // Who actually sent it. This is the ik inside the handshake.
    actualIdentityDh: E.b64(new Uint8Array(await subtle.exportKey('raw', mallory.dh.publicKey))),
    plaintextIfWronglyAccepted: 'I am Alice',
    expect: 'refuse',
    note:
      'Mallory handshakes to Bob with his own identity but labels the envelope ' +
      'alice/A. The ciphertext is entirely valid, so an implementation without ' +
      'a sender-identity check decrypts it to plaintextIfWronglyAccepted and ' +
      'promotes the forged session. Decrypting this envelope as alice/A with ' +
      'expectedIdentityDh in hand MUST fail, with no one-time prekey consumed ' +
      'and no session stored. Given no expected identity at all, it must fail ' +
      'with a DISTINCT, retryable error (E2E3_IDENTITY_UNKNOWN) rather than the ' +
      'mismatch error, so a caller can tell "sync the key log" from "attack". ' +
      'Uses no one-time prekey, so it is independent of the v1 messages.',
  };

  fs.writeFileSync(file, JSON.stringify(v, null, 2) + '\n');
  console.log('forgedIdentity vector written to ' + file);
}
main().catch((e) => { console.error(e); process.exit(1); });
