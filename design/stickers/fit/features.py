"""Fitting Apple's face features (eyes, brows, mouths) on top of the shared face disc.

A feature is a closed path with a fixed number of anchors, so that its poses morph. Its paint is
Apple's: a radial gradient lighter in the middle and darkening to a thin dark edge, a pale crescent
showing below it (the feature's path moved down, under it) and a faint shade above it (moved up)."""
import json, pickle
import numpy as np
from scipy import ndimage
from scipy.optimize import least_squares
import fitkit as F


def darkness(s, lo=0.62, hi=0.92):
    """How much a pixel belongs to a brown feature (0..1): the face keeps its red near full, the
    features drop it."""
    yy, xx = np.mgrid[0:160, 0:160]
    inside = np.hypot(xx - 79.6, yy - 79.6) < 68
    return np.clip((hi - s[..., 0]) / (hi - lo), 0, 1) * inside * (s[..., 3] > 0.5)


def components(mask, min_px=8):
    lab, n = ndimage.label(mask > 0.5)
    out = []
    for k in range(1, n + 1):
        m = lab == k
        if m.sum() >= min_px:
            ys, xs = np.nonzero(m)
            out.append((m, (xs.mean() + 0.5) * 3.2, (ys.mean() + 0.5) * 3.2))
    return out


def free_path_params(P, name, path):
    """Anchors and handles of a path as free parameters."""
    P.add(name + '_v', path.v).add(name + '_i', path.i).add(name + '_o', path.o)


def path_of(v, name):
    return F.Path(v[name + '_v'], v[name + '_i'], v[name + '_o'])


def fit_shape(path, target_pts, smooth_w=0.02):
    """Fit a path's anchors and handles to outline points; a little pull keeps handles balanced."""
    P = F.Params()
    free_path_params(P, 'p', path)
    n = len(path)

    def extra(v):
        i, o = v['p_i'], v['p_o']
        # handles stay roughly opposite (smooth anchors) and of sensible length
        return smooth_w * np.concatenate([(i + o).ravel()])
    F.fit_outline(P, lambda v: path_of(v, 'p'), target_pts, extra=extra, max_nfev=400)
    return path_of(P.unpack(P.x0()), 'p')


def feature_layers(name, path, v, prefix):
    """The layers of one feature from its fitted paint values."""
    dy_rim, rim_col, rim_a, dy_top, top_col, top_a = v[prefix + 'rim']
    cols = v[prefix + 'cols']
    x0, y0, x1, y1 = path.bounds()
    cx, cy = (x0 + x1) / 2, (y0 + y1) / 2 + v[prefix + 'cdy']
    rx, ry = max((x1 - x0) / 2, 1), max((y1 - y0) / 2, 1)
    g = F.Grad('radial', (cx, cy), (cx, cy + ry), list(zip(POS, map(tuple, cols))), sx=rx / ry)
    return [F.Layer(name + ' shade', path.moved(0, dy_top), [F.Grad('linear', (0, 0), (1, 0), [(0, tuple(top_col))], opacity=top_a)]),
            F.Layer(name + ' rim', path.moved(0, dy_rim), [F.Grad('linear', (0, 0), (1, 0), [(0, tuple(rim_col))], opacity=rim_a)]),
            F.Layer(name, path, [g])]


POS = [0, 0.45, 0.75, 0.9, 1]
