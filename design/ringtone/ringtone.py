"""Alline ringtone: a classic double ring on soft-mallet "duh" tones, at Telegram's pace.

  python3 ringtone.py

One ring is four notes, low, higher, higher, then back to the first:
E flat 4, G4, B flat 4, E flat 4, 140 ms apart. It plays twice back to back
(1.1 s), then there is a gap; the file is one 2.2 s cycle, and the phone
loops it while the call rings.

The "duh" is a soft-mallet tuned bar, the same kind of instrument as
Telegram's incoming-call sound, measured as a reference only: mostly the
fundamental, soft 2nd and 3rd harmonics, the bar's own 4x and 10x overtones
fading within a fifth of a second, a 2.5 ms attack and a soft felt thump.

Around it, so it never sounds empty: a quiet pad holding an E flat chord
under the rings.

No AI and no samples: Csound renders everything, and Dragonfly Room Reverb
(VST3, hosted by Spotify's Pedalboard) adds a small room. The tails wrap
to the start of the file, so the loop is seamless.

Writes out/ringtone.wav and out/preview.wav (the cycle three times).
"""
import os, shutil, subprocess, sys, tempfile
import numpy as np
import pedalboard
from pedalboard.io import AudioFile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.dont_write_bytecode = True  # keep __pycache__ out of the design folders
sys.path.insert(0, os.path.join(HERE, '..', 'signature-tone'))
import signature as sig  # noqa: E402  (write(), room(), hz())

SR = sig.SR
STEP = 0.14                        # seconds between the notes of a ring
RING = ['Eb4', 'G4', 'Bb4', 'Eb4']  # low, higher, higher, back to the first
RINGS = (0.0, 4 * STEP)            # the double ring, back to back
CYCLE = 2.2                        # seconds; the gap is what is left after the rings
RMS, CEILING = -16, -1             # dB, dBFS

CSD = """<CsoundSynthesizer>
<CsOptions>
-d -m0 -W -f -o {out}
</CsOptions>
<CsInstruments>
sr = {sr}
ksmps = 1
nchnls = 2
0dbfs = 1
seed 9

; the "duh": a soft-mallet tuned bar. p4 Hz, p5 level, p6 pan
; Mostly the fundamental; soft 2nd and 3rd harmonics, and the bar's own 4x and 10x
; overtones fading within a fifth of a second; a soft felt thump on the strike.
instr 1
  a1 poscil 1.000, p4
  a2 poscil 0.120, p4 * 2
  a3 poscil 0.045, p4 * 3
  a4 poscil 0.090, p4 * 3.99
  a10 poscil 0.008, p4 * 9.9
  ae1 expsega 1, 1.2, 0.001
  ae2 expsega 1, 0.5, 0.001
  ae3 expsega 1, 0.3, 0.001
  ae4 expsega 1, 0.18, 0.001
  ae10 expsega 1, 0.06, 0.001
  aatk linseg 0, 0.0025, 1, 1, 1
  anoise noise 1, 0
  athump butterlp anoise, 500
  athump = athump * expsega(1, 0.012, 0.001) * 0.06
  asig = ((a1 * ae1 + a2 * ae2 + a3 * ae3 + a4 * ae4 + a10 * ae10) * aatk + athump) * p5
  outs asig * sqrt(1 - p6), asig * sqrt(p6)
endin

; the pad: p4 Hz, p5 level, p6 pan
instr 2
  aenv linseg 0, 0.5, 1, p3 - 1.4, 0.7, 0.9, 0
  k1 lfo 3, 0.2 + p6 * 0.2
  a1 vco2 0.5, p4 * cent(-7 + k1), 12
  a2 vco2 0.5, p4 * cent(7 - k1), 12
  af butterlp a1 + a2, 1400
  asig = af * aenv * p5
  outs asig * sqrt(1 - p6), asig * sqrt(p6)
endin

</CsInstruments>
<CsScore>
{score}
</CsScore>
</CsoundSynthesizer>
"""


def csound(lines, length):
    with tempfile.TemporaryDirectory() as d:
        out, csd = os.path.join(d, 'out.wav'), os.path.join(d, 'r.csd')
        open(csd, 'w').write(CSD.format(out=out, sr=SR, score='\n'.join(lines)))
        subprocess.run(['csound', csd], check=True, capture_output=True)
        with AudioFile(out) as f:
            x = f.read(f.frames)
    n = int(length * SR)
    return np.pad(x, ((0, 0), (0, max(0, n - x.shape[1]))))[:, :n]


def score():
    duh, pad = [], []
    for t0 in RINGS:
        for i, note in enumerate(RING):
            level = (0.85, 0.9, 0.95, 1.0)[i]
            duh.append(f'i1 {t0 + i * STEP:.3f} 1.25 {sig.hz(note):.3f} {0.3 * level:.4f} {(0.44, 0.5, 0.56, 0.5)[i]}')
    for k, note in enumerate(('Eb3', 'Bb3', 'G4', 'F5')):  # E flat with a ninth on top
        pad.append(f'i2 0 1.7 {sig.hz(note):.3f} {(0.1, 0.08, 0.06, 0.03)[k]} {(0.5, 0.3, 0.7, 0.45)[k]}')
    return {'duh': duh, 'pad': pad}


def fold(x, n):
    """Wrap everything past the loop point to the start, so the loop is seamless."""
    out = x[:, :n].copy()
    for i in range(n, x.shape[1], n):
        tail = x[:, i:i + n]
        out[:, :tail.shape[1]] += tail
    return out


if __name__ == '__main__':
    for d in ('stems', 'out', 'elevenlabs'):
        shutil.rmtree(os.path.join(HERE, d), ignore_errors=True)
    parts = {k: csound(v, CYCLE + 3) for k, v in score().items()}
    dry = sum(parts.values())
    x = fold(dry + sig.room(dry), int(round(CYCLE * SR)))
    k = min(10 ** (RMS / 20) / np.sqrt(np.mean(x ** 2)), 10 ** (CEILING / 20) / np.abs(np.concatenate([x, x], 1)).max())
    x = x * k
    sig.write(os.path.join(HERE, 'out', 'ringtone.wav'), x)
    sig.write(os.path.join(HERE, 'out', 'preview.wav'), np.tile(x, 3))
    for name, p in parts.items():
        print(f'  {name:7s} {20 * np.log10(np.sqrt(np.mean((p * k) ** 2)) + 1e-12):6.1f} dB')
    print(f'ringtone: {CYCLE} s cycle, rms {20 * np.log10(np.sqrt(np.mean(x ** 2))):.1f} dB, '
          f'peak {20 * np.log10(np.abs(x).max()):.1f} dBFS')
