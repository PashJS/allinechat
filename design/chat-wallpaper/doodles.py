"""The doodles for the Alline chat wallpaper, each drawn in a 100x100 box.

Each entry is an SVG fragment, outlined (fill none). class="f" fills a
shape with the line colour, for pupils, pips and seeds. The helpers draw the
repetitive detail: hatching clipped to a shape, rays, spirals, sprinkles.
BIG are the main doodles, MID fill the gaps between them, TINY fill the rest.
"""
import math, random

CLIPS = []  # <clipPath> elements the doodles refer to, for <defs>


def n(v):
    s = f'{v:.1f}'
    return s[:-2] if s.endswith('.0') else s


def pts(p):
    return 'L'.join(f'{n(x)} {n(y)}' for x, y in p)


def dots(p, r=1.8):
    return ''.join(f'<circle class="f" cx="{n(x)}" cy="{n(y)}" r="{r}"/>' for x, y in p)


def poly(p, close=True):
    return f'<path d="M{pts(p)}{"Z" if close else ""}"/>'


def hatch(cid, clip, step=5, angle=45):
    CLIPS.append(f'<clipPath id="{cid}"><path d="{clip}"/></clipPath>')
    a = math.radians(angle); dx, dy = math.cos(a), math.sin(a)
    d, o = '', -75.0
    while o <= 75:
        cx, cy = 50 - dy * o, 50 + dx * o
        d += f'M{n(cx - dx * 75)} {n(cy - dy * 75)}L{n(cx + dx * 75)} {n(cy + dy * 75)}'
        o += step
    return f'<g clip-path="url(#{cid})"><path d="{d}"/></g>'


def rays(cx, cy, k, r0, r1, a0=-90, r0b=None, r1b=None):
    d = ''
    for i in range(k):
        a = math.radians(a0 + 360 * i / k)
        p, q = (r0, r1) if i % 2 == 0 or r0b is None else (r0b, r1b)
        d += f'M{n(cx + p * math.cos(a))} {n(cy + p * math.sin(a))}L{n(cx + q * math.cos(a))} {n(cy + q * math.sin(a))}'
    return f'<path d="{d}"/>'


def star(cx, cy, ro, ri, k=5, a0=-90):
    return [(cx + (ro if i % 2 == 0 else ri) * math.cos(math.radians(a0 + 180 * i / k)),
             cy + (ro if i % 2 == 0 else ri) * math.sin(math.radians(a0 + 180 * i / k))) for i in range(2 * k)]


def arc(cx, cy, r, a0, a1):
    x0, y0 = cx + r * math.cos(math.radians(a0)), cy + r * math.sin(math.radians(a0))
    x1, y1 = cx + r * math.cos(math.radians(a1)), cy + r * math.sin(math.radians(a1))
    return f'M{n(x0)} {n(y0)}A{r} {r} 0 {1 if a1 - a0 > 180 else 0} 1 {n(x1)} {n(y1)}'


def spiral(cx, cy, r1, turns, a0=0, r0=1.5):
    k = int(turns * 30)
    p = [(cx + (r0 + (r1 - r0) * i / k) * math.cos(math.radians(a0) + i / k * turns * 2 * math.pi),
          cy + (r0 + (r1 - r0) * i / k) * math.sin(math.radians(a0) + i / k * turns * 2 * math.pi)) for i in range(k + 1)]
    return f'<path d="M{pts(p)}"/>'


def wavy(cx, cy, r, amp, waves, k=160):
    p = [(cx + (r + amp * math.sin(waves * t)) * math.cos(t), cy + (r + amp * math.sin(waves * t)) * math.sin(t))
         for t in (2 * math.pi * i / k for i in range(k))]
    return poly(p)


def heart(cx, cy, w):
    s = w / 34
    p = [(cx + 16 * s * math.sin(t) ** 3, cy - s * (13 * math.cos(t) - 5 * math.cos(2 * t) - 2 * math.cos(3 * t) - math.cos(4 * t)) - s)
         for t in (2 * math.pi * i / 64 for i in range(64))]
    return poly(p)


def sparkle(x, y, r):
    k = .2 * r
    return (f'<path d="M{n(x)} {n(y - r)}Q{n(x + k)} {n(y - k)} {n(x + r)} {n(y)}Q{n(x + k)} {n(y + k)} {n(x)} {n(y + r)}'
            f'Q{n(x - k)} {n(y + k)} {n(x - r)} {n(y)}Q{n(x - k)} {n(y - k)} {n(x)} {n(y - r)}Z"/>')


def drop(x, y, s=1.0):
    return (f'<path d="M{n(x)} {n(y)}c{n(-2.2 * s)} {n(3.2 * s)} {n(-3.6 * s)} {n(5 * s)} {n(-3.6 * s)} {n(6.6 * s)}'
            f'a{n(3.6 * s)} {n(3.6 * s)} 0 0 0 {n(7.2 * s)} 0c0 {n(-1.6 * s)} {n(-1.4 * s)} {n(-3.4 * s)} {n(-3.6 * s)} {n(-6.6 * s)}z"/>')


def dashed(p0, p1, p2, p3, k):
    """k dashes along a cubic Bezier."""
    def at(t):
        u = 1 - t
        return (u**3 * p0[0] + 3 * u * u * t * p1[0] + 3 * u * t * t * p2[0] + t**3 * p3[0],
                u**3 * p0[1] + 3 * u * u * t * p1[1] + 3 * u * t * t * p2[1] + t**3 * p3[1])
    d = ''
    for i in range(k):
        a, b = i / k, (i + .55) / k
        d += 'M' + pts([at(a + (b - a) * j / 4) for j in range(5)])
    return f'<path d="{d}"/>'


def cloud(x, y, w):
    s = w / 40  # a 40-wide cloud standing on (x, y)
    return (f'<path transform="translate({n(x)} {n(y)}) scale({s:.3f})" '
            'd="M6 0A6 6 0 0 1 5 -12A8 8 0 0 1 18 -18A10 10 0 0 1 35 -13A7 7 0 0 1 37 0Z"/>')


def scatter(seed, inside, count, mind, box=(0, 0, 100, 100)):
    rnd, out = random.Random(seed), []
    for _ in range(4000):
        if len(out) == count:
            break
        x, y = rnd.uniform(box[0], box[2]), rnd.uniform(box[1], box[3])
        if inside(x, y) and all(math.hypot(x - a, y - b) >= mind for a, b, _ in out):
            out.append((x, y, rnd.uniform(0, 180)))
    return out


def sprinkles(seed, inside, count, length=4.5, mind=7, box=(0, 0, 100, 100)):
    d = ''
    for x, y, a in scatter(seed, inside, count, mind, box):
        c, s = math.cos(math.radians(a)) * length / 2, math.sin(math.radians(a)) * length / 2
        d += f'M{n(x - c)} {n(y - s)}L{n(x + c)} {n(y + s)}'
    return f'<path d="{d}"/>'


def seeds(seed, inside, count, mind, rx=1.1, ry=2, box=(0, 0, 100, 100), aim=None):
    out = ''
    for x, y, a in scatter(seed, inside, count, mind, box):
        if aim:
            a = math.degrees(math.atan2(y - aim[1], x - aim[0])) - 90
        out += f'<ellipse class="f" cx="{n(x)}" cy="{n(y)}" rx="{rx}" ry="{ry}" transform="rotate({n(a)} {n(x)} {n(y)})"/>'
    return out


def in_circle(cx, cy, r):
    return lambda x, y: math.hypot(x - cx, y - cy) < r


BIG = {}

# --- animals ---------------------------------------------------------------
BIG['cat'] = (
    '<path d="M30 46Q28 30 34 24L36 8 48 18Q50 17.5 52 18L64 8 66 24Q72 30 70 46Q68 62 50 62Q32 62 30 46Z"/>'
    '<path d="M38.5 14l.8 7 5-2.8M61.5 14l-.8 7-5-2.8M46 21l1 5M50 20v6M54 21l-1 5"/>'
    '<ellipse cx="41" cy="38" rx="4.2" ry="5"/><ellipse cx="59" cy="38" rx="4.2" ry="5"/>'
    '<ellipse class="f" cx="41.6" cy="38.6" rx="1.5" ry="3"/><ellipse class="f" cx="59.6" cy="38.6" rx="1.5" ry="3"/>'
    '<path class="f" d="M47.5 45h5L50 48z"/><path d="M50 48v2q-3 4-6 1M50 50q3 4 6 1"/>'
    '<path d="M24 45l11 2M25 52l10-2M76 45l-11 2M75 52l-10-2"/>'
    '<path d="M37 59Q30 74 33 92H67Q70 74 63 59M42 92v-7M58 92v-7M45 65l2.5 3 2.5-3 2.5 3 2.5-3"/>'
    '<path d="M34.5 72l5 1M34 80h5M65.5 72l-5 1M66 80h-5"/>'
    '<path d="M67 89c10 2 18-2 17-12-.6-6-6-8-9-5M77 87.5l1.5 3.5M81.5 82l3.5 1.5"/>'
)
BIG['dog'] = (
    '<path d="M30 38Q30 18 50 18Q70 18 70 38V54Q70 74 50 74Q30 74 30 54Z"/>'
    '<path d="M33 26Q16 20 13 40Q11 56 22 62Q30 54 30 42M67 26Q84 20 87 40Q89 56 78 62Q70 54 70 42"/>'
    '<path d="M21 33q-4 9-2 19M79 33q4 9 2 19M53 33q9-7 14 3 2 9-6 10M37 33l6-2"/>'
    '<circle cx="42" cy="41" r="3.5"/><circle cx="58" cy="41" r="3.5"/>' + dots([(42.6, 41.6), (58.6, 41.6)], 1.7) +
    '<ellipse cx="50" cy="58" rx="12" ry="9"/><path class="f" d="M45 52q5-3 10 0-1 5-5 6-4-1-5-6z"/>'
    '<path d="M50 58v3q-4 4-8 1M50 61q4 4 8 1M47 64.5q3 7 6 0"/>'
    '<path d="M36 71q14 9 28 0M50 75.5V78"/><circle cx="50" cy="82.5" r="4.5"/>'
)
BIG['snail'] = (
    '<path d="M64 76V52a10 10 0 0 1 20 0v20q0 12-14 12H14q-6 0-6-4t6-4z"/>'
    '<circle cx="40" cy="52" r="24"/>' + spiral(40, 53, 19, 2.6, a0=200) +
    '<path d="M70 44l-4-12M78 44l4-12"/><circle cx="65" cy="28.5" r="3.2"/><circle cx="83" cy="28.5" r="3.2"/>' +
    dots([(65.6, 29), (83.6, 29)], 1.4) + '<path d="M70 58q4 4 8 0M17 88h6M27 90h4"/>' +
    dots([(80, 64)], 1.3)
)
BIG['fish'] = (
    '<path d="M12 50Q34 22 64 44L84 30V70L64 56Q34 78 12 50Z"/>'
    '<path d="M69 47l11-8M69 53l11 8M30 37q7 13 0 26M36 34.5Q44 20 55 38.5M42 64q5 9 11 5M12 50l4 1.5"/>'
    '<circle cx="22" cy="46" r="3.6"/>' + dots([(22.6, 46.4)], 1.6) +
    '<path d="M40 42a4 4 0 0 0 8 0 4 4 0 0 0 8 0M37 49a4 4 0 0 0 8 0 4 4 0 0 0 8 0 4 4 0 0 0 8 0M40 56a4 4 0 0 0 8 0 4 4 0 0 0 8 0"/>'
    '<circle cx="6" cy="34" r="2"/><circle cx="10" cy="25" r="3"/><circle cx="5" cy="16" r="1.8"/>'
)
BIG['whale'] = (
    '<path d="M10 58C10 38 30 30 50 32C68 34 76 46 79 54L90 42Q95 54 87 60Q94 68 91 74L79 64C70 78 48 82 30 77C16 73 10 67 10 58Z"/>'
    '<path d="M16 65Q42 78 74 64M25 70l1.5 3.5M33 72.5l1 4M41 74l.5 4M49 74.5v4M57 73.5l-.5 4M65 71l-1 4"/>' +
    dots([(27, 52)], 2.2) + '<path d="M14 58q5 4 11 2M33 57l2-2.5M36.5 58.5l2-2.5M52 58q4 9 12 8"/>'
    '<path d="M40 32q-1-9-7-13M40 32q1-9 7-13M40 32V18"/>' + dots([(31, 15), (49, 15), (40, 12.5)], 1.8)
)
BIG['octopus'] = (
    '<path d="M30 50C26 26 38 12 52 12S78 26 74 50q-10 6-16 4-8 4-16 0-6 2-12-4"/>'
    '<path d="M32 51C22 56 16 64 18 74 20 82 28 80 26 74M43 54.5C39 66 37 78 43 86 47 90 51 86 47 82'
    'M57 54.5C61 66 63 78 57 86 53 90 49 86 53 82M72 49C82 54 88 64 86 74 84 82 76 80 78 74"/>'
    '<circle cx="44" cy="34" r="4.5"/><circle cx="60" cy="34" r="4.5"/>' + dots([(45, 35), (61, 35)], 2) +
    '<path d="M48 43q4 4 8 0"/><circle cx="38" cy="22" r="2"/><circle cx="66" cy="23" r="3"/><circle cx="56" cy="17" r="1.6"/>' +
    dots([(20.5, 66), (19.5, 72.5), (40, 67), (40.5, 75), (60, 67), (59.5, 75), (83.5, 66), (84.5, 72.5)], 1.3)
)
BIG['chick'] = (
    '<path d="M60 33A26 26 0 1 1 38 32M38 32L49 9 60 33M38 32q11 4 22 1"/><circle cx="49" cy="5.5" r="3"/>' +
    dots([(45, 25), (53, 27), (49, 17)], 1.5) + dots([(59, 50)], 2.6) +
    '<path d="M73.7 52L83 55.5 73.8 59"/><circle cx="65" cy="60" r="3"/>'
    '<path d="M30 58q-6 12 6 16 8-2 6-14M33 64l4 2M34.5 69l4 1"/>'
    '<path d="M42 81v8M38 91l4-2.5 4 2.5M56 81v8M52 91l4-2.5 4 2.5"/>'
)
BIG['butterfly'] = (
    '<ellipse cx="50" cy="54" rx="3" ry="17"/><circle cx="50" cy="32" r="4"/>'
    '<path d="M48 29q-6-10-12-13M52 29q6-10 12-13M47.2 46h5.6M47 54h6M47.2 62h5.6"/>' + dots([(35.5, 15.5), (64.5, 15.5)], 2) +
    '<path d="M47 46C36 22 12 18 14 36 16 48 32 52 47 50M53 46C64 22 88 18 86 36 84 48 68 52 53 50"/>'
    '<path d="M47 56C34 58 20 68 26 79 32 87 44 77 48 66M53 56C66 58 80 68 74 79 68 87 56 77 52 66"/>'
    '<circle cx="28" cy="35" r="5.5"/><circle cx="72" cy="35" r="5.5"/>' + dots([(28, 35), (72, 35)], 2.2) +
    '<circle cx="35" cy="70" r="3.2"/><circle cx="65" cy="70" r="3.2"/>' +
    dots([(19, 30), (81, 30), (21, 41), (79, 41), (40, 44), (60, 44), (29, 78), (71, 78)], 1.3)
)
BIG['bee'] = (
    '<circle cx="22" cy="56" r="10"/><ellipse cx="52" cy="58" rx="20" ry="15"/>'
    '<path d="M44 45q-3 13 0 26M54 43.3q-3 14.7 0 29.4M63 45.6q-2 12.4 0 24.8M72 55.5l7 2.5-7 2.5"/>'
    '<path d="M44 44.3C36 26 50 18 54 30 56 36 52 42 48 43.4M55.5 43.6C57 28 71 24 71 36 71 42 64 44 59 45"/>' +
    dots([(19, 53)], 2.2) + '<path d="M16 60q4 3 8 0M19 46.5q-4-9-10-11M25 46.5q0-9 6-12"/>' + dots([(9, 35), (31, 34)], 1.8) +
    '<path d="M79 72l4 3M88 74.5l4-1M94 68l1-4.5"/>'
)

# --- food ------------------------------------------------------------------
BIG['burger'] = (
    '<path d="M16 46Q16 18 50 18Q84 18 84 46Z"/>'
    '<path d="M35 28.5l3-1.5M49 25l3.5 1M62 29l3 1.5M43 36h3.5M27 38l2-2.5M71 37.5l2 2.5M56 37l3-1.2M37 42.5l2.5 1M63 43l2.5-1"/>'
    '<path d="M14 51q4-4 8 0t8 0 8 0 8 0 8 0 8 0 8 0 8 0 8 0"/>'
    '<path d="M17 56h66l-7 7-6-6-10 9-8-8-12 8-6-7-9 6z"/>'
    '<rect x="16" y="66" width="68" height="11" rx="5.5"/><path d="M26 69l5 5M40 69l5 5M54 69l5 5M68 69l5 5"/>'
    '<path d="M16 80h68q0 10-10 10H26q-10 0-10-10z"/>'
)
BIG['coffee'] = (
    '<ellipse cx="46" cy="40" rx="26" ry="7"/>'
    '<path d="M20 40Q22 74 46 76Q70 74 72 40M71 48q14-2 13 10-1 10-16 10M8 76q38 16 76 0M18 85q28 8 56 0"/>' +
    heart(46, 40, 12) +
    '<path d="M23 54q23 6 46 0M26.5 64q19.5 6 39 0"/>' + dots([(30, 59.5), (38, 60.7), (46, 61), (54, 60.7), (62, 59.5)], 1.5) +
    '<path d="M36 29q-4-5 0-9t0-9M46 27q-4-5 0-9t0-9M56 29q-4-5 0-9t0-9"/>'
)
BIG['pizza'] = (
    '<path d="M50 92L14 28Q50 10 86 28Z"/><path d="M18.5 36Q50 19 81.5 36"/>'
    '<path d="M30 24l1.5 3M43 20.5l1 3M57 20.5l-1 3M70 24l-1.5 3"/>'
    '<circle cx="42" cy="47" r="7"/><circle cx="61" cy="56" r="6"/><circle cx="49" cy="72" r="5"/>' +
    dots([(40, 45), (44.5, 49.5), (59.5, 54.5), (62.5, 58), (48, 71.5)], 1.2) +
    '<circle cx="62" cy="40" r="3"/><circle cx="38" cy="62" r="2.6"/><circle cx="54" cy="61" r="1.6"/>'
    '<path d="M52 31q3-5 8-5-1 5-8 5zM53.5 29.5l4-2"/>'
)
BIG['icecream'] = (
    '<path d="M33 58L50 94 67 58"/>' +
    hatch('k-cone1', 'M35.8 64L50 94 64.2 64Z', 6, 60) + hatch('k-cone2', 'M35.8 64L50 94 64.2 64Z', 6, -60) +
    '<path d="M36 44C30 30 40 18 50 19C60 18 70 30 64 44M36 44q3.5 4 7 0t7 0 7 0 7 0"/>'
    '<path d="M36 44C28 42 24 52 30 58Q36 64 41 59Q44 68 48 59Q52 63 56 60Q60 70 63 59Q67 63 70 58C76 50 72 42 64 44"/>'
    '<circle cx="50" cy="14.5" r="4.5"/><path d="M51.5 10.2q2-6 8-7M40 31q1-5 5-6"/>'
    '<path d="M53 25.5l-2 3M49 33l3-1M57 33l2 2M41 37l2 2.5M51 39l3-.5M33 51l3 1M42 52l2-2.5M51 53l3 1M60 50l-2 2.5M67 52l-3 1"/>'
)
BIG['cupcake'] = (
    '<path d="M28 58L34 90H66L72 58M40.4 90L36.8 58M46.8 90L45.6 58M53.2 90L54.4 58M59.6 90L63.2 58"/>'
    '<path d="M24 58Q18 48 31 47Q28 36 41 36Q42 28 50 28Q58 28 59 36Q72 36 69 47Q82 48 76 58Z"/>'
    '<path d="M31 47q19 6 38 0M41 36q9 4 18 0"/>'
    '<rect x="47" y="13" width="6" height="15" rx="2"/><path d="M47 19.5l6-3M47 24.5l6-3M50 13v-2"/>'
    '<path d="M50 11c-3-2.5-3-6 0-9 3 3 3 6.5 0 9z"/>'
    '<path d="M30 53l3-2M40 54l2 2M50 53l3-1M60 54l2-2M69 52l-2-2M36 42l3 1M46 43l2-2M57 42l2 1.5M64 41l-2.5-1"/>'
)
BIG['donut'] = (
    '<circle cx="50" cy="50" r="37"/><circle cx="50" cy="50" r="10"/><circle cx="50" cy="50" r="15"/>' +
    wavy(50, 50, 29, 3, 9) +
    sprinkles(3, lambda x, y: 19 < math.hypot(x - 50, y - 50) < 24.5, 16)
)
BIG['watermelon'] = (
    '<path d="M10 36H58a6 6 0 0 0 12 0H90a40 40 0 0 1-80 0z"/>'
    '<path d="M14 36a36 36 0 0 0 72 0M19 36a31 31 0 0 0 62 0"/>' +
    seeds(5, lambda x, y: y > 41 and math.hypot(x - 50, y - 36) < 25 and math.hypot(x - 64, y - 36) > 10, 9, 8.5, aim=(50, 36))
)
BIG['avocado'] = (
    '<path d="M50 8c14 0 18 18 22 34 6 22-4 48-22 48S22 64 28 42C32 26 36 8 50 8z"/>'
    '<path d="M50 15c10 0 13.5 14 17 29 4.5 18-3 39-17 39S28.5 62 33 44C36.5 29 40 15 50 15z"/>'
    '<circle cx="50" cy="62" r="12"/><path d="M41.5 57q1.5-4 5-5.5M47 66.5q3 2.5 6 0"/>' + dots([(46, 61.5), (54, 61.5)], 1.4)
)
BIG['sushi'] = (
    '<path d="M14 66q0-10 10-10h52q10 0 10 10v6q0 8-8 8H22q-8 0-8-8z"/>'
    '<path d="M10 56C14 36 40 30 64 34S94 46 90 58C70 52 34 50 10 56Z"/>'
    '<path d="M24 47.5q3 3 2 6M37 40.5q4 5 2 10.5M51 37q4 6 2 12.5M65 37q4 6 2 12M78 41q3 5 1 9"/>' +
    ''.join(f'<ellipse cx="{x}" cy="{y}" rx="3" ry="1.5" transform="rotate({a} {x} {y})"/>'
            for x, y, a in ((22, 66, 20), (32, 72, -15), (44, 64, 10), (55, 72, 25), (66, 64, -20), (77, 70, 15), (38, 64, -30), (60, 64, 35)))
)
BIG['cherries'] = (
    '<circle cx="33" cy="70" r="14"/><circle cx="66" cy="73" r="13"/>'
    '<path d="M33 56Q38 32 56 16M66 60Q63 36 56 16M56 16q14-10 28-2-14 9-28 2zM60 15.5q11-2.5 20-1"/>'
    '<path d="M25 63q2-5 7-6M59 67q2-5 6-6"/>'
)
BIG['strawberry'] = (
    '<path d="M50 92C30 84 16 60 20 44 24 30 40 30 50 34 60 30 76 30 80 44 84 60 70 84 50 92Z"/>'
    '<path d="M28 38l10-3-4-8 10 3 6-8 6 8 10-3-4 8 10 3-12 4-10-3-10 3z"/><path d="M50 22v-8q1-4 5-5"/>' +
    seeds(8, lambda x, y: y > 47 and (y < 86) and abs(x - 50) < (30 - max(0, y - 58) * .8), 14, 8.5, 1, 1.8)
)
BIG['popsicle'] = (
    '<path d="M30 70V28A20 20 0 0 1 60 10.7a6 6 0 0 0 5 7 6 6 0 0 0 4.3 5.1A20 20 0 0 1 70 28V70Z"/>'
    '<path d="M44 70v16a6 6 0 0 0 12 0V70M30 42q20 8 40 0M30 56q20 8 40 0M66 70v5a3 3 0 0 1-6 0v-5M36 22v12"/>' +
    dots([(42, 28), (56, 26), (49, 34), (62, 33)], 1.4)
)
BIG['soda'] = (
    '<path d="M27 36L32 90H68L73 36"/><rect x="22" y="29" width="56" height="7" rx="3"/><path d="M33 29q17-10 34 0"/>'
    '<path d="M48.5 24.5L52.5 6H70M53.5 25.5L57 10H70M70 6v4M50.5 17l4.5 1M52 11l4.5 1"/>'
    '<path d="M28.9 56h42.2M30.3 72h39.4"/>' + heart(50, 64, 10) +
    '<circle cx="40" cy="46" r="2"/><circle cx="58" cy="44" r="1.6"/><circle cx="38" cy="82" r="1.6"/><circle cx="61" cy="80" r="2.2"/>'
)

# --- things ------------------------------------------------------------------
BIG['rocket'] = (
    '<path d="M50 6C64 18 68 40 64 66H36C32 40 36 18 50 6Z"/><path d="M40.5 22Q50 17 59.5 22M36.5 58h27"/>'
    '<circle cx="50" cy="38" r="9"/><circle cx="50" cy="38" r="5.5"/><path d="M46.5 35q1.5-2 4-2.2"/>' +
    dots([(40, 48), (60, 48), (39.5, 53), (60.5, 53)], 1.3) +
    '<path d="M34 48L20 68l2 9 14-11M66 48L80 68l-2 9-14-11M25 68l8-7M75 68l-8-7"/>'
    '<path d="M40 66h20l-3 5H43zM43.5 71q6.5 26 13 0M47.5 71q2.5 12 5 0M28 84l-4 6M72 84l4 6"/>'
)
BIG['camera'] = (
    '<rect x="10" y="30" width="80" height="52" rx="8"/><path d="M33 30l5-9h24l5 9"/>'
    '<rect x="15" y="24" width="10" height="6" rx="2"/><rect x="71" y="35" width="12" height="8" rx="2"/>'
    '<circle cx="50" cy="56" r="18"/><circle cx="50" cy="56" r="13"/><circle cx="50" cy="56" r="6.5"/>'
    '<path d="M43.5 50.5q3-3.5 7.5-3.8M10 46h24M66 46h24M10 70h27M63 70h27'
    + ''.join(f'M{x} 49v18' for x in (14, 18.5, 23, 27.5, 72.5, 77, 81.5, 86)) + '"/>' + dots([(54, 59.5)], 1.4)
)
BIG['gamepad'] = (
    '<path d="M26 30h48c14 0 22 12 22 30 0 16-12 22-20 12l-8-10H32l-8 10c-8 10-20 4-20-12 0-18 8-30 22-30z"/>'
    '<path d="M19 46h6v-6h6v6h6v6h-6v6h-6v-6h-6z"/>'
    '<circle cx="72" cy="41" r="3.6"/><circle cx="80" cy="49" r="3.6"/><circle cx="64" cy="49" r="3.6"/><circle cx="72" cy="57" r="3.6"/>' +
    dots([(72, 41), (72, 57)], 1.2) + '<path d="M78.6 47.6l2.8 2.8M81.4 47.6l-2.8 2.8M62.6 47.6l2.8 2.8M65.4 47.6l-2.8 2.8"/>'
    '<rect x="42" y="40" width="7" height="3.5" rx="1.75"/><rect x="51" y="40" width="7" height="3.5" rx="1.75"/>'
    '<circle cx="42" cy="55.5" r="4.5"/><circle cx="58" cy="55.5" r="4.5"/>' + dots([(42, 55.5), (58, 55.5)], 1.5) +
    '<path d="M30 30q-2-5-10-4M70 30q2-5 10-4"/>'
)
BIG['headphones'] = (
    '<path d="M16 56v-6a34 34 0 0 1 68 0v6M23 56v-6a27 27 0 0 1 54 0v6"/>'
    '<path d="M50 21.5v-4M64.3 25.3l2-3.4M35.7 25.3l-2-3.4M74.7 35.8l3.4-2M25.3 35.8l-3.4-2"/>'
    '<rect x="9" y="56" width="16" height="28" rx="7"/><rect x="75" y="56" width="16" height="28" rx="7"/>'
    '<path d="M25 59q6 11 0 22M75 59q-6 11 0 22M14 63v14M19 63v14M81 63v14M86 63v14M83 84q2 8-5 9-5 1-7-4"/>'
)
BIG['phone'] = (
    '<rect x="28" y="8" width="44" height="84" rx="8"/><rect x="32" y="16" width="36" height="64" rx="3"/>'
    '<path d="M45 12h10M44 86h12M74.5 26v10M25.5 30v6M25.5 40v6"/>'
    '<rect x="35" y="21" width="20" height="8" rx="4"/><rect x="45" y="33" width="20" height="8" rx="4"/>'
    '<rect x="35" y="45" width="24" height="8" rx="4"/><rect x="50" y="57" width="15" height="8" rx="4"/>' +
    dots([(54, 61), (57.5, 61), (61, 61)], 1.2) + '<rect x="35" y="70" width="23" height="6" rx="3"/><circle cx="62.5" cy="73" r="3"/>'
)
BIG['laptop'] = (
    '<rect x="18" y="18" width="64" height="46" rx="4"/><rect x="23" y="23" width="54" height="36" rx="2"/>'
    '<path d="M28 30h10M42 30h8M32 36h16M52 36h8M32 42h12M48 42h4M28 48h18M50 48h6M28 54h8"/>' +
    dots([(50, 20.5)], .9) + '<path d="M8 68h84l-6 12H14zM42 74h16"/>' + sparkle(86, 12, 5)
)
BIG['mic'] = (
    '<rect x="36" y="8" width="28" height="36" rx="14"/>' +
    hatch('k-mic1', 'M36 34V22a14 14 0 0 1 28 0v12z', 4.6, 45) + hatch('k-mic2', 'M36 34V22a14 14 0 0 1 28 0v12z', 4.6, -45) +
    '<path d="M36 34h28M36.6 39h26.8M28 32v10a22 22 0 0 0 44 0V32M50 64v20"/><rect x="34" y="84" width="32" height="6" rx="3"/>'
    '<path d="M16 26q-5 7 0 14M10 22q-8 11 0 22M84 26q5 7 0 14M90 22q8 11 0 22"/>'
)
BIG['clock'] = (
    '<circle cx="50" cy="54" r="28"/><circle cx="50" cy="54" r="23"/>' + rays(50, 54, 12, 17, 20.5, r0b=19, r1b=20.5) +
    '<path d="M50 54V40M50 54l9 6"/>' + dots([(50, 54)], 2.2) +
    '<path d="M21 39A12 12 0 0 1 37 23ZM79 39A12 12 0 0 0 63 23ZM50 26v-6M44 20h12M32 76l-6 10M68 76l6 10"/>'
    '<path d="M12 30l-5-2M10 40H4M88 30l5-2M90 40h6"/>'
)
BIG['book'] = (
    '<path d="M50 30C40 22 22 22 12 26V80C22 76 40 76 50 84 60 76 78 76 88 80V26C78 22 60 22 50 30ZM50 30V84"/>'
    '<path d="M18 36q13-4 26 0M18 44q13-4 26 0M18 52q13-4 26 0M18 60q13-4 26 0M18 68q8-3 16 0'
    'M56 36q8-3 15 0M56 44q13-4 26 0M56 52q13-4 26 0M56 60q13-4 26 0M56 68q8-3 16 0"/>'
    '<path d="M74 24.5V39l3.5-3.5L81 39V24.5"/>' + sparkle(16, 12, 5) + sparkle(30, 8, 3)
)
BIG['pencil'] = (
    '<path d="M24 42H72L90 50 72 58H24M24 50H72M72 42q-3 8 0 16"/><rect x="8" y="42" width="10" height="16" rx="3"/>'
    '<path d="M18 42h6v16h-6M21 42v16"/><path class="f" d="M83.5 47l6.5 3-6.5 3q-1-3 0-6z"/>'
    '<path d="M30 74q6-6 12 0t12 0 12 0 12 0"/>'
)
BIG['bulb'] = (
    '<path d="M38 64Q24 54 24 38a26 26 0 0 1 52 0q0 16-14 26z"/>'
    '<rect x="38" y="64" width="24" height="16" rx="3"/><path d="M38 69.5h24M38 74.5h24M45 80q5 6 10 0"/>'
    '<path d="M44 64V52l-4-6M56 64V52l4-6M40 46q2.5-4 5 0t5 0 5 0 5 0M33 33q2-8 10-12"/>'
    '<path d="M50 3v5M22 11l4 4.5M78 11l-4 4.5M7 36h6M87 36h6"/>'
)
BIG['lock'] = (
    '<rect x="22" y="44" width="56" height="44" rx="8"/><path d="M32 44V30a18 18 0 0 1 36 0v14M39 44V30a11 11 0 0 1 22 0v14"/>'
    '<circle cx="50" cy="62" r="5.5"/><path d="M47.6 67L45.5 77h9l-2.1-10M29 57v14"/>' +
    dots([(28.5, 50.5), (71.5, 50.5), (28.5, 81.5), (71.5, 81.5)], 1.6) + sparkle(84, 22, 5)
)
BIG['key'] = (
    '<circle cx="28" cy="50" r="17"/><circle cx="28" cy="41.5" r="4"/><circle cx="36.5" cy="50" r="4"/>'
    '<circle cx="28" cy="58.5" r="4"/><circle cx="19.5" cy="50" r="4"/>' + dots([(28, 50)], 1.8) +
    '<path d="M45 47H90v6H45M51 43v14M56 43v14M84 53v10h-5v-6h-4v8h-5V53"/>'
)
BIG['dice'] = (
    '<rect x="8" y="22" width="38" height="38" rx="7"/>' + dots([(17, 31), (37, 31), (27, 41), (17, 51), (37, 51)], 3) +
    '<g transform="rotate(18 70 64)"><rect x="52" y="46" width="34" height="34" rx="6"/>' +
    dots([(60, 54), (69, 63), (78, 72)], 3) + '</g><path d="M12 72l7 4M8 80l6 3"/>'
)
BIG['sneaker'] = (
    '<path d="M6 70H92q2 8-6 10H12q-6 0-6-6z"/>'
    '<path d="M8 70V44q0-6 6-6h8q4 0 6 4 4 8 12 8 6 0 8-6l4-14q1-3 4-2l6 2q3 1 2 4l-3 10q14 10 26 15 6 3 5 11"/>'
    '<path d="M50 48l12-4M52 53l13-4M55 58l12-3M18 64q14-14 34-8M22 68q14-10 32-6M74 70q2-9 14-12M8 56q8 2 10 14'
    + ''.join(f'M{x} 75h5' for x in range(14, 84, 10)) + '"/>'
)
BIG['glasses'] = (
    '<path d="M10 40h80M16 40c0 18 4 24 15 24s15-6 15-24M54 40c0 18 4 24 15 24s15-6 15-24M46 44q4-3 8 0M10 40l-3-9M90 40l3-9"/>'
    '<path d="M22 46l8 8M26 44l10 10M60 46l8 8M64 44l10 10"/>'
)
BIG['guitar'] = (
    '<path d="M46 47H42C34 47 32 59 38 63 26 65 28 92 50 92S74 65 62 63C68 59 66 47 58 47H54M46 47V15h8v32"/>'
    '<path d="M45 15l-2-9h14l-2 9zM43 8.5h-4M43.5 12h-4M57 8.5h4M56.5 12h4M46 21h8M46 27h8M46 33h8M46 39h8"/>'
    '<circle cx="50" cy="67" r="6"/><path d="M48.6 15V80M51.4 15V80"/><rect x="42" y="79" width="16" height="4" rx="1.5"/>'
)
BIG['vinyl'] = (
    '<circle cx="50" cy="50" r="40"/><circle cx="50" cy="50" r="13"/><circle cx="50" cy="50" r="2.5"/>'
    '<path d="' + arc(50, 50, 34, -80, 20) + arc(50, 50, 34, 120, 200) + arc(50, 50, 28, 200, 300) + arc(50, 50, 28, 30, 100)
    + arc(50, 50, 21, -30, 60) + arc(50, 50, 21, 150, 240) + 'M44.5 43.5h11M44.5 56.5h11"/>'
)
BIG['gift'] = (
    '<rect x="18" y="44" width="64" height="44" rx="4"/><rect x="14" y="34" width="72" height="11" rx="3"/>'
    '<path d="M45 34v54M55 34v54M47 30c-6-12-22-14-21-5 1 6 12 6 21 5zM53 30c6-12 22-14 21-5-1 6-12 6-21 5zM31 28q4-3 9-2M69 28q-4-3-9-2"/>'
    '<rect x="46" y="28" width="8" height="6" rx="2"/>' +
    dots([(26, 53), (36, 61), (26, 70), (36, 79), (64, 53), (74, 61), (64, 70), (74, 79)], 2.2)
)
BIG['balloons'] = (
    '<path d="M36 10c11 0 19 9 19 20 0 13-11 23-19 25-8-2-19-12-19-25 0-11 8-20 19-20zM33.5 55h5L36 59z"/>'
    '<path d="M72 28c8 0 14 7 14 15 0 10-8 17-14 19-6-2-14-9-14-19 0-8 6-15 14-15zM69.5 62h5L72 66z"/>'
    '<path d="M36 59q-6 8 2 14t6 19M72 66q2 10-10 16t-18 10M44 92l-4 3M44 92l4 3M25 22q3-6 9-7M64 35q2-4 6-5"/>' +
    heart(36, 34, 13) + '<path d="M59 46q13 5 26 0M60.5 51q11.5 5 23 0"/>'
)
BIG['plane'] = (
    '<path d="M10 50L90 16 70 80 50 62ZM50 62L90 16M50 62l-4 20 10-12"/>' +
    dashed((44, 72), (24, 96), (2, 76), (16, 60), 7) + sparkle(80, 88, 4) + sparkle(22, 20, 3)
)
BIG['envelope'] = (
    '<rect x="10" y="28" width="80" height="54" rx="6"/><path d="M13 32L39 50M87 32L61 50M13 79l25-20M87 79L62 59"/>' +
    heart(50, 54, 22) + heart(76, 17, 9) + heart(88, 8, 6)
)
BIG['chat'] = (
    '<path d="M14 24h46a8 8 0 0 1 8 8v22a8 8 0 0 1-8 8H34l-12 10V62h-8a8 8 0 0 1-8-8V32a8 8 0 0 1 8-8z"/>' +
    dots([(25, 43), (37, 43), (49, 43)], 3.2) +
    '<path d="M58 68h26a6 6 0 0 1 6 6v10a6 6 0 0 1-6 6h-3v6l-8-6H58a6 6 0 0 1-6-6V74a6 6 0 0 1 6-6z"/>' + heart(71, 79, 11)
)
BIG['bubble'] = (
    '<path d="M50 14c22 0 38 13 38 30S72 74 50 74c-5 0-10-1-14-2L18 84l5-14C15 64 12 56 12 44c0-17 16-30 38-30z"/>' +
    dots([(40, 39), (60, 39)], 2.6) + '<path d="M39 50q11 11 22 0M27 48l5-2M68 46l5 2"/>' + sparkle(88, 12, 5)
)

# --- sky, nature ---------------------------------------------------------------
BIG['saturn'] = (
    '<circle cx="50" cy="50" r="20"/><path d="M31.7 42q18.3 6 36.6 0M30.2 53q19.8 6 39.6 0"/>'
    '<path d="M33 58C14 70 22 78 52 66S100 36 82 32c-3-1-7 0-12 2"/>'
    '<circle cx="57" cy="38" r="2.4"/><circle cx="42" cy="60" r="1.8"/><circle cx="15" cy="22" r="4.5"/><circle cx="86" cy="80" r="3"/>' +
    sparkle(82, 14, 5) + sparkle(16, 84, 4)
)
BIG['moon'] = (
    '<path d="M60 12a38 38 0 1 0 28 62A30 30 0 1 1 60 12z"/><path d="M22 46q4 4 8 0M30 62q5 4 10 0"/>'
    '<circle cx="21" cy="55" r="2.5"/><path d="M70 30h6l-6 6h6M80 18h4.5L80 22.5h4.5"/>' + sparkle(80, 50, 4)
)
BIG['sun'] = (
    '<circle cx="50" cy="50" r="18"/>' + poly(star(50, 50, 32, 23, 14)) +
    dots([(43.5, 46), (56.5, 46)], 2) + '<path d="M42 54q8 7 16 0"/><circle cx="38" cy="53.5" r="2.5"/><circle cx="62" cy="53.5" r="2.5"/>'
)
BIG['rainbow'] = (
    '<path d="' + arc(50, 70, 36, 188, 352) + arc(50, 70, 28, 193, 347) + arc(50, 70, 20, 200, 340) + '"/>' +
    cloud(4, 86, 34) + cloud(62, 86, 34) + sparkle(50, 20, 4) + sparkle(84, 34, 3)
)
BIG['cloud'] = (
    cloud(10, 60, 80) + '<path d="M32 44q2-6 8-8"/>' + drop(22, 68) + drop(34, 77) + drop(66, 77) + drop(78, 68) +
    '<path d="M52 62l-6 11h7l-5 11"/>'
)
BIG['umbrella'] = (
    '<path d="M12 52a38 38 0 0 1 76 0q-6.33-6-12.67 0-6.33-6-12.66 0-6.34-6-12.67 0-6.33-6-12.67 0-6.33-6-12.66 0-6.34-6-12.67 0z"/>'
    '<path d="M50 14Q32 24 24.7 52M50 14Q42 26 37.3 52M50 14V52M50 14Q58 26 62.7 52M50 14Q68 24 75.3 52M50 52v30a6 6 0 0 1-12 0M50 14V9"/>' +
    drop(12, 62) + drop(86, 60) + drop(22, 80) + drop(70, 76)
)
BIG['cactus'] = (
    '<path d="M42 66V30a8 8 0 0 1 16 0v36M50 26v40M42 56H34a8 8 0 0 1-8-8V40a4 4 0 0 1 8 0v8h8M58 50h8a6 6 0 0 0 6-6V32a4 4 0 0 0-8 0v10h-6"/>'
    '<path d="M43.5 34l-3-1.2M56.5 38l3-1.2M43.5 46l-3-1.2M56.5 56l3-1.2M43.5 60l-3-1.2M27.5 44h-3M70.5 38h3M30 37.5l-1.5-2.5M68 29.5l1.5-2.5"/>'
    '<circle cx="50" cy="17" r="2.6"/><path d="M50 14.4q-3-5 0-7.5 3 2.5 0 7.5M47.4 17q-5.5-1.5-6.5 1.5 2 3 6.5-1.5M52.6 17q5.5-1.5 6.5 1.5-2 3-6.5-1.5"/>'
    '<rect x="28" y="66" width="44" height="8" rx="2"/><path d="M32 74h36l-4 18H36zM36 82l4-4 4 4 4-4 4 4 4-4 4 4 4-4"/>'
)
BIG['mushroom'] = (
    '<path d="M14 54C14 30 30 16 50 16S86 30 86 54q-36 10-72 0Z"/><path d="M30 57.5l3 2.5M70 57.5l-3 2.5M38 60q-4 18 2 32M60 92q6-14 2-32"/>'
    '<circle cx="34" cy="32" r="5"/><circle cx="56" cy="25" r="4"/><circle cx="70" cy="40" r="5.5"/><circle cx="47" cy="44" r="3.5"/><circle cx="25" cy="46" r="3"/>' +
    dots([(46, 72), (54, 80)], 1.5) + '<path d="M26 92h48M28 92l2-5 2 5M68 92l2-5 2 5"/>'
)
BIG['leaf'] = (
    '<path d="M50 92V56M50 56C22 54 10 30 26 16 34 9 44 12 50 20 56 12 66 9 74 16 90 30 78 54 50 56Z"/>'
    '<path d="M50 20V56M50 30l-13-9M50 38l-18-7M50 46l-17-2M50 30l13-9M50 38l18-7M50 46l17-2"/>'
    '<path d="M50 80q-12-8-20-2 8 8 20 2M50 72q10-8 18-3-7 7-18 3"/>'
)
BIG['flower'] = (
    '<circle cx="50" cy="34" r="8"/>' + dots([(47, 32), (53, 33), (49, 37)], 1.1) +
    ''.join(f'<ellipse cx="{n(50 + 16 * math.cos(math.radians(a)))}" cy="{n(34 + 16 * math.sin(math.radians(a)))}" rx="8" ry="5.5" '
            f'transform="rotate({a} {n(50 + 16 * math.cos(math.radians(a)))} {n(34 + 16 * math.sin(math.radians(a)))})"/>' for a in range(-90, 270, 60)) +
    '<path d="M50 56v36M50 80q-14-10-22-2 9 9 22 2M50 72q12-10 20-4-8 8-20 4"/>'
)
BIG['airballoon'] = (
    '<path d="M50 8C70 8 82 22 82 38 82 54 64 64 58 74H42C36 64 18 54 18 38 18 22 30 8 50 8ZM50 8V74M50 8C38 18 36 56 44 74M50 8C62 18 64 56 56 74"/>'
    '<path d="M18.5 42q31.5 9 63 0M21.5 51q28.5 8 57 0M43 74l2 8M57 74l-2 8"/>'
    '<rect x="41" y="82" width="18" height="11" rx="2"/><path d="M41 87.5h18M47 82v11M53 82v11"/>'
)
BIG['house'] = (
    '<path d="M14 52L50 18 86 52M22 44.5V88H78V44.5M64 31.2V18h8v20.8M44 88V70a6 6 0 0 1 12 0v18"/>' +
    '<circle cx="70" cy="11.5" r="2.5"/><circle cx="75" cy="5" r="3.2"/>' + dots([(53, 79)], 1.3) +
    '<rect x="28" y="56" width="12" height="12" rx="1"/><rect x="60" y="56" width="12" height="12" rx="1"/>'
    '<path d="M34 56v12M28 62h12M66 56v12M60 62h12M50 33.5v9M45.5 38h9M8 88h84M14 88l2-5 2 5M82 88l2-5 2 5"/><circle cx="50" cy="38" r="4.5"/>'
)
BIG['sailboat'] = (
    '<path d="M14 66h72l-10 16H24zM50 66V10M50 10l10 3-10 3M53 16L82 60H53zM47 22L22 60H47zM53 38h14.5M53 50h22"/>'
    '<circle cx="36" cy="74" r="2.4"/><circle cx="50" cy="74" r="2.4"/><circle cx="64" cy="74" r="2.4"/>'
    '<path d="M6 90q7-5 14 0t14 0 14 0 14 0 14 0 14 0M74 20q3-3 6 0 3-3 6 0"/>'
)
BIG['lighthouse'] = (
    '<path d="M37 90L42 36H58L63 90M41.1 46H58.9M40.1 56H59.9M39.2 66H60.8M38.3 76H61.7"/>' +
    hatch('k-lh1', 'M41.1 46H58.9L59.9 56H40.1Z', 3.6, 45) + hatch('k-lh2', 'M39.2 66H60.8L61.7 76H38.3Z', 3.6, 45) +
    '<rect x="36" y="31" width="28" height="5" rx="1"/><rect x="42" y="19" width="16" height="12" rx="1"/>'
    '<path d="M47.3 19v12M52.7 19v12M40 19L50 9 60 19M60 22L86 15M60 28L86 35M40 22L14 15M40 28L14 35M46 90v-7a4 4 0 0 1 8 0v7M26 90h48"/>' +
    dots([(50, 6.5)], 1.6) + '<path d="M10 95q5-4 10 0t10 0M70 95q5-4 10 0t10 0"/>'
)
BIG['ufo'] = (
    '<path d="M12 56q38-18 76 0-38 22-76 0zM32 49a18 18 0 0 1 36 0"/><circle cx="50" cy="42" r="5.5"/>'
    '<ellipse class="f" cx="47.8" cy="41.5" rx="1.2" ry="1.8"/><ellipse class="f" cx="52.2" cy="41.5" rx="1.2" ry="1.8"/>'
    '<path d="M50 36.5v-2.5M38 66L28 90M62 66L72 90M28 90q22 6 44 0"/>' + dots([(50, 33)], 1.2) +
    ''.join(f'<circle cx="{x}" cy="{y}" r="2.4"/>' for x, y in ((24, 58), (37, 61), (50, 62), (63, 61), (76, 58))) +
    sparkle(12, 28, 5) + sparkle(88, 32, 4)
)
BIG['crown'] = (
    '<path d="M14 74L10 30 32 50 50 20 68 50 90 30 86 74Z"/><rect x="13" y="74" width="74" height="11" rx="2"/>'
    '<circle cx="10" cy="26.5" r="3.5"/><circle cx="50" cy="16.5" r="3.5"/><circle cx="90" cy="26.5" r="3.5"/>'
    '<path d="M50 44l6 8-6 8-6-8zM44 52h12"/><circle cx="30" cy="62" r="4"/><circle cx="70" cy="62" r="4"/>' +
    dots([(21, 79.5), (35.5, 79.5), (50, 79.5), (64.5, 79.5), (79, 79.5)], 1.8)
)
BIG['diamond'] = (
    '<path d="M28 24H72L90 42 50 86 10 42ZM10 42H90M28 24L38 42 50 24 62 42 72 24M38 42L50 86 62 42M30 34l3-5"/>' +
    sparkle(86, 14, 6) + sparkle(14, 74, 4)
)
BIG['trophy'] = (
    '<path d="M30 14h40v22a20 20 0 0 1-40 0zM30 20H21a9 9 0 0 0 11 15M70 20h9a9 9 0 0 1-11 15M46 55.6V66M54 55.6V66M36 20v12"/>' +
    poly(star(50, 33, 9, 4)) + '<rect x="36" y="66" width="28" height="8" rx="2"/><rect x="30" y="74" width="40" height="12" rx="2"/><path d="M40 80h20"/>'
)
BIG['globe'] = (
    '<circle cx="48" cy="42" r="26"/><ellipse cx="48" cy="42" rx="11" ry="26"/><path d="M22 42h52M25.5 29h45M25.5 55h45"/>'
    '<path d="M70.6 19.4A32 32 0 0 1 45.2 73.9M46 74v10M34 90h28M39 84h18"/>'
)
BIG['star'] = (
    poly(star(58, 44, 30, 13)) + dots([(52.5, 45), (63.5, 45)], 1.8) + '<path d="M53.5 51q5 4 10 0"/>'
    '<path d="M30 70L10 84M37 75L22 90M24 62L6 72"/>'
)

# --- faces -------------------------------------------------------------------
BIG['laugh'] = (
    '<circle cx="50" cy="50" r="34"/><path d="M33 40l7-5 7 5M53 40l7-5 7 5M32 52h36q0 20-18 20T32 52zM41 66q9-6 18 0"/>'
    '<path d="M9 40c-3 4-4 7-2 9 2 1 4-1 4-4-.3-1.6-1-3-2-5zM91 40c3 4 4 7 2 9-2 1-4-1-4-4 .3-1.6 1-3 2-5z"/>'
)
BIG['hearteyes'] = (
    '<circle cx="50" cy="50" r="34"/>' + heart(38, 42, 15) + heart(62, 42, 15) + '<path d="M34 58q16 16 32 0M34 58q16 6 32 0"/>'
)
BIG['wink'] = (
    '<circle cx="50" cy="50" r="34"/>' + dots([(39, 42)], 3.4) +
    '<path d="M55 43q6-5 12 0M36 58q14 12 28 0M50 64v5a5 5 0 0 0 10 0v-8"/>'
)
BIG['thumb'] = (
    '<rect x="14" y="44" width="16" height="42" rx="3"/>' + dots([(22, 78)], 1.8) +
    '<path d="M30 48h6l12-22c2-5 10-4 10 3 0 4-2 9-4 13h22c5 0 8 4 7 9l-6 27c-1 5-4 8-9 8H30M81.7 57H64M79.4 67H63M77.2 77H64"/>'
)

# --- in between ---------------------------------------------------------------
MID = {
    'heart': heart(50, 50, 80) + '<path d="M26 36q2-8 9-10"/>',
    'note': '<path d="M36 72V26l36-8v44M36 36l36-8"/><circle class="f" cx="29" cy="72" r="7"/><circle class="f" cx="65" cy="62" r="7"/>',
    'paw': '<ellipse cx="50" cy="64" rx="15" ry="13"/><circle cx="28" cy="42" r="7"/><circle cx="42" cy="30" r="7"/><circle cx="58" cy="30" r="7"/><circle cx="72" cy="42" r="7"/>',
    'bolt': '<path d="M58 8L28 54h20l-8 38 32-48H52z"/>',
    'daisy': '<circle cx="50" cy="50" r="10"/>' + ''.join(
        f'<ellipse cx="{n(50 + 24 * math.cos(math.radians(a)))}" cy="{n(50 + 24 * math.sin(math.radians(a)))}" rx="13" ry="7" '
        f'transform="rotate({a} {n(50 + 24 * math.cos(math.radians(a)))} {n(50 + 24 * math.sin(math.radians(a)))})"/>' for a in range(0, 360, 45)),
    'swirl': spiral(50, 50, 34, 2.4),
    'drop': drop(50, 12, 6) + '<path d="M40 60q0-8 6-12"/>',
    'sparkle': sparkle(42, 54, 32) + sparkle(80, 20, 12),
    'bone': '<path d="M30 40h40a10 10 0 1 1 8 14 10 10 0 1 1-8 14H30a10 10 0 1 1-8-14 10 10 0 1 1 8-14z"/>',
    'star5': poly(star(50, 52, 40, 17)) + '<path d="M42 40l4-6"/>',
    'crescent': '<path d="M60 12a38 38 0 1 0 28 62A30 30 0 1 1 60 12z"/>',
    'clover': ''.join(f'<g transform="rotate({a} 50 46)">{heart(50, 32, 30)}</g>' for a in (0, 120, 240)) + '<path d="M50 46q4 24 14 42"/>',
    'music': '<path d="M42 78V14q2 12 14 18 10 6 6 20"/><circle class="f" cx="34" cy="78" r="9"/>',
    'twinkle': poly(star(50, 50, 40, 10, 4)),
    'smile': '<circle cx="50" cy="50" r="36"/>' + dots([(38, 42), (62, 42)], 4) + '<path d="M32 58q18 18 36 0"/>',
}
TINY = {
    'dot': '<circle class="f" cx="50" cy="50" r="16"/>',
    'ring': '<circle cx="50" cy="50" r="30"/>',
    'tstar': poly(star(50, 52, 44, 20)),
    'plus': '<path d="M50 14v72M14 50h72"/>',
    'cross': '<path d="M22 22l56 56M78 22L22 78"/>',
    'wave': '<path d="M6 50q11-22 22 0t22 0 22 0 22 0"/>',
    'theart': heart(50, 50, 80),
    'tsparkle': sparkle(50, 50, 44),
}
