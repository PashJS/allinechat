"use strict";
var __importDefault = (this && this.__importDefault) || function (mod) {
    return (mod && mod.__esModule) ? mod : { "default": mod };
};
Object.defineProperty(exports, "__esModule", { value: true });
exports.BTW_REDIRECT = exports.BTW_ORIGIN = exports.BETAS = void 0;
exports.createBtw = createBtw;
const fs_1 = __importDefault(require("fs"));
const path_1 = __importDefault(require("path"));
const crypto_1 = __importDefault(require("crypto"));
/** The betas. Defined here, not in data: each one must be wired in the apps. */
exports.BETAS = [
    {
        id: 'search',
        name: 'New search',
        blurb: 'One search for everything. Chats, people, spaces, Mini Apps and messages, each in its own tab.',
        platforms: ['Android'],
    },
    {
        id: 'richtext',
        name: 'Richer text field',
        blurb: 'A roomier message box with formatting, colours and every control inside it.',
        platforms: ['Android'],
    },
    {
        id: 'ui',
        name: 'UI refinements',
        blurb: 'Interface polish reaches you before everyone else. There is a lot of it, so we will not list it all.',
        platforms: ['Android'],
    },
    {
        id: 'fixes',
        name: 'Bug fixes',
        blurb: 'Fixes reach you as soon as they are ready, before they go out to everyone.',
        platforms: ['Android'],
    },
    {
        // Gates talking to bots (server/src/bots.ts): without it, a bot answers
        // with how to join. Bots' own developers never need it.
        id: 'bots',
        name: 'Bots',
        blurb: 'Chat with bots, starting with @alline_bot, and with the bots developers build. Make your own at developer.allinechat.com.',
        platforms: ['Android', 'Web'],
    },
];
const BETA_IDS = new Set(exports.BETAS.map((b) => b.id));
/** Where "Sign in with Alline" sends people, and where it brings them back. */
exports.BTW_ORIGIN = 'https://btw.allinechat.com';
exports.BTW_REDIRECT = exports.BTW_ORIGIN + '/auth/callback';
const AUTHORIZE_URL = 'https://allinechat.com/v1/authorize';
/** The public API, reached on loopback: same routes, key checks and origin
 *  allowlist a developer's server gets, without leaving the machine. */
const API_LOOPBACK = `http://127.0.0.1:${Number(process.env.PORT) || 5000}`;
const TEXT_MAX = 1000;
/**
 * The changelog as it stood when btw launched, from the version history in
 * git and the published release manifests. Written once into btw.json when it
 * has no changelog yet; after that Alline 360 owns it.
 */
const CHANGELOG_SEED = [
    {
        id: 'android-4-1', version: '4.1', codename: 'Tide', platform: 'Android', date: '2026-10-29',
        items: [
            'Automatic updates: new versions download and install by themselves. Turn it off in Settings → App Update.',
            'A redesigned App Update page, with Update Now and Update Later.',
            'A new Alline 4 icon.',
        ],
    },
    {
        id: 'android-4-0', version: '4.0', codename: 'Tide', platform: 'Android', date: '2026-10-23',
        items: [
            'Software Update: Alline can now update itself from Settings.',
            'Liquid glass across the app: tab bar, menus, buttons, switches and sheets.',
            'A doodle wallpaper behind every chat, in light and dark.',
            'Alline Lockstep, our new end-to-end encryption, with post-quantum protection and key transparency.',
            'Devices: approve a new device from one you already trust.',
            'Active Sessions shows each device, where it is and whether it is online, and signs others out instantly.',
            'Privacy controls that work: screenshot blocking, App Lock, typing and link settings.',
            'Secret chats, more than one account, and signing in with a QR code.',
            'Stories, with replies, likes and comments.',
            'Channels: reactions, polls, comments and view counts.',
            'Group settings that do something: permissions, slow mode, bans, pins, banned words and disappearing messages.',
            'Join requests for groups, approved right from the chat.',
            'Alline Plus, and 10 GB of free storage per account with Manage Storage and Auto Clean.',
        ],
    },
    {
        id: 'android-3-1', version: '3.1', platform: 'Android', date: '2026-07-18',
        items: [
            'Channels behave like channels: only the owner posts, and subscribers get Chat, Mute and Share.',
            'Communities is now Discover, the same hub as on the web.',
            'Create a group or a channel from the + button, and invite people with a QR code.',
            'Dark mode fixes in group and channel settings.',
        ],
    },
    {
        id: 'android-3', version: '3', platform: 'Android', date: '2026-07-17',
        items: [
            'Group invite links open straight in Alline.',
            'A Discover button for finding communities.',
            'Pending join requests for groups.',
            'Group read receipts: see who has read, and “Read” once everyone has.',
            'A redesigned delivery indicator and send animation.',
            'The message bar stays above the keyboard while you scroll.',
        ],
    },
    {
        id: 'android-2-0-16', version: '2.0.16', platform: 'Android', date: '2026-06-07',
        items: ['Where this changelog starts.'],
    },
];
function createBtw(deps) {
    const FILE = path_1.default.join(deps.dataDir, 'btw.json');
    const OPTINS = path_1.default.join(deps.dataDir, 'btw-optins.json');
    const LIKES = path_1.default.join(deps.dataDir, 'btw-likes.json');
    // ── shared file: cached by mtime, re-read before every write ─────────────
    let cache = { posts: [], comments: [], changelog: [] };
    let cacheMtime = -1;
    function read() {
        let m = 0;
        try {
            m = fs_1.default.statSync(FILE).mtimeMs;
        }
        catch {
            m = 0;
        }
        if (m !== cacheMtime) {
            const j = deps.readJsonOrBackup(FILE, { posts: [], comments: [] });
            cache = {
                posts: Array.isArray(j.posts) ? j.posts : [],
                comments: Array.isArray(j.comments) ? j.comments : [],
                changelog: Array.isArray(j.changelog) ? j.changelog : [],
            };
            if (!Array.isArray(j.changelog)) {
                cache.changelog = CHANGELOG_SEED;
                try {
                    deps.writeJsonAtomic(FILE, cache);
                }
                catch (e) {
                    console.error('[btw] seed changelog failed', e);
                }
                try {
                    m = fs_1.default.statSync(FILE).mtimeMs;
                }
                catch {
                    m = 0;
                }
            }
            cacheMtime = m;
        }
        return cache;
    }
    function write(mutate) {
        cacheMtime = -1;
        const d = read();
        mutate(d);
        deps.writeJsonAtomic(FILE, d);
        cacheMtime = -1;
    }
    // ── likes ─────────────────────────────────────────────────────────────────
    const likes = deps.readJsonOrBackup(LIKES, {});
    const saveLikes = () => {
        try {
            deps.writeJsonAtomic(LIKES, likes);
        }
        catch (e) {
            console.error('[btw] save likes failed', e);
        }
    };
    function likeView(target, me) {
        const list = likes[target] || [];
        return { likes: list.length, liked: !!me && list.includes(me) };
    }
    // ── opt-ins ───────────────────────────────────────────────────────────────
    const optins = deps.readJsonOrBackup(OPTINS, {});
    const saveOptins = () => {
        try {
            deps.writeJsonAtomic(OPTINS, optins);
        }
        catch (e) {
            console.error('[btw] save opt-ins failed', e);
        }
    };
    function betasOf(lc) {
        return (optins[lc] || []).filter((id) => BETA_IDS.has(id));
    }
    function memberCount(id) {
        let n = 0;
        for (const k of Object.keys(optins))
            if (optins[k].includes(id))
                n++;
        return n;
    }
    // ── shaping ───────────────────────────────────────────────────────────────
    const live = (c) => !c.removed;
    function countOn(on) {
        return read().comments.filter((c) => c.on === on && live(c)).length;
    }
    function excerpt(body) {
        const t = body.replace(/\s+/g, ' ').trim();
        return t.length > 220 ? t.slice(0, 217).trimEnd() + '…' : t;
    }
    function publicComment(c, me) {
        return {
            id: c.id, on: c.on, at: c.at, text: c.text, replyTo: c.replyTo || null,
            staff: !!c.staff,
            user: c.staff ? null : c.user,
            name: c.staff ? 'Alline' : (deps.userName(c.user) || c.name || c.user),
            avatar: c.staff ? null : deps.userAvatar(c.user),
            mine: !!me && !c.staff && c.user === me,
            ...likeView('comment:' + c.id, me),
        };
    }
    function commentsOn(on, me) {
        return read().comments.filter((c) => c.on === on && live(c))
            .sort((a, b) => a.at.localeCompare(b.at))
            .map((c) => publicComment(c, me));
    }
    function betaView(b, me) {
        return {
            id: b.id, name: b.name, blurb: b.blurb, platforms: b.platforms,
            members: memberCount(b.id),
            joined: !!me && betasOf(me).includes(b.id),
            comments: countOn('beta:' + b.id),
        };
    }
    function changelogSorted() {
        return read().changelog.slice().sort((a, b) => b.date.localeCompare(a.date) || b.version.localeCompare(a.version, undefined, { numeric: true }));
    }
    function postsSorted() {
        return read().posts.slice().sort((a, b) => b.at.localeCompare(a.at));
    }
    // ── handoff codes (allinechat.com session → btw session) ─────────────────
    const codes = new Map();
    function registerPublicRoutes(app) {
        app.get('/btw/v1/home', (req, res) => {
            const me = deps.viewer(req);
            res.json({
                me: me ? { username: me, name: deps.userName(me) || me, avatar: deps.userAvatar(me) } : null,
                posts: postsSorted().map((p) => ({
                    id: p.id, title: p.title, at: p.at, beta: p.beta || null,
                    excerpt: excerpt(p.body), comments: countOn('post:' + p.id), likes: (likes['post:' + p.id] || []).length,
                })),
                betas: exports.BETAS.map((b) => betaView(b, me)),
                changelog: changelogSorted(),
            });
        });
        app.get('/btw/v1/changelog', (_req, res) => {
            res.json({ changelog: changelogSorted() });
        });
        app.get('/btw/v1/posts/:id', (req, res) => {
            const me = deps.viewer(req);
            const p = read().posts.find((x) => x.id === req.params.id);
            if (!p)
                return res.status(404).json({ error: 'That post is gone.' });
            res.json({ post: { ...p, ...likeView('post:' + p.id, me) }, comments: commentsOn('post:' + p.id, me) });
        });
        app.get('/btw/v1/betas/:id', (req, res) => {
            const me = deps.viewer(req);
            const b = exports.BETAS.find((x) => x.id === req.params.id);
            if (!b)
                return res.status(404).json({ error: 'No such beta.' });
            res.json({ beta: betaView(b, me), comments: commentsOn('beta:' + b.id, me) });
        });
        // ── Sign in with Alline (the public Alline APIs flow) ───────────────────
        // btw is an Alline APIs project like any other. The browser does the PKCE
        // redirect to /v1/authorize; the code comes back here and is redeemed at
        // /v1/auth/exchange with btw's publishable key and the verifier.
        app.get('/btw/v1/auth/config', (_req, res) => {
            const appCfg = deps.signInApp();
            if (!appCfg)
                return res.status(503).json({ error: 'Sign-in is starting up. Try again in a moment.' });
            res.json({ authorizeUrl: AUTHORIZE_URL, appId: appCfg.publishableKey, redirectUri: exports.BTW_REDIRECT });
        });
        app.post('/btw/v1/auth/alline', deps.limiter, async (req, res) => {
            const appCfg = deps.signInApp();
            if (!appCfg)
                return res.status(503).json({ error: 'Sign-in is starting up. Try again in a moment.' });
            const code = String(req.body?.code || '').slice(0, 200);
            const verifier = String(req.body?.verifier || '').slice(0, 200);
            if (!code || !verifier)
                return res.status(400).json({ error: 'Start the sign-in again.' });
            let d = null;
            let status = 0;
            try {
                const r = await fetch(API_LOOPBACK + '/v1/auth/exchange', {
                    method: 'POST',
                    headers: {
                        'Content-Type': 'application/json',
                        Authorization: 'Bearer ' + appCfg.publishableKey,
                        Origin: exports.BTW_ORIGIN,
                    },
                    body: JSON.stringify({ code, codeVerifier: verifier }),
                    signal: AbortSignal.timeout(8000),
                });
                status = r.status;
                d = await r.json().catch(() => null);
            }
            catch (e) {
                console.error('[btw] exchange failed', e.message);
                return res.status(502).json({ error: 'Could not reach Alline sign-in. Try again.' });
            }
            if (status !== 200 || !d || !d.alline || !d.alline.username) {
                const msg = d?.error?.message || 'That sign-in did not go through. Try again.';
                return res.status(400).json({ error: msg });
            }
            // This hands out a full Alline session, so only an account that came
            // from a real signed-in Alline session counts. One picked by typing an
            // Alline ID on the consent page proves nothing about who is here.
            if (d.alline.verified !== true) {
                return res.status(403).json({
                    error: 'Sign in to Alline in this browser first, then continue with Alline again.',
                    code: 'not_signed_in',
                });
            }
            const lc = String(d.alline.username).toLowerCase();
            const token = deps.issueToken(lc, req);
            if (!token)
                return res.status(404).json({ error: 'Account not found' });
            res.json({ token, me: { username: lc, name: deps.userName(lc) || lc, avatar: deps.userAvatar(lc) } });
        });
        app.post('/btw/v1/handoff/exchange', deps.limiter, (req, res) => {
            const code = String(req.body?.code || '');
            const rec = codes.get(code);
            codes.delete(code); // burned on sight, valid or not
            if (!rec || rec.expires < Date.now()) {
                return res.status(401).json({ error: 'That sign-in link expired. Try signing in again.' });
            }
            const token = deps.issueToken(rec.lc, req);
            if (!token)
                return res.status(404).json({ error: 'Account not found' });
            res.json({ token, me: { username: rec.lc, name: deps.userName(rec.lc) || rec.lc, avatar: deps.userAvatar(rec.lc) } });
        });
    }
    /** Mounted after requireAuth + the CSRF gate. */
    function registerAuthedRoutes(app) {
        app.post('/btw/v1/handoff', (req, res) => {
            const code = crypto_1.default.randomBytes(32).toString('hex');
            codes.set(code, { lc: String(req.auth.username || '').toLowerCase(), expires: Date.now() + 90_000 });
            for (const [k, v] of codes)
                if (v.expires < Date.now())
                    codes.delete(k);
            res.json({ code, expiresIn: 90 });
        });
        app.post('/btw/v1/betas/:id', (req, res) => {
            const lc = String(req.auth.username || '').toLowerCase();
            const id = String(req.params.id);
            if (!BETA_IDS.has(id))
                return res.status(404).json({ error: 'No such beta.' });
            const join = req.body?.joined !== false;
            const meta = exports.BETAS.find((x) => x.id === id);
            // Every beta ships in the Android app (and its beta update), so joining
            // one without an Android phone would switch on nothing.
            if (join && meta.platforms.includes('Android') && !deps.hasAndroid(lc)) {
                return res.status(409).json({ error: "You don't have an Android device with that account.", code: 'no_android' });
            }
            const cur = new Set(betasOf(lc));
            if (join)
                cur.add(id);
            else
                cur.delete(id);
            if (cur.size)
                optins[lc] = [...cur];
            else
                delete optins[lc];
            saveOptins();
            const betas = betasOf(lc);
            deps.emitTo(lc, 'betas', { betas });
            const b = exports.BETAS.find((x) => x.id === id);
            res.json({ beta: betaView(b, lc), betas });
        });
        // Six comments a minute per account is plenty for a conversation and
        // useless for a flood.
        const recent = new Map();
        app.post('/btw/v1/comments', (req, res) => {
            const lc = String(req.auth.username || '').toLowerCase();
            const on = String(req.body?.on || '');
            const text = String(req.body?.text || '').replace(/\r\n/g, '\n').trim();
            const replyTo = req.body?.replyTo ? String(req.body.replyTo) : undefined;
            const [kind, id] = on.split(':');
            const exists = kind === 'post' ? read().posts.some((p) => p.id === id)
                : kind === 'beta' ? BETA_IDS.has(id) : false;
            if (!exists)
                return res.status(404).json({ error: 'Nothing to comment on there.' });
            if (!text)
                return res.status(400).json({ error: 'Write something first.' });
            if (text.length > TEXT_MAX)
                return res.status(400).json({ error: `Keep it under ${TEXT_MAX} characters.` });
            if (replyTo && !read().comments.some((c) => c.id === replyTo && c.on === on && live(c))) {
                return res.status(400).json({ error: 'That comment is gone.' });
            }
            const now = Date.now();
            const times = (recent.get(lc) || []).filter((t) => now - t < 60_000);
            if (times.length >= 6)
                return res.status(429).json({ error: 'Slow down a little.' });
            times.push(now);
            recent.set(lc, times);
            const c = {
                id: crypto_1.default.randomBytes(8).toString('hex'), on, user: lc,
                name: deps.userName(lc) || lc, text, at: new Date().toISOString(),
                ...(replyTo ? { replyTo } : {}),
            };
            write((d) => { d.comments.push(c); });
            res.json({ comment: publicComment(c, lc) });
        });
        // Like or unlike a post or a comment. Idempotent: `liked` is the state wanted.
        app.post('/btw/v1/likes', (req, res) => {
            const lc = String(req.auth.username || '').toLowerCase();
            const target = String(req.body?.target || '');
            const [kind, id] = target.split(':');
            const exists = kind === 'post' ? read().posts.some((p) => p.id === id)
                : kind === 'comment' ? read().comments.some((c) => c.id === id && live(c)) : false;
            if (!exists)
                return res.status(404).json({ error: 'That is gone.' });
            const want = req.body?.liked !== false;
            const list = likes[target] || [];
            const has = list.includes(lc);
            if (want && !has)
                likes[target] = [...list, lc];
            if (!want && has) {
                const rest = list.filter((u) => u !== lc);
                if (rest.length)
                    likes[target] = rest;
                else
                    delete likes[target];
            }
            if (want !== has)
                saveLikes();
            res.json(likeView(target, lc));
        });
        app.delete('/btw/v1/comments/:id', (req, res) => {
            const lc = String(req.auth.username || '').toLowerCase();
            let found = false;
            write((d) => {
                const c = d.comments.find((x) => x.id === req.params.id && !x.staff && x.user === lc && !x.removed);
                if (c) {
                    c.removed = true;
                    c.text = '';
                    found = true;
                }
            });
            if (!found)
                return res.status(404).json({ error: 'Not found' });
            if (likes['comment:' + req.params.id]) {
                delete likes['comment:' + req.params.id];
                saveLikes();
            }
            res.json({ ok: true });
        });
    }
    return { registerPublicRoutes, registerAuthedRoutes, betasOf };
}
