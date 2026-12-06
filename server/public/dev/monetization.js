/**
 * Alline Dev — Monetization.
 *
 * Set a price per Mini App and see what it has earned.
 *
 * It also says, up front, that nothing can be bought yet. The checkout does not
 * exist and no payout rail is connected, so a page that showed only a price
 * field and an earnings total would read as "you are selling" when nobody can
 * buy. Prices set here are real and stored; they take effect when the checkout
 * lands.
 */
window.DevMonetization = (function () {
  "use strict";

  function esc(t) {
    return String(t == null ? "" : t).replace(/[&<>"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
  }
  function $(id) { return document.getElementById(id); }

  /** Cents to a display price. Money is never formatted by hand elsewhere. */
  function money(cents) {
    return (cents / 100).toLocaleString(undefined, {
      style: "currency", currency: "USD", minimumFractionDigits: 2
    });
  }

  /** "4.99" → 499. Rejects anything that is not a plain amount. */
  function parsePrice(text) {
    var t = String(text || "").trim().replace(/^\$/, "");
    if (t === "") return 0;
    if (!/^\d+(\.\d{1,2})?$/.test(t)) return null;
    return Math.round(parseFloat(t) * 100);
  }

  function statusRow(payouts) {
    var items = payouts.blockers.map(function (b) {
      return "<li>" + esc(b) + "</li>";
    }).join("");
    return '<div class="panel mon-status">' +
      '<h3><span class="mon-dot" aria-hidden="true"></span>Selling is not live yet</h3>' +
      '<p class="panel-sub">Prices you set are saved and will apply the moment purchasing ' +
      "opens. Before that can happen:</p>" +
      "<ul class=\"mon-blockers\">" + items + "</ul>" +
      '<p class="panel-sub mon-mor">Alline is Merchant of Record for its own subscriptions ' +
      "through Paddle. Whether Mini App sales run under that same arrangement, or each " +
      "developer becomes their own seller, is still an open decision — it changes who " +
      "handles tax and who is on the hook for refunds, so it is not assumed here.</p>" +
      "</div>";
  }

  function appRow(a) {
    var free = !a.priceUsdCents;
    return '<div class="mon-row" data-app="' + esc(a.appId) + '">' +
      '<div class="mon-app">' +
        "<strong>" + esc(a.name) + "</strong>" +
        '<span class="mon-sub">' + esc(a.status) + " · " + esc(a.availability) + "</span>" +
      "</div>" +
      '<div class="mon-price">' +
        '<span class="mon-cur">$</span>' +
        '<input class="mon-input" type="text" inputmode="decimal" ' +
          'value="' + (free ? "" : (a.priceUsdCents / 100).toFixed(2)) + '" ' +
          'placeholder="0.00" aria-label="Price for ' + esc(a.name) + '">' +
      "</div>" +
      '<div class="mon-tag">' + (free ? "Free" : money(a.priceUsdCents)) + "</div>" +
      '<button class="btn ghost mon-save">Save</button>' +
      "</div>";
  }

  async function view(hostEl, api, head) {
    hostEl.innerHTML = head("Monetization") + '<div class="mon-loading">Loading…</div>';
    var data, sp;
    try {
      // Both in flight at once: the page needs either to be useful, and
      // fetching them in sequence doubles the time to first paint.
      var pair = await Promise.all([
        api("/dev/v1/monetization"),
        api("/dev/v1/sponsorship")
      ]);
      data = pair[0];
      sp = pair[1];
    } catch (e) {
      hostEl.innerHTML = head("Monetization") +
        '<div class="soon"><h3>Could not load monetization</h3><p>' +
        esc(e.message || e) + "</p></div>";
      return;
    }

    var e = data.earnings;
    hostEl.innerHTML =
      head("Monetization", "Price your Mini Apps and track what they earn.") +
      statusRow(data.payouts) +
      '<div class="mon-tiles">' +
        '<div class="an-tile"><div class="an-tile-label">' + DevConsole.tile("dollarsign", "amber", "sm") + 'Earned this month</div>' +
          '<div class="an-tile-value">' + money(e.thisMonthNetUsdCents) + "</div></div>" +
        '<div class="an-tile"><div class="an-tile-label">' + DevConsole.tile("dollarsign", "amber", "sm") + 'Earned all time</div>' +
          '<div class="an-tile-value">' + money(e.lifetimeNetUsdCents) + "</div></div>" +
      "</div>" +
      (data.apps.length
        ? '<div class="panel"><h3>Your apps</h3>' +
            '<p class="panel-sub">Leave a price empty to keep an app free.</p>' +
            '<div class="mon-list">' + data.apps.map(appRow).join("") + "</div></div>"
        : '<div class="panel"><h3>Your apps</h3><p class="panel-sub">' +
            "You have not submitted a Mini App yet.</p></div>") +
      sponsorshipHtml(sp) +
      (e.rows.length
        ? '<div class="panel"><h3>Recent earnings</h3><table class="mon-table"><thead><tr>' +
            "<th>Date</th><th>App</th><th>Gross</th><th>Net</th></tr></thead><tbody>" +
            e.rows.map(function (r) {
              return "<tr><td>" + esc(r.at.slice(0, 10)) + "</td><td>" + esc(r.appId) +
                "</td><td>" + money(r.grossUsdCents) + "</td><td>" + money(r.netUsdCents) +
                "</td></tr>";
            }).join("") + "</tbody></table></div>"
        : "");

    wireSponsorship(hostEl, api, sp);

    hostEl.querySelectorAll(".mon-save").forEach(function (btn) {
      btn.addEventListener("click", async function () {
        var row = btn.closest(".mon-row");
        var input = row.querySelector(".mon-input");
        var cents = parsePrice(input.value);
        if (cents === null) {
          input.classList.add("mon-bad");
          return;
        }
        input.classList.remove("mon-bad");
        btn.disabled = true;
        try {
          await api("/dev/v1/apps/" + row.dataset.app + "/price", {
            method: "POST", body: { priceUsdCents: cents }
          });
          row.querySelector(".mon-tag").textContent = cents ? money(cents) : "Free";
          input.value = cents ? (cents / 100).toFixed(2) : "";
        } catch (err) {
          input.classList.add("mon-bad");
          input.title = err.message || String(err);
        } finally {
          btn.disabled = false;
        }
      });
    });
  }

  // ── Sponsorship ─────────────────────────────────────────────────────────
  // Two directions on one page. Neither takes a card: sponsorship money is
  // large and negotiated, so a request opens a conversation rather than
  // charging anyone. Saying that plainly beats a Pay button that turns out to
  // be a contact form.
  function tierCard(t) {
    return '<label class="sp-tier"><input type="radio" name="sp-tier" value="' + esc(t.id) + '">' +
      '<span class="sp-tier-body"><strong>' + esc(t.name) + "</strong>" +
      '<span class="sp-tier-min">from ' + money(t.minUsdCents) + "</span>" +
      '<span class="sp-tier-blurb">' + esc(t.blurb) + "</span></span></label>";
  }

  function companyCard(c) {
    return '<div class="sp-co" data-co="' + esc(c.id) + '">' +
      '<div class="sp-co-head"><strong>' + esc(c.name) + "</strong>" +
      (c.url ? ' <a class="sp-co-link" target="_blank" rel="noopener" href="' +
        esc(c.url) + '">Visit</a>' : "") + "</div>" +
      '<p class="sp-co-blurb">' + esc(c.blurb || "") + "</p>" +
      '<div class="sp-co-act">' +
        '<span class="mon-cur">$</span>' +
        '<input class="mon-input sp-co-amt" type="text" inputmode="decimal" placeholder="0.00" ' +
          'aria-label="Amount to sponsor ' + esc(c.name) + '">' +
        '<button class="btn ghost sp-co-go">Sponsor</button>' +
      "</div></div>";
  }

  function mineRow(r, companies) {
    var target = companies.find(function (c) { return c.id === r.targetId; }) || {};
    var who = r.kind === "inbound"
      ? "Alline sponsors you"
      : "You sponsor " + (target.name || r.targetId || "");
    return "<tr><td>" + esc(r.at.slice(0, 10)) + "</td><td>" + esc(who) + "</td><td>" +
      money(r.amountUsdCents) + '</td><td><span class="sp-state sp-' + esc(r.status) + '">' +
      esc(r.status) + "</span></td></tr>";
  }

  function sponsorshipHtml(sp) {
    return '<div class="panel sp-panel"><h3>Sponsorship</h3>' +
      '<p class="panel-sub">Nothing here charges a card. Sponsorship is negotiated, so a ' +
      "request opens a conversation in Alline Advice and someone answers it there.</p>" +

      '<div class="sp-cols">' +
        '<section class="sp-col"><h4>Get sponsored by Alline</h4>' +
          '<div class="sp-tiers">' + sp.tiers.map(tierCard).join("") + "</div>" +
          '<textarea class="sp-note" id="sp-note" rows="3" ' +
            'placeholder="Anything we should know - what you build, what you want out of it."></textarea>' +
          '<div class="sp-amt-row"><span class="mon-cur">$</span>' +
            '<input class="mon-input" id="sp-amount" type="text" inputmode="decimal" ' +
              'placeholder="Amount" aria-label="Sponsorship amount">' +
            '<button class="btn" id="sp-request">Request</button></div>' +
          '<div class="sp-msg" id="sp-msg"></div>' +
        "</section>" +

        '<section class="sp-col"><h4>Sponsor a company Alline backs</h4>' +
          (sp.companies.length
            ? '<div class="sp-cos">' + sp.companies.map(companyCard).join("") + "</div>"
            : '<p class="panel-sub sp-empty">Alline is not sponsoring anyone yet. When it ' +
              "is, they appear here and you can back them too.</p>") +
        "</section>" +
      "</div>" +

      (sp.mine.length
        ? '<h4 class="sp-mine-h">Your sponsorships</h4>' +
          '<table class="mon-table"><thead><tr><th>Date</th><th>What</th>' +
          "<th>Amount</th><th>Status</th></tr></thead><tbody>" +
          sp.mine.map(function (r) { return mineRow(r, sp.companies); }).join("") +
          "</tbody></table>"
        : "") +
      "</div>";
  }

  function wireSponsorship(hostEl, api, sp) {
    var msg = $("sp-msg");
    function say(text, bad) {
      msg.textContent = text;
      msg.className = "sp-msg" + (bad ? " sp-msg-bad" : " sp-msg-ok");
    }

    // Picking a tier pre-fills its floor: the common case is paying the tier
    // price, and retyping it is friction for nothing.
    hostEl.querySelectorAll('input[name="sp-tier"]').forEach(function (r) {
      r.addEventListener("change", function () {
        var t = sp.tiers.find(function (x) { return x.id === r.value; });
        if (t && !$("sp-amount").value) $("sp-amount").value = (t.minUsdCents / 100).toFixed(2);
      });
    });

    $("sp-request").addEventListener("click", async function () {
      var picked = hostEl.querySelector('input[name="sp-tier"]:checked');
      if (!picked) { say("Pick a tier first.", true); return; }
      var cents = parsePrice($("sp-amount").value);
      if (cents === null || !cents) { say("Enter an amount.", true); return; }
      this.disabled = true;
      try {
        await api("/dev/v1/sponsorship/request", {
          method: "POST",
          body: { tier: picked.value, amountUsdCents: cents, note: $("sp-note").value }
        });
        say("Request sent - it is in Alline Advice and someone will reply there.");
      } catch (e) {
        say(e.message || String(e), true);
      } finally {
        this.disabled = false;
      }
    });

    hostEl.querySelectorAll(".sp-co-go").forEach(function (btn) {
      btn.addEventListener("click", async function () {
        var card = btn.closest(".sp-co");
        var amt = card.querySelector(".sp-co-amt");
        var cents = parsePrice(amt.value);
        if (cents === null || !cents) { amt.classList.add("mon-bad"); return; }
        amt.classList.remove("mon-bad");
        btn.disabled = true;
        try {
          await api("/dev/v1/sponsorship/pledge", {
            method: "POST", body: { targetId: card.dataset.co, amountUsdCents: cents }
          });
          btn.textContent = "Sent";
        } catch (e) {
          amt.classList.add("mon-bad");
          amt.title = e.message || String(e);
          btn.disabled = false;
        }
      });
    });
  }

  return { view: view };
})();
