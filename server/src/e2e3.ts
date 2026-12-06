// ═══════════════════════════════════════════════════════════════════════════
//  E2E3 — forward-secret messaging for Alline
// ═══════════════════════════════════════════════════════════════════════════
//
// X3DH session establishment + a Double Ratchet, on P-256, using nothing but
// WebCrypto. That last part is the point: WebCrypto exists in Node 20 and in
// every browser, so this exact file is both the REFERENCE IMPLEMENTATION that
// generates the test vectors and the code the web client ships. Two
// implementations that merely agree on a spec drift; one implementation cannot.
//
// Android is written against the vectors this produces, never against prose.
//
// ── Why P-256 and not X25519 ──────────────────────────────────────────────
// X25519 is the better primitive, and it is unavailable natively on three of
// the four clients. Android ships minSdk 24 and native XDH landed in API 33;
// Windows CNG has no X25519 at all. P-256 ECDH is native in java.security
// (since API 1), CryptoKit, CNG and WebCrypto — and, decisively, WebCrypto
// P-256 keys can be generated `extractable: false`, which finally makes the
// web client's private key something XSS can use but never steal.
//
// ── Why an identity is TWO keypairs ───────────────────────────────────────
// A WebCrypto key's algorithm is fixed at generation: an ECDH key cannot sign
// and an ECDSA key cannot do key agreement. Signal solves this with XEdDSA,
// which has no WebCrypto equivalent. So a device identity is an ECDSA pair for
// signing prekeys and an ECDH pair for the handshake. Both are long-lived, both
// go into the safety number.

const g: any = globalThis as any;
const subtle: SubtleCrypto = g.crypto.subtle;

// ─── Constants ──────────────────────────────────────────────────────────────

export const E2E3_TAG = '[E2E3]';
const CURVE = 'P-256';
const INFO_ROOT = 'AllineE2E3 v1 root';
/**
 * Hybrid handshakes derive the root under a DIFFERENT label, so a classical and
 * a post-quantum session can never end up with the same key, whatever the
 * inputs. (Signal's PQXDH does the same with its info string.)
 */
const INFO_ROOT_PQ = 'AllineE2E3 v1 root pq';
const PQ_SIG_PREFIX = 'AllineE2E3 v1 pqkem|';
const INFO_CHAIN = 'AllineE2E3 v1 chain';
/** Bounded so a malicious counterparty can't make us derive forever. */
const MAX_SKIP = 1000;

// ─── Small helpers ──────────────────────────────────────────────────────────

const enc = new TextEncoder();
const dec = new TextDecoder();

// btoa/atob rather than Buffer: this file ships to the browser unchanged, and
// both are globals in Node 16+ as well. Chunked so a large payload doesn't
// overflow String.fromCharCode's argument limit.
export function b64(bytes: Uint8Array): string {
  let s = '';
  for (let i = 0; i < bytes.length; i += 0x8000) {
    s += String.fromCharCode.apply(null, Array.from(bytes.subarray(i, i + 0x8000)));
  }
  return g.btoa(s);
}
export function unb64(s: string): Uint8Array {
  const bin: string = g.atob(s);
  const out = new Uint8Array(bin.length);
  for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
  return out;
}
function concat(...parts: Uint8Array[]): Uint8Array {
  const total = parts.reduce((n, p) => n + p.length, 0);
  const out = new Uint8Array(total);
  let o = 0;
  for (const p of parts) { out.set(p, o); o += p.length; }
  return out;
}
/**
 * Constant-time compare. Used on the GCM tag path only; node's timingSafeEqual
 * would do, but this file must also run in a browser.
 */
function equalCT(a: Uint8Array, b: Uint8Array): boolean {
  if (a.length !== b.length) return false;
  let d = 0;
  for (let i = 0; i < a.length; i++) d |= a[i] ^ b[i];
  return d === 0;
}

// ─── Key material ───────────────────────────────────────────────────────────

export type PubBytes = Uint8Array;     // SEC1 uncompressed, 65 bytes for P-256

export type Identity = {
  /** ECDSA P-256 — signs signed-prekeys. */
  sign: CryptoKeyPair;
  /** ECDH P-256 — DH1 / DH2 of the handshake. */
  dh: CryptoKeyPair;
};

export type PreKeyBundle = {
  identitySignPub: PubBytes;
  identityDhPub: PubBytes;
  signedPreKeyPub: PubBytes;
  signedPreKeySig: Uint8Array;
  /** Absent when the server has none left — see initiateSession(). */
  oneTimePreKeyPub?: PubBytes;
  oneTimePreKeyId?: string;
  /** ML-KEM-768 prekey (one-time if any are left, else last-resort), signed by the identity. */
  pqPreKeyPub?: Uint8Array;
  pqPreKeyId?: string;
  pqPreKeySig?: Uint8Array;
};

// ─── Post-quantum: ML-KEM-768 (FIPS 203) ────────────────────────────────────
//
// WebCrypto has no ML-KEM, so the implementation is injected as a global
// (`AllineMLKEM`): server/public/web/mlkem.js, a pinned, vendored build of
// @noble/post-quantum that the web page loads and the Node tests load too —
// byte-identical code in both. It is cross-checked against OpenSSL's native
// ML-KEM in both directions. Keeping it a global keeps this file free of
// dependencies, which is what lets it ship to the browser unchanged.
//
// Private KEM keys are carried as their 64-byte FIPS 203 seed (d‖z): the one
// representation CryptoKit, BouncyCastle and CNG can all import.

type MLKEM = {
  keygen(seed: Uint8Array): { publicKey: Uint8Array; secretKey: Uint8Array };
  encapsulate(pub: Uint8Array): { cipherText: Uint8Array; sharedSecret: Uint8Array };
  decapsulate(ct: Uint8Array, secretKey: Uint8Array): Uint8Array;
};
function mlkem(): MLKEM | null { return (g.AllineMLKEM as MLKEM) || null; }
export function pqAvailable(): boolean { return !!mlkem(); }

export type PqPreKey = { id: string; seed: Uint8Array; pub: Uint8Array; sig: Uint8Array };

function pqSigMessage(id: string, pub: Uint8Array): Uint8Array {
  return concat(enc.encode(PQ_SIG_PREFIX + id + '|'), pub);
}

/** A signed ML-KEM-768 prekey. `id` is bound into the signature. */
export async function generatePqPreKey(identity: Identity, id: string): Promise<PqPreKey> {
  const k = mlkem();
  if (!k) throw new Error('E2E3: ML-KEM is not available');
  const seed = g.crypto.getRandomValues(new Uint8Array(64)) as Uint8Array;
  const { publicKey } = k.keygen(seed);
  const sig = new Uint8Array(await subtle.sign(
    { name: 'ECDSA', hash: 'SHA-256' }, identity.sign.privateKey, pqSigMessage(id, publicKey) as BufferSource
  ));
  return { id, seed, pub: publicKey, sig };
}

export async function verifyPqPreKey(
  identitySignPub: PubBytes, id: string, pub: Uint8Array, sig: Uint8Array
): Promise<boolean> {
  try {
    const key = await importSignPub(identitySignPub);
    return await subtle.verify(
      { name: 'ECDSA', hash: 'SHA-256' }, key, sig as BufferSource, pqSigMessage(id, pub) as BufferSource
    );
  } catch { return false; }
}

/** Public key for a stored seed (the check other platforms run on the vectors). */
export function pqPublicFromSeed(seed: Uint8Array): Uint8Array {
  const k = mlkem();
  if (!k) throw new Error('E2E3: ML-KEM is not available');
  return k.keygen(seed).publicKey;
}

async function exportPub(k: CryptoKey): Promise<PubBytes> {
  return new Uint8Array(await subtle.exportKey('raw', k));
}
async function importDhPub(raw: PubBytes): Promise<CryptoKey> {
  return subtle.importKey('raw', raw as BufferSource, { name: 'ECDH', namedCurve: CURVE }, true, []);
}
async function importSignPub(raw: PubBytes): Promise<CryptoKey> {
  return subtle.importKey('raw', raw as BufferSource, { name: 'ECDSA', namedCurve: CURVE }, true, ['verify']);
}

/**
 * @param extractable false on real devices (the web client's whole security
 *   win), true only when generating test vectors, which need the private bytes.
 */
export async function generateIdentity(extractable = false): Promise<Identity> {
  const sign = (await subtle.generateKey(
    { name: 'ECDSA', namedCurve: CURVE }, extractable, ['sign', 'verify']
  )) as CryptoKeyPair;
  const dh = (await subtle.generateKey(
    { name: 'ECDH', namedCurve: CURVE }, extractable, ['deriveBits']
  )) as CryptoKeyPair;
  return { sign, dh };
}

export async function generateDhKeyPair(extractable = false): Promise<CryptoKeyPair> {
  return (await subtle.generateKey(
    { name: 'ECDH', namedCurve: CURVE }, extractable, ['deriveBits']
  )) as CryptoKeyPair;
}

/** A signed prekey: a medium-lived DH key, signed by the identity. */
export async function generateSignedPreKey(
  identity: Identity, extractable = false
): Promise<{ keyPair: CryptoKeyPair; signature: Uint8Array }> {
  const keyPair = await generateDhKeyPair(extractable);
  const pub = await exportPub(keyPair.publicKey);
  const signature = new Uint8Array(await subtle.sign(
    { name: 'ECDSA', hash: 'SHA-256' }, identity.sign.privateKey, pub as BufferSource
  ));
  return { keyPair, signature };
}

export async function verifySignedPreKey(
  identitySignPub: PubBytes, signedPreKeyPub: PubBytes, signature: Uint8Array
): Promise<boolean> {
  const key = await importSignPub(identitySignPub);
  return subtle.verify(
    { name: 'ECDSA', hash: 'SHA-256' }, key, signature as BufferSource, signedPreKeyPub as BufferSource
  );
}

// ─── KDFs ───────────────────────────────────────────────────────────────────

async function ecdh(priv: CryptoKey, pubRaw: PubBytes): Promise<Uint8Array> {
  const pub = await importDhPub(pubRaw);
  return new Uint8Array(await subtle.deriveBits({ name: 'ECDH', public: pub }, priv, 256));
}

async function hkdf(ikm: Uint8Array, salt: Uint8Array, info: string, lenBytes: number): Promise<Uint8Array> {
  const key = await subtle.importKey('raw', ikm as BufferSource, 'HKDF', false, ['deriveBits']);
  const bits = await subtle.deriveBits(
    { name: 'HKDF', hash: 'SHA-256', salt: salt as BufferSource, info: enc.encode(info) },
    key, lenBytes * 8
  );
  return new Uint8Array(bits);
}

/** One step of the symmetric ratchet. 0x01 -> message key, 0x02 -> next chain key. */
async function chainStep(ck: Uint8Array): Promise<{ messageKey: Uint8Array; nextChain: Uint8Array }> {
  const key = await subtle.importKey('raw', ck as BufferSource, { name: 'HMAC', hash: 'SHA-256' }, false, ['sign']);
  const mk = new Uint8Array(await subtle.sign('HMAC', key, new Uint8Array([0x01]) as BufferSource));
  const next = new Uint8Array(await subtle.sign('HMAC', key, new Uint8Array([0x02]) as BufferSource));
  return { messageKey: mk, nextChain: next };
}

// ─── Session state ──────────────────────────────────────────────────────────

export type Session = {
  rootKey: Uint8Array;
  sendChain: Uint8Array | null;
  recvChain: Uint8Array | null;
  /** Our current ratchet keypair — rotated every time they send a new one. */
  ratchet: CryptoKeyPair;
  /** Their current ratchet public key, or null until they reply. */
  theirRatchetPub: PubBytes | null;
  sendN: number;
  recvN: number;
  /** Length of the previous sending chain, so the peer can skip correctly. */
  prevSendN: number;
  /** Out-of-order arrivals: "<ratchetPubB64>:<n>" -> message key. */
  skipped: Map<string, Uint8Array>;
};

export type MessageHeader = {
  /** Our ratchet public key for this chain. */
  dh: string;
  /** Previous sending-chain length. */
  pn: number;
  /** Index within the current chain. */
  n: number;
  /** Handshake material, present only on the first message of a session. */
  ek?: string;
  ik?: string;
  ok?: string;
  /** Post-quantum: which ML-KEM prekey, and the encapsulation to it. */
  kid?: string;
  kc?: string;
};

// ─── X3DH ───────────────────────────────────────────────────────────────────

/**
 * Start a session with someone who may well be offline.
 *
 * DH4 is skipped when the server has no one-time prekey left for them. That
 * weakens the guarantee for this first message only, and matches Signal's
 * behaviour: refusing to deliver would be safer in theory and, in practice,
 * a messenger that stops working.
 */
export async function initiateSession(
  myIdentity: Identity, bundle: PreKeyBundle
): Promise<{ session: Session; header: Partial<MessageHeader> }> {
  const ok = await verifySignedPreKey(
    bundle.identitySignPub, bundle.signedPreKeyPub, bundle.signedPreKeySig
  );
  if (!ok) throw new Error('E2E3: signed prekey signature does not verify — refusing session');

  // Ephemeral: only the public half ever leaves this function.
  const ek = await generateDhKeyPair(false);

  const dh1 = await ecdh(myIdentity.dh.privateKey, bundle.signedPreKeyPub);
  const dh2 = await ecdh(ek.privateKey, bundle.identityDhPub);
  const dh3 = await ecdh(ek.privateKey, bundle.signedPreKeyPub);
  const parts = [dh1, dh2, dh3];
  if (bundle.oneTimePreKeyPub) parts.push(await ecdh(ek.privateKey, bundle.oneTimePreKeyPub));

  // Hybrid: if they offer an ML-KEM prekey (and we can do ML-KEM), encapsulate
  // to it and mix the shared secret in. Breaking this session then needs BOTH
  // P-256 and ML-KEM-768 broken — "record now, decrypt with a quantum computer
  // later" gets nothing. A prekey whose signature fails is refused, never
  // quietly skipped.
  let rootInfo = INFO_ROOT;
  let pq: { kid?: string; kc?: string } = {};
  const kem = mlkem();
  if (kem && bundle.pqPreKeyPub && bundle.pqPreKeyId && bundle.pqPreKeySig) {
    if (!(await verifyPqPreKey(bundle.identitySignPub, bundle.pqPreKeyId, bundle.pqPreKeyPub, bundle.pqPreKeySig))) {
      throw new Error('E2E3: post-quantum prekey signature does not verify — refusing session');
    }
    const { cipherText, sharedSecret } = kem.encapsulate(bundle.pqPreKeyPub);
    parts.push(sharedSecret);
    rootInfo = INFO_ROOT_PQ;
    pq = { kid: bundle.pqPreKeyId, kc: b64(cipherText) };
  }

  const sk = await hkdf(concat(...parts), new Uint8Array(32), rootInfo, 32);

  // First DH ratchet step: our fresh ratchet key against their signed prekey,
  // which is the ratchet key they are holding until they reply.
  const ratchet = await generateDhKeyPair(false);
  const shared = await ecdh(ratchet.privateKey, bundle.signedPreKeyPub);
  const derived = await hkdf(shared, sk, INFO_CHAIN, 64);

  const session: Session = {
    rootKey: derived.slice(0, 32),
    sendChain: derived.slice(32, 64),
    recvChain: null,
    ratchet,
    theirRatchetPub: bundle.signedPreKeyPub,
    sendN: 0, recvN: 0, prevSendN: 0,
    skipped: new Map(),
  };

  return {
    session,
    header: {
      ek: b64(await exportPub(ek.publicKey)),
      ik: b64(await exportPub(myIdentity.dh.publicKey)),
      ok: bundle.oneTimePreKeyId,
      ...pq,
    },
  };
}

/** The other side of the handshake, reconstructing the same root key. */
export async function receiveSession(
  myIdentity: Identity,
  mySignedPreKey: CryptoKeyPair,
  myOneTimePreKey: CryptoKeyPair | null,
  header: MessageHeader,
  /** ML-KEM secret key for header.kid, when the handshake is hybrid. */
  myPqSecret: Uint8Array | null = null
): Promise<Session> {
  if (!header.ek || !header.ik) throw new Error('E2E3: first message is missing handshake keys');
  const ekPub = unb64(header.ek);
  const ikPub = unb64(header.ik);

  const dh1 = await ecdh(mySignedPreKey.privateKey, ikPub);
  const dh2 = await ecdh(myIdentity.dh.privateKey, ekPub);
  const dh3 = await ecdh(mySignedPreKey.privateKey, ekPub);
  const parts = [dh1, dh2, dh3];
  if (myOneTimePreKey) parts.push(await ecdh(myOneTimePreKey.privateKey, ekPub));

  let rootInfo = INFO_ROOT;
  if (header.kc) {
    const kem = mlkem();
    if (!kem || !myPqSecret) throw new Error('E2E3: post-quantum handshake, but no matching ML-KEM key here');
    parts.push(kem.decapsulate(unb64(header.kc), myPqSecret));
    rootInfo = INFO_ROOT_PQ;
  }

  const sk = await hkdf(concat(...parts), new Uint8Array(32), rootInfo, 32);

  // Our signed prekey IS our first ratchet key, which is why the initiator
  // could ratchet against it before ever hearing from us.
  const session: Session = {
    rootKey: sk,
    sendChain: null,
    recvChain: null,
    ratchet: mySignedPreKey,
    theirRatchetPub: null,
    sendN: 0, recvN: 0, prevSendN: 0,
    skipped: new Map(),
  };
  return session;
}

// ─── Double Ratchet ─────────────────────────────────────────────────────────

async function dhRatchet(s: Session, theirPub: PubBytes): Promise<void> {
  s.prevSendN = s.sendN;
  s.sendN = 0;
  s.recvN = 0;
  s.theirRatchetPub = theirPub;

  // Receiving chain from our CURRENT ratchet key against their new one.
  let shared = await ecdh(s.ratchet.privateKey, theirPub);
  let derived = await hkdf(shared, s.rootKey, INFO_CHAIN, 64);
  s.rootKey = derived.slice(0, 32);
  s.recvChain = derived.slice(32, 64);

  // Then rotate ours and derive the new sending chain.
  s.ratchet = await generateDhKeyPair(false);
  shared = await ecdh(s.ratchet.privateKey, theirPub);
  derived = await hkdf(shared, s.rootKey, INFO_CHAIN, 64);
  s.rootKey = derived.slice(0, 32);
  s.sendChain = derived.slice(32, 64);
}

/** Advance the receiving chain past messages that haven't arrived yet. */
async function skipTo(s: Session, until: number): Promise<void> {
  if (!s.recvChain) return;
  if (until - s.recvN > MAX_SKIP) {
    throw new Error('E2E3: refusing to skip ' + (until - s.recvN) + ' messages');
  }
  const pub = s.theirRatchetPub ? b64(s.theirRatchetPub) : '';
  while (s.recvN < until) {
    const { messageKey, nextChain } = await chainStep(s.recvChain);
    s.skipped.set(pub + ':' + s.recvN, messageKey);
    s.recvChain = nextChain;
    s.recvN++;
  }
  // Bound the cache; oldest entries fall off first.
  while (s.skipped.size > MAX_SKIP) {
    const first = s.skipped.keys().next().value as string | undefined;
    if (first === undefined) break;
    s.skipped.delete(first);
  }
}

export async function ratchetEncrypt(
  s: Session, plaintext: string, extraHeader: Partial<MessageHeader> = {}
): Promise<{ header: MessageHeader; ciphertext: Uint8Array; iv: Uint8Array }> {
  if (!s.sendChain) throw new Error('E2E3: no sending chain — session not established');

  const { messageKey, nextChain } = await chainStep(s.sendChain);
  s.sendChain = nextChain;

  const header: MessageHeader = {
    dh: b64(await exportPub(s.ratchet.publicKey)),
    pn: s.prevSendN,
    n: s.sendN,
    ...extraHeader,
  };
  s.sendN++;

  const iv = g.crypto.getRandomValues(new Uint8Array(12)) as Uint8Array;
  const key = await subtle.importKey('raw', messageKey as BufferSource, { name: 'AES-GCM' }, false, ['encrypt']);
  // The header is authenticated but not encrypted: binding it as AAD is what
  // stops an attacker re-addressing or reordering an envelope.
  const aad = enc.encode(JSON.stringify(header));
  const ct = new Uint8Array(await subtle.encrypt(
    { name: 'AES-GCM', iv: iv as BufferSource, additionalData: aad as BufferSource, tagLength: 128 },
    key, enc.encode(plaintext) as BufferSource
  ));
  messageKey.fill(0);
  return { header, ciphertext: ct, iv };
}

export async function ratchetDecrypt(
  s: Session, header: MessageHeader, ciphertext: Uint8Array, iv: Uint8Array
): Promise<string> {
  const theirPub = unb64(header.dh);
  const cacheKey = header.dh + ':' + header.n;

  // An out-of-order message we already derived a key for.
  const cached = s.skipped.get(cacheKey);
  if (cached) {
    s.skipped.delete(cacheKey);
    return openMessage(cached, header, ciphertext, iv);
  }

  // A new ratchet public key means they replied — turn the DH ratchet.
  if (!s.theirRatchetPub || !equalCT(theirPub, s.theirRatchetPub)) {
    if (s.recvChain) await skipTo(s, header.pn);
    await dhRatchet(s, theirPub);
  }

  await skipTo(s, header.n);
  if (!s.recvChain) throw new Error('E2E3: no receiving chain');
  const { messageKey, nextChain } = await chainStep(s.recvChain);
  s.recvChain = nextChain;
  s.recvN++;
  return openMessage(messageKey, header, ciphertext, iv);
}

async function openMessage(
  mk: Uint8Array, header: MessageHeader, ct: Uint8Array, iv: Uint8Array
): Promise<string> {
  const key = await subtle.importKey('raw', mk as BufferSource, { name: 'AES-GCM' }, false, ['decrypt']);
  const aad = enc.encode(JSON.stringify(header));
  const pt = await subtle.decrypt(
    { name: 'AES-GCM', iv: iv as BufferSource, additionalData: aad as BufferSource, tagLength: 128 },
    key, ct as BufferSource
  );
  mk.fill(0);
  return dec.decode(pt);
}

// ─── Envelope ───────────────────────────────────────────────────────────────
//
//   [E2E3]<b64(JSON(meta))>|<bodyCiphertextB64>|<bodyIvB64>
//
//   meta = { v: 1, from: <sender deviceId>, to: { <deviceId>: { h, k, i } } }
//
// The body is encrypted ONCE under a fresh random key K. K is then sealed
// separately for every recipient device through that device's pairwise
// ratchet session. So the message costs one body plus ~100 bytes per device,
// and each device's copy of K is protected by its own forward-secret chain.
//
// `from` names the sending DEVICE, not just the user: sessions are pairwise,
// and without it a receiver with several sessions to the same person could not
// know which one to use. It is bound into the body's AAD.

// ─── Typed errors ───────────────────────────────────────────────────────────
//
// A caller has to tell two refusals apart: "I don't yet know who this device
// is" (sync the key log and retry — the message is pending, not failed) and
// "this is not who it claims to be" (hostile; surface it). Node's convention —
// a `code` on the Error — rather than a subclass, so it survives any transpile
// target and crosses the module boundary tools/build-e2e3-web.js creates.

/** No verified key-transparency record for the sending device. Sync, then retry. */
export const E2E3_IDENTITY_UNKNOWN = 'E2E3_IDENTITY_UNKNOWN';
/** The handshake names an identity key the key log does not state for that device. */
export const E2E3_IDENTITY_MISMATCH = 'E2E3_IDENTITY_MISMATCH';

function coded(code: string, message: string): Error {
  const e = new Error(message);
  (e as any).code = code;
  return e;
}

/** The `code` of an E2E3 error, or null. Saves callers poking at `any`. */
export function errorCode(e: unknown): string | null {
  return e && typeof e === 'object' && typeof (e as any).code === 'string' ? (e as any).code : null;
}

export type EnvelopeEntry = { h: MessageHeader; k: string; i: string };

/**
 * Marks the sender's self-copy entry. A device keeps no ratchet with itself, so
 * without this the sender could not re-read its own message after a reload.
 */
export const SELF_MARK = 'self';
/** `p: 1` = the body is padded (see padBody). Absent on older, unpadded messages. */
export type Envelope = { v: 1; from: string; p?: 1; to: Record<string, EnvelopeEntry> };
export type ParsedEnvelope = { meta: Envelope; body: Uint8Array; bodyIv: Uint8Array };

// A padded body uses a different AAD, so the `p` flag — which sits in the
// unauthenticated meta — can't be flipped by the server: remove it and the
// receiver tries the unpadded AAD, add it and the receiver tries the padded
// one, and either way the body fails to open instead of being mis-read.
const bodyAad = (from: string, padded = false) =>
  enc.encode((padded ? 'AllineE2E3 padded body|' : 'AllineE2E3 body|') + from);

// ─── Length padding ─────────────────────────────────────────────────────────
//
// Encryption hides content, not length — and length alone gives a lot away
// ("ok" vs a paragraph vs a pasted address). Every body is padded before it is
// encrypted:
//
//   [4-byte big-endian length][plaintext][zero bytes]   → total = paddedSize(4 + len)
//
//   • up to 256 bytes          → 256          (almost every chat message: one size)
//   • up to 4096 bytes         → next power of two
//   • above                    → Padmé (Nikitin et al., PETS 2019): at most
//                                ~12% overhead, leaks O(log log n) bits of length.
//
// The filler is zeros and the receiver REQUIRES zeros, so a padded body has
// exactly one valid reading. (It's inside AES-GCM, so zeros reveal nothing.)

export const PAD_MIN = 256;
export const PAD_POW2_MAX = 4096;

// Rollout switch. Reading padded bodies ships first, everywhere; sending them
// waits until every client people actually run can read them — otherwise a
// padded message reaches an older app as an envelope it cannot open. Off until
// then; tests turn it on.
let padOutgoing = false;
export function setPadOutgoing(on: boolean): void { padOutgoing = on; }
export function padOutgoingEnabled(): boolean { return padOutgoing; }

export function paddedSize(n: number): number {
  if (n <= PAD_MIN) return PAD_MIN;
  if (n <= PAD_POW2_MAX) { let s = PAD_MIN; while (s < n) s *= 2; return s; }
  const e = Math.floor(Math.log2(n));
  const sBits = Math.floor(Math.log2(e)) + 1;
  const mask = Math.pow(2, e - sBits) - 1;
  return Math.floor((n + mask) / (mask + 1)) * (mask + 1);
}

export function padBody(plain: Uint8Array): Uint8Array {
  const out = new Uint8Array(paddedSize(4 + plain.length));
  new DataView(out.buffer).setUint32(0, plain.length, false);
  out.set(plain, 4);
  return out;
}

export function unpadBody(padded: Uint8Array): Uint8Array {
  if (padded.length < 4) throw new Error('E2E3: padded body too short');
  const n = new DataView(padded.buffer, padded.byteOffset, padded.byteLength).getUint32(0, false);
  if (n > padded.length - 4) throw new Error('E2E3: padded length out of range');
  if (padded.length !== paddedSize(4 + n)) throw new Error('E2E3: padded size is not the bucket for its length');
  for (let i = 4 + n; i < padded.length; i++) if (padded[i] !== 0) throw new Error('E2E3: padding is not zeros');
  return padded.slice(4, 4 + n);
}

export function isE2E3(text: string): boolean {
  return typeof text === 'string' && text.startsWith(E2E3_TAG);
}

export function parseEnvelope(text: string): ParsedEnvelope | null {
  if (!isE2E3(text)) return null;
  const parts = text.slice(E2E3_TAG.length).split('|');
  if (parts.length !== 3) return null;
  try {
    const meta = JSON.parse(dec.decode(unb64(parts[0])));
    if (!meta || meta.v !== 1 || typeof meta.from !== 'string' || !meta.to) return null;
    if (meta.p !== undefined && meta.p !== 1) return null;
    return { meta, body: unb64(parts[1]), bodyIv: unb64(parts[2]) };
  } catch { return null; }
}

/** Seal one message for many devices. Each recipient's session is advanced. */
export async function sealEnvelope(
  fromDeviceId: string,
  recipients: { deviceId: string; session: Session; handshake?: Partial<MessageHeader> }[],
  plaintext: string,
  /**
   * A long-lived, non-extractable AES-GCM key held only by the sending device.
   * K is sealed under it so this device can read its own sent messages later.
   * Honest trade-off: this copy is NOT forward-secret — anyone who fully
   * compromises this device can read what it sent, exactly as they could read
   * any locally stored chat history. What it avoids is keeping plaintext.
   */
  selfKey?: CryptoKey,
  /** Only false to produce the older, unpadded format (test vectors). */
  pad = true
): Promise<string> {
  if (recipients.length === 0) throw new Error('E2E3: no recipients');
  const K = g.crypto.getRandomValues(new Uint8Array(32)) as Uint8Array;
  const bodyIv = g.crypto.getRandomValues(new Uint8Array(12)) as Uint8Array;
  const kKey = await subtle.importKey('raw', K as BufferSource, { name: 'AES-GCM' }, false, ['encrypt']);
  const plainBytes = enc.encode(plaintext);
  const body = new Uint8Array(await subtle.encrypt(
    { name: 'AES-GCM', iv: bodyIv as BufferSource, additionalData: bodyAad(fromDeviceId, pad) as BufferSource, tagLength: 128 },
    kKey, (pad ? padBody(plainBytes) : plainBytes) as BufferSource
  ));

  const kB64 = b64(K);
  const to: Record<string, EnvelopeEntry> = {};
  for (const r of recipients) {
    const sealed = await ratchetEncrypt(r.session, kB64, r.handshake || {});
    to[r.deviceId] = { h: sealed.header, k: b64(sealed.ciphertext), i: b64(sealed.iv) };
  }
  if (selfKey) {
    const iv = g.crypto.getRandomValues(new Uint8Array(12)) as Uint8Array;
    const ct = new Uint8Array(await subtle.encrypt(
      { name: 'AES-GCM', iv: iv as BufferSource, additionalData: bodyAad(fromDeviceId) as BufferSource, tagLength: 128 },
      selfKey, K as BufferSource
    ));
    to[fromDeviceId] = { h: { dh: SELF_MARK, pn: 0, n: 0 }, k: b64(ct), i: b64(iv) };
  }
  K.fill(0);

  const meta: Envelope = pad ? { v: 1, from: fromDeviceId, p: 1, to } : { v: 1, from: fromDeviceId, to };
  return E2E3_TAG + b64(enc.encode(JSON.stringify(meta))) + '|' + b64(body) + '|' + b64(bodyIv);
}

/** Recover the body from the sender's own self-copy. */
export async function openSelfCopy(p: ParsedEnvelope, myDeviceId: string, selfKey: CryptoKey): Promise<string> {
  const entry = p.meta.to[myDeviceId];
  if (!entry || entry.h.dh !== SELF_MARK || p.meta.from !== myDeviceId) {
    throw new Error('E2E3: no self-copy for this device');
  }
  const K = new Uint8Array(await subtle.decrypt(
    { name: 'AES-GCM', iv: unb64(entry.i) as BufferSource, additionalData: bodyAad(myDeviceId) as BufferSource, tagLength: 128 },
    selfKey, unb64(entry.k) as BufferSource
  ));
  return openBody(p, K);
}

/** Decrypt (and, if padded, unpad) the body under the recovered message key K. Wipes K. */
async function openBody(p: ParsedEnvelope, K: Uint8Array): Promise<string> {
  const kKey = await subtle.importKey('raw', K as BufferSource, { name: 'AES-GCM' }, false, ['decrypt']);
  K.fill(0);
  const padded = p.meta.p === 1;
  const pt = new Uint8Array(await subtle.decrypt(
    { name: 'AES-GCM', iv: p.bodyIv as BufferSource, additionalData: bodyAad(p.meta.from, padded) as BufferSource, tagLength: 128 },
    kKey, p.body as BufferSource
  ));
  return dec.decode(padded ? unpadBody(pt) : pt);
}

/** A fresh self-copy key. Non-extractable: it never leaves the device. */
export async function generateSelfKey(): Promise<CryptoKey> {
  return subtle.generateKey({ name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']) as Promise<CryptoKey>;
}

/** Recover the body using this device's entry and a session. Mutates `session`. */
export async function openEnvelope(p: ParsedEnvelope, myDeviceId: string, session: Session): Promise<string> {
  const entry = p.meta.to[myDeviceId];
  if (!entry) throw new Error('E2E3: message is not addressed to this device');
  const kB64 = await ratchetDecrypt(session, entry.h, unb64(entry.k), unb64(entry.i));
  return openBody(p, unb64(kB64));
}

// ─── Session manager ────────────────────────────────────────────────────────
//
// The ratchet above is correct in isolation. What breaks real deployments is
// everything around it, so this layer exists to handle exactly those cases:
//
//   • LOST FIRST MESSAGE. A session keeps attaching its handshake (ek/ik/ok) to
//     every message until the other side replies, so any one of them can
//     establish the session — not only the first.
//
//   • CROSSED HANDSHAKES. Two devices that start a session with each other at
//     the same moment each end up holding two. Up to MAX_STATES are kept per
//     peer device; decryption tries each, and whichever works is promoted, so
//     both sides converge on one pair without either being thrown away early.
//
//   • FAILED DECRYPTS MUST NOT CORRUPT STATE. Every attempt runs on a CLONE and
//     is committed only on success. Otherwise a single garbled or hostile
//     message could advance a chain past the point the real sender is at, and
//     every later message would fail — silently, permanently.
//
//   • DUPLICATES. A prekey message whose base key has already produced a
//     session is not used to create a second one; that would re-consume a
//     one-time prekey and fork the conversation.

export type SessionState = {
  session: Session;
  /** Base key of the prekey message that created this state, for dedupe. */
  ek?: string;
  /** Handshake to attach to outgoing messages until the peer replies. */
  pending?: Partial<MessageHeader>;
};

export interface E2E3Store {
  identity(): Promise<Identity>;
  /** Current signed prekey first, then the previous one (grace period). */
  signedPreKeys(): Promise<CryptoKeyPair[]>;
  oneTimePreKey(id: string): Promise<CryptoKeyPair | null>;
  deleteOneTimePreKey(id: string): Promise<void>;
  /** States for one peer DEVICE, newest/preferred first. Key is "user/deviceId". */
  load(peer: string): Promise<SessionState[]>;
  save(peer: string, states: SessionState[]): Promise<void>;
  /** Optional: enables re-reading this device's own sent messages. */
  selfKey?(): Promise<CryptoKey | null>;
  /** Optional (post-quantum): the 64-byte seed of an ML-KEM prekey, by id. */
  pqPreKey?(id: string): Promise<Uint8Array | null>;
  /** Called once a handshake using it succeeds. One-time keys go; the last-resort key stays. */
  deletePqPreKey?(id: string): Promise<void>;
}

const MAX_STATES = 3;

export function cloneSession(s: Session): Session {
  return {
    rootKey: s.rootKey.slice(),
    sendChain: s.sendChain ? s.sendChain.slice() : null,
    recvChain: s.recvChain ? s.recvChain.slice() : null,
    ratchet: s.ratchet,                 // keypairs are replaced, never mutated
    theirRatchetPub: s.theirRatchetPub ? s.theirRatchetPub.slice() : null,
    sendN: s.sendN, recvN: s.recvN, prevSendN: s.prevSendN,
    skipped: new Map(Array.from(s.skipped, ([k, v]) => [k, v.slice()] as [string, Uint8Array])),
  };
}

export const peerKey = (username: string, deviceId: string) =>
  String(username).toLowerCase() + '/' + deviceId;

/**
 * Encrypt one message to a set of devices, creating sessions where needed.
 *
 * @param targets every recipient device, INCLUDING the sender's own other
 *   devices so they can read what was sent. `bundle` is called only when there
 *   is no session yet, and pops a one-time prekey on the server.
 */
export async function encryptMessage(
  store: E2E3Store,
  myDeviceId: string,
  targets: { username: string; deviceId: string; bundle: () => Promise<PreKeyBundle> }[],
  plaintext: string
): Promise<string> {
  const me = await store.identity();
  const recipients: { deviceId: string; session: Session; handshake?: Partial<MessageHeader> }[] = [];
  const commits: { peer: string; states: SessionState[] }[] = [];

  for (const t of targets) {
    if (t.deviceId === myDeviceId) continue;         // never to ourselves
    const peer = peerKey(t.username, t.deviceId);
    const states = await store.load(peer);
    let state = states[0];
    if (!state || !state.session.sendChain) {
      const { session, header } = await initiateSession(me, await t.bundle());
      state = { session, pending: header, ek: header.ek };
      states.unshift(state);
    }
    recipients.push({ deviceId: t.deviceId, session: state.session, handshake: state.pending });
    commits.push({ peer, states });
  }

  const selfKey = store.selfKey ? await store.selfKey() : null;
  const envelope = await sealEnvelope(myDeviceId, recipients, plaintext, selfKey || undefined, padOutgoing);
  // Sending chains advanced inside sealEnvelope; persist them. A send that then
  // fails in transit only leaves a gap, which the receiver's skip cache absorbs.
  for (const c of commits) await store.save(c.peer, c.states.slice(0, MAX_STATES));
  return envelope;
}

/**
 * The identity keys the KEY TRANSPARENCY LOG states for one device, base64 —
 * `ikd` / `iks` of KtDeviceKeys. `dh` is what a prekey header's `ik` must equal.
 *
 * `sign` is accepted for completeness and future binding but is NOT compared:
 * nothing in the handshake transmits a signing key, so there is nothing to
 * compare it against. Do not read its presence as a check.
 */
export type PeerIdentity = { dh: string; sign?: string };

/**
 * Authenticate the device a prekey message claims to come from.
 *
 * Without this, decryptMessage builds a session out of whatever identity the
 * header names, so anyone who can place bytes on the wire — the server very
 * much included — forges a handshake "from" any device, and that forged session
 * is then promoted to states[0] and used for every reply.
 *
 * Nothing that mutates state may run before this returns.
 */
function assertSenderIdentity(
  expected: PeerIdentity | null | undefined, headerIk: string, user: string, deviceId: string
): void {
  const who = String(user).toLowerCase() + '/' + deviceId;
  if (!expected || typeof expected.dh !== 'string' || !expected.dh) {
    throw coded(E2E3_IDENTITY_UNKNOWN,
      'E2E3: no verified identity for ' + who + ' — sync the key log and retry');
  }
  if (typeof headerIk !== 'string') {
    throw coded(E2E3_IDENTITY_MISMATCH, 'E2E3: handshake identity for ' + who + ' is not a string');
  }
  let got: Uint8Array, want: Uint8Array;
  try { got = unb64(headerIk); want = unb64(expected.dh); }
  catch { throw coded(E2E3_IDENTITY_MISMATCH, 'E2E3: identity key for ' + who + ' is malformed'); }
  if (!equalCT(got, want)) {
    throw coded(E2E3_IDENTITY_MISMATCH,
      'E2E3: handshake identity for ' + who + ' is not the one the key log states');
  }
}

/**
 * Decrypt an E2E3 message from `senderUsername`.
 * Throws when this device cannot read it — the caller shows that honestly
 * rather than rendering nothing.
 *
 * @param expected what the VERIFIED key-transparency state says the sending
 *   device's identity keys are. Required, because a prekey message creates a
 *   session out of the identity it names. Pass null only when the log genuinely
 *   has no record: that throws E2E3_IDENTITY_UNKNOWN, which the caller should
 *   treat as "sync the log and retry", keeping the message pending rather than
 *   failing it.
 *
 *   It MUST NOT come from the server-served device list. That list is precisely
 *   what a hostile server controls, so checking against it authenticates
 *   nothing.
 */
export async function decryptMessage(
  store: E2E3Store,
  myDeviceId: string,
  senderUsername: string,
  text: string,
  expected: PeerIdentity | null
): Promise<string> {
  const p = parseEnvelope(text);
  if (!p) throw new Error('E2E3: not an E2E3 envelope');
  const entry = p.meta.to[myDeviceId];
  if (!entry) throw new Error('E2E3: message is not addressed to this device');

  // Our own message, read back via the self-copy — no session involved.
  if (p.meta.from === myDeviceId && entry.h.dh === SELF_MARK) {
    const selfKey = store.selfKey ? await store.selfKey() : null;
    if (!selfKey) throw new Error('E2E3: this device has lost its self-copy key');
    return openSelfCopy(p, myDeviceId, selfKey);
  }

  const peer = peerKey(senderUsername, p.meta.from);
  const states = await store.load(peer);

  // 1. An existing session, each tried on a clone.
  for (let i = 0; i < states.length; i++) {
    const trial = cloneSession(states[i].session);
    try {
      const pt = await openEnvelope(p, myDeviceId, trial);
      const hit: SessionState = { ...states[i], session: trial, pending: undefined };
      states.splice(i, 1);
      states.unshift(hit);                // promote: this is the pair that works
      await store.save(peer, states.slice(0, MAX_STATES));
      return pt;
    } catch { /* not this one */ }
  }

  // 2. A prekey message we haven't built a session from yet.
  const h = entry.h;
  if (!h.ek || !h.ik) throw new Error('E2E3: no session can decrypt this message');

  // Authenticate the sender BEFORE anything is built from their handshake.
  // Everything below this line is state-changing — a session, a saved state, a
  // consumed one-time or ML-KEM prekey — and none of it may happen for an
  // identity the key log does not state.
  assertSenderIdentity(expected, h.ik, senderUsername, p.meta.from);

  if (states.some((s) => s.ek === h.ek)) {
    throw new Error('E2E3: duplicate of a message this device has already consumed');
  }

  const me = await store.identity();
  const opk = h.ok ? await store.oneTimePreKey(h.ok) : null;
  if (h.ok && !opk) throw new Error('E2E3: one-time prekey ' + h.ok + ' is no longer held');
  let pqSecret: Uint8Array | null = null;
  if (h.kc) {
    const kem = mlkem();
    const seed = h.kid && store.pqPreKey ? await store.pqPreKey(h.kid) : null;
    if (!kem || !seed) throw new Error('E2E3: post-quantum prekey ' + h.kid + ' is not held');
    pqSecret = kem.keygen(seed).secretKey;
  }

  // The sender used whichever signed prekey was current when they fetched the
  // bundle; after a rotation that may be the previous one.
  for (const spk of await store.signedPreKeys()) {
    const session = await receiveSession(me, spk, opk, h, pqSecret);
    try {
      const pt = await openEnvelope(p, myDeviceId, session);
      if (h.ok) await store.deleteOneTimePreKey(h.ok);   // only once it WORKED
      if (h.kid && store.deletePqPreKey) await store.deletePqPreKey(h.kid);
      states.unshift({ session, ek: h.ek });
      await store.save(peer, states.slice(0, MAX_STATES));
      return pt;
    } catch { /* try the previous signed prekey */ }
  }
  throw new Error('E2E3: could not establish a session from this message');
}

// ─── Safety number ──────────────────────────────────────────────────────────

/**
 * A stable fingerprint over BOTH identity keys of both parties.
 *
 * @deprecated No client displays this (checked 2026-10-05: the Android and web
 * wrappers have no callers; people compare the ACCOUNT security code below).
 * It also carries the same 16-bit-per-block weakness securityCodeV2 fixes.
 * Kept unchanged only because its output is frozen in e2e3-vectors.json.
 *
 * Sorted so each side computes the same digits without agreeing who is "first",
 * and covering the signing key as well as the DH key — substituting either one
 * is a full impersonation, so both must be inside what the user compares.
 */
export async function safetyNumber(
  mine: { sign: PubBytes; dh: PubBytes }, theirs: { sign: PubBytes; dh: PubBytes }
): Promise<string> {
  const a = b64(concat(mine.sign, mine.dh));
  const b = b64(concat(theirs.sign, theirs.dh));
  const joined = a < b ? a + b : b + a;
  const digest = new Uint8Array(await subtle.digest('SHA-256', enc.encode(joined) as BufferSource));
  let out = '';
  for (let i = 0; i < 6; i++) {
    const n = ((digest[i * 2] << 8) | digest[i * 2 + 1]) % 100000;
    out += String(n).padStart(5, '0');
  }
  return out;                    // 30 digits, shown in groups of five
}

// ─── Security code (what two people actually compare) ──────────────────────
//
// safetyNumber() above covers one pair of DEVICES. People compare ACCOUNTS, and
// an account here is a set of devices — each with its own keys. So the code a
// user verifies covers every trusted device on both accounts: its id, its RSA
// key (what E2E2 wraps to) and its E2E3 identity keys (what E2E3 trusts).
//
// That is the point of it. The server hands out device lists; a server that
// quietly adds a device to someone's account can read everything sent to them
// from then on, under either protocol. Any added, removed or re-keyed device
// changes that account's fingerprint, and so the code.
//
// Verification is stored against the OTHER account's fingerprint alone, so
// cleaning up your own devices doesn't undo your verification of them.

/** One trusted device as listed by GET /devices/:username. */
export type AccountDevice = { deviceId: string; publicKey?: string; ikSign?: string; ikDh?: string };

const SECURITY_INFO = 'AllineSafety v1|';
const QR_PREFIX = 'alline-verify:1:';
const SECURITY_INFO_V2 = 'AllineSafety v2|';
const QR_PREFIX_V2 = 'alline-verify:2:';

function toHex(b: Uint8Array): string {
  let out = '';
  for (let i = 0; i < b.length; i++) out += b[i].toString(16).padStart(2, '0');
  return out;
}

function thirtyDigits(digest: Uint8Array): string {
  let out = '';
  for (let i = 0; i < 6; i++) {
    const n = ((digest[i * 2] << 8) | digest[i * 2 + 1]) % 100000;
    out += String(n).padStart(5, '0');
  }
  return out;
}

/**
 * SHA-256 (hex) over an account's whole trusted-device set. Lines are sorted,
 * so the order the server lists devices in doesn't matter; missing keys are
 * empty fields, so an E2E2-only device still pins its RSA key.
 */
export async function accountFingerprint(username: string, devices: AccountDevice[]): Promise<string> {
  const lines = devices
    .map((d) => [d.deviceId, d.publicKey || '', d.ikSign || '', d.ikDh || ''].join('|'))
    .sort();
  const text = SECURITY_INFO + String(username).toLowerCase() + '\n' + lines.join('\n');
  return toHex(new Uint8Array(await subtle.digest('SHA-256', enc.encode(text) as BufferSource)));
}

/**
 * The 30-digit code for two account fingerprints. Symmetric: both sides agree.
 *
 * v1. Each 5-digit block comes from 16 bits, so only 65,536 of its 100,000
 * values can ever appear and the whole code carries 96 bits. Superseded by
 * securityCodeV2; still what clients display until the switch below flips,
 * so two people on different app versions still see the same digits.
 */
export async function securityCode(fpA: string, fpB: string): Promise<string> {
  const joined = fpA < fpB ? fpA + fpB : fpB + fpA;
  return thirtyDigits(new Uint8Array(await subtle.digest('SHA-256', enc.encode(joined) as BufferSource)));
}

/**
 * Thirty digits that belong to ONE account: six 5-digit blocks, each taken
 * from 40 bits of SHA-256 (2^40 mod 100000 leaves a bias under 1e-7, so every
 * value 0..99999 occurs). About 99.7 bits per account.
 */
async function accountDigits(fp: string): Promise<string> {
  const d = new Uint8Array(await subtle.digest('SHA-256', enc.encode(SECURITY_INFO_V2 + fp) as BufferSource));
  let out = '';
  for (let i = 0; i < 6; i++) {
    let n = 0;
    for (let j = 0; j < 5; j++) n = n * 256 + d[i * 5 + j];   // < 2^40, exact in a double
    out += String(n % 100000).padStart(5, '0');
  }
  return out;
}

/**
 * v2: 60 digits, 30 per account. Each half depends on one account alone, so a
 * change on one side changes exactly half the code — and the half that stayed
 * put tells you whose devices moved.
 *
 * The halves are ordered by USERNAME, not by fingerprint. Ordering by
 * fingerprint made the halves swap places whenever one account's fingerprint
 * changed, so the half that hadn't changed appeared to move — exactly when
 * someone is trying to work out whose devices changed. Usernames are unique,
 * so the two people always agree on the order.
 */
export async function securityCodeV2(userA: string, fpA: string, userB: string, fpB: string): Promise<string> {
  const a = String(userA).toLowerCase(), b = String(userB).toLowerCase();
  const [x, y] = a < b ? [fpA, fpB] : [fpB, fpA];
  return (await accountDigits(x)) + (await accountDigits(y));
}

/**
 * Which code clients DISPLAY. Reading both is always on (a scanned QR says its
 * own version); showing v2 waits until every port can compare it — otherwise
 * two people on different app versions would see different digits and believe
 * their chat had been intercepted. Same rollout as setPadOutgoing.
 */
let displayCodeV2 = false;
export function setSecurityCodeV2(on: boolean): void { displayCodeV2 = !!on; }
export function securityCodeV2Displayed(): boolean { return displayCodeV2; }

/** The code to show on screen and in the QR, per the switch above. */
export async function displaySecurityCode(userA: string, fpA: string, userB: string, fpB: string): Promise<string> {
  return displayCodeV2 ? securityCodeV2(userA, fpA, userB, fpB) : securityCode(fpA, fpB);
}

/** The same version of the code a scanned QR carries, for comparison. */
export async function securityCodeFor(
  version: 1 | 2, userA: string, fpA: string, userB: string, fpB: string
): Promise<string> {
  return version === 2 ? securityCodeV2(userA, fpA, userB, fpB) : securityCode(fpA, fpB);
}

/** What the QR shows: who is showing it, who it's for, and the code. The
 *  version follows the code's length — 30 digits v1, 60 digits v2. */
export function securityQr(from: string, to: string, code: string): string {
  const prefix = code.length === 60 ? QR_PREFIX_V2 : QR_PREFIX;
  return prefix + String(from).toLowerCase() + ':' + String(to).toLowerCase() + ':' + code;
}

export function parseSecurityQr(text: string): { from: string; to: string; code: string; version: 1 | 2 } | null {
  if (typeof text !== 'string') return null;
  const version: 1 | 2 | 0 = text.startsWith(QR_PREFIX_V2) ? 2 : text.startsWith(QR_PREFIX) ? 1 : 0;
  if (!version) return null;
  const parts = text.slice((version === 2 ? QR_PREFIX_V2 : QR_PREFIX).length).split(':');
  const digits = version === 2 ? /^\d{60}$/ : /^\d{30}$/;
  if (parts.length !== 3 || !digits.test(parts[2])) return null;
  return { from: parts[0], to: parts[1], code: parts[2], version };
}

// ─── Key transparency: verifying the public log (see server/src/kt.ts) ──────
//
// The server keeps an append-only log of every account's devices, hashed into
// a Merkle tree whose root it signs. These functions are the CLIENT side: they
// check the signed head against a key pinned in the app, re-derive the root
// from the entries themselves (so history can't be rewritten under a client
// that has synced before), replay the log — checking every approval signature
// and every fingerprint — and compare a served device list with what the log
// says. Same code on every client; the web runs exactly this.

export type KtDeviceKeys = { pk: string; iks?: string; ikd?: string; pq?: boolean };
export type KtState = Map<string, Map<string, KtDeviceKeys>>;
export type KtProblem = {
  seq: number; user: string; dev: string;
  kind: 'fp-mismatch' | 'unsigned-add' | 'unknown-signer' | 'bad-signature' | 'unsigned-keys' | 'bad-entry';
};

const KT_ADD = 'AllineKT v1 add|';
const KT_KEYS = 'AllineKT v1 keys|';

async function sha256(b: Uint8Array): Promise<Uint8Array> {
  return new Uint8Array(await subtle.digest('SHA-256', b as BufferSource));
}

export async function ktLeafHash(entry: string): Promise<Uint8Array> {
  return sha256(concat(new Uint8Array([0]), enc.encode(entry)));
}

/** RFC 6962 Merkle tree hash over leaf hashes — identical to the server's. */
export async function ktMerkleRoot(leaves: Uint8Array[]): Promise<Uint8Array> {
  if (leaves.length === 0) return sha256(new Uint8Array(0));
  if (leaves.length === 1) return leaves[0];
  let k = 1;
  while (k * 2 < leaves.length) k *= 2;
  const l = await ktMerkleRoot(leaves.slice(0, k));
  const r = await ktMerkleRoot(leaves.slice(k));
  return sha256(concat(new Uint8Array([1]), l, r));
}

/** The signed tree head, if its signature verifies under the pinned key. */
export async function ktVerifySth(
  sth: string, sigB64: string, pinnedKeyB64: string
): Promise<{ size: number; root: string; at: number } | null> {
  try {
    const key = await importSignPub(unb64(pinnedKeyB64));
    const ok = await subtle.verify(
      { name: 'ECDSA', hash: 'SHA-256' }, key, unb64(sigB64) as BufferSource, enc.encode(sth) as BufferSource
    );
    if (!ok) return null;
    const h = JSON.parse(sth);
    if (h.v !== 1 || typeof h.size !== 'number' || typeof h.root !== 'string') return null;
    return { size: h.size, root: h.root, at: h.at };
  } catch { return null; }
}

export async function ktKeyHash(k: KtDeviceKeys): Promise<string> {
  // "|pq" only when set, so every pre-PQ signature still verifies.
  return toHex(await sha256(enc.encode(k.pk + '|' + (k.iks || '') + '|' + (k.ikd || '') + (k.pq ? '|pq' : ''))));
}

async function rsaVerify(spkiB64: string, message: string, sigB64: string): Promise<boolean> {
  try {
    const key = await subtle.importKey(
      'spki', unb64(spkiB64) as BufferSource, { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }, false, ['verify']
    );
    return await subtle.verify('RSASSA-PKCS1-v1_5', key, unb64(sigB64) as BufferSource, enc.encode(message) as BufferSource);
  } catch { return false; }
}

async function ktFingerprintOf(user: string, devs: Map<string, KtDeviceKeys>): Promise<string> {
  return accountFingerprint(user, [...devs.entries()].map(([id, k]) => ({
    deviceId: id, publicKey: k.pk, ikSign: k.iks, ikDh: k.ikd,
  })));
}

/**
 * Apply entries (starting at `nextSeq`) and report everything that doesn't
 * check out. The state is updated in place.
 *
 * `genesisOpen`: true until the first non-genesis entry. "genesis" is only
 * believed as the unbroken opening block of the log — otherwise a server could
 * slip a device in later just by labelling it genesis.
 */
export async function ktReplay(
  entries: string[], state: KtState, nextSeq: number, genesisOpen: boolean
): Promise<{ nextSeq: number; problems: KtProblem[]; genesisOpen: boolean }> {
  const problems: KtProblem[] = [];
  let seq = nextSeq;
  for (const line of entries) {
    let e: any;
    try { e = JSON.parse(line); } catch { e = null; }
    if (!e || e.seq !== seq || typeof e.user !== 'string' || typeof e.dev !== 'string') {
      problems.push({ seq, user: e?.user || '', dev: e?.dev || '', kind: 'bad-entry' });
      seq++;
      continue;
    }
    if (e.signer !== 'genesis') genesisOpen = false;
    // An account that has ever appeared in the log can't be "first use" again:
    // wiping every device and adding one is exactly what a takeover looks like.
    const seenBefore = state.has(e.user);
    let devs = state.get(e.user);
    if (!devs) { devs = new Map(); state.set(e.user, devs); }
    const before = new Map(devs);
    if (e.op === 'remove') {
      devs.delete(e.dev);
    } else {
      const k: KtDeviceKeys = { pk: e.pk || '', iks: e.iks, ikd: e.ikd, pq: e.pq === 1 };
      const had = devs.has(e.dev);
      devs.set(e.dev, k);
      if (e.op === 'add' || !had) {
        if (e.signer === 'genesis') {
          if (!genesisOpen) problems.push({ seq, user: e.user, dev: e.dev, kind: 'unknown-signer' });
        } else if (e.signer === 'tofu') {
          if (seenBefore) problems.push({ seq, user: e.user, dev: e.dev, kind: 'unknown-signer' });
        } else if (!e.signer || !e.sig) {
          problems.push({ seq, user: e.user, dev: e.dev, kind: 'unsigned-add' });
        } else {
          const signer = before.get(e.signer);
          if (!signer) problems.push({ seq, user: e.user, dev: e.dev, kind: 'unknown-signer' });
          else if (!(await rsaVerify(signer.pk, KT_ADD + e.user + '|' + e.dev + '|' + (await ktKeyHash(k)), e.sig)))
            problems.push({ seq, user: e.user, dev: e.dev, kind: 'bad-signature' });
        }
      } else {
        // Re-keyed: should be signed by the device itself — except when the only
        // change is GAINING post-quantum capability. That can only make senders
        // insist on ML-KEM; it can't weaken anything. Losing it (the downgrade)
        // still needs the device's signature.
        const self = before.get(e.dev);
        const onlyGainedPq = !!self && self.pk === k.pk && (self.iks || '') === (k.iks || '') &&
          (self.ikd || '') === (k.ikd || '') && !self.pq && !!k.pq;
        const ok = onlyGainedPq || (e.signer === e.dev && e.sig && self &&
          (await rsaVerify(self.pk, KT_KEYS + e.user + '|' + e.dev + '|' + (await ktKeyHash(k)), e.sig)));
        if (!ok) problems.push({ seq, user: e.user, dev: e.dev, kind: 'unsigned-keys' });
      }
    }
    if ((await ktFingerprintOf(e.user, devs)) !== e.fp) problems.push({ seq, user: e.user, dev: e.dev, kind: 'fp-mismatch' });
    seq++;
  }
  return { nextSeq: seq, problems, genesisOpen };
}

/** Does a served device list say exactly what the log says for this account? */
export function ktMatches(state: KtState, user: string, devices: (AccountDevice & { pq?: boolean })[]): boolean {
  const logged = state.get(String(user).toLowerCase()) || new Map<string, KtDeviceKeys>();
  if (logged.size !== devices.length) return false;
  for (const d of devices) {
    const k = logged.get(d.deviceId);
    if (!k || k.pk !== (d.publicKey || '') || (k.iks || '') !== (d.ikSign || '') || (k.ikd || '') !== (d.ikDh || '')) return false;
    if (!!k.pq !== !!d.pq) return false;
  }
  return true;
}

/**
 * The log says this device publishes ML-KEM prekeys. A sender that sees this
 * must NOT start a classical session with it — a bundle without an ML-KEM key
 * for such a device is the server withholding it.
 */
export function ktDevicePq(state: KtState, user: string, deviceId: string): boolean {
  return !!state.get(String(user).toLowerCase())?.get(deviceId)?.pq;
}

/** Hex of an arbitrary hash, for comparing roots. */
export function ktHex(b: Uint8Array): string { return toHex(b); }
