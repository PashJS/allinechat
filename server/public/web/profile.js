// Alline Chat — profile page logic (minimal).
// Served on u.allinechat.com/<username>. Reads the handle from the URL, fetches
// the card from /api/u/<handle>, renders avatar/name/handle/bio + a
// Send-message button (→ main app) and small Share/Copy/QR actions.
//
// /api/u/ now REQUIRES a session, and the auth cookie is host-only for
// allinechat.com, so it never reaches this subdomain: every fetch here answers
// 401 until that changes. The 401 branch therefore says "sign in to view",
// which is the honest message, and says the SAME thing whether or not the
// handle exists — that non-disclosure is the point of closing the endpoint.
(function () {
  "use strict";
  var MAIN = "https://allinechat.com";

  function $(id) { return document.getElementById(id); }
  function show(id) { $(id).classList.remove("hidden"); }
  function hide(id) { $(id).classList.add("hidden"); }
  function el(tag, cls) { var n = document.createElement(tag); if (cls) n.className = cls; return n; }

  // Username = first path segment. No handle → bounce to the main site.
  var raw = decodeURIComponent((location.pathname.replace(/^\/+/, "").split("/")[0] || "")).trim();
  if (!raw) { location.replace(MAIN); return; }

  function media(u) {
    if (!u) return "";
    if (/^https?:\/\//.test(u)) return u;
    return u.charAt(0) === "/" ? u : "/" + u;
  }
  function profileUrl() { return "https://u.allinechat.com/" + (DATA ? DATA.user.username : raw); }

  var DATA = null;

  function load() {
    fetch("/api/u/" + encodeURIComponent(raw.toLowerCase()))
      .then(function (r) {
        if (r.status === 401 || r.status === 403) { signInRequired(); return null; }
        if (r.status === 404) { hide("loading"); show("notfound"); document.title = "Not found · Alline"; return null; }
        if (!r.ok) throw new Error("http " + r.status);
        return r.json();
      })
      .then(function (d) { if (d) { DATA = d; render(); } })
      .catch(function (e) { console.error(e); hide("loading"); show("notfound"); });
  }

  // Deliberately identical for a real handle and an invented one: a visitor
  // who is not signed in learns nothing about who holds an account here.
  function signInRequired() {
    hide("loading");
    var nf = $("notfound");
    var h = nf.querySelector("h1"), p = nf.querySelector("p"), a = nf.querySelector("a.btn");
    if (h) h.textContent = "Sign in to view profiles";
    if (p) p.textContent = "Alline profiles are only visible to people with an account.";
    if (a) { a.textContent = "Sign in to Alline Chat"; a.href = MAIN + "/login"; }
    show("notfound");
    document.title = "Sign in · Alline";
  }

  // Android's LiquidAvatar: palette colour by Java's String.hashCode of the
  // name, a white sheen from the top, the initial in white rounded bold.
  var PALETTE = ["#FF2D55", "#5856D6", "#4CD964", "#FF9500", "#8E8E93", "#FFCC00", "#007AFF", "#5AC8FA", "#AF52DE"];
  function javaHash(s) {
    var h = 0;
    for (var i = 0; i < s.length; i++) h = (Math.imul(31, h) + s.charCodeAt(i)) | 0;
    return h;
  }
  function letterAvatar(node, name) {
    var label = name || "?";
    node.textContent = label.trim().charAt(0).toUpperCase();
    node.style.background = "linear-gradient(180deg, rgba(255,255,255,0.35), rgba(255,255,255,0)), " +
      PALETTE[Math.abs(javaHash(label)) % PALETTE.length];
    node.style.color = "#fff";
    node.style.fontFamily = 'ui-rounded, "SF Pro Rounded", "Inter", system-ui, sans-serif';
    node.style.fontWeight = "700";
  }
  function paintAvatar(node, name, avatar) {
    node.innerHTML = "";
    if (avatar) {
      var img = new Image();
      img.src = media(avatar); img.alt = name || "";
      img.onerror = function () { node.innerHTML = ""; letterAvatar(node, name); };
      node.appendChild(img);
    } else { letterAvatar(node, name); }
  }

  function render() {
    var u = DATA.user, stories = DATA.stories || [];
    document.title = (u.name || u.username) + " (@" + u.username + ") · Alline";

    paintAvatar($("p-avatar"), u.name || u.username, u.avatar);
    if (stories.length) {
      $("p-av-wrap").classList.add("has-story");
      $("p-av-wrap").addEventListener("click", openStory);
    }

    $("p-name").textContent = u.name || u.username;
    $("p-handle").textContent = "@" + u.username;
    var bio = (u.bio || "").trim();
    if (bio) $("p-bio").textContent = bio; else hide("p-bio");

    $("p-message").href = MAIN;
    $("p-share").addEventListener("click", doShare);
    $("p-copy").addEventListener("click", function () { copy(profileUrl()); });

    hide("loading");
    show("profile");
  }

  // ── Share / copy / toast ──
  function doShare() {
    var url = profileUrl();
    var title = (DATA.user.name || DATA.user.username) + " on Alline";
    if (navigator.share) {
      navigator.share({ title: title, text: "Check out @" + DATA.user.username + " on Alline", url: url }).catch(function () {});
    } else { copy(url); }
  }
  function copy(text) {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(text).then(function () { toast("Link copied"); }, function () { fallbackCopy(text); });
    } else { fallbackCopy(text); }
  }
  function fallbackCopy(text) {
    var ta = document.createElement("textarea");
    ta.value = text; ta.style.position = "fixed"; ta.style.opacity = "0";
    document.body.appendChild(ta); ta.focus(); ta.select();
    try { document.execCommand("copy"); toast("Link copied"); } catch (_) { toast("Couldn't copy"); }
    ta.remove();
  }
  var toastTimer = null;
  function toast(msg) {
    var t = $("toast"); t.textContent = msg; t.classList.add("show");
    clearTimeout(toastTimer); toastTimer = setTimeout(function () { t.classList.remove("show"); }, 1800);
  }

  // ── QR code (encodes this profile's own public link) ──
  $("p-qr").addEventListener("click", function () {
    var box = $("qr-box"); box.innerHTML = "";
    if (window.QRCode) {
      new QRCode(box, { text: profileUrl(), width: 200, height: 200, colorDark: "#1c1c1e", colorLight: "#ffffff", correctLevel: QRCode.CorrectLevel.M });
    } else { box.textContent = profileUrl(); }
    $("qr-handle").textContent = "@" + DATA.user.username;
    show("qr-overlay");
  });
  $("qr-close").addEventListener("click", function () { hide("qr-overlay"); });
  $("qr-overlay").addEventListener("click", function (e) { if (e.target.id === "qr-overlay") hide("qr-overlay"); });

  // ── Story viewer (segmented progress, tap zones, auto-advance) ──
  var svIdx = 0, svTimer = null, svList = [];
  function openStory() {
    svList = DATA.stories || [];
    if (!svList.length) return;
    svIdx = 0;
    paintAvatar($("sv-av"), DATA.user.name || DATA.user.username, DATA.user.avatar);
    $("sv-name").textContent = DATA.user.name || DATA.user.username;
    buildBars();
    show("story-viewer");
    showSeg();
  }
  function buildBars() {
    var bars = $("sv-bars"); bars.innerHTML = "";
    svList.forEach(function () { var s = el("div", "sv-seg"); s.appendChild(el("div", "sv-seg-fill")); bars.appendChild(s); });
  }
  function showSeg() {
    clearTimeout(svTimer);
    var fills = $("sv-bars").querySelectorAll(".sv-seg-fill");
    fills.forEach(function (f, i) { f.style.transition = "none"; f.style.width = i < svIdx ? "100%" : "0%"; });
    var st = svList[svIdx], stage = $("sv-stage");
    stage.innerHTML = "";
    if (st.mediaType === "video") {
      var v = document.createElement("video");
      v.src = media(st.mediaUrl); v.autoplay = true; v.playsInline = true;
      v.onended = function () { advance(1); };
      v.onloadedmetadata = function () { animateFill(fills[svIdx], (v.duration || 5) * 1000); };
      stage.appendChild(v);
    } else {
      var img = new Image(); img.src = media(st.mediaUrl); stage.appendChild(img);
      animateFill(fills[svIdx], 5000);
      svTimer = setTimeout(function () { advance(1); }, 5000);
    }
  }
  function animateFill(f, ms) {
    if (!f) return;
    f.style.transition = "none"; f.style.width = "0%";
    requestAnimationFrame(function () {
      requestAnimationFrame(function () { f.style.transition = "width " + ms + "ms linear"; f.style.width = "100%"; });
    });
  }
  function advance(dir) {
    clearTimeout(svTimer);
    var ni = svIdx + dir;
    if (ni < 0) { svIdx = 0; showSeg(); return; }
    if (ni >= svList.length) { closeStory(); return; }
    svIdx = ni; showSeg();
  }
  function closeStory() { clearTimeout(svTimer); hide("story-viewer"); $("sv-stage").innerHTML = ""; }
  $("sv-close").addEventListener("click", closeStory);
  $("sv-prev").addEventListener("click", function () { advance(-1); });
  $("sv-next").addEventListener("click", function () { advance(1); });
  $("story-viewer").addEventListener("click", function (e) { if (e.target.id === "story-viewer") closeStory(); });
  document.addEventListener("keydown", function (e) {
    if ($("story-viewer").classList.contains("hidden")) return;
    if (e.key === "Escape") closeStory();
    else if (e.key === "ArrowLeft") advance(-1);
    else if (e.key === "ArrowRight") advance(1);
  });

  load();
})();
