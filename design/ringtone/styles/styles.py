"""Four ringtone style sketches, to choose one by ear.

  python3 styles.py

Each is an 8 s loop that keeps ringing (no fade), levelled to the same
loudness so they can be compared fairly:

1. classic: the telephone ring, refined. Two quick bursts ("brring,
   brring") and a pause, every 2 s. Each burst is a clapper alternating
   between two warm bells tuned to B flat 4 and D5, 32 strikes a second.
2. keys: a Rhodes-style electric piano (Tine Electric Piano). The
   signature opening, F4, B flat 4, E flat 5 resolving to D5, over a B flat
   chord, then over G minor 7. A ring every 4 s.
3. guitar: a nylon-string guitar. A strummed chord, then the same opening
   picked on top (in A: E4, A4, D5 resolving to C sharp 5), over A, then
   F sharp minor 7. A ring every 4 s.
4. pulse: clean digital tones. The opening played fast, twice ("da-da-da-
   daa, da-da-da-daa"), with a soft octave below and a short echo, every 2 s.

No AI. Classic and pulse are synthesised in Csound; keys and guitar are
recorded samples from the MuseScore General SoundFont (MIT licence) played
from MIDI by FluidSynth. Dragonfly Room Reverb adds the room.

Writes out/<NN>-<style>.wav and out/all-styles.wav (all four in a row,
1.2 s apart).
"""
import os, shutil, subprocess, sys, tempfile
import mido
import numpy as np
import pedalboard
from pedalboard.io import AudioFile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.dont_write_bytecode = True  # keep __pycache__ out of the design folders
sys.path.insert(0, os.path.join(HERE, '..', '..', 'signature-tone'))
import signature as sig  # noqa: E402  (write(), room(), hz())

SR = sig.SR
LOOP = 8.0
RMS = -19       # dB, the loudness every sketch is levelled to (the guitar's strums cap it)
CEILING = -1    # dBFS, the highest peak allowed
SF2 = '/usr/share/sounds/sf2/MuseScore_General_Full.sf2'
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
seed 5

; a warm bell, struck: p4 Hz, p5 level, p6 pan
instr 1
  a1 poscil 1.00, p4
  a2 poscil 0.45, p4 * 2.0
  a3 poscil 0.30, p4 * 2.76
  a4 poscil 0.14, p4 * 4.07
  a5 poscil 0.06, p4 * 5.4
  ae1 expsega 1, 0.9, 0.001
  ae2 expsega 1, 0.5, 0.001
  ae3 expsega 1, 0.32, 0.001
  ae4 expsega 1, 0.2, 0.001
  ae5 expsega 1, 0.12, 0.001
  aatk linseg 0, 0.0015, 1, 1, 1
  asig = (a1 * ae1 + a2 * ae2 + a3 * ae3 + a4 * ae4 + a5 * ae5) * aatk * p5
  outs asig * sqrt(1 - p6), asig * sqrt(p6)
endin

; a clean digital tone with a soft octave below: p4 Hz, p5 level, p6 pan, p7 ring time to -60 dB
instr 2
  a1 poscil 1.00, p4
  a2 poscil 0.22, p4 * 2
  a3 poscil 0.07, p4 * 3
  a0 poscil 0.30, p4 * 0.5
  ae expsega 1, p7, 0.001
  ae2 expsega 1, p7 * 0.4, 0.001
  aatk linseg 0, 0.002, 1, 1, 1
  asig = (a1 * ae + a2 * ae2 + a3 * ae2 + a0 * ae) * aatk * p5
  outs asig * sqrt(1 - p6), asig * sqrt(p6)
endin
</CsInstruments>
<CsScore>
{score}
</CsScore>
</CsoundSynthesizer>
"""


def midi_number(name):
    return NAMES[name[:-1]] + 12 * (int(name[-1]) + 1)


def csound(lines, length):
    with tempfile.TemporaryDirectory() as d:
        out, csd = os.path.join(d, 'out.wav'), os.path.join(d, 's.csd')
        open(csd, 'w').write(CSD.format(out=out, sr=SR, score='\n'.join(lines)))
        subprocess.run(['csound', csd], check=True, capture_output=True)
        with AudioFile(out) as f:
            x = f.read(f.frames)
    n = int(length * SR)
    return np.pad(x, ((0, 0), (0, max(0, n - x.shape[1]))))[:, :n]


def fluid(program, notes, pedal, length):
    """Play notes [(start s, length s, name, velocity)] on one General MIDI program.
    pedal: [(down s, up s)] for the sustain pedal."""
    tpb, tempo = 480, 500000  # 120 BPM: one beat is 0.5 s
    ticks = lambda s: int(round(s / 0.5 * tpb))
    ev = [(0, 0, mido.Message('program_change', program=program)),
          (0, 0, mido.Message('control_change', control=7, value=110))]
    for down, up in pedal:
        ev += [(ticks(down), 1, mido.Message('control_change', control=64, value=127)),
               (ticks(up), 0, mido.Message('control_change', control=64, value=0))]
    for start, dur, name, vel in notes:
        m = midi_number(name)
        ev += [(ticks(start), 2, mido.Message('note_on', note=m, velocity=vel)),
               (ticks(start + dur), 0, mido.Message('note_off', note=m, velocity=0))]
    ev.append((ticks(length), 3, mido.MetaMessage('end_of_track')))
    track = mido.MidiTrack([mido.MetaMessage('set_tempo', tempo=tempo)])
    now = 0
    for t, _, msg in sorted(ev, key=lambda e: (e[0], e[1])):
        track.append(msg.copy(time=t - now))
        now = t
    with tempfile.TemporaryDirectory() as d:
        mid, wav = os.path.join(d, 'p.mid'), os.path.join(d, 'p.wav')
        mf = mido.MidiFile(ticks_per_beat=tpb)
        mf.tracks.append(track)
        mf.save(mid)
        subprocess.run(['fluidsynth', '-ni', '-q', '-g', '0.5', '-r', str(SR),
                        '-o', 'synth.reverb.active=0', '-o', 'synth.chorus.active=0',
                        '-o', 'audio.file.format=float', '-F', wav, SF2, mid], check=True, capture_output=True)
        with AudioFile(wav) as f:
            x = f.read(f.frames)
    n = int(length * SR)
    return np.pad(x, ((0, 0), (0, max(0, n - x.shape[1]))))[:, :n]


def classic(length):
    """Two quick bursts and a pause, every 2 s: a clapper alternating between two bells."""
    rnd = np.random.default_rng(1)
    lines = []
    for r in range(4):
        for burst in (0.0, 0.55):
            for i in range(13):  # 32 strikes a second for 0.4 s
                t = 2.0 * r + burst + i / 32
                bell, pan = (('Bb4', 0.42), ('D5', 0.58))[i % 2]
                level = 0.06 * (0.6 if i == 0 else 1.0) * 10 ** (rnd.normal(0, 0.8) / 20)
                lines.append(f'i1 {t:.4f} 1.0 {sig.hz(bell):.3f} {level:.5f} {pan}')
    return csound(lines, length)


def keys(length):
    """The signature opening on a Rhodes-style electric piano, over B flat, then G minor 7."""
    notes, pedal = [], []
    for r, chord in enumerate((('Bb2', 'F3', 'D4'), ('G2', 'D3', 'F3', 'Bb3'))):
        t0 = 4.0 * r
        notes += [(t0, 2.8, n, 66) for n in chord]
        notes += [(t0 + 0.00, 0.3, 'F4', 76), (t0 + 0.24, 0.3, 'Bb4', 82),
                  (t0 + 0.48, 0.4, 'Eb5', 92), (t0 + 0.96, 2.0, 'D5', 100)]
        pedal.append((t0 + 0.01, t0 + 3.0))
    return fluid(4, notes, pedal, length)


def guitar(length):
    """A strummed chord, then the opening picked on top (in A), over A, then F sharp minor 7."""
    notes = []
    for r, chord in enumerate((('A2', 'E3', 'A3', 'Db4'), ('Gb2', 'Db3', 'E3', 'A3'))):
        t0 = 4.0 * r
        notes += [(t0 + 0.022 * k, 3.0 - 0.022 * k, n, 64 + 4 * k) for k, n in enumerate(chord)]
        notes += [(t0 + 0.09, 0.4, 'E4', 82), (t0 + 0.38, 0.4, 'A4', 86),
                  (t0 + 0.66, 0.5, 'D5', 94), (t0 + 1.14, 2.0, 'Db5', 100)]
    return fluid(24, notes, [], length)


def pulse(length):
    """The opening played fast, twice, every 2 s, on clean digital tones with a short echo."""
    lines = []
    for r in range(4):
        for burst in (0.0, 0.62):
            t = 2.0 * r + burst
            for dt, note, lvl, ring in ((0.00, 'F4', .8, .35), (0.09, 'Bb4', .85, .35),
                                        (0.18, 'Eb5', .9, .3), (0.30, 'D5', 1.0, .9)):
                lines.append(f'i2 {t + dt:.3f} {ring + 0.05:.2f} {sig.hz(note):.3f} {0.2 * lvl:.4f} '
                             f'{0.45 + 0.1 * (dt > 0.1):.2f} {ring}')
    x = csound(lines, length)
    echo = pedalboard.Pedalboard([pedalboard.Delay(delay_seconds=0.21, feedback=0.22, mix=1.0),
                                  pedalboard.LowpassFilter(cutoff_frequency_hz=3500)])
    wet = echo(x.astype(np.float32), SR)
    return x + 0.18 * wet  # the echo, 15 dB under the tones


STYLES = {'classic': classic, 'keys': keys, 'guitar': guitar, 'pulse': pulse}


def fold(x, n):
    """Wrap everything past the loop point to the start, so the loop is seamless."""
    out = x[:, :n].copy()
    for i in range(n, x.shape[1], n):
        tail = x[:, i:i + n]
        out[:, :tail.shape[1]] += tail
    return out


def level(x):
    """Bring to RMS dB, unless that would push the peak past CEILING."""
    rms = np.sqrt(np.mean(x ** 2))
    k = min(10 ** (RMS / 20) / rms, 10 ** (CEILING / 20) / np.abs(x).max())
    return x * k


if __name__ == '__main__':
    shutil.rmtree(os.path.join(HERE, 'out'), ignore_errors=True)
    n = int(LOOP * SR)
    rows = []
    for i, (name, make) in enumerate(STYLES.items()):
        dry = make(LOOP + 3)
        x = level(fold(dry + sig.room(dry), n))
        sig.write(os.path.join(HERE, 'out', f'{i + 1:02d}-{name}.wav'), x)
        rows += [x, np.zeros((2, int(1.2 * SR)))]
        r = 20 * np.log10(np.sqrt(np.mean(x ** 2)))
        print(f'{i + 1}. {name:8s} rms {r:6.1f} dB  peak {20 * np.log10(np.abs(x).max()):5.1f} dBFS')
    sig.write(os.path.join(HERE, 'out', 'all-styles.wav'), np.concatenate(rows, 1))
