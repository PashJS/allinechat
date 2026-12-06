/* Built-in apps on the web: Notes and Alline Advice.
 *
 * The two system rows Android pins to the top of the inbox (NotesChatScreen,
 * SupportChatScreen), opened in the same pane a Mini App uses (home.js
 * openMiniAppImpl), with the same lifecycle: closeMiniApp() / the back button
 * / opening a chat all close them.
 *
 *   Notes          a private notebook. Like Android's, it never leaves the
 *                  device: notes live in this browser's storage, per account,
 *                  and are not synced to the phone or anywhere else.
 *   Alline Advice  the same support conversation Android and the staff app use
 *                  (/support/chat/messages, /support/chat/send); staff replies
 *                  arrive live through the existing support_reply event.
 *
 * Uses home.js globals: el, sfIcon, API, me, toast, setView, closeMiniApp,
 * runningMiniApp, homeEl, emptyStateEl, current, avatarColor.
 */
(function () {
  "use strict";

  let adviceUnread = false;
  let adviceLive = null; // the open Advice view's refresh, while it is open

  // ── Opening a pane (mirrors openMiniAppImpl / its stop) ────────────────
  function openPane(id, name, build) {
    closeMiniApp();
    setView("chats");
    const stage = document.getElementById("ma-stage");
    const msgs = document.getElementById("messages");
    const chatView = document.getElementById("chat-view");
    emptyStateEl.classList.add("hidden");
    chatView.classList.remove("hidden");
    chatView.classList.add("ma-open");
    homeEl.classList.add("chat-open");
    homeEl.classList.add("ma-full");
    msgs.classList.add("hidden");
    stage.classList.remove("hidden");
    stage.innerHTML = "";
    stage.dataset.token = id + ":" + Date.now();
    document.querySelectorAll(".chat-row.active").forEach((r) => r.classList.remove("active"));
    const row = document.querySelector('.bi-row[data-app="' + id + '"]');
    if (row) row.classList.add("active");
    const prevTitle = document.title;
    document.title = name + " · Alline";
    const cleanup = build(stage);
    runningMiniApp = {
      entry: { id: "builtin:" + id, name },
      stop: function () {
        try { if (cleanup) cleanup(); } catch (_) {}
        document.title = prevTitle;
        chatView.classList.remove("ma-open");
        homeEl.classList.remove("chat-open");
        homeEl.classList.remove("ma-full");
        if (!current) {
          chatView.classList.add("hidden");
          emptyStateEl.classList.remove("hidden");
        }
        stage.classList.add("hidden");
        stage.innerHTML = "";
        msgs.classList.remove("hidden");
        document.querySelectorAll(".bi-row.active").forEach((r) => r.classList.remove("active"));
      },
    };
  }

  function header(titleText, subText, actions) {
    const h = el("div", "bi-head");
    const col = el("div", "bi-head-text");
    const t = el("h2", "bi-title");
    t.textContent = titleText;
    col.appendChild(t);
    if (subText) {
      const s = el("div", "bi-sub");
      s.textContent = subText;
      col.appendChild(s);
    }
    h.appendChild(col);
    (actions || []).forEach((a) => h.appendChild(a));
    return h;
  }

  // ── Inbox rows ──────────────────────────────────────────────────────────
  // The Android logos (NotesAvatar / SupportAvatar): a coloured circle with a
  // white sheen from the top, and the glyph in white. The Notes pencil is the
  // app's own drawable, ic_notes_pencil.xml, path for path.
  const SHEEN = "linear-gradient(180deg, rgba(255,255,255,0.45), rgba(255,255,255,0.05) 50%, rgba(255,255,255,0)), ";
  const NOTES_ICON =
    '<svg viewBox="0 0 24 24" fill="none" stroke="#fff" stroke-width="2.9" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' +
    '<path d="M11,4 H6 A2,2 0 0 0 4,6 V18 A2,2 0 0 0 6,20 H18 A2,2 0 0 0 20,18 V13"/>' +
    '<path d="M18.5,2.5 A2.121,2.121 0 1 1 21.5,5.5 L12,15 L8,16 L9,12 Z"/></svg>';

  function row(id, name, last, iconHtml, tint, onOpen, dot, avClass) {
    const r = el("div", "chat-row bi-row");
    r.dataset.app = id;
    r.setAttribute("role", "button");
    r.tabIndex = 0;
    const av = el("div", "avatar bi-av" + (avClass ? " " + avClass : ""));
    av.style.background = tint;
    av.innerHTML = iconHtml;
    r.appendChild(av);
    const main = el("div", "chat-main");
    const top = el("div", "chat-top");
    const nm = el("div", "chat-name");
    nm.textContent = name;
    top.appendChild(nm);
    const tag = el("span", "ma-tag");
    tag.textContent = "App";
    top.appendChild(tag);
    main.appendChild(top);
    const l = el("div", "chat-last");
    l.textContent = last;
    main.appendChild(l);
    r.appendChild(main);
    if (dot) {
      const d = el("span", "bi-dot");
      d.setAttribute("aria-label", "New reply");
      r.appendChild(d);
    }
    r.addEventListener("click", onOpen);
    r.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); onOpen(); } });
    if (runningMiniApp && runningMiniApp.entry && runningMiniApp.entry.id === "builtin:" + id) r.classList.add("active");
    return r;
  }

  function rows(q) {
    const out = [];
    const match = (s) => !q || s.toLowerCase().includes(q);
    if (match("notes")) {
      const notes = loadNotes();
      const last = notes.length ? (notes[0].title || firstLine(notes[0].body) || "Untitled note") : "Private notes, on this device";
      out.push(row("notes", "Notes", last, NOTES_ICON, SHEEN + "#1F76FF", openNotes, false, "bi-av-notes"));
    }
    if (match("alline advice") || match("support")) {
      out.push(row("advice", "Alline Advice", adviceUnread ? "New reply from Alline Advice" : "Questions, problems, feedback",
        sfIcon("headphones"), SHEEN + "var(--accent)", openAdvice, adviceUnread, "bi-av-advice"));
    }
    return out;
  }

  // ── Notes ───────────────────────────────────────────────────────────────
  function notesKey() { return "alline_notes_v1_" + String((me && (me.id || me.username)) || "anon"); }
  function loadNotes() {
    try {
      const raw = localStorage.getItem(notesKey());
      const list = raw ? JSON.parse(raw) : [];
      return Array.isArray(list) ? list.sort((a, b) => (b.updatedAt || 0) - (a.updatedAt || 0)) : [];
    } catch (_) { return []; }
  }
  function saveNotes(list) {
    try { localStorage.setItem(notesKey(), JSON.stringify(list)); return true; }
    catch (_) { return false; }
  }
  function firstLine(s) { return String(s || "").split("\n").find((l) => l.trim()) || ""; }
  function when(ts) {
    const d = new Date(ts || Date.now());
    const today = new Date();
    if (d.toDateString() === today.toDateString()) return d.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" });
    return d.toLocaleDateString([], { month: "short", day: "numeric" });
  }

  function openNotes() {
    openPane("notes", "Notes", (stage) => {
      let notes = loadNotes();
      let openId = notes.length ? notes[0].id : null;
      let saveTimer = null;
      let storageOk = true;

      const wrap = el("div", "bi-wrap bi-notes");
      const newBtn = el("button", "bi-btn primary");
      newBtn.type = "button";
      newBtn.innerHTML = sfIcon("plus") + "<span>New note</span>";
      wrap.appendChild(header("Notes", "Private to you. Notes stay in this browser and aren't synced.", [newBtn]));

      const body = el("div", "bi-notes-body");
      const listEl = el("div", "bi-note-list");
      listEl.setAttribute("role", "list");
      const editor = el("div", "bi-note-editor");
      body.appendChild(listEl);
      body.appendChild(editor);
      wrap.appendChild(body);
      stage.appendChild(wrap);

      function persist() {
        storageOk = saveNotes(notes);
        if (!storageOk) toast("Couldn't save — this browser is blocking storage");
      }
      function renderList() {
        listEl.innerHTML = "";
        if (!notes.length) {
          const e = el("div", "bi-empty");
          e.textContent = "No notes yet.";
          listEl.appendChild(e);
          return;
        }
        notes.forEach((n) => {
          const b = el("button", "bi-note-item" + (n.id === openId ? " sel" : ""));
          b.type = "button";
          b.setAttribute("role", "listitem");
          const t = el("div", "bi-note-title");
          t.textContent = n.title || firstLine(n.body) || "Untitled note";
          const m = el("div", "bi-note-meta");
          const prev = n.title ? firstLine(n.body) : String(n.body || "").split("\n").filter((l) => l.trim())[1] || "";
          m.textContent = when(n.updatedAt) + (prev ? "  " + prev : "");
          b.appendChild(t);
          b.appendChild(m);
          b.addEventListener("click", () => { flush(); openId = n.id; renderList(); renderEditor(); wrap.classList.add("editing"); });
          listEl.appendChild(b);
        });
      }
      function current_() { return notes.find((n) => n.id === openId) || null; }
      function flush() {
        if (!saveTimer) return;
        clearTimeout(saveTimer);
        saveTimer = null;
        persist();
      }
      function renderEditor() {
        editor.innerHTML = "";
        const n = current_();
        if (!n) {
          const e = el("div", "bi-empty");
          e.textContent = notes.length ? "Choose a note." : "Write something down. Only you can see it.";
          editor.appendChild(e);
          return;
        }
        const bar = el("div", "bi-editor-bar");
        const back = el("button", "bi-icon-btn bi-list-back");
        back.type = "button";
        back.setAttribute("aria-label", "All notes");
        back.innerHTML = sfIcon("chevronLeft");
        back.addEventListener("click", () => { flush(); wrap.classList.remove("editing"); });
        const stamp = el("span", "bi-stamp");
        stamp.textContent = "Edited " + when(n.updatedAt);
        const del = el("button", "bi-icon-btn danger");
        del.type = "button";
        del.setAttribute("aria-label", "Delete note");
        del.title = "Delete note";
        del.innerHTML = sfIcon("trash");
        del.addEventListener("click", async () => {
          const ok = await confirmDialog({ title: "Delete this note?", body: "It can't be recovered.", confirmLabel: "Delete", danger: true });
          if (!ok) return;
          notes = notes.filter((x) => x.id !== n.id);
          openId = notes.length ? notes[0].id : null;
          persist();
          wrap.classList.remove("editing");
          renderList();
          renderEditor();
        });
        // Emoji stickers, as on Android: add one, drag it anywhere on the note,
        // turn the corner handle to rotate and resize it, ✕ to remove it.
        const emo = el("button", "bi-icon-btn");
        emo.type = "button";
        emo.setAttribute("aria-label", "Insert emoji");
        emo.title = "Insert emoji";
        emo.innerHTML = sfIcon("faceSmiling");
        bar.appendChild(back);
        bar.appendChild(stamp);
        bar.appendChild(emo);
        bar.appendChild(del);
        const title = el("input", "bi-note-title-input");
        title.type = "text";
        title.placeholder = "Title";
        title.maxLength = 200;
        title.value = n.title || "";
        title.setAttribute("aria-label", "Note title");
        const text = el("textarea", "bi-note-text");
        text.placeholder = "Start writing…";
        text.value = n.body || "";
        text.setAttribute("aria-label", "Note");
        const onEdit = () => {
          n.title = title.value;
          n.body = text.value;
          n.updatedAt = Date.now();
          stamp.textContent = "Edited " + when(n.updatedAt);
          clearTimeout(saveTimer);
          saveTimer = setTimeout(() => { saveTimer = null; persist(); notes.sort((a, b) => b.updatedAt - a.updatedAt); renderList(); }, 500);
        };
        title.addEventListener("input", onEdit);
        text.addEventListener("input", onEdit);
        title.addEventListener("keydown", (e) => { if (e.key === "Enter") { e.preventDefault(); text.focus(); } });
        const canvas = el("div", "bi-note-canvas");
        const layer = el("div", "bi-sticker-layer");
        canvas.appendChild(text);
        canvas.appendChild(layer);
        editor.appendChild(bar);
        editor.appendChild(title);
        editor.appendChild(canvas);
        mountStickers(n, layer, canvas, emo, () => {
          n.updatedAt = Date.now();
          stamp.textContent = "Edited " + when(n.updatedAt);
          clearTimeout(saveTimer);
          saveTimer = setTimeout(() => { saveTimer = null; persist(); notes.sort((a, b) => b.updatedAt - a.updatedAt); renderList(); }, 500);
        });
      }
      newBtn.addEventListener("click", () => {
        flush();
        const n = { id: "n" + Date.now().toString(36) + Math.random().toString(36).slice(2, 6), title: "", body: "", createdAt: Date.now(), updatedAt: Date.now() };
        notes.unshift(n);
        openId = n.id;
        persist();
        renderList();
        renderEditor();
        wrap.classList.add("editing");
        const t = editor.querySelector(".bi-note-title-input");
        if (t) t.focus();
      });
      renderList();
      renderEditor();
      // Leaving: empty notes aren't kept, the rest is saved now.
      return () => {
        flush();
        const kept = notes.filter((n) => (n.title || "").trim() || (n.body || "").trim() || (n.emojis && n.emojis.length));
        if (kept.length !== notes.length) { notes = kept; persist(); }
        if (typeof renderCurrent === "function") setTimeout(renderCurrent, 0);
      };
    });
  }

  // ── Emoji stickers on a note ─────────────────────────────────────────────
  // Same model as Android's NotesStore.EmojiSticker: { id, emoji, x, y, scale,
  // rotation }. Here x/y are the sticker's centre in px within the note area.
  // Drag to move; the corner handle rotates and resizes (the mouse's stand-in
  // for Android's pinch); the wheel resizes too; ✕, Delete or Backspace
  // removes the selected one; Escape or a click on the note lets go.
  function mountStickers(n, layer, canvas, emoBtn, onChange) {
    if (!Array.isArray(n.emojis)) n.emojis = [];
    let selected = null;
    const nodes = new Map();

    function place(s, node) {
      node.style.left = s.x + "px";
      node.style.top = s.y + "px";
      node.style.transform = "translate(-50%, -50%) rotate(" + s.rotation + "deg) scale(" + s.scale + ")";
      // The controls keep their size whatever the sticker's scale.
      node.style.setProperty("--inv", String(1 / s.scale));
    }
    function select(id) {
      selected = id;
      nodes.forEach((node, nid) => node.classList.toggle("sel", nid === id));
    }
    function remove(id) {
      n.emojis = n.emojis.filter((s) => s.id !== id);
      const node = nodes.get(id);
      if (node) {
        node.classList.add("gone");
        setTimeout(() => node.remove(), 180);
        nodes.delete(id);
      }
      if (selected === id) selected = null;
      onChange();
    }
    function add(s) {
      const node = el("div", "bi-sticker");
      node.tabIndex = 0;
      node.setAttribute("role", "img");
      node.setAttribute("aria-label", "Sticker " + s.emoji);
      const g = el("span", "bi-sticker-glyph");
      g.textContent = s.emoji;
      const x = el("button", "bi-sticker-x");
      x.type = "button";
      x.setAttribute("aria-label", "Remove sticker");
      x.innerHTML = sfIcon("xmark");
      const h = el("span", "bi-sticker-handle");
      h.setAttribute("aria-hidden", "true");
      node.appendChild(g);
      node.appendChild(x);
      node.appendChild(h);
      layer.appendChild(node);
      nodes.set(s.id, node);
      place(s, node);

      x.addEventListener("pointerdown", (e) => e.stopPropagation());
      x.addEventListener("click", (e) => { e.stopPropagation(); remove(s.id); });

      // Move.
      node.addEventListener("pointerdown", (e) => {
        if (e.target === h || e.target === x || e.button !== 0) return;
        e.preventDefault();
        select(s.id);
        node.focus({ preventScroll: true });
        node.setPointerCapture(e.pointerId);
        const sx = e.clientX, sy = e.clientY, ox = s.x, oy = s.y;
        let moved = false;
        const move = (ev) => {
          const w = layer.clientWidth, hgt = layer.clientHeight;
          s.x = Math.max(0, Math.min(w, ox + ev.clientX - sx));
          s.y = Math.max(0, Math.min(hgt, oy + ev.clientY - sy));
          moved = true;
          place(s, node);
        };
        const up = () => {
          node.removeEventListener("pointermove", move);
          if (moved) onChange();
        };
        node.addEventListener("pointermove", move);
        node.addEventListener("pointerup", up, { once: true });
        node.addEventListener("pointercancel", up, { once: true });
      });

      // Rotate + resize from the corner handle, around the sticker's centre.
      h.addEventListener("pointerdown", (e) => {
        e.preventDefault();
        e.stopPropagation();
        select(s.id);
        h.setPointerCapture(e.pointerId);
        const r = layer.getBoundingClientRect();
        const cx = r.left + s.x, cy = r.top + s.y;
        const a0 = Math.atan2(e.clientY - cy, e.clientX - cx);
        const d0 = Math.hypot(e.clientX - cx, e.clientY - cy) || 1;
        const r0 = s.rotation, s0 = s.scale;
        const move = (ev) => {
          const a = Math.atan2(ev.clientY - cy, ev.clientX - cx);
          const d = Math.hypot(ev.clientX - cx, ev.clientY - cy);
          s.rotation = r0 + ((a - a0) * 180) / Math.PI;
          s.scale = Math.max(0.4, Math.min(4, s0 * (d / d0)));
          place(s, node);
        };
        const up = () => { h.removeEventListener("pointermove", move); onChange(); };
        h.addEventListener("pointermove", move);
        h.addEventListener("pointerup", up, { once: true });
        h.addEventListener("pointercancel", up, { once: true });
      });

      // Resize with the wheel while selected.
      node.addEventListener("wheel", (e) => {
        if (selected !== s.id) return;
        e.preventDefault();
        s.scale = Math.max(0.4, Math.min(4, s.scale * (e.deltaY < 0 ? 1.08 : 1 / 1.08)));
        place(s, node);
        clearTimeout(node._wheel);
        node._wheel = setTimeout(onChange, 250);
      }, { passive: false });

      node.addEventListener("keydown", (e) => {
        if (e.key === "Delete" || e.key === "Backspace") { e.preventDefault(); remove(s.id); }
        else if (e.key === "Escape") { select(null); node.blur(); }
      });
      return node;
    }

    n.emojis.forEach(add);
    // A click on the note itself lets go of the selected sticker.
    canvas.addEventListener("pointerdown", (e) => { if (!e.target.closest(".bi-sticker")) select(null); });

    emoBtn.addEventListener("click", () => {
      openEmojiPicker(emoBtn, (emoji) => {
        // New stickers land in the middle of what's visible, a little
        // scattered so several don't stack exactly.
        const jitter = () => (Math.random() - 0.5) * 60;
        const s = {
          id: "e" + Date.now().toString(36) + Math.random().toString(36).slice(2, 5),
          emoji,
          x: layer.clientWidth / 2 + jitter(),
          y: Math.min(layer.clientHeight - 40, 120) + jitter(),
          scale: 1,
          rotation: 0,
        };
        n.emojis.push(s);
        const node = add(s);
        node.classList.add("pop");
        select(s.id);
        onChange();
      });
    });
  }

  // A small emoji picker anchored under a button. Uses the emoji set the
  // reaction picker already has (home.js EMOJI_ALL), with its search words.
  function openEmojiPicker(anchor, onPick) {
    document.querySelectorAll(".bi-emoji-pop").forEach((p) => p.remove());
    const pop = el("div", "bi-emoji-pop");
    pop.setAttribute("role", "dialog");
    pop.setAttribute("aria-label", "Choose an emoji");
    const search = el("input", "bi-emoji-search");
    search.type = "search";
    search.placeholder = "Search emoji";
    search.setAttribute("aria-label", "Search emoji");
    const grid = el("div", "bi-emoji-grid");
    pop.appendChild(search);
    pop.appendChild(grid);
    const all = (typeof EMOJI_ALL !== "undefined" && Array.isArray(EMOJI_ALL)) ? EMOJI_ALL : [];
    const fill = (q) => {
      grid.innerHTML = "";
      const list = all.filter(([, words]) => !q || words.includes(q));
      if (!list.length) {
        const e = el("div", "bi-empty");
        e.textContent = "No emoji found.";
        grid.appendChild(e);
        return;
      }
      list.forEach(([emoji, words]) => {
        const b = el("button", "bi-emoji");
        b.type = "button";
        b.textContent = emoji;
        b.setAttribute("aria-label", words.split(" ")[0] || emoji);
        b.addEventListener("click", () => { close(); onPick(emoji); });
        grid.appendChild(b);
      });
    };
    fill("");
    search.addEventListener("input", () => fill(search.value.trim().toLowerCase()));
    document.body.appendChild(pop);
    const r = anchor.getBoundingClientRect();
    const w = pop.offsetWidth;
    pop.style.left = Math.max(8, Math.min(window.innerWidth - w - 8, r.right - w)) + "px";
    pop.style.top = r.bottom + 8 + "px";
    requestAnimationFrame(() => pop.classList.add("show"));
    setTimeout(() => search.focus(), 30);
    function close() {
      document.removeEventListener("pointerdown", outside, true);
      document.removeEventListener("keydown", onKey, true);
      pop.classList.remove("show");
      setTimeout(() => pop.remove(), 160);
    }
    function outside(e) { if (!pop.contains(e.target) && e.target !== anchor) close(); }
    function onKey(e) { if (e.key === "Escape") { e.preventDefault(); close(); } }
    document.addEventListener("pointerdown", outside, true);
    document.addEventListener("keydown", onKey, true);
  }

  // ── Alline Advice ───────────────────────────────────────────────────────
  function openAdvice() {
    adviceUnread = false;
    if (typeof renderCurrent === "function") setTimeout(renderCurrent, 0);
    openPane("advice", "Alline Advice", (stage) => {
      const wrap = el("div", "bi-wrap bi-advice");
      wrap.appendChild(header("Alline Advice", "Questions, problems and feedback go to the Alline team."));
      const list = el("div", "bi-thread");
      list.setAttribute("role", "log");
      list.setAttribute("aria-live", "polite");
      const form = el("form", "bi-compose");
      const input = el("textarea", "bi-compose-input");
      input.rows = 1;
      input.maxLength = 5000;
      input.placeholder = "Write to Alline Advice";
      input.setAttribute("aria-label", "Message to Alline Advice");
      const send = el("button", "bi-send");
      send.type = "submit";
      send.setAttribute("aria-label", "Send");
      send.innerHTML = sfIcon("arrowUp");
      form.appendChild(input);
      form.appendChild(send);
      wrap.appendChild(list);
      wrap.appendChild(form);
      stage.appendChild(wrap);

      let shown = -1;
      let closed = false;
      function render(data, force) {
        const msgs = (data && Array.isArray(data.messages)) ? data.messages : [];
        if (!force && msgs.length === shown) return;
        const atBottom = list.scrollHeight - list.scrollTop - list.clientHeight < 40;
        shown = msgs.length;
        list.innerHTML = "";
        if (!msgs.length) {
          const e = el("div", "bi-empty");
          e.textContent = "Ask anything about Alline: your account, a problem, an idea. A person from the team answers here.";
          list.appendChild(e);
          return;
        }
        msgs.forEach((m) => {
          const mine = m.from !== "staff";
          const r = el("div", "bi-msg " + (mine ? "mine" : "theirs"));
          if (!mine) {
            const who = el("div", "bi-msg-who");
            who.textContent = "Alline Advice";
            r.appendChild(who);
          }
          const b = el("div", "bi-bubble");
          b.textContent = m.text || "";
          r.appendChild(b);
          const at = el("div", "bi-msg-at");
          at.textContent = m.at ? when(Date.parse(m.at)) : "";
          r.appendChild(at);
          list.appendChild(r);
        });
        if (atBottom || force) list.scrollTop = list.scrollHeight;
      }
      async function load(force) {
        try { render(await API.get("/support/chat/messages"), force); }
        catch (_) {
          if (shown < 0) {
            list.innerHTML = "";
            const e = el("div", "bi-empty");
            e.textContent = "Couldn't load your conversation. Check your connection.";
            list.appendChild(e);
          }
        }
      }
      const grow = () => { input.style.height = "auto"; input.style.height = Math.min(input.scrollHeight, 140) + "px"; };
      input.addEventListener("input", grow);
      input.addEventListener("keydown", (e) => {
        if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); form.requestSubmit(); }
      });
      form.addEventListener("submit", async (e) => {
        e.preventDefault();
        const text = input.value.trim();
        if (!text || send.disabled) return;
        send.disabled = true;
        try {
          render(await API.postAuth("/support/chat/send", { text }), true);
          input.value = "";
          grow();
        } catch (err) {
          toast("Couldn't send — try again");
        } finally {
          send.disabled = false;
          input.focus();
        }
      });
      load(true);
      // Staff replies come in live (support_reply); a slow poll covers a
      // dropped socket.
      adviceLive = () => load(false);
      const poll = setInterval(() => { if (!closed && !document.hidden) load(false); }, 20000);
      setTimeout(() => input.focus(), 50);
      return () => { closed = true; clearInterval(poll); adviceLive = null; };
    });
  }

  /** home.js forwards support_reply here. Returns true when the reply was shown. */
  function onSupportReply() {
    if (adviceLive) { adviceLive(); return true; }
    adviceUnread = true;
    if (typeof renderCurrent === "function") renderCurrent();
    return false;
  }

  /** New note from elsewhere in the app (e.g. "Save to Notes" on selected messages). */
  function saveToNotes(title, body) {
    const notes = loadNotes();
    const now = Date.now();
    notes.unshift({
      id: "n" + now.toString(36) + Math.random().toString(36).slice(2, 6),
      title: String(title || "").slice(0, 200),
      body: String(body || ""),
      createdAt: now,
      updatedAt: now,
    });
    const ok = saveNotes(notes);
    if (ok && typeof renderCurrent === "function") renderCurrent(); // the row's preview
    return ok;
  }

  /** Add text to the end of an existing note (it moves to the top of the list). */
  function appendToNote(id, body) {
    const notes = loadNotes();
    const n = notes.find((x) => x.id === id);
    if (!n) return false;
    n.body = (n.body || "").replace(/\s+$/, "") + ((n.body || "").trim() ? "\n\n" : "") + String(body || "");
    n.updatedAt = Date.now();
    const ok = saveNotes(notes);
    if (ok && typeof renderCurrent === "function") renderCurrent();
    return ok;
  }

  /**
   * "Save to Notes": a sheet with "New note" first and the existing notes
   * under it. A new note is titled after the chat; an existing one gets the
   * messages added to its end.
   */
  function pickNoteAndSave(chatTitle, text, count) {
    const notes = loadNotes();
    const overlay = el("div", "picker-overlay bi-save-overlay");
    const modal = el("div", "picker-modal bi-save-modal");
    modal.setAttribute("role", "dialog");
    modal.setAttribute("aria-modal", "true");
    modal.setAttribute("aria-label", "Save to Notes");
    const head = el("div", "picker-head");
    head.textContent = count > 1 ? "Save " + count + " messages to Notes" : "Save to Notes";
    modal.appendChild(head);
    const list = el("div", "bi-save-list");
    const item = (iconHtml, iconCls, titleText, sub, onPick) => {
      const b = el("button", "bi-save-item");
      b.type = "button";
      const ic = el("span", "bi-save-ic " + iconCls);
      ic.innerHTML = iconHtml;
      const col = el("span", "bi-save-text");
      const t = el("span", "bi-save-title");
      t.textContent = titleText;
      col.appendChild(t);
      if (sub) {
        const s = el("span", "bi-save-sub");
        s.textContent = sub;
        col.appendChild(s);
      }
      b.appendChild(ic);
      b.appendChild(col);
      b.addEventListener("click", () => { close(); onPick(); });
      list.appendChild(b);
      return b;
    };
    const done = (ok, msg) => toast(ok ? msg : "Couldn't save — this browser is blocking storage");
    const first = item(sfIcon("plus"), "new", "New note", chatTitle ? "Titled “" + chatTitle + "”" : "", () =>
      done(saveToNotes(chatTitle, text), "Saved to a new note"));
    if (notes.length) {
      const label = el("div", "bi-save-label");
      label.textContent = "Add to a note";
      list.appendChild(label);
      notes.forEach((n) => {
        const name = n.title || firstLine(n.body) || "Untitled note";
        item(NOTES_ICON, "note", name, "Edited " + when(n.updatedAt), () =>
          done(appendToNote(n.id, text), "Added to “" + name + "”"));
      });
    }
    modal.appendChild(list);
    const cancel = el("button", "picker-cancel");
    cancel.type = "button";
    cancel.textContent = "Cancel";
    cancel.addEventListener("click", () => close());
    modal.appendChild(cancel);
    overlay.appendChild(modal);
    overlay.addEventListener("click", (e) => { if (e.target === overlay) close(); });
    document.body.appendChild(overlay);
    const onKey = (e) => { if (e.key === "Escape") { e.preventDefault(); close(); } };
    document.addEventListener("keydown", onKey, true);
    first.focus();
    function close() {
      document.removeEventListener("keydown", onKey, true);
      overlay.classList.add("bi-out");
      setTimeout(() => overlay.remove(), 180);
    }
  }

  window.AllineBuiltins = { rows, openNotes, openAdvice, onSupportReply, saveToNotes, pickNoteAndSave };
})();
