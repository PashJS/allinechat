# Alline signature tone

The sound of a message arriving from someone who matters. 6 s: four low, warm notes rise and resolve, then the sound blooms and fades, with a glass shimmer sparkling around it.


## The gesture

| Time | What happens |
|---|---|
| 0.00 s | F3, the first tone: soft, but present at once |
| 0.26 s | B♭3, up a fourth |
| 0.52 s | E♭4, up another fourth, a held tension note |
| 1.10 s | D4: the E♭ lets go as the D lands half a step below. This is the resolution, onto an open B♭ chord. |
| 1.1–2.5 s | The bloom: the bell rings on, a halo of the home chord swells in, and the shimmer clusters around it |
| 2.5–6.0 s | It thins out and fades to silence |

The melody climbs in fourths rather than stepping up a scale, then settles by a half step. That rise and release is the signature. Each note sits slightly further right in the stereo image, so the phrase drifts gently from left to right as it rises.

## The sound

| Layer | What it is | Level (RMS) |
|---|---|---|
| **Bell** | A deep, warm, rounded digital bell, an octave lower than the first version. A pure fundamental with full 2nd, 3rd and 4th harmonics, which give it body and let a phone's small speaker carry the low notes. A brief inharmonic glint (4.18×, 5.43×) on each strike, and a 4 ms raised-cosine attack, clean with no click. | −21.6 dB |
| **Glass** | A soft glass-like tone an octave above each note: a sine with a faint 2.76× partial | −29.6 dB |
| **Shimmer** | 14 delicate high glass tones on the notes of the home chord (F5 to F6). One follows each melody note, then a cluster forms around the resolution and thins out as it fades. They are scattered left and right. | −39.3 dB |
| **Atmosphere** | A halo of the home chord (B♭3, F4, B♭4) that swells in after the resolution and drifts slowly in the stereo field; a breath of band-passed air; a quiet sympathetic resonance tuned to B♭ | −32.0 dB |
| **Room** | A small room (Dragonfly Room Reverb, 1.2 s, its diffuse tail only) | −37.4 dB |

There are no vocals, drums, sub-bass, beeps or effects. The room uses only its diffuse tail: discrete early reflections interfere with sustained tones and pull the stereo image to one side.

## Measured

| | |
|---|---|
| Length | 6.0 s, fading to silence over the last 1.6 s |
| Peak | −2 dBFS |
| Notes | 174, 233, 311 and 294 Hz, each within a hertz of F3, B♭3, E♭4 and D4 |
| Attacks (10–90%) | 4–6 ms |
| Clicks | none: the highest short-term level above 8 kHz is 60 dB below the main sound |
| Room | 17 dB below the dry sound |
| Stereo | a gentle drift of about ±1 dB; side/mid −20 dB, so it is safe in mono |
| Level over time | −11 dB as it rises, −10 dB at the resolution, −23 dB at 2 s, −33 dB at 4 s, then silence |

On a phone speaker the deepest part of the sound is lost. The phone band (500 Hz–8 kHz) is about 6.5 dB below the full-band level. The harmonics, the glass and the shimmer are what the phone plays, and the ear still hears the low pitch from them.

## Tools: no AI, no samples

| Tool | What it does here |
|---|---|
| **Csound** | Synthesises every layer: additive partials with `poscil`, exponential decays and raised-cosine attacks |
| **Dragonfly Room Reverb** | The room (VST3, hosted by Spotify's Pedalboard), as a send with its own return stem |
| **ElevenLabs Composition** | The mixdown of the five stems. A mixdown costs no credits. |

The ElevenLabs flow is "Alline signature tone (deep, 6 s)":
https://elevenlabs.io/app/flows/8HrvjL3V09c4BbJMM9LU

## Files

| File | What it is |
|---|---|
| `out/signature.wav` | The tone, lossless (48 kHz, 16-bit stereo, 6.0 s). Use this one. |
| `out/preview.wav` | The tone twice, 1 s apart, to judge it repeated |
| `elevenlabs/signature.mp3` | The ElevenLabs Composition mixdown of the stems (64 kbps MP3). It matches the WAV to within MP3 encoding (42 dB down). |
| `stems/` | The five stems as uploaded to ElevenLabs |

## Remaking it

```
apt install csound dragonfly-reverb-vst3
pip install pedalboard
python3 signature.py
```

- **The melody:** `NOTES` holds each note's timing, pitch, level, stereo position and ring time.
- **The shimmer:** `SHIMMER` holds its tones' timing, pitch, level and position.
- **The other layers:** `GLASS` sets the glass level, `HALO` the halo chord, and `LENGTH` and `FADE` the length.
- **The sounds:** the Csound instruments are in `CSD`; the room settings are in `room()`.

## Using it in the app

- **Android:** copy `out/signature.wav` to `app/src/main/res/raw/notification.wav`. `Notifications.kt` already uses that file for the Messages channel when it exists. Android fixes a channel's sound when the channel is created, so existing installs hear it only after the channel is recreated.
- **iOS:** add it to the bundle and use it with `UNNotificationSound(named:)`. iOS needs WAV, AIFF or CAF, and notification sounds under 30 s.
- **Web:** `home.js` plays `/sounds/<name>.wav` for notifications. Add it to `server/public/web/sounds/`.
