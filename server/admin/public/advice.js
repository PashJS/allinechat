"use strict";
// Alline Advice — support inbox front-end. Shares the Alline 360 session cookie.
(function () {
  var $ = function (id) { return document.getElementById(id); };
  var CSRF = null, ROLE = null, TOTP = false;
  var curType = "", curStatus = "", curQuery = "";
  var selectedId = null, threads = [], currentThread = null, currentBan = null;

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
  var canMod = function () { return ROLE === "moderator" || ROLE === "superadmin"; };

  function ago(iso) {
    if (!iso) return "";
    var d = new Date(iso), s = (Date.now() - d.getTime()) / 1000;
    if (s < 60) return "now";
    if (s < 3600) return Math.floor(s / 60) + "m";
    if (s < 86400) return Math.floor(s / 3600) + "h";
    if (s < 604800) return Math.floor(s / 86400) + "d";
    return d.toLocaleDateString();
  }
  function when(iso) { try { return new Date(iso).toLocaleString(); } catch (_) { return iso || ""; } }

  // ── step-up re-auth (shared with the moderation actions) ────────────────────
  async function withReauth(fn) {
    var res = await fn();
    if (res.status === 403 && res.j.reauth) {
      var body;
      if (TOTP) { var code = prompt("Enter your 2FA code to confirm:"); if (!code) return res; body = { code: code }; }
      else { var pw = prompt("Re-enter your password to confirm:"); if (!pw) return res; body = { password: pw }; }
      var ra = await api("/api/reauth", { method: "POST", body: JSON.stringify(body) });
      if (!ra.ok) return ra;
      res = await fn();
    }
    return res;
  }

  // ── Filters ─────────────────────────────────────────────────────────────────
  $("type-chips").addEventListener("click", function (e) {
    var b = e.target.closest("button"); if (!b) return;
    $("type-chips").querySelectorAll("button").forEach(function (x) { x.classList.remove("active"); });
    b.classList.add("active"); curType = b.dataset.type;
    // Leaving the folder must also leave its pane — otherwise a reviewed app
    // stays on screen next to a list of support threads.
    selectedId = null;
    $("pane-miniapp").classList.add("hidden");
    $("pane-thread").classList.add("hidden");
    $("pane-empty").classList.remove("hidden");
    loadThreads();
  });
  $("status-chips").addEventListener("click", function (e) {
    var b = e.target.closest("button"); if (!b) return;
    $("status-chips").querySelectorAll("button").forEach(function (x) { x.classList.remove("active"); });
    b.classList.add("active"); curStatus = b.dataset.status; loadThreads();
  });
  var st;
  $("adv-search").addEventListener("input", function () { clearTimeout(st); st = setTimeout(function () { curQuery = $("adv-search").value.trim(); loadThreads(); }, 250); });

  // ── Inbox list ──────────────────────────────────────────────────────────────
  async function loadThreads() {
    // The Mini Apps folder is a different queue with a different shape — it
    // lists submissions, not conversations — so it has its own loader.
    if (curType === "miniapp") return loadSubmissions();
    if (curType === "bot") return loadBots();
    var qs = "?type=" + encodeURIComponent(curType) + "&status=" + encodeURIComponent(curStatus) + "&q=" + encodeURIComponent(curQuery);
    var res = await api("/api/support/threads" + qs);
    if (!res.ok) return;
    threads = res.j.threads || [];
    renderList();
    updateTitle(res.j.counts);
  }
  function updateTitle(counts) {
    var n = (counts && counts.unread) || 0;
    document.title = n ? "(" + n + ") Alline Advice" : "Alline Advice";
  }
  function typePill(t) { return '<span class="pill pill-' + t + '">' + esc(t) + "</span>"; }
  function statusPill(s) { return '<span class="pill pill-' + s + '">' + esc(s) + "</span>"; }
  function renderList() {
    var list = $("thread-list");
    if (!threads.length) { list.innerHTML = '<div class="tl-empty">Nothing here yet.</div>'; return; }
    list.innerHTML = threads.map(function (t) {
      var cls = "tl-item" + (t.unread ? " unread" : "") + (t.id === selectedId ? " sel" : "");
      var who = t.lastFrom === "staff" ? "You replied" : "@" + esc(t.user || "someone");
      return '<div class="' + cls + '" data-id="' + esc(t.id) + '">' +
        '<div class="tl-top">' + (t.unread ? '<span class="tl-dot"></span>' : "") +
          '<span class="tl-subject">' + esc(t.subject) + '</span>' +
          '<span class="tl-time">' + ago(t.updatedAt) + '</span></div>' +
        '<div class="tl-preview">' + esc(t.preview || "") + '</div>' +
        '<div class="tl-badges">' + typePill(t.type) + statusPill(t.status) +
          (t.priority ? '<span class="pill pill-priority">Priority</span>' : "") +
          (t.banned ? '<span class="pill pill-banned">Banned</span>' : "") +
          '<span class="tl-user">' + who + '</span></div>' +
      '</div>';
    }).join("");
  }
  $("thread-list").addEventListener("click", function (e) {
    var it = e.target.closest(".tl-item"); if (!it) return;
    openThread(it.dataset.id);
  });

  // ── Conversation pane ───────────────────────────────────────────────────────
  async function openThread(id) {
    selectedId = id;
    var res = await api("/api/support/threads/" + encodeURIComponent(id));
    if (!res.ok) return;
    currentThread = res.j.thread;
    currentBan = res.j.ban || null;
    $("pane-empty").classList.add("hidden");
    $("pane-miniapp").classList.add("hidden");
    $("pane-thread").classList.remove("hidden");
    renderThread();
    // Opening clears the unread flag server-side — reflect it locally.
    var row = threads.find(function (x) { return x.id === id; });
    if (row) { row.unread = false; }
    renderList();
    pollCount();
  }
  function renderThread() {
    var t = currentThread; if (!t) return;
    $("th-subject").textContent = t.subject || "(no subject)";
    $("th-user").textContent = "@" + (t.user || "unknown");
    $("th-type").innerHTML = typePill(t.type);
    $("th-status").innerHTML = statusPill(t.status);
    $("th-status-sel").value = t.status || "open";

    // Meta block (context for appeals / reports).
    var meta = t.meta || {}, metaHtml = "";
    if (t.type === "appeal") {
      var parts = [];
      if (meta.banType) parts.push("<b>Ban type:</b> " + esc(meta.banType));
      if (meta.banReason) parts.push("<b>Original reason:</b> " + esc(meta.banReason));
      if (meta.appealable === false) parts.push("<b>Marked non-appealable</b> by the moderator.");
      metaHtml = parts.join("<br>");
    } else if (t.type === "report") {
      var rp = [];
      if (meta.targetUser) rp.push("<b>Reported user:</b> @" + esc(meta.targetUser));
      if (meta.category) rp.push("<b>Category:</b> " + esc(meta.category));
      if (meta.snippet) rp.push("<b>Context:</b> " + esc(meta.snippet));
      metaHtml = rp.join("<br>");
    } else if (t.category) {
      metaHtml = "<b>Category:</b> " + esc(t.category);
    }
    var mEl = $("th-meta");
    if (metaHtml) { mEl.innerHTML = metaHtml; mEl.classList.remove("hidden"); } else mEl.classList.add("hidden");

    // Appeal decision bar.
    var decided = meta.appeal && meta.appeal.decision;
    var showAppeal = t.type === "appeal" && canMod() && !decided;
    $("appeal-bar").classList.toggle("hidden", !showAppeal);

    renderBan();

    var msgs = t.messages || [];
    $("th-messages").innerHTML = msgs.map(function (m) {
      var side = m.from === "staff" ? "b-staff" : "b-user";
      var who = m.from === "staff" ? ("Staff · " + esc(m.author || "")) : ("@" + esc(t.user || ""));
      return '<div class="bubble ' + side + '">' + esc(m.text) +
        '<span class="b-meta">' + who + " · " + esc(when(m.at)) + "</span></div>";
    }).join("");
    var mm = $("th-messages"); mm.scrollTop = mm.scrollHeight;

    var ro = !canMod();
    $("reply-text").disabled = ro; $("reply-send").disabled = ro;
    $("th-status-sel").disabled = ro;
    $("reply-text").placeholder = ro ? "Read-only (viewer role)" : "Write a reply…";
  }

  // ── Ban User from Advice services (IP-based; guests have no account) ────────
  function fmtBan(b) {
    if (b.type === "permanent") return "Permanently blocked from Alline Advice" + (b.reason ? " — " + esc(b.reason) : ".");
    return "Blocked from Alline Advice until " + esc(when(b.expiresAt)) + (b.reason ? " — " + esc(b.reason) : ".");
  }
  function renderBan() {
    var t = currentThread; if (!t) return;
    var isGuest = !!(t.meta && t.meta.guest);
    var ip = t.meta && t.meta.ip;
    var bar = $("ban-bar");
    // Only guest threads (live chat / one-shot forms from advice.allinechat.com)
    // ever carry a client IP to act on — hide the whole bar for real logged-in
    // users' tickets/appeals (ban those via the Users tab instead).
    if (!isGuest) { bar.classList.add("hidden"); return; }
    bar.classList.remove("hidden");
    if (!ip) {
      // A guest thread whose messages all predate IP capture (or a rare capture
      // miss) — say so instead of silently vanishing, which looked like the
      // feature was missing entirely.
      $("ban-ip-val").textContent = "";
      $("ban-status").classList.remove("hidden");
      $("ban-status").classList.add("info");
      $("ban-status").innerHTML = "No IP was captured for this visitor yet — it's recorded on their NEXT message. Can't ban until then.";
      $("ban-controls").classList.add("hidden");
      $("ban-unban").classList.add("hidden");
      return;
    }
    $("ban-ip-val").textContent = ip;
    var ro = !canMod();
    if (currentBan) {
      $("ban-status").classList.remove("hidden");
      $("ban-status").classList.remove("info");
      $("ban-status").innerHTML = "🚫 " + fmtBan(currentBan);
      $("ban-controls").classList.add("hidden");
      $("ban-unban").classList.toggle("hidden", ro);
    } else {
      $("ban-status").classList.add("hidden");
      $("ban-status").classList.remove("info");
      $("ban-controls").classList.toggle("hidden", ro);
      $("ban-unban").classList.add("hidden");
    }
  }
  $("ban-type").addEventListener("change", function () {
    $("ban-duration").classList.toggle("hidden", $("ban-type").value !== "temporary");
  });
  $("ban-submit").addEventListener("click", async function () {
    if (!currentThread) return;
    var type = $("ban-type").value;
    var body = { type: type, reason: $("ban-reason").value.trim() };
    if (type === "temporary") body.duration = $("ban-duration").value;
    var res = await api("/api/support/threads/" + encodeURIComponent(currentThread.id) + "/ban", { method: "POST", body: JSON.stringify(body) });
    if (!res.ok) { alert(res.j.error || "Failed to ban."); return; }
    currentThread = res.j.thread; currentBan = res.j.ban; $("ban-reason").value = "";
    renderThread(); loadThreads();
  });
  $("ban-unban").addEventListener("click", async function () {
    if (!currentThread) return;
    if (!confirm("Unban this visitor? They'll be able to reach Alline Advice again.")) return;
    var res = await api("/api/support/threads/" + encodeURIComponent(currentThread.id) + "/unban", { method: "POST" });
    if (!res.ok) { alert(res.j.error || "Failed to unban."); return; }
    currentThread = res.j.thread; currentBan = null;
    renderThread(); loadThreads();
  });

  // reply
  var rt = $("reply-text");
  rt.addEventListener("input", function () { rt.style.height = "auto"; rt.style.height = Math.min(160, rt.scrollHeight) + "px"; });
  rt.addEventListener("keydown", function (e) { if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); $("reply-form").requestSubmit(); } });
  $("reply-form").addEventListener("submit", async function (e) {
    e.preventDefault();
    var text = rt.value.trim(); if (!text || !currentThread) return;
    var res = await api("/api/support/threads/" + encodeURIComponent(currentThread.id) + "/reply", { method: "POST", body: JSON.stringify({ text: text }) });
    if (!res.ok) return;
    rt.value = ""; rt.style.height = "auto";
    currentThread = res.j.thread; renderThread(); loadThreads();
  });

  // status
  $("th-status-sel").addEventListener("change", async function () {
    if (!currentThread) return;
    var res = await api("/api/support/threads/" + encodeURIComponent(currentThread.id) + "/status", { method: "POST", body: JSON.stringify({ status: $("th-status-sel").value }) });
    if (res.ok) { currentThread = res.j.thread; renderThread(); loadThreads(); }
  });

  // appeal decisions
  async function decide(decision) {
    if (!currentThread) return;
    var note = prompt(decision === "approve"
      ? "Optional note to the user (the ban will be lifted):"
      : "Optional note explaining why the appeal is rejected:");
    if (note === null) return; // cancelled
    var res = await withReauth(function () {
      return api("/api/support/threads/" + encodeURIComponent(currentThread.id) + "/appeal", { method: "POST", body: JSON.stringify({ decision: decision, note: note }) });
    });
    if (res.ok) { currentThread = res.j.thread; renderThread(); loadThreads(); }
    else alert(res.j.error || "Failed.");
  }
  $("appeal-approve").addEventListener("click", function () { decide("approve"); });
  $("appeal-reject").addEventListener("click", function () { decide("reject"); });

  // ── real-time (WebSocket) + polling fallback ────────────────────────────────
  async function pollCount() {
    var res = await api("/api/support/count"); if (res.ok) updateTitle(res.j);
  }
  // The admin server fs.watches the shared support.json and pushes {type:"support"}
  // whenever the chat server writes a new guest/live-chat message — so the inbox
  // updates the instant a visitor sends something.
  var liveWs = null, refreshT = null;
  function connectLive() {
    if (liveWs) return;
    var proto = location.protocol === "https:" ? "wss" : "ws";
    try { liveWs = new WebSocket(proto + "://" + location.host + "/api/live"); } catch (_) { return; }
    liveWs.onmessage = function (ev) {
      try { var m = JSON.parse(ev.data); if (m.type === "support") onSupportChanged(); } catch (_) {}
    };
    liveWs.onclose = function () { liveWs = null; setTimeout(connectLive, 4000); };
    liveWs.onerror = function () { try { liveWs.close(); } catch (_) {} };
  }
  function onSupportChanged() {
    // Debounce a burst of writes into one refresh.
    if (refreshT) clearTimeout(refreshT);
    refreshT = setTimeout(async function () {
      loadThreads();
      if (selectedId) {
        var res = await api("/api/support/threads/" + encodeURIComponent(selectedId));
        if (res.ok) { currentThread = res.j.thread; currentBan = res.j.ban || null; renderThread(); }
      }
    }, 150);
  }

  // ── Compose email (support@allinechat.com, via Resend) ──────────────────────
  // Standalone — not tied to a thread. Cloudflare Email Routing only handles
  // INBOUND mail for support@allinechat.com; this is the real send path.
  var cmpAttachment = null; // { filename, mime, dataBase64 } | null
  function clearComposeAttachment() {
    cmpAttachment = null;
    $("cmp-file").value = "";
    $("cmp-preview").classList.add("hidden");
    $("cmp-preview").innerHTML = "";
  }
  function openCompose() {
    $("compose-form").reset();
    clearComposeAttachment();
    $("cmp-err").classList.add("hidden");
    $("compose-send").disabled = false; $("compose-send").textContent = "Send";
    $("compose-overlay").classList.remove("hidden");
    setTimeout(function () { $("cmp-to").focus(); }, 30);
  }
  function closeCompose() { $("compose-overlay").classList.add("hidden"); }
  $("compose-open").addEventListener("click", openCompose);
  $("compose-x").addEventListener("click", closeCompose);
  $("compose-cancel").addEventListener("click", closeCompose);
  $("compose-overlay").addEventListener("click", function (e) { if (e.target === $("compose-overlay")) closeCompose(); });
  document.addEventListener("keydown", function (e) { if (e.key === "Escape" && !$("compose-overlay").classList.contains("hidden")) closeCompose(); });

  $("cmp-file").addEventListener("change", function () {
    var f = $("cmp-file").files[0];
    if (!f) { clearComposeAttachment(); return; }
    if (f.size > 8 * 1024 * 1024) { alert("Attachment is too large (8 MB max)."); clearComposeAttachment(); return; }
    var reader = new FileReader();
    reader.onload = function () {
      var dataUrl = String(reader.result || "");
      var comma = dataUrl.indexOf(",");
      cmpAttachment = { filename: f.name, mime: f.type, dataBase64: dataUrl.slice(comma + 1) };
      var isImg = f.type.indexOf("image/") === 0;
      $("cmp-preview").classList.remove("hidden");
      $("cmp-preview").innerHTML = (isImg ? '<img src="' + dataUrl + '" alt="" />' : "📎") +
        '<span>' + esc(f.name) + "</span>" +
        '<button type="button" id="cmp-remove">&times;</button>';
      $("cmp-remove").addEventListener("click", clearComposeAttachment);
    };
    reader.readAsDataURL(f);
  });

  $("compose-form").addEventListener("submit", async function (e) {
    e.preventDefault();
    $("cmp-err").classList.add("hidden");
    var body = { to: $("cmp-to").value.trim(), subject: $("cmp-subject").value.trim(), text: $("cmp-text").value.trim() };
    if (cmpAttachment) body.attachment = cmpAttachment;
    $("compose-send").disabled = true; $("compose-send").textContent = "Sending…";
    var res = await api("/api/mail/send", { method: "POST", body: JSON.stringify(body) });
    $("compose-send").disabled = false; $("compose-send").textContent = "Send";
    if (!res.ok) {
      var errEl = $("cmp-err");
      errEl.className = "mod-note err";
      errEl.textContent = res.j.error || "Failed to send.";
      return;
    }
    closeCompose();
  });

  // ── boot ────────────────────────────────────────────────────────────────────
  $("logout").addEventListener("click", async function () { try { await api("/api/logout", { method: "POST" }); } catch (_) {} location.href = "/login.html"; });
  (async function init() {
    var me; try { me = await api("/api/me"); } catch (_) { return; }
    CSRF = me.j.csrf; ROLE = me.j.role; TOTP = !!me.j.totp;
    $("who-name").textContent = me.j.username; $("who-role").textContent = me.j.role;
    $("compose-open").style.display = canMod() ? "" : "none";
    loadThreads();
    connectLive();
    // Fallback poll (in case the WebSocket can't connect) — slower than before
    // since the live push handles the fast path.
    setInterval(function () { loadThreads(); }, 20000);
  })();

  // ── Mini App review ─────────────────────────────────────────────────────────
  // A submission is not a conversation: there is nobody to reply to, only a
  // decision to make. So this folder swaps both panes for a review view rather
  // than trying to squeeze an app into a thread.
  var submissions = [], curSubmission = null;

  async function loadSubmissions() {
    var qs = "?status=" + encodeURIComponent(curStatus === "open" ? "in_review" : "") +
             "&q=" + encodeURIComponent(curQuery);
    var res = await api("/api/miniapps/submissions" + qs);
    if (!res.ok) return;
    submissions = res.j.submissions || [];
    renderSubmissionList();
    var n = (res.j.counts && res.j.counts.in_review) || 0;
    var badge = $("ma-queue-n");
    if (badge) badge.textContent = n ? String(n) : "";
  }

  function maStatusPill(s) {
    var label = { in_review: "waiting", approved: "accepted", rejected: "rejected" }[s] || s;
    return '<span class="pill pill-' + esc(s) + '">' + esc(label) + "</span>";
  }

  function renderSubmissionList() {
    var list = $("thread-list");
    if (!submissions.length) {
      list.innerHTML = '<div class="tl-empty">No Mini Apps waiting.</div>';
      return;
    }
    list.innerHTML = submissions.map(function (a) {
      var cls = "tl-item" + (a.status === "in_review" ? " unread" : "") +
                (a.id === selectedId ? " sel" : "");
      return '<div class="' + cls + '" data-ma="' + esc(a.id) + '">' +
        '<div class="tl-top">' + (a.status === "in_review" ? '<span class="tl-dot"></span>' : "") +
          '<span class="tl-subject">' + esc(a.name) + '</span>' +
          '<span class="tl-time">' + ago(a.updatedAt) + '</span></div>' +
        '<div class="tl-preview">' + esc(a.description || "") + '</div>' +
        '<div class="tl-badges">' + maStatusPill(a.status) +
          (a.priority && a.status === "in_review" ? '<span class="pill">Priority</span>' : "") +
          '<span class="pill">v' + esc(a.version) + '</span>' +
          '<span class="tl-user">@' + esc(a.developer) + '</span></div>' +
      '</div>';
    }).join("");
  }

  $("thread-list").addEventListener("click", function (e) {
    var it = e.target.closest("[data-ma]");
    if (it) openSubmission(it.dataset.ma);
    var bt = e.target.closest("[data-bot]");
    if (bt) openBot(bt.dataset.bot);
  });

  async function openSubmission(id) {
    selectedId = id;
    var res = await api("/api/miniapps/submissions/" + encodeURIComponent(id));
    if (!res.ok) return;
    curSubmission = res.j.submission;
    $("pane-empty").classList.add("hidden");
    $("pane-thread").classList.add("hidden");
    $("pane-miniapp").classList.remove("hidden");
    renderSubmission();
    renderSubmissionList();
  }

  function renderSubmission() {
    var a = curSubmission;
    $("ma-name").textContent = a.name;
    $("ma-dev").textContent = "@" + a.developer;
    $("ma-ver").textContent = "v" + a.version + " · " + (a.category || "");
    $("ma-status").innerHTML = maStatusPill(a.status);

    var html = "";
    if (a.icon) html += '<img class="ma-icon" src="' + esc(a.icon) + '" alt="">';
    html += '<div class="ma-field"><h4>Description</h4><p>' + esc(a.description || "") + "</p></div>";
    if (a.changelog) {
      html += '<div class="ma-field"><h4>Changelog</h4><p>' + esc(a.changelog) + "</p></div>";
    }
    if (a.statusNote) {
      html += '<div class="ma-field"><h4>Last decision</h4><p>' + esc(a.statusNote) +
              (a.reviewedBy ? ' <span class="ma-dim">— ' + esc(a.reviewedBy) + "</span>" : "") + "</p></div>";
    }
    if ((a.previews || []).length) {
      html += '<div class="ma-field"><h4>Previews</h4><div class="ma-shots">' +
        a.previews.map(function (p) { return '<img src="' + esc(p) + '" alt="">'; }).join("") +
        "</div></div>";
    }
    // The source is the review. Shown in full rather than summarised, because a
    // decision made without reading it is not a decision.
    html += '<div class="ma-field"><h4>Source · ' + (a.files || []).length + " files</h4>";
    (a.files || []).forEach(function (f) {
      html += '<details class="ma-file"><summary>' + esc(f.path) + "</summary><pre>" +
              esc(f.text) + "</pre></details>";
    });
    html += "</div>";
    $("ma-body").innerHTML = html;
    $("ma-note").value = "";
    $("ma-decide-msg").textContent = "";
  }

  async function decide(decision) {
    if (!curSubmission) return;
    var note = $("ma-note").value.trim();
    if (decision === "reject" && !note) {
      $("ma-decide-msg").textContent = "A note is required when rejecting.";
      $("ma-note").focus();
      return;
    }
    $("ma-approve").disabled = $("ma-reject").disabled = true;
    var res = await api((curSubmission._bot ? "/api/bots/review/" : "/api/miniapps/submissions/") + encodeURIComponent(curSubmission.id) + "/decision", {
      method: "POST",
      body: JSON.stringify({ decision: decision, note: note }),
    });
    $("ma-approve").disabled = $("ma-reject").disabled = false;
    if (!res.ok) {
      $("ma-decide-msg").textContent = (res.j && res.j.error) || "Could not save that decision.";
      return;
    }
    $("ma-decide-msg").textContent = decision === "approve" ? "Accepted." : "Rejected.";
    curSubmission.status = decision === "approve" ? "approved" : "rejected";
    curSubmission.statusNote = note;
    $("ma-status").innerHTML = maStatusPill(curSubmission.status);
    if (curSubmission._bot) loadBots(); else loadSubmissions();
  }

  $("ma-approve").addEventListener("click", function () { decide("approve"); });
  $("ma-reject").addEventListener("click", function () { decide("reject"); });

  // ── Bot review ──────────────────────────────────────────────────────────────
  // Same pane and decision bar as Mini Apps. What a reviewer must read is what
  // the bot will DO: every flow step, the whole JavaScript, or where its webhook
  // sends people's messages (a webhook bot's logic lives on the developer's
  // server, so the address and the description are the review).
  var botList = [];

  async function loadBots() {
    var qs = "?status=" + encodeURIComponent(curStatus === "open" ? "in_review" : "") + "&q=" + encodeURIComponent(curQuery);
    var res = await api("/api/bots/review" + qs);
    if (!res.ok) return;
    botList = res.j.bots || [];
    var n = (res.j.counts && res.j.counts.in_review) || 0;
    var badge = $("bot-queue-n");
    if (badge) badge.textContent = n ? String(n) : "";
    var list = $("thread-list");
    if (!botList.length) { list.innerHTML = '<div class="tl-empty">No bots waiting.</div>'; return; }
    list.innerHTML = botList.map(function (b) {
      var cls = "tl-item" + (b.status === "in_review" ? " unread" : "") + (b.id === selectedId ? " sel" : "");
      return '<div class="' + cls + '" data-bot="' + esc(b.id) + '">' +
        '<div class="tl-top">' + (b.status === "in_review" ? '<span class="tl-dot"></span>' : "") +
          '<span class="tl-subject">' + esc(b.name) + " · @" + esc(b.username) + '</span>' +
          '<span class="tl-time">' + ago(b.submittedAt || b.updatedAt) + '</span></div>' +
        '<div class="tl-preview">' + esc(b.about || "") + '</div>' +
        '<div class="tl-badges">' + maStatusPill(b.status) +
          (b.priority && b.status === "in_review" ? '<span class="pill">Priority</span>' : "") +
          '<span class="pill">' + esc(runtimeName(b.runtime)) + '</span>' +
          (b.live ? '<span class="pill">Update</span>' : "") +
          '<span class="tl-user">@' + esc(b.developer) + '</span></div></div>';
    }).join("");
  }
  function runtimeName(r) { return r === "js" ? "JavaScript" : r === "webhook" ? "Own server" : "Visual flow"; }

  async function openBot(id) {
    selectedId = id;
    var res = await api("/api/bots/review/" + encodeURIComponent(id));
    if (!res.ok) return;
    curSubmission = res.j.bot;
    curSubmission._bot = true;
    $("pane-empty").classList.add("hidden");
    $("pane-thread").classList.add("hidden");
    $("pane-miniapp").classList.remove("hidden");
    renderBotReview();
    loadBots();
  }

  function stepText(s) {
    if (s.type === "api") {
      return '<li><b>Call</b> <code>' + esc(s.method) + " " + esc(s.url) + "</code> → <code>" + esc(s.saveAs) + "</code>" +
        (s.body ? "<pre>" + esc(s.body) + "</pre>" : "") + "</li>";
    }
    return "<li><b>Say</b> " + esc(s.text || "") +
      (s.image && s.image.url ? ' <span class="ma-dim">[picture]</span>' : "") +
      ((s.buttons || []).length ? ' <span class="ma-dim">buttons: ' + s.buttons.map(function (b) { return esc(b.label) + " → " + esc(b.command); }).join(", ") + "</span>" : "") +
      "</li>";
  }
  function stepsHtml(title, steps) {
    if (!steps || !steps.length) return "";
    return '<div class="ma-field"><h4>' + esc(title) + "</h4><ol>" + steps.map(stepText).join("") + "</ol></div>";
  }

  function renderBotReview() {
    var b = curSubmission;
    $("ma-name").textContent = b.name + " · @" + b.username;
    $("ma-dev").textContent = "@" + b.developer;
    $("ma-ver").textContent = runtimeName(b.runtime) + (b.live ? " · update to a live bot" : "");
    $("ma-status").innerHTML = maStatusPill(b.status);
    var html = "";
    html += '<div class="ma-field"><h4>About</h4><p>' + esc(b.about || "—") + "</p></div>";
    html += '<div class="ma-field"><h4>Description</h4><p>' + esc(b.description || "—") + "</p></div>";
    html += '<div class="ma-field"><h4>Commands</h4><p>/start' + (b.commands || []).map(function (c) {
      return " · /" + esc(c.command) + (c.description ? ' <span class="ma-dim">(' + esc(c.description) + ")</span>" : "");
    }).join("") + " · /block</p></div>";
    if (b.statusNote) html += '<div class="ma-field"><h4>Last decision</h4><p>' + esc(b.statusNote) + "</p></div>";
    if (b.runtime === "js") {
      html += '<div class="ma-field"><h4>JavaScript · runs on Alline in the sandbox</h4><pre>' + esc(b.code || "") + "</pre></div>";
    } else if (b.runtime === "webhook") {
      html += '<div class="ma-field"><h4>Messages are sent to</h4><p><code>' + esc(b.webhookUrl || "(none)") +
        "</code></p><p class=\"ma-dim\">Everything people send this bot goes to that server. Its behaviour can change at any time without a new review.</p></div>";
    } else {
      var f = b.flow || {};
      html += stepsHtml("On /start", f.start);
      (f.commands || []).forEach(function (c) { html += stepsHtml("On /" + c.command, c.steps); });
      html += stepsHtml("Anything else", f.fallback);
    }
    $("ma-body").innerHTML = html;
    $("ma-note").value = "";
    $("ma-decide-msg").textContent = "";
  }

})();
