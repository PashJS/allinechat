#!/usr/bin/env node
/**
 * Vendor Inter into the web app so it stops falling back to the system font.
 *
 *   node tools/vendor-inter.js
 *
 * ── Why self-host ───────────────────────────────────────────────────────────
 * The stylesheet came from fonts.googleapis.com and the files from
 * fonts.gstatic.com — two extra origins to resolve, connect and TLS-handshake
 * before the first glyph exists. With `font-display: swap` the page renders in
 * Segoe UI meanwhile and flips to Inter when the font lands, which is exactly
 * the "it keeps changing to the Windows font" the user sees. Where Google Fonts
 * is slow or blocked outright, the flip never happens and the app is simply in
 * Segoe UI forever.
 *
 * Served from our own origin the font arrives on the connection the page is
 * already using, so it is there for first paint and there is nothing to swap.
 *
 * ── What it fetches ─────────────────────────────────────────────────────────
 * Google's CSS is generated per user-agent; asking as a modern browser gets the
 * variable woff2 (one file covering 300–800) rather than nine static weights.
 * Every unicode subset is kept — the app ships Russian and Armenian strings, so
 * dropping cyrillic/greek would trade a font flip for missing glyphs.
 */
'use strict';

const fs = require('fs');
const path = require('path');
const https = require('https');

const ROOT = path.join(__dirname, '..');
const OUT_DIR = path.join(ROOT, 'server', 'public', 'web', 'fonts');
const CSS_OUT = path.join(OUT_DIR, 'inter.css');
const SRC = 'https://fonts.googleapis.com/css2?family=Inter:opsz,wght@14..32,300..800&display=swap';

// Chrome UA: without it Google serves ttf for "old" clients, which is ~4x the bytes.
const UA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 ' +
           '(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36';

const fetch = (url, binary) => new Promise((resolve, reject) => {
  https.get(url, { headers: { 'User-Agent': UA } }, (res) => {
    if (res.statusCode !== 200) return reject(new Error(url + ' -> HTTP ' + res.statusCode));
    const chunks = [];
    res.on('data', (c) => chunks.push(c));
    res.on('end', () => resolve(binary ? Buffer.concat(chunks) : Buffer.concat(chunks).toString('utf8')));
  }).on('error', reject);
});

(async () => {
  fs.mkdirSync(OUT_DIR, { recursive: true });
  const css = await fetch(SRC, false);

  // Each @font-face block carries its subset name in the comment above it.
  const blocks = [];
  const re = /\/\*\s*([a-z-]+)\s*\*\/\s*(@font-face\s*\{[^}]*\})/gi;
  let m;
  while ((m = re.exec(css))) blocks.push({ subset: m[1], body: m[2] });
  if (!blocks.length) throw new Error('no @font-face blocks in the Google stylesheet');

  const out = [
    '/* Inter, vendored by tools/vendor-inter.js — do not edit.',
    ' *',
    ' * Self-hosted on purpose: loading this from fonts.gstatic.com meant the app',
    ' * painted in the system font first and flipped to Inter when the third-party',
    ' * request finished — or never, where Google Fonts is blocked. Served from our',
    ' * own origin it is on the connection the page already has.',
    ' *',
    ' * One variable file per subset covers weights 300-800.',
    ' */',
    '',
  ];

  let total = 0;
  for (const b of blocks) {
    const url = (/src:\s*url\(([^)]+)\)/.exec(b.body) || [])[1];
    if (!url) { console.error('  ' + b.subset + ': no url, skipped'); continue; }
    const file = 'inter-' + b.subset + '.woff2';
    const bytes = await fetch(url, true);
    fs.writeFileSync(path.join(OUT_DIR, file), bytes);
    total += bytes.length;
    console.log('  ' + b.subset.padEnd(14) + (bytes.length / 1024).toFixed(1) + ' KB');

    const body = b.body
      .replace(/src:\s*url\([^)]+\)/, "src: url('/fonts/" + file + "')")
      // `swap`, deliberately, over `optional`. `optional` never swaps: miss the
      // ~100ms block period once and the page stays in the system font for that
      // whole load, which is the exact symptom being fixed. `swap` guarantees
      // the page ends up in Inter. The flip `swap` is blamed for came from the
      // third-party round trip, not from swap itself — same-origin and
      // preloaded, the file normally lands inside the block period, so nothing
      // is painted in the fallback at all.
      .replace(/font-display:\s*\w+/, 'font-display: swap');
    out.push('/* ' + b.subset + ' */', body.trim(), '');
  }

  fs.writeFileSync(CSS_OUT, out.join('\n'), 'utf8');
  console.log('\n' + blocks.length + ' subsets, ' + (total / 1024).toFixed(0) + ' KB total');
  console.log('→ ' + CSS_OUT);
})().catch((e) => { console.error(e.message); process.exit(1); });
