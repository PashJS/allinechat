// Multitasking on the web: any number of chats side by side and any number of
// floating windows. Side by side, every chat keeps a comfortable minimum width;
// when they no longer fit, the row scrolls left and right instead of cramping.
//
// Drag a chat out of the list and the workspace shows where it will land, the
// way Windows 11 snap does: a soft grey box at the left or right edge (a new
// pane beside the open chat) or under the pointer in the middle (a floating
// window). Let go and it snaps there.
//
// Each extra pane or window is this same app in "pane mode" (/?pane=1&chat=…,
// see PANE_MODE in home.js): one chat, no inbox, no notifications, no ringing.
// Encryption state is shared through IndexedDB under a cross-window lock
// (e2e3-client.js), so every pane decrypts and sends like the main window.
//
// Floating windows move by their bar, resize from the corner, and can go full
// screen (become the main chat), dock beside it (split), or close. A floating
// window dragged to the left or right edge docks there too.
(function () {
  "use strict";
  if (/[?&]pane=1(?:&|$)/.test(location.search)) return; // a pane never hosts panes

  const home = document.getElementById("home");
  const main = home && home.querySelector(":scope > .main");
  const list = document.getElementById("chats");
  if (!home || !main || !list) return;

  const MAX_TILES = Infinity; // no limit: the row scrolls
  const MAX_FLOATS = Infinity;
  const MIN_PANE = 420;       // narrowest a chat in the row gets (multitask.css)
  const MIN_WIDTH = 900;      // below this there is no room to split
  const EDGE = 0.22;          // share of the workspace that counts as an edge
  const GAP = 10;             // the panes' own gap (app.css .main margin)
  const FLOAT_W = 380, FLOAT_H = 560, FLOAT_MIN_W = 300, FLOAT_MIN_H = 360;

  // The scrolling row the chats share. Invisible to layout (display: contents)
  // until a second chat joins, so the ordinary and phone layouts are untouched.
  const work = document.createElement("div");
  work.className = "mt-work";
  home.insertBefore(work, main);
  work.appendChild(main);

  const tiles = [];   // { key, name, side: "before" | "after", el, frame }
  const floats = [];  // { key, name, el, frame }
  let zTop = 900;

  const ico = (n, size) => (window.sfIcon ? window.sfIcon(n, size ? { size } : undefined) : "");
  const reduced = () => document.body.classList.contains("reduce-motion") ||
    (window.matchMedia && matchMedia("(prefers-reduced-motion: reduce)").matches);
  const enabled = () => window.innerWidth >= MIN_WIDTH;
  const openKeys = () => tiles.concat(floats).map((p) => p.key);

  function makeFrame(key, name, host) {
    const f = document.createElement("iframe");
    f.className = "mt-frame";
    f.src = "/?pane=1&chat=" + encodeURIComponent(key) + "&host=" + (host || "tile");
    f.title = name || "Chat";
    // Calls are taken by the main window, but a pane still records voice notes
    // and reads the clipboard like the main one.
    f.allow = "microphone; camera; clipboard-read; clipboard-write; autoplay; fullscreen";
    return f;
  }
  function button(icon, label, fn) {
    const b = document.createElement("button");
    b.type = "button";
    b.className = "mt-btn";
    b.title = label;
    b.setAttribute("aria-label", label);
    b.innerHTML = ico(icon, 15);
    b.addEventListener("click", (e) => { e.stopPropagation(); fn(); });
    return b;
  }

  // ── geometry ───────────────────────────────────────────────────────────
  /** The visible area the chats share (the scrolling row once split). */
  function workspace() {
    const x = (tiles.length ? work : main).getBoundingClientRect();
    return { left: x.left, top: x.top, right: x.right, bottom: x.bottom, width: x.width, height: x.height };
  }
  /** Where a new pane would show up on that side of what is visible now. */
  function tileRect(side) {
    const W = workspace();
    const n = 1 + tiles.length + 1;
    const w = Math.min(W.width / 2, Math.max(MIN_PANE, (W.width - GAP * (n - 1)) / n));
    return { left: side === "before" ? W.left : W.right - w, top: W.top + GAP, width: w, height: W.height - GAP * 2 };
  }
  function floatRectAt(x, y) {
    const w = Math.min(FLOAT_W, window.innerWidth - 32), h = Math.min(FLOAT_H, window.innerHeight - 32);
    return {
      left: Math.max(16, Math.min(x - w / 2, window.innerWidth - w - 16)),
      top: Math.max(16, Math.min(y - 40, window.innerHeight - h - 16)),
      width: w, height: h,
    };
  }
  /** What dropping at (x, y) would do. `forFloat` = a window being docked: no new window. */
  function zoneAt(x, y, forFloat) {
    if (!enabled()) return null;
    const W = workspace();
    if (x < W.left || x > W.right || y < W.top || y > W.bottom) return null;
    const room = tiles.length < MAX_TILES;
    if (room && x < W.left + W.width * EDGE) return { kind: "tile", side: "before", rect: tileRect("before") };
    if (room && x > W.right - W.width * EDGE) return { kind: "tile", side: "after", rect: tileRect("after") };
    if (!forFloat && floats.length < MAX_FLOATS) return { kind: "float", rect: floatRectAt(x, y) };
    return null;
  }

  // ── the snap preview (the grey box) ────────────────────────────────────
  let preview = null;
  function showPreview(rect) {
    if (!preview) {
      preview = document.createElement("div");
      preview.className = "mt-preview";
      document.body.appendChild(preview);
      // First appearance grows out of the pointer's spot instead of popping in.
      Object.assign(preview.style, {
        left: rect.left + rect.width / 2 - 20 + "px", top: rect.top + rect.height / 2 - 20 + "px",
        width: "40px", height: "40px",
      });
      void preview.offsetWidth;
    }
    preview.classList.add("on");
    Object.assign(preview.style, {
      left: rect.left + "px", top: rect.top + "px", width: rect.width + "px", height: rect.height + "px",
    });
  }
  function hidePreview() {
    if (!preview) return;
    const p = preview;
    preview = null;
    p.classList.remove("on");
    setTimeout(() => p.remove(), 200);
  }

  // ── tiles (panes beside the main chat) ─────────────────────────────────
  /** FLIP: run `mutate`, then animate every pane from where it was to where it is now. */
  function reflow(mutate, entering, fromRect) {
    const els = [main].concat(tiles.map((t) => t.el));
    const before = new Map(els.map((e) => [e, e.getBoundingClientRect()]));
    mutate();
    if (reduced()) return;
    [main].concat(tiles.map((t) => t.el)).forEach((e) => {
      const b = e === entering ? fromRect : before.get(e);
      const a = e.getBoundingClientRect();
      if (!b || !a.width || !a.height) return;
      const dx = b.left - a.left, dy = b.top - a.top, sx = b.width / a.width, sy = b.height / a.height;
      if (Math.abs(dx) < 1 && Math.abs(dy) < 1 && Math.abs(sx - 1) < 0.01 && Math.abs(sy - 1) < 0.01) return;
      e.animate([
        { transformOrigin: "0 0", transform: `translate(${dx}px, ${dy}px) scale(${sx}, ${sy})`, opacity: e === entering ? 0.7 : 1 },
        { transformOrigin: "0 0", transform: "none", opacity: 1 },
      ], { duration: 340, easing: "cubic-bezier(.2, .9, .25, 1)" });
    });
  }
  function addTile(key, name, side, fromRect) {
    if (tiles.length >= MAX_TILES) return false;
    const el = document.createElement("section");
    el.className = "mt-tile mt-" + side;
    el.setAttribute("aria-label", (name || "Chat") + " (split view)");
    const frame = makeFrame(key, name, "tile");
    const t = { key, name, side, el, frame };
    // The pane's own controls live in a grey strip along its top, outside the
    // chat, so they never sit on the chat's header.
    const strip = document.createElement("div");
    strip.className = "mt-strip";
    const title = document.createElement("span");
    title.className = "mt-ftitle";
    title.textContent = name || "Chat";
    const ctl = document.createElement("div");
    ctl.className = "mt-ctl";
    ctl.append(
      button("rectangleOnRectangle", "Open in a floating window", () => tileToFloat(t)),
      button("arrowUpLeftAndArrowDownRight", "Open full screen", () => fullScreen(t)),
      button("xmark", "Close", () => closeTile(t)),
    );
    strip.append(title, ctl);
    const body = document.createElement("div");
    body.className = "mt-body";
    body.appendChild(frame);
    el.append(strip, body);
    reflow(() => {
      if (side === "before") {
        // Leftmost: before any pane already on the left.
        const first = tiles.find((x) => x.side === "before");
        work.insertBefore(el, first ? first.el : main);
      } else {
        // Rightmost: after any pane already on the right.
        const last = tiles.filter((x) => x.side === "after").pop();
        (last ? last.el : main).after(el);
      }
      tiles.push(t);
      home.classList.add("mt-split");
    }, el, fromRect);
    setFocus(el);
    // Bring it into view if the row now runs past the edge.
    requestAnimationFrame(() => el.scrollIntoView({ behavior: reduced() ? "auto" : "smooth", inline: "nearest", block: "nearest" }));
    return true;
  }
  function closeTile(t) {
    const i = tiles.indexOf(t);
    if (i < 0) return;
    reflow(() => {
      tiles.splice(i, 1);
      t.el.remove();
      if (!tiles.length) home.classList.remove("mt-split");
    });
    if (focused === t.el) setFocus(main);
    syncFocus();
  }

  // ── floating windows ──────────────────────────────────────────────────
  function front(f) { f.el.style.zIndex = String(++zTop); }
  function addFloat(key, name, rect) {
    if (floats.length >= MAX_FLOATS) return false;
    const el = document.createElement("section");
    el.className = "mt-float";
    el.setAttribute("role", "dialog");
    el.setAttribute("aria-label", name || "Chat");
    Object.assign(el.style, { left: rect.left + "px", top: rect.top + "px", width: rect.width + "px", height: rect.height + "px" });
    const bar = document.createElement("div");
    bar.className = "mt-fbar";
    const title = document.createElement("span");
    title.className = "mt-ftitle";
    title.textContent = name || "Chat";
    const frame = makeFrame(key, name, "float");
    const f = { key, name, el, frame };
    bar.append(
      title,
      button("sidebarLeft", "Split beside the chat", () => floatToTile(f, "after")),
      button("arrowUpLeftAndArrowDownRight", "Open full screen", () => fullScreen(f)),
      button("xmark", "Close", () => closeFloat(f)),
    );
    const grip = document.createElement("div");
    grip.className = "mt-resize";
    grip.title = "Resize";
    el.append(bar, frame, grip);
    document.body.appendChild(el);
    floats.push(f);
    front(f);
    setFocus(el);
    if (!reduced()) el.animate([{ opacity: 0, transform: "scale(.94)" }, { opacity: 1, transform: "none" }],
      { duration: 260, easing: "cubic-bezier(.2, .9, .25, 1.12)" });
    el.addEventListener("pointerdown", () => front(f), true);
    wireMove(f, bar);
    wireResize(f, grip);
    return true;
  }
  function closeFloat(f, instant) {
    const i = floats.indexOf(f);
    if (i < 0) return;
    floats.splice(i, 1);
    if (focused === f.el) setFocus(main);
    syncFocus();
    if (instant || reduced()) { f.el.remove(); return; }
    const a = f.el.animate([{ opacity: 1, transform: "none" }, { opacity: 0, transform: "scale(.94)" }],
      { duration: 180, easing: "ease" });
    a.onfinish = () => f.el.remove();
  }
  function rectOf(e) { const r = e.getBoundingClientRect(); return { left: r.left, top: r.top, width: r.width, height: r.height }; }

  function floatToTile(f, side) {
    if (tiles.length >= MAX_TILES) { flash(f.el); return; }
    const from = rectOf(f.el);
    closeFloat(f, true);
    addTile(f.key, f.name, side, from);
  }
  function tileToFloat(t) {
    if (floats.length >= MAX_FLOATS) { flash(t.el); return; }
    const W = workspace();
    const from = rectOf(t.el);
    closeTile(t);
    const r = floatRectAt(W.left + W.width / 2, W.top + 60);
    addFloat(t.key, t.name, r);
    const f = floats[floats.length - 1];
    if (f && !reduced()) {
      f.el.animate([
        { left: from.left + "px", top: from.top + "px", width: from.width + "px", height: from.height + "px" },
        { left: r.left + "px", top: r.top + "px", width: r.width + "px", height: r.height + "px" },
      ], { duration: 320, easing: "cubic-bezier(.2, .9, .25, 1)" });
    }
  }
  function fullScreen(p) {
    if (!window.AllineOpenChatKey || !window.AllineOpenChatKey(p.key)) return;
    if (tiles.includes(p)) closeTile(p); else closeFloat(p);
  }
  function flash(el) {
    if (reduced()) return;
    el.animate([{ transform: "none" }, { transform: "translateX(-6px)" }, { transform: "translateX(6px)" }, { transform: "none" }],
      { duration: 260, easing: "ease-in-out" });
  }

  /** Iframes swallow pointer events; while anything is being dragged they must not. */
  function dragging(on) { document.body.classList.toggle("mt-dragging", on); }

  function wireMove(f, bar) {
    bar.addEventListener("pointerdown", (e) => {
      if (e.button !== 0 || e.target.closest(".mt-btn")) return;
      e.preventDefault();
      const start = rectOf(f.el);
      const ox = e.clientX - start.left, oy = e.clientY - start.top;
      let snap = null;
      dragging(true);
      bar.setPointerCapture(e.pointerId);
      const move = (ev) => {
        const left = Math.max(-start.width + 80, Math.min(ev.clientX - ox, window.innerWidth - 80));
        const top = Math.max(0, Math.min(ev.clientY - oy, window.innerHeight - 40));
        f.el.style.left = left + "px";
        f.el.style.top = top + "px";
        // At the screen's left or right edge: offer a snap position there.
        snap = snapAt(ev.clientX, ev.clientY, start.width);
        if (snap) showPreview(snap); else hidePreview();
      };
      const up = () => {
        bar.removeEventListener("pointermove", move);
        bar.removeEventListener("pointerup", up);
        bar.removeEventListener("pointercancel", up);
        dragging(false);
        hidePreview();
        if (snap) moveTo(f, snap);
      };
      bar.addEventListener("pointermove", move);
      bar.addEventListener("pointerup", up);
      bar.addEventListener("pointercancel", up);
    });
  }
  /**
   * Snap spots for a floating window, Windows-style: against the left or right
   * edge of the screen as a full-height column, or in that side's top or bottom
   * quarter when the pointer is near a corner. It stays a window, out of the way.
   */
  function snapAt(x, y, width) {
    const vw = window.innerWidth, vh = window.innerHeight, M = 12, EDGE_PX = 28;
    if (x > EDGE_PX && x < vw - EDGE_PX) return null;
    const w = Math.max(FLOAT_MIN_W, Math.min(width, vw / 2 - M));
    const left = x <= EDGE_PX ? M : vw - w - M;
    const half = (vh - 3 * M) / 2;
    if (y < vh * 0.22) return { left, top: M, width: w, height: half };
    if (y > vh * 0.78) return { left, top: M * 2 + half, width: w, height: half };
    return { left, top: M, width: w, height: vh - 2 * M };
  }
  function moveTo(f, r) {
    const from = rectOf(f.el);
    Object.assign(f.el.style, { left: r.left + "px", top: r.top + "px", width: r.width + "px", height: r.height + "px" });
    if (reduced()) return;
    f.el.animate([
      { left: from.left + "px", top: from.top + "px", width: from.width + "px", height: from.height + "px" },
      { left: r.left + "px", top: r.top + "px", width: r.width + "px", height: r.height + "px" },
    ], { duration: 300, easing: "cubic-bezier(.2, .9, .25, 1)" });
  }

  function wireResize(f, grip) {
    grip.addEventListener("pointerdown", (e) => {
      if (e.button !== 0) return;
      e.preventDefault();
      const s = rectOf(f.el);
      dragging(true);
      grip.setPointerCapture(e.pointerId);
      const move = (ev) => {
        f.el.style.width = Math.max(FLOAT_MIN_W, Math.min(s.width + ev.clientX - e.clientX, window.innerWidth - s.left - 8)) + "px";
        f.el.style.height = Math.max(FLOAT_MIN_H, Math.min(s.height + ev.clientY - e.clientY, window.innerHeight - s.top - 8)) + "px";
      };
      const up = () => {
        grip.removeEventListener("pointermove", move);
        grip.removeEventListener("pointerup", up);
        grip.removeEventListener("pointercancel", up);
        dragging(false);
      };
      grip.addEventListener("pointermove", move);
      grip.addEventListener("pointerup", up);
      grip.addEventListener("pointercancel", up);
    });
  }

  // A plain mouse wheel over the grey strips scrolls the row sideways (inside a
  // chat it keeps scrolling the messages). Trackpads scroll sideways anywhere.
  work.addEventListener("wheel", (e) => {
    if (!tiles.length || !e.target.closest(".mt-strip") || Math.abs(e.deltaX) > Math.abs(e.deltaY)) return;
    e.preventDefault();
    work.scrollBy({ left: e.deltaY, behavior: "auto" });
  }, { passive: false });

  // ── the main chat behaves like every other pane ──────────────────────
  // Same grey strip with its name and the same three controls, shown while
  // chats share the screen. Pop out moves it into a floating window; full
  // screen closes the side panes; close hands the main spot to the next pane.
  const mainStrip = document.createElement("div");
  mainStrip.className = "mt-strip mt-main-strip";
  const mainTitle = document.createElement("span");
  mainTitle.className = "mt-ftitle";
  const mainCtl = document.createElement("div");
  mainCtl.className = "mt-ctl";
  mainCtl.append(
    button("rectangleOnRectangle", "Open in a floating window", () => mainToFloat()),
    button("arrowUpLeftAndArrowDownRight", "Open full screen", () => mainFull()),
    button("xmark", "Close", () => mainClose()),
  );
  mainStrip.append(mainTitle, mainCtl);
  main.insertBefore(mainStrip, main.firstChild);
  const mainChat = () => (window.AllineCurrentChat ? window.AllineCurrentChat() : null);
  function paintMain() {
    const c = mainChat();
    mainTitle.textContent = c ? c.name : "No chat open";
  }
  document.addEventListener("alline:mainchat", paintMain);
  paintMain();
  /** Something else takes the main spot: the first side pane, or nothing. */
  function promoteIntoMain() {
    const t = tiles[0];
    if (t && window.AllineOpenChatKey && window.AllineOpenChatKey(t.key)) { closeTile(t); return; }
    if (window.AllineCloseChat) window.AllineCloseChat();
  }
  function mainToFloat() {
    const c = mainChat();
    if (!c) return;
    if (floats.length >= MAX_FLOATS) { flash(main); return; }
    const from = rectOf(main);
    promoteIntoMain();
    const W = workspace();
    const r = floatRectAt(W.left + W.width / 2, W.top + 60);
    addFloat(c.key, c.name, r);
    const f = floats[floats.length - 1];
    if (f && !reduced()) {
      f.el.animate([
        { left: from.left + "px", top: from.top + "px", width: from.width + "px", height: from.height + "px" },
        { left: r.left + "px", top: r.top + "px", width: r.width + "px", height: r.height + "px" },
      ], { duration: 320, easing: "cubic-bezier(.2, .9, .25, 1)" });
    }
  }
  function mainFull() {
    tiles.slice().forEach((t) => closeTile(t));
    setFocus(main);
  }
  function mainClose() {
    promoteIntoMain();
    setFocus(main);
  }

  // A click inside a floating window's frame never reaches this document, but
  // focus moving into it does: bring that window to the front.
  // ── which pane is in use: an accent glow on it, so you type where you mean to
  let focused = null;
  function setFocus(el) {
    focused = el;
    syncFocus();
  }
  function syncFocus() {
    const multi = tiles.length > 0 || floats.length > 0;
    [main].concat(tiles.map((t) => t.el), floats.map((f) => f.el)).forEach((e) => {
      e.classList.toggle("mt-focus", multi && e === focused);
    });
  }
  window.addEventListener("blur", () => setTimeout(() => {
    const a = document.activeElement;
    const f = a && floats.find((x) => x.frame === a);
    if (f) { front(f); setFocus(f.el); return; }
    const t = a && tiles.find((x) => x.frame === a);
    if (t) setFocus(t.el);
  }, 0));
  // Back in this document (the main chat, or a floating window's own bar).
  const hostFocus = (e) => {
    const f = floats.find((x) => x.el.contains(e.target));
    if (f) { setFocus(f.el); return; }
    if (main.contains(e.target)) setFocus(main);
  };
  document.addEventListener("pointerdown", hostFocus, true);
  document.addEventListener("focusin", hostFocus, true);

  // ── dragging a chat out of the list ────────────────────────────────────
  list.addEventListener("pointerdown", (e) => {
    if (e.button !== 0 || e.pointerType === "touch") return; // touch keeps scrolling the list
    const row = e.target.closest(".chat-row[data-chat-key]");
    if (!row) return;
    const key = row.dataset.chatKey, name = row.dataset.chatName;
    const sx = e.clientX, sy = e.clientY;
    let ghost = null, zone = null, started = false;
    const begin = () => {
      started = true;
      dragging(true);
      ghost = document.createElement("div");
      ghost.className = "mt-ghost";
      const av = row.querySelector(".avatar, .story-ring");
      if (av) ghost.appendChild(av.cloneNode(true));
      const n = document.createElement("span");
      n.textContent = name || "Chat";
      ghost.appendChild(n);
      document.body.appendChild(ghost);
    };
    const move = (ev) => {
      if (!started) {
        if (Math.hypot(ev.clientX - sx, ev.clientY - sy) < 8) return;
        if (!enabled()) return;
        begin();
      }
      ghost.style.transform = `translate(${ev.clientX + 12}px, ${ev.clientY + 10}px)`;
      zone = zoneAt(ev.clientX, ev.clientY, false);
      if (zone && openKeys().includes(key)) zone = null; // already open in a pane
      if (zone) showPreview(zone.rect); else hidePreview();
    };
    const end = (cancel) => {
      document.removeEventListener("pointermove", move);
      document.removeEventListener("pointerup", up);
      document.removeEventListener("keydown", esc, true);
      if (!started) return;
      row.dataset.dragged = "1";              // the click that follows is not a tap
      setTimeout(() => { row.dataset.dragged = ""; }, 0);
      dragging(false);
      if (ghost) ghost.remove();
      const z = cancel ? null : zone;
      const from = preview ? rectOf(preview) : null;
      hidePreview();
      if (!z) return;
      if (z.kind === "tile") addTile(key, name, z.side, from || z.rect);
      else addFloat(key, name, z.rect);
    };
    const up = () => end(false);
    const esc = (ev) => { if (ev.key === "Escape") end(true); };
    document.addEventListener("pointermove", move);
    document.addEventListener("pointerup", up);
    document.addEventListener("keydown", esc, true);
  });

  // The same actions without a mouse drag (the chat row's right-click menu).
  window.AllineMT = {
    enabled: () => enabled(),
    canSplit: () => enabled() && tiles.length < MAX_TILES,
    canFloat: () => enabled() && floats.length < MAX_FLOATS,
    isOpen: (key) => openKeys().includes(key),
    split(key, name) {
      if (!this.canSplit() || this.isOpen(key)) return;
      const r = tileRect("after");
      addTile(key, name, "after", { left: r.left + r.width, top: r.top, width: 1, height: r.height });
    },
    float(key, name) {
      if (!this.canFloat() || this.isOpen(key)) return;
      const W = workspace();
      addFloat(key, name, floatRectAt(W.left + W.width / 2, W.top + 80));
    },
  };
})();
