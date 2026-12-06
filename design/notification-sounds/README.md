# Alline notification sounds

Six minimal notification sounds in the register premium messengers use: low, soft, nearly pure tones that ring out smoothly. No AI generated any of the audio:

- **The notes:** every note is synthesised in `synth.py`.
- **The mix:** ElevenLabs Composition, the timeline tool in ElevenLabs Flows, mixes each sound from its notes.

| Sound | For | What you hear | Notes | Length |
|---|---|---|---|---|
| message | New message (the default) | Two soft felt-mallet tones, rising a major third | B♭4 → D5 (466 → 587 Hz) | 1.6 s |
| mention | Mention or reply | Quicker and a touch brighter, rising a fifth | B♭4 → F5 | 1.5 s |
| group | Group chat message | Softer, falling a major third | D5 → B♭4 | 1.5 s |
| reminder | Event reminder | A calm rising arpeggio | B♭4 → D5 → F5 | 2.0 s |
| sent | Message sent (in app) | A small, dry, muted tick | — | 0.15 s |
| pop | Received while the chat is open | A soft round drop, falling from 640 to 380 Hz | — | 0.18 s |

## What "premium" means here, measured

We measured Telegram's sounds as a reference. They were analysed only; none of their audio is in this repo.

| | Telegram notification | Alline (this set) | Alline, previous attempt |
|---|---|---|---|
| Register | G4 and C5 (392, 523 Hz) | B♭4 to F5 (466–698 Hz) | A♭5 to A♭6 (830–1660 Hz) |
| Brightness (spectral centroid) | 457–552 Hz | 548–637 Hz | 1200–2000 Hz |
| Overtones | none above −55 dB | a faint 2nd harmonic at −23 to −29 dB, which fades in 0.1 s | FM bloom plus a crystal partial |
| Decay to −40 dB | 1.2–1.6 s | 1.4–1.9 s | 0.9 s, with a room |
| Space | dry, mono | dry, mono | stereo room |
| Peak | −6 to −11 dBFS | −5 to −7 dBFS | −1 dBFS |

The low register, the purity and the long, smooth decay are what make a sound feel calm and expensive rather than toy-like.

The call ringtone, a classic double ring on soft "duh" tones, is in `../ringtone/`; the signature message tone is in `../signature-tone/`.

Alline keeps its own identity:

- **Intervals:** a rising major third for message, a rising fifth for mention, a falling third for group.
- **Key:** B♭.
- **Voice:** a slightly warmer felt-mallet tone.

## The voice

Each note in `synth.py` is built from four layers:

- **The tone:** a sine fundamental.
- **Pitch settle:** the note starts 7 cents sharp and settles in a few milliseconds, as a struck bar does.
- **Warmth:** a faint second harmonic that fades within about 0.1 s. It helps the note carry on small phone speakers.
- **The strike:** a soft low thump below 420 Hz, the felt of the mallet.

It decays at about 25 dB a second, with no reverb, identical on both channels. Everything below 90 Hz is filtered out.

## Files

| Folder | What's in it |
|---|---|
| `elevenlabs/<sound>.mp3` | The mixes rendered by ElevenLabs Composition (48 kHz MP3) |
| `out/<sound>.wav` | The same mix made locally, lossless (48 kHz, 16-bit). It matches the ElevenLabs file to within MP3 encoding: the difference is 57–63 dB down, or 45 dB for the tick. Use these in the app. |
| `out/preview.wav` | All six in a row |
| `stems/<sound>/` | The notes as uploaded to ElevenLabs |

## How ElevenLabs puts them together

The ElevenLabs flow is "Alline notification sounds (low pure tones)":
https://elevenlabs.io/app/flows/bKuTbhSXk9gf6KHqoVGL

1. `python3 synth.py` writes the stems. Each stem already carries its start time as leading silence and its level.
2. The stems are uploaded to ElevenLabs as audio assets. Each sound's stems feed one Composition node, one track per note.
3. Composition mixes them. A mixdown costs no credits.

To change a sound, edit its entry in `sounds()` in `synth.py`: the notes, timing, decay, warmth or level. Then run it, upload the new stems and run the Composition again.

## Using them in the app

- **Android, message notifications:** the Messages channel plays `app/src/main/res/raw/notification.wav` if the file exists (see `Notifications.kt`). Copy `out/message.wav` there. Android fixes a channel's sound when the channel is created, so existing installs hear it only after the channel is recreated, for example with a new channel version.
- **Android, in-app sounds:** `sent` and `pop` can go in `app/src/main/assets/sounds/` and play through SoundPool.
- **iOS:** add the WAVs to the bundle and use them with `UNNotificationSound(named:)`. iOS needs WAV, AIFF or CAF, not MP3.
