#!/usr/bin/env node
/*
 * Evaluate every glyph at every weight and render it to SVG, failing on
 * exceptions, NaN/undefined coordinates, or empty output. Run before committing.
 *   node tools/check.js
 */
'use strict';
const AG = require('../src/index');
let bad = 0;
for (const name of AG.names()) {
  for (const { id } of AG.WEIGHTS) {
    for (const mode of ['mono', 'hier', 'multi']) {
      try {
        const svg = AG.svg(name, { weight: id, mode });
        if (/NaN|undefined/.test(svg)) throw new Error('NaN/undefined in path data');
        if (!/<path/.test(svg)) throw new Error('no geometry');
      } catch (e) {
        bad++;
        console.log(`${name} @${id}/${mode}: ${e.message}`);
        break;
      }
    }
  }
}
console.log(`${AG.names().length} glyphs × ${AG.WEIGHTS.length} weights checked, ${bad} problems`);
process.exit(bad ? 1 : 0);
