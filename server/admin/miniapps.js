"use strict";
// Mini App review — the queue behind Alline Advice's "Mini Apps" folder.
//
// One JSON file — server/data/dev-submissions.json — SHARED with the chat
// server, the same arrangement as support.json:
//   • the chat server WRITES a submission when a developer publishes from
//     dev.allinechat.com;
//   • this panel updates `status`, `statusNote` and `availability` when a
//     reviewer accepts or rejects it.
// Both sides read → modify → atomic-write, and we re-read immediately before
// writing so a concurrent submission is not clobbered by a decision.
//
// Stored shape (per developer username → array):
//   { id, appId, name, description, version, changelog, category, icon,
//     previews[], files[{path,text}], status, statusNote, availability,
//     rating, ratingCount, installs, createdAt, updatedAt }

const express = require("express");
const path = require("path");
const store = require("./store");
const cfg = require("./config");
const { audit } = require("./audit");
const { requireAuth, requireRole, requireCsrf, clientIp, ua } = require("./auth");

const router = express.Router();
const FILE = path.join(cfg.DATA_DIR, "dev-submissions.json");

/** The file is [ [username, submissions[]], … ] — a serialised Map. */
function readAll() {
  const raw = store.readJson(FILE, []);
  return Array.isArray(raw) ? raw : [];
}
function writeAll(entries) {
  store.writeJsonAtomic(FILE, entries);
}

/** Every submission as a flat list, each tagged with the developer it came from. */
function flatten(entries) {
  const out = [];
  for (const [username, apps] of entries) {
    (Array.isArray(apps) ? apps : []).forEach((a) => out.push({ ...a, developer: username }));
  }
  return out;
}

/**
 * The queue. File bodies are omitted — the list is for triage, and a folder of
 * source per row would make it enormous.
 */
router.get("/miniapps/submissions", requireAuth, (req, res) => {
  const status = String(req.query.status || "").trim();
  const q = String(req.query.q || "").trim().toLowerCase();
  let apps = flatten(readAll());
  if (status) apps = apps.filter((a) => a.status === status);
  if (q) {
    apps = apps.filter(
      (a) =>
        String(a.name || "").toLowerCase().includes(q) ||
        String(a.appId || "").toLowerCase().includes(q) ||
        String(a.developer || "").toLowerCase().includes(q)
    );
  }
  // Oldest waiting first: a review queue is a queue.
  // Priority review (Developer Pro / Max) goes ahead of the rest of the queue.
  apps.sort((a, b) => {
    if (a.status === "in_review" && b.status !== "in_review") return -1;
    if (b.status === "in_review" && a.status !== "in_review") return 1;
    if (a.status === "in_review" && !!a.priority !== !!b.priority) return a.priority ? -1 : 1;
    return String(a.updatedAt || "").localeCompare(String(b.updatedAt || ""));
  });
  const all = flatten(readAll());
  res.json({
    submissions: apps.map(({ files, ...rest }) => ({ ...rest, fileCount: (files || []).length })),
    counts: {
      in_review: all.filter((a) => a.status === "in_review").length,
      approved: all.filter((a) => a.status === "approved").length,
      rejected: all.filter((a) => a.status === "rejected").length,
    },
  });
});

/** One submission, including its source — this is what review actually means. */
router.get("/miniapps/submissions/:id", requireAuth, (req, res) => {
  const app = flatten(readAll()).find((a) => a.id === req.params.id);
  if (!app) return res.status(404).json({ error: "Not found" });
  res.json({ submission: app });
});

/**
 * Accept or reject, with a note.
 *
 * The note is required on a rejection and optional on an acceptance: "no" without
 * a reason is not a review, it is a dead end for whoever has to act on it. It is
 * shown to the developer on their dashboard, so it is written for them.
 */
router.post(
  "/miniapps/submissions/:id/decision",
  requireAuth,
  requireRole("moderator"),
  requireCsrf,
  (req, res) => {
    const decision = String(req.body?.decision || "");
    const note = String(req.body?.note || "").trim();
    if (decision !== "approve" && decision !== "reject") {
      return res.status(400).json({ error: "decision must be approve or reject" });
    }
    if (decision === "reject" && !note) {
      return res.status(400).json({ error: "A note is required when rejecting." });
    }

    // Re-read immediately before writing: the developer may have resubmitted
    // while this was open in the pane.
    const entries = readAll();
    let target = null;
    for (const [, apps] of entries) {
      const hit = (Array.isArray(apps) ? apps : []).find((a) => a.id === req.params.id);
      if (hit) { target = hit; break; }
    }
    if (!target) return res.status(404).json({ error: "Not found" });

    target.status = decision === "approve" ? "approved" : "rejected";
    target.statusNote = note;
    target.reviewedBy = req.admin?.username || "staff";
    target.reviewedAt = new Date().toISOString();
    target.updatedAt = target.reviewedAt;
    // Approval is what makes an app visible to anyone but its author.
    if (decision === "approve") target.availability = "public";
    // The record is now the live version, so the snapshot of the previous one
    // goes. A rejection keeps it: the version people have stays in Discover.
    if (decision === "approve") delete target.live;
    writeAll(entries);

    audit({
      actor: req.admin.username,
      role: req.admin.role,
      action: "miniapp." + decision,
      target: target.appId + " v" + target.version,
      details: note,
      ip: clientIp(req),
      ua: ua(req),
    });

    res.json({ ok: true, submission: { ...target, files: undefined } });
  }
);

module.exports = router;
