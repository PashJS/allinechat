/** Does the runtime sync survive having no server? Run: node tools/offlinetest.js */
const Module = require('module');
const fs = require('fs');
const os = require('os');
const path = require('path');

const uri = (p) => ({ fsPath: p, path: p.replace(/\\/g, '/'), toString: () => 'file://' + p });
const stub = {
  Uri: { file: uri, joinPath: (b, ...r) => uri(path.join(b.fsPath, ...r)) },
  workspace: {
    fs: {
      readFile: async (u) => new Uint8Array(fs.readFileSync(u.fsPath)),
      writeFile: async (u, d) => fs.writeFileSync(u.fsPath, Buffer.from(d)),
      createDirectory: async (u) => fs.mkdirSync(u.fsPath, { recursive: true }),
    },
  },
};
const realLoad = Module._load;
Module._load = function (r, p, m) { return r === 'vscode' ? stub : realLoad.call(this, r, p, m); };

const assets = require('../assets');
const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'alline-offline-'));
const context = {
  extensionUri: uri(path.join(__dirname, '..')),
  globalStorageUri: uri(tmp),
};

(async () => {
  // Nothing is listening on this port, so every fetch fails.
  const found = await assets.syncAssets(context, 'https://127.0.0.1:9');
  console.log('  ok   offline sync returns without throwing (' + found.size + ' from server)');

  let bad = 0;
  for (const name of assets.ASSETS) {
    const u = assets.assetUri(context, name, found);
    const bundled = u.fsPath.includes('media') && fs.existsSync(u.fsPath);
    console.log(`  ${bundled ? 'ok  ' : 'FAIL'} ${name} falls back to the bundled copy`);
    if (!bundled) bad++;
  }
  const sdk = await assets.assetText(context, 'alline-sdk.js', found);
  const ok = sdk.length > 1024;
  console.log(`  ${ok ? 'ok  ' : 'FAIL'} SDK text still loads offline (${sdk.length} bytes)`);
  if (!ok) bad++;

  fs.rmSync(tmp, { recursive: true, force: true });
  console.log(bad ? `\n${bad} FAILED` : '\nall passed');
  process.exit(bad ? 1 : 0);
})();
