# Ringtone style sketches

Four short sketches in different styles, to choose one by ear before polishing it into the Alline ringtone. Each is an 8 s loop that keeps ringing, with no fade-out. All four are levelled to the same loudness (−19 dB RMS) so they compare fairly; the chosen one will be made louder.

| # | Style | What you hear | Rings |
|---|---|---|---|
| 1 | **Classic** | The telephone ring, refined: two quick bursts ("brring, brring") and a pause. Each burst is a clapper alternating between two warm bells, tuned to B♭4 and D5, 32 strikes a second. | Every 2 s |
| 2 | **Keys** | A Rhodes-style electric piano: the signature opening (F4, B♭4, E♭5 resolving to D5) over a B♭ chord, then over G minor 7 | Every 4 s |
| 3 | **Guitar** | A nylon-string guitar: a strummed chord, then the same opening picked on top (in A: E4, A4, D5 resolving to C♯5), over A, then F♯ minor 7 | Every 4 s |
| 4 | **Pulse** | Clean digital tones: the opening played fast, twice ("da-da-da-daa, da-da-da-daa"), with a soft octave below and a short echo | Every 2 s |

## Files

| File | What it is |
|---|---|
| `out/all-styles.wav` | All four in a row, 1.2 s apart: classic, keys, guitar, pulse |
| `out/01-classic.wav` … `out/04-pulse.wav` | Each sketch on its own, as an 8 s loop |

## How they are made

No AI.

- **Classic and pulse:** synthesised in Csound.
- **Keys and guitar:** recorded samples from the MuseScore General SoundFont (MIT licence): Tine Electric Piano and Nylon String Guitar. FluidSynth plays them from MIDI.
- **The room:** Dragonfly Room Reverb, its diffuse tail only.

```
python3 styles.py
```

Needs the same tools as `../ringtone.py`, plus `fluidsynth`, `musescore-general-soundfont-lossless` and `mido`. The notes and timing of each style are in its function in `styles.py`.
