# Script and cue sheet (42.7 s, 9:16)

There's no voiceover. The **titles** are the script. The picture is **one
continuous camera move** through a 3D space, and small tags attached to the
objects carry the technical detail (the *Detail* column). See
`03-VISUAL-SYSTEM.md`.

Tempo is **90 BPM**: a beat is 0.667 s and a bar is 2.667 s. Each beat of the
story is two bars, and the camera whips to the next one on the downbeat.

| # | Time | Beat | Title | Tags on the objects | What the camera sees |
|---|---|---|---|---|---|
| 0 | 0:00–0:05.3 | — | **This is your message.** → **This is what our server sees.** | — | A blue bubble: *Meeting moved to Thursday.* At 0:02 its text **scrambles into the real envelope**: `[E2E2]9pQ2vLm4Tz8fRk1X…` |
| 1 | 0:05.3–0:10.7 | `01 — KEYS` | **Every device makes its own keys.** | `RSA-2048 · generated on the device` | A phone outline. A key pair forms inside it. The **public key** rises to the server. The **private key** stays, and a mono tag reads `never leaves this device` |
| 2 | 0:10.7–0:16.0 | `02 — MESSAGE KEY` | **Every message gets a brand-new key.** | `AES-256-GCM · used once` | A fresh key with rolling hex seals the message into ciphertext. A second message gets a different key |
| 3 | 0:16.0–0:21.3 | `03 — SEALED` | **Sealed for each approved device.** | `RSA-OAEP · one copy per device` | The key splits into three sealed copies, one each for *her phone*, *her laptop* and *your phone*. The wrap map types out underneath |
| 4 | 0:21.3–0:26.7 | `04 — SERVER` | **We store it. We can't open it.** | `no master key · no copy of yours` | The envelope drops into a server rack. Then **IF OUR DATABASE LEAKED**: `from`, `to` and `sent` are readable, and `body` stays ciphertext |
| 5 | 0:26.7–0:32.0 | `05 — NEW DEVICES` | **A stolen password isn't enough.** | `new devices wait for your approval` | Your phone: *New device wants to join · Web browser · 418 209*. The new device shows *418 209*. **Approve.** Then: `old messages stay sealed to it` |
| 6 | 0:32.0–0:37.3 | `06 — MAXIMUM` | **Want more? Two ciphers.** | `ChaCha20-Poly1305 inside AES-256-GCM · length hidden` | The message is wrapped twice, one frame inside the other. Then *"ok"* and a long paragraph are padded to the **same size**. A tag reads `Settings → Security · optional` |
| 7 | 0:37.3–0:40.0 | — | **Your messages are yours.** / **Not even we can read them.** | — | The camera pulls far back: every device and the server become one network of light, then fade. The music drops out under the second line |
| 8 | 0:40.0–0:42.7 | — | Wordmark | `End-to-end encrypted. By default.` | The Alline wordmark, one sweep |

## Exact strings

- Message: `Meeting moved to Thursday.` Second message: `See you there.`
- Envelope (a real `[E2E2]` shape, random content):
  `[E2E2]9pQ2vLm4Tz8fRk1XbN7wYc0aHj5sEuD3gI6oKpZtVrQ=|Ht7Yq2Wb9Lx4Nc1v|eyJkZXYtYTF…`
- Wrap map:
  ```
  { "dev-a1f39c": "rjnfu874e8BRfbiw…",   // her phone
    "dev-77b204": "Qk9tZXNzYWdlS2V5…",   // her laptop
    "dev-c05e81": "M2hlcldyYXBwZWRL…" }  // your phone
  ```
- Leak panel: `from : jordan` / `to : casey` / `sent : 2026-07-30 14:02` / `body : [E2E2]9pQ2vLm4…` with an `unreadable` tag.
- Approval: `New device wants to join` · `Web browser` · `418 209`; the new
  device reads `Approve this device` · `418 209`.

## Cue sheet (t in seconds)

| t | Event | Sound |
|---|---|---|
| 0.00 | Your phone, close, with the chat already on screen | low drone, air |
| 0.33 | "This is your message." decrypts in | data blips |
| 2.00 | Bubble text scrambles into the envelope (0.8 s) | glitch burst |
| 2.67 | "This is what our server sees." | sub hit |
| 5.33 | **Whip** back to a wide shot of the phone in the space | impact, whip |
| 6.00 | Key pair forms | FM bell |
| 7.33 | Public key travels up to the server | rising tone |
| 8.67 | `never leaves this device` tag | tick |
| 10.67 | **Whip** to 02 | impact, whip, and 16th-note ticks start |
| 11.33 | Key spawns (hex rolling), message scrambles | glitch |
| 13.33 | Second message, a different key | glitch, bell |
| 16.00 | **Whip** to 03 | impact, whip |
| 16.67–18.0 | Key splits into three sealed copies | three bells (D, F, A) |
| 18.67 | Wrap map types out | blips |
| 21.33 | **Whip** to 04 | impact, whip |
| 22.00 | Envelope into the rack | low thud |
| 23.33 | Leak panel appears, body scrambles | glitch |
| 26.67 | **Whip** to 05 | impact, whip |
| 27.33 | Approval dialog on your phone | soft ping |
| 28.67 | New device shows the same code | ping (a fifth up) |
| 30.00 | **Approve** pressed | confirm tone |
| 30.67 | `old messages stay sealed to it` | tick |
| 32.00 | **Whip** to 06 | impact, whip |
| 32.67 | Inner layer (ChaCha20) forms | bell |
| 33.33 | Outer layer (AES) forms | bell, a fifth up |
| 34.67 | "ok" and the paragraph pad to equal size | glitch |
| 37.33 | "Your messages are yours." | the music thins |
| 38.67 | "Not even we can read them." | **silence** |
| 40.00 | Wordmark | a single low hit and bell, long tail |
| 42.67 | End | — |
