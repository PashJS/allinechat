"use strict";
// Routes for the SQL console and the analytics dashboard.

const express = require("express");
const { requireAuth, requireRole, requireCsrf, clientIp, ua } = require("./auth");
const { audit } = require("./audit");
const queryEngine = require("./query");
const stats = require("./stats");
const spam = require("./spam");

const router = express.Router();

// Read-only SQL console — superadmin only, CSRF-protected, every query audited.
router.post("/query", requireAuth, requireRole("superadmin"), requireCsrf, (req, res) => {
  const sql = String((req.body && req.body.sql) || "");
  audit({ actor: req.admin.username, role: req.admin.role, action: "query", ip: clientIp(req), ua: ua(req), detail: sql.slice(0, 300) });
  try {
    res.json(queryEngine.run(sql));
  } catch (e) {
    res.status(400).json({ error: e.message });
  }
});

// Heavy day-series aggregation for the charts.
router.get("/stats", requireAuth, (_req, res) => res.json(stats.aggregate()));

// One-shot live snapshot (the WebSocket pushes these continuously).
router.get("/live", requireAuth, (_req, res) => res.json(stats.live()));

// Spam / abuse detection.
router.get("/spam", requireAuth, (_req, res) => res.json(spam.analyze()));

module.exports = router;
