"use strict";
var __importDefault = (this && this.__importDefault) || function (mod) {
    return (mod && mod.__esModule) ? mod : { "default": mod };
};
Object.defineProperty(exports, "__esModule", { value: true });
exports.createAdviceStaff = createAdviceStaff;
const bcryptjs_1 = __importDefault(require("bcryptjs"));
const crypto_1 = __importDefault(require("crypto"));
const path = require('path');
const ENDPOINT = 'advice-staff-login';
// Fixed key for the shared operator credential — there's exactly one, so the
// backoff/rate-limit machinery (designed per-username) just needs a constant.
const BACKOFF_KEY = '__advice_staff__';
function createAdviceStaff(deps) {
    const TOKENS_FILE = path.join(deps.dataDir, 'admin', 'advice-staff-tokens.json');
    const FCM_FILE = path.join(deps.dataDir, 'admin', 'advice-staff-fcm.json');
    // token hash -> record. Loaded once; the whole file is small (a handful of
    // devices at most) so no need for anything fancier than an in-memory Map
    // mirrored to disk, same pattern as every other store in this server.
    const tokens = new Map(deps.readJsonOrBackup(TOKENS_FILE, []));
    const saveTokens = () => { try {
        deps.writeJsonAtomic(TOKENS_FILE, Array.from(tokens.entries()));
    }
    catch { } };
    const fcmTokens = new Set(deps.readJsonOrBackup(FCM_FILE, []));
    const saveFcm = () => { try {
        deps.writeJsonAtomic(FCM_FILE, Array.from(fcmTokens));
    }
    catch { } };
    const hashToken = (raw) => crypto_1.default.createHash('sha256').update(raw).digest('hex');
    // ── Password check ────────────────────────────────────────────────────────
    // Supports either a pre-hashed ADVICE_STAFF_PASSWORD_HASH (bcrypt, preferred)
    // or a plaintext ADVICE_STAFF_PASSWORD hashed once at boot — same flexibility
    // already used elsewhere in this repo for operator-only secrets. Dark (login
    // always fails closed) until one of the two is set.
    let boundHash = null;
    function passwordHash() {
        if (boundHash)
            return boundHash;
        if (process.env.ADVICE_STAFF_PASSWORD_HASH) {
            boundHash = process.env.ADVICE_STAFF_PASSWORD_HASH;
            return boundHash;
        }
        if (process.env.ADVICE_STAFF_PASSWORD) {
            boundHash = bcryptjs_1.default.hashSync(process.env.ADVICE_STAFF_PASSWORD, 12);
            return boundHash;
        }
        return null;
    }
    function requireStaffAuth(req, res, next) {
        const header = String(req.headers['authorization'] || '');
        const raw = header.startsWith('Bearer ') ? header.slice(7) : '';
        if (!raw)
            return res.status(401).json({ error: 'unauthorized' });
        const rec = tokens.get(hashToken(raw));
        if (!rec)
            return res.status(401).json({ error: 'unauthorized' });
        rec.lastSeenAt = Date.now();
        req.staffToken = raw;
        req.staffLabel = rec.label;
        next();
    }
    // Reply delivery reuses the SAME path a browser-side staff reply already
    // takes (`support_reply` to the user's room / the /advice guest namespace) —
    // passed in so this module doesn't need direct access to `io`.
    let deliverReply = null;
    function onDeliverReply(fn) { deliverReply = fn; }
    function findThread(id) {
        const all = deps.readSupport();
        return { all, t: all.find((x) => x.id === id) };
    }
    function summarize(t) {
        const last = t.messages[t.messages.length - 1];
        return {
            id: t.id, type: t.type, user: t.user, subject: t.subject, category: t.category,
            status: t.status, createdAt: t.createdAt, updatedAt: t.updatedAt,
            unreadForStaff: t.unreadForStaff,
            guestIp: (t.meta && t.meta.ip) || null,
            lastFrom: last?.from || null, lastText: last?.text || '', lastAt: last?.at || t.updatedAt,
            messageCount: t.messages.length,
            priority: !!(t.meta && t.meta.priority),
        };
    }
    function registerRoutes(app) {
        // ── Login ──────────────────────────────────────────────────────────────
        app.post('/advice/staff/login', deps.authLimiter, async (req, res) => {
            const hash = passwordHash();
            if (!hash)
                return res.status(503).json({ error: 'not_configured' });
            if (deps.isBackedOff(BACKOFF_KEY, ENDPOINT)) {
                return res.status(429).json({ error: 'Too many attempts. Try again later.' });
            }
            const supplied = req.body?.password;
            const ok = typeof supplied === 'string' && supplied.length > 0 && supplied.length <= 256
                && await bcryptjs_1.default.compare(supplied, hash);
            if (!ok) {
                deps.recordFailure(BACKOFF_KEY, ENDPOINT);
                return res.status(401).json({ error: 'Incorrect password.' });
            }
            deps.clearFailures(BACKOFF_KEY, ENDPOINT);
            const raw = crypto_1.default.randomBytes(32).toString('hex');
            const label = String(req.body?.deviceLabel || 'Device').slice(0, 60);
            tokens.set(hashToken(raw), { hash: hashToken(raw), label, createdAt: Date.now(), lastSeenAt: Date.now() });
            saveTokens();
            console.log(`[advice-staff] login from "${label}"`);
            res.json({ token: raw });
        });
        app.post('/advice/staff/logout', requireStaffAuth, (req, res) => {
            tokens.delete(hashToken(req.staffToken));
            saveTokens();
            res.json({ ok: true });
        });
        // ── Push registration ────────────────────────────────────────────────────
        app.post('/advice/staff/fcm-token', requireStaffAuth, (req, res) => {
            const t = String(req.body?.token || '');
            if (!t)
                return res.status(400).json({ error: 'token required' });
            fcmTokens.add(t);
            saveFcm();
            res.json({ ok: true });
        });
        app.post('/advice/staff/fcm-token/remove', requireStaffAuth, (req, res) => {
            fcmTokens.delete(String(req.body?.token || ''));
            saveFcm();
            res.json({ ok: true });
        });
        // ── Inbox ──────────────────────────────────────────────────────────────
        app.get('/advice/staff/threads', requireStaffAuth, (req, res) => {
            const type = String(req.query?.type || '').trim();
            const status = String(req.query?.status || '').trim();
            const q = String(req.query?.q || '').trim().toLowerCase();
            let list = deps.readSupport();
            if (type)
                list = list.filter((t) => t.type === type);
            if (status)
                list = list.filter((t) => t.status === status);
            if (q) {
                list = list.filter((t) => (t.user || '').toLowerCase().includes(q) ||
                    (t.subject || '').toLowerCase().includes(q) ||
                    t.messages.some((m) => m.text.toLowerCase().includes(q)));
            }
            // Open priority requests (Alline Plus) first, then most recent.
            const urgent = (t) => (t.status !== 'closed' && !!(t.meta && t.meta.priority)) ? 1 : 0;
            list.sort((a, b) => (urgent(b) - urgent(a)) || (b.updatedAt || '').localeCompare(a.updatedAt || ''));
            const counts = {
                total: list.length,
                unread: deps.readSupport().filter((t) => t.unreadForStaff).length,
            };
            res.json({ threads: list.map(summarize), counts });
        });
        app.get('/advice/staff/threads/:id', requireStaffAuth, (req, res) => {
            const { all, t } = findThread(req.params.id);
            if (!t)
                return res.status(404).json({ error: 'Not found' });
            if (t.unreadForStaff) {
                t.unreadForStaff = false;
                deps.writeSupport(all);
            }
            res.json({ thread: t });
        });
        app.post('/advice/staff/threads/:id/reply', requireStaffAuth, (req, res) => {
            const text = String(req.body?.text || '').trim();
            if (!text)
                return res.status(400).json({ error: 'Message is empty' });
            const { all, t } = findThread(req.params.id);
            if (!t)
                return res.status(404).json({ error: 'Not found' });
            const now = new Date().toISOString();
            t.messages.push({ from: 'staff', author: req.staffLabel || 'Staff', text: text.slice(0, 5000), at: now });
            t.updatedAt = now;
            t.unreadForUser = true;
            t.unreadForStaff = false;
            deps.writeSupport(all);
            deliverReply?.(t);
            console.log(`[advice-staff] reply on #${t.id.slice(0, 8)} from "${req.staffLabel}"`);
            res.json({ thread: t });
        });
        app.post('/advice/staff/threads/:id/status', requireStaffAuth, (req, res) => {
            const status = String(req.body?.status || '').trim();
            if (!['open', 'pending', 'resolved', 'closed'].includes(status)) {
                return res.status(400).json({ error: 'Bad status' });
            }
            const { all, t } = findThread(req.params.id);
            if (!t)
                return res.status(404).json({ error: 'Not found' });
            t.status = status;
            t.updatedAt = new Date().toISOString();
            deps.writeSupport(all);
            res.json({ thread: t });
        });
    }
    /**
     * Called from every place a NEW inbound (non-staff) message lands — a fresh
     * ticket/appeal/report, a guest live-chat message, or a user continuing an
     * existing thread. Wakes every registered staff device.
     */
    function notifyStaff(t) {
        if (fcmTokens.size === 0)
            return;
        const last = t.messages[t.messages.length - 1];
        const body = last ? (last.text.length > 140 ? last.text.slice(0, 140) + '…' : last.text) : '';
        const tokensArr = Array.from(fcmTokens);
        void deps.sendPush(tokensArr, {
            type: 'advice_message',
            sender: t.user || 'Guest',
            text: body,
            extra: { threadId: t.id, threadType: t.type, subject: t.subject },
        }).then(({ toRemove }) => {
            if (toRemove.length === 0)
                return;
            toRemove.forEach((tok) => fcmTokens.delete(tok));
            saveFcm();
        });
    }
    return { registerRoutes, notifyStaff, onDeliverReply };
}
