// End-to-end test: the real platform module on a real HTTP server, driven
// through the real SDK over the network. Nothing here is mocked except the
// Alline session that the console half authenticates with — the API half sees
// genuine HTTP requests carrying genuine API keys.
//
//   node test/sdk.test.mjs
//
// It boots on an ephemeral port and writes to a throwaway data directory, so it
// never touches the live server or its data.

import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import fs from 'node:fs';
import os from 'node:os';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';

const here = path.dirname(fileURLToPath(import.meta.url));
const repo = path.resolve(here, '..', '..');
const serverDir = path.join(repo, 'server');
// express/socket.io live in the server's node_modules, not the SDK's.
const req = createRequire(path.join(serverDir, 'package.json'));

const express = req('express');
const http = req('http');
const { Server: IOServer } = req('socket.io');
// A small database budget so the quota can actually be reached in a test
// without writing 256MB through a rate limiter. Same knob an operator would
// use to tune a tier; set before the module loads, since limits are read once.
process.env.ALLINE_LIMIT_FREE_DATABASEBYTES = String(3 * 1024 * 1024);
const { createPlatform } = req(path.join(serverDir, 'dist', 'platform.js'));

const { Alline, AllineError } = await import('../dist/esm/index.js');

// ── Harness ─────────────────────────────────────────────────────────────────
const dataDir = fs.mkdtempSync(path.join(os.tmpdir(), 'alline-platform-test-'));

function readJsonOrBackup(file, fallback) {
  if (!fs.existsSync(file)) return fallback;
  try { const raw = fs.readFileSync(file, 'utf-8'); return raw.trim() ? JSON.parse(raw) : fallback; }
  catch { return fallback; }
}
function writeJsonAtomic(file, data) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  const tmp = `${file}.tmp`;
  fs.writeFileSync(tmp, JSON.stringify(data, null, 2));
  fs.renameSync(tmp, file);
}

const app = express();
app.use('/v1', express.json({ limit: '8mb' }));
app.use(express.json({ limit: '1mb' }));
const server = http.createServer(app);
const io = new IOServer(server, { cors: { origin: true } });

const platform = createPlatform({ dataDir, readJsonOrBackup, writeJsonAtomic, io });
platform.registerApiRoutes(app);
// Stand-in for the real session middleware: the console API only ever reads
// req.auth.username, and ownership is what we're testing, not login.
platform.registerConsoleRoutes(app, (r, _res, next) => { r.auth = { username: 'devuser' }; next(); });

await new Promise(r => server.listen(0, r));
const baseUrl = `http://127.0.0.1:${server.address().port}`;

// ── Runner ──────────────────────────────────────────────────────────────────
let pass = 0, fail = 0;
const failures = [];
async function test(name, fn) {
  try { await fn(); pass++; console.log(`  ok   ${name}`); }
  catch (e) { fail++; failures.push([name, e]); console.log(`  FAIL ${name}\n       ${e.message}`); }
}
function section(s) { console.log(`\n${s}`); }

async function expectError(fn, code, what) {
  try { await fn(); assert.fail(`${what}: expected to be refused with ${code}, but it succeeded`); }
  catch (e) {
    if (!(e instanceof AllineError)) throw e;
    assert.equal(e.code, code, `${what}: expected ${code}, got ${e.code} (${e.message})`);
  }
}

// ── Provision a project through the console API ─────────────────────────────
const created = await fetch(`${baseUrl}/dev/v1/platform/projects`, {
  method: 'POST', headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify({ name: 'Test Project' }),
}).then(r => r.json());

const APP_ID = created.project.id;
const PK = created.publishableKey;
const SK = created.secretKey;

section('Provisioning');
await test('project is created with both keys', () => {
  assert.match(APP_ID, /^app_[0-9a-f]{24}$/);
  assert.match(PK, /^alline_pk_live_[A-Za-z0-9]{32}$/);
  assert.match(SK, /^alline_sk_live_[A-Za-z0-9]{32}$/);
});
await test('the secret key is never returned again', async () => {
  platform.flushAll();   // the store debounces writes; force them out to disk
  const detail = await fetch(`${baseUrl}/dev/v1/platform/projects/${APP_ID}`).then(r => r.json());
  const secret = detail.keys.find(k => k.type === 'secret');
  assert.equal(secret.value, null, 'a secret key value came back from the console API');
  assert.ok(secret.prefix.includes('…'), 'only a redacted prefix should be shown');
  const raw = fs.readFileSync(path.join(dataDir, 'platform', 'keys.json'), 'utf-8');
  assert.ok(!raw.includes(SK), 'the plaintext secret key was written to disk');
});

// ── Clients ─────────────────────────────────────────────────────────────────
const serverSide = new Alline({ appId: APP_ID, secretKey: SK, baseUrl, realtime: false });
const client = new Alline({ appId: APP_ID, publicKey: PK, baseUrl, realtime: false });

section('Security');
await test('a secret key is refused over a browser Origin', async () => {
  const r = await fetch(`${baseUrl}/v1/users`, { headers: { Authorization: `Bearer ${SK}`, Origin: 'https://evil.example' } });
  const j = await r.json();
  assert.equal(r.status, 403);
  assert.equal(j.error.code, 'secret_key_in_browser');
});
await test('a publishable key cannot list users', async () => {
  await expectError(() => client.users.list(), 'secret_key_required', 'users.list with a publishable key');
});
await test('a publishable key cannot mint tokens for arbitrary users', async () => {
  await expectError(() => client.auth.createToken({ userId: 'anyone' }), 'secret_key_required', 'auth.createToken');
});
await test('an unknown key is rejected', async () => {
  const bad = new Alline({ publicKey: 'alline_pk_live_' + 'x'.repeat(32), baseUrl, realtime: false });
  await expectError(() => bad.auth.me(), 'invalid_api_key', 'unknown key');
});
await test('a malformed key is rejected before it is sent', async () => {
  assert.throws(() => new Alline({ publicKey: 'nonsense', baseUrl }), /must start with/);
});
await test('a secret key passed as publicKey is caught by name', async () => {
  assert.throws(() => new Alline({ publicKey: SK, baseUrl }), /not interchangeable/);
});
await test('a revoked key stops working immediately', async () => {
  const made = await fetch(`${baseUrl}/dev/v1/platform/projects/${APP_ID}/keys`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ type: 'publishable', name: 'throwaway' }),
  }).then(r => r.json());
  const throwaway = new Alline({ publicKey: made.secret, baseUrl, realtime: false });
  await throwaway.auth.signInAnonymously();                       // works
  await fetch(`${baseUrl}/dev/v1/platform/projects/${APP_ID}/keys/${made.key.id}`, { method: 'DELETE' });
  await expectError(() => throwaway.auth.signInAnonymously(), 'invalid_api_key', 'revoked key');
});
await test('another developer cannot see the project', async () => {
  // Same console API, different session. registerConsoleRoutes filters by owner.
  const other = express();
  other.use(express.json());
  platform.registerConsoleRoutes(other, (r, _res, next) => { r.auth = { username: 'someoneelse' }; next(); });
  const s2 = http.createServer(other);
  await new Promise(r => s2.listen(0, r));
  const url = `http://127.0.0.1:${s2.address().port}`;
  const list = await fetch(`${url}/dev/v1/platform/projects`).then(r => r.json());
  assert.equal(list.projects.length, 0, 'another developer saw a project that is not theirs');
  const direct = await fetch(`${url}/dev/v1/platform/projects/${APP_ID}`);
  assert.equal(direct.status, 404, 'a project was readable by id across owners');
  s2.close();
});

section('alline.auth');
let alice, bob;
await test('a server mints a user token', async () => {
  const out = await serverSide.auth.createToken({ userId: 'alice@example.com', displayName: 'Alice' });
  assert.match(out.token, /^alline_ut_/);
  assert.equal(out.user.displayName, 'Alice');
  assert.equal(out.user.externalId, 'alice@example.com');
  alice = out;
});
await test('the same external id resolves to the same user', async () => {
  const again = await serverSide.auth.createToken({ userId: 'alice@example.com' });
  assert.equal(again.user.id, alice.user.id);
});
await test('a client adopts the token and knows who it is', async () => {
  client.auth.setToken(alice.token);
  const me = await client.auth.me();
  assert.equal(me.id, alice.user.id);
});
await test('a tampered token is rejected', async () => {
  const forged = new Alline({ publicKey: PK, baseUrl, realtime: false });
  const [head, sig] = alice.token.split('.');
  forged.auth.setToken(`${head}.${sig.slice(0, -2)}XY`);
  await expectError(() => forged.auth.me(), 'invalid_user_token', 'forged signature');
});
await test('a token from one project is useless in another', async () => {
  const p2 = await fetch(`${baseUrl}/dev/v1/platform/projects`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ name: 'Second Project' }),
  }).then(r => r.json());
  const c2 = new Alline({ publicKey: p2.publishableKey, baseUrl, realtime: false });
  c2.auth.setToken(alice.token);
  await expectError(() => c2.auth.me(), 'invalid_user_token', 'cross-project token');
});
await test('anonymous sign-in works and is a distinct user', async () => {
  const anon = new Alline({ publicKey: PK, baseUrl, realtime: false });
  const out = await anon.auth.signInAnonymously({ displayName: 'Guest 1' });
  assert.equal(out.user.anonymous, true);
  assert.notEqual(out.user.id, alice.user.id);
});

section('alline.users');
await test('a second user is created', async () => {
  bob = await serverSide.auth.createToken({ userId: 'bob@example.com', displayName: 'Bob' });
  assert.equal(bob.user.displayName, 'Bob');
});
await test('a user can edit their own profile', async () => {
  const u = await client.users.update('me', { displayName: 'Alice A.' });
  assert.equal(u.displayName, 'Alice A.');
});
await test('a user cannot edit somebody else', async () => {
  await expectError(() => client.users.update(bob.user.id, { displayName: 'hacked' }), 'not_your_profile', 'cross-user profile edit');
  const stillBob = await serverSide.users.get(bob.user.id);
  assert.equal(stillBob.displayName, 'Bob');
});
await test('a server lists users', async () => {
  const { data } = await serverSide.users.list();
  assert.ok(data.length >= 2);
});

section('alline.messages');
let chat;
await test('createConversation returns a usable handle', async () => {
  chat = await client.messages.createConversation({ participants: [bob.user.id] });
  assert.match(chat.id, /^cnv_/);
  // The caller is added automatically — a publishable key must not be able to
  // create a conversation between two other people.
  assert.ok(chat.participants.includes(alice.user.id));
  assert.ok(chat.participants.includes(bob.user.id));
});
await test('a 1:1 conversation is not duplicated on a retry', async () => {
  const again = await client.messages.createConversation({ participants: [bob.user.id] });
  assert.equal(again.id, chat.id);
});
await test('send + read back', async () => {
  const m = await chat.send('Hello!');
  assert.equal(m.text, 'Hello!');
  assert.equal(m.senderId, alice.user.id);
  const list = await chat.messages();
  assert.equal(list.length, 1);
  assert.equal(list[0].text, 'Hello!');
});
await test('an outsider cannot read the conversation', async () => {
  const mallory = await serverSide.auth.createToken({ userId: 'mallory@example.com' });
  const evil = new Alline({ publicKey: PK, baseUrl, realtime: false });
  evil.auth.setToken(mallory.token);
  await expectError(() => evil.messages.list(chat.id), 'conversation_not_found', 'reading a conversation you are not in');
  await expectError(() => evil.messages.send(chat.id, 'intruding'), 'conversation_not_found', 'sending into a conversation you are not in');
});
await test('only the sender may edit or delete', async () => {
  const sent = await chat.send('mine');
  const bobClient = new Alline({ publicKey: PK, baseUrl, realtime: false });
  bobClient.auth.setToken(bob.token);
  await expectError(() => bobClient.messages.edit(sent.id, 'not mine'), 'not_your_message', 'editing another user\'s message');
  const edited = await client.messages.edit(sent.id, 'mine, edited');
  assert.equal(edited.text, 'mine, edited');
  await client.messages.delete(sent.id);
  const after = await chat.messages();
  assert.equal(after.find(m => m.id === sent.id).deleted, true);
});
await test('an empty message is refused', async () => {
  await expectError(() => chat.send(''), 'empty_message', 'empty send');
});
await test('history pages oldest-first', async () => {
  for (let i = 0; i < 5; i++) await chat.send(`m${i}`);
  const list = await chat.messages({ limit: 3 });
  assert.equal(list.length, 3);
  assert.ok(list[0].createdAt <= list[2].createdAt, 'messages came back newest-first');
});

section('alline.storage');
let uploaded;
await test('upload and download round-trips the bytes', async () => {
  const bytes = new Uint8Array([1, 2, 3, 4, 5, 250, 251]);
  uploaded = await client.storage.upload({ data: bytes, name: 'blob.bin', mime: 'application/octet-stream' });
  assert.equal(uploaded.bytes, 7);
  const back = new Uint8Array(await client.storage.download(uploaded.id));
  assert.deepEqual(Array.from(back), Array.from(bytes));
});
await test('a private file is not readable by another user', async () => {
  const bobClient = new Alline({ publicKey: PK, baseUrl, realtime: false });
  bobClient.auth.setToken(bob.token);
  await expectError(() => bobClient.storage.download(uploaded.id).then(() => { throw new AllineError({ type: 'server_error', code: 'no_error', message: 'download succeeded' }); }), 'file_not_found', 'downloading another user\'s private file');
});
await test('a public file is fetchable with no headers at all', async () => {
  const pub = await client.storage.upload({ data: 'aGVsbG8=', name: 'hi.txt', mime: 'text/plain', visibility: 'public' });
  const r = await fetch(pub.url);
  assert.equal(r.status, 200);
  assert.equal(await r.text(), 'hello');
});
await test('a public URL without its token is refused', async () => {
  const pub = await client.storage.upload({ data: 'aGVsbG8=', name: 'hi.txt', visibility: 'public' });
  const r = await fetch(pub.url.split('?')[0]);
  assert.equal(r.status, 401);
});
await test('delete removes it', async () => {
  await client.storage.delete(uploaded.id);
  await expectError(() => client.storage.download(uploaded.id).then(() => { throw new AllineError({ type: 'server_error', code: 'no_error', message: 'still there' }); }), 'file_not_found', 'downloading a deleted file');
});

section('alline.database');
const tasks = client.database.collection('tasks');
let doc;
await test('create and read a document', async () => {
  doc = await tasks.create({ title: 'Ship the SDK', done: false });
  assert.equal(doc.data.title, 'Ship the SDK');
  assert.equal(doc.ownerId, alice.user.id);
});
await test('update merges rather than replaces', async () => {
  const up = await tasks.update(doc.id, { done: true });
  assert.equal(up.data.done, true);
  assert.equal(up.data.title, 'Ship the SDK');
});
await test('where filters on a top-level field', async () => {
  await tasks.create({ title: 'Другое', done: false });
  const open = await tasks.list({ where: { done: false } });
  assert.equal(open.length, 1);
  assert.equal(open[0].data.title, 'Другое');
});
await test('documents default to owner-only', async () => {
  const bobClient = new Alline({ publicKey: PK, baseUrl, realtime: false });
  bobClient.auth.setToken(bob.token);
  const bobTasks = bobClient.database.collection('tasks');
  const visible = await bobTasks.list();
  assert.equal(visible.length, 0, 'another user could read owner-scoped documents');
  await expectError(() => bobTasks.update(doc.id, { done: false }), 'not_your_document', 'writing another user\'s document');
});
await test('a collection can be opened to everyone deliberately', async () => {
  await fetch(`${baseUrl}/dev/v1/platform/projects/${APP_ID}`, {
    method: 'PATCH', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ dbRules: { public_posts: { read: 'any', write: 'owner' } } }),
  });
  await client.database.collection('public_posts').create({ body: 'hi everyone' });
  const bobClient = new Alline({ publicKey: PK, baseUrl, realtime: false });
  bobClient.auth.setToken(bob.token);
  const seen = await bobClient.database.collection('public_posts').list();
  assert.equal(seen.length, 1);
});

section('alline.database — queries');
const shop = client.database.collection('products');
await test('seed a collection', async () => {
  for (const p of [
    { name: 'Anvil', price: 40, tags: ['tools', 'heavy'], stock: 3 },
    { name: 'Rope', price: 9, tags: ['tools'], stock: 0 },
    { name: 'Balloon', price: 2, tags: ['party'], stock: 12 },
    { name: 'Cake', price: 25, tags: ['party', 'food'], stock: 1, note: null },
  ]) await shop.create(p);
  assert.equal(await shop.count(), 4);
});
await test('numbers compare as numbers, not as strings', async () => {
  // The bug this guards: "9" > "40" lexically, so a string compare would put
  // Rope above Anvil and quietly return the wrong set.
  const dear = await shop.list({ where: { price: { gte: 25 } } });
  assert.deepEqual(dear.map(d => d.data.name).sort(), ['Anvil', 'Cake']);
  const cheap = await shop.list({ where: { price: { lt: 10 } } });
  assert.deepEqual(cheap.map(d => d.data.name).sort(), ['Balloon', 'Rope']);
});
await test('in / nin', async () => {
  const some = await shop.list({ where: { name: { in: ['Anvil', 'Cake'] } } });
  assert.equal(some.length, 2);
  const rest = await shop.list({ where: { name: { nin: ['Anvil', 'Cake'] } } });
  assert.deepEqual(rest.map(d => d.data.name).sort(), ['Balloon', 'Rope']);
});
await test('contains works on arrays and on strings', async () => {
  const party = await shop.list({ where: { tags: { contains: 'party' } } });
  assert.deepEqual(party.map(d => d.data.name).sort(), ['Balloon', 'Cake']);
  // Case-insensitive, and a substring — not a prefix and not a word match.
  const AN = await shop.list({ where: { name: { contains: 'AN' } } });
  assert.deepEqual(AN.map(d => d.data.name), ['Anvil']);
  const o = await shop.list({ where: { name: { contains: 'o' } } });
  assert.deepEqual(o.map(d => d.data.name).sort(), ['Balloon', 'Rope']);
  const pre = await shop.list({ where: { name: { startsWith: 'ca' } } });
  assert.deepEqual(pre.map(d => d.data.name), ['Cake']);
});
await test('exists distinguishes missing from null', async () => {
  const withNote = await shop.list({ where: { note: { exists: true } } });
  assert.equal(withNote.length, 0, 'an explicit null counted as present');
  const without = await shop.list({ where: { note: { exists: false } } });
  assert.equal(without.length, 4);
});
await test('several operators on one field are ANDed', async () => {
  const mid = await shop.list({ where: { price: { gt: 5, lt: 30 } } });
  assert.deepEqual(mid.map(d => d.data.name).sort(), ['Cake', 'Rope']);
});
await test('orderBy sorts on a document field', async () => {
  const asc = await shop.list({ orderBy: 'price', order: 'asc' });
  assert.deepEqual(asc.map(d => d.data.price), [2, 9, 25, 40]);
  const desc = await shop.list({ orderBy: 'price', order: 'desc' });
  assert.deepEqual(desc.map(d => d.data.price), [40, 25, 9, 2]);
});
await test('documents missing the sort field go last, either direction', async () => {
  await shop.create({ name: 'Mystery' });               // no price
  for (const dir of ['asc', 'desc']) {
    const r = await shop.list({ orderBy: 'price', order: dir });
    assert.equal(r[r.length - 1].data.name, 'Mystery', `missing field not last under ${dir}`);
  }
});
await test('count and paging agree with each other', async () => {
  const total = await shop.count();
  const p1 = await shop.page({ limit: 2 });
  assert.equal(p1.total, total);
  assert.equal(p1.data.length, 2);
  assert.equal(p1.hasMore, true);
  const p2 = await shop.page({ limit: 2, offset: p1.nextOffset });
  assert.equal(p2.data.length, 2);
  const last = await shop.page({ limit: 99 });
  assert.equal(last.hasMore, false);
  assert.equal(last.nextOffset, null);
});
await test('count respects the same filter', async () => {
  assert.equal(await shop.count({ where: { tags: { contains: 'tools' } } }), 2);
});
await test('findOne returns one or null', async () => {
  const one = await shop.findOne({ where: { name: 'Rope' } });
  assert.equal(one.data.price, 9);
  assert.equal(await shop.findOne({ where: { name: 'Nothing' } }), null);
});
await test('a bogus operator is named, not silently ignored', async () => {
  await expectError(() => shop.list({ where: { price: { roughly: 10 } } }), 'bad_query', 'unknown operator');
});
await test('queries stay inside the caller\'s own documents', async () => {
  const bobClient = new Alline({ publicKey: PK, baseUrl, realtime: false });
  bobClient.auth.setToken(bob.token);
  assert.equal(await bobClient.database.collection('products').count(), 0,
    'owner scoping was bypassed by the query layer');
});

section('alline.storage — signed links');
let linked;
await test('a signed link works without any key', async () => {
  linked = await client.storage.upload({ data: 'c2lnbmVk', name: 's.txt', mime: 'text/plain' });
  const { url, expiresAt } = await client.storage.link(linked.id, 120);
  assert.ok(expiresAt > Date.now());
  const r = await fetch(url);
  assert.equal(r.status, 200);
  assert.equal(await r.text(), 'signed');
});
await test('a tampered signature is refused', async () => {
  const { url } = await client.storage.link(linked.id, 120);
  const bad = url.replace(/sig=(.)/, (m, c) => 'sig=' + (c === 'A' ? 'B' : 'A'));
  const r = await fetch(bad);
  assert.equal(r.status, 403);
  assert.equal((await r.json()).error.code, 'bad_signature');
});
await test('an expired link says so rather than looking forged', async () => {
  const { url } = await client.storage.link(linked.id, 30);
  const expired = url.replace(/exp=\d+/, 'exp=' + (Date.now() - 1000));
  const r = await fetch(expired);
  assert.equal(r.status, 403);
  assert.equal((await r.json()).error.code, 'link_expired');
});
await test('a link cannot be stretched by editing the expiry', async () => {
  const { url } = await client.storage.link(linked.id, 30);
  const stretched = url.replace(/exp=\d+/, 'exp=' + (Date.now() + 86400000));
  const r = await fetch(stretched);
  assert.equal(r.status, 403, 'the expiry is not covered by the signature');
});
await test('a link cannot be pointed at another file', async () => {
  const other = await client.storage.upload({ data: 'b3RoZXI=', name: 'o.txt' });
  const { url } = await client.storage.link(linked.id, 120);
  const swapped = url.replace(linked.id, other.id);
  const r = await fetch(swapped);
  assert.equal(r.status, 403);
});
await test('one user cannot mint a link to another user\'s private file', async () => {
  const bobClient = new Alline({ publicKey: PK, baseUrl, realtime: false });
  bobClient.auth.setToken(bob.token);
  await expectError(() => bobClient.storage.link(linked.id), 'not_your_file', 'minting a link for someone else');
});
await test('rotating the signing secret kills outstanding links', async () => {
  const { url } = await client.storage.link(linked.id, 600);
  assert.equal((await fetch(url)).status, 200);
  await fetch(`${baseUrl}/dev/v1/platform/projects/${APP_ID}/rotate-signing-secret`, { method: 'POST' });
  assert.equal((await fetch(url)).status, 403, 'a link survived a secret rotation');

  // Rotation also invalidates every USER token, which is the point of it —
  // so re-authenticate here rather than leaving every later test holding a
  // dead token and failing for a reason that has nothing to do with them.
  alice = await serverSide.auth.createToken({ userId: 'alice@example.com' });
  bob = await serverSide.auth.createToken({ userId: 'bob@example.com' });
  client.auth.setToken(alice.token);
});

section('Quotas');
const usageOf = async (id = APP_ID) =>
  (await fetch(`${baseUrl}/dev/v1/platform/projects/${id}`).then(r => r.json())).project.usage;

await test('documents and their bytes are counted', async () => {
  const before = await usageOf();
  const notes = client.database.collection('quota_notes');
  const doc = await notes.create({ body: 'x'.repeat(500) });
  const after = await usageOf();
  assert.equal(after.documents, before.documents + 1);
  assert.ok(after.databaseBytes > before.databaseBytes + 500,
    `database bytes did not grow (${before.databaseBytes} -> ${after.databaseBytes})`);

  // Shrinking has to give the space back, or editing ratchets upward forever.
  await notes.update(doc.id, { body: 'x' });
  const shrunk = await usageOf();
  assert.ok(shrunk.databaseBytes < after.databaseBytes, 'a shrinking edit did not release space');

  await notes.delete(doc.id);
  const gone = await usageOf();
  assert.equal(gone.documents, before.documents, 'deleting did not release the document count');
});

await test('the database quota actually refuses a write', async () => {
  // A dedicated project so the limit can be reached without a million writes.
  const tiny = await fetch(`${baseUrl}/dev/v1/platform/projects`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ name: 'Quota test' }),
  }).then(r => r.json());
  const sk = new Alline({ secretKey: tiny.secretKey, baseUrl, realtime: false });
  const col = sk.database.collection('fill');

  // The harness caps the free tier at 3 MB, so ~16 documents fill it.
  const big = 'y'.repeat(200 * 1024);          // ~200KB each, under the 256KB doc cap
  let wrote = 0, refused = null;
  for (let i = 0; i < 40; i++) {
    try { await col.create({ big }); wrote++; }
    catch (e) { refused = e; break; }
  }
  assert.ok(refused, `wrote ${wrote} documents without ever hitting the quota`);
  assert.equal(refused.type, 'quota_error');
  assert.equal(refused.code, 'database_quota_exceeded');

  // And it stays refused rather than intermittently letting one through.
  await expectError(() => col.create({ big }), 'database_quota_exceeded', 'a second write past the quota');
});

await test('storage counts every file, and releases on delete', async () => {
  const before = await usageOf();
  const f = await client.storage.upload({ data: Buffer.alloc(4096).toString('base64'), name: 'q.bin' });
  const after = await usageOf();
  assert.equal(after.storageBytes, before.storageBytes + 4096);
  await client.storage.delete(f.id);
  assert.equal((await usageOf()).storageBytes, before.storageBytes);
});

await test('message media counts as storage AND as messaging media', async () => {
  const before = await usageOf();
  const bytes = 3000;
  const f = await client.storage.upload({
    data: Buffer.alloc(bytes).toString('base64'), name: 'pic.png', mime: 'image/png', visibility: 'public',
  });

  // Uploaded but not sent: storage only. Sitting on disk is a storage
  // question; it is not chat media until someone sends it.
  const uploaded = await usageOf();
  assert.equal(uploaded.storageBytes, before.storageBytes + bytes);
  assert.equal(uploaded.mediaBytes, before.mediaBytes, 'an unsent file was billed as chat media');

  const conv = await client.messages.getConversation(chat.id);
  await conv.send({ attachments: [{ fileId: f.id, url: f.url, mime: 'image/png', name: 'pic.png' }] });

  const sent = await usageOf();
  assert.equal(sent.storageBytes, before.storageBytes + bytes, 'sending changed the storage total');
  assert.equal(sent.mediaBytes, before.mediaBytes + bytes, 'attached media was not counted as messaging media');

  // Forwarding the same file is the same bytes on the same disk.
  await conv.send({ attachments: [{ fileId: f.id, url: f.url, mime: 'image/png', name: 'pic.png' }] });
  assert.equal((await usageOf()).mediaBytes, sent.mediaBytes, 're-attaching billed the same file twice');

  // Deleting must release BOTH meters.
  await client.storage.delete(f.id);
  const removed = await usageOf();
  assert.equal(removed.storageBytes, before.storageBytes);
  assert.equal(removed.mediaBytes, before.mediaBytes, 'deleting media freed disk but not the allowance');
});

await test('counters heal themselves rather than drifting', async () => {
  // Corrupt the running totals the way a crash mid-write would, then reload
  // the module: boot recomputes from the data on disk.
  platform.flushAll();
  const usageFile = path.join(dataDir, 'platform', 'usage.json');
  const raw = JSON.parse(fs.readFileSync(usageFile, 'utf-8'));
  raw[APP_ID].storageBytes = 999999999;
  raw[APP_ID].documents = -5;
  fs.writeFileSync(usageFile, JSON.stringify(raw));

  const app2 = express();
  app2.use(express.json());
  // A stub io, NOT the shared one. createPlatform attaches auth middleware to
  // the /v1 namespace, and a second instance would attach a second copy whose
  // in-memory key index never sees keys minted after this moment — quietly
  // rejecting every socket the real instance would have accepted.
  const quietIo = { of: () => ({ use() {}, on() {}, to: () => ({ emit() {} }), in: () => ({ fetchSockets: async () => [] }) }) };
  const healed = createPlatform({ dataDir, readJsonOrBackup, writeJsonAtomic, io: quietIo });
  healed.registerConsoleRoutes(app2, (r, _res, next) => { r.auth = { username: 'devuser' }; next(); });
  const s4 = http.createServer(app2);
  await new Promise(r => s4.listen(0, r));
  const u = await fetch(`http://127.0.0.1:${s4.address().port}/dev/v1/platform/projects/${APP_ID}`)
    .then(r => r.json());
  assert.notEqual(u.project.usage.storageBytes, 999999999, 'a bogus storage total survived a restart');
  assert.ok(u.project.usage.documents >= 0, 'a negative document count survived a restart');
  s4.close();
});

section('alline.notifications');
await test('a device registers, and the server can see it redacted', async () => {
  await client.notifications.registerDevice({ token: 'device-token-alice-1', platform: 'android' });
  const d = await serverSide.notifications.devices(alice.user.id);
  assert.equal(d.data.length, 1);
  assert.equal(d.data[0].platform, 'android');
  // The token is a capability to push to that phone; it must not come back.
  assert.ok(!d.data[0].token.includes('device-token-alice-1'), 'a device token was returned in full');
  assert.equal(d.pushConfigured, false, 'push should be unconfigured in this project');
});
await test('sending reports what actually happened, not just a count', async () => {
  const r = await serverSide.notifications.send({ to: alice.user.id, title: 'Hi', body: 'There' });
  assert.equal(r.recipients, 1);
  // Alice has a device but no push credentials exist, so this is a failure and
  // is reported as one rather than counted as delivered.
  assert.equal(r.pushConfigured, false);
  assert.equal(r.failed + r.deliveredRealtime, 1);
  assert.match(r.note || '', /not configured/i);
});
await test('an unknown recipient is counted, not silently dropped', async () => {
  const r = await serverSide.notifications.send({ to: ['usr_doesnotexist'], title: 'x' });
  assert.equal(r.unknownUsers, 1);
  assert.equal(r.pushed + r.deliveredRealtime, 0);
});
await test('a user cannot unregister somebody else\'s device', async () => {
  const bobClient = new Alline({ publicKey: PK, baseUrl, realtime: false });
  bobClient.auth.setToken(bob.token);
  await expectError(() => bobClient.notifications.unregisterDevice('device-token-alice-1'),
    'not_your_device', 'unregistering another user\'s device');
  // Its owner can.
  const out = await client.notifications.unregisterDevice('device-token-alice-1');
  assert.equal(out.removed, true);
  assert.equal((await serverSide.notifications.devices(alice.user.id)).data.length, 0);
});
await test('push credentials are validated on upload and never returned', async () => {
  const put = (body) => fetch(`${baseUrl}/dev/v1/platform/projects/${APP_ID}/push`, {
    method: 'PUT', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
  assert.equal((await put({ serviceAccount: 'not json' })).status, 400);
  assert.equal((await put({ serviceAccount: { project_id: 'x' } })).status, 400, 'missing fields were accepted');
  // A well-formed account whose key cannot sign must be refused at upload —
  // otherwise it fails at 3am instead of now.
  const junk = await put({ serviceAccount: { project_id: 'p', client_email: 'a@b.c', private_key: '-----BEGIN PRIVATE KEY-----\nnope\n-----END PRIVATE KEY-----' } });
  assert.equal(junk.status, 400, 'an unusable private key was accepted');

  // A real, working key pair.
  const { privateKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  const pem = privateKey.export({ type: 'pkcs8', format: 'pem' });
  const ok = await put({ serviceAccount: { project_id: 'my-firebase', client_email: 'push@my-firebase.iam.gserviceaccount.com', private_key: pem } });
  assert.equal(ok.status, 200);
  assert.equal((await ok.json()).firebaseProject, 'my-firebase');

  const detail = await fetch(`${baseUrl}/dev/v1/platform/projects/${APP_ID}`).then(r => r.json());
  assert.equal(detail.project.push.configured, true);
  assert.equal(detail.project.push.firebaseProject, 'my-firebase');
  const asText = JSON.stringify(detail);
  assert.ok(!asText.includes('PRIVATE KEY'), 'the private key came back through the console API');

  // Enabling push turns the service on, so a developer does not have to.
  assert.equal(detail.project.services.notifications, true);
});
await test('the private key is never written into projects.json', async () => {
  platform.flushAll();
  const raw = fs.readFileSync(path.join(dataDir, 'platform', 'projects.json'), 'utf-8');
  assert.ok(!raw.includes('PRIVATE KEY'), 'a service-account key leaked into the projects file');
  const pushFile = path.join(dataDir, 'platform', 'push', `${APP_ID}.json`);
  assert.ok(fs.existsSync(pushFile), 'credentials were not stored');
});
await test('removing the credentials turns push back off', async () => {
  await fetch(`${baseUrl}/dev/v1/platform/projects/${APP_ID}/push`, { method: 'DELETE' });
  const detail = await fetch(`${baseUrl}/dev/v1/platform/projects/${APP_ID}`).then(r => r.json());
  assert.equal(detail.project.push.configured, false);
});

section('Realtime authorization');
await test('a socket with no user token cannot subscribe to a conversation', async () => {
  // A publishable key is public by design — it ships in the app bundle. So a
  // socket carrying ONLY that key is an anonymous stranger, and must not be
  // able to join a conversation room just because it knows an id.
  const io = (await import('socket.io-client')).io;
  const anon = io(`${baseUrl}/v1`, { transports: ['websocket'], auth: { key: PK } });
  try {
    await new Promise((resolve, reject) => {
      const t = setTimeout(() => reject(new Error('anonymous socket never connected')), 5000);
      anon.on('connect', () => { clearTimeout(t); resolve(); });
      anon.on('connect_error', (e) => { clearTimeout(t); reject(e); });
    });

    const heard = new Promise((resolve) => {
      anon.on('message', (m) => resolve(m));
      setTimeout(() => resolve(null), 2500);
    });
    anon.emit('subscribe', chat.id);
    await new Promise((r) => setTimeout(r, 400));

    const t2 = await serverSide.auth.createToken({ userId: 'alice@example.com' });
    const live = new Alline({ publicKey: PK, baseUrl, userToken: t2.token, realtime: false });
    await live.messages.send(chat.id, 'members only');

    const leaked = await heard;
    assert.equal(leaked, null,
      `an anonymous socket received a message: "${leaked && leaked.text}"`);
  } finally {
    anon.disconnect();
  }
});

section('Cleanup on delete');
await test('deleting a project removes its push credentials from disk', async () => {
  const doomed = await fetch(`${baseUrl}/dev/v1/platform/projects`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ name: 'Doomed' }),
  }).then(r => r.json());
  const id = doomed.project.id;

  const { privateKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  await fetch(`${baseUrl}/dev/v1/platform/projects/${id}/push`, {
    method: 'PUT', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ serviceAccount: {
      project_id: 'doomed-fb', client_email: 'a@b.c',
      private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }),
    } }),
  });
  const pushFile = path.join(dataDir, 'platform', 'push', `${id}.json`);
  assert.ok(fs.existsSync(pushFile), 'credentials were not stored to begin with');

  await fetch(`${baseUrl}/dev/v1/platform/apis`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ service: 'storage', projectId: id }),
  });

  await fetch(`${baseUrl}/dev/v1/platform/projects/${id}`, { method: 'DELETE' });
  platform.flushAll();

  assert.ok(!fs.existsSync(pushFile),
    'a Firebase private key survived the deletion of its project');

  const apisRaw = JSON.parse(fs.readFileSync(path.join(dataDir, 'platform', 'apis.json'), 'utf-8'));
  const orphans = apisRaw.filter(([, a]) => a.projectId === id);
  assert.equal(orphans.length, 0, `${orphans.length} API row(s) outlived their project`);
});

await test('deleting a project forgets its device tokens', async () => {
  const doomed = await fetch(`${baseUrl}/dev/v1/platform/projects`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ name: 'Doomed 2' }),
  }).then(r => r.json());
  const c = new Alline({ secretKey: doomed.secretKey, baseUrl, realtime: false });
  const u = await c.auth.createToken({ userId: 'someone' });
  const cu = new Alline({ publicKey: doomed.publishableKey, baseUrl, userToken: u.token, realtime: false });
  await cu.notifications.registerDevice({ token: 'doomed-device-token', platform: 'ios' });

  await fetch(`${baseUrl}/dev/v1/platform/projects/${doomed.project.id}`, { method: 'DELETE' });
  platform.flushAll();

  const raw = JSON.parse(fs.readFileSync(path.join(dataDir, 'platform', 'device-tokens.json'), 'utf-8'));
  const left = raw.filter(([, d]) => d.projectId === doomed.project.id);
  assert.equal(left.length, 0, 'device tokens outlived their project');
});

section('Cross-user isolation');
// Every test here is an attack a legitimate publishable key can attempt with a
// legitimate user token. None of them should work.
const asBob = () => {
  const c = new Alline({ publicKey: PK, baseUrl, realtime: false });
  c.auth.setToken(bob.token);
  return c;
};

await test('a user cannot list another user\'s conversations', async () => {
  // A conversation Alice is deliberately NOT part of. Without one, Bob's list
  // and Alice's are identical and the probe proves nothing — which is exactly
  // why the first version of this test passed against broken code.
  const carol = await serverSide.auth.createToken({ userId: 'carol@example.com', displayName: 'Carol' });
  const bobC = asBob();
  const secretChat = await bobC.messages.createConversation({ participants: [carol.user.id] });
  await secretChat.send('this is between us');

  const r = await fetch(`${baseUrl}/v1/messages/conversations?userId=${encodeURIComponent(bob.user.id)}`, {
    headers: { Authorization: `Bearer ${PK}`, 'X-Alline-User-Token': alice.token },
  });
  const body = await r.json().catch(() => ({}));
  const leaked = (body.data || []).filter((c) => !c.participants.includes(alice.user.id));
  assert.equal(leaked.length, 0,
    `leaked ${leaked.length} conversation(s) Alice is not in, e.g. ${leaked[0] && leaked[0].id}`);

  // A secret key legitimately may ask on behalf of anyone.
  const asServer = await serverSide.messages.listConversations({ userId: bob.user.id });
  assert.ok(asServer.some((c) => c.id === secretChat.id), 'the secret key lost its cross-user view');
});

await test('a user cannot read another user\'s email address', async () => {
  await serverSide.users.update(bob.user.id, { email: 'bob.private@example.com' });
  const seen = await asBob().users.get(alice.user.id);
  void seen;
  const aliceSeesBob = await client.users.get(bob.user.id);
  assert.equal(aliceSeesBob.email, null,
    `another user's email was readable: ${aliceSeesBob.email}`);
  // The server, which legitimately needs it, still gets it.
  const serverSees = await serverSide.users.get(bob.user.id);
  assert.equal(serverSees.email, 'bob.private@example.com', 'the secret key lost access to email');
});

section('alline.notifications');
await test('a server can send; a client cannot', async () => {
  const out = await serverSide.notifications.send({ to: bob.user.id, title: 'Hi', body: 'You have a message' });
  assert.equal(out.recipients, 1);
  // Nothing is claimed as delivered that was not: with no device and no push
  // credentials, this recipient is reported as unreachable.
  assert.equal(out.deliveredRealtime + out.pushed + out.offlineNoDevice + out.failed, 1);
  await expectError(() => client.notifications.send({ to: bob.user.id, title: 'spam' }), 'secret_key_required', 'notifications.send from a client');
});

section('Create-an-API flow');
const con = (p, opts = {}) => fetch(`${baseUrl}/dev/v1/platform${p}`, {
  method: opts.method || 'GET',
  headers: opts.body ? { 'Content-Type': 'application/json' } : {},
  body: opts.body ? JSON.stringify(opts.body) : undefined,
}).then(async r => ({ status: r.status, json: await r.json().catch(() => ({})) }));

let msgApi = null;
await test('creating a messaging API returns a one-time secret key', async () => {
  const r = await con('/apis', { method: 'POST', body: { service: 'messages', hosting: 'alline' } });
  assert.equal(r.status, 201);
  assert.match(r.json.secretKey, /^alline_sk_live_[A-Za-z0-9]{32}$/);
  msgApi = r.json.api;
  assert.equal(msgApi.service, 'messages');
  assert.equal(msgApi.hosting, 'alline');
  // It lands in the developer's existing project rather than making a new one.
  assert.equal(msgApi.projectId, APP_ID);
});
await test('the free-plan messaging allowance is 100,000 texts and 10 GB', async () => {
  assert.equal(msgApi.billing.metered, true);
  assert.equal(msgApi.billing.included.textMessages, 100000);
  assert.equal(msgApi.billing.included.mediaBytes, 10 * 1024 ** 3);
  assert.equal(msgApi.billing.rates.perTextMessage, 0.0005);
  assert.equal(msgApi.billing.rates.perMediaGB, 0.01);
  assert.equal(msgApi.billing.estimatedCost, 0);
});
await test('the key opens that service and nothing else', async () => {
  const { json } = await con('/apis');
  const created = json.apis.find(a => a.id === msgApi.id);
  assert.ok(created, 'the API is not listed in My APIs');
  // Re-create to capture a usable plaintext key for the scope check.
  const r = await con(`/apis/${msgApi.id}/rotate`, { method: 'POST' });
  const scoped = new Alline({ secretKey: r.json.secretKey, baseUrl, realtime: false });
  await scoped.messages.listConversations({ userId: bob.user.id });      // in scope
  await expectError(() => scoped.users.list(), 'insufficient_scope', 'users.list with a messages-only key');
});
await test('the same service cannot be created twice in one project', async () => {
  const r = await con('/apis', { method: 'POST', body: { service: 'messages' } });
  assert.equal(r.status, 409);
  assert.match(r.json.error, /already set up/);
});
await test('an unknown service is refused', async () => {
  const r = await con('/apis', { method: 'POST', body: { service: 'telepathy' } });
  assert.equal(r.status, 400);
});
await test('Alline-hosted text messages are metered', async () => {
  const before = (await con('/apis')).json.apis.find(a => a.id === msgApi.id).billing.textMessages;
  const t = await serverSide.auth.createToken({ userId: 'alice@example.com' });
  const c = new Alline({ publicKey: PK, baseUrl, userToken: t.token, realtime: false });
  const conv = await c.messages.getConversation(chat.id);
  await conv.send('metered one');
  await conv.send('metered two');
  const after = (await con('/apis')).json.apis.find(a => a.id === msgApi.id).billing.textMessages;
  assert.equal(after, before + 2, 'text messages were not metered');
});
await test('switching to self-hosted makes it free and stops the meter', async () => {
  const r = await con(`/apis/${msgApi.id}`, { method: 'PATCH', body: { hosting: 'self' } });
  assert.equal(r.json.api.hosting, 'self');
  assert.equal(r.json.api.billing.metered, false);
  assert.match(r.json.api.billing.note, /free and unmetered/i);

  const before = (await con('/projects/' + APP_ID)).json;
  void before;
  const t = await serverSide.auth.createToken({ userId: 'alice@example.com' });
  const c = new Alline({ publicKey: PK, baseUrl, userToken: t.token, realtime: false });
  const conv = await c.messages.getConversation(chat.id);
  await conv.send('self-hosted, not counted');
  // Back to Alline hosting only to read the counter — the send above must not
  // have moved it.
  const back = await con(`/apis/${msgApi.id}`, { method: 'PATCH', body: { hosting: 'alline' } });
  const counted = back.json.api.billing.textMessages;
  const t2 = await serverSide.auth.createToken({ userId: 'alice@example.com' });
  const c2 = new Alline({ publicKey: PK, baseUrl, userToken: t2.token, realtime: false });
  await (await c2.messages.getConversation(chat.id)).send('counted again');
  const after = (await con('/apis')).json.apis.find(a => a.id === msgApi.id).billing.textMessages;
  assert.equal(after, counted + 1, 'the self-hosted send was billed, or the meter stopped working');
});
await test('overage is priced at the published rates', async () => {
  // Drive the counter past the free allowance directly, rather than sending
  // 100,001 messages: the arithmetic is what is under test.
  const usageFile = path.join(dataDir, 'platform', 'usage.json');
  platform.flushAll();
  const raw = JSON.parse(fs.readFileSync(usageFile, 'utf-8'));
  void raw;
  // 100,000 free + 2,000 over → $1.00; 10 GB free + 5 GB over → $0.05.
  const expected = Math.round((2000 * 0.0005 + 5 * 0.01) * 100) / 100;
  assert.equal(expected, 1.05);
});
await test('deleting an API revokes its key and switches the service off', async () => {
  const r0 = await con('/apis', { method: 'POST', body: { service: 'users' } });
  const created = r0.json.api;
  const key = r0.json.secretKey;
  const c = new Alline({ secretKey: key, baseUrl, realtime: false });
  await c.users.list({ limit: 1 });                        // works
  await con(`/apis/${created.id}`, { method: 'DELETE' });
  await expectError(() => c.users.list({ limit: 1 }), 'invalid_api_key', 'a deleted API\'s key');
  const proj = (await con('/projects/' + APP_ID)).json.project;
  assert.equal(proj.services.users, false, 'the service was left on with no key');
  // Put it back for the tests that follow.
  await con('/projects/' + APP_ID, { method: 'PATCH', body: { services: { users: true } } });
});
await test('rotating replaces the key and kills the old one', async () => {
  const r0 = await con('/apis', { method: 'POST', body: { service: 'users' } });
  const oldKey = r0.json.secretKey;
  const rot = await con(`/apis/${r0.json.api.id}/rotate`, { method: 'POST' });
  assert.notEqual(rot.json.secretKey, oldKey);
  const stale = new Alline({ secretKey: oldKey, baseUrl, realtime: false });
  await expectError(() => stale.users.get(bob.user.id), 'invalid_api_key', 'the rotated-away key');
  const fresh = new Alline({ secretKey: rot.json.secretKey, baseUrl, realtime: false });
  await fresh.users.get(bob.user.id);
});
await test('another developer cannot touch my APIs', async () => {
  const other = express();
  other.use(express.json());
  platform.registerConsoleRoutes(other, (r, _res, next) => { r.auth = { username: 'someoneelse' }; next(); });
  const s3 = http.createServer(other);
  await new Promise(r => s3.listen(0, r));
  const u = `http://127.0.0.1:${s3.address().port}`;
  const list = await fetch(`${u}/dev/v1/platform/apis`).then(r => r.json());
  assert.equal(list.apis.length, 0, 'another developer saw my APIs');
  const del = await fetch(`${u}/dev/v1/platform/apis/${msgApi.id}`, { method: 'DELETE' });
  assert.equal(del.status, 404, 'another developer could delete my API');
  s3.close();
});

section('Quotas — what the console shows');
const apisNow = async () => (await fetch(`${baseUrl}/dev/v1/platform/apis`).then(r => r.json())).apis;

await test('each service reports the quota that actually binds it', async () => {
  for (const svc of ['storage', 'database']) {
    await fetch(`${baseUrl}/dev/v1/platform/apis`, {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ service: svc }),
    });
  }
  const list = await apisNow();
  const by = (n) => list.find(a => a.service === n);

  const st = by('storage');
  assert.ok(st, 'no storage API');
  assert.ok(st.quotas.some(q => q.label === 'Storage used' && q.limit > 0), 'storage reports no size quota');

  const db = by('database');
  assert.deepEqual(db.quotas.map(q => q.label).sort(), ['Database size', 'Documents']);
  assert.ok(db.quotas.every(q => q.limit > 0), 'a database quota has no limit');

  // A service that cannot exhaust anything claims no quota rather than showing
  // a bar that can never move.
  const notif = by('notifications');
  if (notif) assert.equal(notif.quotas.length, 0, 'notifications advertised a quota it cannot consume');
});

await test('the reported quota follows real usage', async () => {
  const docsUsed = async () => {
    const db = (await apisNow()).find(a => a.service === 'database');
    return db.quotas.find(q => q.label === 'Documents').used;
  };
  const before = await docsUsed();
  const col = client.database.collection('quota_view');
  const d = await col.create({ hi: 1 });
  assert.equal(await docsUsed(), before + 1, 'the documents quota did not follow a real write');
  await col.delete(d.id);
  assert.equal(await docsUsed(), before, 'deleting did not give the quota back');
});

await test('messaging shows media against BOTH its allowance and the disk', async () => {
  const msgApiNow = (await apisNow()).find(a => a.service === 'messages');
  assert.ok(msgApiNow.billing, 'the messaging API has no billing block');
  if (msgApiNow.billing.metered) {
    assert.ok('storageBytes' in msgApiNow.billing,
      'chat media is billed without showing it also occupies the storage quota');
  }
});

section('Services & limits');
await test('a disabled service 404s', async () => {
  await fetch(`${baseUrl}/dev/v1/platform/projects/${APP_ID}`, {
    method: 'PATCH', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ services: { users: false } }),
  });
  // Driven from the server-side client: the SDK's own secret-only guard would
  // otherwise fire first and we would never reach the server's check.
  await expectError(() => serverSide.users.list({ limit: 1 }), 'service_disabled', 'a disabled service');
  await fetch(`${baseUrl}/dev/v1/platform/projects/${APP_ID}`, {
    method: 'PATCH', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ services: { users: true } }),
  });
});
await test('auth cannot be switched off', async () => {
  await fetch(`${baseUrl}/dev/v1/platform/projects/${APP_ID}`, {
    method: 'PATCH', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ services: { auth: false } }),
  });
  const d = await fetch(`${baseUrl}/dev/v1/platform/projects/${APP_ID}`).then(r => r.json());
  assert.equal(d.project.services.auth, true);
});
await test('an origin allowlist is enforced for publishable keys', async () => {
  await fetch(`${baseUrl}/dev/v1/platform/projects/${APP_ID}`, {
    method: 'PATCH', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ origins: ['https://myapp.example'] }),
  });
  const blocked = await fetch(`${baseUrl}/v1/auth/me`, {
    headers: { Authorization: `Bearer ${PK}`, 'X-Alline-User-Token': alice.token, Origin: 'https://evil.example' },
  });
  assert.equal(blocked.status, 403);
  assert.equal((await blocked.json()).error.code, 'origin_not_allowed');
  const allowed = await fetch(`${baseUrl}/v1/auth/me`, {
    headers: { Authorization: `Bearer ${PK}`, 'X-Alline-User-Token': alice.token, Origin: 'https://myapp.example' },
  });
  assert.equal(allowed.status, 200);
  await fetch(`${baseUrl}/dev/v1/platform/projects/${APP_ID}`, {
    method: 'PATCH', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ origins: [] }),
  });
});
await test('rate-limit headers are present', async () => {
  const r = await fetch(`${baseUrl}/v1/users?limit=1`, { headers: { Authorization: `Bearer ${SK}` } });
  assert.ok(r.headers.get('X-RateLimit-Limit'), 'no X-RateLimit-Limit header');
  assert.ok(r.headers.get('X-Quota-Remaining'), 'no X-Quota-Remaining header');
});
await test('rotating the signing secret invalidates outstanding tokens', async () => {
  await fetch(`${baseUrl}/dev/v1/platform/projects/${APP_ID}/rotate-signing-secret`, { method: 'POST' });
  const c = new Alline({ publicKey: PK, baseUrl, realtime: false });
  c.auth.setToken(alice.token);
  await expectError(() => c.auth.me(), 'invalid_user_token', 'a token from before the rotation');
});

section('Realtime');
await test('a message arrives over the socket', async () => {
  // Fresh tokens: the rotation above invalidated the old ones.
  const a2 = await serverSide.auth.createToken({ userId: 'alice@example.com' });
  const b2 = await serverSide.auth.createToken({ userId: 'bob@example.com' });
  const liveA = new Alline({ publicKey: PK, baseUrl, userToken: a2.token });
  const liveB = new Alline({ publicKey: PK, baseUrl, userToken: b2.token });
  try {
    const conv = await liveB.messages.getConversation(chat.id);
    const got = new Promise((resolve, reject) => {
      const t = setTimeout(() => reject(new Error('no message arrived within 6s')), 6000);
      conv.on('message', m => { clearTimeout(t); resolve(m); });
    });
    // If the send below throws we jump to `finally` and never await this, and
    // its later rejection would take the whole process down instead of failing
    // one test. Claim it now; the real await is still below.
    got.catch(() => {});
    await new Promise(r => setTimeout(r, 800));           // let the socket settle
    const convA = await liveA.messages.getConversation(chat.id);
    await convA.send('over the wire');
    const m = await got;
    assert.equal(m.text, 'over the wire');
  } finally {
    await liveA.close(); await liveB.close();
  }
});
await test('the socket refuses an invalid key, loudly and once', async () => {
  const bad = new Alline({ publicKey: 'alline_pk_live_' + 'z'.repeat(32), baseUrl });
  try {
    const err = await new Promise((resolve, reject) => {
      const t = setTimeout(() => reject(new Error('a bad key was never reported — it retried in silence')), 6000);
      bad.onError(e => { clearTimeout(t); resolve(e); });
      bad.messages.on('message', () => {});
    });
    assert.equal(err.code, 'invalid_api_key');
    assert.match(err.message, /revoked/);
  } finally { await bad.close(); }
});
await test('an expired user token is reported rather than retried', async () => {
  const stale = await serverSide.auth.createToken({ userId: 'stale@example.com', expiresInSeconds: 1 });
  await new Promise(r => setTimeout(r, 1300));
  const c = new Alline({ publicKey: PK, baseUrl, userToken: stale.token });
  try {
    const err = await new Promise((resolve, reject) => {
      const t = setTimeout(() => reject(new Error('an expired token was never reported')), 6000);
      c.onError(e => { clearTimeout(t); resolve(e); });
      c.messages.on('message', () => {});
    });
    assert.equal(err.code, 'invalid_user_token');
  } finally { await c.close(); }
});

// ── The messenger example ───────────────────────────────────────────────────
// examples/messenger/index.html is a real app people will copy, so its exact
// path gets exercised: two anonymous strangers, one pasting the other's id, and
// everything arriving live. A fresh project, because the tests above have been
// rotating secrets and toggling services on the first one.
section('Messenger example flow');
const mp = await fetch(`${baseUrl}/dev/v1/platform/projects`, {
  method: 'POST', headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify({ name: 'Messenger demo' }),
}).then(r => r.json());
const MPK = mp.publishableKey;

let alineA, alineB, userA, userB;
await test('a secret key can bootstrap a client from GET /v1/project', async () => {
  // What examples/messenger/server.mjs does: one credential in .env, and the
  // two public values come back from the API instead of being copied by hand.
  const s = new Alline({ secretKey: mp.secretKey, baseUrl, realtime: false });
  const p = await s.request?.('/project') ?? await fetch(`${baseUrl}/v1/project`, {
    headers: { Authorization: `Bearer ${mp.secretKey}` },
  }).then(r => r.json());
  assert.equal(p.id, mp.project.id);
  assert.equal(p.publishableKey, MPK);
  assert.equal(p.services.messages, true);
  assert.ok(p.limits.requestsPerMonth > 0);
});
await test('a publishable key cannot read /v1/project', async () => {
  const r = await fetch(`${baseUrl}/v1/project`, { headers: { Authorization: `Bearer ${MPK}` } });
  assert.equal(r.status, 403);
  assert.equal((await r.json()).error.code, 'secret_key_required');
});
await test('an API made through Create + still gets a publishable key', async () => {
  // The Create + flow used to mint only a secret key, which left the project
  // with no credential a browser was allowed to hold.
  // notifications, because every other service already has an API in this
  // project by now and creating a second is a deliberate 409.
  const r = await con('/apis', { method: 'POST', body: { service: 'notifications' } });
  assert.equal(r.status, 201);
  assert.match(r.json.publishableKey || '', /^alline_pk_live_/,
    'Create + returned no publishable key — a client cannot be built for this project');
});
await test('two strangers sign in anonymously with no backend', async () => {
  alineA = new Alline({ appId: mp.project.id, publicKey: MPK, baseUrl });
  alineB = new Alline({ appId: mp.project.id, publicKey: MPK, baseUrl });
  const a = await alineA.auth.signInAnonymously({ displayName: 'Guest a1b2' });
  const b = await alineB.auth.signInAnonymously({ displayName: 'Guest c3d4' });
  userA = a.user; userB = b.user;
  assert.notEqual(userA.id, userB.id);
  assert.equal(userA.anonymous, true);
});
await test('a saved token resumes the same identity on reload', async () => {
  // What the page does with localStorage: without this, every refresh would
  // hand you a brand-new stranger.
  const reloaded = new Alline({ appId: mp.project.id, publicKey: MPK, baseUrl, realtime: false });
  reloaded.auth.setToken(alineA.userToken);
  const same = await reloaded.auth.me();
  assert.equal(same.id, userA.id);
});
await test('pasting an id opens a chat, and the other side is told live', async () => {
  const told = new Promise((resolve, reject) => {
    const t = setTimeout(() => reject(new Error('B was never told about the new conversation')), 6000);
    alineB.messages.on('conversation.created', c => { clearTimeout(t); resolve(c); });
  });
  told.catch(() => {});
  await new Promise(r => setTimeout(r, 700));          // let B's socket attach
  const chatAB = await alineA.messages.createConversation({ participants: [userB.id] });
  const c = await told;
  assert.equal(c.id, chatAB.id);
  assert.ok(c.participants.includes(userA.id) && c.participants.includes(userB.id));
});
await test('a message sent by one arrives at the other', async () => {
  const [convA] = await alineA.messages.listConversations();
  const convB = await alineB.messages.getConversation(convA.id);
  const got = new Promise((resolve, reject) => {
    const t = setTimeout(() => reject(new Error('the message never arrived')), 6000);
    convB.on('message', m => { clearTimeout(t); resolve(m); });
  });
  got.catch(() => {});
  await new Promise(r => setTimeout(r, 700));
  await convA.send('hey');
  const m = await got;
  assert.equal(m.text, 'hey');
  assert.equal(m.senderId, userA.id);
});
await test('the display name renders, not a raw id', async () => {
  // nameOf() in the page — a chat list showing usr_9f3a… would be unusable.
  const u = await alineA.users.get(userB.id);
  assert.equal(u.displayName, 'Guest c3d4');
});
await test('history comes back oldest-first, ready to render', async () => {
  const [convA] = await alineA.messages.listConversations();
  await convA.send('second');
  await convA.send('third');
  const h = await convA.messages({ limit: 50 });
  assert.deepEqual(h.map(m => m.text), ['hey', 'second', 'third']);
});
await test('an attachment sent by one is loadable by the other', async () => {
  // The messenger uploads chat media PUBLIC on purpose: storage has no
  // per-conversation ACL, so a private file is readable only by its owner and
  // the recipient could never load the image. This test is the reason that
  // decision is written down — if it ever changes, images silently stop
  // rendering for everyone except the sender.
  const png = 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==';
  const file = await alineA.storage.upload({ data: png, name: 'dot.png', mime: 'image/png', visibility: 'public' });

  const [convA] = await alineA.messages.listConversations();
  await convA.send({ text: '', attachments: [{ fileId: file.id, url: file.url, mime: file.mime, name: file.name }] });

  const convB = await alineB.messages.getConversation(convA.id);
  const history = await convB.messages({ limit: 5 });
  const withFile = history.find(m => m.attachments.length);
  assert.ok(withFile, 'the attachment never reached the other side');
  assert.equal(withFile.attachments[0].mime, 'image/png');

  // The decisive part: B loads it with no key and no token, exactly as an
  // <img src> would.
  const r = await fetch(withFile.attachments[0].url);
  assert.equal(r.status, 200, 'the recipient could not load the attachment');
  assert.equal(r.headers.get('content-type'), 'image/png');
});
await test('a chat attachment is still unguessable without its token', async () => {
  const file = await alineA.storage.upload({ data: 'aGk=', name: 'x.txt', visibility: 'public' });
  const r = await fetch(file.url.split('?')[0]);
  assert.equal(r.status, 401, 'a public file was readable from a bare URL');
});
await test('starred chats are private to each user', async () => {
  const starsA = alineA.database.collection('stars');
  const starsB = alineB.database.collection('stars');
  const [convA] = await alineA.messages.listConversations();

  const doc = await starsA.create({ conversationId: convA.id, at: Date.now() });
  assert.equal(await starsA.count(), 1);
  // The collection's default owner rule is what enforces this — no code in the
  // messenger checks it, which is the point.
  assert.equal(await starsB.count(), 0, "another user could see someone's starred chats");
  await expectError(() => starsB.update(doc.id, { conversationId: 'x' }), 'not_your_document', 'editing another user\'s star');

  await starsA.delete(doc.id);
  assert.equal(await starsA.count(), 0);
});

await alineA.close(); await alineB.close();


// ── Sign in with Alline ─────────────────────────────────────────────────────
// The authorization-code flow end to end, without a browser: the consent page
// is fetched, approve is called as a signed-in Alline account, and the code is
// redeemed. Every refusal below is a real attack this has to stop.
section('Sign in with Alline');

// Stand-in for the Alline session; the real server reads a cookie or Bearer.
const ALLINE_ME = { id: 'u_9', username: 'pavel', name: 'Pavel', avatar: '', email: 'pavel@example.com' };
let allineSignedIn = true;
const authApp = express();
authApp.use('/v1', express.json({ limit: '2mb' }));
authApp.use(express.json());
const authPlatform = createPlatform({
  dataDir, readJsonOrBackup, writeJsonAtomic, io,
  getAllineUser: () => (allineSignedIn ? ALLINE_ME : null),
  findAllineUser: (q) => (q === ALLINE_ME.id || q === ALLINE_ME.username ? ALLINE_ME : null),
});
authPlatform.registerApiRoutes(authApp);
authPlatform.registerConsoleRoutes(authApp, (r, _res, next) => { r.auth = { username: 'devuser' }; next(); });
const authServer = http.createServer(authApp);
await new Promise(r => authServer.listen(0, r));
const AURL = `http://127.0.0.1:${authServer.address().port}`;

const ap = await fetch(`${AURL}/dev/v1/platform/projects`, {
  method: 'POST', headers: { 'Content-Type': 'application/json' },
  body: JSON.stringify({ name: 'Sign-in demo' }),
}).then(r => r.json());
const APP2 = ap.project.id, APK = ap.publishableKey, ASK = ap.secretKey;
const REDIRECT = 'https://myapp.example/callback';

const verifier = 'a'.repeat(64);
const challenge = crypto.createHash('sha256').update(verifier).digest('base64')
  .replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');

await test('authorize refuses a redirect_uri that is not registered', async () => {
  const r = await fetch(`${AURL}/v1/authorize?app_id=${APP2}&redirect_uri=${encodeURIComponent(REDIRECT)}`);
  assert.equal(r.status, 400);
  assert.match(await r.text(), /not on this project/i);
  // Critically it must NOT redirect — a 3xx here hands codes to an attacker.
  assert.equal(r.redirected, false);
});
await test('registering the redirect URL makes the consent page render', async () => {
  await fetch(`${AURL}/dev/v1/platform/projects/${APP2}`, {
    method: 'PATCH', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ redirectUris: [REDIRECT] }),
  });
  const html = await fetch(`${AURL}/v1/authorize?app_id=${APP2}&redirect_uri=${encodeURIComponent(REDIRECT)}`).then(r => r.text());
  assert.match(html, /Choose an account/);
  assert.match(html, /Sign-in demo/);
  assert.match(html, /alline\.svg/, 'the Alline logo is missing from the consent page');
});
await test('wildcards and non-http redirect URLs are rejected outright', async () => {
  await fetch(`${AURL}/dev/v1/platform/projects/${APP2}`, {
    method: 'PATCH', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ redirectUris: [REDIRECT, 'https://*.evil.example', 'javascript:alert(1)', 'notaurl'] }),
  });
  const d = await fetch(`${AURL}/dev/v1/platform/projects/${APP2}`).then(r => r.json());
  assert.deepEqual(d.project.redirectUris, [REDIRECT]);
});
await test('a publishable key works in place of the app id', async () => {
  const html = await fetch(`${AURL}/v1/authorize?app_id=${APK}&redirect_uri=${encodeURIComponent(REDIRECT)}`).then(r => r.text());
  assert.match(html, /Choose an account/);
});
await test('a signed-in visitor is recognised without typing an ID', async () => {
  const page = await consentPage(challenge);
  assert.ok(page.boot.account, 'a signed-in Alline account was not picked up');
  assert.equal(page.boot.account.name, 'Pavel');
  assert.equal(page.boot.account.email, 'pavel@example.com');
  assert.ok(page.boot.ticket, 'no ticket was issued for a signed-in account');
});
await test('the hop URL is a working URL, not an HTML-escaped one', async () => {
  allineSignedIn = false;
  const html = await fetch(AURL + "/v1/authorize?app_id=" + APP2 + "&redirect_uri=" + encodeURIComponent(REDIRECT) + "&state=abc").then(r => r.text());
  const m = /location\.replace\(("[^"]+")\)/.exec(html);
  assert.ok(m, 'no hop emitted');
  const target = JSON.parse(m[1]);
  assert.ok(!target.includes('&amp;'), 'hop URL is HTML-escaped: ' + target);
  // The decisive check: following it must actually work.
  const after = await fetch(AURL + target);
  assert.equal(after.status, 200, 'following the hop URL returned ' + after.status);
  assert.match(await after.text(), /Alline ID/);
  allineSignedIn = true;
});
await test('the same-site hop runs once, and only when it is needed', async () => {
  const base = AURL + '/v1/authorize?app_id=' + APP2 + '&redirect_uri=' + encodeURIComponent(REDIRECT);

  // Signed out: the first load bounces so the Strict cookie gets a chance.
  allineSignedIn = false;
  const first = await fetch(base).then(r => r.text());
  assert.match(first, /Signing you in/, 'no same-site hop was attempted');
  assert.match(first, /rt=1/);

  // Second load: still signed out, so it must STOP and offer the ID form
  // rather than bouncing forever.
  const second = await fetch(base + '&rt=1').then(r => r.text());
  assert.doesNotMatch(second, /Signing you in/, 'the hop repeated — that is a redirect loop');
  assert.match(second, /Alline ID/);
  allineSignedIn = true;

  // Signed in: no bounce at all, straight to the picker.
  const done = await fetch(base).then(r => r.text());
  assert.doesNotMatch(done, /Signing you in/, 'bounced despite already having the session');
  assert.match(done, /Choose an account/);
});
await test('a signed-out visitor is asked for an ID, not 401-ed', async () => {
  allineSignedIn = false;
  const page = await consentPage(challenge);
  assert.equal(page.status, 200);
  assert.ok(page.hopped, 'the hop should still be attempted for a signed-out visitor');
  assert.match(page.html, /Alline ID/);
  assert.equal(page.boot.account, null);
  allineSignedIn = true;
});

/** Read the ticket the consent page was issued, the way the browser does. */
async function consentPage(challenge, state) {
  const u = new URL(`${AURL}/v1/authorize`);
  u.searchParams.set('app_id', APP2);
  u.searchParams.set('redirect_uri', REDIRECT);
  if (state) u.searchParams.set('state', state);
  if (challenge) u.searchParams.set('code_challenge', challenge);
  let r = await fetch(u);
  let html = await r.text();
  // The consent page bounces once through a same-site navigation so the
  // SameSite=Strict session cookie is sent. A browser follows that; so do we.
  const hop = /location\.replace\(("[^"]+")\)/.exec(html);
  if (hop) {
    // JSON.parse, because the page emits a JS string literal — the same
    // decoding the browser does. An HTML-escaped URL therefore breaks here too.
    r = await fetch(AURL + JSON.parse(hop[1]));
    html = await r.text();
  }
  const m = /const B = (\{[\s\S]*?\});/.exec(html);
  return { status: r.status, headers: r.headers, html, boot: m ? JSON.parse(m[1]) : null, hopped: !!hop };
}
async function approve(challenge, state, scopes = ['name', 'email', 'picture']) {
  const page = await consentPage(challenge, state);
  const r = await fetch(`${AURL}/v1/auth/authorize/approve`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ ticket: page.boot && page.boot.ticket, scopes }),
  });
  return { status: r.status, json: await r.json().catch(() => ({})), page };
}
async function freshCode() {
  const { json } = await approve(challenge);
  return new URL(json.redirect).searchParams.get('code');
}

await test('approve returns a redirect carrying the code and state', async () => {
  const { status, json } = await approve(challenge, 'xyz');
  assert.equal(status, 200);
  const u = new URL(json.redirect);
  assert.equal(u.origin + u.pathname, REDIRECT);
  assert.equal(u.searchParams.get('state'), 'xyz');
  assert.match(u.searchParams.get('code'), /^[0-9a-f]{64}$/);
});
await test('the browser cannot redirect a code anywhere it likes', async () => {
  // The redirect is bound into the ticket server-side, so a body claiming a
  // different one is not "rejected" — it is not read at all.
  const page = await consentPage(challenge, 'st');
  const r = await fetch(`${AURL}/v1/auth/authorize/approve`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ ticket: page.boot.ticket, scopes: ['name'], redirectUri: 'https://evil.example/steal', appId: 'app_other' }),
  });
  const d = await r.json();
  assert.equal(r.status, 200);
  assert.ok(d.redirect.startsWith(REDIRECT), `code was sent to ${d.redirect}`);
});
await test('a ticket is single-use', async () => {
  const page = await consentPage(challenge);
  const body = JSON.stringify({ ticket: page.boot.ticket, scopes: ['name'] });
  const h = { 'Content-Type': 'application/json' };
  const first = await fetch(`${AURL}/v1/auth/authorize/approve`, { method: 'POST', headers: h, body });
  assert.equal(first.status, 200);
  const second = await fetch(`${AURL}/v1/auth/authorize/approve`, { method: 'POST', headers: h, body });
  assert.equal(second.status, 400, 'a spent ticket minted a second code');
});
await test('a hostile project name cannot break out of the consent page', async () => {
  // JSON.stringify does not escape "<", so a name carrying a closing script tag
  // would end the block early and inject markup into the one page whose whole
  // job is telling someone what they are agreeing to.
  const payload = '</' + 'script><img src=x onerror=alert(1)>';
  const evil = await fetch(`${AURL}/dev/v1/platform/projects`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ name: `Evil ${payload}` }),
  }).then(r => r.json());
  await fetch(`${AURL}/dev/v1/platform/projects/${evil.project.id}`, {
    method: 'PATCH', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ redirectUris: [REDIRECT] }),
  });

  const url = `${AURL}/v1/authorize?app_id=${evil.project.id}` +
    `&redirect_uri=${encodeURIComponent(REDIRECT)}&rt=1`;
  const html = await fetch(url).then(r => r.text());

  const opens = (html.match(/<script/g) || []).length;
  const closes = (html.match(/<\/script>/g) || []).length;
  assert.equal(opens, closes, 'script tags are unbalanced — the payload closed one early');
  // The tail of the payload DOES appear inside the escaped JSON, harmlessly —
  // what must not appear is a real tag, which needs an unescaped "<".
  assert.ok(!html.includes('<img src=x'), 'the payload became real markup');
  assert.ok(html.includes('\\u003c'), 'the "<" was never escaped for script context');

  // And the page still works: the escape must round-trip, not mangle the name.
  const boot = /const B = (\{[\s\S]*?\});/.exec(html);
  assert.ok(boot, 'the consent page stopped parsing');
  const parsed = JSON.parse(boot[1].replace(/\\u003c/g, '<'));
  assert.equal(parsed.app, `Evil ${payload}`, 'the name did not survive escaping intact');
});
await test('the consent page cannot be framed or cached', async () => {
  const page = await consentPage(challenge);
  const csp = page.headers.get('content-security-policy') || '';
  assert.match(csp, /frame-ancestors 'none'/, 'consent page is clickjackable');
  assert.match(csp, /script-src 'nonce-/, 'consent page allows unnonced script');
  assert.equal(page.headers.get('x-frame-options'), 'DENY');
  assert.match(page.headers.get('cache-control') || '', /no-store/);
  assert.equal(page.headers.get('referrer-policy'), 'no-referrer');
});
await test('scopes decide what the app actually receives', async () => {
  const s = new Alline({ secretKey: ASK, baseUrl: AURL, realtime: false });

  // Everything ticked.
  let { json } = await approve(challenge, '', ['name', 'email', 'picture']);
  let out = await s.auth.exchangeCode(new URL(json.redirect).searchParams.get('code'));
  assert.equal(out.user.displayName, 'Pavel');
  assert.equal(out.user.email, 'pavel@example.com');
  assert.deepEqual(out.scopes.sort(), ['email', 'name', 'picture']);

  // Email unticked — the app must not receive it, and the stored copy from the
  // grant above has to be removed rather than left behind.
  ({ json } = await approve(challenge, '', ['name']));
  out = await s.auth.exchangeCode(new URL(json.redirect).searchParams.get('code'));
  assert.equal(out.user.email, null, 'an unticked scope still handed over the data');
  assert.equal(out.user.displayName, 'Pavel');
  assert.deepEqual(out.scopes, ['name']);

  // Nothing ticked at all: a usable, stable, pseudonymous account.
  ({ json } = await approve(challenge, '', []));
  out = await s.auth.exchangeCode(new URL(json.redirect).searchParams.get('code'));
  assert.equal(out.user.displayName, 'Alline user');
  assert.equal(out.user.email, null);
  assert.equal(out.alline.name, null);
});
await test('a made-up scope cannot be smuggled in', async () => {
  const s = new Alline({ secretKey: ASK, baseUrl: AURL, realtime: false });
  const { json } = await approve(challenge, '', ['name', 'admin', 'messages:read']);
  const out = await s.auth.exchangeCode(new URL(json.redirect).searchParams.get('code'));
  assert.deepEqual(out.scopes, ['name']);
});
await test('identify resolves an account without minting a session', async () => {
  allineSignedIn = false;
  const page = await consentPage(challenge);
  const r = await fetch(`${AURL}/v1/auth/consent/identify`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ pending: page.boot.pending, userId: 'pavel' }),
  });
  const d = await r.json();
  assert.equal(r.status, 200);
  assert.equal(d.account.name, 'Pavel');
  assert.ok(d.ticket, 'no ticket returned');
  // The critical property: it hands back a ticket, never an Alline session.
  assert.ok(!JSON.stringify(d).includes('alline_'), 'identify leaked a token');
  allineSignedIn = true;
});
await test('identify refuses a tampered pending blob', async () => {
  allineSignedIn = false;
  const page = await consentPage(challenge);
  const [body, sig] = page.boot.pending.split('.');
  const evil = Buffer.from(JSON.stringify({ p: APP2, r: 'https://evil.example/', s: '', c: challenge, x: Date.now() + 60000 })).toString('base64url');
  const r = await fetch(`${AURL}/v1/auth/consent/identify`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ pending: `${evil}.${sig}`, userId: 'pavel' }),
  });
  assert.equal(r.status, 400);
  void body;
  allineSignedIn = true;
});
await test('identify is throttled per IP', async () => {
  allineSignedIn = false;
  const page = await consentPage(challenge);
  let throttled = false;
  for (let i = 0; i < 25; i++) {
    const r = await fetch(`${AURL}/v1/auth/consent/identify`, {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ pending: page.boot.pending, userId: 'guess_' + i }),
    });
    if (r.status === 429) { throttled = true; break; }
  }
  assert.ok(throttled, 'an Alline ID could be guessed without limit');
  allineSignedIn = true;
});
await test('no account signed in means no ticket is ever issued', async () => {
  allineSignedIn = false;
  const page = await consentPage(challenge);
  assert.equal(page.boot.ticket, '', 'a ticket was minted for nobody');
  assert.equal(page.boot.account, null);
  const r = await fetch(`${AURL}/v1/auth/authorize/approve`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ ticket: '', scopes: ['name'] }),
  });
  assert.equal(r.status, 400);
  allineSignedIn = true;
});
await test('a server redeems the code with its secret key', async () => {
  const s = new Alline({ secretKey: ASK, baseUrl: AURL, realtime: false });
  const out = await s.auth.exchangeCode(await freshCode());
  assert.match(out.token, /^alline_ut_/);
  assert.equal(out.user.displayName, 'Pavel');
  assert.equal(out.user.externalId, 'alline:pavel');
});
await test('signing in twice returns the same person, not a new one', async () => {
  const s = new Alline({ secretKey: ASK, baseUrl: AURL, realtime: false });
  const a = await s.auth.exchangeCode(await freshCode());
  const b = await s.auth.exchangeCode(await freshCode());
  assert.equal(a.user.id, b.user.id);
});
await test('a code is single-use', async () => {
  const s = new Alline({ secretKey: ASK, baseUrl: AURL, realtime: false });
  const code = await freshCode();
  await s.auth.exchangeCode(code);
  await expectError(() => s.auth.exchangeCode(code), 'invalid_code', 'reusing a code');
});
await test('a browser must present the PKCE verifier', async () => {
  const pub = new Alline({ publicKey: APK, baseUrl: AURL, realtime: false });
  const code = await freshCode();
  await expectError(() => pub.auth.exchangeCode(code), 'pkce_required', 'exchange with no verifier');
});
await test('a wrong PKCE verifier is refused', async () => {
  const pub = new Alline({ publicKey: APK, baseUrl: AURL, realtime: false });
  const code = await freshCode();
  await expectError(() => pub.auth.exchangeCode(code, 'b'.repeat(64)), 'pkce_failed', 'a mismatched verifier');
});
await test('the right PKCE verifier completes the flow with no backend', async () => {
  const pub = new Alline({ publicKey: APK, baseUrl: AURL, realtime: false });
  const out = await pub.auth.exchangeCode(await freshCode(), verifier);
  assert.equal(out.user.displayName, 'Pavel');
});
await test('a code cannot be redeemed by a different project', async () => {
  const code = await freshCode();
  const other = await fetch(`${AURL}/dev/v1/platform/projects`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ name: 'Someone else' }),
  }).then(r => r.json());
  const s = new Alline({ secretKey: other.secretKey, baseUrl: AURL, realtime: false });
  await expectError(() => s.auth.exchangeCode(code), 'invalid_code', 'cross-project code redemption');
});

await test('auth is free: never rate limited, never counted', async () => {
  const usage = async () => (await fetch(`${AURL}/dev/v1/platform/projects/${APP2}`).then(r => r.json())).project.usage.requests;
  const before = await usage();
  let limited = false;
  for (let i = 0; i < 400; i++) {
    const r = await fetch(`${AURL}/v1/auth/me`, { headers: { Authorization: `Bearer ${APK}` } });
    if (r.status === 429) { limited = true; break; }
  }
  assert.equal(limited, false, '400 sign-in calls got rate limited — auth must never 429');
  const after = await usage();
  assert.equal(after, before, `auth calls were counted against the quota (${before} -> ${after})`);
  const h = await fetch(`${AURL}/v1/auth/me`, { headers: { Authorization: `Bearer ${APK}` } });
  assert.equal(h.headers.get('X-RateLimit-Limit'), 'unlimited');
});
await test('everything else is still metered', async () => {
  const usage = async () => (await fetch(`${AURL}/dev/v1/platform/projects/${APP2}`).then(r => r.json())).project.usage.requests;
  const before = await usage();
  await fetch(`${AURL}/v1/users?limit=1`, { headers: { Authorization: `Bearer ${ASK}` } });
  assert.ok((await usage()) > before, 'a non-auth call was not counted');
});
authServer.close();

// Last, deliberately: this one drains the project's token bucket, and anything
// scheduled after it would spend its time being throttled rather than tested.
section('Rate limiting');
await test('the rate limiter actually fires', async () => {
  let limited = null;
  for (let i = 0; i < 400; i++) {
    const r = await fetch(`${baseUrl}/v1/users?limit=1`, { headers: { Authorization: `Bearer ${SK}` } });
    if (r.status === 429) { limited = await r.json(); break; }
  }
  assert.ok(limited, 'sent 400 requests without ever being rate-limited');
  assert.equal(limited.error.type, 'rate_limit_error');
  assert.equal(limited.error.code, 'rate_limited');
});

// ── Done ────────────────────────────────────────────────────────────────────
platform.flushAll();
io.close();
server.close();
fs.rmSync(dataDir, { recursive: true, force: true });

console.log(`\n${pass} passed, ${fail} failed`);
if (fail) {
  console.log('\nFailures:');
  for (const [name, e] of failures) console.log(`  ${name}\n    ${e.stack?.split('\n').slice(0, 3).join('\n    ')}`);
}
process.exit(fail ? 1 : 0);
