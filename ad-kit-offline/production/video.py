"""Picture for the Nearby spot: builds every frame and pipes it to ffmpeg.

Rules this file keeps (07-CLAIMS.md, 05-BRAND.md, 06-PROMPTS.md section A):
- Every pixel of app UI comes from assets/screenshots/, unaltered: only
  scaled, cropped, perspective-pinned onto black glass, never regraded.
- Crops keep out what the claims sheet forbids on screen: the in-app range
  estimate ("~30-100 m" / "~1-3 m") and the Sound-mode sender status line.
- Generated plates (inputs/plates/) are the world around the phones only.
- Type is Inter 600-800, left-aligned, lower third. Logo untouched but for one
  left-to-right sweep on the end card.
"""

import json
import os
import subprocess

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

import timeline as T

HERE = os.path.dirname(os.path.abspath(__file__))
KIT = os.path.dirname(HERE)
SHOTS_DIR = os.path.join(KIT, "assets", "screenshots")

NEARBY_GROUND = (np.array([6, 7, 12]) / 255.0, np.array([11, 14, 24]) / 255.0)  # #06070C -> #0B0E18
ENDCARD_BG = np.array([7, 8, 11]) / 255.0                                       # #07080B
ACCENT = (0, 122, 255)                                                           # #007AFF

FORMATS = {
    "tiktok": dict(
        W=1080, H=1920, aspect="916", margin=72, caption_size=44, caption_max=820,
        caption_bottom=1480, stmt_size=88, stmt_gap=26, stmt_single_line=False,
        logo_w=0.62, url_size=44, url_gap=64, insert="fullscreen",
    ),
    "youtube": dict(
        W=1920, H=1080, aspect="169", margin=96, caption_size=38, caption_max=520,
        caption_bottom=984, stmt_size=76, stmt_gap=22, stmt_single_line=False,
        logo_w=0.36, url_size=36, url_gap=48, insert="window",
    ),
}

SUPER = 1.25          # plate shots are composed at 1.25x output, then pushed in


# ------------------------------------------------------------------ utils

def ease_io(u):
    u = min(max(u, 0.0), 1.0)
    return 4 * u ** 3 if u < 0.5 else 1 - (-2 * u + 2) ** 3 / 2


def ease_out(u):
    u = min(max(u, 0.0), 1.0)
    return 1 - (1 - u) ** 3


def ramp(t, a, b):
    if b <= a:
        return 1.0 if t >= a else 0.0
    return min(max((t - a) / (b - a), 0.0), 1.0)


def to_f(img):
    return np.asarray(img.convert("RGB"), dtype=np.float32) / 255.0


def to_img(a):
    return Image.fromarray((np.clip(a, 0, 1) * 255 + 0.5).astype(np.uint8))


def homography(src, dst):
    A = []
    for (x, y), (u, v) in zip(src, dst):
        A.append([x, y, 1, 0, 0, 0, -u * x, -u * y, -u])
        A.append([0, 0, 0, x, y, 1, -v * x, -v * y, -v])
    _, _, vt = np.linalg.svd(np.array(A, dtype=np.float64))
    H = vt[-1].reshape(3, 3)
    return H / H[2, 2]


def rounded_mask(size, radius, ss=4):
    w, h = size
    m = Image.new("L", (w * ss, h * ss), 0)
    ImageDraw.Draw(m).rounded_rectangle([0, 0, w * ss - 1, h * ss - 1], radius * ss, fill=255)
    return m.resize((w, h), Image.LANCZOS)


# ------------------------------------------------------------------ inputs

def load_manifest():
    with open(os.path.join(HERE, "inputs", "manifest.json")) as f:
        return json.load(f)


def load_plate(name, aspect, size_hint):
    """The generated plate, or a labelled stand-in so the edit can be previewed."""
    p = os.path.join(HERE, "inputs", "plates", f"{name}_{aspect}.png")
    if os.path.exists(p):
        img = Image.open(p).convert("RGB")
        fixes = load_manifest().get("retouch", {}).get(f"{name}_{aspect}", [])
        if fixes:
            a = np.asarray(img, dtype=np.float32).copy()
            for fx in fixes:
                x0, y0, x1, y1 = fx["box"]
                top, bot = a[y0 - 1, x0:x1], a[y1, x0:x1]
                for k, y in enumerate(range(y0, y1)):
                    w = (k + 1) / (y1 - y0 + 1)
                    a[y, x0:x1] = top * (1 - w) + bot * w
            img = Image.fromarray(a.clip(0, 255).astype(np.uint8))
        return img, False
    w, h = size_hint
    y = np.linspace(0, 1, h)[:, None, None]
    g = (1 - y) * np.array([20, 28, 44]) / 255 + y * np.array([8, 10, 16]) / 255
    img = to_img(np.broadcast_to(g, (h, w, 3)).copy())
    quads = load_manifest()["screen_quads"].get(f"{name}_{aspect}", [])
    d = ImageDraw.Draw(img)
    for q in quads:
        d.polygon([tuple(p) for p in q], fill=(3, 3, 5))
    print(f"  [video] plate missing, using stand-in: {name}_{aspect}")
    return img, True


def screenshot(name):
    return Image.open(os.path.join(SHOTS_DIR, name)).convert("RGB")


# ------------------------------------------------------------------ plates

def grade_plate(a):
    """Toward the Nearby screen: blue-black shadows, cool highlights, no warmth."""
    lum = a.mean(axis=2, keepdims=True)
    a = a * np.array([0.95, 0.985, 1.03], dtype=np.float32)
    a = a + (1 - np.clip(lum * 4, 0, 1)) * (NEARBY_GROUND[0].astype(np.float32) - a) * 0.35
    a = np.clip(a, 0, 1)
    return (a - 0.5) * 1.06 + 0.5 - 0.012


def vignette(h, w, strength=0.22):
    y, x = np.mgrid[0:h, 0:w].astype(np.float32)
    r = np.sqrt(((x - w / 2) / (w / 2)) ** 2 + ((y - h / 2) / (h / 2)) ** 2) / np.sqrt(2)
    return (1 - strength * np.clip(r, 0, 1) ** 2)[..., None]


def pin_screen(canvas, shot_img, quad, lit=True):
    """Corner-pin a real screenshot into the black glass `quad` (canvas pixels).

    The glass includes a thin bezel, so the screen sits inset; the screenshot keeps
    its own aspect (any spare glass stays black, like the bezel). Corners are
    rounded like the S24's display. The UI pixels are only resampled."""
    q = np.array(quad, dtype=np.float64)
    wq = (np.linalg.norm(q[1] - q[0]) + np.linalg.norm(q[2] - q[3])) / 2
    hq = (np.linalg.norm(q[3] - q[0]) + np.linalg.norm(q[2] - q[1])) / 2
    iu, iv = 0.035, 0.022
    sw, sh = shot_img.size
    aspect = sw / sh
    aw, ah = (1 - 2 * iu) * wq, (1 - 2 * iv) * hq
    if aw / ah > aspect:
        uw = aspect * ah / wq
        u0, u1, v0, v1 = 0.5 - uw / 2, 0.5 + uw / 2, iv, 1 - iv
    else:
        vh = aw / aspect / hq
        u0, u1, v0, v1 = iu, 1 - iu, 0.5 - vh / 2, 0.5 + vh / 2

    target_w = max(int(wq * (u1 - u0) * 1.25), 64)
    small = shot_img.resize((target_w, int(target_w / aspect)), Image.LANCZOS)
    radius = int(small.size[0] * 0.085)
    rgba = small.convert("RGBA")
    rgba.putalpha(rounded_mask(small.size, radius))
    sw2, sh2 = small.size

    Hq = homography([(0, 0), (1, 0), (1, 1), (0, 1)], q)
    A = np.array([[(u1 - u0) / sw2, 0, u0], [0, (v1 - v0) / sh2, v0], [0, 0, 1]])
    M = np.linalg.inv(Hq @ A)
    M /= M[2, 2]
    coeffs = M.flatten()[:8]
    warped = rgba.transform(canvas.size, Image.PERSPECTIVE, coeffs, Image.BICUBIC)

    out = canvas.convert("RGBA")
    if lit:
        # Faint light the screen throws on its surroundings (not UI: a blur of it).
        glow = warped.filter(ImageFilter.GaussianBlur(max(canvas.size) * 0.03))
        g = np.asarray(glow, dtype=np.float32) / 255.0
        base = np.asarray(out, dtype=np.float32) / 255.0
        base[..., :3] += g[..., :3] * g[..., 3:4] * 0.10
        out = Image.fromarray((np.clip(base, 0, 1) * 255).astype(np.uint8), "RGBA")
    out.alpha_composite(warped)

    # 4% glare from the key light (left), masked to the glass: the kit's 3-5%.
    gl = Image.new("L", canvas.size, 0)
    ImageDraw.Draw(gl).polygon([tuple(p) for p in q], fill=255)
    gm = np.asarray(gl, dtype=np.float32)[..., None] / 255.0
    xs = np.linspace(0, 1, canvas.size[0], dtype=np.float32)[None, :, None]
    xq0, xq1 = q[:, 0].min() / canvas.size[0], q[:, 0].max() / canvas.size[0]
    grad = np.clip(1 - (xs - xq0) / max(xq1 - xq0, 1e-3), 0, 1) * 0.04
    o = np.asarray(out, dtype=np.float32)[..., :3] / 255.0
    o = o + (1 - o) * grad * gm
    return Image.fromarray((np.clip(o, 0, 1) * 255).astype(np.uint8))


def plate_master(name, fmt, screens):
    """Plate scaled to cover SUPER x output, graded, with screens pinned on."""
    W, H = fmt["W"], fmt["H"]
    MW, MH = int(W * SUPER), int(H * SUPER)
    key = f"{name}_{fmt['aspect']}"
    man = load_manifest()
    plate, _ = load_plate(name, fmt["aspect"], (752, 1344) if H > W else (1344, 752))
    pw, ph = plate.size
    fr = man.get("framing", {}).get(key, {})
    s = max(MW / pw, MH / ph) * fr.get("zoom", 1.0)
    rw, rh = int(round(pw * s)), int(round(ph * s))
    big = plate.resize((rw, rh), Image.LANCZOS)
    ox = int(min(max(fr.get("cx", 0.5) * rw - MW / 2, 0), rw - MW))
    oy = int(min(max(fr.get("cy", 0.5) * rh - MH / 2, 0), rh - MH))
    big = big.crop((ox, oy, ox + MW, oy + MH))
    big = big.filter(ImageFilter.UnsharpMask(radius=2, percent=40, threshold=2))
    graded = grade_plate(to_f(big)) * vignette(MH, MW)
    canvas = to_img(graded)
    quads = man["screen_quads"].get(key, [])
    for quad, shot in zip(quads, screens):
        if shot is None:
            continue
        mq = [((x * s) - ox, (y * s) - oy) for x, y in quad]
        canvas = pin_screen(canvas, shot, mq)
    return to_f(canvas)


def camera(master, W, H, scale, cx=0.5, cy=0.5):
    """Crop 1/scale of the master around (cx, cy) and resample to W x H."""
    img = master if isinstance(master, Image.Image) else to_img(master)
    MW, MH = img.size
    cw, ch = MW / scale, MH / scale
    x0 = min(max(cx * MW - cw / 2, 0), MW - cw)
    y0 = min(max(cy * MH - ch / 2, 0), MH - ch)
    return img.resize((W, H), Image.BICUBIC, box=(x0, y0, x0 + cw, y0 + ch))


# ------------------------------------------------------------------ inserts

def insert_master(fmt, shot_name):
    """The real screen, big: full-frame (9:16) or a window on the dark ground (16:9).

    Crop keeps rows 420-2340 of the 1080x2340 capture: below the status bar and
    the route chips' range line, down to the message field."""
    W, H = fmt["W"], fmt["H"]
    src = screenshot(shot_name).crop((0, 420, 1080, 2340))          # 1080 x 1920
    if fmt["insert"] == "fullscreen":
        m = src.resize((int(W * SUPER), int(H * SUPER)), Image.LANCZOS)
        return to_f(m)
    MW, MH = int(W * SUPER), int(H * SUPER)
    y = np.linspace(0, 1, MH, dtype=np.float32)[:, None, None]
    ground = (1 - y) * NEARBY_GROUND[0] + y * NEARBY_GROUND[1]
    canvas = to_img(np.broadcast_to(ground, (MH, MW, 3)).copy())
    wh = int(MH * 0.86)
    ww = int(wh * 1080 / 1920)
    win = src.resize((ww, wh), Image.LANCZOS).convert("RGBA")
    win.putalpha(rounded_mask((ww, wh), int(ww * 0.07)))
    cx = int(MW * 0.66)
    x0, y0 = cx - ww // 2, (MH - wh) // 2
    frame = Image.new("RGBA", (MW, MH), (0, 0, 0, 0))
    ImageDraw.Draw(frame).rounded_rectangle(
        [x0 - 3, y0 - 3, x0 + ww + 2, y0 + wh + 2], int(ww * 0.07) + 3, outline=(33, 38, 48, 255), width=3)
    canvas = canvas.convert("RGBA")
    canvas.alpha_composite(frame)
    canvas.alpha_composite(win, (x0, y0))
    return to_f(canvas)


# ------------------------------------------------------------------ ridge life

def fog_texture(h, w, seed=5):
    r = np.random.default_rng(seed)
    acc = np.zeros((h, w), np.float32)
    for octave, amp in ((6, 1.0), (12, 0.5), (24, 0.25)):
        g = r.standard_normal((octave, int(octave * w / h) + 2)).astype(np.float32)
        layer = np.asarray(Image.fromarray(g).resize((w, h), Image.BICUBIC), dtype=np.float32)
        acc += layer * amp
    return acc / np.abs(acc).max()


# ------------------------------------------------------------------ wave motif

def draw_wave(frame, t, intensity, alpha, fmt):
    """The Nearby screen's SonicWave, same formula: 28 bars, sin(phase + i*0.5),
    1.1 s period, height 16%..50% of the band, alpha 0.25 + 0.5*intensity."""
    W, H = fmt["W"], fmt["H"]
    bars = 28
    band_w = W * (0.80 if W < H else 0.56)
    gap = band_w / bars
    band_h = gap * 1.9
    x0 = (W - band_w) / 2
    mid = H * 0.5
    phase = 2 * np.pi * ((t / 1.1) % 1.0)
    layer = Image.new("RGBA", (W * 2, H * 2), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    for i in range(bars):
        s = np.sin(phase + i * 0.5)
        h = band_h * 0.16 + band_h * 0.34 * ((s + 1) / 2) * intensity
        x = x0 + i * gap + gap / 2
        a = (0.25 + 0.5 * intensity) * alpha
        hw = gap * 0.4 / 2
        d.rectangle([2 * (x - hw), 2 * (mid - h / 2), 2 * (x + hw), 2 * (mid + h / 2)], fill=ACCENT + (int(255 * a),))
    layer = layer.resize((W, H), Image.LANCZOS)
    lf = np.asarray(layer, dtype=np.float32) / 255.0
    return frame * (1 - lf[..., 3:4]) + lf[..., :3] * lf[..., 3:4]


# ------------------------------------------------------------------ type

def load_rgba(path):
    a = np.asarray(Image.open(path).convert("RGBA"), dtype=np.float32) / 255.0
    return a


def over(frame, rgba, x, y, alpha):
    if alpha <= 0:
        return frame
    H, W = frame.shape[:2]
    h, w = rgba.shape[:2]
    x, y = int(round(x)), int(round(y))
    xa, ya, xb, yb = max(x, 0), max(y, 0), min(x + w, W), min(y + h, H)
    if xa >= xb or ya >= yb:
        return frame
    src = rgba[ya - y: yb - y, xa - x: xb - x]
    a = src[..., 3:4] * alpha
    frame[ya:yb, xa:xb] = frame[ya:yb, xa:xb] * (1 - a) + src[..., :3] * a
    return frame


# ------------------------------------------------------------------ assets spec

def asset_spec(fmt, preview=False):
    items = []
    if preview:
        items.append(dict(id="preview", kind="text", text="PREVIEW · placeholder backdrops · no voiceover",
                          weight=600, size=int(fmt["caption_size"] * 0.7), tracking=0.02, color="#FFFFFF",
                          plate=0.6, padX=16, padY=10, radius=8))
    for i, (_, _, text) in enumerate(T.CAPTIONS):
        items.append(dict(id=f"cap{i}", kind="text", text=text, weight=600, size=fmt["caption_size"],
                          tracking=-0.02, color="#FFFFFF", plate=0.6, padX=int(fmt["caption_size"] * 0.5),
                          padY=int(fmt["caption_size"] * 0.32), radius=int(fmt["caption_size"] * 0.22),
                          wrap=True, maxWidth=fmt["caption_max"], lineHeight=1.25))
    for i, (_, _, text) in enumerate(T.STATEMENTS):
        # One line: "NO INTERNET · NO MOBILE DATA". Stacked, the separator goes.
        text = text.replace("\n", " ") if fmt["stmt_single_line"] else text.replace(" ·\n", "\n")
        items.append(dict(id=f"stmt{i}", kind="text", text=text, weight=800, size=fmt["stmt_size"],
                          tracking=-0.035, color="#FFFFFF", lineHeight=0.98, bleed=12))
    items.append(dict(id="logo", kind="logo", width=int(fmt["W"] * fmt["logo_w"]), bleed=0))
    items.append(dict(id="url", kind="text", text="allinechat.com", weight=600, size=fmt["url_size"],
                      tracking=-0.02, color="#9AA3B2"))
    return {"items": items}


# ------------------------------------------------------------------ render

class Spot:
    """Everything one format needs, built once; frame(t) draws any instant."""

    def __init__(self, fmt_name):
        self.name = fmt_name
        self.fmt = fmt = FORMATS[fmt_name]
        self.W, self.H = W, H = fmt["W"], fmt["H"]
        adir = os.path.join(HERE, "build", fmt_name)

        print(f"[video] {fmt_name}: building shot masters")
        s01 = screenshot("01-sound-listening.png")
        s02 = screenshot("02-sound-sending.png")
        s04 = screenshot("04-nearby-searching.png")
        m = {
            "ridge": plate_master("ridge", fmt, []),
            "basalt": plate_master("basalt", fmt, [s04, s04]),
            "insert_near": insert_master(fmt, "04-nearby-searching.png"),
            "hands_a": plate_master("hands", fmt, [s01, s01]),
            "hands_b": plate_master("hands", fmt, [s02, s01]),
        }
        self.ridge_f = m["ridge"]
        self.masters = {k: to_img(v) for k, v in m.items()}
        self.fog = fog_texture(int(H * SUPER), int(W * SUPER * 1.6))
        lum = self.ridge_f.mean(axis=2)
        self.fog_mask = (np.clip((lum - 0.18) / 0.4, 0, 1) * 0.045)[..., None] * np.array([0.9, 0.95, 1.0], np.float32)

        self.caps = [load_rgba(os.path.join(adir, f"cap{i}.png")) for i in range(len(T.CAPTIONS))]
        self.stmts = [load_rgba(os.path.join(adir, f"stmt{i}.png")) for i in range(len(T.STATEMENTS))]
        self.logo = load_rgba(os.path.join(adir, "logo.png"))
        self.url = load_rgba(os.path.join(adir, "url.png"))
        self.sizes = json.load(open(os.path.join(adir, "assets.sizes.json")))
        p = os.path.join(adir, "preview.png")
        self.preview = load_rgba(p) if "preview" in self.sizes and os.path.exists(p) else None

        rng = np.random.default_rng(1)
        self.grain = [rng.normal(0, 1, (H, W, 1)).astype(np.float32) for _ in range(8)]
        self.endbg = np.broadcast_to(ENDCARD_BG.astype(np.float32), (H, W, 3))
        # Where the camera drifts to, per shot (fractions of the master).
        self.aim = {
            "916": dict(ridge=(0.40, 0.30), basalt=(0.5, 0.45), insert=(0.5, 0.46), hands=(0.45, 0.64)),
            "169": dict(ridge=(0.68, 0.40), basalt=(0.35, 0.5), insert=(0.62, 0.5), hands=(0.62, 0.45)),
        }[fmt["aspect"]]

    def shot_at(self, t):
        for s in T.SHOTS:
            if s[1] <= t < s[2]:
                return s
        return T.SHOTS[-1]

    def endcard(self, te):
        W, H, fmt = self.W, self.H, self.fmt
        frame = self.endbg.copy()
        lg = self.logo.copy()
        lh, lw = lg.shape[:2]
        lx, ly = (W - lw) / 2, H * 0.44 - lh / 2
        if 0.4 <= te <= 1.6:
            # One highlight, left to right, once: soft white band at 35%,
            # 18% of the logo's width, masked to the letterforms (06-PROMPTS D).
            sw = 0.18 * lw
            c = -sw + ease_io((te - 0.4) / 1.2) * (lw + 2 * sw)
            xs = np.arange(lw, dtype=np.float32)
            band = np.clip(1 - np.abs(xs - c) / (sw / 2), 0, 1)
            band = (0.5 - 0.5 * np.cos(np.pi * band))[None, :, None] * 0.35
            lg[..., :3] = lg[..., :3] + (1 - lg[..., :3]) * band
        frame = over(frame, lg, lx, ly, ramp(te, 0.0, 0.4))
        url = self.url
        uy = ly + lh + fmt["url_gap"] - self.sizes["url"]["bleed"]
        return over(frame, url, (W - url.shape[1]) / 2, uy, ramp(te, 1.8, 2.2))

    def frame(self, t, fi=0):
        W, H, fmt, aim = self.W, self.H, self.fmt, self.aim
        sid, s0, s1 = self.shot_at(t)
        u = (t - s0) / (s1 - s0)
        grain = 0.0
        if sid == "ridge":
            fog = self.fog
            off = int((t * 22) % (fog.shape[1] - self.ridge_f.shape[1]))
            m = self.ridge_f + fog[:, off: off + self.ridge_f.shape[1], None] * self.fog_mask
            frame = to_f(camera(m, W, H, 1.0 + 0.09 * ease_out(u * 0.9), *aim["ridge"]))
            frame *= ramp(t, 0.0, 0.6)                                   # up from black
            grain = 0.022
        elif sid == "basalt":
            frame = to_f(camera(self.masters["basalt"], W, H, 1.0 + 0.06 * u, *aim["basalt"]))
            grain = 0.016
        elif sid == "insert_near":
            frame = to_f(camera(self.masters["insert_near"], W, H, 1.0 + 0.07 * ease_io(u), *aim["insert"]))
        elif sid == "hands":
            key = "hands_b" if t >= T.SOUND_SEND_AT else "hands_a"
            frame = to_f(camera(self.masters[key], W, H, 1.0 + 0.10 * u, *aim["hands"]))
            grain = 0.016
        else:
            frame = self.endcard(t - s0)

        # Wave transitions: dip to the Nearby ground, the wave swells as if a
        # message were in the air, then the next shot. Into the end card the
        # wave is gone before the logo appears (05-BRAND.md).
        for a, b in T.WAVE_TRANSITIONS:
            if not a <= t <= b:
                continue
            cut = next(s[1] for s in T.SHOTS if a < s[1] < b)
            if cut == T.SHOTS[-1][1]:
                dark = ramp(t, a, a + 0.35) if t < cut else 0.0
                wave_a = ramp(t, a + 0.05, a + 0.25) * (1 - ramp(t, cut - 0.2, cut - 0.02))
            else:
                dark = ramp(t, a, a + 0.4) * (1 - ramp(t, cut, b))
                wave_a = ramp(t, a + 0.1, a + 0.35) * (1 - ramp(t, cut, cut + 0.25))
            inten = 0.28 + 0.72 * ease_io(ramp(t, a + 0.25, cut - 0.1))
            frame = frame * (1 - dark * 0.94) + NEARBY_GROUND[0].astype(np.float32) * dark * 0.94
            if wave_a > 0:
                frame = draw_wave(frame, t, inten, wave_a, fmt)

        # Caption (the VO, verbatim) with the statement stacked above it.
        cap_top = fmt["caption_bottom"]
        for i, (a, b, _) in enumerate(T.CAPTIONS):
            if a <= t < b:
                c = self.caps[i]
                bl = self.sizes[f"cap{i}"]["bleed"]
                cap_top = fmt["caption_bottom"] - (c.shape[0] - 2 * bl)
                frame = over(frame, c, fmt["margin"] - bl, cap_top - bl, ramp(t, a, a + 0.18) * (1 - ramp(t, b - 0.18, b)))
        for i, (a, b, _) in enumerate(T.STATEMENTS):
            if a <= t < b:
                st = self.stmts[i]
                bl = self.sizes[f"stmt{i}"]["bleed"]
                k = ease_out(ramp(t, a, a + 0.35))
                y = cap_top - fmt["stmt_gap"] - (st.shape[0] - 2 * bl) + (1 - k) * 18
                frame = over(frame, st, fmt["margin"] - bl - 4, y - bl, k * (1 - ramp(t, b - 0.2, b)))

        if self.preview is not None:
            frame = over(frame, self.preview, fmt["margin"] - 8, 40, 1.0)
        if grain:
            frame = frame + self.grain[fi % len(self.grain)] * grain * (0.35 + 0.65 * (1 - frame.mean(2, keepdims=True)))
        return (np.clip(frame, 0, 1) * 255 + 0.5).astype(np.uint8)


VIDEO_KBPS = 7000   # two-pass target: ~26 MB per 30 s spot, inside YouTube/TikTok 1080p guidance


def encode_final(master, audio_path, out_path, ffmpeg="ffmpeg", remove_master=True, kbps=VIDEO_KBPS, size=None, tune=None):
    """Two-pass H.264 at `kbps` with AAC audio, from a near-lossless master.
    `size` ("WxH") downscales on the way, e.g. a 1080p cut from a 4K master."""
    vf = ["-vf", f"scale={size.replace('x', ':')}:flags=lanczos"] if size else []
    enc = vf + (["-tune", tune] if tune else []) + ["-c:v", "libx264", "-preset", "slow", "-b:v", f"{kbps}k", "-maxrate", f"{int(kbps * 1.5)}k",
           "-bufsize", f"{kbps * 2}k", "-pix_fmt", "yuv420p", "-profile:v", "high",
           "-color_primaries", "bt709", "-color_trc", "bt709", "-colorspace", "bt709"]
    log = out_path + ".2pass"
    base = [ffmpeg, "-y", "-loglevel", "error", "-i", master]
    subprocess.run(base + enc + ["-pass", "1", "-passlogfile", log, "-an", "-f", "mp4", os.devnull], check=True)
    subprocess.run(base + ["-i", audio_path] + enc + ["-pass", "2", "-passlogfile", log,
                   "-map", "0:v", "-map", "1:a", "-c:a", "aac", "-b:a", "256k", "-ar", "48000",
                   "-movflags", "+faststart", "-shortest", out_path], check=True)
    d = os.path.dirname(out_path) or "."
    for f in os.listdir(d):
        if f.startswith(os.path.basename(log)):
            os.remove(os.path.join(d, f))
    if remove_master and os.path.exists(master):
        os.remove(master)


def render(fmt_name, audio_path, out_path, ffmpeg="ffmpeg", preview_every=None):
    """Frames -> near-lossless master -> two-pass H.264 at VIDEO_KBPS.

    Film grain makes CRF sizes unpredictable (35 Mbps at CRF 16); two-pass
    from a clean master lands every spot at the same, shareable size."""
    spot = Spot(fmt_name)
    W, H = spot.W, spot.H
    master = out_path + ".master.mkv"
    cmd = [ffmpeg, "-y", "-loglevel", "error", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{W}x{H}",
           "-r", str(T.FPS), "-i", "-", "-c:v", "libx264", "-preset", "fast", "-crf", "10",
           "-pix_fmt", "yuv420p", master]
    proc = subprocess.Popen(cmd, stdin=subprocess.PIPE)
    nframes = int(round(T.DURATION * T.FPS))
    previews = {}
    for fi in range(nframes):
        out = spot.frame(fi / T.FPS, fi)
        proc.stdin.write(out.tobytes())
        if preview_every and fi % preview_every == 0:
            previews[fi] = out
        if fi % 150 == 0:
            print(f"  [video] {fmt_name} frame {fi}/{nframes}")
    proc.stdin.close()
    proc.wait()
    if proc.returncode:
        raise SystemExit(f"ffmpeg failed ({proc.returncode})")

    encode_final(master, audio_path, out_path, ffmpeg)
    return previews


def stills(fmt_name, times, out_dir):
    """Full-resolution PNGs of chosen instants, for review."""
    spot = Spot(fmt_name)
    os.makedirs(out_dir, exist_ok=True)
    paths = []
    for t in times:
        p = os.path.join(out_dir, f"{fmt_name}-{t:05.2f}.png")
        Image.fromarray(spot.frame(t, int(t * T.FPS))).save(p)
        paths.append(p)
    return paths
