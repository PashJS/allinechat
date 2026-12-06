#!/usr/bin/env node
/*
 * Contact sheet for eyeballing glyphs while designing them.
 *   node tools/sheet.js out.png [filter] [--weights] [--size N] [--mode mono|hier|palette|multi]
 * filter: a category name, a comma list of names, or a regex (/.../).
 */
'use strict';
const path = require('path');
const AG = require('../src/index');
const args = process.argv.slice(2);
const out = args[0];
const opt = (n, d) => { const i = args.indexOf(n); return i >= 0 ? args[i + 1] : d; };
const flag = (n) => args.includes(n);
const filter = args[1] && !args[1].startsWith('--') ? args[1] : '';
let names = AG.names();
if (filter) {
  if (filter.startsWith('/')) { const re = new RegExp(filter.slice(1, -1)); names = names.filter((n) => re.test(n)); }
  else if (AG.CATS.includes(filter)) names = names.filter((n) => AG.info(n).cat === filter);
  else if (filter.startsWith('=')) { const set = new Set(filter.slice(1).split(',')); names = names.filter((n) => set.has(n)); }
  else { const set = filter.split(','); names = names.filter((n) => set.some((s) => n === s || n.startsWith(s + '.'))); }
}
const size = +opt('--size', 48);
const mode = opt('--mode', 'mono');
const weights = flag('--weights') ? AG.WEIGHTS.map((w) => w.id) : [opt('--weight', 'regular')];
const cols = +opt('--cols', weights.length > 1 ? 9 : 10);
const colors = ['#1c1c1e', '#2F7BF5', '#FF8C1A'];
let cells = '';
for (const n of names) for (const w of weights) {
  cells += `<div class="c"><div class="g">${AG.svg(n, { weight: w, mode, size, color: '#1c1c1e', colors })}</div><div class="n">${weights.length > 1 ? w + ' ' : ''}${n}</div></div>`;
}
const html = `<!doctype html><html><head><style>
body{margin:0;background:#fff;font:10px -apple-system,Inter,Helvetica,sans-serif;color:#555}
.w{display:grid;grid-template-columns:repeat(${cols},1fr);gap:0;}
.c{border-right:1px solid #eee;border-bottom:1px solid #eee;padding:10px 4px 6px;text-align:center}
.g{height:${size}px;display:flex;justify-content:center;background:
 linear-gradient(#f2f6ff,#f2f6ff) center/ ${size}px ${size}px no-repeat}
.n{margin-top:6px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
</style></head><body><div class="w">${cells}</div></body></html>`;
(async () => {
  const { chromium } = require('playwright');
  const b = await chromium.launch();
  const p = await b.newPage({ viewport: { width: cols * (size + 70), height: 400 }, deviceScaleFactor: 1 });
  await p.setContent(html);
  await p.screenshot({ path: out, fullPage: true });
  await b.close();
  console.log(names.length + ' glyphs →', out);
})();
