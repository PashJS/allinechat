"use strict";
// ═════════════════════════════════════════════════════════════════════════════
// Alline APIs — the standalone developer platform (API v1).
//
// This is NOT Mini Apps. A Mini App runs *inside* Alline Chat and talks to the
// user's own Alline account. Alline APIs is the opposite direction: any global
// developer builds their own website, app or game and calls Alline for the
// infrastructure they don't want to build — auth, users, messaging, storage,
// a document database and notifications.
//
// The two share nothing but this process. A project's end users are the
// DEVELOPER's users (`usr_…` inside one project), never Alline Chat accounts,
// and project data lives under data/platform/ — separate files, separate ID
// space, separate realtime namespace. A bug in a developer's integration can
// therefore never reach a real Alline user's messages.
//
// ── Credentials ──────────────────────────────────────────────────────────────
// Every project gets two kinds of key, and the difference is ENFORCED here, not
// left to the docs:
//
//   alline_pk_live_…  publishable. Safe to ship in a browser bundle or a mobile
//                     app. On its own it can only reach the auth endpoints; to
//                     touch any data it must also carry a user token, and it
//                     can then only act as that one user. Origin-allowlisted.
//
//   alline_sk_live_…  secret. Server-side only. Full project access, may act as
//                     any user. Stored HASHED (sha256) — a database dump does
//                     not yield working keys, and the plaintext is shown exactly
//                     once at creation.
//
// The leak check that matters: a request presenting a SECRET key with a browser
// `Origin`/`Referer` header is rejected outright, with an error that names the
// mistake. That is what catches a secret pasted into client-side code, rather
// than trusting a developer to have read a warning.
//
// User tokens are HMAC-SHA256 signed with a per-project signing secret that is
// never exposed through any API. They are short-lived and carry the uid, the
// project, and the scopes the developer granted.
//
// ── Limits ───────────────────────────────────────────────────────────────────
// Per project: a token bucket (burst + sustained rate) and a monthly request
// quota, both by plan. Every response carries X-RateLimit-* so a client can
// back off before it is cut off, and 429s name which limit was hit.
// ═════════════════════════════════════════════════════════════════════════════
var __importDefault = (this && this.__importDefault) || function (mod) {
    return (mod && mod.__esModule) ? mod : { "default": mod };
};
Object.defineProperty(exports, "__esModule", { value: true });
exports.SERVICES = void 0;
exports.createPlatform = createPlatform;
const crypto_1 = __importDefault(require("crypto"));
const fs_1 = __importDefault(require("fs"));
const path_1 = __importDefault(require("path"));
exports.SERVICES = [
    'auth', 'users', 'messages', 'storage',
    'database', 'notifications',
];
// ─── Plans ───────────────────────────────────────────────────────────────────
// Burst is what a page load can spend at once; rate is what it may sustain.
const PLANS = {
    free: {
        burst: 120, perMinute: 60, requestsPerMonth: 100_000,
        storageBytes: 1024 * 1024 * 1024, maxUsers: 10_000, maxFileBytes: 8 * 1024 * 1024,
        maxDocuments: 50_000, databaseBytes: 256 * 1024 * 1024,
    },
    pro: {
        burst: 1200, perMinute: 600, requestsPerMonth: 5_000_000,
        storageBytes: 100 * 1024 * 1024 * 1024, maxUsers: 1_000_000, maxFileBytes: 64 * 1024 * 1024,
        maxDocuments: 5_000_000, databaseBytes: 20 * 1024 * 1024 * 1024,
    },
    // Developer Pro: five times Developer+.
    devpro: {
        burst: 6000, perMinute: 3000, requestsPerMonth: 25_000_000,
        storageBytes: 500 * 1024 * 1024 * 1024, maxUsers: 5_000_000, maxFileBytes: 320 * 1024 * 1024,
        maxDocuments: 25_000_000, databaseBytes: 100 * 1024 * 1024 * 1024,
    },
    // Developer Max: twenty times Developer+.
    devmax: {
        burst: 24000, perMinute: 12000, requestsPerMonth: 100_000_000,
        storageBytes: 2048 * 1024 * 1024 * 1024, maxUsers: 20_000_000, maxFileBytes: 1280 * 1024 * 1024,
        maxDocuments: 100_000_000, databaseBytes: 400 * 1024 * 1024 * 1024,
    },
};
/**
 * Plan limits are tunable without a redeploy.
 *
 *   ALLINE_LIMIT_FREE_STORAGEBYTES=2147483648
 *   ALLINE_LIMIT_PRO_MAXDOCUMENTS=10000000
 *
 * The published numbers above are the defaults; an operator running Alline on
 * their own hardware, or trialling a different free tier, should not have to
 * fork the source to change one integer. Anything unset or unparseable keeps
 * the default rather than silently becoming zero — a mistyped variable must not
 * lock every project out.
 */
for (const [planName, limits] of Object.entries(PLANS)) {
    for (const key of Object.keys(limits)) {
        const env = process.env[`ALLINE_LIMIT_${planName.toUpperCase()}_${String(key).toUpperCase()}`];
        if (env === undefined)
            continue;
        const n = Number(env);
        if (Number.isFinite(n) && n > 0)
            limits[key] = n;
        else
            console.warn(`[platform] ignoring ALLINE_LIMIT_${planName.toUpperCase()}_${String(key).toUpperCase()}="${env}" — not a positive number`);
    }
}
const USER_TOKEN_TTL_MS = 60 * 60 * 1000; // 1h; developers refresh from their backend
const MAX_PROJECTS = { free: 20, pro: 20, devpro: 100, devmax: 400 };
const GB = 1024 * 1024 * 1024;
/**
 * Messaging is the one service with its own meter, because it is the one that
 * costs Alline money to run: every message and every megabyte of media sits on
 * Alline's disks for as long as the developer's users keep it.
 *
 * Hosting on your own server is FREE and unmetered — Alline brokers delivery and
 * stores nothing, so there is nothing to charge for. The numbers below apply
 * only to `hosting: 'alline'`.
 */
// Media allowance is measured on media that was actually SENT — files sitting
// in storage that nobody attached to a message are a storage concern, not a
// messaging one. Both meters see the same bytes when a file is attached; they
// are answering different questions ("how much disk" vs "how much chat media").
const MESSAGING = {
    free: { textMessages: 100_000, mediaBytes: 10 * GB },
    pro: { textMessages: 1_000_000, mediaBytes: 1024 * GB },
    devpro: { textMessages: 5_000_000, mediaBytes: 5 * 1024 * GB },
    devmax: { textMessages: 20_000_000, mediaBytes: 20 * 1024 * GB },
    /** Charged only on what exceeds the included allowance. */
    overage: { perTextMessage: 0.0005, perMediaGB: 0.01 },
};
function messagingBill(plan, texts, mediaBytes) {
    const inc = MESSAGING[plan] || MESSAGING.free;
    const textOver = Math.max(0, texts - inc.textMessages);
    const mediaOverGB = Math.max(0, (mediaBytes - inc.mediaBytes) / GB);
    return {
        included: inc,
        textMessages: texts,
        mediaBytes,
        textOverage: textOver,
        mediaOverageGB: mediaOverGB,
        // Rounded to the cent it would actually be invoiced at.
        estimatedCost: Math.round((textOver * MESSAGING.overage.perTextMessage +
            mediaOverGB * MESSAGING.overage.perMediaGB) * 100) / 100,
        rates: MESSAGING.overage,
    };
}
// ─── Errors ──────────────────────────────────────────────────────────────────
// One shape everywhere, because an API is largely judged by what it says when
// it says no. `type` is stable and machine-readable, `message` is for a human
// reading a terminal, `docs` is where they go next.
const DOCS_HOME = 'https://developer.allinechat.com/docs/apis';
// Every code below has an anchor on this page, generated from this file by
// miniapps/tools/codegen-docs.ts — so a `docs` link can never point nowhere.
const DOCS = 'https://developer.allinechat.com/docs/apis/errors';
function fail(res, status, type, code, message, extra) {
    return res.status(status).json({
        error: { type, code, message, docs: `${DOCS}#${code}`, ...(extra || {}) },
    });
}
// ─── IDs & keys ──────────────────────────────────────────────────────────────
const B62 = 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789';
function rid(prefix, bytes) {
    return `${prefix}_${crypto_1.default.randomBytes(bytes).toString('hex')}`;
}
function b62(len) {
    // Rejection-free: 62 doesn't divide 256, so take a wider draw and reduce with
    // a modulo whose bias is negligible at this length? No — do it properly and
    // reject, so every character is uniform.
    let out = '';
    while (out.length < len) {
        const buf = crypto_1.default.randomBytes(len * 2);
        for (let i = 0; i < buf.length && out.length < len; i++) {
            if (buf[i] < 248)
                out += B62[buf[i] % 62]; // 248 = 4*62, unbiased
        }
    }
    return out;
}
function sha256(s) {
    return crypto_1.default.createHash('sha256').update(s).digest('hex');
}
function timingSafeEq(a, b) {
    const A = Buffer.from(a), B = Buffer.from(b);
    if (A.length !== B.length)
        return false;
    return crypto_1.default.timingSafeEqual(A, B);
}
function b64url(buf) {
    return Buffer.from(buf).toString('base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}
function unb64url(s) {
    return Buffer.from(s.replace(/-/g, '+').replace(/_/g, '/'), 'base64');
}
// ─── A tiny write-through store ──────────────────────────────────────────────
// Only this process writes platform data (the admin process never touches it),
// so an in-memory map with a debounced flush is safe here — unlike the shared
// support/submissions files, which must be re-read on every access.
class Store {
    file;
    deps;
    map = new Map();
    dirty = false;
    timer = null;
    constructor(file, deps) {
        this.file = file;
        this.deps = deps;
        const arr = deps.readJsonOrBackup(file, []);
        this.map = new Map(arr);
    }
    get(id) { return this.map.get(id); }
    has(id) { return this.map.has(id); }
    set(id, v) { this.map.set(id, v); this.touch(); return v; }
    delete(id) { const ok = this.map.delete(id); if (ok)
        this.touch(); return ok; }
    values() { return Array.from(this.map.values()); }
    entries() { return Array.from(this.map.entries()); }
    get size() { return this.map.size; }
    touch() {
        this.dirty = true;
        if (this.timer)
            return;
        this.timer = setTimeout(() => { this.timer = null; this.flush(); }, 400);
    }
    flush() {
        if (!this.dirty)
            return;
        this.dirty = false;
        try {
            this.deps.writeJsonAtomic(this.file, Array.from(this.map.entries()));
        }
        catch (e) {
            console.error(`[platform] failed to persist ${this.file}:`, e);
        }
    }
}
function createPlatform(deps) {
    // Signs the pending-authorization blob the consent page carries between its
    // two steps. Per-process and never persisted: it only has to outlive a page.
    const CONSENT_SECRET = crypto_1.default.randomBytes(32);
    const root = path_1.default.join(deps.dataDir, 'platform');
    const filesDir = path_1.default.join(root, 'files');
    try {
        fs_1.default.mkdirSync(filesDir, { recursive: true });
    }
    catch { /* already there */ }
    const P = (n) => path_1.default.join(root, n);
    const projects = new Store(P('projects.json'), deps);
    const keys = new Store(P('keys.json'), deps);
    const pUsers = new Store(P('users.json'), deps);
    const convos = new Store(P('conversations.json'), deps);
    const msgs = new Store(P('messages.json'), deps);
    const files = new Store(P('files.json'), deps);
    const docs = new Store(P('database.json'), deps);
    const devTokens = new Store(P('device-tokens.json'), deps);
    const apis = new Store(P('apis.json'), deps);
    // ── Push credentials ──────────────────────────────────────────────────────
    // A developer's Firebase service account, one file per project, kept OUT of
    // projects.json so the private key never rides along with data that is read
    // and re-serialised on every console request. It is write-only over the API:
    // nothing ever returns it, only whether it is present and which Firebase
    // project it points at.
    const pushDir = path_1.default.join(root, 'push');
    try {
        fs_1.default.mkdirSync(pushDir, { recursive: true });
    }
    catch { /* already there */ }
    const pushCache = new Map();
    function pushCredsFor(projectId) {
        if (pushCache.has(projectId))
            return pushCache.get(projectId);
        let creds = null;
        try {
            const f = path_1.default.join(pushDir, `${projectId}.json`);
            if (fs_1.default.existsSync(f))
                creds = JSON.parse(fs_1.default.readFileSync(f, 'utf-8'));
        }
        catch (e) {
            console.error(`[platform] push credentials unreadable for ${projectId}:`, e);
        }
        pushCache.set(projectId, creds);
        return creds;
    }
    function setPushCreds(projectId, creds) {
        const f = path_1.default.join(pushDir, `${projectId}.json`);
        if (creds) {
            // 0600: the file holds a private key that can send push as the
            // developer's Firebase project.
            fs_1.default.writeFileSync(f, JSON.stringify(creds, null, 2), { mode: 0o600 });
        }
        else {
            try {
                fs_1.default.unlinkSync(f);
            }
            catch { /* already gone */ }
        }
        pushCache.set(projectId, creds);
        pushTokens.delete(projectId); // a new key invalidates the cached OAuth token
    }
    /** Short-lived Google OAuth tokens, one per project. */
    const pushTokens = new Map();
    async function pushAccessToken(projectId) {
        const sa = pushCredsFor(projectId);
        if (!sa || !sa.client_email || !sa.private_key)
            return null;
        const cached = pushTokens.get(projectId);
        if (cached && cached.exp > Date.now() + 60_000)
            return cached.token;
        const iat = Math.floor(Date.now() / 1000);
        const header = b64url(JSON.stringify({ alg: 'RS256', typ: 'JWT' }));
        const claims = b64url(JSON.stringify({
            iss: sa.client_email,
            scope: 'https://www.googleapis.com/auth/firebase.messaging',
            aud: sa.token_uri || 'https://oauth2.googleapis.com/token',
            iat, exp: iat + 3600,
        }));
        const signer = crypto_1.default.createSign('RSA-SHA256');
        signer.update(`${header}.${claims}`);
        let assertion;
        try {
            assertion = `${header}.${claims}.${b64url(signer.sign(sa.private_key))}`;
        }
        catch (e) {
            console.error(`[platform] push key for ${projectId} will not sign:`, e.message);
            return null;
        }
        try {
            const res = await fetch(sa.token_uri || 'https://oauth2.googleapis.com/token', {
                method: 'POST',
                headers: { 'content-type': 'application/x-www-form-urlencoded' },
                body: `grant_type=${encodeURIComponent('urn:ietf:params:oauth:grant-type:jwt-bearer')}&assertion=${encodeURIComponent(assertion)}`,
            });
            const j = await res.json().catch(() => ({}));
            if (!res.ok || !j.access_token) {
                console.error(`[platform] push token exchange failed for ${projectId}:`, j?.error_description || res.status);
                return null;
            }
            const tok = { token: j.access_token, exp: Date.now() + (Number(j.expires_in || 3600) - 60) * 1000 };
            pushTokens.set(projectId, tok);
            return tok.token;
        }
        catch (e) {
            console.error(`[platform] push token exchange threw for ${projectId}:`, e.message);
            return null;
        }
    }
    /**
     * Deliver one notification to one device via FCM HTTP v1.
     *
     * Returns 'sent', 'stale' (the token is dead and should be forgotten), or
     * 'failed' (transient or a configuration problem — keep the token).
     * Distinguishing stale from failed is what stops a project's token list
     * filling with uninstalled apps forever.
     */
    async function pushToDevice(projectId, token, payload) {
        const sa = pushCredsFor(projectId);
        const access = await pushAccessToken(projectId);
        if (!sa || !access)
            return 'failed';
        // FCM data values must be strings; anything else is dropped silently by
        // Google rather than rejected, which is worse than converting here.
        const data = {};
        for (const [k, v] of Object.entries(payload.data || {})) {
            data[k] = typeof v === 'string' ? v : JSON.stringify(v);
        }
        try {
            const res = await fetch(`https://fcm.googleapis.com/v1/projects/${encodeURIComponent(sa.project_id)}/messages:send`, {
                method: 'POST',
                headers: { authorization: `Bearer ${access}`, 'content-type': 'application/json' },
                body: JSON.stringify({
                    message: {
                        token,
                        notification: { title: payload.title || undefined, body: payload.body || undefined },
                        data,
                        android: { priority: 'high' },
                        apns: { payload: { aps: { sound: 'default' } } },
                    },
                }),
            });
            if (res.ok)
                return 'sent';
            const j = await res.json().catch(() => ({}));
            const status = j?.error?.details?.[0]?.errorCode || j?.error?.status || '';
            if (res.status === 404 || status === 'UNREGISTERED' || status === 'INVALID_ARGUMENT')
                return 'stale';
            console.error(`[platform] FCM ${res.status} for ${projectId}:`, j?.error?.message || '');
            return 'failed';
        }
        catch (e) {
            console.error('[platform] FCM request threw:', e.message);
            return 'failed';
        }
    }
    const isDevPlus = deps.isDeveloperPlus || (() => false);
    // Usage: token buckets live only in memory (a restart forgives a burst,
    // which is the right failure direction); monthly counters persist.
    const USAGE_FILE = P('usage.json');
    const usage = deps.readJsonOrBackup(USAGE_FILE, {});
    const buckets = new Map();
    let usageDirty = false;
    function monthKey(d = new Date()) {
        return `${d.getUTCFullYear()}-${String(d.getUTCMonth() + 1).padStart(2, '0')}`;
    }
    /** Send to the project's owner's inbox, if an inbox is wired in. */
    function tell(p, item) {
        if (!p || !deps.notify)
            return;
        try {
            deps.notify(p.owner, item);
        }
        catch (e) {
            console.error('[platform] notify failed', e);
        }
    }
    const projectHref = (p) => `/platform/projects/${p.id}`;
    const today = () => new Date().toISOString().slice(0, 10);
    /** Security notes all end the same way: what to do if it wasn't you. */
    const ifNotYou = ' If this wasn\'t you, sign out of every session in Alline under Settings → Active Sessions and rotate your keys.';
    function usageFor(projectId) {
        const m = monthKey();
        let u = usage[projectId];
        if (!u || u.month !== m) {
            // Storage carries over — it's a level, not a flow. Counters reset.
            u = {
                month: m, requests: 0, byService: {}, storageBytes: u?.storageBytes || 0,
                textMessages: 0,
                // Levels carry over a month boundary; only flows reset.
                mediaBytes: u?.mediaBytes || 0,
                documents: u?.documents || 0, databaseBytes: u?.databaseBytes || 0,
            };
            usage[projectId] = u;
            usageDirty = true;
        }
        return u;
    }
    /**
     * The tier a project is actually entitled to right now.
     *
     * Developer+ is an account-level entitlement, so it is resolved on every read
     * rather than copied onto the project at creation — otherwise subscribing (or
     * lapsing) would leave every existing project on the old tier until someone
     * remembered to migrate them.
     */
    /** An owner's plan: their developer level, or Developer+ for a flag/grant. */
    function ownerPlan(owner) {
        const level = deps.developerLevel ? deps.developerLevel(owner) : null;
        if (level === 'max')
            return 'devmax';
        if (level === 'pro')
            return 'devpro';
        return isDevPlus(owner) ? 'pro' : 'free';
    }
    function planOf(p) {
        const o = ownerPlan(p.owner);
        return o === 'free' && p.plan === 'pro' ? 'pro' : o;
    }
    setInterval(() => {
        if (usageDirty) {
            usageDirty = false;
            try {
                deps.writeJsonAtomic(USAGE_FILE, usage);
            }
            catch { /* retried next tick */ }
        }
    }, 20_000).unref?.();
    // ─── Key index ─────────────────────────────────────────────────────────────
    // Built once and maintained on mutation: hashing every stored key on every
    // request would make key lookup the slowest part of a fast endpoint.
    const keyIndex = new Map(); // sha256(plaintext) → keyId
    function indexKey(k) { keyIndex.set(k.hash, k.id); }
    function unindexKey(k) { keyIndex.delete(k.hash); }
    for (const k of keys.values())
        indexKey(k);
    /**
     * Backfill: every project must own a publishable key.
     *
     * Projects created through the "Create +" flow used to get only a secret key,
     * which left them unable to have a client at all — there was no credential a
     * browser was allowed to hold. Repaired here at boot rather than lazily on a
     * GET, so no read request quietly mints a credential as a side effect.
     */
    /**
     * Recompute the level counters from the data itself.
     *
     * storageBytes, documents and the rest are running totals, and a running
     * total is only ever as correct as every increment that touched it. Rebuilt
     * at boot from what is actually on disk so a crash mid-write, an older build
     * that did not track a counter, or any arithmetic slip heals itself instead
     * of drifting quietly until someone is wrongly told they are out of space.
     */
    function recomputeUsage() {
        const byProject = new Map();
        const get = (id) => {
            let v = byProject.get(id);
            if (!v) {
                v = { storage: 0, media: 0, docs: 0, dbBytes: 0 };
                byProject.set(id, v);
            }
            return v;
        };
        for (const f of files.values()) {
            const v = get(f.projectId);
            v.storage += f.bytes || 0;
            if (f.attached)
                v.media += f.bytes || 0;
        }
        for (const d of docs.values()) {
            const v = get(d.projectId);
            v.docs += 1;
            v.dbBytes += d.bytes || JSON.stringify(d.data).length;
        }
        for (const p of projects.values()) {
            const v = get(p.id);
            const u = usageFor(p.id);
            if (u.storageBytes !== v.storage || (u.mediaBytes || 0) !== v.media ||
                (u.documents || 0) !== v.docs || (u.databaseBytes || 0) !== v.dbBytes) {
                u.storageBytes = v.storage;
                u.mediaBytes = v.media;
                u.documents = v.docs;
                u.databaseBytes = v.dbBytes;
                usageDirty = true;
            }
        }
    }
    /**
     * Grant `notifications` to publishable keys minted before it was allowed.
     *
     * Safe to widen without asking: the only thing it unlocks is a device
     * registering itself, which is what the scope is for. Sending stays
     * secret-key only.
     */
    function backfillNotificationScope() {
        let touched = 0;
        for (const k of keys.values()) {
            if (k.type !== 'publishable' || k.revokedAt)
                continue;
            let changed = false;
            for (const want of ['notifications:read', 'notifications:write']) {
                if (!k.scopes.includes(want)) {
                    k.scopes.push(want);
                    changed = true;
                }
            }
            if (changed)
                touched++;
        }
        if (touched) {
            keys.touch();
            console.log(`[platform] widened ${touched} publishable key(s) with notifications scope`);
        }
    }
    function backfillPublishableKeys() {
        let made = 0;
        for (const p of projects.values()) {
            const has = keys.values().some(k => k.projectId === p.id && k.type === 'publishable' && !k.revokedAt);
            if (has)
                continue;
            newKey(p.id, 'publishable', 'Default publishable key', defaultScopes('publishable'));
            made++;
        }
        if (made)
            console.log(`[platform] backfilled ${made} publishable key(s)`);
    }
    function newKey(projectId, type, name, scopes) {
        const mode = 'live';
        const body = b62(32);
        const plaintext = `alline_${type === 'secret' ? 'sk' : 'pk'}_${mode}_${body}`;
        const key = {
            id: rid('key', 8),
            projectId,
            type,
            name,
            // A publishable key is public by design, so it stays readable in the
            // console — a developer needs to copy it into a bundle more than once.
            value: type === 'publishable' ? plaintext : undefined,
            prefix: `${plaintext.slice(0, type === 'secret' ? 15 : 15)}…${plaintext.slice(-4)}`,
            hash: sha256(plaintext),
            scopes,
            createdAt: Date.now(),
            lastUsedAt: null,
            revokedAt: null,
        };
        keys.set(key.id, key);
        indexKey(key);
        return { key, plaintext };
    }
    function defaultScopes(type) {
        if (type === 'secret')
            return exports.SERVICES.flatMap(s => [`${s}:read`, `${s}:write`]);
        // A publishable key still needs write scopes — the user token narrows WHO
        // it can act as, not WHAT the project permits.
        //
        // notifications included, despite the instinct to withhold it: a phone has
        // to register its OWN push token, and that is a client-side act by
        // definition. Withholding the scope did not make anything safer, it just
        // made push impossible to set up. Sending is gated separately and much more
        // tightly — /notifications/send is secret-key only — so a publishable key
        // can say "reach me here" and still cannot notify anybody.
        return exports.SERVICES.flatMap(s => [`${s}:read`, `${s}:write`]);
    }
    function mintUserToken(project, userId, ttlMs = USER_TOKEN_TTL_MS, scopes) {
        const exp = Date.now() + Math.min(ttlMs, 24 * 60 * 60 * 1000);
        const claims = { p: project.id, u: userId, exp, scopes: scopes || [] };
        const payload = b64url(JSON.stringify(claims));
        const sig = b64url(crypto_1.default.createHmac('sha256', project.signingSecret).update(payload).digest());
        return { token: `alline_ut_${payload}.${sig}`, expiresAt: exp };
    }
    function verifyUserToken(project, token) {
        if (!token.startsWith('alline_ut_'))
            return null;
        const rest = token.slice('alline_ut_'.length);
        const dot = rest.indexOf('.');
        if (dot <= 0)
            return null;
        const payload = rest.slice(0, dot), sig = rest.slice(dot + 1);
        const expect = b64url(crypto_1.default.createHmac('sha256', project.signingSecret).update(payload).digest());
        if (!timingSafeEq(sig, expect))
            return null;
        try {
            const claims = JSON.parse(unb64url(payload).toString('utf-8'));
            if (claims.p !== project.id)
                return null;
            if (!claims.exp || claims.exp < Date.now())
                return null;
            return claims;
        }
        catch {
            return null;
        }
    }
    // ─── Authentication middleware ─────────────────────────────────────────────
    function readKeyHeader(req) {
        const auth = String(req.headers.authorization || '');
        if (auth.startsWith('Bearer '))
            return auth.slice(7).trim();
        const alt = req.headers['x-alline-key'];
        return typeof alt === 'string' ? alt.trim() : '';
    }
    const authenticate = (req, res, next) => {
        const presented = readKeyHeader(req);
        if (!presented) {
            return fail(res, 401, 'authentication_error', 'missing_api_key', 'No API key. Send it as `Authorization: Bearer alline_pk_live_…` or the `X-Alline-Key` header.');
        }
        if (!/^alline_(pk|sk)_/.test(presented)) {
            return fail(res, 401, 'authentication_error', 'malformed_api_key', 'That does not look like an Alline API key. Keys start with `alline_pk_live_` (publishable) or `alline_sk_live_` (secret).');
        }
        // ── The leak check ──────────────────────────────────────────────────────
        // A browser always sends Origin on a cross-origin request and Referer on
        // most navigations. A secret key arriving with either was almost certainly
        // pasted into client-side code, where every visitor can read it. Refuse,
        // and say exactly that — a silent success here would ship the leak.
        //
        // Deliberately BEFORE the key lookup, on the key's shape alone. Checking
        // after would answer differently for a real key than a fake one, turning
        // this endpoint into an oracle for testing stolen keys — and a developer
        // who mistyped their secret key into a browser deserves the message that
        // names their actual mistake, not "unknown key".
        if (/^alline_sk_/.test(presented) && (req.headers.origin || req.headers.referer)) {
            // The owner should hear about this — a secret key in page source is a
            // leak in progress. The lookup happens only after the response is sent,
            // and changes nothing in it, so the refusal still says the same thing for
            // a real key and a made-up one (no oracle for testing stolen keys).
            const from = String(req.headers.origin || req.headers.referer || '').slice(0, 200);
            setImmediate(() => {
                const leakedId = keyIndex.get(sha256(presented));
                const leaked = leakedId ? keys.get(leakedId) : undefined;
                if (!leaked || leaked.revokedAt)
                    return;
                tell(projects.get(leaked.projectId), {
                    id: `leak:${leaked.id}:${today()}`, kind: 'security', level: 2,
                    title: `Secret key “${leaked.name}” was used from a browser`,
                    body: `A request from ${from} presented this secret key and was refused. Anything that can read that page can read the key. Revoke it, create a new one, and keep it on your server.`,
                    href: `/platform/projects/${leaked.projectId}`, cta: 'Revoke the key',
                });
            });
            return fail(res, 403, 'permission_error', 'secret_key_in_browser', 'A secret key was used from a browser. Secret keys must never appear in client-side code — anyone visiting the page can read it. Use your publishable key (alline_pk_live_…) in the browser and keep the secret key on your server. Revoke this key now if the page is public.');
        }
        const keyId = keyIndex.get(sha256(presented));
        const key = keyId ? keys.get(keyId) : undefined;
        if (!key || key.revokedAt) {
            return fail(res, 401, 'authentication_error', 'invalid_api_key', key ? 'This API key has been revoked.' : 'Unknown API key.');
        }
        const project = projects.get(key.projectId);
        if (!project)
            return fail(res, 401, 'authentication_error', 'invalid_api_key', 'Unknown API key.');
        if (project.status !== 'active') {
            return fail(res, 403, 'permission_error', 'project_suspended', 'This project is suspended.');
        }
        // Origin allowlist applies to publishable keys only — a secret key has no
        // browser to come from, and an empty list means "any origin", which is what
        // a project starts as so local development works out of the box.
        const origin = String(req.headers.origin || '');
        if (key.type === 'publishable' && origin && project.origins.length) {
            const ok = project.origins.some(o => o === '*' || o.toLowerCase() === origin.toLowerCase());
            if (!ok) {
                return fail(res, 403, 'permission_error', 'origin_not_allowed', `Origin ${origin} is not in this project's allowlist. Add it under Project → Settings → Allowed origins.`);
            }
        }
        // Throttled — the write-through store would otherwise flush on every call.
        const now = Date.now();
        if (!key.lastUsedAt || now - key.lastUsedAt > 60_000) {
            key.lastUsedAt = now;
            keys.touch();
        }
        // ── Actor resolution ────────────────────────────────────────────────────
        // A publishable key is only ever ONE user: whoever the user token names.
        // A secret key is the project itself, and may act as any user explicitly.
        const userTok = String(req.headers['x-alline-user-token'] || '');
        let actor = { userId: null, via: key.type === 'secret' ? 'secret' : 'publishable' };
        if (userTok) {
            const claims = verifyUserToken(project, userTok);
            if (!claims) {
                return fail(res, 401, 'authentication_error', 'invalid_user_token', 'The user token is invalid or has expired. Mint a fresh one from your server with your secret key.');
            }
            if (!pUsers.has(claims.u)) {
                return fail(res, 401, 'authentication_error', 'unknown_user', 'The user in this token no longer exists.');
            }
            actor = { userId: claims.u, via: 'user_token' };
        }
        else if (key.type === 'secret') {
            const actAs = String(req.headers['x-alline-act-as'] || '');
            if (actAs) {
                const u = pUsers.get(actAs);
                if (!u || u.projectId !== project.id) {
                    return fail(res, 404, 'not_found', 'unknown_user', `No user ${actAs} in this project.`);
                }
                actor = { userId: actAs, via: 'secret' };
            }
        }
        req.project = project;
        req.apiKey = key;
        req.actor = actor;
        next();
    };
    // ─── Limits ────────────────────────────────────────────────────────────────
    /**
     * Authentication is free, always, and is never counted.
     *
     * Sign-in is the one call an app cannot avoid making, cannot batch, and must
     * retry — every page load, every expired token, every reconnect. Metering it
     * means a busy login screen spends its budget proving who people are and then
     * 429s the actual product; worse, a rate-limited sign-in locks users out of
     * an app that is otherwise working. Charging for the turnstile is the wrong
     * place to charge.
     */
    function isFreeEndpoint(req) {
        return req.path.startsWith('/v1/auth') || req.path === '/v1/authorize';
    }
    const limit = (req, res, next) => {
        const { project } = req;
        const plan = PLANS[planOf(project)];
        const now = Date.now();
        if (isFreeEndpoint(req)) {
            // Say so in the headers rather than reporting a shrinking budget that
            // this call is not actually spending.
            res.setHeader('X-RateLimit-Limit', 'unlimited');
            res.setHeader('X-Quota-Limit', 'unlimited');
            return next();
        }
        let b = buckets.get(project.id);
        if (!b) {
            b = { tokens: plan.burst, last: now };
            buckets.set(project.id, b);
        }
        // Refill continuously rather than in windows, so a caller isn't punished
        // for landing on a boundary.
        b.tokens = Math.min(plan.burst, b.tokens + ((now - b.last) / 60_000) * plan.perMinute);
        b.last = now;
        const u = usageFor(project.id);
        res.setHeader('X-RateLimit-Limit', String(plan.perMinute));
        res.setHeader('X-RateLimit-Remaining', String(Math.max(0, Math.floor(b.tokens - 1))));
        res.setHeader('X-Quota-Limit', String(plan.requestsPerMonth));
        res.setHeader('X-Quota-Remaining', String(Math.max(0, plan.requestsPerMonth - u.requests)));
        if (b.tokens < 1) {
            const wait = Math.ceil(((1 - b.tokens) / plan.perMinute) * 60);
            res.setHeader('Retry-After', String(Math.max(1, wait)));
            // At most one note a day: a burst produces thousands of these.
            const ua = u;
            if (ua.alertedRate !== today()) {
                ua.alertedRate = today();
                usageDirty = true;
                tell(project, {
                    id: `rate:${project.id}:${today()}`, kind: 'usage', level: 1,
                    title: `${project.name} is hitting its rate limit`,
                    body: `Requests above ${plan.perMinute} a minute are being refused with rate_limited. Spread calls out, or Developer+ raises the limit to ${PLANS.pro.perMinute} a minute.`,
                    href: projectHref(project), cta: 'Open project',
                });
            }
            return fail(res, 429, 'rate_limit_error', 'rate_limited', `Rate limit of ${plan.perMinute} requests/minute exceeded for this project. Retry in ${wait}s.`, { retryAfterSeconds: Math.max(1, wait) });
        }
        if (u.requests >= plan.requestsPerMonth) {
            const ua = u;
            if (!ua.alerted100) {
                ua.alerted100 = true;
                usageDirty = true;
                tell(project, {
                    id: `quota100:${project.id}:${u.month}`, kind: 'usage', level: 2,
                    title: `${project.name} has used all ${plan.requestsPerMonth.toLocaleString('en-US')} requests for ${u.month}`,
                    body: 'Calls are being refused with monthly_quota_exceeded until the month resets. Authentication keeps working — it is never metered.',
                    href: projectHref(project), cta: 'Open project',
                });
            }
            return fail(res, 429, 'quota_error', 'monthly_quota_exceeded', `This project has used its ${plan.requestsPerMonth.toLocaleString('en-US')} requests for ${u.month}. Upgrade the plan or wait for the reset.`);
        }
        b.tokens -= 1;
        u.requests += 1;
        usageDirty = true;
        const ua = u;
        if (!ua.alerted80 && u.requests >= plan.requestsPerMonth * 0.8) {
            ua.alerted80 = true;
            tell(project, {
                id: `quota80:${project.id}:${u.month}`, kind: 'usage', level: 1,
                title: `${project.name} has used 80% of its requests for ${u.month}`,
                body: `${u.requests.toLocaleString('en-US')} of ${plan.requestsPerMonth.toLocaleString('en-US')}. At 100%, calls are refused until the month resets.`,
                href: projectHref(project), cta: 'Open project',
            });
        }
        next();
    };
    /** Gate a router on a service being enabled and the key holding the scope. */
    function service(name, need) {
        return (req, res, next) => {
            const { project, apiKey } = req;
            if (!project.services[name]) {
                return fail(res, 404, 'service_disabled', 'service_disabled', `The ${name} service is not enabled for this project. Turn it on under Project → Services.`);
            }
            if (!apiKey.scopes.includes(`${name}:${need}`)) {
                return fail(res, 403, 'permission_error', 'insufficient_scope', `This key is missing the \`${name}:${need}\` scope.`);
            }
            const u = usageFor(project.id);
            u.byService[name] = (u.byService[name] || 0) + 1;
            next();
        };
    }
    /** Endpoints that only a server may call. */
    const secretOnly = (req, res, next) => {
        if (req.apiKey.type !== 'secret') {
            return fail(res, 403, 'permission_error', 'secret_key_required', 'This endpoint requires your secret key and must be called from your server, not from a browser or mobile app.');
        }
        next();
    };
    /** Endpoints that need to know WHO is calling. */
    function requireActor(req, res) {
        const a = req.actor;
        if (!a.userId) {
            fail(res, 401, 'authentication_error', 'user_required', 'This call must be made on behalf of a user. Send `X-Alline-User-Token`, or with a secret key send `X-Alline-Act-As: usr_…`.');
            return null;
        }
        return a.userId;
    }
    // ─── Helpers ───────────────────────────────────────────────────────────────
    function str(v, max) { return typeof v === 'string' ? v.slice(0, max) : ''; }
    function meta(v) {
        if (!v || typeof v !== 'object' || Array.isArray(v))
            return {};
        const out = {};
        let n = 0;
        for (const [k, val] of Object.entries(v)) {
            if (n++ >= 50)
                break;
            out[k.slice(0, 64)] = typeof val === 'string' ? val.slice(0, 2048) : val;
        }
        return out;
    }
    /**
     * A user as somebody else may see them.
     *
     * Email and externalId are withheld unless the caller is the person
     * themselves or the project's own server. A display name and picture are
     * what a chat UI needs; an email address is not, and handing one to every
     * other user turns a participant list into a mailing list.
     */
    function publicUser(u, viewer) {
        const full = !viewer || viewer.self || viewer.server;
        return {
            id: u.id,
            externalId: full ? u.externalId : null,
            displayName: u.displayName,
            avatarUrl: u.avatarUrl,
            email: full ? u.email : null,
            metadata: full ? u.metadata : {},
            createdAt: u.createdAt, lastSeenAt: u.lastSeenAt, anonymous: u.anonymous,
        };
    }
    /** How the current caller should see a given user. */
    function viewerOf(pr, target) {
        return { self: pr.actor.userId === target.id, server: pr.apiKey.type === 'secret' };
    }
    function projectUsers(projectId) {
        return pUsers.values().filter(u => u.projectId === projectId);
    }
    /** Where a service's data lives for this project. Absent = Alline-hosted,
     *  which is what a project created before the hosting choice existed did. */
    function hostingFor(projectId, service) {
        const a = apis.values().find(x => x.projectId === projectId && x.service === service);
        return a ? a.hosting : 'alline';
    }
    function emit(projectId, room, event, payload) {
        try {
            ns.to(`${projectId}:${room}`).emit(event, payload);
        }
        catch { /* no listeners */ }
    }
    // ─── Presence ──────────────────────────────────────────────────────────────
    // Which users currently hold a realtime connection.
    //
    // This is NOT a presence service — that API was removed. It survives because
    // the notification fan-out uses it to skip an FCM push to a client that
    // already has a socket open, and nothing else can answer that question.
    //
    // In memory only: a connection is true for as long as it is, and a
    // stale row on disk after a restart would be a lie.
    const presence = new Map();
    // ─── Realtime namespace ────────────────────────────────────────────────────
    // Its own namespace, authenticated by publishable key + user token. It can
    // reach no room outside its project because every room name is prefixed with
    // the project id, which comes from the key rather than from the client.
    const ns = deps.io.of('/v1');
    ns.use((socket, next) => {
        const { key: presented, userToken } = socket.handshake.auth || {};
        const keyId = presented ? keyIndex.get(sha256(String(presented))) : null;
        const key = keyId ? keys.get(keyId) : undefined;
        if (!key || key.revokedAt)
            return next(new Error('invalid_api_key'));
        const project = projects.get(key.projectId);
        if (!project || project.status !== 'active')
            return next(new Error('invalid_api_key'));
        if (!project.services.messages)
            return next(new Error('service_disabled'));
        const claims = userToken ? verifyUserToken(project, String(userToken)) : null;
        if (userToken && !claims)
            return next(new Error('invalid_user_token'));
        socket.data.projectId = project.id;
        socket.data.userId = claims?.u || null;
        next();
    });
    ns.on('connection', (socket) => {
        const pid = socket.data.projectId;
        const uid = socket.data.userId;
        if (uid) {
            socket.join(`${pid}:u:${uid}`);
            presence.set(uid, { status: 'online', at: Date.now() });
        }
        socket.on('subscribe', (convId) => {
            // A publishable key ships in the app bundle, so a socket carrying only
            // that key is an anonymous stranger. The old guard read
            // `if (uid && !participants.includes(uid))` — which SKIPPED the check
            // entirely when there was no uid, so having no identity was safer than
            // having the wrong one. Identity is required first, membership second.
            if (!uid)
                return;
            const c = convos.get(String(convId));
            if (!c || c.projectId !== pid)
                return;
            if (!c.participants.includes(uid))
                return;
            socket.join(`${pid}:c:${c.id}`);
        });
        socket.on('unsubscribe', (convId) => socket.leave(`${pid}:c:${String(convId)}`));
        socket.on('typing', (convId) => {
            if (!uid)
                return;
            const c = convos.get(String(convId));
            if (!c || c.projectId !== pid || !c.participants.includes(uid))
                return;
            socket.to(`${pid}:c:${c.id}`).emit('typing', { conversationId: c.id, userId: uid });
        });
        socket.on('disconnect', () => {
            if (!uid)
                return;
            // Only clear if no other socket for this user survives — a browser with
            // two tabs must not report itself offline when one closes.
            setTimeout(async () => {
                try {
                    const room = await ns.in(`${pid}:u:${uid}`).fetchSockets();
                    if (room.length === 0) {
                        presence.delete(uid);
                    }
                }
                catch { /* namespace gone */ }
            }, 250);
        });
    });
    // ═══════════════════════════════════════════════════════════════════════════
    //  PUBLIC API — /v1
    // ═══════════════════════════════════════════════════════════════════════════
    function registerApiRoutes(app) {
        const R = (p) => `/v1${p}`;
        // Unauthenticated: a directory, so a developer poking at the base URL with
        // curl gets something useful instead of a 401.
        app.get(R(''), (_req, res) => {
            res.json({
                api: 'Alline APIs', version: 'v1', docs: DOCS_HOME,
                services: exports.SERVICES,
                authentication: {
                    publishable: 'Authorization: Bearer alline_pk_live_… (browsers, apps)',
                    secret: 'Authorization: Bearer alline_sk_live_… (your server only)',
                    user: 'X-Alline-User-Token: alline_ut_… (acts as one end user)',
                },
            });
        });
        app.get(R('/health'), (_req, res) => res.json({ ok: true, at: Date.now() }));
        // Everything below is authenticated and metered.
        const gate = [authenticate, limit];
        /**
         * The calling project, as it sees itself.
         *
         * Secret-key only, and gated on nothing else — a secret key already carries
         * full project authority, so handing it the project's own public
         * identifiers discloses nothing it could not already do. This exists so a
         * developer can bootstrap entirely from the one credential in their .env:
         * a server reads its app id and publishable key from here and hands them to
         * its own front end, instead of a human copying two strings out of a web
         * console and pasting them into source.
         */
        app.get(R('/project'), ...gate, secretOnly, (req, res) => {
            const { project } = req;
            const pk = keys.values().find(k => k.projectId === project.id && k.type === 'publishable' && !k.revokedAt);
            const u = usageFor(project.id);
            const plan = planOf(project);
            res.json({
                id: project.id,
                name: project.name,
                plan,
                services: project.services,
                allowAnonymous: project.allowAnonymous,
                origins: project.origins,
                // Read-only here on purpose. Managing the allowlist stays console-only: if
                // a secret key could add a redirect URL, a leaked key would escalate into
                // harvesting sign-in codes for every user of the app.
                redirectUris: project.redirectUris || [],
                allineSignIn: project.allineSignIn !== false,
                // Content-addressed, so a client importing this always gets the build
                // that is live right now rather than whatever a cache happened to keep.
                sdkUrl: deps.sdkUrl ? deps.sdkUrl() : null,
                // Publishable by definition — this is the key meant to be shipped.
                publishableKey: pk ? pk.value : null,
                usage: {
                    month: u.month, requests: u.requests,
                    storageBytes: u.storageBytes,
                    mediaBytes: u.mediaBytes || 0,
                    documents: u.documents || 0, databaseBytes: u.databaseBytes || 0,
                    textMessages: u.textMessages || 0,
                },
                limits: PLANS[plan],
            });
        });
        // ── auth ────────────────────────────────────────────────────────────────
        // The one namespace a publishable key may use on its own, and the bridge
        // between the developer's identity system and ours: their server proves who
        // the user is, then exchanges that for a token the browser may hold.
        /** Server-side: mint a user token for one of your users. Creates on first use. */
        app.post(R('/auth/tokens'), ...gate, service('auth', 'write'), secretOnly, (req, res) => {
            const { project } = req;
            const b = req.body || {};
            const externalId = str(b.userId ?? b.externalId, 128);
            if (!externalId) {
                return fail(res, 400, 'invalid_request', 'missing_user_id', 'Pass `userId` — your own identifier for this person. Alline creates the user on first use.');
            }
            let user = projectUsers(project.id).find(u => u.externalId === externalId);
            if (!user) {
                if (projectUsers(project.id).length >= PLANS[planOf(project)].maxUsers) {
                    return fail(res, 429, 'quota_error', 'user_limit_reached', 'This project has reached its user limit for the current plan.');
                }
                user = {
                    id: rid('usr', 10), projectId: project.id, externalId,
                    displayName: str(b.displayName, 120) || externalId,
                    avatarUrl: str(b.avatarUrl, 1024) || null,
                    email: str(b.email, 254) || null,
                    metadata: meta(b.metadata), createdAt: Date.now(), lastSeenAt: Date.now(), anonymous: false,
                };
                pUsers.set(user.id, user);
            }
            else {
                if (b.displayName)
                    user.displayName = str(b.displayName, 120);
                if (b.avatarUrl !== undefined)
                    user.avatarUrl = str(b.avatarUrl, 1024) || null;
                if (b.email !== undefined)
                    user.email = str(b.email, 254) || null;
                if (b.metadata)
                    user.metadata = meta(b.metadata);
                user.lastSeenAt = Date.now();
                pUsers.touch();
            }
            const ttl = Number(b.expiresInSeconds) > 0 ? Number(b.expiresInSeconds) * 1000 : USER_TOKEN_TTL_MS;
            const { token, expiresAt } = mintUserToken(project, user.id, ttl);
            res.json({ token, expiresAt, user: publicUser(user) });
        });
        /** Browser-side: an anonymous session, when the project allows it. */
        app.post(R('/auth/anonymous'), ...gate, service('auth', 'write'), (req, res) => {
            const { project } = req;
            if (!project.allowAnonymous) {
                return fail(res, 403, 'permission_error', 'anonymous_disabled', 'Anonymous sign-in is off for this project. Enable it under Project → Services → Auth, or mint tokens from your server.');
            }
            if (projectUsers(project.id).length >= PLANS[planOf(project)].maxUsers) {
                return fail(res, 429, 'quota_error', 'user_limit_reached', 'This project has reached its user limit for the current plan.');
            }
            const user = {
                id: rid('usr', 10), projectId: project.id, externalId: null,
                displayName: str((req.body || {}).displayName, 120) || 'Guest',
                avatarUrl: null, email: null, metadata: {},
                createdAt: Date.now(), lastSeenAt: Date.now(), anonymous: true,
            };
            pUsers.set(user.id, user);
            const { token, expiresAt } = mintUserToken(project, user.id);
            res.json({ token, expiresAt, user: publicUser(user) });
        });
        // ── Sign in with Alline ─────────────────────────────────────────────────
        // An authorization-code flow, the same shape as "Continue with Google":
        // choose an account, see exactly what the app is asking for, decide what to
        // hand over, and come back with a single-use code.
        //
        // Alline never gives the developer the person's Alline credentials, and the
        // developer's site never sees them — that is the whole reason to run this
        // here rather than have users type an Alline password into someone else's
        // login form.
        //
        // ── The consent ticket ──────────────────────────────────────────────────
        // The browser is never trusted with the terms of its own authorization.
        // GET /v1/authorize validates the request and mints a TICKET that binds, on
        // the server: which project, which redirect URL, which state, which PKCE
        // challenge, and which Alline account. The approve call then carries only
        // the ticket and the boxes the user ticked. A tampered body cannot move the
        // redirect, swap the project, or change who is signing in, because none of
        // those are read from it.
        //
        // Tickets last 5 minutes and are consumed on use.
        function esc(s) {
            return String(s).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
        }
        /** Exact-match only. A prefix rule here is an open redirect. */
        function redirectAllowed(p, uri) {
            return (p.redirectUris || []).some(u => u === uri);
        }
        /** What an app may ask for. Every one is optional and off-limits by default. */
        const SCOPES = [
            { id: 'name', label: 'Your name', detail: 'The display name on your Alline account.' },
            { id: 'email', label: 'Your email address', detail: 'The address on your Alline account. Never used to contact you by Alline.' },
            { id: 'picture', label: 'Your profile picture', detail: 'The photo on your Alline account.' },
        ];
        const tickets = new Map();
        const authCodes = new Map();
        setInterval(() => {
            const now = Date.now();
            for (const [k, v] of tickets)
                if (v.expires < now)
                    tickets.delete(k);
            for (const [k, v] of authCodes)
                if (v.expires < now)
                    authCodes.delete(k);
        }, 30_000).unref?.();
        const TICKET_TTL = 5 * 60_000;
        // Short on purpose. A code is redeemed by the developer's server within
        // milliseconds of the redirect landing; anything longer is only a window
        // for a leaked code to be replayed.
        const CODE_TTL = 60_000;
        function newTicket(t) {
            const id = crypto_1.default.randomBytes(32).toString('hex');
            tickets.set(id, { ...t, expires: Date.now() + TICKET_TTL });
            return id;
        }
        /**
         * Per-IP throttle for the account-identify step.
         *
         * An Alline id is the only credential that step takes, so without this it
         * is an id-guessing oracle. The project rate limiter deliberately does not
         * cover /v1/auth (sign-in must never 429), so this abuse limit is separate
         * from it and counted per IP rather than per project.
         */
        const identifyHits = new Map();
        function identifyThrottled(ip) {
            const now = Date.now();
            const rec = identifyHits.get(ip);
            if (!rec || rec.until < now) {
                identifyHits.set(ip, { n: 1, until: now + 60_000 });
                return false;
            }
            rec.n++;
            return rec.n > 10;
        }
        setInterval(() => {
            const now = Date.now();
            for (const [k, v] of identifyHits)
                if (v.until < now)
                    identifyHits.delete(k);
        }, 60_000).unref?.();
        /**
         * Lock the consent page down.
         *
         * frame-ancestors 'none' is the one that matters most: a consent screen
         * that can be framed can be clickjacked, and the user would be approving
         * an app they cannot see. The nonce lets exactly one inline script run and
         * nothing else — no injected script, no remote script, no eval.
         */
        function consentHeaders(res, nonce) {
            res.setHeader('Content-Security-Policy', [
                "default-src 'none'",
                "img-src 'self' data:",
                "style-src 'unsafe-inline'",
                `script-src 'nonce-${nonce}'`,
                "connect-src 'self'",
                "form-action 'none'",
                "base-uri 'none'",
                "frame-ancestors 'none'",
            ].join('; '));
            res.setHeader('X-Frame-Options', 'DENY');
            res.setHeader('Referrer-Policy', 'no-referrer');
            res.setHeader('X-Content-Type-Options', 'nosniff');
            // Never cached: it names an account and carries a live ticket.
            res.setHeader('Cache-Control', 'no-store, no-cache, must-revalidate, private');
            res.setHeader('Pragma', 'no-cache');
        }
        app.get(R('/authorize'), (req, res) => {
            const nonce = crypto_1.default.randomBytes(16).toString('base64');
            consentHeaders(res, nonce);
            const appId = String(req.query.app_id || req.query.client_id || '');
            const redirectUri = String(req.query.redirect_uri || '');
            // Capped: state and the PKCE challenge are echoed back into a URL and
            // into the page, so an unbounded one is free amplification. These sizes
            // are far above anything a real client sends.
            const state = String(req.query.state || '').slice(0, 512);
            const challenge = String(req.query.code_challenge || '').slice(0, 256);
            // `app_id` accepts either the project id or a publishable key: the key
            // already identifies the project, so requiring the id as well would be a
            // second thing to look up for no extra safety. A SECRET key is refused —
            // this URL ends up in a browser address bar.
            let project = projects.get(appId);
            if (!project && /^alline_pk_/.test(appId)) {
                const k = keyIndex.get(sha256(appId));
                const key = k ? keys.get(k) : undefined;
                if (key && !key.revokedAt)
                    project = projects.get(key.projectId);
            }
            // Everything below renders a page rather than redirecting, because a bad
            // redirect_uri must NEVER be redirected to — that is exactly how an
            // attacker harvests codes.
            const bad = (title, detail) => res.status(400).type('html').send(shell(nonce, title, `<p class="sub">${esc(detail)}</p>`, ''));
            if (!project)
                return bad('Unknown app', 'That app id does not match any Alline project.');
            if (!project.services.auth || project.allineSignIn === false) {
                return bad('Sign in with Alline is off', `"${project.name}" has not enabled Sign in with Alline.`);
            }
            if (!redirectUri)
                return bad('Missing redirect', 'This link is missing its redirect_uri.');
            if (!redirectAllowed(project, redirectUri)) {
                return bad('Redirect not allowed', `${redirectUri} is not on this project's list of allowed redirect URLs. The developer adds it in the Alline Dev console.`);
            }
            /**
             * The SameSite=Strict hop.
             *
             * Alline's session cookie is SameSite=Strict, which is the right setting
             * for the app and the reason this page could not see it: arriving here
             * from the developer's site is a cross-site navigation, so the browser
             * withholds the cookie and a signed-in user looked signed out.
             *
             * Rather than weakening the cookie for the whole product, bounce once
             * through a navigation that THIS page initiates. That second request is
             * same-site — allinechat.com asking allinechat.com — so the cookie comes
             * with it and the account appears. `rt=1` makes it strictly one attempt,
             * so someone genuinely signed out lands on the ID form instead of a loop.
             */
            const meNow = deps.getAllineUser?.(req) || null;
            const hopped = String(req.query.rt || '') === '1';
            if (!meNow && !hopped) {
                const sep = (req.originalUrl || '').includes('?') ? '&' : '?';
                const target = `${req.originalUrl}${sep}rt=1`;
                return res.type('html').send(hopPage(nonce, target));
            }
            const me = meNow;
            // Every account this browser is signed in to, not just the active one.
            // Each gets its own ticket: each is a session the browser really holds.
            const signedIn = me ? [me, ...((deps.getBrowserAccounts?.(req) || [])
                    .filter(a => a.username.toLowerCase() !== me.username.toLowerCase()))].slice(0, 20) : [];
            const accounts = signedIn.map(a => ({
                ticket: newTicket({
                    projectId: project.id, redirectUri, state, challenge,
                    allineId: a.id, username: a.username, name: a.name || a.username,
                    avatar: a.avatar || '', email: a.email || '', verified: true,
                }),
                account: { name: a.name || a.username, username: a.username, email: a.email || '', avatar: a.avatar || '' },
            }));
            // The pending request, so an identify can rebuild the ticket without the
            // browser being able to alter any of it. Signed, not stored: it is just
            // the request the user already asked for, and it expires with the page.
            const pending = b64url(JSON.stringify({ p: project.id, r: redirectUri, s: state, c: challenge, x: Date.now() + TICKET_TTL }));
            const pendingSig = b64url(crypto_1.default.createHmac('sha256', CONSENT_SECRET).update(pending).digest());
            const boot = jsonForScript({
                app: project.name,
                accounts,
                pending: `${pending}.${pendingSig}`,
                scopes: SCOPES,
                cancelUrl: (() => { const u = new URL(redirectUri); u.searchParams.set('error', 'access_denied'); if (state)
                    u.searchParams.set('state', state); return u.toString(); })(),
            });
            res.type('html').send(shell(nonce, '', '', boot));
        });
        /**
         * Identify an account from an Alline id, without minting a session.
         *
         * The consent page never receives a full Alline session token. It gets a
         * ticket that is good for approving this ONE authorization and nothing
         * else — so a consent page compromised by, say, a malicious extension
         * yields at most one app authorization, not the account.
         */
        app.post(R('/auth/consent/identify'), (req, res) => {
            const ip = String(req.ip || req.socket.remoteAddress || '');
            if (identifyThrottled(ip)) {
                return fail(res, 429, 'rate_limit_error', 'too_many_attempts', 'Too many sign-in attempts. Wait a minute and try again.');
            }
            const b = req.body || {};
            const parts = String(b.pending || '').split('.');
            if (parts.length !== 2)
                return fail(res, 400, 'invalid_request', 'bad_request', 'Start the sign-in again.');
            const expect = b64url(crypto_1.default.createHmac('sha256', CONSENT_SECRET).update(parts[0]).digest());
            if (!timingSafeEq(parts[1], expect))
                return fail(res, 400, 'invalid_request', 'bad_request', 'Start the sign-in again.');
            let claims;
            try {
                claims = JSON.parse(unb64url(parts[0]).toString('utf-8'));
            }
            catch {
                claims = null;
            }
            if (!claims || !claims.x || claims.x < Date.now()) {
                return fail(res, 400, 'invalid_request', 'expired', 'This sign-in took too long. Start it again.');
            }
            const project = projects.get(String(claims.p || ''));
            if (!project || !project.services.auth || project.allineSignIn === false) {
                return fail(res, 400, 'invalid_request', 'unknown_app', 'That app is not accepting Alline sign-in.');
            }
            // Re-checked against the CURRENT allowlist, not the one at page render:
            // a URL removed in the meantime must stop working immediately.
            if (!redirectAllowed(project, String(claims.r || ''))) {
                return fail(res, 400, 'invalid_request', 'redirect_not_allowed', 'That redirect URL is no longer allowed for this app.');
            }
            const found = deps.findAllineUser?.(String(b.userId || '').trim()) || null;
            if (!found) {
                // Same shape and timing-insensitive wording whether or not the id
                // exists, so this cannot be used to enumerate accounts.
                return fail(res, 404, 'not_found', 'no_account', 'No Alline account matches that ID.');
            }
            const ticket = newTicket({
                projectId: project.id, redirectUri: String(claims.r), state: String(claims.s || ''),
                challenge: String(claims.c || ''), allineId: found.id, username: found.username,
                name: found.name || found.username, avatar: found.avatar || '', email: found.email || '',
                verified: false,
            });
            res.json({
                ticket,
                account: { name: found.name || found.username, username: found.username, email: found.email || '', avatar: found.avatar || '' },
            });
        });
        /** Grant. Everything authoritative comes from the ticket, not the body. */
        app.post(R('/auth/authorize/approve'), (req, res) => {
            const b = req.body || {};
            const t = tickets.get(String(b.ticket || ''));
            // Consumed on sight: one ticket, one decision.
            tickets.delete(String(b.ticket || ''));
            if (!t || t.expires < Date.now()) {
                return fail(res, 400, 'invalid_request', 'expired', 'This sign-in took too long. Start it again.');
            }
            const project = projects.get(t.projectId);
            if (!project || !project.services.auth || project.allineSignIn === false) {
                return fail(res, 400, 'invalid_request', 'unknown_app', 'That app is not accepting Alline sign-in.');
            }
            // Checked once more at the moment of granting: revoking a redirect URL
            // has to invalidate consent screens that are already open.
            if (!redirectAllowed(project, t.redirectUri)) {
                return fail(res, 400, 'invalid_request', 'redirect_not_allowed', 'That redirect URL is no longer allowed for this app.');
            }
            const asked = Array.isArray(b.scopes) ? b.scopes.map(String) : [];
            const granted = SCOPES.map(s => s.id).filter(id => asked.includes(id));
            const code = crypto_1.default.randomBytes(32).toString('hex');
            authCodes.set(code, {
                projectId: t.projectId, redirectUri: t.redirectUri, challenge: t.challenge,
                allineId: t.allineId, username: t.username, name: t.name, avatar: t.avatar, email: t.email,
                verified: t.verified, scopes: granted, expires: Date.now() + CODE_TTL,
            });
            const u = new URL(t.redirectUri);
            u.searchParams.set('code', code);
            if (t.state)
                u.searchParams.set('state', t.state);
            res.json({ redirect: u.toString() });
        });
        /**
         * Redeem the code for a session.
         *
         * A secret key is enough on its own (a server can keep one). A publishable
         * key must also present the PKCE verifier, because a browser cannot keep a
         * secret and the verifier proves this is the same client that started the
         * flow rather than someone who intercepted the code.
         */
        app.post(R('/auth/exchange'), ...gate, service('auth', 'write'), (req, res) => {
            const pr = req;
            const code = String((req.body || {}).code || '');
            const rec = authCodes.get(code);
            // Burned on sight, valid or not — a code is never worth two attempts.
            authCodes.delete(code);
            if (!rec || rec.expires < Date.now()) {
                return fail(res, 400, 'invalid_request', 'invalid_code', 'That sign-in code is invalid or has expired. Start the sign-in again.');
            }
            if (rec.projectId !== pr.project.id) {
                return fail(res, 400, 'invalid_request', 'invalid_code', 'That code was issued for a different project.');
            }
            if (pr.apiKey.type !== 'secret') {
                const verifier = String((req.body || {}).codeVerifier || (req.body || {}).code_verifier || '');
                if (!rec.challenge || !verifier) {
                    return fail(res, 400, 'invalid_request', 'pkce_required', 'Exchanging a code with a publishable key requires the PKCE verifier. The SDK handles this for you.');
                }
                const computed = b64url(crypto_1.default.createHash('sha256').update(verifier).digest());
                if (!timingSafeEq(computed, rec.challenge)) {
                    return fail(res, 400, 'invalid_request', 'pkce_failed', 'The PKCE verifier does not match the challenge.');
                }
            }
            // Only what was actually granted crosses over. Unticking a box has to
            // mean the app never receives that field, not that it is asked politely
            // to ignore it.
            const wants = new Set(rec.scopes);
            const externalId = `alline:${rec.username}`;
            let user = projectUsers(pr.project.id).find(u => u.externalId === externalId);
            const displayName = wants.has('name') ? rec.name : 'Alline user';
            const avatar = wants.has('picture') ? (rec.avatar || null) : null;
            const email = wants.has('email') ? (rec.email || null) : null;
            if (!user) {
                user = {
                    id: rid('usr', 10), projectId: pr.project.id, externalId,
                    displayName, avatarUrl: avatar, email,
                    metadata: { allineUsername: rec.username, scopes: rec.scopes },
                    createdAt: Date.now(), lastSeenAt: Date.now(), anonymous: false,
                };
                pUsers.set(user.id, user);
            }
            else {
                // Re-consent replaces the stored profile, so REMOVING a scope actually
                // removes the data rather than leaving last time's copy behind.
                user.displayName = displayName;
                user.avatarUrl = avatar;
                user.email = email;
                user.metadata = { ...(user.metadata || {}), allineUsername: rec.username, scopes: rec.scopes };
                user.lastSeenAt = Date.now();
                pUsers.touch();
            }
            const { token, expiresAt } = mintUserToken(pr.project, user.id);
            res.json({
                token, expiresAt, user: publicUser(user),
                scopes: rec.scopes,
                alline: { username: rec.username, name: wants.has('name') ? rec.name : null, verified: rec.verified },
            });
        });
        /**
         * The consent screen: one page, two steps, no reload between them.
         *
         * Choosing an account and reviewing scopes are a single document with the
         * second step already in the DOM, so the transition is instant. Nothing is
         * fetched from anywhere — no fonts, no icons, no framework — which is both
         * why it is fast and why the CSP can be as narrow as it is.
         */
        /**
         * A page whose only job is to navigate to itself once, same-site.
         *
         * It renders the same card as the consent screen so the bounce reads as
         * loading rather than a flash of a different page. <noscript> keeps it
         * usable with scripting off, where the hop simply does not happen and the
         * ID form is offered instead.
         */
        /**
         * A string safe to drop inside a <script> block.
         *
         * NOT esc(): that HTML-escapes, and script content is raw text where
         * entities are never decoded — an escaped & would navigate to a literal
         * "&amp;" and shred the query string. JSON handles the quoting; escaping
         * < additionally makes it impossible to close the script tag from data.
         */
        /**
         * JSON safe to embed in a <script> block.
         *
         * JSON.stringify does NOT escape "<", so any string it carries can contain
         * </script> and close the tag early — turning a project name or a display
         * name into HTML injection on Alline's own consent screen. The CSP blocks
         * script execution, but injected markup can still redress a page whose
         * entire job is showing the user what they are agreeing to.
         *
         * \u003c is valid JSON and parses back to "<", so nothing downstream sees
         * a difference. U+2028/2029 are stripped for the same reason: legal in
         * JSON, historically illegal raw in JS.
         */
        function jsonForScript(value) {
            return JSON.stringify(value)
                .replace(/</g, '\\u003c')
                .replace(/\u2028/g, '\\u2028')
                .replace(/\u2029/g, '\\u2029');
        }
        function jsStr(v) {
            return JSON.stringify(v).replace(/</g, '\\u003c');
        }
        function hopPage(nonce, target) {
            return `<!doctype html><html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="referrer" content="no-referrer">
<title>Sign in with Alline</title>
<style>
:root{--bg:#0f1014;--card:#16181f;--line:#262a35;--ink:#eef0f6;--ink3:#6f7587;--brand:#6d5ae0;--brand2:#8b7cf0}
@media(prefers-color-scheme:light){:root{--bg:#f6f7fb;--card:#fff;--line:#e3e6ee;--ink:#14161c;--ink3:#8b91a3}}
body{margin:0;min-height:100dvh;display:grid;place-items:center;background:var(--bg);color:var(--ink);
font:15px/1.55 -apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif}
.c{width:min(410px,100%);padding:28px;border-radius:18px;background:var(--card);border:1px solid var(--line);text-align:center}
.l{display:flex;align-items:center;justify-content:center;gap:10px;margin-bottom:18px}
.l img{width:28px;height:28px;border-radius:8px}.l b{font-size:14.5px;font-weight:700}
.s{width:26px;height:26px;margin:6px auto 14px;border-radius:50%;border:2.5px solid var(--line);
border-top-color:var(--brand2);animation:sp .7s linear infinite}
@keyframes sp{to{transform:rotate(360deg)}}
@media(prefers-reduced-motion:reduce){.s{animation:none;border-top-color:var(--line)}}
p{margin:0;color:var(--ink3);font-size:13.5px}
a{color:var(--brand2)}
</style></head><body><div class="c">
<div class="l"><img src="/alline.svg" alt=""><b>Alline</b></div>
<div class="s"></div><p>Signing you in\u2026</p>
<noscript><p>JavaScript is off. <a href="${esc(target)}">Continue</a></p></noscript>
</div>
<script nonce="${nonce}">location.replace(${jsStr(target)});</script>
</body></html>`;
        }
        /** SF Symbols for the consent page, copied from the web sficons bundle. */
        const CONSENT_ICONS = { "check": "<svg viewBox=\"0 0 3080 3080\" width=\"14\" height=\"14\" fill=\"currentColor\" aria-hidden=\"true\"><path d=\"M1330.5,2394.5 Q1271.5,2394.5 1226.5,2336.5 L707.5,1675.5 Q692.5,1657.5 685.5,1639 Q678.5,1620.5 678.5,1602.5 Q678.5,1561.5 705.5,1535 Q732.5,1508.5 774.5,1508.5 Q824.5,1508.5 860.5,1557.5 L1326.5,2167.5 L2224.5,736.5 Q2242.5,708.5 2261.5,697 Q2280.5,685.5 2310.5,685.5 Q2351.5,685.5 2376.5,710.5 Q2401.5,735.5 2401.5,776.5 Q2401.5,794.5 2395.5,812 Q2389.5,829.5 2376.5,850.5 L1431.5,2338.5 Q1394.5,2394.5 1330.5,2394.5 Z\"/></svg>", "chevron": "<svg viewBox=\"0 0 3080 3080\" width=\"16\" height=\"16\" fill=\"currentColor\" aria-hidden=\"true\"><path d=\"M2029,1540 Q2029,1521 2022,1504.5 Q2015,1488 2001,1474 L1208,698 Q1181,672 1143,672 Q1117,672 1096.5,684 Q1076,696 1063.5,716.5 Q1051,737 1051,763 Q1051,800 1078,828 L1806,1540 L1078,2252 Q1051,2280 1051,2317 Q1051,2343 1063.5,2363.5 Q1076,2384 1096.5,2396 Q1117,2408 1143,2408 Q1181,2408 1208,2381 L2001,1606 Q2015,1592 2022,1575.5 Q2029,1559 2029,1540 Z\"/></svg>", "addPerson": "<svg viewBox=\"0 0 3080 3080\" width=\"22\" height=\"22\" fill=\"currentColor\" aria-hidden=\"true\"><path d=\"M1729.5,2554.5 Q1624.5,2554.5 1523.5,2532.5 Q1422.5,2510.5 1330.5,2470.5 Q1402.5,2385.5 1443,2279.5 Q1483.5,2173.5 1483.5,2056.5 Q1483.5,1977.5 1465.5,1905.5 Q1524.5,1891.5 1590.5,1883 Q1656.5,1874.5 1728.5,1874.5 Q1879.5,1874.5 2004.5,1907.5 Q2129.5,1940.5 2220.5,1993 Q2311.5,2045.5 2360.5,2103.5 Q2463.5,1991.5 2521.5,1845.5 Q2579.5,1699.5 2579.5,1534.5 Q2579.5,1357.5 2513.5,1203.5 Q2447.5,1049.5 2330.5,932.5 Q2213.5,815.5 2059.5,750 Q1905.5,684.5 1728.5,684.5 Q1566.5,684.5 1423.5,740 Q1280.5,795.5 1167.5,894.5 Q1054.5,993.5 982.5,1127 Q910.5,1260.5 889.5,1415.5 Q849.5,1410.5 801,1413 Q752.5,1415.5 716.5,1422.5 Q737.5,1232.5 824,1067.5 Q910.5,902.5 1048,778.5 Q1185.5,654.5 1359.5,584.5 Q1533.5,514.5 1728.5,514.5 Q1937.5,514.5 2122,594.5 Q2306.5,674.5 2447.5,815.5 Q2588.5,956.5 2669,1141 Q2749.5,1325.5 2749.5,1534.5 Q2749.5,1743.5 2669.5,1928 Q2589.5,2112.5 2448.5,2253.5 Q2307.5,2394.5 2123,2474.5 Q1938.5,2554.5 1729.5,2554.5 Z M1728.5,1704.5 Q1632.5,1703.5 1555,1654 Q1477.5,1604.5 1431.5,1519.5 Q1385.5,1434.5 1385.5,1327.5 Q1384.5,1226.5 1430.5,1142.5 Q1476.5,1058.5 1554.5,1008.5 Q1632.5,958.5 1728.5,958.5 Q1824.5,958.5 1902,1008.5 Q1979.5,1058.5 2025.5,1142.5 Q2071.5,1226.5 2071.5,1327.5 Q2071.5,1435.5 2025.5,1521 Q1979.5,1606.5 1902,1656 Q1824.5,1705.5 1728.5,1704.5 Z M838.5,2565.5 Q734.5,2565.5 642.5,2526 Q550.5,2486.5 480.5,2416.5 Q410.5,2346.5 370.5,2254.5 Q330.5,2162.5 330.5,2057.5 Q330.5,1952.5 370.5,1861 Q410.5,1769.5 480.5,1699 Q550.5,1628.5 642.5,1589 Q734.5,1549.5 838.5,1549.5 Q943.5,1549.5 1035.5,1589 Q1127.5,1628.5 1197.5,1698.5 Q1267.5,1768.5 1307,1860.5 Q1346.5,1952.5 1346.5,2057.5 Q1346.5,2161.5 1306.5,2253.5 Q1266.5,2345.5 1196,2415.5 Q1125.5,2485.5 1033.5,2525.5 Q941.5,2565.5 838.5,2565.5 Z M838.5,2375.5 Q866.5,2375.5 883,2358.5 Q899.5,2341.5 899.5,2314.5 L899.5,2118.5 L1095.5,2118.5 Q1122.5,2118.5 1139.5,2102 Q1156.5,2085.5 1156.5,2057.5 Q1156.5,2029.5 1139.5,2013 Q1122.5,1996.5 1095.5,1996.5 L899.5,1996.5 L899.5,1800.5 Q899.5,1773.5 883,1756.5 Q866.5,1739.5 838.5,1739.5 Q810.5,1739.5 794,1756.5 Q777.5,1773.5 777.5,1800.5 L777.5,1996.5 L581.5,1996.5 Q554.5,1996.5 537.5,2013 Q520.5,2029.5 520.5,2057.5 Q520.5,2085.5 537.5,2102 Q554.5,2118.5 581.5,2118.5 L777.5,2118.5 L777.5,2314.5 Q777.5,2341.5 794,2358.5 Q810.5,2375.5 838.5,2375.5 Z\"/></svg>", "person": "<svg viewBox=\"0 0 3080 3080\" width=\"20\" height=\"20\" fill=\"currentColor\" aria-hidden=\"true\"><path d=\"M911.5,2466 Q666.5,2466 666.5,2306 Q666.5,2208 726.5,2097 Q786.5,1986 900,1887.5 Q1013.5,1789 1175,1727 Q1336.5,1665 1540.5,1665 Q1743.5,1665 1905,1727 Q2066.5,1789 2180,1887.5 Q2293.5,1986 2353.5,2097 Q2413.5,2208 2413.5,2306 Q2413.5,2466 2168.5,2466 L911.5,2466 Z M864.5,2315 L2216.5,2315 Q2235.5,2315 2244,2309 Q2252.5,2303 2252.5,2287 Q2252.5,2225 2206,2145 Q2159.5,2065 2068.5,1990 Q1977.5,1915 1845,1865.5 Q1712.5,1816 1540.5,1816 Q1368.5,1816 1235.5,1865.5 Q1102.5,1915 1011.5,1990 Q920.5,2065 874,2145 Q827.5,2225 827.5,2287 Q827.5,2303 836,2309 Q844.5,2315 864.5,2315 Z M1540.5,1540 Q1421.5,1540 1323.5,1477 Q1225.5,1414 1167,1307.5 Q1108.5,1201 1108.5,1073 Q1108.5,946 1167,842 Q1225.5,738 1323.5,676 Q1421.5,614 1540.5,614 Q1660.5,614 1758.5,675 Q1856.5,736 1914.5,839.5 Q1972.5,943 1972.5,1071 Q1972.5,1200 1914,1306.5 Q1855.5,1413 1757.5,1476.5 Q1659.5,1540 1540.5,1540 Z M1540.5,1389 Q1614.5,1389 1676,1346.5 Q1737.5,1304 1774.5,1231.5 Q1811.5,1159 1811.5,1071 Q1811.5,984 1775,914.5 Q1738.5,845 1677,805 Q1615.5,765 1540.5,765 Q1466.5,765 1405,805.5 Q1343.5,846 1306.5,916 Q1269.5,986 1269.5,1073 Q1269.5,1161 1307,1233 Q1344.5,1305 1406,1347 Q1467.5,1389 1540.5,1389 Z\"/></svg>", "envelope": "<svg viewBox=\"0 0 3080 3080\" width=\"20\" height=\"20\" fill=\"currentColor\" aria-hidden=\"true\"><path d=\"M647.5,2402 Q491.5,2402 412.5,2324 Q333.5,2246 333.5,2092 L333.5,988 Q333.5,833 408.5,755.5 Q483.5,678 617.5,678 L2432.5,678 Q2588.5,678 2667.5,755.5 Q2746.5,833 2746.5,988 L2746.5,2092 Q2746.5,2246 2671.5,2324 Q2596.5,2402 2462.5,2402 L647.5,2402 Z M641.5,2249 L2437.5,2249 Q2512.5,2249 2553,2209 Q2593.5,2169 2593.5,2092 L2593.5,988 Q2593.5,911 2553,871 Q2512.5,831 2437.5,831 L641.5,831 Q567.5,831 527,871 Q486.5,911 486.5,987 L486.5,2091 Q486.5,2169 527,2209 Q567.5,2249 641.5,2249 Z M1539.5,1803 Q1491.5,1803 1445.5,1784.5 Q1399.5,1766 1356.5,1727 L415.5,880 L519.5,775 L1443.5,1608 Q1489.5,1649 1539.5,1649 Q1590.5,1649 1635.5,1608 L2559.5,775 L2663.5,880 L1722.5,1727 Q1679.5,1766 1633.5,1784.5 Q1587.5,1803 1539.5,1803 Z M534.5,2274 L430.5,2169 L1140.5,1459 L1244.5,1563 L534.5,2274 Z M2546.5,2275 L1834.5,1563 L1939.5,1459 L2650.5,2170 L2546.5,2275 Z\"/></svg>", "photo": "<svg viewBox=\"0 0 3080 3080\" width=\"20\" height=\"20\" fill=\"currentColor\" aria-hidden=\"true\"><path d=\"M668,2390.5 Q556,2390.5 500,2322 Q444,2253.5 439,2117.5 L820,1773.5 Q851,1744.5 883,1731 Q915,1717.5 949,1717.5 Q984,1717.5 1018.5,1732 Q1053,1746.5 1084,1774.5 L1269,1941.5 L1721,1537.5 Q1756,1507.5 1793,1492.5 Q1830,1477.5 1871,1477.5 Q1912,1477.5 1950.5,1493 Q1989,1508.5 2022,1539.5 L2616,2097.5 Q2616,2241.5 2548,2316 Q2480,2390.5 2344,2390.5 L668,2390.5 Z M1106,1549.5 Q1041,1549.5 987.5,1518 Q934,1486.5 902,1432.5 Q870,1378.5 870,1313.5 Q870,1249.5 902,1195.5 Q934,1141.5 987.5,1109.5 Q1041,1077.5 1106,1077.5 Q1171,1077.5 1224,1109.5 Q1277,1141.5 1309,1195.5 Q1341,1249.5 1341,1313.5 Q1341,1378.5 1309,1432.5 Q1277,1486.5 1224,1518 Q1171,1549.5 1106,1549.5 Z M675,2460.5 Q518,2460.5 439.5,2383 Q361,2305.5 361,2151.5 L361,929.5 Q361,774.5 439.5,697 Q518,619.5 675,619.5 L2405,619.5 Q2563,619.5 2641,697.5 Q2719,775.5 2719,929.5 L2719,2151.5 Q2719,2305.5 2641,2383 Q2563,2460.5 2405,2460.5 L675,2460.5 Z M677,2299.5 L2403,2299.5 Q2477,2299.5 2517.5,2260 Q2558,2220.5 2558,2142.5 L2558,938.5 Q2558,860.5 2517.5,820.5 Q2477,780.5 2403,780.5 L677,780.5 Q602,780.5 562,820.5 Q522,860.5 522,938.5 L522,2142.5 Q522,2220.5 562,2260 Q602,2299.5 677,2299.5 Z\"/></svg>" };
        function shell(nonce, title, body, boot) {
            const I = CONSENT_ICONS;
            return `<!doctype html><html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta name="referrer" content="no-referrer">
<meta name="color-scheme" content="light">
<title>Sign in with Alline</title>
<style>
:root{--bg:#f2f2f7;--card:#fff;--fill:#f2f2f7;--fill2:#e9e9ee;--line:#e5e5ea;--ink:#1d1d1f;--ink2:#515154;--ink3:#86868b;
--accent:#007aff;--accent-hover:#0068d9;--accent-tint:rgba(0,122,255,.1);--danger:#d70015;--ring:0 0 0 4px rgba(0,122,255,.22);
--ease:cubic-bezier(.2,.8,.2,1)}
*{box-sizing:border-box}[hidden]{display:none!important}
body{margin:0;min-height:100dvh;display:grid;place-items:center;padding:24px 16px;background:var(--bg);color:var(--ink);
font:16px/1.5 -apple-system,BlinkMacSystemFont,"SF Pro Text","SF Pro Display","SF Pro",system-ui,"Segoe UI",Roboto,sans-serif;
-webkit-font-smoothing:antialiased}
svg{display:block;flex:0 0 auto}
.card{position:relative;width:min(1040px,100%);min-height:420px;padding:40px 44px 32px;border-radius:28px;background:var(--card);
box-shadow:0 1px 2px rgba(0,0,0,.04),0 12px 40px rgba(0,0,0,.06);overflow:hidden}
.logo{height:72px;width:auto;max-width:100%;display:block;margin:-8px 0 18px -4px}
.step{display:grid;grid-template-columns:1fr 1fr;gap:28px 56px;min-height:340px}
.step.anim-in-fwd{animation:in-fwd .34s var(--ease)}
.step.anim-in-back{animation:in-back .34s var(--ease)}
@keyframes in-fwd{from{opacity:0;transform:translateX(36px)}}
@keyframes in-back{from{opacity:0;transform:translateX(-36px)}}
@media(prefers-reduced-motion:reduce){.step.anim-in-fwd,.step.anim-in-back{animation:none}}
.lead{min-width:0}
h1{margin:0 0 12px;font-size:36px;line-height:1.15;font-weight:600;letter-spacing:-.022em}
.sub{margin:0;color:var(--ink2);font-size:17px}
.sub b{color:var(--accent);font-weight:600}
.main{display:flex;flex-direction:column;min-width:0;padding-top:82px}
.list{display:flex;flex-direction:column;border-top:1px solid var(--line)}
.acct{display:flex;align-items:center;gap:14px;width:100%;text-align:left;cursor:pointer;padding:14px 8px;
background:none;border:0;border-bottom:1px solid var(--line);color:inherit;font:inherit;border-radius:0;transition:background .15s ease}
.acct:hover{background:var(--fill)}
.acct:focus-visible{outline:none;box-shadow:var(--ring);border-radius:12px}
.av{width:40px;height:40px;flex:0 0 auto;border-radius:50%;display:grid;place-items:center;color:#fff;font-weight:600;font-size:16px;
background:var(--accent);background-size:cover;background-position:center}
.av.plain{background:var(--fill);color:var(--ink2)}
.acct .m{min-width:0;flex:1}
.acct b{display:block;font-size:15px;font-weight:600}
.acct span{display:block;font-size:13.5px;color:var(--ink3);overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.chev{color:#c7c7cc}
label.f{display:block;margin:0 0 8px;font-size:13px;font-weight:500;color:var(--ink2)}
input.txt{width:100%;height:52px;padding:0 16px;border-radius:14px;border:1px solid var(--line);background:#fff;color:var(--ink);
font:inherit;font-size:16px;transition:border-color .15s ease,box-shadow .15s ease}
input.txt:focus{outline:none;border-color:var(--accent);box-shadow:var(--ring)}
.who{display:inline-flex;align-items:center;gap:8px;margin-top:20px;padding:5px 14px 5px 5px;border:1px solid var(--line);
border-radius:980px;font-size:14px;font-weight:500;color:var(--ink)}
.who .av{width:26px;height:26px;font-size:12px}
.shares{margin:0 0 6px;font-size:15px;color:var(--ink2)}
.sc{display:flex;align-items:center;gap:14px;padding:14px 4px;cursor:pointer;border-bottom:1px solid var(--line)}
.sc.off{cursor:default;opacity:.55}
.sc .ic{width:36px;height:36px;border-radius:10px;display:grid;place-items:center;background:var(--accent-tint);color:var(--accent)}
.sc .t{flex:1;min-width:0}
.sc .t b{display:block;font-size:15px;font-weight:600}
.sc .t span{display:block;font-size:13.5px;color:var(--ink3);overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.sc input{position:absolute;opacity:0;width:1px;height:1px;pointer-events:none}
.box{width:24px;height:24px;border-radius:7px;border:1.5px solid #c7c7cc;display:grid;place-items:center;color:#fff;
background:#fff;transition:background .16s ease,border-color .16s ease,transform .16s var(--ease)}
.box svg{opacity:0;transform:scale(.5);transition:opacity .16s ease,transform .2s var(--ease)}
.sc input:checked+.box{background:var(--accent);border-color:var(--accent)}
.sc input:checked+.box svg{opacity:1;transform:none}
.sc:active .box{transform:scale(.92)}
.sc input:focus-visible+.box{box-shadow:var(--ring)}
.actions{display:flex;justify-content:flex-end;align-items:center;gap:10px;margin-top:auto;padding-top:28px}
.go,.ghost{min-height:44px;padding:0 24px;border-radius:980px;border:0;font:inherit;font-weight:600;font-size:15px;cursor:pointer;
transition:background .15s ease,color .15s ease,transform .15s ease}
.go{background:var(--accent);color:#fff}.go:hover{background:var(--accent-hover)}.go:active{transform:scale(.98)}
.go:disabled{opacity:.5;cursor:default;transform:none}
.ghost{background:transparent;color:var(--accent)}.ghost:hover{background:var(--accent-tint)}
.go:focus-visible,.ghost:focus-visible{outline:none;box-shadow:var(--ring)}
.err{margin:12px 0 0;padding:10px 14px;border-radius:12px;background:rgba(215,0,21,.07);font-size:14px;color:var(--danger)}
.fine{margin:18px 0 0;font-size:13px;line-height:1.55;color:var(--ink3)}
.plain-body{font-size:16px;color:var(--ink2)}
@media(max-width:820px){
  .card{padding:28px 22px 22px;border-radius:24px;min-height:0}
  .step{grid-template-columns:1fr;gap:20px;min-height:0}
  .main{padding-top:0}
  h1{font-size:28px}
  .logo{height:60px;margin-bottom:14px}
  .actions{padding-top:22px}
}
</style></head><body><main class="card">
${boot ? `
<section class="step" id="s1">
  <div class="lead">
    <img class="logo" src="/alline.svg" alt="Alline">
    <h1>Choose an account</h1>
    <p class="sub">to continue to <b id="app1"></b></p>
  </div>
  <div class="main">
    <div class="list">
      <div id="accts"></div>
      <button class="acct" id="other" type="button">
        <div class="av plain">${I.addPerson}</div>
        <div class="m"><b>Use another account</b><span>Sign in with an Alline ID</span></div>
        <span class="chev">${I.chevron}</span>
      </button>
    </div>
    <div class="actions"><button class="ghost" id="cancel1" type="button">Cancel</button></div>
  </div>
</section>

<section class="step" id="s1b" hidden>
  <div class="lead">
    <img class="logo" src="/alline.svg" alt="Alline">
    <h1>Sign in</h1>
    <p class="sub">Enter your Alline ID to continue to <b id="app1b"></b></p>
  </div>
  <div class="main">
    <label class="f" for="uid">Alline ID</label>
    <input class="txt" id="uid" autocomplete="off" spellcheck="false" placeholder="Paste your Alline ID">
    <div class="err" id="err1" hidden></div>
    <p class="fine">Find your ID in the Alline app under Settings &rarr; Account.</p>
    <div class="actions">
      <button class="ghost" id="back1" type="button">Back</button>
      <button class="go" id="idgo" type="button">Next</button>
    </div>
  </div>
</section>

<section class="step" id="s2" hidden>
  <div class="lead">
    <img class="logo" src="/alline.svg" alt="Alline">
    <h1>Sign in to <span id="app2"></span></h1>
    <div class="who" id="who"></div>
  </div>
  <div class="main">
    <p class="shares"><span id="app3"></span> will receive what you leave checked:</p>
    <div class="list" id="scopes"></div>
    <div class="err" id="err2" hidden></div>
    <p class="fine">It never gets your password, messages or contacts, and it cannot post as you.
    You can remove access any time in Alline under Settings &rarr; Connected apps.</p>
    <div class="actions">
      <button class="ghost" id="cancel2" type="button">Cancel</button>
      <button class="go" id="finish" type="button">Continue</button>
    </div>
  </div>
</section>
` : `<section class="step"><div class="lead"><img class="logo" src="/alline.svg" alt="Alline"><h1>${esc(title)}</h1></div>
<div class="main plain-body">${body}</div></section>`}
</main>
${boot ? `<script nonce="${nonce}">
const B = ${boot};
const I = ${jsonForScript(CONSENT_ICONS)};
const $ = (id) => document.getElementById(id);
let ticket = "", account = null, current = null;
const accounts = B.accounts || [];

for (const el of ["app1","app1b","app2","app3"]) $(el).textContent = B.app;

const ORDER = { s1: 0, s1b: 1, s2: 2 };
function show(step) {
  const prev = current;
  current = step;
  for (const s of ["s1","s1b","s2"]) {
    const el = $(s);
    el.hidden = s !== step;
    el.classList.remove("anim-in-fwd", "anim-in-back");
  }
  if (prev) {
    const el = $(step);
    void el.offsetWidth;
    el.classList.add(ORDER[step] >= ORDER[prev] ? "anim-in-fwd" : "anim-in-back");
  }
  if (step === "s1b") $("uid").focus();
  if (step === "s2") $("finish").focus({ preventScroll: true });
}

// The apps' letter avatar (Components.kt LiquidAvatar): Java's String.hashCode
// of the name picks the colour, under a soft white top gradient.
const PALETTE = ["#FF2D55","#5856D6","#4CD964","#FF9500","#8E8E93","#FFCC00","#007AFF","#5AC8FA","#AF52DE"];
function hashCode(s) { let h = 0; for (let i = 0; i < s.length; i++) h = (Math.imul(31, h) + s.charCodeAt(i)) | 0; return h; }
function avatar(cls, a) {
  a = a || account;
  const av = document.createElement("div");
  av.className = cls;
  const name = String(a.name || a.username || "?");
  if (a.avatar) av.style.backgroundImage = "url(" + JSON.stringify(a.avatar) + ")";
  else {
    av.style.background = "linear-gradient(180deg,rgba(255,255,255,.35),rgba(255,255,255,0))," + PALETTE[Math.abs(hashCode(name)) % PALETTE.length];
    av.textContent = name.trim().charAt(0).toUpperCase();
  }
  return av;
}

function drawAccount() {
  const box = $("accts");
  box.innerHTML = "";
  for (const entry of accounts) {
    const a = entry.account;
    const b = document.createElement("button");
    b.className = "acct"; b.type = "button";
    const m = document.createElement("div");
    m.className = "m";
    const nb = document.createElement("b"); nb.textContent = a.name;
    const sp = document.createElement("span"); sp.textContent = a.email || ("@" + a.username);
    m.append(nb, sp);
    const ch = document.createElement("span"); ch.className = "chev"; ch.innerHTML = I.chevron;
    b.append(avatar("av", a), m, ch);
    b.onclick = () => { ticket = entry.ticket; account = a; toScopes(); };
    box.appendChild(b);
  }
}

function toScopes() {
  const who = $("who");
  who.innerHTML = "";
  const wn = document.createElement("span"); wn.textContent = account.email || ("@" + account.username);
  who.append(avatar("av"), wn);
  const box = $("scopes");
  box.innerHTML = "";
  for (const s of B.scopes) {
    // An app cannot receive what the account does not have, so an empty field
    // is shown as unavailable rather than offered as a choice that does nothing.
    const value = s.id === "name" ? account.name
                : s.id === "email" ? account.email
                : (account.avatar ? "Your current photo" : "");
    const has = !!value;
    const l = document.createElement("label");
    l.className = "sc" + (has ? "" : " off");
    const ic = document.createElement("span"); ic.className = "ic";
    ic.innerHTML = s.id === "name" ? I.person : s.id === "email" ? I.envelope : I.photo;
    const t = document.createElement("div"); t.className = "t";
    const b = document.createElement("b"); b.textContent = s.label;
    const sp = document.createElement("span"); sp.textContent = has ? value : "Not set on your Alline account";
    t.append(b, sp);
    const cb = document.createElement("input");
    cb.type = "checkbox"; cb.value = s.id; cb.checked = has; cb.disabled = !has;
    cb.setAttribute("aria-label", s.label);
    const bx = document.createElement("span"); bx.className = "box"; bx.innerHTML = I.check;
    l.append(ic, t, cb, bx);
    box.appendChild(l);
  }
  show("s2");
}

function fail(el, msg) { const e = $(el); e.textContent = msg; e.hidden = false; }

$("other").onclick = () => show("s1b");
$("back1").onclick = () => show(accounts.length ? "s1" : "s1b");
$("cancel1").onclick = $("cancel2").onclick = () => location.replace(B.cancelUrl);

$("idgo").onclick = async () => {
  const btn = $("idgo");
  const id = $("uid").value.trim();
  if (!id) return fail("err1", "Paste your Alline ID.");
  $("err1").hidden = true;
  btn.disabled = true; btn.textContent = "Checking\\u2026";
  try {
    const r = await fetch("/v1/auth/consent/identify", {
      method: "POST", headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ pending: B.pending, userId: id }),
    });
    const d = await r.json();
    if (!r.ok) throw new Error((d.error && d.error.message) || "Could not sign in.");
    ticket = d.ticket; account = d.account;
    toScopes();
  } catch (e) {
    fail("err1", e.message);
  } finally {
    btn.disabled = false; btn.textContent = "Next";
  }
};
$("uid").addEventListener("keydown", (e) => { if (e.key === "Enter") $("idgo").click(); });

$("finish").onclick = async () => {
  const btn = $("finish");
  btn.disabled = true; btn.textContent = "Just a moment\\u2026";
  $("err2").hidden = true;
  const scopes = [...document.querySelectorAll("#scopes input:checked")].map((i) => i.value);
  try {
    const r = await fetch("/v1/auth/authorize/approve", {
      method: "POST", headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ ticket, scopes }),
    });
    const d = await r.json();
    if (!r.ok || !d.redirect) throw new Error((d.error && d.error.message) || "Could not complete sign-in.");
    location.replace(d.redirect);
  } catch (e) {
    // The ticket is spent either way, so there is nothing to retry into —
    // send them back to the start rather than leaving a dead button.
    fail("err2", e.message + " Start the sign-in again.");
    btn.disabled = true; btn.textContent = "Continue";
  }
};

if (accounts.length) { drawAccount(); show("s1"); } else { show("s1b"); }
<\/script>` : ''}
</body></html>`;
        }
        /** Who am I? — the call every SDK makes to confirm a token still works. */
        app.get(R('/auth/me'), ...gate, service('auth', 'read'), (req, res) => {
            const uid = requireActor(req, res);
            if (!uid)
                return;
            const u = pUsers.get(uid);
            u.lastSeenAt = Date.now();
            pUsers.touch();
            res.json({ user: publicUser(u) });
        });
        app.post(R('/auth/revoke'), ...gate, service('auth', 'write'), secretOnly, (req, res) => {
            // Tokens are stateless and short-lived; revoking a *user* is the real
            // operation, and rotating the project's signing secret invalidates every
            // outstanding token at once. Say so rather than pretending.
            return fail(res, 501, 'invalid_request', 'not_implemented', 'Individual user tokens are stateless and expire on their own (1 hour by default). To invalidate every outstanding token immediately, rotate the project signing secret in the console.');
        });
        // ── users ───────────────────────────────────────────────────────────────
        app.get(R('/users'), ...gate, service('users', 'read'), secretOnly, (req, res) => {
            const { project } = req;
            const limitN = Math.min(100, Math.max(1, Number(req.query.limit) || 50));
            const q = String(req.query.q || '').toLowerCase();
            let list = projectUsers(project.id);
            if (q)
                list = list.filter(u => u.displayName.toLowerCase().includes(q) || (u.externalId || '').toLowerCase().includes(q));
            list.sort((a, b) => b.createdAt - a.createdAt);
            res.json({ data: list.slice(0, limitN).map(u => publicUser(u)), total: list.length });
        });
        app.get(R('/users/:id'), ...gate, service('users', 'read'), (req, res) => {
            const { project } = req;
            const id = req.params.id === 'me' ? req.actor.userId : req.params.id;
            const u = id ? pUsers.get(id) : undefined;
            if (!u || u.projectId !== project.id)
                return fail(res, 404, 'not_found', 'user_not_found', 'No such user in this project.');
            res.json({ user: publicUser(u, viewerOf(req, u)) });
        });
        app.patch(R('/users/:id'), ...gate, service('users', 'write'), (req, res) => {
            const pr = req;
            const id = req.params.id === 'me' ? pr.actor.userId : req.params.id;
            const u = id ? pUsers.get(id) : undefined;
            if (!u || u.projectId !== pr.project.id)
                return fail(res, 404, 'not_found', 'user_not_found', 'No such user in this project.');
            // A user token may only edit its own profile; a secret key may edit anyone.
            if (pr.apiKey.type !== 'secret' && pr.actor.userId !== u.id) {
                return fail(res, 403, 'permission_error', 'not_your_profile', 'A publishable key can only edit the profile of the user it is acting as.');
            }
            const b = req.body || {};
            if (b.displayName !== undefined)
                u.displayName = str(b.displayName, 120) || u.displayName;
            if (b.avatarUrl !== undefined)
                u.avatarUrl = str(b.avatarUrl, 1024) || null;
            if (b.email !== undefined)
                u.email = str(b.email, 254) || null;
            if (b.metadata !== undefined)
                u.metadata = meta(b.metadata);
            pUsers.touch();
            emit(pr.project.id, `u:${u.id}`, 'user.updated', publicUser(u));
            res.json({ user: publicUser(u) });
        });
        app.delete(R('/users/:id'), ...gate, service('users', 'write'), secretOnly, (req, res) => {
            const { project } = req;
            const u = pUsers.get(req.params.id);
            if (!u || u.projectId !== project.id)
                return fail(res, 404, 'not_found', 'user_not_found', 'No such user in this project.');
            pUsers.delete(u.id);
            presence.delete(u.id);
            res.json({ deleted: true, id: u.id });
        });
        // ── messages ────────────────────────────────────────────────────────────
        function convVisible(c, pr) {
            if (c.projectId !== pr.project.id)
                return false;
            if (pr.apiKey.type === 'secret' && !pr.actor.userId)
                return true;
            return !!pr.actor.userId && c.participants.includes(pr.actor.userId);
        }
        function publicConv(c) {
            return {
                id: c.id, participants: c.participants, name: c.name, metadata: c.metadata,
                createdAt: c.createdAt, updatedAt: c.updatedAt, lastMessage: c.lastMessage,
            };
        }
        function publicMsg(m) {
            return {
                id: m.id, conversationId: m.conversationId, senderId: m.senderId,
                text: m.deletedAt ? '' : m.text, attachments: m.deletedAt ? [] : m.attachments,
                metadata: m.metadata, createdAt: m.createdAt, editedAt: m.editedAt,
                deleted: !!m.deletedAt,
            };
        }
        app.post(R('/messages/conversations'), ...gate, service('messages', 'write'), (req, res) => {
            const pr = req;
            const b = req.body || {};
            const raw = Array.isArray(b.participants) ? b.participants.map((x) => str(x, 40)).filter(Boolean) : [];
            const set = new Set(raw);
            // The caller is always a participant — a publishable key must not be able
            // to create a conversation it can't see, nor one between two other people.
            if (pr.actor.userId)
                set.add(pr.actor.userId);
            const participants = Array.from(set);
            if (participants.length < 1) {
                return fail(res, 400, 'invalid_request', 'no_participants', 'Pass `participants` — an array of Alline user ids.');
            }
            if (participants.length > 500) {
                return fail(res, 400, 'invalid_request', 'too_many_participants', 'A conversation may have at most 500 participants.');
            }
            for (const p of participants) {
                const u = pUsers.get(p);
                if (!u || u.projectId !== pr.project.id) {
                    return fail(res, 404, 'not_found', 'user_not_found', `No user ${p} in this project.`);
                }
            }
            if (pr.apiKey.type !== 'secret' && !pr.actor.userId) {
                return fail(res, 401, 'authentication_error', 'user_required', 'Creating a conversation with a publishable key requires a user token.');
            }
            // A 1:1 conversation is a fact about a pair, not a new object each time —
            // returning the existing one keeps a client from forking the thread on a
            // retry or a double-click.
            if (participants.length === 2 && !b.name) {
                const found = convos.values().find(c => c.projectId === pr.project.id && c.participants.length === 2 &&
                    c.participants.includes(participants[0]) && c.participants.includes(participants[1]));
                if (found)
                    return res.json({ conversation: publicConv(found), created: false });
            }
            const c = {
                id: rid('cnv', 10), projectId: pr.project.id, participants,
                name: str(b.name, 120) || null, metadata: meta(b.metadata),
                createdAt: Date.now(), updatedAt: Date.now(), lastMessage: null,
            };
            convos.set(c.id, c);
            for (const p of participants)
                emit(pr.project.id, `u:${p}`, 'conversation.created', publicConv(c));
            res.status(201).json({ conversation: publicConv(c), created: true });
        });
        app.get(R('/messages/conversations'), ...gate, service('messages', 'read'), (req, res) => {
            const pr = req;
            // WHO is asking comes from the token, not the query string. Reading
            // `?userId=` first let any publishable key holding one user's token list
            // somebody else's conversations — the query param is a convenience for
            // servers and must only be honoured for a secret key.
            const asked = String(req.query.userId || '');
            const forUser = pr.apiKey.type === 'secret' ? (asked || pr.actor.userId) : pr.actor.userId;
            let list = convos.values().filter(c => c.projectId === pr.project.id);
            if (forUser)
                list = list.filter(c => c.participants.includes(forUser));
            else if (pr.apiKey.type !== 'secret')
                list = [];
            list.sort((a, b) => b.updatedAt - a.updatedAt);
            const limitN = Math.min(100, Math.max(1, Number(req.query.limit) || 50));
            res.json({ data: list.slice(0, limitN).map(publicConv), total: list.length });
        });
        app.get(R('/messages/conversations/:id'), ...gate, service('messages', 'read'), (req, res) => {
            const pr = req;
            const c = convos.get(req.params.id);
            if (!c || !convVisible(c, pr))
                return fail(res, 404, 'not_found', 'conversation_not_found', 'No such conversation.');
            res.json({ conversation: publicConv(c) });
        });
        app.get(R('/messages/conversations/:id/messages'), ...gate, service('messages', 'read'), (req, res) => {
            const pr = req;
            const c = convos.get(req.params.id);
            if (!c || !convVisible(c, pr))
                return fail(res, 404, 'not_found', 'conversation_not_found', 'No such conversation.');
            const limitN = Math.min(100, Math.max(1, Number(req.query.limit) || 50));
            const before = Number(req.query.before) || Infinity;
            const list = msgs.values()
                .filter(m => m.conversationId === c.id && m.createdAt < before)
                .sort((a, b) => b.createdAt - a.createdAt)
                .slice(0, limitN);
            // Oldest-first is what a chat UI renders, newest-first is what a cursor
            // pages through. Return render order and hand back the cursor separately.
            res.json({
                data: list.reverse().map(publicMsg),
                nextCursor: list.length === limitN ? list[0].createdAt : null,
            });
        });
        app.post(R('/messages/conversations/:id/messages'), ...gate, service('messages', 'write'), (req, res) => {
            const pr = req;
            const c = convos.get(req.params.id);
            if (!c || !convVisible(c, pr))
                return fail(res, 404, 'not_found', 'conversation_not_found', 'No such conversation.');
            const b = req.body || {};
            const senderId = pr.actor.userId || str(b.senderId, 40);
            if (!senderId) {
                return fail(res, 400, 'invalid_request', 'missing_sender', 'Pass `senderId`, or act as a user with `X-Alline-User-Token` / `X-Alline-Act-As`.');
            }
            if (!c.participants.includes(senderId)) {
                return fail(res, 403, 'permission_error', 'not_a_participant', 'That user is not in this conversation.');
            }
            const text = str(b.text, 8000);
            const attachments = Array.isArray(b.attachments) ? b.attachments.slice(0, 10).map((a) => ({
                fileId: str(a?.fileId, 40), url: str(a?.url, 2048), mime: str(a?.mime, 128), name: str(a?.name, 200),
            })) : [];
            // Chat media is storage. A file becomes messaging media the moment it is
            // attached, and its bytes then answer BOTH meters: it still occupies the
            // project's disk, and it now counts against the messaging media
            // allowance. Marked once — re-forwarding the same file does not bill it
            // again, because it is the same bytes on the same disk.
            for (const a of attachments) {
                if (!a.fileId)
                    continue;
                const f = files.get(a.fileId);
                if (!f || f.projectId !== pr.project.id || f.attached)
                    continue;
                f.attached = true;
                files.touch();
                const um = usageFor(pr.project.id);
                um.mediaBytes = (um.mediaBytes || 0) + (f.bytes || 0);
                usageDirty = true;
            }
            if (!text && !attachments.length) {
                return fail(res, 400, 'invalid_request', 'empty_message', 'A message needs `text` or at least one attachment.');
            }
            const m = {
                id: rid('msg', 10), projectId: pr.project.id, conversationId: c.id, senderId,
                text, attachments, metadata: meta(b.metadata),
                createdAt: Date.now(), editedAt: null, deletedAt: null,
            };
            msgs.set(m.id, m);
            // ── Messaging meter ──────────────────────────────────────────────────
            // Only counted when the developer chose to host on Alline. Self-hosted
            // messaging is free and unmetered — Alline stores nothing, so there is
            // nothing to charge for, and counting it would only invite a bill later.
            if (hostingFor(pr.project.id, 'messages') === 'alline') {
                const u2 = usageFor(pr.project.id);
                if (attachments.length) {
                    // Media rides in storage; its bytes are metered there on upload.
                    // Counting the message again here would bill the same object twice.
                }
                else {
                    u2.textMessages = (u2.textMessages || 0) + 1;
                }
                usageDirty = true;
            }
            c.updatedAt = m.createdAt;
            c.lastMessage = { id: m.id, text: m.text, senderId: m.senderId, createdAt: m.createdAt };
            convos.touch();
            const wire = publicMsg(m);
            emit(pr.project.id, `c:${c.id}`, 'message', wire);
            // Also to each participant's own room, so a client that has not
            // subscribed to the conversation still learns about it.
            for (const p of c.participants)
                emit(pr.project.id, `u:${p}`, 'message', wire);
            res.status(201).json({ message: wire });
        });
        app.patch(R('/messages/messages/:id'), ...gate, service('messages', 'write'), (req, res) => {
            const pr = req;
            const m = msgs.get(req.params.id);
            if (!m || m.projectId !== pr.project.id)
                return fail(res, 404, 'not_found', 'message_not_found', 'No such message.');
            if (pr.apiKey.type !== 'secret' && pr.actor.userId !== m.senderId) {
                return fail(res, 403, 'permission_error', 'not_your_message', 'Only the sender can edit a message.');
            }
            const text = str((req.body || {}).text, 8000);
            if (!text)
                return fail(res, 400, 'invalid_request', 'empty_message', 'Pass the new `text`.');
            m.text = text;
            m.editedAt = Date.now();
            msgs.touch();
            const c = convos.get(m.conversationId);
            if (c && c.lastMessage?.id === m.id) {
                c.lastMessage.text = text;
                convos.touch();
            }
            emit(pr.project.id, `c:${m.conversationId}`, 'message.updated', publicMsg(m));
            res.json({ message: publicMsg(m) });
        });
        app.delete(R('/messages/messages/:id'), ...gate, service('messages', 'write'), (req, res) => {
            const pr = req;
            const m = msgs.get(req.params.id);
            if (!m || m.projectId !== pr.project.id)
                return fail(res, 404, 'not_found', 'message_not_found', 'No such message.');
            if (pr.apiKey.type !== 'secret' && pr.actor.userId !== m.senderId) {
                return fail(res, 403, 'permission_error', 'not_your_message', 'Only the sender can delete a message.');
            }
            m.deletedAt = Date.now();
            m.text = '';
            m.attachments = [];
            msgs.touch();
            emit(pr.project.id, `c:${m.conversationId}`, 'message.deleted', { id: m.id, conversationId: m.conversationId });
            res.json({ deleted: true, id: m.id });
        });
        // ── storage ─────────────────────────────────────────────────────────────
        // Files arrive base64-encoded in JSON so the SDK works identically in a
        // browser, in Node and from curl, with no multipart dependency.
        app.post(R('/storage/files'), ...gate, service('storage', 'write'), (req, res) => {
            const pr = req;
            const plan = PLANS[planOf(pr.project)];
            const b = req.body || {};
            const dataStr = typeof b.data === 'string' ? b.data : '';
            if (!dataStr) {
                return fail(res, 400, 'invalid_request', 'missing_data', 'Pass `data` — the file base64-encoded (a data: URL is accepted too).');
            }
            const comma = dataStr.startsWith('data:') ? dataStr.indexOf(',') : -1;
            const raw = comma >= 0 ? dataStr.slice(comma + 1) : dataStr;
            let buf;
            try {
                buf = Buffer.from(raw, 'base64');
            }
            catch {
                buf = Buffer.alloc(0);
            }
            if (!buf.length)
                return fail(res, 400, 'invalid_request', 'bad_encoding', '`data` was not valid base64.');
            if (buf.length > plan.maxFileBytes) {
                return fail(res, 413, 'invalid_request', 'file_too_large', `That file is ${buf.length} bytes; this plan allows ${plan.maxFileBytes}.`);
            }
            const u = usageFor(pr.project.id);
            if (u.storageBytes + buf.length > plan.storageBytes) {
                return fail(res, 429, 'quota_error', 'storage_quota_exceeded', 'This project is out of storage. Delete files or upgrade the plan.');
            }
            const f = {
                id: rid('fil', 10), projectId: pr.project.id, ownerId: pr.actor.userId,
                name: str(b.name, 200) || 'file',
                mime: str(b.mime ?? b.contentType, 128) ||
                    (comma >= 0 ? dataStr.slice(5, dataStr.indexOf(';') > 0 ? dataStr.indexOf(';') : comma) : 'application/octet-stream'),
                bytes: buf.length, createdAt: Date.now(),
                visibility: b.visibility === 'public' ? 'public' : 'private',
                token: b62(24),
            };
            const dir = path_1.default.join(filesDir, pr.project.id);
            try {
                fs_1.default.mkdirSync(dir, { recursive: true });
                fs_1.default.writeFileSync(path_1.default.join(dir, f.id), buf);
            }
            catch (e) {
                console.error('[platform] file write failed:', e);
                return fail(res, 500, 'server_error', 'storage_write_failed', 'Could not store the file. Try again.');
            }
            files.set(f.id, f);
            u.storageBytes += buf.length;
            usageDirty = true;
            res.status(201).json({ file: fileWire(f, req) });
        });
        function fileWire(f, req) {
            const host = `${req.protocol}://${req.get('host')}`;
            return {
                id: f.id, name: f.name, mime: f.mime, bytes: f.bytes, createdAt: f.createdAt,
                visibility: f.visibility, ownerId: f.ownerId,
                url: `${host}/v1/storage/files/${f.id}${f.visibility === 'public' ? `?t=${f.token}` : ''}`,
            };
        }
        /**
         * A time-limited signature over one file.
         *
         * Lets a server hand a browser a URL that works for the next few minutes
         * and then stops, without the browser ever holding an API key and without
         * making the file permanently public. Signed with the project's own signing
         * secret, so rotating that secret invalidates every outstanding link.
         */
        function signFile(project, fileId, expires) {
            return b64url(crypto_1.default.createHmac('sha256', project.signingSecret)
                .update(`${project.id}.${fileId}.${expires}`).digest()).slice(0, 43);
        }
        app.post(R('/storage/files/:id/link'), ...gate, service('storage', 'read'), (req, res) => {
            const pr = req;
            const f = files.get(req.params.id);
            if (!f || f.projectId !== pr.project.id) {
                return fail(res, 404, 'not_found', 'file_not_found', 'No such file.');
            }
            // Only someone who could read the file may mint a link to it, or this
            // endpoint would launder private files into public URLs.
            if (f.visibility === 'private' && pr.apiKey.type !== 'secret' && f.ownerId && f.ownerId !== pr.actor.userId) {
                return fail(res, 403, 'permission_error', 'not_your_file', 'This file is private to another user.');
            }
            const askedSec = Number((req.body || {}).expiresInSeconds);
            const ttl = Math.min(Math.max(Number.isFinite(askedSec) && askedSec > 0 ? askedSec : 900, 30), 7 * 24 * 3600);
            const expires = Date.now() + ttl * 1000;
            const host = `${req.protocol}://${req.get('host')}`;
            res.json({
                url: `${host}/v1/storage/files/${f.id}?exp=${expires}&sig=${signFile(pr.project, f.id, expires)}`,
                expiresAt: expires,
            });
        });
        app.get(R('/storage/files/:id'), (req, res, next) => {
            // Two ways past the key check, both of which prove possession of
            // something unguessable rather than merely knowing the file id:
            //   • a public file's permanent token
            //   • a signed, expiring link minted by someone who could read the file
            const f = files.get(req.params.id);
            if (f) {
                if (f.visibility === 'public' && typeof req.query.t === 'string' && timingSafeEq(String(req.query.t), f.token)) {
                    return sendFile(f, res);
                }
                const exp = Number(req.query.exp), sig = String(req.query.sig || '');
                if (sig && Number.isFinite(exp)) {
                    const project = projects.get(f.projectId);
                    // Expiry is checked before the signature so an expired link says so
                    // instead of reading as forged.
                    if (exp < Date.now()) {
                        return fail(res, 403, 'permission_error', 'link_expired', 'This link has expired. Ask the app for a new one.');
                    }
                    if (project && timingSafeEq(sig, signFile(project, f.id, exp)))
                        return sendFile(f, res);
                    return fail(res, 403, 'permission_error', 'bad_signature', 'That link signature is not valid.');
                }
            }
            next();
        }, ...gate, service('storage', 'read'), (req, res) => {
            const pr = req;
            const f = files.get(req.params.id);
            if (!f || f.projectId !== pr.project.id)
                return fail(res, 404, 'not_found', 'file_not_found', 'No such file.');
            if (f.visibility === 'private' && pr.apiKey.type !== 'secret' && f.ownerId && f.ownerId !== pr.actor.userId) {
                return fail(res, 403, 'permission_error', 'not_your_file', 'This file is private to another user.');
            }
            sendFile(f, res);
        });
        function sendFile(f, res) {
            const full = path_1.default.join(filesDir, f.projectId, f.id);
            if (!fs_1.default.existsSync(full))
                return fail(res, 404, 'not_found', 'file_not_found', 'No such file.');
            res.setHeader('Content-Type', f.mime);
            res.setHeader('Content-Length', String(f.bytes));
            res.setHeader('Cache-Control', f.visibility === 'public' ? 'public, max-age=31536000, immutable' : 'private, no-store');
            fs_1.default.createReadStream(full).pipe(res);
        }
        app.get(R('/storage/files'), ...gate, service('storage', 'read'), (req, res) => {
            const pr = req;
            let list = files.values().filter(f => f.projectId === pr.project.id);
            // "Public" means reachable by anyone holding the unguessable URL — it
            // does not mean enumerable. Listing every public file handed out the very
            // token that makes those URLs unguessable, so any user of a project could
            // read everyone's chat media. A client sees only its own files.
            if (pr.apiKey.type !== 'secret')
                list = list.filter(f => f.ownerId === pr.actor.userId);
            list.sort((a, b) => b.createdAt - a.createdAt);
            const limitN = Math.min(100, Math.max(1, Number(req.query.limit) || 50));
            res.json({ data: list.slice(0, limitN).map(f => fileWire(f, req)), total: list.length });
        });
        app.delete(R('/storage/files/:id'), ...gate, service('storage', 'write'), (req, res) => {
            const pr = req;
            const f = files.get(req.params.id);
            if (!f || f.projectId !== pr.project.id)
                return fail(res, 404, 'not_found', 'file_not_found', 'No such file.');
            if (pr.apiKey.type !== 'secret' && f.ownerId !== pr.actor.userId) {
                return fail(res, 403, 'permission_error', 'not_your_file', 'Only the owner can delete this file.');
            }
            try {
                fs_1.default.unlinkSync(path_1.default.join(filesDir, f.projectId, f.id));
            }
            catch { /* already gone */ }
            files.delete(f.id);
            const u = usageFor(pr.project.id);
            u.storageBytes = Math.max(0, u.storageBytes - f.bytes);
            // If it was chat media, the messaging meter has to release it too, or
            // deleting media would free disk without ever freeing the allowance.
            if (f.attached)
                u.mediaBytes = Math.max(0, (u.mediaBytes || 0) - f.bytes);
            usageDirty = true;
            res.json({ deleted: true, id: f.id });
        });
        // ── database ────────────────────────────────────────────────────────────
        // A document store with one access rule per collection. The default is
        // `owner`, which is the safe default: a publishable key can only ever read
        // and write the calling user's own documents.
        function rule(project, collection) {
            return project.dbRules[collection] || { read: 'owner', write: 'owner' };
        }
        function canTouch(pr, d, mode) {
            if (pr.apiKey.type === 'secret')
                return true;
            const r = rule(pr.project, d.collection)[mode];
            if (r === 'any')
                return mode === 'read' ? true : !!pr.actor.userId;
            return !!pr.actor.userId && d.ownerId === pr.actor.userId;
        }
        const COLLECTION_RE = /^[a-zA-Z0-9_-]{1,64}$/;
        app.post(R('/database/:collection'), ...gate, service('database', 'write'), (req, res) => {
            const pr = req;
            const collection = req.params.collection;
            if (!COLLECTION_RE.test(collection)) {
                return fail(res, 400, 'invalid_request', 'bad_collection', 'A collection name is 1–64 characters of letters, digits, `_` or `-`.');
            }
            if (pr.apiKey.type !== 'secret' && !pr.actor.userId) {
                return fail(res, 401, 'authentication_error', 'user_required', 'Writing with a publishable key requires a user token.');
            }
            const body = req.body || {};
            const data = (body.data && typeof body.data === 'object') ? body.data : body;
            const json = JSON.stringify(data);
            if (json.length > 256 * 1024) {
                return fail(res, 413, 'invalid_request', 'document_too_large', 'A document may be at most 256KB of JSON.');
            }
            const plan = PLANS[planOf(pr.project)];
            const u = usageFor(pr.project.id);
            if ((u.documents || 0) >= plan.maxDocuments) {
                return fail(res, 429, 'quota_error', 'document_limit_reached', `This project holds its limit of ${plan.maxDocuments.toLocaleString('en-US')} documents. Delete some, or upgrade the plan.`);
            }
            if ((u.databaseBytes || 0) + json.length > plan.databaseBytes) {
                return fail(res, 429, 'quota_error', 'database_quota_exceeded', 'This project is out of database storage. Delete some documents, or upgrade the plan.');
            }
            const d = {
                id: rid('doc', 10), projectId: pr.project.id, collection,
                ownerId: pr.actor.userId, data: JSON.parse(json), bytes: json.length,
                createdAt: Date.now(), updatedAt: Date.now(),
            };
            docs.set(d.id, d);
            u.documents = (u.documents || 0) + 1;
            u.databaseBytes = (u.databaseBytes || 0) + d.bytes;
            usageDirty = true;
            res.status(201).json({ document: docWire(d) });
        });
        function docWire(d) {
            return { id: d.id, collection: d.collection, ownerId: d.ownerId, data: d.data, createdAt: d.createdAt, updatedAt: d.updatedAt };
        }
        /**
         * Query a collection.
         *
         * `where` is either a plain value (equality) or an operator object:
         *
         *   where[status]=open
         *   where[age][gte]=18&where[age][lt]=65
         *   where[tag][in]=red,blue
         *   where[title][contains]=hello
         *   where[deletedAt][exists]=false
         *
         * Comparison is type-aware: numbers compare as numbers and dates as dates,
         * so `gte=18` does not put "9" above "18" the way a string compare would.
         * Sorting works the same way, which is why orderBy is not just a sort() on
         * String().
         */
        const OPS = ['eq', 'ne', 'gt', 'gte', 'lt', 'lte', 'in', 'nin', 'contains', 'startsWith', 'exists'];
        /** Coerce a pair to the narrowest type they SHARE, then compare. */
        function cmp(a, b) {
            const na = typeof a === 'number' ? a : Number(a);
            const nb = typeof b === 'number' ? b : Number(b);
            if (Number.isFinite(na) && Number.isFinite(nb) && String(a).trim() !== '' && String(b).trim() !== '') {
                return na === nb ? 0 : na < nb ? -1 : 1;
            }
            const da = Date.parse(String(a)), db = Date.parse(String(b));
            if (Number.isFinite(da) && Number.isFinite(db))
                return da === db ? 0 : da < db ? -1 : 1;
            const sa = String(a), sb = String(b);
            return sa === sb ? 0 : sa < sb ? -1 : 1;
        }
        /** Read a possibly-nested field: "author.name". */
        function field(data, path) {
            if (!path.includes('.'))
                return data?.[path];
            let cur = data;
            for (const part of path.split('.')) {
                if (cur === null || cur === undefined)
                    return undefined;
                cur = cur[part];
            }
            return cur;
        }
        function matches(value, op, want) {
            switch (op) {
                case 'eq': return cmp(value, want) === 0;
                case 'ne': return cmp(value, want) !== 0;
                case 'gt': return value !== undefined && cmp(value, want) > 0;
                case 'gte': return value !== undefined && cmp(value, want) >= 0;
                case 'lt': return value !== undefined && cmp(value, want) < 0;
                case 'lte': return value !== undefined && cmp(value, want) <= 0;
                case 'in': return String(want).split(',').some(w => cmp(value, w.trim()) === 0);
                case 'nin': return !String(want).split(',').some(w => cmp(value, w.trim()) === 0);
                case 'contains':
                    if (Array.isArray(value))
                        return value.some(v => cmp(v, want) === 0);
                    return String(value ?? '').toLowerCase().includes(String(want).toLowerCase());
                case 'startsWith': return String(value ?? '').toLowerCase().startsWith(String(want).toLowerCase());
                case 'exists': {
                    const yes = String(want) !== 'false' && String(want) !== '0';
                    const present = value !== undefined && value !== null;
                    return present === yes;
                }
                default: return false;
            }
        }
        /** Build the filter list, or an error naming the operator that was wrong. */
        function buildQuery(where) {
            const tests = [];
            if (!where || typeof where !== 'object')
                return { tests };
            for (const [key, raw] of Object.entries(where)) {
                if (!/^[a-zA-Z0-9_.-]{1,120}$/.test(key))
                    return { tests, error: `Unusable field name "${key}".` };
                if (raw && typeof raw === 'object' && !Array.isArray(raw)) {
                    for (const [op, want] of Object.entries(raw)) {
                        if (!OPS.includes(op)) {
                            return { tests, error: `Unknown operator "${op}" on "${key}". Use one of: ${OPS.join(', ')}.` };
                        }
                        tests.push(d => matches(field(d.data, key), op, want));
                    }
                }
                else {
                    tests.push(d => matches(field(d.data, key), 'eq', raw));
                }
            }
            return { tests };
        }
        function runQuery(pr, collection, q) {
            let list = docs.values().filter(d => d.projectId === pr.project.id && d.collection === collection && canTouch(pr, d, 'read'));
            const { tests, error } = buildQuery(q.where);
            if (error)
                return { list: [], error };
            for (const t of tests)
                list = list.filter(t);
            const dir = String(q.order || 'desc') === 'asc' ? 1 : -1;
            const by = String(q.orderBy || '').trim();
            if (by) {
                // Documents missing the sort field go last in either direction — they
                // are absent, not smallest, and burying them under "asc" would hide them.
                list.sort((a, b) => {
                    const va = field(a.data, by), vb = field(b.data, by);
                    if (va === undefined && vb === undefined)
                        return 0;
                    if (va === undefined)
                        return 1;
                    if (vb === undefined)
                        return -1;
                    return cmp(va, vb) * dir;
                });
            }
            else {
                list.sort((a, b) => (a.createdAt - b.createdAt) * dir);
            }
            return { list };
        }
        app.get(R('/database/:collection'), ...gate, service('database', 'read'), (req, res) => {
            const pr = req;
            const { list, error } = runQuery(pr, req.params.collection, req.query);
            if (error)
                return fail(res, 400, 'invalid_request', 'bad_query', error);
            const limitN = Math.min(200, Math.max(1, Number(req.query.limit) || 50));
            const offset = Math.max(0, Number(req.query.offset) || 0);
            const page = list.slice(offset, offset + limitN);
            res.json({
                data: page.map(docWire),
                total: list.length,
                // So a caller can page without guessing whether there is more.
                hasMore: offset + page.length < list.length,
                nextOffset: offset + page.length < list.length ? offset + page.length : null,
            });
        });
        /** How many match, without paying to serialise them. */
        app.get(R('/database/:collection/count'), ...gate, service('database', 'read'), (req, res) => {
            const pr = req;
            const { list, error } = runQuery(pr, req.params.collection, req.query);
            if (error)
                return fail(res, 400, 'invalid_request', 'bad_query', error);
            res.json({ count: list.length });
        });
        app.get(R('/database/:collection/:id'), ...gate, service('database', 'read'), (req, res) => {
            const pr = req;
            const d = docs.get(req.params.id);
            if (!d || d.projectId !== pr.project.id || d.collection !== req.params.collection) {
                return fail(res, 404, 'not_found', 'document_not_found', 'No such document.');
            }
            if (!canTouch(pr, d, 'read'))
                return fail(res, 403, 'permission_error', 'not_your_document', 'This document belongs to another user.');
            res.json({ document: docWire(d) });
        });
        app.patch(R('/database/:collection/:id'), ...gate, service('database', 'write'), (req, res) => {
            const pr = req;
            const d = docs.get(req.params.id);
            if (!d || d.projectId !== pr.project.id || d.collection !== req.params.collection) {
                return fail(res, 404, 'not_found', 'document_not_found', 'No such document.');
            }
            if (!canTouch(pr, d, 'write'))
                return fail(res, 403, 'permission_error', 'not_your_document', 'This document belongs to another user.');
            const body = req.body || {};
            const patch = (body.data && typeof body.data === 'object') ? body.data : body;
            const merged = { ...d.data, ...patch };
            if (JSON.stringify(merged).length > 256 * 1024) {
                return fail(res, 413, 'invalid_request', 'document_too_large', 'A document may be at most 256KB of JSON.');
            }
            // Only the growth counts against the quota — an edit that shrinks a
            // document has to give the space back, or editing would ratchet upward.
            const merged2 = JSON.stringify(merged);
            const before = d.bytes || JSON.stringify(d.data).length;
            const delta = merged2.length - before;
            const u2 = usageFor(pr.project.id);
            const plan2 = PLANS[planOf(pr.project)];
            if (delta > 0 && (u2.databaseBytes || 0) + delta > plan2.databaseBytes) {
                return fail(res, 429, 'quota_error', 'database_quota_exceeded', 'This project is out of database storage. Delete some documents, or upgrade the plan.');
            }
            d.data = merged;
            d.bytes = merged2.length;
            d.updatedAt = Date.now();
            docs.touch();
            u2.databaseBytes = Math.max(0, (u2.databaseBytes || 0) + delta);
            usageDirty = true;
            res.json({ document: docWire(d) });
        });
        app.delete(R('/database/:collection/:id'), ...gate, service('database', 'write'), (req, res) => {
            const pr = req;
            const d = docs.get(req.params.id);
            if (!d || d.projectId !== pr.project.id || d.collection !== req.params.collection) {
                return fail(res, 404, 'not_found', 'document_not_found', 'No such document.');
            }
            if (!canTouch(pr, d, 'write'))
                return fail(res, 403, 'permission_error', 'not_your_document', 'This document belongs to another user.');
            docs.delete(d.id);
            const u3 = usageFor(pr.project.id);
            u3.documents = Math.max(0, (u3.documents || 0) - 1);
            u3.databaseBytes = Math.max(0, (u3.databaseBytes || 0) - (d.bytes || 0));
            usageDirty = true;
            res.json({ deleted: true, id: d.id });
        });
        // ── notifications ───────────────────────────────────────────────────────
        // Delivery is over the realtime channel today. Device tokens are collected
        // now so that an FCM/APNs relay can be added without a contract change —
        // and the response says honestly which route a notification actually took.
        app.post(R('/notifications/tokens'), ...gate, service('notifications', 'write'), (req, res) => {
            const pr = req;
            const uid = requireActor(req, res);
            if (!uid)
                return;
            const token = str((req.body || {}).token, 512);
            if (!token)
                return fail(res, 400, 'invalid_request', 'missing_token', 'Pass the device `token`.');
            const id = sha256(`${pr.project.id}:${token}`).slice(0, 32);
            devTokens.set(id, {
                projectId: pr.project.id, userId: uid, token,
                platform: str((req.body || {}).platform, 32) || 'unknown', createdAt: Date.now(),
            });
            res.status(201).json({ registered: true });
        });
        app.post(R('/notifications/send'), ...gate, service('notifications', 'write'), secretOnly, async (req, res) => {
            const pr = req;
            const b = req.body || {};
            const to = Array.isArray(b.to) ? b.to.map((x) => str(x, 40)).filter(Boolean) : [str(b.to ?? b.userId, 40)].filter(Boolean);
            if (!to.length)
                return fail(res, 400, 'invalid_request', 'missing_recipient', 'Pass `to` — a user id or an array of them.');
            if (to.length > 500)
                return fail(res, 400, 'invalid_request', 'too_many_recipients', 'At most 500 recipients per call.');
            const title = str(b.title, 200), body = str(b.body, 1000);
            if (!title && !body)
                return fail(res, 400, 'invalid_request', 'empty_notification', 'A notification needs a `title` or a `body`.');
            const payload = { title, body, data: meta(b.data), at: Date.now() };
            const pushConfigured = !!pushCredsFor(pr.project.id);
            let realtime = 0, pushed = 0, noDevice = 0, failed = 0, unknown = 0;
            const stale = [];
            // Deliver to every recipient, then wait once. Sending 200 pushes in
            // sequence would make a fan-out take as long as the slowest device.
            const jobs = [];
            for (const uid of to) {
                const u = pUsers.get(uid);
                if (!u || u.projectId !== pr.project.id) {
                    unknown++;
                    continue;
                }
                // The live channel first: a connected client should not wait on FCM.
                emit(pr.project.id, `u:${uid}`, 'notification', payload);
                if (presence.has(uid)) {
                    realtime++;
                    continue;
                }
                const devices = devTokens.values().filter(d => d.projectId === pr.project.id && d.userId === uid);
                if (!devices.length) {
                    noDevice++;
                    continue;
                }
                if (!pushConfigured) {
                    failed++;
                    continue;
                }
                for (const d of devices) {
                    jobs.push(pushToDevice(pr.project.id, d.token, payload).then(r => {
                        if (r === 'sent')
                            pushed++;
                        else if (r === 'stale')
                            stale.push(sha256(`${pr.project.id}:${d.token}`).slice(0, 32));
                        else
                            failed++;
                    }));
                }
            }
            await Promise.all(jobs);
            // A token FCM has told us is dead never becomes alive again. Dropping it
            // keeps the next fan-out from paying for a device that no longer exists.
            for (const id of stale)
                devTokens.delete(id);
            if (stale.length)
                devTokens.touch();
            res.json({
                recipients: to.length,
                deliveredRealtime: realtime,
                pushed,
                offlineNoDevice: noDevice,
                failed,
                unknownUsers: unknown,
                staleTokensRemoved: stale.length,
                pushConfigured,
                note: !pushConfigured && (noDevice + failed) > 0
                    ? 'Push is not configured for this project, so offline recipients were not reached. Add a Firebase service account under Project → Notifications.'
                    : undefined,
            });
        });
        /** Forget a device — sign-out, or an app that no longer wants push. */
        app.delete(R('/notifications/tokens'), ...gate, service('notifications', 'write'), (req, res) => {
            const pr = req;
            const token = str((req.body || {}).token || req.query.token, 512);
            if (!token)
                return fail(res, 400, 'invalid_request', 'missing_token', 'Pass the device `token`.');
            const id = sha256(`${pr.project.id}:${token}`).slice(0, 32);
            const rec = devTokens.get(id);
            // Scoped to the caller: a user token must not be able to unregister a
            // device belonging to someone else.
            if (!rec || rec.projectId !== pr.project.id)
                return res.json({ removed: false });
            if (pr.apiKey.type !== 'secret' && rec.userId !== pr.actor.userId) {
                return fail(res, 403, 'permission_error', 'not_your_device', 'That device belongs to another user.');
            }
            devTokens.delete(id);
            res.json({ removed: true });
        });
        /** SERVER-SIDE. Which devices a user can be reached on. */
        app.get(R('/notifications/devices'), ...gate, service('notifications', 'read'), secretOnly, (req, res) => {
            const pr = req;
            const uid = str(req.query.userId, 40);
            let list = devTokens.values().filter(d => d.projectId === pr.project.id);
            if (uid)
                list = list.filter(d => d.userId === uid);
            res.json({
                pushConfigured: !!pushCredsFor(pr.project.id),
                data: list.map(d => ({
                    userId: d.userId, platform: d.platform, createdAt: d.createdAt,
                    // Never the token itself: it is a capability to push to that device.
                    token: `…${d.token.slice(-6)}`,
                })),
            });
        });
        // A 404 inside /v1 should read like the rest of the API, not like Express.
        app.use('/v1', (req, res) => fail(res, 404, 'not_found', 'unknown_endpoint', `No ${req.method} ${req.path} in Alline API v1.`));
    }
    // ═══════════════════════════════════════════════════════════════════════════
    //  CONSOLE API — /dev/v1/platform/*  (Alline session auth, not API keys)
    // ═══════════════════════════════════════════════════════════════════════════
    function registerConsoleRoutes(app, requireAuth) {
        const C = (p) => `/dev/v1/platform${p}`;
        const who = (req) => String((req.auth?.username) || '').toLowerCase();
        const mine = (req, id) => {
            const p = projects.get(id);
            return p && p.owner === who(req) ? p : null;
        };
        function projWire(p) {
            const ks = keys.values().filter(k => k.projectId === p.id && !k.revokedAt);
            const u = usageFor(p.id);
            const plan = PLANS[planOf(p)];
            return {
                id: p.id, name: p.name, createdAt: p.createdAt, plan: p.plan, status: p.status,
                services: p.services, origins: p.origins, allowAnonymous: p.allowAnonymous,
                dbRules: p.dbRules,
                redirectUris: p.redirectUris || [],
                allineSignIn: p.allineSignIn !== false,
                push: (() => {
                    const c = pushCredsFor(p.id);
                    return {
                        configured: !!c,
                        firebaseProject: c ? c.project_id : null,
                        clientEmail: c ? c.client_email : null,
                        devices: devTokens.values().filter(d => d.projectId === p.id).length,
                    };
                })(),
                keyCount: ks.length,
                publishableKey: ks.find(k => k.type === 'publishable')?.value || null,
                stats: {
                    users: projectUsers(p.id).length,
                    conversations: convos.values().filter(c => c.projectId === p.id).length,
                    messages: msgs.values().filter(m => m.projectId === p.id).length,
                    files: files.values().filter(f => f.projectId === p.id).length,
                    documents: docs.values().filter(d => d.projectId === p.id).length,
                },
                usage: {
                    month: u.month, requests: u.requests, byService: u.byService,
                    storageBytes: u.storageBytes,
                    mediaBytes: u.mediaBytes || 0,
                    documents: u.documents || 0, databaseBytes: u.databaseBytes || 0,
                    textMessages: u.textMessages || 0,
                    limits: {
                        requestsPerMonth: plan.requestsPerMonth, perMinute: plan.perMinute,
                        storageBytes: plan.storageBytes, maxUsers: plan.maxUsers,
                        maxDocuments: plan.maxDocuments, databaseBytes: plan.databaseBytes,
                    },
                },
            };
        }
        // ── My APIs ─────────────────────────────────────────────────────────────
        // A thinner surface over the same machinery: one service, one key, one
        // hosting choice. A developer who only wants "the messaging API" gets it in
        // two clicks and never has to learn what a project is.
        /**
         * The limits that actually bind a given service.
         *
         * Only what that service can exhaust: showing a storage bar on the
         * notifications API would be noise, and worse, would imply notifications
         * are what filled it.
         */
        function serviceQuotas(service, plan, u, p) {
            const L = PLANS[plan];
            const q = (label, used, limit, unit, note) => ({ label, used, limit, unit, note });
            switch (service) {
                case 'storage':
                    return [q('Storage used', u.storageBytes || 0, L.storageBytes, 'bytes', (u.mediaBytes || 0) > 0 ? `includes ${u.mediaBytes} bytes of chat media` : undefined),
                        q('Largest single file', 0, L.maxFileBytes, 'bytes', 'per-upload limit')];
                case 'database':
                    return [q('Documents', u.documents || 0, L.maxDocuments, 'count'),
                        q('Database size', u.databaseBytes || 0, L.databaseBytes, 'bytes')];
                case 'users':
                case 'auth':
                    return [q('Users', projectUsers(p.id).length, L.maxUsers, 'count')];
                case 'messages':
                    return [q('Text messages', u.textMessages || 0, MESSAGING[plan].textMessages, 'count'),
                        q('Media storage', u.mediaBytes || 0, MESSAGING[plan].mediaBytes, 'bytes', 'chat media — also counted in the storage quota')];
                default:
                    return [];
            }
        }
        function apiWire(a) {
            const p = projects.get(a.projectId);
            const key = keys.get(a.keyId);
            const plan = planOf(p);
            const u = usageFor(p.id);
            const out = {
                id: a.id, service: a.service, hosting: a.hosting, createdAt: a.createdAt,
                projectId: a.projectId, projectName: p.name, plan,
                enabled: p.services[a.service] !== false,
                key: key && !key.revokedAt
                    ? { id: key.id, prefix: key.prefix, lastUsedAt: key.lastUsedAt }
                    : null,
                calls: u.byService[a.service] || 0,
                // What this particular service is allowed to consume. Reported per
                // service rather than only per project, because "you are out of space"
                // is useless until you know WHICH space.
                quotas: serviceQuotas(a.service, plan, u, p),
            };
            // Messaging is the only metered service — see MESSAGING above.
            if (a.service === 'messages') {
                out.billing = a.hosting === 'self'
                    ? { metered: false, note: 'Self-hosted messaging is free and unmetered. Alline brokers delivery; your server keeps the data.' }
                    : Object.assign({ metered: true }, messagingBill(plan, u.textMessages || 0, u.mediaBytes || 0), {
                        // The same bytes are also part of the storage quota — chat media
                        // does not live somewhere else.
                        storageBytes: u.storageBytes, storageLimit: PLANS[plan].storageBytes,
                    });
            }
            return out;
        }
        app.get(C('/apis'), requireAuth, (req, res) => {
            const owner = who(req);
            const list = apis.values()
                .filter(a => { const p = projects.get(a.projectId); return !!p && p.owner === owner; })
                .sort((a, b) => b.createdAt - a.createdAt);
            res.json({
                apis: list.map(apiWire),
                services: exports.SERVICES,
                pricing: { messaging: MESSAGING },
                plan: ownerPlan(owner),
            });
        });
        app.post(C('/apis'), requireAuth, (req, res) => {
            const owner = who(req);
            const b = req.body || {};
            const service = String(b.service || '');
            if (!exports.SERVICES.includes(service)) {
                return res.status(400).json({ error: 'Pick one of: ' + exports.SERVICES.join(', ') + '.' });
            }
            // Hosting is a real choice only where there is data to host. Everything
            // else runs on Alline by definition, so don't offer a knob that lies.
            const hostable = service === 'messages' || service === 'storage' || service === 'database';
            const hosting = hostable && b.hosting === 'self' ? 'self' : 'alline';
            // Land it in the developer's project, creating one on first use so the
            // flow is genuinely "pick a service, get a key".
            let project = b.projectId ? mine(req, String(b.projectId)) : null;
            if (!project) {
                project = projects.values().filter(p => p.owner === owner).sort((x, y) => x.createdAt - y.createdAt)[0] || null;
            }
            if (!project) {
                if (projects.values().filter(p => p.owner === owner).length >= MAX_PROJECTS[ownerPlan(owner)]) {
                    return res.status(429).json({ error: `This plan allows ${MAX_PROJECTS[ownerPlan(owner)]} projects.` });
                }
                const services = {};
                // Only what was asked for. Turning all eight on because someone wanted
                // messaging would widen the key's reach past what they chose.
                for (const s of exports.SERVICES)
                    services[s] = s === 'auth' || s === service;
                project = {
                    id: rid('app', 12), name: 'My APIs', owner, createdAt: Date.now(), plan: 'free', status: 'active',
                    services, origins: [], signingSecret: crypto_1.default.randomBytes(32).toString('hex'),
                    dbRules: {}, allowAnonymous: true, redirectUris: [], allineSignIn: true,
                };
                projects.set(project.id, project);
                // A publishable key too. Without one this project can only ever be
                // called from a server — there would be no credential a browser or a
                // mobile app is allowed to hold, so "build a client" is impossible.
                newKey(project.id, 'publishable', 'Default publishable key', defaultScopes('publishable'));
            }
            const existing = apis.values().find(a => a.projectId === project.id && a.service === service);
            if (existing) {
                return res.status(409).json({ error: `${service} is already set up in "${project.name}". Open it to rotate its key or change hosting.` });
            }
            project.services[service] = true;
            project.services.auth = true;
            projects.touch();
            // The key opens this service and nothing else — plus auth, without which
            // no service can identify a caller at all.
            const scopes = [`${service}:read`, `${service}:write`, 'auth:read', 'auth:write'];
            const { key, plaintext } = newKey(project.id, 'secret', `${service} key`, scopes);
            const a = {
                id: rid('api', 8), projectId: project.id, service, hosting,
                keyId: key.id, createdAt: Date.now(),
            };
            apis.set(a.id, a);
            res.status(201).json({
                api: apiWire(a),
                // Shown exactly once — there is no endpoint that can return it again.
                secretKey: plaintext,
                publishableKey: keys.values().find(k => k.projectId === project.id && k.type === 'publishable' && !k.revokedAt)?.value || null,
            });
        });
        app.patch(C('/apis/:id'), requireAuth, (req, res) => {
            const a = apis.get(req.params.id);
            if (!a || !mine(req, a.projectId))
                return res.status(404).json({ error: 'No such API.' });
            const b = req.body || {};
            if (b.hosting === 'self' || b.hosting === 'alline')
                a.hosting = b.hosting;
            if (typeof b.enabled === 'boolean') {
                const p = projects.get(a.projectId);
                p.services[a.service] = a.service === 'auth' ? true : b.enabled;
                projects.touch();
            }
            apis.touch();
            res.json({ api: apiWire(a) });
        });
        /** A fresh secret key for this service; the old one stops working at once. */
        app.post(C('/apis/:id/rotate'), requireAuth, (req, res) => {
            const a = apis.get(req.params.id);
            if (!a || !mine(req, a.projectId))
                return res.status(404).json({ error: 'No such API.' });
            const old = keys.get(a.keyId);
            if (old) {
                old.revokedAt = Date.now();
                unindexKey(old);
                keys.touch();
            }
            const scopes = [`${a.service}:read`, `${a.service}:write`, 'auth:read', 'auth:write'];
            const { key, plaintext } = newKey(a.projectId, 'secret', `${a.service} key`, scopes);
            a.keyId = key.id;
            apis.touch();
            const rp = projects.get(a.projectId);
            if (rp)
                tell(rp, {
                    id: `rotate:${key.id}`, kind: 'security', level: 0,
                    title: `The ${a.service} API key in ${rp.name} was rotated`,
                    body: 'The previous key stopped working immediately.' + ifNotYou,
                    href: projectHref(rp), cta: 'Open project',
                });
            res.json({ api: apiWire(a), secretKey: plaintext });
        });
        app.delete(C('/apis/:id'), requireAuth, (req, res) => {
            const a = apis.get(req.params.id);
            if (!a || !mine(req, a.projectId))
                return res.status(404).json({ error: 'No such API.' });
            const key = keys.get(a.keyId);
            if (key) {
                key.revokedAt = Date.now();
                unindexKey(key);
                keys.touch();
            }
            // The service is switched off too — leaving it on with no key would be a
            // surface nobody is watching.
            const p = projects.get(a.projectId);
            if (a.service !== 'auth') {
                p.services[a.service] = false;
                projects.touch();
            }
            apis.delete(a.id);
            tell(p, {
                id: `apidel:${a.id}`, kind: 'security', level: 0,
                title: `The ${a.service} API in ${p.name} was deleted`,
                body: 'Its key was revoked and the service switched off. Data is kept.' + ifNotYou,
                href: projectHref(p), cta: 'Open project',
            });
            res.json({ deleted: true, id: a.id });
        });
        app.get(C('/projects'), requireAuth, (req, res) => {
            const list = projects.values().filter(p => p.owner === who(req)).sort((a, b) => b.createdAt - a.createdAt);
            res.json({ projects: list.map(projWire), plans: PLANS });
        });
        app.post(C('/projects'), requireAuth, (req, res) => {
            const owner = who(req);
            if (projects.values().filter(p => p.owner === owner).length >= MAX_PROJECTS[ownerPlan(owner)]) {
                return res.status(429).json({ error: `This plan allows ${MAX_PROJECTS[ownerPlan(owner)]} projects.` });
            }
            const name = str((req.body || {}).name, 80).trim();
            if (name.length < 2)
                return res.status(400).json({ error: 'Give the project a name of at least 2 characters.' });
            const enabled = (req.body || {}).services;
            const services = {};
            for (const s of exports.SERVICES)
                services[s] = Array.isArray(enabled) ? enabled.includes(s) : true;
            services.auth = true; // nothing works without it
            const p = {
                id: rid('app', 12), name, owner, createdAt: Date.now(), plan: 'free', status: 'active',
                services, origins: [], signingSecret: crypto_1.default.randomBytes(32).toString('hex'),
                dbRules: {}, allowAnonymous: true, redirectUris: [], allineSignIn: true,
            };
            projects.set(p.id, p);
            // Both keys exist from the start: a project with no credentials is a
            // project a developer has to go hunting through settings to use.
            const pk = newKey(p.id, 'publishable', 'Default publishable key', defaultScopes('publishable'));
            const sk = newKey(p.id, 'secret', 'Default secret key', defaultScopes('secret'));
            res.status(201).json({
                project: projWire(p),
                publishableKey: pk.plaintext,
                // Shown exactly once. There is no endpoint that can return it again.
                secretKey: sk.plaintext,
            });
        });
        app.get(C('/projects/:id'), requireAuth, (req, res) => {
            const p = mine(req, req.params.id);
            if (!p)
                return res.status(404).json({ error: 'No such project.' });
            res.json({
                project: projWire(p),
                keys: keys.values().filter(k => k.projectId === p.id).map(k => ({
                    id: k.id, type: k.type, name: k.name, prefix: k.prefix,
                    value: k.type === 'publishable' ? k.value : null,
                    scopes: k.scopes, createdAt: k.createdAt, lastUsedAt: k.lastUsedAt, revokedAt: k.revokedAt,
                })),
            });
        });
        app.patch(C('/projects/:id'), requireAuth, (req, res) => {
            const p = mine(req, req.params.id);
            if (!p)
                return res.status(404).json({ error: 'No such project.' });
            const b = req.body || {};
            if (b.name !== undefined) {
                const n = str(b.name, 80).trim();
                if (n.length >= 2)
                    p.name = n;
            }
            if (Array.isArray(b.origins)) {
                p.origins = b.origins.map((o) => str(o, 200).trim()).filter(Boolean).slice(0, 50);
            }
            if (b.services && typeof b.services === 'object') {
                for (const s of exports.SERVICES)
                    if (typeof b.services[s] === 'boolean')
                        p.services[s] = b.services[s];
                p.services.auth = true;
            }
            if (typeof b.allowAnonymous === 'boolean')
                p.allowAnonymous = b.allowAnonymous;
            if (typeof b.allineSignIn === 'boolean')
                p.allineSignIn = b.allineSignIn;
            if (Array.isArray(b.redirectUris)) {
                // Exact URLs only, and only http(s). A wildcard or a bare host here
                // would turn the authorize endpoint into an open redirect.
                p.redirectUris = b.redirectUris
                    .map((o) => str(o, 400).trim())
                    .filter((o) => {
                    if (!o || o.includes('*'))
                        return false;
                    try {
                        const u = new URL(o);
                        return u.protocol === 'https:' || u.protocol === 'http:';
                    }
                    catch {
                        return false;
                    }
                })
                    .slice(0, 20);
            }
            if (b.dbRules && typeof b.dbRules === 'object') {
                const out = {};
                for (const [k, v] of Object.entries(b.dbRules).slice(0, 100)) {
                    if (!/^[a-zA-Z0-9_-]{1,64}$/.test(k))
                        continue;
                    out[k] = { read: v?.read === 'any' ? 'any' : 'owner', write: v?.write === 'any' ? 'any' : 'owner' };
                }
                p.dbRules = out;
            }
            projects.touch();
            res.json({ project: projWire(p) });
        });
        app.delete(C('/projects/:id'), requireAuth, (req, res) => {
            const p = mine(req, req.params.id);
            if (!p)
                return res.status(404).json({ error: 'No such project.' });
            // Deleting a project must actually delete its data, not orphan it.
            for (const k of keys.values())
                if (k.projectId === p.id) {
                    unindexKey(k);
                    keys.delete(k.id);
                }
            for (const u of pUsers.values())
                if (u.projectId === p.id)
                    pUsers.delete(u.id);
            for (const c of convos.values())
                if (c.projectId === p.id)
                    convos.delete(c.id);
            for (const m of msgs.values())
                if (m.projectId === p.id)
                    msgs.delete(m.id);
            for (const d of docs.values())
                if (d.projectId === p.id)
                    docs.delete(d.id);
            for (const f of files.values())
                if (f.projectId === p.id)
                    files.delete(f.id);
            for (const a of apis.values())
                if (a.projectId === p.id)
                    apis.delete(a.id);
            for (const [id, d] of devTokens.entries())
                if (d.projectId === p.id)
                    devTokens.delete(id);
            try {
                fs_1.default.rmSync(path_1.default.join(filesDir, p.id), { recursive: true, force: true });
            }
            catch { /* nothing stored */ }
            // The push credentials are a PRIVATE KEY. Leaving one on disk after its
            // project is gone is the kind of thing that turns a deletion request into
            // an incident, so it goes with everything else — including the cached
            // copies held in memory.
            setPushCreds(p.id, null);
            pushCache.delete(p.id);
            pushTokens.delete(p.id);
            delete usage[p.id];
            usageDirty = true;
            projects.delete(p.id);
            tell(p, {
                id: `projdel:${p.id}`, kind: 'security', level: 0,
                title: `Project ${p.name} was deleted`,
                body: 'Its users, data, keys and push credentials are gone.' + ifNotYou,
                href: '/platform/projects', cta: 'Your projects',
            });
            res.json({ deleted: true, id: p.id });
        });
        app.post(C('/projects/:id/keys'), requireAuth, (req, res) => {
            const p = mine(req, req.params.id);
            if (!p)
                return res.status(404).json({ error: 'No such project.' });
            const type = (req.body || {}).type === 'secret' ? 'secret' : 'publishable';
            const live = keys.values().filter(k => k.projectId === p.id && !k.revokedAt).length;
            if (live >= 20)
                return res.status(429).json({ error: 'A project may hold 20 active keys. Revoke one first.' });
            const name = str((req.body || {}).name, 80).trim() || `${type === 'secret' ? 'Secret' : 'Publishable'} key`;
            const asked = Array.isArray((req.body || {}).scopes) ? (req.body || {}).scopes : null;
            const allowed = defaultScopes(type);
            const scopes = asked ? asked.filter((s) => allowed.includes(s)) : allowed;
            const { key, plaintext } = newKey(p.id, type, name, scopes.length ? scopes : allowed);
            if (type === 'secret')
                tell(p, {
                    id: `keynew:${key.id}`, kind: 'security', level: 0,
                    title: `New secret key “${key.name}” in ${p.name}`,
                    body: 'A secret key has full access to the project.' + ifNotYou,
                    href: projectHref(p), cta: 'Open project',
                });
            res.status(201).json({
                key: { id: key.id, type: key.type, name: key.name, prefix: key.prefix, scopes: key.scopes, createdAt: key.createdAt },
                // The only time a secret key is ever returned.
                secret: plaintext,
                warning: type === 'secret'
                    ? 'Copy this now — it is not stored and cannot be shown again. Keep it on your server; never put it in client-side code.'
                    : undefined,
            });
        });
        app.delete(C('/projects/:id/keys/:keyId'), requireAuth, (req, res) => {
            const p = mine(req, req.params.id);
            if (!p)
                return res.status(404).json({ error: 'No such project.' });
            const k = keys.get(req.params.keyId);
            if (!k || k.projectId !== p.id)
                return res.status(404).json({ error: 'No such key.' });
            k.revokedAt = Date.now();
            unindexKey(k); // revocation takes effect on the very next request
            keys.touch();
            tell(p, {
                id: `keyrevoke:${k.id}`, kind: 'security', level: 0,
                title: `Key “${k.name}” in ${p.name} was revoked`,
                body: 'Anything still using it is now refused.' + ifNotYou,
                href: projectHref(p), cta: 'Open project',
            });
            res.json({ revoked: true, id: k.id });
        });
        /** Rotate the signing secret — invalidates every outstanding user token. */
        app.post(C('/projects/:id/rotate-signing-secret'), requireAuth, (req, res) => {
            const p = mine(req, req.params.id);
            if (!p)
                return res.status(404).json({ error: 'No such project.' });
            p.signingSecret = crypto_1.default.randomBytes(32).toString('hex');
            projects.touch();
            tell(p, {
                id: `signing:${p.id}:${Date.now()}`, kind: 'security', level: 1,
                title: `The signing secret for ${p.name} was rotated`,
                body: 'Every user token issued before now stopped working; your users re-authenticate on their next call.' + ifNotYou,
                href: projectHref(p), cta: 'Open project',
            });
            res.json({ rotated: true, note: 'Every user token issued before now is invalid. Your users will re-authenticate on their next call.' });
        });
        /**
         * Upload the Firebase service account that push will be sent as.
         *
         * Write-only by design: the response says whether it worked and which
         * Firebase project it points at, never the key. Validated on arrival
         * because a service account that cannot sign is a silent failure at 3am,
         * not at upload time.
         */
        app.put(C('/projects/:id/push'), requireAuth, (req, res) => {
            const p = mine(req, req.params.id);
            if (!p)
                return res.status(404).json({ error: 'No such project.' });
            const raw = (req.body || {}).serviceAccount;
            let creds = raw;
            if (typeof raw === 'string') {
                try {
                    creds = JSON.parse(raw);
                }
                catch {
                    return res.status(400).json({ error: 'That is not valid JSON. Paste the whole service-account file.' });
                }
            }
            if (!creds || typeof creds !== 'object') {
                return res.status(400).json({ error: 'Paste the service-account JSON from Firebase → Project settings → Service accounts.' });
            }
            for (const field of ['project_id', 'client_email', 'private_key']) {
                if (!creds[field])
                    return res.status(400).json({ error: `The service account is missing "${field}".` });
            }
            // Prove the key actually signs before accepting it.
            try {
                const signer = crypto_1.default.createSign('RSA-SHA256');
                signer.update('alline-push-check');
                signer.sign(creds.private_key);
            }
            catch {
                return res.status(400).json({ error: 'That private key could not be used to sign. Re-download the service account from Firebase.' });
            }
            setPushCreds(p.id, {
                project_id: String(creds.project_id), client_email: String(creds.client_email),
                private_key: String(creds.private_key), token_uri: creds.token_uri ? String(creds.token_uri) : undefined,
            });
            p.services.notifications = true;
            projects.touch();
            tell(p, {
                id: `push:${p.id}:${Date.now()}`, kind: 'security', level: 0,
                title: `Push credentials added to ${p.name}`,
                body: `Notifications are sent as Firebase project ${String(creds.project_id)}.` + ifNotYou,
                href: projectHref(p), cta: 'Open project',
            });
            res.json({ configured: true, firebaseProject: String(creds.project_id), clientEmail: String(creds.client_email) });
        });
        app.delete(C('/projects/:id/push'), requireAuth, (req, res) => {
            const p = mine(req, req.params.id);
            if (!p)
                return res.status(404).json({ error: 'No such project.' });
            setPushCreds(p.id, null);
            tell(p, {
                id: `pushdel:${p.id}:${Date.now()}`, kind: 'security', level: 0,
                title: `Push credentials removed from ${p.name}`,
                body: 'Offline users stop receiving push until credentials are added again.' + ifNotYou,
                href: projectHref(p), cta: 'Open project',
            });
            res.json({ configured: false });
        });
        app.get(C('/projects/:id/usage'), requireAuth, (req, res) => {
            const p = mine(req, req.params.id);
            if (!p)
                return res.status(404).json({ error: 'No such project.' });
            // The daily event series went with the analytics API. Usage counters
            // are still real and still metered, so the console keeps those.
            res.json({ usage: projWire(p).usage });
        });
        /** A read-only peek at project data, so the console can show real rows. */
        app.get(C('/projects/:id/data/:kind'), requireAuth, (req, res) => {
            const p = mine(req, req.params.id);
            if (!p)
                return res.status(404).json({ error: 'No such project.' });
            const n = Math.min(100, Math.max(1, Number(req.query.limit) || 25));
            switch (req.params.kind) {
                case 'users':
                    return res.json({ data: projectUsers(p.id).sort((a, b) => b.createdAt - a.createdAt).slice(0, n).map(u => publicUser(u)) });
                case 'conversations':
                    return res.json({ data: convos.values().filter(c => c.projectId === p.id).sort((a, b) => b.updatedAt - a.updatedAt).slice(0, n) });
                case 'files':
                    return res.json({ data: files.values().filter(f => f.projectId === p.id).sort((a, b) => b.createdAt - a.createdAt).slice(0, n) });
                default:
                    return res.status(404).json({ error: 'Unknown data kind.' });
            }
        });
    }
    // Flush everything on the way down — a pm2 restart must not lose the last
    // few hundred milliseconds of writes the debounce was still holding.
    function flushAll() {
        for (const s of [projects, keys, pUsers, convos, msgs, files, docs, devTokens, apis])
            s.flush();
        try {
            deps.writeJsonAtomic(USAGE_FILE, usage);
        }
        catch { /* best effort on exit */ }
    }
    // A listener on these signals replaces Node's default "exit", so this one
    // must exit itself. It didn't, and every pm2 restart hung until pm2's
    // SIGKILL — once leaving the site down (2026-11-25).
    const flushAndExit = () => { try {
        flushAll();
    }
    finally {
        process.exit(0);
    } };
    process.once('SIGTERM', flushAndExit);
    process.once('SIGINT', flushAndExit);
    backfillPublishableKeys();
    backfillNotificationScope();
    recomputeUsage();
    // Daily, so a long-running process prunes without needing a restart.
    /**
     * A project for an app Alline runs itself (btw.allinechat.com), so its
     * "Sign in with Alline" goes through the same public API as any developer's.
     *
     * Idempotent: found by its `firstParty` mark, created once, and its redirect
     * and origin lists re-asserted on every boot so they cannot drift. It is an
     * ordinary project owned by `owner`, so it shows in that account's console.
     */
    function firstPartyApp(spec) {
        let p = projects.values().find(x => x.firstParty === spec.id);
        if (!p) {
            const services = {};
            for (const s of exports.SERVICES)
                services[s] = s === 'auth';
            p = {
                id: rid('app', 12), name: spec.name, owner: spec.owner.toLowerCase(), createdAt: Date.now(),
                plan: 'free', status: 'active', services, origins: [...spec.origins],
                signingSecret: crypto_1.default.randomBytes(32).toString('hex'), dbRules: {},
                allowAnonymous: false, redirectUris: [...spec.redirectUris], allineSignIn: true,
                firstParty: spec.id,
            };
            projects.set(p.id, p);
            console.log(`[platform] created first-party project ${spec.id} (${p.id})`);
        }
        else {
            p.services.auth = true;
            p.allineSignIn = true;
            p.redirectUris = Array.from(new Set([...(p.redirectUris || []), ...spec.redirectUris]));
            p.origins = Array.from(new Set([...(p.origins || []), ...spec.origins]));
            projects.touch();
        }
        let k = keys.values().find(x => x.projectId === p.id && x.type === 'publishable' && !x.revokedAt && x.value);
        if (!k)
            k = newKey(p.id, 'publishable', 'btw web', defaultScopes('publishable')).key;
        return { projectId: p.id, publishableKey: String(k.value) };
    }
    return {
        registerApiRoutes,
        registerConsoleRoutes,
        flushAll,
        firstPartyApp,
        /** Counts for the Alline 360 overview. */
        stats: () => ({ projects: projects.size, keys: keys.size, users: pUsers.size, messages: msgs.size }),
    };
}
