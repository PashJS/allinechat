/*
 * Alline — media viewer.
 *
 * Full-screen photo/video viewer for chats (and anywhere else media opens):
 *
 *   MediaViewer.open(items, index, options)
 *
 *   items:   [{ kind: "image"|"video", url, poster?, caption?,
 *               who?: { name, avatar?: () => Node, time? } }, …]
 *   options: { menu?: (item) => [{ label, icon, fn }],   // the ⋯ menu
 *              openMenu?: (entries, x, y) => void,       // the app's context menu
 *              video?: { muted, pip, loopShort } }        // Settings → Media
 *
 * One slide on screen at a time; the chevrons (or ←/→, or a swipe) slide the
 * next one in over 0.5 s. Only the visible slide holds a <video>; a slide that
 * leaves is paused and its source released, so nothing keeps playing or
 * downloading behind the viewer. Esc, X, or a click beside the media closes.
 */
(function () {
  "use strict";

  const SLIDE_MS = 500;
  const FADE_MS = 200;

  let root = null;        // .mview, while open
  let items = [];
  let index = 0;
  let opts = {};
  let slide = null;       // the slide on screen
  let busy = false;       // a slide transition is running
  let queued = 0;         // a direction asked for while busy (latest wins)
  let gen = 0;            // bumps on close: stale timers/handlers do nothing
  let returnFocus = null;
  let refs = {};

  const icon = (n, size) => (typeof sfIcon === "function" ? sfIcon(n, size ? { size } : undefined) : "");
  const reduced = () => document.body.classList.contains("reduce-motion");

  function h(tag, cls, attrs) {
    const n = document.createElement(tag);
    if (cls) n.className = cls;
    if (attrs) for (const k in attrs) n.setAttribute(k, attrs[k]);
    return n;
  }

  // ── open / close ────────────────────────────────────────────────────────
  function open(list, at, options) {
    const clean = (list || []).filter((it) => it && it.url && (it.kind === "image" || it.kind === "video"));
    if (!clean.length) return;
    if (root) closeNow();
    items = clean;
    index = Math.max(0, Math.min(at | 0, items.length - 1));
    opts = options || {};
    returnFocus = document.activeElement;
    build();
    slide = makeSlide(items[index]);
    refs.stage.appendChild(slide);
    activate(slide);
    paintChrome();
    preload();
    document.documentElement.classList.add("mview-active");
    document.body.appendChild(root);
    // Next frame, so the fade actually runs from 0.
    requestAnimationFrame(() => root && root.classList.add("show"));
    // Focus the dialog itself (keys work at once) without lighting a ring on X.
    root.focus({ preventScroll: true });
    document.addEventListener("keydown", onKey, true);
  }

  function close() {
    if (!root) return;
    const r = root;
    ++gen;
    teardown();
    r.classList.remove("show");
    setTimeout(() => r.remove(), reduced() ? 0 : FADE_MS);
  }

  // Immediate (opening another set while one is up).
  function closeNow() {
    if (!root) return;
    const r = root;
    ++gen;
    teardown();
    r.remove();
  }

  function teardown() {
    document.removeEventListener("keydown", onKey, true);
    document.documentElement.classList.remove("mview-active");
    root.querySelectorAll("video").forEach(release);
    root = null;
    slide = null;
    busy = false;
    queued = 0;
    const f = returnFocus;
    returnFocus = null;
    if (f && f.isConnected && typeof f.focus === "function") f.focus({ preventScroll: true });
  }

  // ── DOM ─────────────────────────────────────────────────────────────────
  function build() {
    root = h("div", "mview", { role: "dialog", "aria-modal": "true", "aria-label": "Media viewer", tabindex: "-1" });
    const stage = h("div", "mview-stage");

    const top = h("div", "mview-top");
    const who = h("div", "mview-who");
    const whoAv = h("div", "mview-who-av");
    const whoText = h("div", "mview-who-text");
    const whoName = h("div", "mview-who-name");
    const whoTime = h("div", "mview-who-time");
    whoText.append(whoName, whoTime);
    who.append(whoAv, whoText);
    const count = h("div", "mview-count", { "aria-live": "polite" });
    const actions = h("div", "mview-actions");
    const more = h("button", "mview-btn", { type: "button", "aria-label": "More", "aria-haspopup": "menu" });
    more.innerHTML = icon("ellipsis");
    const closeBtn = h("button", "mview-btn", { type: "button", "aria-label": "Close" });
    closeBtn.innerHTML = icon("xmark");
    actions.append(more, closeBtn);
    top.append(who, count, actions);

    const prev = h("button", "mview-nav mview-prev", { type: "button", "aria-label": "Previous" });
    prev.innerHTML = icon("chevronLeft");
    const next = h("button", "mview-nav mview-next", { type: "button", "aria-label": "Next" });
    next.innerHTML = icon("chevronRight");

    const caption = h("div", "mview-caption");

    root.append(stage, top, prev, next, caption);
    refs = { stage, whoAv, whoName, whoTime, count, more, close: closeBtn, prev, next, caption, top };

    closeBtn.addEventListener("click", close);
    prev.addEventListener("click", () => go(-1));
    next.addEventListener("click", () => go(1));
    more.addEventListener("click", () => {
      const it = items[index];
      const entries = (opts.menu ? opts.menu(it) : defaultMenu(it)) || [];
      if (!entries.length) return;
      const r = more.getBoundingClientRect();
      if (opts.openMenu) opts.openMenu(entries, r.right, r.bottom + 6);
    });
    // A click beside the media (the stage's empty area) closes; on the media doesn't.
    stage.addEventListener("click", (e) => {
      if (e.target === stage || e.target.classList.contains("mview-slide")) close();
    });
    // Swipe on touch screens: a mostly-horizontal flick of 50 px or more.
    let sx = 0, sy = 0, tracking = false;
    stage.addEventListener("pointerdown", (e) => {
      if (e.pointerType !== "touch") return;
      tracking = true; sx = e.clientX; sy = e.clientY;
    });
    stage.addEventListener("pointerup", (e) => {
      if (!tracking) return;
      tracking = false;
      const dx = e.clientX - sx, dy = e.clientY - sy;
      if (Math.abs(dx) >= 50 && Math.abs(dx) > Math.abs(dy) * 1.5) go(dx < 0 ? 1 : -1);
    });
    stage.addEventListener("pointercancel", () => { tracking = false; });
  }

  function defaultMenu(it) {
    return [{ label: "Save", icon: icon("squareAndArrowDown"), fn: () => download(it) }];
  }

  function download(it) {
    const a = document.createElement("a");
    a.href = it.url;
    a.download = "";
    a.rel = "noopener";
    document.body.appendChild(a);
    a.click();
    a.remove();
  }

  function makeSlide(it) {
    const s = h("div", "mview-slide");
    if (it.kind === "video") {
      const v = h("video", "mview-media");
      v.controls = false; // the viewer's own player (buildPlayer)
      v.playsInline = true;
      v.preload = "metadata";
      if (it.poster) v.poster = it.poster;
      const vo = opts.video || {};
      v.muted = !!vo.muted;
      if (vo.pip === false) v.disablePictureInPicture = true;
      if (vo.loopShort) {
        v.addEventListener("loadedmetadata", () => {
          if (isFinite(v.duration) && v.duration > 0 && v.duration <= 12) v.loop = true;
        }, { once: true });
      }
      v.addEventListener("error", () => failed(s, "Couldn't play this video"), { once: true });
      v.dataset.src = it.url; // attached only while the slide is the one on screen
      s.appendChild(buildPlayer(v, vo));
    } else {
      const img = h("img", "mview-media", { alt: it.caption || "Photo", draggable: "false" });
      img.decoding = "async";
      img.addEventListener("error", () => failed(s, "Couldn't load this photo"), { once: true });
      img.src = it.url;
      s.appendChild(img);
    }
    return s;
  }

  // ── the video player ────────────────────────────────────────────────────
  // The viewer's own controls over the <video>: a centre play button, a bar
  // with ±10 s, time, speed, volume, picture-in-picture and full screen, and a
  // progress bar that is redrawn every frame from currentTime (so it glides
  // rather than ticking), with the buffered range under it and a scrubber.
  let lastVolume = 1;          // kept across videos while the page is open
  const SPEEDS = [1, 1.25, 1.5, 2, 0.5];

  function fmtTime(t) {
    if (!isFinite(t) || t < 0) t = 0;
    t = Math.floor(t);
    const hh = Math.floor(t / 3600), mm = Math.floor((t % 3600) / 60), ss = t % 60;
    const two = (n) => (n < 10 ? "0" : "") + n;
    return hh ? hh + ":" + two(mm) + ":" + two(ss) : mm + ":" + two(ss);
  }

  function buildPlayer(v, vo) {
    const wrap = h("div", "mvp");
    const btn = (cls, label, ic) => {
      const b = h("button", "mvp-btn " + cls, { type: "button", "aria-label": label });
      b.innerHTML = icon(ic);
      return b;
    };

    const big = btn("mvp-big", "Play", "playFill");
    const spin = h("div", "mvp-spin", { "aria-hidden": "true" });

    const ui = h("div", "mvp-ui");
    // progress
    const bar = h("div", "mvp-bar", { role: "slider", tabindex: "0", "aria-label": "Seek", "aria-valuemin": "0", "aria-valuemax": "0", "aria-valuenow": "0" });
    const track = h("div", "mvp-track");
    const buf = h("div", "mvp-buf");
    const fill = h("div", "mvp-fill");
    const knob = h("div", "mvp-knob");
    const tip = h("div", "mvp-tip");
    track.append(buf, fill);
    bar.append(track, knob, tip);
    // row
    const row = h("div", "mvp-row");
    const play = btn("mvp-play", "Play", "playFill");
    const back = btn("mvp-skip", "Back 10 seconds", "replay10");
    const fwd = btn("mvp-skip", "Forward 10 seconds", "forward10");
    const time = h("div", "mvp-time");
    const gap = h("div", "mvp-gap");
    const speed = h("button", "mvp-btn mvp-speed", { type: "button", "aria-label": "Playback speed" });
    speed.textContent = "1×";
    const volBox = h("div", "mvp-vol");
    const mute = btn("mvp-mute", "Mute", "speakerWave");
    const vol = h("input", "mvp-volume", { type: "range", min: "0", max: "1", step: "0.01", "aria-label": "Volume" });
    volBox.append(mute, vol);
    const pipOk = vo.pip !== false && document.pictureInPictureEnabled;
    const pip = btn("mvp-pip", "Picture in picture", "rectangleOnRectangle");
    const full = btn("mvp-full", "Full screen", "arrowUpLeftAndArrowDownRight");
    row.append(play, back, fwd, time, gap, speed, volBox);
    if (pipOk) row.append(pip);
    if (document.fullscreenEnabled) row.append(full);
    ui.append(bar, row);
    wrap.append(v, big, spin, ui);

    // Some files (browser-recorded WebM) report Infinity until fully read:
    // fall back to how far the browser can seek, then to what has loaded.
    const dur = () => {
      if (isFinite(v.duration) && v.duration > 0) return v.duration;
      if (v.seekable.length) { const e = v.seekable.end(v.seekable.length - 1); if (isFinite(e) && e > 0) return e; }
      if (v.buffered.length) { const e = v.buffered.end(v.buffered.length - 1); if (isFinite(e) && e > 0) return e; }
      return 0;
    };
    let scrubbing = false, scrubRatio = 0, wasPlaying = false, raf = 0;

    // ── drawing ──
    function setRatio(r) {
      r = Math.max(0, Math.min(1, r || 0));
      fill.style.transform = "scaleX(" + r + ")";
      knob.style.left = r * 100 + "%";
    }
    function drawBuffered() {
      const d = dur();
      if (!d) { buf.style.transform = "scaleX(0)"; return; }
      let end = 0;
      for (let i = 0; i < v.buffered.length; i++) {
        if (v.buffered.start(i) <= v.currentTime + 0.5) end = Math.max(end, v.buffered.end(i));
      }
      buf.style.transform = "scaleX(" + Math.min(1, end / d) + ")";
    }
    function drawTime() {
      const d = dur();
      const t = scrubbing ? scrubRatio * d : v.currentTime;
      time.textContent = fmtTime(t) + " / " + fmtTime(d);
      bar.setAttribute("aria-valuemax", String(Math.floor(d)));
      bar.setAttribute("aria-valuenow", String(Math.floor(t)));
      bar.setAttribute("aria-valuetext", fmtTime(t) + " of " + fmtTime(d));
    }
    // Every frame while playing: the fill follows currentTime continuously.
    function frame() {
      raf = 0;
      if (!v.isConnected) return;
      if (!scrubbing) { const d = dur(); setRatio(d ? v.currentTime / d : 0); }
      drawTime();
      if (!v.paused && !v.ended) raf = requestAnimationFrame(frame);
    }
    function kick() { if (!raf) raf = requestAnimationFrame(frame); }

    function drawState() {
      const playing = !v.paused && !v.ended;
      wrap.classList.toggle("playing", playing);
      wrap.classList.toggle("ended", v.ended);
      play.innerHTML = icon(playing ? "pauseFill" : "playFill");
      play.setAttribute("aria-label", playing ? "Pause" : "Play");
      big.innerHTML = icon(v.ended ? "replay" : "playFill");
      big.setAttribute("aria-label", v.ended ? "Replay" : "Play");
      const m = v.muted || v.volume === 0;
      mute.innerHTML = icon(m ? "speakerSlash" : "speakerWave");
      mute.setAttribute("aria-label", m ? "Unmute" : "Mute");
      vol.value = m ? "0" : String(v.volume);
      vol.style.setProperty("--v", (m ? 0 : v.volume) * 100 + "%");
      speed.textContent = (v.playbackRate === 1 ? "1" : String(v.playbackRate)) + "×";
      full.setAttribute("aria-label", document.fullscreenElement === wrap ? "Exit full screen" : "Full screen");
      wrap.classList.toggle("is-full", document.fullscreenElement === wrap);
      drawTime();
    }

    // ── actions ──
    function toggle() {
      if (v.ended) v.currentTime = 0;
      if (v.paused || v.ended) v.play().catch(() => {});
      else v.pause();
      poke();
    }
    function skip(sec) {
      const d = dur();
      if (!d) return;
      v.currentTime = Math.max(0, Math.min(d, v.currentTime + sec));
      setRatio(v.currentTime / d);
      drawTime();
      poke();
    }
    function toggleMute() {
      if (v.muted || v.volume === 0) { v.muted = false; if (v.volume === 0) v.volume = lastVolume || 1; }
      else v.muted = true;
      poke();
    }
    function toggleFull() {
      if (document.fullscreenElement === wrap) document.exitFullscreen().catch(() => {});
      else wrap.requestFullscreen().catch(() => {});
      poke();
    }

    // ── controls auto-hide while playing ──
    // Hidden after 2.5 s without the pointer moving, unless it rests on the bar.
    let idle = 0, overUi = false;
    function poke() {
      wrap.classList.remove("idle");
      clearTimeout(idle);
      idle = setTimeout(() => {
        if (!v.paused && !v.ended && !scrubbing && !overUi) wrap.classList.add("idle");
      }, 2500);
    }
    wrap.addEventListener("pointermove", poke);
    wrap.addEventListener("keydown", poke);
    ui.addEventListener("pointerenter", () => { overUi = true; });
    ui.addEventListener("pointerleave", () => { overUi = false; poke(); });

    // ── scrubbing ──
    function ratioAt(e) {
      const r = track.getBoundingClientRect();
      return r.width ? (e.clientX - r.left) / r.width : 0;
    }
    function showTip(e) {
      const d = dur();
      if (!d) return;
      const r = Math.max(0, Math.min(1, ratioAt(e)));
      tip.textContent = fmtTime(r * d);
      tip.style.left = r * 100 + "%";
    }
    bar.addEventListener("pointermove", (e) => { showTip(e); if (scrubbing) { scrubRatio = Math.max(0, Math.min(1, ratioAt(e))); setRatio(scrubRatio); drawTime(); seekTo(scrubRatio); } });
    bar.addEventListener("pointerdown", (e) => {
      if (e.button !== 0 || !dur()) return;
      e.preventDefault();
      bar.setPointerCapture(e.pointerId);
      scrubbing = true;
      wrap.classList.add("scrubbing");
      wasPlaying = !v.paused && !v.ended;
      if (wasPlaying) v.pause();
      scrubRatio = Math.max(0, Math.min(1, ratioAt(e)));
      setRatio(scrubRatio);
      drawTime();
      seekTo(scrubRatio);
      showTip(e);
    });
    const endScrub = () => {
      if (!scrubbing) return;
      scrubbing = false;
      wrap.classList.remove("scrubbing");
      v.currentTime = scrubRatio * dur();
      if (wasPlaying) v.play().catch(() => {});
      poke();
    };
    bar.addEventListener("pointerup", endScrub);
    bar.addEventListener("pointercancel", endScrub);
    // While dragging, seek at most once per frame (fastSeek where the browser has it).
    let seekPending = false;
    function seekTo(r) {
      if (seekPending) return;
      seekPending = true;
      requestAnimationFrame(() => {
        seekPending = false;
        const t = r * dur();
        if (typeof v.fastSeek === "function") v.fastSeek(t); else v.currentTime = t;
      });
    }
    // Keyboard on the focused bar: ←/→ 5 s, Home/End.
    bar.addEventListener("keydown", (e) => {
      if (e.key === "ArrowLeft" || e.key === "ArrowRight") { e.preventDefault(); e.stopPropagation(); skip(e.key === "ArrowLeft" ? -5 : 5); }
      else if (e.key === "Home") { e.preventDefault(); v.currentTime = 0; kick(); }
      else if (e.key === "End") { e.preventDefault(); if (dur()) v.currentTime = dur(); kick(); }
    });

    // ── wiring ──
    big.addEventListener("click", (e) => { e.stopPropagation(); toggle(); });
    play.addEventListener("click", toggle);
    back.addEventListener("click", () => skip(-10));
    fwd.addEventListener("click", () => skip(10));
    mute.addEventListener("click", toggleMute);
    vol.addEventListener("input", () => {
      const x = parseFloat(vol.value) || 0;
      v.volume = x;
      v.muted = x === 0;
      if (x > 0) lastVolume = x;
      poke();
    });
    speed.addEventListener("click", () => {
      const i = SPEEDS.indexOf(v.playbackRate);
      v.playbackRate = SPEEDS[(i + 1) % SPEEDS.length];
      poke();
    });
    pip.addEventListener("click", () => {
      if (document.pictureInPictureElement === v) document.exitPictureInPicture().catch(() => {});
      else v.requestPictureInPicture().catch(() => {});
    });
    full.addEventListener("click", toggleFull);
    // Click on the picture plays/pauses; double-click is full screen.
    let clickTimer = 0;
    v.addEventListener("click", (e) => {
      e.stopPropagation();
      clearTimeout(clickTimer);
      clickTimer = setTimeout(toggle, 220);
    });
    v.addEventListener("dblclick", (e) => { e.stopPropagation(); clearTimeout(clickTimer); toggleFull(); });
    // Clicks inside the player never reach the stage's "click beside to close".
    ui.addEventListener("click", (e) => e.stopPropagation());
    document.addEventListener("fullscreenchange", () => { if (wrap.isConnected) drawState(); });

    v.volume = lastVolume;
    ["play", "pause", "ended", "volumechange", "ratechange"].forEach((ev) => v.addEventListener(ev, () => { drawState(); kick(); }));
    v.addEventListener("play", poke);
    v.addEventListener("pause", () => { clearTimeout(idle); wrap.classList.remove("idle"); });
    v.addEventListener("loadedmetadata", () => { drawState(); kick(); });
    v.addEventListener("seeked", () => { if (!scrubbing) kick(); });
    v.addEventListener("progress", drawBuffered);
    v.addEventListener("timeupdate", drawBuffered);
    v.addEventListener("waiting", () => wrap.classList.add("loading"));
    ["playing", "canplay", "seeked", "pause"].forEach((ev) => v.addEventListener(ev, () => wrap.classList.remove("loading")));
    v.addEventListener("volumechange", () => { if (!v.muted && v.volume > 0) lastVolume = v.volume; });

    // What the viewer's keys call (Space/K, J/L, M, F).
    wrap._player = { toggle, skip, toggleMute, toggleFull };
    setRatio(0);
    drawState();
    return wrap;
  }

  function failed(s, msg) {
    s.innerHTML = "";
    const n = h("div", "mview-failed");
    n.textContent = msg;
    s.appendChild(n);
  }

  // The slide on screen: give its video a source and start it.
  function activate(s) {
    const v = s.querySelector("video");
    if (!v || !v.dataset.src) return;
    if (!v.getAttribute("src")) v.src = v.dataset.src;
    const p = v.play();
    if (p && p.catch) {
      // Autoplay with sound can be refused; fall back to muted rather than a
      // frozen first frame.
      p.catch(() => { if (!v.muted && v.isConnected) { v.muted = true; v.play().catch(() => {}); } });
    }
  }

  // A video leaving the screen: stop it and let go of the download.
  function release(v) {
    try {
      v.pause();
      v.removeAttribute("src");
      v.load();
    } catch (_) {}
  }

  // ── chrome: sender, counter, chevrons, caption ──────────────────────────
  function paintChrome() {
    const it = items[index];
    const who = it.who || null;
    refs.whoAv.innerHTML = "";
    if (who && who.avatar) {
      const n = who.avatar();
      if (n) refs.whoAv.appendChild(n);
    }
    refs.whoAv.hidden = !(who && who.avatar);
    refs.whoName.textContent = who ? who.name || "" : "";
    refs.whoTime.textContent = who ? who.time || "" : "";
    refs.count.textContent = items.length > 1 ? (index + 1) + " of " + items.length : "";
    refs.prev.hidden = index <= 0;
    refs.next.hidden = index >= items.length - 1;
    refs.caption.textContent = it.caption || "";
    refs.caption.hidden = !it.caption;
  }

  // Warm the neighbours' photos so the slide lands on a decoded image.
  function preload() {
    [index - 1, index + 1].forEach((i) => {
      const it = items[i];
      if (it && it.kind === "image") { const im = new Image(); im.decoding = "async"; im.src = it.url; }
    });
  }

  // ── navigation ──────────────────────────────────────────────────────────
  function go(dir) {
    if (!root) return;
    const to = index + dir;
    if (to < 0 || to >= items.length) return;
    if (busy) { queued = dir; return; }
    busy = true;
    const myGen = gen;
    const from = slide;
    const incoming = makeSlide(items[to]);
    index = to;
    paintChrome();

    const fromVideo = from.querySelector("video");
    if (fromVideo) fromVideo.pause();

    const done = () => {
      if (myGen !== gen || !root) return;
      if (fromVideo) release(fromVideo);
      from.remove();
      incoming.style.transition = "";
      incoming.style.transform = "";
      slide = incoming;
      activate(incoming);
      preload();
      busy = false;
      if (queued) { const q = queued; queued = 0; go(q); }
    };

    if (reduced()) {
      refs.stage.appendChild(incoming);
      done();
      return;
    }
    // Incoming starts one screen over on the side it comes from; both move together.
    incoming.style.transform = "translate3d(" + dir * 100 + "%,0,0)";
    refs.stage.appendChild(incoming);
    void incoming.offsetWidth; // commit the start position before transitioning
    const t = "transform " + SLIDE_MS + "ms cubic-bezier(0.22, 0.61, 0.36, 1)";
    incoming.style.transition = t;
    from.style.transition = t;
    incoming.style.transform = "translate3d(0,0,0)";
    from.style.transform = "translate3d(" + -dir * 100 + "%,0,0)";
    // transitionend can be skipped (tab hidden, element detached); the timer is the backstop.
    let settled = false;
    const finish = () => { if (settled) return; settled = true; done(); };
    incoming.addEventListener("transitionend", (e) => { if (e.target === incoming && e.propertyName === "transform") finish(); });
    setTimeout(finish, SLIDE_MS + 80);
  }

  // ── keyboard ────────────────────────────────────────────────────────────
  function onKey(e) {
    if (!root) return;
    // The ⋯ menu is up: it owns the keyboard (its own Esc closes just the menu).
    if (document.querySelector(".ctx-menu")) return;
    const v = slide && slide.querySelector("video");
    const player = slide && slide.querySelector(".mvp") && slide.querySelector(".mvp")._player;
    const a = document.activeElement;
    // The seek bar and the volume slider use the arrows themselves.
    const ownsArrows = a && (a.classList.contains("mvp-bar") || a.classList.contains("mvp-volume"));
    switch (e.key) {
      case "Escape":
        e.preventDefault(); e.stopPropagation(); close(); return;
      case "ArrowLeft":
        if (ownsArrows) return;
        e.preventDefault(); go(-1); return;
      case "ArrowRight":
        if (ownsArrows) return;
        e.preventDefault(); go(1); return;
      case " ":
      case "k":
      case "K":
        if (!player) return;
        // Space on a focused button presses that button.
        if (e.key === " " && a && a.tagName === "BUTTON") return;
        e.preventDefault(); player.toggle(); return;
      case "j":
      case "J":
        if (!player) return;
        e.preventDefault(); player.skip(-10); return;
      case "l":
      case "L":
        if (!player) return;
        e.preventDefault(); player.skip(10); return;
      case "m":
      case "M":
        if (!player) return;
        e.preventDefault(); player.toggleMute(); return;
      case "f":
      case "F":
        if (!player) return;
        e.preventDefault(); player.toggleFull(); return;
      case "Tab": {
        // Keep focus inside the viewer.
        const f = [...root.querySelectorAll("button:not([hidden]), .mvp-bar, .mvp-volume")].filter((n) => n.offsetParent !== null);
        if (!f.length) return;
        const i = f.indexOf(document.activeElement);
        e.preventDefault();
        f[(i + (e.shiftKey ? -1 : 1) + f.length) % f.length].focus();
        return;
      }
    }
  }

  window.MediaViewer = { open, close, isOpen: () => !!root };
})();
