"use strict";
// A SMALL, SAFE, READ-ONLY SQL subset over the JSON collections.
//
// Supported:
//   SELECT * | COUNT(*) | col1, col2, …
//   FROM users
//   [WHERE cond [AND|OR cond]…]        ops: = != <> > < >= <= LIKE, NOT LIKE, CONTAINS
//   [ORDER BY col [ASC|DESC]]
//   [LIMIT n]
//
// Explicitly NOT supported (rejected): INSERT/UPDATE/DELETE/DROP/ALTER/…, joins,
// subqueries, semicolons, functions other than COUNT(*). There is no eval and no
// filesystem/shell access — it only reads pre-loaded arrays. Sensitive fields
// (password hashes) are stripped before anything is returned.

const store = require("./store");

const MAX_LIMIT = 5000;
const DEFAULT_LIMIT = 100;
const FORBIDDEN = /\b(insert|update|delete|drop|alter|create|truncate|replace|merge|grant|revoke|attach|pragma)\b|;/i;

// The only queryable table is a directory of accounts. `messages` and `chats`
// are gone: a SELECT over message records is a search engine for other
// people's conversations, and no amount of WHERE-clause restriction makes that
// safe. Each row is identity plus one date.
function collection(name) {
  switch (String(name).toLowerCase()) {
    case "users": {
      const logins = store.lastLoginDates();
      return store.readUsers().map((u) => ({
        id: u.id,
        username: u.username,
        name: u.name || "",
        email: u.email || "",
        phoneNumber: u.phoneNumber || "",
        lastLogin: logins[String(u.username || "").toLowerCase()] || null,
      }));
    }
    default: return null;
  }
}

function getField(row, path) {
  if (!path.includes(".")) return row == null ? undefined : row[path];
  return path.split(".").reduce((o, k) => (o == null ? undefined : o[k]), row);
}

function coerce(raw) {
  const s = raw.trim();
  if ((s[0] === "'" && s[s.length - 1] === "'") || (s[0] === '"' && s[s.length - 1] === '"')) {
    return { v: s.slice(1, -1), str: true };
  }
  if (/^-?\d+(\.\d+)?$/.test(s)) return { v: parseFloat(s), str: false };
  if (/^true$/i.test(s)) return { v: true, str: false };
  if (/^false$/i.test(s)) return { v: false, str: false };
  if (/^null$/i.test(s)) return { v: null, str: false };
  return { v: s, str: true }; // bareword → string
}

function likeToRegex(pattern) {
  let re = "";
  for (const ch of pattern) {
    if (ch === "%") re += ".*";
    else if (ch === "_") re += ".";
    else re += ch.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
  }
  return new RegExp("^" + re + "$", "i");
}

function parseCond(text) {
  const m = text.match(/^\s*([\w.]+)\s*(>=|<=|!=|<>|=|>|<|not\s+like|like|contains)\s*(.+?)\s*$/i);
  if (!m) throw new Error("Bad condition: " + text.trim());
  const field = m[1];
  const op = m[2].toLowerCase().replace(/\s+/g, " ");
  const val = coerce(m[3]);
  return (row) => {
    const a = getField(row, field);
    const b = val.v;
    switch (op) {
      case "=": return val.str ? String(a).toLowerCase() === String(b).toLowerCase() : a == b;
      case "!=":
      case "<>": return val.str ? String(a).toLowerCase() !== String(b).toLowerCase() : a != b;
      case ">": return num(a) > num(b);
      case "<": return num(a) < num(b);
      case ">=": return num(a) >= num(b);
      case "<=": return num(a) <= num(b);
      case "like": return likeToRegex(String(b)).test(String(a == null ? "" : a));
      case "not like": return !likeToRegex(String(b)).test(String(a == null ? "" : a));
      case "contains": return String(a == null ? "" : a).toLowerCase().includes(String(b).toLowerCase());
      default: return false;
    }
  };
}
function num(x) { const n = parseFloat(x); return isNaN(n) ? (x < "" ? -Infinity : String(x)) : n; }

function buildWhere(whereText) {
  if (!whereText) return () => true;
  const orGroups = whereText.split(/\bor\b/i).map((g) =>
    g.split(/\band\b/i).map((c) => parseCond(c)));
  return (row) => orGroups.some((ands) => ands.every((f) => f(row)));
}

/** Run a query string; returns { columns, rows, total, ms } or throws Error. */
function run(sql) {
  const t0 = Date.now();
  const q = String(sql || "").trim();
  if (!/^select\b/i.test(q)) throw new Error("Only SELECT queries are allowed (read-only).");
  if (FORBIDDEN.test(q)) throw new Error("Only read-only SELECT queries are allowed.");

  const m = q.match(/^select\s+(.+?)\s+from\s+([\w]+)(?:\s+where\s+(.+?))?(?:\s+order\s+by\s+([\w.]+)(?:\s+(asc|desc))?)?(?:\s+limit\s+(\d+))?\s*$/i);
  if (!m) throw new Error("Couldn't parse query. Shape: SELECT … FROM <table> [WHERE …] [ORDER BY …] [LIMIT n]");
  const [, selectPart, table, whereText, orderCol, orderDir, limitStr] = m;

  const data = collection(table);
  if (!data) throw new Error("Unknown table '" + table + "'. The only table is: users.");

  const where = buildWhere(whereText);
  let rows = data.filter(where);

  // COUNT(*)
  if (/^count\s*\(\s*\*\s*\)$/i.test(selectPart.trim())) {
    return { columns: ["count"], rows: [{ count: rows.length }], total: 1, ms: Date.now() - t0 };
  }

  if (orderCol) {
    const dir = (orderDir || "asc").toLowerCase() === "desc" ? -1 : 1;
    rows = rows.slice().sort((a, b) => {
      const x = getField(a, orderCol), y = getField(b, orderCol);
      if (x == null && y == null) return 0;
      if (x == null) return 1; if (y == null) return -1;
      const nx = parseFloat(x), ny = parseFloat(y);
      if (!isNaN(nx) && !isNaN(ny)) return (nx - ny) * dir;
      return String(x).localeCompare(String(y)) * dir;
    });
  }

  const total = rows.length;
  const limit = Math.min(limitStr ? parseInt(limitStr, 10) : DEFAULT_LIMIT, MAX_LIMIT);
  rows = rows.slice(0, limit);

  const star = selectPart.trim() === "*";
  let columns;
  if (star) {
    const set = new Set();
    for (const r of rows.slice(0, 200)) if (r && typeof r === "object") Object.keys(r).forEach((k) => set.add(k));
    columns = Array.from(set);
  } else {
    columns = selectPart.split(",").map((s) => s.trim());
    rows = rows.map((r) => { const o = {}; for (const c of columns) o[c] = getField(r, c); return o; });
  }

  return { columns, rows, total, ms: Date.now() - t0 };
}

module.exports = { run };
