// WatchTogether on the web — the browser twin of the Android watch/ package.
//
// The server (server/src/watch.ts) is the single source of truth for WHAT is
// playing and WHERE the host is in it; this file keeps a local player in step
// with that record, exactly as WatchManager.kt does on Android, so a browser
// and a phone can watch together:
//
//   idle ──start()──▶ outgoing ──a guest joins──▶ active ──leave/end/kick──▶ idle
//   idle ──wt_incoming──▶ incoming ──accept()──▶ active
//
// Same wire, same rules: the sync decisions below (Sync) are a line-for-line
// port of WatchSync.kt, so a guest on the web follows a host on a phone — and
// the other way round — by the same thresholds.
//
// Players: a plain <video> for direct media, and YouTube's IFrame player for
// YouTube (the only permitted way to play it), with its own interface hidden
// and the frame made untouchable, so every control on screen is ours.
//
// Voice is LiveKit (vendored /livekit-client.js, loaded only when a session
// starts). It is an addition, never a condition: if LiveKit can't be reached
// the video stays in sync and the rail says "No voice".

(function () {
  const nm = (u) => (window.AllineName ? window.AllineName(u) : u);
  "use strict";

  const TICK_MS = 2000;     // the host's heartbeat
  const FOLLOW_MS = 1000;   // how often a following guest re-checks drift
  const SKIP = 10;
  const V = (document.currentScript && /[?&]v=([^&]+)/.exec(document.currentScript.src) || [])[1] || "";

  // ═══ Sync rules — port of WatchSync.kt (unit-tested there as WatchSyncTest) ═══

  const FOLLOWING = "following", INDEPENDENT = "independent";
  const Sync = {
    SEEK_NATIVE: 0.6,   // beyond this a following guest is re-seeked, not nudged
    SEEK_YOUTUBE: 1.2,  // YouTube seeks are coarser and slower
    IN_SYNC: 0.12,      // below this, drift is noise
    NUDGE: 0.05,        // small drift is closed by playing 5 % faster/slower
    SNAP: 0.25,         // an action landing this close needs no seek

    /** A host action arrived (play, pause, seek, skip, first_join). */
    onHostAction(action, delta, hostPos, hostPlaying, localPos, localPlaying, mode, duration) {
      const steps = [];
      const clamp = (x) => Math.max(0, Math.min(x, duration > 0 ? duration : Infinity));
      const playState = () => {
        if (hostPlaying && !localPlaying) steps.push({ play: true });
        if (!hostPlaying && localPlaying) steps.push({ pause: true });
      };
      if (mode === FOLLOWING || action === "seek" || action === "first_join") {
        if (Math.abs(localPos - hostPos) > Sync.SNAP) steps.push({ seek: clamp(hostPos) });
        steps.push({ rate: 1 });
        playState();
        return { steps, mode: FOLLOWING };
      }
      // Independent: the action, applied where THEY are.
      if (action === "pause" && localPlaying) steps.push({ pause: true });
      if (action === "play" && !localPlaying) steps.push({ play: true });
      if (action === "skip" && delta) steps.push({ seek: clamp(localPos + delta) });
      return { steps, mode: INDEPENDENT };
    },

    /** The host's heartbeat. Only following guests are corrected. */
    onTick(hostPos, hostPlaying, localPos, localPlaying, localBuffering, mode, youtube, rate) {
      if (mode !== FOLLOWING) return [];
      const steps = [];
      if (hostPlaying && !localPlaying && !localBuffering) steps.push({ play: true });
      if (!hostPlaying && localPlaying) steps.push({ pause: true });
      const drift = localPos - hostPos;   // ahead (+) or behind (−)
      const threshold = youtube ? Sync.SEEK_YOUTUBE : Sync.SEEK_NATIVE;
      if (localBuffering) {
        // Don't fight a player that is still buffering — it reports a stale
        // position and we'd seek it back into the same stall.
      } else if (Math.abs(drift) > threshold || (!hostPlaying && Math.abs(drift) > Sync.SNAP)) {
        steps.push({ seek: hostPos });
        if (rate !== 1) steps.push({ rate: 1 });
      } else if (youtube) {
        // YouTube rates are too coarse to nudge.
      } else if (Math.abs(drift) > Sync.IN_SYNC && hostPlaying) {
        const want = drift > 0 ? 1 - Sync.NUDGE : 1 + Sync.NUDGE;
        if (rate !== want) steps.push({ rate: want });
      } else if (rate !== 1) {
        steps.push({ rate: 1 });
      }
      return steps;
    },

    /** The pill naming what the host just did; null for the one who did it. */
    pillFor(action, delta, by, me, hostPos, isHost) {
      if (String(by).toLowerCase() === String(me).toLowerCase() && action !== "first_join") return null;
      switch (action) {
        case "pause": return "Host paused";
        case "play": return "Host resumed";
        case "skip": {
          const d = Math.trunc(delta || 0);
          return d >= 0 ? "Host skipped +" + d + "s" : "Host went back " + (-d) + "s";
        }
        case "seek": return "Host jumped to " + fmt(hostPos);
        case "first_join": return isHost ? nm(by) + " joined — paused so you start together" : "Paused so you start together";
        default: return null;
      }
    },

    inSync(localPos, hostPos, youtube) {
      return Math.abs(localPos - hostPos) <= (youtube ? Sync.SEEK_YOUTUBE : Sync.SEEK_NATIVE);
    },
  };

  /** Where the host is at server time `now`: pos was true at `at`. */
  function positionAt(pb, now, duration) {
    let p = pb.pos + (pb.playing ? Math.max(0, now - pb.at) / 1000 * (pb.rate || 1) : 0);
    if (p < 0) p = 0;
    if (duration > 0 && p > duration) p = duration;
    return p;
  }

  /** "1:05" / "1:02:05". */
  function fmt(sec) {
    const t = !isFinite(sec) || sec < 0 ? 0 : Math.floor(sec);
    const h = Math.floor(t / 3600), m = Math.floor((t % 3600) / 60), s = t % 60;
    const ss = String(s).padStart(2, "0");
    return h > 0 ? h + ":" + String(m).padStart(2, "0") + ":" + ss : m + ":" + ss;
  }

  // ═══ Wire models (mirror WatchModels.kt) ═══

  function mediaFrom(o) {
    if (!o || (o.type !== "native" && o.type !== "youtube") || !o.src) return null;
    return {
      type: o.type,
      src: String(o.src),
      title: o.title || "Video",
      poster: /^https?:/.test(o.poster || "") ? o.poster : null,
      page: /^https?:/.test(o.page || "") ? o.page : null,
      duration: o.duration > 0 ? Number(o.duration) : null,
    };
  }
  function playbackFrom(o) {
    if (!o) return null;
    return {
      playing: !!o.playing,
      pos: Number(o.pos) || 0,
      at: Number(o.at) || 0,
      rate: Number(o.rate) > 0 ? Number(o.rate) : 1,
    };
  }
  function membersFrom(a) {
    return (Array.isArray(a) ? a : []).filter((m) => m && m.user).map((m) => ({
      user: String(m.user).toLowerCase(), role: m.role || "guest", online: m.online !== false, hostMuted: !!m.hostMuted,
    }));
  }
  function invitesFrom(a) {
    return (Array.isArray(a) ? a : []).filter((i) => i && i.user).map((i) => ({ user: String(i.user).toLowerCase(), state: i.state }));
  }
  function snapshotFrom(o) {
    if (!o || !o.id) return null;
    const media = mediaFrom(o.media), playback = playbackFrom(o.playback);
    if (!media || !playback) return null;
    return {
      id: o.id, host: String(o.host || "").toLowerCase(), media, playback,
      members: membersFrom(o.members), invites: invitesFrom(o.invites),
      serverNow: Number(o.serverNow) || Date.now(),
      queue: queueFrom(o.queue),
      // Servers without a lobby never send it: those sessions already play.
      started: o.started !== false,
    };
  }
  function queueFrom(a) { return Array.isArray(a) ? a.map(mediaFrom).filter(Boolean) : []; }
  function voiceFrom(o) {
    return o && /^wss?:/.test(o.url || "") && o.token ? { url: o.url, token: o.token } : null;
  }

  // ═══ Small DOM helpers ═══

  const $ = (sel, root) => (root || document).querySelector(sel);
  function el(tag, cls, html) {
    const e = document.createElement(tag);
    if (cls) e.className = cls;
    if (html != null) e.innerHTML = html;
    return e;
  }
  function esc(s) {
    return String(s == null ? "" : s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
  }
  const ico = (name, size) => (typeof sfIcon === "function" ? sfIcon(name, size ? { size } : undefined) : "");

  const PALETTE = ["#FF2D55", "#5856D6", "#4CD964", "#FF9500", "#8E8E93", "#FFCC00", "#007AFF", "#5AC8FA", "#AF52DE"];
  function colorFor(n) {
    let h = 0;
    for (let i = 0; i < n.length; i++) h = (Math.imul(31, h) + n.charCodeAt(i)) | 0;
    return PALETTE[Math.abs(h) % PALETTE.length];
  }
  const avatarUrls = {};
  /** A round avatar for `user` — the initial now, the picture once it resolves. */
  function avatar(user, cls) {
    const a = el("div", "wt-av " + (cls || ""));
    a.style.background = colorFor(user);
    a.textContent = (user || "?").charAt(0).toUpperCase();
    const paint = (url) => {
      if (!url) return;
      a.textContent = "";
      a.style.background = "#222 center / cover no-repeat url('" + String(url).replace(/'/g, "%27") + "')";
    };
    if (avatarUrls[user] !== undefined) paint(avatarUrls[user]);
    else if (opts.avatar) {
      Promise.resolve(opts.avatar(user)).then((u) => { avatarUrls[user] = u || null; paint(u); }).catch(() => {});
    }
    return a;
  }

  function loadScript(src) {
    return new Promise((resolve, reject) => {
      const s = document.createElement("script");
      s.src = src;
      s.async = true;
      s.onload = () => resolve();
      s.onerror = () => reject(new Error("load " + src));
      document.head.appendChild(s);
    });
  }

  // ═══ Players ═══
  //
  // Both expose the same surface as WatchPlayer.kt: state, positionNow(),
  // play(), pause(), seekTo(), setRate(), release(), plus `el` to mount.
  // `onChange` fires whenever state changes, so the screen can repaint.

  function baseState() {
    return { pos: 0, dur: 0, playing: false, buffering: true, ready: false, ended: false, error: null, aspect: 16 / 9, rate: 1, blocked: false };
  }

  /** Direct media in a <video>. */
  function NativePlayer(src, onChange) {
    const v = el("video", "wt-video");
    v.playsInline = true;
    v.setAttribute("playsinline", "");
    v.preload = "auto";
    v.controls = false;
    v.disablePictureInPicture = true;
    v.src = src;
    const st = baseState();
    let released = false;
    const poll = () => {
      if (released) return;
      st.pos = v.currentTime || 0;
      st.dur = isFinite(v.duration) && v.duration > 0 ? v.duration : 0;
      st.playing = !v.paused && !v.ended;
      st.ended = v.ended;
      st.rate = v.playbackRate;
      onChange();
    };
    v.addEventListener("loadedmetadata", () => {
      if (v.videoWidth && v.videoHeight) st.aspect = v.videoWidth / v.videoHeight;
      poll();
    });
    v.addEventListener("canplay", () => { st.ready = true; st.buffering = false; poll(); });
    v.addEventListener("waiting", () => { st.buffering = true; poll(); });
    v.addEventListener("playing", () => { st.buffering = false; st.ready = true; poll(); });
    ["pause", "play", "ended", "ratechange", "seeked", "timeupdate", "durationchange"].forEach((e) => v.addEventListener(e, poll));
    v.addEventListener("error", () => {
      const code = v.error && v.error.code;
      st.buffering = false;
      st.error = code === 4 ? "This browser can’t play that video format"
        : code === 2 ? "Couldn’t reach the video — check your connection"
        : "The video couldn’t be played";
      onChange();
    });
    return {
      el: v, state: st, youtube: false,
      positionNow: () => (released ? 0 : v.currentTime || 0),
      play() {
        if (released) return;
        if (v.ended) v.currentTime = 0;
        const p = v.play();
        if (p && p.catch) p.catch((e) => {
          // A browser that won't play sound without a click: play muted now
          // and offer the click, rather than sit on a frozen frame.
          if (e && e.name === "NotAllowedError" && !v.muted) {
            v.muted = true;
            st.blocked = true;
            onChange();
            v.play().catch(() => {});
          }
        });
      },
      pause() { if (!released) v.pause(); },
      seekTo(s) { if (!released) { try { v.currentTime = Math.max(0, s); } catch (_) {} } },
      setRate(r) { if (!released) v.playbackRate = r; },
      setVolume(x) { if (!released) v.volume = Math.max(0, Math.min(1, x)); },
      /** Called from a click: sound on, and play if it should be. */
      unlock(shouldPlay) { v.muted = false; st.blocked = false; if (shouldPlay) v.play().catch(() => {}); onChange(); },
      release() {
        if (released) return;
        released = true;
        try { v.pause(); v.removeAttribute("src"); v.load(); } catch (_) {}
        v.remove();
      },
    };
  }

  let ytApi = null;
  function youtubeApi() {
    if (window.YT && window.YT.Player) return Promise.resolve(window.YT);
    if (ytApi) return ytApi;
    ytApi = new Promise((resolve, reject) => {
      const prev = window.onYouTubeIframeAPIReady;
      window.onYouTubeIframeAPIReady = () => { if (typeof prev === "function") prev(); resolve(window.YT); };
      loadScript("https://www.youtube.com/iframe_api").catch((e) => { ytApi = null; reject(e); });
    });
    return ytApi;
  }

  /** YouTube's IFrame player with all of its own interface hidden. */
  function YouTubePlayer(videoId, onChange) {
    const box = el("div", "wt-yt");
    const mount = el("div");
    box.appendChild(mount);
    const st = baseState();
    let player = null, ready = false, released = false, lastTime = 0, poller = null;
    /** The last thing asked of it — the autoplay check must not undo a pause. */
    let wantPlay = false;
    const pending = [];
    const run = (fn) => { if (released) return; if (!ready) pending.push(fn); else fn(); };

    youtubeApi().then((YT) => {
      if (released) return;
      player = new YT.Player(mount, {
        videoId, width: "100%", height: "100%",
        playerVars: {
          controls: 0, disablekb: 1, fs: 0, rel: 0, iv_load_policy: 3, playsinline: 1,
          modestbranding: 1, cc_load_policy: 0, enablejsapi: 1, origin: location.origin,
        },
        events: {
          onReady: () => {
            if (released) return;
            ready = true;
            st.ready = true;
            st.buffering = false;
            st.dur = player.getDuration() || 0;
            pending.splice(0).forEach((f) => f());
            onChange();
          },
          onStateChange: (e) => {
            // -1 unstarted, 0 ended, 1 playing, 2 paused, 3 buffering, 5 cued
            st.playing = e.data === 1;
            st.buffering = e.data === 3;
            st.ended = e.data === 0;
            if (e.data === 1) st.blocked = st.blocked && player.isMuted();
            onChange();
          },
          onError: (e) => {
            st.buffering = false;
            st.error = e.data === 101 || e.data === 150 ? "The owner of this video doesn’t allow it to be played outside YouTube"
              : e.data === 100 ? "This YouTube video was removed or made private"
              : e.data === 152 || e.data === 153 ? "YouTube refused to play this video here"
              : "YouTube couldn’t play this video";
            onChange();
          },
          onPlaybackRateChange: (e) => { st.rate = e.data; },
        },
      });
      poller = setInterval(() => {
        if (!player || !ready || !player.getCurrentTime) return;
        lastTime = player.getCurrentTime() || 0;
        st.pos = lastTime;
        const d = player.getDuration() || 0;
        if (d > 0) st.dur = d;
      }, 250);
    }).catch(() => {
      st.buffering = false;
      st.error = "Couldn’t load YouTube — check your connection";
      onChange();
    });

    return {
      el: box, state: st, youtube: true,
      positionNow: () => lastTime,
      play() {
        wantPlay = true;
        run(() => {
          player.playVideo();
          // Autoplay with sound refused: YouTube just doesn't start. Play
          // muted and offer the click, as the native player does.
          setTimeout(() => {
            if (released || !player || !wantPlay || st.playing || st.buffering) return;
            if (player.getPlayerState && player.getPlayerState() !== 1 && !player.isMuted()) {
              player.mute();
              st.blocked = true;
              player.playVideo();
              onChange();
            }
          }, 1200);
        });
      },
      pause() { wantPlay = false; run(() => player.pauseVideo()); },
      seekTo(s) { lastTime = s; run(() => player.seekTo(Math.max(0, s), true)); },
      setRate(r) {
        // YouTube takes quarter steps only; nudges are done with seeks instead.
        run(() => player.setPlaybackRate(Math.max(0.25, Math.min(2, Math.round(r * 4) / 4))));
      },
      setVolume(x) { run(() => player.setVolume(Math.round(Math.max(0, Math.min(1, x)) * 100))); },
      unlock(shouldPlay) {
        run(() => { player.unMute(); st.blocked = false; if (shouldPlay) player.playVideo(); onChange(); });
      },
      release() {
        if (released) return;
        released = true;
        clearInterval(poller);
        try { player && player.destroy(); } catch (_) {}
        box.remove();
      },
    };
  }

  function createPlayer(media, onChange) {
    return media.type === "youtube" ? YouTubePlayer(media.src, onChange) : NativePlayer(media.src, onChange);
  }

  // ═══ Voice (LiveKit) ═══

  const Voice = {
    room: null,
    connected: false,
    micOn: false,
    speaking: new Set(),
    failure: null,
    gen: 0,

    async connect(creds, wantMic) {
      this.disconnect();
      const gen = ++this.gen;
      try {
        if (!window.LivekitClient) await loadScript("/livekit-client.js" + (V ? "?v=" + V : ""));
      } catch (_) { this.failure = "Voice unavailable"; render(); return; }
      if (gen !== this.gen) return;
      const LK = window.LivekitClient;
      const room = new LK.Room({
        audioCaptureDefaults: { echoCancellation: true, noiseSuppression: true, autoGainControl: true },
      });
      this.room = room;
      const sinks = ui.sinks;
      room
        .on(LK.RoomEvent.ActiveSpeakersChanged, (sp) => {
          this.speaking = new Set(sp.map((p) => String(p.identity || "").toLowerCase()));
          renderSpeaking();
          updateDuck();
        })
        .on(LK.RoomEvent.TrackSubscribed, (track) => {
          if (track.kind === "audio") sinks.appendChild(track.attach());
        })
        .on(LK.RoomEvent.TrackUnsubscribed, (track) => { track.detach().forEach((e) => e.remove()); })
        .on(LK.RoomEvent.Reconnecting, () => { this.connected = false; renderRail(); })
        .on(LK.RoomEvent.Reconnected, () => { this.connected = true; this.failure = null; renderRail(); })
        .on(LK.RoomEvent.Disconnected, () => { this.connected = false; this.speaking = new Set(); renderRail(); });
      try {
        await room.connect(creds.url, creds.token, { autoSubscribe: true });
        if (gen !== this.gen) { room.disconnect(); return; }
        this.connected = true;
        this.failure = null;
        if (wantMic) await this.setMic(true);
      } catch (e) {
        if (gen !== this.gen) return;
        console.warn("[watch] voice unavailable:", e && e.message);
        this.connected = false;
        this.failure = "Voice unavailable";
      }
      renderRail();
    },

    async setMic(on) {
      const r = this.room;
      if (!r) return;
      try {
        await r.localParticipant.setMicrophoneEnabled(on);
        this.micOn = on;
      } catch (_) {
        this.micOn = false;
        if (on) toast("Allow the microphone to talk while you watch");
      }
      renderRail();
    },

    /** Remote audio needs a click in some browsers; any click inside WT gives one. */
    startAudio() {
      const r = this.room;
      if (r && r.canPlaybackAudio === false) r.startAudio().catch(() => {});
    },

    disconnect() {
      this.gen++;
      const r = this.room;
      this.room = null;
      if (r) { try { r.disconnect(); } catch (_) {} }
      if (ui.sinks) ui.sinks.innerHTML = "";
      this.connected = false;
      this.micOn = false;
      this.speaking = new Set();
      this.failure = null;
    },
  };

  // ═══ State ═══

  let opts = {};
  let socket = null;
  let me = "";
  /** { kind: "idle" } | { kind: "outgoing", peer, media, status, failed } | { kind: "incoming", ... } | { kind: "active", id } */
  let phase = { kind: "idle" };
  /** { id, host, media, playback, members, invites } */
  let live = null;
  let mode = FOLLOWING;
  let player = null;
  let voiceCreds = null;
  let wantMic = true;
  let clockOffset = 0;
  let bestRtt = Infinity;
  let tickTimer = null, followTimer = null, uiTimer = null;
  let accepting = null;
  /**
   * Host only: whether the host MEANS the video to be playing, kept apart from
   * what the player happens to be doing — a player can be stopped by something
   * other than the host. Guests are pulled back by followStep(); this is the
   * host's equivalent (same as WatchManager.kt).
   */
  let hostWantsPlaying = false;
  let lastHostRepair = 0;

  const serverNow = () => Date.now() + clockOffset;
  const isHost = () => !!live && live.host === me;

  function hostPosition() {
    if (!live) return 0;
    return positionAt(live.playback, serverNow(), live.media.duration || (player && player.state.dur) || 0);
  }

  function toast(msg) { if (opts.toast) opts.toast(msg); }

  // ── Wire ──────────────────────────────────────────────────────────────────

  /** Emit with an ack; an "untrusted device" refusal is re-proved and retried once. */
  function emit(event, body, onAck) {
    const raw = (cb) => {
      if (!socket || !socket.connected) { if (cb) setTimeout(() => cb(null), 0); return; }
      if (!cb) { socket.emit(event, body); return; }
      if (socket.timeout) socket.timeout(10000).emit(event, body, (err, r) => cb(err ? null : r));
      else socket.emit(event, body, (r) => cb(r));
    };
    if (!onAck) return raw(null);
    raw((r) => {
      if (!r || r.error !== "untrusted device") return onAck(r);
      if (opts.reprove) { try { opts.reprove(); } catch (_) {} }
      setTimeout(() => raw(onAck), 1500);
    });
  }

  function adoptClock(server) {
    if (bestRtt === Infinity && server > 0) clockOffset = server - Date.now();
  }
  /** Three round trips; keep the fastest — its half-RTT error is smallest. */
  function measureClock() {
    bestRtt = Infinity;
    let n = 0;
    const once = () => {
      const t0 = Date.now();
      emit("wt_time", {}, (r) => {
        const t1 = Date.now();
        if (r && r.serverNow && t1 - t0 < bestRtt) { bestRtt = t1 - t0; clockOffset = r.serverNow - (t0 + t1) / 2; }
      });
      if (++n < 3) setTimeout(once, 400);
    };
    once();
  }

  // ── Starting ──────────────────────────────────────────────────────────────

  function start(peer, media) {
    const to = String(peer || "").toLowerCase();
    if (!to || !media) return;
    if (phase.kind !== "idle") cleanup(true);
    phase = { kind: "outgoing", peer: to, media, status: "Ringing…", failed: false };
    renderAll();
    emit("wt_create", { to, media }, (r) => {
      if (phase.kind !== "outgoing") return;
      if (!r || !r.ok) {
        phase = Object.assign({}, phase, { status: outgoingError(r && r.error), failed: true });
        renderAll();
        return;
      }
      voiceCreds = voiceFrom(r.voice);
      const snap = snapshotFrom(r.session);
      if (snap) { adoptClock(snap.serverNow); live = liveOf(snap); }
    });
  }

  function outgoingError(e) {
    if (e === "busy") return "Already watching something";
    if (e === "unavailable") return "Not available right now";
    if (!e) return "Couldn’t reach Alline — check your connection";
    return e;
  }

  function cancelOutgoing() {
    if (phase.kind !== "outgoing") return;
    if (live) emit("wt_cancel_invite", { id: live.id, to: phase.peer });
    cleanup(true);
  }

  const liveOf = (s) => ({ id: s.id, host: s.host, media: s.media, playback: s.playback, members: s.members, invites: s.invites, queue: s.queue || [], started: s.started !== false });

  // ── Being invited ─────────────────────────────────────────────────────────

  function onIncoming(o) {
    if (!o || !o.id || phase.kind !== "idle") return;   // busy: let it ring out
    const m = o.media || {};
    if (o.serverNow) adoptClock(o.serverNow);
    phase = {
      kind: "incoming", id: o.id, from: String(o.from || "").toLowerCase(),
      title: m.title || "a video", poster: /^https?:/.test(m.poster || "") ? m.poster : null, youtube: m.type === "youtube",
    };
    ring(true);
    notifyIfHidden(phase);
    renderAll();
  }

  function onIncomingCancelled(o) {
    if (!o || phase.kind !== "incoming" || phase.id !== o.id || accepting === o.id) return;
    ring(false);
    const from = phase.from;
    phase = { kind: "idle" };
    renderAll();
    if (o.reason === "missed") toast("Missed WatchTogether from @" + from);
  }

  function accept() {
    if (phase.kind !== "incoming") return;
    const id = phase.id;
    accepting = id;
    ring(false);
    Voice.startAudio();
    emit("wt_accept", { id }, (r) => {
      accepting = null;
      if (!r || !r.ok) {
        phase = { kind: "idle" };
        renderAll();
        toast((r && r.error) || "Couldn’t join — check your connection");
        return;
      }
      const snap = snapshotFrom(r.session);
      if (!snap) { phase = { kind: "idle" }; renderAll(); return; }
      voiceCreds = voiceFrom(r.voice);
      activate(snap);
    });
  }

  function decline() {
    if (phase.kind !== "incoming") return;
    const id = phase.id;
    ring(false);
    phase = { kind: "idle" };
    renderAll();
    if (socket && socket.connected) emit("wt_decline", { id });
    else if (opts.api) opts.api.postAuth("/watch/" + encodeURIComponent(id) + "/decline", {}).catch(() => {});
  }

  let ringAudio = null;
  function ring(on) {
    try {
      if (on) {
        const file = opts.ringtone ? opts.ringtone() : "/sounds/ringtone.wav";
        ringAudio = ringAudio || new Audio(file);
        ringAudio.loop = true;
        ringAudio.currentTime = 0;
        ringAudio.play().catch(() => {});
      } else if (ringAudio) {
        ringAudio.pause();
        ringAudio.currentTime = 0;
      }
    } catch (_) {}
  }

  function notifyIfHidden(p) {
    if (!document.hidden || typeof Notification === "undefined" || Notification.permission !== "granted") return;
    try {
      const n = new Notification("WatchTogether", { body: nm(p.from) + " invited you to watch " + p.title, tag: "wt-" + p.id });
      n.onclick = () => { window.focus(); n.close(); };
    } catch (_) {}
  }

  // ── The session ───────────────────────────────────────────────────────────

  function activate(snap) {
    adoptClock(snap.serverNow);
    live = liveOf(snap);
    mode = FOLLOWING;
    hostWantsPlaying = snap.playback.playing;
    phase = { kind: "active", id: snap.id };
    measureClock();
    if (voiceCreds) Voice.connect(voiceCreds, wantMic);
    else Voice.failure = "Voice unavailable";
    if (!player && live.started) attachPlayer(createPlayer(live.media, onPlayerChange));
    startLoops();
    renderAll();
  }

  function attachPlayer(p) {
    if (player === p) return;
    if (player) player.release();
    player = p;
    ui.stage.innerHTML = "";
    ui.stage.appendChild(p.el);
    if (!live) return;
    const hostPos = hostPosition();
    if (hostPos > 0.5) p.seekTo(hostPos);
    if (live.playback.playing) p.play(); else p.pause();
  }

  // ── Controls (host: everyone; guest: only themselves) ─────────────────────

  function togglePlay() {
    if (!player) return;
    if (player.state.playing) act("pause"); else act("play");
  }
  function skip(by) {
    if (!player) return;
    const dur = player.state.dur > 0 ? player.state.dur : Infinity;
    const to = Math.max(0, Math.min(player.positionNow() + by, dur));
    act("skip", to, by);
  }
  const seekTo = (s) => act("seek", s);

  /** Apply locally, then — only if we are the host — tell everyone. */
  function act(action, pos, delta) {
    const p = player;
    if (!p || !live) return;
    if (isHost()) {
      if (action === "play") hostWantsPlaying = true;
      if (action === "pause") hostWantsPlaying = false;
    }
    if (action === "play") p.play();
    else if (action === "pause") p.pause();
    else p.seekTo(pos);
    if (!isHost()) { mode = INDEPENDENT; renderControls(); return; }
    const now = pos != null ? pos : p.positionNow();
    const playing = action === "play" ? true : action === "pause" ? false : p.state.playing || hostWantsPlaying;
    // Optimistic: the host's own record moves now, not one round trip later.
    live.playback = { playing, pos: now, at: serverNow(), rate: live.playback.rate };
    const body = { id: live.id, action, pos: now, playing };
    if (delta != null) body.delta = delta;
    emit("wt_control", body, (r) => {
      if (!r || !r.ok) toast((r && r.error) || "That didn’t reach everyone");
    });
    renderControls();
  }

  /** The "sync with host" marker: back onto the host's exact frame. */
  function syncToHost() {
    if (!player || !live) return;
    player.seekTo(hostPosition());
    player.setRate(1);
    if (live.playback.playing) player.play(); else player.pause();
    mode = FOLLOWING;
    renderControls();
  }

  // ── People ────────────────────────────────────────────────────────────────

  function invite(user, done) {
    if (!live) return;
    emit("wt_invite", { id: live.id, to: String(user).toLowerCase() }, (r) => {
      done && done(r && r.ok ? null : outgoingError(r && r.error));
    });
  }
  function kick(user) {
    if (!live) return;
    emit("wt_kick", { id: live.id, user }, (r) => { if (!r || !r.ok) toast((r && r.error) || "Couldn’t remove them"); });
  }
  function hostMute(user, muted) {
    if (live) emit("wt_mute", { id: live.id, user, muted });
  }

  function leave() {
    if (live) emit("wt_leave", { id: live.id });
    cleanup(false);
  }
  function endForEveryone() {
    if (live) emit("wt_end", { id: live.id });
    cleanup(false);
  }

  // ── Server events ─────────────────────────────────────────────────────────

  function onState(o) {
    if (!o || !live || o.id !== live.id) return;
    const pb = playbackFrom(o.playback);
    if (!pb) return;
    if (o.serverNow) adoptClock(o.serverNow);
    live.playback = pb;
    const action = o.action || "";
    const by = String(o.by || "").toLowerCase();
    const delta = typeof o.delta === "number" ? o.delta : null;
    const hostPos = positionAt(pb, serverNow(), live.media.duration);
    if (action === "first_join") hostWantsPlaying = pb.playing;
    // The host's own actions were applied locally already; only a join
    // (which the server performs for them) needs applying here.
    if (player && (!isHost() || action === "first_join")) {
      const d = Sync.onHostAction(action, delta, hostPos, pb.playing, player.positionNow(), player.state.playing, mode, live.media.duration);
      apply(d.steps);
      mode = d.mode;
    }
    const pill = Sync.pillFor(action, delta, by, me, hostPos, isHost());
    if (pill) showPill(pill);
    renderControls();
  }

  function onTick(o) {
    if (!o || !live || o.id !== live.id) return;
    const pb = playbackFrom(o.playback);
    if (!pb) return;
    if (o.serverNow) adoptClock(o.serverNow);
    live.playback = pb;
    followStep(false);
  }

  function onMembers(o) {
    if (!o || !live || o.id !== live.id) return;
    const members = membersFrom(o.members);
    const invites = invitesFrom(o.invites);
    const prev = new Set(live.members.map((m) => m.user));
    live.members = members;
    live.invites = invites;
    if (phase.kind === "outgoing") {
      // First guest in: the session begins for the host.
      if (members.some((m) => m.role !== "host")) {
        activate({ id: live.id, host: live.host, media: live.media, playback: live.playback, members, invites,
          serverNow: serverNow(), queue: live.queue, started: live.started });
        return;
      }
      const inv = invites.find((i) => i.user === phase.peer);
      const st = inv && inv.state;
      if (st === "missed") phase = Object.assign({}, phase, { status: "No answer", failed: true });
      if (st === "declined") phase = Object.assign({}, phase, { status: "Declined", failed: true });
      if (st === "busy") phase = Object.assign({}, phase, { status: "Already watching something", failed: true });
      renderAll();
    } else if (phase.kind === "active") {
      // Name arrivals and departures for everyone already watching.
      const now = new Set(members.map((m) => m.user));
      now.forEach((u) => { if (!prev.has(u) && u !== me) showPill(nm(u) + " joined"); });
      prev.forEach((u) => { if (!now.has(u) && u !== me) showPill(nm(u) + " left"); });
      renderRail();
      if (panel && panel.kind === "invite" && panel.refresh) panel.refresh();
    }
  }

  function onAllDeclined(o) {
    if (phase.kind !== "outgoing" || !live || !o || o.id !== live.id) return;
    phase = Object.assign({}, phase, { status: "Declined", failed: true });
    renderAll();
  }
  function onKicked(o) {
    if (!o || !live || o.id !== live.id) return;
    cleanup(false);
    toast("The host removed you from WatchTogether");
  }
  function onEnded(o) {
    if (!o || !live || o.id !== live.id) return;
    const host = live.host;
    const wasHost = host === me;
    const wasOutgoing = phase.kind === "outgoing";
    cleanup(false);
    if (!wasHost && !wasOutgoing) {
      toast(o.reason === "host_lost" ? nm(host) + " lost connection — WatchTogether ended"
        : o.reason === "host_left" || o.reason === "ended" ? nm(host) + " ended WatchTogether"
        : "WatchTogether ended");
    }
  }
  function onForceMute() {
    Voice.setMic(false);
    showPill("The host muted you");
  }

  /** Back online: re-ask for the whole session rather than trusting what we had. */
  function onReconnected() {
    if (!live || (phase.kind !== "active" && phase.kind !== "outgoing")) return;
    emit("wt_rejoin", { id: live.id }, (r) => {
      if (!r || !r.ok) {
        cleanup(false);
        toast((r && r.error) || "WatchTogether ended while you were offline");
        return;
      }
      const snap = snapshotFrom(r.session);
      if (!snap) return;
      adoptClock(snap.serverNow);
      live = liveOf(snap);
      if (!Voice.connected) { const v = voiceFrom(r.voice); if (v) { voiceCreds = v; Voice.connect(v, wantMic); } }
      followStep(true);
      renderAll();
    });
  }

  // ── Loops ─────────────────────────────────────────────────────────────────

  function startLoops() {
    stopLoops();
    tickTimer = setInterval(hostTick, TICK_MS);
    followTimer = setInterval(() => followStep(false), FOLLOW_MS);
    uiTimer = setInterval(renderControls, 250);
  }
  function stopLoops() {
    clearInterval(tickTimer); clearInterval(followTimer); clearInterval(uiTimer);
    tickTimer = followTimer = uiTimer = null;
  }

  function hostTick() {
    if (!live || !player || !isHost()) return;
    const st = player.state;
    if (!st.ready) return;
    if (st.ended) {
      // The video finished: the queue takes over, for everyone.
      if (live.queue && live.queue.length) { playNext(); return; }
      hostWantsPlaying = false;
    }
    let playing = st.playing;
    if (hostWantsPlaying && !st.playing && !st.buffering && !st.error) {
      // Stopped without the host asking: put it back, and keep telling
      // everyone it plays — it is about to again.
      if (Date.now() - lastHostRepair > 1500) {
        lastHostRepair = Date.now();
        player.play();
      }
      playing = true;
    }
    const body = { id: live.id, pos: player.positionNow(), playing };
    if (st.dur > 0) body.duration = st.dur;
    if (socket && socket.connected) socket.emit("wt_tick", body);
    // Keep our own record honest too (buffering, end of video).
    live.playback = { playing, pos: player.positionNow(), at: serverNow(), rate: live.playback.rate };
  }

  function followStep(force) {
    if (!live || !player || isHost()) return;
    if (force) mode = FOLLOWING;
    const st = player.state;
    if (!st.ready && !force) return;
    apply(Sync.onTick(hostPosition(), live.playback.playing, player.positionNow(), st.playing, st.buffering,
      mode, live.media.type === "youtube", st.rate));
  }

  function apply(steps) {
    for (const s of steps) {
      if (s.seek != null) player.seekTo(s.seek);
      else if (s.play) player.play();
      else if (s.pause) player.pause();
      else if (s.rate != null) player.setRate(s.rate);
    }
  }

  function onPlayerChange() { scheduleRender(); }

  // ── Plumbing ──────────────────────────────────────────────────────────────

  function cleanup(sendLeave) {
    if (sendLeave && live) emit("wt_leave", { id: live.id });
    stopLoops();
    if (player) player.release();
    player = null;
    Voice.disconnect();
    ring(false);
    voiceCreds = null;
    hostWantsPlaying = false;
    accepting = null;
    live = null;
    mode = FOLLOWING;
    phase = { kind: "idle" };
    if (document.fullscreenElement === ui.root) document.exitFullscreen().catch(() => {});
    closeMenus();
    closePanel();
    resetDuck();
    renderAll();
  }

  // ═══ Picker: "What do you want to watch?" ═══

  function openPicker(peer) {
    if (phase.kind !== "idle") { toast("Finish your current WatchTogether first"); return; }
    const to = String(peer || "").toLowerCase();
    if (!to) return;
    const ov = el("div", "wt-pick-ov");
    const sheet = el("div", "wt-pick");
    sheet.setAttribute("role", "dialog");
    sheet.setAttribute("aria-label", "Watch together");
    sheet.innerHTML =
      '<div class="wt-pick-head">' +
        '<div><div class="wt-pick-title">Watch together</div>' +
        '<div class="wt-pick-sub">Pick a video — @' + esc(to) + ' will be invited.</div></div>' +
        '<button class="wt-pick-x" type="button" aria-label="Close">' + ico("xmark") + "</button>" +
      "</div>" +
      '<form class="wt-pick-link">' +
        '<span class="wt-pick-lico">' + ico("link") + "</span>" +
        '<input type="url" placeholder="Paste a link — YouTube, a video, a page…" autocomplete="off" spellcheck="false" />' +
        '<button class="wt-pick-go" type="submit" disabled>Watch</button>' +
      "</form>" +
      '<div class="wt-pick-err" hidden></div>' +
      '<div class="wt-pick-sec">From Clips</div>' +
      '<div class="wt-pick-clips"><div class="wt-spin dark"></div></div>';
    ov.appendChild(sheet);
    document.body.appendChild(ov);
    requestAnimationFrame(() => ov.classList.add("show"));

    const input = $("input", sheet), go = $(".wt-pick-go", sheet), err = $(".wt-pick-err", sheet);
    let busy = false;
    const close = () => {
      ov.classList.remove("show");
      document.removeEventListener("keydown", onKey, true);
      setTimeout(() => ov.remove(), 220);
    };
    const onKey = (e) => { if (e.key === "Escape") { e.stopPropagation(); close(); } };
    document.addEventListener("keydown", onKey, true);
    ov.addEventListener("mousedown", (e) => { if (e.target === ov) close(); });
    $(".wt-pick-x", sheet).addEventListener("click", close);
    const showErr = (m) => { err.textContent = m || ""; err.hidden = !m; };
    const pick = (media) => { close(); Voice.startAudio(); start(to, media); };
    input.addEventListener("input", () => { go.disabled = !input.value.trim() || busy; showErr(null); });
    setTimeout(() => input.focus(), 60);

    // A pasted link is resolved by the server BEFORE anything rings, so "that
    // link can't be played" reaches the person choosing, not their friend.
    $("form", sheet).addEventListener("submit", async (e) => {
      e.preventDefault();
      const url = input.value.trim();
      if (!url || busy) return;
      busy = true;
      go.disabled = true;
      go.innerHTML = '<span class="wt-spin small"></span>';
      showErr(null);
      try {
        const r = await opts.api.postAuth("/watch/resolve", { url });
        const media = r && r.ok ? mediaFrom(r.media) : null;
        if (media) pick(media);
        else showErr((r && r.reason) || "That link can’t be played");
      } catch (_) {
        showErr("Couldn’t reach Alline — check your connection");
      } finally {
        busy = false;
        go.textContent = "Watch";
        go.disabled = !input.value.trim();
      }
    });

    const list = $(".wt-pick-clips", sheet);
    opts.api.get("/miniapps/com.alline.clips/shared/clips?limit=50").then((r) => {
      const items = (r && r.items) || [];
      const clips = items.map((it) => {
        const v = it && it.value;
        return v && /^https?:/.test(v.url || "") ? { id: it.id, title: v.title || "Clip", url: v.url, author: it.authorName || "" } : null;
      }).filter(Boolean);
      list.innerHTML = "";
      if (!clips.length) {
        list.appendChild(el("div", "wt-pick-empty", "No clips yet. Videos posted in the Clips mini app show up here."));
        return;
      }
      clips.forEach((c) => {
        const row = el("button", "wt-clip");
        row.type = "button";
        row.innerHTML = '<span class="wt-clip-th">' + ico("playFill") + "</span>" +
          '<span class="wt-clip-tx"><span class="wt-clip-t">' + esc(c.title) + "</span>" +
          (c.author ? '<span class="wt-clip-a">by ' + esc(c.author) + "</span>" : "") + "</span>";
        row.addEventListener("click", () => pick({ type: "native", src: c.url, title: c.title }));
        list.appendChild(row);
      });
    }).catch(() => {
      list.innerHTML = "";
      list.appendChild(el("div", "wt-pick-empty", "Couldn’t load Clips. You can still paste a link."));
    });
  }

  // ═══ The screens ═══
  //
  // Drawn to the Android watch screen's design, piece for piece: the same
  // ring screens, the same glass chrome and colours, the same rail (Messages,
  // people, Invite, your mic), the same panels sliding in from the right.

  const ui = {};
  let renderQueued = false;
  function scheduleRender() {
    if (renderQueued) return;
    renderQueued = true;
    requestAnimationFrame(() => { renderQueued = false; renderControls(); });
  }

  function build() {
    if (ui.root) return;

    // Remote voice lands here; never display:none (a hidden element is not a
    // reliable audio sink — the lesson from call.js).
    ui.sinks = el("div", "wt-sinks");
    ui.sinks.setAttribute("aria-hidden", "true");
    document.body.appendChild(ui.sinks);

    // ── Ringing: both directions share one screen, as on Android ──
    ui.ring = el("div", "wt-ring hidden");
    ui.ring.setAttribute("role", "dialog");
    document.body.appendChild(ui.ring);

    // ── Watching ──
    const root = (ui.root = el("div", "wt-root hidden"));
    root.tabIndex = -1;
    root.innerHTML =
      '<div class="wt-stage"></div>' +
      '<div class="wt-poster" hidden></div>' +
      '<div class="wt-spin big" hidden></div>' +
      '<div class="wt-error" hidden></div>' +
      '<div class="wt-hit"></div>' +
      '<button class="wt-gesture" type="button" hidden>' + ico("speakerWave") + "<span>Click for sound</span></button>" +
      '<div class="wt-ctrl">' +
        '<div class="wt-scrim top"></div><div class="wt-scrim bottom"></div>' +
        '<div class="wt-top">' +
          '<button class="wt-chrome wt-close" type="button" title="Leave" aria-label="Leave">' + ico("xmark") + "</button>" +
          '<div class="wt-titles"><div class="wt-title"></div><div class="wt-sub"></div></div>' +
          '<button class="wt-chrome wt-fs" type="button" title="Full screen (F)" aria-label="Full screen">' + ico("arrowUpLeftAndArrowDownRight") + "</button>" +
        "</div>" +
        '<div class="wt-center">' +
          '<button class="wt-skip" data-by="-10" type="button" title="Back 10 seconds (←)" aria-label="Back 10 seconds">' + ico("arrowCounterclockwise") + "<b>10</b></button>" +
          '<button class="wt-play" type="button" aria-label="Play"></button>' +
          '<button class="wt-skip" data-by="10" type="button" title="Forward 10 seconds (→)" aria-label="Forward 10 seconds">' + ico("arrowClockwise") + "<b>10</b></button>" +
        "</div>" +
        '<div class="wt-bottom">' +
          '<div class="wt-track" role="slider" aria-label="Seek" tabindex="0">' +
            '<div class="wt-rail-bg"></div><div class="wt-fill"></div><div class="wt-thumb"></div>' +
            '<button class="wt-host" type="button" title="Sync with host">' + ico("arrowClockwise") + "<span>Sync</span></button>" +
          "</div>" +
          '<div class="wt-times"><span class="wt-time"></span><span class="wt-hostat"></span></div>' +
        "</div>" +
      "</div>" +
      '<div class="wt-rail"></div>' +
      '<div class="wt-pill" aria-live="polite"></div>';
    document.body.appendChild(root);

    ui.stage = $(".wt-stage", root);
    ui.poster = $(".wt-poster", root);
    ui.spin = $(".wt-spin.big", root);
    ui.error = $(".wt-error", root);
    ui.hit = $(".wt-hit", root);
    ui.gesture = $(".wt-gesture", root);
    ui.ctrl = $(".wt-ctrl", root);
    ui.title = $(".wt-title", root);
    ui.sub = $(".wt-sub", root);
    ui.play = $(".wt-play", root);
    ui.track = $(".wt-track", root);
    ui.fill = $(".wt-fill", root);
    ui.thumb = $(".wt-thumb", root);
    ui.hostMark = $(".wt-host", root);
    ui.time = $(".wt-time", root);
    ui.hostAt = $(".wt-hostat", root);
    ui.rail = $(".wt-rail", root);
    ui.pill = $(".wt-pill", root);

    // Any click inside the session can satisfy a browser's audio gate.
    root.addEventListener("pointerdown", () => Voice.startAudio(), true);

    $(".wt-close", root).addEventListener("click", confirmLeave);
    $(".wt-fs", root).addEventListener("click", toggleFullscreen);
    ui.play.addEventListener("click", () => { touched(); togglePlay(); });
    root.querySelectorAll(".wt-skip").forEach((b) => b.addEventListener("click", () => { touched(); skip(Number(b.dataset.by)); }));
    ui.hostMark.addEventListener("click", (e) => { e.stopPropagation(); touched(); syncToHost(); });
    ui.gesture.addEventListener("click", () => {
      if (!player) return;
      player.unlock(isHost() ? hostWantsPlaying : !!(live && live.playback.playing));
      renderControls();
    });

    // The picture: a mouse click plays/pauses (the desktop convention), a tap
    // shows or hides the controls (the phone one); double-click → full screen.
    ui.hit.addEventListener("click", (e) => {
      if (e.pointerType === "touch" || e.pointerType === "pen") {
        if (controlsShown && player && player.state.playing) hideControls(); else touched();
        return;
      }
      touched();
      togglePlay();
    });
    ui.hit.addEventListener("dblclick", toggleFullscreen);
    root.addEventListener("mousemove", touched);

    // Scrubbing: drag to preview, release to seek.
    let dragging = false;
    const fracAt = (x) => {
      const r = ui.track.getBoundingClientRect();
      return Math.max(0, Math.min(1, (x - r.left) / r.width));
    };
    ui.track.addEventListener("pointerdown", (e) => {
      if (e.target.closest(".wt-host") || !player) return;
      const dur = duration();
      if (!(dur > 0)) return;
      dragging = true;
      ui.track.setPointerCapture(e.pointerId);
      ui.track.classList.add("drag");
      dragPos = fracAt(e.clientX) * dur;
      touched();
      renderControls();
    });
    ui.track.addEventListener("pointermove", (e) => {
      if (!dragging) return;
      dragPos = fracAt(e.clientX) * duration();
      touched();
      renderControls();
    });
    const end = () => {
      if (!dragging) return;
      dragging = false;
      ui.track.classList.remove("drag");
      const to = dragPos;
      dragPos = null;
      seekTo(to);
    };
    ui.track.addEventListener("pointerup", end);
    ui.track.addEventListener("pointercancel", () => { dragging = false; dragPos = null; ui.track.classList.remove("drag"); });
    ui.track.addEventListener("keydown", (e) => {
      if (e.key === "ArrowLeft" || e.key === "ArrowRight") { e.preventDefault(); e.stopPropagation(); touched(); skip(e.key === "ArrowLeft" ? -SKIP : SKIP); }
    });

    document.addEventListener("keydown", onKey);
    document.addEventListener("fullscreenchange", () => {
      const on = document.fullscreenElement === ui.root;
      const b = $(".wt-fs", ui.root);
      b.innerHTML = ico(on ? "rectangleOnRectangle" : "arrowUpLeftAndArrowDownRight");
      b.title = on ? "Exit full screen (F)" : "Full screen (F)";
    });
    window.addEventListener("beforeunload", (e) => {
      if (phase.kind === "active") { e.preventDefault(); e.returnValue = ""; }
    });
    // Leaving the page for real: tell the session, so nobody waits on a ghost.
    window.addEventListener("pagehide", () => { if (live && phase.kind === "active") emit("wt_leave", { id: live.id }); });
  }

  let dragPos = null;
  let controlsShown = true;
  let hideTimer = null;
  function touched() {
    controlsShown = true;
    ui.root.classList.remove("idle");
    clearTimeout(hideTimer);
    // Controls fade out while playing; they stay while paused or scrubbing.
    hideTimer = setTimeout(() => {
      if (player && player.state.playing && dragPos == null && !menuFor && !dialogOpen) hideControls();
    }, 3500);
  }
  function hideControls() {
    controlsShown = false;
    ui.root.classList.add("idle");
  }

  function duration() {
    return (player && player.state.dur > 0 ? player.state.dur : 0) || (live && live.media.duration) || 0;
  }

  function onKey(e) {
    if (phase.kind !== "active" || ui.root.classList.contains("hidden")) return;
    if (e.target && (/^(INPUT|TEXTAREA|SELECT)$/.test(e.target.tagName) || e.target.isContentEditable)) return;
    if (e.target && e.target.closest && e.target.closest(".wt-panel")) return;
    if (document.querySelector(".confirm-overlay") || dialogOpen) return;
    if (e.key === " " || e.key === "k" || e.key === "K") { e.preventDefault(); touched(); togglePlay(); }
    else if (e.key === "ArrowLeft" || e.key === "j" || e.key === "J") { e.preventDefault(); touched(); skip(-SKIP); }
    else if (e.key === "ArrowRight" || e.key === "l" || e.key === "L") { e.preventDefault(); touched(); skip(SKIP); }
    else if (e.key === "f" || e.key === "F") { e.preventDefault(); toggleFullscreen(); }
    else if (e.key === "m" || e.key === "M") { e.preventDefault(); toggleMic(); }
    else if (e.key === "Escape" && (menuFor || panel)) { e.preventDefault(); if (menuFor) closeMenus(); else closePanel(); }
  }

  function toggleFullscreen() {
    if (document.fullscreenElement) document.exitFullscreen().catch(() => {});
    else if (ui.root.requestFullscreen) ui.root.requestFullscreen().catch(() => {});
  }

  // ── Leaving: Android's dark glass dialog, word for word ──
  let dialogOpen = false;
  function confirmLeave() {
    if (!live) return cleanup(true);
    if (dialogOpen) return;
    const host = isHost();
    dialogOpen = true;
    const ov = el("div", "wt-dlg-ov");
    ov.innerHTML =
      '<div class="wt-dlg" role="alertdialog" aria-modal="true" tabindex="-1">' +
        '<div class="wt-dlg-t">' + (host ? "End WatchTogether?" : "Leave WatchTogether?") + "</div>" +
        '<div class="wt-dlg-b">' + (host
          ? "You’re the host — ending it stops the video and voice for everyone."
          : "The others keep watching. You can rejoin if the host invites you again.") + "</div>" +
        '<div class="wt-dlg-a">' +
          '<button class="wt-dlg-btn" type="button">Cancel</button>' +
          '<button class="wt-dlg-btn danger" type="button">' + (host ? "End for all" : "Leave") + "</button>" +
        "</div>" +
      "</div>";
    ui.root.appendChild(ov);
    requestAnimationFrame(() => ov.classList.add("show"));
    const [cancel, ok] = ov.querySelectorAll(".wt-dlg-btn");
    const close = () => {
      dialogOpen = false;
      document.removeEventListener("keydown", key, true);
      ov.classList.remove("show");
      setTimeout(() => ov.remove(), 200);
    };
    const key = (e) => {
      if (e.key === "Escape") { e.preventDefault(); e.stopPropagation(); close(); }
      if (e.key === "Enter") { e.preventDefault(); e.stopPropagation(); ok.click(); }
    };
    document.addEventListener("keydown", key, true);
    ov.addEventListener("click", (e) => { if (e.target === ov) close(); });
    cancel.addEventListener("click", close);
    ok.addEventListener("click", () => { close(); if (host) endForEveryone(); else leave(); });
    setTimeout(() => ov.querySelector(".wt-dlg").focus({ preventScroll: true }), 30);
  }

  function toggleMic() {
    if (!Voice.room) { toast(Voice.failure || "Voice is still connecting"); return; }
    wantMic = !Voice.micOn;
    Voice.setMic(!Voice.micOn);
  }

  // ── Render ────────────────────────────────────────────────────────────────

  function renderAll() {
    build();
    renderRing();
    const active = phase.kind === "active" && !!live && live.started;
    if (active !== !ui.root.classList.contains("hidden")) {
      ui.root.classList.toggle("hidden", !active);
      if (active) { touched(); setTimeout(() => ui.root.focus({ preventScroll: true }), 30); }
    }
    document.documentElement.classList.toggle("wt-open", active || phase.kind !== "idle");
    if (active) { renderControls(); renderRail(); }
  }

  /** The 16:9 video card both ring screens show (Android's VideoCard). */
  function videoCard(title, poster, youtube) {
    const card = el("div", "wt-vcard");
    const pic = el("div", "wt-vcard-pic");
    if (poster) {
      const img = el("img");
      img.alt = "";
      img.src = poster;
      img.onerror = () => { img.remove(); pic.insertAdjacentHTML("beforeend", ico("playFill")); };
      pic.appendChild(img);
    } else {
      pic.innerHTML = ico("playFill");
    }
    if (youtube) pic.appendChild(el("span", "wt-yt-badge", "YouTube"));
    card.appendChild(pic);
    card.appendChild(el("div", "wt-vcard-t", esc(title)));
    return card;
  }

  function ringButton(icon, label, cls, onClick) {
    const wrap = el("div", "wt-rbtn");
    const b = el("button", "wt-rbtn-c " + cls, ico(icon));
    b.type = "button";
    b.setAttribute("aria-label", label);
    b.addEventListener("click", onClick);
    wrap.appendChild(b);
    wrap.appendChild(el("div", "wt-rbtn-l", esc(label)));
    return wrap;
  }

  /** Ringing someone, or being rung — Android's two ring screens. */
  function renderRing() {
    const box = ui.ring;
    const room = phase.kind === "outgoing" || (phase.kind === "active" && !!live && !live.started);
    if (room) {
      const fresh = box.classList.contains("hidden") || !box.classList.contains("wt-wait");
      box.dataset.key = "room";
      renderWaitingRoom(box);
      ambientOn();
      box.classList.toggle("anim", fresh);
      box.classList.remove("hidden");
      return;
    }
    ambientOff();
    if (ui.rail && ui.root && ui.rail.parentNode !== ui.root) {
      if (panel) closePanel();
      ui.root.appendChild(ui.rail);
    }
    waitQueueEl = null; waitColEl = null; waitAdding = null; waitBusy = null; waitError = null; waitQueueSig = "";
    box.classList.remove("wt-wait");
    const out = false, inc = phase.kind === "incoming";
    if (!out && !inc) {
      if (!box.classList.contains("hidden")) { box.classList.add("hidden"); box.innerHTML = ""; box.dataset.key = ""; }
      return;
    }
    const peer = out ? phase.peer : phase.from;
    const key = phase.kind + "|" + peer + "|" + (out ? phase.status + "|" + phase.failed : phase.id);
    if (box.dataset.key === key) return;
    const fresh = box.classList.contains("hidden") || !box.dataset.key.startsWith(phase.kind + "|");
    box.dataset.key = key;

    const title = out ? phase.media.title : phase.title;
    const poster = out ? phase.media.poster : phase.poster;
    const youtube = out ? phase.media.type === "youtube" : phase.youtube;

    box.innerHTML = "";
    const bg = el("div", "wt-ring-bg");
    if (poster) bg.style.backgroundImage = "url('" + poster.replace(/'/g, "%27") + "')";
    box.appendChild(bg);
    box.appendChild(el("div", "wt-ring-shade"));
    const col = el("div", "wt-ring-col");
    col.appendChild(avatar(peer, "xl wt-av-ring"));
    col.appendChild(el("div", "wt-ring-name", esc(nm(peer))));
    const status = out
      ? (phase.failed ? esc(phase.status) : esc(phase.status.replace(/…$/, "")) + '<span class="wt-dots"><i></i><i></i><i></i></span>')
      : "wants to watch together";
    col.appendChild(el("div", "wt-ring-status" + (out && phase.failed ? " failed" : ""), status));
    col.appendChild(videoCard(title, poster, youtube));
    col.appendChild(el("div", "wt-ring-gap"));
    const row = el("div", "wt-ring-btns");
    if (out) {
      row.appendChild(ringButton("xmark", phase.failed ? "Close" : "Cancel", "red", cancelOutgoing));
    } else {
      row.appendChild(ringButton("xmark", "Decline", "red", decline));
      row.appendChild(ringButton("playFill", "Join", "green", accept));
    }
    col.appendChild(row);
    box.appendChild(col);
    box.classList.toggle("anim", fresh);
    box.classList.remove("hidden");
  }

  function renderControls() {
    if (!ui.root || phase.kind !== "active" || !live) return;
    const st = player ? player.state : baseState();
    const host = isHost();
    const yt = live.media.type === "youtube";

    ui.title.textContent = live.media.title;
    ui.sub.textContent = host ? "You’re the host — your controls play for everyone"
      : mode === INDEPENDENT ? "Watching on your own · click Sync to rejoin the host"
      : "In sync with @" + live.host;

    // The picture's furniture.
    const showPoster = yt && (!st.ready || st.ended) && !!live.media.poster;
    ui.poster.hidden = !showPoster;
    if (showPoster) ui.poster.style.backgroundImage = "url('" + live.media.poster.replace(/'/g, "%27") + "')";
    ui.spin.hidden = !((st.buffering || !st.ready) && !st.error);
    ui.error.hidden = !st.error;
    if (st.error) ui.error.textContent = st.error;
    // Nothing to play: the error takes the centre instead of the buttons.
    ui.root.classList.toggle("failed", !!st.error);
    ui.gesture.hidden = !st.blocked;
    ui.stage.style.setProperty("--wt-aspect", String(Math.max(0.4, Math.min(3, st.aspect || 16 / 9))));

    const playing = st.playing;
    const want = playing ? "pause" : "play";
    if (ui.play.dataset.icon !== want) {
      ui.play.dataset.icon = want;
      ui.play.innerHTML = ico(playing ? "pauseFill" : "playFill");
      ui.play.setAttribute("aria-label", playing ? "Pause" : "Play");
      ui.play.title = (playing ? "Pause" : "Play") + " (Space)";
    }
    ui.root.classList.toggle("paused", !playing);

    // The scrubber, with the host riding along it.
    const dur = duration();
    const shown = dragPos != null ? dragPos : st.pos;
    const frac = dur > 0 ? Math.max(0, Math.min(1, shown / dur)) : 0;
    ui.fill.style.width = frac * 100 + "%";
    ui.thumb.style.left = frac * 100 + "%";
    ui.track.setAttribute("aria-valuenow", String(Math.round(shown)));
    ui.track.setAttribute("aria-valuemax", String(Math.round(dur)));
    ui.time.textContent = fmt(shown) + " / " + fmt(dur);

    const hostPos = hostPosition();
    const inSync = !host && mode === FOLLOWING && Sync.inSync(st.pos, hostPos, yt);
    const showMark = !host && dur > 0;
    ui.hostMark.hidden = !showMark;
    if (showMark) {
      // Kept on the track, as on Android: the marker's box never hangs off an end.
      ui.hostMark.classList.toggle("dot", inSync);
      const w = ui.track.clientWidth, mw = inSync ? 10 : 58;
      const x = Math.max(0, Math.min(1, hostPos / dur)) * w - mw / 2;
      ui.hostMark.style.left = Math.max(0, Math.min(x, Math.max(0, w - mw))) + "px";
    }
    ui.hostAt.textContent = !host && !inSync && dur > 0 ? "Host at " + fmt(hostPos) : "";
  }

  // ── The participant rail (Android's ParticipantRail) ──────────────────────

  let menuFor = null;
  function closeMenus() {
    menuFor = null;
    document.querySelectorAll(".wt-menu").forEach((m) => m.remove());
  }

  function railIcon(icon, label, onClick, active) {
    const b = el("button", "wt-ri" + (active ? " on" : ""), ico(icon));
    b.type = "button";
    b.title = label;
    b.setAttribute("aria-label", label);
    b.addEventListener("click", (e) => { e.stopPropagation(); onClick(b); });
    return b;
  }

  function renderRail() {
    if (!ui.rail || !live) return;
    const host = isHost();
    const rail = ui.rail;
    rail.innerHTML = "";

    // Messages — on top of the participants, as on Android.
    if (opts.chatPane) {
      const unread = opts.chatPane.dms().reduce((n, c) => n + (c.unread || 0), 0);
      const msgs = railIcon("textBubbleFill", "Messages", () => openPanel("dms"), panel && panel.kind === "dms");
      if (unread > 0 && !(panel && panel.kind === "dms")) msgs.appendChild(el("span", "wt-ri-badge", unread > 9 ? "9+" : String(unread)));
      rail.appendChild(msgs);
      rail.appendChild(el("span", "wt-rsep"));
    }

    // Host first, then everyone else in the order they joined.
    const ordered = live.members.slice().sort((a, b) => (a.role === "host" ? 0 : 1) - (b.role === "host" ? 0 : 1));
    ordered.forEach((m) => {
      const b = el("button", "wt-ra");
      b.type = "button";
      const muted = m.hostMuted || (m.user === me && !Voice.micOn);
      b.title = nm(m.user) + (m.role === "host" ? " · host" : "") + (m.online ? "" : " · reconnecting");
      b.dataset.user = m.user;
      b.appendChild(avatar(m.user));
      if (!m.online) b.appendChild(el("span", "wt-ra-off"));
      b.appendChild(el("span", "wt-ra-ring" + (Voice.speaking.has(m.user) ? " on" : "")));
      if (m.role === "host") b.appendChild(el("span", "wt-ra-host"));
      if (muted) b.appendChild(el("span", "wt-ra-muted", ico("micSlash")));
      b.addEventListener("click", (e) => { e.stopPropagation(); openMemberMenu(m, b); });
      rail.appendChild(b);
    });
    // Still ringing: shown faintly so the host sees who is on the way.
    live.invites
      .filter((i) => i.state === "ringing" && !live.members.some((m) => m.user === i.user))
      .forEach((i) => {
        const w = el("div", "wt-ra ringing");
        w.title = "Ringing @" + i.user + "…";
        w.appendChild(avatar(i.user));
        w.appendChild(el("span", "wt-spin small"));
        rail.appendChild(w);
      });

    if (host) rail.appendChild(railIcon("personCropCircleBadgePlus", "Invite", () => openPanel("invite"), panel && panel.kind === "invite"));
    rail.appendChild(el("span", "wt-rsep"));

    // Your microphone.
    const mic = el("button", "wt-mic" + (Voice.micOn ? "" : " off"), ico(Voice.micOn ? "micFill" : "micSlash"));
    mic.type = "button";
    mic.title = (Voice.micOn ? "Mute" : "Unmute") + " (M)";
    mic.setAttribute("aria-label", Voice.micOn ? "Mute" : "Unmute");
    mic.addEventListener("click", (e) => { e.stopPropagation(); toggleMic(); });
    rail.appendChild(mic);
    if (!Voice.connected && Voice.failure) rail.appendChild(el("span", "wt-novoice", "No<br>voice"));
    else if (!Voice.connected && Voice.room) rail.appendChild(el("span", "wt-novoice", "Voice<br>…"));
    if (roomOpen()) {
      const out = phase.kind === "outgoing";
      const label = out ? "Cancel" : host ? "End WatchTogether" : "Leave WatchTogether";
      const x = el("button", "wt-rail-leave", ico("phoneDownFill"));
      x.type = "button";
      x.title = label;
      x.setAttribute("aria-label", label);
      x.addEventListener("click", (e) => { e.stopPropagation(); if (out) cancelOutgoing(); else confirmLeave(); });
      rail.appendChild(x);
    }
  }
  /** True while the waiting room is the screen (the rail lives there then). */
  function roomOpen() { return !!(ui.ring && ui.ring.classList.contains("wt-wait") && !ui.ring.classList.contains("hidden")); }

  /** Only the speaking rings changed: repaint them without rebuilding the rail. */
  function renderSpeaking() {
    if (waitColEl && waitColEl.isConnected) renderWaitLeft();
    if (!ui.rail) return;
    ui.rail.querySelectorAll(".wt-ra[data-user]").forEach((b) => {
      const r = b.querySelector(".wt-ra-ring");
      if (r) r.classList.toggle("on", Voice.speaking.has(b.dataset.user));
    });
  }

  /** The tiny menu beside a participant: just the actions that make sense for you. */
  function openMemberMenu(m, anchor) {
    const same = menuFor === m.user;
    closeMenus();
    if (same) return;
    const host = isHost();
    menuFor = m.user;
    const menu = el("div", "wt-menu");
    menu.appendChild(el("div", "wt-menu-h", '<span>@' + esc(m.user) + "</span>" + (m.role === "host" ? '<b>HOST</b>' : "")));
    menu.appendChild(el("div", "wt-menu-sep"));
    const item = (label, fn, danger) => {
      const b = el("button", "wt-menu-i" + (danger ? " danger" : ""), esc(label));
      b.type = "button";
      b.addEventListener("click", () => { closeMenus(); fn(); });
      menu.appendChild(b);
    };
    if (m.user === me) item(Voice.micOn ? "Mute my mic" : "Unmute my mic", toggleMic);
    else if (host) {
      item(m.hostMuted ? "Unmute" : "Mute", () => hostMute(m.user, !m.hostMuted));
      item("Remove", () => kick(m.user), true);
    } else {
      menu.appendChild(el("div", "wt-menu-note", m.role === "host" ? "Controls the video for everyone" : "Watching with you"));
    }
    ui.root.appendChild(menu);
    const r = anchor.getBoundingClientRect(), root = ui.root.getBoundingClientRect();
    const h = menu.offsetHeight;
    menu.style.right = root.right - r.left + 8 + "px";
    menu.style.top = Math.max(12, Math.min(r.top - root.top, root.height - h - 12)) + "px";
    requestAnimationFrame(() => menu.classList.add("show"));
    const away = (e) => {
      if (menu.contains(e.target) || anchor.contains(e.target)) return;
      document.removeEventListener("pointerdown", away, true);
      if (menuFor === m.user) closeMenus();
    };
    document.addEventListener("pointerdown", away, true);
  }

  // ── Panels: Messages and Invite slide in from the right (WatchPanels.kt) ──

  let panel = null;   // { kind: "dms" | "invite", el, ... }

  function openPanel(kind) {
    if (panel && panel.kind === kind) { closePanel(); return; }
    closePanel();
    closeMenus();
    const p = el("div", "wt-panel " + kind);
    p.addEventListener("click", (e) => e.stopPropagation());
    p.addEventListener("mousemove", (e) => e.stopPropagation());
    panel = { kind, el: p };
    const host = roomOpen() ? ui.ring : ui.root;
    host.appendChild(p);
    if (kind === "dms") buildDmPanel(p); else buildInvitePanel(p);
    host.classList.add("panel-open", "panel-" + kind);
    requestAnimationFrame(() => p.classList.add("show"));
    renderRail();
  }

  function closePanel() {
    if (!panel) return;
    const p = panel;
    panel = null;
    // The conversation pane goes home first — it is the app's, only lent.
    if (p.kind === "dms" && p.lent && opts.chatPane) opts.chatPane.restore();
    p.el.classList.remove("show");
    ui.root.classList.remove("panel-open", "panel-dms", "panel-invite");
    if (ui.ring) ui.ring.classList.remove("panel-open", "panel-dms", "panel-invite");
    setTimeout(() => p.el.remove(), 320);
    renderRail();
    try { ui.root.focus({ preventScroll: true }); } catch (_) {}
  }

  function panelHeader(title, onBack) {
    const h = el("div", "wt-panel-h");
    if (onBack) {
      const back = el("button", "wt-panel-btn", ico("chevronLeft"));
      back.type = "button";
      back.setAttribute("aria-label", "Back");
      back.addEventListener("click", onBack);
      h.appendChild(back);
    }
    h.appendChild(el("div", "wt-panel-t", esc(title)));
    const x = el("button", "wt-panel-btn", ico("xmark"));
    x.type = "button";
    x.setAttribute("aria-label", "Close");
    x.addEventListener("click", closePanel);
    h.appendChild(x);
    return h;
  }

  function panelRow(av, name, sub, trailing, onClick) {
    const row = el("button", "wt-prow");
    row.type = "button";
    const a = el("span", "wt-prow-av");
    a.appendChild(av);
    row.appendChild(a);
    const tx = el("span", "wt-prow-tx");
    tx.appendChild(el("span", "wt-prow-n", esc(name)));
    tx.appendChild(el("span", "wt-prow-s", esc(sub)));
    row.appendChild(tx);
    if (trailing) row.appendChild(trailing);
    row.addEventListener("click", onClick);
    return row;
  }

  /**
   * Messages. The list is light; opening a conversation borrows the app's
   * real conversation pane, so a message sent here is the same encrypted
   * message, with the same features, as one sent from the inbox.
   */
  function buildDmPanel(p) {
    const list = el("div", "wt-panel-list");
    const conv = el("div", "wt-panel-conv");
    conv.hidden = true;
    p.append(list, conv);

    const showList = () => {
      conv.hidden = true;
      list.hidden = false;
      paintList();
    };
    const paintList = () => {
      list.innerHTML = "";
      list.appendChild(panelHeader("Messages"));
      const rows = el("div", "wt-panel-rows");
      const dms = opts.chatPane.dms();
      if (!dms.length) rows.appendChild(el("div", "wt-panel-empty", "No conversations yet"));
      dms.forEach((c) => {
        const badge = c.unread ? el("span", "wt-prow-badge", c.unread > 99 ? "99+" : String(c.unread)) : null;
        const av = c.avatar ? c.avatar() : avatar(c.name.toLowerCase());
        rows.appendChild(panelRow(av, c.title, c.preview || " ", badge, () => openConv(c.name)));
      });
      list.appendChild(rows);
    };
    const openConv = async (name) => {
      list.hidden = true;
      conv.hidden = false;
      p.lent = true;
      try { await opts.chatPane.open(conv, name); } catch (_) {}
      renderRail();
    };
    // The pane's own back arrow returns to this list, not to the inbox.
    conv.addEventListener("click", (e) => {
      if (e.target.closest("#cv-back")) { e.preventDefault(); e.stopPropagation(); showList(); }
    }, true);
    panel.refresh = () => { if (!list.hidden) paintList(); };
    paintList();
  }

  /** Host only: ring more people into the session. */
  function buildInvitePanel(p) {
    const results = {};   // user → status line
    p.appendChild(panelHeader("Invite to watch"));
    const rows = el("div", "wt-panel-rows");
    p.appendChild(rows);
    const paint = () => {
      rows.innerHTML = "";
      if (!live) return;
      const here = new Set(live.members.map((m) => m.user));
      const ringing = new Set(live.invites.filter((i) => i.state === "ringing").map((i) => i.user));
      const people = (opts.contacts ? opts.contacts() : []).map((u) => String(u).toLowerCase())
        .filter((u, i, a) => u && u !== me && !here.has(u) && a.indexOf(u) === i);
      if (!people.length) { rows.appendChild(el("div", "wt-panel-empty", "Everyone you chat with is already here")); return; }
      people.forEach((u) => {
        const status = ringing.has(u) ? "Ringing…" : results[u];
        let trailing = null;
        if (!ringing.has(u) && !status) trailing = el("span", "wt-prow-invite", "Invite");
        rows.appendChild(panelRow(avatar(u), u, status || "Click to invite", trailing, () => {
          if (ringing.has(u) || results[u] === "Ringing…") return;
          results[u] = "Ringing…";
          paint();
          invite(u, (err) => { if (err) results[u] = err; else delete results[u]; paint(); });
        }));
      });
    };
    panel.refresh = paint;
    paint();
  }

  let pillTimer = null;
  function showPill(text) {
    if (!ui.pill) return;
    ui.pill.textContent = text;
    ui.pill.classList.add("show");
    clearTimeout(pillTimer);
    pillTimer = setTimeout(() => ui.pill.classList.remove("show"), 2200);
  }

  // ── Ducking: when a friend talks, the video steps back so you hear them ──
  //
  // Same on both platforms (WatchManager.kt does it to ExoPlayer and the
  // YouTube frame): someone else speaking eases the video down to 30 %, and
  // it eases back up a moment after they stop.

  const DUCK_TO = 0.3;
  let duckLevel = 1, duckTimer = null, lastOtherVoice = 0;
  function updateDuck() {
    const others = [...Voice.speaking].some((u) => u !== me);
    if (others) lastOtherVoice = Date.now();
    if (duckTimer) return;
    duckTimer = setInterval(() => {
      const others = [...Voice.speaking].some((u) => u !== me);
      if (others) lastOtherVoice = Date.now();
      const talking = others || Date.now() - lastOtherVoice < 700;
      const target = talking ? DUCK_TO : 1;
      // Down quickly (you shouldn't miss the first word), up gently.
      const step = target < duckLevel ? 0.12 : 0.04;
      duckLevel = Math.abs(target - duckLevel) <= step ? target : duckLevel + Math.sign(target - duckLevel) * step;
      if (player && player.setVolume) player.setVolume(duckLevel);
      if (duckLevel === target && !talking) { clearInterval(duckTimer); duckTimer = null; }
    }, 50);
  }
  function resetDuck() {
    clearInterval(duckTimer);
    duckTimer = null;
    duckLevel = 1;
    lastOtherVoice = 0;
  }

  // ═══ The queue (host adds and removes; "next" moves everyone on) ═══

  function queueAdd(media, done) {
    if (!live) { done && done("Still starting — try again in a moment"); return; }
    emit("wt_queue_add", { id: live.id, media }, (r) => {
      done && done(r && r.ok ? null : (r && r.error) || "Couldn’t add that");
    });
  }
  function queueRemove(index) {
    if (!live) return;
    emit("wt_queue_remove", { id: live.id, index }, (r) => {
      if (!r || !r.ok) toast((r && r.error) || "Couldn’t change the queue");
    });
  }
  let advancing = false;
  function playNext() {
    if (!live || !isHost() || !live.queue.length || advancing) return;
    advancing = true;
    emit("wt_next", { id: live.id }, (r) => { if (!r || !r.ok) advancing = false; });
  }
  function onQueue(o) {
    if (!o || !live || o.id !== live.id) return;
    live.queue = queueFrom(o.queue);
    renderWaitQueue();
  }
  /** A new video for everyone: a fresh player for it, everyone following. */
  function onMedia(o) {
    if (!o || !live || o.id !== live.id) return;
    const media = mediaFrom(o.media), pb = playbackFrom(o.playback);
    if (!media || !pb) return;
    if (o.serverNow) adoptClock(Number(o.serverNow));
    advancing = false;
    live.media = media;
    live.playback = pb;
    live.queue = queueFrom(o.queue);
    if (isHost()) hostWantsPlaying = pb.playing;
    mode = FOLLOWING;
    if (phase.kind === "active") {
      if (player) player.release();
      player = null;
      attachPlayer(createPlayer(live.media, onPlayerChange));
      showPill("Up next: " + media.title);
    }
    renderAll();
  }

  // ═══ Starting ═══
  // Accepted, not started: everyone waits in the waiting room together. The
  // host's Start WatchTogether starts the video for everyone at once.

  let starting = false;
  function startWatching() {
    if (!live || !isHost() || starting) return;
    starting = true;
    renderWaitLeft();
    emit("wt_start", { id: live.id }, (r) => {
      if (!r || !r.ok) { starting = false; toast((r && r.error) || "Couldn’t start — try again"); renderWaitLeft(); }
    });
  }
  function onStarted(o) {
    if (!o || !live || o.id !== live.id) return;
    const pb = playbackFrom(o.playback);
    if (!pb) return;
    if (o.serverNow) adoptClock(Number(o.serverNow));
    starting = false;
    live.started = true;
    live.playback = pb;
    if (isHost()) hostWantsPlaying = true;
    mode = FOLLOWING;
    if (phase.kind === "active" && !player) attachPlayer(createPlayer(live.media, onPlayerChange));
    renderAll();
  }
  // ═══ Waiting room ═══
  // While the host's friend is being rung: the dark doodle wallpaper whatever
  // the theme, a soft ambient loop, who we are waiting for, what plays first,
  // and on the right the queue — added from a link, a video file or Clips.

  let ambient = null, ambientFade = null;
  const AMBIENT_VOLUME = 0.32;
  function ambientOn() {
    if (ambient) return;
    try {
      ambient = new Audio("/sounds/watch_waiting_ambient.wav");
      ambient.loop = true;
      ambient.volume = 0;
      const p = ambient.play();
      if (p && p.catch) p.catch(() => {});
      clearInterval(ambientFade);
      ambientFade = setInterval(() => {
        if (!ambient) { clearInterval(ambientFade); return; }
        ambient.volume = Math.min(AMBIENT_VOLUME, ambient.volume + 0.015);
        if (ambient.volume >= AMBIENT_VOLUME) clearInterval(ambientFade);
      }, 60);
    } catch (_) { ambient = null; }
  }
  function ambientOff() {
    clearInterval(ambientFade);
    if (!ambient) return;
    try { ambient.pause(); } catch (_) {}
    ambient = null;
  }

  let waitQueueEl = null, waitColEl = null, waitAdding = null, waitBusy = null, waitError = null, waitQueueSig = "";
  function renderWaitQueue() {
    const box = waitQueueEl;
    if (!box || !box.isConnected) return;
    const q = (live && live.queue) || [];
    const ready = !!live;
    const canEdit = !live || isHost();
    const sig = JSON.stringify([q.map((m) => m.src), ready, canEdit, waitAdding, waitBusy, waitError]);
    if (sig === waitQueueSig) return;
    waitQueueSig = sig;
    box.innerHTML = "";
    const head = el("div", "wt-wq-head", '<span>Up next</span>' + (q.length ? '<span class="wt-wq-n">' + q.length + "</span>" : ""));
    box.appendChild(head);
    const list = el("div", "wt-wq-list");
    if (!q.length) list.appendChild(el("div", "wt-wq-empty", canEdit
      ? "Nothing queued yet. Add what you’ll watch after the first video."
      : "Nothing queued yet. The host picks what comes next."));
    q.forEach((m, i) => {
      const row = el("div", "wt-wq-row");
      row.appendChild(el("span", "wt-wq-i", String(i + 1)));
      row.appendChild(el("div", "wt-wq-t", '<b>' + esc(m.title) + "</b><span>" + (m.type === "youtube" ? "YouTube" : "Video") + "</span>"));
      if (canEdit) {
        const x = el("button", "wt-wq-x", ico("xmark"));
        x.type = "button";
        x.title = "Remove from queue";
        x.setAttribute("aria-label", "Remove " + m.title + " from the queue");
        x.addEventListener("click", () => queueRemove(i));
        row.appendChild(x);
      }
      list.appendChild(row);
    });
    if (waitAdding === "link") list.appendChild(waitLinkForm());
    if (waitAdding === "clips") list.appendChild(waitClips());
    box.appendChild(list);
    if (waitBusy) box.appendChild(el("div", "wt-wq-busy", '<span class="wt-spin small"></span>' + esc(waitBusy)));
    if (waitError) box.appendChild(el("div", "wt-wq-err", esc(waitError)));
    if (!canEdit) return;
    const src = el("div", "wt-wq-src");
    const btn = (icon, label, fn) => {
      const b = el("button", "wt-wq-sb", ico(icon) + "<span>" + label + "</span>");
      b.type = "button";
      b.disabled = !ready || !!waitBusy;
      b.addEventListener("click", fn);
      src.appendChild(b);
    };
    btn("link", "Link", () => { waitAdding = waitAdding === "link" ? null : "link"; renderWaitQueue(); });
    btn("folderFill", "File", pickWaitFile);
    btn("film", "Clips", () => { waitAdding = waitAdding === "clips" ? null : "clips"; renderWaitQueue(); });
    box.appendChild(src);
  }
  function waitAdd(media) {
    waitError = null;
    queueAdd(media, (err) => { waitError = err; waitAdding = err ? waitAdding : null; renderWaitQueue(); });
  }
  async function waitResolve(url) {
    if (!url) return;
    waitBusy = "Checking the link…"; waitError = null; renderWaitQueue();
    try {
      const r = await opts.api.postAuth("/watch/resolve", { url });
      const media = r && r.ok ? mediaFrom(r.media) : null;
      waitBusy = null;
      if (media) waitAdd(media); else { waitError = (r && r.reason) || "That link can’t be played"; renderWaitQueue(); }
    } catch (_) {
      waitBusy = null; waitError = "Couldn’t reach Alline — check your connection"; renderWaitQueue();
    }
  }
  function waitLinkForm() {
    const f = el("form", "wt-wq-link",
      '<input type="url" placeholder="Paste a YouTube or video link" autocomplete="off" spellcheck="false" aria-label="Video link" />' +
      '<button type="submit">Add</button>');
    f.addEventListener("submit", (e) => { e.preventDefault(); waitResolve($("input", f).value.trim()); });
    setTimeout(() => { const i = $("input", f); if (i) i.focus(); }, 30);
    return f;
  }
  function waitClips() {
    const box = el("div", "wt-wq-clips", '<div class="wt-spin small"></div>');
    opts.api.get("/miniapps/com.alline.clips/shared/clips?limit=50").then((r) => {
      const items = (r && r.items) || [];
      box.innerHTML = "";
      const clips = items.map((it) => it && it.value).filter((v) => v && /^https?:/.test(v.url || ""));
      if (!clips.length) { box.appendChild(el("div", "wt-wq-empty", "No clips yet.")); return; }
      clips.slice(0, 30).forEach((v) => {
        const b = el("button", "wt-wq-clip", esc(v.title || "Clip"));
        b.type = "button";
        b.addEventListener("click", () => { waitAdding = null; waitResolve(v.url); });
        box.appendChild(b);
      });
    }).catch(() => { box.innerHTML = ""; box.appendChild(el("div", "wt-wq-empty", "Couldn’t load Clips.")); });
    return box;
  }
  function pickWaitFile() {
    const inp = document.createElement("input");
    inp.type = "file";
    inp.accept = "video/*";
    inp.addEventListener("change", async () => {
      const file = inp.files && inp.files[0];
      if (!file) return;
      if (file.size > 100 * 1024 * 1024) { waitError = "That video is over 100 MB"; renderWaitQueue(); return; }
      waitBusy = "Uploading your video…"; waitError = null; renderWaitQueue();
      try {
        // The upload returns a signed link every member's player can fetch.
        const r = await opts.api.upload("/upload/video", file, file.type && file.type.startsWith("video/") ? file.type : "video/mp4");
        waitBusy = null;
        if (r && r.signed && r.signed.startsWith("/videos/")) {
          waitAdd({ type: "native", src: location.origin + r.signed, title: (file.name || "Video").replace(/\.[^.]+$/, "") || "Video" });
        } else { waitError = "That video couldn’t be uploaded"; renderWaitQueue(); }
      } catch (_) {
        waitBusy = null; waitError = "That video couldn’t be uploaded"; renderWaitQueue();
      }
    });
    inp.click();
  }

  /** The room's skeleton, built once; its two columns refresh in place. */
  function renderWaitingRoom(box) {
    if (!box.querySelector(".wt-wait-grid")) {
      box.innerHTML = "";
      box.classList.add("wt-wait");
      box.appendChild(el("div", "wt-wait-wall"));
      box.appendChild(el("div", "wt-wait-shade"));
      const wrap = el("div", "wt-wait-grid");
      const railSlot = el("div", "wt-wait-railslot");
      waitColEl = el("div", "wt-wait-col");
      waitQueueEl = el("aside", "wt-wq");
      waitQueueEl.setAttribute("aria-label", "Queue");
      wrap.append(railSlot, waitColEl, waitQueueEl);
      box.appendChild(wrap);
      waitQueueSig = "";
    }
    // The WatchTogether sidebar — the same element as during the video, lent here.
    const slot = box.querySelector(".wt-wait-railslot");
    if (slot && ui.rail && live) {
      if (ui.rail.parentNode !== slot) slot.appendChild(ui.rail);
      renderRail();
    }
    renderWaitLeft();
    renderWaitQueue();
  }

  /** Who is here (or being rung), what plays first, and what to do next. */
  function renderWaitLeft() {
    const col = waitColEl;
    if (!col || !col.isConnected) return;
    const out = phase.kind === "outgoing";
    const joined = !out && !!live;
    const host = out || isHost();
    const here = joined ? live.members.filter((m) => m.online !== false).map((m) => m.user) : [];
    const guests = here.filter((u) => u !== live.host);
    const ringingInv = joined ? (live.invites || []).find((i) => i.state === "ringing") : null;
    const ringing = out ? phase.peer : ringingInv ? ringingInv.user : null;
    const media = out ? phase.media : live.media;
    col.innerHTML = "";
    col.appendChild(el("div", "wt-wait-label", "Waiting room"));
    col.appendChild(el("div", "wt-ring-gap"));
    if (!joined || !guests.length) {
      const who = ringing || (live && live.host) || me;
      const av = avatar(who, "xl wt-av-ring");
      av.classList.add("wt-breathe");
      col.appendChild(av);
      col.appendChild(el("div", "wt-wait-for", "Waiting for"));
      col.appendChild(el("div", "wt-ring-name", esc(nm(who))));
      const failed = out && phase.failed;
      const text = out ? phase.status : "Ringing…";
      col.appendChild(el("div", "wt-ring-status" + (failed ? " failed" : ""),
        failed ? esc(text) : esc(text.replace(/…$/, "")) + '<span class="wt-dots"><i></i><i></i><i></i></span>'));
    } else {
      const row = el("div", "wt-wait-people");
      here.slice(0, 6).forEach((u) => row.appendChild(waitPerson(u, u === live.host ? "Host" : "Joined", Voice.speaking.has(u), false)));
      if (ringing) row.appendChild(waitPerson(ringing, "Ringing…", false, true));
      col.appendChild(row);
      col.appendChild(el("div", "wt-wait-for", host ? "Everyone’s here when you are" : "Waiting for " + esc(nm(live.host)) + " to start"));
    }
    col.appendChild(el("div", "wt-wait-for small", "Up first"));
    col.appendChild(videoCard(media.title, media.poster, media.type === "youtube"));
    col.appendChild(el("div", "wt-ring-gap"));
    if (joined && host) {
      const go = el("button", "wt-lb-start", ico("playFill") + "<span>" + (starting ? "Starting…" : "Start WatchTogether") + "</span>");
      go.type = "button";
      go.disabled = starting;
      go.addEventListener("click", startWatching);
      col.appendChild(go);
    }
    // Mic and leave are in the sidebar. Before the session exists (or once a
    // ring has failed) there is no sidebar yet, so the way out stays here.
    if (!live || (out && phase.failed)) {
      const btns = el("div", "wt-wait-btns");
      const exit = el("button", "wt-lb-btn end", '<span class="wt-lb-c">' + ico("xmark") + "</span><span>" +
        (out && phase.failed ? "Close" : "Cancel") + "</span>");
      exit.type = "button";
      exit.addEventListener("click", cancelOutgoing);
      btns.appendChild(exit);
      col.appendChild(btns);
    }
  }
  function waitPerson(user, label, talking, ringingNow) {
    const p = el("div", "wt-wait-person" + (talking ? " talking" : "") + (ringingNow ? " ringing" : ""));
    p.appendChild(avatar(user));
    p.appendChild(el("b", "", esc(user === me ? "You" : nm(user))));
    p.appendChild(el("span", "", esc(label)));
    return p;
  }

  // ═══ Wiring ═══

  const listeners = {
    wt_incoming: onIncoming,
    wt_incoming_cancelled: onIncomingCancelled,
    wt_state: onState,
    wt_tick: onTick,
    wt_members: onMembers,
    wt_all_declined: onAllDeclined,
    wt_kicked: onKicked,
    wt_ended: onEnded,
    wt_force_mute: onForceMute,
    wt_queue: onQueue,
    wt_started: onStarted,
    wt_media: onMedia,
    connect: onReconnected,
    new_message: onChatActivity,
  };

  let chatActivityTimer = null;
  /** After home.js has handled a message (it listens first), repaint what shows it. */
  function onChatActivity() {
    if (phase.kind !== "active") return;
    clearTimeout(chatActivityTimer);
    chatActivityTimer = setTimeout(() => {
      if (panel && panel.kind === "dms" && panel.refresh) panel.refresh();
      else renderRail();
    }, 250);
  }

  /**
   * home.js hands over the signed-in socket and the app's helpers:
   *   { socket, me, api, toast, confirm, avatar(user) → Promise<url>,
   *     contacts() → [username], reprove(), ringtone() → url }
   */
  function init(o) {
    opts = o || {};
    if (socket) Object.keys(listeners).forEach((e) => socket.off(e, listeners[e]));
    socket = opts.socket || null;
    me = String(opts.me || "").toLowerCase();
    if (socket) Object.keys(listeners).forEach((e) => socket.on(e, listeners[e]));
    build();
  }

  window.AllineWatch = {
    init,
    openPicker,
    /** Ring `peer` to watch `media` ({ type: "native", src, title }) — used by Mini Apps. */
    start: (peer, media) => { Voice.startAudio(); start(peer, media); },
    /** True while a WatchTogether is ringing or playing. */
    busy: () => phase.kind !== "idle",
    // The sync rules and wire parsers, for tests.
    _Sync: Sync, _positionAt: positionAt, _fmt: fmt, _snapshotFrom: snapshotFrom,
  };
})();
