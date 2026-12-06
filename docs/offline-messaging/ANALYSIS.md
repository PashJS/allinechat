# Offline messaging: analysis

**Date:** 28 September 2026.
**Scope:** every line of the offline ("Nearby") messaging code, 2,866 lines:
- Android: `app/src/main/java/com/alline/chat/nearby/`
- iOS: `ios/AllineChat/Offline/` and `Views/OfflineMessagingSheet.swift`

**Method:** the code was read in full and checked on the Galaxy (one phone). No two-phone test was run. Findings that need two phones say so.

---

## What exists

| | Android | iOS |
|---|---|---|
| Entry point | Monitor icon at the top of **Chats** | **+** menu in any chat's composer |
| Routes | 4, picked by the user, one at a time: **Sound** (ultrasonic FSK), **Bluetooth** (Classic RFCOMM, paired phones only), **Wi-Fi Direct**, **Nearby** (Google Nearby Connections) | 2, running together: **MultipeerConnectivity** (Apple-only) and **BLE GATT** |
| Identity | None. Peers show as `Alline-4821` or the Bluetooth name. Received bubbles have no sender. | The sender's username, as a claim anyone can make |
| Encryption | Whatever the radio provides. Sound and Bluetooth: none worth counting. | MultipeerConnectivity: encrypted link, but not verified. BLE: plaintext. |
| Storage | In memory, per route. Lost when you switch route or close the screen. | In memory until the app quits |
| Connection to real chats | None | None; it opens from a chat but broadcasts to everyone connected |
| Windows / web | — | — |

---

## Findings, most severe first

### 1. There is no route between an iPhone and an Android phone

- **The two platforms share zero transports.** Android speaks FSK sound, RFCOMM, Wi-Fi Direct and Google Nearby Connections. iOS speaks MultipeerConnectivity and BLE GATT.
- **The BLE contract was written for Android and never built there.** `BluetoothTransport.swift` defines it (service `A11E0FF1-…`, inbox `A11E0FF2-…`, name `A11E0FF3-…`) with a note: *"ANDROID SIDE (not implemented here — this is the contract it must match)"*. No Android code implements it.
- **The iPhone UI claims it anyway.** It shows **"works with Android"** next to every BLE peer. That is a false claim to users today.

### 2. Sound mode carries about 7 bytes and can never show "Delivered"

`UltrasonicConfig` runs at 20 ms per bit (≈ 6 bytes/s). Each frame adds 10 bytes of header and trailer, plus a 160 ms sync tone.

| Message | Time on air |
|---|---|
| ACK | 1.76 s |
| "Here" (4 bytes) | 2.40 s |
| 7 bytes | 2.88 s |
| 8 bytes | 3.04 s |
| 120 characters, as the UI allows | 20.96 s |
| 180 bytes (the payload limit) | 30.56 s |

- **Long messages are cut off.** `UltrasonicTransmitter.play()` waits `min(duration + 60 ms, 3000 ms)`, then calls `stop()` and `release()`. Any frame longer than about 2.9 s is cut off mid-frame, fails its CRC, and is silently dropped by the receiver. Suppose the audio kept playing after `release()`: the next retry starts 0.7 s later, on top of it, and the result is the same. **In practice only messages of roughly ≤ 7 bytes (≤ 12 at best) can arrive.** "Where are you?" is 14 bytes.
- **Delivery confirmation can't complete.** The sender waits `ACK_WAIT_MS = 700 ms` for an acknowledgement, but the ACK itself takes 1.76 s to play. It can never finish inside the window. The next retry starts while the ACK is still playing, on the same frequencies, so the ACK is lost. The best any message can reach is **"Sent"**, never **"Delivered ✓✓"**. The Galaxy shows exactly this: four attempts, then "Sent".
- **Non-Latin text is truncated.** The composer allows 120 *characters*, but the packet caps at 180 *bytes* and truncates by bytes. Armenian and Russian (2 bytes per letter) and emoji (4 bytes) are cut, possibly mid-character. The sender's bubble shows the full text, so the sender never learns the receiver got less.
- **The modem design itself is sound.** It uses continuous-phase FSK at 18.4/19.6 kHz, a preamble lock, a START gate, a bounded length and CRC32 before decode. Only the timing constants are wrong.
- *Needs two phones to confirm.* Send "Hi", then "Where are you?". Expected: the first arrives, the second never does, and both end at "Sent".

### 3. Nothing is end-to-end encrypted or tied to an Alline identity

The online app has E2E3, safety codes and key transparency. The offline route has none of it.

- **Sound:** plaintext audio. Any phone with a microphone in the room can decode it with this same code.
- **iOS BLE:**
  - The messages are plaintext JSON that any BLE sniffer can read.
  - Anyone can write into the inbox characteristic with any `sender`.
  - The sheet draws a message as **yours** when `sender` equals your username (`OfflineMessagingSheet.offlineRow`). A stranger nearby can therefore put words in your mouth on your own screen.
- **Nearby (Android) and MultipeerConnectivity (iOS):** the link is encrypted, but every peer is auto-accepted. The Nearby code ignores `authenticationDigits`, and iOS uses `securityIdentity: nil`. The encryption is real; nothing verifies who is at the other end.
- **Wi-Fi Direct:** it connects to `peers.deviceList.firstOrNull()`, meaning *any* Wi-Fi Direct device nearby. That could be a TV, a printer, or a stranger's phone.
- **Bluetooth:** `listenUsingInsecureRfcomm…` / `createInsecureRfcomm…`, which means no authentication.
- **The warnings differ by platform.** iOS says it plainly in orange: "Not end-to-end encrypted…". Android says nothing.

### 4. iOS broadcasts your username to everyone nearby, and keeps doing it

- `OfflineMesh.start(as: username)` advertises the username as the MultipeerConnectivity peer name and as the BLE local name.
- The sheet starts the mesh in `.task` and never stops it. After you open the sheet once, the phone keeps advertising your Alline username to every scanner in range until the app quits.

### 5. "Delivered ✓✓" doesn't mean delivered (Android)

- **Bluetooth and Wi-Fi Direct** set Delivered when the local socket write returns.
- **Nearby** sets it when `sendPayload` hands the bytes to Play Services.
- **Consequence:** none of the three hears back from the other phone, so a message can show ✓✓ while the other phone never shows it.

### 6. Messages disappear

- **Android:** each route keeps its own transcript. Tapping a different chip, or closing the screen, discards it. Evidence 2 shows the "Here" message gone after switching Sound → Nearby.
- **iOS:** messages last until the app quits.
- **Neither platform** stores anything, and nothing reaches the real conversation once you're back online.
- **Nothing is addressed.** A message goes to whoever happens to be connected.

### 7. Wi-Fi Direct and Bluetooth reach devices that aren't Alline

- **Wi-Fi Direct** dials the first P2P device in the list, as above. On many phones that pops a system invitation dialog on someone else's device.
- **Bluetooth** dials **every paired device** with the app's RFCOMM UUID: headphones, car, watch. Evidence 3 shows it sitting at "Connecting…".
- **Only one Bluetooth phone initiates,** chosen by comparing device names. Two phones with the same model name, e.g. two "Galaxy S24", both initiate, and each can end up keeping a different socket.

### 8. iOS BLE can't carry anything but short lines

- **Chunk size.** `send()` sizes chunks from `maximumWriteValueLength(for: .withResponse)`, which is 512. Longer values go out as *long writes*.
- **The receiver ignores offsets.** `peripheralManager(_:didReceiveWrite:)` treats every `CBATTRequest.value` as a whole chunk and ignores `offset`. Pieces of a long write are then parsed as separate, broken chunks, and the message is dropped.
- **The size budget is off.** It counts characters, not bytes. It also reserves 40 bytes for a header that is about 41–43.
- **Effect:** a message longer than about 40 characters is likely lost over BLE.
- **Why nobody noticed:** iPhone↔iPhone, MultipeerConnectivity delivers the same message, and duplicates are dropped by id.
- *Needs two iPhones with MultipeerConnectivity off to confirm.*

### 9. Errors are raw, and some appear before you've been asked

- **Microphone:** "Couldn't open the microphone." shows behind the microphone permission prompt (evidence 1). The route starts before permission is requested.
- **Nearby:** "Couldn't discover: 8029: MISSING_PERMISSION_NEARBY_WIFI_DEVICES" (evidence 2).

### 10. Smaller things

- **Android entry icon:** a desktop monitor, which reads as "linked devices", not "message without internet".
- **Foreground only:** nothing is received with the screen closed.
- **iOS route label:** it calls MultipeerConnectivity "Wi-Fi Direct". It is Apple's AWDL plus Bluetooth.
- **iOS peer keys:** peers are keyed by display name, so two phones called "iPhone" collide.
- **Stale comments:**
  - `UltrasonicConfig` says sound is "ONLY used to bootstrap discovery … the real secure connection is established over a proper transport afterwards". It carries the message itself.
  - `FrequencyCalibrator` and `NearbyPairingManager`, both referenced there, don't exist.

---

## What does work, by design

- **Android ↔ Android over Nearby (Google Nearby Connections).**
  - Automatic discovery.
  - An encrypted link, though the peer isn't verified.
  - Reliable, ordered payloads.
  - Reconnects on its own.
  - It is the dependable route today.
- **iPhone ↔ iPhone over MultipeerConnectivity:** automatic invite and accept, with encryption required.
- **Sound, for a word or two:** "Hi", "Here", "On it".
- **iOS de-duplicates by message id** when both routes deliver the same message.

---

## Fix plan, in order

1. **Sound timing:**
   - Wait the real play duration, not 3 s. Better: use `MODE_STATIC` plus a marker.
   - Derive the ACK wait from ACK airtime plus a margin (≈ 2.2 s).
   - Limit the composer by UTF-8 bytes and truncate on a character boundary.
   - Then test on two phones.
2. **Honest delivery:** mark Delivered only on an ACK from the other phone. Add it to `SocketLink` and to the Nearby payload.
3. **One route for iPhone ↔ Android:**
   - Implement the BLE GATT contract on Android, both peripheral and central.
   - On iOS, handle long-write offsets and budget chunks in bytes.
   - Until both are done, remove "works with Android" from the iPhone sheet.
4. **Real end-to-end encryption offline:**
   - Seal each message with the E2E3 identity keys the phones already have, verified against the contacts' cached, key-transparency-checked keys.
   - Show the sender's name only when that check passes; otherwise show "Unverified device".
   - This also lets a message go to one person instead of everyone in range.
5. **Privacy:**
   - Advertise a random, rotating ID, never the username.
   - Stop the iOS mesh when the sheet closes.
6. **Keep the messages:**
   - Persist them.
   - Show them in the real conversation, marked "sent offline".
   - Keep the transcript when switching routes.
7. **Simplify Android to one Nearby mode that picks the route itself,** as iOS already does:
   - Drop the Wi-Fi Direct first-peer logic, or filter it with service discovery.
   - Replace Classic RFCOMM with BLE GATT, the same as point 3.
8. **UX:**
   - A clearer entry icon.
   - Friendly errors, shown only after permissions have been asked for.

## Evidence (Galaxy S24, 28 Sep 2026)

- `evidence-1-mic-error-before-permission.png`: the microphone error shows behind the permission prompt.
- `evidence-2-raw-error-transcript-wiped.png`: the raw 8029 error, and the "Here" message gone after switching route.
- `evidence-3-bluetooth-dials-paired-devices.png`: "Connecting…" with no second phone anywhere, i.e. it is dialing the Galaxy's paired accessories.
