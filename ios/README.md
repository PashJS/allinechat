# AllineChat — iOS

Native SwiftUI port of the Android Alline Chat app. Targets iOS 26+ so
we can use Apple's first-party Liquid Glass APIs (`.glassEffect`,
`.buttonStyle(.glass)`, `GlassEffectContainer`, `tabBarMinimizeBehavior`)
instead of faking glass with manual blurs.

## Scope so far

Part 1 — login + minimal home (done):
- App entry, observable session, Keychain-backed token restore.
- `/login` + `/register` against the same `https://allinechat.com`
  backend the Android app uses.
- Multi-step liquid-glass login flow with haptics + error surfacing.

Part 2 — chatting + contacts (done):
- Chats tab: native `List` with `.searchable`, pull-to-refresh,
  swipe-to-delete, opens `NewChatSheet` from a `+` toolbar button.
- ChatView: native message bubbles, optimistic local send, text
  composer with auto-grow + keyboard avoidance, typing indicator,
  context menu for copy.
- Real-time delivery over `socket.io-client-swift` with an HTTP
  fallback when the socket is down.
- Contacts tab: saved Alline contacts (UserDefaults) + the device
  address book (Contacts framework). Swipe a saved contact left to
  edit / remove, or right to push them out to the iOS Contacts app
  so they appear in Phone / Messages.
- Settings tab: messaging preferences + sign-out.
- Save-contact sheet inside ChatView's `…` menu, plus per-row
  save-from-device-contact sheet inside ContactsView.

Part 3 — bubble visuals + image sending (done):
- Chat bubbles now use the **same iMessage-style tail** the Android
  app uses (direct port of `IMessageTailShape`). Tail only shows on
  the last bubble of a same-sender group; back-to-back messages stay
  clean.
- Chat screen background matches Android: a plain surface (soft
  top-to-bottom wash in light, black in dark). The tiled doodle
  wallpaper that used to be here was Telegram's artwork and has been
  removed from every client.
- Composer now has a **`+` button → native `PhotosPicker`** for
  attaching photos. Picked images get a preview sheet where the user
  can add a caption before sending.
- Images upload to `POST /upload/image` (same as Android) and the
  message is sent with the `[IMAGE]<url>|<w>x<h>|<caption>` payload,
  so an Alline conversation between iOS and Android round-trips
  identically.
- Incoming `[IMAGE]` / `[VIDEO]` / `[VOICE]` messages parse via a
  `MessageAttachment` enum; `[IMAGE]` renders inline with
  `AsyncImage`, the others fall back to a placeholder until later
  parts wire their players.

Not here yet (future parts): voice / video attachments, WebRTC
calling, push notifications / device registration, presence, block
list, message reply / edit, end-to-end encryption key store.

## Xcode setup (one-time)

You'll do this on the Mac. Exact recipe:

1. **Xcode** → File → New → Project → **iOS App**.
   - Product name: `AllineChat`
   - Interface: SwiftUI, Language: Swift, Storage: None
   - Bundle identifier: `com.alline.chat` (or anything you control)
2. Delete Xcode's generated `AllineChatApp.swift` and `ContentView.swift`.
3. Drag the entire `ios/AllineChat/` folder from this repo into the
   project navigator. **Create groups**, target ✓ `AllineChat`.
4. Target → **General**:
   - Minimum Deployments: **iOS 26.0**
   - Display Name: `Alline Chat`
5. Target → **Signing & Capabilities**:
   - Add your team
   - (No special capability needed for this part — Keychain works
     out of the box; Contacts uses a usage description, see step 7.)
6. Target → **Package Dependencies** → add the live-messaging library:
   - URL: `https://github.com/socketio/socket.io-client-swift`
   - Dependency rule: **Up to Next Major** from `16.1.0`
   - Add both `SocketIO` and `Starscream` products to the
     `AllineChat` target.
7. Target → **Info** → add the privacy usage strings so the OS will
   actually grant the relevant permissions:
   - **Privacy - Contacts Usage Description** (`NSContactsUsageDescription`)
     - `Alline shows your address book here so you can save Alline
       friends as iOS contacts and find them later.`
   - **Privacy - Photo Library Usage Description** (`NSPhotoLibraryUsageDescription`)
     - `Alline needs access to your photos so you can send images in chats.`
   - **Privacy - Camera Usage Description** (`NSCameraUsageDescription`)
     - `Alline uses the camera to send photos in chats.` *(not used yet,
       safe to add now so a future part doesn't crash)*
8. (Removed.) There is no wallpaper asset to import — `ChatBackground.swift`
   draws a plain surface. Do not re-add the old `late_night_delight` /
   `animals` tiles: that artwork is Telegram's.
9. Build & run on an iOS 26 simulator or device.

## E2E3 (forward-secret encryption) + security codes

New files, all in `AllineChat/Crypto/` (picked up automatically if the
project uses a synchronized folder; otherwise add them to the target):

- `E2E3Protocol.swift` — the protocol (X3DH + Double Ratchet, P-256,
  CryptoKit only), a port of `server/src/e2e3.ts`.
- `E2E3Session.swift` — keys (identity in the **Secure Enclave**), sealed
  storage, publishing, sessions. Hooked into `CryptoSession`.
- `SecurityCodeView.swift` — the 30-digit security code (profile →
  Security code), QR + VisionKit scanner. Uses the camera: keep
  `NSCameraUsageDescription` set.

Tests (one-time: File → New → Target → **Unit Testing Bundle**, name
`AllineChatTests`, target to be tested `AllineChat`; then add
`ios/AllineChatTests/E2E3Tests.swift` to it). Run on a simulator from the
repo checkout — the tests read the shared vectors from `server/src/`:

    ⌘U  (or: xcodebuild test -scheme AllineChat -destination 'platform=iOS Simulator,name=iPhone 17')

Then confirm the web reference can read what iOS wrote:

    node tools/verify-android-e2e3.js ios/build/e2e3-ios-out.json

## File layout

```
ios/
  README.md                           (this file)
  AllineChat/
    AllineChatApp.swift               @main entry + RootView router
    AppState.swift                    Observable session state
    Models/
      User.swift                      User + AuthResponse
      ChatModels.swift                ChatPreview + Message + SavedContact
      MessageAttachment.swift         parses [IMAGE]/[VIDEO]/[VOICE] payloads
    Networking/
      NetworkAPI.swift                async wrapper around /login + /register
      ChatAPI.swift                   extends NetworkAPI with chat endpoints
      UploadAPI.swift                 uploadImage → POST /upload/image
      AuthStorage.swift               Keychain + UserDefaults persistence
      SocketClient.swift              Wraps socket.io-client-swift
      ContactsService.swift           UserDefaults-backed saved contacts +
                                      iOS Contacts framework integration
    LiquidGlass/
      LiquidGlassStyles.swift         glass button styles, text field,
                                      animated login background, Haptics
    Resources/
    Views/
      LiquidChatLogo.swift            chat-bubble logo
      LoginView.swift                 multi-step liquid-glass auth flow
      HomeView.swift                  floating glass TabView
      ChatsListView.swift             Chats tab (native List)
      ChatView.swift                  message thread + composer + PhotosPicker
      ChatBubbleStyle.swift           iMessage-style tail bubble (Android port)
      ChatBackground.swift            tiled SVG wallpaper
      NewChatSheet.swift              search Alline directory
      ContactsView.swift              saved + device contacts
```

## Backend contract

iOS uses the same endpoints as Android:

| Method | Path                                  | Body / Query                                         | Used by                  |
|--------|---------------------------------------|------------------------------------------------------|--------------------------|
| POST   | `/login`                              | `{email, password}`                                  | LoginView                |
| POST   | `/register`                           | `{username, email, phoneNumber, password}`           | LoginView                |
| POST   | `/logout`                             | `Authorization: Bearer <token>`                      | Settings sign-out        |
| GET    | `/chats?username=`                    | —                                                    | ChatsListView            |
| GET    | `/messages?user1=&user2=`             | —                                                    | ChatView, polling        |
| GET    | `/users`                              | —                                                    | NewChatSheet directory   |
| GET    | `/search?username=`                   | —                                                    | NewChatSheet search box  |
| POST   | `/chats/accept`                       | `{chatId}`                                           | (wired for future)       |
| POST   | `/chats/delete`                       | `{chatId, alsoForPeer}`                              | ChatsListView swipe      |
| POST   | `/messages`                           | `{sender, recipient, text}`                          | ChatView HTTP fallback   |

Real-time over Socket.IO (`https://allinechat.com`, query params
`userId=&username=`, header `Authorization: Bearer <token>`):

| Direction | Event           | Payload                                |
|-----------|-----------------|----------------------------------------|
| emit      | `send_message`  | `{sender, recipient, text}`            |
| emit      | `typing`        | `{sender, recipient}`                  |
| emit      | `stop_typing`   | `{sender, recipient}`                  |
| emit      | `mark_read`     | `{peer}`                               |
| on        | `new_message`   | server `Message` JSON                  |
| on        | `typing`        | `{sender}`                             |
| on        | `stop_typing`   | `{sender}`                             |
| on        | `message_read`  | `{peer, at}`                           |

All Liquid Glass surfaces use the system material via `.glassEffect`
— no manual blur / overlay stacks. Refraction, blur, tint and
luminance handling all come from the system.

## Next part

Part 3 will add voice / image / video attachments + presence +
block list. Run this on the simulator, sign in to your existing
account, and tell me what you see.
