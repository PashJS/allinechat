"""Fit vector art to Apple's emoji.

A scene is a list of layers, bottom first. A layer is a closed bezier path filled by a stack of
gradients (bottom first), each a linear or radial gradient (radial ones may be elliptical) with colour
stops and opacity stops, exactly the fills the ACS player draws. Scenes are drawn with Skia in float
precision on a 512 px canvas ("Apple space": Apple's 160 px image spans 0..512) and compared with
Apple's image, premultiplied.
"""
import glob
import math

import numpy as np
import skia
from PIL import Image
from scipy.optimize import least_squares

from paths import APPLE as REF
SPACE = 512.0


# --- reference images ----------------------------------------------------------------------------
def apple(name, size=160):
    """Apple's image as premultiplied float RGBA (size, size, 4)."""
    path = glob.glob(REF + name + '_*.png')[0]
    im = Image.open(path).convert('RGBA')
    if size != 160:
        im = im.resize((size, size), Image.LANCZOS)
    a = np.asarray(im).astype(np.float32) / 255
    a[..., :3] *= a[..., 3:]
    return a


def straight(a):
    """Premultiplied RGBA to straight RGBA."""
    out = a.copy()
    al = np.maximum(a[..., 3:], 1e-6)
    out[..., :3] = np.where(a[..., 3:] > 1e-6, a[..., :3] / al, 0)
    return out


def hexc(rgb):
    return '#%02X%02X%02X' % tuple(int(round(float(np.clip(v, 0, 1)) * 255)) for v in rgb)


def rgb(h):
    h = h.lstrip('#')
    return tuple(int(h[k:k + 2], 16) / 255 for k in (0, 2, 4))


# --- paths -----------------------------------------------------------------------------------------------
class Path:
    """A bezier path: anchors v (n, 2), in handles i and out handles o relative to their anchors."""

    def __init__(self, v, i=None, o=None, closed=True):
        self.v = np.asarray(v, float).reshape(-1, 2)
        n = len(self.v)
        self.i = np.zeros((n, 2)) if i is None else np.asarray(i, float).reshape(-1, 2)
        self.o = np.zeros((n, 2)) if o is None else np.asarray(o, float).reshape(-1, 2)
        self.closed = closed

    def __len__(self):
        return len(self.v)

    def sk(self, M=None):
        v, i, o = self.v, self.i, self.o
        if M is not None:
            f = lambda p: (M[0] * p[0] + M[1] * p[1] + M[2], M[3] * p[0] + M[4] * p[1] + M[5])
        else:
            f = lambda p: (p[0], p[1])
        p = skia.Path()
        n = len(v)
        p.moveTo(*f(v[0]))
        for k in range(n if self.closed else n - 1):
            a, b = k, (k + 1) % n
            p.cubicTo(*f(v[a] + o[a]), *f(v[b] + i[b]), *f(v[b]))
        if self.closed:
            p.close()
        return p

    def map(self, fn):
        """Every anchor and handle end moved by fn (an (n, 2) -> (n, 2) function)."""
        v = fn(self.v)
        return Path(v, fn(self.v + self.i) - v, fn(self.v + self.o) - v, self.closed)

    def moved(self, dx, dy):
        return self.map(lambda p: p + [dx, dy])

    def mirrored(self, axis=256.0):
        return self.map(lambda p: np.column_stack([2 * axis - p[:, 0], p[:, 1]]))

    def bounds(self):
        pts = np.vstack([self.v, self.v + self.i, self.v + self.o])
        return pts[:, 0].min(), pts[:, 1].min(), pts[:, 0].max(), pts[:, 1].max()

    def svg(self, nd=1):
        f = lambda x: f'{round(float(x), nd):g}'
        n = len(self.v)
        d = f'M {f(self.v[0][0])} {f(self.v[0][1])}'
        for k in range(n if self.closed else n - 1):
            a, b = k, (k + 1) % n
            c1, c2 = self.v[a] + self.o[a], self.v[b] + self.i[b]
            d += f' C {f(c1[0])} {f(c1[1])} {f(c2[0])} {f(c2[1])} {f(self.v[b][0])} {f(self.v[b][1])}'
        return d + (' Z' if self.closed else '')


def ellipse_path(cx, cy, rx, ry, n=8, rot=0.0, start=math.pi):
    """An ellipse through n anchors, from its left end along its lower side (clockwise on screen)."""
    h = 4 / 3 * math.tan(math.pi / (2 * n))
    c, s = math.cos(math.radians(rot)), math.sin(math.radians(rot))
    v, i, o = [], [], []
    for k in range(n):
        a = start - 2 * math.pi * k / n
        x, y = rx * math.cos(a), ry * math.sin(a)
        dx, dy = rx * math.sin(a) * h, -ry * math.cos(a) * h
        v.append((cx + x * c - y * s, cy + x * s + y * c))
        o.append((dx * c - dy * s, dx * s + dy * c))
        i.append((-(dx * c - dy * s), -(dx * s + dy * c)))
    return Path(v, i, o)


def smooth_path(points, closed=True, tension=1.0, sharp=()):
    """A smooth path through points (Catmull-Rom handles); points in `sharp` get none."""
    pts = np.asarray(points, float)
    n = len(pts)
    i, o = np.zeros((n, 2)), np.zeros((n, 2))
    for k in range(n):
        if k in sharp:
            continue
        a, b = (pts[k - 1], pts[(k + 1) % n]) if closed else (pts[max(k - 1, 0)], pts[min(k + 1, n - 1)])
        t = tension[k] if isinstance(tension, (list, tuple, np.ndarray)) else tension
        h = (b - a) * t / 6
        o[k], i[k] = h, -h
    return Path(pts, i, o, closed)


# --- paints --------------------------------------------------------------------------------------------
class Grad:
    """A gradient fill. Linear: from p0 to p1. Radial: centre p0, radius |p1 - p0|, optionally an
    ellipse: turned by `angle` and scaled by (sx, sy) about p0. stops [(pos, (r, g, b))], alphas
    [(pos, a)] (none: opaque), opacity 0..1."""

    def __init__(self, kind, p0, p1, stops, alphas=(), opacity=1.0, angle=0.0, sx=1.0, sy=1.0):
        self.kind, self.p0, self.p1 = kind, np.asarray(p0, float), np.asarray(p1, float)
        self.stops = [(float(p), tuple(map(float, c))) for p, c in stops]
        self.alphas = [(float(p), float(a)) for p, a in alphas]
        self.opacity, self.angle, self.sx, self.sy = float(opacity), float(angle), float(sx), float(sy)

    def merged(self):
        """Colour and opacity stops merged at the union of their positions, as the ACS player does."""
        def at(lst, x):
            if x <= lst[0][0]:
                return np.asarray(lst[0][1], float)
            for (pa, va), (pb, vb) in zip(lst, lst[1:]):
                if x <= pb:
                    u = 0 if pb == pa else (x - pa) / (pb - pa)
                    return np.asarray(va, float) + (np.asarray(vb, float) - np.asarray(va, float)) * u
            return np.asarray(lst[-1][1], float)
        stops = sorted(self.stops)
        alphas = sorted(self.alphas)
        pos = sorted(set([p for p, _ in stops] + [p for p, _ in alphas]))
        out = []
        for x in pos:
            c = at(stops, x)
            a = float(at([(p, (v,)) for p, v in alphas], x)[0]) if alphas else 1.0
            out.append((min(1, max(0, x)), np.clip(c, 0, 1), min(1, max(0, a))))
        return out

    def shader(self):
        m = self.merged()
        colors = [skia.Color4f(float(c[0]), float(c[1]), float(c[2]), float(a)) for _, c, a in m]
        pos = [float(p) for p, _, _ in m]
        if len(colors) == 1:
            colors, pos = colors * 2, [0.0, 1.0]
        if self.kind == 'linear':
            return skia.GradientShader.MakeLinear([skia.Point(*self.p0), skia.Point(*self.p1)], colors, pos)
        r = float(np.hypot(*(self.p1 - self.p0)))
        M = skia.Matrix()
        if self.angle or self.sx != 1 or self.sy != 1:
            cx, cy = map(float, self.p0)
            M.preTranslate(cx, cy)
            M.preRotate(self.angle)
            M.preScale(self.sx, self.sy)
            M.preTranslate(-cx, -cy)
        return skia.GradientShader.MakeRadial(skia.Point(*self.p0), max(r, 1e-3), colors, pos, skia.TileMode.kClamp, 0, M)


class Layer:
    def __init__(self, name, path, paints, opacity=1.0):
        self.name, self.path, self.paints, self.opacity = name, path, list(paints), opacity


# --- drawing ---------------------------------------------------------------------------------------------
_surfaces = {}


def render(layers, size=160):
    """The scene as premultiplied float RGBA (size, size, 4)."""
    if size not in _surfaces:
        info = skia.ImageInfo.Make(size, size, skia.ColorType.kRGBA_F32_ColorType, skia.AlphaType.kPremul_AlphaType)
        _surfaces[size] = skia.Surface.MakeRaster(info)
    surf = _surfaces[size]
    c = surf.getCanvas()
    c.clear(skia.Color4f(0, 0, 0, 0))
    c.save()
    c.scale(size / SPACE, size / SPACE)
    for L in layers:
        sp = L.path.sk()
        for g in L.paints:
            p = skia.Paint(AntiAlias=True)
            if isinstance(g, Stroke):
                p.setStyle(skia.Paint.kStroke_Style)
                p.setStrokeWidth(g.width)
                p.setStrokeJoin(skia.Paint.kRound_Join)
                p.setStrokeCap(skia.Paint.kRound_Cap)
                g = g.grad
            p.setShader(g.shader())
            p.setAlphaf(max(0.0, min(1.0, g.opacity * L.opacity)))
            c.drawPath(sp, p)
    c.restore()
    img = surf.makeImageSnapshot()
    arr = np.frombuffer(img.tobytes(), dtype=np.float32).reshape(size, size, 4) if hasattr(img, 'tobytes') else None
    if arr is None:
        arr = img.toarray(colorType=skia.ColorType.kRGBA_F32_ColorType)
    return np.array(arr, dtype=np.float32)


def coverage(path, size=160):
    """A path's antialiased coverage (0..1) on the size grid."""
    return render([Layer('m', path, [Grad('linear', (0, 0), (1, 0), [(0, (1, 1, 1))])])], size)[..., 3]


# --- comparing -------------------------------------------------------------------------------------------
def error(a, b, mask=None):
    """Mean absolute difference in 0..255 units over premultiplied RGBA (and its 99th percentile)."""
    d = np.abs(a - b).mean(-1) * 255
    if mask is not None:
        d = d[mask > 0.5]
    return float(d.mean()), float(np.percentile(d, 99))


def side_by_side(scene_img, ref_img, out, zoom=3, labels=('Apple', 'ours', 'difference x4')):
    """Apple | ours | the difference, each enlarged, on white."""
    def white(a):
        s = straight(a)
        return s[..., :3] * s[..., 3:] + (1 - s[..., 3:])
    A, B = white(ref_img), white(scene_img)
    D = np.clip(np.abs(ref_img - scene_img).max(-1, keepdims=True) * 4, 0, 1)
    D = np.concatenate([D, D * 0.3, D * 0.3], -1)
    D = 1 - D + np.concatenate([np.zeros_like(D[..., :1]), D[..., :1] * 0.7, D[..., :1] * 0.7], -1) * 0
    tiles = [A, B, 1 - np.clip(np.abs(ref_img - scene_img).max(-1, keepdims=True) * 4, 0, 1).repeat(3, -1)]
    h, w = A.shape[:2]
    canvas = np.ones((h, w * 3 + 8, 3))
    for k, t in enumerate(tiles):
        canvas[:, k * (w + 4):k * (w + 4) + w] = t
    im = Image.fromarray((np.clip(canvas, 0, 1) * 255).astype(np.uint8)).resize(((w * 3 + 8) * zoom, h * zoom), Image.NEAREST)
    im.save(out)


# --- parameters ------------------------------------------------------------------------------------------
class Params:
    """Named blocks of parameters packed into one vector, with bounds."""

    def __init__(self):
        self.blocks = []

    def add(self, name, value, lo=-np.inf, hi=np.inf):
        value = np.atleast_1d(np.asarray(value, float))
        lo = np.broadcast_to(np.asarray(lo, float), value.shape).ravel()
        hi = np.broadcast_to(np.asarray(hi, float), value.shape).ravel()
        v = value.ravel().copy()
        v = np.clip(v, lo, hi)
        self.blocks.append((name, value.shape, v, lo.astype(float), hi.astype(float)))
        return self

    def x0(self):
        return np.concatenate([b[2] for b in self.blocks])

    def bounds(self):
        return np.concatenate([b[3] for b in self.blocks]), np.concatenate([b[4] for b in self.blocks])

    def unpack(self, x):
        out, k = {}, 0
        for name, shape, v, _, _ in self.blocks:
            n = v.size
            out[name] = x[k:k + n].reshape(shape) if shape != (1,) else x[k]
            k += n
        return out

    def update(self, x):
        k = 0
        new = []
        for name, shape, v, lo, hi in self.blocks:
            n = v.size
            new.append((name, shape, np.array(x[k:k + n]), lo, hi))
            k += n
        self.blocks = new


def fit(params, model, target, weight=None, size=160, max_nfev=200, extra=None, verbose=1, diff_step=1e-3):
    """Least squares: the rendered model against the target (premultiplied RGBA), pixels weighted."""
    x0 = params.x0()
    lo, hi = params.bounds()
    x0 = np.clip(x0, lo + 1e-9, hi - 1e-9)
    w = np.ones(target.shape[:2]) if weight is None else weight
    sel = w > 0
    ws = np.sqrt(w[sel])[:, None]

    def residual(x):
        img = render(model(params.unpack(x)), size)
        r = ((img - target)[sel] * ws).ravel()
        if extra is not None:
            r = np.concatenate([r, extra(params.unpack(x))])
        return r
    res = least_squares(residual, x0, bounds=(lo, hi), max_nfev=max_nfev, verbose=verbose, x_scale='jac', diff_step=diff_step)
    params.update(res.x)
    return res


# --- symmetric paths -------------------------------------------------------------------------------------
def mirror_vec(h):
    return np.array([-h[0], h[1]])


def sym_path(top, side, bottom, axis=256.0):
    """A path symmetric about x = axis, clockwise from its top point on the axis.
    top: (y, ox, oy): the top anchor and its out handle (the in handle mirrors it).
    side: anchors down the right side, each (x, y, angle, lin, lout): a smooth anchor whose tangent
          points `angle` degrees from +x in the direction of travel.
    bottom: (y, ix, iy): the bottom anchor and its in handle (the out handle mirrors it)."""
    V, I, O = [], [], []
    ty, tox, toy = top
    V.append((axis, ty)); O.append((tox, toy)); I.append(tuple(mirror_vec((tox, toy))))
    right = []
    for x, y, ang, lin, lout in side:
        d = np.array([math.cos(math.radians(ang)), math.sin(math.radians(ang))])
        right.append((np.array([x, y]), -d * lin, d * lout))
    for p, i, o in right:
        V.append(tuple(p)); I.append(tuple(i)); O.append(tuple(o))
    by, bix, biy = bottom
    V.append((axis, by)); I.append((bix, biy)); O.append(tuple(mirror_vec((bix, biy))))
    for p, i, o in reversed(right):
        V.append((2 * axis - p[0], p[1])); I.append(tuple(mirror_vec(o))); O.append(tuple(mirror_vec(i)))
    return Path(V, I, O)


# --- outlines ----------------------------------------------------------------------------------------------
def contour(mask, level=0.5, up=4, blur=0.0):
    """Sub-pixel isolines of a 160 px mask, as point arrays in 512 px space, longest first."""
    from scipy import ndimage
    import contourpy
    m = ndimage.zoom(np.asarray(mask, float), up, order=3)
    if blur:
        m = ndimage.gaussian_filter(m, blur * up)
    m = np.pad(m, 2)
    lines = contourpy.contour_generator(z=m).lines(level)
    out = []
    for L in lines:
        pts = (np.asarray(L) - 2 + 0.5) / up      # in source pixels (pixel edges at integers)
        out.append(pts * (SPACE / mask.shape[0]))
    out.sort(key=lambda p: -len(p))
    return out


def sample(path, per=24):
    """Points along a path, `per` per segment."""
    v, i, o = path.v, path.i, path.o
    n = len(v)
    t = np.linspace(0, 1, per, endpoint=False)[:, None]
    pts = []
    for k in range(n if path.closed else n - 1):
        a, b = k, (k + 1) % n
        p0, p1, p2, p3 = v[a], v[a] + o[a], v[b] + i[b], v[b]
        u = 1 - t
        pts.append(u ** 3 * p0 + 3 * u * u * t * p1 + 3 * u * t * t * p2 + t ** 3 * p3)
    return np.vstack(pts)


def fit_outline(params, build, target_pts, max_nfev=300, verbose=0, extra=None):
    """Fit a path (build(values) -> Path) to target outline points: each target point to the nearest
    point on the path, and each path point to the nearest target point."""
    from scipy.spatial import cKDTree
    tree = cKDTree(target_pts)
    x0 = params.x0()
    lo, hi = params.bounds()
    x0 = np.clip(x0, lo + 1e-9, hi - 1e-9)

    def residual(x):
        P = build(params.unpack(x))
        s = sample(P, 32)
        d1, _ = tree.query(s)
        d2, _ = cKDTree(s).query(target_pts)
        r = np.concatenate([d1 / np.sqrt(len(s)), d2 / np.sqrt(len(target_pts))])
        if extra is not None:
            r = np.concatenate([r, extra(params.unpack(x))])
        return r
    res = least_squares(residual, x0, bounds=(lo, hi), max_nfev=max_nfev, verbose=verbose, x_scale='jac')
    params.update(res.x)
    P = build(params.unpack(res.x))
    s = sample(P, 32)
    d2, _ = cKDTree(s).query(target_pts)
    return res, float(d2.mean()), float(d2.max())


def subset(params, prefix):
    """The blocks of params whose names start with prefix, as their own Params (sharing values)."""
    sub = Params()
    sub.blocks = [b for b in params.blocks if b[0].startswith(prefix)]
    return sub


def merge(params, sub):
    names = {b[0]: b for b in sub.blocks}
    params.blocks = [names.get(b[0], b) for b in params.blocks]


# --- cutting a path ----------------------------------------------------------------------------------------
def _split(p0, p1, p2, p3, t):
    """De Casteljau: the two halves of a cubic at t."""
    a, b, c = p0 + (p1 - p0) * t, p1 + (p2 - p1) * t, p2 + (p3 - p2) * t
    d, e = a + (b - a) * t, b + (c - b) * t
    f = d + (e - d) * t
    return (p0, a, d, f), (f, e, c, p3)


def _cross_y(p0, p1, p2, p3, y):
    """Parameters in [0, 1] where a cubic crosses height y."""
    ys = np.array([p0[1], p1[1], p2[1], p3[1]]) - y
    # cubic in Bernstein form -> power form
    a = -ys[0] + 3 * ys[1] - 3 * ys[2] + ys[3]
    b = 3 * ys[0] - 6 * ys[1] + 3 * ys[2]
    c = -3 * ys[0] + 3 * ys[1]
    d = ys[0]
    roots = np.roots([a, b, c, d]) if abs(a) > 1e-12 else (np.roots([b, c, d]) if abs(b) > 1e-12 else np.roots([c, d]))
    return sorted(float(r.real) for r in roots if abs(r.imag) < 1e-9 and -1e-9 <= r.real <= 1 + 1e-9)


def cut_above(path, y):
    """The part of a closed path above the line at height y (smaller y), closed along the line.
    Assumes the line crosses the outline exactly twice."""
    v, i, o = path.v, path.i, path.o
    n = len(v)
    segs = [(v[k], v[k] + o[k], v[(k + 1) % n] + i[(k + 1) % n], v[(k + 1) % n]) for k in range(n)]
    pieces, crossings = [], []
    for k, s in enumerate(segs):
        ts = _cross_y(*s, y)
        if not ts:
            pieces.append((k, s, s[0][1] < y))
            continue
        rest, t0 = s, 0.0
        for t in ts:
            u = (t - t0) / (1 - t0) if t0 < 1 else 0
            a, rest = _split(*rest, u)
            pieces.append((k, a, (a[0][1] + a[3][1]) / 2 < y))
            crossings.append(len(pieces))
            t0 = t
        pieces.append((k, rest, (rest[0][1] + rest[3][1]) / 2 < y))
    keep = [p for p in pieces if p[2]]
    # rotate so the kept run starts right after a crossing
    idx = [k for k, p in enumerate(pieces) if p[2] and not pieces[k - 1][2]]
    start = idx[0]
    run = []
    for k in range(len(pieces)):
        p = pieces[(start + k) % len(pieces)]
        if not p[2]:
            break
        run.append(p[1])
    V, I, O = [run[0][0]], [np.zeros(2)], []
    for s in run:
        O.append(s[1] - s[0])
        V.append(s[3]); I.append(s[2] - s[3])
    O.append(np.zeros(2))                 # the straight line back along y
    return Path(np.array(V), np.array(I), np.array(O))


def offset_points(path, d, per=64):
    """Points of a closed path moved d px inward (positive d) along its normals (clockwise path)."""
    v, i, o = path.v, path.i, path.o
    n = len(v)
    t = np.linspace(0, 1, per, endpoint=False)[:, None]
    pts, nrm = [], []
    for k in range(n):
        a, b = k, (k + 1) % n
        p0, p1, p2, p3 = v[a], v[a] + o[a], v[b] + i[b], v[b]
        u = 1 - t
        p = u ** 3 * p0 + 3 * u * u * t * p1 + 3 * u * t * t * p2 + t ** 3 * p3
        dp = 3 * u * u * (p1 - p0) + 6 * u * t * (p2 - p1) + 3 * t * t * (p3 - p2)
        L = np.maximum(np.hypot(dp[:, 0], dp[:, 1]), 1e-9)[:, None]
        tn = dp / L
        pts.append(p); nrm.append(np.column_stack([-tn[:, 1], tn[:, 0]]))   # inward for a clockwise (y-down) path
    pts, nrm = np.vstack(pts), np.vstack(nrm)
    # (-ty, tx) points inwards on a clockwise (y-down) outline; flip it for an anticlockwise one
    area = 0.5 * np.sum(pts[:, 0] * np.roll(pts[:, 1], -1) - np.roll(pts[:, 0], -1) * pts[:, 1])
    if area < 0:
        nrm = -nrm
    return pts + nrm * d


# --- light and shade that follow an edge -------------------------------------------------------------------
PROFILE = [(0, 1.0), (0.25, 0.86), (0.5, 0.5), (0.75, 0.16), (1, 0.0)]     # a soft blob: opacity by radius


def blob(cx, cy, r, alpha, col):
    """A soft round spot: `col` at `alpha` in its middle, fading to nothing at radius r."""
    return Grad('radial', (cx, cy), (cx + max(r, 0.5), cy), [(0, col), (1, col)], [(p, alpha * a) for p, a in PROFILE])


def arc_points(path, per=48):
    """Points along a closed path with their unit inward normals and arc-length fractions."""
    pts = sample(path, per)
    nxt = np.roll(pts, -1, 0)
    prv = np.roll(pts, 1, 0)
    tn = nxt - prv
    tn /= np.maximum(np.hypot(tn[:, 0], tn[:, 1]), 1e-9)[:, None]
    nrm = np.column_stack([-tn[:, 1], tn[:, 0]])
    seg = np.hypot(*(nxt - pts).T)
    s = np.concatenate([[0], np.cumsum(seg)[:-1]]) / seg.sum()
    return pts, nrm, s


def chain(path, s_list, d_list, r_list, a_list, col):
    """Blobs along a path: at arc fractions s, moved d px inwards, radius r, opacity a."""
    pts, nrm, s = arc_points(path)
    out = []
    for sk, dk, rk, ak in zip(s_list, d_list, r_list, a_list):
        j = int(np.argmin(np.abs((s - sk + 0.5) % 1 - 0.5)))
        c = pts[j] + nrm[j] * dk
        out.append(blob(c[0], c[1], rk, float(np.clip(ak, 0, 1)), col))
    return out


def spline(ctrl, n):
    """n values following control values (evenly spaced), smoothly (Catmull-Rom)."""
    ctrl = np.asarray(ctrl, float)
    m = len(ctrl)
    out = []
    for k in range(n):
        u = k / max(n - 1, 1) * (m - 1)
        j = min(int(u), m - 2)
        t = u - j
        p0, p1, p2, p3 = ctrl[max(j - 1, 0)], ctrl[j], ctrl[j + 1], ctrl[min(j + 2, m - 1)]
        out.append(0.5 * (2 * p1 + (-p0 + p2) * t + (2 * p0 - 5 * p1 + 4 * p2 - p3) * t * t + (-p0 + 3 * p1 - 3 * p2 + p3) * t ** 3))
    return np.array(out)


# --- an exact renderer for fitting -----------------------------------------------------------------------
# Skia rounds gradient stops and edge coverage to 8 bits, which hides small parameter changes from the
# optimiser. This renderer is smooth in every parameter: coverage comes from the signed distance to the
# outline (a one-pixel ramp), and gradients are evaluated in float.
from matplotlib.path import Path as MPath
from scipy.spatial import cKDTree

_grids = {}


def _grid(size):
    if size not in _grids:
        k = SPACE / size
        ys, xs = np.mgrid[0:size, 0:size]
        _grids[size] = np.column_stack([(xs.ravel() + 0.5) * k, (ys.ravel() + 0.5) * k])
    return _grids[size]


def soft_coverage(path, size=160, per=40):
    """Antialiased coverage of a closed path: 1 inside, 0 outside, a one-pixel linear ramp across
    the edge from the exact distance to the outline."""
    k = SPACE / size
    pts = sample(path, per)
    G = _grid(size)
    inside = MPath(np.vstack([pts, pts[:1]])).contains_points(G)
    tree = cKDTree(pts)
    d, j = tree.query(G, distance_upper_bound=1.5 * k)
    cov = inside.astype(float)
    near = np.isfinite(d)
    if near.any():
        idx = np.nonzero(near)[0]
        P0 = G[idx]
        jj = j[idx]
        n = len(pts)
        best = np.full(len(idx), np.inf)
        for off in (-1, 0):
            a, b = pts[(jj + off) % n], pts[(jj + off + 1) % n]
            ab = b - a
            t = np.clip(((P0 - a) * ab).sum(1) / np.maximum((ab * ab).sum(1), 1e-12), 0, 1)
            q = a + ab * t[:, None]
            best = np.minimum(best, np.hypot(*(P0 - q).T))
        sd = np.where(inside[idx], best, -best) / k        # signed distance in pixels, positive inside
        cov[idx] = np.clip(0.5 + sd, 0, 1)
    return cov.reshape(size, size)


def _field(g, size):
    """A gradient's colour (size*size, 3) and opacity (size*size,) over the pixel grid."""
    return _field_at(g, _grid(size))


def _field_at(g, G):
    """A gradient's colour (n, 3) and opacity (n,) at points G (n, 2)."""
    p0, p1 = g.p0, g.p1
    if g.kind == 'linear':
        ab = p1 - p0
        t = ((G - p0) @ ab) / max(float(ab @ ab), 1e-12)
    else:
        q = G - p0
        if g.angle or g.sx != 1 or g.sy != 1:
            c, s = math.cos(math.radians(-g.angle)), math.sin(math.radians(-g.angle))
            q = np.column_stack([q[:, 0] * c - q[:, 1] * s, q[:, 0] * s + q[:, 1] * c])
            q = q / [g.sx, g.sy]
        t = np.hypot(q[:, 0], q[:, 1]) / max(float(np.hypot(*(p1 - p0))), 1e-9)
    t = np.clip(t, 0, 1)
    m = g.merged()
    pos = np.array([p for p, _, _ in m])
    cols = np.array([c for _, c, _ in m])
    al = np.array([a for _, _, a in m])
    if len(pos) == 1:
        return np.repeat(cols, len(t), 0), np.full(len(t), al[0])
    C = np.column_stack([np.interp(t, pos, cols[:, ch]) for ch in range(3)])
    A = np.interp(t, pos, al)
    return C, A


_cov_cache = {}


def cached_coverage(path, size):
    key = (size, path.v.tobytes(), path.i.tobytes(), path.o.tobytes(), path.closed)
    c = _cov_cache.get(key)
    if c is None:
        if len(_cov_cache) > 4000:
            _cov_cache.clear()
        c = _cov_cache[key] = soft_coverage(path, size).ravel()
    return c


def render_soft(layers, size=160):
    """The scene as premultiplied float RGBA, smooth in every parameter."""
    acc = np.zeros((size * size, 4))
    for L in layers:
        cov = cached_coverage(L.path, size)
        on = cov > 0
        if not on.any():
            continue
        for g in L.paints:
            if isinstance(g, Stroke):
                sc = _stroke_coverage(L.path, g.width, size)
                son = sc > 0
                C, A = _field(g.grad, size)
                a = (A * g.grad.opacity * L.opacity * sc)[son][:, None]
                acc[son, :3] = acc[son, :3] * (1 - a) + C[son] * a
                acc[son, 3:] = acc[son, 3:] * (1 - a) + a
                continue
            C, A = _field(g, size)
            a = (A * g.opacity * L.opacity * cov)[on][:, None]
            acc[on, :3] = acc[on, :3] * (1 - a) + C[on] * a
            acc[on, 3:] = acc[on, 3:] * (1 - a) + a
    return acc.reshape(size, size, 4).astype(np.float32)


def fit_soft(params, model, target, weight=None, size=160, max_nfev=200, extra=None, verbose=0, diff_step=None):
    """fit() with the smooth renderer."""
    x0 = params.x0()
    lo, hi = params.bounds()
    x0 = np.clip(x0, lo + 1e-9, hi - 1e-9)
    w = np.ones(target.shape[:2]) if weight is None else weight
    sel = w > 0
    ws = np.sqrt(w[sel])[:, None]

    def residual(x):
        img = render_soft(model(params.unpack(x)), size)
        r = ((img - target)[sel] * ws).ravel()
        if extra is not None:
            r = np.concatenate([r, extra(params.unpack(x))])
        return r
    res = least_squares(residual, x0, bounds=(lo, hi), max_nfev=max_nfev, verbose=verbose, x_scale='jac',
                        diff_step=diff_step if diff_step is not None else 1e-4)
    params.update(res.x)
    return res


# --- soft light and shade, picked greedily ------------------------------------------------------------------
def _profile(d):
    """The blob opacity profile at normalised distance d (0 centre, 1 edge), as PROFILE draws it."""
    xs = np.array([p for p, _ in PROFILE]); ys = np.array([a for _, a in PROFILE])
    return np.interp(np.clip(d, 0, 1), xs, ys)


def spot_field(layers, idx, target, colours, k_max=24, size=160, radii=(30, 50, 80, 130), step=0.5,
               edge=True, min_gain=0.002, verbose=True, upper_alpha=None):
    """Add up to k_max soft spots to layers[idx]: each a round blob of one of `colours`, fitted to the
    target where this layer shows. Candidates sit on grids (spacing = radius * step) and along the
    layer's outline; each round adds the candidate that removes the most error, then all chosen
    opacities are solved again (bounded least squares). Returns the spots (Grads) in order."""
    from scipy.optimize import lsq_linear
    L = layers[idx]
    G = _grid(size)
    cov = cached_coverage(L.path, size)
    above = render_soft(layers[idx + 1:], size)[..., 3].ravel() if upper_alpha is None else upper_alpha
    sel = (cov > 0.98) & (above < 0.02)
    B = render_soft(layers[:idx + 1], size).reshape(-1, 4)[:, :3]
    T = target.reshape(-1, 4)[:, :3]
    pix = np.nonzero(sel)[0]
    Pp = G[pix]
    r = (T[pix] - B[pix])
    tree = cKDTree(Pp)
    x0, y0, x1, y1 = L.path.bounds()
    cands = []
    for R in radii:
        sp = R * step
        for cy in np.arange(y0 - R * 0.3, y1 + R * 0.3 + 1e-6, sp):
            for cx in np.arange(x0 - R * 0.3, x1 + R * 0.3 + 1e-6, sp):
                cands.append((cx, cy, R))
        if edge:
            pts, nrm, s = arc_points(L.path, 64)
            per = max(1, int(sp / 2 / max(np.hypot(*(pts[1] - pts[0])), 1e-6)))
            for j in range(0, len(pts), per):
                for off in (0.0, R * 0.35):
                    c = pts[j] + nrm[j] * off
                    cands.append((c[0], c[1], R))
    cols = [np.asarray(c, float) for c in colours]
    basis = {}

    def column(k, ci):
        key = (k, ci)
        if key not in basis:
            cx, cy, R = cands[k]
            ids = tree.query_ball_point((cx, cy), R)
            if not ids:
                basis[key] = None
            else:
                ids = np.array(ids)
                phi = _profile(np.hypot(Pp[ids, 0] - cx, Pp[ids, 1] - cy) / R)
                basis[key] = (ids, phi[:, None] * (cols[ci][None, :] - B[pix][ids]))
        return basis[key]
    chosen, alphas = [], np.zeros(0)
    resid = r.copy()
    base_err = float((r ** 2).sum())
    for it in range(k_max):
        best, best_gain = None, 0.0
        for k in range(len(cands)):
            for ci in range(len(cols)):
                if (k, ci) in chosen:
                    continue
                c = column(k, ci)
                if c is None:
                    continue
                ids, b = c
                num = float((b * resid[ids]).sum())
                if num <= 0:
                    continue
                den = float((b * b).sum())
                gain = num * num / max(den, 1e-12)
                if gain > best_gain:
                    best, best_gain = (k, ci), gain
        if best is None or best_gain < min_gain * base_err:
            break
        chosen.append(best)
        # solve all chosen opacities again
        A = np.zeros((len(pix) * 3, len(chosen)))
        for j, (k, ci) in enumerate(chosen):
            ids, b = column(k, ci)
            for ch in range(3):
                A[ids * 3 + ch, j] = b[:, ch]
        sol = lsq_linear(A, r.ravel(), bounds=(0, 1), method='bvls')
        alphas = sol.x
        resid = r - (A @ alphas).reshape(-1, 3)
        if verbose:
            print(f'  spot {len(chosen):2}: radius {cands[best[0]][2]:5.0f} colour {best[1]}  error {float((resid ** 2).sum()) / base_err:.3f}')
    spots = []
    for (k, ci), a in zip(chosen, alphas):
        if a < 0.01:
            continue
        cx, cy, R = cands[k]
        spots.append(blob(cx, cy, R, float(a), tuple(cols[ci])))
    return spots


def compare_big(layers, name, out, size=400):
    """Apple's image (enlarged smoothly) beside ours drawn at that size, on white."""
    from PIL import Image as I
    a = I.open(glob.glob(REF + name + '_*.png')[0]).convert('RGBA').resize((size, size), I.BICUBIC)
    bg = I.new('RGBA', (size, size), 'white'); bg.alpha_composite(a)
    ours = straight(render(layers, size))
    o = (ours[..., :3] * ours[..., 3:] + (1 - ours[..., 3:]))
    oi = I.fromarray((np.clip(o, 0, 1) * 255).astype(np.uint8))
    canvas = I.new('RGB', (size * 2 + 10, size), 'white')
    canvas.paste(bg.convert('RGB'), (0, 0)); canvas.paste(oi, (size + 10, 0))
    canvas.save(out)


# --- strokes ---------------------------------------------------------------------------------------------
class Stroke:
    """A stroke of the layer's path, `width` px wide (512 px space), painted with a gradient."""

    def __init__(self, grad, width):
        self.grad, self.width = grad, float(width)
        self.opacity = grad.opacity


def _stroke_coverage(path, width, size):
    k = SPACE / size
    pts = sample(path, 40)
    G = _grid(size)
    tree = cKDTree(pts)
    reach = width / 2 + 1.5 * k
    d, j = tree.query(G, distance_upper_bound=reach)
    cov = np.zeros(len(G))
    near = np.isfinite(d)
    if near.any():
        idx = np.nonzero(near)[0]
        P0, jj, n = G[idx], j[idx], len(pts)
        best = np.full(len(idx), np.inf)
        for off in (-1, 0):
            a, b = pts[(jj + off) % n], pts[(jj + off + 1) % n]
            ab = b - a
            t = np.clip(((P0 - a) * ab).sum(1) / np.maximum((ab * ab).sum(1), 1e-12), 0, 1)
            best = np.minimum(best, np.hypot(*(P0 - (a + ab * t[:, None])).T))
        cov[idx] = np.clip((width / 2 - best) / k + 0.5, 0, 1)
    return cov


def inset_path(path, dist_fn, build, params, per=64):
    """The path moved inwards by dist_fn(point) px (a function of position), refitted to the same
    topology: build(values) -> Path from params (a Params starting at the path's own values)."""
    v, i, o = path.v, path.i, path.o
    n = len(v)
    t = np.linspace(0, 1, per, endpoint=False)[:, None]
    pts, nrm = [], []
    for k in range(n):
        a, b = k, (k + 1) % n
        p0, p1, p2, p3 = v[a], v[a] + o[a], v[b] + i[b], v[b]
        u = 1 - t
        p = u ** 3 * p0 + 3 * u * u * t * p1 + 3 * u * t * t * p2 + t ** 3 * p3
        dp = 3 * u * u * (p1 - p0) + 6 * u * t * (p2 - p1) + 3 * t * t * (p3 - p2)
        L = np.maximum(np.hypot(dp[:, 0], dp[:, 1]), 1e-9)[:, None]
        tn = dp / L
        pts.append(p); nrm.append(np.column_stack([-tn[:, 1], tn[:, 0]]))
    pts, nrm = np.vstack(pts), np.vstack(nrm)
    d = np.array([dist_fn(p) for p in pts])
    target = pts + nrm * d[:, None]
    fit_outline(params, build, target, max_nfev=200)
    return build(params.unpack(params.x0()))


# --- colours solved exactly (variable projection) -----------------------------------------------------------
class Spec:
    """A gradient whose geometry is given and whose colours are solved. kind 'linear' | 'radial'.
    For the base (opaque) spec, `pos` are stop positions with free colours. For an overlay spec,
    `alpha` is its opacity profile [(pos, a)] and it has one free colour."""

    def __init__(self, kind, p0, p1, pos=None, alpha=None, sx=1.0, sy=1.0, angle=0.0):
        self.kind, self.p0, self.p1 = kind, np.asarray(p0, float), np.asarray(p1, float)
        self.pos, self.alpha, self.sx, self.sy, self.angle = pos, alpha, sx, sy, angle

    def t(self, G):
        if self.kind == 'linear':
            ab = self.p1 - self.p0
            return np.clip(((G - self.p0) @ ab) / max(float(ab @ ab), 1e-12), 0, 1)
        q = G - self.p0
        if self.angle or self.sx != 1 or self.sy != 1:
            c, s = math.cos(math.radians(-self.angle)), math.sin(math.radians(-self.angle))
            q = np.column_stack([q[:, 0] * c - q[:, 1] * s, q[:, 0] * s + q[:, 1] * c]) / [self.sx, self.sy]
        return np.clip(np.hypot(q[:, 0], q[:, 1]) / max(float(np.hypot(*(self.p1 - self.p0))), 1e-9), 0, 1)


def hat(t, pos):
    """Piecewise-linear interpolation weights of t over stop positions: (n, len(pos))."""
    pos = np.asarray(pos, float)
    W = np.zeros((len(t), len(pos)))
    for k in range(len(pos)):
        e = np.zeros(len(pos)); e[k] = 1
        W[:, k] = np.interp(t, pos, e)
    return W


def solve_colours(base, overlays, target_rgb, pix, size=160, reg=1e-4):
    """Colours for a base spec (opaque, stop colours) and overlay specs (one colour each, given
    opacity profiles), best matching target_rgb (n, 3) at grid pixels pix. Returns (base colours
    (k, 3), overlay colours (m, 3), prediction (n, 3))."""
    from scipy.optimize import lsq_linear
    G = _grid(size)[pix]
    Wb = hat(base.t(G), base.pos)
    A = [np.interp(o.t(G), [p for p, _ in o.alpha], [a for _, a in o.alpha]) for o in overlays]
    keep = np.ones(len(G))
    cols = []
    for j in range(len(overlays) - 1, -1, -1):
        cols.insert(0, A[j] * keep)
        keep = keep * (1 - A[j])
    M = np.column_stack([Wb * keep[:, None]] + [c[:, None] for c in cols]) if cols else Wb
    n = M.shape[1]
    Mr = np.vstack([M, np.sqrt(reg) * np.eye(n)])
    out = np.zeros((n, 3))
    for ch in range(3):
        b = np.concatenate([target_rgb[:, ch], np.zeros(n)])
        out[:, ch] = lsq_linear(Mr, b, bounds=(0, 1), method='bvls').x
    pred = M @ out
    k = len(base.pos)
    return out[:k], out[k:], pred


def to_grads(base, overlays, bcols, ocols):
    """Specs and solved colours as Grads."""
    def g(spec, stops, alphas=()):
        return Grad(spec.kind, spec.p0, spec.p1, stops, alphas, angle=spec.angle, sx=spec.sx, sy=spec.sy)
    out = [g(base, list(zip(base.pos, map(tuple, bcols))))]
    for o, c in zip(overlays, ocols):
        out.append(g(o, [(0, tuple(c)), (1, tuple(c))], o.alpha))
    return out


def solve_layers(base_W, overlays, target_rgb, reg=1e-4, lo=0.0, hi=1.0, smooth=0.0):
    """General exact colour solve. base_W: (n, kb) interpolation weights of the opaque base's stop
    colours. overlays: list of (alpha (n,), W (n, k)): an overlay drawn at opacity alpha whose colour is
    W @ (its k stop colours). Returns the list of colour arrays [(kb, 3), (k1, 3), ...] and the
    prediction (n, 3)."""
    from scipy.optimize import lsq_linear
    keep = np.ones(base_W.shape[0])
    blocks = []
    for a, W in reversed(overlays):
        blocks.insert(0, W * (a * keep)[:, None])
        keep = keep * (1 - a)
    M = np.column_stack([base_W * keep[:, None]] + blocks)
    n = M.shape[1]
    rows = [M, np.sqrt(reg) * np.eye(n)]
    kb = base_W.shape[1]
    if smooth and kb > 2:              # the base's stop colours change smoothly: penalise second differences
        D = np.zeros((kb - 2, n))
        for j in range(kb - 2):
            D[j, j], D[j, j + 1], D[j, j + 2] = 1, -2, 1
        rows.append(np.sqrt(smooth) * D)
    Mr = np.vstack(rows)
    out = np.zeros((n, 3))
    lo3, hi3 = np.broadcast_to(lo, 3), np.broadcast_to(hi, 3)
    for ch in range(3):
        b = np.concatenate([target_rgb[:, ch], np.zeros(Mr.shape[0] - M.shape[0])])
        out[:, ch] = lsq_linear(Mr, b, bounds=(lo3[ch], hi3[ch]), method='bvls').x
    pred = M @ out
    sizes = [base_W.shape[1]] + [W.shape[1] for _, W in overlays]
    res, k = [], 0
    for s in sizes:
        res.append(out[k:k + s]); k += s
    return res, pred
