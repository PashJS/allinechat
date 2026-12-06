/**
 * Alline Developer — developer.allinechat.com
 *
 * The front door, pricing, and the console behind sign-in. Which view renders
 * comes from the path, so a reload or a bookmark lands where you expect.
 *
 * Sign-in crosses a host boundary. The main app mints a single-use code and
 * sends you here with it in the query string; this exchanges it for a real
 * session over POST and strips it from the URL immediately. Nothing long-lived
 * ever rides in an address bar.
 */
(function () {
  "use strict";

  var TOKEN_KEY = "dev::token";
  var API = "https://allinechat.com";
  var CATEGORIES = [
    "Utilities", "Productivity", "Social", "Games", "Entertainment",
    "Education", "Developer Tools", "Finance", "Health & Fitness",
    "Photo & Video", "Music", "News",
  ];

  var me = null;
  var folder = null;      // { name, files: [{path,text}], manifest }
  var icon = "";          // data URL — the app's own icon
  var previews = [];      // data URLs

  // ── plumbing ──────────────────────────────────────────────────────────
  function $(id) { return document.getElementById(id); }
  function token() { try { return localStorage.getItem(TOKEN_KEY) || ""; } catch (e) { return ""; } }
  function setToken(t) {
    try { t ? localStorage.setItem(TOKEN_KEY, t) : localStorage.removeItem(TOKEN_KEY); } catch (e) {}
  }

  async function api(path, opts) {
    var o = opts || {};
    var res = await fetch(API + path, {
      method: o.method || "GET",
      headers: Object.assign(
        { Authorization: "Bearer " + token() },
        o.body ? { "Content-Type": "application/json" } : {}
      ),
      body: o.body ? JSON.stringify(o.body) : undefined,
    });
    var data = await res.json().catch(function () { return {}; });
    if (!res.ok) throw new Error(data.error || "Request failed (" + res.status + ")");
    return data;
  }

  var toastTimer = null;
  function toast(msg) {
    var t = $("toast");
    t.textContent = msg;
    t.hidden = false;
    requestAnimationFrame(function () { t.classList.add("show"); });
    clearTimeout(toastTimer);
    toastTimer = setTimeout(function () {
      t.classList.remove("show");
      setTimeout(function () { t.hidden = true; }, 220);
    }, 3200);
  }

  /**
   * Render a template into the current content area.
   *
   * Inside the console that is the column beside the sidebar; everywhere else it
   * is the page. Keying off which element exists means the publish form and the
   * projects table did not have to change to live in the console.
   */
  function mount(tplId) {
    var host = $("console-main") || $("main");
    host.innerHTML = "";
    host.appendChild($(tplId).content.cloneNode(true));
    hydrate(host);
  }

  /** An SF Symbol as an <svg> string (see sficons.js). */
  function sf(name) { return window.SF ? window.SF.icon(name) : ""; }
  /** Fill every <i data-sf> under `root`. */
  function hydrate(root) { if (window.SF) window.SF.hydrate(root); }

  /**
   * Leave the console for a full-page view (front door, pricing, sign-in).
   * Dropping the shell means coming back rebuilds it, which render() already
   * does when it finds no #console-main.
   */
  function leaveConsole() {
    if (stopMiniApps) { stopMiniApps(); stopMiniApps = null; }
    document.body.classList.remove("in-console");
    document.body.classList.remove("in-docs");
    if ($("console")) $("main").innerHTML = "";
  }

  /** Scroll to an in-page anchor such as #apis, if this page has it. */
  function scrollToHash(hash) {
    var el = hash && hash.length > 1 && document.getElementById(hash.slice(1));
    if (el) el.scrollIntoView({ block: "start" });
    return !!el;
  }

  function esc(v) {
    return String(v == null ? "" : v).replace(/[&<>"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
  }

  function go(path, replace) {
    history[replace ? "replaceState" : "pushState"](null, "", path);
    render();
    if (!scrollToHash(location.hash)) window.scrollTo(0, 0);
  }

  // Same-origin links drive the view without a page load. A link to an anchor
  // on the page already showing just scrolls there.
  document.addEventListener("click", function (e) {
    var a = e.target.closest && e.target.closest("a[href^='/']");
    if (!a || e.metaKey || e.ctrlKey || e.shiftKey || e.button > 0) return;
    if (a.target === "_blank") return;
    e.preventDefault();
    var href = a.getAttribute("href");
    var at = href.indexOf("#");
    if (at > 0 && href.slice(0, at) === location.pathname) {
      history.replaceState(null, "", href);
      scrollToHash(href.slice(at));
      return;
    }
    go(href);
  });
  window.addEventListener("popstate", render);

  // ── sign-in ───────────────────────────────────────────────────────────
  async function boot() {
    var m = /[?&]c=([^&]+)/.exec(location.search);
    if (m) {
      // Out of the URL before anything else can read it — history, a copied
      // link or a Referer header must never carry a live credential.
      var code = decodeURIComponent(m[1]);
      history.replaceState(null, "", location.pathname);
      try {
        var r = await fetch(API + "/dev/v1/handoff/exchange", {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ code: code }),
        });
        var d = await r.json().catch(function () { return {}; });
        if (r.ok && d.token) { setToken(d.token); me = d.user; }
        else { window.__signInError = d.error || "That sign-in link did not work."; }
      } catch (e) {
        window.__signInError = "Could not reach Alline.";
      }
    }
    if (!me && token()) {
      try { me = await api("/me"); }
      catch (e) { setToken(""); }
    }
    render();
    scrollToHash(location.hash);
  }

  /**
   * The header shows what you can do, not who you are.
   *
   * Signed out that is a single Log in button; signed in it is the plan you are
   * on plus a way into the console and out of the session. The username is
   * deliberately absent — it told you nothing you did not already know, and the
   * console greets you by name anyway.
   */
  function renderWho() {
    var signedIn = !!me;
    $("tabs").hidden = true;                   // the sidebar is the navigation now
    $("login-btn").hidden = signedIn;
    $("dash-cta").hidden = !signedIn;
    $("logout-btn").hidden = !signedIn;
    var plan = $("who-plan");
    plan.hidden = !signedIn;
    if (signedIn) {
      plan.textContent = me.developer ? "Developer+" : "Free";
      plan.classList.toggle("plus", !!me.developer);
    }
    var links = document.querySelectorAll(".site-nav a");
    for (var i = 0; i < links.length; i++) {
      var href = links[i].getAttribute("href");
      var on = href === location.pathname || (href === "/docs" && location.pathname.indexOf("/docs") === 0);
      links[i].classList.toggle("on", on);
      if (on) links[i].setAttribute("aria-current", "page");
      else links[i].removeAttribute("aria-current");
    }
  }

  /** Who you are, at the foot of the sidebar: picture, name, plan, way out. */
  function renderAccountBox() {
    if (!me || !$("acct")) return;
    var name = me.name || me.username || "";
    $("acct-name").textContent = name;
    var plan = $("acct-plan");
    plan.textContent = me.developer ? "Developer+" : "Free plan";
    plan.className = me.developer ? "plus" : "";
    var av = $("acct-av");
    if (me.avatar) {
      av.style.backgroundImage = "url(" + me.avatar + ")";
      av.textContent = "";
    } else {
      // No avatar set — the initial on a quiet blue disc.
      av.style.backgroundImage = "";
      av.textContent = (name || "?").trim().charAt(0).toUpperCase();
    }
    $("acct-out").onclick = function () { setToken(""); me = null; go("/"); };
  }

  // ── Log in ────────────────────────────────────────────────────────────
  // The same id-for-session exchange the VS Code extension uses, and the same
  // rate-limited route. Nothing else to sign up for: an Alline account IS the
  // developer account.
  function openLogin() {
    if ($("login-back")) return;
    loginOpener = document.activeElement;
    document.body.appendChild($("tpl-login").content.cloneNode(true));
    var input = $("login-id");
    input.focus();
    // Keep Tab inside the dialog, and let Escape close it.
    $("login-back").addEventListener("keydown", function (e) {
      if (e.key === "Escape") { e.preventDefault(); closeLogin(); return; }
      if (e.key !== "Tab") return;
      var f = Array.prototype.filter.call(
        $("login-back").querySelectorAll("button, input, a[href]"),
        function (el) { return !el.disabled && el.offsetParent !== null; });
      if (!f.length) return;
      var first = f[0], last = f[f.length - 1];
      if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
      else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
    });
    $("login-cancel").addEventListener("click", closeLogin);
    $("login-back").addEventListener("click", function (e) {
      if (e.target.id === "login-back") closeLogin();
    });
    input.addEventListener("keydown", function (e) { if (e.key === "Enter") submitLogin(); });
    $("login-go").addEventListener("click", submitLogin);
  }
  var loginOpener = null;
  function closeLogin() {
    var back = $("login-back");
    if (back) back.remove();
    if (loginOpener && loginOpener.focus && document.contains(loginOpener)) loginOpener.focus();
    loginOpener = null;
  }
  async function submitLogin() {
    var id = $("login-id").value.trim();
    var err = $("login-err");
    if (!id) { err.textContent = "Paste your Alline user ID."; err.hidden = false; return; }
    var btn = $("login-go");
    btn.disabled = true;
    btn.textContent = "Signing in…";
    try {
      var r = await fetch(API + "/dev/v1/session", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ userId: id }),
      });
      var d = await r.json().catch(function () { return {}; });
      if (!r.ok || !d.token) throw new Error(d.error || "That did not work.");
      setToken(d.token);
      me = d.user;
      // /dev/v1/session answers with the minimum; /me carries the avatar the
      // sidebar wants to show.
      try { me = Object.assign({}, me, await api("/me")); } catch (e) {}
      loginOpener = null;
      closeLogin();
      // Back to wherever the sign-in gate stopped them, or the console.
      var next = window.__afterLogin || "/dashboard";
      window.__afterLogin = "";
      go(next);
    } catch (e) {
      err.textContent = e.message || "Could not sign you in.";
      err.hidden = false;
      btn.disabled = false;
      btn.textContent = "Log in";
    }
  }
  $("login-btn").addEventListener("click", openLogin);
  $("logout-btn").addEventListener("click", function () {
    setToken("");
    me = null;
    go("/");
  });

  // ── router ────────────────────────────────────────────────────────────
  // path → [sidebar id, view]. Everything except the landing page lives in the
  // console shell, so the sidebar is always the way between destinations.
  // The Alline APIs views live in platform.js and need this closure's helpers.
  // Function declarations hoist, so main/head are already bound here.
  if (window.DevPlatform) {
    DevPlatform.init({ api: api, esc: esc, toast: toast, go: go, main: main, head: head });
  }
  if (window.DevBots) {
    DevBots.init({ api: api, esc: esc, toast: toast, go: go, main: main, head: head, tile: tileIc });
  }

  var ROUTES = {
    "/dashboard":       ["dashboard",  viewDashboard],
    "/projects":        ["projects",   renderApps],
    "/apps":            ["projects",   renderApps],
    "/create/mini-app": ["publish",    renderCreate],
    // Bots (bots.js): list, create, and /bots/<id> below.
    "/bots":            ["bots",       function () { DevBots.viewList(); }],
    "/create/bot":      ["newbot",     function () { DevBots.viewCreate(); }],
    // Alline APIs — its own product, its own section (see platform.js).
    "/platform/projects":    ["apiprojects", function () { DevPlatform.viewProjects(); }],
    "/platform/reference":   ["apiref",      function () { DevPlatform.viewReference(); }],
    "/analytics":       ["analytics",  viewAnalytics],
    "/monetization":    ["monetization", viewMonetization],
    "/simulator":       ["simulator",  viewSimulator],
    "/inbox":           ["inbox",      viewInbox],
    "/billing":         ["billing",    viewBilling],
  };

  function render() {
    renderWho();
    var path = location.pathname;
    // The root is the front door — it introduces Alline Dev whether or not you
    // are signed in. Everything else is the console.
    if (path === "/" || path === "") { renderLanding(); return; }
    // Pricing stands on its own, like the front door: no console sidebar, and
    // no sign-in gate. A price is the one thing someone has to be able to read
    // BEFORE they have an account, and a nav rail beside it only addresses
    // people who already bought.
    if (path === "/pricing") { renderPricing(); return; }
    // Documentation is public, like pricing: it is what people read before
    // they decide to sign up. Old addresses forward to their new homes —
    // /documentation#code is what every Alline APIs error used to link to.
    if (path === "/messages") { history.replaceState(null, "", "/inbox"); return render(); }
    if (path === "/documentation" || path === "/apis") {
      var to = path === "/apis" ? "/docs/mini-apps/sdk"
        : location.hash.length > 1 ? "/docs/apis/errors" + location.hash : "/docs";
      history.replaceState(null, "", to);
      return render();
    }
    if (path === "/docs" || path.indexOf("/docs/") === 0) { renderDocs(); return; }
    if (path === "/miniapps") { renderMiniApps(); return; }
    var route = ROUTES[path];
    // One dynamic route: /platform/projects/app_… . Matched here rather than in
    // the table, which is exact-path by design. (The prefix is /platform and
    // not /api because the server's dev-host shell excludes /api/ — a portal
    // route there would fall through to the API's 404 instead of rendering.)
    if (!route) {
      var m = /^\/platform\/projects\/(app_[0-9a-f]+)$/.exec(path);
      if (m) route = ["apiprojects", function () { DevPlatform.viewProject(m[1]); }];
    }
    if (!route) {
      var mb = /^\/bots\/([0-9a-f]{16})$/.exec(path);
      if (mb) route = ["bots", function () { DevBots.viewBuilder(mb[1]); }];
    }
    if (!route) {
      var ma = /^\/projects\/([0-9a-f]{6,32})$/.exec(path);
      if (ma) route = ["projects", function () { viewApp(ma[1]); }];
    }
    if (!route) return renderLanding();
    if (!me) return renderSignedOut();
    document.body.classList.remove("landing");
    // The console has no top bar: the sidebar carries navigation AND identity,
    // so a header above it would only repeat itself.
    document.body.classList.add("in-console");
    // The shell is built once and kept. Rebuilding it per navigation tore the
    // sidebar down and put it back on every click, which is why switching
    // sections flashed instead of transitioning.
    if (!$("console-main")) {
      $("main").innerHTML = "";
      $("main").appendChild($("tpl-console").content.cloneNode(true));
      hydrate($("console"));
      DevConsole.wire();
      renderAccountBox();
    }
    DevConsole.renderNav(route[0]);
    refreshUnread();
    var host = $("console-main");
    host.classList.remove("view-in");
    void host.offsetWidth;          // reflow, so the animation restarts
    route[1]();
    host.classList.add("view-in");
  }

  function main() { return $("console-main"); }
  function head(title, sub) {
    return '<div class="view-head"><h1>' + esc(title) + "</h1>" +
      (sub ? "<p>" + sub + "</p>" : "") + "</div>";
  }
  /** A tinted icon tile — a destination id, or an SF name plus a hue. */
  function tileIc(key, hue, size) { return DevConsole.tile(key, hue, size); }

  function panel(title, body, href, cta, icon, hue) {
    var ext = href && /^https?:/.test(href) ? ' target="_blank" rel="noopener"' : "";
    return '<div class="panel doc-card">' +
      (icon ? tileIc(icon, hue) : "") +
      "<h3>" + title + '</h3><p class="panel-sub">' + body + "</p>" +
      (href ? '<a class="btn ghost small" href="' + href + '"' + ext + ">" + cta +
        (ext ? " " + sf("arrowUpRight") : "") + "</a>" : "") + "</div>";
  }

  // ── Overview ──────────────────────────────────────────────────────────
  /**
   * Where both products stand, from the account's own data: Mini App
   * submissions, API projects, installs and recent review activity. Every
   * number is read from the server; nothing here is illustrative. The title
   * and the two things you start from here; no greeting.
   */
  async function viewDashboard() {
    main().innerHTML =
      '<div class="page-head"><div class="view-head"><h1>Overview</h1></div>' +
      '<div class="page-actions">' +
      '<a class="btn ghost" href="/platform/projects">' + sf("serverRack") + "API projects</a>" +
      '<button type="button" class="btn" id="dash-new">' + sf("plus") + "New project</button></div></div>" +

      '<div class="tiles" id="dash-tiles">' +
      tile("—", "Mini Apps", "projects") + tile("—", "In review", "clock", "amber") +
      tile("—", "Installs", "chartUptrend", "green") + tile("—", "API projects", "apiprojects") +
      "</div>" +

      '<div class="grid-lead">' +
      '<div class="ov-stack">' +
      '<div class="panel">' + panelHead("Mini Apps", "", "/projects", "View all", "projects") +
      '<div class="rowlist" id="dash-apps"><div class="empty-line">Loading…</div></div></div>' +
      '<div class="panel">' + panelHead("API projects", "", "/platform/projects", "Manage", "apiprojects") +
      '<div class="rowlist" id="dash-api"><div class="empty-line">Loading…</div></div></div>' +
      "</div>" +
      '<div class="ov-stack">' +
      '<div class="panel">' + panelHead("Recent activity", "", "", "", "clock", "slate") +
      '<div class="feed" id="dash-feed"></div></div>' +
      '<div class="panel">' + panelHead("Installs", "", "/analytics", "Analytics", "analytics") +
      '<div id="dash-chart"></div></div>' +
      "</div></div>";
    $("dash-new").addEventListener("click", function () { DevBots.newProject(); });

    var both = await Promise.all([
      api("/dev/v1/apps").then(function (d) { return d.apps || []; }, function () { return null; }),
      api("/dev/v1/platform/projects").then(function (d) { return d.projects || []; }, function () { return null; }),
    ]);
    if (!$("dash-tiles")) return;               // navigated away while loading
    var apps = both[0] || [];
    var projects = both[1];
    var waiting = apps.filter(function (a) { return a.status === "in_review"; }).length;
    var installs = apps.reduce(function (n, a) { return n + (a.installs || 0); }, 0);
    var approved = apps.filter(function (a) { return a.status === "approved"; }).length;
    var changes = apps.filter(function (a) { return a.status === "rejected"; }).length;
    var requests = (projects || []).reduce(function (n, p) { return n + ((p.usage && p.usage.requests) || 0); }, 0);
    var installed = apps.filter(function (a) { return (a.installs || 0) > 0; }).length;
    $("dash-tiles").innerHTML =
      tile(both[0] ? apps.length : "—", "Mini Apps", "projects", null,
        !both[0] ? "Could not load" : !apps.length ? "None submitted yet" :
          approved + " approved" + (changes ? " · " + changes + " need changes" : "")) +
      tile(both[0] ? waiting : "—", "In review", "clock", "amber",
        waiting ? "Review usually takes a few days" : "Nothing waiting on a reviewer") +
      tile(both[0] ? installs.toLocaleString() : "—", "Installs", "chartUptrend", "green",
        installs ? "Across " + installed + (installed === 1 ? " app" : " apps") : "Fills in as people add your apps") +
      tile(projects ? projects.length : "—", "API projects", "apiprojects", null,
        !projects ? "Could not load" : projects.length ? requests.toLocaleString() + " requests this month" : "Create one to get your keys");

    $("dash-apps").innerHTML = !both[0]
      ? '<div class="empty-line">Could not load your Mini Apps.</div>'
      : apps.length
        ? apps.slice()
            .sort(function (a, b) { return String(b.updatedAt || "").localeCompare(String(a.updatedAt || "")); })
            .slice(0, 4).map(rowitem).join("")
        : '<div class="empty-line">Nothing submitted yet — your first Mini App will appear here.</div>';

    $("dash-api").innerHTML = !projects
      ? '<div class="empty-line">Could not load your API projects.</div>'
      : projects.length
        ? projects.slice(0, 4).map(projectRow).join("")
        : '<div class="empty-line">No API projects yet. <a href="/platform/projects">Create one</a> to get your keys.</div>';

    $("dash-chart").innerHTML = installsChart(apps, installs);
    $("dash-feed").innerHTML = activityFeed(apps);
  }

  function panelHead(title, sub, href, link, icon, hue) {
    return '<div class="panel-head">' + (icon ? tileIc(icon, hue, "sm") : "") +
      "<div><h3>" + esc(title) + "</h3>" +
      (sub ? "<p>" + esc(sub) + "</p>" : "") + "</div>" +
      (href ? '<a class="link" href="' + href + '">' + esc(link) + "</a>" : "") + "</div>";
  }

  /** One API project as a row: name, id, requests against the month's allowance. */
  function projectRow(p) {
    var used = (p.usage && p.usage.requests) || 0;
    var cap = (p.usage && p.usage.limits && p.usage.limits.requestsPerMonth) || 0;
    var pct = cap ? Math.min(100, Math.round((used / cap) * 100)) : 0;
    var on = p.services ? Object.keys(p.services).filter(function (k) { return p.services[k]; }).length : 0;
    return '<a class="rowlink proj-row" href="/platform/projects/' + esc(p.id) + '">' +
      tileIc("serverRack", "teal") +
      "<div><b>" + esc(p.name) + '</b><span class="mono">' + esc(p.id) +
      (on ? " · " + on + (on === 1 ? " service" : " services") : "") + "</span>" +
      (cap ? '<span class="meter' + (pct >= 80 ? " hot" : "") + '" role="img" aria-label="' + pct +
        '% of the monthly allowance used"><i style="width:' + Math.max(pct, 1) + '%"></i></span>' : "") +
      "</div>" +
      '<span class="ri-end">' + (cap ? '<span class="ri-num">' + used.toLocaleString() + "</span> / " +
        cap.toLocaleString() : "") + sf("chevronRight") + "</span></a>";
  }

  /**
   * Installs per app, as bars.
   *
   * There is no time series behind this — the server stores a running total
   * per app, not a history — so this is a ranking, not a trend. A line through
   * separate apps would draw a slope between things that are not points in
   * time. With nothing installed it says so instead of drawing empty axes.
   */
  function installsChart(apps, total) {
    if (!total) {
      return '<div class="chart-empty"><p>No installs yet. This fills in once people add your ' +
        "Mini Apps.</p></div>";
    }
    var ranked = apps
      .filter(function (a) { return (a.installs || 0) > 0; })
      .sort(function (x, y) { return (y.installs || 0) - (x.installs || 0); });
    var shown = ranked.slice(0, 5);
    var max = shown[0].installs || 1;
    return '<div class="bars" role="list">' + shown.map(function (a) {
      var pct = Math.max(1, Math.round((a.installs / max) * 100));
      return '<div class="bar-row" role="listitem" title="' + esc(a.name) + ": " +
        a.installs.toLocaleString() + ' installs">' +
        '<span class="bar-name">' + esc(a.name) + "</span>" +
        '<span class="bar-track"><span class="bar-fill" style="width:' + pct + '%"></span></span>' +
        '<span class="bar-val">' + a.installs.toLocaleString() + "</span></div>";
    }).join("") + "</div>" +
      '<div class="chart-foot"><span>' + total.toLocaleString() + " installs in total</span><span>" +
      ranked.length + (ranked.length === 1 ? " app" : " apps") + " installed" +
      (ranked.length > shown.length ? " · top " + shown.length + " shown" : "") + "</span></div>";
  }

  /**
   * Real events, read off the submissions themselves — when each was sent, and
   * what a reviewer decided. Nothing synthesised: if an app has no review, it
   * contributes one entry, not two.
   */
  function activityFeed(apps) {
    var events = [];
    apps.forEach(function (a) {
      if (a.createdAt) {
        events.push({ at: a.createdAt, kind: "sent", text: esc(a.name) + " submitted" });
      }
      if (a.reviewedAt || (a.status !== "in_review" && a.updatedAt)) {
        events.push({
          at: a.reviewedAt || a.updatedAt,
          kind: a.status === "approved" ? "ok" : a.status === "rejected" ? "no" : "sent",
          text: esc(a.name) + " " +
            (a.status === "approved" ? "approved" :
             a.status === "rejected" ? "sent back" : "updated") +
            " · v" + esc(a.version),
        });
      }
    });
    if (!events.length) {
      return '<div class="empty-line">Nothing yet. Publishing a Mini App starts the history.</div>';
    }
    events.sort(function (x, y) { return String(y.at).localeCompare(String(x.at)); });
    // The mark carries the outcome, and the sentence says it in words too.
    var MARK = { ok: ["checkmark", "green"], no: ["arrowClockwise", "coral"], sent: ["squareAndArrowUp", "blue"] };
    return events.slice(0, 5).map(function (e) {
      var m = MARK[e.kind] || MARK.sent;
      return '<div class="feed-row">' + tileIc(m[0], m[1], "sm") +
        "<span class=\"feed-text\">" + e.text + "</span>" +
        '<span class="feed-when">' + ago(e.at) + "</span></div>";
    }).join("");
  }
  /** A headline number: icon, label, value, and one line of real context. */
  function tile(n, label, icon, hue, sub) {
    return '<div class="tile">' +
      '<div class="tile-top">' + (icon ? tileIc(icon, hue, "sm") : "") + "<span>" + esc(label) + "</span></div>" +
      "<b>" + esc(n) + "</b>" +
      (sub ? '<small>' + esc(sub) + "</small>" : "") + "</div>";
  }

  /** A stable hue per app, from its id, for apps that have no artwork yet. */
  var HUES = ["blue", "sky", "teal", "green", "amber", "orange", "coral"];
  function hueOf(key) {
    var h = 0, k = String(key || "");
    for (var i = 0; i < k.length; i++) h = (h * 31 + k.charCodeAt(i)) >>> 0;
    return HUES[h % HUES.length];
  }

  function rowitem(a) {
    var art = a.icon
      ? ' style="background-image:url(' + esc(a.icon) + ')"'
      : "";
    var initial = a.icon ? "" : esc((a.name || "?").trim().charAt(0).toUpperCase());
    return '<a class="rowitem" href="/projects/' + esc(a.id) + '">' +
      '<span class="ri-ic' + (a.icon ? "" : " t-" + hueOf(a.appId || a.name)) + '"' + art + ">" + initial + "</span>" +
      "<div><b>" + esc(a.name) + "</b><span>v" + esc(a.version) + " · " + esc(ago(a.updatedAt)) + "</span></div>" +
      '<span class="ri-end"><span class="st st-' + esc(a.status) + '">' +
      esc(STATUS_TEXT[a.status] || a.status) + "</span></span></a>";
  }

  // ── Planned, not built. Said plainly rather than faked. ───────────────
  function viewAnalytics() {
    // The events are real now — opens come from bundle fetches, installs from
    // the install endpoint — so this no longer refuses to draw.
    DevAnalytics.view(main(), api, head);
  }
  /**
   * Pricing, drawn as its own page rather than into the console column.
   *
   * Clearing #main drops the console shell if it was built, so navigating back
   * into the console rebuilds it — which is exactly what render() already does
   * when it finds no #console-main.
   */
  function renderPricing() {
    leaveConsole();
    document.body.classList.remove("landing");
    var host = $("main");
    host.innerHTML = "";
    // Every figure is derived from the server's own limits; the only thing
    // passed in is whether this visitor already holds Developer+.
    DevPricing.view(host, { developer: !!(me && me.developer) });
    host.appendChild($("tpl-devfoot").content.cloneNode(true));
    hydrate(host);
    document.title = "Pricing · Alline Developer";
  }
  function viewMonetization() {
    // Prices, earnings, and an honest account of why nothing sells yet.
    DevMonetization.view(main(), api, head);
  }
  function viewSimulator() {
    // Runs the real runtime against a folder off your disk — see simulator.js.
    DevSimulator.view(main(), head);
  }
  // ── Inbox ─────────────────────────────────────────────────────────────
  //
  // What happened to your apps, keys and plan, and what Alline announces.
  // Items come from /dev/v1/inbox; opening one marks it read. Talking to a
  // person stays in Alline Advice — this is a list of events, not a chat.

  var INBOX_FILTERS = [
    ["all", "All"], ["review", "Reviews"], ["security", "Security"], ["usage", "Usage"],
    ["account", "Account"], ["alline", "From Alline"],
  ];
  var inboxFilter = "all";
  var inboxData = null;
  var openItem = null;

  function inboxGroup(it) { return it.kind === "announcement" || it.kind === "beta" ? "alline" : it.kind; }

  /** The mark says what kind of thing it is, and how much it needs you. */
  function inboxMark(it) {
    if (it.level === 2) return ["warning", "coral"];
    if (it.kind === "review") return /^submit:/.test(it.id) ? ["squareAndArrowUp", "blue"] : ["checkmarkCircle", "green"];
    if (it.kind === "security") return ["key", it.level === 1 ? "amber" : "teal"];
    if (it.kind === "usage") return ["chartUptrend", "amber"];
    if (it.kind === "account") return ["creditcard", "blue"];
    if (it.kind === "beta") return ["bolt", "orange"];
    return ["info", "sky"];
  }

  var unreadAt = 0;
  /** Keep the sidebar badge honest without asking on every click. */
  function refreshUnread(force) {
    if (!me || (!force && Date.now() - unreadAt < 30000)) return;
    unreadAt = Date.now();
    api("/dev/v1/inbox/unread").then(function (r) { DevConsole.badge("inbox", r.unread || 0); }, function () {});
  }

  async function viewInbox() {
    main().innerHTML =
      '<div class="page-head"><div class="view-head"><h1>Inbox</h1>' +
        "<p>Review decisions, security events, usage alerts and news from Alline.</p></div>" +
        '<div class="page-actions"><button type="button" class="btn ghost" id="ib-readall" disabled>' + sf("checkmark") + "Mark all as read</button></div></div>" +
      '<div class="ib-filters" role="tablist" aria-label="Filter" id="ib-filters"></div>' +
      '<div class="panel ib-list" id="ib-list"><div class="empty-line">Loading…</div></div>' +
      '<div class="ib-help">' + DevConsole.tile("bubbles", "sky") +
        "<div><b>Need a person?</b><span>Questions about a review, the SDK or your account go to Alline Advice.</span></div>" +
        '<a class="btn ghost small" href="https://advice.allinechat.com" target="_blank" rel="noopener">Open Alline Advice ' + sf("arrowUpRight") + "</a></div>";

    $("ib-readall").addEventListener("click", async function () {
      try {
        var r = await api("/dev/v1/inbox/read", { method: "POST", body: { all: true } });
        inboxData.items.forEach(function (i) { i.read = true; });
        DevConsole.badge("inbox", r.unread || 0);
        paintInbox();
      } catch (e) { toast(e.message); }
    });

    try { inboxData = await api("/dev/v1/inbox"); }
    catch (e) {
      $("ib-list").innerHTML = '<div class="empty-line">Could not load your inbox: ' + esc(e.message) + "</div>";
      return;
    }
    if (!$("ib-list")) return;                 // navigated away
    DevConsole.badge("inbox", inboxData.unread || 0);
    paintInbox();
  }

  function paintInbox() {
    var items = inboxData.items || [];
    var unreadIn = function (g) {
      return items.filter(function (i) { return !i.read && (g === "all" || inboxGroup(i) === g); }).length;
    };
    $("ib-filters").innerHTML = INBOX_FILTERS.map(function (f) {
      var n = unreadIn(f[0]);
      return '<button type="button" role="tab" class="ib-filter' + (inboxFilter === f[0] ? " on" : "") + '" data-f="' + f[0] + '"' +
        ' aria-selected="' + (inboxFilter === f[0]) + '">' + esc(f[1]) + (n ? '<span class="ib-n">' + n + "</span>" : "") + "</button>";
    }).join("");
    $("ib-filters").querySelectorAll(".ib-filter").forEach(function (b) {
      b.addEventListener("click", function () { inboxFilter = b.getAttribute("data-f"); openItem = null; paintInbox(); });
    });
    $("ib-readall").disabled = !unreadIn("all");

    var shown = items.filter(function (i) { return inboxFilter === "all" || inboxGroup(i) === inboxFilter; });
    if (!shown.length) {
      var EMPTY = {
        all: "Nothing here yet. Review decisions, key changes and usage alerts will appear as they happen.",
        review: "No review activity yet. Submitting a Mini App puts a receipt here, and the decision follows.",
        security: "No security events. Key rotations, revocations and anything that needs your attention land here.",
        usage: "No usage alerts. You'll hear here at 80% and 100% of a project's monthly requests.",
        account: "No account changes.",
        alline: "No announcements right now.",
      };
      $("ib-list").innerHTML = '<div class="ib-empty">' + DevConsole.tile("tray", "slate", "lg") + "<p>" + esc(EMPTY[inboxFilter]) + "</p></div>";
      return;
    }

    $("ib-list").innerHTML = shown.map(function (it) {
      var mk = inboxMark(it);
      var open = openItem === it.id;
      return '<div class="ib-item' + (it.read ? "" : " unread") + (open ? " open" : "") + '" data-id="' + esc(it.id) + '">' +
        '<button type="button" class="ib-row" aria-expanded="' + open + '">' +
          DevConsole.tile(mk[0], mk[1], "sm") +
          '<span class="ib-text"><b>' + esc(it.title) + "</b><span>" + esc(it.body) + "</span></span>" +
          '<span class="ib-when">' + esc(ago(it.at)) + "</span>" +
          '<span class="ib-dot" aria-label="' + (it.read ? "Read" : "Unread") + '"></span>' +
        "</button>" +
        (open ? '<div class="ib-body"><p>' + esc(it.body) + "</p>" +
          '<div class="ib-actions">' +
            (it.href ? '<a class="btn small" href="' + esc(it.href) + '">' + esc(it.cta || "Open") + "</a>" : "") +
            (it.kind === "beta" && it.betaKey
              ? '<button type="button" class="btn small ' + (it.joined ? "ghost" : "") + '" data-beta="' + esc(it.betaKey) + '">' +
                  (it.joined ? "Leave beta" : "Join beta") + "</button>"
              : "") +
            '<span class="ib-date">' + esc(new Date(it.at).toLocaleString()) + "</span>" +
          "</div></div>" : "") +
      "</div>";
    }).join("");
    hydrate($("ib-list"));

    $("ib-list").querySelectorAll(".ib-row").forEach(function (row) {
      row.addEventListener("click", function () {
        var id = row.parentNode.getAttribute("data-id");
        openItem = openItem === id ? null : id;
        var it = items.filter(function (x) { return x.id === id; })[0];
        if (it && !it.read) {
          it.read = true;
          api("/dev/v1/inbox/read", { method: "POST", body: { ids: [id] } })
            .then(function (r) { DevConsole.badge("inbox", r.unread || 0); }, function () {});
        }
        paintInbox();
      });
    });
    $("ib-list").querySelectorAll("[data-beta]").forEach(function (b) {
      b.addEventListener("click", async function () {
        var key = b.getAttribute("data-beta");
        var it = items.filter(function (x) { return x.betaKey === key; })[0];
        try {
          await api("/dev/v1/betas/" + encodeURIComponent(key), { method: "POST", body: { join: !it.joined } });
          it.joined = !it.joined;
          toast(it.joined ? "You joined the beta" : "You left the beta");
          paintInbox();
        } catch (e) { toast(e.message); }
      });
    });
  }

  // Developer levels, cheapest first. Prices and availability come from the
  // server's /billing/v1/config; this only says what each one is called.
  var DEV_LEVELS = [
    { id: "plus", name: "Developer+", line: "Live preview, debug builds, analytics and 50x the free API allowance." },
    { id: "pro", name: "Developer Pro", line: "Five times Developer+, priority review and Alline Plus 512 GB included." },
    { id: "max", name: "Developer Max", line: "Twenty times Developer+, priority review and Alline Plus 1 TB included." }
  ];

  async function viewBilling() {
    var host = main();
    host.innerHTML = head("Billing", "Your developer plan, and what it unlocks.") +
      '<div class="panel"><p class="panel-sub">Loading your plan…</p></div>';
    var status = null, cfg = null;
    try {
      var both = await Promise.all([
        api("/billing/v1/subscription"),
        fetch(API + "/billing/v1/config").then(function (r) { return r.json(); })
      ]);
      status = both[0]; cfg = both[1];
    } catch (e) {
      host.innerHTML = head("Billing", "Your developer plan, and what it unlocks.") +
        '<div class="panel"><p class="panel-sub">Couldn’t load billing: ' + esc(e.message) + "</p></div>";
      return;
    }
    var dev = (status && status.tiers && status.tiers.devplus) || {};
    var current = dev.active ? (dev.devPlan || "plus") : null;
    var offers = (cfg && cfg.devplus && cfg.devplus.plans) || [];
    var justPaid = /[?&]success=1/.test(location.search);

    var cur = current ? DEV_LEVELS.filter(function (l) { return l.id === current; })[0] : null;
    var summary = '<div class="panel bill-now">' +
      "<h3>" + (cur ? esc(cur.name) : "Free") + "</h3>" +
      '<p class="panel-sub">' + (cur
        ? (dev.willRenew ? "Renews " : "Ends ") + new Date(dev.until).toLocaleDateString() + "."
        : (justPaid ? "Payment received. Your plan switches on within a minute; this page updates by itself."
                    : "Publishing is free and always will be. A plan adds the tooling and the headroom.")) + "</p>" +
      (cur && dev.provider === "paddle" ? '<button class="btn ghost" id="bill-manage" type="button">Manage subscription</button>' : "") +
      "</div>";

    var cards = '<div class="bill-plans">' + DEV_LEVELS.map(function (l) {
      var o = offers.filter(function (x) { return x.id === l.id; })[0];
      var price = o ? "$" + o.price.amount : "";
      var isCur = current === l.id;
      var btn = isCur ? '<span class="pill">Your plan</span>'
        : current ? '<span class="panel-sub">To switch, cancel your current plan in Manage subscription, then choose this one.</span>'
        : (o && o.available) ? '<button class="btn" type="button" data-buy="' + l.id + '">Choose ' + esc(l.name) + "</button>"
        : '<span class="panel-sub">Not available yet</span>';
      return '<div class="panel bill-plan' + (isCur ? " is-current" : "") + '">' +
        "<h3>" + esc(l.name) + "</h3>" +
        '<p class="bill-price">' + price + '<span> / month</span></p>' +
        '<p class="panel-sub">' + esc(l.line) + "</p>" + btn + "</div>";
    }).join("") + "</div>";

    host.innerHTML = head("Billing", "Your developer plan, and what it unlocks.") + summary + cards +
      '<p class="panel-sub" style="margin-top:16px">Payments are processed by Paddle. <a href="/pricing">Compare every limit</a></p>';

    host.querySelectorAll("[data-buy]").forEach(function (b) {
      b.addEventListener("click", async function () {
        b.disabled = true;
        try {
          var r = await api("/billing/v1/paddle/checkout", { method: "POST", body: { platform: "web", tier: "devplus", devPlan: b.dataset.buy } });
          if (r && r.url) location.href = r.url;
        } catch (e) {
          b.disabled = false;
          toast(e.message === "already_subscribed" ? "You already have a developer plan." : "Couldn't start checkout: " + e.message);
        }
      });
    });
    var mg = $("bill-manage");
    if (mg) mg.addEventListener("click", async function () {
      mg.disabled = true;
      try {
        var r = await api("/billing/v1/paddle/portal", { method: "POST", body: {} });
        if (r && r.url) location.href = r.url;
      } catch (e) { mg.disabled = false; toast("Couldn't open billing: " + e.message); }
    });

    // Back from checkout: the webhook switches the plan on; look again shortly.
    if (justPaid && !current && !viewBilling._polled) {
      viewBilling._polled = true;
      setTimeout(function () { if (location.pathname === "/billing") viewBilling(); }, 5000);
    }
  }

  var stopMiniApps = null;
  function renderMiniApps() {
    leaveConsole();
    document.body.classList.remove("landing");
    var host = $("main");
    stopMiniApps = DevMiniApps.view(host);
    hydrate(host);
    document.title = "Mini Apps · Alline Developer";
  }

  function renderDocs() {
    leaveConsole();
    document.body.classList.remove("landing");
    document.body.classList.add("in-docs");
    var host = $("main");
    var title = DevDocs.view(host, location.pathname);
    hydrate(host);
    document.title = title + " · Alline Developer docs";
  }

  function renderLanding() {
    leaveConsole();
    document.body.classList.add("landing");
    mount("tpl-landing");
    var lp = document.querySelector(".lp");
    if (lp) { lp.appendChild($("tpl-devfoot").content.cloneNode(true)); hydrate(lp); }
    markTab("");
    document.title = "Alline Developer";
    revealOnScroll();
  }

  /** Fade landing sections in as they arrive. Content is visible without this:
   *  the hidden state only exists once `.js` is on the page. */
  function revealOnScroll() {
    var root = document.querySelector(".lp");
    if (!root || !("IntersectionObserver" in window)) return;
    root.classList.add("js");
    var io = new IntersectionObserver(function (entries) {
      entries.forEach(function (e) {
        if (e.isIntersecting) { e.target.classList.add("on"); io.unobserve(e.target); }
      });
    }, { rootMargin: "0px 0px -8% 0px" });
    root.querySelectorAll(".rv").forEach(function (el) { io.observe(el); });
  }

  function markTab(view) {
    var tabs = $("tabs").querySelectorAll("a");
    for (var i = 0; i < tabs.length; i++) {
      tabs[i].classList.toggle("on", tabs[i].dataset.view === view);
    }
  }

  /**
   * A console page asked for while signed out. Says so, offers the log-in, and
   * remembers where they were going so signing in lands them there.
   */
  function renderSignedOut() {
    leaveConsole();
    document.body.classList.remove("landing");
    window.__afterLogin = location.pathname;
    mount("tpl-signedout");
    document.title = "Log in · Alline Developer";
    if (window.__signInError) {
      $("signedout-why").textContent = window.__signInError;
      $("signedout-why").hidden = false;
    }
    $("gate-login").addEventListener("click", openLogin);
  }

  // ── publish ───────────────────────────────────────────────────────────
  //
  // One form, five sections, and a rail that shows the listing as Discover
  // will and counts what is still missing. Every check here mirrors a rule the
  // server enforces in POST /dev/v1/apps, so the form can say "no" before the
  // upload instead of after it.

  var LIMIT_FILES = 200;                      // SUBMISSION_MAX_FILES on the server
  var LIMIT_BYTES = 8 * 1024 * 1024;          // SUBMISSION_MAX_BYTES on the server
  var VERSION_RE = /^\d+\.\d+(\.\d+)?$/;
  var existingApps = null;                    // the account's submissions, for update detection

  function draftKey() { return "dev::publish-draft::" + String((me && (me.username || me.id)) || ""); }
  function saveDraft() {
    try {
      localStorage.setItem(draftKey(), JSON.stringify({
        name: $("f-name").value, category: $("f-category").value, desc: $("f-desc").value,
        version: $("f-version").value, changelog: $("f-changelog").value,
      }));
      $("pub-draft").textContent = "Draft saved on this device. Review usually takes a few days.";
    } catch (e) { void e; }
  }
  function loadDraft() {
    try { return JSON.parse(localStorage.getItem(draftKey()) || "null"); } catch (e) { return null; }
  }
  function clearDraft() { try { localStorage.removeItem(draftKey()); } catch (e) { void e; } }

  function renderCreate() {
    document.body.classList.remove("landing");
    mount("tpl-create");

    var sel = $("f-category");
    CATEGORIES.forEach(function (c) {
      var o = document.createElement("option");
      o.value = c; o.textContent = c;
      sel.appendChild(o);
    });

    // A draft from an earlier visit, unless a folder already filled the form.
    var d = loadDraft();
    if (d) {
      if (d.name) $("f-name").value = d.name;
      if (d.category && CATEGORIES.indexOf(d.category) >= 0) sel.value = d.category;
      if (d.desc) $("f-desc").value = d.desc;
      if (d.version) $("f-version").value = d.version;
      if (d.changelog) $("f-changelog").value = d.changelog;
    }

    wireFolderDrop();
    wireIconPicker();
    wirePreviewDrop();

    var form = $("pub-form");
    form.addEventListener("input", function (e) {
      if (e.target.id === "f-version") $("f-version").classList.remove("invalid");
      refresh();
      if (/^f-/.test(e.target.id || "")) saveDraft();
    });
    form.addEventListener("change", function () { refresh(); saveDraft(); });
    $("f-version").addEventListener("blur", paintVersion);
    form.addEventListener("submit", submit);

    if (folder) paintFolder();
    paintIcon();
    paintPreviews();
    refresh();

    // Whether this folder is an update to something already submitted.
    api("/dev/v1/apps").then(function (r) {
      existingApps = r.apps || [];
      paintUpdate();
    }, function () { existingApps = []; });
  }

  /** Repaint everything that depends on the form's values. */
  function refresh() {
    if (!$("pub-form")) return;
    $("name-count").textContent = $("f-name").value.length + " / 40";
    $("desc-count").textContent = $("f-desc").value.length + " / 1200";
    paintStore();
    paintChecklist();
  }

  // ── Build ──
  function wireFolderDrop() {
    var drop = $("drop");
    var input = $("drop-input");
    drop.addEventListener("click", function () { input.click(); });
    drop.addEventListener("keydown", function (e) {
      if (e.key === "Enter" || e.key === " ") { e.preventDefault(); input.click(); }
    });
    input.addEventListener("change", function () {
      takeFiles(Array.from(input.files || []));
      input.value = "";
    });

    ["dragenter", "dragover"].forEach(function (ev) {
      drop.addEventListener(ev, function (e) { e.preventDefault(); drop.classList.add("over"); });
    });
    ["dragleave", "drop"].forEach(function (ev) {
      drop.addEventListener(ev, function (e) { e.preventDefault(); drop.classList.remove("over"); });
    });
    drop.addEventListener("drop", function (e) {
      e.preventDefault();
      // Both of these MUST be read synchronously: the DataTransfer is emptied as
      // soon as the handler yields, so anything grabbed after an `await` comes
      // back null. That is why the entries are collected here and the async work
      // happens afterwards.
      var entries = [];
      var items = e.dataTransfer && e.dataTransfer.items;
      if (items) {
        for (var i = 0; i < items.length; i++) {
          var ent = items[i].webkitGetAsEntry && items[i].webkitGetAsEntry();
          if (ent) entries.push(ent);
        }
      }
      var plain = e.dataTransfer ? Array.from(e.dataTransfer.files || []) : [];
      var types = e.dataTransfer ? Array.from(e.dataTransfer.types || []) : [];
      handleDrop(entries, plain, types);
    });
  }

  /**
   * Take whatever the drop produced.
   *
   * Directory entries are walked; anything else falls back to the plain file
   * list, which is what a browser hands over when it will not expose entries at
   * all. A folder full of files and a list of files with paths are the same
   * thing here.
   */
  async function handleDrop(entries, plainFiles, types) {
    var dirs = entries.filter(function (en) { return en.isDirectory; });
    if (dirs.length) {
      var collected = [];
      for (var i = 0; i < dirs.length; i++) {
        collected = collected.concat(await walk(dirs[i], dirs[i].name));
      }
      if (collected.length) return takeFiles(collected);
    }
    var fileEntries = entries.filter(function (en) { return en.isFile; });
    if (fileEntries.length) {
      var got = [];
      for (var j = 0; j < fileEntries.length; j++) {
        var f = await entryFile(fileEntries[j]);
        if (f) { f.__path = fileEntries[j].fullPath.replace(/^\//, ""); got.push(f); }
      }
      if (got.length) return takeFiles(got);
    }
    if (plainFiles.length) return takeFiles(plainFiles);

    // A drag that carries no "Files" type never had the bytes attached:
    // dragging out of an editor's sidebar, a zip viewer or a browser tab hands
    // over a path or a URL and nothing else.
    var kinds = (types || []).join(", ") || "nothing";
    if ((types || []).indexOf("Files") < 0) {
      return showError(
        "That drag didn't carry any files — it came through as " + kinds + ". " +
        "Dragging out of an editor sidebar or an archive does that. Drag the folder " +
        "from your file manager, or click to choose it."
      );
    }
    showError("The folder came through empty. Click to choose it instead.");
  }

  function entryFile(entry) {
    return new Promise(function (resolve) {
      entry.file(function (f) { resolve(f); }, function () { resolve(null); });
    });
  }

  /** Every file under a dropped directory, with its path relative to the drop. */
  function walk(dir, prefix) {
    async function readAll(reader) {
      // readEntries returns at most 100 per call and signals the end with an
      // empty batch — a single call silently truncates a folder of 101 files.
      var all = [];
      for (;;) {
        var batch = await new Promise(function (resolve) {
          reader.readEntries(function (list) { resolve(list); }, function () { resolve([]); });
        });
        if (!batch.length) return all;
        all = all.concat(batch);
      }
    }
    async function visit(entry, base) {
      if (entry.isFile) {
        var f = await entryFile(entry);
        if (!f) return [];
        f.__path = base + "/" + entry.name;
        return [f];
      }
      var children = await readAll(entry.createReader());
      var out = [];
      for (var i = 0; i < children.length; i++) {
        out = out.concat(await visit(children[i], base + "/" + entry.name));
      }
      return out;
    }
    return (async function () {
      var children = await readAll(dir.createReader());
      var out = [];
      for (var i = 0; i < children.length; i++) {
        out = out.concat(await visit(children[i], prefix));
      }
      return out;
    })();
  }

  var TEXT_RE = /\.(js|mjs|cjs|ts|tsx|json|css|html|md|txt|svg)$/i;
  var SKIP_RE = /(^|\/)(node_modules|\.git|dist|build|\.DS_Store)(\/|$)/;

  async function takeFiles(files) {
    if (!files.length) return;
    var picked = [];
    for (var i = 0; i < files.length; i++) {
      var f = files[i];
      var rel = f.__path || f.webkitRelativePath || f.name;
      if (SKIP_RE.test(rel)) continue;         // build output and VCS are not the app
      if (!TEXT_RE.test(rel)) continue;
      picked.push({ file: f, path: rel.split("/").slice(1).join("/") || rel });
    }
    if (!picked.length) return showError("That folder has no Mini App source in it.");

    var out = [];
    for (var j = 0; j < picked.length; j++) {
      out.push({ path: picked[j].path, text: await readText(picked[j].file) });
    }
    var manifestFile = out.find(function (f) { return /(^|\/)alline\.json$/.test(f.path); });
    if (!manifestFile) return showError("There is no alline.json in that folder. Choose the folder that contains it.");
    var manifest;
    try { manifest = JSON.parse(manifestFile.text); }
    catch (e) { return showError("alline.json is not valid JSON: " + e.message); }

    var root = (picked[0].file.__path || picked[0].file.webkitRelativePath || "").split("/")[0];
    folder = { name: root || manifest.name || "Mini App", files: out, manifest: manifest };
    showError("");
    prefillFrom(manifest);
    paintFolder();
    paintUpdate();
    refresh();
    saveDraft();
  }

  function readText(file) {
    return new Promise(function (resolve) {
      var r = new FileReader();
      r.onload = function () { resolve(String(r.result || "")); };
      r.onerror = function () { resolve(""); };
      r.readAsText(file);
    });
  }

  /** The manifest is the source of truth for what it names; the form follows it. */
  function prefillFrom(m) {
    if (m.name && !$("f-name").value.trim()) $("f-name").value = String(m.name).slice(0, 40);
    if (m.version) $("f-version").value = String(m.version);
    if (m.description && !$("f-desc").value.trim()) $("f-desc").value = String(m.description).slice(0, 1200);
    if (m.category && CATEGORIES.indexOf(m.category) >= 0) $("f-category").value = m.category;
    paintVersion();
  }

  /** Bytes the server will count: the files, the icon and the screenshots. */
  function submissionBytes() {
    var n = 0;
    if (folder) folder.files.forEach(function (f) { n += f.text.length; });
    n += icon.length;
    previews.forEach(function (p) { n += p.length; });
    return n;
  }
  function kb(n) {
    return n >= 1024 * 1024 ? (n / 1024 / 1024).toFixed(1) + " MB" : Math.max(1, Math.round(n / 1024)) + " KB";
  }

  /** The server's rules, run here first. `ok: false` blocks submitting. */
  function buildChecks() {
    if (!folder) return [];
    var m = folder.manifest;
    var entry = String(m.entry || "app.js");
    var entryFile = folder.files.filter(function (f) { return f.path.endsWith(entry); })[0];
    var modules = entryFile && /^\s*(import|export)\s/m.test(entryFile.text);
    var bytes = submissionBytes();
    return [
      { ok: true, label: "alline.json is valid" },
      { ok: !!entryFile, label: entryFile ? "Entry file " + entry + " found" : "Entry file " + entry + " is not in the folder" },
      { ok: !!entryFile && !modules,
        label: modules ? entry + " uses import/export" : "Single-file bundle",
        detail: modules ? "Upload the built bundle — LIVE preview and node miniapps/build.js both write it." : "" },
      { ok: folder.files.length <= LIMIT_FILES, label: folder.files.length + " of " + LIMIT_FILES + " files" },
      { ok: bytes <= LIMIT_BYTES, label: kb(bytes) + " of 8 MB, including icon and screenshots" },
    ];
  }

  function paintFolder() {
    var el = $("build");
    if (!el) return;
    var m = folder.manifest;
    var perms = Array.isArray(m.permissions) ? m.permissions : [];
    var checks = buildChecks();
    el.hidden = false;
    $("drop").hidden = true;
    $("drop-help").hidden = true;
    el.innerHTML =
      '<div class="build-head">' + DevConsole.tile("folder", "blue") +
        "<div><b>" + esc(folder.name) + "</b><span>" + folder.files.length + " file" + (folder.files.length === 1 ? "" : "s") +
        " · " + kb(folder.files.reduce(function (n, f) { return n + f.text.length; }, 0)) + "</span></div>" +
        '<button type="button" class="btn ghost small" id="build-replace">Replace folder</button></div>' +
      '<dl class="build-kv">' +
        "<div><dt>ID</dt><dd><code>" + esc(m.id || "set from the name") + "</code></dd></div>" +
        "<div><dt>Version</dt><dd><code>" + esc(m.version || "—") + "</code></dd></div>" +
        "<div><dt>Entry</dt><dd><code>" + esc(m.entry || "app.js") + "</code></dd></div>" +
        "<div><dt>SDK</dt><dd><code>" + esc(m.sdk || "—") + "</code></dd></div>" +
      "</dl>" +
      '<div class="build-perms"><span>Permissions</span>' + (perms.length
        ? perms.map(function (p) { return '<code class="perm-chip">' + esc(p) + "</code>"; }).join("")
        : '<em>None — the app asks for nothing.</em>') + "</div>" +
      '<ul class="build-checks">' + checks.map(function (c) {
        return '<li class="' + (c.ok ? "ok" : "bad") + '">' + sf(c.ok ? "checkmarkCircleFill" : "xmarkCircle") +
          "<div><span>" + esc(c.label) + "</span>" + (c.detail ? "<small>" + esc(c.detail) + "</small>" : "") + "</div></li>";
      }).join("") + "</ul>" +
      '<details class="build-files"><summary>Files (' + folder.files.length + ")</summary>" +
        '<div class="file-list">' + folder.files.map(function (f) {
          return "<div" + (/(^|\/)alline\.json$/.test(f.path) ? ' class="is-manifest"' : "") + ">" + esc(f.path) + "</div>";
        }).join("") + "</div></details>";
    $("build-replace").addEventListener("click", function () { $("drop-input").click(); });
  }

  /** Name of the app this folder would update, if any, matched the way the server matches. */
  function existingFor() {
    if (!folder || !existingApps) return null;
    var name = $("f-name").value.trim() || folder.manifest.name || "";
    var id = String(folder.manifest.id || name.toLowerCase().replace(/[^a-z0-9]+/g, "."));
    return existingApps.filter(function (a) { return a.appId === id; })[0] || null;
  }

  function paintUpdate() {
    var el = $("pub-update");
    if (!el) return;
    var a = existingFor();
    if (!a) { el.hidden = true; el.innerHTML = ""; paintVersion(); return; }
    el.hidden = false;
    el.innerHTML = DevConsole.tile("arrowClockwise", "blue", "sm") +
      "<div><b>Update to " + esc(a.name) + "</b>" +
      "<span>Current version <code>" + esc(a.version) + "</code> · " +
        '<span class="st st-' + esc(a.status) + '">' + esc(STATUS_TEXT[a.status] || a.status) + "</span></span>" +
      (a.statusNote && a.status === "rejected"
        ? '<p class="pub-note"><b>Reviewer\'s note:</b> ' + esc(a.statusNote) + "</p>" : "") +
      "</div>";
    paintVersion();
  }

  function cmpVersion(a, b) {
    var x = String(a).split(".").map(Number), y = String(b).split(".").map(Number);
    for (var i = 0; i < 3; i++) {
      var d = (x[i] || 0) - (y[i] || 0);
      if (d) return d;
    }
    return 0;
  }

  /** Inline help for the version: format first, then how it relates to what is live. */
  function paintVersion() {
    var input = $("f-version"), help = $("version-help");
    if (!input) return;
    var v = input.value.trim();
    var a = existingFor();
    input.classList.toggle("invalid", !!v && !VERSION_RE.test(v));
    help.classList.remove("warn", "bad");
    if (v && !VERSION_RE.test(v)) {
      help.textContent = "Use major.minor.patch — for example 1.0.0.";
      help.classList.add("bad");
    } else if (a && v && cmpVersion(v, a.version) <= 0) {
      help.textContent = "This is not higher than the current " + a.version + ". Bump it so people get the update.";
      help.classList.add("warn");
    } else if (a) {
      help.textContent = "Updates " + a.name + " from " + a.version + ".";
    } else {
      help.textContent = "Major.minor.patch, e.g. 1.0.0. Filled in from your manifest.";
    }
  }

  // ── Icon ──
  function wireIconPicker() {
    var slot = $("icon-slot");
    var input = $("icon-input");
    function pick() { input.click(); }
    slot.addEventListener("click", pick);
    $("icon-pick").addEventListener("click", pick);
    slot.addEventListener("keydown", function (e) {
      if (e.key === "Enter" || e.key === " ") { e.preventDefault(); pick(); }
    });
    input.addEventListener("change", async function () {
      var f = (input.files || [])[0];
      input.value = "";
      if (f) await takeIcon(f);
    });
    ["dragenter", "dragover"].forEach(function (ev) {
      slot.addEventListener(ev, function (e) { e.preventDefault(); slot.classList.add("over"); });
    });
    ["dragleave", "drop"].forEach(function (ev) {
      slot.addEventListener(ev, function (e) { e.preventDefault(); slot.classList.remove("over"); });
    });
    slot.addEventListener("drop", async function (e) {
      e.preventDefault();
      var f = Array.from(e.dataTransfer.files || []).filter(function (x) { return /^image\//.test(x.type); })[0];
      if (f) await takeIcon(f);
    });
    $("icon-clear").addEventListener("click", function () { icon = ""; paintIcon(); refresh(); });
  }

  /** Square-check before accepting: a stretched icon is worse than none. */
  async function takeIcon(file) {
    var dims = await imageSize(file);
    if (dims && Math.abs(dims.w - dims.h) > Math.max(dims.w, dims.h) * 0.02) {
      return showError("The icon must be square — that image is " + dims.w + " × " + dims.h + ".");
    }
    if (dims && Math.min(dims.w, dims.h) < 512) {
      return showError("The icon must be at least 512 × 512 — that image is " + dims.w + " × " + dims.h + ".");
    }
    showError("");
    icon = await toJpeg(file, 512, 0.9);
    paintIcon();
    refresh();
  }
  function imageSize(file) {
    return new Promise(function (resolve) {
      var url = URL.createObjectURL(file);
      var img = new Image();
      img.onload = function () { URL.revokeObjectURL(url); resolve({ w: img.naturalWidth, h: img.naturalHeight }); };
      img.onerror = function () { URL.revokeObjectURL(url); resolve(null); };
      img.src = url;
    });
  }

  function paintIcon() {
    var slot = $("icon-slot");
    if (!slot) return;
    var bg = icon ? "url(" + icon + ")" : "";
    slot.style.backgroundImage = bg;
    slot.classList.toggle("filled", !!icon);
    $("icon-clear").hidden = !icon;
    $("icon-pick").textContent = icon ? "Replace" : "Choose image";
    $("icon-sizes").hidden = !icon;
    $("ic-64").style.backgroundImage = bg;
    $("ic-40").style.backgroundImage = bg;
  }

  // ── Screenshots ──
  function wirePreviewDrop() {
    var input = $("prev-input");
    input.addEventListener("change", function () {
      takeImages(Array.from(input.files || []));
      input.value = "";
    });
    var wrap = $("previews");
    ["dragenter", "dragover"].forEach(function (ev) {
      wrap.addEventListener(ev, function (e) { e.preventDefault(); wrap.classList.add("over"); });
    });
    ["dragleave", "drop"].forEach(function (ev) {
      wrap.addEventListener(ev, function (e) { e.preventDefault(); wrap.classList.remove("over"); });
    });
    wrap.addEventListener("drop", function (e) {
      takeImages(Array.from(e.dataTransfer.files || []).filter(function (f) { return /^image\//.test(f.type); }));
    });
  }

  async function takeImages(files) {
    for (var i = 0; i < files.length && previews.length < 6; i++) {
      var shot = await toJpeg(files[i], 1280, 0.82);
      if (shot) previews.push(shot);
    }
    paintPreviews();
    refresh();
  }

  /**
   * Re-encode a picked image as JPEG at a sane size.
   *
   * PNG screenshots off a phone are routinely several megabytes, and these
   * travel inside the submission JSON. Drawn through a canvas so what leaves
   * the browser is always JPEG, whatever was dropped in.
   */
  function toJpeg(file, maxSide, quality) {
    return new Promise(function (resolve) {
      var url = URL.createObjectURL(file);
      var img = new Image();
      img.onload = function () {
        var w = img.naturalWidth, h = img.naturalHeight;
        var scale = Math.min(1, maxSide / Math.max(w, h));
        var c = document.createElement("canvas");
        c.width = Math.max(1, Math.round(w * scale));
        c.height = Math.max(1, Math.round(h * scale));
        var ctx = c.getContext("2d");
        // JPEG has no alpha; without this, transparent PNG corners come out black.
        ctx.fillStyle = "#ffffff";
        ctx.fillRect(0, 0, c.width, c.height);
        ctx.drawImage(img, 0, 0, c.width, c.height);
        URL.revokeObjectURL(url);
        resolve(c.toDataURL("image/jpeg", quality));
      };
      img.onerror = function () { URL.revokeObjectURL(url); resolve(""); };
      img.src = url;
    });
  }

  function paintPreviews() {
    var wrap = $("previews");
    if (!wrap) return;
    wrap.innerHTML = "";
    previews.forEach(function (src, i) {
      var box = document.createElement("div");
      box.className = "shot";
      box.style.backgroundImage = "url(" + src + ")";
      var n = document.createElement("span");
      n.className = "shot-n";
      n.textContent = String(i + 1);
      var x = document.createElement("button");
      x.type = "button";
      x.className = "shot-x";
      x.innerHTML = sf("xmark");
      x.setAttribute("aria-label", "Remove screenshot " + (i + 1));
      x.addEventListener("click", function () { previews.splice(i, 1); paintPreviews(); refresh(); });
      box.appendChild(n);
      box.appendChild(x);
      wrap.appendChild(box);
    });
    if (previews.length < 6) {
      var add = document.createElement("button");
      add.type = "button";
      add.className = "shot shot-add";
      add.innerHTML = sf("plus") + "<span>Add</span>";
      add.setAttribute("aria-label", "Add screenshots");
      add.addEventListener("click", function () { $("prev-input").click(); });
      wrap.appendChild(add);
    }
    $("shot-count").textContent = previews.length + " / 6";
    if (folder) paintFolder();            // the size check counts screenshots too
  }

  // ── Rail ──
  function paintStore() {
    var name = $("f-name").value.trim();
    var desc = $("f-desc").value.trim();
    var ver = $("f-version").value.trim();
    $("sc-name").textContent = name || "Your app";
    $("sc-name").classList.toggle("ph", !name);
    $("sc-meta").textContent = $("f-category").value + (VERSION_RE.test(ver) ? " · " + ver : "");
    $("sc-desc").textContent = desc || "Your description appears here.";
    $("sc-desc").classList.toggle("ph", !desc);
    var ic = $("sc-icon");
    ic.style.backgroundImage = icon ? "url(" + icon + ")" : "";
    ic.innerHTML = icon ? "" : name ? esc(name.charAt(0).toUpperCase()) : sf("stack3d");
    $("sc-shots").innerHTML = previews.slice(0, 3).map(function (p) {
      return '<span style="background-image:url(' + p + ')"></span>';
    }).join("");
    $("sc-shots").hidden = !previews.length;
  }

  /** What submit() requires, in the order the form asks for it. */
  function requirements() {
    var checks = buildChecks();
    return [
      ["Build", !!folder && checks.every(function (c) { return c.ok; }), folder ? "Fix the build checks" : "Choose the folder"],
      ["Name", !!$("f-name").value.trim(), ""],
      ["Description", !!$("f-desc").value.trim(), ""],
      ["App icon", !!icon, ""],
      ["Version", VERSION_RE.test($("f-version").value.trim()), ""],
      ["Terms of Service", $("f-terms").checked, ""],
      ["Age confirmation", $("f-age").checked, ""],
    ];
  }

  function paintChecklist() {
    var list = $("req-list");
    if (!list) return;
    var items = requirements();
    var done = items.filter(function (it) { return it[1]; }).length;
    $("ready-n").textContent = done + " / " + items.length;
    $("ready-bar").style.width = Math.round((done / items.length) * 100) + "%";
    $("ready-bar").parentNode.classList.toggle("full", done === items.length);
    list.innerHTML = items.map(function (it) {
      return '<li class="' + (it[1] ? "done" : "") + '"><span aria-hidden="true">' + sf("checkmark") + "</span>" +
        esc(it[0]) + (!it[1] && it[2] ? "<small>" + esc(it[2]) + "</small>" : "") +
        '<span class="sr-only">' + (it[1] ? " — done" : " — missing") + "</span></li>";
    }).join("");
    // Section numbers turn into ticks as each section is complete.
    var sections = {
      "num-build": items[0][1],
      "num-listing": items[1][1] && items[2][1],
      "num-media": items[3][1],
      "num-release": items[4][1],
      "num-terms": items[5][1] && items[6][1],
    };
    Object.keys(sections).forEach(function (id) {
      var el = $(id);
      if (!el) return;
      el.classList.toggle("done", !!sections[id]);
      el.innerHTML = sections[id] ? sf("checkmark") : esc(el.getAttribute("data-n"));
    });
  }

  function showError(msg) {
    var e = $("pub-err");
    if (!e) return;
    e.textContent = msg;
    e.hidden = !msg;
    if (msg) e.scrollIntoView({ behavior: "smooth", block: "center" });
  }

  async function submit(e) {
    e.preventDefault();
    var missing = requirements().filter(function (it) { return !it[1]; });
    if (missing.length) {
      var first = missing[0][0];
      var msg = {
        "Build": folder ? "The build has a problem — see the checks under Build." : "Choose your Mini App folder.",
        "Name": "Give your Mini App a name.",
        "Description": "Write a description — it is what people read in Discover.",
        "App icon": "Add an app icon — it is the first thing anyone sees.",
        "Version": "The version must look like 1.0.0.",
        "Terms of Service": "Accept the Terms of Service to submit.",
        "Age confirmation": "Confirm the age requirement to submit.",
      }[first];
      paintVersion();
      return showError(msg);
    }

    var btn = $("pub-btn");
    btn.disabled = true;
    btn.textContent = "Submitting…";
    showError("");
    try {
      await api("/dev/v1/apps", {
        method: "POST",
        body: {
          name: $("f-name").value.trim(),
          version: $("f-version").value.trim(),
          description: $("f-desc").value.trim(),
          changelog: $("f-changelog").value.trim(),
          category: $("f-category").value,
          icon: icon,
          previews: previews,
          files: folder.files,
          acceptedTerms: true,
          confirmedAge: true,
        },
      });
      folder = null;
      icon = "";
      previews = [];
      clearDraft();
      toast("Submitted for review.");
      go("/apps");
    } catch (err) {
      showError(err.message || "Could not submit.");
      btn.disabled = false;
      btn.textContent = "Submit for review";
    }
  }

  // ── One Mini App ──────────────────────────────────────────────────────
  //
  // Everything a developer can do to an app they own, on one page: see its
  // state and numbers, edit the listing text, list or unlist it, set a price,
  // withdraw a submission, delete the app. Name, icon, screenshots and code
  // change only through Publish, because those are what review approves.

  function fmtDate(iso) {
    if (!iso) return "—";
    var d = new Date(iso);
    return d.toLocaleDateString(undefined, { year: "numeric", month: "short", day: "numeric" });
  }
  function usd(cents) { return "$" + (cents / 100).toFixed(2); }

  async function viewApp(ref) {
    var host = main();
    host.innerHTML = '<div class="view-head pl-head"><a class="pl-back" href="/projects">' + sf("chevronLeft") +
      'My Mini Apps</a><h1>Loading…</h1></div>';
    var d;
    try { d = await api("/dev/v1/apps/" + encodeURIComponent(ref)); }
    catch (e) {
      host.innerHTML = '<div class="view-head pl-head"><a class="pl-back" href="/projects">' + sf("chevronLeft") +
        'My Mini Apps</a><h1>Not found</h1></div><div class="empty-line">' + esc(e.message) + "</div>";
      return;
    }
    if (location.pathname.indexOf("/projects/") !== 0) return;     // navigated away
    paintApp(host, d.app, d.series || []);
  }

  function paintApp(host, a, series) {
    var opens30 = series.reduce(function (n, s) { return n + s.opens; }, 0);
    var installs30 = series.reduce(function (n, s) { return n + s.installs; }, 0);
    var hue = hueOf(a.appId || a.name);
    var art = a.icon
      ? '<span class="ad-icon" style="background-image:url(' + esc(a.icon) + ')"></span>'
      : '<span class="ad-icon t-' + hue + '">' + esc((a.name || "?").charAt(0).toUpperCase()) + "</span>";
    var where = a.inDiscover ? '<span class="ad-flag t-green">' + sf("checkmarkCircleFill") + "In Discover</span>"
      : a.unlisted && (a.status === "approved" || a.live) ? '<span class="ad-flag t-slate">' + sf("eyeSlash") + "Unlisted</span>"
      : '<span class="ad-flag t-slate">' + sf("clock") + "Not in Discover yet</span>";

    host.innerHTML =
      '<div class="ad-top">' +
        '<div class="view-head pl-head">' +
          '<a class="pl-back" href="/projects">' + sf("chevronLeft") + "My Mini Apps</a>" +
          '<div class="ad-title">' + art +
            "<div><h1>" + esc(a.name) + "</h1>" +
              '<div class="ad-meta"><code>' + esc(a.appId) + "</code><span>v" + esc(a.version) + "</span>" +
                '<span class="st st-' + esc(a.status) + '">' + esc(STATUS_TEXT[a.status] || a.status) + "</span>" + where +
              "</div></div></div>" +
        "</div>" +
        '<div class="page-actions"><a class="btn" href="/create/mini-app">' + sf("squareAndArrowUp") + "Submit update</a></div>" +
      "</div>" +

      stateBanner(a) +

      '<div class="tiles">' +
        tile(num(a.installs || 0), "Installs", "stack3d", "blue", installs30 ? "+" + num(installs30) + " in 30 days" : "None in the last 30 days") +
        tile(num(opens30), "Opens", "app", "green", "Last 30 days") +
        tile(a.rating == null ? "—" : Number(a.rating).toFixed(1), "Rating", "starFill", "amber",
          a.ratingCount ? num(a.ratingCount) + (a.ratingCount === 1 ? " rating" : " ratings") : "No ratings yet") +
        tile(a.priceUsdCents ? usd(a.priceUsdCents) : "Free", "Price", "dollarsign", "orange", "Purchasing is not open yet") +
      "</div>" +

      '<div class="panel">' + panelHead("Opens", "Per day, last 30 days", "/analytics", "Analytics", "analytics") +
        opensChart(series) + "</div>" +

      '<div class="grid-lead">' +
        '<div class="ov-stack">' +
          listingPanel(a) +
          shotsPanel(a) +
          buildPanel(a) +
        "</div>" +
        '<div class="ov-stack">' +
          visibilityPanel(a) +
          pricePanel(a) +
          dangerPanel(a) +
        "</div>" +
      "</div>";

    hydrate(host);
    wireApp(host, a);
  }

  function num(n) { return Number(n || 0).toLocaleString(); }

  function stateBanner(a) {
    var live = a.live ? " Version <code>" + esc(a.live.version) + "</code> stays live in Discover meanwhile." : "";
    if (a.status === "in_review") {
      return '<div class="ad-banner t-blue">' + DevConsole.tile("clock", "blue", "sm") +
        "<div><b>Version " + esc(a.version) + " is with a reviewer</b>" +
        "<p>Review usually takes a few days. You'll see the decision here." + live + "</p></div>" +
        '<button type="button" class="btn ghost small" id="ad-withdraw">Withdraw</button></div>';
    }
    if (a.status === "rejected") {
      return '<div class="ad-banner t-coral">' + DevConsole.tile("warning", "coral", "sm") +
        "<div><b>Version " + esc(a.version) + " needs changes</b>" +
        (a.statusNote ? '<p class="ad-note">' + esc(a.statusNote) + "</p>" : "") +
        (a.live ? "<p>Version <code>" + esc(a.live.version) + "</code> is still live in Discover.</p>" : "") + "</div>" +
        '<a class="btn small" href="/create/mini-app">Submit a fix</a></div>';
    }
    if (a.status === "draft") {
      return '<div class="ad-banner t-slate">' + DevConsole.tile("tray", "slate", "sm") +
        "<div><b>Withdrawn</b><p>This version is not in review. Submit it again from Publish when it's ready.</p></div>" +
        '<a class="btn ghost small" href="/create/mini-app">Publish</a></div>';
    }
    return '<div class="ad-banner t-green">' + DevConsole.tile("checkmarkCircle", "green", "sm") +
      "<div><b>" + (a.unlisted ? "Approved, unlisted" : "Live in Discover") + "</b>" +
      "<p>Version " + esc(a.version) + (a.reviewedAt ? ", approved " + esc(fmtDate(a.reviewedAt)) : "") +
      (a.unlisted ? ". People who added it keep it; nobody new can find it." : ". On every Alline client, with no app update needed.") +
      "</p></div></div>";
  }

  /** Opens per day. One series, so bars with the value on hover; no legend. */
  function opensChart(series) {
    var max = Math.max.apply(null, series.map(function (s) { return s.opens; }).concat([0]));
    if (!max) return '<div class="chart-empty"><p>No opens in the last 30 days yet. This fills in as people use the app.</p></div>';
    return '<div class="ad-chart" role="img" aria-label="Opens per day over the last 30 days, peaking at ' + max + '">' +
      series.map(function (s) {
        var h = s.opens ? Math.max(4, Math.round((s.opens / max) * 100)) : 0;
        return '<span title="' + esc(fmtDate(s.day)) + ": " + s.opens + (s.opens === 1 ? " open" : " opens") + '">' +
          "<i style=\"height:" + h + '%"></i></span>';
      }).join("") + "</div>" +
      '<div class="chart-foot"><span>' + esc(fmtDate(series[0].day)) + "</span><span>Peak " + num(max) + " a day</span><span>Today</span></div>";
  }

  function listingPanel(a) {
    return '<div class="panel">' + panelHead("Listing", "", "", "", "textPage", "sky") +
      '<div class="field"><div class="lbl"><label for="ad-cat">Category</label></div>' +
        '<select id="ad-cat">' + CATEGORIES.map(function (c) {
          return "<option" + (c === a.category ? " selected" : "") + ">" + esc(c) + "</option>";
        }).join("") + "</select></div>" +
      '<div class="field"><div class="lbl"><label for="ad-desc">Description</label><span class="count" id="ad-desc-n">' +
        a.description.length + ' / 1200</span></div>' +
        '<textarea id="ad-desc" rows="6" maxlength="1200">' + esc(a.description) + "</textarea></div>" +
      '<div class="ad-save"><p class="help">Applies straight away, to the live version too. ' +
        "The name, icon and screenshots change with an update, which is reviewed.</p>" +
        '<button type="button" class="btn small" id="ad-save" disabled>Save listing</button></div>' +
    "</div>";
  }

  function shotsPanel(a) {
    var shots = a.previews || [];
    return '<div class="panel">' + panelHead("Screenshots", "", "/create/mini-app", "Change in an update", "photo", "amber") +
      (shots.length
        ? '<div class="ad-shots">' + shots.map(function (p, i) {
            return '<span style="background-image:url(' + esc(p) + ')" role="img" aria-label="Screenshot ' + (i + 1) + '"></span>';
          }).join("") + "</div>"
        : '<div class="empty-line">No screenshots yet. Add them with your next update.</div>') +
    "</div>";
  }

  function buildPanel(a) {
    return '<div class="panel">' + panelHead("Build", "", "", "", "cube", "slate") +
      '<dl class="build-kv">' +
        "<div><dt>Version</dt><dd><code>" + esc(a.version) + "</code></dd></div>" +
        "<div><dt>Entry</dt><dd><code>" + esc(a.entry) + "</code></dd></div>" +
        "<div><dt>SDK</dt><dd><code>" + esc(a.sdk || "—") + "</code></dd></div>" +
        "<div><dt>Files</dt><dd><code>" + num(a.fileCount) + "</code></dd></div>" +
      "</dl>" +
      '<div class="build-perms"><span>Permissions</span>' + (a.permissions.length
        ? a.permissions.map(function (p) { return '<code class="perm-chip">' + esc(p) + "</code>"; }).join("")
        : "<em>None</em>") + "</div>" +
      '<dl class="ad-dates"><div><dt>First submitted</dt><dd>' + esc(fmtDate(a.createdAt)) + "</dd></div>" +
        "<div><dt>Last updated</dt><dd>" + esc(fmtDate(a.updatedAt)) + "</dd></div>" +
        (a.reviewedAt ? "<div><dt>Last reviewed</dt><dd>" + esc(fmtDate(a.reviewedAt)) + "</dd></div>" : "") + "</dl>" +
      (a.changelog ? '<div class="ad-notes"><b>Release notes</b><p>' + esc(a.changelog) + "</p></div>" : "") +
      '<details class="build-files"><summary>Files (' + num(a.fileCount) + ")</summary>" +
        '<div class="file-list">' + (a.files || []).map(function (f) {
          return "<div" + (/(^|\/)alline\.json$/.test(f.path) ? ' class="is-manifest"' : "") + ">" + esc(f.path) +
            ' <span class="fl-size">' + (f.bytes >= 1024 ? Math.round(f.bytes / 1024) + " KB" : f.bytes + " B") + "</span></div>";
        }).join("") + "</div></details>" +
    "</div>";
  }

  function visibilityPanel(a) {
    var approved = a.status === "approved" || !!a.live;
    return '<div class="panel">' + panelHead("Visibility", "", "", "", "eye", "teal") +
      '<label class="ad-switch"><span><b>Listed in Discover</b>' +
        "<small>" + (approved
          ? "When off, nobody new can find it. People who already added it keep it."
          : "Applies once a version is approved.") + "</small></span>" +
        '<input type="checkbox" role="switch" id="ad-listed"' + (a.unlisted ? "" : " checked") + "><i aria-hidden=\"true\"></i></label>" +
    "</div>";
  }

  function pricePanel(a) {
    return '<div class="panel">' + panelHead("Monetization", "", "/monetization", "All prices", "dollarsign", "orange") +
      '<div class="ad-price"><span class="ad-cur">$</span>' +
        '<input id="ad-price" inputmode="decimal" autocomplete="off" placeholder="0.00" value="' +
          (a.priceUsdCents ? (a.priceUsdCents / 100).toFixed(2) : "") + '" aria-label="Price in US dollars">' +
        '<button type="button" class="btn ghost small" id="ad-price-save">Save price</button></div>' +
      '<p class="help" id="ad-price-help">Leave empty for free. Purchasing is not open yet — the price applies the moment it is.</p>' +
    "</div>";
  }

  function dangerPanel(a) {
    return '<div class="panel pl-danger">' + panelHead("Danger zone", "", "", "", "warning", "coral") +
      (a.status === "in_review"
        ? '<div class="pl-drow"><div><b>Withdraw this submission</b><span>Takes version ' + esc(a.version) +
          " out of review." + (a.live ? " The live version is unaffected." : "") + '</span></div>' +
          '<button type="button" class="btn ghost small" id="ad-withdraw2">Withdraw</button></div>'
        : "") +
      '<div class="pl-drow"><div><b>Delete this Mini App</b><span>Removes it from Discover and from this account. ' +
        "People who added it lose it. This can't be undone.</span></div>" +
        '<button type="button" class="btn ghost small pl-del" id="ad-delete">Delete</button></div>' +
    "</div>";
  }

  function wireApp(host, a) {
    function reload(updated) { if (updated) a = updated; viewApp(a.id); }

    // Listing: Save lights up only when something changed.
    var desc = host.querySelector("#ad-desc"), cat = host.querySelector("#ad-cat"), save = host.querySelector("#ad-save");
    function dirty() {
      host.querySelector("#ad-desc-n").textContent = desc.value.length + " / 1200";
      save.disabled = !desc.value.trim() || (desc.value.trim() === a.description && cat.value === a.category);
    }
    desc.addEventListener("input", dirty);
    cat.addEventListener("change", dirty);
    save.addEventListener("click", async function () {
      save.disabled = true;
      save.textContent = "Saving…";
      try {
        var r = await api("/dev/v1/apps/" + encodeURIComponent(a.appId), { method: "PATCH", body: { description: desc.value.trim(), category: cat.value } });
        a.description = r.app.description; a.category = r.app.category;
        toast("Listing saved");
      } catch (e) { toast(e.message); }
      save.textContent = "Save listing";
      dirty();
    });

    // Visibility switch saves as it flips.
    var listed = host.querySelector("#ad-listed");
    listed.addEventListener("change", async function () {
      listed.disabled = true;
      try {
        var r = await api("/dev/v1/apps/" + encodeURIComponent(a.appId), { method: "PATCH", body: { listed: listed.checked } });
        toast(listed.checked ? "Listed in Discover" : "Unlisted from Discover");
        reload(r.app);
      } catch (e) { listed.checked = !listed.checked; listed.disabled = false; toast(e.message); }
    });

    // Price.
    var price = host.querySelector("#ad-price");
    host.querySelector("#ad-price-save").addEventListener("click", async function () {
      var v = price.value.trim();
      var cents = v === "" ? 0 : Math.round(Number(v) * 100);
      if (!isFinite(cents) || cents < 0 || cents > 99999) {
        host.querySelector("#ad-price-help").textContent = "Enter a price between $0.00 and $999.99.";
        host.querySelector("#ad-price-help").classList.add("bad");
        return;
      }
      try {
        await api("/dev/v1/apps/" + encodeURIComponent(a.appId) + "/price", { method: "POST", body: { priceUsdCents: cents } });
        toast(cents ? "Price set to " + usd(cents) : "Set to free");
        reload();
      } catch (e) { toast(e.message); }
    });

    // Withdraw (banner and danger zone).
    ["#ad-withdraw", "#ad-withdraw2"].forEach(function (sel) {
      var b = host.querySelector(sel);
      if (!b) return;
      b.addEventListener("click", async function () {
        var r = await DevConsole.dialog({
          icon: "tray", hue: "blue",
          title: "Withdraw version " + a.version + "?",
          body: a.live
            ? "It leaves the review queue. Version <code>" + esc(a.live.version) + "</code> stays live in Discover."
            : "It leaves the review queue and nobody reviews it. You can submit it again any time.",
          confirm: "Withdraw", busy: "Withdrawing…",
          action: function () { return api("/dev/v1/apps/" + encodeURIComponent(a.appId) + "/withdraw", { method: "POST" }); },
        });
        if (r) { toast("Submission withdrawn"); reload(r.app); }
      });
    });

    // Delete.
    host.querySelector("#ad-delete").addEventListener("click", async function () {
      var done = await DevConsole.dialog({
        icon: "trash", hue: "coral", tone: "danger",
        title: "Delete “" + a.name + "”?",
        points: [
          "It leaves Discover on every client.",
          "People who added it lose it from their chat list.",
          "Its listing, installs and ratings are deleted. This can't be undone.",
        ],
        match: a.name,
        confirm: "Delete Mini App", busy: "Deleting…",
        action: function () { return api("/dev/v1/apps/" + encodeURIComponent(a.appId), { method: "DELETE" }); },
      });
      if (done) { toast("Mini App deleted"); go("/projects"); }
    });
  }

  // ── dashboard ─────────────────────────────────────────────────────────
  var STATUS_TEXT = {
    in_review: "Verifying",
    approved: "Approved",
    rejected: "Changes needed",
    draft: "Draft",
  };

  async function renderApps() {
    document.body.classList.remove("landing");
    mount("tpl-apps");
    var apps = [];
    try {
      apps = (await api("/dev/v1/apps")).apps || [];
    } catch (err) {
      $("apps-lede").textContent = "Couldn't load your Mini Apps: " + err.message;
      document.querySelector(".table-wrap").hidden = true;
      return;
    }


    if (!apps.length) {
      $("apps-empty").hidden = false;
      document.querySelector(".table-wrap").hidden = true;
      $("apps-stats").hidden = true;
      return;
    }

    var installs = apps.reduce(function (n, a) { return n + (a.installs || 0); }, 0);
    var live = apps.filter(function (a) { return a.status === "approved"; }).length;
    var rated = apps.filter(function (a) { return a.rating != null; });
    var avg = rated.length
      ? (rated.reduce(function (n, a) { return n + a.rating; }, 0) / rated.length).toFixed(1)
      : "—";
    $("apps-stats").innerHTML =
      tile(apps.length, "Mini Apps", "projects") +
      tile(live, "Published", "checkmarkCircle", "green") +
      tile(installs.toLocaleString(), "Installs", "chartUptrend", "teal") +
      tile(avg, "Avg. rating", "starFill", "amber", rated.length ? rated.length + (rated.length === 1 ? " rated app" : " rated apps") : "No ratings yet");

    var rows = $("apps-rows");
    apps
      .slice()
      .sort(function (a, b) { return (b.updatedAt || "").localeCompare(a.updatedAt || ""); })
      .forEach(function (a) { rows.appendChild(appRow(a)); });
  }

  function appRow(a) {
    var tr = document.createElement("tr");

    var tdName = document.createElement("td");
    var cell = document.createElement("div");
    cell.className = "app-cell";
    var ic = document.createElement("div");
    ic.className = "app-icon";
    if (a.icon) {
      // The developer gave us one — show theirs, not a letter standing in for it.
      ic.style.backgroundImage = "url(" + a.icon + ")";
      ic.classList.add("has-art");
    } else {
      ic.textContent = (a.name || "?").trim().charAt(0).toUpperCase();
      ic.classList.add("t-" + hueOf(a.appId || a.name));
    }
    var names = document.createElement("div");
    var nm = document.createElement("a");
    nm.className = "app-name";
    nm.href = "/projects/" + a.id;
    nm.textContent = a.name;
    tr.className = "is-link";
    tr.addEventListener("click", function (e) {
      if (!e.target.closest("a, button")) go("/projects/" + a.id);
    });
    var id = document.createElement("div");
    id.className = "app-id";
    id.textContent = a.appId;
    names.appendChild(nm);
    names.appendChild(id);
    cell.appendChild(ic);
    cell.appendChild(names);
    tdName.appendChild(cell);
    tr.appendChild(tdName);

    tr.appendChild(td(a.version));

    var tdStatus = document.createElement("td");
    var st = document.createElement("span");
    st.className = "status " + a.status;
    if (a.status === "approved") {
      // A pass needs no explanation. The reviewer's note is written for the
      // developer to act on, and there is nothing to act on here — so approved
      // rows get a checkmark and nothing else.
      var tick = document.createElement("span");
      tick.className = "tick";
      tick.innerHTML = CHECK_SVG;
      st.appendChild(tick);
    } else {
      var dot = document.createElement("span");
      dot.className = "dot";
      st.appendChild(dot);
    }
    st.appendChild(document.createTextNode(STATUS_TEXT[a.status] || a.status));
    tdStatus.appendChild(st);
    // Only a rejection carries a note worth surfacing: it says what to change.
    if (a.statusNote && a.status !== "approved") {
      var note = document.createElement("div");
      note.className = "app-id";
      note.textContent = a.statusNote;
      tdStatus.appendChild(note);
    }
    tr.appendChild(tdStatus);

    tr.appendChild(td(ago(a.updatedAt)));
    tr.appendChild(td(a.availability === "public" ? "Public" : "Private"));

    var tdRating = document.createElement("td");
    tdRating.appendChild(starsFor(a.rating));
    var rc = document.createElement("span");
    rc.className = "rating-count";
    rc.textContent = "(" + (a.ratingCount || 0) + ")";
    tdRating.appendChild(rc);
    tr.appendChild(tdRating);

    var tdInstalls = td(String(a.installs || 0));
    tdInstalls.className = "num";
    tr.appendChild(tdInstalls);

    return tr;
  }

  function td(text) {
    var el = document.createElement("td");
    el.textContent = text == null ? "" : String(text);
    return el;
  }

  var CHECK_SVG = sf("checkmarkCircleFill");

  var STAR = sf("starFill");

  function starsFor(rating) {
    var wrap = document.createElement("span");
    wrap.className = "stars";
    var filled = rating == null ? 0 : Math.round(rating);
    for (var i = 1; i <= 5; i++) {
      var s = document.createElement("span");
      if (i <= filled) s.className = "on";
      s.innerHTML = STAR;
      wrap.appendChild(s);
    }
    wrap.setAttribute("aria-label", rating == null ? "Not rated yet" : rating + " out of 5");
    return wrap;
  }

  function ago(iso) {
    if (!iso) return "—";
    var secs = Math.max(1, (Date.now() - new Date(iso).getTime()) / 1000);
    var units = [
      [31536000, "year"], [2592000, "month"], [604800, "week"],
      [86400, "day"], [3600, "hour"], [60, "minute"],
    ];
    for (var i = 0; i < units.length; i++) {
      var n = Math.floor(secs / units[i][0]);
      if (n >= 1) return n + " " + units[i][1] + (n > 1 ? "s" : "") + " ago";
    }
    return "just now";
  }

  // ── Theme ─────────────────────────────────────────────────────────────
  // Two states. Light is the default whatever the operating system prefers;
  // dark is a choice, remembered. The <head> script applies the stored value
  // before first paint; this only handles changing it.
  function currentTheme() {
    try { return localStorage.getItem("dev::theme") === "dark" ? "dark" : "light"; } catch (e) { return "light"; }
  }
  function applyTheme(mode) {
    var dark = mode === "dark";
    document.documentElement.dataset.theme = dark ? "dark" : "light";
    document.documentElement.classList.toggle("is-dark", dark);
    try {
      if (dark) localStorage.setItem("dev::theme", "dark");
      else localStorage.removeItem("dev::theme");
    } catch (e) {}
    var meta = document.querySelector('meta[name="theme-color"]');
    if (meta) meta.setAttribute("content", dark ? "#0d0f12" : "#f6f7f9");
    var btns = document.querySelectorAll("[data-theme-toggle]");
    for (var i = 0; i < btns.length; i++) {
      btns[i].setAttribute("aria-label", dark ? "Switch to light mode" : "Switch to dark mode");
      btns[i].setAttribute("aria-pressed", dark ? "true" : "false");
    }
  }
  // Delegated: the console's switch is created after this runs.
  document.addEventListener("click", function (e) {
    if (!e.target.closest || !e.target.closest("[data-theme-toggle]")) return;
    applyTheme(currentTheme() === "dark" ? "light" : "dark");
  });
  hydrate(document.querySelector(".topbar"));
  applyTheme(currentTheme());

  boot();
})();
