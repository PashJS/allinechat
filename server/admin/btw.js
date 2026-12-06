"use strict";
// btw on Alline — staff side. News posts and staff replies.
//
// data/btw.json is SHARED with the chat server (see server/src/btw.ts): the
// chat server appends people's comments, this panel writes posts and staff
// replies. Both re-read immediately before an atomic write, like support.json.
//
// Reading needs any admin; writing needs moderator+.

const express = require("express");
const crypto = require("crypto");
const path = require("path");
const cfg = require("./config");
const store = require("./store");
const { audit } = require("./audit");
const { requireAuth, requireRole, requireCsrf, clientIp, ua } = require("./auth");

const FILE = path.join(cfg.DATA_DIR, "btw.json");
// Mirrors BETAS in server/src/btw.ts (ids are what comments point at).
const BETAS = [
  { id: "search", name: "New search" },
  { id: "richtext", name: "Richer text field" },
  { id: "ui", name: "UI refinements" },
  { id: "fixes", name: "Bug fixes" },
  { id: "bots", name: "Bots" },
];

function readAll() {
  const j = store.readJson(FILE, { posts: [], comments: [] });
  const out = {
    posts: Array.isArray(j.posts) ? j.posts : [],
    comments: Array.isArray(j.comments) ? j.comments : [],
  };
  // Absent until the chat server seeds it. Never write an empty one in its
  // place, or the seed would be skipped.
  if (Array.isArray(j.changelog)) out.changelog = j.changelog;
  return out;
}
function update(fn) {
  const d = readAll();
  const out = fn(d);
  store.writeJsonAtomic(FILE, d);
  return out;
}
const newId = () => crypto.randomBytes(8).toString("hex");

// Every headline starts with "btw." — added here so it can't be forgotten.
function headline(t) {
  t = String(t || "").trim().replace(/^btw\.?\s*/i, "");
  return t ? "btw. " + t : "";
}

const router = express.Router();

router.get("/btw", requireAuth, (_req, res) => {
  const d = readAll();
  const live = d.comments.filter((c) => !c.removed);
  // A thread "needs a reply" when its newest comment came from a person.
  const lastBy = {};
  for (const c of live.slice().sort((a, b) => a.at.localeCompare(b.at))) lastBy[c.on] = c;
  const needs = Object.keys(lastBy).filter((k) => !lastBy[k].staff);
  res.json({
    posts: d.posts.slice().sort((a, b) => b.at.localeCompare(a.at)).map((p) => ({
      ...p, comments: live.filter((c) => c.on === "post:" + p.id).length,
    })),
    betas: BETAS.map((b) => ({ ...b, comments: live.filter((c) => c.on === "beta:" + b.id).length })),
    needsReply: needs,
    changelog: (d.changelog || []).slice().sort((a, b) => String(b.date).localeCompare(String(a.date))),
  });
});

router.get("/btw/thread", requireAuth, (req, res) => {
  const on = String(req.query.on || "");
  const d = readAll();
  res.json({ comments: d.comments.filter((c) => c.on === on).sort((a, b) => a.at.localeCompare(b.at)) });
});

router.post("/btw/posts", requireAuth, requireRole("moderator"), requireCsrf, (req, res) => {
  const title = headline(req.body && req.body.title);
  const body = String((req.body && req.body.body) || "").trim();
  const beta = String((req.body && req.body.beta) || "");
  if (!title) return res.status(400).json({ error: "Write a headline." });
  if (!body) return res.status(400).json({ error: "Write the post." });
  if (title.length > 140) return res.status(400).json({ error: "Keep the headline under 140 characters." });
  const post = { id: newId(), title, body, at: new Date().toISOString(), ...(BETAS.some((b) => b.id === beta) ? { beta } : {}) };
  update((d) => { d.posts.push(post); });
  audit({ actor: req.admin.username, role: req.admin.role, action: "btw_post", target: post.id, ip: clientIp(req), ua: ua(req), detail: title.slice(0, 80) });
  res.json({ ok: true, post });
});

router.put("/btw/posts/:id", requireAuth, requireRole("moderator"), requireCsrf, (req, res) => {
  const title = headline(req.body && req.body.title);
  const body = String((req.body && req.body.body) || "").trim();
  const beta = String((req.body && req.body.beta) || "");
  if (!title || !body) return res.status(400).json({ error: "A post needs a headline and a body." });
  const post = update((d) => {
    const p = d.posts.find((x) => x.id === req.params.id);
    if (!p) return null;
    p.title = title; p.body = body; p.updatedAt = new Date().toISOString();
    if (BETAS.some((b) => b.id === beta)) p.beta = beta; else delete p.beta;
    return p;
  });
  if (!post) return res.status(404).json({ error: "Not found" });
  audit({ actor: req.admin.username, role: req.admin.role, action: "btw_edit", target: post.id, ip: clientIp(req), ua: ua(req), detail: title.slice(0, 80) });
  res.json({ ok: true, post });
});

router.delete("/btw/posts/:id", requireAuth, requireRole("moderator"), requireCsrf, (req, res) => {
  const ok = update((d) => {
    const n = d.posts.length;
    d.posts = d.posts.filter((p) => p.id !== req.params.id);
    d.comments = d.comments.filter((c) => c.on !== "post:" + req.params.id);
    return d.posts.length !== n;
  });
  if (!ok) return res.status(404).json({ error: "Not found" });
  audit({ actor: req.admin.username, role: req.admin.role, action: "btw_delete", target: req.params.id, ip: clientIp(req), ua: ua(req), detail: "" });
  res.json({ ok: true });
});

// ── Changelog ──────────────────────────────────────────────────────────────
function cleanRelease(b) {
  const version = String((b && b.version) || "").trim().slice(0, 20);
  const codename = String((b && b.codename) || "").trim().slice(0, 30);
  const platform = String((b && b.platform) || "").trim().slice(0, 30) || "Android";
  const date = String((b && b.date) || "").trim();
  const items = String((b && b.items) || "").split("\n").map((x) => x.replace(/^[-•*]\s*/, "").trim()).filter(Boolean).slice(0, 60);
  if (!version) return { error: "Give it a version." };
  if (!/^\d{4}-\d{2}-\d{2}$/.test(date)) return { error: "Date as YYYY-MM-DD." };
  if (!items.length) return { error: "List at least one change, one per line." };
  return { version, platform, date, items, ...(codename ? { codename } : {}) };
}

router.post("/btw/changelog", requireAuth, requireRole("moderator"), requireCsrf, (req, res) => {
  const r = cleanRelease(req.body);
  if (r.error) return res.status(400).json(r);
  const rel = { id: newId(), ...r };
  const ok = update((d) => { if (!Array.isArray(d.changelog)) return false; d.changelog.push(rel); return true; });
  if (!ok) return res.status(409).json({ error: "The changelog isn't set up yet. Open btw once, then try again." });
  audit({ actor: req.admin.username, role: req.admin.role, action: "btw_release", target: rel.id, ip: clientIp(req), ua: ua(req), detail: rel.platform + " " + rel.version });
  res.json({ ok: true, release: rel });
});

router.put("/btw/changelog/:id", requireAuth, requireRole("moderator"), requireCsrf, (req, res) => {
  const r = cleanRelease(req.body);
  if (r.error) return res.status(400).json(r);
  const rel = update((d) => {
    const x = (d.changelog || []).find((y) => y.id === req.params.id);
    if (!x) return null;
    delete x.codename;
    Object.assign(x, r);
    return x;
  });
  if (!rel) return res.status(404).json({ error: "Not found" });
  audit({ actor: req.admin.username, role: req.admin.role, action: "btw_release_edit", target: rel.id, ip: clientIp(req), ua: ua(req), detail: rel.platform + " " + rel.version });
  res.json({ ok: true, release: rel });
});

router.delete("/btw/changelog/:id", requireAuth, requireRole("moderator"), requireCsrf, (req, res) => {
  const ok = update((d) => {
    if (!Array.isArray(d.changelog)) return false;
    const n = d.changelog.length;
    d.changelog = d.changelog.filter((x) => x.id !== req.params.id);
    return d.changelog.length !== n;
  });
  if (!ok) return res.status(404).json({ error: "Not found" });
  audit({ actor: req.admin.username, role: req.admin.role, action: "btw_release_delete", target: req.params.id, ip: clientIp(req), ua: ua(req), detail: "" });
  res.json({ ok: true });
});

// A staff reply, shown publicly as "Alline".
router.post("/btw/comments", requireAuth, requireRole("moderator"), requireCsrf, (req, res) => {
  const on = String((req.body && req.body.on) || "");
  const text = String((req.body && req.body.text) || "").trim();
  const replyTo = req.body && req.body.replyTo ? String(req.body.replyTo) : "";
  if (!text) return res.status(400).json({ error: "Message is empty" });
  if (text.length > 2000) return res.status(400).json({ error: "Too long" });
  const c = update((d) => {
    const [kind, id] = on.split(":");
    const ok = kind === "post" ? d.posts.some((p) => p.id === id) : kind === "beta" ? BETAS.some((b) => b.id === id) : false;
    if (!ok) return null;
    const row = { id: newId(), on, user: "", name: "Alline", text, at: new Date().toISOString(), staff: true, staffBy: req.admin.username };
    if (replyTo && d.comments.some((x) => x.id === replyTo && x.on === on)) row.replyTo = replyTo;
    d.comments.push(row);
    return row;
  });
  if (!c) return res.status(404).json({ error: "Not found" });
  audit({ actor: req.admin.username, role: req.admin.role, action: "btw_reply", target: on, ip: clientIp(req), ua: ua(req), detail: text.slice(0, 80) });
  res.json({ ok: true, comment: c });
});

// Take a comment down (moderation).
router.post("/btw/comments/:id/remove", requireAuth, requireRole("moderator"), requireCsrf, (req, res) => {
  const c = update((d) => {
    const x = d.comments.find((y) => y.id === req.params.id);
    if (!x) return null;
    x.removed = true; x.removedBy = req.admin.username;
    return x;
  });
  if (!c) return res.status(404).json({ error: "Not found" });
  audit({ actor: req.admin.username, role: req.admin.role, action: "btw_remove", target: c.user || "staff", ip: clientIp(req), ua: ua(req), detail: String(c.text || "").slice(0, 80) });
  res.json({ ok: true });
});

module.exports = router;
