"""Fitting any of Apple's drawn parts (face features, fingers, flames) to Apple's pixels.

A Part is a closed outline drawn as a stack of layers, bottom to top:
  shade       the outline moved by (0, sdy), one colour at opacity sa (a soft darker shade above)
  crescents   the outline moved by (0, dy), one colour at opacity a each (the pale emboss light below)
  stroke      optional, a stroke of width w under the fill, so only its outer half shows
  edge        the outline filled with the edge gradient (vertical, ke stops)
  interior    the outline inset by a depth that depends on the edge direction (a + b at the top,
              a - b at the bottom, like an inner shadow), filled with the interior gradient (vertical,
              linear at an angle, or radial)
  glows       optional, the outline again (or the inset), with a radial opacity profile and one colour
              (a highlight or a shade inside the part, clipped to it by construction)

For any geometry (offsets, opacities, inset depths, gradient placement, and the outline itself) the
colours are solved exactly (bounded linear least squares over premultiplied pixels): the composite is
linear in every layer's colours once the opacities are known. Geometry is searched by least squares
on that solved residual (variable projection). Coverage comes from signed distances to the outline, so
moving an offset or inset is cheap and smooth."""
import math
import numpy as np
from matplotlib.path import Path as MPath
from scipy.optimize import least_squares, lsq_linear
from scipy.spatial import cKDTree
import fitkit as F

SIZE = 160
K = 512 / SIZE
GRID = F._grid(SIZE)


def orientation(pts):
    return 0.5 * np.sum(pts[:, 0] * np.roll(pts[:, 1], -1) - np.roll(pts[:, 0], -1) * pts[:, 1])


def sdf_at(path, P, per=40):
    """Signed distance (512 space, positive inside) of points P to the outline, and the outward normal
    (x, y) at the nearest outline point."""
    pts = F.sample(path, per)
    n = len(pts)
    area = orientation(pts)
    inside = MPath(np.vstack([pts, pts[:1]])).contains_points(P)
    _, j = cKDTree(pts).query(P)
    best = np.full(len(P), np.inf)
    nrm = np.zeros((len(P), 2))
    for off in (-1, 0):
        a, b = pts[(j + off) % n], pts[(j + off + 1) % n]
        ab = b - a
        L2 = np.maximum((ab * ab).sum(1), 1e-12)
        t = np.clip(((P - a) * ab).sum(1) / L2, 0, 1)
        d = np.hypot(*(P - (a + ab * t[:, None])).T)
        L = np.sqrt(L2)[:, None]
        on = np.column_stack([ab[:, 1], -ab[:, 0]]) / L
        if area < 0:
            on = -on
        better = d < best
        best = np.where(better, d, best)
        nrm = np.where(better[:, None], on, nrm)
    return np.where(inside, best, -best), nrm


def ramp(x):
    return np.clip(0.5 + x / K, 0, 1)


def depth(nrm, a, b, c=0.0):
    """Inset depth where the outward normal is nrm (n, 2): a + b at the top, a - b at the bottom, a + c at
    the left, a - c at the right (an inner shadow cast from that side)."""
    return a - b * nrm[:, 1] - c * nrm[:, 0]


def solid(c, a=1.0):
    return F.Grad('linear', (0, 0), (1, 0), [(0, tuple(np.clip(c, 0, 1)))], opacity=float(np.clip(a, 0, 1)))


def stops(cols, pos=None):
    pos = np.linspace(0, 1, len(cols)) if pos is None else pos
    return list(zip(pos, map(tuple, np.clip(cols, 0, 1))))


def solve_stack(under, stack, target, smooth=None, reg=1e-5, lo=0.0, hi=1.0, eq=()):
    """Colours of a stack of layers over `under` (n, 4 premultiplied) best matching target (n, 4).
    stack: [(A (n,) opacity, W (n, k) stop weights)], bottom first. Returns ([C_j (k_j, 3)], pred (n, 4)).
    smooth: per layer, a weight on second differences of its stops (or None)."""
    n = len(under)
    keep = np.ones(n)
    Ms = [None] * len(stack)
    for j in range(len(stack) - 1, -1, -1):
        A, W = stack[j]
        Ms[j] = W * (A * keep)[:, None]
        keep = keep * (1 - A)
    M = np.column_stack(Ms)
    m = M.shape[1]
    rows = [M, math.sqrt(reg) * np.eye(m)]
    if smooth:
        col = 0
        for (A, W), s in zip(stack, smooth):
            k = W.shape[1]
            if s and k > 2:
                D = np.zeros((k - 2, m))
                for i in range(k - 2):
                    D[i, col + i], D[i, col + i + 1], D[i, col + i + 2] = 1, -2, 1
                rows.append(math.sqrt(s) * D)
            col += k
    offs = np.cumsum([0] + [W.shape[1] for _, W in stack])
    for ja, Ra, jb, Rb, wgt in eq:            # rows: Ra @ C_ja - Rb @ C_jb = 0, weighted
        E = np.zeros((Ra.shape[0], m))
        E[:, offs[ja]:offs[ja + 1]] = Ra
        E[:, offs[jb]:offs[jb + 1]] -= Rb
        rows.append(wgt * E)
    Mr = np.vstack(rows)
    base_rgb = under[:, :3] * keep[:, None]
    out = np.zeros((m, 3))
    lo3, hi3 = np.broadcast_to(lo, 3), np.broadcast_to(hi, 3)
    for ch in range(3):
        b = np.concatenate([target[:, ch] - base_rgb[:, ch], np.zeros(Mr.shape[0] - n)])
        out[:, ch] = lsq_linear(Mr, b, bounds=(lo3[ch], hi3[ch]), method='bvls').x
    pred = np.zeros((n, 4))
    pred[:, :3] = base_rgb + M @ out
    a = under[:, 3].copy()
    for A, W in stack:
        a = a * (1 - A) + A
    pred[:, 3] = a
    res, c = [], 0
    for A, W in stack:
        k = W.shape[1]
        res.append(out[c:c + k]); c += k
    return res, pred


class Part:
    """See the module docstring. Options:
      interior: 'vertical' | 'linear' (angle searched) | 'radial' (centre and radii searched) | 'flat'
      k, ke: stops of the interior and edge gradients (ke = 0: no edge layer, the interior fills the outline)
      inset: (a, b) start depths; crescents: list of start dy; shade: start dy or None; stroke: width or 0
      glows: list of dicts {fx, fy, r, inset: bool}: radial highlight/shade spots inside the part
      corners: indices of anchors that may be sharp (not smoothed)"""

    def __init__(self, name, path, interior='vertical', k=4, ke=3, inset=(4.0, 2.0), crescents=(4.0,), shade=-3.0,
                 stroke=0.0, glows=(), corners=(), angle=90.0, radial=(0.0, -0.3, 1.0, 1.0), fit_outline=True,
                 smooth=0.01, lo=0.0, hi=1.0, cont=1.0, edge_angle=None, max_inset=16.0, fade=None):
        self.name, self.path = name, path
        self.interior, self.k, self.ke = interior, k, ke
        self.ia, self.ib = inset[0], inset[1]
        self.ic = inset[2] if len(inset) > 2 else 0.0
        self.cont = cont
        self.edge_angle = edge_angle
        self.max_inset = max_inset
        # fade: the part's base (the end it grows from, opposite the direction `angle`) blends into what
        # it sits on: a layer over it in that colour, opaque at the base, clear `length` of the way up
        self.fade = dict(fade) if fade else None
        self.fade_cols = np.tile([0.95, 0.75, 0.2], (2, 1))
        self.cdy = list(crescents)
        self.ca = [0.5] * len(self.cdy)
        self.sdy, self.sa = shade, 0.3
        self.stroke_w = stroke
        self.glows = [dict(fx=g.get('fx', 0.0), fy=g.get('fy', -0.4), r=g.get('r', 0.6), a=g.get('a', 0.5),
                           inset=g.get('inset', True), sy=g.get('sy', 1.0), ang=g.get('ang', 0.0)) for g in glows]
        self.corners = list(corners)
        self.angle = angle
        self.radial = np.array(radial, float)
        self.do_outline = fit_outline
        self.smooth, self.lo, self.hi = smooth, lo, hi
        # solved colours
        self.edge_cols = np.tile([0.4, 0.2, 0.0], (max(ke, 1), 1))
        self.int_cols = np.tile([0.62, 0.38, 0.03], (k, 1))
        self.ccols = [np.ones(3) for _ in self.cdy]
        self.scol = np.zeros(3)
        self.stroke_col = np.zeros(3)
        self.gcols = [np.ones(3) for _ in self.glows]
        self.inset_path = None

    # --- geometry vector ------------------------------------------------------------------------
    def geo_spec(self, outline=False):
        spec = []
        if self.ke > 0:
            mi = getattr(self, 'max_inset', 16.0)
            spec += [('ia', min(self.ia, mi * 0.9), 0.3, mi), ('ib', self.ib, -mi / 2, mi / 2), ('ic', self.ic, -mi / 2, mi / 2)]
        for j, (dy, a) in enumerate(zip(self.cdy, self.ca)):
            spec += [(f'c{j}', dy, 0.3, 16.0), (f'ca{j}', a, 0.0, 1.0)]
        if self.sdy is not None:
            spec += [('s', self.sdy, -16.0, -0.3), ('sa', self.sa, 0.0, 1.0)]
        if self.stroke_w > 0:
            spec += [('w', self.stroke_w, 1.0, 20.0)]
        if self.interior == 'linear':
            spec += [('ang', self.angle, -180.0, 360.0)]
        if self.interior == 'radial':
            spec += [('fx', self.radial[0], -1.2, 1.2), ('fy', self.radial[1], -1.2, 1.2), ('sx', self.radial[2], 0.3, 3.0),
                     ('sy', self.radial[3], 0.3, 3.0)]
        for j, g in enumerate(self.glows):
            spec += [(f'g{j}x', g['fx'], -1.2, 1.2), (f'g{j}y', g['fy'], -1.2, 1.2), (f'g{j}r', g['r'], 0.1, 2.5),
                     (f'g{j}a', g['a'], 0.0, 1.0), (f'g{j}s', g['sy'], 0.3, 3.0)]
        if getattr(self, 'fade', None):
            spec += [('fl', self.fade.get('length', 0.25), 0.04, 0.7)]
        return spec

    def set_geo(self, d):
        self.ia, self.ib, self.ic = d.get('ia', self.ia), d.get('ib', self.ib), d.get('ic', self.ic)
        room = self.ia - 0.3
        tot = abs(self.ib) + abs(self.ic)
        if tot > room:
            self.ib, self.ic = self.ib * room / tot, self.ic * room / tot
        self.cdy = [d.get(f'c{j}', v) for j, v in enumerate(self.cdy)]
        self.ca = [d.get(f'ca{j}', v) for j, v in enumerate(self.ca)]
        if self.sdy is not None:
            self.sdy, self.sa = d.get('s', self.sdy), d.get('sa', self.sa)
        self.stroke_w = d.get('w', self.stroke_w)
        self.angle = d.get('ang', self.angle)
        self.radial = np.array([d.get('fx', self.radial[0]), d.get('fy', self.radial[1]), d.get('sx', self.radial[2]), d.get('sy', self.radial[3])])
        for j, g in enumerate(self.glows):
            g['fx'], g['fy'], g['r'], g['a'], g['sy'] = (d.get(f'g{j}x', g['fx']), d.get(f'g{j}y', g['fy']), d.get(f'g{j}r', g['r']),
                                                        d.get(f'g{j}a', g['a']), d.get(f'g{j}s', g['sy']))
        if getattr(self, 'fade', None) and 'fl' in d:
            self.fade['length'] = d['fl']

    # --- gradients --------------------------------------------------------------------------------
    def edge_grad(self, cols=None, path=None):
        x0, y0, x1, y1 = (path or self.path).bounds()
        cols = self.edge_cols if cols is None else cols
        if getattr(self, 'edge_angle', None) is None:
            return F.Grad('linear', (0, y0), (0, y1), stops(cols))
        cx, cy, hw, hh = (x0 + x1) / 2, (y0 + y1) / 2, (x1 - x0) / 2, (y1 - y0) / 2
        a = math.radians(self.edge_angle)
        ux, uy = math.cos(a), math.sin(a)
        ext = abs(ux) * hw + abs(uy) * hh
        return F.Grad('linear', (cx - ux * ext, cy - uy * ext), (cx + ux * ext, cy + uy * ext), stops(cols))

    def int_grad(self, cols=None, path=None):
        cols = self.int_cols if cols is None else cols
        x0, y0, x1, y1 = (path or self.path).bounds()
        cx, cy, hw, hh = (x0 + x1) / 2, (y0 + y1) / 2, (x1 - x0) / 2, (y1 - y0) / 2
        if self.interior in ('vertical', 'flat'):
            return F.Grad('linear', (0, y0), (0, y1), stops(cols))
        if self.interior == 'linear':
            a = math.radians(self.angle)
            ux, uy = math.cos(a), math.sin(a)
            ext = abs(ux) * hw + abs(uy) * hh
            return F.Grad('linear', (cx - ux * ext, cy - uy * ext), (cx + ux * ext, cy + uy * ext), stops(cols))
        fx, fy, sx, sy = self.radial
        px, py = cx + fx * hw, cy + fy * hh
        rx, ry = max(hw * sx, 1), max(hh * sy, 1)
        return F.Grad('radial', (px, py), (px, py + ry), stops(cols), sx=rx / ry)

    def glow_grad(self, j, col=None, path=None):
        g = self.glows[j]
        x0, y0, x1, y1 = (path or self.path).bounds()
        cx, cy, hw, hh = (x0 + x1) / 2, (y0 + y1) / 2, (x1 - x0) / 2, (y1 - y0) / 2
        px, py = cx + g['fx'] * hw, cy + g['fy'] * hh
        r = max(g['r'] * max(hw, hh), 1)
        c = tuple(np.clip(self.gcols[j] if col is None else col, 0, 1))
        return F.Grad('radial', (px, py), (px, py + r), [(0, c), (1, c)], alphas=[(0, 1), (0.5, 0.5), (1, 0)],
                      opacity=float(np.clip(g['a'], 0, 1)), sx=1.0 / max(g['sy'], 1e-3), angle=g.get('ang', 0.0))

    def fade_grad(self, cols=None, path=None):
        """Linear along the fade's direction, from the base end of the part to `length` of the way up,
        opaque at the base and clear at the end."""
        x0, y0, x1, y1 = (path or self.path).bounds()
        cx, cy, hw, hh = (x0 + x1) / 2, (y0 + y1) / 2, (x1 - x0) / 2, (y1 - y0) / 2
        a = math.radians(self.fade['angle'])
        ux, uy = math.cos(a), math.sin(a)
        ext = abs(ux) * hw + abs(uy) * hh
        base = (cx - ux * ext, cy - uy * ext)
        L = 2 * ext * self.fade['length']
        cols = self.fade_cols if cols is None else cols
        return F.Grad('linear', base, (base[0] + ux * L, base[1] + uy * L), stops(cols), alphas=[(0, 1), (1, 0)])

    @staticmethod
    def t_of(grad, P):
        return F.Spec(grad.kind, grad.p0, grad.p1, sx=grad.sx, sy=grad.sy, angle=grad.angle).t(P)

    # --- the stack on pixels P --------------------------------------------------------------------
    def stack(self, P, path=None, sd=None, nrm=None):
        path = path or self.path
        if sd is None:
            sd, nrm = sdf_at(path, P)
        cov = ramp(sd)
        S, smooth = [], []
        self._eq = []
        one = np.ones((len(P), 1))
        if self.sdy is not None:
            sds, _ = sdf_at(path, P - [0, self.sdy])
            S.append((ramp(sds) * self.sa, one)); smooth.append(0)
        for dy, a in sorted(zip(self.cdy, self.ca), key=lambda t: -t[0]):     # the farthest crescent lowest
            sdc, _ = sdf_at(path, P - [0, dy])
            S.append((ramp(sdc) * a, one)); smooth.append(0)
        if self.stroke_w > 0:
            S.append((np.clip(0.5 + (self.stroke_w / 2 - np.abs(sd)) / K, 0, 1), one)); smooth.append(0)
        if self.ke > 0:
            eg = self.edge_grad(np.zeros((self.ke, 3)), path)
            S.append((cov, F.hat(self.t_of(eg, P), np.linspace(0, 1, self.ke)))); smooth.append(self.smooth)
            dd = sd - depth(nrm, self.ia, self.ib, self.ic)
            a_in = ramp(dd)
        else:
            a_in = cov
        ig = self.int_grad(np.zeros((self.k, 3)), path)
        Wi = F.hat(self.t_of(ig, P), np.linspace(0, 1, self.k))
        S.append((a_in, Wi)); smooth.append(self.smooth)
        if self.ke > 0 and self.cont > 0:
            near = np.abs(dd) < K * 0.7
            if near.any():
                We = S[-2][1]
                self._eq = [(len(S) - 2, We[near], len(S) - 1, Wi[near], self.cont)]
        for j, g in enumerate(self.glows):
            gg = self.glow_grad(j, np.zeros(3), path)
            _, A = F._field_at(gg, P)
            S.append(((a_in if g['inset'] else cov) * A * gg.opacity, one)); smooth.append(0)
        if getattr(self, 'fade', None):
            fg = self.fade_grad(np.zeros((2, 3)), path)
            t = self.t_of(fg, P)
            S.append((cov * (1 - t), F.hat(t, [0.0, 1.0]))); smooth.append(0)
        return S, smooth

    def assign(self, cols):
        it = iter(cols)
        if self.sdy is not None:
            self.scol = next(it)[0]
        order = sorted(range(len(self.cdy)), key=lambda j: -self.cdy[j])
        for j in order:
            self.ccols[j] = next(it)[0]
        if self.stroke_w > 0:
            self.stroke_col = next(it)[0]
        if self.ke > 0:
            self.edge_cols = next(it)
        self.int_cols = next(it)
        for j in range(len(self.glows)):
            self.gcols[j] = next(it)[0]
        if getattr(self, 'fade', None):
            self.fade_cols = next(it)

    def solve(self, P, under, target, path=None):
        S, sm = self.stack(P, path)
        cols, pred = solve_stack(under, S, target, smooth=sm, lo=self.lo, hi=self.hi, eq=self._eq)
        return cols, pred

    # --- fitting ------------------------------------------------------------------------------------
    def pixels(self, free, pad=24.0):
        x0, y0, x1, y1 = self.path.bounds()
        lo_y = y0 + min([self.sdy or 0, 0]) - pad
        hi_y = y1 + max(self.cdy + [0]) + pad
        sel = (GRID[:, 0] > x0 - pad) & (GRID[:, 0] < x1 + pad) & (GRID[:, 1] > lo_y) & (GRID[:, 1] < hi_y) & free
        return np.nonzero(sel)[0]

    def fit(self, under_all, target_all, free, outline=None, max_nfev=40, verbose=False):
        """under_all, target_all: (160*160, 4) premultiplied; free: bool, pixels no later part covers."""
        pix = self.pixels(free)
        P, U, T = GRID[pix], under_all[pix], target_all[pix]
        spec = self.geo_spec()
        names = [s[0] for s in spec]
        x0 = np.array([s[1] for s in spec], float)
        lo = np.array([s[2] for s in spec]); hi = np.array([s[3] for s in spec])
        x0 = np.clip(x0, lo + 1e-6, hi - 1e-6)

        def resid(x):
            self.set_geo(dict(zip(names, x)))
            cols, pred = self.solve(P, U, T)
            return (pred - T).ravel()
        if names:
            r = least_squares(resid, x0, bounds=(lo, hi), diff_step=1e-3, max_nfev=max_nfev, x_scale='jac')
            self.set_geo(dict(zip(names, r.x)))
        cols, pred = self.solve(P, U, T)
        self.assign(cols)
        e0 = np.abs(pred - T).mean() * 255
        if self.do_outline if outline is None else outline:
            self.fit_shape(P, U, T)
            cols, pred = self.solve(P, U, T)
            self.assign(cols)
            # the geometry again, for the moved outline
            if names:
                x0 = np.clip(np.array([self._get(n) for n in names], float), lo + 1e-6, hi - 1e-6)
                r = least_squares(resid, x0, bounds=(lo, hi), diff_step=1e-3, max_nfev=max_nfev // 2, x_scale='jac')
                self.set_geo(dict(zip(names, r.x)))
            cols, pred = self.solve(P, U, T)
            self.assign(cols)
        if verbose:
            print(f'  {self.name}: {e0:.2f} -> {np.abs(pred - T).mean() * 255:.2f} over {len(pix)} px')
        return np.abs(pred - T).mean() * 255

    def _get(self, n):
        if n in ('ia', 'ib', 'ic'):
            return getattr(self, n)
        if n.startswith('ca'):
            return self.ca[int(n[2:])]
        if n.startswith('c'):
            return self.cdy[int(n[1:])]
        if n == 's':
            return self.sdy
        if n == 'sa':
            return self.sa
        if n == 'w':
            return self.stroke_w
        if n == 'ang':
            return self.angle
        if n in ('fx', 'fy', 'sx', 'sy'):
            return self.radial[('fx', 'fy', 'sx', 'sy').index(n)]
        if n == 'fl':
            return self.fade['length']
        if n.startswith('g'):
            j, key = int(n[1:-1]), n[-1]
            return self.glows[j][{'x': 'fx', 'y': 'fy', 'r': 'r', 'a': 'a', 's': 'sy'}[key]]
        raise KeyError(n)

    def fit_shape(self, P, U, T, max_nfev=30):
        """Move the outline's anchors and handles to match Apple's pixels, colours re-solved each step."""
        v0, i0, o0 = self.path.v.copy(), self.path.i.copy(), self.path.o.copy()
        n = len(v0)
        corner = np.zeros(n, bool); corner[self.corners] = True

        def build(x):
            x = x.reshape(3, n, 2)
            return F.Path(v0 + x[0], i0 + x[1], o0 + x[2])

        def resid(x):
            p = build(x)
            cols, pred = self.solve(P, U, T, path=p)
            xx = x.reshape(3, n, 2)
            # handles stay smooth (opposite) except at corners and about a third of the way to the
            # neighbouring anchor; anchors stay near the traced outline
            sm = (p.i + p.o)[~corner].ravel() * 0.03
            nxt = np.roll(p.v, -1, 0) - p.v
            prv = np.roll(p.v, 1, 0) - p.v
            lo_ = np.hypot(*p.o.T) - np.hypot(*nxt.T) * 0.36
            li_ = np.hypot(*p.i.T) - np.hypot(*prv.T) * 0.36
            return np.concatenate([(pred - T).ravel(), sm, 0.006 * lo_, 0.006 * li_, xx[0].ravel() * 0.002])
        x0 = np.zeros(3 * n * 2)
        r = least_squares(resid, x0, diff_step=1e-2, max_nfev=max_nfev, x_scale=1.0)
        self.path = build(r.x)

    def make_inset(self):
        """The interior's outline: the level set {signed distance = inset depth}, traced on a fine grid
        (so thin ends shrink instead of folding over), refitted starting from the outline's own anchors."""
        if self.ke <= 0:
            self.inset_path = None
            return
        import contourpy
        from segment import fit_shape_c
        x0, y0, x1, y1 = self.path.bounds()
        xs, ys = np.arange(x0 - 2, x1 + 2.01, 0.75), np.arange(y0 - 2, y1 + 2.01, 0.75)
        X, Y = np.meshgrid(xs, ys)
        P = np.column_stack([X.ravel(), Y.ravel()])
        sd, nrm = sdf_at(self.path, P, per=64)
        f = (sd - depth(nrm, self.ia, self.ib, self.ic)).reshape(X.shape)
        lines = contourpy.contour_generator(x=xs, y=ys, z=f).lines(0.0)
        if not lines:
            self.inset_path = None
            return
        pts = np.asarray(max(lines, key=len))
        self.inset_path = fit_shape_c(self.path, pts, corners=self.corners, smooth_w=0.01)

    # --- drawing ------------------------------------------------------------------------------------
    def layers(self):
        out = []
        if self.sdy is not None and self.sa > 0.01:
            out.append(F.Layer(self.name + ' shade', self.path.moved(0, self.sdy), [solid(self.scol, self.sa)]))
        for j in sorted(range(len(self.cdy)), key=lambda j: -self.cdy[j]):
            if self.ca[j] > 0.01:
                out.append(F.Layer(self.name + f' light {j}', self.path.moved(0, self.cdy[j]), [solid(self.ccols[j], self.ca[j])]))
        paints = []
        if self.stroke_w > 0:
            paints.append(F.Stroke(solid(self.stroke_col), self.stroke_w))
        if self.ke > 0:
            paints.append(self.edge_grad())
            out.append(F.Layer(self.name, self.path, paints))
            if self.inset_path is None:
                self.make_inset()
            inner = self.inset_path
            out.append(F.Layer(self.name + ' interior', inner, [self.int_grad(path=self.path)]))
        else:
            paints.append(self.int_grad())
            out.append(F.Layer(self.name, self.path, paints))
            inner = self.path
        for j, g in enumerate(self.glows):
            out.append(F.Layer(self.name + f' glow {j}', inner if g['inset'] else self.path, [self.glow_grad(j)]))
        if getattr(self, 'fade', None):
            out.append(F.Layer(self.name + ' fade', self.path, [self.fade_grad()]))
        return out


def premul(img):
    return img.reshape(-1, 4).astype(float)


def fit_parts(parts, ref, base, rounds=2, verbose=True, outline_rounds=(1,)):
    """Fit parts in drawing order against Apple's image ref (premultiplied, 160 px), over base layers."""
    target = premul(ref)
    for rnd in range(rounds):
        for k, p in enumerate(parts):
            under_layers = base + [l for q in parts[:k] for l in q.layers()]
            under = premul(F.render_soft(under_layers))
            over = [l for q in parts[k + 1:] for l in q.layers()]
            over_a = F.render_soft(over)[..., 3].ravel() if over else np.zeros(SIZE * SIZE)
            free = over_a < 0.02
            p.inset_path = None
            p.fit(under, target, free, outline=(rnd in outline_rounds) and p.do_outline, verbose=verbose)
            p.make_inset()
    return base + [l for p in parts for l in p.layers()]
