/**
 * Alline Mini Apps — icon codegen.
 *
 * Writes runtime/src/icons.ts: the SF Symbols geometry for every name in the
 * registry's ICONS table, copied from the web client's sficons.js (itself
 * generated from the Android vector drawables). The runtime cannot load
 * sficons.js — it also runs in the Alline Dev simulator and the VS Code preview,
 * where that file does not exist — so it carries just the glyphs Mini Apps may
 * name. Nothing here is drawn by hand.
 *
 *   npm run codegen   (runs this and the Kotlin codegen)
 */

import { ICONS } from '../sdk/src/registry';

declare const require: ((id: string) => any) & { main?: unknown };
declare const __dirname: string;

const fs = require('fs');
const path = require('path');

// The web client moved to Alline Glyphs and no longer ships sficons.js; point
// SFICONS at a copy (e.g. `git show 2821079^:server/public/web/sficons.js`) to
// regenerate. The SF geometry here is what Mini App icons have always drawn.
declare const process: { exit(code: number): never; env: Record<string, string | undefined> };
const SRC = process.env.SFICONS || path.resolve(__dirname, '../../server/public/web/sficons.js');
const OUT = path.resolve(__dirname, '../runtime/src/icons.ts');

const text: string = fs.readFileSync(SRC, 'utf8');
const viewport = Number((text.match(/const SF_VIEWPORT = (\d+);/) || [])[1]);
const pathsJson = (text.match(/const SF_PATHS = (\{.*?\});\n/s) || [])[1];
if (!viewport || !pathsJson) {
  console.error('codegen-icons: could not read SF_VIEWPORT / SF_PATHS from ' + SRC);
  process.exit(1);
}
const all: Record<string, string[]> = JSON.parse(pathsJson);

// Glyphs Alline's own controls use (the video player). Not names a Mini App can
// ask for — they only ever appear inside components Alline draws.
const INTERNAL = ['playFill', 'pauseFill', 'speakerWave', 'speakerSlash', 'arrowUpLeftAndArrowDownRight'];

const symbols: Record<string, string[]> = {};
const missing: string[] = [];
for (const [name, symbol] of [...Object.entries(ICONS), ...INTERNAL.map((s) => [s, s])]) {
  if (!all[symbol]) missing.push(`${name} → ${symbol}`);
  // Whole units of a 3080 box are 1/128 px at 24 px — the decimals only cost bytes.
  else symbols[symbol] = all[symbol].map((d) => d.replace(/-?\d+\.\d+/g, (n) => String(Math.round(Number(n)))));
}
if (missing.length) {
  console.error('codegen-icons: no SF geometry for ' + missing.join(', '));
  process.exit(1);
}

const out = `/**
 * GENERATED FILE — DO NOT EDIT.
 *
 * Produced by miniapps/tools/codegen-icons.ts from the registry's ICONS table and
 * server/public/web/sficons.js. Run \`npm run codegen\` after changing either.
 */

export const ICON_VIEWPORT = ${viewport};

/** Icon name a Mini App uses → SF Symbol. */
export const ICON_SYMBOLS: Record<string, string> = ${JSON.stringify(ICONS)};

/** SF Symbol → its path data. */
export const ICON_PATHS: Record<string, string[]> = ${JSON.stringify(symbols)};
`;
fs.writeFileSync(OUT, out, 'utf8');
console.log(`wrote runtime/src/icons.ts (${Object.keys(ICONS).length} names, ${Object.keys(symbols).length} glyphs, ${Math.round(out.length / 1024)} KB)`);
