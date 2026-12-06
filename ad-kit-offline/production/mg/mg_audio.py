"""Soundtrack for the motion-graphics spot: the same music palette as the first
cut (felt piano, pad, low pulse; see ../audio.py), re-cut to start at 0:00 and
sit on the scene's 84 BPM grid, plus sound design driven by the scene's own
cue list (build/mg/cues.json, exported from scene.html). No voiceover.

The Sound-mode chirps are the app's real ones: NearbyChirp.playScan() when
"Here" leaves, playFound() when it lands, playPaired() when the phones connect.
"""

import json
import os
import sys

import numpy as np
from scipy import signal
from scipy.io import wavfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))
import audio as A  # noqa: E402  (shared synths: felt_piano, pad_chord, pulse, chirp...)

SR = A.SR
DUR = 30.0
N = int(DUR * SR)
BEAT = 60 / 84
BAR = 4 * BEAT
rng = np.random.default_rng(21)


def at(t):
    return int(round(t * SR))


def place(dst, clip, t, gain=1.0):
    i = at(t)
    if i >= dst.shape[-1] or i < 0:
        return
    n = min(clip.shape[-1], dst.shape[-1] - i)
    dst[..., i:i + n] += clip[..., :n] * gain


def pan2(x, p):
    """Equal-power pan, p in [-1, 1]."""
    a = (p + 1) * np.pi / 4
    return np.stack([x * np.cos(a), x * np.sin(a)])


def curve(points, n=N):
    ts = np.arange(n) / SR
    return np.interp(ts, [p[0] for p in points], [A.db(p[1]) if p[1] > -120 else 0.0 for p in points])


# ---------------------------------------------------------------- music

def music():
    dry = np.zeros((2, N))
    send = np.zeros((2, N))
    chords = [
        ["D3", "A3", "E4", "F4"], ["D3", "A3", "E4", "F4"], ["Bb2", "F3", "A3", "D4"],
        ["D3", "A3", "E4", "F4"], ["Bb2", "F3", "A3", "D4"], ["G2", "D3", "Bb3", "F4"],
        ["D3", "A3", "E4", "F4"], ["Bb2", "F3", "A3", "D4"], ["G2", "D3", "Bb3", "F4"],
    ]
    for k, ch in enumerate(chords):
        c0 = k * BAR
        p = A.pad_chord(ch, c0, c0 + BAR, 0.22 + 0.02 * k, attack=2.4 if k == 0 else 1.6)
        place(dry, p * 0.8, c0)
        place(send, p, c0)
    thin = 9 * BAR                                           # 25.71 s: the end card
    p = A.pad_chord(["D3", "A3", "F4"], thin - 0.4, thin + 1.0, 0.30, attack=1.0, release=1.2)
    place(dry, p * 0.8, thin - 0.4)
    place(send, p, thin - 0.4)
    last = A.pad_chord(["D4"], thin + 0.6, 10 * BAR, 0.34, attack=0.9, release=0.001)
    place(dry, last * 0.8, thin + 0.6)
    place(send, last, thin + 0.6)

    # Felt-piano motif (A4 E5 D5) from the title card; lighter while keys type.
    motif = {
        2: [(0, "A4"), (1.5, "E5"), (3, "D5")],
        3: [(0, "A4"), (1.5, "E5"), (3, "D5")],
        4: [(0, "A4"), (3, "D5")],
        5: [(0, "A4"), (1.5, "E5"), (2.5, "F5"), (3, "D5")],
        6: [(0, "A4"), (1.5, "E5")],
        7: [(0, "A4"), (1.5, "E5"), (3, "D5")],
        8: [(0, "A4"), (1.5, "D5"), (3, "C5")],
    }
    for k, notes in motif.items():
        for b, name in notes:
            t0 = k * BAR + b * BEAT
            x = A.felt_piano(A.note_hz(name), BEAT * 1.4, 0.17 + 0.008 * k + rng.uniform(-0.01, 0.01))
            st = pan2(x, rng.uniform(-0.25, 0.25))
            place(dry, st, t0)
            place(send, st * 1.3, t0)
    x = A.felt_piano(A.note_hz("D4"), 2.2, 0.17)
    place(dry, np.stack([x, x]) * 0.7, thin + 0.6)
    place(send, np.stack([x, x]), thin + 0.6)

    # Low pulse on every beat from "No signal." to the end card.
    t0 = BAR
    while t0 < thin - 0.05:
        lvl = 0.09 + 0.08 * min(1.0, (t0 - BAR) / (8 * BAR - BAR))
        x = A.butter(A.pulse(t0, lvl), "low", 320, 2)
        place(dry, np.stack([x, x]), t0)
        t0 += BEAT

    air = A.butter(rng.standard_normal((2, N)), "band", [5000, 11000], 2) * 0.006
    air *= curve([(0, -200), (1.5, 0), (thin, 0), (10 * BAR, -200), (DUR, -200)])
    dry += air
    m = dry + A.convolve(send, A.reverb_ir(3.2, 5000)) * 0.55
    return m * curve([
        (0, -200), (0.2, -24), (2.8, -14), (BAR * 2, -10), (BAR * 4, -9), (BAR * 6, -8),
        (BAR * 8, -6.5), (thin, -8), (27.6, -11), (10 * BAR, -200), (DUR, -200),
    ])


# ---------------------------------------------------------------- sound design

def env_exp(n, tau):
    return np.exp(-np.arange(n) / (tau * SR))


def tick(pitch=2400.0):
    n = int(0.05 * SR)
    t = np.arange(n) / SR
    x = np.sin(2 * np.pi * pitch * t) * env_exp(n, 0.007) + 0.35 * rng.standard_normal(n) * env_exp(n, 0.0015)
    return A.butter(x, "high", 500, 2) * 0.5


def key():
    n = int(0.04 * SR)
    t = np.arange(n) / SR
    click = A.butter(rng.standard_normal(n), "band", [1800, 6500], 2) * env_exp(n, 0.0028)
    thock = np.sin(2 * np.pi * rng.uniform(190, 240) * t) * env_exp(n, 0.006) * 0.5
    return (click * 0.9 + thock) * A.db(rng.uniform(-2.5, 1.0)) * 0.35


def hit():
    """Low, soft impact for the beats where a title lands."""
    n = int(1.4 * SR)
    t = np.arange(n) / SR
    f = 52 + 45 * np.exp(-t / 0.05)
    body = np.sin(2 * np.pi * np.cumsum(f) / SR) * env_exp(n, 0.32)
    snap = A.butter(rng.standard_normal(n), "low", 2400, 2) * env_exp(n, 0.012) * 0.25
    x = body + snap
    a = int(0.004 * SR)
    x[:a] *= np.linspace(0, 1, a)
    return x * 0.3


def whoosh(dur, up=False):
    """Air moving past: noise through a band that sweeps with the motion."""
    n = int(dur * SR)
    x = rng.standard_normal(n)
    u = np.linspace(0, 1, n)
    f_lo, f_hi = (300, 2600) if up else (500, 3200)
    fc = f_lo * (f_hi / f_lo) ** (u if up else np.sin(np.pi * u) * 0.9)
    y = np.zeros(n)
    # one-pole state-variable band-pass with a moving centre
    low = band = 0.0
    q = 0.9
    for i in range(n):
        fcoef = 2 * np.sin(np.pi * fc[i] / SR)
        high = x[i] - low - q * band
        band += fcoef * high
        low += fcoef * band
        y[i] = band
    peak = 0.62
    env = np.where(u < peak, np.sin(np.pi / 2 * u / peak) ** 2, np.cos(np.pi / 2 * (u - peak) / (1 - peak)) ** 2)
    return y * env / (np.abs(y).max() + 1e-9) * 0.5


def send_sfx():
    n = int(0.16 * SR)
    t = np.arange(n) / SR
    f = 420 * (1500 / 420) ** np.clip(t / 0.09, 0, 1)
    tone = np.sin(2 * np.pi * np.cumsum(f) / SR) * env_exp(n, 0.045) * 0.5
    air = A.butter(rng.standard_normal(n), "high", 2500, 2) * np.sin(np.pi * np.clip(t / 0.12, 0, 1)) * 0.18
    x = tone + air
    x[: int(0.003 * SR)] *= np.linspace(0, 1, int(0.003 * SR))
    return x * 0.6


def pop():
    n = int(0.12 * SR)
    t = np.arange(n) / SR
    f = 1150 * (720 / 1150) ** np.clip(t / 0.05, 0, 1)
    x = np.sin(2 * np.pi * np.cumsum(f) / SR) * env_exp(n, 0.035) + 0.3 * np.sin(2 * np.pi * np.cumsum(2 * f) / SR) * env_exp(n, 0.015)
    x[: int(0.002 * SR)] *= np.linspace(0, 1, int(0.002 * SR))
    return x * 0.5


def shimmer(dur):
    n = int(dur * SR)
    u = np.linspace(0, 1, n)
    t = np.arange(n) / SR
    noise = A.butter(rng.standard_normal(n), "band", [6000, 12000], 2) * 0.05
    bell = (np.sin(2 * np.pi * 1318.5 * t) + 0.6 * np.sin(2 * np.pi * 1760 * t) + 0.3 * np.sin(2 * np.pi * 2637 * t)) * 0.02
    return (noise + bell) * np.sin(np.pi * u) ** 2


CHIRPS = {  # NearbyChirp.kt: (startHz, endHz, durationMs, amplitude)
    "scan": (660.0, 1320.0, 150, 0.22),
    "found": (990.0, 1980.0, 120, 0.28),
    "paired": (1320.0, 1760.0, 180, 0.26),
}


def sound_design(cues):
    fx = np.zeros((2, N))
    chirps = []
    for c in cues:
        k, t, p, g = c["k"], c["t"], c.get("pan", 0.0), A.db(c.get("gain", 0.0))
        if k == "tick":
            place(fx, pan2(tick(c.get("pitch", 2400)), p), t, g)
        elif k == "key":
            place(fx, pan2(key(), p), t, g)
        elif k == "hit":
            h = hit()
            place(fx, np.stack([h, h]), t, g)
        elif k == "whoosh":
            w = whoosh(c["dur"], c.get("up", False))
            pans = np.linspace(c.get("from", 0.0), c.get("to", 0.0), w.size)
            a = (pans + 1) * np.pi / 4
            place(fx, np.stack([w * np.cos(a), w * np.sin(a)]), t, g)
        elif k == "send":
            place(fx, pan2(send_sfx(), p), t, g)
        elif k == "pop":
            place(fx, pan2(pop(), p), t, g)
        elif k == "shimmer":
            s = shimmer(c["dur"])
            place(fx, np.stack([s, s * 0.95]), t, g)
        elif k == "chirp":
            x = A.phone_speaker(A.nearby_chirp(*CHIRPS[c["which"]]))
            mono = x.mean(axis=0)
            place(fx, pan2(mono, p) * 1.3, t, g * A.db(2))
            if c["which"] in ("scan", "found"):
                chirps.append(t)
    wet = A.convolve(fx, A.reverb_ir(1.4, 7000, seed=5))
    return fx + wet * 0.18, chirps


def build(out_path, cues_path):
    import pyloudnorm as pyln
    cues = json.load(open(cues_path))["cues"]
    m = music()
    fx, chirp_times = sound_design(cues)
    duck = np.ones(N)
    for c in chirp_times:   # the app's own chirps are the only thing you hear
        duck *= curve([(0, 0), (c - 0.2, 0), (c - 0.03, -11), (c + 0.35, -11), (c + 0.8, 0), (DUR, 0)])
    mix = m * duck + fx
    meter = pyln.Meter(SR)
    loud = meter.integrated_loudness(mix.T)
    mix *= A.db(-14.0 - loud)
    mix = A.limiter(mix, -1.0)
    wavfile.write(out_path, SR, mix.T.astype(np.float32))
    return {"mix_lufs": round(meter.integrated_loudness(mix.T), 1),
            "music_lufs": round(meter.integrated_loudness((m * A.db(-14.0 - loud)).T), 1),
            "cues": len(cues)}


if __name__ == "__main__":
    b = os.path.join(os.path.dirname(HERE), "build", "mg")
    print(build(os.path.join(b, "mix.wav"), os.path.join(b, "cues.json")))
