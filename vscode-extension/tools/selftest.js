/**
 * Offline self-test for the extension's server-facing and compile paths.
 *
 * The extension only touches the editor through the `vscode` module, so stubbing
 * that module lets the REAL functions — readApp, bundleApp, pushDebugApp,
 * syncAssets — run under Node. This is not a substitute for opening VS Code, but
 * it catches the failures that used to need a human: a bundle that does not
 * compile, a push that does not reach the server, an offline sync that does not
 * fall back.
 *
 *   node tools/selftest.js [userId]
 */
const Module = require('module');
const fs = require('fs');
const os = require('os');
const path = require('path');

const USER = process.argv[2] || 'pash';
const ORIGIN = 'https://allinechat.com';

let failures = 0;
function check(label, cond, detail) {
  console.log(`  ${cond ? 'ok  ' : 'FAIL'} ${label}${cond || !detail ? '' : ' -> ' + detail}`);
  if (!cond) failures++;
}

// ── the stub ────────────────────────────────────────────────────────────────
const uri = (p) => ({
  fsPath: p,
  path: p.replace(/\\/g, '/'),
  toString: () => 'file://' + p.replace(/\\/g, '/'),
});
const messages = { info: [], error: [] };

const vscodeStub = {
  Uri: {
    file: uri,
    joinPath: (base, ...parts) => uri(path.join(base.fsPath, ...parts)),
    parse: uri,
  },
  workspace: {
    workspaceFolders: [],
    getConfiguration: () => ({ get: () => ORIGIN }),
    fs: {
      readFile: async (u) => new Uint8Array(fs.readFileSync(u.fsPath)),
      writeFile: async (u, data) => fs.writeFileSync(u.fsPath, Buffer.from(data)),
      createDirectory: async (u) => fs.mkdirSync(u.fsPath, { recursive: true }),
      stat: async (u) => fs.statSync(u.fsPath),
    },
    createFileSystemWatcher: () => ({
      onDidChange() {}, onDidCreate() {}, dispose() {},
    }),
    onDidSaveTextDocument: () => ({ dispose() {} }),
  },
  window: {
    showErrorMessage: (m) => { messages.error.push(m); },
    showInformationMessage: (m) => { messages.info.push(m); },
    showWarningMessage: async () => undefined,
    createWebviewPanel: () => { throw new Error('not exercised offline'); },
    registerWebviewViewProvider: () => ({ dispose() {} }),
    showTextDocument: async () => undefined,
  },
  commands: { registerCommand: () => ({ dispose() {} }), executeCommand: () => {} },
  env: { openExternal: () => {} },
  ViewColumn: { Beside: 2, Active: 1 },
  RelativePattern: function (a, b) { this.base = a; this.pattern = b; },
};

const realLoad = Module._load;
Module._load = function (request, parent, isMain) {
  if (request === 'vscode') return vscodeStub;
  return realLoad.call(this, request, parent, isMain);
};

const preview = require('../preview');
const extension = require('../extension');
const assets = require('../assets');

// ── fixtures ────────────────────────────────────────────────────────────────
function makeApp(dir, entrySource, extra) {
  fs.mkdirSync(dir, { recursive: true });
  fs.writeFileSync(path.join(dir, 'alline.json'), JSON.stringify({
    id: 'com.test.selftest', name: 'Self Test', version: '1.0.0',
    tagline: 'harness', entry: 'app.js', permissions: [],
  }, null, 2));
  fs.writeFileSync(path.join(dir, 'app.js'), entrySource);
  for (const [name, body] of Object.entries(extra || {})) {
    fs.writeFileSync(path.join(dir, name), body);
  }
  return { uri: uri(dir) };
}

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'alline-selftest-'));

async function main() {
  // ── 1. LIVE preview compiles a multi-file app ────────────────────────────
  console.log('\n1. LIVE preview compiles');
  const multi = makeApp(
    path.join(tmp, 'multi'),
    "import { greet } from './util.js';\nAlline.UI.text(greet('world'));\n",
    { 'util.js': "export const greet = (n) => 'hello ' + n;\n" }
  );
  let bundled = null;
  try {
    const app = await preview.readApp(multi);
    bundled = app.bundle;
  } catch (e) {
    check('multi-file app bundles', false, e.message);
  }
  if (bundled !== null) {
    check('multi-file app bundles', true);
    check('import is resolved, not left in the output', !/^\s*import\s/m.test(bundled), bundled.slice(0, 80));
    check('inlines the imported module', bundled.includes('hello '));
    check('output is an IIFE, like the published toolchain', bundled.trimStart().startsWith('(()'));
  }

  // A compile error must name the file and position, not vanish.
  const broken = makeApp(path.join(tmp, 'broken'), "Alline.UI.text('unclosed'\n");
  try {
    await preview.readApp(broken);
    check('syntax error is reported', false, 'it compiled anyway');
  } catch (e) {
    check('syntax error is reported', true);
    check('error names file:line:column', /app\.js:\d+:\d+/.test(e.message), e.message);
  }

  // ── 2. Add to my chatlists ───────────────────────────────────────────────
  console.log('\n2. Add my mini-app to my chatlists');
  const store = new Map([['alline.userId', USER]]);
  const secrets = new Map();
  const context = {
    extensionUri: uri(path.join(__dirname, '..')),
    extensionPath: path.join(__dirname, '..'),
    globalStorageUri: uri(path.join(tmp, 'globalStorage')),
    globalState: { get: (k) => store.get(k), update: async (k, v) => store.set(k, v) },
    secrets: {
      get: async (k) => secrets.get(k),
      store: async (k, v) => secrets.set(k, v),
      delete: async (k) => secrets.delete(k),
    },
    subscriptions: [],
  };

  // Keep whatever is already pushed, and put it back at the end.
  const token = await (async () => {
    const r = await fetch(`${ORIGIN}/dev/v1/session`, {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ userId: USER }),
    });
    return (await r.json()).token;
  })();
  const auth = { Authorization: `Bearer ${token}` };
  const original = (await (await fetch(`${ORIGIN}/dev/v1/debug-app`, { headers: auth })).json()).app;

  vscodeStub.workspace.workspaceFolders = [multi];
  messages.info.length = 0;
  messages.error.length = 0;
  await extension.pushDebugApp(context, false);
  check('push reports success', messages.info.length === 1 && /chat list/i.test(messages.info[0]),
        messages.error[0] || messages.info[0]);
  check('no error surfaced', messages.error.length === 0, messages.error[0]);

  const stored = (await (await fetch(`${ORIGIN}/dev/v1/debug-app`, { headers: auth })).json()).app;
  check('server has the app', !!stored);
  if (stored) {
    check('server stored the COMPILED bundle', stored.bundle.trimStart().startsWith('(()'),
          stored.bundle.slice(0, 60));
    check('manifest carries the name the row shows', stored.manifest.name === 'Self Test',
          stored.manifest.name);
    check('marks it pushed, so saves keep it current', store.get('alline.debugApp') === true);
  }

  messages.info.length = 0;
  await extension.pushDebugApp(context, true);
  check('remove reports success', /Removed/.test(messages.info[0] || ''), messages.info[0]);
  const afterRemove = (await (await fetch(`${ORIGIN}/dev/v1/debug-app`, { headers: auth })).json()).app;
  check('server no longer has it', afterRemove === null);

  if (original) {
    await fetch(`${ORIGIN}/dev/v1/debug-app`, {
      method: 'PUT', headers: Object.assign({ 'Content-Type': 'application/json' }, auth),
      body: JSON.stringify({ manifest: original.manifest, bundle: original.bundle }),
    });
    const back = (await (await fetch(`${ORIGIN}/dev/v1/debug-app`, { headers: auth })).json()).app;
    check("your own app is back where it was", !!back && back.manifest.name === original.manifest.name);
  }

  // ── 3. Runtime sync, online and offline ──────────────────────────────────
  console.log('\n3. Runtime sync');
  const online = await assets.syncAssets(context, ORIGIN);
  check('fetches all three assets from the server', online.size === 3, [...online].join(', '));
  for (const name of assets.ASSETS) {
    const cached = path.join(tmp, 'globalStorage', 'runtime', name);
    check(`caches ${name}`, fs.existsSync(cached) && fs.statSync(cached).size > 1024);
  }
  check('prefers the server copy once cached',
        assets.assetUri(context, 'alline-sdk.js', online).fsPath.includes('globalStorage'));
  check('falls back to the bundled copy when the server has none',
        assets.assetUri(context, 'alline-sdk.js', new Set()).fsPath.includes('media'));

  console.log('\n' + (failures ? `${failures} FAILED` : 'all passed'));
  fs.rmSync(tmp, { recursive: true, force: true });
  process.exit(failures ? 1 : 0);
}

main().catch((e) => { console.error('harness crashed:', e); process.exit(1); });
