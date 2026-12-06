"""Segmentation and outline tracing helpers for the part fitter."""
import math
import numpy as np
from scipy import ndimage
import fitkit as F
from features import free_path_params, path_of
from faces import hsv, comps, pick, outline_of, init_ellipse


def fit_shape_c(path, pts, corners=(), smooth_w=0.02, max_nfev=400):
    """Fit a path to outline points; handles stay balanced except at corner anchors."""
    P = F.Params()
    free_path_params(P, 'p', path)
    mask = np.ones(len(path), bool)
    mask[list(corners)] = False

    def extra(v):
        return smooth_w * (v['p_i'] + v['p_o'])[mask].ravel()
    F.fit_outline(P, lambda v: path_of(v, 'p'), pts, extra=extra, max_nfev=max_nfev)
    return path_of(P.unpack(P.x0()), 'p')


def mean_dist(p, pts):
    return float(np.min(np.hypot(*(F.sample(p, 32)[:, None, :] - pts[None, :, :]).transpose(2, 0, 1)), 1).mean())


def heart_corners(pts):
    """The tip (farthest from the centroid) and the notch (nearest the centroid, on the far side) of a
    heart-shaped outline."""
    c = pts.mean(0)
    d = np.hypot(*(pts - c).T)
    tip = pts[np.argmax(d)]
    far = ((pts - c) @ (tip - c)) < 0
    notch = pts[far][np.argmin(d[far])]
    return [tip, notch]


def traced(field, mask, n=8, corner_at=None, grow=2, level=0.5):
    """An n-anchor outline of the field's level set around mask. corner_at: None, 'tip' (the outline
    point farthest from the centroid gets a sharp anchor 0), 'heart' (sharp tip and notch) or a list
    of points that get the nearest anchors, made sharp."""
    pts = outline_of(field, mask, level=level, grow=grow)
    if corner_at == 'heart' or isinstance(corner_at, (list, tuple)):
        cps = heart_corners(pts) if corner_at == 'heart' else [np.asarray(c, float) for c in corner_at]
        init = init_ellipse(pts, n)
        used = []
        for cp in cps:
            d = np.hypot(*(init.v - cp).T)
            d[used] = np.inf
            k = int(np.argmin(d))
            init.v[k] = cp
            used.append(k)
        p = fit_shape_c(init, pts, corners=used)
        p.corner_idx = used
        return p, mean_dist(p, pts)
    if corner_at is None:
        p = fit_shape_c(init_ellipse(pts, n), pts)
        return p, mean_dist(p, pts)
    c = pts.mean(0)
    tip = pts[np.argmax(np.hypot(*(pts - c).T))] if corner_at == 'tip' else np.asarray(corner_at, float)
    u = (tip - c) / np.hypot(*(tip - c))
    v = np.array([-u[1], u[0]])
    pu, pv = (pts - c) @ u, (pts - c) @ v
    mid = c + u * (pu.max() + pu.min()) / 2 + v * (pv.max() + pv.min()) / 2
    rx, ry = (pu.max() - pu.min()) / 2, (pv.max() - pv.min()) / 2
    init = F.ellipse_path(mid[0], mid[1], rx, max(ry, 2), n, rot=math.degrees(math.atan2(u[1], u[0])), start=0.0)
    p = fit_shape_c(init, pts, corners=[0])
    return p, mean_dist(p, pts)


def init_from_contour(pts, n, bend=6.0, start='left'):
    """n anchors spread along a traced outline, denser where it bends (finger tips, gaps), as a smooth
    path through them, from its leftmost point along its lower side (the way ellipse_path runs)."""
    pts = np.asarray(pts, float)
    if np.hypot(*(pts[0] - pts[-1])) < 1e-6:
        pts = pts[:-1]
    from parts import orientation
    if orientation(pts) > 0:
        pts = pts[::-1]
    m = len(pts)
    seg = np.hypot(*(np.roll(pts, -1, 0) - pts).T)
    # turning angle per point, smoothed
    a = np.roll(pts, -1, 0) - pts
    b = pts - np.roll(pts, 1, 0)
    ang = np.abs(np.arctan2(a[:, 0] * b[:, 1] - a[:, 1] * b[:, 0], (a * b).sum(1)))
    from scipy.ndimage import gaussian_filter1d
    ang = gaussian_filter1d(ang, 3, mode='wrap')
    w = seg * (1 + bend * ang / max(ang.mean(), 1e-9) / 10)
    s0 = int(np.argmin(pts[:, 0])) if start == 'left' else 0
    order = np.roll(np.arange(m), -s0)
    wo = w[order]
    cum = np.concatenate([[0.0], np.cumsum(wo)[:-1]])
    targets = np.linspace(0, cum[-1] + wo[-1], n, endpoint=False)
    idx = [order[min(int(np.searchsorted(cum, t)), m - 1)] for t in targets]
    return F.smooth_path(pts[idx], closed=True, tension=1.0)


def traced_complex(field, mask, n, corners=(), grow=2, level=0.5, bend=6.0):
    """An outline with many anchors for a complex silhouette (a hand): anchors placed along the traced
    outline, denser at bends; `corners` are points whose nearest anchors become sharp."""
    pts = outline_of(field, mask, level=level, grow=grow)
    init = init_from_contour(pts, n, bend=bend)
    used = []
    for cp in corners:
        d = np.hypot(*(init.v - np.asarray(cp, float)).T)
        d[used] = np.inf
        k = int(np.argmin(d))
        init.v[k] = cp
        init.i[k] = 0; init.o[k] = 0
        used.append(k)
    p = fit_linear(init, pts, corners=used)
    p.corner_idx = used
    return p, mean_dist(p, pts)


def auto_corners(pts, thr_deg=60.0, win=7.0, sep=20.0):
    """Sharp points of a traced outline (flame tips, notches): where the direction turns by more than
    thr_deg over +-win units of arc length, local maxima at least sep apart."""
    pts = np.asarray(pts, float)
    if np.hypot(*(pts[0] - pts[-1])) < 1e-6:
        pts = pts[:-1]
    m = len(pts)
    seg = np.hypot(*(np.roll(pts, -1, 0) - pts).T)
    step = max(int(round(win / max(np.median(seg), 1e-6))), 1)
    a = pts - np.roll(pts, step, 0)
    b = np.roll(pts, -step, 0) - pts
    ang = np.degrees(np.abs(np.arctan2(a[:, 0] * b[:, 1] - a[:, 1] * b[:, 0], (a * b).sum(1))))
    cand = [i for i in range(m) if ang[i] > thr_deg and ang[i] >= ang[(i - 1) % m] and ang[i] >= ang[(i + 1) % m]]
    cand.sort(key=lambda i: -ang[i])
    out = []
    for i in cand:
        if all(np.hypot(*(pts[i] - pts[j])) > sep for j in out):
            out.append(i)
    return [pts[i] for i in out]


def fit_linear(path, pts, corners=(), iters=40, smooth_w=0.3, cr_w=0.05, stay_w=0.01):
    """Fit a closed bezier path to outline points by alternating: assign each point to its nearest
    place on the path (segment, t), then solve every anchor and handle at once by linear least squares
    (the curve is linear in them). Smooth anchors keep opposite handles (i = -o) and handles near the
    Catmull-Rom ones; corners are free. Fast for outlines with many anchors."""
    from scipy.spatial import cKDTree
    from scipy.sparse import lil_matrix
    from scipy.sparse.linalg import lsqr
    pts = np.asarray(pts, float)
    n = len(path.v)
    V, I, O = path.v.copy(), path.i.copy(), path.o.copy()
    corner = np.zeros(n, bool)
    corner[list(corners)] = True
    per = 64
    tt = np.linspace(0, 1, per, endpoint=False)
    # unknown layout: x = [V (n,2), O (n,2), I (n,2)] flattened per coordinate: index(kind, k) for one axis
    idx = lambda kind, k: kind * n + (k % n)
    for it in range(iters):
        # samples of the current path with their (segment, t)
        segs = []
        for k in range(n):
            a, b = k, (k + 1) % n
            p0, p1, p2, p3 = V[a], V[a] + O[a], V[b] + I[b], V[b]
            u = 1 - tt[:, None]
            t = tt[:, None]
            segs.append(u ** 3 * p0 + 3 * u * u * t * p1 + 3 * u * t * t * p2 + t ** 3 * p3)
        S = np.vstack(segs)
        _, j = cKDTree(S).query(pts)
        sk, t = j // per, tt[j % per]
        rows = len(pts) + 2 * n + 2 * n + 3 * n
        A = lil_matrix((rows, 3 * n))
        bx, by = np.zeros(rows), np.zeros(rows)
        u = 1 - t
        w0, w1, w2, w3 = u ** 3, 3 * u * u * t, 3 * u * t * t, t ** 3
        for r, (k, a0, a1, a2, a3) in enumerate(zip(sk, w0, w1, w2, w3)):
            kb = (k + 1) % n
            # B = (a0 + a1) V_k + a1 O_k + a2 I_kb + (a2 + a3) V_kb
            A[r, idx(0, k)] += a0 + a1
            A[r, idx(1, k)] += a1
            A[r, idx(2, kb)] += a2
            A[r, idx(0, kb)] += a2 + a3
            bx[r], by[r] = pts[r]
        r = len(pts)
        sc = np.sqrt(len(pts) / max(n, 1))
        for k in range(n):
            if not corner[k]:
                A[r, idx(1, k)] = smooth_w * sc; A[r, idx(2, k)] = smooth_w * sc          # O + I = 0
                r += 1
                # O ~ (V[k+1] - V[k-1]) / 6, I ~ -(V[k+1] - V[k-1]) / 6
                A[r, idx(1, k)] = cr_w * sc; A[r, idx(0, k + 1)] = -cr_w * sc / 6; A[r, idx(0, k - 1)] = cr_w * sc / 6
                r += 1
                A[r, idx(2, k)] = cr_w * sc; A[r, idx(0, k + 1)] = cr_w * sc / 6; A[r, idx(0, k - 1)] = -cr_w * sc / 6
                r += 1
            else:
                r += 3
            # stay near the current solution (damping)
            A[r, idx(0, k)] = stay_w * sc; bx[r], by[r] = V[k] * stay_w * sc
            r += 1
        A = A[:r].tocsr()
        bx, by = bx[:r], by[:r]
        x = lsqr(A, bx, atol=1e-10, btol=1e-10, iter_lim=5000)[0]
        y = lsqr(A, by, atol=1e-10, btol=1e-10, iter_lim=5000)[0]
        V = np.column_stack([x[:n], y[:n]])
        O = np.column_stack([x[n:2 * n], y[n:2 * n]])
        I = np.column_stack([x[2 * n:], y[2 * n:]])
    return F.Path(V, I, O)
