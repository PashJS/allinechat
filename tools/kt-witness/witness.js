// Alline key-transparency witness.
//
// Runs on GitHub's infrastructure (see .github/workflows/witness.yml), NOT on
// Alline's: every hour it fetches Alline's signed log head, checks it, and
// commits what it saw. Because this repository's history is public and outside
// Alline's control, the server can't show one log to the witness and another to
// users (a "split view") without leaving a permanent, public contradiction —
// and it can't rewrite history without this job going red.
//
// Checks, every run:
//   1. The signed head verifies under Alline's pinned key.
//   2. The Merkle root re-derives from the entries themselves (RFC 6962).
//   3. The log only grew: the first N entries still hash to the root this
//      witness recorded when the log was N long.
// Any failure exits non-zero and writes heads/ALERT.json.
//
// Node 20+, no dependencies.

const fs = require('fs');
const path = require('path');
const crypto = require('crypto');

const BASE = process.env.ALLINE_URL || 'https://allinechat.com';
const PINNED = 'BJg8tC1kNXMFfUooUnGo2NXWMcu90AC0pgX/G1APWVQkLt8vFTvbk4hBVvkK1aM/Ix/5NGa1BgQkfxoTLAwoWnA=';
const DIR = path.join(__dirname, 'heads');

const sha = (b) => crypto.createHash('sha256').update(b).digest();
const leaf = (e) => sha(Buffer.concat([Buffer.from([0]), Buffer.from(e, 'utf8')]));
function root(leaves) {
  if (leaves.length === 0) return sha(Buffer.alloc(0));
  if (leaves.length === 1) return leaves[0];
  let k = 1;
  while (k * 2 < leaves.length) k *= 2;
  return sha(Buffer.concat([Buffer.from([1]), root(leaves.slice(0, k)), root(leaves.slice(k))]));
}

async function verifySth(sth, sigB64) {
  const raw = Buffer.from(PINNED, 'base64');
  const key = await crypto.subtle.importKey('raw', raw, { name: 'ECDSA', namedCurve: 'P-256' }, false, ['verify']);
  return crypto.subtle.verify({ name: 'ECDSA', hash: 'SHA-256' }, key, Buffer.from(sigB64, 'base64'), Buffer.from(sth, 'utf8'));
}

function fail(reason, detail) {
  fs.mkdirSync(DIR, { recursive: true });
  fs.writeFileSync(path.join(DIR, 'ALERT.json'), JSON.stringify({ at: new Date().toISOString(), reason, detail }, null, 2) + '\n');
  console.error('WITNESS ALERT: ' + reason + (detail ? ' — ' + JSON.stringify(detail) : ''));
  process.exit(1);
}

(async () => {
  const head = await (await fetch(BASE + '/kt/sth', { cache: 'no-store' })).json();
  if (!(await verifySth(head.sth, head.sig))) fail('signed head does not verify under the pinned key', head);
  const sth = JSON.parse(head.sth);

  let entries = [];
  while (entries.length < sth.size) {
    const r = await (await fetch(BASE + '/kt/entries?from=' + entries.length + '&limit=' + (sth.size - entries.length))).json();
    if (!r.entries || !r.entries.length) break;
    entries = entries.concat(r.entries);
  }
  entries = entries.slice(0, sth.size);
  if (entries.length !== sth.size) fail('could not fetch every entry', { have: entries.length, size: sth.size });
  const leaves = entries.map(leaf);
  const now = root(leaves).toString('hex');
  if (now !== sth.root) fail('root does not re-derive from the entries', { signed: sth.root, derived: now });

  // Append-only against everything this witness has recorded before.
  const histFile = path.join(DIR, 'history.jsonl');
  const history = fs.existsSync(histFile)
    ? fs.readFileSync(histFile, 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l)) : [];
  for (const h of history) {
    if (h.size > sth.size) fail('the log got shorter', { recorded: h, now: { size: sth.size, root: sth.root } });
    const was = root(leaves.slice(0, h.size)).toString('hex');
    if (was !== h.root) fail('history was rewritten', { recorded: h, rederived: was });
  }

  fs.mkdirSync(DIR, { recursive: true });
  const last = history[history.length - 1];
  if (!last || last.size !== sth.size || last.root !== sth.root) {
    fs.appendFileSync(histFile, JSON.stringify({ size: sth.size, root: sth.root, at: sth.at, seen: new Date().toISOString() }) + '\n');
  }
  fs.writeFileSync(path.join(DIR, 'latest.json'), JSON.stringify({ sth: head.sth, sig: head.sig, seen: new Date().toISOString() }, null, 2) + '\n');
  console.log('witnessed: size ' + sth.size + ' root ' + sth.root);

  // Binary transparency for the web client: the exact bytes of the scripts
  // that hold its cryptography. Deploys change them legitimately — this
  // doesn't alert — but every version anyone was served is on public record.
  const scripts = ['forge.min.js', 'mlkem.js', 'e2e3.js', 'e2e3-client.js', 'e2e.js'];
  const hashes = {};
  for (const f of scripts) {
    const body = Buffer.from(await (await fetch(BASE + '/' + f, { cache: 'no-store' })).arrayBuffer());
    hashes[f] = crypto.createHash('sha256').update(body).digest('hex');
  }
  const webFile = path.join(DIR, 'web-history.jsonl');
  const webLines = fs.existsSync(webFile) ? fs.readFileSync(webFile, 'utf8').split('\n').filter(Boolean) : [];
  const prev = webLines.length ? JSON.parse(webLines[webLines.length - 1]).hashes : null;
  if (!prev || JSON.stringify(prev) !== JSON.stringify(hashes)) {
    fs.appendFileSync(webFile, JSON.stringify({ seen: new Date().toISOString(), hashes }) + '\n');
    console.log('web client scripts: new version recorded');
  }
})().catch((e) => fail('witness crashed', String(e && e.stack || e)));
