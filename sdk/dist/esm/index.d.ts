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
    onRateLimit?: (info: {
        retryAfterSeconds: number;
        attempt: number;
    }) => void;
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
    attachments: {
        fileId: string;
        url: string;
        mime: string;
        name: string;
    }[];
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
    lastMessage: {
        id: string;
        text: string;
        senderId: string;
        createdAt: number;
    } | null;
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
    [field: string]: string | number | boolean | null | {
        eq?: unknown;
        ne?: unknown;
        gt?: unknown;
        gte?: unknown;
        lt?: unknown;
        lte?: unknown;
        /** Comma-joined, or an array. */
        in?: string | unknown[];
        nin?: string | unknown[];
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
export type AllineErrorType = 'authentication_error' | 'permission_error' | 'invalid_request' | 'not_found' | 'rate_limit_error' | 'quota_error' | 'service_disabled' | 'conflict' | 'server_error' | 'network_error';
/**
 * Every failure the SDK raises is one of these. `type` is stable and safe to
 * branch on; `message` is written to be read by a person in a terminal.
 */
export declare class AllineError extends Error {
    readonly type: AllineErrorType;
    readonly code: string;
    readonly status: number;
    readonly docs?: string;
    readonly retryAfterSeconds?: number;
    constructor(init: {
        type: AllineErrorType;
        code: string;
        message: string;
        status?: number;
        docs?: string;
        retryAfterSeconds?: number;
    });
}
interface RequestOptions {
    method?: 'GET' | 'POST' | 'PATCH' | 'DELETE' | 'PUT';
    body?: unknown;
    query?: Record<string, unknown>;
    /** Send with the secret key even if a publishable one is configured. */
    requiresSecret?: boolean;
    signal?: AbortSignal;
}
declare class Transport {
    private opts;
    userToken: string | null;
    private readonly f;
    constructor(opts: AllineOptions);
    get baseUrl(): string;
    get key(): string;
    request<T>(path: string, opts?: RequestOptions): Promise<T>;
}
/**
 * Realtime uses Socket.IO. The client is loaded lazily and from wherever it can
 * be found — a bundler dependency, or a script tag pointed at the Alline host —
 * so `@alline/sdk` works in a build pipeline and in a plain `<script>` page
 * alike. If neither is available the SDK falls back to polling rather than
 * silently never firing an event.
 */
declare class Realtime {
    private transport;
    private enabled;
    private messages;
    private socket;
    private connecting;
    private handlers;
    private subscribed;
    private pollTimers;
    private pollSince;
    /** Set once we know realtime is unavailable, so we stop trying. */
    private degraded;
    constructor(transport: Transport, enabled: boolean, messages: () => MessagesService);
    private loadIO;
    private connect;
    private fire;
    /** Scoped listener: fires only for one conversation. */
    onConversation(conversationId: string, event: string, handler: (p: any) => void): () => void;
    on(event: string, handler: (p: any) => void, subscribeTo?: string): () => void;
    private startPolling;
    /** Tell the server about a new user token without dropping subscriptions. */
    reauthenticate(): void;
    close(): void;
}
export declare class AuthService {
    private t;
    private rt;
    private appId?;
    constructor(t: Transport, rt: () => Realtime, appId?: string | undefined);
    /**
     * SERVER-SIDE. Exchange your own identity for an Alline user token that your
     * client may hold. Call this from your backend after you've authenticated
     * the person however you already do, then send the token to the browser.
     */
    createToken(params: {
        userId: string;
        displayName?: string;
        avatarUrl?: string;
        email?: string;
        metadata?: Record<string, unknown>;
        expiresInSeconds?: number;
    }): Promise<{
        token: string;
        expiresAt: number;
        user: AllineUser;
    }>;
    /** Browser-side: start a session with no account. Must be enabled on the project. */
    signInAnonymously(params?: {
        displayName?: string;
    }): Promise<{
        token: string;
        expiresAt: number;
        user: AllineUser;
    }>;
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
    signInWithAlline(opts?: {
        redirectUri?: string;
        state?: string;
    }): Promise<never>;
    /**
     * Finish a "Sign in with Alline" redirect, if this page load is one.
     *
     * Returns null when there is no code in the URL, so it is safe to call
     * unconditionally on every load. On success the token is adopted and the
     * query string is cleaned — a code left in the address bar ends up in
     * history, bookmarks and `Referer` headers.
     */
    completeSignIn(): Promise<{
        user: AllineUser;
        token: string;
    } | null>;
    /** Redeem an authorization code. From a server, pass no verifier. */
    exchangeCode(code: string, codeVerifier?: string): Promise<{
        token: string;
        expiresAt: number;
        user: AllineUser;
    }>;
    /** Adopt a token minted by your server. Every later call acts as that user. */
    setToken(token: string | null): void;
    get token(): string | null;
    /** The user this client is currently acting as. */
    me(): Promise<AllineUser>;
    /** Drop the local token. Tokens are stateless, so this is a client-side act;
     *  to invalidate outstanding tokens everywhere, rotate the project's signing
     *  secret in the Alline Dev console. */
    signOut(): void;
}
export declare class UsersService {
    private t;
    constructor(t: Transport);
    /** SERVER-SIDE. List the project's users. */
    list(params?: {
        limit?: number;
        q?: string;
    }): Promise<{
        data: AllineUser[];
        total: number;
    }>;
    get(id: string): Promise<AllineUser>;
    /** The user this client acts as. Same as `alline.auth.me()`. */
    me(): Promise<AllineUser>;
    update(id: string, patch: Partial<Pick<AllineUser, 'displayName' | 'avatarUrl' | 'email' | 'metadata'>>): Promise<AllineUser>;
    /** SERVER-SIDE. Deletes the user; their messages remain attributed to the id. */
    delete(id: string): Promise<void>;
}
/**
 * A live handle on one conversation: send, page back through history, and
 * listen. This is what `createConversation` resolves to, so the common case
 * reads as one flow instead of three ids passed between calls.
 */
export declare class Conversation {
    private t;
    private rt;
    readonly id: string;
    readonly participants: string[];
    readonly name: string | null;
    readonly metadata: Record<string, unknown>;
    readonly createdAt: number;
    updatedAt: number;
    lastMessage: AllineConversation['lastMessage'];
    constructor(raw: AllineConversation, t: Transport, rt: () => Realtime);
    /** `send("Hello!")` or `send({ text, attachments, metadata })`. */
    send(input: string | {
        text?: string;
        attachments?: AllineMessage['attachments'];
        senderId?: string;
        metadata?: Record<string, unknown>;
    }): Promise<AllineMessage>;
    /** Newest `limit` messages in render order (oldest first). */
    messages(params?: {
        limit?: number;
        before?: number;
    }): Promise<AllineMessage[]>;
    /** `on("message" | "message.updated" | "message.deleted" | "typing", fn)`.
     *  Returns an unsubscribe function. */
    on(event: 'message' | 'message.updated' | 'message.deleted' | 'typing', handler: (payload: any) => void): () => void;
    typing(): Promise<void>;
}
export declare class MessagesService {
    private t;
    private rt;
    constructor(t: Transport, rt: () => Realtime);
    /**
     * Create (or find) a conversation. Two participants with no name resolves to
     * the existing thread if there is one, so a retry or a double-click doesn't
     * fork the conversation.
     */
    createConversation(params: {
        participants: string[];
        name?: string;
        metadata?: Record<string, unknown>;
    }): Promise<Conversation>;
    getConversation(id: string): Promise<Conversation>;
    listConversations(params?: {
        userId?: string;
        limit?: number;
    }): Promise<Conversation[]>;
    list(conversationId: string, params?: {
        limit?: number;
        before?: number;
    }): Promise<AllineMessage[]>;
    send(conversationId: string, input: string | {
        text?: string;
        senderId?: string;
        attachments?: AllineMessage['attachments'];
        metadata?: Record<string, unknown>;
    }): Promise<AllineMessage>;
    edit(messageId: string, text: string): Promise<AllineMessage>;
    delete(messageId: string): Promise<void>;
    /** Every message in every conversation this client can see. */
    on(event: 'message' | 'message.updated' | 'message.deleted' | 'conversation.created', handler: (payload: any) => void): () => void;
}
export declare class StorageService {
    private t;
    constructor(t: Transport);
    /**
     * Upload a File/Blob (browser), a Buffer/Uint8Array (Node), or a base64 or
     * data: string. Returns a URL your app can use directly — public files carry
     * an unguessable token so an `<img src>` works with no headers.
     */
    upload(input: {
        data: Blob | ArrayBuffer | Uint8Array | string;
        name?: string;
        mime?: string;
        visibility?: 'private' | 'public';
    }): Promise<AllineFile>;
    list(params?: {
        limit?: number;
    }): Promise<AllineFile[]>;
    /** The bytes. In a browser prefer `file.url` — this pulls the whole file into memory. */
    download(id: string): Promise<ArrayBuffer>;
    /**
     * A URL that works for a while and then stops.
     *
     * Hand this to a browser instead of an API key: it is good for
     * `expiresInSeconds` (default 15 minutes, max 7 days) and only for this one
     * file. Rotating the project's signing secret invalidates every link at once.
     */
    link(id: string, expiresInSeconds?: number): Promise<{
        url: string;
        expiresAt: number;
    }>;
    delete(id: string): Promise<void>;
}
/** A typed handle on one collection. */
export declare class Collection<T = Record<string, unknown>> {
    private t;
    readonly name: string;
    constructor(t: Transport, name: string);
    create(data: T): Promise<AllineDocument<T>>;
    get(id: string): Promise<AllineDocument<T>>;
    /**
     * Find documents.
     *
     *   tasks.list({ where: { done: false } })
     *   tasks.list({ where: { priority: { gte: 3 } }, orderBy: 'priority' })
     *   tasks.list({ where: { tag: { in: ['red', 'blue'] } } })
     */
    list(params?: AllineQuery): Promise<AllineDocument<T>[]>;
    /** Same as list(), but with the paging information alongside. */
    page(params?: AllineQuery): Promise<{
        data: AllineDocument<T>[];
        total: number;
        hasMore: boolean;
        nextOffset: number | null;
    }>;
    /** How many match, without transferring them. */
    count(params?: Pick<AllineQuery, 'where'>): Promise<number>;
    /** The first match, or null. */
    findOne(params?: AllineQuery): Promise<AllineDocument<T> | null>;
    update(id: string, patch: Partial<T>): Promise<AllineDocument<T>>;
    delete(id: string): Promise<void>;
}
export declare class DatabaseService {
    private t;
    constructor(t: Transport);
    /** `alline.database.collection<Task>("tasks")` */
    collection<T = Record<string, unknown>>(name: string): Collection<T>;
}
export declare class NotificationsService {
    private t;
    private rt;
    constructor(t: Transport, rt: () => Realtime);
    /** Register this device so it can be reached when the app is closed. */
    registerDevice(params: {
        token: string;
        platform?: 'ios' | 'android' | 'web' | string;
    }): Promise<void>;
    /** Stop pushing to this device — sign-out, or push turned off in-app. */
    unregisterDevice(token: string): Promise<{
        removed: boolean;
    }>;
    /**
     * SERVER-SIDE. Send to one or many of your users.
     *
     * Connected clients get it over the realtime channel immediately. Everyone
     * else is pushed to their registered devices via your Firebase project, if
     * you have configured one. The result says which happened for how many —
     * `failed` and `offlineNoDevice` are reported rather than folded into
     * "sent", because a notification nobody received is not a success.
     */
    send(params: {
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
    }>;
    /** SERVER-SIDE. Which devices a user can be reached on. Tokens are redacted. */
    devices(userId?: string): Promise<{
        pushConfigured: boolean;
        data: {
            userId: string;
            platform: string;
            createdAt: number;
            token: string;
        }[];
    }>;
    /** Notifications arriving at this client while it is connected. */
    on(handler: (n: {
        title: string;
        body: string;
        data: Record<string, unknown>;
        at: number;
    }) => void): () => void;
}
export declare class Alline {
    readonly auth: AuthService;
    readonly users: UsersService;
    readonly messages: MessagesService;
    readonly storage: StorageService;
    readonly database: DatabaseService;
    readonly notifications: NotificationsService;
    private transport;
    private realtime;
    constructor(options: AllineOptions);
    /** The user token in use, if any. */
    get userToken(): string | null;
    /**
     * Realtime problems that are not attached to any one call — a rejected key,
     * an expired user token, a service switched off. Without a handler these are
     * warned to the console; with one, they are yours to surface in the UI.
     */
    onError(handler: (error: AllineError) => void): () => void;
    /** Close realtime and flush anything buffered. Call on unmount/shutdown. */
    close(): Promise<void>;
}
export default Alline;
