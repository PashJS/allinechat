# Realtime Calling Architecture — SFU Migration (LiveKit, self-hosted)

Status: **in progress.** Decisions locked (2026-06-28): **self-hosted LiveKit** on the VPS;
**group calls move to the SFU, 1:1 stays on the existing direct-WebRTC + CallKit path.**

This document is the source of truth for the calling rewrite. It maps the full production spec to
*where each requirement is actually solved* — because with an SFU, most "media optimization /
reliability" items are **LiveKit-native features (config + correct SDK usage), not code we write.**

---

## 1. Topology

```
                 ┌─────────── ring / presence / auth (UNCHANGED) ───────────┐
   iOS / Android │  Socket.IO  + REST  (existing Node server, JWT sessions)  │
   clients ──────┤   • sfu_call_invite → sfu_call_incoming  (group ring)     │
                 │   • POST /calls/token  (room-scoped LiveKit JWT)          │
                 └───────────────────────────────────────────────────────────┘
                                   │ token + room
                                   ▼
   media (audio/video/screen) ─► LiveKit SFU (self-hosted, Docker on VPS) ◄─► other participants
        UDP 50000-50300 / TCP 7881 / TURN 3478+5349 (TLS)
```

- **Signaling/auth/session are preserved.** The Node server keeps doing ring + presence + JWT. It
  gains exactly one media responsibility: **minting room-scoped LiveKit access tokens** after
  verifying group membership (no room-squatting). Media never flows through our Node server.
- **Media flows client ⇄ SFU only.** That's what makes 50-user rooms possible (each client uploads
  ONE stream and downloads only what it needs — vs mesh's N² uploads).
- **1:1 unchanged** — the current `CallManager` + `WebRTCClient` + CallKit path stays. Only group
  calls (`GroupCallManager`/mesh) are replaced by a LiveKit room. Less rewrite, two media paths to
  maintain (a deliberate, accepted trade for now).

---

## 2. Why LiveKit collapses most of the spec into configuration

These requirements are **provided by the LiveKit SFU + client SDKs** — we *enable/tune*, not build:

| Spec requirement | How it's met |
|---|---|
| Replace mesh with SFU | LiveKit SFU (selective forwarding) |
| Simulcast | `Room` publish option `simulcast: true` (SDK default for video) |
| Adaptive bitrate / congestion / bandwidth estimation | LiveKit congestion control + per-subscriber ABR |
| Dynamic quality scaling (count/network/device/speaker) | **Adaptive Stream** (`adaptiveStream: true`) — SDK auto-picks layer per visible tile size; **Dynacast** drops unused layers server-side |
| Pause/reduce offscreen video | Adaptive Stream pauses tracks whose view is 0-sized/offscreen |
| Active-speaker detection | `Room.activeSpeakers` + per-participant `audioLevel` (SDK events) |
| Prioritize visible speakers | set higher subscription quality on on-screen tiles (SDK API) |
| Hardware acceleration | platform H.264/VP8 HW codecs via WebRTC (SDK) |
| TURN/STUN fallback | LiveKit-issued ICE servers incl. our self-hosted TURN (UDP+TLS) |
| ICE restart / reconnect recovery | SDK auto-reconnect + ICE restart on `Reconnecting`/`Reconnected` |
| Background / network-switch (Wi-Fi↔LTE) recovery | SDK resumes session + re-publishes on path change; we add OS plumbing |
| Screen sharing | `setScreenShareEnabled` (iOS Broadcast Upload Extension; Android MediaProjection) |
| Mute/deafen/video toggles | track enable/disable + local subscription mute (deafen) |

**What WE still build:** the centralized call **FSM**, CallKit/AVAudioSession correctness, audio
routing (Bluetooth/AirPods/interruptions), Android audio-focus/lifecycle, the **UI/UX**, structured
logging + metrics/dev-panel, the ring glue, and the stress-test harness.

---

## 3. Components & where they live

### 3.1 Infra (you deploy — `deploy/livekit/`)
- **LiveKit server** (Docker, host-net) — the SFU. UDP media range + TCP fallback + embedded TURN.
- **Redis** (Docker) — room/participant state; required for production + future clustering.
- **TURN** — LiveKit's embedded TURN (UDP 3478 + TLS 5349) for clients on UDP-blocked networks.
- **TLS cert** for `livekit.allinechat.com` (signaling wss + TURN TLS).
- **Apache** reverse-proxy: `wss://livekit.allinechat.com` → `ws://127.0.0.1:7880` (mod_proxy_wstunnel).
- Firewall: open UDP `50000-50300`, UDP/TCP `3478`, TCP `5349`, TCP `7881`. (Cloudflare CANNOT proxy
  UDP media — the media subdomain/IP must be reachable directly; signaling wss may go through CF.)

→ Full runbook: [`deploy/livekit/README.md`](deploy/livekit/README.md).

### 3.2 Server (Node — DONE this phase, gated, not yet deployed)
- `GET /calls/config` → `{ sfu: bool, url }` (client feature-flag).
- `POST /calls/token {chatId}` → membership-checked, room-scoped LiveKit JWT (`group_<chatId>`).
- Socket `sfu_call_invite {chatId, kind}` → `sfu_call_incoming {room, chatId, from, kind, groupName}`
  to each member + FCM push; `sfu_call_decline` relay.
- All gated on `LIVEKIT_URL/KEY/SECRET` env → returns 503 until the SFU is live. Lazy-requires the
  SDK so a missing dep never crashes boot.

### 3.3 iOS (NEXT — you build/test on device)
Replace `GroupCallManager` (mesh) with **LiveKit Swift SDK** (`LiveKitClient` via SPM). New modules:
- **`CallEngine`** — a centralized **finite state machine** (`idle → ringing → connecting →
  connected → reconnecting → ended/failed`) owning ALL call state; no implicit flags. 1:1 path
  adapts to feed the same FSM for unified UI states.
- **`GroupCallSession`** — wraps a LiveKit `Room`: connect(token,url), publish mic/cam/screen,
  subscribe, active-speaker, adaptiveStream + dynacast on, simulcast on.
- **`AudioRouter`** — robust `AVAudioSession` (category `.playAndRecord`/`.videoChat`,
  `.allowBluetooth/.allowBluetoothA2DP`), route-change + interruption + `.mediaServicesWereReset`
  observers, CallKit-driven activation (no manual activate races), speaker override, mic-permission
  recovery. Single serialized actor → no deadlocks.
- **CallKit** for the full lifecycle (incoming via PushKit/VoIP push later; in-app for now).
- **UI** — SwiftUI grid with adaptive layouts, speaking rings, join/leave transitions, connection-
  state + reconnection banners, low-bandwidth fallback (audio-only tiles).

### 3.4 Android (AFTER iOS — currently no real group calls)
LiveKit Android SDK + `CallEngine` parity. `AudioManager` focus (`AUDIOFOCUS_GAIN_TRANSIENT`),
`setCommunicationDevice` (S+) / SCO for Bluetooth, foreground service for lifecycle resilience.

### 3.5 Cross-cutting
- **Structured logging**: one `CallLog` channel; every signaling/media/FSM transition logged with
  room, participant, state, reason.
- **Metrics / dev panel**: subscribe LiveKit stats (RTT, jitter, packet loss, bitrate up/down,
  layer, reconnect count, ICE state) → in-app debug panel (long-press the call header) + emit to logs.

---

## 4. Phased delivery

- **Phase 0 — Server keystone (DONE, gated, awaiting your deploy).** `/calls/token`, `/calls/config`,
  group ring events. + this doc + the `deploy/livekit/` scaffold.
- **Phase 1 — Infra up.** You run `deploy/livekit/` (Docker + DNS + firewall + certs + Apache), set
  the 3 env vars, `npm i livekit-server-sdk` on the server, deploy the Node code. Verify a token mints
  and `livekit-cli` can join the room.
- **Phase 2 — iOS group calls on LiveKit.** SDK + `CallEngine` FSM + `GroupCallSession` + `AudioRouter`
  + UI. Replace the mesh `GroupCallManager`. Voice first, then video, then screen share.
- **Phase 3 — Reliability + metrics.** Reconnect/background/network-switch flows wired to UI states;
  dev panel; structured logs.
- **Phase 4 — Android parity.**
- **Phase 5 — Polish + stress tests.** Animations, low-bw UI; stress harness (packet loss / net
  switch / reconnect storms / 50-user / background) via `livekit-cli load-test` + scripted clients.
- **Phase 6 — CallKit/VoIP-push for killed-app group ringing; future SFU clustering (Redis already in).**

---

## 5. Capacity (single VPS, self-host)

- **Voice 50** — comfortable on a modest box (audio is cheap; Opus ~30–40 kbps/participant).
- **Video 20–30** — feasible but bandwidth/CPU bound: SFU egress ≈ Σ subscribed layers. Adaptive
  Stream + Dynacast + simulcast keep this sane (only-needed layers forwarded). Watch VPS uplink and
  CPU; a bigger node or a second LiveKit node (Redis-backed) scales further — already designed for.
- Tuning knobs: UDP port range size, simulcast layers, max published resolution/fps, per-room
  participant cap, server-side `room.max_participants`.

---

## 6. Non-goals / risks (explicit)
- Cloudflare cannot proxy WebRTC UDP — media must hit the VPS IP directly (firewall + external IP).
- Self-host TURN/TLS needs a real cert on a DNS-only (un-proxied) host record.
- iOS screen share needs a separate Broadcast Upload Extension target (added in Phase 2).
- Killed-app *group* ringing needs VoIP push (PushKit) — Phase 6; in-app ring works before that.
