# Voice / Video Calling — iOS setup

The calling code (WebRTC + CallKit) is in:

- `Calling/WebRTCClient.swift` — one peer connection, mic + camera tracks, offer/answer/ICE.
- `Calling/CallManager.swift` — call state machine + CallKit + audio session.
- `Networking/CallSignaling.swift` — the Socket.IO call events (matches Android 1:1).
- `Views/CallView.swift` — the in-call UI (remote video, local PiP, controls).

It compiles only after the three manual steps below (none can be done outside Xcode).

## 1. Add the WebRTC Swift Package

File ▸ Add Package Dependencies… →

```
https://github.com/stasel/WebRTC
```

Add the `WebRTC` library to the **AllineChat** target. (`import WebRTC` resolves to this.)

## 2. Info.plist keys

```xml
<key>NSCameraUsageDescription</key>
<string>Alline Chat uses the camera for video calls.</string>
<key>NSMicrophoneUsageDescription</key>
<string>Alline Chat uses the microphone for calls.</string>
```

## 3. Capabilities (target ▸ Signing & Capabilities)

- **Background Modes** → check **Voice over IP** and **Audio, AirPlay, and Picture in Picture**.
- **Push Notifications** (needed for the VoIP-push step below).

## What works after steps 1–3

- **Outgoing** video/voice calls from the chat header video button.
- **Incoming** calls ring with the **native CallKit UI** whenever the app's socket
  is alive (foreground, or background before iOS suspends the socket).
- Full WebRTC media: mic mute, camera on/off, camera flip, speaker, hang up —
  wire-compatible with Android (same `start_call` / `accept_call` / `webrtc_*`
  events and ICE servers).

## Ringing when the app is killed (optional, needs server work)

CallKit can only ring a terminated app from a **PushKit VoIP push**. That requires:

1. A **VoIP Services certificate** (Apple Developer ▸ Identifiers ▸ your app key).
2. The **server** sending a VoIP push (APNs, `apns-push-type: voip`) to the callee
   on `start_call`, carrying `{ sender, kind }`.
3. A `PKPushRegistry` in the app that, on receipt, calls
   `CallManager.shared` to `reportNewIncomingCall(...)`.

The Node server at allinechat.com isn't in this repo, so (2) can't be done here.
Until it's added, incoming calls ring only while the socket is connected — which
is exactly Android's behavior too (Android has no killed-state push-call either
beyond its FCM/foreground-service path).
