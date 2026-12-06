"use strict";
// WatchTogether — session engine and link resolver.
//
//   npx tsc && node dist/watch.test.js
Object.defineProperty(exports, "__esModule", { value: true });
const watch_1 = require("./watch");
const watch_resolve_1 = require("./watch-resolve");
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
function harness(opts = {}) {
    let clock = 1_000_000;
    const timers = [];
    const sent = [];
    const pushes = [];
    const kicks = [];
    const mutes = [];
    const deps = {
        now: () => clock,
        toUser: (user, event, payload) => sent.push({ user, event, payload }),
        push: (user, p) => pushes.push({ user, ...p }),
        mayRing: (from, to) => !(opts.blocked || []).some(([a, b]) => a === to && b === from),
        reachable: (u) => !(opts.unreachable || []).includes(u),
        livekitKick: async (room, user) => { kicks.push(room + ':' + user); },
        livekitMute: async (room, user, m) => { mutes.push(room + ':' + user + ':' + m); },
        setTimer: (ms, fn) => {
            const t = { at: clock + ms, fn, dead: false };
            timers.push(t);
            return () => { t.dead = true; };
        },
    };
    const hub = new watch_1.WatchHub(deps);
    const advance = (ms) => {
        clock += ms;
        for (const t of timers)
            if (!t.dead && t.at <= clock) {
                t.dead = true;
                t.fn();
            }
    };
    const last = (user, event) => [...sent].reverse().find((s) => s.user === user && s.event === event);
    const count = (user, event) => sent.filter((s) => s.user === user && s.event === event).length;
    return { hub, sent, pushes, kicks, mutes, advance, last, count, now: () => clock };
}
const MEDIA = { type: 'native', src: 'https://cdn.example.com/movie.mp4', title: 'Movie', duration: 600 };
const YT = { type: 'youtube', src: 'dQw4w9WgXcQ', title: 'A song' };
async function main() {
    console.log('\nWatchTogether — sessions and links');
    // ── 1. Starting ──────────────────────────────────────────────────────────
    section('1. starting a session');
    {
        const h = harness();
        const r = h.hub.create('Pash', 'kristine', MEDIA);
        check('a host can start a session and invite someone', r.ok);
        const id = r.ok ? r.session.id : '';
        check('the invitee is rung over the socket', !!h.last('kristine', 'wt_incoming'));
        check('...and woken by a push', h.pushes.some((p) => p.user === 'kristine' && p.id === id));
        check('the ring carries the title so the invite can say what it is', h.last('kristine', 'wt_incoming')?.payload.media.title === 'Movie');
        check('the host is the only member until someone answers', r.ok && r.session.members.length === 1 && r.session.members[0].role === 'host');
        check('usernames are compared case-insensitively', r.ok && r.session.host === 'pash');
        check('a session starts paused at zero', r.ok && !r.session.playback.playing && r.session.playback.pos === 0);
        check('the voice room is derived from the session id', (0, watch_1.liveKitRoom)(id) === 'watch_' + id);
        check('you can’t invite yourself', !h.hub.create('pash', 'PASH', MEDIA).ok);
        check('an unplayable media object is refused', !h.hub.create('pash', 'bob', { type: 'native', src: 'javascript:alert(1)' }).ok);
    }
    {
        const h = harness({ blocked: [['kristine', 'pash']] });
        const r = h.hub.create('pash', 'kristine', MEDIA);
        check('someone who blocked you is never rung', !r.ok && h.count('kristine', 'wt_incoming') === 0);
        check('...and it reads as plain "unavailable", like a call', !r.ok && r.error === 'unavailable');
        check('a failed first invite leaves no half-started session', h.hub.stats().sessions === 0);
    }
    {
        const h = harness({ unreachable: ['ghost'] });
        check('a user with no device to ring is unavailable', !h.hub.create('pash', 'ghost', MEDIA).ok);
    }
    // ── 2. Answering ─────────────────────────────────────────────────────────
    section('2. answering');
    {
        const h = harness();
        const r = h.hub.create('pash', 'kristine', MEDIA);
        const id = r.ok ? r.session.id : '';
        h.hub.control(id, 'pash', { action: 'play', pos: 0 });
        h.advance(20_000); // host watched 20 s while it rang
        const a = h.hub.accept(id, 'kristine');
        check('the invitee can accept', a.ok);
        check('the FIRST guest pauses the session', a.ok && a.firstJoin && !a.session.playback.playing);
        check('...at the exact point the host had reached', a.ok && Math.abs(a.session.playback.pos - 20) < 0.001, a.ok ? String(a.session.playback.pos) : '');
        const st = h.last('pash', 'wt_state');
        check('the host is told, so their player pauses too', st?.payload.action === 'first_join' && !st.payload.playback.playing);
        check('the guest’s other devices stop ringing', h.last('kristine', 'wt_incoming_cancelled')?.payload.reason === 'answered');
        check('everyone gets the member list', h.last('pash', 'wt_members')?.payload.members.length === 2);
        // A second guest joins a session that is playing: no pause.
        h.hub.control(id, 'pash', { action: 'play', pos: 20 });
        h.hub.invite(id, 'pash', 'bob');
        h.advance(5_000);
        const b = h.hub.accept(id, 'bob');
        check('a LATER guest does not pause anyone', b.ok && !b.firstJoin && b.session.playback.playing);
        check('...and joins at the host’s current point', b.ok && Math.abs((0, watch_1.positionAt)(b.session.playback, h.now()) - 25) < 0.01);
    }
    {
        const h = harness();
        const r = h.hub.create('pash', 'kristine', MEDIA);
        const id = r.ok ? r.session.id : '';
        h.advance(watch_1.RING_TIMEOUT_MS + 1);
        check('an unanswered invite stops ringing on its own', h.last('kristine', 'wt_incoming_cancelled')?.payload.reason === 'missed');
        check('...and the host sees it as missed', h.last('pash', 'wt_members')?.payload.invites.find((i) => i.user === 'kristine')?.state === 'missed');
        check('a missed invite can still be picked up late from the notification', h.hub.accept(id, 'kristine').ok);
    }
    {
        const h = harness();
        const r = h.hub.create('pash', 'kristine', MEDIA);
        const id = r.ok ? r.session.id : '';
        h.hub.decline(id, 'kristine');
        check('a decline reaches the host', !!h.last('pash', 'wt_all_declined'));
        check('...and the session survives, so the host can ask someone else', !!h.hub.get(id));
        check('a declined invite can’t then be accepted', !h.hub.accept(id, 'kristine').ok);
    }
    {
        const h = harness();
        const one = h.hub.create('alice', 'kristine', MEDIA);
        h.hub.accept(one.ok ? one.session.id : '', 'kristine');
        const two = h.hub.create('pash', 'kristine', MEDIA);
        check('someone already watching shows as busy', !two.ok && two.error === 'busy');
    }
    // ── 3. Host controls ─────────────────────────────────────────────────────
    section('3. the host drives, guests follow');
    {
        const h = harness();
        const r = h.hub.create('pash', 'kristine', MEDIA);
        const id = r.ok ? r.session.id : '';
        h.hub.accept(id, 'kristine');
        const p = h.hub.control(id, 'pash', { action: 'play', pos: 10 });
        check('the host can play', p.ok && p.playback.playing);
        check('every member hears about it with the action', h.last('kristine', 'wt_state')?.payload.action === 'play');
        h.advance(4000);
        const s = h.hub.control(id, 'pash', { action: 'skip', pos: 24, delta: 10 });
        check('a skip carries its delta, for "Host skipped +10s"', s.ok && h.last('kristine', 'wt_state')?.payload.delta === 10);
        const pz = h.hub.control(id, 'pash', { action: 'pause', pos: 24.5 });
        check('the host can pause', pz.ok && !pz.playback.playing);
        check('a guest CANNOT drive the shared video', !h.hub.control(id, 'kristine', { action: 'play', pos: 0 }).ok);
        check('a skip past the end is clamped to the video', h.hub.control(id, 'pash', { action: 'seek', pos: 99999 }).ok &&
            h.hub.get(id).playback.pos === 600);
        check('a heartbeat in the same instant as an action is dropped (the action is fresher)', h.hub.tick(id, 'pash', { pos: 1, playing: false }).ok && h.hub.get(id).playback.pos === 600);
        check('position math: paused stays put', (0, watch_1.positionAt)({ playing: false, pos: 5, at: 0, rate: 1 }, 10_000) === 5);
        check('position math: playing advances with time', (0, watch_1.positionAt)({ playing: true, pos: 5, at: 0, rate: 1 }, 10_000) === 15);
        check('position math: never past the duration', (0, watch_1.positionAt)({ playing: true, pos: 595, at: 0, rate: 1 }, 10_000, 600) === 600);
        h.advance(1000); // a heartbeat a second after the last action
        h.hub.tick(id, 'pash', { pos: 30, playing: true });
        check('the host’s heartbeat reaches guests', h.last('kristine', 'wt_tick')?.payload.playback.pos === 30);
        check('...but not the host themselves', h.count('pash', 'wt_tick') === 0);
        const ticks = h.count('kristine', 'wt_tick');
        h.hub.tick(id, 'pash', { pos: 30.1, playing: true });
        check('heartbeats are rate-limited', h.count('kristine', 'wt_tick') === ticks);
        check('a guest’s heartbeat is ignored', !h.hub.tick(id, 'kristine', { pos: 1 }).ok);
    }
    // ── 4. Moderation ────────────────────────────────────────────────────────
    section('4. mute and kick');
    {
        const h = harness();
        const r = h.hub.create('pash', 'kristine', MEDIA);
        const id = r.ok ? r.session.id : '';
        h.hub.accept(id, 'kristine');
        check('the host can mute a guest', h.hub.mute(id, 'pash', 'kristine', true).ok);
        check('...whose app is told to mute its mic', !!h.last('kristine', 'wt_force_mute'));
        check('...and the voice server mutes them too', h.mutes.includes(`watch_${id}:kristine:true`));
        check('...and everyone sees the muted state', h.last('pash', 'wt_members')?.payload.members.find((m) => m.user === 'kristine')?.hostMuted === true);
        check('a guest can’t mute anyone', !h.hub.mute(id, 'kristine', 'pash', true).ok);
        check('the host can remove a guest', h.hub.kick(id, 'pash', 'kristine').ok);
        check('...who is told', !!h.last('kristine', 'wt_kicked'));
        check('...and dropped from the voice room', h.kicks.includes(`watch_${id}:kristine`));
        check('...and can’t rejoin on their own', !h.hub.rejoin(id, 'kristine').ok);
        check('the host can’t be removed', !h.hub.kick(id, 'pash', 'pash').ok);
        h.hub.invite(id, 'pash', 'kristine');
        check('a fresh invite from the host forgives the removal', h.hub.accept(id, 'kristine').ok);
    }
    // ── 5. Leaving and connectivity ──────────────────────────────────────────
    section('5. leaving, dropping out, coming back');
    {
        const h = harness();
        const r = h.hub.create('pash', 'kristine', MEDIA);
        const id = r.ok ? r.session.id : '';
        h.hub.accept(id, 'kristine');
        h.hub.disconnected('kristine');
        check('a guest who drops out is shown offline, not removed', h.last('pash', 'wt_members')?.payload.members.find((m) => m.user === 'kristine')?.online === false);
        h.advance(watch_1.GUEST_GRACE_MS - 1000);
        check('...and can come back within the grace period', h.hub.rejoin(id, 'kristine').ok);
        h.hub.disconnected('kristine');
        h.advance(watch_1.GUEST_GRACE_MS + 1);
        check('...but is dropped after it', !h.hub.get(id).members.has('kristine'));
        h.hub.invite(id, 'pash', 'kristine');
        h.hub.accept(id, 'kristine');
        h.hub.disconnected('pash');
        h.advance(watch_1.HOST_GRACE_MS - 1000);
        check('a host who drops out briefly keeps the session alive', !!h.hub.get(id) && h.hub.rejoin(id, 'pash').ok);
        h.hub.disconnected('pash');
        h.advance(watch_1.HOST_GRACE_MS + 1);
        check('a host gone for good ends it for everyone', !h.hub.get(id) && h.last('kristine', 'wt_ended')?.payload.reason === 'host_lost');
    }
    {
        const h = harness();
        const r = h.hub.create('pash', 'kristine', MEDIA);
        const id = r.ok ? r.session.id : '';
        h.hub.accept(id, 'kristine');
        h.hub.invite(id, 'pash', 'bob');
        h.hub.leave(id, 'pash');
        check('the host leaving ends it for every member', h.last('kristine', 'wt_ended')?.payload.reason === 'host_left');
        check('...and stops anyone still ringing', h.last('bob', 'wt_incoming_cancelled')?.payload.reason === 'ended');
        check('...and frees everyone to start a new one', h.hub.create('kristine', 'bob', MEDIA).ok);
    }
    {
        const h = harness();
        const r = h.hub.create('pash', 'g0', MEDIA);
        const id = r.ok ? r.session.id : '';
        for (let i = 0; i < watch_1.MAX_MEMBERS + 2; i++) {
            h.hub.invite(id, 'pash', 'g' + i);
            h.hub.accept(id, 'g' + i);
        }
        check(`no more than ${watch_1.MAX_MEMBERS} people per session`, h.hub.get(id).members.size === watch_1.MAX_MEMBERS);
    }
    // ── 6. Media validation ──────────────────────────────────────────────────
    section('6. what a session may point other devices at');
    check('a YouTube id must be exactly a YouTube id', !(0, watch_1.validMedia)({ type: 'youtube', src: 'x" onerror=' }));
    check('a valid YouTube id is accepted', !!(0, watch_1.validMedia)(YT));
    check('file: URLs are refused', !(0, watch_1.validMedia)({ type: 'native', src: 'file:///etc/passwd' }));
    check('content: URLs are refused', !(0, watch_1.validMedia)({ type: 'native', src: 'content://x/y' }));
    check('an unknown type is refused', !(0, watch_1.validMedia)({ type: 'flash', src: 'https://a/b.swf' }));
    check('titles are trimmed to a sane length', (0, watch_1.validMedia)({ ...MEDIA, title: 'x'.repeat(500) }).title.length === 200);
    // ── 7. Link resolution ───────────────────────────────────────────────────
    section('7. turning a pasted link into something playable');
    const shapes = [
        ['https://www.youtube.com/watch?v=dQw4w9WgXcQ', 'dQw4w9WgXcQ'],
        ['https://youtu.be/dQw4w9WgXcQ?t=42', 'dQw4w9WgXcQ'],
        ['https://m.youtube.com/watch?v=dQw4w9WgXcQ&list=x', 'dQw4w9WgXcQ'],
        ['https://www.youtube.com/shorts/dQw4w9WgXcQ', 'dQw4w9WgXcQ'],
        ['https://youtube.com/live/dQw4w9WgXcQ', 'dQw4w9WgXcQ'],
        ['https://music.youtube.com/watch?v=dQw4w9WgXcQ', 'dQw4w9WgXcQ'],
        ['https://www.youtube.com/embed/dQw4w9WgXcQ', 'dQw4w9WgXcQ'],
        ['https://www.youtube.com/channel/UCabc', null],
        ['https://notyoutube.com/watch?v=dQw4w9WgXcQ', null],
    ];
    for (const [u, want] of shapes)
        check(`YouTube id from ${u.replace('https://', '')}`, (0, watch_resolve_1.youtubeId)(u) === want, String((0, watch_resolve_1.youtubeId)(u)));
    for (const ip of ['127.0.0.1', '10.1.2.3', '192.168.1.1', '172.20.0.1', '169.254.169.254', '100.64.0.1',
        '0.0.0.0', '::1', 'fd00::1', 'fe80::1', '::ffff:127.0.0.1', '224.0.0.1']) {
        check(`${ip} is never fetched`, (0, watch_resolve_1.isPrivateAddress)(ip));
    }
    for (const ip of ['8.8.8.8', '151.101.1.69', '2606:4700::6810:84e5'])
        check(`${ip} is a public address`, !(0, watch_resolve_1.isPrivateAddress)(ip));
    {
        const yt = await (0, watch_resolve_1.resolveMedia)('youtu.be/dQw4w9WgXcQ', { oembed: async () => ({ status: 200, title: 'Never Gonna' }) });
        check('a YouTube link resolves to the YouTube engine, with its title', yt.ok && yt.media.type === 'youtube' && yt.media.src === 'dQw4w9WgXcQ' && yt.media.title === 'Never Gonna');
        check('...a link with no scheme still works', yt.ok);
        const noEmbed = await (0, watch_resolve_1.resolveMedia)('https://youtu.be/AAAAAAAAAAA', { oembed: async () => ({ status: 401 }) });
        check('a video whose owner forbids embedding is refused with the reason', !noEmbed.ok && /outside YouTube/.test(noEmbed.reason));
        const priv = await (0, watch_resolve_1.resolveMedia)('https://youtu.be/BBBBBBBBBBB', { oembed: async () => ({ status: 404 }) });
        check('a private YouTube video is refused before anyone is invited', !priv.ok);
        const mp4 = await (0, watch_resolve_1.resolveMedia)('https://cdn.example.com/films/the_big_trip.mp4?sig=1');
        check('a direct .mp4 plays natively, untouched', mp4.ok && mp4.media.type === 'native' && mp4.media.src.endsWith('?sig=1'));
        check('...titled from the file name', mp4.ok && mp4.media.title === 'the big trip');
        const hls = await (0, watch_resolve_1.resolveMedia)('https://cdn.example.com/live/master.m3u8');
        check('an HLS stream plays natively', hls.ok && hls.media.type === 'native');
        const nf = await (0, watch_resolve_1.resolveMedia)('https://www.netflix.com/watch/80100172');
        check('a DRM service is refused with an honest reason', !nf.ok && /DRM/.test(nf.reason));
        const fakePage = (html, type = 'text/html') => async (u, o) => o.head ? { url: u, status: 200, type: 'video/mp4', body: '' } : { url: u, status: 200, type, body: html };
        const og = await (0, watch_resolve_1.resolveMedia)('https://news.example.com/story', {
            lookup: async () => ['93.184.216.34'],
            fetch: fakePage(`<html><head>
        <meta property="og:title" content="Big story &amp; more">
        <meta property="og:image" content="/thumb.jpg">
        <meta property="og:video:secure_url" content="https://media.example.com/clip.mp4">
      </head></html>`),
        });
        check('a page publishing og:video plays that video natively', og.ok && og.media.type === 'native' && og.media.src === 'https://media.example.com/clip.mp4');
        check('...titled and postered from the page', og.ok && og.media.title === 'Big story & more' &&
            og.media.poster === 'https://news.example.com/thumb.jpg');
        const embed = await (0, watch_resolve_1.resolveMedia)('https://blog.example.com/post', {
            lookup: async () => ['93.184.216.34'],
            fetch: fakePage('<iframe src="https://www.youtube.com/embed/dQw4w9WgXcQ"></iframe>'),
            oembed: async () => ({ status: 200, title: 'Embedded' }),
        });
        check('a page with an embedded YouTube player plays that video', embed.ok && embed.media.type === 'youtube');
        const noVid = await (0, watch_resolve_1.resolveMedia)('https://plain.example.com/', {
            lookup: async () => ['93.184.216.34'],
            fetch: fakePage('<html><title>Hello</title></html>'),
        });
        check('a page with no video is refused before inviting anyone', !noVid.ok);
        const bare = await (0, watch_resolve_1.resolveMedia)('https://files.example.com/stream?id=7', {
            lookup: async () => ['93.184.216.34'],
            fetch: async (u) => ({ url: u, status: 200, type: 'video/webm', body: '' }),
        });
        check('a URL serving video/* with no extension plays natively', bare.ok && bare.media.type === 'native');
        const c = (0, watch_resolve_1.pageCandidates)('<video src="/a.mp4"></video><source src=\'b.webm\'>', 'https://x.example.com/p/');
        check('<video> and <source> tags are found and made absolute', c.videos.includes('https://x.example.com/a.mp4') && c.videos.includes('https://x.example.com/p/b.webm'));
    }
    {
        // Node asks the pinned lookup in BOTH shapes; answering only one broke
        // every real page fetch on the server's Node 20.
        let all = null, single = [];
        (0, watch_resolve_1.pinnedLookup)('93.184.216.34')('example.com', { all: true }, (_e, list) => { all = list; });
        (0, watch_resolve_1.pinnedLookup)('2606:4700::1')('example.com', {}, (_e, a, f) => { single = [a, f]; });
        check('pinned lookup answers {all:true} with an address list', Array.isArray(all) && all[0].address === '93.184.216.34' && all[0].family === 4);
        check('pinned lookup answers the classic shape with address + family', single[0] === '2606:4700::1' && single[1] === 6);
    }
    {
        // The REAL fetcher, with DNS pointed at the inside of the server.
        let threw = '';
        try {
            await (0, watch_resolve_1.safeFetch)('https://internal.example.com/', { lookup: async () => ['127.0.0.1'] });
        }
        catch (e) {
            threw = String(e.message);
        }
        check('SSRF: a hostname resolving to loopback is never fetched', threw === 'private address', threw);
        threw = '';
        try {
            await (0, watch_resolve_1.safeFetch)('https://meta.example.com/', { lookup: async () => ['93.184.216.34', '169.254.169.254'] });
        }
        catch (e) {
            threw = String(e.message);
        }
        check('SSRF: one private answer among public ones is enough to refuse', threw === 'private address', threw);
        threw = '';
        try {
            await (0, watch_resolve_1.safeFetch)('http://example.com:7880/', { lookup: async () => ['93.184.216.34'] });
        }
        catch (e) {
            threw = String(e.message);
        }
        check('SSRF: unusual ports are refused', threw === 'unusual port', threw);
        threw = '';
        try {
            await (0, watch_resolve_1.safeFetch)('https://127.0.0.1/', { lookup: async () => [] });
        }
        catch (e) {
            threw = String(e.message);
        }
        check('SSRF: a literal private IP is refused', threw === 'private address', threw);
        const r = await (0, watch_resolve_1.resolveMedia)('https://intranet.example.com/', { lookup: async () => ['10.0.0.5'] });
        check('SSRF: the user is told plainly, not shown an internal error', !r.ok && /can’t be reached from Alline/.test(r.reason));
    }
    // ── The queue ───────────────────────────────────────────────────────────────
    {
        section('Queue');
        const h = harness();
        const created = h.hub.create('ana', 'ben', { type: 'youtube', src: 'dQw4w9WgXcQ', title: 'First' });
        const id = created.ok ? created.session.id : '';
        const a = h.hub.queueAdd(id, 'ana', { type: 'native', src: 'https://example.com/b.mp4', title: 'Second' });
        check('host adds to the queue', a.ok && a.queue.length === 1);
        const ben = h.hub.queueAdd(id, 'ben', { type: 'youtube', src: 'dQw4w9WgXcQ', title: 'Nope' });
        check('a guest cannot add to the queue', !ben.ok);
        check('a bad video is refused', !h.hub.queueAdd(id, 'ana', { type: 'native', src: 'file:///etc/passwd', title: 'x' }).ok);
        h.hub.queueAdd(id, 'ana', { type: 'youtube', src: 'dQw4w9WgXcQ', title: 'Third' });
        const n = h.hub.playNext(id, 'ana');
        const s = h.hub.get(id);
        check('next plays the first queued video from the start', n.ok && s.media.title === 'Second' && s.playback.pos === 0 && s.playback.playing);
        check('next takes it off the queue', s.queue.length === 1 && s.queue[0].title === 'Third');
        check('everyone is told about the new video', h.sent.some((m) => m.event === 'wt_media'));
        check('the view carries the queue', h.hub.view(s).queue.length === 1);
        const r = h.hub.queueRemove(id, 'ana', 0);
        check('host removes from the queue', r.ok && r.queue.length === 0);
        check('next with an empty queue is refused', !h.hub.playNext(id, 'ana').ok);
        check('removing a missing index is refused', !h.hub.queueRemove(id, 'ana', 3).ok);
    }
    {
        section('Lobby');
        const h = harness();
        const c = h.hub.create('ana', 'ben', { type: 'youtube', src: 'dQw4w9WgXcQ', title: 'First' });
        const id = c.ok ? c.session.id : '';
        check('a new session waits in the lobby', c.ok && c.session.started === false);
        h.hub.accept(id, 'ben');
        check('a guest cannot start it', !h.hub.start(id, 'ben').ok);
        const r = h.hub.start(id, 'ana');
        const s = h.hub.get(id);
        check('the host starts it, and it plays', r.ok && s.started && s.playback.playing);
        check('everyone is told it started', h.sent.some((m) => m.event === 'wt_started'));
        check('starting twice is harmless', h.hub.start(id, 'ana').ok);
    }
    console.log('\n' + pass + ' passed, ' + fail + ' failed\n');
    process.exit(fail > 0 ? 1 : 0);
}
main().catch((e) => { console.error('WATCH TEST CRASHED:', e); process.exit(1); });
