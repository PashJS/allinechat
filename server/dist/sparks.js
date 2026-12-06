"use strict";
// ─── Alline Sparks ──────────────────────────────────────────────────────────
// Alline's in-app currency. 1 Spark = $0.01.
//
// What it is used for today: Paid messages. A Plus subscriber can set a fee
// (1–100,000 Sparks) that someone who has never talked to them pays to send
// the first message; the Sparks move from the sender to the recipient.
//
// The ledger is the source of truth and lives only here, on the server:
// clients are told their balance, they never assert it. Every change is a
// transaction row, and a balance is only ever moved by `transfer` / `credit`,
// so the books always add up.
//
// PURCHASES ARE IN TEST MODE. Real payments are not wired yet, so buying a
// pack credits Sparks without charging anything, and every such Spark is
// recorded as `test`. When real purchases open, `resetTestSparks()` removes
// exactly what test mode created (and what was paid onward with it is
// reversed by the same tag), so no free Spark survives into the real economy.
var __importDefault = (this && this.__importDefault) || function (mod) {
    return (mod && mod.__esModule) ? mod : { "default": mod };
};
Object.defineProperty(exports, "__esModule", { value: true });
exports.SPARK_PACKS = exports.PAID_FEE_MAX = exports.PAID_FEE_MIN = exports.SPARK_USD = void 0;
exports.createSparks = createSparks;
const fs_1 = __importDefault(require("fs"));
const path_1 = __importDefault(require("path"));
const crypto_1 = __importDefault(require("crypto"));
exports.SPARK_USD = 0.01;
exports.PAID_FEE_MIN = 1;
exports.PAID_FEE_MAX = 100_000;
/** Packs offered on the Sparks page: amount -> price in USD. */
exports.SPARK_PACKS = [100, 500, 1000, 2500, 5000, 10000];
/** Test mode: no one can mint more than this by "buying". */
const TEST_BALANCE_CAP = 1_000_000;
const TX_KEEP = 20_000;
function createSparks(dataDir) {
    const FILE = path_1.default.join(dataDir, 'sparks.json');
    let store = { balances: {}, test: {}, tx: [] };
    try {
        const raw = JSON.parse(fs_1.default.readFileSync(FILE, 'utf8'));
        if (raw && typeof raw === 'object') {
            store = { balances: raw.balances || {}, test: raw.test || {}, tx: Array.isArray(raw.tx) ? raw.tx : [] };
        }
    }
    catch { /* first run */ }
    let dirty = false;
    function save() { dirty = true; }
    setInterval(() => {
        if (!dirty)
            return;
        dirty = false;
        try {
            const tmp = FILE + '.tmp';
            fs_1.default.writeFileSync(tmp, JSON.stringify(store));
            fs_1.default.renameSync(tmp, FILE);
        }
        catch (e) {
            console.error('sparks write failed:', e);
            dirty = true;
        }
    }, 1000).unref();
    const lc = (u) => String(u || '').toLowerCase();
    const balance = (u) => store.balances[lc(u)] || 0;
    /** How much of a balance came from test mode. */
    const testPart = (u) => Math.min(store.test[lc(u)] || 0, balance(u));
    function record(t) {
        store.tx.push({ id: crypto_1.default.randomBytes(6).toString('hex'), at: Date.now(), ...t });
        if (store.tx.length > TX_KEEP)
            store.tx = store.tx.slice(-TX_KEEP);
    }
    return {
        balance,
        history(u, limit = 30) {
            const k = lc(u);
            const out = [];
            for (let i = store.tx.length - 1; i >= 0 && out.length < limit; i--) {
                if (store.tx[i].user === k)
                    out.push(store.tx[i]);
            }
            return out;
        },
        /** Test mode: add a pack without payment. Returns the new balance, or an error. */
        testPurchase(u, amount) {
            const k = lc(u);
            if (!exports.SPARK_PACKS.includes(amount))
                return { ok: false, error: 'unknown_pack' };
            if (balance(k) + amount > TEST_BALANCE_CAP)
                return { ok: false, error: 'test_cap' };
            store.balances[k] = balance(k) + amount;
            store.test[k] = (store.test[k] || 0) + amount;
            record({ user: k, delta: amount, kind: 'purchase', test: true });
            save();
            return { ok: true, balance: store.balances[k] };
        },
        /**
         * Move Sparks for a paid message. All or nothing: false (and no change)
         * when the sender can't cover it. Test Sparks stay test Sparks on the way
         * through, so a reset can unwind them wherever they ended up.
         */
        payMessageFee(from, to, fee) {
            const f = lc(from), t = lc(to);
            if (!(fee >= exports.PAID_FEE_MIN) || f === t || balance(f) < fee)
                return false;
            const fromTest = Math.min(testPart(f), fee);
            store.balances[f] = balance(f) - fee;
            store.balances[t] = balance(t) + fee;
            if (fromTest > 0) {
                store.test[f] = (store.test[f] || 0) - fromTest;
                store.test[t] = (store.test[t] || 0) + fromTest;
            }
            record({ user: f, delta: -fee, kind: 'paid_message_sent', other: t, test: fromTest > 0 || undefined });
            record({ user: t, delta: fee, kind: 'paid_message_received', other: f, test: fromTest > 0 || undefined });
            save();
            return true;
        },
        /** For the day real purchases open: remove every Spark test mode created. */
        resetTestSparks() {
            let removed = 0;
            for (const [k, n] of Object.entries(store.test)) {
                const take = Math.min(n, balance(k));
                if (take > 0) {
                    store.balances[k] = balance(k) - take;
                    record({ user: k, delta: -take, kind: 'adjustment', test: true });
                    removed += take;
                }
            }
            store.test = {};
            save();
            return removed;
        },
    };
}
