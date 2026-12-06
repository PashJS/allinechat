"use strict";
// AIS read-out for the panel.
//
// Read-only over the files the chat server's immune system writes. The panel
// deliberately cannot disarm AIS or clear its log: a console that can switch
// off the alarm is a console an intruder switches off the alarm from.

const express = require("express");
const fs = require("fs");
const path = require("path");
const cfg = require("./config");
const { requireAuth } = require("./auth");

const router = express.Router();
const DATA = path.join(__dirname, "..", "data");

function readJson(file, fallback) {
  try { return JSON.parse(fs.readFileSync(file, "utf8")); } catch (_) { return fallback; }
}

/**
 * Every ban the edge guard has ever issued, oldest first. data/ais-bans.jsonl
 * is append-only on the chat server's side (bounded to its last 3000 lines),
 * which is what lets a reference code resolve after its ban has expired.
 */
function readBanLog() {
  let text = "";
  try { text = fs.readFileSync(path.join(DATA, "ais-bans.jsonl"), "utf8"); } catch (_) { return []; }
  const out = [];
  for (const line of text.split("\n")) {
    if (!line.trim()) continue;
    try { out.push(JSON.parse(line)); } catch (_) { /* a torn last line */ }
  }
  return out;
}

/** What the panel shows of a ban. The trail is kept whole: it IS the answer. */
function banView(r, active) {
  return {
    code: r.code || null,
    active: !!active,
    ip: r.ip,
    rule: r.rule || "legacy",
    reason: r.reason || "",
    explain: r.explain || r.reason || "",
    at: r.at || r.firstSeen || null,
    until: r.until,
    strikes: r.strikes || 1,
    hits: r.hits || 0,
    user: r.user || null,
    country: r.country || null,
    trigger: r.trigger || null,
    trail: Array.isArray(r.trail) ? r.trail : [],
  };
}

router.get("/ais", requireAuth, (_req, res) => {
  const events = readJson(path.join(DATA, "ais-events.json"), []);
  const baseline = readJson(path.join(DATA, "ais-baseline.json"), null);
  const list = Array.isArray(events) ? events : [];
  const now = Date.now();

  let quarantined = 0;
  try { quarantined = fs.readdirSync(path.join(DATA, "ais-quarantine")).length; } catch (_) {}

  // ── The immune response: what the edge guard killed, and why ──
  const bans = readBanLog();
  const active = readJson(path.join(DATA, "blocked.json"), []);
  const activeList = Array.isArray(active) ? active.filter((b) => b && b.until > now) : [];
  const byRule = (since) => {
    const out = {};
    for (const b of bans) if (now - (b.at || 0) < since) out[b.rule || "legacy"] = (out[b.rule || "legacy"] || 0) + 1;
    return out;
  };
  // Web code AIS is withholding right now: flagged since the last baseline.
  const sinceBase = baseline && baseline.createdAt ? Date.parse(baseline.createdAt) || 0 : 0;
  const withheld = [...new Set(list
    .filter((e) => e.at >= sinceBase && /withheld from browsers/.test(e.detail || "") && e.file)
    .map((e) => e.file))];

  res.json({
    ok: true,
    immune: {
      activeBans: activeList.length,
      kills24h: bans.filter((b) => now - (b.at || 0) < 86400000).length,
      kills7d: bans.filter((b) => now - (b.at || 0) < 7 * 86400000).length,
      killsLogged: bans.length,
      byRule24h: byRule(86400000),
      byRule7d: byRule(7 * 86400000),
      withheld,
      recent: bans.slice(-60).reverse().map((b) => banView(b, activeList.some((a) => a.code && a.code === b.code))),
    },
    status: {
      baselineAt: baseline && baseline.createdAt ? baseline.createdAt : null,
      baselineFiles: baseline && baseline.files ? Object.keys(baseline.files).length : 0,
      total: list.length,
      critical: list.filter((e) => e.severity === "critical").length,
      last24h: list.filter((e) => now - e.at < 86400000).length,
      quarantined,
    },
    events: list
      .slice()
      .sort((a, b) => b.at - a.at)
      .slice(0, 150)
      .map((e) => ({
        at: e.at,
        severity: e.severity,
        kind: e.kind,
        detail: e.detail,
        file: e.file || null,
        trace: e.trace || null,
        quarantined: e.quarantined || null,
      })),
  });
});

/**
 * GET /api/ais/bans/:code — turn a reference code back into the whole story.
 *
 * This is the answer to "why did X's phone get locked out?": the blocked page
 * showed them AIS-XXXXXX, they sent it to support, and this returns the rule,
 * the plain-English reason, the request that tripped it, the requests before
 * it, the account it was signed in as and where it came from. Active bans are
 * read from blocked.json; expired ones from the append-only log.
 */
router.get("/ais/bans/:code", requireAuth, (req, res) => {
  const code = String(req.params.code || "").trim().toUpperCase();
  if (!/^AIS-[0-9A-Z]{6}$/.test(code)) return res.status(400).json({ error: "Not a reference code" });
  const now = Date.now();
  const active = readJson(path.join(DATA, "blocked.json"), []);
  const live = Array.isArray(active) ? active.find((b) => b && b.code === code && b.until > now) : null;
  if (live) return res.json({ ok: true, ban: banView(live, true) });
  const past = readBanLog().reverse().find((b) => b && b.code === code);
  if (past) return res.json({ ok: true, ban: banView(past, false) });
  res.status(404).json({ error: "No ban with that code (it may be older than the log keeps)" });
});

module.exports = router;
