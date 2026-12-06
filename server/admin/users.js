"use strict";
// Users + moderation router. Read-only over the chat server's users.json;
// moderation actions (mute / ban / scheduled delete) are written to the
// admin-owned moderation.json (the chat server enforces them).

const express = require("express");
const store = require("./store");
const cfg = require("./config");
const { audit } = require("./audit");
const { requireAuth, requireRole, requireCsrf, requireReauth, clientIp, ua } = require("./auth");

const router = express.Router();
const PAGE = 50;
const TYPES = ["mute", "ban", "strict", "delete"];
const DELETE_GRACE_DAYS = 30;

// One row per account: who they are, what moderation state they are in, and
// the date the account was created. deviceCount is gone — how many devices someone
// has and when they registered them is a record of their movements, and it was
// never needed to moderate anyone.
function safeUser(u, mod, created, includePii) {
  const username = u.username || u.name || u.id || "?";
  const key = String(username).toLowerCase();
  const rec = mod[key];
  const out = {
    username,
    name: u.name || "",
    created: created[key] || null,
    mod: rec ? { type: rec.type, expiresAt: rec.expiresAt || null, deleteAt: rec.deleteAt || null } : null,
  };
  if (includePii) out.email = u.email || u.phoneNumber || u.phone || null;
  return out;
}

router.get("/users", requireAuth, (req, res) => {
  const q = String(req.query.q || "").trim().toLowerCase();
  const page = Math.max(0, parseInt(req.query.page || "0", 10) || 0);
  const isSuper = cfg.ROLES.indexOf(req.admin.role) >= cfg.ROLES.indexOf("superadmin");
  const mod = store.getModeration();
  let users = store.readUsers();
  if (q) users = users.filter((u) => String(u.username || u.name || "").toLowerCase().includes(q));
  const total = users.length;
  const created = store.accountCreatedDates();
  const slice = users.slice(page * PAGE, page * PAGE + PAGE).map((u) => safeUser(u, mod, created, isSuper));
  if (isSuper) audit({ actor: req.admin.username, role: req.admin.role, action: "users_view_pii", ip: clientIp(req), ua: ua(req), detail: `q="${q}" page=${page}` });
  res.json({ total, page, pageSize: PAGE, users: slice });
});

// Apply a moderation action. Requires step-up (re-auth) + moderator role.
router.post("/users/:username/moderate", requireAuth, requireRole("moderator"), requireCsrf, requireReauth, (req, res) => {
  const username = String(req.params.username || "").trim();
  const b = req.body || {};
  const type = String(b.type || "").toLowerCase();
  const reason = String(b.reason || "").slice(0, 1000);
  const proof = String(b.proof || "").slice(0, 2000);
  if (!username) return res.status(400).json({ error: "username required" });
  if (TYPES.indexOf(type) < 0) return res.status(400).json({ error: "bad action type" });
  if (!reason.trim()) return res.status(400).json({ error: "reason is required" });

  const now = Date.now();
  const appealable = b.appealable !== false; // default: appeals allowed
  const rec = { type, reason, proof, by: req.admin.username, at: new Date(now).toISOString(), appealable };
  let detail = `appeal:${appealable ? "yes" : "no"} · ${reason}`;

  if (type === "delete") {
    // Appeal window (30d) only if appeals are allowed; otherwise delete immediately.
    rec.deleteAt = new Date(now + (appealable ? DELETE_GRACE_DAYS * 86400000 : 0)).toISOString();
    detail = `delete ${appealable ? `in ${DELETE_GRACE_DAYS}d (appealable)` : "now (no appeal)"} · ${reason}`;
  } else if (type === "strict") {
    // Lifetime ban + capture identity so re-registration can be auto-blocked.
    rec.expiresAt = null;
    rec.hardban = true;
    const target = store.readUsers().find((u) => String(u.username || "").toLowerCase() === username.toLowerCase());
    const deviceKeys = [];
    let email = null, phone = null, userId = null;
    if (target) {
      email = target.email || null;
      phone = target.phoneNumber || null;
      userId = target.id || null;
      if (target.publicKey) deviceKeys.push(target.publicKey);
      for (const d of (target.devices || [])) { if (d && d.deviceId) deviceKeys.push(d.deviceId); if (d && d.publicKey) deviceKeys.push(d.publicKey); }
    }
    store.addHardban({ username, email, phone, userId, deviceKeys, reason, proof, by: req.admin.username, at: rec.at, appealable });
    detail = `LIFETIME + re-registration block (${deviceKeys.length} keys${email ? ", email" : ""}${phone ? ", phone" : ""}) · appeal:${appealable ? "yes" : "no"} · ${reason}`;
  } else {
    const durationSec = Math.max(0, parseInt(b.duration, 10) || 0); // 0 = permanent
    rec.durationSec = durationSec;
    rec.expiresAt = durationSec > 0 ? new Date(now + durationSec * 1000).toISOString() : null;
    detail = `${durationSec ? durationSec + "s" : "permanent"} · appeal:${appealable ? "yes" : "no"} · ${reason}`;
  }
  store.setModeration(username, rec);
  audit({ actor: req.admin.username, role: req.admin.role, action: type, target: username, ip: clientIp(req), ua: ua(req), detail });
  res.json({ ok: true, mod: { type: rec.type, expiresAt: rec.expiresAt || null, deleteAt: rec.deleteAt || null } });
});

// Lift any active moderation on a user.
router.post("/users/:username/clear", requireAuth, requireRole("moderator"), requireCsrf, requireReauth, (req, res) => {
  const username = String(req.params.username || "").trim();
  if (!username) return res.status(400).json({ error: "username required" });
  store.clearModeration(username);
  audit({ actor: req.admin.username, role: req.admin.role, action: "clear", target: username, ip: clientIp(req), ua: ua(req) });
  res.json({ ok: true });
});

// Superadmin-only audit viewer.
router.get("/audit", requireAuth, requireRole("superadmin"), (_req, res) => {
  const { readAudit } = require("./audit");
  res.json({ entries: readAudit(300) });
});

module.exports = router;
