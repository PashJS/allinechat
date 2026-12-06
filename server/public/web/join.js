// Alline Chat — group invite landing logic (u.allinechat.com/join/<code>).
// This page only shows the preview. The actual join happens in the app on
// allinechat.com (a different origin, where the session lives): the Join button
// hands the code over via allinechat.com/?join=<code>, and home.js finishes it
// (joining immediately when signed in, or after login when not).
(function () {
  "use strict";
  var APP = "https://allinechat.com";

  function $(id) { return document.getElementById(id); }
  function show(id) { $(id).classList.remove("hidden"); }
  function hide(id) { $(id).classList.add("hidden"); }

  // Code = path segment after /join/.
  var code = decodeURIComponent(((location.pathname.split("/join/")[1] || "").split(/[/?#]/)[0]) || "").trim();
  if (!code) { location.replace(APP); return; }

  function media(u) {
    if (!u) return "";
    if (/^https?:\/\//.test(u)) return u;
    return u.charAt(0) === "/" ? u : "/" + u;
  }

  var DATA = null;

  function load() {
    fetch("/api/invite/" + encodeURIComponent(code))
      .then(function (r) {
        if (r.status === 404) { hide("loading"); show("notfound"); return null; }
        if (!r.ok) throw new Error("http " + r.status);
        return r.json();
      })
      .then(function (d) { if (d) { DATA = d; render(); } })
      .catch(function () { hide("loading"); show("notfound"); });
  }

  function render() {
    var g = DATA;
    var isPublic = g.visibility === "public";
    var isChannel = g.isChannel === true;

    var av = $("j-avatar");
    if (g.avatar) {
      var img = new Image();
      img.src = media(g.avatar);
      img.alt = g.name || "";
      img.onerror = function () { av.innerHTML = ""; av.textContent = (g.name || "?").trim().charAt(0).toUpperCase(); };
      av.appendChild(img);
    } else {
      av.textContent = (g.name || "?").trim().charAt(0).toUpperCase();
    }

    var noun = isChannel ? "CHANNEL" : "GROUP";
    $("j-kind").textContent = (isPublic ? "PUBLIC " : "PRIVATE ") + noun;
    $("j-name").textContent = g.name || (isChannel ? "Channel" : "Group");
    var n = g.memberCount || 0;
    $("j-meta").textContent = isChannel
      ? n + " subscriber" + (n === 1 ? "" : "s")
      : n + " member" + (n === 1 ? "" : "s");

    var desc = (g.description || "").trim();
    if (desc) { $("j-desc").textContent = desc; show("j-desc"); }

    $("j-enc").textContent = isChannel
      ? "Channels are broadcast — only the owner posts."
      : (isPublic
          ? "Public groups are not end-to-end encrypted."
          : "You’ll join through this private invite link.");

    var joinLabel = document.getElementById("j-join-label");
    if (joinLabel) joinLabel.textContent = isChannel ? "View channel" : "View group";

    // Both buttons hand the code to the app so it opens the in-app preview
    // (read posts + Join bar) — not just a bare app open.
    var openBtn = $("j-open");
    if (openBtn) {
      openBtn.href = APP + "/?join=" + encodeURIComponent(code);
      openBtn.textContent = "Open Alline";
    }

    document.title = "Join " + (g.name || (isChannel ? "a channel" : "a group")) + " · Alline";
    hide("loading");
    show("content");
  }

  $("j-join").addEventListener("click", function () {
    // Hand the code to the app; it joins (signed in) or stashes + asks to log in.
    location.href = APP + "/?join=" + encodeURIComponent(code);
  });

  load();
})();
