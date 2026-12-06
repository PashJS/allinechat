"""Fit one of Apple's face emoji with the part fitter: segment its features by colour, trace each
outline with a fixed number of anchors, fit every part's paint and outline against Apple's pixels.

  python3 fitface.py <apple name>      writes work/art/<name>.pkl and work/fit-<name>-big.png"""
import pickle, sys, time
import numpy as np
from scipy import ndimage
import fitkit as F
from faces import classes, comps, pick, hsv
from segment import traced, traced_complex, auto_corners
from faces import outline_of
from parts import Part, fit_parts

from paths import WORK
ART = WORK + 'art/'
V2 = WORK

YY, XX = np.mgrid[0:160, 0:160]
FEAT = dict(interior='vertical', k=4, ke=3, inset=(3.0, 2.0), crescents=(3.0, 7.0), shade=-3.0)
DOT = dict(interior='radial', k=4, ke=3, inset=(3.0, 2.0), crescents=(3.0, 7.0), shade=-3.0, radial=(0.0, -0.2, 1.0, 1.0))
MOUTH = dict(interior='vertical', k=5, ke=4, inset=(4.0, 2.0), crescents=(3.0, 7.0), shade=-3.0)
TEETH = dict(interior='vertical', k=6, ke=0, crescents=(), shade=None, stroke=5.0)
TEAR = dict(interior='radial', k=6, ke=3, inset=(3.0, 0.0), crescents=(), shade=None, corners=[0])
STREAM = dict(interior='linear', angle=0.0, k=6, ke=3, inset=(3.0, 0.0, 0.0), crescents=(), shade=None)
HEART = dict(interior='radial', k=6, ke=3, inset=(4.0, -1.0, 1.0), crescents=(5.0,), shade=None, radial=(-0.2, -0.3, 1.2, 1.2))
LINE = dict(interior='vertical', k=3, ke=0, crescents=(), shade=None)
GLINT = dict(interior='radial', k=3, ke=0, crescents=(), shade=None, radial=(0.0, 0.0, 1.0, 1.0), fit_outline=False)


def mask_of(cs, x, y):
    return pick(cs, x, y)['mask']


def spec(name, s, C):
    """[(part name, field, mask, anchors, corner, options)] in drawing order, and the disc."""
    v, sat = hsv(s)
    B, W, U, R, K = (comps(C[c]) for c in ('brown', 'white', 'blue', 'red', 'black'))
    br = C['brown']
    if name == 'face-with-tears-of-joy':
        mouth = ndimage.binary_fill_holes(ndimage.binary_closing(mask_of(B, 255, 366) | mask_of(W, 255, 336), iterations=2))
        teeth_f = np.clip((0.55 - sat) / 0.25, 0, 1) * (v > 0.45) * ndimage.binary_dilation(mouth, iterations=1)
        return 'yellow', [
            ('brow L', br, mask_of(B, 113, 209), 8, None, FEAT), ('brow R', br, mask_of(B, 402, 209), 8, None, FEAT),
            ('eye L', br, mask_of(B, 165, 248), 8, None, FEAT), ('eye R', br, mask_of(B, 352, 248), 8, None, FEAT),
            ('mouth', np.maximum(br, teeth_f), mouth, 12, 'auto', MOUTH),
            ('teeth', teeth_f, mask_of(comps(teeth_f), 255, 336), 10, 'auto', TEETH),
            ('tear L', C['blue'], mask_of(U, 55, 348), 8, 'tip', dict(TEAR, radial=(0.2, -0.2, 1.0, 1.0))),
            ('tear R', C['blue'], mask_of(U, 457, 347), 8, 'tip', dict(TEAR, radial=(-0.2, -0.2, 1.0, 1.0)))]
    if name == 'loudly-crying-face':
        mouth = ndimage.binary_fill_holes(ndimage.binary_closing(mask_of(B, 256, 375) | mask_of(W, 256, 336), iterations=2))
        teeth_f = np.clip((0.55 - sat) / 0.25, 0, 1) * (v > 0.45) * ndimage.binary_dilation(mouth, iterations=1)
        rr = np.hypot((XX + 0.5) * 3.2 - 256.25, (YY + 0.5) * 3.2 - 256.2)
        blue_f = np.clip((s[..., 2] - s[..., 0] - 0.05) / 0.15, 0, 1) * np.clip((231.0 - rr) / 3.2 + 0.5, 0, 1)
        # each eye's dark component also runs down its stream's inner edge as a thin line: split the two
        eyes, lines = {}, {}
        for side, (x, y) in (('L', (174, 246)), ('R', (336, 249))):
            comp = mask_of(B, x, y)
            eye = ndimage.binary_opening(comp, iterations=1) & (YY < 86)
            lab, nl = ndimage.label(eye)
            eye = lab == 1 + int(np.argmax(ndimage.sum(eye, lab, range(1, nl + 1))))
            eyes[side] = eye
            lines[side] = comp & ~ndimage.binary_dilation(eye, iterations=1) & (YY >= 76)
        return 'yellow', [
            ('stream L', blue_f, mask_of(U, 147, 347), 10, 'auto', STREAM),
            ('stream R', blue_f, mask_of(U, 365, 348), 10, 'auto', STREAM),
            # the thin dark line down each stream's inner edge, part of the stream
            ('stream L line', br, lines['L'], 6, None, LINE),
            ('stream R line', br, lines['R'], 6, None, LINE),
            ('brow L', br, mask_of(B, 124, 187), 8, None, FEAT), ('brow R', br, mask_of(B, 391, 187), 8, None, FEAT),
            # the eyes without the thin dark line Apple draws down each stream's inner edge (it belongs to the stream)
            ('eye L', br, eyes['L'], 8, None, FEAT), ('eye R', br, eyes['R'], 8, None, FEAT),
            ('mouth', np.maximum(br, teeth_f), mouth, 12, 'auto', MOUTH),
            ('teeth', teeth_f, mask_of(comps(teeth_f), 256, 336), 10, 'auto', TEETH)]
    if name == 'smiling-face-with-heart-eyes':
        return 'yellow', [
            ('mouth', br, ndimage.binary_fill_holes(mask_of(B, 257, 398) | mask_of(R, 249, 426)), 12, 'auto', MOUTH)]
    if name == 'face-blowing-a-kiss':
        return 'yellow', [
            ('brow L', br, mask_of(B, 136, 158), 8, None, FEAT), ('brow R', br, mask_of(B, 349, 193), 8, None, FEAT),
            ('eye L', br, mask_of(B, 185, 241), 8, None, DOT), ('wink', br, mask_of(B, 322, 250), 8, None, FEAT),
            ('lips', br, mask_of(B, 285, 368), 14, None, FEAT)]
    if name == 'smiling-face-with-sunglasses':
        glasses = mask_of(K, 258, 228)
        lens_f = np.clip((v - 0.085) / 0.06, 0, 1) * ndimage.binary_erosion(ndimage.binary_fill_holes(glasses), iterations=1)
        L = comps(lens_f, 20)
        return 'yellow', [
            ('mouth', br, mask_of(B, 255, 360), 10, 'auto', FEAT),
            ('glasses', C['black'], glasses, 16, None, dict(interior='vertical', k=5, ke=3, inset=(3.0, 1.0), crescents=(4.0, 9.0), shade=-3.0)),
            ('lens L', lens_f, mask_of(L, 160, 225), 10, None, dict(interior='vertical', k=7, ke=0, crescents=(), shade=None)),
            ('lens R', lens_f, mask_of(L, 355, 225), 10, None, dict(interior='vertical', k=7, ke=0, crescents=(), shade=None))]
    if name == 'pouting-face':
        # each brow touches its eye in Apple's image: split them (the eye is the fat part) so they can move apart
        rad = 4
        dy, dx = np.mgrid[-rad:rad + 1, -rad:rad + 1]
        disk = (dx ** 2 + dy ** 2) <= rad * rad
        eyes, brows = {}, {}
        for side, (x, y) in (('L', (189, 273)), ('R', (325, 273))):
            comp = mask_of(B, x, y)
            eye = ndimage.binary_dilation(ndimage.binary_erosion(comp, structure=disk), structure=disk) & comp
            eye = ndimage.binary_dilation(eye, iterations=1) & comp
            brow = comp & ~ndimage.binary_dilation(eye, iterations=1)
            lab, nl = ndimage.label(brow)
            brows[side] = lab == 1 + int(np.argmax(ndimage.sum(brow, lab, range(1, nl + 1))))
            eyes[side] = eye
        return 'red', [
            ('brow L', br, brows['L'], 8, None, FEAT), ('brow R', br, brows['R'], 8, None, FEAT),
            ('eye L', br, eyes['L'], 10, None, FEAT), ('eye R', br, eyes['R'], 10, None, FEAT),
            ('mouth', br, mask_of(B, 255, 381), 10, 'auto', FEAT)]
    if name == 'face-with-open-mouth':
        return 'yellow', [
            ('eye L', br, mask_of(B, 185, 207), 8, None, DOT), ('eye R', br, mask_of(B, 328, 206), 8, None, DOT),
            ('mouth', br, mask_of(B, 254, 358), 8, None, dict(DOT, k=5))]
    if name == 'slightly-smiling-face':
        return 'yellow', [
            ('eye L', br, mask_of(B, 187, 212), 8, None, DOT), ('eye R', br, mask_of(B, 325, 211), 8, None, DOT),
            ('mouth', br, mask_of(B, 257, 356), 10, 'auto', FEAT)]
    if name == 'grinning-face':
        mouth = ndimage.binary_fill_holes(ndimage.binary_closing(mask_of(B, 255, 367) | mask_of(W, 253, 336), iterations=2))
        teeth_f = np.clip((0.55 - sat) / 0.25, 0, 1) * (v > 0.45) * ndimage.binary_dilation(mouth, iterations=1)
        return 'yellow', [
            ('eye L', br, mask_of(B, 185, 205), 8, None, DOT), ('eye R', br, mask_of(B, 324, 205), 8, None, DOT),
            ('mouth', np.maximum(br, teeth_f), mouth, 12, 'auto', MOUTH),
            ('teeth', teeth_f, mask_of(comps(teeth_f), 253, 336), 10, 'auto', TEETH)]
    if name == 'beaming-face-with-smiling-eyes':
        mouth = ndimage.binary_fill_holes(ndimage.binary_closing(mask_of(B, 254, 354) | mask_of(W, 251, 334) | mask_of(W, 253, 390), iterations=2))
        teeth_f = np.clip((0.55 - sat) / 0.25, 0, 1) * (v > 0.45) * ndimage.binary_dilation(mouth, iterations=1)
        T = comps(teeth_f)
        return 'yellow', [
            ('eye L', br, mask_of(B, 188, 211), 8, None, FEAT), ('eye R', br, mask_of(B, 321, 211), 8, None, FEAT),
            ('mouth', np.maximum(br, teeth_f), mouth, 14, 'auto', MOUTH),
            ('teeth', teeth_f, mask_of(T, 251, 334), 10, 'auto', TEETH),
            ('teeth lower', teeth_f, mask_of(T, 253, 390), 10, 'auto', TEETH)]
    if name == 'anguished-face':
        return 'yellow', [
            ('brow L', br, mask_of(B, 141, 145), 8, None, FEAT), ('brow R', br, mask_of(B, 374, 146), 8, None, FEAT),
            ('eye L', br, mask_of(B, 165, 252), 8, None, DOT), ('eye R', br, mask_of(B, 347, 252), 8, None, DOT),
            ('mouth', br, mask_of(B, 255, 377), 10, 'auto', MOUTH)]
    if name == 'angry-face':
        return 'yellow', [
            ('brow L', br, mask_of(B, 182, 233), 8, None, FEAT), ('brow R', br, mask_of(B, 333, 233), 8, None, FEAT),
            ('eye L', br, mask_of(B, 194, 293), 8, None, DOT), ('eye R', br, mask_of(B, 319, 293), 8, None, DOT),
            ('mouth', br, mask_of(B, 255, 381), 10, 'auto', FEAT)]
    raise SystemExit('no spec for ' + name)


def main(name):
    ref = F.apple(name)
    s = F.straight(ref)
    C = classes(s)
    disc, items = spec(name, s, C)
    base = pickle.load(open(V2 + ('face-layers.pkl' if disc == 'yellow' else 'disc-red.pkl'), 'rb'))
    parts = []
    for pname, field, mask, n, corner, opts in items:
        opts = dict(opts)
        if corner == 'auto':
            cps = auto_corners(outline_of(field, mask), thr_deg=55.0, win=3.5)
            if cps:
                p, d = traced_complex(field, mask, n, corners=cps)
                opts['corners'] = list(p.corner_idx)
            else:
                p, d = traced(field, mask, n)
            print(f'  {pname}: {len(cps)} sharp points')
        else:
            p, d = traced(field, mask, n, corner_at=corner)
        if corner == 'heart':
            opts['corners'] = list(p.corner_idx)
        print(f'{pname}: {n} anchors, outline {d:.2f}')
        parts.append(Part(pname, p, **opts))
    t = time.time()
    layers = fit_parts(parts, ref, list(base), rounds=2)
    print('fit in', round(time.time() - t), 's')
    img = F.render(layers)
    print(name, 'error:', [round(x, 2) for x in F.error(img, ref)])
    F.compare_big(layers, name, V2 + f'fit-{name}-big.png', 400)
    pickle.dump({'parts': parts, 'layers': layers, 'disc': disc}, open(ART + name + '.pkl', 'wb'))


if __name__ == '__main__':
    main(sys.argv[1])
