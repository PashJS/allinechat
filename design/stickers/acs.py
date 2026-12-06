"""ACS, the Alline Chat Sticker format: an encoder, a decoder and a pack builder.

  python3 acs.py pack <lottie dir> <out dir>     every .json there -> <name>.acs + pack.acsl
  python3 acs.py one <in.json> <out.acs>          one self-contained sticker
  python3 acs.py info <file.acs> [pack.acsl]      what is inside (any ACS file)

ACS stores vector animation as compact binary instead of JSON: quantized
fixed-point numbers in varints, easing presets as one byte, shapes that morph
stored once and blended by a weight, identical shapes and tracks stored once,
and a pack library so a pack's shared drawing ships once. Stickers declare an
intro and a loop: play every frame once, then repeat loop..frames. FORMAT.md
is the specification; acs.js and Acs.kt are the players.

This encoder reads the Lottie subset that owl.py writes: shape layers of
groups, paths, ellipses, solid and gradient fills, strokes and transforms,
with eased or held keyframes. acs-encoder.js converts any Lottie or Telegram
.tgs (acs-cli.js and ACS Studio run it) and writes the same bytes as this one
on the owl's Lottie. The decoder here reads every ACS file.
"""
import json, os, struct, sys, zlib

MAGIC, LIB_MAGIC, VERSION = b'ACS', b'ACL', 1
FLAG_DEFLATE, FLAG_LIBRARY = 1, 2
# track kinds: (values per key, fixed-point scale)
POINT, SCALE, ANGLE, OPACITY, WEIGHT, PATH, COLOR, LENGTH, GRADIENT, MOTION = range(1, 11)
KINDS = {POINT: (2, 16), SCALE: (2, 10), ANGLE: (1, 10), OPACITY: (1, 10), WEIGHT: (1, 1000), PATH: (1, 1),
         COLOR: (3, 1), LENGTH: (1, 16), GRADIENT: (0, 255), MOTION: (2, 16)}
COORD = 16                                   # coordinates are stored in 1/16 px
LINEAR, HOLD, CUSTOM = 0, 1, 255
PRESETS = {2: (0.42, 0, 0.58, 1), 3: (0.18, 0.7, 0.35, 1), 4: (0.65, 0, 0.85, 0.5), 5: (0.3, 0.3, 0.25, 1),
           6: (0.2, 0.6, 0.4, 1), 7: (0.6, 0, 0.8, 0.4), 8: (0.37, 0, 0.63, 1)}
GROUP, SHAPE = 1, 2
G_PATH, G_ELLIPSE, G_BLEND, G_KEYED, G_TRANSFORM, G_TRIM = 0, 1, 2, 3, 4, 5
T_ANCHOR, T_POSITION, T_SCALE, T_ROTATION, T_OPACITY = 1, 2, 4, 8, 16
TRANSFORM_PARTS = ((T_ANCHOR, 'a', POINT), (T_POSITION, 'p', POINT), (T_SCALE, 's', SCALE),
                   (T_ROTATION, 'r', ANGLE), (T_OPACITY, 'o', OPACITY))      # bit 32: a clip rectangle
TRIM_PARTS = ((1, 's', OPACITY), (2, 'e', OPACITY), (4, 'o', ANGLE))
DEFAULTS = {'a': [0, 0], 'p': [0, 0], 's': [100, 100], 'r': [0], 'o': [100]}


# --- bytes ------------------------------------------------------------------------
class Out:
    def __init__(self):
        self.b = bytearray()

    def u8(self, v):
        assert 0 <= v < 256, v
        self.b.append(v)

    def uv(self, v):                          # unsigned LEB128 varint
        assert v >= 0, v
        while True:
            byte = v & 0x7F
            v >>= 7
            self.b.append(byte | (0x80 if v else 0))
            if not v:
                return

    def sv(self, v):                          # signed, zigzag then varint
        self.uv((v << 1) ^ (v >> 63) if v >= 0 else ((-v) << 1) - 1)

    def raw(self, data):
        self.b += data


class In:
    def __init__(self, data, pos=0):
        self.d, self.i = data, pos

    def u8(self):
        self.i += 1
        return self.d[self.i - 1]

    def uv(self):
        v = shift = 0
        while True:
            byte = self.u8()
            v |= (byte & 0x7F) << shift
            shift += 7
            if not byte & 0x80:
                return v

    def sv(self):
        v = self.uv()
        return (v >> 1) ^ -(v & 1)


def fnv1a(data):
    h = 0x811C9DC5
    for byte in data:
        h = ((h ^ byte) * 0x01000193) & 0xFFFFFFFF
    return h


def deflate(data):
    c = zlib.compressobj(9, zlib.DEFLATED, -15, 9)
    return c.compress(bytes(data)) + c.flush()


def inflate(data):
    return zlib.decompress(data, -15)


# --- Lottie -> an intermediate tree -----------------------------------------------------
def q(v, scale):
    return int(round(v * scale))


def ease_of(key):
    """The ease of the segment starting at a Lottie keyframe: an id, or (CUSTOM, handles)."""
    if key.get('h'):
        return HOLD
    h = (key['o']['x'][0] if isinstance(key['o']['x'], list) else key['o']['x'],
         key['o']['y'][0] if isinstance(key['o']['y'], list) else key['o']['y'],
         key['i']['x'][0] if isinstance(key['i']['x'], list) else key['i']['x'],
         key['i']['y'][0] if isinstance(key['i']['y'], list) else key['i']['y'])
    if all(abs(a - b) < 1e-6 for a, b in zip(h, (0, 0, 1, 1))):
        return LINEAR
    for n, p in PRESETS.items():
        if all(abs(a - b) < 1e-6 for a, b in zip(h, p)):
            return n
    return (CUSTOM, (q(h[0], 255), q(h[1], 200), q(h[2], 255), q(h[3], 200)))


def track_from(prop, kind):
    """A Lottie animated property as (kind, keys): keys are (frame, quantized values, ease)."""
    dims, scale = KINDS[kind]
    keys = []
    assert all(float(k['t']).is_integer() for k in prop['k']), 'keyframes must sit on whole frames'
    for n, k in enumerate(prop['k']):
        vals = k['s'] if isinstance(k['s'], list) else [k['s']]
        keys.append((int(round(k['t'])), tuple(q(v, scale) for v in vals[:dims]),
                     ease_of(k) if n < len(prop['k']) - 1 else None))
    return (kind, tuple(keys))


def value_of(prop, kind):
    """A Lottie property: ('static', quantized values) or ('track', track)."""
    dims, scale = KINDS[kind]
    if prop.get('a'):
        return ('track', track_from(prop, kind))
    v = prop['k'] if isinstance(prop['k'], list) else [prop['k']]
    return ('static', tuple(q(x, scale) for x in v[:dims]))


def path_bytes(shape, origin):
    """A path as canonical bytes, relative to origin (quantized)."""
    o = Out()
    v, i, oo = shape['v'], shape['i'], shape['o']
    o.u8(1 if shape['c'] else 0)
    o.uv(len(v))
    prev = None
    for x, y in v:
        p = (q(x, COORD) - origin[0], q(y, COORD) - origin[1])
        if prev is None:
            o.sv(p[0]); o.sv(p[1])
        else:
            o.sv(p[0] - prev[0]); o.sv(p[1] - prev[1])
        prev = p
    for (ix, iy), (ox, oy) in zip(i, oo):
        o.sv(q(ix, COORD)); o.sv(q(iy, COORD)); o.sv(q(ox, COORD)); o.sv(q(oy, COORD))
    return bytes(o.b)


def flat(shape):
    return [c for arr in (shape['v'], shape['i'], shape['o']) for pt in arr for c in pt]


def geometry(item):
    if item['ty'] == 'el':
        assert not item['p'].get('a') and not item['s'].get('a'), 'animated ellipses are not supported'
        (cx, cy), (w, h) = item['p']['k'], item['s']['k']
        return ('ellipse', (q(cx, COORD), q(cy, COORD), q(w, COORD), q(h, COORD)))
    ks = item['ks']
    if not ks.get('a'):
        s = ks['k']
        origin = (q(s['v'][0][0], COORD), q(s['v'][0][1], COORD))
        return ('path', path_bytes(s, origin), origin)
    shapes = [k['s'][0] for k in ks['k']]
    A = shapes[0]
    fa = flat(A)
    far = max(shapes, key=lambda s: sum((x - y) ** 2 for x, y in zip(flat(s), fa)))
    fb = flat(far)
    d = [y - x for x, y in zip(fa, fb)]
    dd = sum(x * x for x in d)
    origin = (q(A['v'][0][0], COORD), q(A['v'][0][1], COORD))
    if dd == 0:
        return ('path', path_bytes(A, origin), origin)
    weights, blend = [], all(len(s['v']) == len(A['v']) and s['c'] == A['c'] for s in shapes)
    for s in shapes if blend else []:
        fs = flat(s)
        w = sum((x - y) * z for x, y, z in zip(fs, fa, d)) / dd
        if max(abs(x - (y + w * z)) for x, y, z in zip(fs, fa, d)) > 0.02:
            blend = False
            break
        weights.append(w)
    if blend:   # every key lies on the line from A to the farthest key: store two shapes and a weight
        keys = tuple((int(round(k['t'])), (q(w, 1000),), ease_of(k) if n < len(ks['k']) - 1 else None)
                     for n, (k, w) in enumerate(zip(ks['k'], weights)))
        return ('blend', path_bytes(A, origin), path_bytes(far, origin), origin, (WEIGHT, keys))
    keys = tuple((int(round(k['t'])), (path_bytes(s, origin),), ease_of(k) if n < len(ks['k']) - 1 else None)
                 for n, (k, s) in enumerate(zip(ks['k'], shapes)))
    return ('keyed', (PATH, keys), origin)


def color(c):
    return tuple(max(0, min(255, q(x, 255))) for x in c[:3])


def paint_bytes(item):
    o = Out()
    if item['ty'] in ('fl', 'st'):
        o.u8(0)
        for c in color(item['c']['k']):
            o.u8(c)
        return bytes(o.b)
    o.u8(item['t'])                           # 1 linear, 2 radial
    for v in item['s']['k'] + item['e']['k']:
        o.sv(q(v, COORD))
    n, k = item['g']['p'], item['g']['k']['k']
    stops, alphas = k[:4 * n], k[4 * n:]
    o.u8(n)
    for j in range(n):
        o.u8(q(stops[4 * j], 255))
        for c in color(stops[4 * j + 1:4 * j + 4]):
            o.u8(c)
    o.u8(len(alphas) // 2)
    for j in range(0, len(alphas), 2):
        o.u8(q(alphas[j], 255)); o.u8(q(alphas[j + 1], 255))
    return bytes(o.b)


def paint_use(item):
    stroke = item['ty'] == 'st'
    use = {'stroke': stroke, 'paint': paint_bytes(item), 'opacity': value_of(item['o'], OPACITY),
           'evenodd': item.get('r') == 2}
    if stroke:
        assert not item['w'].get('a'), 'animated stroke widths are not supported'
        use['width'] = q(item['w']['k'], COORD)
        use['capjoin'] = {1: 0, 2: 1, 3: 2}[item.get('lc', 2)] | ({1: 0, 2: 1, 3: 2}[item.get('lj', 2)] << 4)
    return use


def node(gr):
    """A Lottie group as an ACS node. Children are kept in draw order, bottom first."""
    items = [it for it in gr['it'] if it['ty'] != 'tr']
    tr = next(it for it in gr['it'] if it['ty'] == 'tr')
    for k in ('sk', 'sa'):
        assert not tr.get(k) or (not tr[k].get('a') and tr[k]['k'] == 0), 'skew is not supported'
    transform = {}
    for bit, name, kind in TRANSFORM_PARTS:
        v = value_of(tr[name], kind)
        if v[0] == 'track' or list(v[1]) != [q(x, KINDS[kind][1]) for x in DEFAULTS[name]]:
            transform[name] = v
    groups = [it for it in items if it['ty'] == 'gr']
    geoms = [it for it in items if it['ty'] in ('sh', 'el')]
    paints = [it for it in items if it['ty'] in ('fl', 'gf', 'st')]
    unknown = [it['ty'] for it in items if it['ty'] not in ('gr', 'sh', 'el', 'fl', 'gf', 'st')]
    assert not unknown, f'unsupported Lottie items: {unknown}'
    children = [node(g) for g in reversed(groups)]
    if geoms or paints:
        assert not groups, f'group "{gr.get("nm")}" mixes shapes with subgroups'
        assert geoms and paints, f'group "{gr.get("nm")}" has shapes without paint or paint without shapes'
        children.append(('shape', [geometry(g) for g in geoms], [paint_use(p) for p in reversed(paints)]))
    return ('group', transform, children)


def tree(lottie):
    assert len(lottie['layers']) == 1 and lottie['layers'][0]['ty'] == 4, 'one shape layer'
    layer = lottie['layers'][0]
    for name, rest in (('o', 100), ('r', 0)):
        assert not layer['ks'][name].get('a') and layer['ks'][name]['k'] == rest, 'the layer transform must be identity'
    root = ('group', {}, [node(g) for g in reversed(layer['shapes'])])
    loop = next((m['tm'] for m in lottie.get('markers', []) if m.get('cm') == 'loop'), lottie['op'])
    return root, dict(fps=int(lottie['fr']), frames=int(lottie['op'] - lottie['ip']), loop=int(loop),
                      width=int(lottie['w']), height=int(lottie['h']))


# --- the intermediate tree -> bytes ---------------------------------------------------
def walk(n, paths, paints, tracks):
    """Collect every path, paint and track in a tree, in first-seen order."""
    def add(table, item):
        if item not in table:
            table[item] = len(table)
    if n[0] == 'group':
        for v in n[1].values():
            if v[0] == 'track':
                add(tracks, v[1])
        for c in n[2]:
            walk(c, paths, paints, tracks)
        return
    for g in n[1]:
        if g[0] == 'path':
            add(paths, g[1])
        elif g[0] == 'blend':
            add(paths, g[1]); add(paths, g[2]); add(tracks, g[4])
        elif g[0] == 'keyed':
            for k in g[1][1]:
                add(paths, k[1][0])
            add(tracks, g[1])
    for u in n[2]:
        add(paints, u['paint'])
        if u['opacity'][0] == 'track':
            add(tracks, u['opacity'][1])


def write_ease(o, e):
    if isinstance(e, tuple):
        o.u8(CUSTOM)
        x1, y1, x2, y2 = e[1]
        o.u8(x1); o.sv(y1); o.u8(x2); o.sv(y2)
    else:
        o.u8(e)


def write_track(o, trk, path_index):
    kind, keys = trk
    o.u8(kind)
    o.uv(len(keys))
    prev = None
    for t, vals, _ in keys:
        if prev is None:
            o.uv(t)
        else:
            write_ease(o, prev[2])
            o.uv(t - prev[0])
        if kind == PATH:
            o.uv(path_index[vals[0]])
        else:
            for j, v in enumerate(vals):
                o.sv(v if prev is None else v - prev[1][j])
        prev = (t, vals, _)


def write_node(o, n, path_index, paint_index, track_index):
    if n[0] == 'group':
        o.u8(GROUP)
        present = animated = 0
        for bit, name, kind in TRANSFORM_PARTS:
            if name in n[1]:
                present |= bit
                animated |= bit if n[1][name][0] == 'track' else 0
        o.u8(present); o.u8(animated)
        for bit, name, kind in TRANSFORM_PARTS:
            if name in n[1]:
                v = n[1][name]
                if v[0] == 'track':
                    o.uv(track_index[v[1]])
                else:
                    for x in v[1]:
                        o.sv(x)
        o.uv(len(n[2]))
        for c in n[2]:
            write_node(o, c, path_index, paint_index, track_index)
        return
    o.u8(SHAPE)
    o.uv(len(n[1]))
    for g in n[1]:
        if g[0] == 'path':
            o.u8(G_PATH); o.uv(path_index[g[1]]); o.sv(g[2][0]); o.sv(g[2][1])
        elif g[0] == 'ellipse':
            o.u8(G_ELLIPSE)
            for v in g[1]:
                o.sv(v)
        elif g[0] == 'blend':
            o.u8(G_BLEND); o.uv(path_index[g[1]]); o.uv(path_index[g[2]]); o.sv(g[3][0]); o.sv(g[3][1])
            o.uv(track_index[g[4]])
        else:
            o.u8(G_KEYED); o.uv(track_index[g[1]]); o.sv(g[2][0]); o.sv(g[2][1])
    o.uv(len(n[2]))
    for u in n[2]:
        animated = u['opacity'][0] == 'track'
        o.u8((1 if u['stroke'] else 0) | (2 if animated else 0) | (4 if u['evenodd'] else 0))
        o.uv(paint_index[u['paint']])
        if animated:
            o.uv(track_index[u['opacity'][1]])
        else:
            o.uv(u['opacity'][1][0])
        if u['stroke']:
            o.uv(u['width']); o.u8(u['capjoin'])


def tables(o, paints, paths):
    o.uv(len(paints))
    for p in paints:
        o.raw(p)
    o.uv(len(paths))
    for p in paths:
        o.raw(p)


def encode(lottie, library=None, compress=True):
    """A Lottie dict as ACS bytes. library: a Library, whose shapes and paints are then not repeated."""
    root, meta = tree(lottie)
    paths, paints, tracks = {}, {}, {}
    walk(root, paths, paints, tracks)
    lib_paths, lib_paints = (library.paths, library.paints) if library else ([], [])
    local_paths = [p for p in paths if p not in set(lib_paths)]
    local_paints = [p for p in paints if p not in set(lib_paints)]
    path_index = {p: n for n, p in enumerate(lib_paths + local_paths)}
    paint_index = {p: n for n, p in enumerate(lib_paints + local_paints)}
    track_index = {t: n for n, t in enumerate(tracks)}
    body = Out()
    tables(body, local_paints, local_paths)
    body.uv(len(tracks))
    for t in tracks:
        write_track(body, t, path_index)
    write_node(body, root, path_index, paint_index, track_index)
    head = Out()
    head.raw(MAGIC); head.u8(VERSION)
    head.u8((FLAG_DEFLATE if compress else 0) | (FLAG_LIBRARY if library else 0))
    head.u8(meta['fps'])
    head.raw(struct.pack('<HHHH', meta['frames'], meta['loop'], meta['width'], meta['height']))
    if library:
        head.raw(struct.pack('<I', library.id))
    return bytes(head.b) + (deflate(body.b) if compress else bytes(body.b))


class Library:
    """Shapes and paints that a pack's stickers share, shipped once as pack.acsl."""
    def __init__(self, lotties):
        counts_paths, counts_paints = {}, {}
        for lot in lotties:
            paths, paints, tracks = {}, {}, {}
            walk(tree(lot)[0], paths, paints, tracks)
            for p in paths:
                counts_paths[p] = counts_paths.get(p, 0) + 1
            for p in paints:
                counts_paints[p] = counts_paints.get(p, 0) + 1
        self.paths = [p for p, c in counts_paths.items() if c > 1]
        self.paints = [p for p, c in counts_paints.items() if c > 1]
        body = Out()
        tables(body, self.paints, self.paths)
        self.body = bytes(body.b)
        self.id = fnv1a(self.body)

    def bytes(self):
        return LIB_MAGIC + bytes([VERSION, FLAG_DEFLATE]) + deflate(self.body)


# --- decoding ------------------------------------------------------------------------
def read_tables(r):
    def paint():
        start = r.i
        kind = r.u8()
        if kind == 0:
            r.i += 3
        else:
            for _ in range(4):
                r.sv()
            n = r.u8(); r.i += 4 * n
            m = r.u8(); r.i += 2 * m
        return bytes(r.d[start:r.i])

    def path():
        start = r.i
        r.u8()
        n = r.uv()
        for _ in range(2 * n + 4 * n):
            r.sv()
        return bytes(r.d[start:r.i])
    paints = [paint() for _ in range(r.uv())]
    paths = [path() for _ in range(r.uv())]
    return paints, paths


def read_library(data):
    assert data[:3] == LIB_MAGIC and data[3] == VERSION, 'not an ACS library'
    body = inflate(data[5:]) if data[4] & FLAG_DEFLATE else data[5:]
    paints, paths = read_tables(In(body))
    return dict(id=fnv1a(body), paints=paints, paths=paths)


def decode(data, library=None):
    """ACS bytes as a plain structure (for inspection and tests)."""
    assert data[:3] == MAGIC and data[3] == VERSION, 'not an ACS sticker'
    flags, fps = data[4], data[5]
    frames, loop, width, height = struct.unpack('<HHHH', data[6:14])
    pos = 14
    lib = None
    if flags & FLAG_LIBRARY:
        (lib_id,) = struct.unpack('<I', data[14:18])
        pos = 18
        assert library is not None and library['id'] == lib_id, 'this sticker needs its pack library'
        lib = library
    body = inflate(data[pos:]) if flags & FLAG_DEFLATE else data[pos:]
    r = In(body)
    paints, paths = read_tables(r)
    if lib:
        paints, paths = lib['paints'] + paints, lib['paths'] + paths
    tracks = []
    for _ in range(r.uv()):
        kind = r.u8()
        assert kind in KINDS, f'unknown track kind {kind}'
        dims = r.u8() if kind == GRADIENT else KINDS[kind][0]
        keys, prev = [], None
        for n in range(r.uv()):
            ease = None
            if n:
                e = r.u8()
                ease = (e, (r.u8(), r.sv(), r.u8(), r.sv())) if e == CUSTOM else e
                t = prev[0] + r.uv()
            else:
                t = r.uv()
            if kind == PATH:
                vals = (r.uv(),)
            else:
                vals = tuple(r.sv() + (prev[1][j] if prev else 0) for j in range(dims))
            if kind == MOTION and n:
                vals = vals + tuple(r.sv() for _ in range(4))   # the handles of the stretch that ends here
            if keys:
                keys[-1] = keys[-1][:2] + (ease,)
            keys.append((t, vals, None))
            prev = (t, vals)
        tracks.append((kind, keys))

    def read_parts(table):
        present, animated, parts = r.u8(), r.u8(), {}
        for bit, name, kind in table:
            if present & bit:
                parts[name] = (('track', r.uv()) if animated & bit else
                               ('static', tuple(r.sv() for _ in range(KINDS[kind][0]))))
        if table is TRANSFORM_PARTS and present & 32:
            parts['clip'] = ('static', tuple(r.sv() for _ in range(4)))
        return parts

    def read_geom():
        g = r.u8()
        if g == G_PATH:
            return ('path', r.uv(), (r.sv(), r.sv()))
        if g == G_ELLIPSE:
            return ('ellipse', tuple(r.sv() for _ in range(4)))
        if g == G_BLEND:
            return ('blend', r.uv(), r.uv(), (r.sv(), r.sv()), r.uv())
        if g == G_KEYED:
            return ('keyed', r.uv(), (r.sv(), r.sv()))
        if g == G_TRANSFORM:
            parts = read_parts(TRANSFORM_PARTS[:4])
            return ('transform', parts, [read_geom() for _ in range(r.uv())])
        assert g == G_TRIM, f'unknown geometry {g}'
        mode = r.u8()
        parts = read_parts(TRIM_PARTS)
        return ('trim', mode, parts, [read_geom() for _ in range(r.uv())])

    def read_point(animated):
        return ('track', r.uv()) if animated else ('static', (r.sv(), r.sv()))

    def read_node():
        tag = r.u8()
        if tag == GROUP:
            transform = read_parts(TRANSFORM_PARTS)
            return ('group', transform, [read_node() for _ in range(r.uv())])
        assert tag == SHAPE, f'unknown node {tag}'
        geoms = [read_geom() for _ in range(r.uv())]
        uses = []
        for _ in range(r.uv()):
            f = r.u8()
            u = dict(stroke=bool(f & 1), evenodd=bool(f & 4))
            if f & 8:
                u['color'] = r.uv()
            elif f & 32:
                kind, animated = r.u8(), r.u8()
                grad = dict(type=kind, start=read_point(animated & 1), end=read_point(animated & 2))
                if animated & 4:
                    grad['stops'] = ('track', r.u8(), r.uv())
                else:
                    n = r.u8()
                    stops = [tuple(r.u8() for _ in range(4)) for _ in range(n)]
                    alphas = [tuple(r.u8() for _ in range(2)) for _ in range(r.u8())]
                    grad['stops'] = ('static', stops, alphas)
                u['gradient'] = grad
            else:
                u['paint'] = r.uv()
            u['opacity'] = ('track', r.uv()) if f & 2 else ('static', r.uv())
            if f & 1:
                u['width'] = ('track', r.uv()) if f & 16 else ('static', r.uv())
                u['capjoin'] = r.u8()
                if u['capjoin'] >> 4 == 0:
                    u['miter'] = r.uv()
                if f & 64:
                    u['dashes'] = ([r.uv() for _ in range(r.uv())], r.sv())
            uses.append(u)
        return ('shape', geoms, uses)
    root = read_node()
    assert r.i == len(body), 'trailing bytes'
    return dict(fps=fps, frames=frames, loop=loop, width=width, height=height, paints=paints, paths=paths,
                tracks=tracks, root=root, library=lib['id'] if lib else None)


def describe(d):
    count = {'group': 0, 'shape': 0}

    def walk_(n):
        count[n[0]] += 1
        if n[0] == 'group':
            for c in n[2]:
                walk_(c)
    walk_(d['root'])
    keys = sum(len(t[1]) for t in d['tracks'])
    return (f"{d['width']}x{d['height']} {d['fps']} fps, {d['frames']} frames, loop from {d['loop']}; "
            f"{count['group']} groups, {count['shape']} shapes, {len(d['paths'])} paths, {len(d['paints'])} paints, "
            f"{len(d['tracks'])} tracks ({keys} keys)")


if __name__ == '__main__':
    cmd = sys.argv[1] if len(sys.argv) > 1 else ''
    if cmd == 'pack':
        src, out = sys.argv[2], sys.argv[3]
        os.makedirs(out, exist_ok=True)
        names = sorted(f[:-5] for f in os.listdir(src) if f.endswith('.json'))
        lotties = {n: json.load(open(os.path.join(src, n + '.json'))) for n in names}
        lib = Library(lotties.values())
        open(os.path.join(out, 'pack.acsl'), 'wb').write(lib.bytes())
        print(f'pack.acsl  {len(lib.bytes()):6d} B   ({len(lib.paths)} shapes, {len(lib.paints)} paints)')
        for n in names:
            data = encode(lotties[n], lib)
            open(os.path.join(out, n + '.acs'), 'wb').write(data)
            solo = encode(lotties[n])
            decode(data, read_library(lib.bytes()))
            print(f'{n + ".acs":<14} {len(data):5d} B in the pack   {len(solo):5d} B on its own')
    elif cmd == 'one':
        data = encode(json.load(open(sys.argv[2])))
        open(sys.argv[3], 'wb').write(data)
        print(sys.argv[3], len(data), 'B')
    elif cmd == 'info':
        lib = read_library(open(sys.argv[3], 'rb').read()) if len(sys.argv) > 3 else None
        print(describe(decode(open(sys.argv[2], 'rb').read(), lib)))
    else:
        print(__doc__)
