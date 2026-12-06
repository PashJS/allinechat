"use strict";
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
var __importDefault = (this && this.__importDefault) || function (mod) {
    return (mod && mod.__esModule) ? mod : { "default": mod };
};
Object.defineProperty(exports, "__esModule", { value: true });
const express_1 = __importDefault(require("express"));
const http_1 = __importDefault(require("http"));
const socket_io_1 = require("socket.io");
const cors_1 = __importDefault(require("cors"));
const dotenv_1 = __importDefault(require("dotenv"));
const fs_1 = __importDefault(require("fs"));
const path_1 = __importDefault(require("path"));
const crypto_1 = __importDefault(require("crypto"));
const bcryptjs_1 = __importDefault(require("bcryptjs"));
const express_rate_limit_1 = __importStar(require("express-rate-limit"));
const guard_1 = require("./guard");
const watch_1 = require("./watch");
const watch_resolve_1 = require("./watch-resolve");
const AIS = __importStar(require("./ais"));
const E2E3 = __importStar(require("./e2e3"));
const kt_1 = require("./kt");
const WebPush = __importStar(require("./webpush"));
const events_core_1 = require("./events-core");
const dns_1 = __importDefault(require("dns"));
const fcm_1 = require("./fcm");
const billing_1 = require("./billing");
const sparks_1 = require("./sparks");
const age_1 = require("./age");
const family_1 = require("./family");
const advicestaff_1 = require("./advicestaff");
const platform_1 = require("./platform");
const devinbox_1 = require("./devinbox");
const btw_1 = require("./btw");
const bots_1 = require("./bots");
// This VPS has broken IPv6 routing: outbound connects to Google/Firebase over
// IPv6 (2001:4860:…) time out, which silently killed ALL FCM push delivery
// (messages, calls, device alerts). Prefer IPv4 for every DNS lookup so the
// Firebase Admin SDK + any other outbound HTTP resolves to a reachable address.
try {
    dns_1.default.setDefaultResultOrder('ipv4first');
}
catch { /* older node */ }
dotenv_1.default.config();
const app = (0, express_1.default)();
// Apache reverse-proxies to us on the SAME host (127.0.0.1:5000) and always
// forwards X-Forwarded-For (set by Cloudflare upstream of it). Without this,
// express-rate-limit v8 THROWS on any request carrying that header (it treats
// an untrusted X-Forwarded-For as a spoofing risk) — every authLimiter/
// generalLimiter/adviceLimiter-gated endpoint 500s. 'loopback' tells Express to
// trust X-Forwarded-For only when the immediate connection is from localhost
// (i.e., from Apache itself), which is exactly this deployment's topology, and
// makes req.ip resolve to the real visitor IP instead of always 127.0.0.1.
app.set('trust proxy', 'loopback');
// Express announces itself in a header by default. Version-fingerprinting is
// the first thing a scanner does; there is no reason to answer.
app.disable('x-powered-by');
// ── Security headers ─────────────────────────────────────────────────────────
// Deliberately NOT a Content-Security-Policy. The web app runs inline
// bootstrapping scripts and a mini-app runtime, so a CSP needs testing against
// every page before it goes anywhere near production — shipping a wrong one
// silently breaks the app for everyone. The headers below cannot break a
// working page, so they ship now; CSP is a separate, measured job.
app.use((_req, res, next) => {
    res.setHeader('X-Content-Type-Options', 'nosniff');
    res.setHeader('X-Frame-Options', 'SAMEORIGIN');
    res.setHeader('Referrer-Policy', 'strict-origin-when-cross-origin');
    // camera/microphone/display-capture stay available to OUR origin — calls and
    // screen sharing need them — while any third-party frame is denied them.
    res.setHeader('Permissions-Policy', 'camera=(self), microphone=(self), display-capture=(self), geolocation=(self), browsing-topics=()');
    // One year, but NOT includeSubDomains and NOT preload: advice./u./livekit.
    // subdomains would be committed to HTTPS-forever on the strength of an
    // assumption, and preload is close to irreversible.
    res.setHeader('Strict-Transport-Security', 'max-age=31536000');
    // The parts of a Content-Security-Policy that restrict NOTHING the app
    // relies on (it still runs inline scripts, so script-src waits for a
    // measured rollout): no plugins, no <base> injection re-pointing relative
    // script URLs, no framing by other sites.
    res.setHeader('Content-Security-Policy', "object-src 'none'; base-uri 'self'; frame-ancestors 'self'");
    next();
});
// ── Edge guard ───────────────────────────────────────────────────────────────
// Mounted FIRST, ahead of every route, static mount and body parser, so a
// blocked address costs one string comparison and nothing else.
const guard = (0, guard_1.createGuard)({
    file: path_1.default.join(process.cwd(), 'data', 'blocked.json'),
    // The app's own resolver — CF-Connecting-IP first, then X-Forwarded-For, then
    // the socket. Using req.ip here would ban Apache. Structural, because the
    // Socket.IO handshake hands over a bare IncomingMessage, not an Express req.
    clientIp: (req) => ipFromHeaders(req.headers, (req.socket && req.socket.remoteAddress) || ''),
    // Who a request is signed in as. Two jobs: a signed-in request is judged only
    // by tripwires and the sweep (a valid token already proves it is ours), and
    // a ban records the account — that is how "why did X's phone get locked
    // out?" gets an answer. A map lookup, so cheap enough to run per request.
    identify: (req) => {
        const h = req.headers.authorization || '';
        const tok = h.startsWith('Bearer ') ? h.slice(7) : (getCookie(req, AUTH_COOKIE) || '');
        const rec = tok ? lookupToken(tok) : null;
        return rec && rec.username ? rec.username : null;
    },
    // Anything in GUARD_ALLOW (comma-separated) can never be blocked. Put your
    // own address here before testing the tripwires against production.
    allow: (process.env.GUARD_ALLOW || '').split(',').map((s) => s.trim()).filter(Boolean),
    log: (m) => console.warn(m),
    onBan: (rec) => securityAlertForBan(rec),
});
// ── Security alerts: AIS reaching a human ────────────────────────────────────
// Scanners get banned hundreds of times a day; paging anyone for each one
// would be muted inside a week, and then the alert that mattered would be
// muted with it. So a push goes out only for things that mean something got
// THROUGH or someone is aiming at us specifically:
//   • AIS critical events — a process spawn blocked, shipped code changed or
//     withheld, the integrity manifest tampered with, an encryption downgrade
//     or key substitution;
//   • a ban on a SIGNED-IN account (a real or stolen account probing);
//   • an attack wave — far more bans in an hour than the background noise.
// Recipients: AIS_ALERT_USERS in .env (comma-separated usernames). Each
// reason is throttled, so a storm arrives as one alert, not fifty.
const ALERT_USERS = (process.env.AIS_ALERT_USERS || '')
    .split(',').map((s) => s.trim().toLowerCase()).filter(Boolean);
const ALERT_THROTTLE_MS = 10 * 60 * 1000;
const aisFilesPending = new Set();
let aisFilesTimer = null;
const WAVE_BANS_PER_HOUR = 150;
const alertLast = new Map();
const recentBans = [];
function securityAlert(key, title, text) {
    const now = Date.now();
    if (now - (alertLast.get(key) || 0) < ALERT_THROTTLE_MS)
        return;
    alertLast.set(key, now);
    console.warn(`[AIS alert] ${title}: ${text}`);
    for (const u of ALERT_USERS) {
        try {
            // 'event' with kind 'security': the installed Android app already shows
            // this as a notice, and browsers get it over Web Push.
            pushToUser(u, { type: 'event', sender: title, text: text.slice(0, 400), extra: { kind: 'security' } });
        }
        catch { /* an alert must never take anything down */ }
    }
}
function securityAlertForBan(rec) {
    const now = Date.now();
    recentBans.push(now);
    while (recentBans.length && now - recentBans[0] > 60 * 60 * 1000)
        recentBans.shift();
    if (recentBans.length >= WAVE_BANS_PER_HOUR) {
        securityAlert('wave', 'AIS: attack wave', `${recentBans.length} addresses banned in the last hour — far above normal. Latest: ${rec.code} (${rec.rule}).`);
    }
    if (rec.user) {
        securityAlert('acct:' + rec.user, 'AIS: account banned', `@${rec.user} was banned while signed in (${rec.code}): ${rec.reason}. ` +
            `Either that account is probing the server, or its session was stolen.`);
    }
}
// ── Alline Immune System ─────────────────────────────────────────────────────
// Armed here, before any route exists, so the execution guard is in place from
// the earliest possible moment in the process's life.
AIS.start({
    root: process.cwd(),
    dataDir: path_1.default.join(process.cwd(), 'data'),
    // AIS_ENFORCE=0 downgrades the execution guard to alert-only. Enforcing is
    // the default: this service has no legitimate reason to spawn a process.
    enforce: process.env.AIS_ENFORCE !== '0',
    onEvent: (e) => {
        if (e.severity !== 'critical')
            return;
        // A scan reports changed/added files one by one; send ONE notification
        // listing them (a deploy that touched six files was six pushes).
        if (e.file && (e.kind === 'file-changed' || e.kind === 'file-added')) {
            aisFilesPending.add((e.kind === 'file-added' ? 'new ' : '') + e.file);
            if (!aisFilesTimer) {
                aisFilesTimer = setTimeout(() => {
                    const list = Array.from(aisFilesPending).sort();
                    aisFilesPending.clear();
                    aisFilesTimer = null;
                    securityAlert('ais:files:' + list.join('|'), 'AIS: ' + list.length + (list.length === 1 ? ' file' : ' files') + ' changed outside a deploy', list.slice(0, 6).join(', ') + (list.length > 6 ? ` and ${list.length - 6} more` : ''));
                }, 5000);
                aisFilesTimer.unref();
            }
            return;
        }
        const where = e.file ? ` (${e.file})` : e.user ? ` (@${e.user})` : '';
        securityAlert('ais:' + e.kind + ':' + (e.file || e.user || ''), 'AIS: ' + e.kind.replace(/-/g, ' '), e.detail + where);
    },
});
// Visitors tab: note what an open page load goes on to do (see noteVisitorActivity).
// Before the guard on purpose, so a probe the guard refuses still counts against
// the visit that made it.
app.use((req, res, next) => {
    try {
        if (req.method === 'POST' && req.path === '/v/screen') {
            noteVisitScreen(req.headers, req.socket.remoteAddress || '', req.query);
            res.status(204).end();
            return;
        }
        if (req.method === 'GET' && VISIT_PAGE_PATHS.has(req.path)) {
            // Ask Chromium browsers for the phone's model and the OS version (they
            // stopped putting either in the agent string). They send it on the
            // page's own follow-up requests, which credit it to the visit. Safari
            // and Firefox ignore this; nothing is asked of anyone else.
            // Also the CPU type (Apple silicon vs Intel, ARM PCs) and the exact build.
            // Only for visitors who said "Allow" in the device-details popup (consent.js).
            if (deviceConsent(req.headers)) {
                res.setHeader('Accept-CH', 'Sec-CH-UA-Model, Sec-CH-UA-Platform-Version, Sec-CH-UA-Arch, Sec-CH-UA-Bitness, Sec-CH-UA-Full-Version-List');
            }
        }
        else {
            noteVisitorActivity(req.headers, req.socket.remoteAddress || '', req.path, 'http');
        }
    }
    catch { /* never let the visit log fail a request */ }
    next();
});
app.use(guard.middleware);
// ── Force HTTPS ──────────────────────────────────────────────────────────────
// Driven by Cloudflare's `cf-visitor` header, which reports the scheme the
// BROWSER used, not the one Cloudflare used to reach us.
//
// That distinction is the whole point. The obvious check — redirect unless
// X-Forwarded-Proto is https — becomes an infinite loop the moment Cloudflare
// is set to talk to the origin over plain HTTP: the browser arrives on https,
// Cloudflare forwards as http, we bounce it to https, and round it goes.
// cf-visitor cannot lie about the browser's scheme, and Cloudflare overwrites
// any client-supplied copy.
//
// Absent header means we redirect nothing. Since the firewall now admits only
// Cloudflare, it is always present in practice, and a missing one is a reason
// to do nothing rather than to guess.
app.use((req, res, next) => {
    const cfv = req.headers['cf-visitor'];
    const raw = Array.isArray(cfv) ? cfv[0] : cfv;
    if (typeof raw === 'string' && /"scheme"\s*:\s*"http"/.test(raw)) {
        return res.redirect(301, 'https://' + req.headers.host + req.originalUrl);
    }
    next();
});
// Tell the polite crawlers what they may have. The impolite ones ignore this
// file entirely — they are the guard's problem, not robots.txt's.
app.get('/robots.txt', (_req, res) => {
    res.type('text/plain').send([
        'User-agent: *',
        'Disallow: /api/',
        'Disallow: /images/',
        'Disallow: /videos/',
        'Disallow: /audio/',
        'Disallow: /files/',
        'Disallow: /avatars/',
        'Disallow: /join/',
        'Disallow: /checkout',
        'Allow: /',
        '',
        '# Commercial link-graph crawlers: all cost, no benefit to us.',
        'User-agent: AhrefsBot',
        'Disallow: /',
        'User-agent: SemrushBot',
        'Disallow: /',
        'User-agent: MJ12bot',
        'Disallow: /',
        'User-agent: DotBot',
        'Disallow: /',
        '',
        'Sitemap: https://allinechat.com/sitemap.xml',
        '',
    ].join('\n'));
});
// The public pages, for search engines. Each page's last-modified date comes
// from its file, so the sitemap is never older or newer than what is served.
const SITEMAP_PAGES = [
    ['/', 'welcome.html', '1.0'],
    ['/plus', 'plus.html', '0.9'],
    ['/download', 'download.html', '0.9'],
    ['/security', 'security.html', '0.8'],
    ['/pricing', 'pricing.html', '0.7'],
    ['/terms', 'terms.html', '0.3'],
    ['/privacy', 'privacy.html', '0.3'],
    ['/refund', 'refund.html', '0.3'],
];
app.get('/sitemap.xml', (_req, res) => {
    const dir = path_1.default.join(process.cwd(), 'public', 'web');
    const urls = SITEMAP_PAGES.map(([loc, file, priority]) => {
        let lastmod = '';
        try {
            lastmod = fs_1.default.statSync(path_1.default.join(dir, file)).mtime.toISOString().slice(0, 10);
        }
        catch { }
        return '  <url><loc>https://allinechat.com' + loc + '</loc>' +
            (lastmod ? '<lastmod>' + lastmod + '</lastmod>' : '') +
            '<priority>' + priority + '</priority></url>';
    });
    res.type('application/xml').set('Cache-Control', 'public, max-age=3600').send('<?xml version="1.0" encoding="UTF-8"?>\n' +
        '<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n' + urls.join('\n') + '\n</urlset>\n');
});
const server = http_1.default.createServer(app);
// CORS allowlist — set ALLOWED_ORIGINS=https://app.example.com,https://other.example.com in env
const allowedOriginsRaw = process.env.ALLOWED_ORIGINS || '*';
const allowedOrigins = allowedOriginsRaw === '*' ? '*' : allowedOriginsRaw.split(',').map(s => s.trim()).filter(Boolean);
// ── LiveKit SFU (self-hosted) — powers GROUP calls. 1:1 stays on the existing
// direct-WebRTC + CallKit path. Set these in .env once the SFU is deployed:
//   LIVEKIT_URL=wss://livekit.allinechat.com   (client signaling endpoint)
//   LIVEKIT_API_KEY=...    LIVEKIT_API_SECRET=...
const LIVEKIT_URL = process.env.LIVEKIT_URL || '';
const LIVEKIT_API_KEY = process.env.LIVEKIT_API_KEY || '';
const LIVEKIT_API_SECRET = process.env.LIVEKIT_API_SECRET || '';
const livekitReady = () => !!(LIVEKIT_URL && LIVEKIT_API_KEY && LIVEKIT_API_SECRET);
// Mint a room-scoped join token. Lazy-require so a missing SDK never crashes
// boot — the endpoint just reports "not configured".
async function mintLivekitToken(identity, room) {
    if (!livekitReady())
        return null;
    try {
        // eslint-disable-next-line @typescript-eslint/no-var-requires
        const { AccessToken } = require('livekit-server-sdk');
        const at = new AccessToken(LIVEKIT_API_KEY, LIVEKIT_API_SECRET, { identity, ttl: '6h' });
        at.addGrant({ roomJoin: true, room, canPublish: true, canSubscribe: true, canPublishData: true });
        return await at.toJwt();
    }
    catch (e) {
        console.error('livekit token error:', e);
        return null;
    }
}
// A group call's room name is derived from the chat id, so membership can be
// verified server-side (no room-squatting) and everyone resolves the same room.
function groupRoomName(chatId) { return `group_${chatId}`; }
const io = new socket_io_1.Server(server, {
    cors: {
        origin: allowedOrigins,
        methods: ['GET', 'POST'],
    },
});
// Dedicated Socket.IO namespace for the public support center (advice.allinechat.com).
// Anonymous guests connect here with a signed guest token — kept OFF the main
// (authenticated) namespace so the support live-chat can never touch user data.
// Handlers are attached in the "Alline Advice" section below.
const adviceNs = io.of('/advice');
const LOG_FILE = path_1.default.join(process.cwd(), 'errorlog.txt');
// ── Alline APIs (/v1) — the standalone developer platform, see platform.ts ───
// Global developers call this from their own domains, so it needs open CORS.
// That is safe here and only here: authorization on /v1 is by API key, and a
// publishable key's own origin allowlist is enforced per-project inside
// platform.ts. Mounted BEFORE the app's cors() so an unknown developer origin
// isn't rejected by Alline's own allowlist before it reaches the API.
app.use('/v1', (0, cors_1.default)({
    origin: true,
    credentials: false,
    allowedHeaders: ['Content-Type', 'Authorization', 'X-Alline-Key', 'X-Alline-User-Token', 'X-Alline-Act-As'],
    exposedHeaders: ['X-RateLimit-Limit', 'X-RateLimit-Remaining', 'X-Quota-Limit', 'X-Quota-Remaining', 'Retry-After'],
}));
// Storage takes base64 file bodies, so /v1 needs more than the 256kb ceiling.
app.use('/v1', express_1.default.json({ limit: '8mb' }));
// The SDK as a browser ES module, so a plain HTML page with no bundler can
// `import { Alline } from "https://allinechat.com/sdk/alline.js"`. Same open
// CORS as /v1 and for the same reason — a developer's page is on their domain,
// not ours. It is public code; there is nothing here to protect.
/**
 * The SDK as a browser ES module.
 *
 * Cached by CONTENT, not by time. The bare /sdk/alline.js path is deliberately
 * short-lived and revalidated: a CDN or browser holding it for hours means a
 * fixed SDK never reaches anyone who already loaded the broken one — which is
 * exactly what happened here, an edge cache serving a build with no
 * completeSignIn() long after the real file had it.
 *
 * Callers should use the ?v=<hash> form (GET /sdk/version, or sdkUrl from
 * /v1/project): that URL changes whenever the file does, so a new build is a
 * cache miss everywhere by construction, and can then be cached hard.
 */
const SDK_DIR = path_1.default.join(process.cwd(), 'public', 'sdk');
// AIS layer 2b: web code is checked against the deploy baseline at the moment
// it is served, and a file that drifted is withheld rather than sent — see
// verifyServed() in ais.ts for why an alarm alone is not enough for this code.
// Mounted in front of every static directory that hands code to a browser.
function aisWithhold(dir) {
    const root = path_1.default.resolve(dir);
    return (req, res, next) => {
        if (req.method !== 'GET' && req.method !== 'HEAD')
            return next();
        let rel = req.path;
        try {
            rel = decodeURIComponent(rel);
        }
        catch {
            return next();
        }
        const abs = path_1.default.resolve(root, '.' + rel);
        if (!abs.startsWith(root + path_1.default.sep))
            return next(); // express.static refuses traversal itself
        if (AIS.verifyServed(abs))
            return next();
        res.set('Cache-Control', 'no-store');
        res.status(503).type('text/plain').send('Withheld: this file failed an integrity check.');
    };
}
function sdkHash() {
    try {
        const buf = fs_1.default.readFileSync(path_1.default.join(SDK_DIR, 'alline.js'));
        return crypto_1.default.createHash('sha256').update(buf).digest('hex').slice(0, 12);
    }
    catch {
        return 'dev';
    }
}
let SDK_VERSION = sdkHash();
app.use('/sdk', (0, cors_1.default)({ origin: true, credentials: false }), aisWithhold(SDK_DIR), express_1.default.static(SDK_DIR, {
    setHeaders: (res) => {
        // A versioned request names the exact bytes it wants, so it can be kept
        // forever. An unversioned one must re-check, or it goes stale invisibly.
        const versioned = /[?&]v=/.test(String(res.req?.originalUrl || ''));
        res.setHeader('Cache-Control', versioned
            ? 'public, max-age=31536000, immutable'
            : 'public, max-age=60, must-revalidate');
    },
}));
/** The current SDK build id, so a caller can build a cache-safe URL. */
app.get('/sdk/version', (0, cors_1.default)({ origin: true }), (_req, res) => {
    SDK_VERSION = sdkHash(); // a deploy replaces the file underneath us
    res.set('Cache-Control', 'no-cache');
    res.json({ version: SDK_VERSION, url: '/sdk/alline.js?v=' + SDK_VERSION });
});
app.use((0, cors_1.default)({ origin: allowedOrigins }));
// A Mini App submission carries a whole folder plus preview images, which the
// 256kb ceiling below exists precisely to keep other routes away from. Mounted
// first so it parses these requests; the global parser then skips them.
app.use('/dev/v1/apps', express_1.default.json({ limit: '12mb' }));
app.use(express_1.default.json({
    limit: '256kb',
    // Paddle webhook signatures are computed over the EXACT raw bytes — keep
    // them for /billing/ requests so billing.ts can verify `Paddle-Signature`.
    verify: (req, _res, buf) => {
        if ((req.originalUrl || req.url || '').startsWith('/billing/')) {
            req.rawBody = Buffer.from(buf);
        }
    },
}));
app.use('/avatars', express_1.default.static(path_1.default.join(process.cwd(), 'public/avatars')));
// Voice messages are stored as raw m4a files under data/audio/ and served from /audio/.
// We don't proxy through Node for playback — the file is read once on upload, written to
// disk, and a public URL is handed back to the client. The receiver MediaPlayer streams
// directly from the static endpoint.
const AUDIO_DIR = path_1.default.join(process.cwd(), 'data', 'audio');
try {
    fs_1.default.mkdirSync(AUDIO_DIR, { recursive: true });
}
catch { }
// GATED + encrypted-at-rest, same as /images. Served through serveMedia (below)
// rather than express.static so the bytes can be decrypted and the request
// authorized. serveMedia implements HTTP Range itself, which express.static was
// providing for free and which audio/video players require for seeking.
app.get('/audio/:name', (req, res) => serveMedia(req, res, AUDIO_DIR, 'audio'));
// Image messages — same pattern as audio. Stored on disk, served as static, embedded
// in the chat text payload as [IMAGE]<url>|<width>x<height>|<caption?>.
const IMAGE_DIR = path_1.default.join(process.cwd(), 'data', 'images');
try {
    fs_1.default.mkdirSync(IMAGE_DIR, { recursive: true });
}
catch { }
// GATED + encrypted-at-rest. Unlike audio/video/files below, images are served
// through a custom handler (serveImage, defined further down) that (1) decrypts
// the on-disk bytes and (2) rejects any request that can't prove it's an
// authorized client — see the "Encrypted media at rest" block for the rules.
app.get('/images/:name', (req, res) => serveImage(req, res));
// Video messages — stored on disk, served as static with proper video/* MIME so
// players (iOS AVPlayer is strict about this) can stream them. Embedded in the chat
// text payload as [VIDEO]<videoUrl>|<thumbUrl>|<width>x<height>|<caption?>.
const VIDEO_DIR = path_1.default.join(process.cwd(), 'data', 'videos');
try {
    fs_1.default.mkdirSync(VIDEO_DIR, { recursive: true });
}
catch { }
app.get('/videos/:name', (req, res) => serveMedia(req, res, VIDEO_DIR, 'video'));
// Arbitrary file attachments — stored on disk, served static. Embedded in the
// chat text payload as [FILE]<url>|<name>|<size>|<skinUrl?>|<caption?>.
const FILE_DIR = path_1.default.join(process.cwd(), 'data', 'files');
try {
    fs_1.default.mkdirSync(FILE_DIR, { recursive: true });
}
catch { }
app.get('/files/:name', (req, res) => serveMedia(req, res, FILE_DIR, 'file'));
// ─── Encrypted media at rest + gated /images delivery ─────────────────────────
// Uploaded images are AES-256-GCM encrypted on disk with a server-held key, and
// the /images route (registered above) is GATED. A request is served ONLY if it
// presents ONE of:
//   (a) a valid HMAC signature (?exp=&sig=, issued by the server), OR
//   (b) a valid session Bearer token (native clients already send this), OR
//   (c) a valid session cookie (browsers get one set automatically at auth time).
// A bare /images/<file> URL carrying none of these — pasted into a browser by
// someone not signed in, hot-linked from another site, or scraped from a leaked
// link — gets 403. Set MEDIA_ENFORCE=0 to fail-open during a client-rebuild
// grace window. The server still sees plaintext on upload, so the 18+
// classifier keeps working; encryption only protects the bytes at rest.
const MEDIA_ENFORCE = process.env.MEDIA_ENFORCE !== '0';
const MEDIA_MAGIC = Buffer.from('ALLENC1\n'); // 8 bytes — marks an encrypted file
const MEDIA_SIGN_TTL_MS = Number(process.env.MEDIA_SIGN_TTL_MS || 24 * 60 * 60 * 1000);
const MEDIA_COOKIE = 'alline_media';
// Browser session cookies (Phase 4 web hardening). The auth token moves out of
// JS-readable localStorage into an httpOnly cookie so XSS can't exfiltrate it;
// a companion non-httpOnly CSRF token is echoed back in an X-CSRF header
// (double-submit) since the auth cookie now auto-sends.
const AUTH_COOKIE = 'alline_auth';
const CSRF_COOKIE = 'alline_csrf';
const _cookieDomain = process.env.COOKIE_DOMAIN || undefined;
function setAuthCookies(res, token) {
    try {
        res.cookie(AUTH_COOKIE, token, {
            httpOnly: true, secure: true, sameSite: 'strict',
            maxAge: 90 * 24 * 60 * 60 * 1000, path: '/', domain: _cookieDomain,
        });
        // CSRF token: readable by JS (not httpOnly) so the SPA can echo it.
        res.cookie(CSRF_COOKIE, crypto_1.default.randomBytes(16).toString('hex'), {
            httpOnly: false, secure: true, sameSite: 'strict',
            maxAge: 90 * 24 * 60 * 60 * 1000, path: '/', domain: _cookieDomain,
        });
    }
    catch { }
}
// Account switching on the web. The page never sees a session token: an
// httpOnly cookie holds a random key, the server keeps the list of the
// browser's sessions under a hash of that key, and does the swap itself.
// (The list used to be the cookie, but a browser's cookie stops at ~4 KB,
// about 60 sessions, and rides on every request, images included.)
const JAR_COOKIE = 'alline_accounts';
const JAR_MAX = 100;
const JAR_FILE = 'account-jars.json';
let jarStore = null;
function jars() {
    if (!jarStore) {
        const all = readJsonOrBackup(path_1.default.join(dataDir, JAR_FILE), []);
        // A browser that went away leaves a list of dead sessions; drop those.
        jarStore = new Map(all.filter(([, t]) => Array.isArray(t) && t.some((x) => !!lookupToken(x))));
    }
    return jarStore;
}
function saveJars() {
    try {
        writeJsonAtomic(path_1.default.join(dataDir, JAR_FILE), Array.from(jars().entries()));
    }
    catch (e) {
        console.error('saveJars', e);
    }
}
const jarId = (key) => crypto_1.default.createHash('sha256').update(key).digest('hex');
/** The old cookie was the list itself: dot-joined 64-hex tokens. */
const isLegacyJar = (raw) => raw.includes('.') || /^[0-9a-f]{64}$/i.test(raw);
function jarTokens(req) {
    const raw = getCookie(req, JAR_COOKIE) || '';
    if (!raw)
        return [];
    if (isLegacyJar(raw))
        return raw.split('.');
    return jars().get(jarId(raw)) || [];
}
/** How many accounts this account may keep on one device: set by its Plus plan. */
function accountLimit(lc) {
    const plan = billing.planOf(lc);
    return plan ? billing_1.PLUS_PLANS[plan].accounts : billing_1.FREE_ACCOUNTS;
}
function jarEntries(req) {
    const seen = new Set();
    const out = [];
    for (const token of jarTokens(req)) {
        const rec = token ? lookupToken(token) : null;
        const lc = String(rec?.username || '').toLowerCase();
        if (!lc || seen.has(lc) || activeBan(rec.username))
            continue;
        seen.add(lc);
        out.push({ token, rec });
    }
    return out;
}
function writeJar(req, res, tokens) {
    const raw = getCookie(req, JAR_COOKIE) || '';
    const key = raw && !isLegacyJar(raw) ? raw : crypto_1.default.randomBytes(32).toString('base64url');
    jars().set(jarId(key), tokens.slice(-JAR_MAX));
    saveJars();
    res.cookie(JAR_COOKIE, key, {
        httpOnly: true, secure: true, sameSite: 'strict',
        maxAge: 90 * 24 * 60 * 60 * 1000, path: '/', domain: _cookieDomain,
    });
}
function clearJar(req, res) {
    const raw = getCookie(req, JAR_COOKIE) || '';
    if (raw && !isLegacyJar(raw) && jars().delete(jarId(raw)))
        saveJars();
    try {
        res.clearCookie(JAR_COOKIE, { path: '/', domain: _cookieDomain });
    }
    catch { }
}
/** Keep a token in the jar. `start` seeds it; a plain login has no jar and adds nothing. */
function rememberAccount(req, res, token, start = false) {
    const list = jarEntries(req);
    if (!list.length && !start)
        return;
    const lc = String(lookupToken(token)?.username || '').toLowerCase();
    writeJar(req, res, [...list.filter((e) => String(e.rec.username).toLowerCase() !== lc).map((e) => e.token), token]);
}
function clearAuthCookies(res) {
    try {
        res.clearCookie(AUTH_COOKIE, { path: '/', domain: _cookieDomain });
        res.clearCookie(CSRF_COOKIE, { path: '/', domain: _cookieDomain });
    }
    catch { }
}
const _mediaKey = (() => {
    const keyPath = path_1.default.join(process.cwd(), 'data', 'media.key');
    try {
        const k = Buffer.from(fs_1.default.readFileSync(keyPath, 'utf8').trim(), 'base64');
        if (k.length === 32)
            return k;
    }
    catch { }
    const k = crypto_1.default.randomBytes(32);
    try {
        fs_1.default.writeFileSync(keyPath, k.toString('base64'), { mode: 0o600 });
    }
    catch (e) {
        console.error('media.key write failed', e);
    }
    return k;
})();
const MEDIA_ENC_KEY = crypto_1.default.createHash('sha256').update(Buffer.concat([_mediaKey, Buffer.from('enc')])).digest();
const MEDIA_SIGN_KEY = crypto_1.default.createHash('sha256').update(Buffer.concat([_mediaKey, Buffer.from('sign')])).digest();
const MEDIA_MIME = {
    jpg: 'image/jpeg', jpeg: 'image/jpeg', png: 'image/png', webp: 'image/webp', gif: 'image/gif',
};
function encryptMedia(plain) {
    const iv = crypto_1.default.randomBytes(12);
    const c = crypto_1.default.createCipheriv('aes-256-gcm', MEDIA_ENC_KEY, iv);
    const ct = Buffer.concat([c.update(plain), c.final()]);
    const tag = c.getAuthTag();
    return Buffer.concat([MEDIA_MAGIC, iv, tag, ct]); // magic(8)|iv(12)|tag(16)|ciphertext
}
function isEncryptedMedia(buf) {
    return buf.length >= MEDIA_MAGIC.length && buf.subarray(0, MEDIA_MAGIC.length).equals(MEDIA_MAGIC);
}
function decryptMedia(buf) {
    const off = MEDIA_MAGIC.length;
    const iv = buf.subarray(off, off + 12);
    const tag = buf.subarray(off + 12, off + 28);
    const ct = buf.subarray(off + 28);
    const d = crypto_1.default.createDecipheriv('aes-256-gcm', MEDIA_ENC_KEY, iv);
    d.setAuthTag(tag);
    return Buffer.concat([d.update(ct), d.final()]);
}
// Read an image, transparently decrypting if written encrypted. Files uploaded
// before encryption shipped are plaintext and returned as-is (smooth migration).
function readImageFile(filePath) {
    const raw = fs_1.default.readFileSync(filePath);
    return isEncryptedMedia(raw) ? decryptMedia(raw) : raw;
}
function mediaSig(name, exp) {
    return crypto_1.default.createHmac('sha256', MEDIA_SIGN_KEY).update(`${name}.${exp}`).digest('hex');
}
// A relative, time-limited signed URL for an /images/<name> path. Non-image
// URLs (/videos, /audio, absolute http) pass through untouched, so this is safe
// to apply blindly to any media field.
function signImageUrl(publicUrl, ttlMs = MEDIA_SIGN_TTL_MS) {
    if (typeof publicUrl !== 'string')
        return publicUrl;
    // Covers every gated media prefix. The signature is over the bare filename,
    // so a name is not transferable between directories.
    const m = /^\/(images|audio|videos|files)\/([A-Za-z0-9._-]+)$/.exec(publicUrl);
    if (!m)
        return publicUrl;
    const exp = Date.now() + ttlMs;
    return `/${m[1]}/${m[2]}?exp=${exp}&sig=${mediaSig(m[2], exp)}`;
}
// Public surfaces (profile card, invite unfurl) hand out long-lived signatures
// so anonymous viewers — who have no session cookie or Bearer — can still load
// intentionally-public avatars/posts/stories. This content is public by design;
// the signature is just the mechanism to pass the uniform /images gate.
const MEDIA_PUBLIC_TTL_MS = Number(process.env.MEDIA_PUBLIC_TTL_MS || 30 * 24 * 60 * 60 * 1000);
const pubImg = (u) => (typeof u === 'string' && u ? signImageUrl(u, MEDIA_PUBLIC_TTL_MS) : u);
function parseCookieHeader(raw, name) {
    if (!raw)
        return undefined;
    for (const part of raw.split(';')) {
        const i = part.indexOf('=');
        if (i < 0)
            continue;
        if (part.slice(0, i).trim() === name)
            return decodeURIComponent(part.slice(i + 1).trim());
    }
    return undefined;
}
function getCookie(req, name) {
    return parseCookieHeader(req.headers.cookie, name);
}
// Set the media-delivery cookie so browser <img> loads (which can't send an
// Authorization header) authenticate automatically. httpOnly + Secure + Lax:
// never readable by JS, and never sent on cross-site subresource loads — that
// last property is what makes hot-linking from another site 403.
function setMediaCookie(res, token) {
    try {
        res.cookie(MEDIA_COOKIE, token, {
            httpOnly: true, secure: true, sameSite: 'lax',
            maxAge: 30 * 24 * 60 * 60 * 1000, path: '/',
        });
    }
    catch { }
}
function imageRequestAuthorized(req) {
    // (a) HMAC signature
    const sig = typeof req.query.sig === 'string' ? req.query.sig : '';
    const expRaw = typeof req.query.exp === 'string' ? req.query.exp : '';
    if (sig && expRaw) {
        const exp = Number(expRaw);
        if (Number.isFinite(exp) && exp > Date.now()) {
            const good = mediaSig(req.params.name, exp);
            const a = Buffer.from(good), b = Buffer.from(sig);
            if (a.length === b.length && crypto_1.default.timingSafeEqual(a, b))
                return true;
        }
    }
    // (b) Bearer header (native clients)
    const header = req.headers.authorization || '';
    const bearer = header.startsWith('Bearer ') ? header.slice(7) : '';
    if (bearer && lookupToken(bearer))
        return true;
    // (c) session cookie (browsers)
    const cookieTok = getCookie(req, MEDIA_COOKIE);
    if (cookieTok && lookupToken(cookieTok))
        return true;
    return false;
}
function serveImage(req, res) {
    const name = req.params.name;
    if (!/^[A-Za-z0-9._-]+$/.test(name) || name.includes('..'))
        return res.status(404).end();
    if (MEDIA_ENFORCE && !imageRequestAuthorized(req))
        return res.status(403).json({ error: 'Forbidden' });
    let buf;
    try {
        buf = readImageFile(path_1.default.join(IMAGE_DIR, name));
    }
    catch {
        return res.status(404).end();
    } // ENOENT or GCM auth failure → 404, don't leak
    const ext = (name.split('.').pop() || '').toLowerCase();
    res.setHeader('Content-Type', MEDIA_MIME[ext] || 'application/octet-stream');
    res.setHeader('Cache-Control', 'private, max-age=2592000');
    res.setHeader('X-Content-Type-Options', 'nosniff');
    res.end(buf);
}
// ─── Gated delivery for audio / video / file attachments ──────────────────────
// Images were encrypted + gated first; these three were left as plain
// express.static, i.e. unencrypted on disk and fetchable by anyone holding the
// URL, forever, with no session. This closes that gap using the same key,
// signature scheme and authorization rules.
//
// Two differences from serveImage:
//   1. HTTP Range support. express.static handled ranges for free; audio and
//      video players (ExoPlayer, AVPlayer, <video>) need them to seek, and iOS
//      refuses to play a media response that ignores Range outright.
//   2. A separate enforcement flag. Existing clients embed bare /audio/<id>
//      URLs with no signature, so turning the gate on before every client is
//      rebuilt would break playback everywhere. Encryption of NEW uploads and
//      transparent decryption ship immediately; the 403 gate stays dark until
//      MEDIA_AV_ENFORCE=1. Old plaintext files keep working throughout.
const MEDIA_AV_ENFORCE = process.env.MEDIA_AV_ENFORCE === '1';
const AV_MIME = {
    m4a: 'audio/mp4', mp3: 'audio/mpeg', ogg: 'audio/ogg', opus: 'audio/opus', wav: 'audio/wav',
    mp4: 'video/mp4', mov: 'video/quicktime', webm: 'video/webm', mkv: 'video/x-matroska',
};
function serveMedia(req, res, dir, kind) {
    const name = req.params.name;
    if (!/^[A-Za-z0-9._-]+$/.test(name) || name.includes('..'))
        return res.status(404).end();
    if (MEDIA_AV_ENFORCE && !imageRequestAuthorized(req)) {
        return res.status(403).json({ error: 'Forbidden' });
    }
    let buf;
    try {
        buf = readImageFile(path_1.default.join(dir, name));
    }
    catch {
        return res.status(404).end();
    } // ENOENT or GCM auth failure → 404, don't leak
    const ext = (name.split('.').pop() || '').toLowerCase();
    const type = AV_MIME[ext] || (kind === 'file' ? 'application/octet-stream' : 'application/octet-stream');
    res.setHeader('Content-Type', type);
    res.setHeader('X-Content-Type-Options', 'nosniff');
    res.setHeader('Cache-Control', 'private, max-age=604800');
    res.setHeader('Accept-Ranges', 'bytes');
    // Attachments download rather than render inline, so a booby-trapped file
    // can't execute in the origin's context.
    if (kind === 'file')
        res.setHeader('Content-Disposition', 'attachment');
    // Range: bytes=START-[END] — the only form players actually send.
    const range = req.headers.range;
    const m = range ? /^bytes=(\d*)-(\d*)$/.exec(String(range).trim()) : null;
    if (m) {
        const total = buf.length;
        let start = m[1] ? parseInt(m[1], 10) : NaN;
        let end = m[2] ? parseInt(m[2], 10) : NaN;
        if (Number.isNaN(start)) { // suffix form: bytes=-500 → last 500
            const len = Number.isNaN(end) ? 0 : end;
            start = Math.max(0, total - len);
            end = total - 1;
        }
        else if (Number.isNaN(end)) {
            end = total - 1;
        }
        if (start >= total || start > end) {
            res.status(416).setHeader('Content-Range', `bytes */${total}`);
            return res.end();
        }
        end = Math.min(end, total - 1);
        res.status(206);
        res.setHeader('Content-Range', `bytes ${start}-${end}/${total}`);
        res.setHeader('Content-Length', String(end - start + 1));
        return res.end(buf.subarray(start, end + 1));
    }
    res.setHeader('Content-Length', String(buf.length));
    res.end(buf);
}
// Sanitized request log — never write request bodies (they may contain passwords/tokens)
app.use((req, _res, next) => {
    const logEntry = `[${new Date().toISOString()}] ${req.method} ${req.url}\n`;
    try {
        fs_1.default.appendFile(LOG_FILE, logEntry, () => { });
    }
    catch { }
    console.log(logEntry.trim());
    next();
});
// ─── Web app (login + minimal home) ───────────────────────────────────────────
// A small static front-end lives in public/web. We serve its assets statically
// and control the "/" and "/login" routes explicitly so the client can redirect
// to /login when there's no saved session. All API calls from the web app are
// same-origin (relative URLs), so no extra CORS config is needed.
const WEB_DIR = path_1.default.join(process.cwd(), 'public', 'web');
// Changes on every process start (i.e. every deploy / pm2 restart). It's
// injected into the HTML's asset URLs as ?v=BUILD_ID so browsers and Cloudflare
// fetch the new CSS/JS immediately instead of serving a stale cached copy.
const BUILD_ID = Date.now().toString();
// ── Approved Mini Apps in Discover ───────────────────────────────────────────
// The store catalog is the built-in apps (public/web/miniapps/index.json, made
// by miniapps/sync-web.js) PLUS everything Alline Advice has approved. Merged
// here at request time rather than written into that file, so approving an app
// in the panel puts it in Discover immediately and un-approving takes it back
// out — with no build step and nothing to keep in sync.
//
// Mounted before express.static so these paths win over the generated files.
function approvedSubmissions() {
    const out = [];
    for (const [, apps] of loadDevSubmissions()) {
        (apps || []).forEach((a) => {
            if (a.status === 'approved')
                out.push(a);
            // An update is in review (or was sent back): the approved version stays live.
            else if (a.live)
                out.push({ ...a, ...a.live, status: 'approved' });
        });
    }
    return out;
}
/** Store slug for a submission — stable, and safe in a URL. */
function submissionSlug(a) {
    return String(a.appId || a.id).toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
}
app.get('/miniapps/index.json', (_req, res) => {
    let builtIn = [];
    try {
        const raw = fs_1.default.readFileSync(path_1.default.join(WEB_DIR, 'miniapps', 'index.json'), 'utf-8');
        const j = JSON.parse(raw);
        builtIn = Array.isArray(j.apps) ? j.apps : [];
    }
    catch { /* no built-ins is fine — the store is then just approved apps */ }
    // Unlisted apps keep working for people who have them; they just are not offered.
    const submitted = approvedSubmissions().filter((a) => !a.unlisted).map((a) => ({
        id: a.appId,
        slug: submissionSlug(a),
        name: a.name,
        tagline: a.description.split('\n')[0].slice(0, 80),
        description: a.description,
        category: a.category,
        version: a.version,
        icon: a.icon ? `/miniapps/icons/${submissionSlug(a)}.jpg` : null,
        rating: a.rating,
        ratingCount: a.ratingCount,
    }));
    // A submitted app with the same id as a built-in replaces it: the reviewed
    // version is the current one.
    const ids = new Set(submitted.map((a) => a.id));
    res.set('Cache-Control', 'no-cache');
    res.json({ apps: builtIn.filter((a) => !ids.has(a.id)).concat(submitted) });
});
/**
 * An approved app's icon, as an actual image.
 *
 * It is stored as a data URL (that is what the browser uploads), but handing
 * that back inside the catalog made every client carry base64 in its JSON and
 * left Android blank — its image loader takes URLs, not data URIs. Decoded once
 * here instead.
 */
app.get('/miniapps/icons/:file', (req, res, next) => {
    const slug = String(req.params.file || '').replace(/\.(jpg|jpeg|png)$/i, '');
    const found = findApprovedBySlug(slug);
    const m = found && /^data:(image\/[a-z+]+);base64,(.+)$/i.exec(found.icon || '');
    if (!m)
        return next();
    res.set('Content-Type', m[1]);
    res.set('Cache-Control', 'public, max-age=300');
    return res.send(Buffer.from(m[2], 'base64'));
});
/** Manifest + bundle for an approved submission, by slug. */
function findApprovedBySlug(slug) {
    return approvedSubmissions().find((a) => submissionSlug(a) === slug) || null;
}
app.get('/miniapps/apps/:file', (req, res, next) => {
    const file = String(req.params.file || '');
    const m = /^(.+)\.(js|json)$/.exec(file);
    if (!m)
        return next();
    const found = findApprovedBySlug(m[1]);
    if (!found)
        return next(); // a built-in — let express.static serve it
    // Fetching the bundle IS running the app, so this is the one launch signal
    // that needs no client change to be true. Only the code file counts; the
    // manifest is fetched by listings that never run anything.
    if (m[2] === 'js')
        bumpMetric(found.appId, 'opens');
    res.set('Cache-Control', 'no-cache');
    if (m[2] === 'json') {
        const manifestFile = found.files.find((f) => /(^|\/)alline\.json$/.test(f.path));
        let manifest = {};
        try {
            manifest = JSON.parse(manifestFile?.text || '{}');
        }
        catch { /* keep {} */ }
        return res.type('application/json').send(JSON.stringify({
            ...manifest,
            id: found.appId,
            name: found.name,
            version: found.version,
            description: found.description,
            category: found.category,
        }));
    }
    // Submissions made before `bundle` was stored still have their source, so the
    // entry is recovered from it rather than serving an empty file — an app in the
    // store that opens blank is worse than one that never appeared.
    let code = found.bundle || '';
    if (!code) {
        let entryName = 'app.js';
        try {
            const mf = found.files.find((f) => /(^|\/)alline\.json$/.test(f.path));
            entryName = JSON.parse(mf?.text || '{}').entry || 'app.js';
        }
        catch { /* keep the default */ }
        code = found.files.find((f) => f.path.endsWith(entryName))?.text || '';
    }
    return res.type('application/javascript').send(code);
});
// developer.allinechat.com/miniapps is a portal page, but public/web/miniapps is
// the web client's runtime folder — express.static below would answer it with a
// 301 to "/miniapps/". On the developer host only, the page wins.
app.use((req, res, next) => {
    if (req.path !== '/miniapps' || (req.method !== 'GET' && req.method !== 'HEAD'))
        return next();
    if (!/^(developer|dev)\.allinechat\.com$/i.test(req.hostname))
        return next();
    return sendDevShell(res, next);
});
/** The developer portal's shell. Every portal route renders it; its JS decides
 *  which view to draw from the path, so a reload stays where it was. */
function sendDevShell(res, next) {
    const full = path_1.default.join(process.cwd(), 'public', 'dev', 'index.html');
    if (!fs_1.default.existsSync(full))
        return next();
    const html = fs_1.default.readFileSync(full, 'utf-8').replace(/__V__/g, BUILD_ID);
    res.set('Cache-Control', 'no-cache, no-store, must-revalidate');
    return res.type('html').send(html);
}
app.use(aisWithhold(WEB_DIR));
app.use(express_1.default.static(WEB_DIR, { index: false }));
// Subresource Integrity for the scripts that hold the web client's
// cryptography. The browser refuses to run any of them whose bytes differ from
// the hash in the page — so a copy altered in a cache or at the edge can't run.
// (It can't defend against this server itself — that is what the public
// witness's record of these hashes is for.) Hashed per file, cached by mtime.
const SRI_SCRIPTS = ['forge.min.js', 'mlkem.js', 'e2e3.js', 'e2e3-client.js', 'e2e.js'];
const sriCache = new Map();
function sriFor(file) {
    try {
        const full = path_1.default.join(WEB_DIR, file);
        const st = fs_1.default.statSync(full);
        const hit = sriCache.get(file);
        if (hit && hit.mtimeMs === st.mtimeMs)
            return hit.hash;
        const hash = 'sha384-' + crypto_1.default.createHash('sha384').update(fs_1.default.readFileSync(full)).digest('base64');
        sriCache.set(file, { mtimeMs: st.mtimeMs, hash });
        return hash;
    }
    catch {
        return null;
    }
}
function withIntegrity(html) {
    let out = html;
    for (const f of SRI_SCRIPTS) {
        const h = sriFor(f);
        if (!h)
            continue;
        const re = new RegExp('<script src="/' + f.replace(/[.]/g, '\\.') + '(\\?v=[^"]*)?"></script>', 'g');
        out = out.replace(re, (m) => m.replace('"></script>', '" integrity="' + h + '"></script>'));
    }
    return out;
}
// Visitors tab: the device-details popup, on every page. It asks once; only
// after "Allow" does the page send its screen size (iPhones, Macs, Windows PCs —
// the only way to narrow down an iPhone or tell MacBooks apart), and only then
// does the server ask for or keep the browser's device hints. See consent.js.
const VISIT_CONSENT_TAG = '<script defer src="/consent.js?v=__V__"></script>';
function sendWebPage(file, res, fallback) {
    const full = path_1.default.join(WEB_DIR, file);
    if (!fs_1.default.existsSync(full))
        return fallback();
    // The page itself is web code too: a tampered app.html could load anything.
    if (!AIS.verifyServed(full)) {
        res.set('Cache-Control', 'no-store');
        return res.status(503).type('text/plain').send('Withheld: this page failed an integrity check.');
    }
    // Stamp the build id into asset URLs and never cache the HTML itself, so the
    // freshly-versioned asset links always take effect.
    const html = withIntegrity(fs_1.default.readFileSync(full, 'utf-8').replace('</head>', VISIT_CONSENT_TAG + '</head>').replace(/__V__/g, BUILD_ID));
    res.set('Cache-Control', 'no-cache, no-store, must-revalidate');
    res.type('html').send(html);
}
// ── Public-profile subdomain: u.allinechat.com/<username> ────────────────────
// Apache proxies this host to us with ProxyPreserveHost On, so req.hostname is
// the real 'u.allinechat.com'. Static assets + /api + media already ran above
// (express.static etc.), so anything still unmatched here is either the bare
// root (→ send people to the main app) or a /<username> profile request.
const PROFILE_HOST = 'u.allinechat.com';
app.use((req, res, next) => {
    if (req.hostname !== PROFILE_HOST || (req.method !== 'GET' && req.method !== 'HEAD'))
        return next();
    const p = req.path;
    if (p === '/' || p === '')
        return res.redirect(302, 'https://allinechat.com');
    // Let API / media / the /join landing / any real file fall through to their
    // handlers (the group-invite page is served by app.get('/join/:code')).
    if (/^\/(api|join|images|videos|audio|files|avatars|apk)\//.test(p))
        return next();
    if (/\.[a-z0-9]+$/i.test(p))
        return next();
    // Otherwise it's a username — serve the public profile shell (its JS reads
    // the handle from location.pathname and fetches /api/u/<handle>).
    return sendWebPage('profile.html', res, () => res.status(404).type('html').send('Profile unavailable'));
});
// ── Developer portal subdomain: developer.allinechat.com ─────────────────────
// Same arrangement as u. and advice.: Apache proxies the host here with
// ProxyPreserveHost On. Its assets live in public/dev and are served from an
// explicit path so they can never collide with the main app's.
// The portal moved from dev. to developer. on 2026-10-21. The old name is kept
// as a permanent redirect so links already out in the world (the VS Code
// extension, the SDK README, old bookmarks) still land.
const DEV_HOST = 'developer.allinechat.com';
const DEV_HOST_OLD = 'dev.allinechat.com';
const DEV_DIR = path_1.default.join(process.cwd(), 'public', 'dev');
app.use('/dev-assets', aisWithhold(DEV_DIR), express_1.default.static(DEV_DIR));
app.use((req, res, next) => {
    if (req.hostname !== DEV_HOST_OLD || (req.method !== 'GET' && req.method !== 'HEAD'))
        return next();
    if (/^\/(dev|api|v1|images|videos|audio|files|avatars|dev-assets)\//.test(req.path))
        return next();
    return res.redirect(301, 'https://' + DEV_HOST + req.originalUrl);
});
app.use((req, res, next) => {
    if (req.hostname !== DEV_HOST || (req.method !== 'GET' && req.method !== 'HEAD'))
        return next();
    const p = req.path;
    if (/^\/(dev|api|v1|images|videos|audio|files|avatars|dev-assets)\//.test(p))
        return next();
    if (/\.[a-z0-9]+$/i.test(p))
        return next();
    return sendDevShell(res, next);
});
// ── Support-center subdomain: advice.allinechat.com ──────────────────────────
// Same default-vhost trick as u.allinechat.com (Apache preserves the Host). Real
// files (advice.css/js), the /advice API, and /socket.io already ran above or
// fall through; every other GET serves the support-center shell.
const ADVICE_HOST = 'advice.allinechat.com';
app.use((req, res, next) => {
    if (req.hostname !== ADVICE_HOST || (req.method !== 'GET' && req.method !== 'HEAD'))
        return next();
    const p = req.path;
    if (/^\/(advice|api|socket\.io|images|videos|audio|files|avatars|apk)\b/.test(p))
        return next();
    if (/\.[a-z0-9]+$/i.test(p))
        return next(); // static asset already handled by express.static
    return sendWebPage('advice.html', res, () => res.status(404).type('html').send('Support unavailable'));
});
// ── Community hub subdomain: btw.allinechat.com ──────────────────────────────
// Same trick again. /btw/v1 is the API; every other page path is the hub shell,
// which routes on the client (/, /news/<id>, /betas/<id>).
const BTW_HOST = 'btw.allinechat.com';
app.use((req, res, next) => {
    if (req.hostname !== BTW_HOST || (req.method !== 'GET' && req.method !== 'HEAD'))
        return next();
    const p = req.path;
    if (/^\/(btw|api|socket\.io|images|videos|audio|files|avatars|fonts)\b/.test(p))
        return next();
    if (/\.[a-z0-9]+$/i.test(p))
        return next();
    return sendWebPage('btw.html', res, () => res.status(404).type('html').send('btw is unavailable'));
});
// ── Site visits ──────────────────────────────────────────────────────────────
// Who opened the site, for the admin panel's Visitors tab.
//
// Recorded HERE, in the routes that serve the pages, rather than by a script on
// the page. There is no beacon, no pixel, no cookie and nothing stored in the
// browser: we learn only what the web server is told by being asked for a page.
//
// What a row keeps:
//   • the account, if the visitor is signed in (they have an account with us);
//   • the page, the time, and the user agent (truncated: it is what tells a
//     crawler from a customer, and is shared by everyone on the same browser);
//   • the COUNTRY Cloudflare already resolved — never the address itself;
//   • the referring SITE (host only, never the full link), the visitor's first
//     language, and whether the request carried the headers real browsers send;
//   • a visitor key: an HMAC of address + user agent under a salt that lives
//     only in this process's memory and is replaced every day. Within one day
//     it ties a page view to what the same visitor did next (loaded the page's
//     files, opened the app); after midnight, or a restart, nobody — us
//     included — can recompute it, so two days' visits can never be linked and
//     the address can never be recovered from it.
// Every row is deleted after a week.
const VISITS_FILE = path_1.default.join(process.cwd(), 'data', 'visits.json');
const VISIT_KEEP = 2000; // newest N rows survive
const VISIT_TTL_MS = 7 * 24 * 60 * 60 * 1000; // …and only for a week
const VISIT_DEDUPE_MS = 60 * 1000;
const VISIT_ACTIVE_MS = 30 * 60 * 1000; // a visit stays open to evidence this long after its last request
const VISIT_PAGE_PATHS = new Set(['/', '/app', '/login', '/welcome', '/download', '/plus', '/security', '/pricing', '/terms', '/privacy', '/refund']);
const VISIT_FILE_EXT = /\.(css|js|mjs|woff2?|ttf|otf|svg|png|ico|jpe?g|webp|gif|wav|mp3|json|webmanifest)(\?|$)/i;
let visitLog = [];
try {
    const parsed = JSON.parse(fs_1.default.readFileSync(VISITS_FILE, 'utf8'));
    if (Array.isArray(parsed))
        visitLog = parsed;
}
catch { /* first run, or unreadable — start clean */ }
let visitSalt = crypto_1.default.randomBytes(32);
let visitSaltDay = Math.floor(Date.now() / 86400000);
/** The open visit per visitor key, so later requests can be credited to it. */
const openVisits = new Map();
function visitorKey(headers, fallbackIp) {
    const day = Math.floor(Date.now() / 86400000);
    if (day !== visitSaltDay) {
        // A new day: forget yesterday's salt, and with it every way to link to it.
        visitSalt = crypto_1.default.randomBytes(32);
        visitSaltDay = day;
        openVisits.clear();
    }
    const ua = typeof headers['user-agent'] === 'string' ? headers['user-agent'] : '';
    return crypto_1.default.createHmac('sha256', visitSalt)
        .update(ipFromHeaders(headers, fallbackIp) + '\n' + ua)
        .digest('hex').slice(0, 16);
}
function headerStr(h) {
    return (Array.isArray(h) ? h[0] : h) || '';
}
/** A client hint's value without its quotes, or '' (e.g. "SM-S721B" -> SM-S721B). */
function hintStr(h, max) {
    return headerStr(h).replace(/^\s*"|"\s*$/g, '').replace(/[^\w .+()\-]/g, '').trim().slice(0, max);
}
/**
 * Did this visitor allow device details (model, OS version, CPU, exact build,
 * screen size) in the popup? Without it none of those are asked for or kept,
 * even if the browser still sends hints it was asked for in the past.
 */
function deviceConsent(headers) {
    return parseCookieHeader(headerStr(headers['cookie']) || undefined, 'alline_dc') === '1';
}
function noteHints(row, headers) {
    if (!deviceConsent(headers))
        return;
    if (!row.model) {
        const m = hintStr(headers['sec-ch-ua-model'], 40);
        if (m)
            row.model = m;
    }
    if (!row.osv) {
        const v = hintStr(headers['sec-ch-ua-platform-version'], 20);
        if (v)
            row.osv = v;
    }
    if (!row.arch) {
        const a = hintStr(headers['sec-ch-ua-arch'], 10).toLowerCase();
        if (/^(arm|x86)$/.test(a))
            row.arch = a;
    }
    if (!row.bits) {
        const b = hintStr(headers['sec-ch-ua-bitness'], 3);
        if (b === '64' || b === '32')
            row.bits = Number(b);
    }
    if (!row.fv) {
        // The real browser's own brand wins over the shared "Chromium" one.
        let best = '';
        for (const m of headerStr(headers['sec-ch-ua-full-version-list']).slice(0, 400).matchAll(/"([^"]{1,40})"\s*;\s*v="([\d.]{1,24})"/g)) {
            if (/not.a.brand/i.test(m[1]))
                continue;
            if (!best || m[1] !== 'Chromium')
                best = m[2];
        }
        if (best)
            row.fv = best;
    }
}
/** An iPhone's screen size, added to the visit its sender has open (if any). */
function noteVisitScreen(headers, fallbackIp, q) {
    if (openVisits.size === 0 || !deviceConsent(headers) || !/iPhone|Macintosh|Windows NT/.test(headerStr(headers['user-agent'])))
        return;
    const row = openVisits.get(visitorKey(headers, fallbackIp));
    if (!row || row.scr || Date.now() - (row.last || row.at) > VISIT_ACTIVE_MS)
        return;
    const w = Number(q.w), h = Number(q.h), r = Number(q.r);
    if (!(w >= 200 && w <= 8000 && h >= 200 && h <= 8000 && r >= 0.5 && r <= 5))
        return;
    row.scr = Math.round(w) + 'x' + Math.round(h) + '@' + Number(r.toFixed(2));
    visitsDirty = true;
}
/** Credit a request to the visit its sender has open, if any. */
function noteVisitorActivity(headers, fallbackIp, reqPath, via) {
    if (openVisits.size === 0)
        return;
    const k = visitorKey(headers, fallbackIp);
    const row = openVisits.get(k);
    if (!row)
        return;
    const now = Date.now();
    if (now - (row.last || row.at) > VISIT_ACTIVE_MS) {
        openVisits.delete(k);
        return;
    }
    noteHints(row, headers);
    if (via === 'socket')
        row.app = true;
    else if (guard_1.TRIPWIRES.some((re) => re.test(reqPath)))
        row.trip = (row.trip || 0) + 1;
    else if (VISIT_FILE_EXT.test(reqPath))
        row.files = (row.files || 0) + 1;
    else
        row.api = (row.api || 0) + 1;
    row.last = now;
    visitsDirty = true;
}
let visitsDirty = false;
function recordVisit(req, page) {
    try {
        // A browser carries the httpOnly auth cookie; native clients never fetch
        // these pages. No cookie, or an expired one, simply means "someone".
        const tok = getCookie(req, AUTH_COOKIE);
        const rec = tok ? lookupToken(tok) : null;
        const user = rec && rec.username ? rec.username : null;
        const now = Date.now();
        const h = req.headers;
        const k = visitorKey(h, req.socket.remoteAddress || '');
        // Someone refreshing the page is one visit, not ten.
        for (let i = visitLog.length - 1; i >= 0; i--) {
            const v = visitLog[i];
            if (now - v.at > VISIT_DEDUPE_MS)
                break;
            if (v.page === page && (user ? v.user === user : v.k === k))
                return;
        }
        const ua = headerStr(h['user-agent']).slice(0, 180);
        const row = { at: now, user, page, ua, k, last: now };
        const c = headerStr(h['cf-ipcountry']).toUpperCase();
        if (/^[A-Z][A-Z0-9]$/.test(c) && c !== 'XX')
            row.c = c;
        const refRaw = headerStr(h['referer']);
        if (refRaw) {
            try {
                const host = new URL(refRaw).hostname.replace(/^www\./, '').toLowerCase();
                if (host && !/(^|\.)allinechat\.com$/.test(host))
                    row.ref = host.slice(0, 60);
            }
            catch { /* not a URL: say nothing */ }
        }
        const lang = /^\s*([a-z]{2,3})\b/i.exec(headerStr(h['accept-language']));
        if (lang)
            row.lang = lang[1].toLowerCase();
        let br = 0;
        if (h['sec-fetch-mode'] || h['sec-fetch-dest'])
            br |= 1;
        if (h['accept-language'])
            br |= 2;
        if (h['sec-ch-ua'])
            br |= 4;
        row.br = br;
        const brands = headerStr(h['sec-ch-ua']).slice(0, 300);
        if (brands) {
            for (const m of brands.matchAll(/"([^"]{1,40})"\s*;\s*v="(\d{1,4})"/g)) {
                if (/headless/i.test(m[1]))
                    row.hl = true;
                if (/^(Chromium|Google Chrome|HeadlessChrome)$/.test(m[1]))
                    row.chv = Number(m[2]);
            }
            const plat = hintStr(h['sec-ch-ua-platform'], 20);
            if (plat)
                row.chp = plat;
            if (headerStr(h['sec-ch-ua-mobile']).trim() === '?1')
                row.chm = true;
        }
        noteHints(row, h); // a returning Chromium visitor already sends them
        visitLog.push(row);
        openVisits.set(k, row);
        if (openVisits.size > 5000) {
            for (const [key, v] of openVisits)
                if (now - (v.last || v.at) > VISIT_ACTIVE_MS)
                    openVisits.delete(key);
        }
        const cutoff = now - VISIT_TTL_MS;
        if (visitLog.length > VISIT_KEEP || visitLog[0].at < cutoff) {
            visitLog = visitLog.filter((v) => v.at >= cutoff).slice(-VISIT_KEEP);
        }
        visitsDirty = true;
    }
    catch { /* a visit log must never be able to fail a page load */ }
}
// Batched to disk: a page view should cost a page view, not a write.
setInterval(() => {
    if (!visitsDirty)
        return;
    visitsDirty = false;
    try {
        writeJsonAtomic(VISITS_FILE, visitLog);
    }
    catch (e) {
        console.error('visits write failed:', e);
    }
}, 5000).unref();
// Root — the welcome page for visitors, the web app for anyone signed in.
// Signed in means a live httpOnly session cookie, which every web sign-in
// sets. HTML is served no-store, so Cloudflare never hands one visitor's
// answer to another.
app.get('/', (req, res) => {
    const signedIn = !!lookupToken(getCookie(req, AUTH_COOKIE) || '');
    recordVisit(req, signedIn ? 'app' : 'welcome');
    sendWebPage(signedIn ? 'index.html' : 'welcome.html', res, () => res.send('🚀 Alline Chat Backend is ALIVE on port 5000'));
});
// The web app, always. For browsers still on an older token-only session that
// has no cookie: login.js sends them here instead of the welcome page.
app.get('/app', (req, res) => {
    recordVisit(req, 'app');
    sendWebPage('index.html', res, () => res.redirect('/login'));
});
// Login / create-account page (public).
app.get('/login', (req, res) => {
    recordVisit(req, 'login');
    sendWebPage('login.html', res, () => res.redirect('/'));
});
// Paddle's default payment link. Paddle creates the transaction server-side,
// appends ?_ptxn=… and sends the buyer here; the page hands that id to
// Paddle.js, which draws the card form in its own overlay.
//
// Public and session-free on purpose: the buyer arrives from Paddle's domain,
// not from inside the app, so anything requiring a cookie would bounce them.
app.get('/checkout', (_req, res) => {
    sendWebPage('checkout.html', res, () => res.redirect('/'));
});
// ── Public marketing / legal pages ───────────────────────────────────────────
// MUST stay reachable without a session: payment providers (Paddle) review
// these during merchant verification, and consumer law requires the pricing,
// terms, refund and privacy pages to be readable before purchase.
for (const page of ['welcome', 'download', 'plus', 'security', 'pricing', 'terms', 'privacy', 'refund']) {
    app.get(`/${page}`, (req, res) => {
        recordVisit(req, page);
        sendWebPage(`${page}.html`, res, () => res.redirect('/'));
    });
}
// Aliases for the URLs reviewers, stores and customers commonly try. Merchant
// review is partly automated: a policy that exists only at an unguessed path
// reads as a policy that doesn't exist.
const PAGE_ALIASES = {
    'terms-and-conditions': 'terms', 'terms-conditions': 'terms', 'tos': 'terms', 'tc': 'terms',
    'privacy-policy': 'privacy',
    'refund-policy': 'refund', 'refunds': 'refund', 'cancellation-policy': 'refund',
    'about': 'welcome', 'home': 'welcome', 'contact': 'welcome', 'support': 'welcome',
    'plus': 'pricing', 'price': 'pricing', 'plans': 'pricing',
    'encryption': 'security', 'privacy-and-security': 'security',
    'downloads': 'download', 'get': 'download', 'apps': 'download',
};
for (const [alias, target] of Object.entries(PAGE_ALIASES)) {
    app.get(`/${alias}`, (_req, res) => res.redirect(301, `/${target}`));
}
// The URLs a person GUESSES when they want an account.
//
// None of these had a route, and the global `app.use(requireAuth)` further down
// catches everything that doesn't — so /signup answered 401 Unauthorized. Not
// 404: an authentication error, to someone who does not have an account yet and
// was trying to make one. The access log shows real GETs of /signup and
// /register, and every one of them hit that wall.
//
// 302, not the 301 above: these point at the sign-in page only because that is
// where the registration form currently lives. A permanent redirect would be
// cached in every visitor's browser and outlive the day we give sign-up a page
// of its own.
for (const alias of ['signup', 'sign-up', 'register', 'create-account', 'new-account', 'join']) {
    app.get(`/${alias}`, (_req, res) => res.redirect(302, '/login'));
}
// ─── App update distribution (public — no auth required) ──────────────────────
// Static APK hosting. Drop your latest APK at  public/apk/app-release.apk  and
// write public/apk/version.json with metadata. The mobile app polls /version on
// launch and downloads the APK from the URL it returns.
app.use('/apk', express_1.default.static(path_1.default.join(process.cwd(), 'public/apk')));
// Software Update. One feed per signing key: Android refuses an update signed
// by a different key, so debug-signed phones read `dev` and everyone else the
// stable feed (which is also what Alline 3.x, sending no channel, reads).
//
// Beta: an account that joined a beta on btw also hears about the beta build
// for its key (version-beta-dev.json / version-beta.json), when that is newer.
app.get('/version', (req, res) => {
    try {
        const dev = req.query.channel === 'dev';
        const versionFile = path_1.default.join(process.cwd(), dev ? 'public/apk/version-dev.json' : 'public/apk/version.json');
        res.set('Cache-Control', 'no-cache');
        const readFeed = (f) => {
            try {
                return fs_1.default.existsSync(f) ? JSON.parse(fs_1.default.readFileSync(f, 'utf-8')) : null;
            }
            catch {
                return null;
            }
        };
        const stable = readFeed(versionFile);
        const header = String(req.headers.authorization || '');
        const rec = header.startsWith('Bearer ') ? lookupToken(header.slice(7)) : null;
        const lc = String(rec?.username || '').toLowerCase();
        // A phone already running a build newer than this channel's normal one is
        // running a beta, so it gets newer betas too. Needed because the app's
        // update check sent no session before 4.2.1 (52) — the server could never
        // tell a beta tester asked.
        const runningCode = Number(req.query.code) || 0;
        const onBetaBuild = !!stable && runningCode > Number(stable.versionCode);
        if ((lc && btw.betasOf(lc).length) || onBetaBuild) {
            const beta = readFeed(path_1.default.join(process.cwd(), dev ? 'public/apk/version-beta-dev.json' : 'public/apk/version-beta.json'));
            if (beta && (!stable || Number(beta.versionCode) > Number(stable.versionCode)))
                return res.json(beta);
        }
        if (!stable) {
            return res.status(404).json({ error: 'No version published' });
        }
        res.json(stable);
    }
    catch (e) {
        console.error('version read failed:', e);
        res.status(500).json({ error: 'Failed to read version metadata' });
    }
});
// ─── Persistence ──────────────────────────────────────────────────────────────
const dataDir = path_1.default.join(process.cwd(), 'data');
if (!fs_1.default.existsSync(dataDir)) {
    fs_1.default.mkdirSync(dataDir, { recursive: true });
}
const USERS_FILE = path_1.default.join(dataDir, 'users.json');
const MESSAGES_FILE = path_1.default.join(dataDir, 'messages.json');
const CHATS_FILE = path_1.default.join(dataDir, 'chats.json');
const TOKENS_FILE = path_1.default.join(dataDir, 'tokens.json');
const FCM_TOKENS_FILE = path_1.default.join(dataDir, 'fcm-tokens.json');
// ── Moderation enforcement (written by the admin panel) ─────────────────────
// The admin panel writes data/admin/moderation.json (per-user mute/ban/strict/
// delete) and hardban.json (email/phone/device blocklist for re-registration).
// We read them here (cached by mtime) and enforce at login / register / socket
// connect / send. This is what makes an admin "Ban" actually take effect.
const MODERATION_FILE = path_1.default.join(dataDir, 'admin', 'moderation.json');
const HARDBAN_FILE = path_1.default.join(dataDir, 'admin', 'hardban.json');
let _modCache = { m: -1, data: {} };
let _hbCache = { m: -1, data: { byEmail: {}, byPhone: {}, byDevice: {} } };
function readModeration() {
    try {
        const st = fs_1.default.statSync(MODERATION_FILE);
        if (st.mtimeMs !== _modCache.m) {
            const j = JSON.parse(fs_1.default.readFileSync(MODERATION_FILE, 'utf8'));
            _modCache = { m: st.mtimeMs, data: (j && j.actions) || {} };
        }
    }
    catch {
        _modCache = { m: -1, data: {} };
    }
    return _modCache.data;
}
function readHardban() {
    try {
        const st = fs_1.default.statSync(HARDBAN_FILE);
        if (st.mtimeMs !== _hbCache.m) {
            const j = JSON.parse(fs_1.default.readFileSync(HARDBAN_FILE, 'utf8'));
            _hbCache = { m: st.mtimeMs, data: { byEmail: j.byEmail || {}, byPhone: j.byPhone || {}, byDevice: j.byDevice || {} } };
        }
    }
    catch {
        _hbCache = { m: -1, data: { byEmail: {}, byPhone: {}, byDevice: {} } };
    }
    return _hbCache.data;
}
// A ban/strict/delete that currently blocks access (mute doesn't block login).
function activeBan(username) {
    const rec = readModeration()[(username || '').toLowerCase()];
    if (!rec)
        return null;
    if (rec.type === 'ban' || rec.type === 'strict') {
        if (rec.expiresAt && Date.parse(rec.expiresAt) <= Date.now())
            return null; // expired
        return { type: rec.type, reason: rec.reason || '', until: rec.expiresAt || null, appealable: rec.appealable !== false };
    }
    if (rec.type === 'delete') {
        return { type: 'delete', reason: rec.reason || '', until: rec.deleteAt || null, appealable: rec.appealable !== false };
    }
    return null;
}
function activeMute(username) {
    const rec = readModeration()[(username || '').toLowerCase()];
    if (!rec || rec.type !== 'mute')
        return null;
    if (rec.expiresAt && Date.parse(rec.expiresAt) <= Date.now())
        return null;
    return { type: 'mute', reason: rec.reason || '', until: rec.expiresAt || null, appealable: rec.appealable !== false };
}
function hardbanMatch(email, phone) {
    const hb = readHardban();
    if (email && hb.byEmail[String(email).toLowerCase()])
        return true;
    if (phone && hb.byPhone[String(phone)])
        return true;
    return false;
}
// ── Mini App submissions (developer.allinechat.com) ─────────────────────────
// What a developer has sent for review, and the state of each one. Separate from
// both the published catalog and the debug apps: a submission is a thing that
// has been handed over and is waiting on a decision, which neither of those is.
const DEV_SUBMISSIONS_FILE = path_1.default.join(dataDir, 'dev-submissions.json');
function liveSnapshot(a) {
    return {
        version: a.version, name: a.name, description: a.description, category: a.category,
        icon: a.icon, bundle: a.bundle, previews: a.previews, files: a.files, changelog: a.changelog,
        approvedAt: a.reviewedAt || a.updatedAt,
    };
}
/**
 * Read the submissions file, every time.
 *
 * Deliberately NOT cached in memory: Alline Advice writes review decisions to
 * this same file from the admin process, so an in-memory copy here goes stale
 * the moment a reviewer accepts something — the developer's dashboard would
 * keep saying "Verifying" forever while the file said approved. Same
 * read → modify → atomic-write discipline both sides of support.json use.
 */
function loadDevSubmissions() {
    return new Map(readJsonOrBackup(DEV_SUBMISSIONS_FILE, []));
}
function saveDevSubmissions(map) {
    try {
        writeJsonAtomic(DEV_SUBMISSIONS_FILE, Array.from(map.entries()));
    }
    catch (e) {
        console.error('Failed to save dev submissions:', e);
    }
}
/**
 * One-time codes that carry a signed-in session from allinechat.com to
 * developer.allinechat.com.
 *
 * A separate host cannot read the main site's cookie, so something has to cross
 * the gap. That something is deliberately NOT the session token and NOT the user
 * id: a URL is copied, logged by proxies, kept in history and leaked in
 * `Referer`, so whatever appears in one must be worthless a minute later. This
 * code is single-use, expires in 90 seconds, and is exchanged for a real session
 * over POST before the address bar is even cleaned up.
 */
const devHandoffCodes = new Map();
setInterval(() => {
    const now = Date.now();
    for (const [code, rec] of devHandoffCodes)
        if (rec.expires < now)
            devHandoffCodes.delete(code);
}, 60_000).unref?.();
// ── Debug Mini Apps ─────────────────────────────────────────────────────────
// A developer's work-in-progress Mini App, pushed from the VS Code extension so
// it appears in their OWN chat list on every client. Kept apart from the public
// catalog on purpose: this code is unreviewed, unversioned and changes on every
// save, so it is stored per account, served only to that account, and shown with
// a Debug badge rather than the App badge a published app gets.
const DEBUG_APPS_FILE = path_1.default.join(dataDir, 'debug-apps.json');
const debugApps = new Map(readJsonOrBackup(DEBUG_APPS_FILE, []));
function saveDebugApps() {
    try {
        writeJsonAtomic(DEBUG_APPS_FILE, Array.from(debugApps.entries()));
    }
    catch (e) {
        console.error('Failed to save debug apps:', e);
    }
}
// Comfortably above any real Mini App bundle (the examples are single-digit KB)
// and below the 256kb express.json ceiling, so an oversized push fails with this
// message rather than the body parser's generic one.
const DEBUG_APP_MAX = 192 * 1024;
// ── Support inbox ("Alline Advice") ─────────────────────────────────────────
// One shared file with the admin panel: users open tickets / appeals / reports
// here, staff reply from the panel. Both sides read → modify → atomic-write.
const SUPPORT_FILE = path_1.default.join(dataDir, 'support.json');
// Set once createAdviceStaff() runs (see below). A holder rather than a
// straight-line dependency because `newSupportThread`/`appendGuestMessage` are
// defined here, well before the staff module is instantiated — by the time any
// HTTP request actually reaches these functions the holder is always filled.
let adviceStaffNotify = null;
function readSupport() {
    const j = readJsonOrBackup(SUPPORT_FILE, { threads: [] });
    return Array.isArray(j.threads) ? j.threads : [];
}
function writeSupport(threads) {
    writeJsonAtomic(SUPPORT_FILE, { threads });
}
// The user's own threads (newest first), lightly shaped for the client.
function supportForUser(username) {
    const u = (username || '').toLowerCase();
    return readSupport()
        .filter(t => (t.user || '').toLowerCase() === u)
        .sort((a, b) => (b.updatedAt || '').localeCompare(a.updatedAt || ''));
}
function unreadSupportCount(username) {
    return supportForUser(username).filter(t => t.unreadForUser).length;
}
// Client-safe shape: staff replies show as "Support" (never the admin's name),
// and internal read flags are dropped.
function shapeThreadForUser(t) {
    return {
        id: t.id, type: t.type, subject: t.subject, category: t.category,
        status: t.status, createdAt: t.createdAt, updatedAt: t.updatedAt,
        messages: (t.messages || []).map(m => ({
            from: m.from, author: m.from === 'staff' ? 'Support' : t.user, text: m.text, at: m.at,
        })),
    };
}
function newSupportThread(partial) {
    const now = new Date().toISOString();
    const t = {
        id: newId(), type: partial.type, user: partial.user,
        subject: (partial.subject || '').slice(0, 200) || '(no subject)',
        category: (partial.category || '').slice(0, 60),
        status: 'open', createdAt: now, updatedAt: now,
        unreadForStaff: true, unreadForUser: false,
        // Priority support (Alline Plus): staff see these first. Taken when the
        // request is opened, so it reflects the plan the person had when they asked.
        meta: partial.type === 'support' && billing.isPlus(partial.user)
            ? { ...(partial.meta || {}), priority: true }
            : (partial.meta || {}),
        messages: [{ from: 'user', author: partial.user, text: String(partial.text).slice(0, 5000), at: now }],
    };
    const all = readSupport();
    all.push(t);
    writeSupport(all);
    adviceStaffNotify?.(t);
    return t;
}
// Push a staff reply to the user live when it appears in the file. The admin
// panel writes replies out-of-process, so we watch the file and diff message
// counts we've already delivered (kept in-memory) to emit exactly the new ones.
const supportPushed = new Map(); // threadId → messageCount already pushed
function primeSupportPushed() {
    for (const t of readSupport())
        supportPushed.set(t.id, (t.messages || []).length);
}
// Deliver the LATEST message on a thread to the user/guest it belongs to, live
// over their socket. Shared by two callers: the file-watcher below (for
// replies the browser admin panel writes out-of-process) and the Alline
// Advice staff-app reply endpoint (advicestaff.ts), which calls this directly
// so a phone reply reaches the user immediately rather than waiting for the
// watcher's next tick.
function deliverLatestMessage(t) {
    const last = t.messages[t.messages.length - 1];
    if (!last || last.from !== 'staff')
        return;
    if (t.meta && t.meta.guestId) {
        // Anonymous support-center live chat → push over the /advice namespace.
        adviceNs.to(String(t.meta.guestId)).emit('advice:message', {
            from: 'staff', author: 'Alline Advice', text: last.text, at: last.at, status: t.status,
        });
    }
    else {
        io.to((t.user || '').toLowerCase()).emit('support_reply', {
            threadId: t.id, type: t.type, subject: t.subject,
            text: last.text, at: last.at, unread: unreadSupportCount(t.user),
        });
    }
}
function pushSupportReplies() {
    for (const t of readSupport()) {
        const seen = supportPushed.get(t.id) || 0;
        const now = (t.messages || []).length;
        if (now <= seen) {
            supportPushed.set(t.id, now);
            continue;
        }
        supportPushed.set(t.id, now);
        deliverLatestMessage(t);
    }
}
// ── Alline Advice: public support center (advice.allinechat.com) ──────────────
// Anonymous visitors get an HMAC-signed guest token; their live chat lands in the
// SAME support.json inbox staff use (thread type 'support', meta.guest + guestId),
// so staff answer it in the Alline Advice panel exactly like a logged-in ticket.
const ADVICE_SIGN_KEY = crypto_1.default.createHash('sha256').update(Buffer.concat([_mediaKey, Buffer.from('advice')])).digest();
function mintAdviceToken() {
    const guestId = 'g' + crypto_1.default.randomBytes(9).toString('hex'); // g + 18 hex
    const sig = crypto_1.default.createHmac('sha256', ADVICE_SIGN_KEY).update(guestId).digest('hex').slice(0, 24);
    return { guestId, token: `${guestId}.${sig}` };
}
function verifyAdviceToken(token) {
    if (typeof token !== 'string' || token.length > 80)
        return null;
    const dot = token.indexOf('.');
    if (dot < 0)
        return null;
    const guestId = token.slice(0, dot), sig = token.slice(dot + 1);
    if (!/^g[a-f0-9]{18}$/.test(guestId))
        return null;
    const good = crypto_1.default.createHmac('sha256', ADVICE_SIGN_KEY).update(guestId).digest('hex').slice(0, 24);
    if (sig.length !== good.length)
        return null;
    try {
        return crypto_1.default.timingSafeEqual(Buffer.from(sig), Buffer.from(good)) ? guestId : null;
    }
    catch {
        return null;
    }
}
// Client-safe view of a guest's live-chat thread (staff shown only as "Alline Advice").
function shapeAdviceThread(t) {
    return {
        status: t.status,
        messages: (t.messages || []).map(m => ({
            from: m.from, author: m.from === 'staff' ? 'Alline Advice' : 'You', text: m.text, at: m.at,
        })),
    };
}
// Append a guest live-chat message, creating the backing thread on first send so
// empty chats never clutter the inbox. Records the visitor's current IP on the
// thread (meta.ip) so staff can act on it from the Ban control. Returns the thread.
function appendGuestMessage(guestId, text, ip, name) {
    const all = readSupport();
    const now = new Date().toISOString();
    let t = all.find(x => x.meta && x.meta.guestId === guestId) || null;
    if (!t) {
        const nm = (name || '').slice(0, 60).trim();
        t = {
            id: newId(), type: 'support', user: nm ? `${nm} (guest)` : 'Guest',
            subject: 'Live chat', category: 'live-chat', status: 'open',
            createdAt: now, updatedAt: now, unreadForStaff: true, unreadForUser: false,
            meta: { guest: true, guestId, name: nm || undefined, ip }, messages: [],
        };
        all.push(t);
    }
    else {
        t.meta = { ...t.meta, ip }; // keep the most-recently-seen IP current
    }
    t.messages.push({ from: 'user', author: t.user, text, at: now });
    t.updatedAt = now;
    t.unreadForStaff = true;
    if (t.status === 'resolved' || t.status === 'closed')
        t.status = 'open';
    writeSupport(all);
    adviceStaffNotify?.(t);
    return t;
}
// ── Advice IP bans (admin-owned; the chat server only reads to enforce) ──────
// Staff can ban an abusive visitor's IP right from the Alline Advice panel
// ("Ban User" → Permanent IP ban / Temporary ban). Written to
// data/admin/advice-bans.json by the admin panel — mirrors the moderation.json
// / hardban.json read-only pattern used for real-account bans above.
const ADVICE_BANS_FILE = path_1.default.join(dataDir, 'admin', 'advice-bans.json');
let _advBanCache = { m: -1, data: {} };
function readAdviceBans() {
    try {
        const st = fs_1.default.statSync(ADVICE_BANS_FILE);
        if (st.mtimeMs !== _advBanCache.m) {
            const j = JSON.parse(fs_1.default.readFileSync(ADVICE_BANS_FILE, 'utf8'));
            _advBanCache = { m: st.mtimeMs, data: (j && j.banned) || {} };
        }
    }
    catch {
        _advBanCache = { m: -1, data: {} };
    }
    return _advBanCache.data;
}
function activeAdviceBan(ip) {
    if (!ip)
        return null;
    const rec = readAdviceBans()[ip];
    if (!rec)
        return null;
    if (rec.type === 'temporary' && rec.expiresAt && Date.parse(rec.expiresAt) <= Date.now())
        return null; // expired
    return { type: rec.type, reason: rec.reason || '', expiresAt: rec.expiresAt || null };
}
// The real visitor IP behind Cloudflare → Apache → Node. CF-Connecting-IP is set
// by Cloudflare on every proxied request and can't be spoofed by the client (CF
// strips/overwrites any client-supplied copy); X-Forwarded-For is the fallback
// for the (firewall-permitting) direct-to-origin case; the raw socket address is
// last resort (always 127.0.0.1 behind the Apache proxy — not useful, but safe).
function ipFromHeaders(headers, fallback) {
    const cfRaw = headers['cf-connecting-ip'];
    const cf = Array.isArray(cfRaw) ? cfRaw[0] : cfRaw;
    if (typeof cf === 'string' && cf.trim())
        return cf.trim();
    const xffRaw = headers['x-forwarded-for'];
    const xff = Array.isArray(xffRaw) ? xffRaw[0] : xffRaw;
    if (typeof xff === 'string' && xff.trim())
        return xff.split(',')[0].trim();
    return (fallback || '').replace('::ffff:', '');
}
function guestClientIp(req) {
    return ipFromHeaders(req.headers, req.socket.remoteAddress || '');
}
/**
 * Rate-limit key: the real visitor, never req.ip. Behind Cloudflare → Apache,
 * req.ip is the Cloudflare edge, so keying on it made every limiter one bucket
 * shared by everyone routed through the same edge. IPv6 is grouped by /56.
 */
function rateKey(req) {
    return (0, express_rate_limit_1.ipKeyGenerator)(guestClientIp(req));
}
// Guests connect to /advice with their token; we drop them in a room keyed by
// guestId so staff replies (see pushSupportReplies) reach exactly that visitor.
// A banned IP is refused at the handshake — it can't even open the socket.
adviceNs.use((socket, next) => {
    const h = socket.handshake;
    const guestId = verifyAdviceToken((h.auth && h.auth.token) || (h.query && h.query.token));
    if (!guestId)
        return next(new Error('unauthorized'));
    const ip = ipFromHeaders(h.headers || {}, h.address || '');
    if (activeAdviceBan(ip))
        return next(new Error('banned'));
    // Guests are anonymous by definition, so an edge-guard ban refuses them.
    if (!guard.allowSocket(ip, null))
        return next(new Error('banned'));
    socket.data.guestId = guestId;
    next();
});
adviceNs.on('connection', (socket) => {
    socket.join(String(socket.data.guestId));
});
function readJsonOrBackup(file, fallback) {
    if (!fs_1.default.existsSync(file))
        return fallback;
    try {
        const raw = fs_1.default.readFileSync(file, 'utf-8');
        if (!raw.trim())
            return fallback;
        return JSON.parse(raw);
    }
    catch (e) {
        // Don't lose data on parse error — back up the corrupt file instead of overwriting it.
        const backup = `${file}.corrupt-${Date.now()}`;
        try {
            fs_1.default.copyFileSync(file, backup);
            console.error(`Failed to parse ${file}; backed up to ${backup}:`, e);
        }
        catch (copyErr) {
            console.error(`Failed to back up corrupt ${file}:`, copyErr);
        }
        return fallback;
    }
}
function writeJsonAtomic(file, data) {
    const tmp = `${file}.tmp`;
    // 0600: these are accounts, sessions and messages. data/ sits at 0700 under
    // /root at 0700, so the directory is what actually keeps other accounts out —
    // but without an explicit mode every save quietly reset the file to the
    // umask's 0644, so any future move of the app (a service user, a different
    // path) would have silently exposed them. The chmod covers a stale .tmp left
    // by a crash, whose mode writeFileSync would otherwise keep.
    fs_1.default.writeFileSync(tmp, JSON.stringify(data, null, 2), { mode: 0o600 });
    try {
        fs_1.default.chmodSync(tmp, 0o600);
    }
    catch { /* best effort */ }
    fs_1.default.renameSync(tmp, file);
}
function loadUsers() {
    const arr = readJsonOrBackup(USERS_FILE, []);
    return new Map(arr);
}
function saveUsers() {
    try {
        writeJsonAtomic(USERS_FILE, Array.from(users.entries()));
    }
    catch (e) {
        console.error('Failed to save users:', e);
    }
}
function loadMessages() {
    return readJsonOrBackup(MESSAGES_FILE, []);
}
function saveMessages() {
    try {
        writeJsonAtomic(MESSAGES_FILE, messages);
    }
    catch (e) {
        console.error('Failed to save messages:', e);
    }
}
function loadChats() {
    return readJsonOrBackup(CHATS_FILE, []);
}
function saveChats() {
    try {
        writeJsonAtomic(CHATS_FILE, chats);
    }
    catch (e) {
        console.error('Failed to save chats:', e);
    }
}
// ── Sensitive-media classification (18+ content: nudity/porn + gore/violence) ──
// A set of media URLs classified 18+, persisted to disk. Classification runs on
// upload via transformers.js (ONNX image-classification models). The whole thing
// is FAIL-OPEN and lazy: if the dependency or models are missing/broken, uploads
// work exactly as before and nothing is flagged — the app never breaks from this.
const SENSITIVE_FILE = path_1.default.join(dataDir, 'sensitive.json');
const sensitiveMedia = new Set(readJsonOrBackup(SENSITIVE_FILE, []));
function saveSensitive() {
    try {
        writeJsonAtomic(SENSITIVE_FILE, Array.from(sensitiveMedia));
    }
    catch { }
}
const NSFW_MODEL = process.env.NSFW_MODEL || 'AdamCodd/vit-base-nsfw-detector';
// ViT fine-tuned on the "Real Life Violence Situations" set (fights/assault),
// pre-converted to ONNX for transformers.js. Its ONNX config drops id2label, so
// it emits LABEL_0 (non-violence) / LABEL_1 (violence). '' disables it.
const VIOLENCE_MODEL = process.env.VIOLENCE_MODEL || 'onnx-community/vit-base-violence-detection-ONNX';
const VIOLENCE_LABEL = (process.env.VIOLENCE_LABEL || 'LABEL_1').toLowerCase();
const NSFW_THRESHOLD = Number(process.env.NSFW_THRESHOLD || 0.7);
// High: the model is confident on real fights but noisy (~0.6-0.7) on
// out-of-distribution benign photos, so a strict cut avoids false positives.
const VIOLENCE_THRESHOLD = Number(process.env.VIOLENCE_THRESHOLD || 0.9);
let _clsInit = null;
let _nsfwPipe = null, _violencePipe = null, _clsDisabled = false;
function initClassifier() {
    if (_clsInit)
        return _clsInit;
    _clsInit = (async () => {
        try {
            // Variable specifier so tsc doesn't hard-require the module at compile time
            // (it's optional at runtime — fail-open if absent).
            const modName = '@huggingface/transformers';
            const tf = await Promise.resolve(`${modName}`).then(s => __importStar(require(s)));
            if (tf?.env) {
                tf.env.allowRemoteModels = true;
                tf.env.allowLocalModels = true;
                // Locally-exported ONNX models (e.g. the violence classifier) live here.
                tf.env.localModelPath = path_1.default.join(process.cwd(), 'models');
            }
            try {
                _nsfwPipe = await tf.pipeline('image-classification', NSFW_MODEL);
                console.log('[nsfw] loaded', NSFW_MODEL);
            }
            catch (e) {
                console.error('[nsfw] model load failed:', e?.message);
            }
            if (VIOLENCE_MODEL) {
                try {
                    _violencePipe = await tf.pipeline('image-classification', VIOLENCE_MODEL);
                    console.log('[nsfw] violence model loaded', VIOLENCE_MODEL);
                }
                catch (e) {
                    console.error('[nsfw] violence model load failed:', e?.message);
                }
            }
            if (!_nsfwPipe && !_violencePipe)
                _clsDisabled = true;
        }
        catch (e) {
            console.error('[nsfw] classifier disabled (transformers.js unavailable):', e?.message);
            _clsDisabled = true;
        }
    })();
    return _clsInit;
}
function topScore(out, needles) {
    if (!Array.isArray(out))
        return 0;
    let s = 0;
    for (const r of out) {
        const lab = String(r?.label || '').toLowerCase();
        if (needles.some((n) => lab.includes(n)))
            s = Math.max(s, Number(r?.score) || 0);
    }
    return s;
}
// True if the image at `filePath` is 18+. Never throws (fail-open → false).
async function classifyImageFile(filePath) {
    try {
        if (_clsDisabled)
            return false;
        await initClassifier();
        if (_clsDisabled)
            return false;
        if (_nsfwPipe) {
            const out = await _nsfwPipe(filePath, { top_k: 5 });
            if (topScore(out, ['nsfw', 'porn', 'hentai', 'sexy', 'explicit', 'nude']) >= NSFW_THRESHOLD)
                return true;
        }
        if (_violencePipe) {
            const out = await _violencePipe(filePath, { top_k: 5 });
            // Exact label match — the ONNX model emits generic LABEL_0/LABEL_1.
            if (Array.isArray(out))
                for (const r of out) {
                    if (String(r?.label || '').toLowerCase() === VIOLENCE_LABEL && (Number(r?.score) || 0) >= VIOLENCE_THRESHOLD)
                        return true;
                }
        }
        return false;
    }
    catch (e) {
        console.error('[nsfw] classify error:', e?.message);
        return false;
    }
}
// Classify the PLAINTEXT bytes of an upload. Files are encrypted on disk now, so
// classification runs from the in-memory buffer via a short-lived temp file that
// the model can read. Never throws (fail-open → false).
/** Private scratch space for the NSFW classifier's decrypted inputs. */
const NSFW_SCRATCH = (() => {
    const dir = path_1.default.join(process.cwd(), 'data', '.nsfw-scratch');
    try {
        fs_1.default.mkdirSync(dir, { recursive: true, mode: 0o700 });
        fs_1.default.chmodSync(dir, 0o700);
        // Anything left by a crash mid-classification is a plaintext image; it
        // must not outlive the process that wrote it.
        for (const f of fs_1.default.readdirSync(dir)) {
            try {
                fs_1.default.unlinkSync(path_1.default.join(dir, f));
            }
            catch { }
        }
    }
    catch (e) {
        console.error('nsfw scratch dir unavailable:', e);
    }
    return dir;
})();
async function classifyImageBuffer(buf, ext) {
    let tmp = '';
    try {
        if (_clsDisabled)
            return false;
        await initClassifier();
        if (_clsDisabled)
            return false;
        // The classifier needs a file on disk, and this one is the DECRYPTED image.
        // It used to go to os.tmpdir() at the default 0644 — and /tmp is 1777, so
        // for the length of a classification every account on the box, including
        // www-data that Apache runs as, could read a user's private photo in the
        // clear. Images are encrypted at rest precisely so that doesn't happen.
        //
        // A private 0700 directory under data/ (itself 0700, under /root at 0700)
        // plus an explicit 0600 on the file closes it from both directions.
        tmp = path_1.default.join(NSFW_SCRATCH, `nsfwchk-${crypto_1.default.randomBytes(8).toString('hex')}.${ext || 'jpg'}`);
        fs_1.default.writeFileSync(tmp, buf, { mode: 0o600 });
        return await classifyImageFile(tmp);
    }
    catch (e) {
        console.error('[nsfw] classify(buffer) error:', e?.message);
        return false;
    }
    finally {
        if (tmp) {
            try {
                fs_1.default.unlinkSync(tmp);
            }
            catch { }
        }
    }
}
// Classify an uploaded image and, if 18+, flag its public URL. Fire-and-forget
// safe; bounded so a stuck model can never wedge the request path.
async function classifyAndFlag(publicUrl, buf, ext) {
    try {
        const verdict = await Promise.race([
            classifyImageBuffer(buf, ext),
            new Promise((r) => setTimeout(() => r(false), 20000)),
        ]);
        if (verdict) {
            sensitiveMedia.add(publicUrl);
            saveSensitive();
            console.log('[nsfw] flagged', publicUrl);
        }
    }
    catch { }
}
// Warm the models in the background at boot so uploads don't pay the cold-start.
setTimeout(() => { initClassifier().catch(() => { }); }, 2000);
function loadTokens() {
    const arr = readJsonOrBackup(TOKENS_FILE, []);
    return new Map(arr);
}
function saveTokens() {
    try {
        writeJsonAtomic(TOKENS_FILE, Array.from(tokens.entries()));
    }
    catch (e) {
        console.error('Failed to save tokens:', e);
    }
}
function loadFcmTokens() {
    const arr = readJsonOrBackup(FCM_TOKENS_FILE, []);
    return new Map(arr.map(([k, v]) => [k, new Set(v)]));
}
function saveFcmTokens() {
    try {
        const serializable = Array.from(fcmTokens.entries())
            .map(([k, v]) => [k, Array.from(v)]);
        writeJsonAtomic(FCM_TOKENS_FILE, serializable);
    }
    catch (e) {
        console.error('Failed to save fcm tokens:', e);
    }
}
const users = loadUsers();
const messages = loadMessages();
const chats = loadChats();
const tokens = loadTokens();
const fcmTokens = loadFcmTokens(); // username (lc) -> Set<fcmToken>
// ═══ Key transparency (see kt.ts) ════════════════════════════════════════════
//
// A log that won't load is an incident to investigate, not a reason to take
// messaging down: the server runs without KT (endpoints 503) and says so loudly.
let kt = null;
try {
    kt = new kt_1.KtLog(path_1.default.join(process.cwd(), 'data'), kt_1.ktAccountFingerprint);
}
catch (e) {
    console.error('KEY TRANSPARENCY DISABLED — the log failed to load:', e);
}
// Web Push for browsers (see webpush.ts). Optional in the same way as KT: if
// the key or the store cannot load, web users simply get no background
// notifications and everything else carries on.
let webPushStore = null;
// Personal event alarms (events-core.ts). Private per account, synced to all
// of that person's devices: the phone rings them itself, a browser gets a push.
let alarmStore = null;
try {
    alarmStore = new events_core_1.AlarmStore(path_1.default.join(process.cwd(), 'data'));
}
catch (e) {
    console.error('EVENT ALARMS DISABLED — could not load:', e);
}
let webPushVapid = null;
try {
    const dataDir = path_1.default.join(process.cwd(), 'data');
    webPushVapid = WebPush.loadOrCreateVapid(dataDir, 'mailto:support@allinechat.com');
    webPushStore = new WebPush.WebPushStore(dataDir);
}
catch (e) {
    console.error('WEB PUSH DISABLED — could not load keys or subscriptions:', e);
}
/** Sessions that still exist for a user: a browser's subscription dies with its session. */
function liveTokenIdsOf(userLc) {
    const out = new Set();
    for (const rec of tokens.values()) {
        if ((rec.username || '').toLowerCase() === userLc && rec.tokenId)
            out.add(rec.tokenId);
    }
    return out;
}
function ktLiveDevices(u) {
    const devs = Array.isArray(u?.devices) ? u.devices : [];
    return devs.filter((d) => d.status === 'trusted').map((d) => ({
        deviceId: d.deviceId,
        keys: { pk: d.publicKey, iks: d.keys3?.ikSign, ikd: d.keys3?.ikDh, pq: !!d.keys3?.pqLast },
    }));
}
function ktDevicesOf(dev) {
    return { pk: dev.publicKey, iks: dev.keys3?.ikSign, ikd: dev.keys3?.ikDh, pq: !!dev.keys3?.pqLast };
}
/** Bring the log in line with this account's live trusted devices. */
function ktSync(username) {
    try {
        const lc = String(username || '').toLowerCase();
        const u = users.get(lc);
        if (!u)
            return;
        const live = ktLiveDevices(u);
        if (!kt || (live.length === 0 && !kt.hasUser(lc)))
            return;
        kt.reconcile(lc, live);
    }
    catch (e) {
        console.error('KT sync failed:', e);
    }
}
// First run: every existing trusted device, as it stands, is the starting
// point everyone agrees on. After that, a sweep at boot and every minute
// catches anything a request path didn't (the served-list path reconciles
// synchronously too, so nothing is ever served un-logged).
(function ktBoot() {
    if (!kt)
        return;
    const log = kt;
    const genesis = log.size === 0;
    let n = 0;
    for (const [name, u] of users.entries()) {
        const live = ktLiveDevices(u);
        if (live.length === 0)
            continue;
        n += log.reconcile(String(name).toLowerCase(), live, { genesis });
    }
    console.log(`KT: ${genesis ? 'genesis' : 'boot sweep'} — ${n} entries appended, log size ${log.size}`);
    setInterval(() => { for (const name of users.keys())
        ktSync(String(name)); }, 60_000).unref();
})();
// ── Stories (24h ephemeral) + Posts (permanent) ──────────────────────────────
const STORIES_FILE = path_1.default.join(dataDir, 'stories.json');
const POSTS_FILE = path_1.default.join(dataDir, 'posts.json');
const STORY_TTL = 24 * 60 * 60 * 1000; // 24 hours
const stories = readJsonOrBackup(STORIES_FILE, []);
const posts = readJsonOrBackup(POSTS_FILE, []);
function saveStories() { try {
    writeJsonAtomic(STORIES_FILE, stories);
}
catch (e) {
    console.error('saveStories', e);
} }
function savePosts() { try {
    writeJsonAtomic(POSTS_FILE, posts);
}
catch (e) {
    console.error('savePosts', e);
} }
// ── Per-user storage (10 GB free) ────────────────────────────────────────────
// Every upload — chat media, stories, posts, avatars, voice notes — is charged
// to the uploading account in this ledger. Once the quota is exhausted uploads
// answer 413 (receiving stays free: media is stored once, by its sender).
// Files that get deleted anywhere (story/post delete, Manage Storage clean)
// flow back through unlinkMedia → dropFromLedger, so usage goes down again.
const STORAGE_FILE = path_1.default.join(dataDir, 'storage.json');
const STORAGE_QUOTA_BYTES = 10 * 1024 * 1024 * 1024; // 10 GB free tier
// ── Alline Plus perk #1: storage ──────────────────────────────────────────────
// Plus raises the ceiling to 1 TB. Entitlement is read from the billing service
// on every check rather than cached, so a subscription starting, lapsing or
// being refunded takes effect on the very next upload with no extra plumbing.
// `quotaFor` is declared here but calls billing.isPlus, which is defined just
// below — safe because it is only ever invoked from request handlers, long
// after module initialisation.
const STORAGE_QUOTA_PLUS_BYTES = 1024 * 1024 * 1024 * 1024; // 1 TB
function quotaFor(uLc) {
    try {
        // The plan sets the size: 256 GB, 512 GB or 1 TB.
        const plan = billing.planOf(uLc);
        return plan ? billing_1.PLUS_PLANS[plan].storageGB * 1024 * 1024 * 1024 : STORAGE_QUOTA_BYTES;
    }
    catch {
        return STORAGE_QUOTA_BYTES;
    } // never let a billing hiccup block uploads
}
const mediaLedger = new Map(readJsonOrBackup(STORAGE_FILE, []));
function saveLedger() {
    try {
        writeJsonAtomic(STORAGE_FILE, Array.from(mediaLedger.entries()));
    }
    catch (e) {
        console.error('saveLedger', e);
    }
}
// ── Alline Sparks — the in-app currency (see sparks.ts). ──────────────────────
const sparks = (0, sparks_1.createSparks)(dataDir);
// ── Alline Plus billing — unified subscription service (see billing.ts). ─────
// Public surface (webhooks/config/return page) mounts here, BEFORE the global
// requireAuth below; the session-authenticated API mounts after it.
const billing = (0, billing_1.createBilling)({
    dataDir,
    readJsonOrBackup,
    writeJsonAtomic,
    getUser: (uLc) => users.get(uLc),
    emitToUser: (uLc, event, payload) => io.to(uLc).emit(event, payload),
    rateKey,
    /**
     * Dev+ entitlement lands on the account itself.
     *
     * `user.developer` is what the console, the API quota tier and the VS Code
     * extension all read — billing.ts is not consulted by any of them — so a paid
     * Dev+ subscription has to write through to it, and a lapsed one has to
     * clear it.
     */
    setDeveloper: (uLc, on) => {
        const u = users.get(uLc);
        if (!u || u.developer === on)
            return;
        u.developer = on;
        saveUsers();
        console.log('[billing] developer flag', on ? 'GRANTED' : 'REVOKED', 'for', uLc);
    },
});
billing.registerPublicRoutes(app);
// ── Alline APIs — the developer platform (see platform.ts) ──────────────────
// Mounted here, above the global generalLimiter and requireAuth: /v1 carries
// its own per-project rate limiter and its own API-key authentication, and an
// Alline session means nothing to it. The console half (project + key
// management) is session-authenticated and mounts further down.
// ── Alline Developer inbox (see devinbox.ts) ─────────────────────────────────
const devInbox = (0, devinbox_1.createInbox)({ dataDir, readJsonOrBackup, writeJsonAtomic });
// ── btw on Alline (see btw.ts) ───────────────────────────────────────────────
const btw = (0, btw_1.createBtw)({
    dataDir, readJsonOrBackup, writeJsonAtomic,
    viewer: (req) => {
        const header = req.headers.authorization || '';
        const bearer = header.startsWith('Bearer ') ? header.slice(7) : '';
        const rec = lookupToken(bearer || getCookie(req, AUTH_COOKIE) || '');
        return rec ? (rec.username || '').toLowerCase() : null;
    },
    userName: (lc) => {
        const u = users.get(lc);
        return u ? (u.name || u.username) : null;
    },
    hasAndroid: (lc) => hasAndroidDevice(lc),
    // Same long-lived signature the public profile card uses: btw is public.
    userAvatar: (lc) => {
        const u = users.get(lc);
        return u && u.avatar ? pubImg(u.avatar) : null;
    },
    emitTo: (lc, event, payload) => { io.to(lc).emit(event, payload); },
    requireAuth,
    issueToken: (lc, req) => {
        const u = users.get(lc);
        return u ? issueToken(u, undefined, { ip: req.ip, ua: 'btw on Alline' }) : null;
    },
    limiter: (req, res, next) => authLimiter(req, res, next),
    signInApp: () => btwSignInApp,
});
btw.registerPublicRoutes(app);
// Filled once the platform exists (below); btw reads it per request.
let btwSignInApp = null;
// The first announcements are written once, if the file does not exist yet;
// after that the file is Alline's to edit and nothing here touches it.
{
    const annFile = path_1.default.join(dataDir, 'dev-announcements.json');
    if (!fs_1.default.existsSync(annFile)) {
        writeJsonAtomic(annFile, [
            {
                id: '2026-10-21-developer-host', kind: 'announcement', at: '2026-10-21T12:00:00.000Z',
                title: 'Alline Developer has moved to developer.allinechat.com',
                body: 'The console, docs and pricing now live at developer.allinechat.com. Links to dev.allinechat.com redirect, so nothing you shared breaks.',
            },
            {
                id: '2026-10-22-docs', kind: 'announcement', at: '2026-10-22T12:00:00.000Z',
                title: 'The documentation is live',
                body: 'Guides for Mini Apps and Alline APIs, with component, API, permission and error references generated from the SDK and the server — so they always match what ships.',
                href: '/docs', cta: 'Read the docs',
            },
            {
                id: '2026-10-23-live-updates', kind: 'announcement', at: '2026-10-23T09:00:00.000Z',
                title: 'Updates no longer take your Mini App offline',
                body: 'While an update is in review, the version people have stays live in Discover. Each app now has its own page in My Mini Apps, where you can edit the listing, unlist it, set a price, withdraw a submission or delete the app.',
                href: '/projects', cta: 'My Mini Apps',
            },
            {
                id: '2026-10-23-miniapps-page', kind: 'announcement', at: '2026-10-23T12:00:00.000Z',
                title: 'Try Mini Apps live, on the real runtime',
                body: 'developer.allinechat.com/miniapps runs real Mini Apps beside their source — useful to show someone what you build.',
                href: '/miniapps', cta: 'Open the page',
            },
        ]);
    }
}
/** Developer+ — one definition, used for quota tiers and for the inbox. */
function isDevPlus(username) {
    const u = users.get(String(username || '').toLowerCase());
    if (!u)
        return false;
    return u.developer === true ||
        DEV_SUBSCRIBERS.has(String(u.id).toLowerCase()) ||
        DEV_SUBSCRIBERS.has(String(u.username || '').toLowerCase());
}
// ── Alline Bots (see bots.ts) ────────────────────────────────────────────────
/** A message from a bot to a person: a normal 1:1 message, plaintext, maybe with buttons. */
function deliverFromBot(botLc, toLc, o) {
    let chat = findDirectChat(botLc, toLc);
    if (!chat) {
        chat = { id: newId(), participants: [toLc, botLc], sender: toLc, recipient: botLc, status: 'accepted', createdAt: new Date().toISOString() };
        chats.push(chat);
        saveChats();
    }
    else if (Array.isArray(chat.deletedFor) && chat.deletedFor.includes(toLc)) {
        chat.deletedFor = chat.deletedFor.filter((u) => u !== toLc);
        saveChats();
    }
    const text = o.image ? `[IMAGE]${o.image.url}|${o.image.dim || ''}|${o.text}` : o.text;
    const msg = { id: newId(), sender: botLc, recipient: toLc, text, timestamp: new Date().toISOString(), chatId: chat.id };
    if (o.buttons.length)
        msg.buttons = o.buttons;
    messages.push(msg);
    saveMessages();
    io.to(botLc).emit('new_message', msg);
    io.to(toLc).emit('new_message', msg);
    if (!isChatMutedBy(chat.id, toLc)) {
        pushToUser(toLc, { type: 'message', sender: botLc, text: o.text || (o.image ? '📷 Photo' : '') });
    }
}
const bots = (0, bots_1.createBots)({
    dataDir, readJsonOrBackup, writeJsonAtomic,
    users, saveUsers,
    hashUnusablePassword: () => bcryptjs_1.default.hash(crypto_1.default.randomBytes(32).toString('hex'), 10),
    deliver: deliverFromBot,
    hasBlocked: (userLc, botLc) => hasBlocked(userLc, botLc),
    block: (userLc, botLc) => {
        const u = users.get(userLc);
        if (!u)
            return;
        if (!Array.isArray(u.blockedUsers))
            u.blockedUsers = [];
        if (!u.blockedUsers.includes(botLc)) {
            u.blockedUsers.push(botLc);
            saveUsers();
        }
        io.to(userLc).emit('bot_blocked', { username: botLc });
    },
    hasChat: (userLc, botLc) => !!findDirectChat(userLc, botLc),
    devPlanOf: (lc) => billing.devPlanOf(lc),
    inBotsBeta: (lc) => btw.betasOf(lc).includes('bots'),
    requireAuth,
});
const platform = (0, platform_1.createPlatform)({
    dataDir, readJsonOrBackup, writeJsonAtomic, io,
    notify: (owner, item) => { devInbox.notify(owner, item); },
    // Developer+ decides the quota tier. Read live rather than copied onto each
    // project, so subscribing (or lapsing) applies to existing projects at once.
    sdkUrl: () => 'https://allinechat.com/sdk/alline.js?v=' + SDK_VERSION,
    isDeveloperPlus: isDevPlus,
    // Developer Pro/Max raise the tier further (5x / 20x Developer+).
    developerLevel: (u) => billing.devPlanOf(String(u || '').toLowerCase()),
    // "Sign in with Alline" needs the real Alline account behind the browser, not
    // a project's end user. Same resolution requireAuth uses (Bearer or the
    // httpOnly session cookie) but non-fatal: the consent page renders a sign-in
    // prompt when this returns null instead of 401-ing.
    // Consent-screen account lookup. Same id-or-username match /dev/v1/session
    // uses, and nothing more: it returns a profile, never a session.
    findAllineUser: (wanted) => {
        const q = String(wanted || '').trim();
        if (!q)
            return null;
        for (const u of users.values()) {
            if (u.id === q || u.username === q.toLowerCase()) {
                const a = u;
                return {
                    id: String(a.id), username: String(a.username),
                    name: String(a.name || a.username), avatar: String(a.avatar || ''),
                    email: String(a.email || ''),
                };
            }
        }
        return null;
    },
    getAllineUser: (req) => {
        const header = String(req.headers.authorization || '');
        const bearer = header.startsWith('Bearer ') ? header.slice(7) : '';
        const rec = lookupToken(bearer || getCookie(req, AUTH_COOKIE) || '');
        if (!rec)
            return null;
        const u = users.get(String(rec.username || '').toLowerCase());
        if (!u)
            return null;
        return {
            id: String(u.id), username: String(u.username),
            name: String(u.name || u.username), avatar: String(u.avatar || ''),
            email: String(u.email || ''),
        };
    },
    getBrowserAccounts: (req) => jarEntries(req).flatMap((e) => {
        const u = users.get(String(e.rec.username || '').toLowerCase());
        return u ? [{
                id: String(u.id), username: String(u.username), name: String(u.name || u.username),
                avatar: u.avatar ? signImageUrl(String(u.avatar)) : '', email: String(u.email || ''),
            }] : [];
    }),
});
platform.registerApiRoutes(app);
// btw signs people in through the public Alline APIs, as its own project.
try {
    btwSignInApp = platform.firstPartyApp({
        id: 'btw', name: 'btw on Alline', owner: process.env.BTW_APP_OWNER || 'pash',
        redirectUris: [btw_1.BTW_REDIRECT], origins: [btw_1.BTW_ORIGIN],
    });
}
catch (e) {
    console.error('[btw] sign-in app setup failed', e);
}
// ── Age assurance (see age.ts) ───────────────────────────────────────────────
// Decides who may uncover 18+ media. Every route is session-authenticated, so
// it mounts after requireAuth alongside the billing API.
const age = (0, age_1.createAge)({
    dataDir,
    readJsonOrBackup,
    writeJsonAtomic,
    isPlus: (uLc) => billing.isPlus(uLc),
});
function storageUsed(uLc) {
    const list = mediaLedger.get(uLc);
    if (!list)
        return 0;
    let sum = 0;
    for (const it of list)
        sum += it.bytes || 0;
    return sum;
}
function recordUpload(uLc, url, bytes, kind) {
    let list = mediaLedger.get(uLc);
    if (!list) {
        list = [];
        mediaLedger.set(uLc, list);
    }
    list.push({ url, bytes, at: Date.now(), kind });
    saveLedger();
}
function dropFromLedger(url) {
    let changed = false;
    for (const list of mediaLedger.values()) {
        let i = list.length;
        while (i--) {
            if (list[i].url === url) {
                list.splice(i, 1);
                changed = true;
            }
        }
    }
    if (changed)
        saveLedger();
}
function storageFullResponse(res, uLc) {
    return res.status(413).json({
        error: 'Storage full — free up space in Settings → Data & Storage',
        code: 'storage_full',
        used: storageUsed(uLc),
        quota: quotaFor(uLc),
    });
}
const storyActive = (s) => Date.now() - new Date(s.createdAt).getTime() < STORY_TTL;
function activeStoriesFor(usernameLc) {
    return stories
        .filter(s => (s.username || '').toLowerCase() === usernameLc && storyActive(s))
        .sort((a, b) => new Date(a.createdAt).getTime() - new Date(b.createdAt).getTime());
}
const userHasStory = (usernameLc) => stories.some(s => (s.username || '').toLowerCase() === usernameLc && storyActive(s));
function latestStoryAt(usernameLc) {
    let latest = '';
    for (const s of stories) {
        if ((s.username || '').toLowerCase() === usernameLc && storyActive(s) && s.createdAt > latest)
            latest = s.createdAt;
    }
    return latest;
}
// Permanently drop expired stories (+ their uploaded media) — runs hourly.
function purgeExpiredStories() {
    const expired = stories.filter(s => !storyActive(s));
    if (expired.length === 0)
        return;
    for (const s of expired) {
        const u = String(s.mediaUrl || '');
        try {
            if (u.startsWith('/images/'))
                fs_1.default.unlinkSync(path_1.default.join(IMAGE_DIR, u.slice('/images/'.length)));
            else if (u.startsWith('/videos/'))
                fs_1.default.unlinkSync(path_1.default.join(VIDEO_DIR, u.slice('/videos/'.length)));
        }
        catch (_) { }
    }
    const kept = stories.filter(storyActive);
    stories.length = 0;
    stories.push(...kept);
    saveStories();
}
setInterval(purgeExpiredStories, 60 * 60 * 1000);
purgeExpiredStories();
// ─── Block list helpers ───────────────────────────────────────────────────────
// A user's block list lives on their own user record as
// `blockedUsers: string[]` (lowercase usernames). When A blocks B, A's
// record contains B. The effects are one-directional and stealth from
// B's side: B's messages to A drop silently (B's UI stays in "Queued"
// state forever because the server never echoes back), B's calls to A
// emit `call_unavailable` to B, and B's view of A's presence is
// rewritten to "offline forever" so the UI reads "Last seen a long
// time ago". A is otherwise unrestricted.
function hasBlocked(blockerLc, targetLc) {
    const u = users.get(blockerLc);
    if (!u)
        return false;
    return Array.isArray(u.blockedUsers) && u.blockedUsers.includes(targetLc);
}
// Sentinel "long time ago" timestamp used in the presence response when
// the target has blocked the requester. Unix epoch is unambiguous and
// the client maps anything older than ~30 days to the "a long time ago"
// label without needing a separate "blocked" flag in the payload.
const LONG_AGO_ISO = '1970-01-01T00:00:00.000Z';
// ─── Multi-device migration ───────────────────────────────────────────────────
// Idempotent boot-time pass that promotes the pre-multi-device user record
// (single `publicKey`) into the new shape (`devices: DeviceRecord[]`). We
// keep `publicKey` untouched in the JSON so a rollback can still read it,
// but all new code paths read `u.devices` exclusively. Users that never
// uploaded a key just get an empty devices array — they'll register their
// first device through POST /devices/register and TOFU-trust it.
function fingerprintSAS(spki) {
    // SHA-256 of the raw SPKI bytes → take the first 4 bytes as an unsigned
    // 32-bit number → modulo 1_000_000 → zero-pad to 6 digits. Truncation +
    // mod is fine for human SAS use: 1-in-a-million collision chance per
    // *attacker-chosen* fingerprint pair, which is the right ballpark for a
    // "compare these two numbers out loud" UX. NOT a cryptographic identifier
    // — the full SPKI hash is what guards against actual MITM after the user
    // approves; this is the visual comparison aid.
    const raw = Buffer.from(spki, 'base64');
    const digest = crypto_1.default.createHash('sha256').update(raw).digest();
    const n = digest.readUInt32BE(0) % 1_000_000;
    return n.toString().padStart(6, '0');
}
function migrateUser(u) {
    // Returns true if `u` was mutated (caller decides whether to saveUsers).
    let changed = false;
    // Editable display name (added with the name/username change feature).
    // Defaults to the username so existing accounts keep a sensible name.
    if (typeof u.name !== 'string' || u.name.length === 0) {
        u.name = u.username;
        changed = true;
    }
    // Change-cooldown stamps (epoch ms of the last change; null = never changed,
    // so the first change is always allowed).
    if (!('nameChangedAt' in u)) {
        u.nameChangedAt = null;
        changed = true;
    }
    if (!('usernameChangedAt' in u)) {
        u.usernameChangedAt = null;
        changed = true;
    }
    // Multi-device migration: synthesise a legacy device from the old single key.
    if (!Array.isArray(u.devices)) {
        if (typeof u.publicKey === 'string' && u.publicKey.length > 0) {
            u.devices = [{
                    deviceId: `${u.id}-legacy`,
                    publicKey: u.publicKey,
                    status: 'trusted',
                    addedAt: Date.now(),
                    label: 'Legacy device',
                }];
        }
        else {
            u.devices = [];
        }
        changed = true;
    }
    return changed;
}
// Change cooldowns: display name once per 7 days, username once per 30 days.
const NAME_COOLDOWN_MS = 7 * 24 * 60 * 60 * 1000;
const USERNAME_COOLDOWN_MS = 30 * 24 * 60 * 60 * 1000;
let migratedCount = 0;
for (const u of users.values()) {
    if (migrateUser(u))
        migratedCount++;
}
if (migratedCount > 0) {
    saveUsers();
    console.log(`🔐 Multi-device migration: promoted ${migratedCount} user(s) to devices[]`);
}
console.log(`📦 Loaded ${users.size} users, ${messages.length} messages, ${chats.length} chats, ` +
    `${tokens.size} auth tokens, ${fcmTokens.size} users with FCM tokens from disk`);
console.log(`FCM ready: ${(0, fcm_1.isFcmReady)()}`);
// ─── Auth helpers ─────────────────────────────────────────────────────────────
function newId() {
    return crypto_1.default.randomUUID();
}
function newToken() {
    return crypto_1.default.randomBytes(32).toString('hex');
}
// ── Session-hardening config (env-flag dark-launch) ───────────────────────────
// Enforcement is OFF by default so this can deploy BEFORE the forced-relogin
// cutover without breaking existing clients. Flip to '1' at cutover.
const SOCKET_KEYPROOF_ENFORCE = process.env.SOCKET_KEYPROOF_ENFORCE === '1';
const PROOF_HEADER_ENFORCE = process.env.PROOF_HEADER_ENFORCE === '1';
/**
 * Device-proof enforcement, phased in by token age.
 *
 * The all-or-nothing flags above were written for a "cutover" that never
 * happened, and measuring why is instructive: of 156 live tokens, 92 have no
 * trusted device bound — mostly sessions created before multi-device existed.
 * Flipping the flag would have silently made 59% of logged-in users unable to
 * send a message, which is why it kept being deferred, which is why the
 * protection has been dark for months.
 *
 * So enforce by DATE instead. Any token issued from the cutover onward must
 * carry a trusted device; anything older is grandfathered until it expires.
 * Every new sign-in is protected immediately, the legacy population drains on
 * its own, and nobody is thrown out mid-conversation.
 *
 * KEYPROOF_ENFORCE_AFTER is an epoch-ms timestamp. Unset = fall back to the
 * legacy boolean, so nothing changes for a deployment that hasn't opted in.
 */
const KEYPROOF_ENFORCE_AFTER = (() => {
    const raw = process.env.KEYPROOF_ENFORCE_AFTER;
    const n = raw ? Number(raw) : NaN;
    return Number.isFinite(n) && n > 0 ? n : 0;
})();
/**
 * Should this token be held to the device-proof requirement?
 * `createdAt` is stamped at issue and never rewritten, so it can't be aged
 * backwards by a client to dodge the rule.
 */
function keyproofRequired(rec) {
    if (SOCKET_KEYPROOF_ENFORCE)
        return true; // legacy hard switch
    if (!KEYPROOF_ENFORCE_AFTER)
        return false;
    const created = rec && typeof rec.createdAt === 'number' ? rec.createdAt : 0;
    return created >= KEYPROOF_ENFORCE_AFTER;
}
// Token time-to-live for NEWLY issued tokens (ms). 0 = no expiry. Default 90d.
const TOKEN_TTL_MS = process.env.TOKEN_TTL_MS
    ? parseInt(process.env.TOKEN_TTL_MS, 10)
    : 90 * 24 * 60 * 60 * 1000;
// Inactivity cutoff for the sweep (ms). 0 = disabled. Default 120d.
const TOKEN_INACTIVITY_MS = process.env.TOKEN_INACTIVITY_MS
    ? parseInt(process.env.TOKEN_INACTIVITY_MS, 10)
    : 120 * 24 * 60 * 60 * 1000;
// One-time forced-relogin cutover: tokens created before this epoch (ms) are
// rejected. Set to the deploy time at cutover to invalidate every legacy token.
const TOKEN_EPOCH = process.env.TOKEN_EPOCH ? parseInt(process.env.TOKEN_EPOCH, 10) : 0;
/** Signed in on an Android phone: a live session whose app identified as Android. */
function hasAndroidDevice(lc) {
    for (const rec of tokens.values()) {
        if (String(rec.username || '').toLowerCase() !== lc || tokenExpired(rec))
            continue;
        if (/AllineChat\/[^ ]* \(Android\)|okhttp\//i.test(String(rec.ua || '')))
            return true;
    }
    return false;
}
function issueToken(user, deviceId, meta) {
    const token = newToken();
    const now = Date.now();
    tokens.set(token, {
        userId: user.id,
        username: user.username,
        createdAt: now,
        deviceId,
        tokenId: crypto_1.default.randomBytes(16).toString('hex'),
        lastSeenAt: now,
        expiresAt: TOKEN_TTL_MS > 0 ? now + TOKEN_TTL_MS : undefined,
        ip: meta?.ip,
        ua: meta?.ua,
    });
    saveTokens();
    return token;
}
// True when a token record is no longer valid for reasons other than "not
// found" — expired, or issued before the cutover epoch.
function tokenExpired(rec) {
    const now = Date.now();
    if (rec.expiresAt && rec.expiresAt < now)
        return true;
    if (TOKEN_EPOCH > 0 && rec.createdAt < TOKEN_EPOCH)
        return true;
    return false;
}
function lookupToken(token) {
    if (!token)
        return null;
    const rec = tokens.get(token) || null;
    if (!rec)
        return null;
    if (tokenExpired(rec)) {
        tokens.delete(token);
        saveTokens();
        return null;
    }
    return rec;
}
// Reverse lookup by the non-secret tokenId (Sessions UI revoke). Returns the
// [secretToken, record] pair so callers can delete + disconnect.
function findTokenById(tokenId) {
    for (const [secret, rec] of tokens.entries()) {
        if (rec.tokenId === tokenId)
            return [secret, rec];
    }
    return null;
}
// Lazily backfill non-secret metadata on legacy tokens so the Sessions UI and
// sweep have something to work with without a migration script.
function touchToken(secret, rec, req) {
    let dirty = false;
    const now = Date.now();
    if (!rec.tokenId) {
        rec.tokenId = crypto_1.default.randomBytes(16).toString('hex');
        dirty = true;
    }
    if (req) {
        const ip = callerIp(req);
        const ua = req.headers['user-agent'] || undefined;
        if (ip && rec.ip !== ip) {
            rec.ip = ip;
            dirty = true;
        }
        if (ua && !rec.ua) {
            rec.ua = ua;
            dirty = true;
        }
    }
    // Throttle lastSeenAt writes to once a minute to avoid disk churn.
    if (!rec.lastSeenAt || now - rec.lastSeenAt > 60_000) {
        rec.lastSeenAt = now;
        dirty = true;
    }
    if (dirty)
        saveTokens();
    if (rec.deviceId)
        touchDevice(rec.username, rec.deviceId);
}
// ─── Device activity ──────────────────────────────────────────────────────
//
// Every trusted device receives a copy of every message, and E2E3 is only
// used when EVERY device on both sides supports it — so a phone in a drawer
// is both a standing risk and the thing holding the whole account back on
// the older protocol. The Devices screen shows how long each one has been
// idle so the user can clean up.
const DEVICE_TOUCH_MS = 10 * 60 * 1000;
const DEVICE_STALE_DAYS = 90;
const REVOKE_IDLE_MIN_DAYS = 30;
function touchDevice(username, deviceId) {
    const dev = findDevice(users.get(String(username).toLowerCase()), deviceId);
    if (!dev)
        return;
    const now = Date.now();
    if (dev.lastSeenAt && now - dev.lastSeenAt < DEVICE_TOUCH_MS)
        return;
    dev.lastSeenAt = now;
    saveUsers();
}
/**
 * When a device was last used. Takes the newest of every signal we keep, so
 * devices from before `lastSeenAt` existed still get a sensible answer: their
 * tokens' activity, their last socket key-proof, and at worst when they were
 * added.
 */
function deviceLastActive(dev) {
    let t = Math.max(dev.lastSeenAt || 0, dev.lastKeyProofAt || 0, dev.addedAt || 0);
    for (const rec of tokens.values()) {
        if (rec.deviceId === dev.deviceId)
            t = Math.max(t, rec.lastSeenAt || rec.createdAt || 0);
    }
    return t;
}
// Find a trusted device on a user record. Returns undefined if the user has
// no devices or none are trusted (pre-registration accounts post-migration).
function firstTrustedDevice(u) {
    if (!u || !Array.isArray(u.devices))
        return undefined;
    return u.devices.find((d) => d.status === 'trusted');
}
function findDevice(u, deviceId) {
    if (!u || !Array.isArray(u.devices))
        return undefined;
    return u.devices.find((d) => d.deviceId === deviceId);
}
function requireAuth(req, res, next) {
    const header = req.headers.authorization || '';
    const bearer = header.startsWith('Bearer ') ? header.slice(7) : '';
    // Native clients send a Bearer header; browsers send the httpOnly auth cookie.
    const cookieTok = bearer ? '' : (getCookie(req, AUTH_COOKIE) || '');
    const token = bearer || cookieTok;
    const rec = lookupToken(token);
    if (!rec)
        return res.status(401).json({ error: 'Unauthorized' });
    req.authViaCookie = !bearer && !!cookieTok;
    req._token = token; // resolved secret, for logout/sessions
    // Backfill tokenId/ip/ua + refresh lastSeenAt (throttled) for the Sessions
    // UI and the inactivity sweep.
    touchToken(token, rec, req);
    // NO lazy-bind. Older versions auto-elevated any token without a
    // `deviceId` to the user's first trusted device. That meant any token
    // an attacker could obtain (sniffed off plaintext HTTP, lifted from a
    // backup, brute-forced via /login) inherited the privileges of a
    // trusted device on first hit, defeating the whole multi-device trust
    // model. Tokens must now be bound to a deviceId at the moment of
    // /devices/register, with proof-of-possession of the matching private
    // key. Legacy tokens that haven't registered (created pre-multi-device)
    // can still hit non-trust-changing endpoints; they're rejected by
    // ensureTrustedCaller until the user logs out and re-registers a device.
    req.auth = rec;
    // Refresh the browser media cookie so <img> loads pass the /images gate —
    // whenever it is missing OR holds some other token. A stale one (from an
    // account switched away from, or a session since signed out) used to stay
    // forever, so every gated picture 403'd and fell back to a letter avatar.
    // Idempotent for native clients (they send Bearer and ignore Set-Cookie).
    if (getCookie(req, MEDIA_COOKIE) !== token)
        setMediaCookie(res, token);
    next();
}
// Step-up middleware for SENSITIVE mutations: require an `X-Device-Proof:
// <nonceB64>.<signatureB64>` header proving possession of the caller's TRUSTED
// device key (nonce from POST /devices/challenge). A stolen token alone can't
// produce it. Reads and <img> are never proof-gated (browsers can't sign img).
// Flag-gated (PROOF_HEADER_ENFORCE) so it's a no-op until the cutover.
function requireDeviceProof(req, res, next) {
    // Same phased rule as the socket gates: tokens issued from the cutover
    // onward must prove device possession; older sessions are grandfathered
    // until they expire rather than being cut off mid-use.
    if (!PROOF_HEADER_ENFORCE && !keyproofRequired(req.auth))
        return next();
    const u = users.get((req.auth.username || '').toLowerCase());
    const devId = req.auth.deviceId;
    const dev = devId ? findDevice(u, devId) : undefined;
    if (!dev || dev.status !== 'trusted') {
        return res.status(403).json({ error: 'DeviceProofRequired', reason: 'untrusted-device' });
    }
    const proof = req.headers['x-device-proof'] || '';
    const dot = proof.indexOf('.');
    const nonce = dot > 0 ? proof.slice(0, dot) : '';
    const signature = dot > 0 ? proof.slice(dot + 1) : '';
    if (!nonce || !signature)
        return res.status(403).json({ error: 'DeviceProofRequired' });
    if (!consumeChallenge(nonce, req))
        return res.status(403).json({ error: 'DeviceProofExpired' });
    if (!verifyDeviceSignature(dev.publicKey, nonce, signature)) {
        return res.status(403).json({ error: 'DeviceProofInvalid' });
    }
    next();
}
// ─── Rate limiting ────────────────────────────────────────────────────────────
const authLimiter = (0, express_rate_limit_1.default)({
    windowMs: 60_000,
    max: 10,
    standardHeaders: true,
    legacyHeaders: false,
    keyGenerator: rateKey,
    message: { error: 'Too many attempts, slow down.' },
});
const generalLimiter = (0, express_rate_limit_1.default)({
    windowMs: 60_000,
    max: 120,
    standardHeaders: true,
    legacyHeaders: false,
    keyGenerator: rateKey,
    message: { error: 'Too many requests.' },
});
// ─── REST endpoints ───────────────────────────────────────────────────────────
/**
 * Shared account creation. Extracted from POST /register so the parental
 * controls flow (family.ts → "create a child account") creates accounts by
 * exactly the same rules — same validation, same uniqueness checks, same
 * hardban screen — instead of a parallel implementation that could drift.
 *
 * Returns `{ user }` on success, or `{ status, error }` describing the refusal.
 * Token issuance stays with the caller: /register logs the new user straight
 * in, family.ts deliberately does not.
 */
async function createAccount(username, email, password, phoneNumber) {
    if (!username || !email || !password) {
        return { status: 400, error: 'Username, email, and password are required' };
    }
    if (typeof username !== 'string' || typeof email !== 'string' || typeof password !== 'string') {
        return { status: 400, error: 'Invalid field types' };
    }
    if (password.length > 256)
        return { status: 400, error: 'Password too long' };
    if (username.length > 64 || email.length > 254)
        return { status: 400, error: 'Field too long' };
    const trimmedUsername = username.trim().toLowerCase();
    const trimmedEmail = email.trim().toLowerCase();
    const trimmedPhone = (typeof phoneNumber === 'string' ? phoneNumber.trim() : '').slice(0, 32);
    if (trimmedUsername.length < 3) {
        return { status: 400, error: 'Username must be at least 3 characters' };
    }
    const usernameRegex = /^[a-z0-9_.\-]+$/;
    if (!usernameRegex.test(trimmedUsername)) {
        return { status: 400, error: 'Username may only contain letters, digits, _, ., -' };
    }
    const emailRegex = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
    if (!emailRegex.test(trimmedEmail))
        return { status: 400, error: 'Invalid email format' };
    // 10, not 6. The server is the only place this is ENFORCED — every client
    // check below it is a courtesy so people find out before submitting.
    // Existing accounts keep their passwords: /login checks only the 256-char
    // maximum, so raising the floor cannot lock anyone out of an account they
    // already have.
    if (password.length < 10)
        return { status: 400, error: 'Password must be at least 10 characters' };
    if (users.has(trimmedUsername))
        return { status: 400, error: 'Username already taken' };
    for (const existing of users.values()) {
        if (existing.email === trimmedEmail) {
            return { status: 400, error: 'Email already registered' };
        }
        if (trimmedPhone && existing.phoneNumber && existing.phoneNumber === trimmedPhone) {
            return { status: 400, error: 'Phone number already registered' };
        }
    }
    // Extremely-strict ban: refuse re-registration from a blocklisted identity.
    if (hardbanMatch(trimmedEmail, trimmedPhone)) {
        console.warn(`Registration blocked (hardban): ${trimmedEmail}`);
        return { status: 403, banned: true, error: 'Account creation is not permitted.' };
    }
    const passwordHash = await bcryptjs_1.default.hash(password, 12);
    const newUser = {
        id: newId(),
        username: trimmedUsername,
        name: trimmedUsername, // editable display name; starts as the handle
        nameChangedAt: null,
        usernameChangedAt: null,
        email: trimmedEmail,
        phoneNumber: trimmedPhone,
        avatar: null,
        bio: '',
        passwordHash,
        // When the account was made. Accounts from before this field get it
        // estimated in Alline 360 (first device, else first message).
        createdAt: Date.now(),
    };
    users.set(trimmedUsername, newUser);
    saveUsers();
    return { user: newUser };
}
app.post('/register', authLimiter, async (req, res) => {
    try {
        const { username, email, phoneNumber, password } = req.body || {};
        const made = await createAccount(username, email, password, phoneNumber);
        if (!made.user) {
            if (made.banned) {
                return res.status(403).json({
                    banned: true,
                    ban: { type: 'strict', reason: 'Account creation is not permitted.', until: null, appealable: false },
                    error: made.error,
                });
            }
            return res.status(made.status || 400).json({ error: made.error });
        }
        const newUser = made.user;
        const trimmedUsername = newUser.username;
        const trimmedEmail = newUser.email;
        const token = issueToken(newUser, undefined, { ip: callerIp(req), ua: req.headers['user-agent'] });
        setMediaCookie(res, token);
        setAuthCookies(res, token);
        rememberAccount(req, res, token);
        console.log(`User Registered: ${trimmedUsername} (${trimmedEmail})`);
        return res.status(201).json({
            success: true,
            token,
            user: { id: newUser.id, username: newUser.username, avatar: newUser.avatar },
        });
    }
    catch (e) {
        console.error('register error:', e);
        return res.status(500).json({ error: 'Internal server error' });
    }
});
app.post('/login', authLimiter, async (req, res) => {
    try {
        const { email, password } = req.body || {};
        if (!email || !password) {
            return res.status(400).json({ error: 'Email/username and password are required' });
        }
        if (typeof email !== 'string' || typeof password !== 'string') {
            return res.status(400).json({ error: 'Invalid field types' });
        }
        if (password.length > 256) {
            return res.status(400).json({ error: 'Password too long' });
        }
        const identifier = email.trim().toLowerCase();
        let matched = null;
        for (const user of users.values()) {
            const matchesEmail = user.email === identifier;
            const matchesUsername = user.username === identifier;
            const matchesPhone = !!user.phoneNumber && user.phoneNumber === identifier;
            if (matchesEmail || matchesUsername || matchesPhone) {
                matched = user;
                break;
            }
        }
        // Per-account backoff in addition to the per-IP authLimiter. The IP
        // limiter doesn't stop a distributed brute force; this one tracks
        // failures by (username, "login") and exponentially blocks the
        // account itself after the threshold. We key on the matched user's
        // canonical username when known, otherwise the supplied identifier
        // so an attacker can't trivially probe usernames either.
        const backoffSubject = matched?.username || identifier;
        const gate = checkPasswordBackoff(backoffSubject, 'login');
        if (!gate.allowed) {
            return res
                .status(429)
                .json({ error: 'Too many login attempts. Try again later.', retryAfterMs: gate.retryAfterMs });
        }
        // Always do a hash compare to keep timing similar between "user not found" and "wrong password".
        const dummyHash = '$2a$12$abcdefghijklmnopqrstuuFakeHashDoesNotMatchAnyRealPasswords123';
        const hashToCheck = matched?.passwordHash || dummyHash;
        const ok = await bcryptjs_1.default.compare(password, hashToCheck);
        if (!matched || !ok) {
            recordPasswordFailure(backoffSubject, 'login');
            return res.status(401).json({ error: 'Invalid email or password' });
        }
        clearPasswordFailures(backoffSubject, 'login');
        // Enforce an admin ban/strict/scheduled-delete at the door.
        const ban = activeBan(matched.username);
        if (ban) {
            const label = ban.type === 'strict' ? "You've been permanently banned"
                : ban.type === 'delete' ? 'Your account is scheduled for deletion'
                    : "You've been banned";
            return res.status(403).json({ banned: true, ban, error: label + (ban.reason ? ': ' + ban.reason : '.') });
        }
        const token = issueToken(matched, undefined, { ip: callerIp(req), ua: req.headers['user-agent'] });
        setMediaCookie(res, token); // browser <img> loads authenticate via this cookie
        setAuthCookies(res, token); // browser session (httpOnly) + CSRF token
        rememberAccount(req, res, token);
        return res.status(200).json({
            success: true,
            token,
            user: { id: matched.id, username: matched.username, avatar: matched.avatar || null },
        });
    }
    catch (e) {
        console.error('login error:', e);
        return res.status(500).json({ error: 'Internal server error' });
    }
});
app.post('/logout', requireAuth, (req, res) => {
    const token = req._token || '';
    if (token && tokens.has(token)) {
        const rec = tokens.get(token);
        tokens.delete(token);
        saveTokens();
        if (rec?.tokenId)
            disconnectSockets((d) => d.tokenId === rec.tokenId);
    }
    // Other accounts on this browser stay signed in: land on the next one.
    const rest = jarEntries(req).filter((e) => e.token !== token);
    if (rest.length) {
        writeJar(req, res, rest.map((e) => e.token));
        setMediaCookie(res, rest[0].token);
        setAuthCookies(res, rest[0].token);
        return res.json({ success: true, next: { username: rest[0].rec.username } });
    }
    try {
        res.clearCookie(MEDIA_COOKIE, { path: '/' });
    }
    catch { }
    clearJar(req, res);
    clearAuthCookies(res);
    res.json({ success: true });
});
// ── Session management (active sessions + remote sign-out) ────────────────────
// Force-disconnect live sockets matching a predicate over socket.data.
function disconnectSockets(pred) {
    for (const s of io.sockets.sockets.values()) {
        try {
            if (pred(s.data || {}))
                s.disconnect(true);
        }
        catch { }
    }
}
// A socket's CURRENT deviceId. socket.data.deviceId is a snapshot taken at the
// handshake — but the desktop app connects its socket in parallel with
// /devices/register, so a freshly-issued token gets its deviceId bound a
// moment AFTER the socket connected and the snapshot stays empty forever.
// Resolving through the live token record makes device-targeted emits and
// status checks immune to that race.
function socketDeviceId(d) {
    const rec = d && d.token ? tokens.get(d.token) : undefined;
    return (rec && rec.deviceId) || (d && d.deviceId) || '';
}
// Emit an event to every live socket of one account-device (by deviceId).
function emitToDevice(usernameLc, deviceId, event, payload) {
    if (!deviceId)
        return;
    for (const s of io.sockets.sockets.values()) {
        const d = s.data || {};
        if ((d.username || '').toLowerCase() === usernameLc && socketDeviceId(d) === deviceId) {
            try {
                s.emit(event, payload);
            }
            catch { }
        }
    }
}
// Whether one of the account's trusted devices (other than `exceptDeviceId`) is
// connected right now. A new device waits for approval only when there is a
// device actually there to approve it: an app that was deleted keeps its
// trusted record forever, and nothing can ever approve from it.
function trustedDeviceOnline(u, usernameLc, exceptDeviceId) {
    const trusted = new Set((u.devices || [])
        .filter((d) => d.status === 'trusted' && d.deviceId !== exceptDeviceId)
        .map((d) => d.deviceId));
    if (trusted.size === 0)
        return false;
    for (const s of io.sockets.sockets.values()) {
        const d = s.data || {};
        if ((d.username || '').toLowerCase() === usernameLc && trusted.has(socketDeviceId(d)))
            return true;
    }
    return false;
}
// The account's "main" device — the oldest still-trusted one. Blocking it from
// another device is password-gated and time-capped.
function mainDeviceId(u) {
    if (!u || !Array.isArray(u.devices))
        return null;
    const trusted = u.devices.filter((d) => d.status === 'trusted');
    if (!trusted.length)
        return null;
    trusted.sort((a, b) => (a.addedAt || 0) - (b.addedAt || 0));
    return trusted[0].deviceId;
}
// Delete every token bound to a deviceId and drop its sockets. Returns count.
// This is what makes device-revoke actually terminate the (possibly stolen)
// session — previously revoke only flipped a trust flag.
function killTokensForDevice(deviceId) {
    // Snapshot matching sockets BEFORE deleting tokens — socketDeviceId resolves
    // through the live token record, which is about to disappear.
    const doomed = [];
    for (const s of io.sockets.sockets.values()) {
        if (socketDeviceId(s.data) === deviceId)
            doomed.push(s);
    }
    let n = 0;
    for (const [secret, rec] of tokens.entries()) {
        if (rec.deviceId === deviceId) {
            tokens.delete(secret);
            n++;
        }
    }
    if (n > 0)
        saveTokens();
    // Tell the device it was signed out so its UI reacts instantly, then drop
    // the socket (small delay so the event flushes before the close).
    for (const s of doomed) {
        try {
            s.emit('session:signed_out', { reason: 'revoked' });
        }
        catch { }
    }
    setTimeout(() => { for (const s of doomed) {
        try {
            s.disconnect(true);
        }
        catch { }
    } }, 800);
    return n;
}
// Live per-device status: "displaying" (app foreground), "background" (socket
// alive but backgrounded), or "offline" (no live socket).
function deviceLiveStatus(usernameLc, deviceId) {
    if (!deviceId)
        return 'offline';
    const fg = foregroundedByUser.get(usernameLc);
    let connected = false, foreground = false;
    for (const s of io.sockets.sockets.values()) {
        const d = s.data || {};
        if ((d.username || '').toLowerCase() === usernameLc && socketDeviceId(d) === deviceId) {
            connected = true;
            if (fg?.has(s.id)) {
                foreground = true;
                break;
            }
        }
    }
    return foreground ? 'displaying' : connected ? 'background' : 'offline';
}
// GET /sessions — the caller's active sessions. Never returns the secret token.
app.get('/sessions', requireAuth, async (req, res) => {
    const me = req.auth.userId;
    const meLc = (req.auth.username || '').toLowerCase();
    const thisToken = req._token || '';
    const thisId = tokens.get(thisToken)?.tokenId;
    const u = users.get(meLc);
    const main = mainDeviceId(u);
    const mine = Array.from(tokens.values()).filter((r) => r.userId === me);
    // Resolve every distinct IP AT ONCE. This used to await one lookup per token
    // inside the loop; with a 3s timeout each and a handful of sessions the
    // response outlived the client's own timeout, and the app — which swallows
    // errors into an empty list — showed no sessions at all.
    const ipsToResolve = Array.from(new Set(mine.map((r) => String(r.ip || '').replace(/^::ffff:/, '')).filter(Boolean)));
    const geoByIp = new Map();
    await Promise.all(ipsToResolve.map(async (ip) => {
        try {
            geoByIp.set(ip, locationString(await ipGeolocation(ip)));
        }
        catch { /* noop */ }
    }));
    // Tokens minted before `tokenId` existed have none, and the field is the
    // handle every revoke call uses. Emitting it as undefined dropped it from the
    // JSON, which made the whole list unparseable for clients that require it —
    // so backfill once, here, and persist.
    let backfilled = false;
    for (const rec of mine) {
        if (!rec.tokenId) {
            rec.tokenId = crypto_1.default.randomBytes(16).toString('hex');
            backfilled = true;
        }
    }
    if (backfilled)
        saveTokens();
    const out = [];
    for (const rec of mine) {
        const dev = rec.deviceId ? findDevice(u, rec.deviceId) : undefined;
        const location = geoByIp.get(String(rec.ip || '').replace(/^::ffff:/, '')) || '';
        out.push({
            tokenId: rec.tokenId,
            deviceId: rec.deviceId || '',
            deviceLabel: dev?.label || (rec.deviceId ? 'Device' : 'Legacy session'),
            deviceStatus: dev?.status || null,
            isMain: !!(rec.deviceId && main === rec.deviceId),
            // Device-bound sessions have a live socket to ask about. Browser
            // sessions don't register a device, so they used to hard-code 'offline'
            // and never showed as in-use — fall back to how recently the token
            // touched the server, which `touchToken` refreshes on every request.
            status: rec.deviceId
                ? deviceLiveStatus(meLc, rec.deviceId)
                : (() => {
                    const age = Date.now() - (rec.lastSeenAt || rec.createdAt || 0);
                    if (age < 60_000)
                        return 'displaying';
                    if (age < 60 * 60_000)
                        return 'background';
                    return 'offline';
                })(),
            location,
            ip: rec.ip || null,
            ua: rec.ua || null,
            createdAt: rec.createdAt,
            lastSeenAt: rec.lastSeenAt || rec.createdAt,
            expiresAt: rec.expiresAt || null,
            current: !!(rec.tokenId && rec.tokenId === thisId),
        });
    }
    out.sort((a, b) => b.lastSeenAt - a.lastSeenAt);
    res.json({ sessions: out });
});
// POST /sessions/:tokenId/revoke — kill one session by its non-secret id.
app.post('/sessions/:tokenId/revoke', requireAuth, requireDeviceProof, (req, res) => {
    const found = findTokenById(req.params.tokenId);
    if (!found)
        return res.status(404).json({ error: 'Session not found' });
    const [secret, rec] = found;
    if (rec.userId !== req.auth.userId)
        return res.status(403).json({ error: 'Forbidden' });
    tokens.delete(secret);
    saveTokens();
    // Tell the session's device it was signed out so its UI reacts instantly,
    // then drop its sockets (small delay so the event flushes before the close).
    const matches = (d) => d.tokenId === rec.tokenId || d.token === secret;
    for (const s of io.sockets.sockets.values()) {
        if (matches(s.data || {})) {
            try {
                s.emit('session:signed_out', { reason: 'signed-out' });
            }
            catch { }
        }
    }
    setTimeout(() => disconnectSockets(matches), 800);
    res.json({ success: true });
});
// POST /me/verify-password — confirm the caller knows the account password,
// and nothing else. Unlocking Developer mode has to be gated on the password
// rather than on "is signed in", because a borrowed unlocked session is exactly
// the case it needs to stop. Deliberately mints no token and changes no state,
// so it is safe to call from a settings screen; it shares the same per-account
// backoff as /login so it can't become an easier oracle to brute force.
/**
 * POST /dev/v1/subscribe — turn Alline Developer+ on or off for this account.
 *
 * TESTING ONLY, and deliberately obvious about it: Developer+ is a paid tier and
 * this takes no payment. It exists so the benefits can be exercised end to end
 * before billing is wired up — activating here is what makes the VS Code
 * extension's LIVE preview unlock, because both read the same flag.
 *
 * When billing goes live this route is what gets replaced by a real entitlement
 * check; nothing else has to change, since `developer` is already the only thing
 * anyone reads.
 */
app.post('/dev/v1/subscribe', requireAuth, (req, res) => {
    const meLc = (req.auth.username || '').toLowerCase();
    const u = users.get(meLc);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    // Billing is live: Developer+ is bought, not switched on. This route used to
    // set the flag for any signed-in account, which was fine while there was no
    // way to pay and is a free-money hole now that there is. It stays only for
    // the operators named in ALLINE_DEV_USERS, so the tier can still be exercised
    // end to end without a card.
    if (!DEV_SUBSCRIBERS.has(meLc) && !DEV_SUBSCRIBERS.has(String(u.id).toLowerCase())) {
        return res.status(402).json({
            error: 'payment_required',
            detail: 'Developer+ is a paid subscription. Buy it from Alline Dev → Billing.',
        });
    }
    u.developer = req.body?.active !== false;
    saveUsers();
    res.json({ success: true, developer: u.developer === true, unpaid: true });
});
/**
 * The developer's own debug Mini App — pushed by the VS Code extension, read by
 * every client to draw one extra row in that person's chat list.
 *
 * Scoped to the caller in both directions: there is no id in any of these paths,
 * so one account can neither read nor overwrite another's. That is what makes it
 * safe to run unreviewed code here at all — it can only ever reach the developer
 * who wrote it.
 */
app.put('/dev/v1/debug-app', requireAuth, (req, res) => {
    const meLc = (req.auth.username || '').toLowerCase();
    const manifest = req.body?.manifest;
    const bundle = typeof req.body?.bundle === 'string' ? req.body.bundle : '';
    if (!manifest || typeof manifest !== 'object' || !bundle) {
        return res.status(400).json({ error: 'manifest and bundle are required' });
    }
    if (bundle.length > DEBUG_APP_MAX) {
        return res.status(413).json({ error: 'Bundle is larger than 192KB' });
    }
    const entry = { manifest, bundle, updatedAt: new Date().toISOString() };
    debugApps.set(meLc, entry);
    saveDebugApps();
    // Every client this account is signed in on picks the new build up now, rather
    // than whenever it next happens to refresh its inbox. A debug build that only
    // appears after a restart is not a debugging tool.
    io.to(meLc).emit('debug_app', { app: entry });
    res.json({ success: true });
});
app.get('/dev/v1/debug-app', requireAuth, (req, res) => {
    const app = debugApps.get((req.auth.username || '').toLowerCase()) || null;
    res.json({ app });
});
app.delete('/dev/v1/debug-app', requireAuth, (req, res) => {
    const meLc = (req.auth.username || '').toLowerCase();
    debugApps.delete(meLc);
    saveDebugApps();
    io.to(meLc).emit('debug_app', { app: null });
    res.json({ success: true });
});
/**
 * POST /dev/v1/handoff — mint a one-time code for the dev portal.
 * POST /dev/v1/handoff/exchange — trade it for a session on that host.
 *
 * The exchange is rate limited like the login form: the code is short-lived and
 * single-use, but it is still a credential for the seconds it exists.
 */
app.post('/dev/v1/handoff', requireAuth, (req, res) => {
    const code = crypto_1.default.randomBytes(32).toString('hex');
    devHandoffCodes.set(code, {
        username: (req.auth.username || '').toLowerCase(),
        expires: Date.now() + 90_000,
    });
    res.json({ code, expiresIn: 90 });
});
app.post('/dev/v1/handoff/exchange', authLimiter, (req, res) => {
    const code = String(req.body?.code || '');
    const rec = devHandoffCodes.get(code);
    // Burned on sight, valid or not — a code that survived one look is reusable.
    devHandoffCodes.delete(code);
    if (!rec || rec.expires < Date.now()) {
        return res.status(401).json({ error: 'This sign-in link has expired. Open the portal from Alline again.' });
    }
    const u = users.get(rec.username);
    if (!u)
        return res.status(404).json({ error: 'Account not found' });
    const token = issueToken(u, undefined, { ip: req.ip, ua: 'Alline Dev Portal' });
    res.json({
        token,
        user: { id: u.id, username: u.username, name: u.name || u.username, developer: u.developer === true },
    });
});
/** Everything this account has submitted. File bodies are left out — the
 *  dashboard lists submissions, it does not re-download them. */
app.get('/dev/v1/apps', requireAuth, (req, res) => {
    const mine = loadDevSubmissions().get((req.auth.username || '').toLowerCase()) || [];
    res.json({
        apps: mine.map((a) => {
            const { files, ...rest } = a;
            return { ...rest, fileCount: files.length };
        }),
    });
});
// ─── Mini App metrics ──────────────────────────────────────────────────────
//
// Real counts, recorded as they happen. Before this, `installs` was an integer
// that nothing ever incremented and `rating` was never written — the analytics
// page said so and refused to chart anything, which was the right call.
//
// Shape: a daily aggregate keyed `appId|YYYY-MM-DD`, plus a capped set of
// distinct users per day. Deliberately NOT an event log: a per-open row grows
// without bound and nothing in the dashboard can read an individual open. The
// platform's own analytics store learned this the hard way, so the same two
// disciplines apply here from the start — roll to a daily bucket, and prune.
const DEV_METRICS_FILE = path_1.default.join(dataDir, 'devmetrics.json');
const METRICS_RETENTION_DAYS = 800; // two years, so year-on-year has a year to compare to
const METRICS_UNIQ_CAP = 2000; // per app per day
const devMetrics = readJsonOrBackup(DEV_METRICS_FILE, {});
let devMetricsDirty = false;
const metricDay = (d = new Date()) => d.toISOString().slice(0, 10);
function bumpMetric(appId, kind, userLc) {
    if (!appId)
        return;
    const key = `${appId}|${metricDay()}`;
    const bucket = devMetrics[key] || (devMetrics[key] = { opens: 0, installs: 0, users: [] });
    bucket[kind]++;
    // Distinct users, capped. Past the cap the count is still right; only the
    // uniqueness figure stops growing, which is the honest thing to bound.
    if (userLc && bucket.users.length < METRICS_UNIQ_CAP && !bucket.users.includes(userLc)) {
        bucket.users.push(userLc);
    }
    devMetricsDirty = true;
}
function pruneDevMetrics() {
    const cutoff = metricDay(new Date(Date.now() - METRICS_RETENTION_DAYS * 86400_000));
    let dropped = 0;
    for (const k of Object.keys(devMetrics)) {
        const day = k.slice(k.indexOf('|') + 1);
        if (day && day < cutoff) {
            delete devMetrics[k];
            dropped++;
        }
    }
    if (dropped) {
        devMetricsDirty = true;
        console.log(`[dev] pruned ${dropped} metric day-bucket(s)`);
    }
}
setInterval(() => {
    if (!devMetricsDirty)
        return;
    devMetricsDirty = false;
    try {
        writeJsonAtomic(DEV_METRICS_FILE, devMetrics);
    }
    catch { /* retried next tick */ }
}, 15_000).unref?.();
pruneDevMetrics();
setInterval(pruneDevMetrics, 24 * 60 * 60 * 1000).unref?.();
const MINIAPP_SHARED_FILE = 'miniapp_shared.json';
const MAX_SHARED_ITEM_BYTES = 8 * 1024;
const MAX_SHARED_ITEMS = 5000; // per (app, collection)
const MAX_SHARED_PER_USER = 200; // per (app, collection), per person
const SHARED_COLLECTION_RE = /^[a-z0-9][a-z0-9_-]{0,39}$/i;
function loadShared() {
    const raw = readJsonOrBackup(MINIAPP_SHARED_FILE, []);
    return new Map(raw.map(([appId, cols]) => [appId, new Map(cols)]));
}
function saveShared(store) {
    try {
        writeJsonAtomic(MINIAPP_SHARED_FILE, Array.from(store.entries()).map(([appId, cols]) => [appId, Array.from(cols.entries())]));
    }
    catch (e) {
        console.error('[miniapp] shared save failed', e);
    }
}
/**
 * The same per-Mini-App scoped id the clients compute, so an item posted from
 * Android and read on the web reports the same author.
 */
function scopedAuthorId(appId, usernameLc) {
    return crypto_1.default.createHash('sha256').update(`${appId}|${usernameLc}`).digest('hex').slice(0, 32);
}
function sharedCollection(store, appId, name) {
    let cols = store.get(appId);
    if (!cols) {
        cols = new Map();
        store.set(appId, cols);
    }
    let items = cols.get(name);
    if (!items) {
        items = [];
        cols.set(name, items);
    }
    return items;
}
/** Everything a caller is allowed to see. authorLc never leaves the server. */
function publicSharedItem(item, meLc) {
    // The poster's CURRENT profile picture (unlike the name, a stale avatar is
    // just a broken image), absolute so every client can load it.
    const av = users.get(item.authorLc)?.avatar;
    return {
        id: item.id,
        value: item.value,
        authorId: item.authorId,
        authorName: item.authorName,
        authorAvatar: typeof av === 'string' && av
            ? (/^https:\/\//.test(av) ? av : 'https://allinechat.com' + (av.startsWith('/') ? av : '/' + av))
            : null,
        createdAt: item.createdAt,
        mine: item.authorLc === meLc,
    };
}
/**
 * Resolve a Mini App by slug OR appId.
 *
 * The store addresses apps by slug; the runtime package on each client carries
 * only appId. Both are legitimate names for the same app, and requiring the
 * wrong one at this layer would mean clients inventing a slug they do not have.
 *
 * Built-in apps (public/web/miniapps/index.json) resolve too. They used not to:
 * only store SUBMISSIONS were searched, so a built-in like Clips got "No such
 * app" on every shared-collection read and write — its feed could never fill.
 * A submission with the same id still wins, matching /miniapps/index.json.
 * The routes only ever use `.appId`.
 */
let builtInCache = { at: 0, apps: [] };
function builtInApps() {
    if (Date.now() - builtInCache.at < 60_000)
        return builtInCache.apps;
    let apps = [];
    try {
        const j = JSON.parse(fs_1.default.readFileSync(path_1.default.join(WEB_DIR, 'miniapps', 'index.json'), 'utf-8'));
        apps = Array.isArray(j.apps) ? j.apps : [];
    }
    catch { /* no built-ins */ }
    builtInCache = { at: Date.now(), apps };
    return apps;
}
function findAppByRef(ref) {
    const submitted = findApprovedBySlug(ref) || approvedSubmissions().find((a) => a.appId === ref);
    if (submitted)
        return submitted;
    const b = builtInApps().find((a) => a && (a.id === ref || a.slug === ref));
    return b && typeof b.id === 'string' ? { appId: b.id } : null;
}
// ── WatchTogether: resolve a pasted link before anyone is invited ─────────────
// Answers BEFORE the invite goes out, so "that link can't be played" reaches
// the host instead of a confused friend. The fetch is SSRF-guarded inside
// watch-resolve.ts; this route adds a per-user budget.
const watchResolveBudget = new Map();
app.post('/watch/resolve', requireAuth, async (req, res) => {
    const me = (req.auth.username || '').toLowerCase();
    const now = Date.now();
    const b = watchResolveBudget.get(me);
    if (!b || now - b.at > 60_000)
        watchResolveBudget.set(me, { n: 1, at: now });
    else if (++b.n > 20)
        return res.status(429).json({ ok: false, reason: 'Too many links at once — wait a moment' });
    const url = typeof req.body?.url === 'string' ? req.body.url : '';
    try {
        res.json(await (0, watch_resolve_1.resolveMedia)(url));
    }
    catch {
        res.json({ ok: false, reason: 'Couldn’t open that link' });
    }
});
// Decline from a notification. The app may have been killed — no socket to
// emit on — and a decline that waits for the 40-second ring timeout tells the
// host "missed" when the truth is "no thanks".
app.post('/watch/:id/decline', requireAuth, (req, res) => {
    res.json(watchHub.decline(String(req.params.id || ''), (req.auth.username || '').toLowerCase()));
});
app.get('/miniapps/:slug/shared/:collection', requireAuth, (req, res) => {
    const found = findAppByRef(String(req.params.slug || ''));
    if (!found)
        return res.status(404).json({ error: 'No such app.' });
    const collection = String(req.params.collection || '');
    if (!SHARED_COLLECTION_RE.test(collection))
        return res.status(400).json({ error: 'Bad collection name.' });
    const meLc = (req.auth.username || '').toLowerCase();
    const items = sharedCollection(loadShared(), found.appId, collection);
    const limit = Math.min(Math.max(Number(req.query.limit) || 50, 1), 100);
    const offset = Math.max(Number(req.query.offset) || 0, 0);
    // Newest first is what every feed wants; the array is append-ordered.
    const page = items.slice().reverse().slice(offset, offset + limit);
    res.json({ items: page.map((i) => publicSharedItem(i, meLc)), total: items.length });
});
app.post('/miniapps/:slug/shared/:collection', requireAuth, (req, res) => {
    const found = findAppByRef(String(req.params.slug || ''));
    if (!found)
        return res.status(404).json({ error: 'No such app.' });
    const collection = String(req.params.collection || '');
    if (!SHARED_COLLECTION_RE.test(collection))
        return res.status(400).json({ error: 'Bad collection name.' });
    const value = req.body?.value;
    if (value === undefined)
        return res.status(400).json({ error: 'Nothing to post.' });
    let encoded;
    try {
        encoded = JSON.stringify(value);
    }
    catch {
        return res.status(400).json({ error: 'That value cannot be stored.' });
    }
    if (Buffer.byteLength(encoded) > MAX_SHARED_ITEM_BYTES) {
        return res.status(413).json({ error: 'That item is too large.' });
    }
    const meLc = (req.auth.username || '').toLowerCase();
    const store = loadShared();
    const items = sharedCollection(store, found.appId, collection);
    if (items.length >= MAX_SHARED_ITEMS) {
        return res.status(507).json({ error: 'This collection is full.' });
    }
    if (items.filter((i) => i.authorLc === meLc).length >= MAX_SHARED_PER_USER) {
        return res.status(429).json({ error: 'You have posted the maximum number of items here.' });
    }
    const item = {
        id: crypto_1.default.randomBytes(12).toString('hex'),
        value,
        // Stamped here, from the session. A client-supplied author would let any
        // Mini App post as anybody.
        authorId: scopedAuthorId(found.appId, meLc),
        authorLc: meLc,
        // The name as it stands now, snapshotted onto the item: a feed showing who
        // posted something should not silently rewrite history when they rename.
        authorName: String(users.get(meLc)?.name || req.auth.username || ''),
        createdAt: Date.now(),
    };
    items.push(item);
    saveShared(store);
    res.status(201).json({ item: publicSharedItem(item, meLc) });
});
app.delete('/miniapps/:slug/shared/:collection/:id', requireAuth, (req, res) => {
    const found = findAppByRef(String(req.params.slug || ''));
    if (!found)
        return res.status(404).json({ error: 'No such app.' });
    const collection = String(req.params.collection || '');
    if (!SHARED_COLLECTION_RE.test(collection))
        return res.status(400).json({ error: 'Bad collection name.' });
    const meLc = (req.auth.username || '').toLowerCase();
    const store = loadShared();
    const items = sharedCollection(store, found.appId, collection);
    const at = items.findIndex((i) => i.id === String(req.params.id || ''));
    // Not found and not-yours answer identically. Distinguishing them would let a
    // Mini App probe which ids exist.
    if (at < 0 || items[at].authorLc !== meLc)
        return res.json({ removed: false });
    items.splice(at, 1);
    saveShared(store);
    res.json({ removed: true });
});
/**
 * Record that someone installed a Mini App.
 *
 * Separate from an open on purpose: a client fetching the bundle is a launch,
 * which happens every time it runs. An install happens once and is what the
 * store's install count actually means.
 */
app.post('/miniapps/:slug/install', requireAuth, (req, res) => {
    const found = findApprovedBySlug(String(req.params.slug || ''));
    if (!found)
        return res.status(404).json({ error: 'No such app.' });
    const meLc = (req.auth.username || '').toLowerCase();
    bumpMetric(found.appId, 'installs', meLc);
    // The store's own lifetime counter, which until now was frozen at zero.
    const map = loadDevSubmissions();
    for (const [owner, list] of map) {
        const hit = list.find((a) => a.appId === found.appId);
        if (hit) {
            hit.installs = (hit.installs || 0) + 1;
            saveDevSubmissions(map);
            break;
        }
        void owner;
    }
    res.json({ ok: true });
});
/**
 * The developer's own analytics. Developer+ only.
 *
 * Returns a daily series per app and the period comparisons the dashboard
 * draws, computed here rather than in the browser so every client agrees on
 * what "last month" means.
 *
 * Windows are calendar-aligned, not rolling: "this month vs last month" has to
 * mean the months a person would name, or the comparison is a different number
 * from the one they are checking it against.
 */
app.get('/dev/v1/analytics', requireAuth, (req, res) => {
    const meLc = (req.auth.username || '').toLowerCase();
    const me = users.get(meLc);
    const isPlus = !!me && (me.developer === true ||
        DEV_SUBSCRIBERS.has(String(me.id).toLowerCase()) ||
        DEV_SUBSCRIBERS.has(String(me.username || '').toLowerCase()));
    // 402, not 403: the caller is allowed to ask, they just are not subscribed.
    // The console reads this to draw the upgrade panel rather than an error.
    if (!isPlus)
        return res.status(402).json({ error: 'developer_plus_required' });
    const mine = loadDevSubmissions().get(meLc) || [];
    const appIds = new Set(mine.map((a) => a.appId));
    const days = Math.min(730, Math.max(7, Number(req.query.days) || 30));
    const dayKey = (d) => d.toISOString().slice(0, 10);
    // ── the daily series the chart plots ──────────────────────────────────
    const series = [];
    for (let i = days - 1; i >= 0; i--) {
        const day = dayKey(new Date(Date.now() - i * 86400_000));
        let opens = 0, installs = 0;
        for (const id of appIds) {
            const b = devMetrics[`${id}|${day}`];
            if (b) {
                opens += b.opens;
                installs += b.installs;
            }
        }
        series.push({ day, opens, installs });
    }
    /** Sum one metric across the caller's apps between two ISO days, inclusive. */
    const sumBetween = (fromDay, toDay) => {
        let opens = 0, installs = 0, uniq = 0;
        for (const id of appIds) {
            for (const [k, b] of Object.entries(devMetrics)) {
                if (!k.startsWith(`${id}|`))
                    continue;
                const day = k.slice(k.indexOf('|') + 1);
                if (day < fromDay || day > toDay)
                    continue;
                opens += b.opens;
                installs += b.installs;
                uniq += b.users.length;
            }
        }
        return { opens, installs, uniq };
    };
    const now = new Date();
    const y = now.getUTCFullYear();
    const m = now.getUTCMonth();
    const iso = (yy, mm, dd) => new Date(Date.UTC(yy, mm, dd)).toISOString().slice(0, 10);
    const lastOf = (yy, mm) => new Date(Date.UTC(yy, mm + 1, 0)).getUTCDate();
    const periods = {
        thisMonth: sumBetween(iso(y, m, 1), iso(y, m, lastOf(y, m))),
        lastMonth: sumBetween(iso(y, m - 1, 1), iso(y, m - 1, lastOf(y, m - 1))),
        thisYear: sumBetween(iso(y, 0, 1), iso(y, 11, 31)),
        lastYear: sumBetween(iso(y - 1, 0, 1), iso(y - 1, 11, 31)),
    };
    // ── per-app totals, for the breakdown ─────────────────────────────────
    const perApp = mine.map((a) => {
        let opens = 0, installs = 0;
        for (const [k, b] of Object.entries(devMetrics)) {
            if (!k.startsWith(`${a.appId}|`))
                continue;
            opens += b.opens;
            installs += b.installs;
        }
        return {
            id: a.appId, name: a.name, status: a.status,
            opens, installs,
            lifetimeInstalls: a.installs || 0,
            rating: a.rating, ratingCount: a.ratingCount,
        };
    }).sort((x, z) => z.opens - x.opens);
    res.json({
        series,
        periods,
        apps: perApp,
        // Said out loud rather than implied by an empty chart: there is no
        // developer monetization in Alline yet — no paid apps, no revenue share,
        // no payouts — so there is no profit to report. The console renders this
        // as a stated absence instead of a zero, which would read as "you earned
        // nothing" rather than "this does not exist yet".
        monetization: { available: false, reason: 'no_developer_monetization' },
        // History starts when recording started. Without this the first month
        // looks like a collapse against a "last month" that was never measured.
        since: (() => {
            const daysSeen = Object.keys(devMetrics)
                .filter((k) => appIds.has(k.slice(0, k.indexOf('|'))))
                .map((k) => k.slice(k.indexOf('|') + 1))
                .sort();
            return daysSeen[0] || null;
        })(),
    });
});
// ─── Developer earnings ────────────────────────────────────────────────────
//
// An append-only ledger of money attributable to a developer. Nothing writes to
// it yet: Mini Apps cannot be bought, because the purchase flow and — the real
// blocker — the payout rail do not exist. It is here so the console reads a
// real empty ledger rather than a hardcoded zero, and so the purchase flow has
// somewhere defined to write when it lands.
//
// Amounts are whole US cents. Gross is what the buyer paid; net is what the
// developer is owed after Alline's share and the processor's fee. Both are
// recorded rather than derived, because a rate that changes later must not
// silently restate what someone already earned.
const EARNINGS_FILE = path_1.default.join(dataDir, 'earnings.json');
const earnings = readJsonOrBackup(EARNINGS_FILE, []);
/**
 * The developer's monetization state.
 *
 * Deliberately reports what is NOT possible as well as what is: a page that
 * shows a price field and an earnings total, with no word about payouts, reads
 * as "you are selling" when nobody can buy.
 */
app.get('/dev/v1/monetization', requireAuth, (req, res) => {
    const meLc = (req.auth.username || '').toLowerCase();
    const mine = loadDevSubmissions().get(meLc) || [];
    const rows = earnings.filter((e) => e.ownerLc === meLc);
    const sum = (from) => rows.reduce((n, r) => ((!from || r.at >= from) ? n + r.netUsdCents : n), 0);
    const now = new Date();
    const monthStart = new Date(Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), 1))
        .toISOString().slice(0, 10);
    res.json({
        apps: mine.map((a) => ({
            appId: a.appId,
            name: a.name,
            status: a.status,
            availability: a.availability,
            priceUsdCents: a.priceUsdCents || 0,
        })),
        earnings: {
            lifetimeNetUsdCents: sum(),
            thisMonthNetUsdCents: sum(monthStart),
            rows: rows.slice(-50).reverse(),
        },
        // What a developer needs before money can reach them, stated plainly.
        // `selling` is false for everyone right now and will stay false until the
        // checkout exists — the console renders that rather than implying a sale
        // could happen today.
        payouts: {
            selling: false,
            blockers: [
                'Mini App checkout is not built — nothing can be purchased yet.',
                'No payout rail is connected, so earnings cannot be sent anywhere.',
            ],
            // Alline is Merchant of Record for its own subscriptions through Paddle.
            // Whether a developer sells under that same arrangement or becomes their
            // own seller is an open commercial decision, not something this endpoint
            // should assert.
            merchantOfRecord: 'undecided',
        },
    });
});
// ─── One Mini App: read, edit, list/unlist, withdraw, delete ─────────────────
//
// Name, icon, screenshots and code change only through a new submission, which
// is reviewed. The listing text and category describe the app rather than
// change it, so they apply at once — to the live version too.
const DEV_CATEGORIES = new Set([
    'Utilities', 'Productivity', 'Social', 'Games', 'Entertainment', 'Education', 'Developer Tools',
    'Finance', 'Health & Fitness', 'Photo & Video', 'Music', 'News',
]);
function myDevApp(req) {
    const meLc = (req.auth.username || '').toLowerCase();
    const map = loadDevSubmissions();
    const list = map.get(meLc) || [];
    // By app id (com.example.app) or by record id (what the console's URLs use).
    const ref = String(req.params.appId || '');
    const app_ = list.find((a) => a.appId === ref || a.id === ref) || null;
    return { meLc, map, list, app: app_ };
}
/** Last `days` of opens and installs, oldest first, from the daily metrics. */
function appSeries(appId, days) {
    const out = [];
    for (let i = days - 1; i >= 0; i--) {
        const day = metricDay(new Date(Date.now() - i * 86400000));
        const m = devMetrics[`${appId}|${day}`];
        out.push({ day, opens: m ? m.opens : 0, installs: m ? m.installs : 0, users: m ? m.users.length : 0 });
    }
    return out;
}
function devAppWire(a) {
    const { files, bundle: _b, live, ...rest } = a;
    const manifestFile = files.find((f) => /(^|\/)alline\.json$/.test(f.path));
    let manifest = {};
    try {
        manifest = JSON.parse(manifestFile?.text || '{}');
    }
    catch { /* keep {} */ }
    return {
        ...rest,
        fileCount: files.length,
        files: files.map((f) => ({ path: f.path, bytes: f.text.length })),
        permissions: Array.isArray(manifest.permissions) ? manifest.permissions : [],
        entry: String(manifest.entry || 'app.js'),
        sdk: manifest.sdk || null,
        live: live ? { version: live.version, name: live.name, approvedAt: live.approvedAt } : null,
        inDiscover: (a.status === 'approved' || !!live) && !a.unlisted,
    };
}
app.get('/dev/v1/apps/:appId', requireAuth, (req, res) => {
    const { app: a } = myDevApp(req);
    if (!a)
        return res.status(404).json({ error: 'No such app on your account.' });
    res.json({ app: devAppWire(a), series: appSeries(a.appId, 30) });
});
app.patch('/dev/v1/apps/:appId', requireAuth, (req, res) => {
    const { map, app: a } = myDevApp(req);
    if (!a)
        return res.status(404).json({ error: 'No such app on your account.' });
    const b = req.body || {};
    if (b.description !== undefined) {
        const d = String(b.description || '').trim();
        if (!d)
            return res.status(400).json({ error: 'A description is required.' });
        if (d.length > 1200)
            return res.status(400).json({ error: 'A description is at most 1200 characters.' });
        a.description = d;
        if (a.live)
            a.live.description = d;
    }
    if (b.category !== undefined) {
        const c = String(b.category || '');
        if (!DEV_CATEGORIES.has(c))
            return res.status(400).json({ error: 'Unknown category.' });
        a.category = c;
        if (a.live)
            a.live.category = c;
    }
    if (b.listed !== undefined)
        a.unlisted = !b.listed;
    a.updatedAt = new Date().toISOString();
    saveDevSubmissions(map);
    res.json({ app: devAppWire(a) });
});
/** Take a submission back out of review. A live version, if any, stays live. */
app.post('/dev/v1/apps/:appId/withdraw', requireAuth, (req, res) => {
    const { map, list, app: a } = myDevApp(req);
    if (!a)
        return res.status(404).json({ error: 'No such app on your account.' });
    if (a.status !== 'in_review')
        return res.status(409).json({ error: 'Only a submission that is in review can be withdrawn.' });
    if (a.live) {
        // Back to the version people have; the withdrawn one is discarded.
        const restored = { ...a, ...a.live, status: 'approved', statusNote: undefined, live: undefined };
        restored.updatedAt = new Date().toISOString();
        list[list.indexOf(a)] = restored;
        saveDevSubmissions(map);
        return res.json({ app: devAppWire(restored) });
    }
    a.status = 'draft';
    a.statusNote = undefined;
    a.updatedAt = new Date().toISOString();
    saveDevSubmissions(map);
    res.json({ app: devAppWire(a) });
});
/** Delete the app: out of Discover, off the account. Not undoable. */
app.delete('/dev/v1/apps/:appId', requireAuth, (req, res) => {
    const { meLc, map, list, app: a } = myDevApp(req);
    if (!a)
        return res.status(404).json({ error: 'No such app on your account.' });
    list.splice(list.indexOf(a), 1);
    map.set(meLc, list);
    saveDevSubmissions(map);
    console.log(`[dev] ${meLc} deleted ${a.appId}`);
    res.json({ ok: true });
});
// ─── Inbox ───────────────────────────────────────────────────────────────────
//
// Events that are decided elsewhere are derived here, when the inbox is read,
// from the records themselves: a review decision is written by Alline Advice
// in another process, and a plan change by billing. Each item's id names the
// exact event, so deriving it again is a no-op.
function deriveInbox(meLc) {
    for (const a of loadDevSubmissions().get(meLc) || []) {
        const at = a.reviewedAt;
        if (!at || (a.status !== 'approved' && a.status !== 'rejected'))
            continue;
        const href = `/projects/${a.id}`;
        if (a.status === 'approved') {
            devInbox.notify(meLc, {
                id: `review:${a.appId}:${a.version}:${at}`, kind: 'review', at, level: 0,
                title: `${a.name} ${a.version} was approved`,
                body: a.unlisted
                    ? 'It is approved but unlisted: people who added it get the update; nobody new can find it.'
                    : 'It is live in Discover on every Alline client.',
                href, cta: 'Open app',
            });
        }
        else {
            devInbox.notify(meLc, {
                id: `review:${a.appId}:${a.version}:${at}`, kind: 'review', at, level: 2,
                title: `${a.name} ${a.version} needs changes`,
                body: (a.statusNote ? 'Reviewer: ' + a.statusNote : 'The reviewer sent it back.') +
                    (a.live ? ` Version ${a.live.version} stays live meanwhile.` : ''),
                href, cta: 'Submit a fix',
            });
        }
    }
    const plus = isDevPlus(meLc);
    const seen = devInbox.changed(meLc, 'plus', plus);
    if (seen.changed) {
        devInbox.notify(meLc, {
            id: `plus:${plus ? 'on' : 'off'}:${Date.now()}`, kind: 'account', level: plus ? 0 : 1,
            title: plus ? 'Developer+ is active' : 'Developer+ has ended',
            body: plus
                ? 'LIVE preview, debug builds, analytics, private Mini Apps and the higher API limits are unlocked.'
                : 'Your projects are back on the free limits. Everything you built keeps working.',
            href: '/billing', cta: 'Billing',
        });
    }
    for (const r of sponsorships) {
        if (r.fromLc !== meLc || r.status === 'requested')
            continue;
        devInbox.notify(meLc, {
            id: `sponsor:${r.id}:${r.status}`, kind: 'account', level: r.status === 'active' ? 0 : 1,
            title: r.status === 'active' ? 'Your sponsorship request was accepted' : 'Your sponsorship request was declined',
            body: r.status === 'active'
                ? 'It is active now. The details are on the Monetization page.'
                : 'Alline declined this request. You can apply again with a different tier or note.',
            href: '/monetization', cta: 'Monetization',
        });
    }
}
app.get('/dev/v1/inbox', requireAuth, (req, res) => {
    const meLc = (req.auth.username || '').toLowerCase();
    deriveInbox(meLc);
    res.json(devInbox.list(meLc));
});
app.get('/dev/v1/inbox/unread', requireAuth, (req, res) => {
    const meLc = (req.auth.username || '').toLowerCase();
    deriveInbox(meLc);
    res.json({ unread: devInbox.unread(meLc) });
});
app.post('/dev/v1/inbox/read', requireAuth, (req, res) => {
    const meLc = (req.auth.username || '').toLowerCase();
    const b = req.body || {};
    const ids = b.all === true ? 'all' : (Array.isArray(b.ids) ? b.ids.map(String).slice(0, 500) : []);
    devInbox.markRead(meLc, ids);
    res.json({ unread: devInbox.unread(meLc) });
});
/** Join or leave a beta. Only betas Alline has announced can be joined. */
app.post('/dev/v1/betas/:key', requireAuth, (req, res) => {
    const meLc = (req.auth.username || '').toLowerCase();
    const key = String(req.params.key || '');
    if (!devInbox.shared().some((a) => a.kind === 'beta' && a.betaKey === key)) {
        return res.status(404).json({ error: 'There is no open beta by that name.' });
    }
    res.json({ betas: devInbox.setBeta(meLc, key, (req.body || {}).join !== false) });
});
/** Set an app's price. 0 = free. */
app.post('/dev/v1/apps/:appId/price', requireAuth, (req, res) => {
    const meLc = (req.auth.username || '').toLowerCase();
    const raw = Number((req.body || {}).priceUsdCents);
    if (!Number.isFinite(raw) || raw < 0) {
        return res.status(400).json({ error: 'priceUsdCents must be a whole number of cents, 0 or more.' });
    }
    // A ceiling, because a typo in a price field is a support ticket at best.
    const cents = Math.min(99999, Math.round(raw));
    const map = loadDevSubmissions();
    const list = map.get(meLc) || [];
    const app_ = list.find((a) => a.appId === req.params.appId);
    if (!app_)
        return res.status(404).json({ error: 'No such app.' });
    app_.priceUsdCents = cents;
    app_.updatedAt = new Date().toISOString();
    saveDevSubmissions(map);
    res.json({ ok: true, priceUsdCents: cents });
});
// ─── Sponsorship ───────────────────────────────────────────────────────────
//
// Two directions, one page:
//
//   inbound   a company pays Alline to be sponsored — featured, badged, backed
//   outbound  a company sponsors one of the companies Alline already sponsors
//
// Neither takes a card here, and that is not a shortcut. Sponsorship money is
// large and negotiated: real deals at this size run through an invoice and a
// contract, not a checkout button. So a request creates a durable record AND a
// support thread, which is how it reaches a human who can answer it.
const SPONSOR_FILE = path_1.default.join(dataDir, 'sponsorships.json');
/**
 * The companies Alline sponsors, and who may therefore be sponsored in turn.
 *
 * Curated by Alline, never self-serve: the whole value of the roster is that
 * being on it means something. Read from disk each time so editing the file
 * takes effect without a restart.
 */
const SPONSORED_FILE = path_1.default.join(dataDir, 'sponsored-companies.json');
const sponsorships = readJsonOrBackup(SPONSOR_FILE, []);
const saveSponsorships = () => {
    try {
        writeJsonAtomic(SPONSOR_FILE, sponsorships);
    }
    catch (e) {
        console.error('Failed to save sponsorships:', e);
    }
};
const sponsoredCompanies = () => readJsonOrBackup(SPONSORED_FILE, []);
/**
 * Tiers, in one place so they can be repriced without hunting.
 *
 * These figures are a starting point, not a commercial decision — whoever owns
 * pricing should set them. `minUsdCents` is a floor, not a fixed price: a
 * sponsor naming a larger number is the entire point of a floor.
 */
const SPONSOR_TIERS = [
    { id: 'supporter', name: 'Supporter', minUsdCents: 250000, blurb: 'Listed as a supporter across Alline Dev.' },
    { id: 'partner', name: 'Partner', minUsdCents: 1000000, blurb: 'Featured placement in Discover and the developer console.' },
    { id: 'founding', name: 'Founding', minUsdCents: 2500000, blurb: 'Named on the front page, with a standing say in the roadmap.' },
];
/** Raise a support thread so a request reaches a person, not just a file. */
function raiseSponsorThread(userLc, subject, body) {
    const threads = readSupport();
    const now = new Date().toISOString();
    threads.push({
        id: newId(),
        // Deliberately an ordinary support thread with its own category rather than
        // a new top-level type: Alline Advice already renders these, and widening
        // the union would mean touching every switch that handles it.
        type: 'support',
        user: userLc,
        subject,
        category: 'sponsorship',
        status: 'open',
        createdAt: now,
        updatedAt: now,
        unreadForStaff: true,
        unreadForUser: false,
        meta: { kind: 'sponsorship' },
        messages: [{ from: 'user', text: body, at: now }],
    });
    writeSupport(threads);
}
app.get('/dev/v1/sponsorship', requireAuth, (req, res) => {
    const meLc = (req.auth.username || '').toLowerCase();
    res.json({
        tiers: SPONSOR_TIERS,
        companies: sponsoredCompanies(),
        mine: sponsorships.filter((r) => r.fromLc === meLc).slice(-25).reverse(),
    });
});
/** Ask Alline to sponsor you. */
app.post('/dev/v1/sponsorship/request', requireAuth, (req, res) => {
    const meLc = (req.auth.username || '').toLowerCase();
    const b = req.body || {};
    const tier = SPONSOR_TIERS.find((t) => t.id === String(b.tier || ''));
    if (!tier)
        return res.status(400).json({ error: 'Unknown tier.' });
    const amount = Math.round(Number(b.amountUsdCents));
    if (!Number.isFinite(amount) || amount < tier.minUsdCents) {
        return res.status(400).json({
            error: `${tier.name} starts at $${(tier.minUsdCents / 100).toLocaleString()}.`,
        });
    }
    const note = String(b.note || '').slice(0, 2000);
    const rec = {
        id: newId(), kind: 'inbound', fromLc: meLc, tier: tier.id,
        amountUsdCents: amount, note, status: 'requested', at: new Date().toISOString(),
    };
    sponsorships.push(rec);
    saveSponsorships();
    raiseSponsorThread(meLc, `Sponsorship request — ${tier.name}`, `${meLc} is asking to be sponsored at the ${tier.name} tier ` +
        `($${(amount / 100).toLocaleString()}).\n\n${note || '(no note)'}`);
    res.json({ ok: true, record: rec });
});
/** Sponsor one of the companies Alline sponsors. */
app.post('/dev/v1/sponsorship/pledge', requireAuth, (req, res) => {
    const meLc = (req.auth.username || '').toLowerCase();
    const b = req.body || {};
    const target = sponsoredCompanies().find((c) => c.id === String(b.targetId || ''));
    if (!target)
        return res.status(404).json({ error: 'That company is not on the roster.' });
    const amount = Math.round(Number(b.amountUsdCents));
    if (!Number.isFinite(amount) || amount <= 0) {
        return res.status(400).json({ error: 'Enter an amount.' });
    }
    const note = String(b.note || '').slice(0, 2000);
    const rec = {
        id: newId(), kind: 'outbound', fromLc: meLc, targetId: target.id, tier: 'pledge',
        amountUsdCents: amount, note, status: 'requested', at: new Date().toISOString(),
    };
    sponsorships.push(rec);
    saveSponsorships();
    raiseSponsorThread(meLc, `Sponsorship pledge — ${target.name}`, `${meLc} wants to sponsor ${target.name} ` +
        `($${(amount / 100).toLocaleString()}).\n\n${note || '(no note)'}`);
    res.json({ ok: true, record: rec });
});
const SUBMISSION_MAX_FILES = 200;
const SUBMISSION_MAX_BYTES = 8 * 1024 * 1024;
app.post('/dev/v1/apps', requireAuth, (req, res) => {
    const meLc = (req.auth.username || '').toLowerCase();
    const b = req.body || {};
    const name = String(b.name || '').trim();
    const version = String(b.version || '').trim();
    const description = String(b.description || '').trim();
    if (!name)
        return res.status(400).json({ error: 'A name is required.' });
    if (!/^\d+\.\d+(\.\d+)?$/.test(version)) {
        return res.status(400).json({ error: 'Version must look like 1.0.0.' });
    }
    if (!description)
        return res.status(400).json({ error: 'A description is required.' });
    // Both boxes are the developer's own declaration. Recorded rather than merely
    // required, so there is a record of what was agreed to and when.
    if (b.acceptedTerms !== true || b.confirmedAge !== true) {
        return res.status(400).json({ error: 'Both confirmations are required.' });
    }
    const files = Array.isArray(b.files) ? b.files : [];
    if (!files.length)
        return res.status(400).json({ error: 'Upload your Mini App folder.' });
    if (files.length > SUBMISSION_MAX_FILES) {
        return res.status(413).json({ error: `That folder has more than ${SUBMISSION_MAX_FILES} files.` });
    }
    const manifestFile = files.find((f) => /(^|\/)alline\.json$/.test(String(f.path || '')));
    if (!manifestFile)
        return res.status(400).json({ error: 'No alline.json in that folder.' });
    let manifest;
    try {
        manifest = JSON.parse(String(manifestFile.text || ''));
    }
    catch {
        return res.status(400).json({ error: 'alline.json is not valid JSON.' });
    }
    const entry = String(manifest.entry || 'app.js');
    const entryFile = files.find((f) => String(f.path || '').endsWith(entry));
    if (!entryFile) {
        return res.status(400).json({ error: `alline.json points at "${entry}", which is not in the folder.` });
    }
    // What Discover will actually run. There is no bundler in this process, so an
    // entry that imports other modules cannot be resolved here — and shipping it
    // unresolved would put an app in the store that throws on open. Rejected with
    // the fix, rather than accepted and broken: both LIVE preview and
    // `node miniapps/build.js` already produce a single-file bundle.
    const bundle = String(entryFile.text || '');
    if (/^\s*(import|export)\s/m.test(bundle)) {
        return res.status(400).json({
            error: `"${entry}" uses import/export, which this upload cannot resolve yet. ` +
                `Build it first (LIVE preview in the VS Code extension writes the same bundle) ` +
                `and upload the built file as your entry.`,
        });
    }
    // The icon is what people tap in the store and in their chat list, so it is
    // required rather than optional — an app without one has no identity there.
    const icon = typeof b.icon === 'string' && b.icon.startsWith('data:image/') ? b.icon : '';
    if (!icon)
        return res.status(400).json({ error: 'An app icon is required.' });
    const previews = (Array.isArray(b.previews) ? b.previews : [])
        .filter((p) => typeof p === 'string' && p.startsWith('data:image/'))
        .slice(0, 6);
    const total = files.reduce((n, f) => n + String(f.text || '').length, 0) +
        previews.reduce((n, p) => n + p.length, 0) +
        icon.length;
    if (total > SUBMISSION_MAX_BYTES) {
        return res.status(413).json({ error: 'That submission is larger than 8MB.' });
    }
    const now = new Date().toISOString();
    const appId = String(manifest.id || name.toLowerCase().replace(/[^a-z0-9]+/g, '.'));
    // Re-read here too: a reviewer may have decided on this app while the
    // developer was filling the form in.
    const all = loadDevSubmissions();
    const mine = all.get(meLc) || [];
    // A resubmission of the same app is a new version of it, not a second entry —
    // that is what makes the dashboard's Version column mean anything.
    const existing = mine.find((a) => a.appId === appId);
    const record = {
        id: existing ? existing.id : crypto_1.default.randomBytes(8).toString('hex'),
        appId,
        name,
        description,
        version,
        changelog: String(b.changelog || '').trim(),
        category: String(b.category || manifest.category || 'Utilities'),
        icon,
        bundle,
        previews,
        files: files.map((f) => ({ path: String(f.path || ''), text: String(f.text || '') })),
        status: 'in_review',
        // Developer Pro and Max get priority review: Alline Advice sorts these first.
        priority: ['pro', 'max'].includes(String(billing.devPlanOf(meLc) || '')),
        availability: existing ? existing.availability : 'private',
        rating: existing ? existing.rating : null,
        ratingCount: existing ? existing.ratingCount : 0,
        installs: existing ? existing.installs : 0,
        priceUsdCents: existing ? (existing.priceUsdCents || 0) : 0,
        // The version people have now stays live until this one is approved.
        live: existing ? (existing.status === 'approved' ? liveSnapshot(existing) : existing.live) : undefined,
        unlisted: existing ? existing.unlisted : undefined,
        createdAt: existing ? existing.createdAt : now,
        updatedAt: now,
    };
    if (existing)
        mine[mine.indexOf(existing)] = record;
    else
        mine.push(record);
    all.set(meLc, mine);
    saveDevSubmissions(all);
    console.log(`[dev] submission ${record.appId} v${record.version} from ${meLc} (${files.length} files)`);
    devInbox.notify(meLc, {
        id: `submit:${record.appId}:${record.version}:${now}`, kind: 'review', level: 0,
        title: `${record.name} ${record.version} was submitted for review`,
        body: record.live
            ? `Version ${record.live.version} stays live in Discover until this one is approved.`
            : 'Review usually takes a few days. The decision will appear here.',
        href: `/projects/${record.id}`, cta: 'Open app',
    });
    const { files: _omit, ...listed } = record;
    res.json({ app: { ...listed, fileCount: files.length } });
});
app.post('/me/verify-password', requireAuth, async (req, res) => {
    const meLc = req.auth.username;
    const gate = checkPasswordBackoff(meLc, 'verify-password');
    if (!gate.allowed) {
        return res.status(429).json({ error: 'Too many attempts. Try again later.', retryAfterMs: gate.retryAfterMs });
    }
    const u = users.get((meLc || '').toLowerCase());
    const ok = await verifyAccountPassword(u, req.body?.password);
    if (!ok) {
        recordPasswordFailure(meLc, 'verify-password');
        return res.status(401).json({ error: 'Wrong password' });
    }
    clearPasswordFailures(meLc, 'verify-password');
    res.json({ success: true });
});
// POST /sessions/revoke-all — "sign out everywhere" (password-gated). Keeps the
// current session unless keepCurrent:false.
app.post('/sessions/revoke-all', requireAuth, requireDeviceProof, async (req, res) => {
    const meId = req.auth.userId;
    const meLc = req.auth.username;
    const gate = checkPasswordBackoff(meLc, 'revoke-all');
    if (!gate.allowed) {
        return res.status(429).json({ error: 'Too many attempts. Try again later.', retryAfterMs: gate.retryAfterMs });
    }
    const u = users.get((meLc || '').toLowerCase());
    const ok = await verifyAccountPassword(u, req.body?.password);
    if (!ok) {
        recordPasswordFailure(meLc, 'revoke-all');
        return res.status(401).json({ error: 'Wrong password' });
    }
    clearPasswordFailures(meLc, 'revoke-all');
    const thisToken = req._token || '';
    const keepCurrent = req.body?.keepCurrent !== false;
    let revoked = 0;
    for (const [secret, rec] of tokens.entries()) {
        if (rec.userId !== meId)
            continue;
        if (keepCurrent && secret === thisToken)
            continue;
        tokens.delete(secret);
        revoked++;
    }
    saveTokens();
    const matches = (d) => d.userId === meId && !(keepCurrent && d.token === thisToken);
    for (const s of io.sockets.sockets.values()) {
        if (matches(s.data || {})) {
            try {
                s.emit('session:signed_out', { reason: 'signed-out' });
            }
            catch { }
        }
    }
    setTimeout(() => disconnectSockets(matches), 800);
    res.json({ success: true, revoked });
});
// ── Profile card — SIGN-IN REQUIRED ─────────────────────────────────────────
// This used to be open, to power u.allinechat.com/<username> for anonymous
// visitors. It was also an enumeration oracle: 200 for a real account and 404
// for a missing one, with the account's real name, avatar, bio, posts and
// active stories attached. A wordlist against it mapped the whole user base.
//
// Closed deliberately: nobody outside an authenticated session sees who holds
// an account here. Note that the auth cookie is host-only for the main domain
// (COOKIE_DOMAIN is unset), so it does NOT travel to u.allinechat.com — which
// means that subdomain's profile pages are closed to everyone, by design, not
// only to strangers. profile.js renders the sign-in prompt for the 401.
//
// Username availability during sign-up is served separately below, by an
// endpoint that answers one boolean and discloses nothing else.
app.get('/api/u/:username', requireAuth, (req, res) => {
    const target = String(req.params.username || '').toLowerCase();
    const u = users.get(target);
    if (!u)
        return res.status(404).json({ error: 'Not found' });
    const userPosts = posts
        .filter(p => (p.username || '').toLowerCase() === target)
        .sort((a, b) => new Date(b.createdAt).getTime() - new Date(a.createdAt).getTime())
        .map(p => ({
        id: p.id,
        text: p.text || '',
        mediaUrl: pubImg(p.mediaUrl || null),
        mediaType: p.mediaType || null,
        createdAt: p.createdAt,
        editedAt: p.editedAt || null,
        likes: Array.isArray(p.likes) ? p.likes.length : 0,
    }));
    res.json({
        user: {
            username: u.username,
            name: u.name || u.username,
            plus: badgeOn(u.username),
            avatar: pubImg(u.avatar || null),
            bio: u.bio || '',
        },
        posts: userPosts,
        // Sign each story's media so anonymous viewers can load it (active only, oldest→newest).
        stories: activeStoriesFor(target).map(s => ({ ...s, mediaUrl: pubImg(s.mediaUrl || null) })),
    });
});
// ── Username availability (NO auth, by necessity) ───────────────────────────
// Sign-up has no token yet, so something must answer "is this name free?".
// That question is unavoidably an existence oracle — every signup form on the
// internet has this property — so the job here is to make it the CHEAPEST
// possible one: a single boolean, no name, no avatar, no bio, no posts, no
// stories, and no status-code difference to read. Walking it yields a list of
// taken strings and nothing about the people behind them, and guard.ts bans an
// address that walks it fast enough to matter.
app.get('/api/username-free/:username', (req, res) => {
    const raw = String(req.params.username || '').toLowerCase().trim();
    // An invalid handle can never be free; answering "false" keeps the reply's
    // shape identical whatever is asked.
    const valid = /^[a-z0-9._]{3,30}$/.test(raw);
    res.json({ free: valid ? !users.has(raw) : false });
});
// Public preview of a group invite (NO auth) — powers a "you've been invited"
// landing before sign-in, and lets a signed-in client confirm a code resolves.
app.get('/api/invite/:code', (req, res) => {
    const code = String(req.params.code || '');
    const g = chats.find((c) => c.isGroup && c.inviteCode === code);
    if (!g)
        return res.status(404).json({ error: 'Invalid invite' });
    res.json({
        id: g.id,
        name: g.name || 'Group',
        avatar: pubImg(g.avatar || null),
        description: g.description || '',
        memberCount: Array.isArray(g.participants) ? g.participants.length : 0,
        visibility: g.visibility || 'private',
        isChannel: g.isChannel === true,
    });
});
// Server-rendered group-invite landing (PUBLIC). Injects Open Graph / Twitter
// tags from the group so the link unfurls richly when shared, then hands off to
// join.js for the live join UI. Always 200 (even on a bad code) so the page can
// render its own "invite not found" state.
app.get('/join/:code', (req, res) => {
    const code = String(req.params.code || '');
    // Invite links live on u.allinechat.com only — bounce the apex (and any other
    // host) to the canonical u. URL.
    if (req.hostname !== 'u.allinechat.com') {
        return res.redirect(301, 'https://u.allinechat.com/join/' + encodeURIComponent(code));
    }
    const file = path_1.default.join(WEB_DIR, 'join.html');
    if (!fs_1.default.existsSync(file))
        return res.redirect('https://allinechat.com');
    const g = chats.find((c) => c.isGroup && c.inviteCode === code);
    const esc = (s) => String(s)
        .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    const abs = (u) => /^https?:\/\//.test(u) ? u : 'https://allinechat.com' + (u.startsWith('/') ? u : '/' + u);
    const count = g && Array.isArray(g.participants) ? g.participants.length : 0;
    const isChannel = !!(g && g.isChannel);
    const memberWord = isChannel
        ? `${count} subscriber${count === 1 ? '' : 's'}`
        : `${count} member${count === 1 ? '' : 's'}`;
    const kindLabel = g
        ? (isChannel
            ? (g.visibility === 'public' ? 'Public channel' : 'Private channel')
            : (g.visibility === 'public' ? 'Public group' : 'Private group'))
        : '';
    const noun = isChannel ? 'channel' : 'group';
    const title = g ? `Join “${g.name}” on Alline` : `Join a ${noun} on Alline`;
    const desc = g
        ? (g.description && String(g.description).trim() ? String(g.description).trim() : `${kindLabel} · ${memberWord}`)
        : `This invite link lets you join a ${noun} on Alline.`;
    // Sign the avatar so the gated /images route serves it to the anonymous
    // crawlers that fetch og:image for link unfurls.
    const ogImage = g && g.avatar ? abs(signImageUrl(g.avatar, MEDIA_PUBLIC_TTL_MS)) : 'https://allinechat.com/favicon.png';
    const ogUrl = `https://u.allinechat.com/join/${encodeURIComponent(code)}`;
    const html = fs_1.default.readFileSync(file, 'utf-8')
        .replace(/__V__/g, BUILD_ID)
        .replace(/__OG_TITLE__/g, esc(title))
        .replace(/__OG_DESC__/g, esc(desc))
        .replace(/__OG_IMAGE__/g, esc(ogImage))
        .replace(/__OG_URL__/g, esc(ogUrl));
    res.set('Cache-Control', 'no-cache, no-store, must-revalidate');
    res.type('html').send(html);
});
// ── Ban appeal (NO auth) ────────────────────────────────────────────────────
// A banned user has no valid session, so this can't sit behind requireAuth. We
// only accept an appeal for a username that actually has an active moderation
// record (nothing to appeal otherwise), rate-limit by IP, and fold repeat
// submissions into the one open appeal thread so people can't flood the inbox.
app.post('/appeal', authLimiter, (req, res) => {
    const username = String((req.body && req.body.username) || '').trim();
    const message = String((req.body && req.body.message) || '').trim();
    if (!username || !message)
        return res.status(400).json({ error: 'username and message are required' });
    if (message.length > 5000)
        return res.status(400).json({ error: 'Message too long' });
    const rec = readModeration()[username.toLowerCase()];
    if (!rec)
        return res.status(400).json({ error: 'There is no active action on this account to appeal.' });
    const now = new Date().toISOString();
    const all = readSupport();
    let t = all.find(x => x.type === 'appeal' && (x.user || '').toLowerCase() === username.toLowerCase() &&
        (x.status === 'open' || x.status === 'pending'));
    if (t) {
        t.messages.push({ from: 'user', author: username, text: message.slice(0, 5000), at: now });
        t.updatedAt = now;
        t.unreadForStaff = true;
        writeSupport(all);
        adviceStaffNotify?.(t);
    }
    else {
        t = newSupportThread({
            type: 'appeal', user: username, text: message,
            subject: 'Ban appeal — @' + username, category: rec.type,
            meta: { banType: rec.type, banReason: rec.reason || '', appealable: rec.appealable !== false },
        });
    }
    res.json({ ok: true, id: t.id });
});
// ── Alline Advice public endpoints (advice.allinechat.com) — NO auth ──────────
const adviceLimiter = (0, express_rate_limit_1.default)({
    windowMs: 60_000, max: 40, standardHeaders: true, legacyHeaders: false, keyGenerator: rateKey,
    message: { error: 'Too many requests, slow down.' },
});
// Mint (or resume, if the client kept its token) an anonymous guest session.
// Always reports current ban status so the client can show the blocked state
// immediately, without needing a failed send first.
app.post('/advice/session', adviceLimiter, (req, res) => {
    const banned = activeAdviceBan(guestClientIp(req));
    const existing = verifyAdviceToken(req.body && req.body.token);
    if (existing)
        return res.json({ token: req.body.token, guestId: existing, banned });
    const s = mintAdviceToken();
    res.json({ ...s, banned });
});
// Current live-chat transcript for a guest.
app.get('/advice/chat/messages', (req, res) => {
    const guestId = verifyAdviceToken(req.query.token);
    if (!guestId)
        return res.status(401).json({ error: 'bad token' });
    const banned = activeAdviceBan(guestClientIp(req));
    const t = readSupport().find(x => x.meta && x.meta.guestId === guestId);
    res.json(t ? { ...shapeAdviceThread(t), banned } : { status: 'open', messages: [], banned });
});
// Guest → staff live-chat message. Blocked entirely if the visitor's IP is banned.
app.post('/advice/chat/send', adviceLimiter, (req, res) => {
    const guestId = verifyAdviceToken(req.body && req.body.token);
    if (!guestId)
        return res.status(401).json({ error: 'bad token' });
    const ip = guestClientIp(req);
    const banned = activeAdviceBan(ip);
    if (banned)
        return res.status(403).json({ error: 'blocked', banned });
    const text = String((req.body && req.body.text) || '').trim();
    if (!text)
        return res.status(400).json({ error: 'Message is empty' });
    const t = appendGuestMessage(guestId, text.slice(0, 5000), ip, req.body && req.body.name);
    res.json(shapeAdviceThread(t));
});
// One-shot forms: "Have a question?", Report, and Feedback → a support/report thread.
// Also blocked for a banned IP — a determined visitor can't just switch to the
// form to route around a live-chat ban.
app.post('/advice/inbox', adviceLimiter, (req, res) => {
    const ip = guestClientIp(req);
    const banned = activeAdviceBan(ip);
    if (banned)
        return res.status(403).json({ error: 'blocked', banned });
    const b = req.body || {};
    const kind = ['question', 'report', 'feedback'].includes(String(b.kind)) ? String(b.kind) : 'question';
    const name = String(b.name || '').slice(0, 60).trim();
    const email = String(b.email || '').slice(0, 120).trim();
    const subject = String(b.subject || '').slice(0, 200).trim();
    const text = String(b.text || '').trim();
    if (!text)
        return res.status(400).json({ error: 'Please enter a message.' });
    const now = new Date().toISOString();
    const all = readSupport();
    const t = {
        id: newId(), type: kind === 'report' ? 'report' : 'support',
        user: name ? `${name} (guest)` : 'Guest',
        subject: subject || (kind === 'report' ? 'Report' : kind === 'feedback' ? 'Feedback' : 'Question'),
        category: kind, status: 'open', createdAt: now, updatedAt: now,
        unreadForStaff: true, unreadForUser: false,
        meta: { guest: true, kind, email: email || undefined, ip },
        messages: [{ from: 'user', author: name || 'Guest', text: text.slice(0, 5000), at: now }],
    };
    all.push(t);
    writeSupport(all);
    adviceStaffNotify?.(t);
    res.json({ ok: true, id: t.id });
});
// ── Alline Advice — staff mobile app (see advicestaff.ts) ────────────────────
// Its own Bearer-token auth (a single operator credential), so it mounts here,
// before the requireAuth wall below, same as the guest routes above.
const adviceStaff = (0, advicestaff_1.createAdviceStaff)({
    dataDir,
    readJsonOrBackup,
    writeJsonAtomic,
    readSupport,
    writeSupport,
    isBackedOff: (key, endpoint) => !checkPasswordBackoff(key, endpoint).allowed,
    recordFailure: (key, endpoint) => { recordPasswordFailure(key, endpoint); },
    clearFailures: clearPasswordFailures,
    authLimiter,
    sendPush: fcm_1.sendPush,
});
adviceStaff.registerRoutes(app);
adviceStaff.onDeliverReply(deliverLatestMessage);
adviceStaffNotify = adviceStaff.notifyStaff;
// All endpoints below this require auth.
app.use(generalLimiter);
// Alline Bots: the Bot API carries its own token (signed-in routes: after the CSRF gate).
bots.registerPublicRoutes(app);
const linkNonces = new Map();
const LINK_TTL_MS = 3 * 60_000;
function sweepLinkNonces() {
    const cutoff = Date.now() - LINK_TTL_MS;
    for (const [k, v] of linkNonces)
        if (v.createdAt < cutoff)
            linkNonces.delete(k);
}
setInterval(sweepLinkNonces, 60_000).unref();
/** Browser: "I'm waiting on this nonce." */
app.post('/link/start', (req, res) => {
    const nonce = String((req.body || {}).nonce || '').slice(0, 128);
    if (nonce.length < 8)
        return res.status(400).json({ error: 'bad nonce' });
    sweepLinkNonces();
    if (linkNonces.size > 5000)
        return res.status(503).json({ error: 'busy' });
    linkNonces.set(nonce, { createdAt: Date.now() });
    res.json({ success: true, expiresIn: LINK_TTL_MS });
});
/** Browser polls this; the token is handed over exactly once. */
app.get('/link/poll', (req, res) => {
    const nonce = String(req.query.nonce || '');
    const entry = linkNonces.get(nonce);
    if (!entry)
        return res.status(404).json({ error: 'expired' });
    if (!entry.token)
        return res.json({ pending: true });
    linkNonces.delete(nonce);
    // Same as /login: the browser authenticates by httpOnly cookie, not by the
    // Bearer token alone. Handing back only the token left the SPA with a
    // localStorage session the server didn't recognise — it rendered once, then
    // the first cookie-authenticated call 401'd and signed the user straight out.
    setAuthCookies(res, entry.token);
    rememberAccount(req, res, entry.token);
    res.json({ pending: false, token: entry.token, user: entry.user });
});
/**
 * GET /dev/v1/status?userId=… — what the VS Code extension is allowed to do.
 *
 * Mounted BEFORE requireAuth: an editor extension has no Alline session, only
 * the user id a person copied out of Settings → Account. That is the whole
 * reason this is keyed on the id.
 *
 * It therefore answers as little as possible — whether the id exists, the
 * display name to greet them with, and one boolean entitlement. No email, no
 * phone, no token, and nothing that could be used to act as the account. The
 * id is an identifier, not a credential, and this endpoint treats it that way.
 *
 * `developer` is read from an allowlist rather than from billing because
 * Alline Developer is not sellable yet — there is no subscription to look up,
 * and inventing one would make the extension lie about what it can do.
 */
const DEV_SUBSCRIBERS = new Set(String(process.env.ALLINE_DEV_USERS || '')
    .split(',')
    .map((v) => v.trim().toLowerCase())
    .filter(Boolean));
/**
 * POST /dev/v1/session — sign the VS Code extension in from a user id.
 *
 * The id is the ONLY credential here, which makes it a secret: anyone holding it
 * can obtain a full session for that account. That is a product decision (ids are
 * no longer shareable); this endpoint is where it has to be honoured, so it is
 * rate limited like the login form and the token it mints is an ordinary session
 * that shows up in Settings -> Active Sessions and can be revoked from there.
 *
 * If ids ever become public again, this route has to be deleted, not softened.
 */
app.post('/dev/v1/session', authLimiter, (req, res) => {
    const wanted = String(req.body?.userId || '').trim();
    if (!wanted)
        return res.status(400).json({ error: 'userId is required' });
    let match = null;
    for (const u of users.values()) {
        if (u.id === wanted || u.username === wanted.toLowerCase()) {
            match = u;
            break;
        }
    }
    if (!match)
        return res.status(404).json({ error: 'No account with that ID' });
    const token = issueToken(match, undefined, {
        ip: req.ip,
        ua: 'Alline Dev (VS Code)',
    });
    res.json({ token, user: { id: match.id, username: match.username, name: match.name || match.username } });
});
app.get('/dev/v1/status', authLimiter, (req, res) => {
    const wanted = String(req.query.userId || '').trim();
    if (!wanted)
        return res.status(400).json({ error: 'userId is required' });
    let match = null;
    for (const u of users.values()) {
        if (u.id === wanted || u.username === wanted.toLowerCase()) {
            match = u;
            break;
        }
    }
    if (!match)
        return res.json({ found: false });
    res.json({
        found: true,
        username: match.username,
        name: match.name || match.username,
        developer: match.developer === true ||
            DEV_SUBSCRIBERS.has(String(match.id).toLowerCase()) ||
            DEV_SUBSCRIBERS.has(String(match.username).toLowerCase()),
    });
});
// ─── Key transparency: public on purpose — anyone can audit the log ───────
app.get('/kt/key', (_req, res) => {
    if (!kt)
        return res.status(503).json({ error: 'key transparency unavailable' });
    res.json({ alg: 'ECDSA-P256-SHA256', key: kt.publicKey });
});
app.get('/kt/sth', (_req, res) => {
    if (!kt)
        return res.status(503).json({ error: 'key transparency unavailable' });
    res.set('Cache-Control', 'no-store');
    res.json(kt.signedHead());
});
app.get('/kt/entries', (req, res) => {
    if (!kt)
        return res.status(503).json({ error: 'key transparency unavailable' });
    const from = Number(req.query.from) || 0;
    const limit = Number(req.query.limit) || 500;
    res.set('Cache-Control', 'no-store');
    res.json({ from, entries: kt.range(from, limit) });
});
app.use(requireAuth);
// CSRF double-submit — only for BROWSER (cookie-authenticated) mutations. The
// auth cookie is SameSite=Strict (already blocks cross-site sends); this is
// defense-in-depth: the SPA echoes the readable csrf cookie as an X-CSRF
// header, which a cross-origin attacker can't read. Native (Bearer) clients
// and safe methods (GET/HEAD/OPTIONS) are exempt.
app.use((req, res, next) => {
    if (!req.authViaCookie)
        return next();
    if (req.method === 'GET' || req.method === 'HEAD' || req.method === 'OPTIONS')
        return next();
    const cookieCsrf = getCookie(req, CSRF_COOKIE);
    const headerCsrf = req.headers['x-csrf'] || '';
    if (cookieCsrf && headerCsrf && cookieCsrf === headerCsrf)
        return next();
    return res.status(403).json({ error: 'CSRF check failed' });
});
// Alline Plus billing — session-authenticated API (checkout, verify, restore,
// status, cancel, promo). Sits behind requireAuth + the CSRF gate above.
billing.registerAuthedRoutes(app);
age.registerAuthedRoutes(app);
btw.registerAuthedRoutes(app);
bots.registerAuthedRoutes(app);
// Alline APIs console: create projects, mint and revoke API keys, read usage.
// Authenticated by the developer's own Alline session — never by an API key,
// so a leaked project key can't be used to mint more keys for itself.
platform.registerConsoleRoutes(app, requireAuth);
// Parental controls — guardian links between accounts (see family.ts).
const family = (0, family_1.createFamily)({
    dataDir,
    readJsonOrBackup,
    writeJsonAtomic,
    getUser: (uLc) => users.get(uLc),
    verifyPassword: verifyAccountPassword,
    createAccount: (u, e, p) => createAccount(u, e, p),
    emitToUser: (uLc, event, payload) => io.to(uLc).emit(event, payload),
    isBackedOff: (uLc, endpoint) => !checkPasswordBackoff(uLc, endpoint).allowed,
    recordFailure: (uLc, endpoint) => { recordPasswordFailure(uLc, endpoint); },
    clearFailures: clearPasswordFailures,
    authLimiter,
});
family.registerAuthedRoutes(app);
family.registerScreenTimeRoutes(app);
// POST /me/password — change the account password. Re-verifies the current
// password, updates the bcrypt hash, and signs out every OTHER session (a
// password change should evict anyone who copied the old token). Device-proof
// gated like other sensitive mutations.
app.post('/me/password', requireDeviceProof, async (req, res) => {
    const meLc = req.auth.username;
    const u = users.get((meLc || '').toLowerCase());
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    const current = String(req.body?.currentPassword || '');
    const next = String(req.body?.newPassword || '');
    if (next.length < 10)
        return res.status(400).json({ error: 'New password must be at least 10 characters' });
    const gate = checkPasswordBackoff(meLc, 'password');
    if (!gate.allowed) {
        return res.status(429).json({ error: 'Too many attempts. Try again later.', retryAfterMs: gate.retryAfterMs });
    }
    const ok = await verifyAccountPassword(u, current);
    if (!ok) {
        recordPasswordFailure(meLc, 'password');
        return res.status(401).json({ error: 'Wrong current password' });
    }
    clearPasswordFailures(meLc, 'password');
    u.passwordHash = await bcryptjs_1.default.hash(next, 12);
    saveUsers();
    // Evict every other session (keep the caller's current one).
    const thisToken = req._token || '';
    const meId = req.auth.userId;
    let revoked = 0;
    for (const [secret, rec] of tokens.entries()) {
        if (rec.userId === meId && secret !== thisToken) {
            tokens.delete(secret);
            revoked++;
        }
    }
    saveTokens();
    disconnectSockets((d) => d.userId === meId && d.token !== thisToken);
    res.json({ success: true, otherSessionsRevoked: revoked });
});
// Which of the given media URLs are classified 18+ (nudity/porn or gore/violence).
// The client covers these when "Show 18+ content" is off. Works with E2E chats:
// the URL isn't secret (the client fetches the image from it anyway).
app.post('/media/flags', (req, res) => {
    const urls = Array.isArray(req.body?.urls) ? req.body.urls : [];
    const sensitive = urls.filter((u) => typeof u === 'string' && sensitiveMedia.has(u));
    // Returned alongside so a client can never uncover on stale local state: the
    // verdict travels with the flags it applies to.
    res.json({ sensitive, ageVerified: age.isVerified(req.auth.username) });
});
// ── Support inbox (user side) — feeds "Alline Advice" ───────────────────────
// Open a support ticket.
app.post('/support', (req, res) => {
    const username = req.auth.username;
    const subject = String((req.body && req.body.subject) || '').trim();
    const message = String((req.body && req.body.message) || '').trim();
    const category = String((req.body && req.body.category) || '').trim();
    if (!message)
        return res.status(400).json({ error: 'Message is required' });
    const t = newSupportThread({
        type: 'support', user: username, text: message,
        subject: subject || category || 'Support request', category,
    });
    res.json({ ok: true, id: t.id });
});
// Report another user / a piece of content.
app.post('/report', (req, res) => {
    const username = req.auth.username;
    const targetUser = String((req.body && req.body.targetUser) || '').trim();
    const message = String((req.body && (req.body.message || req.body.reason)) || '').trim();
    const category = String((req.body && req.body.category) || '').trim();
    const messageId = String((req.body && req.body.messageId) || '').trim();
    const snippet = String((req.body && req.body.snippet) || '').slice(0, 300);
    if (!message && !targetUser)
        return res.status(400).json({ error: 'Nothing to report' });
    const t = newSupportThread({
        type: 'report', user: username, text: message || '(no description)',
        subject: targetUser ? 'Report — @' + targetUser : 'Content report',
        category, meta: { targetUser, messageId, snippet, category },
    });
    res.json({ ok: true, id: t.id });
});
// The user's own threads (marks staff replies as read).
app.get('/support/mine', (req, res) => {
    const username = req.auth.username;
    const mine = supportForUser(username);
    const all = readSupport();
    let changed = false;
    for (const t of all) {
        if ((t.user || '').toLowerCase() === username.toLowerCase() && t.unreadForUser) {
            t.unreadForUser = false;
            changed = true;
        }
    }
    if (changed)
        writeSupport(all);
    res.json({ threads: mine.map(shapeThreadForUser), unread: 0 });
});
// User adds another message to their own thread.
app.post('/support/:id/reply', (req, res) => {
    const username = req.auth.username;
    const message = String((req.body && (req.body.message || req.body.text)) || '').trim();
    if (!message)
        return res.status(400).json({ error: 'Message is empty' });
    const all = readSupport();
    const t = all.find(x => x.id === req.params.id);
    if (!t || (t.user || '').toLowerCase() !== username.toLowerCase())
        return res.status(404).json({ error: 'Not found' });
    const now = new Date().toISOString();
    t.messages.push({ from: 'user', author: username, text: message.slice(0, 5000), at: now });
    t.updatedAt = now;
    t.unreadForStaff = true;
    if (t.status === 'resolved' || t.status === 'closed')
        t.status = 'open';
    writeSupport(all);
    adviceStaffNotify?.(t);
    res.json({ ok: true, thread: shapeThreadForUser(t) });
});
// ── In-app support live chat (authed) ───────────────────────────────────────
// The "Alline Advice" row in the chat list. One continuous thread per user —
// found by username, never by a client-remembered id — mirroring exactly how
// the anonymous guest widget finds its thread by guestId (appendGuestMessage
// above). That means a reinstall or cleared local state can never orphan the
// conversation: the server is the only thing that needs to know it exists.
//
// Distinguished from an ordinary ticket (created via POST /support) by
// category `'live-chat'` with no `meta.guestId` — the same marker the guest
// widget uses, just keyed by an authenticated username instead.
function findUserLiveChatThread(username) {
    const lc = username.toLowerCase();
    return readSupport().find((t) => t.type === 'support' && t.category === 'live-chat' && !(t.meta && t.meta.guestId) &&
        (t.user || '').toLowerCase() === lc);
}
function shapeUserLiveChat(t) {
    if (!t)
        return { id: null, status: 'open', unread: false, messages: [] };
    return {
        id: t.id, status: t.status, unread: t.unreadForUser,
        messages: (t.messages || []).map(m => ({
            from: m.from, author: m.from === 'staff' ? 'Alline Advice' : t.user, text: m.text, at: m.at,
        })),
    };
}
// Opening the screen reads the transcript and marks it read.
app.get('/support/chat/messages', (req, res) => {
    const username = req.auth.username;
    const t = findUserLiveChatThread(username);
    if (t && t.unreadForUser) {
        const all = readSupport();
        const match = all.find(x => x.id === t.id);
        if (match) {
            match.unreadForUser = false;
            writeSupport(all);
        }
    }
    res.json(shapeUserLiveChat(t));
});
// Send a message — creates the thread on first use, reopens it if it had
// been marked resolved/closed, and wakes the Alline Advice staff app exactly
// like every other inbound support message (see adviceStaffNotify above).
app.post('/support/chat/send', (req, res) => {
    const username = req.auth.username;
    const text = String((req.body && (req.body.text || req.body.message)) || '').trim();
    if (!text)
        return res.status(400).json({ error: 'Message is empty' });
    const all = readSupport();
    let t = all.find((x) => x.type === 'support' && x.category === 'live-chat' && !(x.meta && x.meta.guestId) &&
        (x.user || '').toLowerCase() === username.toLowerCase());
    const now = new Date().toISOString();
    if (!t) {
        t = {
            id: newId(), type: 'support', user: username,
            subject: 'Live chat', category: 'live-chat', status: 'open',
            createdAt: now, updatedAt: now, unreadForStaff: true, unreadForUser: false,
            meta: {}, messages: [],
        };
        all.push(t);
    }
    t.messages.push({ from: 'user', author: username, text: text.slice(0, 5000), at: now });
    t.updatedAt = now;
    t.unreadForStaff = true;
    if (t.status === 'resolved' || t.status === 'closed')
        t.status = 'open';
    writeSupport(all);
    adviceStaffNotify?.(t);
    res.json(shapeUserLiveChat(t));
});
// ── Calls / SFU (LiveKit) ───────────────────────────────────────────────────
// Tells the client whether group SFU calling is available (feature flag) and
// the signaling URL to dial.
app.get('/calls/config', (_req, res) => {
    res.json({ sfu: livekitReady(), url: livekitReady() ? LIVEKIT_URL : null });
});
// Mint a LiveKit join token for a GROUP call room. The room is derived from the
// chatId and the caller MUST be a member of that group — no room-squatting.
app.post('/calls/token', async (req, res) => {
    if (!livekitReady())
        return res.status(503).json({ error: 'Group calling is not available' });
    const me = req.auth.username.toLowerCase();
    const { chatId } = req.body || {};
    if (typeof chatId !== 'string' || !chatId)
        return res.status(400).json({ error: 'chatId required' });
    const group = chats.find((c) => c.id === chatId && c.isGroup);
    if (!group)
        return res.status(404).json({ error: 'Group not found' });
    if (!Array.isArray(group.participants) || !group.participants.some((p) => (p || '').toLowerCase() === me)) {
        return res.status(403).json({ error: 'Not a member of this group' });
    }
    const room = groupRoomName(chatId);
    const token = await mintLivekitToken(req.auth.username, room);
    if (!token)
        return res.status(503).json({ error: 'Could not issue a call token' });
    res.json({ token, url: LIVEKIT_URL, room, identity: req.auth.username });
});
app.get('/me', (req, res) => {
    const u = users.get(req.auth.username);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    res.json({
        id: u.id,
        username: u.username,
        name: u.name || u.username,
        avatar: u.avatar || null,
        banner: u.banner || null,
        bio: u.bio || '',
        profileMusic: u.profileMusic || null,
        profilePlaylist: u.profilePlaylist || [],
        // When the next change becomes allowed (epoch ms; 0 = allowed now). The
        // client uses these to show/disable the rename controls + a countdown.
        nameChangeAllowedAt: cooldownAllowedAt(u.nameChangedAt, NAME_COOLDOWN_MS),
        usernameChangeAllowedAt: cooldownAllowedAt(u.usernameChangedAt, USERNAME_COOLDOWN_MS),
        // Alline Plus entitlement — server-verified only (billing.ts). Clients
        // seed from this at startup and live-update via the 'plus:status' socket
        // event; they never decide entitlement themselves.
        plus: billing.isPlus(u.username),
        plusInfo: billing.statusPayload((u.username || '').toLowerCase()),
        // Whether the ✦ badge is shown to other people. Defaults ON for
        // subscribers — the perk should be visible without hunting for a switch.
        plusBadge: u.plusBadge !== false,
        callPrivacy: u.callPrivacy || 'Everyone',
        status: u.status || { kind: 'online' },
        incognito: !!u.incognito,
        statuses: Array.isArray(u.statuses) ? u.statuses : [],
        // The account page shows these. They were missing from this payload, so the
        // client had nothing to display and always fell back to "No email linked".
        // Only ever returned to the account's OWN session — never in the user
        // directory or any peer-facing payload.
        email: u.email || null,
        phoneNumber: u.phoneNumber || null,
        // Age assurance verdict (see age.ts). A boolean plus how it was reached —
        // never a birthdate, never biometric data.
        age: age.statusFor(u.username),
        // Security → Maximum encryption. Drives the cascade wire format and the
        // single-device rule; the client mirrors it but the server is authority.
        maxEncryption: u.maxEncryption === true,
        // btw on Alline: the betas this account joined. The apps switch those
        // features on from this list; changes arrive live as the 'betas' event.
        betas: btw.betasOf((u.username || '').toLowerCase()),
    });
});
/**
 * Settings → Calls & Video → "Who Can Call Me". Enforced HERE, not on the
 * caller's device: a client-side check would be trivially bypassed by a
 * modified app, and the whole point is to stop unwanted calls reaching you.
 *   'Everyone'    – anyone may call (default)
 *   'My contacts' – only people you already have an accepted chat with
 *   'Nobody'      – no incoming calls
 */
function callAllowed(callerLc, calleeLc) {
    const u = users.get(calleeLc);
    const mode = (u?.callPrivacy || 'Everyone');
    if (mode === 'Nobody')
        return false;
    if (mode === 'My contacts') {
        return chats.some((c) => !c.isGroup && c.status === 'accepted' &&
            Array.isArray(c.participants) &&
            c.participants.some((p) => (p || '').toLowerCase() === callerLc) &&
            c.participants.some((p) => (p || '').toLowerCase() === calleeLc));
    }
    return true;
}
app.post('/me/call-privacy', (req, res) => {
    const u = users.get(req.auth.username);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    const v = String(req.body?.mode || '');
    if (!['Everyone', 'My contacts', 'Nobody'].includes(v)) {
        return res.status(400).json({ error: 'bad_mode' });
    }
    u.callPrivacy = v;
    saveUsers();
    res.json({ callPrivacy: v });
});
/** Does this account display the ✦ badge? Entitled AND not hidden by the user.
 *  Single source of truth for every payload that carries a name, so the badge
 *  can never appear in one surface and not another. */
function badgeOn(username) {
    const lc = (username || '').toLowerCase();
    const u = users.get(lc);
    if (!u)
        return false;
    return billing.isPlus(lc) && u.plusBadge !== false;
}
// Alline Plus perk: show/hide the ✦ badge next to your name. Stored on the
// account (not the device) because it governs what OTHER people see, and so it
// follows the user across every client they sign in on.
app.post('/me/badge', (req, res) => {
    const u = users.get(req.auth.username);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    if (!billing.isPlus(u.username))
        return res.status(402).json({ error: 'plus_required' });
    u.plusBadge = !!req.body?.enabled;
    saveUsers();
    res.json({ plusBadge: u.plusBadge });
});
// ── Incognito texting (Alline Plus) ─────────────────────────────────────────
// Read and type without anyone seeing it: no read receipts, no typing
// indicator, while still seeing other people's. Enforced here, not trusted to
// the app, and only while the account actually has Plus.
function incognitoOn(lc) {
    const u = users.get(lc);
    return !!u?.incognito && billing.isPlus(lc);
}
app.post('/me/incognito', (req, res) => {
    const u = users.get(req.auth.username);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    const on = !!req.body?.enabled;
    if (on && !billing.isPlus(u.username))
        return res.status(402).json({ error: 'plus_required' });
    u.incognito = on;
    saveUsers();
    res.json({ incognito: on });
});
// ── Accounts on this browser ────────────────────────────────────────────────
app.get('/me/accounts', (req, res) => {
    const meLc = req.auth.username.toLowerCase();
    const names = jarEntries(req).map((e) => String(e.rec.username).toLowerCase());
    if (!names.includes(meLc))
        names.unshift(meLc);
    const accounts = names.flatMap((lc) => {
        const u = users.get(lc);
        return u ? [{ username: u.username, name: u.name || u.username, avatar: u.avatar || null, active: lc === meLc }] : [];
    });
    res.json({ accounts, limit: accountLimit(meLc), plan: billing.planOf(meLc) });
});
// Called before "Add account" leaves for the login page.
app.post('/me/accounts/remember', (req, res) => {
    rememberAccount(req, res, req._token, true);
    res.json({ success: true });
});
app.post('/me/accounts/switch', (req, res) => {
    const lc = String(req.body?.username || '').toLowerCase();
    const entry = jarEntries(req).find((e) => String(e.rec.username).toLowerCase() === lc);
    if (!entry)
        return res.status(404).json({ error: 'Account is no longer signed in' });
    setMediaCookie(res, entry.token);
    setAuthCookies(res, entry.token);
    const u = users.get(lc);
    res.json({ user: { id: u?.id, username: entry.rec.username, avatar: u?.avatar || null } });
});
// ── Chat folders ────────────────────────────────────────────────────────────
// The user's own folders (Android ChatOrganizer, web folder bar): a name and the
// people whose 1:1 chats it shows. Stored per account so every device signed in
// to it shows the same folders; a change is pushed to all of them at once.
const FOLDER_LIMIT = 50, FOLDER_NAME_MAX = 24, FOLDER_MEMBERS_MAX = 500;
function cleanFolders(raw) {
    if (!Array.isArray(raw) || raw.length > FOLDER_LIMIT)
        return null;
    const out = [];
    const ids = new Set();
    for (const f of raw) {
        const id = typeof f?.id === 'string' ? f.id.trim() : '';
        if (!/^[A-Za-z0-9_-]{1,40}$/.test(id) || ids.has(id))
            return null;
        ids.add(id);
        const name = (typeof f?.name === 'string' ? f.name : '').replace(/[\u0000-\u001f\u007f]/g, '').trim().slice(0, FOLDER_NAME_MAX) || 'Folder';
        if (!Array.isArray(f?.members) || f.members.length > FOLDER_MEMBERS_MAX)
            return null;
        const members = Array.from(new Set(f.members.filter((m) => typeof m === 'string')
            .map((m) => m.trim().toLowerCase())
            .filter((m) => /^[a-z0-9._-]{1,64}$/.test(m))));
        out.push({ id, name, members });
    }
    return out;
}
app.get('/me/folders', (req, res) => {
    const u = users.get(req.auth.username.toLowerCase());
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    // updatedAt 0 = never synced: a phone with folders of its own uploads them.
    res.json({ folders: Array.isArray(u.chatFolders) ? u.chatFolders : [], updatedAt: Number(u.chatFoldersAt) || 0 });
});
app.post('/me/folders', (req, res) => {
    const lc = req.auth.username.toLowerCase();
    const u = users.get(lc);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    const folders = cleanFolders(req.body?.folders);
    if (!folders)
        return res.status(400).json({ error: 'Invalid folders' });
    u.chatFolders = folders;
    u.chatFoldersAt = Date.now();
    saveUsers();
    io.to(lc).emit('folders', { folders, updatedAt: u.chatFoldersAt });
    res.json({ folders, updatedAt: u.chatFoldersAt });
});
// ── Status ──────────────────────────────────────────────────────────────────
// What people see in place of "online / last seen". 'offline' is real: the
// account reads as offline to everyone else, and that choice is never revealed
// as a status. Icons are names from the clients' SF Symbols set, text only.
function cleanCustomStatus(x) {
    const text = typeof x?.text === 'string' ? x.text.replace(/[\u0000-\u001f\u007f]/g, '').trim() : '';
    const icon = typeof x?.icon === 'string' ? x.icon : '';
    if (!text || text.length > 32 || !/^[a-zA-Z0-9]{1,48}$/.test(icon))
        return null;
    const hex = (c) => (typeof c === 'string' && /^#[0-9a-fA-F]{6}$/.test(c) ? c : undefined);
    return { kind: 'custom', text, icon, iconColor: hex(x?.iconColor), textColor: hex(x?.textColor) };
}
function statusOf(lc) {
    const s = users.get(lc)?.status;
    return s && s.kind ? s : { kind: 'online' };
}
/** The status other people may see, or null for plain online / last seen. */
function peerStatus(lc) {
    const s = statusOf(lc);
    return s.kind === 'dnd' || s.kind === 'sleep' || s.kind === 'custom' ? s : null;
}
function visiblyOnline(lc) {
    return isUserOnline(lc) && statusOf(lc).kind !== 'offline';
}
app.post('/me/status', (req, res) => {
    const u = users.get(req.auth.username);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    const b = req.body?.status;
    const status = ['online', 'offline', 'dnd', 'sleep'].includes(b?.kind) ? { kind: b.kind } : cleanCustomStatus(b);
    if (!status)
        return res.status(400).json({ error: 'Invalid status' });
    if (req.body?.statuses !== undefined) {
        if (!Array.isArray(req.body.statuses) || req.body.statuses.length > 12) {
            return res.status(400).json({ error: 'Invalid statuses' });
        }
        const list = req.body.statuses.map(cleanCustomStatus);
        if (list.includes(null))
            return res.status(400).json({ error: 'Invalid statuses' });
        u.statuses = list;
    }
    u.status = status;
    saveUsers();
    const lc = String(u.username).toLowerCase();
    const payload = { status, statuses: u.statuses || [] };
    io.to(lc).emit('status_changed', payload);
    broadcastPresenceUpdate(lc, isUserOnline(lc));
    res.json(payload);
});
// ── Paid messages + Sparks ──────────────────────────────────────────────────
// A Plus subscriber may charge a fee for message REQUESTS: the first message
// from someone they have no conversation with. Nothing else is ever charged —
// replies, existing chats and groups are free.
/** The fee `sender` must pay to start a conversation with `recipient`, or 0. */
function messageFeeFor(senderLc, recipientLc) {
    if (!senderLc || !recipientLc || senderLc === recipientLc)
        return 0;
    const r = users.get(recipientLc);
    const pm = r && r.paidMessages;
    if (!pm || pm.enabled !== true)
        return 0;
    // A lapsed subscription stops charging; the setting is kept for when it returns.
    if (!billing.isPlus(recipientLc))
        return 0;
    const fee = Math.floor(Number(pm.fee));
    if (!(fee >= sparks_1.PAID_FEE_MIN && fee <= sparks_1.PAID_FEE_MAX))
        return 0;
    // Any existing conversation (accepted, pending either way, or a secret one)
    // means this is not a new request.
    if (findDirectChat(senderLc, recipientLc) || findSecretChat(senderLc, recipientLc))
        return 0;
    return fee;
}
app.get('/sparks', (req, res) => {
    const me = req.auth.username.toLowerCase();
    res.json({
        balance: sparks.balance(me),
        usdPerSpark: sparks_1.SPARK_USD,
        // Real payments are not wired yet: buying credits test Sparks, free.
        testMode: true,
        packs: sparks_1.SPARK_PACKS.map((n) => ({ sparks: n, usd: Math.round(n * sparks_1.SPARK_USD * 100) / 100 })),
        history: sparks.history(me, 30),
    });
});
app.post('/sparks/test-purchase', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const out = sparks.testPurchase(me, Math.floor(Number(req.body?.sparks)));
    if (!out.ok)
        return res.status(400).json({ error: out.error });
    io.to(me).emit('sparks_balance', { balance: out.balance });
    res.json({ balance: out.balance, test: true });
});
app.get('/paid-messages', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const u = users.get(me);
    const pm = (u && u.paidMessages) || {};
    res.json({
        enabled: pm.enabled === true,
        fee: Number(pm.fee) || 0,
        plus: billing.isPlus(me),
        min: sparks_1.PAID_FEE_MIN,
        max: sparks_1.PAID_FEE_MAX,
    });
});
app.post('/paid-messages', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const u = users.get(me);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    const enabled = req.body?.enabled === true;
    const prev = u.paidMessages || {};
    let fee = req.body?.fee === undefined ? Number(prev.fee) || 0 : Math.floor(Number(req.body.fee));
    // Turning it OFF is always allowed; charging needs Plus.
    if (enabled && !billing.isPlus(me))
        return res.status(402).json({ error: 'plus_required' });
    if (enabled) {
        if (!fee)
            fee = 10;
        if (!(fee >= sparks_1.PAID_FEE_MIN && fee <= sparks_1.PAID_FEE_MAX)) {
            return res.status(400).json({ error: 'fee_out_of_range', min: sparks_1.PAID_FEE_MIN, max: sparks_1.PAID_FEE_MAX });
        }
    }
    u.paidMessages = { enabled, fee: fee || prev.fee || 0 };
    saveUsers();
    res.json({ enabled: u.paidMessages.enabled, fee: u.paidMessages.fee });
});
/** What starting a conversation with :username costs me right now. */
app.get('/paid-messages/fee/:username', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const peer = String(req.params.username || '').toLowerCase();
    res.json({ fee: messageFeeFor(me, peer), balance: sparks.balance(me) });
});
// 0 if the action is allowed now, else the epoch-ms when it next becomes allowed.
function cooldownAllowedAt(lastChangedAt, cooldownMs) {
    if (!lastChangedAt)
        return 0;
    const next = lastChangedAt + cooldownMs;
    return next > Date.now() ? next : 0;
}
// Update your own profile — avatar (image URL from /upload/image) and bio
// text. Any omitted field is left unchanged; pass null/'' to clear.
app.post('/me/profile', requireDeviceProof, (req, res) => {
    const u = users.get(req.auth.username);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    const { avatar, banner, bio, profileMusic, profilePlaylist } = req.body || {};
    // The old picture is unreachable the moment the record stops pointing at it,
    // so leaving the file behind is pure dead weight — every profile photo or
    // banner a user ever set would accumulate forever. Deleting it also means a
    // stale client holding the old URL gets a 404 instead of the previous image.
    const dropIfUnused = (previous, now) => {
        if (!previous || previous === now || !previous.startsWith('/images/'))
            return;
        // Never delete something still referenced elsewhere (a story, post, another
        // profile photo or banner can legitimately share an uploaded image URL).
        const stillUsed = stories.some((s) => s.mediaUrl === previous) ||
            posts.some((p) => (p.mediaUrl === previous) || (Array.isArray(p.media) && p.media.includes(previous))) ||
            Array.from(users.values()).some((other) => other.avatar === previous || other.banner === previous) ||
            chats.some((c) => c.avatar === previous || c.eventBanner === previous);
        if (!stillUsed) {
            try {
                fs_1.default.unlinkSync(path_1.default.join(IMAGE_DIR, previous.slice('/images/'.length)));
            }
            catch (_) { }
        }
    };
    if (typeof avatar === 'string' || avatar === null) {
        const previous = u.avatar || null;
        u.avatar = typeof avatar === 'string' ? (avatar.slice(0, 512) || null) : null;
        dropIfUnused(previous, u.avatar);
    }
    // The wide strip across the top of the profile. Same rules as the photo.
    if (typeof banner === 'string' || banner === null) {
        const previous = u.banner || null;
        u.banner = typeof banner === 'string' ? (banner.slice(0, 512) || null) : null;
        dropIfUnused(previous, u.banner);
    }
    if (typeof bio === 'string')
        u.bio = bio.slice(0, 300);
    else if (bio === null)
        u.bio = '';
    // One published song, trimmed to what a viewer needs to render AND play it
    // without any extra request.
    const asSong = (s) => ({
        title: String(s.title || '').slice(0, 200),
        artist: String(s.artist || '').slice(0, 200),
        url: String(s.url || '').slice(0, 512),
        artUrl: String(s.artUrl || '').slice(0, 512) || null,
    });
    // The song currently playing on your profile.
    if (profileMusic === null)
        u.profileMusic = null;
    else if (profileMusic && typeof profileMusic === 'object')
        u.profileMusic = asSong(profileMusic);
    // The whole playlist, so a visitor's sheet shows every song rather than just
    // the one that happens to be selected. Capped so a profile can't be used as
    // unbounded storage.
    if (profilePlaylist === null)
        u.profilePlaylist = [];
    else if (Array.isArray(profilePlaylist)) {
        u.profilePlaylist = profilePlaylist
            .filter((s) => s && typeof s === 'object' && s.url)
            .slice(0, 50)
            .map(asSong);
    }
    saveUsers();
    res.json({
        avatar: u.avatar || null,
        banner: u.banner || null,
        bio: u.bio || '',
        profileMusic: u.profileMusic || null,
        profilePlaylist: u.profilePlaylist || [],
    });
});
// Change the editable display name. Once per 7 days. The display name is free
// text (1–40 chars) and never used for routing, so no migration is needed.
app.post('/me/name', requireDeviceProof, (req, res) => {
    const u = users.get(req.auth.username);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    const raw = (req.body && typeof req.body.name === 'string') ? req.body.name : '';
    const name = raw.trim().slice(0, 40);
    if (!name)
        return res.status(400).json({ error: 'Name cannot be empty' });
    const allowedAt = cooldownAllowedAt(u.nameChangedAt, NAME_COOLDOWN_MS);
    if (allowedAt) {
        return res.status(429).json({ error: 'Name was changed too recently', allowedAt });
    }
    if (name === u.name) {
        return res.json({ name: u.name, nameChangeAllowedAt: cooldownAllowedAt(u.nameChangedAt, NAME_COOLDOWN_MS) });
    }
    u.name = name;
    u.nameChangedAt = Date.now();
    saveUsers();
    // Let the user's other devices refresh their own profile.
    io.to(u.username).emit('profile_updated', { username: u.username, name: u.name });
    res.json({ name: u.name, nameChangeAllowedAt: cooldownAllowedAt(u.nameChangedAt, NAME_COOLDOWN_MS) });
});
// Change the username (the routing identity). Once per 30 days. This performs a
// full rename migration across every persisted record + live socket — see
// renameUser(). Existing auth tokens keep working (their .username is rewritten).
// Account → Email. Kept separate from /me/profile so it can enforce
// uniqueness: the login form accepts an email as the identifier, so two
// accounts sharing one would make sign-in ambiguous.
app.post('/me/email', requireDeviceProof, (req, res) => {
    const meLc = req.auth.username.toLowerCase();
    const u = users.get(meLc);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    const raw = String(req.body?.email || '').trim();
    if (!raw) { // empty clears it
        delete u.email;
        saveUsers();
        return res.json({ email: null });
    }
    if (raw.length > 254 || !/^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(raw)) {
        return res.status(400).json({ error: 'Enter a valid email address' });
    }
    const lc = raw.toLowerCase();
    const taken = Array.from(users.values()).some((other) => (other.username || '').toLowerCase() !== meLc &&
        String(other.email || '').toLowerCase() === lc);
    if (taken)
        return res.status(409).json({ error: 'That email is already in use' });
    u.email = raw;
    saveUsers();
    res.json({ email: u.email });
});
// Account → Phone. Same shape; stored in E.164-ish form after stripping
// separators so the value is comparable.
app.post('/me/phone', requireDeviceProof, (req, res) => {
    const meLc = req.auth.username.toLowerCase();
    const u = users.get(meLc);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    const raw = String(req.body?.phoneNumber || '').trim();
    if (!raw) {
        delete u.phoneNumber;
        saveUsers();
        return res.json({ phoneNumber: null });
    }
    const cleaned = raw.replace(/[\s()\-.]/g, '');
    if (!/^\+?[0-9]{6,18}$/.test(cleaned)) {
        return res.status(400).json({ error: 'Enter a valid phone number' });
    }
    const taken = Array.from(users.values()).some((other) => (other.username || '').toLowerCase() !== meLc &&
        String(other.phoneNumber || '') === cleaned);
    if (taken)
        return res.status(409).json({ error: 'That number is already in use' });
    u.phoneNumber = cleaned;
    saveUsers();
    res.json({ phoneNumber: u.phoneNumber });
});
app.post('/me/username', requireDeviceProof, (req, res) => {
    const oldLc = req.auth.username.toLowerCase();
    const u = users.get(oldLc);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    const raw = (req.body && typeof req.body.username === 'string') ? req.body.username : '';
    const newLc = raw.trim().toLowerCase();
    if (!newLc)
        return res.status(400).json({ error: 'Username is required' });
    if (newLc.length < 3 || newLc.length > 64) {
        return res.status(400).json({ error: 'Username must be 3–64 characters' });
    }
    if (!/^[a-z0-9_.\-]+$/.test(newLc)) {
        return res.status(400).json({ error: 'Username may only contain letters, digits, _, ., -' });
    }
    if (newLc === oldLc) {
        return res.status(400).json({ error: 'That is already your username' });
    }
    if (users.has(newLc)) {
        return res.status(409).json({ error: 'Username already taken' });
    }
    const allowedAt = cooldownAllowedAt(u.usernameChangedAt, USERNAME_COOLDOWN_MS);
    if (allowedAt) {
        return res.status(429).json({ error: 'Username was changed too recently', allowedAt });
    }
    renameUser(oldLc, newLc);
    u.usernameChangedAt = Date.now();
    saveUsers();
    // Notify all of the user's connected devices so they can refresh identity.
    io.to(newLc).emit('username_changed', { from: oldLc, to: newLc });
    res.json({
        username: newLc,
        usernameChangeAllowedAt: cooldownAllowedAt(u.usernameChangedAt, USERNAME_COOLDOWN_MS),
    });
});
// ── Stories: add (24h ephemeral) + fetch a user's active ones ───────────────
app.post('/stories', (req, res) => {
    const username = req.auth.username;
    const { mediaUrl, mediaType } = req.body || {};
    if (typeof mediaUrl !== 'string' || !mediaUrl)
        return res.status(400).json({ error: 'mediaUrl required' });
    const story = {
        id: newId(),
        username,
        mediaUrl: mediaUrl.slice(0, 512),
        mediaType: mediaType === 'video' ? 'video' : 'image',
        createdAt: new Date().toISOString(),
    };
    stories.push(story);
    saveStories();
    res.status(201).json(story);
});
// POST /stories/feed — batch "who has an active story" for a candidate set of
// usernames (the caller's chats + contacts). Returns one entry per user WITH an
// active story (newest first), plus the caller's OWN status, so a client can
// paint story rings everywhere and build the inbox stories row in one round-trip.
// If no `usernames` are supplied, falls back to every user with an active story.
app.post('/stories/feed', (req, res) => {
    const meLc = (req.auth.username || '').toLowerCase();
    const raw = req.body?.usernames;
    let candidates;
    if (Array.isArray(raw) && raw.length) {
        candidates = raw.filter((u) => typeof u === 'string').map((u) => u.toLowerCase()).slice(0, 2000);
    }
    else {
        candidates = Array.from(new Set(stories.filter(storyActive).map(s => (s.username || '').toLowerCase())));
    }
    const seen = new Set();
    const feed = [];
    for (const uLc of candidates) {
        if (!uLc || uLc === meLc || seen.has(uLc))
            continue;
        seen.add(uLc);
        const active = activeStoriesFor(uLc);
        if (!active.length)
            continue;
        const u = users.get(uLc);
        feed.push({
            username: uLc,
            displayName: u?.name || uLc,
            avatar: u?.avatar || null,
            count: active.length,
            latestAt: active[active.length - 1].createdAt,
        });
    }
    feed.sort((a, b) => (b.latestAt || '').localeCompare(a.latestAt || ''));
    const meActive = activeStoriesFor(meLc);
    const meU = users.get(meLc);
    res.json({
        feed,
        me: {
            username: meLc,
            displayName: meU?.name || meLc,
            avatar: meU?.avatar || null,
            hasStory: meActive.length > 0,
            count: meActive.length,
            latestAt: meActive.length ? meActive[meActive.length - 1].createdAt : '',
        },
    });
});
// Shape a story for a viewer: like/comment COUNTS + whether *I* liked; the
// raw username lists never leave the server.
function storyOut(s, meLc) {
    const likes = Array.isArray(s.likes) ? s.likes : [];
    const comments = Array.isArray(s.comments) ? s.comments : [];
    return {
        id: s.id,
        username: s.username,
        mediaUrl: s.mediaUrl,
        mediaType: s.mediaType,
        createdAt: s.createdAt,
        likes: likes.length,
        myLiked: likes.some((u) => (u || '').toLowerCase() === meLc),
        comments: comments.map((c) => ({
            id: c.id,
            sender: c.sender,
            text: c.text,
            at: c.at,
            likes: Array.isArray(c.likes) ? c.likes.length : 0,
            myLiked: Array.isArray(c.likes) && c.likes.some((u) => (u || '').toLowerCase() === meLc),
        })),
    };
}
app.get('/stories/:username', (req, res) => {
    const meLc = req.auth.username.toLowerCase();
    const target = String(req.params.username || '').toLowerCase();
    if (!target)
        return res.status(400).json({ error: 'username required' });
    res.json({ username: target, stories: activeStoriesFor(target).map((s) => storyOut(s, meLc)) });
});
// Toggle my like on a story.
app.post('/stories/:id/like', (req, res) => {
    const me = req.auth.username;
    const meLc = me.toLowerCase();
    const s = stories.find(x => x.id === req.params.id && storyActive(x));
    if (!s)
        return res.status(404).json({ error: 'Story not found' });
    if (!Array.isArray(s.likes))
        s.likes = [];
    const had = s.likes.some((u) => (u || '').toLowerCase() === meLc);
    s.likes = s.likes.filter((u) => (u || '').toLowerCase() !== meLc);
    if (!had)
        s.likes.push(me);
    saveStories();
    res.json({ liked: !had, likes: s.likes.length });
});
// Comment on a story (plaintext, visible to everyone who can view the story).
app.post('/stories/:id/comments', (req, res) => {
    const me = req.auth.username;
    const s = stories.find(x => x.id === req.params.id && storyActive(x));
    if (!s)
        return res.status(404).json({ error: 'Story not found' });
    const text = typeof req.body?.text === 'string' ? req.body.text.trim().slice(0, 300) : '';
    if (!text)
        return res.status(400).json({ error: 'text required' });
    if (!Array.isArray(s.comments))
        s.comments = [];
    if (s.comments.length >= 500)
        return res.status(429).json({ error: 'Comment limit reached' });
    const comment = { id: newId(), sender: me, text, at: new Date().toISOString(), likes: [] };
    s.comments.push(comment);
    saveStories();
    res.status(201).json({ id: comment.id, sender: comment.sender, text: comment.text, at: comment.at, likes: 0, myLiked: false });
});
// Toggle my like on one story comment.
app.post('/stories/:id/comments/:cid/like', (req, res) => {
    const me = req.auth.username;
    const meLc = me.toLowerCase();
    const s = stories.find(x => x.id === req.params.id && storyActive(x));
    if (!s)
        return res.status(404).json({ error: 'Story not found' });
    const c = Array.isArray(s.comments) ? s.comments.find((x) => x.id === req.params.cid) : null;
    if (!c)
        return res.status(404).json({ error: 'Comment not found' });
    if (!Array.isArray(c.likes))
        c.likes = [];
    const had = c.likes.some((u) => (u || '').toLowerCase() === meLc);
    c.likes = c.likes.filter((u) => (u || '').toLowerCase() !== meLc);
    if (!had)
        c.likes.push(me);
    saveStories();
    res.json({ liked: !had, likes: c.likes.length });
});
// ── Posts: create (permanent) + fetch a user's feed ─────────────────────────
app.post('/posts', (req, res) => {
    const username = req.auth.username;
    const { text, mediaUrl, mediaType } = req.body || {};
    const t = typeof text === 'string' ? text.slice(0, 2000) : '';
    const m = typeof mediaUrl === 'string' && mediaUrl ? mediaUrl.slice(0, 512) : null;
    if (!t.trim() && !m)
        return res.status(400).json({ error: 'text or media required' });
    const post = {
        id: newId(),
        username,
        text: t,
        mediaUrl: m,
        mediaType: m ? (mediaType === 'video' ? 'video' : 'image') : null,
        createdAt: new Date().toISOString(),
        likes: [],
        dislikes: [],
    };
    posts.push(post);
    savePosts();
    res.status(201).json(post);
});
function reactionOf(p, meLc) {
    if (Array.isArray(p.likes) && p.likes.some((u) => u.toLowerCase() === meLc))
        return 'like';
    if (Array.isArray(p.dislikes) && p.dislikes.some((u) => u.toLowerCase() === meLc))
        return 'dislike';
    return null;
}
app.get('/posts/:username', (req, res) => {
    const meLc = req.auth.username.toLowerCase();
    const target = String(req.params.username || '').toLowerCase();
    const out = posts
        .filter(p => (p.username || '').toLowerCase() === target)
        .sort((a, b) => new Date(b.createdAt).getTime() - new Date(a.createdAt).getTime())
        .map(p => ({
        id: p.id,
        username: p.username,
        text: p.text,
        mediaUrl: p.mediaUrl,
        mediaType: p.mediaType,
        createdAt: p.createdAt,
        editedAt: p.editedAt || null,
        likes: Array.isArray(p.likes) ? p.likes.length : 0, // dislikes count is NEVER exposed
        myReaction: reactionOf(p, meLc),
    }));
    res.json({ username: target, posts: out });
});
// Like / dislike / clear a post. reaction: 'like' | 'dislike' | 'none'.
app.post('/posts/:id/react', (req, res) => {
    const me = req.auth.username;
    const meLc = me.toLowerCase();
    const post = posts.find(p => p.id === req.params.id);
    if (!post)
        return res.status(404).json({ error: 'Post not found' });
    if (!Array.isArray(post.likes))
        post.likes = [];
    if (!Array.isArray(post.dislikes))
        post.dislikes = [];
    const reaction = (req.body && req.body.reaction) || 'none';
    post.likes = post.likes.filter((u) => u.toLowerCase() !== meLc);
    post.dislikes = post.dislikes.filter((u) => u.toLowerCase() !== meLc);
    if (reaction === 'like')
        post.likes.push(me);
    else if (reaction === 'dislike')
        post.dislikes.push(me);
    savePosts();
    res.json({ likes: post.likes.length, myReaction: reactionOf(post, meLc) });
});
// Remove an uploaded media file (best-effort), used by deletes. Also settles
// the uploader's storage ledger so their quota frees up.
function unlinkMedia(u) {
    // Absolute URLs (older payloads) reduce to their path for both branches.
    const p = u.replace(/^https?:\/\/[^/]+/i, '');
    try {
        if (p.startsWith('/images/'))
            fs_1.default.unlinkSync(path_1.default.join(IMAGE_DIR, p.slice('/images/'.length)));
        else if (p.startsWith('/videos/'))
            fs_1.default.unlinkSync(path_1.default.join(VIDEO_DIR, p.slice('/videos/'.length)));
        else if (p.startsWith('/files/'))
            fs_1.default.unlinkSync(path_1.default.join(FILE_DIR, p.slice('/files/'.length)));
        else if (p.startsWith('/audio/'))
            fs_1.default.unlinkSync(path_1.default.join(AUDIO_DIR, p.slice('/audio/'.length)));
    }
    catch (_) { }
    dropFromLedger(p);
    if (p !== u)
        dropFromLedger(u);
}
// Edit a post's text (owner only).
app.post('/posts/:id/edit', (req, res) => {
    const meLc = req.auth.username.toLowerCase();
    const post = posts.find(p => p.id === req.params.id);
    if (!post)
        return res.status(404).json({ error: 'Post not found' });
    if ((post.username || '').toLowerCase() !== meLc)
        return res.status(403).json({ error: 'Forbidden' });
    const { text } = req.body || {};
    if (typeof text !== 'string')
        return res.status(400).json({ error: 'text required' });
    const t = text.slice(0, 2000);
    if (!t.trim() && !post.mediaUrl)
        return res.status(400).json({ error: 'Post would be empty' });
    post.text = t;
    post.editedAt = new Date().toISOString();
    savePosts();
    res.json({ ok: true });
});
// Delete a post (owner only) + its media.
app.post('/posts/:id/delete', requireDeviceProof, (req, res) => {
    const meLc = req.auth.username.toLowerCase();
    const idx = posts.findIndex(p => p.id === req.params.id);
    if (idx === -1)
        return res.status(404).json({ error: 'Post not found' });
    if ((posts[idx].username || '').toLowerCase() !== meLc)
        return res.status(403).json({ error: 'Forbidden' });
    const [removed] = posts.splice(idx, 1);
    if (removed && removed.mediaUrl)
        unlinkMedia(String(removed.mediaUrl));
    savePosts();
    res.json({ ok: true });
});
// Delete a story before it expires (owner only) + its media.
app.post('/stories/:id/delete', requireDeviceProof, (req, res) => {
    const meLc = req.auth.username.toLowerCase();
    const idx = stories.findIndex(s => s.id === req.params.id);
    if (idx === -1)
        return res.status(404).json({ error: 'Story not found' });
    if ((stories[idx].username || '').toLowerCase() !== meLc)
        return res.status(403).json({ error: 'Forbidden' });
    const [removed] = stories.splice(idx, 1);
    if (removed && removed.mediaUrl)
        unlinkMedia(String(removed.mediaUrl));
    saveStories();
    res.json({ ok: true });
});
app.get('/users', (req, res) => {
    // Public directory — only expose username + avatar, never email.
    // Avatar respects each listed user's Privacy → "Profile Photo" audience.
    const me = req.auth.username.toLowerCase();
    const usersList = Array.from(users.values()).map(u => ({
        id: u.id,
        username: u.username,
        avatar: canSee((u.username || '').toLowerCase(), me, 'profilePhoto') ? (u.avatar || null) : null,
        plus: badgeOn(u.username),
    }));
    res.json(usersList);
});
app.get('/search', (req, res) => {
    const { username } = req.query;
    if (!username || typeof username !== 'string') {
        return res.status(400).json({ error: 'Username is required' });
    }
    const searchUsername = username.trim().toLowerCase();
    const me = req.auth.username.toLowerCase();
    const user = users.get(searchUsername);
    // A bot nobody has approved yet is findable only by its developer.
    if (user && user.isBot && (user.botDeleted || !bots.visibleTo(searchUsername, me))) {
        return res.status(404).json({ success: false, error: 'Nothing found' });
    }
    if (user) {
        // Profile photo / About honour their owner's audience setting.
        const showAvatar = canSee(searchUsername, me, 'profilePhoto');
        const showAbout = canSee(searchUsername, me, 'about');
        return res.json({
            success: true,
            user: {
                id: user.id, username: user.username, name: user.name || user.username,
                avatar: showAvatar ? (user.avatar || null) : null,
                // The banner follows the same audience setting as the profile photo.
                banner: showAvatar ? (user.banner || null) : null,
                bio: showAbout ? (user.bio || '') : '',
                profileMusic: user.profileMusic || null,
                profilePlaylist: user.profilePlaylist || [],
                plus: badgeOn(user.username),
                isBot: !!user.isBot,
            },
        });
    }
    return res.status(404).json({ success: false, error: 'Nothing found' });
});
/**
 * Ids of threads addressed BY chatId — groups and secret chats.
 *
 * A message in one of these must never surface in the ordinary 1:1
 * conversation between the same two people. Note what this is NOT: a test for
 * whether a message HAS a chatId. Ordinary direct messages carry their own
 * chat's id too, and conflating the two hid every 1:1 conversation on the
 * server — in the history endpoint and in the inbox preview, which had drifted
 * into two copies of the same wrong check. One definition now, used by both.
 */
function separatelyAddressedChatIds() {
    const out = new Set();
    for (const c of chats)
        if (c && (c.isGroup || c.secret))
            out.add(c.id);
    return out;
}
/** Is this a message in the ordinary direct thread between two people? */
function isOrdinaryDirect(m, separate) {
    return !!m.sender && !!m.recipient && !(m.chatId && separate.has(m.chatId));
}
app.get('/messages', (req, res) => {
    const me = req.auth.username.toLowerCase();
    // Group thread: GET /messages?chatId=<groupId>. Returns the group's history
    // if the caller is a member. Group messages carry `chatId` + `sender` but no
    // `recipient`, so they're addressed by thread, not by pair.
    const { chatId } = req.query;
    if (typeof chatId === 'string' && chatId) {
        // Secret 1:1 thread — same addressing as a group (by chatId) but
        // participants-only, and everything past a day is already gone.
        const secret = chats.find((c) => c.id === chatId && !c.isGroup && c.secret);
        if (secret) {
            const inIt = (secret.participants || []).some((p) => (p || '').toLowerCase() === me);
            if (!inIt)
                return res.status(403).json({ error: 'Forbidden' });
            const cutoff = Date.now() - SECRET_TTL_MS;
            return res.json(messages.filter((m) => m.chatId === chatId &&
                !(Array.isArray(m.deletedFor) && m.deletedFor.includes(me)) &&
                new Date(m.timestamp).getTime() >= cutoff));
        }
        const group = chats.find((c) => c.id === chatId && c.isGroup);
        if (!group)
            return res.status(404).json({ error: 'Group not found' });
        const isMember = Array.isArray(group.participants) &&
            group.participants.some((p) => (p || '').toLowerCase() === me);
        // Public groups/channels are previewable by anyone (read-only until they
        // join); private spaces stay members-only.
        if (!isMember && group.visibility !== 'public') {
            return res.status(403).json({ error: 'Forbidden' });
        }
        const groupNow = Date.now();
        const groupMsgs = messages
            .filter((m) => m.chatId === chatId &&
            !(Array.isArray(m.deletedFor) && m.deletedFor.includes(me)) &&
            msgVisibleTo(m, me) &&
            // Never serve a message past its timer, even if the sweeper has not
            // reached it yet — that gap is what the guarantee lives in.
            !isExpired(m, group, groupNow))
            // Expose the view COUNT but never the viewer list (privacy).
            .map((m) => {
            if (!Array.isArray(m.viewedBy))
                return m;
            const copy = Object.assign({}, m);
            copy.views = m.viewedBy.length;
            delete copy.viewedBy;
            return copy;
        });
        return res.json(groupMsgs);
    }
    const { user1, user2 } = req.query;
    if (!user1 || !user2 || typeof user1 !== 'string' || typeof user2 !== 'string') {
        return res.status(400).json({ error: 'user1 and user2 are required' });
    }
    const u1 = user1.toLowerCase();
    const u2 = user2.toLowerCase();
    if (u1 !== me && u2 !== me) {
        return res.status(403).json({ error: 'Forbidden' });
    }
    const separate = separatelyAddressedChatIds();
    const directChat = findDirectChat(u1, u2);
    const directNow = Date.now();
    const filtered = messages.filter(m => isOrdinaryDirect(m, separate) &&
        ((m.sender.toLowerCase() === u1 && m.recipient.toLowerCase() === u2) ||
            (m.sender.toLowerCase() === u2 && m.recipient.toLowerCase() === u1)) &&
        // Strip messages this user soft-deleted from their own view (see
        // /chats/delete). The peer still sees them.
        !(Array.isArray(m.deletedFor) && m.deletedFor.includes(me)) &&
        !isExpired(m, directChat, directNow));
    return res.json(filtered);
});
// Comments hanging off a single channel post. GET /comments?channelId&postId.
// Public channels are readable by anyone (mirrors /messages); private channels
// stay members-only.
app.get('/comments', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const { channelId, postId } = req.query;
    if (typeof channelId !== 'string' || !channelId || typeof postId !== 'string' || !postId) {
        return res.status(400).json({ error: 'channelId and postId are required' });
    }
    const group = chats.find((c) => c.id === channelId && c.isGroup && c.isChannel);
    if (!group)
        return res.status(404).json({ error: 'Channel not found' });
    const isMember = Array.isArray(group.participants) &&
        group.participants.some((p) => (p || '').toLowerCase() === me);
    if (!isMember && group.visibility !== 'public')
        return res.status(403).json({ error: 'Forbidden' });
    const list = messages.filter((m) => m.isComment && m.channelId === channelId && m.postId === postId);
    return res.json(list);
});
app.get('/chats', (req, res) => {
    const { username } = req.query;
    if (!username || typeof username !== 'string') {
        return res.status(400).json({ error: 'Username is required' });
    }
    const user = username.toLowerCase();
    if (user !== req.auth.username.toLowerCase()) {
        return res.status(403).json({ error: 'Forbidden' });
    }
    const userChats = chats.filter(c => {
        // Soft-deleted chats stay out of this user's inbox until something un-
        // hides them (currently: a fresh incoming message via send_message).
        if (Array.isArray(c.deletedFor) && c.deletedFor.includes(user))
            return false;
        // Groups: show to any member.
        if (c.isGroup) {
            return Array.isArray(c.participants) &&
                c.participants.some((p) => p && p.toLowerCase() === user);
        }
        // 1:1: accepted (either participant) or pending (only the sender sees it).
        return ((c.status === 'accepted' &&
            c.participants &&
            c.participants.some((p) => p && p.toLowerCase() === user)) ||
            (c.status === 'pending' && c.sender && c.sender.toLowerCase() === user) ||
            // A pending SECRET chat is the exception to sender-only: the person
            // being asked has to see the row to answer it. That rule works for an
            // ordinary message request because /requests carries it to the
            // recipient instead — but /requests matches on `c.recipient`, and a
            // secret-chat row is created with only `participants` + `sender`, so
            // it appears in NEITHER list. The request then existed solely as a
            // live socket event: miss that moment (app closed, backgrounded,
            // offline) and it was undiscoverable forever.
            (c.status === 'pending' && c.secret === true &&
                c.participants &&
                c.participants.some((p) => p && p.toLowerCase() === user)));
    });
    // Built once per request, not once per chat row: the set is the same for
    // every row and rebuilding it inside the loop is O(chats x chats).
    const separateIds = separatelyAddressedChatIds();
    const enhanced = userChats.map(c => {
        // GROUP row.
        if (c.isGroup) {
            const lastMsg = messages
                .filter((m) => m.chatId === c.id &&
                !(Array.isArray(m.deletedFor) && m.deletedFor.includes(user)) &&
                msgVisibleTo(m, user))
                .slice(-1)[0];
            return {
                id: c.id,
                name: c.name || 'Group',
                lastMessage: lastMsg ? previewFor(lastMsg, user) : 'No messages',
                // Fall back to the group's creation time so a brand-new group (no
                // messages yet) sorts to the TOP of everyone's list as the newest
                // conversation, instead of dropping to the bottom on an empty stamp.
                time: new Date(lastMsg?.timestamp || c.createdAt || Date.now())
                    .toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' }),
                lastTimestamp: lastMsg?.timestamp || c.createdAt || '',
                avatar: c.avatar || null,
                isVerified: false,
                status: 'accepted',
                iSentRequest: false,
                isGroup: true,
                isChannel: c.isChannel === true,
                // Disappearing-message timer, 0 when off (same field as a 1:1 row).
                disappearingTtlMs: disappearingTtl(c),
                creator: (c.creator || '').toLowerCase() || null,
                participants: c.participants || [],
                // Each member's display name, so clients never have to show a handle
                // where a person has a name.
                roles: c.roles || {},
                silenced: Array.isArray(c.silenced) ? c.silenced : [],
                bannedKeywords: Array.isArray(c.bannedKeywords) ? c.bannedKeywords : [],
                participantNames: Object.fromEntries((c.participants || []).map((p) => {
                    const lc = (p || '').toLowerCase();
                    return [lc, users.get(lc)?.name || p];
                })),
                muted: Array.isArray(c.mutedBy) && c.mutedBy.includes(user),
                visibility: c.visibility || 'private',
                inviteCode: c.inviteCode || null,
                ...channelSettings(c),
            };
        }
        const otherUser = c.participants?.find((p) => p && p.toLowerCase() !== user) || user;
        // A secret chat is a separate conversation with the same person, so its
        // last message comes from ITS thread (addressed by chatId), never from the
        // ordinary chat they also share.
        const lastMsg = c.secret
            ? messages.filter((m) => m.chatId === c.id).slice(-1)[0]
            : messages
                .filter(m => isOrdinaryDirect(m, separateIds) &&
                ((m.sender.toLowerCase() === user && m.recipient.toLowerCase() === otherUser.toLowerCase()) ||
                    (m.sender.toLowerCase() === otherUser.toLowerCase() && m.recipient.toLowerCase() === user)))
                .slice(-1)[0];
        return {
            id: c.id,
            name: otherUser,
            // Peer's editable display name (falls back to the handle). Clients show
            // this for display while still routing by `name`/username.
            displayName: users.get(otherUser.toLowerCase())?.name || otherUser,
            lastMessage: lastMsg ? previewFor(lastMsg, user) : 'No messages',
            time: lastMsg
                ? new Date(lastMsg.timestamp).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
                : '',
            // Sortable ISO timestamp of the last message (the `time` field above is
            // a display-only string with no date). Clients sort on this.
            //
            // A pending secret-chat request counts as activity: it should pull the
            // row to the top of the inbox exactly like an incoming message, so the
            // later of the two wins.
            lastTimestamp: [lastMsg?.timestamp || '', c.secretRequest?.at || '']
                .sort()
                .reverse()[0],
            // Secret chat state. `secret` is the settled flag both sides share;
            // `secretRequestFrom` is set only while someone is waiting on an answer.
            secret: c.secret === true,
            secretRequestFrom: c.secretRequest?.from || null,
            // Disappearing-message timer, 0 when off. The inbox does not draw it,
            // but the chat screen needs it the moment it opens rather than after a
            // separate round trip.
            disappearingTtlMs: disappearingTtl(c),
            avatar: users.get(otherUser.toLowerCase())?.avatar || null,
            plus: badgeOn(otherUser),
            // Alline's own bot (bots-official.ts).
            isVerified: !!users.get(otherUser.toLowerCase())?.officialBot,
            status: c.status, // 'pending' | 'accepted'
            // Whether the *current user* initiated this chat — drives the "Message request sent" UI.
            iSentRequest: c.sender && c.sender.toLowerCase() === user,
            isGroup: false,
            // Chats with bots are plaintext: the app sends without encrypting and says so.
            isBot: !!users.get(otherUser.toLowerCase())?.isBot,
            muted: Array.isArray(c.mutedBy) && c.mutedBy.includes(user),
            hasStory: userHasStory(otherUser.toLowerCase()), // active (≤24h) story → ring
            storyAt: latestStoryAt(otherUser.toLowerCase()), // newest story time → grey ring once seen
        };
    });
    // Most-recent conversation first; chats with no messages fall to the bottom
    // (empty string sorts below any ISO timestamp). ISO-8601 sorts chronologically
    // as plain strings.
    enhanced.sort((a, b) => (b.lastTimestamp || '').localeCompare(a.lastTimestamp || ''));
    res.json(enhanced);
});
app.get('/requests', (req, res) => {
    const { username } = req.query;
    if (!username || typeof username !== 'string') {
        return res.status(400).json({ error: 'Username is required' });
    }
    const user = username.toLowerCase();
    if (user !== req.auth.username.toLowerCase()) {
        return res.status(403).json({ error: 'Forbidden' });
    }
    const requests = chats.filter(c => c.status === 'pending' && c.recipient && c.recipient.toLowerCase() === user &&
        // A one-sided delete (decline) hides the request from this user without
        // touching the sender's side.
        !(Array.isArray(c.deletedFor) && c.deletedFor.includes(user)));
    const enhanced = requests.map(c => {
        const lastMsg = messages
            .filter(m => m.sender &&
            m.recipient &&
            c.sender &&
            m.sender.toLowerCase() === c.sender.toLowerCase() &&
            m.recipient.toLowerCase() === user)
            .slice(-1)[0];
        return {
            id: c.id,
            sender: c.sender,
            senderName: users.get(c.sender.toLowerCase())?.name || c.sender,
            text: lastMsg?.text || '',
            timestamp: lastMsg?.timestamp || '',
            avatar: users.get(c.sender.toLowerCase())?.avatar || null,
            paidFee: c.paidFee || 0,
        };
    });
    // Newest request first.
    enhanced.sort((a, b) => (b.timestamp || '').localeCompare(a.timestamp || ''));
    res.json(enhanced);
});
// Create a group chat. Body: { name, members: [username...], avatar? }. The
// creator is always added. Members must be registered users (E2EE needs their
// device keys). At least 2 others required.
// Short, unambiguous, URL-safe invite code (no 0/1/l/o). Unique across groups.
function newInviteCode() {
    const alphabet = 'abcdefghijkmnpqrstuvwxyz23456789';
    let code = '';
    do {
        code = '';
        for (let i = 0; i < 8; i++)
            code += alphabet[Math.floor(Math.random() * alphabet.length)];
    } while (chats.some((c) => c.inviteCode === code));
    return code;
}
// Discover: public groups + channels anyone can join (the Communities tab).
// Only `visibility:'public'` spaces are ever listed — private ones never leak.
app.get('/discover', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const spaces = chats
        .filter((c) => c.isGroup && c.visibility === 'public')
        .map((c) => {
        const members = Array.isArray(c.participants) ? c.participants : [];
        return {
            id: c.id,
            name: c.name || (c.isChannel ? 'Channel' : 'Group'),
            avatar: c.avatar || null,
            description: c.description || '',
            isChannel: c.isChannel === true,
            memberCount: members.length,
            inviteCode: c.inviteCode || null,
            joined: members.some((p) => (p || '').toLowerCase() === me),
        };
    })
        .sort((a, b) => b.memberCount - a.memberCount)
        .slice(0, 100);
    res.json({ spaces });
});
// Free-tier cap on how many channels one account may own.
const MAX_CHANNELS_PER_USER = 3;
app.post('/groups', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const { name, members, avatar, visibility, description, isChannel } = req.body || {};
    if (typeof name !== 'string' || !name.trim() || name.length > 100) {
        return res.status(400).json({ error: 'name required (1..100 chars)' });
    }
    const channel = isChannel === true;
    // Members are optional for channels (broadcast — people join via the link).
    if (!channel && !Array.isArray(members)) {
        return res.status(400).json({ error: 'members required' });
    }
    // Free-tier limit: cap how many channels a single account can own.
    if (channel) {
        const owned = chats.filter((c) => c.isChannel && (c.creator || '').toLowerCase() === me).length;
        if (owned >= MAX_CHANNELS_PER_USER) {
            return res.status(403).json({
                error: `Free accounts can create up to ${MAX_CHANNELS_PER_USER} channels.`,
                code: 'channel_limit',
            });
        }
    }
    // Invite-based flow sends a `visibility` (or is a channel) and starts with no
    // members — people join via the link. Legacy member-picking flow (private
    // E2E groups) omits visibility and still needs ≥2 picked members.
    const inviteFlow = typeof visibility === 'string' || channel;
    const vis = visibility === 'public' ? 'public' : 'private';
    const set = new Set();
    for (const m of Array.isArray(members) ? members : []) {
        if (typeof m === 'string' && m.trim()) {
            const lc = m.trim().toLowerCase();
            if (users.has(lc))
                set.add(lc);
        }
    }
    set.add(me);
    if (!inviteFlow && set.size < 3) {
        return res.status(400).json({ error: 'Pick at least 2 people who are on Alline' });
    }
    const group = {
        id: newId(),
        isGroup: true,
        isChannel: channel,
        name: name.trim().slice(0, 100),
        avatar: typeof avatar === 'string' && avatar ? avatar : null,
        creator: me,
        participants: Array.from(set),
        status: 'accepted',
        createdAt: new Date().toISOString(),
        visibility: vis,
        // Channels are owner-broadcast: only the creator may post.
        adminOnly: channel ? true : undefined,
        description: typeof description === 'string' ? description.slice(0, 300) : '',
        inviteCode: newInviteCode(),
    };
    chats.push(group);
    saveChats();
    // Live-notify every member so the group appears without waiting for a poll.
    for (const p of group.participants) {
        io.to((p || '').toLowerCase()).emit('group_created', {
            id: group.id, name: group.name, avatar: group.avatar, participants: group.participants,
        });
    }
    return res.status(201).json(group);
});
// Join a group by its invite code. The link is the invitation: a valid code
// lets the caller straight in, unless the owner turned on "Require approval
// to join" — then it files a join request the owner approves or declines
// from the chat (see /groups/:id/requests below), and the caller gets a 202
// with `pending: true` instead of the group.
app.post('/groups/join', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const code = typeof req.body?.inviteCode === 'string' ? req.body.inviteCode.trim() : '';
    if (!code)
        return res.status(400).json({ error: 'inviteCode required' });
    const g = chats.find((c) => c.isGroup && c.inviteCode === code);
    if (!g)
        return res.status(404).json({ error: 'Invalid or expired invite' });
    if (!Array.isArray(g.participants))
        g.participants = [];
    const already = g.participants.some((p) => (p || '').toLowerCase() === me);
    if (already)
        return res.json(g);
    const isOwner = (g.creator || '').toLowerCase() === me;
    if (isBannedFromGroup(g, me)) {
        return res.status(403).json({ error: "You can't join this group" });
    }
    // Public spaces are discoverable and joined from the directory by design;
    // the link switch only governs private groups.
    if (g.allowJoinLink === false && g.visibility !== 'public' && !isOwner) {
        return res.status(403).json({ error: 'This invite link has been turned off' });
    }
    if (g.requireApproval === true && !isOwner) {
        if (!Array.isArray(g.joinRequests))
            g.joinRequests = [];
        const existing = g.joinRequests.find((r) => r.username === me);
        if (!existing) {
            const request = { username: me, requestedAt: new Date().toISOString() };
            g.joinRequests.push(request);
            saveChats();
            emitJoinRequests(g);
            if (g.notifyRequests !== false)
                for (const owner of groupManagers(g)) {
                    pushToUser(owner, {
                        type: 'event',
                        sender: users.get(me)?.name || me,
                        text: `Asked to join ${g.name || 'your group'}`,
                        extra: { kind: 'join_request', groupId: g.id, from: me },
                    });
                }
        }
        return res.status(202).json({ pending: true, id: g.id, name: g.name || '', avatar: g.avatar || null });
    }
    addGroupMembers(g, [me]);
    return res.json(g);
});
// ─── Join requests ─────────────────────────────────────────────────────────
// Filed by /groups/join when a group requires approval. Only the owner sees
// and settles them. Every change is pushed to the owner's devices as
// `group_join_requests` (the full current list), so the in-chat card and the
// Manage popup stay in sync across phones without polling.
/** A pending request as clients see it — with the requester's profile. */
function joinRequestPublic(r) {
    const u = users.get(r.username);
    return {
        username: r.username,
        name: (u && u.name) || r.username,
        avatar: pubImg((u && u.avatar) || null),
        requestedAt: r.requestedAt || '',
    };
}
function emitJoinRequests(g) {
    const payload = { groupId: g.id, requests: (g.joinRequests || []).map(joinRequestPublic) };
    for (const u of groupManagers(g))
        io.to(u).emit('group_join_requests', payload);
}
/** Add people to a group and tell everyone — members get the new roster, the
 *  newcomers get the group itself so it appears in their inbox. */
function addGroupMembers(g, newcomers) {
    const have = new Set((g.participants || []).map((p) => (p || '').toLowerCase()));
    const added = newcomers.filter((u) => !have.has(u));
    if (added.length === 0)
        return;
    g.participants.push(...added);
    saveChats();
    for (const p of g.participants) {
        io.to((p || '').toLowerCase()).emit('group_updated', {
            id: g.id, name: g.name, avatar: g.avatar, participants: g.participants,
        });
    }
    for (const u of added) {
        io.to(u).emit('group_created', {
            id: g.id, name: g.name, avatar: g.avatar, participants: g.participants,
        });
    }
}
function ownedGroupOr403(req, res) {
    const me = req.auth.username.toLowerCase();
    const g = chats.find((c) => c.id === req.params.id && c.isGroup);
    if (!g) {
        res.status(404).json({ error: 'Group not found' });
        return null;
    }
    if (groupRank(g, me) < ROLE_RANK.moderator) {
        res.status(403).json({ error: 'Only the owner, admins and moderators can manage join requests' });
        return null;
    }
    if (!Array.isArray(g.joinRequests))
        g.joinRequests = [];
    return g;
}
/** `username` (one) or `usernames` (several) from a request body, lowercased. */
function requestTargets(body) {
    const raw = Array.isArray(body?.usernames) ? body.usernames : [body?.username];
    return Array.from(new Set(raw.filter((u) => typeof u === 'string' && u.trim()).map((u) => u.trim().toLowerCase())));
}
app.get('/groups/:id/requests', (req, res) => {
    const g = ownedGroupOr403(req, res);
    if (!g)
        return;
    return res.json(g.joinRequests.map(joinRequestPublic));
});
app.post('/groups/:id/requests/approve', (req, res) => {
    const g = ownedGroupOr403(req, res);
    if (!g)
        return;
    const targets = requestTargets(req.body).filter((u) => g.joinRequests.some((r) => r.username === u));
    if (targets.length === 0)
        return res.status(404).json({ error: 'No matching request' });
    g.joinRequests = g.joinRequests.filter((r) => !targets.includes(r.username));
    if (!Array.isArray(g.participants))
        g.participants = [];
    addGroupMembers(g, targets);
    saveChats();
    emitJoinRequests(g);
    for (const u of targets) {
        pushToUser(u, {
            type: 'event',
            sender: g.name || 'Group',
            text: 'Your request to join was approved',
            extra: { kind: 'join_approved', groupId: g.id },
        });
    }
    return res.json({ success: true, requests: g.joinRequests.map(joinRequestPublic), group: groupDetail(g) });
});
app.post('/groups/:id/requests/deny', (req, res) => {
    const g = ownedGroupOr403(req, res);
    if (!g)
        return;
    const targets = requestTargets(req.body);
    const before = g.joinRequests.length;
    g.joinRequests = g.joinRequests.filter((r) => !targets.includes(r.username));
    if (g.joinRequests.length === before)
        return res.status(404).json({ error: 'No matching request' });
    saveChats();
    emitJoinRequests(g);
    return res.json({ success: true, requests: g.joinRequests.map(joinRequestPublic) });
});
// Replace the invite code, so every link shared so far stops working.
app.post('/groups/:id/invite-link/reset', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const g = chats.find((c) => c.id === req.params.id && c.isGroup);
    if (!g)
        return res.status(404).json({ error: 'Group not found' });
    if ((g.creator || '').toLowerCase() !== me) {
        return res.status(403).json({ error: 'Only the owner can reset the link' });
    }
    g.inviteCode = newInviteCode();
    saveChats();
    notifyGroupUpdated(g);
    return res.json({ inviteCode: g.inviteCode });
});
// ─── Banned members (owner only) ───────────────────────────────────────────
// Banning happens through /groups/members/remove with ban: true.
function bannedMemberPublic(b) {
    const u = users.get(b.username);
    return {
        username: b.username,
        name: (u && u.name) || b.username,
        avatar: pubImg((u && u.avatar) || null),
        bannedAt: b.bannedAt || '',
    };
}
app.get('/groups/:id/bans', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const g = chats.find((c) => c.id === req.params.id && c.isGroup);
    if (!g)
        return res.status(404).json({ error: 'Group not found' });
    if (!isGroupOwner(g, me))
        return res.status(403).json({ error: 'Only the owner can see bans' });
    return res.json((g.bannedMembers || []).map(bannedMemberPublic));
});
app.post('/groups/:id/bans/remove', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const g = chats.find((c) => c.id === req.params.id && c.isGroup);
    if (!g)
        return res.status(404).json({ error: 'Group not found' });
    if (!isGroupOwner(g, me))
        return res.status(403).json({ error: 'Only the owner can unban' });
    const targets = requestTargets(req.body);
    const before = (g.bannedMembers || []).length;
    g.bannedMembers = (g.bannedMembers || []).filter((b) => !targets.includes(b.username));
    if (g.bannedMembers.length === before)
        return res.status(404).json({ error: 'Not banned' });
    saveChats();
    notifyGroupUpdated(g);
    return res.json(g.bannedMembers.map(bannedMemberPublic));
});
// Leave a group: remove the caller from `participants`. If the group is left
// with no one, drop it entirely. The leaver gets `chat_deleted` so the row
// disappears from their inbox; remaining members get `group_left` to refresh
// their member count.
app.post('/groups/leave', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const { groupId } = req.body || {};
    if (!groupId || typeof groupId !== 'string') {
        return res.status(400).json({ error: 'groupId is required' });
    }
    const idx = chats.findIndex((c) => c.id === groupId && c.isGroup);
    if (idx === -1) {
        return res.status(404).json({ error: 'Group not found' });
    }
    const group = chats[idx];
    const before = (group.participants || []).length;
    group.participants = (group.participants || []).filter((p) => (p || '').toLowerCase() !== me);
    if (group.participants.length === before) {
        return res.status(403).json({ error: 'Not a member' });
    }
    // Drop me from the muted set too so a future re-join starts clean.
    if (Array.isArray(group.mutedBy)) {
        group.mutedBy = group.mutedBy.filter((u) => u !== me);
    }
    forgetMemberRole(group, me);
    const remaining = [...group.participants];
    if (group.participants.length === 0) {
        chats.splice(idx, 1);
    }
    saveChats();
    io.to(me).emit('chat_deleted', { chatId: groupId, deletedBy: req.auth.username });
    for (const p of remaining) {
        io.to((p || '').toLowerCase()).emit('group_left', {
            chatId: groupId,
            user: req.auth.username,
            participants: remaining,
        });
    }
    return res.json({ success: true });
});
// Mute / unmute a chat (group or 1:1) for the caller. Records the user in the
// chat's `mutedBy` set; the send-message push path skips muted recipients so
// their phone stays quiet while the message still lands in the thread.
app.post('/chats/mute', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const { chatId, muted } = req.body || {};
    if (!chatId || typeof chatId !== 'string') {
        return res.status(400).json({ error: 'chatId is required' });
    }
    const chat = chats.find((c) => c.id === chatId);
    if (!chat) {
        return res.status(404).json({ error: 'Chat not found' });
    }
    const participantsLc = (chat.participants || []).map((p) => (p || '').toLowerCase());
    if (!participantsLc.includes(me)) {
        return res.status(403).json({ error: 'Forbidden' });
    }
    if (!Array.isArray(chat.mutedBy))
        chat.mutedBy = [];
    const has = chat.mutedBy.includes(me);
    if (muted === true && !has)
        chat.mutedBy.push(me);
    else if (muted === false && has) {
        chat.mutedBy = chat.mutedBy.filter((u) => u !== me);
    }
    saveChats();
    return res.json({ success: true, muted: chat.mutedBy.includes(me) });
});
// ─── QR sign-in (device pairing) ───────────────────────────────────────────
// A browser shows a QR carrying a nonce it just registered. A phone that is
// ALREADY signed in scans it and claims the nonce, which mints a token for the
// scanning user; the browser polls and picks that token up.
//
// In-memory on purpose: a pairing code that survives a restart is a credential
// sitting on disk for no benefit — the browser simply generates a new one.
/** Phone (signed in): "sign that browser in as me." */
app.post('/link/claim', (req, res) => {
    const nonce = String((req.body || {}).nonce || '').slice(0, 128);
    const entry = linkNonces.get(nonce);
    if (!entry)
        return res.status(404).json({ error: 'Code expired — refresh the page' });
    if (entry.token)
        return res.status(409).json({ error: 'Already used' });
    const u = users.get(req.auth.username.toLowerCase());
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    entry.token = issueToken({ id: u.id, username: u.username }, undefined, { ip: req.ip, ua: String(req.headers['user-agent'] || '') });
    entry.user = { id: u.id, username: u.username, avatar: u.avatar || null, name: u.name || u.username };
    res.json({ success: true });
});
// ─── Secret chats ──────────────────────────────────────────────────────────
// A secret chat is an ordinary 1:1 chat with `secret: true`. It has to be
// asked for and granted: one side raises a request, the other approves, and
// only then does the flag flip. Nothing about the transport changes here —
// clients tighten their own behaviour (forced maximum encryption, biometric
// gate, screenshot block) off this flag, and the server enforces the one part
// they can't: messages older than a day stop being served.
const SECRET_TTL_MS = 24 * 60 * 60 * 1000;
// ─── Disappearing messages ─────────────────────────────────────────────────
//
// A per-chat time-to-live. `chat.disappearing = { ttlMs, since, by }`; absent
// or ttlMs <= 0 means off. Only messages sent AFTER `since` expire, so turning
// the timer on never retroactively destroys history the other side has already
// read — the same rule Signal and Telegram follow.
//
// Enforcement is in two places on purpose. The read paths refuse to serve an
// expired message, which is what makes the guarantee immediate; the sweeper
// removes it from disk, which is what makes it true. Either alone is a
// half-measure: filtering leaves the text in a file forever, and sweeping
// alone would serve expired messages for up to a sweep interval.
/** Ceiling on the timer: a year. Anything longer is not "disappearing". */
const DISAPPEARING_MAX_MS = 365 * 24 * 60 * 60 * 1000;
/** The live TTL for a chat, or 0 when the feature is off. */
function disappearingTtl(chat) {
    const d = chat && chat.disappearing;
    if (!d || typeof d.ttlMs !== 'number' || d.ttlMs <= 0)
        return 0;
    return d.ttlMs;
}
/**
 * Has this message outlived its chat's timer?
 *
 * System notices are exempt. "You enabled disappearing messages for 1 day" has
 * to outlive the first day or the thread silently loses the only record of why
 * everything in it keeps vanishing.
 */
/**
 * A group message with `privateTo` is a private reply: it lives in the group's
 * thread but belongs to its sender and that one member only. Nobody else is
 * sent it, lists it, previews it, reads it, or hears about edits, deletes and
 * reactions on it. (Its text is also only encrypted for those two.)
 */
function msgVisibleTo(m, userLc) {
    if (!m || !m.privateTo)
        return true;
    return (m.sender || '').toLowerCase() === userLc || m.privateTo === userLc;
}
/** Who hears about a group message: every member, or the two of a private reply. */
function groupAudience(group, m) {
    const all = (group.participants || []).map((p) => (p || '').toLowerCase());
    return all.filter((p) => msgVisibleTo(m, p));
}
/**
 * The clock starts when the message is READ, not when it is sent: `seenAt` is
 * the first time someone other than its sender had it on screen (group: the
 * first such member). Unread, it waits. `readAt` stands in for messages read
 * before `seenAt` existed.
 */
function isExpired(m, chat, now) {
    if (!m || m.system)
        return false;
    const ttl = disappearingTtl(chat);
    if (ttl <= 0)
        return false;
    const sentAt = new Date(m.timestamp).getTime();
    if (!Number.isFinite(sentAt))
        return false;
    const since = new Date(chat.disappearing.since).getTime();
    if (Number.isFinite(since) && sentAt < since)
        return false;
    const seenAt = new Date(m.seenAt || m.readAt || '').getTime();
    if (!Number.isFinite(seenAt))
        return false;
    return seenAt + ttl <= now;
}
/**
 * `viewerLc` has `chat` on screen: start the timer on every timed message in
 * it that someone else sent. Deliberately separate from read receipts: it
 * runs with receipts off and in incognito, and tells nobody anything; the
 * message simply goes `ttl` later. Returns whether anything changed.
 */
function startDisappearingClocks(chat, viewerLc, nowIso) {
    if (!chat || disappearingTtl(chat) <= 0)
        return false;
    const since = new Date(chat.disappearing.since).getTime();
    // A 1:1 message may predate chatId; it belongs by its pair instead.
    const pair = chat.isGroup ? null : (chat.participants || []).map((x) => (x || '').toLowerCase());
    const inChat = (m) => m.chatId
        ? m.chatId === chat.id
        : !!pair && !chat.secret && pair.includes((m.sender || '').toLowerCase()) && pair.includes((m.recipient || '').toLowerCase());
    let changed = false;
    for (const m of messages) {
        if (m.seenAt || m.system || m.isDeleted)
            continue;
        if (!inChat(m))
            continue;
        if ((m.sender || '').toLowerCase() === viewerLc)
            continue;
        if (!msgVisibleTo(m, viewerLc))
            continue;
        if (Array.isArray(m.deletedFor) && m.deletedFor.includes(viewerLc))
            continue;
        const sentAt = new Date(m.timestamp).getTime();
        if (Number.isFinite(since) && sentAt < since)
            continue;
        m.seenAt = nowIso;
        changed = true;
    }
    return changed;
}
/** The chat a message belongs to — by id when it has one, else by the pair. */
function chatOfMessage(m) {
    if (m && m.chatId)
        return chats.find((c) => c.id === m.chatId);
    if (m && m.sender && m.recipient) {
        return findDirectChat(String(m.sender).toLowerCase(), String(m.recipient).toLowerCase());
    }
    return undefined;
}
/** Read-path filter. Applied wherever history or a preview is served. */
function notExpired(m, now = Date.now()) {
    return !isExpired(m, chatOfMessage(m), now);
}
/** "1 day", "30 minutes" — the label the system notice is written with. */
function disappearingLabel(ttlMs) {
    const units = [
        ['month', 30 * 24 * 60 * 60 * 1000],
        ['week', 7 * 24 * 60 * 60 * 1000],
        ['day', 24 * 60 * 60 * 1000],
        ['hour', 60 * 60 * 1000],
        ['minute', 60 * 1000],
        ['second', 1000],
    ];
    for (const [name, ms] of units) {
        if (ttlMs >= ms && ttlMs % ms === 0) {
            const n = ttlMs / ms;
            return `${n} ${name}${n === 1 ? '' : 's'}`;
        }
    }
    const secs = Math.max(1, Math.round(ttlMs / 1000));
    return `${secs} second${secs === 1 ? '' : 's'}`;
}
/**
 * Hard-delete what the read paths are already hiding.
 *
 * Runs on a short interval because the shortest timer a user can pick is
 * seconds; a five-minute sweep would leave a five-second message on disk for
 * five minutes.
 */
function sweepDisappearingMessages() {
    const timed = new Map();
    for (const c of chats)
        if (disappearingTtl(c) > 0)
            timed.set(c.id, c);
    if (timed.size === 0)
        return;
    const now = Date.now();
    const removed = [];
    for (let i = messages.length - 1; i >= 0; i--) {
        const m = messages[i];
        const chat = chatOfMessage(m);
        if (!chat || !timed.has(chat.id))
            continue;
        if (isExpired(m, chat, now)) {
            removed.push({ chatId: chat.id, id: m.id });
            messages.splice(i, 1);
        }
    }
    if (removed.length === 0)
        return;
    saveMessages();
    console.log(`Disappearing: expired ${removed.length} message(s)`);
    // Tell every open client which ids went, so a thread on screen empties out
    // as it happens rather than the next time it is re-fetched.
    const byChat = new Map();
    for (const r of removed) {
        if (!byChat.has(r.chatId))
            byChat.set(r.chatId, []);
        byChat.get(r.chatId).push(r.id);
    }
    for (const [chatId, ids] of byChat) {
        const chat = timed.get(chatId);
        for (const p of chat.participants || []) {
            io.to(String(p).toLowerCase()).emit('messages_expired', { chatId, ids });
        }
    }
}
setInterval(sweepDisappearingMessages, 5_000).unref();
/**
 * The inbox preview of a message for `viewer`. A timer notice is stored once,
 * led by the actor's profile name ("mia enabled disappearing…"); the actor's
 * own inbox should read "You enabled…".
 */
function previewFor(m, viewer) {
    const text = m.text || '';
    if (m.system === 'disappearing' && (m.sender || '').toLowerCase() === viewer) {
        const at = [' enabled disappearing', ' turned off disappearing']
            .map((k) => text.indexOf(k)).filter((i) => i > 0).sort((a, b) => a - b)[0];
        if (at !== undefined)
            return 'You' + text.slice(at);
    }
    return text || 'No messages';
}
/** The ordinary (non-secret) 1:1 chat between two users, or undefined. */
function findDirectChat(aLc, bLc) {
    return chats.find((c) => {
        if (c.isGroup || c.secret)
            return false;
        const p = (c.participants || []).map((x) => (x || '').toLowerCase());
        return p.includes(aLc) && p.includes(bLc);
    });
}
/** The SECRET chat between two users, or undefined. Separate record, own id. */
function findSecretChat(aLc, bLc) {
    return chats.find((c) => {
        if (c.isGroup || !c.secret)
            return false;
        const p = (c.participants || []).map((x) => (x || '').toLowerCase());
        return p.includes(aLc) && p.includes(bLc);
    });
}
/**
 * Turn the timer on, change it, or turn it off.
 *
 * Body: { peer } for a 1:1, or { chatId } for a group / secret thread, plus
 * `ttlMs` (0 = off). Either participant may set it: a timer one side could
 * veto would be a timer neither side could rely on.
 */
app.post('/chats/disappearing', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const body = req.body || {};
    const peer = String(body.peer || '').toLowerCase();
    const chatId = String(body.chatId || '');
    const ttlRaw = Number(body.ttlMs);
    const ttlMs = Number.isFinite(ttlRaw) ? Math.max(0, Math.min(DISAPPEARING_MAX_MS, Math.floor(ttlRaw))) : 0;
    let chat;
    if (chatId) {
        chat = chats.find((c) => c.id === chatId);
    }
    else if (peer && peer !== me) {
        // A secret thread already expires on its own clock; the ordinary thread is
        // the one this timer is for.
        chat = findDirectChat(me, peer);
        if (!chat) {
            const fee = messageFeeFor(me, peer);
            if (fee > 0)
                return res.status(402).json({ error: 'paid_message_required', fee });
            chat = {
                id: newId(),
                participants: [me, peer],
                sender: me,
                recipient: peer,
                status: 'pending',
                createdAt: new Date().toISOString(),
            };
            chats.push(chat);
        }
    }
    if (!chat)
        return res.status(404).json({ error: 'Chat not found' });
    const inIt = (chat.participants || []).some((x) => (x || '').toLowerCase() === me);
    if (!inIt)
        return res.status(403).json({ error: 'Forbidden' });
    const was = disappearingTtl(chat);
    if (ttlMs > 0) {
        // `since` is reset on every change. Shortening the timer must not reach
        // back and delete messages that were already safe under the old one.
        chat.disappearing = { ttlMs, since: new Date().toISOString(), by: me };
    }
    else {
        delete chat.disappearing;
    }
    saveChats();
    const actorName = users.get(me)?.name || me;
    const notice = ttlMs > 0
        ? `${actorName} enabled disappearing messages for ${disappearingLabel(ttlMs)}`
        : `${actorName} turned off disappearing messages`;
    // Written as a real message so it lands in history for both sides and
    // survives a reload. `system` marks it exempt from its own timer.
    const sysMsg = {
        id: newId(),
        sender: me,
        recipient: chat.isGroup ? undefined : (chat.participants || []).find((x) => (x || '').toLowerCase() !== me),
        text: notice,
        timestamp: new Date().toISOString(),
        chatId: chat.id,
        system: 'disappearing',
        disappearingEvent: { ttlMs, by: me },
    };
    if (!sysMsg.recipient)
        delete sysMsg.recipient;
    messages.push(sysMsg);
    saveMessages();
    for (const raw of chat.participants || []) {
        const u = String(raw).toLowerCase();
        io.to(u).emit('new_message', sysMsg);
        io.to(u).emit('disappearing_changed', {
            chatId: chat.id,
            peer: chat.isGroup ? undefined : (chat.participants || []).find((x) => (x || '').toLowerCase() !== u),
            ttlMs,
            by: me,
            since: ttlMs > 0 ? chat.disappearing.since : null,
        });
    }
    if (ttlMs !== was) {
        for (const raw of chat.participants || []) {
            const u = String(raw).toLowerCase();
            if (u === me)
                continue;
            pushToUser(u, { type: 'event', sender: actorName, text: notice, extra: { kind: 'disappearing' } });
        }
    }
    return res.json({ success: true, ttlMs });
});
app.post('/chats/secret/request', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const peer = String((req.body || {}).peer || '').toLowerCase();
    if (!peer || peer === me)
        return res.status(400).json({ error: 'peer is required' });
    // A secret chat is its OWN conversation sitting alongside the ordinary one,
    // not a mode the ordinary one switches into — so the normal chat and its
    // history are left completely untouched.
    let chat = findSecretChat(me, peer);
    if (chat && chat.status === 'accepted') {
        return res.status(409).json({ error: 'Already a secret chat' });
    }
    if (!chat) {
        // A secret request to someone who charges is still a message request.
        const fee = messageFeeFor(me, peer);
        if (fee > 0)
            return res.status(402).json({ error: 'paid_message_required', fee });
        chat = {
            id: newId(),
            participants: [me, peer],
            isGroup: false,
            secret: true,
            // Stays out of the peer's list until they approve; the requester sees
            // it right away, the same rule ordinary message requests follow.
            status: 'pending',
            sender: me,
            createdAt: new Date().toISOString(),
        };
        chats.push(chat);
    }
    chat.secretRequest = { from: me, at: new Date().toISOString() };
    saveChats();
    // The peer's inbox should surface this like a new message would: the socket
    // event refreshes an open app, the push covers a closed one, and `at` feeds
    // the chat-list sort so the row jumps to the top either way.
    io.to(peer).emit('secret_request', { chatId: chat.id, from: me, at: chat.secretRequest.at });
    io.to(me).emit('secret_request_sent', { chatId: chat.id, to: peer });
    pushToUser(peer, {
        type: 'event',
        sender: users.get(me)?.name || me,
        text: 'Sent you a secret chat request',
        extra: { kind: 'secret_request', from: me },
    });
    return res.json({ success: true });
});
app.post('/chats/secret/approve', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const peer = String((req.body || {}).peer || '').toLowerCase();
    const chat = findSecretChat(me, peer);
    if (!chat)
        return res.status(404).json({ error: 'Chat not found' });
    // Only the side that was ASKED can approve — otherwise the requester could
    // grant their own request and open a secret chat nobody agreed to.
    if (!chat.secretRequest || chat.secretRequest.from !== peer) {
        return res.status(403).json({ error: 'No request to approve' });
    }
    chat.status = 'accepted';
    chat.secretSince = new Date().toISOString();
    delete chat.secretRequest;
    saveChats();
    for (const u of [me, peer])
        io.to(u).emit('secret_approved', { chatId: chat.id, peer: u === me ? peer : me });
    pushToUser(peer, {
        type: 'event',
        sender: users.get(me)?.name || me,
        text: 'Accepted your secret chat request',
        extra: { kind: 'secret_approved', from: me },
    });
    return res.json({ success: true });
});
app.post('/chats/secret/decline', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const peer = String((req.body || {}).peer || '').toLowerCase();
    const chat = findSecretChat(me, peer);
    if (!chat)
        return res.json({ success: true });
    const id = chat.id;
    // A declined request leaves nothing behind: the chat was only ever created
    // to carry the request, and it has no messages yet.
    if (chat.status !== 'accepted') {
        const i = chats.indexOf(chat);
        if (i >= 0)
            chats.splice(i, 1);
    }
    else {
        delete chat.secretRequest;
    }
    saveChats();
    for (const u of [me, peer])
        io.to(u).emit('secret_declined', { chatId: id });
    return res.json({ success: true });
});
/** Deletes the secret chat and everything in it. Either side can, for both. */
app.post('/chats/secret/off', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const peer = String((req.body || {}).peer || '').toLowerCase();
    const chat = findSecretChat(me, peer);
    if (!chat)
        return res.status(404).json({ error: 'Chat not found' });
    const id = chat.id;
    const i = chats.indexOf(chat);
    if (i >= 0)
        chats.splice(i, 1);
    // Ending a secret chat burns its history — leaving the messages behind
    // would outlive the conversation they belonged to.
    for (let j = messages.length - 1; j >= 0; j--) {
        if (messages[j].chatId === id)
            messages.splice(j, 1);
    }
    saveChats();
    saveMessages();
    for (const u of [me, peer])
        io.to(u).emit('secret_off', { chatId: id });
    return res.json({ success: true });
});
// ─── Group management ──────────────────────────────────────────────────────
// Serialised group detail, shared by the GET endpoint + the mutation
// responses so the client always gets the same shape back.
// Channel posting settings (owner-controlled, surfaced through the composer's
// gear popover). reactionSet === null means "all emoji allowed"; a non-empty
// array restricts subscribers to that set. Defaults are permissive so existing
// channels behave as before.
function channelSettings(g) {
    return {
        reactionsOn: g.reactionsOn !== false,
        reactionSet: Array.isArray(g.reactionSet) ? g.reactionSet : null,
        commentsOn: g.commentsOn !== false,
        commentsMedia: g.commentsMedia !== false,
        signMessages: g.signMessages === true,
        silentPosts: g.silentPosts === true,
    };
}
function groupDetail(group) {
    return {
        id: group.id,
        name: group.name || '',
        avatar: group.avatar || null,
        description: group.description || '',
        creator: (group.creator || '').toLowerCase(),
        participants: group.participants || [],
        roles: group.roles || {},
        silenced: Array.isArray(group.silenced) ? group.silenced : [],
        adminOnly: group.adminOnly === true,
        requireApproval: group.requireApproval === true,
        // Invite-link switch and the owner's "Notify me of requests" choice.
        allowJoinLink: group.allowJoinLink !== false,
        notifyRequests: group.notifyRequests !== false,
        // Permissions page.
        membersCanInvite: group.membersCanInvite !== false,
        membersCanEditInfo: group.membersCanEditInfo !== false,
        sendPermission: group.sendPermission === 'owner' ? 'owner' : 'all',
        slowModeSeconds: typeof group.slowModeSeconds === 'number' ? group.slowModeSeconds : 0,
        onlyOwnerPins: group.onlyOwnerPins === true,
        bannedCount: Array.isArray(group.bannedMembers) ? group.bannedMembers.length : 0,
        // The pinned message's id; clients show it from their own (decrypted) copy.
        pinnedMessageId: group.pinnedMessageId || null,
        isChannel: group.isChannel === true,
        visibility: group.visibility || 'private',
        inviteCode: group.inviteCode || null,
        // Words that block a send client-side (see /groups/settings) — the
        // server never inspects message text for these; ordinary group chats
        // are E2E-encrypted, so enforcement has to happen on the sending
        // device before the plaintext is ever wrapped for the wire.
        bannedKeywords: Array.isArray(group.bannedKeywords) ? group.bannedKeywords : [],
        // Through eventPublic so status is computed fresh on every read and no
        // internal bookkeeping (sentReminders) reaches a client.
        events: Array.isArray(group.events) ? group.events.map(eventPublic) : [],
        eventBanner: group.eventBanner || null,
        createdAt: group.createdAt || null,
        ...channelSettings(group),
    };
}
// True if `meLc` may edit group metadata (name/photo/description/members).
// When adminOnly is set, only the creator qualifies; otherwise any member.
function canEditGroup(group, meLc) {
    if (group.adminOnly === true)
        return (group.creator || '').toLowerCase() === meLc;
    return true;
}
function isGroupOwner(group, meLc) {
    return (group.creator || '').toLowerCase() === meLc;
}
const GROUP_ROLES = ['participant', 'senior', 'moderator', 'admin'];
const ROLE_RANK = { participant: 0, senior: 1, moderator: 2, admin: 3, owner: 4 };
const SENIOR_COOLDOWN_MS = 60_000;
const seniorLastAction = new Map(); // `${groupId}:${user}` → ms
function groupRoleOf(group, uLc) {
    if (isGroupOwner(group, uLc))
        return 'owner';
    const r = group.roles && group.roles[uLc];
    return GROUP_ROLES.includes(r) ? r : 'participant';
}
function groupRank(group, uLc) { return ROLE_RANK[groupRoleOf(group, uLc)] ?? 0; }
function isSilenced(group, uLc) {
    return Array.isArray(group.silenced) && group.silenced.includes(uLc);
}
/** Can `actor` mute / remove / ban `target`? Returns an error string, or null when allowed. */
function moderationError(group, actor, target, action) {
    if (actor === target)
        return 'You can’t do that to yourself';
    if (isGroupOwner(group, target))
        return 'Nobody can do that to the owner';
    const a = groupRoleOf(group, actor), t = groupRoleOf(group, target);
    if (a === 'owner' || a === 'admin')
        return null;
    if (a === 'moderator')
        return t === 'admin' ? 'Moderators can’t act on admins' : null;
    if (a === 'senior') {
        if (action === 'ban')
            return 'Seniors can’t ban';
        if (t !== 'participant')
            return 'Seniors can only act on participants';
        const wait = (seniorLastAction.get(`${group.id}:${actor}`) || 0) + SENIOR_COOLDOWN_MS - Date.now();
        if (wait > 0)
            return `Wait ${Math.ceil(wait / 1000)}s before doing that again`;
        return null;
    }
    return 'You don’t have permission to do that';
}
function noteModeration(group, actor) {
    if (groupRoleOf(group, actor) === 'senior')
        seniorLastAction.set(`${group.id}:${actor}`, Date.now());
}
/** Can `actor` give `target` the role `role`? Error string, or null. */
function roleChangeError(group, actor, target, role) {
    if (!GROUP_ROLES.includes(role))
        return 'Unknown role';
    if (actor === target)
        return 'You can’t change your own role';
    if (isGroupOwner(group, target))
        return 'The owner’s role can’t be changed';
    const a = groupRoleOf(group, actor), t = groupRoleOf(group, target);
    if (a === 'owner' || a === 'admin')
        return null;
    if (a === 'moderator') {
        if (t === 'admin')
            return 'Moderators can’t change an admin’s role';
        if (role === 'admin')
            return 'Moderators can’t make admins';
        return null;
    }
    return 'You don’t have permission to change roles';
}
/** Who handles join requests: the owner, admins and moderators. */
function groupManagers(group) {
    return (group.participants || []).map((p) => (p || '').toLowerCase())
        .filter((u) => groupRank(group, u) >= ROLE_RANK.moderator);
}
function forgetMemberRole(group, uLc) {
    if (group.roles && group.roles[uLc])
        delete group.roles[uLc];
    if (Array.isArray(group.silenced))
        group.silenced = group.silenced.filter((u) => u !== uLc);
}
// Name / photo / description. "Only owner can edit" wins; otherwise the
// owner's "Allow members to edit info" switch decides.
function canEditGroupInfo(group, meLc) {
    if (isGroupOwner(group, meLc))
        return true;
    if (group.adminOnly === true)
        return false;
    return group.membersCanEditInfo !== false;
}
// Adding people. Same shape, governed by "Allow member invites".
function canAddGroupMembers(group, meLc) {
    if (isGroupOwner(group, meLc))
        return true;
    if (group.adminOnly === true)
        return false;
    return group.membersCanInvite !== false;
}
function isBannedFromGroup(group, meLc) {
    return Array.isArray(group.bannedMembers) && group.bannedMembers.some((b) => b.username === meLc);
}
// Slow mode: when each member last sent in each group ("groupId:user" → ms).
// In memory on purpose — a restart forgiving one wait is harmless.
const slowModeLastSend = new Map();
const SLOW_MODE_CHOICES = [0, 10, 30, 60, 300, 900, 3600];
function notifyGroupUpdated(group) {
    for (const p of group.participants || []) {
        io.to((p || '').toLowerCase()).emit('group_updated', groupDetail(group));
    }
}
// Full group detail — the info page's source of truth (name/photo/description/
// owner/members/settings). Members only.
app.get('/groups/:id', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const group = chats.find((c) => c.id === req.params.id && c.isGroup);
    if (!group)
        return res.status(404).json({ error: 'Group not found' });
    const participantsLc = (group.participants || []).map((p) => (p || '').toLowerCase());
    if (!participantsLc.includes(me))
        return res.status(403).json({ error: 'Forbidden' });
    return res.json(groupDetail(group));
});
// Telegram-style stats for the channel/group info panel: post + media + link
// counts (counted from plaintext messages — meaningful for channels & public
// groups; E2E groups would only get an accurate post count). Members only.
app.get('/groups/:id/stats', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const group = chats.find((c) => c.id === req.params.id && c.isGroup);
    if (!group)
        return res.status(404).json({ error: 'Group not found' });
    const participantsLc = (group.participants || []).map((p) => (p || '').toLowerCase());
    if (!participantsLc.includes(me))
        return res.status(403).json({ error: 'Forbidden' });
    let posts = 0, photos = 0, videos = 0, files = 0, links = 0, polls = 0;
    for (const m of messages) {
        if (m.chatId !== group.id)
            continue;
        if (Array.isArray(m.deletedFor) && m.deletedFor.includes(me))
            continue;
        const t = String(m.text || '');
        posts++;
        if (m.poll || t.startsWith('[POLL]'))
            polls++;
        else if (t.startsWith('[IMAGE]'))
            photos++;
        else if (t.startsWith('[VIDEO]'))
            videos++;
        else if (t.startsWith('[FILE]'))
            files++;
        // A real shared link — skip media markers (their URLs are same-origin paths).
        else if (/https?:\/\/[^\s]/i.test(t))
            links++;
    }
    return res.json({
        posts, photos, videos, files, links, polls,
        subscribers: (group.participants || []).length,
        createdAt: group.createdAt || null,
    });
});
// Update name / description / photo. Subject to canEditGroup.
app.post('/groups/update', requireDeviceProof, (req, res) => {
    const me = req.auth.username.toLowerCase();
    const { groupId, name, description, avatar, eventBanner } = req.body || {};
    if (!groupId || typeof groupId !== 'string') {
        return res.status(400).json({ error: 'groupId is required' });
    }
    const group = chats.find((c) => c.id === groupId && c.isGroup);
    if (!group)
        return res.status(404).json({ error: 'Group not found' });
    const participantsLc = (group.participants || []).map((p) => (p || '').toLowerCase());
    if (!participantsLc.includes(me))
        return res.status(403).json({ error: 'Forbidden' });
    if (!canEditGroupInfo(group, me)) {
        return res.status(403).json({ error: 'Only the owner can edit this group' });
    }
    const oldName = group.name;
    if (typeof name === 'string' && name.trim())
        group.name = name.trim().slice(0, 100);
    if (typeof description === 'string')
        group.description = description.slice(0, 500);
    if (typeof avatar === 'string')
        group.avatar = avatar || null;
    if (typeof eventBanner === 'string')
        group.eventBanner = eventBanner || null;
    saveChats();
    // Channel rename → post a service message into the feed so members see a
    // "Channel name was changed to X" pill inline (Telegram style).
    if (group.isChannel && typeof name === 'string' && name.trim() && group.name !== oldName) {
        pushServiceMessage(group, `rename|${group.name}`);
    }
    notifyGroupUpdated(group);
    return res.json(groupDetail(group));
});
// Push a channel service/event message ("[SVC]<type>|<data>") into the feed
// and fan it out. Clients render [SVC] markers as centered service pills.
function pushServiceMessage(group, payload) {
    const svc = {
        id: newId(),
        sender: 'system',
        chatId: group.id,
        text: `[SVC]${payload}`,
        timestamp: new Date().toISOString(),
        isService: true,
        readBy: [],
    };
    messages.push(svc);
    saveMessages();
    for (const p of group.participants || [])
        io.to((p || '').toLowerCase()).emit('new_message', svc);
}
// Add registered users to the group. Subject to canEditGroup.
app.post('/groups/members/add', requireDeviceProof, (req, res) => {
    const me = req.auth.username.toLowerCase();
    const { groupId, members } = req.body || {};
    if (!groupId || typeof groupId !== 'string' || !Array.isArray(members)) {
        return res.status(400).json({ error: 'groupId and members[] required' });
    }
    const group = chats.find((c) => c.id === groupId && c.isGroup);
    if (!group)
        return res.status(404).json({ error: 'Group not found' });
    const set = new Set((group.participants || []).map((p) => (p || '').toLowerCase()));
    if (!set.has(me))
        return res.status(403).json({ error: 'Forbidden' });
    if (!canAddGroupMembers(group, me)) {
        return res.status(403).json({ error: 'Only the owner can add members' });
    }
    const ownerAdding = isGroupOwner(group, me);
    const added = [];
    for (const m of members) {
        if (typeof m === 'string' && m.trim()) {
            const lc = m.trim().toLowerCase();
            // A banned person can only come back if the owner adds them — which
            // also lifts the ban. Anyone else adding them is skipped.
            if (isBannedFromGroup(group, lc)) {
                if (!ownerAdding)
                    continue;
                group.bannedMembers = group.bannedMembers.filter((b) => b.username !== lc);
            }
            if (users.has(lc) && !set.has(lc)) {
                set.add(lc);
                added.push(lc);
            }
        }
    }
    group.participants = Array.from(set);
    saveChats();
    // New members get a group_created so the thread appears in their inbox.
    for (const p of added) {
        io.to(p).emit('group_created', {
            id: group.id, name: group.name, avatar: group.avatar, participants: group.participants,
        });
    }
    notifyGroupUpdated(group);
    return res.json(groupDetail(group));
});
// Remove a member. Creator only.
app.post('/groups/members/remove', requireDeviceProof, (req, res) => {
    const me = req.auth.username.toLowerCase();
    const { groupId, member, ban } = req.body || {};
    if (!groupId || typeof groupId !== 'string' || typeof member !== 'string') {
        return res.status(400).json({ error: 'groupId and member required' });
    }
    const group = chats.find((c) => c.id === groupId && c.isGroup);
    if (!group)
        return res.status(404).json({ error: 'Group not found' });
    const target = member.toLowerCase();
    if (target === me)
        return res.status(400).json({ error: 'Use leave instead' });
    const denied = moderationError(group, me, target, ban === true ? 'ban' : 'remove');
    if (denied)
        return res.status(403).json({ error: denied });
    noteModeration(group, me);
    group.participants = (group.participants || []).filter((p) => (p || '').toLowerCase() !== target);
    forgetMemberRole(group, target);
    if (Array.isArray(group.mutedBy)) {
        group.mutedBy = group.mutedBy.filter((u) => u !== target);
    }
    // "Remove and ban": they can't rejoin by link or request until unbanned.
    if (ban === true && !isBannedFromGroup(group, target)) {
        if (!Array.isArray(group.bannedMembers))
            group.bannedMembers = [];
        group.bannedMembers.push({ username: target, bannedAt: new Date().toISOString() });
        if (Array.isArray(group.joinRequests)) {
            group.joinRequests = group.joinRequests.filter((r) => r.username !== target);
            emitJoinRequests(group);
        }
    }
    saveChats();
    // Removed member: drop the thread from their inbox.
    io.to(target).emit('chat_deleted', { chatId: group.id, deletedBy: req.auth.username });
    notifyGroupUpdated(group);
    return res.json(groupDetail(group));
});
// Give a member a role (Participant / Senior / Moderator / Admin).
app.post('/groups/members/role', requireDeviceProof, (req, res) => {
    const me = req.auth.username.toLowerCase();
    const { groupId, member, role } = req.body || {};
    if (typeof groupId !== 'string' || typeof member !== 'string' || typeof role !== 'string') {
        return res.status(400).json({ error: 'groupId, member and role required' });
    }
    const group = chats.find((c) => c.id === groupId && c.isGroup);
    if (!group)
        return res.status(404).json({ error: 'Group not found' });
    const target = member.toLowerCase();
    if (!(group.participants || []).some((p) => (p || '').toLowerCase() === target)) {
        return res.status(404).json({ error: 'Not a member' });
    }
    const denied = roleChangeError(group, me, target, role);
    if (denied)
        return res.status(403).json({ error: denied });
    if (!group.roles || typeof group.roles !== 'object')
        group.roles = {};
    if (role === 'participant')
        delete group.roles[target];
    else
        group.roles[target] = role;
    saveChats();
    notifyGroupUpdated(group);
    return res.json(groupDetail(group));
});
// Mute (silence) or unmute a member: a silenced member can't send in the group.
app.post('/groups/members/silence', requireDeviceProof, (req, res) => {
    const me = req.auth.username.toLowerCase();
    const { groupId, member, silenced } = req.body || {};
    if (typeof groupId !== 'string' || typeof member !== 'string') {
        return res.status(400).json({ error: 'groupId and member required' });
    }
    const group = chats.find((c) => c.id === groupId && c.isGroup);
    if (!group)
        return res.status(404).json({ error: 'Group not found' });
    const target = member.toLowerCase();
    if (!(group.participants || []).some((p) => (p || '').toLowerCase() === target)) {
        return res.status(404).json({ error: 'Not a member' });
    }
    const denied = moderationError(group, me, target, 'mute');
    if (denied)
        return res.status(403).json({ error: denied });
    noteModeration(group, me);
    if (!Array.isArray(group.silenced))
        group.silenced = [];
    group.silenced = group.silenced.filter((u) => u !== target);
    if (silenced !== false)
        group.silenced.push(target);
    saveChats();
    notifyGroupUpdated(group);
    return res.json(groupDetail(group));
});
// Group settings: adminOnly (who can edit) + requireApproval + bannedKeywords
// + allowJoinLink + notifyRequests + the Permissions page (membersCanInvite,
// membersCanEditInfo, sendPermission, slowModeSeconds, onlyOwnerPins).
// Creator only.
app.post('/groups/settings', requireDeviceProof, (req, res) => {
    const me = req.auth.username.toLowerCase();
    const { groupId, adminOnly, requireApproval, bannedKeywords, allowJoinLink, notifyRequests, membersCanInvite, membersCanEditInfo, sendPermission, slowModeSeconds, onlyOwnerPins, } = req.body || {};
    if (!groupId || typeof groupId !== 'string') {
        return res.status(400).json({ error: 'groupId is required' });
    }
    const group = chats.find((c) => c.id === groupId && c.isGroup);
    if (!group)
        return res.status(404).json({ error: 'Group not found' });
    if ((group.creator || '').toLowerCase() !== me) {
        // Admins and moderators look after the banned keywords too; every other
        // setting stays the owner's.
        const keywordsOnly = Object.keys(req.body || {}).every((k) => k === 'groupId' || k === 'bannedKeywords');
        if (!(keywordsOnly && groupRank(group, me) >= ROLE_RANK.moderator)) {
            return res.status(403).json({ error: 'Only the owner can change settings' });
        }
    }
    if (typeof adminOnly === 'boolean')
        group.adminOnly = adminOnly;
    if (typeof requireApproval === 'boolean')
        group.requireApproval = requireApproval;
    if (typeof allowJoinLink === 'boolean')
        group.allowJoinLink = allowJoinLink;
    if (typeof notifyRequests === 'boolean')
        group.notifyRequests = notifyRequests;
    if (typeof membersCanInvite === 'boolean')
        group.membersCanInvite = membersCanInvite;
    if (typeof membersCanEditInfo === 'boolean')
        group.membersCanEditInfo = membersCanEditInfo;
    if (sendPermission === 'all' || sendPermission === 'owner')
        group.sendPermission = sendPermission;
    if (typeof slowModeSeconds === 'number' && SLOW_MODE_CHOICES.includes(slowModeSeconds)) {
        group.slowModeSeconds = slowModeSeconds;
    }
    if (typeof onlyOwnerPins === 'boolean')
        group.onlyOwnerPins = onlyOwnerPins;
    if (Array.isArray(bannedKeywords)) {
        group.bannedKeywords = bannedKeywords
            .filter((w) => typeof w === 'string' && w.trim())
            .map((w) => w.trim().toLowerCase().slice(0, 40))
            .slice(0, 50);
    }
    saveChats();
    notifyGroupUpdated(group);
    return res.json(groupDetail(group));
});
// Channel posting settings (owner-only) over REST — mirrors the `channel_settings`
// socket event so native clients (Android) can toggle them from the channel info
// page. Fans the change out to every subscriber via `channel_settings_updated`.
app.post('/groups/channel-settings', requireDeviceProof, (req, res) => {
    const me = req.auth.username.toLowerCase();
    const { groupId, reactionsOn, commentsOn, commentsMedia, signMessages, silentPosts } = req.body || {};
    if (!groupId || typeof groupId !== 'string') {
        return res.status(400).json({ error: 'groupId is required' });
    }
    const group = chats.find((c) => c.id === groupId && c.isGroup && c.isChannel);
    if (!group)
        return res.status(404).json({ error: 'Channel not found' });
    if ((group.creator || '').toLowerCase() !== me) {
        return res.status(403).json({ error: 'Only the owner can change channel settings' });
    }
    if (typeof reactionsOn === 'boolean')
        group.reactionsOn = reactionsOn;
    if (typeof commentsOn === 'boolean')
        group.commentsOn = commentsOn;
    if (typeof commentsMedia === 'boolean')
        group.commentsMedia = commentsMedia;
    if (typeof signMessages === 'boolean')
        group.signMessages = signMessages;
    if (typeof silentPosts === 'boolean')
        group.silentPosts = silentPosts;
    saveChats();
    const payload = { chatId: group.id, ...channelSettings(group) };
    for (const p of group.participants)
        io.to((p || '').toLowerCase()).emit('channel_settings_updated', payload);
    return res.json(groupDetail(group));
});
// ─── Events ────────────────────────────────────────────────────────────────
// An event is a shared object living on the group, NOT inside a message. That
// matters: ordinary group messages are E2E encrypted and unreadable here, so an
// event stored as message content could never drive a server-side reminder or
// an RSVP tally. Keeping it on the group is the same trade polls already make,
// and it is why the fields below are readable by this server.
//
// The original shape was {id, title, at, createdBy}; every field added since is
// optional, so events written by older clients keep working untouched.
const EVENT_APPEARANCES = ['night', 'celebration', 'minimal', 'gradient'];
const RSVP_STATES = ['going', 'maybe', 'cant'];
// Offsets a reminder may use, in minutes before the start. A closed set: an
// arbitrary client-supplied number is a scheduling primitive pointed at every
// member's push tokens.
const REMINDER_OFFSETS = [10080, 1440, 720, 180, 60, 30, 15, 5];
function eventStatus(ev, nowMs) {
    if (ev.cancelled === true)
        return 'cancelled';
    const start = Number(ev.at) || 0;
    const end = Number(ev.endAt) || 0;
    if (end > 0 && nowMs >= end)
        return 'ended';
    // With no end time an event is treated as over an hour after it starts,
    // rather than lingering as "happening now" for ever.
    if (end <= 0 && nowMs >= start + 60 * 60 * 1000)
        return 'ended';
    if (nowMs >= start)
        return 'live';
    if (start - nowMs <= 60 * 60 * 1000)
        return 'soon';
    return 'upcoming';
}
/** Everything a client is allowed to see about an event. */
function eventPublic(ev) {
    const now = Date.now();
    return {
        id: ev.id,
        title: ev.title || '',
        at: String(ev.at || ''),
        endAt: ev.endAt ? String(ev.endAt) : null,
        description: ev.description || '',
        locationName: ev.locationName || '',
        locationAddress: ev.locationAddress || '',
        lat: typeof ev.lat === 'number' ? ev.lat : null,
        lon: typeof ev.lon === 'number' ? ev.lon : null,
        appearance: ev.appearance || 'gradient',
        createdBy: ev.createdBy || '',
        cancelled: ev.cancelled === true,
        status: eventStatus(ev, now),
        reminders: Array.isArray(ev.reminders) ? ev.reminders : [],
        // The host's alarm for everyone participating: minutes before the start.
        alarm: typeof ev.alarm === 'number' ? ev.alarm : null,
        rsvp: ev.rsvp && typeof ev.rsvp === 'object' ? ev.rsvp : {},
        // Custom questions with the creator's own answer buttons, and who picked
        // what — visible to the group, like RSVPs.
        questions: Array.isArray(ev.questions) ? ev.questions : [],
        answers: ev.answers && typeof ev.answers === 'object' ? ev.answers : {},
        createdAt: ev.createdAt || null,
        updatedAt: ev.updatedAt || null,
    };
}
/** Only the creator or someone who can edit the group may change an event. */
function canManageEvent(group, ev, meLc) {
    if ((ev.createdBy || '').toLowerCase() === meLc)
        return true;
    if ((group.creator || '').toLowerCase() === meLc)
        return true;
    return group.adminOnly !== true; // open groups: any member, same as canEditGroup
}
/**
 * Clamp and validate the client's event fields. Returns null if unusable.
 * [prevQuestions] lets an edit from a client that doesn't know about button
 * meanings keep the ones already set.
 */
function sanitizeEventInput(body, prevQuestions = []) {
    const title = typeof body.title === 'string' ? body.title.trim().slice(0, 100) : '';
    const at = typeof body.at === 'string' ? body.at.trim().slice(0, 32) : '';
    if (!title || !at)
        return null;
    const startMs = Number(at);
    if (!Number.isFinite(startMs) || startMs <= 0)
        return null;
    let endAt = typeof body.endAt === 'string' ? body.endAt.trim().slice(0, 32) : '';
    const endMs = Number(endAt);
    // An end before the start is nonsense; drop it rather than store a broken pair.
    if (!endAt || !Number.isFinite(endMs) || endMs <= startMs)
        endAt = '';
    const reminders = (Array.isArray(body.reminders) ? body.reminders : [])
        .map((r) => Number(r))
        .filter((r) => REMINDER_OFFSETS.includes(r))
        .filter((r, i, a) => a.indexOf(r) === i)
        .slice(0, 5)
        .sort((a, b) => b - a);
    // null / "" mean "no pin" — Number(null) is 0, which would silently put the
    // event at 0,0 in the Gulf of Guinea.
    const coord = (v) => (v === null || v === undefined || v === '' ? NaN : Number(v));
    const lat = coord(body.lat);
    const lon = coord(body.lon);
    const hasCoords = Number.isFinite(lat) && Number.isFinite(lon) &&
        lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180;
    return {
        title,
        at,
        endAt: endAt || null,
        description: typeof body.description === 'string' ? body.description.trim().slice(0, 1000) : '',
        locationName: typeof body.locationName === 'string' ? body.locationName.trim().slice(0, 120) : '',
        locationAddress: typeof body.locationAddress === 'string' ? body.locationAddress.trim().slice(0, 200) : '',
        lat: hasCoords ? lat : null,
        lon: hasCoords ? lon : null,
        appearance: EVENT_APPEARANCES.includes(body.appearance) ? body.appearance : 'gradient',
        reminders,
        questions: (0, events_core_1.sanitizeQuestions)(body.questions, undefined, prevQuestions),
        alarm: (0, events_core_1.cleanOffset)(body.alarm),
    };
}
/** Fan an event change out over the socket AND refresh group detail. */
function notifyEvent(group, ev, kind) {
    const payload = { chatId: group.id, kind, event: eventPublic(ev) };
    for (const p of group.participants || []) {
        io.to((p || '').toLowerCase()).emit('event_updated', payload);
    }
    notifyGroupUpdated(group);
}
// Create an event. Any member may create one unless the group is admin-only.
app.post('/groups/events/add', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const { groupId } = req.body || {};
    if (!groupId || typeof groupId !== 'string') {
        return res.status(400).json({ error: 'groupId required' });
    }
    const group = chats.find((c) => c.id === groupId && c.isGroup);
    if (!group)
        return res.status(404).json({ error: 'Group not found' });
    const participantsLc = (group.participants || []).map((p) => (p || '').toLowerCase());
    if (!participantsLc.includes(me))
        return res.status(403).json({ error: 'Forbidden' });
    if (!canEditGroup(group, me)) {
        return res.status(403).json({ error: 'Only admins can create events in this group' });
    }
    const clean = sanitizeEventInput(req.body || {});
    if (!clean)
        return res.status(400).json({ error: 'title and a valid start time are required' });
    if (!Array.isArray(group.events))
        group.events = [];
    if (group.events.length >= 50)
        return res.status(400).json({ error: 'Too many events' });
    const nowIso = new Date().toISOString();
    const ev = {
        id: newId(),
        ...clean,
        createdBy: me,
        cancelled: false,
        rsvp: {},
        answers: {},
        sentReminders: [],
        createdAt: nowIso,
        updatedAt: nowIso,
    };
    group.events.push(ev);
    saveChats();
    // The event also lands in the conversation as its own object, so it is part
    // of the history rather than only a banner. [EVENT] is a marker the clients
    // render as a card; the id is what they resolve against group.events, so the
    // card never carries a stale copy of the event.
    const evMsg = {
        id: newId(),
        sender: me,
        chatId: group.id,
        text: '[EVENT]' + ev.id + '|' + ev.title,
        timestamp: nowIso,
        readBy: [],
        eventRef: ev.id,
    };
    messages.push(evMsg);
    saveMessages();
    if (Array.isArray(group.deletedFor) && group.deletedFor.length > 0) {
        group.deletedFor = [];
        saveChats();
    }
    for (const p of group.participants || []) {
        const plc = (p || '').toLowerCase();
        // io.to(...) directly: emitToUser is scoped to the socket connection
        // handler and is not in scope in a REST route.
        io.to(plc).emit('new_message', evMsg);
        if (plc !== me && !isChatMutedBy(group.id, plc)) {
            pushToUser(plc, {
                type: 'event',
                sender: group.name || me,
                text: '📅 ' + ev.title,
                extra: { chatId: group.id, eventId: ev.id, kind: 'created' },
            });
        }
    }
    notifyEvent(group, ev, 'created');
    return res.json(groupDetail(group));
});
// Edit an event. Participants are told only when something they'd care about
// moved — a description tweak should not notify fifteen people.
app.post('/groups/events/update', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const { groupId, eventId } = req.body || {};
    if (!groupId || typeof groupId !== 'string' || typeof eventId !== 'string') {
        return res.status(400).json({ error: 'groupId and eventId required' });
    }
    const group = chats.find((c) => c.id === groupId && c.isGroup);
    if (!group)
        return res.status(404).json({ error: 'Group not found' });
    const participantsLc = (group.participants || []).map((p) => (p || '').toLowerCase());
    if (!participantsLc.includes(me))
        return res.status(403).json({ error: 'Forbidden' });
    const ev = (group.events || []).find((e) => e.id === eventId);
    if (!ev)
        return res.status(404).json({ error: 'Event not found' });
    if (!canManageEvent(group, ev, me)) {
        return res.status(403).json({ error: 'Only the event creator or an admin can edit it' });
    }
    if (ev.cancelled === true)
        return res.status(400).json({ error: 'Event is cancelled' });
    const clean = sanitizeEventInput({ ...eventPublic(ev), ...req.body }, Array.isArray(ev.questions) ? ev.questions : []);
    if (!clean)
        return res.status(400).json({ error: 'title and a valid start time are required' });
    const alarmBefore = typeof ev.alarm === 'number' ? ev.alarm : null;
    const timeMoved = String(ev.at) !== String(clean.at);
    const placeMoved = (ev.locationName || '') !== clean.locationName;
    Object.assign(ev, clean);
    // An edited question list keeps answers that still point somewhere.
    ev.answers = (0, events_core_1.pruneAnswers)(ev.answers, ev.questions || []);
    ev.updatedAt = new Date().toISOString();
    // A moved event has to be able to fire its reminders again.
    if (timeMoved)
        ev.sentReminders = [];
    saveChats();
    if (timeMoved || placeMoved) {
        for (const p of group.participants || []) {
            const plc = (p || '').toLowerCase();
            if (plc === me || isChatMutedBy(group.id, plc))
                continue;
            pushToUser(plc, {
                type: 'event',
                sender: group.name || me,
                text: ev.title + ' was updated',
                extra: { chatId: group.id, eventId: ev.id, kind: 'updated' },
            });
        }
    }
    notifyEvent(group, ev, 'updated');
    // Phones holding an alarm on this event must re-arm: for the new time, or
    // for the host's alarm being added, moved or removed.
    const alarmChanged = alarmBefore !== clean.alarm;
    if (timeMoved || alarmChanged)
        syncEventAlarms(ev, alarmBefore !== null || clean.alarm !== null);
    return res.json(groupDetail(group));
});
// Cancel an event. It STAYS in the group — cancelling is information, and
// deleting it would erase the fact that it was ever planned.
app.post('/groups/events/cancel', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const { groupId, eventId } = req.body || {};
    if (!groupId || typeof groupId !== 'string' || typeof eventId !== 'string') {
        return res.status(400).json({ error: 'groupId and eventId required' });
    }
    const group = chats.find((c) => c.id === groupId && c.isGroup);
    if (!group)
        return res.status(404).json({ error: 'Group not found' });
    const participantsLc = (group.participants || []).map((p) => (p || '').toLowerCase());
    if (!participantsLc.includes(me))
        return res.status(403).json({ error: 'Forbidden' });
    const ev = (group.events || []).find((e) => e.id === eventId);
    if (!ev)
        return res.status(404).json({ error: 'Event not found' });
    if (!canManageEvent(group, ev, me)) {
        return res.status(403).json({ error: 'Only the event creator or an admin can cancel it' });
    }
    if (ev.cancelled !== true) {
        ev.cancelled = true;
        ev.updatedAt = new Date().toISOString();
        ev.sentReminders = []; // nothing further should fire
        saveChats();
        for (const p of group.participants || []) {
            const plc = (p || '').toLowerCase();
            if (plc === me || isChatMutedBy(group.id, plc))
                continue;
            pushToUser(plc, {
                type: 'event',
                sender: group.name || me,
                text: ev.title + ' was cancelled',
                extra: { chatId: group.id, eventId: ev.id, kind: 'cancelled' },
            });
        }
        notifyEvent(group, ev, 'cancelled');
        syncEventAlarms(ev, typeof ev.alarm === 'number');
    }
    return res.json(groupDetail(group));
});
// RSVP. Any member may set their own, and only their own — the username comes
// from the session, never from the body.
app.post('/groups/events/rsvp', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const { groupId, eventId, status } = req.body || {};
    if (!groupId || typeof groupId !== 'string' || typeof eventId !== 'string') {
        return res.status(400).json({ error: 'groupId and eventId required' });
    }
    const group = chats.find((c) => c.id === groupId && c.isGroup);
    if (!group)
        return res.status(404).json({ error: 'Group not found' });
    const participantsLc = (group.participants || []).map((p) => (p || '').toLowerCase());
    if (!participantsLc.includes(me))
        return res.status(403).json({ error: 'Forbidden' });
    const ev = (group.events || []).find((e) => e.id === eventId);
    if (!ev)
        return res.status(404).json({ error: 'Event not found' });
    if (ev.cancelled === true)
        return res.status(400).json({ error: 'Event is cancelled' });
    if (!ev.rsvp || typeof ev.rsvp !== 'object')
        ev.rsvp = {};
    const rsvpBefore = ev.rsvp[me] || null;
    if (status === null || status === '' || status === 'none')
        delete ev.rsvp[me];
    else if (RSVP_STATES.includes(status))
        ev.rsvp[me] = status;
    else
        return res.status(400).json({ error: 'Invalid RSVP status' });
    const rsvpAfter = ev.rsvp[me] || null;
    // Questions whose buttons mean "participating" etc. answer to match, so the
    // question and the RSVP never disagree.
    if (Array.isArray(ev.questions) && ev.questions.length) {
        ev.answers = (0, events_core_1.answersForStatus)(ev.answers, ev.questions, me, rsvpAfter);
    }
    ev.updatedAt = new Date().toISOString();
    saveChats();
    // RSVP changes sync live but deliberately send NO push: fifteen people each
    // tapping "going" must not be fifteen notifications.
    notifyEvent(group, ev, 'rsvp');
    if (rsvpBefore !== rsvpAfter)
        onParticipationChanged(ev, me, rsvpAfter);
    return res.json(groupDetail(group));
});
// Remove an event. The event's creator or the group owner may remove it.
app.post('/groups/events/remove', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const { groupId, eventId } = req.body || {};
    if (!groupId || typeof groupId !== 'string' || typeof eventId !== 'string') {
        return res.status(400).json({ error: 'groupId and eventId required' });
    }
    const group = chats.find((c) => c.id === groupId && c.isGroup);
    if (!group)
        return res.status(404).json({ error: 'Group not found' });
    const participantsLc = (group.participants || []).map((p) => (p || '').toLowerCase());
    if (!participantsLc.includes(me))
        return res.status(403).json({ error: 'Forbidden' });
    const ev = (group.events || []).find((e) => e.id === eventId);
    if (ev) {
        if ((ev.createdBy || '') !== me && (group.creator || '').toLowerCase() !== me) {
            return res.status(403).json({ error: 'Only the event creator or owner can remove it' });
        }
        group.events = group.events.filter((e) => e.id !== eventId);
        saveChats();
        notifyGroupUpdated(group);
        syncEventAlarms(ev, typeof ev.alarm === 'number');
    }
    return res.json(groupDetail(group));
});
// Answer one of an event's custom questions (or clear the answer with []).
// Like RSVPs: live over the socket, no push — a dozen people tapping
// "Snacks" must not be a dozen notifications.
app.post('/groups/events/answer', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const { groupId, eventId, questionId, optionIds } = req.body || {};
    if (!groupId || typeof groupId !== 'string' || typeof eventId !== 'string') {
        return res.status(400).json({ error: 'groupId and eventId required' });
    }
    const group = chats.find((c) => c.id === groupId && c.isGroup);
    if (!group)
        return res.status(404).json({ error: 'Group not found' });
    const participantsLc = (group.participants || []).map((p) => (p || '').toLowerCase());
    if (!participantsLc.includes(me))
        return res.status(403).json({ error: 'Forbidden' });
    const ev = (group.events || []).find((e) => e.id === eventId);
    if (!ev)
        return res.status(404).json({ error: 'Event not found' });
    if (ev.cancelled === true)
        return res.status(400).json({ error: 'Event is cancelled' });
    const questions = Array.isArray(ev.questions) ? ev.questions : [];
    const r = (0, events_core_1.applyAnswer)(ev.answers, questions, me, questionId, optionIds);
    if (!r.ok)
        return res.status(400).json({ error: r.error });
    ev.answers = r.answers;
    // A button that means "participating" (or maybe / not) is the RSVP.
    const q = questions.find((x) => x.id === questionId);
    const said = q ? (0, events_core_1.statusFromAnswer)(q, (r.answers[me] || {})[q.id] || []) : undefined;
    const rsvpBefore = ev.rsvp && typeof ev.rsvp === 'object' ? ev.rsvp[me] || null : null;
    if (said !== undefined) {
        if (!ev.rsvp || typeof ev.rsvp !== 'object')
            ev.rsvp = {};
        if (said === null)
            delete ev.rsvp[me];
        else
            ev.rsvp[me] = said;
    }
    const rsvpAfter = ev.rsvp && typeof ev.rsvp === 'object' ? ev.rsvp[me] || null : null;
    ev.updatedAt = new Date().toISOString();
    saveChats();
    notifyEvent(group, ev, 'answer');
    if (rsvpBefore !== rsvpAfter)
        onParticipationChanged(ev, me, rsvpAfter);
    return res.json(groupDetail(group));
});
/**
 * My alarms, with what a phone needs to schedule them offline: one entry per
 * time that rings — the host's alarm when I follow it ("shared"), and my own
 * times ("custom").
 */
function alarmsFor(userLc) {
    const out = [];
    const mine = alarmStore ? alarmStore.of(userLc) : {};
    const now = Date.now();
    for (const group of chats) {
        if (!group || !group.isGroup || !Array.isArray(group.events) || !group.events.length)
            continue;
        const members = (group.participants || []).map((x) => (x || '').toLowerCase());
        if (!members.includes(userLc))
            continue;
        for (const ev of group.events) {
            const entry = mine[ev.id] || null;
            const host = typeof ev.alarm === 'number' ? ev.alarm : null;
            if (!entry && host === null)
                continue;
            const start = Number(ev.at) || 0;
            const end = Number(ev.endAt) || start + 60 * 60 * 1000;
            if (!start || now - end > 24 * 60 * 60 * 1000)
                continue;
            const participating = !!(ev.rsvp && ev.rsvp[userLc] === 'going');
            for (const slot of (0, events_core_1.effectiveAlarms)(entry, host, participating)) {
                out.push({
                    chatId: group.id,
                    eventId: ev.id,
                    offset: slot.offset,
                    kind: slot.kind,
                    at: String(ev.at || ''),
                    endAt: ev.endAt ? String(ev.endAt) : null,
                    title: ev.title || '',
                    groupName: group.name || '',
                    appearance: ev.appearance || 'gradient',
                    locationName: ev.locationName || '',
                    cancelled: ev.cancelled === true,
                });
            }
        }
    }
    return out;
}
/** My choices per event (on/off, the host's alarm, my own times) — what the Alarms page shows. */
function plansFor(userLc) {
    if (!alarmStore)
        return [];
    return Object.entries(alarmStore.of(userLc)).map(([eventId, e]) => ({ chatId: e.chatId, eventId, ...(0, events_core_1.planOf)(e) }));
}
function alarmPayload(userLc) {
    return { alarms: alarmsFor(userLc), plans: plansFor(userLc) };
}
/** Tell every device of one person to re-arm their alarms. */
function syncUserAlarms(userLc, eventId) {
    io.to(userLc).emit('event_alarms', alarmPayload(userLc));
    // A phone with the app closed hears about it through a silent push. No
    // text on purpose: older app versions ignore a push without one.
    pushToUser(userLc, { type: 'event', sender: '', extra: eventId ? { kind: 'alarm_sync', eventId } : { kind: 'alarm_sync' } });
}
/**
 * Re-arm everyone whose alarms depend on this event: people with their own
 * plan for it, and — when the host's alarm is (or just was) involved —
 * everyone participating.
 */
function syncEventAlarms(ev, withParticipants) {
    const users = new Set(alarmStore ? alarmStore.holders(ev.id) : []);
    if (withParticipants) {
        for (const [u, st] of Object.entries(ev.rsvp || {}))
            if (st === 'going')
                users.add(u.toLowerCase());
    }
    for (const u of users)
        syncUserAlarms(u, ev.id);
}
/**
 * Someone's RSVP changed. Becoming a participant switches the host's alarm on
 * for them (their app says so and offers to change it); any change resets an
 * earlier choice about the host's alarm.
 */
function onParticipationChanged(ev, userLc, status) {
    if (alarmStore)
        alarmStore.onRsvpChanged(userLc, ev.id, status === 'going');
    if (typeof ev.alarm === 'number' || (alarmStore && alarmStore.entry(userLc, ev.id)))
        syncUserAlarms(userLc, ev.id);
}
app.get('/events/alarms', (req, res) => {
    return res.json(alarmPayload(req.auth.username.toLowerCase()));
});
/**
 * Set my alarms for one event. Two shapes:
 *   { plan: { off, shared, custom } } — the Alarms page (on/off, the host's
 *     alarm, my own times);
 *   { offset }                        — older clients: one alarm, or null for none.
 */
app.post('/events/alarm', (req, res) => {
    if (!alarmStore)
        return res.status(503).json({ error: 'Alarms unavailable' });
    const me = req.auth.username.toLowerCase();
    const { groupId, eventId } = req.body || {};
    if (!groupId || typeof groupId !== 'string' || typeof eventId !== 'string') {
        return res.status(400).json({ error: 'groupId and eventId required' });
    }
    const rawPlan = req.body && req.body.plan && typeof req.body.plan === 'object' ? req.body.plan : null;
    const offset = rawPlan || req.body?.offset === null || req.body?.offset === undefined ? null : Number(req.body.offset);
    if (!rawPlan && offset !== null && !events_core_1.ALARM_OFFSETS.includes(offset))
        return res.status(400).json({ error: 'Invalid alarm time' });
    const group = chats.find((c) => c.id === groupId && c.isGroup);
    if (!group)
        return res.status(404).json({ error: 'Group not found' });
    const participantsLc = (group.participants || []).map((p) => (p || '').toLowerCase());
    if (!participantsLc.includes(me))
        return res.status(403).json({ error: 'Forbidden' });
    const ev = (group.events || []).find((e) => e.id === eventId);
    if (!ev)
        return res.status(404).json({ error: 'Event not found' });
    if (rawPlan) {
        const plan = (0, events_core_1.cleanPlan)(rawPlan);
        if (!plan.off && ev.cancelled === true)
            return res.status(400).json({ error: 'Event is cancelled' });
        alarmStore.setPlan(me, eventId, groupId, plan);
    }
    else {
        if (offset !== null && ev.cancelled === true)
            return res.status(400).json({ error: 'Event is cancelled' });
        alarmStore.setSingle(me, eventId, groupId, offset);
    }
    // My other devices re-arm too (live ones over the socket, closed phones by push).
    syncUserAlarms(me, eventId);
    return res.json(alarmPayload(me));
});
// Browsers can't ring on their own while closed, so the server delivers a
// browser's alarm as a push at the alarm time. Phones ring locally (exact
// AlarmManager alarm) and are not pushed — they'd ring twice.
const ALARM_SWEEP_MS = 20 * 1000;
function sweepPersonalAlarms() {
    if (!alarmStore)
        return;
    const now = Date.now();
    const DAY_MS = 24 * 60 * 60 * 1000;
    // Forget plans for events that are gone, left, or long over.
    for (const { userLc, eventId, entry } of alarmStore.entries()) {
        const group = chats.find((c) => c.id === entry.chatId && c.isGroup);
        const ev = group && (group.events || []).find((e) => e.id === eventId);
        const members = group ? (group.participants || []).map((x) => (x || '').toLowerCase()) : [];
        const start = ev ? Number(ev.at) || 0 : 0;
        const end = ev ? Number(ev.endAt) || start + 60 * 60 * 1000 : 0;
        if (!ev || !members.includes(userLc) || !start || now - end > DAY_MS)
            alarmStore.remove(userLc, eventId);
    }
    for (const group of chats) {
        if (!group || !group.isGroup || !Array.isArray(group.events) || !group.events.length)
            continue;
        const members = (group.participants || []).map((x) => (x || '').toLowerCase());
        for (const ev of group.events) {
            if (ev.cancelled === true)
                continue;
            const start = Number(ev.at) || 0;
            const end = Number(ev.endAt) || start + 60 * 60 * 1000;
            if (!start || now - end > DAY_MS)
                continue;
            const host = typeof ev.alarm === 'number' ? ev.alarm : null;
            const users = new Set(alarmStore.holders(ev.id));
            if (host !== null)
                for (const [u, st] of Object.entries(ev.rsvp || {}))
                    if (st === 'going')
                        users.add(u.toLowerCase());
            for (const userLc of users) {
                if (!members.includes(userLc))
                    continue;
                const participating = !!(ev.rsvp && ev.rsvp[userLc] === 'going');
                for (const slot of (0, events_core_1.effectiveAlarms)(alarmStore.entry(userLc, ev.id), host, participating)) {
                    const fireAt = start - slot.offset * 60 * 1000;
                    const key = start + ':' + slot.offset;
                    if (now < fireAt || alarmStore.hasFired(userLc, ev.id, key))
                        continue;
                    alarmStore.markFired(userLc, ev.id, group.id, key);
                    if (now - fireAt > 10 * 60 * 1000)
                        continue; // server was down: a stale alarm helps nobody
                    if (!webPushStore || !webPushVapid)
                        continue;
                    const mins = Math.round((start - now) / 60000);
                    const when = mins >= 1 ? 'Starts in ' + humanOffset(mins) : 'Starting now';
                    void WebPush.sendToUser(webPushStore, webPushVapid, userLc, {
                        type: 'alarm',
                        title: '⏰ ' + (ev.title || 'Event'),
                        body: when + ' · ' + (group.name || 'Group'),
                        chatId: group.id,
                        eventId: ev.id,
                        offset: String(slot.offset),
                    }, { ttl: 10 * 60, urgency: 'high', topic: 'al' + String(ev.id).replace(/[^A-Za-z0-9]/g, '').slice(0, 30) }, liveTokenIdsOf(userLc)).catch(() => 0);
                }
            }
        }
    }
}
setInterval(sweepPersonalAlarms, ALARM_SWEEP_MS);
// Every event in every group I belong to — the web client's reminder
// scheduler and its event cards read from this one list instead of fetching
// each group. Ended events stay for a month so cards in history still resolve.
app.get('/events/mine', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const cutoff = Date.now() - 30 * 24 * 60 * 60 * 1000;
    const out = [];
    for (const group of chats) {
        if (!group || !group.isGroup || !Array.isArray(group.events) || !group.events.length)
            continue;
        const members = (group.participants || []).map((x) => (x || '').toLowerCase());
        if (!members.includes(me))
            continue;
        for (const ev of group.events) {
            const start = Number(ev.at) || 0;
            const end = Number(ev.endAt) || start + 60 * 60 * 1000;
            if (end < cutoff)
                continue;
            out.push({
                chatId: group.id,
                groupName: group.name || '',
                muted: Array.isArray(group.mutedBy) && group.mutedBy.includes(me),
                event: eventPublic(ev),
            });
        }
    }
    out.sort((a, b) => (Number(a.event.at) || 0) - (Number(b.event.at) || 0));
    return res.json({ events: out, now: Date.now() });
});
// ─── Web Push subscriptions ────────────────────────────────────────────────
app.get('/webpush/key', (_req, res) => {
    if (!webPushVapid)
        return res.status(503).json({ error: 'Web push unavailable' });
    return res.json({ publicKey: webPushVapid.publicKey });
});
app.post('/webpush/subscribe', (req, res) => {
    if (!webPushStore)
        return res.status(503).json({ error: 'Web push unavailable' });
    const me = req.auth.username.toLowerCase();
    const b = req.body || {};
    const endpoint = typeof b.endpoint === 'string' ? b.endpoint.slice(0, 1000) : '';
    const p256dh = typeof b.keys?.p256dh === 'string' ? b.keys.p256dh : '';
    const auth = typeof b.keys?.auth === 'string' ? b.keys.auth : '';
    if (!WebPush.isAllowedEndpoint(endpoint))
        return res.status(400).json({ error: 'Unsupported push service' });
    if (WebPush.unb64u(p256dh).length !== 65 || WebPush.unb64u(auth).length !== 16) {
        return res.status(400).json({ error: 'Invalid subscription keys' });
    }
    webPushStore.add(me, {
        endpoint,
        keys: { p256dh, auth },
        tokenId: req.auth.tokenId,
        createdAt: Date.now(),
        ua: String(req.headers['user-agent'] || '').slice(0, 120),
    });
    return res.json({ ok: true });
});
app.post('/webpush/unsubscribe', (req, res) => {
    if (!webPushStore)
        return res.json({ ok: true });
    const endpoint = typeof req.body?.endpoint === 'string' ? req.body.endpoint : '';
    if (endpoint)
        webPushStore.remove(req.auth.username.toLowerCase(), endpoint);
    return res.json({ ok: true });
});
// "Send a test notification" from the web settings. Throttled: it is an
// outbound request per browser, triggered by a button.
const webPushTestAt = new Map();
app.post('/webpush/test', async (req, res) => {
    if (!webPushStore || !webPushVapid)
        return res.status(503).json({ error: 'Web push unavailable' });
    const me = req.auth.username.toLowerCase();
    const last = webPushTestAt.get(me) || 0;
    if (Date.now() - last < 10_000)
        return res.status(429).json({ error: 'Try again in a few seconds' });
    webPushTestAt.set(me, Date.now());
    const delivered = await WebPush.sendToUser(webPushStore, webPushVapid, me, {
        type: 'test', title: 'Alline', body: 'Notifications are working.',
    }, { ttl: 300, urgency: 'high' }, liveTokenIdsOf(me));
    return res.json({ delivered });
});
// ─── Event reminders ───────────────────────────────────────────────────────
// One sweep a minute over every group's events. Each (event, offset) pair fires
// at most once — recorded in ev.sentReminders — so a restart, a clock jump or a
// slow tick cannot re-notify a group. Editing the start time clears the record,
// because a moved event genuinely should remind people again.
const EVENT_SWEEP_MS = 60 * 1000;
function sweepEventReminders() {
    const now = Date.now();
    let dirty = false;
    for (const group of chats) {
        if (!group || !group.isGroup || !Array.isArray(group.events))
            continue;
        for (const ev of group.events) {
            if (!ev || ev.cancelled === true)
                continue;
            const start = Number(ev.at) || 0;
            if (!start)
                continue;
            if (!Array.isArray(ev.sentReminders))
                ev.sentReminders = [];
            const offsets = Array.isArray(ev.reminders) ? ev.reminders : [];
            // 0 is the "it's starting" notice, always sent, never configurable.
            for (const mins of offsets.concat([0])) {
                if (ev.sentReminders.includes(mins))
                    continue;
                const fireAt = start - mins * 60 * 1000;
                if (now < fireAt)
                    continue;
                // More than one sweep late means the app was down; skip silently rather
                // than deliver "starts in 7 days" a week after it happened.
                if (now - fireAt > EVENT_SWEEP_MS * 10) {
                    ev.sentReminders.push(mins);
                    dirty = true;
                    continue;
                }
                ev.sentReminders.push(mins);
                dirty = true;
                const label = mins === 0 ? 'is starting now' : 'starts in ' + humanOffset(mins);
                for (const p of group.participants || []) {
                    const plc = (p || '').toLowerCase();
                    if (isChatMutedBy(group.id, plc))
                        continue;
                    // Someone who said they cannot go does not need the countdown.
                    if (ev.rsvp && ev.rsvp[plc] === 'cant')
                        continue;
                    pushToUser(plc, {
                        type: 'event',
                        sender: group.name || 'Event',
                        text: ev.title + ' ' + label,
                        extra: { chatId: group.id, eventId: ev.id, kind: 'reminder', offset: String(mins) },
                    });
                }
            }
        }
    }
    if (dirty)
        saveChats();
}
function humanOffset(mins) {
    if (mins % 1440 === 0) {
        const d = mins / 1440;
        return d === 1 ? '1 day' : d + ' days';
    }
    if (mins % 60 === 0) {
        const h = mins / 60;
        return h === 1 ? '1 hour' : h + ' hours';
    }
    return mins + ' minutes';
}
setInterval(sweepEventReminders, EVENT_SWEEP_MS);
// ─── Link preview (OpenGraph scrape) ───────────────────────────────────────
// Fetches a URL the user is sharing and extracts title/description/image so
// the client can render a preview card. Cached 6h. NOTE: this means the URL is
// visible to the server (chat content itself stays E2E encrypted); the client
// gates it behind the "link previews" setting.
const linkPreviewCache = new Map();
const LINK_PREVIEW_TTL = 6 * 60 * 60 * 1000;
function decodeEntities(s) {
    return s
        .replace(/&amp;/g, '&')
        .replace(/&quot;/g, '"')
        .replace(/&#0?39;/g, "'")
        .replace(/&#x27;/gi, "'")
        .replace(/&apos;/g, "'")
        .replace(/&lt;/g, '<')
        .replace(/&gt;/g, '>')
        .replace(/&nbsp;/g, ' ')
        .trim();
}
function metaContent(html, key) {
    const k = key.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
    const re1 = new RegExp(`<meta[^>]+(?:property|name)=["']${k}["'][^>]*content=["']([^"']*)["']`, 'i');
    const re2 = new RegExp(`<meta[^>]+content=["']([^"']*)["'][^>]+(?:property|name)=["']${k}["']`, 'i');
    const m = html.match(re1) || html.match(re2);
    return m ? m[1] : null;
}
// ── Alline Music: what's playing on Apple Music ──────────────────────────────
// The Mini Apps' Music.charts. Apple's chart feed sends no CORS header, so the
// web client can't read it itself; we read it once an hour per country, add
// each song's preview from Apple's lookup API, and hand back the same song
// objects Music.search returns on the device. Fixed Apple URLs only — nothing
// the client sends becomes part of a URL except a validated country code.
const musicCharts = new Map();
const MUSIC_CHARTS_TTL_MS = 60 * 60 * 1000;
async function fetchAppleJson(url) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 8000);
    try {
        const r = await fetch(url, { signal: controller.signal, redirect: 'follow' });
        if (!r.ok)
            throw new Error(`Apple ${r.status}`);
        return await r.json();
    }
    finally {
        clearTimeout(timer);
    }
}
function musicSong(r) {
    if (!r || !r.trackId || r.kind !== 'song')
        return null;
    const preview = typeof r.previewUrl === 'string' && r.previewUrl.startsWith('https://') ? r.previewUrl : null;
    return {
        id: String(r.trackId),
        title: String(r.trackName || ''),
        artist: String(r.artistName || ''),
        album: String(r.collectionName || ''),
        artwork: String(r.artworkUrl100 || '').replace(/\/\d+x\d+bb\./, '/600x600bb.'),
        preview,
        url: String(r.trackViewUrl || '').replace(/[?&]uo=\d+$/, ''),
        durationMs: Number(r.trackTimeMillis) || 0,
        year: String(r.releaseDate || '').slice(0, 4),
        explicit: r.trackExplicitness === 'explicit',
    };
}
async function loadMusicCharts(cc) {
    const hit = musicCharts.get(cc);
    if (hit && Date.now() - hit.at < MUSIC_CHARTS_TTL_MS)
        return hit.songs;
    const feed = await fetchAppleJson(`https://rss.marketingtools.apple.com/api/v2/${cc}/music/most-played/50/songs.json`);
    const ids = (feed?.feed?.results || [])
        .map((x) => String(x?.id || ''))
        .filter((id) => /^\d{1,20}$/.test(id));
    if (!ids.length)
        throw new Error('empty chart');
    const look = await fetchAppleJson(`https://itunes.apple.com/lookup?id=${ids.join(',')}&entity=song&country=${cc}`);
    const byId = new Map();
    for (const r of look?.results || []) {
        const song = musicSong(r);
        if (song)
            byId.set(song.id, song);
    }
    const songs = ids.map((id) => byId.get(id)).filter(Boolean);
    musicCharts.set(cc, { at: Date.now(), songs });
    return songs;
}
app.get('/music/charts', async (req, res) => {
    const raw = String(req.query.cc || '').toLowerCase();
    const cc = /^[a-z]{2}$/.test(raw) ? raw : 'us';
    const limit = Math.max(1, Math.min(50, Math.floor(Number(req.query.limit) || 25)));
    try {
        let songs;
        try {
            songs = await loadMusicCharts(cc);
        }
        catch (e) {
            // Not every country has a chart; the US one is always there.
            if (cc === 'us')
                throw e;
            songs = await loadMusicCharts('us');
        }
        res.set('Cache-Control', 'private, max-age=600');
        res.json({ songs: songs.slice(0, limit) });
    }
    catch (e) {
        console.warn('music charts failed', e?.message);
        res.status(502).json({ error: "Couldn't load the charts. Try again in a moment." });
    }
});
app.get('/link-preview', async (req, res) => {
    const url = String(req.query.url || '').trim();
    if (!/^https?:\/\//i.test(url) || url.length > 2048) {
        return res.status(400).json({ error: 'bad url' });
    }
    const cached = linkPreviewCache.get(url);
    if (cached && Date.now() - cached.at < LINK_PREVIEW_TTL)
        return res.json(cached.data);
    let host = '';
    try {
        host = new URL(url).hostname.toLowerCase();
    }
    catch {
        return res.status(400).json({ error: 'bad url' });
    }
    // Basic SSRF guard — don't let the server fetch internal addresses.
    if (host === 'localhost' || host === '::1' ||
        /^(127\.|10\.|192\.168\.|169\.254\.|0\.)/.test(host) ||
        /^172\.(1[6-9]|2\d|3[01])\./.test(host)) {
        return res.status(400).json({ error: 'blocked host' });
    }
    const fallback = { url, title: '', description: '', image: '', siteName: host };
    try {
        const controller = new AbortController();
        const timer = setTimeout(() => controller.abort(), 6000);
        const resp = await fetch(url, {
            signal: controller.signal,
            redirect: 'follow',
            headers: {
                'User-Agent': 'Mozilla/5.0 (compatible; AllineChat/1.0; +https://allinechat.com)',
                'Accept': 'text/html,application/xhtml+xml',
            },
        });
        clearTimeout(timer);
        const ct = (resp.headers.get('content-type') || '').toLowerCase();
        let data = fallback;
        if (ct.includes('text/html')) {
            const html = (await resp.text()).slice(0, 600_000);
            const title = decodeEntities(metaContent(html, 'og:title') || (html.match(/<title[^>]*>([^<]*)<\/title>/i)?.[1] || ''));
            let image = metaContent(html, 'og:image') || metaContent(html, 'og:image:url') || '';
            if (image && !/^https?:\/\//i.test(image)) {
                try {
                    image = new URL(image, url).href;
                }
                catch {
                    image = '';
                }
            }
            const description = decodeEntities(metaContent(html, 'og:description') || metaContent(html, 'description') || '');
            const siteName = decodeEntities(metaContent(html, 'og:site_name') || host);
            data = { url, title, description, image, siteName };
        }
        linkPreviewCache.set(url, { data, at: Date.now() });
        return res.json(data);
    }
    catch (e) {
        return res.json(fallback);
    }
});
app.get('/presence', (req, res) => {
    const { username } = req.query;
    if (!username || typeof username !== 'string') {
        return res.status(400).json({ error: 'Username is required' });
    }
    const target = username.trim().toLowerCase();
    const me = req.auth.username.toLowerCase();
    // If the target has blocked the requester, hide reality: report them
    // as offline forever. The epoch timestamp is the client's cue to
    // render "Last seen a long time ago".
    if (hasBlocked(target, me)) {
        return res.json({ username: target, online: false, lastSeenAt: LONG_AGO_ISO });
    }
    // Privacy → "Last Seen & Online". Hidden reads as plain offline with no
    // timestamp, NOT as the blocked-user sentinel above: someone who has simply
    // turned presence off shouldn't be indistinguishable from someone who
    // blocked you.
    if (!canSee(target, me, 'lastSeen')) {
        return res.json({ username: target, online: false, lastSeenAt: null, hidden: true });
    }
    // "Online" is foreground state, not socket presence — see
    // foregroundedByUser comment block.
    res.json({ username: target, online: visiblyOnline(target), lastSeenAt: null, status: peerStatus(target) });
});
// ─── Maximum encryption (Settings → Security) ────────────────────────────────
// Two properties, both enforced here rather than trusted to the client:
//   1. the account is pinned to ONE device (see /devices/register), and
//   2. turning it ON requires the account password, re-checked server-side.
//
// The client additionally demands biometrics before it will even ask for the
// password, but that's a local gate — a patched client could skip it, so the
// password is what actually authorises the change.
app.post('/me/max-encryption', authLimiter, async (req, res) => {
    const meLc = req.auth.username.toLowerCase();
    const u = users.get(meLc);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    // The iOS client's `postEmpty` only ever sends string-valued JSON bodies
    // (its body param is typed `[String: String]`), so `enabled` arrives here
    // as the STRING "true"/"false", never the boolean. A strict `=== true`
    // check against that never matches, so every attempt to turn this ON
    // silently fell through to the disable branch instead — the toggle could
    // never actually be enabled from the app. Accept both forms.
    const enable = req.body?.enabled === true || req.body?.enabled === 'true';
    if (!checkPasswordBackoff(meLc, 'max-encryption').allowed) {
        return res.status(429).json({ error: 'Too many attempts. Try again later.' });
    }
    const ok = await verifyAccountPassword(u, req.body?.password);
    if (!ok) {
        recordPasswordFailure(meLc, 'max-encryption');
        return res.status(401).json({ error: 'Incorrect password.' });
    }
    clearPasswordFailures(meLc, 'max-encryption');
    if (enable) {
        // Revoke every device except the one making this request. Done server-side
        // and atomically with the flag so there is never a window where the flag
        // is on but extra devices still hold usable keys.
        const keepId = req.auth.deviceId;
        if (!keepId) {
            return res.status(400).json({ error: 'This device is not identified — reopen the app and try again.' });
        }
        const devices = Array.isArray(u.devices) ? u.devices : [];
        let revoked = 0;
        let keptDevice;
        for (const d of devices) {
            if (d.deviceId === keepId) {
                keptDevice = d;
                continue;
            }
            if (d.status !== 'revoked') {
                d.status = 'revoked';
                revoked += 1;
                // Every signed-in device of this account is in the room; each one
                // checks the deviceId against its own and only the named one acts.
                io.to(meLc).emit('device:revoked', { deviceId: d.deviceId });
            }
        }
        // "Pinned to one device" has to mean the device asking for it actually
        // ends up trusted — password verification above is already stronger
        // proof of ownership than the normal approve-from-another-device dance,
        // so there's no reason to leave this one `pending`. Without this, a
        // caller whose only device was still pending (e.g. its original trusted
        // device's key was lost — reinstalled, wiped — leaving an orphaned
        // trusted record nothing can ever approve from) would enable this
        // setting, revoke that unreachable ghost record, and end up with STILL
        // zero trusted devices: locked out of their own account by the very
        // setting meant to lock it down. This is also the account's self-service
        // recovery path out of that exact deadlock.
        if (keptDevice && keptDevice.status !== 'trusted') {
            keptDevice.status = 'trusted';
        }
        u.maxEncryption = true;
        saveUsers();
        // Peers cache each other's device lists to build the per-device wrap map;
        // that cache is now wrong for everyone who talks to this account.
        notifyPeersOfDeviceChange(meLc);
        console.log(`[security] max encryption ON for ${meLc} (revoked ${revoked} device(s))`);
        return res.json({ maxEncryption: true, revoked });
    }
    u.maxEncryption = false;
    saveUsers();
    console.log(`[security] max encryption OFF for ${meLc}`);
    res.json({ maxEncryption: false, revoked: 0 });
});
const AUDIENCES = ['Everyone', 'Contacts', 'Nobody'];
const PRIVACY_DEFAULTS = {
    lastSeen: 'Everyone',
    profilePhoto: 'Everyone',
    about: 'Everyone',
    readReceipts: 'Everyone',
    silenceUnknown: false,
};
function privacyOf(usernameLc) {
    const u = users.get(usernameLc);
    return { ...PRIVACY_DEFAULTS, ...((u && u.privacy) || {}) };
}
/** Do these two accounts already share a conversation? */
function shareAChat(aLc, bLc) {
    return chats.some((c) => {
        if (c.isGroup)
            return false;
        const parts = (Array.isArray(c.participants) ? c.participants : []).map((p) => (p || '').toLowerCase());
        return parts.includes(aLc) && parts.includes(bLc);
    });
}
/**
 * May `viewerLc` see the field `owner` has set to `audience`?
 *
 * Blocking always wins: a blocked viewer is treated as 'Nobody' regardless of
 * the setting, matching how presence already shadow-bans them.
 */
function audienceAllows(ownerLc, viewerLc, audience) {
    if (ownerLc === viewerLc)
        return true; // always see your own
    if (hasBlocked(ownerLc, viewerLc))
        return false;
    switch (audience) {
        case 'Nobody': return false;
        case 'Contacts': return shareAChat(ownerLc, viewerLc);
        default: return true;
    }
}
function canSee(ownerLc, viewerLc, field) {
    const v = privacyOf(ownerLc)[field];
    return typeof v === 'string' ? audienceAllows(ownerLc, viewerLc, v) : true;
}
app.get('/me/privacy', (req, res) => {
    res.json(privacyOf(req.auth.username.toLowerCase()));
});
app.post('/me/privacy', (req, res) => {
    const meLc = req.auth.username.toLowerCase();
    const u = users.get(meLc);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    const cur = privacyOf(meLc);
    const b = req.body || {};
    const pickAudience = (v, fallback) => (typeof v === 'string' && AUDIENCES.includes(v)) ? v : fallback;
    const next = {
        lastSeen: pickAudience(b.lastSeen, cur.lastSeen),
        profilePhoto: pickAudience(b.profilePhoto, cur.profilePhoto),
        about: pickAudience(b.about, cur.about),
        readReceipts: pickAudience(b.readReceipts, cur.readReceipts),
        silenceUnknown: typeof b.silenceUnknown === 'boolean' ? b.silenceUnknown : cur.silenceUnknown,
    };
    u.privacy = next;
    saveUsers();
    // Presence visibility may have just changed — re-broadcast so watchers
    // update immediately rather than at their next poll.
    broadcastPresenceUpdate(meLc, isUserOnline(meLc));
    res.json(next);
});
// ─── Block / unblock / list blocked ──────────────────────────────────────────
// Block is one-directional from the blocker's perspective: A blocks B
// means A's `blockedUsers` contains B. Effects on B are enforced inside
// send_message, start_call, and the presence path. A is unrestricted —
// they can still message, call, and see B's real presence.
app.post('/block', (req, res) => {
    const target = typeof req.body?.targetUsername === 'string'
        ? req.body.targetUsername.trim().toLowerCase()
        : '';
    if (!target)
        return res.status(400).json({ error: 'targetUsername required' });
    const me = req.auth.username.toLowerCase();
    if (target === me)
        return res.status(400).json({ error: 'Cannot block yourself' });
    const u = users.get(me);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    if (!Array.isArray(u.blockedUsers))
        u.blockedUsers = [];
    if (!u.blockedUsers.includes(target)) {
        u.blockedUsers.push(target);
        saveUsers();
    }
    // Surface the change to A's view too — if B happens to be online and
    // visible in A's UI, A's presence_update listener (filtered by the
    // blocked list at broadcast time below) won't bring B's status. A's
    // local cache for B should fall back to "offline" on next /presence
    // poll. No state change needed server-side for that — just relies on
    // the existing /presence path now respecting the block.
    res.json({ success: true });
});
app.post('/unblock', (req, res) => {
    const target = typeof req.body?.targetUsername === 'string'
        ? req.body.targetUsername.trim().toLowerCase()
        : '';
    if (!target)
        return res.status(400).json({ error: 'targetUsername required' });
    const me = req.auth.username.toLowerCase();
    const u = users.get(me);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    if (Array.isArray(u.blockedUsers)) {
        const before = u.blockedUsers.length;
        u.blockedUsers = u.blockedUsers.filter((x) => x !== target);
        if (u.blockedUsers.length !== before)
            saveUsers();
    }
    res.json({ success: true });
});
app.get('/blocked', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const u = users.get(me);
    const blocked = Array.isArray(u?.blockedUsers) ? u.blockedUsers : [];
    res.json({ blocked });
});
app.post('/fcm/register', (req, res) => {
    const { token } = req.body || {};
    if (!token || typeof token !== 'string' || token.length > 4096) {
        return res.status(400).json({ error: 'token required' });
    }
    const me = req.auth.username.toLowerCase();
    let set = fcmTokens.get(me);
    if (!set) {
        set = new Set();
        fcmTokens.set(me, set);
    }
    if (set.has(token))
        return res.json({ success: true, registered: false });
    set.add(token);
    saveFcmTokens();
    res.json({ success: true, registered: true });
});
// Voice-message upload. Client POSTs the raw .m4a bytes with Content-Type: audio/mp4.
// We persist to data/audio/<uuid>.m4a and return the URL the client embeds in the
// message text as [VOICE]<url>|<durationMs>.
const MAX_VOICE_BYTES = 5 * 1024 * 1024; // 5 MB — ~10 minutes at 64kbps mono.
// Max stored length of a message's `text` (and an E2E reply quote). This must
// be generous: an [E2E2] envelope carries a per-device RSA wrap map, so its
// size grows with the total number of recipient devices (a multi-device peer
// or a group). The old 4000 cap truncated the trailing wrapMapB64 once a chat
// had ~8+ devices, corrupting the JSON → "Unterminated string"/"not in wrap
// map" on decrypt. 100k comfortably covers ~190 device entries.
const MAX_MSG_TEXT = 100_000;
app.post('/upload/audio', express_1.default.raw({ type: 'audio/*', limit: MAX_VOICE_BYTES }), (req, res) => {
    const buf = req.body;
    if (!buf || !Buffer.isBuffer(buf) || buf.length === 0) {
        return res.status(400).json({ error: 'Empty body' });
    }
    const meLc = req.auth.username.toLowerCase();
    if (storageUsed(meLc) + buf.length > quotaFor(meLc))
        return storageFullResponse(res, meLc);
    const id = crypto_1.default.randomBytes(12).toString('hex');
    const filename = `${id}.m4a`;
    const filePath = path_1.default.join(AUDIO_DIR, filename);
    try {
        // Encrypted at rest, like images. readImageFile() transparently decrypts
        // on the way out, and files written before this shipped stay readable.
        fs_1.default.writeFileSync(filePath, encryptMedia(buf));
    }
    catch (e) {
        console.error('voice upload write failed', e);
        return res.status(500).json({ error: 'Write failed' });
    }
    const url = `/audio/${filename}`;
    recordUpload(meLc, url, buf.length, 'audio');
    res.json({ url });
});
// Image upload — accepts image/jpeg, image/png, image/webp via raw body. Returns the
// public URL. 8 MB cap matches typical phone-camera JPEGs without leaving room for
// abuse.
const MAX_IMAGE_BYTES = 8 * 1024 * 1024;
app.post('/upload/image', express_1.default.raw({ type: 'image/*', limit: MAX_IMAGE_BYTES }), async (req, res) => {
    const buf = req.body;
    if (!buf || !Buffer.isBuffer(buf) || buf.length === 0) {
        return res.status(400).json({ error: 'Empty body' });
    }
    const meLc = req.auth.username.toLowerCase();
    if (storageUsed(meLc) + buf.length > quotaFor(meLc))
        return storageFullResponse(res, meLc);
    // Pick an extension from the Content-Type — defaults to .jpg.
    const ct = (req.headers['content-type'] || '').toString().toLowerCase();
    const ext = ct.includes('png') ? 'png'
        : ct.includes('webp') ? 'webp'
            : ct.includes('gif') ? 'gif'
                : 'jpg';
    const id = crypto_1.default.randomBytes(12).toString('hex');
    const filename = `${id}.${ext}`;
    const filePath = path_1.default.join(IMAGE_DIR, filename);
    // Encrypt the bytes at rest (AES-256-GCM, server-held key). Served back
    // decrypted by the gated /images route.
    try {
        fs_1.default.writeFileSync(filePath, encryptMedia(buf));
    }
    catch (e) {
        console.error('image upload write failed', e);
        return res.status(500).json({ error: 'Write failed' });
    }
    const url = `/images/${filename}`;
    recordUpload(meLc, url, buf.length, 'image');
    // Classify the plaintext buffer for 18+ content before responding so the
    // flag is ready by the time the recipient views it (fail-open — never
    // blocks/breaks the upload).
    await classifyAndFlag(url, buf, ext);
    // `signed` is a ready-to-use time-limited URL for the uploader's own
    // immediate render; the bare `url` is what gets embedded in the E2E message.
    res.json({ url, sensitive: sensitiveMedia.has(url), signed: signImageUrl(url) });
});
// Video upload — accepts video/mp4 (and other video/*) via raw body. Returns the
// public URL the client embeds as [VIDEO]<videoUrl>|<thumbUrl>|WxH|caption. 100 MB
// cap matches the mobile clients' own limit.
// ─── Alline Plus perk #3: turbo uploads ───────────────────────────────────────
// A single-request upload is bounded by one TCP connection: on a lossy mobile
// link, throughput is capped by slow-start and per-connection loss recovery,
// and one stalled request loses the whole file. Turbo splits the payload into
// chunks the client sends CONCURRENTLY, so several streams share the pipe and
// a hiccup only costs one chunk.
//
//   POST /upload/turbo/init     {kind, ext, size}  → {uploadId, chunkSize, parts}
//   POST /upload/turbo/part     ?id=&i=  (raw body, any order, in parallel)
//   POST /upload/turbo/complete {uploadId}         → {url}
//
// Parts land in data/tmp/<uploadId>/ and are concatenated on complete, then run
// through the SAME pipeline as a normal upload (quota, encrypt-at-rest, ledger,
// 18+ classification) so a turbo file is indistinguishable afterwards.
const TURBO_DIR = path_1.default.join(dataDir, 'tmp');
try {
    fs_1.default.mkdirSync(TURBO_DIR, { recursive: true });
}
catch { }
const TURBO_CHUNK_BYTES = Number(process.env.TURBO_CHUNK_BYTES || 2 * 1024 * 1024); // 2 MB
const turboSessions = new Map();
// Abandoned sessions (app killed mid-upload) would otherwise pile up on disk.
setInterval(() => {
    const cutoff = Date.now() - 60 * 60_000;
    for (const [id, s] of Array.from(turboSessions.entries())) {
        if (s.createdAt > cutoff)
            continue;
        turboSessions.delete(id);
        try {
            fs_1.default.rmSync(s.dir, { recursive: true, force: true });
        }
        catch { }
    }
}, 15 * 60_000);
const TURBO_KINDS = {
    image: { dir: IMAGE_DIR, prefix: '/images', max: 8 * 1024 * 1024 },
    video: { dir: VIDEO_DIR, prefix: '/videos', max: 100 * 1024 * 1024 },
    audio: { dir: AUDIO_DIR, prefix: '/audio', max: 25 * 1024 * 1024 },
    file: { dir: FILE_DIR, prefix: '/files', max: 100 * 1024 * 1024 },
};
app.post('/upload/turbo/init', (req, res) => {
    const meLc = req.auth.username.toLowerCase();
    if (!billing.isPlus(meLc))
        return res.status(402).json({ error: 'plus_required' });
    const kind = String(req.body?.kind || '');
    const spec = TURBO_KINDS[kind];
    if (!spec)
        return res.status(400).json({ error: 'bad_kind' });
    const size = Math.floor(Number(req.body?.size || 0));
    if (!size || size < 0 || size > spec.max)
        return res.status(413).json({ error: 'too_large' });
    if (storageUsed(meLc) + size > quotaFor(meLc))
        return storageFullResponse(res, meLc);
    const ext = String(req.body?.ext || '').replace(/[^A-Za-z0-9]/g, '').slice(0, 8) || 'bin';
    const uploadId = crypto_1.default.randomBytes(16).toString('hex');
    const dir = path_1.default.join(TURBO_DIR, uploadId);
    try {
        fs_1.default.mkdirSync(dir, { recursive: true });
    }
    catch {
        return res.status(500).json({ error: 'init_failed' });
    }
    const parts = Math.ceil(size / TURBO_CHUNK_BYTES);
    turboSessions.set(uploadId, {
        user: meLc, kind, ext, size, parts, createdAt: Date.now(), dir,
    });
    res.json({ uploadId, chunkSize: TURBO_CHUNK_BYTES, parts });
});
app.post('/upload/turbo/part', express_1.default.raw({ type: '*/*', limit: TURBO_CHUNK_BYTES + 1024 }), (req, res) => {
    const s = turboSessions.get(String(req.query.id || ''));
    if (!s)
        return res.status(404).json({ error: 'unknown_upload' });
    if (s.user !== req.auth.username.toLowerCase())
        return res.status(403).json({ error: 'forbidden' });
    const i = Math.floor(Number(req.query.i));
    if (!Number.isFinite(i) || i < 0 || i >= s.parts)
        return res.status(400).json({ error: 'bad_index' });
    const buf = req.body;
    if (!buf || !Buffer.isBuffer(buf) || buf.length === 0)
        return res.status(400).json({ error: 'empty' });
    try {
        fs_1.default.writeFileSync(path_1.default.join(s.dir, String(i)), buf);
    }
    catch {
        return res.status(500).json({ error: 'write_failed' });
    }
    res.json({ ok: true, i });
});
app.post('/upload/turbo/complete', async (req, res) => {
    const id = String(req.body?.uploadId || '');
    const s = turboSessions.get(id);
    if (!s)
        return res.status(404).json({ error: 'unknown_upload' });
    const meLc = req.auth.username.toLowerCase();
    if (s.user !== meLc)
        return res.status(403).json({ error: 'forbidden' });
    const cleanup = () => {
        turboSessions.delete(id);
        try {
            fs_1.default.rmSync(s.dir, { recursive: true, force: true });
        }
        catch { }
    };
    try {
        // Assemble in index order — parts arrive concurrently and out of order.
        const chunks = [];
        for (let i = 0; i < s.parts; i++) {
            const p = path_1.default.join(s.dir, String(i));
            if (!fs_1.default.existsSync(p)) {
                cleanup();
                return res.status(400).json({ error: 'missing_part', part: i });
            }
            chunks.push(fs_1.default.readFileSync(p));
        }
        const buf = Buffer.concat(chunks);
        if (buf.length !== s.size) {
            cleanup();
            return res.status(400).json({ error: 'size_mismatch' });
        }
        // Re-check the quota at completion: other uploads may have landed while
        // this one was streaming.
        if (storageUsed(meLc) + buf.length > quotaFor(meLc)) {
            cleanup();
            return storageFullResponse(res, meLc);
        }
        const spec = TURBO_KINDS[s.kind];
        const filename = `${crypto_1.default.randomBytes(12).toString('hex')}.${s.ext}`;
        // AIS: inspect BEFORE it touches disk. A payload that is never written is
        // a payload that cannot later be served, executed, or forgotten about.
        {
            const refuse = AIS.inspectUpload(buf, filename);
            if (refuse) {
                cleanup();
                return res.status(400).json({ error: 'rejected', message: refuse });
            }
        }
        fs_1.default.writeFileSync(path_1.default.join(spec.dir, filename), encryptMedia(buf));
        const url = `${spec.prefix}/${filename}`;
        recordUpload(meLc, url, buf.length, s.kind);
        cleanup();
        if (s.kind === 'image') {
            await classifyAndFlag(url, buf, s.ext);
            return res.json({ url, sensitive: sensitiveMedia.has(url), signed: signImageUrl(url) });
        }
        res.json({ url });
    }
    catch (e) {
        console.error('[turbo] complete failed', e);
        cleanup();
        res.status(500).json({ error: 'assemble_failed' });
    }
});
const MAX_VIDEO_BYTES = 100 * 1024 * 1024;
app.post('/upload/video', express_1.default.raw({ type: 'video/*', limit: MAX_VIDEO_BYTES }), (req, res) => {
    const buf = req.body;
    if (!buf || !Buffer.isBuffer(buf) || buf.length === 0) {
        return res.status(400).json({ error: 'Empty body' });
    }
    const meLc = req.auth.username.toLowerCase();
    if (storageUsed(meLc) + buf.length > quotaFor(meLc))
        return storageFullResponse(res, meLc);
    const ct = (req.headers['content-type'] || '').toString().toLowerCase();
    const ext = ct.includes('quicktime') || ct.includes('mov') ? 'mov'
        : ct.includes('webm') ? 'webm'
            : 'mp4';
    const id = crypto_1.default.randomBytes(12).toString('hex');
    const filename = `${id}.${ext}`;
    const filePath = path_1.default.join(VIDEO_DIR, filename);
    try {
        fs_1.default.writeFileSync(filePath, encryptMedia(buf)); // encrypted at rest, like images
    }
    catch (e) {
        console.error('video upload write failed', e);
        return res.status(500).json({ error: 'Write failed' });
    }
    const url = `/videos/${filename}`;
    recordUpload(meLc, url, buf.length, 'video');
    // `signed`: a time-limited link anyone holding it can play (WatchTogether
    // hands it to the other members' players), as /upload/image already returns.
    res.json({ url, signed: signImageUrl(url) });
});
// Generic file upload — any type. Client passes the desired extension via
// ?ext=. Returns the public URL embedded as [FILE]<url>|<name>|<size>|...
const MAX_FILE_BYTES = 100 * 1024 * 1024;
app.post('/upload/file', express_1.default.raw({ type: '*/*', limit: MAX_FILE_BYTES }), (req, res) => {
    const buf = req.body;
    if (!buf || !Buffer.isBuffer(buf) || buf.length === 0) {
        return res.status(400).json({ error: 'Empty body' });
    }
    const meLc = req.auth.username.toLowerCase();
    if (storageUsed(meLc) + buf.length > quotaFor(meLc))
        return storageFullResponse(res, meLc);
    const ext = String(req.query.ext || '').toLowerCase().replace(/[^a-z0-9]/g, '').slice(0, 8) || 'bin';
    const id = crypto_1.default.randomBytes(12).toString('hex');
    const filename = `${id}.${ext}`;
    {
        const refuse = AIS.inspectUpload(buf, filename);
        if (refuse)
            return res.status(400).json({ error: 'rejected', message: refuse });
    }
    try {
        fs_1.default.writeFileSync(path_1.default.join(FILE_DIR, filename), encryptMedia(buf)); // encrypted at rest
    }
    catch (e) {
        console.error('file upload write failed', e);
        return res.status(500).json({ error: 'Write failed' });
    }
    const url = `/files/${filename}`;
    recordUpload(meLc, url, buf.length, 'file');
    res.json({ url });
});
// ── Storage management (Settings → Data & Storage → Manage Storage) ─────────
// The caller's usage + every ledgered file, largest first. Quota is the free
// tier; the client renders the bar, breakdown, and auto-clean suggestions.
/**
 * The uploads that are showing somewhere right now: every profile photo and
 * banner, group and channel photo, story and post. Manage Storage must never
 * offer these: "free up space" deleted the file behind a live profile photo,
 * leaving the account on a dead URL. Paths only, as a stored URL may be
 * absolute or signed. (Message media is encrypted, so the server can't see it;
 * the person confirms those deletions knowingly.)
 */
function mediaInUse() {
    const norm = (u) => String(u || '').replace(/^https?:\/\/[^/]+/i, '').split('?')[0];
    const used = new Set();
    const add = (u) => { const p = norm(u); if (p)
        used.add(p); };
    for (const u of users.values()) {
        add(u.avatar);
        add(u.banner);
        // Profile music: the song shown on the profile and the whole playlist.
        for (const s of [u.profileMusic, ...(Array.isArray(u.profilePlaylist) ? u.profilePlaylist : [])]) {
            if (s) {
                add(s.url);
                add(s.artUrl);
            }
        }
    }
    for (const c of chats)
        add(c.avatar);
    for (const s of stories)
        add(s.mediaUrl);
    for (const p of posts) {
        add(p.mediaUrl);
        if (Array.isArray(p.media))
            p.media.forEach(add);
    }
    return used;
}
app.get('/storage', (req, res) => {
    const meLc = req.auth.username.toLowerCase();
    const inUse = mediaInUse();
    const items = (mediaLedger.get(meLc) || []).filter((i) => !inUse.has(i.url)).sort((a, b) => b.bytes - a.bytes);
    res.json({ quota: quotaFor(meLc), used: storageUsed(meLc), items, plus: billing.isPlus(meLc) });
});
// Delete a batch of the caller's OWN media (Auto Clean accept / manual row
// delete). The files disappear for everyone — that's what freeing storage
// means — so the client always confirms with the user first.
// ─── Alline Plus perk #2: voice message transcripts ───────────────────────────
// POST /voice/transcribe { url } → { text, cached }
//
// Plus-gated. Sends the (decrypted) voice note to OpenAI's transcription API and
// returns the text. Results are cached per audio file forever: a voice message
// never changes, several people may open the same one, and each re-transcription
// would cost money for an identical answer.
//
// PRIVACY: this is the one path where user media leaves our infrastructure.
// OpenAI is therefore a subprocessor and is disclosed in the privacy policy.
// Transcription is strictly on demand — nothing is sent unless a user taps
// "Transcribe" on that specific message.
//
// Dark until OPENAI_API_KEY is set: the endpoint answers 503 and the client
// hides the affordance, exactly like the billing providers.
const OPENAI_API_KEY = process.env.OPENAI_API_KEY || '';
const OPENAI_TRANSCRIBE_MODEL = process.env.OPENAI_TRANSCRIBE_MODEL || 'whisper-1';
const TRANSCRIPTS_FILE = path_1.default.join(dataDir, 'transcripts.json');
const transcripts = new Map(readJsonOrBackup(TRANSCRIPTS_FILE, []));
const saveTranscripts = () => {
    try {
        writeJsonAtomic(TRANSCRIPTS_FILE, Array.from(transcripts.entries()));
    }
    catch (e) {
        console.error('saveTranscripts', e);
    }
};
// A voice note is short; anything beyond this is not a voice note and would be
// an expensive surprise. OpenAI's own cap is 25 MB.
const MAX_TRANSCRIBE_BYTES = 24 * 1024 * 1024;
const transcribeLimiter = (0, express_rate_limit_1.default)({ windowMs: 60_000, max: 20, standardHeaders: true, legacyHeaders: false, keyGenerator: rateKey });
app.post('/voice/transcribe', transcribeLimiter, async (req, res) => {
    const meLc = req.auth.username.toLowerCase();
    if (!OPENAI_API_KEY)
        return res.status(503).json({ error: 'transcription_unavailable' });
    if (!billing.isPlus(meLc))
        return res.status(402).json({ error: 'plus_required' });
    const raw = String(req.body?.url || '');
    // Voice notes don't all live under /audio: the recorder uploads .wav through
    // the generic file endpoint, so real [VOICE] payloads point at /files too.
    // Accept either directory, and either a relative or absolute URL (older
    // payloads embed the full link and the client forwards it verbatim).
    const m = /(?:^|\/)(audio|files)\/([A-Za-z0-9._-]+)$/.exec(raw);
    if (!m) {
        console.error('[transcribe] bad_url', JSON.stringify(raw).slice(0, 200));
        return res.status(400).json({ error: 'bad_url' });
    }
    const dir = m[1] === 'files' ? FILE_DIR : AUDIO_DIR;
    const name = m[2];
    const hit = transcripts.get(name);
    if (hit)
        return res.json({ text: hit.text, cached: true });
    let buf;
    try {
        buf = readImageFile(path_1.default.join(dir, name));
    } // transparently decrypts
    catch (e) {
        console.error('[transcribe] not_found', name, e?.message);
        return res.status(404).json({ error: 'not_found' });
    }
    if (buf.length > MAX_TRANSCRIBE_BYTES)
        return res.status(413).json({ error: 'too_large' });
    try {
        const form = new FormData();
        const ext = (name.split('.').pop() || '').toLowerCase();
        const mime = ext === 'wav' ? 'audio/wav'
            : ext === 'mp3' ? 'audio/mpeg'
                : ext === 'ogg' || ext === 'opus' ? 'audio/ogg'
                    : ext === 'webm' ? 'audio/webm'
                        : 'audio/mp4';
        form.append('file', new Blob([new Uint8Array(buf)], { type: mime }), name);
        form.append('model', OPENAI_TRANSCRIBE_MODEL);
        // No `language` hint: the user base is multilingual (hy/ru/en), and letting
        // the model detect beats forcing a wrong guess.
        const r = await fetch('https://api.openai.com/v1/audio/transcriptions', {
            method: 'POST',
            headers: { authorization: `Bearer ${OPENAI_API_KEY}` },
            body: form,
        });
        const j = await r.json().catch(() => ({}));
        if (!r.ok) {
            console.error('[transcribe]', r.status, j?.error?.message || j?.error?.code || '');
            // Quota/billing problems are the likely failure and are not the user's fault.
            const code = r.status === 429 ? 'rate_limited'
                : r.status === 401 ? 'transcription_unavailable' : 'transcribe_failed';
            return res.status(r.status === 429 ? 429 : 502).json({ error: code });
        }
        const text = String(j?.text || '').trim();
        if (!text)
            return res.json({ text: '', cached: false, empty: true });
        transcripts.set(name, { text, at: Date.now(), model: OPENAI_TRANSCRIBE_MODEL });
        saveTranscripts();
        res.json({ text, cached: false });
    }
    catch (e) {
        console.error('[transcribe] failed', e);
        res.status(502).json({ error: 'transcribe_failed' });
    }
});
app.post('/storage/clean', (req, res) => {
    const meLc = req.auth.username.toLowerCase();
    const urls = Array.isArray(req.body?.urls)
        ? req.body.urls.filter((u) => typeof u === 'string').slice(0, 500)
        : [];
    if (!urls.length)
        return res.status(400).json({ error: 'urls required' });
    const mine = mediaLedger.get(meLc) || [];
    const inUse = mediaInUse();
    let freed = 0;
    for (const u of urls) {
        const item = mine.find(i => i.url === u);
        if (!item)
            continue; // never someone else's media
        if (inUse.has(u))
            continue; // an old client's list can still name a live photo
        freed += item.bytes || 0;
        unlinkMedia(u); // deletes the file + drops the ledger entry
    }
    res.json({ success: true, freed, used: storageUsed(meLc), quota: quotaFor(meLc) });
});
app.post('/fcm/unregister', (req, res) => {
    const me = req.auth.username.toLowerCase();
    const { token } = req.body || {};
    const set = fcmTokens.get(me);
    if (!set)
        return res.json({ success: true });
    if (typeof token === 'string' && token.length > 0) {
        set.delete(token);
    }
    else {
        // No specific token — drop all of this user's tokens (called on logout).
        fcmTokens.delete(me);
    }
    saveFcmTokens();
    res.json({ success: true });
});
/**
 * True when `userLc` has muted the chat `chatId` (recorded in chat.mutedBy).
 * Used to skip FCM pushes for muted threads — the message still emits over the
 * live socket and is persisted; only the push notification is suppressed.
 */
function isChatMutedBy(chatId, userLc) {
    if (!chatId)
        return false;
    const chat = chats.find((c) => c.id === chatId);
    return !!chat && Array.isArray(chat.mutedBy) && chat.mutedBy.includes(userLc);
}
/**
 * Send an FCM data push to every device registered for `usernameLc`. Fire-and-forget;
 * caller doesn't wait. Failed/dead tokens are pruned automatically.
 */
function pushToUser(usernameLc, payload) {
    // Browsers: only events for now — messages already reach an open tab over
    // the socket, and a closed tab should not be woken for every chat line.
    if (payload.type === 'event' && webPushStore && webPushVapid && (payload.extra || {}).kind !== 'alarm_sync') {
        const x = payload.extra || {};
        const isReminder = x.kind === 'reminder';
        void WebPush.sendToUser(webPushStore, webPushVapid, usernameLc, {
            type: 'event',
            title: payload.sender,
            body: payload.text || '',
            chatId: x.chatId || '',
            eventId: x.eventId || '',
            kind: x.kind || '',
            offset: x.offset || '',
        }, {
            // "Starts in 1 hour" delivered two hours late is worse than nothing.
            ttl: isReminder ? 15 * 60 : 24 * 3600,
            urgency: isReminder ? 'high' : 'normal',
            // One pending notification per event: a newer reminder replaces an
            // older one that has not been delivered yet.
            topic: x.eventId ? 'ev' + String(x.eventId).replace(/[^A-Za-z0-9]/g, '').slice(0, 30) : undefined,
        }, liveTokenIdsOf(usernameLc)).catch(() => 0);
    }
    const set = fcmTokens.get(usernameLc);
    if (!set || set.size === 0)
        return;
    const tokensArr = Array.from(set);
    // FCM's data payload is limited to ~4KB. A message `text` can now be a large
    // E2E envelope (per-device wrap map up to 100k), so clamp the push preview:
    // clients only need the prefix to label it (e.g. "[E2E…" → "Sent you a
    // message") and fetch the full message over the socket on open.
    const safePayload = typeof payload.text === 'string' && payload.text.length > 3000
        ? { ...payload, text: payload.text.slice(0, 3000) }
        : payload;
    void (0, fcm_1.sendPush)(tokensArr, safePayload).then((result) => {
        const { successes, toRemove } = result;
        if (toRemove.length > 0) {
            const cur = fcmTokens.get(usernameLc);
            if (cur) {
                toRemove.forEach((t) => cur.delete(t));
                if (cur.size === 0)
                    fcmTokens.delete(usernameLc);
                saveFcmTokens();
            }
        }
        if (successes > 0) {
            console.log(`FCM push to ${usernameLc}: ${successes} delivered, ${toRemove.length} pruned`);
        }
    });
}
app.post('/accept_chat', (req, res) => {
    const { chatId } = req.body || {};
    if (!chatId || typeof chatId !== 'string') {
        return res.status(400).json({ error: 'chatId is required' });
    }
    const chatIndex = chats.findIndex(c => c.id === chatId);
    if (chatIndex === -1) {
        return res.status(404).json({ error: 'Chat not found' });
    }
    const chat = chats[chatIndex];
    const me = req.auth.username.toLowerCase();
    // Only the person who was ASKED can accept. `recipient` is the usual way
    // to know that, but not every pending chat has one: a secret chat is
    // created with `participants` + `sender` and no `recipient` at all, so the
    // old `!chat.recipient` check rejected every attempt to accept one with a
    // flat 403. Fall back to "a participant who isn't the sender", which means
    // the same thing for those rows.
    const participantsLc = (chat.participants || []).map((p) => (p || '').toLowerCase());
    const isAskedParty = chat.recipient
        ? chat.recipient.toLowerCase() === me
        : participantsLc.includes(me) && (chat.sender || '').toLowerCase() !== me;
    if (!isAskedParty) {
        return res.status(403).json({ error: 'Forbidden' });
    }
    chat.status = 'accepted';
    // A secret chat accepted through this endpoint has to end up in the SAME
    // state /chats/secret/approve would leave it in — settled timestamp, no
    // lingering request, both sides told. Flipping only `status` left it
    // half-accepted: open, but still advertising an unanswered request.
    if (chat.secret) {
        chat.secretSince = new Date().toISOString();
        const requester = chat.secretRequest?.from;
        delete chat.secretRequest;
        saveChats();
        for (const p of participantsLc) {
            io.to(p).emit('secret_approved', {
                chatId: chat.id,
                peer: participantsLc.find((x) => x !== p) || p,
            });
        }
        if (requester && requester !== me) {
            pushToUser(requester, {
                type: 'event',
                sender: users.get(me)?.name || me,
                text: 'Accepted your secret chat request',
                extra: { kind: 'secret_approved', from: me },
            });
        }
        return res.json({ success: true });
    }
    saveChats();
    res.json({ success: true });
});
// ─── Media-URL helpers (used by /chats/delete) ────────────────────────────────
// Pulls the URLs embedded in a chat message's text. The client encodes media as
// [IMAGE]<url>|<wxh>|<caption?>, [VIDEO]<videoUrl>|<thumbUrl>|<wxh>|<caption?>,
// and [VOICE]<url>|<durationMs>. We strip the markers and split on `|` to grab
// the URL pieces — anything starting with `/audio/` or `/images/` is on-disk
// here and can be unlinked when the conversation is wiped.
function parseMediaUrlsFromText(text) {
    if (!text)
        return [];
    const urls = [];
    const tryAdd = (s) => {
        if (!s)
            return;
        const trimmed = s.trim();
        if (!trimmed)
            return;
        // Strip absolute origin if present so we always look at the path.
        const path = trimmed.replace(/^https?:\/\/[^/]+/i, '');
        if (path.startsWith('/audio/') || path.startsWith('/images/') || path.startsWith('/videos/'))
            urls.push(path);
    };
    if (text.startsWith('[IMAGE]')) {
        const parts = text.slice('[IMAGE]'.length).split('|');
        tryAdd(parts[0]);
    }
    else if (text.startsWith('[VIDEO]')) {
        const parts = text.slice('[VIDEO]'.length).split('|');
        tryAdd(parts[0]); // mp4 URL
        tryAdd(parts[1]); // thumbnail
    }
    else if (text.startsWith('[VOICE]')) {
        const parts = text.slice('[VOICE]'.length).split('|');
        tryAdd(parts[0]);
    }
    return urls;
}
// Best-effort file unlink for a server-hosted media URL. Silently skips files
// that no longer exist — the delete endpoint is idempotent.
function unlinkMediaUrl(url) {
    if (!url)
        return;
    const safe = path_1.default.posix.normalize(url);
    let abs = null;
    if (safe.startsWith('/audio/')) {
        abs = path_1.default.join(AUDIO_DIR, safe.slice('/audio/'.length));
    }
    else if (safe.startsWith('/images/')) {
        abs = path_1.default.join(IMAGE_DIR, safe.slice('/images/'.length));
    }
    else if (safe.startsWith('/videos/')) {
        abs = path_1.default.join(VIDEO_DIR, safe.slice('/videos/'.length));
    }
    if (!abs)
        return;
    // Sanity check: the resolved path must still live under the media dir.
    // Stops a crafted URL like /audio/../../etc/passwd from escaping the tree.
    const root = safe.startsWith('/audio/') ? AUDIO_DIR
        : safe.startsWith('/videos/') ? VIDEO_DIR : IMAGE_DIR;
    const resolved = path_1.default.resolve(abs);
    if (!resolved.startsWith(path_1.default.resolve(root)))
        return;
    try {
        fs_1.default.unlinkSync(resolved);
    }
    catch {
        // Missing file (already deleted) or permissions issue — nothing to do.
    }
}
// ─── Chat deletion ────────────────────────────────────────────────────────────
// alsoForPeer=false → soft delete on the caller's side only. The chat row and
// its messages are tagged with the caller's username in `deletedFor`, which the
// GET /chats and GET /messages endpoints filter on, so the conversation
// disappears from the caller's view while staying intact for the other party.
//
// alsoForPeer=true → hard delete for BOTH sides. Messages between the two are
// wiped from the store, the chat row is removed entirely, on-disk media
// referenced by those messages is unlinked, and a `chat_deleted` socket event
// is pushed to the peer so their client wipes its local cache and inbox row
// immediately (instead of waiting for the next /chats fetch).
app.post('/chats/delete', requireDeviceProof, (req, res) => {
    const { chatId, alsoForPeer } = req.body || {};
    if (!chatId || typeof chatId !== 'string') {
        return res.status(400).json({ error: 'chatId is required' });
    }
    const chatIndex = chats.findIndex(c => c.id === chatId);
    if (chatIndex === -1) {
        return res.status(404).json({ error: 'Chat not found' });
    }
    const chat = chats[chatIndex];
    const me = req.auth.username.toLowerCase();
    const participantsLc = (chat.participants || []).map((p) => (p || '').toLowerCase());
    if (!participantsLc.includes(me)) {
        return res.status(403).json({ error: 'Forbidden' });
    }
    const peer = participantsLc.find((p) => p !== me) || '';
    if (alsoForPeer === true) {
        // Two-sided wipe — collect every message between these two and unlink
        // their media before removing the rows.
        const toRemove = [];
        for (let i = 0; i < messages.length; i++) {
            const m = messages[i];
            if (!m.sender || !m.recipient)
                continue;
            const s = m.sender.toLowerCase();
            const r = m.recipient.toLowerCase();
            const matches = (s === me && r === peer) ||
                (s === peer && r === me) ||
                (m.chatId && m.chatId === chatId);
            if (matches) {
                for (const url of parseMediaUrlsFromText(m.text || '')) {
                    unlinkMediaUrl(url);
                }
                toRemove.push(i);
            }
        }
        // Splice from the tail so earlier indices stay valid.
        for (let i = toRemove.length - 1; i >= 0; i--) {
            messages.splice(toRemove[i], 1);
        }
        chats.splice(chatIndex, 1);
        saveMessages();
        saveChats();
        // Push to the peer so their UI wipes immediately. `deletedBy` lets the
        // client phrase a toast if it wants ("hayk deleted this chat").
        // Every device of both people wipes its copy — including the deleter's
        // OTHER devices. `peer` is who the conversation was with, from the
        // receiving account's side.
        if (peer) {
            io.to(peer).emit('chat_deleted', { chatId, deletedBy: req.auth.username, peer: me, alsoForPeer: true });
        }
        io.to(me).emit('chat_deleted', { chatId, deletedBy: req.auth.username, peer, alsoForPeer: true });
        return res.json({ success: true, alsoForPeer: true });
    }
    // One-sided soft delete — tag the chat + every message with `me` in
    // `deletedFor`. GET /chats and GET /messages strip these out for the
    // caller. If the peer messages us later, send_message clears `me` from
    // chat.deletedFor so the chat row reappears (but the old messages stay
    // hidden because their own `deletedFor` is untouched).
    if (!Array.isArray(chat.deletedFor))
        chat.deletedFor = [];
    if (!chat.deletedFor.includes(me))
        chat.deletedFor.push(me);
    for (const m of messages) {
        if (!m.sender || !m.recipient)
            continue;
        const s = m.sender.toLowerCase();
        const r = m.recipient.toLowerCase();
        const matches = (s === me && r === peer) ||
            (s === peer && r === me) ||
            (m.chatId && m.chatId === chatId);
        if (!matches)
            continue;
        if (!Array.isArray(m.deletedFor))
            m.deletedFor = [];
        if (!m.deletedFor.includes(me))
            m.deletedFor.push(me);
    }
    saveChats();
    saveMessages();
    return res.json({ success: true, alsoForPeer: false });
});
// ─── E2E multi-device directory ───────────────────────────────────────────────
// Every install generates its own RSA-2048 keypair and registers as a
// device. The first device a user ever registers is TOFU-trusted; every
// subsequent device lands in `pending` and must be approved by an
// already-trusted device of the same account. Senders wrap each message's
// AES key against every TRUSTED device of the recipient AND of themselves —
// see app/E2EEncrypt.kt's [E2E2] format. The server is a directory and
// relay; it never sees plaintext and cannot promote a pending device on its
// own — only an authenticated trusted-device caller can.
// Helper: notify peers that one of THEIR chat partners' device sets has
// changed, so their client knows to re-fetch and re-wrap the next outgoing
// AES key. Scans chats for the other participant of every conversation
// including `username` and emits `peer:device-list-updated` to each peer's
// socket room. We don't filter by status (accepted vs pending) — anyone
// holding a chat record might still send and needs the up-to-date set.
function notifyPeersOfDeviceChange(username) {
    const userLc = username.toLowerCase();
    ktSync(userLc);
    const peers = new Set();
    for (const c of chats) {
        if (!Array.isArray(c.participants))
            continue;
        const lc = c.participants.map((p) => (p || '').toLowerCase());
        if (!lc.includes(userLc))
            continue;
        for (const p of lc)
            if (p && p !== userLc)
                peers.add(p);
    }
    for (const p of peers) {
        io.to(p).emit('peer:device-list-updated', { username: userLc });
    }
}
const CHALLENGE_TTL_MS = 5 * 60 * 1000;
const SOCKET_CHALLENGE_TTL_MS = 60 * 1000;
const challenges = new Map();
function pruneChallenges() {
    const now = Date.now();
    for (const [k, v] of challenges) {
        if (v.expiresAt < now)
            challenges.delete(k);
    }
}
setInterval(pruneChallenges, 60_000).unref();
// Token sweep: drop expired tokens, tokens issued before the cutover epoch,
// and long-idle sessions. Runs hourly. Purely additive to the lazy expiry in
// lookupToken (this catches tokens that are never touched again).
function sweepTokens() {
    const now = Date.now();
    let changed = false;
    for (const [secret, rec] of tokens.entries()) {
        const expired = rec.expiresAt && rec.expiresAt < now;
        const preEpoch = TOKEN_EPOCH > 0 && rec.createdAt < TOKEN_EPOCH;
        const idle = TOKEN_INACTIVITY_MS > 0 && (rec.lastSeenAt || rec.createdAt) < now - TOKEN_INACTIVITY_MS;
        if (expired || preEpoch || idle) {
            tokens.delete(secret);
            changed = true;
        }
    }
    if (changed)
        saveTokens();
}
setInterval(sweepTokens, 60 * 60_000).unref();
// ─── Event countdown notifier ──────────────────────────────────────────────
// Every 20s, fire a push to all members of any group whose event time has
// arrived (and hasn't been notified yet). `at` is stored as epoch-millis
// string by the client. The `notified` flag (persisted in chats) makes it
// one-shot. Also emit a socket `group_event_fired` so foregrounded apps can
// pop the in-app alert immediately.
function notifyDueEvents() {
    const now = Date.now();
    let changed = false;
    for (const c of chats) {
        if (!c.isGroup || !Array.isArray(c.events))
            continue;
        for (const ev of c.events) {
            const at = parseInt(ev.at, 10);
            if (!isNaN(at) && at <= now && !ev.notified) {
                ev.notified = true;
                changed = true;
                // Cancelled events stay in the group as history; they do not "start".
                if (ev.cancelled === true)
                    continue;
                // Push for the start is sent by sweepEventReminders (offset 0), which
                // honours mute and "can't go". This used to push as well, so every
                // member got two notifications the moment an event began.
                for (const p of c.participants || []) {
                    const plc = (p || '').toLowerCase();
                    io.to(plc).emit('group_event_fired', { chatId: c.id, eventId: ev.id, title: ev.title, group: c.name });
                }
            }
        }
    }
    if (changed)
        saveChats();
}
setInterval(notifyDueEvents, 20_000).unref();
// ─── Secret-chat expiry ────────────────────────────────────────────────────
// Messages in a secret chat live one day. /messages already refuses to serve
// anything past the cutoff, so this is about actually removing them from disk
// rather than about what the client sees — "disappearing" that leaves the text
// sitting in a file forever isn't disappearing.
function sweepSecretMessages() {
    const secretIds = new Set(chats.filter((c) => !c.isGroup && c.secret === true).map((c) => c.id));
    if (secretIds.size === 0)
        return;
    const cutoff = Date.now() - SECRET_TTL_MS;
    const before = messages.length;
    for (let i = messages.length - 1; i >= 0; i--) {
        const m = messages[i];
        if (!m.chatId || !secretIds.has(m.chatId))
            continue;
        if (new Date(m.timestamp).getTime() < cutoff)
            messages.splice(i, 1);
    }
    if (messages.length !== before) {
        console.log(`Secret chats: expired ${before - messages.length} message(s)`);
        saveMessages();
    }
}
setInterval(sweepSecretMessages, 5 * 60_000).unref();
function bearerTokenPrefix(req) {
    const h = req.headers.authorization || '';
    return (h.startsWith('Bearer ') ? h.slice(7) : '').slice(0, 16);
}
function consumeChallenge(nonceB64, req) {
    const rec = challenges.get(nonceB64);
    if (!rec)
        return false;
    if (rec.expiresAt < Date.now()) {
        challenges.delete(nonceB64);
        return false;
    }
    if (rec.tokenPrefix !== bearerTokenPrefix(req))
        return false;
    challenges.delete(nonceB64); // single use
    return true;
}
// Socket variant: no Express `req`, so the caller passes the raw token +
// deviceId from the handshake. Binds to BOTH the token prefix and the
// deviceId so one device's nonce can't be replayed by another.
function consumeSocketChallenge(nonceB64, token, deviceId) {
    const rec = challenges.get(nonceB64);
    if (!rec)
        return false;
    if (rec.expiresAt < Date.now()) {
        challenges.delete(nonceB64);
        return false;
    }
    if (rec.tokenPrefix !== (token || '').slice(0, 16))
        return false;
    if (rec.deviceId && rec.deviceId !== deviceId)
        return false;
    challenges.delete(nonceB64); // single use
    return true;
}
// Verify an SPKI publicKey signed `nonceB64` with SHA-256 (PKCS#1 v1.5).
// Matches the client's `Signature.getInstance("SHA256withRSA")` in
// E2EEncrypt.kt. Returns false on any parse/verify failure so a malformed
// signature never crashes the route.
function verifyDeviceSignature(publicKeySpkiB64, nonceB64, signatureB64) {
    try {
        const keyObj = crypto_1.default.createPublicKey({
            key: Buffer.from(publicKeySpkiB64, 'base64'),
            format: 'der',
            type: 'spki',
        });
        const verifier = crypto_1.default.createVerify('SHA256');
        verifier.update(Buffer.from(nonceB64, 'base64'));
        return verifier.verify(keyObj, Buffer.from(signatureB64, 'base64'));
    }
    catch {
        return false;
    }
}
// POST /devices/challenge — caller asks for a fresh nonce to sign. The
// challenge is bound to this auth token and expires in 5 minutes. Client
// flow: hit /challenge → sign the nonce with the device's RSA private
// key → POST /devices/register with {deviceId, publicKey, label, nonce,
// signature}.
app.post('/devices/challenge', (req, res) => {
    const nonce = crypto_1.default.randomBytes(32).toString('base64');
    const expiresAt = Date.now() + CHALLENGE_TTL_MS;
    challenges.set(nonce, {
        tokenPrefix: bearerTokenPrefix(req),
        expiresAt,
    });
    return res.json({ nonce, expiresAt });
});
// POST /socket/challenge — a short-lived nonce the client signs with its
// device private key to prove possession when opening a socket. Bound to the
// caller's token prefix AND its bound deviceId, single-use, 60s TTL. This is
// what makes a STOLEN TOKEN unable to open a live session: without the device
// private key the attacker can't sign the nonce.
app.post('/socket/challenge', (req, res) => {
    const nonce = crypto_1.default.randomBytes(32).toString('base64');
    const expiresAt = Date.now() + SOCKET_CHALLENGE_TTL_MS;
    // Bind to the RESOLVED auth token prefix — Bearer for native, the httpOnly
    // cookie for browsers. The socket handshake presents whichever token it has;
    // binding to `_token` (not just Bearer) keeps cookie-auth web sockets able to
    // prove. `consumeSocketChallenge` compares against token.slice(0,16).
    const resolved = req._token || '';
    challenges.set(nonce, {
        tokenPrefix: resolved.slice(0, 16),
        expiresAt,
        deviceId: req.auth?.deviceId,
    });
    return res.json({ nonce, expiresAt });
});
// POST /devices/register — caller adds a device to their account. First
// device is TOFU-trusted; subsequent ones land in `pending`. Also (re-)
// binds the caller's auth token to this `deviceId` so the auth middleware
// knows which device every subsequent request comes from — that binding is
// what lets the approve/revoke endpoints check that the caller is itself
// trusted.
//
// Proof-of-possession: every register call must include a fresh
// {nonce, signature} pair from /devices/challenge. Without verifying that
// the caller controls the matching private key, the same-key adoption
// branch below would let any token-holder take over a trusted slot using
// the publicly-readable publicKey.
app.post('/devices/register', (req, res) => {
    const { deviceId, publicKey, label, nonce, signature } = req.body || {};
    if (typeof deviceId !== 'string' || deviceId.length === 0 || deviceId.length > 128) {
        return res.status(400).json({ error: 'deviceId required (1..128 chars)' });
    }
    if (typeof publicKey !== 'string' || publicKey.length === 0 || publicKey.length > 4096) {
        return res.status(400).json({ error: 'publicKey required (1..4096 chars)' });
    }
    const cleanLabel = typeof label === 'string' && label.trim().length > 0
        ? label.trim().slice(0, 64)
        : 'Unnamed device';
    // Proof-of-possession: caller must have signed the nonce with the
    // matching private key. Without this the same-key adoption branch
    // below is trivially abusable by anyone holding a valid auth token.
    if (typeof nonce !== 'string' || typeof signature !== 'string') {
        return res.status(400).json({ error: 'nonce + signature required' });
    }
    if (!consumeChallenge(nonce, req)) {
        return res.status(400).json({ error: 'Challenge invalid or expired' });
    }
    if (!verifyDeviceSignature(publicKey, nonce, signature)) {
        return res.status(400).json({ error: 'Signature does not match publicKey' });
    }
    const me = req.auth.username;
    const u = users.get(me);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    if (!Array.isArray(u.devices))
        u.devices = [];
    // Security → "Maximum encryption" pins the account to a single device. This
    // is the enforcement point: without it the setting would be a client-side
    // promise that any second install could quietly break. Re-registering the
    // SAME deviceId is still allowed (that's a reinstall/retry, handled below);
    // a genuinely new deviceId is refused outright.
    if (u.maxEncryption === true) {
        const alreadyKnown = u.devices.some((d) => d.deviceId === deviceId);
        const hasTrusted = u.devices.some((d) => d.status === 'trusted');
        if (!alreadyKnown && hasTrusted) {
            return res.status(403).json({
                error: 'max_encryption_single_device',
                message: 'Maximum encryption is on for this account, so it can only be used on one device. ' +
                    'Turn it off on your existing device to add another.',
            });
        }
    }
    // Bind the caller's token to this deviceId now so subsequent /approve
    // calls coming from THIS install can prove their device identity. The
    // signature check above means we know the caller really controls this
    // private key, so this binding can't be spoofed by token-holders alone.
    if (req.auth.deviceId !== deviceId) {
        req.auth.deviceId = deviceId;
        saveTokens();
    }
    // Refresh the deviceId snapshot on any LIVE socket using this token — the
    // desktop app connects its socket in parallel with device registration, so
    // the socket's handshake-time snapshot may predate this binding.
    {
        const secret = req._token || '';
        if (secret) {
            for (const s of io.sockets.sockets.values()) {
                if (s.data.token === secret)
                    s.data.deviceId = deviceId;
            }
        }
    }
    const existing = findDevice(u, deviceId);
    if (existing) {
        // Idempotent: same deviceId re-registering with the same publicKey is
        // a no-op (client retrying after a flaky network). Different publicKey
        // for an existing deviceId is rejected — that's a key rotation, which
        // we don't support on an established device (revoke + register fresh).
        if (existing.publicKey !== publicKey) {
            // Refused either way — but this is what an attempt to BECOME someone
            // else's device looks like, so it should be heard, not just denied.
            AIS.reportKeySubstitution(me, deviceId);
            return res.status(409).json({ error: 'Public key conflict for existing deviceId' });
        }
        // Same-key adoption on the EXISTING-DEVICE path. If this install is
        // already on file as `pending` AND the user's only trusted device is
        // the migration's legacy stub with the same publicKey, promote the
        // existing pending record to trusted and drop the legacy stub. This
        // is the recovery path for users who hit the prior version's bug and
        // got stuck on the onboarding screen — re-opening the app now flips
        // them back to trusted without any further action. Safety: publicKey
        // match means the matching private key is on this device; restricting
        // the branch to "exactly one trusted device" closes the abuse
        // window once multi-device is genuinely set up.
        if (existing.status === 'pending') {
            const trustedDevices = u.devices.filter((d) => d.status === 'trusted');
            if (trustedDevices.length === 1 &&
                trustedDevices[0].publicKey === publicKey &&
                trustedDevices[0].deviceId !== existing.deviceId) {
                existing.status = 'trusted';
                existing.label = cleanLabel;
                // Drop the legacy stub now that the real deviceId owns the same key.
                u.devices = u.devices.filter((d) => d.deviceId !== trustedDevices[0].deviceId);
                saveUsers();
                notifyPeersOfDeviceChange(me);
            }
        }
        // Still waiting, with no trusted device connected to approve it (the others
        // were deleted or are gone): trusted, as the account's first device is.
        if (existing.status === 'pending' && !trustedDeviceOnline(u, me.toLowerCase(), deviceId)) {
            existing.status = 'trusted';
            existing.label = cleanLabel;
            saveUsers();
            io.to(me).emit('device:list-updated', { reason: 'register' });
            notifyPeersOfDeviceChange(me);
        }
        return res.json({
            success: true,
            status: existing.status,
            fingerprint: fingerprintSAS(existing.publicKey),
            deviceId,
            // Surface revoke metadata so the client lands directly on the
            // populated DeviceRevokedScreen instead of waiting for /devices/me.
            revokedBy: existing.revokedBy || '',
            revokedAt: typeof existing.revokedAt === 'number' ? existing.revokedAt : 0,
            revokedLocation: existing.revokedLocation || '',
        });
    }
    // ─── Same-key adoption (APK update path) ──────────────────────────────
    // If the caller's publicKey matches the user's CURRENT one-and-only
    // trusted device, treat this as a deviceId upgrade rather than a new
    // device joining. This is what happens when a user updates the app:
    // SharedPreferences preserves the existing RSA keypair, but the new
    // APK mints a fresh deviceId UUID (the per-install identifier didn't
    // exist before). Without this branch every single-device user would
    // get locked out of their account after the multi-device migration
    // because they'd register as "pending" with no second device to
    // approve from. We adopt the new deviceId onto the existing trusted
    // record and prune any duplicate pending entries that this install
    // may have produced on earlier attempts.
    //
    // SAFETY: publicKey match requires the matching private key, which is
    // bound to the device that wrote it. Restricting this branch to the
    // case of EXACTLY ONE trusted device closes the obvious abuse: once a
    // user has multi-device set up, no party (legit or not) can race the
    // approval window by reusing a known key — they'd hit the `pending`
    // path like every other addition.
    const trustedDevices = u.devices.filter((d) => d.status === 'trusted');
    if (trustedDevices.length === 1 && trustedDevices[0].publicKey === publicKey) {
        const adopted = trustedDevices[0];
        adopted.deviceId = deviceId;
        adopted.label = cleanLabel;
        // Drop any pending entries that are obviously this same install
        // already registered under another (presumably the old random-UUID)
        // deviceId — same publicKey across two records is the tell.
        u.devices = u.devices.filter((d) => {
            if (d === adopted)
                return true;
            if (d.status === 'revoked')
                return true;
            if (d.publicKey === publicKey)
                return false;
            return true;
        });
        saveUsers();
        notifyPeersOfDeviceChange(me);
        return res.json({
            success: true,
            status: 'trusted',
            fingerprint: fingerprintSAS(publicKey),
            deviceId,
            adopted: true,
        });
    }
    // TOFU: if there's no trusted device yet, this one becomes trusted.
    // Otherwise it lands in `pending` and waits for an approve from one of
    // the existing trusted devices.
    // A device waits for approval only while a trusted device is connected to give
    // it: with none there (the only other install was deleted), nobody could.
    const hasTrusted = u.devices.some((d) => d.status === 'trusted');
    const status = hasTrusted && trustedDeviceOnline(u, me.toLowerCase(), deviceId) ? 'pending' : 'trusted';
    const dev = {
        deviceId,
        publicKey,
        status,
        addedAt: Date.now(),
        label: cleanLabel,
    };
    u.devices.push(dev);
    saveUsers();
    const fp = fingerprintSAS(publicKey);
    // Notify the user's other devices. The new device is in the same room
    // (joined on socket connect after this call) but it doesn't need to act
    // on its own pending event — clients filter `senderDeviceId === self`.
    if (status === 'pending') {
        io.to(me).emit('device:pending', {
            deviceId,
            label: cleanLabel,
            fingerprint: fp,
        });
    }
    else {
        io.to(me).emit('device:list-updated', { reason: 'register' });
        notifyPeersOfDeviceChange(me);
    }
    return res.json({ success: true, status, fingerprint: fp, deviceId });
});
// GET /devices/me — caller's complete device list incl. pending/revoked,
// used by the Devices UI to render approval/revocation actions.
//
// MUST be declared BEFORE the `/devices/:username` route below. Express
// matches in declaration order, so swapping these would make /devices/me
// fall through to the `:username` parameterised handler with
// `username="me"`, which then 404s with "User not found" — that exact
// bug shipped briefly and made the Devices screen render blank because
// the client got an empty list from every /devices/me call.
// ═══ E2E3 prekeys ═══════════════════════════════════════════════════════════
//
// The server stores public keys and hands them out. It cannot read a message,
// cannot forge a session, and cannot choose which prekey a sender uses — it
// offers a bundle and the sender decides. What it CAN do is hand out the wrong
// identity key, which is why the signed prekey carries a signature and why the
// safety number exists; both survive this migration untouched.
const MAX_OPKS = 120; // a client uploads 100; leave headroom for a top-up race
const MAX_PQ_OPKS = 60; // ML-KEM keys are 1184 bytes each — fewer of them
const PQ_PUB_B64 = 1580; // base64 of 1184 bytes (+ slack)
const OPK_LOW_WATER = 20; // below this the client should replenish
const SPK_GRACE_MS = 30 * 24 * 60 * 60 * 1000;
function b64ish(v, max = 512) {
    return typeof v === 'string' && v.length > 0 && v.length <= max && /^[A-Za-z0-9+/=]+$/.test(v);
}
/** The caller's own device record, or null with the response already sent. */
function callerDevice(req, res) {
    const u = users.get(req.auth.username);
    if (!u) {
        res.status(404).json({ error: 'User not found' });
        return null;
    }
    const id = req.auth.deviceId;
    if (!id) {
        res.status(403).json({ error: 'Caller device not identified' });
        return null;
    }
    const dev = findDevice(u, id);
    if (!dev) {
        res.status(403).json({ error: 'Unknown device' });
        return null;
    }
    return { u, dev };
}
/**
 * POST /devices/prekeys — publish this device's E2E3 material.
 *
 * Only ever writes to the CALLER'S OWN device record. There is deliberately no
 * way to publish keys on behalf of another device: that would be handing an
 * attacker the ability to become someone else's endpoint, which is the exact
 * thing the whole protocol is built to prevent.
 */
app.post('/devices/prekeys', async (req, res) => {
    const ctx = callerDevice(req, res);
    if (!ctx)
        return;
    const { u, dev } = ctx;
    const { ikSign, ikDh, spk, spkSig, opks, nonce, signature, pqLast, pqOpks } = req.body || {};
    if (!b64ish(ikSign) || !b64ish(ikDh) || !b64ish(spk) || !b64ish(spkSig)) {
        return res.status(400).json({ error: 'ikSign, ikDh, spk and spkSig are required' });
    }
    if (!Array.isArray(opks) || opks.length > MAX_OPKS) {
        return res.status(400).json({ error: `opks must be an array of at most ${MAX_OPKS}` });
    }
    // Proof of possession of THIS device's existing RSA key, over a single-use
    // nonce from /devices/challenge — the same guard /devices/register uses.
    //
    // Without it the session token alone was enough, which meant anyone holding
    // a stolen token could publish their OWN identity keys onto a device that
    // hadn't published yet. Every E2E3 sender would then have encrypted to them,
    // and the real device would have been locked out with a 409. The token says
    // "this is a logged-in session"; only the device key says "this is the
    // device".
    if (typeof nonce !== 'string' || typeof signature !== 'string' ||
        !consumeChallenge(nonce, req) ||
        !verifyDeviceSignature(dev.publicKey, nonce, signature)) {
        return res.status(403).json({ error: 'device_proof_required' });
    }
    // The server checks the prekey signature too, not only the sender. Nobody
    // could forge it, but refusing it here means garbage never gets stored and
    // handed out, which would otherwise make every session to this device fail.
    let spkOk = false;
    try {
        spkOk = await E2E3.verifySignedPreKey(E2E3.unb64(ikSign), E2E3.unb64(spk), E2E3.unb64(spkSig));
    }
    catch {
        spkOk = false;
    }
    if (!spkOk)
        return res.status(400).json({ error: 'signed prekey does not verify under ikSign' });
    const cleanOpks = [];
    for (const o of opks) {
        if (!o || typeof o.id !== 'string' || o.id.length > 64 || !b64ish(o.pub)) {
            return res.status(400).json({ error: 'each one-time prekey needs { id, pub }' });
        }
        cleanOpks.push({ id: o.id, pub: o.pub });
    }
    // Post-quantum prekeys: optional; every one must be signed by THIS identity.
    // The server checks so it never stores (and hands out) a key the sender will
    // refuse — the sender checks again anyway.
    const cleanPq = async (k) => {
        if (!k || typeof k.id !== 'string' || k.id.length > 64 || !b64ish(k.pub, PQ_PUB_B64) || !b64ish(k.sig, 256))
            return null;
        let ok = false;
        try {
            ok = await E2E3.verifyPqPreKey(E2E3.unb64(ikSign), k.id, E2E3.unb64(k.pub), E2E3.unb64(k.sig));
        }
        catch {
            ok = false;
        }
        return ok ? { id: k.id, pub: k.pub, sig: k.sig } : null;
    };
    let newPqLast = null;
    if (pqLast !== undefined) {
        newPqLast = await cleanPq(pqLast);
        if (!newPqLast)
            return res.status(400).json({ error: 'pqLast is missing fields or does not verify under ikSign' });
    }
    const newPqOpks = [];
    if (pqOpks !== undefined) {
        if (!Array.isArray(pqOpks) || pqOpks.length > MAX_PQ_OPKS) {
            return res.status(400).json({ error: `pqOpks must be an array of at most ${MAX_PQ_OPKS}` });
        }
        for (const k of pqOpks) {
            const c = await cleanPq(k);
            if (!c)
                return res.status(400).json({ error: 'a pq one-time prekey is missing fields or does not verify' });
            newPqOpks.push(c);
        }
    }
    const now = Date.now();
    const prev = dev.keys3;
    const rotatingIdentity = !!prev && (prev.ikSign !== ikSign || prev.ikDh !== ikDh);
    // Key transparency: the device may sign its own new keys — including whether
    // it now publishes ML-KEM prekeys — and the log records the signature, so its
    // other devices (and anyone auditing) can see the keys came from it. One
    // that doesn't verify is not recorded; the change is logged unsigned.
    const ktSig = typeof req.body?.ktSig === 'string' ? req.body.ktSig : '';
    if (ktSig) {
        const willPq = !!newPqLast || (!rotatingIdentity && !!prev?.pqLast);
        const newKeys = { pk: dev.publicKey, iks: ikSign, ikd: ikDh, pq: willPq };
        const msg = (0, kt_1.keysMessage)(u.username, dev.deviceId, newKeys);
        if (verifyDeviceSignature(dev.publicKey, Buffer.from(msg, 'utf8').toString('base64'), ktSig)) {
            kt?.offerSignature(u.username, dev.deviceId, newKeys, dev.deviceId, ktSig);
        }
        else {
            console.warn(`KT: key signature from ${u.username}/${dev.deviceId.slice(0, 8)} did not verify — logged unsigned`);
        }
    }
    if (rotatingIdentity) {
        // Proven by the device's own key, so this is the device resetting itself —
        // typically browser storage was cleared. Legitimate, but every peer's safety
        // number for this device changes, so it is recorded rather than silent.
        AIS.reportIdentityRotation(u.username, dev.deviceId);
    }
    // Same identity: a top-up. APPEND, don't replace — a sender may already hold
    // a bundle naming one of the unused prekeys, and discarding it server-side
    // would be harmless, but the client must keep its private half regardless.
    // A new identity: everything old is void.
    const merged = rotatingIdentity || !prev ? [] : prev.opks.slice();
    const seen = new Set(merged.map((o) => o.id));
    for (const o of cleanOpks)
        if (!seen.has(o.id)) {
            merged.push(o);
            seen.add(o.id);
        }
    dev.keys3 = {
        ikSign, ikDh,
        spk: { pub: spk, sig: spkSig, createdAt: prev && prev.spk.pub === spk && !rotatingIdentity ? prev.spk.createdAt : now },
        spkPrev: !rotatingIdentity && prev && prev.spk.pub !== spk ? prev.spk : (rotatingIdentity ? undefined : prev?.spkPrev),
        opks: merged.slice(-MAX_OPKS),
        opksConsumed: rotatingIdentity ? 0 : (prev?.opksConsumed || 0),
        pqLast: newPqLast || (rotatingIdentity ? undefined : prev?.pqLast),
        pqOpks: (() => {
            const base = rotatingIdentity || !prev?.pqOpks ? [] : prev.pqOpks.slice();
            const ids = new Set(base.map((k) => k.id));
            for (const k of newPqOpks)
                if (!ids.has(k.id)) {
                    base.push(k);
                    ids.add(k.id);
                }
            return base.slice(-MAX_PQ_OPKS);
        })(),
    };
    dev.e2e = 3;
    saveUsers();
    notifyPeersOfDeviceChange(u.username);
    return res.json({
        ok: true, opks: dev.keys3.opks.length, lowWater: OPK_LOW_WATER, rotated: rotatingIdentity,
        pqOpks: dev.keys3.pqOpks?.length || 0, pq: !!dev.keys3.pqLast,
    });
});
/** GET /devices/prekeys/count — does this device need to top up? */
app.get('/devices/prekeys/count', (req, res) => {
    const ctx = callerDevice(req, res);
    if (!ctx)
        return;
    const k = ctx.dev.keys3;
    const remaining = k ? k.opks.length : 0;
    return res.json({
        remaining,
        lowWater: OPK_LOW_WATER,
        shouldTopUp: remaining < OPK_LOW_WATER,
        pqRemaining: k?.pqOpks?.length || 0,
        pq: !!k?.pqLast,
        consumed: k?.opksConsumed || 0,
        spkAgeDays: k ? Math.floor((Date.now() - k.spk.createdAt) / 86400000) : null,
    });
});
/** POST /devices/prekeys/rotate — new signed prekey, previous one kept. */
app.post('/devices/prekeys/rotate', async (req, res) => {
    const ctx = callerDevice(req, res);
    if (!ctx)
        return;
    const { u, dev } = ctx;
    if (!dev.keys3)
        return res.status(409).json({ error: 'No E2E3 keys published yet' });
    const { spk, spkSig } = req.body || {};
    if (!b64ish(spk) || !b64ish(spkSig)) {
        return res.status(400).json({ error: 'spk and spkSig are required' });
    }
    // Only the holder of ikSign's private half can produce this signature, so no
    // separate device proof is needed — a token thief can't rotate the prekey to
    // anything that verifies.
    let ok = false;
    try {
        ok = await E2E3.verifySignedPreKey(E2E3.unb64(dev.keys3.ikSign), E2E3.unb64(spk), E2E3.unb64(spkSig));
    }
    catch {
        ok = false;
    }
    if (!ok)
        return res.status(400).json({ error: 'signed prekey does not verify under the device identity' });
    // The ML-KEM last-resort key rotates with the signed prekey (optional).
    const pqLast = req.body?.pqLast;
    if (pqLast !== undefined) {
        let pqOk = false;
        try {
            pqOk = typeof pqLast?.id === 'string' && b64ish(pqLast?.pub, PQ_PUB_B64) && b64ish(pqLast?.sig, 256) &&
                await E2E3.verifyPqPreKey(E2E3.unb64(dev.keys3.ikSign), pqLast.id, E2E3.unb64(pqLast.pub), E2E3.unb64(pqLast.sig));
        }
        catch {
            pqOk = false;
        }
        if (!pqOk)
            return res.status(400).json({ error: 'pqLast does not verify under the device identity' });
        dev.keys3.pqLast = { id: pqLast.id, pub: pqLast.pub, sig: pqLast.sig };
    }
    dev.keys3.spkPrev = dev.keys3.spk;
    dev.keys3.spk = { pub: spk, sig: spkSig, createdAt: Date.now() };
    saveUsers();
    return res.json({ ok: true, graceDays: Math.round(SPK_GRACE_MS / 86400000) });
});
/**
 * GET /devices/:username/:deviceId/bundle — everything needed to start a session.
 *
 * Pops a one-time prekey, which is the one destructive read in the protocol:
 * each is handed out at most once, ever. If none remain the bundle is served
 * without one — a weaker guarantee for that first message, and the alternative
 * (refusing) is a messenger that stops working when someone is popular.
 *
 * Only TRUSTED devices are addressable, matching /devices/:username: a pending
 * device is not a session target until a trusted device approves it.
 */
app.get('/devices/:username/:deviceId/bundle', (req, res) => {
    const who = String(req.params.username || '').toLowerCase();
    const u = users.get(who);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    if (hasBlocked(who, req.auth.username.toLowerCase())) {
        return res.status(404).json({ error: 'User not found' });
    }
    const dev = findDevice(u, String(req.params.deviceId || ''));
    if (!dev || dev.status !== 'trusted')
        return res.status(404).json({ error: 'Device not found' });
    const k = dev.keys3;
    if (!k)
        return res.status(409).json({ error: 'Device has not published E2E3 keys', e2e: dev.e2e || 2 });
    const opk = k.opks.shift();
    if (opk) {
        k.opksConsumed = (k.opksConsumed || 0) + 1;
    }
    // Post-quantum: a one-time ML-KEM key if any are left, else the last-resort.
    const pqOne = k.pqOpks && k.pqOpks.length ? k.pqOpks.shift() : undefined;
    const pq = pqOne || k.pqLast;
    if (opk || pqOne)
        saveUsers();
    return res.json({
        deviceId: dev.deviceId,
        e2e: 3,
        identitySignPub: k.ikSign,
        identityDhPub: k.ikDh,
        signedPreKeyPub: k.spk.pub,
        signedPreKeySig: k.spk.sig,
        oneTimePreKeyId: opk?.id,
        oneTimePreKeyPub: opk?.pub,
        pqPreKeyId: pq?.id,
        pqPreKeyPub: pq?.pub,
        pqPreKeySig: pq?.sig,
        remaining: k.opks.length,
    });
});
app.get('/devices/me', (req, res) => {
    const me = req.auth.username;
    const u = users.get(me);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    ktSync(me);
    const devs = Array.isArray(u.devices) ? u.devices : [];
    const callerDeviceId = req.auth.deviceId;
    const out = devs.map((d) => ({
        deviceId: d.deviceId,
        label: d.label,
        status: d.status,
        addedAt: d.addedAt,
        fingerprint: fingerprintSAS(d.publicKey),
        // Approvers sign what they approve (key transparency), so they need it.
        publicKey: d.publicKey,
        ikSign: d.keys3 ? d.keys3.ikSign : undefined,
        ikDh: d.keys3 ? d.keys3.ikDh : undefined,
        pq: !!d.keys3?.pqLast,
        isThisDevice: callerDeviceId === d.deviceId,
        // Which protocol this device can receive. A sender uses E2E3 only when
        // EVERY recipient device reports 3 — mixed-mode fan-out is where messages
        // go missing.
        e2e: d.e2e || 2,
        lastActiveAt: deviceLastActive(d),
        // Flagged, never auto-revoked: the user decides.
        stale: d.status === 'trusted' && callerDeviceId !== d.deviceId &&
            Date.now() - deviceLastActive(d) > DEVICE_STALE_DAYS * 86400000,
        // Revoke event metadata — only meaningful for status=revoked; null
        // strings for other states so the client doesn't have to special-
        // case missing fields.
        revokedBy: d.revokedBy || '',
        revokedAt: typeof d.revokedAt === 'number' ? d.revokedAt : 0,
        revokedLocation: d.revokedLocation || '',
    }));
    return res.json({ username: u.username, devices: out });
});
// GET /devices/:username — trusted devices only. Peers call this to look
// up who to wrap their AES key to. Pending/revoked entries are never
// returned to peers, which is what stops a malicious actor from racing
// the approval window: a pending key isn't a wrap target until a trusted
// device flips it. Declared AFTER /devices/me so the literal "me" path
// matches its own handler instead of falling through here.
app.get('/devices/:username', (req, res) => {
    const target = (req.params.username || '').trim().toLowerCase();
    if (!target)
        return res.status(400).json({ error: 'username required' });
    const u = users.get(target);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    // Never serve a device list the public log doesn't already state.
    ktSync(target);
    const devs = Array.isArray(u.devices) ? u.devices : [];
    const trusted = devs
        .filter((d) => d.status === 'trusted')
        .map((d) => ({
        deviceId: d.deviceId,
        publicKey: d.publicKey,
        label: d.label,
        addedAt: d.addedAt,
        fingerprint: fingerprintSAS(d.publicKey),
        // Senders pick E2E3 only when EVERY recipient device reports 3.
        e2e: d.e2e || 2,
        // Public identity keys. A receiver checks a handshake's `ik` against
        // these, so a message can't claim to be from a device it isn't — and
        // the pair feeds the 30-digit safety number.
        ikSign: d.keys3 ? d.keys3.ikSign : undefined,
        ikDh: d.keys3 ? d.keys3.ikDh : undefined,
        // Publishes ML-KEM prekeys — logged, so it can't be quietly withheld.
        pq: !!d.keys3?.pqLast,
    }));
    return res.json({ username: u.username, devices: trusted });
});
const geoCache = new Map();
const GEO_CACHE_MS = 60 * 60 * 1000;
function isPrivateIp(ip) {
    if (!ip)
        return true;
    if (ip === '127.0.0.1' || ip === '::1')
        return true;
    if (ip.startsWith('::ffff:'))
        return isPrivateIp(ip.slice(7));
    if (ip.startsWith('10.'))
        return true;
    if (ip.startsWith('192.168.'))
        return true;
    if (/^172\.(1[6-9]|2\d|3[0-1])\./.test(ip))
        return true;
    if (ip.startsWith('fc') || ip.startsWith('fd') || ip.startsWith('fe80'))
        return true;
    return false;
}
function locationString(geo) {
    if (!geo)
        return '';
    return [geo.city, geo.country].filter(Boolean).join(', ');
}
async function ipGeolocation(ip) {
    if (isPrivateIp(ip))
        return null;
    const cached = geoCache.get(ip);
    if (cached && Date.now() - cached.cachedAt < GEO_CACHE_MS) {
        return { city: cached.city, country: cached.country };
    }
    return await new Promise((resolve) => {
        const url = `http://ip-api.com/json/${encodeURIComponent(ip)}?fields=status,city,country`;
        const req = http_1.default.get(url, (res) => {
            let body = '';
            res.on('data', (d) => (body += d));
            res.on('end', () => {
                try {
                    const data = JSON.parse(body);
                    if (data && data.status === 'success' && (data.city || data.country)) {
                        const out = { city: data.city || '', country: data.country || '' };
                        geoCache.set(ip, { ...out, cachedAt: Date.now() });
                        resolve(out);
                    }
                    else {
                        resolve(null);
                    }
                }
                catch {
                    resolve(null);
                }
            });
        });
        req.on('error', () => resolve(null));
        req.setTimeout(3000, () => {
            req.destroy();
            resolve(null);
        });
    });
}
function callerIp(req) {
    const fwd = req.headers['x-forwarded-for'];
    if (typeof fwd === 'string' && fwd.length > 0)
        return fwd.split(',')[0].trim();
    return req.socket?.remoteAddress || '';
}
const passwordFailures = new Map();
const BACKOFF_THRESHOLD = 5; // unrestricted up to 5 failures in window
const BACKOFF_WINDOW_MS = 10 * 60_000; // reset failure counter after 10min idle
function backoffKey(usernameLc, endpoint) {
    return `${usernameLc}::${endpoint}`;
}
function checkPasswordBackoff(usernameLc, endpoint) {
    const key = backoffKey(usernameLc, endpoint);
    const rec = passwordFailures.get(key);
    if (!rec)
        return { allowed: true, retryAfterMs: 0 };
    const now = Date.now();
    if (rec.blockedUntil > now) {
        return { allowed: false, retryAfterMs: rec.blockedUntil - now };
    }
    // Window expired — reset failure counter so a legitimate user who
    // mistyped once last month isn't penalised forever.
    if (now - rec.blockedUntil > BACKOFF_WINDOW_MS) {
        passwordFailures.delete(key);
    }
    return { allowed: true, retryAfterMs: 0 };
}
function recordPasswordFailure(usernameLc, endpoint) {
    const key = backoffKey(usernameLc, endpoint);
    const rec = passwordFailures.get(key) || { failures: 0, blockedUntil: 0 };
    rec.failures += 1;
    // Exponential backoff once we cross the threshold: 30s, 2m, 8m, 32m, ...
    if (rec.failures > BACKOFF_THRESHOLD) {
        const extra = rec.failures - BACKOFF_THRESHOLD;
        const lockSeconds = 30 * Math.pow(4, extra - 1);
        rec.blockedUntil = Date.now() + Math.min(lockSeconds, 60 * 60) * 1000;
    }
    passwordFailures.set(key, rec);
    return rec.failures;
}
function clearPasswordFailures(usernameLc, endpoint) {
    passwordFailures.delete(backoffKey(usernameLc, endpoint));
}
// Bcrypt-compare a supplied password against the user's stored hash.
// Wrapped so endpoints don't have to handle the type/length validation in
// the same `if (!ok) return 401`. Constant-failure on bad type so timing
// stays similar between "missing password" and "wrong password".
async function verifyAccountPassword(u, supplied) {
    if (typeof supplied !== 'string' || supplied.length === 0 || supplied.length > 256) {
        return false;
    }
    if (!u || typeof u.passwordHash !== 'string')
        return false;
    return bcryptjs_1.default.compare(supplied, u.passwordHash);
}
// Shared authority check: the caller's token must be bound to a device
// currently in `trusted` status. Pending or revoked devices cannot approve
// or revoke anything — that's the whole point of TOFU + out-of-band SAS
// verification.
function ensureTrustedCaller(req, res) {
    const me = req.auth.username;
    const u = users.get(me);
    if (!u) {
        res.status(404).json({ error: 'User not found' });
        return null;
    }
    const callerDeviceId = req.auth.deviceId;
    if (!callerDeviceId) {
        res.status(403).json({ error: 'Caller device not identified' });
        return null;
    }
    const callerDev = findDevice(u, callerDeviceId);
    if (!callerDev || callerDev.status !== 'trusted') {
        res.status(403).json({ error: 'Only a trusted device can perform this action' });
        return null;
    }
    return u;
}
// Promote a device to `trusted`. Works for both `pending` (the original
// approval flow) and `revoked` (the "unrevoke / restore" flow surfaced
// from the Devices UI). The caller must itself be a currently-trusted
// device so a freshly-revoked install can't simply un-revoke itself.
//
// Unrevoke specifically (revoked → trusted) ALSO requires the account
// password in the request body. Approving a pending device doesn't —
// fingerprint comparison is the auth there. The rationale: an attacker
// who briefly grabs an unlocked phone can revoke + re-trust at will
// without password gating; making unrevoke password-required closes that
// "regret-resistant lockout / re-trust" loop.
app.post('/devices/:deviceId/approve', async (req, res) => {
    const u = ensureTrustedCaller(req, res);
    if (!u)
        return;
    const targetId = req.params.deviceId;
    const target = findDevice(u, targetId);
    if (!target)
        return res.status(404).json({ error: 'Device not found' });
    if (target.status === 'trusted') {
        return res.json({ success: true, status: target.status, changed: false });
    }
    const wasRevoked = target.status === 'revoked';
    if (wasRevoked) {
        const meLcGate = req.auth.username;
        const gate = checkPasswordBackoff(meLcGate, 'unrevoke');
        if (!gate.allowed) {
            return res
                .status(429)
                .json({ error: 'Too many attempts. Try again later.', retryAfterMs: gate.retryAfterMs });
        }
        const ok = await verifyAccountPassword(u, req.body?.password);
        if (!ok) {
            recordPasswordFailure(meLcGate, 'unrevoke');
            return res.status(401).json({ error: 'Wrong password' });
        }
        clearPasswordFailures(meLcGate, 'unrevoke');
    }
    // Key transparency: the approving device signs WHAT it approves — this
    // device id and a hash of its keys. The signature goes into the public log,
    // so the addition is attributable to a real device of this account; one
    // without it is flagged to the owner. One that doesn't verify is not
    // recorded (the addition is logged unsigned and flagged) — refusing would let
    // a client bug block approvals, while an attacker simply sends none.
    const ktSig = typeof req.body?.ktSig === 'string' ? req.body.ktSig : '';
    if (ktSig) {
        const approver = findDevice(u, req.auth.deviceId || '');
        const msg = (0, kt_1.addMessage)(req.auth.username, target.deviceId, ktDevicesOf(target));
        if (approver && verifyDeviceSignature(approver.publicKey, Buffer.from(msg, 'utf8').toString('base64'), ktSig)) {
            kt?.offerSignature(req.auth.username, target.deviceId, ktDevicesOf(target), approver.deviceId, ktSig);
        }
        else {
            console.warn(`KT: approval signature for ${req.auth.username}/${target.deviceId.slice(0, 8)} did not verify — logged unsigned`);
        }
    }
    target.status = 'trusted';
    saveUsers();
    const meLc = req.auth.username;
    // Targeted at the device that just got promoted (client filters by id)
    // plus a broader list-refresh fan-out so every device's Devices UI
    // updates and chat peers know to re-wrap to the new key.
    io.to(meLc).emit('device:approved', {
        deviceId: target.deviceId,
        fingerprint: fingerprintSAS(target.publicKey),
        wasRevoked,
    });
    io.to(meLc).emit('device:list-updated', { reason: wasRevoked ? 'unrevoke' : 'approve' });
    notifyPeersOfDeviceChange(meLc);
    return res.json({ success: true, status: target.status, changed: true, wasRevoked });
});
// Mark a device as revoked. Caller's token must itself be bound to a
// trusted device. The account password is ALSO required when the target
// is currently `trusted` — that's the "phone left unlocked" gate. For a
// target that's still `pending` (a fresh registration the user is
// declining via the approval dialog) we skip the password check: a
// pending entry isn't trusted to anyone yet, so rejecting it can't lock
// the rightful owner out of any existing device.
app.post('/devices/:deviceId/revoke', async (req, res) => {
    const u = ensureTrustedCaller(req, res);
    if (!u)
        return;
    const targetId = req.params.deviceId;
    const target = findDevice(u, targetId);
    if (!target)
        return res.status(404).json({ error: 'Device not found' });
    if (target.status === 'revoked') {
        return res.json({ success: true, status: target.status, changed: false });
    }
    if (target.status === 'trusted') {
        const meLcGate = req.auth.username;
        const gate = checkPasswordBackoff(meLcGate, 'revoke');
        if (!gate.allowed) {
            return res
                .status(429)
                .json({ error: 'Too many attempts. Try again later.', retryAfterMs: gate.retryAfterMs });
        }
        const ok = await verifyAccountPassword(u, req.body?.password);
        if (!ok) {
            recordPasswordFailure(meLcGate, 'revoke');
            return res.status(401).json({ error: 'Wrong password' });
        }
        clearPasswordFailures(meLcGate, 'revoke');
    }
    // Refuse to revoke the LAST trusted device — that would lock the user
    // out of every future approve/revoke action. If the caller really wants
    // that, they can /register a new device first.
    const trustedCount = u.devices.filter((d) => d.status === 'trusted').length;
    if (target.status === 'trusted' && trustedCount <= 1) {
        return res.status(409).json({ error: 'Cannot revoke the only trusted device' });
    }
    // Capture WHO did the revoke (their device label), WHEN, and approximate
    // location from the caller's IP. Persisted on the target record so we
    // still have it when the kicked device reconnects later — the live
    // socket emit is fire-and-forget and could be missed during the brief
    // window the target was offline.
    await revokeDevices(req, u, [target]);
    return res.json({ success: true, status: target.status, changed: true });
});
/**
 * Revoke `targets` on behalf of the calling device. The caller has already
 * passed every gate (trusted caller, password). Records who/when/where on each
 * target, kills their tokens and sockets, and tells everyone once.
 */
async function revokeDevices(req, u, targets) {
    // Capture WHO did the revoke (their device label), WHEN, and approximate
    // location from the caller's IP. Persisted on the target record so we
    // still have it when the kicked device reconnects later — the live
    // socket emit is fire-and-forget and could be missed during the brief
    // window the target was offline.
    const callerDev = findDevice(u, req.auth.deviceId || '');
    const revokedByLabel = callerDev?.label || 'A trusted device';
    const revokedAt = Date.now();
    const geo = await ipGeolocation(callerIp(req));
    const revokedLocation = locationString(geo);
    for (const target of targets) {
        target.status = 'revoked';
        target.revokedBy = revokedByLabel;
        target.revokedAt = revokedAt;
        target.revokedLocation = revokedLocation;
    }
    saveUsers();
    const meLc = req.auth.username;
    for (const target of targets) {
        // Actually TERMINATE the revoked device's session: delete its bound tokens
        // and force-disconnect its live sockets. Previously revoke only flipped the
        // trust flag, so a stolen/legacy token survived — this closes that gap.
        killTokensForDevice(target.deviceId);
        io.to(meLc).emit('device:revoked', {
            deviceId: target.deviceId,
            revokedBy: revokedByLabel,
            revokedAt,
            revokedLocation,
        });
    }
    io.to(meLc).emit('device:list-updated', { reason: 'revoke' });
    notifyPeersOfDeviceChange(meLc);
}
/**
 * POST /devices/revoke-idle { password, days } — revoke every trusted device
 * (other than this one) that hasn't been used in `days` (minimum 30).
 *
 * One password prompt for the whole clean-up, same gate and backoff as a
 * single revoke. The calling device is never included, so the account can't
 * be left without a trusted device.
 */
app.post('/devices/revoke-idle', async (req, res) => {
    const u = ensureTrustedCaller(req, res);
    if (!u)
        return;
    const days = Math.max(REVOKE_IDLE_MIN_DAYS, Math.floor(Number(req.body?.days) || REVOKE_IDLE_MIN_DAYS));
    const cutoff = Date.now() - days * 86400000;
    const callerId = req.auth.deviceId;
    const targets = u.devices.filter((d) => d.status === 'trusted' && d.deviceId !== callerId && deviceLastActive(d) < cutoff);
    if (targets.length === 0)
        return res.json({ success: true, revoked: 0, labels: [] });
    const meLcGate = req.auth.username;
    const gate = checkPasswordBackoff(meLcGate, 'revoke');
    if (!gate.allowed) {
        return res.status(429).json({ error: 'Too many attempts. Try again later.', retryAfterMs: gate.retryAfterMs });
    }
    if (!(await verifyAccountPassword(u, req.body?.password))) {
        recordPasswordFailure(meLcGate, 'revoke');
        return res.status(401).json({ error: 'Wrong password' });
    }
    clearPasswordFailures(meLcGate, 'revoke');
    await revokeDevices(req, u, targets);
    return res.json({ success: true, revoked: targets.length, labels: targets.map((d) => d.label) });
});
// ─── Legacy /keys shims ───────────────────────────────────────────────────────
// Old APKs that haven't been updated still POST a single key here and GET
// one out the other side. We route both through the device model so the
// single source of truth is `u.devices`. POST behaves like a register call
// with an auto-generated deviceId; GET returns whichever trusted device's
// key we have on file first. New code should use /devices/* directly.
app.post('/keys', (req, res) => {
    const { publicKey } = req.body || {};
    if (!publicKey || typeof publicKey !== 'string') {
        return res.status(400).json({ error: 'publicKey required' });
    }
    if (publicKey.length > 4096) {
        return res.status(413).json({ error: 'publicKey too large' });
    }
    const me = req.auth.username;
    const u = users.get(me);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    if (!Array.isArray(u.devices))
        u.devices = [];
    // If we already have a trusted device with this exact key, nothing to
    // do. (Old client re-uploading the same key on every login.)
    const matching = u.devices.find((d) => d.publicKey === publicKey && d.status !== 'revoked');
    if (matching) {
        if (matching.status === 'pending') {
            // Old client doesn't understand pending state. Promote silently if
            // there's no trusted device yet (TOFU); otherwise leave pending and
            // let an authorised device approve.
            const hasTrusted = u.devices.some((d) => d.status === 'trusted');
            if (!hasTrusted) {
                matching.status = 'trusted';
                saveUsers();
            }
        }
        return res.json({ success: true, changed: false });
    }
    const hasTrusted = u.devices.some((d) => d.status === 'trusted');
    const status = hasTrusted ? 'pending' : 'trusted';
    u.devices.push({
        deviceId: `${u.id}-legacy-${crypto_1.default.randomBytes(4).toString('hex')}`,
        publicKey,
        status,
        addedAt: Date.now(),
        label: 'Legacy client',
    });
    saveUsers();
    if (status === 'pending') {
        io.to(me).emit('device:pending', {
            deviceId: u.devices[u.devices.length - 1].deviceId,
            label: 'Legacy client',
            fingerprint: fingerprintSAS(publicKey),
        });
    }
    else {
        notifyPeersOfDeviceChange(me);
    }
    return res.json({ success: true, changed: true });
});
app.get('/keys/:username', (req, res) => {
    const target = (req.params.username || '').trim().toLowerCase();
    if (!target)
        return res.status(400).json({ error: 'username required' });
    const u = users.get(target);
    if (!u)
        return res.status(404).json({ error: 'User not found' });
    const trusted = firstTrustedDevice(u);
    if (!trusted)
        return res.status(404).json({ error: 'No key registered' });
    return res.json({ username: u.username, publicKey: trusted.publicKey });
});
// Track which sockets belong to which user (multi-device aware).
const socketsByUser = new Map(); // username (lc) -> Set<socket.id>
// Subset of socketsByUser containing only the sockets whose client is
// currently in the foreground (Android MainActivity STARTED/RESUMED, web
// tab visible, etc.). Presence ("Online" vs "Last seen recently") is
// computed from THIS set, not from socketsByUser. The distinction matters
// because the Android app keeps its socket alive in the background via
// MessagingService — without this split, a backgrounded user reads as
// online forever, which is the "active even after they left the app" bug.
const foregroundedByUser = new Map();
function isUserOnline(usernameLc) {
    return (foregroundedByUser.get(usernameLc)?.size || 0) > 0;
}
// Add/remove a socket from the foregrounded set. Returns `true` if the
// user's online state flipped (newly online, or newly offline) so the
// caller can decide whether to broadcast a presence_update.
function setSocketForegrounded(usernameLc, socketId, foregrounded) {
    const before = isUserOnline(usernameLc);
    if (foregrounded) {
        let set = foregroundedByUser.get(usernameLc);
        if (!set) {
            set = new Set();
            foregroundedByUser.set(usernameLc, set);
        }
        set.add(socketId);
    }
    else {
        const set = foregroundedByUser.get(usernameLc);
        if (set) {
            set.delete(socketId);
            if (set.size === 0)
                foregroundedByUser.delete(usernameLc);
        }
    }
    return before !== isUserOnline(usernameLc);
}
// Broadcast a presence_update for `targetLc` to everyone EXCEPT users
// the target has blocked. Each socket joins a room named after its
// owner's lowercased username, so socket.io's `except(rooms)` filter
// drops blocked users from the fanout. Blocked users never receive
// real-time presence updates for the target — combined with the
// shadow-banned /presence response, their UI shows the target as
// offline-forever.
function broadcastPresenceUpdate(targetLc, online) {
    const u = users.get(targetLc);
    const blocked = Array.isArray(u?.blockedUsers) ? u.blockedUsers : [];
    const payload = {
        username: targetLc,
        online: online && statusOf(targetLc).kind !== 'offline',
        status: peerStatus(targetLc),
    };
    // Privacy → "Last Seen & Online". 'Nobody' means nobody hears the live
    // update at all; 'Contacts' narrows the fanout to people this account
    // already shares a chat with. The REST /presence path enforces the same
    // rule, so a client can't learn the truth by polling instead of listening.
    const audience = privacyOf(targetLc).lastSeen;
    if (audience === 'Nobody') {
        io.to(targetLc).emit('presence_update', payload); // own devices only
        return;
    }
    if (audience === 'Contacts') {
        const seen = new Set([targetLc]);
        for (const c of chats) {
            if (c.isGroup)
                continue;
            const parts = (Array.isArray(c.participants) ? c.participants : [])
                .map((p) => (p || '').toLowerCase());
            if (!parts.includes(targetLc))
                continue;
            for (const p of parts)
                if (p !== targetLc)
                    seen.add(p);
        }
        for (const room of seen) {
            if (blocked.includes(room))
                continue;
            io.to(room).emit('presence_update', payload);
        }
        return;
    }
    if (blocked.length > 0) {
        io.except(blocked).emit('presence_update', payload);
    }
    else {
        io.emit('presence_update', payload);
    }
}
const userBySocket = new Map(); // socket.id -> username (lc)
// Track active calls so we can notify the peer if a participant disconnects mid-call.
const activeCallsByUser = new Map(); // username (lc) -> call
// ── Username rename migration ───────────────────────────────────────────────
// username is the routing identity, stored (lowercased) across every persisted
// collection and in live socket rooms. A rename rewrites all of it atomically:
// users-map key, tokens, fcm, every chat/message/story/post field that holds a
// username, every OTHER user's block list, and the renamed user's live sockets
// (moved to the new room with their stored identity updated). Hoisted, so the
// /me/username route declared earlier can call it.
function renameStringInArray(arr, oldLc, newLc) {
    if (!Array.isArray(arr))
        return;
    for (let i = 0; i < arr.length; i++) {
        if (typeof arr[i] === 'string' && arr[i].toLowerCase() === oldLc)
            arr[i] = newLc;
    }
}
function renameField(obj, field, oldLc, newLc) {
    if (obj && typeof obj[field] === 'string' && obj[field].toLowerCase() === oldLc)
        obj[field] = newLc;
}
function renameUser(oldLc, newLc) {
    const u = users.get(oldLc);
    if (!u)
        return;
    // 1. users map (key + record field)
    u.username = newLc;
    users.delete(oldLc);
    users.set(newLc, u);
    // 2. tokens — every record pointing at the old handle (keeps tokens valid)
    for (const rec of tokens.values()) {
        if (rec.username && rec.username.toLowerCase() === oldLc)
            rec.username = newLc;
    }
    // 3. fcm push tokens (keyed by username)
    const fset = fcmTokens.get(oldLc);
    if (fset) {
        fcmTokens.set(newLc, fset);
        fcmTokens.delete(oldLc);
    }
    // 4. chats — participants / sender / recipient / creator / deletedFor / mutedBy / events
    for (const c of chats) {
        renameStringInArray(c.participants, oldLc, newLc);
        renameField(c, 'sender', oldLc, newLc);
        renameField(c, 'recipient', oldLc, newLc);
        renameField(c, 'creator', oldLc, newLc);
        renameStringInArray(c.deletedFor, oldLc, newLc);
        renameStringInArray(c.mutedBy, oldLc, newLc);
        if (Array.isArray(c.events))
            for (const ev of c.events)
                renameField(ev, 'createdBy', oldLc, newLc);
    }
    // 5. messages — sender / recipient / replyToSender / readBy / deletedFor
    for (const m of messages) {
        renameField(m, 'sender', oldLc, newLc);
        renameField(m, 'recipient', oldLc, newLc);
        renameField(m, 'replyToSender', oldLc, newLc);
        renameStringInArray(m.readBy, oldLc, newLc);
        renameStringInArray(m.deletedFor, oldLc, newLc);
    }
    // 6. stories
    for (const s of stories)
        renameField(s, 'username', oldLc, newLc);
    // 7. posts — username + the like/dislike voter arrays
    for (const p of posts) {
        renameField(p, 'username', oldLc, newLc);
        renameStringInArray(p.likes, oldLc, newLc);
        renameStringInArray(p.dislikes, oldLc, newLc);
    }
    // 8. every OTHER user's block list may reference the old handle
    for (const ou of users.values())
        renameStringInArray(ou.blockedUsers, oldLc, newLc);
    // Persist everything we touched.
    saveUsers();
    saveTokens();
    saveFcmTokens();
    saveChats();
    saveMessages();
    saveStories();
    savePosts();
    // 9. live sockets — move this user's connections to the new room + update identity
    const socketIds = socketsByUser.get(oldLc);
    if (socketIds) {
        for (const sid of socketIds) {
            const s = io.sockets.sockets.get(sid);
            if (s) {
                s.leave(oldLc);
                s.join(newLc);
                s.data.username = newLc;
            }
            userBySocket.set(sid, newLc);
        }
        socketsByUser.set(newLc, socketIds);
        socketsByUser.delete(oldLc);
    }
    const fg = foregroundedByUser.get(oldLc);
    if (fg) {
        foregroundedByUser.set(newLc, fg);
        foregroundedByUser.delete(oldLc);
    }
    const call = activeCallsByUser.get(oldLc);
    if (call) {
        activeCallsByUser.set(newLc, call);
        activeCallsByUser.delete(oldLc);
    }
    for (const cs of activeCallsByUser.values()) {
        if (cs.caller && cs.caller.toLowerCase() === oldLc)
            cs.caller = newLc;
        if (cs.callee && cs.callee.toLowerCase() === oldLc)
            cs.callee = newLc;
    }
    console.log(`✏️  Username renamed: ${oldLc} -> ${newLc}`);
}
// Per-socket rate limiter
function makeSocketRateLimiter(maxPerSec) {
    // One window per limit size: events with different limits must not share a
    // counter, or a burst of ICE candidates (200/s) used up the 10/s that offers
    // and answers get, and the next offer or answer that second was dropped
    // without a word. That left 3-person calls on "Connecting..." for good.
    return new WeakMap();
}
const sigLimiter = makeSocketRateLimiter(0);
// ── WatchTogether ─────────────────────────────────────────────────────────────
// The session engine is watch.ts (pure, unit-tested in watch.test.ts); this is
// its wiring: who may ring whom (exactly a call's rules), how to reach a user,
// and LiveKit for voice. LiveKit's server API is spoken to on loopback — the
// public hostname is for phones, and the box can always reach itself.
const LIVEKIT_API_URL = process.env.LIVEKIT_API_URL || 'http://127.0.0.1:7880';
function livekitRoomService() {
    if (!livekitReady())
        return null;
    try {
        // eslint-disable-next-line @typescript-eslint/no-var-requires
        const { RoomServiceClient } = require('livekit-server-sdk');
        return new RoomServiceClient(LIVEKIT_API_URL, LIVEKIT_API_KEY, LIVEKIT_API_SECRET);
    }
    catch {
        return null;
    }
}
const watchHub = new watch_1.WatchHub({
    now: () => Date.now(),
    toUser: (u, event, payload) => { io.to(u.toLowerCase()).emit(event, payload); },
    push: (u, p) => pushToUser(u.toLowerCase(), {
        type: 'watch_invite', sender: p.from, text: p.title, extra: { watchId: p.id },
    }),
    mayRing: (from, to) => !hasBlocked(to, from) && callAllowed(from, to),
    reachable: (u) => (socketsByUser.get(u)?.size || 0) > 0 || (fcmTokens.get(u)?.size || 0) > 0,
    livekitKick: async (room, user) => {
        const svc = livekitRoomService();
        if (svc)
            await svc.removeParticipant(room, user).catch(() => { });
    },
    livekitMute: async (room, user, muted) => {
        const svc = livekitRoomService();
        if (!svc)
            return;
        try {
            const p = await svc.getParticipant(room, user);
            for (const t of (p?.tracks || [])) {
                // TrackType.AUDIO is 0 — muting only the microphone, never video.
                if (t.type === 0 || t.type === 'AUDIO')
                    await svc.mutePublishedTrack(room, user, t.sid, muted);
            }
        }
        catch { /* they may not have joined voice yet; the app mutes itself too */ }
    },
    setTimer: (ms, fn) => {
        const t = setTimeout(fn, ms);
        t.unref?.();
        return () => clearTimeout(t);
    },
    log: (m) => console.log(m),
});
/** Voice credentials for one member of one session, or null when voice is off. */
async function watchVoice(user, id) {
    const token = await mintLivekitToken(user.toLowerCase(), (0, watch_1.liveKitRoom)(id));
    return token ? { url: LIVEKIT_URL, token } : null;
}
function rateLimitOk(socket, max) {
    const now = Date.now();
    let buckets = sigLimiter.get(socket);
    if (!buckets) {
        buckets = new Map();
        sigLimiter.set(socket, buckets);
    }
    let rec = buckets.get(max);
    if (!rec || now - rec.windowStart > 1000) {
        rec = { count: 0, windowStart: now };
        buckets.set(max, rec);
    }
    rec.count += 1;
    return rec.count <= max;
}
// Visitors tab: an open page that goes on to start the app's live connection.
io.use((socket, next) => {
    try {
        noteVisitorActivity(socket.handshake.headers, socket.handshake.address || '', '', 'socket');
    }
    catch { /* never block a socket */ }
    next();
});
// Authenticate sockets via handshake.auth.token (preferred) or query token (fallback).
io.use((socket, next) => {
    const auth = (socket.handshake.auth || {});
    // Browsers can't read the httpOnly auth cookie into auth.token — Socket.IO
    // sends cookies on the handshake, so fall back to the cookie header.
    const token = auth.token ||
        (socket.handshake.query && socket.handshake.query.token) ||
        parseCookieHeader(socket.handshake.headers.cookie, AUTH_COOKIE);
    const rec = lookupToken(token);
    if (!rec) {
        console.warn(`Socket auth rejected from ${socket.handshake.address} — token=${token ? 'present-but-invalid' : 'missing'}`);
        return next(new Error('Unauthorized'));
    }
    // The edge guard, applied here rather than at the transport: Socket.IO
    // answers /socket.io/ BEFORE Express, so the guard's middleware never sees
    // it, and only at this point is the account known. A banned address is
    // refused unless this is a different account's valid session — the same
    // rule as every HTTP request, so a shared address doesn't lock out a whole
    // network's worth of users for one scanner.
    if (!guard.allowSocket(ipFromHeaders(socket.handshake.headers || {}, socket.handshake.address || ''), rec.username)) {
        return next(new Error('blocked'));
    }
    socket.data.username = rec.username.toLowerCase();
    socket.data.userId = rec.userId;
    socket.data.tokenId = rec.tokenId;
    socket.data.token = token;
    socket.data.deviceId = rec.deviceId;
    if (rec.deviceId)
        touchDevice(rec.username, rec.deviceId);
    // ── Device key-proof: prove possession of the registered device key ──
    // The client passes {deviceId, nonce, signature, keyproof:true}. We verify
    // the signature against the device's TRUSTED public key. On success the
    // socket is marked deviceTrusted → allowed to send. A stolen token that
    // can't sign the nonce never reaches deviceTrusted.
    socket.data.deviceTrusted = false;
    const u = users.get(rec.username.toLowerCase());
    const devId = auth.deviceId || rec.deviceId;
    const dev = devId ? findDevice(u, devId) : undefined;
    const proofOk = !!(auth.keyproof && dev && dev.status === 'trusted' && auth.nonce && auth.signature &&
        consumeSocketChallenge(auth.nonce, token, devId) &&
        verifyDeviceSignature(dev.publicKey, auth.nonce, auth.signature));
    if (proofOk) {
        socket.data.deviceTrusted = true;
        dev.lastKeyProofAt = Date.now();
        rec.sessionBound = true;
        saveUsers();
    }
    // Never reject here for MISSING proof: native clients (socket.io-client-java
    // uses a static handshake auth) prove post-connect via the `device_proof`
    // event instead. Web can prove in the handshake above. Either way, an
    // unproven socket connects but is untrusted → the write guards make it
    // read-only when SOCKET_KEYPROOF_ENFORCE is on.
    next();
});
// Guard socket WRITE events on a proven device. Reads/presence remain open so
// un-upgraded clients still receive during the rollout window.
function socketTrusted(socket) {
    return socket.data.deviceTrusted === true;
}
/** The token record behind this socket, for the age-phased enforcement rule. */
function socketTokenRec(socket) {
    const secret = socket.data.token;
    return secret ? tokens.get(secret) || null : null;
}
io.on('connection', (socket) => {
    const username = socket.data.username;
    const userId = socket.data.userId;
    console.log(`Socket connected: ${username} (${userId}) as ${socket.id}`);
    // Re-assert an active remote screen-block the moment this device reconnects,
    // so a block survives an app relaunch / network blip.
    {
        const u = users.get(username);
        const dev = findDevice(u, socketDeviceId(socket.data));
        if (dev?.blockedUntil && dev.blockedUntil > Date.now()) {
            socket.emit('device:blocked', { until: dev.blockedUntil, byLabel: dev.blockedBy || 'another device' });
        }
    }
    // Enforce an active ban the moment a banned user (re)connects: tell the client
    // to show its banned screen, then drop the socket.
    {
        const ban = activeBan(username);
        if (ban) {
            socket.emit('banned', ban);
            setTimeout(() => { try {
                socket.disconnect(true);
            }
            catch { /* noop */ } }, 1500);
            return;
        }
    }
    // Post-connect device key-proof (for clients whose socket lib uses a static
    // handshake auth, e.g. socket.io-client-java — they re-prove on every
    // reconnect). Web can alternatively prove in the handshake (io.use). Both
    // set socket.data.deviceTrusted, which the write guards require when
    // SOCKET_KEYPROOF_ENFORCE is on. Fetch a fresh nonce via POST /socket/challenge.
    socket.on('device_proof', (data) => {
        try {
            const rec = lookupToken(socket.data.token);
            if (!rec)
                return;
            const u2 = users.get(username);
            const devId = (data && data.deviceId) || rec.deviceId;
            const dev = devId ? findDevice(u2, devId) : undefined;
            const ok = !!(dev && dev.status === 'trusted' && data && data.nonce && data.signature &&
                consumeSocketChallenge(data.nonce, socket.data.token, devId) &&
                verifyDeviceSignature(dev.publicKey, data.nonce, data.signature));
            if (ok) {
                socket.data.deviceTrusted = true;
                socket.data.deviceId = devId;
                dev.lastKeyProofAt = Date.now();
                rec.sessionBound = true;
                saveUsers();
                socket.emit('device_proof_ok', {});
            }
            else {
                socket.emit('device_proof_failed', {});
            }
        }
        catch { /* noop */ }
    });
    socket.join(username);
    let perUser = socketsByUser.get(username);
    if (!perUser) {
        perUser = new Set();
        socketsByUser.set(username, perUser);
    }
    perUser.add(socket.id);
    userBySocket.set(socket.id, username);
    // Let the client badge any unread support replies waiting for this user.
    try {
        const unread = unreadSupportCount(username);
        if (unread > 0)
            socket.emit('support_unread', { unread });
    }
    catch { /* noop */ }
    // Presence used to flip to online here, on raw socket connect. That
    // makes Android background reconnects (MessagingService keeps the
    // socket alive when the app is closed) appear "Active now" forever.
    // Now we only flip on app:foreground from the client — see below.
    function emitToUser(user, event, payload) {
        io.to(user.toLowerCase()).emit(event, payload);
    }
    // Privacy → "Notify my devices when opened". A client emits this on launch;
    // we relay a security alert to the SAME user's OTHER devices (socket.to
    // excludes the emitting socket) so opening the app anywhere lights up your
    // other sessions. Best-effort, rate-limited, never persisted.
    socket.on('device:opened', async (data) => {
        if (!rateLimitOk(socket, 5))
            return;
        const meDeviceId = (data && data.deviceId) || socketDeviceId(socket.data);
        const u = users.get(username);
        const isMain = !!meDeviceId && mainDeviceId(u) === meDeviceId;
        // Best-effort city/country from the emitting socket's IP.
        let location = '';
        try {
            const ip = String(socket.handshake.address || '').replace(/^::ffff:/, '');
            location = locationString(await ipGeolocation(ip));
        }
        catch { /* noop */ }
        const activity = {
            kind: 'opened',
            deviceId: String(meDeviceId).slice(0, 128),
            platform: String((data && data.platform) || '').slice(0, 32),
            label: String((data && data.label) || '').slice(0, 64),
            location,
            isMain,
            at: new Date().toISOString(),
        };
        // Live sockets (foreground / background service) get it instantly…
        socket.to(username).emit('device:activity', activity);
        // …and an FCM push wakes devices whose socket is asleep/killed. The
        // receiver suppresses the alert if the source deviceId is its own.
        pushToUser(username, {
            type: 'device_opened',
            sender: activity.label || activity.platform || 'device',
            extra: {
                deviceId: activity.deviceId,
                label: activity.label,
                platform: activity.platform,
                location: activity.location,
                isMain: String(activity.isMain),
            },
        });
    });
    // Remote screen-block: another of the account's devices asks us to block the
    // target device's screen for N minutes. Blocking the MAIN device from a
    // non-main device requires the account password and is capped at 60 min.
    socket.on('device:block', async (data) => {
        if (!rateLimitOk(socket, 10))
            return;
        const u = users.get(username);
        if (!u)
            return;
        const targetId = String((data && data.targetDeviceId) || '');
        const target = findDevice(u, targetId);
        if (!target || target.status !== 'trusted') {
            socket.emit('device:block_result', { ok: false, error: 'Device not found' });
            return;
        }
        const main = mainDeviceId(u);
        const targetIsMain = main === targetId;
        let minutes = Math.max(1, Math.floor(Number((data && data.minutes) || 0)));
        if (targetIsMain) {
            // The MAIN device is confirmed with biometrics on the caller device
            // (can't be verified server-side), so no password — but hard-cap at 1h.
            minutes = Math.min(minutes, 60);
        }
        else {
            // Any OTHER device requires the account password; up to 24h.
            const ok = await verifyAccountPassword(u, data && data.password);
            if (!ok) {
                socket.emit('device:block_result', { ok: false, error: 'Wrong password' });
                return;
            }
            minutes = Math.min(minutes, 24 * 60);
        }
        const until = Date.now() + minutes * 60_000;
        target.blockedUntil = until;
        target.blockedBy = String((data && data.byLabel) || 'another device').slice(0, 64);
        saveUsers();
        emitToDevice(username, targetId, 'device:blocked', { until, byLabel: target.blockedBy });
        socket.emit('device:block_result', { ok: true, until, minutes });
    });
    // A blocked device can lift its own block with the account password.
    socket.on('device:unblock', async (data) => {
        const u = users.get(username);
        if (!u)
            return;
        const ok = await verifyAccountPassword(u, data && data.password);
        if (!ok) {
            socket.emit('device:unblock_result', { ok: false, error: 'Wrong password' });
            return;
        }
        const myId = socketDeviceId(socket.data);
        const dev = findDevice(u, myId);
        if (dev) {
            delete dev.blockedUntil;
            delete dev.blockedBy;
            saveUsers();
        }
        emitToDevice(username, myId, 'device:unblocked', {});
        socket.emit('device:unblock_result', { ok: true });
    });
    // Save a system message and notify both participants.
    //
    // `callEvent` carries the structured call outcome. It lives in its own
    // field rather than being encoded into `text` on purpose: a field can
    // only be set here, server-side, so a user typing "Video call ended"
    // into the composer can never make their message render as a genuine
    // call record. `text` stays human-readable for older clients (web/iOS)
    // that still match on the wording.
    function saveSystemMessage(sender, recipient, text, callEvent) {
        const s = sender.toLowerCase();
        const r = recipient.toLowerCase();
        // The 1:1 chat only. Matching on "first two participants" also matched
        // GROUPS whose member list happened to start with these two people, and
        // filed the call record inside the group.
        let chat = findDirectChat(s, r);
        if (!chat) {
            chat = {
                id: newId(),
                participants: [sender, recipient],
                sender,
                recipient,
                status: 'pending',
                createdAt: new Date().toISOString(),
            };
            chats.push(chat);
            saveChats();
        }
        const newMessage = {
            id: newId(),
            sender,
            recipient,
            text,
            timestamp: new Date().toISOString(),
            chatId: chat.id,
        };
        if (callEvent)
            newMessage.callEvent = callEvent;
        messages.push(newMessage);
        saveMessages();
        emitToUser(s, 'new_message', newMessage);
        emitToUser(r, 'new_message', newMessage);
    }
    /**
     * Live location: a position update, relayed and immediately forgotten.
     *
     * NOTHING IS STORED. A live location is only meaningful while it is live, and
     * a server that kept the trail would be holding a movement history of its
     * users — the one piece of data this feature must never accumulate. A
     * recipient who is offline misses the intermediate points and gets the next
     * one when they return, which is the correct behaviour anyway.
     *
     * `text` is already end-to-end encrypted by the sender, exactly like a
     * message, so the coordinates are opaque here. The server routes it and knows
     * only who is sharing with whom, which it must know to deliver at all.
     *
     * The session itself (that sharing started, and until when) travels as an
     * ordinary encrypted message, so it survives offline and syncs across
     * devices. Only the moving part is ephemeral.
     */
    socket.on('live_location', (data) => {
        if (keyproofRequired(socketTokenRec(socket)) && !socketTrusted(socket)) {
            socket.emit('device_untrusted', { action: 'live_location' });
            return;
        }
        // Generous versus messages: a live share legitimately ticks every few
        // seconds, and several concurrent shares multiply that.
        if (!rateLimitOk(socket, 120))
            return;
        if (!data || typeof data.recipient !== 'string')
            return;
        const _ban = activeBan(username);
        if (_ban)
            return;
        const to = data.recipient.toLowerCase();
        if (!to || to === username)
            return;
        // A blocked person cannot be tracked by the blocker, in either direction.
        if (hasBlocked(username, to) || hasBlocked(to, username))
            return;
        const payload = {
            sender: username,
            recipient: to,
            sessionId: typeof data.sessionId === 'string' ? data.sessionId.slice(0, 64) : '',
            text: typeof data.text === 'string' ? data.text.slice(0, 4000) : '',
            endsAt: Number(data.endsAt) || 0,
            at: Date.now(),
        };
        if (!payload.sessionId || !payload.text)
            return;
        emitToUser(to, 'live_location', payload);
        // The sender's other devices follow along, so a live share opened on a
        // phone is visible on their desktop too.
        emitToUser(username, 'live_location', payload);
    });
    /** Sharing ended — early, or because the clock ran out. */
    socket.on('live_location_stop', (data) => {
        if (keyproofRequired(socketTokenRec(socket)) && !socketTrusted(socket)) {
            socket.emit('device_untrusted', { action: 'live_location_stop' });
            return;
        }
        if (!rateLimitOk(socket, 30))
            return;
        if (!data || typeof data.recipient !== 'string')
            return;
        const to = data.recipient.toLowerCase();
        if (!to)
            return;
        const payload = {
            sender: username,
            recipient: to,
            sessionId: typeof data.sessionId === 'string' ? data.sessionId.slice(0, 64) : '',
            at: Date.now(),
        };
        emitToUser(to, 'live_location_stop', payload);
        emitToUser(username, 'live_location_stop', payload);
    });
    socket.on('send_message', (data) => {
        // A stolen token that couldn't prove device possession is read-only.
        // Flag-gated so pre-cutover clients (no key-proof yet) keep working.
        if (keyproofRequired(socketTokenRec(socket)) && !socketTrusted(socket)) {
            socket.emit('device_untrusted', { action: 'send_message' });
            return;
        }
        if (!rateLimitOk(socket, 30)) {
            console.warn(`send_message rate-limited from ${username}`);
            return;
        }
        // Banned users can't send (and get bounced to the banned screen); muted
        // users are silently blocked from sending with a notice.
        const _ban = activeBan(username);
        if (_ban) {
            socket.emit('banned', _ban);
            return;
        }
        const _mute = activeMute(username);
        if (_mute) {
            socket.emit('muted', _mute);
            return;
        }
        // ── SECRET 1:1 message ──
        // Addressed by chatId like a group so it stays in its own thread, but it
        // keeps sender/recipient so read receipts, typing and calls behave exactly
        // as they do in an ordinary chat.
        if (data && typeof data.chatId === 'string' && data.chatId && typeof data.text === 'string') {
            const sc = chats.find((c) => c.id === data.chatId && !c.isGroup && c.secret);
            if (sc) {
                const sender = username;
                const parts = (sc.participants || []).map((p) => (p || '').toLowerCase());
                if (!parts.includes(sender))
                    return;
                if (sc.status !== 'accepted')
                    return;
                const other = parts.find((p) => p !== sender) || sender;
                const text = data.text.slice(0, MAX_MSG_TEXT);
                if (!text.trim())
                    return;
                const msg = {
                    id: newId(),
                    sender,
                    recipient: other,
                    chatId: sc.id,
                    text,
                    timestamp: new Date().toISOString(),
                    read: false,
                };
                messages.push(msg);
                saveMessages();
                for (const p of parts)
                    io.to(p).emit('new_message', msg);
                if (!isChatMutedBy(sc.id, other)) {
                    pushToUser(other, { type: 'message', sender: users.get(sender)?.name || sender, text });
                }
                return;
            }
        }
        // ── GROUP message: addressed by chatId, fanned out to every member ──
        if (data && typeof data.chatId === 'string' && data.chatId && typeof data.text === 'string') {
            const group = chats.find((c) => c.id === data.chatId && c.isGroup);
            if (group) {
                const sender = username;
                if (!Array.isArray(group.participants) ||
                    !group.participants.some((p) => (p || '').toLowerCase() === sender)) {
                    console.warn(`send_message (group) rejected: ${sender} not in ${data.chatId}`);
                    return;
                }
                // Channels are owner-broadcast: only the creator may post.
                if (group.isChannel && (group.creator || '').toLowerCase() !== sender) {
                    console.warn(`send_message (channel) rejected: ${sender} is not the owner of ${data.chatId}`);
                    return;
                }
                const gtext = data.text.slice(0, MAX_MSG_TEXT);
                if (!gtext.trim())
                    return;
                // Muted by a senior, moderator, admin or the owner.
                if (isSilenced(group, sender)) {
                    socket.emit('send_rejected', { chatId: group.id, reason: 'muted' });
                    return;
                }
                // Permissions page: "Who can send messages" and slow mode. The owner
                // is exempt from both. Rejections are reported so the sender's app
                // can take back its optimistic bubble and say why.
                if (!group.isChannel && !isGroupOwner(group, sender)) {
                    if (group.sendPermission === 'owner') {
                        socket.emit('send_rejected', { chatId: group.id, reason: 'owner_only' });
                        return;
                    }
                    const slow = typeof group.slowModeSeconds === 'number' ? group.slowModeSeconds : 0;
                    if (slow > 0) {
                        const key = `${group.id}:${sender}`;
                        const wait = (slowModeLastSend.get(key) || 0) + slow * 1000 - Date.now();
                        if (wait > 0) {
                            socket.emit('send_rejected', { chatId: group.id, reason: 'slow_mode', retryInMs: wait });
                            return;
                        }
                        slowModeLastSend.set(key, Date.now());
                    }
                }
                const gMsg = {
                    id: newId(),
                    sender,
                    chatId: group.id,
                    text: gtext,
                    timestamp: new Date().toISOString(),
                    // Per-member read tracking (usernames, lowercased). Members add
                    // themselves via mark_read{chatId}; clients render reader avatars
                    // and flip to "Read" once everyone (besides the sender) is present.
                    readBy: [],
                };
                if (typeof data.replyToId === 'string' && data.replyToId.length <= 64)
                    gMsg.replyToId = data.replyToId;
                if (typeof data.replyToSender === 'string')
                    gMsg.replyToSender = data.replyToSender.slice(0, 64);
                // Cap matches `text` (MAX_MSG_TEXT): the quote may be an E2E-encrypted blob,
                // which is far longer than the ~200-char plaintext preview it holds.
                if (typeof data.replyToText === 'string')
                    gMsg.replyToText = data.replyToText.slice(0, MAX_MSG_TEXT);
                // Tagged members (client-detected "@username" tokens, sent alongside
                // the — possibly E2E-encrypted — text since the server can't read
                // group message bodies itself to find them). Only real members count.
                const participantsLc = new Set((group.participants || []).map((p) => (p || '').toLowerCase()));
                const mentioned = new Set((Array.isArray(data.mentions) ? data.mentions.slice(0, 20) : [])
                    .filter((m) => typeof m === 'string')
                    .map((m) => m.trim().toLowerCase())
                    .filter((m) => participantsLc.has(m)));
                if (mentioned.size > 0)
                    gMsg.mentions = Array.from(mentioned);
                // Private reply: one other member of this (non-channel) group.
                if (typeof data.privateTo === 'string' && !group.isChannel) {
                    const to = data.privateTo.trim().toLowerCase();
                    if (!participantsLc.has(to) || to === sender) {
                        socket.emit('send_rejected', { chatId: group.id, reason: 'private_target' });
                        return;
                    }
                    gMsg.privateTo = to;
                    delete gMsg.mentions;
                }
                messages.push(gMsg);
                saveMessages();
                if (Array.isArray(group.deletedFor) && group.deletedFor.length > 0) {
                    group.deletedFor = [];
                    saveChats();
                }
                const silent = group.isChannel === true && group.silentPosts === true;
                for (const plc of groupAudience(group, gMsg)) {
                    emitToUser(plc, 'new_message', gMsg);
                    if (silent || plc === sender)
                        continue;
                    const isMentioned = mentioned.has(plc);
                    // A direct @mention breaks through mute — tagging someone by name
                    // is meaningless if it can be silenced the same as everything else.
                    if (isMentioned || !isChatMutedBy(group.id, plc)) {
                        // chatId lets the phone apply this group's own notification
                        // settings (previews, quiet hours, @mention alerts).
                        const extra = { chatId: group.id, groupName: group.name || '' };
                        if (isMentioned)
                            extra.mention = 'true';
                        const pushPayload = { type: 'message', sender, text: gtext, extra };
                        pushToUser(plc, pushPayload);
                    }
                }
                return;
            }
        }
        if (!data || typeof data.recipient !== 'string' || typeof data.text !== 'string') {
            console.warn(`send_message rejected (bad payload) from ${username}:`, data);
            return;
        }
        const text = data.text.slice(0, MAX_MSG_TEXT);
        if (!text.trim()) {
            console.warn(`send_message rejected (empty text) from ${username}`);
            return;
        }
        const recipient = data.recipient.trim();
        const sender = username; // ignore client-supplied sender; use socket identity
        const recipientLc = recipient.toLowerCase();
        const toBot = bots.isBot(recipientLc);
        // Writing to a bot you blocked (e.g. /start after /block) restarts it.
        if (toBot && hasBlocked(sender, recipientLc)) {
            const me = users.get(sender);
            me.blockedUsers = me.blockedUsers.filter((x) => x !== recipientLc);
            saveUsers();
            emitToUser(sender, 'bot_unblocked', { username: recipientLc });
        }
        // Block enforcement (shadow ban): if the recipient has blocked the
        // sender, the server drops the message silently. The sender's local
        // optimistic copy stays in the "Queued" state forever because we
        // never echo `new_message` back. Nothing is persisted, nothing is
        // pushed via FCM. The sender doesn't know they're blocked.
        if (hasBlocked(recipientLc, sender)) {
            console.log(`send_message dropped (blocked): ${sender} -> ${recipientLc}`);
            return;
        }
        // Optional reply context — sender's client passed { replyToId, replyToSender, replyToText }
        // when this message is a reply to another. Validate type/length; silently drop bad fields.
        const replyToId = typeof data.replyToId === 'string' && data.replyToId.length <= 64 ? data.replyToId : null;
        const replyToSender = typeof data.replyToSender === 'string' ? data.replyToSender.slice(0, 64) : null;
        // Cap matches `text` (MAX_MSG_TEXT): the quote may be an E2E-encrypted blob, which
        // is far longer than the ~200-char plaintext preview it actually holds.
        const replyToText = typeof data.replyToText === 'string' ? data.replyToText.slice(0, MAX_MSG_TEXT) : null;
        console.log(`send_message ${sender} -> ${recipientLc}: ${text.slice(0, 80)}${replyToId ? ` (reply to ${replyToId})` : ''}`);
        // AIS crypto sentinel: the envelope's wrap-map is addressing, not content,
        // so checking who a message is addressed TO reveals a ghost recipient
        // without revealing anything about what was said.
        {
            const known = new Set();
            const senderOwn = new Set();
            for (const who of [sender, recipientLc]) {
                const acct = users.get(who);
                if (acct && Array.isArray(acct.devices)) {
                    for (const d of acct.devices) {
                        if (!d || !d.deviceId)
                            continue;
                        known.add(d.deviceId);
                        if (who === sender)
                            senderOwn.add(d.deviceId);
                    }
                }
            }
            AIS.inspectEnvelope(text, sender, recipientLc, known, senderOwn);
        }
        // The 1:1 chat only — never a group or a secret chat. Matching on "first
        // two participants" used to match a GROUP whose member list began with
        // these two people: the message was filed inside the group, no request
        // was created, and a paid request was never charged.
        let chat = findDirectChat(sender, recipientLc);
        if (!chat) {
            // Paid messages: the recipient charges for requests. The sender's client
            // names the fee it agreed to (payFee); anything else — no consent, a
            // stale amount, not enough Sparks — is refused before anything is stored.
            const fee = toBot ? 0 : messageFeeFor(sender, recipientLc);
            let paidFee = 0;
            if (fee > 0) {
                const agreed = Math.floor(Number(data.payFee));
                if (agreed !== fee || !sparks.payMessageFee(sender, recipientLc, fee)) {
                    socket.emit('paid_message_required', {
                        to: recipientLc, fee, balance: sparks.balance(sender),
                        reason: agreed !== fee ? 'confirm' : 'insufficient',
                    });
                    return;
                }
                paidFee = fee;
                emitToUser(sender, 'sparks_balance', { balance: sparks.balance(sender) });
                emitToUser(recipientLc, 'sparks_balance', { balance: sparks.balance(recipientLc) });
            }
            chat = {
                id: newId(),
                participants: [sender, recipient],
                sender,
                recipient,
                // A chat with a bot is never a message request: you opened it.
                status: toBot ? 'accepted' : 'pending',
                createdAt: new Date().toISOString(),
            };
            if (paidFee)
                chat.paidFee = paidFee;
            chats.push(chat);
            saveChats();
        }
        else if (Array.isArray(chat.deletedFor) && chat.deletedFor.length > 0) {
            // Sending or receiving a fresh message un-hides the chat for both
            // participants — old messages stay tagged in `deletedFor` so they
            // remain wiped from view, but the row itself reappears so the new
            // message has somewhere to land. Without this, a one-sided delete
            // would silently swallow the next message from the other party.
            const before = chat.deletedFor.length;
            chat.deletedFor = chat.deletedFor.filter((u) => u !== sender && u !== recipientLc);
            if (chat.deletedFor.length !== before)
                saveChats();
        }
        const newMessage = {
            id: newId(),
            sender,
            recipient,
            text,
            timestamp: new Date().toISOString(),
            chatId: chat.id,
        };
        if (replyToId)
            newMessage.replyToId = replyToId;
        if (replyToSender)
            newMessage.replyToSender = replyToSender;
        if (replyToText)
            newMessage.replyToText = replyToText;
        messages.push(newMessage);
        saveMessages();
        // Emit only to participants — sender's other devices and recipient.
        emitToUser(sender, 'new_message', newMessage);
        if (recipientLc !== sender)
            emitToUser(recipientLc, 'new_message', newMessage);
        // A bot reads what it is sent: chats with bots are plaintext by design
        // (apps say so in the chat). An older app may still encrypt — the bot
        // can't read that, so say so instead of answering nonsense.
        if (toBot) {
            if (/^\[E2E\d?\]/.test(text)) {
                deliverFromBot(recipientLc, sender, { text: 'Please update Alline to talk to bots — this app version encrypts messages, and bots can only read plain ones.', buttons: [], image: null });
            }
            else {
                bots.onMessage(sender, recipientLc, text);
            }
            return;
        }
        // FCM push to the recipient's offline devices. The socket.io emit above already
        // covers connected sockets; this catches phones whose app has been killed.
        //
        // Privacy → "Silence unknown senders": a chat still in `pending` means the
        // recipient has never accepted this person, so suppress the push entirely.
        // Enforced here rather than client-side so it holds even on an out-of-date
        // client — and so the message still arrives and appears in Requests; only
        // the interruption is withheld.
        const unknownSender = chat.status === 'pending' && (chat.sender || '').toLowerCase() === sender;
        const silenced = unknownSender && privacyOf(recipientLc).silenceUnknown;
        if (recipientLc !== sender && !isChatMutedBy(chat.id, recipientLc) && !silenced) {
            pushToUser(recipientLc, { type: 'message', sender, text });
        }
    });
    socket.on('edit_message', (data) => {
        if (!rateLimitOk(socket, 10))
            return;
        if (!data || typeof data.messageId !== 'string' || typeof data.text !== 'string')
            return;
        const newText = data.text.slice(0, MAX_MSG_TEXT).trim();
        if (!newText)
            return;
        const m = messages.find(x => x.id === data.messageId);
        if (!m)
            return;
        if (!m.sender || m.sender.toLowerCase() !== username)
            return; // only your own
        if (m.isDeleted)
            return;
        m.text = newText;
        m.isEdited = true;
        m.editedAt = new Date().toISOString();
        saveMessages();
        const senderLc = (m.sender || '').toLowerCase();
        const payload = { id: m.id, text: newText, isEdited: true };
        const grp = m.chatId ? chats.find((c) => c.id === m.chatId && c.isGroup) : null;
        if (grp) {
            for (const p of groupAudience(grp, m))
                emitToUser(p, 'message_edited', payload);
        }
        else {
            const peerLc = (m.recipient || '').toLowerCase();
            emitToUser(senderLc, 'message_edited', payload);
            if (peerLc && peerLc !== senderLc)
                emitToUser(peerLc, 'message_edited', payload);
        }
    });
    // A timed chat is on this person's screen: start its messages' clocks
    // (startDisappearingClocks). Sent whatever the read-receipt setting is.
    socket.on('disappear_seen', (data) => {
        if (!rateLimitOk(socket, 30))
            return;
        if (!data)
            return;
        let chat = null;
        if (typeof data.chatId === 'string' && data.chatId)
            chat = chats.find((c) => c.id === data.chatId);
        else if (typeof data.peer === 'string' && data.peer)
            chat = findDirectChat(username, data.peer.toLowerCase());
        if (!chat || !(chat.participants || []).some((p) => (p || '').toLowerCase() === username))
            return;
        if (startDisappearingClocks(chat, username, new Date().toISOString()))
            saveMessages();
    });
    socket.on('mark_read', (data) => {
        if (!rateLimitOk(socket, 30))
            return;
        // Older clients and iOS only send this: let it start timers too.
        try {
            const c = data && typeof data.chatId === 'string' && data.chatId
                ? chats.find((x) => x.id === data.chatId)
                : data && typeof data.peer === 'string' ? findDirectChat(username, data.peer.toLowerCase()) : null;
            if (c && (c.participants || []).some((p) => (p || '').toLowerCase() === username) &&
                startDisappearingClocks(c, username, new Date().toISOString()))
                saveMessages();
        }
        catch (e) {
            console.error('disappearing clock on mark_read failed', e);
        }
        // ── GROUP read: mark every group message NOT sent by me as read by me,
        //    then tell the whole group who read (so senders see reader avatars /
        //    "Read"). Addressed by chatId; 1:1 uses `peer` below.
        if (data && typeof data.chatId === 'string' && data.chatId) {
            const group = chats.find((c) => c.id === data.chatId && c.isGroup);
            if (!group || !Array.isArray(group.participants) ||
                !group.participants.some((p) => (p || '').toLowerCase() === username)) {
                return;
            }
            const nowIso = new Date().toISOString();
            const readIds = [];
            if (incognitoOn(username))
                return;
            for (const m of messages) {
                if (m.chatId === data.chatId && m.sender &&
                    m.sender.toLowerCase() !== username && !m.isDeleted && msgVisibleTo(m, username)) {
                    if (!Array.isArray(m.readBy))
                        m.readBy = [];
                    if (!m.readBy.some((u) => (u || '').toLowerCase() === username)) {
                        m.readBy.push(username);
                        m.readAt = nowIso;
                        readIds.push(m.id);
                    }
                }
            }
            if (readIds.length > 0) {
                saveMessages();
                const payload = { chatId: data.chatId, reader: username, ids: readIds, readAt: nowIso };
                for (const p of group.participants) {
                    emitToUser((p || '').toLowerCase(), 'group_messages_read', payload);
                }
            }
            return;
        }
        if (!data || typeof data.peer !== 'string')
            return;
        const peer = data.peer.toLowerCase();
        if (!peer || peer === username)
            return;
        const nowIso = new Date().toISOString();
        const readIds = [];
        for (const m of messages) {
            if (m.sender && m.recipient &&
                m.sender.toLowerCase() === peer &&
                m.recipient.toLowerCase() === username &&
                !m.readAt &&
                !m.isDeleted) {
                m.readAt = nowIso;
                readIds.push(m.id);
            }
        }
        if (readIds.length > 0) {
            saveMessages();
            // Notify the original sender (peer) that their messages have been read,
            // and the reader's own other devices for consistency.
            const payload = { reader: username, ids: readIds, readAt: nowIso };
            // Privacy → "Read Receipts", enforced RECIPROCALLY (the WhatsApp rule):
            // if I don't send receipts to you, I don't get to see yours either.
            // Withholding while still collecting would be a one-way mirror, so the
            // check runs on both directions before the sender is told anything.
            //
            // Incognito texting (Plus) is the one deliberate exception, and it is
            // what a subscriber pays for: their own reads are never sent, and they
            // still see the receipts of people who chose to share them.
            const iSend = canSee(username, peer, 'readReceipts') && !incognitoOn(username);
            const theySend = canSee(peer, username, 'readReceipts') || incognitoOn(peer);
            if (iSend && theySend)
                emitToUser(peer, 'messages_read', payload);
            // Own devices always sync — that's this account's own read state, not
            // a disclosure to anyone else.
            if (peer !== username)
                emitToUser(username, 'messages_read', payload);
        }
    });
    // scope 'me'       — hide it for the caller only (any message they can see).
    // scope 'everyone' — gone for every participant: your own message; in a 1:1
    //                    the other person's too; in a group anyone's, for an
    //                    owner / admin / moderator who outranks its sender.
    //                    The message is erased outright, not left behind as a
    //                    "this message was deleted" stub.
    // No scope (older clients) = 'everyone', own messages only, as before.
    socket.on('delete_message', (data) => {
        if (!rateLimitOk(socket, 10))
            return;
        if (!data || typeof data.messageId !== 'string')
            return;
        const idx = messages.findIndex(x => x.id === data.messageId);
        if (idx < 0)
            return;
        const m = messages[idx];
        if (m.isComment)
            return; // comments have their own delete path
        const senderLc = (m.sender || '').toLowerCase();
        const mine = senderLc === username;
        const grp = m.chatId ? chats.find((c) => c.id === m.chatId && c.isGroup) : null;
        const secret = !grp && m.chatId ? chats.find((c) => c.id === m.chatId && !c.isGroup && c.secret) : null;
        // Can the caller see this message at all?
        let canSee;
        if (grp) {
            canSee = Array.isArray(grp.participants) &&
                grp.participants.some((p) => (p || '').toLowerCase() === username) && msgVisibleTo(m, username);
        }
        else if (secret) {
            canSee = (secret.participants || []).some((p) => (p || '').toLowerCase() === username);
        }
        else {
            canSee = mine || (m.recipient || '').toLowerCase() === username;
        }
        if (!canSee)
            return;
        const scope = data.scope === 'me' ? 'me' : 'everyone';
        if (scope === 'me') {
            if (!Array.isArray(m.deletedFor))
                m.deletedFor = [];
            if (!m.deletedFor.includes(username))
                m.deletedFor.push(username);
            saveMessages();
            emitToUser(username, 'message_deleted', { id: m.id, scope: 'me' });
            return;
        }
        let allowed = mine;
        if (!allowed && data.scope === 'everyone') {
            if (grp) {
                const role = groupRoleOf(grp, username);
                allowed = !grp.isChannel && (role === 'owner' || role === 'admin' || role === 'moderator') &&
                    moderationError(grp, username, senderLc, 'remove') === null;
            }
            else {
                allowed = true; // 1:1 (or secret chat): either person may erase it for both
            }
        }
        if (!allowed)
            return;
        // Who hears about it, worked out before the message is gone.
        const audience = grp
            ? groupAudience(grp, m)
            : secret
                ? (secret.participants || []).map((p) => (p || '').toLowerCase())
                : Array.from(new Set([senderLc, (m.recipient || '').toLowerCase()].filter(Boolean)));
        messages.splice(idx, 1);
        saveMessages();
        const payload = { id: m.id, erased: true };
        if (grp && grp.pinnedMessageId === m.id) {
            delete grp.pinnedMessageId;
            saveChats();
            for (const p of grp.participants) {
                emitToUser((p || '').toLowerCase(), 'message_pinned', { chatId: grp.id, messageId: null, by: username });
            }
        }
        for (const p of audience)
            emitToUser(p, 'message_deleted', payload);
    });
    // ── Message reactions (basic) ─────────────────────────────────────────────
    // One emoji reaction per user per message; emoji '' clears it. Reactions are
    // plaintext metadata (not E2E), like read receipts. Stored on the message as
    // m.reactions = { '<emoji>': [username, ...] }. Whitelisted emoji set.
    socket.on('react_message', (data) => {
        if (!rateLimitOk(socket, 20))
            return;
        if (!data || typeof data.messageId !== 'string')
            return;
        // Any single emoji is allowed (empty string clears). Length-capped, and
        // must contain a pictographic char so it can't be used to stash text.
        let emoji = typeof data.emoji === 'string' ? data.emoji.trim() : '';
        if (emoji.length > 24 || (emoji && !/\p{Extended_Pictographic}/u.test(emoji)))
            emoji = '';
        const m = messages.find(x => x.id === data.messageId);
        if (!m || m.isDeleted)
            return;
        // ── Reaction on a channel-post comment (channelId/postId, no chatId) ──
        if (m.isComment) {
            const ch = chats.find((c) => c.id === m.channelId && c.isGroup && c.isChannel);
            if (!ch)
                return;
            const isMember = Array.isArray(ch.participants) &&
                ch.participants.some((p) => (p || '').toLowerCase() === username);
            if (!isMember && ch.visibility !== 'public')
                return; // private channel: members only
            if (!m.reactions || typeof m.reactions !== 'object')
                m.reactions = {};
            for (const k of Object.keys(m.reactions)) {
                m.reactions[k] = (m.reactions[k] || []).filter((u) => (u || '').toLowerCase() !== username);
                if (m.reactions[k].length === 0)
                    delete m.reactions[k];
            }
            if (emoji) {
                if (!Array.isArray(m.reactions[emoji]))
                    m.reactions[emoji] = [];
                m.reactions[emoji].push(username);
            }
            saveMessages();
            const cpayload = { id: m.id, channelId: m.channelId, postId: m.postId, reactions: m.reactions };
            const recips = new Set((ch.participants || []).map((p) => (p || '').toLowerCase()));
            recips.add(username); // public commenter may not be a member
            for (const r of recips)
                emitToUser(r, 'message_reaction', cpayload);
            return;
        }
        // Caller must be a participant of this message's conversation.
        const grp = m.chatId ? chats.find((c) => c.id === m.chatId && c.isGroup) : null;
        if (grp) {
            if (!Array.isArray(grp.participants) ||
                !grp.participants.some((p) => (p || '').toLowerCase() === username))
                return;
            if (!msgVisibleTo(m, username))
                return;
            // Channels can restrict who-may-react and to which emoji (owner setting).
            if (grp.isChannel) {
                if (grp.reactionsOn === false)
                    return;
                if (emoji && Array.isArray(grp.reactionSet) && grp.reactionSet.length &&
                    !grp.reactionSet.includes(emoji))
                    return;
            }
        }
        else {
            const s = (m.sender || '').toLowerCase();
            const r = (m.recipient || '').toLowerCase();
            if (username !== s && username !== r)
                return;
        }
        if (!m.reactions || typeof m.reactions !== 'object')
            m.reactions = {};
        // One reaction per user: drop me from every emoji first.
        for (const k of Object.keys(m.reactions)) {
            m.reactions[k] = (m.reactions[k] || []).filter((u) => (u || '').toLowerCase() !== username);
            if (m.reactions[k].length === 0)
                delete m.reactions[k];
        }
        if (emoji) {
            if (!Array.isArray(m.reactions[emoji]))
                m.reactions[emoji] = [];
            m.reactions[emoji].push(username);
        }
        saveMessages();
        const payload = { id: m.id, chatId: m.chatId || null, reactions: m.reactions };
        const senderLc = (m.sender || '').toLowerCase();
        if (grp) {
            for (const p of groupAudience(grp, m))
                emitToUser(p, 'message_reaction', payload);
            // Tell the author someone reacted (group chats; their phone decides via
            // the group's "Reaction alerts" switch whether to show it).
            if (emoji && !grp.isChannel && senderLc && senderLc !== username && senderLc !== 'system' &&
                !isChatMutedBy(grp.id, senderLc)) {
                pushToUser(senderLc, {
                    type: 'event',
                    sender: users.get(username)?.name || username,
                    text: `Reacted ${emoji} to your message in ${grp.name || 'the group'}`,
                    extra: { kind: 'reaction', chatId: grp.id },
                });
            }
        }
        else {
            const peerLc = (m.recipient || '').toLowerCase();
            emitToUser(senderLc, 'message_reaction', payload);
            if (peerLc && peerLc !== senderLc)
                emitToUser(peerLc, 'message_reaction', payload);
        }
    });
    // ─── Pinned message (groups) ──────────────────────────────────────────
    // One pinned message per group; messageId null unpins. Anyone may pin
    // unless the owner turned on "Only admins can pin".
    socket.on('pin_message', (data) => {
        if (!rateLimitOk(socket, 20))
            return;
        if (!data || typeof data.chatId !== 'string')
            return;
        const g = chats.find((c) => c.id === data.chatId && c.isGroup);
        if (!g || !Array.isArray(g.participants) ||
            !g.participants.some((p) => (p || '').toLowerCase() === username))
            return;
        const owner = isGroupOwner(g, username);
        if ((g.onlyOwnerPins === true || g.isChannel) && !owner) {
            socket.emit('send_rejected', { chatId: g.id, reason: 'pin_owner_only' });
            return;
        }
        if (typeof data.messageId === 'string' && data.messageId) {
            const m = messages.find((x) => x.id === data.messageId && x.chatId === g.id && !x.isDeleted);
            if (!m || m.privateTo)
                return;
            g.pinnedMessageId = m.id;
        }
        else {
            delete g.pinnedMessageId;
        }
        saveChats();
        for (const p of g.participants) {
            emitToUser((p || '').toLowerCase(), 'message_pinned', {
                chatId: g.id, messageId: g.pinnedMessageId || null, by: username,
            });
        }
    });
    // ─── Polls (channels + public groups; server tallies votes) ───────────
    socket.on('create_poll', (data) => {
        if (keyproofRequired(socketTokenRec(socket)) && !socketTrusted(socket)) {
            socket.emit('device_untrusted', { action: 'create_poll' });
            return;
        }
        if (!rateLimitOk(socket, 10))
            return;
        if (!data || typeof data.chatId !== 'string')
            return;
        const question = typeof data.question === 'string' ? data.question.trim().slice(0, 300) : '';
        const options = (Array.isArray(data.options) ? data.options : [])
            .map((o) => (typeof o === 'string' ? o.trim().slice(0, 100) : ''))
            .filter((o) => o.length > 0)
            .slice(0, 10);
        if (!question || options.length < 2)
            return;
        const group = chats.find((c) => c.id === data.chatId && c.isGroup);
        if (!group)
            return;
        const sender = username;
        if (!Array.isArray(group.participants) ||
            !group.participants.some((p) => (p || '').toLowerCase() === sender))
            return;
        // Polls only in plaintext spaces (the server must read them to tally).
        const plaintext = group.isChannel === true || group.visibility === 'public';
        if (!plaintext)
            return;
        // Channels are owner-broadcast.
        if (group.isChannel && (group.creator || '').toLowerCase() !== sender)
            return;
        // Quiz mode: exactly one correct option, single-choice, one-shot answers.
        const quiz = data.quiz === true;
        let correct = -1;
        if (quiz) {
            correct = Number.isInteger(data.correct) ? data.correct : -1;
            if (correct < 0 || correct >= options.length)
                return; // quiz needs a valid answer
        }
        // Optional image (same-origin upload path or absolute URL).
        const image = typeof data.image === 'string' && data.image.length < 1000 &&
            (data.image.startsWith('/') || /^https?:\/\//i.test(data.image)) ? data.image : '';
        const pollMsg = {
            id: newId(),
            sender,
            chatId: group.id,
            text: '[POLL] ' + question,
            timestamp: new Date().toISOString(),
            readBy: [],
            poll: {
                question,
                multiple: quiz ? false : data.multiple === true,
                quiz,
                correct: quiz ? correct : -1,
                image: image || null,
                options: options.map((t) => ({ text: t, votes: [] })),
            },
        };
        messages.push(pollMsg);
        saveMessages();
        if (Array.isArray(group.deletedFor) && group.deletedFor.length > 0) {
            group.deletedFor = [];
            saveChats();
        }
        for (const p of group.participants) {
            const plc = (p || '').toLowerCase();
            emitToUser(plc, 'new_message', pollMsg);
            if (plc !== sender && !isChatMutedBy(group.id, plc)) {
                pushToUser(plc, { type: 'message', sender, text: '📊 ' + question });
            }
        }
    });
    socket.on('vote_poll', (data) => {
        if (!rateLimitOk(socket, 30))
            return;
        if (!data || typeof data.messageId !== 'string' || typeof data.optionIndex !== 'number')
            return;
        const m = messages.find(x => x.id === data.messageId);
        if (!m || !m.poll || !Array.isArray(m.poll.options))
            return;
        const group = m.chatId ? chats.find((c) => c.id === m.chatId && c.isGroup) : null;
        if (!group)
            return;
        if (!Array.isArray(group.participants) ||
            !group.participants.some((p) => (p || '').toLowerCase() === username))
            return;
        const idx = data.optionIndex | 0;
        if (idx < 0 || idx >= m.poll.options.length)
            return;
        const opts = m.poll.options;
        const mine = (opts[idx].votes || []).some((u) => (u || '').toLowerCase() === username);
        if (m.poll.quiz) {
            // Quiz: one shot — once you've answered you can't change it.
            const answered = opts.some((o) => (o.votes || []).some((u) => (u || '').toLowerCase() === username));
            if (answered)
                return;
            opts[idx].votes.push(username);
        }
        else if (m.poll.multiple) {
            if (mine)
                opts[idx].votes = opts[idx].votes.filter((u) => (u || '').toLowerCase() !== username);
            else
                opts[idx].votes.push(username);
        }
        else {
            // Single choice: clear my vote everywhere, then set it (tapping my own = un-vote).
            for (const o of opts)
                o.votes = (o.votes || []).filter((u) => (u || '').toLowerCase() !== username);
            if (!mine)
                opts[idx].votes.push(username);
        }
        saveMessages();
        const payload = { messageId: m.id, chatId: m.chatId || null, poll: m.poll };
        for (const p of group.participants)
            emitToUser((p || '').toLowerCase(), 'poll_updated', payload);
    });
    // ─── Channel post views ───────────────────────────────────────────────
    // A subscriber reports the posts they've seen; we count unique viewers per
    // post and broadcast just the COUNTS (never who) to the channel.
    socket.on('view_posts', (data) => {
        if (!rateLimitOk(socket, 30))
            return;
        if (!data || typeof data.chatId !== 'string' || !Array.isArray(data.messageIds))
            return;
        const group = chats.find((c) => c.id === data.chatId && c.isGroup);
        if (!group || !group.isChannel)
            return; // views are a channel feature
        if (!Array.isArray(group.participants) ||
            !group.participants.some((p) => (p || '').toLowerCase() === username))
            return;
        const ids = new Set(data.messageIds.filter((x) => typeof x === 'string').slice(0, 500));
        const counts = {};
        let changed = false;
        for (const m of messages) {
            if (m.chatId !== group.id || !ids.has(m.id))
                continue;
            if (!Array.isArray(m.viewedBy))
                m.viewedBy = [];
            if (!m.viewedBy.some((u) => (u || '').toLowerCase() === username)) {
                m.viewedBy.push(username);
                counts[m.id] = m.viewedBy.length;
                changed = true;
            }
        }
        if (changed) {
            saveMessages();
            const payload = { chatId: group.id, counts };
            for (const p of group.participants)
                emitToUser((p || '').toLowerCase(), 'posts_viewed', payload);
        }
    });
    // ─── Channel posting settings (owner-only) ─────────────────────────────
    // The composer's gear popover edits these: which reactions subscribers may
    // use, whether comments are open, signed posts, silent broadcasts. We persist
    // and fan the new settings out so every subscriber's client enforces them.
    socket.on('channel_settings', (data) => {
        if (!rateLimitOk(socket, 10))
            return;
        if (!data || typeof data.chatId !== 'string')
            return;
        const group = chats.find((c) => c.id === data.chatId && c.isGroup && c.isChannel);
        if (!group)
            return;
        if ((group.creator || '').toLowerCase() !== username)
            return; // owner only
        if (typeof data.reactionsOn === 'boolean')
            group.reactionsOn = data.reactionsOn;
        if (typeof data.commentsOn === 'boolean')
            group.commentsOn = data.commentsOn;
        if (typeof data.commentsMedia === 'boolean')
            group.commentsMedia = data.commentsMedia;
        if (typeof data.signMessages === 'boolean')
            group.signMessages = data.signMessages;
        if (typeof data.silentPosts === 'boolean')
            group.silentPosts = data.silentPosts;
        if (data.reactionSet === null) {
            group.reactionSet = null; // all emoji allowed
        }
        else if (Array.isArray(data.reactionSet)) {
            group.reactionSet = data.reactionSet
                .filter((e) => typeof e === 'string' && e.length <= 24 && /\p{Extended_Pictographic}/u.test(e))
                .slice(0, 24);
        }
        saveChats();
        const payload = { chatId: group.id, ...channelSettings(group) };
        for (const p of group.participants)
            emitToUser((p || '').toLowerCase(), 'channel_settings_updated', payload);
    });
    // ─── Channel-post comments (discussion threads) ────────────────────────
    // Comments are plaintext replies hung off a channel post (m.isComment, keyed
    // by channelId+postId — NOT a chatId, so they never appear in the feed). Any
    // viewer of the channel may comment (public read mirrors /messages); private
    // channels stay members-only. The post tracks a count + recent commenters so
    // the feed can show Telegram's "N comments" footer with avatars.
    socket.on('add_comment', (data) => {
        if (!rateLimitOk(socket, 20))
            return;
        if (!data || typeof data.channelId !== 'string' || typeof data.postId !== 'string' ||
            typeof data.text !== 'string')
            return;
        const group = chats.find((c) => c.id === data.channelId && c.isGroup && c.isChannel);
        if (!group || group.commentsOn === false)
            return;
        const isMember = Array.isArray(group.participants) &&
            group.participants.some((p) => (p || '').toLowerCase() === username);
        if (!isMember && group.visibility !== 'public')
            return; // private: members only
        const post = messages.find(x => x.id === data.postId && x.chatId === group.id && !x.isDeleted);
        if (!post)
            return;
        const text = data.text.slice(0, MAX_MSG_TEXT);
        if (!text.trim())
            return;
        // Owners can forbid media in comments — drop media-marker payloads then.
        if (group.commentsMedia === false && /^\[(IMAGE|VIDEO|AUDIO|VOICE|FILE)\]/.test(text))
            return;
        const comment = {
            id: newId(),
            sender: username,
            channelId: group.id,
            postId: post.id,
            text,
            timestamp: new Date().toISOString(),
            isComment: true,
            reactions: {},
        };
        if (typeof data.replyToId === 'string' && data.replyToId.length <= 64)
            comment.replyToId = data.replyToId;
        if (typeof data.replyToSender === 'string')
            comment.replyToSender = data.replyToSender.slice(0, 64);
        if (typeof data.replyToText === 'string')
            comment.replyToText = data.replyToText.slice(0, 400);
        messages.push(comment);
        // Track count + last few unique commenters (for the footer avatars).
        post.commentCount = (post.commentCount || 0) + 1;
        const commenters = (Array.isArray(post.commenters) ? post.commenters : [])
            .filter((u) => (u || '').toLowerCase() !== username);
        commenters.push(username);
        post.commenters = commenters.slice(-4);
        saveMessages();
        // Deliver to every subscriber + the commenter (who may be a public non-member).
        const recips = new Set((group.participants || []).map((p) => (p || '').toLowerCase()));
        recips.add(username);
        for (const r of recips)
            emitToUser(r, 'new_comment', comment);
        const meta = { chatId: group.id, postId: post.id, commentCount: post.commentCount, commenters: post.commenters };
        for (const p of group.participants)
            emitToUser((p || '').toLowerCase(), 'post_meta', meta);
        // Nudge the channel owner that a discussion is happening (unless they muted it).
        const ownerLc = (group.creator || '').toLowerCase();
        if (ownerLc && ownerLc !== username && !isChatMutedBy(group.id, ownerLc)) {
            pushToUser(ownerLc, { type: 'message', sender: username, text: '💬 ' + text });
        }
    });
    socket.on('delete_comment', (data) => {
        if (!rateLimitOk(socket, 20))
            return;
        if (!data || typeof data.id !== 'string')
            return;
        const m = messages.find(x => x.id === data.id && x.isComment);
        if (!m || m.isDeleted)
            return;
        const group = chats.find((c) => c.id === m.channelId && c.isGroup && c.isChannel);
        if (!group)
            return;
        const isAuthor = (m.sender || '').toLowerCase() === username;
        const isOwner = (group.creator || '').toLowerCase() === username;
        if (!isAuthor && !isOwner)
            return;
        m.isDeleted = true;
        m.text = '';
        const post = messages.find(x => x.id === m.postId && x.chatId === group.id);
        if (post && typeof post.commentCount === 'number')
            post.commentCount = Math.max(0, post.commentCount - 1);
        saveMessages();
        const payload = { id: m.id, channelId: m.channelId, postId: m.postId };
        const recips = new Set((group.participants || []).map((p) => (p || '').toLowerCase()));
        recips.add(username);
        for (const r of recips)
            emitToUser(r, 'comment_deleted', payload);
        if (post) {
            const meta = { chatId: group.id, postId: post.id, commentCount: post.commentCount || 0, commenters: post.commenters || [] };
            for (const p of group.participants)
                emitToUser((p || '').toLowerCase(), 'post_meta', meta);
        }
    });
    // ─── Foreground / background presence ─────────────────────────────────
    // Client tells us when its activity (MainActivity on Android,
    // visibilitychange on the web) enters or leaves the foreground. We
    // recompute online state from the foregrounded set and broadcast
    // presence_update only on the transitions that actually flip the
    // user's overall state — preventing duplicate emits when one device
    // backgrounds while another is still in the foreground.
    socket.on('app:foreground', () => {
        if (!rateLimitOk(socket, 30))
            return;
        const flipped = setSocketForegrounded(username, socket.id, true);
        if (flipped)
            broadcastPresenceUpdate(username, true);
    });
    socket.on('app:background', () => {
        if (!rateLimitOk(socket, 30))
            return;
        const flipped = setSocketForegrounded(username, socket.id, false);
        if (flipped)
            broadcastPresenceUpdate(username, false);
    });
    socket.on('typing', (data) => {
        if (!rateLimitOk(socket, 20))
            return;
        if (!data || typeof data.recipient !== 'string')
            return;
        if (incognitoOn(username))
            return;
        emitToUser(data.recipient, 'user_typing', { sender: username, text: data.text || '' });
    });
    socket.on('stop_typing', (data) => {
        if (!rateLimitOk(socket, 20))
            return;
        if (!data || typeof data.recipient !== 'string')
            return;
        if (incognitoOn(username))
            return;
        emitToUser(data.recipient, 'user_stop_typing', { sender: username });
    });
    // ─── Call signaling ────────────────────────────────────────────────────────
    function asPair(data) {
        if (!data || typeof data.recipient !== 'string')
            return null;
        return { sender: username, recipient: data.recipient.toLowerCase() };
    }
    // ── Group SFU call ring (LiveKit) ──────────────────────────────────────
    // The caller joins the room directly (via /calls/token); we only RING the
    // other members so they can join. Media never touches this socket — it
    // flows through the SFU. Separate from the 1:1 mesh/CallKit events.
    socket.on('sfu_call_invite', (data) => {
        if (!rateLimitOk(socket, 5))
            return;
        const chatId = typeof data?.chatId === 'string' ? data.chatId : '';
        if (!chatId)
            return;
        const kind = data?.kind === 'audio' ? 'audio' : 'video';
        const group = chats.find((c) => c.id === chatId && c.isGroup);
        if (!group || !Array.isArray(group.participants))
            return;
        if (!group.participants.some((p) => (p || '').toLowerCase() === username))
            return;
        const room = groupRoomName(chatId);
        const payload = { room, chatId, from: username, kind, groupName: group.name || 'Group' };
        for (const p of group.participants) {
            const plc = (p || '').toLowerCase();
            if (!plc || plc === username)
                continue;
            emitToUser(plc, 'sfu_call_incoming', payload);
            pushToUser(plc, {
                type: 'incoming_call', sender: username, kind,
                // A group ring: the phone shows the group's call, not a 1:1 from the caller.
                extra: { at: String(Date.now()), chatId, groupName: String(group.name || 'Group') },
            });
        }
    });
    // Optional UI relays — "X declined" / caller cancelled the ring.
    socket.on('sfu_call_decline', (data) => {
        const chatId = typeof data?.chatId === 'string' ? data.chatId : '';
        const group = chatId ? chats.find((c) => c.id === chatId && c.isGroup) : null;
        if (!group || !Array.isArray(group.participants))
            return;
        for (const p of group.participants) {
            const plc = (p || '').toLowerCase();
            if (plc && plc !== username)
                emitToUser(plc, 'sfu_call_declined', { chatId, from: username });
        }
    });
    socket.on('start_call', (data) => {
        if (keyproofRequired(socketTokenRec(socket)) && !socketTrusted(socket)) {
            console.log(`start_call refused (untrusted device): ${username}`);
            socket.emit('device_untrusted', { action: 'start_call' });
            return;
        }
        if (!rateLimitOk(socket, 5))
            return;
        const pair = asPair(data);
        if (!pair)
            return;
        // "video" (default) or "audio". Older clients won't send a kind;
        // treat them as video for back-compat.
        const kind = data?.kind === 'audio' ? 'audio' : 'video';
        // Block enforcement: if the callee has blocked the caller, refuse
        // the call without ringing the callee. The caller sees the same
        // `call_unavailable` as for any unreachable user, keeping the
        // block stealth.
        if (hasBlocked(pair.recipient, pair.sender)) {
            console.log(`start_call dropped (blocked): ${pair.sender} -> ${pair.recipient}`);
            socket.emit('call_unavailable', { sender: pair.sender, recipient: pair.recipient });
            return;
        }
        // Callee's "Who Can Call Me" preference. Same stealth response as a block,
        // so the setting doesn't leak that it's set.
        if (!callAllowed(pair.sender, pair.recipient)) {
            console.log(`start_call dropped (privacy): ${pair.sender} -> ${pair.recipient}`);
            socket.emit('call_unavailable', { sender: pair.sender, recipient: pair.recipient });
            return;
        }
        // Count the callee's OTHER sockets — this one excluded. When someone
        // calls their own account (phone + web signed in as one user), the caller's
        // socket is in the callee room too, and counting it made a call to a single
        // logged-in device look answerable when there was nothing else to ring.
        const calleeSockets = socketsByUser.get(pair.recipient);
        let otherSocketCount = 0;
        if (calleeSockets) {
            for (const id of calleeSockets)
                if (id !== socket.id)
                    otherSocketCount++;
        }
        const calleeOnline = otherSocketCount > 0;
        console.log(`start_call ${pair.sender} -> ${pair.recipient} (${kind}) sockets=${otherSocketCount}`);
        // A callee with no live socket and no FCM token can't be rung right now.
        // There is no "user is not online" any more: the caller keeps seeing
        // "Calling…" until they hang up or the ring times out, and that end_call
        // records the one "Missed call" (the record below gives it the kind).
        // NB: dialling itself records nothing. The call's outcome is written
        // once, by whichever of reject_call / end_call actually terminates it.
        // (This used to save an "Incoming video call" line here, which meant
        // every call left two or three separate bubbles in the thread.)
        activeCallsByUser.set(pair.sender, {
            caller: pair.sender,
            callee: pair.recipient,
            kind,
            startedAt: Date.now(),
        });
        if (calleeOnline) {
            // socket.to(...) rather than io.to(...): it excludes THIS socket, so a
            // device never receives the ring for a call it just placed. For an
            // ordinary call to somebody else the two are identical, because the
            // caller is not in the recipient's room at all.
            socket.to(pair.recipient).emit('incoming_call', {
                sender: pair.sender,
                recipient: pair.recipient,
                kind,
            });
        }
        // Always FCM-push too — wakes the app if it was killed; the live socket path is
        // a no-op once the app reconnects since we dedupe on the client side.
        pushToUser(pair.recipient, { type: 'incoming_call', sender: pair.sender, kind, extra: { at: String(Date.now()) } });
    });
    socket.on('accept_call', (data) => {
        const pair = asPair(data);
        if (!pair)
            return;
        // Carry the caller's existing record forward (kind + startedAt) and
        // stamp the answer time, so end_call can tell a real conversation
        // from one that was never picked up.
        const prior = activeCallsByUser.get(pair.recipient);
        const answered = {
            caller: pair.recipient,
            callee: pair.sender,
            kind: prior?.kind ?? 'video',
            startedAt: prior?.startedAt ?? Date.now(),
            answeredAt: Date.now(),
        };
        activeCallsByUser.set(pair.sender, answered);
        activeCallsByUser.set(pair.recipient, answered);
        emitToUser(pair.recipient, 'call_accepted', { sender: pair.sender, recipient: pair.recipient });
        // My other devices are still ringing for this call. Tell them it is dealt
        // with, so a phone does not keep buzzing after the call was taken on a
        // laptop. socket.to() excludes the device that actually answered.
        socket.to(pair.sender).emit('call_handled', {
            sender: pair.recipient,
            recipient: pair.sender,
            action: 'accepted',
        });
        // …including ones asleep with no socket: a push stops their ring.
        pushToUser(pair.sender, { type: 'call_cancelled', sender: pair.recipient, extra: { reason: 'handled' } });
        // Multi-party: a multi-party invitee passes the call's other
        // existing participants in `otherParticipants`. Each of them needs
        // a `participant_joined` so their client can open a fresh WebRTC
        // peer connection to the new joiner and complete the mesh.
        const others = Array.isArray(data?.otherParticipants)
            ? data.otherParticipants
                .filter((v) => typeof v === 'string')
                .map((v) => v.toLowerCase().trim())
                .filter((v) => v.length > 0 && v !== pair.recipient && v !== pair.sender)
            : [];
        for (const u of others) {
            emitToUser(u, 'participant_joined', { joiner: pair.sender });
        }
    });
    socket.on('reject_call', (data) => {
        const pair = asPair(data);
        if (!pair)
            return;
        // `pair.sender` is the person doing the rejecting, so the CALLER is
        // the other party. Was hardcoded to 'Missed video call' regardless of
        // audio/video before.
        const call = activeCallsByUser.get(pair.sender) || activeCallsByUser.get(pair.recipient);
        const isVideo = (call?.kind ?? 'video') !== 'audio';
        activeCallsByUser.delete(pair.sender);
        activeCallsByUser.delete(pair.recipient);
        saveSystemMessage(pair.sender, pair.recipient, isVideo ? 'Missed video call' : 'Missed voice call', { outcome: 'declined', video: isVideo, duration: 0, caller: pair.recipient });
        emitToUser(pair.recipient, 'call_rejected', { sender: pair.sender, recipient: pair.recipient });
        // Same as accept: my other devices must stop ringing.
        socket.to(pair.sender).emit('call_handled', {
            sender: pair.recipient,
            recipient: pair.sender,
            action: 'declined',
        });
        pushToUser(pair.sender, { type: 'call_cancelled', sender: pair.recipient, extra: { reason: 'handled' } });
    });
    socket.on('end_call', (data) => {
        const pair = asPair(data);
        if (!pair)
            return;
        // Multi-party: the client passes the list of OTHER participants
        // still in the call. If present, treat this as a LEAVE — notify
        // each peer with `participant_left` so they remove the sender
        // from their grid + close that peer's WebRTC connection, while
        // keeping the call alive for the remaining participants. If the
        // list is empty/missing, treat it as a regular 1:1 hangup and
        // fall back to the legacy `call_ended` fan-out.
        const others = Array.isArray(data?.otherParticipants)
            ? data.otherParticipants
                .filter((v) => typeof v === 'string')
                .map((v) => v.toLowerCase().trim())
                .filter((v) => v.length > 0 && v !== pair.sender)
            : [];
        const call = activeCallsByUser.get(pair.sender) || activeCallsByUser.get(pair.recipient);
        activeCallsByUser.delete(pair.sender);
        if (others.length === 0) {
            activeCallsByUser.delete(pair.recipient);
        }
        // Only 1:1 calls get a history entry — one participant leaving a
        // multi-party call isn't "the call ended".
        if (others.length === 0) {
            const isVideo = (call?.kind ?? 'video') !== 'audio';
            // Never answered → this was a cancel/miss, not a conversation.
            const answeredAt = call?.answeredAt;
            const duration = answeredAt ? Math.max(0, Math.round((Date.now() - answeredAt) / 1000)) : 0;
            const caller = call?.caller ?? pair.sender;
            saveSystemMessage(pair.sender, pair.recipient, answeredAt
                ? (isVideo ? 'Video call ended' : 'Voice call ended')
                : (isVideo ? 'Missed video call' : 'Missed voice call'), {
                outcome: answeredAt ? 'ended' : 'no_answer',
                video: isVideo,
                duration,
                caller,
            });
        }
        // The leaver always gets the `call_ended` echo so their own UI
        // tears down even if the emitter never reached its local cleanup
        // path (background, app killed mid-emit, etc). Idempotent.
        emitToUser(pair.sender, 'call_ended', {
            sender: pair.sender,
            recipient: pair.recipient,
        });
        if (others.length === 0) {
            // 1:1 — the other party also gets `call_ended` (no one left to
            // talk to so the call is over for them too).
            emitToUser(pair.recipient, 'call_ended', {
                sender: pair.sender,
                recipient: pair.recipient,
            });
            // Hung up before it was answered: the other phone may be ringing from a
            // push with no socket to hear call_ended on. This push stops it (and it
            // shows as a missed call there).
            if (!call?.answeredAt) {
                pushToUser(pair.recipient, { type: 'call_cancelled', sender: pair.sender, extra: { reason: 'missed' } });
            }
        }
        else {
            // Multi-party — every remaining participant learns the sender
            // left. Each client decides whether to keep the call alive
            // (more participants remain) or end (alone in the call).
            for (const u of others) {
                emitToUser(u, 'participant_left', { sender: pair.sender });
            }
        }
    });
    // Multi-party Add: an existing call participant invites a new user.
    // We forward the invite as a normal `incoming_call` so the recipient
    // reuses its existing INCOMING UI, but tag it with `otherParticipants`
    // so the UI can render "{caller} and {other} are calling" or
    // "{caller} & N more are calling" instead of the single-caller text.
    socket.on('add_to_call', (data) => {
        const pair = asPair(data);
        if (!pair) {
            console.warn(`add_to_call from ${username}: bad payload`, data);
            return;
        }
        // List of usernames ALREADY in the call (besides the inviter). The
        // recipient uses this to render the multi-caller label.
        const others = Array.isArray(data?.otherParticipants)
            ? data.otherParticipants
                .filter((v) => typeof v === 'string')
                .slice(0, 10)
            : [];
        const kind = data?.kind === 'video' ? 'video' : 'audio';
        console.log(`add_to_call ${pair.sender} -> ${pair.recipient}: others=[${others.join(',')}] kind=${kind}`);
        // No system message for an invite either — same reason as start_call.
        emitToUser(pair.recipient, 'incoming_call', {
            sender: pair.sender,
            recipient: pair.recipient,
            kind,
            otherParticipants: others,
        });
        pushToUser(pair.recipient, { type: 'incoming_call', sender: pair.sender, kind, extra: { at: String(Date.now()) } });
        // Tell EVERY existing participant about the new joiner so their
        // participant list updates too — without this, the original peer
        // never learns that someone else was invited and their UI stays in
        // the 1:1 layout while the inviter and joiner see the multi-party
        // grid. Self-skip is implicit: the inviter (`pair.sender`) is not
        // in `others`, and the new recipient gets the dedicated
        // incoming_call above.
        for (const u of others) {
            const userLc = u.toLowerCase().trim();
            if (!userLc)
                continue;
            emitToUser(userLc, 'participant_added', {
                participant: pair.recipient,
                invitedBy: pair.sender,
            });
        }
    });
    // Relay the in-call Hold toggle to the OTHER party. Without this the
    // peer's UI stays on "elapsed timer" while you've muted both mics —
    // they hear silence and have no idea why. Now they see
    // "{your username} is on hold" the moment you tap Hold.
    //
    // NOT rate-limited. The rate limiter is a shared per-socket budget
    // across all signalling events (ICE, offers, typing, etc); if even a
    // small burst of ICE candidates arrives at the same instant as the
    // user's hold/resume tap, the toggle can get silently dropped and
    // the peer ends up stuck on the held/unheld state forever. This is a
    // user-tap-driven event — at most a few per call — so the protection
    // is unnecessary.
    // Relay "I'm currently speaking" / "I stopped speaking" beacons to
    // every other participant so their UI can animate the green outline
    // around the speaker's avatar. Driven by the client's local mic-RMS
    // detector — no audio data flows over this event, just the boolean.
    socket.on('speaking_state', (data) => {
        if (!data || typeof data.recipient !== 'string')
            return;
        const speaking = !!data.isSpeaking;
        emitToUser(data.recipient.toLowerCase().trim(), 'speaking_state', {
            sender: username,
            isSpeaking: speaking,
        });
    });
    socket.on('call_hold_toggle', (data) => {
        const pair = asPair(data);
        if (!pair) {
            console.warn(`call_hold_toggle from ${username}: rejected (bad payload)`, data);
            return;
        }
        const held = !!data?.held;
        console.log(`call_hold_toggle ${pair.sender} -> ${pair.recipient}: held=${held}`);
        emitToUser(pair.recipient, 'call_hold_toggle', {
            sender: pair.sender,
            recipient: pair.recipient,
            held,
        });
    });
    // Relay the audio-call → video-call promotion. The peer's UI flips
    // from AudioCallContent to the full video CallScreen so the new
    // local-camera track they're about to receive has somewhere to land.
    socket.on('call_promote_to_video', (data) => {
        if (!rateLimitOk(socket, 5))
            return;
        const pair = asPair(data);
        if (!pair)
            return;
        emitToUser(pair.recipient, 'call_promote_to_video', {
            sender: pair.sender,
            recipient: pair.recipient,
        });
    });
    socket.on('camera_toggle', (data) => {
        if (!rateLimitOk(socket, 10))
            return;
        const pair = asPair(data);
        if (!pair)
            return;
        const enabled = !!data.enabled;
        // Is the picture a screen rather than a face? The receiver needs to know:
        // a screen letterboxes (cropping it cuts text off the edges) where a camera
        // fills the tile. Absent on clients that don't share screens, which is
        // exactly the right default for them.
        const screen = !!data.screen;
        emitToUser(pair.recipient, 'user_camera_toggle', {
            sender: pair.sender,
            recipient: pair.recipient,
            enabled,
            screen,
        });
    });
    socket.on('webrtc_offer', (data) => {
        if (!rateLimitOk(socket, 10))
            return;
        const pair = asPair(data);
        if (!pair || typeof data.sdp !== 'string')
            return;
        emitToUser(pair.recipient, 'webrtc_offer', {
            sender: pair.sender,
            recipient: pair.recipient,
            type: data.type || 'offer',
            sdp: data.sdp,
        });
    });
    socket.on('webrtc_answer', (data) => {
        if (!rateLimitOk(socket, 10))
            return;
        const pair = asPair(data);
        if (!pair || typeof data.sdp !== 'string')
            return;
        emitToUser(pair.recipient, 'webrtc_answer', {
            sender: pair.sender,
            recipient: pair.recipient,
            type: data.type || 'answer',
            sdp: data.sdp,
        });
    });
    socket.on('webrtc_ice_candidate', (data) => {
        if (!rateLimitOk(socket, 200))
            return; // ICE bursts can be large
        const pair = asPair(data);
        if (!pair || typeof data.candidate !== 'string')
            return;
        emitToUser(pair.recipient, 'webrtc_ice_candidate', {
            sender: pair.sender,
            recipient: pair.recipient,
            sdpMid: data.sdpMid || '',
            sdpMLineIndex: typeof data.sdpMLineIndex === 'number' ? data.sdpMLineIndex : 0,
            candidate: data.candidate,
        });
    });
    // ── WatchTogether ───────────────────────────────────────────────────────
    // Every handler answers through the ack callback, so the app always knows
    // whether its action took — no fire-and-forget states to drift out of sync.
    const wtReply = (ack) => (typeof ack === 'function' ? ack : () => { });
    const wtGate = (reply, perSecond) => {
        if (keyproofRequired(socketTokenRec(socket)) && !socketTrusted(socket)) {
            // Like every other write guard: tell the app, which re-proves its device
            // key on this signal. WatchManager then retries once by itself.
            socket.emit('device_untrusted', { action: 'watch' });
            reply({ ok: false, error: 'untrusted device' });
            return false;
        }
        if (!rateLimitOk(socket, perSecond)) {
            reply({ ok: false, error: 'slow down' });
            return false;
        }
        return true;
    };
    socket.on('wt_time', (_d, ack) => wtReply(ack)({ ok: true, serverNow: Date.now() }));
    socket.on('wt_create', async (d, ack) => {
        const reply = wtReply(ack);
        if (!wtGate(reply, 3))
            return;
        const r = watchHub.create(username, String(d?.to || ''), d?.media);
        if (!r.ok)
            return reply(r);
        reply({ ...r, voice: await watchVoice(username, r.session.id) });
    });
    socket.on('wt_invite', (d, ack) => {
        const reply = wtReply(ack);
        if (!wtGate(reply, 5))
            return;
        reply(watchHub.invite(String(d?.id || ''), username, String(d?.to || '')));
    });
    socket.on('wt_cancel_invite', (d, ack) => {
        const reply = wtReply(ack);
        if (!wtGate(reply, 5))
            return;
        reply(watchHub.cancelInvite(String(d?.id || ''), username, String(d?.to || '')));
    });
    socket.on('wt_accept', async (d, ack) => {
        const reply = wtReply(ack);
        if (!wtGate(reply, 3))
            return;
        const r = watchHub.accept(String(d?.id || ''), username);
        if (!r.ok)
            return reply(r);
        reply({ ...r, voice: await watchVoice(username, r.session.id) });
    });
    socket.on('wt_decline', (d, ack) => {
        const reply = wtReply(ack);
        if (!wtGate(reply, 5))
            return;
        reply(watchHub.decline(String(d?.id || ''), username));
    });
    socket.on('wt_rejoin', async (d, ack) => {
        const reply = wtReply(ack);
        if (!wtGate(reply, 3))
            return;
        const r = watchHub.rejoin(String(d?.id || ''), username);
        if (!r.ok)
            return reply(r);
        reply({ ...r, voice: await watchVoice(username, r.session.id) });
    });
    socket.on('wt_control', (d, ack) => {
        const reply = wtReply(ack);
        if (!wtGate(reply, 10))
            return;
        reply(watchHub.control(String(d?.id || ''), username, d));
    });
    socket.on('wt_tick', (d) => {
        if (!rateLimitOk(socket, 10))
            return;
        watchHub.tick(String(d?.id || ''), username, d);
    });
    socket.on('wt_kick', (d, ack) => {
        const reply = wtReply(ack);
        if (!wtGate(reply, 5))
            return;
        reply(watchHub.kick(String(d?.id || ''), username, String(d?.user || '')));
    });
    socket.on('wt_mute', (d, ack) => {
        const reply = wtReply(ack);
        if (!wtGate(reply, 5))
            return;
        reply(watchHub.mute(String(d?.id || ''), username, String(d?.user || ''), d?.muted !== false));
    });
    socket.on('wt_leave', (d, ack) => wtReply(ack)(watchHub.leave(String(d?.id || ''), username)));
    // The queue (host only; the engine checks).
    socket.on('wt_queue_add', (d, ack) => {
        if (!rateLimitOk(socket, 10))
            return;
        wtReply(ack)(watchHub.queueAdd(String(d?.id || ''), username, d?.media));
    });
    socket.on('wt_queue_remove', (d, ack) => wtReply(ack)(watchHub.queueRemove(String(d?.id || ''), username, d?.index)));
    socket.on('wt_next', (d, ack) => wtReply(ack)(watchHub.playNext(String(d?.id || ''), username)));
    socket.on('wt_start', (d, ack) => wtReply(ack)(watchHub.start(String(d?.id || ''), username)));
    socket.on('wt_end', (d, ack) => wtReply(ack)(watchHub.endByHost(String(d?.id || ''), username)));
    socket.on('disconnect', () => {
        console.log(`Socket disconnected: ${username} (${socket.id})`);
        userBySocket.delete(socket.id);
        const set = socketsByUser.get(username);
        if (set) {
            set.delete(socket.id);
            if (set.size === 0) {
                socketsByUser.delete(username);
                // WatchTogether holds their place for a grace period rather than ending.
                watchHub.disconnected(username);
                // If this user was in an active call and has no other sockets, tear it down.
                const call = activeCallsByUser.get(username);
                if (call) {
                    const peer = call.caller === username ? call.callee : call.caller;
                    activeCallsByUser.delete(username);
                    activeCallsByUser.delete(peer);
                    // Record it like any other ending, otherwise a call that dies
                    // with the app leaves no trace in the thread at all.
                    const isVideo = (call.kind ?? 'video') !== 'audio';
                    const duration = call.answeredAt
                        ? Math.max(0, Math.round((Date.now() - call.answeredAt) / 1000))
                        : 0;
                    saveSystemMessage(username, peer, call.answeredAt
                        ? (isVideo ? 'Video call ended' : 'Voice call ended')
                        : (isVideo ? 'Missed video call' : 'Missed voice call'), {
                        outcome: call.answeredAt ? 'ended' : 'no_answer',
                        video: isVideo,
                        duration,
                        caller: call.caller,
                    });
                    emitToUser(peer, 'call_ended', { sender: username, recipient: peer });
                }
            }
        }
        // Drop the disconnected socket from the foregrounded set too. If
        // this was the last foregrounded socket the user had, flip them to
        // offline. Backgrounded sockets disconnecting are already-offline
        // by definition, so this is a no-op for them.
        const flipped = setSocketForegrounded(username, socket.id, false);
        if (flipped)
            broadcastPresenceUpdate(username, false);
    });
});
// ─── Process safety ───────────────────────────────────────────────────────────
process.on('uncaughtException', e => {
    console.error('uncaughtException:', e);
});
process.on('unhandledRejection', e => {
    console.error('unhandledRejection:', e);
});
// Watch support.json (written by the admin panel out-of-process) so staff
// replies reach online users in real time. Debounced; best-effort — if the OS
// can't watch, users still see replies on their next fetch/reconnect.
function startSupportWatcher() {
    try {
        primeSupportPushed();
        if (!fs_1.default.existsSync(SUPPORT_FILE))
            writeSupport(readSupport()); // ensure it exists to watch
        let timer = null;
        const trigger = () => {
            if (timer)
                clearTimeout(timer);
            timer = setTimeout(() => { try {
                pushSupportReplies();
            }
            catch (e) {
                console.error('support push:', e);
            } }, 250);
        };
        // Watch the DIRECTORY, not the file. writeJsonAtomic replaces support.json via
        // rename (write .tmp → rename over), which kills a file-level fs.watch after the
        // very first write — the admin panel writes replies out-of-process, so a stale
        // watch means staff replies stop reaching users/guests. The directory inode is
        // stable, so this keeps firing across every atomic rewrite.
        fs_1.default.watch(path_1.default.dirname(SUPPORT_FILE), (_evt, filename) => {
            if (filename && String(filename).startsWith('support.json'))
                trigger();
        });
        // Safety net: catch any inotify event the platform drops (≤5s latency).
        setInterval(() => { try {
            pushSupportReplies();
        }
        catch { /* noop */ } }, 5000).unref();
    }
    catch (e) {
        console.error('support watcher unavailable:', e);
    }
}
startSupportWatcher();
const PORT = Number(process.env.PORT) || 5000;
server.listen(PORT, '0.0.0.0', () => {
    console.log(`🚀 Alline Chat Backend Running on Port ${PORT}`);
});
