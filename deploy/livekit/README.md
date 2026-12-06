# Self-hosted LiveKit SFU — deployment runbook

Powers Alline Chat **group** calls. 1:1 stays on the existing direct-WebRTC + CallKit path.
Run these on the VPS (ORIGIN_SERVER_IP). Adjust to your environment — this is environment-specific infra.

> **Key networking fact:** WebRTC media is **UDP and cannot go through Cloudflare**. The `livekit`
> host record must be **DNS-only (grey cloud)** so media/TURN reach the VPS IP directly and TLS SNI
> works. Only plain HTTPS/WS could be Cloudflare-proxied, but keep it simple: grey-cloud `livekit`.

---

## 1. DNS
Add an A record: **`livekit.allinechat.com` → ORIGIN_SERVER_IP**, **Proxy status: DNS only (grey)**.

## 2. Firewall (open the media + TURN ports)
```bash
ufw allow 7881/tcp           # RTC/TCP fallback
ufw allow 50000:50300/udp    # UDP media range (must match livekit.yaml)
ufw allow 3478/udp           # TURN/UDP
ufw allow 3478/tcp           # TURN/TCP
ufw allow 5349/tcp           # TURN/TLS
# 7880 stays localhost-only (Apache proxies wss to it) — do NOT open it publicly.
```

## 3. TLS cert for the livekit host (TURN TLS + wss)
```bash
# Stop whatever holds :80 briefly, or use the webroot/Apache plugin instead.
certbot certonly --standalone -d livekit.allinechat.com
# → /etc/letsencrypt/live/livekit.allinechat.com/{fullchain,privkey}.pem
```
The compose mounts that dir read-only into the container for the embedded TURN.

## 4. Keys + bring up the SFU
```bash
cd deploy/livekit
cp .env.example .env
docker run --rm livekit/livekit-server generate-keys   # paste key+secret into .env
docker compose --env-file .env up -d
docker compose logs -f livekit                          # expect "starting LiveKit server"
```
> Pin `livekit/livekit-server:latest` to a specific release for production.

## 5. Apache vhost — terminate wss and proxy to LiveKit
Enable modules once: `a2enmod proxy proxy_http proxy_wstunnel rewrite ssl && systemctl reload apache2`.
Create `/etc/apache2/sites-available/livekit-ssl.conf`:
```apache
<VirtualHost *:443>
    ServerName livekit.allinechat.com
    SSLEngine on
    SSLCertificateFile    /etc/letsencrypt/live/livekit.allinechat.com/fullchain.pem
    SSLCertificateKeyFile /etc/letsencrypt/live/livekit.allinechat.com/privkey.pem

    ProxyPreserveHost On
    RewriteEngine On
    # Upgrade WebSocket connections to the LiveKit signaling port.
    RewriteCond %{HTTP:Upgrade} =websocket [NC]
    RewriteRule ^/?(.*) "ws://127.0.0.1:7880/$1" [P,L]
    ProxyPass        / http://127.0.0.1:7880/
    ProxyPassReverse / http://127.0.0.1:7880/
</VirtualHost>
```
```bash
a2ensite livekit-ssl && systemctl reload apache2
```

## 6. Point the Node server at the SFU
Add to **`/root/allinechat-server/.env`**:
```
LIVEKIT_URL=wss://livekit.allinechat.com
LIVEKIT_API_KEY=<same as compose .env>
LIVEKIT_API_SECRET=<same as compose .env>
```
Install the server SDK (used by `POST /calls/token`) and deploy the updated Node code:
```bash
cd /root/allinechat-server && npm install livekit-server-sdk@^2
# then deploy the repo's server (dist/index.js + src) and:  pm2 restart alline-chat
```

## 7. Verify
```bash
# Feature flag should now report enabled:
curl -s https://allinechat.com/calls/config -H "Authorization: Bearer <a real user token>"
#   → {"sfu":true,"url":"wss://livekit.allinechat.com"}

# Mint a token for a group you belong to:
curl -s -X POST https://allinechat.com/calls/token \
  -H "Authorization: Bearer <token>" -H "Content-Type: application/json" \
  -d '{"chatId":"<a group id you are in>"}'
#   → {"token":"<jwt>","url":"wss://livekit.allinechat.com","room":"group_<id>",...}

# End-to-end media check with the official CLI (publishes a test track):
#   livekit-cli join-room --url wss://livekit.allinechat.com \
#     --api-key <key> --api-secret <secret> --room group_<id> --identity tester --publish-demo
```
If the token mints and `livekit-cli` joins/publishes, the SFU is live and the iOS client (Phase 2)
can connect. If join hangs at "connecting", it's almost always the **UDP range / external IP /
firewall** — re-check steps 1–2 and `use_external_ip`.

---

## Capacity & tuning
- Voice ~50 and video ~20–30 on a single modest node. Widen `port_range_*` for big rooms; raise
  `room.max_participants`; cap published resolution/fps client-side. Redis is already wired so a
  second LiveKit node can be added later for horizontal scale.
