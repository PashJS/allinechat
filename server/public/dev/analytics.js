/**
 * Alline Dev — Analytics (Developer+).
 *
 * Draws only what is measured. Opens come from bundle fetches, installs from
 * the install endpoint, ratings from the store. There is no developer
 * monetization in Alline yet, so revenue is rendered as a stated absence
 * rather than a zero — a "$0.00" would read as "you earned nothing" when the
 * truth is "this does not exist to earn from".
 *
 * Charts are hand-built SVG: the console ships no chart library, and one line
 * series plus one bar breakdown does not justify adding one.
 */
window.DevAnalytics = (function () {
  "use strict";

  // Series colours: Alline blue and an orange. Not chosen by eye — checked in
  // both modes for OKLab separation under normal vision and simulated protan,
  // deutan and tritan vision (ΔE ≥ 28 in every case) and for contrast on the
  // mode's own surface (≥ 4.2:1 light, ≥ 6.2:1 dark). Blue with teal, the
  // obvious alternative, collapses to ΔE 4 for tritan vision.
  //   light  #0071e3 / #c25e00   dark  #3d9bff / #e8891c
  // The dark column is stepped for the dark surface, not an automatic flip.
  var SERIES = {
    installs: { label: "Installs", light: "#0071e3", dark: "#3d9bff" },
    opens: { label: "Opens", light: "#c25e00", dark: "#e8891c" }
  };

  function isDark() {
    return document.documentElement.getAttribute("data-theme") === "dark" ||
      (!document.documentElement.getAttribute("data-theme") &&
        window.matchMedia && window.matchMedia("(prefers-color-scheme: dark)").matches);
  }
  function hue(k) { return isDark() ? SERIES[k].dark : SERIES[k].light; }

  function esc(t) {
    return String(t == null ? "" : t).replace(/[&<>"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
  }
  function num(n) { return (n || 0).toLocaleString(); }

  /**
   * Percentage change, and whether it can honestly be stated at all.
   *
   * Growth from zero is not "+100%" or "+∞" — it is a first period with
   * nothing to compare against, and printing a number there invents a trend.
   */
  function delta(now, before) {
    if (!before) return { text: now ? "first period" : "no data", dir: "flat" };
    var pct = ((now - before) / before) * 100;
    var rounded = Math.abs(pct) < 10 ? Math.round(pct * 10) / 10 : Math.round(pct);
    return {
      text: (pct >= 0 ? "+" : "") + rounded + "%",
      dir: pct > 0 ? "up" : pct < 0 ? "down" : "flat"
    };
  }

  // ── Stat tile ────────────────────────────────────────────────────────────
  // A single headline number is a stat tile, not a chart: one value has no
  // shape to plot, and a one-bar bar chart is the classic way to waste a whole
  // panel saying what a line of type says better.
  function tile(label, value, cmp, cmpLabel) {
    var d = cmp === null || cmp === undefined ? null : delta(value, cmp);
    var arrow = !d ? "" : d.dir === "up" ? "▲" : d.dir === "down" ? "▼" : "•";
    // Installs and opens wear their chart series' hues, so tile and line match.
    var mark = /^Installs/.test(label) ? ["stack3d", "blue"] : /^Opens/.test(label) ? ["app", "orange"] : null;
    return '<div class="an-tile">' +
      '<div class="an-tile-label">' +
        (mark && window.DevConsole ? DevConsole.tile(mark[0], mark[1], "sm") : "") + esc(label) + "</div>" +
      '<div class="an-tile-value">' + num(value) + "</div>" +
      (d
        ? '<div class="an-tile-delta an-' + d.dir + '">' +
            '<span aria-hidden="true">' + arrow + "</span> " + esc(d.text) +
            ' <span class="an-tile-cmp">' + esc(cmpLabel) + "</span></div>"
        : "") +
      "</div>";
  }

  // ── Time series ──────────────────────────────────────────────────────────
  /**
   * Two lines on ONE axis. Installs and opens are both counts of the same kind
   * of thing, so they share a scale honestly; a second y-axis to make a small
   * series look big is the single most misleading thing a chart can do.
   */
  function lineChart(series) {
    var W = 720, H = 220, padL = 44, padR = 12, padT = 14, padB = 26;
    var iw = W - padL - padR, ih = H - padT - padB;
    var max = 0;
    series.forEach(function (p) { max = Math.max(max, p.opens, p.installs); });
    // A flat-zero chart still needs a scale, or every point lands on the axis
    // and the panel reads as broken rather than as empty.
    var top = max <= 0 ? 4 : Math.ceil(max * 1.15);

    var x = function (i) {
      return padL + (series.length < 2 ? iw / 2 : (i / (series.length - 1)) * iw);
    };
    var y = function (v) { return padT + ih - (v / top) * ih; };

    function path(key) {
      return series.map(function (p, i) {
        return (i ? "L" : "M") + x(i).toFixed(1) + " " + y(p[key]).toFixed(1);
      }).join(" ");
    }

    // Four gridlines. Recessive: the data is the ink, the grid is scaffolding.
    var ticks = [0, 0.25, 0.5, 0.75, 1].map(function (f) {
      var v = Math.round(top * f);
      return '<line class="an-grid" x1="' + padL + '" x2="' + (W - padR) +
        '" y1="' + y(v).toFixed(1) + '" y2="' + y(v).toFixed(1) + '"/>' +
        '<text class="an-axis" x="' + (padL - 8) + '" y="' + (y(v) + 4).toFixed(1) +
        '" text-anchor="end">' + num(v) + "</text>";
    }).join("");

    // First and last day only. A label under every point is unreadable and
    // tells you nothing the endpoints do not.
    var first = series[0], last = series[series.length - 1];
    var dayLabels =
      '<text class="an-axis" x="' + padL + '" y="' + (H - 6) + '">' + esc(first.day.slice(5)) + "</text>" +
      '<text class="an-axis" x="' + (W - padR) + '" y="' + (H - 6) + '" text-anchor="end">' +
        esc(last.day.slice(5)) + "</text>";

    return '<svg class="an-svg" viewBox="0 0 ' + W + " " + H + '" role="img" ' +
      'aria-label="Daily installs and opens">' + ticks + dayLabels +
      '<path class="an-line" d="' + path("opens") + '" stroke="' + hue("opens") + '"/>' +
      '<path class="an-line" d="' + path("installs") + '" stroke="' + hue("installs") + '"/>' +
      // The hover layer: one full-height hit band per day, far wider than the
      // line itself, so the tooltip is reachable without pixel-hunting.
      series.map(function (p, i) {
        var bw = iw / Math.max(1, series.length);
        return '<rect class="an-hit" x="' + (x(i) - bw / 2).toFixed(1) + '" y="' + padT +
          '" width="' + bw.toFixed(1) + '" height="' + ih +
          '" data-day="' + esc(p.day) + '" data-opens="' + p.opens +
          '" data-installs="' + p.installs + '"><title>' + esc(p.day) + " — " +
          num(p.installs) + " installs, " + num(p.opens) + " opens</title></rect>";
      }).join("") +
      "</svg>";
  }

  function legend() {
    return '<div class="an-legend">' +
      Object.keys(SERIES).map(function (k) {
        return '<span class="an-key"><i style="background:' + hue(k) + '"></i>' +
          esc(SERIES[k].label) + "</span>";
      }).join("") + "</div>";
  }

  // ── Per-app breakdown ────────────────────────────────────────────────────
  // Horizontal bars: the category labels are app names, which are long, and a
  // horizontal bar gives a name room to be read instead of rotated.
  function appBars(apps) {
    if (!apps.length) return "";
    var max = apps.reduce(function (m, a) { return Math.max(m, a.opens); }, 0) || 1;
    return '<div class="an-bars">' + apps.slice(0, 8).map(function (a) {
      var pct = Math.max(a.opens ? 2 : 0, (a.opens / max) * 100);
      return '<div class="an-bar-row">' +
        '<div class="an-bar-name" title="' + esc(a.name) + '">' + esc(a.name) + "</div>" +
        '<div class="an-bar-track"><div class="an-bar-fill" style="width:' + pct.toFixed(1) +
          "%;background:" + hue("opens") + '"></div></div>' +
        '<div class="an-bar-val">' + num(a.opens) + "</div>" +
        "</div>";
    }).join("") + "</div>";
  }

  // ── Table view ───────────────────────────────────────────────────────────
  // Identity is never carried by colour alone, and a reader who cannot use the
  // chart still gets the numbers.
  function table(apps) {
    return '<details class="an-table"><summary>View as table</summary>' +
      '<table><thead><tr><th>App</th><th>Opens</th><th>Installs</th>' +
      "<th>Lifetime installs</th><th>Rating</th></tr></thead><tbody>" +
      apps.map(function (a) {
        return "<tr><td>" + esc(a.name) + "</td><td>" + num(a.opens) + "</td><td>" +
          num(a.installs) + "</td><td>" + num(a.lifetimeInstalls) + "</td><td>" +
          (a.ratingCount ? esc(a.rating) + " (" + num(a.ratingCount) + ")" : "—") +
          "</td></tr>";
      }).join("") + "</tbody></table></details>";
  }

  function monetizationPanel() {
    return '<div class="panel an-money">' +
      "<h3>Revenue</h3>" +
      '<p class="panel-sub">Alline has no developer monetization yet — no paid Mini Apps, ' +
      "no revenue share and no payouts — so there is nothing to report here. This stays " +
      "empty rather than showing a zero, which would say you earned nothing when the " +
      "truth is there is not yet anything to earn.</p></div>";
  }

  function upgradePanel() {
    return '<div class="soon">' + DevConsole.tile("analytics", null, "lg") +
      "<h3>Analytics is a Developer+ feature</h3>" +
      "<p>Installs, opens and per-app breakdowns, with month-on-month and year-on-year " +
      "comparisons. Your apps are already being measured — subscribe to see it.</p>" +
      '<a class="btn" href="/billing">See Developer+</a></div>';
  }

  async function view(host, api, head) {
    host.innerHTML = head("Analytics") + '<div class="an-loading">Loading…</div>';
    var data;
    try {
      data = await api("/dev/v1/analytics?days=30");
    } catch (e) {
      // 402 is the subscription gate, not a failure — see the route.
      if (e && (e.status === 402 || /developer_plus/.test(e.message || ""))) {
        host.innerHTML = head("Analytics") + upgradePanel();
        return;
      }
      host.innerHTML = head("Analytics") +
        '<div class="soon"><h3>Analytics could not load</h3><p>' + esc(e.message || e) + "</p></div>";
      return;
    }

    var p = data.periods;
    var sinceNote = data.since
      ? "Measured since " + esc(data.since) + "."
      : "Nothing measured yet — the counters start with the next install or open.";

    host.innerHTML =
      head("Analytics", sinceNote) +
      '<div class="an-tiles">' +
        tile("Installs this month", p.thisMonth.installs, p.lastMonth.installs, "vs last month") +
        tile("Opens this month", p.thisMonth.opens, p.lastMonth.opens, "vs last month") +
        tile("Installs this year", p.thisYear.installs, p.lastYear.installs, "vs last year") +
        tile("Opens this year", p.thisYear.opens, p.lastYear.opens, "vs last year") +
      "</div>" +
      '<div class="panel an-chart"><h3>Last 30 days</h3>' + legend() +
        lineChart(data.series) + "</div>" +
      (data.apps.length
        ? '<div class="panel"><h3>By app</h3><p class="panel-sub">Opens, all time.</p>' +
            appBars(data.apps) + table(data.apps) + "</div>"
        : '<div class="panel"><h3>By app</h3><p class="panel-sub">' +
            "You have not published a Mini App yet.</p></div>") +
      monetizationPanel();
  }

  return { view: view };
})();
