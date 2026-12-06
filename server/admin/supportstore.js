"use strict";
// Storage for the "Alline Advice" support inbox.
//
// One JSON file — server/data/support.json — SHARED with the chat server:
//   • the chat server APPENDS incoming threads (tickets/appeals/reports) and
//     user replies, and marks staff messages as read on the user's side;
//   • this panel APPENDS staff replies and updates status / read flags.
// Both sides do read → modify → atomic-write. Volume is low, so last-write-wins
// on the rare simultaneous write is acceptable; we always re-read immediately
// before writing to shrink that window.
//
// Thread shape:
//   { id, type:"support"|"appeal"|"report", user, subject, category, status,
//     createdAt, updatedAt, unreadForStaff, unreadForUser, meta:{…},
//     messages:[ { from:"user"|"staff", author, text, at } ] }

const cfg = require("./config");
const store = require("./store"); // readJson + writeJsonAtomic

const STATUSES = ["open", "pending", "resolved", "closed"];
const TYPES = ["support", "appeal", "report"];

function readAll() {
  const j = store.readJson(cfg.SUPPORT_FILE, { threads: [] });
  return Array.isArray(j.threads) ? j.threads : [];
}
function writeAll(threads) {
  store.writeJsonAtomic(cfg.SUPPORT_FILE, { threads });
}

function byId(id) {
  return readAll().find((t) => t.id === id) || null;
}

// A compact summary row for the inbox list (no full message history). `bans` is
// the already-loaded advice-bans map (see list()) — avoids re-reading the ban
// file once per thread.
function summarize(t, bans) {
  const msgs = Array.isArray(t.messages) ? t.messages : [];
  const last = msgs[msgs.length - 1] || null;
  const ip = t.meta && t.meta.ip;
  return {
    id: t.id,
    type: t.type,
    user: t.user,
    subject: t.subject || "(no subject)",
    category: t.category || "",
    status: t.status || "open",
    createdAt: t.createdAt,
    updatedAt: t.updatedAt || t.createdAt,
    unread: !!t.unreadForStaff,
    messageCount: msgs.length,
    preview: last ? String(last.text || "").slice(0, 140) : "",
    lastFrom: last ? last.from : null,
    priority: !!(t.meta && t.meta.priority),
    meta: t.meta || {},
    banned: !!(ip && bans && bans[ip] && store.activeAdviceBanRecord(bans[ip])),
  };
}

function list({ status, type, q } = {}) {
  let threads = readAll();
  if (type && TYPES.indexOf(type) >= 0) threads = threads.filter((t) => t.type === type);
  if (status && STATUSES.indexOf(status) >= 0) threads = threads.filter((t) => (t.status || "open") === status);
  if (q) {
    const needle = String(q).toLowerCase();
    threads = threads.filter(
      (t) =>
        String(t.user || "").toLowerCase().includes(needle) ||
        String(t.subject || "").toLowerCase().includes(needle) ||
        (Array.isArray(t.messages) && t.messages.some((m) => String(m.text || "").toLowerCase().includes(needle)))
    );
  }
  // Open priority requests (Alline Plus) first, then most recent.
  const urgent = (t) => (t.status !== "closed" && t.meta && t.meta.priority) ? 1 : 0;
  threads = threads.slice().sort((a, b) =>
    (urgent(b) - urgent(a)) || (b.updatedAt || b.createdAt || "").localeCompare(a.updatedAt || a.createdAt || ""));
  const bans = store.getAdviceBans(); // read once for the whole list, not per-thread
  return threads.map((t) => summarize(t, bans));
}

// Aggregate counts for the tab badges / filter chips.
function counts() {
  const threads = readAll();
  const out = { total: threads.length, unread: 0, open: 0, pending: 0, resolved: 0, closed: 0, support: 0, appeal: 0, report: 0 };
  for (const t of threads) {
    const st = t.status || "open";
    if (out[st] != null) out[st]++;
    if (out[t.type] != null) out[t.type]++;
    if (t.unreadForStaff && (st === "open" || st === "pending")) out.unread++;
  }
  return out;
}

// Staff opened the thread → clear the "new user message" flag.
function markStaffRead(id) {
  const threads = readAll();
  const t = threads.find((x) => x.id === id);
  if (!t || !t.unreadForStaff) return t || null;
  t.unreadForStaff = false;
  writeAll(threads);
  return t;
}

function addStaffMessage(id, author, text) {
  const threads = readAll();
  const t = threads.find((x) => x.id === id);
  if (!t) return null;
  const now = new Date().toISOString();
  if (!Array.isArray(t.messages)) t.messages = [];
  t.messages.push({ from: "staff", author, text: String(text).slice(0, 5000), at: now });
  t.updatedAt = now;
  t.unreadForStaff = false; // we've answered
  t.unreadForUser = true;   // user hasn't seen the reply yet
  // A reply to a resolved/closed thread reopens it as pending.
  t.status = "pending";
  writeAll(threads);
  return t;
}

function setStatus(id, status) {
  if (STATUSES.indexOf(status) < 0) return null;
  const threads = readAll();
  const t = threads.find((x) => x.id === id);
  if (!t) return null;
  t.status = status;
  t.updatedAt = new Date().toISOString();
  writeAll(threads);
  return t;
}

// Record the outcome of an appeal on the thread itself (the actual unban is done
// by the router via the moderation store).
function recordAppealDecision(id, decision, by, note) {
  const threads = readAll();
  const t = threads.find((x) => x.id === id);
  if (!t) return null;
  const now = new Date().toISOString();
  if (!Array.isArray(t.messages)) t.messages = [];
  const label = decision === "approve" ? "Appeal approved — the ban has been lifted." : "Appeal reviewed — the decision stands.";
  t.messages.push({ from: "staff", author: by, text: (note ? note + "\n\n" : "") + label, at: now });
  t.meta = Object.assign({}, t.meta, { appeal: { decision, by, at: now } });
  t.status = decision === "approve" ? "resolved" : "closed";
  t.unreadForStaff = false;
  t.unreadForUser = true;
  t.updatedAt = now;
  writeAll(threads);
  return t;
}

module.exports = { STATUSES, TYPES, readAll, byId, summarize, list, counts, markStaffRead, addStaffMessage, setStatus, recordAppealDecision };
