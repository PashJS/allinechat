/*
 * Alline Developer — Bots.
 *
 *   /bots          your bots
 *   /create/bot    pick a username and a name
 *   /bots/<id>     the builder: Build · Commands · Profile · Publish, with a
 *                  live phone preview on the right that runs the DRAFT through
 *                  the real bot runtime (POST /dev/v1/bots/:id/simulate).
 *
 * Every edit autosaves (debounced PATCH). The preview flushes the save first,
 * so what you test is always what you just built.
 *
 * Server: server/src/bots.ts. Nothing here decides anything the server doesn't
 * check again: limits, review, who may talk to the bot.
 */
(function () {
  "use strict";

  var H = null;               // helpers from dev.js: api, esc, toast, go, main, head
  function sf(n) { return window.SF ? window.SF.icon(n) : ""; }
  function esc(v) { return H.esc(v); }
  function $(id) { return document.getElementById(id); }
  function el(tag, cls, html) {
    var e = document.createElement(tag);
    if (cls) e.className = cls;
    if (html != null) e.innerHTML = html;
    return e;
  }
  var reduceMotion = window.matchMedia && window.matchMedia("(prefers-reduced-motion: reduce)").matches;

  /** Grow an element in from nothing (height + fade), like a new chat bubble. */
  function growIn(node) {
    if (reduceMotion) return;
    node.classList.add("bb-enter");
    requestAnimationFrame(function () { requestAnimationFrame(function () { node.classList.remove("bb-enter"); }); });
  }
  /** Fold an element away, then remove it. */
  function foldOut(node, done) {
    if (reduceMotion) { node.remove(); if (done) done(); return; }
    node.style.height = node.offsetHeight + "px";
    node.classList.add("bb-leave");
    requestAnimationFrame(function () {
      node.style.height = "0px";
      setTimeout(function () { node.remove(); if (done) done(); }, 220);
    });
  }

  // Authenticated images (uploads are gated): fetched once with the session,
  // shown through an object URL.
  var imgCache = {};
  function authedImg(img, url) {
    if (!url) return;
    if (/^https:\/\//.test(url) && url.indexOf("allinechat.com/images/") < 0) { img.src = url; return; }
    var abs = /^https?:/.test(url) ? url : "https://allinechat.com" + url;
    if (imgCache[abs]) { img.src = imgCache[abs]; return; }
    var t = "";
    try { t = localStorage.getItem("dev::token") || ""; } catch (e) {}
    fetch(abs, { headers: { Authorization: "Bearer " + t } })
      .then(function (r) { return r.ok ? r.blob() : null; })
      .then(function (b) { if (b) { imgCache[abs] = URL.createObjectURL(b); img.src = imgCache[abs]; } })
      .catch(function () {});
  }
  function upload(file) {
    var t = "";
    try { t = localStorage.getItem("dev::token") || ""; } catch (e) {}
    return file.arrayBuffer().then(function (buf) {
      return fetch("https://allinechat.com/upload/image", {
        method: "POST",
        headers: { Authorization: "Bearer " + t, "Content-Type": file.type || "image/jpeg" },
        body: buf,
      });
    }).then(function (r) {
      return r.json().then(function (j) { if (!r.ok) throw new Error(j.error || "Upload failed"); return j; });
    }).then(function (j) {
      return new Promise(function (resolve) {
        var probe = new Image();
        var src = URL.createObjectURL(file);
        probe.onload = function () { resolve({ url: j.url, dim: probe.naturalWidth + "x" + probe.naturalHeight, preview: src }); };
        probe.onerror = function () { resolve({ url: j.url, dim: "", preview: src }); };
        probe.src = src;
      });
    });
  }
  function pickImage() {
    return new Promise(function (resolve) {
      var inp = document.createElement("input");
      inp.type = "file";
      inp.accept = "image/png,image/jpeg,image/webp";
      inp.onchange = function () { resolve(inp.files && inp.files[0] ? inp.files[0] : null); };
      inp.click();
    });
  }

  function statusPill(s) {
    var map = {
      draft: ["Draft", "slate"], in_review: ["In review", "amber"],
      approved: ["Live", "green"], rejected: ["Changes needed", "coral"],
    };
    var m = map[s] || map.draft;
    return '<span class="bb-status t-' + m[1] + '"><span class="dot"></span>' + m[0] + "</span>";
  }
  function avatarHtml(b, cls) {
    var letter = esc((b.name || b.username || "?").trim().charAt(0).toUpperCase());
    return '<span class="bb-ava ' + (cls || "") + '" data-ava="' + esc(b.avatar || "") + '">' + (b.avatar ? "" : letter) + "</span>";
  }
  function hydrateAvatars(root) {
    root.querySelectorAll(".bb-ava[data-ava]").forEach(function (a) {
      var u = a.getAttribute("data-ava");
      if (!u) return;
      var img = new Image();
      img.alt = "";
      a.textContent = "";
      a.appendChild(img);
      authedImg(img, u);
    });
  }

  // ─── /bots ──────────────────────────────────────────────────────────────
  function viewList() {
    var m = H.main();
    m.innerHTML =
      '<div class="page-head"><div class="view-head"><h1>Bots</h1>' +
      "<p>Chat bots people talk to in Alline. Build one visually, in JavaScript, or on your own server.</p></div>" +
      '<div class="page-actions"><a class="btn" href="/create/bot">' + sf("plus") + "New bot</a></div></div>" +
      '<div id="bb-list" class="bb-list"><div class="empty-line">Loading…</div></div>';
    H.api("/dev/v1/bots").then(function (d) {
      var list = $("bb-list");
      if (!list) return;
      var bots = d.bots || [];
      if (!bots.length) {
        list.innerHTML =
          '<div class="bb-empty">' +
          '<div class="bb-empty-art">' + sf("bubbles") + "</div>" +
          "<h2>Make your first bot</h2>" +
          "<p>Say hello on /start, answer commands, call an API, show buttons. It takes about a minute.</p>" +
          '<a class="btn big" href="/create/bot">' + sf("plus") + "New bot</a></div>";
        return;
      }
      list.innerHTML = bots.map(function (b, i) {
        return '<a class="bb-card" style="--i:' + i + '" href="/bots/' + esc(b.id) + '">' +
          avatarHtml(b, "lg") +
          '<span class="bb-card-text"><strong>' + esc(b.name) + "</strong>" +
          "<span>@" + esc(b.username) + "</span></span>" +
          statusPill(b.status) +
          '<span class="bb-card-run">' + runLabel(b.runtime) + "</span>" +
          '<span class="bb-chev">' + sf("chevronRight") + "</span></a>";
      }).join("");
      hydrateAvatars(list);
    }, function (e) {
      var list = $("bb-list");
      if (list) list.innerHTML = '<div class="empty-line">Couldn\'t load your bots: ' + esc(e.message) + "</div>";
    });
  }
  function runLabel(r) {
    return r === "js" ? sf("curlybraces") + "JavaScript" : r === "webhook" ? sf("serverRack") + "Your server" : sf("list") + "Visual flow";
  }

  // ─── /create/bot ────────────────────────────────────────────────────────
  function viewCreate() {
    var m = H.main();
    m.innerHTML =
      '<div class="bb-create">' +
      '<div class="bb-create-card">' +
      '<div class="bb-create-ava" id="bc-ava">?</div>' +
      "<h1>New bot</h1>" +
      '<p class="bb-sub">Pick its name and username. You can change everything else later.</p>' +
      '<label class="bb-field"><span>Name</span><input id="bc-name" maxlength="64" placeholder="Weather" autocomplete="off"></label>' +
      '<label class="bb-field"><span>Username</span><div class="bb-at"><span>@</span>' +
      '<input id="bc-user" maxlength="32" placeholder="weather_bot" autocomplete="off" spellcheck="false"></div>' +
      '<small id="bc-hint">Ends in "bot", like weather_bot. Letters, digits and _.</small></label>' +
      '<p class="bb-err" id="bc-err" hidden></p>' +
      '<button class="btn big wide-btn" id="bc-go" disabled>' + sf("sparkles") + "Create bot</button>" +
      "</div></div>";
    var name = $("bc-name"), user = $("bc-user"), go = $("bc-go"), hint = $("bc-hint"), ava = $("bc-ava");
    var touched = false;
    function slug(s) {
      var b = s.toLowerCase().replace(/[^a-z0-9_]+/g, "_").replace(/^_+|_+$/g, "").replace(/^[0-9_]+/, "").slice(0, 26);
      if (!b) return "";
      return /bot$/.test(b) ? b : b + "_bot";
    }
    var RE = /^[a-z][a-z0-9_]{1,28}bot$/;
    function sync() {
      var n = name.value.trim();
      ava.textContent = n ? n.charAt(0).toUpperCase() : "?";
      ava.classList.toggle("on", !!n);
      if (!touched) user.value = slug(n);
      var u = user.value.trim().toLowerCase();
      var ok = RE.test(u);
      hint.classList.toggle("bad", !!u && !ok);
      go.disabled = !n || !ok;
    }
    name.addEventListener("input", sync);
    user.addEventListener("input", function () { touched = true; sync(); });
    name.focus();
    function submit() {
      if (go.disabled) return;
      go.disabled = true;
      $("bc-err").hidden = true;
      H.api("/dev/v1/bots", { method: "POST", body: { name: name.value.trim(), username: user.value.trim().toLowerCase() } })
        .then(function (d) { H.go("/bots/" + d.bot.id); }, function (e) {
          $("bc-err").textContent = e.message;
          $("bc-err").hidden = false;
          go.disabled = false;
        });
    }
    go.addEventListener("click", submit);
    [name, user].forEach(function (i) { i.addEventListener("keydown", function (e) { if (e.key === "Enter") submit(); }); });
  }

  // ─── /bots/<id>: the builder ────────────────────────────────────────────
  var B = null;              // the bot being edited (server shape)
  var saveTimer = null, saving = null, dirty = false;
  var tab = "build";

  function patch(fields) {
    Object.keys(fields).forEach(function (k) { B[k] = fields[k]; });
    dirty = true;
    setSaveState("Saving…");
    clearTimeout(saveTimer);
    saveTimer = setTimeout(flush, 700);
  }
  function flush() {
    clearTimeout(saveTimer);
    if (!dirty) return saving || Promise.resolve();
    dirty = false;
    var body = {
      name: B.name, about: B.about, description: B.description, avatar: B.avatar,
      runtime: B.runtime, commands: B.commands, flow: B.flow, code: B.code, webhookUrl: B.webhookUrl,
    };
    var p = H.api("/dev/v1/bots/" + B.id, { method: "PATCH", body: body }).then(function (d) {
      var keep = B;
      B = d.bot;
      // Keep the editor's own objects (the server may have dropped bad rows).
      if (dirty) { B.flow = keep.flow; B.commands = keep.commands; }
      setSaveState("Saved");
      renderStatus();
    }, function (e) {
      setSaveState("Not saved");
      H.toast(e.message);
    });
    saving = p.then(function () { saving = null; });
    return p;
  }
  function setSaveState(t) {
    var s = $("bb-save");
    if (!s) return;
    s.textContent = t;
    s.className = "bb-save" + (t === "Saved" ? " ok" : t === "Not saved" ? " bad" : "");
  }

  function viewBuilder(id) {
    var m = H.main();
    m.innerHTML = '<div class="empty-line">Loading…</div>';
    H.api("/dev/v1/bots/" + id).then(function (d) {
      B = d.bot;
      dirty = false;
      if (!B.flow) B.flow = { start: [], commands: [], fallback: [] };
      renderBuilder();
    }, function (e) {
      m.innerHTML = '<div class="empty-line">' + esc(e.message) + ' · <a href="/bots">Your bots</a></div>';
    });
  }

  function renderBuilder() {
    var m = H.main();
    m.innerHTML =
      '<div class="bb-top">' +
      '<a class="bb-back" href="/bots">' + sf("chevronLeft") + "Bots</a>" +
      '<div class="bb-top-id">' + avatarHtml(B, "sm") + "<div><strong id='bb-title'>" + esc(B.name) + "</strong>" +
      "<span>@" + esc(B.username) + "</span></div></div>" +
      '<span id="bb-statuspill"></span>' +
      '<span class="bb-save ok" id="bb-save">Saved</span>' +
      "</div>" +
      '<div class="bb-tabs" role="tablist">' +
      tabBtn("build", "Build", "hammer") + tabBtn("commands", "Commands", "list") +
      tabBtn("profile", "Profile", "personCropCircle") + tabBtn("publish", "Publish", "paperplane") +
      '<span class="bb-tab-ink" id="bb-ink"></span></div>' +
      '<div class="bb-split"><div class="bb-pane" id="bb-pane"></div>' +
      '<aside class="bb-phone-col"><div class="bb-phone" id="bb-phone"></div></aside></div>';
    hydrateAvatars(m);
    m.querySelectorAll(".bb-tab").forEach(function (b) {
      b.addEventListener("click", function () { setTab(b.getAttribute("data-tab")); });
    });
    renderStatus();
    setTab(tab, true);
    renderPhone();
  }
  function tabBtn(id, label, icon) {
    return '<button class="bb-tab" role="tab" data-tab="' + id + '">' + sf(icon) + label + "</button>";
  }
  function setTab(t, instant) {
    tab = t;
    var tabs = document.querySelectorAll(".bb-tab");
    var ink = $("bb-ink");
    tabs.forEach(function (b) {
      var on = b.getAttribute("data-tab") === t;
      b.classList.toggle("on", on);
      b.setAttribute("aria-selected", on ? "true" : "false");
      if (on && ink) {
        ink.style.transition = instant ? "none" : "";
        ink.style.width = b.offsetWidth + "px";
        ink.style.transform = "translateX(" + b.offsetLeft + "px)";
      }
    });
    var pane = $("bb-pane");
    pane.classList.remove("bb-pane-in");
    void pane.offsetWidth;
    pane.classList.add("bb-pane-in");
    pane.innerHTML = "";
    if (t === "build") renderBuild(pane);
    else if (t === "commands") renderCommands(pane);
    else if (t === "profile") renderProfile(pane);
    else renderPublish(pane);
  }
  function renderStatus() {
    var p = $("bb-statuspill");
    if (p) p.innerHTML = statusPill(B.status);
    var t = $("bb-title");
    if (t) t.textContent = B.name;
  }

  // ── Build ──
  function renderBuild(pane) {
    pane.appendChild(el("div", "bb-runon",
      '<div class="bb-label">Runs on</div>' +
      '<div class="bb-seg" id="bb-runtime">' +
      segBtn("flow", sf("list") + "Visual flow") + segBtn("js", sf("curlybraces") + "JavaScript") +
      segBtn("webhook", sf("serverRack") + "Your server") + "</div>" +
      '<p class="bb-hint" id="bb-runhint"></p>'));
    var body = el("div", "bb-runbody");
    pane.appendChild(body);
    function draw() {
      pane.querySelectorAll("#bb-runtime button").forEach(function (b) { b.classList.toggle("on", b.getAttribute("data-v") === B.runtime); });
      var L = B.limits || {};
      $("bb-runhint").innerHTML = B.runtime === "webhook"
        ? "Alline sends each message to your server. Answer inline or later with the Bot API."
        : B.runtime === "js"
          ? "Runs on Alline in a sandbox: " + (L.cpuMs || 300) + " ms of CPU, " + (L.memMb || 16) + " MB and " + (L.fetches || 3) + " fetch() calls per message on your plan."
          : "No code. Steps run in order, on Alline. Up to " + (L.fetches || 3) + " API calls per message on your plan.";
      body.innerHTML = "";
      body.classList.remove("bb-pane-in"); void body.offsetWidth; body.classList.add("bb-pane-in");
      if (B.runtime === "js") renderCode(body);
      else if (B.runtime === "webhook") renderWebhook(body);
      else renderFlow(body);
    }
    pane.querySelectorAll("#bb-runtime button").forEach(function (b) {
      b.addEventListener("click", function () {
        if (B.runtime === b.getAttribute("data-v")) return;
        patch({ runtime: b.getAttribute("data-v") });
        draw();
      });
    });
    draw();
  }
  function segBtn(v, label) { return '<button type="button" data-v="' + v + '">' + label + "</button>"; }

  function renderFlow(host) {
    host.appendChild(block("start", "On /start", "When someone opens the bot or sends /start.", "playFill", "green", B.flow.start));
    (B.commands || []).forEach(function (c) {
      var entry = B.flow.commands.filter(function (x) { return x.command === c.command; })[0];
      if (!entry) { entry = { command: c.command, steps: [] }; B.flow.commands.push(entry); }
      host.appendChild(block("cmd", "On /" + c.command, c.description || "When someone sends /" + c.command + ".", "bolt", "blue", entry.steps));
    });
    host.appendChild(block("fallback", "Anything else", "Any other message. Leave empty to stay quiet.", "bubbleLeft", "slate", B.flow.fallback));
    var more = el("button", "bb-addcmd", sf("plusCircle") + "Add a command");
    more.type = "button";
    more.addEventListener("click", function () { setTab("commands"); setTimeout(function () { var i = document.querySelector(".bb-cmd-new input"); if (i) i.focus(); }, 60); });
    host.appendChild(more);
  }

  /** One trigger with its steps. `steps` is edited in place. */
  function block(kind, title, sub, icon, hue, steps) {
    var b = el("section", "bb-block");
    b.innerHTML =
      '<header class="bb-block-head">' + H.tile(icon, hue) +
      "<div><h3>" + esc(title) + "</h3><p>" + esc(sub) + "</p></div></header>" +
      '<div class="bb-steps"></div>' +
      '<div class="bb-add"><button type="button" class="bb-add-btn">' + sf("plus") + "Add step</button>" +
      '<div class="bb-add-menu" hidden>' +
      '<button type="button" data-t="message">' + H.tile("bubbleLeft", "blue", "sm") + "<span><strong>Send a message</strong><small>Text, a picture, buttons</small></span></button>" +
      '<button type="button" data-t="api">' + H.tile("bolt", "amber", "sm") + "<span><strong>Call an API</strong><small>Fetch data to use in later steps</small></span></button>" +
      "</div></div>";
    var list = b.querySelector(".bb-steps");
    steps.forEach(function (s, i) { list.appendChild(stepCard(s, steps, list)); });
    var addBtn = b.querySelector(".bb-add-btn"), menu = b.querySelector(".bb-add-menu");
    addBtn.addEventListener("click", function (e) {
      e.stopPropagation();
      var open = menu.hidden;
      document.querySelectorAll(".bb-add-menu").forEach(function (x) { x.hidden = true; });
      menu.hidden = !open;
      if (open) { menu.classList.remove("pop"); void menu.offsetWidth; menu.classList.add("pop"); }
    });
    menu.querySelectorAll("button").forEach(function (x) {
      x.addEventListener("click", function () {
        menu.hidden = true;
        var s = x.getAttribute("data-t") === "api"
          ? { type: "api", method: "GET", url: "", headers: [], body: "", saveAs: nextVar(steps) }
          : { type: "message", text: "", image: null, buttons: [] };
        steps.push(s);
        var card = stepCard(s, steps, list);
        list.appendChild(card);
        growIn(card);
        patch({});
        var f = card.querySelector("textarea, input");
        if (f) setTimeout(function () { f.focus(); }, 40);
      });
    });
    return b;
  }
  document.addEventListener("click", function () {
    document.querySelectorAll(".bb-add-menu").forEach(function (x) { x.hidden = true; });
  });
  function nextVar(steps) {
    var n = 1;
    var used = {};
    allApiVars().forEach(function (v) { used[v] = 1; });
    while (used["data" + (n > 1 ? n : "")]) n++;
    return "data" + (n > 1 ? n : "");
  }
  function allApiVars() {
    var out = [];
    var each = function (list) { (list || []).forEach(function (s) { if (s.type === "api" && s.saveAs) out.push(s.saveAs); }); };
    each(B.flow.start); each(B.flow.fallback);
    (B.flow.commands || []).forEach(function (c) { each(c.steps); });
    return out;
  }

  function stepCard(s, steps, list) {
    var card = el("article", "bb-step bb-step-" + s.type);
    var head = el("div", "bb-step-head",
      (s.type === "api" ? H.tile("bolt", "amber", "sm") + "<strong>Call an API</strong>" : H.tile("bubbleLeft", "blue", "sm") + "<strong>Send a message</strong>") +
      '<span class="bb-step-tools">' +
      '<button type="button" class="bb-ic" data-a="up" aria-label="Move up">' + sf("chevronUp") + "</button>" +
      '<button type="button" class="bb-ic" data-a="down" aria-label="Move down">' + sf("chevronDown") + "</button>" +
      '<button type="button" class="bb-ic" data-a="del" aria-label="Delete step">' + sf("trash") + "</button></span>");
    card.appendChild(head);
    head.querySelectorAll(".bb-ic").forEach(function (b) {
      b.addEventListener("click", function () {
        var i = steps.indexOf(s);
        var a = b.getAttribute("data-a");
        if (a === "del") {
          steps.splice(i, 1);
          foldOut(card);
          patch({});
        } else {
          var j = a === "up" ? i - 1 : i + 1;
          if (j < 0 || j >= steps.length) return;
          steps.splice(i, 1);
          steps.splice(j, 0, s);
          var sib = list.children[j + (a === "down" ? 1 : 0)];
          var first = card.getBoundingClientRect().top;
          list.insertBefore(card, a === "down" ? (sib ? sib.nextSibling : null) : list.children[j]);
          // FLIP: slide from where it was.
          var dy = first - card.getBoundingClientRect().top;
          if (!reduceMotion && dy) {
            card.style.transition = "none";
            card.style.transform = "translateY(" + dy + "px)";
            requestAnimationFrame(function () { card.style.transition = ""; card.style.transform = ""; });
          }
          patch({});
        }
      });
    });
    if (s.type === "api") apiBody(card, s); else messageBody(card, s);
    return card;
  }

  function varChips(target) {
    var vars = ["user.name", "user.username", "text", "args"].concat(allApiVars().map(function (v) { return v + ".data"; }));
    var row = el("div", "bb-chips");
    vars.forEach(function (v) {
      var c = el("button", "bb-chip", "{{" + esc(v) + "}}");
      c.type = "button";
      c.title = "Insert";
      c.addEventListener("click", function () {
        var t = target();
        var at = t.selectionStart != null ? t.selectionStart : t.value.length;
        t.value = t.value.slice(0, at) + "{{" + v + "}}" + t.value.slice(t.selectionEnd || at);
        t.dispatchEvent(new Event("input"));
        t.focus();
      });
      row.appendChild(c);
    });
    return row;
  }

  function messageBody(card, s) {
    var ta = el("textarea", "bb-ta");
    ta.rows = 2;
    ta.maxLength = 4000;
    ta.placeholder = "Hi {{user.name}}! 👋";
    ta.value = s.text || "";
    autosize(ta);
    ta.addEventListener("input", function () { s.text = ta.value; autosize(ta); patch({}); });
    card.appendChild(ta);
    card.appendChild(varChips(function () { return ta; }));

    var media = el("div", "bb-media");
    function drawMedia() {
      media.innerHTML = "";
      if (s.image && s.image.url) {
        var fig = el("div", "bb-thumb");
        var img = new Image();
        img.alt = "";
        if (s.image._preview) img.src = s.image._preview; else authedImg(img, s.image.url);
        fig.appendChild(img);
        var x = el("button", "bb-thumb-x", sf("xmark"));
        x.type = "button";
        x.setAttribute("aria-label", "Remove picture");
        x.addEventListener("click", function () { s.image = null; drawMedia(); patch({}); });
        fig.appendChild(x);
        media.appendChild(fig);
        growIn(fig);
      } else {
        var add = el("button", "bb-mini", sf("photo") + "Picture");
        add.type = "button";
        add.addEventListener("click", function () {
          pickImage().then(function (f) {
            if (!f) return;
            add.disabled = true;
            add.innerHTML = sf("arrowClockwise") + "Uploading…";
            upload(f).then(function (u) {
              s.image = { url: u.url, dim: u.dim, _preview: u.preview };
              drawMedia();
              patch({});
            }, function (e) { H.toast(e.message); drawMedia(); });
          });
        });
        media.appendChild(add);
      }
    }
    drawMedia();

    var btns = el("div", "bb-btns");
    var addB = el("button", "bb-mini", sf("plus") + "Button");
    addB.type = "button";
    function drawButtons() {
      btns.innerHTML = "";
      (s.buttons || []).forEach(function (b, i) {
        var row = el("div", "bb-btnrow");
        var label = el("input", "bb-in");
        label.placeholder = "Button text";
        label.maxLength = 40;
        label.value = b.label || "";
        label.addEventListener("input", function () { b.label = label.value; patch({}); });
        var sel = el("select", "bb-in bb-sel");
        commandOptions(b.command).forEach(function (o) { sel.appendChild(o); });
        sel.addEventListener("change", function () { b.command = sel.value; patch({}); });
        var del = el("button", "bb-ic", sf("xmark"));
        del.type = "button";
        del.setAttribute("aria-label", "Remove button");
        del.addEventListener("click", function () { s.buttons.splice(i, 1); foldOut(row, drawButtons); patch({}); });
        row.appendChild(label);
        row.appendChild(el("span", "bb-runs", "runs"));
        row.appendChild(sel);
        row.appendChild(del);
        btns.appendChild(row);
      });
      addB.hidden = (s.buttons || []).length >= 12;
    }
    addB.addEventListener("click", function () {
      if (!s.buttons) s.buttons = [];
      var first = (B.commands || [])[0];
      s.buttons.push({ label: "", command: first ? "/" + first.command : "/start" });
      drawButtons();
      var last = btns.lastChild;
      if (last) { growIn(last); last.querySelector("input").focus(); }
      patch({});
    });
    drawButtons();

    var tools = el("div", "bb-steptools");
    tools.appendChild(media);
    tools.appendChild(addB);
    card.appendChild(btns);
    card.appendChild(tools);
  }
  function commandOptions(current) {
    var list = [{ command: "start" }].concat(B.commands || []);
    var out = list.map(function (c) {
      var o = document.createElement("option");
      o.value = "/" + c.command;
      o.textContent = "/" + c.command;
      if (o.value === current) o.selected = true;
      return o;
    });
    if (current && !list.some(function (c) { return "/" + c.command === current; })) {
      var o = document.createElement("option");
      o.value = current; o.textContent = current + " (removed)"; o.selected = true;
      out.push(o);
    }
    return out;
  }

  function apiBody(card, s) {
    var row = el("div", "bb-apirow");
    var method = el("select", "bb-in bb-method");
    ["GET", "POST", "PUT", "PATCH", "DELETE"].forEach(function (m) {
      var o = document.createElement("option"); o.value = m; o.textContent = m; if (s.method === m) o.selected = true; method.appendChild(o);
    });
    var url = el("input", "bb-in bb-url");
    url.placeholder = "https://api.example.com/weather?city={{args}}";
    url.value = s.url || "";
    url.spellcheck = false;
    row.appendChild(method);
    row.appendChild(url);
    card.appendChild(row);
    card.appendChild(varChips(function () { return url; }));

    var body = el("textarea", "bb-ta bb-mono");
    body.rows = 3;
    body.placeholder = '{ "city": "{{args}}" }';
    body.value = s.body || "";
    var bodyWrap = el("div", "bb-apibody");
    bodyWrap.appendChild(el("div", "bb-label", "Body"));
    bodyWrap.appendChild(body);
    function syncBody() { bodyWrap.hidden = s.method === "GET" || s.method === "DELETE"; }
    syncBody();
    card.appendChild(bodyWrap);

    var hdrs = el("div", "bb-hdrs");
    function drawHeaders() {
      hdrs.innerHTML = "";
      (s.headers || []).forEach(function (h, i) {
        var r = el("div", "bb-hdr");
        var k = el("input", "bb-in bb-mono"); k.placeholder = "Header"; k.value = h.key || "";
        var v = el("input", "bb-in bb-mono"); v.placeholder = "Value"; v.value = h.value || "";
        k.addEventListener("input", function () { h.key = k.value; patch({}); });
        v.addEventListener("input", function () { h.value = v.value; patch({}); });
        var x = el("button", "bb-ic", sf("xmark")); x.type = "button"; x.setAttribute("aria-label", "Remove header");
        x.addEventListener("click", function () { s.headers.splice(i, 1); foldOut(r, drawHeaders); patch({}); });
        r.appendChild(k); r.appendChild(v); r.appendChild(x);
        hdrs.appendChild(r);
      });
    }
    drawHeaders();
    card.appendChild(hdrs);

    var foot = el("div", "bb-steptools");
    var addH = el("button", "bb-mini", sf("plus") + "Header");
    addH.type = "button";
    addH.addEventListener("click", function () {
      if (!s.headers) s.headers = [];
      s.headers.push({ key: "", value: "" });
      drawHeaders();
      growIn(hdrs.lastChild);
      hdrs.lastChild.querySelector("input").focus();
      patch({});
    });
    var save = el("label", "bb-saveas", "Save the answer as <input class='bb-in bb-mono' maxlength='32' spellcheck='false'>");
    var saveIn = save.querySelector("input");
    saveIn.value = s.saveAs || "data";
    saveIn.addEventListener("input", function () { s.saveAs = saveIn.value.replace(/[^A-Za-z0-9_]/g, ""); patch({}); });
    foot.appendChild(addH);
    foot.appendChild(save);
    card.appendChild(foot);
    card.appendChild(el("p", "bb-hint", "Use it later as <code>{{" + esc(s.saveAs || "data") + ".data.field}}</code>. <code>.ok</code> and <code>.status</code> tell you how the call went."));

    method.addEventListener("change", function () { s.method = method.value; syncBody(); patch({}); });
    url.addEventListener("input", function () { s.url = url.value; patch({}); });
    body.addEventListener("input", function () { s.body = body.value; patch({}); });
  }

  function autosize(ta) {
    requestAnimationFrame(function () { ta.style.height = "auto"; ta.style.height = Math.min(320, ta.scrollHeight + 2) + "px"; });
  }

  function renderCode(host) {
    var wrap = el("div", "bb-code");
    wrap.innerHTML =
      '<div class="bb-code-head"><span>' + sf("curlybraces") + 'bot.js</span><span class="bb-code-api">' +
      "<code>bot.start(fn)</code> <code>bot.command(name, fn)</code> <code>bot.on(\"message\", fn)</code> " +
      "<code>ctx.reply(text, { buttons, image })</code> <code>ctx.memory</code> <code>await fetch(url)</code></span></div>";
    var ta = el("textarea", "bb-editor");
    ta.spellcheck = false;
    ta.value = B.code || "";
    ta.setAttribute("aria-label", "Bot code");
    ta.addEventListener("input", function () { B.code = ta.value; patch({}); });
    ta.addEventListener("keydown", function (e) {
      if (e.key === "Tab" && !e.shiftKey) {
        e.preventDefault();
        var a = ta.selectionStart;
        ta.value = ta.value.slice(0, a) + "  " + ta.value.slice(ta.selectionEnd);
        ta.selectionStart = ta.selectionEnd = a + 2;
        B.code = ta.value; patch({});
      }
    });
    wrap.appendChild(ta);
    host.appendChild(wrap);
    host.appendChild(el("p", "bb-hint", "<code>ctx.memory</code> is saved per person (up to 16 KB). <code>console.log</code> shows in Publish → Activity. Try it in the preview →"));
  }

  function renderWebhook(host) {
    var w = el("div", "bb-hook");
    w.innerHTML =
      '<label class="bb-field"><span>Your server</span><input class="bb-in" id="bb-hookurl" placeholder="https://example.com/alline-bot" spellcheck="false"></label>' +
      '<div class="bb-kv"><div><div class="bb-label">Signing secret</div><code class="bb-secret" id="bb-secret"></code></div>' +
      '<button type="button" class="btn ghost small" id="bb-copysecret">' + sf("copy") + "Copy</button></div>" +
      '<div class="bb-kv"><div><div class="bb-label">Bot API token</div><p class="bb-hint" id="bb-tokhint"></p></div>' +
      '<button type="button" class="btn ghost small" id="bb-token">' + sf("key") + "</button></div>" +
      '<div class="bb-label">Each message arrives as</div>' +
      '<pre class="bb-pre">POST your-server\nX-Alline-Signature: sha256=HMAC(secret, body)\n\n{ "bot": "' + esc(B.username) + '", "type": "command",\n  "user": { "username": "ann", "name": "Ann" },\n  "text": "/load paris", "command": "/load", "args": "paris" }</pre>' +
      '<div class="bb-label">Answer right away…</div>' +
      '<pre class="bb-pre">200 OK\n{ "reply": { "text": "Sunny, 21°", "buttons": [{ "label": "Again", "command": "/load" }] } }</pre>' +
      '<div class="bb-label">…or any time later</div>' +
      '<pre class="bb-pre">curl -X POST https://allinechat.com/bot/v1/sendMessage \\\n  -H "Authorization: Bot $TOKEN" -H "Content-Type: application/json" \\\n  -d \'{ "to": "ann", "text": "Your order shipped 📦" }\'</pre>';
    host.appendChild(w);
    var url = $("bb-hookurl");
    url.value = B.webhookUrl || "";
    url.addEventListener("input", function () { patch({ webhookUrl: url.value.trim() }); });
    $("bb-secret").textContent = B.webhookSecret || "";
    $("bb-copysecret").addEventListener("click", function () {
      navigator.clipboard.writeText(B.webhookSecret || "").then(function () { H.toast("Secret copied"); });
    });
    function drawTok() {
      $("bb-tokhint").textContent = B.hasToken ? "A token exists. Making a new one stops the old one." : "Needed only to send messages from your server.";
      $("bb-token").innerHTML = sf("key") + (B.hasToken ? "New token" : "Create token");
    }
    drawTok();
    $("bb-token").addEventListener("click", function () {
      H.api("/dev/v1/bots/" + B.id + "/token", { method: "POST" }).then(function (d) {
        B.hasToken = true;
        drawTok();
        return DevConsole.dialog({
          title: "Your bot token", icon: "key", hue: "amber",
          body: "Copy it now. It won't be shown again.<br><code class='bb-secret'>" + esc(d.token) + "</code>",
          confirm: "Copy token", cancel: "Done",
        }).then(function (ok) { if (ok) navigator.clipboard.writeText(d.token).then(function () { H.toast("Token copied"); }); });
      }, function (e) { H.toast(e.message); });
    });
  }

  // ── Commands ──
  function renderCommands(pane) {
    pane.appendChild(el("p", "bb-hint", "Commands show up when people tap the menu button in the chat. Buttons in your messages run them too."));
    var list = el("div", "bb-cmds");
    pane.appendChild(list);
    function fixed(cmd, desc) {
      return el("div", "bb-cmd fixed", '<code>/' + cmd + "</code><span>" + desc + '</span><span class="bb-lock">' + sf("lockFill") + "Built in</span>");
    }
    function draw() {
      list.innerHTML = "";
      list.appendChild(fixed("start", "Starts the bot"));
      (B.commands || []).forEach(function (c, i) {
        var row = el("div", "bb-cmd");
        var name = el("input", "bb-in bb-mono");
        name.value = "/" + c.command;
        name.maxLength = 33;
        name.spellcheck = false;
        var desc = el("input", "bb-in");
        desc.value = c.description || "";
        desc.placeholder = "What it does";
        desc.maxLength = 120;
        var old = c.command;
        name.addEventListener("input", function () {
          var v = name.value.toLowerCase().replace(/^\/?/, "").replace(/[^a-z0-9_]/g, "").slice(0, 32);
          name.value = "/" + v;
          var ok = v && ["start", "block", "help"].indexOf(v) < 0 && !(B.commands || []).some(function (x, j) { return j !== i && x.command === v; });
          name.classList.toggle("bad", !ok);
          if (!ok) return;
          // Keep the command's steps and any buttons that run it.
          B.flow.commands.forEach(function (fc) { if (fc.command === old) fc.command = v; });
          rewriteButtons("/" + old, "/" + v);
          c.command = v; old = v;
          patch({});
        });
        desc.addEventListener("input", function () { c.description = desc.value; patch({}); });
        var del = el("button", "bb-ic", sf("trash"));
        del.type = "button";
        del.setAttribute("aria-label", "Delete command");
        del.addEventListener("click", function () {
          B.commands.splice(B.commands.indexOf(c), 1);
          B.flow.commands = B.flow.commands.filter(function (fc) { return fc.command !== c.command; });
          foldOut(row);
          patch({});
        });
        row.appendChild(name); row.appendChild(desc); row.appendChild(del);
        list.appendChild(row);
      });
      list.appendChild(fixed("block", "Blocks the bot"));
      var nw = el("div", "bb-cmd bb-cmd-new");
      var inp = el("input", "bb-in bb-mono");
      inp.placeholder = "/weather";
      inp.maxLength = 33;
      inp.spellcheck = false;
      var add = el("button", "btn small", sf("plus") + "Add");
      add.type = "button";
      function go() {
        var v = inp.value.toLowerCase().replace(/^\/?/, "").replace(/[^a-z0-9_]/g, "").slice(0, 32);
        if (!v) return;
        if (["start", "block", "help"].indexOf(v) >= 0 || (B.commands || []).some(function (x) { return x.command === v; })) {
          H.toast("/" + v + " already exists");
          return;
        }
        if (!B.commands) B.commands = [];
        if (B.commands.length >= 30) { H.toast("Up to 30 commands"); return; }
        B.commands.push({ command: v, description: "" });
        B.flow.commands.push({ command: v, steps: [] });
        patch({});
        draw();
        var rows = list.querySelectorAll(".bb-cmd:not(.fixed):not(.bb-cmd-new)");
        var r = rows[rows.length - 1];
        if (r) { growIn(r); r.querySelectorAll("input")[1].focus(); }
      }
      add.addEventListener("click", go);
      inp.addEventListener("keydown", function (e) { if (e.key === "Enter") go(); });
      nw.appendChild(inp); nw.appendChild(add);
      list.appendChild(nw);
    }
    draw();
    renderPhone();
  }
  function rewriteButtons(from, to) {
    var each = function (steps) {
      (steps || []).forEach(function (s) { (s.buttons || []).forEach(function (b) { if (b.command === from) b.command = to; }); });
    };
    each(B.flow.start); each(B.flow.fallback);
    B.flow.commands.forEach(function (c) { each(c.steps); });
  }

  // ── Profile ──
  function renderProfile(pane) {
    var p = el("div", "bb-profile");
    p.innerHTML =
      '<div class="bb-prof-ava">' + avatarHtml(B, "xl") +
      '<button type="button" class="btn ghost small" id="bb-avabtn">' + sf("photo") + (B.avatar ? "Change picture" : "Add picture") + "</button>" +
      (B.avatar ? '<button type="button" class="btn quiet small" id="bb-avadel">Remove</button>' : "") + "</div>" +
      '<label class="bb-field"><span>Name</span><input class="bb-in" id="bp-name" maxlength="64"></label>' +
      '<label class="bb-field"><span>Username</span><input class="bb-in" value="@' + esc(B.username) + '" disabled></label>' +
      '<label class="bb-field"><span>About</span><input class="bb-in" id="bp-about" maxlength="120" placeholder="Forecasts for any city"><small>One line, under the name.</small></label>' +
      '<label class="bb-field"><span>Description</span><textarea class="bb-ta" id="bp-desc" maxlength="600" rows="4" placeholder="What can this bot do? People see this before they tap Start."></textarea></label>';
    pane.appendChild(p);
    hydrateAvatars(p);
    var name = $("bp-name"), about = $("bp-about"), desc = $("bp-desc");
    name.value = B.name || ""; about.value = B.about || ""; desc.value = B.description || "";
    name.addEventListener("input", function () { if (name.value.trim()) { patch({ name: name.value.trim() }); renderStatus(); renderPhone(); } });
    about.addEventListener("input", function () { patch({ about: about.value }); renderPhone(); });
    desc.addEventListener("input", function () { patch({ description: desc.value }); renderPhone(); });
    $("bb-avabtn").addEventListener("click", function () {
      pickImage().then(function (f) {
        if (!f) return;
        upload(f).then(function (u) {
          imgCache["https://allinechat.com" + u.url] = u.preview;
          patch({ avatar: u.url });
          setTab("profile", true);
          document.querySelectorAll(".bb-top .bb-ava").forEach(function (a) { a.setAttribute("data-ava", u.url); });
          hydrateAvatars(document.querySelector(".bb-top"));
          renderPhone();
        }, function (e) { H.toast(e.message); });
      });
    });
    var del = $("bb-avadel");
    if (del) del.addEventListener("click", function () { patch({ avatar: "" }); setTab("profile", true); renderPhone(); });
    renderPhone();
  }

  // ── Publish ──
  function renderPublish(pane) {
    var s = B.status;
    var msg = {
      draft: ["Only you can use it", "Chat with @" + esc(B.username) + " in Alline to test it. When it's ready, send it for review: Alline checks every bot before anyone else can use it."],
      in_review: ["Alline is reviewing it", "You'll hear back in your Inbox. You can keep testing; edits you make now go into the next review."],
      approved: ["It's live", "Anyone can find @" + esc(B.username) + ". Your edits are a new draft only you see, until you send them for review."],
      rejected: ["Changes needed", esc(B.statusNote || "Alline asked for changes.") + " Edit it, then send it again."],
    }[s] || ["", ""];
    var box = el("div", "bb-publish");
    box.innerHTML =
      '<div class="bb-pubcard s-' + s + '">' + statusPill(s) + "<h2>" + msg[0] + "</h2><p>" + msg[1] + "</p>" +
      '<div class="bb-pubact">' +
      (s === "in_review"
        ? '<button type="button" class="btn ghost" id="bb-withdraw">Withdraw</button>'
        : '<button type="button" class="btn big" id="bb-submit">' + sf("paperplane") + (B.live ? "Send update for review" : "Send for review") + "</button>") +
      '<a class="btn ghost" href="https://allinechat.com/?chat=' + esc(B.username) + '" target="_blank" rel="noopener">' + sf("bubbles") + "Open in Alline</a>" +
      "</div></div>" +
      '<h3 class="bb-h3">Activity</h3><div class="bb-log" id="bb-log"><div class="empty-line">Loading…</div></div>' +
      '<div class="bb-danger"><div><strong>Delete this bot</strong><p>Its chats stay, but it stops answering and @' + esc(B.username) + " is gone.</p></div>" +
      '<button type="button" class="btn danger" id="bb-delete">' + sf("trash") + "Delete</button></div>";
    pane.appendChild(box);
    var sub = $("bb-submit");
    if (sub) sub.addEventListener("click", function () {
      sub.disabled = true;
      flush().then(function () {
        return H.api("/dev/v1/bots/" + B.id + "/submit", { method: "POST" });
      }).then(function (d) {
        B = d.bot;
        renderStatus();
        H.toast("Sent for review");
        setTab("publish", true);
      }, function (e) { H.toast(e.message); sub.disabled = false; });
    });
    var wd = $("bb-withdraw");
    if (wd) wd.addEventListener("click", function () {
      H.api("/dev/v1/bots/" + B.id + "/withdraw", { method: "POST" }).then(function (d) { B = d.bot; renderStatus(); setTab("publish", true); });
    });
    $("bb-delete").addEventListener("click", function () {
      DevConsole.dialog({
        title: "Delete @" + B.username + "?", tone: "danger", match: B.username,
        body: "It stops answering for good. This can't be undone.", confirm: "Delete bot",
      }).then(function (ok) {
        if (!ok) return;
        H.api("/dev/v1/bots/" + B.id, { method: "DELETE" }).then(function () { H.toast("Bot deleted"); H.go("/bots"); });
      });
    });
    H.api("/dev/v1/bots/" + B.id + "/log").then(function (d) {
      var log = $("bb-log");
      if (!log) return;
      var rows = d.log || [];
      log.innerHTML = rows.length ? rows.map(function (r) {
        return '<div class="bb-logrow k-' + r.kind + '"><span class="bb-logk">' +
          ({ in: "In", out: "Out", error: "Error", log: "Log" })[r.kind] + "</span><span>" + esc(r.text) +
          '</span><time>' + new Date(r.at).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" }) + "</time></div>";
      }).join("") : '<div class="empty-line">Nothing yet. Messages to your bot show up here.</div>';
    });
  }

  // ── the live preview ──
  var chat = [];            // { from: "me"|"bot", text, buttons, image }
  function renderPhone() {
    var ph = $("bb-phone");
    if (!ph || !B) return;
    ph.innerHTML =
      '<div class="bp-head">' + avatarHtml(B, "sm") + '<div class="bp-id"><strong>' + esc(B.name) + '</strong><span>bot</span></div>' +
      '<button type="button" class="bp-reset" title="Start over" aria-label="Start over">' + sf("arrowClockwise") + "</button></div>" +
      '<div class="bp-body" id="bp-body"></div>' +
      '<div class="bp-sheet" id="bp-sheet" hidden></div>' +
      '<div class="bp-bar" id="bp-bar"></div>';
    hydrateAvatars(ph);
    ph.querySelector(".bp-reset").addEventListener("click", function () { chat = []; renderPhone(); });
    drawBody();
    drawBar();
  }
  function drawBody() {
    var body = $("bp-body");
    if (!body) return;
    body.innerHTML = "";
    if (!chat.length) {
      var e = el("div", "bp-intro",
        avatarHtml(B, "lg") + "<strong>" + esc(B.name) + "</strong>" +
        (B.about ? "<span>" + esc(B.about) + "</span>" : "") +
        (B.description ? "<p>" + esc(B.description) + "</p>" : "<p class='muted'>Add a description in Profile.</p>") +
        '<div class="bp-note">' + sf("lockFill") + "Chats with bots aren't end-to-end encrypted.</div>");
      body.appendChild(e);
      hydrateAvatars(e);
      return;
    }
    chat.forEach(function (m) { body.appendChild(bubble(m, false)); });
    body.scrollTop = body.scrollHeight;
  }
  function bubble(m, animate) {
    var row = el("div", "bp-row " + (m.from === "me" ? "me" : "bot"));
    var b = el("div", "bp-bubble");
    if (m.image && m.image.url) {
      var img = new Image();
      img.alt = "";
      img.className = "bp-img";
      if (m.image._preview) img.src = m.image._preview; else authedImg(img, m.image.url);
      b.appendChild(img);
      b.classList.add("has-img");
    }
    if (m.text) b.appendChild(el("div", "bp-text", esc(m.text).replace(/\n/g, "<br>")));
    row.appendChild(b);
    if (m.buttons && m.buttons.length) {
      var bs = el("div", "bp-btns");
      m.buttons.forEach(function (x) {
        var k = el("button", "bp-btn", esc(x.label));
        k.type = "button";
        k.addEventListener("click", function () { send(x.command); });
        bs.appendChild(k);
      });
      row.appendChild(bs);
    }
    if (animate) growIn(row);
    return row;
  }
  function drawBar() {
    var bar = $("bp-bar");
    if (!bar) return;
    bar.innerHTML = "";
    if (!chat.length) {
      var st = el("button", "bp-start", "Start");
      st.type = "button";
      st.addEventListener("click", function () { send("/start"); });
      bar.appendChild(st);
      return;
    }
    var menu = el("button", "bp-menu", sf("line3Horizontal"));
    menu.type = "button";
    menu.setAttribute("aria-label", "Commands");
    menu.addEventListener("click", toggleSheet);
    var inp = el("input", "bp-input");
    inp.placeholder = "Message";
    var go = el("button", "bp-send", sf("arrowUp"));
    go.type = "button";
    go.setAttribute("aria-label", "Send");
    function fire() { var v = inp.value.trim(); if (!v) return; inp.value = ""; send(v); }
    go.addEventListener("click", fire);
    inp.addEventListener("keydown", function (e) { if (e.key === "Enter") fire(); });
    bar.appendChild(menu); bar.appendChild(inp); bar.appendChild(go);
  }
  function toggleSheet() {
    var sh = $("bp-sheet");
    if (!sh) return;
    if (!sh.hidden) { closeSheet(); return; }
    var cmds = [{ command: "start", description: "Start the bot" }].concat(B.commands || []).concat([{ command: "block", description: "Block this bot" }]);
    sh.innerHTML = cmds.map(function (c, i) {
      return '<button type="button" class="bp-cmd" style="--i:' + i + '" data-c="/' + esc(c.command) + '"><code>/' + esc(c.command) + "</code><span>" + esc(c.description || "") + "</span></button>";
    }).join("");
    sh.hidden = false;
    sh.classList.remove("open"); void sh.offsetWidth; sh.classList.add("open");
    $("bp-bar").querySelector(".bp-menu").classList.add("on");
    sh.querySelectorAll(".bp-cmd").forEach(function (b) {
      b.addEventListener("click", function () { closeSheet(); send(b.getAttribute("data-c")); });
    });
  }
  function closeSheet() {
    var sh = $("bp-sheet");
    if (!sh || sh.hidden) return;
    sh.classList.remove("open");
    var mb = $("bp-bar") && $("bp-bar").querySelector(".bp-menu");
    if (mb) mb.classList.remove("on");
    setTimeout(function () { sh.hidden = true; }, reduceMotion ? 0 : 180);
  }

  var busy = false;
  function send(text) {
    if (busy) return;
    var first = !chat.length;
    chat.push({ from: "me", text: text });
    if (first) { drawBody(); drawBar(); }
    else $("bp-body").appendChild(bubble(chat[chat.length - 1], true));
    var body = $("bp-body");
    var typing = el("div", "bp-row bot bp-typing", '<div class="bp-bubble"><i></i><i></i><i></i></div>');
    body.appendChild(typing);
    growIn(typing);
    body.scrollTop = body.scrollHeight;
    busy = true;
    var started = Date.now();
    flush().then(function () {
      return H.api("/dev/v1/bots/" + B.id + "/simulate", { method: "POST", body: { text: text } });
    }).then(function (d) {
      // Let the dots breathe for a beat: replies that land in 30 ms feel fake.
      var wait = Math.max(0, 420 - (Date.now() - started));
      setTimeout(function () {
        typing.remove();
        var list = d.replies || [];
        if (d.note) list = [{ text: d.note, buttons: [] }];
        if (!list.length && !d.error) list = [{ text: "(no reply)", buttons: [], _muted: true }];
        list.forEach(function (r, i) {
          setTimeout(function () {
            var m = { from: "bot", text: r.text, buttons: r.buttons || [], image: r.image };
            chat.push(m);
            var node = bubble(m, true);
            if (r._muted) node.classList.add("muted");
            body.appendChild(node);
            body.scrollTop = body.scrollHeight;
          }, i * 160);
        });
        if (d.error) {
          var er = el("div", "bp-error", sf("warning") + esc(d.error.split("\n")[0]));
          body.appendChild(er);
          growIn(er);
          body.scrollTop = body.scrollHeight;
        }
        busy = false;
      }, wait);
    }, function (e) {
      typing.remove();
      var er = el("div", "bp-error", sf("warning") + esc(e.message));
      body.appendChild(er);
      busy = false;
    });
  }

  // ─── "New project": what are you making? ────────────────────────────────
  function newProject() {
    var opener = document.activeElement;
    var back = el("div", "np-back");
    back.innerHTML =
      '<div class="np" role="dialog" aria-modal="true" aria-labelledby="np-t">' +
      '<h2 id="np-t">What are you making?</h2>' +
      '<div class="np-list">' +
      choice("/create/bot", "bubbles", "teal", "Bot", "A chat bot people talk to in Alline. Visual, JavaScript, or your own server.") +
      choice("/create/mini-app", "stack3d", "blue", "Mini App", "An app that opens inside Alline, built with the Mini App SDK.") +
      choice("/platform/projects", "serverRack", "orange", "API project", "Keys for Alline APIs, for an app of your own.") +
      "</div>" +
      '<button type="button" class="np-close">Cancel</button></div>';
    function choice(href, icon, hue, title, sub) {
      return '<a class="np-item" href="' + href + '">' + H.tile(icon, hue) +
        "<span><strong>" + title + "</strong><small>" + sub + "</small></span>" + sf("chevronRight") + "</a>";
    }
    document.body.appendChild(back);
    requestAnimationFrame(function () { back.classList.add("on"); });
    function close() {
      back.classList.remove("on");
      document.removeEventListener("keydown", onKey, true);
      setTimeout(function () { back.remove(); }, reduceMotion ? 0 : 180);
      if (opener && opener.focus && document.contains(opener)) opener.focus();
    }
    function onKey(e) { if (e.key === "Escape") close(); }
    document.addEventListener("keydown", onKey, true);
    back.addEventListener("mousedown", function (e) { if (e.target === back) close(); });
    back.querySelector(".np-close").addEventListener("click", close);
    back.querySelectorAll(".np-item").forEach(function (a) { a.addEventListener("click", close); });
    var first = back.querySelector(".np-item");
    if (first) first.focus();
  }

  window.DevBots = {
    init: function (helpers) { H = helpers; },
    newProject: newProject,
    viewList: viewList,
    viewCreate: viewCreate,
    viewBuilder: viewBuilder,
    leave: function () { if (dirty) flush(); },
  };
})();
