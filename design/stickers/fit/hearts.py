"""Apple's heart (fitted on ❤️, heart-model.json) placed on other emoji: the heart eyes of 😍, the heart 😘
blows. Apple reuses one heart drawing, so each instance is the same layers under a similarity
transform (scale, turn, move), with a small colour gain and a soft shadow under it, fitted to Apple's
pixels."""
import json, math
import numpy as np
from scipy.optimize import least_squares
import fitkit as F

from paths import HERE
H = {k: (np.asarray(v) if isinstance(v, list) else v) for k, v in json.load(open(HERE + '/heart-model.json')).items()}
FACE_POS = [0, 0.55, 0.75, 0.9, 1]
GLOW_POS = [0.62, 0.75, 0.85, 0.95, 1]
C0 = np.array([256.0, 256.0])


def outer_path(v=H):
    return F.sym_path(v['o_top'], v['o_side'], v['o_bot'])


def heart_layers(v=H, gain=(1, 1, 1)):
    g = np.asarray(gain, float)
    col = lambda c: tuple(np.clip(np.asarray(c, float) * g, 0, 1))
    outer = F.sym_path(v['o_top'], v['o_side'], v['o_bot'])
    inner = F.sym_path(v['i_top'], v['i_side'], v['i_bot'])
    rc, fc, gc = v['rim_c'], v['face_c'], v['glow_c']
    rim = F.Grad('radial', rc, (rc[0], rc[1] + v['rim_r']), [(p, col(c)) for p, c in zip([0, 0.5, 0.8, 1], v['rim_cols'])])
    face = F.Grad('radial', fc, (fc[0], fc[1] + v['face_r']), [(p, col(c)) for p, c in zip(FACE_POS, v['face_cols'])], sy=v['face_sy'])
    gcol = tuple(v['glow_col'])
    glow = F.Grad('radial', gc, (gc[0], gc[1] + v['glow_r']), [(0, gcol), (1, gcol)], [(0, 0)] + list(zip(GLOW_POS, v['glow_a'])), sy=v['glow_sy'])
    nx, ny, nr, na = v['notch']
    notch = F.blob(nx, ny, nr, na, col(v['notch_col']))
    soft = [F.Stroke(F.Grad('linear', (0, 40), (0, 490), [(p, col(c)) for p, c in zip([0, 0.5, 1], v['soft_cols'])], opacity=a), w)
            for w, a in zip(v['soft_w'], v['soft_a'])]
    return [F.Layer('heart rim', outer, [rim]), F.Layer('heart', inner, [face, notch, glow] + soft)]


def xf(s, th, tx, ty):
    c, sn = math.cos(math.radians(th)), math.sin(math.radians(th))
    R = np.array([[c, -sn], [sn, c]]) * s
    return lambda p: (np.asarray(p, float) - C0) @ R.T + C0 + [tx, ty], (lambda d: np.asarray(d, float) @ R.T)


def xform_grad(g, fp, th):
    return F.Grad(g.kind, fp(g.p0), fp(g.p1), g.stops, g.alphas, g.opacity, g.angle + th, g.sx, g.sy)


def xform_layers(layers, s, th, tx, ty):
    fp, fv = xf(s, th, tx, ty)
    out = []
    for L in layers:
        P = F.Path(fp(L.path.v), fv(L.path.i), fv(L.path.o), L.path.closed)
        paints = []
        for g in L.paints:
            if isinstance(g, F.Stroke):
                paints.append(F.Stroke(xform_grad(g.grad, fp, th), g.width * s))
            else:
                paints.append(xform_grad(g, fp, th))
        out.append(F.Layer(L.name, P, paints, L.opacity))
    return out


class HeartInstance:
    def __init__(self, name, s, th, tx, ty):
        self.name = name
        self.q = np.array([s, th, tx, ty, -0.05, 0.15, 0.35, 0.8, 0.45, 0.1, 1.0, 1.0, 1.0, 0.75, 1.0])

    def layers(self, q=None):
        q = self.q if q is None else q
        s, th, tx, ty, sdx, sdy, sa, sr, sg, sb, gr, gg, gb, br, bsy = q
        hl = xform_layers(heart_layers(gain=(gr, gg, gb)), s, th, tx, ty)
        # a soft shadow: a round spot under the heart, offset (relative to the heart's size), fading out
        x0, y0, x1, y1 = hl[0].path.bounds()
        size = max(x1 - x0, y1 - y0)
        cx, cy = (x0 + x1) / 2 + sdx * size, (y0 + y1) / 2 + sdy * size
        r = max(br * size / 2 * 1.4, 4)
        col = (float(np.clip(sr, 0, 1)), float(np.clip(sg, 0, 1)), float(np.clip(sb, 0, 1)))
        spot = F.Grad('radial', (cx, cy), (cx, cy + r * bsy), [(0, col), (1, col)],
                      [(0, sa), (0.45, sa * 0.85), (0.7, sa * 0.4), (0.88, sa * 0.1), (1, 0)], sx=1 / max(bsy, 1e-3))
        shadow = F.Layer(self.name + ' shadow', F.ellipse_path(cx, cy, r, r * bsy, 8), [spot])
        for L in hl:
            L.name = self.name + ' ' + L.name.split(' ', 1)[-1] if L.name != 'heart' else self.name
        return [shadow] + hl


def fit_hearts(insts, below, above, ref, window=None, max_nfev=80):
    """Fit heart instances (similarity, shadow, gain) over `below` layers and under `above` layers."""
    target = ref

    def model(x):
        layers = list(below)
        k = 0
        for h in insts:
            layers += h.layers(x[k:k + 15]); k += 15
        return layers + list(above)
    w = np.ones((160, 160)) if window is None else window
    sel = w > 0

    def resid(x):
        img = F.render_soft(model(x))
        return ((img - target)[sel]).ravel()
    x0 = np.concatenate([h.q for h in insts])
    lo = np.concatenate([[0.05, -60, -400, -400, -0.5, -0.5, 0, 0, 0, 0, 0.7, 0.7, 0.7, 0.3, 0.5] for _ in insts])
    hi = np.concatenate([[1.2, 60, 400, 400, 0.5, 0.5, 1, 1, 1, 1, 1.3, 1.3, 1.3, 1.6, 2.0] for _ in insts])
    x0 = np.clip(x0, lo + 1e-6, hi - 1e-6)
    r = least_squares(resid, x0, bounds=(lo, hi), diff_step=1e-3, max_nfev=max_nfev, x_scale='jac')
    k = 0
    for h in insts:
        h.q = r.x[k:k + 15]; k += 15
    return model(r.x)


def init_from_mask(name, mask):
    """A starting similarity from a heart-shaped mask: scale from its size, position from its centre."""
    ys, xs = np.nonzero(mask)
    cx, cy = (xs.mean() + 0.5) * 3.2, (ys.mean() + 0.5) * 3.2
    w = (xs.max() - xs.min() + 1) * 3.2
    o = outer_path()
    x0, y0, x1, y1 = o.bounds()
    s = w / (x1 - x0)
    # the big heart's own centroid, scaled, should land on the mask's centroid
    pts = F.sample(o, 32)
    hc = pts.mean(0)
    return HeartInstance(name, s, 0.0, cx - (C0[0] + (hc[0] - C0[0]) * s), cy - (C0[1] + (hc[1] - C0[1]) * s))
