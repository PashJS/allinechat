/**
 * Alline Developer — /miniapps.
 *
 * The case for building a Mini App, made with the real thing wherever it can
 * be: the "Try it" section runs genuine Mini Apps on Alline's own runtime, in
 * the same sandbox a phone uses. The illustrations elsewhere are illustrations,
 * and say nothing the SDK cannot do.
 *
 * Public, like Pricing and the docs.
 */
window.DevMiniApps = (function () {
  "use strict";

  var RUNTIME_JS = "/dev-assets/alline-runtime.js";
  var RUNTIME_CSS = "/dev-assets/alline-runtime.css";
  var SDK_JS = "/dev-assets/alline-sdk.js";

  function esc(v) {
    return String(v == null ? "" : v).replace(/[&<>"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
  }
  function sf(n) { return window.SF ? window.SF.icon(n) : ""; }
  function tile(icon, hue, size) { return window.DevConsole ? DevConsole.tile(icon, hue, size) : ""; }
  function hl(src) { return window.DevDocs && DevDocs.hl ? DevDocs.hl("js", src) : esc(src); }

  // ── The live examples ──────────────────────────────────────────────────
  // Real Mini Apps, run below on the real runtime. Keep them short enough to
  // read in one glance; every call in them is in the SDK registry.
  var SAMPLES = [
    {
      id: "counter", label: "Counter", icon: "plusCircle", hue: "blue", permissions: [],
      note: "Props are plain assignments. Change one and Alline redraws it — there is no render call.",
      code: [
        "let count = 0;",
        "",
        "const value = new AllineText({ text: '0', style: 'title', align: 'center' });",
        "const minus = new AllineButton({ text: 'Less', style: 'secondary' });",
        "const plus = new AllineButton('More');",
        "",
        "minus.onClick(() => { count--; value.text = String(count); });",
        "plus.onClick(() => { count++; value.text = String(count); });",
        "",
        "Alline.root.add(",
        "  new AllineCard({ title: 'Counter' }).add(",
        "    value,",
        "    new AllineRow({ gap: 2, justify: 'between' }).add(minus, plus),",
        "  ),",
        ");",
      ].join("\n"),
    },
    {
      id: "chart", label: "Live chart", icon: "chartUptrend", hue: "green", permissions: [],
      note: "Reassign a chart's values and it animates to the new shape. A live figure is just an assignment.",
      code: [
        "const days = ['M', 'T', 'W', 'T', 'F', 'S', 'S'];",
        "const chart = new AllineChart({",
        "  type: 'area',",
        "  color: 'blue',",
        "  title: 'Response time',",
        "  unit: 'ms',",
        "  labels: days,",
        "  values: [120, 96, 140, 88, 102, 76, 90],",
        "});",
        "",
        "const refresh = new AllineButton({ text: 'New data', style: 'secondary' });",
        "refresh.onClick(() => {",
        "  chart.values = days.map(() => 60 + Math.round(Math.random() * 100));",
        "});",
        "",
        "Alline.root.add(new AllineColumn({ gap: 3 }).add(chart, refresh));",
      ].join("\n"),
    },
    {
      id: "hello", label: "Remembers you", icon: "person", hue: "amber", permissions: ["storage"],
      note: "Storage is a permission the person grants. Type a name, save, then press Run again — it remembers.",
      code: [
        "async function main() {",
        "  await Alline.ready;",
        "",
        "  const hello = new AllineText({ text: 'Who are you?', style: 'heading' });",
        "  const name = new AllineField({ label: 'Your name', placeholder: 'Type your name' });",
        "  const save = new AllineButton('Save');",
        "",
        "  const stored = await Alline.Storage.get('name');",
        "  if (stored) hello.text = 'Welcome back, ' + stored + '!';",
        "",
        "  save.onClick(async () => {",
        "    await Alline.Storage.set('name', name.value.trim());",
        "    hello.text = 'Hello, ' + name.value.trim() + '!';",
        "  });",
        "",
        "  Alline.root.add(new AllineCard({ title: 'Hello' }).add(hello, name, save));",
        "}",
        "main();",
      ].join("\n"),
    },
  ];

  // ── runtime ─────────────────────────────────────────────────────────────
  var sdkText = null, host = null, store = new Map(), current = SAMPLES[0];

  function loadRuntime() {
    if (!document.querySelector("link[data-alline-runtime]")) {
      var l = document.createElement("link");
      l.rel = "stylesheet"; l.href = RUNTIME_CSS;
      l.setAttribute("data-alline-runtime", "1");
      document.head.append(l);
    }
    var rt = window.AllineRuntime ? Promise.resolve() : new Promise(function (res, rej) {
      var s = document.createElement("script");
      s.src = RUNTIME_JS; s.onload = res;
      s.onerror = function () { rej(new Error("Could not load the Mini App runtime.")); };
      document.head.append(s);
    });
    var sdk = sdkText ? Promise.resolve() : fetch(SDK_JS).then(function (r) { return r.text(); }).then(function (t) { sdkText = t; });
    return Promise.all([rt, sdk]);
  }

  function adapter(logEl) {
    function log(text, cls) {
      if (!logEl) return;
      var d = document.createElement("div");
      d.textContent = text;
      if (cls) d.className = cls;
      logEl.append(d);
      while (logEl.children.length > 40) logEl.firstChild.remove();
      logEl.scrollTop = logEl.scrollHeight;
    }
    return {
      platform: "preview",
      get theme() { return document.documentElement.classList.contains("is-dark") ? "dark" : "light"; },
      language: "en",
      insets: { top: 0, bottom: 0, left: 0, right: 0 },
      isGranted: function () { return true; },
      requestPermission: async function () { return true; },
      onError: function (err, where) { log(where + ": " + ((err && err.message) || err), "err"); },
      async invoke(api, args) {
        log("→ Alline." + api + "(" + args.map(function (a) { return JSON.stringify(a); }).join(", ") + ")", "call");
        switch (api) {
          case "User.getDisplayName": return "You";
          case "User.getUsername": return "you";
          case "User.getUserId": return "preview-user";
          case "User.getAvatar": return null;
          case "User.getLanguage": return "en";
          case "User.getTheme": return this.theme;
          case "Storage.get": return store.get(String(args[0]));
          case "Storage.set": store.set(String(args[0]), args[1]); return undefined;
          case "Storage.remove": store.delete(String(args[0])); return undefined;
          case "Storage.keys": return Array.from(store.keys());
          case "UI.setTitle": return undefined;
          case "UI.alert": return undefined;
          case "UI.confirm": return true;
          default: {
            var e = new Error("Alline." + api + " is not part of this preview.");
            e.code = "failed";
            throw e;
          }
        }
      },
    };
  }

  async function run(root) {
    var stage = root.querySelector("#mx-stage");
    var logEl = root.querySelector("#mx-log");
    var status = root.querySelector("#mx-status");
    status.textContent = "Starting the runtime…";
    try {
      await loadRuntime();
    } catch (e) {
      status.textContent = e.message;
      return;
    }
    if (host) { try { host.stop(); } catch (e) { void e; } host = null; }
    stage.replaceChildren();
    logEl.replaceChildren();
    host = window.AllineRuntime.launchMiniApp({
      manifest: {
        id: "com.alline.example." + current.id, name: current.label, version: "1.0.0",
        sdk: (window.DOCS_DATA && DOCS_DATA.sdkVersion) || "0.2.0",
        permissions: current.permissions, bundleHash: "preview",
      },
      bundle: current.code,
      sdkBundle: sdkText,
      adapter: adapter(logEl),
      container: stage,
    });
    status.textContent = "Running on Alline's runtime, in a sandbox in this tab.";
  }

  function paintSample(root) {
    root.querySelectorAll(".mx-tab").forEach(function (t) {
      var on = t.getAttribute("data-id") === current.id;
      t.classList.toggle("on", on);
      t.setAttribute("aria-selected", on ? "true" : "false");
    });
    root.querySelector("#mx-code").innerHTML = hl(current.code);
    root.querySelector("#mx-note").textContent = current.note;
    root.querySelector("#mx-perm").innerHTML = current.permissions.length
      ? '<span class="mx-chip t-amber">' + sf("lock") + "Needs <code>" + esc(current.permissions.join(", ")) + "</code></span>"
      : '<span class="mx-chip t-green">' + sf("checkmark") + "No permissions</span>";
  }

  // ── markup ──────────────────────────────────────────────────────────────
  function heroPhone() {
    return '<div class="mx-phone" aria-hidden="true"><div class="mx-screen">' +
      '<div class="mx-list">' +
        '<div class="mx-bar"><b>Chats</b>' + sf("pencil") + "</div>" +
        row("A", "sky", "Alex", "See you at seven?", "9:41") +
        '<div class="mx-row mx-approw">' + tile("stack3d", "blue", "sm") +
          "<div><b>Absurd Calculator</b><i>Mini App</i></div><span class=\"mx-tag\">App</span>" +
          '<span class="mx-tap"></span></div>' +
        row("D", "green", "Design team", "Sam: new mockups are up", "9:12") +
        row("J", "coral", "Jordan", "Sent a photo", "8:03") +
        row("M", "amber", "Maya", "Typing…", "7:55") +
      "</div>" +
      '<div class="mx-app">' +
        '<div class="mx-appbar"><span class="mx-back">' + sf("chevronLeft") + "</span><b>Absurd Calculator</b></div>" +
        '<div class="mx-card"><b>Today</b>' +
          '<div class="mx-bars"><span style="--h:38%"></span><span style="--h:74%"></span><span style="--h:52%"></span>' +
          '<span style="--h:92%"></span><span style="--h:64%"></span></div>' +
          '<div class="mx-labels"><span>M</span><span>T</span><span>W</span><span>T</span><span>F</span></div></div>' +
        '<div class="mx-card mx-field"><i>Amount</i><b>1,240</b></div>' +
        '<div class="mx-btns"><span class="mx-btn ghost">Clear</span><span class="mx-btn">Calculate</span></div>' +
      "</div>" +
    "</div></div>";
  }
  function row(initial, hue, name, line, time) {
    return '<div class="mx-row"><span class="mx-av t-' + hue + '">' + initial + "</span>" +
      "<div><b>" + esc(name) + "</b><i>" + esc(line) + "</i></div><span class=\"mx-time\">" + time + "</span></div>";
  }

  function reason(icon, hue, title, body) {
    return '<article class="mx-reason reveal">' + tile(icon, hue, "lg") + "<h3>" + title + "</h3><p>" + body + "</p></article>";
  }

  function idea(icon, hue, title, body, uses) {
    return '<article class="mx-idea reveal">' + tile(icon, hue) +
      "<h3>" + esc(title) + "</h3><p>" + esc(body) + "</p>" +
      '<div class="mx-uses">' + uses.map(function (u) { return "<code>" + esc(u) + "</code>"; }).join("") + "</div></article>";
  }

  function view(hostEl) {
    hostEl.innerHTML =
      '<div class="mx">' +

      // ── Hero ──
      '<section class="mx-hero"><div class="wrap mx-hero-in">' +
        '<div class="mx-hero-copy">' +
          '<span class="eyebrow"><span class="dot"></span> Alline Mini Apps</span>' +
          '<h1 class="mx-h1">Apps that live where people already are.</h1>' +
          '<p class="mx-lede">A Mini App sits in the Alline chat list, beside the conversations people open every day. ' +
            "You write one plain JavaScript file. Alline draws it natively on Android, iOS, the web and Windows — in the " +
            "person's theme, language and text size.</p>" +
          '<div class="hero-cta">' +
            '<a class="btn big" href="/docs/quickstart/mini-app">Build your first Mini App</a>' +
            '<a class="btn big ghost" href="#try">Try one live</a>' +
          "</div>" +
          '<ul class="mx-facts">' +
            "<li>" + sf("checkmark") + "One file, four platforms</li>" +
            "<li>" + sf("checkmark") + "No HTML, no CSS, no build step</li>" +
            "<li>" + sf("checkmark") + "Free to build and publish</li>" +
          "</ul>" +
        "</div>" +
        heroPhone() +
      "</div></section>" +

      // ── Why ──
      '<section class="sect alt"><div class="wrap">' +
        '<header class="sec-head reveal"><span class="kicker">Why build one</span>' +
          "<h2>The distribution is already done.</h2>" +
          "<p>Most apps spend their life asking to be installed and then asking to be opened. A Mini App skips both: " +
          "it is added from Discover in a tap and lives in the one list people check all day.</p></header>" +
        '<div class="mx-reasons">' +
          reason("bubbleLeft", "blue", "Right next to the conversation",
            "An added Mini App sits in the chat list, not behind a tab nobody opens. It is part of the place people already spend their day.") +
          reason("laptop", "sky", "Four platforms, one file",
            "The same bundle runs on Android, iOS, the web and Windows. No native toolchains, no per-platform release, no store review per device.") +
          reason("sparkles", "green", "Native from the first line",
            "Alline draws every component with each platform's own controls. Light and dark, text size, language and safe areas are handled for you.") +
          reason("lock", "amber", "Trust built in",
            "Every Mini App runs in a sandbox with no network and no reach into Alline. Sensitive access is a permission the person grants on Alline's own sheet.") +
          reason("arrowClockwise", "teal", "Ship without app updates",
            "Once a version is approved it reaches every client from Discover. Nobody waits for an Alline release, and neither do you.") +
          reason("dollarsign", "orange", "Built to earn",
            "Set prices for your apps in the console today; they apply the moment purchasing opens. Sponsorship is open to apply for now.") +
        "</div>" +
      "</div></section>" +

      // ── How it works ──
      '<section class="sect"><div class="wrap">' +
        '<header class="sec-head reveal"><span class="kicker">How it works</span>' +
          "<h2>You describe it. Alline draws it.</h2>" +
          "<p>Your code never touches a screen. It builds a tree of components; the changes cross the sandbox as plain data; " +
          "and each client turns them into its own native interface.</p></header>" +
        '<div class="mx-flow reveal" id="mx-flow">' +
          '<div class="mx-node">' +
            '<div class="mx-code-mini">' +
              '<div><span class="k">const</span> buy = <span class="k">new</span> <span class="f">AllineButton</span>(<span class="s">\'Buy\'</span>);</div>' +
              '<div>buy.<span class="f">onClick</span>(checkout);</div>' +
              '<div>Alline.root.<span class="f">add</span>(buy);</div>' +
            "</div>" +
            "<b>1 · Your code</b><span>Plain JavaScript that builds components and reacts to events.</span></div>" +
          '<div class="mx-wire"><i></i><i></i><i></i></div>' +
          '<div class="mx-node">' +
            '<div class="mx-sandbox">' + tile("shield", "teal", "lg") + "<code>{ add: button, text: 'Buy' }</code></div>" +
            "<b>2 · The sandbox</b><span>Changes leave as data. No DOM, no network, nothing else crosses.</span></div>" +
          '<div class="mx-wire"><i></i><i></i><i></i></div>' +
          '<div class="mx-node">' +
            '<div class="mx-devices">' +
              '<span class="t-green">' + sf("iphone") + "Android</span>" +
              '<span class="t-slate">' + sf("iphone") + "iOS</span>" +
              '<span class="t-blue">' + sf("globe") + "Web</span>" +
              '<span class="t-sky">' + sf("desktop") + "Windows</span>" +
            "</div>" +
            "<b>3 · Every client</b><span>Each draws a real button — Compose, SwiftUI or the web — in the person's theme.</span></div>" +
        "</div>" +
      "</div></section>" +

      // ── Try it ──
      '<section class="sect alt" id="try"><div class="wrap">' +
        '<header class="sec-head reveal"><span class="kicker">Try it live</span>' +
          "<h2>Real Mini Apps, running right here.</h2>" +
          "<p>Pick an example. The code on the left runs on Alline's actual Mini App runtime, in the same sandbox a phone uses — " +
          "press the buttons, it is the real thing.</p></header>" +
        '<div class="mx-try reveal">' +
          '<div class="mx-tabs" role="tablist" aria-label="Examples">' + SAMPLES.map(function (s) {
            return '<button type="button" class="mx-tab" role="tab" data-id="' + s.id + '">' + tile(s.icon, s.hue, "sm") + esc(s.label) + "</button>";
          }).join("") + "</div>" +
          '<div class="mx-try-grid">' +
            '<div class="mx-editor">' +
              '<div class="mx-editor-bar"><span>' + sf("doc") + "app.js</span><span id=\"mx-perm\"></span></div>" +
              '<pre><code id="mx-code"></code></pre>' +
              '<p class="mx-note" id="mx-note"></p>' +
            "</div>" +
            '<div class="mx-device">' +
              '<div class="mx-device-frame"><div class="mx-device-bar"><b>Preview</b>' +
                '<button type="button" class="mx-run" id="mx-run">' + sf("arrowClockwise") + "Run again</button></div>" +
                '<div class="mx-stage" id="mx-stage"></div></div>' +
              '<p class="mx-status" id="mx-status"></p>' +
              '<details class="mx-logwrap"><summary>Bridge log</summary><div class="mx-log" id="mx-log"></div></details>' +
            "</div>" +
          "</div>" +
        "</div>" +
      "</div></section>" +

      // ── Ideas ──
      '<section class="sect"><div class="wrap">' +
        '<header class="sec-head reveal"><span class="kicker">What you can build</span>' +
          "<h2>Small apps people come back to.</h2>" +
          "<p>Every idea below is buildable today with the SDK as it is — the APIs it would use are listed under it.</p></header>" +
        '<div class="mx-ideas">' +
          idea("checklist", "green", "Polls and sign-ups", "Collect votes or names from everyone who opens it, newest first.", ["Alline.Shared", "AllineList"]) +
          idea("chartUptrend", "blue", "Trackers and dashboards", "Habits, budgets or scores, charted and remembered per person.", ["Alline.Storage", "AllineChart"]) +
          idea("playFill", "coral", "Media feeds", "Let people pick photos or videos, upload them and play them back.", ["Alline.Media", "AllineVideo"]) +
          idea("bell", "amber", "Reminders", "Tools that nudge the person with a notification from your app.", ["Alline.Notifications", "AllineField"]) +
          idea("person2", "sky", "Things to do with friends", "Start from the person's Alline contacts instead of an empty invite form.", ["Alline.Contacts", "AllineDropdown"]) +
          idea("wrench", "teal", "Everyday utilities", "Calculators, converters and timers — instant, tiny and always one tap away.", ["AllineField", "AllineButton"]) +
        "</div>" +
      "</div></section>" +

      // ── Handled for you ──
      '<section class="sect alt"><div class="wrap mx-split">' +
        '<header class="sec-head reveal"><span class="kicker">Handled by Alline</span>' +
          "<h2>Everything you would otherwise rebuild.</h2>" +
          "<p>The parts every app needs and nobody wants to write again come with the platform — and stay current " +
          "every time Alline is redesigned, without you shipping a thing.</p>" +
          '<a class="btn ghost" href="/docs/mini-apps">How Mini Apps work</a></header>' +
        '<ul class="mx-handled reveal">' +
          handled("circleLeftHalf", "Light and dark", "Every component follows the person's theme.") +
          handled("globe", "Language", "Alline tells you the person's language; its own controls are already translated.") +
          handled("iphone", "Safe areas", "Notches, status bars and gesture handles are cleared before your app is laid out.") +
          handled("chevronLeft", "The way out", "A back control is drawn for you — or place your own with AllineBackButton.") +
          handled("lock", "Permission prompts", "Written from the person's side, drawn by Alline, revocable any time.") +
          handled("checkmarkCircle", "Review and listing", "A reviewer reads your source; approved apps appear in Discover everywhere.") +
        "</ul>" +
      "</div></section>" +

      // ── Path ──
      '<section class="sect"><div class="wrap">' +
        '<header class="sec-head reveal"><span class="kicker">From idea to Discover</span><h2>Four steps, no gatekeeping you can\'t see.</h2></header>' +
        '<ol class="mx-path">' +
          pathStep("doc", "blue", "Write", "An <code>alline.json</code> and one JavaScript file.", "/docs/quickstart/mini-app", "Quickstart") +
          pathStep("iphone", "sky", "Preview", "Run it in the Simulator, or beside your editor with LIVE preview.", "/docs/mini-apps/tooling", "Preview and debug") +
          pathStep("squareAndArrowUp", "amber", "Submit", "Drop the folder in, add an icon and a description.", "/create/mini-app", "Publish") +
          pathStep("checkmarkCircle", "green", "Ship", "A reviewer reads it; once approved it is in Discover on every client.", "/docs/mini-apps/publishing", "Review") +
        "</ol>" +
      "</div></section>" +

      // ── Close ──
      '<section class="sect alt"><div class="wrap"><div class="mx-close reveal">' +
        tile("stack3d", "blue", "xl") +
        "<h2>Your first Mini App is one file away.</h2>" +
        "<p>Building and publishing are free. Your Alline account is your developer account.</p>" +
        '<div class="hero-cta">' +
          '<a class="btn big" href="/docs/quickstart/mini-app">Start the quickstart</a>' +
          '<a class="btn big ghost" href="/docs/mini-apps/components">Browse the components</a>' +
        "</div>" +
      "</div></div></section>" +

      "</div>";

    // Try it.
    paintSample(hostEl);
    hostEl.querySelectorAll(".mx-tab").forEach(function (t) {
      t.addEventListener("click", function () {
        current = SAMPLES.filter(function (s) { return s.id === t.getAttribute("data-id"); })[0];
        paintSample(hostEl);
        run(hostEl);
      });
    });
    hostEl.querySelector("#mx-run").addEventListener("click", function () { run(hostEl); });

    // The runtime loads when the section comes near, not with the page.
    var tryEl = hostEl.querySelector("#try");
    var reveal = hostEl.querySelectorAll(".reveal, #mx-flow");
    if ("IntersectionObserver" in window) {
      var started = false;
      var io = new IntersectionObserver(function (entries) {
        entries.forEach(function (e) {
          if (!e.isIntersecting) return;
          if (e.target === tryEl) {
            if (!started) { started = true; run(hostEl); }
            return;
          }
          e.target.classList.add("in");
          io.unobserve(e.target);
        });
      }, { rootMargin: "0px 0px -10% 0px" });
      reveal.forEach(function (el) { io.observe(el); });
      io.observe(tryEl);
    } else {
      reveal.forEach(function (el) { el.classList.add("in"); });
      run(hostEl);
    }
    return function stop() { if (host) { try { host.stop(); } catch (e) { void e; } host = null; } };
  }

  function handled(icon, title, body) {
    return '<li><span class="mx-hic">' + sf(icon) + "</span><div><b>" + esc(title) + "</b><span>" + esc(body) + "</span></div></li>";
  }
  function pathStep(icon, hue, title, body, href, link) {
    return '<li class="mx-step reveal">' + tile(icon, hue, "lg") + "<h3>" + esc(title) + "</h3><p>" + body + "</p>" +
      '<a href="' + href + '">' + esc(link) + " " + sf("arrowRight") + "</a></li>";
  }

  return { view: view };
})();
