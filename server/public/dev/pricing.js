/**
 * Alline Developer — plans and pricing.
 *
 * Four plans: Free, Developer+, Developer Pro (5x Developer+) and Developer Max
 * (20x). Every limit here mirrors server/src/platform.ts (PLANS, MESSAGING,
 * MAX_PROJECTS) and every price mirrors billing.ts (DEV_PLANS), so the page
 * can't promise what the rate limiter refuses. Change those first, then this.
 *
 * Only real benefits are listed. Mini App monetisation is not live yet, so it
 * is named as "on the way", never as included.
 *
 * Built from the landing page's .lp-* system (landing.css), so the front door
 * and the price list read as one site.
 */
window.DevPricing = (function () {
  "use strict";

  var GB = 1024 * 1024 * 1024;
  var MB = 1024 * 1024;

  // Mirrors platform.ts PLANS / MESSAGING / MAX_PROJECTS.
  var P = {
    free:   { price: 0,      requests: 100000,    rate: 60,    storage: 1 * GB,    file: 8 * MB,    db: 256 * MB, docs: 50000,     users: 10000,    messages: 100000,   media: 10 * GB,          projects: 20 },
    plus:   { price: 19.99,  requests: 5000000,   rate: 600,   storage: 100 * GB,  file: 64 * MB,   db: 20 * GB,  docs: 5000000,   users: 1000000,  messages: 1000000,  media: 1024 * GB,        projects: 20 },
    pro:    { price: 59.99,  requests: 25000000,  rate: 3000,  storage: 500 * GB,  file: 320 * MB,  db: 100 * GB, docs: 25000000,  users: 5000000,  messages: 5000000,  media: 5 * 1024 * GB,    projects: 100 },
    max:    { price: 129.99, requests: 100000000, rate: 12000, storage: 2048 * GB, file: 1280 * MB, db: 400 * GB, docs: 100000000, users: 20000000, messages: 20000000, media: 20 * 1024 * GB,   projects: 400 }
  };
  var RATE_TEXT = 0.0005;
  var RATE_GB = 0.01;

  function esc(t) {
    return String(t == null ? "" : t).replace(/[&<>"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
  }
  function n(v) { return v.toLocaleString("en-US"); }
  function short(v) {
    if (v >= 1000000) return (v / 1000000) + "M";
    if (v >= 1000) return (v / 1000) + "K";
    return String(v);
  }
  function bytes(b) {
    if (b >= 1024 * GB) return (b / (1024 * GB)) + " TB";
    if (b >= GB) return (b / GB) + " GB";
    return (b / MB) + " MB";
  }
  function usd(v) { return v ? "$" + v.toFixed(2) : "$0"; }
  function sf(name) { return window.SF ? window.SF.icon(name) : ""; }

  // What each paid plan includes, in plain words. Real features only.
  var PLANS = [
    {
      id: "free", name: "Free", line: "Everything works. Nothing expires.",
      cta: "Start building", href: "/projects", ghost: true,
      items: [
        short(P.free.requests) + " API requests a month",
        bytes(P.free.storage) + " storage, " + bytes(P.free.db) + " database",
        "Publish Mini Apps to Discover",
        "The full SDK, docs and VS Code extension"
      ]
    },
    {
      id: "plus", name: "Developer+", line: "For the moment free stops being enough.",
      cta: "Choose Developer+", href: "/billing",
      items: [
        "50x the free API allowance",
        bytes(P.plus.storage) + " storage, " + bytes(P.plus.db) + " database",
        "Live preview in your editor",
        "Debug builds in your chat list",
        "Analytics for every app",
        "Private Mini Apps",
        "Sponsorship applications"
      ]
    },
    {
      id: "pro", name: "Developer Pro", line: "Five times Developer+, for apps people rely on.",
      cta: "Choose Developer Pro", href: "/billing", featured: true,
      items: [
        "Everything in Developer+, five times over",
        short(P.pro.requests) + " requests a month, " + n(P.pro.rate) + " a minute",
        bytes(P.pro.storage) + " storage, " + bytes(P.pro.db) + " database",
        n(P.pro.projects) + " projects",
        "Priority Mini App review",
        "Alline Plus 512 GB included"
      ]
    },
    {
      id: "max", name: "Developer Max", line: "Twenty times Developer+. Room for anything.",
      cta: "Choose Developer Max", href: "/billing",
      items: [
        "Everything in Developer+, twenty times over",
        short(P.max.requests) + " requests a month, " + n(P.max.rate) + " a minute",
        bytes(P.max.storage) + " storage, " + bytes(P.max.db) + " database",
        n(P.max.projects) + " projects",
        "Priority Mini App review",
        "Alline Plus 1 TB included"
      ]
    }
  ];

  function planCard(p) {
    var price = P[p.id].price;
    return '<article class="lp-plan pr4-plan' + (p.featured ? " is-featured" : "") + '">' +
      "<h3>" + esc(p.name) + "</h3>" +
      '<p class="lp-price">' + usd(price) + (price ? "<span> / month</span>" : "") + "</p>" +
      '<p class="pr4-line">' + esc(p.line) + "</p>" +
      '<ul class="pr4-items">' + p.items.map(function (t) {
        return "<li>" + sf("checkmark") + "<span>" + esc(t) + "</span></li>";
      }).join("") + "</ul>" +
      '<a class="btn big' + (p.ghost ? " ghost" : "") + '" href="' + p.href + '">' + esc(p.cta) + "</a>" +
      "</article>";
  }

  function row(label, f) {
    return "<tr><th scope=\"row\">" + esc(label) + "</th>" +
      ["free", "plus", "pro", "max"].map(function (k) {
        return "<td" + (k === "pro" ? ' class="pr-pro"' : "") + ">" + esc(f(P[k], k)) + "</td>";
      }).join("") + "</tr>";
  }
  function yes(k, want) { return want.indexOf(k) >= 0 ? "Included" : "—"; }

  function view(hostEl) {
    hostEl.innerHTML =
      '<div class="lp pr4">' +

      // ── Hero ──
      '<section class="lp-hero pr4-hero"><div class="lp-wrap">' +
        '<p class="lp-eyebrow">Alline Developer plans</p>' +
        '<h1 class="lp-display">Room to build<br>anything.</h1>' +
        '<p class="lp-lede">Start free. When your app takes off, Developer+, Pro and Max give it the ' +
          'headroom, the tools and the head start it needs.</p>' +
        '<div class="lp-cta"><a class="btn big" href="#plans">See the plans</a>' +
          '<a class="lp-link" href="#compare">Compare every limit ' + sf("arrowRight") + "</a></div>" +
      "</div></section>" +

      // ── Plans ──
      '<section class="pr4-plans-sec" id="plans"><div class="lp-wrap">' +
        '<div class="pr4-plans">' + PLANS.map(planCard).join("") + "</div>" +
        '<p class="pr4-fine">Prices in US dollars, billed monthly through Paddle. Taxes are calculated at checkout. Cancel any time.<sup><a href="#fn-1">1</a></sup></p>' +
      "</div></section>" +

      // ── Scale ──
      '<section class="lp-sec lp-night"><div class="lp-wrap">' +
        '<p class="lp-eyebrow">Scale</p>' +
        '<h2 class="lp-h2">Five times.<br>Twenty times.</h2>' +
        '<p class="lp-intro">Developer Pro multiplies every Developer+ limit by five. Developer Max multiplies it by twenty. ' +
          'Same APIs, same keys, same code. Just more of everything.<sup><a href="#fn-2">2</a></sup></p>' +
        '<div class="pr4-scale">' +
          '<div><span>Developer+</span><b>' + short(P.plus.requests) + '</b><i>requests a month</i></div>' +
          '<div><span>Developer Pro</span><b>' + short(P.pro.requests) + '</b><i>requests a month</i></div>' +
          '<div><span>Developer Max</span><b>' + short(P.max.requests) + '</b><i>requests a month</i></div>' +
        "</div>" +
        '<div class="pr4-scale small">' +
          '<div><b>' + bytes(P.max.storage) + '</b><i>project storage on Max</i></div>' +
          '<div><b>' + short(P.max.users) + '</b><i>end users per project on Max</i></div>' +
          '<div><b>' + n(P.max.projects) + '</b><i>projects on Max</i></div>' +
        "</div>" +
      "</div></section>" +

      // ── Offers ──
      '<section class="lp-sec lp-mist"><div class="lp-wrap">' +
        '<p class="lp-eyebrow">Pro and Max</p>' +
        '<h2 class="lp-h2">More than bigger numbers.</h2>' +
        '<div class="lp-row">' +
          '<div class="lp-row-copy"><h3>Alline Plus, included.</h3>' +
            '<p>Developer Pro comes with Alline Plus 512 GB, and Developer Max with Alline Plus 1 TB, on the account you build with. ' +
            'Storage, 1080p calls, incognito texting, voice transcripts, more accounts and gifts for friends, for as long as you subscribe.<sup><a href="#fn-4">4</a></sup></p>' +
            '<a class="lp-link" href="https://allinechat.com/plus" target="_blank" rel="noopener">What’s in Alline Plus ' + sf("arrowUpRight") + "</a></div>" +
          '<div class="lp-visual"><div class="pr4-plus"><span class="lp-door-ic">' + sf("sparkles") + '</span>' +
            '<b>Alline Plus</b><i>512 GB with Pro · 1 TB with Max</i></div></div>' +
        "</div>" +
        '<div class="lp-row flip">' +
          '<div class="lp-row-copy"><h3>First in line for review.</h3>' +
            '<p>Every Mini App is read by a person before it reaches Discover. On Pro and Max, your submissions go to the ' +
            'front of that queue, so a fix reaches your users sooner.<sup><a href="#fn-5">5</a></sup></p>' +
            '<a class="lp-link" href="/create/mini-app">Publish a Mini App ' + sf("arrowRight") + "</a></div>" +
          '<div class="lp-visual"><div class="lp-list">' +
            '<div class="lp-list-row"><span class="lp-app">' + sf("stack3d") + '</span><div><b>Your app</b><i>In review</i></div><span class="lp-tag pr4-tag">Priority</span></div>' +
            '<div class="lp-list-row dim"><span class="lp-ph"></span><div><b class="ph" style="width:46%"></b><i class="ph" style="width:64%"></i></div></div>' +
            '<div class="lp-list-row dim"><span class="lp-ph"></span><div><b class="ph" style="width:38%"></b><i class="ph" style="width:56%"></i></div></div>' +
          "</div></div>" +
        "</div>" +
      "</div></section>" +

      // ── Every limit ──
      '<section class="lp-sec" id="compare"><div class="lp-wrap">' +
        '<h2 class="lp-h2 center">Every limit, in full.<sup><a href="#fn-3">3</a></sup></h2>' +
        '<div class="pr-scroll pr4-table"><table class="pr-table">' +
        '<thead><tr><th scope="col">Limit</th><th scope="col">Free</th><th scope="col">Developer+</th>' +
          '<th scope="col" class="pr-pro">Pro</th><th scope="col">Max</th></tr></thead><tbody>' +
        row("Price / month", function (x) { return usd(x.price); }) +
        row("API requests / month", function (x) { return n(x.requests); }) +
        row("Requests / minute", function (x) { return n(x.rate); }) +
        row("File storage", function (x) { return bytes(x.storage); }) +
        row("Max file size", function (x) { return bytes(x.file); }) +
        row("Database", function (x) { return bytes(x.db); }) +
        row("Documents", function (x) { return n(x.docs); }) +
        row("End users per project", function (x) { return n(x.users); }) +
        row("Hosted messages / month", function (x) { return n(x.messages); }) +
        row("Hosted media", function (x) { return bytes(x.media); }) +
        row("Projects", function (x) { return n(x.projects); }) +
        row("Live preview and debug builds", function (x, k) { return yes(k, ["plus", "pro", "max"]); }) +
        row("Analytics", function (x, k) { return yes(k, ["plus", "pro", "max"]); }) +
        row("Private Mini Apps", function (x, k) { return yes(k, ["plus", "pro", "max"]); }) +
        row("Priority Mini App review", function (x, k) { return yes(k, ["pro", "max"]); }) +
        row("Alline Plus", function (x, k) { return k === "pro" ? "512 GB" : k === "max" ? "1 TB" : "—"; }) +
        "</tbody></table></div>" +
      "</div></section>" +

      // ── Small print, said out loud ──
      '<section class="lp-sec lp-mist"><div class="lp-wrap">' +
        '<div class="pr4-notes">' +
          '<div><h4>Authentication is never metered</h4><p>Sign-in, sign-up and token refresh are free on every plan and never rate limited.</p></div>' +
          '<div><h4>Self-hosting is unmetered</h4><p>Point messaging and storage at your own infrastructure and there is no message or media allowance at all.</p></div>' +
          '<div><h4>Beyond the allowance</h4><p>' + "$" + RATE_TEXT + " per message and $" + RATE_GB.toFixed(2) + " per GB of media, only past what your plan includes.</p></div>" +
        "</div>" +
      "</div></section>" +

      // ── Questions ──
      '<section class="lp-sec"><div class="lp-wrap lp-narrow">' +
        '<h2 class="lp-h2 center">Questions.</h2>' +
        '<div class="lp-faq">' +
          "<details><summary>How do I change plans?" + sf("plus") + "</summary><p>Cancel your current plan from Billing, then choose the new one. " +
            "Your projects, keys and published apps stay exactly where they are.</p></details>" +
          "<details><summary>What happens to Alline Plus if I cancel Pro or Max?" + sf("plus") + "</summary><p>The included Plus lasts until the end of the period you paid for. " +
            "If you also buy Alline Plus yourself, you keep whichever plan is larger.</p></details>" +
          "<details><summary>Can I charge for my Mini App?" + sf("plus") + "</summary><p>Not yet. Monetisation is on the way, and no plan includes it today.<sup><a href='#fn-6'>6</a></sup></p></details>" +
          "<details><summary>What does priority review mean?" + sf("plus") + "</summary><p>Submissions from Pro and Max go ahead of the rest of the review queue. " +
            "They're still reviewed by a person, to the same standard.</p></details>" +
          "<details><summary>What happens if I go over a limit?" + sf("plus") + "</summary><p>Requests past your monthly allowance are refused until the month resets, " +
            "and you get a notice at 80% and at 100%. Authentication keeps working either way.</p></details>" +
        "</div>" +
      "</div></section>" +

      // ── Close ──
      '<section class="lp-close"><div class="lp-wrap">' +
        '<h2 class="lp-display sm">Build it this week.</h2>' +
        '<div class="lp-cta"><a class="btn big" href="/billing">Choose a plan</a>' +
          '<a class="lp-link" href="/projects">Start free ' + sf("arrowRight") + "</a></div>" +
      "</div></section>" +

      // ── Footnotes: what every claim above means, exactly ──
      '<section class="lp-notes" aria-label="Footnotes"><div class="lp-wrap"><ol>' +
        '<li id="fn-1">Prices are in US dollars, per month, billed monthly through Paddle until you cancel. Taxes are calculated at checkout and may vary by region. To change plans, cancel the current one from Billing, then choose the new one.</li>' +
        '<li id="fn-2">API requests are counted per project, per calendar month; the per-minute rate applies per project. Requests past the monthly allowance are refused until the month resets, with notices at 80% and 100%. Sign-in, sign-up and token refresh are never metered.</li>' +
        '<li id="fn-3">Storage, database, documents and end users are per project. Hosted messages and media apply to messaging and storage run by Alline; self-hosted services have no allowance. Past the allowance, hosted messaging costs $0.0005 per message and $0.01 per GB of media.</li>' +
        '<li id="fn-4">Developer Pro includes Alline Plus 512 GB and Developer Max includes Alline Plus 1 TB, on the Alline account that holds the plan, while it is paid. It ends with the developer plan at the end of the paid period. If that account also has its own Alline Plus, the larger plan applies. Plus features and their availability by platform are described at allinechat.com/plus.</li>' +
        '<li id="fn-5">Priority review applies to submissions made while Developer Pro or Max is active. They go ahead of the rest of the review queue and are reviewed by a person to the same standard; there is no guaranteed turnaround.</li>' +
        '<li id="fn-6">Live preview and debug builds use the Alline VS Code extension. Charging for Mini Apps is not available yet and is not part of any plan today.</li>' +
      '</ol></div></section>' +

      "</div>";
  }

  return { view: view };
})();
