"use strict";
// What the client actually DID — read from the Apache access log.
//
// classify.js guesses from the user agent, which is a string the client types
// about itself. This file ignores what a client claims and looks at its
// behaviour instead, because behaviour is expensive to fake:
//
//   • A browser that rendered a page MUST have fetched that page's stylesheet,
//     its scripts and its fonts, within a second or two of the page itself.
//     A crawler takes the HTML and leaves.
//   • The web app opens a socket. A scraper has no reason to.
//   • A client that asks for /.env or /wp-admin has no innocent explanation.
//   • A client that walks hundreds of distinct paths is enumerating, whatever
//     device it says it is.
//
// Nothing new is collected or stored to do this. Apache has been writing these
// lines all along; the panel simply never read them. No address is recorded
// here, so the promise in visits.js holds exactly as before: an anonymous
// visitor stays anonymous, and two of them remain indistinguishable.
//
// ── The limits, stated plainly ────────────────────────────────────────────
//
// Evidence is joined to a visit by user agent and time, because a visit row
// carries no other handle. So two clients sharing an agent string inside the
// same couple of minutes are one client as far as this file can tell.
//
// A returning visitor has the page's assets cached and refetches none of them.
// That is why "no assets" is only an accusation when the agent has NEVER
// fetched one, across every request in the log; a single assetless visit is
// reported as unknown, not as a bot.
//
// And a headless browser that really renders pages passes every test here. It
// costs the operator actual money, which is the point — nothing in this log is
// paying it today. What this file cannot do, ever, is prove a human.

const fs = require("fs");
const path = require("path");
const zlib = require("zlib");

const LOG_DIR = "/var/log/apache2";
/** allinechat-access.log, .log.1, .log.2.gz … and the old ssl-access ones. */
const LOG_MATCH = /^allinechat(-ssl)?-access\.log/;

const LINE =
  /^(\S+) \S+ \S+ \[([^\]]+)\] "(\S+) ([^ "]*)[^"]*" (\d+) (\S+) "([^"]*)" "(.*)"$/;

const MONTH = {
  Jan: 0, Feb: 1, Mar: 2, Apr: 3, May: 4, Jun: 5,
  Jul: 6, Aug: 7, Sep: 8, Oct: 9, Nov: 10, Dec: 11,
};

/**
 * Paths with no innocent explanation — the guard's own list, not a copy.
 *
 * The chat server bans on TRIPWIRES in server/src/guard.ts; this process runs
 * beside its compiled output, so it reads the very same array and the panel
 * can never call something an attack that the guard let through, or miss one
 * the guard banned. The fallback exists only for a checkout where dist/ has
 * not been built: there the panel says so rather than guessing.
 */
let ATTACK = [];
let ATTACK_SOURCE = "guard";
try {
  ATTACK = require("../dist/guard").TRIPWIRES || [];
} catch (_) {
  ATTACK_SOURCE = "unavailable";
}

const ASSET = /\.(css|js|mjs|woff2?|ttf|otf|svg|png|ico|jpe?g|webp|gif|wav|mp3|map)(\?|$)/i;
const SOCKET = /^\/socket\.io\//;

/** How long after a page view its subresources may still count as that load. */
const WINDOW_BEFORE_MS = 20 * 1000;
const WINDOW_AFTER_MS = 90 * 1000;

/** Re-read the logs at most this often; the panel polls, the logs do not move. */
const CACHE_MS = 30 * 1000;

function stampToMs(s) {
  const m = /^(\d{2})\/(\w{3})\/(\d{4}):(\d{2}):(\d{2}):(\d{2}) ([+-])(\d{2})(\d{2})$/.exec(s);
  if (!m || !(m[2] in MONTH)) return NaN;
  const local = Date.UTC(+m[3], MONTH[m[2]], +m[1], +m[4], +m[5], +m[6]);
  const offset = (m[7] === "+" ? 1 : -1) * ((+m[8]) * 60 + (+m[9])) * 60000;
  return local - offset;
}

/**
 * The join key between a visit row and a log line.
 *
 * recordVisit() in server/src/index.ts stores the agent CUT TO 180 CHARACTERS,
 * while the log keeps it whole, so the two only ever match on that prefix.
 * Apache writes "-" where no agent was sent; a visit row writes "". Two long
 * agents that agree for 180 characters therefore count as one client here —
 * the same conflation the recorder already imposes, not a new one.
 */
const UA_KEY_MAX = 180;
function uaKey(ua) {
  const s = ua === "-" ? "" : String(ua || "");
  return s.slice(0, UA_KEY_MAX);
}

function kindOf(url) {
  if (SOCKET.test(url)) return "sock";
  if (ASSET.test(url)) return "asset";
  return "page";
}

let cache = { key: "", at: 0, data: null };

function logFiles() {
  try {
    return fs.readdirSync(LOG_DIR).filter((n) => LOG_MATCH.test(n)).sort();
  } catch (_) {
    return [];                            // not readable here — caller degrades
  }
}

function cacheKey(files) {
  return files.map((n) => {
    try {
      const st = fs.statSync(path.join(LOG_DIR, n));
      return n + ":" + st.size + ":" + st.mtimeMs;
    } catch (_) { return n + ":?"; }
  }).join("|");
}

/**
 * Index every logged request by user agent.
 *
 * @returns {{byUa: Map<string, object>, from: number, to: number, lines: number}|null}
 *   null when the log cannot be read at all, which the caller must report as
 *   "no evidence" rather than as a clean bill of health.
 */
function index() {
  const files = logFiles();
  if (!files.length) return null;
  const key = cacheKey(files);
  if (cache.data && cache.key === key && Date.now() - cache.at < CACHE_MS) return cache.data;

  const byUa = new Map();
  let from = Infinity, to = -Infinity, lines = 0;

  for (const name of files) {
    let buf;
    try { buf = fs.readFileSync(path.join(LOG_DIR, name)); } catch (_) { continue; }
    if (name.endsWith(".gz")) {
      try { buf = zlib.gunzipSync(buf); } catch (_) { continue; }
    }
    for (const line of buf.toString("utf8").split("\n")) {
      const m = LINE.exec(line);
      if (!m) continue;
      const uaRaw = m[8];
      if (/internal dummy connection/.test(uaRaw)) continue;  // Apache talking to itself
      const ua = uaKey(uaRaw);
      const t = stampToMs(m[2]);
      if (!Number.isFinite(t)) continue;
      const url = (m[4] || "").split("?")[0];
      const status = +m[5];
      lines++;
      if (t < from) from = t;
      if (t > to) to = t;

      let o = byUa.get(ua);
      if (!o) {
        o = { ev: [], paths: new Set(), attack: 0, assets: 0, sock: 0, notMod: 0, total: 0 };
        byUa.set(ua, o);
      }
      const k = kindOf(url);
      o.ev.push({ t, k, s: status });
      o.total++;
      if (o.paths.size < 600) o.paths.add(url);
      if (k === "asset") o.assets++;
      else if (k === "sock") o.sock++;
      if (status === 304) o.notMod++;
      if (ATTACK.some((re) => re.test(url))) o.attack++;
    }
  }
  for (const o of byUa.values()) o.ev.sort((a, b) => a.t - b.t);

  const data = { byUa, from, to, lines };
  cache = { key, at: Date.now(), data };
  return data;
}

/**
 * Evidence for ONE visit, and the verdict it supports.
 *
 * @param {{at:number, ua:string}} visit
 * @param {{uaVisits:number, namedBot:boolean}} ctx
 *   uaVisits — how many visit rows share this agent, so "never fetched an
 *   asset" can be weighed against how many chances it had.
 *   namedBot — classify.js recognised the agent as a self-identifying crawler.
 */
function forVisit(visit, ctx) {
  const ix = index();
  const ua = uaKey(visit.ua);
  if (!ix) {
    return { kind: "Unknown", confidence: 0, why: ["the access log is not readable from here"], stats: null };
  }
  const o = ix.byUa.get(ua);
  if (!o || visit.at < ix.from - WINDOW_AFTER_MS) {
    return {
      kind: "Unknown", confidence: 0, stats: null,
      why: [visit.at < ix.from
        ? "this visit is older than the oldest log line kept"
        : "no logged request matches this agent"],
    };
  }

  // Requests belonging to THIS page load.
  const lo = visit.at - WINDOW_BEFORE_MS, hi = visit.at + WINDOW_AFTER_MS;
  let wAsset = 0, wSock = 0, wPage = 0;
  for (const e of o.ev) {
    if (e.t < lo) continue;
    if (e.t > hi) break;
    if (e.k === "asset") wAsset++;
    else if (e.k === "sock") wSock++;
    else wPage++;
  }

  const stats = {
    windowAssets: wAsset, windowSockets: wSock, windowPages: wPage,
    totalRequests: o.total, distinctPaths: o.paths.size,
    totalAssets: o.assets, totalSockets: o.sock,
    attackPaths: o.attack, notModified: o.notMod,
  };
  const why = [];

  // ── Certainties first. These are not probabilities. ──
  if (o.attack > 0) {
    why.push("asked for " + o.attack + " path" + (o.attack === 1 ? "" : "s") +
      " that only an attacker requests (.env, wp-admin and the like)");
    return { kind: "Attack", confidence: 100, why, stats };
  }
  if (o.paths.size >= 40 && o.assets <= 2) {
    why.push("walked " + o.paths.size + " distinct paths while fetching " +
      (o.assets ? "only " + o.assets + " assets" : "no assets at all"));
    return { kind: "Scanner", confidence: 100, why, stats };
  }
  if (ctx.namedBot) {
    why.push("names itself as a crawler in its own agent string");
    return { kind: "Bot", confidence: 97, why, stats };
  }

  // ── Positive evidence of a browser. ──
  if (wAsset >= 3) {
    why.push("fetched " + wAsset + " of this page's own files within seconds of it");
    if (wSock > 0) why.push("opened the app socket (" + wSock + " request" + (wSock === 1 ? "" : "s") + ")");
    if (o.notMod > 0) why.push("came back with a warm cache — " + o.notMod + " not-modified replies");
    return { kind: "Visitor", confidence: wSock > 0 ? 95 : 85, why, stats };
  }

  // ── Absence of it. Only damning when there was never any. ──
  if (o.assets === 0) {
    if (ctx.uaVisits >= 5) {
      why.push("opened a page " + ctx.uaVisits + " times and never once fetched a stylesheet, " +
        "a script or a font — nothing rendered it");
      return { kind: "Bot", confidence: 92, why, stats };
    }
    why.push("took the HTML and nothing else, so nothing here rendered a page");
    why.push("too few visits to rule out a returning reader whose cache was already full");
    return { kind: "Unknown", confidence: 35, why, stats };
  }

  why.push("fetched " + o.assets + " assets at other times but none with this page view");
  return { kind: "Unknown", confidence: 45, why, stats };
}

/** Coverage, so the panel can say when the log simply does not reach back. */
function coverage() {
  const ix = index();
  if (!ix) return null;
  return { from: ix.from, to: ix.to, lines: ix.lines, agents: ix.byUa.size };
}

module.exports = { forVisit, coverage };
