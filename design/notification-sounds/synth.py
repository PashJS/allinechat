"""Alline notification sounds, synthesised (no AI): the stems for ElevenLabs.

  python3 synth.py

The voice is a soft, low, nearly pure tone, like a felt mallet on a tuned
bar. Its layers:
- a sine fundamental between 350 and 700 Hz
- a faint second harmonic that fades fast, which helps small phone speakers
- a low felt thump on the strike
- a few cents of pitch settling in the first 15 ms

It rings out smoothly at about 25 dB a second, with no reverb, in mono.
Brightness (spectral centroid) stays around 500-700 Hz. The sounds share
one key, B flat major.

Writes stems/<sound>/<NN>-<part>.wav: one file per note or layer, 48 kHz
16-bit stereo, already placed at its start time with leading silence and
levelled so that the stems of a sound sum to the right peak. ElevenLabs
Composition mixes each sound's stems into elevenlabs/<sound>.mp3 (see
README.md). Also writes out/<sound>.wav, the same mix done here, lossless,
and out/preview.wav with all six in a row.
"""
import os, shutil, wave
import numpy as np
from scipy import signal

HERE = os.path.dirname(os.path.abspath(__file__))
SR = 48000


def hz(note):
    names = {'C': -9, 'Db': -8, 'D': -7, 'Eb': -6, 'E': -5, 'F': -4, 'Gb': -3, 'G': -2, 'Ab': -1, 'A': 0, 'Bb': 1, 'B': 2}
    return 440.0 * 2 ** ((names[note[:-1]] + 12 * (int(note[-1]) - 4)) / 12)


def t_(dur):
    return np.arange(int(dur * SR)) / SR


def soft_attack(t, a):
    return 0.5 - 0.5 * np.cos(np.pi * np.clip(t / a, 0, 1))


def tone(f, dur=1.7, decay=0.36, h2=0.10, thump=0.05, seed=0):
    """One felt-mallet note: a near-pure sine, a little warmth, a soft strike."""
    t = t_(dur)
    cents = 7 * np.exp(-t / 0.006)  # starts a hair sharp and settles, as a struck bar does
    ph = 2 * np.pi * np.cumsum(f * 2 ** (cents / 1200)) / SR
    x = np.sin(ph) * soft_attack(t, 0.003) * np.exp(-t / decay)
    x += np.sin(2 * ph) * h2 * soft_attack(t, 0.002) * np.exp(-t / (decay * 0.3))
    n = np.random.default_rng(seed).standard_normal(len(t)) * np.exp(-t / 0.006)
    x += signal.sosfilt(signal.butter(2, 420, 'lowpass', fs=SR, output='sos'), n) * thump
    return x


def tick(f=1150, dur=0.12, decay=0.009):
    """Sent: a small, dry, muted tick with a low body."""
    t = t_(dur)
    x = np.sin(2 * np.pi * f * t) * soft_attack(t, 0.0008) * np.exp(-t / decay)
    x += np.sin(2 * np.pi * 330 * t) * 0.6 * soft_attack(t, 0.002) * np.exp(-t / 0.018)
    return x


def drop(dur=0.16):
    """Received in chat: a soft round bubble, a sine falling from 640 to 380 Hz."""
    t = t_(dur)
    f = 380 + 260 * np.exp(-t / 0.014)
    return np.sin(2 * np.pi * np.cumsum(f) / SR) * soft_attack(t, 0.002) * np.exp(-t / 0.03)


# sound: (length s, peak dBFS, [(part, maker, start s, gain)])
def sounds():
    return {
        'message': (1.6, -6, [   # rising major third
            ('bb4', lambda: tone(hz('Bb4'), seed=1), 0.000, 0.85),
            ('d5', lambda: tone(hz('D5'), seed=2), 0.095, 1.0)]),
        'mention': (1.5, -5, [   # rising fifth, quicker and a touch brighter
            ('bb4', lambda: tone(hz('Bb4'), decay=.32, h2=.16, seed=3), 0.000, 0.8),
            ('f5', lambda: tone(hz('F5'), decay=.34, h2=.16, seed=4), 0.070, 1.0)]),
        'group': (1.5, -7, [     # falling major third, softer
            ('d5', lambda: tone(hz('D5'), decay=.30, h2=.07, seed=5), 0.000, 0.9),
            ('bb4', lambda: tone(hz('Bb4'), decay=.36, h2=.07, seed=6), 0.110, 1.0)]),
        'reminder': (2.0, -6, [  # a calm rising arpeggio
            ('bb4', lambda: tone(hz('Bb4'), decay=.42, seed=7), 0.000, 0.8),
            ('d5', lambda: tone(hz('D5'), decay=.42, seed=8), 0.140, 0.85),
            ('f5', lambda: tone(hz('F5'), decay=.50, seed=9), 0.280, 1.0)]),
        'sent': (0.15, -18, [
            ('tick', tick, 0.000, 1.0)]),
        'pop': (0.18, -16, [
            ('drop', drop, 0.000, 1.0)]),
    }


def finish(x):
    x = signal.sosfilt(signal.butter(2, 90, 'highpass', fs=SR, output='sos'), x)
    fade = min(int(0.15 * SR), len(x) // 4)
    x[-fade:] *= np.cos(np.linspace(0, np.pi / 2, fade)) ** 2
    return x


def place(x, at, total):
    out = np.zeros(int(total * SR))
    i = int(at * SR)
    m = min(len(x), len(out) - i)
    out[i:i + m] = x[:m]
    return out


def write(path, x):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    x = np.stack([x, x], 1)  # mono content in a stereo file
    rnd = np.random.default_rng(1)
    d = (rnd.random(x.shape) - rnd.random(x.shape)) / 32768  # TPDF dither
    with wave.open(path, 'wb') as w:
        w.setnchannels(2); w.setsampwidth(2); w.setframerate(SR)
        w.writeframes((np.clip(x + d, -1, 1) * 32767).round().astype('<i2').tobytes())


if __name__ == '__main__':
    for d in ('stems', 'out'):
        shutil.rmtree(os.path.join(HERE, d), ignore_errors=True)
    preview = []
    for name, (total, peak, parts) in sounds().items():
        stems = [(part, finish(place(make() * gain, at, total))) for part, make, at, gain in parts]
        mix = sum(s for _, s in stems)
        k = 10 ** (peak / 20) / np.abs(mix).max()
        for i, (part, s) in enumerate(stems):
            write(os.path.join(HERE, 'stems', name, f'{i + 1:02d}-{part}.wav'), s * k)
        write(os.path.join(HERE, 'out', f'{name}.wav'), mix * k)
        preview += [mix * k, np.zeros(int(0.5 * SR))]
        print(f'{name:9s} {total:.2f} s  {len(stems)} stems  peak {peak} dBFS')
    write(os.path.join(HERE, 'out', 'preview.wav'), np.concatenate(preview))
