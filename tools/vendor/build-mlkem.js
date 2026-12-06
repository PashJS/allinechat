// Bundle ML-KEM-768 into ONE vendored file used by the web client AND the Node
// reference tests, so both run byte-identical code:
//
//   cd tools/vendor && npm install && node build-mlkem.js
//
// Output: server/public/web/mlkem.js (not minified — auditable) and its SHA-256
// in tools/vendor/mlkem.sha256. Rebuilding with the same pinned versions must
// reproduce the same hash; a different hash means the input changed.
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');
const esbuild = require('esbuild');

const out = path.join(__dirname, '..', '..', 'server', 'public', 'web', 'mlkem.js');
esbuild.buildSync({
  entryPoints: [path.join(__dirname, 'mlkem-entry.js')],
  bundle: true,
  format: 'iife',
  platform: 'neutral',
  target: 'es2020',
  minify: false,
  legalComments: 'inline',
  banner: { js: '/* Vendored by tools/vendor/build-mlkem.js from @noble/post-quantum 0.7.1 (MIT, Paul Miller). Do not edit. */' },
  outfile: out,
});
const hash = crypto.createHash('sha256').update(fs.readFileSync(out)).digest('hex');
fs.writeFileSync(path.join(__dirname, 'mlkem.sha256'), hash + '  server/public/web/mlkem.js\n');
console.log('wrote ' + path.relative(process.cwd(), out) + ' (' + fs.statSync(out).size + ' bytes) sha256 ' + hash);
