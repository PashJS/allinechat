// "New Android version" notice for the welcome page and the web app. Shown once
// per browser for each release, so a new visitor sees it and a returning one
// doesn't until the next version. The name comes from /version, so it can only
// ever advertise what is actually published; without an answer nothing appears.
(function () {
  // The Mini Apps extension runs the app in a frame with no room for this.
  if (window.self !== window.top) return;

  var HIDE_AFTER_MS = 12000;
  var SEEN_KEY = "alline.androidNotice.seen";
  var css =
    ".an-note{--an-bg:#fff;--an-ink:#1c1c1e;--an-sub:#6e6e73;--an-line:rgba(60,60,67,.14);--an-link:#0066cc;" +
    "position:fixed;top:14px;left:50%;z-index:100000;box-sizing:border-box;width:max-content;max-width:calc(100vw - 32px);" +
    "display:flex;align-items:center;gap:14px;padding:10px 10px 10px 18px;border:1px solid var(--an-line);border-radius:18px;" +
    "background:var(--an-bg);color:var(--an-ink);box-shadow:0 6px 24px rgba(0,0,0,.12);" +
    "font:14px/1.35 Inter,-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;transform:translateX(-50%);" +
    "animation:an-in .24s cubic-bezier(.22,1,.36,1)}" +
    ".an-note b{display:block;font-weight:600}" +
    ".an-note span{color:var(--an-sub)}" +
    ".an-note a{color:var(--an-link);font-weight:600;text-decoration:none}" +
    ".an-note a:hover{text-decoration:underline}" +
    ".an-note button{flex:none;display:flex;align-items:center;justify-content:center;width:32px;height:32px;padding:0;" +
    "border:0;border-radius:50%;background:transparent;color:var(--an-sub);font-size:20px;line-height:1;cursor:pointer}" +
    ".an-note button:hover{background:var(--an-line);color:var(--an-ink)}" +
    ".an-note button svg{width:13px;height:13px;fill:currentColor}" +
    ".an-note a:focus-visible,.an-note button:focus-visible{outline:2px solid #007aff;outline-offset:2px}" +
    "@keyframes an-in{from{transform:translate(-50%,-10px);opacity:0}}" +
    "@media (prefers-reduced-motion:reduce){.an-note{animation:none}}" +
    ":root[data-theme=dark] .an-note{--an-bg:#2c2c2e;--an-ink:#f5f5f7;--an-sub:#aeaeb2;--an-line:rgba(255,255,255,.14);--an-link:#4da3ff}" +
    "@media (prefers-color-scheme:dark){:root:not([data-theme=light]):has(#home) .an-note{--an-bg:#2c2c2e;--an-ink:#f5f5f7;--an-sub:#aeaeb2;--an-line:rgba(255,255,255,.14);--an-link:#4da3ff}}";

  function show(v) {
    var style = document.createElement("style");
    style.textContent = css;
    document.head.appendChild(style);

    var box = document.createElement("div");
    box.className = "an-note";
    box.setAttribute("role", "status");
    var text = document.createElement("div");
    var head = document.createElement("b");
    head.textContent = "New Alline Chat Android version is available.";
    var line = document.createElement("span");
    line.textContent = "Alline " + v.versionName + (v.codename ? " " + v.codename : "") + " · ";
    var link = document.createElement("a");
    link.href = "/download";
    link.textContent = "allinechat.com/download";
    text.appendChild(head);
    text.appendChild(line);
    text.appendChild(link);

    var close = document.createElement("button");
    close.type = "button";
    close.setAttribute("aria-label", "Dismiss");
    if (window.sfIcon) close.innerHTML = window.sfIcon("xmark");
    else close.textContent = "×";

    box.appendChild(text);
    box.appendChild(close);
    document.body.appendChild(box);

    var timer = setTimeout(function () { box.remove(); }, HIDE_AFTER_MS);
    close.addEventListener("click", function () { clearTimeout(timer); box.remove(); });
    // Reading it, or reaching for the link, should not race the timer.
    box.addEventListener("mouseenter", function () { clearTimeout(timer); });
  }

  fetch("/version", { cache: "no-store" })
    .then(function (r) { return r.ok ? r.json() : null; })
    .then(function (v) {
      if (!v || !v.versionName) return;
      var release = String(v.versionCode || v.versionName);
      try {
        if (localStorage.getItem(SEEN_KEY) === release) return;
        localStorage.setItem(SEEN_KEY, release);
      } catch (e) {}
      show(v);
    })
    .catch(function () {});
})();
