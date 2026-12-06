"""Animated emoji for Alline: twelve of Apple's emoji moving exactly as Telegram's animated emoji do.

The drawings are Apple's: vector art fitted to Apple's own images (emoji-art/, read by emojiart.py), so
every sticker is drawn as everyone knows the emoji. Ten of them move exactly as Telegram's do: Telegram's
own rig (every layer, parent, transform key and ease of its animation, 60 fps) carries our drawings, and
where Telegram's shapes change (a mouth opening into a wail, a stream swelling, a hand twisting, a heart
turning in 3D) ours are warped the same way, frame by frame. Telegram's own details that Apple's still
images don't have (water running down the streams, steam, sparkles, motion lines, confetti ribbons) are
redrawn on ours in Apple's colours. Those ten are built from Telegram's files by fit/tgrigs.py into
emoji-anim/<name>.json.gz; this script packs them with the other two, 😘 and 😮, whose scenes are
written here (Apple's 😘 lips morph into a smile and back; 😮's turns and blinks follow Telegram's).

  python3 emoji.py                     out/emoji/<name>.acs and pack.acsl
  python3 emoji.py --lottie DIR        also the Lottie JSON, to compare with lottie-web
  python3 emoji.py kiss heart          just some of them
"""
import argparse, gzip, json, math, os, subprocess, tempfile

from emojiart import Art, colour_at, conform, document, group_item, tr_item
from lottiekit import evaluate

HERE = os.path.dirname(os.path.abspath(__file__))
ANIM = os.path.join(HERE, 'emoji-anim')
FPS = 60
CENTRE, RADIUS = (256.25, 256.2), 232.1       # Apple's face disc, in Apple's 512 px space
FOOT = (CENTRE[0], CENTRE[1] + RADIUS)       # the bottom of the face: heads squash and rock about it
TG_CENTRE, TG_RADIUS = (256.0, 256.0), 195.0  # where and how big Telegram draws its faces on the 512 px sticker
FACE_K = TG_RADIUS / RADIUS


def fr(t):
    return int(round(t * FPS))


def K(*keys):
    """Keys written in seconds: (time, value[, ease]) -> (frame, value[, ease])."""
    return [(fr(k[0]), k[1]) + tuple(k[2:]) for k in keys]


def placed(items, at=TG_CENTRE, k=FACE_K, anchor=CENTRE):
    """Apple's 512 px space onto the sticker: `anchor` lands on `at`, scaled by k."""
    return [group_item('emoji', items, tr_item(p=at, a=anchor, s=(100 * k, 100 * k)))]


def bounds_of(layers, role='body'):
    body = [L for L in layers if L.role == role] or layers
    xs = [p[0] for L in body for p in L.path.v]
    ys = [p[1] for L in body for p in L.path.v]
    return min(xs), min(ys), max(xs), max(ys)


def centre_of(layers):
    x0, y0, x1, y1 = bounds_of(layers)
    return (x0 + x1) / 2, (y0 + y1) / 2


def turn_map(yaw, pitch, centre=CENTRE, radius=RADIUS, depth=1.25):
    """Where a point of a face's feature goes when the head turns by yaw (to the viewer's right,
    degrees) and pitch (up): features lie on a ball `depth` times the face's radius, so they slide
    across the face and narrow towards its edge."""
    cx, cy = centre
    R = radius * depth
    cyaw, syaw = math.cos(math.radians(yaw)), math.sin(math.radians(yaw))
    cp, sp = math.cos(math.radians(pitch)), math.sin(math.radians(pitch))

    def f(p):
        u, v = (p[0] - cx) / R, (p[1] - cy) / R
        z = math.sqrt(max(0.0, 1 - u * u - v * v))
        u, z = u * cyaw + z * syaw, -u * syaw + z * cyaw
        v, z = v * cp - z * sp, v * sp + z * cp
        return cx + u * R, cy + v * R
    return f


def offset_keys(a, p):
    """Lottie position for anchor a moved by p (a value or keys of offsets)."""
    if isinstance(p, list):
        return [(k[0], (a[0] + k[1][0], a[1] + k[1][1])) + tuple(k[2:]) for k in p]
    return (a[0] + p[0], a[1] + p[1])


def part(layers, name='part', keys=None, p=None, a=None, s=None, r=None, o=None):
    """Layers drawn as one group (top first). keys: point-map keys that move every point of the
    layers (a head turning, a flame flickering); p (an offset from rest), s, r, o: the group's
    transform about the anchor a (by default the part's centre), each a value or keys."""
    items = [it for L in reversed(layers) for it in L.items(keys=keys)]
    if p is None and s is None and r is None and o is None:
        return items
    a = a or centre_of(layers)
    return [group_item(name, items, tr_item(p=offset_keys(a, p if p is not None else (0, 0)), a=a,
                                            s=s if s is not None else (100, 100), r=r if r is not None else 0,
                                            o=o if o is not None else 100))]


def head(items, roll=0, squash=(100, 100), shift=(0, 0), about=FOOT):
    """The whole face: rocked, squashed and moved about the bottom of the face."""
    return [group_item('head', items, tr_item(p=offset_keys(about, shift), a=about, s=squash, r=roll))]


def blink(t, close=0.1, open_=0.14, hold=0.03):
    """Scale keys (seconds) for an eye closing and opening, starting at t."""
    return [(t, (100, 100), 'i'), (t + close, (100, 8), 'hold'), (t + close + hold, (100, 8), 'o'), (t + close + hold + open_, (100, 100))]


def merged(*segments):
    """Key lists in seconds, merged in time order, as frames."""
    return K(*sorted([k for seg in segments for k in seg], key=lambda k: k[0]))


def mirrored(layers, about_x=CENTRE[0], move=(0, 0)):
    return [L.mapped((-1, 0, 2 * about_x + move[0], 0, 1, move[1])) for L in layers]


def moved(layers, dx, dy):
    return [L.mapped((1, 0, dx, 0, 1, dy)) for L in layers]


# --- 😘 face blowing a kiss -----------------------------------------------------------------------------
def kiss():
    """😘 The heart floats away; the lips relax into a smile and the winking eye opens. A blink. Then
    a slow wink, the smile purses back into a kiss, and a new heart pops from the lips."""
    T = 3.6
    art = Art.load('kiss')
    smile_art = Art.load('slightly-smiling-face')
    heart = art.part('heart')
    hc = centre_of(heart)
    lips = art.part('lips')
    lc = centre_of(lips)
    sm = smile_art.part('mouth')
    smile = moved(sm, CENTRE[0] + 6 - centre_of(sm)[0], lc[1] - 8 - centre_of(sm)[1])
    wink = art.part('wink')
    wc = centre_of(wink)
    eye_l = art.part('eye L')
    el = centre_of(eye_l)
    eye_r = mirrored(eye_l, move=(wc[0] - (2 * CENTRE[0] - el[0]), wc[1] - el[1] - 6))
    heart_items = part(heart, 'heart', p=K((0, (0, 0)), (0.45, (0, 0), 'i'), (1.2, (60, -170), 'hold'),
                                           (2.3, (lc[0] - hc[0] + 10, lc[1] - hc[1]), 'o'), (2.75, (0, 0)), (3.6, (0, 0))),
                       s=K((0, (100, 100)), (0.45, (100, 100), 'i'), (1.2, (45, 45), 'hold'), (2.3, (8, 8), 'o'), (2.62, (110, 110), 'io'),
                           (2.85, (97, 97), 'io'), (3.0, (100, 100)), (3.12, (100, 100), 'io'), (3.24, (106, 106), 'io'), (3.4, (100, 100)),
                           (T, (100, 100))),
                       r=K((0, 0), (0.45, 0, 'i'), (1.2, 25, 'hold'), (2.3, -35, 'o'), (2.75, 0), (T, 0)),
                       o=K((0, 100), (0.7, 100, 'i'), (1.2, 0, 'hold'), (2.3, 100), (T, 100)))
    # the lips morph into Apple's 🙂 smile and back; the winking eye morphs open and shut again
    lips_items = morph(lips, smile, [], [(0.55, 2.0)], T, md=0.32, name='lips')
    ec = centre_of(eye_r)
    eye_r_items = [group_item('eye R blink', morph(wink, eye_r, [], [(0.62, 1.72)], T, md=0.24, name='wink'),
                              tr_item(p=ec, a=ec, s=merged([(0, (100, 100))], blink(1.3), [(T, (100, 100))])))]
    eye_l_items = part(eye_l, 'eye L', s=merged([(0, (100, 100))], blink(1.3), [(T, (100, 100))]))
    brow_r_items = part(art.part('brow R'), 'brow R', p=K((0, (0, 0)), (0.62, (0, 0), 'io'), (0.9, (2, -12)), (1.72, (2, -12), 'io'),
                                                          (1.98, (0, 0)), (T, (0, 0))))
    brow_l_items = part(art.part('brow L'), 'brow L', p=K((0, (0, 0)), (0.62, (0, 0), 'io'), (0.9, (0, -6)), (1.72, (0, -6), 'io'),
                                                          (1.98, (0, 0)), (T, (0, 0))))
    face = lips_items + eye_r_items + eye_l_items + brow_r_items + brow_l_items + part(art.part('disc'))
    items = heart_items + head(face, roll=K((0, 0), (0.6, 0, 'io'), (1.05, 4), (1.65, 4, 'io'), (2.15, -4, 'io'), (2.5, -2, 'io'),
                                            (2.95, 0), (T, 0)),
                               squash=K((0, (100, 100)), (2.12, (100, 100), 'i'), (2.27, (96, 105), 'o'), (2.47, (101, 99), 'io'),
                                        (2.7, (100, 100)), (T, (100, 100))))
    return fr(T), placed(items)


# --- 😮 face with open mouth --------------------------------------------------------------------------
def wow():
    """😮 As Telegram's: blinks, slow turns to each side, the mouth growing and shrinking. Measured from
    Telegram's frames (emoji-motion/wow.json):
    - the head's squash, stretch and drift (its outline), kept within 12 %;
    - the head's 3D turn: how far the eyes slide across the face, turned into a yaw and a pitch, so Apple's
      features ride the ball of the face as Telegram's do;
    - blinks: when one of Telegram's eyes closes, Apple's closes too;
    - the mouth opening, widening and shrinking as Telegram's does."""
    art = Art.load('wow')
    eyes = [('eye R', 'brown0'), ('eye L', 'brown1')]
    mouth_key, (wlo, whi), (hlo, hhi) = 'brown2', (80, 125), (75, 135)
    times, T, F_ = motion('wow')
    a0 = F_[0]['all']
    k = 2 * RADIUS / a0['w']                         # Apple units per Telegram pixel
    R = RADIUS * 1.25
    heads = [f['all'] or a0 for f in F_]
    clamp = lambda v, lo, hi: max(lo, min(hi, v))
    hs = [(clamp(100 * h['w'] / a0['w'], 88, 112), clamp(100 * h['h'] / a0['h'], 88, 112)) for h in heads]
    shift = [(clamp((h['cx'] - a0['cx']) * k, -30, 30), clamp((h['cy'] + h['h'] / 2 - a0['cy'] - a0['h'] / 2) * k, -30, 30)) for h in heads]
    yaw, pitch, last = [], [], (0.0, 0.0)
    for f, h in zip(F_, heads):
        d = []
        for _, key in eyes:
            b, b0 = f['blobs'].get(key), F_[0]['blobs'].get(key)
            if b and b0 and 0.6 < (b['w'] * b['h']) / (b0['w'] * b0['h']) < 1.7:
                d.append((((b['cx'] - h['cx']) - (b0['cx'] - a0['cx'])) * k, ((b['cy'] - h['cy']) - (b0['cy'] - a0['cy'])) * k))
        if d:
            dx = sorted(x for x, _ in d)[len(d) // 2]
            dy = sorted(y for _, y in d)[len(d) // 2]
            last = (math.degrees(math.asin(clamp(dx / R, -0.5, 0.5))), math.degrees(math.asin(clamp(-dy / R, -0.3, 0.3))))
        yaw.append(last[0]); pitch.append(last[1])
    sm = lambda v: [sum(v[max(0, i - 1):i + 2]) / len(v[max(0, i - 1):i + 2]) for i in range(len(v))]
    yaw, pitch = sm(yaw), sm(pitch)

    # keep only the frames where the turn bends (within 1.2 degrees of a straight line between keeps)
    def rdp(lo, hi):
        if hi - lo < 2:
            return []
        worst, at = 0.0, None
        for i in range(lo + 1, hi):
            u = (times[i] - times[lo]) / (times[hi] - times[lo])
            e = max(abs(yaw[i] - (yaw[lo] + (yaw[hi] - yaw[lo]) * u)), abs(pitch[i] - (pitch[lo] + (pitch[hi] - pitch[lo]) * u)))
            if e > worst:
                worst, at = e, i
        return rdp(lo, at) + [at] + rdp(at, hi) if worst > 1.2 else []
    keep = [0] + rdp(0, len(times) - 1) + [len(times) - 1]
    tk = [(fr(times[i]), turn_map(yaw[i], pitch[i]) if (abs(yaw[i]) > 0.05 or abs(pitch[i]) > 0.05) else None, 'lin') for i in keep]
    tk = [x for i, x in enumerate(tk) if i == 0 or x[0] > tk[i - 1][0]] + [(fr(T), None)]

    b0 = F_[0]['blobs'][mouth_key]
    sc, lastm = [], (100.0, 100.0)
    for f in F_:
        b = f['blobs'].get(mouth_key)
        if b and 0.25 < (b['w'] * b['h']) / (b0['w'] * b0['h']) < 3.0:
            lastm = (clamp(100 * b['w'] / b0['w'], wlo, whi), clamp(100 * b['h'] / b0['h'], hlo, hhi))
        sc.append(lastm)
    x0, y0, x1, y1 = bounds_of(art.part('mouth'))
    top = ((x0 + x1) / 2, y0)
    items = [group_item('mouth', part(art.part('mouth'), 'mouth', tk), tr_item(p=top, a=top, s=tracks(times, T, sc)))]
    for part_name, key in eyes:
        L = art.part(part_name)
        e0 = F_[0]['blobs'].get(key)
        sc = []
        for f in F_:
            b = f['blobs'].get(key)
            shut = b is None or (e0 and b['h'] / e0['h'] < 0.45)
            sc.append((100.0, 8.0) if shut else (100.0, 100.0))
        c = centre_of(L)
        items += [group_item(part_name, part(L, part_name, tk), tr_item(p=c, a=c, s=tracks(times, T, sc, 'hold')))]
    items += part(art.part('disc'))
    return fr(T), placed(head(items, squash=tracks(times, T, hs), shift=tracks(times, T, shift)))


# --- Telegram's motion, measured from its frames (for 😮) ------------------------------------------------------
MOTION = os.path.join(HERE, 'emoji-motion')


def motion(name):
    """Telegram's animated emoji, measured frame by frame (emoji-motion/<name>.json): per frame the
    whole figure's centre, size and tilt, and each feature's centre and size. Returns the frame
    times (s), the loop length and the frames."""
    d = json.load(open(os.path.join(MOTION, name + '.json')))
    times, t = [], 0.0
    for ms in d['durations']:
        times.append(t)
        t += ms / 1000
    return times, t, d['frames']


def tracks(times, T, values, ease='lin'):
    """Keys at Telegram's frame times, closing the loop on the first value."""
    keys = [(fr(t), v, ease) for t, v in zip(times, values)]
    keys = [k for i, k in enumerate(keys) if i == 0 or k[0] > keys[i - 1][0]]
    if keys[-1][0] < fr(T):
        keys.append((fr(T), values[0]))
    return keys


def morph(layers, dst_main, dst_extra, spans, T, turn_at=None, tk=None, md=0.22, name='morph'):
    """A part morphing into another of Apple's drawings and back, point for point, as Telegram's
    mouths do: over md seconds every anchor, handle and gradient point of each layer moves to the
    other drawing's (reshaped to the same anchors), and its colours blend into the other's, eased. Once there, the exact other drawing takes
    over (they coincide, so the hand-over is invisible) and holds; dst_extra (teeth a grin shows)
    grows in with the morph. spans: [(t_in, t_out)] in seconds. turn_at(frame): the head's turn."""
    targets = conform(layers, dst_main)
    u = [(0, 0.0)]
    for t_in, t_out in spans:
        u += [(fr(t_in), 0.0, 'io'), (fr(t_in + md), 1.0, 'hold'), (fr(t_out), 1.0, 'io'), (fr(t_out + md), 0.0)]
    u.append((fr(T), 0.0))
    frames = {0, fr(T)} | {k[0] for k in (tk or [])}
    for t_in, t_out in spans:
        for a in (t_in, t_out):
            frames |= set(range(fr(a), fr(a + md) + 1, 2)) | {fr(a + md)}
    frames = sorted(f for f in frames if 0 <= f <= fr(T))
    items = []
    for L, (tp, box, match) in zip(reversed(layers), reversed(targets)):
        pk, paint_keys = [], {n: {'p0': [], 'p1': [], 'stops': []} for n in range(len(L.paints))}
        x0, y0, x1, y1 = L.path.bounds()
        near = ((x0 + x1) / 2, (y0 + y1) / 2)
        for f in frames:
            a = evaluate(u, f)
            m = turn_at(f) if turn_at else None
            P = L.path.lerp(tp, a)
            pk.append((f, P.map(m) if m else P, 'lin'))
            for n, paint in enumerate(L.paints):
                q = paint.copy()
                b0, b1 = box(paint.p0), box(paint.p1)
                q.p0 = (paint.p0[0] + (b0[0] - paint.p0[0]) * a, paint.p0[1] + (b0[1] - paint.p0[1]) * a)
                q.p1 = (paint.p1[0] + (b1[0] - paint.p1[0]) * a, paint.p1[1] + (b1[1] - paint.p1[1]) * a)
                p0, p1 = q.mapped_points(m, near) if m else (q.p0, q.p1)
                paint_keys[n]['p0'].append((f, p0, 'lin'))
                paint_keys[n]['p1'].append((f, p1, 'lin'))
                dp = match.paints[min(n, len(match.paints) - 1)]
                paint_keys[n]['stops'].append((f, [(s[0],) + tuple(c0 + (c1 - c0) * a for c0, c1 in zip(s[1:4], colour_at(dp, s[0])))
                                                   for s in paint.stops], 'lin'))
        items += L.items(path=pk, paints=paint_keys)
    # the morphing drawing hides while the exact one holds; the exact one fades in over it
    proxy_o, exact_o, extra_s, extra_o = [(0, 100, 'hold')], [(0, 0)], [(0, (100, 0))], [(0, 0)]
    for t_in, t_out in spans:
        proxy_o += [(t_in + md + 0.06, 0, 'hold'), (t_out - 0.06, 100, 'hold')]
        exact_o += [(t_in + md, 0, 'io'), (t_in + md + 0.06, 100, 'hold'), (t_out - 0.06, 100, 'io'), (t_out, 0, 'hold')]
        extra_s += [(t_in, (100, 0), 'io'), (t_in + md, (100, 100), 'hold'), (t_out, (100, 100), 'io'), (t_out + md, (100, 0), 'hold')]
        extra_o += [(t_in - 1 / FPS, 0, 'hold'), (t_in, 100, 'hold'), (t_in + md + 0.06, 0, 'hold'), (t_out - 0.06, 100, 'hold'),
                    (t_out + md, 0, 'hold')]
    proxy_o.append((T, 100)); exact_o.append((T, 0)); extra_s.append((T, (100, 0))); extra_o.append((T, 0))
    out = []
    if dst_extra:
        c = centre_of(dst_main)
        top = (c[0], bounds_of(dst_main)[1])
        out += [group_item(name + ' grows', part(dst_extra, name + ' extra', tk), tr_item(p=top, a=top, s=K(*extra_s), o=K(*extra_o)))]
    out += [group_item(name + ' exact', part(list(dst_main) + list(dst_extra), name + ' exact', tk), tr_item(o=K(*exact_o)))]
    out += [group_item(name, items, tr_item(o=K(*proxy_o)))]
    return out


# --- the ten that move exactly as Telegram's ------------------------------------------------------------
TELEGRAM = ('sob', 'joy', 'love', 'angry', 'cool', 'heart', 'fire', 'party', 'wave', 'thumbs')


def telegram(name):
    """The Lottie document fit/tgrigs.py built: Apple's drawing on Telegram's rig."""
    with gzip.open(os.path.join(ANIM, name + '.json.gz'), 'rt') as f:
        return json.load(f)


EMOJI = {'kiss': lambda: document('kiss', *kiss()), 'wow': lambda: document('wow', *wow()),
         **{n: (lambda n=n: telegram(n)) for n in TELEGRAM}}
ORDER = ['kiss', 'wow', 'joy', 'sob', 'love', 'angry', 'cool', 'heart', 'fire', 'party', 'wave', 'thumbs']


# --- output ------------------------------------------------------------------------------------------
if __name__ == '__main__':
    ap = argparse.ArgumentParser()
    ap.add_argument('names', nargs='*')
    ap.add_argument('--out', default=os.path.join(HERE, 'out', 'emoji'))
    ap.add_argument('--lottie', help='also write the Lottie JSON here')
    args = ap.parse_args()
    names = args.names or ORDER
    tmp = args.lottie or tempfile.mkdtemp()
    os.makedirs(tmp, exist_ok=True)
    files = []
    for n in names:
        path = os.path.join(tmp, n + '.json')
        json.dump(EMOJI[n](), open(path, 'w'), separators=(',', ':'))
        files.append(path)
    if not args.names:
        subprocess.run(['node', os.path.join(HERE, 'acs-cli.js'), 'pack', args.out] + files, check=True)
