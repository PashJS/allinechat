// ═══════════════════════════════════════════════════════════════════════════
//  WatchTogether — turning a pasted link into something we can play
// ═══════════════════════════════════════════════════════════════════════════
//
// The rule: whatever plays, it plays in OUR player with OUR controls. So a link
// resolves to one of exactly two things —
//
//   native   a direct media URL (mp4, webm, mov, HLS …) for the app's player;
//   youtube  a video id, played by YouTube's engine with every piece of its
//            own interface hidden under ours.
//
// Order of attempts: YouTube links → URLs that are plainly media files → the
// page itself, read for the video it publishes (og:video, twitter:player:
// stream, a <video> tag). Most sites that share video publish one of those so
// their links preview properly elsewhere; that is what makes "paste any link"
// work for far more than YouTube.
//
// What cannot work, and is refused up front with a reason rather than after
// someone has been invited: DRM services (Netflix, Disney+ …), pages that
// publish no video, videos whose owner disabled embedding.
//
// ── SSRF ────────────────────────────────────────────────────────────────────
//
// This makes the server fetch a URL a user typed. Left naive, that is a way to
// make it fetch http://127.0.0.1:7880, the cloud metadata address, or anything
// on the private network. So every hop — the first request and each redirect —
// resolves the host, refuses private, loopback, link-local, multicast and
// reserved addresses, and then CONNECTS TO THE ADDRESS IT CHECKED (a pinned
// lookup), so a DNS answer that changes between the check and the connection
// (rebinding) cannot sneak one past.

import dns from 'dns';
import http from 'http';
import https from 'https';
import net from 'net';
import type { WatchMedia } from './watch';

export type Resolved = { ok: true; media: WatchMedia } | { ok: false; reason: string };

const MEDIA_EXT = /\.(mp4|m4v|webm|mov|mkv|ogv|m3u8|mpd)(?:[?#]|$)/i;
const MEDIA_TYPES = /^(video\/|application\/(vnd\.apple\.mpegurl|x-mpegurl|dash\+xml)|audio\/mpegurl)/i;
const MAX_PAGE_BYTES = 1_500_000;
const TIMEOUT_MS = 7000;
const MAX_REDIRECTS = 4;
const CACHE_MS = 10 * 60 * 1000;

/** Services whose video is DRM-locked — say so instead of failing mysteriously. */
const DRM_HOSTS = /(^|\.)(netflix\.com|disneyplus\.com|hulu\.com|primevideo\.com|max\.com|hbomax\.com|tv\.apple\.com|paramountplus\.com|peacocktv\.com|crunchyroll\.com|spotify\.com)$/i;

// ─── YouTube ────────────────────────────────────────────────────────────────

/** The 11-character id from any YouTube URL shape, or null. */
export function youtubeId(raw: string): string | null {
  let u: URL;
  try { u = new URL(raw); } catch { return null; }
  const host = u.hostname.replace(/^www\.|^m\.|^music\./, '').toLowerCase();
  const ok = (id: string | null | undefined) => (id && /^[A-Za-z0-9_-]{11}$/.test(id) ? id : null);
  if (host === 'youtu.be') return ok(u.pathname.split('/')[1]);
  if (host === 'youtube.com' || host === 'youtube-nocookie.com') {
    if (u.pathname === '/watch') return ok(u.searchParams.get('v'));
    const m = /^\/(shorts|embed|live|v|e)\/([^/?#]+)/.exec(u.pathname);
    if (m) return ok(m[2]);
  }
  return null;
}

// ─── Addresses ──────────────────────────────────────────────────────────────

/** True for anything that is not a plain public unicast address. */
export function isPrivateAddress(ip: string): boolean {
  let a = ip.trim().toLowerCase();
  if (a.startsWith('::ffff:')) a = a.slice(7);                 // IPv4-mapped
  if (net.isIPv4(a)) {
    const [p, q] = a.split('.').map(Number);
    return p === 0 || p === 10 || p === 127 ||
      (p === 100 && q >= 64 && q <= 127) ||                    // CGNAT
      (p === 169 && q === 254) ||                              // link-local, cloud metadata
      (p === 172 && q >= 16 && q <= 31) ||
      (p === 192 && q === 168) ||
      (p === 192 && q === 0) || (p === 198 && (q === 18 || q === 19)) ||
      p >= 224;                                                // multicast + reserved
  }
  if (net.isIPv6(a)) {
    return a === '::' || a === '::1' ||
      /^f[cd]/.test(a) ||                                      // unique local
      /^fe[89ab]/.test(a) ||                                   // link-local
      /^ff/.test(a) ||                                         // multicast
      a.startsWith('64:ff9b:') || a.startsWith('2001:db8');
  }
  return true;                                                 // not an IP at all: refuse
}

type Lookup = (host: string) => Promise<string[]>;
const systemLookup: Lookup = async (host) =>
  (await dns.promises.lookup(host, { all: true })).map((r) => r.address);

// ─── Fetching, safely ───────────────────────────────────────────────────────

type Fetched = { url: string; status: number; type: string; body: string };

export type FetchFn = (url: string, opts: { lookup: Lookup; head?: boolean }) => Promise<Fetched>;

/**
 * A dns.lookup stand-in that always answers with the address we validated.
 *
 * Node calls it in two shapes: `{ all: true }` wants an ARRAY of
 * `{ address, family }` (Node 20 asks this way, for happy-eyeballs), anything
 * else wants `(err, address, family)`. Answering the first shape with the
 * second made every page fetch fail with "Invalid IP address: undefined".
 */
export function pinnedLookup(address: string) {
  const family = net.isIPv6(address) ? 6 : 4;
  return (_host: string, opts: any, cb: any) => {
    const done = typeof opts === 'function' ? opts : cb;
    if (opts && typeof opts === 'object' && opts.all) done(null, [{ address, family }]);
    else done(null, address, family);
  };
}

/** One request to one validated address. Follows no redirects itself. */
function requestOnce(url: URL, address: string, head: boolean): Promise<{ status: number; type: string; location?: string; body: string }> {
  return new Promise((resolve, reject) => {
    const mod = url.protocol === 'https:' ? https : http;
    const req = mod.request({
      protocol: url.protocol,
      hostname: url.hostname,
      port: url.port || (url.protocol === 'https:' ? 443 : 80),
      path: url.pathname + url.search,
      method: head ? 'HEAD' : 'GET',
      servername: net.isIP(url.hostname) ? undefined : url.hostname,
      // The pinned lookup: connect to the address we checked, whatever DNS says now.
      lookup: pinnedLookup(address),
      headers: {
        'User-Agent': 'Mozilla/5.0 (compatible; AllineWatchTogether/1.0; +https://allinechat.com)',
        'Accept': 'text/html,application/xhtml+xml,video/*;q=0.9,*/*;q=0.5',
        'Accept-Language': 'en',
      },
      timeout: TIMEOUT_MS,
    } as any, (res) => {
      const status = res.statusCode || 0;
      const type = String(res.headers['content-type'] || '');
      const location = typeof res.headers.location === 'string' ? res.headers.location : undefined;
      if (head || status >= 300 || !/text\/html|application\/xhtml/i.test(type)) {
        res.resume();
        return resolve({ status, type, location, body: '' });
      }
      let size = 0;
      const chunks: Buffer[] = [];
      res.on('data', (c: Buffer) => {
        size += c.length;
        if (size > MAX_PAGE_BYTES) { req.destroy(); return; }
        chunks.push(c);
      });
      res.on('end', () => resolve({ status, type, location, body: Buffer.concat(chunks).toString('utf8') }));
      res.on('close', () => resolve({ status, type, location, body: Buffer.concat(chunks).toString('utf8') }));
    });
    req.on('timeout', () => req.destroy(new Error('timeout')));
    req.on('error', reject);
    req.end();
  });
}

export const safeFetch: FetchFn = async (start, { lookup, head }) => {
  let current = start;
  for (let hop = 0; hop <= MAX_REDIRECTS; hop++) {
    const url = new URL(current);
    if (url.protocol !== 'https:' && url.protocol !== 'http:') throw new Error('only http and https');
    if (url.port && url.port !== '80' && url.port !== '443') throw new Error('unusual port');
    if (url.username || url.password) throw new Error('credentials in URL');
    const addrs = net.isIP(url.hostname) ? [url.hostname] : await lookup(url.hostname);
    if (!addrs.length || addrs.some(isPrivateAddress)) throw new Error('private address');
    // EVERY address was checked above; connect to an IPv4 one when there is
    // one. The server has no IPv6 route, and many hosts list IPv6 first —
    // picking it meant hanging until the timeout.
    const r = await requestOnce(url, addrs.find((a) => net.isIPv4(a)) || addrs[0], !!head);
    if (r.status >= 300 && r.status < 400 && r.location) {
      current = new URL(r.location, url).href;
      continue;
    }
    return { url: url.href, status: r.status, type: r.type, body: r.body };
  }
  throw new Error('too many redirects');
};

// ─── Reading a page ─────────────────────────────────────────────────────────

function decodeEntities(s: string): string {
  return s.replace(/&amp;/g, '&').replace(/&quot;/g, '"').replace(/&#39;|&#x27;/g, "'")
    .replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&#(\d+);/g, (_, n) => String.fromCharCode(+n));
}

/** Every <meta property|name="key" content="…"> on the page, in order. */
function metas(html: string): Map<string, string[]> {
  const out = new Map<string, string[]>();
  const re = /<meta\b[^>]*>/gi;
  let m: RegExpExecArray | null;
  while ((m = re.exec(html))) {
    const tag = m[0];
    const key = /\b(?:property|name|itemprop)\s*=\s*["']([^"']+)["']/i.exec(tag)?.[1]?.toLowerCase();
    const val = /\bcontent\s*=\s*["']([^"']*)["']/i.exec(tag)?.[1];
    if (!key || val === undefined) continue;
    const list = out.get(key) || [];
    list.push(decodeEntities(val.trim()));
    out.set(key, list);
  }
  return out;
}

export function pageCandidates(html: string, base: string): { videos: string[]; title?: string; poster?: string } {
  const meta = metas(html);
  const pick = (...keys: string[]) => keys.flatMap((k) => meta.get(k) || []);
  const abs = (u: string) => { try { return new URL(u, base).href; } catch { return ''; } };
  const videos = [
    ...pick('og:video:secure_url', 'og:video:url', 'og:video', 'twitter:player:stream', 'contenturl'),
    ...[...html.matchAll(/<(?:video|source)\b[^>]*\bsrc\s*=\s*["']([^"']+)["']/gi)].map((x) => decodeEntities(x[1])),
    // Embedded YouTube players count too.
    ...[...html.matchAll(/(?:youtube\.com\/embed\/|youtube-nocookie\.com\/embed\/)([A-Za-z0-9_-]{11})/g)]
      .map((x) => 'https://www.youtube.com/watch?v=' + x[1]),
  ].map(abs).filter((u) => /^https?:\/\//.test(u));
  const title = pick('og:title', 'twitter:title')[0] ||
    decodeEntities(/<title[^>]*>([^<]{1,300})<\/title>/i.exec(html)?.[1]?.trim() || '') || undefined;
  const poster = pick('og:image:secure_url', 'og:image', 'twitter:image').map(abs).find(Boolean);
  return { videos: [...new Set(videos)], title, poster };
}

// ─── The resolver ───────────────────────────────────────────────────────────

export type ResolverDeps = {
  fetch?: FetchFn;
  lookup?: Lookup;
  /** YouTube oEmbed: title + whether embedding is allowed. */
  oembed?: (id: string) => Promise<{ status: number; title?: string }>;
};

const cache = new Map<string, { at: number; r: Resolved }>();

function fileTitle(u: string): string {
  try {
    const name = decodeURIComponent(new URL(u).pathname.split('/').pop() || '');
    return name.replace(MEDIA_EXT, '').replace(/[._-]+/g, ' ').trim().slice(0, 120) || 'Video';
  } catch { return 'Video'; }
}

export async function resolveMedia(raw: string, deps: ResolverDeps = {}): Promise<Resolved> {
  const fetchFn = deps.fetch || safeFetch;
  const lookup = deps.lookup || systemLookup;
  let input = String(raw || '').trim();
  if (!input) return { ok: false, reason: 'Paste a link to a video' };
  if (input.length > 2048) return { ok: false, reason: 'That link is too long' };
  if (!/^[a-z][a-z0-9+.-]*:\/\//i.test(input)) input = 'https://' + input;
  let url: URL;
  try { url = new URL(input); } catch { return { ok: false, reason: 'That isn’t a link' }; }
  if (url.protocol !== 'https:' && url.protocol !== 'http:') return { ok: false, reason: 'Only web links can be played' };
  if (DRM_HOSTS.test(url.hostname)) {
    return { ok: false, reason: 'That service locks its videos with DRM, so they can only play in its own app' };
  }

  const hit = cache.get(url.href);
  if (hit && Date.now() - hit.at < CACHE_MS) return hit.r;
  const done = (r: Resolved) => { cache.set(url.href, { at: Date.now(), r }); if (cache.size > 500) cache.clear(); return r; };

  // 1. YouTube.
  const yt = youtubeId(url.href);
  if (yt) return done(await youtubeMedia(yt, url.href, deps));

  // 2. A plain media file.
  if (MEDIA_EXT.test(url.pathname)) {
    return done({ ok: true, media: { type: 'native', src: url.href, title: fileTitle(url.href) } });
  }

  // 3. The page — or a media file that just doesn't say so in its name.
  let page: Fetched;
  try { page = await fetchFn(url.href, { lookup }); }
  catch (e: any) {
    return done({ ok: false, reason: /private address|port|credentials/.test(String(e?.message))
      ? 'That address can’t be reached from Alline'
      : 'Couldn’t open that link' });
  }
  if (page.status >= 400) return done({ ok: false, reason: `That page answered ${page.status}` });
  if (MEDIA_TYPES.test(page.type)) {
    return done({ ok: true, media: { type: 'native', src: page.url, title: fileTitle(page.url), page: url.href } });
  }
  const c = pageCandidates(page.body, page.url);
  for (const v of c.videos) {
    const id = youtubeId(v);
    if (id) {
      const r = await youtubeMedia(id, url.href, deps);
      if (r.ok) return done(r);
      continue;
    }
    if (MEDIA_EXT.test(new URL(v).pathname)) {
      return done({ ok: true, media: { type: 'native', src: v, title: c.title || fileTitle(v), poster: c.poster, page: url.href } });
    }
    // A candidate with no telling extension: ask what it is (HEAD, same SSRF guard).
    try {
      const h = await fetchFn(v, { lookup, head: true });
      if (h.status < 400 && MEDIA_TYPES.test(h.type)) {
        return done({ ok: true, media: { type: 'native', src: h.url, title: c.title || 'Video', poster: c.poster, page: url.href } });
      }
    } catch { /* try the next candidate */ }
  }
  return done({ ok: false, reason: 'That page doesn’t share a video that can be played outside the site' });
}

async function youtubeMedia(id: string, page: string, deps: ResolverDeps): Promise<Resolved> {
  const poster = `https://i.ytimg.com/vi/${id}/hqdefault.jpg`;
  let title = 'YouTube video';
  try {
    const o = deps.oembed ? await deps.oembed(id) : await defaultOembed(id);
    if (o.status === 401 || o.status === 403) {
      return { ok: false, reason: 'The owner of that video doesn’t allow it to be played outside YouTube' };
    }
    if (o.status === 404 || o.status === 400) return { ok: false, reason: 'That YouTube video is private or doesn’t exist' };
    if (o.title) title = o.title;
  } catch { /* oEmbed unreachable: still playable, just untitled */ }
  return { ok: true, media: { type: 'youtube', src: id, title: title.slice(0, 200), poster, page } };
}

function defaultOembed(id: string): Promise<{ status: number; title?: string }> {
  return new Promise((resolve, reject) => {
    const u = 'https://www.youtube.com/oembed?format=json&url=' +
      encodeURIComponent('https://www.youtube.com/watch?v=' + id);
    const req = https.get(u, { timeout: TIMEOUT_MS }, (res) => {
      const chunks: Buffer[] = [];
      res.on('data', (c: Buffer) => { if (chunks.length < 64) chunks.push(c); });
      res.on('end', () => {
        let title: string | undefined;
        try { title = JSON.parse(Buffer.concat(chunks).toString('utf8')).title; } catch { /* non-JSON error page */ }
        resolve({ status: res.statusCode || 0, title });
      });
    });
    req.on('timeout', () => req.destroy(new Error('timeout')));
    req.on('error', reject);
  });
}
