"""Our emoji moved exactly as Telegram's: one recipe per emoji, binding Apple's fitted parts to Telegram's rig.

  python3 tgrigs.py              every emoji: ../emoji-anim/<name>.json.gz (Lottie)
  python3 tgrigs.py sob cool     just some

Each recipe says, part by part, which of Telegram's layers (and groups) carries our drawing, which of
Telegram's shapes warp it as they change, and how it is fitted onto Telegram's feature at rest; and which
of Telegram's own details (the water running down a stream, steam, sparkles, confetti ribbons, motion
lines) are redrawn on ours, in Apple's colours."""
import colorsys
import gzip
import json
import os
import sys

from tgrig import Build, ANIM_DIR, Art


# --- 😭 ------------------------------------------------------------------------------------------------
def sob():
    """The face stretches, the mouth opens into a wail and shrinks to a whimper, the streams swell and
    flow: all Telegram's, on Apple's drawing."""
    b = Build('sob')
    b.place_face('base/Group 7/Group 6')
    b.bind(['disc'], 'base')
    sl = b.bind(['stream L', 'stream L line'], 'eye_L_Fill', driver=['eye_L_Fill/'], fit='box')
    sr = b.bind(['stream R', 'stream R line'], 'eye_R_fill', driver=['eye_R_fill/'], fit='box')
    b.bind(['brow L'], 'brow L')
    b.bind(['brow R'], 'brow R')
    b.bind(['eye L'], 'eye_L', driver=['eye_L/'])
    b.bind(['eye R'], 'eye_R', driver=['eye_R/'])
    b.bind(['mouth', 'teeth'], 'mouth', group=['Group 1'], driver=['mouth/'], fit='box')
    # Telegram's water running down each stream and the light along it; its outline, thin, in Apple's blue
    edge = lambda c: (42 / 255, 121 / 255, 201 / 255)
    b.copy('eye_L_stream 2', fit=sl['R'], below='stream R+stream R line')
    b.copy('eye_L_highlights', fit=sl['R'], below='stream R+stream R line')
    b.copy('eye_L_outline/fx 2', fit=sl['R'], below='stream R+stream R line', colour=edge, width=0.55)
    b.copy('eye_R_stream', fit=sr['R'], below='brow L')
    b.copy('eye_R_highlights', fit=sr['R'], below='brow L')
    b.copy('eye_R_outline/fx 2', fit=sr['R'], below='brow L', colour=edge, width=0.55)
    return b


# --- 👍 ------------------------------------------------------------------------------------------------
def thumbs():
    """The hand winds back, flips over and comes up again; the thumb bends and the fingers curl as
    Telegram's do."""
    b = Build('thumbs')
    b.place_figure(0)
    # the palm (and the thumb drawn over it) follow Telegram's hand, wrist and fingers together, so what
    # lies under the fingers stays under them
    hand = ['base/Group 2/Fill', 'hand/finger 2/Fill 3'] + [f'finger{k}/Group 4' for k in (1, 2, 3, 4)]
    b.bind(['hand'], 'hand/finger 2', driver=hand)
    b.bind(['thumb'], 'hand/finger 2', driver=hand)
    for k in (4, 3, 2, 1):
        b.bind([f'finger {k}'], f'finger{k}', driver=[f'finger{k}/Group 4'])
    return b


# --- 😎 ------------------------------------------------------------------------------------------------
def cool():
    """The glasses lift, the head tips down into a big grin (Apple's 😁 mouth), the eyes peek over the
    glasses, a sparkle runs across them; the glasses lift again and the smirk comes back."""
    b = Build('cool')
    b.place_face('HEAD/Group 6/Group 6')
    grin, eyes = Art.load('beaming'), Art.load('slightly-smiling-face')
    b.bind(['disc'], 'HEAD')
    b.bind(['mouth'], 'Mouth Close', driver=['Mouth Close/'], fit='box')
    b.bind(['eye L'], 'Eyes', driver=['Eyes/Group 1/'], fit='box', fit_to=['Eyes/Group 1/Group 2'], rest=56,
           layers=eyes.part('eye L'), name='eye L')
    b.bind(['eye R'], 'Eyes', driver=['Eyes/Group 2/'], fit='box', fit_to=['Eyes/Group 2/Group 2'], rest=56,
           layers=eyes.part('eye R'), name='eye R')
    parts = ['mouth', 'teeth', 'teeth lower']
    b.bind(parts, 'Mouth Open', driver=['Mouth Open/'], fit='box', fit_to=['Mouth Open/Group 7'], rest=56,
           layers=[L for p in parts for L in grin.part(p)], name='grin')
    b.bind(['glasses', 'lens L', 'lens R'], 'Glasses', driver=['Glasses/'], fit='box', fit_to=['Glasses/Group 6'])
    b.copy('Star Shine')
    return b


# --- 😂 ------------------------------------------------------------------------------------------------
def joy():
    """The tears drop away, the laugh throws the head back and opens wide, shaking; it calms to a grin
    and the tears well up again."""
    b = Build('joy')
    b.place_face('BODY/Group 1/Group 6')
    b.bind(['disc'], 'BODY')
    b.copy('Shadow L')
    b.copy('Shadow R')
    b.bind(['brow L'], 'Brows', driver=['Brows/Group 1/'])
    b.bind(['brow R'], 'Brows', driver=['Brows/Group 2/'])
    b.bind(['eye L'], 'Eyes', driver=['Eyes/Group 1/'])
    b.bind(['eye R'], 'Eyes', driver=['Eyes/Group 2/'])
    # the mouth follows Telegram's mouth, the teeth Telegram's teeth (they stay a band as the mouth opens)
    b.bind(['mouth'], 'Mouth', driver=['Mouth/Group 4', 'Mouth/Group 3', 'Mouth/Group 5', 'Mouth/Group 6'], fit='box',
           fit_to=['Mouth/Group 4'])
    b.bind(['teeth'], 'Mouth', driver=['Mouth/Group 2'], fit='box')
    b.bind(['tear L'], 'Drop L', fit='box', fit_to=['Drop L/Group 4'])
    b.bind(['tear R'], 'Drop R', fit='box', fit_to=['Drop R/Group 4'])
    return b


# --- 😡 ------------------------------------------------------------------------------------------------
def angry():
    """It seethes and flushes deep red, steam puffing off its head; it stretches tall and shouts, and
    settles back to the scowl."""
    b = Build('angry')
    b.place_face('base/Group 7/Group 6')
    disc = b.bind(['disc'], 'base')
    b.recolour(disc, ['base/'])
    b.bind(['brow L'], 'brow L', fit='box', fit_to=['brow L/'])
    b.bind(['brow R'], 'brow R', fit='box', fit_to=['brow R/'])
    for side, tg in (('L', 'eye_L'), ('R', 'eye_R')):
        e = b.bind([f'eye {side}'], tg, driver=[tg + '/'], fit='box')
        b.recolour(e, [tg + '/'])
    m = b.bind(['mouth'], 'mouth', driver=['mouth/'], fit='box')
    b.recolour(m, ['mouth/'])
    for l in b.A.root.layers:                       # the steam, behind the head
        if l.name.startswith('Shape Layer'):
            b.copy(l.name, below='disc')
    return b


# --- 🔥 ------------------------------------------------------------------------------------------------
TONGUES = ['main 16', 'main 75', 'main 22', 'main 29', 'main 63', 'main 66', 'main 67', 'main 69', 'main 45', 'main 15']


def fire():
    """Telegram's flames, every piece and every key, painted with Apple's gradients; each tongue that
    breaks off is Apple's tongue."""
    b = Build('fire')
    b.place_figure(0)
    art = b.art
    paint = lambda part, role: [L for L in art.part(part) if L.role == role][0].paints[0]
    b.copy('main', paint=paint('flame', 'interior'), name='flame')
    b.copy('main outline', colour=lambda c: paint('flame', 'body').stops[1][1:4], name='flame edge')
    b.copy('second', paint=paint('flame mid', 'body'), name='flame mid')
    b.copy('third', paint=paint('flame inner', 'body'), name='flame inner')
    b.copy('core 3', paint=paint('core', 'body'), name='core 3')
    b.copy('core 2', paint=paint('core', 'body'), name='core 2')
    b.copy('core', paint=paint('core', 'body'), name='core')
    for t in TONGUES:
        b.bind(['tongue'], t, driver=[t + '/'], fit='box', rest=b.biggest_frame(t), name='tongue ' + t)
    return b


# --- 🎉 ------------------------------------------------------------------------------------------------
def _family(c):
    h, l, s = colorsys.rgb_to_hls(*c)
    hue = h * 360
    return 'yellow' if 45 <= hue < 70 else 'orange' if 20 <= hue < 45 else 'blue' if 170 <= hue < 270 else 'pink'


def party():
    """The popper turns its opening away and back, squashes and fires: Telegram's confetti (each one of
    Apple's) and ribbons burst out and fall."""
    b = Build('party')
    b.place_figure(0)
    art = b.art
    fam = {k: [] for k in ('pink', 'blue', 'yellow', 'orange', 'red')}
    for p in art.parts:
        if not (p.startswith('streamer') or p.startswith('confetti')):
            continue
        for L in art.part(p):
            for paint in L.paints:
                for s in paint.stops:
                    if colorsys.rgb_to_hls(*s[1:4])[2] >= 0.35:
                        fam['pink' if 'pink' in p else 'blue' if 'blue' in p else _family(s[1:4])].append(s[1:4])
    lum = lambda x: 0.3 * x[0] + 0.59 * x[1] + 0.11 * x[2]

    def recolour(c):
        c = [float(x) for x in c[:3]]
        opts = fam.get(_family(c)) or fam['pink']
        return min(opts, key=lambda o: abs(lum(o) - lum(c)))
    ours = {k: [] for k in fam}
    for p in art.parts:
        if p.startswith('confetti'):
            c = art.part(p)[0].paints[0].stops[1][1:4]
            f = _family(c)
            ours['red' if f == 'pink' and c[1] < 0.4 and c[0] < 0.92 else f].append(p)
    ours['red'] = ours['red'] or ours['pink']
    b.bind(['cone', 'stripe 191,299', 'stripe 109,393', 'stripe 44,468'], 'base',
           driver=['base/FILL MAIN', 'base/Line 1', 'base/Line 2', 'base/Line 3'], fit='box', fit_to=['base/FILL MAIN'], name='popper')
    b.bind(['opening'], 'base', driver=['base/Fill Back'], fit='box', name='opening')
    b.copy('base', groups=['cover'], name='cover', above='opening')   # the lid Telegram draws as the opening turns away
    # Telegram's ribbons, drawn by trimming their strokes: blue and yellow behind the popper, the rest in front
    for s in ('blue 2', 'yellow2'):
        b.copy(s, colour=recolour, below='popper')
    for s in ('red 2', 'fx bands inside 2', 'fx bands inside', 'red', 'blue'):
        b.copy(s, colour=recolour)
    # each of Telegram's confetti cubes is one of Apple's confetti of its colour, the same one for every cube
    # of that colour (Telegram hands one cube over to another where the loop closes), upright on the cube
    for l in [l for l in b.A.root.layers if l.ty == 4 and 'cube' in l.name]:
        n = l.name.split('>')[-1].lower()
        f = next((k for k in ('blue', 'yellow', 'orange', 'red', 'pink') if k in n), 'pink')
        part = (ours[f] or ours['pink'])[0]
        b.bind([part], l.name, fit='local', fit_to=[l.name + '/'], rest=b.biggest_frame(l.name), name=l.name + ' ' + part)
    return b


# --- 👋 ------------------------------------------------------------------------------------------------
def wave():
    """The hand swings from the wrist, the fingers lagging and the index finger flicking, with Telegram's
    motion lines flickering beside it."""
    b = Build('wave')
    b.place_figure(0, skip=['bliks'])
    fills = ['palm fill/', 'little fill/', 'ring fill/', 'middle fill/', 'index fill/']
    b.bind(['hand'], 'palm fill', driver=fills, fit='box', margin=0.95)     # Apple's fingers reach further: keep in frame
    for l in b.A.root.layers:
        if l.name.startswith('bliks'):
            b.copy(l.name)
    return b


# --- ❤️ ------------------------------------------------------------------------------------------------
def heart():
    """It beats, then turns all the way round in 3D, narrowing to its side and widening again, the far
    lobe's edge sweeping across it."""
    b = Build('heart')
    b.place_figure(0, skip=[' #5>/'])
    # Telegram's heart is two layers: the first half of the turn, and the second (drawn mirrored)
    for layer, rest in ((' #5> #3', 0), (' #5> #2', 179)):       # the second half ends the loop where the first starts
        sil = (lambda it, layer=layer: it.layer == layer and it.gidx == (6,))
        b.bind(['heart'], layer, driver=[sil], fit='box', fit_role='rim', rest=rest, alpha=2.0, name='heart' + layer)
        b.copy(layer, groups=[0], name='crease' + layer)
    return b


# --- 😍 ------------------------------------------------------------------------------------------------
def love():
    """The head bobs and tilts dreamily, the smile changing, the hearts beating."""
    b = Build('love')
    b.place_face('base/Group 1/Group 6')
    b.bind(['disc'], 'base')
    b.bind(['mouth'], 'mouth', driver=['mouth/'], fit='box')
    b.bind(['heart L'], 'eye_L', group=['Group 1'], fit='scale', fit_to=['eye_L/Group 1/Group 1/Group 6'])
    b.bind(['heart R'], 'eye_R', group=['Group 1'], fit='scale', fit_to=['eye_R/Group 1/Group 1/Group 6'])
    return b


RIGS = {'sob': sob, 'thumbs': thumbs, 'cool': cool, 'joy': joy, 'angry': angry, 'fire': fire, 'party': party,
        'wave': wave, 'heart': heart, 'love': love}


def write(name, out_dir=ANIM_DIR):
    b = RIGS[name]()
    doc = b.document(name)
    os.makedirs(out_dir, exist_ok=True)
    path = os.path.join(out_dir, name + '.json.gz')
    with gzip.open(path, 'wt', compresslevel=9) as f:
        json.dump(doc, f, separators=(',', ':'))
    return path


if __name__ == '__main__':
    for n in sys.argv[1:] or list(RIGS):
        p = write(n)
        print(n, os.path.getsize(p) // 1024, 'KB')
