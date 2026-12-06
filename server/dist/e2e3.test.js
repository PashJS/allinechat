"use strict";
// E2E3 conformance suite.
//
// Run: npx tsc && node dist/e2e3.test.js
//
// These are the cases that actually break ratchets in production: not "does a
// message round-trip" — that works on day one — but out-of-order delivery,
// a chain that rotates while messages are in flight, and the forward-secrecy
// property itself, which is the only reason any of this exists.
//
// Android is written against the vectors this file emits, never against prose.
var __importDefault = (this && this.__importDefault) || function (mod) {
    return (mod && mod.__esModule) ? mod : { "default": mod };
};
Object.defineProperty(exports, "__esModule", { value: true });
const e2e3_1 = require("./e2e3");
const fs_1 = __importDefault(require("fs"));
const path_1 = __importDefault(require("path"));
const vm_1 = __importDefault(require("vm"));
// ML-KEM: the SAME vendored file the web page loads (see e2e3.ts).
vm_1.default.runInThisContext(fs_1.default.readFileSync(path_1.default.join(__dirname, '..', 'public', 'web', 'mlkem.js'), 'utf8'));
let pass = 0, fail = 0;
function check(name, ok, detail = '') {
    if (ok) {
        pass++;
        console.log('  PASS  ' + name);
    }
    else {
        fail++;
        console.log('  FAIL  ' + name + (detail ? '  — ' + detail : ''));
    }
}
async function expectThrow(name, fn) {
    try {
        await fn();
        check(name, false, 'expected it to refuse');
    }
    catch {
        check(name, true);
    }
}
const subtleExport = async (k) => new Uint8Array(await globalThis.crypto.subtle.exportKey('raw', k));
/** Alice and Bob, set up the way the real clients will be. */
async function pair(withOneTime = true) {
    const alice = await (0, e2e3_1.generateIdentity)(true);
    const bob = await (0, e2e3_1.generateIdentity)(true);
    const bobSpk = await (0, e2e3_1.generateSignedPreKey)(bob, true);
    const bobOpk = withOneTime ? await (0, e2e3_1.generateDhKeyPair)(true) : null;
    const bundle = {
        identitySignPub: await subtleExport(bob.sign.publicKey),
        identityDhPub: await subtleExport(bob.dh.publicKey),
        signedPreKeyPub: await subtleExport(bobSpk.keyPair.publicKey),
        signedPreKeySig: bobSpk.signature,
        oneTimePreKeyPub: bobOpk ? await subtleExport(bobOpk.publicKey) : undefined,
        oneTimePreKeyId: bobOpk ? 'opk-1' : undefined,
    };
    return { alice, bob, bobSpk, bobOpk, bundle };
}
async function send(s, text, extra = {}) {
    const { header, ciphertext, iv } = await (0, e2e3_1.ratchetEncrypt)(s, text, extra);
    return { header, ciphertext, iv };
}
async function main() {
    console.log('\nE2E3 conformance\n');
    // ── 1. handshake + round trip ───────────────────────────────────────────
    {
        const { alice, bob, bobSpk, bobOpk, bundle } = await pair();
        const { session: aSess, header: hs } = await (0, e2e3_1.initiateSession)(alice, bundle);
        const m1 = await send(aSess, 'the first message', hs);
        const bSess = await (0, e2e3_1.receiveSession)(bob, bobSpk.keyPair, bobOpk, m1.header);
        const got = await (0, e2e3_1.ratchetDecrypt)(bSess, m1.header, m1.ciphertext, m1.iv);
        check('handshake + first message decrypts', got === 'the first message', got);
        // Bob replies — this turns the DH ratchet for the first time.
        const r1 = await send(bSess, 'and the reply');
        const back = await (0, e2e3_1.ratchetDecrypt)(aSess, r1.header, r1.ciphertext, r1.iv);
        check('reply decrypts (DH ratchet turned)', back === 'and the reply', back);
        // Several turns, to prove the chains keep agreeing.
        let ok = true;
        for (let i = 0; i < 6; i++) {
            const a = await send(aSess, 'a' + i);
            if (await (0, e2e3_1.ratchetDecrypt)(bSess, a.header, a.ciphertext, a.iv) !== 'a' + i)
                ok = false;
            const b = await send(bSess, 'b' + i);
            if (await (0, e2e3_1.ratchetDecrypt)(aSess, b.header, b.ciphertext, b.iv) !== 'b' + i)
                ok = false;
        }
        check('six full conversational turns', ok);
    }
    // ── 2. no one-time prekey left ──────────────────────────────────────────
    {
        const { alice, bob, bobSpk, bundle } = await pair(false);
        const { session: aSess, header: hs } = await (0, e2e3_1.initiateSession)(alice, bundle);
        const m = await send(aSess, 'no opk available', hs);
        const bSess = await (0, e2e3_1.receiveSession)(bob, bobSpk.keyPair, null, m.header);
        const got = await (0, e2e3_1.ratchetDecrypt)(bSess, m.header, m.ciphertext, m.iv);
        check('session works without a one-time prekey', got === 'no opk available', got);
    }
    // ── 3. out-of-order delivery ────────────────────────────────────────────
    {
        const { alice, bob, bobSpk, bobOpk, bundle } = await pair();
        const { session: aSess, header: hs } = await (0, e2e3_1.initiateSession)(alice, bundle);
        const m1 = await send(aSess, 'one', hs);
        const bSess = await (0, e2e3_1.receiveSession)(bob, bobSpk.keyPair, bobOpk, m1.header);
        await (0, e2e3_1.ratchetDecrypt)(bSess, m1.header, m1.ciphertext, m1.iv);
        const m2 = await send(aSess, 'two');
        const m3 = await send(aSess, 'three');
        const m4 = await send(aSess, 'four');
        // Deliver 4, then 2, then 3 — the shape of a flaky mobile network.
        const g4 = await (0, e2e3_1.ratchetDecrypt)(bSess, m4.header, m4.ciphertext, m4.iv);
        const g2 = await (0, e2e3_1.ratchetDecrypt)(bSess, m2.header, m2.ciphertext, m2.iv);
        const g3 = await (0, e2e3_1.ratchetDecrypt)(bSess, m3.header, m3.ciphertext, m3.iv);
        check('out-of-order 4,2,3 all decrypt', g4 === 'four' && g2 === 'two' && g3 === 'three', [g4, g2, g3].join(','));
    }
    // ── 4. a message arriving after the chain rotated ───────────────────────
    {
        const { alice, bob, bobSpk, bobOpk, bundle } = await pair();
        const { session: aSess, header: hs } = await (0, e2e3_1.initiateSession)(alice, bundle);
        const m1 = await send(aSess, 'first', hs);
        const bSess = await (0, e2e3_1.receiveSession)(bob, bobSpk.keyPair, bobOpk, m1.header);
        await (0, e2e3_1.ratchetDecrypt)(bSess, m1.header, m1.ciphertext, m1.iv);
        // Alice sends two more but they stall in the network.
        const stalled1 = await send(aSess, 'stalled one');
        const stalled2 = await send(aSess, 'stalled two');
        // Bob replies (rotating the ratchet), Alice answers.
        const r = await send(bSess, 'reply');
        await (0, e2e3_1.ratchetDecrypt)(aSess, r.header, r.ciphertext, r.iv);
        const after = await send(aSess, 'after rotation');
        // Now the stalled pair finally lands, from the PREVIOUS chain.
        const g1 = await (0, e2e3_1.ratchetDecrypt)(bSess, stalled1.header, stalled1.ciphertext, stalled1.iv);
        const g2 = await (0, e2e3_1.ratchetDecrypt)(bSess, stalled2.header, stalled2.ciphertext, stalled2.iv);
        const g3 = await (0, e2e3_1.ratchetDecrypt)(bSess, after.header, after.ciphertext, after.iv);
        check('messages from a superseded chain still decrypt', g1 === 'stalled one' && g2 === 'stalled two' && g3 === 'after rotation', [g1, g2, g3].join(','));
    }
    // ── 5. forward secrecy — the whole point ────────────────────────────────
    {
        const { alice, bob, bobSpk, bobOpk, bundle } = await pair();
        const { session: aSess, header: hs } = await (0, e2e3_1.initiateSession)(alice, bundle);
        const m1 = await send(aSess, 'secret one', hs);
        const bSess = await (0, e2e3_1.receiveSession)(bob, bobSpk.keyPair, bobOpk, m1.header);
        await (0, e2e3_1.ratchetDecrypt)(bSess, m1.header, m1.ciphertext, m1.iv);
        const m2 = await send(aSess, 'secret two');
        await (0, e2e3_1.ratchetDecrypt)(bSess, m2.header, m2.ciphertext, m2.iv);
        // Snapshot Bob's state as an attacker who fully compromises the device now.
        const stolen = {
            ...bSess,
            rootKey: bSess.rootKey.slice(),
            recvChain: bSess.recvChain ? bSess.recvChain.slice() : null,
            sendChain: bSess.sendChain ? bSess.sendChain.slice() : null,
            skipped: new Map(bSess.skipped),
        };
        // Replaying an ALREADY-DELIVERED message against the stolen state must
        // fail: its key was derived, used and erased, and the chain has moved on.
        let recovered = false;
        try {
            await (0, e2e3_1.ratchetDecrypt)(stolen, m1.header, m1.ciphertext, m1.iv);
            recovered = true;
        }
        catch { /* expected */ }
        check('a stolen session cannot re-read past messages', !recovered, recovered ? 'PAST MESSAGE WAS RECOVERABLE — forward secrecy is broken' : '');
    }
    // ── 6. tamper detection ─────────────────────────────────────────────────
    {
        const { alice, bob, bobSpk, bobOpk, bundle } = await pair();
        const { session: aSess, header: hs } = await (0, e2e3_1.initiateSession)(alice, bundle);
        const m1 = await send(aSess, 'authentic', hs);
        const bSess = await (0, e2e3_1.receiveSession)(bob, bobSpk.keyPair, bobOpk, m1.header);
        const bent = { ...m1.header, n: m1.header.n + 5 };
        await expectThrow('header tampering is rejected (AAD binding)', () => (0, e2e3_1.ratchetDecrypt)(bSess, bent, m1.ciphertext, m1.iv));
        const bSess2 = await (0, e2e3_1.receiveSession)(bob, bobSpk.keyPair, bobOpk, m1.header);
        const flipped = m1.ciphertext.slice();
        flipped[0] ^= 0xff;
        await expectThrow('ciphertext tampering is rejected (GCM tag)', () => (0, e2e3_1.ratchetDecrypt)(bSess2, m1.header, flipped, m1.iv));
    }
    // ── 7. a forged prekey signature must be refused ────────────────────────
    {
        const { bundle } = await pair();
        const mallory = await (0, e2e3_1.generateIdentity)(true);
        const forged = { ...bundle, signedPreKeySig: new Uint8Array(64) };
        await expectThrow('unsigned/forged prekey bundle is refused', () => (0, e2e3_1.initiateSession)(mallory, forged));
        const good = await (0, e2e3_1.verifySignedPreKey)(bundle.identitySignPub, bundle.signedPreKeyPub, bundle.signedPreKeySig);
        check('a genuine prekey signature verifies', good);
    }
    // ── 8. envelope + session manager ───────────────────────────────────────
    //
    // Two devices per person, talking through the real manager with in-memory
    // stores — the same code path the web client runs, minus IndexedDB.
    {
        async function makeDevice(user, id) {
            const identity = await (0, e2e3_1.generateIdentity)(true);
            let spks = [];
            const spk = await (0, e2e3_1.generateSignedPreKey)(identity, true);
            spks = [spk.keyPair];
            let spkSig = spk.signature;
            const opks = new Map();
            for (let i = 0; i < 10; i++)
                opks.set(id + '-opk-' + i, await (0, e2e3_1.generateDhKeyPair)(true));
            const sessions = new Map();
            const dev = {
                user, id, opksIssued: 0,
                ik: { dh: (0, e2e3_1.b64)(await subtleExport(identity.dh.publicKey)), sign: (0, e2e3_1.b64)(await subtleExport(identity.sign.publicKey)) },
                store: {
                    identity: async () => identity,
                    signedPreKeys: async () => spks,
                    oneTimePreKey: async (k) => opks.get(k) || null,
                    deleteOneTimePreKey: async (k) => { opks.delete(k); },
                    load: async (peer) => (sessions.get(peer) || []).slice(),
                    save: async (peer, states) => { sessions.set(peer, states.slice()); },
                },
                // Simulates the server: hands out the current SPK and pops one OPK.
                bundleFor: async () => {
                    const next = Array.from(opks.keys())[dev.opksIssued++];
                    return {
                        identitySignPub: await subtleExport(identity.sign.publicKey),
                        identityDhPub: await subtleExport(identity.dh.publicKey),
                        signedPreKeyPub: await subtleExport(spks[0].publicKey),
                        signedPreKeySig: spkSig,
                        oneTimePreKeyPub: next ? await subtleExport(opks.get(next).publicKey) : undefined,
                        oneTimePreKeyId: next,
                    };
                },
            };
            // Rotation hook for the grace-period test.
            dev.rotate = async () => {
                const n = await (0, e2e3_1.generateSignedPreKey)(identity, true);
                spks = [n.keyPair, spks[0]];
                spkSig = n.signature;
            };
            return dev;
        }
        const targets = (...devs) => devs.map((d) => ({ username: d.user, deviceId: d.id, bundle: d.bundleFor }));
        const alicePhone = await makeDevice('alice', 'a-phone');
        const aliceWeb = await makeDevice('alice', 'a-web');
        const bobPhone = await makeDevice('bob', 'b-phone');
        const bobWeb = await makeDevice('bob', 'b-web');
        // Fan-out: one envelope, readable on all four devices except the sender.
        const env = await (0, e2e3_1.encryptMessage)(alicePhone.store, alicePhone.id, targets(bobPhone, bobWeb, aliceWeb), 'to every device');
        check('envelope carries the E2E3 tag', env.startsWith('[E2E3]'));
        const parsed = (0, e2e3_1.parseEnvelope)(env);
        check('envelope names the sending device', !!parsed && parsed.meta.from === 'a-phone');
        check('envelope addresses exactly the three other devices', !!parsed && Object.keys(parsed.meta.to).sort().join(',') === 'a-web,b-phone,b-web', parsed ? Object.keys(parsed.meta.to).join(',') : 'unparsed');
        const r1 = await (0, e2e3_1.decryptMessage)(bobPhone.store, bobPhone.id, 'alice', env, alicePhone.ik);
        const r2 = await (0, e2e3_1.decryptMessage)(bobWeb.store, bobWeb.id, 'alice', env, alicePhone.ik);
        const r3 = await (0, e2e3_1.decryptMessage)(aliceWeb.store, aliceWeb.id, 'alice', env, alicePhone.ik);
        check('multi-device: all three devices read the same message', r1 === 'to every device' && r2 === 'to every device' && r3 === 'to every device');
        check('an E2E2 envelope is not mistaken for E2E3', (0, e2e3_1.parseEnvelope)('[E2E2]a|b|c') === null && !(0, e2e3_1.isE2E3)('[E2E2]a|b|c'));
        // Self-copy: the sender keeps no ratchet with itself, so without this it
        // couldn't read its own sent message after a reload.
        const selfKey = await (0, e2e3_1.generateSelfKey)();
        const withSelf = { ...alicePhone.store, selfKey: async () => selfKey };
        const mine = await (0, e2e3_1.encryptMessage)(withSelf, alicePhone.id, targets(bobPhone), 'my own words');
        const reread = await (0, e2e3_1.decryptMessage)(withSelf, alicePhone.id, 'alice', mine, null);
        check('the sender can re-read its own message (self-copy)', reread === 'my own words', reread);
        const bobReads = await (0, e2e3_1.decryptMessage)(bobPhone.store, bobPhone.id, 'alice', mine, alicePhone.ik);
        check('...and the recipient still reads it normally', bobReads === 'my own words', bobReads);
        let lostSelf = false;
        try {
            await (0, e2e3_1.decryptMessage)(alicePhone.store, alicePhone.id, 'alice', mine, null);
        }
        catch {
            lostSelf = true;
        }
        check('a device without its self-copy key cannot read the self-copy', lostSelf);
        // Ephemeral private keys must refuse export — nothing needs them, so
        // nothing (including injected script) should be able to get them.
        const st = (await alicePhone.store.load((0, e2e3_1.peerKey)('bob', 'b-phone')))[0];
        let exported = true;
        try {
            await globalThis.crypto.subtle.exportKey('pkcs8', st.session.ratchet.privateKey);
        }
        catch {
            exported = false;
        }
        check('ratchet private keys are non-extractable', !exported);
        // Lost first message: #1 never arrives, #2 must still establish the session.
        const x = await makeDevice('xavier', 'x-1');
        const y = await makeDevice('yara', 'y-1');
        const lost = await (0, e2e3_1.encryptMessage)(x.store, x.id, targets(y), 'this one is lost');
        const second = await (0, e2e3_1.encryptMessage)(x.store, x.id, targets(y), 'but this one arrives');
        const got2 = await (0, e2e3_1.decryptMessage)(y.store, y.id, 'xavier', second, x.ik);
        check('a session establishes from message 2 when message 1 is lost', got2 === 'but this one arrives', got2);
        const late = await (0, e2e3_1.decryptMessage)(y.store, y.id, 'xavier', lost, x.ik);
        check('...and the lost message still decrypts when it turns up late', late === 'this one is lost', late);
        // Duplicate delivery must not fork the session or crash.
        let dupRefused = false;
        try {
            await (0, e2e3_1.decryptMessage)(y.store, y.id, 'xavier', second, x.ik);
        }
        catch {
            dupRefused = true;
        }
        check('a duplicate delivery is refused, not re-processed', dupRefused);
        const after = await (0, e2e3_1.encryptMessage)(y.store, y.id, targets(x), 'still in sync after the duplicate');
        check('the session is intact after the duplicate', (await (0, e2e3_1.decryptMessage)(x.store, x.id, 'yara', after, y.ik)) === 'still in sync after the duplicate');
        // Length padding. "yes" and a 200-character message must be the same size
        // on the wire; the flag that says "padded" must not be strippable.
        let sizesOk = true;
        for (let n = 1; n <= 70000; n++) {
            const sz = (0, e2e3_1.paddedSize)(n);
            if (sz < n || sz < (0, e2e3_1.paddedSize)(n - 1 || 1) || (n > 4096 && sz > n * 1.125)) {
                sizesOk = false;
                break;
            }
        }
        check('padded sizes: never smaller, monotonic, ≤12.5% overhead above 4 KB', sizesOk);
        check('padded sizes: known points', (0, e2e3_1.paddedSize)(1) === 256 && (0, e2e3_1.paddedSize)(256) === 256 && (0, e2e3_1.paddedSize)(257) === 512 &&
            (0, e2e3_1.paddedSize)(4096) === 4096 && (0, e2e3_1.paddedSize)(4097) === 4352);
        const rt = (0, e2e3_1.unpadBody)((0, e2e3_1.padBody)(new TextEncoder().encode('round trip ✓')));
        check('pad → unpad round-trips', new TextDecoder().decode(rt) === 'round trip ✓');
        const dirty = (0, e2e3_1.padBody)(new TextEncoder().encode('x'));
        dirty[200] = 1;
        let dirtyRefused = false;
        try {
            (0, e2e3_1.unpadBody)(dirty);
        }
        catch {
            dirtyRefused = true;
        }
        const lying = (0, e2e3_1.padBody)(new TextEncoder().encode('x'));
        lying[2] = 1; // claims 257 bytes — more than the body holds
        let lyingRefused = false;
        try {
            (0, e2e3_1.unpadBody)(lying);
        }
        catch {
            lyingRefused = true;
        }
        check('unpad refuses non-zero filler and a lying length', dirtyRefused && lyingRefused);
        const defEnv = await (0, e2e3_1.encryptMessage)(y.store, y.id, targets(x), 'default');
        check('padding is not sent until the rollout switch is on', (0, e2e3_1.parseEnvelope)(defEnv).meta.p === undefined);
        check('...and the unpadded message still opens', (await (0, e2e3_1.decryptMessage)(x.store, x.id, 'yara', defEnv, y.ik)) === 'default');
        (0, e2e3_1.setPadOutgoing)(true);
        const short = await (0, e2e3_1.encryptMessage)(y.store, y.id, targets(x), 'yes');
        const long = await (0, e2e3_1.encryptMessage)(y.store, y.id, targets(x), 'z'.repeat(200));
        const ps = (0, e2e3_1.parseEnvelope)(short), pl = (0, e2e3_1.parseEnvelope)(long);
        check('every message is padded (p=1) and "yes" is the same size as 200 characters', ps.meta.p === 1 && pl.meta.p === 1 && ps.body.length === pl.body.length, ps.body.length + ' vs ' + pl.body.length);
        const [tagMeta, bodyB64, ivB64] = short.slice(6).split('|');
        const meta = JSON.parse(Buffer.from(tagMeta, 'base64').toString('utf8'));
        delete meta.p;
        const stripped = '[E2E3]' + Buffer.from(JSON.stringify(meta)).toString('base64') + '|' + bodyB64 + '|' + ivB64;
        let strippedRefused = false;
        try {
            await (0, e2e3_1.decryptMessage)(x.store, x.id, 'yara', stripped, y.ik);
        }
        catch {
            strippedRefused = true;
        }
        check('stripping the padding flag makes the message fail, not mis-read', strippedRefused);
        check('...and the untouched message still opens afterwards', (await (0, e2e3_1.decryptMessage)(x.store, x.id, 'yara', short, y.ik)) === 'yes' &&
            (await (0, e2e3_1.decryptMessage)(x.store, x.id, 'yara', long, y.ik)) === 'z'.repeat(200));
        (0, e2e3_1.setPadOutgoing)(false);
        // Crossed handshakes: both sides start a session at the same moment.
        const p = await makeDevice('pat', 'p-1');
        const q = await makeDevice('quinn', 'q-1');
        const fromP = await (0, e2e3_1.encryptMessage)(p.store, p.id, targets(q), 'p speaks first');
        const fromQ = await (0, e2e3_1.encryptMessage)(q.store, q.id, targets(p), 'q speaks at the same time');
        const atQ = await (0, e2e3_1.decryptMessage)(q.store, q.id, 'pat', fromP, p.ik);
        const atP = await (0, e2e3_1.decryptMessage)(p.store, p.id, 'quinn', fromQ, q.ik);
        let converged = atQ === 'p speaks first' && atP === 'q speaks at the same time';
        for (let i = 0; i < 4 && converged; i++) {
            const a = await (0, e2e3_1.encryptMessage)(p.store, p.id, targets(q), 'p' + i);
            if (await (0, e2e3_1.decryptMessage)(q.store, q.id, 'pat', a, p.ik) !== 'p' + i)
                converged = false;
            const b = await (0, e2e3_1.encryptMessage)(q.store, q.id, targets(p), 'q' + i);
            if (await (0, e2e3_1.decryptMessage)(p.store, p.id, 'quinn', b, q.ik) !== 'q' + i)
                converged = false;
        }
        check('crossed handshakes converge and keep working', converged);
        // A garbled message must not corrupt the session it was tried against.
        const good = await (0, e2e3_1.encryptMessage)(p.store, p.id, targets(q), 'before the garbage');
        await (0, e2e3_1.decryptMessage)(q.store, q.id, 'pat', good, p.ik);
        const bad = await (0, e2e3_1.encryptMessage)(p.store, p.id, targets(q), 'this will be garbled');
        const bp = (0, e2e3_1.parseEnvelope)(bad);
        const ent = bp.meta.to['q-1'];
        const kb = (0, e2e3_1.unb64)(ent.k);
        kb[0] ^= 0xff;
        ent.k = (0, e2e3_1.b64)(kb);
        const garbled = '[E2E3]' + (0, e2e3_1.b64)(new TextEncoder().encode(JSON.stringify(bp.meta))) + '|' +
            (0, e2e3_1.b64)(bp.body) + '|' + (0, e2e3_1.b64)(bp.bodyIv);
        let garbleRejected = false;
        try {
            await (0, e2e3_1.decryptMessage)(q.store, q.id, 'pat', garbled, p.ik);
        }
        catch {
            garbleRejected = true;
        }
        check('a garbled message is rejected', garbleRejected);
        const next = await (0, e2e3_1.encryptMessage)(p.store, p.id, targets(q), 'after the garbage');
        const gotNext = await (0, e2e3_1.decryptMessage)(q.store, q.id, 'pat', next, p.ik);
        check('a rejected message does not corrupt the session', gotNext === 'after the garbage', gotNext);
        // Signed-prekey rotation between bundle fetch and delivery.
        const s1 = await makeDevice('sam', 's-1');
        const t1 = await makeDevice('tia', 't-1');
        const beforeRotation = await (0, e2e3_1.encryptMessage)(s1.store, s1.id, targets(t1), 'sent against the old prekey');
        await t1.rotate();
        const rot = await (0, e2e3_1.decryptMessage)(t1.store, t1.id, 'sam', beforeRotation, s1.ik);
        check('a message sealed to the previous signed prekey still opens', rot === 'sent against the old prekey', rot);
        // One-time prekeys are consumed on successful use, never reused.
        const u1 = await makeDevice('uma', 'u-1');
        const v1 = await makeDevice('vic', 'v-1');
        const firstEnv = await (0, e2e3_1.encryptMessage)(u1.store, u1.id, targets(v1), 'consumes an opk');
        const opkId = (0, e2e3_1.parseEnvelope)(firstEnv).meta.to['v-1'].h.ok;
        await (0, e2e3_1.decryptMessage)(v1.store, v1.id, 'uma', firstEnv, u1.ik);
        check('the one-time prekey is deleted after it is used', (await v1.store.oneTimePreKey(opkId)) === null, opkId);
    }
    // ── 8b. sender authentication on the handshake ──────────────────────────
    //
    // decryptMessage builds a session out of the identity a prekey message
    // names. If that identity is never checked, anyone who can place bytes on
    // the wire — the server included — forges a handshake "from" any device, and
    // the forged session is promoted to states[0] and used for every reply.
    {
        async function device(user, id) {
            const identity = await (0, e2e3_1.generateIdentity)(true);
            const spk = await (0, e2e3_1.generateSignedPreKey)(identity, true);
            const opks = new Map();
            for (let i = 0; i < 4; i++)
                opks.set(id + '-opk-' + i, await (0, e2e3_1.generateDhKeyPair)(true));
            const sessions = new Map();
            let issued = 0;
            return {
                user, id,
                ik: { dh: (0, e2e3_1.b64)(await subtleExport(identity.dh.publicKey)) },
                opkIds: () => Array.from(opks.keys()),
                store: {
                    identity: async () => identity,
                    signedPreKeys: async () => [spk.keyPair],
                    oneTimePreKey: async (k) => opks.get(k) || null,
                    deleteOneTimePreKey: async (k) => { opks.delete(k); },
                    load: async (peer) => (sessions.get(peer) || []).slice(),
                    save: async (peer, st) => { sessions.set(peer, st.slice()); },
                },
                bundleFor: async () => {
                    const next = Array.from(opks.keys())[issued++];
                    return {
                        identitySignPub: await subtleExport(identity.sign.publicKey),
                        identityDhPub: await subtleExport(identity.dh.publicKey),
                        signedPreKeyPub: await subtleExport(spk.keyPair.publicKey),
                        signedPreKeySig: spk.signature,
                        oneTimePreKeyPub: next ? await subtleExport(opks.get(next).publicKey) : undefined,
                        oneTimePreKeyId: next,
                    };
                },
            };
        }
        const alice = await device('alice', 'a-1');
        const bob = await device('bob', 'b-1');
        const mallory = await (0, e2e3_1.generateIdentity)(true);
        // Mallory fetches Bob's bundle (it is public) and runs a genuine handshake
        // under HER identity, then labels the envelope as coming from Alice's
        // device. Every byte is cryptographically valid; only the name is a lie.
        const { session: mSess, header: mHs } = await (0, e2e3_1.initiateSession)(mallory, await bob.bundleFor());
        const forged = await (0, e2e3_1.sealEnvelope)('a-1', [{ deviceId: 'b-1', session: mSess, handshake: mHs }], 'I am Alice');
        const opksBefore = bob.opkIds().length;
        let code = null;
        try {
            await (0, e2e3_1.decryptMessage)(bob.store, bob.id, 'alice', forged, alice.ik);
        }
        catch (e) {
            code = (0, e2e3_1.errorCode)(e);
        }
        check('a forged handshake claiming another device is rejected', code === e2e3_1.E2E3_IDENTITY_MISMATCH, 'code=' + code);
        check('...no session state is saved for the impersonated device', (await bob.store.load((0, e2e3_1.peerKey)('alice', 'a-1'))).length === 0);
        check('...and no one-time prekey is consumed', bob.opkIds().length === opksBefore, opksBefore + ' -> ' + bob.opkIds().length);
        // The genuine Alice must still get through afterwards, on a clean session.
        const real = await (0, e2e3_1.encryptMessage)(alice.store, alice.id, [{ username: 'bob', deviceId: 'b-1', bundle: bob.bundleFor }], 'the real Alice');
        check('the genuine sender still establishes a session afterwards', (await (0, e2e3_1.decryptMessage)(bob.store, bob.id, 'alice', real, alice.ik)) === 'the real Alice');
        // ...and replies go to Alice, not to Mallory's forged state.
        const reply = await (0, e2e3_1.encryptMessage)(bob.store, bob.id, [{ username: 'alice', deviceId: 'a-1', bundle: alice.bundleFor }], 'reply to the real Alice');
        check('a following send uses the genuine session', (await (0, e2e3_1.decryptMessage)(alice.store, alice.id, 'bob', reply, bob.ik)) === 'reply to the real Alice');
        // No verified record yet is a DIFFERENT condition from a mismatch: the
        // caller must sync the log and retry, not mark the message failed.
        const c2 = await device('carol', 'c-1');
        const d2 = await device('dave', 'd-1');
        const env2 = await (0, e2e3_1.encryptMessage)(c2.store, c2.id, [{ username: 'dave', deviceId: 'd-1', bundle: d2.bundleFor }], 'before the log synced');
        let unknownCode = null;
        try {
            await (0, e2e3_1.decryptMessage)(d2.store, d2.id, 'carol', env2, null);
        }
        catch (e) {
            unknownCode = (0, e2e3_1.errorCode)(e);
        }
        check('an unknown device is reported as UNKNOWN, not as a mismatch', unknownCode === e2e3_1.E2E3_IDENTITY_UNKNOWN, 'code=' + unknownCode);
        check('...nothing was consumed while the identity was unknown', (await d2.store.load((0, e2e3_1.peerKey)('carol', 'c-1'))).length === 0 && d2.opkIds().length === 4);
        check('...and the same ciphertext opens once the log is known (retry works)', (await (0, e2e3_1.decryptMessage)(d2.store, d2.id, 'carol', env2, c2.ik)) === 'before the log synced');
    }
    // ── 9. safety number ────────────────────────────────────────────────────
    {
        const a = await (0, e2e3_1.generateIdentity)(true);
        const b = await (0, e2e3_1.generateIdentity)(true);
        const A = { sign: await subtleExport(a.sign.publicKey), dh: await subtleExport(a.dh.publicKey) };
        const B = { sign: await subtleExport(b.sign.publicKey), dh: await subtleExport(b.dh.publicKey) };
        const n1 = await (0, e2e3_1.safetyNumber)(A, B);
        const n2 = await (0, e2e3_1.safetyNumber)(B, A);
        check('both sides compute the same safety number', n1 === n2, n1 + ' vs ' + n2);
        check('safety number is 30 digits', /^\d{30}$/.test(n1), n1);
        const c = await (0, e2e3_1.generateIdentity)(true);
        const C = { sign: await subtleExport(c.sign.publicKey), dh: await subtleExport(c.dh.publicKey) };
        check('substituting an identity changes the safety number', (await (0, e2e3_1.safetyNumber)(A, C)) !== n1);
    }
    // ── 9b. security code v2 — 60 digits, no 16-bit ceiling ─────────────────
    {
        const sv = JSON.parse(fs_1.default.readFileSync(path_1.default.join(__dirname, '..', 'src', 'security-code-vectors.json'), 'utf8'));
        const A = sv.alice.username, B = sv.bob.username;
        const fa = sv.aliceFingerprint, fb = sv.bobFingerprint;
        check('v1 code is unchanged (frozen vector)', (await (0, e2e3_1.securityCode)(fa, fb)) === sv.code);
        check('v1 QR is unchanged', (0, e2e3_1.securityQr)('Alice', 'bob', sv.code) === sv.qr);
        const v2 = await (0, e2e3_1.securityCodeV2)(A, fa, B, fb);
        check('v2 matches its vector', v2 === sv.v2.code, v2);
        check('v2 is 60 digits', /^\d{60}$/.test(v2));
        check('v2 is symmetric: both people see the same digits', v2 === (await (0, e2e3_1.securityCodeV2)(B, fb, A, fa)));
        const extra = await (0, e2e3_1.securityCodeV2)(A, sv.aliceWithExtraDevice, B, fb);
        check('v2 with an extra device matches its vector', extra === sv.v2.codeWithExtraDevice);
        const halves = (c) => [c.slice(0, 30), c.slice(30)];
        check("one account's change alters exactly one half, and the other stays in place", halves(v2).filter((h, i) => h !== halves(extra)[i]).length === 1 &&
            halves(v2)[1] === halves(extra)[1]);
        // The weakness fixed: every v1 block comes from 16 bits, so it can never
        // exceed 65535. Over many fingerprints, v2 blocks must.
        let v1Max = 0, v2Max = 0;
        for (let i = 0; i < 60; i++) {
            const x = 'fp-a-' + i, y = 'fp-b-' + i;
            const c1 = await (0, e2e3_1.securityCode)(x, y), c2 = await (0, e2e3_1.securityCodeV2)('a', x, 'b', y);
            for (let k = 0; k < 6; k++)
                v1Max = Math.max(v1Max, +c1.slice(k * 5, k * 5 + 5));
            for (let k = 0; k < 12; k++)
                v2Max = Math.max(v2Max, +c2.slice(k * 5, k * 5 + 5));
        }
        check('v1 blocks never exceed 65535 (the 16-bit ceiling, documented)', v1Max <= 65535, String(v1Max));
        check('v2 blocks use the full 0..99999 range', v2Max > 65535, String(v2Max));
        check('display stays on v1 by default (rollout switch off)', !(0, e2e3_1.securityCodeV2Displayed)() && (await (0, e2e3_1.displaySecurityCode)(A, fa, B, fb)) === sv.code);
        (0, e2e3_1.setSecurityCodeV2)(true);
        check('the switch moves the display to v2', (await (0, e2e3_1.displaySecurityCode)(A, fa, B, fb)) === sv.v2.code);
        (0, e2e3_1.setSecurityCodeV2)(false);
        const q2 = (0, e2e3_1.parseSecurityQr)(sv.v2.qr);
        check('a v2 QR parses as version 2', !!q2 && q2.version === 2 && q2.code === sv.v2.code);
        const q1 = (0, e2e3_1.parseSecurityQr)(sv.qr);
        check('a v1 QR still parses, as version 1', !!q1 && q1.version === 1 && q1.code === sv.code);
        check('a scanned QR is compared against the SAME version of the code', !!q1 && !!q2 &&
            (await (0, e2e3_1.securityCodeFor)(q1.version, A, fa, B, fb)) === q1.code &&
            (await (0, e2e3_1.securityCodeFor)(q2.version, A, fa, B, fb)) === q2.code);
        check('a v2 prefix with only 30 digits is rejected', (0, e2e3_1.parseSecurityQr)('alline-verify:2:alice:bob:' + sv.code) === null);
        check('a v1 prefix with 60 digits is rejected', (0, e2e3_1.parseSecurityQr)('alline-verify:1:alice:bob:' + sv.v2.code) === null);
    }
    // ── 10. post-quantum (hybrid X3DH + ML-KEM-768) ──────────────────────────
    {
        check('ML-KEM is available to the reference', (0, e2e3_1.pqAvailable)());
        const { alice, bob, bobSpk, bobOpk, bundle } = await pair();
        const pq = await (0, e2e3_1.generatePqPreKey)(bob, 'pq-1');
        check('ML-KEM prekey signature verifies', await (0, e2e3_1.verifyPqPreKey)(bundle.identitySignPub, 'pq-1', pq.pub, pq.sig));
        check('...and is bound to its id', !(await (0, e2e3_1.verifyPqPreKey)(bundle.identitySignPub, 'pq-2', pq.pub, pq.sig)));
        check('seed reproduces the public key', (0, e2e3_1.b64)((0, e2e3_1.pqPublicFromSeed)(pq.seed)) === (0, e2e3_1.b64)(pq.pub));
        const hb = { ...bundle, pqPreKeyPub: pq.pub, pqPreKeyId: 'pq-1', pqPreKeySig: pq.sig };
        const { session: aSess, header } = await (0, e2e3_1.initiateSession)(alice, hb);
        check('hybrid handshake carries kid + kc', header.kid === 'pq-1' && typeof header.kc === 'string' && (0, e2e3_1.unb64)(header.kc).length === 1088);
        const m = await send(aSess, 'quantum-safe hello', header);
        const kem = globalThis.AllineMLKEM;
        const bSess = await (0, e2e3_1.receiveSession)(bob, bobSpk.keyPair, bobOpk, m.header, kem.keygen(pq.seed).secretKey);
        const got = await (0, e2e3_1.ratchetDecrypt)(bSess, m.header, m.ciphertext, m.iv);
        check('hybrid handshake + first message decrypts', got === 'quantum-safe hello', got);
        const back = await send(bSess, 'and back');
        check('hybrid session ratchets normally', (await (0, e2e3_1.ratchetDecrypt)(aSess, back.header, back.ciphertext, back.iv)) === 'and back');
        // The ML-KEM secret genuinely matters: without it, or with a tampered
        // ciphertext, the root key differs and nothing opens.
        await expectThrow('a hybrid message is refused without the ML-KEM key', () => (0, e2e3_1.receiveSession)(bob, bobSpk.keyPair, bobOpk, m.header, null));
        const other = kem.keygen(globalThis.crypto.getRandomValues(new Uint8Array(64))).secretKey;
        await expectThrow('the wrong ML-KEM key gives the wrong session', async () => {
            const bad = await (0, e2e3_1.receiveSession)(bob, bobSpk.keyPair, bobOpk, m.header, other);
            await (0, e2e3_1.ratchetDecrypt)(bad, m.header, m.ciphertext, m.iv);
        });
        const tampered = { ...m.header, kc: (0, e2e3_1.b64)((0, e2e3_1.unb64)(m.header.kc).map((x, i) => (i === 7 ? x ^ 1 : x))) };
        await expectThrow('a tampered KEM ciphertext is refused', async () => {
            const bad = await (0, e2e3_1.receiveSession)(bob, bobSpk.keyPair, bobOpk, tampered, kem.keygen(pq.seed).secretKey);
            await (0, e2e3_1.ratchetDecrypt)(bad, tampered, m.ciphertext, m.iv);
        });
        await expectThrow('a forged ML-KEM prekey signature is refused', () => (0, e2e3_1.initiateSession)(alice, { ...hb, pqPreKeySig: new Uint8Array(64) }));
        // A sender without ML-KEM still reaches a PQ-capable device (classically).
        const saved = globalThis.AllineMLKEM;
        globalThis.AllineMLKEM = undefined;
        const { session: cSess, header: ch } = await (0, e2e3_1.initiateSession)(alice, hb);
        globalThis.AllineMLKEM = saved;
        check('a sender without ML-KEM falls back to classical', !ch.kc && !ch.kid);
        const cm = await send(cSess, 'classical still works', ch);
        const cB = await (0, e2e3_1.receiveSession)(bob, bobSpk.keyPair, bobOpk, cm.header, null);
        check('...and the PQ-capable device still reads it', (await (0, e2e3_1.ratchetDecrypt)(cB, cm.header, cm.ciphertext, cm.iv)) === 'classical still works');
    }
    // ── 11. post-quantum through the session manager ─────────────────────────
    {
        const kem = globalThis.AllineMLKEM;
        async function pqDevice(id) {
            const identity = await (0, e2e3_1.generateIdentity)(true);
            const spk = await (0, e2e3_1.generateSignedPreKey)(identity, true);
            const oneTime = await (0, e2e3_1.generatePqPreKey)(identity, 'pq-ot-' + id);
            const last = await (0, e2e3_1.generatePqPreKey)(identity, 'pq-last-' + id);
            const pqs = new Map([[oneTime.id, oneTime.seed], [last.id, last.seed]]);
            const sessions = new Map();
            const store = {
                identity: async () => identity,
                signedPreKeys: async () => [spk.keyPair],
                oneTimePreKey: async () => null,
                deleteOneTimePreKey: async () => { },
                load: async (peer) => (sessions.get(peer) || []).slice(),
                save: async (peer, st) => { sessions.set(peer, st.slice()); },
                pqPreKey: async (k) => pqs.get(k) || null,
                deletePqPreKey: async (k) => { if (k !== last.id)
                    pqs.delete(k); },
            };
            let first = true;
            const bundle = async () => {
                const k = first ? oneTime : last;
                first = false;
                return {
                    identitySignPub: await subtleExport(identity.sign.publicKey),
                    identityDhPub: await subtleExport(identity.dh.publicKey),
                    signedPreKeyPub: await subtleExport(spk.keyPair.publicKey),
                    signedPreKeySig: spk.signature,
                    pqPreKeyPub: k.pub, pqPreKeyId: k.id, pqPreKeySig: k.sig,
                };
            };
            return {
                id, store, bundle, pqs, oneTime, last,
                ik: { dh: (0, e2e3_1.b64)(await subtleExport(identity.dh.publicKey)) },
            };
        }
        const w = await pqDevice('w-1');
        const x = await pqDevice('x-1');
        const env = await (0, e2e3_1.encryptMessage)(w.store, w.id, [{ username: 'xia', deviceId: 'x-1', bundle: x.bundle }], 'pq via the manager');
        const h = (0, e2e3_1.parseEnvelope)(env).meta.to['x-1'].h;
        check('manager sessions use the one-time ML-KEM key', h.kid === x.oneTime.id && !!h.kc);
        check('manager decrypts a hybrid first message', (await (0, e2e3_1.decryptMessage)(x.store, x.id, 'wes', env, w.ik)) === 'pq via the manager');
        check('the one-time ML-KEM key is deleted after use', !x.pqs.has(x.oneTime.id));
        check('the last-resort ML-KEM key is kept', x.pqs.has(x.last.id));
        void kem;
    }
    console.log('\n' + pass + ' passed, ' + fail + ' failed\n');
    if (fail > 0)
        process.exit(1);
}
main().catch((e) => { console.error('SUITE CRASHED:', e); process.exit(1); });
