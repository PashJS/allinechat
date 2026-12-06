"use strict";
var __importDefault = (this && this.__importDefault) || function (mod) {
    return (mod && mod.__esModule) ? mod : { "default": mod };
};
Object.defineProperty(exports, "__esModule", { value: true });
/**
 * Web Push conformance: reproduce RFC 8291's worked example byte-for-byte,
 * then round-trip a fresh message through a decryptor written from the RFC,
 * and check the VAPID token and the endpoint allowlist.
 *
 *   npx tsc && node dist/webpush.test.js
 */
const crypto_1 = __importDefault(require("crypto"));
const webpush_1 = require("./webpush");
let passed = 0, failed = 0;
function check(name, ok, detail) {
    if (ok) {
        passed++;
        console.log('  PASS  ' + name);
    }
    else {
        failed++;
        console.log('  FAIL  ' + name + (detail ? '  — ' + detail : ''));
    }
}
// RFC 8291 §5 / Appendix A
const RFC = {
    plaintext: 'When I grow up, I want to be a watermelon',
    asPrivate: 'yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw',
    uaPublic: 'BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4',
    uaPrivate: 'q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94',
    salt: 'DGv6ra1nlYgDCS1FRnbzlw',
    auth: 'BTBZMqHH6r4Tts7J_aSIgg',
    body: 'DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27ml' +
        'mlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A_yl95bQpu6cVPT' +
        'pK4Mqgkf1CXztLVBSt2Ks3oZwbuwXPXLWyouBWLVWGNWQexSgSxsj_Qulcy4a-fN',
};
/** The receiving browser's side, written independently from the RFC text. */
function decrypt(body, uaPrivate, uaPublic, auth) {
    const salt = body.subarray(0, 16);
    const idlen = body[20];
    const asPublic = body.subarray(21, 21 + idlen);
    const ct = body.subarray(21 + idlen);
    const ecdh = crypto_1.default.createECDH('prime256v1');
    ecdh.setPrivateKey(uaPrivate);
    const secret = ecdh.computeSecret(asPublic);
    const h = (k, d) => crypto_1.default.createHmac('sha256', k).update(d).digest();
    const ikm = h(h(auth, secret), Buffer.concat([Buffer.from('WebPush: info\0', 'latin1'), uaPublic, asPublic, Buffer.from([1])]));
    const prk = h(salt, ikm);
    const cek = h(prk, Buffer.from('Content-Encoding: aes128gcm\0\x01', 'latin1')).subarray(0, 16);
    const nonce = h(prk, Buffer.from('Content-Encoding: nonce\0\x01', 'latin1')).subarray(0, 12);
    const d = crypto_1.default.createDecipheriv('aes-128-gcm', cek, nonce);
    d.setAuthTag(ct.subarray(ct.length - 16));
    const pt = Buffer.concat([d.update(ct.subarray(0, ct.length - 16)), d.final()]);
    if (pt[pt.length - 1] !== 2)
        throw new Error('missing last-record delimiter');
    return pt.subarray(0, pt.length - 1).toString('utf8');
}
console.log('Web Push conformance\n');
const out = (0, webpush_1.encryptPayload)(Buffer.from(RFC.plaintext), RFC.uaPublic, RFC.auth, {
    salt: (0, webpush_1.unb64u)(RFC.salt), asPrivate: (0, webpush_1.unb64u)(RFC.asPrivate),
});
check('RFC 8291 example reproduces byte-for-byte', (0, webpush_1.b64u)(out) === RFC.body, (0, webpush_1.b64u)(out));
check('the RFC body decrypts with the receiver key', decrypt((0, webpush_1.unb64u)(RFC.body), (0, webpush_1.unb64u)(RFC.uaPrivate), (0, webpush_1.unb64u)(RFC.uaPublic), (0, webpush_1.unb64u)(RFC.auth)) === RFC.plaintext);
// A fresh browser subscription, a fresh message (random salt + sender key).
const ua = crypto_1.default.createECDH('prime256v1');
ua.generateKeys();
const auth = crypto_1.default.randomBytes(16);
const msg = JSON.stringify({ type: 'event', title: 'Group ✓', body: 'Picnic starts in 1 hour' });
const enc1 = (0, webpush_1.encryptPayload)(Buffer.from(msg), (0, webpush_1.b64u)(ua.getPublicKey()), (0, webpush_1.b64u)(auth));
const enc2 = (0, webpush_1.encryptPayload)(Buffer.from(msg), (0, webpush_1.b64u)(ua.getPublicKey()), (0, webpush_1.b64u)(auth));
check('a fresh message round-trips', decrypt(enc1, ua.getPrivateKey(), ua.getPublicKey(), auth) === msg);
check('two sends of the same payload differ (fresh salt + key)', !enc1.equals(enc2));
let wrongAuth = false;
try {
    decrypt(enc1, ua.getPrivateKey(), ua.getPublicKey(), crypto_1.default.randomBytes(16));
}
catch {
    wrongAuth = true;
}
check('the wrong auth secret cannot decrypt', wrongAuth);
let badKey = false;
try {
    (0, webpush_1.encryptPayload)(Buffer.from('x'), (0, webpush_1.b64u)(Buffer.alloc(65, 7)), (0, webpush_1.b64u)(auth));
}
catch {
    badKey = true;
}
check('an off-curve subscription key is refused', badKey);
// VAPID: ES256 over header.claims, verifiable with the advertised public key.
const { publicKey, privateKey } = crypto_1.default.generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
const jwk = publicKey.export({ format: 'jwk' });
const raw = Buffer.concat([Buffer.from([4]), (0, webpush_1.unb64u)(jwk.x), (0, webpush_1.unb64u)(jwk.y)]);
const vapid = { publicKey: (0, webpush_1.b64u)(raw), privateKey, subject: 'mailto:support@allinechat.com' };
const header = (0, webpush_1.vapidAuthorization)(vapid, 'https://fcm.googleapis.com/fcm/send/abc', 1_800_000_000);
const m = /^vapid t=([^,]+), k=(.+)$/.exec(header);
check('Authorization header has the vapid t=…, k=… form', !!m && m[2] === vapid.publicKey);
if (m) {
    const [h64, c64, s64] = m[1].split('.');
    const claims = JSON.parse((0, webpush_1.unb64u)(c64).toString());
    check('JWT audience is the push service origin', claims.aud === 'https://fcm.googleapis.com');
    check('JWT expires within 24 hours', claims.exp > 1_800_000_000 && claims.exp <= 1_800_000_000 + 86400);
    check('JWT subject is a contact URI', /^mailto:/.test(claims.sub));
    const ok = crypto_1.default.verify('sha256', Buffer.from(h64 + '.' + c64), { key: publicKey, dsaEncoding: 'ieee-p1363' }, (0, webpush_1.unb64u)(s64));
    check('JWT signature verifies (ES256, raw r||s)', ok);
}
// Allowlist: only real browser push services.
check('Chrome/Edge endpoint allowed', (0, webpush_1.isAllowedEndpoint)('https://fcm.googleapis.com/fcm/send/xyz'));
check('Firefox endpoint allowed', (0, webpush_1.isAllowedEndpoint)('https://updates.push.services.mozilla.com/wpush/v2/abc'));
check('Safari endpoint allowed', (0, webpush_1.isAllowedEndpoint)('https://web.push.apple.com/QOz'));
check('arbitrary host refused', !(0, webpush_1.isAllowedEndpoint)('https://evil.example.com/push'));
check('look-alike host refused', !(0, webpush_1.isAllowedEndpoint)('https://fcm.googleapis.com.evil.example/x'));
check('plain http refused', !(0, webpush_1.isAllowedEndpoint)('http://fcm.googleapis.com/fcm/send/x'));
check('explicit port refused', !(0, webpush_1.isAllowedEndpoint)('https://fcm.googleapis.com:8443/fcm/send/x'));
console.log('\n' + passed + ' passed, ' + failed + ' failed');
process.exit(failed ? 1 : 0);
