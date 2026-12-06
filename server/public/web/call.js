// Calling over WebRTC — signaling wire-compatible with the apps + server.
// Mesh multi-party (up to 5 people): one RTCPeerConnection per remote peer,
// sharing a single local mic/camera. The lexicographically-smaller username is
// the offerer for each pair (glare rule, matches the iOS GroupCallManager).
// Full-screen grid UI + minimize-to-draggable-window.

(function () {
  const nm = (u) => (window.AllineName ? window.AllineName(u) : u);
  const MAX_PEOPLE = 5;          // total participants incl. me
  const ICE_SERVERS = [
    { urls: "stun:stun.l.google.com:19302" },
    { urls: "stun:stun1.l.google.com:19302" },
    { urls: "stun:stun2.l.google.com:19302" },
    { urls: "turn:openrelay.metered.ca:80", username: "openrelayproject", credential: "openrelayproject" },
    { urls: "turn:openrelay.metered.ca:443", username: "openrelayproject", credential: "openrelayproject" },
    { urls: "turn:openrelay.metered.ca:443?transport=tcp", username: "openrelayproject", credential: "openrelayproject" },
  ];

  // Avatar helpers (mirror home.js so call.js is standalone).
  const PALETTE = ["#FF2D55","#5856D6","#4CD964","#FF9500","#8E8E93","#FFCC00","#007AFF","#5AC8FA","#AF52DE"];
  function jhash(s){ let h=0; for(let i=0;i<s.length;i++) h=(Math.imul(31,h)+s.charCodeAt(i))|0; return h; }
  function color(n){ return PALETTE[Math.abs(jhash(n||"")) % PALETTE.length]; }
  function initial(n){ return (n||"?").trim().charAt(0).toUpperCase(); }

  function cpref(key, dflt) {
    try { return typeof getPref === "function" ? getPref(key, dflt) : dflt; }
    catch (_) { return dflt; }
  }
  function callAudioConstraints() {
    return {
      noiseSuppression: cpref("calls::Noise suppression", true),
      echoCancellation: cpref("calls::Echo cancellation", true),
      autoGainControl: cpref("calls::Auto gain control", true),
    };
  }
  function callVideoConstraints() {
    let w = 640, h = 480, fps = 24;
    if (cpref("calls::Low-data mode", false)) {
      w = 320; h = 240; fps = 15;
    } else {
      const q = cpref("calls::Video quality", "Auto");
      // "ideal": a camera that tops out at 720p simply gives 720p.
      if (q === "High") { w = 1920; h = 1080; fps = 30; }
      else if (q === "Low") { w = 480; h = 360; fps = 24; }
      else if (cpref("calls::HD video", true)) { w = 1920; h = 1080; fps = 30; }
    }
    const c = { width: { ideal: w }, height: { ideal: h }, frameRate: { ideal: fps } };
    c.facingMode = {
      ideal: String(cpref("calls::Default camera", "Front")).toLowerCase() === "back" ? "environment" : "user",
    };
    return c;
  }
  // ── Call quality ─────────────────────────────────────────────────────────
  // WebRTC opens every call at 300 kb/s and feels its way up, so a call used to
  // begin as a blur and step up through several resolutions over half a minute.
  // These three things are what make it open sharp and stay sharp:
  //   1. a starting bitrate and a floor, written into the SDP we accept
  //      (Chrome reads x-google-* from the remote description for what it sends);
  //   2. H.264 first, where both sides have it (hardware on phones and most PCs);
  //   3. a real ceiling per sender, giving up frames before pixels.
  const START_KBPS = 3000, MIN_KBPS = 600;
  function boostSdp(sdp) {
    try {
      const lines = String(sdp || "").split("\r\n");
      const out = [];
      let inVideo = false;
      const media = {};   // payload type -> true for real video codecs (not rtx/red/fec)
      lines.forEach((l) => {
        if (l.startsWith("m=")) inVideo = l.startsWith("m=video");
        const m = inVideo && /^a=rtpmap:(\d+) ([A-Za-z0-9-]+)\//.exec(l);
        if (m && /^(VP8|VP9|H264|AV1|H265)$/i.test(m[2])) media[m[1]] = true;
      });
      const extra = "x-google-start-bitrate=" + START_KBPS + ";x-google-min-bitrate=" + MIN_KBPS;
      const seen = {};
      inVideo = false;
      lines.forEach((l) => {
        if (l.startsWith("m=")) inVideo = l.startsWith("m=video");
        const f = inVideo && /^a=fmtp:(\d+) (.*)$/.exec(l);
        if (f && media[f[1]] && !/x-google-start-bitrate/.test(f[2])) { seen[f[1]] = true; out.push(l + ";" + extra); return; }
        if (f && media[f[1]]) seen[f[1]] = true;
        out.push(l);
      });
      // Codecs with no fmtp line of their own (VP8) get one after their rtpmap.
      const fin = [];
      inVideo = false;
      out.forEach((l) => {
        fin.push(l);
        if (l.startsWith("m=")) inVideo = l.startsWith("m=video");
        const m = inVideo && /^a=rtpmap:(\d+) /.exec(l);
        if (m && media[m[1]] && !seen[m[1]]) { seen[m[1]] = true; fin.push("a=fmtp:" + m[1] + " " + extra); }
      });
      return fin.join("\r\n");
    } catch (_) { return sdp; }
  }
  /** H.264 first on every video transceiver; nothing is removed, so VP8 remains the fallback. */
  function preferH264(pc) {
    try {
      const caps = (window.RTCRtpReceiver && RTCRtpReceiver.getCapabilities && RTCRtpReceiver.getCapabilities("video")) || null;
      if (!caps || !caps.codecs) return;
      const rank = (c) => {
        if (!/\/h264$/i.test(c.mimeType)) return 2;
        const f = (c.sdpFmtpLine || "").toLowerCase();
        return /profile-level-id=64/.test(f) ? 0 : (/packetization-mode=1/.test(f) ? 1 : 1.5);
      };
      if (!caps.codecs.some((c) => rank(c) < 2)) return;
      const ordered = caps.codecs.map((c, i) => [c, i]).sort((a, b) => rank(a[0]) - rank(b[0]) || a[1] - b[1]).map((x) => x[0]);
      pc.getTransceivers().forEach((t) => {
        const kind = (t.sender && t.sender.track && t.sender.track.kind) || (t.receiver && t.receiver.track && t.receiver.track.kind);
        if (kind === "video" && t.setCodecPreferences) { try { t.setCodecPreferences(ordered); } catch (_) {} }
      });
    } catch (_) {}
  }
  /** The camera sender's ceiling, by what the camera is really giving. */
  async function tuneCameraSender(pc) {
    try {
      const sn = pc.getSenders().find((x) => x.track && x.track.kind === "video");
      if (!sn) return;
      const st = sn.track.getSettings ? sn.track.getSettings() : {};
      const h = Math.min(st.width || 1280, st.height || 720);
      const params = sn.getParameters();
      // Balanced keeps the browser's quality scaler on, so fast motion steps the
      // resolution down for a moment instead of turning into blocks.
      params.degradationPreference = "balanced";
      if (!params.encodings || !params.encodings.length) params.encodings = [{}];
      params.encodings[0].maxBitrate = h >= 1080 ? 8000000 : h >= 720 ? 5000000 : 2500000;
      params.encodings[0].maxFramerate = 30;
      await sn.setParameters(params);
    } catch (_) { /* a browser that won't take it still has the SDP start bitrate */ }
  }

  function avBg(n){ return "linear-gradient(180deg, rgba(255,255,255,0.35), rgba(255,255,255,0)), " + color(n); }

  const SND = {};
  function snd(name) {
    if (!SND[name]) { const a = new Audio("/sounds/" + name + ".wav"); a.preload = "auto"; SND[name] = a; }
    return SND[name];
  }
  function playSnd(name, loop) {
    try { const a = snd(name); a.loop = !!loop; a.currentTime = 0; a.play().catch(() => {}); return a; }
    catch (_) { return null; }
  }
  function stopSnd(name) {
    const a = SND[name];
    if (a) { try { a.pause(); a.currentTime = 0; } catch (_) {} a.loop = false; }
  }
  function primeSounds() {
    ["ringtone", "dial_sound", "hangup"].forEach((n) => {
      try {
        const a = snd(n);
        a.muted = true;
        const p = a.play();
        if (p && p.then) p.then(() => { a.pause(); a.currentTime = 0; a.muted = false; }).catch(() => { a.muted = false; });
        else a.muted = false;
      } catch (_) {}
    });
    document.removeEventListener("pointerdown", primeSounds);
  }
  document.addEventListener("pointerdown", primeSounds);

  function paintAvatar(elm, name, url) {
    if (!elm) return;
    if (url) {
      elm.style.background = "#2a2547";
      elm.style.backgroundImage = "url('" + url + "')";
      elm.style.backgroundSize = "cover";
      elm.style.backgroundPosition = "center";
      elm.textContent = "";
    } else {
      elm.style.backgroundImage = "";
      elm.style.background = avBg(name);
      elm.textContent = initial(name);
    }
  }

  const ICON = {
    // `phone` is only ever the hang-up button here, so it gets the down
    // handset rather than the neutral one.
    phone: sfIcon("phoneDownFill"),
    mic: sfIcon("micFill"),
    add: sfIcon("personAdd"),
    camera: sfIcon("videoFill"),
    speaker: sfIcon("volumeUp"),
    more: sfIcon("moreHoriz"),
    cameraOff: sfIcon("videocamOff"),
    screen: sfIcon("display"),
    close: sfIcon("close"),
  };

  function $(id) { return document.getElementById(id); }

  function toast(msg) {
    let t = $("call-toast");
    if (!t) {
      t = document.createElement("div");
      t.id = "call-toast";
      t.className = "call-toast";
      document.body.appendChild(t);
    }
    t.textContent = msg;
    t.classList.add("show");
    clearTimeout(t._h);
    t._h = setTimeout(() => t.classList.remove("show"), 1800);
  }

  const Call = {
    socket: null, me: "",
    peers: {},            // lcUsername -> { name, lc, pc, stream, camOff, pendingIce, tile, vid, av }
    pending: {},          // lcUsername -> { name, lc, tile, timer } (added, ringing, not connected)
    avatarCache: {},      // lcUsername -> url|null
    localStream: null,
    kind: "audio",
    state: "idle",        // idle | outgoing | incoming | active
    isCaller: false,
    incomingFrom: null,   // who's calling me (incoming)
    incomingOthers: [],   // other participants tagged on an add-to-call invite
    muted: false, cameraOff: false,
    // Dock: how long the pointer may rest before the controls slide away.
    // Four seconds is long enough to find a button you were reaching for and
    // short enough that the screen clears on its own.
    DOCK_IDLE_MS: 4000,
    // How long the non-offering side waits before offering anyway. Long enough
    // for a healthy peer's offer to arrive over a slow link, short enough that
    // a mismatched peer does not read as a broken call.
    OFFER_WAIT_MS: 2500,
    dockTimer: null, dockReady: false, dockAnim: null, dockShown: false,
    resolveAvatar: null,
    timer: null, dialTimer: null, ringKey: null, startedAt: 0,
    // The call is over but the outcome is still on screen. See endWith().
    ending: false, endTimer: null, dialDeadline: null,
    // Screen sharing. `camTrack` is the camera track parked while the screen
    // takes its place in the outgoing video sender, so it can be put back.
    sharing: false, screenStream: null, camTrack: null,

    init(socket, me, resolveAvatar) {
      this.socket = socket;
      this.me = (me || "").toLowerCase();
      this.resolveAvatar = typeof resolveAvatar === "function" ? resolveAvatar : null;
      socket.on("incoming_call", (d) => this.onIncoming(d));
      socket.on("call_accepted", (d) => this.onAccepted(d));
      socket.on("call_rejected", (d) => this.onRejected(d));
      socket.on("call_unavailable", () => {
        this.stopDial();
        // Also clear ringing placeholders — they used to linger on an empty
        // grid after the callee turned out to be unreachable.
        if (!this.activeRemotes()) {
          Object.keys(this.pending).forEach((lc) => this.removePending(lc, { keepAlive: true }));
          this.endWith("Unavailable");
        } else {
          toast("User is unavailable");
        }
      });
      socket.on("call_ended", (d) => this.onPeerGone(d && d.sender));
      // One of my OTHER devices answered or declined this call. Dismiss the
      // incoming UI without emitting anything — the device that handled it has
      // already told the caller, and a second reject would end a live call.
      socket.on("call_handled", (d) => {
        if (this.state !== "incoming") return;
        const who = (d && d.sender || "").toLowerCase();
        if (who && this.incomingFrom && who !== this.incomingFrom.toLowerCase()) return;
        $("call-incoming").classList.add("hidden");
        this.stopRing();
        this.cleanup();
      });
      socket.on("participant_joined", (d) => { if (d && d.joiner) this.connectTo(d.joiner); });
      socket.on("participant_left", (d) => this.onPeerGone(d && d.sender));
      socket.on("participant_added", (d) => this.onParticipantAdded(d)); // show them ringing
      socket.on("webrtc_offer", (d) => this.onOffer(d));
      socket.on("webrtc_answer", (d) => this.onAnswer(d));
      socket.on("webrtc_ice_candidate", (d) => this.onIce(d));
      socket.on("user_camera_toggle", (d) => this.onPeerCamera(d));

      $("call-min").addEventListener("click", () => this.minimize());
      $("call-mini-end").addEventListener("click", () => this.end());
      $("call-mini-expand").addEventListener("click", () => this.expand());
      $("cp-accept").addEventListener("click", () => this.accept());
      $("cp-decline").addEventListener("click", () => this.decline());
      const caClose = $("ca-close"); if (caClose) caClose.addEventListener("click", () => this.closeAddPicker());
      const caOv = $("call-add"); if (caOv) caOv.addEventListener("click", (e) => { if (e.target === caOv) this.closeAddPicker(); });
      this.wireMiniDrag();
      document.addEventListener("keydown", (e) => this.onKey(e));
    },

    /**
     * Keyboard shortcuts — the part of "a call on a computer" that a phone UI
     * ported straight across always leaves out.
     *
     * Deliberately only while the call is FULL-SCREEN: in the mini bar the user
     * is back in the app, and a stray "s" over the chat list must not start
     * broadcasting their desktop. Nothing here ends the call, for the same
     * reason — a hang-up is not worth a typo.
     */
    onKey(e) {
      if (e.metaKey || e.ctrlKey || e.altKey) return;
      const ov = $("call-overlay");
      if (!ov || !ov.classList.contains("full") || ov.classList.contains("hidden")) return;
      if (this.state === "idle" || this.state === "incoming" || this.ending) return;
      const t = e.target;
      if (t && (t.isContentEditable ||
                /^(INPUT|TEXTAREA|SELECT)$/.test(t.tagName || ""))) return;
      const k = (e.key || "").toLowerCase();
      if (k === "escape") { this.minimize(); e.preventDefault(); return; }
      if (k === "m") { this.toggleMute(); e.preventDefault(); return; }
      if (k === "v") { this.toggleCamera(); e.preventDefault(); return; }
      if (k === "s") { this.toggleScreen(); e.preventDefault(); return; }
    },

    isBusy() { return this.state !== "idle"; },
    /** Is there a moving picture on screen, from anyone, by any means? */
    hasPicture() {
      return this.kind === "video" || this.sharing ||
        Object.values(this.peers).some((p) => p.sharing);
    },

    /**
     * End the call SHOWING WHY.
     *
     * Teardown used to be instantaneous: the overlay vanished and a toast tried
     * to explain what had happened to a screen that was no longer there. A
     * phone does the opposite — it holds the outcome up for a moment ("Busy",
     * "Call ended") and then hangs up, and that beat is the only feedback the
     * caller gets. So the outcome replaces the status line, the clock stops so
     * it cannot be overwritten, and the real teardown runs a moment later.
     *
     * First reason wins: a decline followed by a call_ended echo must not
     * relabel "Busy" into something else on the way out.
     */
    /**
     * Stop the ring for everyone still being dialled (this.pending: rung, never
     * answered). They are not in this.peers, so hanging up or timing out used
     * to tell nobody, and the phone on the other end rang on and on.
     */
    cancelRinging() {
      Object.keys(this.pending).forEach((lc) => this.socket.emit("end_call", { recipient: lc }));
    },
    endWith(reason) {
      if (this.state === "idle" || this.ending) return;
      this.ending = true;
      this.cancelRinging();
      this.stopDial(); this.stopRing(); this.clearDialDeadline();
      // The clock owns the status line while it runs — stop it, or the next
      // tick paints the duration straight over the outcome.
      if (this.timer) { clearInterval(this.timer); this.timer = null; }
      const ovEnd = $("call-overlay"); if (ovEnd) ovEnd.classList.add("ending");
      const ctl = $("call-controls"); if (ctl) ctl.style.visibility = "hidden";
      this.setStatus(reason);
      const mt = $("call-mini-time"); if (mt) mt.textContent = reason;
      playSnd("hangup");
      this.endTimer = setTimeout(() => { this.endTimer = null; this.cleanup(); }, 1500);
    },

    /**
     * The floor under "Calling…".
     *
     * Every path that ends an unanswered call is an EVENT, and every event can
     * go missing — a socket that dropped, a callee whose app was killed
     * mid-decline, a phone that never managed to emit at all. Without a local
     * deadline the caller is left ringing an empty room indefinitely, which is
     * exactly what happened. Nothing else needs to work for this to fire.
     */
    armDialDeadline() {
      this.clearDialDeadline();
      this.dialDeadline = setTimeout(() => {
        this.dialDeadline = null;
        if (this.state === "outgoing") this.endWith("No answer");
      }, 45000);
    },
    clearDialDeadline() {
      if (this.dialDeadline) { clearTimeout(this.dialDeadline); this.dialDeadline = null; }
    },
    activeRemotes() { return Object.keys(this.peers).length; },

    async loadAvatar(name) {
      const lc = (name || "").toLowerCase();
      if (this.avatarCache[lc] !== undefined) return this.avatarCache[lc];
      let url = null;
      if (this.resolveAvatar) { try { url = await this.resolveAvatar(name); } catch (_) {} }
      this.avatarCache[lc] = url || null;
      return this.avatarCache[lc];
    },

    // ── media ──
    async getMedia() {
      if (this.localStream) return;
      const wantVideo = this.kind === "video";
      const audio = callAudioConstraints();
      try {
        this.localStream = await navigator.mediaDevices.getUserMedia({
          audio, video: wantVideo ? callVideoConstraints() : false,
        });
      } catch (e) {
        if (!wantVideo) throw e;
        this.localStream = await navigator.mediaDevices.getUserMedia({ audio, video: false });
        this.cameraOff = true;
        toast("Camera unavailable — joined with audio");
      }
      if (wantVideo && !this.cameraOff && this.localStream.getVideoTracks().length &&
          cpref("calls::Start calls with video off", false)) {
        this.cameraOff = true;
        this.localStream.getVideoTracks().forEach((t) => (t.enabled = false));
      }
      if (this.muted) this.localStream.getAudioTracks().forEach((t) => (t.enabled = false));
    },

    // ── peers / mesh ──
    newPeer(name) {
      const lc = (name || "").toLowerCase();
      // They're connecting now — drop the ringing placeholder. keepAlive so the
      // "nobody left" check doesn't fire in the gap before this peer registers.
      this.removePending(lc, { keepAlive: true });
      const pc = new RTCPeerConnection({ iceServers: ICE_SERVERS });
      if (this.localStream) this.localStream.getTracks().forEach((t) => pc.addTrack(t, this.localStream));
      const peer = { name, lc, pc, stream: null, camOff: false, pendingIce: [], tile: null, vid: null, av: null };
      pc.onicecandidate = (e) => {
        if (e.candidate) this.socket.emit("webrtc_ice_candidate", {
          recipient: lc,
          sdpMid: e.candidate.sdpMid || "",
          sdpMLineIndex: e.candidate.sdpMLineIndex == null ? 0 : e.candidate.sdpMLineIndex,
          candidate: e.candidate.candidate,
        });
      };
      pc.ontrack = (e) => {
        const st = e.streams[0];
        // "Both" from an Android phone: their front camera arrives in a second
        // stream (CallInset.STREAM_ID) and is drawn as a floating window.
        if (st && st.id === "alline-inset") {
          peer.inset = st;
          const drop = () => { if (peer.inset === st) { peer.inset = null; this.paintTile(peer); } };
          st.onremovetrack = drop;
          e.track.onended = drop;
          e.track.onmute = () => this.paintTile(peer);
          e.track.onunmute = () => this.paintTile(peer);
          this.attachPeerStream(peer);
          return;
        }
        peer.stream = st; this.attachPeerStream(peer); this.goActive();
      };
      pc.onconnectionstatechange = () => {
        const st = pc.connectionState;
        peer.connState = st;
        this.paintTile(peer);
        if (st === "connected") { peer.everConnected = true; this.goActive(); }
        else if (st === "failed") {
          // A failed connection used to be dropped outright, which ended a
          // whole 1:1 call on a single network blip. Try an ICE restart first
          // (the offerer owns it, same rule as the initial offer) and only give
          // up if that doesn't recover.
          if (this.me < lc && !peer.restarting) {
            peer.restarting = true;
            this.iceRestart(peer);
            setTimeout(() => {
              if (this.peers[lc] && pc.connectionState !== "connected") this.removePeer(lc);
            }, 8000);
          } else if (!peer.restarting) {
            setTimeout(() => {
              if (this.peers[lc] && pc.connectionState !== "connected") this.removePeer(lc);
            }, 10000);
          }
        }
      };
      this.peers[lc] = peer;
      this.makeTile(peer);
      this.loadAvatar(name).then(() => { if (this.peers[lc]) this.paintTile(peer); });
      this.renderGrid();
      return peer;
    },
    // Open a connection to `name`. The smaller username offers (glare rule).
    async connectTo(name) {
      const lc = (name || "").toLowerCase();
      if (!lc || lc === this.me || this.peers[lc]) return;
      if (!this.localStream) { try { await this.getMedia(); } catch (_) { return; } }
      const peer = this.newPeer(name);
      if (this.me < lc) {
        this.sendOffer(peer);
      } else {
        // We are the waiting side. Wait — but not for ever.
        //
        // The rule only works if BOTH ends agree on it, and there is no way to
        // know from here whether the peer is running a build that does. A
        // client that picks the offerer differently (older Android chose "the
        // caller offers") leaves both sides waiting, which is a call that rings,
        // connects, and then sits on "Connecting..." while the other end shows
        // a running timer.
        //
        // So: if no offer has arrived shortly after we are ready, make one. A
        // collision here is already handled — onOffer does a polite rollback,
        // and the other end ignores an offer it has no room for — so the worst
        // case of offering unnecessarily is one wasted SDP, against a call that
        // otherwise never connects at all.
        peer.offerFallback = setTimeout(() => {
          const p = this.peers[lc];
          if (!p || !p.pc) return;
          // Only if nothing has happened: a remote description means they did
          // offer and we are already negotiating.
          if (p.pc.signalingState !== "stable" || p.pc.remoteDescription) return;
          console.warn("[call] no offer from " + lc + " after " + this.OFFER_WAIT_MS +
            "ms — offering instead");
          this.sendOffer(p);
        }, this.OFFER_WAIT_MS);
      }
    },

    /** Create and send an offer to `peer`, cancelling any pending fallback. */
    async sendOffer(peer) {
      if (!peer || !peer.pc) return;
      if (peer.offerFallback) { clearTimeout(peer.offerFallback); peer.offerFallback = null; }
      try {
        preferH264(peer.pc);
        tuneCameraSender(peer.pc);
        const offer = await peer.pc.createOffer({
          offerToReceiveAudio: true,
          offerToReceiveVideo: this.kind === "video",
        });
        // Between createOffer and here another offer may have arrived and been
        // answered; setting ours now would wedge the connection.
        if (peer.pc.signalingState !== "stable") return;
        await peer.pc.setLocalDescription(offer);
        this.socket.emit("webrtc_offer", { recipient: peer.lc, type: "offer", sdp: offer.sdp });
      } catch (e) {
        console.warn("[call] offer failed", e);
      }
    },
    // Re-negotiate with fresh ICE candidates after a connection failure.
    async iceRestart(peer) {
      try {
        preferH264(peer.pc);
        const offer = await peer.pc.createOffer({ iceRestart: true });
        await peer.pc.setLocalDescription(offer);
        this.socket.emit("webrtc_offer", { recipient: peer.lc, type: "offer", sdp: offer.sdp });
      } catch (_) {}
    },
    removePeer(lc) {
      const peer = this.peers[lc];
      if (!peer) return;
      if (peer.offerFallback) { clearTimeout(peer.offerFallback); peer.offerFallback = null; }
      try { peer.pc.close(); } catch (_) {}
      if (peer.tile) peer.tile.remove();
      if (peer.aud) { try { peer.aud.srcObject = null; peer.aud.remove(); } catch (_) {} }
      delete this.peers[lc];
      this.renderGrid();
      // Last remote gone → the call is over.
      if (this.state !== "idle" && this.activeRemotes() === 0) this.endWith(this.outcomeLabel());
    },
    onPeerGone(sender) {
      const lc = (sender || "").toLowerCase();
      this.removePending(lc, { keepAlive: true });
      if (!lc || lc === this.me) { if (this.activeRemotes() === 0) this.endWith(this.outcomeLabel()); return; }
      if (this.peers[lc]) this.removePeer(lc);
      else if (this.activeRemotes() === 0 && Object.keys(this.pending).length === 0) {
        this.endWith(this.outcomeLabel());
      }
    },
    /**
     * What to call it when the other side goes away.
     *
     * Hanging up on a ringing phone is a refusal, not the end of a
     * conversation — so it reads "Busy", the same as an explicit decline. Only
     * a call that actually connected gets "Call ended".
     */
    outcomeLabel() { return this.startedAt ? "Call ended" : "Busy"; },

    // Someone was added to the call (by me or another participant) but hasn't
    // connected yet → show a "Ringing…" placeholder tile right away.
    onParticipantAdded(d) {
      const who = d && d.participant;
      if (!who) return;
      const lc = who.toLowerCase();
      if (lc === this.me || this.peers[lc]) return;
      if (this.state === "incoming") {
        // I'll mesh with them once I accept.
        if (!this.incomingOthers.some((u) => (u || "").toLowerCase() === lc)) this.incomingOthers.push(who);
        const more = this.incomingOthers.length;
        $("cp-sub").textContent =
          (more ? this.incomingFrom + " & " + more + " more · " : "") +
          (this.kind === "video" ? "Incoming video call" : "Incoming voice call");
        return;
      }
      this.addPending(who);
    },
    addPending(name) {
      const lc = (name || "").toLowerCase();
      if (!lc || lc === this.me || this.peers[lc] || this.pending[lc]) return;
      const grid = $("call-grid");
      if (!grid) return;
      const tile = document.createElement("div");
      tile.className = "gtile pending";
      tile.dataset.peer = lc;
      const av = document.createElement("div"); av.className = "gt-av";
      const nmEl = document.createElement("div"); nmEl.className = "gt-name"; nmEl.textContent = nm(name);
      const rg = document.createElement("div"); rg.className = "gt-ring"; rg.textContent = "Ringing…";
      tile.appendChild(av); tile.appendChild(nmEl); tile.appendChild(rg);
      grid.appendChild(tile);
      const entry = { name, lc, tile, timer: null };
      this.pending[lc] = entry;
      paintAvatar(av, name, this.avatarCache[lc] || null);
      this.loadAvatar(name).then((url) => { if (this.pending[lc]) paintAvatar(av, name, url); });
      entry.timer = setTimeout(() => this.removePending(lc), 60000); // give up if never answered
      this.renderGrid();
    },
    removePending(lc, opts) {
      const e = this.pending[lc];
      if (!e) return;
      if (e.timer) clearTimeout(e.timer);
      if (e.tile) e.tile.remove();
      delete this.pending[lc];
      this.renderGrid();
      // Nobody ringing and nobody connected → there is no call left. Without
      // this an unanswered outgoing call sat on "Calling…" indefinitely with an
      // empty grid and no way back except the hangup button.
      if (!(opts && opts.keepAlive) && this.state !== "idle" &&
          this.activeRemotes() === 0 && Object.keys(this.pending).length === 0) {
        this.endWith(this.state === "outgoing" ? "No answer" : this.outcomeLabel());
      }
    },

    async onOffer(d) {
      const from = (d && d.sender || "").toLowerCase();
      if (!from) return;
      if (!this.localStream) { try { await this.getMedia(); } catch (_) { return; } }
      let peer = this.peers[from];
      if (!peer) peer = this.newPeer(d.sender);
      // Their offer arrived: stand down the fallback.
      if (peer.offerFallback) { clearTimeout(peer.offerFallback); peer.offerFallback = null; }
      try {
        // Glare: an offer arriving while we have one outstanding. The
        // lexicographically-smaller username is the designated offerer, so the
        // other side is "polite" and rolls its own offer back rather than
        // throwing. Without this the exception was swallowed and the peer
        // connection stayed wedged in have-local-offer forever — a call that
        // rings, connects, and never produces media.
        if (peer.pc.signalingState !== "stable") {
          const polite = !(this.me < from);
          if (!polite) return;                       // ignore theirs; ours wins
          await Promise.all([
            peer.pc.setLocalDescription({ type: "rollback" }).catch(() => {}),
            peer.pc.setRemoteDescription({ type: "offer", sdp: boostSdp(d.sdp) }),
          ]);
        } else {
          await peer.pc.setRemoteDescription({ type: "offer", sdp: boostSdp(d.sdp) });
        }
        await this.flushIce(peer);
        preferH264(peer.pc);
        tuneCameraSender(peer.pc);
        const answer = await peer.pc.createAnswer();
        await peer.pc.setLocalDescription(answer);
        this.socket.emit("webrtc_answer", { recipient: from, type: "answer", sdp: answer.sdp });
      } catch (e) {
        console.warn("[call] offer handling failed", e);
      }
    },
    async onAnswer(d) {
      const from = (d && d.sender || "").toLowerCase();
      const peer = this.peers[from];
      if (!peer) return;
      // Only meaningful while we're waiting on one; applying an answer in any
      // other state throws and previously did so silently.
      if (peer.pc.signalingState !== "have-local-offer") return;
      try {
        await peer.pc.setRemoteDescription({ type: "answer", sdp: boostSdp(d.sdp) });
        await this.flushIce(peer);
        tuneCameraSender(peer.pc);
      } catch (e) { console.warn("[call] answer handling failed", e); }
    },
    async onIce(d) {
      const from = (d && d.sender || "").toLowerCase();
      const peer = this.peers[from];
      if (!peer) return;
      const c = { candidate: d.candidate, sdpMid: d.sdpMid, sdpMLineIndex: d.sdpMLineIndex };
      if (peer.pc.remoteDescription) { try { await peer.pc.addIceCandidate(c); } catch (_) {} }
      else peer.pendingIce.push(c);
    },
    async flushIce(peer) {
      for (const c of peer.pendingIce) { try { await peer.pc.addIceCandidate(c); } catch (_) {} }
      peer.pendingIce = [];
    },

    // ── outgoing ──
    async start(peer, kind) {
      if (this.isBusy() || !peer) return;
      this.kind = kind || "audio"; this.isCaller = true; this.state = "outgoing";
      this.show("full");
      try { await this.getMedia(); }
      catch (e) { this.cleanup(); toast("Microphone access is required for calls."); return; }
      this.attachSelf();
      this.renderGrid();
      this.render();
      this.setName(peer);
      this.setStatus("Calling…");
      this.addPending(peer); // show the dialed person as ringing right away
      this.socket.emit("start_call", { recipient: peer, kind: this.kind });
      this.startDial();
      this.armDialDeadline();
    },
    startDial() {
      this.stopDial();
      playSnd("dial_sound");
      this.dialTimer = setInterval(() => {
        if (this.state === "outgoing" && this.isCaller) playSnd("dial_sound");
        else this.stopDial();
      }, 1500);
    },
    stopDial() { if (this.dialTimer) { clearInterval(this.dialTimer); this.dialTimer = null; } stopSnd("dial_sound"); },
    stopRing() { if (this.ringKey) { stopSnd(this.ringKey); this.ringKey = null; } },

    onAccepted(d) {
      const who = d && d.sender;
      if (!who) return;
      if (this.state === "idle") return;                 // stale event
      if (who.toLowerCase() === this.me) return;         // my own echo
      this.stopDial();
      if (this.state === "outgoing") this.setStatus("Connecting…");
      this.connectTo(who);
    },
    // A single place that decides the header line, so "Calling…" can't linger
    // after the state has moved on.
    refreshStatus() {
      if (this.ending) return;                                 // the outcome owns it
      if (this.state === "active" && this.startedAt) return;   // timer owns it
      if (this.state === "outgoing") {
        this.setStatus(this.activeRemotes() ? "Connecting…" : "Calling…");
      } else if (this.state === "active") {
        this.setStatus("Connecting…");
      }
    },
    onRejected(d) {
      // Not in a call → nothing to reject. Without this, a late `call_rejected`
      // from a previous call tears down a NEW one that has just started.
      if (this.state === "idle") return;
      // 1:1: the only callee declined → end. Multi-party add declined → drop
      // that ringing tile; the call continues for the rest.
      const lc = (d && d.sender || "").toLowerCase();
      // My own username here means the echo case again — never treat it as the
      // other side declining.
      if (lc && lc === this.me) return;
      const who = (d && d.sender) || "They";
      const soloCall = this.activeRemotes() === 0 && Object.keys(this.pending).length <= 1;
      this.stopDial();
      if (lc) this.removePending(lc, { keepAlive: true });
      if (soloCall || (this.activeRemotes() === 0 && Object.keys(this.pending).length === 0)) {
        // 1:1 — the only person we were calling turned us down. "Busy" is what
        // a phone says, and it stays on screen long enough to be read.
        this.endWith("Busy");
      } else {
        // Multi-party: the call continues for everyone else, so this one is
        // genuinely just a notice.
        toast(who + " declined");
      }
    },

    // ── incoming ──
    onIncoming(d) {
      const from = d && d.sender;
      if (!from) return;
      // A ring from my own username is my own call coming back to me — the
      // account is signed in on more than one device and the server fanned the
      // invite to the whole room. Auto-declining it (the old behaviour) sent
      // `reject_call` for the call this device had just placed, so the caller
      // saw "they declined" while the other device rang on. The server no
      // longer echoes it; this is the belt to that braces, and it also covers
      // an older server.
      if (from.toLowerCase() === this.me) return;
      // Still showing the last call's outcome → that call is over in every
      // sense that matters. Drop the beat and take this one, rather than
      // declining a real caller because of a 1.5s label.
      if (this.ending) this.cleanup();
      // Already in a call → can't take a second one. Declining is right here:
      // it is a genuinely different person on a genuinely different call.
      if (this.isBusy()) { this.socket.emit("reject_call", { recipient: from }); return; }
      this.incomingFrom = from;
      this.kind = d.kind || "audio";
      this.incomingOthers = Array.isArray(d.otherParticipants) ? d.otherParticipants.slice() : [];
      this.isCaller = false;
      this.state = "incoming";
      $("cp-name").textContent = nm(from);
      const more = this.incomingOthers.length;
      $("cp-sub").textContent =
        (more ? from + " & " + more + " more · " : "") +
        (this.kind === "video" ? "Incoming video call" : "Incoming voice call");
      this.loadAvatar(from).then((url) => paintAvatar($("cp-avatar"), from, url));
      paintAvatar($("cp-avatar"), from, this.avatarCache[from.toLowerCase()] || null);
      const pill = $("call-incoming");
      pill.classList.remove("hidden", "anim");
      void pill.offsetWidth;
      pill.classList.add("anim");
      const rf = typeof ringtoneFile === "function" ? ringtoneFile() : "ringtone";
      this.ringKey = rf || null;
      if (rf) playSnd(rf, true);
    },
    async accept() {
      if (this.state !== "incoming") return;
      $("call-incoming").classList.add("hidden");
      this.stopRing();
      try { await this.getMedia(); }
      catch (e) { this.decline(); toast("Microphone access is required for calls."); return; }
      const caller = this.incomingFrom;
      const others = this.incomingOthers.slice();
      this.state = "active";
      this.show("full");
      this.attachSelf();
      this.setStatus("Connecting…");
      // Tell the caller we accepted; the server fans `participant_joined` to
      // the others so they open a peer to us too.
      this.socket.emit("accept_call", { recipient: caller, otherParticipants: others });
      this.connectTo(caller);
      others.forEach((u) => this.connectTo(u));
      this.render();
    },
    decline() {
      $("call-incoming").classList.add("hidden");
      this.stopRing();
      if (this.incomingFrom) this.socket.emit("reject_call", { recipient: this.incomingFrom });
      this.cleanup();
    },

    // ── add member ──
    openAddPicker() {
      if (this.activeRemotes() >= MAX_PEOPLE - 1) { toast("Call is full (" + MAX_PEOPLE + " people max)"); return; }
      const list = $("ca-list");
      if (!list) return;
      list.innerHTML = "";
      let people = [];
      try { people = typeof contactPeople === "function" ? contactPeople() : []; } catch (_) {}
      // Exclude me + everyone already in the call.
      const inCall = new Set([this.me, ...Object.keys(this.peers)]);
      people = people.filter((p) => !inCall.has((p.name || "").toLowerCase()));
      if (!people.length) {
        list.innerHTML = '<div class="ca-empty">No contacts to add.</div>';
      } else {
        people.forEach((p) => {
          const row = document.createElement("button");
          row.className = "ca-row"; row.type = "button";
          const av = document.createElement("span"); av.className = "ca-av";
          paintAvatar(av, p.name, p.avatar ? (/^https?:|^\//.test(p.avatar) ? p.avatar : null) : null);
          const nmEl = document.createElement("span"); nmEl.className = "ca-name"; nmEl.textContent = nm(p.name);
          row.appendChild(av); row.appendChild(nmEl);
          row.addEventListener("click", () => { this.addMember(p.name); this.closeAddPicker(); });
          list.appendChild(row);
        });
      }
      $("call-add").classList.remove("hidden");
    },
    closeAddPicker() { const o = $("call-add"); if (o) o.classList.add("hidden"); },
    addMember(name) {
      const lc = (name || "").toLowerCase();
      if (!lc || lc === this.me || this.peers[lc]) return;
      if (this.activeRemotes() >= MAX_PEOPLE - 1) { toast("Call is full (" + MAX_PEOPLE + " people max)"); return; }
      // The new member needs to know who's already here so it meshes with all.
      this.socket.emit("add_to_call", {
        recipient: lc,
        otherParticipants: Object.keys(this.peers),
        kind: this.kind,
      });
      this.addPending(name); // show them ringing on my side immediately
      toast("Inviting " + name + "…");
    },

    // ── active / timer ──
    goActive() {
      if (this.ending) return;                    // already on the way out
      if (this.state === "active" && this.timer) return;
      this.stopDial(); this.stopRing(); this.clearDialDeadline();
      this.state = "active";
      if (!this.startedAt) this.startedAt = Date.now();
      if (!this.timer) { this.timer = setInterval(() => this.tick(), 1000); this.tick(); }
      this.render();
    },
    tick() {
      const s = Math.max(0, Math.floor((Date.now() - this.startedAt) / 1000));
      const txt = Math.floor(s / 60) + ":" + (s % 60 < 10 ? "0" : "") + (s % 60);
      this.setStatus(txt);
      const mt = $("call-mini-time"); if (mt) mt.textContent = txt;
    },

    end() {
      const others = Object.keys(this.peers);
      if (others.length) {
        // Leave: tell one peer via end_call, the rest get participant_left.
        this.socket.emit("end_call", { recipient: others[0], otherParticipants: others.slice(1) });
      }
      // …and anyone still ringing stops ringing.
      this.cancelRinging();
      playSnd("hangup");
      this.cleanup();
    },

    toggleMute() {
      this.muted = !this.muted;
      if (this.localStream) this.localStream.getAudioTracks().forEach((t) => (t.enabled = !this.muted));
      this.attachSelf();   // reflect it on your own tile, not just the button
      this.render();
      toast(this.muted ? "Microphone off" : "Microphone on");
    },
    // ── screen sharing ──────────────────────────────────────────────────
    //
    // The one thing a browser can do that a phone cannot, so on web it is a
    // first-class control rather than a menu item. It rides the video sender
    // that is already there: the camera track is parked, the display track
    // takes its slot via replaceTrack, and the peers see a new picture without
    // a single line of signalling. Only an audio call has no video sender to
    // borrow, and that is the one case that renegotiates.

    /**
     * Put `track` in this peer's outgoing video slot.
     * @returns true if the connection needs a fresh offer to carry it.
     */
    async attachVideoTrack(peer, track) {
      const pc = peer.pc;
      const live = pc.getSenders().find((sn) => sn.track && sn.track.kind === "video");
      if (live) { await live.replaceTrack(track); return false; }
      // A sender with no track: the slot exists (we started as video and turned
      // the camera off, or the peer offered video we never matched) — reuse it
      // rather than stacking a second m-line on the connection.
      const tx = pc.getTransceivers().find(
        (t) => t.sender && !t.sender.track &&
               ((t.receiver && t.receiver.track && t.receiver.track.kind === "video") ||
                (t.mid !== null && String(t.mid) !== "0"))
      );
      if (tx) {
        await tx.sender.replaceTrack(track);
        try { tx.direction = "sendrecv"; } catch (_) {}
        return true;
      }
      if (track) pc.addTrack(track, this.screenStream || this.localStream);
      return !!track;
    },

    /**
     * Screen content is text far more often than it is motion.
     *
     * The defaults are tuned for a talking head: WebRTC will happily drop a
     * shared editor to a quarter of its resolution to protect the frame rate,
     * which is precisely backwards — unreadable code at 30fps is worth less
     * than readable code at 8. So the track is hinted as detail and the encoder
     * is told to give up frames before pixels.
     */
    async tuneScreenSender(peer) {
      const sn = peer.pc.getSenders().find((x) => x.track && x.track.kind === "video");
      if (!sn) return;
      try {
        const params = sn.getParameters();
        params.degradationPreference = "maintain-resolution";
        if (!params.encodings || !params.encodings.length) params.encodings = [{}];
        params.encodings[0].maxBitrate = 5000000;
        params.encodings[0].maxFramerate = 15;
        await sn.setParameters(params);
      } catch (_) { /* not every browser lets us; the hint alone still helps */ }
    },
    async restoreCameraSender(peer) {
      const sn = peer.pc.getSenders().find((x) => x.track && x.track.kind === "video");
      if (!sn) return;
      try {
        await tuneCameraSender(peer.pc);
      } catch (_) {}
    },

    async toggleScreen() {
      if (this.sharing) { this.stopScreen(); return; }
      if (this.state === "idle" || this.ending) return;
      if (!navigator.mediaDevices || !navigator.mediaDevices.getDisplayMedia) {
        toast("Screen sharing isn't supported in this browser");
        return;
      }
      let stream;
      try {
        stream = await navigator.mediaDevices.getDisplayMedia({
          video: { frameRate: { ideal: 15, max: 30 } },
          // Tab audio when the browser offers it; never fatal if it doesn't.
          audio: false,
        });
      } catch (e) {
        // A cancelled picker is a decision, not a failure — say nothing.
        if (e && (e.name === "NotAllowedError" || e.name === "AbortError")) return;
        toast("Couldn't start screen sharing");
        return;
      }
      // The call may have ended while the picker was open.
      if (this.state === "idle") { stream.getTracks().forEach((t) => t.stop()); return; }

      const track = stream.getVideoTracks()[0];
      if (!track) { stream.getTracks().forEach((t) => t.stop()); return; }
      try { track.contentHint = "detail"; } catch (_) {}
      this.screenStream = stream;
      this.sharing = true;
      // Park the camera rather than stopping it: stopping releases the device
      // and the light goes off, and getting it back means a fresh permission
      // round-trip and a visible stall when sharing ends.
      this.camTrack = (this.localStream && this.localStream.getVideoTracks()[0]) || null;
      if (this.camTrack) this.camTrack.enabled = false;

      // The browser's own "Stop sharing" bar is the control most people reach
      // for. It does not go through our button, so the track has to tell us.
      track.onended = () => this.stopScreen();

      const peers = Object.values(this.peers);
      let renegotiate = false;
      for (const peer of peers) {
        try {
          if (await this.attachVideoTrack(peer, track)) renegotiate = true;
          await this.tuneScreenSender(peer);
        } catch (_) {}
      }
      for (const peer of peers) {
        this.socket.emit("camera_toggle", { recipient: peer.lc, enabled: true, screen: true });
        // Only an audio call reaches here: it had no video slot to borrow, so
        // the new one has to be described to the other end.
        if (renegotiate) this.sendOffer(peer);
      }
      this.attachSelf();
      this.render();
      toast("Sharing your screen");
    },

    stopScreen() {
      if (!this.sharing) return;
      this.sharing = false;
      const stream = this.screenStream;
      this.screenStream = null;
      if (stream) stream.getTracks().forEach((t) => { t.onended = null; t.stop(); });

      const cam = this.camTrack;
      this.camTrack = null;
      // Hand the camera back its slot — or empty the slot if there is no camera
      // (a voice call, or video with the camera switched off).
      const wantCam = !!cam && this.kind === "video" && !this.cameraOff;
      if (cam) cam.enabled = wantCam;
      Object.values(this.peers).forEach((peer) => {
        const sn = peer.pc.getSenders().find((x) => x.track && x.track.kind === "video");
        const put = wantCam ? cam : null;
        if (sn) { sn.replaceTrack(put).catch(() => {}); }
        this.restoreCameraSender(peer);
        this.socket.emit("camera_toggle", { recipient: peer.lc, enabled: wantCam, screen: false });
      });
      this.attachSelf();
      this.render();
    },

    toggleCamera() {
      if (this.sharing) {
        // The camera is parked behind the share. Flip the intent so it comes
        // back in the state you asked for, but tell the peers nothing: what
        // they are receiving is the screen, and a "video off" here would blank
        // it on their end.
        this.cameraOff = !this.cameraOff;
        this.render();
        toast(this.cameraOff ? "Camera will stay off" : "Camera on when sharing stops");
        return;
      }
      if (this.kind !== "video") { toast("Start a video call to use your camera"); return; }
      this.cameraOff = !this.cameraOff;
      if (this.localStream) this.localStream.getVideoTracks().forEach((t) => (t.enabled = !this.cameraOff));
      Object.keys(this.peers).forEach((lc) => this.socket.emit("camera_toggle", { recipient: lc, enabled: !this.cameraOff }));
      this.attachSelf();
      this.render();
      toast(this.cameraOff ? "Camera off" : "Camera on");
    },
    onPeerCamera(d) {
      const from = (d && d.sender || "").toLowerCase();
      const peer = this.peers[from];
      if (!peer) return;
      peer.camOff = !d.enabled;
      peer.sharing = !!(d && d.screen) && !!d.enabled;
      this.paintTile(peer);
      // A share can arrive mid-voice-call, which turns this into a call with a
      // picture in it — the layout has to catch up.
      this.render();
    },

    // ── grid UI ──
    makeTile(peer) {
      const grid = $("call-grid");
      if (!grid) return;
      const tile = document.createElement("div");
      tile.className = "gtile";
      tile.dataset.peer = peer.lc;
      const vid = document.createElement("video");
      // MUTED on purpose: audio is played by the dedicated <audio> below.
      // The tile's <video> is `display:none` whenever the peer's camera is off
      // (and always, in an audio call), and a hidden media element is not a
      // reliable audio sink — Safari in particular refuses to play one. Routing
      // sound through an always-present element is what makes audio-only calls
      // work at all, and stops sound cutting out when someone hides video.
      vid.autoplay = true; vid.playsInline = true; vid.muted = true;
      const av = document.createElement("div"); av.className = "gt-av";
      const nmEl = document.createElement("div"); nmEl.className = "gt-name"; nmEl.textContent = nm(peer.name);
      const st = document.createElement("div"); st.className = "gt-state";
      // Their second camera ("Both"): a window over the video; click it to swap.
      const ivid = document.createElement("video");
      ivid.className = "gt-inset"; ivid.autoplay = true; ivid.playsInline = true; ivid.muted = true;
      ivid.title = "Tap to swap";
      ivid.addEventListener("click", (ev) => {
        ev.stopPropagation();
        const a = vid.srcObject, b = ivid.srcObject;
        vid.srcObject = b; ivid.srcObject = a;
        peer.swapped = !peer.swapped;
        vid.play().catch(() => {}); ivid.play().catch(() => {});
      });
      tile.appendChild(vid); tile.appendChild(ivid); tile.appendChild(av); tile.appendChild(nmEl); tile.appendChild(st);
      peer.ivid = ivid;
      grid.appendChild(tile);

      const aud = document.createElement("audio");
      aud.autoplay = true; aud.playsInline = true;
      aud.dataset.peer = peer.lc;
      (document.getElementById("call-audio-sinks") || document.body).appendChild(aud);

      peer.tile = tile; peer.vid = vid; peer.av = av; peer.aud = aud; peer.stateEl = st;
      this.paintTile(peer);
    },
    attachPeerStream(peer) {
      if (!peer.stream) return;
      peer.swapped = false;
      if (peer.vid) { peer.vid.srcObject = peer.stream; peer.vid.play().catch(() => {}); }
      if (peer.ivid) {
        peer.ivid.srcObject = peer.inset || null;
        if (peer.inset) peer.ivid.play().catch(() => {});
      }
      if (peer.aud) {
        peer.aud.srcObject = peer.stream;
        // Autoplay can be refused until the page has been interacted with; the
        // call UI always follows a click, but retry once just in case.
        peer.aud.play().catch(() => { setTimeout(() => peer.aud && peer.aud.play().catch(() => {}), 300); });
      }
      this.paintTile(peer);
    },
    paintTile(peer) {
      if (!peer.tile) return;
      paintAvatar(peer.av, peer.name, this.avatarCache[peer.lc] || null);
      // A shared screen counts as video even in a voice call — that is the
      // whole point of being able to start one without hanging up first.
      const hasVideo = (this.kind === "video" || peer.sharing) && !peer.camOff && peer.stream &&
        peer.stream.getVideoTracks().some((t) => t.readyState === "live");
      peer.tile.classList.toggle("cam-on", !!hasVideo);
      peer.tile.classList.toggle("screen", !!peer.sharing);
      const hasInset = !!hasVideo && !!peer.inset &&
        peer.inset.getVideoTracks().some((t) => t.readyState === "live" && !t.muted);
      if (peer.ivid && !hasInset && peer.swapped) {
        // The window went away while swapped: the main picture goes back where it was.
        peer.vid.srcObject = peer.stream; peer.ivid.srcObject = null; peer.swapped = false;
      }
      if (peer.ivid && hasInset && peer.ivid.srcObject !== peer.inset && !peer.swapped) {
        peer.ivid.srcObject = peer.inset; peer.ivid.play().catch(() => {});
      }
      peer.tile.classList.toggle("has-inset", hasInset);
      // Say what this peer is doing. Previously a tile showed an avatar and a
      // name whether the person was connecting, connected, or silently failing,
      // so there was no way to tell a slow connection from a broken one.
      if (peer.stateEl) {
        const st = peer.connState || "new";
        let label = "";
        if (st === "connected" || st === "completed") label = "";
        else if (st === "failed") label = "Reconnecting…";
        else if (st === "disconnected") label = "Connection lost…";
        else label = peer.everConnected ? "Reconnecting…" : "Connecting…";
        peer.stateEl.textContent = label;
        peer.tile.classList.toggle("unstable", !!label);
        peer.tile.classList.toggle("cam-off-badge",
          this.kind === "video" && !!peer.camOff && !peer.sharing && !label);
      }
    },
    selfTileEl() {
      let tile = document.getElementById("gtile-self");
      const grid = $("call-grid");
      if (!grid) return null;
      if (!tile) {
        tile = document.createElement("div");
        tile.className = "gtile self"; tile.id = "gtile-self";
        const vid = document.createElement("video");
        vid.id = "gt-self-vid"; vid.autoplay = true; vid.playsInline = true; vid.muted = true;
        const av = document.createElement("div"); av.className = "gt-av"; av.id = "gt-self-av";
        const nm = document.createElement("div"); nm.className = "gt-name"; nm.textContent = "You";
        tile.appendChild(vid); tile.appendChild(av); tile.appendChild(nm);
        grid.insertBefore(tile, grid.firstChild);
      }
      return tile;
    },
    attachSelf() {
      const tile = this.selfTileEl();
      if (!tile) return;
      const vid = document.getElementById("gt-self-vid");
      paintAvatar(document.getElementById("gt-self-av"), this.me, this.avatarCache[this.me] || null);
      // Sharing wins over the camera: it is what the others are seeing, so it
      // is what your own tile has to show.
      const hasVideo = this.sharing
        ? !!(this.screenStream && this.screenStream.getVideoTracks().length)
        : this.kind === "video" && !this.cameraOff && this.localStream &&
          this.localStream.getVideoTracks().length;
      if (hasVideo) {
        vid.srcObject = this.sharing ? this.screenStream : this.localStream;
        vid.play().catch(() => {});
        // Never mirror a screen — mirrored text is unreadable.
        vid.style.transform = (!this.sharing && cpref("calls::Mirror front camera", true))
          ? "scaleX(-1)" : "none";
      } else {
        vid.srcObject = null;
      }
      tile.classList.toggle("cam-on", !!hasVideo);
      tile.classList.toggle("screen", !!this.sharing);
      tile.classList.toggle("me-muted", !!this.muted);
      const sn = tile.querySelector(".gt-name");
      if (sn) sn.textContent = this.sharing ? "You · sharing" : (this.muted ? "You · muted" : "You");
    },
    renderGrid() {
      const grid = $("call-grid");
      if (!grid) return;
      this.selfTileEl(); // ensure self tile exists & is first
      this.attachSelf();
      grid.dataset.count = String(1 + this.activeRemotes() + Object.keys(this.pending).length);
      this.syncLayout();
    },

    /**
     * Choose the layout from who is actually on the call.
     *
     * Exactly one other person (connected OR still ringing) is a conversation,
     * not a meeting: they get the whole screen and I become a thumbnail. Three
     * or more keeps the grid, which is what a grid is for.
     *
     * Called from renderGrid rather than render, because it depends on the
     * participant set and render() runs before the dialled person has been
     * added — which is why the class never appeared on an outgoing call.
     */
    syncLayout() {
      const ov = $("call-overlay");
      if (!ov) return;
      const others = this.activeRemotes() + Object.keys(this.pending).length;
      ov.classList.toggle("solo", others === 1);
    },

    // ── The dock ────────────────────────────────────────────────────────
    // Controls slide away when the pointer goes quiet and return when it comes
    // near the bottom of the window, like the macOS Dock. During a call the
    // thing worth looking at is the other person.

    /**
     * Slide the dock, with the Web Animations API rather than a CSS transition.
     *
     * A transition here is at the mercy of the cascade: this app carries
     * blanket `transition-duration: …!important` rules for reduce-motion, and
     * any one of them flattens the slide to nothing — which is why it snapped
     * instead of moving. A scripted animation is not a transition and cannot be
     * flattened, so the dock slides or it does not, with nothing in between.
     */
    /** True on a device with no hovering pointer — phones, tablets. */
    dockIsTouch() {
      try { return window.matchMedia("(hover: none)").matches; } catch (_) { return false; }
    },

    dockSlide(hide) {
      // A touchscreen has no cursor to summon the bar back with, so it never
      // hides there. The stylesheet already pins it open — but a Web Animations
      // transform OVERRIDES a stylesheet, so without this guard the script
      // would slide it away anyway and leave the controls unreachable.
      if (this.dockIsTouch()) return;
      const c = $("call-controls");
      if (!c || typeof c.animate !== "function") return;

      // READ BEFORE CANCEL. cancel() drops the previous animation's
      // `fill: forwards`, so the computed transform snaps back to the base
      // value the moment it is called. Reading after cancelling therefore
      // always returned translateY(0) — and the SHOW slide animated from 0 to
      // 0, i.e. did nothing, which is why the bar appeared instantly.
      const cs = getComputedStyle(c);
      const fromTransform = cs.transform === "none" ? "translateY(0)" : cs.transform;
      const fromOpacity = cs.opacity;
      if (this.dockAnim) { try { this.dockAnim.cancel(); } catch (_) {} }

      // OPACITY IS ANIMATED HERE, not by CSS. Leaving it to a stylesheet
      // transition meant the reduce-motion rules crushed it to nothing: the bar
      // went transparent instantly and then slid where nobody could see it. A
      // slide you cannot see is indistinguishable from no slide.
      this.dockAnim = c.animate(
        [
          { transform: fromTransform, opacity: fromOpacity },
          { transform: hide ? "translateY(140%)" : "translateY(0)", opacity: hide ? 0 : 1 },
        ],
        {
          duration: 340,
          // A panel travelling its own height: even, unhurried, no overshoot.
          // NOT the app's default --ease, which front-loads most of the
          // distance into the first quarter and reads as a snap.
          easing: "cubic-bezier(0.4, 0.02, 0.2, 1)",
          fill: "forwards",
        }
      );
    },

    /** Show the dock and restart the idle countdown. */
    dockPoke() {
      const ov = $("call-overlay");
      if (!ov) return;
      if (ov.classList.contains("dock-hidden")) this.dockSlide(false);
      ov.classList.remove("dock-hidden");
      if (this.dockTimer) clearTimeout(this.dockTimer);
      // Never auto-hide while a control has keyboard focus or the pointer is
      // resting on one — hiding the thing someone is about to click is the one
      // behaviour that makes an auto-hiding bar infuriating.
      this.dockTimer = setTimeout(() => {
        const c = $("call-controls");
        const focusInside = c && c.contains(document.activeElement);
        const hovered = c && c.matches(":hover");
        if (focusInside || hovered) { this.dockPoke(); return; }
        // An incoming call has no dock to hide, and a minimised call has no
        // window to hide it in.
        if (this.state === "incoming") return;
        if (this.dockIsTouch()) return;   // never auto-hide without a cursor
        ov.classList.add("dock-hidden");
        this.dockSlide(true);
      }, this.DOCK_IDLE_MS);
    },

    /** Wire the dock once per page; the listeners live for the session. */
    dockInit() {
      if (this.dockReady) return;
      this.dockReady = true;
      const ov = $("call-overlay");
      if (!ov) return;

      // The strip along the bottom edge that summons it back.
      const zone = document.createElement("div");
      zone.className = "call-dock-zone";
      zone.setAttribute("aria-hidden", "true");
      const full = ov.querySelector(".call-full");
      (full || ov).appendChild(zone);

      ov.addEventListener("pointermove", (e) => {
        // Proximity, not just any movement: sweeping the cursor across the
        // middle of the video should not keep flashing the bar up. Below the
        // threshold it reveals; above it, movement only delays the hide.
        const nearBottom = e.clientY > window.innerHeight - 140;
        if (nearBottom || !ov.classList.contains("dock-hidden")) this.dockPoke();
      });
      zone.addEventListener("pointerenter", () => this.dockPoke());
      // Keyboard users never move a pointer, so focus has to count as intent.
      ov.addEventListener("focusin", () => this.dockPoke());
      ov.addEventListener("keydown", () => this.dockPoke());
      // A touch anywhere toggles, matching the phone clients. The CSS already
      // pins the dock open on hover:none devices, so this only matters on a
      // hybrid laptop with a touchscreen.
      ov.addEventListener("pointerdown", (e) => {
        if (e.pointerType === "touch") this.dockPoke();
      });
    },

    // ── window mode ──
    show(mode) {
      const ov = $("call-overlay");
      ov.classList.remove("hidden", "full", "mini");
      ov.classList.add(mode, "mesh");
      $("call-mini").classList.toggle("hidden", mode !== "mini");
      if (mode === "full") {
        this.dockInit();
        // Slide the bar up on first open. The footer used to do this itself
        // with a CSS animation, but it re-ran on every rebuild; one scripted
        // slide, owned by the dock, replaces it.
        if (!this.dockShown) {
          this.dockShown = true;
          const c = $("call-controls");
          if (c && typeof c.animate === "function") {
            c.animate(
              [
                { transform: "translateY(140%)", opacity: 0 },
                { transform: "translateY(0)", opacity: 1 },
              ],
              { duration: 340, easing: "cubic-bezier(0.4, 0.02, 0.2, 1)" }
            );
          }
        }
        this.dockPoke();
      }
    },
    minimize() {
      this.show("mini");
      const first = Object.values(this.peers)[0];
      const name = first ? first.name : (this.incomingFrom || "");
      paintAvatar($("call-mini-av"), name, first ? (this.avatarCache[first.lc] || null) : null);
      $("call-mini-name").textContent = name || "Call";
      // A rebuild during the outcome beat must not paint "Calling…" back over
      // "Busy" — the status line is the source of truth once we are ending.
      $("call-mini-time").textContent =
        (this.ending || this.state === "active") ? $("call-status").textContent : "Calling…";
    },
    expand() { this.show("full"); this.render(); },
    wireMiniDrag() {
      const mini = $("call-mini");
      let d = null;
      mini.addEventListener("pointerdown", (e) => {
        if (e.target.closest(".call-mini-end")) return;
        d = { x: e.clientX, y: e.clientY, left: mini.offsetLeft, top: mini.offsetTop, moved: false };
        mini.setPointerCapture(e.pointerId);
        mini.classList.add("dragging");
      });
      mini.addEventListener("pointermove", (e) => {
        if (!d) return;
        const dx = e.clientX - d.x, dy = e.clientY - d.y;
        if (Math.abs(dx) > 3 || Math.abs(dy) > 3) d.moved = true;
        const nl = Math.max(6, Math.min(window.innerWidth - mini.offsetWidth - 6, d.left + dx));
        const nt = Math.max(6, Math.min(window.innerHeight - mini.offsetHeight - 6, d.top + dy));
        mini.style.left = nl + "px"; mini.style.top = nt + "px"; mini.style.right = "auto"; mini.style.bottom = "auto";
      });
      const up = () => { if (!d) return; const moved = d.moved; d = null; mini.classList.remove("dragging"); if (!moved) this.expand(); };
      mini.addEventListener("pointerup", up);
      mini.addEventListener("pointercancel", () => { d = null; mini.classList.remove("dragging"); });
    },

    // ── render top + controls ──
    setStatus(t) { const s = $("call-status"); if (s) s.textContent = t; },
    setName(t) { const n = $("call-name"); if (n) n.textContent = t; },
    titleText() {
      const names = Object.values(this.peers).map((p) => p.name);
      if (names.length === 0) return "";
      if (names.length === 1) return names[0];
      return (1 + names.length) + " people";
    },
    cbtn(icon, label, opts) {
      opts = opts || {};
      const b = document.createElement("button");
      b.className = "cbtn" + (opts.on ? " on" : "") + (opts.cls ? " " + opts.cls : "");
      b.setAttribute("data-glass", "capsule");
      // The caption is no longer drawn, so the label has to survive somewhere a
      // person and a screen reader can still reach it: a tooltip and an
      // accessible name. The visually-hidden span is what assistive tech reads.
      const hint = opts.key ? label + "  (" + opts.key.toUpperCase() + ")" : label;
      b.title = hint;
      b.setAttribute("aria-label", label);
      if (opts.on || opts.cls === "sharing") b.setAttribute("aria-pressed", "true");
      b.innerHTML = '<span class="ic">' + icon + '</span><span class="t">' + label + "</span>";
      b.addEventListener("click", opts.onClick || (() => {}));
      return b;
    },
    render() {
      // Keep the dialed name during outgoing (no peers yet); update once people
      // are connected.
      if (this.state !== "incoming") { const t = this.titleText(); if (t) this.setName(t); }
      this.refreshStatus();
      // Mark the overlay so CSS can differentiate a video call from a voice one.
      const ov = $("call-overlay");
      if (ov) {
        // Sharing turns a voice call into one with a picture in it, so the
        // video layout has to follow the content and not the call's label.
        ov.classList.toggle("video", this.hasPicture());
        ov.classList.toggle("has-remote", this.activeRemotes() > 0);
      }
      this.syncLayout();
      const incoming = this.state === "incoming";
      $("call-min").classList.toggle("hidden", incoming);
      const c = $("call-controls");
      c.innerHTML = "";
      const footer = document.createElement("div");
      footer.className = "call-footer";
      if (incoming) return; // the pill handles accept/decline

      const video = this.kind === "video";
      footer.appendChild(this.cbtn(
        ICON.mic, this.muted ? "Unmute" : "Mute",
        { on: this.muted, key: "m", onClick: () => this.toggleMute() }
      ));
      footer.appendChild(this.cbtn(
        video && this.cameraOff ? ICON.cameraOff : ICON.camera,
        !video ? "Camera" : (this.cameraOff ? "Start video" : "Stop video"),
        { on: video && this.cameraOff, key: "v", onClick: () => this.toggleCamera() }
      ));
      footer.appendChild(this.cbtn(
        ICON.screen, this.sharing ? "Stop sharing" : "Share screen",
        { cls: this.sharing ? "sharing" : "", key: "s", onClick: () => this.toggleScreen() }
      ));
      footer.appendChild(this.cbtn(ICON.add, "Add someone", { onClick: () => this.openAddPicker(), on: false }));

      const hang = document.createElement("button");
      hang.className = "call-hangup";
      hang.setAttribute("data-glass", "capsule");
      hang.setAttribute("data-glass-style", "tinted");
      hang.innerHTML = ICON.phone;
      hang.title = "End call";
      hang.setAttribute("aria-label", "End call");
      hang.addEventListener("click", () => this.end());
      footer.appendChild(hang);
      c.appendChild(footer);
    },

    cleanup() {
      this.stopDial(); this.stopRing(); this.clearDialDeadline();
      if (this.endTimer) { clearTimeout(this.endTimer); this.endTimer = null; }
      this.ending = false;
      const ovEnd = $("call-overlay"); if (ovEnd) ovEnd.classList.remove("ending");
      const ctl = $("call-controls"); if (ctl) ctl.style.visibility = "";
      $("call-incoming").classList.add("hidden");
      if (this.timer) clearInterval(this.timer);
      this.timer = null;
      Object.values(this.peers).forEach((p) => {
        try { p.pc.close(); } catch (_) {}
        if (p.tile) p.tile.remove();
        if (p.aud) { try { p.aud.srcObject = null; p.aud.remove(); } catch (_) {} }
      });
      this.peers = {};
      Object.values(this.pending).forEach((e) => { if (e.timer) clearTimeout(e.timer); if (e.tile) e.tile.remove(); });
      this.pending = {};
      // Release the display capture before anything else — a forgotten
      // getDisplayMedia track leaves the browser's "sharing your screen" bar up
      // after the call is long gone.
      if (this.screenStream) {
        this.screenStream.getTracks().forEach((t) => { t.onended = null; t.stop(); });
        this.screenStream = null;
      }
      this.sharing = false; this.camTrack = null;
      if (this.localStream) { this.localStream.getTracks().forEach((t) => t.stop()); this.localStream = null; }
      const grid = $("call-grid"); if (grid) grid.innerHTML = "";
      const a = $("call-audio"); if (a) a.srcObject = null;
      this.state = "idle"; this.isCaller = false; this.incomingFrom = null; this.incomingOthers = [];
      this.kind = "audio"; this.muted = false; this.cameraOff = false; this.startedAt = 0;
      this.closeAddPicker();
      const ov = $("call-overlay");
      ov.classList.add("hidden");
      ov.classList.remove("full", "mini", "mesh", "video", "has-remote",
        "local-cam-off", "solo", "dock-hidden");
      if (this.dockTimer) { clearTimeout(this.dockTimer); this.dockTimer = null; }
      if (this.dockAnim) { try { this.dockAnim.cancel(); } catch (_) {} this.dockAnim = null; }
      this.dockShown = false;
      const mini = $("call-mini");
      if (mini) { mini.style.left = ""; mini.style.top = ""; mini.style.right = ""; mini.style.bottom = ""; mini.classList.add("hidden"); }
    },
  };

  window.Call = Call;
})();
