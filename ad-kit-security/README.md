# Alline Security: ad production kit

A kit for a **42.7-second vertical explainer**, "Not even we can read them". It shows
how Alline Chat's end-to-end encryption actually works, in six numbered steps,
with no voiceover:

1. **Keys**: every device makes its own; the private key never leaves it.
2. **Message key**: every message gets a brand-new AES-256-GCM key.
3. **Sealed**: that key is sealed for each approved device (RSA-OAEP).
4. **Server**: we store it and can't open it. If the database leaked, the
   body is still ciphertext (and the film admits the metadata isn't).
5. **New devices**: a stolen password isn't enough; you approve by matching
   a code.
6. **Maximum**: optional, two ciphers, and message length hidden.

> *Your messages are yours. Not even we can read them.*

A deliberately different style from the other two kits: one continuous 3D
camera shot through a dark space, with wireframe devices and a server, keys and
envelopes travelling on light paths, JetBrains Mono tags, decrypting titles,
and a dark electronic score.

## Read in this order

| File | What it is |
|---|---|
| `06-CLAIMS.md` | **Every claim, with the code that proves it**, and the limits that must stay honest. First |
| `01-BRIEF.md` | Subject, audience, tone, how it differs from the other spots |
| `02-SCRIPT.md` | Sections, exact strings, and the cue sheet |
| `03-VISUAL-SYSTEM.md` | Frame, colour, type and motion rules |
| `04-SOUND.md` | The score and sound design |
| `05-PROMPTS.md` | The prompts the film is built from: research, production, scene, score, review, caption |

## Box

```
assets/fonts/     Inter, JetBrains Mono (OFL, licence included)
assets/logo/      Wordmark, app icon
production/       The code that makes the film, and out/ with the renders
```
