"""The Alline owl sticker pack: twelve animated stickers.

  python3 pack.py [name ...] [--out DIR] [--lottie DIR]

Each sticker is a spec for the rig in owl.py (keyframe tracks plus props) in
two parts, 180 frames at 60 fps in all:

  intro  0 .. loop    the performance, played once: from the owl's neutral
                      face into the sticker's emotion, with anticipation,
                      overshoot and follow-through
  loop   loop .. 180  the emotion held and alive (tears keep falling, the
                      heart keeps beating), played over and over

So a sticker always ends on its own expression, never back on the neutral
face. Every track has the same value at the loop start and at frame 180, and
props crossing that seam are wrapped around it, so the loop has no jump.
"""
import math, os, sys
from owl import (END, mirror, group, shape, fill, grad, stroke, prop, heart, drop, zee, qmark, bang, sparkle,
                 puff, split, evaluate)


# --- helpers for writing keyframes ------------------------------------------------
def osc(t0, t1, step, values, ease='io'):
    """Keys alternating through values every step frames, from t0 up to t1."""
    out, t, n = [], t0, 0
    while t <= t1:
        out.append((t, values[n % len(values)], ease))
        t, n = t + step, n + 1
    return out


def periodic(L, *pts):
    """A loop track over [L, END] that repeats pts every END - L frames. The curve is cut exactly at
    the loop start and at END, so it runs on smoothly across the seam."""
    P = END - L
    pts = sorted(((L + (k[0] - L) % P,) + tuple(k[1:]) for k in pts), key=lambda k: k[0])
    first, last = pts[0], pts[-1]
    ext = [(last[0] - P,) + tuple(last[1:])] + pts + [(first[0] + P,) + tuple(first[1:])]
    ext = split(split(ext, L), END)
    return [k for k in ext if L <= k[0] <= END]


def const(L, v):
    return [(L, v), (END, v)]


def T(intro, loop):
    """A whole track: the intro keys, then the loop keys from the loop start on."""
    assert intro[0][0] == 0 and intro[-1][0] < loop[0][0], (intro[-1], loop[0])
    return list(intro) + list(loop)


def fold(keys, L, hidden=None):
    """One prop's keys placed on the timeline. If L is given they are wrapped into the loop: whatever
    runs past END continues from the loop start. Before its first key the prop holds hidden."""
    P = END - L if L is not None else None
    if P is not None and keys[-1][0] > END:
        assert keys[-1][0] - keys[0][0] < P, 'a looping prop must be shorter than the loop'
        cut = split(keys, END)
        head = [k for k in cut if k[0] <= END]
        tail = [(k[0] - P,) + tuple(k[1:]) for k in cut if k[0] >= END]
        tail[-1] = tail[-1][:2] + ('hold',)
        keys = (tail if tail[-1][0] < head[0][0] else tail[:-1]) + head
    else:
        keys = list(keys) + ([(END, keys[-1][1])] if keys[-1][0] < END else [])
    if keys[0][0] > 0:
        keys = [(0, keys[0][1] if hidden is None else hidden, 'hold')] + keys
    return keys


def staged(name, items, z, p, s, r=None, o=None, L=None):
    """A prop from its keys over its lifetime: hidden before it starts, wrapped into the loop if L is given."""
    return prop(name, items, z, p=fold(p, L), s=fold(s, L, 0), r=fold(r, L) if r else 0,
                o=fold(o, L, 0) if o else 100)


def floater(name, items, t0, t1, a, b, z='top', size=100, spin=0, ease='o', L=None):
    """A prop that pops in at a at frame t0, drifts to b and fades out by t1."""
    pop = max(5, min(10, (t1 - t0) // 4))
    return staged(name, items, z, p=[(t0, a, ease), (t1, b)],
                  s=[(t0, 0, 'o'), (t0 + pop, size * 1.18), (t0 + pop + 7, size), (t1, size * 0.85)],
                  r=[(t0, -spin), (t1, spin)] if spin else None, o=[(t0, 100), (t1 - 10, 100), (t1, 0)], L=L)


def popper(name, items, t0, t1, at, z='top', size=100, spin=20, L=None):
    """A prop that pops in at frame t0, wiggles in place and pops out at t1 (at least 30 frames later)."""
    assert t1 - t0 >= 30, 'a popper needs 30 frames'
    return staged(name, items, z, p=[(t0, at)],
                  s=[(t0, 0, 'o'), (t0 + 8, size * 1.3), (t0 + 14, size * 0.92), (t0 + 20, size), (t1 - 8, size), (t1, 0)],
                  r=[(t0, -spin), (t0 + 14, spin * 0.4), (t1, -spin * 0.4)], L=L)


def thrown(name, items, t0, a, apex, land, dur=26, z='rig_top', size=100, r=(0, 0), L=None):
    """A prop thrown from a over apex, falling to land, fading out as it lands."""
    t1, t2 = t0 + round(dur * 0.4), t0 + dur
    return staged(name, items, z, p=[(t0, a, 'up'), (t1, apex, 'fall'), (t2, land)],
                  s=[(t0, size * 0.5, 'o'), (t1, size), (t2, size * 0.85)],
                  r=[(t0, r[0], 'lin'), (t2, r[1])], o=[(t0, 100), (t2 - 6, 100), (t2, 0)], L=L)


def falling_tear(name, t0, a, b, z='rig_top', k=0.95, form=10, fall=26, L=None):
    """A tear that wells up at a, then runs down to b and fades."""
    t2 = t0 + form + fall
    return staged(name, drop(k), z, p=[(t0, a, 'io'), (t0 + form, a, 'fall'), (t2, b)],
                  s=[(t0, 0, 'o'), (t0 + form, 100), (t2, 85)], o=[(t0, 100), (t2 - 8, 100), (t2, 0)], L=L)


HAPPY_UP, HAPPY_LO = 0.25, 0.75   # upper and lower lid meeting in a ^ arc: happy closed eyes


# --- 1. hi: waves hello, and keeps waving with smiling eyes ------------------------------
ARM_WAVE, HAND_WAVE = [-168, -148, -165, -151, -167, -149], [-24, 24, -24, 22, -22, 22]


def hi():
    L = 60
    return dict(
        name='hi', emoji='👋', loop=L,
        scene_p=(240, 474),  # a little left of centre, to leave room for the waving wing
        arm_R=T([(0, 0), (22, 0), (31, 12, 'snap'), (45, -174), (52, -156)], periodic(L, *osc(60, 179, 10, ARM_WAVE))),
        # the primaries flop 4 frames behind the arm
        hand_R=T([(0, 0), (24, 0), (30, -6, 'snap'), (35, 85), (38, 30), (45, -22), (54, 10)],
                 periodic(L, *osc(64, 179, 10, HAND_WAVE))),
        # ...and fold up (squash) through the fast swing up, springing out at the top (stretch)
        hand_s_R=T([(0, [100, 100]), (31, [100, 100]), (35, [100, 68]), (38, [100, 70]), (42, [100, 108]),
                    (48, [100, 100])], const(L, [100, 100])),
        arm_L=T([(0, 0), (22, 0), (31, 4), (42, -5, 'o'), (52, 0)], periodic(L, *osc(60, 179, 20, [2, -2]))),
        body_r=T([(0, 0), (20, 0), (31, -4, 'o'), (44, 4), (52, 0)], periodic(L, *osc(62, 179, 10, [2.5, -1.5]))),
        body_s=T([(0, [100, 100]), (10, [100.8, 100.8]), (20, [100, 100]), (31, [104.5, 95], 'o'),
                  (42, [96.5, 104.5]), (52, [101, 99])], periodic(L, *osc(66, 179, 10, [[100.8, 99.2], [100, 100]]))),
        head_r=T([(0, 0), (20, 0), (30, -4, 'o'), (44, 8), (52, 5)], periodic(L, *osc(60, 179, 15, [5, 8, 5, 7]))),
        tuft_r=T([(0, 0), (24, 0), (32, 8), (46, -12), (56, 6)], periodic(L, *osc(66, 179, 10, [-5, 5]))),
        upper_lid=T([(0, 0), (22, 0), (28, 0.55, 'o'), (34, 0), (48, 0)], const(L, 0.08)),
        lower_lid=T([(0, 0), (48, 0)], const(L, 0.6)),
        look=T([(0, [0, 0]), (18, [0, 0]), (24, [5, -4]), (32, [5, -4]), (38, [0, 0]), (48, [0, 0])], const(L, [0, -8])),
        blush=T([(0, 30), (48, 30)], const(L, 80)),
        brow_y=T([(0, 0), (22, 0), (28, 4, 'o'), (36, -12), (48, -7)], const(L, -7)),
        mouth=T([(0, [100, 0]), (32, [100, 0], 'o'), (38, [100, 100]), (46, [104, 92]), (52, [100, 40]),
                 (56, [100, 80])], const(L, [100, 55])),
    )


# --- 2. love: hugs a beating heart, its eyes pop into hearts, little hearts float up -------
HUG_ARM, HUG_HAND = 6, 30   # the wings cradle the heart from below


def beat(t0, base=100):
    """A heartbeat: lub-dub."""
    return [(t0, base, 'o'), (t0 + 4, base * 1.09), (t0 + 11, base), (t0 + 15, base * 1.05), (t0 + 24, base)]


def love():
    L = 60
    small = [floater(f'little heart {n}', heart(k / 100), t0, t0 + 52, [x0, 290], [x1, 40], spin=(14 if n % 2 else -14), L=L)
             for n, (t0, x0, x1, k) in enumerate(((62, 300, 360, 42), (86, 210, 140, 34), (110, 316, 410, 30),
                                                  (134, 196, 112, 40), (158, 286, 330, 32)))]
    big = prop('big heart', heart(1.35), 'rig_mid', p=[256, 318],
               s=T([(0, 100), *beat(6), *beat(34)], periodic(L, *beat(66), *beat(106), *beat(146))))
    hug = lambda d: T([(0, HUG_ARM), (20, HUG_ARM), (30, HUG_ARM + 7, 'o'), (42, HUG_ARM - 4), (52, HUG_ARM)],
                      periodic(L, *osc(75, 179, 30, [HUG_ARM + d, HUG_ARM - d])))
    hold = T([(0, HUG_HAND), (20, HUG_HAND), (30, HUG_HAND + 8), (42, HUG_HAND - 6), (52, HUG_HAND)], const(L, HUG_HAND))
    return dict(
        name='love', emoji='❤️', loop=L,
        arm_R=hug(3), arm_L=hug(-3), hand_R=hold, hand_L=hold,
        body_s=T([(0, [100, 100]), (10, [100.7, 100.7]), (20, [100, 100]), (31, [104, 95.5], 'o'), (42, [97, 104]),
                  (52, [100.5, 99.5])], periodic(L, (60, [100, 100]), (90, [100.8, 100.8]), (120, [100, 100]),
                                                 (150, [100.8, 100.8]))),
        lift=T([(0, 0), (31, 0, 'up'), (40, -16, 'fall'), (49, 0), (53, -3)], const(L, 0)),
        body_r=T([(0, 0), (52, 0)], periodic(L, *osc(75, 179, 30, [-4.5, 4.5]))),
        head_r=T([(0, 0), (52, 0)], periodic(L, *osc(80, 179, 30, [3, -3]))),
        tuft_r=T([(0, 0), (30, 4), (42, -8), (52, 3)], periodic(L, *osc(82, 179, 30, [-4, 4]))),
        upper_lid=T([(0, 0), (20, 0), (27, HAPPY_UP), (34, HAPPY_UP), (39, 0)], const(L, 0)),
        lower_lid=T([(0, 0), (20, 0), (27, HAPPY_LO), (34, HAPPY_LO), (39, 0)], const(L, 0)),
        eyeball_s=T([(0, 100), (34, 100), (40, 0)], const(L, 0)),
        heart_eyes=T([(0, 0), (34, 0, 'o'), (44, 122), (52, 100)], periodic(L, *beat(68), *beat(108), *beat(148))),
        brow_y=T([(0, 0), (30, 2), (42, -10)], const(L, -8)),
        mouth=T([(0, [100, 0]), (34, [100, 0], 'o'), (44, [104, 62]), (52, [100, 45])], const(L, [100, 45])),
        blush=T([(0, 30), (26, 30), (44, 90)], const(L, 90)),
        props=[*small, big],
    )


# --- 3. lol: bursts out laughing, slapping its belly, tears of joy flying ---------------
def lol():
    L = 36
    slaps = [k for t in range(40, 180, 12) for k in ((t, -24, 'o'), (t + 6, 34, 'i'))]
    flops = [k for t in range(40, 180, 12) for k in ((t + 3, 18), (t + 9, -14))]
    tears = []
    for n, t0 in enumerate(range(42, 180, 24)):
        tears.append(thrown(f'joy tear L{n}', drop(1.1), t0, [160, 190], [100, 146], [66, 252], r=(-40, -150), L=L))
        tears.append(thrown(f'joy tear R{n}', drop(1.1), t0 + 4, [352, 190], [412, 146], [446, 252], r=(40, 150), L=L))
    return dict(
        name='lol', emoji='😂', loop=L,
        upper_lid=T([(0, 0), (14, 0), (22, HAPPY_UP, 'o')], const(L, HAPPY_UP)),
        lower_lid=T([(0, 0), (14, 0), (22, HAPPY_LO, 'o')], const(L, HAPPY_LO)),
        brow_r=T([(0, 0), (14, 0), (24, -10)], const(L, -10)),
        brow_y=T([(0, 0), (14, 0), (24, -8)], const(L, -8)),
        mouth=T([(0, [100, 0]), (14, [100, 0]), (20, [100, 30]), (28, [118, 136], 'o')],
                periodic(L, *osc(36, 179, 6, [[114, 128], [108, 80]]))),
        head_p=T([(0, [0, 0]), (14, [0, 0]), (28, [0, -9], 'o')], periodic(L, *osc(36, 179, 6, [[0, -10], [0, -5]]))),
        head_r=T([(0, 0), (14, 0), (28, -7, 'o')], periodic(L, *osc(40, 179, 12, [-4, -9]))),
        body_s=T([(0, [100, 100]), (14, [100, 100]), (22, [103, 96]), (30, [97, 104], 'o')],
                 periodic(L, *osc(36, 179, 6, [[102.5, 97], [99, 102]]))),
        body_r=T([(0, 0), (14, 0), (24, 2), (32, -4)], periodic(L, *osc(40, 179, 12, [4, -2.5]))),
        tuft_r=T([(0, 0), (14, 0), (28, -10)], periodic(L, *osc(36, 179, 6, [5, -4]))),
        arm_R=T([(0, 0), (18, 0), (28, -30, 'o')], periodic(L, *slaps)),
        hand_R=T([(0, 0), (18, 0), (28, -20)], periodic(L, *flops)),
        arm_L=T([(0, 0), (18, 0), (30, 20)], periodic(L, *osc(36, 179, 6, [22, 17]))),
        hand_L=T([(0, 0), (18, 0), (30, 32)], const(L, 32)),
        blush=T([(0, 30), (20, 30), (32, 95)], const(L, 95)),
        props=tears,
    )


# --- 4. sad: its face crumples, the eyes well up, it sobs while tears run down -----------
def sad():
    L = 44
    tears = []
    for n, t0 in enumerate(range(46, 180, 34)):
        tears.append(falling_tear(f'tear L{n}', t0, [188, 256], [174, 330], L=L))
        tears.append(falling_tear(f'tear R{n}', t0 + 17, [324, 256], [338, 330], L=L))
    sobs = [k for t in (52, 86, 120, 154) for k in ((t, [103, 96], 'o'), (t + 5, [98.5, 102.5]), (t + 16, [103, 96]))]
    droop = T([(0, 0), (16, 0), (38, 13)], periodic(L, *osc(52, 179, 17, [16, 13])))
    return dict(
        name='sad', emoji='😢', loop=L,
        brow_r=T([(0, 0), (16, 0), (32, -18)], const(L, -18)),
        brow_y=T([(0, 0), (16, 0), (32, -4)], const(L, -4)),
        lid_tilt=T([(0, 0), (16, 0), (32, -14)], const(L, -14)),
        upper_lid=T([(0, 0), (16, 0), (32, 0.3)], periodic(L, (44, 0.3), (98, 0.3), (101, 1, 'i'), (105, 1), (110, 0.3))),
        look=T([(0, [0, 0]), (16, [0, 0]), (32, [0, 6])], const(L, [0, 6])),
        glint_s=T([(0, 100), (16, 100), (40, 135)], const(L, 135)),
        tear_pool=T([(0, 0), (20, 0), (42, 85)], const(L, 85)),
        tuft_r=T([(0, 0), (16, 0), (36, -28, 'o')], periodic(L, *osc(52, 179, 34, [-30, -26]))),
        head_p=T([(0, [0, 0]), (16, [0, 0]), (34, [0, 6])], const(L, [0, 6])),
        body_s=T([(0, [100, 100]), (16, [100, 100]), (34, [103, 96])], periodic(L, *sobs)),
        body_r=T([(0, 0), (16, 0), (40, -2)], periodic(L, *osc(61, 179, 34, [2, -2]))),
        mouth=T([(0, [100, 0]), (18, [100, 0]), (32, [88, 26])], periodic(L, *osc(44, 179, 4, [[88, 30], [88, 19]]))),
        arm_R=droop, arm_L=droop,
        hand_R=T([(0, 0), (16, 0), (38, 10)], const(L, 10)),
        hand_L=T([(0, 0), (16, 0), (38, 10)], const(L, 10)),
        blush=T([(0, 30), (20, 30)], const(L, 60)),
        props=tears,
    )


# --- 5. angry: brows slam down, it goes red, wings on hips, shaking, stomping and steaming --
def angry():
    L = 48
    steam = []
    for n, t0 in enumerate((52, 96, 140)):
        steam.append(floater(f'steam L{n}', puff(1.1), t0, t0 + 40, [194, 104], [146, 22], size=100 + 15 * n, spin=-10, L=L))
        steam.append(floater(f'steam R{n}', puff(1.1), t0 + 6, t0 + 46, [318, 104], [366, 22], size=100 + 15 * n, spin=10, L=L))
    akimbo = T([(0, 0), (14, 0), (26, -40, 'o')], periodic(L, *osc(48, 179, 6, [-36, -40])))
    hip = T([(0, 0), (14, 0), (26, 112, 'o'), (34, 104)], const(L, 106))
    return dict(
        name='angry', emoji='😡', loop=L,
        brow_r=T([(0, 0), (12, 0), (22, 24, 'o')], const(L, 24)),
        brow_y=T([(0, 0), (12, 0), (22, 8, 'o')], const(L, 8)),
        lid_tilt=T([(0, 0), (12, 0), (22, 20, 'o')], const(L, 20)),
        upper_lid=T([(0, 0), (12, 0), (22, 0.38, 'o')], const(L, 0.38)),
        pupil_s=T([(0, 100), (12, 100), (22, 72)], const(L, 72)),
        anger=T([(0, 0), (22, 0)], const(L, 100)),
        tuft_r=T([(0, 0), (12, 0), (24, 14, 'o')], periodic(L, *osc(48, 179, 3, [16, 11]))),
        body_s=T([(0, [100, 100]), (14, [100, 100]), (26, [107, 99], 'o'), (34, [105, 101]), (40, [107, 99])],
                 periodic(L, (48, [105, 101]), (54, [107, 99]), (62, [104, 97]), (68, [108, 95]), (74, [105, 101]),
                          *osc(80, 179, 6, [[107, 99], [105, 101]]))),
        body_r=T([(0, 0), (26, 0), *osc(30, 45, 3, [1.6, -1.6], 'lin')], periodic(L, *osc(48, 179, 3, [1.6, -1.6], 'lin'))),
        lift=T([(0, 0)], periodic(L, (48, 0), (58, 0, 'up'), (65, -24, 'fall'), (71, 0), (75, -5), (79, 0))),
        mouth=T([(0, [100, 0])], periodic(L, (48, [100, 0]), (62, [100, 0], 'o'), (68, [116, 122]), (90, [112, 104]),
                                          (98, [100, 0]))),
        head_p=T([(0, [0, 0])], periodic(L, (48, [0, 0]), (62, [0, 0]), (68, [0, -5]), (92, [0, -4]), (100, [0, 0]))),
        arm_R=akimbo, arm_L=akimbo, hand_R=hip, hand_L=hip,
        blush=T([(0, 30), (20, 0)], const(L, 0)),
        props=steam,
    )


# --- 6. shocked: jumps out of its feathers; huge eyes, wings up, "!!", trembling, a cold sweat --
def shocked():
    L = 56
    wings = T([(0, 0), (22, 0), (32, -160, 'o'), (40, -150)], const(L, -150))
    # folded at the wrist and squashed on the way up, so the swing stays inside the frame
    hands = T([(0, 0), (22, 0), (25, 85), (28, 70), (31, -10), (36, -22), (42, -6)], const(L, -8))
    fold_ = T([(0, [100, 100]), (22, [100, 100]), (25, [100, 62]), (30, [100, 66]), (34, [100, 106]), (40, [100, 100])],
              const(L, [100, 100]))
    bang_ = lambda name, k, t0, at, spin: prop(name, bang(k), 'top', p=at,
                                               s=T([(0, 0, 'hold'), (t0, 0, 'o'), (t0 + 8, 130), (t0 + 14, 92), (t0 + 20, 100)],
                                                   const(L, 100)),
                                               r=T([(0, -spin, 'hold'), (t0, -spin), (t0 + 14, spin * 0.4)],
                                                   periodic(L, *osc(56, 179, 31, [-spin * 0.2, spin * 0.2]))))
    sweat = [staged(f'sweat {n}', drop(0.9), 'face', p=[(t0, [374, 152], 'fall'), (t0 + 44, [380, 196])],
                    s=[(t0, 0, 'o'), (t0 + 8, 100), (t0 + 44, 90)], o=[(t0, 100), (t0 + 38, 100), (t0 + 44, 0)], L=L)
             for n, t0 in enumerate((60, 122))]
    return dict(
        name='shocked', emoji='😱', loop=L,
        eye_s=T([(0, 100), (16, 100), (21, 92), (29, 128, 'o'), (37, 120)], const(L, 120)),
        pupil_s=T([(0, 100), (16, 100), (29, 42, 'o')], const(L, 42)),
        look=T([(0, [0, 0]), (44, [0, 0])], periodic(L, *osc(56, 179, 4, [[1.2, 0], [-1.2, 0.5]], 'lin'))),
        upper_lid=T([(0, 0), (16, 0), (20, 0.35), (25, 0)],
                    periodic(L, (56, 0), (94, 0), (97, 1), (100, 0), (103, 1), (106, 0))),
        brow_y=T([(0, 0), (16, 0), (28, -16, 'o')], const(L, -16)),
        brow_r=T([(0, 0), (16, 0), (28, -10)], const(L, -10)),
        tuft_r=T([(0, 0), (16, 0), (28, 24, 'o')], periodic(L, *osc(56, 179, 4, [25, 22], 'lin'))),
        tuft_s=T([(0, [100, 100]), (16, [100, 100]), (28, [100, 126], 'o')], const(L, [100, 126])),
        lift=T([(0, 0), (22, 0, 'up'), (32, -42, 'fall'), (44, 0), (48, -6), (52, 0)], const(L, 0)),
        body_s=T([(0, [100, 100]), (16, [100, 100]), (22, [105, 94]), (30, [94, 108], 'o'), (44, [107, 93]),
                  (50, [100, 102])], const(L, [103, 101])),
        body_r=T([(0, 0), (52, 0)], periodic(L, *osc(56, 179, 2, [0.8, -0.8], 'lin'))),
        arm_R=wings, arm_L=wings, hand_R=hands, hand_L=hands, hand_s_R=fold_, hand_s_L=fold_,
        mouth=T([(0, [100, 0]), (20, [100, 0]), (28, [100, 126], 'o'), (40, [100, 108])], const(L, [100, 104])),
        head_p=T([(0, [0, 0]), (22, [0, 0]), (32, [0, -6]), (48, [0, 0])], const(L, [0, 0])),
        blush=T([(0, 30), (16, 30), (28, 0)], const(L, 0)),
        props=[bang_('bang 1', 1.25, 27, [292, 36], 20), bang_('bang 2', 1.0, 31, [328, 48], -24), *sweat],
    )


# --- 7. thinking: wing to its chin, tapping, eyes wandering up, one brow raised, "?" ----------
def thinking():
    L = 44
    taps = [k for t in range(44, 180, 17) for k in ((t, 96), (t + 8, 86))]
    return dict(
        name='thinking', emoji='🤔', loop=L,
        front_R=[(0, 0, 'hold'), (20, 1, 'hold'), (END, 1)],
        arm_R=T([(0, 0), (12, 0), (30, 6, 'o'), (38, 4)], const(L, 4)),
        hand_R=T([(0, 0), (12, 0), (30, 100, 'o'), (38, 96)], periodic(L, *taps)),
        look=T([(0, [0, 0]), (14, [0, 0]), (28, [-7, -8])],
               periodic(L, (44, [-7, -8]), (80, [-7, -8]), (90, [7, -8]), (134, [7, -8]), (144, [-7, -8]))),
        brow_r=T([(0, 0), (14, 0), (28, 10)], const(L, 10)),
        brow_r_R=T([(0, 0), (14, 0), (28, -16)], const(L, -16)),
        upper_lid_L=T([(0, 0), (14, 0), (28, 0.28)], const(L, 0.28)),
        upper_lid_R=T([(0, 0), (14, 0), (28, 0.05)],
                      periodic(L, (44, 0.05), (108, 0.05), (111, 1, 'i'), (115, 1), (119, 0.05))),
        head_r=T([(0, 0), (14, 0), (30, -6)], periodic(L, (44, -6), (80, -6), (92, 5), (134, 5), (146, -6))),
        body_r=T([(0, 0), (14, 0), (30, -2)], periodic(L, (44, -2), (80, -2), (92, 2), (134, 2), (146, -2))),
        tuft_r=T([(0, 0), (14, 0), (30, -6)], periodic(L, (44, -6), (82, -6), (94, 6), (134, 6), (148, -6))),
        body_s=T([(0, [100, 100])], periodic(L, (44, [100, 100]), (78, [101, 99]), (112, [100, 100]), (146, [101, 99]))),
        props=[floater('question 1', qmark(0.9), 50, 114, [356, 86], [370, 44], spin=-12, L=L),
               floater('question 2', qmark(1.1), 95, 159, [400, 60], [414, 14], spin=12, L=L),
               floater('question 3', qmark(1.3), 140, 204, [320, 44], [332, -2], spin=-10, L=L)],
    )


# --- 8. sleepy: a huge yawn and stretch, then it drops off to sleep, Zzz ----------------------
def sleepy():
    L = 90
    stretch = T([(0, 0), (14, 0), (32, -156, 'o'), (50, -158), (64, 4), (70, -3), (76, 0)], const(L, 0))
    # folded at the wrist and squashed on the way up and as the wings drop, to stay in the frame
    reach = T([(0, 0), (14, 0), (19, 85), (23, 82), (26, 6), (30, -12), (50, -10), (51, 20), (53, 84), (56, 76),
               (59, 42), (63, -4), (68, 0)], const(L, 0))
    fold_ = T([(0, [100, 100]), (14, [100, 100]), (19, [100, 60]), (23, [100, 54]), (27, [100, 60]), (31, [100, 100]),
               (50, [100, 100]), (54, [100, 66]), (62, [100, 76]), (68, [100, 100])], const(L, [100, 100]))
    return dict(
        name='sleepy', emoji='😴', loop=L,
        upper_lid=T([(0, 0.35), (14, 0.35), (22, 1, 'i'), (56, 1), (66, 0.55), (86, 1, 'i')], const(L, 1)),
        mouth=T([(0, [100, 0]), (14, [100, 0]), (24, [100, 40]), (36, [106, 136], 'o'), (50, [106, 126]), (58, [100, 20]),
                 (62, [100, 0]), (65, [100, 12]), (68, [100, 0])], const(L, [100, 0])),
        body_s=T([(0, [100, 100]), (14, [100, 100]), (26, [97, 105]), (48, [96, 106.5]), (60, [102, 98]),
                  (70, [100, 100])], periodic(L, (90, [100, 100]), (112, [101.5, 98.5]), (135, [100, 100]),
                                              (157, [101.5, 98.5]))),
        arm_R=stretch, arm_L=stretch, hand_R=reach, hand_L=reach, hand_s_R=fold_, hand_s_L=fold_,
        head_p=T([(0, [0, 0]), (14, [0, 0]), (30, [0, -6]), (52, [0, -6]), (64, [0, 0])],
                 periodic(L, (90, [0, 10]), (135, [0, 13]))),
        head_r=T([(0, 0), (14, 0), (30, -4), (52, -4), (64, 0)], periodic(L, (90, -5), (135, -7))),
        body_r=T([(0, 0), (64, 0)], periodic(L, (90, -3), (135, -4))),
        tuft_r=T([(0, 0), (14, 0), (30, 10), (52, 10), (64, 0)], periodic(L, (90, -16), (135, -18))),
        brow_y=T([(0, 0), (14, 0), (30, -8), (52, -8), (64, 0)], const(L, 4)),
        props=[floater(f'z {n}', zee(1), t0, t0 + 48, [334, 122], [420 + 12 * n, 6], size=90 + 30 * n,
                       spin=(12 if n % 2 else -12), ease='io', L=L)
               for n, t0 in enumerate((92, 122, 152))],
    )


# --- 9. thanks: wings together, a deep bow, comes up beaming, nodding, sparkles ---------------
def thanks():
    L = 104
    together = T([(0, 0), (12, 0), (28, 4, 'o')], const(L, 4))
    clasp = T([(0, 0), (12, 0), (28, 92, 'o')], const(L, 92))
    return dict(
        name='thanks', emoji='🙏', loop=L,
        arm_R=together, arm_L=together, hand_R=clasp, hand_L=clasp,
        upper_lid=T([(0, 0), (12, 0), (24, HAPPY_UP), (90, HAPPY_UP), (98, 0)],
                    periodic(L, (104, 0), (148, 0), (152, 1, 'i'), (156, 1), (161, 0))),
        lower_lid=T([(0, 0), (12, 0), (24, HAPPY_LO), (90, HAPPY_LO), (98, 0)], const(L, 0)),
        glint_s=T([(0, 100), (92, 100), (102, 125)], const(L, 125)),
        body_s=T([(0, [100, 100]), (24, [100, 100]), (40, [103, 92], 'o'), (76, [103, 92]), (90, [97.5, 103.5], 'o'),
                  (98, [101, 99])], const(L, [100, 100])),
        head_p=T([(0, [0, 0]), (24, [0, 0]), (40, [0, 18], 'o'), (76, [0, 18]), (90, [0, -5], 'o')],
                 periodic(L, (104, [0, 0]), (123, [0, 4]), (142, [0, 0]), (161, [0, 4]))),
        head_s=T([(0, [100, 100]), (24, [100, 100]), (40, [100, 93]), (76, [100, 93]), (90, [100, 101])],
                 const(L, [100, 100])),
        tuft_r=T([(0, 0), (24, 0), (40, -12), (76, -12), (90, 9, 'o'), (98, -3)],
                 periodic(L, (104, 0), (123, -5), (142, 0), (161, -5))),
        body_r=T([(0, 0)], periodic(L, (123, 2.5), (161, -2.5))),
        brow_y=T([(0, 0), (24, 0), (40, 3), (76, 3), (90, -8)], const(L, -6)),
        mouth=T([(0, [100, 0]), (84, [100, 0]), (92, [100, 50], 'o')], const(L, [100, 45])),
        blush=T([(0, 30), (24, 30), (40, 75)], const(L, 75)),
        props=[popper(f'sparkle {n}', sparkle(k), t0, t0 + 30, at, spin=(20 if n % 2 == 0 else -20), L=L)
               for n, (t0, at, k) in enumerate(((106, [118, 116], 1.1), (125, [404, 96], 0.9), (144, [86, 262], 0.8),
                                                (163, [434, 246], 1.0)))],
    )


# --- 10. party: a crouch, a big jump with wings up into confetti, then dancing ----------------
CONFETTI = ('#FF5D73', '#FFC93C', '#4FC3F7', '#7CD992', '#B388FF', '#FF9F43')
STRIP = 'M -8 -3.5 L 8 -3.5 L 8 3.5 L -8 3.5 Z'
CURL = 'M -9 0 C -6 -6 -2 -6 0 0 C 2 6 6 6 9 0'
UP, DOWN, HAND_UP, HAND_DOWN = -156, -130, -8, -40   # the dance: wings high, then elbows out


def confetti(burst, t0, origin, n, seed, falls=(92, 18), L=None):
    pieces = []
    for i in range(n):
        h = (seed * 7919 + i * 104729) % 1000 / 1000          # a deterministic spread
        ang = -170 + 160 * (i + 0.5) / n
        reach = 120 + 110 * h
        apex = [origin[0] + reach * math.cos(math.radians(ang)), origin[1] + reach * 0.55 * math.sin(math.radians(ang))]
        land = [apex[0] + (h - 0.5) * 60, 300 + 150 * h]
        color = CONFETTI[(i + seed) % len(CONFETTI)]
        items = ([group('strip', [shape(STRIP), fill(color)])] if i % 3 else
                 [group('curl', [shape(CURL), stroke(color, 4)])])
        start = t0 + i % 3
        fall = round(falls[0] + falls[1] * h)
        pieces.append(staged(f'{burst} {i}', items, 'top' if i % 2 else 'mid',
                             p=[(start, origin, 'up'), (start + 14, apex, 'io'), (start + fall, land)],
                             s=[(start, [100, 100])] + [(start + 8 + 8 * k, [100 if k % 2 else 25, 100])
                                                        for k in range(fall // 8)],
                             r=[(start, 0, 'lin'), (start + fall, (h - 0.5) * 720)],
                             o=[(start, 100), (start + fall - 14, 100), (start + fall, 0)], L=L))
    return pieces


def party():
    L = 60
    hops = [k for t in range(60, 180, 20) for k in ((t, 0, 'up'), (t + 6, -12, 'fall'), (t + 12, 0))]
    lands = [k for t in range(72, 180, 20) for k in ((t, [103, 97]), (t + 4, [100, 100]))]
    up = [(0, 0), (10, 0), (13, 40), (17, 85), (20, 80), (22, 8), (26, -12), (46, -10)]   # folded on the way up
    fold_ = T([(0, [100, 100]), (12, [100, 100]), (16, [100, 60]), (21, [100, 56]), (25, [100, 100])],
              const(L, [100, 100]))
    return dict(
        name='party', emoji='🎉', loop=L,
        lift=T([(0, 0), (10, 0), (20, 0, 'up'), (33, -28, 'fall'), (46, 0), (52, -6)], periodic(L, *hops)),
        body_s=T([(0, [100, 100]), (10, [100, 100]), (20, [106, 92]), (28, [97, 104], 'o'), (40, [100, 100]),
                  (46, [106, 93]), (54, [100, 100])], periodic(L, *lands)),
        arm_R=T([(0, 0), (10, 14), (24, -156, 'o'), (46, -152)], periodic(L, *osc(60, 179, 20, [UP, DOWN]))),
        arm_L=T([(0, 0), (10, 14), (24, -156, 'o'), (46, -152)], periodic(L, *osc(60, 179, 20, [DOWN, UP]))),
        hand_R=T(up, periodic(L, *osc(60, 179, 20, [HAND_UP, HAND_DOWN]))),
        hand_L=T(up, periodic(L, *osc(60, 179, 20, [HAND_DOWN, HAND_UP]))),
        hand_s_R=fold_, hand_s_L=fold_,
        body_r=T([(0, 0), (46, 0)], periodic(L, *osc(60, 179, 20, [-2.5, 2.5]))),
        head_r=T([(0, 0), (46, 0)], periodic(L, *osc(62, 179, 20, [4, -4]))),
        tuft_r=T([(0, 0), (10, -6), (24, 14), (36, -8), (46, 4)], periodic(L, *osc(60, 179, 10, [-6, 6]))),
        upper_lid=T([(0, 0), (16, 0), (22, HAPPY_UP)], const(L, HAPPY_UP)),
        lower_lid=T([(0, 0), (16, 0), (22, HAPPY_LO)], const(L, HAPPY_LO)),
        mouth=T([(0, [100, 0]), (18, [100, 0]), (26, [112, 118], 'o'), (40, [106, 90])],
                periodic(L, *osc(60, 179, 10, [[104, 80], [104, 55]]))),
        brow_y=T([(0, 0), (18, 0), (28, -12)], const(L, -10)),
        blush=T([(0, 30), (18, 30), (30, 85)], const(L, 85)),
        # a quick pop on the jump, then a shower of confetti every loop
        props=(confetti('pop', 24, [256, 100], 12, 1, falls=(30, 4)) +
               confetti('shower', 64, [256, 96], 14, 2, falls=(84, 16), L=L) +
               confetti('shower 2', 124, [256, 96], 12, 3, falls=(84, 16), L=L)),
    )


# --- 11. cool: sunglasses drop onto its face, a nod, a smirk, a raised wing, bobbing ---------
SHADES_L = ('M 152 176 C 152 168 158 164 166 164 L 244 164 C 252 164 257 170 256 178 L 252 214 '
            'C 249 236 234 246 212 246 L 198 246 C 170 246 156 234 153 212 Z')
SHADES_SHINE_L = 'M 170 172 L 196 172 L 166 230 C 160 224 158 216 158 208 Z'
BOB = [48, 64, 81, 97, 114, 130, 147, 163]   # four bobs a loop


def shades():
    lens = lambda d: [shape(d), grad([(0, '#3B4150'), (1, '#0C0E14')], (190, 168), (230, 248), radial=False)]
    return [group('shine L', [shape(SHADES_SHINE_L), fill('#FFFFFF', 22)]),
            group('shine R', [shape(mirror(SHADES_SHINE_L)), fill('#FFFFFF', 22)]),
            group('lens L', lens(SHADES_L)),
            group('lens R', lens(mirror(SHADES_L))),
            group('frame', [shape(SHADES_L), shape(mirror(SHADES_L)), shape('M 250 172 C 254 164 258 164 262 172'),
                            shape('M 153 176 L 132 170'), shape('M 359 176 L 380 170'), stroke('#0C0E14', 5)])]


def cool():
    L = 48
    return dict(
        name='cool', emoji='😎', loop=L,
        look=T([(0, [0, 0]), (8, [0, 0]), (18, [0, -9]), (30, [0, 0])], const(L, [0, 0])),
        upper_lid=T([(0, 0), (26, 0), (30, 0.5), (36, 0)], const(L, 0)),
        head_p=T([(0, [0, 0]), (28, [0, 0]), (32, [0, 6]), (40, [0, -2])],
                 periodic(L, *zip(BOB, [[0, 0], [0, 3]] * 4))),
        head_r=T([(0, 0), (40, 0)], periodic(L, *zip([t + 8 for t in BOB], [4, -4] * 4))),
        body_r=T([(0, 0), (40, 0)], periodic(L, *zip([t + 8 for t in BOB], [-2, 2] * 4))),
        body_s=T([(0, [100, 100]), (28, [100, 100]), (32, [103, 97]), (40, [99, 101])], const(L, [100, 100])),
        tuft_r=T([(0, 0), (28, 0), (32, -8), (40, 4)], periodic(L, *osc(48, 179, 11, [-4, 3]))),
        brow_r_R=T([(0, 0), (36, 0), (44, -16, 'o')], const(L, -16)),
        brow_y=T([(0, 0), (36, 0), (44, -4)], const(L, -4)),
        arm_R=T([(0, 0)], periodic(L, (48, 0), (62, 0), (72, -28, 'o'), (78, -24), (112, -25), (124, 0))),
        hand_R=T([(0, 0)], periodic(L, (48, 0), (62, 0), (72, -168, 'o'), (78, -154), (112, -158), (124, 0))),
        blush=T([(0, 30), (36, 30)], const(L, 55)),
        props=[popper('glint', sparkle(0.8, '#FFFFFF'), 50, 80, [240, 172], z='face', L=L),
               popper('glint 2', sparkle(0.7, '#FFFFFF'), 116, 146, [346, 172], z='face', spin=-20, L=L),
               popper('ting', sparkle(1.0), 80, 110, [452, 166], L=L),
               prop('shades', shades(), 'face', a=[256, 205],
                    p=[(0, [256, -95], 'hold'), (12, [256, -95], 'fall'), (28, [256, 205], 'o'), (33, [256, 195]),
                       (38, [256, 205]), (END, [256, 205])],
                    r=[(0, -8, 'hold'), (12, -8), (28, 0), (END, 0)])],
    )


# --- 12. facepalm: deadpan, a wing slapped over its eyes, then slow head shakes and sighs -----
def facepalm():
    L = 44
    return dict(
        name='facepalm', emoji='🤦', loop=L,
        front_R=[(0, 0, 'hold'), (28, 1, 'hold'), (END, 1)],
        arm_R=T([(0, 0), (16, 0), (23, -14), (34, 104, 'o'), (40, 95)], const(L, 95)),
        hand_R=T([(0, 0), (16, 0), (23, -12), (34, 24, 'o'), (40, 15)], const(L, 15)),
        upper_lid=T([(0, 0), (12, 0), (22, 0.45)], const(L, 0.45)),
        brow_r=T([(0, 0), (12, 0), (22, 7)], const(L, 7)),
        brow_y=T([(0, 0), (12, 0), (22, 5)], const(L, 5)),
        head_p=T([(0, [0, 0]), (34, [0, 0]), (37, [4, 6])], const(L, [0, 2])),
        head_r=T([(0, 0), (34, 0), (37, 5)], periodic(L, *osc(51, 179, 17, [-5, 5]))),
        body_r=T([(0, 0), (34, 0), (37, 2)], periodic(L, *osc(53, 179, 17, [-2, 2]))),
        body_s=T([(0, [100, 100]), (12, [100, 100]), (20, [100.5, 101.5]), (34, [100, 100]), (37, [103, 97])],
                 periodic(L, (44, [100, 100]), (74, [101, 103]), (96, [103.5, 96.5]), (112, [100, 100]))),
        tuft_r=T([(0, 0), (34, 0), (37, -10), (41, 4)], periodic(L, (44, 0), (64, 0), (96, -14), (130, -14), (150, 0))),
        props=[floater('sigh', puff(0.9), 94, 136, [232, 300], [168, 336], spin=-8, ease='io', L=L),
               staged('sweat', drop(0.85), 'face', p=[(50, [150, 160], 'fall'), (100, [144, 198])],
                      s=[(50, 0, 'o'), (58, 100), (100, 90)], o=[(50, 100), (94, 100), (100, 0)], L=L)],
    )


PACK = [hi(), love(), lol(), sad(), angry(), shocked(), thinking(), sleepy(), thanks(), party(), cool(), facepalm()]
TRACKLESS = ('name', 'emoji', 'props', 'scene_p', 'loop')


def check(S):
    """Every track runs from frame 0 to END, moves forward in time, and has the same value at the loop
    start as at END, so the loop has no jump."""
    L = S['loop']
    for name, keys in S.items():
        if name in TRACKLESS:
            continue
        times = [k[0] for k in keys]
        assert times[0] == 0 and times[-1] == END, (S['name'], name, 'must run from 0 to END')
        assert all(a < b for a, b in zip(times, times[1:])), (S['name'], name, 'times must increase', times)
        a, b = evaluate(keys, L), evaluate(keys, END)
        same = (all(abs(x - y) < 1e-6 for x, y in zip(a, b)) if isinstance(a, (list, tuple)) else abs(a - b) < 1e-6)
        assert same, (S['name'], name, f'differs at the loop start ({a}) and the end ({b})')


if __name__ == '__main__':
    import argparse, acs
    from owl import lottie, write_lottie
    ap = argparse.ArgumentParser(description='Builds the owl pack as ACS: out/pack/<name>.acs and pack.acsl.')
    ap.add_argument('names', nargs='*', help='only these stickers (the library is still built from all of them)')
    ap.add_argument('--out', default=os.path.join(os.path.dirname(os.path.abspath(__file__)), 'out', 'pack'))
    ap.add_argument('--lottie', metavar='DIR', help='also write each sticker as plain Lottie JSON, to check against lottie-web')
    args = ap.parse_args()
    for S in PACK:
        check(S)
    lotties = {S['name']: lottie(S) for S in PACK}
    lib = acs.Library([lotties[n] for n in sorted(lotties)])   # the same order acs.py pack uses
    os.makedirs(args.out, exist_ok=True)
    open(os.path.join(args.out, 'pack.acsl'), 'wb').write(lib.bytes())
    print(f"pack.acsl        {len(lib.bytes()):5d} B   the shapes and paints the stickers share")
    for S in PACK:
        if args.names and S['name'] not in args.names:
            continue
        data = acs.encode(lotties[S['name']], lib)
        open(os.path.join(args.out, S['name'] + '.acs'), 'wb').write(data)
        if args.lottie:
            write_lottie(S, args.lottie)
        print(f"{S['emoji']}  {S['name'] + '.acs':<13} {len(data):5d} B   intro 0-{S['loop']}, then loops {S['loop']}-{END}")
