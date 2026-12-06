#!/usr/bin/env node
/**
 * Search SF Symbols by name, on Windows.
 *
 *   node tools/find-icon.js paint
 *   node tools/find-icon.js "heart" --preview
 *
 * ── What the index is, and is not ───────────────────────────────────────────
 * Apple publishes no name → codepoint mapping (names live in Assets.car, the
 * codepoints in the font, and nothing joins them). This index was recovered by
 * rasterising a public set of NAMED symbol images and matching each against all
 * 8,466 font glyphs by pixel coverage.
 *
 * On a 17-symbol control set it got 16 right and one wrong — `bubble.left`
 * matched a squared bubble rather than the round one. So it is a SEARCH AID,
 * not ground truth: it narrows 8,466 glyphs down to a candidate in one step,
 * and the candidate is then confirmed by rendering it before anything ships.
 * Entries listed as `verified` were checked by eye and are exact.
 *
 * Names that exist in SF Symbols but are not in the index still get reported,
 * because knowing a symbol exists is useful even when its codepoint has to be
 * found another way.
 */
'use strict';

const fs = require('fs');
const path = require('path');

const query = process.argv[2];
if (!query) {
  console.error('usage: node tools/find-icon.js <search-term> [--preview] [--limit=20]');
  process.exit(1);
}
const wantPreview = process.argv.includes('--preview');
const limit = Number((process.argv.find((a) => a.startsWith('--limit=')) || '').split('=')[1] || 20);

const root = path.join(__dirname, '..');
const index = JSON.parse(fs.readFileSync(path.join(__dirname, 'sf-names.json'), 'utf8'));

// Every symbol name Apple ships, so a miss can be reported as "exists but
// unmapped" instead of "no such icon", which are very different answers.
let allNames = [];
try {
  const av = JSON.parse(fs.readFileSync(path.join(root, 'assets/fonts/name_availability.json'), 'utf8'));
  allNames = Object.keys(av.symbols || {});
} catch { /* optional */ }

const q = query.toLowerCase();
const score = (name) => {
  if (name === q) return 0;
  if (name.startsWith(q + '.')) return 1;
  if (name.startsWith(q)) return 2;
  if (name.includes('.' + q)) return 3;
  if (name.includes(q)) return 4;
  return -1;
};

const mapped = Object.keys(index)
  .map((n) => ({ name: n, hex: index[n], rank: score(n) }))
  .filter((r) => r.rank >= 0)
  .sort((a, b) => a.rank - b.rank || a.name.length - b.name.length || a.name.localeCompare(b.name));

const unmappedNames = allNames
  .filter((n) => score(n) >= 0 && !(n in index))
  .sort((a, b) => score(a) - score(b) || a.length - b.length)
  .slice(0, 10);

if (!mapped.length && !unmappedNames.length) {
  console.log(`nothing matching "${query}"`);
  process.exit(0);
}

if (mapped.length) {
  console.log(`${mapped.length} with a codepoint:\n`);
  for (const r of mapped.slice(0, limit)) {
    console.log(`  ${r.name.padEnd(42)} 0x${r.hex}`);
  }
  if (mapped.length > limit) console.log(`  … ${mapped.length - limit} more (--limit=${mapped.length})`);
}

if (unmappedNames.length) {
  console.log(`\n${unmappedNames.length} known to exist but not in the index:`);
  console.log('  ' + unmappedNames.join(', '));
  console.log('  → find these in tools/sf-catalog.html, or paste them through tools/chars-to-codepoints.js');
}

if (wantPreview && mapped.length) {
  // Write a probe map so the candidates can be rendered and eyeballed before
  // any of them is wired in. Verifying is the whole point of the workflow.
  const probe = {};
  for (const r of mapped.slice(0, limit)) probe['p_' + r.name.replace(/[^a-z0-9]+/gi, '_')] = r.hex;
  const out = path.join(__dirname, 'find-preview.json');
  fs.writeFileSync(out, JSON.stringify(probe, null, 2));
  console.log(`\nprobe written → ${out}`);
  console.log('  node tools/font2vector.js assets/fonts/SF-Pro.ttf tools/find-preview.json <tmp-dir>');
}
