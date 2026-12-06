# HTTPS termination for the Alline Chat backend

The app talks to the Node/Express server on plaintext HTTP (`http://ORIGIN_SERVER_IP:5000`). On any hostile network — café Wi-Fi, ISP-level inspection, transparent proxy — every Authorization Bearer token, every /login password, and every encrypted-but-still-routable Socket.IO frame is visible to a passive observer.

The fix is nginx terminating TLS in front of PM2, with Let's Encrypt certs. The Node server stays bound to `127.0.0.1:5000` so nothing reaches it except through nginx.

## Prerequisites

- **A domain name** pointed at `ORIGIN_SERVER_IP`. An A record on something like `api.alline.example` is enough. The free Let's Encrypt issuer needs a real hostname; it won't issue against an IP.
- **Ports 80 + 443 open** on the Contabo VPS firewall (default open, but check `ufw status` if you've tightened it).

Once you have a domain, the rest is one ssh session.

## On the server (one-time)

```bash
ssh root@ORIGIN_SERVER_IP

apt update
apt install -y nginx certbot python3-certbot-nginx
```

Drop the config at `/etc/nginx/sites-available/alline-chat`:

```nginx
server {
    listen 80;
    server_name api.alline.example;   # ← replace with your domain

    # Certbot will swap this for a 301 redirect after it issues the cert.
    location / {
        proxy_pass http://127.0.0.1:5000;
        proxy_http_version 1.1;
        # Socket.IO needs WebSocket upgrades preserved through the proxy.
        proxy_set_header Upgrade $http_upgrade;
        proxy_set_header Connection "upgrade";
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_read_timeout 86400;     # long-poll fallback + idle WebSockets
    }
}
```

Enable, test, reload:

```bash
ln -s /etc/nginx/sites-available/alline-chat /etc/nginx/sites-enabled/
nginx -t
systemctl reload nginx
```

Issue the cert and let certbot rewrite the config to add the TLS server block + the HTTP→HTTPS redirect:

```bash
certbot --nginx -d api.alline.example
```

Pick "redirect HTTP to HTTPS" when prompted. Certbot installs a renewal cron / systemd timer automatically.

## Lock down PM2

So nothing can reach the Node process except through nginx:

In `server/src/index.ts`, change the listener from `server.listen(5000)` to `server.listen(5000, '127.0.0.1')`. Or set `HOST=127.0.0.1` in PM2's env if you'd rather drive it through env. After the change:

```bash
node deploy_fix.js
```

Then close the public 5000 port:

```bash
ufw deny 5000
```

The app still works because nginx talks to `127.0.0.1:5000`.

## On the client (one-time)

Change the server URL in `app/src/main/java/com/alline/chat/NetworkModule.kt` from
```
val serverUrl = "http://ORIGIN_SERVER_IP:5000"
```
to
```
val serverUrl = "https://api.alline.example"
```

Rebuild the APK and roll out.

## Why this matters more than every other fix in this round combined

Without TLS, none of the password-gate / Keystore / signed-challenge work helps an attacker who is sitting on the wire. They just read the token off the next request and use it. With TLS, the only way to obtain a token is the server-side bcrypt path, which the per-account backoff already throttles.

Tell me when you've picked a domain — I can deploy the nginx config and re-point the client in one round.
