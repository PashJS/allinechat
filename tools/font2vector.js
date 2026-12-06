#!/usr/bin/env node
/**
 * Extract glyph outlines from a TrueType font into Android vector drawables.
 *
 *   node tools/font2vector.js <font.ttf> <map.json> [out-dir]
 *
 * map.json is { "resource_name": "100269", ... } — codepoints in hex.
 *
 * WHY OUTLINES AND NOT TEXT: the SF symbols could be drawn as text (see
 * SFSymbols.kt), but then every one of the ~500 existing `Icon(imageVector=…)`
 * call sites would have to change, and symbols would keep behaving like text —
 * baseline-aligned, sp-sized, awkward next to real icons. Pulling the outlines
 * out gives ordinary tintable vector drawables, so AppIcons keeps handing back
 * ImageVectors and not one call site moves.
 *
 * The geometry: TrueType stores quadratic B-splines with implied on-curve
 * midpoints between consecutive off-curve points, and a Y axis pointing up.
 * Both are converted here — quadratics become SVG `Q`, and Y is flipped about
 * the ascender so the result reads top-down like every other drawable.
 */
'use strict';

const fs = require('fs');
const path = require('path');

const [fontPath, mapPath, outDir = path.join('app', 'src', 'main', 'res', 'drawable')] = process.argv.slice(2);
if (!fontPath || !mapPath) {
  console.error('usage: node tools/font2vector.js <font.ttf> <map.json> [out-dir]');
  process.exit(1);
}

const buf = fs.readFileSync(fontPath);
const u8 = (o) => buf.readUInt8(o);
const i8 = (o) => buf.readInt8(o);
const u16 = (o) => buf.readUInt16BE(o);
const i16 = (o) => buf.readInt16BE(o);
const u32 = (o) => buf.readUInt32BE(o);

// ─── tables ──────────────────────────────────────────────────────────────
const T = {};
for (let i = 0, n = u16(4); i < n; i++) {
  const rec = 12 + i * 16;
  T[buf.toString('ascii', rec, rec + 4)] = { off: u32(rec + 8), len: u32(rec + 12) };
}
for (const need of ['glyf', 'loca', 'head', 'maxp', 'hhea', 'hmtx', 'cmap']) {
  if (!T[need]) { console.error(`font has no ${need} table (CFF/OTF fonts are not supported)`); process.exit(1); }
}

const unitsPerEm = u16(T.head.off + 18);
const indexToLocFormat = i16(T.head.off + 50);
const numGlyphs = u16(T.maxp.off + 4);
const ascender = i16(T.hhea.off + 4);
const descender = i16(T.hhea.off + 6);
const numHMetrics = u16(T.hhea.off + 34);

const locaOf = (gid) =>
  indexToLocFormat === 0 ? u16(T.loca.off + gid * 2) * 2 : u32(T.loca.off + gid * 4);

function advanceOf(gid) {
  const i = Math.min(gid, numHMetrics - 1);
  return u16(T.hmtx.off + i * 4);
}

// ─── cmap: codepoint → glyph id ──────────────────────────────────────────
const cmapSub = (() => {
  let best = 0;
  for (let i = 0, n = u16(T.cmap.off + 2); i < n; i++) {
    const s = T.cmap.off + u32(T.cmap.off + 4 + i * 8 + 4);
    if (u16(s) === 12) best = s;
  }
  return best;
})();
if (!cmapSub) { console.error('no format-12 cmap subtable'); process.exit(1); }

function gidFor(cp) {
  for (let i = 0, n = u32(cmapSub + 12); i < n; i++) {
    const g = cmapSub + 16 + i * 12;
    const start = u32(g), end = u32(g + 4), startGid = u32(g + 8);
    if (cp >= start && cp <= end) return startGid + (cp - start);
  }
  return 0;
}

// ─── glyph outlines ──────────────────────────────────────────────────────
/** @returns {{contours: {x:number,y:number,on:boolean}[][]}} in font units */
function glyphContours(gid, depth = 0) {
  if (depth > 5) return { contours: [] };   // cyclic composite; give up rather than hang
  const start = locaOf(gid);
  const end = locaOf(gid + 1);
  if (end <= start) return { contours: [] };  // empty glyph (a space) is not an error

  const g = T.glyf.off + start;
  const numberOfContours = i16(g);

  if (numberOfContours < 0) {
    // Composite: a glyph assembled from others, each with an offset. SF Symbols
    // use these for badged variants (a bell with a slash through it).
    const out = [];
    let p = g + 10;
    for (;;) {
      const flags = u16(p);
      const glyphIndex = u16(p + 2);
      p += 4;
      let a1, a2;
      if (flags & 1) { a1 = i16(p); a2 = i16(p + 2); p += 4; }        // ARG_1_AND_2_ARE_WORDS
      else { a1 = i8(p); a2 = i8(p + 1); p += 2; }
      // The arguments are an offset ONLY with ARGS_ARE_XY_VALUES. Without it
      // they are point indices for aligning the component to the parent, which
      // is a different thing entirely — reading those as an offset flings the
      // component off the canvas.
      const xy = !!(flags & 2);
      const dx = xy ? a1 : 0;
      const dy = xy ? a2 : 0;
      if (!xy) process.emitWarning(`glyph ${gid}: point-matched component not supported`);
      // Scaling components are rare in icon fonts and would need a full affine
      // pass; skip the transform rather than emit a wrong shape silently.
      let scaled = false;
      if (flags & 8) { p += 2; scaled = true; }                       // WE_HAVE_A_SCALE
      else if (flags & 0x40) { p += 4; scaled = true; }               // X_AND_Y_SCALE
      else if (flags & 0x80) { p += 8; scaled = true; }               // TWO_BY_TWO
      const sub = glyphContours(glyphIndex, depth + 1);
      for (const c of sub.contours) out.push(c.map((pt) => ({ ...pt, x: pt.x + dx, y: pt.y + dy })));
      if (scaled) process.emitWarning(`glyph ${gid}: component scale ignored`);
      if (!(flags & 0x20)) break;                                     // MORE_COMPONENTS
    }
    return { contours: out };
  }

  const endPts = [];
  let p = g + 10;
  for (let i = 0; i < numberOfContours; i++) { endPts.push(u16(p)); p += 2; }
  const numPts = endPts.length ? endPts[endPts.length - 1] + 1 : 0;
  const instrLen = u16(p); p += 2 + instrLen;

  const flags = [];
  while (flags.length < numPts) {
    const f = u8(p++);
    flags.push(f);
    if (f & 8) { let r = u8(p++); while (r-- > 0) flags.push(f); }    // REPEAT
  }

  const xs = [];
  let x = 0;
  for (let i = 0; i < numPts; i++) {
    const f = flags[i];
    if (f & 2) { const d = u8(p++); x += (f & 16) ? d : -d; }
    else if (!(f & 16)) { x += i16(p); p += 2; }
    xs.push(x);
  }
  const ys = [];
  let y = 0;
  for (let i = 0; i < numPts; i++) {
    const f = flags[i];
    if (f & 4) { const d = u8(p++); y += (f & 32) ? d : -d; }
    else if (!(f & 32)) { y += i16(p); p += 2; }
    ys.push(y);
  }

  const contours = [];
  let s = 0;
  for (const e of endPts) {
    const pts = [];
    for (let i = s; i <= e; i++) pts.push({ x: xs[i], y: ys[i], on: !!(flags[i] & 1) });
    contours.push(pts);
    s = e + 1;
  }
  return { contours };
}

/** Quadratic contours → SVG path data, with Y flipped and X centred. */
function toPathData(contours, offsetX, flipY, shiftX = 0, shiftY = 0) {
  const X = (v) => +(v + offsetX + shiftX).toFixed(1);
  const Y = (v) => +(flipY - v + shiftY).toFixed(1);
  const out = [];

  for (const raw of contours) {
    if (!raw.length) continue;
    // Start on an on-curve point. If a contour is all off-curve (a pure circle
    // is often stored this way) the implied midpoint between the last and first
    // points is the start.
    let pts = raw;
    const firstOn = pts.findIndex((q) => q.on);
    if (firstOn > 0) pts = pts.slice(firstOn).concat(pts.slice(0, firstOn));
    let startPt;
    if (firstOn === -1) {
      const a = pts[pts.length - 1], b = pts[0];
      startPt = { x: (a.x + b.x) / 2, y: (a.y + b.y) / 2, on: true };
      pts = [startPt, ...pts];
    } else {
      startPt = pts[0];
    }

    out.push(`M${X(startPt.x)},${Y(startPt.y)}`);
    let i = 1;
    while (i <= pts.length) {
      const cur = pts[i % pts.length];
      if (cur.on) {
        out.push(`L${X(cur.x)},${Y(cur.y)}`);
        i++;
      } else {
        const next = pts[(i + 1) % pts.length];
        // Two off-curve points in a row imply an on-curve point midway.
        const endPt = next.on ? next : { x: (cur.x + next.x) / 2, y: (cur.y + next.y) / 2 };
        out.push(`Q${X(cur.x)},${Y(cur.y)} ${X(endPt.x)},${Y(endPt.y)}`);
        i += next.on ? 2 : 1;
      }
      if (i > pts.length) break;
    }
    out.push('Z');
  }
  return out.join(' ');
}

// ─── emit ────────────────────────────────────────────────────────────────
const map = JSON.parse(fs.readFileSync(mapPath, 'utf8'));
fs.mkdirSync(outDir, { recursive: true });

let ok = 0;
const failed = [];

// ── Pass one: measure each glyph's actual ink ──
//
// Every icon is centred on its OWN ink, not on its advance width, and the
// shared box is sized by the largest ink in the set.
//
// Font metrics are the wrong tool here. An advance width describes how far to
// move the pen for the next character; it says nothing about where the ink is,
// and for symbols the two routinely disagree — `backward` draws its ink 1800
// units right of where its advance implies. Trusting the metrics clipped wide
// icons flat and threw at least one across the canvas.
//
// Centring is a TRANSLATION, never a scale, so relative sizes are untouched: a
// chevron stays smaller than a bell. It only removes each glyph's arbitrary
// side bearings and baseline offset, which is exactly what an icon grid wants.
const prepared = [];
let maxInk = 0;

for (const [name, spec] of Object.entries(map)) {
  const [hex, modifier] = String(spec).split(':');
  const mirror = modifier === 'mirror';
  const cp = parseInt(hex, 16);
  const gid = gidFor(cp);
  if (!gid) { failed.push([name, `U+${hex} not in this font`]); continue; }
  const { contours } = glyphContours(gid);
  if (!contours.length) { failed.push([name, `U+${hex} has no outline`]); continue; }

  const adv = advanceOf(gid);
  const shaped = mirror
    ? contours.map((c) => c.map((pt) => ({ ...pt, x: adv - pt.x })))
    : contours;

  let minX = Infinity, maxX = -Infinity, minY = Infinity, maxY = -Infinity;
  for (const c of shaped) {
    for (const pt of c) {
      if (pt.x < minX) minX = pt.x;
      if (pt.x > maxX) maxX = pt.x;
      if (pt.y < minY) minY = pt.y;
      if (pt.y > maxY) maxY = pt.y;
    }
  }
  maxInk = Math.max(maxInk, maxX - minX, maxY - minY);
  prepared.push({ name, hex, shaped, minX, maxX, minY, maxY });
}

// One square box for the whole set, with a little air so nothing touches an edge.
const side = Math.ceil(maxInk) + 120;

// ── Pass two: emit ──
for (const { name, hex, shaped, minX, maxX, minY, maxY } of prepared) {
  // Centre this glyph's ink in the shared box. Y is flipped about maxY so the
  // top of the ink becomes the top of the drawable.
  const offsetX = (side - (maxX - minX)) / 2 - minX;
  const offsetY = (side - (maxY - minY)) / 2;
  const d = toPathData(shaped, offsetX, maxY, 0, offsetY);
  if (!d) { failed.push([name, 'empty path']); continue; }

  const xml =
    `<?xml version="1.0" encoding="utf-8"?>\n` +
    `<!-- Generated by tools/font2vector.js from ${path.basename(fontPath)} U+${hex}. Do not edit. -->\n` +
    `<vector xmlns:android="http://schemas.android.com/apk/res/android"\n` +
    `    android:width="24dp"\n` +
    `    android:height="24dp"\n` +
    `    android:viewportWidth="${side}"\n` +
    `    android:viewportHeight="${side}">\n` +
    `    <path\n` +
    `        android:pathData="${d}"\n` +
    // Black so android:tint / Compose `tint` recolours it, and nonZero because
    // TrueType contours use winding direction, not even-odd, for their holes.
    `        android:fillColor="#FF000000"\n` +
    `        android:fillType="nonZero" />\n` +
    `</vector>\n`;

  fs.writeFileSync(path.join(outDir, `${name}.xml`), xml, 'utf8');
  ok++;
}

console.log(`${ok} drawables → ${outDir}  (em ${unitsPerEm}, box ${side})`);
if (failed.length) {
  console.log(`\n${failed.length} failed:`);
  for (const [n, why] of failed) console.log(`  ${n} — ${why}`);
}
