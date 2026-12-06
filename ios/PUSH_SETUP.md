# iOS Push Notifications — setup

Push uses **Firebase Cloud Messaging (FCM)**, the same backend the Android app
and our server (`server/src/fcm.ts`) already use. FCM bridges to APNs so the
device shows a banner even when the app is killed. The iOS code is already in
the repo (`AllineChat/Push/PushManager.swift`); it won't compile until the
Firebase SDK is added, so do the steps below in Xcode.

## 1. Add the Firebase SDK (Swift Package Manager)

- File ▸ Add Package Dependencies… → `https://github.com/firebase/firebase-ios-sdk`
- Add the **FirebaseMessaging** product to the app target. (Pulls in
  FirebaseCore automatically.)

## 2. Add the iOS app to your Firebase project

The Android app already has a Firebase project (it does FCM). In the
[Firebase console](https://console.firebase.google.com) for that **same**
project:

- Add app ▸ iOS, bundle id = the app's bundle identifier.
- Download **GoogleService-Info.plist** and drag it into the Xcode project
  (target membership = app, "Copy items if needed").

## 3. APNs auth key

- Apple Developer ▸ Certificates, Identifiers & Profiles ▸ Keys → create a key
  with **Apple Push Notifications service (APNs)** enabled. Download the `.p8`.
- Firebase console ▸ Project settings ▸ Cloud Messaging ▸ **Apple app
  configuration** ▸ upload the `.p8` (with Key ID + your Team ID).

## 4. Capabilities (target ▸ Signing & Capabilities)

- **Push Notifications**
- **Background Modes** → check **Remote notifications** (and **Voice over IP**
  if you later wire CallKit VoIP pushes).

## 5. Info.plist

No extra key is required for FCM. (Unrelated, for the chat's "Save Image" menu
you still need `NSPhotoLibraryAddUsageDescription`.)

## How it works once set up

- On sign-in, `PushManager.onSignIn(token:)` requests notification permission,
  registers for remote notifications, and POSTs the FCM token to
  `POST /fcm/register` (`{"token": …}`, Bearer-authed) — the exact endpoint
  Android uses, so the server stores it under the username.
- The server already sends pushes on new messages / incoming calls
  (`pushToUser` → `sendPush`). It now also attaches an `apns.alert` block so
  iOS displays a banner. E2E ciphertext / attachment markers are collapsed to
  friendly labels ("Sent you a message", "📷 Photo", "🎬 Video") server-side —
  the real decrypted preview would need a Notification Service Extension
  (`mutable-content: 1` is already set for that future step).
- On logout, the token is removed via `POST /fcm/unregister`.

## Server

No new deploy steps beyond the existing FCM setup
(`data/firebase-service-account.json` on the server). The push code changes are
already in `server/src/fcm.ts` (APNs alert block) and `server/src/index.ts`
(`/upload/video`, `/videos` static).
