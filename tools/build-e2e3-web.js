// Build the web copy of the E2E3 protocol core.
//
//   cd server && npx tsc && cd .. && node tools/build-e2e3-web.js
//
// The browser runs the COMPILED server module, wrapped — not a port, not a
// rewrite. server/dist/e2e3.js is the file the conformance suite and the frozen
// vectors are checked against, so what ships to the web is exactly what was
// tested. It has no require() and no Node globals (base64 goes through
// btoa/atob, crypto through WebCrypto), which is what makes this safe; the
// build refuses to emit if either creeps back in.

const fs = require('fs');
const path = require('path');

const SRC = path.join(__dirname, '..', 'server', 'dist', 'e2e3.js');
const OUT = path.join(__dirname, '..', 'server', 'public', 'web', 'e2e3.js');

const src = fs.readFileSync(SRC, 'utf8');

const problems = [];
if (/\brequire\s*\(/.test(src)) problems.push('contains require()');
if (/\bBuffer\s*\./.test(src)) problems.push('uses Node Buffer');
if (/\bprocess\s*\./.test(src)) problems.push('uses Node process');
if (problems.length) {
  console.error('refusing to build e2e3 for the web: ' + problems.join(', '));
  process.exit(1);
}

const body = src.replace(/\/\/# sourceMappingURL=.*$/m, '');
const out =
  '/* Generated from server/src/e2e3.ts by tools/build-e2e3-web.js — do not edit.\n' +
  ' * This is the same compiled module the E2E3 conformance suite and test\n' +
  ' * vectors run against; the browser gets exactly what was tested. */\n' +
  '(function () {\n' +
  '  var exports = {};\n' +
  body + '\n' +
  '  window.E2E3 = exports;\n' +
  '})();\n';

fs.writeFileSync(OUT, out);
console.log('wrote ' + path.relative(process.cwd(), OUT) + ' (' + out.length + ' bytes)');
