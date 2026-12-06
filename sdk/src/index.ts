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

// ─── Types ───────────────────────────────────────────────────────────────────

export interface AllineOptions {
  /** Your project id, `app_…`. Optional — the key already identifies it, but
   *  passing it lets the SDK catch a mismatched key early. */
  appId?: string;
  /** Publishable key. Safe in browsers and mobile apps. */
  publicKey?: string;
  /** Secret key. SERVER ONLY. Never pass this in code a browser downloads. */
  secretKey?: string;
  /** A user token minted by your server, if you already have one. */
  userToken?: string;
  /** Override the API host. Defaults to https://allinechat.com */
  baseUrl?: string;
  /** Realtime on/off. Defaults to true in environments that support it. */
  realtime?: boolean;
  /** Called when a request is rate-limited, before the SDK retries. */
  onRateLimit?: (info: { retryAfterSeconds: number; attempt: number }) => void;
  fetch?: typeof fetch;
}

export interface AllineUser {
  id: string;
  externalId: string | null;
  displayName: string;
  avatarUrl: string | null;
  email: string | null;
  metadata: Record<string, unknown>;
  createdAt: number;
  lastSeenAt: number;
  anonymous: boolean;
}

export interface AllineMessage {
  id: string;
  conversationId: string;
  senderId: string;
  text: string;
  attachments: { fileId: string; url: string; mime: string; name: string }[];
  metadata: Record<string, unknown>;
  createdAt: number;
  editedAt: number | null;
  deleted: boolean;
}

export interface AllineConversation {
  id: string;
  participants: string[];
  name: string | null;
  metadata: Record<string, unknown>;
  createdAt: number;
  updatedAt: number;
  lastMessage: { id: string; text: string; senderId: string; createdAt: number } | null;
}

export interface AllineFile {
  id: string;
  name: string;
  mime: string;
  bytes: number;
  createdAt: number;
  visibility: 'private' | 'public';
  ownerId: string | null;
  url: string;
}

export interface AllineDocument<T = Record<string, unknown>> {
  id: string;
  collection: string;
  ownerId: string | null;
  data: T;
  createdAt: number;
  updatedAt: number;
}

/** Operators usable in a `where` clause. */
export interface AllineWhere {
  [field: string]:
    | string | number | boolean | null
    | {
        eq?: unknown; ne?: unknown;
        gt?: unknown; gte?: unknown; lt?: unknown; lte?: unknown;
        /** Comma-joined, or an array. */
        in?: string | unknown[]; nin?: string | unknown[];
        /** Substring for strings, membership for arrays. */
        contains?: unknown;
        startsWith?: string;
        exists?: boolean;
      };
}

export interface AllineQuery {
  where?: AllineWhere;
  limit?: number;
  offset?: number;
  /** Sort by a field inside the document. Defaults to creation time. */
  orderBy?: string;
  order?: 'asc' | 'desc';
}


export type AllineErrorType =
  | 'authentication_error' | 'permission_error' | 'invalid_request'
  | 'not_found' | 'rate_limit_error' | 'quota_error' | 'service_disabled'
  | 'conflict' | 'server_error' | 'network_error';

/**
 * Every failure the SDK raises is one of these. `type` is stable and safe to
 * branch on; `message` is written to be read by a person in a terminal.
 */
export class AllineError extends Error {
  readonly type: AllineErrorType;
  readonly code: string;
  readonly status: number;
  readonly docs?: string;
  readonly retryAfterSeconds?: number;
  constructor(init: { type: AllineErrorType; code: string; message: string; status?: number; docs?: string; retryAfterSeconds?: number }) {
    super(init.message);
    this.name = 'AllineError';
    this.type = init.type;
    this.code = init.code;
    this.status = init.status ?? 0;
    this.docs = init.docs;
    this.retryAfterSeconds = init.retryAfterSeconds;
  }
}

const DEFAULT_BASE = 'https://allinechat.com';

function isBrowser(): boolean {
  return typeof window !== 'undefined' && typeof (window as any).document !== 'undefined';
}

// ─── Transport ───────────────────────────────────────────────────────────────

interface RequestOptions {
  method?: 'GET' | 'POST' | 'PATCH' | 'DELETE' | 'PUT';
  body?: unknown;
  query?: Record<string, unknown>;
  /** Send with the secret key even if a publishable one is configured. */
  requiresSecret?: boolean;
  signal?: AbortSignal;
}

class Transport {
  userToken: string | null;
  private readonly f: typeof fetch;

  constructor(private opts: AllineOptions) {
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

  get baseUrl(): string {
    return (this.opts.baseUrl || DEFAULT_BASE).replace(/\/+$/, '');
  }

  get key(): string {
    const k = this.opts.secretKey || this.opts.publicKey;
    if (!k) {
      throw new AllineError({
        type: 'authentication_error', code: 'missing_api_key',
        message: 'No API key. Pass `publicKey` (in a browser or app) or `secretKey` (on your server) to new Alline({ … }). Find both in the Alline Dev console under your project.',
      });
    }
    return k;
  }

  async request<T>(path: string, opts: RequestOptions = {}): Promise<T> {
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
        if (v === undefined || v === null) continue;
        if (typeof v === 'object') {
          // One level deeper than it looks: `where` is an object of fields, and
          // a field may itself be an object of operators. Flattened to
          // where[field]=value or where[field][op]=value, which is what the API
          // reads and what a curl user would write by hand.
          for (const [k2, v2] of Object.entries(v as Record<string, unknown>)) {
            if (v2 && typeof v2 === 'object' && !Array.isArray(v2)) {
              for (const [k3, v3] of Object.entries(v2 as Record<string, unknown>)) {
                qs.append(`${k}[${k2}][${k3}]`, Array.isArray(v3) ? v3.join(',') : String(v3));
              }
            } else {
              qs.append(`${k}[${k2}]`, Array.isArray(v2) ? v2.join(',') : String(v2));
            }
          }
        } else {
          qs.append(k, String(v));
        }
      }
      const s = qs.toString();
      if (s) url += `?${s}`;
    }

    const headers: Record<string, string> = { 'Authorization': `Bearer ${this.key}` };
    if (opts.body !== undefined) headers['Content-Type'] = 'application/json';
    if (this.userToken) headers['X-Alline-User-Token'] = this.userToken;

    // Retry only what is safe to retry: a rate limit (the server told us to
    // wait) and a network blip on a read. A failed POST is never replayed —
    // the SDK cannot know whether the server already committed it.
    const idempotent = !opts.method || opts.method === 'GET';
    let attempt = 0;
    for (;;) {
      attempt++;
      let res: Response;
      try {
        res = await this.f(url, {
          method: opts.method || 'GET',
          headers,
          body: opts.body === undefined ? undefined : JSON.stringify(opts.body),
          signal: opts.signal,
        });
      } catch (e: any) {
        if (idempotent && attempt < 3) { await sleep(attempt * 300); continue; }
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
        const peek = await res.clone().json().catch(() => null) as any;
        if (peek?.error?.type === 'rate_limit_error') { await sleep(wait * 1000); continue; }
      }

      if (res.status === 204) return undefined as T;

      const text = await res.text();
      let json: any = null;
      try { json = text ? JSON.parse(text) : null; } catch { /* not JSON — handled below */ }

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
      return json as T;
    }
  }
}

function sleep(ms: number) { return new Promise(r => setTimeout(r, ms)); }

// ─── PKCE ────────────────────────────────────────────────────────────────────
function randomString(len: number): string {
  const alphabet = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~';
  const bytes = new Uint8Array(len);
  (globalThis.crypto || (globalThis as any).msCrypto).getRandomValues(bytes);
  let out = '';
  for (let i = 0; i < len; i++) out += alphabet[bytes[i] % alphabet.length];
  return out;
}

function b64urlBytes(buf: ArrayBuffer): string {
  const bytes = new Uint8Array(buf);
  let bin = '';
  for (let i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
  return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
}

/** S256 challenge. WebCrypto is present in every browser this SDK targets. */
async function s256(verifier: string): Promise<string> {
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
  private socket: any = null;
  private connecting: Promise<any> | null = null;
  private handlers = new Map<string, Set<(payload: any) => void>>();
  private subscribed = new Set<string>();
  private pollTimers = new Map<string, any>();
  private pollSince = new Map<string, number>();
  /** Set once we know realtime is unavailable, so we stop trying. */
  private degraded = false;

  constructor(private transport: Transport, private enabled: boolean, private messages: () => MessagesService) {}

  private async loadIO(): Promise<any> {
    const g: any = globalThis as any;
    if (g.io) return g.io;
    // A bundler (webpack/vite/rollup) resolves this at build time; Node
    // resolves it at runtime. Wrapped so a missing optional dependency is a
    // fallback rather than a crash.
    try {
      // Written as a literal specifier so bundlers can see and include it when
      // the developer has it installed. @ts-ignore because it is an OPTIONAL
      // peer dependency: this package must compile whether or not it is there,
      // and the catch below is the whole point.
      // @ts-ignore
      const mod = await import('socket.io-client');
      return (mod as any).io || (mod as any).default;
    } catch { /* not installed — try the script-tag route below */ }
    if (isBrowser()) {
      await new Promise<void>((resolve, reject) => {
        const s = document.createElement('script');
        s.src = `${this.transport.baseUrl}/socket.io/socket.io.js`;
        s.async = true;
        s.onload = () => resolve();
        s.onerror = () => reject(new Error('script load failed'));
        document.head.appendChild(s);
      });
      if (g.io) return g.io;
    }
    throw new Error('socket.io-client unavailable');
  }

  private async connect(): Promise<any> {
    if (this.socket) return this.socket;
    if (this.connecting) return this.connecting;
    this.connecting = (async () => {
      const io = await this.loadIO();
      const socket = io(`${this.transport.baseUrl}/v1`, {
        transports: ['websocket', 'polling'],
        auth: { key: this.transport.key, userToken: this.transport.userToken },
      });
      socket.on('connect', () => {
        for (const id of this.subscribed) socket.emit('subscribe', id);
      });
      // Socket.IO retries a failed connection forever, which is right for a
      // flaky network and wrong for a rejected credential — that one will never
      // start working, and silently never firing an event is the hardest kind
      // of bug to find. Stop, and say what was wrong.
      socket.on('connect_error', (err: any) => {
        const reason = String(err?.message || err || '');
        const fatal: Record<string, string> = {
          invalid_api_key: 'Realtime rejected the API key. Check the key is correct and has not been revoked in the Alline Dev console.',
          invalid_user_token: 'Realtime rejected the user token. Mint a fresh one from your server — tokens expire after an hour by default.',
          service_disabled: 'Realtime needs the messages service enabled for this project (Project → Services).',
        };
        if (!fatal[reason]) return;                 // transient — let it retry
        try { socket.disconnect(); } catch { /* already down */ }
        this.socket = null;
        this.connecting = null;
        const e = new AllineError({ type: reason === 'service_disabled' ? 'service_disabled' : 'authentication_error', code: reason, message: fatal[reason] });
        if (this.handlers.has('error')) this.fire('error', e);
        else if (typeof console !== 'undefined') console.warn(`[alline] ${e.message}`);
      });
      for (const evt of ['message', 'message.updated', 'message.deleted', 'conversation.created', 'notification', 'user.updated']) {
        socket.on(evt, (payload: any) => this.fire(evt, payload));
      }
      this.socket = socket;
      return socket;
    })();
    try {
      return await this.connecting;
    } catch (e) {
      this.connecting = null;
      this.degraded = true;
      // Polling keeps `.on("message")` working. It is slower and noisier, so
      // say so once rather than pretending the connection is live.
      if (typeof console !== 'undefined') {
        console.warn('[alline] Realtime unavailable, falling back to polling. Install socket.io-client for live events.');
      }
      for (const id of this.subscribed) this.startPolling(id);
      return null;
    }
  }

  private fire(event: string, payload: any) {
    const set = this.handlers.get(event);
    if (!set) return;
    for (const h of set) { try { h(payload); } catch (e) { console.error('[alline] handler threw:', e); } }
  }

  /** Scoped listener: fires only for one conversation. */
  onConversation(conversationId: string, event: string, handler: (p: any) => void): () => void {
    const wrapped = (p: any) => {
      if (p && p.conversationId && p.conversationId !== conversationId) return;
      if (p && p.id && event === 'conversation.created' && p.id !== conversationId) return;
      handler(p);
    };
    return this.on(event, wrapped, conversationId);
  }

  on(event: string, handler: (p: any) => void, subscribeTo?: string): () => void {
    if (!this.enabled) {
      throw new AllineError({
        type: 'invalid_request', code: 'realtime_disabled',
        message: 'Realtime is disabled on this client. Construct it with `{ realtime: true }` to receive events.',
      });
    }
    let set = this.handlers.get(event);
    if (!set) { set = new Set(); this.handlers.set(event, set); }
    set.add(handler);

    if (subscribeTo && !this.subscribed.has(subscribeTo)) {
      this.subscribed.add(subscribeTo);
      if (this.degraded) this.startPolling(subscribeTo);
    }
    // Registering an error handler must not itself open a connection —
    // otherwise `onError` before `on("message")` would connect early.
    if (event !== 'error') {
      void this.connect().then(s => { if (s && subscribeTo) s.emit('subscribe', subscribeTo); });
    }

    return () => {
      set!.delete(handler);
      if (set!.size === 0) this.handlers.delete(event);
    };
  }

  private startPolling(conversationId: string) {
    if (this.pollTimers.has(conversationId)) return;
    this.pollSince.set(conversationId, Date.now());
    const timer = setInterval(async () => {
      try {
        const since = this.pollSince.get(conversationId) || 0;
        const list = await this.messages().list(conversationId, { limit: 50 });
        const fresh = list.filter(m => m.createdAt > since);
        if (fresh.length) {
          this.pollSince.set(conversationId, fresh[fresh.length - 1].createdAt);
          for (const m of fresh) this.fire('message', m);
        }
      } catch { /* transient — the next tick tries again */ }
    }, 3000);
    (timer as any).unref?.();
    this.pollTimers.set(conversationId, timer);
  }

  /** Tell the server about a new user token without dropping subscriptions. */
  reauthenticate() {
    if (!this.socket) return;
    try { this.socket.auth = { key: this.transport.key, userToken: this.transport.userToken }; this.socket.disconnect().connect(); }
    catch { /* it will reconnect on its own */ }
  }

  close() {
    for (const t of this.pollTimers.values()) clearInterval(t);
    this.pollTimers.clear();
    this.handlers.clear();
    this.subscribed.clear();
    try { this.socket?.disconnect(); } catch { /* already gone */ }
    this.socket = null;
    this.connecting = null;
  }
}

// ─── alline.auth ─────────────────────────────────────────────────────────────

export class AuthService {
  constructor(private t: Transport, private rt: () => Realtime, private appId?: string) {}

  /**
   * SERVER-SIDE. Exchange your own identity for an Alline user token that your
   * client may hold. Call this from your backend after you've authenticated
   * the person however you already do, then send the token to the browser.
   */
  async createToken(params: {
    userId: string;
    displayName?: string;
    avatarUrl?: string;
    email?: string;
    metadata?: Record<string, unknown>;
    expiresInSeconds?: number;
  }): Promise<{ token: string; expiresAt: number; user: AllineUser }> {
    return this.t.request('/auth/tokens', { method: 'POST', body: params, requiresSecret: true });
  }

  /** Browser-side: start a session with no account. Must be enabled on the project. */
  async signInAnonymously(params: { displayName?: string } = {}): Promise<{ token: string; expiresAt: number; user: AllineUser }> {
    const out = await this.t.request<{ token: string; expiresAt: number; user: AllineUser }>('/auth/anonymous', { method: 'POST', body: params });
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
  async signInWithAlline(opts: { redirectUri?: string; state?: string } = {}): Promise<never> {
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
    return new Promise<never>(() => {});
  }

  /**
   * Finish a "Sign in with Alline" redirect, if this page load is one.
   *
   * Returns null when there is no code in the URL, so it is safe to call
   * unconditionally on every load. On success the token is adopted and the
   * query string is cleaned — a code left in the address bar ends up in
   * history, bookmarks and `Referer` headers.
   */
  async completeSignIn(): Promise<{ user: AllineUser; token: string } | null> {
    if (!isBrowser()) return null;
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
    if (!code) return null;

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
  async exchangeCode(code: string, codeVerifier?: string): Promise<{ token: string; expiresAt: number; user: AllineUser }> {
    return this.t.request('/auth/exchange', { method: 'POST', body: { code, codeVerifier } });
  }

  /** Adopt a token minted by your server. Every later call acts as that user. */
  setToken(token: string | null): void {
    this.t.userToken = token;
    this.rt().reauthenticate();
  }

  get token(): string | null { return this.t.userToken; }

  /** The user this client is currently acting as. */
  async me(): Promise<AllineUser> {
    const out = await this.t.request<{ user: AllineUser }>('/auth/me');
    return out.user;
  }

  /** Drop the local token. Tokens are stateless, so this is a client-side act;
   *  to invalidate outstanding tokens everywhere, rotate the project's signing
   *  secret in the Alline Dev console. */
  signOut(): void { this.setToken(null); }
}

// ─── alline.users ────────────────────────────────────────────────────────────

export class UsersService {
  constructor(private t: Transport) {}

  /** SERVER-SIDE. List the project's users. */
  async list(params: { limit?: number; q?: string } = {}): Promise<{ data: AllineUser[]; total: number }> {
    return this.t.request('/users', { query: params, requiresSecret: true });
  }

  async get(id: string): Promise<AllineUser> {
    const out = await this.t.request<{ user: AllineUser }>(`/users/${encodeURIComponent(id)}`);
    return out.user;
  }

  /** The user this client acts as. Same as `alline.auth.me()`. */
  async me(): Promise<AllineUser> { return this.get('me'); }

  async update(id: string, patch: Partial<Pick<AllineUser, 'displayName' | 'avatarUrl' | 'email' | 'metadata'>>): Promise<AllineUser> {
    const out = await this.t.request<{ user: AllineUser }>(`/users/${encodeURIComponent(id)}`, { method: 'PATCH', body: patch });
    return out.user;
  }

  /** SERVER-SIDE. Deletes the user; their messages remain attributed to the id. */
  async delete(id: string): Promise<void> {
    await this.t.request(`/users/${encodeURIComponent(id)}`, { method: 'DELETE', requiresSecret: true });
  }
}

// ─── alline.messages ─────────────────────────────────────────────────────────

/**
 * A live handle on one conversation: send, page back through history, and
 * listen. This is what `createConversation` resolves to, so the common case
 * reads as one flow instead of three ids passed between calls.
 */
export class Conversation {
  readonly id: string;
  readonly participants: string[];
  readonly name: string | null;
  readonly metadata: Record<string, unknown>;
  readonly createdAt: number;
  updatedAt: number;
  lastMessage: AllineConversation['lastMessage'];

  constructor(raw: AllineConversation, private t: Transport, private rt: () => Realtime) {
    this.id = raw.id;
    this.participants = raw.participants;
    this.name = raw.name;
    this.metadata = raw.metadata;
    this.createdAt = raw.createdAt;
    this.updatedAt = raw.updatedAt;
    this.lastMessage = raw.lastMessage;
  }

  /** `send("Hello!")` or `send({ text, attachments, metadata })`. */
  async send(input: string | { text?: string; attachments?: AllineMessage['attachments']; senderId?: string; metadata?: Record<string, unknown> }): Promise<AllineMessage> {
    const body = typeof input === 'string' ? { text: input } : input;
    const out = await this.t.request<{ message: AllineMessage }>(
      `/messages/conversations/${encodeURIComponent(this.id)}/messages`,
      { method: 'POST', body },
    );
    this.lastMessage = { id: out.message.id, text: out.message.text, senderId: out.message.senderId, createdAt: out.message.createdAt };
    this.updatedAt = out.message.createdAt;
    return out.message;
  }

  /** Newest `limit` messages in render order (oldest first). */
  async messages(params: { limit?: number; before?: number } = {}): Promise<AllineMessage[]> {
    const out = await this.t.request<{ data: AllineMessage[]; nextCursor: number | null }>(
      `/messages/conversations/${encodeURIComponent(this.id)}/messages`, { query: params },
    );
    return out.data;
  }

  /** `on("message" | "message.updated" | "message.deleted" | "typing", fn)`.
   *  Returns an unsubscribe function. */
  on(event: 'message' | 'message.updated' | 'message.deleted' | 'typing', handler: (payload: any) => void): () => void {
    return this.rt().onConversation(this.id, event, handler);
  }

  async typing(): Promise<void> {
    const s = (this.rt() as any).socket;
    try { s?.emit('typing', this.id); } catch { /* not connected — typing is best-effort */ }
  }
}

export class MessagesService {
  constructor(private t: Transport, private rt: () => Realtime) {}

  /**
   * Create (or find) a conversation. Two participants with no name resolves to
   * the existing thread if there is one, so a retry or a double-click doesn't
   * fork the conversation.
   */
  async createConversation(params: { participants: string[]; name?: string; metadata?: Record<string, unknown> }): Promise<Conversation> {
    const out = await this.t.request<{ conversation: AllineConversation }>('/messages/conversations', { method: 'POST', body: params });
    return new Conversation(out.conversation, this.t, this.rt);
  }

  async getConversation(id: string): Promise<Conversation> {
    const out = await this.t.request<{ conversation: AllineConversation }>(`/messages/conversations/${encodeURIComponent(id)}`);
    return new Conversation(out.conversation, this.t, this.rt);
  }

  async listConversations(params: { userId?: string; limit?: number } = {}): Promise<Conversation[]> {
    const out = await this.t.request<{ data: AllineConversation[] }>('/messages/conversations', { query: params });
    return out.data.map(c => new Conversation(c, this.t, this.rt));
  }

  async list(conversationId: string, params: { limit?: number; before?: number } = {}): Promise<AllineMessage[]> {
    const out = await this.t.request<{ data: AllineMessage[] }>(
      `/messages/conversations/${encodeURIComponent(conversationId)}/messages`, { query: params },
    );
    return out.data;
  }

  async send(conversationId: string, input: string | { text?: string; senderId?: string; attachments?: AllineMessage['attachments']; metadata?: Record<string, unknown> }): Promise<AllineMessage> {
    const body = typeof input === 'string' ? { text: input } : input;
    const out = await this.t.request<{ message: AllineMessage }>(
      `/messages/conversations/${encodeURIComponent(conversationId)}/messages`, { method: 'POST', body },
    );
    return out.message;
  }

  async edit(messageId: string, text: string): Promise<AllineMessage> {
    const out = await this.t.request<{ message: AllineMessage }>(`/messages/messages/${encodeURIComponent(messageId)}`, { method: 'PATCH', body: { text } });
    return out.message;
  }

  async delete(messageId: string): Promise<void> {
    await this.t.request(`/messages/messages/${encodeURIComponent(messageId)}`, { method: 'DELETE' });
  }

  /** Every message in every conversation this client can see. */
  on(event: 'message' | 'message.updated' | 'message.deleted' | 'conversation.created', handler: (payload: any) => void): () => void {
    return this.rt().on(event, handler);
  }
}

// ─── alline.storage ──────────────────────────────────────────────────────────

export class StorageService {
  constructor(private t: Transport) {}

  /**
   * Upload a File/Blob (browser), a Buffer/Uint8Array (Node), or a base64 or
   * data: string. Returns a URL your app can use directly — public files carry
   * an unguessable token so an `<img src>` works with no headers.
   */
  async upload(input: {
    data: Blob | ArrayBuffer | Uint8Array | string;
    name?: string;
    mime?: string;
    visibility?: 'private' | 'public';
  }): Promise<AllineFile> {
    const { base64, mime, name } = await toBase64(input.data, input.mime, input.name);
    const out = await this.t.request<{ file: AllineFile }>('/storage/files', {
      method: 'POST',
      body: { data: base64, name: input.name || name, mime: input.mime || mime, visibility: input.visibility || 'private' },
    });
    return out.file;
  }

  async list(params: { limit?: number } = {}): Promise<AllineFile[]> {
    const out = await this.t.request<{ data: AllineFile[] }>('/storage/files', { query: params });
    return out.data;
  }

  /** The bytes. In a browser prefer `file.url` — this pulls the whole file into memory. */
  async download(id: string): Promise<ArrayBuffer> {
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
  async link(id: string, expiresInSeconds = 900): Promise<{ url: string; expiresAt: number }> {
    return this.t.request(`/storage/files/${encodeURIComponent(id)}/link`, {
      method: 'POST', body: { expiresInSeconds },
    });
  }

  async delete(id: string): Promise<void> {
    await this.t.request(`/storage/files/${encodeURIComponent(id)}`, { method: 'DELETE' });
  }
}

async function toBase64(data: Blob | ArrayBuffer | Uint8Array | string, mime?: string, name?: string): Promise<{ base64: string; mime: string; name: string }> {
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
    return { base64: bytesToBase64(new Uint8Array(buf)), mime: mime || data.type || 'application/octet-stream', name: name || (data as any).name || 'file' };
  }
  const bytes = data instanceof Uint8Array ? data : new Uint8Array(data as ArrayBuffer);
  return { base64: bytesToBase64(bytes), mime: mime || 'application/octet-stream', name: name || 'file' };
}

function bytesToBase64(bytes: Uint8Array): string {
  const B: any = (globalThis as any).Buffer;
  if (B) return B.from(bytes).toString('base64');
  // Chunked so a large file doesn't blow the argument limit of String.fromCharCode.
  let bin = '';
  const CHUNK = 0x8000;
  for (let i = 0; i < bytes.length; i += CHUNK) {
    bin += String.fromCharCode.apply(null, Array.from(bytes.subarray(i, i + CHUNK)) as any);
  }
  return btoa(bin);
}

// ─── alline.database ─────────────────────────────────────────────────────────

/** A typed handle on one collection. */
export class Collection<T = Record<string, unknown>> {
  constructor(private t: Transport, readonly name: string) {}

  async create(data: T): Promise<AllineDocument<T>> {
    const out = await this.t.request<{ document: AllineDocument<T> }>(`/database/${encodeURIComponent(this.name)}`, { method: 'POST', body: { data } });
    return out.document;
  }
  async get(id: string): Promise<AllineDocument<T>> {
    const out = await this.t.request<{ document: AllineDocument<T> }>(`/database/${encodeURIComponent(this.name)}/${encodeURIComponent(id)}`);
    return out.document;
  }
  /**
   * Find documents.
   *
   *   tasks.list({ where: { done: false } })
   *   tasks.list({ where: { priority: { gte: 3 } }, orderBy: 'priority' })
   *   tasks.list({ where: { tag: { in: ['red', 'blue'] } } })
   */
  async list(params: AllineQuery = {}): Promise<AllineDocument<T>[]> {
    const out = await this.page(params);
    return out.data;
  }

  /** Same as list(), but with the paging information alongside. */
  async page(params: AllineQuery = {}): Promise<{ data: AllineDocument<T>[]; total: number; hasMore: boolean; nextOffset: number | null }> {
    return this.t.request(`/database/${encodeURIComponent(this.name)}`, { query: params as Record<string, unknown> });
  }

  /** How many match, without transferring them. */
  async count(params: Pick<AllineQuery, 'where'> = {}): Promise<number> {
    const out = await this.t.request<{ count: number }>(`/database/${encodeURIComponent(this.name)}/count`, { query: params as Record<string, unknown> });
    return out.count;
  }

  /** The first match, or null. */
  async findOne(params: AllineQuery = {}): Promise<AllineDocument<T> | null> {
    const out = await this.list({ ...params, limit: 1 });
    return out[0] || null;
  }
  async update(id: string, patch: Partial<T>): Promise<AllineDocument<T>> {
    const out = await this.t.request<{ document: AllineDocument<T> }>(`/database/${encodeURIComponent(this.name)}/${encodeURIComponent(id)}`, { method: 'PATCH', body: { data: patch } });
    return out.document;
  }
  async delete(id: string): Promise<void> {
    await this.t.request(`/database/${encodeURIComponent(this.name)}/${encodeURIComponent(id)}`, { method: 'DELETE' });
  }
}

export class DatabaseService {
  constructor(private t: Transport) {}
  /** `alline.database.collection<Task>("tasks")` */
  collection<T = Record<string, unknown>>(name: string): Collection<T> {
    return new Collection<T>(this.t, name);
  }
}

// ─── alline.notifications ────────────────────────────────────────────────────

export class NotificationsService {
  constructor(private t: Transport, private rt: () => Realtime) {}

  /** Register this device so it can be reached when the app is closed. */
  async registerDevice(params: { token: string; platform?: 'ios' | 'android' | 'web' | string }): Promise<void> {
    await this.t.request('/notifications/tokens', { method: 'POST', body: params });
  }

  /** Stop pushing to this device — sign-out, or push turned off in-app. */
  async unregisterDevice(token: string): Promise<{ removed: boolean }> {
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
  async send(params: {
    to: string | string[];
    title?: string;
    body?: string;
    data?: Record<string, unknown>;
  }): Promise<{
    recipients: number;
    deliveredRealtime: number;
    pushed: number;
    offlineNoDevice: number;
    failed: number;
    unknownUsers: number;
    staleTokensRemoved: number;
    pushConfigured: boolean;
    note?: string;
  }> {
    return this.t.request('/notifications/send', { method: 'POST', body: params, requiresSecret: true });
  }

  /** SERVER-SIDE. Which devices a user can be reached on. Tokens are redacted. */
  async devices(userId?: string): Promise<{ pushConfigured: boolean; data: { userId: string; platform: string; createdAt: number; token: string }[] }> {
    return this.t.request('/notifications/devices', { query: { userId }, requiresSecret: true });
  }

  /** Notifications arriving at this client while it is connected. */
  on(handler: (n: { title: string; body: string; data: Record<string, unknown>; at: number }) => void): () => void {
    return this.rt().on('notification', handler);
  }
}

// ─── The client ──────────────────────────────────────────────────────────────

export class Alline {
  readonly auth: AuthService;
  readonly users: UsersService;
  readonly messages: MessagesService;
  readonly storage: StorageService;
  readonly database: DatabaseService;
  readonly notifications: NotificationsService;

  private transport: Transport;
  private realtime: Realtime;

  constructor(options: AllineOptions) {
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
  get userToken(): string | null { return this.transport.userToken; }

  /**
   * Realtime problems that are not attached to any one call — a rejected key,
   * an expired user token, a service switched off. Without a handler these are
   * warned to the console; with one, they are yours to surface in the UI.
   */
  onError(handler: (error: AllineError) => void): () => void {
    return (this.realtime as any).on('error', handler);
  }

  /** Close realtime and flush anything buffered. Call on unmount/shutdown. */
  async close(): Promise<void> {
    this.realtime.close();
  }
}

export default Alline;
