/*
 * Device-details consent, on every page the site serves.
 *
 * Asks once whether Alline may learn which device the visitor uses (model,
 * system version, processor, screen size). The answer is kept in one cookie,
 * alline_dc = 1 (allow) or 0 (don't), and never asked again. The server reads
 * the same cookie: without "1" it never asks the browser for those details and
 * ignores any it sends (see "Site visits" in src/index.ts).
 *
 * Only after "Allow" does this page send the screen size (iPhones, Macs and
 * Windows PCs: Android browsers send the model themselves).
 */
(function () {
  "use strict";
  var NAME = "alline_dc";
  var KEEP = 400 * 24 * 60 * 60; // the longest a browser keeps a cookie

  function read() {
    var m = /(?:^|;\s*)alline_dc=([01])/.exec(document.cookie);
    return m ? m[1] : "";
  }
  function save(v) {
    document.cookie = NAME + "=" + v + "; Max-Age=" + KEEP + "; Path=/; SameSite=Lax; Secure";
  }

  function sendScreen() {
    var u = navigator.userAgent, phone = /iPhone/.test(u), s = screen;
    if (!phone && !/Macintosh|Windows NT/.test(u)) return;
    var w = phone ? Math.min(s.width, s.height) : s.width;
    var h = phone ? Math.max(s.width, s.height) : s.height;
    try {
      fetch("/v/screen?w=" + w + "&h=" + h + "&r=" + Math.round(devicePixelRatio * 100) / 100,
        { method: "POST", keepalive: true, credentials: "same-origin" }).catch(function () {});
    } catch (_) {}
  }

  var now = read();
  if (now) {
    save(now); // refresh, so "never ask again" outlives the cookie limit
    if (now === "1") sendScreen();
    return;
  }

  var ru = /^ru\b/i.test(navigator.language || "");
  var T = ru ? {
    title: "Сведения об устройстве",
    body: "Alline хотел бы узнать, с какого устройства вы зашли: модель, версию системы, процессор и размер экрана. Это помогает нам улучшать сайт и отличать людей от ботов. Мы не передаём и не продаём эти данные.",
    more: "Подробнее", allow: "Разрешить", deny: "Не разрешать",
  } : {
    title: "Device details",
    body: "Alline would like to know which device you're using: its model, system version, processor and screen size. It helps us improve the site and tell people from bots. We never share or sell it.",
    more: "Privacy policy", allow: "Allow", deny: "Don't allow",
  };

  var css =
    ".adc{position:fixed;left:50%;bottom:16px;transform:translateX(-50%);z-index:2147483000;" +
    "width:min(420px,calc(100vw - 32px));box-sizing:border-box;padding:18px 18px 16px;border-radius:24px;" +
    "background:#fff;color:#1c1c1e;border:1px solid rgba(0,0,0,.08);box-shadow:0 12px 40px rgba(0,0,0,.14);" +
    "font:14px/1.45 -apple-system,BlinkMacSystemFont,'SF Pro Text','Inter',system-ui,sans-serif;letter-spacing:normal;" +
    "animation:adc-in .28s cubic-bezier(.2,.8,.2,1)}" +
    ".adc h2{margin:0 0 6px;font-size:16px;font-weight:600;line-height:1.3}" +
    ".adc p{margin:0;color:#5b5b60}" +
    ".adc a{color:#007aff;text-decoration:none}.adc a:hover{text-decoration:underline}" +
    ".adc-row{display:flex;gap:10px;margin-top:14px}" +
    ".adc button{flex:1;min-height:44px;border:0;border-radius:999px;font:inherit;font-weight:600;cursor:pointer}" +
    ".adc .adc-deny{background:#f0f0f3;color:#1c1c1e}.adc .adc-allow{background:#007aff;color:#fff}" +
    ".adc .adc-deny:hover{background:#e6e6ea}.adc .adc-allow:hover{background:#0a6fe6}" +
    ".adc button:focus-visible{outline:2px solid #007aff;outline-offset:2px}" +
    ".adc.adc-out{opacity:0;transform:translate(-50%,8px);transition:opacity .18s,transform .18s}" +
    "@keyframes adc-in{from{opacity:0;transform:translate(-50%,12px)}}" +
    "@media (prefers-color-scheme:dark){.adc{background:#1c1c1e;color:#f2f2f7;border-color:rgba(255,255,255,.1);" +
    "box-shadow:0 12px 40px rgba(0,0,0,.5)}.adc p{color:#a1a1a8}.adc a{color:#409cff}" +
    ".adc .adc-deny{background:#2c2c2e;color:#f2f2f7}.adc .adc-deny:hover{background:#3a3a3c}}" +
    "@media (prefers-reduced-motion:reduce){.adc{animation:none}.adc.adc-out{transition:none}}";

  function show() {
    var style = document.createElement("style");
    style.textContent = css;
    document.head.appendChild(style);

    var box = document.createElement("section");
    box.className = "adc";
    box.setAttribute("role", "dialog");
    box.setAttribute("aria-labelledby", "adc-title");
    box.setAttribute("aria-describedby", "adc-body");

    var h = document.createElement("h2");
    h.id = "adc-title"; h.textContent = T.title;
    var p = document.createElement("p");
    p.id = "adc-body"; p.textContent = T.body + " ";
    var a = document.createElement("a");
    a.href = "/privacy#what-we-collect"; a.textContent = T.more;
    p.appendChild(a);

    var row = document.createElement("div");
    row.className = "adc-row";
    var deny = document.createElement("button");
    deny.type = "button"; deny.className = "adc-deny"; deny.textContent = T.deny;
    var allow = document.createElement("button");
    allow.type = "button"; allow.className = "adc-allow"; allow.textContent = T.allow;
    row.appendChild(deny); row.appendChild(allow);

    box.appendChild(h); box.appendChild(p); box.appendChild(row);
    document.body.appendChild(box);

    function done(v) {
      save(v);
      if (v === "1") sendScreen();
      box.classList.add("adc-out");
      setTimeout(function () { box.remove(); style.remove(); }, 200);
    }
    deny.addEventListener("click", function () { done("0"); });
    allow.addEventListener("click", function () { done("1"); });
  }

  if (document.body) show();
  else document.addEventListener("DOMContentLoaded", show);
})();
