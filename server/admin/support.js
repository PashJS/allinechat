"use strict";
// "Alline Advice" — support inbox API.
//
// Read endpoints need any authenticated admin (viewer+). Writing a reply /
// changing status needs moderator+. Approving an appeal (which lifts a ban)
// additionally requires a fresh step-up re-auth, like the moderation actions.

const express = require("express");
const supp = require("./supportstore");
const store = require("./store");
const cfg = require("./config");
const { audit } = require("./audit");
const { requireAuth, requireRole, requireCsrf, requireReauth, clientIp, ua } = require("./auth");

const router = express.Router();

// Inbox list + aggregate counts. ?type=support|appeal|report ?status=… ?q=…
router.get("/support/threads", requireAuth, (req, res) => {
  const type = String(req.query.type || "").trim();
  const status = String(req.query.status || "").trim();
  const q = String(req.query.q || "").trim();
  res.json({ threads: supp.list({ type, status, q }), counts: supp.counts() });
});

// Just the unread count — polled to drive the badge on both panels.
router.get("/support/count", requireAuth, (_req, res) => {
  res.json(supp.counts());
});

// Full thread. Opening it marks any new user messages as read (staff side).
router.get("/support/threads/:id", requireAuth, (req, res) => {
  const t = supp.byId(req.params.id);
  if (!t) return res.status(404).json({ error: "Not found" });
  supp.markStaffRead(t.id);
  const ip = t.meta && t.meta.ip;
  const ban = ip ? store.activeAdviceBan(ip) : null;
  res.json({ thread: t, ban });
});

// Staff reply.
router.post("/support/threads/:id/reply", requireAuth, requireRole("moderator"), requireCsrf, (req, res) => {
  const text = String((req.body && req.body.text) || "").trim();
  if (!text) return res.status(400).json({ error: "Message is empty" });
  const t = supp.addStaffMessage(req.params.id, req.admin.username, text);
  if (!t) return res.status(404).json({ error: "Not found" });
  audit({ actor: req.admin.username, role: req.admin.role, action: "support_reply", target: t.user, ip: clientIp(req), ua: ua(req), detail: `#${t.id.slice(0, 8)} · ${t.type}` });
  res.json({ ok: true, thread: t });
});

// Change status (open / pending / resolved / closed).
router.post("/support/threads/:id/status", requireAuth, requireRole("moderator"), requireCsrf, (req, res) => {
  const status = String((req.body && req.body.status) || "").trim();
  const t = supp.setStatus(req.params.id, status);
  if (!t) return res.status(400).json({ error: "Bad status or thread not found" });
  audit({ actor: req.admin.username, role: req.admin.role, action: "support_status", target: t.user, ip: clientIp(req), ua: ua(req), detail: `#${t.id.slice(0, 8)} → ${status}` });
  res.json({ ok: true, thread: t });
});

// Decide an appeal. approve → lift the ban (moderation + hardban); reject →
// keep it. Requires step-up because "approve" can undo a lifetime ban.
router.post("/support/threads/:id/appeal", requireAuth, requireRole("moderator"), requireCsrf, requireReauth, (req, res) => {
  const decision = String((req.body && req.body.decision) || "").trim();
  const note = String((req.body && req.body.note) || "").slice(0, 2000);
  if (decision !== "approve" && decision !== "reject") return res.status(400).json({ error: "decision must be approve or reject" });
  const thread = supp.byId(req.params.id);
  if (!thread) return res.status(404).json({ error: "Not found" });
  if (thread.type !== "appeal") return res.status(400).json({ error: "Not an appeal" });

  if (decision === "approve" && thread.user) {
    store.clearModeration(thread.user);   // lift the active mute/ban/scheduled-delete
    store.removeHardban(thread.user);     // and any lifetime re-registration block
  }
  const t = supp.recordAppealDecision(thread.id, decision, req.admin.username, note);
  audit({ actor: req.admin.username, role: req.admin.role, action: "appeal_" + decision, target: thread.user, ip: clientIp(req), ua: ua(req), detail: `#${thread.id.slice(0, 8)}${note ? " · " + note.slice(0, 120) : ""}` });
  res.json({ ok: true, thread: t });
});

// ── Ban User from Advice services ────────────────────────────────────────────
// Bans the IP address captured on this thread (a guest live-chat or one-shot
// form submission — meta.ip). Guests have no account, so the ban is IP-based,
// not username-based. Once banned, the chat server refuses /advice/session,
// /advice/chat/*, /advice/inbox, and the /advice socket handshake for that IP —
// the visitor can no longer reach live chat (or the one-shot forms) at all.
const BAN_TYPES = ["permanent", "temporary"];
router.post("/support/threads/:id/ban", requireAuth, requireRole("moderator"), requireCsrf, (req, res) => {
  const t = supp.byId(req.params.id);
  if (!t) return res.status(404).json({ error: "Not found" });
  const ip = t.meta && t.meta.ip;
  if (!ip) return res.status(400).json({ error: "No IP address was captured for this visitor — can't ban." });
  const type = String((req.body && req.body.type) || "").trim();
  if (BAN_TYPES.indexOf(type) < 0) return res.status(400).json({ error: "type must be permanent or temporary" });
  const reason = String((req.body && req.body.reason) || "").slice(0, 1000);
  let expiresAt = null;
  if (type === "temporary") {
    const durationSec = Math.max(0, parseInt((req.body && req.body.duration) || 0, 10));
    if (!durationSec) return res.status(400).json({ error: "Choose a duration for a temporary ban." });
    expiresAt = new Date(Date.now() + durationSec * 1000).toISOString();
  }
  const rec = { type, reason, by: req.admin.username, at: new Date().toISOString(), expiresAt };
  store.setAdviceBan(ip, rec);
  // Leave a visible note in the transcript — the visitor sees this over the live
  // socket before being cut off, and staff has a record of why/when.
  const note = type === "permanent"
    ? "This visitor has been permanently blocked from Alline Advice" + (reason ? ": " + reason : ".")
    : "This visitor has been temporarily blocked from Alline Advice until " + new Date(expiresAt).toLocaleString() + (reason ? " — " + reason : ".");
  const updated = supp.addStaffMessage(t.id, req.admin.username, note) || t;
  audit({ actor: req.admin.username, role: req.admin.role, action: "advice_ban", target: ip, ip: clientIp(req), ua: ua(req), detail: `#${t.id.slice(0, 8)} · ${type}${reason ? " · " + reason : ""}` });
  res.json({ ok: true, thread: updated, ban: rec });
});

// Lift an Advice IP ban tied to this thread's visitor.
router.post("/support/threads/:id/unban", requireAuth, requireRole("moderator"), requireCsrf, (req, res) => {
  const t = supp.byId(req.params.id);
  if (!t) return res.status(404).json({ error: "Not found" });
  const ip = t.meta && t.meta.ip;
  if (!ip) return res.status(400).json({ error: "No IP address was captured for this visitor." });
  store.clearAdviceBan(ip);
  const updated = supp.addStaffMessage(t.id, req.admin.username, "This visitor's block has been lifted — Alline Advice is available again.") || t;
  audit({ actor: req.admin.username, role: req.admin.role, action: "advice_unban", target: ip, ip: clientIp(req), ua: ua(req), detail: `#${t.id.slice(0, 8)}` });
  res.json({ ok: true, thread: updated });
});

module.exports = router;
