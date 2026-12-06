// Rasterises every piece of type and the wordmark to transparent PNGs with
// headless Chromium, so the film uses the real Inter file at the kit's exact
// weights and tracking (05-BRAND.md) and the real SVG logo, untouched.
//
//   node render_assets.js build/<format>/assets.json
//
// The spec is written by build.py. Each item becomes build/<format>/<id>.png.

const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const KIT = path.resolve(__dirname, '..');
// Embedded as data URLs: a page made with setContent() may not load file:// URLs.
const dataUrl = (f, mime) => `data:${mime};base64,` + fs.readFileSync(path.join(KIT, f)).toString('base64');
const FONT = dataUrl('assets/fonts/inter-latin.woff2', 'font/woff2');
const LOGO = dataUrl('assets/logo/alline-wordmark.svg', 'image/svg+xml');

function esc(s) {
  return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
}

function itemHtml(it) {
  if (it.kind === 'logo') {
    return `<img id="el" src="${LOGO}" style="display:block;width:${it.width}px;height:auto">`;
  }
  const lines = it.text.split('\n').map(esc).join('<br>');
  const plate = it.plate
    ? `background:rgba(0,0,0,${it.plate});padding:${it.padY}px ${it.padX}px;border-radius:${it.radius || 0}px;`
    : '';
  return `<div id="el" style="display:inline-block;${plate}
      font-family:Inter;font-weight:${it.weight};font-size:${it.size}px;
      letter-spacing:${it.tracking}em;line-height:${it.lineHeight || 1.12};
      color:${it.color};text-transform:${it.upper ? 'uppercase' : 'none'};
      max-width:${it.maxWidth || 4000}px;white-space:${it.wrap ? 'normal' : 'nowrap'};
      font-feature-settings:'ss01' 0;-webkit-font-smoothing:antialiased">${lines}</div>`;
}

(async () => {
  const specPath = process.argv[2];
  const spec = JSON.parse(fs.readFileSync(specPath, 'utf8'));
  const outDir = path.dirname(specPath);
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM || undefined });
  const page = await browser.newPage({ viewport: { width: 4000, height: 2000 }, deviceScaleFactor: 1 });
  const sizes = {};
  for (const it of spec.items) {
    await page.setContent(`<!doctype html><html><head><style>
      @font-face{font-family:Inter;src:url('${FONT}') format('woff2');font-weight:300 800;}
      html,body{margin:0;background:transparent}
      body{padding:${it.bleed || 8}px}
    </style></head><body>${itemHtml(it)}</body></html>`);
    const ok = await page.evaluate(async () => {
      await Promise.all(['600 20px Inter', '800 20px Inter'].map((f) => document.fonts.load(f)));
      await document.fonts.ready;
      return document.fonts.check('600 20px Inter') && document.fonts.check('800 20px Inter');
    });
    if (!ok) throw new Error('Inter did not load');
    await page.waitForFunction(() => {
      const el = document.getElementById('el');
      return el.tagName !== 'IMG' || el.complete;
    });
    const el = await page.$('#el');
    const box = await el.boundingBox();
    const b = it.bleed || 8;
    const clip = { x: box.x - b, y: box.y - b, width: Math.ceil(box.width + 2 * b), height: Math.ceil(box.height + 2 * b) };
    const file = path.join(outDir, it.id + '.png');
    await page.screenshot({ path: file, clip, omitBackground: true });
    sizes[it.id] = { w: clip.width, h: clip.height, bleed: b };
  }
  fs.writeFileSync(path.join(outDir, 'assets.sizes.json'), JSON.stringify(sizes, null, 2));
  await browser.close();
})().catch((e) => { console.error(e); process.exit(1); });
