"use strict";
// The edge guard, attacked from both sides.
//
//   npx tsc && node dist/guard.test.js
//
// Half of this file checks that each rule kills what it should. The other half
// matters more: it tries hard to get REAL users banned — a browser over plain
// HTTP, an Android WebView, an old APK with an expired token, a tab left open,
// a classroom behind one address — because a strict guard that eats its own
// users is worse than no guard at all.
var __importDefault = (this && this.__importDefault) || function (mod) {
    return (mod && mod.__esModule) ? mod : { "default": mod };
};
Object.defineProperty(exports, "__esModule", { value: true });
const fs_1 = __importDefault(require("fs"));
const os_1 = __importDefault(require("os"));
const path_1 = __importDefault(require("path"));
const guard_1 = require("./guard");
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
const section = (t) => console.log('\n' + t);
// ── Harness ─────────────────────────────────────────────────────────────────
let clock = Date.UTC(2026, 9, 4, 12, 0, 0);
const MIN = 60_000, HOUR = 60 * MIN, DAY = 24 * HOUR;
function fresh(verify) {
    const dir = fs_1.default.mkdtempSync(path_1.default.join(os_1.default.tmpdir(), 'guard-'));
    const g = (0, guard_1.createGuard)({
        file: path_1.default.join(dir, 'blocked.json'),
        clientIp: (req) => String(req.headers['cf-connecting-ip'] || ''),
        identify: (req) => req.headers['x-test-user'] || null,
        now: () => clock,
        verifyCrawler: verify || (async () => true),
    });
    return { g, dir };
}
function hit(g, o) {
    const headers = {
        'cf-connecting-ip': o.ip || '198.51.100.10',
        'user-agent': o.ua === undefined ? CHROME_UA(140) : o.ua,
        ...(o.headers || {}),
    };
    if (o.user)
        headers['x-test-user'] = o.user;
    const finish = [];
    const out = { status: 200, body: undefined, nexted: false, headers: {} };
    const res = {
        statusCode: 200,
        setHeader: (k, v) => { out.headers[k.toLowerCase()] = v; },
        status(c) { this.statusCode = c; out.status = c; return this; },
        type() { return this; },
        send(b) { out.body = b; return this; },
        json(b) { out.body = b; return this; },
        on(ev, fn) { if (ev === 'finish')
            finish.push(fn); },
    };
    const req = {
        path: o.path ?? '/', method: o.method || 'GET', headers,
        hostname: o.host || 'allinechat.com', socket: { remoteAddress: '127.0.0.1' },
    };
    g.middleware(req, res, () => {
        out.nexted = true;
        res.statusCode = o.status ?? 200;
        out.status = res.statusCode;
        for (const f of finish)
            f();
    });
    return out;
}
const CHROME_UA = (v) => `Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/${v}.0.0.0 Safari/537.36`;
const WEBVIEW_UA = 'Mozilla/5.0 (Linux; Android 14; SM-S928B Build/UP1A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.0.0 Mobile Safari/537.36';
const SAFARI_UA = 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_7 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Mobile/15E148 Safari/604.1';
const GOOGLEBOT_UA = 'Mozilla/5.0 (Linux; Android 6.0.1; Nexus 5X Build/MMB29P) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)';
/** What a real Chrome sends with a page over HTTPS. */
const NAV = {
    'sec-fetch-site': 'none', 'sec-fetch-mode': 'navigate', 'sec-fetch-dest': 'document',
    'accept': 'text/html,application/xhtml+xml', 'accept-language': 'en-US,en;q=0.9',
    'cf-visitor': '{"scheme":"https"}',
};
/** And with a subresource. */
const SUB = { 'sec-fetch-site': 'same-origin', 'sec-fetch-mode': 'no-cors', 'sec-fetch-dest': 'style',
    'accept-language': 'en-US', 'cf-visitor': '{"scheme":"https"}' };
const HTTPS = { 'cf-visitor': '{"scheme":"https"}' };
const banned = (h) => h.status === 403 && !h.nexted;
const tick = () => new Promise((r) => setImmediate(r));
const record = (g, ip) => g.blocked(ip);
/** A real browser opening one page and its assets. */
function browse(g, ip, page, ua = CHROME_UA(140)) {
    const r = hit(g, { ip, path: page, ua, headers: NAV });
    hit(g, { ip, path: '/styles.css', ua, headers: SUB });
    hit(g, { ip, path: '/fonts/inter-latin.woff2', ua, headers: SUB });
    hit(g, { ip, path: '/socket.io/', ua, headers: SUB });
    return r;
}
async function main() {
    console.log('\nEdge guard — strict rules, and the users they must never touch');
    // ── 1. Real people are never banned ───────────────────────────────────────
    section('1. real users');
    {
        const { g } = fresh();
        for (let i = 0; i < 25; i++)
            browse(g, '198.51.100.1', i % 2 ? '/welcome' : '/app');
        check('a Chrome user browsing 25 pages with their assets is never banned', !record(g, '198.51.100.1'));
        // Arm the forged-browser rule, then hammer the cases that LOOK forged.
        browse(g, '198.51.100.1', '/welcome');
        check('the forged-browser rule armed itself on a real browser request', g.status().armed);
        const http = hit(g, { ip: '198.51.100.2', path: '/welcome', ua: CHROME_UA(140),
            headers: { 'cf-visitor': '{"scheme":"http"}', 'accept-language': 'en' } });
        check('Chrome over plain HTTP (no Sec-Fetch by design) is not banned', !banned(http));
        const wv = hit(g, { ip: '198.51.100.3', path: '/join/abc123', ua: WEBVIEW_UA,
            headers: { ...HTTPS, 'accept-language': 'en' } });
        check('an in-app WebView opening an invite link is not banned', !banned(wv));
        const saf = hit(g, { ip: '198.51.100.4', path: '/welcome', ua: SAFARI_UA,
            headers: { ...HTTPS, 'accept-language': 'hy-AM' } });
        check('an older Safari without Sec-Fetch is not judged by the Chrome rule', !banned(saf));
        // An old APK in the wild: okhttp agent, no token yet, signing up.
        for (let i = 0; i < 20; i++)
            hit(g, { ip: '198.51.100.5', path: '/api/username-free/pash' + i, ua: 'okhttp/4.12.0' });
        hit(g, { ip: '198.51.100.5', path: '/login', method: 'POST', ua: 'okhttp/4.12.0', status: 200 });
        check('an old APK (okhttp agent) signing up and logging in is not banned', !record(g, '198.51.100.5'));
        // The same old APK with an expired token, retrying for half an hour.
        for (let i = 0; i < 90; i++) {
            clock += 20_000;
            hit(g, { ip: '198.51.100.6', path: '/chats', ua: 'okhttp/4.12.0', status: 401 });
        }
        check('an app retrying with an expired token for 30 min is not banned', !record(g, '198.51.100.6'));
        // A browser tab left open on an expired session.
        for (let i = 0; i < 70; i++) {
            clock += 30_000;
            hit(g, { ip: '198.51.100.7', path: '/me/settings', status: 401,
                headers: { 'sec-fetch-mode': 'cors', 'sec-fetch-site': 'same-origin', 'accept-language': 'en', ...HTTPS } });
        }
        check('a tab polling with an expired session for 35 min is not banned', !record(g, '198.51.100.7'));
        // Expired signed image links on a busy page.
        for (let i = 0; i < 40; i++)
            hit(g, { ip: '198.51.100.8', path: `/images/${i}.jpg`, status: 403, headers: SUB });
        check('40 expired image links (403) are not a sweep', !record(g, '198.51.100.8'));
        // A classroom: one address, thirty people opening the app at once.
        for (let k = 0; k < 30; k++)
            for (let i = 0; i < 40; i++)
                hit(g, { ip: '198.51.100.9', path: `/asset${i}.js`, headers: SUB });
        check('30 people behind one NAT loading the app (1200 requests) is not a flood', !record(g, '198.51.100.9'));
        // Signed-in users are judged only by tripwires and the sweep.
        for (let i = 0; i < 30; i++)
            hit(g, { ip: '198.51.100.11', path: '/welcome', ua: 'curl/8.18.0', user: 'pash' });
        check('a signed-in request is never judged by its agent string', !record(g, '198.51.100.11'));
        // Our own apps, unauthenticated, on their own endpoints.
        for (const ua of ['AllineChat/3.1 (Android)', 'AllineChat-Windows/0.1', 'AllineChat/1 CFNetwork/3826 Darwin/25.0.0']) {
            hit(g, { ip: '198.51.100.12', path: '/api/username-free/someone', ua });
            hit(g, { ip: '198.51.100.12', path: '/login', method: 'POST', ua, status: 200 });
        }
        check('Android, Windows and iOS clients on their own endpoints are not banned', !record(g, '198.51.100.12'));
    }
    // ── 2. Tripwires, and what a ban records ──────────────────────────────────
    section('2. tripwires and forensics');
    {
        const { g, dir } = fresh();
        hit(g, { ip: '203.0.113.1', path: '/welcome', headers: NAV });
        hit(g, { ip: '203.0.113.1', path: '/pricing', headers: NAV });
        const h = hit(g, { ip: '203.0.113.1', path: '/.env', headers: { ...NAV, 'cf-ipcountry': 'NL' } });
        const r = record(g, '203.0.113.1');
        check('/.env bans on the first request', banned(h) && !!r);
        check('the ban has a well-formed reference code', !!r && /^AIS-[0-9A-HJKMNP-TV-Z]{6}$/.test(r.code || ''), r?.code);
        check('the rule is recorded', r?.rule === 'tripwire', r?.rule);
        check('a tripwire is critical: a day on the first strike', !!r && r.until - clock === DAY, r ? String((r.until - clock) / HOUR) + 'h' : '');
        check('the explanation names what was asked for', !!r && /\/\.env/.test(r.explain || ''));
        check('the trail holds the requests before it', !!r && (r.trail || []).map((t) => t.path).join(',') === '/welcome,/pricing,/.env', (r?.trail || []).map((t) => t.path).join(','));
        check('the country is recorded', r?.country === 'NL', String(r?.country));
        const again = hit(g, { ip: '203.0.113.1', path: '/welcome', headers: { accept: 'application/json' } });
        check('every later request is refused with the code', banned(again) && again.body?.code === r?.code);
        check('...and nothing about the rule leaks to the client', !JSON.stringify(again.body).match(/tripwire|\.env|probe/i), JSON.stringify(again.body));
        const page = hit(g, { ip: '203.0.113.1', path: '/welcome', headers: NAV });
        check('a browser gets the blocked page carrying the code', typeof page.body === 'string' && page.body.includes(r?.code || '?') && /Access blocked/.test(page.body));
        check('...which also says nothing about the rule', !/tripwire|\.env|probe/i.test(page.body));
        check('the X-AIS-Ref header carries the code', again.headers['x-ais-ref'] === r?.code);
        const log = fs_1.default.readFileSync(path_1.default.join(dir, 'ais-bans.jsonl'), 'utf8');
        check('the ban is in the append-only log, so the code outlives the ban', log.includes(r?.code || '?'));
        const signed = hit(g, { ip: '203.0.113.2', path: '/wp-admin/install.php', user: 'mallory' });
        const rs = record(g, '203.0.113.2');
        check('a signed-in account asking for /wp-admin is banned too', banned(signed));
        check('...and the ban names the account', rs?.user === 'mallory', String(rs?.user));
        for (const p of ['/sendgrid.env', '/.git/config', '/rootkey.csv', '/secrets.json', '/.aws/credentials',
            '/xmlrpc.php', '/phpinfo/', '/.docker/config.json', '/a/../../etc/passwd']) {
            const ip = '203.0.113.' + (10 + p.length);
            hit(g, { ip, path: p });
            check(`tripwire: ${p}`, !!record(g, ip));
        }
        hit(g, { ip: '127.0.0.1', path: '/.env' });
        hit(g, { ip: '10.0.0.5', path: '/.env' });
        check('a proxy hop is never banned, whatever it forwards', !record(g, '127.0.0.1') && !record(g, '10.0.0.5'));
    }
    // ── 3. Escalation ─────────────────────────────────────────────────────────
    section('3. repeat offenders escalate');
    {
        const { g } = fresh();
        hit(g, { ip: '203.0.113.50', path: '/.env' });
        const first = record(g, '203.0.113.50');
        clock = first.until + 1000; // the ban runs out…
        check('an expired ban lets the address back in', !banned(hit(g, { ip: '203.0.113.50', path: '/welcome', headers: NAV })));
        hit(g, { ip: '203.0.113.50', path: '/.git/HEAD' }); // …and it tries again
        const second = record(g, '203.0.113.50');
        check('the second strike is a week, not another day', second.strikes === 2 && second.until - clock === 7 * DAY, `strike ${second.strikes}, ${(second.until - clock) / DAY}d`);
        check('a new strike gets a new code', second.code !== first.code);
        g.unban('203.0.113.50');
        hit(g, { ip: '203.0.113.50', path: '/.env' });
        check('a manual release forgives the strikes too', record(g, '203.0.113.50')?.strikes === 1);
    }
    // ── 4. Agents ─────────────────────────────────────────────────────────────
    section('4. agents');
    {
        const { g } = fresh();
        browse(g, '198.51.100.1', '/welcome'); // arm
        const cases = [
            ['zgrab', 'Mozilla/5.0 zgrab/0.x', '/', 'scanner-agent'],
            ['Censys', 'Mozilla/5.0 (compatible; CensysInspect/1.1; +https://about.censys.io/)', '/', 'scanner-agent'],
            ['Palo Alto', 'Hello from Palo Alto Networks, find out more about our scans', '/', 'scanner-agent'],
            ['CVE PoC', 'cve-2026-87902-poc/1.0', '/', 'scanner-agent'],
            ['Bytespider', 'Mozilla/5.0 (Linux; Android 5.0) AppleWebKit/537.36 (KHTML, like Gecko) Mobile Safari/537.36 (compatible; Bytespider; spider-feedback@bytedance.com)', '/welcome', 'harvester-agent'],
            ['Ahrefs', 'Mozilla/5.0 (compatible; AhrefsBot/7.0; +http://ahrefs.com/robot/)', '/', 'harvester-agent'],
            ['curl on a page', 'curl/8.18.0', '/welcome', 'library-client'],
            ['python on a page', 'python-requests/2.32', '/app', 'library-client'],
            ['headless Chrome', CHROME_UA(140).replace('Chrome/', 'HeadlessChrome/'), '/login', 'library-client'],
            ['no agent at all', '', '/welcome', 'library-client'],
            ['bare Mozilla', 'Mozilla/5.0', '/app', 'library-client'],
            ['fake app on a page', 'AllineChat/3.1 (Android)', '/welcome', 'forged-browser'],
        ];
        let n = 60;
        for (const [name, ua, p, rule] of cases) {
            const ip = '203.0.113.' + n++;
            hit(g, { ip, path: p, ua, headers: HTTPS });
            check(`${name} → ${rule}`, record(g, ip)?.rule === rule, String(record(g, ip)?.rule));
        }
        const api = hit(g, { ip: '203.0.113.90', path: '/api/username-free/x', ua: 'curl/8.18.0' });
        check('curl on an API endpoint is left to the other rules, not banned for its agent', !banned(api));
    }
    // ── 5. Forged browsers ────────────────────────────────────────────────────
    section('5. forged browsers');
    {
        const { g } = fresh();
        const early = hit(g, { ip: '203.0.113.100', path: '/welcome', ua: CHROME_UA(136), headers: HTTPS });
        check('before any proof the headers arrive, a "forged" Chrome is NOT banned (rule dormant)', !banned(early));
        browse(g, '198.51.100.1', '/welcome');
        const forged = hit(g, { ip: '203.0.113.101', path: '/welcome', ua: CHROME_UA(136), headers: { ...HTTPS, 'accept-language': 'en' } });
        check('after arming: Chrome 136 with no Sec-Fetch headers is banned', banned(forged));
        check('...as forged-browser', record(g, '203.0.113.101')?.rule === 'forged-browser');
        const s24 = hit(g, { ip: '203.0.113.102', path: '/sitemaps/sitemap.xml',
            ua: 'Mozilla/5.0 (Linux; Android 14; SM-S928B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/136.0.0.0 Mobile Safari/537.36', headers: HTTPS });
        check('the fake "Galaxy S24 Ultra" from the logs is banned on its first request', banned(s24));
        const ff = hit(g, { ip: '203.0.113.103', path: '/', ua: 'Mozilla/5.0 (X11; Linux x86_64; rv:134.0) Gecko/20100101 Firefox/134.0', headers: HTTPS });
        check('Firefox 134 with no Sec-Fetch headers is banned', banned(ff));
        const nolang = hit(g, { ip: '203.0.113.104', path: '/welcome', ua: SAFARI_UA, headers: HTTPS });
        check('a browser-shaped agent loading a page with no Accept-Language is banned', banned(nolang));
        const real = hit(g, { ip: '198.51.100.20', path: '/welcome', ua: CHROME_UA(136), headers: NAV });
        check('the same Chrome 136 WITH its headers is fine', !banned(real));
    }
    // ── 6. Crawlers ───────────────────────────────────────────────────────────
    section('6. search engines and previews');
    {
        const { g } = fresh(async () => true);
        const ok = hit(g, { ip: '66.249.66.1', path: '/welcome', ua: GOOGLEBOT_UA });
        check('a verified Googlebot may read the welcome page', ok.nexted);
        const off = hit(g, { ip: '66.249.66.1', path: '/api/u/pash', ua: GOOGLEBOT_UA });
        check('...is refused off the public surface', off.status === 403 && !off.nexted);
        check('...without being banned (banning Google would de-list the site)', !record(g, '66.249.66.1'));
        // AI assistants and answer engines: how people find Alline by asking.
        const AI = [
            ['OAI-SearchBot', 'Mozilla/5.0 AppleWebKit/537.36 (KHTML, like Gecko); compatible; OAI-SearchBot/1.3; +https://openai.com/searchbot'],
            ['ChatGPT-User', 'Mozilla/5.0 AppleWebKit/537.36 (KHTML, like Gecko); compatible; ChatGPT-User/1.0; +https://openai.com/bot'],
            ['GPTBot', 'Mozilla/5.0 AppleWebKit/537.36 (KHTML, like Gecko; compatible; GPTBot/1.2; +https://openai.com/gptbot)'],
            ['ClaudeBot', 'Mozilla/5.0 AppleWebKit/537.36 (KHTML, like Gecko; compatible; ClaudeBot/1.0; +claudebot@anthropic.com)'],
            ['PerplexityBot', 'Mozilla/5.0 AppleWebKit/537.36 (KHTML, like Gecko; compatible; PerplexityBot/1.0; +https://perplexity.ai/perplexitybot)'],
        ];
        let a = 10;
        for (const [name, ua] of AI) {
            const ip = '74.7.241.' + a++;
            const page = hit(g, { ip, path: '/welcome', ua });
            check(`${name} may read the welcome page`, page.nexted);
            const priv = hit(g, { ip, path: '/api/u/pash', ua });
            check(`...is refused off the public surface`, priv.status === 403 && !priv.nexted);
            check(`...and never banned`, !record(g, ip));
        }
        check('...and can still read public pages afterwards', hit(g, { ip: '66.249.66.1', path: '/security', ua: GOOGLEBOT_UA }).nexted);
        const prev = hit(g, { ip: '31.13.1.1', path: '/join/abc123', ua: 'facebookexternalhit/1.1' });
        check('a link preview may unfurl an invite', prev.nexted);
        const stripe = hit(g, { ip: '54.1.1.1', path: '/terms', ua: 'MerchantSecurityScanner/1.0 (+https://stri.pe/go/merchant-security-scanner)' });
        check("Stripe's merchant scanner may read the terms page (not banned as a scanner)", stripe.nexted && !record(g, '54.1.1.1'));
    }
    {
        const { g } = fresh(async () => false);
        hit(g, { ip: '203.0.113.120', path: '/welcome', ua: GOOGLEBOT_UA });
        await tick();
        await tick();
        const r = record(g, '203.0.113.120');
        check('a fake Googlebot is banned once reverse DNS disagrees', r?.rule === 'impersonation', String(r?.rule));
        check('...and it is critical: a day on the first strike', !!r && r.until - clock === DAY);
    }
    {
        const { g } = fresh(async () => null);
        hit(g, { ip: '66.249.66.2', path: '/welcome', ua: GOOGLEBOT_UA });
        await tick();
        await tick();
        check('a DNS failure is never a reason to ban a crawler', !record(g, '66.249.66.2'));
    }
    // ── 7. Behaviour ──────────────────────────────────────────────────────────
    section('7. behaviour over time');
    {
        const { g } = fresh();
        for (let i = 0; i < 19; i++)
            hit(g, { ip: '203.0.113.130', path: `/x${i}`, status: 404, headers: SUB });
        check('19 misses in two minutes: not yet a sweep', !record(g, '203.0.113.130'));
        hit(g, { ip: '203.0.113.130', path: '/x19', status: 404, headers: SUB });
        check('20 misses in two minutes: banned as a sweep', record(g, '203.0.113.130')?.rule === 'sweep');
        for (let i = 0; i < 60; i++) {
            clock += 25_000;
            hit(g, { ip: '203.0.113.131', path: `/y${i}`, status: 404, headers: SUB });
        }
        check('60 misses spread over 25 minutes: the patient walker is banned too', record(g, '203.0.113.131')?.rule === 'sweep');
        for (let i = 0; i < 59; i++)
            hit(g, { ip: '203.0.113.132', path: `/z${i}`, status: 404, user: 'eve' });
        check('signed in: 59 misses is not yet a sweep', !record(g, '203.0.113.132'));
        hit(g, { ip: '203.0.113.132', path: '/z59', status: 404, user: 'eve' });
        const sw = record(g, '203.0.113.132');
        check('signed in: 60 misses is, and the ban names the account', sw?.rule === 'sweep' && sw?.user === 'eve', String(sw?.user));
        for (let i = 0; i < 10; i++) {
            clock += 2 * HOUR;
            hit(g, { ip: '203.0.113.133', path: '/app', ua: SAFARI_UA, headers: { ...HTTPS, 'accept-language': 'en' } });
        }
        check('the iOS 13 monitor pattern — pages every two hours, never an asset — is banned', record(g, '203.0.113.133')?.rule === 'never-renders', String(record(g, '203.0.113.133')?.rule));
        for (let i = 0; i < 12; i++)
            browse(g, '198.51.100.30', '/welcome', SAFARI_UA.replace('Version/26.0', 'Version/26.0'));
        check('a real Safari reading 12 pages with their assets is not', !record(g, '198.51.100.30'));
        for (let i = 0; i < 60; i++)
            hit(g, { ip: '203.0.113.134', path: `/api/username-free/n${i}`, ua: 'AllineChat/3.1 (Android)' });
        check('60 username checks in ten minutes: not yet', !record(g, '203.0.113.134'));
        hit(g, { ip: '203.0.113.134', path: '/api/username-free/n60', ua: 'AllineChat/3.1 (Android)' });
        check('61: banned as a username walk', record(g, '203.0.113.134')?.rule === 'username-walk');
        for (let i = 0; i < 14; i++)
            hit(g, { ip: '203.0.113.135', path: '/login', method: 'POST', status: 401, ua: 'AllineChat/3.1 (Android)' });
        check('14 failed logins: not yet', !record(g, '203.0.113.135'));
        hit(g, { ip: '203.0.113.135', path: '/login', method: 'POST', status: 401, ua: 'AllineChat/3.1 (Android)' });
        check('15: banned as a brute force', record(g, '203.0.113.135')?.rule === 'login-bruteforce');
        for (let i = 0; i < 3; i++)
            hit(g, { ip: '203.0.113.136', path: '/login', method: 'POST', status: 429, ua: 'AllineChat/3.1 (Android)' });
        check('three times into the login rate limit: banned', record(g, '203.0.113.136')?.rule === 'login-bruteforce');
        for (let i = 0; i < 1501; i++)
            hit(g, { ip: '203.0.113.137', path: `/f${i % 40}.js`, headers: SUB });
        check('1501 requests in a minute: banned as a flood', record(g, '203.0.113.137')?.rule === 'flood');
    }
    // ── 8. The socket door ────────────────────────────────────────────────────
    section('8. Socket.IO handshake');
    {
        const { g } = fresh();
        hit(g, { ip: '203.0.113.140', path: '/.env' });
        const sock = (ip) => g.allowHandshake({ headers: { 'cf-connecting-ip': ip }, socket: {} });
        check('a banned address cannot open an anonymous socket', sock('203.0.113.140') === false);
        check('anyone else can', sock('198.51.100.50') === true);
    }
    // ── 8b. An address is not a person ────────────────────────────────────────
    // The first live test ban locked out the owner's own phone and PC, which
    // shared the test's home address. On a school network or a mobile carrier's
    // shared address that would be thousands of people for one scanner.
    section('8b. shared addresses');
    {
        const { g } = fresh();
        const home = '198.51.100.77';
        browse(g, home, '/welcome'); // arm
        // Someone on the same network — not signed in — runs a forged browser.
        hit(g, { ip: home, path: '/welcome', ua: CHROME_UA(136), headers: { ...HTTPS, 'accept-language': 'en' } });
        const ban = record(g, home);
        check('the scanner on the shared address is banned', ban?.rule === 'forged-browser');
        const anon = hit(g, { ip: home, path: '/welcome', headers: NAV });
        check('anonymous traffic from that address is refused', banned(anon));
        const phone = hit(g, { ip: home, path: '/chats', ua: 'AllineChat/3.1 (Android)', user: 'pash' });
        check("a signed-in user's phone on the same address still works", phone.nexted);
        const pc = hit(g, { ip: home, path: '/events/mine', headers: NAV, user: 'kristine' });
        check('so does another signed-in user on the same network', pc.nexted);
        check("their sockets connect too", g.allowSocket(home, 'pash') && g.allowSocket(home, 'kristine'));
        check('an anonymous socket from that address does not', g.allowSocket(home, null) === false);
        // A signed-in user who misbehaves is banned BY NAME, and stays out.
        const probe = hit(g, { ip: '198.51.100.78', path: '/.git/config', user: 'Mallory' });
        check('a signed-in account probing for secrets is banned', banned(probe));
        const named = record(g, '198.51.100.78');
        check('...the ban names the account (case-insensitively)', named?.user === 'mallory', String(named?.user));
        const back = hit(g, { ip: '198.51.100.78', path: '/chats', user: 'mallory' });
        check('...and that account cannot walk back in with its own session', banned(back));
        check('...nor open a socket', g.allowSocket('198.51.100.78', 'MALLORY') === false);
        const other = hit(g, { ip: '198.51.100.78', path: '/chats', user: 'alice' });
        check('...while a different account on that address is unaffected', other.nexted);
        // Another account cannot use the exemption to probe: tripwires still fire.
        const sneaky = hit(g, { ip: home, path: '/.env', user: 'pash' });
        check('a signed-in request through an address ban still trips a tripwire', banned(sneaky));
        check('...which re-bans the address naming that account', record(g, home)?.user === 'pash');
    }
    // ── 8c. Alerting hook ─────────────────────────────────────────────────────
    section('8c. alert hook');
    {
        const dir = fs_1.default.mkdtempSync(path_1.default.join(os_1.default.tmpdir(), 'guard-'));
        const seen = [];
        const g = (0, guard_1.createGuard)({
            file: path_1.default.join(dir, 'blocked.json'),
            clientIp: (req) => String(req.headers['cf-connecting-ip'] || ''),
            identify: (req) => req.headers['x-test-user'] || null,
            now: () => clock,
            onBan: (r) => { seen.push(r); },
        });
        hit(g, { ip: '203.0.113.150', path: '/.env' });
        hit(g, { ip: '203.0.113.151', path: '/.git/HEAD', user: 'mallory' });
        check('every new ban reaches the alert hook', seen.length === 2);
        check('...with the code and the account, so the alert can name them', !!seen[1].code && seen[1].user === 'mallory');
        const g2 = (0, guard_1.createGuard)({
            file: path_1.default.join(dir, 'b2.json'),
            clientIp: (req) => String(req.headers['cf-connecting-ip'] || ''),
            now: () => clock,
            onBan: () => { throw new Error('pager down'); },
        });
        const h = hit(g2, { ip: '203.0.113.152', path: '/.env' });
        check('a broken alert hook never stops the ban', banned(h) && !!g2.blocked('203.0.113.152'));
    }
    // ── 9. Codes ──────────────────────────────────────────────────────────────
    section('9. reference codes');
    {
        const codes = new Set();
        for (let i = 0; i < 2000; i++)
            codes.add((0, guard_1.newCode)());
        check('2000 codes, all distinct', codes.size === 2000, String(codes.size));
        check('no ambiguous characters (0/O, 1/I/L) can be misread over the phone', [...codes].every((c) => /^AIS-[0-9A-HJKMNP-TV-Z]{6}$/.test(c)));
    }
    console.log('\n' + pass + ' passed, ' + fail + ' failed\n');
    if (fail > 0)
        process.exit(1);
    process.exit(0);
}
main().catch((e) => { console.error('GUARD TEST CRASHED:', e); process.exit(1); });
