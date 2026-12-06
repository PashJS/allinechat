// Frozen inputs → the reference security code, for the other implementations.
//
//   cd server && npx tsc && cd .. && node tools/gen-security-vectors.js
//
// Inputs are fixed strings (no randomness), so this file only changes if the
// algorithm does — which would change every user's code, and must be deliberate.

const fs = require('fs');
const path = require('path');
const E = require(path.join(__dirname, '..', 'server', 'dist', 'e2e3.js'));

const alice = {
  username: 'Alice',
  // Deliberately unsorted, and mixing an E2E2-only device with E2E3 ones.
  devices: [
    { deviceId: 'b7c1-web', publicKey: 'MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAalice/web+key==', ikSign: 'BAliceWebSign/+=', ikDh: 'BAliceWebDh/+=' },
    { deviceId: '0a1f-phone', publicKey: 'MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAalice/phone+key==', ikSign: 'BAlicePhoneSign=', ikDh: 'BAlicePhoneDh=' },
    { deviceId: '9e2b-old-tablet', publicKey: 'MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAalice/tablet==' },
  ],
};
const bob = {
  username: 'bob',
  devices: [
    { deviceId: 'ffee-desktop', publicKey: 'MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAbob/desk==' },
    { deviceId: '1234-phone', publicKey: 'MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAbob/phone==', ikSign: 'BBobSign==', ikDh: 'BBobDh==' },
  ],
};

(async () => {
  const fpA = await E.accountFingerprint(alice.username, alice.devices);
  const fpB = await E.accountFingerprint(bob.username, bob.devices);
  const code = await E.securityCode(fpA, fpB);
  // Same set, different order → same fingerprint.
  const fpA2 = await E.accountFingerprint('ALICE', alice.devices.slice().reverse());
  if (fpA2 !== fpA) throw new Error('fingerprint depends on order or case');
  if (code !== await E.securityCode(fpB, fpA)) throw new Error('code is not symmetric');

  // One added device must change it.
  const fpAplus = await E.accountFingerprint(alice.username, alice.devices.concat([{ deviceId: 'evil', publicKey: 'X' }]));
  const out = {
    note: 'Account fingerprint + 30-digit security code. Inputs are fixed; outputs must match exactly on every platform.',
    alice, bob,
    aliceFingerprint: fpA,
    bobFingerprint: fpB,
    code,
    aliceWithExtraDevice: fpAplus,
    codeWithExtraDevice: await E.securityCode(fpAplus, fpB),
    qr: E.securityQr(alice.username, bob.username, code),
  };
  const file = path.join(__dirname, '..', 'server', 'src', 'security-code-vectors.json');
  fs.writeFileSync(file, JSON.stringify(out, null, 2) + '\n');
  console.log('wrote ' + path.relative(process.cwd(), file) + '  code ' + code.replace(/(\d{5})/g, '$1 ').trim());
})().catch((e) => { console.error(e); process.exit(1); });
