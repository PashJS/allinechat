"""Fit Apple's hands with the part fitter.

  python3 fithand.py thumbs-up|waving-hand"""
import pickle, sys, time
import numpy as np
from scipy import ndimage
from matplotlib.path import Path as MPath
import fitkit as F
from faces import comps, pick, hsv
from segment import traced, traced_complex, auto_corners
from faces import outline_of
from parts import Part, fit_parts

from paths import WORK
ART = WORK + 'art/'
V2 = WORK
YY, XX = np.mgrid[0:160, 0:160]
PIX = np.column_stack([(XX.ravel() + 0.5) * 3.2, (YY.ravel() + 0.5) * 3.2])

SKIN = dict(interior='radial', k=6, ke=3, inset=(3.0, 0.5, 0.5), max_inset=4.0, crescents=(), shade=None, radial=(-0.1, -0.2, 1.1, 1.1),
            glows=[dict(fx=-0.1, fy=-0.3, r=0.5, a=0.3)])
FINGER = dict(interior='linear', angle=90.0, k=6, ke=3, inset=(3.0, 0.5, 0.0), max_inset=4.0, crescents=(), shade=None,
              glows=[dict(fx=0.0, fy=-0.2, r=0.6, a=0.3)])
LINE = dict(interior='vertical', k=3, ke=0, crescents=(), shade=None, fit_outline=True)


def poly_mask(poly):
    return MPath(np.asarray(poly, float)).contains_points(PIX).reshape(160, 160)


def creases(s, thr=-0.025):
    L = s[..., :3] @ np.array([0.3, 0.59, 0.11])
    hp = ndimage.gaussian_filter(L, 0.6) - ndimage.gaussian_filter(L, 2.5)
    return hp < thr


def region(skin, crease, poly):
    """The crease-bounded region inside a rough polygon: the component of skin minus creases under the
    polygon, kept within the polygon grown by a few pixels, holes filled."""
    pm = poly_mask(poly)
    m = skin & ~crease & ndimage.binary_dilation(pm, iterations=3)
    lab, n = ndimage.label(m)
    counts = np.bincount(lab[pm & m], minlength=n + 1)
    counts[0] = 0
    r = lab == int(np.argmax(counts))
    r = ndimage.binary_closing(r, iterations=2)
    # the crease pixels between this region and its neighbours belong half to it: grow by one into creases
    r = r | (ndimage.binary_dilation(r, iterations=1) & crease & pm)
    return ndimage.binary_fill_holes(r)


def disk(r):
    yy, xx = np.mgrid[-r:r + 1, -r:r + 1]
    return xx * xx + yy * yy <= r * r


def split_fingers(sil, r):
    """A silhouette's palm (an opening by a disc of radius r px, too big for a finger) and its fingers:
    what the opening removed, each grown a few pixels into the palm so it overlaps it, with the angle
    of its axis (degrees, pointing from its base to its tip)."""
    palm = ndimage.binary_opening(sil, structure=disk(r))
    palm = ndimage.binary_fill_holes(palm)
    rest = sil & ~palm
    lab, n = ndimage.label(rest)
    out = []
    for k in range(1, n + 1):
        m = lab == k
        if m.sum() < 300:
            continue
        grown = ndimage.binary_dilation(m, iterations=4) & sil
        ys, xs = np.nonzero(m)
        pts = np.column_stack([xs, ys]).astype(float)
        c = pts.mean(0)
        w, v = np.linalg.eigh(np.cov((pts - c).T))
        axis = v[:, 1]
        # point the axis away from the palm
        pc = np.array(ndimage.center_of_mass(palm))[::-1]
        if np.dot(axis, c - pc) < 0:
            axis = -axis
        out.append((grown, float(np.degrees(np.arctan2(axis[1], axis[0])))))
    return palm, out


def finger_opts(ang):
    """A finger: its edge darkest along its sides and fading out at its base (so it joins the palm
    with no seam), and its inside shaded across its width like a cylinder."""
    return dict(interior='linear', angle=ang + 90.0, k=6, ke=3, inset=(3.0, 0.0, 0.0), max_inset=4.0, crescents=(), shade=None,
                edge_angle=ang, glows=[dict(fx=0.0, fy=0.0, r=0.5, a=0.2)])


def spec(name, s):
    v, sat = hsv(s)
    a = s[..., 3]
    skin = (a > 0.5) & (sat > 0.35)
    skin_f = np.clip((sat - 0.2) / 0.3, 0, 1) * a
    if name == 'thumbs-up':
        cr = creases(s)
        fingers = {
            'finger 1': [(298, 240), (344, 210), (480, 210), (492, 240), (480, 290), (304, 290)],
            'finger 2': [(302, 293), (472, 293), (484, 328), (468, 365), (306, 365), (298, 328)],
            'finger 3': [(306, 368), (468, 368), (476, 404), (460, 440), (314, 440), (302, 404)],
            'finger 4': [(316, 445), (440, 445), (448, 476), (428, 506), (320, 506), (310, 476)]}
        sil = ndimage.binary_fill_holes(skin)
        fmask = np.zeros_like(sil)
        fm = {}
        for nm, poly in fingers.items():
            fm[nm] = region(skin, cr, poly)
            fmask |= fm[nm]
        # the thumb: the silhouette above its base, a line across it where it rises from the fist
        X, Y = (XX + 0.5) * 3.2, (YY + 0.5) * 3.2
        cut = 210 + (X - 215) * (198 - 210) / (335 - 215)
        thumb = sil & (Y < cut) & (X > 150) & (X < 380)
        lab, n = ndimage.label(thumb)
        thumb = lab == (np.argmax(np.bincount(lab.ravel())[1:]) + 1)
        thumb_m = ndimage.binary_dilation(thumb, iterations=4) & sil & (Y < cut + 24)
        items = [('hand', skin_f, sil, 22, 'complex', dict(SKIN, glows=[dict(fx=-0.1, fy=-0.3, r=0.5, a=0.3), dict(fx=0.3, fy=0.1, r=0.4, a=0.3),
                                                                      dict(fx=-0.4, fy=0.3, r=0.5, a=0.2)])),
                 ('thumb', skin_f * thumb_m, thumb_m, 10, None, dict(finger_opts(-95.0), fade=dict(angle=-95.0, length=0.25)))]
        for k in (4, 3, 2, 1):
            nm = f'finger {k}'
            items.append((nm, fm[nm].astype(float), fm[nm], 10, None, dict(FINGER, angle=90.0)))
        return items
    if name == 'waving-hand':
        grey = (a > 0.5) & (sat < 0.25)
        G = comps(grey, 10)
        sil = ndimage.binary_fill_holes(skin)
        palm, fingers = split_fingers(sil, 11)
        # one outline for the whole hand (no seams), with a long highlight down each finger, so each
        # one is rounded like Apple's: a radial glow stretched along the finger and turned with it
        x0, y0, x1, y1 = [v * 3.2 for v in (np.nonzero(sil)[1].min(), np.nonzero(sil)[0].min(), np.nonzero(sil)[1].max() + 1,
                                            np.nonzero(sil)[0].max() + 1)]
        cx, cy, hw, hh = (x0 + x1) / 2, (y0 + y1) / 2, (x1 - x0) / 2, (y1 - y0) / 2
        glows = []
        for m, ang in fingers:
            ys, xs = np.nonzero(m)
            fx, fy = ((xs.mean() + 0.5) * 3.2 - cx) / hw, ((ys.mean() + 0.5) * 3.2 - cy) / hh
            glows.append(dict(fx=fx, fy=fy, r=0.32, a=0.35, sy=0.28, ang=ang, inset=True))
        pys, pxs = np.nonzero(palm)
        glows.append(dict(fx=((pxs.mean() + .5) * 3.2 - cx) / hw, fy=((pys.mean() + .5) * 3.2 - cy) / hh, r=0.5, a=0.3, inset=True))
        items = [('hand', skin_f, sil, 40, 'complex', dict(SKIN, glows=glows))]
        gf = np.clip((0.3 - sat) / 0.15, 0, 1) * a
        for c in G:
            items.append((f'motion {round(c["cx"])},{round(c["cy"])}', gf, c['mask'], 8, 'tip', LINE))
        return items
    if name == 'fire':
        rgb = s[..., :3]
        G, B = rgb[..., 1], rgb[..., 2]
        body = (a > 0.5)
        lab, n = ndimage.label(body)
        sizes = np.bincount(lab.ravel())[1:]
        big = lab == (int(np.argmax(sizes)) + 1)
        tongue = body & ~big
        mid_f = np.clip((G - 0.36) / 0.12, 0, 1) * a
        in_f = np.clip((G - 0.58) / 0.12, 0, 1) * a
        core_f = np.clip((B - 0.45) / 0.2, 0, 1) * a
        mid = ndimage.binary_fill_holes(mid_f > 0.5) & big
        inner = ndimage.binary_fill_holes(in_f > 0.5) & big
        core = ndimage.binary_fill_holes(core_f > 0.5) & big
        FL = dict(interior='vertical', k=6, ke=3, inset=(4.0, 1.0, 0.0), crescents=(), shade=None)
        return [('flame', a, big, 26, 'auto', FL),
                ('tongue', a, tongue, 8, 'auto', dict(FL, k=4)),
                ('flame mid', mid_f, mid, 20, 'auto', dict(interior='vertical', k=7, ke=0, crescents=(), shade=None)),
                ('flame inner', in_f, inner, 16, 'auto', dict(interior='radial', k=7, ke=0, crescents=(), shade=None,
                                                             radial=(0.0, 0.6, 1.2, 1.2))),
                ('core', core_f, core, 8, 'auto', dict(interior='radial', k=5, ke=0, crescents=(), shade=None, radial=(0.0, 0.7, 1.0, 1.4),
                                                       glows=[dict(fx=0.0, fy=0.5, r=0.8, a=0.6, inset=False)]))]
    if name == 'party-popper':
        import matplotlib.colors as mc
        from scipy.spatial import ConvexHull

        def convex_hull_image(m):
            ys, xs = np.nonzero(m)
            pts = np.column_stack([xs, ys]).astype(float)
            pts = np.vstack([pts + d for d in ((-.5, -.5), (.5, -.5), (.5, .5), (-.5, .5))])
            hull = pts[ConvexHull(pts).vertices]
            yy, xx = np.mgrid[0:160, 0:160]
            return MPath(hull).contains_points(np.column_stack([xx.ravel(), yy.ravel()])).reshape(160, 160)
        hsv_ = mc.rgb_to_hsv(np.clip(s[..., :3], 0, 1))
        hue, sat_, val = hsv_[..., 0] * 360, hsv_[..., 1], hsv_[..., 2]
        op = a > 0.5
        cls = {'gold': op & (hue >= 25) & (hue < 75) & (sat_ > 0.2), 'purple': op & (hue >= 250) & (hue < 310),
               'pink': op & ((hue >= 310) | (hue < 15)) & (sat_ > 0.2), 'blue': op & (hue >= 190) & (hue < 250),
               'orange': op & (hue >= 15) & (hue < 25) & (sat_ > 0.2)}
        fields = {'gold': np.clip((sat_ - 0.1) / 0.2, 0, 1) * ((hue >= 20) & (hue < 80)) * a,
                  'purple': ((hue >= 240) & (hue < 315)) * a, 'pink': (((hue >= 305) | (hue < 18)) & (sat_ > 0.15)) * a,
                  'blue': ((hue >= 185) & (hue < 255)) * a}
        C = {k: comps(m, 4) for k, m in cls.items()}
        mk = lambda c, x, y: pick(C[c], x, y)['mask']
        cone = np.zeros_like(op)
        for c, x, y in (('gold', 249, 234), ('gold', 152, 346), ('gold', 77, 431), ('gold', 28, 487), ('purple', 191, 299),
                        ('purple', 109, 393), ('purple', 44, 468)):
            cone |= mk(c, x, y)
        cone = convex_hull_image(cone)
        CONE = dict(interior='linear', angle=42.0, k=7, ke=3, inset=(3.0, 0.0, 0.0), crescents=(), shade=None)
        BAND = dict(interior='linear', angle=42.0, k=7, ke=0, crescents=(), shade=None)
        STREAM = dict(interior='linear', angle=90.0, k=5, ke=3, inset=(3.0, 1.0, 0.0), crescents=(), shade=None)
        BIT = dict(interior='linear', angle=60.0, k=3, ke=3, inset=(2.5, 1.0, 0.0), crescents=(), shade=None)
        items = [('cone', a * cone, cone, 10, 'auto', CONE)]
        for c, x, y in (('purple', 191, 299), ('purple', 109, 393), ('purple', 44, 468)):
            items.append((f'stripe {x},{y}', fields['purple'], mk(c, x, y), 8, 'auto', BAND))
        items.append(('opening', None, 'ellipse', (275.0, 209.0, 180.0, 40.0, 42.0), None,
                      dict(interior='radial', k=6, ke=3, inset=(4.0, -2.0, 0.0), crescents=(), shade=None, radial=(0.0, 0.3, 1.0, 1.0))))
        for c, x, y, n in (('pink', 216, 91, 12), ('blue', 401, 227, 10), ('blue', 50, 98, 20), ('pink', 419, 101, 20)):
            items.append((f'streamer {c} {x},{y}', fields[c], mk(c, x, y), n, 'auto', STREAM))
        for c, x, y in (('gold', 110, 84), ('gold', 435, 311), ('gold', 490, 342), ('gold', 447, 392), ('pink', 403, 39), ('pink', 168, 59),
                        ('pink', 44, 268), ('pink', 460, 452), ('blue', 249, 40), ('blue', 276, 117), ('blue', 350, 396)):
            m = mk(c, x, y)
            items.append((f'confetti {x},{y}', ndimage.gaussian_filter(m.astype(float), 0.5) * a, m, 8, 'auto', BIT))
        return items
    raise SystemExit('no spec for ' + name)


def main(name):
    ref = F.apple(name)
    s = F.straight(ref)
    parts = []
    for pname, field, mask, n, corner, opts in spec(name, s):
        opts = dict(opts)
        if isinstance(mask, str) and mask == 'ellipse':
            cx, cy, rx, ry, rot = n
            p = F.ellipse_path(cx, cy, rx, ry, 8, rot=rot)
            print(f'{pname}: ellipse start')
            parts.append(Part(pname, p, **opts))
            continue
        if corner == 'complex':
            p, d = traced_complex(field, mask, n)
        elif corner == 'auto':
            pts = outline_of(field, mask)
            cps = auto_corners(pts)
            p, d = traced_complex(field, mask, n, corners=cps)
            opts['corners'] = list(p.corner_idx)
            print(f'  {len(cps)} sharp points')
        else:
            p, d = traced(field, mask, n, corner_at=corner)
            if corner == 'tip':
                opts['corners'] = [0]
        print(f'{pname}: {n} anchors, outline {d:.2f}')
        parts.append(Part(pname, p, **opts))
    t = time.time()
    layers = fit_parts(parts, ref, [], rounds=2)
    print('fit in', round(time.time() - t), 's')
    img = F.render(layers)
    print(name, 'error:', [round(x, 2) for x in F.error(img, ref)])
    F.compare_big(layers, name, V2 + f'fit-{name}-big.png', 400)
    pickle.dump({'parts': parts, 'layers': layers}, open(ART + name + '.pkl', 'wb'))


if __name__ == '__main__':
    main(sys.argv[1])
