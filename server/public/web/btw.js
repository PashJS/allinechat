// btw on Alline — community hub client (btw.allinechat.com).
//
// Routes (all served the same shell by the server):
//   /             news + betas
//   /news/<id>    one post and its comments
//   /betas/<id>   one beta, the join switch and its comments
//
// Sign-in: "Sign in with Alline", the same public API any developer uses.
// btw is its own Alline APIs project. Continue with Alline makes a PKCE pair,
// goes to allinechat.com/v1/authorize, and comes back to /auth/callback with a
// one-time code; the server redeems it (with the verifier) for this host's own
// session. The older ?c= handoff from allinechat.com/login still works.
(function () {
  "use strict";

  var TOKEN_KEY = "btw.token";
  var view = document.getElementById("view");
  var me = null;
  var home = null; // last /btw/v1/home payload

  // ── tiny helpers ──────────────────────────────────────────────────────
  function token() { try { return localStorage.getItem(TOKEN_KEY) || ""; } catch (e) { return ""; } }
  function setToken(t) {
    try { if (t) localStorage.setItem(TOKEN_KEY, t); else localStorage.removeItem(TOKEN_KEY); } catch (e) {}
  }
  function esc(s) {
    return String(s == null ? "" : s).replace(/[&<>"']/g, function (c) {
      return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
  }
  // The apps' avatar (Components.kt LiquidAvatar): the photo if there is one,
  // otherwise the initial in white on a palette colour picked by Java's
  // String.hashCode of the name, under a soft white top gradient.
  var AVATAR_PALETTE = ["#FF2D55", "#5856D6", "#4CD964", "#FF9500", "#8E8E93", "#FFCC00", "#007AFF", "#5AC8FA", "#AF52DE"];
  function javaHashCode(s) {
    var h = 0;
    for (var i = 0; i < s.length; i++) h = (Math.imul(31, h) + s.charCodeAt(i)) | 0;
    return h;
  }
  function avatarHtml(name, url, size) {
    name = String(name || "?");
    var st = size ? "width:" + size + "px;height:" + size + "px;font-size:" + Math.round(size * 0.45) + "px;" : "";
    if (url) {
      return '<span class="av photo" aria-hidden="true" style="' + st + '"><img src="' + esc(url) + '" alt="" loading="lazy" decoding="async"></span>';
    }
    var color = AVATAR_PALETTE[Math.abs(javaHashCode(name)) % AVATAR_PALETTE.length];
    return '<span class="av letter" aria-hidden="true" style="' + st + 'background:linear-gradient(180deg,rgba(255,255,255,.35),rgba(255,255,255,0)),' + color + '">' +
      esc(name.trim().charAt(0).toUpperCase() || "?") + '</span>';
  }
  function ico(name, size) { return window.sfIcon ? sfIcon(name, size ? { size: size } : undefined) : ""; }
  function plural(n, one, many) { return n + " " + (n === 1 ? one : many); }
  function date(iso) {
    try { return new Date(iso).toLocaleDateString(undefined, { month: "long", day: "numeric", year: "numeric" }); }
    catch (e) { return ""; }
  }
  function ago(iso) {
    var s = (Date.now() - new Date(iso).getTime()) / 1000;
    if (s < 60) return "just now";
    if (s < 3600) return Math.floor(s / 60) + "m";
    if (s < 86400) return Math.floor(s / 3600) + "h";
    if (s < 604800) return Math.floor(s / 86400) + "d";
    return date(iso);
  }

  async function api(path, opts) {
    opts = opts || {};
    var headers = { "Content-Type": "application/json" };
    if (token()) headers.Authorization = "Bearer " + token();
    var r = await fetch(path, { method: opts.method || "GET", headers: headers, body: opts.body ? JSON.stringify(opts.body) : undefined });
    var d = await r.json().catch(function () { return {}; });
    if (r.status === 401 && token() && path.indexOf("/btw/v1/handoff") !== 0) {
      setToken(""); me = null; renderAccount();
    }
    if (!r.ok) { var e = new Error(d.error || "Something went wrong."); e.status = r.status; e.code = d.code; throw e; }
    return d;
  }

  // ── account ───────────────────────────────────────────────────────────
  function renderAccount() {
    var el = document.getElementById("account");
    if (me) {
      el.innerHTML = '<span class="who">' + avatarHtml(me.name || me.username, me.avatar, 28) +
        '<span>' + esc(me.name || me.username) + '</span></span>' +
        '<button class="linkbtn" type="button" id="signout">Sign out</button>';
      document.getElementById("signout").addEventListener("click", signOut);
    } else {
      el.innerHTML = '<button class="btn btn-primary btn-sm" type="button" data-signin>Sign in</button>';
    }
  }
  async function signOut() {
    try { await api("/logout", { method: "POST" }); } catch (e) {}
    setToken(""); me = null; renderAccount(); route();
  }

  // ── router ────────────────────────────────────────────────────────────
  function go(path) {
    history.pushState(null, "", path);
    route();
  }
  document.addEventListener("click", function (e) {
    var a = e.target.closest("a[data-link]");
    if (!a || e.metaKey || e.ctrlKey || e.shiftKey || e.button !== 0) return;
    var url = new URL(a.href, location.href);
    if (url.origin !== location.origin) return;
    e.preventDefault();
    if (url.pathname === "/" && location.pathname === "/" && url.hash) {
      var t = document.querySelector(url.hash);
      if (t) t.scrollIntoView();
      history.replaceState(null, "", url.hash);
      return;
    }
    history.pushState(null, "", url.pathname + url.hash);
    route();
  });
  window.addEventListener("popstate", route);

  function route() {
    var p = location.pathname.replace(/\/+$/, "") || "/";
    var m;
    if ((m = /^\/news\/([a-f0-9]+)$/.exec(p))) return viewPost(m[1]);
    if ((m = /^\/betas\/([a-z]+)$/.exec(p))) return viewBeta(m[1]);
    if (p === "/changelog") return viewChangelog();
    return viewHome();
  }

  function loading() { view.innerHTML = '<div class="wrap detail"><p class="c-empty">Loading…</p></div>'; }
  function failed(msg) {
    view.innerHTML = '<div class="wrap detail"><a class="back" href="/" data-link>' + ico("chevronLeft") + 'btw.</a>' +
      '<div class="empty">' + esc(msg) + '</div></div>';
  }

  // ── home ──────────────────────────────────────────────────────────────
  var BETA_LOOK = {
    search: { icon: "magnifyingglass", tone: "blue" },
    richtext: { icon: "textBubble", tone: "green" },
    ui: { icon: "paintpalette", tone: "orange" },
    fixes: { icon: "wrench", tone: "teal" },
  };

  async function viewHome() {
    document.title = "btw on Alline";
    view.innerHTML = document.getElementById("tpl-home").innerHTML;
    try { home = await api("/btw/v1/home"); }
    catch (e) {
      document.getElementById("news-list").innerHTML = '<div class="empty">Couldn’t load btw right now. Try again in a moment.</div>';
      return;
    }
    if (home.me && !me) { me = home.me; renderAccount(); }

    var news = document.getElementById("news-list");
    news.innerHTML = home.posts.length ? home.posts.map(function (p) {
      return '<a class="news-item" href="/news/' + p.id + '" data-link>' +
        '<h3 class="news-title">' + esc(p.title) + '</h3>' +
        '<p class="news-excerpt">' + esc(p.excerpt) + '</p>' +
        '<div class="news-meta"><span>' + date(p.at) + '</span>' +
        '<span class="count">' + ico("bubbleLeft") + p.comments + '</span></div></a>';
    }).join("") : '<div class="empty">Nothing posted yet. The first one is on its way.</div>';
    news.classList.toggle("news-list", true);
    if (!home.posts.length) news.style.borderTop = "0";

    var grid = document.getElementById("beta-grid");
    grid.innerHTML = home.betas.map(betaCard).join("");
    grid.querySelectorAll("[data-join]").forEach(function (b) { b.addEventListener("click", onJoin); });

    var rels = home.changelog || [];
    document.getElementById("changelog-list").innerHTML = rels.length
      ? rels.slice(0, 2).map(releaseHtml).join("")
      : '<div class="empty">No versions listed yet.</div>';
    document.getElementById("changelog-all").hidden = rels.length <= 2;

    if (location.hash) {
      var t = document.querySelector(location.hash);
      if (t) t.scrollIntoView();
    }
  }

  function joinButton(b) {
    if (!me) return '<button class="btn btn-quiet btn-sm" type="button" data-signin>Sign in to join</button>';
    return b.joined
      ? '<button class="btn btn-joined btn-sm" type="button" data-join="' + b.id + '" data-on="1" aria-pressed="true">' + ico("checkmark") + 'Joined</button>'
      : '<button class="btn btn-primary btn-sm" type="button" data-join="' + b.id + '" aria-pressed="false">Join beta</button>';
  }

  function betaCard(b) {
    var look = BETA_LOOK[b.id] || { icon: "sparkles", tone: "blue" };
    return '<article class="beta-card">' +
      '<div class="beta-top"><span class="tile ' + look.tone + '" aria-hidden="true">' + ico(look.icon) + '</span>' +
      '<div><h3 class="beta-name"><a href="/betas/' + b.id + '" data-link>' + esc(b.name) + '</a></h3>' +
      '<div class="beta-plat">' + esc(b.platforms.join(" · ")) + '</div></div></div>' +
      '<p class="beta-blurb">' + esc(b.blurb) + '</p>' +
      '<div class="beta-foot">' + joinButton(b) +
      '<span class="meta"><span>' + plural(b.members, "person", "people") + ' in</span>' +
      '<a class="count" href="/betas/' + b.id + '" data-link>' + ico("bubbleLeft") + b.comments + '</a></span></div>' +
      '</article>';
  }

  async function onJoin(e) {
    var btn = e.currentTarget;
    var id = btn.getAttribute("data-join");
    var joining = btn.getAttribute("data-on") !== "1";
    btn.disabled = true;
    try {
      var d = await api("/btw/v1/betas/" + id, { method: "POST", body: { joined: joining } });
      // Re-render just this card (or the detail header) from the server's answer.
      var card = btn.closest(".beta-card");
      if (card) {
        var tmp = document.createElement("div");
        tmp.innerHTML = betaCard(d.beta);
        card.replaceWith(tmp.firstChild);
        document.querySelectorAll("[data-join]").forEach(function (b) {
          b.removeEventListener("click", onJoin); b.addEventListener("click", onJoin);
        });
      } else {
        renderBetaHead(d.beta);
      }
    } catch (err) {
      btn.disabled = false;
      if (err.code === "no_android") showNotice("No Android device", err.message);
      else alert(err.message);
    }
  }

  // ── changelog ─────────────────────────────────────────────────────────
  function releaseHtml(r) {
    return '<article class="rel"><div class="rel-side">' +
      '<h3 class="rel-version">' + esc(r.version) + '</h3>' +
      '<div class="rel-tags"><span class="tag">' + esc(r.platform) + '</span>' +
      (r.codename ? '<span class="tag code">' + esc(r.codename) + '</span>' : '') + '</div>' +
      '<span class="rel-date">' + date(r.date + "T12:00:00Z") + '</span></div>' +
      '<ul class="rel-items">' + r.items.map(function (x) { return "<li>" + esc(x) + "</li>"; }).join("") + '</ul></article>';
  }

  async function viewChangelog() {
    document.title = "Changelog \u00b7 btw on Alline";
    loading();
    var d;
    try { d = await api("/btw/v1/changelog"); }
    catch (e) { return failed("Couldn\u2019t load the changelog."); }
    view.innerHTML = '<div class="wrap detail">' +
      '<a class="back" href="/" data-link>' + ico("chevronLeft") + 'btw.</a>' +
      '<h1 class="d-title">Changelog</h1>' +
      '<p class="d-meta">Every version, and everything that changed in it.</p>' +
      '<div class="rel-list" style="margin-top:36px">' +
      (d.changelog.length ? d.changelog.map(releaseHtml).join("") : '<div class="empty">No versions listed yet.</div>') +
      '</div></div>';
  }

  // ── a post ────────────────────────────────────────────────────────────
  async function viewPost(id) {
    loading();
    var d;
    try { d = await api("/btw/v1/posts/" + id); }
    catch (e) { return failed(e.status === 404 ? "That post isn’t here anymore." : "Couldn’t load this post."); }
    var p = d.post;
    document.title = p.title + " · btw on Alline";
    var beta = p.beta && home ? home.betas.find(function (b) { return b.id === p.beta; }) : null;
    var paras = String(p.body).split(/\n{2,}/).map(function (x) {
      return "<p>" + esc(x).replace(/\n/g, "<br>") + "</p>";
    }).join("");
    view.innerHTML = '<div class="wrap detail">' +
      '<a class="back" href="/#news" data-link>' + ico("chevronLeft") + 'News</a>' +
      '<h1 class="d-title">' + esc(p.title) + '</h1>' +
      '<p class="d-meta">' + date(p.at) + (p.updatedAt ? " · updated " + date(p.updatedAt) : "") + '</p>' +
      '<div class="d-body">' + paras + '</div>' +
      '<div class="d-actions">' + likeBtn("post:" + p.id, p.likes, p.liked, true) + '</div>' +
      (p.beta ? '<a class="pill-link" href="/betas/' + esc(p.beta) + '" data-link>' + ico("sparkles") +
        (beta ? "Try it: " + esc(beta.name) + " beta" : "See the beta") + ico("chevronRight") + '</a>' : "") +
      '<section class="comments" id="comments"></section></div>';
    renderComments("post:" + p.id, d.comments);
  }

  // ── a beta ────────────────────────────────────────────────────────────
  async function viewBeta(id) {
    loading();
    var d;
    try { d = await api("/btw/v1/betas/" + id); }
    catch (e) { return failed(e.status === 404 ? "There’s no beta by that name." : "Couldn’t load this beta."); }
    var b = d.beta;
    document.title = b.name + " beta · btw on Alline";
    view.innerHTML = '<div class="wrap detail">' +
      '<a class="back" href="/#betas" data-link>' + ico("chevronLeft") + 'Betas</a>' +
      '<div id="beta-head"></div>' +
      '<section class="comments" id="comments"></section></div>';
    renderBetaHead(b);
    renderComments("beta:" + b.id, d.comments);
  }

  function renderBetaHead(b) {
    var look = BETA_LOOK[b.id] || { icon: "sparkles", tone: "blue" };
    var head = document.getElementById("beta-head");
    if (!head) return;
    head.innerHTML =
      '<span class="tile ' + look.tone + '" aria-hidden="true" style="width:56px;height:56px;border-radius:15px;margin-bottom:18px">' + ico(look.icon, 28) + '</span>' +
      '<h1 class="d-title">' + esc(b.name) + '</h1>' +
      '<p class="d-meta">Beta · ' + esc(b.platforms.join(" · ")) + '</p>' +
      '<div class="d-body"><p>' + esc(b.blurb) + '</p>' +
      (b.joined ? '<p>You’re in. It switches on in your Alline app the next time it connects. Leave here and it goes back to normal.</p>' : '') +
      '</div>' +
      '<div class="d-beta-row">' + joinButton(b) + '<span class="meta">' + plural(b.members, "person", "people") + ' in</span></div>';
    head.querySelectorAll("[data-join]").forEach(function (x) { x.addEventListener("click", onJoin); });
  }

  // ── comments ──────────────────────────────────────────────────────────
  var replyTo = null;

  function likeBtn(target, n, on, big) {
    return '<button type="button" class="like' + (on ? " on" : "") + (big ? " big" : "") + '" data-like="' + esc(target) + '"' +
      ' aria-pressed="' + (on ? "true" : "false") + '" aria-label="Like">' +
      '<span class="like-ic">' + ico(on ? "heartFill" : "heart", big ? 18 : 15) + '</span>' +
      '<span class="like-n">' + (n ? n : "") + '</span></button>';
  }

  function commentHtml(c, isReply, parent) {
    return '<div class="c' + (isReply ? " reply" : "") + '" data-id="' + c.id + '">' +
      (c.staff ? '<div class="av staff" aria-hidden="true">btw</div>' : avatarHtml(c.name || c.user, c.avatar)) +
      '<div><div class="c-head"><span class="c-name">' + esc(c.name) + '</span>' +
      (c.staff ? '<span class="badge">' + ico("checkmark") + 'Alline team</span>' : '<span class="c-user">@' + esc(c.user) + '</span>') +
      (parent ? '<span class="c-to">' + ico("playFill", 9) + '<span>' + esc(parent.name) + '</span></span>' : '') +
      '<span class="c-time">' + ago(c.at) + '</span></div>' +
      '<p class="c-text">' + esc(c.text) + '</p>' +
      '<div class="c-actions">' + likeBtn("comment:" + c.id, c.likes, c.liked, false) +
      (me ? '<button type="button" data-reply="' + c.id + '">Reply</button>' : '') +
      (c.mine ? '<button type="button" data-delete="' + c.id + '">Delete</button>' : '') +
      '</div></div></div>';
  }

  function renderComments(on, list) {
    var box = document.getElementById("comments");
    var top = list.filter(function (c) { return !c.replyTo || !list.some(function (x) { return x.id === c.replyTo; }); });
    var html = top.map(function (c) {
      // One level of nesting: replies to a reply sit with the thread's first comment.
      var kids = list.filter(function (x) { return x.replyTo && rootOf(list, x) === c.id; });
      // A reply to a reply says who it answers, since the thread is flat.
      return commentHtml(c, false) + kids.map(function (k) {
        var parent = k.replyTo !== c.id ? list.find(function (x) { return x.id === k.replyTo; }) : null;
        return commentHtml(k, true, parent);
      }).join("");
    }).join("");
    box.innerHTML = '<h2>' + (list.length ? plural(list.length, "comment", "comments") : "Comments") + '</h2>' +
      '<div class="c-list">' + (html || '<p class="c-empty">No comments yet. Say hi.</p>') + '</div>' +
      (me
        ? '<form class="composer" id="composer">' +
          '<div class="composer-to" id="composer-to" hidden></div>' +
          '<label class="sr" for="c-text" style="position:absolute;left:-9999px">Your comment</label>' +
          '<textarea id="c-text" maxlength="1000" placeholder="Add a comment…"></textarea>' +
          '<div class="composer-foot"><span class="err" id="c-err"></span>' +
          '<button class="btn btn-primary btn-sm" type="submit" id="c-send">Post</button></div></form>'
        : '<div class="signin-card">Sign in with your Alline account to join the conversation.' +
          '<button class="btn btn-primary btn-sm" type="button" data-signin>Sign in</button></div>');
    replyTo = null;

    box.querySelectorAll("[data-reply]").forEach(function (b) {
      b.addEventListener("click", function () {
        replyTo = b.getAttribute("data-reply");
        var c = list.find(function (x) { return x.id === replyTo; });
        var to = document.getElementById("composer-to");
        to.innerHTML = "Replying to <b>" + esc(c ? c.name : "") + '</b><button type="button" class="linkbtn" id="c-cancel">Cancel</button>';
        to.hidden = false;
        document.getElementById("c-cancel").addEventListener("click", function () { replyTo = null; to.hidden = true; });
        document.getElementById("c-text").focus();
      });
    });
    box.querySelectorAll("[data-delete]").forEach(function (b) {
      b.addEventListener("click", async function () {
        if (!confirm("Delete your comment?")) return;
        try { await api("/btw/v1/comments/" + b.getAttribute("data-delete"), { method: "DELETE" }); await reload(on); }
        catch (e) { alert(e.message); }
      });
    });
    var form = document.getElementById("composer");
    if (form) form.addEventListener("submit", async function (e) {
      e.preventDefault();
      var text = document.getElementById("c-text").value.trim();
      var err = document.getElementById("c-err");
      if (!text) return;
      var send = document.getElementById("c-send");
      send.disabled = true; err.textContent = "";
      try {
        await api("/btw/v1/comments", { method: "POST", body: { on: on, text: text, replyTo: replyTo } });
        await reload(on);
      } catch (ex) {
        err.textContent = ex.message; send.disabled = false;
      }
    });
  }

  // Likes, on posts and comments. Optimistic: the heart flips at once and
  // settles to whatever the server says (or flips back if it fails).
  document.addEventListener("click", async function (e) {
    var b = e.target.closest("[data-like]");
    if (!b) return;
    e.preventDefault();
    if (!me) { openSignIn(); return; }
    if (b.disabled) return;
    var big = b.classList.contains("big");
    var paint = function (on, n) {
      b.classList.toggle("on", on);
      b.setAttribute("aria-pressed", on ? "true" : "false");
      b.querySelector(".like-ic").innerHTML = ico(on ? "heartFill" : "heart", big ? 18 : 15);
      b.querySelector(".like-n").textContent = n ? n : "";
    };
    var was = b.classList.contains("on");
    var n = Number(b.querySelector(".like-n").textContent || 0);
    paint(!was, n + (was ? -1 : 1));
    b.disabled = true;
    try {
      var d = await api("/btw/v1/likes", { method: "POST", body: { target: b.getAttribute("data-like"), liked: !was } });
      paint(d.liked, d.likes);
    } catch (ex) {
      paint(was, n);
    } finally {
      b.disabled = false;
    }
  });

  function rootOf(list, c) {
    var seen = 0;
    while (c.replyTo && seen++ < 50) {
      var parent = list.find(function (x) { return x.id === c.replyTo; });
      if (!parent) break;
      c = parent;
    }
    return c.id;
  }

  async function reload(on) {
    var parts = on.split(":");
    var d = await api(parts[0] === "post" ? "/btw/v1/posts/" + parts[1] : "/btw/v1/betas/" + parts[1]);
    renderComments(on, d.comments);
  }

  // ── notice popup ──────────────────────────────────────────────────────
  var notice = document.getElementById("notice");
  function showNotice(title, text) {
    document.getElementById("notice-title").textContent = title;
    document.getElementById("notice-text").textContent = text;
    if (notice.showModal) notice.showModal(); else notice.setAttribute("open", "");
  }
  function closeNotice() {
    if (!notice.open || notice.classList.contains("closing")) return;
    notice.classList.add("closing");
    setTimeout(function () {
      notice.classList.remove("closing");
      if (notice.close) notice.close(); else notice.removeAttribute("open");
    }, 180);
  }
  document.getElementById("notice-ok").addEventListener("click", closeNotice);
  notice.addEventListener("cancel", function (e) { e.preventDefault(); closeNotice(); });
  notice.addEventListener("click", function (e) { if (e.target === notice) closeNotice(); });

  // ── Sign in with Alline ───────────────────────────────────────────────
  var sheet = document.getElementById("signin");
  var goBtn = document.getElementById("signin-go");
  var errEl = document.getElementById("signin-err");
  document.getElementById("signin-close").innerHTML = ico("xmark", 13);

  function showErr(html) {
    if (!html) { errEl.hidden = true; errEl.textContent = ""; return; }
    errEl.innerHTML = html; errEl.hidden = false;
  }
  function openSignIn(err) {
    showErr(err || "");
    goBtn.disabled = false;
    goBtn.querySelector("span").textContent = "Continue with Alline";
    if (!sheet.open) { if (sheet.showModal) sheet.showModal(); else sheet.setAttribute("open", ""); }
  }
  function closeSignIn() {
    if (!sheet.open || sheet.classList.contains("closing")) return;
    sheet.classList.add("closing");
    setTimeout(function () {
      sheet.classList.remove("closing");
      if (sheet.close) sheet.close(); else sheet.removeAttribute("open");
    }, 180);
  }
  sheet.addEventListener("cancel", function (e) { e.preventDefault(); closeSignIn(); }); // Esc
  document.getElementById("signin-close").addEventListener("click", closeSignIn);
  sheet.addEventListener("click", function (e) { if (e.target === sheet) closeSignIn(); }); // backdrop
  document.addEventListener("click", function (e) {
    if (e.target.closest("[data-signin]")) { e.preventDefault(); openSignIn(); }
  });

  function b64url(bytes) {
    var s = ""; for (var i = 0; i < bytes.length; i++) s += String.fromCharCode(bytes[i]);
    return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
  }
  function randomString(n) { var a = new Uint8Array(n); crypto.getRandomValues(a); return b64url(a); }

  goBtn.addEventListener("click", async function () {
    goBtn.disabled = true;
    goBtn.querySelector("span").textContent = "Opening Alline\u2026";
    showErr("");
    try {
      var cfg = await api("/btw/v1/auth/config");
      var verifier = randomString(48);
      var challenge = b64url(new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(verifier))));
      var state = randomString(16);
      // sessionStorage: single-use, this tab only, gone when the tab is.
      sessionStorage.setItem("btw.pkce", verifier);
      sessionStorage.setItem("btw.state", state);
      sessionStorage.setItem("btw.back", location.pathname + location.hash);
      var u = new URL(cfg.authorizeUrl);
      u.searchParams.set("app_id", cfg.appId);
      u.searchParams.set("redirect_uri", cfg.redirectUri);
      u.searchParams.set("state", state);
      u.searchParams.set("code_challenge", challenge);
      u.searchParams.set("response_type", "code");
      location.assign(u.toString());
    } catch (e) {
      openSignIn(esc(e.message || "Could not start sign-in."));
    }
  });

  /** Back from Alline at /auth/callback?code&state (or ?error=access_denied). */
  async function finishSignIn() {
    var q = new URLSearchParams(location.search);
    var verifier = "", state = "", back = "/";
    try {
      verifier = sessionStorage.getItem("btw.pkce") || "";
      state = sessionStorage.getItem("btw.state") || "";
      back = sessionStorage.getItem("btw.back") || "/";
      sessionStorage.removeItem("btw.pkce"); sessionStorage.removeItem("btw.state"); sessionStorage.removeItem("btw.back");
    } catch (e) {}
    if (!/^\/(?!\/)/.test(back)) back = "/";
    history.replaceState(null, "", back);
    if (q.get("error")) return null; // cancelled on Alline's page: nothing to say
    if (!q.get("code") || !verifier || q.get("state") !== state) {
      return "That sign-in could not be finished here. Try again.";
    }
    try {
      var d = await api("/btw/v1/auth/alline", { method: "POST", body: { code: q.get("code"), verifier: verifier } });
      setToken(d.token); me = d.me;
      return null;
    } catch (e) {
      if (e.status === 403) {
        return 'Sign in to Alline in this browser first, then continue again. ' +
          '<a href="https://allinechat.com/login" target="_blank" rel="noopener">Open Alline</a>';
      }
      return esc(e.message || "Sign-in did not go through.");
    }
  }

  // ── boot ──────────────────────────────────────────────────────────────
  async function boot() {
    var signInError = null;
    if (location.pathname === "/auth/callback") signInError = await finishSignIn();
    var m = /[?&]c=([^&]+)/.exec(location.search);
    if (m) {
      var code = decodeURIComponent(m[1]);
      history.replaceState(null, "", location.pathname + location.hash);
      try {
        var d = await api("/btw/v1/handoff/exchange", { method: "POST", body: { code: code } });
        setToken(d.token); me = d.me;
      } catch (e) {
        var n = document.createElement("div");
        n.className = "notice"; n.textContent = e.message;
        view.parentNode.insertBefore(n, view);
      }
    }
    if (!me && token()) {
      // /btw/v1/home, not /me: on this host /me is a page path, not the API.
      try { var h = await api("/btw/v1/home"); me = h.me && h.me.username ? h.me : null; if (!me) setToken(""); }
      catch (e) { setToken(""); }
    }
    renderAccount();
    route();
    if (signInError) openSignIn(signInError);
  }
  boot();
})();
