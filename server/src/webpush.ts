/**
 * Web Push for the browser client — self-contained, no npm dependency.
 *
 * Android gets its notifications through FCM. A browser tab only hears the
 * socket while it is open, so without this an event reminder never reaches a
 * web user whose tab is closed. Standard Web Push closes that gap: the browser
 * hands us a subscription (an endpoint at its vendor's push service plus two
 * keys), and we POST encrypted payloads to it.
 *
 * Two RFCs, implemented directly with node:crypto:
 *   • RFC 8291 — payload encryption (ECDH P-256 + HKDF + AES-128-GCM, the
 *     "aes128gcm" content coding of RFC 8188). The push service relays bytes
 *     it cannot read; only the subscribing browser holds the key.
 *   • RFC 8292 — VAPID. Every request carries a short ES256 JWT signed by our
 *     own key, so a push service only accepts messages for subscriptions that
 *     were created against that key.
 *
 * The encryption is checked byte-for-byte against RFC 8291's worked example in
 * webpush.test.ts.
 */

import crypto from 'crypto';
import fs from 'fs';
import https from 'https';
import path from 'path';

export type PushSubscriptionKeys = { p256dh: string; auth: string };
export type StoredSubscription = {
  endpoint: string;
  keys: PushSubscriptionKeys;
  /** The session (token) that registered it; the sub dies with the session. */
  tokenId?: string;
  createdAt: number;
  ua?: string;
};

// ─── base64url ──────────────────────────────────────────────────────────────

export function b64u(buf: Buffer): string {
  return buf.toString('base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}
export function unb64u(s: string): Buffer {
  return Buffer.from(String(s || '').replace(/-/g, '+').replace(/_/g, '/'), 'base64');
}

// ─── RFC 8291 payload encryption ────────────────────────────────────────────

const hmac = (key: Buffer, data: Buffer) => crypto.createHmac('sha256', key).update(data).digest();

/**
 * Encrypt one push message for one subscription.
 * `fixed` exists only so the RFC's worked example can be reproduced exactly;
 * in production the salt and the sender key pair are fresh every time.
 */
export function encryptPayload(
  plaintext: Buffer,
  uaPublicB64: string,
  authSecretB64: string,
  fixed?: { salt: Buffer; asPrivate: Buffer }
): Buffer {
  const uaPublic = unb64u(uaPublicB64);
  const authSecret = unb64u(authSecretB64);
  if (uaPublic.length !== 65 || uaPublic[0] !== 4) throw new Error('webpush: bad p256dh key');
  if (authSecret.length < 16) throw new Error('webpush: bad auth secret');

  const ecdh = crypto.createECDH('prime256v1');
  if (fixed) ecdh.setPrivateKey(fixed.asPrivate); else ecdh.generateKeys();
  const asPublic = ecdh.getPublicKey(); // uncompressed, 65 bytes
  const ecdhSecret = ecdh.computeSecret(uaPublic); // throws on an off-curve point

  // IKM = HKDF(auth_secret, ecdh_secret, "WebPush: info" 0x00 ua_public as_public, 32)
  const prkKey = hmac(authSecret, ecdhSecret);
  const keyInfo = Buffer.concat([Buffer.from('WebPush: info\0', 'latin1'), uaPublic, asPublic]);
  const ikm = hmac(prkKey, Buffer.concat([keyInfo, Buffer.from([1])]));

  const salt = fixed ? fixed.salt : crypto.randomBytes(16);
  const prk = hmac(salt, ikm);
  const cek = hmac(prk, Buffer.from('Content-Encoding: aes128gcm\0\x01', 'latin1')).subarray(0, 16);
  const nonce = hmac(prk, Buffer.from('Content-Encoding: nonce\0\x01', 'latin1')).subarray(0, 12);

  // One record: the data, then the 0x02 "last record" delimiter, no padding.
  const cipher = crypto.createCipheriv('aes-128-gcm', cek, nonce);
  const body = Buffer.concat([cipher.update(Buffer.concat([plaintext, Buffer.from([2])])), cipher.final(), cipher.getAuthTag()]);

  // Header: salt(16) | record size(4, BE) | keyid length(1) | keyid = as_public
  const rs = Buffer.alloc(4);
  rs.writeUInt32BE(4096, 0);
  return Buffer.concat([salt, rs, Buffer.from([asPublic.length]), asPublic, body]);
}

// ─── RFC 8292 VAPID ─────────────────────────────────────────────────────────

export type Vapid = { publicKey: string; privateKey: crypto.KeyObject; subject: string };

/** Load the server's VAPID key pair, creating it on first run. */
export function loadOrCreateVapid(dataDir: string, subject: string): Vapid {
  const file = path.join(dataDir, 'webpush-vapid.json');
  try {
    const j = JSON.parse(fs.readFileSync(file, 'utf8'));
    if (j && j.publicKey && j.privateKeyPem) {
      return { publicKey: j.publicKey, privateKey: crypto.createPrivateKey(j.privateKeyPem), subject };
    }
  } catch { /* first run */ }
  const { publicKey, privateKey } = crypto.generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
  const jwk = publicKey.export({ format: 'jwk' }) as { x: string; y: string };
  const raw = Buffer.concat([Buffer.from([4]), unb64u(jwk.x), unb64u(jwk.y)]);
  const out = { publicKey: b64u(raw), privateKeyPem: privateKey.export({ type: 'pkcs8', format: 'pem' }) as string };
  fs.mkdirSync(dataDir, { recursive: true });
  fs.writeFileSync(file, JSON.stringify(out), { mode: 0o600 });
  return { publicKey: out.publicKey, privateKey, subject };
}

const jwtCache = new Map<string, { jwt: string; exp: number }>();

/** `vapid t=<jwt>, k=<public key>` for one push-service origin. */
export function vapidAuthorization(vapid: Vapid, endpoint: string, nowSec = Math.floor(Date.now() / 1000)): string {
  const aud = new URL(endpoint).origin;
  const hit = jwtCache.get(aud);
  // Reuse a token until an hour before it lapses; it is 12h long.
  if (hit && hit.exp - nowSec > 3600) return 'vapid t=' + hit.jwt + ', k=' + vapid.publicKey;
  const exp = nowSec + 12 * 3600;
  const head = b64u(Buffer.from(JSON.stringify({ typ: 'JWT', alg: 'ES256' })));
  const body = b64u(Buffer.from(JSON.stringify({ aud, exp, sub: vapid.subject })));
  const sig = crypto.sign('sha256', Buffer.from(head + '.' + body), { key: vapid.privateKey, dsaEncoding: 'ieee-p1363' });
  const jwt = head + '.' + body + '.' + b64u(sig);
  jwtCache.set(aud, { jwt, exp });
  return 'vapid t=' + jwt + ', k=' + vapid.publicKey;
}

// ─── Where we are willing to send ───────────────────────────────────────────
//
// A subscription is data a client gives us, and sending to it is an outbound
// POST from this server. Accepting any URL would turn "subscribe" into a way to
// make the server call arbitrary hosts. Only the real browser push services.

const PUSH_HOSTS = [
  /^fcm\.googleapis\.com$/,                       // Chrome, Edge (Chromium), Opera, Brave
  /^(updates\.)?push\.services\.mozilla\.com$/,   // Firefox
  /^[a-z0-9-]+\.notify\.windows\.com$/,           // legacy Edge / WNS
  /^web\.push\.apple\.com$/,                      // Safari 16+
  /^[a-z0-9.-]+\.push\.apple\.com$/,
];

export function isAllowedEndpoint(endpoint: string): boolean {
  try {
    const u = new URL(endpoint);
    if (u.protocol !== 'https:' || u.port) return false;
    return PUSH_HOSTS.some((re) => re.test(u.hostname));
  } catch { return false; }
}

// ─── Sending ────────────────────────────────────────────────────────────────

export type SendResult = { status: number; gone: boolean };

export function sendOne(
  vapid: Vapid,
  sub: { endpoint: string; keys: PushSubscriptionKeys },
  payload: object,
  opts: { ttl?: number; urgency?: 'very-low' | 'low' | 'normal' | 'high'; topic?: string } = {}
): Promise<SendResult> {
  return new Promise((resolve) => {
    let body: Buffer;
    try {
      body = encryptPayload(Buffer.from(JSON.stringify(payload), 'utf8'), sub.keys.p256dh, sub.keys.auth);
    } catch {
      return resolve({ status: 0, gone: true }); // unusable keys: drop the sub
    }
    if (!isAllowedEndpoint(sub.endpoint)) return resolve({ status: 0, gone: true });
    const u = new URL(sub.endpoint);
    const headers: Record<string, string | number> = {
      'Content-Type': 'application/octet-stream',
      'Content-Encoding': 'aes128gcm',
      'Content-Length': body.length,
      TTL: Math.max(0, Math.floor(opts.ttl ?? 3600)),
      Urgency: opts.urgency || 'normal',
      Authorization: vapidAuthorization(vapid, sub.endpoint),
    };
    // A topic lets the push service replace an undelivered earlier message
    // (e.g. "starts in 1 hour" superseded by "starts in 15 minutes").
    if (opts.topic) headers.Topic = opts.topic.replace(/[^A-Za-z0-9_-]/g, '').slice(0, 32);
    const req = https.request(
      { method: 'POST', hostname: u.hostname, path: u.pathname + u.search, headers, timeout: 10_000 },
      (res) => {
        res.resume();
        const status = res.statusCode || 0;
        // 404/410: the browser unsubscribed or the sub expired. Forget it.
        resolve({ status, gone: status === 404 || status === 410 });
      }
    );
    req.on('timeout', () => req.destroy(new Error('timeout')));
    req.on('error', () => resolve({ status: 0, gone: false }));
    req.end(body);
  });
}

// ─── Subscription store ─────────────────────────────────────────────────────

const MAX_PER_USER = 12;

export class WebPushStore {
  private file: string;
  private subs = new Map<string, StoredSubscription[]>();

  constructor(dataDir: string) {
    this.file = path.join(dataDir, 'webpush-subs.json');
    try {
      const j = JSON.parse(fs.readFileSync(this.file, 'utf8'));
      for (const [user, list] of Object.entries(j || {})) {
        if (Array.isArray(list)) this.subs.set(user, list as StoredSubscription[]);
      }
    } catch { /* none yet */ }
  }

  private save() {
    const out: Record<string, StoredSubscription[]> = {};
    for (const [u, l] of this.subs) if (l.length) out[u] = l;
    try {
      fs.writeFileSync(this.file + '.tmp', JSON.stringify(out));
      fs.renameSync(this.file + '.tmp', this.file);
    } catch (e) {
      console.warn('[webpush] could not save subscriptions:', (e as Error).message);
    }
  }

  list(userLc: string): StoredSubscription[] {
    return this.subs.get(userLc) || [];
  }

  /** Add or refresh. The same endpoint moving to another account leaves the old one. */
  add(userLc: string, sub: StoredSubscription): void {
    for (const [u, l] of this.subs) {
      if (u === userLc) continue;
      const kept = l.filter((s) => s.endpoint !== sub.endpoint);
      if (kept.length !== l.length) this.subs.set(u, kept);
    }
    const list = this.list(userLc).filter((s) => s.endpoint !== sub.endpoint);
    list.push(sub);
    // Oldest first out: a browser that re-subscribes daily must not grow this.
    while (list.length > MAX_PER_USER) list.shift();
    this.subs.set(userLc, list);
    this.save();
  }

  remove(userLc: string, endpoint: string): boolean {
    const l = this.list(userLc);
    const kept = l.filter((s) => s.endpoint !== endpoint);
    if (kept.length === l.length) return false;
    this.subs.set(userLc, kept);
    this.save();
    return true;
  }

  removeAll(userLc: string): void {
    if (this.subs.delete(userLc)) this.save();
  }

  /** Drop every sub whose registering session no longer exists. */
  pruneSessions(userLc: string, liveTokenIds: Set<string>): void {
    const l = this.list(userLc);
    const kept = l.filter((s) => !s.tokenId || liveTokenIds.has(s.tokenId));
    if (kept.length !== l.length) { this.subs.set(userLc, kept); this.save(); }
  }
}

/**
 * Send one payload to every live browser of a user. Dead subscriptions are
 * pruned as the push services report them. Fire-and-forget for callers.
 */
export async function sendToUser(
  store: WebPushStore,
  vapid: Vapid,
  userLc: string,
  payload: object,
  opts?: { ttl?: number; urgency?: 'very-low' | 'low' | 'normal' | 'high'; topic?: string },
  liveTokenIds?: Set<string>
): Promise<number> {
  if (liveTokenIds) store.pruneSessions(userLc, liveTokenIds);
  const subs = store.list(userLc);
  if (!subs.length) return 0;
  const results = await Promise.all(subs.map((s) => sendOne(vapid, s, payload, opts)));
  let ok = 0;
  results.forEach((r, i) => {
    if (r.gone) store.remove(userLc, subs[i].endpoint);
    else if (r.status >= 200 && r.status < 300) ok++;
  });
  return ok;
}
