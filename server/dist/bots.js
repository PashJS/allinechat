"use strict";
var __importDefault = (this && this.__importDefault) || function (mod) {
    return (mod && mod.__esModule) ? mod : { "default": mod };
};
Object.defineProperty(exports, "__esModule", { value: true });
exports.botFetch = botFetch;
exports.createBots = createBots;
/**
 * Alline Bots — Telegram-style bots that live in ordinary 1:1 chats.
 *
 * A bot is a real account (`users` entry with `isBot`), so it has a chat row,
 * a name, a picture and an "about" like anyone else. People talk to it in a
 * normal 1:1 chat that is NOT end-to-end encrypted (the bot has to read what it
 * is sent); clients say so in the chat.
 *
 * Where a bot's logic runs is the developer's choice:
 *   • flow    — a list of steps built in Alline Developer (send a message, call
 *               an API), run here by a small interpreter;
 *   • js      — the developer's JavaScript, run here inside QuickJS (a separate
 *               WebAssembly engine with its own heap): no Node, no files, no
 *               network except the guarded fetch below, memory and CPU capped
 *               by the developer's plan;
 *   • webhook — the developer's own server: each update is POSTed to it, signed,
 *               and it answers inline or later through the Bot API (/bot/v1).
 *
 * Review: every bot needs Alline Advice approval. Until then only its developer
 * can talk to it (they test the draft); afterwards everyone gets the APPROVED
 * snapshot (`live`) while the developer keeps editing and testing the draft.
 *
 * data/bots.json is shared with the Alline 360 process (admin/bots.js), which
 * writes review decisions — so it is re-read whenever it changes on disk and
 * every write is read → modify → atomic write.
 *
 * Every outbound request a bot makes (API steps, fetch(), webhooks) goes
 * through botFetch(): http(s) only, standard ports, every resolved address
 * checked public and the connection pinned to it, size and time capped. A bot
 * must never be able to reach this server's own network.
 */
const fs_1 = __importDefault(require("fs"));
const path_1 = __importDefault(require("path"));
const net_1 = __importDefault(require("net"));
const http_1 = __importDefault(require("http"));
const https_1 = __importDefault(require("https"));
const dns_1 = __importDefault(require("dns"));
const crypto_1 = __importDefault(require("crypto"));
const watch_resolve_1 = require("./watch-resolve");
const bots_official_1 = require("./bots-official");
// ─── Limits ─────────────────────────────────────────────────────────────────
/** Per developer plan. Free applies without a Developer subscription. */
const LIMITS = {
    free: { cpuMs: 300, memMb: 16, fetches: 3, eventsPerDay: 2000, steps: 20 },
    plus: { cpuMs: 1000, memMb: 32, fetches: 6, eventsPerDay: 20000, steps: 40 },
    pro: { cpuMs: 2000, memMb: 64, fetches: 10, eventsPerDay: 100000, steps: 60 },
    max: { cpuMs: 5000, memMb: 128, fetches: 20, eventsPerDay: 500000, steps: 100 },
};
const WALL_MS = 10_000; // a whole event, fetches included
const FETCH_TIMEOUT_MS = 6_000;
const FETCH_MAX_BYTES = 512 * 1024;
const MAX_REPLIES = 10; // messages one event may send
const PER_USER_PER_MIN = 20; // events one person may cause per minute
const MEMORY_MAX_BYTES = 16 * 1024; // a bot's per-person memory (JS bots)
const MAX_CODE = 200 * 1024;
const MAX_TEXT = 4000;
const MAX_STEPS_SAVED = 60;
const MAX_COMMANDS = 30;
const LOG_KEEP = 60;
const RESERVED = new Set(['start', 'block', 'help']);
const USERNAME_RE = /^[a-z][a-z0-9_]{1,28}bot$/;
const COMMAND_RE = /^[a-z0-9_]{1,32}$/;
// ─── Small helpers ──────────────────────────────────────────────────────────
const str = (v, max) => (typeof v === 'string' ? v : '').slice(0, max);
const nowIso = () => new Date().toISOString();
const sha256 = (s) => crypto_1.default.createHash('sha256').update(s).digest('hex');
function cleanButtons(v) {
    if (!Array.isArray(v))
        return [];
    const out = [];
    for (const b of v.slice(0, 12)) {
        const label = str(b?.label, 40).trim();
        let command = str(b?.command, 64).trim().toLowerCase();
        if (!label || !command)
            continue;
        if (!command.startsWith('/'))
            command = '/' + command;
        if (!COMMAND_RE.test(command.slice(1).split(/\s/)[0]))
            continue;
        out.push({ label, command });
    }
    return out;
}
function cleanImage(v) {
    const url = str(v?.url, 600).trim();
    if (!url || !/^(\/images\/|https:\/\/)/.test(url))
        return null;
    const dim = str(v?.dim, 20).trim();
    return /^\d{1,5}x\d{1,5}$/.test(dim) ? { url, dim } : { url };
}
function cleanSteps(v) {
    if (!Array.isArray(v))
        return [];
    const out = [];
    for (const s of v.slice(0, MAX_STEPS_SAVED)) {
        if (s?.type === 'message') {
            out.push({
                type: 'message',
                text: str(s.text, MAX_TEXT),
                image: cleanImage(s.image),
                buttons: cleanButtons(s.buttons),
            });
        }
        else if (s?.type === 'api') {
            const m = String(s.method || 'GET').toUpperCase();
            const method = (['GET', 'POST', 'PUT', 'PATCH', 'DELETE'].includes(m) ? m : 'GET');
            const headers = Array.isArray(s.headers)
                ? s.headers.slice(0, 12).map((h) => ({ key: str(h?.key, 80).trim(), value: str(h?.value, 1000) }))
                    .filter((h) => /^[A-Za-z0-9-]{1,80}$/.test(h.key))
                : [];
            const saveAs = str(s.saveAs, 32).trim().replace(/[^A-Za-z0-9_]/g, '') || 'result';
            out.push({ type: 'api', method, url: str(s.url, 2000).trim(), headers, body: str(s.body, 20000), saveAs });
        }
    }
    return out;
}
function cleanCommands(v) {
    if (!Array.isArray(v))
        return [];
    const seen = new Set();
    const out = [];
    for (const c of v.slice(0, MAX_COMMANDS)) {
        const command = str(c?.command, 33).trim().toLowerCase().replace(/^\//, '');
        if (!COMMAND_RE.test(command) || RESERVED.has(command) || seen.has(command))
            continue;
        seen.add(command);
        out.push({ command, description: str(c?.description, 120).trim() });
    }
    return out;
}
function cleanFlow(v, commands) {
    const known = new Set(commands.map((c) => c.command));
    const cmds = Array.isArray(v?.commands) ? v.commands : [];
    return {
        start: cleanSteps(v?.start),
        commands: cmds
            .map((c) => ({ command: str(c?.command, 33).trim().toLowerCase().replace(/^\//, ''), steps: cleanSteps(c?.steps) }))
            .filter((c) => known.has(c.command)),
        fallback: cleanSteps(v?.fallback),
    };
}
function emptyConfig(name) {
    return {
        name, about: '', description: '', avatar: '', runtime: 'flow',
        commands: [],
        flow: {
            start: [{ type: 'message', text: 'Hi {{user.name}}! 👋', image: null, buttons: [] }],
            commands: [], fallback: [],
        },
        code: STARTER_CODE,
        webhookUrl: '',
    };
}
const STARTER_CODE = `// Runs on Alline, in a sandbox. Reply with ctx.reply(text, { buttons }).
bot.start((ctx) => {
  ctx.reply("Hi " + ctx.user.name + "! What can I do?", {
    buttons: [{ label: "Tell me a joke", command: "/joke" }],
  });
});

bot.command("joke", async (ctx) => {
  const res = await fetch("https://official-joke-api.appspot.com/random_joke");
  const joke = await res.json();
  ctx.reply(joke.setup + "\\n\\n" + joke.punchline);
});

bot.on("message", (ctx) => {
  ctx.memory.count = (ctx.memory.count || 0) + 1;
  ctx.reply("You said: " + ctx.text + " (message #" + ctx.memory.count + ")");
});
`;
function configOf(b) {
    return {
        name: b.name, about: b.about, description: b.description, avatar: b.avatar,
        runtime: b.runtime, commands: b.commands, flow: b.flow, code: b.code, webhookUrl: b.webhookUrl,
    };
}
/** {{user.name}}, {{weather.data.temp}}… — missing paths become ''. */
function fill(template, vars) {
    return template.replace(/\{\{\s*([A-Za-z0-9_.\[\]]+)\s*\}\}/g, (_, p) => {
        let cur = vars;
        for (const part of p.replace(/\[(\d+)\]/g, '.$1').split('.')) {
            if (cur == null)
                return '';
            cur = cur[part];
        }
        if (cur == null)
            return '';
        return typeof cur === 'object' ? JSON.stringify(cur) : String(cur);
    });
}
/** One request on behalf of a bot. Never to a private address; no redirects followed to one. */
async function botFetch(raw, init) {
    let current = raw;
    let method = (init.method || 'GET').toUpperCase();
    let body = init.body;
    for (let hop = 0; hop <= 3; hop++) {
        const url = new URL(current);
        if (url.protocol !== 'https:' && url.protocol !== 'http:')
            throw new Error('Only http and https addresses are allowed');
        if (url.port && url.port !== '80' && url.port !== '443')
            throw new Error('Only ports 80 and 443 are allowed');
        if (url.username || url.password)
            throw new Error('Credentials in the address are not allowed');
        const addrs = net_1.default.isIP(url.hostname)
            ? [url.hostname]
            : (await dns_1.default.promises.lookup(url.hostname, { all: true })).map((r) => r.address);
        if (!addrs.length || addrs.some(watch_resolve_1.isPrivateAddress))
            throw new Error('That address is not reachable from bots');
        const address = addrs.find((a) => net_1.default.isIPv4(a)) || addrs[0];
        const r = await new Promise((resolve, reject) => {
            const mod = url.protocol === 'https:' ? https_1.default : http_1.default;
            const headers = {
                'User-Agent': 'AllineBot/1.0 (+https://developer.allinechat.com/docs/bots)',
                Accept: 'application/json, text/plain;q=0.9, */*;q=0.5',
                ...(init.headers || {}),
            };
            if (body != null && body !== '' && !Object.keys(headers).some((k) => k.toLowerCase() === 'content-type')) {
                headers['Content-Type'] = /^\s*[[{]/.test(body) ? 'application/json' : 'text/plain';
            }
            const req = mod.request({
                protocol: url.protocol, hostname: url.hostname,
                port: url.port || (url.protocol === 'https:' ? 443 : 80),
                path: url.pathname + url.search, method,
                servername: net_1.default.isIP(url.hostname) ? undefined : url.hostname,
                lookup: (0, watch_resolve_1.pinnedLookup)(address), headers, timeout: FETCH_TIMEOUT_MS,
            }, (res) => {
                const status = res.statusCode || 0;
                const type = String(res.headers['content-type'] || '');
                const location = typeof res.headers.location === 'string' ? res.headers.location : undefined;
                let size = 0;
                const chunks = [];
                res.on('data', (c) => {
                    size += c.length;
                    if (size > FETCH_MAX_BYTES) {
                        req.destroy(new Error('Response is larger than 512 KB'));
                        return;
                    }
                    chunks.push(c);
                });
                res.on('end', () => resolve({ status, type, location, body: Buffer.concat(chunks).toString('utf8') }));
                res.on('error', reject);
            });
            req.on('timeout', () => req.destroy(new Error('The request took longer than 6 seconds')));
            req.on('error', reject);
            if (body != null && body !== '' && method !== 'GET' && method !== 'HEAD')
                req.write(body);
            req.end();
        });
        if (r.status >= 300 && r.status < 400 && r.location) {
            current = new URL(r.location, url).href;
            if (r.status === 303 || ((r.status === 301 || r.status === 302) && method === 'POST')) {
                method = 'GET';
                body = undefined;
            }
            continue;
        }
        return { status: r.status, body: r.body, type: r.type };
    }
    throw new Error('Too many redirects');
}
// ─── QuickJS (loaded once, lazily) ──────────────────────────────────────────
// A fresh engine instance for every event (~6 ms). Bots never share a heap, and
// an engine that aborts (QuickJS can, tearing down after an out-of-memory
// inside a promise job) takes nothing else with it: it is simply dropped.
let quickjsLib = null;
async function quickjs() {
    // eslint-disable-next-line @typescript-eslint/no-var-requires
    if (!quickjsLib)
        quickjsLib = require('quickjs-emscripten');
    return { Q: await quickjsLib.newQuickJSWASMModule(), mod: quickjsLib };
}
/** The guest-side half of the JS bot API, evaluated before the developer's code. */
const PRELUDE = `
"use strict";
const __h = { start: null, commands: Object.create(null), message: null };
const bot = Object.freeze({
  start(fn) { if (typeof fn === "function") __h.start = fn; },
  command(name, fn) {
    if (typeof fn !== "function") return;
    __h.commands[String(name).replace(/^\\//, "").toLowerCase()] = fn;
  },
  on(event, fn) { if (event === "message" && typeof fn === "function") __h.message = fn; },
});
globalThis.bot = bot;
globalThis.console = Object.freeze({
  log: (...a) => __log(a.map((x) => typeof x === "string" ? x : JSON.stringify(x)).join(" ")),
  error: (...a) => __log("error: " + a.map((x) => typeof x === "string" ? x : JSON.stringify(x)).join(" ")),
});
globalThis.fetch = function (url, init) {
  const o = init || {};
  const req = JSON.stringify({ method: o.method || "GET", headers: o.headers || {},
    body: o.body == null ? "" : (typeof o.body === "string" ? o.body : JSON.stringify(o.body)) });
  return __fetch(String(url), req).then((raw) => {
    const r = JSON.parse(raw);
    if (r.error) throw new Error(r.error);
    return { ok: r.status >= 200 && r.status < 300, status: r.status,
      headers: { get: (k) => String(k).toLowerCase() === "content-type" ? r.type : null },
      text: () => Promise.resolve(r.body), json: () => Promise.resolve(JSON.parse(r.body)) };
  });
};
globalThis.__dispatch = function (raw) {
  const ev = JSON.parse(raw);
  const ctx = {
    user: Object.freeze(ev.user), text: ev.text, command: ev.command, args: ev.args, memory: ev.memory || {},
    reply(text, opts) {
      const o = opts || {};
      __reply(JSON.stringify({ text: text == null ? "" : String(text), buttons: o.buttons || [], image: o.image || null }));
    },
  };
  let fn = null;
  if (ev.type === "start") fn = __h.start || __h.commands["start"];
  else if (ev.type === "command") fn = __h.commands[ev.command];
  if (!fn) fn = __h.message;
  // Completion is reported through __done, so the host never holds a handle
  // to a guest promise (a held handle at teardown aborts the engine).
  if (!fn) { __done(JSON.stringify({ handled: false, memory: ctx.memory })); return; }
  Promise.resolve().then(() => fn(ctx)).then(
    () => __done(JSON.stringify({ handled: true, memory: ctx.memory })),
    (e) => __done(JSON.stringify({
      error: (e && e.name ? e.name + ": " + e.message : String(e)) + (e && e.stack ? "\\n" + e.stack : ""),
      memory: ctx.memory })));
};
`;
function createBots(deps) {
    const FILE = path_1.default.join(deps.dataDir, 'bots.json');
    const STATE_FILE = path_1.default.join(deps.dataDir, 'bot-state.json');
    // ── store: cached by mtime, re-read before every write ──
    let cache = [];
    let cacheMtime = -1;
    function all() {
        let m = 0;
        try {
            m = fs_1.default.statSync(FILE).mtimeMs;
        }
        catch {
            m = 0;
        }
        if (m !== cacheMtime) {
            const j = deps.readJsonOrBackup(FILE, { bots: [] });
            cache = Array.isArray(j.bots) ? j.bots : [];
            cacheMtime = m;
            syncAccounts();
        }
        return cache;
    }
    function update(fn) {
        cacheMtime = -1;
        const bots = all();
        const out = fn(bots);
        deps.writeJsonAtomic(FILE, { bots });
        cacheMtime = -1;
        all();
        return out;
    }
    const byId = (id) => all().find((b) => b.id === id) || null;
    const byUsername = (lc) => all().find((b) => b.username === lc) || null;
    /** The account shows the approved profile once there is one, else the draft. */
    function syncAccounts() {
        let dirty = false;
        for (const b of cache) {
            const u = deps.users.get(b.username);
            if (!u)
                continue;
            const p = b.live || b;
            const want = { name: p.name || b.username, avatar: p.avatar || null, bio: p.about || '' };
            if (u.name !== want.name || (u.avatar || null) !== want.avatar || (u.bio || '') !== want.bio) {
                u.name = want.name;
                u.avatar = want.avatar;
                u.bio = want.bio;
                dirty = true;
            }
        }
        if (dirty)
            deps.saveUsers();
    }
    const state = deps.readJsonOrBackup(STATE_FILE, {});
    let stateDirty = false;
    const flushState = () => {
        if (!stateDirty)
            return;
        stateDirty = false;
        try {
            deps.writeJsonAtomic(STATE_FILE, state);
        }
        catch (e) {
            console.error('[bots] state write failed', e);
        }
    };
    setInterval(flushState, 5000).unref();
    // Restarts exit through process.exit (platform.ts): keep the last few
    // seconds of bots' memory too. Synchronous, as 'exit' requires.
    process.on('exit', flushState);
    function stateOf(id) {
        const s = state[id] || (state[id] = { memory: {}, log: [], day: '', events: 0 });
        const day = nowIso().slice(0, 10);
        if (s.day !== day) {
            s.day = day;
            s.events = 0;
        }
        return s;
    }
    function log(id, kind, text) {
        const s = stateOf(id);
        s.log.push({ at: nowIso(), kind, text: text.slice(0, 500) });
        if (s.log.length > LOG_KEEP)
            s.log.splice(0, s.log.length - LOG_KEEP);
        stateDirty = true;
    }
    /**
     * Apply bots-official.ts to @alline_bot once per version: its code, commands
     * and profile, approved as the live version. Its avatar and owner are kept.
     * Only an existing account is touched — the bot is created in Alline
     * Developer like any other.
     */
    function seedOfficial() {
        const bot = byUsername(bots_official_1.OFFICIAL_BOT.username);
        if (!bot || bot.officialVersion === bots_official_1.OFFICIAL_BOT.version)
            return;
        update((bots) => {
            const t = bots.find((x) => x.id === bot.id);
            const at = nowIso();
            t.name = bots_official_1.OFFICIAL_BOT.name;
            t.about = bots_official_1.OFFICIAL_BOT.about;
            t.description = bots_official_1.OFFICIAL_BOT.description;
            t.runtime = 'js';
            t.code = bots_official_1.OFFICIAL_BOT.code;
            t.commands = cleanCommands(bots_official_1.OFFICIAL_BOT.commands);
            t.flow = cleanFlow(t.flow, t.commands);
            t.official = true;
            t.officialVersion = bots_official_1.OFFICIAL_BOT.version;
            t.status = 'approved';
            t.statusNote = '';
            t.reviewedAt = at;
            t.updatedAt = at;
            t.live = { ...configOf(t), approvedAt: at };
        });
        const u = deps.users.get(bots_official_1.OFFICIAL_BOT.username);
        if (u && !u.officialBot) {
            u.officialBot = true;
            deps.saveUsers();
        }
        syncAccounts();
        console.log('[bots] @' + bots_official_1.OFFICIAL_BOT.username + ' updated to official version ' + bots_official_1.OFFICIAL_BOT.version);
    }
    try {
        seedOfficial();
    }
    catch (e) {
        console.error('[bots] official bot seed failed', e);
    }
    const perUser = new Map();
    function allowEvent(key) {
        const now = Date.now();
        const list = (perUser.get(key) || []).filter((t) => now - t < 60_000);
        if (list.length >= PER_USER_PER_MIN) {
            perUser.set(key, list);
            return false;
        }
        list.push(now);
        perUser.set(key, list);
        if (perUser.size > 20000)
            perUser.clear();
        return true;
    }
    function limitsFor(owner) {
        const plan = String(deps.devPlanOf(owner) || '');
        return LIMITS[plan] || LIMITS.free;
    }
    const limitsOf = (b) => (b.official ? LIMITS.max : limitsFor(b.owner));
    // ── who may talk to which version ──
    /** The version `viewerLc` talks to, or null when they may not use the bot. */
    function versionFor(bot, viewerLc) {
        if (viewerLc === bot.owner)
            return bot; // the developer tests the draft
        if (bot.live)
            return bot.live; // everyone else: what was approved
        return null;
    }
    const isAvailableTo = (bot, viewerLc) => !!versionFor(bot, viewerLc);
    /** Talking to bots is a btw beta; a bot's own developer is always in. */
    const inBeta = (bot, viewerLc) => viewerLc === bot.owner || !deps.inBotsBeta || deps.inBotsBeta(viewerLc);
    // ── running an event ──
    function parse(text) {
        const m = /^\/([a-z0-9_]{1,32})(?:@\S+)?(?:\s+([\s\S]*))?$/i.exec(text.trim());
        if (!m)
            return { type: 'message', command: '', args: '' };
        const command = m[1].toLowerCase();
        return { type: command === 'start' ? 'start' : 'command', command, args: (m[2] || '').trim() };
    }
    async function runFlow(bot, cfg, ev, send) {
        const lim = limitsOf(bot);
        let steps = [];
        if (ev.type === 'start')
            steps = cfg.flow.start;
        else if (ev.type === 'command')
            steps = (cfg.flow.commands.find((c) => c.command === ev.command) || { steps: [] }).steps;
        if (!steps.length)
            steps = cfg.flow.fallback;
        if (!steps.length && ev.type === 'command') {
            send({ text: "I don't know /" + ev.command + ' yet.', buttons: [], image: null });
            return;
        }
        const vars = { user: ev.user, text: ev.text, command: ev.command, args: ev.args };
        let fetches = 0;
        for (const step of steps.slice(0, lim.steps)) {
            if (step.type === 'message') {
                send({
                    text: fill(step.text, vars).slice(0, MAX_TEXT),
                    buttons: (step.buttons || []).map((b) => ({ label: fill(b.label, vars).slice(0, 40), command: b.command })),
                    image: step.image || null,
                });
            }
            else if (step.type === 'api') {
                if (++fetches > lim.fetches)
                    throw new Error('This plan allows ' + lim.fetches + ' API calls per message');
                const headers = {};
                for (const h of step.headers || [])
                    headers[h.key] = fill(h.value, vars);
                try {
                    const r = await botFetch(fill(step.url, vars), { method: step.method, headers, body: step.body ? fill(step.body, vars) : undefined });
                    let data = r.body;
                    try {
                        data = JSON.parse(r.body);
                    }
                    catch { /* plain text stays text */ }
                    vars[step.saveAs] = { ok: r.status >= 200 && r.status < 300, status: r.status, data };
                }
                catch (e) {
                    vars[step.saveAs] = { ok: false, status: 0, data: null, error: String(e?.message || e) };
                    log(bot.id, 'error', 'API call ' + step.saveAs + ': ' + String(e?.message || e));
                }
            }
        }
    }
    async function runJs(bot, cfg, ev, memKey, send) {
        const lim = limitsOf(bot);
        const { Q, mod } = await quickjs();
        const rt = Q.newRuntime();
        rt.setMemoryLimit(lim.memMb * 1024 * 1024);
        rt.setMaxStackSize(512 * 1024);
        const vm = rt.newContext();
        const started = Date.now();
        let cpuUsed = 0;
        let fetches = 0;
        const pending = new Set();
        const deferreds = [];
        const failed = null;
        let settled = false;
        let outcome = '';
        // Every slice of guest execution gets what is left of the CPU budget.
        const runGuest = (fn) => {
            const t0 = Date.now();
            rt.setInterruptHandler(mod.shouldInterruptAfterDeadline(t0 + Math.max(1, lim.cpuMs - cpuUsed)));
            try {
                return fn();
            }
            finally {
                cpuUsed += Date.now() - t0;
            }
        };
        try {
            const fReply = vm.newFunction('__reply', (h) => {
                try {
                    const o = JSON.parse(vm.getString(h));
                    send({ text: str(o.text, MAX_TEXT), buttons: cleanButtons(o.buttons), image: cleanImage(o.image) });
                }
                catch { /* malformed: ignore */ }
            });
            const fLog = vm.newFunction('__log', (h) => { log(bot.id, 'log', vm.getString(h)); });
            const fDone = vm.newFunction('__done', (h) => { if (!settled) {
                settled = true;
                outcome = vm.getString(h);
            } });
            const fFetch = vm.newFunction('__fetch', (uh, ih) => {
                const url = vm.getString(uh);
                let init = {};
                try {
                    init = JSON.parse(vm.getString(ih));
                }
                catch { /* defaults */ }
                const d = vm.newPromise();
                deferreds.push(d);
                const settle = (payload) => {
                    if (!d.alive)
                        return;
                    const s = vm.newString(JSON.stringify(payload));
                    d.resolve(s);
                    s.dispose();
                };
                if (++fetches > lim.fetches) {
                    settle({ error: 'This plan allows ' + lim.fetches + ' fetch() calls per message' });
                }
                else {
                    const headers = {};
                    if (init.headers && typeof init.headers === 'object') {
                        for (const [k, v] of Object.entries(init.headers))
                            if (/^[A-Za-z0-9-]{1,80}$/.test(k))
                                headers[k] = String(v).slice(0, 1000);
                    }
                    const p = botFetch(url, { method: String(init.method || 'GET'), headers, body: typeof init.body === 'string' && init.body ? init.body : undefined })
                        .then((r) => settle(r), (e) => settle({ error: String(e?.message || e) }))
                        .finally(() => { pending.delete(p); });
                    pending.add(p);
                }
                return d.handle;
            });
            vm.setProp(vm.global, '__reply', fReply);
            vm.setProp(vm.global, '__log', fLog);
            vm.setProp(vm.global, '__fetch', fFetch);
            vm.setProp(vm.global, '__done', fDone);
            fReply.dispose();
            fLog.dispose();
            fFetch.dispose();
            fDone.dispose();
            const pre = runGuest(() => vm.evalCode(PRELUDE, 'prelude.js'));
            if (pre.error) {
                const e = vm.dump(pre.error);
                pre.error.dispose();
                throw new Error('prelude: ' + JSON.stringify(e));
            }
            pre.value.dispose();
            const code = runGuest(() => vm.evalCode(cfg.code, 'bot.js'));
            if (code.error) {
                const e = vm.dump(code.error);
                code.error.dispose();
                throw new Error(typeof e === 'object' && e ? (e.name || 'Error') + ': ' + e.message : String(e));
            }
            code.value.dispose();
            const memory = stateOf(bot.id).memory[memKey] || {};
            const evJson = vm.newString(JSON.stringify({ ...ev, memory }));
            const dispatch = vm.getProp(vm.global, '__dispatch');
            const res = runGuest(() => vm.callFunction(dispatch, vm.undefined, evJson));
            dispatch.dispose();
            evJson.dispose();
            if (res.error) {
                const e = vm.dump(res.error);
                res.error.dispose();
                throw new Error(JSON.stringify(e));
            }
            res.value.dispose();
            while (!settled) {
                const jobs = runGuest(() => rt.executePendingJobs());
                if (jobs.error) {
                    const e = vm.dump(jobs.error);
                    jobs.error.dispose();
                    throw new Error(e && e.message ? e.message : JSON.stringify(e));
                }
                await new Promise((r) => setImmediate(r));
                if (settled)
                    break;
                if (cpuUsed >= lim.cpuMs)
                    throw new Error('Ran out of CPU time (' + lim.cpuMs + ' ms on this plan)');
                if (Date.now() - started > WALL_MS)
                    throw new Error('Took longer than 10 seconds');
                if (pending.size) {
                    await Promise.race([...pending, new Promise((r) => setTimeout(r, 50))]);
                }
                else if (!rt.hasPendingJob()) {
                    // Nothing left to run and nothing in flight: the handler never resolved.
                    await new Promise((r) => setTimeout(r, 5));
                    if (!rt.hasPendingJob() && !pending.size && !settled)
                        throw new Error('The handler never finished (an await that never resolves?)');
                }
            }
            if (failed)
                throw new Error(failed);
            try {
                const o = JSON.parse(outcome);
                if (o.error)
                    throw new Error(o.error);
                const mem = JSON.stringify(o.memory || {});
                if (mem.length <= MEMORY_MAX_BYTES) {
                    stateOf(bot.id).memory[memKey] = JSON.parse(mem);
                    stateDirty = true;
                }
                else {
                    log(bot.id, 'error', 'ctx.memory is larger than 16 KB; it was not saved');
                }
            }
            catch (e) {
                if (e && e.message && !/JSON/.test(e.message))
                    throw e;
            }
        }
        finally {
            for (const d of deferreds) {
                try {
                    if (d.alive)
                        d.dispose();
                }
                catch { /* gone */ }
            }
            // This instance is never reused, so a failed teardown (an aborted
            // engine) is harmless: the whole instance is garbage once we return.
            try {
                vm.dispose();
                rt.dispose();
            }
            catch { /* aborted engine: dropped */ }
        }
    }
    async function runWebhook(bot, cfg, ev, send) {
        if (!cfg.webhookUrl)
            throw new Error('No webhook address is set');
        const body = JSON.stringify({
            bot: bot.username, type: ev.type, user: ev.user, text: ev.text,
            command: ev.command ? '/' + ev.command : '', args: ev.args, timestamp: nowIso(),
        });
        const sig = crypto_1.default.createHmac('sha256', bot.webhookSecret || '').update(body).digest('hex');
        const r = await botFetch(cfg.webhookUrl, {
            method: 'POST', body,
            headers: { 'Content-Type': 'application/json', 'X-Alline-Signature': 'sha256=' + sig },
        });
        if (r.status < 200 || r.status >= 300)
            throw new Error('Your server answered ' + r.status);
        // Optional inline answer: { reply: {...} } or { replies: [{...}] }.
        let j = null;
        try {
            j = r.body ? JSON.parse(r.body) : null;
        }
        catch {
            return;
        }
        const list = j && Array.isArray(j.replies) ? j.replies : j && j.reply ? [j.reply] : [];
        for (const o of list)
            send({ text: str(o?.text, MAX_TEXT), buttons: cleanButtons(o?.buttons), image: cleanImage(o?.image) });
    }
    /**
     * Run one event for a bot. `simulate` runs the developer's draft for the
     * builder's preview: replies are returned, nothing is delivered.
     */
    async function run(bot, cfg, ev, memKey, deliver) {
        const lim = limitsOf(bot);
        const s = stateOf(bot.id);
        if (s.events >= lim.eventsPerDay) {
            log(bot.id, 'error', 'Daily limit of ' + lim.eventsPerDay + ' messages reached');
            return { replies: 0, error: 'This bot reached its daily limit. Try again tomorrow.' };
        }
        s.events++;
        stateDirty = true;
        let replies = 0;
        const send = (o) => {
            if (replies >= MAX_REPLIES)
                return;
            if (!o.text.trim() && !o.image)
                return;
            replies++;
            deliver(o);
        };
        log(bot.id, 'in', (ev.user.username ? '@' + ev.user.username + ': ' : '') + ev.text);
        try {
            if (cfg.runtime === 'js')
                await runJs(bot, cfg, ev, memKey, send);
            else if (cfg.runtime === 'webhook')
                await runWebhook(bot, cfg, ev, send);
            else
                await runFlow(bot, cfg, ev, send);
            if (replies)
                log(bot.id, 'out', replies + (replies === 1 ? ' reply' : ' replies'));
            return { replies };
        }
        catch (e) {
            const msg = String(e?.message || e).slice(0, 400);
            log(bot.id, 'error', msg);
            return { replies, error: msg };
        }
    }
    // ── a person wrote to a bot ──
    /**
     * Called by the 1:1 send path after a person's message to a bot was stored.
     * Returns at once; the bot answers in the background.
     */
    function onMessage(fromLc, botLc, text) {
        const bot = byUsername(botLc);
        if (!bot)
            return;
        const say = (t) => deps.deliver(botLc, fromLc, { text: t, buttons: [], image: null });
        const cfg = versionFor(bot, fromLc);
        if (!cfg) {
            say(bot.status === 'in_review'
                ? "This bot is waiting for Alline to review it. Until then, only its developer can use it."
                : "This bot isn't available yet. Only its developer can use it until Alline approves it.");
            return;
        }
        const p = parse(text);
        if (p.type === 'command' && p.command === 'block') {
            deps.block(fromLc, botLc);
            return;
        }
        if (!inBeta(bot, fromLc)) {
            say("Bots are in beta 🧪 Join the Bots beta at btw.allinechat.com/betas/bots, then send /start again.");
            return;
        }
        if (p.type === 'command' && p.command === 'help') {
            const lines = ['/start — start the bot'].concat(cfg.commands.map((c) => '/' + c.command + (c.description ? ' — ' + c.description : '')), ['/block — stop this bot from messaging you']);
            say(lines.join('\n'));
            return;
        }
        if (!allowEvent(bot.id + ':' + fromLc))
            return;
        const u = deps.users.get(fromLc);
        const ev = { type: p.type, command: p.command, args: p.args, text: text.slice(0, MAX_TEXT), user: { username: fromLc, name: (u && u.name) || fromLc } };
        run(bot, cfg, ev, fromLc, (o) => {
            if (deps.hasBlocked(fromLc, botLc))
                return;
            deps.deliver(botLc, fromLc, o);
        }).then((r) => {
            if (r.error && fromLc === bot.owner)
                say('⚠️ ' + r.error);
            else if (r.error && !r.replies)
                say("Sorry, something went wrong. Please try again later.");
        });
    }
    // ── what the apps need to show a bot chat ──
    function infoFor(botLc, viewerLc) {
        const bot = byUsername(botLc);
        if (!bot)
            return null;
        const cfg = versionFor(bot, viewerLc);
        const shown = cfg || bot.live || bot;
        return {
            username: bot.username,
            name: shown.name || bot.username,
            avatar: shown.avatar || null,
            about: shown.about || '',
            description: shown.description || '',
            commands: [{ command: 'start', description: 'Start the bot' }]
                .concat(cfg ? cfg.commands : [])
                .concat([{ command: 'block', description: 'Block this bot' }]),
            available: !!cfg,
            /** False until this person joins the Bots beta on btw. */
            beta: inBeta(bot, viewerLc),
            testing: viewerLc === bot.owner && bot.status !== 'approved',
            encrypted: false,
        };
    }
    // ── routes ──
    function mine(req) { return String(req.auth?.username || '').toLowerCase(); }
    function ownBot(req, res) {
        const b = byId(String(req.params.id || ''));
        if (!b || b.owner !== mine(req)) {
            res.status(404).json({ error: 'Bot not found' });
            return null;
        }
        return b;
    }
    function view(b) {
        const s = state[b.id];
        return {
            id: b.id, username: b.username, status: b.status, statusNote: b.statusNote || '',
            ...configOf(b),
            live: b.live ? { approvedAt: b.live.approvedAt, name: b.live.name } : null,
            hasToken: !!b.tokenHash, webhookSecret: b.webhookSecret || '',
            createdAt: b.createdAt, updatedAt: b.updatedAt, submittedAt: b.submittedAt || null, reviewedAt: b.reviewedAt || null,
            eventsToday: s && s.day === nowIso().slice(0, 10) ? s.events : 0,
            limits: limitsOf(b),
        };
    }
    function applyPatch(b, body) {
        if (typeof body.name === 'string')
            b.name = str(body.name, 64).trim() || b.name;
        if (typeof body.about === 'string')
            b.about = str(body.about, 120).trim();
        if (typeof body.description === 'string')
            b.description = str(body.description, 600).trim();
        if (typeof body.avatar === 'string')
            b.avatar = /^(\/images\/|https:\/\/|)/.test(body.avatar) ? str(body.avatar, 600) : b.avatar;
        if (['flow', 'js', 'webhook'].includes(body.runtime))
            b.runtime = body.runtime;
        if (Array.isArray(body.commands))
            b.commands = cleanCommands(body.commands);
        if (body.flow && typeof body.flow === 'object')
            b.flow = cleanFlow(body.flow, b.commands);
        else if (Array.isArray(body.commands))
            b.flow = cleanFlow(b.flow, b.commands);
        if (typeof body.code === 'string')
            b.code = body.code.slice(0, MAX_CODE);
        if (typeof body.webhookUrl === 'string') {
            const w = body.webhookUrl.trim().slice(0, 600);
            if (w && !/^https:\/\//i.test(w))
                throw new Error('The webhook address must start with https://');
            b.webhookUrl = w;
        }
        // An edit to a rejected bot starts a new draft; an approved one keeps
        // serving its approved snapshot while the draft changes.
        if (b.status === 'rejected') {
            b.status = 'draft';
            b.statusNote = '';
        }
        b.updatedAt = nowIso();
    }
    /** Signed-in routes (Alline Developer + the apps). Mounted after the CSRF gate. */
    function registerAuthedRoutes(app) {
        const auth = deps.requireAuth;
        // ── Alline Developer ──
        app.get('/dev/v1/bots', auth, (req, res) => {
            res.json({ bots: all().filter((b) => b.owner === mine(req)).map(view) });
        });
        app.post('/dev/v1/bots', auth, async (req, res) => {
            const owner = mine(req);
            const username = str(req.body?.username, 40).trim().toLowerCase().replace(/^@/, '');
            const name = str(req.body?.name, 64).trim();
            if (!USERNAME_RE.test(username)) {
                return res.status(400).json({ error: 'A bot username is 5 to 32 letters, digits or _, starts with a letter and ends in "bot" (like weather_bot).' });
            }
            if (!name)
                return res.status(400).json({ error: 'Give your bot a name.' });
            if (deps.users.has(username))
                return res.status(409).json({ error: '@' + username + ' is taken. Try another username.' });
            if (all().filter((b) => b.owner === owner).length >= 20)
                return res.status(400).json({ error: 'You can have up to 20 bots.' });
            const at = nowIso();
            const bot = {
                ...emptyConfig(name), id: crypto_1.default.randomBytes(8).toString('hex'), username, owner,
                status: 'draft', webhookSecret: crypto_1.default.randomBytes(24).toString('base64url'), createdAt: at, updatedAt: at,
            };
            deps.users.set(username, {
                id: crypto_1.default.randomBytes(12).toString('hex'), username, name, nameChangedAt: null, usernameChangedAt: null,
                email: '', phoneNumber: '', avatar: null, bio: '', passwordHash: await deps.hashUnusablePassword(),
                isBot: true, botId: bot.id, botOwner: owner, createdAt: at,
            });
            deps.saveUsers();
            update((bots) => { bots.push(bot); });
            res.json({ bot: view(bot) });
        });
        app.get('/dev/v1/bots/:id', auth, (req, res) => {
            const b = ownBot(req, res);
            if (b)
                res.json({ bot: view(b) });
        });
        app.patch('/dev/v1/bots/:id', auth, (req, res) => {
            const b = ownBot(req, res);
            if (!b)
                return;
            try {
                const out = update((bots) => {
                    const t = bots.find((x) => x.id === b.id);
                    applyPatch(t, req.body || {});
                    return t;
                });
                syncAccounts();
                res.json({ bot: view(out) });
            }
            catch (e) {
                res.status(400).json({ error: String(e?.message || e) });
            }
        });
        app.delete('/dev/v1/bots/:id', auth, (req, res) => {
            const b = ownBot(req, res);
            if (!b)
                return;
            update((bots) => { const i = bots.findIndex((x) => x.id === b.id); if (i >= 0)
                bots.splice(i, 1); });
            const u = deps.users.get(b.username);
            if (u) {
                u.name = 'Deleted bot';
                u.avatar = null;
                u.bio = '';
                u.botDeleted = true;
                deps.saveUsers();
            }
            delete state[b.id];
            stateDirty = true;
            res.json({ ok: true });
        });
        // A new Bot API token. Shown once; only its hash is kept.
        app.post('/dev/v1/bots/:id/token', auth, (req, res) => {
            const b = ownBot(req, res);
            if (!b)
                return;
            const secret = crypto_1.default.randomBytes(24).toString('base64url');
            update((bots) => { const t = bots.find((x) => x.id === b.id); t.tokenHash = sha256(secret); t.updatedAt = nowIso(); });
            res.json({ token: b.id + ':' + secret });
        });
        app.post('/dev/v1/bots/:id/submit', auth, (req, res) => {
            const b = ownBot(req, res);
            if (!b)
                return;
            if (b.status === 'in_review')
                return res.status(400).json({ error: 'It is already in review.' });
            if (b.runtime === 'webhook' && !b.webhookUrl)
                return res.status(400).json({ error: 'Add your webhook address first.' });
            if (b.runtime === 'flow' && !b.flow.start.length)
                return res.status(400).json({ error: 'Add at least one step to "On start".' });
            const out = update((bots) => {
                const t = bots.find((x) => x.id === b.id);
                t.status = 'in_review';
                t.statusNote = '';
                t.submittedAt = nowIso();
                t.updatedAt = t.submittedAt;
                t.priority = ['pro', 'max'].includes(String(deps.devPlanOf(t.owner) || ''));
                return t;
            });
            if (deps.notifyReviewers)
                deps.notifyReviewers(out);
            res.json({ bot: view(out) });
        });
        app.post('/dev/v1/bots/:id/withdraw', auth, (req, res) => {
            const b = ownBot(req, res);
            if (!b)
                return;
            const out = update((bots) => {
                const t = bots.find((x) => x.id === b.id);
                if (t.status === 'in_review') {
                    t.status = 'draft';
                    t.updatedAt = nowIso();
                }
                return t;
            });
            res.json({ bot: view(out) });
        });
        app.get('/dev/v1/bots/:id/log', auth, (req, res) => {
            const b = ownBot(req, res);
            if (!b)
                return;
            res.json({ log: (state[b.id]?.log || []).slice().reverse() });
        });
        // The builder's live preview: runs the DRAFT, returns the replies, sends nothing.
        app.post('/dev/v1/bots/:id/simulate', auth, async (req, res) => {
            const b = ownBot(req, res);
            if (!b)
                return;
            const text = str(req.body?.text, MAX_TEXT).trim() || '/start';
            if (!allowEvent(b.id + ':simulate:' + b.owner))
                return res.status(429).json({ error: 'Slow down a little.' });
            const p = parse(text);
            if (p.type === 'command' && p.command === 'block') {
                return res.json({ replies: [], note: 'In a real chat, /block blocks the bot for that person.' });
            }
            const u = deps.users.get(b.owner);
            const replies = [];
            const ev = { type: p.type, command: p.command, args: p.args, text, user: { username: b.owner, name: (u && u.name) || b.owner } };
            const r = await run(b, b, ev, 'simulate:' + b.owner, (o) => replies.push(o));
            res.json({ replies, error: r.error || null });
        });
        // ── the apps ──
        app.get('/bots/info/:username', auth, (req, res) => {
            const info = infoFor(String(req.params.username || '').toLowerCase(), mine(req));
            if (!info)
                return res.status(404).json({ error: 'Not a bot' });
            res.json(info);
        });
    }
    /** The Bot API: its own token, no session. Mounted before the login wall. */
    function registerPublicRoutes(app) {
        // ── Bot API (developer's own server) ──
        function botAuth(req, res) {
            const h = String(req.headers.authorization || '');
            const m = /^Bot ([0-9a-f]{16}):([A-Za-z0-9_-]{20,64})$/.exec(h);
            const b = m ? byId(m[1]) : null;
            if (!b || !b.tokenHash || b.tokenHash.length !== 64 ||
                !crypto_1.default.timingSafeEqual(Buffer.from(b.tokenHash, 'hex'), Buffer.from(sha256(m[2]), 'hex'))) {
                res.status(401).json({ error: 'Invalid bot token', code: 'bad_token' });
                return null;
            }
            return b;
        }
        app.get('/bot/v1/me', (req, res) => {
            const b = botAuth(req, res);
            if (!b)
                return;
            res.json({ username: b.username, name: (b.live || b).name, status: b.status });
        });
        app.post('/bot/v1/sendMessage', (req, res) => {
            const b = botAuth(req, res);
            if (!b)
                return;
            const to = str(req.body?.to, 64).trim().toLowerCase().replace(/^@/, '');
            if (!to || !deps.users.has(to))
                return res.status(404).json({ error: 'No such person', code: 'no_user' });
            // Only people who started a chat with the bot, and never someone who blocked it.
            if (!deps.hasChat(to, b.username))
                return res.status(403).json({ error: 'That person has not started a chat with this bot', code: 'not_started' });
            if (deps.hasBlocked(to, b.username))
                return res.status(403).json({ error: 'That person blocked this bot', code: 'blocked' });
            if (!isAvailableTo(b, to))
                return res.status(403).json({ error: 'This bot is not approved yet; only its developer can receive messages', code: 'not_approved' });
            if (!inBeta(b, to))
                return res.status(403).json({ error: 'That person has not joined the Bots beta', code: 'not_in_beta' });
            if (!allowEvent(b.id + ':api:' + to))
                return res.status(429).json({ error: 'Too many messages to this person', code: 'rate_limited' });
            const o = { text: str(req.body?.text, MAX_TEXT), buttons: cleanButtons(req.body?.buttons), image: cleanImage(req.body?.image) };
            if (!o.text.trim() && !o.image)
                return res.status(400).json({ error: 'Send some text or an image', code: 'empty' });
            deps.deliver(b.username, to, o);
            log(b.id, 'out', 'API → @' + to);
            res.json({ ok: true });
        });
    }
    return {
        registerAuthedRoutes,
        registerPublicRoutes,
        onMessage,
        infoFor,
        isBot: (lc) => !!byUsername(lc),
        /** May `viewerLc` find this account in search? (unapproved bots: only their developer) */
        visibleTo: (lc, viewerLc) => {
            const b = byUsername(lc);
            return !b || isAvailableTo(b, viewerLc);
        },
        all,
    };
}
