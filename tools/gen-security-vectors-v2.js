// Append the v2 (60-digit) security-code vectors to server/src/security-code-vectors.json.
//
//   node tools/gen-security-vectors-v2.js
//
// APPEND-ONLY: every v1 field is read and written back untouched; this only
// adds (or replaces) the "v2" section. It is computed from the SAME frozen
// fingerprints as v1, so a port that matches v1 and v2 agrees on both.
const fs = require('fs');
const path = require('path');
const E = require('../server/dist/e2e3.js');

const file = path.join(__dirname, '..', 'server', 'src', 'security-code-vectors.json');

(async () => {
  const v = JSON.parse(fs.readFileSync(file, 'utf8'));
  const A = v.alice.username, B = v.bob.username;
  const code = await E.securityCodeV2(A, v.aliceFingerprint, B, v.bobFingerprint);
  const swapped = await E.securityCodeV2(B, v.bobFingerprint, A, v.aliceFingerprint);
  if (code !== swapped) throw new Error('v2 code is not symmetric');
  const withExtra = await E.securityCodeV2(A, v.aliceWithExtraDevice, B, v.bobFingerprint);
  const halves = (c) => [c.slice(0, 30), c.slice(30)];
  const changed = halves(code).filter((h, i) => h !== halves(withExtra)[i]).length;
  if (changed !== 1) throw new Error('an extra device changed ' + changed + ' halves, expected exactly 1');
  v.v2 = {
    note:
      '60 digits: 30 per account, halves ordered by lowercase username. Each 5-digit block ' +
      'is 40 bits of SHA-256("AllineSafety v2|" + fingerprint) mod 100000. Same inputs ' +
      'as v1 above. codeWithExtraDevice must differ from code in exactly ONE half.',
    code,
    codeWithExtraDevice: withExtra,
    qr: E.securityQr('Alice', 'bob', code),
  };
  fs.writeFileSync(file, JSON.stringify(v, null, 2) + '\n');
  console.log('v2 vectors written:', code.length, 'digits');
})().catch((e) => { console.error(e); process.exit(1); });
