/* Alline — group events on the web.
 *
 * The same feature the Android app has (Events.kt / EventScreens.kt), built
 * for a browser: event cards in the conversation, a countdown banner under
 * the chat header, a create/edit sheet with a live preview, a details sheet
 * with RSVP, reminders, personal alarms, calendar export — and notifications
 * that reach you whether the tab is focused, in the background, or closed.
 *
 * Where the data lives: an event is a shared object on the GROUP, readable by
 * the server (so it can run reminders and tally RSVPs), never inside an E2E
 * message. The conversation only carries an `[EVENT]<id>|<title>` marker, and
 * every card resolves it against the live list here — so an RSVP or an edit
 * arriving over the socket updates the card where it sits.
 *
 * How a reminder reaches you:
 *   • tab visible  → an in-app card (or, at the start, a centered alert) with
 *                    sound, driven by the scheduler below;
 *   • tab hidden   → the server's Web Push, shown by sw.js — or, if this
 *                    browser has no push subscription, a page Notification;
 *   • tab closed   → the server's Web Push, shown by sw.js.
 * Personal alarms are the browser's own (nothing is sent to the server) and
 * ring while any Alline tab is open; "Add to calendar" is the answer for an
 * alarm that must ring with the browser closed.
 *
 * home.js owns the app; this file receives what it needs through init(ctx) and
 * never reaches into home.js's variables directly.
 */
(function () {
  const nm = (u) => (window.AllineName ? window.AllineName(u) : u);
  "use strict";

  /** Context from home.js — see init(). */
  let E = null;

  // ─── Model ───────────────────────────────────────────────────────────────

  const MIN = 60 * 1000;
  const HOUR = 60 * MIN;
  const DAY = 24 * HOUR;

  // The server's closed set (REMINDER_OFFSETS in index.ts), in minutes before.
  const OFFSETS = [10080, 1440, 720, 180, 60, 30, 15, 5];
  const MAX_REMINDERS = 5;
  // Personal alarm choices, in minutes before the start. null = no alarm.
  const ALARM_CHOICES = [null, 0, 5, 15, 30, 60, 1440];

  const LOOKS = [
    { id: "night", label: "Night sky" },
    { id: "celebration", label: "Celebration" },
    { id: "minimal", label: "Minimal" },
    { id: "gradient", label: "Gradient" },
  ];
  const lookOf = (id) => (LOOKS.some((l) => l.id === id) ? id : "gradient");

  const RSVP = ["going", "maybe", "cant"];
  const RSVP_LABEL = { going: "Participating", maybe: "Maybe", cant: "Not participating" };
  /** A new event starts with this (as on Android): two buttons that carry their value. */
  const participationQuestion = () => ({
    text: "Are you coming?", multi: false,
    options: [{ label: "Participating", status: "going" }, { label: "Not participating", status: "cant" }],
  });
  const RSVP_ICON = { going: "checkmark", maybe: "questionmarkCircle", cant: "xmark" };

  const STATE_LABEL = {
    upcoming: "UPCOMING",
    soon: "STARTING SOON",
    live: "HAPPENING NOW",
    ended: "EVENT ENDED",
    cancelled: "EVENT CANCELLED",
  };

  const startOf = (ev) => Number(ev && ev.at) || 0;
  const endOf = (ev) => Number(ev && ev.endAt) || 0;
  const isOver = (st) => st === "ended" || st === "cancelled";

  /**
   * Where an event is in its life, from the clock rather than the server's
   * `status` (stamped when serialised, so stale in a tab left open). The
   * server still wins for "cancelled", which only it can know.
   */
  function stateAt(ev, now) {
    if (!ev) return "ended";
    if (ev.cancelled === true || ev.status === "cancelled") return "cancelled";
    const s = startOf(ev);
    if (!s) return "upcoming";
    const e = endOf(ev) || s + HOUR; // no end time: over an hour after it starts
    if (now >= e) return "ended";
    if (now >= s) return "live";
    if (s - now <= HOUR) return "soon";
    return "upcoming";
  }

  const plural = (n, w) => n + " " + (n === 1 ? w : w + "s");

  /** "3 days · 4 hours", "2 hours · 15 min", "Starts in 10 minutes". Coarse on purpose. */
  function countdownText(ev, now) {
    const st = stateAt(ev, now);
    if (st === "cancelled") return "Cancelled";
    if (st === "ended") return "Ended";
    if (st === "live") return "Happening now";
    const diff = startOf(ev) - now;
    if (diff <= 0) return "Starting";
    const mins = Math.floor(diff / MIN);
    const hours = Math.floor(mins / 60);
    const days = Math.floor(hours / 24);
    if (days >= 1) {
      const h = hours % 24;
      return plural(days, "day") + (h ? " · " + plural(h, "hour") : "");
    }
    if (hours >= 1) return plural(hours, "hour") + " · " + (mins % 60) + " min";
    if (mins >= 1) return "Starts in " + plural(mins, "minute");
    return "Starts in under a minute";
  }

  function units(ms) {
    const t = Math.max(0, Math.floor(ms / 1000));
    return { d: Math.floor(t / 86400), h: Math.floor((t % 86400) / 3600), m: Math.floor((t % 3600) / 60), s: t % 60 };
  }
  const pad2 = (n) => (n < 10 ? "0" : "") + n;

  function sameDay(a, b) {
    const x = new Date(a), y = new Date(b);
    return x.getFullYear() === y.getFullYear() && x.getMonth() === y.getMonth() && x.getDate() === y.getDate();
  }
  function fmtDay(ms) {
    const d = new Date(ms);
    const o = { weekday: "long", month: "long", day: "numeric" };
    if (d.getFullYear() !== new Date().getFullYear()) o.year = "numeric";
    return d.toLocaleDateString([], o);
  }
  function fmtShortDay(ms) {
    const d = new Date(ms);
    const o = { weekday: "short", month: "short", day: "numeric" };
    if (d.getFullYear() !== new Date().getFullYear()) o.year = "numeric";
    return d.toLocaleDateString([], o);
  }
  const fmtTime = (ms) => E.fmtClock(new Date(ms));

  /** "Today", "Tomorrow", "Yesterday", or "Sat, Oct 17". */
  function relDay(ms) {
    const now = Date.now();
    if (sameDay(ms, now)) return "Today";
    if (sameDay(ms, now + DAY)) return "Tomorrow";
    if (sameDay(ms, now - DAY)) return "Yesterday";
    return fmtShortDay(ms);
  }

  /** "today", "tomorrow", "yesterday", or "on Sat, Oct 17" — for mid-sentence use. */
  function dayPhrase(ms) {
    const r = relDay(ms);
    return r === "Today" || r === "Tomorrow" || r === "Yesterday" ? r.toLowerCase() : "on " + r;
  }

  function timeRange(ev) {
    const s = startOf(ev), e = endOf(ev);
    if (!e) return fmtTime(s);
    // An end on another day is confusing rendered as a bare range.
    return sameDay(s, e) ? fmtTime(s) + " – " + fmtTime(e) : fmtTime(s) + " – " + fmtShortDay(e) + ", " + fmtTime(e);
  }

  function durationText(ms) {
    const mins = Math.round(ms / MIN);
    if (mins < 60) return plural(mins, "minute");
    const h = Math.floor(mins / 60), m = mins % 60;
    if (h < 24) return m ? h + " h " + m + " min" : plural(h, "hour");
    const d = Math.floor(h / 24), rh = h % 24;
    return rh ? plural(d, "day") + " " + rh + " h" : plural(d, "day");
  }

  function offsetText(mins) {
    if (mins % 10080 === 0) return plural(mins / 10080, "week");
    if (mins % 1440 === 0) return plural(mins / 1440, "day");
    if (mins % 60 === 0) return plural(mins / 60, "hour");
    return plural(mins, "minute");
  }
  const reminderLabel = (m) => (m === 0 ? "At start" : offsetText(m) + " before");
  const alarmLabel = (m) => (m == null ? "None" : m === 0 ? "At start" : offsetText(m).replace(" minutes", " min").replace(" minute", " min") + " before");

  const meLc = () => String((E && E.me()) || "").toLowerCase();
  const rsvpOf = (ev, user) => ((ev && ev.rsvp) || {})[(user || meLc()).toLowerCase()] || null;
  const usersWith = (ev, st) => Object.keys((ev && ev.rsvp) || {}).filter((k) => ev.rsvp[k] === st).sort();
  const countOf = (ev, st) => usersWith(ev, st).length;

  // Custom questions: the creator's question, answered with the creator's
  // own buttons. answers = { user: { questionId: [optionId, …] } }.
  const MAX_QUESTIONS = 5, MIN_OPTIONS = 2, MAX_OPTIONS = 6;
  const questionsOf = (ev) => (ev && Array.isArray(ev.questions) ? ev.questions : []);
  const myAnswer = (ev, qid) => ((((ev && ev.answers) || {})[meLc()] || {})[qid]) || [];
  function unanswered(ev) {
    return questionsOf(ev).filter((q) => !myAnswer(ev, q.id).length).length;
  }
  function tally(ev, q) {
    const counts = {}, who = {};
    q.options.forEach((o) => { counts[o.id] = 0; who[o.id] = []; });
    let people = 0;
    for (const [user, per] of Object.entries((ev && ev.answers) || {})) {
      const picks = (per || {})[q.id];
      if (!Array.isArray(picks) || !picks.length) continue;
      people++;
      picks.forEach((p) => { if (p in counts) { counts[p]++; who[p].push(user); } });
    }
    return { counts, who, people };
  }
  const QUESTION_TEMPLATES = [
    { text: "Need a ride?", options: ["Yes, please", "I'm driving", "I'll get there myself"] },
    { text: "What are you bringing?", options: ["Drinks", "Snacks", "Dessert", "Just myself"] },
    { text: "Which day works?", options: ["Friday", "Saturday", "Sunday"], multi: true },
    { text: "Food preference?", options: ["Anything", "Vegetarian", "Vegan"] },
  ];

  function rsvpSummary(ev) {
    const parts = [];
    const g = countOf(ev, "going"), m = countOf(ev, "maybe"), c = countOf(ev, "cant");
    if (g) parts.push(g + " going");
    if (m) parts.push(m + " maybe");
    if (c) parts.push(c + " can't go");
    return parts.length ? parts.join(" · ") : "No responses yet";
  }

  /** The `[EVENT]<id>|<title>` marker's id, or null. */
  function idOf(text) {
    if (typeof text !== "string" || !text.startsWith("[EVENT]")) return null;
    const id = text.slice(7).split("|")[0];
    return id || null;
  }
  function titleOf(text) {
    const i = typeof text === "string" ? text.indexOf("|") : -1;
    return i >= 0 ? text.slice(i + 1) : "Event";
  }
  /** One-line summary for the chat list and notifications, like Android's. */
  function labelOf(text) {
    return idOf(text) ? "📅 " + titleOf(text) : null;
  }

  // ─── Permissions (mirror the server — it re-checks everything) ───────────

  function chatOf(chatId) {
    return (E && E.chatById(chatId)) || null;
  }
  function isOwner(chat) {
    return !!chat && String(chat.creator || "").toLowerCase() === meLc();
  }
  /** canEditGroup on the server: the owner, or anyone in a group that isn't admin-only. */
  function canCreate(chat) {
    if (!chat || !chat.isGroup || chat._previewMode || chat._comments) return false;
    if (chat.isChannel) return isOwner(chat);
    return isOwner(chat) || chat.adminOnly !== true;
  }
  /** canManageEvent on the server. */
  function canManage(chat, ev) {
    if (!chat || !ev) return false;
    if (String(ev.createdBy || "").toLowerCase() === meLc()) return true;
    if (isOwner(chat)) return true;
    return chat.adminOnly !== true && !chat.isChannel;
  }
  /** Removal is stricter: the event's creator or the group's owner. */
  function canRemove(chat, ev) {
    return !!chat && !!ev && (String(ev.createdBy || "").toLowerCase() === meLc() || isOwner(chat));
  }

  // ─── Store ───────────────────────────────────────────────────────────────

  const byChat = new Map(); // chatId → events[]
  const meta = new Map(); // chatId → { groupName, muted }
  const loaded = new Set(); // chats whose FULL event list we have (from /groups/:id)
  const sigs = new Map(); // eventId → last rendered signature

  function norm(ev) {
    const out = Object.assign({ title: "", description: "", locationName: "", locationAddress: "", reminders: [] }, ev);
    out.rsvp = ev && ev.rsvp && typeof ev.rsvp === "object" ? Object.assign({}, ev.rsvp) : {};
    out.appearance = lookOf(ev && ev.appearance);
    return out;
  }
  const eventsOf = (chatId) => byChat.get(chatId) || [];
  function find(eventId) {
    if (!eventId) return null;
    for (const [chatId, list] of byChat) {
      const ev = list.find((e) => e.id === eventId);
      if (ev) return { chatId, ev };
    }
    return null;
  }
  function groupName(chatId) {
    const c = chatOf(chatId);
    return (c && (c.displayName || c.name)) || (meta.get(chatId) || {}).groupName || "Group";
  }
  function mutedChat(chatId) {
    const c = chatOf(chatId);
    if (c && typeof c.muted === "boolean") return c.muted;
    return !!(meta.get(chatId) || {}).muted;
  }

  /** Replace a chat's whole list (authoritative: from the group detail). */
  function setChatEvents(chatId, list, authoritative) {
    if (!chatId || !Array.isArray(list)) return;
    const prev = eventsOf(chatId);
    const next = list.map(norm);
    byChat.set(chatId, next);
    if (authoritative !== false) loaded.add(chatId);
    const ids = new Set(prev.map((e) => e.id).concat(next.map((e) => e.id)));
    changed(chatId, ids);
  }
  function upsert(chatId, ev) {
    if (!chatId || !ev || !ev.id) return;
    const list = eventsOf(chatId).slice();
    const i = list.findIndex((e) => e.id === ev.id);
    if (i >= 0) list[i] = norm(ev); else list.push(norm(ev));
    byChat.set(chatId, list);
    changed(chatId, new Set([ev.id]));
  }

  // ─── One clock for everything that counts down ───────────────────────────

  const ticks = new Set();
  function onTick(node, fn) { ticks.add({ node, fn }); }
  setInterval(() => {
    if (document.hidden) return;
    const now = Date.now();
    for (const t of ticks) {
      if (!t.node.isConnected) { ticks.delete(t); continue; }
      try { t.fn(now); } catch (_) { /* one bad node must not stop the clock */ }
    }
  }, 1000);

  // ─── DOM helpers ─────────────────────────────────────────────────────────

  function h(tag, cls, props) {
    const n = document.createElement(tag);
    if (cls) n.className = cls;
    if (props) {
      for (const k in props) {
        const v = props[k];
        if (v == null || v === false) continue;
        if (k === "text") n.textContent = v;
        else if (k === "html") n.innerHTML = v;
        else if (k.slice(0, 2) === "on" && typeof v === "function") n.addEventListener(k.slice(2), v);
        else n.setAttribute(k, v === true ? "" : v);
      }
    }
    return n;
  }
  function ico(name, cls) {
    const s = h("span", "ev-ico" + (cls ? " " + cls : ""), { "aria-hidden": "true" });
    s.innerHTML = window.sfIcon ? window.sfIcon(name) : "";
    return s;
  }
  function restartAnim(node, cls) {
    node.classList.remove(cls);
    void node.offsetWidth; // reflow so the animation plays again
    node.classList.add(cls);
  }
  function haptic() { try { if (navigator.vibrate) navigator.vibrate(8); } catch (_) {} }

  // ─── The card in the conversation ────────────────────────────────────────

  function badge(st) {
    const b = h("span", "ev-badge");
    if (st === "live") b.appendChild(h("i", "ev-live-dot"));
    b.appendChild(h("span", null, { text: STATE_LABEL[st] }));
    return b;
  }

  function faces(ev, max) {
    const wrap = h("div", "ev-faces");
    const going = usersWith(ev, "going");
    going.slice(0, max || 4).forEach((u) => {
      const f = E.userAvatar(u, "ev-face");
      f.title = nm(u);
      wrap.appendChild(f);
    });
    if (going.length > (max || 4)) wrap.appendChild(h("span", "ev-face more", { text: "+" + (going.length - (max || 4)) }));
    return wrap;
  }

  /** Going / Maybe / Can't — a segmented control whose thumb slides between answers. */
  function segmented(chatId, ev, big) {
    const mine = rsvpOf(ev);
    const wrap = h("div", "ev-seg" + (big ? " big" : "") + (mine ? " has-sel" : ""), { role: "group", "aria-label": "Are you going?" });
    wrap.dataset.ev = ev.id;
    wrap.appendChild(h("span", "ev-seg-thumb"));
    RSVP.forEach((st) => {
      const b = h("button", "ev-seg-btn" + (mine === st ? " on" : ""), { type: "button", "aria-pressed": String(mine === st) });
      b.dataset.st = st;
      b.appendChild(ico(RSVP_ICON[st]));
      b.appendChild(h("span", "ev-seg-label", { text: RSVP_LABEL[st] }));
      if (big) b.appendChild(h("span", "ev-seg-count", { text: String(countOf(ev, st) || "") }));
      b.addEventListener("click", (e) => {
        e.stopPropagation();
        restartAnim(b, "ev-popa");
        setRsvp(chatId, ev.id, st);
      });
      wrap.appendChild(b);
    });
    wrap.style.setProperty("--sel", String(Math.max(0, RSVP.indexOf(mine))));
    return wrap;
  }
  /** Move an existing control to a new answer, so the thumb animates instead of jumping. */
  function patchSegmented(wrap, ev) {
    const mine = rsvpOf(ev);
    if (mine) wrap.style.setProperty("--sel", String(RSVP.indexOf(mine)));
    wrap.classList.toggle("has-sel", !!mine);
    wrap.querySelectorAll(".ev-seg-btn").forEach((b) => {
      const on = b.dataset.st === mine;
      b.classList.toggle("on", on);
      b.setAttribute("aria-pressed", String(on));
      const c = b.querySelector(".ev-seg-count");
      if (c) c.textContent = String(countOf(ev, b.dataset.st) || "");
    });
  }

  /** What, if it changes, means a card must be rebuilt rather than patched. */
  function structSig(ev, st) {
    return [st, ev.appearance, ev.title, ev.at, ev.endAt, ev.locationName, questionsOf(ev).length, unanswered(ev)].join("\u0001");
  }

  function buildCard(chatId, ev, mode) {
    const now = Date.now();
    const st = stateAt(ev, now);
    const interactive = mode !== "preview";
    const card = h("div", "ev-card look-" + lookOf(ev.appearance) + " st-" + st + (isOver(st) ? " dim" : ""));
    card._sig = structSig(ev, st);
    card.dataset.ev = ev.id;
    if (interactive) {
      card.tabIndex = 0;
      card.setAttribute("role", "button");
      card.setAttribute("aria-label", "Event: " + (ev.title || "Event") + ", " + fmtDay(startOf(ev)) + " " + timeRange(ev));
      card.addEventListener("click", (e) => {
        if (e.target.closest(".ev-seg")) return;
        openDetails(chatId, ev.id);
      });
      card.addEventListener("keydown", (e) => {
        if ((e.key === "Enter" || e.key === " ") && e.target === card) { e.preventDefault(); openDetails(chatId, ev.id); }
      });
    }
    card.appendChild(h("div", "ev-card-glow"));
    if (st === "live") card.appendChild(h("div", "ev-card-sheen"));

    const body = h("div", "ev-card-body");
    const top = h("div", "ev-card-top");
    top.appendChild(badge(st));
    if (mode === "thread") top.appendChild(h("span", "ev-card-kind", { html: (window.sfIcon ? window.sfIcon("schedule") : "") + "<span>Event</span>" }));
    body.appendChild(top);
    body.appendChild(h("div", "ev-card-title", { text: ev.title || "Untitled event" }));
    body.appendChild(h("div", "ev-card-when", { text: fmtDay(startOf(ev)) + " · " + timeRange(ev) }));
    if (ev.locationName) {
      const w = h("div", "ev-card-where");
      w.appendChild(ico("location"));
      w.appendChild(h("span", null, { text: ev.locationName }));
      body.appendChild(w);
    }
    if (!isOver(st)) {
      const cd = h("div", "ev-card-count", { text: countdownText(ev, now) });
      body.appendChild(cd);
      onTick(cd, (t) => {
        const s2 = stateAt(ev, t);
        if (s2 !== st) { refreshCards(new Set([ev.id]), true); return; }
        const txt = countdownText(ev, t);
        if (cd.textContent !== txt) { cd.textContent = txt; restartAnim(cd, "bump"); }
      });
    }
    const foot = h("div", "ev-card-foot");
    foot.appendChild(faces(ev));
    foot.appendChild(h("div", "ev-card-summary", { text: rsvpSummary(ev) }));
    body.appendChild(foot);
    if (mode === "thread" && !isOver(st)) body.appendChild(segmented(chatId, ev, false));
    const open = unanswered(ev);
    if (mode === "thread" && !isOver(st) && open) {
      const nudge = h("div", "ev-card-q");
      nudge.appendChild(ico("help"));
      nudge.appendChild(h("span", null, { text: open === 1 ? "1 question to answer" : open + " questions to answer" }));
      nudge.appendChild(ico("chevronLeft", "ev-card-q-go"));
      body.appendChild(nudge);
    } else if (mode === "preview" && questionsOf(ev).length) {
      const nudge = h("div", "ev-card-q");
      nudge.appendChild(ico("help"));
      nudge.appendChild(h("span", null, { text: plural(questionsOf(ev).length, "question") + " for guests" }));
      body.appendChild(nudge);
    }
    card.appendChild(body);
    return card;
  }

  function placeholderCard(title) {
    const c = h("div", "ev-card look-minimal ev-skel");
    const b = h("div", "ev-card-body");
    b.appendChild(h("span", "ev-badge", { text: "EVENT" }));
    b.appendChild(h("div", "ev-card-title", { text: title || "Event" }));
    b.appendChild(h("div", "ev-skel-line"));
    b.appendChild(h("div", "ev-skel-line short"));
    c.appendChild(b);
    return c;
  }
  function goneCard(title) {
    const c = h("div", "ev-gone");
    c.appendChild(ico("schedule"));
    const t = h("div", "ev-gone-text");
    t.appendChild(h("div", "ev-gone-title", { text: title || "Event" }));
    t.appendChild(h("div", "ev-gone-sub", { text: "This event was removed" }));
    c.appendChild(t);
    return c;
  }

  function fillRow(row) {
    const id = row.dataset.eventId;
    const hit = find(id);
    const chatId = row.dataset.chatId;
    row.replaceChildren(
      hit ? buildCard(hit.chatId, hit.ev, "thread")
        : loaded.has(chatId) ? goneCard(row.dataset.title)
          : placeholderCard(row.dataset.title)
    );
  }

  /** The row home.js places in the thread for an `[EVENT]` message. */
  function cardRow(m, chatId, isNew) {
    const row = h("div", "ev-row");
    row.dataset.eventId = idOf(m.text);
    row.dataset.chatId = chatId || m.chatId || "";
    row.dataset.title = titleOf(m.text);
    if (m.id) row.dataset.id = m.id;
    fillRow(row);
    if (isNew) {
      row.classList.add("ev-enter");
      row.addEventListener("animationend", () => row.classList.remove("ev-enter"), { once: true });
    }
    return row;
  }

  function refreshCards(ids, force) {
    document.querySelectorAll(".ev-row[data-event-id]").forEach((row) => {
      const id = row.dataset.eventId;
      if (ids && !ids.has(id)) return;
      const hit = find(id);
      const card = row.querySelector(".ev-card");
      if (!force && hit && card && !card.classList.contains("ev-skel")) {
        const st = stateAt(hit.ev, Date.now());
        if (card._sig === structSig(hit.ev, st)) {
          // Same shape — patch the live parts so nothing jumps or re-animates.
          const sum = card.querySelector(".ev-card-summary");
          if (sum) sum.textContent = rsvpSummary(hit.ev);
          const f = card.querySelector(".ev-faces");
          if (f) f.replaceWith(faces(hit.ev));
          const seg = card.querySelector(".ev-seg");
          if (seg) patchSegmented(seg, hit.ev);
          return;
        }
      }
      const hadCard = !!card && !card.classList.contains("ev-skel");
      fillRow(row);
      if (hadCard) restartAnim(row.firstElementChild, "ev-morph");
    });
  }

  // ─── Countdown banner under the chat header ──────────────────────────────

  let bannerEl = null;
  function bannerDismissKey(chatId) { return "alline.evBannerX." + chatId; }
  function nextEventFor(chatId, now) {
    return eventsOf(chatId)
      .filter((ev) => !ev.cancelled && startOf(ev) > now)
      .sort((a, b) => startOf(a) - startOf(b))[0] || null;
  }
  function ensureBanner() {
    if (bannerEl && bannerEl.isConnected) return bannerEl;
    const header = document.querySelector(".chat-header");
    if (!header) return null;
    bannerEl = h("div", "ev-banner");
    const pill = h("div", "ev-banner-pill", { role: "button", tabindex: "0" });
    pill.appendChild(h("span", "ev-banner-ic", { html: window.sfIcon ? window.sfIcon("autoAwesome") : "" }));
    const col = h("div", "ev-banner-col");
    col.appendChild(h("div", "ev-banner-title"));
    col.appendChild(h("div", "ev-banner-clock"));
    pill.appendChild(col);
    const x = h("button", "ev-banner-x", { type: "button", "aria-label": "Hide countdown", html: window.sfIcon ? window.sfIcon("close") : "×" });
    pill.appendChild(x);
    const inner = h("div", "ev-banner-in");
    inner.appendChild(pill);
    bannerEl.appendChild(inner);
    header.appendChild(bannerEl);
    header.classList.add("has-ev-banner");

    const open = () => {
      const id = bannerEl.dataset.ev;
      const chatId = bannerEl.dataset.chat;
      if (id && chatId) openDetails(chatId, id);
    };
    pill.addEventListener("click", (e) => { if (!e.target.closest(".ev-banner-x")) open(); });
    pill.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); open(); } });
    x.addEventListener("click", (e) => {
      e.stopPropagation();
      try { sessionStorage.setItem(bannerDismissKey(bannerEl.dataset.chat), bannerEl.dataset.ev); } catch (_) {}
      bannerEl.classList.remove("show");
    });
    onTick(bannerEl, (now) => {
      if (!bannerEl.classList.contains("show")) return;
      const hit = find(bannerEl.dataset.ev);
      if (!hit || startOf(hit.ev) <= now) { refreshBanner(); return; }
      paintBannerClock(hit.ev, now);
    });
    return bannerEl;
  }
  function paintBannerClock(ev, now) {
    const diff = startOf(ev) - now;
    const u = units(diff);
    const clock = bannerEl.querySelector(".ev-banner-clock");
    const txt = (u.d ? u.d + ":" : "") + pad2(u.h) + ":" + pad2(u.m) + ":" + pad2(u.s);
    if (clock.textContent !== txt) clock.textContent = txt;
    bannerEl.classList.toggle("soon", diff <= HOUR);
  }
  function refreshBanner() {
    const b = ensureBanner();
    if (!b) return;
    const chat = E.current();
    const now = Date.now();
    const ev = chat && chat.isGroup && !chat._comments && !chat._previewMode ? nextEventFor(chat.id, now) : null;
    let dismissed = false;
    if (ev) { try { dismissed = sessionStorage.getItem(bannerDismissKey(chat.id)) === ev.id; } catch (_) {} }
    const show = !!ev && !dismissed;
    if (show) {
      b.dataset.ev = ev.id;
      b.dataset.chat = chat.id;
      b.querySelector(".ev-banner-title").textContent = "until " + (ev.title || "the event");
      b.querySelector(".ev-banner-pill").setAttribute("aria-label", "Countdown to " + ev.title + ". Open event.");
      paintBannerClock(ev, now);
    }
    b.classList.toggle("show", show);
  }

  // ─── Sheets ──────────────────────────────────────────────────────────────

  const sheets = [];
  const FOCUSABLE = 'button:not([disabled]), [href], input:not([disabled]), textarea:not([disabled]), select:not([disabled]), [tabindex]:not([tabindex="-1"])';

  function sheet(opts) {
    const scrim = h("div", "ev-scrim");
    const panel = h("div", "ev-sheet " + (opts.cls || ""), { role: "dialog", "aria-modal": "true", "aria-label": opts.label || "Event" });
    panel.appendChild(h("div", "ev-grip", { "aria-hidden": "true" }));
    scrim.appendChild(panel);
    document.body.appendChild(scrim);
    const prevFocus = document.activeElement;
    requestAnimationFrame(() => requestAnimationFrame(() => scrim.classList.add("show")));

    let closed = false;
    const api = {
      scrim,
      panel,
      async close(force) {
        if (closed) return;
        if (!force && opts.beforeClose && !(await opts.beforeClose())) return;
        closed = true;
        closePopover();
        scrim.classList.remove("show");
        scrim.classList.add("hide");
        document.removeEventListener("keydown", onKey, true);
        const i = sheets.indexOf(api);
        if (i >= 0) sheets.splice(i, 1);
        setTimeout(() => scrim.remove(), 340);
        if (opts.onClose) opts.onClose();
        try { if (prevFocus && prevFocus.focus && prevFocus.isConnected) prevFocus.focus({ preventScroll: true }); } catch (_) {}
      },
    };
    function onKey(e) {
      if (sheets[sheets.length - 1] !== api) return;
      if (document.querySelector(".confirm-overlay")) return; // a dialog on top owns the keys
      if (e.key === "Escape") {
        if (popEl) { e.preventDefault(); closePopover(); return; }
        e.preventDefault();
        api.close();
      } else if (e.key === "Tab") {
        const f = Array.from(panel.querySelectorAll(FOCUSABLE)).filter((n) => n.offsetParent !== null);
        if (!f.length) return;
        const first = f[0], last = f[f.length - 1];
        if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
        else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
      }
    }
    document.addEventListener("keydown", onKey, true);
    scrim.addEventListener("mousedown", (e) => { if (e.target === scrim) api.close(); });
    dragToDismiss(panel, api);
    sheets.push(api);
    return api;
  }

  /** On a phone the sheet is a bottom sheet: pull it down to dismiss. */
  function dragToDismiss(panel, api) {
    let y0 = 0, dy = 0, t0 = 0, dragging = false;
    const mq = window.matchMedia("(max-width: 640px)");
    panel.addEventListener("pointerdown", (e) => {
      if (!mq.matches || e.pointerType === "mouse") return;
      const grip = e.target.closest(".ev-grip, .ev-sheet-head, .ev-hero-bar");
      const scroller = panel.querySelector(".ev-sheet-body");
      if (!grip && !(scroller && scroller.scrollTop <= 0 && e.target.closest(".ev-hero"))) return;
      if (e.target.closest("button, input, textarea, a")) return;
      dragging = true; y0 = e.clientY; dy = 0; t0 = performance.now();
      panel.style.transition = "none";
    });
    window.addEventListener("pointermove", (e) => {
      if (!dragging) return;
      dy = Math.max(0, e.clientY - y0);
      panel.style.transform = "translateY(" + dy + "px)";
    });
    const end = () => {
      if (!dragging) return;
      dragging = false;
      const v = dy / Math.max(1, performance.now() - t0);
      panel.style.transition = "";
      panel.style.transform = "";
      if (dy > 120 || v > 0.6) api.close();
    };
    window.addEventListener("pointerup", end);
    window.addEventListener("pointercancel", end);
  }

  // ─── Popovers (calendar, menus) ──────────────────────────────────────────

  let popEl = null;
  function closePopover() {
    if (!popEl) return;
    const p = popEl;
    popEl = null;
    p.classList.add("out");
    setTimeout(() => p.remove(), 160);
    document.removeEventListener("pointerdown", onPopOutside, true);
  }
  function onPopOutside(e) {
    if (popEl && !popEl.contains(e.target) && !(popEl._anchor && popEl._anchor.contains(e.target))) closePopover();
  }
  function placePopover(pop, anchor) {
    closePopover();
    pop._anchor = anchor;
    pop.style.visibility = "hidden";
    document.body.appendChild(pop);
    const r = anchor.getBoundingClientRect();
    const w = pop.offsetWidth, hgt = pop.offsetHeight;
    let left = Math.min(Math.max(8, r.left), window.innerWidth - w - 8);
    let top = r.bottom + 8;
    if (top + hgt > window.innerHeight - 8) top = Math.max(8, r.top - hgt - 8);
    pop.style.left = left + "px";
    pop.style.top = top + "px";
    pop.style.visibility = "";
    popEl = pop;
    document.addEventListener("pointerdown", onPopOutside, true);
  }

  function firstDayOfWeek() {
    try {
      const loc = new Intl.Locale(navigator.language || "en-US");
      const wi = loc.getWeekInfo ? loc.getWeekInfo() : loc.weekInfo;
      if (wi && wi.firstDay) return wi.firstDay % 7;
    } catch (_) { /* older engines */ }
    return /^(en-US|en-CA|ja|ko|he|pt-BR|zh-TW)/i.test(navigator.language || "") ? 0 : 1;
  }

  /** A month calendar that never offers a past day. */
  function openCalendar(anchor, valueMs, minMs, onPick) {
    const pop = h("div", "ev-pop ev-cal", { role: "dialog", "aria-label": "Choose a date" });
    const view = new Date(valueMs);
    view.setDate(1);
    view.setHours(0, 0, 0, 0);
    const minMonth = new Date(minMs); minMonth.setDate(1); minMonth.setHours(0, 0, 0, 0);
    const head = h("div", "ev-cal-head");
    const prev = h("button", "ev-cal-nav", { type: "button", "aria-label": "Previous month", html: window.sfIcon("chevronLeft") });
    const title = h("div", "ev-cal-title");
    // The icon set's chevronRight is currently the same glyph as chevronLeft,
    // so the next arrow is the left one, mirrored (see .ev-cal-nav.next).
    const next = h("button", "ev-cal-nav next", { type: "button", "aria-label": "Next month", html: window.sfIcon("chevronLeft") });
    head.appendChild(prev); head.appendChild(title); head.appendChild(next);
    pop.appendChild(head);
    const dows = h("div", "ev-cal-dows");
    const fdw = firstDayOfWeek();
    for (let i = 0; i < 7; i++) {
      const d = new Date(2024, 0, 7 + ((fdw + i) % 7)); // 2024-01-07 is a Sunday
      dows.appendChild(h("span", null, { text: d.toLocaleDateString([], { weekday: "narrow" }) }));
    }
    pop.appendChild(dows);
    const grid = h("div", "ev-cal-grid");
    pop.appendChild(grid);

    function draw(dir) {
      title.textContent = view.toLocaleDateString([], { month: "long", year: "numeric" });
      prev.disabled = view <= minMonth;
      const days = h("div", "ev-cal-days" + (dir ? " slide-" + dir : ""));
      const first = new Date(view);
      first.setDate(1 - ((view.getDay() - fdw + 7) % 7));
      for (let i = 0; i < 42; i++) {
        const d = new Date(first.getFullYear(), first.getMonth(), first.getDate() + i);
        const b = h("button", "ev-cal-day", { type: "button", text: String(d.getDate()) });
        if (d.getMonth() !== view.getMonth()) b.classList.add("out");
        if (sameDay(d, Date.now())) b.classList.add("today");
        if (sameDay(d, valueMs)) { b.classList.add("sel"); b.setAttribute("aria-current", "date"); }
        const endOfDay = new Date(d.getFullYear(), d.getMonth(), d.getDate(), 23, 59, 59).getTime();
        if (endOfDay < minMs) b.disabled = true;
        b.setAttribute("aria-label", d.toLocaleDateString([], { weekday: "long", month: "long", day: "numeric" }));
        b.addEventListener("click", () => { onPick(d.getFullYear(), d.getMonth(), d.getDate()); closePopover(); });
        days.appendChild(b);
      }
      grid.replaceChildren(days);
    }
    prev.addEventListener("click", () => { view.setMonth(view.getMonth() - 1); draw("r"); });
    next.addEventListener("click", () => { view.setMonth(view.getMonth() + 1); draw("l"); });
    const foot = h("div", "ev-cal-foot");
    [["Today", 0], ["Tomorrow", 1], ["In a week", 7]].forEach(([label, add]) => {
      const d = new Date(); d.setDate(d.getDate() + add);
      foot.appendChild(h("button", "ev-cal-quick", {
        type: "button", text: label,
        onclick: () => { onPick(d.getFullYear(), d.getMonth(), d.getDate()); closePopover(); },
      }));
    });
    pop.appendChild(foot);
    draw();
    placePopover(pop, anchor);
    const sel = pop.querySelector(".ev-cal-day.sel") || pop.querySelector(".ev-cal-day:not(:disabled)");
    if (sel) sel.focus({ preventScroll: true });
  }

  function openMenu(anchor, items) {
    const pop = h("div", "ev-pop ev-menu", { role: "menu" });
    items.forEach((it) => {
      if (!it) return;
      const b = h("button", "ev-menu-item" + (it.danger ? " danger" : ""), { type: "button", role: "menuitem" });
      b.appendChild(ico(it.icon));
      b.appendChild(h("span", null, { text: it.label }));
      b.addEventListener("click", () => { closePopover(); it.fn(); });
      pop.appendChild(b);
    });
    placePopover(pop, anchor);
    const f = pop.querySelector("button");
    if (f) f.focus({ preventScroll: true });
  }

  // ─── Create / edit ───────────────────────────────────────────────────────

  function defaultStart() {
    // Tomorrow, on the next round hour: a date in the past is the single most
    // common way an event form wastes someone's time.
    // Kept inside waking hours: "tomorrow at 1 AM" is what you get by
    // creating an event just after midnight, and nobody means that.
    const d = new Date(Date.now() + DAY);
    d.setMinutes(0, 0, 0);
    d.setHours(d.getHours() + 1);
    if (d.getHours() < 8 || d.getHours() > 21) d.setHours(19);
    return d.getTime();
  }
  const withDate = (ms, y, m, d) => { const x = new Date(ms); x.setFullYear(y, m, d); return x.getTime(); };
  const toTimeValue = (ms) => { const d = new Date(ms); return pad2(d.getHours()) + ":" + pad2(d.getMinutes()); };
  function withTime(ms, value) {
    const m = /^(\d{1,2}):(\d{2})/.exec(value || "");
    if (!m) return ms;
    const d = new Date(ms);
    d.setHours(Number(m[1]), Number(m[2]), 0, 0);
    return d.getTime();
  }

  function quickTimes() {
    const now = new Date();
    const out = [];
    const tonight = new Date(); tonight.setHours(20, 0, 0, 0);
    if (tonight.getTime() - now.getTime() > 30 * MIN) out.push(["Tonight", tonight.getTime()]);
    const tmr = new Date(); tmr.setDate(tmr.getDate() + 1); tmr.setHours(19, 0, 0, 0);
    out.push(["Tomorrow evening", tmr.getTime()]);
    const sat = new Date(); sat.setDate(sat.getDate() + ((6 - sat.getDay() + 7) % 7 || 7)); sat.setHours(12, 0, 0, 0);
    out.push(["Saturday", sat.getTime()]);
    const wk = new Date(); wk.setDate(wk.getDate() + 7); wk.setHours(19, 0, 0, 0);
    out.push(["Next week", wk.getTime()]);
    return out;
  }

  function openEditor(chatId, existingId) {
    const chat = chatOf(chatId) || E.current();
    if (!chat) return;
    const hit = existingId ? find(existingId) : null;
    const existing = hit ? hit.ev : null;
    if (existingId && !existing) { E.toast("This event isn't available anymore"); return; }
    if (!existing && !canCreate(chat)) { E.toast("Only admins can create events in this group"); return; }
    if (existing && !canManage(chat, existing)) { E.toast("Only the event creator or an admin can edit it"); return; }

    const st = {
      title: existing ? existing.title : "",
      description: existing ? existing.description || "" : "",
      locationName: existing ? existing.locationName || "" : "",
      locationAddress: existing ? existing.locationAddress || "" : "",
      lat: existing && typeof existing.lat === "number" ? existing.lat : null,
      lon: existing && typeof existing.lon === "number" ? existing.lon : null,
      appearance: existing ? lookOf(existing.appearance) : "gradient",
      reminders: new Set(existing ? existing.reminders || [] : [1440, 60]),
      startMs: existing && startOf(existing) ? startOf(existing) : defaultStart(),
      endMs: existing && endOf(existing) ? endOf(existing) : null,
      alarm: existing ? (alarmOf(existing.id) || {}).offset : null,
      questions: existing ? questionsOf(existing).map((q) => ({
        id: q.id, text: q.text, multi: !!q.multi,
        options: q.options.map((o) => ({ id: o.id, label: o.label, status: o.status || "" })),
      })) : [participationQuestion()],
    };
    if (st.alarm === undefined) st.alarm = null;
    const snapshot = () => JSON.stringify(Object.assign({}, st, { reminders: Array.from(st.reminders).sort() }));
    const initial = snapshot();
    let saving = false;

    const s = sheet({
      cls: "ev-editor",
      label: existing ? "Edit event" : "New event",
      beforeClose: async () => saving ? false : snapshot() === initial || await E.confirm({
        title: existing ? "Discard changes?" : "Discard this event?",
        body: existing ? "Your edits won't be saved." : "The event hasn't been created yet.",
        confirmLabel: "Discard",
        danger: true,
      }),
    });

    // Header
    const head = h("div", "ev-sheet-head");
    head.appendChild(h("button", "ev-icon-btn", { type: "button", "aria-label": "Close", html: window.sfIcon("close"), onclick: () => s.close() }));
    head.appendChild(h("div", "ev-sheet-title", { text: existing ? "Edit event" : "New event" }));
    const saveBtn = h("button", "ev-primary", { type: "button" });
    saveBtn.appendChild(h("span", "ev-primary-label", { text: existing ? "Save" : "Create" }));
    saveBtn.appendChild(h("span", "ev-spinner", { "aria-hidden": "true" }));
    head.appendChild(saveBtn);
    s.panel.appendChild(head);

    const body = h("div", "ev-sheet-body");
    s.panel.appendChild(body);

    // Live preview — the card exactly as the group will see it.
    const preview = h("div", "ev-preview");
    body.appendChild(preview);

    const titleIn = h("input", "ev-title-input", { type: "text", maxlength: "100", placeholder: "Event name", "aria-label": "Event name", autocomplete: "off" });
    titleIn.value = st.title;
    const titleCount = h("span", "ev-counter");
    const titleWrap = h("div", "ev-field ev-field-title");
    titleWrap.appendChild(titleIn);
    titleWrap.appendChild(titleCount);
    body.appendChild(titleWrap);

    // WHEN
    const when = section(body, "When");
    const startRow = h("div", "ev-dt-row");
    startRow.appendChild(h("span", "ev-dt-label", { text: "Starts" }));
    const startDate = h("button", "ev-dt-date", { type: "button" });
    const startTime = h("input", "ev-dt-time", { type: "time", "aria-label": "Start time" });
    startRow.appendChild(startDate);
    startRow.appendChild(startTime);
    when.appendChild(startRow);

    const endToggle = h("button", "ev-add-end", { type: "button" });
    const endRow = h("div", "ev-dt-row ev-end-row");
    endRow.appendChild(h("span", "ev-dt-label", { text: "Ends" }));
    const endDate = h("button", "ev-dt-date", { type: "button" });
    const endTime = h("input", "ev-dt-time", { type: "time", "aria-label": "End time" });
    const endClear = h("button", "ev-dt-clear", { type: "button", "aria-label": "Remove end time", html: window.sfIcon("close") });
    endRow.appendChild(endDate);
    endRow.appendChild(endTime);
    endRow.appendChild(endClear);
    const endWrap = h("div", "ev-collapse");
    const endInner = h("div", "ev-collapse-in");
    endInner.appendChild(endRow);
    endWrap.appendChild(endInner);
    when.appendChild(endWrap);
    when.appendChild(endToggle);

    const quick = h("div", "ev-quick");
    quickTimes().forEach(([label, ms]) => {
      quick.appendChild(h("button", "ev-chip ghost", {
        type: "button", text: label,
        onclick: () => {
          const dur = st.endMs ? st.endMs - st.startMs : 0;
          st.startMs = ms;
          if (dur) st.endMs = ms + dur;
          update();
        },
      }));
    });
    when.appendChild(quick);
    const whenHint = h("div", "ev-hint");
    when.appendChild(whenHint);

    // WHERE
    const where = section(body, "Where");
    const placeIn = input(where, "Place name", 120, st.locationName, "location");
    const addrIn = input(where, "Address (optional)", 200, st.locationAddress, "globe");
    const locRow = h("div", "ev-loc-row");
    const useLoc = h("button", "ev-chip ghost", { type: "button", html: window.sfIcon("locationOn") + "<span>Use my current location</span>" });
    const pinned = h("span", "ev-pinned");
    locRow.appendChild(useLoc);
    locRow.appendChild(pinned);
    where.appendChild(locRow);

    // LOOK
    const lookSec = section(body, "Appearance");
    const looks = h("div", "ev-looks", { role: "radiogroup", "aria-label": "Appearance" });
    LOOKS.forEach((l) => {
      const b = h("button", "ev-look look-" + l.id, { type: "button", role: "radio" });
      b.dataset.look = l.id;
      b.appendChild(h("span", "ev-look-swatch", { html: window.sfIcon("check") }));
      b.appendChild(h("span", "ev-look-label", { text: l.label }));
      b.addEventListener("click", () => { st.appearance = l.id; update(); restartAnim(b, "ev-popa"); });
      looks.appendChild(b);
    });
    lookSec.appendChild(looks);

    // QUESTIONS
    const qSec = section(body, "Questions for guests", "Ask something — people answer with your buttons.");
    const qList = h("div", "ev-q-edit-list");
    qSec.appendChild(qList);
    const qTemplates = h("div", "ev-quick");
    [{ participation: true, text: "Are you coming?" }].concat(QUESTION_TEMPLATES).forEach((t) => {
      qTemplates.appendChild(h("button", "ev-chip ghost", {
        type: "button", html: window.sfIcon("add") + "<span></span>",
        onclick: () => {
          if (st.questions.length >= MAX_QUESTIONS) return;
          st.questions.push(t.participation ? participationQuestion()
            : { text: t.text, multi: !!t.multi, options: t.options.map((label) => ({ label, status: "" })) });
          drawQuestions(true);
          update();
        },
      }));
      qTemplates.lastChild.lastChild.textContent = t.text;
    });
    qSec.appendChild(qTemplates);
    const addQ = h("button", "ev-add-end", { type: "button", text: "+ Add your own question" });
    addQ.addEventListener("click", () => {
      if (st.questions.length >= MAX_QUESTIONS) return;
      st.questions.push({ text: "", multi: false, options: [{ label: "", status: "" }, { label: "", status: "" }] });
      drawQuestions(true);
      update();
      const inputs = qList.querySelectorAll(".ev-q-text");
      if (inputs.length) inputs[inputs.length - 1].focus();
    });
    qSec.appendChild(addQ);

    function drawQuestions(animateLast) {
      qList.replaceChildren();
      st.questions.forEach((q, qi) => {
        const box = h("div", "ev-q-edit" + (animateLast && qi === st.questions.length - 1 ? " enter" : ""));
        const top = h("div", "ev-q-edit-top");
        const t = h("input", "ev-q-text", { type: "text", maxlength: "140", placeholder: "Question", "aria-label": "Question " + (qi + 1) });
        t.value = q.text;
        t.addEventListener("input", () => { q.text = t.value; update(); });
        top.appendChild(t);
        top.appendChild(h("button", "ev-dt-clear", {
          type: "button", "aria-label": "Remove question", html: window.sfIcon("deleteOutline"),
          onclick: () => { st.questions.splice(qi, 1); drawQuestions(false); update(); },
        }));
        box.appendChild(top);
        const opts = h("div", "ev-q-opts");
        q.options.forEach((o, oi) => {
          const row = h("div", "ev-q-opt");
          row.appendChild(h("span", "ev-q-dot" + (q.multi ? " multi" : "")));
          const oin = h("input", null, { type: "text", maxlength: "40", placeholder: "Answer " + (oi + 1), "aria-label": "Answer " + (oi + 1) });
          oin.value = o.label;
          oin.addEventListener("input", () => { o.label = oin.value; update(); });
          oin.addEventListener("keydown", (e) => {
            if (e.key === "Enter") {
              e.preventDefault();
              if (oi === q.options.length - 1 && q.options.length < MAX_OPTIONS) {
                q.options.push({ label: "", status: "" });
                drawQuestions(false);
                const rows = qList.children[qi].querySelectorAll(".ev-q-opt input");
                rows[rows.length - 1].focus();
              } else {
                const rows = qList.children[qi].querySelectorAll(".ev-q-opt input");
                if (rows[oi + 1]) rows[oi + 1].focus();
              }
            }
          });
          row.appendChild(oin);
          // The button's value: Participating, Not participating, or No value.
          // "Maybe" from older events stays on the buttons that have it.
          const vals = h("div", "ev-q-val", { role: "radiogroup", "aria-label": "Value of answer " + (oi + 1) });
          const choices = [["going", "Participating"], ["cant", "Not participating"]];
          if (o.status === "maybe") choices.push(["maybe", "Maybe"]);
          choices.push(["", "No value"]);
          choices.forEach(([v, label]) => {
            const on = (o.status || "") === v;
            const b = h("button", "ev-q-valbtn" + (on ? " on " + (v || "none") : ""), { type: "button", role: "radio", "aria-checked": String(on), text: label });
            b.addEventListener("click", () => { o.status = v; drawQuestions(false); update(); });
            vals.appendChild(b);
          });
          if (q.options.length > MIN_OPTIONS) {
            row.appendChild(h("button", "ev-dt-clear", {
              type: "button", "aria-label": "Remove answer", html: window.sfIcon("close"),
              onclick: () => { q.options.splice(oi, 1); drawQuestions(false); update(); },
            }));
          }
          opts.appendChild(row);
          opts.appendChild(vals);
        });
        box.appendChild(opts);
        const foot = h("div", "ev-q-edit-foot");
        if (q.options.length < MAX_OPTIONS) {
          foot.appendChild(h("button", "ev-link small", {
            type: "button", text: "+ Add answer",
            onclick: () => {
              q.options.push({ label: "", status: "" });
              drawQuestions(false);
              const rows = qList.children[qi].querySelectorAll(".ev-q-opt input");
              rows[rows.length - 1].focus();
            },
          }));
        }
        const multi = h("button", "ev-toggle" + (q.multi ? " on" : ""), { type: "button", role: "switch", "aria-checked": String(!!q.multi) });
        multi.appendChild(h("span", "ev-toggle-track", { html: "<i></i>" }));
        multi.appendChild(h("span", null, { text: "Several answers" }));
        multi.addEventListener("click", () => { q.multi = !q.multi; drawQuestions(false); update(); });
        foot.appendChild(multi);
        box.appendChild(foot);
        qList.appendChild(box);
      });
      qTemplates.hidden = st.questions.length > 0;
      addQ.hidden = st.questions.length >= MAX_QUESTIONS;
      addQ.textContent = st.questions.length ? "+ Add another question" : "+ Add your own question";
    }
    drawQuestions(false);

    // MORE
    const moreBtn = h("button", "ev-more", { type: "button", "aria-expanded": "false" });
    moreBtn.appendChild(h("span", null, { text: "More options" }));
    moreBtn.appendChild(ico("chevronDown", "ev-more-chev"));
    body.appendChild(moreBtn);
    const more = h("div", "ev-collapse");
    const moreIn = h("div", "ev-collapse-in");
    more.appendChild(moreIn);
    body.appendChild(more);

    const descSec = section(moreIn, "Description");
    const descIn = h("textarea", "ev-textarea", { maxlength: "1000", rows: "3", placeholder: "What's this about?", "aria-label": "Description" });
    descIn.value = st.description;
    const descCount = h("span", "ev-counter");
    const descWrap = h("div", "ev-field");
    descWrap.appendChild(descIn);
    descWrap.appendChild(descCount);
    descSec.appendChild(descWrap);

    const remSec = section(moreIn, "Remind members", "Everyone in the group gets these, unless they said they can't go.");
    const remChips = h("div", "ev-chips");
    OFFSETS.forEach((off) => {
      const c = h("button", "ev-chip", { type: "button", text: reminderLabel(off) });
      c.dataset.off = String(off);
      c.addEventListener("click", () => {
        if (st.reminders.has(off)) st.reminders.delete(off);
        else if (st.reminders.size >= MAX_REMINDERS) { restartAnim(remChips, "ev-shakea"); flashHint(remHint, "Up to " + MAX_REMINDERS + " reminders"); return; }
        else st.reminders.add(off);
        restartAnim(c, "ev-popa");
        update();
      });
      remChips.appendChild(c);
    });
    remSec.appendChild(remChips);
    const remHint = h("div", "ev-hint");
    remSec.appendChild(remHint);

    const alarmSec = section(moreIn, "My alarm", "Only for you. It rings on your phone and in this browser.");
    const alarmChips = h("div", "ev-chips");
    ALARM_CHOICES.forEach((off) => {
      const c = h("button", "ev-chip", { type: "button", text: alarmLabel(off) });
      c.dataset.off = String(off);
      c.addEventListener("click", () => { st.alarm = off; restartAnim(c, "ev-popa"); update(); });
      alarmChips.appendChild(c);
    });
    alarmSec.appendChild(alarmChips);

    const err = h("div", "ev-error", { role: "alert" });
    body.appendChild(err);

    // Wiring
    function setMore(open) {
      more.classList.toggle("open", open);
      moreBtn.classList.toggle("open", open);
      moreBtn.setAttribute("aria-expanded", String(open));
      moreBtn.firstChild.textContent = open ? "Fewer options" : "More options";
    }
    setMore(!!existing);
    moreBtn.addEventListener("click", () => setMore(!more.classList.contains("open")));

    titleIn.addEventListener("input", () => { st.title = titleIn.value; update(); });
    titleIn.addEventListener("keydown", (e) => { if (e.key === "Enter") { e.preventDefault(); placeIn.focus(); } });
    placeIn.addEventListener("input", () => { st.locationName = placeIn.value; update(); });
    addrIn.addEventListener("input", () => { st.locationAddress = addrIn.value; update(); });
    descIn.addEventListener("input", () => {
      st.description = descIn.value;
      descIn.style.height = "auto";
      descIn.style.height = Math.min(280, descIn.scrollHeight) + "px";
      update();
    });

    startDate.addEventListener("click", () => openCalendar(startDate, st.startMs, existing ? Math.min(Date.now(), st.startMs) : Date.now(), (y, m, d) => {
      const dur = st.endMs ? st.endMs - st.startMs : 0;
      st.startMs = withDate(st.startMs, y, m, d);
      if (dur) st.endMs = st.startMs + dur; // the end travels with the start
      update();
    }));
    startTime.addEventListener("change", () => {
      const dur = st.endMs ? st.endMs - st.startMs : 0;
      st.startMs = withTime(st.startMs, startTime.value);
      if (dur) st.endMs = st.startMs + dur;
      update();
    });
    endToggle.addEventListener("click", () => { st.endMs = st.startMs + 2 * HOUR; update(); endTime.focus(); });
    endClear.addEventListener("click", () => { st.endMs = null; update(); });
    endDate.addEventListener("click", () => openCalendar(endDate, st.endMs || st.startMs, st.startMs, (y, m, d) => {
      st.endMs = withDate(st.endMs || st.startMs, y, m, d);
      update();
    }));
    endTime.addEventListener("change", () => { st.endMs = withTime(st.endMs || st.startMs, endTime.value); update(); });

    useLoc.addEventListener("click", async () => {
      if (!window.Shares || !window.Shares.currentPosition) { E.toast("Location isn't available here"); return; }
      useLoc.disabled = true;
      useLoc.classList.add("busy");
      try {
        const pos = await window.Shares.currentPosition();
        st.lat = pos.lat;
        st.lon = pos.lon;
        let label = "";
        try { label = await window.Shares.describe(pos.lat, pos.lon); } catch (_) {}
        if (!st.locationName && label) { st.locationName = label.slice(0, 120); placeIn.value = st.locationName; }
        update();
      } catch (e2) {
        E.toast((e2 && e2.message) || "Couldn't get your location");
      } finally {
        useLoc.disabled = false;
        useLoc.classList.remove("busy");
      }
    });

    function valid() {
      if (!st.title.trim()) return "Give the event a name.";
      if (!existing && st.startMs <= Date.now()) return "That time has already passed.";
      if (st.endMs && st.endMs <= st.startMs) return "It ends before it starts.";
      for (let i = 0; i < st.questions.length; i++) {
        const q = st.questions[i];
        const filled = q.options.map((o) => o.label.trim()).filter(Boolean);
        const blank = !q.text.trim() && !filled.length;
        if (blank) continue; // an untouched question is simply left out
        if (!q.text.trim()) return "Question " + (i + 1) + " needs some text.";
        if (filled.length < MIN_OPTIONS) return "Question " + (i + 1) + " needs at least two answers.";
        if (new Set(filled.map((l) => l.toLowerCase())).size !== filled.length) return "Question " + (i + 1) + " has the same answer twice.";
      }
      return "";
    }

    let lastPreviewLook = null;
    function update() {
      // Preview: rebuilt, but the look crossfades rather than snapping.
      const pev = {
        id: existing ? existing.id : "preview",
        title: st.title.trim() || "Event name",
        at: String(st.startMs),
        endAt: st.endMs ? String(st.endMs) : null,
        locationName: st.locationName.trim(),
        appearance: st.appearance,
        cancelled: false,
        rsvp: existing ? existing.rsvp : {},
        questions: st.questions.filter((q) => q.text.trim()),
      };
      const card = buildCard(chat.id, pev, "preview");
      if (lastPreviewLook && lastPreviewLook !== st.appearance) card.classList.add("ev-lookswap");
      lastPreviewLook = st.appearance;
      preview.replaceChildren(card);

      titleCount.textContent = st.title.length >= 80 ? st.title.length + "/100" : "";
      descCount.textContent = st.description.length >= 850 ? st.description.length + "/1000" : "";
      startDate.textContent = relDay(st.startMs) === fmtShortDay(st.startMs) ? fmtShortDay(st.startMs) : relDay(st.startMs) + " · " + fmtShortDay(st.startMs);
      startTime.value = toTimeValue(st.startMs);
      const hasEnd = !!st.endMs;
      endWrap.classList.toggle("open", hasEnd);
      endToggle.hidden = hasEnd;
      endToggle.textContent = "+ Add end time";
      if (hasEnd) {
        endDate.textContent = sameDay(st.endMs, st.startMs) ? "Same day" : fmtShortDay(st.endMs);
        endTime.value = toTimeValue(st.endMs);
      }
      const v = valid();
      const timeProblem = v && v !== "Give the event a name." ? v : "";
      whenHint.textContent = timeProblem || (hasEnd && st.endMs > st.startMs ? "Lasts " + durationText(st.endMs - st.startMs) : relStart(st.startMs));
      whenHint.classList.toggle("bad", !!timeProblem);

      pinned.replaceChildren();
      if (st.lat != null && st.lon != null) {
        pinned.appendChild(h("span", null, { text: "Pinned " + st.lat.toFixed(4) + ", " + st.lon.toFixed(4) }));
        pinned.appendChild(h("button", "ev-dt-clear", {
          type: "button", "aria-label": "Remove pin", html: window.sfIcon("close"),
          onclick: () => { st.lat = null; st.lon = null; update(); },
        }));
      }
      looks.querySelectorAll(".ev-look").forEach((b) => {
        const on = b.dataset.look === st.appearance;
        b.classList.toggle("on", on);
        b.setAttribute("aria-checked", String(on));
      });
      remChips.querySelectorAll(".ev-chip").forEach((c) => c.classList.toggle("on", st.reminders.has(Number(c.dataset.off))));
      alarmChips.querySelectorAll(".ev-chip").forEach((c) => c.classList.toggle("on", String(st.alarm) === c.dataset.off));
      saveBtn.disabled = !!v || saving;
    }

    async function save() {
      const v = valid();
      if (v) { showError(v); return; }
      saving = true;
      saveBtn.classList.add("busy");
      update();
      err.textContent = "";
      const before = new Set(eventsOf(chat.id).map((e) => e.id));
      const payload = {
        groupId: chat.id,
        title: st.title.trim(),
        at: String(st.startMs),
        endAt: st.endMs ? String(st.endMs) : "",
        description: st.description.trim(),
        locationName: st.locationName.trim(),
        locationAddress: st.locationAddress.trim(),
        appearance: st.appearance,
        reminders: Array.from(st.reminders),
        questions: st.questions
          .filter((q) => q.text.trim())
          .map((q) => {
            const out = {
              text: q.text.trim(), multi: !!q.multi,
              options: q.options.filter((o) => o.label.trim()).map((o) => {
                const opt = { label: o.label.trim(), status: o.status || "" };
                if (o.id) opt.id = o.id;
                return opt;
              }),
            };
            if (q.id) out.id = q.id;
            return out;
          }),
      };
      if (st.lat != null && st.lon != null) { payload.lat = st.lat; payload.lon = st.lon; }
      else { payload.lat = null; payload.lon = null; }
      if (existing) payload.eventId = existing.id;
      try {
        const d = await E.api.postAuth(existing ? "/groups/events/update" : "/groups/events/add", payload);
        const list = Array.isArray(d && d.events) ? d.events : [];
        let saved = existing ? list.find((e) => e.id === existing.id) : list.find((e) => !before.has(e.id));
        if (!saved && !existing) saved = list.slice().sort((a, b) => String(b.createdAt || "").localeCompare(String(a.createdAt || "")))[0];
        if (saved) recentLocal.set(saved.id, Date.now());
        setChatEvents(chat.id, list);
        if (d) applyGroupFields(chat, d);
        if (saved && (existing ? (alarmOf(saved.id) || {}).offset !== st.alarm : st.alarm != null)) setAlarm(saved.id, chat.id, st.alarm, true);
        saving = false;
        s.close(true);
        E.toast(existing ? "Event updated" : "Event created");
        if (st.alarm != null) ensureNotifications(false);
      } catch (e3) {
        saving = false;
        saveBtn.classList.remove("busy");
        showError((e3 && e3.message) || "Couldn't save the event. Check your connection and try again.");
        update();
      }
    }
    function showError(msg) {
      err.textContent = msg;
      restartAnim(err, "ev-shakea");
    }
    saveBtn.addEventListener("click", save);
    s.panel.addEventListener("keydown", (e) => {
      if ((e.ctrlKey || e.metaKey) && e.key === "Enter") { e.preventDefault(); save(); }
    });

    update();
    setTimeout(() => { if (!existing) titleIn.focus(); }, 220);
  }

  function relStart(ms) {
    const diff = ms - Date.now();
    if (diff <= 0) return "";
    if (diff < HOUR) return "Starts in " + plural(Math.max(1, Math.round(diff / MIN)), "minute");
    if (diff < DAY) return "Starts in " + plural(Math.round(diff / HOUR), "hour");
    return "Starts in " + plural(Math.round(diff / DAY), "day");
  }

  function section(parent, title, sub) {
    const s = h("section", "ev-sec");
    s.appendChild(h("div", "ev-sec-title", { text: title }));
    if (sub) s.appendChild(h("div", "ev-sec-sub", { text: sub }));
    parent.appendChild(s);
    return s;
  }
  function input(parent, placeholder, max, value, icon) {
    const wrap = h("label", "ev-input");
    wrap.appendChild(ico(icon));
    const i = h("input", null, { type: "text", maxlength: String(max), placeholder, autocomplete: "off" });
    i.value = value || "";
    wrap.appendChild(i);
    parent.appendChild(wrap);
    return i;
  }
  function flashHint(node, text) {
    node.textContent = text;
    node.classList.add("bad");
    clearTimeout(node._t);
    node._t = setTimeout(() => { node.textContent = ""; node.classList.remove("bad"); }, 2200);
  }

  function applyGroupFields(chat, d) {
    if (!chat || !d) return;
    if (d.creator) chat.creator = d.creator;
    if (typeof d.adminOnly === "boolean") chat.adminOnly = d.adminOnly;
    if (Array.isArray(d.participants)) chat.participants = d.participants;
  }

  // ─── Details ─────────────────────────────────────────────────────────────

  let details = null; // { s, chatId, eventId, render }

  function openDetails(chatId, eventId) {
    const hit = find(eventId);
    if (!hit) { E.toast("This event isn't available anymore"); return; }
    if (details) details.s.close(true);
    const s = sheet({ cls: "ev-details", label: hit.ev.title || "Event", onClose: () => { if (details && details.s === s) details = null; } });
    const d = { s, chatId: hit.chatId, eventId, sig: null };
    details = d;

    function render() {
      const cur = find(eventId);
      if (!cur) {
        E.toast("This event was removed");
        s.close(true);
        return;
      }
      const ev = cur.ev;
      const chat = chatOf(cur.chatId);
      const now = Date.now();
      const st = stateAt(ev, now);
      const oldBody = s.panel.querySelector(".ev-sheet-body");
      const scroll = oldBody ? oldBody.scrollTop : 0;
      const first = !oldBody;
      s.panel.querySelectorAll(".ev-hero, .ev-sheet-body").forEach((n) => n.remove());
      d.sig = detailsSig(ev, st);

      // ── Hero ──
      const hero = h("div", "ev-hero look-" + lookOf(ev.appearance) + " st-" + st + (first ? " enter" : ""));
      hero.appendChild(h("div", "ev-card-glow"));
      if (st === "live") hero.appendChild(h("div", "ev-card-sheen"));
      const bar = h("div", "ev-hero-bar");
      bar.appendChild(h("button", "ev-glass-btn", { type: "button", "aria-label": "Close", html: window.sfIcon("close"), onclick: () => s.close() }));
      bar.appendChild(h("span", "ev-flex"));
      if (canManage(chat, ev) && st !== "cancelled" && st !== "ended") {
        bar.appendChild(h("button", "ev-glass-btn wide", { type: "button", text: "Edit", onclick: () => { s.close(true); openEditor(cur.chatId, ev.id); } }));
      }
      const moreBtn = h("button", "ev-glass-btn", { type: "button", "aria-label": "More", html: window.sfIcon("moreHoriz") });
      moreBtn.addEventListener("click", () => openMenu(moreBtn, [
        { icon: "contentCopy", label: "Copy details", fn: () => copyDetails(cur.chatId, ev) },
        { icon: "download", label: "Download calendar file (.ics)", fn: () => downloadIcs(cur.chatId, ev) },
        { icon: "globe", label: "Add to Google Calendar", fn: () => window.open(googleCalUrl(cur.chatId, ev), "_blank", "noopener") },
        ev.locationName || (ev.lat != null) ? { icon: "locationOn", label: "Open in Maps", fn: () => window.open(mapsUrl(ev), "_blank", "noopener") } : null,
        canRemove(chat, ev) ? { icon: "deleteOutline", label: "Delete event", danger: true, fn: () => removeEvent(cur.chatId, ev) } : null,
      ]));
      bar.appendChild(moreBtn);
      hero.appendChild(bar);
      const heroBody = h("div", "ev-hero-body");
      heroBody.appendChild(badge(st));
      heroBody.appendChild(h("h2", "ev-hero-title" + (st === "cancelled" ? " struck" : ""), { text: ev.title || "Untitled event" }));
      heroBody.appendChild(h("div", "ev-hero-sub", { text: "in " + groupName(cur.chatId) }));
      heroBody.appendChild(heroClock(ev, st));
      hero.appendChild(heroBody);
      s.panel.appendChild(hero);

      // ── Body ──
      const body = h("div", "ev-sheet-body" + (first ? " enter" : ""));
      const info = h("div", "ev-info");
      info.appendChild(infoRow("schedule", fmtDay(startOf(ev)), timeRange(ev) + (st === "upcoming" || st === "soon" ? " · " + relStart(startOf(ev)).replace("Starts in", "in") : "")));
      if (ev.locationName || ev.locationAddress || ev.lat != null) {
        const r = infoRow("locationOn", ev.locationName || "Location", ev.locationAddress || "Open in Maps", () => window.open(mapsUrl(ev), "_blank", "noopener"));
        r.appendChild(ico("northEast", "ev-info-go"));
        info.appendChild(r);
      }
      const byRow = h("div", "ev-info-row");
      byRow.appendChild(E.userAvatar(ev.createdBy || "?", "ev-info-av"));
      const byCol = h("div", "ev-info-col");
      byCol.appendChild(h("div", "ev-info-title", { text: "Created by" }));
      byCol.appendChild(h("div", "ev-info-sub", { text: (ev.createdBy ? nm(ev.createdBy) : "someone") + (String(ev.createdBy || "").toLowerCase() === meLc() ? " (you)" : "") }));
      byRow.appendChild(byCol);
      info.appendChild(byRow);
      body.appendChild(info);

      if (ev.description) {
        const about = section(body, "About");
        const p = h("div", "ev-about");
        if (E.linkify) E.linkify(p, ev.description); else p.textContent = ev.description;
        about.appendChild(p);
        if (ev.description.length > 320) {
          p.classList.add("clamped");
          const more = h("button", "ev-link", { type: "button", text: "Show more" });
          more.addEventListener("click", () => { p.classList.remove("clamped"); more.remove(); });
          about.appendChild(more);
        }
      }

      if (!isOver(st)) {
        const going = section(body, "Are you going?");
        going.appendChild(segmented(cur.chatId, ev, true));
        const note = h("div", "ev-sec-sub ev-rsvp-note");
        note.textContent = rsvpOf(ev) === "cant" ? "You won't get reminders for this event." : "";
        going.appendChild(note);
      }

      if (questionsOf(ev).length) {
        const qs = section(body, questionsOf(ev).length === 1 ? "Question" : "Questions");
        questionsOf(ev).forEach((q) => qs.appendChild(questionCard(cur.chatId, ev, q, isOver(st))));
      }

      const who = section(body, "Who's coming");
      who.appendChild(guestList(cur.chatId, ev));

      const rem = section(body, "Reminders");
      const offs = (ev.reminders || []).slice().sort((a, b) => b - a);
      rem.appendChild(h("div", "ev-rem-line", {
        text: offs.length ? "Members are reminded " + offs.map((o) => offsetText(o) + " before").join(", ") + ", and when it starts." : "Members are notified when it starts.",
      }));

      if (!isOver(st)) {
        const al = section(body, "My alarm", "Only for you. Your phone rings like an alarm clock; this browser rings while Alline is open and notifies you when it's closed.");
        const chips = h("div", "ev-chips");
        const mine = alarmOf(ev.id);
        ALARM_CHOICES.forEach((off) => {
          const fireAt = off == null ? 0 : startOf(ev) - off * MIN;
          const past = off != null && fireAt <= now;
          const c = h("button", "ev-chip" + ((mine ? mine.offset : null) === off ? " on" : ""), { type: "button", text: alarmLabel(off) });
          if (past) c.disabled = true;
          c.addEventListener("click", () => {
            setAlarm(ev.id, cur.chatId, off);
            if (off == null) E.toast("Alarm off");
            else { E.toast("Alarm set for " + fmtShortDay(fireAt) + ", " + fmtTime(fireAt)); ensureNotifications(false); }
            render();
          });
          chips.appendChild(c);
        });
        al.appendChild(chips);
        if (mine) {
          const fa = startOf(ev) - mine.offset * MIN;
          al.appendChild(h("div", "ev-alarm-line", { html: window.sfIcon("bellFill") + "<span></span>" }));
          al.lastChild.lastChild.textContent = "Rings " + dayPhrase(fa) + " at " + fmtTime(fa);
        }
        al.appendChild(notificationCard());
      }

      const cal = section(body, "Add to calendar", "Your calendar app can ring an alarm even with the browser closed.");
      const calRow = h("div", "ev-cal-actions");
      calRow.appendChild(h("button", "ev-btn", { type: "button", html: window.sfIcon("download") + "<span>Calendar file (.ics)</span>", onclick: () => downloadIcs(cur.chatId, ev) }));
      calRow.appendChild(h("button", "ev-btn", { type: "button", html: window.sfIcon("globe") + "<span>Google Calendar</span>", onclick: () => window.open(googleCalUrl(cur.chatId, ev), "_blank", "noopener") }));
      cal.appendChild(calRow);

      if (canManage(chat, ev) && !isOver(st)) {
        const danger = h("div", "ev-danger");
        danger.appendChild(h("button", "ev-btn danger", { type: "button", text: "Cancel event", onclick: () => cancelEvent(cur.chatId, ev) }));
        body.appendChild(danger);
      } else if (canRemove(chat, ev) && isOver(st)) {
        const danger = h("div", "ev-danger");
        danger.appendChild(h("button", "ev-btn danger", { type: "button", text: "Delete event", onclick: () => removeEvent(cur.chatId, ev) }));
        body.appendChild(danger);
      }

      s.panel.appendChild(body);
      body.scrollTop = scroll;
    }

    d.render = render;
    d.patch = () => {
      const cur = find(eventId);
      if (!cur) return render();
      const st = stateAt(cur.ev, Date.now());
      const sig = detailsSig(cur.ev, st);
      if (sig !== d.sig) return render();
      // RSVP-only change: move the thumb, update counts and the guest list.
      const seg = s.panel.querySelector(".ev-seg");
      if (seg) patchSegmented(seg, cur.ev);
      const note = s.panel.querySelector(".ev-rsvp-note");
      if (note) note.textContent = rsvpOf(cur.ev) === "cant" ? "You won't get reminders for this event." : "";
      const list = s.panel.querySelector(".ev-guests");
      if (list) list.replaceWith(guestList(cur.chatId, cur.ev));
      s.panel.querySelectorAll(".ev-question").forEach((node) => {
        const q = questionsOf(cur.ev).find((x) => x.id === node.dataset.q);
        if (q) patchQuestion(node, cur.chatId, cur.ev, q);
      });
    };
    render();
  }

  function detailsSig(ev, st) {
    return structSig(ev, st) + "\u0001" + ev.description + ev.locationAddress + (ev.reminders || []).join(",") + ev.lat + ev.lon +
      JSON.stringify(questionsOf(ev).map((q) => [q.id, q.text, q.multi, q.options.map((o) => o.id + o.label)]));
  }

  /** One question, answered by tapping the creator's buttons. */
  function questionCard(chatId, ev, q, closed) {
    const box = h("div", "ev-question" + (closed ? " closed" : ""));
    box.dataset.q = q.id;
    const head = h("div", "ev-question-head");
    head.appendChild(h("div", "ev-question-text", { text: q.text }));
    head.appendChild(h("div", "ev-question-kind", { text: closed ? "Closed" : q.multi ? "Choose any" : "Choose one" }));
    box.appendChild(head);
    const opts = h("div", "ev-answers", { role: q.multi ? "group" : "radiogroup", "aria-label": q.text });
    q.options.forEach((o) => {
      const b = h("button", "ev-answer", { type: "button", role: q.multi ? "checkbox" : "radio" });
      b.dataset.opt = o.id;
      if (closed) b.disabled = true;
      b.appendChild(h("span", "ev-answer-fill"));
      b.appendChild(h("span", "ev-answer-mark", { html: window.sfIcon("check") }));
      b.appendChild(h("span", "ev-answer-label", { text: o.label }));
      b.appendChild(h("span", "ev-answer-faces"));
      b.appendChild(h("span", "ev-answer-count"));
      b.addEventListener("click", () => {
        restartAnim(b, "ev-popa");
        const mine = myAnswer(ev, q.id);
        const cur = find(ev.id);
        const live = cur ? myAnswer(cur.ev, q.id) : mine;
        let next;
        if (q.multi) next = live.includes(o.id) ? live.filter((x) => x !== o.id) : live.concat([o.id]);
        else next = live.length === 1 && live[0] === o.id ? [] : [o.id];
        answerQuestion(chatId, ev.id, q.id, next);
      });
      opts.appendChild(b);
    });
    box.appendChild(opts);
    box.appendChild(h("div", "ev-question-foot"));
    patchQuestion(box, chatId, ev, q);
    return box;
  }
  function patchQuestion(box, chatId, ev, q) {
    const { counts, who, people } = tally(ev, q);
    const mine = myAnswer(ev, q.id);
    const max = Math.max(1, ...Object.values(counts));
    box.querySelectorAll(".ev-answer").forEach((b) => {
      const id = b.dataset.opt;
      const on = mine.includes(id);
      b.classList.toggle("on", on);
      b.setAttribute("aria-checked", String(on));
      b.querySelector(".ev-answer-count").textContent = counts[id] ? String(counts[id]) : "";
      b.querySelector(".ev-answer-fill").style.transform = "scaleX(" + (counts[id] ? counts[id] / max : 0) + ")";
      const f = b.querySelector(".ev-answer-faces");
      f.replaceChildren();
      (who[id] || []).slice(0, 3).forEach((u) => { const a = E.userAvatar(u, "ev-face"); a.title = nm(u); f.appendChild(a); });
    });
    box.querySelector(".ev-question-foot").textContent =
      people ? plural(people, "person") .replace("persons", "people") + " answered" + (mine.length ? "" : " · you haven't yet") : "No answers yet";
  }

  const answerSeq = new Map();
  async function answerQuestion(chatId, eventId, questionId, optionIds) {
    const hit = find(eventId);
    if (!hit) return;
    const ev = hit.ev;
    const optimistic = Object.assign({}, ev, { answers: JSON.parse(JSON.stringify(ev.answers || {})) });
    const mine = Object.assign({}, optimistic.answers[meLc()] || {});
    if (optionIds.length) mine[questionId] = optionIds; else delete mine[questionId];
    if (Object.keys(mine).length) optimistic.answers[meLc()] = mine; else delete optimistic.answers[meLc()];
    haptic();
    upsert(chatId, optimistic);
    const key = eventId + ":" + questionId;
    const seq = (answerSeq.get(key) || 0) + 1;
    answerSeq.set(key, seq);
    try {
      const d = await E.api.postAuth("/groups/events/answer", { groupId: chatId, eventId, questionId, optionIds });
      if (answerSeq.get(key) !== seq) return;
      if (d && Array.isArray(d.events)) setChatEvents(chatId, d.events);
    } catch (e) {
      if (answerSeq.get(key) !== seq) return;
      upsert(chatId, ev);
      E.toast((e && e.message) || "Couldn't save your answer");
    }
  }

  function heroClock(ev, st) {
    const wrap = h("div", "ev-hero-clock");
    if (st === "cancelled") { wrap.appendChild(h("div", "ev-hero-state", { text: "This event was cancelled" })); return wrap; }
    if (st === "ended") { wrap.appendChild(h("div", "ev-hero-state", { text: "Ended " + dayPhrase(endOf(ev) || startOf(ev) + HOUR) })); return wrap; }
    if (st === "live") {
      const live = h("div", "ev-hero-live");
      live.appendChild(h("span", "ev-live-ring"));
      const txt = h("span", null, { text: "Happening now" });
      live.appendChild(txt);
      wrap.appendChild(live);
      const endsIn = h("div", "ev-hero-state small");
      wrap.appendChild(endsIn);
      const paint = (now) => {
        const e = endOf(ev) || startOf(ev) + HOUR;
        endsIn.textContent = e > now ? "Ends in " + durationText(e - now) : "";
        if (stateAt(ev, now) !== "live" && details) details.render();
      };
      paint(Date.now());
      onTick(wrap, paint);
      return wrap;
    }
    const tiles = h("div", "ev-units");
    const make = (label) => {
      const t = h("div", "ev-unit");
      const n = h("div", "ev-unit-n");
      t.appendChild(n);
      t.appendChild(h("div", "ev-unit-l", { text: label }));
      tiles.appendChild(t);
      return { t, n };
    };
    const dT = make("days"), hT = make("hours"), mT = make("min"), sT = make("sec");
    const paint = (now, animate) => {
      if (stateAt(ev, now) !== st) { if (details) details.render(); return; }
      const u = units(startOf(ev) - now);
      dT.t.hidden = u.d === 0;
      [[dT, String(u.d)], [hT, pad2(u.h)], [mT, pad2(u.m)], [sT, pad2(u.s)]].forEach(([tile, v]) => {
        if (tile.n.textContent !== v) {
          tile.n.textContent = v;
          if (animate) restartAnim(tile.n, "roll");
        }
      });
    };
    paint(Date.now(), false);
    onTick(tiles, (now) => paint(now, true));
    wrap.appendChild(tiles);
    return wrap;
  }

  function infoRow(icon, title, sub, onClick) {
    const r = h(onClick ? "button" : "div", "ev-info-row" + (onClick ? " link" : ""), onClick ? { type: "button" } : null);
    r.appendChild(h("span", "ev-info-ic", { html: window.sfIcon(icon) }));
    const col = h("div", "ev-info-col");
    col.appendChild(h("div", "ev-info-title", { text: title }));
    col.appendChild(h("div", "ev-info-sub", { text: sub }));
    r.appendChild(col);
    if (onClick) r.addEventListener("click", onClick);
    return r;
  }

  function guestList(chatId, ev) {
    const wrap = h("div", "ev-guests");
    const chat = chatOf(chatId);
    const members = chat && Array.isArray(chat.participants) ? chat.participants.map((p) => String(p).toLowerCase()) : [];
    const answered = new Set(Object.keys(ev.rsvp || {}));
    const groups = RSVP.map((st) => [RSVP_LABEL[st], usersWith(ev, st), st]);
    const noResp = members.filter((m) => !answered.has(m)).sort();
    if (noResp.length) groups.push(["No response", noResp, "none"]);

    const summary = h("button", "ev-guest-sum", { type: "button", "aria-expanded": "false" });
    summary.appendChild(faces(ev, 5));
    summary.appendChild(h("span", "ev-guest-sum-text", { text: rsvpSummary(ev) }));
    summary.appendChild(ico("chevronDown", "ev-more-chev"));
    wrap.appendChild(summary);

    const list = h("div", "ev-collapse");
    const inner = h("div", "ev-collapse-in");
    groups.forEach(([label, users, st]) => {
      if (!users.length) return;
      const g = h("div", "ev-guest-group st-" + st);
      g.appendChild(h("div", "ev-guest-head", { text: label + " · " + users.length }));
      users.forEach((u) => {
        const row = h("div", "ev-guest");
        row.appendChild(E.userAvatar(u, "ev-guest-av"));
        row.appendChild(h("span", "ev-guest-name", { text: nm(u) + (u === meLc() ? " (you)" : "") }));
        g.appendChild(row);
      });
      inner.appendChild(g);
    });
    if (!inner.childNodes.length) inner.appendChild(h("div", "ev-sec-sub", { text: "Nobody has answered yet." }));
    list.appendChild(inner);
    wrap.appendChild(list);
    summary.addEventListener("click", () => {
      const open = !list.classList.contains("open");
      list.classList.toggle("open", open);
      summary.classList.toggle("open", open);
      summary.setAttribute("aria-expanded", String(open));
    });
    return wrap;
  }

  // ─── Actions ─────────────────────────────────────────────────────────────

  const recentLocal = new Map(); // eventId → when I changed it (skip my own echo)
  const rsvpSeq = new Map();

  async function setRsvp(chatId, eventId, status) {
    const hit = find(eventId);
    if (!hit) return;
    const ev = hit.ev;
    const next = rsvpOf(ev) === status ? null : status; // tap the current answer to clear it
    const optimistic = Object.assign({}, ev, { rsvp: Object.assign({}, ev.rsvp) });
    if (next) optimistic.rsvp[meLc()] = next; else delete optimistic.rsvp[meLc()];
    haptic();
    upsert(chatId, optimistic);
    const seq = (rsvpSeq.get(eventId) || 0) + 1;
    rsvpSeq.set(eventId, seq);
    try {
      const d = await E.api.postAuth("/groups/events/rsvp", { groupId: chatId, eventId, status: next });
      if (rsvpSeq.get(eventId) !== seq) return; // a newer tap is in flight
      if (d && Array.isArray(d.events)) setChatEvents(chatId, d.events);
    } catch (e) {
      if (rsvpSeq.get(eventId) !== seq) return;
      upsert(chatId, ev); // roll back
      E.toast((e && e.message) || "Couldn't save your answer");
    }
  }

  async function cancelEvent(chatId, ev) {
    const ok = await E.confirm({
      title: "Cancel this event?",
      body: "“" + ev.title + "” will be marked cancelled for everyone. It stays in the conversation so people can see what happened.",
      confirmLabel: "Cancel event",
      cancelLabel: "Keep it",
      danger: true,
    });
    if (!ok) return;
    recentLocal.set(ev.id, Date.now());
    try {
      const d = await E.api.postAuth("/groups/events/cancel", { groupId: chatId, eventId: ev.id });
      if (d && Array.isArray(d.events)) setChatEvents(chatId, d.events);
      setAlarm(ev.id, chatId, null, true);
      E.toast("Event cancelled");
    } catch (e) {
      E.toast((e && e.message) || "Couldn't cancel the event");
    }
  }

  async function removeEvent(chatId, ev) {
    const ok = await E.confirm({
      title: "Delete this event?",
      body: "It will be removed for everyone. Its card in the chat will say it was removed.",
      confirmLabel: "Delete",
      danger: true,
    });
    if (!ok) return;
    recentLocal.set(ev.id, Date.now());
    try {
      const d = await E.api.postAuth("/groups/events/remove", { groupId: chatId, eventId: ev.id });
      setAlarm(ev.id, chatId, null, true);
      if (details && details.eventId === ev.id) details.s.close(true);
      if (d && Array.isArray(d.events)) setChatEvents(chatId, d.events);
      E.toast("Event deleted");
    } catch (e) {
      E.toast((e && e.message) || "Couldn't delete the event");
    }
  }

  function detailsText(chatId, ev) {
    const lines = [ev.title, fmtDay(startOf(ev)) + " · " + timeRange(ev)];
    const place = [ev.locationName, ev.locationAddress].filter(Boolean).join(", ");
    if (place) lines.push("📍 " + place);
    if (ev.description) lines.push("", ev.description);
    lines.push("", "— " + groupName(chatId) + " on Alline");
    return lines.join("\n");
  }
  async function copyDetails(chatId, ev) {
    const text = detailsText(chatId, ev);
    try { await navigator.clipboard.writeText(text); E.toast("Event details copied"); }
    catch (_) { E.toast("Couldn't copy"); }
  }

  function mapsUrl(ev) {
    if (typeof ev.lat === "number" && typeof ev.lon === "number") {
      return "https://www.google.com/maps/search/?api=1&query=" + ev.lat + "%2C" + ev.lon;
    }
    const q = [ev.locationName, ev.locationAddress].filter(Boolean).join(", ");
    return "https://www.google.com/maps/search/?api=1&query=" + encodeURIComponent(q);
  }

  // ─── Calendar export ─────────────────────────────────────────────────────

  function icsDate(ms) {
    return new Date(ms).toISOString().replace(/[-:]/g, "").replace(/\.\d{3}/, "");
  }
  function icsEscape(s) {
    return String(s || "").replace(/\\/g, "\\\\").replace(/;/g, "\\;").replace(/,/g, "\\,").replace(/\r?\n/g, "\\n");
  }
  /** RFC 5545 folding: lines of at most 75 octets, continuations start with a space. */
  function icsFold(line) {
    const bytes = new TextEncoder().encode(line);
    if (bytes.length <= 75) return line;
    const out = [];
    let cur = "", len = 0;
    for (const ch of line) {
      const n = new TextEncoder().encode(ch).length;
      if (len + n > (out.length ? 74 : 75)) { out.push(cur); cur = ""; len = 0; }
      cur += ch;
      len += n;
    }
    out.push(cur);
    return out.join("\r\n ");
  }
  function buildIcs(chatId, ev) {
    const start = startOf(ev);
    const end = endOf(ev) || start + HOUR;
    const desc = [ev.description, groupName(chatId) + " — Alline"].filter(Boolean).join("\n\n");
    const place = [ev.locationName, ev.locationAddress].filter(Boolean).join(", ");
    const alarmsFor = new Set();
    const mine = alarmOf(ev.id);
    if (mine) alarmsFor.add(mine.offset);
    (ev.reminders || []).slice(0, 2).forEach((o) => alarmsFor.add(o));
    if (!alarmsFor.size) alarmsFor.add(60);
    const lines = [
      "BEGIN:VCALENDAR",
      "VERSION:2.0",
      "PRODID:-//Alline//Events//EN",
      "CALSCALE:GREGORIAN",
      "METHOD:PUBLISH",
      "BEGIN:VEVENT",
      "UID:" + ev.id + "@allinechat.com",
      "DTSTAMP:" + icsDate(Date.now()),
      "DTSTART:" + icsDate(start),
      "DTEND:" + icsDate(end),
      "SUMMARY:" + icsEscape(ev.title),
    ];
    if (desc) lines.push("DESCRIPTION:" + icsEscape(desc));
    if (place) lines.push("LOCATION:" + icsEscape(place));
    if (typeof ev.lat === "number" && typeof ev.lon === "number") lines.push("GEO:" + ev.lat + ";" + ev.lon);
    lines.push("STATUS:" + (ev.cancelled ? "CANCELLED" : "CONFIRMED"));
    Array.from(alarmsFor).sort((a, b) => b - a).forEach((o) => {
      lines.push("BEGIN:VALARM", "ACTION:DISPLAY", "DESCRIPTION:" + icsEscape(ev.title), "TRIGGER:-PT" + o + "M", "END:VALARM");
    });
    lines.push("END:VEVENT", "END:VCALENDAR");
    return lines.map(icsFold).join("\r\n") + "\r\n";
  }
  function downloadIcs(chatId, ev) {
    const blob = new Blob([buildIcs(chatId, ev)], { type: "text/calendar;charset=utf-8" });
    const url = URL.createObjectURL(blob);
    const a = h("a", null, { href: url, download: (ev.title || "event").replace(/[^\w\- ]+/g, "").trim().slice(0, 60).replace(/\s+/g, "-") + ".ics" });
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 4000);
    E.toast("Calendar file downloaded");
  }
  function googleCalUrl(chatId, ev) {
    const start = startOf(ev);
    const end = endOf(ev) || start + HOUR;
    const p = new URLSearchParams({
      action: "TEMPLATE",
      text: ev.title || "Event",
      dates: icsDate(start) + "/" + icsDate(end),
      details: [ev.description, groupName(chatId) + " — Alline"].filter(Boolean).join("\n\n"),
      location: [ev.locationName, ev.locationAddress].filter(Boolean).join(", "),
    });
    return "https://calendar.google.com/calendar/render?" + p.toString();
  }

  // ─── Group profile panel ─────────────────────────────────────────────────

  let profileTarget = null; // { wrap, chatId }

  function renderProfileSection(wrap, chat, addBtn) {
    if (!wrap || !chat) return;
    profileTarget = { wrap, chatId: chat.id, addBtn };
    if (addBtn) addBtn.hidden = !canCreate(chat);
    wrap.replaceChildren();
    const now = Date.now();
    const all = eventsOf(chat.id).slice();
    const live = all.filter((e) => !isOver(stateAt(e, now))).sort((a, b) => startOf(a) - startOf(b));
    const past = all.filter((e) => isOver(stateAt(e, now))).sort((a, b) => startOf(b) - startOf(a));
    if (!all.length) {
      const empty = h("div", "ev-pp-empty");
      empty.appendChild(ico("schedule"));
      empty.appendChild(h("div", "ev-pp-empty-title", { text: "No events yet" }));
      if (canCreate(chat)) {
        empty.appendChild(h("button", "ev-btn", { type: "button", text: "Plan something", onclick: () => openEditor(chat.id) }));
      }
      wrap.appendChild(empty);
      return;
    }
    live.forEach((ev) => wrap.appendChild(profileRow(chat.id, ev)));
    if (!live.length) wrap.appendChild(h("div", "ev-pp-none", { text: "Nothing coming up." }));
    if (past.length) {
      const t = h("button", "ev-pp-past", { type: "button", "aria-expanded": "false" });
      t.appendChild(h("span", null, { text: "Past events · " + past.length }));
      t.appendChild(ico("chevronDown", "ev-more-chev"));
      const box = h("div", "ev-collapse");
      const inner = h("div", "ev-collapse-in");
      past.forEach((ev) => inner.appendChild(profileRow(chat.id, ev)));
      box.appendChild(inner);
      t.addEventListener("click", () => {
        const open = !box.classList.contains("open");
        box.classList.toggle("open", open);
        t.classList.toggle("open", open);
        t.setAttribute("aria-expanded", String(open));
      });
      wrap.appendChild(t);
      wrap.appendChild(box);
    }
  }

  function profileRow(chatId, ev) {
    const now = Date.now();
    const st = stateAt(ev, now);
    const r = h("button", "ev-pp-row st-" + st, { type: "button" });
    const d = new Date(startOf(ev));
    const tile = h("span", "ev-pp-tile look-" + lookOf(ev.appearance));
    tile.appendChild(h("span", "ev-pp-mon", { text: d.toLocaleDateString([], { month: "short" }).toUpperCase() }));
    tile.appendChild(h("span", "ev-pp-day", { text: String(d.getDate()) }));
    r.appendChild(tile);
    const col = h("span", "ev-pp-col");
    col.appendChild(h("span", "ev-pp-title" + (st === "cancelled" ? " struck" : ""), { text: ev.title || "Event" }));
    col.appendChild(h("span", "ev-pp-sub", { text: relDay(startOf(ev)) + " · " + timeRange(ev) + (ev.locationName ? " · " + ev.locationName : "") }));
    r.appendChild(col);
    const pill = h("span", "ev-pp-pill st-" + st, { text: isOver(st) ? (st === "cancelled" ? "Cancelled" : "Ended") : st === "live" ? "Live" : shortCountdown(ev, now) });
    if (!isOver(st)) onTick(pill, (t) => { const s2 = stateAt(ev, t); pill.textContent = s2 === "live" ? "Live" : isOver(s2) ? "Ended" : shortCountdown(ev, t); });
    r.appendChild(pill);
    const mine = rsvpOf(ev);
    if (mine && !isOver(st)) r.appendChild(h("span", "ev-pp-mine st-" + mine, { title: "You: " + RSVP_LABEL[mine], html: window.sfIcon(RSVP_ICON[mine]) }));
    r.addEventListener("click", () => openDetails(chatId, ev.id));
    return r;
  }
  function shortCountdown(ev, now) {
    const diff = startOf(ev) - now;
    if (diff <= 0) return "Now";
    const u = units(diff);
    if (u.d) return u.d + "d " + u.h + "h";
    if (u.h) return u.h + "h " + u.m + "m";
    return Math.max(1, u.m) + " min";
  }

  // ─── Change fan-out ──────────────────────────────────────────────────────

  function changed(chatId, ids) {
    refreshCards(ids);
    refreshBanner();
    if (profileTarget && profileTarget.chatId === chatId && profileTarget.wrap.isConnected) {
      const chat = chatOf(chatId);
      if (chat) renderProfileSection(profileTarget.wrap, chat, profileTarget.addBtn);
    }
    if (details && ids && ids.has(details.eventId)) details.patch();
    schedule();
  }

  // ─── Reminders, alarms and notifications ─────────────────────────────────

  const remindersOn = () =>
    E.getPref("notifications::Allow Notifications", true) !== false &&
    E.getPref("notifications::Event reminders", true) !== false;

  // Fired keys persist, so a reload never repeats a reminder already shown.
  const FIRED_KEY = "alline.evFired";
  function firedMap() {
    try { return JSON.parse(localStorage.getItem(FIRED_KEY) || "{}") || {}; } catch (_) { return {}; }
  }
  function wasFired(key) { return !!firedMap()[key]; }
  function markFired(key) {
    const m = firedMap();
    const cutoff = Date.now() - 14 * DAY;
    for (const k in m) if (m[k] < cutoff) delete m[k];
    m[key] = Date.now();
    try { localStorage.setItem(FIRED_KEY, JSON.stringify(m)); } catch (_) {}
  }
  /** Only one open tab fires any given reminder. */
  function claim(key) {
    if (wasFired(key)) return Promise.resolve(false);
    if (navigator.locks && navigator.locks.request) {
      return navigator.locks.request("alline-ev:" + key, { ifAvailable: true }, async (lock) => {
        if (!lock || wasFired(key)) return false;
        markFired(key);
        return true;
      }).catch(() => false);
    }
    markFired(key);
    return Promise.resolve(true);
  }

  // Personal alarms: this browser only, keyed per account.
  const alarmsKey = () => "alline.evAlarms." + meLc();
  function alarms() {
    try { return JSON.parse(localStorage.getItem(alarmsKey()) || "{}") || {}; } catch (_) { return {}; }
  }
  function saveAlarms(a) { try { localStorage.setItem(alarmsKey(), JSON.stringify(a)); } catch (_) {} }
  function alarmOf(eventId) { return alarms()[eventId] || null; }
  function setAlarm(eventId, chatId, offset, quiet) {
    const a = alarms();
    if (offset == null) delete a[eventId]; else a[eventId] = { chatId, offset, snoozeUntil: 0 };
    saveAlarms(a);
    if (!quiet) schedule();
    else setTimeout(schedule, 0);
    // Saved to the account so the phone rings too, and so the server can
    // push this browser at the alarm time even while Alline is closed.
    E.api.postAuth("/events/alarm", { groupId: chatId, eventId, offset: offset == null ? null : offset })
      .then((r) => { if (r && Array.isArray(r.alarms)) applyServerAlarms(r.alarms); })
      .catch(() => { /* kept locally; the next sync reconciles */ });
  }
  /**
   * Replace local alarms with the account's, keeping snooze state where it
   * still applies. An event can ring more than once (the host's alarm plus
   * the person's own times): the first time is the one this page shows and
   * can snooze; the rest ride along in `more`.
   */
  function applyServerAlarms(list) {
    if (!Array.isArray(list)) return;
    const prev = alarms();
    const next = {};
    for (const a of list) {
      if (!a || !a.eventId || a.cancelled) continue;
      const off = Number(a.offset) || 0;
      const cur = next[a.eventId];
      if (cur) { if (cur.offset !== off && !cur.more.includes(off)) cur.more.push(off); continue; }
      const old = prev[a.eventId];
      next[a.eventId] = { chatId: a.chatId, offset: off, more: [], snoozeUntil: old && old.offset === off ? old.snoozeUntil || 0 : 0 };
    }
    saveAlarms(next);
    schedule();
    if (details) details.render();
  }
  function onAlarms(d) { if (d && Array.isArray(d.alarms)) applyServerAlarms(d.alarms); }

  /** Forget alarms for events that are gone or long over. */
  function pruneAlarms() {
    const a = alarms();
    let dirty = false;
    for (const id in a) {
      const hit = find(id);
      if (!hit) continue; // not loaded yet — never delete on missing data
      const end = endOf(hit.ev) || startOf(hit.ev) + HOUR;
      if (hit.ev.cancelled || Date.now() - end > DAY) { delete a[id]; dirty = true; }
    }
    if (dirty) saveAlarms(a);
  }

  function dueItems() {
    const items = [];
    const al = alarms();
    for (const [chatId, list] of byChat) {
      for (const ev of list) {
        if (ev.cancelled) continue;
        const s = startOf(ev);
        if (!s) continue;
        const offs = new Set((ev.reminders || []).concat([0]));
        for (const off of offs) {
          items.push({ kind: "reminder", chatId, ev, offset: off, fireAt: s - off * MIN, key: "r:" + ev.id + ":" + s + ":" + off });
        }
        const a = al[ev.id];
        if (a) {
          const fireAt = a.snoozeUntil || s - a.offset * MIN;
          items.push({ kind: "alarm", chatId, ev, offset: a.offset, fireAt, key: "a:" + ev.id + ":" + fireAt });
          for (const off of Array.isArray(a.more) ? a.more : []) {
            const at = s - off * MIN;
            items.push({ kind: "alarm", chatId, ev, offset: off, fireAt: at, key: "a:" + ev.id + ":" + at });
          }
        }
      }
    }
    return items;
  }

  let schedTimer = 0;
  const GRACE = 5 * MIN; // a tab that wakes up late still delivers, up to this late
  function schedule() {
    clearTimeout(schedTimer);
    if (!E) return;
    const now = Date.now();
    let next = Infinity;
    for (const it of dueItems()) if (it.fireAt > now && it.fireAt < next) next = it.fireAt;
    // Re-check at least every 30 s: timers stall while a laptop sleeps.
    schedTimer = setTimeout(runDue, Math.max(250, Math.min(next - now, 30 * 1000)));
  }
  function runDue() {
    const now = Date.now();
    for (const it of dueItems()) {
      if (it.fireAt > now || now - it.fireAt > GRACE) continue;
      if (wasFired(it.key)) continue;
      claim(it.key).then((ok) => { if (ok) fire(it); });
    }
    schedule();
  }

  async function osShowing(eventId) {
    try {
      const reg = navigator.serviceWorker && await navigator.serviceWorker.getRegistration("/");
      if (!reg || !reg.getNotifications) return false;
      const list = await reg.getNotifications({ tag: "ev-" + eventId });
      return list.length > 0;
    } catch (_) { return false; }
  }

  async function fire(it) {
    const { chatId, ev } = it;
    if (it.kind === "alarm") {
      const a = alarms();
      if (a[ev.id]) { a[ev.id].snoozeUntil = 0; a[ev.id].rang = Date.now(); saveAlarms(a); }
      ringAlarm(chatId, ev, it.offset);
      return;
    }
    if (!remindersOn() || mutedChat(chatId) || rsvpOf(ev) === "cant" || E.inQuietHours()) return;
    const text = it.offset === 0 ? "is starting now" : "starts in " + offsetText(it.offset);
    if (!document.hidden) {
      // The browser's own notification for this event is still on screen (the
      // push arrived while the tab was closed) — don't say it twice.
      if (await osShowing(ev.id)) return;
      if (it.offset === 0) startAlert(chatId, ev);
      else eventToast(chatId, ev, "Starts in " + offsetText(it.offset), groupName(chatId));
      E.playNotifySound();
    } else if (!pushOn) {
      osNotify(groupName(chatId), ev.title + " " + text, "ev-" + ev.id, () => openFromNotification(chatId, ev.id), it.offset === 0);
      E.playNotifySound();
    }
  }

  function osNotify(title, body, tag, onClick, sticky) {
    try {
      if (!("Notification" in window) || Notification.permission !== "granted") return;
      const n = new Notification(title, { body, tag, icon: "/favicon.png", requireInteraction: !!sticky, renotify: true });
      n.onclick = () => { window.focus(); n.close(); if (onClick) onClick(); };
    } catch (_) { /* some browsers only allow notifications from a service worker */ }
  }

  function eventToast(chatId, ev, text, sub) {
    const stack = document.getElementById("notif-stack");
    if (!stack) return;
    const t = h("div", "notif-toast ev-toast");
    const tile = h("div", "ev-toast-tile look-" + lookOf(ev.appearance), { html: window.sfIcon("schedule") });
    t.appendChild(tile);
    const body = h("div", "nt-body");
    body.appendChild(h("div", "nt-name", { text: ev.title || "Event" }));
    body.appendChild(h("div", "nt-text", { text: text + (sub ? " · " + sub : "") }));
    t.appendChild(body);
    const x = h("button", "nt-act nt-close", { type: "button", "aria-label": "Close", html: "&times;" });
    t.appendChild(x);
    const dismiss = (now) => {
      if (t._gone) return;
      t._gone = true;
      clearTimeout(t._timer);
      if (now) { t.remove(); return; }
      t.classList.add("hide");
      setTimeout(() => t.remove(), 260);
    };
    x.addEventListener("click", (e) => { e.stopPropagation(); dismiss(); });
    t.addEventListener("click", () => { dismiss(true); openFromNotification(chatId, ev.id); });
    stack.appendChild(t);
    while (stack.children.length > 4) stack.firstElementChild.remove();
    t._timer = setTimeout(() => dismiss(), 9000);
  }

  // Title flashing while something needs attention in a background tab.
  let flashTimer = 0, baseTitle = "";
  function flashTitle(text) {
    stopFlash();
    baseTitle = document.title;
    let on = false;
    flashTimer = setInterval(() => { on = !on; document.title = on ? text : baseTitle; }, 1000);
    const stop = () => { if (!document.hidden) stopFlash(); };
    document.addEventListener("visibilitychange", stop, { once: true });
    window.addEventListener("focus", stop, { once: true });
  }
  function stopFlash() {
    if (!flashTimer) return;
    clearInterval(flashTimer);
    flashTimer = 0;
    if (baseTitle) document.title = baseTitle;
  }

  /** "It's time" — a centered alert when an event starts, like Android's EventAlertDialog. */
  function startAlert(chatId, ev) {
    const scrim = h("div", "ev-alert-scrim");
    const card = h("div", "ev-alert", { role: "alertdialog", "aria-label": ev.title + " is starting" });
    const top = h("div", "ev-alert-top look-" + lookOf(ev.appearance));
    top.appendChild(h("div", "ev-card-glow"));
    const burst = h("div", "ev-burst");
    for (let i = 0; i < 12; i++) { const r = h("i"); r.style.setProperty("--a", (i * 30) + "deg"); burst.appendChild(r); }
    top.appendChild(burst);
    top.appendChild(h("div", "ev-alert-ic", { html: window.sfIcon("autoAwesome") }));
    card.appendChild(top);
    const b = h("div", "ev-alert-body");
    b.appendChild(h("div", "ev-alert-kicker", { text: "It's time" }));
    b.appendChild(h("div", "ev-alert-title", { text: ev.title || "Your event" }));
    b.appendChild(h("div", "ev-alert-sub", { text: groupName(chatId) + (ev.locationName ? " · " + ev.locationName : "") }));
    const acts = h("div", "ev-alert-acts");
    const close = () => { scrim.classList.remove("show"); setTimeout(() => scrim.remove(), 260); stopFlash(); };
    acts.appendChild(h("button", "ev-btn", { type: "button", text: "Dismiss", onclick: close }));
    acts.appendChild(h("button", "ev-btn primary", { type: "button", text: "Open event", onclick: () => { close(); openFromNotification(chatId, ev.id); } }));
    b.appendChild(acts);
    card.appendChild(b);
    scrim.appendChild(card);
    document.body.appendChild(scrim);
    scrim.addEventListener("mousedown", (e) => { if (e.target === scrim) close(); });
    requestAnimationFrame(() => requestAnimationFrame(() => scrim.classList.add("show")));
    try { const a = new Audio("/sounds/notification_2.wav"); a.volume = 0.9; a.play().catch(() => {}); } catch (_) {}
    if (document.hidden || !document.hasFocus()) flashTitle("🔔 " + (ev.title || "Event"));
    acts.lastChild.focus({ preventScroll: true });
  }

  let ringing = null;
  /** A personal alarm: loud, looping, and it stays until you answer it. */
  function ringAlarm(chatId, ev, offset) {
    if (ringing) ringing.stop();
    const audio = new Audio("/sounds/" + (E.ringtoneFile ? E.ringtoneFile() || "ringtone" : "ringtone") + ".wav");
    audio.loop = true;
    audio.volume = 0.85;
    audio.play().catch(() => {});
    const scrim = h("div", "ev-ring-scrim look-" + lookOf(ev.appearance));
    const box = h("div", "ev-ring", { role: "alertdialog", "aria-label": "Alarm: " + ev.title });
    const bell = h("div", "ev-ring-bell");
    for (let i = 0; i < 3; i++) bell.appendChild(h("span", "ev-ring-wave"));
    bell.appendChild(h("div", "ev-ring-core", { html: window.sfIcon("bellFill") }));
    box.appendChild(bell);
    const clock = h("div", "ev-ring-clock", { text: fmtTime(Date.now()) });
    box.appendChild(clock);
    box.appendChild(h("div", "ev-ring-title", { text: ev.title || "Event" }));
    const sub = h("div", "ev-ring-sub");
    box.appendChild(sub);
    const paint = (now) => {
      clock.textContent = fmtTime(now);
      const diff = startOf(ev) - now;
      sub.textContent = (diff > MIN ? "Starts in " + durationText(diff) : diff > -HOUR ? "Starting now" : "") + " · " + groupName(chatId);
    };
    paint(Date.now());
    onTick(box, paint);
    const acts = h("div", "ev-ring-acts");
    const snooze = h("button", "ev-ring-btn", { type: "button", html: window.sfIcon("doNotDisturbOn") + "<span>Snooze 5 min</span>" });
    const stopB = h("button", "ev-ring-btn stop", { type: "button", text: "Stop" });
    acts.appendChild(snooze);
    acts.appendChild(stopB);
    box.appendChild(acts);
    box.appendChild(h("button", "ev-link light", { type: "button", text: "Open event", onclick: () => { api.stop(); openFromNotification(chatId, ev.id); } }));
    scrim.appendChild(box);
    document.body.appendChild(scrim);
    requestAnimationFrame(() => requestAnimationFrame(() => scrim.classList.add("show")));
    flashTitle("⏰ " + (ev.title || "Alarm"));
    if (document.hidden || !document.hasFocus()) osNotify("⏰ " + (ev.title || "Alarm"), sub.textContent, "alarm-" + ev.id, () => {}, true);

    const autoStop = setTimeout(() => api.stop(), 2 * 60 * 1000);
    const api = {
      stop() {
        if (ringing !== api) return;
        ringing = null;
        clearTimeout(autoStop);
        try { audio.pause(); } catch (_) {}
        stopFlash();
        scrim.classList.remove("show");
        setTimeout(() => scrim.remove(), 280);
      },
    };
    ringing = api;
    snooze.addEventListener("click", () => {
      const a = alarms();
      if (a[ev.id]) { a[ev.id].snoozeUntil = Date.now() + 5 * MIN; saveAlarms(a); }
      api.stop();
      E.toast("Snoozed for 5 minutes");
      schedule();
    });
    stopB.addEventListener("click", () => {
      const a = alarms();
      delete a[ev.id];
      saveAlarms(a);
      api.stop();
      schedule();
    });
    stopB.focus({ preventScroll: true });
  }

  // ─── Browser notifications + Web Push ────────────────────────────────────

  let pushOn = false;
  const pushSupported = () => "serviceWorker" in navigator && "PushManager" in window && "Notification" in window;

  function b64uToBytes(s) {
    const pad = "=".repeat((4 - (s.length % 4)) % 4);
    const raw = atob((s + pad).replace(/-/g, "+").replace(/_/g, "/"));
    const out = new Uint8Array(raw.length);
    for (let i = 0; i < raw.length; i++) out[i] = raw.charCodeAt(i);
    return out;
  }
  function bytesToB64u(buf) {
    let s = "";
    new Uint8Array(buf).forEach((b) => { s += String.fromCharCode(b); });
    return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
  }

  async function subscribePush() {
    if (!pushSupported() || Notification.permission !== "granted") return false;
    const reg = await navigator.serviceWorker.register("/sw.js", { scope: "/" });
    await navigator.serviceWorker.ready;
    const { publicKey } = await E.api.get("/webpush/key");
    let sub = await reg.pushManager.getSubscription();
    // The server's key changed (restored from scratch, say): a subscription
    // made against the old one can no longer be delivered to.
    if (sub && (!sub.options || !sub.options.applicationServerKey || bytesToB64u(sub.options.applicationServerKey) !== publicKey)) {
      try { await sub.unsubscribe(); } catch (_) {}
      sub = null;
    }
    if (!sub) sub = await reg.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: b64uToBytes(publicKey) });
    await E.api.postAuth("/webpush/subscribe", sub.toJSON());
    pushOn = true;
    return true;
  }

  /** Ask for permission (only on a click) and subscribe. Resolves to the permission state. */
  async function ensureNotifications(prompt) {
    if (!("Notification" in window)) return "unsupported";
    if (Notification.permission === "default" && prompt) {
      try { await Notification.requestPermission(); } catch (_) {}
    }
    if (Notification.permission === "granted") {
      try { await subscribePush(); } catch (e) { console.warn("[events] push subscription failed:", e); }
    }
    refreshNotificationCards();
    return Notification.permission;
  }

  function notificationStatus() {
    if (!("Notification" in window)) return { key: "unsupported", label: "Not supported" };
    if (Notification.permission === "denied") return { key: "denied", label: "Blocked" };
    if (Notification.permission === "default") return { key: "default", label: "Off" };
    return pushOn ? { key: "on", label: "On" } : { key: "partial", label: "On while open" };
  }

  function notificationCard() {
    const st = notificationStatus();
    const c = h("div", "ev-notif-card st-" + st.key);
    c.dataset.evNotif = "1";
    if (st.key === "on") return c; // nothing to say when it just works
    c.appendChild(ico(st.key === "denied" ? "notificationsOff" : "notifications"));
    const col = h("div", "ev-notif-col");
    const title = {
      default: "Turn on notifications",
      denied: "Notifications are blocked",
      partial: "Almost there",
      unsupported: "This browser can't notify",
    }[st.key];
    const text = {
      default: "Get reminders and alarms even when Alline is in the background or closed.",
      denied: "Allow notifications for allinechat.com in your browser's site settings to get reminders.",
      partial: "Reminders reach you while Alline is open. Enable background delivery to get them when it's closed.",
      unsupported: "Use Add to calendar below for an alarm that rings on this device.",
    }[st.key];
    col.appendChild(h("div", "ev-notif-title", { text: title }));
    col.appendChild(h("div", "ev-notif-text", { text }));
    c.appendChild(col);
    if (st.key === "default" || st.key === "partial") {
      c.appendChild(h("button", "ev-btn primary small", {
        type: "button", text: "Turn on",
        onclick: async () => {
          const r = await ensureNotifications(true);
          if (r === "granted") E.toast(pushOn ? "Notifications are on" : "Notifications are on while Alline is open");
        },
      }));
    }
    return c;
  }
  function refreshNotificationCards() {
    document.querySelectorAll("[data-ev-notif]").forEach((n) => n.replaceWith(notificationCard()));
  }

  /** Settings → Notifications → Background notifications. */
  function openNotificationSetup() {
    const s = sheet({ cls: "ev-notif-sheet", label: "Notifications" });
    const head = h("div", "ev-sheet-head");
    head.appendChild(h("button", "ev-icon-btn", { type: "button", "aria-label": "Close", html: window.sfIcon("close"), onclick: () => s.close() }));
    head.appendChild(h("div", "ev-sheet-title", { text: "Background notifications" }));
    s.panel.appendChild(head);
    const body = h("div", "ev-sheet-body");
    s.panel.appendChild(body);
    const paint = () => {
      body.replaceChildren();
      const st = notificationStatus();
      const hero = h("div", "ev-ns-hero st-" + st.key);
      hero.appendChild(h("div", "ev-ns-ic", { html: window.sfIcon(st.key === "on" ? "notifications" : "notificationsOff") }));
      hero.appendChild(h("div", "ev-ns-state", { text: st.label }));
      body.appendChild(hero);
      body.appendChild(h("p", "ev-ns-p", { text: "Event reminders, alarms and group event updates can reach this browser even when Alline isn't open. They're end-to-end encrypted to this browser on the way — the push service can't read them." }));
      body.appendChild(notificationCard());
      if (st.key === "on") {
        const test = h("button", "ev-btn", { type: "button", html: window.sfIcon("send") + "<span>Send a test notification</span>" });
        test.addEventListener("click", async () => {
          test.disabled = true;
          try {
            const r = await E.api.postAuth("/webpush/test", {});
            E.toast(r && r.delivered ? "Sent — it arrives in a moment" : "Couldn't reach this browser — try turning it off and on");
          } catch (e) { E.toast((e && e.message) || "Couldn't send"); }
          setTimeout(() => { test.disabled = false; }, 4000);
        });
        body.appendChild(test);
        const off = h("button", "ev-btn danger", { type: "button", text: "Turn off for this browser" });
        off.addEventListener("click", async () => { await unsubscribePush(); paint(); E.toast("Background notifications off for this browser"); });
        body.appendChild(off);
      }
    };
    paint();
  }

  async function unsubscribePush() {
    try {
      const reg = navigator.serviceWorker && await navigator.serviceWorker.getRegistration("/");
      const sub = reg && await reg.pushManager.getSubscription();
      if (sub) {
        await E.api.postAuth("/webpush/unsubscribe", { endpoint: sub.endpoint }).catch(() => {});
        await sub.unsubscribe().catch(() => {});
      }
    } catch (_) { /* best effort */ }
    pushOn = false;
    refreshNotificationCards();
  }

  /** Called by API.logout: this browser must stop receiving this account's notifications. */
  async function onLogout() {
    try { localStorage.removeItem(alarmsKey()); } catch (_) {}
    if (!pushSupported()) return;
    const timeout = new Promise((r) => setTimeout(r, 1500));
    await Promise.race([unsubscribePush(), timeout]);
  }

  // ─── Sync + socket + deep links ──────────────────────────────────────────

  /** Every event across my groups (merged, never replacing a loaded chat's list). */
  async function sync() {
    try {
      const d = await E.api.get("/events/mine");
      const list = Array.isArray(d && d.events) ? d.events : [];
      const perChat = new Map();
      for (const row of list) {
        if (!row || !row.chatId || !row.event) continue;
        meta.set(row.chatId, { groupName: row.groupName || "", muted: !!row.muted });
        if (!perChat.has(row.chatId)) perChat.set(row.chatId, []);
        perChat.get(row.chatId).push(row.event);
      }
      for (const [chatId, evs] of perChat) {
        if (loaded.has(chatId)) {
          // Authoritative list already here — only fold in what's newer.
          evs.forEach((ev) => {
            const cur = eventsOf(chatId).find((e) => e.id === ev.id);
            if (!cur || String(cur.updatedAt || "") !== String(ev.updatedAt || "")) upsert(chatId, ev);
          });
        } else {
          const merged = eventsOf(chatId).filter((e) => !evs.some((x) => x.id === e.id)).concat(evs);
          setChatEvents(chatId, merged, false);
        }
      }
      try {
        const a = await E.api.get("/events/alarms");
        if (a && Array.isArray(a.alarms)) applyServerAlarms(a.alarms);
      } catch (_) { /* keep local alarms */ }
      pruneAlarms();
      schedule();
    } catch (_) { /* offline — the next sync or socket event catches up */ }
  }

  /** The full list for one group (and its permission fields) — on opening it. */
  async function loadChat(chat) {
    if (!chat || !chat.isGroup || chat._previewMode) { refreshBanner(); return null; }
    refreshBanner();
    try {
      const d = await E.api.get("/groups/" + encodeURIComponent(chat.id));
      if (!d) return null;
      applyGroupFields(chat, d);
      if (Array.isArray(d.events)) setChatEvents(chat.id, d.events, true);
      return d;
    } catch (_) {
      return null;
    }
  }

  function onGroupDetail(d) {
    const id = d && (d.id || d.chatId);
    if (id && Array.isArray(d.events)) setChatEvents(id, d.events, true);
  }

  function onEventUpdated(d) {
    if (!d || !d.chatId || !d.event || !d.event.id) return;
    upsert(d.chatId, d.event);
    if (d.kind === "rsvp") return;
    const mineRecently = Date.now() - (recentLocal.get(d.event.id) || 0) < 8000;
    if (mineRecently) return;
    if (d.kind === "created" && String(d.event.createdBy || "").toLowerCase() === meLc()) return;
    if (!remindersOn() || mutedChat(d.chatId) || E.inQuietHours()) return;
    const label = { created: "New event", updated: "Event updated", cancelled: "Event cancelled" }[d.kind];
    if (!label) return;
    if (!document.hidden) {
      eventToast(d.chatId, d.event, label, groupName(d.chatId));
      if (d.kind !== "updated") E.playNotifySound();
    } else if (!pushOn) {
      osNotify(groupName(d.chatId), label + ": " + d.event.title, "ev-" + d.event.id, () => openFromNotification(d.chatId, d.event.id));
    }
  }

  /** The server's "it has started" nudge — a fallback for the local scheduler. */
  function onEventFired(d) {
    if (!d || !d.eventId) return;
    const hit = find(d.eventId);
    if (!hit || hit.ev.cancelled) return;
    const key = "r:" + d.eventId + ":" + startOf(hit.ev) + ":0";
    claim(key).then((ok) => { if (ok) fire({ kind: "reminder", chatId: hit.chatId, ev: hit.ev, offset: 0, key }); });
  }

  async function openFromNotification(chatId, eventId) {
    try { window.focus(); } catch (_) {}
    const chat = chatOf(chatId);
    if (!chat) { E.toast("That group isn't available on this account"); return; }
    await E.openChat(chat);
    if (!find(eventId)) await loadChat(chat);
    if (eventId) openDetails(chatId, eventId);
  }

  function onSwMessage(e) {
    const d = e.data || {};
    if (d.type === "alline-open-event") openFromNotification(d.chatId, d.eventId);
    else if (d.type === "alline-push" && d.data && d.data.type === "alarm") {
      const hit = find(d.data.eventId);
      if (hit) {
        const a = alarmOf(d.data.eventId);
        const fireAt = a ? (a.snoozeUntil || startOf(hit.ev) - a.offset * MIN) : Date.now();
        claim("a:" + d.data.eventId + ":" + fireAt).then((ok) => { if (ok) ringAlarm(hit.chatId, hit.ev, a ? a.offset : 0); });
      }
    }
    else if (d.type === "alline-push" && d.data && d.data.eventId && !E.socketConnected()) {
      // Push reached a focused tab whose socket is down: sync, then let the
      // scheduler decide (it dedupes against anything already shown).
      sync().then(runDue);
    }
  }

  // ─── Init ────────────────────────────────────────────────────────────────

  /**
   * ctx: { api, me(), current(), chatById(id), openChat(chat) → Promise,
   *        toast(msg), confirm(opts) → Promise<bool>, fmtClock(date),
   *        getPref(key, def), inQuietHours(), playNotifySound(), ringtoneFile(),
   *        userAvatar(username, cls), linkify(node, text), socketConnected() }
   */
  function init(ctx) {
    E = ctx;
    sync();
    setInterval(sync, 10 * 60 * 1000);
    document.addEventListener("visibilitychange", () => { if (!document.hidden) { runDue(); refreshBanner(); } });
    if (pushSupported()) {
      navigator.serviceWorker.addEventListener("message", onSwMessage);
      if (Notification.permission === "granted" && E.getPref("notifications::Allow Notifications", true) !== false) {
        subscribePush().catch(() => {});
      }
      // home.js asks for permission on the first tap; subscribe the moment it's granted.
      try {
        navigator.permissions.query({ name: "notifications" }).then((p) => {
          p.onchange = () => { if (Notification.permission === "granted") subscribePush().catch(() => {}); refreshNotificationCards(); };
        }).catch(() => {});
      } catch (_) {}
    }
  }

  window.AllineEvents = {
    init,
    // rendering
    idOf, labelOf, cardRow, refreshBanner, renderProfileSection,
    // flows
    openEditor, openDetails, openNotificationSetup, notificationStatus, ensureNotifications,
    canCreate: (chat) => canCreate(chat),
    // data
    loadChat, onGroupDetail, onEventUpdated, onEventFired, onAlarms, sync,
    openFromNotification, onLogout,
    // exposed for tests
    _t: { stateAt, countdownText, buildIcs, reminderLabel, alarmLabel, offsetText, units, setChatEvents, find, startAlert, ringAlarm, eventToast },
  };
})();
