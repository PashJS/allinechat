/**
 * Web Push conformance: reproduce RFC 8291's worked example byte-for-byte,
 * then round-trip a fresh message through a decryptor written from the RFC,
 * and check the VAPID token and the endpoint allowlist.
 *
 *   npx tsc && node dist/webpush.test.js
 */
import crypto from 'crypto';
import { encryptPayload, b64u, unb64u, vapidAuthorization, isAllowedEndpoint } from './webpush';

let passed = 0, failed = 0;
function check(name: string, ok: boolean, detail?: string) {
  if (ok) { passed++; console.log('  PASS  ' + name); }
  else { failed++; console.log('  FAIL  ' + name + (detail ? '  — ' + detail : '')); }
}

// RFC 8291 §5 / Appendix A
const RFC = {
  plaintext: 'When I grow up, I want to be a watermelon',
  asPrivate: 'yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw',
  uaPublic: 'BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4',
  uaPrivate: 'q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94',
  salt: 'DGv6ra1nlYgDCS1FRnbzlw',
  auth: 'BTBZMqHH6r4Tts7J_aSIgg',
  body:
    'DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27ml' +
    'mlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPT' +
    'pK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN',
};

/** The receiving browser's side, written independently from the RFC text. */
function decrypt(body: Buffer, uaPrivate: Buffer, uaPublic: Buffer, auth: Buffer): string {
  const salt = body.subarray(0, 16);
  const idlen = body[20];
  const asPublic = body.subarray(21, 21 + idlen);
  const ct = body.subarray(21 + idlen);
  const ecdh = crypto.createECDH('prime256v1');
  ecdh.setPrivateKey(uaPrivate);
  const secret = ecdh.computeSecret(asPublic);
  const h = (k: Buffer, d: Buffer) => crypto.createHmac('sha256', k).update(d).digest();
  const ikm = h(h(auth, secret), Buffer.concat([Buffer.from('WebPush: info\0', 'latin1'), uaPublic, asPublic, Buffer.from([1])]));
  const prk = h(salt, ikm);
  const cek = h(prk, Buffer.from('Content-Encoding: aes128gcm\0\x01', 'latin1')).subarray(0, 16);
  const nonce = h(prk, Buffer.from('Content-Encoding: nonce\0\x01', 'latin1')).subarray(0, 12);
  const d = crypto.createDecipheriv('aes-128-gcm', cek, nonce);
  d.setAuthTag(ct.subarray(ct.length - 16));
  const pt = Buffer.concat([d.update(ct.subarray(0, ct.length - 16)), d.final()]);
  if (pt[pt.length - 1] !== 2) throw new Error('missing last-record delimiter');
  return pt.subarray(0, pt.length - 1).toString('utf8');
}

console.log('Web Push conformance\n');

const out = encryptPayload(Buffer.from(RFC.plaintext), RFC.uaPublic, RFC.auth, {
  salt: unb64u(RFC.salt), asPrivate: unb64u(RFC.asPrivate),
});
check('RFC 8291 example reproduces byte-for-byte', b64u(out) === RFC.body, b64u(out));
check('the RFC body decrypts with the receiver key',
  decrypt(unb64u(RFC.body), unb64u(RFC.uaPrivate), unb64u(RFC.uaPublic), unb64u(RFC.auth)) === RFC.plaintext);

// A fresh browser subscription, a fresh message (random salt + sender key).
const ua = crypto.createECDH('prime256v1'); ua.generateKeys();
const auth = crypto.randomBytes(16);
const msg = JSON.stringify({ type: 'event', title: 'Group ✓', body: 'Picnic starts in 1 hour' });
const enc1 = encryptPayload(Buffer.from(msg), b64u(ua.getPublicKey()), b64u(auth));
const enc2 = encryptPayload(Buffer.from(msg), b64u(ua.getPublicKey()), b64u(auth));
check('a fresh message round-trips', decrypt(enc1, ua.getPrivateKey(), ua.getPublicKey(), auth) === msg);
check('two sends of the same payload differ (fresh salt + key)', !enc1.equals(enc2));
let wrongAuth = false;
try { decrypt(enc1, ua.getPrivateKey(), ua.getPublicKey(), crypto.randomBytes(16)); } catch { wrongAuth = true; }
check('the wrong auth secret cannot decrypt', wrongAuth);
let badKey = false;
try { encryptPayload(Buffer.from('x'), b64u(Buffer.alloc(65, 7)), b64u(auth)); } catch { badKey = true; }
check('an off-curve subscription key is refused', badKey);

// VAPID: ES256 over header.claims, verifiable with the advertised public key.
const { publicKey, privateKey } = crypto.generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
const jwk = publicKey.export({ format: 'jwk' }) as { x: string; y: string };
const raw = Buffer.concat([Buffer.from([4]), unb64u(jwk.x), unb64u(jwk.y)]);
const vapid = { publicKey: b64u(raw), privateKey, subject: 'mailto:support@allinechat.com' };
const header = vapidAuthorization(vapid, 'https://fcm.googleapis.com/fcm/send/abc', 1_800_000_000);
const m = /^vapid t=([^,]+), k=(.+)$/.exec(header);
check('Authorization header has the vapid t=…, k=… form', !!m && m[2] === vapid.publicKey);
if (m) {
  const [h64, c64, s64] = m[1].split('.');
  const claims = JSON.parse(unb64u(c64).toString());
  check('JWT audience is the push service origin', claims.aud === 'https://fcm.googleapis.com');
  check('JWT expires within 24 hours', claims.exp > 1_800_000_000 && claims.exp <= 1_800_000_000 + 86400);
  check('JWT subject is a contact URI', /^mailto:/.test(claims.sub));
  const ok = crypto.verify('sha256', Buffer.from(h64 + '.' + c64), { key: publicKey, dsaEncoding: 'ieee-p1363' }, unb64u(s64));
  check('JWT signature verifies (ES256, raw r||s)', ok);
}

// Allowlist: only real browser push services.
check('Chrome/Edge endpoint allowed', isAllowedEndpoint('https://fcm.googleapis.com/fcm/send/xyz'));
check('Firefox endpoint allowed', isAllowedEndpoint('https://updates.push.services.mozilla.com/wpush/v2/abc'));
check('Safari endpoint allowed', isAllowedEndpoint('https://web.push.apple.com/QOz'));
check('arbitrary host refused', !isAllowedEndpoint('https://evil.example.com/push'));
check('look-alike host refused', !isAllowedEndpoint('https://fcm.googleapis.com.evil.example/x'));
check('plain http refused', !isAllowedEndpoint('http://fcm.googleapis.com/fcm/send/x'));
check('explicit port refused', !isAllowedEndpoint('https://fcm.googleapis.com:8443/fcm/send/x'));

console.log('\n' + passed + ' passed, ' + failed + ' failed');
process.exit(failed ? 1 : 0);
