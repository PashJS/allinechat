#!/usr/bin/env node
/**
 * Turn SF Symbol characters pasted from the SF Symbols app into codepoints.
 *
 *   node tools/chars-to-codepoints.js pasted.txt [--names name1,name2,…]
 *
 * ── Why this exists ─────────────────────────────────────────────────────────
 * There is no published mapping from an SF Symbol's NAME to its private-use
 * codepoint, and it cannot be recovered reliably: macOS renders symbols by name
 * from Assets.car while the font encodes them separately, and nothing joins the
 * two. Five automated attempts at reconstructing it — the CoreGlyphs plists,
 * the alphabetical name list, published tables, vector matching, raster
 * matching — either failed to align or produced matches too ambiguous to trust.
 *
 * But the SF Symbols app WILL hand over the character: select a symbol, ⌘C, and
 * the clipboard holds the actual glyph. Pasting a batch of those into a file and
 * running this converts them to codepoints exactly, with no guessing anywhere in
 * the chain. Searching by name happens in Apple's own app, which is the one
 * place the names definitively live.
 *
 * Input can be one symbol per line, or all of them run together — the file is
 * read by codepoint, so whitespace and line breaks are simply skipped.
 */
'use strict';

const fs = require('fs');

const file = process.argv[2];
if (!file) {
  console.error('usage: node tools/chars-to-codepoints.js <file-with-pasted-symbols> [--names a,b,c]');
  process.exit(1);
}

const namesArg = (process.argv.find((a) => a.startsWith('--names=')) || '').split('=')[1];
const names = namesArg ? namesArg.split(',').map((s) => s.trim()) : [];

const text = fs.readFileSync(file, 'utf8');

const found = [];
for (const ch of text) {              // iterates by codepoint, not UTF-16 unit
  const cp = ch.codePointAt(0);
  // Only the private-use planes: everything else in the file is punctuation,
  // whitespace or a stray label, and should be ignored rather than reported.
  const isPua = (cp >= 0xe000 && cp <= 0xf8ff) || cp >= 0xf0000;
  if (isPua) found.push(cp);
}

if (!found.length) {
  console.error(
    'No symbol characters found.\n' +
    'In the SF Symbols app: select a symbol, press ⌘C, paste into a plain-text\n' +
    'file (TextEdit → Format → Make Plain Text), and save it as UTF-8.'
  );
  process.exit(1);
}

console.log(`${found.length} symbol${found.length === 1 ? '' : 's'} found\n`);

const map = {};
found.forEach((cp, i) => {
  const hex = cp.toString(16).toUpperCase();
  const name = names[i];
  if (name) map['ic_sf_' + name.replace(/[^a-z0-9]+/gi, '_').toLowerCase()] = hex;
  console.log(`  U+${hex}${name ? '   ' + name : ''}`);
});

if (Object.keys(map).length) {
  console.log('\nAdd to tools/sf-icon-map.json:\n');
  console.log(JSON.stringify(map, null, 2));
} else {
  console.log(
    '\nPass --names=first,second,… in the same order as the symbols were pasted\n' +
    'to get a ready-made block for tools/sf-icon-map.json.'
  );
}
