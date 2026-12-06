// Frozen key-transparency vectors for the non-TypeScript clients.
//
//   cd server && npx tsc && cd .. && node tools/gen-kt-vectors.js
//
// Builds a log with the REAL server code (dist/kt.js) — a clean genesis, a
// properly signed approval, a self-signed key change, then every attack the
// verifier must flag — and records what the reference verifier (dist/e2e3.js,
// the code the web runs) says about it. Android and Windows replay the file
// and must agree exactly.

const crypto = require('crypto');
const fs = require('fs');
const os = require('os');
const path = require('path');
const { KtLog, addMessage, keysMessage, ktAccountFingerprint } = require('../server/dist/kt.js');
const E = require('../server/dist/e2e3.js');

function device() {
  const { publicKey, privateKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  return {
    pk: publicKey.export({ type: 'spki', format: 'der' }).toString('base64'),
    sign: (m) => crypto.sign('sha256', Buffer.from(m, 'utf8'), privateKey).toString('base64'),
  };
}

(async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'ktv-'));
  const log = new KtLog(dir, ktAccountFingerprint);
  const a1 = device(), a2 = device(), b1 = device(), mallory = device();
  const alice = [{ deviceId: 'A1', keys: { pk: a1.pk, iks: 'BAliceSign', ikd: 'BAliceDh' } }, { deviceId: 'A2', keys: { pk: a2.pk } }];
  log.reconcile('alice', alice, { genesis: true });
  log.reconcile('bob', [{ deviceId: 'B1', keys: { pk: b1.pk } }], { genesis: true });

  const a3 = device(); const a3k = { pk: a3.pk };
  log.offerSignature('alice', 'A3', a3k, 'A1', a1.sign(addMessage('alice', 'A3', a3k)));
  alice.push({ deviceId: 'A3', keys: a3k });
  log.reconcile('alice', alice);                                          // signed approval: OK

  const a3n = { pk: a3.pk, iks: 'BA3Sign', ikd: 'BA3Dh' };
  log.offerSignature('alice', 'A3', a3n, 'A3', a3.sign(keysMessage('alice', 'A3', a3n)));
  alice[2] = { deviceId: 'A3', keys: a3n };
  log.reconcile('alice', alice);                                          // self-signed keys: OK

  const a3pq = { ...a3n, pq: true };
  log.offerSignature('alice', 'A3', a3pq, 'A3', a3.sign(keysMessage('alice', 'A3', a3pq)));
  alice[2] = { deviceId: 'A3', keys: a3pq };
  log.reconcile('alice', alice);                                          // now publishes ML-KEM: OK

  const bob = [{ deviceId: 'B1', keys: { pk: b1.pk } }];
  bob.push({ deviceId: 'EVIL', keys: { pk: device().pk } });
  log.reconcile('bob', bob);                                              // unsigned-add
  const e2 = { pk: device().pk };
  log.offerSignature('bob', 'EVIL2', e2, 'NOPE', mallory.sign(addMessage('bob', 'EVIL2', e2)));
  bob.push({ deviceId: 'EVIL2', keys: e2 });
  log.reconcile('bob', bob);                                              // unknown-signer
  const e3 = { pk: device().pk };
  log.offerSignature('bob', 'EVIL3', e3, 'B1', mallory.sign(addMessage('bob', 'EVIL3', e3)));
  bob.push({ deviceId: 'EVIL3', keys: e3 });
  log.reconcile('bob', bob);                                              // bad-signature
  log.reconcile('carol', [{ deviceId: 'C1', keys: { pk: device().pk } }], { genesis: true });  // late genesis
  log.reconcile('alice', []);
  log.reconcile('alice', [{ deviceId: 'TAKEOVER', keys: { pk: device().pk } }]);                // wipe + "tofu"
  bob[0] = { deviceId: 'B1', keys: { pk: b1.pk, iks: 'BSwap', ikd: 'BSwapDh' } };
  log.reconcile('bob', bob);                                              // unsigned-keys

  const head = log.signedHead();
  const entries = log.range(0, 10000);
  const state = new Map();
  const r = await E.ktReplay(entries, state, 0, true);
  const bobNow = [...state.get('bob').entries()].map(([id, k]) => ({ deviceId: id, publicKey: k.pk, ikSign: k.iks, ikDh: k.ikd, pq: !!k.pq }));

  const out = {
    note: 'Replay entries from seq 0 with genesisOpen=true; problems must match exactly (seq + kind, in order).',
    pinned: log.publicKey,
    sth: head.sth,
    sig: head.sig,
    root: JSON.parse(head.sth).root,
    entries,
    problems: r.problems.map((p) => ({ seq: p.seq, kind: p.kind, dev: p.dev })),
    bobDevices: bobNow,
    bobMatches: E.ktMatches(state, 'bob', bobNow),
    bobWithGhostMatches: E.ktMatches(state, 'bob', bobNow.concat([{ deviceId: 'GHOST', publicKey: 'x' }])),
    // TAKEOVER is the only device left on alice; A3's pq flag was logged before the wipe.
    alicePqA3BeforeWipe: true,
  };
  const file = path.join(__dirname, '..', 'server', 'src', 'kt-vectors.json');
  fs.writeFileSync(file, JSON.stringify(out, null, 2) + '\n');
  fs.rmSync(dir, { recursive: true, force: true });
  console.log('wrote ' + path.relative(process.cwd(), file) + ' — ' + entries.length + ' entries, ' + out.problems.length + ' problems: ' +
    out.problems.map((p) => p.kind).join(', '));
})().catch((e) => { console.error(e); process.exit(1); });
