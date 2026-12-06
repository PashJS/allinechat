/*
 * Node entry point: the engine with every glyph file registered, in catalogue
 * order. The browser gallery inlines the same files in the same order.
 */
'use strict';
const AG = require('./engine');

const FILES = [
  'communication',
  'people',
  'objects',
  'devices',
  'media',
  'nature',
  'time',
  'editing',
  'commerce',
  'home',
  'transport',
  'layout',
  'arrows',
  'indicators',
];

const fs = require('fs');
const path = require('path');
for (const f of FILES) {
  if (fs.existsSync(path.join(__dirname, 'glyphs', f + '.js'))) require('./glyphs/' + f)(AG);
}

module.exports = AG;
module.exports.FILES = FILES;
