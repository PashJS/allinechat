// The package is `"type": "module"`, so every .js under it is ESM by default —
// including the CommonJS build, which Node would then refuse to require(). A
// nested package.json flips that back for one directory. Without this file the
// package installs fine and then fails on `require("@alline/sdk")`, which is
// exactly the kind of break that only shows up in someone else's project.
import { writeFileSync, mkdirSync, copyFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = dirname(dirname(fileURLToPath(import.meta.url)));
const cjs = join(root, 'dist', 'cjs');
mkdirSync(cjs, { recursive: true });
writeFileSync(join(cjs, 'package.json'), JSON.stringify({ type: 'commonjs' }, null, 2) + '\n');
console.log('wrote dist/cjs/package.json (type: commonjs)');

// The ESM build is also served from the Alline host as /sdk/alline.js, so a
// plain HTML page with no bundler can `import` it. Copied here rather than kept
// by hand: two copies of an SDK that drift apart is a bug nobody can reproduce.
const web = join(root, '..', 'server', 'public', 'sdk');
mkdirSync(web, { recursive: true });
copyFileSync(join(root, 'dist', 'esm', 'index.js'), join(web, 'alline.js'));
copyFileSync(join(root, 'dist', 'esm', 'index.d.ts'), join(web, 'alline.d.ts'));
console.log('copied ESM build → server/public/sdk/alline.js');
