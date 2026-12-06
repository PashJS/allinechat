"use strict";
(function () {
  var $ = function (id) { return document.getElementById(id); };
  var pending = null;
  var err = $("err");

  function show(msg) { err.textContent = msg || ""; }

  async function post(url, body) {
    var r = await fetch(url, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      credentials: "same-origin",
      body: JSON.stringify(body),
    });
    var j = {};
    try { j = await r.json(); } catch (_) {}
    return { ok: r.ok, status: r.status, j: j };
  }

  $("form-pw").addEventListener("submit", async function (e) {
    e.preventDefault();
    show("");
    var res = await post("/api/login", {
      username: $("username").value,
      password: $("password").value,
    });
    if (res.ok && res.j.mfa) {
      pending = res.j.pending;
      $("form-pw").classList.add("hidden");
      $("form-otp").classList.remove("hidden");
      $("code").focus();
    } else if (res.ok && res.j.ok) {
      location.href = "/app.html"; // password-only account (no 2FA)
    } else {
      show(res.j.error || "Sign-in failed.");
    }
  });

  $("form-otp").addEventListener("submit", async function (e) {
    e.preventDefault();
    show("");
    var res = await post("/api/login/totp", { pending: pending, code: $("code").value });
    if (res.ok && res.j.ok) {
      location.href = "/app.html";
    } else {
      show(res.j.error || "Invalid code.");
      if (res.status === 401 && /code/i.test(res.j.error || "")) $("code").value = "";
    }
  });
})();
