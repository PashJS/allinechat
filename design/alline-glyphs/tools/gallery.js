#!/usr/bin/env node
/*
 * Build the gallery: inline the engine and every glyph file (in catalogue
 * order) into gallery/template.html, so the page renders exactly what the
 * exports ship.
 *   node tools/gallery.js [out.html]     (default: gallery/index.html)
 */
'use strict';
const fs = require('fs');
const path = require('path');
const root = path.join(__dirname, '..');
const { FILES } = require('../src/index');
const out = process.argv[2] || path.join(root, 'gallery', 'index.html');

const parts = [fs.readFileSync(path.join(root, 'src', 'engine.js'), 'utf8')];
for (const f of FILES) {
  const p = path.join(root, 'src', 'glyphs', f + '.js');
  if (fs.existsSync(p)) parts.push(fs.readFileSync(p, 'utf8'));
}
const src = parts.join('\n;\n').replace(/<\/script/gi, '<\\/script');
const html = fs.readFileSync(path.join(root, 'gallery', 'template.html'), 'utf8').replace('/*__SOURCES__*/', () => src);
fs.writeFileSync(out, html);
console.log(`gallery → ${out} (${(html.length / 1024).toFixed(0)} KB)`);
