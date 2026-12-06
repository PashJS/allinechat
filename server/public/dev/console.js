/**
 * Alline Developer — console.
 *
 * The sidebar is the navigation model: one entry per destination, grouped by
 * product, the current one marked, and the path in the address bar so a reload
 * or a bookmark lands where you left off. The top bar repeats where you are as a
 * breadcrumb. Under 960px the sidebar is a drawer, opened from the top bar.
 *
 * Icons are SF Symbols from sficons.js (window.SF), cut from the same font as
 * the apps' own icons.
 *
 * Sections that are genuinely not built yet say so plainly instead of showing
 * invented numbers. A dashboard that lies is worse than one that is honest about
 * being early.
 */
(function () {
  "use strict";

  function sf(name) { return window.SF ? window.SF.icon(name) : ""; }

  // Keyed by destination id. Other views (platform.js, pricing.js, the overview)
  // borrow these, so a section and every mention of it share one glyph.
  var GLYPH = {
    dashboard: "overview",
    apiprojects: "serverRack",
    apiref: "curlybraces",
    projects: "stack3d",
    publish: "squareAndArrowUp",
    simulator: "iphone",
    bots: "bubbles",
    newbot: "plusCircle",
    monetization: "dollarsign",
    apis: "puzzlepiece",
    docs: "book",
    analytics: "chartUptrend",
    messages: "bubbleLeft",
    inbox: "tray",
    billing: "creditcard",
    soon: "clock",
  };
  var IC = {};
  Object.keys(GLYPH).forEach(function (k) { IC[k] = sf(GLYPH[k]); });

  // Each destination's colour, used wherever it appears as a tile (shortcuts,
  // panel heads, doc cards). The sidebar itself stays monochrome with a blue
  // current page; colour lives in the content.
  var TINT = {
    dashboard: "blue", apiprojects: "teal", apiref: "sky", projects: "blue",
    publish: "green", simulator: "sky", bots: "teal", newbot: "green", monetization: "amber", apis: "orange",
    docs: "coral", analytics: "green", messages: "sky", inbox: "sky", billing: "slate", soon: "slate",
  };

  /**
   * A tinted icon tile. `key` is a destination id (its glyph and hue) or an SF
   * name with an explicit hue: tile("publish") / tile("bell", "coral", "sm").
   */
  function tile(key, hue, size) {
    var glyph = GLYPH[key] ? IC[key] : sf(key);
    var t = hue || TINT[key] || "blue";
    return '<span class="tile-ic t-' + t + (size ? " " + size : "") + '" aria-hidden="true">' + glyph + "</span>";
  }

  // Order is the order they appear. Two separate products, so two separate
  // groups: Mini Apps run inside Alline Chat; Alline APIs run inside the
  // developer's own app.
  var NAV = [
    { id: "dashboard", path: "/dashboard", label: "Overview" },
    { sep: "Alline APIs" },
    { id: "apiprojects", path: "/platform/projects", label: "Projects" },
    { id: "apiref", path: "/platform/reference", label: "API reference" },
    { sep: "Mini Apps" },
    { id: "projects", path: "/projects", label: "My Mini Apps" },
    { id: "publish", path: "/create/mini-app", label: "Publish" },
    { id: "simulator", path: "/simulator", label: "Simulator" },
    { id: "monetization", path: "/monetization", label: "Monetization" },
    { sep: "Bots" },
    { id: "bots", path: "/bots", label: "My bots" },
    { id: "newbot", path: "/create/bot", label: "New bot" },
    { sep: "Reference" },
    { id: "apis", path: "/docs/mini-apps/sdk", label: "Mini App SDK" },
    { id: "docs", path: "/docs", label: "Documentation" },
    { sep: "Account" },
    { id: "analytics", path: "/analytics", label: "Analytics" },
    { id: "inbox", path: "/inbox", label: "Inbox" },
    { id: "billing", path: "/billing", label: "Billing" },
  ];

  /** The group a destination sits under, for the breadcrumb. */
  function groupOf(id) {
    var group = "";
    for (var i = 0; i < NAV.length; i++) {
      if (NAV[i].sep) group = NAV[i].sep;
      else if (NAV[i].id === id) return { group: group, item: NAV[i] };
    }
    return null;
  }

  function esc(v) {
    return String(v == null ? "" : v).replace(/[&<>"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
  }

  // ── Drawer ─────────────────────────────────────────────────────────────
  var lastOpener = null;
  function shell() { return document.getElementById("console"); }
  function isDrawer() { return window.matchMedia && window.matchMedia("(max-width: 960px)").matches; }
  function openNav() {
    var c = shell();
    if (!c) return;
    lastOpener = document.activeElement;
    c.classList.add("nav-open");
    document.getElementById("side-open").setAttribute("aria-expanded", "true");
    var first = document.querySelector("#side-nav a.on") || document.querySelector("#side-nav a");
    if (first) first.focus();
  }
  function closeNav(restoreFocus) {
    var c = shell();
    if (!c || !c.classList.contains("nav-open")) return;
    c.classList.remove("nav-open");
    document.getElementById("side-open").setAttribute("aria-expanded", "false");
    if (restoreFocus && lastOpener && lastOpener.focus) lastOpener.focus();
  }

  // ── Dialog ─────────────────────────────────────────────────────────────
  /**
   * The console's own confirm/prompt, replacing window.confirm and
   * window.prompt — which can't say what will happen, can't show a key's name
   * in code type, and look like the browser asking rather than Alline.
   *
   *   dialog({
   *     icon: "key", hue: "coral", tone: "danger",
   *     title: "Revoke “Web key”?",
   *     body: "…html…",
   *     points: ["What happens", "…"],          // consequences, as a list
   *     input: { label, value, placeholder },   // a prompt: resolves to the text
   *     match: "My App",                        // type this to enable confirm
   *     confirm: "Revoke key", busy: "Revoking…",
   *     action: async (value) => { … },         // runs with the dialog open;
   *   })                                        //   a throw shows in the dialog
   *
   * Resolves to what `action` returned (or true / the input text when there is
   * no action), or null if the person backed out.
   */
  function dialog(o) {
    return new Promise(function (resolve) {
      var opener = document.activeElement;
      var back = document.createElement("div");
      back.className = "dlg-back";
      var id = "dlg-" + Date.now().toString(36);
      var danger = o.tone === "danger";
      back.innerHTML =
        '<div class="dlg' + (danger ? " is-danger" : "") + '" role="alertdialog" aria-modal="true" ' +
          'aria-labelledby="' + id + '-t" aria-describedby="' + id + '-b">' +
          // Alline Chat's layout: a large mark on the left, what is happening
          // beside it, then the actions stacked as full-width pills with the
          // one that does the thing on top.
          '<div class="dlg-head">' + tile(o.icon || (danger ? "warning" : "info"), o.hue || (danger ? "coral" : "blue")) +
            '<div class="dlg-text">' +
              '<h2 id="' + id + '-t">' + esc(o.title) + "</h2>" +
              '<div class="dlg-body" id="' + id + '-b">' + (o.body ? "<p>" + o.body + "</p>" : "") + "</div>" +
            "</div></div>" +
          (o.points && o.points.length ? '<ul class="dlg-points">' + o.points.map(function (t) {
            return "<li>" + t + "</li>";
          }).join("") + "</ul>" : "") +
          (o.input ? '<label class="dlg-field"><span>' + esc(o.input.label) + "</span>" +
            '<input type="text" class="dlg-in" maxlength="80" autocomplete="off" spellcheck="false" placeholder="' +
            esc(o.input.placeholder || "") + '" value="' + esc(o.input.value || "") + '"></label>' : "") +
          (o.match != null ? '<label class="dlg-field"><span>Type <code>' + esc(o.match) + "</code> to confirm</span>" +
            '<input type="text" class="dlg-in" autocomplete="off" spellcheck="false" aria-describedby="' + id + '-b"></label>' : "") +
          '<p class="dlg-err" role="alert" hidden></p>' +
          '<div class="dlg-actions">' +
            '<button type="button" class="dlg-btn dlg-ok' + (danger ? " is-danger" : "") + '">' + esc(o.confirm || "Continue") + "</button>" +
            '<button type="button" class="dlg-btn dlg-cancel">' + esc(o.cancel || "Cancel") + "</button>" +
          "</div>" +
        "</div>";
      document.body.appendChild(back);
      document.body.classList.add("dlg-open");

      var box = back.querySelector(".dlg");
      var input = back.querySelector(".dlg-in");
      var ok = back.querySelector(".dlg-ok");
      var cancel = back.querySelector(".dlg-cancel");
      var err = back.querySelector(".dlg-err");
      var busy = false;

      function valid() {
        if (o.match != null) return input.value === o.match;
        if (o.input) return input.value.trim().length > 0;
        return true;
      }
      function sync() { ok.disabled = busy || !valid(); }
      function close(result) {
        document.removeEventListener("keydown", onKey, true);
        back.classList.add("is-leaving");
        setTimeout(function () {
          back.remove();
          if (!document.querySelector(".dlg-back")) document.body.classList.remove("dlg-open");
        }, 140);
        if (opener && opener.focus && document.contains(opener)) opener.focus();
        resolve(result);
      }
      async function submit() {
        if (busy || !valid()) return;
        var value = o.input ? input.value.trim() : true;
        if (!o.action) return close(value);
        busy = true; sync();
        err.hidden = true;
        var label = ok.textContent;
        ok.textContent = o.busy || "Working…";
        cancel.disabled = true;
        try {
          var out = await o.action(value);
          close(out === undefined ? value : out);
        } catch (e) {
          busy = false;
          ok.textContent = label;
          cancel.disabled = false;
          err.textContent = (e && e.message) || "That did not work.";
          err.hidden = false;
          sync();
        }
      }
      function onKey(e) {
        if (e.key === "Escape" && !busy) { e.preventDefault(); close(null); return; }
        if (e.key === "Enter" && e.target.classList.contains("dlg-in")) { e.preventDefault(); submit(); return; }
        if (e.key !== "Tab") return;
        var f = Array.prototype.filter.call(box.querySelectorAll("button, input, a[href]"), function (el) { return !el.disabled; });
        if (!f.length) return;
        var first = f[0], last = f[f.length - 1];
        if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
        else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
      }

      document.addEventListener("keydown", onKey, true);
      back.addEventListener("mousedown", function (e) { if (e.target === back && !busy) close(null); });
      cancel.addEventListener("click", function () { if (!busy) close(null); });
      ok.addEventListener("click", submit);
      if (input) input.addEventListener("input", sync);
      sync();
      // Focus lands on the field if there is one; otherwise on Cancel when the
      // action is destructive, so a stray Enter cannot confirm it.
      setTimeout(function () {
        if (input) { input.focus(); input.select(); }
        else (danger ? cancel : ok).focus();
      }, 20);
    });
  }

  var BADGES = {};

  window.DevConsole = {
    NAV: NAV,
    IC: IC,
    TINT: TINT,
    tile: tile,

    /** Set a count on a sidebar item (0 clears it), without redrawing the nav. */
    badge: function (id, n) {
      BADGES[id] = n || 0;
      var a = document.querySelector('#side-nav a[data-nav="' + id + '"]');
      if (!a) return;
      var em = a.querySelector(".nav-badge");
      if (!n) { if (em) em.remove(); return; }
      if (!em) { em = document.createElement("em"); em.className = "nav-badge"; a.appendChild(em); }
      em.textContent = n > 99 ? "99+" : String(n);
      em.setAttribute("aria-label", n + " unread");
    },
    dialog: dialog,

    /** Wire the shell's own controls. Called once, when the shell is built. */
    wire: function () {
      document.getElementById("side-open").addEventListener("click", openNav);
      document.getElementById("side-close").addEventListener("click", function () { closeNav(true); });
      document.getElementById("side-scrim").addEventListener("click", function () { closeNav(true); });
      document.getElementById("side-nav").addEventListener("click", function (e) {
        if (e.target.closest("a") && isDrawer()) closeNav(false);
      });
      document.addEventListener("keydown", function (e) {
        if (e.key === "Escape") closeNav(true);
      });
    },

    /** Draw the sidebar and the breadcrumb, marking `active`. */
    renderNav: function (active) {
      var nav = document.getElementById("side-nav");
      if (!nav) return;
      nav.innerHTML = "";
      NAV.forEach(function (item) {
        if (item.sep) {
          var s = document.createElement("div");
          s.className = "side-sep";
          s.textContent = item.sep;
          nav.appendChild(s);
          return;
        }
        var a = document.createElement("a");
        a.href = item.path;
        if (item.id === active) {
          a.className = "on";
          a.setAttribute("aria-current", "page");
        }
        a.innerHTML = (IC[item.id] || "") + "<span>" + esc(item.label) + "</span>" +
          (BADGES[item.id] ? '<em class="nav-badge" aria-label="' + BADGES[item.id] + ' unread">' +
            (BADGES[item.id] > 99 ? "99+" : BADGES[item.id]) + "</em>" : "");
        a.setAttribute("data-nav", item.id);
        nav.appendChild(a);
      });

      var label = groupOf(active);
      document.title = (label ? label.item.label + " · " : "") + "Alline Developer";
    },

    /** A destination that is planned but not built. Says which, and why. */
    soon: function (title, body, cta) {
      return (
        '<div class="soon">' + tile("soon", null, "lg") +
        "<h3>" + title + "</h3><p>" + body + "</p>" +
        (cta || "") + "</div>"
      );
    },
  };
})();
