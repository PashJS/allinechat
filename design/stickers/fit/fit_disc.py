"""Apple's face disc, as Apple builds it: the disc with a vertical body gradient and a vignette that
darkens it towards the edge (more at the bottom); and the highlight, a smaller concentric disc filled
with a pale colour whose opacity fades from the top downwards. Its top edge is crisp, inset from the
face's edge, with the orange rim showing outside it."""
import json, sys
import numpy as np
from scipy import ndimage
from scipy.optimize import least_squares
import fitkit as F

# python3 fit_disc.py <out.png> <out.pkl> <lo r,g,b> <apple names...>
OUT_PNG, OUT_PKL = sys.argv[1], sys.argv[2]
LO = tuple(map(float, sys.argv[3].split(',')))
NAMES = sys.argv[4:]
refs = [F.straight(F.apple(n)) for n in NAMES]
CX, CY, R = 256.25, 256.2, 232.1
K = 512 / 160
BODY_POS = list(np.linspace(0, 1, 10))


def face_mask(s):
    yy, xx = np.mgrid[0:160, 0:160]
    feat = (s[..., 0] < 0.75) & (s[..., 3] > 0.5) & (np.hypot(xx - 79.6, yy - 79.6) < 62)
    near = ndimage.binary_dilation(feat, iterations=3)
    return near, s[..., 3] > 0.4


pix_list, tgt_list = [], []
for s in refs:
    near, inside = face_mask(s)
    m = (~near & inside).ravel()
    pix_list.append(np.nonzero(m)[0]); tgt_list.append(s.reshape(-1, 4)[m, :3])
G = F._grid(160)
Gall = np.concatenate([G[p] for p in pix_list])
tgt = np.concatenate(tgt_list)


def mono(inc):
    return np.minimum(np.cumsum(inc), 1.0)


def parts(q):
    y0, y1, dv, rv, v1, v2, v3, v4, rh, hy, ya, yb, h1, h2, h3, dr, rr_, e1, e2, e3 = q
    body = F.Spec('linear', (0, y0), (0, y1), pos=BODY_POS)
    va = mono([v1, v2, v3, v4])
    vig = F.Spec('radial', (CX, CY - dv), (CX, CY - dv + rv), alpha=[(0, 0), (0.6, 0), (0.75, va[0]), (0.87, va[1]), (0.95, va[2]), (1, va[3])])
    # the highlight: a disc of radius rh centred hy below the face's centre; opacity by height
    ha = [(0.0, h1), (0.35, h2), (0.7, h3), (1.0, 0.0)]
    ea = mono([e1, e2, e3])
    ring = F.Spec('radial', (CX, CY + dr), (CX, CY + dr + rr_), alpha=[(0, 0), (0.8, 0), (0.9, ea[0]), (0.96, ea[1]), (1, ea[2])])
    return body, vig, ring, (rh, hy, ya, yb, ha)


def maps(q):
    body, vig, ring, (rh, hy, ya, yb, ha) = parts(q)
    Wb = F.hat(body.t(Gall), BODY_POS)
    va = np.interp(vig.t(Gall), [p for p, _ in vig.alpha], [a for _, a in vig.alpha])
    ra = np.interp(ring.t(Gall), [p for p, _ in ring.alpha], [a for _, a in ring.alpha])
    r = np.hypot(Gall[:, 0] - CX, Gall[:, 1] - (CY + hy))
    cov = np.clip((rh - r) / K + 0.5, 0, 1)
    t = np.clip((Gall[:, 1] - ya) / max(yb - ya, 1e-6), 0, 1)
    hal = np.interp(t, [p for p, _ in ha], [a for _, a in ha]) * cov
    one = np.ones((len(Gall), 1))
    return Wb, [(va, one), (ra, one), (hal, one)]


def residual(q):
    Wb, ov = maps(q)
    cols, pred = F.solve_layers(Wb, ov, tgt, smooth=0.5, lo=LO)
    return (pred - tgt).ravel()


q0 = np.array([24.5, 470.0, 21.8, 224.9, 0.2, 0.16, 0.38, 0.17, 208.4, -1.5, 46.5, 227.8, 1.0, 0.66, 0.2, 10.0, 232.0, 0.15, 0.25, 0.4])
lo = np.array([24, 300, -50, 150, 0, 0, 0, 0, 170, -40, 0, 120, 0, 0, 0, -60, 180, 0, 0, 0])
hi = np.array([200, 470, 200, 500, 1, 1, 1, 1, 232, 60, 200, 450, 1, 1, 1, 60, 300, 1, 1, 1])
print('start rms', round(float(np.sqrt(np.mean(residual(q0) ** 2)) * 255), 2))
res = least_squares(residual, q0, bounds=(lo, hi), x_scale='jac', diff_step=1e-3, max_nfev=200)
q = res.x
print('fitted rms', round(float(np.sqrt(np.mean(res.fun ** 2)) * 255), 2), np.round(q, 2).tolist())
Wb, ov = maps(q)
cols, pred = F.solve_layers(Wb, ov, tgt, smooth=0.5, lo=LO)
body, vig, ring, (rh, hy, ya, yb, ha) = parts(q)
disc = F.ellipse_path(CX, CY, R, R, 8)
vc, rc, hc = tuple(cols[1][0]), tuple(cols[2][0]), tuple(cols[3][0])
layers = [F.Layer('face', disc, [F.Grad('linear', body.p0, body.p1, list(zip(BODY_POS, map(tuple, cols[0])))),
                                 F.Grad('radial', vig.p0, vig.p1, [(0, vc), (1, vc)], vig.alpha),
                                 F.Grad('radial', ring.p0, ring.p1, [(0, rc), (1, rc)], ring.alpha)]),
          F.Layer('highlight', F.ellipse_path(CX, CY + hy, rh, rh, 8), [F.Grad('linear', (0, ya), (0, yb), [(0, hc), (1, hc)], ha)])]
for n, r in zip(NAMES, refs):
    near, inside = face_mask(r)
    print(n, [round(x, 2) for x in F.error(F.render(layers), F.apple(n), (~near & inside).astype(float))])
F.side_by_side(F.render(layers), F.apple(NAMES[0]), OUT_PNG, zoom=3)
print('body', [F.hexc(c) for c in cols[0]], 'vignette', F.hexc(vc), 'ring', F.hexc(rc), 'highlight', F.hexc(hc))
F.compare_big(layers, NAMES[0], OUT_PNG.replace('.png', '-big.png'), 400)
import pickle
pickle.dump(layers, open(OUT_PKL, 'wb'))
