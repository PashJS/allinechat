"""Evaluate a Lottie animation (Telegram's TGS files) frame by frame in Python.

  A = Anim('sob')                      loads sob.json from the folder of Telegram's animations (unzipped .tgs)
  A.items(t)                           every drawn paint at frame t, bottom to top: Item(layer, groups, paths, paint, opacity)
  A.tree()                             prints the layer and group structure

Paths are world-space cubic Beziers: dict(v, i, o, c) with absolute in/out handles (numpy arrays, n x 2)."""
import json, math, gzip
import numpy as np

from paths import TELEGRAM as TGS


# ---------------------------------------------------------------- easing and keyframes

def _bezier_ease(x1, y1, x2, y2):
    """CSS-style cubic-bezier(x1, y1, x2, y2) as a function of x in [0, 1]."""
    if abs(x1 - y1) < 1e-9 and abs(x2 - y2) < 1e-9:
        return lambda x: x
    def bx(s):
        return 3 * (1 - s) ** 2 * s * x1 + 3 * (1 - s) * s * s * x2 + s ** 3
    def by(s):
        return 3 * (1 - s) ** 2 * s * y1 + 3 * (1 - s) * s * s * y2 + s ** 3
    def dbx(s):
        return 3 * (1 - s) ** 2 * x1 + 6 * (1 - s) * s * (x2 - x1) + 3 * s * s * (1 - x2)
    def f(x):
        if x <= 0:
            return 0.0
        if x >= 1:
            return 1.0
        s = x
        for _ in range(8):
            e = bx(s) - x
            d = dbx(s)
            if abs(e) < 1e-7:
                break
            if abs(d) < 1e-6:
                break
            s -= e / d
        if not (0 <= s <= 1) or abs(bx(s) - x) > 1e-5:
            lo, hi = 0.0, 1.0
            for _ in range(60):
                s = (lo + hi) / 2
                if bx(s) < x:
                    lo = s
                else:
                    hi = s
        return by(s)
    return f


def _arr(v):
    return v if isinstance(v, list) else [v]


def _ease_fn(k, dim):
    """Per-dimension ease functions for the segment starting at keyframe k."""
    o, i = k.get('o'), k.get('i')
    if o is None or i is None:
        return [lambda x: x] * dim
    ox, oy, ix, iy = _arr(o['x']), _arr(o['y']), _arr(i['x']), _arr(i['y'])
    out = []
    for d in range(dim):
        g = lambda a, d=d: a[d] if d < len(a) else a[0]
        out.append(_bezier_ease(g(ox), g(oy), g(ix), g(iy)))
    return out


class _Spatial:
    """Arc-length sampled cubic between two positions with spatial tangents (as lottie-web does)."""
    def __init__(self, a, b, to, ti, n=150):
        p0, p3 = np.array(a, float), np.array(b, float)
        p1, p2 = p0 + np.array(to, float), p3 + np.array(ti, float)
        s = np.linspace(0, 1, n + 1)[:, None]
        self.pts = (1 - s) ** 3 * p0 + 3 * (1 - s) ** 2 * s * p1 + 3 * (1 - s) * s * s * p2 + s ** 3 * p3
        seg = np.linalg.norm(np.diff(self.pts, axis=0), axis=1)
        self.cum = np.concatenate([[0], np.cumsum(seg)])
        self.length = self.cum[-1]

    def at(self, p):
        if self.length < 1e-9:
            return self.pts[0].copy()
        d = min(max(p, 0.0), 1.0) * self.length
        j = int(np.searchsorted(self.cum, d, side='right') - 1)
        j = min(max(j, 0), len(self.pts) - 2)
        seg = self.cum[j + 1] - self.cum[j]
        u = 0.0 if seg < 1e-12 else (d - self.cum[j]) / seg
        return self.pts[j] + (self.pts[j + 1] - self.pts[j]) * u


def _path_value(v):
    if isinstance(v, list):
        v = v[0]
    return dict(v=np.array(v['v'], float).reshape(-1, 2), i=np.array(v['i'], float).reshape(-1, 2),
                o=np.array(v['o'], float).reshape(-1, 2), c=bool(v.get('c', False)))


class Prop:
    """An animatable Lottie property. kind: 'num' (scalar or vector), 'path', 'grad' (raw float list)."""
    def __init__(self, p, kind='num', spatial=False):
        self.kind = kind
        self.static = True
        self.p = p
        if p is None:
            self.value0 = None
            return
        k = p.get('k')
        animated = p.get('a', 0) == 1 or (isinstance(k, list) and k and isinstance(k[0], dict) and 't' in k[0])
        if not animated:
            self.value0 = self._conv(k)
            return
        self.static = False
        self.keys = k
        self.t = [kk['t'] for kk in k]
        # start/end values per segment
        self.seg = []
        for j in range(len(k) - 1):
            a, b = k[j], k[j + 1]
            s = a.get('s')
            e = a.get('e', b.get('s', s))
            if s is None:
                s = e
            sv, ev = self._conv(s), self._conv(e)
            hold = a.get('h', 0) == 1
            dim = 1 if kind != 'num' else len(np.atleast_1d(sv))
            ease = _ease_fn(a, dim) if not hold else None
            sp = None
            if spatial and kind == 'num' and ('to' in a or 'ti' in a) and not hold:
                to, ti = a.get('to', [0] * len(np.atleast_1d(sv))), a.get('ti', [0] * len(np.atleast_1d(sv)))
                if any(abs(x) > 1e-9 for x in list(to) + list(ti)):
                    sp = _Spatial(np.atleast_1d(sv)[:2], np.atleast_1d(ev)[:2], to[:2], ti[:2])
            self.seg.append((a['t'], b['t'], sv, ev, hold, ease, sp))
        last = k[-1]
        if 's' in last:
            self.last = self._conv(last['s'])
        else:
            self.last = self.seg[-1][3] if self.seg else self._conv(k[0].get('s'))
        self.first = self.seg[0][2] if self.seg else self.last

    def _conv(self, v):
        if self.kind == 'path':
            return _path_value(v)
        if self.kind == 'grad':
            return np.array(_arr(v), float)
        return np.array(_arr(v), float) if isinstance(v, list) and len(v) != 1 else np.array(v[0] if isinstance(v, list) else v, float)

    def at(self, t):
        if self.static:
            return self.value0
        if not self.seg:
            return self.last
        if t < self.seg[0][0]:
            return self.first
        if t >= self.seg[-1][1]:
            return self.last
        for t0, t1, sv, ev, hold, ease, sp in self.seg:
            if t0 <= t < t1:
                if hold or t1 <= t0:
                    return sv
                x = (t - t0) / (t1 - t0)
                if self.kind == 'path':
                    y = ease[0](x)
                    return dict(v=sv['v'] + (ev['v'] - sv['v']) * y, i=sv['i'] + (ev['i'] - sv['i']) * y,
                                o=sv['o'] + (ev['o'] - sv['o']) * y, c=sv['c'])
                if self.kind == 'grad':
                    y = ease[0](x)
                    n = min(len(sv), len(ev))
                    return sv[:n] + (ev[:n] - sv[:n]) * y
                if sp is not None:
                    y = ease[0](x)
                    out = np.atleast_1d(sv).astype(float).copy()
                    out[:2] = sp.at(y)
                    if len(out) > 2:
                        out[2:] = np.atleast_1d(sv)[2:] + (np.atleast_1d(ev)[2:] - np.atleast_1d(sv)[2:]) * y
                    return out
                s1, e1 = np.atleast_1d(sv).astype(float), np.atleast_1d(ev).astype(float)
                n = min(len(s1), len(e1))
                ys = np.array([ease[min(d, len(ease) - 1)](x) for d in range(n)])
                r = s1[:n] + (e1[:n] - s1[:n]) * ys
                return r if np.ndim(sv) else float(r[0])
        return self.last


# ---------------------------------------------------------------- transforms

def _mat(tx=0.0, ty=0.0):
    return np.array([[1, 0, tx], [0, 1, ty], [0, 0, 1]], float)


class Transform:
    def __init__(self, ks):
        ks = ks or {}
        self.a = Prop(ks.get('a'))
        p = ks.get('p')
        if p is not None and p.get('s'):
            self.split = (Prop(p.get('x')), Prop(p.get('y')))
            self.p = None
        else:
            self.split = None
            self.p = Prop(p, spatial=True)
        self.s = Prop(ks.get('s'))
        self.r = Prop(ks.get('r') if 'r' in ks else ks.get('rz'))
        self.o = Prop(ks.get('o'))
        self.sk = Prop(ks.get('sk'))
        self.sa = Prop(ks.get('sa'))

    def matrix(self, t):
        a = self.a.at(t) if self.a.p is not None else np.zeros(2)
        if self.split:
            p = np.array([self.split[0].at(t), self.split[1].at(t)], float)
        else:
            p = self.p.at(t) if self.p.p is not None else np.zeros(2)
        s = self.s.at(t) if self.s.p is not None else np.array([100.0, 100.0])
        r = self.r.at(t) if self.r.p is not None else 0.0
        a, p, s = np.atleast_1d(a), np.atleast_1d(p), np.atleast_1d(s)
        M = _mat(-a[0], -a[1])
        S = np.diag([s[0] / 100, (s[1] if len(s) > 1 else s[0]) / 100, 1])
        M = S @ M
        if self.sk.p is not None:
            sk = float(np.atleast_1d(self.sk.at(t))[0])
            if abs(sk) > 1e-9:
                sa = math.radians(float(np.atleast_1d(self.sa.at(t))[0]) if self.sa.p is not None else 0.0)
                c, s_ = math.cos(sa), math.sin(sa)
                R1 = np.array([[c, s_, 0], [-s_, c, 0], [0, 0, 1]])
                K = np.array([[1, math.tan(math.radians(-sk)), 0], [0, 1, 0], [0, 0, 1]])
                R2 = np.array([[c, -s_, 0], [s_, c, 0], [0, 0, 1]])
                M = R2 @ K @ R1 @ M
        rr = math.radians(float(np.atleast_1d(r)[0]))
        R = np.array([[math.cos(rr), -math.sin(rr), 0], [math.sin(rr), math.cos(rr), 0], [0, 0, 1]])
        M = R @ M
        return _mat(p[0], p[1]) @ M

    def opacity(self, t):
        return float(np.atleast_1d(self.o.at(t))[0]) / 100 if self.o.p is not None else 1.0


def apply(M, path):
    """World-space copy of a path (handles made absolute)."""
    v = path['v']
    i = v + path['i']
    o = v + path['o']
    f = lambda P: P @ M[:2, :2].T + M[:2, 2]
    return dict(v=f(v), i=f(i), o=f(o), c=path['c'])


# ---------------------------------------------------------------- shapes

def ellipse_path(c, s, d=1):
    k = 0.5519150244935105707435627
    cx, cy = c
    rx, ry = s[0] / 2, s[1] / 2
    v = np.array([[cx, cy - ry], [cx + rx, cy], [cx, cy + ry], [cx - rx, cy]])
    o = np.array([[rx * k, 0], [0, ry * k], [-rx * k, 0], [0, -ry * k]])
    i = -o
    if d == 3:
        v, i, o = v[[0, 3, 2, 1]], o[[0, 3, 2, 1]], i[[0, 3, 2, 1]]
    return dict(v=v, i=i, o=o, c=True)


def rect_path(c, s, r=0.0, d=1):
    cx, cy = c
    w, h = s[0] / 2, s[1] / 2
    r = min(r, w, h)
    if r < 1e-6:
        v = np.array([[cx + w, cy - h], [cx + w, cy + h], [cx - w, cy + h], [cx - w, cy - h]])
        z = np.zeros_like(v)
        p = dict(v=v, i=z.copy(), o=z.copy(), c=True)
    else:
        k = 0.5519150244935105707435627 * r
        v, i, o = [], [], []
        corners = [(cx + w, cy - h, -1, 1), (cx + w, cy + h, -1, -1), (cx - w, cy + h, 1, -1), (cx - w, cy - h, 1, 1)]
        pts = [
            ([cx + w, cy - h + r], [0, -k], [0, 0]), ([cx + w, cy + h - r], [0, 0], [0, k]),
            ([cx + w - r, cy + h], [k, 0], [0, 0]), ([cx - w + r, cy + h], [0, 0], [-k, 0]),
            ([cx - w, cy + h - r], [0, k], [0, 0]), ([cx - w, cy - h + r], [0, 0], [0, -k]),
            ([cx - w + r, cy - h], [-k, 0], [0, 0]), ([cx + w - r, cy - h], [0, 0], [k, 0])]
        for a, ii, oo in pts:
            v.append(a); i.append(ii); o.append(oo)
        p = dict(v=np.array(v, float), i=np.array(i, float), o=np.array(o, float), c=True)
    if d == 3:
        n = len(p['v'])
        idx = [0] + list(range(n - 1, 0, -1))
        p = dict(v=p['v'][idx], i=p['o'][idx], o=p['i'][idx], c=True)
    return p


class Item:
    """One drawn paint: layer name, group names (and their indices), world-space paths, the paint and its total opacity."""
    def __init__(self, layer, groups, paths, paint, opacity, trim=None, gidx=()):
        self.layer, self.groups, self.paths, self.paint, self.opacity, self.trim = layer, groups, paths, paint, opacity, trim
        self.gidx = tuple(gidx)

    @property
    def name(self):
        return '/'.join([self.layer] + [g for g in self.groups if g])

    def __repr__(self):
        return f'Item({self.name}, {self.paint["ty"]}, {len(self.paths)} paths, o={self.opacity:.2f})'


def _shape_props(it):
    ty = it['ty']
    if ty == 'sh':
        return dict(ks=Prop(it['ks'], 'path'))
    if ty == 'el':
        return dict(p=Prop(it['p']), s=Prop(it['s']))
    if ty == 'rc':
        return dict(p=Prop(it['p']), s=Prop(it['s']), r=Prop(it.get('r')))
    if ty in ('fl', 'st'):
        d = dict(c=Prop(it['c']), o=Prop(it['o']))
        if ty == 'st':
            d['w'] = Prop(it['w'])
        return d
    if ty in ('gf', 'gs'):
        d = dict(s=Prop(it['s']), e=Prop(it['e']), o=Prop(it['o']), g=Prop(it['g']['k'], 'grad'),
                 h=Prop(it.get('h')), a=Prop(it.get('a')))
        if ty == 'gs':
            d['w'] = Prop(it['w'])
        return d
    if ty == 'tm':
        return dict(s=Prop(it['s']), e=Prop(it['e']), o=Prop(it['o']))
    if ty == 'tr':
        return dict(tr=Transform(it))
    return {}


def _compile(items):
    out = []
    for it in items:
        if it.get('hd'):
            continue
        c = dict(it=it, ty=it['ty'], nm=it.get('nm', ''), props=_shape_props(it))
        if it['ty'] == 'gr':
            c['children'] = _compile(it.get('it', []))
        out.append(c)
    return out


class Layer:
    def __init__(self, d, comp):
        self.d = d
        self.comp = comp
        self.name = d.get('nm', '')
        self.ind = d.get('ind')
        self.parent = d.get('parent')
        self.ty = d['ty']
        self.ip, self.op = d.get('ip', 0), d.get('op', 1e9)
        self.st, self.sr = d.get('st', 0), d.get('sr', 1) or 1
        self.tr = Transform(d.get('ks'))
        self.hidden = d.get('hd', False)
        self.shapes = _compile(d.get('shapes', [])) if self.ty == 4 else []
        self.ref = d.get('refId')
        self.tm = Prop(d['tm']) if 'tm' in d else None

    def local(self, t):
        return (t - self.st) / self.sr


class Comp:
    def __init__(self, layers, assets):
        self.layers = [Layer(l, self) for l in layers]
        self.by_ind = {l.ind: l for l in self.layers}
        self.assets = assets

    def world(self, layer, t):
        """Layer to comp matrix at comp time t (lottie-web reads every layer's keys at its comp's time;
        st only shifts a precomp's inner time)."""
        M = layer.tr.matrix(t)
        seen = 0
        p = layer.parent
        while p is not None and seen < 64:
            par = self.by_ind[p]
            M = par.tr.matrix(t) @ M
            p = par.parent
            seen += 1
        return M


def _shift_keys(o, dt):
    """Every keyframe time in a JSON subtree moved by dt."""
    if isinstance(o, dict):
        k = o.get('k')
        if isinstance(k, list) and k and isinstance(k[0], dict) and 't' in k[0]:
            for kk in k:
                kk['t'] = kk['t'] + dt
        for v in o.values():
            if isinstance(v, (dict, list)):
                _shift_keys(v, dt)
    elif isinstance(o, list):
        for v in o:
            _shift_keys(v, dt)


def flatten(d):
    """Precomp layers expanded into the root: each inner layer becomes a root layer whose keys are moved to
    the outer timeline (by the precomp layer's start), parented (when it had no parent) to the precomp
    layer, kept as a null. Only plain precomps (no time remap, no stretch) are expanded."""
    import copy as _copy
    d = _copy.deepcopy(d)
    assets = {a['id']: a for a in d.get('assets', []) if 'layers' in a}
    seen = {}
    for l in d['layers']:                          # every layer gets a name of its own
        n = l.get('nm', '')
        if n in seen:
            seen[n] += 1
            l['nm'] = f'{n} #{seen[n]}'
        else:
            seen[n] = 1
    out = []
    next_ind = max([l.get('ind', 0) for l in d['layers']] + [0]) + 1
    for l in d['layers']:
        if l['ty'] != 0 or 'tm' in l or l.get('sr', 1) != 1 or l['refId'] not in assets:
            out.append(l)
            continue
        st = l.get('st', 0)
        null = {k: v for k, v in l.items() if k not in ('refId', 'w', 'h', 'tm')}
        null['ty'] = 3
        out.append(null)
        inner = _copy.deepcopy(assets[l['refId']]['layers'])
        remap = {}
        for x in inner:
            remap[x['ind']] = next_ind
            next_ind += 1
        for x in inner:
            _shift_keys(x, st)
            x['ind'] = remap[x['ind']]
            x['parent'] = remap[x['parent']] if x.get('parent') is not None else l['ind']
            x['ip'] = max(x.get('ip', 0) + st, l.get('ip', 0))
            x['op'] = min(x.get('op', 1e9) + st, l.get('op', 1e9))
            x['st'] = x.get('st', 0) + st
            x['nm'] = l.get('nm', '') + '>' + x.get('nm', '')
            out.append(x)
    seen = {}
    for x in out:
        n = x.get('nm', '')
        if n in seen:
            seen[n] += 1
            x['nm'] = f'{n} #{seen[n]}'
        else:
            seen[n] = 1
    d['layers'] = out
    return d


class Anim:
    def __init__(self, name, flat=False):
        path = name if '/' in name else TGS + name + '.json'
        if path.endswith('.tgs'):
            d = json.loads(gzip.open(path).read())
        else:
            d = json.load(open(path))
        if flat:
            d = flatten(d)
        self.d = d
        self.ip, self.op, self.fr, self.w, self.h = d['ip'], d['op'], d['fr'], d['w'], d['h']
        self.assets = {a['id']: a for a in d.get('assets', [])}
        self.comps = {}
        self.root = Comp(d['layers'], self.assets)

    def comp(self, ref):
        if ref not in self.comps:
            self.comps[ref] = Comp(self.assets[ref]['layers'], self.assets)
        return self.comps[ref]

    # -- drawing list
    def items(self, t, comp=None, M0=None, prefix='', o0=1.0):
        comp = comp or self.root
        M0 = np.eye(3) if M0 is None else M0
        out = []
        for layer in reversed(comp.layers):
            if layer.hidden or layer.d.get('td'):
                continue
            if not (layer.ip <= t < layer.op):
                continue
            M = M0 @ comp.world(layer, t)
            o = o0 * layer.tr.opacity(t)
            if layer.ty == 0:
                sub = self.comp(layer.ref)
                st = layer.tm.at(t) * self.fr if layer.tm is not None else layer.local(t)
                out += self.items(st, sub, M, prefix + layer.name + '>', o)
            elif layer.ty == 4:
                out += self._group(layer.shapes, t, M, o, prefix + layer.name, [], [])
        return out

    def _group(self, shapes, t, M, o, lname, groups, gidx=()):
        """Lottie group semantics: a paint applies to every path listed before it in the group (and nested groups);
        items listed first are drawn on top."""
        tr = next((s for s in shapes if s['ty'] == 'tr'), None)
        if tr is not None:
            M = M @ tr['props']['tr'].matrix(t)
            o = o * tr['props']['tr'].opacity(t)
        drawn = []        # paint items in drawing order (bottom first)
        paths = []        # (world path) accumulated, in list order
        trim = None
        pending = []
        for si, s in enumerate(shapes):
            ty = s['ty']
            if ty == 'gr':
                sub_paths, sub_items = self._group_collect(s, t, M, o, lname, groups, list(gidx) + [si])
                paths += sub_paths
                pending.append(sub_items)
            elif ty == 'sh':
                paths.append(apply(M, s['props']['ks'].at(t)))
            elif ty == 'el':
                pr = s['props']
                paths.append(apply(M, ellipse_path(np.atleast_1d(pr['p'].at(t)), np.atleast_1d(pr['s'].at(t)), s['it'].get('d', 1))))
            elif ty == 'rc':
                pr = s['props']
                r = float(np.atleast_1d(pr['r'].at(t))[0]) if pr['r'].p is not None else 0.0
                paths.append(apply(M, rect_path(np.atleast_1d(pr['p'].at(t)), np.atleast_1d(pr['s'].at(t)), r, s['it'].get('d', 1))))
            elif ty == 'tm':
                pr = s['props']
                trim = (float(np.atleast_1d(pr['s'].at(t))[0]), float(np.atleast_1d(pr['e'].at(t))[0]),
                        float(np.atleast_1d(pr['o'].at(t))[0]), s['it'].get('m', 1))
            elif ty in ('fl', 'st', 'gf', 'gs'):
                pending.append(('paint', s, list(paths), trim))
        # draw: later list entries are below earlier ones
        for entry in reversed(pending):
            if isinstance(entry, list):
                drawn += entry
            else:
                _, s, ps, tri = entry
                paint = self._paint(s, t, M)
                drawn.append(Item(lname, list(groups), ps, paint, o * paint['o'], tri, gidx))
        return drawn

    def _group_collect(self, g, t, M, o, lname, groups, gidx=()):
        """Paths of a sub-group (for paints after it) and the items it draws itself."""
        shapes = g['children']
        tr = next((s for s in shapes if s['ty'] == 'tr'), None)
        M2, o2 = M, o
        if tr is not None:
            M2 = M @ tr['props']['tr'].matrix(t)
            o2 = o * tr['props']['tr'].opacity(t)
        items = self._group(shapes, t, M, o, lname, groups + [g['nm']], gidx)
        paths = []
        for s in shapes:
            if s['ty'] == 'sh':
                paths.append(apply(M2, s['props']['ks'].at(t)))
            elif s['ty'] == 'el':
                pr = s['props']
                paths.append(apply(M2, ellipse_path(np.atleast_1d(pr['p'].at(t)), np.atleast_1d(pr['s'].at(t)), s['it'].get('d', 1))))
            elif s['ty'] == 'rc':
                pr = s['props']
                r = float(np.atleast_1d(pr['r'].at(t))[0]) if pr['r'].p is not None else 0.0
                paths.append(apply(M2, rect_path(np.atleast_1d(pr['p'].at(t)), np.atleast_1d(pr['s'].at(t)), r, s['it'].get('d', 1))))
            elif s['ty'] == 'gr':
                p2, _ = self._group_collect(s, t, M2, o2, lname, groups + [g['nm']], ())
                paths += p2
        return paths, items

    def _paint(self, s, t, M):
        pr = s['props']
        ty = s['ty']
        o = float(np.atleast_1d(pr['o'].at(t))[0]) / 100
        if ty in ('fl', 'st'):
            c = np.atleast_1d(pr['c'].at(t)).astype(float)
            out = dict(ty=ty, c=c[:3], o=o, r=s['it'].get('r', 1))
        else:
            g = pr['g'].at(t)
            n = s['it']['g']['p']
            stops = g[:4 * n].reshape(n, 4)
            alpha = g[4 * n:].reshape(-1, 2) if len(g) > 4 * n else None
            sp = np.atleast_1d(pr['s'].at(t)).astype(float)[:2]
            ep = np.atleast_1d(pr['e'].at(t)).astype(float)[:2]
            f = lambda P: M[:2, :2] @ P + M[:2, 2]
            out = dict(ty=ty, kind='linear' if s['it'].get('t', 1) == 1 else 'radial', stops=stops, alpha=alpha,
                       s=f(sp), e=f(ep), o=o, M=M.copy(),
                       h=float(np.atleast_1d(pr['h'].at(t))[0]) if pr['h'].p is not None else 0.0,
                       a=float(np.atleast_1d(pr['a'].at(t))[0]) if pr['a'].p is not None else 0.0)
        if ty in ('st', 'gs'):
            sc = math.sqrt(abs(np.linalg.det(M[:2, :2])))
            out['w'] = float(np.atleast_1d(pr['w'].at(t))[0]) * sc
            out['lc'], out['lj'] = s['it'].get('lc', 2), s['it'].get('lj', 2)
        return out

    # -- structure
    def tree(self, comp=None, ind=''):
        comp = comp or self.root
        for l in comp.layers:
            anim = [k for k in ('a', 'p', 's', 'r', 'o') if self._animated(l.d.get('ks', {}).get(k))]
            par = f' parent={l.parent}' if l.parent is not None else ''
            print(f'{ind}[{l.ind}] ty{l.ty} "{l.name}"{par} ip={l.ip} op={l.op} st={l.st} anim={anim}')
            if l.ty == 4:
                self._tree_shapes(l.d.get('shapes', []), ind + '    ')
            if l.ty == 0:
                print(f'{ind}    precomp {l.ref}' + (' (time remap)' if l.tm else ''))
                self.tree(self.comp(l.ref), ind + '    ')

    def _animated(self, p):
        return isinstance(p, dict) and (p.get('a') == 1 or (isinstance(p.get('k'), list) and p['k'] and isinstance(p['k'][0], dict) and 't' in p['k'][0]))

    def _tree_shapes(self, shapes, ind):
        for s in shapes:
            ty = s['ty']
            extra = ''
            if ty == 'sh':
                k = s['ks']
                extra = f' keys={len(k["k"]) if self._animated(k) else 0}'
            elif ty in ('fl', 'st', 'gf', 'gs'):
                an = [k for k in ('c', 'o', 's', 'e', 'w') if self._animated(s.get(k))]
                if ty in ('gf', 'gs') and self._animated(s['g']['k']):
                    an.append('g')
                extra = f' anim={an}'
            elif ty == 'tr':
                an = [k for k in ('a', 'p', 's', 'r', 'o') if self._animated(s.get(k))]
                if an:
                    extra = f' anim={an}'
                else:
                    continue
            elif ty == 'tm':
                extra = ' anim=' + str([k for k in ('s', 'e', 'o') if self._animated(s.get(k))])
            print(f'{ind}{ty} "{s.get("nm", "")}"{extra}')
            if ty == 'gr':
                self._tree_shapes(s.get('it', []), ind + '    ')


if __name__ == '__main__':
    import sys
    A = Anim(sys.argv[1])
    A.tree()
