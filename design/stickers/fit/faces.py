"""Fit Apple's face emoji: the shared face disc plus each feature, segmented by colour and fitted with
fixed-anchor outlines (so poses morph) and Apple's shading.

  python3 faces.py <apple name> <spec name>      writes work/art/<apple name>.pkl and a comparison
"""
import json, os, pickle, sys
import numpy as np
from scipy import ndimage
import fitkit as F
from features import fit_shape

from paths import WORK
OUT = WORK + 'art/'
os.makedirs(OUT, exist_ok=True)
YY, XX = np.mgrid[0:160, 0:160]
R_IN = np.hypot(XX - 79.6, YY - 79.6)


def hsv(s):
    rgb = s[..., :3]
    mx, mn = rgb.max(-1), rgb.min(-1)
    sat = np.where(mx > 0, (mx - mn) / np.maximum(mx, 1e-9), 0)
    return mx, sat


def classes(s):
    v, sat = hsv(s)
    R, G, B = s[..., 0], s[..., 1], s[..., 2]
    a = s[..., 3] > 0.5
    face = R_IN < 70
    return {
        'brown': np.clip((0.9 - R) / 0.28, 0, 1) * (B < R) * a * face,
        'white': np.clip((0.3 - sat) / 0.15, 0, 1) * np.clip((v - 0.62) / 0.15, 0, 1) * a,
        'blue': np.clip((B - R - 0.05) / 0.15, 0, 1) * a,
        'red': np.clip((0.5 - G) / 0.15, 0, 1) * np.clip((R - 0.55) / 0.15, 0, 1) * (B < 0.5) * a,
        'black': np.clip((0.42 - v) / 0.2, 0, 1) * a,
    }


def comps(mask, min_px=8):
    lab, n = ndimage.label(mask > 0.5)
    out = []
    for k in range(1, n + 1):
        m = lab == k
        if m.sum() >= min_px:
            ys, xs = np.nonzero(m)
            out.append({'mask': m, 'cx': (xs.mean() + 0.5) * 3.2, 'cy': (ys.mean() + 0.5) * 3.2, 'n': int(m.sum())})
    return out


def outline_of(field, m, level=0.5, grow=2):
    region = ndimage.binary_dilation(m, iterations=grow)
    lines = F.contour(field * region, level)
    return lines[0]


def init_ellipse(pts, n):
    """An n-anchor ellipse over the outline's principal axes, starting at its left end."""
    c = pts.mean(0)
    cov = np.cov((pts - c).T)
    w, vec = np.linalg.eigh(cov)
    major = vec[:, 1]
    if major[0] < 0:
        major = -major
    ang = np.degrees(np.arctan2(major[1], major[0]))
    proj = (pts - c) @ np.column_stack([major, [-major[1], major[0]]])
    rx, ry = (proj[:, 0].max() - proj[:, 0].min()) / 2, (proj[:, 1].max() - proj[:, 1].min()) / 2
    mid = c + major * (proj[:, 0].max() + proj[:, 0].min()) / 2 + np.array([-major[1], major[0]]) * (proj[:, 1].max() + proj[:, 1].min()) / 2
    return F.ellipse_path(mid[0], mid[1], rx, max(ry, 2), n, rot=ang)


def fitted(field, comp, n=8):
    pts = outline_of(field, comp['mask'])
    p = fit_shape(init_ellipse(pts, n), pts)
    d = np.min(np.hypot(*(F.sample(p, 32)[:, None, :] - pts[None, :, :]).transpose(2, 0, 1)), 1).mean()
    return p, float(d)


# --- paint models ---------------------------------------------------------------------------------------
FEAT_POS = [0, 0.45, 0.75, 0.9, 1]


def feature_paint(P, pre, cols=('#A26408', '#9A5D07', '#84490A', '#6C3404', '#5E2A02')):
    """A brown feature: radial gradient (light middle, dark edge), a pale rim below, a shade above."""
    P.add(pre + 'cols', [F.rgb(c) for c in cols], 0, 1).add(pre + 'cdy', 0.0, -40, 40)
    P.add(pre + 'rim', [4.0, 0.9], [0, 0], [12, 1]).add(pre + 'rim_col', F.rgb('#FFF060'), 0, 1)
    P.add(pre + 'shade', [-3.0, 0.4], [-10, 0], [0, 1]).add(pre + 'shade_col', F.rgb('#D88A10'), 0, 1)


def feature_layers(name, path, v, pre):
    x0, y0, x1, y1 = path.bounds()
    cx, cy = (x0 + x1) / 2, (y0 + y1) / 2 + v[pre + 'cdy']
    rx, ry = max((x1 - x0) / 2, 1), max((y1 - y0) / 2, 1)
    g = F.Grad('radial', (cx, cy), (cx, cy + ry), list(zip(FEAT_POS, map(tuple, v[pre + 'cols']))), sx=rx / ry)
    dy_r, a_r = v[pre + 'rim']; dy_s, a_s = v[pre + 'shade']
    solid = lambda c, a: F.Grad('linear', (0, 0), (1, 0), [(0, tuple(c))], opacity=a)
    return [F.Layer(name + ' shade', path.moved(0, dy_s), [solid(v[pre + 'shade_col'], a_s)]),
            F.Layer(name + ' rim', path.moved(0, dy_r), [solid(v[pre + 'rim_col'], a_r)]),
            F.Layer(name, path, [g])]


def vertical_paint(P, pre, cols, n=4):
    P.add(pre + 'vcols', [F.rgb(c) for c in cols], 0, 1)


def vertical_layers(name, path, v, pre, extra=()):
    x0, y0, x1, y1 = path.bounds()
    cols = v[pre + 'vcols']
    g = F.Grad('linear', (0, y0), (0, y1), list(zip(np.linspace(0, 1, len(cols)), map(tuple, cols))))
    return [F.Layer(name, path, [g] + list(extra))]


def save(name, data):
    pickle.dump(data, open(OUT + name + '.pkl', 'wb'))


def pick(cs, x, y):
    return min(cs, key=lambda c: (c['cx'] - x) ** 2 + (c['cy'] - y) ** 2)
