"use strict";
// Non-interactive admin creator (for scripted/first-run setup on the server):
//   AU=<username> AP=<password> node admin/quickadmin.js
// Creates a password-only superadmin if it doesn't already exist. Safe to re-run.
const cfg = require("./config");
const C = require("./cryptoutil");
const store = require("./store");

const u = String(process.env.AU || "").toLowerCase().trim();
const p = String(process.env.AP || "");
if (!u || p.length < 10) { console.error("quickadmin: need AU and AP (>=10 chars)"); process.exit(1); }
if (store.findAdminByUsername(u)) { console.log("quickadmin: '" + u + "' already exists — leaving as is"); process.exit(0); }

store.addAdmin({
  id: store.newId(),
  username: u,
  passwordHash: C.hashPassword(p),
  totpSecretEnc: null,
  totpEnabled: false,
  role: "superadmin",
  failedAttempts: 0,
  lockedUntil: null,
  createdAt: new Date().toISOString(),
  lastLoginAt: null,
  lastLoginIp: null,
});
console.log("quickadmin: created superadmin '" + u + "'");
