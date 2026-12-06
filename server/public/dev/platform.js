/**
 * Alline Dev console — the Alline APIs section.
 *
 * This is the developer-facing half of platform.ts: create a project, get the
 * two keys, switch services on and off, watch usage against the plan, and read
 * the reference. It is deliberately its own file and its own nav group —
 * Alline APIs is a separate product from Mini Apps and shares nothing with it
 * but the console shell.
 *
 * The one thing this UI must get right is the secret key. The server returns it
 * exactly once and cannot return it again, so the screen that shows it has to
 * make that unmistakable — not a line of small print under a field the user has
 * already scrolled past.
 */
(function () {
  "use strict";

  var H = null;                 // helpers handed over by dev.js
  var cache = { projects: null, plan: null };

  function esc(v) { return H.esc(v); }
  function bytes(n) {
    if (!n) return "0 B";
    var u = ["B", "KB", "MB", "GB", "TB"], i = Math.floor(Math.log(n) / Math.log(1024));
    return (n / Math.pow(1024, Math.min(i, 4))).toFixed(i ? 1 : 0) + " " + u[Math.min(i, 4)];
  }
  function num(n) { return (n || 0).toLocaleString("en-US"); }
  function ago(ts) {
    if (!ts) return "never";
    var s = Math.floor((Date.now() - ts) / 1000);
    if (s < 60) return "just now";
    if (s < 3600) return Math.floor(s / 60) + "m ago";
    if (s < 86400) return Math.floor(s / 3600) + "h ago";
    return Math.floor(s / 86400) + "d ago";
  }

  var SERVICES = [
    ["auth", "Auth", "Sign your users in and mint the tokens your client holds. Always on — nothing else works without it."],
    ["users", "Users", "Profiles: display name, avatar, email and your own metadata."],
    ["messages", "Messages", "Conversations, message history and realtime delivery."],
    ["storage", "Storage", "Files and images, private to a user or public behind an unguessable URL."],
    ["database", "Database", "A document store scoped to your project, owner-only by default."],
    ["notifications", "Notifications", "Send to one user or many. Delivered live; offline recipients are reported, not dropped."],
  ];

  // Only services that actually hold data can be self-hosted. Offering the
  // choice on a stateless service would be a knob that does nothing.
  var HOSTABLE = { messages: 1, storage: 1, database: 1 };

  // SF Symbols (sficons.js). The ones that are also nav destinations come from
  // DevConsole.IC, so a service and its nav entry can never drift apart.
  function sf(name) { return window.SF ? window.SF.icon(name) : ""; }
  var CIC = (window.DevConsole && window.DevConsole.IC) || {};
  var SVC_IC = {
    auth: sf("lock"),
    users: sf("person2"),
    messages: CIC.messages,
    storage: sf("folder"),
    database: sf("database"),
    notifications: sf("bell"),
    _: CIC.apiref || "",
  };
  // Each service's hue — the same one it wears on the front page.
  var SVC_TINT = { auth: "blue", users: "sky", messages: "teal", storage: "amber", database: "orange", notifications: "coral" };
  function svcClass(id) { return "pl-api-ic t-" + (SVC_TINT[id] || "slate"); }

  // ── Projects list ────────────────────────────────────────────────────────
  async function viewProjects() {
    var host = H.main();
    host.innerHTML =
      '<div class="pl-top">' +
        '<div class="view-head"><h1>Alline APIs</h1>' +
          "<p>Backend services for <strong>your</strong> app — auth, users, messaging, storage, a database and " +
          "notifications. Pick a service, take the key, call it from any language.</p></div>" +
        '<button class="btn pl-create" id="pl-create">' +
          sf("plus") +
          "<span>Create API</span></button>" +
      "</div>" +
      '<div class="pl-load">Loading…</div>';
    host.querySelector("#pl-create").onclick = openCreate;

    var d, a;
    try {
      var both = await Promise.all([
        H.api("/dev/v1/platform/apis"),
        H.api("/dev/v1/platform/projects"),
      ]);
      a = both[0]; d = both[1];
    } catch (e) {
      host.querySelector(".pl-load").innerHTML = '<div class="empty-line">' + esc(e.message) + "</div>";
      return;
    }
    cache.projects = d.projects;
    cache.plan = a.plan;

    var body = myApis(a);
    if (d.projects.length) {
      body +=
        '<div class="pl-sect"><h2>Projects</h2></div>' +
        '<div class="pl-grid">' + d.projects.map(card).join("") + "</div>";
    }
    body += quickstart();

    host.querySelector(".pl-load").outerHTML = body;
    // "New project" sits beside "Create API" in the page header — the one
    // place this page's actions live, not a third create button further down.
    var top = host.querySelector(".pl-top");
    if (top && !top.querySelector("#pl-new")) {
      var nb = document.createElement("button");
      nb.className = "btn ghost pl-create";
      nb.id = "pl-new";
      nb.type = "button";
      nb.textContent = "New project";
      nb.onclick = newProject;
      top.insertBefore(nb, top.querySelector("#pl-create"));
    }
    wireApiRows();
  }

  // ── My APIs ──────────────────────────────────────────────────────────────
  function myApis(a) {
    if (!a.apis.length) {
      return (
        // An empty state, not a second call to action: Create API is in the top bar.
        '<div class="empty-line pl-empty">No APIs yet. <b>Create API</b> picks a service and hands you a key that opens it and ' +
          "nothing else. Messaging, storage and the database can also run on your own server — free and unmetered.</div>"
      );
    }
    return (
      '<div class="pl-apis">' + a.apis.map(apiRow).join("") + "</div>" +
      (a.apis.some(function (x) { return x.service === "messages"; }) ? "" : pricingNote(a.plan))
    );
  }

  function apiRow(x) {
    var s = svcMeta(x.service);
    return (
      '<div class="pl-api' + (x.enabled ? "" : " off") + '" data-api="' + esc(x.id) + '">' +
        '<div class="pl-api-head">' +
          '<span class="' + svcClass(x.service) + '">' + s.icon + "</span>" +
          "<div class=\"pl-api-name\"><b>" + esc(s.title) + "</b>" +
            "<span>" + esc(x.projectName) + " · " + esc(x.projectId) + "</span></div>" +
          '<span class="pl-host ' + x.hosting + '">' +
            (x.hosting === "self" ? "Self-hosted" : "Alline-hosted") + "</span>" +
        "</div>" +
        '<div class="pl-api-key">' +
          '<span class="pl-ktype secret">secret</span>' +
          "<code>" + esc(x.key ? x.key.prefix : "revoked") + "</code>" +
          '<span class="pl-kused">' + (x.key ? ago(x.key.lastUsedAt) : "—") + "</span>" +
          '<button class="pl-copy" data-rotate="' + esc(x.id) + '">Rotate</button>' +
          '<button class="pl-revoke" data-delapi="' + esc(x.id) + '">Delete</button>' +
        "</div>" +
        (x.billing ? "" : quotaBox(x)) +
        (x.billing ? billingBox(x) : '<div class="pl-api-foot">' + num(x.calls) + " calls this month</div>") +
      "</div>"
    );
  }

  // ── Quota meters ────────────────────────────────────────────────────────
  // Auth is unmetered by design, so its card says so rather than showing an
  // empty bar that implies a limit nobody enforces.
  function quotaBox(x) {
    if (x.service === "auth") {
      return '<div class="pl-quota"><div class="pl-free">' +
        "<b>Free &amp; unmetered</b><span>Sign-in is never rate limited and never counts against your quota.</span>" +
        "</div></div>";
    }
    if (!x.quotas || !x.quotas.length) {
      return '<div class="pl-quota"><div class="pl-free"><b>No quota</b>' +
        "<span>Limited only by the project's request rate.</span></div></div>";
    }
    return '<div class="pl-quota">' + x.quotas.map(function (q) {
      var fmt = q.unit === "bytes" ? bytes : num;
      // A "largest single file" row is a ceiling, not a level — a progress bar
      // would imply it is filling up when nothing accumulates there.
      var ceiling = q.limit && !q.used && /Largest/.test(q.label);
      var pct = q.limit ? Math.min(100, Math.round((q.used / q.limit) * 100)) : 0;
      return (
        '<div class="pl-use">' +
          '<div class="pl-use-top"><span>' + esc(q.label) + "</span><b>" +
            (ceiling ? fmt(q.limit) + " max" : fmt(q.used) + " / " + fmt(q.limit)) + "</b></div>" +
          (ceiling ? "" :
            '<div class="pl-meter' + (pct >= 100 ? " over" : pct > 85 ? " hot" : "") + '">' +
              '<i style="width:' + pct + '%"></i></div>') +
          (q.note ? '<div class="pl-qnote">' + esc(q.note) + "</div>" : "") +
        "</div>"
      );
    }).join("") + "</div>";
  }

  function billingBox(x) {
    var b = x.billing;
    if (!b.metered) {
      return (
        '<div class="pl-bill free">' +
          '<div class="pl-bill-line"><b>Free — unmetered</b></div>' +
          "<p>" + esc(b.note) + "</p>" +
          '<button class="pl-switch" data-host="' + esc(x.id) + '" data-to="alline">Switch to Alline-hosted</button>' +
        "</div>"
      );
    }
    function meter(label, used, cap, fmt) {
      var pct = cap ? Math.min(100, Math.round((used / cap) * 100)) : 0;
      return (
        '<div class="pl-use">' +
          '<div class="pl-use-top"><span>' + label + "</span><b>" + fmt(used) + " / " + fmt(cap) + "</b></div>" +
          '<div class="pl-meter' + (pct >= 100 ? " over" : pct > 85 ? " hot" : "") + '"><i style="width:' + pct + '%"></i></div>' +
        "</div>"
      );
    }
    var over = b.estimatedCost > 0;
    return (
      '<div class="pl-bill">' +
        meter("Text messages", b.textMessages, b.included.textMessages, num) +
        meter("Media storage", b.mediaBytes, b.included.mediaBytes, bytes) +
        '<div class="pl-bill-line' + (over ? " over" : "") + '">' +
          (over
            ? "<b>$" + b.estimatedCost.toFixed(2) + "</b> estimated this month · " +
              num(Math.round(b.textOverage)) + " texts and " + b.mediaOverageGB.toFixed(2) + " GB over"
            : "<b>$0.00</b> this month · within the included allowance") +
        "</div>" +
        '<p class="pl-rates">After the allowance: <b>$' + b.rates.perTextMessage.toFixed(4) + "</b> per text message, " +
          "<b>$" + b.rates.perMediaGB.toFixed(2) + "</b> per GB of media. " +
          "Host on your own server and it is free.</p>" +
        '<button class="pl-switch" data-host="' + esc(x.id) + '" data-to="self">Switch to self-hosted</button>' +
      "</div>"
    );
  }

  function pricingNote(plan) {
    var inc = plan === "pro"
      ? { t: "1,000,000", m: "1 TB" }
      : { t: "100,000", m: "10 GB" };
    return (
      '<div class="panel pl-pricing">' +
        "<h3>What messaging costs</h3>" +
        '<p class="panel-sub">Every other service is included. Messaging is metered only when Alline stores the data.</p>' +
        '<div class="pl-ptable">' +
          '<div class="pl-prow"><b>Self-hosted</b><span>Free, unmetered. Alline brokers delivery; your server keeps the data.</span></div>' +
          '<div class="pl-prow"><b>Alline-hosted · ' + (plan === "pro" ? "Developer+" : "Free plan") + "</b>" +
            "<span>" + inc.t + " text messages/month and " + inc.m + " of media included.</span></div>" +
          '<div class="pl-prow"><b>Over the allowance</b><span>$0.0005 per text message, $0.01 per GB of media.</span></div>' +
        "</div>" +
        (plan === "pro" ? "" :
          '<p class="pl-rates">Developer+ raises the included allowance to 1,000,000 text messages and 1 TB of media.</p>') +
      "</div>"
    );
  }

  function svcMeta(id) {
    for (var i = 0; i < SERVICES.length; i++) {
      if (SERVICES[i][0] === id) return { title: SERVICES[i][1], desc: SERVICES[i][2], icon: SVC_IC[id] || SVC_IC._ };
    }
    return { title: id, desc: "", icon: SVC_IC._ };
  }

  function wireApiRows() {
    var host = H.main();
    var c2 = host.querySelector("#pl-create2");
    if (c2) c2.onclick = openCreate;

    each(host, "[data-rotate]", function (b) {
      b.onclick = async function () {
        var id = b.getAttribute("data-rotate");
        var title = svcTitleOf(b);
        var out = await dialog({
          icon: "arrowClockwise", hue: "amber", tone: "danger",
          title: "Rotate the " + title + " key?",
          body: "Alline issues a new secret key for <b>" + esc(title) + "</b> and shows it to you once.",
          points: [
            "The current key stops working on its very next request.",
            "Every server using it fails until you put the new key in its environment.",
          ],
          confirm: "Rotate key", busy: "Rotating…",
          action: function () { return H.api("/dev/v1/platform/apis/" + id + "/rotate", { method: "POST" }); },
        });
        if (out) showKeys({ name: svcMeta(out.api.service).title + " API" }, null, out.secretKey, false);
      };
    });
    each(host, "[data-delapi]", function (b) {
      b.onclick = async function () {
        var title = svcTitleOf(b);
        var done = await dialog({
          icon: "trash", hue: "coral", tone: "danger",
          title: "Delete the " + title + " API?",
          points: [
            "Its key is revoked — calls with it fail on the very next request.",
            "The " + esc(title) + " service is switched off for this project.",
          ],
          body: "Your data is kept. Setting the API up again picks up where it left off.",
          confirm: "Delete API", busy: "Deleting…",
          action: function () { return H.api("/dev/v1/platform/apis/" + b.getAttribute("data-delapi"), { method: "DELETE" }); },
        });
        if (done) { H.toast("API deleted"); viewProjects(); }
      };
    });
    each(host, "[data-host]", function (b) {
      b.onclick = async function () {
        var to = b.getAttribute("data-to");
        var save = function () {
          return H.api("/dev/v1/platform/apis/" + b.getAttribute("data-host"), { method: "PATCH", body: { hosting: to } });
        };
        if (to === "self") {
          var ok = await dialog({
            icon: "serverRack", hue: "teal",
            title: "Switch to self-hosted?",
            points: [
              "Alline stops storing new messages for this API — your server keeps them.",
              "Usage is no longer metered, so it is free.",
              "Messages already stored on Alline stay where they are.",
            ],
            confirm: "Switch to self-hosted", busy: "Switching…",
            action: save,
          });
          if (!ok) return;
        } else {
          try { await save(); } catch (e) { H.toast(e.message); return; }
        }
        H.toast(to === "self" ? "Now self-hosted — unmetered" : "Now hosted on Alline");
        viewProjects();
      };
    });
  }

  /** The service title for the API row a button sits in, e.g. "Messages". */
  function svcTitleOf(btn) {
    var row = btn.closest(".pl-api");
    var b = row && row.querySelector(".pl-api-name b");
    return b ? b.textContent.replace(/ API$/, "") : "this";
  }

  function each(root, sel, fn) { Array.prototype.forEach.call(root.querySelectorAll(sel), fn); }
  function dialog(o) { return DevConsole.dialog(o); }

  // ── Create API: the popup ────────────────────────────────────────────────
  // A custom dropdown rather than a <select>: each service needs a line of
  // explanation beside its name, and a native option list cannot carry one.
  function openCreate() {
    var chosen = null;
    var wrap = document.createElement("div");
    wrap.className = "pl-modal";
    wrap.innerHTML =
      '<div class="pl-modal-box pl-create-box" role="dialog" aria-modal="true" aria-labelledby="pl-ct">' +
        '<h2 id="pl-ct">Create an API</h2>' +
        '<p class="pl-modal-sub">Alline gives you a secret key that opens this service and nothing else.</p>' +
        '<label class="pl-label" id="pl-dd-label">Select service</label>' +
        '<div class="pl-dd" id="pl-dd">' +
          '<button class="pl-dd-btn" id="pl-dd-btn" aria-haspopup="listbox" aria-expanded="false" aria-labelledby="pl-dd-label">' +
            '<span class="pl-dd-val">Choose a service…</span>' +
            sf("chevronDown").replace('class="sf"', 'class="sf pl-dd-chev"') +
          "</button>" +
          '<div class="pl-dd-list" id="pl-dd-list" role="listbox" hidden>' +
            SERVICES.map(function (s) {
              return (
                '<div class="pl-dd-opt" role="option" tabindex="-1" data-svc="' + s[0] + '">' +
                  '<span class="' + svcClass(s[0]) + '">' + (SVC_IC[s[0]] || SVC_IC._) + "</span>" +
                  "<div><b>" + s[1] + "</b><span>" + s[2] + "</span></div>" +
                "</div>"
              );
            }).join("") +
          "</div>" +
        "</div>" +
        '<div id="pl-hostbox" hidden></div>' +
        '<div class="pl-modal-foot">' +
          '<button class="btn ghost" id="pl-cancel">Cancel</button>' +
          '<button class="btn" id="pl-go" disabled>Create API</button>' +
        "</div>" +
      "</div>";
    document.body.appendChild(wrap);

    var btn = wrap.querySelector("#pl-dd-btn");
    var list = wrap.querySelector("#pl-dd-list");
    var val = wrap.querySelector(".pl-dd-val");
    var hostBox = wrap.querySelector("#pl-hostbox");

    // The list is position:fixed so it is not clipped by the modal's scroll
    // box, which means its coordinates are ours to maintain.
    function place() {
      var r = btn.getBoundingClientRect();
      var gap = 6, margin = 12;
      var below = window.innerHeight - r.bottom - margin;
      var above = r.top - margin;
      // Prefer below; go above only when that is genuinely roomier, so the
      // list does not jump sides for the sake of a few pixels.
      var goUp = below < 220 && above > below;
      list.style.left = r.left + "px";
      list.style.width = r.width + "px";
      list.style.maxHeight = Math.max(140, Math.min(320, goUp ? above : below)) + "px";
      if (goUp) {
        list.style.top = "auto";
        list.style.bottom = (window.innerHeight - r.top + gap) + "px";
      } else {
        list.style.bottom = "auto";
        list.style.top = (r.bottom + gap) + "px";
      }
    }
    function onViewportChange() { if (!list.hidden) place(); }

    function close() {
      list.hidden = true;
      btn.setAttribute("aria-expanded", "false");
      window.removeEventListener("resize", onViewportChange);
      window.removeEventListener("scroll", onViewportChange, true);
    }
    function open() {
      list.hidden = false;
      btn.setAttribute("aria-expanded", "true");
      place();
      window.addEventListener("resize", onViewportChange);
      // Capture phase: the modal body scrolls, not the window.
      window.addEventListener("scroll", onViewportChange, true);
    }
    btn.onclick = function (e) { e.stopPropagation(); list.hidden ? open() : close(); };
    wrap.onclick = function (e) { if (!e.target.closest(".pl-dd") && !e.target.closest(".pl-dd-list")) close(); };
    // Escape closes the list first, then the dialog — the usual order, so one
    // press never throws away a half-filled form.
    wrap.addEventListener("keydown", function (e) {
      if (e.key !== "Escape") return;
      if (!list.hidden) { close(); return; }
      close();
      wrap.remove();
    });

    each(wrap, ".pl-dd-opt", function (o) {
      o.onclick = function () {
        chosen = o.getAttribute("data-svc");
        each(wrap, ".pl-dd-opt", function (x) { x.classList.toggle("on", x === o); });
        val.textContent = svcMeta(chosen).title;
        val.classList.add("picked");
        close();
        wrap.querySelector("#pl-go").disabled = false;
        renderHosting();
      };
    });

    function renderHosting() {
      if (!HOSTABLE[chosen]) { hostBox.hidden = true; hostBox.innerHTML = ""; return; }
      var msg = chosen === "messages";
      var plan = cache.plan === "pro" ? "pro" : "free";
      var inc = plan === "pro" ? ["1,000,000", "1 TB"] : ["100,000", "10 GB"];
      hostBox.hidden = false;
      hostBox.innerHTML =
        '<label class="pl-label">Where does the data live?</label>' +
        '<div class="pl-hosts">' +
          '<label class="pl-hostopt on"><input type="radio" name="pl-h" value="alline" checked>' +
            "<div><b>Alline-hosted</b><span>" +
              (msg
                ? inc[0] + " text messages/month and " + inc[1] + " of media included on the " +
                  (plan === "pro" ? "Developer+" : "free") + " plan. After that $0.0005 per text message and $0.01 per GB."
                : "Stored on Alline and counted against your plan's allowance.") +
            "</span></div></label>" +
          '<label class="pl-hostopt"><input type="radio" name="pl-h" value="self">' +
            "<div><b>Your own server</b><span>Free and unmetered — Alline brokers, your server keeps the data. " +
            "You can switch either way later.</span></div></label>" +
        "</div>";
      each(hostBox, ".pl-hostopt", function (l) {
        l.onclick = function () {
          each(hostBox, ".pl-hostopt", function (x) { x.classList.toggle("on", x === l); });
        };
      });
    }

    wrap.querySelector("#pl-cancel").onclick = function () { close(); wrap.remove(); };
    wrap.querySelector("#pl-go").onclick = async function () {
      if (!chosen) return;
      var hostInput = wrap.querySelector('input[name="pl-h"]:checked');
      var go = this;
      go.disabled = true; go.textContent = "Creating…";
      try {
        var out = await H.api("/dev/v1/platform/apis", {
          method: "POST",
          body: { service: chosen, hosting: hostInput ? hostInput.value : "alline" },
        });
        close();
        wrap.remove();
        showKeys({ name: svcMeta(chosen).title + " API" }, out.publishableKey, out.secretKey, false);
      } catch (e) {
        go.disabled = false; go.textContent = "Create API";
        H.toast(e.message);
      }
    };
    btn.focus();
  }

  function card(p) {
    var pct = Math.min(100, Math.round((p.usage.requests / p.usage.limits.requestsPerMonth) * 100));
    var on = SERVICES.filter(function (s) { return p.services[s[0]]; }).length;
    return (
      '<a class="pl-card" href="/platform/projects/' + esc(p.id) + '">' +
        '<div class="pl-card-top">' +
          '<span class="tile-ic sm t-teal" aria-hidden="true">' + sf("serverRack") + "</span>" +
          "<b>" + esc(p.name) + "</b>" +
          '<span class="pl-plan' + (p.plan === "pro" ? " pro" : "") + '">' + esc(p.plan) + "</span>" +
        "</div>" +
        '<code class="pl-id">' + esc(p.id) + "</code>" +
        '<div class="pl-stats">' +
          "<span><b>" + num(p.stats.users) + "</b> users</span>" +
          "<span><b>" + num(p.stats.messages) + "</b> messages</span>" +
          "<span><b>" + on + "/8</b> services</span>" +
        "</div>" +
        '<div class="pl-meter"><i style="width:' + pct + '%"></i></div>' +
        '<div class="pl-meter-label">' + num(p.usage.requests) + " of " + num(p.usage.limits.requestsPerMonth) +
          " requests this month</div>" +
      "</a>"
    );
  }

  function quickstart() {
    return (
      '<div class="panel pl-quick">' +
        "<h3>Two minutes to a working call</h3>" +
        '<p class="panel-sub">Every service is reachable from the SDK and from plain HTTP. Nothing is SDK-only.</p>' +
        '<pre class="code"><code>' + esc(
          'npm install @alline/sdk\n\n' +
          'import { Alline } from "@alline/sdk";\n\n' +
          'const alline = new Alline({\n' +
          '  appId: "app_…",\n' +
          '  publicKey: "alline_pk_live_…"\n' +
          '});\n\n' +
          'const chat = await alline.messages.createConversation({\n' +
          '  participants: ["usr_123", "usr_456"]\n' +
          '});\n\n' +
          'await chat.send("Hello!");\n' +
          'chat.on("message", m => console.log(m));'
        ) + "</code></pre>" +
        '<a class="btn ghost" href="/platform/reference">Read the reference</a>' +
      "</div>"
    );
  }

  async function newProject() {
    var out = await dialog({
      icon: "serverRack", hue: "teal",
      title: "New project",
      body: "A project is one product of yours — its own users, data, keys and plan. You can rename it later.",
      input: { label: "Project name", value: "My App", placeholder: "My App" },
      confirm: "Create project", busy: "Creating…",
      action: function (name) { return H.api("/dev/v1/platform/projects", { method: "POST", body: { name: name } }); },
    });
    if (!out) return;
    cache.projects = null;
    showKeys(out.project, out.publishableKey, out.secretKey, true);
  }

  // ── The one-time secret key reveal ───────────────────────────────────────
  // A modal, not a panel, and it does not close by clicking away: this is the
  // only moment the secret key exists anywhere outside a hash, and losing it
  // means rotating credentials rather than looking it up.
  function showKeys(project, pk, sk, isNew) {
    var wrap = document.createElement("div");
    wrap.className = "pl-modal";
    wrap.innerHTML =
      '<div class="pl-modal-box" role="dialog" aria-modal="true" aria-labelledby="pl-mt">' +
        '<h2 id="pl-mt">' + (isNew ? "Project created" : "New key") + "</h2>" +
        '<p class="pl-modal-sub">' + esc(project ? project.name : "") + "</p>" +
        (pk ? keyBlock("Publishable key", pk,
          "Safe to ship in your website or app. It can only act as the one user your token names.", "pk") : "") +
        (sk ? keyBlock("Secret key", sk,
          "Server-side only. Anyone who has it can act as any of your users.", "sk") : "") +
        (sk ?
          '<div class="pl-warn">' +
            "<b>Copy the secret key now.</b> Alline stores only a hash of it — this is the one and only time it can be shown. " +
            "If you lose it, create a new key and revoke this one." +
          "</div>" : "") +
        '<div class="pl-modal-foot">' +
          '<label class="pl-ack"><input type="checkbox" id="pl-ack"> I have copied ' + (sk ? "the secret key" : "the key") + "</label>" +
          '<button class="btn" id="pl-done" disabled>Done</button>' +
        "</div>" +
      "</div>";
    document.body.appendChild(wrap);
    wrap.querySelector("#pl-ack").onchange = function () {
      wrap.querySelector("#pl-done").disabled = !this.checked;
    };
    wrap.querySelector("#pl-done").onclick = function () {
      wrap.remove();
      if (isNew && project) H.go("/platform/projects/" + project.id); else H.go(location.pathname);
    };
    Array.prototype.forEach.call(wrap.querySelectorAll("[data-copy]"), function (b) {
      b.onclick = function () {
        copy(b.getAttribute("data-copy"));
        b.textContent = "Copied";
        setTimeout(function () { b.textContent = "Copy"; }, 1400);
      };
    });
  }

  function keyBlock(title, value, note, kind) {
    return (
      '<div class="pl-key ' + kind + '">' +
        '<div class="pl-key-head"><b>' + title + "</b>" +
          '<button class="pl-copy" data-copy="' + esc(value) + '">Copy</button></div>' +
        "<code>" + esc(value) + "</code>" +
        "<p>" + note + "</p>" +
      "</div>"
    );
  }

  function copy(text) {
    if (navigator.clipboard) { navigator.clipboard.writeText(text); return; }
    var t = document.createElement("textarea");
    t.value = text; document.body.appendChild(t); t.select();
    try { document.execCommand("copy"); } catch (e) {}
    t.remove();
  }

  // ── Project detail ───────────────────────────────────────────────────────
  async function viewProject(id) {
    var host = H.main();
    host.innerHTML = '<div class="pl-load">Loading…</div>';
    var d;
    try { d = await H.api("/dev/v1/platform/projects/" + encodeURIComponent(id)); }
    catch (e) { host.innerHTML = H.head("Project", "") + '<div class="empty-line">' + esc(e.message) + "</div>"; return; }

    var p = d.project;
    host.innerHTML =
      '<div class="view-head pl-head">' +
        '<a class="pl-back" href="/platform/projects">' + (window.SF ? SF.icon("chevronLeft") : "") + "Projects</a>" +
        "<h1>" + esc(p.name) + "</h1>" +
        '<div class="pl-meta"><code class="pl-id">' + esc(p.id) + "</code>" +
          '<span class="pl-plan' + (p.plan === "pro" ? " pro" : "") + '">' + esc(p.plan) + "</span></div>" +
      "</div>" +
      '<div class="grid-lead">' +
        '<div class="pl-col">' + keysPanel(p, d.keys) + signInPanel(p) + pushPanel(p) + servicesPanel(p) + originsPanel(p) + "</div>" +
        '<div class="pl-col">' + usagePanel(p) + dangerPanel(p) + "</div>" +
      "</div>";

    wireProject(p, d.keys);
  }

  function keysPanel(p, keys) {
    var live = keys.filter(function (k) { return !k.revokedAt; });
    var rows = live.map(function (k) {
      return (
        '<div class="pl-krow">' +
          '<span class="pl-ktype ' + k.type + '">' + (k.type === "secret" ? "secret" : "publishable") + "</span>" +
          "<div class=\"pl-kmeta\"><b>" + esc(k.name) + "</b>" +
            "<code>" + esc(k.value || k.prefix) + "</code></div>" +
          '<span class="pl-kused">' + ago(k.lastUsedAt) + "</span>" +
          (k.value ? '<button class="pl-copy" data-copy="' + esc(k.value) + '">Copy</button>' : "") +
          '<button class="pl-revoke" data-revoke="' + esc(k.id) + '" title="Revoke">Revoke</button>' +
        "</div>"
      );
    }).join("");

    return (
      '<div class="panel">' +
        "<h3>API keys</h3>" +
        '<p class="panel-sub">The publishable key belongs in your app. The secret key belongs on your server and nowhere else — ' +
        "Alline refuses any request that presents it from a browser.</p>" +
        '<div class="pl-keys">' + (rows || '<div class="empty-line">No active keys.</div>') + "</div>" +
        '<div class="pl-kbtns">' +
          '<button class="btn ghost" id="pl-newpk">New publishable key</button>' +
          '<button class="btn ghost" id="pl-newsk">New secret key</button>' +
        "</div>" +
      "</div>"
    );
  }

  function servicesPanel(p) {
    return (
      '<div class="panel">' +
        "<h3>Services</h3>" +
        '<p class="panel-sub">A service that is off answers 404 — a probe cannot tell what you have enabled.</p>' +
        '<div class="pl-svcs">' + SERVICES.map(function (s) {
          var locked = s[0] === "auth";
          return (
            '<label class="pl-svc' + (locked ? " locked" : "") + '">' +
              '<input type="checkbox" data-svc="' + s[0] + '"' +
                (p.services[s[0]] ? " checked" : "") + (locked ? " disabled" : "") + ">" +
              "<div><b>" + s[1] + (locked ? ' <i class="pl-always">always on</i>' : "") + "</b>" +
              "<span>" + s[2] + "</span></div>" +
            "</label>"
          );
        }).join("") + "</div>" +
        '<label class="pl-anon"><input type="checkbox" id="pl-anon"' + (p.allowAnonymous ? " checked" : "") + ">" +
          "<div><b>Allow anonymous sign-in</b><span>Lets your publishable key create a guest user with no backend of your own. " +
          "Turn this off once real accounts exist.</span></div></label>" +
      "</div>"
    );
  }

  // ── Sign in with Alline ────────────────────────────────────────────────
  // Redirect URLs are the security boundary of the whole flow: an unlisted URL
  // is refused rather than redirected to, because redirecting to it is exactly
  // how an attacker collects authorization codes. So this panel leads with them.
  function signInPanel(p) {
    var uris = p.redirectUris || [];
    var snippet =
      '<a class="alline-signin" href="#" id="alline-login">\n' +
      '  <img src="https://allinechat.com/alline.svg" alt="">\n' +
      '  <span>Sign in with Alline</span>\n' +
      '</a>\n\n' +
      '<script type="module">\n' +
      '  import { Alline } from "https://allinechat.com/sdk/alline.js";\n' +
      '  const alline = new Alline({ publicKey: "' + (p.publishableKey || 'alline_pk_live_…') + '" });\n' +
      '\n' +
      '  // Finishes the redirect. Returns null on an ordinary page load,\n' +
      '  // so it is safe to call every time.\n' +
      '  const signedIn = await alline.auth.completeSignIn();\n' +
      '  if (signedIn) console.log("Hello", signedIn.user.displayName);\n' +
      '\n' +
      '  document.getElementById("alline-login").onclick = (e) => {\n' +
      '    e.preventDefault();\n' +
      '    alline.auth.signInWithAlline({ redirectUri: "' + (uris[0] || 'https://yourapp.com/login') + '" });\n' +
      '  };\n' +
      '<\/script>';

    return (
      '<div class="panel">' +
        "<h3>Sign in with Alline</h3>" +
        '<p class="panel-sub">Let people sign in to your app with their Alline account. They approve on Alline\'s own page, ' +
        "so your site never sees their credentials. Free — sign-in is never rate limited and never counts against your quota.</p>" +

        '<label class="pl-anon" style="margin-top:0;padding-top:0;border-top:0">' +
          '<input type="checkbox" id="pl-signin-on"' + (p.allineSignIn !== false ? " checked" : "") + ">" +
          "<div><b>Enabled</b><span>When off, the sign-in page refuses this project.</span></div></label>" +

        '<label class="pl-label" style="margin-top:var(--sp-4)">Allowed redirect URLs</label>' +
        '<p class="pl-rates" style="margin:0 0 var(--sp-3)">Exact URLs, one per line — no wildcards. Alline will only ever send ' +
        "someone back to a URL on this list; anything else is refused outright rather than redirected to.</p>" +
        '<textarea class="pl-origins" id="pl-redirects" rows="3" placeholder="https://yourapp.com/login&#10;http://localhost:5173/">' +
          esc(uris.join("\n")) + "</textarea>" +
        '<button class="btn ghost" id="pl-save-redirects">Save redirect URLs</button>' +

        (uris.length
          ? '<div class="pl-signin-demo" style="margin-top:var(--sp-5)">' +
              '<a class="alline-signin" href="#" onclick="return false"><img src="https://allinechat.com/alline.svg" alt=""><span>Sign in with Alline</span></a>' +
              '<a class="alline-signin filled" href="#" onclick="return false"><img src="https://allinechat.com/alline.svg" alt=""><span>Sign in with Alline</span></a>' +
            "</div>" +
            '<div class="pl-key-head"><b>Drop this into your login page</b>' +
              '<button class="pl-copy" data-copy="' + esc(snippet) + '">Copy</button></div>' +
            '<pre class="code"><code>' + esc(snippet) + "</code></pre>"
          : '<p class="pl-rates" style="margin-top:var(--sp-4)">Add a redirect URL above and the button plus its code will appear here.</p>') +
      "</div>"
    );
  }

  // ── Push notifications ─────────────────────────────────────────────────
  // The one panel that takes a secret from the developer rather than handing
  // one out. It never renders the key back — once saved, all it can show is
  // which Firebase project the key belongs to.
  function pushPanel(p) {
    var push = p.push || { configured: false };
    var body;

    if (push.configured) {
      body =
        '<div class="pl-push-on">' +
          '<span class="pl-push-dot"></span>' +
          "<div><b>Connected to " + esc(push.firebaseProject || "Firebase") + "</b>" +
            "<span>" + esc(push.clientEmail || "") + "</span></div>" +
        "</div>" +
        '<div class="pl-push-stat">' + num(push.devices || 0) + " device" + (push.devices === 1 ? "" : "s") +
          " registered for push</div>" +
        '<div class="pl-kbtns">' +
          '<button class="btn ghost" id="pl-push-replace">Replace credentials</button>' +
          '<button class="btn ghost pl-del" id="pl-push-remove">Remove</button>' +
        "</div>" +
        '<div id="pl-push-form" hidden>' + pushForm() + "</div>";
    } else {
      body =
        '<p class="pl-rates" style="margin:0 0 var(--sp-4)">Offline users can only be reached if Alline can talk to ' +
        "your Firebase project. Until then, notifications are delivered to connected clients only \u2014 and the API " +
        "reports the rest as unreached rather than pretending they arrived.</p>" +
        pushForm();
    }

    return (
      '<div class="panel">' +
        "<h3>Push notifications</h3>" +
        '<p class="panel-sub">Alline sends push through <b>your</b> Firebase project, so notifications come from your ' +
        "app and the device tokens stay yours.</p>" +
        body +
        '<details class="pl-push-help"><summary>Where do I find this?</summary>' +
          "<ol><li>Firebase console \u2192 your project \u2192 <b>Project settings</b></li>" +
          "<li>The <b>Service accounts</b> tab</li>" +
          "<li><b>Generate new private key</b> \u2014 it downloads a .json file</li>" +
          "<li>Drop that file below, or paste its contents</li></ol>" +
          "<p>Alline stores it server-side and never sends it back. It is used only to sign push for " +
          "this project, and you can remove it at any time.</p>" +
        "</details>" +
      "</div>"
    );
  }

  function pushForm() {
    return (
      '<div class="pl-drop" id="pl-push-drop">' +
        '<input type="file" id="pl-push-file" accept="application/json,.json" hidden>' +
        '<b>Drop your service-account .json here</b>' +
        "<span>or <u>choose a file</u></span>" +
      "</div>" +
      '<textarea class="pl-origins pl-push-json" id="pl-push-json" rows="4" spellcheck="false" ' +
        'placeholder=\'{ "type": "service_account", "project_id": "\u2026", "private_key": "\u2026" }\'></textarea>' +
      '<div class="pl-push-err" id="pl-push-err" hidden></div>' +
      '<button class="btn" id="pl-push-save">Save credentials</button>'
    );
  }

  function originsPanel(p) {
    return (
      '<div class="panel">' +
        "<h3>Allowed origins</h3>" +
        '<p class="panel-sub">Where your publishable key may be used from, one per line. Empty means any origin, which is ' +
        "right while you are building and wrong once you ship.</p>" +
        '<textarea class="pl-origins" id="pl-origins" rows="4" placeholder="https://myapp.com&#10;https://staging.myapp.com">' +
          esc((p.origins || []).join("\n")) + "</textarea>" +
        '<button class="btn ghost" id="pl-save-origins">Save origins</button>' +
      "</div>"
    );
  }

  function usagePanel(p) {
    var u = p.usage, L = u.limits;
    function bar(label, used, cap, fmt) {
      var pct = cap ? Math.min(100, Math.round((used / cap) * 100)) : 0;
      return (
        '<div class="pl-use">' +
          '<div class="pl-use-top"><span>' + label + "</span><b>" + fmt(used) + " / " + fmt(cap) + "</b></div>" +
          '<div class="pl-meter' + (pct > 85 ? " hot" : "") + '"><i style="width:' + pct + '%"></i></div>' +
        "</div>"
      );
    }
    var svc = Object.keys(u.byService || {}).sort(function (a, b) { return u.byService[b] - u.byService[a]; });
    return (
      '<div class="panel">' +
        "<h3>Usage</h3>" +
        '<p class="panel-sub">' + esc(u.month) + " · resets on the 1st.</p>" +
        bar("Requests", u.requests, L.requestsPerMonth, num) +
        bar("Storage", u.storageBytes, L.storageBytes, bytes) +
        bar("Users", p.stats.users, L.maxUsers, num) +
        '<div class="pl-rate">Rate limit <b>' + num(L.perMinute) + "</b> requests/minute</div>" +
        (svc.length
          ? '<div class="pl-bysvc">' + svc.map(function (s) {
              return "<span><i>" + esc(s) + "</i><b>" + num(u.byService[s]) + "</b></span>";
            }).join("") + "</div>"
          : '<div class="pl-bysvc empty">No calls yet this month.</div>') +
        '<div class="pl-counts">' +
          "<span><b>" + num(p.stats.conversations) + "</b>conversations</span>" +
          "<span><b>" + num(p.stats.files) + "</b>files</span>" +
          "<span><b>" + num(p.stats.documents) + "</b>documents</span>" +
        "</div>" +
      "</div>"
    );
  }

  function dangerPanel(p) {
    return (
      '<div class="panel pl-danger">' +
        "<h3>Danger zone</h3>" +
        '<div class="pl-drow"><div><b>Rotate signing secret</b>' +
          "<span>Invalidates every user token issued so far. Your users re-authenticate on their next call.</span></div>" +
          '<button class="btn ghost" id="pl-rotate">Rotate</button></div>' +
        '<div class="pl-drow"><div><b>Delete project</b>' +
          "<span>Removes its keys, users, conversations, files and documents. There is no undo.</span></div>" +
          '<button class="btn ghost pl-del" id="pl-delete">Delete</button></div>' +
      "</div>"
    );
  }

  function wireProject(p, keys) {
    var host = H.main();
    function on(sel, ev, fn) { var el = host.querySelector(sel); if (el) el[ev] = fn; }

    Array.prototype.forEach.call(host.querySelectorAll("[data-copy]"), function (b) {
      b.onclick = function () {
        copy(b.getAttribute("data-copy"));
        b.textContent = "Copied";
        setTimeout(function () { b.textContent = "Copy"; }, 1400);
      };
    });

    Array.prototype.forEach.call(host.querySelectorAll("[data-revoke]"), function (b) {
      b.onclick = async function () {
        var k = keys.filter(function (x) { return x.id === b.getAttribute("data-revoke"); })[0];
        var secret = k && k.type === "secret";
        var done = await dialog({
          icon: "key", hue: "coral", tone: "danger",
          title: "Revoke " + (k ? "“" + k.name + "”" : "this key") + "?",
          body: k ? (secret ? "Secret key " : "Publishable key ") + "<code>" + esc(k.value || k.prefix || "") + "</code>" : "",
          points: [
            "Any " + (secret ? "server" : "app or site") + " still using it stops working on its very next request.",
            "This can't be undone — create a new key if you need one.",
          ],
          confirm: "Revoke key", busy: "Revoking…",
          action: function () {
            return H.api("/dev/v1/platform/projects/" + p.id + "/keys/" + b.getAttribute("data-revoke"), { method: "DELETE" });
          },
        });
        if (done) { H.toast("Key revoked"); viewProject(p.id); }
      };
    });

    async function mint(type) {
      var secret = type === "secret";
      var out = await dialog({
        icon: "key", hue: secret ? "coral" : "blue",
        title: secret ? "New secret key" : "New publishable key",
        body: secret
          ? "For your server only. Alline shows it once — put it straight into your server's environment."
          : "Safe to ship in a browser or mobile app. It works only from this project's allowed origins.",
        input: { label: "Key name", value: secret ? "Server key" : "Web key", placeholder: secret ? "Server key" : "Web key" },
        confirm: "Create key", busy: "Creating…",
        action: function (name) {
          return H.api("/dev/v1/platform/projects/" + p.id + "/keys", { method: "POST", body: { type: type, name: name } });
        },
      });
      if (out) showKeys(p, type === "publishable" ? out.secret : null, secret ? out.secret : null, false);
    }
    on("#pl-newpk", "onclick", function () { mint("publishable"); });
    on("#pl-newsk", "onclick", function () { mint("secret"); });

    // Service toggles save as you flip them — a Save button here would only be
    // a way to lose the change.
    Array.prototype.forEach.call(host.querySelectorAll("[data-svc]"), function (cb) {
      cb.onchange = async function () {
        var body = { services: {} };
        body.services[cb.getAttribute("data-svc")] = cb.checked;
        try { await H.api("/dev/v1/platform/projects/" + p.id, { method: "PATCH", body: body }); H.toast("Saved"); }
        catch (e) { cb.checked = !cb.checked; H.toast(e.message); }
      };
    });
    on("#pl-anon", "onchange", async function () {
      var v = this.checked, self = this;
      try { await H.api("/dev/v1/platform/projects/" + p.id, { method: "PATCH", body: { allowAnonymous: v } }); H.toast("Saved"); }
      catch (e) { self.checked = !v; H.toast(e.message); }
    });

    on("#pl-save-origins", "onclick", async function () {
      var lines = host.querySelector("#pl-origins").value.split("\n")
        .map(function (s) { return s.trim(); }).filter(Boolean);
      try { await H.api("/dev/v1/platform/projects/" + p.id, { method: "PATCH", body: { origins: lines } }); H.toast("Origins saved"); }
      catch (e) { H.toast(e.message); }
    });

    on("#pl-signin-on", "onchange", async function () {
      var v = this.checked, self = this;
      try { await H.api("/dev/v1/platform/projects/" + p.id, { method: "PATCH", body: { allineSignIn: v } }); H.toast("Saved"); }
      catch (e) { self.checked = !v; H.toast(e.message); }
    });

    on("#pl-save-redirects", "onclick", async function () {
      var lines = host.querySelector("#pl-redirects").value.split("\n")
        .map(function (s) { return s.trim(); }).filter(Boolean);
      try {
        var out = await H.api("/dev/v1/platform/projects/" + p.id, { method: "PATCH", body: { redirectUris: lines } });
        // The server drops anything that is not an exact http(s) URL, so show
        // what it actually kept rather than what was typed.
        var kept = out.project.redirectUris || [];
        if (kept.length !== lines.length) {
          H.toast("Saved " + kept.length + " of " + lines.length + " — wildcards and non-URLs were dropped");
        } else {
          H.toast("Redirect URLs saved");
        }
        viewProject(p.id);
      } catch (e) { H.toast(e.message); }
    });

    // ── Push credentials ──────────────────────────────────────────────────
    var pushForm_ = host.querySelector("#pl-push-form");
    on("#pl-push-replace", "onclick", function () {
      if (pushForm_) { pushForm_.hidden = false; this.hidden = true; }
    });

    function pushErr(msg) {
      var e = host.querySelector("#pl-push-err");
      if (!e) return;
      e.textContent = msg;
      e.hidden = false;
    }

    var drop = host.querySelector("#pl-push-drop");
    var fileInput = host.querySelector("#pl-push-file");
    var jsonBox = host.querySelector("#pl-push-json");

    if (drop && fileInput && jsonBox) {
      drop.onclick = function () { fileInput.click(); };
      fileInput.onchange = function () {
        var f = fileInput.files[0];
        if (f) readCreds(f);
        fileInput.value = "";      // so the same file can be picked twice
      };
      ["dragenter", "dragover"].forEach(function (ev) {
        drop.addEventListener(ev, function (e) { e.preventDefault(); drop.classList.add("over"); });
      });
      ["dragleave", "drop"].forEach(function (ev) {
        drop.addEventListener(ev, function (e) { e.preventDefault(); drop.classList.remove("over"); });
      });
      drop.addEventListener("drop", function (e) {
        // Read synchronously off the event — DataTransfer is emptied the moment
        // this handler yields.
        var f = e.dataTransfer && e.dataTransfer.files && e.dataTransfer.files[0];
        if (f) readCreds(f);
        else pushErr("That drop carried no file. Try the file picker instead.");
      });
    }

    function readCreds(file) {
      if (!/\.json$/i.test(file.name) && file.type !== "application/json") {
        return pushErr('"' + file.name + '" is not a .json file. Firebase gives you one when you generate a private key.');
      }
      var r = new FileReader();
      r.onload = function () {
        jsonBox.value = String(r.result || "");
        host.querySelector("#pl-push-err").hidden = true;
        jsonBox.focus();
      };
      r.onerror = function () { pushErr("That file could not be read."); };
      r.readAsText(file);
    }

    on("#pl-push-save", "onclick", async function () {
      var btn = this;
      var text = (jsonBox && jsonBox.value || "").trim();
      if (!text) return pushErr("Paste the service-account JSON, or drop the file above.");
      var parsed;
      // Parse here too, so an obvious paste error is named instantly rather
      // than after a round trip.
      try { parsed = JSON.parse(text); }
      catch (e) { return pushErr("That is not valid JSON \u2014 check you copied the whole file."); }
      if (!parsed.private_key || !parsed.client_email || !parsed.project_id) {
        return pushErr("This looks like the wrong file. A service account has project_id, client_email and private_key.");
      }
      host.querySelector("#pl-push-err").hidden = true;
      btn.disabled = true;
      btn.textContent = "Checking\u2026";
      try {
        var out = await H.api("/dev/v1/platform/projects/" + p.id + "/push", {
          method: "PUT", body: { serviceAccount: parsed },
        });
        // Wipe it from the DOM the moment it is accepted — there is no reason
        // for a private key to sit in a textarea on a page that stays open.
        jsonBox.value = "";
        H.toast("Push connected to " + out.firebaseProject);
        viewProject(p.id);
      } catch (e) {
        btn.disabled = false;
        btn.textContent = "Save credentials";
        pushErr(e.message);
      }
    });

    on("#pl-push-remove", "onclick", async function () {
      var done = await dialog({
        icon: "bell", hue: "coral", tone: "danger",
        title: "Remove the Firebase credentials?",
        points: [
          "Users who are offline stop receiving push until you add credentials again.",
          "Registered devices are kept, so push resumes as soon as you do.",
        ],
        confirm: "Remove credentials", busy: "Removing…",
        action: function () { return H.api("/dev/v1/platform/projects/" + p.id + "/push", { method: "DELETE" }); },
      });
      if (done) { H.toast("Push credentials removed"); viewProject(p.id); }
    });

    on("#pl-rotate", "onclick", async function () {
      var r = await dialog({
        icon: "arrowClockwise", hue: "coral", tone: "danger",
        title: "Rotate the signing secret?",
        body: "This is how you sign every user out of <b>" + esc(p.name) + "</b> at once.",
        points: [
          "Every user token issued so far stops working immediately.",
          "Your apps must fetch fresh tokens from your server.",
          "API keys are not affected.",
        ],
        confirm: "Rotate signing secret", busy: "Rotating…",
        action: function () { return H.api("/dev/v1/platform/projects/" + p.id + "/rotate-signing-secret", { method: "POST" }); },
      });
      if (r) H.toast(r.note || "Signing secret rotated");
    });

    on("#pl-delete", "onclick", async function () {
      // Type-to-confirm: a project holds other people's data, and a misplaced
      // click should not be enough to destroy it.
      var done = await dialog({
        icon: "trash", hue: "coral", tone: "danger",
        title: "Delete “" + p.name + "”?",
        body: "This deletes the project and everything in it, for good:",
        points: [
          "Every user, conversation, file and document it holds.",
          "Every key — apps using them stop working immediately.",
          "This can't be undone.",
        ],
        match: p.name,
        confirm: "Delete project", busy: "Deleting…",
        action: function () { return H.api("/dev/v1/platform/projects/" + p.id, { method: "DELETE" }); },
      });
      if (done) { H.toast("Project deleted"); H.go("/platform/projects"); }
    });
  }

  // ── Reference ────────────────────────────────────────────────────────────
  var REF = [
    ["Authentication", [
      ["POST", "/v1/auth/tokens", "secret", "Mint a user token for one of your users. Creates the user on first use."],
      ["POST", "/v1/auth/anonymous", "pk", "Start a guest session. Requires anonymous sign-in to be enabled."],
      ["GET", "/v1/auth/me", "user", "The user this token acts as."],
    ]],
    ["Users", [
      ["GET", "/v1/users", "secret", "List the project's users."],
      ["GET", "/v1/users/:id", "user", "One user. `me` resolves to the caller."],
      ["PATCH", "/v1/users/:id", "user", "Update a profile. A publishable key may only edit its own."],
      ["DELETE", "/v1/users/:id", "secret", "Delete a user."],
    ]],
    ["Messages", [
      ["POST", "/v1/messages/conversations", "user", "Create or find a conversation. 1:1 is deduplicated."],
      ["GET", "/v1/messages/conversations", "user", "Conversations the caller is in."],
      ["GET", "/v1/messages/conversations/:id/messages", "user", "History, oldest first, with a cursor."],
      ["POST", "/v1/messages/conversations/:id/messages", "user", "Send a message."],
      ["PATCH", "/v1/messages/messages/:id", "user", "Edit. Sender only."],
      ["DELETE", "/v1/messages/messages/:id", "user", "Delete. Sender only."],
    ]],
    ["Storage", [
      ["POST", "/v1/storage/files", "user", "Upload base64 bytes. Returns a usable URL."],
      ["GET", "/v1/storage/files", "user", "List files you can see."],
      ["GET", "/v1/storage/files/:id", "user", "The bytes. Public files need only their `?t=` token."],
      ["DELETE", "/v1/storage/files/:id", "user", "Delete. Owner only."],
    ]],
    ["Database", [
      ["POST", "/v1/database/:collection", "user", "Create a document, owned by the caller."],
      ["GET", "/v1/database/:collection", "user", "List, with `where[field]=value`, `limit`, `offset`, `order`."],
      ["GET", "/v1/database/:collection/:id", "user", "One document."],
      ["PATCH", "/v1/database/:collection/:id", "user", "Merge into a document."],
      ["DELETE", "/v1/database/:collection/:id", "user", "Delete a document."],
    ]],
    ["Notifications", [
      ["POST", "/v1/notifications/tokens", "user", "Register a device token."],
      ["POST", "/v1/notifications/send", "secret", "Send to one user or many."],
    ]],
  ];

  var AUTH_BADGE = {
    pk: ["publishable", "Any key. Callable from a browser."],
    user: ["user token", "Needs a user token, or a secret key acting as a user."],
    secret: ["secret", "Server-side only. Refused if it arrives with a browser Origin."],
  };

  function viewReference() {
    var host = H.main();
    host.innerHTML =
      H.head("API reference",
        "Alline APIs over plain HTTPS. The SDK is a thin wrapper, so anything below is callable from any language.") +
      '<div class="panel pl-auth">' +
        "<h3>Authenticating a request</h3>" +
        '<pre class="code"><code>' + esc(
          'Authorization: Bearer alline_pk_live_…      # or alline_sk_live_… from your server\n' +
          'X-Alline-User-Token: alline_ut_…            # act as one of your users\n' +
          'X-Alline-Act-As: usr_…                      # secret key only: act as anyone'
        ) + "</code></pre>" +
        '<div class="pl-badges">' + Object.keys(AUTH_BADGE).map(function (k) {
          return '<span><i class="pl-b ' + k + '">' + AUTH_BADGE[k][0] + "</i>" + AUTH_BADGE[k][1] + "</span>";
        }).join("") + "</div>" +
      "</div>" +
      REF.map(function (g) {
        return (
          '<div class="panel pl-ref">' +
            "<h3>" + esc(g[0]) + "</h3>" +
            '<div class="pl-eps">' + g[1].map(function (r) {
              return (
                '<div class="pl-ep">' +
                  '<span class="pl-m m-' + r[0].toLowerCase() + '">' + r[0] + "</span>" +
                  "<code>" + esc(r[1]) + "</code>" +
                  '<i class="pl-b ' + r[2] + '">' + AUTH_BADGE[r[2]][0] + "</i>" +
                  "<p>" + esc(r[3]) + "</p>" +
                "</div>"
              );
            }).join("") + "</div>" +
          "</div>"
        );
      }).join("") +
      '<div class="panel">' +
        "<h3>Errors</h3>" +
        '<p class="panel-sub">One shape everywhere. <code>type</code> is stable and safe to branch on.</p>' +
        '<pre class="code"><code>' + esc(
          '{\n  "error": {\n    "type": "permission_error",\n    "code": "secret_key_in_browser",\n' +
          '    "message": "A secret key was used from a browser…",\n' +
          '    "docs": "https://developer.allinechat.com/docs/apis/errors#secret_key_in_browser"\n  }\n}'
        ) + "</code></pre>" +
        '<p class="panel-sub">Rate limits and quotas ride on every response as ' +
        "<code>X-RateLimit-Remaining</code> and <code>X-Quota-Remaining</code>, so you can back off before you are cut off.</p>" +
      "</div>";
  }

  // ── Wiring ───────────────────────────────────────────────────────────────
  window.DevPlatform = {
    /** dev.js hands over its closure helpers once, at boot. */
    init: function (helpers) { H = helpers; },
    viewProjects: viewProjects,
    viewProject: viewProject,
    viewReference: viewReference,
    /** The endpoint table, shared with the docs' REST reference. */
    REF: REF,
  };
})();
