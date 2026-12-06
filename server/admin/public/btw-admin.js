"use strict";
// btw on Alline — staff page. Write news, reply to comments as "Alline".
(function () {
  var $ = function (id) { return document.getElementById(id); };
  var CSRF = null, ROLE = null;
  var data = { posts: [], betas: [], needsReply: [], changelog: [] };
  var kind = "", sel = null, replyTo = null, thread = [];

  async function api(url, opts) {
    opts = opts || {};
    opts.credentials = "same-origin";
    opts.headers = Object.assign({ "Content-Type": "application/json" }, opts.headers || {});
    if (["POST", "PUT", "PATCH", "DELETE"].indexOf((opts.method || "GET").toUpperCase()) >= 0) opts.headers["X-CSRF-Token"] = CSRF;
    var r = await fetch(url, opts);
    if (r.status === 401) { location.href = "/login.html"; throw new Error("unauth"); }
    var j = {}; try { j = await r.json(); } catch (_) {}
    return { ok: r.ok, status: r.status, j: j };
  }
  function esc(s) { return String(s == null ? "" : s).replace(/[&<>"]/g, function (c) { return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" }[c]; }); }
  function when(iso) { try { return new Date(iso).toLocaleString(); } catch (_) { return iso || ""; } }
  var canMod = function () { return ROLE === "moderator" || ROLE === "superadmin"; };

  async function load() {
    var r = await api("/api/btw");
    if (!r.ok) return;
    data = r.j;
    var opts = '<option value="">None</option>' + data.betas.map(function (b) { return '<option value="' + b.id + '">' + esc(b.name) + "</option>"; }).join("");
    $("e-beta").innerHTML = opts;
    renderList();
  }

  function rows() {
    var out = [];
    data.posts.forEach(function (p) { out.push({ on: "post:" + p.id, kind: "post", title: p.title, sub: when(p.at), n: p.comments, post: p }); });
    data.betas.forEach(function (b) { out.push({ on: "beta:" + b.id, kind: "beta", title: b.name, sub: "Beta", n: b.comments }); });
    (data.changelog || []).forEach(function (r) { out.push({ on: "release:" + r.id, kind: "release", title: r.platform + " " + r.version + (r.codename ? " " + r.codename : ""), sub: r.date, n: r.items.length, rel: r }); });
    return out.filter(function (r) {
      if (kind === "needs") return data.needsReply.indexOf(r.on) >= 0;
      return !kind || r.kind === kind;
    });
  }

  function renderList() {
    var list = rows();
    $("list").innerHTML = list.length ? list.map(function (r) {
      var needs = data.needsReply.indexOf(r.on) >= 0;
      return '<div class="tl-item' + (sel === r.on ? " sel" : "") + (needs ? " unread" : "") + '" data-on="' + r.on + '">' +
        '<div class="tl-top"><span class="tl-subject">' + esc(r.title) + "</span>" + (needs ? '<span class="tl-dot"></span>' : "") + "</div>" +
        '<div class="tl-badges"><span class="pill ' + (r.kind === "post" ? "pill-support" : r.kind === "beta" ? "pill-open" : "pill-resolved") + '">' + (r.kind === "post" ? "News" : r.kind === "beta" ? "Beta" : "Version") + "</span>" +
        '<span class="tl-user">' + esc(r.sub) + " · " + r.n + (r.kind === "release" ? " change" : " comment") + (r.n === 1 ? "" : "s") + "</span></div></div>";
    }).join("") : '<div class="tl-empty">Nothing here.</div>';
  }

  $("list").addEventListener("click", function (e) {
    var it = e.target.closest(".tl-item"); if (!it) return;
    open(it.dataset.on);
  });
  $("kind-chips").addEventListener("click", function (e) {
    var b = e.target.closest("button"); if (!b) return;
    $("kind-chips").querySelectorAll("button").forEach(function (x) { x.classList.remove("active"); });
    b.classList.add("active"); kind = b.dataset.kind; renderList();
  });

  function showEditor(post) {
    $("editor").classList.remove("hidden");
    $("e-title").value = post ? post.title.replace(/^btw\.?\s*/i, "") : "";
    $("e-body").value = post ? post.body : "";
    $("e-beta").value = post && post.beta ? post.beta : "";
    $("e-save").textContent = post ? "Save changes" : "Publish";
    $("e-err").textContent = "";
    var dis = !canMod();
    ["e-title", "e-body", "e-beta", "e-save"].forEach(function (id) { $(id).disabled = dis; });
  }

  function showRelease(r) {
    $("editor").classList.add("hidden");
    $("comments").innerHTML = "";
    $("reply-bar").classList.add("hidden");
    $("p-delete").classList.add("hidden");
    $("rel-editor").classList.remove("hidden");
    $("r-version").value = r ? r.version : "";
    $("r-codename").value = r && r.codename ? r.codename : "";
    $("r-platform").value = r ? r.platform : "Android";
    $("r-date").value = r ? r.date : new Date().toISOString().slice(0, 10);
    $("r-items").value = r ? r.items.join("\n") : "";
    $("r-err").textContent = "";
    $("r-save").textContent = r ? "Save changes" : "Add to changelog";
    $("r-delete").classList.toggle("hidden", !r || !canMod());
    ["r-version", "r-codename", "r-platform", "r-date", "r-items", "r-save"].forEach(function (id) { $(id).disabled = !canMod(); });
  }

  async function open(on) {
    sel = on; replyTo = null; renderList();
    $("pane-empty").classList.add("hidden"); $("pane").classList.remove("hidden");
    $("rel-editor").classList.add("hidden");
    var parts = on.split(":");
    if (parts[0] === "release") {
      var rel = (data.changelog || []).find(function (x) { return x.id === parts[1]; });
      $("p-title").textContent = rel ? rel.platform + " " + rel.version : "Version";
      $("p-sub").textContent = "Changelog · shown on btw.allinechat.com";
      showRelease(rel);
      return;
    }
    if (parts[0] === "post") {
      var p = data.posts.find(function (x) { return x.id === parts[1]; });
      $("p-title").textContent = p ? p.title : "Post";
      $("p-sub").textContent = p ? "Published " + when(p.at) + (p.updatedAt ? " · edited " + when(p.updatedAt) : "") : "";
      $("p-delete").classList.toggle("hidden", !canMod());
      showEditor(p);
    } else {
      var b = data.betas.find(function (x) { return x.id === parts[1]; });
      $("p-title").textContent = b ? b.name : "Beta";
      $("p-sub").textContent = "Beta · comments from people trying it";
      $("p-delete").classList.add("hidden");
      $("editor").classList.add("hidden");
    }
    $("reply-bar").classList.remove("hidden");
    await loadThread();
  }

  $("new-release").addEventListener("click", function () {
    sel = null; replyTo = null; renderList();
    $("pane-empty").classList.add("hidden"); $("pane").classList.remove("hidden");
    $("p-title").textContent = "New version";
    $("p-sub").textContent = "Changelog · shown on btw.allinechat.com";
    showRelease(null);
    $("r-version").focus();
  });
  $("rel-editor").addEventListener("submit", async function (e) {
    e.preventDefault();
    var body = { version: $("r-version").value, codename: $("r-codename").value, platform: $("r-platform").value, date: $("r-date").value, items: $("r-items").value };
    var editing = sel && sel.indexOf("release:") === 0 ? sel.slice(8) : null;
    var r = editing
      ? await api("/api/btw/changelog/" + editing, { method: "PUT", body: JSON.stringify(body) })
      : await api("/api/btw/changelog", { method: "POST", body: JSON.stringify(body) });
    if (!r.ok) { $("r-err").textContent = r.j.error || "Couldn't save"; return; }
    await load();
    open("release:" + r.j.release.id);
  });
  $("r-delete").addEventListener("click", async function () {
    if (!sel || sel.indexOf("release:") !== 0) return;
    if (!confirm("Remove this version from the changelog?")) return;
    var r = await api("/api/btw/changelog/" + sel.slice(8), { method: "DELETE" });
    if (!r.ok) return alert(r.j.error || "Couldn't delete");
    sel = null; $("pane").classList.add("hidden"); $("pane-empty").classList.remove("hidden");
    load();
  });

  function newPost() {
    sel = null; replyTo = null; renderList();
    $("rel-editor").classList.add("hidden");
    $("pane-empty").classList.add("hidden"); $("pane").classList.remove("hidden");
    $("p-title").textContent = "New post";
    $("p-sub").textContent = "Headlines start with “btw.” — it's added for you.";
    $("p-delete").classList.add("hidden");
    $("comments").innerHTML = "";
    $("reply-bar").classList.add("hidden");
    showEditor(null);
    $("e-title").focus();
  }
  $("new-post").addEventListener("click", newPost);

  async function loadThread() {
    var r = await api("/api/btw/thread?on=" + encodeURIComponent(sel));
    thread = r.ok ? r.j.comments : [];
    renderThread();
  }

  function renderThread() {
    var byId = {};
    thread.forEach(function (c) { byId[c.id] = c; });
    $("comments").innerHTML = thread.length ? thread.map(function (c) {
      var parent = c.replyTo && byId[c.replyTo];
      var who = c.staff ? "Alline (" + esc(c.staffBy || "staff") + ")" : "@" + esc(c.user);
      return '<div class="bubble ' + (c.staff ? "b-staff" : "b-user") + (c.removed ? " btw-removed" : "") + '">' +
        (parent ? '<span class="b-meta" style="margin:0 0 6px">↪ ' + esc(parent.staff ? "Alline" : "@" + parent.user) + ": " + esc(String(parent.text || "").slice(0, 80)) + "</span>" : "") +
        (c.removed ? "<i>Removed</i>" + (c.text ? ": " + esc(c.text) : "") : esc(c.text)) +
        '<span class="b-meta">' + who + " · " + when(c.at) +
        (canMod() && !c.removed ? ' · <a href="#" data-reply="' + c.id + '">Reply</a> · <a href="#" data-remove="' + c.id + '">Remove</a>' : "") +
        "</span></div>";
    }).join("") : '<div class="tl-empty">No comments yet.</div>';
    $("comments").scrollTop = $("comments").scrollHeight;
  }

  $("comments").addEventListener("click", async function (e) {
    var a = e.target.closest("a"); if (!a) return;
    e.preventDefault();
    if (a.dataset.reply) {
      replyTo = a.dataset.reply;
      var c = thread.find(function (x) { return x.id === replyTo; });
      $("reply-to").innerHTML = "Replying to " + esc(c && !c.staff ? "@" + c.user : "Alline") + ' · <a href="#" id="reply-cancel">cancel</a>';
      $("reply-to").classList.remove("hidden");
      $("reply-text").focus();
    } else if (a.dataset.remove) {
      if (!confirm("Remove this comment for everyone?")) return;
      var r = await api("/api/btw/comments/" + a.dataset.remove + "/remove", { method: "POST" });
      if (!r.ok) return alert(r.j.error || "Couldn't remove it");
      await loadThread(); load();
    }
  });
  $("reply-to").addEventListener("click", function (e) {
    if (e.target.id !== "reply-cancel") return;
    e.preventDefault(); replyTo = null; $("reply-to").classList.add("hidden");
  });

  $("reply-send").addEventListener("click", async function () {
    var text = $("reply-text").value.trim();
    if (!text || !sel) return;
    var r = await api("/api/btw/comments", { method: "POST", body: JSON.stringify({ on: sel, text: text, replyTo: replyTo }) });
    if (!r.ok) return alert(r.j.error || "Couldn't send");
    $("reply-text").value = ""; replyTo = null; $("reply-to").classList.add("hidden");
    await loadThread(); load();
  });

  $("editor").addEventListener("submit", async function (e) {
    e.preventDefault();
    var body = { title: $("e-title").value, body: $("e-body").value, beta: $("e-beta").value };
    var editing = sel && sel.indexOf("post:") === 0 ? sel.slice(5) : null;
    var r = editing
      ? await api("/api/btw/posts/" + editing, { method: "PUT", body: JSON.stringify(body) })
      : await api("/api/btw/posts", { method: "POST", body: JSON.stringify(body) });
    if (!r.ok) { $("e-err").textContent = r.j.error || "Couldn't save"; return; }
    await load();
    open("post:" + r.j.post.id);
  });

  $("p-delete").addEventListener("click", async function () {
    if (!sel || sel.indexOf("post:") !== 0) return;
    if (!confirm("Delete this post and its comments? This can't be undone.")) return;
    var r = await api("/api/btw/posts/" + sel.slice(5), { method: "DELETE" });
    if (!r.ok) return alert(r.j.error || "Couldn't delete");
    sel = null; $("pane").classList.add("hidden"); $("pane-empty").classList.remove("hidden");
    load();
  });

  $("logout").addEventListener("click", async function () { try { await api("/api/logout", { method: "POST" }); } catch (_) {} location.href = "/login.html"; });
  (async function init() {
    var me; try { me = await api("/api/me"); } catch (_) { return; }
    CSRF = me.j.csrf; ROLE = me.j.role;
    $("who-name").textContent = me.j.username; $("who-role").textContent = me.j.role;
    $("new-post").style.display = canMod() ? "" : "none";
    $("new-release").style.display = canMod() ? "" : "none";
    load();
    setInterval(function () { load(); if (sel && sel.indexOf("release:") !== 0) loadThread(); }, 30000);
  })();
})();
