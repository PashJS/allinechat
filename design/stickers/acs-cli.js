#!/usr/bin/env node
/*
 * ACS on the command line: turn Lottie and Telegram stickers into ACS, build packs, take packs
 * apart into stickers that stand alone, and look inside any ACS file.
 *
 *   node acs-cli.js convert <in.tgs|in.json> [out.acs] [--loop N|none] [--lenient]
 *   node acs-cli.js pack <out dir> <stickers...> [--library old.acsl]   .tgs, .json or .acs in, pack.acsl + each .acs out
 *   node acs-cli.js unpack <pack dir> [out dir]                          every sticker of a pack as a standalone .acs
 *   node acs-cli.js info <file.acs> [pack.acsl]
 *
 * Needs Node 18 or later and nothing else. ACS Studio (studio/) does the same in a browser.
 */
'use strict';
const fs = require('fs'), path = require('path');
const E = require('./acs-encoder.js');

const kb = n => (n < 1024 ? `${n} B` : `${(n / 1024).toFixed(1)} KB`);
const isAcs = b => b[0] === 65 && b[1] === 67 && b[2] === 83;
const isLib = b => b[0] === 65 && b[1] === 67 && b[2] === 76;

function options(args) {
  const opts = {}, rest = [];
  for (let k = 0; k < args.length; k++) {
    if (args[k] === '--lenient') opts.lenient = true;
    else if (args[k] === '--loop') opts.loop = args[++k] === 'none' ? 'none' : Number(args[k]);
    else if (args[k] === '--library') opts.library = args[++k];
    else rest.push(args[k]);
  }
  return { opts, rest };
}

/** A sticker file (.acs, .tgs or Lottie .json) as the encoder's structure. */
async function load(file, opts, library) {
  const bytes = fs.readFileSync(file);
  if (isAcs(bytes)) return { sticker: await E.decode(bytes, library), warnings: [], from: bytes.length };
  const r = await E.fromFile(bytes, opts);
  return Object.assign(r, { from: bytes.length });
}

function report(e) {
  if (e instanceof E.AcsConvertError) {
    console.error('Cannot convert this exactly:');
    for (const m of e.errors) console.error('  - ' + m);
    console.error('Add --lenient to convert it anyway, leaving those out.');
  } else console.error(e.message || e);
  process.exitCode = 1;
}

async function main() {
  const [cmd, ...args] = process.argv.slice(2);
  const { opts, rest } = options(args);
  if (cmd === 'convert' && rest.length) {
    const input = rest[0], out = rest[1] || input.replace(/\.(tgs|json)$/i, '') + '.acs';
    const { sticker, warnings, from } = await load(input, opts);
    const bytes = await E.encode(sticker);
    fs.writeFileSync(out, bytes);
    for (const w of warnings) console.warn('note: ' + w);
    console.log(`${out}  ${kb(bytes.length)}  (${path.basename(input)}: ${kb(from)})  ${sticker.width}x${sticker.height}, ` +
      `${sticker.frames} frames at ${sticker.fps} fps, loops from frame ${sticker.loop}`);
  } else if (cmd === 'pack' && rest.length > 1) {
    const [out, ...files] = rest;
    const oldLib = opts.library ? await E.decodeLibrary(fs.readFileSync(opts.library)) : null;
    const stickers = [];
    for (const f of files) {
      const s = await load(f, opts, oldLib);
      for (const w of s.warnings) console.warn(`note (${path.basename(f)}): ${w}`);
      stickers.push({ name: path.basename(f).replace(/\.(tgs|json|acs)$/i, ''), sticker: s.sticker });
    }
    const lib = E.buildLibrary(stickers.map(s => s.sticker)), libBytes = await lib.bytes();
    fs.mkdirSync(out, { recursive: true });
    fs.writeFileSync(path.join(out, 'pack.acsl'), libBytes);
    console.log(`pack.acsl  ${kb(libBytes.length)}  (${lib.paths.length} shapes, ${lib.paints.length} paints shared)`);
    let total = libBytes.length;
    for (const s of stickers) {
      const bytes = await E.encode(s.sticker, { library: lib });
      fs.writeFileSync(path.join(out, s.name + '.acs'), bytes);
      total += bytes.length;
      console.log(`${(s.name + '.acs').padEnd(24)} ${kb(bytes.length)}`);
    }
    console.log(`the pack: ${kb(total)} with its library`);
  } else if (cmd === 'unpack' && rest.length) {
    const dir = rest[0], out = rest[1] || path.join(dir, 'standalone');
    const libFile = fs.readdirSync(dir).find(f => f.endsWith('.acsl'));
    const lib = libFile ? await E.decodeLibrary(fs.readFileSync(path.join(dir, libFile))) : null;
    fs.mkdirSync(out, { recursive: true });
    for (const f of fs.readdirSync(dir).filter(f => f.endsWith('.acs')).sort()) {
      const bytes = await E.encode(await E.decode(fs.readFileSync(path.join(dir, f)), lib));
      fs.writeFileSync(path.join(out, f), bytes);
      console.log(`${f.padEnd(24)} ${kb(bytes.length)} on its own`);
    }
  } else if (cmd === 'info' && rest.length) {
    const bytes = fs.readFileSync(rest[0]);
    if (isLib(bytes)) {
      const lib = await E.decodeLibrary(bytes);
      console.log(`pack library ${lib.id.toString(16).padStart(8, '0')}: ${lib.paths.length} shapes, ${lib.paints.length} paints`);
      return;
    }
    const h = E.header(bytes);
    const lib = rest[1] ? await E.decodeLibrary(fs.readFileSync(rest[1])) : null;
    const s = await E.decode(bytes, lib), st = E.stats(s);
    console.log(`${h.width}x${h.height}, ${h.fps} fps, ${h.frames} frames (${(h.frames / h.fps).toFixed(2)} s), ` +
      (h.loop >= h.frames ? 'no loop' : h.loop ? `plays frames 0-${h.loop} once, then loops ${h.loop}-${h.frames}` : 'loops') +
      (h.library !== null ? `; uses pack library ${h.library.toString(16).padStart(8, '0')}` : '; standalone'));
    console.log(`${kb(bytes.length)}: ${st.groups} groups, ${st.shapes} shapes, ${st.paths} paths, ${st.paints} paints, ${st.tracks} tracks (${st.keys} keys)`);
  } else {
    console.log(fs.readFileSync(__filename, 'utf8').split('*/')[0].replace(/^#!.*\n\/\*\n?/, '').replace(/^ \* ?/gm, '').trimEnd());
    process.exitCode = cmd ? 1 : 0;
  }
}

main().catch(report);
