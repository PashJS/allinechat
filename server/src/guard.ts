// ═══════════════════════════════════════════════════════════════════════════
//  Edge guard — AIS's immune response at the front door
// ═══════════════════════════════════════════════════════════════════════════
//
// Every request meets this before any route, static mount or body parser. Its
// policy is deliberately strict: anything that proves itself hostile, or proves
// itself to be a machine pretending to be a person, is banned outright — not
// rate-limited, not challenged — and every ban explains itself.
//
// ── What gets a request killed ──────────────────────────────────────────────
//
//   tripwire         Asked for a path no legitimate client on earth requests:
//                    /.env, /.git, any .php (we serve no PHP), /wp-admin,
//                    /rootkey.csv … One request is proof. Applies to EVERYONE,
//                    signed in or not — an account asking for /.env is an
//                    attack, and the ban names the account.
//   scanner-agent    Names itself as a scanner or exploit tool.
//   harvester-agent  Names itself as an AI, SEO or data-harvesting crawler.
//   impersonation    Claims to be Googlebot (or Bing, Apple …) from an address
//                    whose reverse DNS says otherwise.
//   forged-browser   Claims a modern browser but omits headers that browser
//                    sends on every single request (Sec-Fetch-*, or the
//                    Accept-Language every browser sends with a page).
//   library-client   curl, python, Go, headless Chrome … asking for a web page.
//                    Our native apps never fetch pages, so nothing of ours does.
//   never-renders    Fetched page after page and never once a stylesheet, a
//                    script, a font or the socket. Nothing rendered them.
//   sweep            Collected a run of 401/403/404s — walking the namespace.
//   flood            More requests a minute than any page load produces.
//   username-walk    Asked "is this name taken?" more often than a person
//                    choosing one ever could.
//   login-bruteforce Kept failing or kept hitting the login rate limit.
//
// Search engines and link-preview bots are the one class that is NOT banned on
// sight: they are refused (403, no ban) everywhere except the public marketing
// pages, invite previews and their images. Banning Google's addresses for
// following a link would de-list the site — the immune system attacking its
// host. A client that merely CLAIMS to be Google is verified by reverse DNS and
// banned as an impersonator if the claim is false.
//
// ── What protects our own users ─────────────────────────────────────────────
//
// A request carrying a valid session token is judged only by tripwires and by
// the namespace sweep. Every heuristic about agents, headers and rendering
// exists to tell a person from a script; a valid token already settled that,
// with a credential nothing can forge. The native apps identify themselves
// (AllineChat/…), the web app is a browser, and none of them ever requests a
// tripwire path — so the rules that remain for them can only fire on a client
// doing something no Alline client does.
//
// An address is not a person. A home, a school or a mobile carrier's shared
// address puts many people behind one IP, and banning it for one scanner would
// lock out every Alline user on that network. So a ban refuses anonymous
// traffic and the account it was recorded against — but a request carrying a
// valid session for any OTHER account passes, and is judged like any other
// signed-in request. Found the hard way: the first live test ban locked out
// the owner's own phone and PC, which share an address with the test.
//
// The forged-browser rule arms itself. It bans a client for MISSING headers,
// so if a proxy in front of us ever stripped those headers it would ban every
// real visitor at once. It therefore stays dormant until this process has
// seen a genuine browser request arrive WITH them — proof that the chain
// Cloudflare → Apache → here delivers them. No proof, no rule.
//
// ── Every ban explains itself ───────────────────────────────────────────────
//
// A ban records the rule, a plain-English explanation, the request that
// tripped it, the last requests that address made before it, the account it
// was signed in as (if any), its country, and a reference code — AIS-XXXXXX.
// The blocked client is shown ONLY the code: telling a scanner which rule
// caught it would hand it a tuning oracle. The admin panel turns the code back
// into the full record, including after the ban has expired, from an
// append-only ban log.
//
// ── What this must never do ─────────────────────────────────────────────────
//
// Cloudflare and Apache sit in front of this process, so a careless ban lands
// on a proxy hop and takes the site down for everyone behind it:
//
//   • Addresses come from CF-Connecting-IP via the app's resolver, never the
//     socket. The origin firewall admits only Cloudflare (verified 2026-10-04:
//     a direct connection to the origin IP times out), so that header cannot
//     be forged to aim a ban at somebody else.
//   • Loopback and RFC1918 ranges can never be banned. Those are the proxy.
//   • An empty or unparseable address is ignored rather than banned.

import type { Request, Response, NextFunction } from 'express';
import type { IncomingMessage } from 'http';
import crypto from 'crypto';
import dns from 'dns';
import fs from 'fs';

// ─── Types ──────────────────────────────────────────────────────────────────

export type Rule =
  | 'tripwire' | 'scanner-agent' | 'harvester-agent' | 'impersonation'
  | 'forged-browser' | 'library-client' | 'never-renders'
  | 'sweep' | 'flood' | 'username-walk' | 'login-bruteforce' | 'manual';

export type TrailEntry = {
  at: number;
  method: string;
  path: string;
  status?: number;
  ua: string;
};

export type BanRecord = {
  ip: string;
  until: number;
  strikes: number;
  /** Short form, one line — kept for older readers of blocked.json. */
  reason: string;
  firstSeen: number;
  hits: number;      // requests refused since the ban began
  // ── Forensics. Optional only so bans written by older builds still load. ──
  code?: string;
  rule?: Rule;
  explain?: string;
  at?: number;
  trigger?: TrailEntry & { host?: string };
  trail?: TrailEntry[];
  user?: string | null;
  country?: string | null;
};

// ─── Tripwires ──────────────────────────────────────────────────────────────

/**
 * Paths that are proof of intent. Matched against the decoded pathname.
 *
 * admin/evidence.js keeps a READING COPY of this list for the visitors panel.
 * Change both together, or the panel will disagree with what was enforced.
 */
export const TRIPWIRES: RegExp[] = [
  /\.php(\?|$|\/)/i,                       // we serve no PHP — any .php is a probe
  /(^|\/)phpinfo(\/|$)/i,
  /(^|\/)\.env(\.|$|\/)/i,                 // .env, .env.production, .env.bak …
  /(^|\/)[a-z0-9_-]*\.env$/i,              // sendgrid.env, aws.env …
  /(^|\/)\.git(\/|$)/i,
  /(^|\/)\.(aws|ssh|svn|hg|vscode|idea|docker|deno|dvc|cursor|conjur|kube|azure|gcloud)(\/|$)/i,
  /(^|\/)\.(bash_history|npmrc|htpasswd|netrc|pgpass|DS_Store)$/i,
  /(^|\/)\.credentials?(\.|$)/i,
  /(^|\/)secrets?\.(json|ya?ml|toml)$/i,
  /(^|\/)(rootkey|credentials)\.csv$/i,
  /(^|\/)(config|settings|database|parameters)\.(ya?ml|ini|toml)$/i,
  /^\/config\.json$/i,
  /\/vendor\/(phpunit|composer)\//i,
  /\/wp-(admin|login|content|includes|json|config)/i,
  /\/(phpmyadmin|pma|myadmin|adminer)(\/|$)/i,
  /\/(actuator|solr|jenkins|struts|cgi-bin|owa|ecp|autodiscover)(\/|$)/i,
  /\/(shell|webshell|backdoor|c99|r57)(\/|\.|$)/i,
  /\.(sql|bak|old|swp|save|dump|orig|tar\.gz|tgz|7z)(\?|$)/i,
  /\/eval-stdin/i,
  /\/telescope\//i,
  /\/_ignition\//i,
  /\/rails\/conductor/i,
  /\/(server-status|server-info)$/i,
  /\/\.\.\//,                              // path traversal
  /\/(boaform|hnap1|goform|cgi)\//i,       // router/IoT exploit kits
];

// ─── Agents ─────────────────────────────────────────────────────────────────

/** Scanners and exploit tooling. Being found by these is never benign. */
const SCANNER_AGENTS: RegExp[] = [
  /zgrab/i, /censys/i, /masscan/i, /\bnmap\b/i, /nuclei/i, /sqlmap/i, /nikto/i,
  /internet-?census/i, /internet-?measurement/i, /researchscan/i, /shodan/i,
  /binaryedge/i, /leakix/i, /l9scan/i, /l9explore/i, /expanse/i, /paloaltonetworks/i,
  /^hello from/i, /\bodin\b/i, /bufferover/i, /netcraft/i, /wpscan/i, /dirbuster/i,
  /gobuster/i, /ffuf/i, /feroxbuster/i, /wfuzz/i, /acunetix/i, /nessus/i, /openvas/i,
  /qualys/i, /burp/i, /zmap/i, /ct-sender/i, /\bcve-\d{4}-\d+/i, /-poc\//i,
  /trashhound/i, /\bscanner\b/i, /\bscan\b/i, /exploit/i, /\bfuzz/i,
];

/**
 * SEO and data harvesters. They take; they give this project nothing.
 * (The AI assistants and answer engines that send people here — ChatGPT,
 * Claude, Perplexity and the like — are CRAWLERS below, not harvesters: being
 * findable in them is how people discover Alline.)
 */
const HARVESTER_AGENTS: RegExp[] = [
  /bytespider/i,
  /youbot/i, /diffbot/i, /cohere-ai/i, /ai2bot/i,
  /ahrefsbot/i, /semrushbot/i, /mj12bot/i, /dotbot/i, /dataforseo/i, /blexbot/i,
  /petalbot/i, /barkrowler/i, /seekport/i, /serpstat/i, /megaindex/i, /mauibot/i,
  /zoominfo/i, /dataprovider/i, /leadforge/i, /domainbot/i, /wpreportbot/i,
  /listsignal/i, /veladata/i, /jscrawler/i, /rust_sniffer/i, /cms-checker/i,
  /intex-v\d/i, /360spider/i, /sogou/i, /scrapy/i, /httrack/i, /ia_archiver/i,
  /archive\.org_bot/i, /wappalyzer/i, /builtwith/i, /monitor-telegram/i,
  /\bspider\b/i, /\bcrawler\b/i,
];

/**
 * Search engines and link previews: allowed on the public surface only.
 * `verify` is the reverse-DNS suffix a genuine one resolves to; crawlers that
 * publish no such thing are not verified, which costs nothing because all
 * they can reach is what is public anyway.
 */
const CRAWLERS: { re: RegExp; name: string; verify?: RegExp }[] = [
  { re: /googlebot|google-inspectiontool|googleother|adsbot-google|mediapartners-google|google-pagerenderer|storebot-google/i,
    name: 'Google', verify: /\.(googlebot|google|googleusercontent)\.com$/i },
  { re: /bingbot|bingpreview|msnbot|adidxbot/i, name: 'Bing', verify: /\.search\.msn\.com$/i },
  { re: /applebot/i, name: 'Apple', verify: /\.applebot\.apple\.com$/i },
  { re: /yandex(bot|images|mobilebot)?\//i, name: 'Yandex', verify: /\.yandex\.(ru|net|com)$/i },
  { re: /baiduspider/i, name: 'Baidu', verify: /\.(baidu\.com|baidu\.jp)$/i },
  { re: /duckduckbot|duckassistbot/i, name: 'DuckDuckGo' },
  // AI assistants and answer engines. Public pages only, never banned, so
  // Alline can be found and described when someone asks about it. They
  // publish IP lists rather than reverse DNS, so they are not verified —
  // which costs nothing: all a pretender reaches is what is public anyway.
  { re: /oai-searchbot|chatgpt-user|gptbot/i, name: 'OpenAI (ChatGPT)' },
  { re: /claude-searchbot|claude-user|claudebot|claude-web|anthropic-ai/i, name: 'Anthropic (Claude)' },
  { re: /perplexitybot|perplexity-user/i, name: 'Perplexity' },
  { re: /mistralai-user/i, name: 'Mistral (Le Chat)' },
  { re: /meta-externalagent|meta-externalfetcher/i, name: 'Meta AI' },
  { re: /amazonbot/i, name: 'Amazon (Alexa)' },
  { re: /\bccbot\b/i, name: 'Common Crawl' },
  { re: /facebookexternalhit|facebot/i, name: 'Facebook preview' },
  { re: /twitterbot/i, name: 'X preview' },
  { re: /slackbot|slack-imgproxy/i, name: 'Slack preview' },
  { re: /discordbot/i, name: 'Discord preview' },
  { re: /telegrambot/i, name: 'Telegram preview' },
  { re: /whatsapp/i, name: 'WhatsApp preview' },
  { re: /linkedinbot/i, name: 'LinkedIn preview' },
  { re: /embedly|iframely/i, name: 'Embed preview' },
  { re: /pinterest/i, name: 'Pinterest preview' },
  { re: /skypeuripreview/i, name: 'Skype preview' },
  { re: /redditbot/i, name: 'Reddit preview' },
  { re: /viber/i, name: 'Viber preview' },
  { re: /vkshare/i, name: 'VK preview' },
  { re: /merchantsecurityscanner/i, name: 'Stripe merchant scanner' },
  { re: /uptimerobot|pingdom|statuscake|betteruptime/i, name: 'Uptime monitor' },
];

/** Programmatic clients and automation — not a person in a browser. */
const LIBRARY_AGENTS: RegExp[] = [
  /^curl\//i, /\bwget\b/i, /python-requests/i, /python-urllib/i, /\bpython\//i,
  /aiohttp/i, /httpx/i, /go-http-client/i, /\bjava\//i, /apache-httpclient/i,
  /okhttp/i, /libwww/i, /\bhttpclient\b/i, /axios/i, /node-fetch/i, /undici/i,
  /^node$/i, /\bgot\b\//i, /guzzle/i, /postman/i, /insomnia/i, /\bhttpie\b/i,
  /headlesschrome/i, /phantomjs/i, /puppeteer/i, /playwright/i, /selenium/i,
  /^mozilla\/5\.0$/i,                      // a "browser" that names nothing
];

/** Our own clients. Exempts them from nothing that matters — see the header. */
const OWN_APP = /^alline/i;

// ─── Surfaces ───────────────────────────────────────────────────────────────

/** Where search engines and previews may go. Everything else refuses them. */
const CRAWLER_SURFACE: RegExp[] = [
  /^\/(welcome|download|plus|login|security|pricing|terms|privacy|refund)?\/?$/i,
  /^\/(robots\.txt|sitemap\.xml|favicon\.(ico|png)|alline\.svg|apple-touch-icon[^/]*\.png)$/i,
  /^\/join\/[A-Za-z0-9_-]+$/,              // invite previews
  /^\/(fonts|images|landing|apk)\//i,      // their fonts, OG images (landing/ too), the APK link
  /^\/[A-Za-z0-9_.-]+\.(css|svg|png|ico|woff2?|webp|jpe?g)$/i,
];

/** A web page, as opposed to an API call, a socket or an asset. */
const PAGE_PATHS = /^\/(welcome|download|plus|login|app|security|pricing|terms|privacy|refund|advice|checkout|profile|join\/[A-Za-z0-9_-]+)?\/?$/i;
const SUBDOMAIN_PAGES = /^(u|advice|dev|developer|btw)\.allinechat\.com$/i;
const API_PREFIX = /^\/(api|socket\.io|v1|advice|btw|dev|images|videos|audio|files|avatars|media|apk|billing|kt)\b/i;

/** A request that only a renderer makes: an asset, or the app's socket. */
const RENDER_EVIDENCE = /\.(css|js|mjs|woff2?|ttf|otf|svg|png|ico|webp|jpe?g|gif|json|map|wav|mp3)$|^\/socket\.io\//i;

// ─── Thresholds ─────────────────────────────────────────────────────────────

const MIN = 60 * 1000, HOUR = 60 * MIN, DAY = 24 * HOUR;

const SEVERITY: Record<Rule, 'critical' | 'high'> = {
  'tripwire': 'critical', 'scanner-agent': 'critical', 'impersonation': 'critical',
  'harvester-agent': 'high', 'forged-browser': 'high', 'library-client': 'high',
  'never-renders': 'high', 'sweep': 'high', 'flood': 'high',
  'username-walk': 'high', 'login-bruteforce': 'high', 'manual': 'high',
};
/** Ban length by strike. Strikes outlive the ban — see STRIKE_MEMORY_MS. */
const STEPS: Record<'critical' | 'high', number[]> = {
  critical: [DAY, 7 * DAY, 30 * DAY],
  high:     [6 * HOUR, DAY, 7 * DAY],
};
/** A returning offender escalates instead of starting over at strike one. */
const STRIKE_MEMORY_MS = 30 * DAY;

const SWEEP_CODES = new Set([401, 403, 404]);
const SWEEP_FAST = { window: 2 * MIN, max: 20 };         // unauthenticated
const SWEEP_SLOW = { window: 30 * MIN, max: 60 };        // the patient walker
const SWEEP_SIGNED_IN = { window: 2 * MIN, max: 60 };    // 404s only
/** A browser app load is ~80 requests; a classroom behind one NAT is a few
 *  hundred. This is set for floods, not for busy rooms. */
const FLOOD = { window: MIN, max: 1500 };
const NEVER_RENDERS = { window: DAY, pages: 10 };
const USERNAME_WALK = { window: 10 * MIN, max: 60 };      // signup is debounced 450 ms
const LOGIN = { window: 15 * MIN, fails: 15, limited: 3 };

const TRAIL_KEEP = 15;
const MAX_TRACKED = 5000;
const SAVE_DEBOUNCE_MS = 5000;
const BAN_LOG_MAX_BYTES = 4 * 1024 * 1024;
const BAN_LOG_KEEP_LINES = 3000;
const VERIFY_TTL_MS = DAY;
const VERIFY_TIMEOUT_MS = 4000;

// ─── Small helpers ──────────────────────────────────────────────────────────

/** Loopback and private ranges — the proxy hops. Never bannable. */
function isInfrastructure(ip: string): boolean {
  if (!ip) return true;
  const a = ip.replace(/^::ffff:/, '');
  if (a === '127.0.0.1' || a === '::1' || a === 'localhost') return true;
  if (/^10\./.test(a)) return true;
  if (/^192\.168\./.test(a)) return true;
  if (/^172\.(1[6-9]|2\d|3[01])\./.test(a)) return true;
  if (/^169\.254\./.test(a)) return true;
  if (/^f[cd]/i.test(a)) return true;             // fc00::/7 unique-local
  return false;
}

const CROCKFORD = '0123456789ABCDEFGHJKMNPQRSTVWXYZ';
/** AIS-XXXXXX: 30 bits, no 0/O or 1/I/L ambiguity when read over the phone. */
export function newCode(): string {
  const b = crypto.randomBytes(6);
  let s = '';
  for (let i = 0; i < 6; i++) s += CROCKFORD[b[i] % 32];
  return 'AIS-' + s;
}

function header(req: { headers: Record<string, any> }, name: string): string {
  const v = req.headers[name];
  return (Array.isArray(v) ? v[0] : v || '').toString();
}

function chromiumMajor(ua: string): number {
  const m = /\bChrome\/(\d+)/.exec(ua);
  return m ? +m[1] : 0;
}
function firefoxMajor(ua: string): number {
  const m = /\bFirefox\/(\d+)/.exec(ua);
  return m ? +m[1] : 0;
}

/** Shaped like a browser: claims Mozilla AND a real engine token. */
function browserShaped(ua: string): boolean {
  return /^Mozilla\/5\.0 \(/.test(ua) && /(AppleWebKit|Gecko)\//.test(ua);
}

function escapeHtml(s: string): string {
  return s.replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]!));
}

/** The page a blocked browser sees. Self-contained: the client can load nothing else. */
function blockedPage(rec: BanRecord): string {
  const code = escapeHtml(rec.code || 'AIS');
  const until = new Date(rec.until).toUTCString();
  return `<!doctype html><html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><meta name="robots" content="noindex">
<title>Access blocked · Alline</title><style>
:root{--bg:#f6f7f9;--card:#fff;--ink:#14161a;--ink2:#5b616b;--line:#e3e6eb;--accent:#ff453a}
@media (prefers-color-scheme:dark){:root{--bg:#0d0f12;--card:#16191e;--ink:#eef0f3;--ink2:#9aa1ab;--line:#262a31}}
*{box-sizing:border-box}body{margin:0;min-height:100vh;display:grid;place-items:center;padding:24px 16px;
background:var(--bg);color:var(--ink);font:15px/1.55 -apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif}
.c{max-width:440px;width:100%;background:var(--card);border:1px solid var(--line);border-radius:18px;padding:28px 24px}
h1{font-size:20px;margin:0 0 8px}p{margin:0 0 12px;color:var(--ink2)}
.code{display:inline-block;font:600 17px/1 ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;letter-spacing:.06em;
padding:10px 14px;border-radius:10px;border:1px solid var(--line);color:var(--ink);margin:4px 0 14px;user-select:all}
a{color:var(--accent)}small{color:var(--ink2)}</style></head><body><main class="c">
<h1>Access blocked</h1>
<p>Alline's security system blocked requests from your network because something about them looked automated or hostile.</p>
<div class="code">${code}</div>
<p>If this is a mistake, email <a href="mailto:support@allinechat.com?subject=${encodeURIComponent(rec.code || '')}">support@allinechat.com</a> with this code and we can see exactly what happened.</p>
<small>Lifts automatically: ${escapeHtml(until)}</small>
</main></body></html>`;
}

// ─── The guard ──────────────────────────────────────────────────────────────

type Seen = {
  last: number;
  trail: TrailEntry[];
  floodFirst: number; flood: number;
  fastFirst: number; fast: number;
  slowFirst: number; slow: number;
  pageFirst: number; pages: number; rendered: number;
  nameFirst: number; names: number;
  loginFirst: number; loginFails: number; limited: number;
};

export type Guard = {
  middleware: (req: Request, res: Response, next: NextFunction) => void;
  /** For the Socket.IO handshake, which never passes through Express. */
  allowHandshake: (req: IncomingMessage, username?: string | null) => boolean;
  /** The same decision from an address and the account it authenticated as. */
  allowSocket: (ip: string, username: string | null) => boolean;
  ban: (ip: string, reason: string, rule?: Rule, explain?: string) => BanRecord | null;
  unban: (ip: string) => boolean;
  list: () => BanRecord[];
  blocked: (ip: string) => BanRecord | null;
  /** Whether the forged-browser rule has armed itself yet. */
  status: () => { armed: boolean; banned: number; tracked: number };
};

export function createGuard(opts: {
  file: string;
  clientIp: (req: { headers: Record<string, any>; socket?: { remoteAddress?: string } }) => string;
  /** The username a request is signed in as, or null. Must be cheap. */
  identify?: (req: Request) => string | null;
  /** Addresses that must never be banned whatever they do. Empty in production. */
  allow?: string[];
  /** Called with every new ban — the hook alerting hangs off. Must not throw. */
  onBan?: (rec: BanRecord) => void;
  log?: (msg: string) => void;
  /** Tests inject these; production uses the real clock and resolver. */
  now?: () => number;
  verifyCrawler?: (ip: string, suffix: RegExp) => Promise<boolean | null>;
}): Guard {
  const log = opts.log || (() => {});
  const now = opts.now || Date.now;
  const allow = new Set((opts.allow || []).filter(Boolean));
  const identify = opts.identify || (() => null);
  const verifyCrawler = opts.verifyCrawler || reverseDnsVerify;

  const bans = new Map<string, BanRecord>();
  const seen = new Map<string, Seen>();
  const strikes = new Map<string, { n: number; last: number }>();
  const verified = new Map<string, { ok: boolean | null; at: number }>();
  let armed = false;

  const strikesFile = opts.file.replace(/blocked\.json$/, 'ais-strikes.json');
  const banLogFile = opts.file.replace(/blocked\.json$/, 'ais-bans.jsonl');

  // Bans survive a restart: a scanner banned at 03:00 is still banned after a
  // deploy at 03:05.
  try {
    const raw = JSON.parse(fs.readFileSync(opts.file, 'utf8'));
    if (Array.isArray(raw)) {
      for (const r of raw) {
        if (r && typeof r.ip === 'string' && typeof r.until === 'number' && r.until > now()) {
          bans.set(r.ip, r);
        }
      }
    }
  } catch { /* first run */ }
  try {
    const raw = JSON.parse(fs.readFileSync(strikesFile, 'utf8'));
    if (raw && typeof raw === 'object') {
      for (const [ip, s] of Object.entries(raw as Record<string, any>)) {
        if (s && typeof s.n === 'number' && now() - s.last < STRIKE_MEMORY_MS) strikes.set(ip, s);
      }
    }
  } catch { /* first run */ }

  let dirty = false;
  const writeAtomic = (file: string, body: string) => {
    const tmp = `${file}.tmp`;
    fs.writeFileSync(tmp, body, { mode: 0o600 });
    fs.renameSync(tmp, file);
  };
  const flush = () => {
    if (!dirty) return;
    dirty = false;
    try {
      writeAtomic(opts.file, JSON.stringify([...bans.values()], null, 2));
      writeAtomic(strikesFile, JSON.stringify(Object.fromEntries(strikes)));
    } catch (e) { log('guard: save failed ' + e); }
  };
  setInterval(flush, SAVE_DEBOUNCE_MS).unref();

  /** Append-only, so a code still resolves long after its ban expired. */
  function appendBanLog(rec: BanRecord) {
    try {
      fs.appendFileSync(banLogFile, JSON.stringify(rec) + '\n', { mode: 0o600 });
      const st = fs.statSync(banLogFile);
      if (st.size > BAN_LOG_MAX_BYTES) {
        const lines = fs.readFileSync(banLogFile, 'utf8').trim().split('\n');
        writeAtomic(banLogFile, lines.slice(-BAN_LOG_KEEP_LINES).join('\n') + '\n');
      }
    } catch (e) { log('guard: ban log failed ' + e); }
  }

  // Housekeeping: expire bans, forget idle addresses, age strikes.
  setInterval(() => {
    const t = now();
    for (const [ip, r] of bans) if (r.until <= t) { bans.delete(ip); dirty = true; }
    for (const [ip, s] of seen) if (t - s.last > NEVER_RENDERS.window) seen.delete(ip);
    for (const [ip, s] of strikes) if (t - s.last > STRIKE_MEMORY_MS) { strikes.delete(ip); dirty = true; }
    for (const [ip, v] of verified) if (t - v.at > VERIFY_TTL_MS) verified.delete(ip);
  }, MIN).unref();

  // ── Release queue ──────────────────────────────────────────────────────────
  // The admin panel is a separate process and cannot reach into this one's
  // memory. It drops addresses into unblock.json; we consume the file and empty
  // it. A release also forgives the strikes — whoever released it decided it
  // was a mistake, and a mistake should not escalate the next ban.
  const releaseFile = opts.file.replace(/blocked\.json$/, 'unblock.json');
  setInterval(() => {
    let wanted: unknown;
    try { wanted = JSON.parse(fs.readFileSync(releaseFile, 'utf8')); }
    catch { return; }
    if (!Array.isArray(wanted) || wanted.length === 0) return;
    let freed = 0;
    for (const ip of wanted) {
      if (typeof ip !== 'string') continue;
      if (bans.delete(ip)) freed++;
      strikes.delete(ip);
      seen.delete(ip);
      log(`guard: released ${ip}`);
    }
    try { fs.writeFileSync(releaseFile, '[]'); } catch { /* retried next tick */ }
    if (freed) { dirty = true; flush(); }
  }, 5000).unref();

  function track(ip: string): Seen {
    let s = seen.get(ip);
    if (!s) {
      if (seen.size >= MAX_TRACKED) {
        // Drop the quietest half rather than everything: a scanner mid-sweep
        // keeps its counters, and a flood of fresh addresses can't reset them.
        const byAge = [...seen.entries()].sort((a, b) => a[1].last - b[1].last);
        for (const [k] of byAge.slice(0, Math.floor(MAX_TRACKED / 2))) seen.delete(k);
      }
      const t = now();
      s = {
        last: t, trail: [],
        floodFirst: t, flood: 0, fastFirst: t, fast: 0, slowFirst: t, slow: 0,
        pageFirst: t, pages: 0, rendered: 0, nameFirst: t, names: 0,
        loginFirst: t, loginFails: 0, limited: 0,
      };
      seen.set(ip, s);
    }
    return s;
  }

  /** Reset a windowed counter if its window has passed, then count one. */
  function bump(s: Seen, first: 'floodFirst' | 'fastFirst' | 'slowFirst' | 'pageFirst' | 'nameFirst' | 'loginFirst',
                field: keyof Seen, window: number, t: number): number {
    if (t - (s[first] as number) > window) {
      (s as any)[first] = t;
      (s as any)[field] = 0;
      if (first === 'pageFirst') s.rendered = 0;
      if (first === 'loginFirst') { s.loginFails = 0; s.limited = 0; }
    }
    (s as any)[field] = (s[field] as number) + 1;
    return s[field] as number;
  }

  function ban(ip: string, reason: string, rule: Rule = 'manual', explain = reason,
               ctx?: { req?: Request; user?: string | null; trigger?: TrailEntry }): BanRecord | null {
    if (!ip || isInfrastructure(ip) || allow.has(ip)) return null;
    const t = now();
    const prior = strikes.get(ip);
    const n = (prior ? prior.n : 0) + 1;
    strikes.set(ip, { n, last: t });
    const steps = STEPS[SEVERITY[rule]];
    const dur = steps[Math.min(n - 1, steps.length - 1)];
    const s = seen.get(ip);
    const req = ctx?.req;
    const rec: BanRecord = {
      ip,
      until: t + dur,
      strikes: n,
      reason,
      firstSeen: bans.get(ip)?.firstSeen || t,
      hits: 0,
      code: newCode(),
      rule,
      explain,
      at: t,
      trigger: ctx?.trigger ? { ...ctx.trigger, host: req ? (req.hostname || header(req, 'host')) : undefined } : undefined,
      trail: s ? s.trail.slice() : [],
      user: ctx?.user ? String(ctx.user).toLowerCase() : null,
      country: req ? (header(req, 'cf-ipcountry') || null) : null,
    };
    bans.set(ip, rec);
    seen.delete(ip);
    dirty = true;
    appendBanLog(rec);
    try { opts.onBan?.(rec); } catch { /* alerting must never break a ban */ }
    log(`guard: BLOCKED ${ip} ${rec.code} for ${Math.round(dur / HOUR)}h — ${rule}: ${reason} (strike ${n})` +
        (rec.user ? ` [signed in as ${rec.user}]` : ''));
    return rec;
  }

  function refuse(req: Request, res: Response, rec: BanRecord) {
    rec.hits++;
    dirty = true;
    res.setHeader('Retry-After', String(Math.max(1, Math.ceil((rec.until - now()) / 1000))));
    res.setHeader('Cache-Control', 'no-store');
    if (rec.code) res.setHeader('X-AIS-Ref', rec.code);
    const wantsPage = header(req, 'sec-fetch-dest') === 'document' ||
      /text\/html/.test(header(req, 'accept'));
    if (wantsPage) {
      res.status(403).type('html').send(blockedPage(rec));
    } else {
      // The code and the expiry, nothing about the rule. The apps show the code.
      res.status(403).json({ error: 'blocked', code: rec.code || null, until: rec.until });
    }
  }

  /** Start (or reuse) a reverse-DNS check; ban when it comes back false. */
  function checkCrawler(ip: string, crawler: { name: string; verify?: RegExp }, req: Request, entry: TrailEntry) {
    if (!crawler.verify) return;
    const v = verified.get(ip);
    if (v && now() - v.at < VERIFY_TTL_MS) {
      if (v.ok === false) {
        ban(ip, `claims to be ${crawler.name}, reverse DNS disagrees`, 'impersonation',
          `Its user agent says ${crawler.name}'s crawler, but the address does not reverse-resolve to ` +
          `${crawler.name}'s published crawler domain. Genuine ${crawler.name} crawlers always do — ` +
          `this is someone borrowing the name to get through.`, { req, trigger: entry });
      }
      return;
    }
    verified.set(ip, { ok: null, at: now() });
    verifyCrawler(ip, crawler.verify).then((ok) => {
      // null = DNS could not answer. Never a reason to ban; ask again later.
      if (ok === null) { verified.delete(ip); return; }
      verified.set(ip, { ok, at: now() });
      if (ok === false && !bans.has(ip)) {
        ban(ip, `claims to be ${crawler.name}, reverse DNS disagrees`, 'impersonation',
          `Its user agent says ${crawler.name}'s crawler, but the address does not reverse-resolve to ` +
          `${crawler.name}'s published crawler domain. Genuine ${crawler.name} crawlers always do — ` +
          `this is someone borrowing the name to get through.`, { req, trigger: entry, user: null });
      }
    }).catch(() => { verified.delete(ip); });
  }

  function middleware(req: Request, res: Response, next: NextFunction) {
    let ip = '';
    try { ip = opts.clientIp(req); } catch { /* fall through unguarded */ }
    if (!ip || isInfrastructure(ip) || allow.has(ip)) return next();

    let user: string | null | undefined;
    const who = () => (user === undefined ? (user = safeIdentify(req)) : user);

    // Already blocked → refused, UNLESS it carries a valid session for an
    // account other than the one the ban was recorded against (see header).
    const active = bans.get(ip);
    if (active && active.until > now()) {
      const u = who();
      if (!u || (active.user && u.toLowerCase() === active.user)) return refuse(req, res, active);
    }

    const t = now();
    let p = req.path || '';
    try { p = decodeURIComponent(p); } catch { /* keep raw */ }
    const ua = header(req, 'user-agent').slice(0, 300);
    const method = req.method || 'GET';
    const host = (req.hostname || header(req, 'host') || '').toLowerCase();

    const s = track(ip);
    s.last = t;
    const entry: TrailEntry = { at: t, method, path: p.slice(0, 160), ua: ua.slice(0, 160) };
    s.trail.push(entry);
    if (s.trail.length > TRAIL_KEEP) s.trail.shift();

    const kill = (rule: Rule, reason: string, explain: string) => {
      const rec = ban(ip, reason, rule, explain, { req, user: who(), trigger: entry });
      if (rec) return refuse(req, res, rec);
      return next();      // an allowed address — let it through
    };

    // ── 1. Tripwires: everyone, signed in or not ──────────────────────────
    for (const re of TRIPWIRES) {
      if (re.test(p)) {
        return kill('tripwire', `probe ${p.slice(0, 80)}`,
          `Requested ${p.slice(0, 120)} — a path that only exists in someone else's software ` +
          `(secrets files, WordPress, PHP, source control). Nothing on Alline has ever linked to it ` +
          `and no Alline client asks for it, so a request for it is a search for something to steal.`);
      }
    }

    // Arm the forged-browser rule on the first proof that browser headers
    // survive the proxy chain. Checked before the signed-in exemption below:
    // our own web users are exactly the proof we want.
    if (!armed && chromiumMajor(ua) >= 90 && header(req, 'sec-fetch-mode') && header(req, 'accept-language')) {
      armed = true;
      log('guard: browser headers reach the origin — forged-browser rule armed');
    }

    const signedIn = !!who();
    const isPage = (method === 'GET' || method === 'HEAD') && !API_PREFIX.test(p) &&
      (PAGE_PATHS.test(p) || (SUBDOMAIN_PAGES.test(host) && !/\.[a-z0-9]{1,6}$/i.test(p)));

    // ── 2. Agent rules: anonymous traffic only ────────────────────────────
    // Our apps never request a web page — the web app is a browser, and the
    // native ones open pages in the system browser. So "AllineChat/…" asking
    // for a page is somebody borrowing the name to skip the rules below.
    if (!signedIn && OWN_APP.test(ua) && isPage) {
      return kill('forged-browser', `claims to be the Alline app, asked for ${p.slice(0, 40) || '/'}`,
        `Its user agent says it is the Alline app ("${ua.slice(0, 60)}"), but it asked for the web ` +
        `page ${p || '/'}. The Alline apps never fetch web pages, so this is something using the ` +
        `app's name to get past the checks that apply to everything else.`);
    }
    if (!signedIn && !OWN_APP.test(ua)) {
      // Crawlers first: a scanner borrowing Googlebot's name should meet the
      // DNS check (and be banned as an impersonator), and Stripe's merchant
      // scanner has "scanner" in its URL but is a service this site uses.
      const crawler = CRAWLERS.find((c) => c.re.test(ua));
      if (crawler) {
        checkCrawler(ip, crawler, req, entry);
        if (bans.has(ip)) return refuse(req, res, bans.get(ip)!);
        if (!CRAWLER_SURFACE.some((re) => re.test(p))) {
          // Refused, not banned: see the header comment.
          res.setHeader('Cache-Control', 'no-store');
          return res.status(403).type('text/plain').send('Forbidden');
        }
        return next();
      }
      if (SCANNER_AGENTS.some((re) => re.test(ua))) {
        return kill('scanner-agent', `scanner agent: ${ua.slice(0, 60)}`,
          `Its own user agent names a scanning or exploit tool ("${ua.slice(0, 80)}"). ` +
          `Tools like this sweep the internet looking for weaknesses to use.`);
      }
      if (HARVESTER_AGENTS.some((re) => re.test(ua))) {
        return kill('harvester-agent', `harvester agent: ${ua.slice(0, 60)}`,
          `Its own user agent names an AI, SEO or data-harvesting crawler ("${ua.slice(0, 80)}"). ` +
          `They copy content and map sites for someone else's product; Alline is not available to them.`);
      }
      if (isPage && (!ua.trim() || LIBRARY_AGENTS.some((re) => re.test(ua)))) {
        return kill('library-client', `library client on ${p.slice(0, 40)}: ${ua.slice(0, 40) || '(no agent)'}`,
          `Asked for the web page ${p || '/'} as ${ua ? `"${ua.slice(0, 60)}"` : 'a client that sent no user agent at all'} — ` +
          `a script, command-line tool or automated browser, not a person. Alline's own apps never ` +
          `request web pages, so this can't be one of them.`);
      }
      if (armed && isHttpsVisit(req)) {
        const cr = chromiumMajor(ua);
        const fx = firefoxMajor(ua);
        const webview = /; wv\)/.test(ua);
        const missingFetch = !header(req, 'sec-fetch-site') && !header(req, 'sec-fetch-mode') && !header(req, 'sec-fetch-dest');
        if (!webview && ((cr >= 90 && !/headless/i.test(ua)) || fx >= 100) && missingFetch) {
          return kill('forged-browser', `claims ${cr ? 'Chrome ' + cr : 'Firefox ' + fx}, no Sec-Fetch headers`,
            `Its user agent claims ${cr ? 'Chrome ' + cr : 'Firefox ' + fx}, but the request carried none of the ` +
            `Sec-Fetch headers that browser has sent on every request since ${cr ? '2019' : '2021'}. ` +
            `A real ${cr ? 'Chrome' : 'Firefox'} cannot leave them out; a script copying its name can.`);
        }
        if (isPage && browserShaped(ua) && !header(req, 'accept-language')) {
          return kill('forged-browser', `browser-shaped agent, no Accept-Language`,
            `Asked for the page ${p || '/'} claiming to be a browser, but sent no Accept-Language header. ` +
            `Every real browser sends one with every page it loads; scripts that copy a browser's ` +
            `name usually forget it.`);
        }
      }
    }

    // ── 3. Counters ───────────────────────────────────────────────────────
    if (!signedIn) {
      if (bump(s, 'floodFirst', 'flood', FLOOD.window, t) > FLOOD.max) {
        return kill('flood', `${s.flood} requests in a minute`,
          `Made more than ${FLOOD.max} requests inside one minute. Loading the whole Alline web app ` +
          `takes about 80; this volume is a flood or a scraper running flat out.`);
      }
      if (isPage) {
        bump(s, 'pageFirst', 'pages', NEVER_RENDERS.window, t);
        if (s.pages >= NEVER_RENDERS.pages && s.rendered === 0) {
          return kill('never-renders', `${s.pages} pages, never rendered one`,
            `Opened ${s.pages} web pages in the last day without ever fetching a single stylesheet, ` +
            `script, font or the app socket. A browser that shows a page has to fetch those; ` +
            `something reading the raw HTML does not. Nothing rendered these pages.`);
        }
      } else if (RENDER_EVIDENCE.test(p)) {
        s.rendered++;
      }
      if (/^\/api\/username-free\//.test(p)) {
        if (bump(s, 'nameFirst', 'names', USERNAME_WALK.window, t) > USERNAME_WALK.max) {
          return kill('username-walk', `${s.names} username checks in 10 min`,
            `Asked whether ${s.names} different usernames were taken within ten minutes. Someone ` +
            `choosing a name tries a handful; this is a list being run to discover who has an account.`);
        }
      }
    }

    // ── 4. Judged by the answer it got ────────────────────────────────────
    res.on('finish', () => {
      entry.status = res.statusCode;
      if (bans.has(ip)) return;
      const code = res.statusCode;
      const t2 = now();

      if (p === '/login' && method === 'POST' && !signedIn) {
        if (code === 429) {
          if (bump(s, 'loginFirst', 'limited', LOGIN.window, t2) >= LOGIN.limited) {
            ban(ip, `hit the login limit ${s.limited} times`, 'login-bruteforce',
              `Ran into the login rate limit ${s.limited} times inside fifteen minutes — over ` +
              `${s.limited * 10} sign-in attempts. That is password guessing, not a forgotten password.`,
              { req, user: null, trigger: entry });
          }
          return;
        }
        if (code === 400 || code === 401 || code === 403) {
          if (bump(s, 'loginFirst', 'loginFails', LOGIN.window, t2) >= LOGIN.fails) {
            ban(ip, `${s.loginFails} failed logins`, 'login-bruteforce',
              `Failed to sign in ${s.loginFails} times inside fifteen minutes. A person who has forgotten ` +
              `a password stops long before that; a guessing script does not.`,
              { req, user: null, trigger: entry });
          }
          return;
        }
      }

      if (!SWEEP_CODES.has(code)) return;
      if (signedIn) {
        if (code !== 404) return;
        if (bump(s, 'fastFirst', 'fast', SWEEP_SIGNED_IN.window, t2) >= SWEEP_SIGNED_IN.max) {
          ban(ip, `sweep while signed in — ${s.fast} misses`, 'sweep',
            `While signed in, requested ${s.fast} addresses that do not exist inside two minutes. ` +
            `No Alline client does that; a script walking the server's paths with a stolen or ` +
            `borrowed session does.`, { req, user: who(), trigger: entry });
        }
        return;
      }
      // A stale session token retrying is our own app, not a walker: its 401s
      // don't count. Its 404s and 403s still do.
      if (code === 401 && (OWN_APP.test(ua) || /okhttp/i.test(ua))) return;
      // A 403 on media is an expired signed link — a normal client condition.
      // Media ids are random, so there is nothing there to walk anyway.
      if (code === 403 && /^\/(images|videos|audio|files|avatars|media)\//i.test(p)) return;
      const fast = bump(s, 'fastFirst', 'fast', SWEEP_FAST.window, t2);
      // The patient window counts only 403/404: a browser tab left open on an
      // expired session collects 401s slowly forever, and is not walking.
      const slow = code === 401 ? s.slow : bump(s, 'slowFirst', 'slow', SWEEP_SLOW.window, t2);
      if (fast >= SWEEP_FAST.max || slow >= SWEEP_SLOW.max) {
        const n = fast >= SWEEP_FAST.max ? fast : slow;
        const span = fast >= SWEEP_FAST.max ? 'two minutes' : 'half an hour';
        ban(ip, `sweep — ${n} misses in ${span}`, 'sweep',
          `Got ${n} "not found" or "not allowed" answers inside ${span}. Real visitors follow ` +
          `links that exist; this was trying addresses to see which ones answer.`,
          { req, user: null, trigger: entry });
      }
    });

    next();
  }

  function safeIdentify(req: Request): string | null {
    try { return identify(req) || null; } catch { return null; }
  }

  function allowSocket(ip: string, username: string | null): boolean {
    if (!ip || isInfrastructure(ip) || allow.has(ip)) return true;
    const rec = bans.get(ip);
    if (!rec || rec.until <= now()) return true;
    // Same rule as the HTTP path: another account's valid session passes.
    if (username && (!rec.user || username.toLowerCase() !== rec.user)) return true;
    rec.hits++;
    dirty = true;
    return false;
  }

  function allowHandshake(req: IncomingMessage, username: string | null = null): boolean {
    let ip = '';
    try { ip = opts.clientIp(req as any); } catch { return true; }
    return allowSocket(ip, username);
  }

  return {
    middleware,
    allowHandshake,
    allowSocket,
    ban: (ip, reason, rule = 'manual', explain = reason) => ban(ip, reason, rule, explain),
    unban: (ip: string) => {
      const ok = bans.delete(ip);
      strikes.delete(ip);
      if (ok) dirty = true;
      return ok;
    },
    list: () => [...bans.values()].sort((a, b) => b.until - a.until),
    blocked: (ip: string) => {
      const r = bans.get(ip);
      return r && r.until > now() ? r : null;
    },
    status: () => ({ armed, banned: bans.size, tracked: seen.size }),
  };
}

/**
 * The browser-side scheme, from Cloudflare's cf-visitor. Browsers only send
 * Sec-Fetch-* to secure origins, so a plain-HTTP request is never judged for
 * missing them — it would ban every visitor who typed the bare domain.
 * No cf-visitor at all means we cannot tell, so it is not judged either.
 */
function isHttpsVisit(req: Request): boolean {
  const v = header(req, 'cf-visitor');
  if (!v) return false;
  try { return JSON.parse(v).scheme === 'https'; } catch { return false; }
}

/**
 * Forward-confirmed reverse DNS, the method Google, Bing and Apple document
 * for verifying their crawlers: the address must resolve to a host in their
 * domain, AND that host must resolve back to the same address.
 *
 * @returns true genuine · false impersonator · null DNS could not answer
 */
async function reverseDnsVerify(ip: string, suffix: RegExp): Promise<boolean | null> {
  const timeout = new Promise<null>((r) => setTimeout(() => r(null), VERIFY_TIMEOUT_MS).unref());
  const check = (async (): Promise<boolean | null> => {
    let names: string[];
    try { names = await dns.promises.reverse(ip); }
    catch (e: any) {
      // No PTR record at all is an answer: every genuine crawler has one.
      if (e && (e.code === 'ENOTFOUND' || e.code === 'ENODATA')) return false;
      return null;
    }
    const host = names.find((n) => suffix.test(n));
    if (!host) return false;
    try {
      const back = await dns.promises.lookup(host, { all: true });
      return back.some((a) => a.address === ip);
    } catch (e: any) {
      if (e && (e.code === 'ENOTFOUND' || e.code === 'ENODATA')) return false;
      return null;
    }
  })();
  return Promise.race([check, timeout]);
}
