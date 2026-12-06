// Group calls (voice and video) on the web, through the LiveKit SFU.
//
// The same call as the Android app's GroupCall.kt: one LiveKit room per group,
// the server only rings (sfu_call_invite / sfu_call_incoming / sfu_call_decline)
// and mints tokens (POST /calls/token, membership checked). Starting a call in a
// group that already has one simply joins it.
//
// The look follows the app too: a dark stage of rounded tiles that rearrange
// themselves as people come and go, tap a tile to put that person in the
// spotlight, a glass header and a glass dock, a glass pill when minimized and a
// full-screen ring for an incoming call.
//
// 1:1 calls stay in call.js.
(function () {
  "use strict";
  const V = (document.currentScript && /[?&]v=([^&]+)/.exec(document.currentScript.src) || [])[1] || "";
  const MAX_TILES = 9;
  const RING_MS = 40000;
  const REDUCE = (() => { try { return matchMedia("(prefers-reduced-motion: reduce)").matches; } catch (_) { return false; } })();

  const PALETTE = ["#FF2D55", "#5856D6", "#4CD964", "#FF9500", "#8E8E93", "#FFCC00", "#007AFF", "#5AC8FA", "#AF52DE"];
  function jhash(s) { let h = 0; for (let i = 0; i < s.length; i++) h = (Math.imul(31, h) + s.charCodeAt(i)) | 0; return h; }
  const colorOf = (n) => PALETTE[Math.abs(jhash(n || "")) % PALETTE.length];
  const esc = (s) => String(s == null ? "" : s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
  const ico = (n, size) => (window.sfIcon ? sfIcon(n, size ? { size } : undefined) : "");
  const clock = (ms) => {
    const s = Math.max(0, Math.floor(ms / 1000));
    const pad = (n) => String(n).padStart(2, "0");
    return s >= 3600 ? `${Math.floor(s / 3600)}:${pad(Math.floor(s % 3600 / 60))}:${pad(s % 60)}` : `${Math.floor(s / 60)}:${pad(s % 60)}`;
  };
  function loadScript(src) {
    return new Promise((resolve, reject) => {
      const s = document.createElement("script");
      s.src = src; s.async = true;
      s.onload = () => resolve(); s.onerror = () => reject(new Error("load " + src));
      document.head.appendChild(s);
    });
  }
  function avatarHtml(name, url, cls) {
    const letter = esc((name || "?").trim().charAt(0).toUpperCase());
    const bg = `background:${colorOf((name || "").toLowerCase())}`;
    return `<div class="${cls}" style="${bg}">${url ? `<img src="${esc(url)}" alt="" onerror="this.remove()">` : ""}<span>${letter}</span></div>`;
  }
  function toast(msg) {
    let t = document.getElementById("gc-toast");
    if (!t) { t = document.createElement("div"); t.id = "gc-toast"; t.className = "gc-toast"; document.body.appendChild(t); }
    t.textContent = msg; t.classList.add("show");
    clearTimeout(t._h); t._h = setTimeout(() => t.classList.remove("show"), 2400);
  }

  /** Where each tile goes: a grid, or one person in the spotlight and the rest in a strip. */
  function layout(ids, focus, w, h) {
    const gap = 8, out = {};
    const n = ids.length;
    if (!n) return out;
    if (focus && n > 1 && ids.includes(focus)) {
      out[focus] = { x: 0, y: 0, w, h };
      const rest = ids.filter((id) => id !== focus);
      const sw = Math.min(160, (w - gap * (rest.length + 1)) / rest.length), sh = sw * 0.75;
      const total = rest.length * sw + (rest.length - 1) * gap;
      let x = Math.max(gap, (w - total) / 2);
      const y = h - sh - gap;
      rest.forEach((id) => { out[id] = { x, y, w: sw, h: sh, small: true }; x += sw + gap; });
      return out;
    }
    // Columns that keep tiles closest to 4:3 on this stage.
    let best = 1, bestScore = Infinity;
    for (let cols = 1; cols <= Math.min(n, 4); cols++) {
      const rows = Math.ceil(n / cols);
      const tw = (w - gap * (cols - 1)) / cols, th = (h - gap * (rows - 1)) / rows;
      const score = Math.abs(Math.log((tw / th) / (4 / 3)));
      if (score < bestScore) { bestScore = score; best = cols; }
    }
    const cols = best, rows = Math.ceil(n / cols);
    const th = (h - gap * (rows - 1)) / rows;
    ids.forEach((id, i) => {
      const row = Math.floor(i / cols);
      const inRow = row === rows - 1 ? n - row * cols : cols;  // last row centres itself
      const tw = (w - gap * (cols - 1)) / cols;
      const rowW = inRow * tw + (inRow - 1) * gap;
      const col = i - row * cols;
      out[id] = { x: (w - rowW) / 2 + col * (tw + gap), y: row * (th + gap), w: tw, h: th };
    });
    return out;
  }

  const GC = {
    socket: null, me: "", resolveAvatar: null,
    room: null, LK: null, gen: 0,
    chatId: null, title: "", avatar: null, wantVideo: false,
    phase: "idle",           // idle | connecting | live | reconnecting | failed
    failure: "", connectedAt: 0, minimized: false, focus: null,
    speaking: new Set(), tiles: new Map(), avatars: {},
    ring: null, ringTimer: null, ringAudio: null, clockTimer: null, notice: "", noticeTimer: null,

    init(socket, me, resolveAvatar) {
      this.socket = socket;
      this.me = (me || "").toLowerCase();
      this.resolveAvatar = typeof resolveAvatar === "function" ? resolveAvatar : null;
      this.build();
      socket.on("sfu_call_incoming", (d) => this.onIncoming(d));
      socket.on("sfu_call_declined", (d) => {
        if (!d || d.chatId !== this.chatId || !this.room) return;
        this.flash(`${d.from} declined`);
      });
      document.addEventListener("keydown", (e) => this.onKey(e));
    },

    isBusy() { return this.phase !== "idle"; },

    // ── DOM ──
    build() {
      const root = document.createElement("div");
      root.className = "gc hidden";
      root.id = "gc";
      root.setAttribute("role", "dialog");
      root.setAttribute("aria-label", "Group call");
      root.innerHTML = `
        <div class="gc-stage" id="gc-stage"></div>
        <div class="gc-status" id="gc-state" hidden></div>
        <div class="gc-top">
          <button class="gc-round" id="gc-min" type="button" data-glass="capsule" aria-label="Minimize call" title="Minimize (Esc)">${ico("chevronDown", 18)}</button>
          <div class="gc-title" data-glass="capsule"><b id="gc-title"></b><span id="gc-sub"></span></div>
        </div>
        <div class="gc-notice" id="gc-notice"></div>
        <div class="gc-dock">
          <button class="gc-btn" id="gc-mic" type="button" data-glass="capsule"></button>
          <button class="gc-btn" id="gc-cam" type="button" data-glass="capsule"></button>
          <button class="gc-btn gc-leave" id="gc-leave" type="button" data-glass="capsule" data-glass-style="tinted" aria-label="Leave call" title="Leave call">${ico("phoneDownFill", 24)}</button>
        </div>
        <div class="gc-sinks" id="gc-sinks" aria-hidden="true"></div>`;
      document.body.appendChild(root);

      const pill = document.createElement("button");
      pill.className = "gc-pill hidden";
      pill.id = "gc-pill";
      pill.type = "button";
      pill.setAttribute("data-glass", "capsule");
      pill.setAttribute("aria-label", "Return to call");
      pill.innerHTML = `<i class="gc-dot"></i><b id="gc-pill-title"></b><span id="gc-pill-time"></span>`;
      document.body.appendChild(pill);

      const ringEl = document.createElement("div");
      ringEl.className = "gc-ring hidden";
      ringEl.id = "gc-ring";
      ringEl.setAttribute("role", "alertdialog");
      document.body.appendChild(ringEl);

      this.el = { root, pill, ring: ringEl, stage: root.querySelector("#gc-stage"), sinks: root.querySelector("#gc-sinks") };
      root.querySelector("#gc-min").onclick = () => this.minimize(true);
      root.querySelector("#gc-mic").onclick = () => this.toggleMic();
      root.querySelector("#gc-cam").onclick = () => this.toggleCam();
      root.querySelector("#gc-leave").onclick = () => this.leave();
      pill.onclick = () => this.minimize(false);
      // A click inside the call is the user gesture some browsers want before they play sound.
      root.addEventListener("pointerdown", () => { const r = this.room; if (r && r.canPlaybackAudio === false) r.startAudio().catch(() => {}); });
      if (window.ResizeObserver) new ResizeObserver(() => this.place()).observe(this.el.stage);
    },

    onKey(e) {
      if (this.phase === "idle" || this.minimized || e.metaKey || e.ctrlKey || e.altKey) return;
      const t = e.target;
      if (t && (t.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(t.tagName || ""))) return;
      const k = (e.key || "").toLowerCase();
      if (k === "escape") { this.minimize(true); e.preventDefault(); }
      else if (k === "m") { this.toggleMic(); e.preventDefault(); }
      else if (k === "v") { this.toggleCam(); e.preventDefault(); }
    },

    // ── start / join ──
    async start(chatId, title, avatarUrl, kind, ring = true) {
      if (this.chatId === chatId && this.phase !== "idle") { this.minimize(false); return; }
      if (window.Call && Call.isBusy && Call.isBusy()) { toast("Finish your current call first"); return; }
      if (this.phase !== "idle") this.teardown();
      const gen = ++this.gen;
      Object.assign(this, {
        chatId, title: title || "Group", avatar: avatarUrl || null, wantVideo: kind === "video",
        phase: "connecting", failure: "", connectedAt: 0, minimized: false, focus: null, speaking: new Set(),
      });
      this.show();
      try {
        if (!window.LivekitClient) await loadScript("/livekit-client.js" + (V ? "?v=" + V : ""));
      } catch (_) { return this.fail("Couldn't load calling. Check your connection."); }
      if (gen !== this.gen) return;
      let creds;
      try { creds = await API.postAuth("/calls/token", { chatId }); }
      catch (e) { return this.fail((e && e.message) || "Group calling isn't available right now."); }
      if (gen !== this.gen) return;

      const LK = (this.LK = window.LivekitClient);
      const P = LK.VideoPresets || {};
      const room = new LK.Room({
        // "screen": ask for the layer that matches this display's real pixels. The
        // default counted CSS pixels, so a phone or a HiDPI laptop got a blurry copy.
        adaptiveStream: { pixelDensity: "screen" }, dynacast: true,
        audioCaptureDefaults: { echoCancellation: true, noiseSuppression: true, autoGainControl: true },
        // Full HD from the camera when it has it, and room to carry it; simulcast
        // still gives small tiles and slow networks a lighter copy.
        videoCaptureDefaults: P.h1080 ? { resolution: P.h1080.resolution } : undefined,
        publishDefaults: {
          videoEncoding: { maxBitrate: 5000000, maxFramerate: 30 },
          simulcast: true,
          videoSimulcastLayers: P.h360 && P.h720 ? [P.h360, P.h720] : undefined,
        },
      });
      this.room = room;
      const redraw = () => { if (gen === this.gen) this.render(); };
      room
        .on(LK.RoomEvent.ParticipantConnected, redraw)
        .on(LK.RoomEvent.ParticipantDisconnected, redraw)
        .on(LK.RoomEvent.TrackSubscribed, (track) => {
          if (track.kind === "audio") this.el.sinks.appendChild(track.attach());
          redraw();
        })
        .on(LK.RoomEvent.TrackUnsubscribed, (track) => {
          if (track.kind === "audio") track.detach().forEach((x) => x.remove());
          redraw();
        })
        .on(LK.RoomEvent.TrackMuted, redraw)
        .on(LK.RoomEvent.TrackUnmuted, redraw)
        .on(LK.RoomEvent.LocalTrackPublished, redraw)
        .on(LK.RoomEvent.LocalTrackUnpublished, redraw)
        .on(LK.RoomEvent.ActiveSpeakersChanged, (sp) => {
          this.speaking = new Set(sp.map((p) => String(p.identity || "").toLowerCase()));
          this.paintSpeaking();
        })
        .on(LK.RoomEvent.Reconnecting, () => { this.phase = "reconnecting"; redraw(); })
        .on(LK.RoomEvent.Reconnected, () => { this.phase = "live"; redraw(); })
        .on(LK.RoomEvent.Disconnected, () => {
          if (gen !== this.gen || this.phase === "idle") return;
          this.fail("The call was disconnected.");
        });
      try {
        await room.connect(creds.url, creds.token, { autoSubscribe: true });
      } catch (e) {
        if (gen !== this.gen) return;
        return this.fail("Couldn't connect to the call.");
      }
      if (gen !== this.gen) { room.disconnect(); return; }
      this.phase = "live";
      this.connectedAt = Date.now();
      try { await room.localParticipant.setMicrophoneEnabled(true); }
      catch (_) { toast("Allow the microphone so others can hear you"); }
      if (this.wantVideo) {
        try { await room.localParticipant.setCameraEnabled(true); }
        catch (_) { toast("Camera unavailable — you joined with voice"); }
      }
      if (ring && this.socket) this.socket.emit("sfu_call_invite", { chatId, kind: this.wantVideo ? "video" : "audio" });
      this.clockTimer = setInterval(() => this.paintHeader(), 1000);
      this.render();
    },

    fail(msg) {
      this.phase = "failed";
      this.failure = msg;
      this.render();
      setTimeout(() => { if (this.phase === "failed") this.teardown(); }, 2600);
    },

    leave() {
      if (this.phase === "idle") return;
      this.teardown();
    },

    teardown() {
      this.gen++;
      const r = this.room;
      this.room = null;
      if (r) { try { r.disconnect(); } catch (_) {} }
      clearInterval(this.clockTimer); this.clockTimer = null;
      this.el.sinks.innerHTML = "";
      this.phase = "idle";
      this.chatId = null;
      this.hide();
    },

    // ── showing ──
    show() {
      const { root, pill } = this.el;
      pill.classList.add("hidden");
      root.classList.remove("hidden", "gc-out");
      void root.offsetWidth;
      root.classList.add("gc-in");
      this.render();
    },
    hide() {
      const { root, pill } = this.el;
      pill.classList.add("hidden");
      root.classList.remove("gc-in");
      root.classList.add("gc-out");
      setTimeout(() => {
        if (this.phase !== "idle") return;
        root.classList.add("hidden");
        root.classList.remove("gc-out");
        this.el.stage.innerHTML = "";
        this.tiles.clear();
      }, REDUCE ? 0 : 320);
    },
    minimize(on) {
      if (this.phase === "idle") return;
      this.minimized = on;
      const { root, pill } = this.el;
      if (on) {
        root.classList.remove("gc-in"); root.classList.add("gc-out");
        setTimeout(() => { if (this.minimized) root.classList.add("hidden"); }, REDUCE ? 0 : 280);
        pill.classList.remove("hidden");
        this.paintHeader();
      } else {
        pill.classList.add("hidden");
        this.show();
      }
    },
    flash(text) {
      const n = this.el.root.querySelector("#gc-notice");
      n.textContent = text;
      n.classList.add("show");
      clearTimeout(this.noticeTimer);
      this.noticeTimer = setTimeout(() => n.classList.remove("show"), 2600);
    },

    // ── controls ──
    async toggleMic() {
      const lp = this.room && this.room.localParticipant;
      if (!lp) return;
      try { await lp.setMicrophoneEnabled(!lp.isMicrophoneEnabled); }
      catch (_) { toast("Allow the microphone in your browser"); }
      this.render();
    },
    async toggleCam() {
      const lp = this.room && this.room.localParticipant;
      if (!lp) return;
      try { await lp.setCameraEnabled(!lp.isCameraEnabled); }
      catch (_) { toast("Allow the camera in your browser"); }
      this.render();
    },

    // ── people ──
    members() {
      const r = this.room;
      if (!r) return [];
      const LK = this.LK;
      const one = (p, local) => {
        const id = String(p.identity || (local ? this.me : "")).toLowerCase();
        // A shared screen is what they chose to show: it wins over the camera.
        const screen = p.getTrackPublication(LK.Track.Source.ScreenShare);
        const screenTrack = screen && !screen.isMuted ? screen.track || screen.videoTrack : null;
        const pub = p.getTrackPublication(LK.Track.Source.Camera);
        const track = screenTrack || (pub && !pub.isMuted ? pub.track || pub.videoTrack : null);
        // "Both" from a phone: their front camera, published under CallInset.TRACK.
        const ipub = typeof p.getTrackPublicationByName === "function" ? p.getTrackPublicationByName("alline-front")
          : Array.from(p.trackPublications ? p.trackPublications.values() : []).find((x) => x.trackName === "alline-front");
        const inset = track && ipub && !ipub.isMuted ? ipub.track || ipub.videoTrack || null : null;
        // A person's name, not their handle (LiveKit's identity is the username).
        const who = p.name || p.identity || id;
        return { id, local, name: local ? "You" : (window.AllineName ? window.AllineName(who) : who), micOn: p.isMicrophoneEnabled, video: track || null, inset, screen: !!screenTrack };
      };
      const remotes = Array.from((r.remoteParticipants || r.participants || new Map()).values())
        .sort((a, b) => (a.joinedAt || 0) - (b.joinedAt || 0));
      return [one(r.localParticipant, true)].concat(remotes.map((p) => one(p, false)));
    },

    avatarFor(id) {
      if (this.avatars[id] !== undefined) return this.avatars[id];
      this.avatars[id] = null;
      if (this.resolveAvatar) {
        Promise.resolve(this.resolveAvatar(id)).then((u) => {
          this.avatars[id] = u || null;
          if (u) { const t = this.tiles.get(id); if (t) this.paintTile(t, t.m, true); }
        }).catch(() => {});
      }
      return null;
    },

    // ── drawing ──
    render() {
      if (!this.el) return;
      this.paintHeader();
      const { root } = this.el;
      const st = root.querySelector("#gc-state");
      const all = this.members();
      const statusText = this.phase === "failed" ? this.failure
        : this.phase === "connecting" ? "Connecting…"
        : this.phase === "reconnecting" ? "Reconnecting…"
        : all.length <= 1 ? "Waiting for others to join" : "";
      st.hidden = !statusText;
      st.textContent = statusText;

      const lp = this.room && this.room.localParticipant;
      const micOn = !!(lp && lp.isMicrophoneEnabled), camOn = !!(lp && lp.isCameraEnabled);
      const mic = root.querySelector("#gc-mic"), cam = root.querySelector("#gc-cam");
      mic.innerHTML = ico(micOn ? "mic" : "micSlash", 24);
      mic.classList.toggle("lit", !micOn);
      mic.setAttribute("aria-label", micOn ? "Mute (M)" : "Unmute (M)"); mic.title = mic.getAttribute("aria-label");
      cam.innerHTML = ico(camOn ? "video" : "videoSlash", 24);
      cam.classList.toggle("lit", !camOn);
      cam.setAttribute("aria-label", camOn ? "Turn camera off (V)" : "Turn camera on (V)"); cam.title = cam.getAttribute("aria-label");
      mic.disabled = cam.disabled = !this.room || this.phase === "connecting";

      // Tiles: keep the ones that stay, add the new, let the gone ones shrink away.
      const shown = all.length > MAX_TILES ? all.slice(0, MAX_TILES - 1) : all;
      const extra = all.length - shown.length;
      const keep = new Set(shown.map((m) => m.id));
      if (extra > 0) keep.add("+more");
      for (const [id, t] of this.tiles) {
        if (keep.has(id)) continue;
        this.tiles.delete(id);
        t.el.classList.add("gc-gone");
        if (t.attached) { try { t.attached.detach(t.vid); } catch (_) {} }
        if (t.attachedInset) { try { t.attachedInset.detach(t.ivid); } catch (_) {} }
        setTimeout(() => t.el.remove(), REDUCE ? 0 : 260);
      }
      for (const m of shown) {
        let t = this.tiles.get(m.id);
        if (!t) {
          const el = document.createElement("div");
          el.className = "gc-tile gc-new";
          el.innerHTML = `<video playsinline muted></video><video class="gc-inset" playsinline muted title="Tap to swap"></video><div class="gc-av"></div><div class="gc-name"></div>`;
          el.addEventListener("click", () => { this.focus = this.focus === m.id || all.length < 2 ? null : m.id; this.place(); });
          const ivid = el.querySelector(".gc-inset");
          ivid.addEventListener("click", (ev) => { ev.stopPropagation(); this.swapInset(t); });
          this.el.stage.appendChild(el);
          requestAnimationFrame(() => requestAnimationFrame(() => el.classList.remove("gc-new")));
          t = { id: m.id, el, vid: el.querySelector("video"), ivid, attached: null, attachedInset: null, swapped: false, m };
          this.tiles.set(m.id, t);
        }
        this.paintTile(t, m);
      }
      let more = this.tiles.get("+more");
      if (extra > 0) {
        if (!more) {
          const el = document.createElement("div");
          el.className = "gc-tile gc-more";
          this.el.stage.appendChild(el);
          more = { id: "+more", el };
          this.tiles.set("+more", more);
        }
        more.el.textContent = "+" + extra;
      }
      if (this.focus && !keep.has(this.focus)) this.focus = null;
      this.place();
      this.paintSpeaking();
    },

    paintTile(t, m, avatarOnly) {
      t.m = m;
      const url = m.local ? this.avatarFor(this.me) : this.avatarFor(m.id);
      const av = t.el.querySelector(".gc-av");
      if (avatarOnly || av.dataset.url !== String(url)) {
        av.outerHTML = avatarHtml(m.local ? this.me : m.name, url, "gc-av");
        t.el.querySelector(".gc-av").dataset.url = String(url);
      }
      if (avatarOnly) return;
      const name = t.el.querySelector(".gc-name");
      name.innerHTML = esc(m.name) + (m.micOn ? "" : ico("micSlash", 12));
      t.el.classList.toggle("muted", !m.micOn);
      // Video: attach the current tracks, or fall back to the avatar. A swapped
      // window puts the inset on the big element and the camera on the small one.
      const big = t.swapped && m.inset ? m.inset : m.video;
      const win = t.swapped && m.inset ? m.video : m.inset;
      if (!m.inset) t.swapped = false;
      if (t.attached !== big) {
        if (t.attached) { try { t.attached.detach(t.vid); } catch (_) {} }
        t.attached = big;
        if (big) { try { big.attach(t.vid); } catch (_) {} }
      }
      if (t.attachedInset !== win) {
        if (t.attachedInset) { try { t.attachedInset.detach(t.ivid); } catch (_) {} }
        t.attachedInset = win;
        if (win) { try { win.attach(t.ivid); } catch (_) {} }
      }
      t.el.classList.toggle("has-video", !!m.video);
      t.el.classList.toggle("has-inset", !!(m.video && m.inset));
      t.el.classList.toggle("screen", !!m.screen);
      t.el.classList.toggle("mirror", !!(m.local && big === m.video && !m.screen));
      t.el.classList.toggle("mirror-inset", !!(m.local && win && win !== m.video));
    },

    swapInset(t) {
      if (!t || !t.m || !t.m.inset) return;
      t.swapped = !t.swapped;
      this.paintTile(t, t.m);
    },

    paintSpeaking() {
      for (const [id, t] of this.tiles) {
        if (!t.m) continue;
        t.el.classList.toggle("speaking", this.speaking.has(id) && t.m.micOn);
      }
    },

    place() {
      const stage = this.el && this.el.stage;
      if (!stage || !this.tiles.size) return;
      const w = stage.clientWidth, h = stage.clientHeight;
      if (!w || !h) return;
      const ids = Array.from(this.tiles.keys());
      const rects = layout(ids, this.focus, w, h);
      for (const [id, t] of this.tiles) {
        const r = rects[id];
        if (!r) continue;
        const s = t.el.style;
        s.width = r.w + "px"; s.height = r.h + "px";
        s.transform = `translate(${r.x}px, ${r.y}px)`;
        t.el.classList.toggle("small", !!r.small);
        t.el.style.zIndex = r.small ? 2 : 1;
      }
    },

    paintHeader() {
      if (!this.el) return;
      const live = this.phase === "live" && this.connectedAt;
      const n = this.room ? 1 + (this.room.remoteParticipants || this.room.participants || new Map()).size : 1;
      const sub = live ? `${n} · ${clock(Date.now() - this.connectedAt)}` : this.phase === "failed" ? "" : "calling";
      const r = this.el.root;
      r.querySelector("#gc-title").textContent = this.title;
      r.querySelector("#gc-sub").textContent = sub;
      this.el.pill.querySelector("#gc-pill-title").textContent = this.title;
      this.el.pill.querySelector("#gc-pill-time").textContent = live ? clock(Date.now() - this.connectedAt) : "calling";
    },

    // ── ringing ──
    onIncoming(d) {
      if (!d || !d.chatId) return;
      if (this.phase !== "idle" || (window.Call && Call.isBusy && Call.isBusy())) return;
      this.ring = { chatId: d.chatId, title: d.groupName || "Group", from: d.from || "", video: d.kind !== "audio" };
      const el = this.el.ring;
      const r = this.ring;
      const avatar = (typeof window.groupAvatarFor === "function" && window.groupAvatarFor(r.chatId)) || null;
      el.innerHTML = `
        <div class="gc-ring-card">
          <div class="gc-ring-av"><i></i><i></i>${avatarHtml(r.title, avatar, "gc-ring-face")}</div>
          <h2>${esc(r.title)}</h2>
          <p>${esc(r.from)} started a group ${r.video ? "video" : "voice"} call</p>
        </div>
        <div class="gc-ring-actions">
          <button type="button" class="gc-ringbtn decline" data-glass="capsule" data-glass-style="tinted" aria-label="Decline">${ico("phoneDownFill", 28)}<span>Decline</span></button>
          <button type="button" class="gc-ringbtn join" data-glass="capsule" data-glass-style="tinted" aria-label="Join">${ico(r.video ? "videoFill" : "phoneFill", 28)}<span>Join</span></button>
        </div>`;
      el.querySelector(".decline").onclick = () => this.declineRing();
      el.querySelector(".join").onclick = () => this.acceptRing();
      el.classList.remove("hidden", "gc-out");
      void el.offsetWidth;
      el.classList.add("gc-in");
      try {
        this.ringAudio = new Audio("/sounds/ringtone.wav");
        this.ringAudio.loop = true;
        this.ringAudio.play().catch(() => {});
      } catch (_) {}
      clearTimeout(this.ringTimer);
      this.ringTimer = setTimeout(() => this.closeRing(), RING_MS);
    },
    closeRing() {
      clearTimeout(this.ringTimer);
      if (this.ringAudio) { try { this.ringAudio.pause(); } catch (_) {} this.ringAudio = null; }
      const el = this.el.ring;
      el.classList.remove("gc-in"); el.classList.add("gc-out");
      setTimeout(() => el.classList.add("hidden"), REDUCE ? 0 : 260);
      const r = this.ring; this.ring = null;
      return r;
    },
    declineRing() {
      const r = this.closeRing();
      if (r && this.socket) this.socket.emit("sfu_call_decline", { chatId: r.chatId });
    },
    acceptRing() {
      const r = this.closeRing();
      if (!r) return;
      const avatar = (typeof window.groupAvatarFor === "function" && window.groupAvatarFor(r.chatId)) || null;
      this.start(r.chatId, r.title, avatar, r.video ? "video" : "audio", false);
    },
  };

  window.GroupCall = GC;
})();
