"use strict";
// Self-contained crypto primitives for the admin panel — built ONLY on Node's
// native `crypto`, so there are no native addons to compile on the VPS.
//   • password hashing (scrypt)
//   • AES-256-GCM (encrypt the TOTP secret at rest)
//   • HMAC-signed, expiring tokens (MFA-pending token, cookie signing)
//   • TOTP (RFC 6238) + base32 (RFC 4648) for authenticator-app 2FA

const crypto = require("crypto");

// ── random ────────────────────────────────────────────────────────────────
function randomB64url(bytes = 32) {
  return crypto.randomBytes(bytes).toString("base64url");
}

// ── password hashing (scrypt) ───────────────────────────────────────────────
// Format: scrypt$N$r$p$<saltB64>$<hashB64>
function hashPassword(password) {
  const N = 16384, r = 8, p = 1, keylen = 64;
  const salt = crypto.randomBytes(16);
  const hash = crypto.scryptSync(password, salt, keylen, { N, r, p, maxmem: 64 * 1024 * 1024 });
  return `scrypt$${N}$${r}$${p}$${salt.toString("base64")}$${hash.toString("base64")}`;
}
function verifyPassword(password, stored) {
  try {
    const [scheme, N, r, p, saltB64, hashB64] = String(stored).split("$");
    if (scheme !== "scrypt") return false;
    const salt = Buffer.from(saltB64, "base64");
    const expected = Buffer.from(hashB64, "base64");
    const actual = crypto.scryptSync(password, salt, expected.length, {
      N: +N, r: +r, p: +p, maxmem: 64 * 1024 * 1024,
    });
    return actual.length === expected.length && crypto.timingSafeEqual(actual, expected);
  } catch (_) {
    return false;
  }
}

// ── AES-256-GCM (TOTP secret at rest) ───────────────────────────────────────
function aesEncrypt(plaintext, keyB64) {
  const key = Buffer.from(keyB64, "base64");
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv("aes-256-gcm", key, iv);
  const enc = Buffer.concat([cipher.update(String(plaintext), "utf8"), cipher.final()]);
  const tag = cipher.getAuthTag();
  return Buffer.concat([iv, tag, enc]).toString("base64");
}
function aesDecrypt(blobB64, keyB64) {
  const key = Buffer.from(keyB64, "base64");
  const buf = Buffer.from(blobB64, "base64");
  const iv = buf.subarray(0, 12);
  const tag = buf.subarray(12, 28);
  const enc = buf.subarray(28);
  const decipher = crypto.createDecipheriv("aes-256-gcm", key, iv);
  decipher.setAuthTag(tag);
  return Buffer.concat([decipher.update(enc), decipher.final()]).toString("utf8");
}

// ── HMAC-signed expiring tokens (MFA-pending, signed cookies) ────────────────
function signToken(payloadObj, secret, ttlMs) {
  const body = { ...payloadObj, exp: Date.now() + ttlMs };
  const b = Buffer.from(JSON.stringify(body)).toString("base64url");
  const sig = crypto.createHmac("sha256", secret).update(b).digest("base64url");
  return `${b}.${sig}`;
}
function verifyToken(token, secret) {
  try {
    const [b, sig] = String(token).split(".");
    if (!b || !sig) return null;
    const expect = crypto.createHmac("sha256", secret).update(b).digest("base64url");
    const a = Buffer.from(sig), e = Buffer.from(expect);
    if (a.length !== e.length || !crypto.timingSafeEqual(a, e)) return null;
    const body = JSON.parse(Buffer.from(b, "base64url").toString("utf8"));
    if (!body.exp || Date.now() > body.exp) return null;
    return body;
  } catch (_) {
    return null;
  }
}
// Sign/verify an opaque value (the session id) without an expiry baked in.
function signValue(value, secret) {
  const sig = crypto.createHmac("sha256", secret).update(value).digest("base64url");
  return `${value}.${sig}`;
}
function verifyValue(signed, secret) {
  try {
    const i = String(signed).lastIndexOf(".");
    if (i < 0) return null;
    const value = signed.slice(0, i), sig = signed.slice(i + 1);
    const expect = crypto.createHmac("sha256", secret).update(value).digest("base64url");
    const a = Buffer.from(sig), e = Buffer.from(expect);
    if (a.length !== e.length || !crypto.timingSafeEqual(a, e)) return null;
    return value;
  } catch (_) {
    return null;
  }
}

// ── base32 (RFC 4648) ───────────────────────────────────────────────────────
const B32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
function base32Encode(buf) {
  let bits = 0, value = 0, out = "";
  for (const byte of buf) {
    value = (value << 8) | byte; bits += 8;
    while (bits >= 5) { out += B32[(value >>> (bits - 5)) & 31]; bits -= 5; }
  }
  if (bits > 0) out += B32[(value << (5 - bits)) & 31];
  return out;
}
function base32Decode(str) {
  const clean = String(str).toUpperCase().replace(/=+$/, "").replace(/\s/g, "");
  let bits = 0, value = 0;
  const out = [];
  for (const ch of clean) {
    const idx = B32.indexOf(ch);
    if (idx < 0) continue;
    value = (value << 5) | idx; bits += 5;
    if (bits >= 8) { out.push((value >>> (bits - 8)) & 0xff); bits -= 8; }
  }
  return Buffer.from(out);
}

// ── TOTP (RFC 6238) ─────────────────────────────────────────────────────────
function totpNewSecret() {
  return base32Encode(crypto.randomBytes(20)); // 160-bit
}
function totpCodeAt(secretB32, counter) {
  const key = base32Decode(secretB32);
  const buf = Buffer.alloc(8);
  buf.writeBigUInt64BE(BigInt(counter));
  const hmac = crypto.createHmac("sha1", key).update(buf).digest();
  const offset = hmac[hmac.length - 1] & 0x0f;
  const bin = ((hmac[offset] & 0x7f) << 24) | (hmac[offset + 1] << 16) |
              (hmac[offset + 2] << 8) | hmac[offset + 3];
  return (bin % 1_000_000).toString().padStart(6, "0");
}
// Verify with ±`window` steps (default ±1 = ~90s of clock drift tolerance).
function totpVerify(secretB32, code, window = 1) {
  const c = String(code || "").trim();
  if (!/^\d{6}$/.test(c)) return false;
  const step = Math.floor(Date.now() / 1000 / 30);
  for (let w = -window; w <= window; w++) {
    const candidate = totpCodeAt(secretB32, step + w);
    // constant-time-ish compare
    if (candidate.length === c.length && crypto.timingSafeEqual(Buffer.from(candidate), Buffer.from(c))) {
      return true;
    }
  }
  return false;
}
function totpUri(secretB32, account, issuer) {
  const label = encodeURIComponent(`${issuer}:${account}`);
  return `otpauth://totp/${label}?secret=${secretB32}&issuer=${encodeURIComponent(issuer)}&algorithm=SHA1&digits=6&period=30`;
}

module.exports = {
  randomB64url,
  hashPassword, verifyPassword,
  aesEncrypt, aesDecrypt,
  signToken, verifyToken, signValue, verifyValue,
  base32Encode, base32Decode,
  totpNewSecret, totpVerify, totpUri,
};
