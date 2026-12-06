"use strict";
// Append-only, tamper-evident audit log. Every admin action is one JSON line.
// Each line carries the SHA-256 of (previous line's hash + this entry), forming
// a hash chain — so deleting or editing any past line breaks verification.

const fs = require("fs");
const crypto = require("crypto");
const cfg = require("./config");

function lastHash() {
  try {
    const data = fs.readFileSync(cfg.AUDIT_FILE, "utf8").trimEnd();
    if (!data) return "GENESIS";
    const last = data.slice(data.lastIndexOf("\n") + 1);
    return JSON.parse(last).hash || "GENESIS";
  } catch (_) {
    return "GENESIS";
  }
}

/**
 * Record an action. `entry` = { actor, role, action, target?, ip?, ua?, detail? }.
 */
function audit(entry) {
  try {
    const prev = lastHash();
    const base = {
      ts: new Date().toISOString(),
      actor: entry.actor || "?",
      role: entry.role || "",
      action: entry.action || "",
      target: entry.target || "",
      ip: entry.ip || "",
      ua: (entry.ua || "").slice(0, 200),
      detail: entry.detail || "",
      prevHash: prev,
    };
    const hash = crypto.createHash("sha256")
      .update(prev + JSON.stringify(base)).digest("hex");
    fs.appendFileSync(cfg.AUDIT_FILE, JSON.stringify({ ...base, hash }) + "\n");
  } catch (_) {
    // Auditing must never crash a request, but a failure here is itself notable.
    try { console.error("[audit] write failed"); } catch (_) {}
  }
}

/** Most recent [limit] entries (newest last). */
function readAudit(limit = 200) {
  try {
    const lines = fs.readFileSync(cfg.AUDIT_FILE, "utf8").trimEnd().split("\n");
    return lines.slice(-limit).map((l) => { try { return JSON.parse(l); } catch (_) { return null; } }).filter(Boolean);
  } catch (_) {
    return [];
  }
}

module.exports = { audit, readAudit };
