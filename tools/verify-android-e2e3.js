// Android → web: open, with the TypeScript reference core, the envelopes the
// Kotlin port sealed in E2E3ProtocolTest.writeEnvelopeForWeb.
//
//   gradlew :app:testDebugUnitTest --tests com.alline.chat.E2E3ProtocolTest
//   node tools/verify-android-e2e3.js
//
// The recipient is the vector "bob", rebuilt from server/src/e2e3-vectors.json.

const fs = require('fs');
const path = require('path');
const E = require(path.join(__dirname, '..', 'server', 'dist', 'e2e3.js'));
// ML-KEM for post-quantum outputs: the same vendored file the web runs.
require('vm').runInThisContext(fs.readFileSync(path.join(__dirname, '..', 'server', 'public', 'web', 'mlkem.js'), 'utf8'));

const subtle = globalThis.crypto.subtle;
const v = JSON.parse(fs.readFileSync(path.join(__dirname, '..', 'server', 'src', 'e2e3-vectors.json'), 'utf8'));
// Android's output by default; pass a path for another client's (iOS: ios/build/e2e3-ios-out.json).
const outFile = process.argv[2] ? path.resolve(process.argv[2]) : path.join(__dirname, '..', 'app', 'build', 'e2e3-android-out.json');
const out = JSON.parse(fs.readFileSync(outFile, 'utf8'));

const imp = (fmt, b, alg, usages) => subtle.importKey(fmt, E.unb64(b), alg, true, usages);
const DH = { name: 'ECDH', namedCurve: 'P-256' };
const SIG = { name: 'ECDSA', namedCurve: 'P-256' };

(async () => {
  const bob = {
    sign: { publicKey: await imp('raw', v.bob.identitySignPub, SIG, ['verify']), privateKey: await imp('pkcs8', v.bob.identitySignPriv, SIG, ['sign']) },
    dh: { publicKey: await imp('raw', v.bob.identityDhPub, DH, []), privateKey: await imp('pkcs8', v.bob.identityDhPriv, DH, ['deriveBits']) },
  };
  const spk = { publicKey: await imp('raw', v.bob.signedPreKeyPub, DH, []), privateKey: await imp('pkcs8', v.bob.signedPreKeyPriv, DH, ['deriveBits']) };
  const opk = { publicKey: await imp('raw', v.bob.oneTimePreKeyPub, DH, []), privateKey: await imp('pkcs8', v.bob.oneTimePreKeyPriv, DH, ['deriveBits']) };

  let pass = 0, fail = 0;
  let session = null;
  for (const m of out.messages) {
    const p = E.parseEnvelope(m.wire);
    let got;
    try {
      if (!session) {
        const h = p.meta.to[out.to].h;
        if (h.ik !== out.carolIdentityDhPub) throw new Error('handshake ik is not the sender identity');
        // Hybrid outputs were sealed to the vector ML-KEM prekey (and no one-time EC key).
        const pqSecret = h.kc ? globalThis.AllineMLKEM.keygen(E.unb64(v.pq.bobPqPreKeySeed)).secretKey : null;
        if (out.pq && !h.kc) throw new Error('expected a post-quantum handshake');
        session = await E.receiveSession(bob, spk, h.ok ? opk : null, h, pqSecret);
      }
      got = await E.openEnvelope(p, out.to, session);
    } catch (e) { got = 'THREW: ' + e.message; }
    if (got === m.plaintext) { pass++; console.log('  PASS  ' + JSON.stringify(m.plaintext)); }
    else { fail++; console.log('  FAIL  ' + JSON.stringify(m.plaintext) + ' — got ' + got); }
  }
  console.log('\n' + pass + ' passed, ' + fail + ' failed (' + path.basename(outFile) + ' → web)');
  if (fail) process.exit(1);
})().catch((e) => { console.error('CRASHED', e); process.exit(1); });
