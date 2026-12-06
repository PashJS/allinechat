"""Alline doodle chat wallpaper: an original, seamless line-art pattern.

  python3 make_doodles.py [outdir]

Writes tile.svg (the 1600 px repeating tile), tile.png (white lines on
transparent, for the app to tint), sheet.png (every doodle, labelled) and
previews on four backgrounds with sample bubbles. The doodles are drawn in
doodles.py. Placement is Poisson-disk on a torus, big doodles first, then
mid-size and tiny ones in the gaps, so the tile repeats with no seams.
Rendering needs node with playwright (Chromium).
"""
import math, os, random, subprocess, sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import doodles as dd

T = 1600
STROKE = 2.3
# pool, size range, radius (of size), gap, rotation, cap, and how close
# the same doodle may repeat
PASSES = ((dd.BIG, 128, 172, .45, 2, 24, 999, 560),
          (dd.MID, 44, 64, .5, 7, 40, 120, 160),
          (dd.TINY, 12, 20, .5, 9, 180, 340, 0))


def place(rnd):
    items = []

    def ok(name, x, y, r, gap, same):
        for it in items:
            dx = abs(x - it[1]); dx = min(dx, T - dx)
            dy = abs(y - it[2]); dy = min(dy, T - dy)
            d = math.hypot(dx, dy)
            if d < r + it[5] + gap or (it[0] == name and d < same):
                return False
        return True

    for pool, smin, smax, k, gap, rot, cap, same in PASSES:
        bag, misses, count = [], 0, 0
        while misses < 6000 and count < cap:
            if not bag:
                bag = list(pool); rnd.shuffle(bag)
            size = rnd.uniform(smin, smax); r = size * k
            x, y = rnd.random() * T, rnd.random() * T
            if ok(bag[-1], x, y, r, gap, same):
                items.append((bag.pop(), x, y, size, rnd.uniform(-rot, rot), r)); misses = 0; count += 1
            else:
                misses += 1
    return items


def tile_svg(items, colour='#fff'):
    defs = ''.join(f'<g id="{k}">{v}</g>' for k, v in {**dd.BIG, **dd.MID, **dd.TINY}.items())
    uses = []
    for name, x, y, size, rot, r in items:
        for ox in (-T, 0, T):
            for oy in (-T, 0, T):
                X, Y = x + ox, y + oy
                if X + r < 0 or X - r > T or Y + r < 0 or Y - r > T:
                    continue
                uses.append(f'<use href="#{name}" transform="translate({X:.1f} {Y:.1f}) rotate({rot:.1f}) '
                            f'scale({size / 100:.3f}) translate(-50 -50)"/>')
    # a hand-drawn wobble: tileable noise displaces every line a little
    flt = (f'<filter id="wob" filterUnits="userSpaceOnUse" x="0" y="0" width="{T}" height="{T}">'
           f'<feTurbulence type="fractalNoise" baseFrequency="0.04" numOctaves="2" seed="4" stitchTiles="stitch"/>'
           f'<feDisplacementMap in="SourceGraphic" scale="2.4" xChannelSelector="R" yChannelSelector="G"/></filter>')
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="{T}" height="{T}" viewBox="0 0 {T} {T}">'
            f'<style>path,circle,rect,ellipse{{vector-effect:non-scaling-stroke}}.f{{fill:currentColor}}</style>'
            f'<defs>{"".join(dd.CLIPS)}{defs}{flt}</defs><g filter="url(#wob)" color="{colour}" fill="none" stroke="currentColor" '
            f'stroke-width="{STROKE}" stroke-linecap="round" stroke-linejoin="round">' + ''.join(uses) + '</g></svg>')


def sheet_svg(cols=10, cell=200, size=160):
    names = [*dd.BIG, *dd.MID, *dd.TINY]
    rows = -(-len(names) // cols)
    W, H = cols * cell, rows * cell
    out = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" viewBox="0 0 {W} {H}">'
           f'<style>path,circle,rect,ellipse{{vector-effect:non-scaling-stroke}}.f{{fill:currentColor}}</style>'
           f'<rect width="{W}" height="{H}" fill="#fff"/><defs>{"".join(dd.CLIPS)}</defs>']
    for i, k in enumerate(names):
        x, y = i % cols * cell + (cell - size) / 2, i // cols * cell + 8
        v = {**dd.BIG, **dd.MID, **dd.TINY}[k]
        out.append(f'<g transform="translate({x} {y}) scale({size / 100})" color="#1B2433" fill="none" stroke="currentColor" '
                   f'stroke-width="2.3" stroke-linecap="round" stroke-linejoin="round">{v}</g>'
                   f'<text x="{i % cols * cell + cell / 2}" y="{y + size + 22}" font-family="sans-serif" font-size="14" '
                   f'text-anchor="middle" fill="#8A94A6">{k}</text>')
    return ''.join(out) + '</svg>', W, H


RENDER = r"""
const { chromium } = require('playwright'); const fs = require('fs');
(async () => {
  const [out, T, SW, SH] = process.argv.slice(2).map((v, i) => i ? +v : v);
  const svg = fs.readFileSync(out + '/tile.svg', 'utf8');
  const b = await chromium.launch({ executablePath: process.env.CHROMIUM || undefined }); const p = await b.newPage();
  const shot = async (w, h, html, file, omit) => { await p.setViewportSize({ width: w, height: h });
    await p.setContent('<html><body style="margin:0;overflow:hidden">' + html + '</body></html>');
    await p.screenshot({ path: out + '/' + file, omitBackground: !!omit }); };
  const url = (s) => 'data:image/svg+xml;base64,' + Buffer.from(s).toString('base64');
  await shot(T, T, '<img src="' + url(svg) + '">', 'tile.png', true);
  await shot(SW, SH, '<img src="' + url(fs.readFileSync(out + '/sheet.svg', 'utf8')) + '">', 'sheet.png');
  const tint = (c) => url(svg.replace('color="#fff"', 'color="' + c + '"'));
  const bub = (other, otherInk) => (me, t) => '<div style="display:flex;justify-content:' + (me ? 'flex-end' : 'flex-start') + ';margin:14px 34px">'
    + '<div style="max-width:700px;padding:22px 34px;border-radius:44px;font:500 42px/54px sans-serif;color:' + (me ? '#fff' : otherInk)
    + ';background:' + (me ? '#007AFF' : other) + '">' + t + '</div></div>';
  const chat = (b_) => '<div style="position:absolute;left:0;right:0;bottom:180px">' + b_(false, 'did you see the new wallpaper?')
    + b_(true, 'the little cat!!') + b_(false, 'and the pizza and the ufo') + b_(true, 'ok this is so cute') + '</div>';
  for (const [file, bg, col, op, b_] of [
      ['preview-black.png', '#000', '#FFFFFF', .13, bub('#26262B', '#F2F3F5')],
      ['preview-navy.png', 'linear-gradient(180deg,#16202E,#0D131C)', '#A9BEDD', .17, bub('#26262B', '#F2F3F5')],
      ['preview-light.png', '#DCE8FB', '#33558A', .17, bub('#FFFFFF', '#0B0C0F')],
      ['preview-gradient.png', 'linear-gradient(160deg,#B8E0FF 0%,#8FB6FA 45%,#A99BF5 100%)', '#1D2F6E', .2, bub('#FFFFFF', '#0B0C0F')]])
    await shot(1080, 2340, '<div style="position:relative;width:1080px;height:2340px;background:' + bg + '"><div style="position:absolute;inset:0;opacity:'
      + op + ';background:url(' + tint(col) + ') 0 0/' + T + 'px ' + T + 'px repeat"></div>' + chat(b_) + '</div>', file);
  await b.close();
})();
"""

if __name__ == '__main__':
    out = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(os.path.abspath(__file__)), 'out')
    os.makedirs(out, exist_ok=True)
    items = place(random.Random(7))
    open(os.path.join(out, 'tile.svg'), 'w').write(tile_svg(items))
    sheet, SW, SH = sheet_svg()
    open(os.path.join(out, 'sheet.svg'), 'w').write(sheet)
    open(os.path.join(out, 'render.js'), 'w').write(RENDER)
    subprocess.run(['node', os.path.join(out, 'render.js'), out, str(T), str(SW), str(SH)], check=True)
    for f in ('render.js', 'sheet.svg'):
        os.remove(os.path.join(out, f))
    print(len(items), 'doodles placed:', ', '.join(f'{sum(1 for i in items if i[0] in pool)} {name}'
                                                  for name, pool in (('big', dd.BIG), ('mid', dd.MID), ('tiny', dd.TINY))))
