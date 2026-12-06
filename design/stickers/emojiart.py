"""Apple's emoji as vector art fitted to Apple's own pixels, and the tools to pose and move it.

The drawings live in emoji-art/<name>.json, in Apple's 512 px space (Apple's 160 px image spans
0..512). Each is a list of layers, bottom first. A layer is a closed bezier path painted by one or
more gradients (bottom first): linear or radial, a radial one possibly an ellipse (scaled by sx, sy
and turned by angle about its centre), each with colour stops and opacity stops, or a gradient
stroke. That is all the drawing Apple's emoji needed; it was fitted to Apple's pixels with colours
solved exactly, so at rest each sticker is Apple's emoji.

Every layer belongs to a part (a feature: a brow, an eye, a tear, a finger...) and has a role in it:
'body' (the feature's outline and its edge colour), 'interior' (its inset fill), 'light' (the pale
emboss light below it), 'shade' (the faint shade above it), 'glow' (a highlight or shade inside it),
'shadow' (a soft one under it), 'fade' (its base blending into what it grows from). A part moves as
one.

  art = Art.load('joy')
  items = art.lottie()                    Lottie shape items, top first
  doc = document('joy', frames, items)    a Lottie document: one shape layer that loops
"""
import json
import math
import os

from lottiekit import anim

HERE = os.path.dirname(os.path.abspath(__file__))
ART_DIR = os.path.join(HERE, 'emoji-art')


def _r(v, nd=3):
    if isinstance(v, (list, tuple)):
        return [_r(x, nd) for x in v]
    return round(float(v), nd)


def _static(v, nd=3):
    return {'a': 0, 'k': _r(v, nd)}


def _prop(v, nd=3):
    """A static value, or keys [(frame, value[, ease])]."""
    if isinstance(v, list) and v and isinstance(v[0], tuple):
        return anim([(k[0], _r(k[1], nd)) + tuple(k[2:]) for k in v])
    return _static(v, nd)


# --- geometry ---------------------------------------------------------------------------------------
class Path:
    """A closed bezier path: anchors v, in handles i and out handles o (relative), as Lottie stores them."""

    def __init__(self, v, i, o, closed=True):
        self.v = [tuple(p) for p in v]
        self.i = [tuple(p) for p in i]
        self.o = [tuple(p) for p in o]
        self.closed = closed

    @classmethod
    def of(cls, d):
        return cls(d['v'], d['i'], d['o'], d.get('c', True))

    def __len__(self):
        return len(self.v)

    def map(self, f, fv=None):
        """Anchors through f (a point map); handles through fv (a vector map), or through f's local
        linear part, estimated from the anchor and the handle's end."""
        v = [f(p) for p in self.v]
        if fv is None:
            i = [tuple(a - b for a, b in zip(f((p[0] + h[0], p[1] + h[1])), q)) for p, h, q in zip(self.v, self.i, v)]
            o = [tuple(a - b for a, b in zip(f((p[0] + h[0], p[1] + h[1])), q)) for p, h, q in zip(self.v, self.o, v)]
        else:
            i, o = [fv(h) for h in self.i], [fv(h) for h in self.o]
        return Path(v, i, o, self.closed)

    def lerp(self, other, t):
        L = lambda A, B: [(a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t) for a, b in zip(A, B)]
        return Path(L(self.v, other.v), L(self.i, other.i), L(self.o, other.o), self.closed)

    def dense(self, per=48):
        """Points along the outline, per per segment."""
        out = []
        n = len(self.v)
        for k in range(n if self.closed else n - 1):
            a, b = self.v[k], self.v[(k + 1) % n]
            p1 = (a[0] + self.o[k][0], a[1] + self.o[k][1])
            p2 = (b[0] + self.i[(k + 1) % n][0], b[1] + self.i[(k + 1) % n][1])
            for j in range(per):
                t = j / per
                u = 1 - t
                out.append(tuple(u ** 3 * a[c] + 3 * u * u * t * p1[c] + 3 * u * t * t * p2[c] + t ** 3 * b[c] for c in (0, 1)))
        return out

    def bounds(self):
        xs = [p[0] for p in self.v]
        ys = [p[1] for p in self.v]
        return min(xs), min(ys), max(xs), max(ys)

    def lottie(self):
        return {'c': self.closed, 'v': _r(self.v, 2), 'i': _r(self.i, 2), 'o': _r(self.o, 2)}


def _area(pts):
    return 0.5 * sum(pts[k][0] * pts[(k + 1) % len(pts)][1] - pts[(k + 1) % len(pts)][0] * pts[k][1] for k in range(len(pts)))


def _bbox(pts):
    xs, ys = [q[0] for q in pts], [q[1] for q in pts]
    return min(xs), min(ys), max(xs), max(ys)


def reshaped(src, dst):
    """dst's outline redrawn with src's number of anchors, in src's direction, each anchor at the place
    along dst that matches src's anchor along src (the start chosen so the two line up best), with
    handles as long, relative to their segments, as src's. So src can morph into it point for point."""
    n = len(src.v)
    S, D = src.dense(), dst.dense()
    if (_area(S) > 0) != (_area(D) > 0):
        D = D[::-1]
    def cumlen(P):
        c = [0.0]
        for k in range(len(P)):
            a, b = P[k], P[(k + 1) % len(P)]
            c.append(c[-1] + math.hypot(b[0] - a[0], b[1] - a[1]))
        return c
    cs, cd = cumlen(S), cumlen(D)
    per = len(S) // n
    fr_ = [cs[k * per] / cs[-1] for k in range(n)]           # each src anchor's place along src
    def at(f):
        f = (f % 1.0) * cd[-1]
        lo, hi = 0, len(D)
        while hi - lo > 1:
            mid = (lo + hi) // 2
            if cd[mid] <= f:
                lo = mid
            else:
                hi = mid
        a, b = D[lo % len(D)], D[(lo + 1) % len(D)]
        seg = max(cd[lo + 1] - cd[lo], 1e-9)
        u = (f - cd[lo]) / seg
        return (a[0] + (b[0] - a[0]) * u, a[1] + (b[1] - a[1]) * u)
    sx0, sy0, sx1, sy1 = _bbox(S)
    dx0, dy0, dx1, dy1 = _bbox(D)
    norm = lambda q: ((q[0] - dx0) / max(dx1 - dx0, 1e-6) * (sx1 - sx0) + sx0, (q[1] - dy0) / max(dy1 - dy0, 1e-6) * (sy1 - sy0) + sy0)
    best = None
    for j in range(240):
        s = j / 240
        cost = 0.0
        for k in range(n):
            q = norm(at(fr_[k] + s))
            cost += (q[0] - src.v[k][0]) ** 2 + (q[1] - src.v[k][1]) ** 2
        if best is None or cost < best[0]:
            best = (cost, s)
    s = best[1]
    V = [at(fr_[k] + s) for k in range(n)]
    I, O = [], []
    for k in range(n):
        f = fr_[k] + s
        eps = 0.004
        a, b = at(f - eps), at(f + eps)
        tx, ty = b[0] - a[0], b[1] - a[1]
        L = math.hypot(tx, ty) or 1.0
        tx, ty = tx / L, ty / L
        nxt, prv = V[(k + 1) % n], V[k - 1]
        seg_o = math.hypot(nxt[0] - V[k][0], nxt[1] - V[k][1])
        seg_i = math.hypot(prv[0] - V[k][0], prv[1] - V[k][1])
        so = math.hypot(src.v[(k + 1) % n][0] - src.v[k][0], src.v[(k + 1) % n][1] - src.v[k][1]) or 1.0
        si = math.hypot(src.v[k - 1][0] - src.v[k][0], src.v[k - 1][1] - src.v[k][1]) or 1.0
        ro = min(max(math.hypot(*src.o[k]) / so, 0.05), 0.5)
        ri = min(max(math.hypot(*src.i[k]) / si, 0.05), 0.5)
        O.append((tx * seg_o * ro, ty * seg_o * ro))
        I.append((-tx * seg_i * ri, -ty * seg_i * ri))
    return Path(V, I, O, src.closed)


def conform(src_layers, dst_layers):
    """For each layer of a part, the shape it should take to become another drawing of that part:
    the layer of the same role in dst (its outline reshaped to the layer's anchors), or, where dst has
    no such layer, dst's outline placed as the layer sits on its own part. Returns, per layer, the
    target Path, a box map (a function of a point) that carries its gradient's points, and the layer
    of dst whose colours it takes on."""
    def body(Ls):
        return next((L for L in Ls if L.role == 'body'), Ls[0])
    sb, db = body(src_layers), body(dst_layers)
    out = []
    used = set()
    for L in src_layers:
        cand = [D for D in dst_layers if D.role == L.role and id(D) not in used]
        if cand:
            D = cand[0]
            used.add(id(D))
            dpath = D.path
        else:
            # dst's outline, moved and scaled as this layer is relative to its own part's outline
            a0, a1, a2, a3 = sb.path.bounds()
            b0, b1, b2, b3 = L.path.bounds()
            c0, c1, c2, c3 = db.path.bounds()
            kx = (b2 - b0) / max(a2 - a0, 1e-6)
            ky = (b3 - b1) / max(a3 - a1, 1e-6)
            f = lambda q: (c0 + (b0 - a0) * (c2 - c0) / max(a2 - a0, 1e-6) + (q[0] - c0) * kx,
                           c1 + (b1 - a1) * (c3 - c1) / max(a3 - a1, 1e-6) + (q[1] - c1) * ky)
            dpath = db.path.map(f)
        T = reshaped(L.path, dpath)
        match = D if cand else db
        s0, s1, s2, s3 = L.path.bounds()
        t0, t1, t2, t3 = T.bounds()
        box = (lambda q, s0=s0, s1=s1, s2=s2, s3=s3, t0=t0, t1=t1, t2=t2, t3=t3:
               (t0 + (q[0] - s0) * (t2 - t0) / max(s2 - s0, 1e-6), t1 + (q[1] - s1) * (t3 - t1) / max(s3 - s1, 1e-6)))
        out.append((T, box, match))
    return out


def colour_at(paint, t):
    """A gradient's colour at position t."""
    st = paint.stops
    if t <= st[0][0]:
        return st[0][1:4]
    for a, b in zip(st, st[1:]):
        if t <= b[0]:
            w = (t - a[0]) / max(b[0] - a[0], 1e-9)
            return tuple(a[c] + (b[c] - a[c]) * w for c in (1, 2, 3))
    return st[-1][1:4]


def affine(m):
    """A point map and a vector map for the 2x3 matrix m = (a, b, c, d, e, f): x' = a x + b y + c, y' = d x + e y + f."""
    a, b, c, d, e, f = m
    return (lambda p: (a * p[0] + b * p[1] + c, d * p[0] + e * p[1] + f)), (lambda h: (a * h[0] + b * h[1], d * h[0] + e * h[1]))


def similarity(scale=1.0, angle=0.0, about=(256, 256), move=(0, 0), sx=1.0, sy=1.0):
    """Scale by (scale*sx, scale*sy) and turn by angle (degrees, clockwise on screen) about a point, then move."""
    c, s = math.cos(math.radians(angle)), math.sin(math.radians(angle))
    kx, ky = scale * sx, scale * sy
    ax, ay = about
    # R @ S
    a, b, d, e = c * kx, -s * ky, s * kx, c * ky
    return (a, b, ax + move[0] - a * ax - b * ay, d, e, ay + move[1] - d * ax - e * ay)


def compose(m2, m1):
    """m2 after m1."""
    a2, b2, c2, d2, e2, f2 = m2
    a1, b1, c1, d1, e1, f1 = m1
    return (a2 * a1 + b2 * d1, a2 * b1 + b2 * e1, a2 * c1 + b2 * f1 + c2,
            d2 * a1 + e2 * d1, d2 * b1 + e2 * e1, d2 * c1 + e2 * f1 + f2)


# --- paints -----------------------------------------------------------------------------------------
class Paint:
    """A gradient fill (or, with a width, a gradient stroke) as fitted."""

    def __init__(self, d):
        self.kind = d['kind']
        self.p0, self.p1 = tuple(d['p0']), tuple(d['p1'])
        self.stops = [tuple(s) for s in d['stops']]
        self.alphas = [tuple(a) for a in d.get('alphas', [])]
        self.opacity = d.get('opacity', 1.0)
        self.sx, self.sy, self.angle = d.get('sx', 1.0), d.get('sy', 1.0), d.get('angle', 0.0)
        self.stroke = d.get('stroke')

    def copy(self):
        p = Paint({'kind': self.kind, 'p0': self.p0, 'p1': self.p1, 'stops': self.stops})
        p.__dict__.update(self.__dict__)
        return p

    @property
    def elliptic(self):
        return self.kind == 'radial' and (abs(self.sx - 1) > 1e-4 or abs(self.sy - 1) > 1e-4 or abs(self.angle) > 1e-4)

    def mapped(self, m):
        """The paint under the affine map m: a similarity (moved, turned, evenly scaled), possibly
        mirrored."""
        f, fv = affine(m)
        p = self.copy()
        p.p0, p.p1 = f(self.p0), f(self.p1)
        det = m[0] * m[4] - m[1] * m[3]
        if self.stroke:
            p.stroke = self.stroke * math.sqrt(abs(det))
        if self.kind == 'radial':
            # an ellipse turns with the map, or is reflected by it; its radius scales
            ang = math.degrees(math.atan2(m[3], m[0]))
            p.angle = ang + self.angle if det > 0 else ang - self.angle
            r = math.hypot(self.p1[0] - self.p0[0], self.p1[1] - self.p0[1]) * math.sqrt(abs(det))
            p.p1 = (p.p0[0], p.p0[1] + r)
        return p

    def mapped_points(self, f, near=None):
        """The gradient's two points through a point map (None: as they are). A radial gradient keeps
        its radius, scaled by how much the map stretches around its centre. A linear gradient is first
        slid along its own stripes to pass by `near` (the shape it paints), which changes nothing about
        it but keeps a far-away point from being bent by the map."""
        if f is None:
            return self.p0, self.p1
        if self.kind == 'linear' and near is not None:
            dx, dy = self.p1[0] - self.p0[0], self.p1[1] - self.p0[1]
            L2 = dx * dx + dy * dy
            if L2 > 1e-9:
                t = ((near[0] - self.p0[0]) * dx + (near[1] - self.p0[1]) * dy) / L2
                ox, oy = near[0] - (self.p0[0] + t * dx), near[1] - (self.p0[1] + t * dy)
                return f((self.p0[0] + ox, self.p0[1] + oy)), f((self.p1[0] + ox, self.p1[1] + oy))
        c = f(self.p0)
        if self.kind == 'radial':
            r = math.hypot(self.p1[0] - self.p0[0], self.p1[1] - self.p0[1])
            q = f((self.p0[0], self.p0[1] + r))
            return c, (c[0], c[1] + math.hypot(q[0] - c[0], q[1] - c[1]))
        return c, f(self.p1)

    def gradient_data(self, colours=None):
        stops = colours or self.stops
        k = []
        for s in stops:
            k += list(s)
        for a in self.alphas:
            k += list(a)
        return k


def gradient_item(paint, opacity=100.0, p0=None, p1=None, stop_keys=None):
    """A Lottie gradient fill (or stroke) item. p0/p1 may be keys; stop_keys [(frame, stops[, ease])]."""
    radial = paint.kind == 'radial'
    g = {'p': len(paint.stops)}
    if stop_keys:
        g['k'] = anim([(k[0], _r([x for s in k[1] for x in s] + [x for a in paint.alphas for x in a], 4)) + tuple(k[2:]) for k in stop_keys])
    else:
        g['k'] = _static(paint.gradient_data(), 4)
    item = {'ty': 'gs' if paint.stroke else 'gf', 't': 2 if radial else 1, 'o': _prop(opacity, 2), 's': _prop(p0 or paint.p0),
            'e': _prop(p1 or paint.p1), 'h': _static(0), 'a': _static(0), 'g': g}
    if paint.stroke:
        item.update({'w': _static(paint.stroke), 'lc': 2, 'lj': 2})
    else:
        item['r'] = 1
    return item


def tr_item(p=(0, 0), a=(0, 0), s=(100, 100), r=0, o=100):
    return {'ty': 'tr', 'p': _prop(p, 2), 'a': _prop(a, 2), 's': _prop(s, 2), 'r': _prop(r, 2), 'o': _prop(o, 2),
            'sk': _static(0), 'sa': _static(0)}


def group_item(name, items, transform=None):
    """Lottie group: items earlier in the list are drawn on top."""
    return {'ty': 'gr', 'nm': name, 'it': items + [transform or tr_item()]}


def shape_item(path):
    """A path, or a morph: keys [(frame, Path[, ease])]."""
    if isinstance(path, Path):
        return {'ty': 'sh', 'ks': {'a': 0, 'k': path.lottie()}}
    return {'ty': 'sh', 'ks': anim([(k[0], k[1].lottie()) + tuple(k[2:]) for k in path])}


def document(name, frames, items, fps=60, size=512):
    """A Lottie document of one shape layer; the whole of it loops."""
    layer = {'ddd': 0, 'ind': 1, 'ty': 4, 'nm': name, 'sr': 1,
             'ks': {'o': _static(100), 'r': _static(0), 'p': _static([0, 0, 0]), 'a': _static([0, 0, 0]), 's': _static([100, 100, 100])},
             'ao': 0, 'shapes': items, 'ip': 0, 'op': frames, 'st': 0, 'bm': 0}
    return {'v': '5.5.2', 'fr': fps, 'ip': 0, 'op': frames, 'w': size, 'h': size, 'nm': name, 'ddd': 0, 'assets': [],
            'layers': [layer], 'markers': [{'tm': 0, 'cm': 'loop', 'dr': frames}]}


# --- layers ----------------------------------------------------------------------------------------
class Layer:
    def __init__(self, d):
        self.name, self.part, self.role = d['name'], d['part'], d['role']
        self.path = Path.of(d['path'])
        self.paints = [Paint(p) for p in d['paints']]
        self.opacity = d.get('opacity', 1.0)

    def mapped(self, m):
        f, fv = affine(m)
        L = Layer.__new__(Layer)
        L.name, L.part, L.role, L.opacity = self.name, self.part, self.role, self.opacity
        L.path = self.path.map(f, fv)
        L.paints = [p.mapped(m) for p in self.paints]
        return L

    def items(self, path=None, paints=None, opacity=None, keys=None):
        """This layer as Lottie items, top first: one group per paint. path: a Path or morph keys;
        paints: per paint, a dict of overrides {'p0': keys, 'p1': keys, 'stops': keys, 'opacity': keys};
        keys: [(frame, point map or None[, ease])]: the path and every paint's points keyed through
        point maps (a head turning in 3D, a flame flickering)."""
        if keys:
            path = [(k[0], self.path.map(k[1]) if k[1] else self.path) + tuple(k[2:]) for k in keys]
        path = path or self.path
        out = []
        for n, paint in enumerate(self.paints):
            ov = dict((paints or {}).get(n, {}))
            if keys:
                x0, y0, x1, y1 = self.path.bounds()
                near = ((x0 + x1) / 2, (y0 + y1) / 2)
                pts = [(k[0], paint.mapped_points(k[1], near)) + tuple(k[2:]) for k in keys]
                ov.setdefault('p0', [(k[0], k[1][0]) + tuple(k[2:]) for k in pts])
                ov.setdefault('p1', [(k[0], k[1][1]) + tuple(k[2:]) for k in pts])
            op = ov.get('opacity', 100 * paint.opacity)
            if paint.elliptic and not paint.stroke:
                out.append(elliptic_group(f'{self.name} {n}', path, paint, op, ov))
            else:
                out.append(group_item(f'{self.name} {n}', [shape_item(path), gradient_item(paint, op, ov.get('p0'), ov.get('p1'), ov.get('stops'))]))
        out.reverse()
        if opacity is not None or abs(self.opacity - 1) > 1e-4:
            return [group_item(self.name, out, tr_item(o=opacity if opacity is not None else 100 * self.opacity))]
        return out


def elliptic_group(name, path, paint, opacity, ov):
    """An elliptic radial gradient: a circular one drawn inside a group scaled and turned about the
    gradient's centre, with the path mapped back into the group's own space. The centre may be keyed
    (ov['p0']), and the path may be morph keys at the same frames."""
    r = math.hypot(paint.p1[0] - paint.p0[0], paint.p1[1] - paint.p0[1])
    centres = ov.get('p0')

    def local(pth, c):
        m = compose(similarity(1.0, 0, c, (0, 0), 1 / paint.sx, 1 / paint.sy), similarity(1.0, -paint.angle, c))
        f, fv = affine(m)
        return pth.map(f, fv)
    if centres:
        frames = {k[0]: k[1] for k in centres}
        keys = path if not isinstance(path, Path) else [(k[0], path) + tuple(k[2:]) for k in centres]
        local_keys = [(k[0], local(k[1], frames[k[0]])) + tuple(k[2:]) for k in keys]
        shape = shape_item(local_keys)
        c_keys = [(k[0], k[1]) + tuple(k[2:]) for k in centres]
        e_keys = [(k[0], (k[1][0] + r, k[1][1])) + tuple(k[2:]) for k in centres]
        circ = Paint({'kind': 'radial', 'p0': paint.p0, 'p1': paint.p1, 'stops': paint.stops, 'alphas': paint.alphas})
        item = gradient_item(circ, opacity, c_keys, e_keys, ov.get('stops'))
        T = tr_item(p=c_keys, a=c_keys, s=(100 * paint.sx, 100 * paint.sy), r=paint.angle)
        return group_item(name, [shape, item], T)
    cx, cy = paint.p0
    if isinstance(path, Path):
        lp = local(path, (cx, cy))
    else:
        lp = [(k[0], local(k[1], (cx, cy))) + tuple(k[2:]) for k in path]
    circ = Paint({'kind': 'radial', 'p0': (cx, cy), 'p1': (cx + r, cy), 'stops': paint.stops, 'alphas': paint.alphas})
    item = gradient_item(circ, opacity, stop_keys=ov.get('stops'))
    return group_item(name, [shape_item(lp), item],
                      tr_item(p=(cx, cy), a=(cx, cy), s=(100 * paint.sx, 100 * paint.sy), r=paint.angle))


class Art:
    """One emoji's fitted drawing."""

    def __init__(self, d):
        self.apple = d['apple']
        self.layers = [Layer(x) for x in d['layers']]
        self.parts = list(dict.fromkeys(L.part for L in self.layers))

    @classmethod
    def load(cls, name):
        with open(os.path.join(ART_DIR, name + '.json')) as f:
            return cls(json.load(f))

    def part(self, name):
        return [L for L in self.layers if L.part == name]

    def lottie(self):
        """The whole drawing at rest as Lottie items, top first."""
        return [it for L in reversed(self.layers) for it in L.items()]
