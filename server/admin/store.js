"use strict";
// Persistence for the admin panel.
//
// IMPORTANT: the panel only ever READS the shared chat data (users.json). It
// NEVER writes it — that file is owned by the chat server and writing it from a
// second process would race and risk corruption. Admin-owned state (admins,
// bans, audit) lives in server/data/admin/ instead.

const fs = require("fs");
const crypto = require("crypto");
const cfg = require("./config");

function readJson(file, fallback) {
  try { return JSON.parse(fs.readFileSync(file, "utf8")); } catch (_) { return fallback; }
}
// Atomic write: temp file + rename, so a crash mid-write can't truncate state.
function writeJsonAtomic(file, obj) {
  const tmp = file + ".tmp";
  fs.writeFileSync(tmp, JSON.stringify(obj, null, 2), { mode: 0o600 });
  fs.renameSync(tmp, file);
}

// ── admins ──────────────────────────────────────────────────────────────────
function getAdmins() {
  const j = readJson(cfg.ADMINS_FILE, { admins: [] });
  return Array.isArray(j.admins) ? j.admins : [];
}
function saveAdmins(admins) {
  writeJsonAtomic(cfg.ADMINS_FILE, { admins });
}
function findAdminByUsername(username) {
  const u = String(username || "").toLowerCase();
  return getAdmins().find((a) => (a.username || "").toLowerCase() === u) || null;
}
function findAdminById(id) {
  return getAdmins().find((a) => a.id === id) || null;
}
function updateAdmin(id, patch) {
  const admins = getAdmins();
  const i = admins.findIndex((a) => a.id === id);
  if (i < 0) return null;
  admins[i] = { ...admins[i], ...patch };
  saveAdmins(admins);
  return admins[i];
}
function addAdmin(admin) {
  const admins = getAdmins();
  admins.push(admin);
  saveAdmins(admins);
  return admin;
}

// ── chat data (READ-ONLY view of the chat server's data) ─────────────────────
// The chat server persists collections as Map entries: an array of [key, obj]
// pairs. Also tolerate a plain array of objects or an object keyed by id.
function normalizeList(raw) {
  if (Array.isArray(raw)) {
    if (raw.length && Array.isArray(raw[0]) && raw[0].length === 2 && raw[0][1] && typeof raw[0][1] === "object") {
      return raw.map((p) => p[1]).filter(Boolean);
    }
    return raw;
  }
  if (raw && typeof raw === "object") return Object.values(raw);
  return [];
}
// ── Data minimisation ───────────────────────────────────────────────────
// Identity and moderation state only. Everything describing what a person DID
// is dropped here, before any router sees it:
//   devices       - labels, registration times and key-proof times are a record
//                   of when, and on what hardware, someone used the app
//   passwordHash  - never leaves this file
// The panel gets exactly one activity fact, from lastLoginDates(): a date.
const USER_FIELDS = ["id", "username", "name", "email", "phoneNumber", "avatar", "bio"];

function projectUser(u) {
  const out = {};
  for (const f of USER_FIELDS) if (u[f] !== undefined) out[f] = u[f];
  return out;
}

// Bots (server/src/bots.ts) have accounts in users.json so they can sit in
// chats, but they are not people: they never appear among users, in user
// counts or in moderation. Bots are reviewed in Advice → Bots instead.
function readUsers() {
  return normalizeList(readJson(cfg.USERS_FILE, [])).filter((u) => u && !u.isBot).map(projectUser);
}

function readChats() { return normalizeList(readJson(cfg.CHATS_FILE, [])); }
function readTokens() { return normalizeList(readJson(cfg.TOKENS_FILE, [])); }

/**
 * username -> "YYYY-MM-DD" the account was created. Date only, like
 * lastLoginDates().
 *
 * New accounts store createdAt at sign-up. Older ones never did, so the
 * earliest evidence of the account stands in: its first registered device
 * (sign-up registers one), else the earlier of its first message and its
 * first login. Device records
 * are read here and nothing but this date leaves the store. Accounts with no
 * evidence at all are left out rather than guessed.
 */
function accountCreatedDates() {
  const out = {};
  const firstMsg = {};
  const raw = normalizeList(readJson(cfg.USERS_FILE, [])).filter((u) => u && !u.isBot);
  const need = new Set();
  for (const u of raw) {
    const key = String(u.username || "").toLowerCase();
    if (!key) continue;
    let at = Number(u.createdAt) || 0;
    if (!at && Array.isArray(u.devices)) {
      for (const d of u.devices) {
        const t = Number(d && d.addedAt) || 0;
        if (t && (!at || t < at)) at = t;
      }
    }
    if (at) out[key] = new Date(at).toISOString().slice(0, 10);
    else need.add(key);
  }
  if (need.size) {
    for (const m of readMessages()) {
      const from = m && m.sender ? String(m.sender).toLowerCase() : "";
      if (!need.has(from)) continue;
      const day = String((m && m.timestamp) || "").slice(0, 10);
      if (/^\d{4}-\d{2}-\d{2}$/.test(day) && (!firstMsg[from] || day < firstMsg[from])) firstMsg[from] = day;
    }
    // Their first login (sign-up logs in), when an earlier day than the
    // first message or the only evidence left.
    for (const t of readTokens()) {
      const u = String((t && t.username) || "").toLowerCase();
      const at = t && (t.createdAt || 0);
      if (!need.has(u) || !at) continue;
      const day = new Date(at).toISOString().slice(0, 10);
      if (!firstMsg[u] || day < firstMsg[u]) firstMsg[u] = day;
    }
    Object.assign(out, firstMsg);
  }
  return out;
}

/**
 * username -> "YYYY-MM-DD" of the most recent login.
 *
 * Date, not timestamp. "Last seen 14:07 from 203.0.113.7 on an iPhone" is a
 * surveillance record; "last login 2026-08-23" answers the only question an
 * operator needs — is this account in use — and nothing more. The ip and ua
 * columns that exist in tokens.json are never read here.
 */
function lastLoginDates() {
  const out = {};
  for (const t of readTokens()) {
    const u = String((t && t.username) || "").toLowerCase();
    const at = t && (t.createdAt || 0);
    if (!u || !at) continue;
    const day = new Date(at).toISOString().slice(0, 10);
    if (!out[u] || day > out[u]) out[u] = day;
  }
  return out;
}

/** How many logins landed on each given YYYY-MM-DD. Counts, no names. */
function loginCountsByDay(dayKeys) {
  const idx = {};
  (dayKeys || []).forEach((k, i) => { idx[k] = i; });
  const counts = new Array((dayKeys || []).length).fill(0);
  for (const t of readTokens()) {
    const at = t && (t.createdAt || 0);
    if (!at) continue;
    const j = idx[new Date(at).toISOString().slice(0, 10)];
    if (j !== undefined) counts[j]++;
  }
  return counts;
}

/**
 * username -> { total, recent } login counts, for the abuse detector only.
 *
 * Stays inside the store so spam.js can turn it into a yes/no and drop it.
 * No route receives this map.
 */
function loginRates() {
  const DAY = 86400000;
  const now = Date.now();
  const out = {};
  for (const t of readTokens()) {
    const u = String((t && t.username) || "").toLowerCase();
    if (!u) continue;
    const e = out[u] = out[u] || { total: 0, recent: 0 };
    e.total++;
    if (now - (t.createdAt || 0) < DAY) e.recent++;
  }
  return out;
}

function countChats() { return readChats().length; }

// messages.json is the big one (MBs) — cache by mtime so repeated reads (live
// ticks + queries) don't re-parse it every time.
let _msgCache = { mtime: -1, data: [] };
function readMessages() {
  try {
    const st = fs.statSync(cfg.MESSAGES_FILE);
    if (st.mtimeMs !== _msgCache.mtime) {
      _msgCache = { mtime: st.mtimeMs, data: normalizeList(readJson(cfg.MESSAGES_FILE, [])) };
    }
    return _msgCache.data;
  } catch (_) { return []; }
}

/**
 * Platform-level message aggregates.
 *
 * readMessages stays private to this module. Everything the panel may know
 * about messages is a number computed here — totals, per-day counts, per-day
 * distinct-sender counts. Sender names are used to size a Set and discarded in
 * the same loop; none can reach a caller.
 *
 * That is the whole point: a route holding an array of messages can always be
 * made to answer "what did this person send". A route holding an integer
 * cannot.
 */
function messageStats(dayKeys, todayKey) {
  const idx = {};
  (dayKeys || []).forEach((k, i) => { idx[k] = i; });
  const n = (dayKeys || []).length;
  const perDay = new Array(n).fill(0);
  const bytesPerDay = new Array(n).fill(0);
  const dauSets = new Array(n).fill(null).map(() => new Set());
  const hoursToday = new Array(24).fill(0);
  const mau = new Set();
  const activeRecent = new Set();
  const now = Date.now();
  let total = 0, totalBytes = 0, lastMinute = 0;
  // Bots send messages, but they aren't active users: they never count
  // towards DAU/MAU/"active now" (their messages still count as messages).
  const bots = new Set(normalizeList(readJson(cfg.USERS_FILE, []))
    .filter((u) => u && u.isBot).map((u) => String(u.username || "").toLowerCase()));

  for (const m of readMessages()) {
    total++;
    const ts = m && m.timestamp;
    const t = Date.parse(ts) || 0;
    const bytes = m && m.text ? Buffer.byteLength(String(m.text), "utf8") : 0;
    totalBytes += bytes;
    if (t && now - t < 60000) lastMinute++;
    const from = m && m.sender ? String(m.sender).toLowerCase() : "";
    const sender = bots.has(from) ? "" : from;
    if (sender && t && now - t < 300000) activeRecent.add(sender);
    if (!ts) continue;
    const k = String(ts).slice(0, 10);
    const j = idx[k];
    if (j !== undefined) {
      perDay[j]++;
      bytesPerDay[j] += bytes;
      if (sender) { dauSets[j].add(sender); mau.add(sender); }
    }
    if (k === todayKey) {
      const h = new Date(t).getHours();
      if (h >= 0 && h < 24) hoursToday[h]++;
    }
  }
  return {
    total, totalBytes, lastMinute,
    perDay, bytesPerDay,
    dauPerDay: dauSets.map((x) => x.size),
    mau: mau.size,
    activeNow: activeRecent.size,
    hoursToday,
  };
}

// ── bans (admin-owned; the chat server reads this to enforce) ───────────────
function getBans() {
  return readJson(cfg.BANS_FILE, { banned: {} }).banned || {};
}
function setBan(username, banned, meta) {
  const j = readJson(cfg.BANS_FILE, { banned: {} });
  if (!j.banned) j.banned = {};
  const key = String(username || "").toLowerCase();
  if (banned) j.banned[key] = { ...meta, at: new Date().toISOString() };
  else delete j.banned[key];
  writeJsonAtomic(cfg.BANS_FILE, j);
  return j.banned;
}

// ── Alline Advice IP bans (guest support-center visitors have no account, so
// bans are keyed by IP, not username) — admin-owned, chat server reads this to
// enforce on /advice/* + the /advice socket namespace.
function getAdviceBans() {
  return readJson(cfg.ADVICE_BANS_FILE, { banned: {} }).banned || {};
}
function setAdviceBan(ip, rec) {
  const j = readJson(cfg.ADVICE_BANS_FILE, { banned: {} });
  if (!j.banned) j.banned = {};
  j.banned[ip] = rec;
  writeJsonAtomic(cfg.ADVICE_BANS_FILE, j);
  return j.banned;
}
function clearAdviceBan(ip) {
  const j = readJson(cfg.ADVICE_BANS_FILE, { banned: {} });
  if (j.banned) delete j.banned[ip];
  writeJsonAtomic(cfg.ADVICE_BANS_FILE, j);
  return j.banned || {};
}
// A temporary ban past its expiresAt is treated as inactive (left in the file
// for history, same convention as the real-account moderation.json).
function activeAdviceBanRecord(rec) {
  if (!rec) return null;
  if (rec.type === "temporary" && rec.expiresAt && Date.now() >= Date.parse(rec.expiresAt)) return null;
  return rec;
}
function activeAdviceBan(ip) {
  return activeAdviceBanRecord(getAdviceBans()[ip]);
}

// ── moderation (mute / ban / scheduled delete) — admin-owned, chat server
// reads it to enforce. One active record per user (history lives in the audit).
function getModeration() { return readJson(cfg.MODERATION_FILE, { actions: {} }).actions || {}; }
function setModeration(username, rec) {
  const j = readJson(cfg.MODERATION_FILE, { actions: {} });
  if (!j.actions) j.actions = {};
  j.actions[String(username || "").toLowerCase()] = rec;
  writeJsonAtomic(cfg.MODERATION_FILE, j);
  return j.actions;
}
function clearModeration(username) {
  const j = readJson(cfg.MODERATION_FILE, { actions: {} });
  if (j.actions) delete j.actions[String(username || "").toLowerCase()];
  writeJsonAtomic(cfg.MODERATION_FILE, j);
}

// ── hard-ban blocklist (lifetime + re-registration block) ───────────────────
// Records the banned person's identity signals (email / phone / device keys) so
// the chat server can refuse — or auto-ban — any NEW account matching them.
function emptyHardban() { return { entries: [], byEmail: {}, byPhone: {}, byDevice: {} }; }
function getHardban() { const j = readJson(cfg.HARDBAN_FILE, emptyHardban()); return { ...emptyHardban(), ...j }; }
function addHardban(entry) {
  const j = getHardban();
  j.entries.push(entry);
  if (entry.email) j.byEmail[String(entry.email).toLowerCase()] = entry.username;
  if (entry.phone) j.byPhone[String(entry.phone)] = entry.username;
  for (const k of (entry.deviceKeys || [])) if (k) j.byDevice[k] = entry.username;
  writeJsonAtomic(cfg.HARDBAN_FILE, j);
  return j;
}
// Remove every blocklist entry for a username — used when a lifetime-ban appeal
// is approved, so the person can register / sign in again.
function removeHardban(username) {
  const u = String(username || "").toLowerCase();
  const j = getHardban();
  j.entries = (j.entries || []).filter((e) => String(e.username || "").toLowerCase() !== u);
  for (const map of ["byEmail", "byPhone", "byDevice"]) {
    for (const k of Object.keys(j[map] || {})) {
      if (String(j[map][k] || "").toLowerCase() === u) delete j[map][k];
    }
  }
  writeJsonAtomic(cfg.HARDBAN_FILE, j);
  return j;
}

module.exports = {
  readJson, writeJsonAtomic,
  getAdmins, saveAdmins, findAdminByUsername, findAdminById, updateAdmin, addAdmin,
  // readMessages, readChats and readTokens are deliberately NOT exported. They
  // return per-person records; the aggregates and the login date below are the
  // only forms in which any of that may leave this module.
  readUsers, messageStats, countChats, lastLoginDates, accountCreatedDates, loginCountsByDay, loginRates,
  getBans, setBan,
  getAdviceBans, setAdviceBan, clearAdviceBan, activeAdviceBan, activeAdviceBanRecord,
  getModeration, setModeration, clearModeration,
  getHardban, addHardban, removeHardban,
  newId: () => crypto.randomUUID(),
};
