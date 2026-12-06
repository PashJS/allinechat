"use strict";
// alline-admin — a SEPARATE process from the chat server.
//
// Binds to 127.0.0.1 only: it is never meant to face the internet directly.
// Put it behind nginx with an IP allowlist (and ideally a VPN) on a dedicated
// subdomain. Run with:  node server/admin/server.js  (or a dedicated PM2 app).

const path = require("path");
const http = require("http");
const express = require("express");
const WebSocket = require("ws");
const cfg = require("./config");
const authMod = require("./auth");
const usersRouter = require("./users");
const consoleRouter = require("./console");
const supportRouter = require("./support");
const btwRouter = require("./btw");
const miniappsRouter = require("./miniapps");
const botsRouter = require("./bots");
const mailRouter = require("./mail");
const visitsRouter = require("./visits");
const aisRouter = require("./ais");
const stats = require("./stats");

// ── AIS in the admin process ────────────────────────────────────────────────
// The panel is the highest-value target on the box: it reads every account and
// can moderate them. It also legitimately runs exactly ONE command — a
// hardcoded `df` for the disk widget — so it gets an allowlist of one rather
// than an exemption. Everything else still trips the alarm.
//
// Integrity scanning is left to the chat server, which already baselines this
// same directory; arming a second scanner over the same files would only
// double the I/O and the noise.
try {
  const AIS = require("../dist/ais.js");
  AIS.start({
    root: path.join(__dirname, ".."),
    dataDir: path.join(__dirname, "..", "data"),
    enforce: process.env.AIS_ENFORCE !== "0",
    allowCommands: [/^df/],
    scanFiles: false,
  });
} catch (e) {
  console.warn("AIS unavailable in admin process:", e.message);
}

const app = express();
app.disable("x-powered-by");
app.set("trust proxy", "loopback"); // real client IP via X-Forwarded-For from nginx

// ── security headers on every response ──────────────────────────────────────
app.use((req, res, next) => {
  res.setHeader("Content-Security-Policy",
    "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; " +
    "connect-src 'self'; font-src 'self'; object-src 'none'; base-uri 'none'; " +
    "form-action 'self'; frame-ancestors 'none'");
  res.setHeader("X-Content-Type-Options", "nosniff");
  res.setHeader("X-Frame-Options", "DENY");
  res.setHeader("Referrer-Policy", "no-referrer");
  res.setHeader("Permissions-Policy", "geolocation=(), microphone=(), camera=()");
  res.setHeader("Cross-Origin-Opener-Policy", "same-origin");
  res.setHeader("Strict-Transport-Security", "max-age=63072000; includeSubDomains");
  if (req.path.endsWith(".html") || req.path === "/") {
    res.setHeader("Cache-Control", "no-store");
  }
  next();
});

// 12mb (not 64kb) so Compose's base64-encoded image attachment fits in the
// JSON body — this panel is 127.0.0.1-bound/tunnel-only, not internet-facing,
// so the larger cap doesn't add meaningful DoS exposure.
app.use(express.json({ limit: "12mb" }));

// ── API ─────────────────────────────────────────────────────────────────────
app.get("/api/health", (_req, res) => res.json({ ok: true }));
app.use("/api", authMod.router);
app.use("/api", usersRouter);
app.use("/api", consoleRouter);
app.use("/api", supportRouter);
app.use("/api", btwRouter);
app.use("/api", miniappsRouter);
app.use("/api", botsRouter);
app.use("/api", mailRouter);
app.use("/api", visitsRouter);
app.use("/api", aisRouter);

// ── static UI ───────────────────────────────────────────────────────────────
app.get("/", (_req, res) => res.redirect("/app.html"));
app.use(express.static(path.join(__dirname, "public"), { index: false, extensions: [] }));

// JSON 404 for unknown API routes; everything else → login.
app.use((req, res) => {
  if (req.path.startsWith("/api/")) return res.status(404).json({ error: "Not found" });
  res.redirect("/login.html");
});

// ── HTTP + WebSocket (live analytics) ───────────────────────────────────────
const server = http.createServer(app);

// Live metrics socket at /api/live. Authenticated by the same session cookie;
// same-origin only (SameSite=Strict already blocks cross-site cookie sends).
const wss = new WebSocket.Server({ server, path: "/api/live" });
wss.on("connection", (ws, req) => {
  try {
    const origin = req.headers.origin;
    if (origin && new URL(origin).host !== req.headers.host) { ws.close(4003, "origin"); return; }
  } catch (_) { ws.close(4003, "origin"); return; }
  if (!authMod.getSession(req)) { ws.close(4001, "unauthenticated"); return; }
  try { ws.send(JSON.stringify({ type: "live", data: stats.live() })); } catch (_) {}
});

// Broadcast a live snapshot to all connected dashboards every 3s.
setInterval(() => {
  if (wss.clients.size === 0) return;
  let payload;
  try { payload = JSON.stringify({ type: "live", data: stats.live() }); } catch (_) { return; }
  wss.clients.forEach((c) => { if (c.readyState === WebSocket.OPEN) { try { c.send(payload); } catch (_) {} } });
}, 3000).unref();

// Real-time support inbox: the chat server appends guest live-chat / ticket
// messages to the SHARED support.json out-of-process. Watch it and nudge every
// open Alline Advice tab so it refetches immediately (debounced) — that's what
// makes the support-center live chat land in the panel in real time.
const fs = require("fs");
try {
  let sTimer = null;
  var pushSupport = function () {
    if (sTimer) clearTimeout(sTimer);
    sTimer = setTimeout(() => {
      if (wss.clients.size === 0) return;
      const payload = JSON.stringify({ type: "support" });
      wss.clients.forEach((c) => { if (c.readyState === WebSocket.OPEN) { try { c.send(payload); } catch (_) {} } });
    }, 200);
  };
  // Watch the DIRECTORY, not the file — the chat server rewrites support.json via
  // write-tmp-then-rename, which invalidates a file-level watch after the first
  // write. The dir inode is stable, so this keeps firing on every guest message.
  fs.watch(path.dirname(cfg.SUPPORT_FILE), (_evt, filename) => {
    if (filename && String(filename).indexOf("support.json") === 0) pushSupport();
  });
} catch (e) {
  console.error("[alline-admin] support watch unavailable:", e.message);
}

server.listen(cfg.PORT, cfg.HOST, () => {
  console.log(`[alline-admin] listening on http://${cfg.HOST}:${cfg.PORT} (localhost only)`);
});
