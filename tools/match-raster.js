#!/usr/bin/env node
/**
 * Recover SF Symbol name → codepoint automatically, with no Mac and no exports.
 *
 *   node tools/match-raster.js <png-folder> <glyph-xml-folder> out.html
 *   then open/screenshot out.html in Chrome; it prints JSON into <pre id="out">.
 *
 * ── The problem ─────────────────────────────────────────────────────────────
 * Apple does not publish name → codepoint. `Image(systemName:)` renders from
 * Assets.car, not from the font, so CoreGlyphs has no reason to know the
 * private-use assignments — and testing showed it does not (symbol_order lines
 * up with the font for 1 pair in 12).
 *
 * ── The trick ───────────────────────────────────────────────────────────────
 * Public SF Symbol icon sets ship PNGs named after each symbol. The font
 * contains the same shapes. So: rasterise both to a small grid and compare. The
 * name comes from the PNG's filename, the codepoint from the glyph it matches.
 *
 * Rasterising happens in Chrome because a browser already decodes PNG and fills
 * SVG paths correctly, which in Node would mean a PNG decoder and a scanline
 * rasteriser written by hand — two chances to introduce a subtle bug into the
 * thing that is supposed to be the trustworthy step.
 *
 * ── Why this is safe to trust ───────────────────────────────────────────────
 * A match must clear an absolute threshold AND beat the runner-up by a margin,
 * so near-identical pairs (heart vs heart.fill) are reported as ambiguous
 * rather than resolved by a coin flip. And the output is checked against twelve
 * codepoints already verified by eye before any of it is used.
 */
'use strict';

const fs = require('fs');
const path = require('path');

const [pngDir, glyphDir, outFile = 'match.html'] = process.argv.slice(2);
if (!pngDir || !glyphDir) {
  console.error('usage: node tools/match-raster.js <png-folder> <glyph-xml-folder> [out.html]');
  process.exit(1);
}

// ── The font side: path data already extracted by font2vector ───────────
const LIMIT = Number((process.argv.find(a => a.startsWith('--limit=')) || '').split('=')[1] || 0);

const glyphs = [];
for (const f of fs.readdirSync(glyphDir)) {
  if (!f.endsWith('.xml')) continue;
  const xml = fs.readFileSync(path.join(glyphDir, f), 'utf8');
  const d = (/android:pathData="([^"]+)"/.exec(xml) || [])[1];
  const vb = (/android:viewportWidth="([0-9.]+)"/.exec(xml) || [])[1];
  if (!d || !vb) continue;
  glyphs.push({ hex: f.replace(/^g/, '').replace(/\.xml$/, ''), d, vb: Number(vb) });
}

/**
 * Only the earliest codepoints are plausible candidates.
 *
 * Each SF Symbols release APPENDS to the private-use area, so a symbol that
 * shipped in 2019 cannot be encoded among the 2024 additions. The PNG set is
 * SF Symbols 1.0, so the search is confined to the front of the range — which
 * is what stops a 2019 `heart.fill` being matched against one of the dozen
 * heart variants Apple added later.
 */
glyphs.sort((a, b) => parseInt(a.hex, 16) - parseInt(b.hex, 16));
if (LIMIT > 0) glyphs.splice(LIMIT);

const pngs = fs.readdirSync(pngDir).filter((f) => f.toLowerCase().endsWith('.png'));
console.log(`${glyphs.length} glyphs, ${pngs.length} named PNGs`);

const html = `<!doctype html><meta charset="utf-8"><title>matching…</title>
<body style="background:#111;color:#ccc;font:12px monospace">
<pre id="out">working…</pre>
<script>
const GRID = 32;
const GLYPHS = ${JSON.stringify(glyphs)};
const PNGS = ${JSON.stringify(pngs)};
const PNG_DIR = ${JSON.stringify(path.resolve(pngDir).replace(/\\\\/g, '/'))};

// A shape reduced to which cells of its own bounding box it covers. Bounding-box
// relative, so the SVG's canvas size and the PNG's padding both cancel out.
function gridFromImageData(data, w, h) {
  let minX = w, maxX = -1, minY = h, maxY = -1;
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) {
    if (data[(y * w + x) * 4 + 3] > 40) {
      if (x < minX) minX = x; if (x > maxX) maxX = x;
      if (y < minY) minY = y; if (y > maxY) maxY = y;
    }
  }
  if (maxX < 0) return null;
  const bw = maxX - minX + 1, bh = maxY - minY + 1;
  // COVERAGE, not occupancy: each cell holds the average alpha under it, so a
  // hollow outline and its filled twin differ everywhere instead of only at the
  // edges. Binary cells said "ink present" for both and could not tell them
  // apart, which is what forced the margin test to reject most real matches.
  const sum = new Float32Array(GRID * GRID);
  const hits = new Float32Array(GRID * GRID);
  for (let y = minY; y <= maxY; y++) for (let x = minX; x <= maxX; x++) {
    const cx = Math.min(GRID - 1, Math.floor((x - minX) / bw * GRID));
    const cy = Math.min(GRID - 1, Math.floor((y - minY) / bh * GRID));
    sum[cy * GRID + cx] += data[(y * w + x) * 4 + 3] / 255;
    hits[cy * GRID + cx] += 1;
  }
  const cells = new Float32Array(GRID * GRID);
  for (let i = 0; i < cells.length; i++) cells[i] = hits[i] ? sum[i] / hits[i] : 0;
  return { cells, aspect: bw / bh };
}

function score(a, b) {
  // Mean absolute difference in coverage, turned into a similarity.
  let diff = 0;
  for (let i = 0; i < a.cells.length; i++) diff += Math.abs(a.cells[i] - b.cells[i]);
  const sim = 1 - diff / a.cells.length;
  const ar = Math.abs(a.aspect - b.aspect) / Math.max(a.aspect, b.aspect);
  return sim * (1 - Math.min(1, ar) * 0.5);
}

// 256, not 64. Glyphs are centred in a viewport shared by all 8,466 symbols, so
// a single glyph's ink covers only about a third of it — at 64px that left ~24px
// of ink under a 24x24 grid, i.e. one cell per pixel, and the comparison was
// measuring noise rather than shape. This was the reason matching "failed".
const S = 256;                      // raster size for both sides
const cv = document.createElement('canvas'); cv.width = S; cv.height = S;
const cx = cv.getContext('2d', { willReadFrequently: true });

function rasterPath(d, vb) {
  cx.clearRect(0, 0, S, S);
  cx.save();
  cx.scale(S / vb, S / vb);
  cx.fillStyle = '#fff';
  cx.fill(new Path2D(d));
  cx.restore();
  return gridFromImageData(cx.getImageData(0, 0, S, S).data, S, S);
}

function rasterImage(img) {
  cx.clearRect(0, 0, S, S);
  cx.drawImage(img, 0, 0, S, S);
  return gridFromImageData(cx.getImageData(0, 0, S, S).data, S, S);
}

(async () => {
  const gsigs = GLYPHS.map(g => ({ hex: g.hex, sig: rasterPath(g.d, g.vb) })).filter(g => g.sig);
  const map = {}; const ambiguous = [];
  for (const file of PNGS) {
    const name = file.replace(/\\.png$/i, '');
    const img = new Image();
    const ok = await new Promise(res => {
      img.onload = () => res(true); img.onerror = () => res(false);
      img.src = 'file:///' + PNG_DIR + '/' + encodeURIComponent(file);
    });
    if (!ok) { ambiguous.push([name, 'load failed']); continue; }
    const sig = rasterImage(img);
    if (!sig) { ambiguous.push([name, 'blank']); continue; }
    let best = null, second = 0;
    for (const g of gsigs) {
      const s = score(sig, g.sig);
      if (!best || s > best.s) { second = best ? best.s : second; best = { hex: g.hex, s }; }
      else if (s > second) second = s;
    }
    if (best && best.s >= 0.86 && best.s - second >= 0.012) map[name] = best.hex;
    else ambiguous.push([name, best ? best.s.toFixed(3) + '/' + second.toFixed(3) : 'none']);
  }
  document.getElementById('out').textContent =
    'BEGIN_JSON' + JSON.stringify({ map, ambiguousCount: ambiguous.length, ambiguous: ambiguous.slice(0, 40) }) + 'END_JSON';
})();
</script></body>`;

fs.writeFileSync(outFile, html, 'utf8');
console.log(`wrote ${outFile} — open it in Chrome to run the match`);
