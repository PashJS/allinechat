"use strict";
(function () {
  var $ = function (id) { return document.getElementById(id); };
  var CSRF = null, ROLE = null, TOTP = false;

  async function api(url, opts) {
    opts = opts || {};
    opts.credentials = "same-origin";
    opts.headers = Object.assign({ "Content-Type": "application/json" }, opts.headers || {});
    if (["POST", "PUT", "PATCH", "DELETE"].indexOf((opts.method || "GET").toUpperCase()) >= 0) opts.headers["X-CSRF-Token"] = CSRF;
    var r = await fetch(url, opts);
    if (r.status === 401) { location.href = "/login.html"; throw new Error("unauth"); }
    var j = {}; try { j = await r.json(); } catch (_) {}
    return { ok: r.ok, status: r.status, j: j };
  }
  function esc(s) { return String(s == null ? "" : s).replace(/[&<>"]/g, function (c) { return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]; }); }
  function msg(t) { $("msg").textContent = t || ""; }

  // ── Tabs ──────────────────────────────────────────────────────────────────
  var tabs = document.querySelectorAll(".tab");
  tabs.forEach(function (t) {
    t.addEventListener("click", function () {
      if (!t.dataset.tab) return; // e.g. the "Alline Advice" link — let it navigate
      tabs.forEach(function (x) { x.classList.remove("active"); });
      t.classList.add("active");
      var name = t.dataset.tab;
      $("tab-users").classList.toggle("hidden", name !== "users");
      $("tab-activity").classList.toggle("hidden", name !== "activity");
      $("tab-visitors").classList.toggle("hidden", name !== "visitors");
      $("tab-ais").classList.toggle("hidden", name !== "ais");
      $("tab-spam").classList.toggle("hidden", name !== "spam");
      if (name === "activity") activityShown();
      if (name === "visitors") visitorsShown();
      if (name === "ais") aisShown();
      if (name === "spam") spamShown();
    });
  });

  // ── Users ─────────────────────────────────────────────────────────────────
  async function loadUsers(q) {
    var u = [], page = 0, total = 0;
    for (;;) {
      var res = await api("/api/users?q=" + encodeURIComponent(q || "") + "&page=" + page);
      var batch = res.j.users || []; total = res.j.total || 0;
      u = u.concat(batch); page++;
      if (batch.length === 0 || u.length >= total || page > 200) break;
    }
    $("count").textContent = u.length + " of " + total + " user" + (total === 1 ? "" : "s");
    var canMod = ROLE === "moderator" || ROLE === "superadmin";
    $("rows").innerHTML = u.map(function (x) {
      var btn = canMod ? modButton(x) : "";
      return "<tr><td class='u'>" + esc(x.username) + "</td><td>" + esc(x.name || "—") +
        "</td><td>" + esc(x.email || "—") + "</td><td class='lastlogin'>" + esc(x.created || "") +
        "</td><td>" + modLabel(x.mod) + "</td><td class='act'>" + btn + "</td></tr>";
    }).join("");
  }
  async function withReauth(fn) {
    var res = await fn();
    if (res.status === 403 && res.j.reauth) {
      var body;
      if (TOTP) { var code = prompt("Enter your 2FA code to confirm:"); if (!code) return res; body = { code: code }; }
      else { var pw = prompt("Re-enter your password to confirm:"); if (!pw) return res; body = { password: pw }; }
      var ra = await api("/api/reauth", { method: "POST", body: JSON.stringify(body) });
      if (!ra.ok) { msg("Step-up failed."); return ra; }
      res = await fn();
    }
    return res;
  }
  function modLabel(m) {
    if (!m) return '<span class="ok">Active</span>';
    if (m.type === "mute") return '<span class="muted-l">Muted</span>';
    if (m.type === "ban") return '<span class="banned">Banned</span>';
    if (m.type === "strict") return '<span class="banned">Lifetime ban</span>';
    if (m.type === "delete") return '<span class="pending">Pending delete</span>';
    return "";
  }
  function modButton(x) {
    return x.mod
      ? "<button class='rowbtn' data-clear='" + esc(x.username) + "'>Clear</button>"
      : "<button class='rowbtn' data-ban='" + esc(x.username) + "'>Ban</button>";
  }
  function reloadCurrent() {
    loadUsers($("search").value);
    if (!$("tab-spam").classList.contains("hidden")) loadSpam();
  }
  async function clearMod(user) {
    var res = await withReauth(function () { return api("/api/users/" + encodeURIComponent(user) + "/clear", { method: "POST", body: JSON.stringify({}) }); });
    msg(res.ok ? "Cleared " + user : (res.j.error || "Failed.")); if (res.ok) reloadCurrent();
  }
  $("rows").addEventListener("click", function (e) {
    var b = e.target.closest && e.target.closest("button"); if (!b) return;
    if (b.dataset.ban) openMod(b.dataset.ban); else if (b.dataset.clear) clearMod(b.dataset.clear);
  });

  // ── Moderation action sheet (Mute / Ban / Delete) ─────────────────────────
  var modUser = null, modType = null;
  function openMod(user) {
    modUser = user; modType = null;
    $("mod-title").textContent = "Moderate @" + user;
    $("mod-appeal").checked = true;
    $("mod-choose").classList.remove("hidden");
    $("mod-form").classList.add("hidden");
    $("mod-overlay").classList.remove("hidden");
  }
  function closeMod() { $("mod-overlay").classList.add("hidden"); }
  $("mod-x").addEventListener("click", closeMod);
  $("mod-overlay").addEventListener("click", function (e) { if (e.target === $("mod-overlay")) closeMod(); });
  $("mod-back").addEventListener("click", function () { $("mod-form").classList.add("hidden"); $("mod-choose").classList.remove("hidden"); });
  document.querySelectorAll(".mod-opt").forEach(function (o) { o.addEventListener("click", function () { selectType(o.dataset.type); }); });
  function updateModNote() {
    var appeal = $("mod-appeal").checked;
    if (modType === "delete") {
      $("mod-note").classList.remove("hidden");
      $("mod-note").textContent = appeal
        ? "The account will be permanently deleted after 30 days unless the user appeals."
        : "The account will be deleted immediately — no appeal window.";
    } else if (modType === "strict") {
      $("mod-note").classList.remove("hidden");
      $("mod-note").textContent = "Lifetime ban. Their email, phone and device fingerprints are blocklisted so any new account they create is auto-banned. " + (appeal ? "Appeals allowed." : "No appeals.");
    } else {
      $("mod-note").classList.add("hidden");
    }
  }
  function selectType(type) {
    modType = type;
    $("mod-choose").classList.add("hidden"); $("mod-form").classList.remove("hidden");
    $("mod-reason").value = ""; $("mod-proof").value = "";
    var noDuration = (type === "delete" || type === "strict");
    $("mod-dur-row").classList.toggle("hidden", noDuration);
    updateModNote();
    var sub = $("mod-submit");
    sub.textContent = type === "delete" ? "Schedule deletion" : type === "strict" ? "Extremely strict ban" : type === "mute" ? "Mute user" : "Ban user";
    sub.classList.toggle("danger", type !== "mute");
    setTimeout(function () { $("mod-reason").focus(); }, 30);
  }
  $("mod-appeal").addEventListener("change", updateModNote);
  $("mod-form").addEventListener("submit", async function (e) {
    e.preventDefault();
    var reason = $("mod-reason").value.trim(); if (!reason) { $("mod-reason").focus(); return; }
    var user = modUser, type = modType;
    var body = { type: type, reason: reason, proof: $("mod-proof").value.trim(), appealable: $("mod-appeal").checked };
    if (type !== "delete" && type !== "strict") body.duration = parseInt($("mod-duration").value, 10);
    var res = await withReauth(function () { return api("/api/users/" + encodeURIComponent(user) + "/moderate", { method: "POST", body: JSON.stringify(body) }); });
    if (res.ok) { closeMod(); msg(type.charAt(0).toUpperCase() + type.slice(1) + " applied to " + user); reloadCurrent(); }
    else { msg(res.j.error || "Failed."); }
  });
  var st;
  $("search").addEventListener("input", function () { clearTimeout(st); st = setTimeout(function () { loadUsers($("search").value); }, 250); });

  // ── SQL terminal (draggable / minimizable) ─────────────────────────────────
  var termEl = $("term"), head = $("term-head"), out = $("term-out"), input = $("term-in");
  var hist = [], hi = -1, greeted = false;
  function openTerm() {
    termEl.classList.remove("hidden");
    if (!greeted) { appendText("Tables: users, messages, chats. Read-only SELECT only.", "sys"); appendText("Try: SELECT username, email FROM users LIMIT 10", "sys"); greeted = true; }
    input.focus();
  }
  $("term-open").addEventListener("click", openTerm);
  $("term-close").addEventListener("click", function () { termEl.classList.add("hidden"); });
  $("term-min").addEventListener("click", function () { termEl.classList.toggle("min"); });
  function appendText(t, cls) { var d = document.createElement("div"); d.className = "line " + (cls || ""); d.textContent = t; out.appendChild(d); out.scrollTop = out.scrollHeight; }
  function appendNode(n) { out.appendChild(n); out.scrollTop = out.scrollHeight; }
  function renderResult(r) {
    if (!r.rows || !r.rows.length) { appendText("0 rows · " + r.ms + "ms", "meta"); return; }
    var t = document.createElement("table"); t.className = "res";
    var th = "<tr>" + r.columns.map(function (c) { return "<th>" + esc(c) + "</th>"; }).join("") + "</tr>";
    var body = r.rows.map(function (row) {
      return "<tr>" + r.columns.map(function (c) {
        var v = row[c]; if (v && typeof v === "object") v = JSON.stringify(v);
        var s = String(v == null ? "" : v); if (s.length > 120) s = s.slice(0, 117) + "…";
        return "<td>" + esc(s) + "</td>";
      }).join("") + "</tr>";
    }).join("");
    t.innerHTML = "<thead>" + th + "</thead><tbody>" + body + "</tbody>";
    appendNode(t);
    appendText(r.rows.length + " of " + r.total + " rows · " + r.ms + "ms", "meta");
  }
  async function runSql(sql) {
    appendText("sql> " + sql, "cmd");
    var res = await api("/api/query", { method: "POST", body: JSON.stringify({ sql: sql }) });
    if (!res.ok) { appendText(res.j.error || "Query failed", "err"); return; }
    renderResult(res.j);
  }
  input.addEventListener("keydown", function (e) {
    if (e.key === "Enter") { var sql = input.value.trim(); if (!sql) return; hist.push(sql); hi = hist.length; input.value = ""; runSql(sql); }
    else if (e.key === "ArrowUp") { if (hi > 0) { hi--; input.value = hist[hi]; e.preventDefault(); } }
    else if (e.key === "ArrowDown") { if (hi < hist.length - 1) { hi++; input.value = hist[hi]; } else { hi = hist.length; input.value = ""; } }
  });
  var drag = null;
  head.addEventListener("pointerdown", function (e) {
    if (e.target.closest("button")) return;
    drag = { dx: e.clientX - termEl.offsetLeft, dy: e.clientY - termEl.offsetTop };
    head.setPointerCapture(e.pointerId);
  });
  head.addEventListener("pointermove", function (e) {
    if (!drag) return;
    var x = Math.max(0, Math.min(window.innerWidth - 120, e.clientX - drag.dx));
    var y = Math.max(0, Math.min(window.innerHeight - 40, e.clientY - drag.dy));
    termEl.style.left = x + "px"; termEl.style.top = y + "px"; termEl.style.right = "auto"; termEl.style.bottom = "auto";
  });
  head.addEventListener("pointerup", function () { drag = null; });

  // ── Activity dashboard (ECharts + live WS) ─────────────────────────────────
  var charts = {}, chartsInit = false, ws = null, statsTimer = null;
  var AX = "#8b90a6", GRID = "rgba(255,255,255,0.05)", ACC = "#6c8bff", ACC2 = "#3ddc97", ACC3 = "#ffb454";

  function baseGrid() { return { left: 40, right: 16, top: 16, bottom: 26 }; }
  function catX(days) { return { type: "category", data: days.map(function (d) { return d.slice(5); }), axisLine: { lineStyle: { color: GRID } }, axisLabel: { color: AX, interval: 4, fontSize: 10 } }; }
  function valY() { return { type: "value", axisLine: { show: false }, splitLine: { lineStyle: { color: GRID } }, axisLabel: { color: AX, fontSize: 10 } }; }
  function tip() { return { trigger: "axis", backgroundColor: "#11141f", borderColor: "#1d2130", textStyle: { color: "#e9eaf2" } }; }

  function lineArea(days, data, color) {
    return { grid: baseGrid(), tooltip: tip(), xAxis: catX(days), yAxis: valY(),
      series: [{ type: "line", data: data, smooth: true, symbol: "none", lineStyle: { color: color, width: 2 },
        areaStyle: { color: new echarts.graphic.LinearGradient(0, 0, 0, 1, [{ offset: 0, color: color + "55" }, { offset: 1, color: color + "05" }]) } }] };
  }
  function bars(cats, data, color) {
    return { grid: baseGrid(), tooltip: tip(),
      xAxis: { type: "category", data: cats, axisLine: { lineStyle: { color: GRID } }, axisLabel: { color: AX, fontSize: 10 } },
      yAxis: valY(), series: [{ type: "bar", data: data, itemStyle: { color: color, borderRadius: [3, 3, 0, 0] } }] };
  }
  function gauges(cpu, mem, dsk) {
    function g(name, val, color, center) {
      return { type: "gauge", center: center, radius: "58%", startAngle: 210, endAngle: -30, min: 0, max: 100,
        progress: { show: true, width: 7, itemStyle: { color: color } }, axisLine: { lineStyle: { width: 7, color: [[1, "#1d2130"]] } },
        axisTick: { show: false }, splitLine: { show: false }, axisLabel: { show: false }, pointer: { show: false },
        anchor: { show: false }, title: { offsetCenter: [0, "42%"], color: AX, fontSize: 10 },
        detail: { valueAnimation: true, offsetCenter: [0, "2%"], formatter: "{value}%", color: "#e9eaf2", fontSize: 15 },
        data: [{ value: val, name: name }] };
    }
    return { series: [
      g("CPU", cpu, ACC, ["18%", "55%"]),
      g("MEM", mem, ACC2, ["50%", "55%"]),
      g("DISK", dsk, ACC3, ["82%", "55%"]),
    ] };
  }

  function initCharts() {
    ["c-messages", "c-dau", "c-logins", "c-bw", "c-hours", "c-server"].forEach(function (id) {
      charts[id] = echarts.init($(id), null, { renderer: "canvas" });
    });
    window.addEventListener("resize", resizeCharts);
  }
  function resizeCharts() { Object.keys(charts).forEach(function (k) { charts[k].resize(); }); }

  function initCards() {
    var defs = [["users", "Users"], ["mau", "MAU (30d)"], ["dau", "DAU today"], ["active", "Active now"],
      ["rate", "Msg / min"], ["messages", "Messages"], ["msgtoday", "Msgs today"], ["data", "Data (MB)"],
      ["cpu", "CPU"], ["mem", "Memory"], ["diskfree", "Disk free"], ["disk", "Disk used"], ["uptime", "Uptime"]];
    $("cards").innerHTML = defs.map(function (d) {
      return '<div class="scard"><div class="sv" id="card-' + d[0] + '">—</div><div class="sl">' + d[1] + '</div></div>';
    }).join("");
  }
  function setCard(id, v) { var el = $("card-" + id); if (el) el.textContent = v; }
  function fmtUptime(s) { var h = Math.floor(s / 3600), m = Math.floor((s % 3600) / 60); return h + "h " + m + "m"; }

  async function loadStats() {
    var res = await api("/api/stats"); if (!res.ok) return;
    var s = res.j, t = s.totals;
    setCard("users", t.users); setCard("mau", t.mau); setCard("dau", t.dauToday);
    setCard("messages", t.messages); setCard("msgtoday", t.msgToday); setCard("data", t.totalMB);
    charts["c-messages"].setOption(lineArea(s.days, s.series.messages, ACC));
    charts["c-dau"].setOption(bars(s.days.map(function (d) { return d.slice(5); }), s.series.dau, ACC2));
    charts["c-logins"].setOption(lineArea(s.days, s.series.logins, ACC3));
    charts["c-bw"].setOption(lineArea(s.days, s.series.kb, "#c86dff"));
    charts["c-hours"].setOption(bars(s.hoursToday.map(function (_, i) { return i + "h"; }), s.hoursToday, ACC));
  }

  function applyLive(d) {
    setCard("users", d.users); setCard("messages", d.messages);
    setCard("active", d.activeNow); setCard("rate", d.msgPerMin);
    setCard("cpu", d.cpuPct + "%"); setCard("mem", d.memPct + "%"); setCard("uptime", fmtUptime(d.uptime));
    setCard("diskfree", (d.diskFreeGB != null ? d.diskFreeGB + " GB" : "—"));
    setCard("disk", (d.diskPct != null ? d.diskPct + "%" : "—"));
    if (charts["c-server"]) charts["c-server"].setOption(gauges(Math.round(d.cpuPct), Math.round(d.memPct), Math.round(d.diskPct || 0)));
  }
  function connectLive() {
    if (ws) return;
    var proto = location.protocol === "https:" ? "wss" : "ws";
    ws = new WebSocket(proto + "://" + location.host + "/api/live");
    ws.onmessage = function (ev) { try { var m = JSON.parse(ev.data); if (m.type === "live") applyLive(m.data); } catch (_) {} };
    ws.onclose = function () { ws = null; setTimeout(connectLive, 4000); };
    ws.onerror = function () { try { ws.close(); } catch (_) {} };
  }
  function activityShown() {
    if (!chartsInit) { initCards(); initCharts(); chartsInit = true; connectLive(); }
    resizeCharts();
    loadStats();
    if (!statsTimer) statsTimer = setInterval(function () { if (!$("tab-activity").classList.contains("hidden")) loadStats(); }, 30000);
  }

  // ── Visitors ──────────────────────────────────────────────────────────────
  // Rows are either a username (they were signed in when the page loaded) or
  // nothing at all. There is no middle ground and no "anonymous #4": the server
  // keeps no identifier for a signed-out visitor, so every such row is the same
  // row, and the table says so in the same words each time.
  var visTimer = null;

  function agoText(ms) {
    var s = Math.max(0, Math.round((Date.now() - ms) / 1000));
    if (s < 60) return s + "s ago";
    if (s < 3600) return Math.floor(s / 60) + "m ago";
    if (s < 86400) return Math.floor(s / 3600) + "h ago";
    return Math.floor(s / 86400) + "d ago";
  }
  var PAGE_LABEL = {
    app: "Web app", login: "Sign in", welcome: "Welcome",
    security: "Security", pricing: "Pricing", terms: "Terms",
    privacy: "Privacy", refund: "Refunds"
  };

  // Country name + flag from Cloudflare's two letters. "T1" is Tor.
  var REGION = null;
  try { REGION = new Intl.DisplayNames(["en"], { type: "region" }); } catch (_) {}
  function countryText(cc) {
    if (!cc) return "Unknown country";
    if (cc === "T1") return "Tor network";
    var flag = /^[A-Z]{2}$/.test(cc)
      ? String.fromCodePoint(0x1F1E6 + cc.charCodeAt(0) - 65, 0x1F1E6 + cc.charCodeAt(1) - 65) + " "
      : "";
    var name = cc;
    try { name = (REGION && REGION.of(cc)) || cc; } catch (_) {}
    return flag + name;
  }
  function stayText(ms) {
    var s = Math.round(ms / 1000);
    if (s < 5) return "";
    if (s < 60) return s + "s";
    if (s < 3600) return Math.round(s / 60) + " min";
    return (s / 3600).toFixed(1) + " h";
  }
  var KIND_COLOR = {
    Person: "#23c965", Maybe: "#7bd88f", Bot: "#8a94a3",
    Scanner: "#ff9f0a", Attack: "#ff453a", Unknown: "#6b7280"
  };
  function small(text, css) {
    var d = document.createElement("div");
    d.textContent = text;
    d.style.cssText = "font-size:11.5px;margin-top:2px;" + (css || "opacity:.62");
    return d;
  }

  async function loadVisitors() {
    var res = await api("/api/visits");
    if (!res.ok) return;
    var t = res.j.today || {}, visits = res.j.visits || [];

    var cards = $("vis-cards");
    cards.innerHTML = "";
    var top = (t.countries || []).slice(0, 3).map(function (c) { return countryText(c[0]).split(" ")[0] + " " + c[1]; }).join("  ");
    [["People today", t.people || 0],
     ["Confirmed real", t.confirmed || 0],
     ["Signed in", t.signedIn || 0],
     ["Bots", t.bots || 0],
     ["Scanning", t.scanners || 0],
     ["Attacking", t.attacks || 0],
     ["People this week", res.j.peopleThisWeek || 0],
     ["Top countries today", top || "—"]].forEach(function (c) {
      var d = document.createElement("div");
      d.className = "card";
      var v = document.createElement("div"); v.className = "card-v"; v.textContent = c[1];
      var k = document.createElement("div"); k.className = "card-k"; k.textContent = c[0];
      d.appendChild(v); d.appendChild(k);
      cards.appendChild(d);
    });

    var tb = $("vis-rows");
    tb.innerHTML = "";
    visits.forEach(function (v) {
      var tr = document.createElement("tr");

      var when = document.createElement("td");
      when.textContent = agoText(v.at);
      when.title = new Date(v.at).toLocaleString();
      when.style.whiteSpace = "nowrap";

      // Who: where and on what, then the verdict in its colour.
      var who = document.createElement("td");
      var d = v.device || {};
      var line = document.createElement("div");
      line.textContent = (v.user ? "@" + v.user + " · " : "") +
        (v.old ? "Country not recorded (older visit)" : countryText(v.country)) +
        " · " + (d.label || "Unknown device");
      line.title = (d.note ? d.note + String.fromCharCode(10, 10) : "") + (v.ua || "No user agent sent.");
      who.appendChild(line);
      who.appendChild(small(v.label, "font-weight:600;color:" + (KIND_COLOR[v.kind] || "#8a94a3")));

      // Visited: the path walked, how long, and where they came from.
      var path = document.createElement("td");
      path.textContent = (v.pages || []).map(function (p) { return PAGE_LABEL[p] || p; }).join(" → ");
      var extra = [];
      var stay = stayText((v.last || v.at) - v.at);
      if (stay) extra.push("stayed " + stay);
      if (v.ref) extra.push("came from " + v.ref);
      if (v.lang) extra.push("language: " + v.lang);
      if (extra.length) path.appendChild(small(extra.join(" · ")));

      // Evidence: what it did, ticked for or against a real person.
      var ev = document.createElement("td");
      (v.evidence || []).forEach(function (e) {
        var mark = e.ok === true ? "✓ " : e.ok === false ? "✗ " : "• ";
        var color = e.ok === true ? "color:#23c965" : e.ok === false ? "color:#ff6b61" : "opacity:.55";
        var row = small(mark + e.text, "margin-top:1px;" + color);
        ev.appendChild(row);
      });

      tr.appendChild(when); tr.appendChild(who); tr.appendChild(path); tr.appendChild(ev);
      tb.appendChild(tr);
    });

    $("vis-note").textContent = visits.length
      ? "Each row is one visitor's visit that day. Country comes from Cloudflare; the address itself is never stored. " +
        "Visits are tied together with a key that changes every day and can't be recomputed afterwards, so nobody " +
        "can be followed from one day to the next. No cookies, nothing stored in the browser, deleted after 7 days. " +
        "iPhones, Macs and Windows PCs also report their screen size, the only way to narrow down the model: Apple reuses " +
        "iPhone sizes, so most show a few models; MacBooks and Surfaces have sizes of their own; other PCs show the resolution. " +
        "Android browsers send the model itself. " +
        "\"Real person\" means it loaded the page's own files or opened the app, with real browser headers. " +
        "\"Headless\" and \"Disguised bot\" are programs driving a real browser: they run the page's scripts, but their agent " +
        "string disagrees with what the browser itself reports, or names a browser more than a year out of date. " +
        "A determined bot can still fake all of that, and nothing here can prove a human. Hover a device for its agent string."
      : "Nobody has opened the site yet.";
  }

  async function loadBlocked() {
    var res = await api("/api/blocked");
    if (!res.ok) return;
    var rows = res.j.rows || [];
    var tb = $("blk-rows");
    tb.innerHTML = "";
    rows.forEach(function (b) {
      var tr = document.createElement("tr");
      var codeTd = document.createElement("td");
      codeTd.textContent = b.code || "—";
      codeTd.style.cssText = "font-family:ui-monospace,Menlo,Consolas,monospace;white-space:nowrap";
      if (b.code) {
        codeTd.style.cursor = "pointer";
        codeTd.title = "Open the full record";
        codeTd.addEventListener("click", function () { openBan(b.code); });
      }
      tr.appendChild(codeTd);
      // Rule in words, the plain-English reason on hover — never as HTML: the
      // reason quotes paths and agent strings the attacker chose.
      [b.ip,
       (RULE_LABEL[b.rule] || b.reason),
       b.user ? "@" + b.user : "—",
       b.strikes, b.hits,
       (b.minutesLeft >= 60 ? Math.round(b.minutesLeft / 60) + "h" : b.minutesLeft + "m")
      ].forEach(function (v, i) {
        var td = document.createElement("td"); td.textContent = v;
        if (i === 1) td.title = b.explain || b.reason;
        tr.appendChild(td);
      });
      var act = document.createElement("td");
      var btn = document.createElement("button");
      btn.className = "rowbtn";
      btn.textContent = "Unblock";
      btn.addEventListener("click", async function () {
        btn.disabled = true; btn.textContent = "Releasing…";
        var r = await api("/api/blocked/release", {
          method: "POST", body: JSON.stringify({ ip: b.ip })
        });
        // The chat server drains the queue on a ~5s tick, so re-read after that
        // rather than showing a row that is already gone.
        if (r.ok) setTimeout(loadBlocked, 6000);
        else { btn.disabled = false; btn.textContent = "Unblock"; }
      });
      act.appendChild(btn); tr.appendChild(act);
      tb.appendChild(tr);
    });
    $("blk-note").textContent = rows.length
      ? rows.length + " address" + (rows.length === 1 ? "" : "es") +
        " refused on every request, page, API and socket alike. Hover a reason for the " +
        "full explanation, or click a code for everything that led to the ban."
      : "Nothing is blocked right now.";
  }

  function visitorsShown() {
    loadVisitors();
    loadBlocked();
    if (!visTimer) {
      visTimer = setInterval(function () {
        if ($("tab-visitors").classList.contains("hidden")) return;
        loadVisitors(); loadBlocked();
      }, 20000);
    }
  }
  $("vis-refresh").addEventListener("click", function () { loadVisitors(); loadBlocked(); });

  // ── AIS ───────────────────────────────────────────────────────────────────
  var aisTimer = null;
  var SEV_COLOR = { critical: "#ff453a", high: "#ff9500", info: "#8a94a3" };

  // ── Immune response ───────────────────────────────────────────────────────
  // What the edge guard killed and why. Every string below that came from a
  // ban — paths, agents, the explanation that quotes them — is attacker-chosen,
  // so it goes in with textContent and never as markup.
  var RULE_LABEL = {
    "tripwire": "Probed for secrets",
    "scanner-agent": "Scanner",
    "harvester-agent": "Harvester bot",
    "impersonation": "Fake search engine",
    "forged-browser": "Forged browser",
    "library-client": "Script / automation",
    "never-renders": "Never rendered a page",
    "sweep": "Walking the server",
    "flood": "Flood",
    "username-walk": "Harvesting usernames",
    "login-bruteforce": "Password guessing",
    "manual": "Manual block",
    "legacy": "Older ban"
  };

  function el(tag, text, css) {
    var n = document.createElement(tag);
    if (text != null) n.textContent = text;
    if (css) n.style.cssText = css;
    return n;
  }

  function renderBan(b) {
    var box = $("imm-result");
    box.innerHTML = "";
    var NL = String.fromCharCode(10);
    var head = el("div", null, "display:flex;gap:10px;align-items:baseline;flex-wrap:wrap;margin-bottom:6px");
    head.appendChild(el("span", b.code, "font:700 17px ui-monospace,Menlo,Consolas,monospace;letter-spacing:.05em"));
    head.appendChild(el("span", b.active ? "ACTIVE" : "expired",
      "font-size:11.5px;font-weight:700;padding:2px 8px;border-radius:99px;" +
      (b.active ? "background:#ff453a22;color:#ff453a" : "background:#8a94a322;color:#8a94a3")));
    head.appendChild(el("span", RULE_LABEL[b.rule] || b.rule, "font-weight:600"));
    box.appendChild(head);

    box.appendChild(el("div", b.explain, "margin:4px 0 10px;line-height:1.5"));

    var facts = [
      ["Signed in as", b.user ? "@" + b.user : "nobody (not signed in)"],
      ["Address", b.ip + (b.country ? "  \u00b7  " + b.country : "")],
      ["Blocked", b.at ? new Date(b.at).toLocaleString() : "—"],
      ["Until", new Date(b.until).toLocaleString()],
      ["Strike", String(b.strikes) + (b.strikes > 1 ? " (repeat offender: longer ban)" : "")],
      ["Refused since", String(b.hits) + " request" + (b.hits === 1 ? "" : "s")]
    ];
    if (b.trigger) facts.splice(1, 0, ["Tripped by", b.trigger.method + " " + b.trigger.path]);
    facts.forEach(function (f) {
      var row = el("div", null, "display:flex;gap:10px;font-size:13px;margin:2px 0");
      row.appendChild(el("span", f[0], "opacity:.6;min-width:110px"));
      row.appendChild(el("span", f[1], "word-break:break-all"));
      box.appendChild(row);
    });

    if (b.trail && b.trail.length) {
      box.appendChild(el("div", "What it did, in order:", "font-weight:600;margin:12px 0 4px;font-size:13px"));
      var list = el("div", null, "font:12px ui-monospace,Menlo,Consolas,monospace;line-height:1.6");
      b.trail.forEach(function (t) {
        var line = el("div", null, "white-space:nowrap;overflow:hidden;text-overflow:ellipsis");
        line.textContent = new Date(t.at).toLocaleTimeString() + "  " + t.method + " " + t.path +
          (t.status ? "  \u2192 " + t.status : "");
        line.title = t.ua || "no user agent";
        list.appendChild(line);
      });
      box.appendChild(list);
      box.appendChild(el("div", "Hover a line for the user agent it sent.", "font-size:11.5px;opacity:.55;margin-top:4px"));
    }
    box.classList.remove("hidden");
    box.scrollIntoView({ block: "nearest", behavior: "smooth" });
  }

  async function openBan(code) {
    var msg = $("imm-find-msg");
    msg.textContent = "";
    code = String(code || "").trim().toUpperCase();
    if (!/^AIS-[0-9A-Z]{6}$/.test(code)) { msg.textContent = "A code looks like AIS-7K3Q9M."; return; }
    $("imm-code").value = code;
    var r = await api("/api/ais/bans/" + encodeURIComponent(code));
    if (!r.ok) { $("imm-result").classList.add("hidden"); msg.textContent = (r.j && r.j.error) || "Not found."; return; }
    renderBan(r.j.ban);
  }

  $("imm-find").addEventListener("click", function () { openBan($("imm-code").value); });
  $("imm-code").addEventListener("keydown", function (e) { if (e.key === "Enter") openBan($("imm-code").value); });

  function renderImmune(im) {
    if (!im) return;
    var cards = $("imm-cards");
    cards.innerHTML = "";
    [["Blocked right now", im.activeBans],
     ["Kills, 24h", im.kills24h],
     ["Kills, 7 days", im.kills7d],
     ["Code withheld", (im.withheld || []).length]].forEach(function (c) {
      var d = el("div"); d.className = "card";
      d.appendChild(el("div", String(c[1]))).className = "card-v";
      d.appendChild(el("div", c[0])).className = "card-k";
      cards.appendChild(d);
    });

    var parts = Object.keys(im.byRule7d || {}).sort(function (a, b) { return im.byRule7d[b] - im.byRule7d[a]; })
      .map(function (k) { return (RULE_LABEL[k] || k) + " " + im.byRule7d[k]; });
    var w = (im.withheld || []);
    $("imm-withheld").textContent =
      (parts.length ? "Last 7 days by rule: " + parts.join("  \u00b7  ") + ". " : "No kills in the last 7 days. ") +
      (w.length ? "WITHHELD from browsers because they no longer match the deploy: " + w.join(", ") + "." :
        "All served web code matches what was deployed.");
    $("imm-withheld").style.color = w.length ? "#ff453a" : "";

    var tb = $("imm-rows");
    tb.innerHTML = "";
    (im.recent || []).forEach(function (b) {
      var tr = document.createElement("tr");
      tr.style.cursor = "pointer";
      tr.addEventListener("click", function () { renderBan(b); });
      var when = el("td", agoText(b.at || 0)); when.title = new Date(b.at || 0).toLocaleString();
      var code = el("td", b.code || "—", "font-family:ui-monospace,Menlo,Consolas,monospace;white-space:nowrap" +
        (b.active ? ";color:#ff453a;font-weight:700" : ""));
      var rule = el("td", RULE_LABEL[b.rule] || b.rule);
      var who = el("td", b.user ? "@" + b.user : "—");
      var why = el("td", b.reason);
      why.title = b.explain;
      [when, code, rule, who, why].forEach(function (c) { tr.appendChild(c); });
      tb.appendChild(tr);
    });
  }

  async function loadAis() {
    var res = await api("/api/ais");
    if (!res.ok) return;
    var st = res.j.status, rows = res.j.events || [];
    renderImmune(res.j.immune);

    var cards = $("ais-cards");
    cards.innerHTML = "";
    [["Critical events", st.critical],
     ["Last 24h", st.last24h],
     ["Files baselined", st.baselineFiles],
     ["Quarantined", st.quarantined]].forEach(function (c) {
      var d = document.createElement("div");
      d.className = "card";
      d.innerHTML = '<div class="card-v">' + c[1] + '</div><div class="card-k">' + c[0] + '</div>';
      cards.appendChild(d);
    });

    var badge = $("ais-badge");
    if (badge) {
      badge.textContent = st.critical;
      badge.classList.toggle("hidden", !st.critical);
    }

    var tb = $("ais-rows");
    tb.innerHTML = "";
    rows.forEach(function (e) {
      var tr = document.createElement("tr");
      var when = document.createElement("td");
      when.textContent = agoText(e.at);
      when.title = new Date(e.at).toLocaleString();
      var sev = document.createElement("td");
      sev.textContent = e.severity;
      sev.style.color = SEV_COLOR[e.severity] || "";
      sev.style.fontWeight = "600";
      var what = document.createElement("td");
      what.textContent = e.detail;
      // The stack trace is the part that names the implant, so keep it reachable.
      if (e.trace) what.title = "Stack at the moment of the attempt:" +
        String.fromCharCode(10) + String.fromCharCode(10) + e.trace.split(" | ").join(String.fromCharCode(10));
      if (e.quarantined) {
        var q = document.createElement("div");
        q.textContent = "quarantined";
        q.style.cssText = "font-size:11.5px;color:#23c965;margin-top:2px";
        q.title = e.quarantined;
        what.appendChild(q);
      }
      var where = document.createElement("td");
      where.textContent = e.file || "—";
      tr.appendChild(when); tr.appendChild(sev); tr.appendChild(what); tr.appendChild(where);
      tb.appendChild(tr);
    });

    $("ais-note").textContent = st.baselineAt
      ? "Baseline of " + st.baselineFiles + " files taken " + agoText(st.baselineAt) +
        ". Process execution is blocked outright — this service never spawns one, " +
        "so any attempt is an intrusion. Web code that drifts from the deploy is withheld " +
        "from browsers on the spot; other file changes are reported within five minutes."
      : "No baseline yet.";
  }

  function aisShown() {
    loadAis();
    if (!aisTimer) {
      aisTimer = setInterval(function () {
        if (!$("tab-ais").classList.contains("hidden")) loadAis();
      }, 15000);
    }
  }
  $("ais-refresh").addEventListener("click", loadAis);

  // ── Spam detection ────────────────────────────────────────────────────────
  var spamTimer = null;
  async function loadSpam() {
    var res = await api("/api/spam"); if (!res.ok) return;
    var f = res.j.flagged || [];
    var badge = $("spam-badge");
    if (f.length) { badge.textContent = f.length; badge.classList.remove("hidden"); } else badge.classList.add("hidden");
    if ($("spam-note")) $("spam-note").textContent = f.length ? (f.length + " user" + (f.length === 1 ? "" : "s") + " flagged") : "No abuse detected right now.";
    if (!$("spam-list")) return;
    var canMod = ROLE === "moderator" || ROLE === "superadmin";
    $("spam-list").innerHTML = f.map(function (x) {
      var chips = x.reasons.map(function (r) { return "<span class='chip'>" + esc(r) + "</span>"; }).join("");
      var mm = x.metrics;
      var meta = "burst " + mm.burst + " · today " + mm.today + " · last hour " + mm.hour + " · logins " + mm.logins + " (24h " + mm.logins24h + ")";
      var btn = canMod ? "<button class='rowbtn' data-ban='" + esc(x.username) + "'>Take action</button>" : "";
      return "<div class='spam-card'><div class='spam-top'><span class='spam-badge-lg'>SPAM DETECTED</span>" +
        "<span class='spam-user'>" + esc(x.username) + "</span><span class='spam-score'>score " + x.score + "</span>" +
        "<span class='spam-spacer'></span>" + btn + "</div>" +
        "<div class='chips'>" + chips + "</div><div class='spam-meta'>" + esc(meta) + "</div></div>";
    }).join("");
  }
  function spamShown() {
    loadSpam();
    if (!spamTimer) spamTimer = setInterval(function () { if (!$("tab-spam").classList.contains("hidden")) loadSpam(); }, 20000);
  }
  $("spam-refresh").addEventListener("click", loadSpam);
  $("spam-list").addEventListener("click", function (e) {
    var b = e.target.closest && e.target.closest("button[data-ban]"); if (!b) return;
    openMod(b.dataset.ban);
  });

  // ── Alline Advice unread badge (support inbox) ──────────────────────────────
  async function pollAdviceBadge() {
    var el = $("advice-badge"); if (!el) return;
    try {
      var res = await api("/api/support/count");
      var n = (res.j && res.j.unread) || 0;
      if (n) { el.textContent = n; el.classList.remove("hidden"); } else el.classList.add("hidden");
    } catch (_) {}
  }

  // ── boot ────────────────────────────────────────────────────────────────
  $("logout").addEventListener("click", async function () { try { await api("/api/logout", { method: "POST" }); } catch (_) {} location.href = "/login.html"; });
  (async function init() {
    var me; try { me = await api("/api/me"); } catch (_) { return; }
    CSRF = me.j.csrf; ROLE = me.j.role; TOTP = !!me.j.totp;
    $("who-name").textContent = me.j.username; $("who-role").textContent = me.j.role;
    if (ROLE !== "superadmin") { var tb = $("term-open"); if (tb) tb.style.display = "none"; }
    loadUsers("");
    loadSpam(); // populate the Spam tab badge up front
    pollAdviceBadge();
    setInterval(pollAdviceBadge, 20000);
  })();
})();
