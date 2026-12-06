"""Measures a glass menu opening and closing, frame by frame, from video frames.

Made to read Apple's own footage of the iOS 26 menu (WWDC25 "Meet Liquid Glass", the
toolbar demo at 5:10-5:19, 29.97 fps) and our Paparazzi films the same way, so the two can be
compared on one timeline. The footage itself is Apple's and stays out of the repo: extract
the frames locally (ffmpeg -ss 310 -to 320 -i wwdc2025-219_hd.mp4 -vsync 0 f%04d.png).

For each frame it finds the glass by what moved: edges that weren't there in a reference
frame (the screen before the menu opened), so the static toolbar and background drop out,
and keeps the box they fill. It also reads how white the glass is (the glow Liquid Glass
lights up with as it morphs) and how sharp the rows on it are.

    python3 design/liquidglass/menu_reference.py <frames dir> <ref> <first> <last> [x0,y0,x1,y1] [out.json]
"""
import json
import sys

import numpy as np
from PIL import Image
from scipy import ndimage


def luma(path):
    return np.asarray(Image.open(path).convert('L'), dtype=np.float32)


def edges(a):
    a = ndimage.gaussian_filter(a, 1.5)
    return np.hypot(ndimage.sobel(a, 0), ndimage.sobel(a, 1))


def measure(frames, ref, first, last, roi, threshold=14.0, min_run=4):
    x0, y0, x1, y1 = roi
    r = luma(f'{frames}/f{ref:04d}.png')[y0:y1, x0:x1]
    er = edges(r)
    out = []
    for i in range(first, last + 1):
        a = luma(f'{frames}/f{i:04d}.png')[y0:y1, x0:x1]
        new = (edges(a) - er) > threshold
        moved = np.abs(a - r) > 10
        mask = ndimage.binary_opening(new | moved, iterations=2)
        # the biggest blob of change is the glass (and what's on it)
        lab, n = ndimage.label(ndimage.binary_closing(mask, iterations=6))
        if n == 0:
            out.append({'frame': i})
            continue
        sizes = ndimage.sum(mask, lab, range(1, n + 1))
        k = int(np.argmax(sizes)) + 1
        blob = ndimage.binary_fill_holes(lab == k)
        ys, xs = np.nonzero(blob)
        rows = np.count_nonzero(blob, axis=1)
        cols = np.count_nonzero(blob, axis=0)
        top, bottom = ys.min(), ys.max()
        left, right = xs.min(), xs.max()
        inside = a[blob]
        out.append({
            'frame': i,
            'left': float(left + x0), 'top': float(top + y0),
            'right': float(right + x0), 'bottom': float(bottom + y0),
            'width': float(right - left), 'height': float(bottom - top),
            'area': float(blob.sum()),
            # how much of its box the shape fills: 1 a rectangle, 0.785 an ellipse
            'fill': float(blob.sum() / max(1.0, (right - left + 1) * (bottom - top + 1))),
            # widest row's place, top (0) to bottom (1): a drop or a balloon shows here
            'widest_at': float((np.argmax(rows[top:bottom + 1]) / max(1, bottom - top))),
            'white': float(np.mean(inside > 245)),
            'mean': float(inside.mean()),
            'sharp': float(np.mean(edges(a)[blob])),
        })
    return out


if __name__ == '__main__':
    frames, ref, first, last = sys.argv[1], int(sys.argv[2]), int(sys.argv[3]), int(sys.argv[4])
    roi = tuple(int(v) for v in sys.argv[5].split(',')) if len(sys.argv) > 5 else (0, 0, 1920, 1080)
    res = measure(frames, ref, first, last, roi)
    if len(sys.argv) > 6:
        json.dump(res, open(sys.argv[6], 'w'), indent=1)
    for m in res:
        if 'left' not in m:
            print(m['frame'], '-')
            continue
        print('{frame:4d}  L{left:6.0f} T{top:6.0f} R{right:6.0f} B{bottom:6.0f}  W{width:5.0f} H{height:5.0f}'
              '  fill {fill:.2f}  widest {widest_at:.2f}  white {white:.2f}  mean {mean:5.1f}  sharp {sharp:5.1f}'.format(**m))
