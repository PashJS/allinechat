// Alline Chat — tiny same-origin API client + session storage.
// The web app is served by the backend itself, so all paths are relative.
//
// Auth model (session-hardening):
//   • Fresh logins are authenticated by the httpOnly `alline_auth` cookie the
//     server sets on /login + /register. The token is NOT readable by JS, so an
//     XSS can't exfiltrate it (the "stolen cookie/localStorage" threat).
//   • Because auth now rides a cookie, mutations carry a double-submit CSRF
//     token: the readable `alline_csrf` cookie echoed in an `X-CSRF` header.
//   • Legacy sessions that still hold a localStorage Bearer token keep working
//     (Bearer takes precedence server-side) until the one-time TOKEN_EPOCH
//     cutover invalidates them and everyone re-logins cookie-only.
//   • Sensitive mutations additionally carry `X-Device-Proof` (a signature over
//     a server nonce) so a stolen session alone can't mutate the account. The
//     signature is produced by the browser's registered device key (E2E).
const API = {
  TOKEN_KEY: "alline_token",
  USER_KEY: "alline_user",

  // Legacy Bearer token, if this browser logged in before cookie-auth. New
  // logins do NOT store one (cookie-only). null → rely on the httpOnly cookie.
  token() {
    return localStorage.getItem(this.TOKEN_KEY);
  },
  user() {
    try {
      return JSON.parse(localStorage.getItem(this.USER_KEY) || "null");
    } catch {
      return null;
    }
  },
  // "Is there a session?" — either a legacy Bearer token or a stored user
  // (fresh cookie-auth sessions have the user but no token).
  loggedIn() {
    return !!(this.token() || this.user());
  },
  // Read the readable CSRF cookie so we can echo it back on mutations.
  csrf() {
    const m = document.cookie.match(/(?:^|;\s*)alline_csrf=([^;]+)/);
    return m ? decodeURIComponent(m[1]) : "";
  },
  setSession(token, user) {
    // Cookie-only going forward: do NOT persist the token to JS-readable
    // storage. We keep any pre-existing legacy token untouched (don't clobber a
    // still-valid Bearer session), but never write a fresh one.
    localStorage.setItem(this.USER_KEY, JSON.stringify(user || null));
  },
  clear() {
    localStorage.removeItem(this.TOKEN_KEY);
    localStorage.removeItem(this.USER_KEY);
  },

  // Auth header for legacy Bearer sessions; empty for cookie-auth (server reads
  // the httpOnly cookie instead). Always spread into a headers object.
  _authHeaders() {
    const t = this.token();
    return t ? { Authorization: "Bearer " + t } : {};
  },

  // Paths whose server routes are gated by requireDeviceProof. We attach an
  // X-Device-Proof header (signed nonce) to just these, to avoid a challenge
  // round-trip on every mutation.
  _needsDeviceProof(path) {
    const exact = [
      "/me/profile", "/me/name", "/me/username", "/me/password",
      "/chats/delete", "/groups/update", "/groups/members/add",
      "/groups/members/remove", "/groups/members/role", "/groups/members/silence",
      "/groups/settings", "/groups/channel-settings",
      "/sessions/revoke-all",
    ];
    if (exact.indexOf(path) >= 0) return true;
    if (/^\/posts\/[^/]+\/delete$/.test(path)) return true;
    if (/^\/stories\/[^/]+\/delete$/.test(path)) return true;
    if (/^\/sessions\/[^/]+\/revoke$/.test(path)) return true;
    return false;
  },
  // Produce `nonce.signature` for X-Device-Proof, or "" if we can't sign.
  async _deviceProof() {
    try {
      if (!window.E2E || !window.E2E.mutationProof) return "";
      return (await window.E2E.mutationProof()) || "";
    } catch {
      return "";
    }
  },

  // POST without auth (login / register).
  async post(path, body) {
    const res = await fetch(path, {
      method: "POST",
      credentials: "same-origin",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(body),
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.error || `Request failed (${res.status})`);
    return data;
  },

  // POST WITH auth (device registration, mutations, etc.).
  async postAuth(path, body) {
    const headers = {
      "Content-Type": "application/json",
      "X-CSRF": this.csrf(),
      ...this._authHeaders(),
    };
    if (this._needsDeviceProof(path)) {
      const proof = await this._deviceProof();
      if (proof) headers["X-Device-Proof"] = proof;
    }
    const res = await fetch(path, {
      method: "POST",
      credentials: "same-origin",
      headers,
      body: JSON.stringify(body || {}),
    });
    if (res.status === 401) {
      this.clear();
      location.replace("/login");
      throw new Error("Unauthorized");
    }
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.error || `Request failed (${res.status})`);
    return data;
  },

  // DELETE with auth — the same headers, proof and 401 handling as postAuth.
  async deleteAuth(path) {
    const headers = { "X-CSRF": this.csrf(), ...this._authHeaders() };
    if (this._needsDeviceProof(path)) {
      const proof = await this._deviceProof();
      if (proof) headers["X-Device-Proof"] = proof;
    }
    const res = await fetch(path, { method: "DELETE", credentials: "same-origin", headers });
    if (res.status === 401) {
      this.clear();
      location.replace("/login");
      throw new Error("Unauthorized");
    }
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.error || `Request failed (${res.status})`);
    return data;
  },

  // GET with auth. A 401 wipes the session and bounces to /login.
  async get(path) {
    const res = await fetch(path, {
      credentials: "same-origin",
      headers: { ...this._authHeaders() },
    });
    if (res.status === 401) {
      this.clear();
      location.replace("/login");
      throw new Error("Unauthorized");
    }
    const data = await res.json().catch(() => ({}));
    if (!res.ok) throw new Error(data.error || `Request failed (${res.status})`);
    return data;
  },

  // Upload raw bytes (Blob/File) to an /upload/* endpoint. The server reads the
  // body via express.raw keyed on Content-Type. We send the bytes as an
  // ArrayBuffer (not the Blob) so the browser always sets Content-Length and
  // streams the full payload — sending a File directly arrived empty for some
  // browsers/proxies. Returns the server JSON, e.g. { url: "/images/abc.jpg" }.
  async upload(path, blob, contentType) {
    const ct = contentType || blob.type || "application/octet-stream";
    const buf = await blob.arrayBuffer();
    const res = await fetch(path, {
      method: "POST",
      credentials: "same-origin",
      headers: { "Content-Type": ct, "X-CSRF": this.csrf(), ...this._authHeaders() },
      body: buf,
    });
    if (res.status === 401) {
      this.clear();
      location.replace("/login");
      throw new Error("Unauthorized");
    }
    const data = await res.json().catch(() => ({}));
    if (!res.ok) {
      throw new Error((data.error || `Upload failed (${res.status})`) + ` [sent ${buf.byteLength}B ${ct}]`);
    }
    return data;
  },

  async logout() {
    // Stop this browser receiving this account's notifications before the
    // session goes away (the server drops them with the session regardless).
    try {
      if (window.AllineEvents) await window.AllineEvents.onLogout();
    } catch {
      /* best-effort */
    }
    let next = null;
    try {
      const r = await fetch("/logout", {
        method: "POST",
        credentials: "same-origin",
        headers: { "X-CSRF": this.csrf(), ...this._authHeaders() },
      });
      next = (await r.json().catch(() => ({}))).next || null;
    } catch {
      /* best-effort; we clear locally regardless */
    }
    this.clear();
    // Another account on this browser is still signed in: carry on as them.
    if (next) {
      this.setSession(null, next);
      location.replace("/");
      return;
    }
    location.replace("/login");
  },
};
