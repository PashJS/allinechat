"use strict";
// Authentication + session + authorization for the admin panel.
//
// Flow:  POST /login {username,password}  →  (verify scrypt, lockout)  →  MFA-pending token
//        POST /login/totp {pending,code}  →  (verify TOTP)            →  real session cookie
//
// Sessions are server-side (in-memory, instantly revocable). The cookie only
// carries a signed session id. Every mutating request must also present the
// per-session CSRF token. Destructive actions additionally require a recent
// step-up (re-enter TOTP via /reauth).

const express = require("express");
const cfg = require("./config");
const C = require("./cryptoutil");
const store = require("./store");
const { audit } = require("./audit");

const router = express.Router();

// ── in-memory state ─────────────────────────────────────────────────────────
const sessions = new Map();   // sid → session
const rate = new Map();       // key → { count, resetAt }

function rateOk(key, max, windowMs) {
  const now = Date.now();
  const r = rate.get(key);
  if (!r || now > r.resetAt) { rate.set(key, { count: 1, resetAt: now + windowMs }); return true; }
  if (r.count >= max) return false;
  r.count++;
  return true;
}
setInterval(() => { // prune expired rate buckets + sessions
  const now = Date.now();
  for (const [k, r] of rate) if (now > r.resetAt) rate.delete(k);
  for (const [sid, s] of sessions) {
    if (now - s.lastSeenAt > cfg.SESSION_IDLE_MS || now - s.createdAt > cfg.SESSION_ABS_MS) sessions.delete(sid);
  }
}, 60 * 1000).unref();

// ── helpers ─────────────────────────────────────────────────────────────────
function clientIp(req) { return (req.ip || "").replace("::ffff:", "") || "?"; }
function ua(req) { return req.headers["user-agent"] || ""; }
function roleRank(role) { return cfg.ROLES.indexOf(role); }

function parseCookies(req) {
  const out = {};
  const h = req.headers.cookie;
  if (!h) return out;
  for (const part of h.split(";")) {
    const i = part.indexOf("=");
    if (i < 0) continue;
    out[part.slice(0, i).trim()] = decodeURIComponent(part.slice(i + 1).trim());
  }
  return out;
}
// `Secure` is only valid over HTTPS. Over a plain-HTTP SSH tunnel / localhost the
// browser would DROP a Secure cookie (looking like "logged out on every
// refresh"), so we add Secure only when the request actually arrived over TLS.
function isSecureReq(req) {
  return !!(req && (req.secure || String(req.headers["x-forwarded-proto"] || "").split(",")[0].trim() === "https"));
}
function setSessionCookie(res, sid, req) {
  const signed = C.signValue(sid, cfg.secrets.cookieSecret);
  const secure = isSecureReq(req) ? "; Secure" : "";
  res.setHeader("Set-Cookie",
    `${cfg.COOKIE_NAME}=${encodeURIComponent(signed)}; HttpOnly${secure}; SameSite=Strict; Path=/; Max-Age=${Math.floor(cfg.SESSION_ABS_MS / 1000)}`);
}
function clearSessionCookie(res, req) {
  const secure = isSecureReq(req) ? "; Secure" : "";
  res.setHeader("Set-Cookie", `${cfg.COOKIE_NAME}=; HttpOnly${secure}; SameSite=Strict; Path=/; Max-Age=0`);
}
function getSession(req) {
  const raw = parseCookies(req)[cfg.COOKIE_NAME];
  if (!raw) return null;
  const sid = C.verifyValue(raw, cfg.secrets.cookieSecret);
  if (!sid) return null;
  const s = sessions.get(sid);
  if (!s) return null;
  const now = Date.now();
  if (now - s.lastSeenAt > cfg.SESSION_IDLE_MS || now - s.createdAt > cfg.SESSION_ABS_MS) {
    sessions.delete(sid);
    return null;
  }
  s.lastSeenAt = now;
  return s;
}
function decryptTotp(admin) {
  return C.aesDecrypt(admin.totpSecretEnc, cfg.secrets.aesKey);
}

// Create a live session for an authenticated admin and return the JSON body.
// Shared by the TOTP path and the password-only (no-TOTP) path.
function startSession(res, admin, ip, req) {
  const sid = C.randomB64url(32);
  const now = Date.now();
  const session = {
    adminId: admin.id, username: admin.username, role: admin.role,
    csrf: C.randomB64url(24), createdAt: now, lastSeenAt: now, ip, reauthAt: 0,
  };
  sessions.set(sid, session);
  setSessionCookie(res, sid, req);
  const newIp = admin.lastLoginIp && admin.lastLoginIp !== ip;
  store.updateAdmin(admin.id, {
    failedAttempts: 0, lockedUntil: null,
    lastLoginAt: new Date().toISOString(), lastLoginIp: ip,
  });
  audit({ actor: admin.username, role: admin.role, action: newIp ? "login_success_new_ip" : "login_success", ip, ua: ua(req) });
  return { ok: true, username: admin.username, role: admin.role, csrf: session.csrf };
}

// ── middleware ──────────────────────────────────────────────────────────────
function requireAuth(req, res, next) {
  const s = getSession(req);
  if (!s) return res.status(401).json({ error: "Not authenticated" });
  req.session = s;
  req.admin = { id: s.adminId, username: s.username, role: s.role };
  next();
}
function requireRole(minRole) {
  return (req, res, next) => {
    if (!req.admin || roleRank(req.admin.role) < roleRank(minRole)) {
      return res.status(403).json({ error: "Insufficient privileges" });
    }
    next();
  };
}
function requireCsrf(req, res, next) {
  if (!["POST", "PUT", "PATCH", "DELETE"].includes(req.method)) return next();
  const token = req.headers["x-csrf-token"];
  if (!req.session || !token || token !== req.session.csrf) {
    return res.status(403).json({ error: "Bad CSRF token" });
  }
  next();
}
function requireReauth(req, res, next) {
  if (!req.session || Date.now() - (req.session.reauthAt || 0) > cfg.REAUTH_TTL_MS) {
    return res.status(403).json({ error: "Step-up required", reauth: true });
  }
  next();
}

// ── routes ──────────────────────────────────────────────────────────────────
const GENERIC = "Invalid credentials or code"; // no user enumeration

router.post("/login", (req, res) => {
  const ip = clientIp(req);
  if (!rateOk("login:" + ip, cfg.LOGIN_MAX_PER_WINDOW, cfg.LOGIN_WINDOW_MS)) {
    return res.status(429).json({ error: "Too many attempts. Try again later." });
  }
  const username = String((req.body && req.body.username) || "").trim();
  const password = String((req.body && req.body.password) || "");
  if (!username || !password) return res.status(400).json({ error: GENERIC });

  const admin = store.findAdminByUsername(username);
  // Always do the work + return a generic error so timing/responses don't leak
  // whether the account exists or the password vs the lock was the problem.
  if (!admin) { C.verifyPassword(password, "scrypt$1$1$1$x$x"); return res.status(401).json({ error: GENERIC }); }

  if (admin.lockedUntil && Date.now() < admin.lockedUntil) {
    audit({ actor: admin.username, role: admin.role, action: "login_locked", ip, ua: ua(req) });
    return res.status(401).json({ error: GENERIC });
  }
  if (!C.verifyPassword(password, admin.passwordHash)) {
    const fails = (admin.failedAttempts || 0) + 1;
    const patch = { failedAttempts: fails };
    if (fails >= cfg.LOCK_THRESHOLD) { patch.lockedUntil = Date.now() + cfg.LOCK_MS; patch.failedAttempts = 0; }
    store.updateAdmin(admin.id, patch);
    audit({ actor: admin.username, role: admin.role, action: "login_fail", ip, ua: ua(req), detail: `attempt ${fails}` });
    return res.status(401).json({ error: GENERIC });
  }
  store.updateAdmin(admin.id, { failedAttempts: 0, lockedUntil: null });
  if (admin.totpEnabled) {
    // Password OK → hand back a short-lived MFA-pending token; no session yet.
    const pending = C.signToken({ aid: admin.id, stage: "mfa" }, cfg.secrets.tokenSecret, cfg.MFA_TTL_MS);
    audit({ actor: admin.username, role: admin.role, action: "login_password_ok", ip, ua: ua(req) });
    return res.json({ mfa: true, pending });
  }
  // Password-only account (no TOTP) → sign in directly. Only safe behind an SSH
  // tunnel / VPN / IP allowlist, where the network is the real second factor.
  audit({ actor: admin.username, role: admin.role, action: "login_password_only", ip, ua: ua(req) });
  res.json(startSession(res, admin, ip, req));
});

router.post("/login/totp", (req, res) => {
  const ip = clientIp(req);
  if (!rateOk("totp:" + ip, cfg.LOGIN_MAX_PER_WINDOW, cfg.LOGIN_WINDOW_MS)) {
    return res.status(429).json({ error: "Too many attempts. Try again later." });
  }
  const pending = String((req.body && req.body.pending) || "");
  const code = String((req.body && req.body.code) || "");
  const tok = C.verifyToken(pending, cfg.secrets.tokenSecret);
  if (!tok || tok.stage !== "mfa") return res.status(401).json({ error: GENERIC });

  const admin = store.findAdminById(tok.aid);
  if (!admin || !admin.totpEnabled) return res.status(401).json({ error: GENERIC });
  if (admin.lockedUntil && Date.now() < admin.lockedUntil) return res.status(401).json({ error: GENERIC });

  let ok = false;
  try { ok = C.totpVerify(decryptTotp(admin), code, 1); } catch (_) { ok = false; }
  if (!ok) {
    const fails = (admin.failedAttempts || 0) + 1;
    const patch = { failedAttempts: fails };
    if (fails >= cfg.LOCK_THRESHOLD) { patch.lockedUntil = Date.now() + cfg.LOCK_MS; patch.failedAttempts = 0; }
    store.updateAdmin(admin.id, patch);
    audit({ actor: admin.username, role: admin.role, action: "login_totp_fail", ip, ua: ua(req) });
    return res.status(401).json({ error: GENERIC });
  }

  // Success → create the session.
  res.json(startSession(res, admin, ip, req));
});

router.post("/logout", requireAuth, requireCsrf, (req, res) => {
  const raw = parseCookies(req)[cfg.COOKIE_NAME];
  const sid = raw && C.verifyValue(raw, cfg.secrets.cookieSecret);
  if (sid) sessions.delete(sid);
  clearSessionCookie(res, req);
  audit({ actor: req.admin.username, role: req.admin.role, action: "logout", ip: clientIp(req), ua: ua(req) });
  res.json({ ok: true });
});

router.get("/me", requireAuth, (req, res) => {
  const a = store.findAdminById(req.admin.id) || {};
  res.json({ username: req.admin.username, role: req.admin.role, csrf: req.session.csrf, totp: !!a.totpEnabled });
});

// Step-up before destructive actions: re-enter TOTP if the account has 2FA,
// otherwise re-enter the password. Valid for REAUTH_TTL_MS.
router.post("/reauth", requireAuth, requireCsrf, (req, res) => {
  const admin = store.findAdminById(req.admin.id);
  const code = String((req.body && req.body.code) || "");
  const password = String((req.body && req.body.password) || "");
  let ok = false;
  try {
    if (admin && admin.totpEnabled) ok = C.totpVerify(decryptTotp(admin), code, 1);
    else if (admin) ok = C.verifyPassword(password, admin.passwordHash);
  } catch (_) {}
  if (!ok) {
    audit({ actor: req.admin.username, role: req.admin.role, action: "reauth_fail", ip: clientIp(req), ua: ua(req) });
    return res.status(401).json({ error: "Invalid code" });
  }
  req.session.reauthAt = Date.now();
  audit({ actor: req.admin.username, role: req.admin.role, action: "reauth_ok", ip: clientIp(req), ua: ua(req) });
  res.json({ ok: true });
});

module.exports = { router, requireAuth, requireRole, requireCsrf, requireReauth, clientIp, ua, getSession };
