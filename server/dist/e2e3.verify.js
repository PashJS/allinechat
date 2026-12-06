"use strict";
// Replay the frozen vectors the way a SECOND implementation must.
//
//   npx tsc && node dist/e2e3.verify.js
//
// Loads only what the JSON file contains — no shared state with the generator —
// imports the private keys, rebuilds Bob's session from the handshake, and
// decrypts every message including the two from the chain that the reply
// superseded. If this passes, the vectors are sufficient for Android to be
// written against them. If it fails, the vectors are incomplete and would have
// sent someone on a multi-day debugging expedition.
var __importDefault = (this && this.__importDefault) || function (mod) {
    return (mod && mod.__esModule) ? mod : { "default": mod };
};
Object.defineProperty(exports, "__esModule", { value: true });
const fs_1 = __importDefault(require("fs"));
const path_1 = __importDefault(require("path"));
const e2e3_1 = require("./e2e3");
const vm_1 = __importDefault(require("vm"));
vm_1.default.runInThisContext(fs_1.default.readFileSync(path_1.default.join(__dirname, '..', 'public', 'web', 'mlkem.js'), 'utf8'));
const subtle = globalThis.crypto.subtle;
const importDhPriv = (b64s) => subtle.importKey('pkcs8', (0, e2e3_1.unb64)(b64s), { name: 'ECDH', namedCurve: 'P-256' }, true, ['deriveBits']);
const importDhPub = (b64s) => subtle.importKey('raw', (0, e2e3_1.unb64)(b64s), { name: 'ECDH', namedCurve: 'P-256' }, true, []);
const importSignPriv = (b64s) => subtle.importKey('pkcs8', (0, e2e3_1.unb64)(b64s), { name: 'ECDSA', namedCurve: 'P-256' }, true, ['sign']);
const importSignPub = (b64s) => subtle.importKey('raw', (0, e2e3_1.unb64)(b64s), { name: 'ECDSA', namedCurve: 'P-256' }, true, ['verify']);
let pass = 0, fail = 0;
const check = (name, ok, detail = '') => {
    if (ok) {
        pass++;
        console.log('  PASS  ' + name);
    }
    else {
        fail++;
        console.log('  FAIL  ' + name + (detail ? '  — ' + detail : ''));
    }
};
async function main() {
    const file = path_1.default.join(__dirname, '..', 'src', 'e2e3-vectors.json');
    const v = JSON.parse(fs_1.default.readFileSync(file, 'utf8'));
    console.log('\nE2E3 vector replay — ' + v.protocol + ' / ' + v.curve + '\n');
    // Rebuild Bob purely from the file.
    const bob = {
        sign: {
            publicKey: await importSignPub(v.bob.identitySignPub),
            privateKey: await importSignPriv(v.bob.identitySignPriv),
        },
        dh: {
            publicKey: await importDhPub(v.bob.identityDhPub),
            privateKey: await importDhPriv(v.bob.identityDhPriv),
        },
    };
    const bobSpk = {
        publicKey: await importDhPub(v.bob.signedPreKeyPub),
        privateKey: await importDhPriv(v.bob.signedPreKeyPriv),
    };
    const bobOpk = {
        publicKey: await importDhPub(v.bob.oneTimePreKeyPub),
        privateKey: await importDhPriv(v.bob.oneTimePreKeyPriv),
    };
    const fromA = v.messages.filter((m) => m.direction === 'A->B');
    const first = fromA[0];
    const bSess = await (0, e2e3_1.receiveSession)(bob, bobSpk, bobOpk, first.header);
    check('handshake reconstructed from the vector file alone', !!bSess);
    // Decrypt in the order they were produced.
    for (let i = 0; i < fromA.length; i++) {
        const m = fromA[i];
        let got = '';
        try {
            got = await (0, e2e3_1.ratchetDecrypt)(bSess, m.header, (0, e2e3_1.unb64)(m.ciphertext), (0, e2e3_1.unb64)(m.iv));
        }
        catch (e) {
            got = 'THREW: ' + e.message;
        }
        check('message ' + (i + 1) + ' decrypts to the recorded plaintext', got === m.plaintext, got);
    }
    // The multi-device envelope, on the same chain, after the ratchet messages.
    const env = (0, e2e3_1.parseEnvelope)(v.envelope.wire);
    check('envelope parses and names the sending device', !!env && env.meta.from === v.envelope.from);
    let opened = '';
    try {
        opened = env ? await (0, e2e3_1.openEnvelope)(env, v.envelope.to, bSess) : '';
    }
    catch (e) {
        opened = 'THREW: ' + e.message;
    }
    check('envelope opens to the recorded plaintext', opened === v.envelope.plaintext, opened);
    // The padded envelope, next on the same chain.
    const penv = (0, e2e3_1.parseEnvelope)(v.paddedEnvelope.wire);
    check('padded envelope is flagged p=1', !!penv && penv.meta.p === 1);
    let popened = '';
    try {
        popened = penv ? await (0, e2e3_1.openEnvelope)(penv, v.paddedEnvelope.to, bSess) : '';
    }
    catch (e) {
        popened = 'THREW: ' + e.message;
    }
    check('padded envelope opens to the recorded plaintext', popened === v.paddedEnvelope.plaintext, popened);
    check('padded body is one bucket: 256 bytes + 16-byte tag', !!penv && penv.body.length === 256 + 16, String(penv && penv.body.length));
    const badSizes = v.padding.sizes.filter(([n, want]) => (0, e2e3_1.paddedSize)(n) !== want);
    check('padding sizes match the table', badSizes.length === 0, JSON.stringify(badSizes));
    // And the safety number must be reproducible from the public keys alone.
    const sn = await (0, e2e3_1.safetyNumber)({ sign: (0, e2e3_1.unb64)(v.alice.identitySignPub), dh: (0, e2e3_1.unb64)(v.alice.identityDhPub) }, { sign: (0, e2e3_1.unb64)(v.bob.identitySignPub), dh: (0, e2e3_1.unb64)(v.bob.identityDhPub) });
    check('safety number reproduces from public keys', sn === v.safetyNumber, sn + ' vs ' + v.safetyNumber);
    // Post-quantum: rebuild the hybrid session from the file alone.
    const pq = v.pq;
    check('ML-KEM seed reproduces the published prekey', (0, e2e3_1.b64)((0, e2e3_1.pqPublicFromSeed)((0, e2e3_1.unb64)(pq.bobPqPreKeySeed))) === pq.bobPqPreKeyPub);
    check('ML-KEM prekey signature verifies', await (0, e2e3_1.verifyPqPreKey)((0, e2e3_1.unb64)(v.bob.identitySignPub), pq.bobPqPreKeyId, (0, e2e3_1.unb64)(pq.bobPqPreKeyPub), (0, e2e3_1.unb64)(pq.bobPqPreKeySig)));
    const secret = globalThis.AllineMLKEM.keygen((0, e2e3_1.unb64)(pq.bobPqPreKeySeed)).secretKey;
    const pqSess = await (0, e2e3_1.receiveSession)(bob, bobSpk, null, pq.messages[0].header, secret);
    for (let i = 0; i < pq.messages.length; i++) {
        const m = pq.messages[i];
        let got = '';
        try {
            got = await (0, e2e3_1.ratchetDecrypt)(pqSess, m.header, (0, e2e3_1.unb64)(m.ciphertext), (0, e2e3_1.unb64)(m.iv));
        }
        catch (e) {
            got = 'THREW: ' + e.message;
        }
        check('hybrid message ' + (i + 1) + ' decrypts', got === m.plaintext, got);
    }
    // ── The forged-identity vector: the one envelope that must NOT open ──
    // Every other check here asks "does it decrypt". This one asks "is it
    // refused", which is the property a port is most likely to miss, because
    // leaving the check out makes every other check still pass.
    {
        const f = v.forgedIdentity;
        const opks = { [v.bob.oneTimePreKeyId]: bobOpk };
        const saved = {};
        const store = {
            identity: async () => bob,
            signedPreKeys: async () => [bobSpk],
            oneTimePreKey: async (id) => opks[id] || null,
            deleteOneTimePreKey: async (id) => { delete opks[id]; },
            load: async (peer) => saved[peer] || [],
            save: async (peer, states) => { saved[peer] = states; },
        };
        let code = null, got = '';
        try {
            got = await (0, e2e3_1.decryptMessage)(store, f.recipientDeviceId, f.senderUsername, f.wire, { dh: f.expectedIdentityDh });
        }
        catch (e) {
            code = (0, e2e3_1.errorCode)(e);
        }
        check('forged handshake is refused', code === e2e3_1.E2E3_IDENTITY_MISMATCH, code === null ? 'DECRYPTED: ' + got : String(code));
        check('the forged sender gets no stored session', Object.keys(saved).length === 0, Object.keys(saved).join(','));
        check('the refusal consumed no one-time prekey', Object.keys(opks).length === 1, Object.keys(opks).join(','));
        // No expected identity at all is a DIFFERENT, retryable refusal, so a
        // caller can tell "sync the key log and retry" from "this is an attack".
        let code2 = null;
        try {
            await (0, e2e3_1.decryptMessage)(store, f.recipientDeviceId, f.senderUsername, f.wire, null);
        }
        catch (e) {
            code2 = (0, e2e3_1.errorCode)(e);
        }
        check('an unknown identity is a distinct, retryable refusal', code2 === e2e3_1.E2E3_IDENTITY_UNKNOWN, String(code2));
        check('nothing was consumed while the identity was unknown', Object.keys(opks).length === 1 && Object.keys(saved).length === 0);
    }
    console.log('\n' + pass + ' passed, ' + fail + ' failed');
    console.log(fail === 0
        ? '\n=> vectors are self-sufficient; Android can be written against them\n'
        : '\n=> vectors are INCOMPLETE — fix before starting a second implementation\n');
    if (fail > 0)
        process.exit(1);
}
main().catch((e) => { console.error('REPLAY CRASHED:', e); process.exit(1); });
