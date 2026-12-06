/**
 * Alline Mini Apps — build.
 *
 * Produces three artifacts:
 *
 *   dist/alline-sdk.js       injected into the sandbox, before the Mini App bundle
 *   dist/alline-runtime.js   the host side: launcher + bridge + DOM renderer
 *   dist/alline-runtime.css  the component styles
 *
 * Plus any example Mini App under examples/, bundled exactly the way the real
 * toolchain will bundle a developer's project — so the sample path and the shipping
 * path never diverge.
 *
 *   node build.js            build once
 *   node build.js --watch    rebuild on change (used by live preview)
 */

const esbuild = require('esbuild');
const fs = require('fs');
const path = require('path');

const ROOT = __dirname;
const DIST = path.join(ROOT, 'dist');
const watch = process.argv.includes('--watch');

const shared = {
  bundle: true,
  target: ['es2020'],
  logLevel: 'info',
  // Never minified: every published bundle is read by a human reviewer in Alline
  // Advice, and unreadable code cannot be approved. Size is not the constraint —
  // a Mini App ships over the same connection as a chat photo.
  minify: false,
};

/** The SDK the guest runs. An IIFE, because it is injected as a raw <script>. */
const sdkBuild = {
  ...shared,
  entryPoints: [path.join(ROOT, 'sdk/src/entry.ts')],
  outfile: path.join(DIST, 'alline-sdk.js'),
  format: 'iife',
  platform: 'browser',
};

/** The host runtime, exposed as a global for the WebView page to call. */
const runtimeBuild = {
  ...shared,
  entryPoints: [path.join(ROOT, 'runtime/src/index.ts')],
  outfile: path.join(DIST, 'alline-runtime.js'),
  format: 'iife',
  globalName: 'AllineRuntime',
  platform: 'browser',
};

function exampleBuilds() {
  const dir = path.join(ROOT, 'examples');
  if (!fs.existsSync(dir)) return [];
  return fs
    .readdirSync(dir, { withFileTypes: true })
    .filter((e) => e.isDirectory() && fs.existsSync(path.join(dir, e.name, 'app.js')))
    .map((e) => ({
      ...shared,
      entryPoints: [path.join(dir, e.name, 'app.js')],
      outfile: path.join(DIST, 'examples', `${e.name}.js`),
      format: 'iife',
      platform: 'browser',
    }));
}

function copyCss() {
  fs.mkdirSync(DIST, { recursive: true });
  fs.copyFileSync(path.join(ROOT, 'runtime/src/styles.css'), path.join(DIST, 'alline-runtime.css'));
}

async function main() {
  fs.mkdirSync(DIST, { recursive: true });
  const configs = [sdkBuild, runtimeBuild, ...exampleBuilds()];

  if (!watch) {
    await Promise.all(configs.map((c) => esbuild.build(c)));
    copyCss();
    console.log('Alline Mini Apps: build complete →', path.relative(process.cwd(), DIST));
    return;
  }

  const contexts = await Promise.all(configs.map((c) => esbuild.context(c)));
  await Promise.all(contexts.map((c) => c.watch()));
  copyCss();
  fs.watch(path.join(ROOT, 'runtime/src/styles.css'), () => {
    copyCss();
    console.log('styles.css copied');
  });
  console.log('Alline Mini Apps: watching for changes…');
}

main().catch((err) => {
  console.error(err);
  process.exit(1);
});
