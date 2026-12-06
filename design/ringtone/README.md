# Alline ringtone

A classic double ring on soft-mallet "duh" tones. One ring is four notes, low, higher, higher, then back to the first, 140 ms apart. It rings twice back to back, then there is a gap. The file is one 2.2 s cycle, and the phone loops it while the call rings.

## One cycle

| Time | What you hear |
|---|---|
| 0.00, 0.14, 0.28, 0.42 s | Ring 1: E♭4, G4, B♭4, E♭4 |
| 0.56, 0.70, 0.84, 0.98 s | Ring 2: the same four notes |
| 1.1–2.2 s | The notes ring out, then the gap. The loop starts again at 2.2 s. |

## The sound

| Layer | What it is | Level (RMS) |
|---|---|---|
| **Duh** | A soft-mallet tuned bar, the same kind of instrument as Telegram's call sound (analysed as a reference only). Mostly the fundamental; soft 2nd and 3rd harmonics; the bar's own 4× and 10× overtones fading within a fifth of a second; a 2.5 ms attack and a soft felt thump. | −20.3 dB |
| **Pad** | Two slightly detuned triangle waves per note, filtered soft, holding an E♭ chord with a ninth (E♭3, B♭3, G4, F5) under the rings | −33.0 dB |
| **Room** | A small room (Dragonfly Room Reverb, its diffuse tail only) | |

## Measured

- **Level:** −16 dB RMS, with a −3.3 dBFS peak.
- **The loop:** seamless, with no clicks.
- **On a phone speaker:** the band a phone reproduces (500 Hz–8 kHz) is about 8 dB below the full level, less than Telegram's call sound loses (12 dB).

## Tools: no AI, no samples

- **Csound** renders every layer.
- **Dragonfly Room Reverb** adds the room.

This version is mixed locally: uploads to ElevenLabs aren't available in this session.

```
python3 ringtone.py
```

- **The notes:** `RING` holds the four notes.
- **The timing:** `STEP` sets the spacing between notes, `RINGS` the start of each ring, and `CYCLE` the length including the gap.
- **The sounds:** the instruments are in `CSD`.

The earlier style sketches are in `styles/`.

## Using it in the app

None of the clients play this file yet. Each of them needs the ringtone to loop:

- **Android:** `CallScreen.kt` plays the system's default ringtone with `isLooping = true`. To use this one, add `out/ringtone.wav` to `app/src/main/res/raw/` and play it from its `android.resource://` URI with looping on.
- **iOS:** add `out/ringtone.wav` to the app bundle and set `ringtoneSound = "ringtone.wav"` on the `CXProviderConfiguration` in `CallManager.swift`. CallKit loops it.
- **Web:** `call.js` loops `/sounds/ringtone.wav`, so replacing `server/public/web/sounds/ringtone.wav` is enough.
