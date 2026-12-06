"""Render the liquid glass shaders offline with Skia, the engine Android draws them with.

The shader sources are read straight out of liquidglass/.../GlassShader.kt, so what renders
here is what ships. Each piece of glass is drawn the way GlassRenderer draws it on the phone
(Kyant's pipeline): one piece is drawn unscaled and scaled about its middle as a whole, as
his layerBlock does: a blurred shadow cut out of the glass, the body (the backdrop recorded
through the inverse scale with a small margin, blurred, bent by the BODY shader and tinted),
the touch glow (GLOW, kept inside the glass), and the highlight (a thin blurred stroke round
the outline, lit by the HIGHLIGHT shader, added). Shapes melting together use the distance
field shaders (SHADOW, BODY_MULTI, SURFACE_MULTI). Continuous corners are drawn circular here.

The real renderer, Kyant's library next to it, is checked with Android 14's own Skia in
Paparazzi (see parity.py); this script is for quick looks without a build.

    python3 design/liquidglass/render.py                 writes design/liquidglass/out/*.png
    python3 design/liquidglass/render.py luminance       glass keeps the backdrop's brightness
"""
import math
import os
import re
import sys

import numpy as np
import skia

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))
KT_PATH = 'liquidglass/src/main/java/com/alline/liquidglass/GlassShader.kt'
KT = os.path.join(REPO, KT_PATH)
OUT = os.path.join(HERE, 'out')
MAX = 8


def kotlin_strings(text):
    """const vals in the Kotlin file: raw strings and `A + \"\"\"...\"\"\" + B` concatenations."""
    out = {}
    for m in re.finditer(r'const val (\w+) = ', text):
        i, parts = m.end(), []
        while True:
            if text.startswith('"""', i):
                j = text.index('"""', i + 3)
                parts.append(text[i + 3:j])
                i = j + 3
            else:
                ident = re.match(r'\w+', text[i:]).group(0)
                if ident not in out:  # not a string constant (e.g. MAX_SHAPES = 8)
                    parts = None
                    break
                parts.append(out[ident])
                i += len(ident)
            nxt = re.match(r'\s*\+\s*', text[i:])
            if not nxt:
                break
            i += nxt.end()
        if parts is not None:
            out[m.group(1)] = ''.join(parts)
    return out


_programs = None
_effects = {}


def program(name):
    global _programs
    if _programs is None:
        _programs = kotlin_strings(open(KT).read())
    return _programs[name]


def effect(name, source=None):
    if name not in _effects:
        e = skia.RuntimeEffect.MakeForShader(source or program(name))
        assert e is not None, name
        _effects[name] = (e, source or program(name))
    return _effects[name]


def pack(source, values):
    """Uniforms in declaration order, tightly packed floats, as SkRuntimeEffect lays them out."""
    data = []
    for width, name, count in re.findall(r'uniform (?:float|half)(\d?) (\w+)(?:\[(\d+)\])?;', source):
        n = int(width or 1) * int(count or 1)
        v = values[name]
        v = list(v) if hasattr(v, '__len__') else [v]
        assert len(v) == n, (name, len(v), n)
        data += v
    return skia.Data.MakeWithCopy(np.array(data, np.float32).tobytes())


def shader(name, values, child=None, source=None):
    e, src = effect(name, source)
    if child is None:
        return e.makeShader(pack(src, values))
    return e.makeShader(pack(src, values), child, 1)


def blur_sigma(radius):
    # hwui's RenderEffect.createBlurEffect radius -> Skia sigma
    return 0.57735 * radius + 0.5 if radius > 0 else 0.0


class Shape:
    """A rounded box at x, y of w x h (as laid out), stretched about its middle by sx, sy."""
    def __init__(self, x, y, w, h, radius=None, smoothing=0.0, press=0.0, zoom=1.0, tint=(1, 1, 1, 0),
                 sx=1.0, sy=1.0):
        self.radius = min(w, h) / 2 if radius is None else radius
        cx, cy = x + w / 2, y + h / 2
        # x, y, w, h bound the shape as drawn, as GlassPiece's do
        self.x, self.y, self.w, self.h = cx - w * sx / 2, cy - h * sy / 2, w * sx, h * sy
        self.sx, self.sy = sx, sy
        self.smoothing, self.press, self.zoom, self.tint = smoothing, press, zoom, tint


def _corner(hx, hy, r, s):
    m = min(hx, hy)
    r = min(r, m)
    big = r * (1 + 0.528 * s)
    R = min(big, m)
    t = min(max((m - r) / max(big - r, 0.001), 0), 1)
    return R, 2 + 1.26 * s * t


def _box(px, py, hx, hy, r, s):
    R, e = _corner(hx, hy, r, s)
    qx, qy = abs(px) - hx + R, abs(py) - hy + R
    ox, oy = max(qx, 0), max(qy, 0)
    outside = math.hypot(ox, oy) if e < 2.001 else ((ox + 1e-5) ** e + (oy + 1e-5) ** e) ** (1 / e)
    return outside + min(max(qx, qy), 0) - R


def _contains(o, i, slop=0.75):
    """Shape i wholly inside shape o (GlassMath.contains)."""
    hx, hy = i.w / 2, i.h / 2
    R, e = _corner(hx, hy, i.radius, i.smoothing)
    cx, cy = i.x + hx, i.y + hy
    for sx, sy in ((1, -1), (1, 1), (-1, 1), (-1, -1)):
        for k in range(4):
            a = k * math.pi / 6
            px = cx + sx * (hx - R) + sx * R * math.cos(a) ** (2 / e)
            py = cy + sy * (hy - R) + sy * R * math.sin(a) ** (2 / e)
            if _box(px - o.x - o.w / 2, py - o.y - o.h / 2, o.w / 2, o.h / 2, o.radius, o.smoothing) > slop:
                return False
    return True


def without_hidden(shapes):
    """Drop shapes lying wholly inside another, as GlassRenderer does."""
    kept = []
    for i, p in enumerate(shapes):
        if not any(j != i and _contains(q, p) and (j < i or not _contains(p, q)) for j, q in enumerate(shapes)):
            kept.append(p)
    return kept


# Mirrors GlassStyle in GlassTokens.kt, in dp. shadow is (offset, softness, alpha).
REGULAR = dict(blur=2.5, bevel=16.0, refraction=16.0, dispersion=0.0, saturation=1.4, lift=0.0,
               highlight=1.0, rim=0.5, ambient=False, shadow=(4.0, 24.0, 0.10), merge=14.0,
               tint=(1, 1, 1, 0.0), inner=(0.0, 0.0))
# The tab bar, as Kyant's: vibrancy, 8 dp frost, lens 24 into 24, a faint 0x121212 container
CONTAINER = (0x12 / 255, 0x12 / 255, 0x12 / 255, 0.24)
BAR = dict(REGULAR, blur=8.0, bevel=24.0, refraction=24.0, saturation=1.5, tint=CONTAINER)


def light_from(tilt_x=0.0, tilt_y=0.0):
    """Light up and to the left at 45 degrees, swung by the tilt (radians)."""
    az = math.radians(-135) + tilt_x
    el = math.radians(40) + tilt_y
    return (math.cos(az) * math.cos(el), math.sin(az) * math.cos(el), math.sin(el))


def blurred(backdrop, x0, y0, w, h, blur, scale=None):
    """The backdrop region recorded into a layer and blurred, as GraphicsLayer.record +
    RenderEffect.createBlurEffect(CLAMP). With scale = (sx, sy, cx, cy) it is recorded through
    the inverse of that scale, as for glass drawn scaled about (cx, cy)."""
    src = skia.Surface(w, h)
    m = skia.Matrix.Translate(-x0, -y0)
    if scale is not None:
        sx, sy, cx, cy = scale
        m = skia.Matrix.Concat(m, skia.Matrix.Concat(skia.Matrix.Translate(cx, cy), skia.Matrix.Concat(
            skia.Matrix.Scale(1 / sx, 1 / sy), skia.Matrix.Translate(-cx, -cy))))
    src.getCanvas().drawRect(skia.Rect.MakeWH(w, h), skia.Paint(Shader=backdrop.makeShader(
        skia.TileMode.kClamp, skia.TileMode.kClamp, skia.SamplingOptions(), m)))
    if blur <= 0.5:
        return src.makeImageSnapshot()
    layer = skia.Surface(w, h)
    paint = skia.Paint()
    paint.setImageFilter(skia.ImageFilters.Blur(blur_sigma(blur), blur_sigma(blur), skia.TileMode.kClamp))
    layer.getCanvas().drawImage(src.makeImageSnapshot(), 0, 0, skia.SamplingOptions(), paint)
    return layer.makeImageSnapshot()


def _shape_arrays(shapes, s, dx, dy):
    box, sty, tin, st = [], [], [], []
    for i in range(MAX):
        if i < len(shapes):
            sh = shapes[i]
            box += [sh.x - dx + sh.w / 2, sh.y - dy + sh.h / 2, sh.w / 2 / sh.sx, sh.h / 2 / sh.sy]
            sty += [sh.radius, sh.smoothing, sh.press, sh.zoom]
            tin += list(sh.tint if sh.tint[3] > 0 else s['tint'])
            st += [sh.sx, sh.sy]
        else:
            box += [0, 0, 0, 0]
            sty += [0, 0, 0, 1]
            tin += [0, 0, 0, 0]
            st += [1, 1]
    return box, sty, tin, st


def body_is_invisible(s, shapes):
    """GlassRenderer skips the body when it would just repeat the backdrop."""
    return (s['blur'] <= 0 and s['refraction'] <= 0 and s['dispersion'] <= 0 and s['saturation'] == 1
            and s['lift'] == 0 and all(sh.zoom == 1 for sh in shapes)
            and all((sh.tint if sh.tint[3] > 0 else s['tint'])[3] == 0 for sh in shapes))


# GlassGlow: white added all over touched glass, and round the finger
GLOW_ALL, GLOW_SPOT = 0.12, 0.15


def glow_radius(w, h):
    """GlassGlow.radiusFor: 1.5 times the glass's length."""
    return max(w, h) * 1.5


def mask_sigma(radius):
    # hwui's BlurMaskFilter radius -> Skia sigma
    return 0.57735 * radius + 0.5 if radius > 0 else 0.0


def glow_point(sh, gx, gy):
    """GlassPiece.glowPoint, layer-scaled: the finger brought into the unscaled glass and kept
    inside its middle (the box less 0.3 of its thickness all round)."""
    w, h = sh.w / sh.sx, sh.h / sh.sy
    cx, cy = sh.x + sh.w / 2, sh.y + sh.h / 2
    inset = min(w, h) * 0.3
    x = min(max(cx + (gx - cx) / sh.sx, cx - w / 2 + inset), cx + w / 2 - inset)
    y = min(max(cy + (gy - cy) / sh.sy, cy - h / 2 + inset), cy + h / 2 - inset)
    return x, y


def _outline(sh):
    """The unscaled outline of one shape as a path (corners circular)."""
    w, h = sh.w / sh.sx, sh.h / sh.sy
    cx, cy = sh.x + sh.w / 2, sh.y + sh.h / 2
    r = min(sh.radius, min(w, h) / 2)
    path = skia.Path()
    path.addRRect(skia.RRect.MakeRectXY(skia.Rect.MakeLTRB(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2), r, r))
    return path, (cx, cy, w, h, r)


def _body(canvas, backdrop, shapes, s, dp, blur, l, t, r, b, scale=None):
    if body_is_invisible(s, shapes):
        return
    # glass that shrinks what's behind it (zoom < 1) looks past its own edge
    reach = max([max(sh.w, sh.h) / 2 * (1 / max(sh.zoom, 0.2) - 1) for sh in shapes if sh.zoom < 1] or [0])
    margin = math.ceil(blur * 2 + reach) + 2
    x0, y0 = math.floor(l) - margin, math.floor(t) - margin
    w, h = math.ceil(r) + margin - x0, math.ceil(b) + margin - y0
    content = blurred(backdrop, x0, y0, w, h, blur, scale)
    inner = s.get('inner', (0.0, 0.0))
    body = dict(bevel=s['bevel'] * dp, refraction=s['refraction'] * dp, dispersion=s['dispersion'],
                saturation=s['saturation'], lift=s['lift'], inner=(inner[0] * dp, inner[1]))
    if len(shapes) > 1:
        lbox, lsty, ltin, lst = _shape_arrays(shapes, s, x0, y0)
        body.update(shapeCount=len(shapes), shapeBox=lbox, shapeStyle=lsty, shapeStretch=lst,
                    merge=s['merge'] * dp, shapeTint=ltin)
        name = 'BODY_MULTI'
    else:
        sh = shapes[0]
        _, (cx, cy, uw, uh, rad) = _outline(sh)
        tint = sh.tint if sh.tint[3] > 0 else s['tint']
        body.update(box=(cx - x0, cy - y0, uw / 2, uh / 2), shape=(rad, sh.smoothing, sh.press, sh.zoom),
                    stretch=(1.0, 1.0), tint=tint)
        name = 'BODY_SINGLE'
    child = content.makeShader(skia.TileMode.kDecal, skia.TileMode.kDecal)
    canvas.save()
    canvas.translate(x0, y0)
    canvas.drawRect(skia.Rect.MakeWH(w, h), skia.Paint(Shader=shader(name, body, child)))
    canvas.restore()


def draw_glass(canvas, backdrop, shapes, style=REGULAR, dp=3.0, light=None, glow=(0, 0, 0, 0)):
    """Draw one glass element (or one merged container) over `canvas`, as GlassRenderer does.

    backdrop: skia.Image of everything behind the glass, in canvas pixels.
    glow: (finger x, finger y, radius, strength)."""
    s = dict(style)
    shapes = without_hidden(shapes)
    light = light or light_from()
    aim = math.hypot(light[0], light[1])
    ldir = (light[0] / aim, light[1] / aim) if aim > 1e-3 else (-0.7071, -0.7071)
    blur = s['blur'] * dp
    sy, ss, sa = s['shadow']

    if len(shapes) == 1:
        sh = shapes[0]
        path, (cx, cy, w, h, rad) = _outline(sh)
        canvas.save()
        canvas.translate(cx, cy)
        canvas.scale(sh.sx, sh.sy)
        canvas.translate(-cx, -cy)
        # Kyant's shadow: the outline blurred, moved down, cut out of the glass
        if sa > 0:
            canvas.save()
            canvas.clipPath(path, skia.ClipOp.kDifference, True)
            canvas.translate(0, sy * dp)
            canvas.drawPath(path, skia.Paint(AntiAlias=True, Color4f=skia.Color4f(0, 0, 0, min(sa, 1)),
                                             MaskFilter=skia.MaskFilter.MakeBlur(skia.kNormal_BlurStyle, mask_sigma(ss * dp))))
            canvas.restore()
        _body(canvas, backdrop, shapes, s, dp, blur, cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2,
              scale=(sh.sx, sh.sy, cx, cy))
        # Kyant's interactive highlight, its light kept inside the glass
        if glow[3] > 0:
            g = glow[3]
            gx, gy = glow_point(sh, glow[0], glow[1])
            canvas.save()
            canvas.clipPath(path, skia.ClipOp.kIntersect, True)
            rect = skia.Rect.MakeLTRB(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
            canvas.drawRect(rect, skia.Paint(Color4f=skia.Color4f(1, 1, 1, min(GLOW_ALL * g, 1)), BlendMode=skia.BlendMode.kPlus))
            a = min(GLOW_SPOT * g, 1)
            canvas.drawRect(rect, skia.Paint(Shader=shader('GLOW', dict(position=(gx, gy), radius=max(glow[2], 1),
                                                                        color=(a, a, a, a))),
                                             BlendMode=skia.BlendMode.kPlus))
            canvas.restore()
        # Kyant's highlight: a thin blurred stroke round the outline, lit in two lobes, added
        if s['highlight'] > 0:
            width = s['rim'] * dp
            ambient = s.get('ambient', False)
            hl = shader('HIGHLIGHT', dict(box=(cx, cy, w / 2, h / 2), shape=(rad, sh.smoothing, 0, 0), lightDir=ldir,
                                          falloff=1.0, ambient=1.0 if ambient else 0.0, color=(1, 1, 1, 1)))
            paint = skia.Paint(AntiAlias=True, Shader=hl, Style=skia.Paint.kStroke_Style,
                               StrokeWidth=math.ceil(min(width, min(w, h) / 2)) * 2,
                               BlendMode=skia.BlendMode.kSrcOver if ambient else skia.BlendMode.kPlus)
            paint.setAlphaf(min((0.38 if ambient else 0.5) * s['highlight'], 1))
            if width / 2 > 0:
                paint.setMaskFilter(skia.MaskFilter.MakeBlur(skia.kNormal_BlurStyle, mask_sigma(width / 2)))
            canvas.save()
            canvas.clipPath(path, skia.ClipOp.kIntersect, True)
            canvas.drawPath(path, paint)
            canvas.restore()
        canvas.restore()
        return

    # shapes melting together: distance fields
    l = min(sh.x for sh in shapes)
    t = min(sh.y for sh in shapes)
    r = max(sh.x + sh.w for sh in shapes)
    b = max(sh.y + sh.h for sh in shapes)
    box, sty, tin, st = _shape_arrays(shapes, s, 0, 0)
    shared = dict(shapeCount=len(shapes), shapeBox=box, shapeStyle=sty, shapeStretch=st, merge=s['merge'] * dp)
    if sa > 0:
        reach = (ss + abs(sy)) * dp + 2
        sh_ = shader('SHADOW', dict(shared, shadow=(sy * dp, ss * dp / 2, sa, 0)))
        canvas.drawRect(skia.Rect.MakeLTRB(l - reach, t - reach, r + reach, b + reach), skia.Paint(Shader=sh_))
    _body(canvas, backdrop, shapes, s, dp, blur, l, t, r, b)
    if s['highlight'] <= 0 and glow[3] <= 0:
        return
    surf = dict(shared, bevel=s['bevel'] * dp, lightDir=ldir, highlight=s['highlight'],
                rim=math.ceil(s['rim'] * dp), glow=glow)
    pad = s['merge'] * dp / 4 + 2
    canvas.drawRect(skia.Rect.MakeLTRB(l - pad, t - pad, r + pad, b + pad),
                    skia.Paint(Shader=shader('SURFACE_MULTI', surf), BlendMode=skia.BlendMode.kPlus))


# ---------------------------------------------------------------- backgrounds

def photo(w, h):
    img = skia.Image.open(os.path.join(REPO, 'app/src/main/res/drawable/landscape_bg.jpg'))
    s = skia.Surface(w, h)
    c = s.getCanvas()
    k = max(w / img.width(), h / img.height())
    c.drawImageRect(img, skia.Rect.MakeXYWH((w - img.width() * k) / 2, (h - img.height() * k) / 2,
                                             img.width() * k, img.height() * k), skia.SamplingOptions(skia.FilterMode.kLinear))
    return s.makeImageSnapshot()


def text_page(w, h, dp, dark=False):
    s = skia.Surface(w, h)
    c = s.getCanvas()
    c.clear(skia.Color(18, 18, 22) if dark else skia.ColorWHITE)
    font = skia.Font(skia.Typeface('DejaVu Sans'), 15 * dp)
    ink = skia.Paint(AntiAlias=True, Color=skia.Color(235, 235, 240) if dark else skia.Color(20, 20, 24))
    words = ('Liquid Glass bends the light behind it, so the edge of every control '
             'shows a little of what sits underneath. ').split()
    y, line = 30 * dp, ''
    i = 0
    while y < h:
        line = ''
        while font.measureText(line + words[i % len(words)] + ' ') < w - 32 * dp:
            line += words[i % len(words)] + ' '
            i += 1
        c.drawString(line, 16 * dp, y, font, ink)
        y += 24 * dp
    cols = [(255, 59, 48), (52, 199, 89), (0, 122, 255), (255, 204, 0)]
    for k, col in enumerate(cols):
        c.drawRect(skia.Rect.MakeXYWH(16 * dp + k * 60 * dp, h * 0.55, 48 * dp, 48 * dp), skia.Paint(Color=skia.Color(*col)))
    return s.makeImageSnapshot()


def stripes(w, h, dp):
    s = skia.Surface(w, h)
    c = s.getCanvas()
    c.clear(skia.ColorWHITE)
    for k in range(0, int(w / dp) + 40, 16):
        c.drawRect(skia.Rect.MakeXYWH(k * dp, 0, 6 * dp, h), skia.Paint(Color=skia.Color(20, 20, 30)))
    for k in range(0, int(h / dp), 48):
        c.drawRect(skia.Rect.MakeXYWH(0, k * dp, w, 3 * dp), skia.Paint(Color=skia.Color(255, 45, 85)))
    return s.makeImageSnapshot()


DRAW = draw_glass


def composite(bg, pieces, dp=3.0, light=None):
    """bg image + list of (shapes, style, glow) drawn in order."""
    s = skia.Surface(bg.width(), bg.height())
    c = s.getCanvas()
    c.drawImage(bg, 0, 0)
    for shapes, style, glow in pieces:
        snap = s.makeImageSnapshot()
        DRAW(c, snap, shapes, style, dp, light, glow)
    return s.makeImageSnapshot()


def save(img, name):
    os.makedirs(OUT, exist_ok=True)
    img.save(os.path.join(OUT, name + '.png'), skia.kPNG)


def grid(images, cols):
    w, h = images[0].width(), images[0].height()
    rows = (len(images) + cols - 1) // cols
    s = skia.Surface(w * cols, h * rows)
    c = s.getCanvas()
    c.clear(skia.ColorWHITE)
    for i, img in enumerate(images):
        c.drawImage(img, (i % cols) * w, (i // cols) * h)
    return s.makeImageSnapshot()


def crop(img, x, y, w, h, scale=1):
    s = skia.Surface(int(w * scale), int(h * scale))
    c = s.getCanvas()
    c.scale(scale, scale)
    c.drawImage(img, -x, -y, skia.SamplingOptions(skia.FilterMode.kNearest))
    return s.makeImageSnapshot()


def scenes(dp=3.0):
    W, H = int(390 * dp), int(300 * dp)
    bars = lambda: [Shape(16 * dp, 210 * dp, 300 * dp, 62 * dp), Shape(326 * dp, 214 * dp, 54 * dp, 54 * dp)]
    buttons = lambda: [Shape(16 * dp, 24 * dp, 44 * dp, 44 * dp), Shape(100 * dp, 24 * dp, 190 * dp, 44 * dp),
                       Shape(330 * dp, 24 * dp, 44 * dp, 44 * dp)]
    card = lambda: [Shape(40 * dp, 90 * dp, 310 * dp, 96 * dp, radius=28 * dp, smoothing=1.0)]
    for name, bg in (('photo', photo(W, H)), ('text', text_page(W, H, dp)),
                     ('dark', text_page(W, H, dp, dark=True)), ('stripes', stripes(W, H, dp))):
        pieces = [(card(), REGULAR, (0, 0, 0, 0)), (bars(), REGULAR, (0, 0, 0, 0))]
        pieces += [([sh], REGULAR, (0, 0, 0, 0)) for sh in buttons()]
        img = composite(bg, pieces, dp)
        save(img, 'scene-' + name)
        if name == 'photo':
            save(crop(img, 0, 0, 200 * dp, 80 * dp, 1.5), 'zoom-' + name)


def merging(dp=3.0):
    """Two circles drifting together: the bridge should grow without a seam."""
    W, H = int(160 * dp), int(90 * dp)
    bg = photo(W * 3, H * 2)
    out = []
    for i, gap in enumerate((30, 16, 8, 2, -10, -30)):
        sub = bg.makeSubset(skia.IRect.MakeXYWH((i % 3) * W, (i // 3) * H, W, H))
        x = (160 - 2 * 50 - gap) / 2
        sh = [Shape(x * dp, 20 * dp, 50 * dp, 50 * dp), Shape((x + 50 + gap) * dp, 20 * dp, 50 * dp, 50 * dp)]
        out.append(composite(sub, [(sh, REGULAR, (0, 0, 0, 0))], dp))
    save(grid(out, 3), 'merge')


def lighting(dp=3.0):
    """The same capsule as the phone tilts: the highlight slides round the edge."""
    W, H = int(160 * dp), int(80 * dp)
    bg = text_page(W, H, dp, dark=True)
    out = []
    for tx in (-0.9, -0.3, 0.3, 0.9):
        for ty in (-0.4, 0.4):
            sh = [Shape(20 * dp, 18 * dp, 120 * dp, 44 * dp)]
            out.append(composite(bg, [(sh, REGULAR, (0, 0, 0, 0))], dp, light=light_from(tx, ty)))
    save(grid(out, 4), 'light')


def pressing(dp=3.0):
    """Rest, half and fully pressed: grows, the lens deepens, glow spreads from the finger."""
    W, H = int(130 * dp), int(90 * dp)
    bg = photo(W * 3, H)
    out = []
    for i, t in enumerate((0.0, 0.5, 1.0)):
        sub = bg.makeSubset(skia.IRect.MakeXYWH(i * W, 0, W, H))
        k = 1 + 0.12 * t
        sh = [Shape((65 - 50) * dp, (45 - 22) * dp, 100 * dp, 44 * dp, press=t, sx=k, sy=k)]
        out.append(composite(sub, [(sh, REGULAR, (80 * dp, 40 * dp, glow_radius(100 * dp, 44 * dp), t))], dp))
    save(grid(out, 3), 'press')


def _resist(n):
    return math.log1p(n) / math.log(2)


def _dragged_scale(scale, d, dx, dy, side, grow):
    """GlassMath.draggedScale: each side gains `grow` px for a drag of its own length."""
    r = math.hypot(dx, dy)
    if r < 1e-3:
        return scale
    length = max(side, 1)
    return scale + grow / length * _resist(abs(d / r * d) / length)


def drag_pose(k, dx, dy, w, h, grow):
    """GlassMath.dragPose: (scale x, scale y, offset x, offset y) of glass dragged dx, dy."""
    most = max(min(w, h), 1)
    return (_dragged_scale(k, dx, dx, dy, w, grow), _dragged_scale(k, dy, dx, dy, h, grow),
            most * math.tanh(0.05 * dx / most), most * math.tanh(0.05 * dy / most))


def stretch(dp=3.0):
    """Buttons held and dragged. A round one: at rest; touched (lit from inside); dragged
    150 dp up and 300 dp sideways (it turns oval, keeping its shape). A 120 x 44 dp pill
    dragged 150 dp down: it turns oval and moves down the same way."""
    W, H = int(140 * dp), int(140 * dp)
    bg = photo(W * 5, H)
    out = []
    poses = ((56, 56, 0, 0, 0.0), (56, 56, 0, 0, 1.0), (56, 56, 0, -150, 1.0), (56, 56, 300, 0, 1.0),
             (120, 44, 0, 150, 1.0))
    for i, (bw, bh, dx, dy, touch) in enumerate(poses):
        sub = bg.makeSubset(skia.IRect.MakeXYWH(i * W, 0, W, H))
        w, h = bw * dp, bh * dp
        k = 1 + 4 / bh if touch else 1.0
        sx, sy, lx, ly = drag_pose(k, dx * dp, dy * dp, w, h, 4 * dp)
        cx, cy = W / 2 + lx, H / 2 + ly
        sh = [Shape(cx - w / 2, cy - h / 2, w, h, press=touch, sx=sx, sy=sy)]
        finger = (cx + dx * dp, cy + dy * dp, glow_radius(w, h), touch)
        out.append(composite(sub, [(sh, REGULAR, finger)], dp))
    save(grid(out, 5), 'stretch')


def bar(dp=3.0):
    """A 300 x 48 dp tool bar at rest, dragged 100 and 250 dp right (it leans after the
    finger and hardly gets wider) and 150 dp down (it turns oval and moves down, as a round
    button does); lit all over while touched."""
    W, H = int(400 * dp), int(100 * dp)
    bg = photo(W, H * 4)
    out = []
    w, h = 300 * dp, 48 * dp
    for i, (dx, dy) in enumerate(((0, 0), (100, 0), (250, 0), (0, 150))):
        sub = bg.makeSubset(skia.IRect.MakeXYWH(0, i * H, W, H))
        held = dx or dy
        k = 1 + 12 / 300 if held else 1.0
        sx, sy, lx, ly = drag_pose(k, dx * dp, dy * dp, w, h, 4 * dp)
        cx, cy = 20 * dp + w / 2 + lx, 30 * dp + ly
        sh = [Shape(cx - w / 2, cy - h / 2, w, h, press=1.0 if held else 0.0, sx=sx, sy=sy)]
        finger = ((170 + dx) * dp, cy + dy * dp, glow_radius(w, h), 1.0 if held else 0.0)
        out.append(composite(sub, [(sh, REGULAR, finger)], dp))
    save(grid(out, 1), 'bar')


def lens(dp=3.0):
    """A clear magnifying lens, as the tab bar's indicator while dragged."""
    W, H = int(200 * dp), int(90 * dp)
    bg = text_page(W, H, dp)
    clear = dict(REGULAR, blur=0.0, tint=(1, 1, 1, 0.0), saturation=1.0, lift=0.0)
    out = []
    for z in (1.0, 1.25):
        sh = [Shape(30 * dp, 18 * dp, 140 * dp, 54 * dp, zoom=z)]
        out.append(composite(bg, [(sh, clear, (0, 0, 0, 0))], dp))
    save(grid(out, 2), 'lens')


def toolbar(dp=3.0):
    """A bar with buttons lying in it: flat at rest, the pressed one swells out smoothly."""
    W, H = int(260 * dp), int(80 * dp)
    bg = text_page(W, H, dp, dark=True)
    out = []
    for pressed in (None, 1, 2):
        sh = [Shape(20 * dp, 16 * dp, 192 * dp, 48 * dp)]
        for i in range(4):
            k = 1.12 if i == pressed else 1.0
            c = 20 + 24 + 48 * i
            sh.append(Shape((c - 24 * k) * dp, (40 - 24 * k) * dp, 48 * k * dp, 48 * k * dp))
        out.append(composite(bg, [(sh, REGULAR, (0, 0, 0, 0))], dp))
    save(grid(out, 1), 'toolbar')


def _rrect(c, x, y, w, h, color, r=None):
    r = min(w, h) / 2 if r is None else r
    c.drawRRect(skia.RRect.MakeRectXY(skia.Rect.MakeXYWH(x, y, w, h), r, r), skia.Paint(AntiAlias=True, Color=color))


def _icons(c, x0, y, tab_w, n, color, dp, scale=1.0):
    """Stand-ins for tab icons: a ring, a square, a dot, a bar."""
    dp = dp * scale
    p = skia.Paint(AntiAlias=True, Color=color)
    ring = skia.Paint(AntiAlias=True, Color=color, Style=skia.Paint.kStroke_Style, StrokeWidth=2.5 * dp)
    for i in range(n):
        cx = x0 + (i + 0.5) * tab_w
        k = i % 4
        if k == 0:
            c.drawCircle(cx, y, 9 * dp, ring)
        elif k == 1:
            c.drawRRect(skia.RRect.MakeRectXY(skia.Rect.MakeXYWH(cx - 9 * dp, y - 9 * dp, 18 * dp, 18 * dp), 4 * dp, 4 * dp), p)
        elif k == 2:
            c.drawCircle(cx, y, 6 * dp, p)
        else:
            c.drawRRect(skia.RRect.MakeRectXY(skia.Rect.MakeXYWH(cx - 11 * dp, y - 3 * dp, 22 * dp, 6 * dp), 3 * dp, 3 * dp), p)


# Mirror components/GlassControls.kt and GlassTabBar.kt, in dp.
KNOB_HELD = dict(REGULAR, blur=0.0, bevel=5.0, refraction=10.0, dispersion=1.0, saturation=1.0, lift=0.0,
                 highlight=1.0, rim=0.5 / 1.5, ambient=True, shadow=(4.0 / 6, 4.0, 0.05), tint=(1, 1, 1, 0.0),
                 inner=(4.0, 0.15))
SLIDER_HELD = dict(KNOB_HELD, bevel=10.0, refraction=14.0)
# GlassStyles.Lens: Kyant's held indicator made a little stronger
HELD_PILL = dict(REGULAR, blur=0.0, bevel=12.0, refraction=20.0, dispersion=1.6, saturation=1.0, lift=0.0,
                 highlight=1.0, tint=(0, 0, 0, 0.03), inner=(9.0, 0.17))
GREEN, BLUE, GREY = skia.Color(52, 199, 89), skia.Color(10, 132, 255), skia.Color(120, 120, 128, 51)


def controls(dp=3.0):
    """Held controls. Rows: switch held on and dragged to the middle; slider held; tab bar
    with its pill held on a tab and between two."""
    W = int(200 * dp)
    out = []

    def page(h):
        return text_page(W, int(h * dp), dp)

    def switch(fraction, style, zoom, h=60):
        bg = page(h)
        s = skia.Surface(W, int(h * dp))
        c = s.getCanvas()
        c.drawImage(bg, 0, 0)
        tx, ty = 68 * dp, (h / 2 - 14) * dp
        a, b = skia.Color4f(GREY), skia.Color4f(GREEN)
        col = skia.Color4f(a.fR + (b.fR - a.fR) * fraction, a.fG + (b.fG - a.fG) * fraction,
                           a.fB + (b.fB - a.fB) * fraction, a.fA + (b.fA - a.fA) * fraction)
        _rrect(c, tx, ty, 64 * dp, 28 * dp, col.toColor())
        local = s.makeImageSnapshot()
        cx, cy = tx + (2 + 20 * fraction + 20) * dp, ty + 14 * dp
        kw, kh = 40 * dp, 24 * dp
        draw_glass(c, local, [Shape(cx - kw / 2, cy - kh / 2, kw, kh, press=1.0, zoom=zoom, sx=1.5, sy=1.5)], style, dp)
        return s.makeImageSnapshot()

    out.append(grid([switch(1.0, KNOB_HELD, 0.75), switch(0.5, KNOB_HELD, 0.75)], 2))

    def slider(zoom, h=60):
        s = skia.Surface(W, int(h * dp))
        c = s.getCanvas()
        c.drawImage(page(h), 0, 0)
        x0, x1, y = 16 * dp, (200 - 16) * dp, h / 2 * dp
        _rrect(c, x0, y - 3 * dp, x1 - x0, 6 * dp, GREY)
        kx = x0 + 19 * dp + (x1 - x0 - 38 * dp) * 0.6
        _rrect(c, x0, y - 3 * dp, kx - x0, 6 * dp, BLUE)
        local = s.makeImageSnapshot()
        kw, kh = 38 * dp, 24 * dp
        draw_glass(c, local, [Shape(kx - kw / 2, y - kh / 2, kw, kh, press=1.0, zoom=zoom, sx=1.5, sy=1.5)], SLIDER_HELD, dp)
        return s.makeImageSnapshot()

    out.append(slider(1.0))

    def tabs(pill_at, h=100):
        """Kyant's footer held: the bar; a hidden copy of it 56 dp tall with its own lens and
        accent icons, which with the page is what the indicator sees; the indicator."""
        bg = photo(W * 2, int(h * dp))
        s = skia.Surface(W * 2, int(h * dp))
        c = s.getCanvas()
        c.drawImage(bg, 0, 0)
        bx, by, bw, bh = 12 * dp, (h / 2 - 32) * dp, (400 - 24) * dp, 64 * dp
        tab_w = (bw - 8 * dp) / 4
        grow = 1 + 16 * dp / bw
        under = skia.Surface(W * 2, int(h * dp))
        u = under.getCanvas()
        u.drawImage(bg, 0, 0)
        draw_glass(u, bg, [Shape(bx, by + 4 * dp, bw, bh - 8 * dp, press=1.0)], dict(BAR, shadow=(0, 0, 0)), dp)
        _icons(u, bx + 4 * dp, by + bh / 2, tab_w, 4, BLUE, dp, scale=1.2)
        draw_glass(c, bg, [Shape(bx, by, bw, bh, sx=grow, sy=grow)], BAR, dp)
        _icons(c, bx + 4 * dp, by + bh / 2, tab_w, 4, skia.Color(250, 250, 252), dp, scale=1.2)
        pw, ph = tab_w, 56 * dp
        px = bx + 4 * dp + (pill_at + 0.5) * tab_w
        draw_glass(c, under.makeImageSnapshot(),
                   [Shape(px - pw / 2, by + bh / 2 - ph / 2, pw, ph, press=1.0, sx=78 / 56, sy=78 / 56)], HELD_PILL, dp)
        return s.makeImageSnapshot()

    out.append(tabs(1.0))
    out.append(tabs(1.5))
    widths = max(o.width() for o in out)
    s = skia.Surface(widths, sum(o.height() for o in out))
    c = s.getCanvas()
    c.clear(skia.ColorWHITE)
    y = 0
    for o in out:
        c.drawImage(o, 0, y)
        y += o.height()
    save(s.makeImageSnapshot(), 'controls')


SHEETS = ['scenes', 'merging', 'lighting', 'pressing', 'lens', 'toolbar', 'controls', 'stretch', 'bar']


def _lstar(img):
    """CIE L* of each pixel of an sRGB skia image."""
    a = img.toarray()[:, :, :3].astype(np.float64) / 255
    lin = np.where(a <= 0.04045, a / 12.92, ((a + 0.055) / 1.055) ** 2.4)
    y = lin @ np.array([0.2126, 0.7152, 0.0722])
    f = np.where(y > 216 / 24389, np.cbrt(y), (24389 / 27 * y + 16) / 116)
    return 116 * f - 16


def luminance(dp=3.0):
    """Glass must keep the brightness of what's behind it: compare L* inside a card against
    the same backdrop only blurred. 'flat' is the middle, 'all' includes the bent edge."""
    W, H = int(240 * dp), int(140 * dp)
    x, y, w, h, rad = 30 * dp, 25 * dp, 180 * dp, 90 * dp, 26 * dp
    yy, xx = np.mgrid[0:H, 0:W] + 0.5
    qx = np.abs(xx - x - w / 2) - w / 2 + rad
    qy = np.abs(yy - y - h / 2) - h / 2 + rad
    sd = np.hypot(np.maximum(qx, 0), np.maximum(qy, 0)) + np.minimum(np.maximum(qx, qy), 0) - rad
    flat = sd < -REGULAR['bevel'] * dp
    inside = sd < -2 * REGULAR['rim'] * dp
    worst = 0
    for name, bg in (('photo', photo(W, H)), ('text', text_page(W, H, dp)),
                     ('dark', text_page(W, H, dp, dark=True)), ('stripes', stripes(W, H, dp))):
        glass = composite(bg, [([Shape(x, y, w, h, radius=rad)], REGULAR, (0, 0, 0, 0))], dp)
        ref = blurred(bg, 0, 0, W, H, REGULAR['blur'] * dp)
        lg, lr = _lstar(glass), _lstar(ref)
        df, da = lg[flat].mean() - lr[flat].mean(), lg[inside].mean() - lr[inside].mean()
        worst = max(worst, abs(df), abs(da))
        print('%-8s backdrop L* %5.1f   glass flat %+5.2f   all %+5.2f' % (name, lr[inside].mean(), df, da))
        save(grid([crop(ref, 0, 0, W, H), glass], 2), 'luminance-' + name)
    print('worst |dL*| %.2f (target <= 3)' % worst)
    return worst


def main():
    which = sys.argv[1:] or SHEETS
    for name in which:
        globals()[name]()


if __name__ == '__main__':
    main()
