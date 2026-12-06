// Key transparency: the server log (kt.ts) against the client verifier
// (ktReplay / ktVerifySth / ktMatches in e2e3.ts — what every client runs).
//
//   npx tsc && node dist/kt.test.js

import crypto from 'crypto';
import fs from 'fs';
import os from 'os';
import path from 'path';
import { KtLog, KtKeys, addMessage, keysMessage, ktAccountFingerprint } from './kt';
import * as E from './e2e3';

let pass = 0, fail = 0;
const check = (name: string, ok: boolean, detail = '') => {
  if (ok) { pass++; console.log('  PASS  ' + name); }
  else { fail++; console.log('  FAIL  ' + name + (detail ? '  — ' + detail : '')); }
};

function rsaDevice() {
  const { publicKey, privateKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  const pk = publicKey.export({ type: 'spki', format: 'der' }).toString('base64');
  const sign = (msg: string) => crypto.sign('sha256', Buffer.from(msg, 'utf8'), privateKey).toString('base64');
  return { pk, sign };
}

/** A client: pinned key, its own copy of the log, its replayed state. */
class Client {
  entries: string[] = [];
  state: E.KtState = new Map();
  genesisOpen = true;
  problems: E.KtProblem[] = [];
  constructor(private log: KtLog, private pinned: string) {}
  async sync(): Promise<'ok' | 'bad-sth' | 'rewritten' | 'rollback'> {
    const head = this.log.signedHead();
    const sth = await E.ktVerifySth(head.sth, head.sig, this.pinned);
    if (!sth) return 'bad-sth';
    if (sth.size < this.entries.length) return 'rollback';
    const fresh = this.log.range(this.entries.length, sth.size - this.entries.length);
    const all = this.entries.concat(fresh);
    const leaves = await Promise.all(all.map((e) => E.ktLeafHash(e)));
    if (E.ktHex(await E.ktMerkleRoot(leaves)) !== sth.root) return 'rewritten';
    const r = await E.ktReplay(fresh, this.state, this.entries.length, this.genesisOpen);
    this.genesisOpen = r.genesisOpen;
    this.problems.push(...r.problems);
    this.entries = all;
    return 'ok';
  }
}

async function main(): Promise<void> {
  console.log('\nKey transparency — server log vs client verifier\n');
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'kt-'));
  const log = new KtLog(dir, ktAccountFingerprint);

  const a1 = rsaDevice(), a2 = rsaDevice(), b1 = rsaDevice();
  const alice: { deviceId: string; keys: KtKeys }[] = [
    { deviceId: 'A1', keys: { pk: a1.pk, iks: 'BAliceSign', ikd: 'BAliceDh' } },
    { deviceId: 'A2', keys: { pk: a2.pk } },
  ];
  log.reconcile('alice', alice, { genesis: true });
  log.reconcile('bob', [{ deviceId: 'B1', keys: { pk: b1.pk } }], { genesis: true });

  // The fingerprint the log commits to IS the security-code fingerprint.
  const viaE2E3 = await E.accountFingerprint('alice', alice.map((d) => ({
    deviceId: d.deviceId, publicKey: d.keys.pk, ikSign: d.keys.iks, ikDh: d.keys.ikd,
  })));
  const viaKt = ktAccountFingerprint('alice', new Map(alice.map((d) => [d.deviceId, d.keys])), ['A1', 'A2']);
  check('log fingerprint == security-code fingerprint', viaE2E3 === viaKt);

  const c = new Client(log, log.publicKey);
  check('client syncs genesis', (await c.sync()) === 'ok');
  check('genesis replays with no problems', c.problems.length === 0, JSON.stringify(c.problems));
  const served = (u: string, list: { deviceId: string; keys: KtKeys }[]) =>
    E.ktMatches(c.state, u, list.map((d) => ({ deviceId: d.deviceId, publicKey: d.keys.pk, ikSign: d.keys.iks, ikDh: d.keys.ikd, pq: !!d.keys.pq })));
  check('served list matches the log', served('alice', alice));

  // Wrong pinned key → nothing is believed.
  const other = new KtLog(fs.mkdtempSync(path.join(os.tmpdir(), 'kt2-')), ktAccountFingerprint);
  check('a head signed by another key is refused', (await new Client(log, other.publicKey).sync()) === 'bad-sth');

  // A properly approved device: A1 signs the addition.
  const a3 = rsaDevice();
  const a3keys: KtKeys = { pk: a3.pk };
  log.offerSignature('alice', 'A3', a3keys, 'A1', a1.sign(addMessage('alice', 'A3', a3keys)));
  alice.push({ deviceId: 'A3', keys: a3keys });
  log.reconcile('alice', alice);
  await c.sync();
  check('signed approval verifies', c.problems.length === 0, JSON.stringify(c.problems));
  check('list with the approved device matches', served('alice', alice));

  // The device publishes E2E3 keys and signs them itself.
  const a3new: KtKeys = { pk: a3.pk, iks: 'BA3Sign', ikd: 'BA3Dh' };
  log.offerSignature('alice', 'A3', a3new, 'A3', a3.sign(keysMessage('alice', 'A3', a3new)));
  alice[2] = { deviceId: 'A3', keys: a3new };
  log.reconcile('alice', alice);
  await c.sync();
  check('self-signed key change verifies', c.problems.length === 0, JSON.stringify(c.problems));

  // The device starts publishing ML-KEM prekeys: a self-signed key change.
  const a3pq: KtKeys = { ...a3new, pq: true };
  log.offerSignature('alice', 'A3', a3pq, 'A3', a3.sign(keysMessage('alice', 'A3', a3pq)));
  alice[2] = { deviceId: 'A3', keys: a3pq };
  log.reconcile('alice', alice);
  await c.sync();
  check('post-quantum capability is logged (self-signed)', c.problems.length === 0 && E.ktDevicePq(c.state, 'alice', 'A3'),
    JSON.stringify(c.problems));
  check('a served list hiding the capability no longer matches the log', !served('alice',
    alice.map((d) => d.deviceId === 'A3' ? { deviceId: 'A3', keys: { ...d.keys, pq: false } } : d)));

  // Gaining the capability unsigned is benign (it can only make senders stricter).
  const nG = c.problems.length;
  alice[1] = { deviceId: 'A2', keys: { ...alice[1].keys, pq: true } };
  log.reconcile('alice', alice);
  await c.sync();
  check('gaining post-quantum capability needs no signature', c.problems.length === nG, JSON.stringify(c.problems.slice(nG)));

  // DOWNGRADE: the server quietly withdraws A3's post-quantum capability.
  const nD = c.problems.length;
  alice[2] = { deviceId: 'A3', keys: { ...alice[2].keys, pq: false } };
  log.reconcile('alice', alice);
  await c.sync();
  check('an unsigned withdrawal of post-quantum capability is flagged',
    c.problems.slice(nD).some((p) => p.kind === 'unsigned-keys' && p.dev === 'A3'));

  // ATTACK 1: the server adds a device to bob with no approval.
  const evil = rsaDevice();
  log.reconcile('bob', [{ deviceId: 'B1', keys: { pk: b1.pk } }, { deviceId: 'EVIL', keys: { pk: evil.pk } }]);
  await c.sync();
  check('unapproved addition is flagged', c.problems.some((p) => p.kind === 'unsigned-add' && p.dev === 'EVIL'));

  // ATTACK 2: an approval "signed" by a device that isn't on the account.
  const n = c.problems.length;
  const mallory = rsaDevice();
  const e2: KtKeys = { pk: rsaDevice().pk };
  log.offerSignature('bob', 'EVIL2', e2, 'NOPE', mallory.sign(addMessage('bob', 'EVIL2', e2)));
  log.reconcile('bob', [{ deviceId: 'B1', keys: { pk: b1.pk } }, { deviceId: 'EVIL', keys: { pk: evil.pk } }, { deviceId: 'EVIL2', keys: e2 }]);
  await c.sync();
  check('approval by a device not on the account is flagged', c.problems.slice(n).some((p) => p.kind === 'unknown-signer'));

  // ATTACK 3: a forged signature from a real device id.
  const n3 = c.problems.length;
  const e3: KtKeys = { pk: rsaDevice().pk };
  log.offerSignature('bob', 'EVIL3', e3, 'B1', mallory.sign(addMessage('bob', 'EVIL3', e3)));
  log.reconcile('bob', [{ deviceId: 'B1', keys: { pk: b1.pk } }, { deviceId: 'EVIL', keys: { pk: evil.pk } },
    { deviceId: 'EVIL2', keys: e2 }, { deviceId: 'EVIL3', keys: e3 }]);
  await c.sync();
  check('forged signature is flagged', c.problems.slice(n3).some((p) => p.kind === 'bad-signature'));

  // ATTACK 4: a late entry labelled "genesis".
  const n4 = c.problems.length;
  log.reconcile('carol', [{ deviceId: 'C1', keys: { pk: rsaDevice().pk } }], { genesis: true });
  await c.sync();
  check('a late "genesis" entry is flagged', c.problems.slice(n4).some((p) => p.kind === 'unknown-signer'));

  // ATTACK 5: wipe an account and re-add as if it were brand new.
  const n5 = c.problems.length;
  log.reconcile('alice', []);
  log.reconcile('alice', [{ deviceId: 'TAKEOVER', keys: { pk: rsaDevice().pk } }]);
  await c.sync();
  check('wipe-and-re-add ("first use" again) is flagged', c.problems.slice(n5).some((p) => p.dev === 'TAKEOVER'));

  // ATTACK 6: key substitution without the device's signature.
  const n6 = c.problems.length;
  log.reconcile('bob', [{ deviceId: 'B1', keys: { pk: b1.pk, iks: 'BSwap', ikd: 'BSwapDh' } }]);
  await c.sync();
  check('unsigned key change is flagged', c.problems.slice(n6).some((p) => p.kind === 'unsigned-keys' && p.dev === 'B1'));

  // ATTACK 7: serve a device that isn't in the log.
  check('a served device missing from the log is caught',
    !served('bob', [{ deviceId: 'B1', keys: { pk: b1.pk, iks: 'BSwap', ikd: 'BSwapDh' } }, { deviceId: 'GHOST', keys: { pk: 'x' } }]));

  // ATTACK 8: rewrite history — change an old entry on disk and reload.
  const file = path.join(dir, 'kt-log.jsonl');
  const lines = fs.readFileSync(file, 'utf8').split('\n');
  lines[1] = lines[1].replace('"A2"', '"A9"');
  fs.writeFileSync(file, lines.join('\n'));
  const rewritten = new KtLog(dir, ktAccountFingerprint);
  const c2 = Object.assign(new Client(rewritten, rewritten.publicKey), { entries: c.entries });
  check('a client that synced before detects rewritten history', (await c2.sync()) === 'rewritten');

  // Same root on both sides (the client's hashing is the server's).
  const head = log.signedHead();
  const leaves = await Promise.all(c.entries.map((e) => E.ktLeafHash(e)));
  check('client root == server root', E.ktHex(await E.ktMerkleRoot(leaves)) === JSON.parse(head.sth).root);

  console.log('\n' + pass + ' passed, ' + fail + ' failed\n');
  fs.rmSync(dir, { recursive: true, force: true });
  if (fail) process.exit(1);
}

main().catch((e) => { console.error('CRASHED', e); process.exit(1); });
