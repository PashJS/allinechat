# Prompts

The prompts this film is built from. They're written for the AI producing it
(Claude, in this repo) and reusable by any model with file access.

---

## A · Research: before a single frame

```text
You are writing a security ad for Alline Chat. Before writing any copy, read
the implementation, not the marketing:
  app/src/main/java/com/alline/chat/E2EEncrypt.kt   (formats, ciphers, keys)
  app/src/main/java/com/alline/chat/DeviceScreens.kt, DeviceTrustState.kt
  app/src/main/java/com/alline/chat/SecretChat.kt, MaxEncryptionDialog.kt,
    SecuritySettings.kt, SecurityCheckupScreen.kt, AppLock.kt
  server/public/web/e2e.js                            (the web client)
  server/dist/index.js  (search: devices/challenge, wasRevoked, MEDIA_ENC_KEY)
  server/public/web/security.html                     (the public page)
For every claim you want to make, name the function or line that makes it
true. Write down what is NOT end-to-end (media at rest uses a server key;
metadata is visible) and what is phased (PROOF_HEADER_ENFORCE). The result
is 06-CLAIMS.md. Nothing that isn't on its green list goes on screen.
```

## B · Master: produce the film

```text
Produce a 42.7-second 9:16 (1080×1920, 30 fps) explainer ad, "Because we
can't", from ad-kit-security/. Read 06-CLAIMS.md first, then 01-BRIEF,
02-SCRIPT, 03-VISUAL-SYSTEM, 04-SOUND.

Build it in code:
  production/scene.html     the film as a pure function of time, seek(t),
                            with the sound cue list exported as window.CUES
  production/render.js      headless Chromium → PNG frames → ffmpeg
  production/soundtrack.py  the score and sound design in numpy
  production/build.py       cues → soundtrack → frames (3 workers) → two-pass
                            H.264; --upload gives the grain-free TikTok cut
Reuse the offline kit's helpers (ffmpeg lookup, node env, encode_final).

Hard rules:
  • Only claims on 06-CLAIMS.md's green list, worded as there.
  • Show text messages only. Never a photo, voice note or call as "encrypted".
  • In the leak panel, from/to/sent are readable. Only the body is sealed.
  • No padlock-as-explanation, no hoodies, no alarms.
  • No status bar, no OS dialog, no URL, no "download".
  • No hard cuts: one continuous camera, whipping between beats.
  • Statements are left-aligned at x 72, and never overlap the schematic.
```

## C · Scene

```text
Write production/scene.html as ONE continuous 3D shot on a 1080×1920
<canvas>, not as sections of text over diagrams (that reads as a slide deck).

Engine: a pinhole camera (focal 1150 px) that projects world points; lines
clipped at the near plane; planar "cards" drawn through a local affine
transform (for phone screens, dialogs, envelopes and tags); fog by depth;
a quarter-size bloom layer that is blurred and added back; and motion blur
from a 180° shutter, sub-sampled 5–16 times when the camera moves fast.

World: your phone at the origin (a wireframe with depth, its screen rebuilt
from the app), the server far up and to the right, her phone and laptop far
left, a new device (a browser window) right of the phone, a perspective
floor grid, and about 500 drifting ciphertext glyphs.

Camera: a Catmull-Rom path through keyframes, with whips (0.8–1 s, eased)
landing on each story beat and slow pushes or orbits in between, plus a small
handheld drift. The story objects travel: the public key flies to the
server, the message key flies into the bubble, three sealed copies fly to
three devices, the envelope flies to the server, and a leaked-data sheet
slides out toward the camera.

Titles are HTML in the top third, with decrypt, rise and blur in, and blur
out. Technical detail goes on tags attached to the objects. Everything is a
pure function of t; the sound cues are exported as window.CUES.
```

## D · Score

```text
Write production/soundtrack.py following 04-SOUND.md: numpy at 48 kHz, no
samples. Voices: drone (detuned saws on D1/A1, a slow breathing lowpass),
sub pulse (a D1 sine heartbeat on beat 1 and 1.5 of every bar from 5.33 s),
ticks (16ths from 10.67 s), FM bell (2-op, ratio 3.5, decaying index),
data blips (square waves at random pentatonic pitches, crushed to 6 bits),
glitch, impact (a sub drop and a transient), reverse swell, confirm (A5→E6).
The events come from the scene's cue list. Hard silence (except reverb
tails) from 38.67 s to 40.0 s. Master to −14 LUFS and −1 dBTP, with a
highpass at 28 Hz.
```

## E · Self-review

```text
Render stills at the middle and the end of every section and at each
reveal. For each, check:
  1. Is the statement fully readable, left-aligned, and clear of the schematic?
  2. Is every algorithm name spelled exactly: AES-256-GCM, RSA-OAEP,
     RSA-2048, ChaCha20-Poly1305?
  3. Is anything outside the safe area: y < 150, key content below y 1440,
     x > 940 below y 900?
  4. Does any frame imply media or calls are E2E, or that metadata is hidden?
  5. At phone size, is there one clear focal point per frame?
Then check the film for motion: the decrypt reveals finish before each cut,
the glitch is exactly 2 frames, and the silence at 38.67 s is silent.
```

## F · Caption

```text
One serious line for TikTok, no URL, no emoji, 2–3 hashtags. Say what the
film proves, not an adjective.
```

> Alline Security. We can't read your messages. By design. #alline #privacy #encryption
