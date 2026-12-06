/**
 * Keep the preview's runtime in step with the server.
 *
 * The extension ships a copy of the SDK, the runtime and its stylesheet so it
 * works offline and on first run. Those copies freeze the moment the `.vsix` is
 * built, which meant an API added to the SDK simply did not exist in LIVE
 * preview until someone repackaged and reinstalled the extension — and nothing
 * said so. The developer saw their own code fail against an API that was live
 * everywhere else.
 *
 * So the server's copies win when they are reachable. They are cached in the
 * extension's global storage (a webview can only load local files, never a
 * remote URL) and refreshed on every preview. The bundled copies remain the
 * fallback: offline, or a server that cannot answer, must not break the preview.
 */
const vscode = require('vscode');

/** Everything the preview panel loads out of `media/`. */
const ASSETS = ['alline-sdk.js', 'alline-runtime.js', 'alline-runtime.css'];

/** Where a synced copy lives, whether or not it exists yet. */
function cachedUri(context, name) {
  return vscode.Uri.joinPath(context.globalStorageUri, 'runtime', name);
}

async function readIfPresent(uri) {
  try {
    return Buffer.from(await vscode.workspace.fs.readFile(uri));
  } catch (_) {
    return null;
  }
}

/**
 * Refresh the cache from `origin`, returning the set of names that are usable
 * from it. Never throws: every asset independently falls back to the bundled
 * copy, so a partial failure degrades one file rather than the whole preview.
 */
/**
 * Last sync, and what it found. The preview re-runs on every save, and checking
 * three files with the server each time someone hits Ctrl+S is a lot of traffic
 * for assets that change on a deploy, not on a keystroke.
 */
let lastSync = 0;
let lastResult = new Set();
const SYNC_INTERVAL_MS = 5 * 60 * 1000;

async function syncAssets(context, origin) {
  if (Date.now() - lastSync < SYNC_INTERVAL_MS) return lastResult;
  const dir = vscode.Uri.joinPath(context.globalStorageUri, 'runtime');
  const available = new Set();

  await Promise.all(
    ASSETS.map(async (name) => {
      // A previous sync is already usable; the fetch below only improves on it.
      if (await readIfPresent(cachedUri(context, name))) available.add(name);
      try {
        const res = await fetch(`${origin}/miniapps/${name}`, {
          headers: { 'Cache-Control': 'no-cache' },
        });
        if (!res.ok) return;
        const body = Buffer.from(await res.arrayBuffer());
        // A truncated or error-page response would break the preview far more
        // confusingly than a stale-but-working bundled copy.
        if (body.length < 1024) return;
        const current = await readIfPresent(cachedUri(context, name));
        if (current && current.equals(body)) return; // unchanged — leave it alone
        await vscode.workspace.fs.createDirectory(dir);
        await vscode.workspace.fs.writeFile(cachedUri(context, name), body);
        available.add(name);
      } catch (_) {
        // Offline, or the server is down. Whatever is cached or bundled stands.
      }
    })
  );

  lastSync = Date.now();
  lastResult = available;
  return available;
}

/**
 * Resolve one asset to the newest copy available, preferring the server's.
 * `available` comes from [syncAssets].
 */
function assetUri(context, name, available) {
  return available.has(name)
    ? cachedUri(context, name)
    : vscode.Uri.joinPath(context.extensionUri, 'media', name);
}

async function assetText(context, name, available) {
  if (available.has(name)) {
    const buf = await readIfPresent(cachedUri(context, name));
    if (buf) return buf.toString('utf8');
  }
  const buf = await readIfPresent(vscode.Uri.joinPath(context.extensionUri, 'media', name));
  return buf ? buf.toString('utf8') : '';
}

module.exports = { ASSETS, syncAssets, assetUri, assetText, cachedUri };
