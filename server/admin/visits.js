"use strict";
// Visitors — who opened the site.
//
// Read-only over data/visits.json, which the chat server appends to when it
// serves a public page (see "Site visits" in src/index.ts for exactly what a
// row holds and why).
//
// No address, cookie or browser storage is involved. Rows from the same
// visitor on the same day share a key that cannot be recomputed after that
// day, so this panel can say "someone in Armenia on an iPhone loaded the
// Welcome page, then signed in, and stayed four minutes" — and can never say
// who they are, what address they used, or link them to another day's visit.

const express = require("express");
const fs = require("fs");
const cfg = require("./config");
const { requireAuth, requireCsrf } = require("./auth");
const { audit } = require("./audit");
const { classify } = require("./classify");
const { describeDevice } = require("./device");
const { automationSigns } = require("./automation");
const evidence = require("./evidence");

const router = express.Router();

const MAX_ROWS = 200;
const MAX_VISITS = 150;
const DAY = 24 * 60 * 60 * 1000;

function readVisits() {
  try {
    const raw = JSON.parse(fs.readFileSync(cfg.VISITS_FILE, "utf8"));
    return Array.isArray(raw) ? raw : [];
  } catch (_) {
    // No file yet simply means nobody has opened the site since this shipped.
    return [];
  }
}


/**
 * One visitor's page views on one day, joined into a single visit. Rows from
 * before visitor keys existed stand alone.
 */
function groupVisits(rows) {
  const asc = rows.slice().sort((a, b) => a.at - b.at);
  const out = [];
  const open = new Map();
  for (const r of asc) {
    const key = r.k ? r.k + ":" + Math.floor(r.at / DAY) : null;
    let g = key ? open.get(key) : null;
    if (!g) {
      g = {
        keyed: !!r.k, at: r.at, last: r.last || r.at, user: r.user || null,
        pages: [], ua: r.ua || "", c: r.c || null, ref: r.ref || null, lang: r.lang || null,
        br: 0, files: 0, api: 0, app: false, trip: 0, rows: [], model: null, osv: null,
        chv: 0, chp: null, chm: false, hl: false, arch: null, bits: 0, fv: null,
      };
      out.push(g);
      if (key) open.set(key, g);
    }
    if (g.pages[g.pages.length - 1] !== r.page) g.pages.push(r.page);
    g.last = Math.max(g.last, r.last || r.at);
    g.user = g.user || r.user || null;
    g.ref = g.ref || r.ref || null;
    g.br |= r.br || 0;
    g.files += r.files || 0;
    g.api += r.api || 0;
    g.app = g.app || !!r.app;
    g.trip += r.trip || 0;
    g.model = g.model || r.model || null;
    g.osv = g.osv || r.osv || null;
    g.chv = g.chv || r.chv || 0;
    g.chp = g.chp || r.chp || null;
    g.chm = g.chm || !!r.chm;
    g.hl = g.hl || !!r.hl;
    g.arch = g.arch || r.arch || null;
    g.bits = g.bits || r.bits || 0;
    g.fv = g.fv || r.fv || null;
    g.scr = g.scr || r.scr || null;
    g.rows.push(r);
  }
  return out;
}

/**
 * Plain verdict + plain evidence for a keyed visit: each line says what the
 * visitor did, and whether it counts for or against "a real person".
 */
function judgeVisit(g) {
  const ev = [];
  const say = (ok, text) => ev.push({ ok, text });
  const c = classify({ user: g.user, ua: g.ua });

  if (g.user) say(true, "signed in as @" + g.user);
  if (g.trip > 0) say(false, "asked for " + g.trip + " path" + (g.trip === 1 ? "" : "s") + " only attackers ask for (.env, wp-admin…)");
  if (g.app) say(true, "opened the app's live connection");
  if (g.files > 0) say(true, "loaded the page (" + g.files + " of its files)");
  else say(false, "never loaded the page's files");
  if (g.api > 0) say(true, "talked to the server " + g.api + " time" + (g.api === 1 ? "" : "s"));
  if (g.br & 1) say(true, "sent the headers real browsers send");
  else say(false, "missing the headers every modern browser sends");
  if (c.top.kind === "Bot") say(false, "its agent string: " + c.why);
  if (c.top.kind === "Malicious") say(false, "its agent string: " + c.why);
  const auto = automationSigns(g);
  auto.strong.forEach((t) => say(false, t));
  auto.weak.forEach((t) => say(null, t));

  let kind, label;
  if (g.trip > 0) { kind = "Attack"; label = "Attacking"; }
  else if (g.user) { kind = "Person"; label = "Signed in"; }
  else if (c.top.kind === "Malicious" && g.files === 0) { kind = "Scanner"; label = "Scanning"; }
  else if (c.top.kind === "Bot" && /crawler/.test(c.why)) { kind = "Bot"; label = "Crawler"; }
  // A real browser engine run by a program: it loads files and runs scripts
  // like a person would, so this has to come before the checks below.
  else if (auto.strong.length) { kind = "Bot"; label = /headless|automation/.test(auto.strong.join(" ")) ? "Headless browser" : "Disguised bot"; }
  else if (auto.weak.length >= 2 && (g.files >= 2 || g.app)) { kind = "Maybe"; label = "Possibly automated"; }
  else if ((g.files >= 2 || g.app) && (g.br & 1)) { kind = "Person"; label = "Real person"; }
  else if (g.files >= 2 || g.app) { kind = "Person"; label = "Probably a person"; }
  else if ((g.br & 1) && (g.br & 2)) { kind = "Maybe"; label = "Probably a person (page was cached)"; }
  else { kind = "Bot"; label = "Bot"; }
  return { kind, label, evidence: ev };
}

/** Old rows (no visitor key): the log-joined evidence, in the same shape. */
function judgeOldVisit(g, verdictOf) {
  const p = verdictOf(g.rows[0]);
  const MAP = { Visitor: ["Person", "Real person"], Bot: ["Bot", "Bot"], Scanner: ["Scanner", "Scanning"],
    Attack: ["Attack", "Attacking"], Unknown: ["Unknown", "No evidence"] };
  const [kind, label] = g.user ? ["Person", "Signed in"] : (MAP[p.kind] || ["Unknown", "No evidence"]);
  return {
    kind, label, old: true,
    evidence: (p.why || []).map((t) => ({ ok: p.kind === "Visitor", text: t })).concat([
      { ok: null, text: "recorded before visits were tracked by visitor, so this reading matches by agent string and is less exact" },
    ]),
  };
}

/**
 * GET /api/visits
 *
 * Newest first, plus a small summary. `user` is either a username or null;
 * the client renders null as "Alline Chat was opened".
 */
router.get("/visits", requireAuth, (_req, res) => {
  const all = readVisits().filter(
    (v) => v && typeof v.at === "number" && typeof v.page === "string"
  );
  const now = Date.now();
  const since = (ms) => all.filter((v) => now - v.at < ms);

  const today = since(DAY);
  const week = since(7 * DAY);
  // "Signed in" counts PEOPLE, not page views — one reader refreshing five
  // pages is one person, and a visitor count that says otherwise is a lie.
  const namedToday = new Set(today.filter((v) => v.user).map((v) => String(v.user).toLowerCase()));
  // Headline counts by best guess, so "opened today" stops reading as demand.
  const kinds = { Visitor: 0, Bot: 0, Malicious: 0 };
  for (const v of today) kinds[classify(v).top.kind]++;

  // What they opened it ON. Same caveat as the verdict: the user agent is
  // self-reported, so these are claims. Counted over page views, not people —
  // one person on a phone and a laptop is honestly two devices here.
  const devices = {};
  for (const v of today) {
    const k = describeDevice(v.ua || "").kind;
    devices[k] = (devices[k] || 0) + 1;
  }

  // How many visit rows share each agent, so evidence.js can weigh "never
  // fetched an asset" against how many chances the agent had to.
  const uaVisits = new Map();
  for (const v of all) {
    const k = v.ua || "";
    uaVisits.set(k, (uaVisits.get(k) || 0) + 1);
  }
  const verdictOf = (v) => evidence.forVisit(v, {
    uaVisits: uaVisits.get(v.ua || "") || 1,
    namedBot: classify(v).top.kind === "Bot",
  });

  // The headline counts now follow what clients DID, not what they claimed.
  const verdicts = { Visitor: 0, Bot: 0, Scanner: 0, Attack: 0, Unknown: 0 };
  for (const v of today) verdicts[verdictOf(v).kind]++;

  const visits = groupVisits(all).map((g) => {
    const j = g.keyed ? judgeVisit(g) : judgeOldVisit(g, verdictOf);
    return {
      at: g.at, last: g.last, user: g.user, pages: g.pages,
      country: g.c, ref: g.ref, lang: g.lang,
      device: describeDevice(g.ua || "", { model: g.model, osv: g.osv, arch: g.arch, bits: g.bits, fv: g.fv, scr: g.scr }), ua: (g.ua || "").slice(0, 180),
      kind: j.kind, label: j.label, evidence: j.evidence, old: !!j.old,
    };
  });
  const visitsToday = visits.filter((v) => now - v.at < DAY);
  const tally = (list, f) => {
    const m = {};
    for (const v of list) { const k = f(v); if (k) m[k] = (m[k] || 0) + 1; }
    return Object.entries(m).sort((a, b) => b[1] - a[1]);
  };
  const people = visitsToday.filter((v) => v.kind === "Person" || v.kind === "Maybe");

  res.json({
    ok: true,
    visits: visits.slice().sort((a, b) => b.at - a.at).slice(0, MAX_VISITS),
    today: {
      visits: visitsToday.length,
      people: people.length,
      confirmed: visitsToday.filter((v) => v.kind === "Person").length,
      signedIn: namedToday.size,
      bots: visitsToday.filter((v) => v.kind === "Bot").length,
      scanners: visitsToday.filter((v) => v.kind === "Scanner").length,
      attacks: visitsToday.filter((v) => v.kind === "Attack").length,
      countries: tally(people, (v) => v.country),
      devices: tally(people, (v) => v.device && v.device.kind),
      referrers: tally(people, (v) => v.ref),
    },
    peopleThisWeek: visits.filter((v) => now - v.at < 7 * DAY && (v.kind === "Person" || v.kind === "Maybe")).length,
    rows: all
      .slice()
      .sort((a, b) => b.at - a.at)
      .slice(0, MAX_ROWS)
      .map((v) => {
        const c = classify(v);
        return {
          at: v.at,
          user: v.user || null,
          page: v.page,
          visitor: c.visitor,
          bot: c.bot,
          malicious: c.malicious,
          top: c.top,
          why: c.why,
          // What it actually did, from the access log. This leads the row;
          // the three percentages above are kept as the agent-string guess so
          // the two readings can be compared rather than one quietly replaced.
          proof: verdictOf(v),
          // What it says it was opened on.
          device: describeDevice(v.ua || ""),
          // The raw string, so a human can overrule the guess.
          ua: (v.ua || "").slice(0, 180),
        };
      }),
    summary: {
      today: today.length,
      todayLikelyPeople: kinds.Visitor,
      todayBots: kinds.Bot,
      todayMalicious: kinds.Malicious,
      todaySignedIn: namedToday.size,
      todayPhones: (devices.Phone || 0) + (devices.Tablet || 0),
      todayDevices: devices,
      todayProven: verdicts,
      logCoverage: evidence.coverage(),
      todayAnonymous: today.filter((v) => !v.user).length,
      week: week.length,
      // Surfaced so the panel can say so plainly rather than looking broken
      // on a quiet day.
      retentionDays: 7,
      total: all.length,
    },
  });
});

/**
 * GET /api/blocked — addresses the edge guard is currently refusing.
 */
router.get("/blocked", requireAuth, (_req, res) => {
  let rows = [];
  try {
    const raw = JSON.parse(fs.readFileSync(cfg.BLOCKED_FILE, "utf8"));
    if (Array.isArray(raw)) rows = raw;
  } catch (_) { /* no bans yet */ }
  const now = Date.now();
  res.json({
    ok: true,
    rows: rows
      .filter((r) => r && r.until > now)
      .sort((a, b) => b.until - a.until)
      .map((r) => ({
        ip: r.ip,
        code: r.code || null,
        rule: r.rule || null,
        reason: r.reason || "",
        explain: r.explain || r.reason || "",
        user: r.user || null,
        country: r.country || null,
        strikes: r.strikes || 1,
        hits: r.hits || 0,
        minutesLeft: Math.round((r.until - now) / 60000),
      })),
  });
});

/**
 * POST /api/blocked/release  { ip }
 *
 * Queues a release. The chat server owns the ban list in memory and rewrites
 * blocked.json every few seconds, so deleting a row here would just be
 * overwritten — instead we append to the queue it drains.
 */
router.post("/blocked/release", requireAuth, requireCsrf, (req, res) => {
  const ip = String((req.body && req.body.ip) || "").trim();
  if (!ip || ip.length > 64) return res.status(400).json({ error: "Bad ip" });
  let queue = [];
  try {
    const raw = JSON.parse(fs.readFileSync(cfg.UNBLOCK_FILE, "utf8"));
    if (Array.isArray(raw)) queue = raw;
  } catch (_) { /* first release */ }
  if (!queue.includes(ip)) queue.push(ip);
  try {
    fs.writeFileSync(cfg.UNBLOCK_FILE, JSON.stringify(queue));
  } catch (e) {
    return res.status(500).json({ error: "Could not queue release" });
  }
  audit(req, "guard.release", { ip });
  // Drained within ~5s; the client refreshes after a short delay.
  res.json({ ok: true, queued: ip });
});

module.exports = router;
module.exports._test = { groupVisits, judgeVisit };
