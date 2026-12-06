"use strict";
// ═══════════════════════════════════════════════════════════════════════════
//  WatchTogether — the authoritative session engine
// ═══════════════════════════════════════════════════════════════════════════
//
// A host picks a video and rings someone. Everyone in the session watches the
// same video with voice chat (LiveKit room `watch_<id>`); this module is the
// single source of truth for WHAT is playing and WHERE the host is in it.
//
// ── The sync model ──────────────────────────────────────────────────────────
//
// The server never streams video and never sees a frame. It keeps one small
// record — playing or not, a position, and the server time that position was
// true — and from that anyone can compute where the host is RIGHT NOW:
//
//     hostPos(now) = pos + (playing ? (now - at) / 1000 * rate : 0)
//
// Clients correct for their own clock against `serverNow`, which every
// message carries, so "now" means the same instant on every device.
//
//   • Only the HOST changes the shared playback. A guest pausing or skipping
//     does it on their own device and tells nobody — that is the spec.
//   • The host's discrete actions (play, pause, ±10 s, jump) are broadcast
//     with what happened, so each client can show "Host paused" and apply it.
//   • The host also sends a heartbeat tick every couple of seconds. Ticks keep
//     the record honest when the host's player stalls or buffers, and move the
//     "sync with host" marker on everyone's scrubber.
//   • The very first guest to join pauses the session (both sides then start
//     together). Later joiners slot into whatever is playing.
//
// ── What this module does NOT do ────────────────────────────────────────────
//
// It has no socket, no timers of its own beyond the ones it is handed, no
// LiveKit client and no network. index.ts wires those in through `deps`, which
// is what lets watch.test.ts drive every rule here deterministically.
var __importDefault = (this && this.__importDefault) || function (mod) {
    return (mod && mod.__esModule) ? mod : { "default": mod };
};
Object.defineProperty(exports, "__esModule", { value: true });
exports.WatchHub = exports.MIN_TICK_MS = exports.SKIP_SECONDS = exports.MAX_MEMBERS = exports.GUEST_GRACE_MS = exports.HOST_GRACE_MS = exports.RING_TIMEOUT_MS = exports.QUEUE_MAX = void 0;
exports.liveKitRoom = liveKitRoom;
exports.positionAt = positionAt;
exports.validMedia = validMedia;
const crypto_1 = __importDefault(require("crypto"));
/** How many videos can wait in a session's queue. */
exports.QUEUE_MAX = 30;
// ─── Limits ─────────────────────────────────────────────────────────────────
exports.RING_TIMEOUT_MS = 40_000;
/** A host who drops out is given this long to come back before the session ends. */
exports.HOST_GRACE_MS = 45_000;
/** A guest who drops out keeps their place this long. */
exports.GUEST_GRACE_MS = 120_000;
exports.MAX_MEMBERS = 12;
exports.SKIP_SECONDS = 10;
/** Heartbeats faster than this are dropped — a client bug must not flood the room. */
exports.MIN_TICK_MS = 900;
const YT_ID = /^[A-Za-z0-9_-]{11}$/;
function liveKitRoom(id) { return `watch_${id}`; }
/** Where the host is right now, per the record. Clamped to the video. */
function positionAt(p, now, duration) {
    let pos = p.pos + (p.playing ? Math.max(0, now - p.at) / 1000 * p.rate : 0);
    if (pos < 0)
        pos = 0;
    if (duration && duration > 0 && pos > duration)
        pos = duration;
    return pos;
}
/** Reject anything a client could use to make another device load something odd. */
function validMedia(m) {
    if (!m || typeof m !== 'object')
        return null;
    const type = m.type === 'youtube' ? 'youtube' : m.type === 'native' ? 'native' : null;
    if (!type)
        return null;
    const src = typeof m.src === 'string' ? m.src.trim() : '';
    if (type === 'youtube' && !YT_ID.test(src))
        return null;
    if (type === 'native') {
        if (src.length > 2048)
            return null;
        let u;
        try {
            u = new URL(src);
        }
        catch {
            return null;
        }
        if (u.protocol !== 'https:' && u.protocol !== 'http:')
            return null;
    }
    const title = (typeof m.title === 'string' ? m.title : '').trim().slice(0, 200) || 'Video';
    const out = { type, src, title };
    if (typeof m.poster === 'string' && /^https?:\/\//.test(m.poster) && m.poster.length < 2048)
        out.poster = m.poster;
    if (typeof m.page === 'string' && /^https?:\/\//.test(m.page) && m.page.length < 2048)
        out.page = m.page;
    if (typeof m.duration === 'number' && isFinite(m.duration) && m.duration > 0 && m.duration < 1e6)
        out.duration = m.duration;
    return out;
}
function num(x, fallback) {
    return typeof x === 'number' && isFinite(x) ? x : fallback;
}
// ─── The hub ────────────────────────────────────────────────────────────────
class WatchHub {
    deps;
    sessions = new Map();
    /** user → the session they are IN (one at a time keeps the UI honest). */
    memberOf = new Map();
    ringTimers = new Map(); // `${id}:${user}`
    graceTimers = new Map(); // `${id}:${user}`
    constructor(deps) {
        this.deps = deps;
    }
    // ── Reads ────────────────────────────────────────────────────────────────
    get(id) {
        const s = this.sessions.get(id);
        return s && !s.ended ? s : undefined;
    }
    sessionOf(user) {
        const id = this.memberOf.get(lc(user));
        return id ? this.get(id) : undefined;
    }
    view(s) {
        return {
            id: s.id,
            host: s.host,
            media: s.media,
            queue: s.queue.slice(),
            started: s.started,
            playback: { ...s.playback },
            members: [...s.members.values()].map((m) => ({ user: m.user, role: m.role, online: m.online, hostMuted: m.hostMuted })),
            invites: [...s.invites.values()].map((i) => ({ ...i })),
            serverNow: this.deps.now(),
        };
    }
    // ── Starting, inviting, answering ────────────────────────────────────────
    create(hostRaw, toRaw, mediaRaw) {
        const host = lc(hostRaw), to = lc(toRaw);
        if (!host || !to)
            return fail('bad request');
        if (host === to)
            return fail('You can’t invite yourself');
        const media = validMedia(mediaRaw);
        if (!media)
            return fail('That video can’t be played');
        // Starting a new session leaves any old one cleanly first.
        const old = this.sessionOf(host);
        if (old)
            this.leave(old.id, host);
        const now = this.deps.now();
        const s = {
            id: crypto_1.default.randomBytes(9).toString('base64url'),
            host,
            media,
            queue: [],
            started: false,
            playback: { playing: false, pos: 0, at: now, rate: 1 },
            members: new Map([[host, { user: host, role: 'host', joinedAt: now, online: true, hostMuted: false }]]),
            invites: new Map(),
            kicked: new Set(),
            firstJoinDone: false,
            createdAt: now,
            lastTickAt: 0,
            ended: false,
        };
        this.sessions.set(s.id, s);
        this.memberOf.set(host, s.id);
        const r = this.ring(s, to);
        if (!r.ok) {
            // A first invite that can't ring means there is nothing to start.
            this.end(s, 'invite_failed');
            return r;
        }
        return { ok: true, session: this.view(s) };
    }
    invite(id, byRaw, toRaw) {
        const s = this.get(id);
        const by = lc(byRaw), to = lc(toRaw);
        if (!s)
            return fail('This WatchTogether has ended');
        if (s.host !== by)
            return fail('Only the host can invite');
        if (!to || to === by)
            return fail('bad request');
        if (s.members.has(to))
            return fail('Already watching');
        if (s.members.size >= exports.MAX_MEMBERS)
            return fail(`At most ${exports.MAX_MEMBERS} people can watch together`);
        s.kicked.delete(to); // a fresh invite from the host forgives a kick
        return this.ring(s, to);
    }
    ring(s, to) {
        // Same rules as a phone call, and the same stealth: a block and a privacy
        // setting both read as "unavailable", so neither leaks that it is set.
        if (!this.deps.mayRing(s.host, to) || !this.deps.reachable(to)) {
            return fail('unavailable');
        }
        if (this.sessionOf(to)) {
            s.invites.set(to, { user: to, at: this.deps.now(), state: 'busy' });
            this.broadcastMembers(s);
            return fail('busy');
        }
        const prev = s.invites.get(to);
        if (prev && prev.state === 'ringing')
            return { ok: true }; // already ringing: idempotent
        s.invites.set(to, { user: to, at: this.deps.now(), state: 'ringing' });
        const payload = {
            id: s.id, from: s.host,
            media: { title: s.media.title, type: s.media.type, poster: s.media.poster || null },
            serverNow: this.deps.now(),
        };
        this.deps.toUser(to, 'wt_incoming', payload);
        this.deps.push(to, { from: s.host, id: s.id, title: s.media.title });
        const key = `${s.id}:${to}`;
        this.ringTimers.get(key)?.();
        this.ringTimers.set(key, this.deps.setTimer(exports.RING_TIMEOUT_MS, () => {
            this.ringTimers.delete(key);
            const inv = s.invites.get(to);
            if (!s.ended && inv && inv.state === 'ringing') {
                inv.state = 'missed';
                this.deps.toUser(to, 'wt_incoming_cancelled', { id: s.id, reason: 'missed' });
                this.broadcastMembers(s);
            }
        }));
        this.broadcastMembers(s);
        return { ok: true };
    }
    cancelInvite(id, byRaw, toRaw) {
        const s = this.get(id);
        const by = lc(byRaw), to = lc(toRaw);
        if (!s)
            return fail('This WatchTogether has ended');
        if (s.host !== by)
            return fail('Only the host can cancel an invite');
        const inv = s.invites.get(to);
        if (!inv || inv.state !== 'ringing')
            return { ok: true };
        inv.state = 'cancelled';
        this.stopRing(s.id, to);
        this.deps.toUser(to, 'wt_incoming_cancelled', { id: s.id, reason: 'cancelled' });
        this.broadcastMembers(s);
        // If that was the only person ever asked and nobody joined, there's no session.
        if (s.members.size === 1 && ![...s.invites.values()].some((i) => i.state === 'ringing')) {
            this.end(s, 'cancelled');
        }
        return { ok: true };
    }
    accept(id, userRaw) {
        const s = this.get(id);
        const user = lc(userRaw);
        if (!s)
            return fail('This WatchTogether has ended');
        if (s.kicked.has(user))
            return fail('You were removed from this WatchTogether');
        const inv = s.invites.get(user);
        if (!inv || (inv.state !== 'ringing' && inv.state !== 'missed'))
            return fail('This invite is no longer active');
        if (s.members.size >= exports.MAX_MEMBERS)
            return fail('This WatchTogether is full');
        const elsewhere = this.sessionOf(user);
        if (elsewhere && elsewhere.id !== s.id)
            this.leave(elsewhere.id, user);
        this.stopRing(s.id, user);
        inv.state = 'joined';
        const now = this.deps.now();
        s.members.set(user, { user, role: 'guest', joinedAt: now, online: true, hostMuted: false });
        this.memberOf.set(user, s.id);
        let firstJoin = false;
        if (!s.firstJoinDone) {
            // The very first guest: pause at wherever the host is, so both start
            // from the same frame. Later guests join whatever is playing.
            s.firstJoinDone = true;
            firstJoin = true;
            s.playback = { playing: false, pos: positionAt(s.playback, now, s.media.duration), at: now, rate: s.playback.rate };
            this.broadcast(s, 'wt_state', { id: s.id, playback: s.playback, action: 'first_join', by: user, serverNow: now });
        }
        // Their other devices stop ringing.
        this.deps.toUser(user, 'wt_incoming_cancelled', { id: s.id, reason: 'answered' });
        this.broadcastMembers(s);
        return { ok: true, session: this.view(s), firstJoin };
    }
    decline(id, userRaw) {
        const s = this.get(id);
        const user = lc(userRaw);
        if (!s)
            return { ok: true };
        const inv = s.invites.get(user);
        if (!inv || inv.state !== 'ringing')
            return { ok: true };
        inv.state = 'declined';
        this.stopRing(s.id, user);
        this.deps.toUser(user, 'wt_incoming_cancelled', { id: s.id, reason: 'declined' });
        this.broadcastMembers(s);
        if (s.members.size === 1 && ![...s.invites.values()].some((i) => i.state === 'ringing')) {
            // Nobody joined and nobody is still ringing: tell the host, but keep the
            // session so they can try someone else from the same screen.
            this.deps.toUser(s.host, 'wt_all_declined', { id: s.id });
        }
        return { ok: true };
    }
    // ── Playback ─────────────────────────────────────────────────────────────
    control(id, byRaw, body) {
        const s = this.get(id);
        const by = lc(byRaw);
        if (!s)
            return fail('This WatchTogether has ended');
        if (s.host !== by)
            return fail('Only the host controls the shared video');
        const action = body && ['play', 'pause', 'seek', 'skip'].includes(body.action) ? body.action : null;
        if (!action)
            return fail('bad action');
        const now = this.deps.now();
        const cur = positionAt(s.playback, now, s.media.duration);
        let pos = Math.max(0, num(body.pos, cur));
        if (s.media.duration)
            pos = Math.min(pos, s.media.duration);
        let playing = s.playback.playing;
        if (action === 'play')
            playing = true;
        if (action === 'pause')
            playing = false;
        if (action === 'seek' && typeof body.playing === 'boolean')
            playing = body.playing;
        const delta = action === 'skip' ? Math.max(-3600, Math.min(3600, num(body.delta, pos - cur))) : undefined;
        s.playback = { playing, pos, at: now, rate: s.playback.rate };
        s.lastTickAt = now;
        this.broadcast(s, 'wt_state', { id: s.id, playback: s.playback, action, delta, by, serverNow: now });
        return { ok: true, playback: s.playback };
    }
    // ── The lobby ────────────────────────────────────────────────────────────
    /** Host only: leave the lobby — the video starts for everyone, together. */
    start(id, byRaw) {
        const s = this.get(id);
        const by = lc(byRaw);
        if (!s)
            return fail('This WatchTogether has ended');
        if (s.host !== by)
            return fail('Only the host can start the video');
        if (s.started)
            return { ok: true, playback: s.playback };
        const now = this.deps.now();
        s.started = true;
        s.playback = { playing: true, pos: positionAt(s.playback, now, s.media.duration), at: now, rate: s.playback.rate };
        s.lastTickAt = now;
        this.broadcast(s, 'wt_started', { id: s.id, playback: s.playback, serverNow: now });
        return { ok: true, playback: s.playback };
    }
    // ── The queue ────────────────────────────────────────────────────────────
    /** Host only: add a video to the end of the queue. */
    queueAdd(id, byRaw, mediaRaw) {
        const s = this.get(id);
        const by = lc(byRaw);
        if (!s)
            return fail('This WatchTogether has ended');
        if (s.host !== by)
            return fail('Only the host can add to the queue');
        const media = validMedia(mediaRaw);
        if (!media)
            return fail('That video can’t be played');
        if (s.queue.length >= exports.QUEUE_MAX)
            return fail('The queue is full');
        s.queue.push(media);
        this.broadcast(s, 'wt_queue', { id: s.id, queue: s.queue });
        return { ok: true, queue: s.queue.slice() };
    }
    /** Host only: take one video out of the queue. */
    queueRemove(id, byRaw, index) {
        const s = this.get(id);
        const by = lc(byRaw);
        if (!s)
            return fail('This WatchTogether has ended');
        if (s.host !== by)
            return fail('Only the host can change the queue');
        const i = typeof index === 'number' && Number.isInteger(index) ? index : -1;
        if (i < 0 || i >= s.queue.length)
            return fail('That video is no longer in the queue');
        s.queue.splice(i, 1);
        this.broadcast(s, 'wt_queue', { id: s.id, queue: s.queue });
        return { ok: true, queue: s.queue.slice() };
    }
    /** Host only: everyone moves on to the first video in the queue, from the start, playing. */
    playNext(id, byRaw) {
        const s = this.get(id);
        const by = lc(byRaw);
        if (!s)
            return fail('This WatchTogether has ended');
        if (s.host !== by)
            return fail('Only the host controls the shared video');
        const next = s.queue.shift();
        if (!next)
            return fail('Nothing is queued');
        const now = this.deps.now();
        s.media = next;
        s.playback = { playing: true, pos: 0, at: now, rate: 1 };
        s.lastTickAt = now;
        this.broadcast(s, 'wt_media', { id: s.id, media: s.media, playback: s.playback, queue: s.queue, by, serverNow: now });
        return { ok: true, media: next };
    }
    /** The host's heartbeat. Silent: no notification, just a truer record. */
    tick(id, byRaw, body) {
        const s = this.get(id);
        const by = lc(byRaw);
        if (!s || s.host !== by)
            return fail('not host');
        const now = this.deps.now();
        if (now - s.lastTickAt < exports.MIN_TICK_MS)
            return { ok: true };
        s.lastTickAt = now;
        let pos = Math.max(0, num(body?.pos, positionAt(s.playback, now, s.media.duration)));
        if (s.media.duration)
            pos = Math.min(pos, s.media.duration);
        const playing = typeof body?.playing === 'boolean' ? body.playing : s.playback.playing;
        if (typeof body?.duration === 'number' && body.duration > 0 && body.duration < 1e6 && !s.media.duration) {
            s.media.duration = body.duration;
        }
        s.playback = { playing, pos, at: now, rate: s.playback.rate };
        this.broadcast(s, 'wt_tick', { id: s.id, playback: s.playback, serverNow: now }, s.host);
        return { ok: true };
    }
    // ── Moderation ───────────────────────────────────────────────────────────
    kick(id, byRaw, userRaw) {
        const s = this.get(id);
        const by = lc(byRaw), user = lc(userRaw);
        if (!s)
            return fail('This WatchTogether has ended');
        if (s.host !== by)
            return fail('Only the host can remove people');
        if (user === s.host)
            return fail('The host can’t be removed');
        if (!s.members.has(user))
            return fail('Not in this WatchTogether');
        s.members.delete(user);
        s.kicked.add(user);
        if (this.memberOf.get(user) === s.id)
            this.memberOf.delete(user);
        this.cancelGrace(s.id, user);
        this.deps.toUser(user, 'wt_kicked', { id: s.id });
        void this.deps.livekitKick?.(liveKitRoom(s.id), user).catch(() => { });
        this.broadcastMembers(s);
        return { ok: true };
    }
    mute(id, byRaw, userRaw, muted) {
        const s = this.get(id);
        const by = lc(byRaw), user = lc(userRaw);
        if (!s)
            return fail('This WatchTogether has ended');
        if (s.host !== by)
            return fail('Only the host can mute people');
        const m = s.members.get(user);
        if (!m || user === s.host)
            return fail('Not a guest here');
        m.hostMuted = !!muted;
        if (muted)
            this.deps.toUser(user, 'wt_force_mute', { id: s.id });
        void this.deps.livekitMute?.(liveKitRoom(s.id), user, !!muted).catch(() => { });
        this.broadcastMembers(s);
        return { ok: true };
    }
    // ── Leaving, reconnecting, ending ────────────────────────────────────────
    leave(id, userRaw) {
        const s = this.get(id);
        const user = lc(userRaw);
        if (!s)
            return { ok: true };
        if (user === s.host) {
            this.end(s, 'host_left');
            return { ok: true };
        }
        if (!s.members.delete(user))
            return { ok: true };
        if (this.memberOf.get(user) === s.id)
            this.memberOf.delete(user);
        this.cancelGrace(s.id, user);
        this.broadcastMembers(s);
        return { ok: true };
    }
    /** A member's last socket went away. Hold their place for a grace period. */
    disconnected(userRaw) {
        const user = lc(userRaw);
        const s = this.sessionOf(user);
        if (!s)
            return;
        const m = s.members.get(user);
        if (!m)
            return;
        m.online = false;
        m.offlineSince = this.deps.now();
        this.broadcastMembers(s);
        const key = `${s.id}:${user}`;
        this.graceTimers.get(key)?.();
        this.graceTimers.set(key, this.deps.setTimer(user === s.host ? exports.HOST_GRACE_MS : exports.GUEST_GRACE_MS, () => {
            this.graceTimers.delete(key);
            const cur = this.get(s.id);
            const mm = cur?.members.get(user);
            if (!cur || !mm || mm.online)
                return;
            if (user === cur.host)
                this.end(cur, 'host_lost');
            else
                this.leave(cur.id, user);
        }));
    }
    /** A member is back (new socket). Returns the snapshot they need to resync. */
    rejoin(id, userRaw) {
        const s = this.get(id);
        const user = lc(userRaw);
        if (!s)
            return fail('This WatchTogether has ended');
        const m = s.members.get(user);
        if (!m)
            return fail(s.kicked.has(user) ? 'You were removed from this WatchTogether' : 'Not in this WatchTogether');
        m.online = true;
        delete m.offlineSince;
        this.cancelGrace(s.id, user);
        this.broadcastMembers(s);
        return { ok: true, session: this.view(s) };
    }
    endByHost(id, byRaw) {
        const s = this.get(id);
        if (!s)
            return { ok: true };
        if (s.host !== lc(byRaw))
            return fail('Only the host can end it for everyone');
        this.end(s, 'ended');
        return { ok: true };
    }
    end(s, reason) {
        if (s.ended)
            return;
        s.ended = true;
        for (const inv of s.invites.values()) {
            if (inv.state === 'ringing') {
                inv.state = 'cancelled';
                this.deps.toUser(inv.user, 'wt_incoming_cancelled', { id: s.id, reason: 'ended' });
            }
            this.stopRing(s.id, inv.user);
        }
        for (const m of s.members.values()) {
            this.cancelGrace(s.id, m.user);
            if (this.memberOf.get(m.user) === s.id)
                this.memberOf.delete(m.user);
            this.deps.toUser(m.user, 'wt_ended', { id: s.id, reason });
        }
        this.sessions.delete(s.id);
        this.deps.log?.(`watch: ${s.id} ended (${reason})`);
    }
    // ── Plumbing ─────────────────────────────────────────────────────────────
    broadcast(s, event, payload, except) {
        for (const m of s.members.values())
            if (m.user !== except)
                this.deps.toUser(m.user, event, payload);
    }
    broadcastMembers(s) {
        const v = this.view(s);
        this.broadcast(s, 'wt_members', { id: s.id, members: v.members, invites: v.invites, serverNow: v.serverNow });
    }
    stopRing(id, user) {
        const key = `${id}:${user}`;
        this.ringTimers.get(key)?.();
        this.ringTimers.delete(key);
    }
    cancelGrace(id, user) {
        const key = `${id}:${user}`;
        this.graceTimers.get(key)?.();
        this.graceTimers.delete(key);
    }
    /** For tests and the admin panel. */
    stats() {
        let members = 0;
        for (const s of this.sessions.values())
            members += s.members.size;
        return { sessions: this.sessions.size, members };
    }
}
exports.WatchHub = WatchHub;
function lc(s) { return String(s || '').trim().toLowerCase(); }
function fail(error) { return { ok: false, error }; }
