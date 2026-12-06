"use strict";
/**
 * @alline/sdk — the official JavaScript/TypeScript client for Alline APIs.
 *
 * Alline APIs give any developer the backend pieces they'd otherwise build
 * themselves — auth, users, messaging, storage, a document database,
 * and notifications — in their own website, mobile app,
 * game or SaaS. It has nothing to do with Alline Mini Apps, which run inside
 * the Alline Chat client.
 *
 *   import { Alline } from "@alline/sdk";
 *
 *   const alline = new Alline({
 *     appId: "app_123",
 *     publicKey: "alline_pk_live_…"
 *   });
 *
 *   const chat = await alline.messages.createConversation({
 *     participants: ["usr_123", "usr_456"]
 *   });
 *
 *   await chat.send("Hello!");
 *   chat.on("message", message => console.log(message));
 *
 * ── The one rule ────────────────────────────────────────────────────────────
 * The publishable key (`alline_pk_live_…`) belongs in your client. The secret
 * key (`alline_sk_live_…`) belongs on your server and nowhere else. This SDK
 * refuses to send a secret key from a browser rather than letting you ship the
 * mistake — and the server rejects it independently, so the check can't be
 * bypassed by patching the client.
 */
var __createBinding = (this && this.__createBinding) || (Object.create ? (function(o, m, k, k2) {
    if (k2 === undefined) k2 = k;
    var desc = Object.getOwnPropertyDescriptor(m, k);
    if (!desc || ("get" in desc ? !m.__esModule : desc.writable || desc.configurable)) {
      desc = { enumerable: true, get: function() { return m[k]; } };
    }
    Object.defineProperty(o, k2, desc);
}) : (function(o, m, k, k2) {
    if (k2 === undefined) k2 = k;
    o[k2] = m[k];
}));
var __setModuleDefault = (this && this.__setModuleDefault) || (Object.create ? (function(o, v) {
    Object.defineProperty(o, "default", { enumerable: true, value: v });
}) : function(o, v) {
    o["default"] = v;
});
var __importStar = (this && this.__importStar) || (function () {
    var ownKeys = function(o) {
        ownKeys = Object.getOwnPropertyNames || function (o) {
            var ar = [];
            for (var k in o) if (Object.prototype.hasOwnProperty.call(o, k)) ar[ar.length] = k;
            return ar;
        };
        return ownKeys(o);
    };
    return function (mod) {
        if (mod && mod.__esModule) return mod;
        var result = {};
        if (mod != null) for (var k = ownKeys(mod), i = 0; i < k.length; i++) if (k[i] !== "default") __createBinding(result, mod, k[i]);
        __setModuleDefault(result, mod);
        return result;
    };
})();
Object.defineProperty(exports, "__esModule", { value: true });
exports.Alline = exports.NotificationsService = exports.DatabaseService = exports.Collection = exports.StorageService = exports.MessagesService = exports.Conversation = exports.UsersService = exports.AuthService = exports.AllineError = void 0;
/**
 * Every failure the SDK raises is one of these. `type` is stable and safe to
 * branch on; `message` is written to be read by a person in a terminal.
 */
class AllineError extends Error {
    constructor(init) {
        super(init.message);
        this.name = 'AllineError';
        this.type = init.type;
        this.code = init.code;
        this.status = init.status ?? 0;
        this.docs = init.docs;
        this.retryAfterSeconds = init.retryAfterSeconds;
    }
}
exports.AllineError = AllineError;
const DEFAULT_BASE = 'https://allinechat.com';
function isBrowser() {
    return typeof window !== 'undefined' && typeof window.document !== 'undefined';
}
class Transport {
    constructor(opts) {
        this.opts = opts;
        this.userToken = opts.userToken || null;
        const f = opts.fetch || (typeof fetch !== 'undefined' ? fetch.bind(globalThis) : undefined);
        if (!f) {
            throw new AllineError({
                type: 'invalid_request', code: 'no_fetch',
                message: 'No global fetch was found. On Node 16 or older, pass one: new Alline({ …, fetch: require("node-fetch") }).',
            });
        }
        this.f = f;
    }
    get baseUrl() {
        return (this.opts.baseUrl || DEFAULT_BASE).replace(/\/+$/, '');
    }
    get key() {
        const k = this.opts.secretKey || this.opts.publicKey;
        if (!k) {
            throw new AllineError({
                type: 'authentication_error', code: 'missing_api_key',
                message: 'No API key. Pass `publicKey` (in a browser or app) or `secretKey` (on your server) to new Alline({ … }). Find both in the Alline Dev console under your project.',
            });
        }
        return k;
    }
    async request(path, opts = {}) {
        if (opts.requiresSecret && !this.opts.secretKey) {
            throw new AllineError({
                type: 'permission_error', code: 'secret_key_required',
                message: `${path} must be called from your server with your secret key. Calling it from a browser would expose that key to every visitor — do this call in your backend and pass the result to your client.`,
            });
        }
        let url = `${this.baseUrl}/v1${path}`;
        if (opts.query) {
            const qs = new URLSearchParams();
            for (const [k, v] of Object.entries(opts.query)) {
                if (v === undefined || v === null)
                    continue;
                if (typeof v === 'object') {
                    // One level deeper than it looks: `where` is an object of fields, and
                    // a field may itself be an object of operators. Flattened to
                    // where[field]=value or where[field][op]=value, which is what the API
                    // reads and what a curl user would write by hand.
                    for (const [k2, v2] of Object.entries(v)) {
                        if (v2 && typeof v2 === 'object' && !Array.isArray(v2)) {
                            for (const [k3, v3] of Object.entries(v2)) {
                                qs.append(`${k}[${k2}][${k3}]`, Array.isArray(v3) ? v3.join(',') : String(v3));
                            }
                        }
                        else {
                            qs.append(`${k}[${k2}]`, Array.isArray(v2) ? v2.join(',') : String(v2));
                        }
                    }
                }
                else {
                    qs.append(k, String(v));
                }
            }
            const s = qs.toString();
            if (s)
                url += `?${s}`;
        }
        const headers = { 'Authorization': `Bearer ${this.key}` };
        if (opts.body !== undefined)
            headers['Content-Type'] = 'application/json';
        if (this.userToken)
            headers['X-Alline-User-Token'] = this.userToken;
        // Retry only what is safe to retry: a rate limit (the server told us to
        // wait) and a network blip on a read. A failed POST is never replayed —
        // the SDK cannot know whether the server already committed it.
        const idempotent = !opts.method || opts.method === 'GET';
        let attempt = 0;
        for (;;) {
            attempt++;
            let res;
            try {
                res = await this.f(url, {
                    method: opts.method || 'GET',
                    headers,
                    body: opts.body === undefined ? undefined : JSON.stringify(opts.body),
                    signal: opts.signal,
                });
            }
            catch (e) {
                if (idempotent && attempt < 3) {
                    await sleep(attempt * 300);
                    continue;
                }
                throw new AllineError({
                    type: 'network_error', code: 'network_error',
                    message: `Could not reach ${this.baseUrl}: ${e?.message || e}`,
                });
            }
            if (res.status === 429 && attempt <= 3) {
                const wait = Number(res.headers.get('Retry-After')) || attempt * 2;
                this.opts.onRateLimit?.({ retryAfterSeconds: wait, attempt });
                // Only back off for a per-minute rate limit; a monthly quota will not
                // clear by waiting two seconds, so that one is raised immediately.
                const peek = await res.clone().json().catch(() => null);
                if (peek?.error?.type === 'rate_limit_error') {
                    await sleep(wait * 1000);
                    continue;
                }
            }
            if (res.status === 204)
                return undefined;
            const text = await res.text();
            let json = null;
            try {
                json = text ? JSON.parse(text) : null;
            }
            catch { /* not JSON — handled below */ }
            if (!res.ok) {
                const e = json?.error;
                throw new AllineError({
                    type: e?.type || 'server_error',
                    code: e?.code || `http_${res.status}`,
                    message: e?.message || `Alline API returned ${res.status}.`,
                    status: res.status,
                    docs: e?.docs,
                    retryAfterSeconds: e?.retryAfterSeconds,
                });
            }
            return json;
        }
    }
}
function sleep(ms) { return new Promise(r => setTimeout(r, ms)); }
// ─── PKCE ────────────────────────────────────────────────────────────────────
function randomString(len) {
    const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~';
    const bytes = new Uint8Array(len);
    (globalThis.crypto || globalThis.msCrypto).getRandomValues(bytes);
    let out = '';
    for (let i = 0; i < len; i++)
        out += alphabet[bytes[i] % alphabet.length];
    return out;
}
function b64urlBytes(buf) {
    const bytes = new Uint8Array(buf);
    let bin = '';
    for (let i = 0; i < bytes.length; i++)
        bin += String.fromCharCode(bytes[i]);
    return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}
/** S256 challenge. WebCrypto is present in every browser this SDK targets. */
async function s256(verifier) {
    const digest = await globalThis.crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier));
    return b64urlBytes(digest);
}
// ─── Realtime ────────────────────────────────────────────────────────────────
/**
 * Realtime uses Socket.IO. The client is loaded lazily and from wherever it can
 * be found — a bundler dependency, or a script tag pointed at the Alline host —
 * so `@alline/sdk` works in a build pipeline and in a plain `<script>` page
 * alike. If neither is available the SDK falls back to polling rather than
 * silently never firing an event.
 */
class Realtime {
    constructor(transport, enabled, messages) {
        this.transport = transport;
        this.enabled = enabled;
        this.messages = messages;
        this.socket = null;
        this.connecting = null;
        this.handlers = new Map();
        this.subscribed = new Set();
        this.pollTimers = new Map();
        this.pollSince = new Map();
        /** Set once we know realtime is unavailable, so we stop trying. */
        this.degraded = false;
    }
    async loadIO() {
        const g = globalThis;
        if (g.io)
            return g.io;
        // A bundler (webpack/vite/rollup) resolves this at build time; Node
        // resolves it at runtime. Wrapped so a missing optional dependency is a
        // fallback rather than a crash.
        try {
            // Written as a literal specifier so bundlers can see and include it when
            // the developer has it installed. @ts-ignore because it is an OPTIONAL
            // peer dependency: this package must compile whether or not it is there,
            // and the catch below is the whole point.
            // @ts-ignore
            const mod = await Promise.resolve().then(() => __importStar(require('socket.io-client')));
            return mod.io || mod.default;
        }
        catch { /* not installed — try the script-tag route below */ }
        if (isBrowser()) {
            await new Promise((resolve, reject) => {
                const s = document.createElement('script');
                s.src = `${this.transport.baseUrl}/socket.io/socket.io.js`;
                s.async = true;
                s.onload = () => resolve();
                s.onerror = () => reject(new Error('script load failed'));
                document.head.appendChild(s);
            });
            if (g.io)
                return g.io;
        }
        throw new Error('socket.io-client unavailable');
    }
    async connect() {
        if (this.socket)
            return this.socket;
        if (this.connecting)
            return this.connecting;
        this.connecting = (async () => {
            const io = await this.loadIO();
            const socket = io(`${this.transport.baseUrl}/v1`, {
                transports: ['websocket', 'polling'],
                auth: { key: this.transport.key, userToken: this.transport.userToken },
            });
            socket.on('connect', () => {
                for (const id of this.subscribed)
                    socket.emit('subscribe', id);
            });
            // Socket.IO retries a failed connection forever, which is right for a
            // flaky network and wrong for a rejected credential — that one will never
            // start working, and silently never firing an event is the hardest kind
            // of bug to find. Stop, and say what was wrong.
            socket.on('connect_error', (err) => {
                const reason = String(err?.message || err || '');
                const fatal = {
                    invalid_api_key: 'Realtime rejected the API key. Check the key is correct and has not been revoked in the Alline Dev console.',
                    invalid_user_token: 'Realtime rejected the user token. Mint a fresh one from your server — tokens expire after an hour by default.',
                    service_disabled: 'Realtime needs the messages service enabled for this project (Project → Services).',
                };
                if (!fatal[reason])
                    return; // transient — let it retry
                try {
                    socket.disconnect();
                }
                catch { /* already down */ }
                this.socket = null;
                this.connecting = null;
                const e = new AllineError({ type: reason === 'service_disabled' ? 'service_disabled' : 'authentication_error', code: reason, message: fatal[reason] });
                if (this.handlers.has('error'))
                    this.fire('error', e);
                else if (typeof console !== 'undefined')
                    console.warn(`[alline] ${e.message}`);
            });
            for (const evt of ['message', 'message.updated', 'message.deleted', 'conversation.created', 'notification', 'user.updated']) {
                socket.on(evt, (payload) => this.fire(evt, payload));
            }
            this.socket = socket;
            return socket;
        })();
        try {
            return await this.connecting;
        }
        catch (e) {
            this.connecting = null;
            this.degraded = true;
            // Polling keeps `.on("message")` working. It is slower and noisier, so
            // say so once rather than pretending the connection is live.
            if (typeof console !== 'undefined') {
                console.warn('[alline] Realtime unavailable, falling back to polling. Install socket.io-client for live events.');
            }
            for (const id of this.subscribed)
                this.startPolling(id);
            return null;
        }
    }
    fire(event, payload) {
        const set = this.handlers.get(event);
        if (!set)
            return;
        for (const h of set) {
            try {
                h(payload);
            }
            catch (e) {
                console.error('[alline] handler threw:', e);
            }
        }
    }
    /** Scoped listener: fires only for one conversation. */
    onConversation(conversationId, event, handler) {
        const wrapped = (p) => {
            if (p && p.conversationId && p.conversationId !== conversationId)
                return;
            if (p && p.id && event === 'conversation.created' && p.id !== conversationId)
                return;
            handler(p);
        };
        return this.on(event, wrapped, conversationId);
    }
    on(event, handler, subscribeTo) {
        if (!this.enabled) {
            throw new AllineError({
                type: 'invalid_request', code: 'realtime_disabled',
                message: 'Realtime is disabled on this client. Construct it with `{ realtime: true }` to receive events.',
            });
        }
        let set = this.handlers.get(event);
        if (!set) {
            set = new Set();
            this.handlers.set(event, set);
        }
        set.add(handler);
        if (subscribeTo && !this.subscribed.has(subscribeTo)) {
            this.subscribed.add(subscribeTo);
            if (this.degraded)
                this.startPolling(subscribeTo);
        }
        // Registering an error handler must not itself open a connection —
        // otherwise `onError` before `on("message")` would connect early.
        if (event !== 'error') {
            void this.connect().then(s => { if (s && subscribeTo)
                s.emit('subscribe', subscribeTo); });
        }
        return () => {
            set.delete(handler);
            if (set.size === 0)
                this.handlers.delete(event);
        };
    }
    startPolling(conversationId) {
        if (this.pollTimers.has(conversationId))
            return;
        this.pollSince.set(conversationId, Date.now());
        const timer = setInterval(async () => {
            try {
                const since = this.pollSince.get(conversationId) || 0;
                const list = await this.messages().list(conversationId, { limit: 50 });
                const fresh = list.filter(m => m.createdAt > since);
                if (fresh.length) {
                    this.pollSince.set(conversationId, fresh[fresh.length - 1].createdAt);
                    for (const m of fresh)
                        this.fire('message', m);
                }
            }
            catch { /* transient — the next tick tries again */ }
        }, 3000);
        timer.unref?.();
        this.pollTimers.set(conversationId, timer);
    }
    /** Tell the server about a new user token without dropping subscriptions. */
    reauthenticate() {
        if (!this.socket)
            return;
        try {
            this.socket.auth = { key: this.transport.key, userToken: this.transport.userToken };
            this.socket.disconnect().connect();
        }
        catch { /* it will reconnect on its own */ }
    }
    close() {
        for (const t of this.pollTimers.values())
            clearInterval(t);
        this.pollTimers.clear();
        this.handlers.clear();
        this.subscribed.clear();
        try {
            this.socket?.disconnect();
        }
        catch { /* already gone */ }
        this.socket = null;
        this.connecting = null;
    }
}
// ─── alline.auth ─────────────────────────────────────────────────────────────
class AuthService {
    constructor(t, rt, appId) {
        this.t = t;
        this.rt = rt;
        this.appId = appId;
    }
    /**
     * SERVER-SIDE. Exchange your own identity for an Alline user token that your
     * client may hold. Call this from your backend after you've authenticated
     * the person however you already do, then send the token to the browser.
     */
    async createToken(params) {
        return this.t.request('/auth/tokens', { method: 'POST', body: params, requiresSecret: true });
    }
    /** Browser-side: start a session with no account. Must be enabled on the project. */
    async signInAnonymously(params = {}) {
        const out = await this.t.request('/auth/anonymous', { method: 'POST', body: params });
        this.setToken(out.token);
        return out;
    }
    /**
     * Send the person to Alline to sign in, the way "Sign in with Google" works.
     *
     * They approve on Alline's own page — your site never sees their Alline
     * credentials — and come back to `redirectUri` with a code. Call
     * `completeSignIn()` when the page loads to finish.
     *
     * PKCE is generated and stored here, so a publishable key is enough: no
     * backend required, and an intercepted code is useless without the verifier.
     */
    async signInWithAlline(opts = {}) {
        if (!isBrowser()) {
            throw new AllineError({
                type: 'invalid_request', code: 'browser_only',
                message: 'signInWithAlline() redirects the browser, so it only works in one. On a server, send the user to /v1/authorize yourself and redeem the code with auth.exchangeCode().',
            });
        }
        const redirectUri = opts.redirectUri || window.location.origin + window.location.pathname;
        const verifier = randomString(64);
        const challenge = await s256(verifier);
        const state = opts.state || randomString(16);
        // sessionStorage, not localStorage: the verifier is single-use and scoped to
        // this tab's sign-in attempt, and should not outlive it.
        sessionStorage.setItem('alline::pkce', verifier);
        sessionStorage.setItem('alline::state', state);
        sessionStorage.setItem('alline::redirect', redirectUri);
        const u = new URL(`${this.t.baseUrl}/v1/authorize`);
        // The server accepts either, and the key alone already identifies the
        // project — so a client that never set appId still works.
        u.searchParams.set('app_id', this.appId || this.t.key);
        u.searchParams.set('redirect_uri', redirectUri);
        u.searchParams.set('state', state);
        u.searchParams.set('code_challenge', challenge);
        u.searchParams.set('response_type', 'code');
        window.location.assign(u.toString());
        // The navigation is asynchronous; never let the caller run on.
        return new Promise(() => { });
    }
    /**
     * Finish a "Sign in with Alline" redirect, if this page load is one.
     *
     * Returns null when there is no code in the URL, so it is safe to call
     * unconditionally on every load. On success the token is adopted and the
     * query string is cleaned — a code left in the address bar ends up in
     * history, bookmarks and `Referer` headers.
     */
    async completeSignIn() {
        if (!isBrowser())
            return null;
        const q = new URLSearchParams(window.location.search);
        const code = q.get('code');
        const err = q.get('error');
        const clean = () => {
            const u = new URL(window.location.href);
            ['code', 'state', 'error'].forEach(k => u.searchParams.delete(k));
            window.history.replaceState(null, '', u.toString());
        };
        if (err) {
            clean();
            throw new AllineError({
                type: 'permission_error', code: err,
                message: err === 'access_denied' ? 'Sign-in was cancelled.' : `Alline returned "${err}".`,
            });
        }
        if (!code)
            return null;
        const expected = sessionStorage.getItem('alline::state');
        const verifier = sessionStorage.getItem('alline::pkce');
        const returned = q.get('state');
        clean();
        // A mismatched state means this redirect did not come from a sign-in this
        // tab started — the classic CSRF on an OAuth callback.
        if (!expected || expected !== returned) {
            throw new AllineError({
                type: 'permission_error', code: 'state_mismatch',
                message: 'This sign-in did not start from this page. Try signing in again.',
            });
        }
        sessionStorage.removeItem('alline::pkce');
        sessionStorage.removeItem('alline::state');
        const out = await this.exchangeCode(code, verifier || undefined);
        this.setToken(out.token);
        return { user: out.user, token: out.token };
    }
    /** Redeem an authorization code. From a server, pass no verifier. */
    async exchangeCode(code, codeVerifier) {
        return this.t.request('/auth/exchange', { method: 'POST', body: { code, codeVerifier } });
    }
    /** Adopt a token minted by your server. Every later call acts as that user. */
    setToken(token) {
        this.t.userToken = token;
        this.rt().reauthenticate();
    }
    get token() { return this.t.userToken; }
    /** The user this client is currently acting as. */
    async me() {
        const out = await this.t.request('/auth/me');
        return out.user;
    }
    /** Drop the local token. Tokens are stateless, so this is a client-side act;
     *  to invalidate outstanding tokens everywhere, rotate the project's signing
     *  secret in the Alline Dev console. */
    signOut() { this.setToken(null); }
}
exports.AuthService = AuthService;
// ─── alline.users ────────────────────────────────────────────────────────────
class UsersService {
    constructor(t) {
        this.t = t;
    }
    /** SERVER-SIDE. List the project's users. */
    async list(params = {}) {
        return this.t.request('/users', { query: params, requiresSecret: true });
    }
    async get(id) {
        const out = await this.t.request(`/users/${encodeURIComponent(id)}`);
        return out.user;
    }
    /** The user this client acts as. Same as `alline.auth.me()`. */
    async me() { return this.get('me'); }
    async update(id, patch) {
        const out = await this.t.request(`/users/${encodeURIComponent(id)}`, { method: 'PATCH', body: patch });
        return out.user;
    }
    /** SERVER-SIDE. Deletes the user; their messages remain attributed to the id. */
    async delete(id) {
        await this.t.request(`/users/${encodeURIComponent(id)}`, { method: 'DELETE', requiresSecret: true });
    }
}
exports.UsersService = UsersService;
// ─── alline.messages ─────────────────────────────────────────────────────────
/**
 * A live handle on one conversation: send, page back through history, and
 * listen. This is what `createConversation` resolves to, so the common case
 * reads as one flow instead of three ids passed between calls.
 */
class Conversation {
    constructor(raw, t, rt) {
        this.t = t;
        this.rt = rt;
        this.id = raw.id;
        this.participants = raw.participants;
        this.name = raw.name;
        this.metadata = raw.metadata;
        this.createdAt = raw.createdAt;
        this.updatedAt = raw.updatedAt;
        this.lastMessage = raw.lastMessage;
    }
    /** `send("Hello!")` or `send({ text, attachments, metadata })`. */
    async send(input) {
        const body = typeof input === 'string' ? { text: input } : input;
        const out = await this.t.request(`/messages/conversations/${encodeURIComponent(this.id)}/messages`, { method: 'POST', body });
        this.lastMessage = { id: out.message.id, text: out.message.text, senderId: out.message.senderId, createdAt: out.message.createdAt };
        this.updatedAt = out.message.createdAt;
        return out.message;
    }
    /** Newest `limit` messages in render order (oldest first). */
    async messages(params = {}) {
        const out = await this.t.request(`/messages/conversations/${encodeURIComponent(this.id)}/messages`, { query: params });
        return out.data;
    }
    /** `on("message" | "message.updated" | "message.deleted" | "typing", fn)`.
     *  Returns an unsubscribe function. */
    on(event, handler) {
        return this.rt().onConversation(this.id, event, handler);
    }
    async typing() {
        const s = this.rt().socket;
        try {
            s?.emit('typing', this.id);
        }
        catch { /* not connected — typing is best-effort */ }
    }
}
exports.Conversation = Conversation;
class MessagesService {
    constructor(t, rt) {
        this.t = t;
        this.rt = rt;
    }
    /**
     * Create (or find) a conversation. Two participants with no name resolves to
     * the existing thread if there is one, so a retry or a double-click doesn't
     * fork the conversation.
     */
    async createConversation(params) {
        const out = await this.t.request('/messages/conversations', { method: 'POST', body: params });
        return new Conversation(out.conversation, this.t, this.rt);
    }
    async getConversation(id) {
        const out = await this.t.request(`/messages/conversations/${encodeURIComponent(id)}`);
        return new Conversation(out.conversation, this.t, this.rt);
    }
    async listConversations(params = {}) {
        const out = await this.t.request('/messages/conversations', { query: params });
        return out.data.map(c => new Conversation(c, this.t, this.rt));
    }
    async list(conversationId, params = {}) {
        const out = await this.t.request(`/messages/conversations/${encodeURIComponent(conversationId)}/messages`, { query: params });
        return out.data;
    }
    async send(conversationId, input) {
        const body = typeof input === 'string' ? { text: input } : input;
        const out = await this.t.request(`/messages/conversations/${encodeURIComponent(conversationId)}/messages`, { method: 'POST', body });
        return out.message;
    }
    async edit(messageId, text) {
        const out = await this.t.request(`/messages/messages/${encodeURIComponent(messageId)}`, { method: 'PATCH', body: { text } });
        return out.message;
    }
    async delete(messageId) {
        await this.t.request(`/messages/messages/${encodeURIComponent(messageId)}`, { method: 'DELETE' });
    }
    /** Every message in every conversation this client can see. */
    on(event, handler) {
        return this.rt().on(event, handler);
    }
}
exports.MessagesService = MessagesService;
// ─── alline.storage ──────────────────────────────────────────────────────────
class StorageService {
    constructor(t) {
        this.t = t;
    }
    /**
     * Upload a File/Blob (browser), a Buffer/Uint8Array (Node), or a base64 or
     * data: string. Returns a URL your app can use directly — public files carry
     * an unguessable token so an `<img src>` works with no headers.
     */
    async upload(input) {
        const { base64, mime, name } = await toBase64(input.data, input.mime, input.name);
        const out = await this.t.request('/storage/files', {
            method: 'POST',
            body: { data: base64, name: input.name || name, mime: input.mime || mime, visibility: input.visibility || 'private' },
        });
        return out.file;
    }
    async list(params = {}) {
        const out = await this.t.request('/storage/files', { query: params });
        return out.data;
    }
    /** The bytes. In a browser prefer `file.url` — this pulls the whole file into memory. */
    async download(id) {
        const r = await fetch(`${this.t.baseUrl}/v1/storage/files/${encodeURIComponent(id)}`, {
            headers: {
                'Authorization': `Bearer ${this.t.key}`,
                ...(this.t.userToken ? { 'X-Alline-User-Token': this.t.userToken } : {}),
            },
        });
        if (!r.ok) {
            throw new AllineError({ type: 'not_found', code: 'file_not_found', message: `Could not download ${id} (HTTP ${r.status}).`, status: r.status });
        }
        return r.arrayBuffer();
    }
    /**
     * A URL that works for a while and then stops.
     *
     * Hand this to a browser instead of an API key: it is good for
     * `expiresInSeconds` (default 15 minutes, max 7 days) and only for this one
     * file. Rotating the project's signing secret invalidates every link at once.
     */
    async link(id, expiresInSeconds = 900) {
        return this.t.request(`/storage/files/${encodeURIComponent(id)}/link`, {
            method: 'POST', body: { expiresInSeconds },
        });
    }
    async delete(id) {
        await this.t.request(`/storage/files/${encodeURIComponent(id)}`, { method: 'DELETE' });
    }
}
exports.StorageService = StorageService;
async function toBase64(data, mime, name) {
    if (typeof data === 'string') {
        // Already a data: URL, or already base64.
        const comma = data.startsWith('data:') ? data.indexOf(',') : -1;
        if (comma >= 0) {
            const header = data.slice(5, comma);
            return { base64: data.slice(comma + 1), mime: mime || header.split(';')[0] || 'application/octet-stream', name: name || 'file' };
        }
        return { base64: data, mime: mime || 'application/octet-stream', name: name || 'file' };
    }
    if (typeof Blob !== 'undefined' && data instanceof Blob) {
        const buf = await data.arrayBuffer();
        return { base64: bytesToBase64(new Uint8Array(buf)), mime: mime || data.type || 'application/octet-stream', name: name || data.name || 'file' };
    }
    const bytes = data instanceof Uint8Array ? data : new Uint8Array(data);
    return { base64: bytesToBase64(bytes), mime: mime || 'application/octet-stream', name: name || 'file' };
}
function bytesToBase64(bytes) {
    const B = globalThis.Buffer;
    if (B)
        return B.from(bytes).toString('base64');
    // Chunked so a large file doesn't blow the argument limit of String.fromCharCode.
    let bin = '';
    const CHUNK = 0x8000;
    for (let i = 0; i < bytes.length; i += CHUNK) {
        bin += String.fromCharCode.apply(null, Array.from(bytes.subarray(i, i + CHUNK)));
    }
    return btoa(bin);
}
// ─── alline.database ─────────────────────────────────────────────────────────
/** A typed handle on one collection. */
class Collection {
    constructor(t, name) {
        this.t = t;
        this.name = name;
    }
    async create(data) {
        const out = await this.t.request(`/database/${encodeURIComponent(this.name)}`, { method: 'POST', body: { data } });
        return out.document;
    }
    async get(id) {
        const out = await this.t.request(`/database/${encodeURIComponent(this.name)}/${encodeURIComponent(id)}`);
        return out.document;
    }
    /**
     * Find documents.
     *
     *   tasks.list({ where: { done: false } })
     *   tasks.list({ where: { priority: { gte: 3 } }, orderBy: 'priority' })
     *   tasks.list({ where: { tag: { in: ['red', 'blue'] } } })
     */
    async list(params = {}) {
        const out = await this.page(params);
        return out.data;
    }
    /** Same as list(), but with the paging information alongside. */
    async page(params = {}) {
        return this.t.request(`/database/${encodeURIComponent(this.name)}`, { query: params });
    }
    /** How many match, without transferring them. */
    async count(params = {}) {
        const out = await this.t.request(`/database/${encodeURIComponent(this.name)}/count`, { query: params });
        return out.count;
    }
    /** The first match, or null. */
    async findOne(params = {}) {
        const out = await this.list({ ...params, limit: 1 });
        return out[0] || null;
    }
    async update(id, patch) {
        const out = await this.t.request(`/database/${encodeURIComponent(this.name)}/${encodeURIComponent(id)}`, { method: 'PATCH', body: { data: patch } });
        return out.document;
    }
    async delete(id) {
        await this.t.request(`/database/${encodeURIComponent(this.name)}/${encodeURIComponent(id)}`, { method: 'DELETE' });
    }
}
exports.Collection = Collection;
class DatabaseService {
    constructor(t) {
        this.t = t;
    }
    /** `alline.database.collection<Task>("tasks")` */
    collection(name) {
        return new Collection(this.t, name);
    }
}
exports.DatabaseService = DatabaseService;
// ─── alline.notifications ────────────────────────────────────────────────────
class NotificationsService {
    constructor(t, rt) {
        this.t = t;
        this.rt = rt;
    }
    /** Register this device so it can be reached when the app is closed. */
    async registerDevice(params) {
        await this.t.request('/notifications/tokens', { method: 'POST', body: params });
    }
    /** Stop pushing to this device — sign-out, or push turned off in-app. */
    async unregisterDevice(token) {
        return this.t.request('/notifications/tokens', { method: 'DELETE', body: { token } });
    }
    /**
     * SERVER-SIDE. Send to one or many of your users.
     *
     * Connected clients get it over the realtime channel immediately. Everyone
     * else is pushed to their registered devices via your Firebase project, if
     * you have configured one. The result says which happened for how many —
     * `failed` and `offlineNoDevice` are reported rather than folded into
     * "sent", because a notification nobody received is not a success.
     */
    async send(params) {
        return this.t.request('/notifications/send', { method: 'POST', body: params, requiresSecret: true });
    }
    /** SERVER-SIDE. Which devices a user can be reached on. Tokens are redacted. */
    async devices(userId) {
        return this.t.request('/notifications/devices', { query: { userId }, requiresSecret: true });
    }
    /** Notifications arriving at this client while it is connected. */
    on(handler) {
        return this.rt().on('notification', handler);
    }
}
exports.NotificationsService = NotificationsService;
// ─── The client ──────────────────────────────────────────────────────────────
class Alline {
    constructor(options) {
        // ── The guard that matters ────────────────────────────────────────────
        // Refuse in the constructor, not at the first request: by then the key is
        // already in a bundle a stranger can read. The server refuses this too, so
        // deleting this check from a copy of the SDK doesn't buy anything.
        if (options.secretKey && isBrowser()) {
            throw new AllineError({
                type: 'permission_error', code: 'secret_key_in_browser',
                message: 'A secret key (alline_sk_live_…) was passed to the SDK in a browser. Everyone who loads this page can read it. Use your publishable key (alline_pk_live_…) here and keep the secret key on your server. If this key has already shipped, revoke it in the Alline Dev console now.',
            });
        }
        if (options.secretKey && !/^alline_sk_/.test(options.secretKey)) {
            throw new AllineError({ type: 'invalid_request', code: 'malformed_api_key', message: '`secretKey` must start with `alline_sk_`.' });
        }
        if (options.publicKey && !/^alline_pk_/.test(options.publicKey)) {
            throw new AllineError({
                type: 'invalid_request', code: 'malformed_api_key',
                message: /^alline_sk_/.test(options.publicKey)
                    ? 'A secret key was passed as `publicKey`. Those are not interchangeable — the publishable one starts with `alline_pk_`.'
                    : '`publicKey` must start with `alline_pk_`.',
            });
        }
        this.transport = new Transport(options);
        const rt = () => this.realtime;
        this.realtime = new Realtime(this.transport, options.realtime !== false, () => this.messages);
        this.auth = new AuthService(this.transport, rt, options.appId);
        this.users = new UsersService(this.transport);
        this.messages = new MessagesService(this.transport, rt);
        this.storage = new StorageService(this.transport);
        this.database = new DatabaseService(this.transport);
        this.notifications = new NotificationsService(this.transport, rt);
    }
    /** The user token in use, if any. */
    get userToken() { return this.transport.userToken; }
    /**
     * Realtime problems that are not attached to any one call — a rejected key,
     * an expired user token, a service switched off. Without a handler these are
     * warned to the console; with one, they are yours to surface in the UI.
     */
    onError(handler) {
        return this.realtime.on('error', handler);
    }
    /** Close realtime and flush anything buffered. Call on unmount/shutdown. */
    async close() {
        this.realtime.close();
    }
}
exports.Alline = Alline;
exports.default = Alline;
