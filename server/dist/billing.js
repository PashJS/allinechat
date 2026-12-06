"use strict";
// ═════════════════════════════════════════════════════════════════════════════
// Alline Plus — unified subscription billing service (API v1).
//
// One backend service owns subscription truth for every platform:
//   • Web + Windows  → Paddle Billing hosted checkout (browser flow)
//   • Android        → Google Play Billing (falls back to Paddle checkout when
//                      the build isn't Play-distributed — Alline also ships as
//                      a direct APK)
//   • iOS            → Apple In-App Purchase (StoreKit 2 signed transactions)
//   • Promo codes    → server-granted time (backend-ready gifting/trials)
//
// Paddle acts as MERCHANT OF RECORD: it collects and remits sales tax/VAT
// worldwide, so nothing here computes tax. Card billing is Paddle-only — there
// is deliberately no second card processor to keep in sync.
//
// Design rules (mirrors the platform docs):
//   - The client is NEVER trusted for entitlement. Plus turns on only after
//     this server has verified a Paddle webhook/subscription object, a Play
//     Developer API lookup, or an App Store signed transaction (x5c chain to
//     the pinned Apple root).
//   - Webhooks are signature-verified, idempotent (event-id ledger), and
//     replay-protected (Paddle timestamp tolerance; Apple/Google payloads are
//     re-verified against provider APIs / certificate chains, so a replay can
//     only ever re-assert current truth).
//   - Store notifications are treated as *pokes*: where a provider API exists
//     (Paddle, Google) we re-fetch the authoritative object instead of
//     trusting the pushed body.
//   - All secrets come from environment variables; nothing provider-side is
//     baked into clients.
//
// Provider integrations are implemented against the providers' documented
// HTTPS APIs + signature schemes using Node's crypto — the server deploys as
// plain compiled JS with zero new runtime dependencies (matches this repo's
// single-file deploy pipeline). The wire contracts used here are the same ones
// the official SDKs wrap:
//   Paddle:  JSON REST (api.paddle.com v1) + `Paddle-Signature: ts=…;h1=HMAC-SHA256`
//            webhooks. This is Paddle BILLING, not the legacy Paddle Classic
//            (vendor_id/vendor_auth_code + RSA-signed webhooks) — see BILLING.md
//            for how to confirm which product your account is on.
//   Google:  OAuth2 service-account JWT → androidpublisher subscriptionsv2
//   Apple:   StoreKit 2 JWS (ES256, x5c chain → Apple Root CA-G3) for both
//            client receipts and App Store Server Notifications V2
//
// Scaling note: `tier` is carried everywhere (records, promo codes, status
// payloads) so future tiers (e.g. Alline Pro) are new price/product IDs + a
// tier string — no schema or flow changes.
// ═════════════════════════════════════════════════════════════════════════════
var __importDefault = (this && this.__importDefault) || function (mod) {
    return (mod && mod.__esModule) ? mod : { "default": mod };
};
Object.defineProperty(exports, "__esModule", { value: true });
exports.TIERS = exports.isPlusPlan = exports.FREE_ACCOUNTS = exports.isPlusInterval = exports.isDevPlan = exports.DEV_PLANS = exports.PLUS_PLANS = void 0;
exports.accountTag = accountTag;
exports.accountUuid = accountUuid;
exports.createBilling = createBilling;
const crypto_1 = __importDefault(require("crypto"));
const fs_1 = __importDefault(require("fs"));
const path_1 = __importDefault(require("path"));
const dotenv_1 = __importDefault(require("dotenv"));
const express_rate_limit_1 = __importDefault(require("express-rate-limit"));
// ─── Environment ─────────────────────────────────────────────────────────────
// This module is require()d BEFORE index.ts's own dotenv.config() line runs
// (CommonJS hoists imports above statements), so load .env here too — dotenv
// is idempotent and never overrides variables that are already set.
dotenv_1.default.config();
const PADDLE_API_KEY = process.env.PADDLE_API_KEY || ''; // pdl_live_… / pdl_sdbx_…
const PADDLE_WEBHOOK_SECRET = process.env.PADDLE_WEBHOOK_SECRET || ''; // pdl_ntfset_… signing secret
const PADDLE_PRICE_PLUS = process.env.PADDLE_PRICE_PLUS || ''; // pri_… (Plus 1 TB, $6.99/mo)
const PADDLE_PRICE_PLUS_512 = process.env.PADDLE_PRICE_PLUS_512 || ''; // pri_… (Plus 512 GB, $5.49/mo)
const PADDLE_PRICE_PLUS_256 = process.env.PADDLE_PRICE_PLUS_256 || ''; // pri_… (Plus 256 GB, $3.99/mo)
const PADDLE_PRICE_PLUS_YEAR = process.env.PADDLE_PRICE_PLUS_YEAR || ''; // pri_… (Plus 1 TB, $69.99/yr)
const PADDLE_PRICE_PLUS_512_YEAR = process.env.PADDLE_PRICE_PLUS_512_YEAR || ''; // pri_… (Plus 512 GB, $54.99/yr)
const PADDLE_PRICE_PLUS_256_YEAR = process.env.PADDLE_PRICE_PLUS_256_YEAR || ''; // pri_… (Plus 256 GB, $39.99/yr)
const PADDLE_PRICE_DEVPLUS = process.env.PADDLE_PRICE_DEVPLUS || ''; // pri_… (Alline Dev+, $19.99/mo)
const PADDLE_PRICE_DEVPRO = process.env.PADDLE_PRICE_DEVPRO || ''; // pri_… (Developer Pro, $59.99/mo)
const PADDLE_PRICE_DEVMAX = process.env.PADDLE_PRICE_DEVMAX || ''; // pri_… (Developer Max, $129.99/mo)
/**
 * Client-side token for Paddle.js — a DIFFERENT credential from the API key.
 *
 * Public by design: it is embedded in the checkout page and can only open a
 * checkout for a transaction that already exists, which is why it is safe to
 * serve from /billing/v1/config. Created in Paddle under Developer tools →
 * Authentication → Client-side tokens. Never put PADDLE_API_KEY here.
 */
const PADDLE_CLIENT_TOKEN = process.env.PADDLE_CLIENT_TOKEN || ''; // live_… / test_…
// Sandbox and production are entirely separate Paddle environments with their
// own keys, price ids and dashboards. Derived from the key prefix so a sandbox
// key can never accidentally hit the live API, with an explicit override.
const PADDLE_ENV = (process.env.PADDLE_ENV || '').toLowerCase() ||
    (PADDLE_API_KEY.startsWith('pdl_sdbx_') ? 'sandbox' : 'production');
const PADDLE_API_BASE = PADDLE_ENV === 'sandbox'
    ? 'https://sandbox-api.paddle.com'
    : 'https://api.paddle.com';
const GOOGLE_PLAY_PACKAGE = process.env.GOOGLE_PLAY_PACKAGE || 'com.alline.chat';
const GOOGLE_PLAY_SA_JSON = process.env.GOOGLE_PLAY_SA_JSON || ''; // path to service-account key file
const GOOGLE_PLAY_PLUS_PRODUCT = process.env.GOOGLE_PLAY_PLUS_PRODUCT || 'alline_plus_monthly';
const GOOGLE_RTDN_TOKEN = process.env.GOOGLE_RTDN_TOKEN || ''; // shared secret in the Pub/Sub push URL
const APPLE_BUNDLE_ID = process.env.APPLE_BUNDLE_ID || '';
const APPLE_PLUS_PRODUCT = process.env.APPLE_PLUS_PRODUCT || 'chat.alline.plus.monthly';
const APPLE_ROOT_CA_URL = 'https://www.apple.com/certificateauthority/AppleRootCA-G3.cer';
// Display/reporting only. Every provider configures trials store-side now:
// Paddle on the Price ("trial period"), Play on the base plan offer, Apple on
// the subscription's introductory offer. Nothing here grants trial time.
const PLUS_TRIAL_DAYS = Math.max(0, Number(process.env.PLUS_TRIAL_DAYS || 0));
const PLUS_GRACE_DAYS = Math.max(0, Number(process.env.PLUS_GRACE_DAYS || 3)); // past_due grace
const PUBLIC_BASE_URL = process.env.PUBLIC_BASE_URL || '';
const BILLING_ADMIN_KEY = process.env.BILLING_ADMIN_KEY || '';
const PLUS_PRICE_DISPLAY = { amount: 6.99, currency: 'USD', period: 'month' };
// ── Developer entitlement ("Opposite day") ───────────────────────────────────
// Comma-separated lowercase usernames allowed to grant themselves Plus without
// paying, so Plus features can be built and tested before/independently of the
// payment providers. The allowlist lives ONLY here, server-side: the button in
// the app is a plain API call with no secret in it, so shipping it to every
// user grants nothing to anyone not named below. Empty (the default) disables
// the endpoints entirely — they 404-equivalent with 403.
const DEV_PLUS_USERS = (process.env.DEV_PLUS_USERS || '')
    .split(',').map(s => s.trim().toLowerCase()).filter(Boolean);
// How long a dev grant lasts before the normal expiry sweep reclaims it.
const DEV_PLUS_DAYS = Math.max(1, Number(process.env.DEV_PLUS_DAYS || 30));
/** `price` is per month; `yearPrice` is per year (two months free). */
exports.PLUS_PLANS = {
    '256': { storageGB: 256, price: 3.99, yearPrice: 39.99, gifts: false, accounts: 10, label: '256 GB' },
    '512': { storageGB: 512, price: 5.49, yearPrice: 54.99, gifts: true, accounts: 50, label: '512 GB' },
    '1tb': { storageGB: 1024, price: 6.99, yearPrice: 69.99, gifts: true, accounts: 100, label: '1 TB' },
};
exports.DEV_PLANS = {
    plus: { label: 'Developer+', price: 19.99, includedPlus: null },
    pro: { label: 'Developer Pro', price: 59.99, includedPlus: '512' },
    max: { label: 'Developer Max', price: 129.99, includedPlus: '1tb' },
};
const isDevPlan = (v) => v === 'plus' || v === 'pro' || v === 'max';
exports.isDevPlan = isDevPlan;
const isPlusInterval = (v) => v === 'month' || v === 'year';
exports.isPlusInterval = isPlusInterval;
/** Accounts one device may hold without Plus. */
exports.FREE_ACCOUNTS = 3;
const isPlusPlan = (v) => v === '256' || v === '512' || v === '1tb';
exports.isPlusPlan = isPlusPlan;
exports.TIERS = ['plus', 'devplus'];
class BillingError extends Error {
    status;
    code;
    paddleCode;
    constructor(status, code, message) {
        super(message || code);
        this.status = status;
        this.code = code;
    }
}
// ─── Small helpers ───────────────────────────────────────────────────────────
const b64url = (b) => Buffer.from(b).toString('base64').replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
const fromB64url = (s) => Buffer.from(s.replace(/-/g, '+').replace(/_/g, '/'), 'base64');
function timingEq(a, b) {
    const ab = Buffer.from(a);
    const bb = Buffer.from(b);
    return ab.length === bb.length && crypto_1.default.timingSafeEqual(ab, bb);
}
/** Paddle timestamps are RFC3339 strings ("2026-08-01T12:00:00.000Z") or null. */
function paddleTime(s) {
    if (!s)
        return 0;
    const t = Date.parse(String(s));
    return Number.isFinite(t) ? t : 0;
}
/** Deterministic per-user account tag sent to the stores, so a purchase can be
 *  matched back to the Alline account that made it (wrong-account detection).
 *  Google: obfuscatedAccountId (sha256 hex). Apple: appAccountToken (UUID). */
function accountTag(usernameLc) {
    return crypto_1.default.createHash('sha256').update('alline:' + usernameLc).digest('hex');
}
function accountUuid(usernameLc) {
    const h = crypto_1.default.createHash('sha256').update('alline:' + usernameLc).digest();
    const b = Buffer.from(h.subarray(0, 16));
    b[6] = (b[6] & 0x0f) | 0x50; // version 5-style deterministic UUID
    b[8] = (b[8] & 0x3f) | 0x80;
    const hex = b.toString('hex');
    return `${hex.slice(0, 8)}-${hex.slice(8, 12)}-${hex.slice(12, 16)}-${hex.slice(16, 20)}-${hex.slice(20)}`;
}
// ═════════════════════════════════════════════════════════════════════════════
function createBilling(deps) {
    const SUBS_FILE = path_1.default.join(deps.dataDir, 'subscriptions.json');
    const EVENTS_FILE = path_1.default.join(deps.dataDir, 'billing-events.json');
    const PROMO_FILE = path_1.default.join(deps.dataDir, 'promo-codes.json');
    const APPLE_ROOT_FILE = process.env.APPLE_ROOT_CA_PATH || path_1.default.join(deps.dataDir, 'AppleRootCA-G3.cer');
    /**
     * Subscriptions, keyed `username|tier`.
     *
     * It used to be keyed by username alone, which allowed exactly one paid
     * subscription per account. Rows written under the old scheme are migrated
     * here, on load: a key with no separator is a Plus row from before Dev+
     * existed, and is re-keyed rather than dropped.
     */
    const subKey = (usernameLc, tier) => `${usernameLc}|${tier}`;
    const subs = new Map();
    for (const [k, v] of deps.readJsonOrBackup(SUBS_FILE, [])) {
        if (k.includes('|')) {
            subs.set(k, v);
            continue;
        }
        const rec = { ...v, tier: v.tier || 'plus' };
        subs.set(subKey(k, rec.tier), rec);
    }
    const saveSubs = () => deps.writeJsonAtomic(SUBS_FILE, Array.from(subs.entries()));
    /** One user's record for one tier. */
    const getSub = (usernameLc, tier) => subs.get(subKey(usernameLc, tier));
    /** Every tier this user holds a record for, entitled or not. */
    const subsOf = (usernameLc) => exports.TIERS.map(t => getSub(usernameLc, t)).filter(Boolean);
    /** Which tier a Paddle price id belongs to, or null if it is not ours. */
    function planOfPrice(priceId) {
        if (!priceId)
            return null;
        if (priceId === PADDLE_PRICE_PLUS || priceId === PADDLE_PRICE_PLUS_YEAR)
            return '1tb';
        if (priceId === PADDLE_PRICE_PLUS_512 || priceId === PADDLE_PRICE_PLUS_512_YEAR)
            return '512';
        if (priceId === PADDLE_PRICE_PLUS_256 || priceId === PADDLE_PRICE_PLUS_256_YEAR)
            return '256';
        return null;
    }
    /** Monthly or yearly, for one of our Plus prices; null for anything else. */
    function intervalOfPrice(priceId) {
        if (!priceId)
            return null;
        if (priceId === PADDLE_PRICE_PLUS_YEAR || priceId === PADDLE_PRICE_PLUS_512_YEAR || priceId === PADDLE_PRICE_PLUS_256_YEAR)
            return 'year';
        if (priceId === PADDLE_PRICE_PLUS || priceId === PADDLE_PRICE_PLUS_512 || priceId === PADDLE_PRICE_PLUS_256)
            return 'month';
        return null;
    }
    const priceOfPlan = (plan, interval = 'month') => interval === 'year'
        ? (plan === '256' ? PADDLE_PRICE_PLUS_256_YEAR : plan === '512' ? PADDLE_PRICE_PLUS_512_YEAR : PADDLE_PRICE_PLUS_YEAR)
        : (plan === '256' ? PADDLE_PRICE_PLUS_256 : plan === '512' ? PADDLE_PRICE_PLUS_512 : PADDLE_PRICE_PLUS);
    /** Which developer level a Paddle price is, or null if it isn't one. */
    function devPlanOfPrice(priceId) {
        if (!priceId)
            return null;
        if (priceId === PADDLE_PRICE_DEVPLUS)
            return 'plus';
        if (priceId === PADDLE_PRICE_DEVPRO)
            return 'pro';
        if (priceId === PADDLE_PRICE_DEVMAX)
            return 'max';
        return null;
    }
    const priceOfDevPlan = (p) => p === 'pro' ? PADDLE_PRICE_DEVPRO : p === 'max' ? PADDLE_PRICE_DEVMAX : PADDLE_PRICE_DEVPLUS;
    function tierOfPrice(priceId) {
        if (planOfPrice(priceId))
            return 'plus';
        if (devPlanOfPrice(priceId))
            return 'devplus';
        return null;
    }
    const priceOfTier = (tier) => tier === 'devplus' ? PADDLE_PRICE_DEVPLUS : PADDLE_PRICE_PLUS;
    /** The developer level while the developer subscription is entitled. */
    function devPlanOf(usernameLc) {
        const rec = getSub(usernameLc, 'devplus');
        return isEntitled(rec) ? (rec.devPlan || 'plus') : null;
    }
    /** Plus that comes with a paid Developer Pro or Max, else null. */
    function includedPlusOf(usernameLc) {
        const rec = getSub(usernameLc, 'devplus');
        if (!isEntitled(rec))
            return null;
        return exports.DEV_PLANS[rec.devPlan || 'plus'].includedPlus;
    }
    /** The account's Plus size from either source, the larger winning. */
    function effectivePlusPlan(usernameLc) {
        const rec = getSub(usernameLc, 'plus');
        const own = isEntitled(rec) ? (rec.plan || '1tb') : null;
        const inc = includedPlusOf(usernameLc);
        if (!own)
            return inc;
        if (!inc)
            return own;
        return exports.PLUS_PLANS[own].storageGB >= exports.PLUS_PLANS[inc].storageGB ? own : inc;
    }
    /** Processed webhook ids — idempotency + replay ledger (bounded). */
    const seenEvents = new Map(deps.readJsonOrBackup(EVENTS_FILE, []));
    const saveEvents = () => deps.writeJsonAtomic(EVENTS_FILE, Array.from(seenEvents.entries()));
    function eventSeen(id) {
        if (!id)
            return false;
        if (seenEvents.has(id))
            return true;
        seenEvents.set(id, Date.now());
        if (seenEvents.size > 4000) {
            // drop oldest half
            const sorted = Array.from(seenEvents.entries()).sort((a, b) => a[1] - b[1]);
            for (let i = 0; i < sorted.length / 2; i++)
                seenEvents.delete(sorted[i][0]);
        }
        saveEvents();
        return false;
    }
    const promos = deps.readJsonOrBackup(PROMO_FILE, []);
    const savePromos = () => deps.writeJsonAtomic(PROMO_FILE, promos);
    const log = (...a) => console.log('[billing]', ...a);
    // ─── Entitlement core ──────────────────────────────────────────────────────
    function isEntitled(rec) {
        if (!rec)
            return false;
        if (rec.state !== 'active' && rec.state !== 'trialing' && rec.state !== 'grace')
            return false;
        return rec.currentPeriodEnd > Date.now();
    }
    /** One tier's public state. */
    function tierPayload(usernameLc, tier) {
        const rec = getSub(usernameLc, tier);
        const active = isEntitled(rec);
        return {
            active,
            state: rec ? (active ? rec.state : 'expired') : 'none',
            provider: rec?.provider ?? null,
            until: rec?.currentPeriodEnd ?? 0,
            willRenew: active ? rec.willRenew : false,
            platform: rec?.platform ?? null,
        };
    }
    /**
     * Public shape — safe for clients; also embedded into /me.
     *
     * The top-level fields still describe PLUS and mean exactly what they always
     * did. Every shipped client reads `plus`, and four of them are already in
     * users' hands, so Dev+ arrives as an additional `tiers` block rather than by
     * redefining a field those builds depend on.
     */
    function statusPayload(usernameLc) {
        const rec = getSub(usernameLc, 'plus');
        const active = isEntitled(rec);
        const devTier = { ...tierPayload(usernameLc, 'devplus'), devPlan: devPlanOf(usernameLc) };
        // Plus that comes with Developer Pro/Max, when there's no own Plus. It is
        // reported as provider "included" so clients say where it comes from and
        // don't offer to manage it in a store that never sold it.
        const inc = active ? null : includedPlusOf(usernameLc);
        if (inc) {
            const dev = getSub(usernameLc, 'devplus');
            return {
                plus: true, tier: 'plus', plan: inc, interval: 'month',
                state: dev.state, provider: 'included', until: dev.currentPeriodEnd, willRenew: dev.willRenew,
                platform: dev.platform ?? null,
                includedWith: exports.DEV_PLANS[dev.devPlan || 'plus'].label,
                tiers: { plus: tierPayload(usernameLc, 'plus'), devplus: devTier },
            };
        }
        return {
            plus: active,
            tier: active ? rec.tier : null,
            plan: active ? (rec.plan || '1tb') : null,
            interval: active ? (rec.interval || 'month') : null,
            state: rec ? (isEntitled(rec) ? rec.state : 'expired') : 'none',
            provider: rec?.provider ?? null,
            until: rec?.currentPeriodEnd ?? 0,
            willRenew: active ? rec.willRenew : false,
            platform: rec?.platform ?? null,
            tiers: {
                plus: tierPayload(usernameLc, 'plus'),
                devplus: devTier,
            },
        };
    }
    /** Merge + persist a state change; notify every signed-in device the moment
     *  entitlement flips or renews (account-wide sync). */
    function applyState(usernameLc, tier, patch, source) {
        const prev = getSub(usernameLc, tier);
        const wasActive = isEntitled(prev);
        const now = Date.now();
        const rec = {
            username: usernameLc,
            willRenew: false,
            platform: prev?.platform,
            startedAt: prev?.startedAt || now,
            ...prev,
            ...patch,
            // After the spread, so a stale `tier` on an old record can never win.
            tier,
            updatedAt: now,
            lastVerifiedAt: now,
        };
        subs.set(subKey(usernameLc, tier), rec);
        saveSubs();
        const nowActive = isEntitled(rec);
        log(source, usernameLc, tier, '→', rec.state, 'until', new Date(rec.currentPeriodEnd).toISOString(), 'renew', rec.willRenew);
        // Dev+ lives on the account, not just in this file: the console, the quota
        // tier and the VS Code extension all read `user.developer`, so entitlement
        // has to reach it. Written on every verified change, not only on flips, so
        // a manually-set flag cannot drift away from what was actually paid for.
        if (tier === 'devplus' && deps.setDeveloper) {
            try {
                deps.setDeveloper(usernameLc, nowActive);
            }
            catch (e) {
                log('setDeveloper failed for', usernameLc, e);
            }
        }
        // Push fresh status to all of the user's devices. Sent on every verified
        // change (not just flips) so clients always hold the latest renewal date.
        deps.emitToUser(usernameLc, 'plus:status', statusPayload(usernameLc));
        if (wasActive && !nowActive)
            log('entitlement REMOVED for', usernameLc, tier, '(data & cloud files retained)');
    }
    /** Guard against double-billing: block starting a NEW paid subscription when
     *  a different paid provider is still entitled. Promo time is replaceable. */
    function assertNoOtherPaidSub(usernameLc, tier, provider) {
        // Scoped to the tier being bought. Holding Plus must not block buying
        // Dev+ — they are separate products bought for separate reasons — but
        // holding Plus on Apple must still block buying Plus again on Paddle.
        const rec = getSub(usernameLc, tier);
        if (rec && isEntitled(rec) && rec.provider !== provider && rec.provider !== 'promo') {
            throw new BillingError(409, 'already_subscribed', `Active ${rec.provider} subscription exists — manage it there first.`);
        }
    }
    const findByPaddleCustomer = (id) => Array.from(subs.values()).find(r => r.paddleCustomerId === id);
    const findByPaddleSub = (id) => Array.from(subs.values()).find(r => r.paddleSubscriptionId === id);
    const findByGoogleToken = (token) => Array.from(subs.values()).find(r => r.googlePurchaseToken === token);
    const findByAppleOrigTxn = (id) => Array.from(subs.values()).find(r => r.appleOriginalTransactionId === id);
    // ═══ Paddle Billing ════════════════════════════════════════════════════════
    const paddleReady = () => !!(PADDLE_API_KEY && PADDLE_PRICE_PLUS);
    async function paddleReq(method, p, body) {
        const res = await fetch(PADDLE_API_BASE + p, {
            method,
            headers: {
                authorization: `Bearer ${PADDLE_API_KEY}`,
                'content-type': 'application/json',
                // Pin the API version so a Paddle-side default bump can't silently
                // change response shapes under a running deploy.
                'paddle-version': '1',
            },
            body: body === undefined ? undefined : JSON.stringify(body),
        });
        const j = await res.json().catch(() => ({}));
        if (!res.ok) {
            // Paddle errors: { error: { type, code, detail, documentation_url } }
            const code = String(j?.error?.code || '');
            const detail = j?.error?.detail || code || `Paddle ${res.status}`;
            // Always log the provider's own words + request id. Without this a
            // failure surfaces to the client as a bare 502 and can only be
            // diagnosed by replaying the call by hand against Paddle.
            log('paddle', method, p, '→', res.status, code, '|', detail, '| request_id', j?.meta?.request_id || '-');
            // Account not yet cleared to sell (onboarding/verification incomplete,
            // or no default payment link configured). This is "billing isn't open
            // yet", not a fault — reuse the unavailable path so every client shows
            // its graceful "coming soon" copy instead of a raw error code.
            if (code === 'transaction_checkout_not_enabled' ||
                code === 'transaction_default_checkout_url_not_set' ||
                code === 'account_not_active') {
                throw new BillingError(503, 'billing_unavailable', detail);
            }
            const err = new BillingError(res.status === 429 ? 429 : 502, 'paddle_error', detail);
            // Paddle's own machine code, for callers that branch on it: its prose
            // (`detail`) changes wording without notice.
            err.paddleCode = code;
            throw err;
        }
        return j?.data ?? j;
    }
    /** Find-or-create the Paddle customer for an Alline account, persisting the
     *  id immediately so an abandoned checkout still reuses the same customer
     *  (Paddle rejects a second customer with an email it already knows). */
    async function paddleCustomerFor(usernameLc) {
        // Any tier's record will do: one Alline account is one Paddle customer,
        // and creating a second with the same email is rejected by Paddle anyway.
        const known = subsOf(usernameLc).find(r => r.paddleCustomerId);
        if (known?.paddleCustomerId)
            return known.paddleCustomerId;
        const u = deps.getUser(usernameLc);
        const tagAlias = `${accountTag(usernameLc).slice(0, 24)}@users.allinechat.com`;
        const own = String(u?.email || '').trim().toLowerCase();
        // Paddle allows one customer per email, and one person can hold several
        // Alline accounts under the same address. Alline emails are not verified,
        // so a customer that belongs to ANOTHER account is never adopted: doing so
        // would let anyone who types your email into their profile open your
        // billing portal. Instead this account gets its own customer on a
        // plus-address of the same inbox (name+alline-user@domain), and only if
        // that is taken too, our per-account alias. Accounts with no email start
        // at the alias.
        const candidates = [];
        if (own.includes('@')) {
            candidates.push(own);
            const at = own.lastIndexOf('@');
            const local = own.slice(0, at).split('+')[0];
            const tag = 'alline-' + usernameLc.replace(/[^a-z0-9._-]/g, '');
            if (local && (local + '+' + tag).length <= 64)
                candidates.push(`${local}+${tag}${own.slice(at)}`);
        }
        candidates.push(tagAlias);
        let customerId = '';
        let lastErr = null;
        for (const email of candidates) {
            try {
                const cust = await paddleReq('POST', '/customers', {
                    email,
                    name: u?.displayName || u?.name || usernameLc,
                    custom_data: { username: usernameLc },
                });
                customerId = cust.id;
            }
            catch (e) {
                // 409 customer_already_exists. Paddle names the holder in the detail;
                // adopt it only if it is this account's own customer.
                const msg = e?.message || '';
                if (e?.paddleCode !== 'customer_already_exists')
                    throw e;
                lastErr = e;
                const holder = (msg.match(/ctm_[a-z0-9]+/i) || [])[0];
                if (holder) {
                    const c = await paddleReq('GET', `/customers/${holder}`);
                    if (String(c?.custom_data?.username || '').toLowerCase() === usernameLc)
                        customerId = String(c.id);
                }
            }
            if (customerId) {
                if (email !== candidates[0])
                    log('paddle customer for', usernameLc, 'uses an alternate address (primary held by another account)');
                break;
            }
        }
        if (!customerId) {
            throw lastErr instanceof BillingError
                ? new BillingError(409, 'billing_email_in_use', 'This email is already used for billing by another account')
                : lastErr || new BillingError(502, 'paddle_error', 'Could not create a Paddle customer');
        }
        // Stamp the customer id onto every tier record this account already has,
        // so whichever one is looked at next already knows it.
        for (const t of exports.TIERS) {
            const prev = getSub(usernameLc, t);
            if (!prev)
                continue;
            subs.set(subKey(usernameLc, t), { ...prev, paddleCustomerId: customerId });
        }
        // And make sure at least one record exists to hold it.
        if (!subsOf(usernameLc).length) {
            subs.set(subKey(usernameLc, 'plus'), {
                username: usernameLc, tier: 'plus', provider: 'paddle', state: 'expired',
                currentPeriodEnd: 0, willRenew: false,
                startedAt: Date.now(), updatedAt: Date.now(), lastVerifiedAt: 0,
                paddleCustomerId: customerId,
            });
        }
        saveSubs();
        return customerId;
    }
    function baseUrl(req) {
        if (PUBLIC_BASE_URL)
            return PUBLIC_BASE_URL.replace(/\/$/, '');
        const host = req.headers['x-forwarded-host'] || req.headers.host || '';
        return `https://${host}`;
    }
    /** Create a Paddle transaction and hand back its hosted-checkout URL.
     *  Trials, proration and tax all come from the Price/Paddle settings. */
    async function createCheckout(usernameLc, tier, platform, req, plan = '1tb', interval = 'month', devPlan = 'plus') {
        if (!paddleReady())
            throw new BillingError(503, 'billing_unavailable', 'Paddle is not configured');
        const priceId = tier === 'plus' ? priceOfPlan(plan, interval) : priceOfDevPlan(devPlan);
        if (!priceId) {
            throw new BillingError(503, 'billing_unavailable', `No Paddle price configured for ${tier} ${plan} ${interval}`);
        }
        assertNoOtherPaidSub(usernameLc, tier, 'paddle');
        // A second Paddle subscription to the same tier would bill twice. Changing
        // plan goes through cancelling the current one first.
        const held = getSub(usernameLc, tier);
        if (held && isEntitled(held) && held.provider === 'paddle') {
            throw new BillingError(409, 'already_subscribed', 'This account already has this subscription');
        }
        const customerId = await paddleCustomerFor(usernameLc);
        // Where the buyer lands after paying. Passed to Paddle as checkout
        // metadata, NOT as the payment link — see the transaction below.
        const base = baseUrl(req);
        const success = platform === 'web'
            ? `${base}/?plus=success`
            : `${base}/plus/return?state=success`;
        const txn = await paddleReq('POST', '/transactions', {
            items: [{ price_id: priceId, quantity: 1 }],
            customer_id: customerId,
            collection_mode: 'automatic',
            // Echoed back on every transaction/subscription webhook — this is what
            // ties a Paddle object to an Alline account without a lookup.
            // `success` is deliberately NOT sent as `checkout.url`.
            //
            // In Paddle Billing `checkout.url` is the PAYMENT link — the page where
            // the customer pays — and overriding it with the post-payment success
            // page sent buyers to "thank you" instead of to a card form. It also
            // never worked around the real requirement: Paddle rejects the
            // transaction with transaction_default_checkout_url_not_set whether or
            // not an override is supplied, so the account-level default payment link
            // has to exist regardless. Omitting the override lets that default do
            // its job, and the return URL is configured alongside it in the
            // dashboard.
            // The tier rides on the transaction so the webhook knows which
            // subscription it is looking at without re-reading the price.
            custom_data: { username: usernameLc, tier, platform, returnUrl: success, ...(tier === 'plus' ? { plan, interval } : { devPlan }) },
        });
        const url = txn?.checkout?.url;
        if (!url)
            throw new BillingError(502, 'paddle_error', 'Paddle returned no checkout URL');
        // The checkout page shows the price of the plan being bought.
        return {
            url: tier === 'plus'
                ? url + (url.includes('?') ? '&' : '?') + 'plan=' + plan + (interval === 'year' ? '&interval=year' : '')
                : url + (url.includes('?') ? '&' : '?') + 'devplan=' + devPlan,
        };
    }
    /** Fold a Paddle subscription object into our unified state. */
    function applyPaddleSub(sub, source) {
        const usernameLc = String(sub?.custom_data?.username || '').toLowerCase() ||
            findByPaddleSub(String(sub?.id || ''))?.username ||
            findByPaddleCustomer(String(sub?.customer_id || ''))?.username || '';
        if (!usernameLc) {
            log('paddle sub without username mapping', sub?.id);
            return;
        }
        // Tier first, because the previous row can only be found once we know
        // which of the two we are looking at. Most reliable source first: what we
        // stamped on the transaction, then the price actually being billed, then
        // whichever record already carries this Paddle subscription id.
        const tierFromData = sub?.custom_data?.tier === 'devplus' || sub?.custom_data?.tier === 'plus'
            ? sub.custom_data.tier : null;
        const subTier = tierFromData ||
            tierOfPrice(String(sub?.items?.[0]?.price?.id || '')) ||
            findByPaddleSub(String(sub?.id || ''))?.tier ||
            'plus';
        // current_billing_period is null while a subscription is paused/canceled;
        // fall back to the last known horizon so we never zero out early.
        const prev = getSub(usernameLc, subTier);
        const periodEnd = paddleTime(sub?.current_billing_period?.ends_at) || prev?.currentPeriodEnd || 0;
        let state;
        let end = periodEnd;
        switch (sub.status) {
            case 'active':
                state = 'active';
                break;
            case 'trialing':
                state = 'trialing';
                break;
            // Paddle keeps retrying (dunning) while past_due — hold access open for
            // the configured grace window rather than cutting off mid-retry.
            case 'past_due':
                state = 'grace';
                end = periodEnd + PLUS_GRACE_DAYS * 86400_000;
                break;
            case 'paused':
                state = 'on_hold';
                break;
            case 'canceled':
                state = 'expired';
                end = paddleTime(sub?.canceled_at) || periodEnd;
                break;
            default: return; // unknown/transitional status — ignore
        }
        // A scheduled cancel/pause means "paid through period end, then stops".
        const scheduled = sub?.scheduled_change?.action;
        const willRenew = state !== 'expired' && state !== 'on_hold' &&
            scheduled !== 'cancel' && scheduled !== 'pause';
        // Which size, most reliable first: the price actually billed (it follows a
        // plan change made in Paddle), then what we stamped on the transaction.
        const plan = subTier !== 'plus' ? undefined :
            (planOfPrice(String(sub?.items?.[0]?.price?.id || '')) ||
                ((0, exports.isPlusPlan)(sub?.custom_data?.plan) ? sub.custom_data.plan : null) ||
                prev?.plan || '1tb');
        // Monthly or yearly, the same way: the billed price, then Paddle's own
        // billing cycle, then what we stamped, then what we had.
        const cycle = sub?.billing_cycle?.interval;
        const interval = subTier !== 'plus' ? undefined :
            (intervalOfPrice(String(sub?.items?.[0]?.price?.id || '')) ||
                ((0, exports.isPlusInterval)(cycle) ? cycle : null) ||
                ((0, exports.isPlusInterval)(sub?.custom_data?.interval) ? sub.custom_data.interval : null) ||
                prev?.interval || 'month');
        // Developer level, the same way: billed price, then what we stamped.
        const devPlan = subTier !== 'devplus' ? undefined :
            (devPlanOfPrice(String(sub?.items?.[0]?.price?.id || '')) ||
                ((0, exports.isDevPlan)(sub?.custom_data?.devPlan) ? sub.custom_data.devPlan : null) ||
                prev?.devPlan || 'plus');
        applyState(usernameLc, subTier, {
            provider: 'paddle', state, currentPeriodEnd: end, willRenew,
            ...(plan ? { plan } : {}),
            ...(interval ? { interval } : {}),
            ...(devPlan ? { devPlan } : {}),
            paddleCustomerId: String(sub.customer_id || prev?.paddleCustomerId || ''),
            paddleSubscriptionId: String(sub.id || prev?.paddleSubscriptionId || ''),
            ...(sub?.custom_data?.platform ? { platform: String(sub.custom_data.platform) } : {}),
        }, source);
    }
    /** `Paddle-Signature: ts=…;h1=…` — HMAC-SHA256 over `${ts}:${rawBody}`.
     *  Note the separators differ from Stripe's: `;` between parts, `:` in the
     *  signed payload. */
    function verifyPaddleSignature(raw, header) {
        if (!PADDLE_WEBHOOK_SECRET || !header)
            return null;
        let ts = '';
        const h1s = [];
        for (const part of header.split(';')) {
            const idx = part.indexOf('=');
            if (idx < 0)
                continue;
            const k = part.slice(0, idx).trim();
            const v = part.slice(idx + 1).trim();
            if (k === 'ts')
                ts = v;
            else if (k === 'h1')
                h1s.push(v);
        }
        if (!ts || !h1s.length)
            return null;
        if (Math.abs(Date.now() / 1000 - Number(ts)) > 300)
            return null; // replay window
        const expected = crypto_1.default.createHmac('sha256', PADDLE_WEBHOOK_SECRET)
            .update(`${ts}:${raw.toString('utf8')}`).digest('hex');
        if (!h1s.some(v => timingEq(v, expected)))
            return null;
        try {
            return JSON.parse(raw.toString('utf8'));
        }
        catch {
            return null;
        }
    }
    async function handlePaddleEvent(event) {
        if (eventSeen(`paddle:${event.event_id}`))
            return;
        const obj = event?.data || {};
        switch (event.event_type) {
            case 'subscription.created':
            case 'subscription.activated':
            case 'subscription.updated':
            case 'subscription.trialing':
            case 'subscription.past_due':
            case 'subscription.paused':
            case 'subscription.resumed':
            case 'subscription.canceled':
                applyPaddleSub(obj, `paddle:${event.event_type}`);
                break;
            case 'transaction.completed':
            case 'transaction.payment_failed': {
                // Poke pattern: re-fetch the authoritative subscription rather than
                // inferring entitlement from a transaction.
                const subId = obj?.subscription_id;
                if (subId && paddleReady()) {
                    applyPaddleSub(await paddleReq('GET', `/subscriptions/${subId}`), `paddle:${event.event_type}`);
                }
                break;
            }
            case 'adjustment.created': {
                // Refund / chargeback → revoke immediately. Paddle handles the money
                // side; we only remove entitlement (data & cloud files are retained).
                const action = String(obj?.action || '');
                if (action !== 'refund' && action !== 'chargeback')
                    break;
                const rec = obj?.subscription_id ? findByPaddleSub(String(obj.subscription_id))
                    : findByPaddleCustomer(String(obj?.customer_id || ''));
                if (!rec)
                    break;
                if (rec.paddleSubscriptionId && paddleReady()) {
                    paddleReq('POST', `/subscriptions/${rec.paddleSubscriptionId}/cancel`, { effective_from: 'immediately' })
                        .catch(e => log('refund cancel failed', e?.message));
                }
                applyState(rec.username, rec.tier, {
                    provider: 'paddle', state: 'expired', currentPeriodEnd: Date.now() - 1, willRenew: false,
                }, `paddle:${action}`);
                break;
            }
            default: break; // unhandled event types are fine
        }
    }
    // ═══ Google Play ═══════════════════════════════════════════════════════════
    let googleSa;
    function googleServiceAccount() {
        if (googleSa !== undefined)
            return googleSa;
        try {
            googleSa = GOOGLE_PLAY_SA_JSON
                ? JSON.parse(fs_1.default.readFileSync(GOOGLE_PLAY_SA_JSON, 'utf8'))
                : null;
        }
        catch (e) {
            log('google SA load failed:', e.message);
            googleSa = null;
        }
        return googleSa;
    }
    const googleReady = () => !!googleServiceAccount();
    let googleTok = null;
    async function googleAccessToken() {
        const sa = googleServiceAccount();
        if (!sa)
            throw new BillingError(503, 'billing_unavailable', 'Google Play verification is not configured');
        if (googleTok && googleTok.exp > Date.now() + 60_000)
            return googleTok.token;
        const iat = Math.floor(Date.now() / 1000);
        const header = b64url(JSON.stringify({ alg: 'RS256', typ: 'JWT' }));
        const claims = b64url(JSON.stringify({
            iss: sa.client_email,
            scope: 'https://www.googleapis.com/auth/androidpublisher',
            aud: sa.token_uri || 'https://oauth2.googleapis.com/token',
            iat, exp: iat + 3600,
        }));
        const signer = crypto_1.default.createSign('RSA-SHA256');
        signer.update(`${header}.${claims}`);
        const assertion = `${header}.${claims}.${b64url(signer.sign(sa.private_key))}`;
        const res = await fetch(sa.token_uri || 'https://oauth2.googleapis.com/token', {
            method: 'POST',
            headers: { 'content-type': 'application/x-www-form-urlencoded' },
            body: `grant_type=${encodeURIComponent('urn:ietf:params:oauth:grant-type:jwt-bearer')}&assertion=${encodeURIComponent(assertion)}`,
        });
        const j = await res.json().catch(() => ({}));
        if (!res.ok || !j.access_token)
            throw new BillingError(502, 'google_auth_failed', j?.error_description || 'token exchange failed');
        googleTok = { token: j.access_token, exp: Date.now() + (Number(j.expires_in || 3600) - 60) * 1000 };
        return googleTok.token;
    }
    /** Authoritative lookup — Play Developer API subscriptionsv2. */
    async function googleFetchSubscription(purchaseToken) {
        const tok = await googleAccessToken();
        const url = `https://androidpublisher.googleapis.com/androidpublisher/v3/applications/${encodeURIComponent(GOOGLE_PLAY_PACKAGE)}/purchases/subscriptionsv2/tokens/${encodeURIComponent(purchaseToken)}`;
        const res = await fetch(url, { headers: { authorization: `Bearer ${tok}` } });
        const j = await res.json().catch(() => ({}));
        if (res.status === 404 || res.status === 410)
            throw new BillingError(400, 'invalid_receipt', 'Unknown purchase token');
        if (!res.ok)
            throw new BillingError(502, 'google_error', j?.error?.message || `Play API ${res.status}`);
        return j;
    }
    /** Acknowledge server-side so entitlement delivery is never lost to a client
     *  crash (unacknowledged purchases auto-refund after 3 days). Idempotent. */
    async function googleAcknowledge(productId, purchaseToken) {
        try {
            const tok = await googleAccessToken();
            const url = `https://androidpublisher.googleapis.com/androidpublisher/v3/applications/${encodeURIComponent(GOOGLE_PLAY_PACKAGE)}/purchases/subscriptions/${encodeURIComponent(productId)}/tokens/${encodeURIComponent(purchaseToken)}:acknowledge`;
            await fetch(url, {
                method: 'POST',
                headers: { authorization: `Bearer ${tok}`, 'content-type': 'application/json' },
                body: '{}',
            });
        }
        catch (e) {
            log('google acknowledge failed (non-fatal):', e.message);
        }
    }
    async function verifyGooglePurchase(usernameLc, purchaseToken, productId, source) {
        if (!purchaseToken || purchaseToken.length > 4096)
            throw new BillingError(400, 'invalid_receipt');
        const info = await googleFetchSubscription(purchaseToken);
        // Fraud/account checks — token bound to exactly one Alline account.
        const bound = findByGoogleToken(purchaseToken);
        if (bound && bound.username !== usernameLc) {
            throw new BillingError(409, 'wrong_account', 'This purchase belongs to a different Alline account');
        }
        const obf = info?.externalAccountIdentifiers?.obfuscatedExternalAccountId;
        if (obf && obf !== accountTag(usernameLc)) {
            throw new BillingError(409, 'wrong_account', 'Purchase was made while signed into a different Alline account');
        }
        // Google Play sells Plus and only Plus — GOOGLE_PLAY_PLUS_PRODUCT is the
        // one product id — so there is no tier to derive here.
        assertNoOtherPaidSub(usernameLc, 'plus', 'google');
        const items = info?.lineItems || [];
        const line = items.find(li => li.productId === (productId || GOOGLE_PLAY_PLUS_PRODUCT)) || items[0];
        if (!line)
            throw new BillingError(400, 'invalid_receipt', 'No subscription line items');
        const expiry = Date.parse(line.expiryTime || '') || 0;
        const willRenew = !!line?.autoRenewingPlan?.autoRenewEnabled;
        let state;
        switch (info.subscriptionState) {
            case 'SUBSCRIPTION_STATE_ACTIVE':
                state = 'active';
                break;
            case 'SUBSCRIPTION_STATE_CANCELED':
                state = 'active';
                break; // paid through expiry, renew off
            case 'SUBSCRIPTION_STATE_IN_GRACE_PERIOD':
                state = 'grace';
                break;
            case 'SUBSCRIPTION_STATE_ON_HOLD':
            case 'SUBSCRIPTION_STATE_PAUSED':
                state = 'on_hold';
                break;
            case 'SUBSCRIPTION_STATE_EXPIRED':
                state = 'expired';
                break;
            case 'SUBSCRIPTION_STATE_PENDING': throw new BillingError(409, 'purchase_pending', 'Payment is still pending — Plus unlocks when it completes');
            default: state = expiry > Date.now() ? 'active' : 'expired';
        }
        // Upgrade/resubscribe chains hand us a new token that supersedes the old.
        if (info.linkedPurchaseToken) {
            const old = findByGoogleToken(info.linkedPurchaseToken);
            if (old && old.username === usernameLc)
                log('superseding linked token for', usernameLc);
        }
        applyState(usernameLc, 'plus', {
            provider: 'google', state,
            currentPeriodEnd: state === 'grace' ? Math.max(expiry, Date.now() + PLUS_GRACE_DAYS * 86400_000) : expiry,
            willRenew: state !== 'expired' && willRenew,
            googlePurchaseToken: purchaseToken,
            googleOrderId: info.latestOrderId || line?.latestSuccessfulOrderId,
            platform: 'android',
        }, source);
        if (info.acknowledgementState === 'ACKNOWLEDGEMENT_STATE_PENDING') {
            await googleAcknowledge(line.productId || GOOGLE_PLAY_PLUS_PRODUCT, purchaseToken);
        }
        return statusPayload(usernameLc);
    }
    /** Real-time developer notification (Pub/Sub push). The pushed body is only
     *  a poke — truth is re-fetched from the Play API. */
    async function handleGoogleRtdn(body) {
        const msgId = body?.message?.messageId || '';
        if (msgId && eventSeen(`google:${msgId}`))
            return;
        let note = {};
        try {
            note = JSON.parse(Buffer.from(body?.message?.data || '', 'base64').toString('utf8'));
        }
        catch {
            return;
        }
        const token = note?.subscriptionNotification?.purchaseToken;
        if (!token)
            return; // test or voided-purchase notification — nothing to sync
        const rec = findByGoogleToken(token);
        if (!rec) {
            log('rtdn for unknown token (purchase not verified yet) — ignoring');
            return;
        }
        await verifyGooglePurchase(rec.username, token, note?.subscriptionNotification?.subscriptionId || '', 'google:rtdn').catch(e => {
            // invalid_receipt after refund/void → revoke
            if (e.code === 'invalid_receipt') {
                applyState(rec.username, rec.tier, { provider: 'google', state: 'expired', currentPeriodEnd: Date.now() - 1, willRenew: false }, 'google:rtdn-voided');
            }
            else
                log('rtdn refresh failed:', e.message);
        });
    }
    // ═══ Apple ═════════════════════════════════════════════════════════════════
    let appleRoot;
    /** Pinned Apple Root CA-G3. Loaded from disk; fetched once from Apple over
     *  HTTPS if absent (override with APPLE_ROOT_CA_PATH for air-gapped). */
    async function appleRootCert() {
        if (appleRoot !== undefined)
            return appleRoot;
        try {
            if (!fs_1.default.existsSync(APPLE_ROOT_FILE)) {
                const res = await fetch(APPLE_ROOT_CA_URL);
                if (!res.ok)
                    throw new Error(`fetch ${res.status}`);
                fs_1.default.writeFileSync(APPLE_ROOT_FILE, Buffer.from(await res.arrayBuffer()));
                log('Apple Root CA-G3 downloaded and pinned at', APPLE_ROOT_FILE);
            }
            appleRoot = new crypto_1.default.X509Certificate(fs_1.default.readFileSync(APPLE_ROOT_FILE));
        }
        catch (e) {
            log('Apple root CA unavailable:', e.message);
            appleRoot = undefined; // retry next call
            return null;
        }
        return appleRoot;
    }
    const appleReady = () => !!APPLE_BUNDLE_ID;
    /** Verify a StoreKit 2 JWS (ES256, x5c chain → pinned Apple root) and return
     *  its payload. Used for client transactions AND server notifications. */
    async function verifyAppleJWS(jws) {
        const parts = (jws || '').split('.');
        if (parts.length !== 3)
            throw new BillingError(400, 'invalid_receipt', 'Malformed JWS');
        let header;
        try {
            header = JSON.parse(fromB64url(parts[0]).toString('utf8'));
        }
        catch {
            throw new BillingError(400, 'invalid_receipt');
        }
        const x5c = header?.x5c || [];
        if (header?.alg !== 'ES256' || x5c.length < 2)
            throw new BillingError(400, 'invalid_receipt', 'Unexpected JWS header');
        const root = await appleRootCert();
        if (!root)
            throw new BillingError(503, 'billing_unavailable', 'Apple root certificate unavailable');
        // Build + verify the chain: leaf ← intermediates ← pinned Apple root.
        const chain = x5c.map(c => new crypto_1.default.X509Certificate(Buffer.from(c, 'base64')));
        const now = Date.now();
        for (const cert of chain) {
            if (now < Date.parse(cert.validFrom) || now > Date.parse(cert.validTo)) {
                throw new BillingError(400, 'invalid_receipt', 'Certificate expired');
            }
        }
        for (let i = 0; i < chain.length - 1; i++) {
            if (!chain[i].verify(chain[i + 1].publicKey))
                throw new BillingError(400, 'invalid_receipt', 'Broken certificate chain');
        }
        const last = chain[chain.length - 1];
        const chainedToRoot = last.fingerprint256 === root.fingerprint256 || (last.verify(root.publicKey) && last.issuer === root.subject);
        if (!chainedToRoot)
            throw new BillingError(400, 'invalid_receipt', 'Chain does not terminate at Apple root');
        // ES256 signature over `${header}.${payload}` with the leaf key.
        const ok = crypto_1.default.verify('sha256', Buffer.from(`${parts[0]}.${parts[1]}`), { key: chain[0].publicKey, dsaEncoding: 'ieee-p1363' }, fromB64url(parts[2]));
        if (!ok)
            throw new BillingError(400, 'invalid_receipt', 'Bad JWS signature');
        try {
            return JSON.parse(fromB64url(parts[1]).toString('utf8'));
        }
        catch {
            throw new BillingError(400, 'invalid_receipt');
        }
    }
    async function verifyAppleTransaction(usernameLc, signedTransaction, source) {
        const txn = await verifyAppleJWS(signedTransaction);
        if (APPLE_BUNDLE_ID && txn.bundleId !== APPLE_BUNDLE_ID)
            throw new BillingError(400, 'invalid_receipt', 'Wrong bundle id');
        if (txn.productId !== APPLE_PLUS_PRODUCT)
            throw new BillingError(400, 'invalid_receipt', 'Unknown product');
        if (txn.revocationDate)
            throw new BillingError(400, 'invalid_receipt', 'Transaction was revoked');
        const origId = String(txn.originalTransactionId || '');
        const bound = findByAppleOrigTxn(origId);
        if (bound && bound.username !== usernameLc) {
            throw new BillingError(409, 'wrong_account', 'This subscription belongs to a different Alline account');
        }
        if (txn.appAccountToken && txn.appAccountToken.toLowerCase() !== accountUuid(usernameLc)) {
            throw new BillingError(409, 'wrong_account', 'Purchase was made while signed into a different Alline account');
        }
        // Same as Google: APPLE_PLUS_PRODUCT is the only product, so Plus.
        assertNoOtherPaidSub(usernameLc, 'plus', 'apple');
        const expires = Number(txn.expiresDate || 0);
        if (!expires)
            throw new BillingError(400, 'invalid_receipt', 'Not a subscription transaction');
        const isTrial = txn.offerType === 1;
        applyState(usernameLc, 'plus', {
            provider: 'apple',
            state: expires > Date.now() ? (isTrial ? 'trialing' : 'active') : 'expired',
            currentPeriodEnd: expires,
            // Renewal intent arrives via server notifications; assume on for a fresh
            // verified purchase until Apple tells us otherwise.
            willRenew: expires > Date.now(),
            appleOriginalTransactionId: origId,
            appleLastTransactionId: String(txn.transactionId || ''),
            appleEnvironment: txn.environment,
            platform: 'ios',
        }, source);
        return statusPayload(usernameLc);
    }
    /** App Store Server Notifications V2 — {signedPayload: JWS}. */
    async function handleAppleNotification(body) {
        const payload = await verifyAppleJWS(String(body?.signedPayload || ''));
        if (eventSeen(`apple:${payload.notificationUUID || ''}`))
            return;
        const data = payload?.data || {};
        if (APPLE_BUNDLE_ID && data.bundleId && data.bundleId !== APPLE_BUNDLE_ID)
            return;
        const txn = data.signedTransactionInfo ? await verifyAppleJWS(data.signedTransactionInfo) : null;
        const renewal = data.signedRenewalInfo ? await verifyAppleJWS(data.signedRenewalInfo) : null;
        const origId = String(txn?.originalTransactionId || renewal?.originalTransactionId || '');
        if (!origId)
            return;
        const rec = findByAppleOrigTxn(origId);
        if (!rec) {
            console.log('[billing] apple notification for unknown transaction — ignoring');
            return;
        }
        const user = rec.username;
        const type = payload.notificationType;
        const subtype = payload.subtype || '';
        const expires = Number(txn?.expiresDate || rec.currentPeriodEnd || 0);
        const willRenew = renewal ? renewal.autoRenewStatus === 1 : rec.willRenew;
        switch (type) {
            case 'SUBSCRIBED':
            case 'DID_RENEW':
            case 'OFFER_REDEEMED':
            case 'DID_CHANGE_RENEWAL_PREF':
                applyState(user, 'plus', {
                    provider: 'apple', state: expires > Date.now() ? 'active' : 'expired',
                    currentPeriodEnd: expires, willRenew,
                    appleLastTransactionId: String(txn?.transactionId || rec.appleLastTransactionId || ''),
                }, `apple:${type}`);
                break;
            case 'DID_CHANGE_RENEWAL_STATUS':
                applyState(user, 'plus', { provider: 'apple', state: rec.state, currentPeriodEnd: rec.currentPeriodEnd, willRenew }, `apple:${type}`);
                break;
            case 'DID_FAIL_TO_RENEW':
                if (subtype === 'GRACE_PERIOD') {
                    const graceUntil = Number(renewal?.gracePeriodExpiresDate || 0) || Date.now() + PLUS_GRACE_DAYS * 86400_000;
                    applyState(user, 'plus', { provider: 'apple', state: 'grace', currentPeriodEnd: graceUntil, willRenew }, 'apple:grace');
                }
                else {
                    applyState(user, 'plus', { provider: 'apple', state: 'on_hold', currentPeriodEnd: rec.currentPeriodEnd, willRenew }, 'apple:billing-retry');
                }
                break;
            case 'GRACE_PERIOD_EXPIRED':
                applyState(user, 'plus', { provider: 'apple', state: 'on_hold', currentPeriodEnd: Date.now() - 1, willRenew }, 'apple:grace-expired');
                break;
            case 'EXPIRED':
                applyState(user, 'plus', { provider: 'apple', state: 'expired', currentPeriodEnd: Math.min(expires, Date.now() - 1), willRenew: false }, 'apple:expired');
                break;
            case 'REFUND':
            case 'REVOKE':
                applyState(user, 'plus', { provider: 'apple', state: 'expired', currentPeriodEnd: Date.now() - 1, willRenew: false }, `apple:${type}`);
                break;
            default:
                log('apple notification ignored:', type, subtype);
        }
    }
    // ═══ Promo codes (backend-ready: gifting / marketing / support comps) ══════
    function redeemPromo(usernameLc, codeRaw) {
        const code = String(codeRaw || '').trim().toUpperCase();
        if (!code || code.length > 64)
            throw new BillingError(400, 'invalid_code');
        const promo = promos.find(p => p.code.toUpperCase() === code);
        if (!promo)
            throw new BillingError(404, 'invalid_code', 'Unknown promo code');
        if (promo.expiresAt && promo.expiresAt < Date.now())
            throw new BillingError(410, 'code_expired');
        if (promo.uses >= promo.maxUses)
            throw new BillingError(410, 'code_exhausted');
        if (promo.redeemedBy.includes(usernameLc))
            throw new BillingError(409, 'already_redeemed');
        if (promo.from) {
            // A gift is for someone else, and each account gets one: otherwise a
            // second account could keep re-gifting the same person Plus forever.
            if (promo.from === usernameLc)
                throw new BillingError(409, 'own_gift', 'You can\'t redeem your own gift');
            if (promos.some(p => p.from && p.redeemedBy.includes(usernameLc))) {
                throw new BillingError(409, 'gift_used', 'This account has already redeemed a gift');
            }
        }
        const rec = getSub(usernameLc, promo.tier);
        if (rec && isEntitled(rec) && rec.provider !== 'promo') {
            throw new BillingError(409, 'already_subscribed', 'You already have an active subscription');
        }
        promo.uses += 1;
        promo.redeemedBy.push(usernameLc);
        savePromos();
        const base = rec && isEntitled(rec) ? rec.currentPeriodEnd : Date.now();
        applyState(usernameLc, promo.tier, {
            provider: 'promo', state: 'active',
            currentPeriodEnd: base + promo.days * 86400_000,
            willRenew: false, promoCode: promo.code, plan: '1tb',
        }, 'promo:redeem');
        return statusPayload(usernameLc);
    }
    // ═══ Gift Alline Plus ═══════════════════════════════════════════════════
    // A paying subscriber gives friends a week each: three codes per 30 days.
    // Only a paid plan can gift; a gifted or promo week can't, so gifts can't
    // chain into free Plus.
    const GIFT_DAYS = 7;
    const GIFTS_PER_MONTH = 3;
    function giftsOf(usernameLc) {
        return promos.filter(p => p.from === usernameLc);
    }
    function giftAllowance(usernameLc) {
        const since = Date.now() - 30 * 86400_000;
        const recent = giftsOf(usernameLc).filter(p => p.createdAt >= since);
        const rec = getSub(usernameLc, 'plus');
        const dev = getSub(usernameLc, 'devplus');
        const viaDev = !!includedPlusOf(usernameLc) && dev.provider === 'paddle';
        const canGift = viaDev || (!!rec && isEntitled(rec) && rec.provider !== 'promo' && exports.PLUS_PLANS[rec.plan || '1tb'].gifts);
        return { canGift, remaining: canGift ? Math.max(0, GIFTS_PER_MONTH - recent.length) : 0 };
    }
    function createGift(usernameLc) {
        const a = giftAllowance(usernameLc);
        if (!a.canGift)
            throw new BillingError(402, 'paid_plus_required', 'Gifting needs a paid 512 GB or 1 TB Alline Plus plan');
        if (a.remaining <= 0)
            throw new BillingError(429, 'gift_limit', 'You can make 3 gifts every 30 days');
        let code = '';
        do {
            code = 'GIFT-' + crypto_1.default.randomBytes(5).toString('hex').toUpperCase();
        } while (promos.some(p => p.code === code));
        const promo = {
            code, tier: 'plus', days: GIFT_DAYS, maxUses: 1, uses: 0, redeemedBy: [],
            expiresAt: Date.now() + 30 * 86400_000, createdAt: Date.now(),
            note: 'gift', from: usernameLc,
        };
        promos.push(promo);
        savePromos();
        return listGifts(usernameLc);
    }
    function listGifts(usernameLc) {
        const a = giftAllowance(usernameLc);
        return {
            canGift: a.canGift,
            remaining: a.remaining,
            days: GIFT_DAYS,
            gifts: giftsOf(usernameLc).slice(-20).reverse().map(p => ({
                code: p.code,
                redeemed: p.uses > 0,
                expiresAt: p.expiresAt,
                createdAt: p.createdAt,
            })),
        };
    }
    // ─── Expiry sweep — belt & braces under webhooks ───────────────────────────
    async function sweep() {
        const now = Date.now();
        for (const rec of Array.from(subs.values())) {
            if (rec.state === 'expired')
                continue;
            if (rec.currentPeriodEnd > now)
                continue;
            try {
                // Lazily re-verify before expiring — a missed webhook must not strand
                // a paying user, and an uncollected failure must not strand access.
                if (rec.provider === 'paddle' && rec.paddleSubscriptionId && paddleReady()) {
                    applyPaddleSub(await paddleReq('GET', `/subscriptions/${rec.paddleSubscriptionId}`), 'sweep:paddle');
                    continue;
                }
                if (rec.provider === 'google' && rec.googlePurchaseToken && googleReady()) {
                    await verifyGooglePurchase(rec.username, rec.googlePurchaseToken, '', 'sweep:google');
                    continue;
                }
            }
            catch (e) {
                log('sweep re-verify failed for', rec.username, e.message);
            }
            applyState(rec.username, rec.tier, {
                provider: rec.provider, state: 'expired',
                currentPeriodEnd: rec.currentPeriodEnd, willRenew: false,
            }, 'sweep:expired');
        }
        // prune ancient webhook ids (30 d)
        let dirty = false;
        for (const [id, at] of seenEvents)
            if (now - at > 30 * 86400_000) {
                seenEvents.delete(id);
                dirty = true;
            }
        if (dirty)
            saveEvents();
    }
    setInterval(() => { sweep().catch(e => log('sweep error', e)); }, 6 * 3600_000);
    setTimeout(() => { sweep().catch(() => { }); }, 30_000); // shortly after boot
    // ═══ HTTP surface ══════════════════════════════════════════════════════════
    const jsonError = (res, e) => {
        if (e instanceof BillingError)
            return res.status(e.status >= 200 && e.status < 600 ? e.status : 500).json({ error: e.code, message: e.message });
        console.error('[billing] internal:', e);
        return res.status(500).json({ error: 'internal' });
    };
    const auth = (req) => String((req.auth?.username || '')).toLowerCase();
    /** Routes that must be reachable WITHOUT a session: provider webhooks, the
     *  public config, and the checkout return page. Mount BEFORE requireAuth. */
    function registerPublicRoutes(app) {
        const webhookLimiter = (0, express_rate_limit_1.default)({ windowMs: 60_000, max: 240, standardHeaders: true, legacyHeaders: false,
            ...(deps.rateKey ? { keyGenerator: deps.rateKey } : {}) });
        // Paddle — needs the raw body captured by index.ts's json verify hook.
        app.post('/billing/v1/webhooks/paddle', webhookLimiter, async (req, res) => {
            try {
                const raw = req.rawBody;
                const event = raw ? verifyPaddleSignature(raw, String(req.headers['paddle-signature'] || '')) : null;
                if (!event)
                    return res.status(400).json({ error: 'bad_signature' });
                await handlePaddleEvent(event);
                res.json({ received: true });
            }
            catch (e) {
                // 5xx → Paddle retries with backoff (3 attempts over ~1h, then the
                // notification is marked failed and can be replayed from the dashboard).
                console.error('[billing] paddle webhook:', e);
                res.status(500).json({ error: 'internal' });
            }
        });
        // Google RTDN (Pub/Sub push). Authenticated by a shared token in the push
        // URL; the body is never trusted — state is re-read from the Play API.
        app.post('/billing/v1/webhooks/google', webhookLimiter, async (req, res) => {
            if (!GOOGLE_RTDN_TOKEN || req.query.token !== GOOGLE_RTDN_TOKEN) {
                return res.status(403).json({ error: 'forbidden' });
            }
            res.json({ ok: true }); // ack fast; processing is async-safe (idempotent)
            handleGoogleRtdn(req.body).catch(e => log('rtdn error', e));
        });
        // Apple App Store Server Notifications V2 — authenticated by the signed
        // payload itself (JWS chain to the pinned Apple root).
        app.post('/billing/v1/webhooks/apple', webhookLimiter, async (req, res) => {
            try {
                await handleAppleNotification(req.body);
                res.json({ ok: true });
            }
            catch (e) {
                const be = e;
                if (be?.code === 'invalid_receipt')
                    return res.status(401).json({ error: 'bad_signature' });
                console.error('[billing] apple webhook:', e);
                res.status(500).json({ error: 'internal' });
            }
        });
        // What clients need to know before showing a paywall. No secrets.
        app.get('/billing/v1/config', (_req, res) => {
            res.json({
                version: 'v1',
                // Dev+ is Paddle-only by design: it is bought on the web, and routing
                // a developer tool through the app stores would hand them 15-30% of it
                // for nothing.
                devplus: {
                    available: !!(PADDLE_API_KEY && PADDLE_PRICE_DEVPLUS),
                    price: { amount: 19.99, currency: 'USD', period: 'month' },
                    // The three developer levels, cheapest first. `available` is false
                    // until that level's Paddle price is configured.
                    plans: ['plus', 'pro', 'max'].map((id) => ({
                        id, label: exports.DEV_PLANS[id].label,
                        price: { amount: exports.DEV_PLANS[id].price, currency: 'USD', period: 'month' },
                        includedPlus: exports.DEV_PLANS[id].includedPlus,
                        available: !!(PADDLE_API_KEY && priceOfDevPlan(id)),
                    })),
                },
                tiers: {
                    plus: {
                        price: PLUS_PRICE_DISPLAY,
                        // The three sizes, cheapest first. `available` is false until that
                        // plan's Paddle price is configured, so a client never offers a plan
                        // that can't be bought.
                        plans: ['256', '512', '1tb'].map((id) => ({
                            id, label: exports.PLUS_PLANS[id].label, storageGB: exports.PLUS_PLANS[id].storageGB,
                            price: { amount: exports.PLUS_PLANS[id].price, currency: 'USD', period: 'month' },
                            yearPrice: { amount: exports.PLUS_PLANS[id].yearPrice, currency: 'USD', period: 'year' },
                            gifts: exports.PLUS_PLANS[id].gifts,
                            accounts: exports.PLUS_PLANS[id].accounts,
                            available: !!(PADDLE_API_KEY && priceOfPlan(id, 'month')),
                            yearAvailable: !!(PADDLE_API_KEY && priceOfPlan(id, 'year')),
                        })),
                        trialDays: PLUS_TRIAL_DAYS,
                        providers: {
                            paddle: {
                                available: paddleReady(),
                                environment: PADDLE_ENV,
                                // The checkout page needs this to initialise Paddle.js. Safe to
                                // publish — see the constant's note.
                                clientToken: PADDLE_CLIENT_TOKEN || null,
                            },
                            google: { available: googleReady(), productId: GOOGLE_PLAY_PLUS_PRODUCT, package: GOOGLE_PLAY_PACKAGE },
                            apple: { available: appleReady(), productId: APPLE_PLUS_PRODUCT },
                        },
                    },
                },
            });
        });
        // Admin-only promo minting (Alline 360 / ops scripts). Lives on the
        // PUBLIC surface because its caller authenticates with the admin key,
        // not a user session; without BILLING_ADMIN_KEY set it always 403s.
        app.post('/billing/v1/promo/create', webhookLimiter, (req, res) => {
            try {
                if (!BILLING_ADMIN_KEY || req.headers['x-admin-key'] !== BILLING_ADMIN_KEY) {
                    throw new BillingError(403, 'forbidden');
                }
                const days = Math.floor(Number(req.body?.days || 0));
                if (!days || days < 1 || days > 3660)
                    throw new BillingError(400, 'invalid_days');
                const code = String(req.body?.code || '').trim().toUpperCase() ||
                    'PLUS-' + crypto_1.default.randomBytes(4).toString('hex').toUpperCase();
                if (promos.some(p => p.code === code))
                    throw new BillingError(409, 'code_exists');
                const promo = {
                    code, tier: 'plus', days,
                    maxUses: Math.max(1, Math.floor(Number(req.body?.maxUses || 1))),
                    uses: 0, redeemedBy: [],
                    expiresAt: Number(req.body?.expiresAt || 0),
                    createdAt: Date.now(),
                    note: String(req.body?.note || '') || undefined,
                };
                promos.push(promo);
                savePromos();
                res.json({ code: promo.code, days: promo.days, maxUses: promo.maxUses, expiresAt: promo.expiresAt });
            }
            catch (e) {
                jsonError(res, e);
            }
        });
        // Tiny landing page for app-platform Paddle checkouts (Windows/Android
        // fallback). The app never reads this page — it polls the backend.
        app.get('/plus/return', (req, res) => {
            const ok = req.query.state === 'success';
            res.setHeader('content-type', 'text/html; charset=utf-8');
            res.end(`<!doctype html><meta name="viewport" content="width=device-width,initial-scale=1"><title>Alline Plus</title>
<body style="margin:0;display:flex;align-items:center;justify-content:center;min-height:100vh;background:#0b0b0f;color:#fff;font-family:system-ui,-apple-system,sans-serif;text-align:center">
<div><div style="font-size:56px">${ok ? '✦' : '↩'}</div>
<h2 style="margin:12px 0 6px">${ok ? 'Payment received' : 'Checkout canceled'}</h2>
<p style="opacity:.6;max-width:420px;margin:0 auto;line-height:1.5">${ok
                ? 'You can close this tab and return to Alline — your Plus features unlock automatically in a few seconds.'
                : 'No charge was made. You can close this tab and try again from the app anytime.'}</p></div></body>`);
        });
    }
    /** Session-authenticated API — mount AFTER the global requireAuth. */
    function registerAuthedRoutes(app) {
        const keyed = deps.rateKey ? { keyGenerator: deps.rateKey } : {};
        const billingLimiter = (0, express_rate_limit_1.default)({ windowMs: 60_000, max: 30, standardHeaders: true, legacyHeaders: false, ...keyed });
        const promoLimiter = (0, express_rate_limit_1.default)({ windowMs: 60_000, max: 5, standardHeaders: true, legacyHeaders: false, ...keyed });
        app.get('/billing/v1/subscription', (req, res) => {
            res.json(statusPayload(auth(req)));
        });
        app.post('/billing/v1/paddle/checkout', billingLimiter, async (req, res) => {
            try {
                const platform = ['web', 'windows', 'android', 'ios'].includes(req.body?.platform) ? req.body.platform : 'web';
                // Defaults to Plus: every client shipped before Dev+ existed posts no
                // tier, and must keep buying exactly what it always bought.
                const tier = req.body?.tier === 'devplus' ? 'devplus' : 'plus';
                // A client from before plans posts none and buys the 1 TB plan, as it always did.
                const plan = (0, exports.isPlusPlan)(req.body?.plan) ? req.body.plan : '1tb';
                // Likewise monthly unless a client asks for yearly.
                const interval = (0, exports.isPlusInterval)(req.body?.interval) ? req.body.interval : 'month';
                // Developer level; a client from before levels posts none and buys Developer+.
                const devPlan = (0, exports.isDevPlan)(req.body?.devPlan) ? req.body.devPlan : 'plus';
                res.json(await createCheckout(auth(req), tier, platform, req, plan, interval, devPlan));
            }
            catch (e) {
                jsonError(res, e);
            }
        });
        // Paddle-hosted management (payment method, cancel, invoices). Portal
        // sessions are short-lived and single-customer scoped.
        app.post('/billing/v1/paddle/portal', billingLimiter, async (req, res) => {
            try {
                if (!paddleReady())
                    throw new BillingError(503, 'billing_unavailable');
                // One Paddle customer per account, so any tier's record will do — and
                // the portal lists every subscription that customer holds anyway.
                const rec = subsOf(auth(req)).find(r => r.paddleCustomerId);
                if (!rec?.paddleCustomerId)
                    throw new BillingError(404, 'no_subscription');
                const session = await paddleReq('POST', `/customers/${rec.paddleCustomerId}/portal-sessions`, {
                    ...(rec.paddleSubscriptionId ? { subscription_ids: [rec.paddleSubscriptionId] } : {}),
                });
                const url = session?.urls?.general?.overview;
                if (!url)
                    throw new BillingError(502, 'paddle_error', 'Paddle returned no portal URL');
                res.json({ url });
            }
            catch (e) {
                jsonError(res, e);
            }
        });
        app.post('/billing/v1/google/verify', billingLimiter, async (req, res) => {
            try {
                if (!googleReady())
                    throw new BillingError(503, 'billing_unavailable', 'Google Play verification is not configured');
                res.json(await verifyGooglePurchase(auth(req), String(req.body?.purchaseToken || ''), String(req.body?.productId || ''), 'google:verify'));
            }
            catch (e) {
                jsonError(res, e);
            }
        });
        app.post('/billing/v1/apple/verify', billingLimiter, async (req, res) => {
            try {
                res.json(await verifyAppleTransaction(auth(req), String(req.body?.signedTransaction || ''), 'apple:verify'));
            }
            catch (e) {
                jsonError(res, e);
            }
        });
        // Restore purchases. Store platforms re-send their store credential (same
        // verification path); Paddle re-syncs from the stored subscription id.
        app.post('/billing/v1/restore', billingLimiter, async (req, res) => {
            try {
                const user = auth(req);
                if (req.body?.signedTransaction) {
                    return res.json(await verifyAppleTransaction(user, String(req.body.signedTransaction), 'apple:restore'));
                }
                if (req.body?.purchaseToken) {
                    if (!googleReady())
                        throw new BillingError(503, 'billing_unavailable');
                    return res.json(await verifyGooglePurchase(user, String(req.body.purchaseToken), String(req.body?.productId || ''), 'google:restore'));
                }
                // Restore every tier, not just one: someone holding Plus and Dev+ who
                // reinstalls needs both back, and asking for "their subscription" would
                // silently return only whichever came first.
                for (const rec of subsOf(user)) {
                    if (rec.provider === 'paddle' && rec.paddleSubscriptionId && paddleReady()) {
                        applyPaddleSub(await paddleReq('GET', `/subscriptions/${rec.paddleSubscriptionId}`), 'paddle:restore');
                    }
                }
                res.json(statusPayload(user));
            }
            catch (e) {
                jsonError(res, e);
            }
        });
        // Cancel: Paddle is canceled server-side (at period end — access is kept
        // until what's paid for runs out). Store subscriptions can only be
        // canceled in the store — return the right deep link.
        app.post('/billing/v1/cancel', billingLimiter, async (req, res) => {
            try {
                const user = auth(req);
                // Defaults to Plus so pre-Dev+ clients cancel exactly what they meant.
                const tier = req.body?.tier === 'devplus' ? 'devplus' : 'plus';
                const rec = getSub(user, tier);
                if (!rec || !isEntitled(rec))
                    throw new BillingError(404, 'no_subscription');
                if (rec.provider === 'paddle' && rec.paddleSubscriptionId) {
                    if (!paddleReady())
                        throw new BillingError(503, 'billing_unavailable');
                    const sub = await paddleReq('POST', `/subscriptions/${rec.paddleSubscriptionId}/cancel`, { effective_from: 'next_billing_period' });
                    applyPaddleSub(sub, 'paddle:cancel');
                    return res.json({ ...statusPayload(user), managed: 'server' });
                }
                if (rec.provider === 'google') {
                    return res.json({
                        ...statusPayload(user), managed: 'store',
                        url: `https://play.google.com/store/account/subscriptions?sku=${encodeURIComponent(GOOGLE_PLAY_PLUS_PRODUCT)}&package=${encodeURIComponent(GOOGLE_PLAY_PACKAGE)}`,
                    });
                }
                if (rec.provider === 'apple') {
                    return res.json({ ...statusPayload(user), managed: 'store', url: 'https://apps.apple.com/account/subscriptions' });
                }
                // promo — nothing to cancel; it simply runs out
                return res.json({ ...statusPayload(user), managed: 'none' });
            }
            catch (e) {
                jsonError(res, e);
            }
        });
        app.post('/billing/v1/promo/redeem', promoLimiter, (req, res) => {
            try {
                res.json(redeemPromo(auth(req), String(req.body?.code || '')));
            }
            catch (e) {
                jsonError(res, e);
            }
        });
        app.get('/billing/v1/gifts', billingLimiter, (req, res) => {
            try {
                res.json(listGifts(auth(req)));
            }
            catch (e) {
                jsonError(res, e);
            }
        });
        app.post('/billing/v1/gifts', promoLimiter, (req, res) => {
            try {
                res.json(createGift(auth(req)));
            }
            catch (e) {
                jsonError(res, e);
            }
        });
        // ── Developer entitlement ────────────────────────────────────────────────
        // Grants real, server-verified Plus to an allowlisted developer account, so
        // Plus features can be built and tested without a payment provider. Every
        // downstream gate (billing.isPlus, plus:status, /me) sees a genuine
        // entitlement, which is the point — a client-side fake would only light up
        // the UI and would never exercise the server-side paths.
        //
        // Security: the allowlist is server-side and the request carries no secret,
        // so this is inert for every account that isn't listed. It refuses to touch
        // an account that has a real paid subscription, so it can never clobber
        // something a customer paid for.
        app.post('/billing/v1/dev/grant', promoLimiter, (req, res) => {
            try {
                const user = auth(req);
                if (!user || !DEV_PLUS_USERS.includes(user))
                    throw new BillingError(403, 'forbidden');
                const rec = getSub(user, 'plus');
                if (rec && isEntitled(rec) && rec.provider !== 'promo') {
                    throw new BillingError(409, 'already_subscribed', `A real ${rec.provider} subscription is active.`);
                }
                applyState(user, 'plus', {
                    provider: 'promo', state: 'active',
                    currentPeriodEnd: Date.now() + DEV_PLUS_DAYS * 86400_000,
                    willRenew: false, platform: 'dev',
                }, 'dev:grant');
                res.json({ ...statusPayload(user), days: DEV_PLUS_DAYS });
            }
            catch (e) {
                jsonError(res, e);
            }
        });
        // The other half of testing: turning Plus back OFF, to check the free-tier
        // paths still behave once entitlement goes away.
        app.post('/billing/v1/dev/revoke', promoLimiter, (req, res) => {
            try {
                const user = auth(req);
                if (!user || !DEV_PLUS_USERS.includes(user))
                    throw new BillingError(403, 'forbidden');
                const rec = getSub(user, 'plus');
                if (rec && isEntitled(rec) && rec.provider !== 'promo') {
                    throw new BillingError(409, 'already_subscribed', 'Refusing to revoke a real subscription.');
                }
                applyState(user, 'plus', {
                    provider: 'promo', state: 'expired', currentPeriodEnd: Date.now() - 1, willRenew: false,
                }, 'dev:revoke');
                res.json(statusPayload(user));
            }
            catch (e) {
                jsonError(res, e);
            }
        });
    }
    return {
        registerPublicRoutes,
        registerAuthedRoutes,
        /** For /me and any server feature that gates on Plus. */
        statusPayload,
        /** Plus, bought or included with Developer Pro/Max. */
        isPlus: (usernameLc) => !!effectivePlusPlan((usernameLc || '').toLowerCase()),
        /** The account's Plus size while it has Plus (either source), else null. */
        planOf: (usernameLc) => effectivePlusPlan((usernameLc || '').toLowerCase()),
        /** Developer level while the developer subscription is entitled, else null. */
        devPlanOf: (usernameLc) => devPlanOf((usernameLc || '').toLowerCase()),
        /** Dev+ entitlement, for anything that would rather ask than read the flag. */
        isDevPlus: (usernameLc) => isEntitled(getSub((usernameLc || '').toLowerCase(), 'devplus')),
    };
}
