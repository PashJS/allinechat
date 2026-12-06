"""Soundtrack for the Events spot (06-PROMPTS.md, sections C and D).

Everything is synthesised here. Nothing is sampled or downloaded. The music
uses the same palette as the "Offline messages" spot (felt piano, detuned-saw
pad, sine pulse on D2, air), borrowed from ad-kit-offline/production/audio.py
so the two spots sit together. The sound design is driven by the cue list
the scene exports (build/cues.json).

Arc: tension and message pops (0-4.8 s), a dead stop, a pad under the
taps, the card landing (music starts), a riser under the countdown, the
bright chord at "It's happening", then a resolve and silence from 22.8 s.
"""

import json
import os
import sys

import numpy as np
from scipy.io import wavfile

HERE = os.path.dirname(os.path.abspath(__file__))
SHARED = os.path.join(HERE, "..", "..", "ad-kit-offline", "production")
sys.path.insert(0, SHARED)
sys.path.insert(0, os.path.join(SHARED, "mg"))
import audio as A      # noqa: E402  (felt_piano, pad_chord, pulse, reverb, limiter...)
import mg_audio as M   # noqa: E402  (key, hit, whoosh, shimmer voices)

SR = A.SR
DUR = 24.0
N = int(DUR * SR)
BEAT = 0.6
BAR = 2.4
rng = np.random.default_rng(29)


def at(t):
    return int(round(t * SR))


def place(dst, clip, t, gain=1.0):
    i = at(t)
    if i >= dst.shape[-1] or i < 0:
        return
    n = min(clip.shape[-1], dst.shape[-1] - i)
    dst[..., i:i + n] += clip[..., :n] * gain


def pan2(x, p):
    a = (p + 1) * np.pi / 4
    return np.stack([x * np.cos(a), x * np.sin(a)])


def curve(points, n=N):
    ts = np.arange(n) / SR
    return np.interp(ts, [p[0] for p in points], [A.db(p[1]) if p[1] > -120 else 0.0 for p in points])


def env_exp(n, tau):
    return np.exp(-np.arange(n) / (tau * SR))


# ---------------------------------------------------------------- music

def music():
    dry = np.zeros((2, N))
    send = np.zeros((2, N))

    def pad(notes, t0, t1, lvl, attack=1.2, release=1.4):
        p = A.pad_chord(notes, t0, t1, lvl, attack=attack, release=release)
        place(dry, p * 0.8, t0)
        place(send, p, t0)

    def piano(name, t0, vel, dur=BEAT * 1.4, pan=None):
        x = A.felt_piano(A.note_hz(name), dur, vel + rng.uniform(-0.01, 0.01))
        st = pan2(x, rng.uniform(-0.25, 0.25) if pan is None else pan)
        place(dry, st, t0)
        place(send, st * 1.3, t0)

    # after the freeze: a pad under the taps, two notes answering them
    pad(["D3", "A3", "E4", "F#4"], 5.1, 7.2, 0.16, attack=1.0)
    pad(["B2", "F#3", "A3", "C#4"], 7.2, 9.6, 0.18, attack=0.8)
    piano("A4", 5.1, 0.09)
    piano("E5", 6.0, 0.08)
    piano("F#5", 9.15, 0.07)

    # the card lands: chords per half-bar from here, D pedal in the pulse
    chords = [
        (9.6, 12.0, ["G2", "D3", "F#3", "B3"]),
        (12.0, 13.2, ["E2", "B2", "G3", "D4", "F#4"]),
        (13.2, 14.4, ["A2", "E3", "C#4", "E4"]),
        (14.4, 15.6, ["D3", "A3", "D4", "F#4", "E5"]),
        (15.6, 16.8, ["G2", "D3", "A3", "B3", "F#4"]),
        (16.8, 18.0, ["E2", "B2", "G3", "D4"]),
        (18.0, 19.2, ["A2", "E3", "D4", "E4"]),
        (19.2, 21.6, ["D3", "A3", "E4", "F#4"]),
    ]
    for t0, t1, ch in chords:
        pad(ch, t0, t1, 0.24 if t0 < 14.4 else 0.28, attack=0.35 if t0 in (9.6, 14.4) else 0.6)

    motif = {
        9.6: [(0, "F#5"), (1.5, "E5"), (2, "D5"), (3, "A4")],
        12.0: [(0, "E5"), (2, "D5")],
        14.4: [(0, "A5"), (0.25, "D6"), (1.5, "E5"), (2, "F#5"), (3, "A5")],
        16.8: [(0, "B5"), (1.5, "A5"), (2, "F#5"), (3, "E5")],
    }
    for b0, notes in motif.items():
        for b, name in notes:
            piano(name, b0 + b * BEAT, 0.16 if b0 != 12.0 else 0.11)
    piano("D5", 19.6, 0.15, dur=2.4, pan=0.0)
    piano("A4", 19.6, 0.10, dur=2.4, pan=0.0)

    # low pulse: quarters from the landing, eighths under the countdown, quarters after
    t = 9.6
    while t < 19.2 - 0.05:
        step = BEAT / 2 if 12.0 <= t < 14.4 else BEAT
        lvl = 0.12 + (0.05 * (t - 12.0) / 2.4 if 12.0 <= t < 14.4 else 0.0) + (0.04 if t >= 14.4 else 0.0)
        x = A.butter(A.pulse(t, lvl), "low", 320, 2)
        place(dry, np.stack([x, x]), t)
        t += step

    air = A.butter(rng.standard_normal((2, N)), "band", [5000, 11000], 2) * 0.006
    air *= curve([(0, -200), (9.4, -200), (9.8, 0), (19.2, 0), (22.8, -200), (DUR, -200)])
    dry += air
    m = dry + A.convolve(send, A.reverb_ir(2.8, 5200)) * 0.5
    return m * curve([
        (0, -200), (5.05, -200), (5.2, -10), (9.5, -8.5), (9.6, -8), (12.0, -8), (14.3, -7),
        (14.4, -5.5), (19.2, -7), (21.6, -12), (22.8, -200), (DUR, -200),
    ])


# ---------------------------------------------------------------- sound design

def pop(freq):
    """A message arriving: a falling sine blip with an octave partial."""
    n = int(0.12 * SR)
    t = np.arange(n) / SR
    f = freq * (1.5 - 0.5 * np.clip(t / 0.05, 0, 1))
    ph = 2 * np.pi * np.cumsum(f) / SR
    x = np.sin(ph) * env_exp(n, 0.035) + 0.28 * np.sin(2 * ph) * env_exp(n, 0.014)
    x[: int(0.002 * SR)] *= np.linspace(0, 1, int(0.002 * SR))
    return x * 0.5


def tap():
    n = int(0.06 * SR)
    t = np.arange(n) / SR
    x = np.sin(2 * np.pi * 2200 * t) * env_exp(n, 0.008) * 0.6 + np.sin(2 * np.pi * 180 * t) * env_exp(n, 0.02) * 0.5
    x += A.butter(rng.standard_normal(n), "band", [2500, 7000], 2) * env_exp(n, 0.002) * 0.4
    return x * 0.35


def tick(pitch):
    n = int(0.05 * SR)
    t = np.arange(n) / SR
    x = A.butter(rng.standard_normal(n), "band", [pitch * 0.8, pitch * 1.25], 2) * env_exp(n, 0.004)
    x += np.sin(2 * np.pi * pitch * t) * env_exp(n, 0.006) * 0.4
    return x * 0.6


def riser(dur):
    n = int(dur * SR)
    u = np.linspace(0, 1, n)
    x = rng.standard_normal(n)
    y = np.zeros(n)
    low = band = 0.0
    fc = 400 * (6000 / 400) ** u
    for i in range(n):
        fcoef = 2 * np.sin(np.pi * fc[i] / SR)
        high = x[i] - low - 0.8 * band
        band += fcoef * high
        low += fcoef * band
        y[i] = band
    y /= np.abs(y).max() + 1e-9
    env = u ** 2
    env[-int(0.01 * SR):] *= np.linspace(1, 0, int(0.01 * SR))
    return y * env * 0.22


def chord():
    """"It's happening": a bright D add9 bloom, piano on top of a short pad."""
    notes = [("D4", 0.16), ("A4", 0.14), ("D5", 0.13), ("F#5", 0.12), ("A5", 0.10), ("E6", 0.07)]
    n = int(3.2 * SR)
    out = np.zeros((2, n))
    for k, (name, v) in enumerate(notes):
        x = A.felt_piano(A.note_hz(name), 1.8, v)[:n]
        out[:, : x.size] += pan2(x, (k - 2.5) * 0.12)
    p = A.pad_chord(["D4", "F#4", "A4", "E5"], 0, 1.6, 0.35, attack=0.05, release=1.4)[:, :n]
    out[:, : p.shape[1]] += p
    return out


def tension():
    """0-4.8 s: a low drone and noise through a rising band, cut dead at the freeze."""
    n = at(4.8)
    t = np.arange(n) / SR
    u = t / t[-1]
    drone = np.sin(2 * np.pi * 36.71 * t) * 0.5 + A.butter(A.soft_saw(73.42, n, 5), "low", 260, 2) * 0.25
    noise = rng.standard_normal(n)
    y = np.zeros(n)
    low = band = 0.0
    fc = 300 * (2500 / 300) ** u
    for i in range(n):
        fcoef = 2 * np.sin(np.pi * fc[i] / SR)
        high = noise[i] - low - 1.1 * band
        band += fcoef * high
        low += fcoef * band
        y[i] = band
    y /= np.abs(y).max() + 1e-9
    x = drone + y * 0.35
    x *= A.db(-30 + 16 * u ** 1.6)
    x[-int(0.004 * SR):] *= np.linspace(1, 0, int(0.004 * SR))   # the cut
    return np.stack([x, x * 0.97])


def sound_design(cues):
    fx = np.zeros((2, N))
    for c in cues:
        k, t, p, g = c["k"], c["t"], c.get("pan", 0.0), A.db(c.get("gain", 0.0))
        if k == "tension":
            place(fx, tension(), t, g * A.db(4))
        elif k == "pop":
            f = A.note_hz(c["note"]) if "note" in c else 880.0 * 2 ** (c.get("semi", 0) / 12)
            place(fx, pan2(pop(f), p), t, g * A.db(6))
        elif k == "key":
            place(fx, pan2(M.key(), p), t, g * A.db(3))
        elif k == "tap":
            place(fx, pan2(tap(), p), t, g)
        elif k == "tick":
            place(fx, pan2(tick(c.get("pitch", 2600)), p), t, g)
        elif k == "hit":
            h = M.hit()
            place(fx, np.stack([h, h]), t, g)
        elif k == "whoosh":
            w = M.whoosh(c["dur"], c.get("up", False))
            pans = np.linspace(c.get("from", 0.0), c.get("to", 0.0), w.size)
            a = (pans + 1) * np.pi / 4
            place(fx, np.stack([w * np.cos(a), w * np.sin(a)]), t, g)
        elif k == "riser":
            r = riser(c["dur"])
            place(fx, np.stack([r, r]), t, g)
        elif k == "chord":
            place(fx, chord(), t, g)
        elif k == "shimmer":
            s = M.shimmer(c["dur"])
            place(fx, np.stack([s, s * 0.95]), t, g)
    wet = A.convolve(fx, A.reverb_ir(1.3, 7000, seed=5))
    return fx + wet * 0.16


def build(out_path, cues_path):
    import pyloudnorm as pyln
    cues = json.load(open(cues_path))["cues"]
    m = music()
    fx = sound_design(cues)
    duck = curve([(0, 0), (9.55, 0), (9.6, -6), (9.9, -6), (10.4, 0), (DUR, 0)])
    mix = m * duck + fx
    # the freeze is true silence: no reverb tail from the pops leaks into it
    mix *= curve([(0, 0), (4.796, 0), (4.804, -200), (5.094, -200), (5.1, 0), (DUR, 0)])
    meter = pyln.Meter(SR)
    loud = meter.integrated_loudness(mix.T)
    mix *= A.db(-14.0 - loud)
    mix = A.limiter(mix, -1.0)
    wavfile.write(out_path, SR, mix.T.astype(np.float32))
    return {"mix_lufs": round(meter.integrated_loudness(mix.T), 1), "peak_db": round(20 * np.log10(np.abs(mix).max()), 2), "cues": len(cues)}


if __name__ == "__main__":
    b = os.path.join(HERE, "build")
    print(build(os.path.join(b, "mix.wav"), os.path.join(b, "cues.json")))
