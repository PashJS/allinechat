"""The Alline owl: one hand-drawn, rigged character shared by every sticker in the pack.

Every part is a bezier contour, written as SVG path data and converted to
Lottie shapes: the owl's silhouette, ear tufts, heart-shaped facial disc with
its ruff, eyes with upper and lower lids, hooked beak that opens, brows,
blush, chest with chevron feather markings, wings with coverts layered over
three separated primaries, and three-toed feet. There are no images,
expressions or masks, which ACS does not support.

A sticker is a spec: a dict of keyframe tracks that pose the rig, plus props.
A track is a list of (frame, value[, ease[, extra]]); the ease shapes the
segment that starts at that key. A track that is left out holds its rest pose.

  body   body_r, body_s (around the feet); lift (a jump, in px, up is negative)
  face   head_r, head_p ([dx, dy] offset of the face), head_s; brow_y, brow_r
         (+ brow_r_R when the brows differ; + lowers the inner ends); mouth
         ([width, opening] in %); blush and anger (opacity); heart_eyes (%)
  eyes   upper_lid, lower_lid (0 open to 1 closed; + _L or _R for one eye);
         lid_tilt (+ is cross, - is sad); look ([dx, dy]); pupil_s, glint_s,
         eye_s, eyeball_s (%); tear_pool (opacity)
  tufts  tuft_r, tuft_s
  wings  arm_R, hand_R, hand_s_R and the same with _L. Both wings use the same
         sense: negative raises the wing outward and up, positive brings it
         in across the body. front_R / front_L (0 or 1, held) draws the wing
         in front of the face instead of behind it.
  scene  scene_p: where the feet stand, (256, 474) by default
  props  [(layer, group)], made with prop(); layers: top, mid, back (the
         scene), rig_top, rig_mid, rig_back (move with the body), face.
"""
import json, os

FPS, END, SIZE, CX = 60, 180, 512, 256

from lottiekit import (ellipse, fill, grad, group, is_keys, mirror, morph, remap, scaled, shape, sq,
                       static, stroke, tr, track, evaluate, split)


# --- palette -----------------------------------------------------------------
BROWN_LIGHT, BROWN, BROWN_DARK, BROWN_DEEP = '#B9845A', '#946039', '#6B4025', '#4E2C18'
CREAM, CREAM_DEEP, MARK = '#F7E9CB', '#E3C795', '#C49A68'
FACE, FACE_EDGE, RUFF = '#F4E4C4', '#DDBE8B', '#8E5E36'
IRIS_LIGHT, IRIS, IRIS_DEEP, PUPIL, RING = '#FFE07A', '#FFB52E', '#F28A0C', '#140E0A', '#3A2617'
FACE_GRAD = ([(0, '#FFF4DE'), (0.6, FACE), (1, FACE_EDGE)], (256, 196), (256, 330))
BEAK_LIGHT, BEAK_DEEP, FOOT = '#FFCF5C', '#D88A1D', '#F0A535'

# --- the drawing (canvas coordinates, 512 x 512) --------------------------------
BODY = ('M 256 112 C 316 110 364 130 380 178 C 400 234 410 302 395 362 '
        'C 380 418 324 444 256 444 C 188 444 132 418 117 362 C 102 302 112 234 132 178 '
        'C 148 130 196 110 256 112 Z')
HEAD_SHINE = 'M 196 132 C 222 120 262 118 290 124 C 270 128 236 134 214 146 C 204 150 192 144 196 132 Z'
BELLY = ('M 256 262 C 314 262 356 298 360 350 C 364 402 320 436 256 438 '
         'C 192 436 148 402 152 350 C 156 298 198 262 256 262 Z')
CHIN_SHADOW = 'M 176 262 C 210 282 302 282 336 262 C 330 290 300 304 256 304 C 212 304 182 290 176 262 Z'
FACE_DISC = ('M 256 156 C 236 124 166 120 144 170 C 126 214 148 264 200 274 '
             'C 226 279 244 272 256 263 C 268 272 286 279 312 274 C 364 264 386 214 368 170 '
             'C 346 120 276 124 256 156 Z')
TUFT_L = 'M 178 152 C 166 128 150 104 130 84 C 158 88 190 106 212 134 C 200 136 188 142 178 152 Z'
TUFT_L_LINE = 'M 146 94 C 162 106 176 120 186 136'
TUFT_BASES = {'L': (186, 146), 'R': (326, 146)}
BROW_L = 'M 240 150 C 226 132 190 130 166 156 C 190 142 220 142 236 158 C 241 158 243 154 240 150 Z'
BROW_CENTRES = {'L': (203, 146), 'R': (309, 146)}
BEAK = 'M 243 236 C 247 226 265 226 269 236 C 269 252 263 264 256 273 C 249 264 243 252 243 236 Z'
BEAK_SHINE = 'M 248 234 C 251 230 258 229 262 231 C 256 233 252 236 250 240 C 248 239 247 236 248 234 Z'
FOOT_L = ('M 206 436 C 206 428 214 424 222 426 C 230 424 238 428 238 436 C 240 446 234 452 230 448 '
          'C 228 454 216 454 214 448 C 210 452 204 446 206 436 Z')

# a wing in its own frame: the shoulder is (0, 0), it hangs down, outward is +x (the right wing)
COVERTS = ('M 0 0 C 25.5 16.5 40.9 56.6 42.75 101 C 43.4 115.75 43 124 42 130 C 36 141 26 140 20 133 '
           'C 14 142 2 142 -4 134 C -10 143 -22 142 -29 128 C -29 118 -28.5 108 -28.1 100.1 '
           'C -26.5 65.8 -18.7 30.8 0 0 Z')
COVERT_LINE = 'M -20 56 C -6 66 14 68 34 62'
PRIMARIES = ('M 42.75 101 C 43.4 115.75 42.5 131 40 146 C 37 168 31 188 22 204 C 18 196 14 191 8 189 '
             'C 6 199 1 207 -5 211 C -7 201 -11 194 -15 191 C -18 198 -22 203 -27 205 '
             'C -30 172 -30 132 -28.1 100.1 C -10 92 24 92 42.75 101 Z')
PRIMARY_LINES = ('M 8 189 C 9 168 9 146 8 128', 'M -15 191 C -14 168 -13 146 -12 128')
WING_SPOTS = ((14, 40, 9, 6), (26, 74, 8, 5), (2, 88, 8, 5), (-14, 60, 7, 5))
SHOULDERS = {'L': (150, 214), 'R': (362, 214)}
WRIST = (7, 100)

EYES = {'L': (205, 205), 'R': (307, 205)}
EYE_R = 44
SCENE_P, SCENE_S = (256, 474), 96  # where the feet stand, and the scale (a spec can move it with scene_p)


def lid(cx, cy, amount, upper=True):
    """An eyelid as a closed path: amount 0 is open (no area), 1 fully closed."""
    r = EYE_R + 2
    k = 1.333 * r
    if upper:
        edge = cy - k + amount * 2 * k
        return (f'M {cx - r} {cy} C {cx - r} {cy - k} {cx + r} {cy - k} {cx + r} {cy} '
                f'C {cx + r} {edge} {cx - r} {edge} {cx - r} {cy} Z')
    edge = cy + k - amount * 2 * k
    return (f'M {cx - r} {cy} C {cx - r} {cy + k} {cx + r} {cy + k} {cx + r} {cy} '
            f'C {cx + r} {edge} {cx - r} {edge} {cx - r} {cy} Z')


def lash(cx, cy, amount, upper=True):
    """The edge of a lid as an open path."""
    r = EYE_R + 2
    k = 1.333 * r
    edge = cy - k + amount * 2 * k if upper else cy + k - amount * 2 * k
    return f'M {cx + r} {cy} C {cx + r} {edge} {cx - r} {edge} {cx - r} {cy}'


def lid_shape(keys, path):
    return shape(path(0)) if keys is None else morph(remap(keys, path))


# --- props: drawn around (0, 0), placed and animated with prop() ------------------
HEART = ('M 0 44 C -14 32 -50 8 -50 -18 C -50 -38 -36 -50 -22 -50 C -10 -50 -3 -42 0 -34 '
         'C 3 -42 10 -50 22 -50 C 36 -50 50 -38 50 -18 C 50 8 14 32 0 44 Z')
HEART_SHINE = 'M -36 -24 C -36 -36 -26 -42 -17 -40 C -24 -36 -29 -30 -29 -21 C -31 -18 -36 -20 -36 -24 Z'
DROP = 'M 0 -16 C 3 -8 10 -1 10 6 C 10 12 5.5 16 0 16 C -5.5 16 -10 12 -10 6 C -10 -1 -3 -8 0 -16 Z'
DROP_SHINE = 'M -6 5 C -6 1 -4 -3 -2 -6 C -2 -1 -3 3 -3 7 C -4 8 -6 7 -6 5 Z'
ZEE = 'M -13 -15 L 13 -15 L 13 -9 L -3 9 L 13 9 L 13 15 L -13 15 L -13 9 L 3 -9 L -13 -9 Z'
QMARK = 'M -11 -12 C -11 -26 12 -28 12 -13 C 12 -3 0 -1 0 10'
BANG = 'M -7 -28 C -7 -33 7 -33 7 -28 L 3 8 C 3 11 -3 11 -3 8 Z'
SPARK = 'M 0 -20 C 2 -6 6 -2 20 0 C 6 2 2 6 0 20 C -2 6 -6 2 -20 0 C -6 -2 -2 -6 0 -20 Z'
PUFF = ('M -22 10 C -34 10 -36 -6 -24 -10 C -24 -24 -6 -28 0 -17 C 7 -28 25 -24 24 -10 '
        'C 36 -6 34 10 22 10 Z')


def heart(k=1, light='#FF8095', deep='#E3284A'):
    return [group('shine', [shape(scaled(HEART_SHINE, k)), fill('#FFFFFF', 75)]),
            group('heart', [shape(scaled(HEART, k)), grad([(0, light), (1, deep)], (-18 * k, -30 * k), (40 * k, 50 * k))])]


def drop(k=1, light='#C9EDFF', deep='#4DA8F0'):
    return [group('shine', [shape(scaled(DROP_SHINE, k)), fill('#FFFFFF', 85)]),
            group('drop', [shape(scaled(DROP, k)), grad([(0, light), (1, deep)], (-4 * k, -6 * k), (8 * k, 18 * k))])]


def zee(k=1, color='#8E9CF5'):
    return [group('z', [shape(scaled(ZEE, k)), fill(color), stroke(color, 5 * k)])]


def qmark(k=1, color='#FFB52E'):
    return [group('dot', [ellipse(0, 24 * k, 10 * k, 10 * k), fill(color)]),
            group('hook', [shape(scaled(QMARK, k)), stroke(color, 8 * k)])]


def bang(k=1, color='#FF5A5F'):
    return [group('dot', [ellipse(0, 22 * k, 11 * k, 11 * k), fill(color)]),
            group('bar', [shape(scaled(BANG, k)), fill(color), stroke(color, 3 * k)])]


def sparkle(k=1, color='#FFD54A'):
    return [group('sparkle', [shape(scaled(SPARK, k)), fill(color)])]


def puff(k=1):
    return [group('puff', [shape(scaled(PUFF, k)), grad([(0, '#FFFFFF'), (1, '#DCDCE6')], (0, -20 * k), (0, 12 * k), radial=False),
                           stroke('#BFC4D4', 3 * k)])]


def prop(name, items, z='top', p=(0, 0), s=100, r=0, o=100, a=(0, 0)):
    """A prop drawn around its anchor a (the origin by default) and placed at p: p, s, r, o are
    static values or keyframe lists (s as a percentage)."""
    s = remap(s, lambda v: sq(v) if not isinstance(v, (list, tuple)) else v) if is_keys(s) else \
        (sq(s) if not isinstance(s, (list, tuple)) else s)
    return z, group(name, items, tr(p=p, a=a, s=s, r=r, o=o))


# --- the rig -------------------------------------------------------------------
def eye(S, side):
    cx, cy = EYES[side]
    sign = 1 if side == 'L' else -1
    up = S.get('upper_lid_' + side, S.get('upper_lid'))
    lo = S.get('lower_lid_' + side, S.get('lower_lid'))
    lids = group('lids', [
        group('lash', [lid_shape(up, lambda a: lash(cx, cy, a)), stroke(BROWN_DEEP, 4)]),
        group('upper lid', [lid_shape(up, lambda a: lid(cx, cy, a)),
                            grad([(0, FACE_EDGE), (1, '#C9A271')], (cx, cy - 40), (cx, cy + 40), radial=False)]),
    ], tr(p=(cx, cy), a=(cx, cy), r=track(S, 'lid_tilt', 0, lambda v: sign * v)))
    lower_lash_o = 0 if lo is None else remap(lo, lambda a: min(100, 300 * a))
    items = [lids,
             group('lower lash', [lid_shape(lo, lambda a: lash(cx, cy, a, upper=False)), stroke('#C79F6C', 3.5, lower_lash_o)]),
             group('lower lid', [lid_shape(lo, lambda a: lid(cx, cy, a, upper=False)), grad(*FACE_GRAD)])]
    if 'tear_pool' in S:
        pool = (f'M {cx - 40} {cy + 6} C {cx - 26} {cy + 16} {cx + 26} {cy + 16} {cx + 40} {cy + 6} '
                f'C {cx + 36} {cy + 30} {cx + 20} {cy + 42} {cx} {cy + 42} C {cx - 20} {cy + 42} {cx - 36} {cy + 30} {cx - 40} {cy + 6} Z')
        items.append(group('tear pool', [shape(pool), grad([(0, '#E4F6FF'), (1, '#7CC6F5')], (cx, cy + 6), (cx, cy + 42), radial=False)],
                           tr(o=track(S, 'tear_pool', 0))))
    items += [
        group('look', [
            group('glints', [group('glint', [ellipse(cx + 12, cy - 14, 19, 19), fill('#FFFFFF')]),
                             group('glint 2', [ellipse(cx - 12, cy + 13, 9, 9), fill('#FFFFFF', 85)])],
                  tr(p=(cx, cy), a=(cx, cy), s=track(S, 'glint_s', sq(100), sq))),
            group('pupil', [ellipse(cx + 1, cy + 2, 44, 46), fill(PUPIL)],
                  tr(p=(cx + 1, cy + 2), a=(cx + 1, cy + 2), s=track(S, 'pupil_s', sq(100), sq))),
        ], tr(p=track(S, 'look', [0, 0]))),
        group('iris', [ellipse(cx, cy, 2 * EYE_R - 12, 2 * EYE_R - 12),
                       grad([(0, IRIS_LIGHT), (0.55, IRIS), (1, IRIS_DEEP)], (cx - 8, cy - 22), (cx + 10, cy + 44))]),
        group('ring', [ellipse(cx, cy, 2 * EYE_R, 2 * EYE_R), fill(RING)]),
    ]
    eyeball = group('eyeball', items, tr(p=(cx, cy), a=(cx, cy), s=track(S, 'eyeball_s', sq(100), sq)))
    hearts = []
    if 'heart_eyes' in S:
        hearts = [group('heart eye', heart(0.95), tr(p=(cx, cy + 4), s=track(S, 'heart_eyes', sq(0), sq)))]
    return group(f'eye {side}', hearts + [eyeball], tr(p=(cx, cy), a=(cx, cy), s=track(S, 'eye_s', sq(100), sq)))


def head(S, props):
    brows = []
    for side, d in (('L', BROW_L), ('R', mirror(BROW_L))):
        c = BROW_CENTRES[side]
        if side == 'L':
            r = track(S, 'brow_r', 0)
        else:
            r = track(S, 'brow_r_R' if 'brow_r_R' in S else 'brow_r', 0, lambda v: -v)
        brows.append(group(f'brow {side}', [shape(d), grad([(0, BROWN_DARK), (1, BROWN)], (240, 150), (166, 150), radial=False)],
                           tr(p=c, a=c, r=r)))
    mouth = group('mouth', [
        group('lower beak', [shape('M 240 276 C 246 286 266 286 272 276 C 270 288 262 294 256 294 '
                                   'C 250 294 242 288 240 276 Z'),
                             grad([(0, BEAK_LIGHT), (1, BEAK_DEEP)], (256, 278), (256, 294), radial=False)]),
        group('tongue', [ellipse(256, 279, 20, 12), fill('#E86F79')]),
        group('inside', [shape('M 234 244 C 234 266 244 284 256 288 C 268 284 278 266 278 244 '
                               'C 268 250 244 250 234 244 Z'), fill('#5B1C21')]),
    ], tr(p=(256, 244), a=(256, 244), s=track(S, 'mouth', [100, 0])))
    beak = group('beak', [group('shine', [shape(BEAK_SHINE), fill('#FFFFFF', 55)]),
                          group('beak', [shape(BEAK), grad([(0, BEAK_LIGHT), (1, BEAK_DEEP)], (252, 228), (260, 272), radial=False)])])
    blush = [group(f'blush {s}', [ellipse(x, 258, 44, 24),
                                  grad([(0, '#F58C7E'), (1, '#F58C7E')], (x, 258), (x + 22, 258),
                                       alphas=[(0, 0.8), (1, 0)], opacity=track(S, 'blush', 30))])
             for s, x in (('L', 176), ('R', 336))]
    anger = []
    if 'anger' in S:
        anger = [group('anger', [shape(FACE_DISC), grad([(0, '#FF4D3D'), (1, '#FF4D3D')], (256, 276), (256, 150), radial=False,
                                                         alphas=[(0, 0.7), (0.55, 0.35), (1, 0)])],
                       tr(o=track(S, 'anger', 0)))]
    face = group('face disc', [shape(FACE_DISC), grad(*FACE_GRAD), stroke(RUFF, 5, 75)])
    return group('head', [*props, beak, mouth,
                          group('brows', brows, tr(p=track(S, 'brow_y', [0, 0], lambda v: [0, v]))),
                          eye(S, 'L'), eye(S, 'R'), *blush, *anger, face],
                 tr(p=track(S, 'head_p', [256, 236], lambda v: [256 + v[0], 236 + v[1]]), a=(256, 236),
                    r=track(S, 'head_r', 0), s=track(S, 'head_s', [100, 100])))


def tufts(S):
    out = []
    for side, d, line, sign in (('L', TUFT_L, TUFT_L_LINE, 1), ('R', mirror(TUFT_L), mirror(TUFT_L_LINE), -1)):
        base = TUFT_BASES[side]
        out.append(group(f'tuft {side}', [
            group('line', [shape(line), stroke(BROWN_DEEP, 3, 60)]),
            group('tuft', [shape(d), grad([(0, BROWN_LIGHT), (1, BROWN_DARK)], (base[0] - 40 * sign, 90), base, radial=False)]),
        ], tr(p=base, a=base, r=track(S, 'tuft_r', 0, lambda v: sign * v), s=track(S, 'tuft_s', [100, 100]))))
    return out


def chest():
    marks = []
    for row, y in enumerate((300, 326, 352, 378, 404)):
        for col in range(-4, 5):
            x = 256 + col * 34 + (17 if row % 2 else 0)
            if ((x - 256) / 86) ** 2 + ((y - 352) / 74) ** 2 < 1:
                marks.append(shape(f'M {x - 10} {y - 3} C {x - 6} {y + 2} {x - 3} {y + 5} {x} {y + 6} '
                                   f'C {x + 3} {y + 5} {x + 6} {y + 2} {x + 10} {y - 3}'))
    return [group('chevrons', marks + [stroke(MARK, 3.5, 85)]),
            group('chin shadow', [shape(CHIN_SHADOW), fill(BROWN_DEEP, 14)]),
            group('belly', [shape(BELLY), grad([(0, '#FFF6E2'), (0.6, CREAM), (1, CREAM_DEEP)], (240, 300), (256, 470))])]


def wing(S, side, front=False):
    """Coverts (the arm) over the primaries (the hand), which bend at the wrist.
    The copy drawn in front of the face fades out at the shoulder, where it meets the face."""
    f = (lambda d: d) if side == 'R' else (lambda d: mirror(d, 0))
    sx = 1 if side == 'R' else -1
    sense = (lambda v: v) if side == 'R' else (lambda v: -v)
    hand = group('hand', [
        group('feather lines', [shape(f(d)) for d in PRIMARY_LINES] + [stroke(BROWN_DEEP, 3, 50)]),
        group('primaries', [shape(f(PRIMARIES)), grad([(0, BROWN), (1, BROWN_DEEP)], (0, 100), (0, 210), radial=False)]),
    ], tr(p=(sx * WRIST[0], WRIST[1]), a=(sx * WRIST[0], WRIST[1]),
          r=track(S, 'hand_' + side, 0, sense), s=track(S, 'hand_s_' + side, [100, 100])))
    arm = group('arm', [
        group('spots', [ellipse(sx * x, y, w, h) for x, y, w, h in WING_SPOTS] + [fill('#EAD3A6', 75)]),
        group('covert', [shape(f(COVERT_LINE)), stroke(BROWN_DEEP, 3, 55)]),
        group('coverts', [shape(f(COVERTS)), grad([(0, BROWN_LIGHT), (1, BROWN)], (0, 0), (0, 140), radial=False,
                                                   alphas=[(0, 0), (0.14, 0), (0.3, 1), (1, 1)] if front else ())]),
    ])
    o = 100
    if 'front_' + side in S:
        o = remap(S['front_' + side], lambda v: 100 * (v if front else 1 - v))
        o = [k[:2] + ('hold',) if n < len(o) - 1 else k[:2] for n, k in enumerate(o)]
    return group(f'wing {side}' + (' front' if front else ''), [arm, hand],
                 tr(p=SHOULDERS[side], r=track(S, 'arm_' + side, 0, sense), o=o))


def layers(S, side):
    """Which copies of a wing the sticker needs: behind the face, in front of it, or both."""
    keys = S.get('front_' + side)
    if keys is None:
        return ['back']
    vals = {k[1] for k in keys}
    return ['front'] if vals == {1} else ['back'] if vals == {0} else ['front', 'back']


def owl(S):
    props = S.get('props', [])
    at = lambda z: [g for layer, g in props if layer == z]
    fronts = [wing(S, s, front=True) for s in 'RL' if 'front' in layers(S, s)]
    backs = [wing(S, s) for s in 'RL' if 'back' in layers(S, s)]
    body = group('body', [shape(BODY), grad([(0, BROWN_LIGHT), (0.55, BROWN), (1, BROWN_DARK)], (220, 160), (430, 470))])
    shine = group('head shine', [shape(HEAD_SHINE), fill('#FFFFFF', 18)])
    rig = group('owl', [*at('rig_top'), *fronts, head(S, at('face')), *backs, *at('rig_mid'),
                        *chest(), shine, body, *tufts(S), *at('rig_back')],
                tr(p=(256, 444), a=(256, 444), r=track(S, 'body_r', 0), s=track(S, 'body_s', [100, 100])))
    feet = group('feet', [shape(FOOT_L), shape(mirror(FOOT_L)), grad([(0, '#FFC45A'), (1, FOOT)], (256, 424), (256, 452), radial=False)])
    jump = group('jump', [feet, rig], tr(p=track(S, 'lift', [0, 0], lambda v: [0, v])))
    if 'lift' in S:  # the shadow shrinks and fades while the owl is in the air
        shadow_s = track(S, 'lift', [102, 100], lambda v: sq(max(55, 102 + 0.45 * v)))
    else:
        shadow_s = track(S, 'body_s', [102, 100], lambda v: [v[0] * 1.02, 100])
    shadow = group('shadow', [ellipse(256, 450, 250, 28), fill('#1A0F08', 16)], tr(p=(256, 450), a=(256, 450), s=shadow_s))
    return group('scene', [*at('top'), jump, *at('mid'), shadow, *at('back')],
                 tr(p=S.get('scene_p', SCENE_P), a=(256, 452), s=(SCENE_S, SCENE_S)))


def lottie(S):
    layer = {'ddd': 0, 'ind': 1, 'ty': 4, 'nm': 'owl', 'sr': 1, 'ks': {
        'o': static(100), 'r': static(0), 'p': static([0, 0, 0]), 'a': static([0, 0, 0]), 's': static([100, 100, 100])},
        'ao': 0, 'shapes': [owl(S)], 'ip': 0, 'op': END, 'st': 0, 'bm': 0}
    loop = S.get('loop', 0)   # play 0..END once, then loop..END over and over
    return {'v': '5.5.2', 'fr': FPS, 'ip': 0, 'op': END, 'w': SIZE, 'h': SIZE,
            'nm': 'Alline owl ' + S['name'], 'ddd': 0, 'assets': [], 'layers': [layer],
            'markers': [{'tm': loop, 'cm': 'loop', 'dr': END - loop}]}


def write_lottie(S, outdir):
    """Writes <name>.json, the sticker as plain Lottie: a reference for checking ACS against lottie-web."""
    os.makedirs(outdir, exist_ok=True)
    data = json.dumps(lottie(S), separators=(',', ':')).encode()
    open(os.path.join(outdir, S['name'] + '.json'), 'wb').write(data)
    return len(data)
