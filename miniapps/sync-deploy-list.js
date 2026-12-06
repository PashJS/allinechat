/**
 * Rewrite deploy_fix.js's Mini App file list from what sync-web.js actually
 * staged.
 *
 * The list was hand-edited twice and drifted both times — once shipping an app
 * that had been unpublished, once missing one that had been restored. It is
 * derived data, so it is generated.
 *
 *   node miniapps/sync-web.js && node miniapps/sync-deploy-list.js
 */
const fs = require('fs');
const path = require('path');

const ROOT = path.join(__dirname, '..');
const DEPLOY = path.join(ROOT, 'deploy_fix.js');
const STAGED = path.join(ROOT, 'server/public/web/miniapps');

function walk(dir, out = []) {
  for (const name of fs.readdirSync(dir).sort()) {
    const full = path.join(dir, name);
    if (fs.statSync(full).isDirectory()) walk(full, out);
    else out.push(full);
  }
  return out;
}

const entries = walk(STAGED)
  .map((full) => path.relative(path.join(ROOT, 'server'), full))
  .map((rel) => ({ local: rel.split(path.sep).join('\\'), remote: rel.split(path.sep).join('/') }))
  .sort((a, b) => a.remote.localeCompare(b.remote));

const src = fs.readFileSync(DEPLOY, 'utf8');
const nl = src.includes('\r\n') ? '\r\n' : '\n';
const lines = src.split(nl);

// Only entries for files staged under public/web/miniapps/ are this script's.
// It used to match any line containing "miniapps" and splice everything from
// the first match to the last — and other entries mention "miniapps" too
// (public/dev/alline-runtime.js lives in a miniapps comment block, server
// admin pages, …), so one run deleted ~46 unrelated entries (home.js, api.js,
// the legal pages, the developer portal) from the deploy list. Now it removes
// exactly its own lines and puts the fresh block where the first one was.
const STAGED_REMOTE = 'public/web/miniapps/';
const remoteOf = (l) => {
  const m = /^\s*\['[^']+',\s*'([^']+)'\],?\s*$/.exec(l);
  return m ? m[1] : null;
};
const idx = lines.map((l, i) => ((remoteOf(l) || '').startsWith(STAGED_REMOTE) ? i : -1)).filter((i) => i >= 0);
if (!idx.length) {
  console.error('No Mini App entries found in deploy_fix.js — refusing to guess where they go.');
  process.exit(1);
}

// Each backslash is doubled: these are JS string literals, not paths.
const block = entries.map(
  (e) => `  ['${e.local.replace(/\\/g, '\\\\')}', '${e.remote}'],`
);

const before = lines.length;
for (let k = idx.length - 1; k >= 0; k--) lines.splice(idx[k], 1);
lines.splice(idx[0], 0, ...block);
// A sanity net: the only change allowed is the Mini App block's own size.
if (lines.length - before !== block.length - idx.length) {
  console.error('deploy_fix.js would change outside the Mini App block — not writing it.');
  process.exit(1);
}
fs.writeFileSync(DEPLOY, lines.join(nl));
console.log(`deploy_fix.js: ${block.length} Mini App file(s)`);
block.forEach((l) => console.log('  ' + l.trim()));
