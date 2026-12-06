#!/usr/bin/env node
/**
 * SVG → Android vector drawable, in bulk.
 *
 * Android Studio's Vector Asset dialog does one file at a time, and `vd-tool`
 * is not installed with this SDK. Importing a few hundred symbols by hand is
 * not a plan, so this does the whole folder.
 *

 *   node tools/svg2vector.js <src-folder> [dest-folder] [--size 24] [--prefix ic_] [--weight Regular-M]
 *
 * Defaults to app/src/main/res/drawable.
 *
 * WHAT IT HANDLES: the shape of icon SVGs — a viewBox, one or more <path d="">,
 * and fill-rule. That is what essentially every icon set exports.
 *
 * WHAT IT REFUSES: strokes, groups with transforms, masks, clip paths, gradients
 * and <use>. Those need real geometry work, and a converter that quietly dropped
 * them would produce a drawable that looks almost right — the worst outcome,
 * because you would ship it. Anything it cannot do faithfully is SKIPPED and
 * listed at the end, so you can fix those few by hand.
 */
'use strict';

const fs = require('fs');
const path = require('path');

const args = process.argv.slice(2);
const flag = (name, fallback) => {
  const i = args.indexOf(name);
  return i >= 0 && args[i + 1] ? args[i + 1] : fallback;
};
const positional = args.filter((a, i) => !a.startsWith('--') && !String(args[i - 1] || '').startsWith('--'));

const SRC = positional[0];
const DEST = positional[1] || path.join('app', 'src', 'main', 'res', 'drawable');
const SIZE = Number(flag('--size', '24'));
const PREFIX = flag('--prefix', 'ic_');
// Which weight to pull out of an SF Symbols export. Regular-M is the one that
// matches the rest of this app's icons.
const WEIGHT = flag('--weight', 'Regular-M');

if (!SRC) {
  console.error('usage: node tools/svg2vector.js <src-folder> [dest-folder] [--size 24] [--prefix ic_]');
  process.exit(1);
}

/** Android resource names: lowercase, digits and underscore only, not leading with a digit. */
function resName(file) {
  const base = path.basename(file, path.extname(file));
  let name = base
    .replace(/([a-z0-9])([A-Z])/g, '$1_$2')   // camelCase → camel_case
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, '_')
    .replace(/^_+|_+$/g, '');
  if (/^\d/.test(name)) name = 'n' + name;
  return PREFIX + name;
}

const attr = (tag, name) => {
  const m = new RegExp(`\\b${name}\\s*=\\s*"([^"]*)"`, 'i').exec(tag);
  return m ? m[1] : null;
};

// Things that change the rendered result and that this tool does not translate.
const UNSUPPORTED = [
  [/<(g|use|mask|clipPath|linearGradient|radialGradient|filter|image|text)\b/i, 'contains $1'],
  [/\bstroke\s*=\s*"(?!none")/i, 'uses stroke'],
  [/\btransform\s*=/i, 'uses transform'],
];

/**
 * Reduce an SF Symbols app export to the one weight we want.
 *
 * "File → Export Symbol" does not produce a plain icon: it produces a TEMPLATE
 * containing every weight (Ultralight through Black) side by side, plus guide
 * lines and margin annotations. Converting it whole would stack nine copies of
 * the symbol on top of each other with rulers through them.
 *
 * The weights live in <g id="Regular-M">, <g id="Bold-S"> and so on, so the
 * wanted one is selected by id and everything else — including the "Notes" and
 * "Guides" groups — is discarded.
 */
function extractSymbolWeight(svg, weight) {
  // Escaped for RegExp-from-string: \\b and \\s are backslash-b / backslash-s in
  // the pattern, not a backspace and a space.
  const re = new RegExp('<g[^>]*\\bid="' + weight + '"[^>]*>([\\s\\S]*?)</g>', 'i');
  const m = re.exec(svg);
  if (!m) return null;
  const viewBox = /viewBox\s*=\s*"([^"]+)"/i.exec(svg);
  // Rebuild a minimal SVG around just that group so the rest of the pipeline
  // sees an ordinary single-symbol file.
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="${viewBox ? viewBox[1] : '0 0 100 100'}">${m[1]}</svg>`;
}

function convert(svg, file) {
  // An SF Symbols export announces itself; a hand-made icon SVG has no such
  // group and is converted as-is.
  const weighted = extractSymbolWeight(svg, WEIGHT);
  if (weighted) svg = weighted;

  for (const [re, why] of UNSUPPORTED) {
    const m = re.exec(svg);
    if (m) return { skip: why.replace('$1', m[1] || '') };
  }

  const viewBox = /viewBox\s*=\s*"([^"]+)"/i.exec(svg);
  if (!viewBox) return { skip: 'no viewBox' };
  const [minX, minY, vbW, vbH] = viewBox[1].trim().split(/[\s,]+/).map(Number);
  if (![minX, minY, vbW, vbH].every(Number.isFinite)) return { skip: 'unreadable viewBox' };
  // A non-zero origin would shift every path; translating it needs a group.
  if (minX !== 0 || minY !== 0) return { skip: `viewBox origin ${minX},${minY} is not 0,0` };

  const paths = [];
  const re = /<path\b([^>]*)\/?>/gi;
  let m;
  while ((m = re.exec(svg))) {
    const tag = m[1];
    const d = attr(tag, 'd');
    if (!d) continue;
    const fill = (attr(tag, 'fill') || '').trim().toLowerCase();
    if (fill === 'none') continue;   // an invisible path is not an error, just nothing
    const rule = (attr(tag, 'fill-rule') || attr(tag, 'fillRule') || '').toLowerCase();
    paths.push({ d: d.replace(/\s+/g, ' ').trim(), evenOdd: rule === 'evenodd' });
  }
  if (!paths.length) return { skip: 'no filled <path>' };

  const body = paths
    .map(
      (p) =>
        `    <path\n` +
        `        android:pathData="${p.d.replace(/"/g, '&quot;')}"\n` +
        // Black, so android:tint and Compose's `tint` recolour it. A baked-in
        // colour is the single most common reason an imported icon ignores the theme.
        `        android:fillColor="#FF000000"` +
        (p.evenOdd ? `\n        android:fillType="evenOdd"` : '') +
        ` />`,
    )
    .join('\n');

  return {
    xml:
      `<?xml version="1.0" encoding="utf-8"?>\n` +
      `<!-- Generated by tools/svg2vector.js from ${path.basename(file)}. Do not edit. -->\n` +
      `<vector xmlns:android="http://schemas.android.com/apk/res/android"\n` +
      `    android:width="${SIZE}dp"\n` +
      `    android:height="${SIZE}dp"\n` +
      `    android:viewportWidth="${vbW}"\n` +
      `    android:viewportHeight="${vbH}">\n` +
      `${body}\n` +
      `</vector>\n`,
  };
}

const files = fs.readdirSync(SRC).filter((f) => f.toLowerCase().endsWith('.svg'));
if (!files.length) {
  console.error(`no .svg files in ${SRC}`);
  process.exit(1);
}
fs.mkdirSync(DEST, { recursive: true });

const written = [];
const skipped = [];
const seen = new Map();

for (const file of files) {
  const svg = fs.readFileSync(path.join(SRC, file), 'utf8');
  const name = resName(file);
  if (seen.has(name)) {
    skipped.push([file, `name collides with ${seen.get(name)}`]);
    continue;
  }
  const out = convert(svg, file);
  if (out.skip) {
    skipped.push([file, out.skip]);
    continue;
  }
  seen.set(name, file);
  fs.writeFileSync(path.join(DEST, name + '.xml'), out.xml, 'utf8');
  written.push(name);
}

console.log(`${written.length} written → ${DEST}`);
if (skipped.length) {
  console.log(`\n${skipped.length} skipped — convert these by hand (Vector Asset dialog):`);
  for (const [file, why] of skipped) console.log(`  ${file} — ${why}`);
}
if (written.length) {
  console.log('\nReference them through AppIcons, never R.drawable directly:');
  console.log(`  val Foo: ImageVector\n      @Composable get() = ImageVector.vectorResource(R.drawable.${written[0]})`);
}
