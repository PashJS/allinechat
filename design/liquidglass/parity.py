"""Parity report: our glass against Kyant's, rendered by Android 14's Skia in Paparazzi.

The scratch Paparazzi project's ParityShots test draws every scene three times on the same
backdrop: with Kyant's backdrop library, with our engine, and with no glass ("plain"). This
script finds the glass's footprint (where either render differs from the plain backdrop),
measures the colour difference between Kyant's and ours there (CIE ΔE76), separately for the
interior and the rim band, and writes contact sheets: Kyant | ours | difference heat map.

    python3 design/liquidglass/parity.py <snapshots dir> [out dir]
"""
import glob
import os
import re
import sys

import numpy as np
import skia

# ΔE targets from the plan
INTERIOR_MEAN = 2.0
RIM_P99 = 8.0


def load(path):
    return skia.Image.open(path).toarray()[:, :, :3].astype(np.float64) / 255.0


def lab(rgb):
    lin = np.where(rgb <= 0.04045, rgb / 12.92, ((rgb + 0.055) / 1.055) ** 2.4)
    m = np.array([[0.4124, 0.3576, 0.1805], [0.2126, 0.7152, 0.0722], [0.0193, 0.1192, 0.9505]])
    xyz = lin @ m.T / np.array([0.95047, 1.0, 1.08883])
    f = np.where(xyz > 216 / 24389, np.cbrt(xyz), (24389 / 27 * xyz + 16) / 116)
    return np.stack([116 * f[..., 1] - 16, 500 * (f[..., 0] - f[..., 1]), 200 * (f[..., 1] - f[..., 2])], -1)


def delta_e(a, b):
    return np.sqrt(((lab(a) - lab(b)) ** 2).sum(-1))


def erode(mask, n):
    out = mask.copy()
    for _ in range(n):
        out = out & np.roll(out, 1, 0) & np.roll(out, -1, 0) & np.roll(out, 1, 1) & np.roll(out, -1, 1)
    return out


def heat(d):
    """0 black, 4 blue, 8 yellow, 16+ red."""
    t = np.clip(d / 16.0, 0, 1)[..., None]
    lo = np.array([0.05, 0.1, 0.6]) * np.clip(t * 4, 0, 1)
    mid = np.array([1.0, 0.85, 0.1])
    hi = np.array([1.0, 0.1, 0.1])
    return np.where(t < 0.5, lo + (mid - lo) * np.clip(t * 2 - 0.25, 0, 1), mid + (hi - mid) * (t * 2 - 1))


def to_image(arr):
    a = (np.clip(arr, 0, 1) * 255).astype(np.uint8)
    rgba = np.concatenate([a, np.full(a.shape[:2] + (1,), 255, np.uint8)], -1)
    return skia.Image.fromarray(np.ascontiguousarray(rgba))


def main():
    src = sys.argv[1]
    out = sys.argv[2] if len(sys.argv) > 2 else os.path.join(os.path.dirname(os.path.abspath(__file__)), 'out', 'parity')
    os.makedirs(out, exist_ok=True)
    files = glob.glob(os.path.join(src, '*ParityShots*.png'))
    pairs = {}
    for f in files:
        m = re.search(r'_([a-z]+)-([a-z]+)-(kyant|ours|plain)\.png$', f)
        if m:
            pairs.setdefault((m.group(1), m.group(2)), {})[m.group(3)] = f
    rows = []
    sheets = {}
    ok = True
    for (scene, bg), p in sorted(pairs.items()):
        if len(p) < 3:
            continue
        k, o, plain = load(p['kyant']), load(p['ours']), load(p['plain'])
        d = delta_e(k, o)
        foot = (delta_e(k, plain) > 1.5) | (delta_e(o, plain) > 1.5)
        inner = erode(foot, 12)
        rim = foot & ~inner
        im = d[inner].mean() if inner.any() else 0.0
        rp = np.percentile(d[rim], 99) if rim.any() else 0.0
        good = im <= INTERIOR_MEAN and rp <= RIM_P99
        ok &= good
        rows.append('%-8s %-6s interior mean ΔE %5.2f   rim p99 ΔE %5.1f   %s' % (scene, bg, im, rp, 'ok' if good else 'OFF'))
        sheets.setdefault(scene, []).append((k, o, heat(d)))
    for scene, trip in sheets.items():
        h, w = trip[0][0].shape[:2]
        canvas = np.ones((h * len(trip), w * 3, 3))
        for i, (k, o, hm) in enumerate(trip):
            canvas[i * h:(i + 1) * h, :w] = k
            canvas[i * h:(i + 1) * h, w:2 * w] = o
            canvas[i * h:(i + 1) * h, 2 * w:] = hm
        to_image(canvas).save(os.path.join(out, 'parity-%s.png' % scene), skia.kPNG)
    report = '\n'.join(rows)
    print(report)
    print('all within target' if ok else 'NOT within target')
    open(os.path.join(out, 'report.txt'), 'w').write(report + '\n')


if __name__ == '__main__':
    main()
