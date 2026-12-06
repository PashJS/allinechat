"""Alline signature tone: the sound of a message arriving from someone who matters.

  python3 signature.py

6 s. Four low, warm notes, F3, B flat 3, E flat 4, then D4. The first three
rise in fourths, unhurried; the E flat is a held tension note that lets go
as the D lands half a step below, resolving onto an open B flat chord. Then
it blooms and fades: the bell rings on, a halo of the home chord swells in,
and a glass shimmer sparkles around it before everything fades to silence.

The layers:
- bell: a deep, warm, rounded digital bell. A pure fundamental with full
  2nd, 3rd and 4th harmonics, which give it body and let a phone's small
  speaker carry the low notes, and a brief inharmonic glint (4.18x, 5.43x).
  The attack is a 4 ms raised-cosine ramp: present at once, but clean.
- glass: a soft glass-like tone an octave above each note (a sine with a
  faint 2.76x partial).
- shimmer: delicate high glass tones on the notes of the home chord,
  scattered left and right after each note and clustered around the
  resolution, thinning out as it fades.
- atmosphere: a halo of the home chord (B flat and F) that swells in after
  the resolution, a breath of band-passed air, and a quiet sympathetic
  resonance tuned to B flat.
- room: a small room (Dragonfly Room Reverb, its diffuse tail only).

Each melody note sits at a slightly different place in the stereo image, so
the phrase drifts a little from left to right as it rises. No detuning
between the channels, so it is safe in mono.

No AI and no samples. Csound renders the layers; Dragonfly Room Reverb
(VST3, hosted by Spotify's Pedalboard) adds the room; ElevenLabs
Composition mixes the stems.

Needs csound, the Dragonfly Room VST3 and pedalboard:
  apt install csound dragonfly-reverb-vst3 && pip install pedalboard

Writes stems/<NN>-<part>.wav, out/signature.wav (the same mix done here,
lossless) and out/preview.wav (the tone twice, to judge it repeated).
"""
import os, shutil, subprocess, tempfile, wave
import numpy as np
import pedalboard
from pedalboard.io import AudioFile
from scipy import signal

HERE = os.path.dirname(os.path.abspath(__file__))
SR = 48000
LENGTH = 6.0   # seconds
FADE = 1.6     # the last seconds fade to silence
PEAK = -2      # dBFS
ROOM = '/usr/lib/vst3/DragonflyRoomReverb.vst3'

# The melody: (start s, note, level, pan start, pan end, ring s to -60 dB,
# damped at s or None). It rises in fourths; the E flat lets go as the D lands.
NOTES = [(0.00, 'F3', 0.72, 0.40, 0.42, 2.4, None),
         (0.26, 'Bb3', 0.78, 0.47, 0.49, 2.6, None),
         (0.52, 'Eb4', 0.86, 0.55, 0.57, 2.6, 1.10),
         (1.10, 'D4', 1.00, 0.52, 0.50, 4.6, None)]
GLASS = 0.55           # the glass layer, relative to the bell
HALO = ['Bb3', 'F4', 'Bb4']  # the home chord's halo after the resolution

# The shimmer: (start s, note, level, pan). High glass tones on the home
# chord: one after each melody note, then a cluster around the resolution
# that thins out as it fades.
SHIMMER = [(0.12, 'F5', .55, .25), (0.38, 'Bb5', .6, .75), (0.64, 'F5', .5, .3),
           (1.18, 'D6', 1.0, .7), (1.31, 'Bb5', .85, .28), (1.47, 'F6', .7, .78),
           (1.66, 'C6', .62, .22), (1.88, 'D6', .55, .66), (2.14, 'Bb5', .48, .34),
           (2.45, 'F6', .4, .8), (2.8, 'D6', .32, .24), (3.2, 'Bb5', .26, .7),
           (3.7, 'F5', .2, .35), (4.3, 'D6', .14, .62)]

NAMES = {'C': 0, 'Db': 1, 'D': 2, 'Eb': 3, 'E': 4, 'F': 5, 'Gb': 6, 'G': 7, 'Ab': 8, 'A': 9, 'Bb': 10, 'B': 11}

CSD = """<CsoundSynthesizer>
<CsOptions>
-d -m0 -W -f -o {out}
</CsOptions>
<CsInstruments>
sr = {sr}
ksmps = 1
nchnls = 2
0dbfs = 1
seed 3

; a clean attack: a raised-cosine ramp over itime seconds, then 1
opcode Rise, a, i
  itime xin
  aramp linseg 0, itime, 1, 1, 1
  xout 0.5 - 0.5 * cos(aramp * $M_PI)
endop

; the bell: p4 Hz, p5 level, p6/p7 pan from/to, p8 ring time to -60 dB, p9 damp time (0 = none)
instr 1
  iF = p4
  a1 poscil 1.00, iF
  a2 poscil 0.40, iF * 2
  a3 poscil 0.24, iF * 3
  a4 poscil 0.13, iF * 4
  a5 poscil 0.06, iF * 4.18
  a6 poscil 0.035, iF * 5.43
  ae1 expsega 1, p8, 0.001
  ae2 expsega 1, p8 * 0.55, 0.001
  ae3 expsega 1, p8 * 0.35, 0.001
  ae4 expsega 1, p8 * 0.22, 0.001
  ae5 expsega 1, 0.35, 0.001
  ae6 expsega 1, 0.2, 0.001
  asig = (a1 * ae1 + a2 * ae2 + a3 * ae3 + a4 * ae4 + a5 * ae5 + a6 * ae6) * Rise(0.004) * p5
  if p9 > 0 then
    adamp linseg 1, p9, 1, 0.12, 0, 1, 0
    asig = asig * adamp
  endif
  kpan linseg p6, p3, p7
  outs asig * sqrt(1 - kpan), asig * sqrt(kpan)
endin

; a glass tone: p4 Hz, p5 level, p6/p7 pan, p8 ring time, p9 damp time, p10 attack s
instr 2
  a1 poscil 1, p4
  a2 poscil 0.12, p4 * 2.76
  ae1 expsega 1, p8, 0.001
  ae2 expsega 1, 0.4, 0.001
  asig = (a1 * ae1 + a2 * ae2) * Rise(p10) * p5
  if p9 > 0 then
    adamp linseg 1, p9, 1, 0.12, 0, 1, 0
    asig = asig * adamp
  endif
  kpan linseg p6, p3, p7
  outs asig * sqrt(1 - kpan), asig * sqrt(kpan)
endin

; the halo: a sine of the home chord, swelling in and fading; p4 Hz, p5 level, p6 pan
instr 3
  aenv linseg 0, 0.9, 1, 1.2, 0.8, p3 - 2.1, 0
  asig poscil p5, p4
  kpan lfo 0.1, 0.25
  outs asig * aenv * sqrt(1 - (p6 + kpan)), asig * aenv * sqrt(p6 + kpan)
endin

; the air: band-passed noise, a breath; p4 level
instr 4
  aenv linseg 0, 0.8, 1, p3 - 0.8, 0
  an1 noise 1, 0
  an2 noise 1, 0
  aL butterbp an1, 3800, 2400
  aR butterbp an2, 3800, 2400
  outs aL * aenv * p4, aR * aenv * p4
endin

</CsInstruments>
<CsScore>
{score}
</CsScore>
</CsoundSynthesizer>
"""


def hz(note):
    m = NAMES[note[:-1]] + 12 * (int(note[-1]) + 1)
    return 440.0 * 2 ** ((m - 69) / 12)


def csound(lines):
    """Render Csound score lines to a (2, n) float array, LENGTH seconds long."""
    with tempfile.TemporaryDirectory() as d:
        out, csd = os.path.join(d, 'out.wav'), os.path.join(d, 'tone.csd')
        open(csd, 'w').write(CSD.format(out=out, sr=SR, score='\n'.join(lines)))
        subprocess.run(['csound', csd], check=True, capture_output=True)
        with AudioFile(out) as f:
            x = f.read(f.frames)
    n = int(LENGTH * SR)
    return np.pad(x, ((0, 0), (0, max(0, n - x.shape[1]))))[:, :n]


def score():
    bell, glass = [], []
    for start, note, level, p0, p1, ring, damp in NOTES:
        dur = (damp - start + 0.15) if damp else min(ring, LENGTH - start)
        dmp = (damp - start) if damp else 0
        bell.append(f'i1 {start} {dur:.3f} {hz(note):.3f} {0.3 * level:.4f} {p0} {p1} {ring} {dmp:.3f}')
        glass.append(f'i2 {start} {dur:.3f} {2 * hz(note):.3f} {0.3 * level * GLASS:.4f} '
                     f'{1 - p0} {1 - p1} {ring * 0.6:.2f} {dmp:.3f} 0.008')
    shimmer = [f'i2 {t} {min(1.4, LENGTH - t):.3f} {hz(n):.3f} {0.055 * lvl:.5f} {p} {p} 1.2 0 0.005'
               for t, n, lvl, p in SHIMMER]
    t = NOTES[-1][0]
    halo = [f'i3 {t} {LENGTH - t:.3f} {hz(n):.3f} 0.026 {0.36 + 0.14 * k}' for k, n in enumerate(HALO)]
    air = [f'i4 {t - 0.3:.2f} {LENGTH - t + 0.3:.3f} 0.006']
    return {'bell': bell, 'glass': glass, 'shimmer': shimmer, 'atmosphere': halo + air}


def resonance(x):
    """A quiet sympathetic resonance: a comb tuned to B flat 2, fed by the bell."""
    period, g = int(round(SR / hz('Bb2'))), 0.93
    b = np.zeros(period + 1); b[period] = 1
    a = np.zeros(period + 1); a[0], a[period] = 1, -g
    return signal.lfilter(b, a, x, axis=1) * (1 - g) * 0.5


def room(x):
    """The room return only (no dry signal), from Dragonfly Room Reverb: small.
    Only its diffuse tail, after 20 ms: discrete early reflections would interfere with
    the sustained tones and pull the stereo image to one side."""
    r = pedalboard.load_plugin(ROOM)
    r.dry_level, r.early_level, r.early_send, r.late_level = 0, 0, 20, 28
    r.size_m, r.width, r.predelay_ms, r.decay_s = 14, 120, 20, 1.2
    r.diffuse, r.high_cut_hz, r.late_damp_hz, r.low_cut_hz, r.low_boost = 100, 11000, 7000, 120, 0
    return r(x.astype(np.float32), SR)


def write(path, x):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    x = x.T
    rnd = np.random.default_rng(1)
    d = (rnd.random(x.shape) - rnd.random(x.shape)) / 32768  # TPDF dither
    with wave.open(path, 'wb') as w:
        w.setnchannels(2); w.setsampwidth(2); w.setframerate(SR)
        w.writeframes((np.clip(x + d, -1, 1) * 32767).round().astype('<i2').tobytes())


if __name__ == '__main__':
    for d in ('stems', 'out'):
        shutil.rmtree(os.path.join(HERE, d), ignore_errors=True)
    stems = {name: csound(lines) for name, lines in score().items()}
    stems['atmosphere'] = stems['atmosphere'] + resonance(stems['bell'])
    stems['room'] = room(stems['bell'] + stems['glass'] + stems['shimmer'])
    # a smooth ending: the last FADE seconds fade to silence
    t = np.arange(int(LENGTH * SR)) / SR
    fade = np.cos(np.pi / 2 * np.clip((t - (LENGTH - FADE)) / FADE, 0, 1)) ** 2
    stems = {k: v * fade for k, v in stems.items()}
    mix = sum(stems.values())
    k = 10 ** (PEAK / 20) / np.abs(mix).max()
    for i, (name, x) in enumerate(stems.items()):
        write(os.path.join(HERE, 'stems', f'{i + 1:02d}-{name}.wav'), x * k)
    write(os.path.join(HERE, 'out', 'signature.wav'), mix * k)
    gap = np.zeros((2, int(1.0 * SR)))
    write(os.path.join(HERE, 'out', 'preview.wav'), np.concatenate([mix * k, gap, mix * k], 1))
    print(f'signature tone: {LENGTH} s, {len(NOTES)} notes, {len(SHIMMER)} shimmer tones, peak {PEAK} dBFS')
