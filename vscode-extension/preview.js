/**
 * LIVE preview — the Mini App in the workspace, running on Alline's real runtime.
 *
 * This is not a mock. The panel loads the same `alline-runtime.js` and
 * `alline-sdk.js` the phone and the web client run, so what you see is what
 * Alline draws. Your code executes inside the runtime's sandboxed iframe exactly
 * as it does on a device — the editor never evaluates it.
 *
 * Reloading is INCREMENTAL. The panel's HTML, the runtime and the SDK are set up
 * once; a save sends only the changed manifest and bundle over postMessage and
 * relaunches the guest. Rebuilding the whole document each time re-parsed ~100KB
 * of runtime on every save, which is what made it feel slow.
 */
const vscode = require('vscode');
const fs = require('fs');
const path = require('path');
const assets = require('./assets');

/** Same setting the rest of the extension reads — one server, one source. */
function serverUrl() {
  return String(
    vscode.workspace.getConfiguration('alline').get('server') || 'https://allinechat.com'
  ).replace(/\/+$/, '');
}

let panel = null;
let watcher = null;
let booted = false;      // has the panel's HTML (runtime + SDK) been set up?
let debounce = null;
let pending = null;      // app waiting for the panel to say it is listening

/** The manifest + entry file for the folder the user has open. */
async function readApp(folder) {
  let manifest;
  try {
    const raw = await vscode.workspace.fs.readFile(vscode.Uri.joinPath(folder.uri, 'alline.json'));
    manifest = JSON.parse(Buffer.from(raw).toString('utf8'));
  } catch (err) {
    throw new Error('No readable alline.json in this folder.');
  }
  const entry = manifest.entry || 'app.js';
  const entryPath = path.join(folder.uri.fsPath, entry);
  if (!fs.existsSync(entryPath)) {
    throw new Error(`alline.json points at "${entry}", which is not in this folder.`);
  }
  return { manifest, bundle: await bundleApp(entryPath) };
}

/**
 * esbuild, initialised once per session.
 *
 * The WASM build rather than the native one, deliberately: native esbuild ships
 * a per-platform binary, so a `.vsix` packaged on Windows would install happily
 * on a Mac and then fail to compile anything. WASM is one artifact that runs
 * everywhere. It is slower, which does not matter — Mini App bundles are tens of
 * kilobytes, and the reload is debounced anyway.
 */
let esbuildReady = null;
function loadEsbuild() {
  if (!esbuildReady) {
    esbuildReady = (async () => {
      const mod = require('esbuild-wasm');
      await mod.initialize({});
      return mod;
    })().catch((err) => {
      esbuildReady = null;   // let a later preview try again
      throw err;
    });
  }
  return esbuildReady;
}

/**
 * Compile the Mini App the same way the publishing toolchain does.
 *
 * Reading the entry file verbatim only ever worked for a single plain-JS file:
 * the moment an app imported a second module or was written in TypeScript, the
 * preview hit a syntax error while the published build — which does run esbuild —
 * was fine. "Works when shipped, broken in preview" is the worst possible
 * direction for that gap to point, so the preview compiles too.
 *
 * Settings mirror miniapps/build.js: an IIFE, never minified, browser target.
 */
async function bundleApp(entryPath) {
  let esbuild;
  try {
    esbuild = await loadEsbuild();
  } catch (_) {
    // Should not happen (it is a dependency), but a preview that runs single-file
    // apps beats one that refuses to start.
    return fs.readFileSync(entryPath, 'utf8');
  }
  try {
    const out = await esbuild.build({
      entryPoints: [entryPath],
      bundle: true,
      format: 'iife',
      platform: 'browser',
      target: 'es2020',
      write: false,
      logLevel: 'silent',
      absWorkingDir: path.dirname(entryPath),
    });
    return out.outputFiles[0].text;
  } catch (err) {
    // esbuild's message names the file, line and column — exactly what a compile
    // error should say. Passed through rather than summarised.
    const first = (err && err.errors && err.errors[0]) || null;
    const where = first && first.location
      ? ` (${path.basename(first.location.file)}:${first.location.line}:${first.location.column})`
      : '';
    throw new Error(`${(first && first.text) || err.message}${where}`);
  }
}

async function open(context) {
  const folder = (vscode.workspace.workspaceFolders || [])[0];
  if (!folder) {
    vscode.window.showErrorMessage('Open your Mini App folder first.');
    return;
  }

  if (panel) {
    panel.reveal(vscode.ViewColumn.Beside);
    return run(context, folder);
  }

  booted = false;
  panel = vscode.window.createWebviewPanel(
    'alline.preview',
    'Alline LIVE preview',
    vscode.ViewColumn.Beside,
    {
      enableScripts: true,
      retainContextWhenHidden: true,
      // Both roots: the bundled copies, and the cache holding whatever the
      // server has since published (see assets.js).
      localResourceRoots: [
        vscode.Uri.joinPath(context.extensionUri, 'media'),
        vscode.Uri.joinPath(context.globalStorageUri, 'runtime'),
      ],
    }
  );
  panel.onDidDispose(() => {
    panel = null;
    booted = false;
    if (watcher) { watcher.dispose(); watcher = null; }
  });
  panel.webview.onDidReceiveMessage((msg) => {
    if (!msg) return;
    // The panel announces itself once its listener is attached. Setting .html
    // and posting immediately loses the message — the webview's script has not
    // run yet, so nothing is listening and the stage stays empty.
    if (msg.type === 'ready') {
      if (pending) { panel.webview.postMessage(pending); pending = null; }
      return;
    }
    if (msg.type === 'title' && panel) {
      panel.title = 'Preview · ' + (msg.title || 'Mini App');
      return;
    }
    // The Reload button asks for exactly what a save does.
    if (msg.type === 'reload') run(context, folder);
  });

  // Re-run on save. Watching the folder rather than the active editor means a
  // change to any file the app uses counts, not just the one in focus.
  // Debounced, because "save all" fires once per file and each would otherwise
  // relaunch the guest.
  watcher = vscode.workspace.createFileSystemWatcher(
    // TypeScript and ESM included: esbuild compiles them, so a change to one is
    // as much a reason to re-run as a change to a plain .js file.
    new vscode.RelativePattern(folder, '**/*.{js,mjs,cjs,ts,tsx,json}')
  );
  const reload = () => {
    if (debounce) clearTimeout(debounce);
    debounce = setTimeout(() => run(context, folder), 120);
  };
  watcher.onDidChange(reload);
  watcher.onDidCreate(reload);
  context.subscriptions.push(watcher);

  run(context, folder);
}

async function run(context, folder) {
  if (!panel) return;

  // Pick up any SDK/runtime the server has published since this extension was
  // built, so a newly shipped API works in preview without a reinstall.
  const available = await assets.syncAssets(context, serverUrl());

  let app;
  try {
    app = await readApp(folder);
  } catch (err) {
    if (booted) panel.webview.postMessage({ type: 'fail', message: err.message });
    else panel.webview.html = await shell(panel.webview, context, err.message, available);
    return;
  }

  panel.title = `Preview · ${app.manifest.name || 'Mini App'}`;

  const message = { type: 'run', manifest: app.manifest, bundle: app.bundle };

  // First run builds the document and waits to be told it is listening; every
  // run after that ships only the app, which is what makes reloads cheap.
  if (!booted) {
    pending = message;
    panel.webview.html = await shell(panel.webview, context, null, available);
    booted = true;
    return;
  }
  panel.webview.postMessage(message);
}

async function shell(webview, context, failure, available) {
  const have = available || new Set();
  const media = (name) => webview.asWebviewUri(assets.assetUri(context, name, have));
  // The SDK is read here, in Node, and embedded once. Fetching it from inside
  // the panel would need a `connect-src` hole in the CSP for no gain — the sync
  // that keeps it current runs in the extension host, where there is no CSP.
  const sdk = await assets.assetText(context, 'alline-sdk.js', have);

  // The preview runs as the account whose id was entered in the Alline panel, so
  // `Alline.User.*` returns what it would on the phone. A Mini App that greets
  // you by name, or keys storage on your id, then behaves here exactly as it will
  // in the wild — which is the point of a preview.
  const account = context.globalState.get('alline.account') || null;

  // A srcdoc iframe INHERITS this policy. The runtime's guest document runs the
  // Mini App from inline <script> tags, and a nonce here would make the browser
  // ignore 'unsafe-inline' and silently block them — which is what once left the
  // preview showing nothing but a title. The guest keeps its own strict CSP and
  // opaque origin, so it still has no network and no reach into the editor.
  const csp =
    `default-src 'none'; style-src ${webview.cspSource} 'unsafe-inline'; ` +
    `script-src ${webview.cspSource} 'unsafe-inline'; frame-src 'self' data:; ` +
    `img-src ${webview.cspSource} data: blob:;`;

  return `<!doctype html>
<html><head>
<meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="${csp}">
<link rel="stylesheet" href="${media('alline-runtime.css')}">
<style>
  :root { color-scheme: light dark; }
  * { box-sizing: border-box; }
  body {
    margin: 0; height: 100vh; overflow: hidden;
    font: 12px/1.5 var(--vscode-font-family); color: var(--vscode-foreground);
    background: var(--vscode-editor-background);
  }

  /* The panel IS the device. No resize handle and no margins: VS Code already
     resizes this panel, and a second resizer inside it fights the first. */
  .stack { position: relative; height: 100vh; }

  .frame {
    position: absolute; inset: 0;
    display: flex; flex-direction: column; overflow: hidden;
    background: #f3f1f8;
    /* Sharp to the edges, except a deeply rounded top that houses the bar. */
    border-radius: 22px 22px 0 0;
    transition: bottom 0.26s cubic-bezier(0.2, 0.9, 0.3, 1),
                border-radius 0.26s ease;
  }
  .frame.dark { background: #0d0d10; }

  .toolbar {
    flex: 0 0 auto; height: 30px;
    display: flex; align-items: center; gap: 4px; padding: 0 10px;
    background: rgba(128,128,128,.13);
  }
  button {
    padding: 2px 9px; border: 0; border-radius: 999px; cursor: pointer;
    font: inherit; font-size: 11.5px; font-weight: 600; line-height: 20px;
    background: transparent; color: var(--vscode-foreground); opacity: .75;
  }
  button:hover { background: rgba(128,128,128,.22); opacity: 1; }
  button.on { background: var(--vscode-button-background); color: var(--vscode-button-foreground); opacity: 1; }

  #stage { flex: 1; overflow-y: auto; }

  /* The log rises from the bottom of the preview and nudges it up, rather than
     covering it — you can watch the UI and the calls it makes at the same time. */
  .sheet {
    position: absolute; left: 0; right: 0; bottom: 0; height: 42%;
    display: flex; flex-direction: column;
    background: var(--vscode-editor-background);
    border-top: 1px solid rgba(128,128,128,.3);
    border-radius: 14px 14px 0 0;
    transform: translateY(100%);
    transition: transform 0.26s cubic-bezier(0.2, 0.9, 0.3, 1);
  }
  .stack.log .sheet { transform: none; }
  .stack.log .frame { bottom: 42%; border-radius: 22px 22px 10px 10px; }

  .sheet-head {
    flex: 0 0 auto; display: flex; align-items: center; gap: 8px;
    padding: 6px 12px; font-size: 11px; text-transform: uppercase;
    letter-spacing: .6px; opacity: .7;
  }
  #log { flex: 1; overflow-y: auto; padding: 0 12px 10px; font-family: var(--vscode-editor-font-family); }
  .row { padding: 2px 0; border-bottom: 1px solid rgba(128,128,128,.15); word-break: break-all; }
  .row.err { color: var(--vscode-errorForeground); }
  .row.ok, .row.note { color: var(--vscode-charts-green, #3fb950); }
  .row.perm { color: var(--vscode-charts-purple, #8957e5); }
  .fail {
    position: absolute; left: 0; right: 0; top: 30px; padding: 10px 14px;
    color: var(--vscode-errorForeground); background: var(--vscode-editor-background);
  }
  .fail:empty { display: none; }
</style>
</head><body>
<div class="stack" id="stack">
  <div class="frame" id="frame">
    <div class="toolbar">
      <button id="reload" title="Reload the Mini App">&#8635; Reload</button>
      <button id="clear" title="Clear the bridge log">Clear log</button>
      <button id="bridge" title="Show the bridge log">Show bridge</button>
      <button id="theme" title="Toggle the Mini App theme">Dark</button>
    </div>
    <div id="stage"></div>
  </div>
  <div class="sheet">
    <div class="sheet-head">Bridge</div>
    <div id="log"></div>
  </div>
  <div class="fail" id="fail">${failure ? escapeHtml(failure) : ''}</div>
</div>

<script src="${media('alline-runtime.js')}"></script>
<script>
(function () {
  const vscode = acquireVsCodeApi();
  const SDK = ${JSON.stringify(sdk)};
  const ACCOUNT = ${JSON.stringify(account)};
  const stage = document.getElementById('stage');
  const phone = document.getElementById('frame');
  const stack = document.getElementById('stack');
  const logEl = document.getElementById('log');
  let host = null;
  let theme = 'light';
  // Namespaced per account: switching the connected id must not surface the
  // previous account's stored data.
  const SKEY = 'p:' + (ACCOUNT ? ACCOUNT.id : 'anon') + ':';
  let last = null;

  // There is no title bar any more — the toolbar replaced it — so a Mini App's
  // title goes to the panel tab. Reaching for the removed element threw here,
  // before anything could be logged, which is why the panel came up blank AND
  // silent.
  const setTitle = (t) => vscode.postMessage({ type: 'title', title: t });

  const log = (line, kind) => {
    const row = document.createElement('div');
    row.className = 'row ' + (kind || '');
    row.textContent = line;
    logEl.prepend(row);
  };

  document.getElementById('reload').addEventListener('click', () => vscode.postMessage({ type: 'reload' }));
  document.getElementById('clear').addEventListener('click', () => { logEl.textContent = ''; });
  document.getElementById('theme').addEventListener('click', (e) => {
    theme = theme === 'light' ? 'dark' : 'light';
    phone.classList.toggle('dark', theme === 'dark');
    e.target.textContent = theme === 'light' ? 'Dark' : 'Light';
    // A relaunch, because the adapter reports the theme at startup. Uses the
    // bundle already in hand — no round trip to the extension.
    if (last) launch(last.manifest, last.bundle);
  });

  // The bridge log slides up from the bottom and lifts the preview off it.
  const bridgeBtn = document.getElementById('bridge');
  bridgeBtn.addEventListener('click', () => {
    const open = stack.classList.toggle('log');
    bridgeBtn.classList.toggle('on', open);
    bridgeBtn.textContent = open ? 'Hide bridge' : 'Show bridge';
  });

  function launch(manifest, bundle) {
    last = { manifest: manifest, bundle: bundle };
    document.getElementById('fail').textContent = '';
    if (host) { try { host.stop(); } catch (e) {} host = null; }
    stage.replaceChildren();
    setTitle(manifest.name || 'Mini App');
    try {
      host = AllineRuntime.launchMiniApp({
        manifest: manifest,
        bundle: bundle,
        sdkBundle: SDK,
        container: stage,
        adapter: {
          platform: 'preview',
          get theme() { return theme; },
          language: 'en',
          insets: { top: 0, bottom: 0, left: 0, right: 0 },
          // The preview grants what the manifest declared and says so; on a
          // device each of these is a prompt the user answers.
          isGranted: () => true,
          requestPermission: async (p) => { log('permission granted: ' + p, 'perm'); return true; },
          onError: (err, where) => log(where + ': ' + ((err && err.message) || err), 'err'),
          invoke: async (api, args) => {
            log('\\u2192 ' + api + '(' + args.map((a) => JSON.stringify(a)).join(', ') + ')');
            switch (api) {
              case 'User.getUserId': return ACCOUNT ? ACCOUNT.id : 'preview-user';
              case 'User.getUsername': return ACCOUNT ? ACCOUNT.username : 'you';
              case 'User.getDisplayName': return ACCOUNT ? (ACCOUNT.name || ACCOUNT.username) : 'You';
              // Not exposed by /dev/v1/status, and the preview will not invent one.
              case 'User.getAvatar': return null;
              case 'User.getLanguage': return 'en';
              case 'User.getTheme': return theme;
              case 'Storage.get': return JSON.parse(localStorage.getItem(SKEY + args[0]) || 'null');
              case 'Storage.set': localStorage.setItem(SKEY + args[0], JSON.stringify(args[1])); return undefined;
              case 'Storage.remove': localStorage.removeItem(SKEY + args[0]); return undefined;
              case 'Storage.keys':
                return Object.keys(localStorage).filter((k) => k.indexOf(SKEY) === 0).map((k) => k.slice(SKEY.length));
              case 'Notifications.throw': log('notification: ' + args[0], 'note'); return undefined;
              case 'Contacts.getList':
                // The extension holds an id, not a session, so it cannot read your
                // contacts. Empty is the truth; a fabricated list would make a
                // Mini App look like it works and then fail on a real device.
                log('contacts are not available in the preview — returning none', 'note');
                return [];
              case 'UI.setTitle': setTitle(String(args[0])); return undefined;
              case 'UI.alert': log('alert: ' + args[0], 'note'); return undefined;
              case 'UI.confirm': return window.confirm(String(args[0]));
              case 'UI.close': log('the Mini App asked to close', 'note'); return undefined;
              default: {
                // Never resolve what the preview cannot do: the app has to be
                // able to tell the difference here as it would on a device.
                const e = new Error(api + ' is not implemented in the preview host.');
                e.code = 'failed';
                throw e;
              }
            }
          },
        },
      });
      log('running ' + (manifest.name || 'Mini App'), 'ok');
    } catch (err) {
      log('could not start: ' + err.message, 'err');
    }
  }

  window.addEventListener('message', (e) => {
    const m = e.data || {};
    if (m.type === 'run') launch(m.manifest, m.bundle);
    else if (m.type === 'fail') {
      document.getElementById('fail').textContent = m.message;
      log(m.message, 'err');
    }
  });

  // Listener is attached — safe for the extension to send the app now.
  vscode.postMessage({ type: 'ready' });
})();
</script>
</body></html>`;
}

function escapeHtml(s) {
  return String(s).replace(/[&<>"']/g, (c) =>
    ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c])
  );
}

// readApp is shared with the "add to my chat list" command so both features
// agree on what "the Mini App in this folder" means — one loader, one set of
// error messages, no chance of the preview and the pushed build diverging.
module.exports = { open, readApp };
