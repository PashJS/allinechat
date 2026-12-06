#!/usr/bin/env node
/**
 * Mirror a font2vector drawable left-to-right into another one.
 *
 *   node tools/mirror-drawable.js <in.xml> <out.xml> [note]
 *
 * Why: tools/sf-icon-map.json once mapped ic_sf_chevron_right to chevron.LEFT's
 * codepoint, so every right chevron on the web pointed left. The font the set was
 * cut from (SF-Pro-860.ttf, a 3298-unit grid) isn't in the repo any more, and a
 * fresh cut from SF-Pro.ttf would not match the rest of the set's weight. The
 * exact mirror of chevron.left IS chevron.right, so that is what this writes.
 * font2vector paths are absolute M / L / Q / Z with "x,y" pairs.
 */
'use strict';
const fs = require('fs');
const [inFile, outFile, note = 'mirrored'] = process.argv.slice(2);
if (!inFile || !outFile) { console.error('usage: node tools/mirror-drawable.js <in.xml> <out.xml> [note]'); process.exit(1); }
const xml = fs.readFileSync(inFile, 'utf8');
const w = Number((/android:viewportWidth="([\d.]+)"/.exec(xml) || [])[1]);
if (!w) { console.error('no viewportWidth'); process.exit(1); }
const out = xml
  .replace(/<!--[^>]*-->/, `<!-- ${note} by tools/mirror-drawable.js from ${require('path').basename(inFile)}. Do not edit. -->`)
  .replace(/android:pathData="([^"]+)"/g, (_, d) =>
    'android:pathData="' + d.replace(/(-?[\d.]+),(-?[\d.]+)/g, (__, x, y) => {
      const m = Math.round((w - Number(x)) * 100) / 100;
      return `${m},${y}`;
    }) + '"');
fs.writeFileSync(outFile, out);
console.log('wrote', outFile);
