"""Draws the mix as a spectrogram and a short-term loudness curve (build/audio_qa.png)."""
import sys
import numpy as np
import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt
from scipy import signal
from scipy.io import wavfile
import timeline as T

path = sys.argv[1] if len(sys.argv) > 1 else "build/mix.wav"
sr, x = wavfile.read(path)
m = x.mean(axis=1)
f, t, S = signal.spectrogram(m, sr, nperseg=2048, noverlap=1536)
fig, ax = plt.subplots(2, 1, figsize=(16, 7), sharex=True, gridspec_kw={"height_ratios": [3, 1]})
ax[0].pcolormesh(t, f, 10 * np.log10(S + 1e-12), vmin=-120, vmax=-40, shading="auto", cmap="magma")
ax[0].set_yscale("symlog", linthresh=200); ax[0].set_ylim(30, 16000); ax[0].set_ylabel("Hz")
win = int(0.4 * sr); hop = int(0.05 * sr)
rms = [20 * np.log10(np.sqrt(np.mean(m[i:i + win] ** 2)) + 1e-9) for i in range(0, m.size - win, hop)]
ax[1].plot(np.arange(len(rms)) * hop / sr + 0.2, rms); ax[1].set_ylim(-60, -6); ax[1].set_ylabel("dB RMS 400ms"); ax[1].grid(alpha=.3)
for key, t0, text in T.VO:
    for a in ax: a.axvline(t0, color="cyan", lw=0.8, alpha=0.7)
    ax[0].text(t0, 12000, text[:14], color="cyan", fontsize=7)
for a in ax: a.axvline(T.SOUND_SEND_AT, color="lime", lw=1)
for s in T.SHOTS:
    for a in ax: a.axvline(s[1], color="white" if a is ax[0] else "k", lw=0.6, ls="--")
plt.tight_layout(); plt.savefig("build/audio_qa.png", dpi=80)
