"use strict";
// ═══════════════════════════════════════════════════════════════════════════
//  Key transparency — a public, append-only log of every account's devices
// ═══════════════════════════════════════════════════════════════════════════
//
// The one thing end-to-end encryption can't protect against on its own is the
// server that hands out the keys. A server that quietly adds a device to Bob's
// account gets a copy of everything sent to Bob from then on, and nothing in
// the ciphertext looks wrong. Security codes catch it only if people compare
// them.
//
// This log makes that attack visible to software, automatically:
//
//   • Every change to an account's trusted devices — added, removed, re-keyed —
//     is an entry in one append-only log. Entries are hashed into a Merkle tree
//     (RFC 6962 hashing) and the root is signed.
//   • Clients keep a copy of the log. Each sync re-derives the root from the
//     entries they already hold plus the new ones, so the server can't rewrite
//     history without every client that synced before noticing.
//   • Before trusting a contact's device list, a client checks it is exactly
//     what the log says. A device the server serves but hasn't published is
//     caught — and publishing it is a permanent, public record.
//   • An account's own devices watch the log for their account: a device added
//     without a signature from one of their devices, or keys replaced on this
//     very device, raises an alert on the owner's own screen.
//   • Additions carry a signature from the approving device's key, so a
//     device can only join with the real owner's say-so — unless the log
//     shows otherwise, for everyone to see.
//
// The log is fed by a RECONCILER, not by hooks at every mutation: before any
// device list is served, the live set is compared with the log and every
// difference is appended. That makes it structurally impossible for an honest
// server to serve a state it hasn't logged, however a device record changed.
//
// Entry (the exact JSON string is the leaf — clients hash what they receive):
//   {"seq","at","user","op":"add"|"keys"|"remove","dev","pk","iks","ikd","fp","signer","sig"}
//   pk/iks/ikd: RSA SPKI / E2E3 identity keys (absent on remove)
//   fp:     accountFingerprint of the account's trusted set AFTER this entry
//   signer: "genesis" | "tofu" | <deviceId> | null   (null = not signed by a device)
var __importDefault = (this && this.__importDefault) || function (mod) {
    return (mod && mod.__esModule) ? mod : { "default": mod };
};
Object.defineProperty(exports, "__esModule", { value: true });
exports.KtLog = exports.leafHash = exports.KEYS_PREFIX = exports.ADD_PREFIX = void 0;
exports.keyHash = keyHash;
exports.addMessage = addMessage;
exports.keysMessage = keysMessage;
exports.ktAccountFingerprint = ktAccountFingerprint;
exports.merkleRoot = merkleRoot;
const crypto_1 = __importDefault(require("crypto"));
const fs_1 = __importDefault(require("fs"));
const path_1 = __importDefault(require("path"));
exports.ADD_PREFIX = 'AllineKT v1 add|';
exports.KEYS_PREFIX = 'AllineKT v1 keys|';
/** Short commitment to one device's keys — what approvers sign. */
function keyHash(k) {
    // "|pq" is appended only when set, so every pre-PQ signature still verifies.
    return crypto_1.default.createHash('sha256')
        .update(k.pk + '|' + (k.iks || '') + '|' + (k.ikd || '') + (k.pq ? '|pq' : '')).digest('hex');
}
function addMessage(user, dev, k) {
    return exports.ADD_PREFIX + user.toLowerCase() + '|' + dev + '|' + keyHash(k);
}
function keysMessage(user, dev, k) {
    return exports.KEYS_PREFIX + user.toLowerCase() + '|' + dev + '|' + keyHash(k);
}
/**
 * The account fingerprint over a device set — the SAME digest the 30-digit
 * security code is built from (E2E3.accountFingerprint), computed synchronously
 * here. kt.test.ts keeps the two in lockstep.
 */
function ktAccountFingerprint(user, devs, ids) {
    const lines = ids.map((id) => {
        const k = devs.get(id);
        return [id, k.pk || '', k.iks || '', k.ikd || ''].join('|');
    }).sort();
    return crypto_1.default.createHash('sha256')
        .update('AllineSafety v1|' + user.toLowerCase() + '\n' + lines.join('\n'), 'utf8').digest('hex');
}
// ── Merkle tree (RFC 6962 §2.1) ─────────────────────────────────────────────
const H = (b) => crypto_1.default.createHash('sha256').update(b).digest();
const leafHash = (entry) => H(Buffer.concat([Buffer.from([0]), Buffer.from(entry, 'utf8')]));
exports.leafHash = leafHash;
const nodeHash = (l, r) => H(Buffer.concat([Buffer.from([1]), l, r]));
function merkleRoot(leaves) {
    if (leaves.length === 0)
        return H(Buffer.alloc(0));
    if (leaves.length === 1)
        return leaves[0];
    let k = 1;
    while (k * 2 < leaves.length)
        k *= 2;
    return nodeHash(merkleRoot(leaves.slice(0, k)), merkleRoot(leaves.slice(k)));
}
// ── The log ────────────────────────────────────────────────────────────────
class KtLog {
    fingerprint;
    entries = [];
    leaves = [];
    /** user → deviceId → keys, as the log currently states it. */
    state = new Map();
    file;
    keyFile;
    priv;
    pubRaw;
    rootCache = null;
    /** Signatures handed in by approving devices, waiting for their entry. */
    pendingSigs = new Map();
    constructor(dataDir, fingerprint) {
        this.fingerprint = fingerprint;
        this.file = path_1.default.join(dataDir, 'kt-log.jsonl');
        this.keyFile = path_1.default.join(dataDir, 'kt-signing.pem');
        this.loadKey();
        this.loadLog();
    }
    loadKey() {
        if (fs_1.default.existsSync(this.keyFile)) {
            this.priv = crypto_1.default.createPrivateKey(fs_1.default.readFileSync(this.keyFile, 'utf8'));
        }
        else {
            const { privateKey } = crypto_1.default.generateKeyPairSync('ec', { namedCurve: 'P-256' });
            fs_1.default.writeFileSync(this.keyFile, privateKey.export({ type: 'pkcs8', format: 'pem' }), { mode: 0o600 });
            this.priv = privateKey;
        }
        try {
            fs_1.default.chmodSync(this.keyFile, 0o600);
        }
        catch { /* best effort */ }
        const jwk = crypto_1.default.createPublicKey(this.priv).export({ format: 'jwk' });
        const raw = Buffer.concat([Buffer.from([4]), Buffer.from(jwk.x, 'base64url'), Buffer.from(jwk.y, 'base64url')]);
        this.pubRaw = raw.toString('base64');
    }
    loadLog() {
        if (!fs_1.default.existsSync(this.file))
            return;
        const lines = fs_1.default.readFileSync(this.file, 'utf8').split('\n').filter((l) => l.length > 0);
        for (const line of lines)
            this.apply(line);
    }
    apply(line) {
        const e = JSON.parse(line);
        if (e.seq !== this.entries.length)
            throw new Error(`KT log corrupt: expected seq ${this.entries.length}, got ${e.seq}`);
        this.entries.push(line);
        this.leaves.push((0, exports.leafHash)(line));
        let devs = this.state.get(e.user);
        if (!devs) {
            devs = new Map();
            this.state.set(e.user, devs);
        }
        if (e.op === 'remove')
            devs.delete(e.dev);
        else
            devs.set(e.dev, { pk: e.pk || '', iks: e.iks, ikd: e.ikd, pq: e.pq === 1 });
    }
    append(e) {
        const full = { seq: this.entries.length, at: Date.now(), ...e };
        // Fixed key order: the string itself is the leaf.
        const o = {
            seq: full.seq, at: full.at, user: full.user, op: full.op, dev: full.dev,
        };
        if (full.op !== 'remove') {
            o.pk = full.pk;
            if (full.iks)
                o.iks = full.iks;
            if (full.ikd)
                o.ikd = full.ikd;
            if (full.pq)
                o.pq = 1;
        }
        o.fp = full.fp;
        o.signer = full.signer;
        if (full.sig)
            o.sig = full.sig;
        const line = JSON.stringify(o);
        fs_1.default.appendFileSync(this.file, line + '\n', { mode: 0o600 });
        this.apply(line);
        this.rootCache = null;
    }
    /** An approving device's signature for an addition it vouched for. */
    offerSignature(user, dev, k, signer, sig) {
        this.pendingSigs.set(user.toLowerCase() + '|' + dev + '|' + keyHash(k), { signer, sig });
        if (this.pendingSigs.size > 1000)
            this.pendingSigs.delete(this.pendingSigs.keys().next().value);
    }
    /**
     * Bring the log in line with an account's live trusted devices. Appends one
     * entry per difference, in a deterministic order. `genesis` marks the first
     * snapshot of pre-existing devices; `tofu` the first device of a new account.
     */
    reconcile(user, live, opts = {}) {
        const u = user.toLowerCase();
        const logged = new Map(this.state.get(u) || []);
        const liveMap = new Map(live.map((d) => [d.deviceId, d.keys]));
        let appended = 0;
        // Working copy: fp after each step reflects the set at that point.
        const cur = new Map(logged);
        const fpNow = () => this.fingerprint(u, cur, [...cur.keys()]);
        // Removals first (never let a set momentarily contain both old and new).
        for (const id of [...logged.keys()].sort()) {
            if (liveMap.has(id))
                continue;
            cur.delete(id);
            this.append({ user: u, op: 'remove', dev: id, fp: fpNow(), signer: null });
            appended++;
        }
        for (const id of [...liveMap.keys()].sort()) {
            const k = liveMap.get(id);
            const had = logged.get(id);
            if (had && had.pk === k.pk && (had.iks || '') === (k.iks || '') && (had.ikd || '') === (k.ikd || '') &&
                !!had.pq === !!k.pq)
                continue;
            const wasEmpty = cur.size === 0 && logged.size === 0;
            cur.set(id, k);
            const pendingKey = u + '|' + id + '|' + keyHash(k);
            const offered = this.pendingSigs.get(pendingKey);
            if (offered)
                this.pendingSigs.delete(pendingKey);
            let signer = offered ? offered.signer : null;
            if (opts.genesis)
                signer = 'genesis';
            else if (!offered && !had && wasEmpty)
                signer = 'tofu';
            this.append({
                user: u, op: had ? 'keys' : 'add', dev: id, pk: k.pk, iks: k.iks, ikd: k.ikd, pq: k.pq ? 1 : undefined,
                fp: fpNow(), signer, sig: offered?.sig,
            });
            appended++;
        }
        return appended;
    }
    get size() { return this.entries.length; }
    get publicKey() { return this.pubRaw; }
    hasUser(user) { return this.state.has(user.toLowerCase()); }
    /** The signed tree head: the exact string that was signed, and the signature. */
    signedHead() {
        if (!this.rootCache || this.rootCache.size !== this.entries.length) {
            this.rootCache = { size: this.entries.length, root: merkleRoot(this.leaves).toString('hex') };
        }
        const sth = JSON.stringify({ v: 1, size: this.rootCache.size, root: this.rootCache.root, at: Date.now() });
        const sig = crypto_1.default.sign('sha256', Buffer.from(sth, 'utf8'), { key: this.priv, dsaEncoding: 'ieee-p1363' });
        return { sth, sig: sig.toString('base64') };
    }
    range(from, limit) {
        const f = Math.max(0, Math.floor(from));
        return this.entries.slice(f, f + Math.max(1, Math.min(limit, 2000)));
    }
}
exports.KtLog = KtLog;
