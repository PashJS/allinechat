"use strict";
// Aggregated analytics computed from the chat data (messages/users/chats) plus
// the admin audit log and OS/process metrics. `aggregate()` builds the heavy
// day-series for the charts; `live()` returns a light snapshot pushed over the
// WebSocket every few seconds.

const os = require("os");
const fs = require("fs");
const { execSync } = require("child_process");
const store = require("./store");
const { readAudit } = require("./audit");

// Disk usage of the root filesystem. Prefer in-process fs.statfsSync (Node
// 18.15+); fall back to `df`. Cached ~15s so live ticks stay cheap.
let _disk = { at: 0, data: null };
function r1(x) { return Math.round(x * 10) / 10; }
function disk() {
  const now = Date.now();
  if (_disk.data && now - _disk.at < 15000) return _disk.data;
  let d = { totalGB: 0, freeGB: 0, usedGB: 0, pct: 0 };
  try {
    const s = fs.statfsSync("/");
    const total = s.blocks * s.bsize, free = s.bavail * s.bsize, used = total - free;
    d = { totalGB: r1(total / 1e9), freeGB: r1(free / 1e9), usedGB: r1(used / 1e9), pct: total ? Math.round(used / total * 100) : 0 };
  } catch (_) {
    try {
      const c = execSync("df -kP /", { encoding: "utf8" }).trim().split("\n").pop().split(/\s+/);
      const total = (+c[1]) * 1024, used = (+c[2]) * 1024, free = (+c[3]) * 1024;
      d = { totalGB: r1(total / 1e9), freeGB: r1(free / 1e9), usedGB: r1(used / 1e9), pct: total ? Math.round(used / total * 100) : 0 };
    } catch (_) {}
  }
  _disk = { at: now, data: d };
  return d;
}

const DAYS = 30;
function dayKey(ts) { const d = new Date(ts); return isNaN(d) ? null : d.toISOString().slice(0, 10); }

function aggregate() {
  const users = store.readUsers();
  const now = Date.now();

  const days = [], idx = {};
  for (let i = DAYS - 1; i >= 0; i--) {
    const k = new Date(now - i * 86400000).toISOString().slice(0, 10);
    days.push(k); idx[k] = days.length - 1;
  }
  const todayKey = new Date(now).toISOString().slice(0, 10);
  // Counting happens inside the store, which never hands the records over.
  // What comes back is numbers: how many messages, how many distinct senders.
  // Nothing here can name a person or say what they wrote.
  const ms = store.messageStats(days, todayKey);
  const msgPerDay = ms.perDay;
  const bytesPerDay = ms.bytesPerDay;
  const dauPerDay = ms.dauPerDay;
  const hoursToday = ms.hoursToday;
  const totalBytes = ms.totalBytes;

  // Admin logins per day (from the audit trail).
  const loginsPerDay = new Array(DAYS).fill(0);
  for (const e of readAudit(3000)) {
    if (/^login_success/.test(e.action || "")) { const j = idx[dayKey(e.ts)]; if (j !== undefined) loginsPerDay[j]++; }
  }

  return {
    days,
    series: { messages: msgPerDay, dau: dauPerDay, kb: bytesPerDay.map((b) => Math.round(b / 1024)), logins: loginsPerDay },
    hoursToday,
    totals: {
      users: users.length, chats: store.countChats(), messages: ms.total,
      mau: ms.mau, dauToday: dauPerDay[DAYS - 1] || 0, msgToday: msgPerDay[DAYS - 1] || 0,
      totalMB: Math.round(totalBytes / 1048576 * 10) / 10,
    },
  };
}

function live() {
  const users = store.readUsers();
  const now = Date.now();
  const ms = store.messageStats([], null);
  const lastMin = ms.lastMinute;
  const load = os.loadavg()[0] || 0;
  const cpuPct = Math.min(100, (load / Math.max(1, os.cpus().length)) * 100);
  const memPct = (1 - os.freemem() / os.totalmem()) * 100;
  const dk = disk();
  return {
    ts: now,
    users: users.length,
    messages: ms.total,
    msgPerMin: lastMin,
    activeNow: ms.activeNow,
    cpuPct: Math.round(cpuPct * 10) / 10,
    memPct: Math.round(memPct * 10) / 10,
    diskPct: dk.pct,
    diskFreeGB: dk.freeGB,
    diskTotalGB: dk.totalGB,
    diskUsedGB: dk.usedGB,
    rssMB: Math.round(process.memoryUsage().rss / 1048576),
    uptime: Math.round(process.uptime()),
    load: Math.round(load * 100) / 100,
  };
}

module.exports = { aggregate, live };
