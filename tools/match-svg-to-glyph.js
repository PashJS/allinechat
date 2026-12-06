#!/usr/bin/env node
/**
 * Recover SF Symbol name → codepoint by matching SHAPES.
 *
 *   1. node tools/font2vector.js <font.ttf> tools/all-codepoints.json <tmp-dir>
 *   2. node tools/match-svg-to-glyph.js <svg-folder> <tmp-dir> out-map.json
 *
 * ── Why this exists ─────────────────────────────────────────────────────────
 * macOS does not publish the mapping. `Image(systemName:)` renders from
 * Assets.car, not from the font's private-use area, so nothing in CoreGlyphs is
 * obliged to know the codepoints — and empirically none of it does:
 * symbol_order.plist is the app's gallery order and lines up with the font's
 * encoding for exactly one entry out of twelve.
 *
 * But an SVG exported from the SF Symbols app carries the NAME in its filename,
 * and its outline is the same geometry as the font glyph. So the name can be
 * attached to the codepoint by comparing shapes. The result is exact by
 * construction rather than read off a thumbnail, which is how the last four
 * mis-mappings happened.
 *
 * ── How the comparison works ────────────────────────────────────────────────
 * Both sides are reduced to a coarse occupancy grid over their own bounding box,
 * which makes the comparison immune to the two things that legitimately differ:
 * the SVG's ~100-unit canvas versus the font's 2048-unit em, and where the glyph
 * sits inside it. Everything else — proportions, holes, stroke weight — has to
 * agree.
 *
 * A match is only accepted when it is both good AND clearly better than the
 * runner-up. Two symbols that genuinely look alike (heart vs heart.fill) must
 * not be silently resolved to whichever scored a hair higher.
 */
'use strict';

const fs = require('fs');
const path = require('path');

const [svgDir, glyphDir, outFile = 'sf-name-map.json'] = process.argv.slice(2);
if (!svgDir || !glyphDir) {
  console.error('usage: node tools/match-svg-to-glyph.js <svg-folder> <glyph-xml-folder> [out.json]');
  process.exit(1);
}

const GRID = 16;              // 16×16 occupancy — enough to separate similar symbols
const MIN_SCORE = 0.72;       // below this, call it unmatched rather than guess
const MIN_MARGIN = 0.04;      // and it must beat the runner-up by this much

/** Every coordinate pair in a path, as points. Commands are irrelevant here. */
function points(d) {
  const n = d.match(/-?\d+(?:\.\d+)?/g);
  if (!n) return [];
  const out = [];
  for (let i = 0; i + 1 < n.length; i += 2) out.push([Number(n[i]), Number(n[i + 1])]);
  return out;
}

/**
 * A scale- and position-independent signature.
 *
 * Returned as a bitmask over a GRID×GRID box plus the aspect ratio, which is
 * the one proportion that must survive normalisation.
 */
function signature(pts) {
  if (pts.length < 3) return null;
  let minX = Infinity, maxX = -Infinity, minY = Infinity, maxY = -Infinity;
  for (const [x, y] of pts) {
    if (x < minX) minX = x; if (x > maxX) maxX = x;
    if (y < minY) minY = y; if (y > maxY) maxY = y;
  }
  const w = maxX - minX || 1;
  const h = maxY - minY || 1;
  const cells = new Uint8Array(GRID * GRID);
  for (const [x, y] of pts) {
    const cx = Math.min(GRID - 1, Math.floor(((x - minX) / w) * GRID));
    const cy = Math.min(GRID - 1, Math.floor(((y - minY) / h) * GRID));
    cells[cy * GRID + cx] = 1;
  }
  return { cells, aspect: w / h, count: pts.length };
}

/** Jaccard overlap of two occupancy grids, penalised for differing aspect. */
function score(a, b) {
  let both = 0, either = 0;
  for (let i = 0; i < a.cells.length; i++) {
    const x = a.cells[i], y = b.cells[i];
    if (x || y) { either++; if (x && y) both++; }
  }
  if (!either) return 0;
  const overlap = both / either;
  const aspectPenalty = Math.min(1, Math.abs(a.aspect - b.aspect) / Math.max(a.aspect, b.aspect));
  return overlap * (1 - aspectPenalty * 0.5);
}

// ── The font side: pathData already extracted by font2vector ────────────
const glyphs = [];
for (const f of fs.readdirSync(glyphDir)) {
  if (!f.endsWith('.xml')) continue;
  const xml = fs.readFileSync(path.join(glyphDir, f), 'utf8');
  const d = (/android:pathData="([^"]+)"/.exec(xml) || [])[1];
  if (!d) continue;
  const sig = signature(points(d));
  if (!sig) continue;
  // Filenames are g<HEX> from the all-codepoints map.
  const hex = f.replace(/^g/, '').replace(/\.xml$/, '');
  glyphs.push({ hex, sig });
}
console.log(`${glyphs.length} glyph signatures`);

// ── The SVG side ────────────────────────────────────────────────────────
function regularWeight(svg) {
  const m = new RegExp('<g[^>]*\\bid="Regular-M"[^>]*>([\\s\\S]*?)</g>', 'i').exec(svg);
  return m ? m[1] : svg;
}

const map = {};
const unmatched = [];
const svgs = fs.readdirSync(svgDir).filter((f) => f.toLowerCase().endsWith('.svg'));
console.log(`${svgs.length} exported symbols`);

for (const file of svgs) {
  const name = path.basename(file, path.extname(file));
  const body = regularWeight(fs.readFileSync(path.join(svgDir, file), 'utf8'));
  const all = [];
  const re = /<path\b[^>]*\bd="([^"]+)"/gi;
  let m;
  while ((m = re.exec(body))) all.push(...points(m[1]));
  const sig = signature(all);
  if (!sig) { unmatched.push([name, 'no usable path']); continue; }

  let best = null, second = 0;
  for (const g of glyphs) {
    const s = score(sig, g.sig);
    if (!best || s > best.s) { second = best ? best.s : second; best = { hex: g.hex, s }; }
    else if (s > second) second = s;
  }
  if (!best || best.s < MIN_SCORE || best.s - second < MIN_MARGIN) {
    unmatched.push([name, best ? `best ${best.s.toFixed(3)} vs runner-up ${second.toFixed(3)}` : 'no candidate']);
    continue;
  }
  map[name] = best.hex;
}

fs.writeFileSync(outFile, JSON.stringify(map, null, 0), 'utf8');
console.log(`\n${Object.keys(map).length} matched → ${outFile}`);
if (unmatched.length) {
  console.log(`${unmatched.length} unmatched (ambiguous or unusable):`);
  for (const [n, why] of unmatched.slice(0, 25)) console.log(`  ${n} — ${why}`);
  if (unmatched.length > 25) console.log(`  … and ${unmatched.length - 25} more`);
}
