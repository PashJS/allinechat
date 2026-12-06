# Claims: what this film may say about security

**Read this before anything else.** A security ad that overstates is worse than
no ad: the audience it's aimed at checks. Every line below was checked on 29
September 2026 against the code, not against marketing copy:

| Source | What it proves |
|---|---|
| `app/.../E2EEncrypt.kt` | Envelope formats `[E2E2]` and `[E2E3]`, AES-256-GCM, RSA-2048 OAEP, per-device wrap map, the 6-digit code, ChaCha20-Poly1305 cascade, length buckets |
| `app/.../E2EEncrypt.kt` (`CryptoKeyStore`) | Keys generated on the device, in the Android Keystore |
| `server/public/web/e2e.js` | The web client uses the same scheme, keys generated in the browser |
| `app/.../DeviceScreens.kt`, `DeviceTrustState.kt` | New devices are *pending* until approved from a trusted device, with a matching code |
| `server/dist/index.js` | Challenge signing, and a revoked device needs the account password (with lockout) to come back |
| `app/.../SecretChat.kt`, `ChatScreen.kt` | Secret chats: maximum envelope, screenshots blocked, biometric gate |
| `app/.../MaxEncryptionDialog.kt`, `SecuritySettings.kt` | Maximum encryption: password plus biometrics to change, one device only |
| `server/public/web/security.html` | The public security page, including its honest limits |

---

## ✅ True today: say it

| Line | Why |
|---|---|
| "Messages are end-to-end encrypted, by default." | Every text message is sealed on the device (`encryptForDevices`). |
| "Every device makes its own keys." | An RSA-2048 key pair is generated on the device (Android Keystore; the browser on web). |
| "The private key never leaves the device." | Only the public key is uploaded. There is no copy on the server and no backup of it. |
| "Every message gets a brand-new key." | A fresh random AES-256-GCM key and IV per message. |
| "Sealed for each approved device." | The message key is wrapped with RSA-OAEP once per trusted device, recipient's and sender's. |
| "We store it. We can't open it." / "We don't hold the keys." / "No master key." | The server receives the envelope and the per-device wraps, and nothing that opens them. |
| "A stolen password isn't enough." | A new sign-in is a new, *pending* device. It can't decrypt anything until a trusted device approves it. |
| "Match the 6-digit code." | The code is a SHA-256 of the new device's public key, shown on both screens. |
| "Old messages stay sealed to it." | Past messages were never wrapped for its key. Approval grants access going forward only. |
| "Maximum encryption: two ciphers, length hidden." | ChaCha20-Poly1305 inside AES-256-GCM, plaintext padded to fixed sizes (1, 4, 16, 64 or 256 KB). |

## ⚠️ Say it exactly like this

| Topic | Rule |
|---|---|
| **Maximum encryption** | It's **optional**: Settings → Security. It needs Android 9 or later and **limits the account to one device**. If you name it, show the setting; never imply it's the default. |
| **The database-leak picture** | Show the metadata **readable**: `from`, `to`, `sent`. Only the body is sealed. That's the truth, and it's what the security page says. |
| **"Every device"** | Fine as a general statement. Don't list iOS or Windows as available. |
| **Secret chats** | Only if shown with their real behaviour: the other person has to accept, then maximum envelope, no screenshots, biometrics to open. |

## ❌ Never say, show or imply

| Don't | Why |
|---|---|
| Photos, voice messages, videos or files are end-to-end encrypted | They're encrypted **at rest on the server with the server's key**, and images are scanned for abuse. That's not E2E. The film shows text messages only. |
| Calls are end-to-end encrypted | Not verified for this film. Leave calls out. |
| "Metadata-free" or "anonymous", or hiding who you talk to | The server knows who, to whom and when. |
| "Unhackable", "military-grade", "100% secure", "impossible to break" | Absolute claims, and false for any system. A compromised phone is compromised. |
| "We can recover your messages" | The opposite is true: lose every device and your history is gone. |
| "A token alone can't do anything" | The device-proof step for sensitive actions is still being phased in (`PROOF_HEADER_ENFORCE`). |
| A padlock icon standing in for the explanation | The film explains the mechanism. Don't decorate it with a generic lock. |
| Hackers in hoodies, skulls, red-alert sirens | Fear is not the pitch. The mechanism is. |

---

## Platform rules (TikTok)

No URL, no "download", no status bar or OS dialogs (the approval dialog is the
app's own UI), no flashing faster than 3 Hz (the camera whips
blur, they don't flash), original synthesised audio, and **Content
disclosure → Your brand** on when posting.
