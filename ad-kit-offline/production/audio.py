"""Soundtrack for the Nearby spot, built from scratch at 48 kHz stereo.

- The Sound-mode chirp is a line-for-line port of NearbyChirp.playScan()
  (app/src/main/java/com/alline/chat/nearby/NearbyChirp.kt), so the only
  product sound in the film is the one the app really makes.
- Music follows 06-PROMPTS.md section F: 84 BPM, low pulse, a three-note felt
  piano motif from 0:10, an airy pad, thinning at 0:24, one sustained note
  that ends at 0:28, then silence.
- Wind for the ridge, a dim room tone for the hands shot.
- Voiceover: the Higgsfield clips in inputs/vo/, trimmed and placed per
  timeline.VO. The music ducks under every line and under the chirp.
"""

import os
import numpy as np
from scipy import signal
from scipy.io import wavfile

import timeline as T

SR = 48000
N = int(T.DURATION * SR)
rng = np.random.default_rng(7)


# ---------------------------------------------------------------- helpers

def db(x):
    return 10 ** (x / 20)


def at(t):
    return int(round(t * SR))


def place(dst, clip, t, gain=1.0):
    i = at(t)
    if i >= dst.shape[-1]:
        return
    n = min(clip.shape[-1], dst.shape[-1] - i)
    dst[..., i:i + n] += clip[..., :n] * gain


def env_curve(points):
    """Piecewise-linear gain automation from [(time, dB), ...]."""
    ts = np.arange(N) / SR
    xs = [p[0] for p in points]
    ys = [db(p[1]) if p[1] > -120 else 0.0 for p in points]
    return np.interp(ts, xs, ys)


def butter(x, kind, f, order=2):
    sos = signal.butter(order, f, btype=kind, fs=SR, output="sos")
    return signal.sosfilt(sos, x, axis=-1)


def reverb_ir(seconds=2.8, damp=4500, seed=3):
    r = np.random.default_rng(seed)
    n = int(seconds * SR)
    t = np.arange(n) / SR
    decay = np.exp(-6.9 * t / seconds)                     # -60 dB at `seconds`
    ir = r.standard_normal((2, n)) * decay
    ir = butter(ir, "low", damp, 1)
    ir[:, : int(0.018 * SR)] = 0                           # pre-delay
    return ir / np.sqrt((ir ** 2).sum(axis=1, keepdims=True))


def convolve(x, ir):
    if x.ndim == 1:
        x = np.stack([x, x])
    return np.stack([signal.fftconvolve(x[c], ir[c])[: x.shape[1]] for c in range(2)])


# ---------------------------------------------------------------- the chirp

def nearby_chirp(start_hz, end_hz, duration_ms, amplitude):
    """NearbyChirp.play(), ported exactly (44.1 kHz, 16-bit), then resampled."""
    sr = 44_100
    n = sr * duration_ms // 1000
    i = np.arange(n)
    t = i / n
    f = start_hz + (end_hz - start_hz) * (t * t)
    step = 2.0 * np.pi * f / sr
    phase = np.concatenate([[0.0], np.cumsum(step)[:-1]])  # phase before increment
    env = np.where(t < 0.15, t / 0.15, 1.0 - (t - 0.15) / 0.85)
    s = (np.sin(phase) + 0.18 * np.sin(2.0 * phase)) * env * amplitude
    pcm = np.trunc(np.clip(s, -1.0, 1.0) * 32767).astype(np.int32)
    ramp = max(int(n * 0.04), 1)
    for k in range(ramp):
        w = 0.5 - 0.5 * np.cos(np.pi * k / ramp)
        pcm[n - 1 - k] = int(pcm[n - 1 - k] * w)
    x = pcm.astype(np.float64) / 32767
    return signal.resample_poly(x, 160, 147)               # 44.1k -> 48k


def phone_speaker(x):
    """How a phone speaker a few centimetres away sounds: no lows, a little room."""
    y = butter(x, "high", 350, 2)
    y = butter(y, "low", 9000, 2)
    wet = convolve(y, reverb_ir(0.45, 6000, seed=11))
    return np.stack([y, y]) * 0.9 + wet * 0.12


# ---------------------------------------------------------------- music

def note_hz(name):
    names = {"C": -9, "C#": -8, "Db": -8, "D": -7, "D#": -6, "Eb": -6, "E": -5, "F": -4,
             "F#": -3, "Gb": -3, "G": -2, "G#": -1, "Ab": -1, "A": 0, "A#": 1, "Bb": 1, "B": 2}
    pitch, octave = name[:-1], int(name[-1])
    return 440.0 * 2 ** ((names[pitch] + 12 * (octave - 4)) / 12)


def felt_piano(freq, dur, vel):
    """Soft additive piano: slightly stretched partials, felt-damped attack."""
    tail = 2.5
    n = int((dur + tail) * SR)
    t = np.arange(n) / SR
    out = np.zeros(n)
    B = 0.00035
    base_tau = 2.4 * (220 / freq) ** 0.35
    for k in range(1, 11):
        fk = k * freq * np.sqrt(1 + B * k * k)
        if fk > 12000:
            break
        amp = (1 / k ** 1.5) * np.exp(-0.28 * (k - 1))
        tau = base_tau / (1 + 0.45 * (k - 1))
        out += amp * np.sin(2 * np.pi * fk * t + rng.uniform(0, 6.28)) * np.exp(-t / tau)
    attack = int(0.014 * SR)
    out[:attack] *= 0.5 - 0.5 * np.cos(np.linspace(0, np.pi, attack))
    thump = butter(rng.standard_normal(int(0.03 * SR)), "low", 900, 2)
    thump *= np.exp(-np.arange(thump.size) / (0.008 * SR)) * 0.05
    out[: thump.size] += thump
    rel_start = int(dur * SR)
    rel = np.ones(n)
    rel[rel_start:] = np.exp(-np.arange(n - rel_start) / (0.35 * SR))
    out *= rel
    return out * vel


def soft_saw(freq, n, detune_cents=0.0, harmonics=9):
    f = freq * 2 ** (detune_cents / 1200)
    t = np.arange(n) / SR
    ph = rng.uniform(0, 6.28)
    x = np.zeros(n)
    for k in range(1, harmonics + 1):
        if k * f > 9000:
            break
        x += np.sin(2 * np.pi * k * f * t + ph * k) / k
    return x


def pad_chord(notes, start, end, level, attack=1.6, release=1.8):
    n = at(end - start + release)
    out = np.zeros((2, n))
    for name in notes:
        f = note_hz(name)
        for c, cents in enumerate((-7, 6)):
            out[c] += soft_saw(f, n, cents) + 0.6 * soft_saw(f, n, -cents / 2)
    out = butter(out, "low", 1100, 2)
    t = np.arange(n) / SR
    e = np.clip(t / attack, 0, 1)
    e = np.minimum(e, np.clip((end - start + release - t) / release, 0, 1))
    return out * (0.5 - 0.5 * np.cos(np.pi * e)) * level / 4


def pulse(t0, level):
    """Soft low synth pulse on the beat: a sine thud on D2, no click."""
    n = int(0.6 * SR)
    t = np.arange(n) / SR
    f = 73.42 * (1 + 0.35 * np.exp(-t / 0.03))
    ph = 2 * np.pi * np.cumsum(f) / SR
    x = (np.sin(ph) + 0.15 * np.sin(2 * ph)) * np.exp(-t / 0.2)
    a = int(0.006 * SR)
    x[:a] *= np.linspace(0, 1, a)
    return x * level


def build_music():
    beat = 60.0 / T.BPM
    bar = 4 * beat
    s0 = T.MUSIC_START
    dry = np.zeros((2, N))
    send = np.zeros((2, N))

    # Harmony: cool D minor colours, one chord per bar.
    chords = [
        ["D3", "A3", "E4", "F4"],        # Dm(add9)
        ["Bb2", "F3", "A3", "D4"],       # Bbmaj7
        ["D3", "A3", "E4", "F4"],
        ["Bb2", "F3", "A3", "D4"],
        ["G2", "D3", "Bb3", "F4"],       # Gm7
    ]
    for k, ch in enumerate(chords):
        c0 = s0 + k * bar
        p = pad_chord(ch, c0, c0 + bar, 0.22 + 0.03 * k)
        place(dry, p * 0.8, c0)
        place(send, p, c0)
    # 0:24 thins to the pad alone, then resolves on one sustained D.
    thin = s0 + 5 * bar                                   # ~24.29 s
    p = pad_chord(["D3", "A3", "F4"], thin - 0.4, 25.6, 0.30, attack=1.0, release=1.2)
    place(dry, p * 0.8, thin - 0.4)
    place(send, p, thin - 0.4)
    last = pad_chord(["D4"], 25.2, T.MUSIC_END, 0.34, attack=0.9, release=0.001)
    place(dry, last * 0.8, 25.2)
    place(send, last, 25.2)

    # Three-note felt-piano motif (A4, E5, D5), from 0:10.
    motif = [
        [(0, "A4"), (1.5, "E5"), (3, "D5")],
        [(0, "A4"), (1.5, "E5"), (3, "D5")],
        [(0, "A4"), (1.5, "E5"), (2.5, "F5"), (3, "D5")],
        [(0, "A4"), (1.5, "E5"), (3, "D5")],
        [(0, "A4"), (1.5, "D5"), (3, "C5")],
    ]
    for k, notes in enumerate(motif):
        for b, name in notes:
            t0 = s0 + k * bar + b * beat
            vel = 0.16 + 0.012 * k + rng.uniform(-0.01, 0.01)
            x = felt_piano(note_hz(name), beat * 1.4, vel)
            pan = 0.5 + rng.uniform(-0.15, 0.15)
            st = np.stack([x * np.sqrt(1 - pan), x * np.sqrt(pan)])
            place(dry, st, t0)
            place(send, st * 1.3, t0)
    x = felt_piano(note_hz("D4"), 2.2, 0.17)                # the resolving note
    place(dry, np.stack([x, x]) * 0.7, 25.2)
    place(send, np.stack([x, x]), 25.2)

    # Pulse on every beat, building very gently until 0:24.
    t0 = s0
    k = 0
    while t0 < thin - 0.05:
        lvl = 0.10 + 0.08 * min(1.0, (t0 - s0) / (22 - s0))
        x = butter(pulse(t0, lvl), "low", 320, 2)
        place(dry, np.stack([x, x]), t0)
        t0 += beat
        k += 1

    # Air: a thin band of high noise under the pad.
    air = butter(rng.standard_normal((2, N)), "band", [5000, 11000], 2) * 0.006
    air *= env_curve([(0, -200), (s0, -200), (s0 + 2, 0), (thin, 0), (T.MUSIC_END, -200)])
    dry += air

    wet = convolve(send, reverb_ir(3.2, 5000))
    music = dry + wet * 0.55

    # Master automation: very low entry at 0:10, gentle build, clean stop at 0:28.
    music *= env_curve([
        (0, -200), (s0, -200), (s0 + 1.2, -10), (18.5, -7), (22.0, -6),
        (thin, -9), (27.1, -11), (T.MUSIC_END, -200), (T.DURATION, -200),
    ])
    return music


# ---------------------------------------------------------------- ambience

def wind():
    n = at(T.SHOTS[1][2] + 0.5)
    white = rng.standard_normal((2, n))
    brown = butter(np.cumsum(white, axis=1), "high", 60, 1)
    body = butter(brown, "band", [160, 900], 2)
    body /= np.abs(body).max()
    whistle = butter(white, "band", [1800, 3200], 2)
    whistle /= np.abs(whistle).max()
    t = np.arange(n) / SR
    gust = 0.65 + 0.35 * np.sin(2 * np.pi * 0.11 * t + 1.0) * np.sin(2 * np.pi * 0.047 * t + 0.3)
    w = body * gust + whistle * 0.05 * gust ** 3
    out = np.zeros((2, N))
    out[:, :n] = w * 0.55
    # Full on the ridge, pulled back on the basalt shot, gone by the screen insert.
    out *= env_curve([(0, -200), (0.35, 0), (7.4, 0), (8.2, -9), (11.4, -12), (12.0, -200), (T.DURATION, -200)])
    return out


def room_tone():
    x = butter(rng.standard_normal((2, N)), "band", [120, 2500], 1) * 0.004
    return x * env_curve([(0, -200), (16.4, -200), (16.8, 0), (23.2, 0), (23.6, -200), (T.DURATION, -200)])


# ---------------------------------------------------------------- voiceover

def read_wav(path):
    sr, x = wavfile.read(path)
    if x.dtype.kind == "i":
        x = x.astype(np.float64) / np.iinfo(x.dtype).max
    x = x.astype(np.float64)
    if x.ndim > 1:
        x = x.mean(axis=1)
    if sr != SR:
        g = np.gcd(sr, SR)
        x = signal.resample_poly(x, SR // g, sr // g)
    return x


def cut_line(src, ranges):
    """Splice [in, out] ranges (seconds) with 10 ms equal-power crossfades."""
    xf = int(0.010 * SR)
    out = np.zeros(0)
    for a, b in ranges:
        seg = src[at(a): at(b)].copy()
        fade = np.sin(np.linspace(0, np.pi / 2, xf)) ** 2
        seg[:xf] *= fade
        seg[-xf:] *= fade[::-1]
        if out.size:
            out[-xf:] += seg[:xf]
            out = np.concatenate([out, seg[xf:]])
        else:
            out = seg
    return out


def level_vo(x):
    x = butter(x, "high", 80, 2)
    loud = np.abs(x) > db(-40)
    rms = np.sqrt(np.mean(x[loud] ** 2)) if loud.any() else 1.0
    return x * db(-19) / rms


def build_vo(vo_dir):
    """Cut every line per manifest.voiceover.edits and place it per timeline.VO."""
    import json
    man = json.load(open(os.path.join(os.path.dirname(vo_dir), "manifest.json")))["voiceover"]
    sources = {}
    out = np.zeros((2, N))
    found = []
    for key, t0, _ in T.VO:
        src_name, ranges = man["edits"][key]
        p = os.path.join(vo_dir, src_name + ".wav")
        if not os.path.exists(p):
            print(f"  [audio] VO source missing, line skipped: {key} ({src_name}.wav)")
            continue
        if src_name not in sources:
            sources[src_name] = read_wav(p)
        x = level_vo(cut_line(sources[src_name], ranges))
        place(out, np.stack([x, x]), t0)
        found.append((key, t0, x.size / SR))
    return out, found


def sidechain(key, depth_db, attack=0.03, release=0.35):
    lvl = np.abs(key).max(axis=0)
    a = np.exp(-1 / (attack * SR))
    r = np.exp(-1 / (release * SR))
    # One-pole follower, vectorised in blocks for speed.
    blk = 240
    m = lvl[: lvl.size // blk * blk].reshape(-1, blk).max(axis=1)
    env = np.zeros_like(m)
    ab, rb = a ** blk, r ** blk
    for i in range(1, m.size):
        c = ab if m[i] > env[i - 1] else rb
        env[i] = c * env[i - 1] + (1 - c) * m[i]
    env = np.repeat(env, blk)
    env = np.pad(env, (0, N - env.size), mode="edge")
    amt = np.clip(env / 0.05, 0, 1)
    return db(-depth_db * amt)


# ---------------------------------------------------------------- mixdown

def limiter(x, ceiling_db=-1.0):
    """Look-ahead peak limiter on 4x-oversampled (true) peaks."""
    from scipy.ndimage import minimum_filter1d, uniform_filter1d
    ceil = db(ceiling_db)
    peak = np.abs(signal.resample_poly(x, 4, 1, axis=1)).max(axis=0)
    peak = peak[: x.shape[1] * 4].reshape(-1, 4).max(axis=1)
    look = int(0.005 * SR)
    g = 1.0 / np.maximum(peak / ceil, 1.0)
    g = minimum_filter1d(g, look * 2 + 1)
    g = uniform_filter1d(g, look)
    return x * g


def build(out_path, vo_dir):
    import pyloudnorm as pyln

    vo, found = build_vo(vo_dir)
    music = build_music()
    amb = wind() + room_tone()

    chirp = phone_speaker(nearby_chirp(660.0, 1320.0, 150, 0.22))
    fx = np.zeros((2, N))
    place(fx, chirp, T.SOUND_SEND_AT, gain=db(2))

    # The chirp is the only product sound, so the music clears out just before
    # it rather than reacting to it (02-SCRIPT Beat 4, 06-PROMPTS F mix note).
    c = T.SOUND_SEND_AT
    chirp_duck = env_curve([(0, 0), (c - 0.25, 0), (c - 0.05, -12), (c + 0.4, -12), (c + 0.9, 0), (T.DURATION, 0)])
    music_duck = sidechain(vo, 7) * chirp_duck
    amb_duck = sidechain(vo, 4)
    mix = vo + music * music_duck + amb * amb_duck + fx

    meter = pyln.Meter(SR)
    loud = meter.integrated_loudness(mix.T)
    mix *= db(-16.0 - loud)
    mix = limiter(mix, -1.0)
    mix[:, at(T.MUSIC_END + 0.05):] *= 0.0     # the last two seconds are silent
    wavfile.write(out_path, SR, mix.T.astype(np.float32))

    stems = {"music": music, "vo": vo}
    report = {k: round(meter.integrated_loudness(v.T), 1) if np.abs(v).max() > 0 else None
              for k, v in stems.items()}
    report["mix"] = round(meter.integrated_loudness(mix.T), 1)
    report["vo_lines"] = [(k, t, round(d, 2)) for k, t, d in found]
    return report


if __name__ == "__main__":
    here = os.path.dirname(os.path.abspath(__file__))
    r = build(os.path.join(here, "build", "mix.wav"), os.path.join(here, "inputs", "vo"))
    print(r)
