"""Building Lottie from Python: eased keyframe tracks, bezier paths written as SVG path data,
paints, transforms and groups. The owl rig (owl.py) and the emoji pack (emoji.py) are drawn with it.

A track is a list of (frame, value[, ease[, extra]]); the ease shapes the segment that starts at
that key and is a name from EASES, 'hold', or custom handles ((x1, y1), (x2, y2)).
"""
import re

CX = 256                       # the centre line of a 512 px sticker

EASES = {  # (out, in) bezier handles for the segment that starts at a key
    'io': ({'x': [0.42], 'y': [0]}, {'x': [0.58], 'y': [1]}),
    'o': ({'x': [0.18], 'y': [0.7]}, {'x': [0.35], 'y': [1]}),     # fast start, soft landing
    'i': ({'x': [0.65], 'y': [0]}, {'x': [0.85], 'y': [0.5]}),     # slow start, fast end
    'snap': ({'x': [0.3], 'y': [0.3]}, {'x': [0.25], 'y': [1]}),    # builds up quickly, long soft landing
    'lin': ({'x': [0], 'y': [0]}, {'x': [1], 'y': [1]}),
    'up': ({'x': [0.2], 'y': [0.6]}, {'x': [0.4], 'y': [1]}),       # thrown upward, slowing to the top
    'fall': ({'x': [0.6], 'y': [0]}, {'x': [0.8], 'y': [0.4]}),     # falling, speeding up
    'sin_io': ({'x': [0.37], 'y': [0]}, {'x': [0.63], 'y': [1]}),   # a sine swing from one extreme to the other
}


# --- keyframe timing ----------------------------------------------------------------
# An ease is a name from EASES, 'hold', or custom handles ((x1, y1), (x2, y2)).
def handles(ease):
    """The (x1, y1, x2, y2) handles of an ease, or None for a hold."""
    if ease == 'hold':
        return None
    if isinstance(ease, tuple):
        return (*ease[0], *ease[1])
    o, i = EASES[ease or 'io']
    return o['x'][0], o['y'][0], i['x'][0], i['y'][0]


def _bez(a, b, s):
    return 3 * (1 - s) ** 2 * s * a + 3 * (1 - s) * s * s * b + s ** 3


def _solve(x1, x2, u):
    """The curve parameter where the ease's time axis reaches u."""
    lo, hi = 0.0, 1.0
    for _ in range(60):
        m = (lo + hi) / 2
        lo, hi = (m, hi) if _bez(x1, x2, m) < u else (lo, m)
    return (lo + hi) / 2


def progress(ease, u):
    """How far along an eased segment is at time fraction u."""
    h = handles(ease)
    if h is None:
        return 0.0
    return _bez(h[1], h[3], _solve(h[0], h[2], u))


def ease_of(key):
    return key[2] if len(key) > 2 and key[2] else 'io'


def lerp(a, b, p):
    return [x + (y - x) * p for x, y in zip(a, b)] if isinstance(a, (list, tuple)) else a + (b - a) * p


def evaluate(keys, t):
    """A track's value at frame t."""
    if t <= keys[0][0]:
        return keys[0][1]
    for a, b in zip(keys, keys[1:]):
        if a[0] <= t <= b[0]:
            if t == b[0]:
                return b[1]
            return lerp(a[1], b[1], progress(ease_of(a), (t - a[0]) / (b[0] - a[0])))
    return keys[-1][1]


def split(keys, t):
    """The same curve with a key inserted at frame t: the eased segment is cut in two exactly
    (de Casteljau on the ease curve), so playback is unchanged."""
    if any(k[0] == t for k in keys) or t <= keys[0][0] or t >= keys[-1][0]:
        return list(keys)
    n = next(i for i in range(len(keys) - 1) if keys[i][0] < t < keys[i + 1][0])
    a, b = keys[n], keys[n + 1]
    u = (t - a[0]) / (b[0] - a[0])
    h = handles(ease_of(a))
    if h is None:
        return keys[:n] + [(a[0], a[1], 'hold'), (t, a[1], 'hold')] + keys[n + 1:]
    x1, y1, x2, y2 = h
    s = _solve(x1, x2, u)
    p = lambda p0, p1: (p0[0] + (p1[0] - p0[0]) * s, p0[1] + (p1[1] - p0[1]) * s)
    P0, P1, P2, P3 = (0, 0), (x1, y1), (x2, y2), (1, 1)
    A, B, C = p(P0, P1), p(P1, P2), p(P2, P3)
    D, E = p(A, B), p(B, C)
    F = p(D, E)                                   # the point on the curve at the cut
    def norm(q0, q3, q1, q2):
        dx, dy = q3[0] - q0[0], q3[1] - q0[1]
        if abs(dy) < 1e-9 or abs(dx) < 1e-9:
            return 'lin'
        f = lambda q: (round((q[0] - q0[0]) / dx, 4), round((q[1] - q0[1]) / dy, 4))
        return (f(q1), f(q2))
    left, right = norm(P0, F, A, D), norm(F, P3, E, C)
    return keys[:n] + [(a[0], a[1], left), (t, lerp(a[1], b[1], F[1]), right)] + keys[n + 1:]


def r2(v):
    if isinstance(v, dict):
        return {k: r2(x) for k, x in v.items()}
    if isinstance(v, (list, tuple)):
        return [r2(x) for x in v]
    return v if isinstance(v, bool) else round(v, 2)


def static(v):
    return {'a': 0, 'k': r2(list(v) if isinstance(v, tuple) else v)}


def anim(keys):
    """keys: [(frame, value[, ease[, extra]])]. ease 'hold' jumps at the next key;
    extra can carry spatial tangents {'to': [..], 'ti': [..]} for a curved path."""
    assert all(a[0] < b[0] for a, b in zip(keys, keys[1:])), f'keyframe times must increase: {[k[0] for k in keys]}'
    out = []
    for n, key in enumerate(keys):
        t, v = key[0], key[1]
        v = list(v) if isinstance(v, tuple) else v
        k = {'t': t, 's': r2(v) if isinstance(v, list) else [r2(v)]}
        if n < len(keys) - 1:
            ease = ease_of(key)
            if ease == 'hold':
                k['h'] = 1
            else:
                x1, y1, x2, y2 = handles(ease)
                k.update(o={'x': [x1], 'y': [y1]}, i={'x': [x2], 'y': [y2]})
            if len(key) > 3:
                k.update(r2(key[3]))
        out.append(k)
    return {'a': 1, 'k': out}


def is_keys(v):
    return isinstance(v, list) and len(v) > 0 and isinstance(v[0], tuple)


def pv(v):
    """A Lottie property from a static value or a keyframe list."""
    if isinstance(v, dict) and 'a' in v:
        return v
    return anim(v) if is_keys(v) else static(v)


def remap(keys, f):
    return [(k[0], f(k[1])) + tuple(k[2:]) for k in keys]


def track(S, name, rest, f=None):
    """A spec track as a Lottie property, mapped through f; the rest value when it is absent."""
    keys = S.get(name)
    if keys is None:
        return static(rest)
    return anim(remap(keys, f) if f else keys)


def sq(v):
    return [v, v]


# --- SVG path data to Lottie bezier shapes -------------------------------------
TOKENS = r'[MCLZ]|-?\d*\.?\d+'


def bez(d):
    """Absolute M/C/L/Z path data to a Lottie shape {c, v, i, o}."""
    toks = re.findall(TOKENS, d)
    v, i, o, n, cmd, closed = [], [], [], 0, None, False
    while n < len(toks):
        t = toks[n]
        if t in 'MCLZ':
            cmd, n = t, n + 1
            if t == 'Z':
                closed = True
            continue
        nums = lambda k: [float(x) for x in toks[n:n + k]]
        if cmd == 'M':
            x, y = nums(2); n += 2
            v.append([x, y]); i.append([0, 0]); o.append([0, 0]); cmd = 'L'
        elif cmd == 'L':
            x, y = nums(2); n += 2
            v.append([x, y]); i.append([0, 0]); o.append([0, 0])
        elif cmd == 'C':
            x1, y1, x2, y2, x, y = nums(6); n += 6
            px, py = v[-1]
            o[-1] = [x1 - px, y1 - py]
            v.append([x, y]); i.append([x2 - x, y2 - y]); o.append([0, 0])
    if closed and len(v) > 1 and abs(v[0][0] - v[-1][0]) < 1e-6 and abs(v[0][1] - v[-1][1]) < 1e-6:
        i[0] = i.pop(); v.pop(); o.pop()
    return {'c': closed, 'v': v, 'i': i, 'o': o}


def transform_path(d, fx):
    out, xy = [], True
    for t in re.findall(TOKENS, d):
        if t in 'MCLZ':
            out.append(t); xy = True
            continue
        out.append(f'{fx(float(t), xy):g}')
        xy = not xy
    return ' '.join(out)


def mirror(d, axis=CX):
    """Mirror path data across a vertical line (the centre line by default)."""
    return transform_path(d, lambda v, xy: 2 * axis - v if xy else v)


def scaled(d, k=1, dx=0, dy=0):
    return transform_path(d, lambda v, xy: v * k + (dx if xy else dy))


def shape(d):
    return {'ty': 'sh', 'ks': static(bez(d))}


def morph(keys):
    """keys: [(frame, path data[, ease])]; every path must have the same points."""
    return {'ty': 'sh', 'ks': anim([(k[0], bez(k[1])) + tuple(k[2:]) for k in keys])}


def ellipse(cx, cy, w, h):
    return {'ty': 'el', 'p': static([cx, cy]), 's': static([w, h]), 'd': 1}


def rgb(h):
    h = h.lstrip('#')
    return [int(h[k:k + 2], 16) / 255 for k in (0, 2, 4)]


def fill(h, opacity=100):
    return {'ty': 'fl', 'c': static(rgb(h) + [1]), 'o': pv(opacity), 'r': 1}


def grad(stops, start, end, radial=True, alphas=(), opacity=100):
    """stops: [(position, colour)]; alphas: optional [(position, opacity 0-1)]."""
    k = []
    for pos, h in stops:
        k += [pos] + rgb(h)
    for pos, a in alphas:
        k += [pos, a]
    return {'ty': 'gf', 't': 2 if radial else 1, 'o': pv(opacity), 'r': 1, 's': static(start), 'e': static(end),
            'h': static(0), 'a': static(0), 'g': {'p': len(stops), 'k': static(k)}}


def stroke(h, width, opacity=100):
    return {'ty': 'st', 'c': static(rgb(h) + [1]), 'o': pv(opacity), 'w': static(width), 'lc': 2, 'lj': 2}


def tr(p=(0, 0), a=(0, 0), s=(100, 100), r=0, o=100):
    return {'ty': 'tr', 'p': pv(p), 'a': pv(a), 's': pv(s), 'r': pv(r), 'o': pv(o),
            'sk': static(0), 'sa': static(0)}


def group(name, items, transform=None):
    """Items earlier in the list are drawn on top."""
    return {'ty': 'gr', 'nm': name, 'it': items + [transform or tr()]}
