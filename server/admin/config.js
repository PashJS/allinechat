"use strict";
// Paths, constants, and secret material for the admin panel.
//
// Secrets (cookie-signing key, token key, AES key for the TOTP-secret-at-rest)
// are generated once and persisted to server/data/admin/secret.json, which is
// gitignored. You can override any of them via env vars in production.

const fs = require("fs");
const path = require("path");
const crypto = require("crypto");

const ADMIN_DIR = __dirname;
// Loads the SAME root .env the chat server reads (server/.env, one level up
// from admin/) — this is where RESEND_API_KEY lives. Explicit path rather than
// relying on process.cwd() (which depends on how PM2 was invoked). Silently a
// no-op if the file doesn't exist (e.g. local dev without one).
require("dotenv").config({ path: path.join(ADMIN_DIR, "..", ".env") });
const DATA_DIR = path.join(__dirname, "..", "data");      // shared with the chat server (READ-ONLY here)
const ADMIN_DATA = path.join(DATA_DIR, "admin");          // admin-owned files (admins, audit, bans, secrets)

fs.mkdirSync(ADMIN_DATA, { recursive: true });

// ── secrets ─────────────────────────────────────────────────────────────────
const SECRET_FILE = path.join(ADMIN_DATA, "secret.json");
function loadSecrets() {
  let s = {};
  try { s = JSON.parse(fs.readFileSync(SECRET_FILE, "utf8")); } catch (_) {}
  let changed = false;
  const ensure = (k, gen) => { if (!s[k]) { s[k] = gen(); changed = true; } };
  ensure("cookieSecret", () => crypto.randomBytes(32).toString("base64"));
  ensure("tokenSecret", () => crypto.randomBytes(32).toString("base64"));
  ensure("aesKey", () => crypto.randomBytes(32).toString("base64")); // 256-bit
  if (changed) {
    fs.writeFileSync(SECRET_FILE, JSON.stringify(s, null, 2), { mode: 0o600 });
  }
  // Env overrides win (lets you keep secrets out of disk in prod).
  return {
    cookieSecret: process.env.ADMIN_COOKIE_SECRET || s.cookieSecret,
    tokenSecret: process.env.ADMIN_TOKEN_SECRET || s.tokenSecret,
    aesKey: process.env.ADMIN_AES_KEY || s.aesKey,
  };
}

module.exports = {
  ADMIN_DIR,
  DATA_DIR,
  ADMIN_DATA,
  USERS_FILE: path.join(DATA_DIR, "users.json"),
  MESSAGES_FILE: path.join(DATA_DIR, "messages.json"),
  CHATS_FILE: path.join(DATA_DIR, "chats.json"),
  TOKENS_FILE: path.join(DATA_DIR, "tokens.json"),
  // Written by the chat server when it serves a public page. Three fields per
  // row (at / user / page) and a 7-day life — see recordVisit() there.
  VISITS_FILE: path.join(DATA_DIR, "visits.json"),
  // Written by the chat server's edge guard; UNBLOCK_FILE is the release queue
  // it consumes (we cannot reach into that process's memory directly).
  BLOCKED_FILE: path.join(DATA_DIR, "blocked.json"),
  UNBLOCK_FILE: path.join(DATA_DIR, "unblock.json"),
  ADMINS_FILE: path.join(ADMIN_DATA, "admins.json"),
  BANS_FILE: path.join(ADMIN_DATA, "bans.json"),
  MODERATION_FILE: path.join(ADMIN_DATA, "moderation.json"),
  HARDBAN_FILE: path.join(ADMIN_DATA, "hardban.json"),
  // Alline Advice: IP bans for anonymous support-center visitors. Admin-owned;
  // the chat server reads this (read-only) to enforce on /advice/* + the
  // /advice socket namespace. Keyed by IP, not username — guests have no account.
  ADVICE_BANS_FILE: path.join(ADMIN_DATA, "advice-bans.json"),
  // Support inbox ("Alline Advice"). Lives in the SHARED data dir (not admin-
  // owned): the chat server appends incoming tickets/appeals/reports here and
  // this panel writes staff replies + status back. Both use atomic writes.
  SUPPORT_FILE: path.join(DATA_DIR, "support.json"),
  AUDIT_FILE: path.join(ADMIN_DATA, "audit.log"),
  secrets: loadSecrets(),

  HOST: process.env.ADMIN_HOST || "127.0.0.1", // localhost-only by default
  PORT: parseInt(process.env.ADMIN_PORT || "8090", 10),

  ISSUER: "Alline 360",
  COOKIE_NAME: "asid",

  // session lifetimes
  SESSION_IDLE_MS: 15 * 60 * 1000,  // sliding idle timeout
  SESSION_ABS_MS: 8 * 60 * 60 * 1000, // hard cap
  REAUTH_TTL_MS: 5 * 60 * 1000,     // how long a step-up stays valid
  MFA_TTL_MS: 2 * 60 * 1000,        // password→TOTP window

  // brute-force protection
  LOGIN_WINDOW_MS: 5 * 60 * 1000,
  LOGIN_MAX_PER_WINDOW: 10,         // per IP
  LOCK_THRESHOLD: 5,                // failed attempts before account lock
  LOCK_MS: 15 * 60 * 1000,

  // roles, lowest → highest privilege
  ROLES: ["viewer", "moderator", "superadmin"],

  // Outbound email ("Compose" in Alline Advice), via Resend — Cloudflare Email
  // Routing only handles INBOUND mail for support@allinechat.com, so this is
  // the actual send path. RESEND_API_KEY unset → sending is disabled, not crashed.
  RESEND_API_KEY: process.env.RESEND_API_KEY || "",
  SUPPORT_FROM_EMAIL: process.env.SUPPORT_FROM_EMAIL || "support@allinechat.com",
  SUPPORT_FROM_NAME: process.env.SUPPORT_FROM_NAME || "Alline Advice",
};
