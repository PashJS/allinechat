/**
 * Stage the built Mini App runtime + example apps into the web client.
 *
 *   miniapps/dist/*            →  server/public/web/miniapps/
 *   miniapps/examples/x/       →  server/public/web/miniapps/apps/x.{js,json}
 *                              →  server/public/web/miniapps/index.json
 *
 * The web client cannot enumerate a directory the way the Android client reads
 * its assets folder, so the catalog is generated here instead of hardcoded in
 * home.js. Adding an example and re-running this is the whole publish step for
 * a built-in app.
 *
 *   node miniapps/sync-web.js      (run `npm run build` in miniapps/ first)
 */
const fs = require('fs');
const path = require('path');

const ROOT = __dirname;
const DIST = path.join(ROOT, 'dist');
const EXAMPLES = path.join(ROOT, 'examples');
const OUT = path.join(ROOT, '../server/public/web/miniapps');
// Android reads the same runtime and the same published apps out of its assets
// folder. Staging both from here is what keeps the two clients from drifting —
// copying by hand already shipped an APK with a bundle but no manifest.
const ANDROID = path.join(ROOT, '../app/src/main/assets/miniapps');
// The VS Code extension bundles the runtime too, so its LIVE preview runs the
// same code as a device rather than an approximation of it.
const VSCODE = path.join(ROOT, '../vscode-extension/media');
// Alline Dev's in-browser Simulator runs the same runtime as a device, for the
// same reason the VS Code preview does: a simulator that approximates the
// runtime tells you your app works when it does not.
const DEVCONSOLE = path.join(ROOT, '../server/public/dev');
const APPS = path.join(OUT, 'apps');

function copy(from, to) {
  fs.mkdirSync(path.dirname(to), { recursive: true });
  fs.copyFileSync(from, to);
  console.log('  ' + path.relative(path.join(ROOT, '..'), to));
}

const ANDROID_APPS = path.join(ANDROID, 'examples');
fs.mkdirSync(APPS, { recursive: true });
fs.mkdirSync(ANDROID_APPS, { recursive: true });
// Unpublished apps must not linger in assets from an earlier run.
for (const f of fs.readdirSync(ANDROID_APPS)) fs.unlinkSync(path.join(ANDROID_APPS, f));

console.log('runtime:');
for (const f of ['alline-runtime.js', 'alline-runtime.css', 'alline-sdk.js']) {
  const src = path.join(DIST, f);
  if (!fs.existsSync(src)) {
    console.error('MISSING ' + src + ' — run `npm run build` in miniapps/ first.');
    process.exit(1);
  }
  copy(src, path.join(OUT, f));
  copy(src, path.join(ANDROID, f));
  if (fs.existsSync(VSCODE)) copy(src, path.join(VSCODE, f));
  if (fs.existsSync(DEVCONSOLE)) copy(src, path.join(DEVCONSOLE, f));
}

console.log('apps:');
const catalog = [];
for (const dir of fs.readdirSync(EXAMPLES)) {
  const manifestPath = path.join(EXAMPLES, dir, 'alline.json');
  const bundlePath = path.join(DIST, 'examples', dir + '.js');
  if (!fs.existsSync(manifestPath)) continue;
  if (!fs.existsSync(bundlePath)) {
    console.error('MISSING bundle for "' + dir + '" — run `npm run build`.');
    process.exit(1);
  }
  const manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));
  // Opt-in, not opt-out. An example living in this repo is a test fixture; what
  // reaches the store is the developer's decision, made by setting
  // "publish": true in its alline.json. Nothing ships by accident.
  if (manifest.publish !== true) {
    console.log('  (skipped, not published) ' + dir);
    continue;
  }
  copy(manifestPath, path.join(APPS, dir + '.json'));
  copy(bundlePath, path.join(APPS, dir + '.js'));
  copy(bundlePath, path.join(ANDROID_APPS, dir + '.js'));

  // The app's icon, if it ships one (icon.png beside alline.json): served to the
  // web store at /miniapps/icons/<app>.png, and staged for Android under the same
  // unique name — Android reads it from its own copy of the manifest, so that
  // copy names the staged file rather than a bare "icon.png" every app shares.
  const iconPath = path.join(EXAMPLES, dir, 'icon.png');
  let icon = null;
  if (fs.existsSync(iconPath)) {
    copy(iconPath, path.join(OUT, 'icons', dir + '.png'));
    copy(iconPath, path.join(ANDROID, 'media', dir + '.png'));
    icon = '/miniapps/icons/' + dir + '.png';
  }
  const androidManifest = icon ? { ...manifest, icon: dir + '.png' } : manifest;
  fs.writeFileSync(path.join(ANDROID_APPS, dir + '.json'), JSON.stringify(androidManifest, null, 2) + '\n');
  console.log('  ' + path.relative(path.join(ROOT, '..'), path.join(ANDROID_APPS, dir + '.json')));
  catalog.push({
    slug: dir,
    id: manifest.id,
    name: manifest.name,
    version: manifest.version,
    tagline: manifest.tagline || '',
    category: manifest.category || 'Utilities',
    description: manifest.description || '',
    permissions: manifest.permissions || [],
    screenshots: manifest.screenshots || [],
    ...(icon ? { icon } : {}),
  });
}

// Sorted so the catalog does not reorder itself with the filesystem.
catalog.sort((a, b) => a.name.localeCompare(b.name));
const indexPath = path.join(OUT, 'index.json');
fs.writeFileSync(indexPath, JSON.stringify({ apps: catalog }, null, 2) + '\n');
console.log('catalog: ' + catalog.length + ' app(s) → ' +
  path.relative(path.join(ROOT, '..'), indexPath));
