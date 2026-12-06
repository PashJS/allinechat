# Alline 360

A **separate, self-hosted** admin service (formerly "Alline Admin"). It also
hosts **Alline Advice**, the support inbox, at `/advice.html` (same login). It is NOT part of the chat server and
must never face the public internet directly.

## Security model (what's built)
- **Localhost-only bind** (`127.0.0.1`). Put it behind nginx with an **IP
  allowlist** (and ideally a VPN/SSH tunnel) on a dedicated subdomain.
- **Login:** username + password (**scrypt**) → **mandatory TOTP** (RFC 6238).
- **Sessions:** server-side, instantly revocable; signed `HttpOnly; Secure;
  SameSite=Strict` cookie; idle + absolute timeout.
- **CSRF token** required on every mutating request.
- **RBAC:** `viewer` < `moderator` < `superadmin`.
- **Step-up re-auth** (re-enter TOTP) before destructive actions (ban/unban).
- **Brute-force:** per-IP rate limiting + per-account lockout.
- **Audit:** append-only, **hash-chained** log of every action (`data/admin/audit.log`).
- **Reads chat data read-only** (`data/users.json`); never writes it. Bans are
  written to the admin-owned `data/admin/bans.json`.
- Strict security headers (CSP without inline scripts, `frame-ancestors 'none'`, HSTS, …).

Secrets (cookie/token/AES keys) auto-generate into `data/admin/secret.json`
(gitignored) or can be supplied via env: `ADMIN_COOKIE_SECRET`,
`ADMIN_TOKEN_SECRET`, `ADMIN_AES_KEY`, `ADMIN_PORT`, `ADMIN_HOST`.

## First run
```bash
cd server
node admin/seed.js          # create the first superadmin + enroll TOTP
node admin/server.js        # starts on http://127.0.0.1:8090
```
Open it through your reverse proxy (see below), sign in, done.

## Deploy (PM2 + nginx)
Run as its own PM2 app:
```bash
pm2 start server/admin/server.js --name alline-admin --cwd /root/allinechat-server
```
nginx (admin.allinechat.com) — **allowlist your IPs**, proxy to localhost:
```nginx
server {
  server_name admin.allinechat.com;
  allow 1.2.3.4;          # your office/home IP(s)
  deny all;
  location / { proxy_pass http://127.0.0.1:8090; proxy_set_header X-Forwarded-For $remote_addr; }
}
```

## Enforcing bans in the chat server (TODO to wire)
The panel writes `data/admin/bans.json` as `{ "banned": { "<username>": {by,reason,at} } }`.
Have the chat server load it and reject banned users at **login** and on
**socket connect** (and optionally revoke their sessions/devices). Watch the
file or re-read it periodically.

## Next features (scaffolded to add)
- Spam tools (report queue, keyword/IP block lists, rate-limit knobs).
- A **read-only structured query** console over the JSON collections (safe; no
  `eval`/raw exec). Explicit mutation endpoints only, each audited + step-up.
- Admin management UI (create/disable admins) for superadmins.
