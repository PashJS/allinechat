"""Score and sound design for the Security spot (04-SOUND.md).

Dark, precise, electronic: 90 BPM in D minor. A breathing drone, a sub
"heartbeat", clock-tick hats, a bass line under the sections, a cold FM bell
and pluck ostinato, and data-blip / glitch / impact sound design driven by the
scene's cue list. There is no felt piano and no warm pad. It is deliberately
unlike the other Alline spots. Everything is synthesised; nothing is sampled.
"""

import json
import os
import sys

import numpy as np
from scipy import signal
from scipy.io import wavfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "..", "ad-kit-offline", "production"))
import audio as A      # noqa: E402  (butter, reverb_ir, convolve, limiter, soft_saw, note_hz, db)

SR = A.SR
BEAT = 2 / 3
BAR = 8 / 3
S = [b * BAR for b in (0, 2, 4, 6, 8, 10, 12, 14, 15, 16)]
DUR = S[9]
N = int(DUR * SR)
SILENCE = (S[7] + 4 * BEAT / 2, S[8])        # 38.67 -> 40.0: "Not even we can read them."
rng = np.random.default_rng(41)


def at(t):
    return int(round(t * SR))


def place(dst, clip, t, gain=1.0):
    i = at(t)
    if i >= dst.shape[-1] or i + clip.shape[-1] <= 0:
        return
    if i < 0:
        clip, i = clip[..., -i:], 0
    n = min(clip.shape[-1], dst.shape[-1] - i)
    dst[..., i:i + n] += clip[..., :n] * gain


def pan2(x, p):
    a = (p + 1) * np.pi / 4
    return np.stack([x * np.cos(a), x * np.sin(a)])


def env_exp(n, tau):
    return np.exp(-np.arange(n) / (tau * SR))


def curve(points, n=N):
    ts = np.arange(n) / SR
    return np.interp(ts, [p[0] for p in points], [A.db(p[1]) if p[1] > -120 else 0.0 for p in points])


def fade_io(x, a=0.004, b=0.02):
    x = x.copy()
    na, nb = int(a * SR), int(b * SR)
    x[..., :na] *= np.linspace(0, 1, na)
    x[..., -nb:] *= np.linspace(1, 0, nb)
    return x


# ---------------------------------------------------------------- voices

def fm_bell(freq, dur=2.6, ratio=3.5, index=4.0, decay=1.1):
    n = int(dur * SR)
    t = np.arange(n) / SR
    idx = index * np.exp(-t / 0.35) + 0.4
    mod = np.sin(2 * np.pi * freq * ratio * t) * idx
    x = np.sin(2 * np.pi * freq * t + mod) * np.exp(-t / decay)
    x += 0.25 * np.sin(2 * np.pi * freq * 2.001 * t) * np.exp(-t / (decay * 0.5))
    return fade_io(x, 0.002, 0.05) * 0.3


def pluck(freq, dur=0.5):
    n = int(dur * SR)
    t = np.arange(n) / SR
    mod = np.sin(2 * np.pi * freq * 2 * t) * (1.6 * np.exp(-t / 0.05))
    x = np.sin(2 * np.pi * freq * t + mod) * np.exp(-t / 0.16)
    return fade_io(x, 0.002, 0.03) * 0.3


def sub_hit(level=1.0):
    n = int(0.5 * SR)
    t = np.arange(n) / SR
    f = 37 + 38 * np.exp(-t / 0.03)
    ph = 2 * np.pi * np.cumsum(f) / SR
    x = (np.sin(ph) + 0.35 * np.sin(2 * ph)) * np.exp(-t / 0.18)
    x[: int(0.003 * SR)] *= np.linspace(0, 1, int(0.003 * SR))
    return x * level


def hat(accent=False):
    n = int(0.05 * SR)
    x = A.butter(rng.standard_normal(n), "high", 7000, 2) * env_exp(n, 0.012 if not accent else 0.02)
    return x * (0.22 if accent else 0.13)


def blip(freq):
    n = int(0.018 * SR)
    t = np.arange(n) / SR
    x = np.sign(np.sin(2 * np.pi * freq * t)) * env_exp(n, 0.008)
    return np.round(x * 31) / 31 * 0.1          # crushed to about 6 bits


def data(dur):
    n = int(dur * SR)
    out = np.zeros((2, n))
    pent = ["D6", "F6", "G6", "A6", "C7", "D7", "F7"]
    t = 0.0
    while t < dur - 0.02:
        f = A.note_hz(pent[rng.integers(len(pent))])
        place(out, pan2(blip(f), rng.uniform(-0.6, 0.6)), t, rng.uniform(0.6, 1.0))
        t += rng.uniform(0.022, 0.05)
    out = A.butter(out, "low", 9000, 2)
    return fade_io(out, 0.002, 0.04)


def glitch():
    n = int(0.09 * SR)
    t = np.arange(n) / SR
    gate = (rng.random(n // 240 + 1).repeat(240)[:n] > 0.45).astype(float)
    x = rng.standard_normal(n) * gate * 0.5 + np.sign(np.sin(2 * np.pi * (1800 - 12000 * t) * t)) * 0.3
    x = np.round(x * 7) / 7
    x = A.butter(x, "band", [400, 9000], 2) * np.exp(-t / 0.05)
    return pan2(x * 0.5, rng.uniform(-0.4, 0.4))


def impact():
    n = int(2.4 * SR)
    t = np.arange(n) / SR
    f = 30 + 55 * np.exp(-t / 0.08)
    body = np.sin(2 * np.pi * np.cumsum(f) / SR) * np.exp(-t / 0.55)
    snap = A.butter(rng.standard_normal(n), "low", 3000, 2) * np.exp(-t / 0.02) * 0.4
    x = body + snap
    x[: int(0.002 * SR)] *= np.linspace(0, 1, int(0.002 * SR))
    return np.stack([x, x]) * 0.55


def swell(dur):
    n = int(dur * SR)
    u = np.linspace(0, 1, n)
    x = A.butter(rng.standard_normal((2, n)), "band", [500, 7000], 2)
    return x * (u ** 3) * 0.12


def whip(dur):
    """A camera move: air through a band that sweeps up then back, panned across."""
    n = int(dur * SR)
    u = np.linspace(0, 1, n)
    x = rng.standard_normal(n)
    y = np.zeros(n)
    low = band = 0.0
    fc = 350 + 3800 * np.sin(np.pi * np.clip(u / 0.8, 0, 1)) ** 2
    for i in range(n):
        fcoef = 2 * np.sin(np.pi * fc[i] / SR)
        high = x[i] - low - 0.7 * band
        band += fcoef * high
        low += fcoef * band
        y[i] = band
    y /= np.abs(y).max() + 1e-9
    env = np.where(u < 0.35, np.sin(np.pi / 2 * u / 0.35) ** 2, np.cos(np.pi / 2 * (u - 0.35) / 0.65) ** 2)
    pan = np.linspace(-0.6, 0.6, n)
    a = (pan + 1) * np.pi / 4
    return np.stack([y * env * np.cos(a), y * env * np.sin(a)]) * 0.16


def rise(dur):
    n = int(dur * SR)
    t = np.arange(n) / SR
    u = t / dur
    f = 220 * (4 ** u)
    x = np.sin(2 * np.pi * np.cumsum(f) / SR) * np.sin(np.pi * u) ** 2 * 0.12
    x += A.butter(rng.standard_normal(n), "band", [2000, 6000], 2) * u ** 2 * 0.05
    return pan2(x, 0.2)


def thud():
    n = int(0.4 * SR)
    t = np.arange(n) / SR
    x = np.sin(2 * np.pi * 55 * t) * np.exp(-t / 0.09) + A.butter(rng.standard_normal(n), "low", 1500, 2) * np.exp(-t / 0.01) * 0.3
    return np.stack([x, x]) * 0.5


def ping(freq):
    n = int(1.0 * SR)
    t = np.arange(n) / SR
    x = (np.sin(2 * np.pi * freq * t) + 0.2 * np.sin(4 * np.pi * freq * t)) * np.exp(-t / 0.3)
    return fade_io(x, 0.004, 0.05) * 0.22


def confirm():
    out = np.zeros(int(1.2 * SR))
    for k, (name, dt) in enumerate((("A5", 0.0), ("E6", 0.11))):
        p = ping(A.note_hz(name))
        i = int(dt * SR)
        out[i:i + p.size] += p[: out.size - i] * (1 if k else 0.8)
    return out


def tick():
    n = int(0.03 * SR)
    t = np.arange(n) / SR
    return (np.sin(2 * np.pi * 3200 * t) * env_exp(n, 0.004) + A.butter(rng.standard_normal(n), "high", 5000, 2) * env_exp(n, 0.002) * 0.5) * 0.25


def key():
    n = int(0.04 * SR)
    t = np.arange(n) / SR
    click = A.butter(rng.standard_normal(n), "band", [1800, 6500], 2) * env_exp(n, 0.0028)
    return (click * 0.9 + np.sin(2 * np.pi * 210 * t) * env_exp(n, 0.006) * 0.5) * 0.3


def hit():
    n = int(1.6 * SR)
    t = np.arange(n) / SR
    f = 44 + 40 * np.exp(-t / 0.05)
    x = np.sin(2 * np.pi * np.cumsum(f) / SR) * np.exp(-t / 0.4) + A.butter(rng.standard_normal(n), "low", 2000, 2) * np.exp(-t / 0.015) * 0.25
    x[: int(0.003 * SR)] *= np.linspace(0, 1, int(0.003 * SR))
    return np.stack([x, x]) * 0.4


def shimmer(dur):
    n = int(dur * SR)
    u = np.linspace(0, 1, n)
    t = np.arange(n) / SR
    noise = A.butter(rng.standard_normal(n), "band", [6000, 12000], 2) * 0.04
    bells = sum(np.sin(2 * np.pi * A.note_hz(nm) * t) * g for nm, g in (("D6", 0.018), ("A6", 0.012), ("F6", 0.008)))
    x = (noise + bells) * np.sin(np.pi * u) ** 2
    return np.stack([x, x * 0.95])


# ---------------------------------------------------------------- music

def music():
    m = np.zeros((2, N))
    send = np.zeros((2, N))
    end = SILENCE[0]

    # drone: detuned saws on D1 + A1, lowpass "breathing" between two filters
    n = at(end)
    raw = np.zeros((2, n))
    for f, g in ((36.71, 1.0), (55.0, 0.6), (73.42, 0.35)):
        for c, cents in enumerate((-6, 7)):
            raw[c] += A.soft_saw(f, n, cents, harmonics=14) * g
    dark = A.butter(raw, "low", 220, 2)
    bright = A.butter(raw, "low", 760, 2)
    tt = np.arange(n) / SR
    lfo = 0.5 - 0.5 * np.cos(2 * np.pi * tt / (2 * BAR))        # a breath every two bars
    drone = dark * (1 - lfo) + bright * lfo
    drone *= curve([(0, -200), (0.05, -11), (S[1], -11), (S[4], -10), (S[6], -9), (S[7], -11), (end - 0.03, -12), (end, -200)], n) * 0.35
    m[:, :n] += drone
    air = A.butter(rng.standard_normal((2, n)), "band", [3000, 8000], 2) * 0.004
    m[:, :n] += air * curve([(0, -200), (1, 0), (end - 0.05, 0), (end, -200)], n)

    # sub heartbeat from "what our server sees": lub on the bar, dub half a beat later
    t = BAR
    while t < end - 0.05:
        lvl = 0.55 if t < S[4] else 0.65
        place(m, np.stack([sub_hit(lvl)] * 2), t)
        place(m, np.stack([sub_hit(lvl * 0.55)] * 2), t + BEAT / 2)
        t += BAR

    # clock ticks: 16ths from 02, busier from 04
    t, i = S[2], 0
    while t < S[7] - 0.02:
        acc = i % 4 == 0
        if acc or t >= S[4] or i % 2 == 0:
            place(m, pan2(hat(acc), 0.25 if i % 2 else -0.25), t, 1.0 if t >= S[4] else 0.8)
        t += BEAT / 4
        i += 1

    # bass under the sections: i - VI - iv - V, then i, VI-V, i
    prog = [(S[1], S[2], "D2"), (S[2], S[3], "Bb1"), (S[3], S[4], "G1"), (S[4], S[5], "A1"),
            (S[5], S[6], "D2"), (S[6], S[6] + BAR, "Bb1"), (S[6] + BAR, S[7], "A1"), (S[7], end, "D2")]
    for t0, t1, note in prog:
        nn = at(t1 - t0 + 0.4)
        f = A.note_hz(note)
        x = A.butter(A.soft_saw(f, nn, 0, harmonics=10) + 0.6 * np.sin(2 * np.pi * f * np.arange(nn) / SR), "low", 180, 2)
        x = fade_io(x, 0.3, 0.4) * 0.16
        place(m, np.stack([x, x]), t0)

    # cold pluck ostinato, 8ths, from 03 until the close
    pat = ["D4", "A4", "F4", "A4", "C5", "A4", "F4", "A4"]
    shift = {S[4]: ["E4", "A4", "C#5", "A4", "E5", "A4", "C#5", "A4"]}
    t, i = S[3], 0
    while t < S[7] - 0.02:
        use = shift[S[4]] if S[4] <= t < S[5] else pat
        pl = pluck(A.note_hz(use[i % 8]))
        st = pan2(pl, 0.35 if i % 2 else -0.35)
        place(m, st, t, 0.8 if i % 4 == 0 else 0.55)
        place(send, st, t, 0.7)
        t += BEAT / 2
        i += 1

    wet = A.convolve(send, A.reverb_ir(2.4, 6000, seed=9))
    # a dotted-eighth echo on the plucks
    d = at(BEAT * 0.75)
    echo = np.zeros_like(send)
    echo[:, d:] += send[:, :-d] * 0.35
    echo[:, 2 * d:] += send[:, :-2 * d] * 0.15
    m += wet * 0.3 + A.butter(echo, "low", 4000, 2) * 0.6
    return m


def sound_design(cues):
    fx = np.zeros((2, N))
    send = np.zeros((2, N))
    for c in cues:
        k, t, g = c["k"], c["t"], A.db(c.get("gain", 0.0))
        if k == "impact":
            x = impact(); place(fx, x, t, g); place(send, x, t, g * 0.6)
        elif k == "swell":
            place(fx, swell(c["dur"]), t, g)
        elif k == "glitch":
            place(fx, glitch(), t, g)
        elif k == "data":
            place(fx, data(c["dur"]), t, g)
        elif k == "bell":
            b = pan2(fm_bell(A.note_hz(c["note"])), rng.uniform(-0.3, 0.3))
            place(fx, b, t, g); place(send, b, t, g)
        elif k == "whip":
            place(fx, whip(c["dur"]), t, g)
        elif k == "rise":
            place(fx, rise(c["dur"]), t, g)
        elif k == "tick":
            place(fx, pan2(tick(), 0.1), t, g)
        elif k == "thud":
            place(fx, thud(), t, g)
        elif k == "ping":
            p = pan2(ping(A.note_hz(c["note"])), 0.0); place(fx, p, t, g); place(send, p, t, g * 0.8)
        elif k == "confirm":
            p = pan2(confirm(), 0.0); place(fx, p, t, g); place(send, p, t, g * 0.8)
        elif k == "key":
            place(fx, pan2(key(), -0.1), t, g)
        elif k == "hit":
            place(fx, hit(), t, g); place(send, hit(), t, g * 0.5)
        elif k == "shimmer":
            place(fx, shimmer(c["dur"]), t, g)
    return fx + A.convolve(send, A.reverb_ir(3.2, 5000, seed=4)) * 0.35


def build(out_path, cues_path):
    import pyloudnorm as pyln
    cues = json.load(open(cues_path))["cues"]
    mus = music()
    fx = sound_design(cues)
    mix = mus * 0.9 + fx
    mix = A.butter(mix, "high", 28, 2)
    meter = pyln.Meter(SR)
    loud = meter.integrated_loudness(mix.T)
    mix *= A.db(-14.0 - loud)
    mix = A.limiter(mix, -1.0)
    wavfile.write(out_path, SR, mix.T.astype(np.float32))
    return {"mix_lufs": round(float(meter.integrated_loudness(mix.T)), 1),
            "peak_db": round(float(20 * np.log10(np.abs(mix).max())), 2), "cues": len(cues)}


if __name__ == "__main__":
    b = os.path.join(HERE, "build")
    print(build(os.path.join(b, "mix.wav"), os.path.join(b, "cues.json")))
