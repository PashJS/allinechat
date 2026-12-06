/**
 * Alline Developer — documentation (/docs).
 *
 * Public: readable without signing in, because docs are what someone reads
 * before they decide to sign up.
 *
 * Prose is written here by hand. Every reference TABLE — components, APIs,
 * permissions, error codes, plan limits — is drawn from window.DOCS_DATA,
 * which miniapps/tools/codegen-docs.ts generates from the SDK registry and the
 * server source. Run `npm run docs` in miniapps/ after changing either.
 */
window.DevDocs = (function () {
  "use strict";

  var D = window.DOCS_DATA || { components: [], apis: [], permissions: [], declarable: [], miniAppErrors: [], apiErrors: [], plans: { free: {}, pro: {} } };
  var BASE = "https://allinechat.com";

  // ── helpers ──────────────────────────────────────────────────────────────
  function esc(v) {
    return String(v == null ? "" : v).replace(/[&<>"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
  }
  function sf(n) { return window.SF ? window.SF.icon(n) : ""; }
  function tile(icon, hue, size) {
    return window.DevConsole ? DevConsole.tile(icon, hue, size) : "";
  }
  function slug(t) {
    return String(t).toLowerCase().replace(/<[^>]+>/g, "").replace(/[^a-z0-9]+/g, "-").replace(/^-|-$/g, "");
  }
  function num(n) { return Number(n).toLocaleString("en-US"); }
  function bytes(b) {
    var GB = 1024 * 1024 * 1024;
    if (b >= 1024 * GB) return b / (1024 * GB) + " TB";
    if (b >= GB) return b / GB + " GB";
    return b / (1024 * 1024) + " MB";
  }
  /** Inline code in prose: `like this`. */
  function md(s) { return esc(s).replace(/`([^`]+)`/g, "<code>$1</code>"); }

  /** A tiny highlighter for the three languages the docs show. */
  function hl(lang, src) {
    var re = lang === "bash"
      ? /(#[^\n]*)|("(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*')|(\b\d+\b)|(\b(?:curl|npm|node|export)\b)/g
      : lang === "json"
        ? /()("(?:\\.|[^"\\])*")|(\b-?\d+(?:\.\d+)?\b)|(\btrue\b|\bfalse\b|\bnull\b)/g
        : /(\/\/[^\n]*|\/\*[\s\S]*?\*\/)|("(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*'|`(?:\\.|[^`\\])*`)|(\b\d[\d_]*(?:\.\d+)?\b)|(\b(?:const|let|var|async|await|function|return|new|if|else|try|catch|finally|import|from|export|true|false|null|undefined|typeof|of|for|throw|class|extends)\b)/g;
    var out = "", last = 0, m;
    while ((m = re.exec(src))) {
      if (m.index === re.lastIndex) { re.lastIndex++; continue; }
      out += esc(src.slice(last, m.index));
      var cls = m[1] ? "c-c" : m[2] ? "c-s" : m[3] ? "c-n" : "c-k";
      out += '<span class="' + cls + '">' + esc(m[0]) + "</span>";
      last = m.index + m[0].length;
    }
    return out + esc(src.slice(last));
  }
  function code(lang, src, title) {
    src = src.replace(/^\n+|\s+$/g, "");
    return '<div class="dx-code"><div class="dx-code-bar"><span>' + esc(title || lang) + "</span>" +
      '<button type="button" class="dx-copy" data-copy aria-label="Copy code">' + sf("copy") + "<span>Copy</span></button></div>" +
      "<pre><code>" + hl(lang, src) + "</code></pre></div>";
  }
  function note(kind, html) {
    var ic = { info: ["info", "blue"], tip: ["checkmarkCircle", "green"], warn: ["warning", "amber"], danger: ["warning", "coral"] }[kind];
    return '<div class="dx-note dx-' + kind + '">' + tile(ic[0], ic[1], "sm") + "<div>" + html + "</div></div>";
  }
  function table(head, rows) {
    return '<div class="dx-table"><table><thead><tr>' + head.map(function (h) { return "<th>" + h + "</th>"; }).join("") +
      "</tr></thead><tbody>" + rows.map(function (r) {
        return "<tr" + (r.id ? ' id="' + esc(r.id) + '"' : "") + ">" + (r.cells || r).map(function (c) { return "<td>" + c + "</td>"; }).join("") + "</tr>";
      }).join("") + "</tbody></table></div>";
  }
  function cards(list) {
    return '<div class="dx-cards">' + list.map(function (c) {
      return '<a class="dx-card" href="' + c.href + '">' + tile(c.icon, c.hue) +
        "<b>" + esc(c.title) + "</b><span>" + esc(c.body) + "</span></a>";
    }).join("") + "</div>";
  }
  function steps(list) {
    return '<ol class="dx-steps">' + list.map(function (s) {
      return "<li><div><h3>" + s[0] + "</h3>" + s[1] + "</div></li>";
    }).join("") + "</ol>";
  }
  function badge(text, hue) { return '<span class="dx-badge t-' + (hue || "slate") + '">' + esc(text) + "</span>"; }
  function h2(t) { return '<h2 id="' + slug(t) + '">' + t + "</h2>"; }
  function h3(t, id) { return '<h3 id="' + (id || slug(t)) + '">' + t + "</h3>"; }

  // ── generated sections ───────────────────────────────────────────────────
  function componentsRef() {
    return D.components.filter(function (c) { return !c.planned; }).map(function (c) {
      var shape = c.container ? badge("Container", "teal") : badge("Leaf", "slate");
      var short = c.shorthand
        ? "<p>Shorthand: <code>new " + esc(c.name) + "(" + (c.shorthand.type === "string" ? "'…'" : "…") +
          ")</code> sets <code>" + esc(c.shorthand.prop) + "</code>.</p>"
        : c.variadic
          ? "<p>Shorthand: <code>new " + esc(c.name) + "('A', 'B', …)</code> sets <code>" + esc(c.variadic.prop) + "</code>.</p>"
          : "";
      return '<section class="dx-ref">' + h3('<code>' + esc(c.name) + "</code>", c.name) +
        '<div class="dx-ref-meta">' + shape + badge("Since " + c.since, "blue") + "</div>" +
        "<p>" + md(c.summary) + "</p>" + short +
        (c.props.length ? table(["Prop", "Type", ""], c.props.map(function (p) {
          return ["<code>" + esc(p.name) + "</code>" + (p.optional ? "" : ' <span class="dx-req">required</span>'),
            '<code class="dx-type">' + esc(p.type) + "</code>", md(p.doc)];
        })) : "") +
        (c.events.length ? "<p><b>Events</b></p><ul>" + c.events.map(function (e) {
          var fn = "on" + e.name.charAt(0).toUpperCase() + e.name.slice(1);
          return "<li><code>" + fn + "(handler)</code> — " + md(e.doc) + "</li>";
        }).join("") + "</ul>" : "") +
        "</section>";
    }).join("");
  }

  function apisRef() {
    var groups = {};
    D.apis.forEach(function (a) {
      var ns = a.name.split(".")[0];
      (groups[ns] = groups[ns] || []).push(a);
    });
    return Object.keys(groups).map(function (ns) {
      return h2("Alline." + ns) + groups[ns].map(function (a) {
        var sig = "Alline." + a.name + "(" + a.params.map(function (p) {
          return p.name + (p.optional ? "?" : "") + ": " + p.type;
        }).join(", ") + "): Promise<" + a.returns + ">";
        return '<section class="dx-ref" id="' + esc(a.name) + '">' +
          '<pre class="dx-sig"><code>' + esc(sig) + "</code></pre>" +
          '<div class="dx-ref-meta">' +
          (a.permission ? badge("Needs " + a.permission, "amber") : badge("No permission", "green")) +
          (a.planned ? badge("Not available yet", "coral") : badge("Since " + a.since, "blue")) + "</div>" +
          "<p>" + md(a.summary) + "</p>" +
          (a.params.length ? table(["Parameter", "Type", ""], a.params.map(function (p) {
            return ["<code>" + esc(p.name) + "</code>" + (p.optional ? "" : ' <span class="dx-req">required</span>'),
              '<code class="dx-type">' + esc(p.type) + "</code>", md(p.doc)];
          })) : "") +
          (a.note ? note("info", md(a.note)) : "") +
          "</section>";
      }).join("");
    }).join("");
  }

  function permissionsRef() {
    return table(["Permission", "What the person is asked", "What it allows", "Available"], D.permissions.map(function (p) {
      var live = D.declarable.indexOf(p.id) >= 0;
      return { id: "perm-" + p.id, cells: ["<code>" + esc(p.id) + "</code>", esc(p.prompt), esc(p.detail),
        live ? badge("Yes", "green") : badge("Reserved", "slate")] };
    }));
  }

  function apiErrorsRef() {
    var order = ["authentication_error", "permission_error", "invalid_request", "not_found", "rate_limit_error", "quota_error", "service_disabled", "conflict", "server_error"];
    var by = {};
    D.apiErrors.forEach(function (e) { (by[e.type] = by[e.type] || []).push(e); });
    return order.filter(function (t) { return by[t]; }).map(function (t) {
      return h2("<code>" + t + "</code>") + table(["Code", "HTTP", "Message"], by[t].map(function (e) {
        return { id: e.code, cells: ['<a class="dx-anchor" href="#' + esc(e.code) + '"><code>' + esc(e.code) + "</code></a>",
          e.status.join(", "), md(e.message)] };
      }));
    }).join("");
  }

  function limitsRef() {
    var f = D.plans.free || {}, p = D.plans.pro || {};
    var rows = [
      ["Requests per month", num(f.requestsPerMonth), num(p.requestsPerMonth)],
      ["Requests per minute (sustained)", num(f.perMinute), num(p.perMinute)],
      ["Burst", num(f.burst), num(p.burst)],
      ["Users per project", num(f.maxUsers), num(p.maxUsers)],
      ["Storage", bytes(f.storageBytes), bytes(p.storageBytes)],
      ["Largest file", bytes(f.maxFileBytes), bytes(p.maxFileBytes)],
      ["Database documents", num(f.maxDocuments), num(p.maxDocuments)],
      ["Database size", bytes(f.databaseBytes), bytes(p.databaseBytes)],
    ];
    return table(["", "Free", "Developer+"], rows.map(function (r) { return [esc(r[0]), r[1], "<b>" + r[2] + "</b>"]; }));
  }

  // ── pages ────────────────────────────────────────────────────────────────
  var PAGES = [
    // ── Getting started ──
    {
      slug: "", group: "Getting started", title: "Introduction", icon: "book", hue: "blue",
      lede: "Everything you need to build on Alline: Mini Apps that run inside Alline Chat, and Alline APIs that run inside your own app.",
      body: function () {
        return h2("Two products, one account") +
          "<p>Your Alline account is your developer account. There is nothing else to sign up for — log in to the console with your Alline user ID and both products are there.</p>" +
          cards([
            { href: "/docs/mini-apps", icon: "stack3d", hue: "blue", title: "Mini Apps", body: "JavaScript apps that live in the Alline chat list and run on Android, iOS, web and desktop." },
            { href: "/docs/apis", icon: "serverRack", hue: "teal", title: "Alline APIs", body: "Auth, users, messaging, storage, a database and notifications for your own product." },
          ]) +
          "<p>They share the console and nothing else. A Mini App runs <em>inside</em> Alline and never sees an API key; Alline APIs run inside <em>your</em> website, app or server and have nothing to do with the chat client.</p>" +
          h2("Start here") +
          cards([
            { href: "/docs/quickstart/mini-app", icon: "bolt", hue: "green", title: "Build your first Mini App", body: "A manifest, eighty lines of JavaScript, running in the Simulator." },
            { href: "/docs/quickstart/api", icon: "curlybraces", hue: "sky", title: "Make your first API call", body: "Create a project, take its keys, send a message." },
            { href: "/docs/mini-apps/components", icon: "overview", hue: "orange", title: "Component reference", body: "Every component, prop and event the SDK has." },
            { href: "/docs/apis/rest", icon: "list", hue: "amber", title: "REST reference", body: "Every Alline APIs endpoint, with the key it needs." },
          ]) +
          h2("How these docs are kept honest") +
          "<p>The reference tables — components, APIs, permissions, error codes and plan limits — are generated from the code that enforces them, not typed by hand. If a table says a prop exists, the runtime accepts it; if it says a call needs a permission, Alline refuses it without one.</p>" +
          '<p class="dx-meta">Reference generated ' + esc(D.generated || "") + " from SDK " + esc(D.sdkVersion || "") + ".</p>";
      },
    },
    {
      slug: "quickstart/mini-app", group: "Getting started", title: "Build your first Mini App", icon: "bolt", hue: "green",
      lede: "From an empty folder to an app running on Alline's real runtime, in about ten minutes.",
      body: function () {
        return h2("What you are making") +
          "<p><b>Hello</b> asks for a name, saves it, and greets you by it the next time you open the app. It is the starter example that ships with the SDK, and it uses the three things nearly every Mini App does: components, an event handler and storage.</p>" +
          steps([
            ["Create the folder", "<p>Make a folder with two files in it. The manifest says what the app is and what it may do:</p>" +
              code("json", '{\n  "id": "com.example.hello",\n  "name": "Hello",\n  "version": "1.0.0",\n  "entry": "app.js",\n  "permissions": ["storage"]\n}', "alline.json") +
              "<p><code>storage</code> is declared because the app saves the name. Calling <code>Alline.Storage</code> without declaring it fails with <code>permission_not_declared</code>.</p>"],
            ["Write the app", "<p>There is no HTML and no CSS. <code>Alline</code> and the <code>Alline*</code> component classes already exist when your file runs; you create components and add them to <code>Alline.root</code>.</p>" +
              code("js", [
                "async function main() {",
                "  await Alline.ready;                 // context and permissions have arrived",
                "  Alline.UI.setTitle('Hello');",
                "",
                "  const name = new AllineField({ label: 'Your name', maxLength: 40 });",
                "  const greeting = new AllineText({ text: '', muted: true });",
                "  const save = new AllineButton('Save');",
                "",
                "  const stored = await Alline.Storage.get('name');",
                "  if (typeof stored === 'string') greeting.text = 'Welcome back, ' + stored + '.';",
                "",
                "  save.onClick(async () => {",
                "    save.loading = true;",
                "    try {",
                "      await Alline.Storage.set('name', name.value.trim());",
                "      greeting.text = 'Saved. Hello, ' + name.value.trim() + '!';",
                "    } catch (err) {",
                "      if (err.code === 'permission_denied') await Alline.UI.alert('Hello needs permission to save.');",
                "      else throw err;",
                "    } finally {",
                "      save.loading = false;",
                "    }",
                "  });",
                "",
                "  Alline.root.add(",
                "    new AllineCard({ title: 'Try it' }).add(name, greeting, save),",
                "  );",
                "}",
                "",
                "main();",
              ].join("\n"), "app.js") +
              "<p>Props take effect the moment you assign them — <code>greeting.text = …</code> updates the screen. There is no render call.</p>"],
            ["Run it", "<p>Open the <a href=\"/simulator\">Simulator</a> in the console and choose the folder. It runs on the same runtime, SDK and sandbox a phone uses, with a log of every call the app makes. Nothing is uploaded.</p>" +
              "<p>With Developer+, the VS Code extension's <b>LIVE preview</b> does the same beside your editor and relaunches on every save. See <a href=\"/docs/mini-apps/tooling\">Preview and debug</a>.</p>"],
            ["Publish it", "<p>When it works, open <a href=\"/create/mini-app\">Publish</a>, drop the folder in, add an icon and a description, and submit. A reviewer reads the source; once approved it appears in Discover on every client. See <a href=\"/docs/mini-apps/publishing\">Publishing and review</a>.</p>"],
          ]) +
          note("tip", "The full Hello example lives in the SDK repository at <code>miniapps/examples/hello</code>, alongside a calculator and the Clips app.");
      },
    },
    {
      slug: "quickstart/api", group: "Getting started", title: "Make your first API call", icon: "curlybraces", hue: "sky",
      lede: "Create a project, take its keys, and send a message between two of your users.",
      body: function () {
        return steps([
          ["Create a project", "<p>In the console, open <a href=\"/platform/projects\">Alline APIs → Projects</a> and press <b>Create</b>. Pick a service; Alline shows you a <b>publishable key</b> (<code>alline_pk_live_…</code>) and a <b>secret key</b> (<code>alline_sk_live_…</code>).</p>" +
            note("danger", "<b>The secret key is shown once.</b> It is stored hashed and cannot be shown again — only rotated. Put it in your server's environment now.")],
          ["Install the SDK", code("bash", "npm install @alline/sdk\n# realtime events — optional, but you almost certainly want it\nnpm install socket.io-client")],
          ["Mint a token for your user, on your server", "<p>Alline does not need to know who your users are. Your server vouches for them with the secret key and hands the browser a short-lived token:</p>" +
            code("js", [
              'import { Alline } from "@alline/sdk";',
              "const alline = new Alline({ secretKey: process.env.ALLINE_SECRET_KEY });",
              "",
              'app.post("/alline-token", async (req, res) => {',
              "  const me = await yourOwnAuth(req);          // however you already sign people in",
              "  const { token } = await alline.auth.createToken({",
              "    userId: me.id,                             // your id; the Alline user is created on first use",
              "    displayName: me.name,",
              "  });",
              "  res.json({ token });",
              "});",
            ].join("\n"), "server.js")],
          ["Send a message, from the browser", code("js", [
            'import { Alline } from "@alline/sdk";',
            'const alline = new Alline({ publicKey: "alline_pk_live_…" });',
            "",
            'const { token } = await fetch("/alline-token", { method: "POST" }).then(r => r.json());',
            "alline.auth.setToken(token);",
            "",
            'const chat = await alline.messages.createConversation({ participants: ["usr_…"] });',
            'await chat.send("Hello!");',
            'chat.on("message", m => console.log(m));',
          ].join("\n"), "app.js")],
        ]) +
          note("info", "Prototyping with no backend? Turn on anonymous sign-in for the project and call <code>alline.auth.signInAnonymously()</code> instead of minting tokens. See <a href=\"/docs/apis/authentication\">Authentication</a>.") +
          h2("The same call without the SDK") +
          "<p>Nothing is SDK-only. Every service is plain HTTPS:</p>" +
          code("bash", "curl " + BASE + "/v1/messages/conversations \\\n  -H \"Authorization: Bearer alline_sk_live_…\" \\\n  -H \"X-Alline-Act-As: usr_123\" \\\n  -H \"Content-Type: application/json\" \\\n  -d '{\"participants\":[\"usr_456\"]}'");
      },
    },

    // ── Mini Apps ──
    {
      slug: "mini-apps", group: "Mini Apps", title: "How Mini Apps work", icon: "stack3d", hue: "blue",
      lede: "A Mini App is plain JavaScript that describes an interface. Alline draws it with each platform's own controls.",
      body: function () {
        return h2("You write logic, Alline draws") +
          "<p>A Mini App has no HTML, no CSS and no DOM. You construct components — <code>new AllineButton('Save')</code> — and add them to <code>Alline.root</code>. Alline turns that tree into Compose on Android, SwiftUI on iOS and DOM on the web, in the person's theme, text size and language.</p>" +
          "<p>There is no way to inject styling, and that is deliberate: it is what makes every Mini App look like part of Alline and survive an Alline redesign untouched.</p>" +
          code("js", "const name = new AllineField({ label: 'Your name' });\nconst save = new AllineButton('Save');\nsave.onClick(async () => {\n  await Alline.Storage.set('name', name.value);\n  await Alline.UI.alert('Saved');\n});\nAlline.root.add(name, save);") +
          h2("Components") +
          "<p>Every component is created with <code>new</code>. A single string is shorthand for its main prop. Props are plain assignments that take effect immediately, and containers (<code>AllineCard</code>, <code>AllineColumn</code>, <code>AllineRow</code>, <code>AllineList</code>, <code>AllineModal</code>, <code>AllineFooter</code>) accept children through <code>.add()</code>, which returns the container so calls chain.</p>" +
          code("js", "const chart = new AllineChart({ type: 'bar', values: [12, 28, 19, 34] });\nchart.values = [14, 30, 22, 40];      // animates to the new shape\n\nAlline.root.add(\n  new AllineColumn({ gap: 4 }).add(\n    new AllineText({ text: 'This week', style: 'heading' }),\n    chart,\n  ),\n);") +
          '<p>See the <a href="/docs/mini-apps/components">component reference</a> for every prop and event.</p>' +
          h2("The sandbox") +
          "<p>A Mini App runs in an isolated frame with an opaque origin. It cannot reach the network, the page around it, or any data Alline did not hand it. Everything it can do goes through <code>Alline.*</code>, and anything sensitive is a permission the person grants.</p>" +
          h2("Rules that will bite you") +
          "<ul>" +
          "<li><b>No network.</b> The sandbox has <code>default-src 'none'</code>: <code>fetch</code>, <code>XMLHttpRequest</code> and WebSocket do not work. Shared data goes through <code>Alline.Shared</code>; files through <code>Alline.Media</code>.</li>" +
          "<li><b>No DOM.</b> There is no <code>document</code>. Build UI with components.</li>" +
          "<li><b>Props must be JSON.</b> Functions, class instances and DOM objects are rejected.</li>" +
          "<li><b>Arrays compare by value.</b> Reassigning an array with new contents updates the UI, so <code>chart.values = data</code> works after <code>data.push(…)</code>.</li>" +
          "<li><b>A leaf takes no children.</b> Only containers accept <code>.add()</code>.</li>" +
          "<li><b>Unknown props throw.</b> A typo is an error, not a silent no-op.</li>" +
          "<li><b>Insets are already applied.</b> Your app is laid out inside the safe area; do not pad by <code>Alline.insets</code> again.</li>" +
          "</ul>" +
          h2("Lifecycle") +
          "<p>Await <code>Alline.ready</code> before calling APIs from the top level of your file. Alline tells you when the app is backgrounded so you can save state:</p>" +
          code("js", "Alline.on('pause', () => Alline.Storage.set('draft', editor.value));\nAlline.on('resume', refresh);\nAlline.on('stop', () => { /* last chance — keep it short */ });");
      },
    },
    {
      slug: "mini-apps/manifest", group: "Mini Apps", title: "The manifest", icon: "doc", hue: "slate",
      lede: "alline.json sits at the root of your folder and says what the app is, where its code starts and what it may do.",
      body: function () {
        return code("json", '{\n  "id": "com.example.weather",\n  "name": "Weather",\n  "version": "1.2.0",\n  "entry": "app.js",\n  "sdk": "' + esc(D.sdkVersion) + '",\n  "permissions": ["storage", "notifications"],\n  "tagline": "Today, at a glance",\n  "category": "Utilities",\n  "description": "What it does, and who it is for.",\n  "publish": true\n}', "alline.json") +
          h2("Fields") +
          table(["Field", ""], [
            ["<code>id</code>", "Reverse-DNS identifier, e.g. <code>com.example.weather</code>. Submitting again with the same id is a new <b>version</b> of the same app, not a second listing."],
            ["<code>name</code>", "Shown in Discover and the chat list. The Publish form prefills from it; what you type there is what is listed."],
            ["<code>version</code>", "<code>1.0</code> or <code>1.0.0</code>. Anything else is refused at submission."],
            ["<code>entry</code>", "The file Alline runs. Defaults to <code>app.js</code>. It must be in the folder."],
            ["<code>permissions</code>", 'Every permission the app\'s calls need. See <a href="/docs/mini-apps/permissions">Permissions</a>.'],
            ["<code>sdk</code>", "The SDK version the app was written against."],
            ["<code>tagline</code>, <code>category</code>, <code>description</code>", "Store copy. Used to prefill the Publish form."],
            ["<code>publish</code>", "Set to <code>true</code> to mark a build as eligible for the store."],
          ]) +
          h2("Permissions are declared up front") +
          "<p>A call whose permission is not in the manifest fails with <code>permission_not_declared</code> before the person is ever asked. Declaring a permission does not grant it — the person still decides the first time you use it.</p>" +
          note("info", "Declare only what you call. Reviewers check that every declared permission is used.");
      },
    },
    {
      slug: "mini-apps/components", group: "Mini Apps", title: "Components", icon: "overview", hue: "orange",
      lede: "Every component in the Mini App SDK, its props and its events. Generated from the SDK registry.",
      body: function () {
        return note("info", "Containers accept children with <code>.add(...)</code>, which returns the container so calls chain. Leaves take no children.") + componentsRef();
      },
    },
    {
      slug: "mini-apps/sdk", group: "Mini Apps", title: "The Alline global", icon: "puzzlepiece", hue: "orange",
      lede: "Context, lifecycle and every API a Mini App can call. Generated from the SDK registry.",
      body: function () {
        return h2("Context") +
          table(["Property", ""], [
            ["<code>Alline.ready</code>", "A promise that resolves once Alline has handed over context and permissions."],
            ["<code>Alline.root</code>", "The root container. Add your components to it."],
            ["<code>Alline.platform</code>", "Which platform Alline is running on."],
            ["<code>Alline.theme</code>", "<code>'light'</code> or <code>'dark'</code>. Components already follow it."],
            ["<code>Alline.language</code>", "The person's language as a BCP-47 tag."],
            ["<code>Alline.insets</code>", "Safe-area insets, already applied. Reported, not to be padded again."],
            ["<code>Alline.permissions</code>", "Permissions the person has granted. Use it to hide UI — Alline still checks every call."],
            ["<code>Alline.version</code>", "The SDK version."],
            ["<code>Alline.on(event, fn)</code> / <code>off</code>", "Lifecycle: <code>'pause'</code>, <code>'resume'</code>, <code>'stop'</code>."],
            ["<code>Alline.Error</code>", 'The class every rejected call throws, with a <code>.code</code>. See <a href="/docs/mini-apps/errors">Errors</a>.'],
          ]) +
          "<p>Every API returns a promise. A call whose permission is denied <b>rejects</b> — it never resolves with a default, so you can tell “no data” from “not allowed”.</p>" +
          apisRef();
      },
    },
    {
      slug: "mini-apps/permissions", group: "Mini Apps", title: "Permissions", icon: "lock", hue: "amber",
      lede: "What a Mini App may ask for, and exactly what the person is told. Generated from the SDK registry.",
      body: function () {
        return "<p>Declare permissions in <code>alline.json</code>. Alline asks the person the first time you make a call that needs one, and again if they revoke it. You cannot prompt, word or pre-empt the request — the sheet is Alline's, written from the person's point of view.</p>" +
          permissionsRef() +
          note("info", "<b>Reserved</b> permissions are part of the agreed design but have no API behind them yet, so a manifest cannot declare them. They become available when their APIs ship.");
      },
    },
    {
      slug: "mini-apps/errors", group: "Mini Apps", title: "Errors", icon: "warning", hue: "coral",
      lede: "Every rejected Alline call throws an Alline.Error with a machine-readable code.",
      body: function () {
        return code("js", "try {\n  await Alline.Contacts.getList();\n} catch (err) {\n  if (err instanceof Alline.Error && err.code === 'permission_denied') {\n    showEmptyState();\n  } else {\n    throw err;\n  }\n}") +
          "<p>Branch on <code>err.code</code>, never on the message text.</p>" +
          table(["Code", "Meaning"], D.miniAppErrors.map(function (e) {
            return { id: e.code, cells: ["<code>" + esc(e.code) + "</code>", md(e.doc)] };
          }));
      },
    },
    {
      slug: "mini-apps/tooling", group: "Mini Apps", title: "Preview and debug", icon: "iphone", hue: "sky",
      lede: "Three ways to see your app before anyone else does.",
      body: function () {
        return h2("Simulator") +
          "<p>The console's <a href=\"/simulator\">Simulator</a> runs a folder from your disk through the same runtime, SDK and sandbox a phone uses, in a resizable phone frame with a light/dark switch and a log of every call across the sandbox boundary. The folder is read in your browser and never uploaded. Free on every account.</p>" +
          h2("VS Code extension") +
          '<p>Install <a href="https://marketplace.visualstudio.com/items?itemName=AllineChat.alline-dev" target="_blank" rel="noopener">Alline Dev</a> and connect it with your Alline user ID (<b>Settings → Account → User ID</b>). Commands:</p>' +
          table(["Command", "What it does", ""], [
            ["<code>Alline: Open LIVE preview</code>", "Runs the Mini App in this folder beside your code and relaunches on every save. Entry points go through the same bundler as the publishing toolchain, so imports, multiple files and TypeScript work, and a compile error names the file, line and column.", badge("Developer+", "blue")],
            ["<code>Alline: Add my mini-app to my chatlists</code>", "Pushes the app to your own chat list on every device, badged <b>Debug</b>, updating live as you save. Visible only to you.", badge("Developer+", "blue")],
            ["<code>Alline: Remove Mini App from Chat List</code>", "Takes the debug build back out.", ""],
            ["<code>Alline: Add ALLINE_SKILL.md to this workspace</code>", "Writes the full SDK reference into your workspace so an AI assistant knows every component, call and permission.", ""],
            ["<code>Alline: Open Alline Chat</code>", "The full Alline client in an editor tab.", ""],
            ["<code>Alline: Disconnect account</code>", "Signs out and forgets the session.", ""],
          ]) +
          note("warn", "<b>Your user ID is a credential.</b> Anyone who has it can sign in as you from the extension. Sessions it creates appear in Alline under <b>Settings → Active Sessions</b> and can be revoked there.") +
          h2("Reading the bridge log") +
          "<p>Both the Simulator and LIVE preview log every call your app makes, the permission it needed and how it ended. When a call fails, the log shows the <a href=\"/docs/mini-apps/errors\">error code</a> — usually the fastest way to tell a missing manifest entry (<code>permission_not_declared</code>) from a person saying no (<code>permission_denied</code>).</p>";
      },
    },
    {
      slug: "mini-apps/publishing", group: "Mini Apps", title: "Publishing and review", icon: "squareAndArrowUp", hue: "green",
      lede: "How a folder becomes a listing in Discover.",
      body: function () {
        return h2("Submitting") +
          "<p>Open <a href=\"/create/mini-app\">Publish</a> in the console and choose the folder that <em>contains</em> <code>alline.json</code>. The form prefills from the manifest. You need:</p>" +
          "<ul><li>the folder, with <code>alline.json</code> and its entry file,</li><li>a square icon, at least 512×512 — it is what people tap,</li><li>a name, a version like <code>1.0.0</code> and a description,</li><li>to accept the Terms of Service and confirm you are 18+ or have a guardian controlling the account.</li></ul>" +
          "<p>Up to six screenshots and a changelog are optional.</p>" +
          h2("Limits") +
          table(["", ""], [
            ["Files in the folder", "200"],
            ["Total submission, including icon and screenshots", "8 MB"],
            ["Entry file", "A single bundle. An entry that still contains <code>import</code> or <code>export</code> is refused — LIVE preview and <code>node miniapps/build.js</code> both write the bundled file to upload."],
          ]) +
          h2("Review") +
          "<p>A reviewer reads your source. Review usually takes a few days, and every submission shows its state in <a href=\"/projects\">My Mini Apps</a>:</p>" +
          table(["State", ""], [
            ['<span class="st st-in_review">Verifying</span>', "Waiting for, or with, a reviewer."],
            ['<span class="st st-approved">Approved</span>', "Live in Discover on every client — no app update needed."],
            ['<span class="st st-rejected">Changes needed</span>', "The reviewer's note says what to change. It appears on the app in My Mini Apps."],
          ]) +
          note("tip", "Resubmitting with the same <code>id</code> is a new version of the same app, not a second listing. Bump <code>version</code> and send it again.") +
          h2("What reviewers look for") +
          "<ul><li>Every declared permission is used, and used for what the listing says.</li><li>The listing describes what the app actually does.</li><li>Nothing in the source tries to escape the sandbox or impersonate Alline.</li></ul>";
      },
    },

    // ── Alline APIs ──
    {
      slug: "apis", group: "Alline APIs", title: "Concepts", icon: "serverRack", hue: "teal",
      lede: "Projects, keys, user tokens and services — the four ideas behind every Alline APIs call.",
      body: function () {
        return h2("Projects") +
          "<p>A project is one product of yours: its users, conversations, files and documents, its keys and its plan. Data never crosses projects. Create them under <a href=\"/platform/projects\">Alline APIs → Projects</a>.</p>" +
          h2("Two keys") +
          table(["Key", "Where it belongs", "What it can do"], [
            ["<code>alline_pk_live_…</code><br>" + badge("publishable", "blue"), "Browsers, mobile apps — anywhere your users can see it.", "Acts as <b>one</b> user: whoever the user token names. Refused from origins not on the project's allowlist."],
            ["<code>alline_sk_live_…</code><br>" + badge("secret", "coral"), "Your server, and nowhere else.", "Full project access. May act as any user."],
          ]) +
          note("danger", "<b>Never ship the secret key to a client.</b> The SDK throws if it sees one in a browser; the server refuses any request that presents a secret key with a browser <code>Origin</code> or <code>Referer</code> (<a href=\"/docs/apis/errors#secret_key_in_browser\"><code>secret_key_in_browser</code></a>); and the console shows it exactly once. If one leaks, revoke it — revocation applies on the next request.") +
          h2("Acting as a user") +
          "<p>Most calls happen on behalf of one of your users. There are two ways to say which:</p>" +
          code("bash", "Authorization: Bearer alline_pk_live_…\nX-Alline-User-Token: alline_ut_…      # a token your server minted\n\nAuthorization: Bearer alline_sk_live_…\nX-Alline-Act-As: usr_…                # secret key only") +
          "<p>A call that needs a user and names none fails with <a href=\"/docs/apis/errors#user_required\"><code>user_required</code></a>. See <a href=\"/docs/apis/authentication\">Authentication</a>.</p>" +
          h2("Services") +
          "<p>Each project switches services on individually. A call to a service that is off fails with <a href=\"/docs/apis/errors#service_disabled\"><code>service_disabled</code></a>.</p>" +
          cards([
            { href: "/docs/apis/authentication", icon: "lock", hue: "blue", title: "Auth", body: "User tokens, anonymous sessions, Sign in with Alline. Always on." },
            { href: "/docs/apis/users", icon: "person2", hue: "sky", title: "Users", body: "Profiles and your own metadata." },
            { href: "/docs/apis/messages", icon: "bubbleLeft", hue: "teal", title: "Messages", body: "Conversations, history, realtime delivery." },
            { href: "/docs/apis/storage", icon: "folder", hue: "amber", title: "Storage", body: "Private and public files." },
            { href: "/docs/apis/database", icon: "database", hue: "orange", title: "Database", body: "Owner-scoped JSON documents." },
            { href: "/docs/apis/notifications", icon: "bell", hue: "coral", title: "Notifications", body: "Realtime delivery and device tokens." },
          ]) +
          h2("Hosting") +
          "<p>Messages, storage and the database can run on Alline or on your own server. Self-hosted services are free and unmetered — Alline brokers delivery and stores nothing — while Alline-hosted messaging is measured against your plan's allowance. You pick when you create the API and can change it later from the project.</p>" +
          h2("Allowed origins") +
          "<p>A publishable key only works from origins you list under the project's settings. A request from anywhere else fails with <a href=\"/docs/apis/errors#origin_not_allowed\"><code>origin_not_allowed</code></a>.</p>";
      },
    },
    {
      slug: "apis/authentication", group: "Alline APIs", title: "Authentication", icon: "lock", hue: "blue",
      lede: "Your server vouches for your users; Alline hands your client a token that acts as one of them.",
      body: function () {
        return h2("Server-minted tokens") +
          "<p>You already know who your users are. Mint a token for one with the secret key, pass it to your client, and every call the client makes acts as that user. The Alline user is created the first time you mint a token for a new <code>userId</code>.</p>" +
          code("js", [
            "// your server",
            "const { token, user } = await alline.auth.createToken({",
            "  userId: me.id,              // required — your own identifier",
            "  displayName: me.name,",
            "  avatarUrl: me.avatar,",
            "  email: me.email,",
            "  metadata: { plan: 'team' },",
            "  expiresInSeconds: 3600,     // default: one hour",
            "});",
          ].join("\n")) +
          code("js", "// your client\nalline.auth.setToken(token);\nconst me = await alline.auth.me();") +
          "<p>Tokens are stateless and expire on their own — one hour unless you ask otherwise. Refresh from your backend before they run out.</p>" +
          h2("Anonymous sessions") +
          "<p>For prototypes and public demos, a client can start a guest session with only the publishable key:</p>" +
          code("js", "await alline.auth.signInAnonymously({ displayName: 'Guest' });") +
          "<p>Anonymous sign-in is on for new projects. Turn it off under <b>Project → Services → Auth</b> once real accounts exist; calls then fail with <a href=\"/docs/apis/errors#anonymous_disabled\"><code>anonymous_disabled</code></a>.</p>" +
          h2("Signing everyone out") +
          "<p>Because tokens are stateless, there is no per-token revoke (<code>POST /v1/auth/revoke</code> answers <code>not_implemented</code> to say so). To invalidate every outstanding token at once, <b>rotate the signing secret</b> in the project's danger zone. <code>alline.auth.signOut()</code> drops the token on the client only.</p>" +
          h2("Sign in with Alline") +
          '<p>If your users already have Alline accounts, let them sign in with one — see <a href="/docs/apis/sign-in-with-alline">Sign in with Alline</a>.</p>';
      },
    },
    {
      slug: "apis/sign-in-with-alline", group: "Alline APIs", title: "Sign in with Alline", icon: "personCropCircle", hue: "blue",
      lede: "Let people sign in to your app with their Alline account, the way “Continue with Google” works.",
      body: function () {
        return "<p>The person approves on Alline's own page and chooses what to share; your site never sees their Alline credentials. Sign-in is free — it is never rate limited and never counts against your quota.</p>" +
          h2("Set it up") +
          steps([
            ["Allow your redirect URL", "<p>Open your project and add the exact URL people should come back to under <b>Sign in with Alline → Allowed redirect URLs</b>, one per line. Matching is exact: no wildcards, no prefixes. Alline refuses to redirect anywhere not on the list.</p>"],
            ["Add the button", code("html", '<a class="alline-signin" href="#" id="alline-login">\n  <img src="' + BASE + '/alline.svg" alt="">\n  <span>Sign in with Alline</span>\n</a>') +
              "<p>The console shows this button and its code, ready to copy, once a redirect URL is saved.</p>"],
            ["Start and finish the sign-in", code("js", [
              'import { Alline } from "https://allinechat.com/sdk/alline.js";',
              'const alline = new Alline({ publicKey: "alline_pk_live_…" });',
              "",
              "// On every load: finishes a sign-in if this load is one, otherwise returns null.",
              "const signedIn = await alline.auth.completeSignIn();",
              'if (signedIn) console.log("Hello", signedIn.user.displayName);',
              "",
              'document.getElementById("alline-login").onclick = (e) => {',
              "  e.preventDefault();",
              '  alline.auth.signInWithAlline({ redirectUri: "https://yourapp.com/login" });',
              "};",
            ].join("\n"))],
          ]) +
          h2("What the person can share") +
          table(["Scope", "What your app receives"], [
            ["<code>name</code>", "The display name on their Alline account."],
            ["<code>email</code>", "The address on their Alline account."],
            ["<code>picture</code>", "The photo on their Alline account."],
          ]) +
          "<p>Every scope is optional and off by default; the person ticks what they are willing to share.</p>" +
          h2("How it is secured") +
          "<ul><li><b>PKCE.</b> <code>signInWithAlline()</code> generates a verifier and challenge, so a publishable key is enough and an intercepted code is useless on its own.</li>" +
          "<li><b>State.</b> <code>completeSignIn()</code> refuses a redirect this tab did not start (<code>state_mismatch</code>).</li>" +
          "<li><b>Single-use, short-lived.</b> The consent ticket lasts five minutes; the code is redeemed once.</li>" +
          "<li><b>Clean URLs.</b> The code is removed from the address bar as soon as it is read.</li></ul>" +
          h2("From a server") +
          "<p>Send the person to <code>" + BASE + "/v1/authorize</code> with <code>app_id</code>, <code>redirect_uri</code>, <code>state</code>, <code>code_challenge</code> and <code>response_type=code</code>, then redeem the code with your secret key — no verifier needed:</p>" +
          code("js", "const { token, user } = await alline.auth.exchangeCode(code);");
      },
    },
    {
      slug: "apis/users", group: "Alline APIs", title: "Users", icon: "person2", hue: "sky",
      lede: "Profiles for the people using your app.",
      body: function () {
        return code("js", [
          "await alline.users.me();",
          'await alline.users.get("usr_…");              // or "me"',
          'await alline.users.update("me", { displayName: "Ada", metadata: { team: "red" } });',
          "",
          "// server only",
          'await alline.users.list({ limit: 50, q: "ada" });',
          'await alline.users.delete("usr_…");',
        ].join("\n")) +
          "<p>A user has a display name, an avatar URL, an email and your own <code>metadata</code>. A publishable key may only edit the profile of the user it is acting as (<a href=\"/docs/apis/errors#not_your_profile\"><code>not_your_profile</code></a>). Listing and deleting users need the secret key.</p>" +
          note("info", "The free plan holds up to " + num((D.plans.free || {}).maxUsers || 0) + " users per project; past that, minting a token for a new user fails with <code>user_limit_reached</code>.");
      },
    },
    {
      slug: "apis/messages", group: "Alline APIs", title: "Messages", icon: "bubbleLeft", hue: "teal",
      lede: "Conversations, history and realtime delivery.",
      body: function () {
        return code("js", [
          'const chat = await alline.messages.createConversation({ participants: ["usr_…"], name: "Ops" });',
          "",
          'await chat.send("Hello!");',
          'await chat.send({ text: "See this", attachments: [{ fileId, url, mime, name }] });',
          "",
          "const history = await chat.messages({ limit: 50 });   // oldest first, ready to render",
          'const off = chat.on("message", m => render(m));',
          "",
          'await alline.messages.edit(messageId, "new text");   // sender only',
          "await alline.messages.delete(messageId);             // sender only",
          "await alline.messages.listConversations();",
        ].join("\n")) +
          h2("Conversations") +
          "<ul><li>The caller is always added to a conversation they create.</li><li>A conversation of exactly two people with no name is <b>deduplicated</b>: a retry or a double-click returns the existing thread instead of starting another.</li><li>Up to 500 participants.</li></ul>" +
          h2("Events") +
          table(["Event", "On"], [
            ["<code>message</code>", "A conversation"], ["<code>message.updated</code>", "A conversation"],
            ["<code>message.deleted</code>", "A conversation"], ["<code>typing</code>", "A conversation"],
            ["<code>conversation.created</code>", "<code>alline.messages</code>"],
          ]) +
          h2("Metering") +
          "<p>Alline-hosted messaging includes a monthly allowance of text messages and sent media; usage beyond it is charged per message and per GB. Self-hosted messaging is free and unmetered. The project page shows both meters.</p>";
      },
    },
    {
      slug: "apis/storage", group: "Alline APIs", title: "Storage", icon: "folder", hue: "amber",
      lede: "Files and images, private to their owner or public behind an unguessable link.",
      body: function () {
        return code("js", [
          "const file = await alline.storage.upload({",
          "  data: blobOrBufferOrBase64,",
          '  name: "photo.jpg",',
          '  visibility: "public",        // default "private": owner only',
          "});",
          "",
          "file.url                       // public files carry a token — works in <img src>",
          "await alline.storage.list();",
          "await alline.storage.download(file.id);",
          "await alline.storage.delete(file.id);   // owner only",
        ].join("\n")) +
          h2("Private files and links") +
          "<p>A private file is readable only by its owner and the secret key. To share one for a while, mint a signed link:</p>" +
          code("bash", "POST /v1/storage/files/:id/link\n{ \"expiresInSeconds\": 900 }      # default 15 minutes; 30 seconds to 7 days") +
          "<p>Only someone who could read the file may mint a link to it. An expired or tampered link fails with <code>link_expired</code> or <code>bad_signature</code>.</p>" +
          h2("Limits") +
          "<p>The largest file is " + bytes((D.plans.free || {}).maxFileBytes || 0) + " on Free and " + bytes((D.plans.pro || {}).maxFileBytes || 0) + " on Developer+. See <a href=\"/docs/apis/limits\">Limits and quotas</a>.</p>";
      },
    },
    {
      slug: "apis/database", group: "Alline APIs", title: "Database", icon: "database", hue: "orange",
      lede: "A JSON document store scoped to your project, owner-only by default.",
      body: function () {
        return code("js", [
          'const tasks = alline.database.collection("tasks");',
          "",
          'const doc = await tasks.create({ title: "Ship it", done: false });',
          "await tasks.update(doc.id, { done: true });          // merges, does not replace",
          'await tasks.list({ where: { done: false }, limit: 20, order: "desc" });',
          "await tasks.delete(doc.id);",
        ].join("\n")) +
          "<p>TypeScript can type a collection: <code>alline.database.collection&lt;Task&gt;(\"tasks\")</code>.</p>" +
          h2("Who can read and write") +
          "<p>A document belongs to the user who created it. By default a publishable key reads and writes only the acting user's own documents (<code>not_your_document</code> otherwise); the secret key can reach all of them.</p>" +
          note("info", "Collections can be opened to every user of the project, per collection, for reading and for writing. There is no editor for these rules in the console yet.") +
          h2("Rules for names and sizes") +
          "<ul><li>Collection names are 1–64 letters, digits, <code>_</code> or <code>-</code>.</li><li>A document is at most 256 KB of JSON.</li><li>Over REST, list with <code>where[field]=value</code>, <code>limit</code>, <code>offset</code> and <code>order</code>.</li></ul>";
      },
    },
    {
      slug: "apis/notifications", group: "Alline APIs", title: "Notifications", icon: "bell", hue: "coral",
      lede: "Send to one user or many. Offline recipients are reported, never silently dropped.",
      body: function () {
        return code("js", [
          'await alline.notifications.registerDevice({ token: fcmToken, platform: "android" });',
          "alline.notifications.on(n => toast(n.title, n.body));",
          "",
          "// server only",
          'const r = await alline.notifications.send({ to: ["usr_…"], title: "Hi", body: "You have a message" });',
          "r.deliveredRealtime   // reached a connected client",
          "r.offline             // not reached — see r.note",
        ].join("\n")) +
          "<p>Up to 500 recipients per call. A notification needs a <code>title</code> or a <code>body</code>.</p>" +
          h2("Push credentials") +
          "<p>To deliver to devices that are not connected, upload your Firebase service-account JSON in the project's <b>Push notifications</b> panel. Alline never shows the key back — only which Firebase project it belongs to.</p>";
      },
    },
    {
      slug: "apis/realtime", group: "Alline APIs", title: "Realtime, presence and analytics", icon: "bolt", hue: "green",
      lede: "Live events, who is online, and lightweight event tracking.",
      body: function () {
        return h2("Realtime connection") +
          "<p>Realtime uses Socket.IO. <code>socket.io-client</code> is an optional peer dependency, resolved in this order:</p>" +
          "<ol><li>an installed <code>socket.io-client</code>,</li><li>a script loaded from the Alline host, in a browser with no bundler,</li><li>polling every 3 seconds if neither is available — with a one-time warning.</li></ol>" +
          "<p>Pass <code>{ realtime: false }</code> if you only want REST. Problems that are not tied to one call — a rejected key, an expired token — arrive on <code>alline.onError</code>; without a handler they are warned to the console, and a rejected credential stops reconnecting instead of retrying forever.</p>" +
          code("js", "alline.onError(e => console.error(e.message));") +
          h2("Presence") +
          code("js", 'await alline.presence.set("online");            // connecting already does this\nawait alline.presence.get(["usr_a", "usr_b"]);\nalline.presence.on(({ userId, status }) => update(userId, status));') +
          h2("Analytics") +
          code("js", 'alline.analytics.track("level_complete", { level: 3 });   // batched over 2 seconds\nawait alline.analytics.flush();\nawait alline.analytics.summary(30);                       // server only') +
          "<p>Analytics never throws into your app — a failed flush is warned, not raised.</p>";
      },
    },
    {
      slug: "apis/rest", group: "Alline APIs", title: "REST reference", icon: "list", hue: "amber",
      lede: "Every endpoint, over plain HTTPS. The SDK is a thin wrapper — anything here works from any language.",
      body: function () {
        var REF = (window.DevPlatform && DevPlatform.REF) || [];
        var KEY = { pk: ["publishable", "blue"], user: ["user token", "teal"], secret: ["secret", "coral"] };
        return "<p>Base URL: <code>" + BASE + "/v1</code></p>" +
          code("bash", "Authorization: Bearer alline_pk_live_…     # or X-Alline-Key; alline_sk_live_… from your server\nX-Alline-User-Token: alline_ut_…           # act as one of your users\nX-Alline-Act-As: usr_…                     # secret key only: act as anyone") +
          table(["Key", ""], [
            [badge("publishable", "blue"), "Any key. Callable from a browser."],
            [badge("user token", "teal"), "Needs a user token, or a secret key acting as a user."],
            [badge("secret", "coral"), "Server only. Refused if it arrives with a browser Origin."],
          ]) +
          REF.map(function (g) {
            return h2(esc(g[0])) + '<div class="dx-eps">' + g[1].map(function (r) {
              var k = KEY[r[2]] || ["", "slate"];
              return '<div class="dx-ep"><span class="dx-m m-' + r[0].toLowerCase() + '">' + r[0] + "</span>" +
                "<code>" + esc(r[1]) + "</code>" + badge(k[0], k[1]) + "<p>" + md(r[3]) + "</p></div>";
            }).join("") + "</div>";
          }).join("") +
          h2("Responses") +
          "<p>Successful responses are JSON. Every failure has the same shape — see <a href=\"/docs/apis/errors\">Errors</a>. Every response carries rate-limit and quota headers — see <a href=\"/docs/apis/limits\">Limits and quotas</a>.</p>";
      },
    },
    {
      slug: "apis/limits", group: "Alline APIs", title: "Limits and quotas", icon: "chartBar", hue: "green",
      lede: "What each plan includes, and how to see where you stand. Generated from the server's plan table.",
      body: function () {
        return limitsRef() +
          h2("Headers on every response") +
          code("bash", "X-RateLimit-Limit / X-RateLimit-Remaining      per minute, per project\nX-Quota-Limit     / X-Quota-Remaining          per month, per project") +
          "<p>Back off before you are cut off. Past the per-minute limit, calls fail with <a href=\"/docs/apis/errors#rate_limited\"><code>rate_limited</code></a> and say how long to wait; the SDK retries once the window clears. Past the monthly allowance they fail with <a href=\"/docs/apis/errors#monthly_quota_exceeded\"><code>monthly_quota_exceeded</code></a> until the month resets or the plan changes.</p>" +
          note("info", "Authentication is never metered: minting tokens and Sign in with Alline do not count against your requests.") +
          '<p>Compare plans on the <a href="/pricing">pricing page</a>.</p>';
      },
    },
    {
      slug: "apis/errors", group: "Alline APIs", title: "Errors", icon: "warning", hue: "coral",
      lede: "One shape for every failure. Generated from the server source, so every code below is one the API can actually return.",
      body: function () {
        return code("json", '{\n  "error": {\n    "type": "permission_error",\n    "code": "origin_not_allowed",\n    "message": "Origin https://example.com is not in this project\'s allowlist. …",\n    "docs": "https://developer.allinechat.com/docs/apis/errors#origin_not_allowed"\n  }\n}') +
          "<p><code>type</code> is stable and machine-readable; branch on it, or on <code>code</code> for the exact reason. <code>message</code> is written for a person reading a terminal, and <code>docs</code> links here. In the SDK every failure is an <code>AllineError</code> with the same fields, plus <code>retryAfterSeconds</code> on rate limits and a <code>network_error</code> type for requests that never reached Alline.</p>" +
          code("js", 'import { AllineError } from "@alline/sdk";\n\ntry {\n  await chat.send("hi");\n} catch (e) {\n  if (e instanceof AllineError && e.type === "rate_limit_error") {\n    setTimeout(retry, e.retryAfterSeconds * 1000);\n  }\n}') +
          "<p>The SDK never replays a failed <code>POST</code> — it cannot know whether the server already committed it — and retries network blips on reads only.</p>" +
          apiErrorsRef();
      },
    },
  ];

  var BY_SLUG = {};
  PAGES.forEach(function (p, i) { p.i = i; BY_SLUG[p.slug] = p; });

  // ── search ───────────────────────────────────────────────────────────────
  var index = null;
  function buildIndex() {
    if (index) return index;
    var tmp = document.createElement("div");
    index = PAGES.map(function (p) {
      tmp.innerHTML = p.body();
      return { p: p, text: (p.title + " " + p.lede + " " + tmp.textContent).toLowerCase() };
    });
    return index;
  }

  // ── layout ───────────────────────────────────────────────────────────────
  function navHtml(active, q) {
    var groups = [], seen = {};
    var hits = q ? buildIndex().filter(function (e) {
      return q.split(/\s+/).every(function (w) { return e.text.indexOf(w) >= 0; });
    }).map(function (e) { return e.p; }) : PAGES;
    hits.forEach(function (p) {
      if (!seen[p.group]) { seen[p.group] = []; groups.push(p.group); }
      seen[p.group].push(p);
    });
    if (!hits.length) return '<p class="dx-none">No pages match “' + esc(q) + "”.</p>";
    return groups.map(function (g) {
      return '<div class="dx-group"><span>' + esc(g) + "</span>" + seen[g].map(function (p) {
        var on = p === active;
        return '<a href="/docs' + (p.slug ? "/" + p.slug : "") + '"' + (on ? ' class="on" aria-current="page"' : "") + ">" +
          tile(p.icon, p.hue, "sm") + "<span>" + esc(p.title) + "</span></a>";
      }).join("") + "</div>";
    }).join("");
  }

  function view(host, path) {
    var s = path.replace(/^\/docs\/?/, "").replace(/\/$/, "");
    var page = BY_SLUG[s];
    if (!page) {
      host.innerHTML = '<div class="dx dx-missing"><div class="gate-card">' + tile("question", "amber", "xl") +
        "<h1>No such page</h1><p class=\"lede\">There is no documentation at <code>" + esc(path) + "</code>.</p>" +
        '<div class="gate-actions"><a class="btn" href="/docs">Documentation home</a></div></div></div>';
      return "Not found";
    }
    var prev = PAGES[page.i - 1], next = PAGES[page.i + 1];
    host.innerHTML =
      '<div class="dx">' +
        '<aside class="dx-side" id="dx-side">' +
          '<button class="dx-menu" type="button" id="dx-menu" aria-expanded="false" aria-controls="dx-nav">' +
            sf("list") + "<span>" + esc(page.group) + " · " + esc(page.title) + "</span>" + sf("chevronDown") + "</button>" +
          '<div class="dx-side-in" id="dx-nav">' +
            '<label class="dx-search">' + sf("magnifyingglass") +
              '<input type="search" id="dx-q" placeholder="Search the docs" aria-label="Search the docs" autocomplete="off"></label>' +
            '<nav class="dx-nav" id="dx-navlist" aria-label="Documentation">' + navHtml(page, "") + "</nav>" +
          "</div>" +
        "</aside>" +
        '<article class="dx-article" id="dx-article">' +
          '<div class="dx-head">' + tile(page.icon, page.hue, "lg") +
            '<div><span class="dx-kicker">' + esc(page.group) + "</span><h1>" + esc(page.title) + "</h1></div></div>" +
          '<p class="dx-lede">' + esc(page.lede) + "</p>" +
          '<div class="dx-body">' + page.body() + "</div>" +
          '<nav class="dx-pager" aria-label="Previous and next">' +
            (prev ? '<a class="dx-prev" href="/docs' + (prev.slug ? "/" + prev.slug : "") + '"><span>' + sf("chevronLeft") + " Previous</span><b>" + esc(prev.title) + "</b></a>" : "<span></span>") +
            (next ? '<a class="dx-next" href="/docs/' + next.slug + '"><span>Next ' + sf("chevronRight") + "</span><b>" + esc(next.title) + "</b></a>" : "<span></span>") +
          "</nav>" +
        "</article>" +
        '<aside class="dx-toc" id="dx-toc" aria-label="On this page"></aside>' +
      "</div>";

    // On this page: the h2s actually rendered.
    // A reference page made only of entries (components) lists those instead.
    var heads = host.querySelectorAll(".dx-body h2[id]");
    if (!heads.length) heads = host.querySelectorAll(".dx-body h3[id]");
    host.querySelector("#dx-toc").innerHTML = heads.length
      ? "<b>On this page</b>" + Array.prototype.map.call(heads, function (h) {
          return '<a href="#' + h.id + '">' + esc(h.textContent) + "</a>";
        }).join("")
      : "";

    var q = host.querySelector("#dx-q");
    q.addEventListener("input", function () {
      host.querySelector("#dx-navlist").innerHTML = navHtml(page, q.value.trim().toLowerCase());
    });
    var menu = host.querySelector("#dx-menu");
    menu.addEventListener("click", function () {
      var open = host.querySelector("#dx-side").classList.toggle("open");
      menu.setAttribute("aria-expanded", open ? "true" : "false");
    });
    return page.title;
  }

  // Copy buttons and in-page anchors, delegated once.
  document.addEventListener("click", function (e) {
    var b = e.target.closest && e.target.closest("[data-copy]");
    if (b && b.closest(".dx-code")) {
      var text = b.closest(".dx-code").querySelector("pre").textContent;
      var done = function () {
        var s = b.querySelector("span");
        s.textContent = "Copied";
        setTimeout(function () { s.textContent = "Copy"; }, 1400);
      };
      if (navigator.clipboard) navigator.clipboard.writeText(text).then(done, function () {});
      return;
    }
    var a = e.target.closest && e.target.closest('.dx a[href^="#"]');
    if (a) {
      var el = document.getElementById(a.getAttribute("href").slice(1));
      if (el) {
        e.preventDefault();
        history.replaceState(null, "", a.getAttribute("href"));
        el.scrollIntoView({ block: "start" });
      }
    }
  });

  return { view: view, PAGES: PAGES, hl: hl };
})();
