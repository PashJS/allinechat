"use strict";
// Alline Advice support center — FAQ search, one-shot forms, real-time live chat.
// The live chat connects to the chat server's /advice Socket.IO namespace with a
// signed guest token; messages land in the same support.json the staff answer
// from the Alline Advice panel, so it's a genuine real-time conversation.
(function () {
  var $ = function (id) { return document.getElementById(id); };
  var $$ = function (sel, root) { return Array.prototype.slice.call((root || document).querySelectorAll(sel)); };
  var TOKEN_KEY = "alline_advice_token";
  var EASE = "cubic-bezier(.32, .72, 0, 1)";
  var reduceMotion = !!(window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches);
  var esc = function (s) {
    return String(s == null ? "" : s).replace(/[&<>"]/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c];
    });
  };
  // Alline Glyph as an <svg> string (glyphs.js). Empty if the icon set failed to
  // load — the layout still holds, it just has no glyph.
  var ico = function (name, cls) {
    return typeof window.sfIcon === "function" ? window.sfIcon(name, { cls: cls || "" }) : "";
  };
  function timeStr(iso) { try { return new Date(iso).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" }); } catch (_) { return ""; } }

  // Locks the page behind a sheet or the full-screen chat so it can't scroll
  // underneath. Counted, because both can be open at once.
  var locks = 0;
  function lockScroll(on) {
    locks = Math.max(0, locks + (on ? 1 : -1));
    document.documentElement.style.overflow = locks ? "hidden" : "";
  }

  // ── FAQ: animated accordion ─────────────────────────────────────────────────
  // <details> keeps working with JS off and with find-in-page; here we only take
  // over the click so opening and closing glide instead of snapping.
  var items = $$(".faq-item");
  items.forEach(function (d) {
    var summary = d.querySelector("summary"), body = d.querySelector(".faq-a");
    var anim = null, closing = false;
    summary.addEventListener("click", function (e) {
      if (reduceMotion || !body.animate) return;          // native toggle
      e.preventDefault();
      if (anim) { anim.cancel(); anim = null; }
      if (d.open && !closing) {
        closing = true; d.classList.add("closing");
        anim = body.animate(
          [{ height: body.offsetHeight + "px", opacity: 1 }, { height: "0px", opacity: 0 }],
          { duration: 320, easing: EASE });
        anim.onfinish = function () { d.open = false; closing = false; d.classList.remove("closing"); anim = null; };
      } else {
        closing = false; d.classList.remove("closing");
        d.open = true;
        anim = body.animate(
          [{ height: "0px", opacity: 0 }, { height: body.offsetHeight + "px", opacity: 1 }],
          { duration: 420, easing: EASE });
        anim.onfinish = function () { anim = null; };
      }
    });
  });
  function openItem(d) {
    if (!d.open) d.querySelector("summary").click();
  }

  // ── FAQ: search + topic filter ──────────────────────────────────────────────
  var search = $("faq-search"), clearBtn = $("faq-search-clear"), faqList = $("faq-list");
  var countEl = $("faq-count"), defaultCount = countEl.textContent;
  var topic = "all";
  var TOPIC_NAMES = { privacy: "Privacy", account: "Account", devices: "Devices", calls: "Calls", safety: "Safety" };
  var norm = function (s) { return String(s || "").toLowerCase().replace(/[’']/g, "'").replace(/\s+/g, " ").trim(); };
  var index = items.map(function (d) {
    return {
      el: d,
      q: d.querySelector(".faq-q").textContent,
      text: norm(d.textContent),
      topics: (d.getAttribute("data-topic") || "").split(/\s+/)
    };
  });
  function matches(entry, q) {
    if (!q) return true;
    return q.split(" ").every(function (w) { return entry.text.indexOf(w) >= 0; });
  }

  function applyFilter() {
    var raw = search.value.trim(), q = norm(raw), shown = 0;
    index.forEach(function (it) {
      var ok = (topic === "all" || it.topics.indexOf(topic) >= 0) && matches(it, q);
      it.el.hidden = !ok;
      if (ok) shown++;
    });
    faqList.hidden = shown === 0;
    $("faq-empty").hidden = shown > 0;
    $("faq-empty-q").textContent = raw;
    clearBtn.hidden = !raw;
    $$(".chip").forEach(function (c) {
      c.setAttribute("aria-pressed", String(c.getAttribute("data-filter") === topic));
    });
    if (q) {
      countEl.innerHTML = shown + (shown === 1 ? " answer" : " answers") + " for “" + esc(raw) + "” · " +
        '<button type="button" class="linkish" id="faq-reset">Show all</button>';
    } else if (topic !== "all") {
      countEl.innerHTML = shown + (shown === 1 ? " answer" : " answers") + " about " + esc(TOPIC_NAMES[topic] || topic) + " · " +
        '<button type="button" class="linkish" id="faq-reset">Show all</button>';
    } else {
      countEl.textContent = defaultCount;
    }
    var reset = $("faq-reset");
    if (reset) reset.addEventListener("click", function () { setTopic("all", true); });
  }
  function setTopic(t, clearQuery) {
    topic = TOPIC_NAMES[t] ? t : "all";
    if (clearQuery) { search.value = ""; closeSuggest(); }
    applyFilter();
  }

  $$(".chip").forEach(function (c) {
    c.addEventListener("click", function () { setTopic(c.getAttribute("data-filter"), true); });
  });
  // Hero topic tiles: filter, then let the #faq anchor do the (smooth) scroll.
  $$(".topic[data-topic]").forEach(function (a) {
    a.addEventListener("click", function () { setTopic(a.getAttribute("data-topic"), true); });
  });

  // Suggestions under the hero search, so results show up where the visitor is
  // typing rather than three screens further down.
  var suggest = document.createElement("div");
  suggest.className = "suggest";
  suggest.id = "faq-suggest";
  suggest.setAttribute("role", "listbox");
  suggest.hidden = true;
  search.parentNode.appendChild(suggest);
  search.setAttribute("aria-controls", "faq-suggest");
  search.setAttribute("aria-autocomplete", "list");
  var sgIndex = -1;

  function renderSuggest() {
    var raw = search.value.trim(), q = norm(raw);
    if (!q) { closeSuggest(); return; }
    var hits = index.filter(function (it) { return matches(it, q); }).slice(0, 5);
    sgIndex = -1;
    if (!hits.length) {
      suggest.innerHTML =
        '<div class="sg-empty">' + ico("magnifyingglass", "sg-ic") +
        '<span>No answers for “' + esc(raw) + '”.</span>' +
        '<button type="button" class="linkish" data-sg-chat>Ask our team</button></div>';
    } else {
      suggest.innerHTML = hits.map(function (it, i) {
        return '<button type="button" class="sg" role="option" id="sg-' + i + '" data-faq="' + index.indexOf(it) + '">' +
          ico("questionmarkCircle", "sg-ic") + '<span class="sg-t">' + esc(it.q) + "</span>" +
          ico("chevronRight", "sg-chev") + "</button>";
      }).join("");
    }
    suggest.hidden = false;
    search.setAttribute("aria-expanded", "true");
  }
  function closeSuggest() {
    suggest.hidden = true; sgIndex = -1;
    search.setAttribute("aria-expanded", "false");
    search.removeAttribute("aria-activedescendant");
  }
  function moveSuggest(dir) {
    var opts = $$(".sg", suggest);
    if (!opts.length) return;
    sgIndex = (sgIndex + dir + opts.length) % opts.length;
    opts.forEach(function (o, i) { o.classList.toggle("active", i === sgIndex); });
    search.setAttribute("aria-activedescendant", opts[sgIndex].id);
  }
  function goToFaq(i) {
    closeSuggest();
    var entry = index[i];
    if (!entry) return;
    entry.el.scrollIntoView({ behavior: reduceMotion ? "auto" : "smooth", block: "center" });
    setTimeout(function () { openItem(entry.el); }, reduceMotion ? 0 : 380);
  }
  function showResults() {
    closeSuggest();
    $("faq").scrollIntoView({ behavior: reduceMotion ? "auto" : "smooth", block: "start" });
  }

  search.addEventListener("input", function () {
    topic = "all";       // a search always looks across every topic
    applyFilter();
    renderSuggest();
  });
  search.addEventListener("focus", function () { if (search.value.trim()) renderSuggest(); });
  search.addEventListener("keydown", function (e) {
    if (e.key === "ArrowDown") { e.preventDefault(); moveSuggest(1); }
    else if (e.key === "ArrowUp") { e.preventDefault(); moveSuggest(-1); }
    else if (e.key === "Enter") {
      e.preventDefault();
      var active = $$(".sg", suggest)[sgIndex];
      if (active) goToFaq(+active.getAttribute("data-faq"));
      else if (search.value.trim()) showResults();
    } else if (e.key === "Escape") {
      if (!suggest.hidden) { e.stopPropagation(); closeSuggest(); }
    }
  });
  suggest.addEventListener("mousedown", function (e) { e.preventDefault(); }); // keep focus in the field
  suggest.addEventListener("click", function (e) {
    var sg = e.target.closest(".sg");
    if (sg) { goToFaq(+sg.getAttribute("data-faq")); return; }
    if (e.target.closest("[data-sg-chat]")) { closeSuggest(); openChat(); }
  });
  search.addEventListener("blur", function () { setTimeout(closeSuggest, 120); });
  clearBtn.addEventListener("click", function () {
    search.value = ""; applyFilter(); closeSuggest(); search.focus();
  });

  // ── One-shot forms (Have a question? / Report / Feedback) ───────────────────
  var FORMS = {
    question: { title: "Have a question?", sub: "Ask us anything — we'll reply by email.", subject: true, tile: "t-indigo", icon: "questionmarkCircleFill" },
    report: { title: "Report a problem", sub: "Tell us what went wrong. Include details so we can act fast.", subject: true, tile: "t-orange", icon: "exclamationmarkTriangle" },
    feedback: { title: "Send feedback", sub: "What should we build or improve? We read every note.", subject: false, tile: "t-purple", icon: "sparkles" }
  };
  var curKind = "question";
  var scrim = $("form-scrim"), lastFocus = null;

  function setKind(kind) {
    curKind = FORMS[kind] ? kind : "question";
    var f = FORMS[curKind];
    $("form-title").textContent = f.title;
    $("form-sub").textContent = f.sub;
    $("f-subject-wrap").hidden = !f.subject;
    var tile = $("form-tile");
    tile.className = "tile " + f.tile;
    tile.innerHTML = ico(f.icon);
    $$("#form-seg [data-kind]").forEach(function (b) {
      b.setAttribute("aria-selected", String(b.getAttribute("data-kind") === curKind));
    });
  }
  function openForm(kind) {
    setKind(kind);
    $("f-err").hidden = true;
    $("oneshot-form").hidden = false;
    $("form-seg").hidden = false;
    $("form-done").hidden = true;
    if (scrim.hidden) { lastFocus = document.activeElement; lockScroll(true); }
    scrim.hidden = false;
    setTimeout(function () { $("f-text").focus(); }, 60);
  }
  function closeForm() {
    if (scrim.hidden) return;
    scrim.hidden = true;
    lockScroll(false);
    if (lastFocus && lastFocus.focus) { try { lastFocus.focus({ preventScroll: true }); } catch (_) {} }
  }

  document.addEventListener("click", function (e) {
    var el = e.target.closest("[data-form]");
    if (!el) return;
    e.preventDefault();
    openForm(el.getAttribute("data-form"));
  });
  $$("#form-seg [data-kind]").forEach(function (b) {
    b.addEventListener("click", function () { setKind(b.getAttribute("data-kind")); $("f-err").hidden = true; });
  });
  $("form-close").addEventListener("click", closeForm);
  $("form-cancel").addEventListener("click", closeForm);
  $("form-done-close").addEventListener("click", closeForm);
  scrim.addEventListener("click", function (e) { if (e.target === scrim) closeForm(); });
  // Keep Tab inside the open sheet.
  scrim.addEventListener("keydown", function (e) {
    if (e.key !== "Tab") return;
    var f = $$("button, input, textarea, [href]", scrim).filter(function (n) {
      return !n.disabled && n.offsetParent !== null;
    });
    if (!f.length) return;
    var first = f[0], last = f[f.length - 1];
    if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
    else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
  });

  $("oneshot-form").addEventListener("submit", async function (e) {
    e.preventDefault();
    var text = $("f-text").value.trim();
    if (!text) { showErr("Please enter a message."); $("f-text").focus(); return; }
    var email = $("f-email").value.trim();
    if (email && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) { showErr("That email address doesn't look right."); $("f-email").focus(); return; }
    var btn = $("form-submit"); btn.disabled = true; btn.textContent = "Sending…";
    try {
      var r = await fetch("/advice/inbox", {
        method: "POST", headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          kind: curKind,
          name: $("f-name").value.trim(),
          email: email,
          subject: FORMS[curKind].subject ? $("f-subject").value.trim() : "",
          text: text
        })
      });
      var j = {}; try { j = await r.json(); } catch (_) {}
      if (r.status === 403 && j.banned) {
        showErr(j.banned.type === "permanent"
          ? "You've been blocked from Alline Advice."
          : "You've been temporarily blocked from Alline Advice.");
        return;
      }
      if (!r.ok) { showErr(j.error || "Something went wrong. Please try again."); return; }
      $("oneshot-form").reset();
      $("oneshot-form").hidden = true;
      $("form-seg").hidden = true;
      $("form-done").hidden = false;
      setTimeout(function () { $("form-done-close").focus(); }, 60);
    } catch (_) {
      showErr("Network error. Please check your connection and try again.");
    } finally {
      btn.disabled = false; btn.textContent = "Send";
    }
  });
  function showErr(m) {
    var e = $("f-err");
    e.innerHTML = ico("exclamationmarkTriangle") + "<span>" + esc(m) + "</span>";
    e.hidden = false;
  }

  // ── Live chat ───────────────────────────────────────────────────────────────
  var panel = $("chat-panel"), launcher = $("chat-launcher");
  var input = $("chat-text"), sendBtn = $("chat-send");
  var token = null, socket = null, started = false, pollTimer = null, blocked = null;
  var transcript = [];   // authoritative message list, replaced wholesale on fetch
  var shownCount = 0;    // how many bubbles have already animated in
  var mobile = window.matchMedia ? window.matchMedia("(max-width: 760px)") : { matches: false };

  function setStatus(online) {
    var el = $("chat-status");
    el.classList.toggle("online", !!online);
    el.innerHTML = '<span class="dot"></span> ' + (online ? "We're online" : blocked ? "Unavailable" : "Connecting…");
  }
  function fmtBlocked(b) {
    if (b.type === "permanent") return "You've been blocked from Alline Advice" + (b.reason ? ": " + esc(b.reason) : ".");
    var until = ""; try { until = new Date(b.expiresAt).toLocaleString(); } catch (_) {}
    return "You've been temporarily blocked from Alline Advice" + (until ? " until " + esc(until) : "") + (b.reason ? " — " + esc(b.reason) : ".");
  }
  function syncSend() { sendBtn.disabled = !!blocked || !input.value.trim(); }
  // Once blocked, disable the composer and stop trying to reconnect — there's
  // nothing more to poll for until the block is lifted.
  function applyBlocked(b) {
    blocked = b || null;
    input.disabled = !!blocked;
    input.placeholder = blocked ? "Live chat is unavailable" : "Message";
    syncSend();
    if (blocked) { setStatus(false); stopPolling(); if (socket) { try { socket.close(); } catch (_) {} socket = null; } }
    render();
  }
  function sideOf(m) { return m && (m.from === "staff" ? "staff" : "user"); }
  function render() {
    var body = $("chat-body");
    var nearBottom = body.scrollHeight - body.scrollTop - body.clientHeight < 80;
    var grew = transcript.length > shownCount;
    var html = "";
    if (!transcript.length && !blocked) {
      html = '<div class="chat-intro"><div class="chat-avatar t-grad">' + ico("headphones") + "</div>" +
        '<p class="chat-intro-t">Hi there</p>' +
        '<p class="chat-intro-d">Send us a message and a member of the Alline Advice team will reply here in real time. Your conversation is private to our support staff.</p></div>';
    }
    transcript.forEach(function (m, i) {
      var side = sideOf(m), prev = sideOf(transcript[i - 1]), next = sideOf(transcript[i + 1]);
      var last = next !== side;
      var cls = "bubble " + side + (prev && prev !== side ? " side-change" : "") + (last ? " tail" : "") + (i >= shownCount ? " new" : "");
      html += '<div class="' + cls + '">' + esc(m.text) + "</div>";
      if (last) html += '<div class="b-time ' + side + '">' + esc(timeStr(m.at)) + "</div>";
    });
    if (blocked) html += '<div class="chat-blocked" role="alert">' + ico("nosign") + "<span>" + fmtBlocked(blocked) + "</span></div>";
    body.innerHTML = html;
    shownCount = transcript.length;
    if (nearBottom || grew || blocked) body.scrollTop = body.scrollHeight;
  }

  async function ensureSession() {
    if (token) return token;
    var stored = null;
    try { stored = localStorage.getItem(TOKEN_KEY); } catch (_) {}
    try {
      var r = await fetch("/advice/session", {
        method: "POST", headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ token: stored || undefined })
      });
      var j = await r.json();
      token = j.token;
      try { localStorage.setItem(TOKEN_KEY, token); } catch (_) {}
      applyBlocked(j.banned || null);
    } catch (_) { /* offline — chat will retry on next open */ }
    return token;
  }

  async function loadHistory() {
    if (!token) return;
    try {
      var r = await fetch("/advice/chat/messages?token=" + encodeURIComponent(token));
      if (!r.ok) return;
      var j = await r.json();
      transcript = j.messages || [];
      applyBlocked(j.banned || null); // also calls render()
    } catch (_) {}
  }

  function connectSocket() {
    if (socket || typeof io === "undefined" || !token || blocked) return;
    try {
      socket = io("/advice", { auth: { token: token }, transports: ["websocket", "polling"] });
    } catch (_) { socket = null; return; }
    socket.on("connect", function () { setStatus(true); stopPolling(); });
    socket.on("disconnect", function () { if (!blocked) { setStatus(false); startPolling(); } });
    socket.on("connect_error", function (err) {
      // The server refuses the handshake outright for a banned IP — stop
      // retrying and reflect it in the UI instead of polling forever.
      if (err && err.message === "banned" && !blocked) { applyBlocked({ type: "temporary", reason: "" }); loadHistory(); return; }
      setStatus(false); startPolling();
    });
    socket.on("advice:message", function (m) {
      if (!m || m.from !== "staff") return;
      transcript.push({ from: "staff", text: m.text, at: m.at });
      render();
    });
  }

  // Polling fallback — only runs while the socket is down (and never while blocked).
  function startPolling() { if (pollTimer || blocked) return; pollTimer = setInterval(loadHistory, 4000); }
  function stopPolling() { if (pollTimer) { clearInterval(pollTimer); pollTimer = null; } }

  async function startChat() {
    if (started) return; started = true;
    setStatus(false);
    render();
    await ensureSession();
    await loadHistory();
    if (!blocked) {
      connectSocket();
      if (!socket) startPolling();   // no socket.io available → poll
    }
  }

  var chatLocked = false;
  function openChat() {
    launcher.hidden = true;
    panel.hidden = false;
    if (mobile.matches && !chatLocked) { chatLocked = true; lockScroll(true); }
    startChat();
    setTimeout(function () { if (!input.disabled) input.focus(); }, 80);
  }
  function closeChat() {
    panel.hidden = true; launcher.hidden = false;
    if (chatLocked) { chatLocked = false; lockScroll(false); }
  }

  document.addEventListener("click", function (e) {
    if (e.target.closest("[data-open-chat]")) { e.preventDefault(); openChat(); }
  });
  $("chat-min").addEventListener("click", closeChat);
  launcher.addEventListener("click", openChat);
  input.addEventListener("input", syncSend);

  document.addEventListener("keydown", function (e) {
    if (e.key !== "Escape") return;
    if (!scrim.hidden) closeForm();
    else if (!panel.hidden) { closeChat(); launcher.focus(); }
  });

  $("chat-form").addEventListener("submit", async function (e) {
    e.preventDefault();
    if (blocked) return;
    var text = input.value.trim();
    if (!text) return;
    if (!token) { await ensureSession(); if (!token || blocked) return; }
    input.value = ""; syncSend();
    // Optimistic bubble; the authoritative list from the response replaces it.
    transcript.push({ from: "user", text: text, at: new Date().toISOString() });
    render();
    try {
      var r = await fetch("/advice/chat/send", {
        method: "POST", headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ token: token, text: text })
      });
      var j = await r.json().catch(function () { return {}; });
      if (r.status === 403 && j.banned) {
        transcript.pop(); // the send never went through — drop the optimistic bubble
        shownCount = Math.min(shownCount, transcript.length);
        applyBlocked(j.banned);
      } else if (r.ok && j.messages) {
        transcript = j.messages; render();
      }
    } catch (_) { /* keep the optimistic bubble; a later poll/socket reconciles */ }
  });

  // Ready: show the launcher, set the initial filter state.
  syncSend();
  applyFilter();
  launcher.hidden = false;
})();
