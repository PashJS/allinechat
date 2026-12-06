"use strict";
// Bot review — the queue behind Alline Advice's "Bots" folder.
//
// server/data/bots.json is SHARED with the chat server (server/src/bots.ts):
//   • the chat server writes bots when developers create, edit or submit them;
//   • this panel writes review decisions.
// Both sides read → modify → atomic-write, re-reading right before the write so
// a developer's edit is not clobbered by a decision.
//
// Approving copies the bot's current version into `live`: that snapshot is what
// everyone except the developer talks to, until the next approval. Rejecting
// leaves `live` alone, so an already-approved bot keeps working.

const express = require("express");
const path = require("path");
const store = require("./store");
const cfg = require("./config");
const { audit } = require("./audit");
const { requireAuth, requireRole, requireCsrf, clientIp, ua } = require("./auth");

const router = express.Router();
const FILE = path.join(cfg.DATA_DIR, "bots.json");

function readAll() {
  const j = store.readJson(FILE, { bots: [] });
  return { bots: Array.isArray(j.bots) ? j.bots : [] };
}

const CONFIG_KEYS = ["name", "about", "description", "avatar", "runtime", "commands", "flow", "code", "webhookUrl"];

function summary(b) {
  return {
    id: b.id, username: b.username, name: b.name, about: b.about || "", developer: b.owner,
    status: b.status, statusNote: b.statusNote || "", runtime: b.runtime, priority: !!b.priority,
    live: !!b.live, submittedAt: b.submittedAt || null, updatedAt: b.updatedAt,
  };
}

router.get("/bots/review", requireAuth, (req, res) => {
  const status = String(req.query.status || "").trim();
  const q = String(req.query.q || "").trim().toLowerCase();
  const all = readAll().bots.filter((b) => b.status !== "draft" || b.live);
  let list = all;
  if (status) list = list.filter((b) => b.status === status);
  if (q) list = list.filter((b) => (b.username + " " + b.name + " " + b.owner).toLowerCase().includes(q));
  list.sort((a, b) => {
    if (a.status === "in_review" && b.status !== "in_review") return -1;
    if (b.status === "in_review" && a.status !== "in_review") return 1;
    if (a.status === "in_review" && !!a.priority !== !!b.priority) return a.priority ? -1 : 1;
    return String(b.submittedAt || b.updatedAt).localeCompare(String(a.submittedAt || a.updatedAt));
  });
  res.json({
    bots: list.map(summary),
    counts: { in_review: all.filter((b) => b.status === "in_review").length },
  });
});

router.get("/bots/review/:id", requireAuth, (req, res) => {
  const b = readAll().bots.find((x) => x.id === req.params.id);
  if (!b) return res.status(404).json({ error: "Not found" });
  const out = summary(b);
  for (const k of CONFIG_KEYS) out[k] = b[k];
  res.json({ bot: out });
});

router.post("/bots/review/:id/decision", requireAuth, requireRole("moderator"), requireCsrf, (req, res) => {
  const decision = String(req.body?.decision || "");
  const note = String(req.body?.note || "").trim().slice(0, 1000);
  if (decision !== "approve" && decision !== "reject") return res.status(400).json({ error: "decision must be approve or reject" });
  if (decision === "reject" && !note) return res.status(400).json({ error: "A note is required when rejecting." });

  // Re-read right before writing: the developer may have edited it meanwhile.
  const data = readAll();
  const b = data.bots.find((x) => x.id === req.params.id);
  if (!b) return res.status(404).json({ error: "Not found" });
  const at = new Date().toISOString();
  b.status = decision === "approve" ? "approved" : "rejected";
  b.statusNote = note;
  b.reviewedBy = req.admin?.username || "staff";
  b.reviewedAt = at;
  b.updatedAt = at;
  if (decision === "approve") {
    const live = { approvedAt: at };
    for (const k of CONFIG_KEYS) live[k] = JSON.parse(JSON.stringify(b[k] === undefined ? null : b[k]));
    b.live = live;
  }
  store.writeJsonAtomic(FILE, data);

  audit({
    actor: req.admin.username, role: req.admin.role, action: "bot." + decision,
    target: "@" + b.username, details: note, ip: clientIp(req), ua: ua(req),
  });
  res.json({ ok: true, bot: summary(b) });
});

module.exports = router;
