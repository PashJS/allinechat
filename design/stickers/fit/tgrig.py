"""Telegram's motion on our Apple-fitted art.

Telegram's animated emoji are rigs: null layers and shape layers parented to each other, each with keyed
transforms, and shapes whose paths change between keys. We keep that rig as it is (every transform key and
ease, every parent) and hang our drawings on it in place of Telegram's: each of our parts is bound to one of
Telegram's layers (and groups inside it) and drawn in that layer's own space, so it moves exactly as
Telegram's feature does. Where Telegram's feature also changes shape (a mouth opening, a stream swelling),
our part is warped the same way: a moving-least-squares map, linear in Telegram's path points, carries
every point of our drawing from where Telegram's shape was at rest to where it is at each frame, and the
gradients follow the map's local stretch.

  b = Build('sob')                     Telegram's sob rig, our 'sob' art
  b.place_face('base/Group 7/Group 6') our face disc onto Telegram's
  b.bind(['mouth', 'teeth'], 'mouth', group=['Group 1'], driver=['mouth/'], fit='box')
  doc = b.document()                   a Lottie document
"""
import math
import sys

import numpy as np

from tgeval import Anim, Transform

from paths import STICKERS as REPO, ANIM as ANIM_DIR  # noqa: F401 (ANIM_DIR is for tgrigs)
sys.path.insert(0, REPO)
from emojiart import Art, Layer, Path, Paint, gradient_item, group_item, shape_item, tr_item  # noqa: E402


# ---------------------------------------------------------------- geometry helpers

def map_shape_json(s, M):
    """A Lottie 'sh' item (static or keyed) with every vertex mapped by the affine M (handles by its linear part)."""
    import copy as _copy
    s = _copy.deepcopy(s)
    A, b = M[:2, :2], M[:2, 2]

    def one(p):
        v = np.array(p['v'], float).reshape(-1, 2)
        i = np.array(p['i'], float).reshape(-1, 2)
        o = np.array(p['o'], float).reshape(-1, 2)
        p['v'] = (v @ A.T + b).round(3).tolist()
        p['i'] = (i @ A.T).round(3).tolist()
        p['o'] = (o @ A.T).round(3).tolist()
    ks = s['ks']
    if ks.get('a') == 1 or (isinstance(ks.get('k'), list) and ks['k'] and isinstance(ks['k'][0], dict) and 't' in ks['k'][0]):
        for k in ks['k']:
            for key in ('s', 'e'):
                if key in k:
                    for p in k[key]:
                        one(p)
    else:
        one(ks['k'] if isinstance(ks['k'], dict) else ks['k'][0])
    return s


def bezier_samples(paths, K=8):
    """Points along world-space paths (absolute handles), K per segment: linear in the path data."""
    out = []
    for p in paths:
        v, i, o = p['v'], p['i'], p['o']
        n = len(v)
        if n == 0:
            continue
        segs = n if p['c'] else n - 1
        for k in range(segs):
            a, b = k, (k + 1) % n
            P0, P1, P2, P3 = v[a], o[a], i[b], v[b]
            for j in range(K):
                u = j / K
                out.append((1 - u) ** 3 * P0 + 3 * (1 - u) ** 2 * u * P1 + 3 * (1 - u) * u * u * P2 + u ** 3 * P3)
        if not p['c']:
            out.append(v[-1])
    return np.array(out, float).reshape(-1, 2)


def xf(M, P):
    return P @ M[:2, :2].T + M[:2, 2]


def mls_coeffs(P, V, alpha=1.0):
    """Moving least squares, affine (Schaefer et al. 2006), as a matrix: for controls P (m x 2) at rest and
    points V (n x 2), f(V) = C @ Q for the controls moved to Q. Exact at the controls, smooth between."""
    n, m = len(V), len(P)
    C = np.zeros((n, m))
    if m == 0:
        return C
    scale = max(np.ptp(P[:, 0]), np.ptp(P[:, 1]), 1.0)
    eps = (1e-4 * scale) ** 2
    for r in range(n):
        d2 = ((P - V[r]) ** 2).sum(1)
        j = int(np.argmin(d2))
        if d2[j] < 1e-12:
            C[r, j] = 1.0
            continue
        w = 1.0 / (d2 + eps) ** alpha
        W = w.sum()
        ps = (w @ P) / W
        ph = P - ps
        Mw = (ph * w[:, None]).T @ ph
        A = ((V[r] - ps) @ np.linalg.pinv(Mw)) @ (ph * w[:, None]).T
        C[r] = A + w / W
    return C


_EASES = None


def _ease_library():
    """A small library of bezier eases ((x1, y1), (x2, y2)) and their curves y(u) on a fine grid."""
    global _EASES
    if _EASES is None:
        from tgeval import _bezier_ease
        u = np.linspace(0, 1, 101)
        lib = [(((0.0, 0.0), (1.0, 1.0)), u.copy())]
        for x1 in (0.0, 0.17, 0.33, 0.5, 0.67):
            for y1 in (0.0, 0.17, 0.33, 0.5):
                for x2 in (0.33, 0.5, 0.67, 0.83, 1.0):
                    for y2 in (0.5, 0.67, 0.83, 1.0):
                        f = _bezier_ease(x1, y1, x2, y2)
                        lib.append((((x1, y1), (x2, y2)), np.array([f(x) for x in u])))
        _EASES = (u, lib)
    return _EASES


def rdp_eased(X, tol):
    """Frames to key (indices into X: frames x points x 2) so that every frame stays within tol of the keys,
    each stretch between kept keys following the ease that fits it best: returns the kept frame indices and,
    per kept key, the ease of the stretch that starts there."""
    F = len(X)
    u_grid, lib = _ease_library()
    curves = np.array([c for _, c in lib])
    eases = {}

    def fit(a, b):
        """Error and ease of keying a..b alone."""
        if b - a < 2:
            return 0.0, 'lin', None
        D = X[b] - X[a]
        DD = float((D * D).sum())
        mid = X[a + 1:b] - X[a]
        u = (np.arange(a + 1, b) - a) / (b - a)
        if DD < 1e-12:
            err = np.abs(mid).max(axis=(1, 2))
            return float(err.max()), 'lin', int(np.argmax(err))
        y = (mid * D).sum(axis=(1, 2)) / DD
        off = np.abs(mid - y[:, None, None] * D[None]).max(axis=(1, 2))
        dmax = float(np.abs(D).max())
        cu = np.array([np.interp(u, u_grid, c) for c in curves])           # eases x frames
        e = off[None, :] + dmax * np.abs(cu - y[None, :])
        k = int(np.argmin(e.max(axis=1)))
        err = e[k]
        return float(err.max()), lib[k][0], int(np.argmax(err))

    keep = {0, F - 1}

    def rec(a, b):
        err, ease, worst = fit(a, b)
        if err <= tol or b - a < 2:
            eases[a] = ease
            return
        mid = a + 1 + worst
        keep.add(mid)
        rec(a, mid)
        rec(mid, b)
    rec(0, F - 1)
    ks = sorted(keep)
    return ks, [eases.get(k, 'lin') for k in ks]


def path_arrays(path):
    v = np.array(path.v, float)
    return v, v + np.array(path.i, float), v + np.array(path.o, float)


def make_path(v, i, o, closed=True):
    return Path([tuple(p) for p in v], [tuple(p) for p in (i - v)], [tuple(p) for p in (o - v)], closed)


def map_layer(L, M):
    """Layer through a 3x3 affine matrix (paints exactly: linear gradients keep their stripes' true
    direction under shear, radial ones become ellipses)."""
    v, i, o = path_arrays(L.path)
    out = Layer.__new__(Layer)
    out.name, out.part, out.role, out.opacity = L.name, L.part, L.role, L.opacity
    out.path = make_path(xf(M, v), xf(M, i), xf(M, o), L.path.closed)
    out.paints = [paint_affine(p, M[:2, :2], M[:2, 2]) for p in L.paints]
    return out


def paint_affine(p, J, b):
    """A paint under x -> J x + b."""
    q = p.copy()
    p0 = np.array(p.p0, float)
    if p.kind == 'linear':
        d = np.array(p.p1, float) - p0
        L2 = d @ d
        q.p0 = tuple(J @ p0 + b)
        if L2 > 1e-12:
            g = np.linalg.solve(J.T, d) / L2
            d2 = g / (g @ g)
            q.p1 = tuple(J @ p0 + b + d2)
        else:
            q.p1 = q.p0
    else:
        r = math.hypot(p.p1[0] - p0[0], p.p1[1] - p0[1])
        a = math.radians(p.angle)
        E = np.array([[math.cos(a), -math.sin(a)], [math.sin(a), math.cos(a)]]) @ np.diag([p.sx, p.sy])
        U, S, Vt = np.linalg.svd(J @ E)
        c = J @ p0 + b
        q.p0 = tuple(c)
        q.p1 = (c[0] + r, c[1])
        q.sx, q.sy = float(S[0]), float(S[1])
        q.angle = math.degrees(math.atan2(U[1, 0], U[0, 0]))
        if abs(q.sx - q.sy) < 1e-3 * max(q.sx, 1e-6):
            q.p1 = (c[0] + r * q.sx, c[1])
            q.sx = q.sy = 1.0
            q.angle = 0.0
    if p.stroke:
        q.stroke = p.stroke * math.sqrt(abs(np.linalg.det(J)))
    return q


def gradient_param(p, X):
    """A paint's gradient position at points X (n x 2)."""
    p0 = np.array(p.p0, float)
    if p.kind == 'linear':
        d = np.array(p.p1, float) - p0
        return (X - p0) @ d / max(d @ d, 1e-12)
    r = math.hypot(p.p1[0] - p0[0], p.p1[1] - p0[1])
    a = math.radians(-p.angle)
    R = np.array([[math.cos(a), -math.sin(a)], [math.sin(a), math.cos(a)]])
    U = (X - p0) @ R.T / [p.sx, p.sy]
    return np.hypot(U[:, 0], U[:, 1]) / max(r, 1e-9)


def _stop_colour(stops, t):
    pos = [s[0] for s in stops]
    return tuple(float(np.interp(t, pos, [s[c] for s in stops])) for c in (1, 2, 3))


def clamped(L):
    """The layer with each gradient flattened beyond the range its own shape shows at rest: nothing changes
    at rest, but a shape warped beyond its old outline shows its edge colour, not colours meant to stay out
    of sight."""
    from matplotlib.path import Path as MPath
    v, i, o = path_arrays(L.path)
    outline = bezier_samples([dict(v=v, i=i, o=o, c=True)], 16)
    x0, y0 = outline.min(0)
    x1, y1 = outline.max(0)
    g = np.stack(np.meshgrid(np.linspace(x0, x1, 48), np.linspace(y0, y1, 48)), -1).reshape(-1, 2)
    inside = g[MPath(outline).contains_points(g)]
    X = np.vstack([outline, inside])
    out = Layer.__new__(Layer)
    out.__dict__.update(L.__dict__)
    out.paints = []
    for p in L.paints:
        if p.stroke:
            out.paints.append(p)
            continue
        t = gradient_param(p, X)
        lo, hi = float(t.min()), float(t.max())
        q = p.copy()
        if len(p.stops) > 1:
            st = []
            for s in p.stops:
                tt = min(max(s[0], lo), hi)
                st.append((s[0],) + _stop_colour(p.stops, tt))
            q.stops = st
        if p.alphas and len(p.alphas) > 1:
            pos = [a[0] for a in p.alphas]
            q.alphas = [(a[0], float(np.interp(min(max(a[0], lo), hi), pos, [b[1] for b in p.alphas]))) for a in p.alphas]
        out.paints.append(q)
    return out


# ---------------------------------------------------------------- Telegram's rig

class Build:
    def __init__(self, tg, art=None, op=None):
        self.A = Anim(tg, flat=True)
        self.art = Art.load(art or tg) if isinstance(art or tg, str) else art
        self.op = int(op or self.A.op)
        self.N = np.eye(3)                       # Apple space -> Telegram's canvas
        self.parts = []                          # our output shape layers, bottom first
        self.used = set()                        # Telegram layers to keep (as nulls)
        self.next_ind = 1000
        self._cache = {}
        self.copies = []

    # -- Telegram lookups
    def layer(self, name):
        hits = [l for l in self.A.root.layers if l.name == name]
        assert hits, f'no layer {name!r}: {[l.name for l in self.A.root.layers]}'
        return hits[0]

    def group_tr(self, layer, group):
        """The shape items of nested groups (names) inside a layer: their transforms, outermost first."""
        shapes = layer.shapes
        out = []
        for g in group:
            hit = [s for s in shapes if s['ty'] == 'gr' and s['nm'] == g]
            assert hit, f'no group {g!r} in {layer.name}'
            shapes = hit[0]['children']
            tr = next((s for s in shapes if s['ty'] == 'tr'), None)
            out.append(tr)
        return out

    def space(self, layer, group, t):
        """Matrix from the binding space (inside layer and its groups) to the canvas at frame t."""
        M = self.A.root.world(layer, t)
        for tr in self.group_tr(layer, group):
            if tr is not None:
                M = M @ tr['props']['tr'].matrix(t)
        return M

    def items(self, t):
        if t not in self._cache:
            self._cache[t] = self.A.items(t)
        return self._cache[t]

    def driver_points(self, names, t, K=8):
        """World points along the paths of Telegram's items whose names start with any of names."""
        paths = []
        for it in self.items(t):
            if any((n(it) if callable(n) else (it.name == n or it.name.startswith(n))) for n in names):
                if it.paint['ty'] in ('fl', 'gf'):
                    paths += it.paths
        return bezier_samples(paths, K)

    def driver_box(self, names, t):
        P = self.driver_points(names, t, 4)
        return P.min(0), P.max(0)

    def biggest_frame(self, layer):
        """The frame (while the layer shows) where its shapes cover the widest box: a good rest to bind to."""
        L = self.layer(layer)
        best = (-1.0, int(max(L.ip, 0)))
        for f in range(int(max(L.ip, 0)), int(min(L.op, self.op))):
            P = self.driver_points([layer + '/'], f, 4)
            if len(P):
                M = self.space(L, [], f)
                if abs(np.linalg.det(M[:2, :2])) < 1e-6:
                    continue
                best = max(best, (float(np.ptp(P[:, 0]) * np.ptp(P[:, 1])), f))
        return best[1]

    # -- placing our art
    def place(self, M):
        self.N = M

    def place_face(self, disc_item, t=0, centre=(256.25, 256.2), radius=232.1):
        """Our face disc onto Telegram's: same centre, same size."""
        it = [i for i in self.items(t) if i.name.startswith(disc_item)][0]
        P = np.vstack([p['v'] for p in it.paths])
        x0, y0 = P.min(0)
        x1, y1 = P.max(0)
        cx, cy, r = (x0 + x1) / 2, (y0 + y1) / 2, ((x1 - x0) + (y1 - y0)) / 4
        k = r / radius
        self.N = np.array([[k, 0, cx - k * centre[0]], [0, k, cy - k * centre[1]], [0, 0, 1]])
        return self.N

    def place_figure(self, t=0, skip=(), scale=None):
        """Our whole drawing onto Telegram's at rest: same centre, same size (mean of the width and height
        ratios of their boxes, or scale)."""
        P = np.vstack([np.vstack([p['v'] for p in it.paths]) for it in self.items(t)
                       if it.paint['ty'] in ('fl', 'gf') and it.opacity > 0.01 and not any(it.name.startswith(s) for s in skip)])
        (tx0, ty0), (tx1, ty1) = P.min(0), P.max(0)
        Q = np.vstack([np.array(L.path.v) for L in self.art.layers if L.role == 'body'])
        (ax0, ay0), (ax1, ay1) = Q.min(0), Q.max(0)
        k = scale or ((tx1 - tx0) / (ax1 - ax0) + (ty1 - ty0) / (ay1 - ay0)) / 2
        cx, cy, ax, ay = (tx0 + tx1) / 2, (ty0 + ty1) / 2, (ax0 + ax1) / 2, (ay0 + ay1) / 2
        self.N = np.array([[k, 0, cx - k * ax], [0, k, cy - k * ay], [0, 0, 1]])
        return self.N

    def our(self, parts):
        return [L for n in parts for L in self.art.part(n)]

    # -- binding
    def bind(self, parts, layer, group=(), driver=None, fit=None, fit_to=None, rest=0, alpha=1.0, K=8, tol=0.3,
             layers=None, opacity=None, name=None, margin=1.0, fit_role='body'):
        """Draw our parts in Telegram's layer (and groups), moved by its rig. driver: Telegram items whose
        shape changes warp ours (None: the shape is carried rigidly). fit: 'box' or 'scale' moves and sizes our
        parts onto the driver's box at rest ('box' also stretches), or a 3x3 matrix in canvas space; 'local'
        does it in the layer's own space, upright there whatever the layer's turn at rest (so every copy of a
        piece Telegram reuses sits the same way on it). margin scales the fitted part about its centre; fit_role
        names the layer whose outline is fitted (the outermost one where a part has a rim)."""
        L = self.layer(layer)
        group = list(group)
        ours = layers if layers is not None else self.our(parts)
        assert ours, f'no layers for {parts}'
        if fit == 'local':
            S0 = self.space(L, group, rest)
            P = xf(np.linalg.inv(S0), self.driver_points(fit_to or driver, rest, 4))
            (dx0, dy0), (dx1, dy1) = P.min(0), P.max(0)
            src = [clamped(x) for x in ours]
            first = [x for x in src if x.part == parts[0]] or src
            body = [x for x in first if x.role == 'body'] or first
            Q = np.vstack([np.array(x.path.v) for x in body])
            (ox0, oy0), (ox1, oy1) = Q.min(0), Q.max(0)
            s = math.sqrt((dx1 - dx0) * (dy1 - dy0) / max((ox1 - ox0) * (oy1 - oy0), 1e-9)) * margin
            Rl = np.array([[s, 0, (dx0 + dx1) / 2 - s * (ox0 + ox1) / 2], [0, s, (dy0 + dy1) / 2 - s * (oy0 + oy1) / 2], [0, 0, 1]])
            local = [map_layer(x, Rl) for x in src]
            entry = dict(parts=list(parts), layer=L, group=group, local=local, driver=driver, rest=rest, name=name or '+'.join(parts),
                         opacity=opacity, R=np.eye(3))
            if driver:
                self._warp(entry, alpha, K, tol)
            self.parts.append(entry)
            self.used.add(L.ind)
            return entry
        canvas = [map_layer(clamped(x), self.N) for x in ours]
        R = np.eye(3)
        if fit is not None and not isinstance(fit, str):
            R = np.asarray(fit, float)
        elif fit in ('box', 'scale', 'move'):
            assert fit_to or driver, 'fit needs a driver or fit_to'
            (dx0, dy0), (dx1, dy1) = self.driver_box(fit_to or driver, rest)
            first = [x for x in canvas if x.part == parts[0]] or canvas
            body = [x for x in first if x.role == fit_role] or first
            P = np.vstack([np.array(x.path.v) for x in body])
            (ox0, oy0), (ox1, oy1) = P.min(0), P.max(0)
            sx, sy = (dx1 - dx0) / (ox1 - ox0), (dy1 - dy0) / (oy1 - oy0)
            if fit == 'scale':
                sx = sy = math.sqrt(sx * sy)
            elif fit == 'move':
                sx = sy = 1.0
            sx, sy = sx * margin, sy * margin
            cxd, cyd, cxo, cyo = (dx0 + dx1) / 2, (dy0 + dy1) / 2, (ox0 + ox1) / 2, (oy0 + oy1) / 2
            R = np.array([[sx, 0, cxd - sx * cxo], [0, sy, cyd - sy * cyo], [0, 0, 1]])
        canvas = [map_layer(x, R) for x in canvas]
        S0 = self.space(L, group, rest)
        local = [map_layer(x, np.linalg.inv(S0)) for x in canvas]
        entry = dict(parts=list(parts), layer=L, group=group, local=local, driver=driver, rest=rest, name=name or '+'.join(parts),
                     opacity=opacity, R=R)
        if driver:
            self._warp(entry, alpha, K, tol)
        self.parts.append(entry)
        self.used.add(L.ind)
        return entry

    def exact_keys(self, L, group, driver):
        """When every driver path sits in this layer under the binding groups (with no moving transform in
        between) and all are keyed at the same times with the same eases, our warped points are exactly
        Telegram's keys mixed linearly: key them at those times with those eases. Else None."""
        base = '/'.join([L.name] + list(group))
        if any(callable(d) for d in driver):
            return None
        for d in driver:
            dd = d.rstrip('/')
            if (dd + '/').startswith(base + '/'):
                continue                                       # inside the binding groups
            if (base + '/').startswith(dd + '/'):
                # wider than the binding groups: fine only if the layer holds nothing else
                tops = [s for s in L.shapes if s['ty'] == 'gr']
                if group and len(tops) == 1 and tops[0]['nm'] == group[0]:
                    continue
            return None                                        # drivers elsewhere in the rig move on their own
        shapes = L.shapes
        for g in group:
            shapes = [s for s in shapes if s['ty'] == 'gr' and s['nm'] == g][0]['children']
        found = []

        def walk(items, names):
            for s in items:
                if s['ty'] == 'gr':
                    tr = next((x for x in s['children'] if x['ty'] == 'tr'), None)
                    sub = names + [s['nm']]
                    full = '/'.join([L.name] + group + sub)
                    if any(full.startswith(d.rstrip('/')) or d.rstrip('/').startswith(full) for d in driver):
                        if tr is not None and _moving(tr['props']['tr']):
                            found.append(None)
                        walk(s['children'], sub)
                elif s['ty'] == 'sh':
                    full = '/'.join([L.name] + group + names)
                    if any(full.startswith(d.rstrip('/')) or full + '/' == d for d in driver):
                        found.append(s['props']['ks'])
                elif s['ty'] in ('el', 'rc'):
                    found.append(None)
        walk(shapes, [])
        if not found or any(p is None for p in found):
            return None
        if any(p.static for p in found):
            if all(p.static for p in found):
                return [], []
            return None
        def sig(p):
            out = []
            for k in p.keys[:-1]:
                if k.get('h'):
                    out.append('hold')
                else:
                    o, i = k.get('o', {}), k.get('i', {})
                    g = lambda v: v[0] if isinstance(v, list) else v
                    out.append(((round(g(o.get('x', 0)), 4), round(g(o.get('y', 0)), 4)), (round(g(i.get('x', 1)), 4), round(g(i.get('y', 1)), 4))))
            return [k['t'] for k in p.keys], out
        t0, e0 = sig(found[0])
        sigs = [sig(p) for p in found]
        if any(s[0] != t0 for s in sigs):
            return None
        eases = []
        for j in range(len(e0)):
            es = [s[1][j] for s in sigs]
            if all(e == 'hold' for e in es):
                eases.append('hold')
                continue
            if any(e == 'hold' for e in es):
                return None
            arr = np.array([[e[0][0], e[0][1], e[1][0], e[1][1]] for e in es])
            if np.ptp(arr, axis=0).max() > 0.08:            # nearly the same ease everywhere (After Effects' speeds vary a hair)
                return None
            m = arr.mean(0)
            eases.append(((float(m[0]), float(m[1])), (float(m[2]), float(m[3]))))
        return t0, eases + [None]

    def _warp(self, e, alpha, K, tol):
        L, group, rest = e['layer'], e['group'], e['rest']
        ex = self.exact_keys(L, group, e['driver'])
        if ex is not None and ex[0]:
            frames, eases = list(ex[0]), list(ex[1])
            if rest not in frames:
                frames_all = sorted(set(frames) | {rest})
            else:
                frames_all = frames
        else:
            frames = frames_all = list(range(0, self.op + 1))
            eases = None
        q = {}
        for f in frames_all:
            t = f if f < self.op else 0.0                          # the loop's end is its start
            S = self.space(L, group, t)
            pts = self.driver_points(e['driver'], t, K)
            if abs(np.linalg.det(S[:2, :2])) < 1e-9:
                continue
            q[f] = xf(np.linalg.inv(S), pts)
        n0 = len(q[rest])
        good = [f for f in frames_all if f in q and len(q[f]) == n0]
        for f in frames_all:                                       # hidden (or collapsed) there: hold the nearest shape
            if f not in good:
                q[f] = q[min(good, key=lambda g: abs(g - f))]
        P0 = q[rest]
        # our points: every anchor and handle end, and three probes per layer for its local stretch
        pts, spans = [], []
        for x in e['local']:
            v, i, o = path_arrays(x.path)
            c = (v.min(0) + v.max(0)) / 2
            h = max(np.ptp(v[:, 0]), np.ptp(v[:, 1]), 1.0) * 0.25
            probe = np.array([c, c + [h, 0], c + [0, h]])
            spans.append((len(v), h))
            pts += [v, i, o, probe]
        V = np.vstack(pts)
        C = mls_coeffs(P0, V, alpha)
        X = np.array([C @ q[f] for f in frames])               # frames x points x 2
        e['spans'] = spans
        k = math.sqrt(abs(np.linalg.det(self.space(L, group, rest)[:2, :2]))) or 1.0
        if eases is not None:
            if len(frames) > 30 and np.median(np.diff(frames)) <= 3:
                # keyed every frame or two (a baked simulation): keep only the keys a straight line can't skip
                keys, es = rdp_eased(X, tol / k)
                e['frames'], e['X'], e['eases'] = [frames[j] for j in keys], X[keys], es
                return
            e['frames'], e['X'], e['eases'] = frames, X, eases
            return
        keys, eases = rdp_eased(X, tol / k)
        e['frames'] = [frames[j] for j in keys]
        e['X'] = X[keys]
        e['eases'] = eases

    # -- Telegram's colour changes on ours
    def paint_colours(self, names, t):
        """Every colour of Telegram's matching items at frame t (fills and gradient stops), in a fixed order."""
        out = []
        for it in self.items(t):
            if any(it.name == n or it.name.startswith(n) for n in names):
                p = it.paint
                if p['ty'] in ('fl', 'st'):
                    out.append(np.array(p['c'][:3], float))
                else:
                    out += [np.array(s[1:4], float) for s in p['stops']]
        return np.array(out).reshape(-1, 3)

    def colour_keys(self, names):
        """Telegram's colour key times for the matching items' paints, with the ease of the first colour
        keyed there ([(t, ease)]), or None if they never change."""
        keys = {}
        for l in self.A.root.layers:
            for n in names:
                if n.split('/')[0] == l.name:
                    def walk(items):
                        for s in items:
                            if s['ty'] == 'gr':
                                walk(s['children'])
                                continue
                            prop = s['props'].get('c') if s['ty'] in ('fl', 'st') else s['props'].get('g') if s['ty'] in ('gf', 'gs') else None
                            if prop is None or prop.static:
                                continue
                            for k in prop.keys:
                                if k['t'] in keys:
                                    continue
                                if k.get('h'):
                                    keys[k['t']] = 'hold'
                                elif 'o' in k and 'i' in k:
                                    g = lambda v: v[0] if isinstance(v, list) else v
                                    keys[k['t']] = ((g(k['o']['x']), g(k['o']['y'])), (g(k['i']['x']), g(k['i']['y'])))
                                else:
                                    keys[k['t']] = 'lin'
                    walk(l.shapes)
        return sorted(keys.items()) or None

    def recolour(self, entry, names, key_times=None, mode='gain'):
        """Our part's colours follow Telegram's: at each of Telegram's colour keys, the per-channel affine map
        that best carries Telegram's colours at rest onto its colours then is applied to every stop of ours."""
        times = key_times or self.colour_keys(names)
        if not times:
            return
        rest = entry['rest']
        C0 = self.paint_colours(names, rest)
        maps = []
        for t, ease in times:
            Ct = self.paint_colours(names, t)
            a, b = np.ones(3), np.zeros(3)
            for c in range(3):
                x, y = C0[:, c], Ct[:, c]
                if mode == 'gain' or np.ptp(x) < 0.05:
                    a[c] = (x @ y) / max(x @ x, 1e-9)
                else:
                    A = np.column_stack([x, np.ones_like(x)])
                    (a[c], b[c]), *_ = np.linalg.lstsq(A, y, rcond=None)
            maps.append((t, a, b, ease))
        entry['colour'] = maps

    # -- Telegram's own details, redrawn on ours
    def repaint(self, shapes, paint, layer, kinds=('fl', 'gf')):
        """Telegram's fills replaced by one of our gradients (a Paint in Apple space), placed on the drawing as
        it sits on Telegram's layer at rest. An elliptic gradient is a circle in a group scaled and turned, the
        paths (every key) mapped back into that group."""
        S0 = self.space(layer, [], 0)
        M = np.linalg.inv(S0) @ self.N
        P = paint_affine(paint, M[:2, :2], M[:2, 2])

        def group_matrix(items):
            tr = next((s for s in items if s.get('ty') == 'tr'), None)
            if tr is None:
                return np.eye(3)
            return Transform(tr).matrix(0)

        def walk(items, G):
            Gm = G @ group_matrix(items)
            has_fill = any(s.get('ty') in kinds for s in items)
            for s in items:
                if s.get('ty') == 'gr':
                    walk(s['it'], Gm)
            if not has_fill:
                return
            q = paint_affine(P, np.linalg.inv(Gm)[:2, :2], np.linalg.inv(Gm)[:2, 2])
            op = 100 * q.opacity
            if q.kind == 'radial' and (abs(q.sx - 1) > 1e-3 or abs(q.sy - 1) > 1e-3):
                c = np.array(q.p0)
                a = math.radians(q.angle)
                E = np.array([[math.cos(a), -math.sin(a)], [math.sin(a), math.cos(a)]]) @ np.diag([q.sx, q.sy])
                Einv = np.linalg.inv(E)
                Mi = np.eye(3)
                Mi[:2, :2] = Einv
                Mi[:2, 2] = c - Einv @ c
                inner = []
                for s in items:
                    if s.get('ty') == 'sh':
                        inner.append(map_shape_json(s, Mi))
                    elif s.get('ty') in kinds:
                        r = math.hypot(q.p1[0] - q.p0[0], q.p1[1] - q.p0[1])
                        circ = Paint({'kind': 'radial', 'p0': q.p0, 'p1': (q.p0[0] + r, q.p0[1]), 'stops': q.stops, 'alphas': q.alphas})
                        inner.append(gradient_item(circ, op))
                rest = [s for s in items if s.get('ty') not in ('sh',) + tuple(kinds) and s.get('ty') != 'tr']
                tr = [s for s in items if s.get('ty') == 'tr']
                items[:] = [group_item('ours', inner, tr_item(p=tuple(c), a=tuple(c), s=(100 * q.sx, 100 * q.sy), r=q.angle))] + rest + tr
            else:
                for k, s in enumerate(items):
                    if s.get('ty') in kinds:
                        items[k] = gradient_item(q, op)
        for s in shapes:
            if s.get('ty') == 'gr':
                walk(s['it'], np.eye(3))
        return shapes

    def copy(self, layer, groups=None, fit=None, colour=None, name=None, below=None, above=None, width=None, opacity=None, paint=None):
        """Telegram's shapes in one of its layers (the named groups, or all), with every key, drawn as our own
        layer on Telegram's rig: moved by fit (a canvas-space 3x3 matrix at rest, e.g. the registration of the
        part they sit on) and recoloured by colour(rgb) -> rgb. Drawn on top, or just below or above the
        named part."""
        import copy as _copy
        L = self.layer(layer)
        shapes = [_copy.deepcopy(s) for k, s in enumerate(L.d['shapes'])
                  if groups is None or (s.get('ty') == 'gr' and (s.get('nm') in groups or k in groups))]
        assert shapes, f'nothing to copy in {layer}'
        if paint is not None:
            shapes = self.repaint(shapes, paint, L)
        if colour is not None:
            def recolour(items):
                for s in items:
                    if s.get('ty') == 'gr':
                        recolour(s.get('it', []))
                    elif s.get('ty') in ('fl', 'st') and 'c' in s:
                        c = s['c']
                        if c.get('a') == 1:
                            for k in c['k']:
                                for key in ('s', 'e'):
                                    if key in k:
                                        k[key] = list(colour(k[key][:3])) + k[key][3:]
                        else:
                            c['k'] = list(colour(c['k'][:3])) + list(c['k'][3:])
            recolour(shapes)
        if width is not None:
            def widen(items):
                for s in items:
                    if s.get('ty') == 'gr':
                        widen(s.get('it', []))
                    elif s.get('ty') in ('st', 'gs') and 'w' in s:
                        w = s['w']
                        if w.get('a') == 1:
                            for k in w['k']:
                                for key in ('s', 'e'):
                                    if key in k:
                                        k[key] = [x * width for x in k[key]]
                        else:
                            w['k'] = [x * width for x in w['k']] if isinstance(w['k'], list) else w['k'] * width
            widen(shapes)
        if opacity is not None:
            shapes = [{'ty': 'gr', 'nm': 'fade', 'it': shapes + [tr_item(o=opacity)]}]
        if fit is not None:
            S0 = self.space(L, [], 0)
            R = np.linalg.inv(S0) @ np.asarray(fit, float) @ S0
            assert abs(R[0, 1]) < 1e-6 and abs(R[1, 0]) < 1e-6, 'copy fit must be a scale and a move in the layer'
            tr = tr_item(p=(R[0, 2], R[1, 2]), s=(100 * R[0, 0], 100 * R[1, 1]))
            shapes = [{'ty': 'gr', 'nm': 'fit', 'it': shapes + [tr]}]
        self.copies.append(dict(layer=L, shapes=shapes, name=name or 'tg ' + layer, below=below, above=above))
        self.used.add(L.ind)

    # -- output
    def _layer_items(self, e):
        """Our parts as Lottie items (top first), static or keyed through the warp."""
        out = []
        if 'frames' not in e:
            for x in reversed(e['local']):
                out += x.items(paints=self._stop_keys(e, x))
            return out
        frames, X, spans = e['frames'], e['X'], e['spans']
        off = 0
        per_layer = []
        for x, (n, h) in zip(e['local'], spans):
            seg = X[:, off:off + 3 * n + 3]
            off += 3 * n + 3
            per_layer.append((x, seg, n, h))
        for x, seg, n, h in reversed(per_layer):
            paths, paint_keys = [], {j: {'p0': [], 'p1': [], 'el': []} for j in range(len(x.paints))}
            for fi, f in enumerate(frames):
                v, i, o, pr = seg[fi, :n], seg[fi, n:2 * n], seg[fi, 2 * n:3 * n], seg[fi, 3 * n:]
                ease = e['eases'][fi] or 'lin'
                paths.append((f, make_path(v, i, o, x.path.closed), ease))
                J, b = layer_affine(x, v, i, o, pr, h)
                for j, p in enumerate(x.paints):
                    q = paint_affine(p, J, b)
                    paint_keys[j]['p0'].append((f, q.p0, ease))
                    paint_keys[j]['p1'].append((f, q.p1, ease))
                    paint_keys[j]['el'].append((f, q, ease))
            sk = self._stop_keys(e, x) or {}
            for j in paint_keys:
                paint_keys[j]['stops'] = (sk.get(j) or {}).get('stops')
            out += keyed_layer_items(x, paths, paint_keys)
        return out

    def _stop_keys(self, e, x):
        """Per paint, gradient stop keys following Telegram's colour changes (None when there are none)."""
        if 'colour' not in e:
            return None
        out = {}
        for j, p in enumerate(x.paints):
            keys = []
            for t, a, b, ease in e['colour']:
                keys.append((t, [(s[0],) + tuple(float(np.clip(s[1 + c] * a[c] + b[c], 0, 1)) for c in range(3)) for s in p.stops], ease))
            out[j] = {'stops': keys}
        return out

    def document(self, name='emoji', extra=None):
        """The Lottie document: Telegram's rig as null layers, our parts as shape layers on it."""
        A = self.A
        keep = set()
        for ind in self.used:
            l = A.root.by_ind[ind]
            while l is not None:
                keep.add(l.ind)
                l = A.root.by_ind.get(l.parent) if l.parent is not None else None
        layers = []
        order = list(self.parts)
        for c in self.copies:
            if c['below'] is not None:
                at = next(k for k, e in enumerate(order) if e.get('name') == c['below'])
            elif c.get('above') is not None:
                at = next(k for k, e in enumerate(order) if e.get('name') == c['above']) + 1
            else:
                at = len(order)
            order.insert(at, dict(copy=c, name=c['name']))
        for e in order:
            if 'copy' in e:
                c = e['copy']
                L = c['layer']
                layers.append({'ddd': 0, 'ind': self.next_ind, 'ty': 4, 'nm': c['name'], 'parent': L.ind, 'sr': 1,
                               'ks': {'o': L.d['ks'].get('o', {'a': 0, 'k': 100}), 'r': {'a': 0, 'k': 0}, 'p': {'a': 0, 'k': [0, 0, 0]},
                                      'a': {'a': 0, 'k': [0, 0, 0]}, 's': {'a': 0, 'k': [100, 100, 100]}},
                               'ao': 0, 'shapes': c['shapes'], 'ip': L.ip, 'op': L.op, 'st': 0, 'bm': 0})
                self.next_ind += 1
                continue
            L = e['layer']
            items = self._layer_items(e)
            for tr in reversed([g for g in self.group_tr(L, e['group'])]):
                items = [{'ty': 'gr', 'nm': 'tg group', 'it': items + [tr['it'] if tr else tr_item()]}]
            ks = {'o': L.d['ks'].get('o', {'a': 0, 'k': 100}) if e['opacity'] is None else e['opacity'],
                  'r': {'a': 0, 'k': 0}, 'p': {'a': 0, 'k': [0, 0, 0]}, 'a': {'a': 0, 'k': [0, 0, 0]}, 's': {'a': 0, 'k': [100, 100, 100]}}
            # our layer hangs on a copy of Telegram's layer (kept as a null), and borrows its opacity
            layers.append({'ddd': 0, 'ind': self.next_ind, 'ty': 4, 'nm': e['name'], 'parent': L.ind, 'sr': 1, 'ks': ks, 'ao': 0,
                           'shapes': items, 'ip': L.ip, 'op': L.op, 'st': 0, 'bm': 0})
            self.next_ind += 1
        if extra:
            layers += extra
        nulls = []
        for l in A.root.layers:
            if l.ind in keep:
                d = {'ddd': 0, 'ind': l.ind, 'ty': 3, 'nm': 'tg ' + l.name, 'sr': l.d.get('sr', 1), 'ks': l.d['ks'], 'ao': 0,
                     'ip': l.ip, 'op': l.op, 'st': l.st, 'bm': 0}
                if l.parent is not None:
                    d['parent'] = l.parent
                nulls.append(d)
        doc = {'v': '5.5.2', 'fr': A.fr, 'ip': 0, 'op': self.op, 'w': A.w, 'h': A.h, 'nm': name, 'ddd': 0, 'assets': [],
               'layers': list(reversed(layers)) + nulls, 'markers': []}
        return doc


def _moving(T):
    """Whether a transform (tgeval.Transform) has any keyed part."""
    props = [T.a, T.s, T.r, T.o, T.sk, T.sa] + (list(T.split) if T.split else [T.p])
    return any(p.p is not None and not p.static for p in props)


def layer_affine(x, v, i, o, pr, h):
    """The affine map that best carries a layer's rest outline (anchors and handle ends) onto its warped one,
    steadied by three probes around its centre: its paints follow it."""
    v0, i0, o0 = path_arrays(x.path)
    c0 = (v0.min(0) + v0.max(0)) / 2
    probe0 = np.array([c0, c0 + [h, 0], c0 + [0, h]])
    P0 = np.vstack([v0, i0, o0, probe0])
    P1 = np.vstack([v, i, o, pr])
    w = np.concatenate([np.ones(3 * len(v0)), np.full(3, 0.3 * math.sqrt(len(v0)))])
    A = np.column_stack([P0, np.ones(len(P0))]) * w[:, None]
    sol, *_ = np.linalg.lstsq(A, P1 * w[:, None], rcond=None)
    return sol[:2].T, sol[2]


def keyed_layer_items(x, paths, paint_keys):
    """One of our layers with keyed path and paints (top first); elliptic radial paints get a keyed group."""
    out = []
    for j, p in enumerate(x.paints):
        pk = paint_keys[j]
        op = 100 * p.opacity
        els = [q for _, q, _ in pk['el']]
        elliptic = p.kind == 'radial' and any(abs(q.sx - 1) > 1e-3 or abs(q.sy - 1) > 1e-3 for q in els)
        if elliptic:
            out.append(elliptic_keyed(f'{x.name} {j}', paths, pk['el'], op, pk.get('stops')))
        else:
            out.append(group_item(f'{x.name} {j}', [shape_item(paths), gradient_item(p, op, pk['p0'], pk['p1'], pk.get('stops'))]))
    out.reverse()
    if abs(x.opacity - 1) > 1e-4:
        return [group_item(x.name, out, tr_item(o=100 * x.opacity))]
    return out


def _unwrap(angles):
    out = []
    for a in angles:
        if out:
            while a - out[-1] > 90:
                a -= 180
            while a - out[-1] < -90:
                a += 180
        out.append(a)
    return out


def elliptic_keyed(name, paths, els, opacity, stop_keys=None):
    """A radial gradient that is an ellipse changing over time: a circle in a group whose scale and turn are
    keyed, the path keyed in the group's own space."""
    ang = _unwrap([q.angle for _, q, _ in els])
    r = math.hypot(els[0][1].p1[0] - els[0][1].p0[0], els[0][1].p1[1] - els[0][1].p0[1])
    loc = []
    for (f, P, e), (_, q, _), a in zip(paths, els, ang):
        cx, cy = q.p0
        ca, sa = math.cos(math.radians(-a)), math.sin(math.radians(-a))
        v, i, o = path_arrays(P)

        def to_local(Q):
            Q = Q - [cx, cy]
            Q = Q @ np.array([[ca, -sa], [sa, ca]]).T
            return Q / [q.sx, q.sy] + [cx, cy]
        loc.append((f, make_path(to_local(v), to_local(i), to_local(o), P.closed), e))
    c_keys = [(f, q.p0, e) for f, q, e in els]
    e_keys = [(f, (q.p0[0] + r, q.p0[1]), e) for f, q, e in els]
    s_keys = [(f, (100 * q.sx, 100 * q.sy), e) for f, q, e in els]
    r_keys = [(f, a, e) for (f, _, e), a in zip(els, ang)]
    p = els[0][1]
    circ = Paint({'kind': 'radial', 'p0': p.p0, 'p1': p.p1, 'stops': p.stops, 'alphas': p.alphas})
    item = gradient_item(circ, opacity, c_keys, e_keys, stop_keys)
    T = tr_item(p=c_keys, a=c_keys, s=s_keys, r=r_keys)
    return group_item(name, [shape_item(loc), item], T)
