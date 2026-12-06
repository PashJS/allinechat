/* Profile music on the web — the same feature as Android's (ProfileMusic.kt,
 * YouPage.kt): a song pill on the profile, a playlist sheet, and a mini
 * player that keeps the song going while you use the rest of the app.
 *
 * Your own profile: add audio files, choose which song the profile shows,
 * remove songs, play them. Someone else's: their published playlist, play
 * only. The playlist lives on the account (/me/profile: profileMusic +
 * profilePlaylist), the same fields Android publishes and reads.
 *
 * Uses home.js globals (me, API, el, sfIcon, toast, mediaUrlAbs). One <audio>
 * for the whole page: profile music is background music, never two at once.
 */
(function () {
  "use strict";
  const MAX_SONGS = 50;                    // the server caps the playlist at 50
  const MAX_BYTES = 100 * 1024 * 1024;     // and /upload/file at 100 MB
  const reduceMotion = () => window.matchMedia && matchMedia("(prefers-reduced-motion: reduce)").matches;

  const audio = new Audio();
  audio.preload = "metadata";
  // What is playing: the list it came from, so next/previous and the mini
  // player keep working after the sheet that started it has closed.
  const queue = { tracks: [], own: false, owner: "", index: -1 };
  let sheet = null;   // the open sheet's parts
  let mini = null;    // the mini player's parts

  const playingTrack = () => queue.tracks[queue.index] || null;
  const playingUrl = () => (playingTrack() || {}).url || "";

  // ── Pill ───────────────────────────────────────────────────────────────
  function label(s) { return s ? (s.artist ? s.artist + " - " : "") + (s.title || "") : ""; }

  function pill(text, empty, onClick) {
    const b = el("button", "pm-pill" + (empty ? " empty" : ""));
    b.type = "button";
    b.innerHTML = sfIcon(empty ? "musicNoteList" : "musicNote", { cls: "pm-pill-ic" });
    const t = el("span", "pm-pill-text");
    t.textContent = text;
    b.appendChild(t);
    b.insertAdjacentHTML("beforeend", sfIcon("chevronRight", { cls: "pm-pill-chev" }));
    b.addEventListener("click", onClick);
    return b;
  }

  /** The pill under your name on the You page. */
  function renderYouPill() {
    const slot = document.getElementById("you-music");
    if (!slot || !me) return;
    slot.innerHTML = "";
    const songs = myTracks();
    const cur = me.profileMusic && me.profileMusic.url ? me.profileMusic : songs[0];
    slot.appendChild(pill(cur ? label(cur) : "Add to playlist", !cur, () => openSheet(me.username, true)));
  }

  /** The pill under the name in someone's profile panel. Hidden when they have no music. */
  async function renderPeerPill(username) {
    const slot = document.getElementById("pp-music");
    if (!slot) return;
    slot.innerHTML = "";
    slot.dataset.user = username || "";
    if (!username) return;
    let u = null;
    try { u = (await API.get("/search?username=" + encodeURIComponent(username))).user; } catch (_) {}
    if (slot.dataset.user !== username || !u) return;   // panel moved on, or no profile
    const songs = (u.profilePlaylist || []).filter((s) => s && s.url);
    const cur = u.profileMusic && u.profileMusic.url ? u.profileMusic : songs[0];
    if (!cur) return;
    const tracks = songs.length ? songs : [cur];
    const who = u.name || u.username;
    const p = pill(label(cur), false, () => openSheet(who, false, tracks, cur));
    p.classList.add("pm-in");
    slot.appendChild(p);
  }

  function myTracks() {
    const list = (me && me.profilePlaylist) || [];
    const songs = list.filter((s) => s && s.url);
    // Profiles from before the playlist field only carry the one song.
    if (!songs.length && me && me.profileMusic && me.profileMusic.url) return [me.profileMusic];
    return songs;
  }

  // ── Shared bits ────────────────────────────────────────────────────────
  function art(s, cls) {
    const box = el("div", cls);
    if (s && s.artUrl) {
      const img = document.createElement("img");
      img.alt = "";
      img.decoding = "async";
      img.src = mediaUrlAbs(s.artUrl);
      img.addEventListener("load", () => img.classList.add("ready"));
      img.addEventListener("error", () => { img.remove(); box.insertAdjacentHTML("afterbegin", sfIcon("musicNote")); });
      box.appendChild(img);
    } else box.innerHTML = sfIcon("musicNote");
    return box;
  }

  /** Three bars that bounce while the song plays and rest while it's paused. */
  function eq() {
    const e = el("span", "pm-eq");
    e.setAttribute("aria-hidden", "true");
    e.innerHTML = "<i></i><i></i><i></i>";
    return e;
  }

  /** Play / pause as one button whose two icons cross-fade. */
  function playButton(cls, onClick) {
    const b = el("button", "pm-pp " + cls);
    b.type = "button";
    b.innerHTML = '<span class="pm-pp-ic play">' + sfIcon("playFill") + '</span><span class="pm-pp-ic pause">' + sfIcon("pauseFill") + "</span>";
    b.addEventListener("click", (e) => { e.stopPropagation(); onClick(); });
    return b;
  }

  function fmt(sec) {
    if (!isFinite(sec) || sec < 0) return "0:00";
    const m = Math.floor(sec / 60), s = Math.floor(sec % 60);
    return m + ":" + (s < 10 ? "0" : "") + s;
  }

  // Remove after the exit animation; at once when motion is reduced.
  function leave(node, cls, ms) {
    if (reduceMotion()) { node.remove(); return; }
    node.classList.add(cls);
    setTimeout(() => node.remove(), ms);
  }

  // ── Sheet ──────────────────────────────────────────────────────────────
  function openSheet(owner, own, tracks, current) {
    if (sheet) closeSheet(true);
    const overlay = el("div", "picker-overlay pm-overlay");
    const modal = el("div", "picker-modal pm-modal");
    modal.setAttribute("role", "dialog");
    modal.setAttribute("aria-modal", "true");
    modal.setAttribute("aria-label", own ? "Your playlist" : owner + "'s playlist");
    const head = el("div", "pm-head");
    const title = el("div", "picker-head pm-title");
    title.textContent = own ? "Your playlist" : owner + "'s playlist";
    head.appendChild(title);
    if (own) {
      const add = el("button", "pm-add");
      add.type = "button";
      add.innerHTML = sfIcon("plus") + "<span>Add songs</span>";
      add.addEventListener("click", pickFiles);
      head.appendChild(add);
    }
    modal.appendChild(head);
    // The now-playing card opens and closes by animating its row height.
    const nowWrap = el("div", "pm-now-wrap");
    const now = el("div", "pm-now");
    nowWrap.appendChild(now);
    modal.appendChild(nowWrap);
    const list = el("div", "pm-list");
    modal.appendChild(list);
    const close = el("button", "picker-cancel");
    close.type = "button";
    close.textContent = "Close";
    close.addEventListener("click", () => closeSheet());
    modal.appendChild(close);
    overlay.appendChild(modal);
    overlay.addEventListener("click", (e) => { if (e.target === overlay) closeSheet(); });
    document.body.appendChild(overlay);
    sheet = { overlay, modal, owner, own, tracks: own ? myTracks() : tracks, current, list, now, nowWrap };
    document.addEventListener("keydown", onKey);
    renderList(true);
    renderNow();
    syncMini();
    close.focus({ preventScroll: true });
  }

  function onKey(e) { if (e.key === "Escape") closeSheet(); }

  /** Closing the sheet keeps the music playing; the mini player takes over. */
  function closeSheet(instant) {
    if (!sheet) return;
    const s = sheet;
    sheet = null;
    document.removeEventListener("keydown", onKey);
    if (instant) s.overlay.remove(); else leave(s.overlay, "pm-out", 220);
    syncMini();
  }

  function featuredUrl() {
    if (!sheet) return "";
    if (sheet.own) return me.profileMusic && me.profileMusic.url ? me.profileMusic.url : (sheet.tracks[0] || {}).url || "";
    return sheet.current ? sheet.current.url : "";
  }

  function renderList(entering) {
    if (!sheet) return;
    const { list, tracks, own } = sheet;
    list.innerHTML = "";
    if (!tracks.length) {
      const e = el("div", "picker-empty pm-empty");
      e.innerHTML = sfIcon("musicNoteList");
      const t = el("div");
      t.textContent = own ? "No songs yet. Add audio files to show them on your profile." : "No songs.";
      e.appendChild(t);
      list.appendChild(e);
      return;
    }
    const feat = featuredUrl();
    const cur = playingUrl();
    tracks.forEach((s, i) => {
      const row = el("div", "pm-row" + (s.url === cur ? " playing" : "") + (s.url === cur && audio.paused ? " paused" : ""));
      row.dataset.url = s.url;
      if (entering) { row.classList.add("pm-in"); row.style.animationDelay = Math.min(i, 12) * 28 + "ms"; }
      const main = el("button", "pm-row-main");
      main.type = "button";
      main.setAttribute("aria-label", (s.url === cur && !audio.paused ? "Pause " : "Play ") + label(s));
      const a = art(s, "pm-art");
      a.appendChild(eq());
      main.appendChild(a);
      const txt = el("div", "pm-row-text");
      const t = el("div", "pm-row-title");
      t.textContent = s.title || "Untitled";
      const ar = el("div", "pm-row-artist");
      ar.textContent = s.artist || "Unknown artist";
      txt.appendChild(t);
      txt.appendChild(ar);
      main.appendChild(txt);
      main.addEventListener("click", () => toggleFromSheet(i));
      row.appendChild(main);
      if (s.url === feat) {
        const tag = el("span", "pm-feat");
        tag.textContent = "On profile";
        row.appendChild(tag);
      } else if (own) {
        const pin = el("button", "pm-icon-btn");
        pin.type = "button";
        pin.title = "Show on profile";
        pin.setAttribute("aria-label", "Show " + label(s) + " on profile");
        pin.innerHTML = sfIcon("pinFill");
        pin.addEventListener("click", () => feature(s));
        row.appendChild(pin);
      }
      if (own) {
        const rm = el("button", "pm-icon-btn danger");
        rm.type = "button";
        rm.title = "Remove";
        rm.setAttribute("aria-label", "Remove " + label(s));
        rm.innerHTML = sfIcon("trash");
        rm.addEventListener("click", () => remove(s, row));
        row.appendChild(rm);
      }
      list.appendChild(row);
    });
  }

  /** Marks the playing row without rebuilding the list (keeps hover and focus). */
  function markRows() {
    if (!sheet) return;
    const cur = playingUrl();
    sheet.list.querySelectorAll(".pm-row").forEach((r) => {
      const on = r.dataset.url === cur;
      r.classList.toggle("playing", on);
      r.classList.toggle("paused", on && audio.paused);
    });
  }

  function renderNow() {
    if (!sheet) return;
    const s = playingTrack();
    sheet.nowWrap.classList.toggle("open", !!s);
    if (!s) return;
    const now = sheet.now;
    if (now.dataset.url === s.url) { paintPlayState(); return; }
    now.dataset.url = s.url;
    now.innerHTML = "";
    now.appendChild(art(s, "pm-now-art"));
    const mid = el("div", "pm-now-mid");
    const t = el("div", "pm-row-title");
    t.textContent = s.title || "Untitled";
    const a = el("div", "pm-row-artist");
    a.textContent = s.artist || "Unknown artist";
    const bar = el("div", "pm-bar");
    bar.setAttribute("role", "slider");
    bar.setAttribute("aria-label", "Position");
    bar.setAttribute("aria-valuemin", "0");
    bar.tabIndex = 0;
    const fill = el("div", "pm-bar-fill");
    bar.appendChild(fill);
    const time = el("div", "pm-time");
    mid.append(t, a, bar, time);
    now.appendChild(mid);
    const ctl = el("div", "pm-ctl");
    const mk = (ico, lbl, fn) => {
      const b = el("button", "pm-ctl-btn");
      b.type = "button";
      b.setAttribute("aria-label", lbl);
      b.innerHTML = sfIcon(ico);
      b.addEventListener("click", fn);
      ctl.appendChild(b);
    };
    mk("backward", "Previous", () => step(-1));
    ctl.appendChild(playButton("main", togglePlay));
    mk("forward", "Next", () => step(1));
    now.appendChild(ctl);
    const seek = (e) => {
      if (!audio.duration) return;
      const r = bar.getBoundingClientRect();
      audio.currentTime = Math.max(0, Math.min(1, (e.clientX - r.left) / r.width)) * audio.duration;
      paintProgress();
    };
    bar.addEventListener("pointerdown", (e) => {
      seek(e);
      bar.setPointerCapture(e.pointerId);
      bar.classList.add("drag");
      const move = (ev) => seek(ev);
      const up = () => { bar.classList.remove("drag"); bar.removeEventListener("pointermove", move); };
      bar.addEventListener("pointermove", move);
      bar.addEventListener("pointerup", up, { once: true });
      bar.addEventListener("pointercancel", up, { once: true });
    });
    bar.addEventListener("keydown", (e) => {
      if (e.key === "ArrowRight") audio.currentTime = Math.min(audio.duration || 0, audio.currentTime + 10);
      else if (e.key === "ArrowLeft") audio.currentTime = Math.max(0, audio.currentTime - 10);
      else return;
      e.preventDefault();
      paintProgress();
    });
    sheet.nowParts = { fill, time, bar };
    paintPlayState();
    paintProgress();
  }

  // ── Mini player ────────────────────────────────────────────────────────
  // Shown while a song is loaded and the sheet is closed, so the music keeps
  // going as you move around the app. Its X stops the music.
  function syncMini() {
    const s = playingTrack();
    if (!s || sheet) { hideMini(); return; }
    if (!mini) {
      const root = el("div", "pm-mini");
      root.setAttribute("role", "region");
      root.setAttribute("aria-label", "Now playing");
      const open = el("button", "pm-mini-open");
      open.type = "button";
      const txt = el("div", "pm-mini-text");
      const t = el("div", "pm-row-title");
      const a = el("div", "pm-row-artist");
      txt.append(t, a);
      const artSlot = el("div", "pm-mini-art-slot");
      open.append(artSlot, txt);
      open.addEventListener("click", () => {
        if (queue.own) openSheet(me.username, true);
        else openSheet(queue.owner, false, queue.tracks, queue.current);
      });
      const pp = playButton("mini", togglePlay);
      const x = el("button", "pm-mini-x");
      x.type = "button";
      x.setAttribute("aria-label", "Stop music");
      x.innerHTML = sfIcon("xmark");
      x.addEventListener("click", stop);
      const line = el("div", "pm-mini-line");
      const fill = el("div", "pm-bar-fill");
      line.appendChild(fill);
      root.append(open, pp, x, line);
      document.body.appendChild(root);
      mini = { root, t, a, artSlot, fill, url: "" };
      if (!reduceMotion()) requestAnimationFrame(() => root.classList.add("in"));
      else root.classList.add("in");
    }
    if (mini.url !== s.url) {
      mini.url = s.url;
      mini.t.textContent = s.title || "Untitled";
      mini.a.textContent = s.artist || "Unknown artist";
      mini.artSlot.innerHTML = "";
      mini.artSlot.appendChild(art(s, "pm-mini-art"));
      mini.root.querySelector(".pm-mini-open").setAttribute("aria-label", "Open playlist · " + label(s));
    }
    paintPlayState();
    paintProgress();
  }

  function hideMini() {
    if (!mini) return;
    const m = mini;
    mini = null;
    m.root.classList.remove("in");
    if (reduceMotion()) m.root.remove(); else setTimeout(() => m.root.remove(), 260);
  }

  // ── Playback ───────────────────────────────────────────────────────────
  function startQueue(tracks, own, owner, current, i) {
    queue.tracks = tracks.slice();
    queue.own = own;
    queue.owner = owner;
    queue.current = current;
    playAt(i);
  }

  function playAt(i) {
    const s = queue.tracks[i];
    if (!s) return;
    queue.index = i;
    audio.src = mediaUrlAbs(s.url);
    audio.play().catch(() => toast("Couldn't play this song"));
    markRows();
    renderNow();
    syncMini();
  }

  function toggleFromSheet(i) {
    if (!sheet) return;
    const s = sheet.tracks[i];
    if (s && s.url === playingUrl()) togglePlay();
    else startQueue(sheet.tracks, sheet.own, sheet.owner, sheet.current, i);
  }

  function togglePlay() {
    if (!playingTrack()) return;
    if (audio.paused) audio.play().catch(() => {}); else audio.pause();
  }

  function step(dir) {
    const n = queue.tracks.length;
    if (!n) return;
    playAt(queue.index < 0 ? 0 : (queue.index + dir + n) % n);
  }

  function stop() {
    audio.pause();
    audio.removeAttribute("src");
    audio.load();
    queue.index = -1;
    markRows();
    renderNow();
    syncMini();
  }

  function paintPlayState() {
    const paused = audio.paused;
    document.querySelectorAll(".pm-pp").forEach((b) => {
      b.classList.toggle("is-playing", !paused);
      b.setAttribute("aria-label", paused ? "Play" : "Pause");
    });
    markRows();
  }

  // Progress follows the playhead every frame while playing, so the bar
  // glides instead of jumping four times a second.
  let raf = 0;
  function paintProgress() {
    const d = audio.duration || 0;
    const pct = d ? (audio.currentTime / d) * 100 : 0;
    if (sheet && sheet.nowParts) {
      sheet.nowParts.fill.style.width = pct + "%";
      sheet.nowParts.time.textContent = fmt(audio.currentTime) + " / " + fmt(d);
      sheet.nowParts.bar.setAttribute("aria-valuenow", String(Math.round(pct)));
    }
    if (mini) mini.fill.style.width = pct + "%";
  }
  function loop() {
    paintProgress();
    raf = audio.paused ? 0 : requestAnimationFrame(loop);
  }
  audio.addEventListener("play", () => { paintPlayState(); if (!raf) raf = requestAnimationFrame(loop); });
  audio.addEventListener("pause", () => { paintPlayState(); paintProgress(); });
  audio.addEventListener("loadedmetadata", paintProgress);
  audio.addEventListener("ended", () => step(1));

  // ── Editing your own playlist ──────────────────────────────────────────
  async function publish(playlist, featured) {
    const r = await API.postAuth("/me/profile", {
      profilePlaylist: playlist.length ? playlist : null,
      profileMusic: featured || null,
    });
    me.profilePlaylist = (r && r.profilePlaylist) || [];
    me.profileMusic = (r && r.profileMusic) || null;
    const mine = myTracks();
    if (sheet && sheet.own) sheet.tracks = mine;
    // Keep playing the same song if it's still in your playlist.
    if (queue.own) {
      const url = playingUrl();
      queue.tracks = mine;
      queue.index = mine.findIndex((s) => s.url === url);
      if (url && queue.index < 0) stop();
    }
    renderYouPill();
  }

  async function feature(s) {
    try { await publish(myTracks(), s); renderList(false); }
    catch (e) { console.error("profile song update failed", e); toast("Couldn't update your profile song"); }
  }

  async function remove(s, row) {
    const left = myTracks().filter((x) => x.url !== s.url);
    const feat = me.profileMusic && me.profileMusic.url !== s.url ? me.profileMusic : left[0] || null;
    // Collapse the row while the change saves.
    if (row && !reduceMotion()) {
      row.style.height = row.offsetHeight + "px";
      row.getBoundingClientRect();
      row.classList.add("pm-gone");
    }
    try {
      await publish(left, feat);
      setTimeout(() => renderList(false), reduceMotion() ? 0 : 200);
    } catch (e) {
      console.error("playlist update failed", e);
      if (row) { row.classList.remove("pm-gone"); row.style.height = ""; }
      toast("Couldn't remove the song");
    }
  }

  function pickFiles() {
    const input = document.createElement("input");
    input.type = "file";
    input.accept = "audio/*";
    input.multiple = true;
    input.addEventListener("change", () => addFiles(Array.from(input.files || [])));
    input.click();
  }

  function extOf(file) {
    const m = /\.([a-z0-9]{1,8})$/i.exec(file.name || "");
    if (m) return m[1].toLowerCase();
    const t = (file.type || "").split("/")[1] || "";
    return ({ mpeg: "mp3", mp4: "m4a", "x-m4a": "m4a", ogg: "ogg", wav: "wav", flac: "flac", aac: "aac" })[t] || "mp3";
  }

  async function addFiles(files) {
    if (!files.length) return;
    const before = new Set(myTracks().map((s) => s.url));
    const list = myTracks().slice();
    const room = MAX_SONGS - list.length;
    if (room <= 0) { toast("A playlist holds up to " + MAX_SONGS + " songs"); return; }
    if (files.length > room) toast("Only the first " + room + " fit in your playlist");
    files = files.slice(0, room);
    let added = 0;
    for (const f of files) {
      if (f.size > MAX_BYTES) { toast(f.name + " is larger than 100 MB"); continue; }
      toast("Uploading " + (files.length > 1 ? (added + 1) + " of " + files.length : f.name) + "…");
      try {
        const tags = await readTags(f);
        const base = (f.name || "Audio track").replace(/\.[^.]+$/, "");
        // No tags: "Artist - Title.mp3" is the usual file naming.
        const dash = base.indexOf(" - ");
        const title = tags.title || (dash > 0 ? base.slice(dash + 3) : base);
        const artist = tags.artist || (dash > 0 ? base.slice(0, dash) : "Unknown artist");
        const { url } = await API.upload("/upload/file?ext=" + encodeURIComponent(extOf(f)), f, "application/octet-stream");
        let artUrl = null;
        if (tags.art) {
          try { artUrl = (await API.upload("/upload/image", tags.art, tags.art.type)).url; } catch (_) {}
        }
        list.push({ title: title.slice(0, 200), artist: artist.slice(0, 200), url, artUrl });
        added++;
      } catch (e) {
        console.error("song upload failed", e);
        toast("Couldn't upload " + f.name);
      }
    }
    if (!added) return;
    const feat = me.profileMusic && me.profileMusic.url ? me.profileMusic : list[0];
    try {
      await publish(list, feat);
      renderList(false);
      // The new songs slide in; the rest stay put.
      if (sheet) sheet.list.querySelectorAll(".pm-row").forEach((r) => { if (!before.has(r.dataset.url)) r.classList.add("pm-in", "pm-new"); });
      toast(added === 1 ? "Song added" : added + " songs added");
    } catch (e) { console.error("playlist update failed", e); toast("Couldn't save your playlist"); }
  }

  // ── ID3v2 tags (title, artist, cover) ──────────────────────────────────
  // MP3s carry these; other formats fall back to the file name.
  async function readTags(file) {
    const out = { title: "", artist: "", art: null };
    try {
      const h = new Uint8Array(await file.slice(0, 10).arrayBuffer());
      if (h[0] !== 0x49 || h[1] !== 0x44 || h[2] !== 0x33) return out;   // "ID3"
      const ver = h[3];
      if (ver !== 3 && ver !== 4) return out;
      const size = ((h[6] & 127) << 21) | ((h[7] & 127) << 14) | ((h[8] & 127) << 7) | (h[9] & 127);
      const b = new Uint8Array(await file.slice(10, 10 + Math.min(size, 16 * 1024 * 1024)).arrayBuffer());
      const u32 = (p) => ((b[p] << 24) >>> 0) + (b[p + 1] << 16) + (b[p + 2] << 8) + b[p + 3];
      const ss = (p) => ((b[p] & 127) << 21) | ((b[p + 1] & 127) << 14) | ((b[p + 2] & 127) << 7) | (b[p + 3] & 127);
      let p = 0;
      if (h[5] & 0x40) p = ver === 4 ? ss(0) : u32(0) + 4;              // extended header
      while (p + 10 <= b.length) {
        const id = String.fromCharCode(b[p], b[p + 1], b[p + 2], b[p + 3]);
        if (!/^[A-Z0-9]{4}$/.test(id)) break;
        const n = ver === 4 ? ss(p + 4) : u32(p + 4);
        if (n <= 0 || p + 10 + n > b.length) break;
        const body = b.subarray(p + 10, p + 10 + n);
        if (id === "TIT2") out.title = text(body);
        else if (id === "TPE1") out.artist = text(body);
        else if (id === "APIC" && !out.art) out.art = picture(body);
        p += 10 + n;
      }
    } catch (_) {}
    return out;
  }

  function decode(bytes, enc) {
    try {
      if (enc === 3) return new TextDecoder("utf-8").decode(bytes);
      if (enc === 1) {
        if (bytes[0] === 0xfe && bytes[1] === 0xff) return new TextDecoder("utf-16be").decode(bytes.subarray(2));
        if (bytes[0] === 0xff && bytes[1] === 0xfe) return new TextDecoder("utf-16le").decode(bytes.subarray(2));
        return new TextDecoder("utf-16le").decode(bytes);
      }
      if (enc === 2) return new TextDecoder("utf-16be").decode(bytes);
      return new TextDecoder("windows-1252").decode(bytes);
    } catch (_) { return ""; }
  }

  function text(body) {
    return decode(body.subarray(1), body[0]).replace(/\u0000/g, " ").trim();
  }

  function picture(body) {
    const enc = body[0];
    let p = 1;
    while (p < body.length && body[p] !== 0) p++;
    let mime = decode(body.subarray(1, p), 0).toLowerCase();
    p += 2;                                         // the 0, then the picture type
    if (enc === 1 || enc === 2) {                   // description ends in 00 00
      while (p + 1 < body.length && !(body[p] === 0 && body[p + 1] === 0)) p += 2;
      p += 2;
    } else {
      while (p < body.length && body[p] !== 0) p++;
      p += 1;
    }
    if (mime === "image/jpg" || mime === "jpg") mime = "image/jpeg";
    if (mime === "png") mime = "image/png";
    if (mime !== "image/jpeg" && mime !== "image/png") return null;
    const data = body.subarray(p);
    return data.length > 64 ? new Blob([data], { type: mime }) : null;
  }

  window.ProfileMusicWeb = { renderYouPill, renderPeerPill, close: closeSheet, stop };
})();
