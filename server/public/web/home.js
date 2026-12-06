// Home: conversation list (left) + open chat with simple messaging (right).

// Group-invite hand-off: u.allinechat.com/join/<code> sends people here as
// /?join=<code>. Stash it BEFORE the auth gate below so the invite survives a
// login bounce; handleInviteDeepLink() consumes it once we're signed in.
(function captureJoinParam() {
  try {
    const p = new URLSearchParams(location.search);
    const j = p.get("join");
    if (j) {
      localStorage.setItem("alline_pending_invite", j);
      p.delete("join");
      const qs = p.toString();
      history.replaceState(null, "", location.pathname + (qs ? "?" + qs : ""));
    }
  } catch (_) {}
})();

// Signed-out visitors get the public landing page, not a bare login form. The
// front door has to describe the product, the price and the company: payment
// providers and app stores review this domain without an account, and a login
// wall reads to them as an unverifiable website.
// Embedded mode — Alline running inside the VS Code panel.
//
// The panel is a narrow column, so the layout switches to one pane at a time
// with a floating footer instead of a side rail. The host also gets a LIVE
// preview button here, because switching to the editor to press it defeats the
// point of having Alline in the editor.
(function () {
  if (!/[?&]embed=vscode/.test(location.search)) return;
  document.body.classList.add("embedded");
  document.addEventListener("DOMContentLoaded", function () {
    // Beside New conversation and New group: it is an action you take on the
    // list you are looking at, not a place you navigate to.
    const anchor = document.getElementById("new-group") || document.getElementById("new-chat");
    if (!anchor || !anchor.parentNode) return;
    const b = document.createElement("button");
    b.className = "panel-btn";
    b.type = "button";
    b.title = "Open LIVE preview";
    b.setAttribute("aria-label", "Open LIVE preview");
    b.innerHTML =
      sfIcon("eye");
    // The extension owns the preview; the frame only asks for it.
    b.addEventListener("click", function () {
      try { window.parent.postMessage({ type: "alline:preview" }, "*"); } catch (e) {}
    });
    anchor.parentNode.insertBefore(b, anchor.nextSibling);
  });
})();

// Token handoff (?t=...). The VS Code extension runs this app in a cross-origin
// iframe, where Chromium partitions storage: the httpOnly session cookie the
// normal login relies on never sticks, so the app bounced straight back to the
// front door. A token in the URL is written to this frame's own storage once and
// the parameter is stripped immediately, so it never lingers in history.
(function () {
  const m = /[?&]t=([^&]+)/.exec(location.search);
  if (!m) return;
  try {
    localStorage.setItem(API.TOKEN_KEY, decodeURIComponent(m[1]));
  } catch (e) {}
  history.replaceState(null, "", location.pathname);
})();
if (!API.loggedIn()) location.replace("/welcome");

const loadingEl = document.getElementById("loading");
// The chat list's loader is in the markup, so it is filled once at boot
// rather than rebuilt per render — it only ever shows during first load.
if (loadingEl && !loadingEl.firstChild) loadingEl.appendChild(appLoader(32));
const emptyEl = document.getElementById("empty");
const chatsEl = document.getElementById("chats");
const requestsEl = document.getElementById("requests");
const folderInbox = document.getElementById("folder-inbox");
const folderRequests = document.getElementById("folder-requests");
const reqBadge = document.getElementById("req-badge");
const searchEl = document.getElementById("search");
const filterEl = document.getElementById("filter");

const homeEl = document.getElementById("home");
const cvBack = document.getElementById("cv-back");
const emptyStateEl = document.getElementById("empty-state");
const chatViewEl = document.getElementById("chat-view");
const messagesEl = document.getElementById("messages");
const cvTitle = document.getElementById("cv-title");
const cvStatus = document.getElementById("cv-status");
let cvAvatar = document.getElementById("cv-avatar");
const composer = document.getElementById("composer");
const msgInput = document.getElementById("msg-input");
const sendBtn = document.getElementById("send-btn");
const micBtn = document.getElementById("mic-btn");
const cancelBtn = document.getElementById("cancel-btn");
const recTimeEl = document.getElementById("rec-time");
const e2eBanner = document.getElementById("e2e-banner");
const cvActions = document.getElementById("cv-actions");
// Multitasking (multitask.js): an extra pane or floating window is this same
// app in "pane mode" — one chat, no inbox, no notifications and no call
// ringing (the main window does those), opened as /?pane=1&chat=<key>.
const PANE_MODE = /[?&]pane=1(?:&|$)/.test(location.search);
const PANE_CHAT = PANE_MODE ? (new URLSearchParams(location.search).get("chat") || "") : "";
if (PANE_MODE) {
  document.body.classList.add("pane-mode");
  // "tile" (beside the main chat) or "float" (a floating window): the tile's
  // host controls sit over the header, a window's sit in its own bar.
  document.body.classList.add(/[?&]host=float(?:&|$)/.test(location.search) ? "pane-float" : "pane-tile");
}
const composeCtx = document.getElementById("compose-ctx");
const ccLabel = document.getElementById("cc-label");
const ccText = document.getElementById("cc-text");
const ccNote = document.getElementById("cc-note");
const ccClose = document.getElementById("cc-close");
const ccIcon = document.getElementById("cc-icon");
const fwdOverlay = document.getElementById("fwd-overlay");
const fwdList = document.getElementById("fwd-list");
const fwdCancel = document.getElementById("fwd-cancel");
const attachBtn = document.getElementById("attach-btn");
const fileMediaInput = document.getElementById("file-media");
const fileAnyInput = document.getElementById("file-any");
const attachStage = document.getElementById("attach-stage");
const docOverlay = document.getElementById("doc-overlay");
const docSkinInput = document.getElementById("doc-skin-input");
let pendingAttach = null; // staged attachment awaiting Send
let docState = null; // in-progress document-modal config
// Voice-message recording
let mediaRecorder = null;
let recChunks = [];
let recStartMs = 0;
let recTimerId = null;
let recStream = null;
let recMime = "";
let recSend = false;

// ── destinations (Chats / Contacts / Communities / Settings / You) ──
// The rail is gone. These same buttons now live in a popover under the list's
// title, and the list itself collapses from the button in the top-left corner.
const navBadge = document.getElementById("nav-badge");
const railBtns = document.querySelectorAll(".rail-btn");
const navRail = document.getElementById("nav-rail");
const navSwitchLabel = document.getElementById("nav-switch-label");
const sideToggle = document.getElementById("side-toggle");

// ── collapse the list ──
// Remembered, because it is a preference about how you like to work and not a
// per-session accident. Chat-open on mobile is a different mechanism entirely
// and is left alone.
// The button now does what its icon always suggested: shows and hides the
// destinations column. CLOSED by default: the conversation is what the app is
// for, and a permanent 228px column of five links earns its space only once
// someone asks for it. The choice is remembered, so opening it once makes it
// the default from then on.
const SIDE_KEY = "alline.nav.collapsed";
// No width constant any more: distances are read from the computed style, so
// there is nothing here to fall out of step with app.css.
const RAIL_MS = 420;     // must match --t-pane

/**
 * Slide the rail with the Web Animations API rather than relying on the CSS
 * transition alone.
 *
 * Two things this has to get right, both of which were wrong before:
 *
 * 1. WHICH PROPERTY MOVES IT. In the wide layout the rail is a flex item and
 *    moves on `margin-left`, which also pulls the list and conversation across.
 *    In the narrow layout it is `position: absolute` and moves on `transform`,
 *    with margin-left pinned to 0 in BOTH states — so animating margin-left
 *    there animates a number that changes nothing on screen. The layout is read
 *    from the element rather than assumed, so this cannot drift from the CSS.
 *
 * 2. IT MUST NOT BE VETOABLE BY A GENERIC PREFERENCE. This used to bail out
 *    when "Reduce motion" was set. That setting exists to stop decorative
 *    movement; this slide is not decoration — it is the only thing that shows
 *    where the panel went and where it comes back from. A CSS transition would
 *    still be flattened by the reduce-motion rules, which is exactly why the
 *    movement is scripted here instead.
 */
/**
 * The app loader — a port of AppLoader in Loader.kt, bar for bar.
 *
 * Eight rounded bars at fixed opacities (0.25 -> 1.0, peaking at the head).
 * The whole group rotates 360 degrees in 800ms in eight discrete 45-degree
 * steps, so the bright bar marches around the ring one tick at a time. Same
 * 100x100 viewBox the Kotlin draws from: bar x=46, y=12, w=8, h=24, rx=4.
 *
 * Driven by the Web Animations API, NOT a CSS @keyframes animation. Every
 * blanket `animation-duration: 0.001s !important` in this app — and there are
 * several — freezes a CSS-animated spinner on frame one, which is the worst
 * failure a spinner can have: it still says "loading" while proving nothing is
 * happening. `steps(8)` gives the discrete tick rather than a smooth sweep.
 *
 * Declared as a function so it hoists: the chat list fills its loader during
 * boot, above this line in the file.
 */
function appLoader(size, color) {
  // Inline rather than a module-level const, for the same reason: a `const` up
  // here would still be in its temporal dead zone when boot calls this, and
  // that ReferenceError would take the whole script down.
  const opacity = [0.40, 0.50, 0.65, 0.80, 1.00, 0.25, 0.30, 0.35];
  const px = size || 32;

  const wrap = el("div", "app-loader");
  wrap.style.width = px + "px";
  wrap.style.height = px + "px";

  const bars = opacity.map(function (o, i) {
    return '<rect x="46" y="12" width="8" height="24" rx="4" fill="' +
      (color || "currentColor") + '" opacity="' + o +
      '" transform="rotate(' + (i * 45) + ' 50 50)"/>';
  }).join("");
  wrap.innerHTML =
    '<svg viewBox="0 0 100 100" width="' + px + '" height="' + px + '" aria-hidden="true">' +
    bars + "</svg>";

  // Rotate the WRAPPER DIV, not the <svg>.
  //
  // A transform animation only runs on the compositor — i.e. keeps going while
  // the main thread is busy — if it is on an element the browser can give its
  // own layer. Chrome does not composite animations on SVG elements, so
  // animating the <svg> put the rotation on the main thread, where decrypting a
  // few hundred messages stalls it completely. A plain div with will-change
  // gets a layer and keeps turning through the freeze.
  if (typeof wrap.animate === "function") {
    wrap.animate(
      [{ transform: "rotate(0deg)" }, { transform: "rotate(360deg)" }],
      { duration: 800, iterations: Infinity, easing: "steps(8, end)" }
    );
  } else {
    wrap.classList.add("app-loader-css"); // no WAAPI: let the stylesheet try
  }
  return wrap;
}

/** A centred loader for an empty pane, with the same markup for every caller. */
function loaderBlock(label) {
  const box = el("div", "loader-block");
  box.appendChild(appLoader(32));
  if (label) {
    const t = el("div", "loader-label");
    t.textContent = label;
    box.appendChild(t);
  }
  return box;
}

// Same curve as --ease-panel in app.css. NOT the app's default --ease, which
// front-loads 78% of the movement into the first quarter of the duration —
// right for a button press, and the reason a 228px panel using it teleported.
const PANEL_EASE = "cubic-bezier(0.4, 0.02, 0.2, 1)";

/**
 * Everything that moves when the sidebar opens or closes.
 *
 * The rail slides, and the list header's inset changes with it so the title
 * clears the floating toggle. Both were CSS transitions, and both were being
 * flattened to nothing by the app's blanket `transition-duration: … !important`
 * rules — the header kept snapping into place while the rail slid.
 */
const PANEL_TARGETS = [
  // The rail moves on margin-left when it is a flex column, and on transform
  // when it is an absolute overlay. Listing both and diffing means the layout
  // decides, so this can never disagree with the stylesheet.
  { sel: "#nav-rail", props: ["marginLeft", "transform", "opacity"] },
  { sel: ".side-top", props: ["paddingLeft"] },
];

/**
 * Apply a class change and animate whatever it actually moved.
 *
 * Reads the computed values before and after, then animates between them. No
 * distances or durations are duplicated from the CSS — if a rule changes, this
 * follows it. A property that did not change is skipped, which is what keeps
 * the narrow layout from animating a margin that is pinned to 0 in both states.
 */
function animatePanelChange(mutate) {
  const targets = PANEL_TARGETS
    .map((t) => ({ el: document.querySelector(t.sel), props: t.props }))
    .filter((t) => t.el && typeof t.el.animate === "function");

  const before = targets.map((t) => {
    const cs = getComputedStyle(t.el);
    const snap = {};
    for (const p of t.props) snap[p] = cs[p];
    return snap;
  });

  mutate();

  targets.forEach((t, i) => {
    const cs = getComputedStyle(t.el);
    const from = {}, to = {};
    let moved = false;
    for (const p of t.props) {
      const a = before[i][p], b = cs[p];
      if (a === b) continue;
      from[p] = a;
      to[p] = b;
      moved = true;
    }
    if (!moved) return;
    t.el.animate([from, to], { duration: RAIL_MS, easing: PANEL_EASE, fill: "backwards" });
  });
}

function setSidebar(collapsed, remember) {
  const changed = homeEl.classList.contains("nav-collapsed") !== collapsed;
  const apply = () => homeEl.classList.toggle("nav-collapsed", collapsed);
  // Only animate a real change: the boot sync would otherwise slide on load.
  if (changed) animatePanelChange(apply);
  else apply();

  navRail.setAttribute("aria-hidden", collapsed ? "true" : "false");
  sideToggle.setAttribute("aria-expanded", collapsed ? "false" : "true");
  const label = collapsed ? "Show sidebar" : "Hide sidebar";
  sideToggle.setAttribute("aria-label", label);
  sideToggle.title = label;
  if (remember) { try { localStorage.setItem(SIDE_KEY, collapsed ? "1" : "0"); } catch (e) {} }
}
// The class is already correct — the inline script in index.html set it during
// parse. This only syncs the toggle's label and aria state to match, and must
// read the class rather than storage so the two can never disagree.
setSidebar(homeEl.classList.contains("nav-collapsed"), false);
sideToggle.addEventListener("click", () => {
  setSidebar(!homeEl.classList.contains("nav-collapsed"), true);
});

// The popover is gone. A sidebar is a persistent part of the layout, so
// there is nothing to dismiss: no outside-click handler, no Escape, no hidden
// attribute to juggle. On a narrow screen it overlays instead of pushing, and
// picking a destination closes it — the only case where it behaves modally.
function closeNavMenu() {
  if (window.matchMedia("(max-width: 900px)").matches) setSidebar(true, false);
}

function setView(view) {
  closeNewChat(); // leave new-conversation search mode when switching tabs
  closeNavMenu();
  railBtns.forEach((b) => b.classList.toggle("active", b.dataset.view === view));
  document.querySelectorAll(".panel-view").forEach((v) => v.classList.add("hidden"));
  const v = document.getElementById("view-" + view);
  if (v) {
    v.classList.remove("hidden");
    // Restart the enter animation on every switch. Without the reflow the
    // class is added in the same frame it was removed and nothing replays.
    v.classList.remove("view-in");
    void v.offsetWidth;
    v.classList.add("view-in");
  }
  // The title IS the destination label, so it can never fall out of step.
  const btn = document.querySelector('.rail-btn[data-view="' + view + '"]');
  const lbl = btn && btn.querySelector(".rail-label");
  if (lbl && navSwitchLabel) navSwitchLabel.textContent = lbl.textContent;
  if (view === "contacts") renderContacts();
  else if (view === "communities") { renderCommunities(); renderMiniApps(); }
  else if (view === "settings") renderSettings();
  else if (view === "you") renderYou();
}
railBtns.forEach((b) => b.addEventListener("click", () => setView(b.dataset.view)));
document.getElementById("logout-settings").addEventListener("click", () => API.logout());
document.getElementById("logout-you").addEventListener("click", () => API.logout());
// Settings detail: back to the list, and live in-page search filtering.
document.getElementById("sd-back").addEventListener("click", settingsBack);
document.getElementById("sd-search").addEventListener("input", (e) => {
  if (settingsRoute && SET_PAGES[settingsRoute]) renderSettingsBody(settingsRoute, e.target.value);
});

// Red badge on the Chats rail item = unread messages + pending requests.
function updateNavBadge() {
  // Muted chats keep their own grey row count but never feed the nav badge.
  const unread = allChats.reduce((n, c) => n + (c.muted ? 0 : c._unread || 0), 0) + requests.length + joinReqCount();
  // Settings: "App icon badge" gates the rail badge, "Show unread count" the tab title.
  const showBadge = getPref("notifications::App icon badge", true);
  const showCount = getPref("notifications::Show unread count", true);
  if (unread > 0 && showBadge) {
    navBadge.textContent = unread > 99 ? "99+" : String(unread);
    navBadge.classList.remove("hidden");
  } else {
    navBadge.classList.add("hidden");
  }
  // Tab title reflects unopened notifications, e.g. "(1) Alline Chat".
  document.title = unread > 0 && showCount ? "(" + (unread > 99 ? "99+" : unread) + ") Alline Chat" : "Alline";
}

// ── Web notifications ───────────────────────────────────
function ensureNotifyPermission() {
  try {
    if (!getPref("notifications::Allow Notifications", true)) return; // master switch off
    if ("Notification" in window && Notification.permission === "default") {
      Notification.requestPermission().catch(() => {});
    }
  } catch (_) {}
}
// Browsers gate the permission prompt behind a gesture — retry on first tap.
window.addEventListener("pointerdown", ensureNotifyPermission, { once: true });

// New-message alert sound (notification_1.wav). Lazily created; relies on a
// prior user gesture in the session to satisfy the autoplay policy.
let _notifAudio = null;
function playNotifySound() {
  const file = notifSoundFile(); // Settings → Notification sound
  if (!file) return; // "None"
  try {
    if (!_notifAudio || _notifAudio._file !== file) {
      _notifAudio = new Audio("/sounds/" + file + ".wav");
      _notifAudio.preload = "auto";
      _notifAudio._file = file;
    }
    _notifAudio.currentTime = 0;
    _notifAudio.play().catch(() => {});
  } catch (_) {}
}
window.addEventListener(
  "pointerdown",
  () => { try { const a = new Audio("/sounds/notification_1.wav"); a.muted = true; a.play().then(() => a.pause()).catch(() => {}); } catch (_) {} },
  { once: true }
); // warm + unlock the alert sound on first interaction

// In-app message notifications — a small card slides in at the bottom-right for
// messages from chats you're NOT currently viewing (the OS notification covers
// the backgrounded-tab case). Click → open that chat; × → dismiss.
const NOTIF_MAX = 4;
function dismissNotif(t, immediate) {
  if (!t || t._dismissed) return;
  t._dismissed = true;
  if (t._timer) clearTimeout(t._timer);
  if (immediate) { t.remove(); return; }
  t.classList.add("hide");
  setTimeout(() => t.remove(), 260);
}
function showInAppNotif(chat, title, text) {
  const stack = document.getElementById("notif-stack");
  if (!stack) return;
  const t = el("div", "notif-toast");
  t.appendChild(avatarNode(chat, "avatar nt-avatar"));
  const body = el("div", "nt-body");
  const nm = el("div", "nt-name");
  nm.textContent = title;
  const tx = el("div", "nt-text");
  tx.textContent = text || "";
  body.appendChild(nm);
  body.appendChild(tx);
  t.appendChild(body);
  const actions = el("div", "nt-actions");
  const mute = el("button", "nt-act nt-mute");
  mute.type = "button";
  mute.title = "Mute this chat";
  mute.setAttribute("aria-label", "Mute");
  mute.innerHTML = MUTE_SVG;
  mute.addEventListener("click", (e) => { e.stopPropagation(); muteFromNotif(chat, t); });
  const x = el("button", "nt-act nt-close");
  x.type = "button";
  x.setAttribute("aria-label", "Close");
  x.innerHTML = "&times;";
  x.addEventListener("click", (e) => { e.stopPropagation(); dismissNotif(t); });
  actions.appendChild(mute);
  actions.appendChild(x);
  t.appendChild(actions);
  t.addEventListener("click", () => { dismissNotif(t, true); setView("chats"); selectChat(chat); });
  stack.appendChild(t);
  while (stack.children.length > NOTIF_MAX) dismissNotif(stack.firstElementChild, true);
  t._timer = setTimeout(() => dismissNotif(t), 5200); // auto-dismiss
}
// Quick-mute the chat straight from its notification card.
async function muteFromNotif(chat, card) {
  dismissNotif(card);
  if (!chat || !chat.id) { toast("Send a message first to mute"); return; }
  try {
    const r = await API.postAuth("/chats/mute", { chatId: chat.id, muted: true });
    chat.muted = !!r.muted;
    renderCurrent();
    updateNavBadge();
    if (current && sameChat(chat, current)) renderProfileActions();
    toast("Muted " + chat.name);
  } catch (_) { toast("Couldn't mute"); }
}
// Decide whether to pop an in-app card (visible tab + a different chat).
function maybeInAppNotify(m, chat, preview) {
  if (isMine(m) || !chat) return;
  if (document.hidden) return; // OS notification handles the hidden case
  if (belongsToOpen(m)) return; // you're already looking at this chat
  if (chat.muted) return;
  if (!getPref("notifications::Allow Notifications", true)) return;
  if (!getPref("notifications::Message notifications", true)) return;
  if (inQuietHours()) return; // Settings → Quiet hours
  const text = !showPreviewsOn()
    ? "New message"
    : chat.isGroup ? nameFor(m.sender) + ": " + (preview || "") : preview || "";
  showInAppNotif(chat, chat.name, text);
  if (getPref("notifications::Play sound", true)) playNotifySound();
}

// Show an OS notification for an incoming message while this tab is backgrounded.
function maybeNotify(m, chat, preview) {
  if (PANE_MODE) return; // the main window notifies
  if (isMine(m)) return;
  // Settings gates: master switch + per-category toggle.
  if (!getPref("notifications::Allow Notifications", true)) return;
  if (!getPref("notifications::Message notifications", true)) return;
  if (inQuietHours()) return; // Settings → Quiet hours
  if (!document.hidden) return; // only when the tab isn't visible
  if (getPref("notifications::Play sound", true)) playNotifySound();
  if (!("Notification" in window) || Notification.permission !== "granted") return;
  const title = chat && chat.isGroup ? chat.name : (m.sender ? nameFor(m.sender) : "New message");
  const body = !showPreviewsOn()
    ? "New message"
    : chat && chat.isGroup ? nameFor(m.sender) + ": " + (preview || "") : preview || "New message";
  try {
    const n = new Notification(title, {
      body: body,
      icon: "/favicon.png",
      tag: chat ? chat.id || chat.name : m.sender || "msg", // collapse per-chat
    });
    n.onclick = () => {
      window.focus();
      n.close();
      if (chat) {
        setView("chats");
        selectChat(chat);
      }
    };
  } catch (_) {}
}

// Top-right call buttons: 1:1 calls in call.js, group calls in groupcall.js.
function groupAvatarFor(chatId) {
  const c = allChats.find((x) => x.id === chatId);
  return c && c.avatar ? avatarUrlAbs(c.avatar) : null;
}
window.groupAvatarFor = groupAvatarFor;
function startCallHere(kind) {
  if (!current) return;
  // A multitasking pane has no call engine of its own (the main window takes
  // calls): ask the main window to place this one.
  if (PANE_MODE) {
    try { window.parent.postMessage({ type: "alline-pane-call", key: chatOrgKey(current), kind }, location.origin); } catch (_) {}
    return;
  }
  if (current.isGroup) {
    if (current.isChannel || !window.GroupCall) return;
    GroupCall.start(current.id, current.name, current.avatar ? avatarUrlAbs(current.avatar) : groupAvatarFor(current.id), kind);
  } else Call.start(current.name, kind);
}
document.getElementById("cv-call").addEventListener("click", () => startCallHere("audio"));
document.getElementById("cv-video").addEventListener("click", () => startCallHere("video"));
// WatchTogether (watch.js): pick a video, then ring them.
document.getElementById("cv-watch").addEventListener("click", () => {
  if (current && !current.isGroup && window.AllineWatch) AllineWatch.openPicker(current.name);
});

// Mobile: back to the conversation list.
cvBack.addEventListener("click", () => {
  // A running Mini App owns the pane; back leaves the app, not the inbox.
  if (runningMiniApp) { closeMiniApp(); return; }
  // In a comment thread, "back" returns to the channel feed (not the inbox).
  if (current && current._comments && current._channel) { closeComments(); return; }
  homeEl.classList.remove("chat-open");
  document.querySelectorAll(".chat-row.active").forEach((r) => r.classList.remove("active"));
});
// Round back button (comments thread → channel feed).
document.getElementById("cv-cback").addEventListener("click", closeComments);

let me = null;
// Message ids already painted, so entry animations only ever run once each.
let seenMsgIds = new Set();
let firstMsgPaint = true;
let typingHideTimer = null;
let socket = null;
let allChats = [];
let query = "";
let groupsOnly = false;
let current = null; // the open conversation (a chat object)
let currentMsgs = []; // messages of the open conversation
let folder = "inbox"; // inbox | requests | unread | favorite | folder:<id>
let requests = []; // incoming message requests
let replyingTo = null; // message being replied to (with ._plain)
// Group "Reply privately": the reply stays in the group but only its sender
// and the person replied to get it (server: privateTo; text encrypted for
// those two only).
let replyPrivately = false;
let editingMessage = null; // message being edited (with ._plain)
let forwardMsg = null; // message queued for forwarding

folderInbox.addEventListener("click", () => setFolder("inbox"));
folderRequests.addEventListener("click", () => setFolder("requests"));
function setFolder(f) {
  folder = f;
  folderInbox.classList.toggle("active", f === "inbox");
  folderRequests.classList.toggle("active", f === "requests");
  document.querySelectorAll(".folders .folder[data-folder]").forEach((b) => b.classList.toggle("active", b.dataset.folder === f));
  renderCurrent();
}
function renderCurrent() {
  if (folder === "requests") renderRequests();
  else renderList();
}

// ── Chat folders: the same folders as Android, synced per account ──────────
// Built in: Inbox, Requests, Unread, Favorite. Your own folders are a name and
// the people whose 1:1 chats they show (Android ChatOrganizer). They live on
// the server (/me/folders), so every device signed in to this account shows the
// same ones, and a change anywhere arrives everywhere through the socket.
let chatFolders = [];
const FOLDER_NAME_MAX = 24;
const foldersRow = document.querySelector(".folders");
function folderNewId() { return "f" + Date.now().toString(36) + Math.random().toString(36).slice(2, 6); }
async function loadFolders() {
  try {
    const r = await API.get("/me/folders");
    if (r && Array.isArray(r.folders)) { chatFolders = r.folders; renderFolders(); }
  } catch (_) {}
}
function applyFolders(list) {
  chatFolders = Array.isArray(list) ? list : [];
  if (folder.startsWith("folder:") && !chatFolders.some((f) => "folder:" + f.id === folder)) folder = "inbox";
  renderFolders();
  setFolder(folder);
}
async function saveFolders(list) {
  try {
    const r = await API.postAuth("/me/folders", { folders: list });
    applyFolders(r && r.folders);
    return true;
  } catch (_) { toast("Couldn't save folders"); return false; }
}
function renderFolders() {
  if (!foldersRow) return;
  foldersRow.querySelectorAll(".folder[data-folder], .folder-add").forEach((n) => n.remove());
  const pill = (key, label, title) => {
    const b = el("button", "folder" + (folder === key ? " active" : ""));
    b.type = "button";
    b.dataset.folder = key;
    b.textContent = label;
    if (title) b.title = title;
    b.addEventListener("click", () => setFolder(key));
    foldersRow.appendChild(b);
    return b;
  };
  pill("unread", "Unread");
  pill("favorite", "Favorite");
  chatFolders.forEach((f) => {
    const b = pill("folder:" + f.id, f.name);
    b.addEventListener("contextmenu", (e) => {
      e.preventDefault();
      openCtxMenu([
        { label: "Edit people", icon: sfIcon("person2Fill"), fn: () => openFolderEditor(f) },
        { label: "Rename", icon: sfIcon("pencil"), fn: () => openFolderEditor(f, true) },
        { label: "Delete", icon: sfIcon("trash"), danger: true, fn: async () => {
          const ok = await confirmDialog({ title: "Delete " + f.name + "?", body: "The folder goes away on all your devices. Its chats stay in your inbox.", confirmLabel: "Delete", danger: true });
          if (ok) saveFolders(chatFolders.filter((x) => x.id !== f.id));
        } },
      ], e.clientX, e.clientY);
    });
  });
  const add = el("button", "folder-add");
  add.type = "button";
  add.title = "New folder";
  add.setAttribute("aria-label", "New folder");
  add.innerHTML = sfIcon("plus");
  add.addEventListener("click", () => openFolderEditor(null));
  foldersRow.appendChild(add);
}
/** Which chats a folder shows. null = no filter (Inbox). */
function folderFilter() {
  if (folder === "unread") return (c) => (c._unread || 0) > 0;
  if (folder === "favorite") return (c) => isFavorite(c);
  if (folder.startsWith("folder:")) {
    const f = chatFolders.find((x) => "folder:" + x.id === folder);
    if (!f) return null;
    const m = new Set(f.members);
    return (c) => !c.isGroup && m.has(String(c.name || "").toLowerCase());
  }
  return null;
}
/** New folder (existing = null), or edit one: a name and the people in it. */
function openFolderEditor(existing, focusName) {
  const picked = new Set(existing ? existing.members : []);
  const people = contactPeople().map((p) => p.name.toLowerCase());
  (existing ? existing.members : []).forEach((m) => { if (!people.includes(m)) people.push(m); });
  people.sort();
  const overlay = el("div", "confirm-overlay");
  const modal = el("div", "confirm-modal folder-editor");
  const h = el("div", "confirm-title");
  h.textContent = existing ? "Edit folder" : "New folder";
  const name = el("input", "fe-name");
  name.type = "text";
  name.maxLength = FOLDER_NAME_MAX;
  name.placeholder = "Folder name";
  name.value = existing ? existing.name : "";
  const search = el("input", "fe-search");
  search.type = "text";
  search.placeholder = "Search people";
  const list = el("div", "fe-list");
  const count = el("div", "fe-count");
  const paintCount = () => { count.textContent = picked.size === 1 ? "1 person" : picked.size + " people"; };
  const paint = () => {
    const q = search.value.trim().toLowerCase();
    list.innerHTML = "";
    const shown = people.filter((p) => !q || p.includes(q));
    if (!shown.length) { const e = el("div", "fe-empty"); e.textContent = "No people found."; list.appendChild(e); return; }
    shown.forEach((p) => {
      const row = el("button", "fe-row" + (picked.has(p) ? " on" : ""));
      row.type = "button";
      row.setAttribute("role", "checkbox");
      row.setAttribute("aria-checked", picked.has(p) ? "true" : "false");
      const chat = allChats.find((c) => !c.isGroup && String(c.name || "").toLowerCase() === p);
      row.appendChild(avatarNode(chat || { name: p }));
      const t = el("span", "fe-who");
      t.textContent = chat ? (chat.displayName || chat.name) : p;
      row.appendChild(t);
      const box = el("span", "fe-check");
      box.innerHTML = sfIcon("checkmark");
      row.appendChild(box);
      row.addEventListener("click", () => {
        if (picked.has(p)) picked.delete(p); else picked.add(p);
        row.classList.toggle("on", picked.has(p));
        row.setAttribute("aria-checked", picked.has(p) ? "true" : "false");
        paintCount();
      });
      list.appendChild(row);
    });
  };
  search.addEventListener("input", paint);
  const actions = el("div", "confirm-actions");
  const cancel = el("button", "confirm-btn confirm-cancel");
  cancel.textContent = "Cancel";
  const ok = el("button", "confirm-btn confirm-ok");
  ok.textContent = existing ? "Save" : "Create";
  actions.append(cancel, ok);
  modal.append(h, name, search, count, list, actions);
  overlay.appendChild(modal);
  document.body.appendChild(overlay);
  requestAnimationFrame(() => overlay.classList.add("show"));
  paint();
  paintCount();
  setTimeout(() => (focusName || !existing ? name : search).focus(), 60);
  const close = () => { overlay.classList.remove("show"); setTimeout(() => overlay.remove(), 180); document.removeEventListener("keydown", onKey, true); };
  const onKey = (e) => { if (e.key === "Escape") { e.preventDefault(); close(); } };
  document.addEventListener("keydown", onKey, true);
  cancel.addEventListener("click", close);
  overlay.addEventListener("click", (e) => { if (e.target === overlay) close(); });
  ok.addEventListener("click", async () => {
    const n = name.value.trim().slice(0, FOLDER_NAME_MAX);
    if (!n) { name.focus(); toast("Name the folder"); return; }
    ok.disabled = true;
    const members = [...picked];
    let next, openId = null;
    if (existing) next = chatFolders.map((f) => (f.id === existing.id ? { id: f.id, name: n, members } : f));
    else { openId = folderNewId(); next = chatFolders.concat([{ id: openId, name: n, members }]); }
    if (await saveFolders(next)) {
      close();
      if (openId) setFolder("folder:" + openId);
    } else ok.disabled = false;
  });
}

// ── helpers ─────────────────────────────────────────────
function el(tag, cls) {
  const n = document.createElement(tag);
  if (cls) n.className = cls;
  return n;
}
function initials(name) {
  return (name || "?").trim().charAt(0).toUpperCase();
}

// Match the apps' algorithmic avatar (Components.kt LiquidAvatar): a palette
// indexed by Java's String.hashCode of the name. Same colours as the app.
const AVATAR_PALETTE = [
  "#FF2D55", "#5856D6", "#4CD964", "#FF9500", "#8E8E93",
  "#FFCC00", "#007AFF", "#5AC8FA", "#AF52DE",
];
function javaHashCode(s) {
  let h = 0;
  for (let i = 0; i < s.length; i++) h = (Math.imul(31, h) + s.charCodeAt(i)) | 0;
  return h;
}
function avatarColor(name) {
  return AVATAR_PALETTE[Math.abs(javaHashCode(name || "")) % AVATAR_PALETTE.length];
}
function avatarUrlAbs(u) {
  if (!u) return null;
  if (/^https?:\/\//i.test(u)) return u;
  return u.startsWith("/") ? u : "/" + u; // same-origin static path
}
function isMine(m) {
  return me && (m.sender || "").toLowerCase() === me.username.toLowerCase();
}

// Map media tags to friendly labels; otherwise return the text unchanged.
function mediaLabel(text) {
  if (!text) return "";
  if (text.startsWith("[IMAGE]")) return "📷 Photo";
  if (text.startsWith("[VIDEO]")) return "🎥 Video";
  if (text.startsWith("[AUDIO]") || text.startsWith("[VOICE]")) return "🎤 Voice message";
  if (text.startsWith("[FILE]")) return "📎 Attachment";
  if (text.startsWith("[POLL]")) return "📊 " + text.slice(6).trim();
  // Same one-line summaries MessageDisplay.kt produces on Android, so a chat
  // list row reads identically on both clients.
  if (text.startsWith("[LOCATION]")) {
    const loc = Shares.parseLocation(text);
    return loc && loc.label ? "📍 " + loc.label : "📍 Location";
  }
  if (text.startsWith("[LIVELOC]")) return "📍 Live location";
  if (text.startsWith("[EVENT]") && window.AllineEvents) return AllineEvents.labelOf(text) || "📅 Event";
  if (text.startsWith("[CONTACT]")) {
    const c = Shares.parseContact(text);
    return c ? "👤 " + (c.name || c.phone) : "👤 Contact";
  }
  if (text.startsWith("[SONG]")) {
    const sg = Shares.parseSong(text);
    return sg ? "🎵 " + sg.title + (sg.artist ? " · " + sg.artist : "") : "🎵 Song";
  }
  return text;
}

// Decrypt (E2E) if needed, then label, for display. Async (crypto). Never throws.
// `sender`: who sent it, when known (E2E3 keeps a session per sender device).
async function plainOf(text, mine, sender) {
  try {
    if (E2E.isEncrypted(text)) {
      const d = await E2E.decrypt(text, !!mine, sender);
      if (d !== null && d === E2E.PENDING) {
        // The sender's device isn't in the key log we've verified yet. That is
        // not a failure — the log may just be behind — so say so honestly and
        // let a later render pick it up once it syncs.
        return "Waiting for the key log…";
      }
      if (d == null) {
        // Not in the wrap map: either we're not approved yet, or the message
        // predates this browser being linked (it was never wrapped for us).
        return "Message unavailable.";
      }
      return mediaLabel(d);
    }
  } catch (_) {
    /* fall through to raw text */
  }
  return mediaLabel(text);
}

// Synchronous placeholder for an as-yet-undecrypted preview.
function previewFallback(text) {
  return E2E.isEncrypted(text) ? "🔒 Encrypted" : mediaLabel(text);
}

function isMediaText(t) {
  return (
    !!t &&
    (t.startsWith("[IMAGE]") ||
      t.startsWith("[VIDEO]") ||
      t.startsWith("[AUDIO]") ||
      t.startsWith("[VOICE]") ||
      t.startsWith("[FILE]") ||
      t.startsWith("[LOCATION]") ||
      t.startsWith("[LIVELOC]") ||
      t.startsWith("[CONTACT]") ||
      t.startsWith("[SONG]"))
  );
}

// Same-origin absolute path for an uploaded media URL.
function mediaUrlAbs(u) {
  if (!u) return "";
  if (/^https?:\/\//i.test(u)) return u;
  return u.startsWith("/") ? u : "/" + u;
}
function formatBytes(n) {
  if (!n || isNaN(n)) return "";
  if (n < 1024) return n + " B";
  if (n < 1024 * 1024) return (n / 1024).toFixed(0) + " KB";
  return (n / 1024 / 1024).toFixed(1) + " MB";
}
const FILE_GLYPH = sfIcon("description");

// ── custom voice-message player ─────────────────────────
const VOICE_PLAY = sfIcon("playArrow");
const VOICE_PAUSE = sfIcon("pause");
let currentVoiceAudio = null; // only one voice note plays at a time
function fmtDur(ms) {
  const s = Math.max(0, Math.round((ms || 0) / 1000));
  return Math.floor(s / 60) + ":" + String(s % 60).padStart(2, "0");
}
// ── Alline Plus: features (parity with the Android client) ───────────────────

// Who displays a ✦ badge. The server resolves this (entitled AND not hidden)
// and returns it as `plus` alongside usernames in /chats, so the client never
// re-derives entitlement — it just remembers what it was told.
const plusBadges = Object.create(null);

function notePlusBadge(username, isPlus) {
  const k = (username || "").trim().toLowerCase();
  if (k) plusBadges[k] = !!isPlus;
}

function hasPlusBadge(username) {
  const k = (username || "").trim().toLowerCase();
  if (!k) return false;
  // Your own badge follows live entitlement rather than a cached field.
  if (me && k === (me.username || "").toLowerCase()) return !!me.plus;
  return plusBadges[k] === true;
}

// The ✦ mark itself, in the Plus gradient. Returns null when the user has no
// badge, so callers can append unconditionally.
function plusBadgeNode(username, size) {
  if (!hasPlusBadge(username)) return null;
  const s = el("span", "plus-badge");
  s.textContent = "✦";
  s.title = "Alline Plus";
  if (size) s.style.fontSize = size + "px";
  return s;
}

// ── Turbo upload ─────────────────────────────────────────────────────────────
// Plus perk. Splits a file into chunks pushed over several connections at once:
// one stream is bounded by TCP slow-start and per-connection loss recovery, so
// on a poor link several streams finish sooner and a hiccup costs one chunk
// instead of the whole transfer.
//
// Returns the URL, or null meaning "not available" — every caller falls back to
// the ordinary single-request upload, so a non-Plus account, an older server or
// a mid-flight failure all degrade quietly.
const TURBO_PARALLELISM = 4;

async function turboUpload(blob, kind, ext) {
  if (!me || !me.plus || !blob || !blob.size) return null;
  try {
    const init = await API.postAuth("/upload/turbo/init", {
      kind: kind, ext: ext, size: blob.size,
    });
    if (!init || !init.uploadId) return null;
    const chunkSize = init.chunkSize || 2 * 1024 * 1024;
    const parts = Math.ceil(blob.size / chunkSize);

    let next = 0;
    const sendOne = async (i) => {
      const slice = blob.slice(i * chunkSize, Math.min((i + 1) * chunkSize, blob.size));
      const buf = await slice.arrayBuffer();
      for (let attempt = 0; attempt < 3; attempt++) {
        // Same auth shape as API.upload: same-origin cookie + CSRF, plus the
        // legacy Bearer header for browsers that still hold a token.
        const r = await fetch(
          "/upload/turbo/part?id=" + encodeURIComponent(init.uploadId) + "&i=" + i,
          {
            method: "POST",
            credentials: "same-origin",
            headers: {
              "Content-Type": "application/octet-stream",
              "X-CSRF": API.csrf(),
              ...API._authHeaders(),
            },
            body: buf,
          }
        );
        if (r.ok) return true;
      }
      return false;
    };
    const worker = async () => {
      while (true) {
        const i = next++;
        if (i >= parts) return true;
        if (!(await sendOne(i))) return false;
      }
    };
    const results = await Promise.all(
      Array.from({ length: Math.min(TURBO_PARALLELISM, parts) }, worker)
    );
    if (results.some((ok) => !ok)) return null;

    const done = await API.postAuth("/upload/turbo/complete", { uploadId: init.uploadId });
    return done && done.url ? done.url : null;
  } catch (_) {
    return null;   // any failure → caller uses the normal upload path
  }
}

// ── Voice transcripts ────────────────────────────────────────────────────────
// Plus perk. The server transcribes and caches per audio file, so a second
// request for the same message is free and instant.
// Turn the rotating glow on/off around a message bubble. The spinner is a real
// element (see .glow-ring in styles.css) because animating a gradient angle
// needs @property, which isn't reliably supported — transform:rotate is.
function setTranscribingGlow(bubbleWrap, on) {
  if (!bubbleWrap) return;
  bubbleWrap.classList.toggle("transcribing", !!on);
  bubbleWrap.querySelectorAll(":scope > .glow-ring").forEach((n) => n.remove());
  if (!on) return;
  ["bloom", ""].forEach((extra) => {
    const ring = el("div", "glow-ring" + (extra ? " " + extra : ""));
    ring.appendChild(document.createElement("i"));
    bubbleWrap.insertBefore(ring, bubbleWrap.firstChild);
  });
}

async function transcribeVoice(url, btn, out, bubble, outWrap) {
  btn.disabled = true;
  const prev = btn.textContent;
  btn.textContent = "Transcribing…";
  // Rotating gradient ring around the bubble while the request is in flight,
  // matching the Android bubble.
  setTranscribingGlow(bubble, true);
  // Hold the glow for at least a beat. A cached transcript returns almost
  // instantly, and a one-frame flash of the animation looks like a glitch
  // rather than work being done.
  const floor = new Promise((res) => setTimeout(res, 1000));
  try {
    const [r] = await Promise.all([
      API.postAuth("/voice/transcribe", { url: url }),
      floor,
    ]);
    const text = (r && r.text ? String(r.text) : "").trim();
    out.textContent = text || "(no speech detected)";
    // Let the new content lay out at 0fr for one frame before flipping to 1fr,
    // otherwise the browser can coalesce both into a single style recalc and
    // skip the transition entirely.
    if (outWrap) requestAnimationFrame(() => outWrap.classList.add("open"));
    btn.textContent = "Hide text";
    btn.dataset.shown = "1";
  } catch (e) {
    const msg = (e && e.message) || "";
    out.textContent =
      msg === "plus_required" ? "Alline Plus required."
      : msg === "transcription_unavailable" ? "Transcription isn't available yet."
      : msg === "rate_limited" ? "Too many requests — try again in a minute."
      : "Couldn't transcribe this message.";
    await floor;                      // keep the glow steady through the error too
    if (outWrap) outWrap.classList.add("open");
    btn.textContent = prev;
  } finally {
    btn.disabled = false;
    setTranscribingGlow(bubble, false);
  }
}

function voiceNode(url, durationMs) {
  const outer = el("div", "voice-outer");
  const wrap = el("div", "voice-msg");
  const audio = document.createElement("audio");
  audio.src = url;
  audio.preload = "metadata";
  const btn = el("button", "voice-play");
  btn.type = "button";
  btn.innerHTML = VOICE_PLAY;
  const track = el("div", "voice-track");
  const fill = el("div", "voice-fill");
  track.appendChild(fill);
  const time = el("div", "voice-time");
  time.textContent = fmtDur(durationMs);
  wrap.appendChild(btn);
  wrap.appendChild(track);
  wrap.appendChild(time);

  outer.appendChild(wrap);

  // Alline Plus: transcribe.
  //
  // Shown to EVERYONE rather than hidden behind a local entitlement check. The
  // server is the authority here — it answers 402 plus_required for non-
  // subscribers — and hiding the control client-side meant that whenever `me`
  // hadn't loaded, or entitlement read stale, the feature vanished with no
  // error and no way to tell why. A visible button that explains itself beats
  // an invisible one.
  {
    const tr = el("button", "voice-tr");
    tr.type = "button";
    tr.textContent = "Transcribe";
    // Grid wrapper so the reveal can animate height smoothly (0fr -> 1fr),
    // which works with content of unknown height — max-height guesswork does not.
    const outWrap = el("div", "voice-tr-wrap");
    const out = el("div", "voice-tr-text");
    outWrap.appendChild(out);
    tr.addEventListener("click", () => {
      if (tr.dataset.shown === "1") {          // collapse
        outWrap.classList.remove("open");
        tr.dataset.shown = "";
        tr.textContent = "Transcribe";
        return;
      }
      if (out.textContent && out.dataset.done === "1") {   // already fetched
        outWrap.classList.add("open");
        tr.dataset.shown = "1";
        tr.textContent = "Hide text";
        return;
      }
      transcribeVoice(url, tr, out, tr.closest(".bubble-wrap") || wrap, outWrap)
        .then(() => { out.dataset.done = "1"; });
    });
    wrap.appendChild(tr);
    outer.appendChild(outWrap);
  }

  const dur = () => (isFinite(audio.duration) && audio.duration > 0 ? audio.duration : (durationMs || 0) / 1000);
  const setPlaying = (p) => { btn.innerHTML = p ? VOICE_PAUSE : VOICE_PLAY; };
  btn.addEventListener("click", () => {
    if (audio.paused) {
      if (currentVoiceAudio && currentVoiceAudio !== audio) currentVoiceAudio.pause();
      currentVoiceAudio = audio;
      // Settings → Media → Voice messages → Playback speed.
      audio.playbackRate = parseFloat(getPref("media::Playback speed", 1)) || 1;
      audio.play().catch(() => {});
    } else {
      audio.pause();
    }
  });
  audio.addEventListener("play", () => setPlaying(true));
  audio.addEventListener("pause", () => setPlaying(false));
  audio.addEventListener("ended", () => {
    setPlaying(false);
    fill.style.width = "0%";
    audio.currentTime = 0;
    time.textContent = fmtDur(durationMs);
    // Settings → Voice messages → Continuous playback: roll into the next note.
    if (getPref("media::Continuous playback", true) !== false) {
      const players = Array.from(messagesEl.querySelectorAll(".voice-msg"));
      const i = players.indexOf(wrap);
      const nextBtn = i >= 0 && players[i + 1] ? players[i + 1].querySelector(".voice-play") : null;
      if (nextBtn) nextBtn.click();
    }
  });
  audio.addEventListener("timeupdate", () => {
    const d = dur();
    fill.style.width = (d ? Math.min(100, (audio.currentTime / d) * 100) : 0) + "%";
    time.textContent = fmtDur(audio.currentTime * 1000);
  });
  track.addEventListener("click", (e) => {
    const r = track.getBoundingClientRect();
    const pct = Math.max(0, Math.min(1, (e.clientX - r.left) / r.width));
    const d = dur();
    if (d) {
      audio.currentTime = pct * d;
      fill.style.width = pct * 100 + "%";
    }
  });
  // `outer` carries the player plus the transcript line beneath it.
  return outer;
}

// Build a rich DOM node for a decoded media payload, or null if it isn't media.
// Chat → Auto-download media. When off, photos/videos show a tap-to-load card
// (the markers carry the URL but the heavy bytes aren't fetched until asked).
function autoDownloadOn() { return getPref("chat::Auto-download media", true) !== false; }
const DL_SVG = sfIcon("download");
function tapToLoad(kind, caption, build) {
  const ph = el("button", "media-load");
  ph.type = "button";
  ph.innerHTML = DL_SVG + "<span>Tap to load " + kind + "</span>";
  if (caption) { const c = el("div", "ml-cap"); c.textContent = caption; ph.appendChild(c); }
  ph.addEventListener("click", (e) => { e.stopPropagation(); ph.replaceWith(build()); });
  return ph;
}
/**
 * A shared location, as a card.
 *
 * The place name sits OVER the map rather than in a strip beneath it, matching
 * LocationCard on Android: the name and the place it names are the same piece
 * of information, and splitting them doubled the card's height to say the same
 * thing.
 */
function locationNode(info, live) {
  const card = el("a", "loc-card" + (live ? " loc-live" : ""));
  card.href = Shares.mapsUrl(info);
  card.target = "_blank";
  card.rel = "noopener noreferrer";
  card.appendChild(Shares.mapPreview(info.lat, info.lon, 16));

  const pin = el("div", "loc-pin");
  pin.innerHTML = sfIcon("locationOn");
  card.appendChild(pin);

  const foot = el("div", "loc-foot");
  const title = el("div", "loc-title");
  title.textContent = info.label || (live ? "Live location" : "Shared location");
  foot.appendChild(title);
  const sub = el("div", "loc-sub");
  // Coordinates as the subtitle: it is the one detail the map itself cannot
  // show, and it is what someone copies to send elsewhere.
  sub.textContent = live ? "Sharing live" : info.lat.toFixed(5) + ", " + info.lon.toFixed(5);
  foot.appendChild(sub);
  card.appendChild(foot);
  return card;
}

/**
 * A live-location announcement from another client.
 *
 * Rendered, never sent: the web has no background position loop, so offering to
 * START one here would promise updates that stop the moment the tab sleeps.
 * Showing an incoming one still matters — otherwise an Android user's live
 * share arrives as raw "[LIVELOC]a1b2|…" text.
 */
function liveLocationNode(ann) {
  const card = el("div", "loc-card loc-live-note");
  const ic = el("span", "llx-ic");
  ic.innerHTML = sfIcon("locationOn");
  const col = el("div", "llx-col");
  const t = el("div", "loc-title");
  t.textContent = ann.label || "Live location";
  const sub = el("div", "loc-sub");
  const left = ann.endsAt - Date.now();
  sub.textContent = left > 0
    ? "Sharing live · " + Math.max(1, Math.round(left / 60000)) + " min left"
    : "Live location ended";
  col.appendChild(t);
  col.appendChild(sub);
  card.appendChild(ic);
  card.appendChild(col);
  return card;
}

/** A shared contact, with the actions the platform can actually perform. */
// ── Song cards (Shares.parseSong) ────────────────────────────────────────
// Cover, title, artist, a play button right in the chat, and Open in Alline
// Music. Painted in the cover's own colours, deep enough for white text.

const songColorCache = new Map();
function songColors(url, done) {
  if (!url) return;
  const hit = songColorCache.get(url);
  if (hit) { done(hit); return; }
  const img = new Image();
  img.crossOrigin = "anonymous";
  img.onload = () => {
    try {
      const c = document.createElement("canvas");
      c.width = 24; c.height = 24;
      const g = c.getContext("2d", { willReadFrequently: true });
      g.drawImage(img, 0, 0, 24, 24);
      const d = g.getImageData(0, 0, 24, 24).data;
      const bins = new Map();
      for (let i = 0; i < d.length; i += 4) {
        const k = ((d[i] >> 5) << 6) | ((d[i + 1] >> 5) << 3) | (d[i + 2] >> 5);
        const b = bins.get(k) || { n: 0, r: 0, g: 0, b: 0 };
        b.n++; b.r += d[i]; b.g += d[i + 1]; b.b += d[i + 2];
        bins.set(k, b);
      }
      const ranked = [...bins.values()].sort((a, b) => b.n - a.n).map((v) => [v.r / v.n, v.g / v.n, v.b / v.n]);
      const far = (a, b) => (a[0] - b[0]) ** 2 + (a[1] - b[1]) ** 2 + (a[2] - b[2]) ** 2 > 42 * 42;
      const out = [];
      for (const col of ranked) { if (out.length === 3) break; if (out.every((o) => far(o, col))) out.push(col); }
      if (!out.length) out.push([58, 58, 60]);
      while (out.length < 3) { const f = out.length === 1 ? 0.7 : 1.35; out.push(out[0].map((x) => Math.min(255, x * f))); }
      const tone = ([r, g, b]) => {
        const mx = Math.max(r, g, b) / 255, mn = Math.min(r, g, b) / 255, l = (mx + mn) / 2;
        let h = 0;
        if (mx !== mn) {
          const dd = mx - mn, rr = r / 255, gg = g / 255, bb = b / 255;
          h = mx === rr ? ((gg - bb) / dd) % 6 : mx === gg ? (bb - rr) / dd + 2 : (rr - gg) / dd + 4;
          h = (h * 60 + 360) % 360;
        }
        const s0 = mx === mn ? 0 : (mx - mn) / (1 - Math.abs(2 * l - 1));
        const sat = s0 > 0.1 ? Math.min(0.85, Math.max(0.3, s0)) : s0;
        return "hsl(" + Math.round(h) + " " + Math.round(sat * 100) + "% " + Math.round(Math.min(0.42, Math.max(0.14, l)) * 100) + "%)";
      };
      const colors = out.map(tone);
      songColorCache.set(url, colors);
      done(colors);
    } catch (_) { /* a picture we may not read; the card stays dark */ }
  };
  img.src = url;
}

function songNode(song) {
  const card = el("div", "sg-card");
  const top = el("div", "sg-top");
  const art = el("img", "sg-art");
  art.alt = "";
  art.loading = "lazy";
  if (song.artwork) art.src = song.artwork;
  const words = el("div", "sg-words");
  const title = el("div", "sg-title");
  title.textContent = song.title;
  const artist = el("div", "sg-artist");
  artist.textContent = song.artist;
  words.append(title, artist);
  const play = el("button", "sg-play");
  play.type = "button";
  play.disabled = !song.preview;
  top.append(art, words, play);
  const bar = el("div", "sg-bar");
  const fill = el("div", "sg-fill");
  bar.appendChild(fill);
  const open = el("button", "sg-open");
  open.type = "button";
  const appIcon = el("img", "sg-app");
  appIcon.alt = "";
  appIcon.src = "/miniapps/icons/music.png";
  const appName = el("span", "sg-app-name");
  appName.textContent = "Alline Music";
  const go = el("span", "sg-go");
  go.textContent = "Open";
  go.insertAdjacentHTML("beforeend", sfIcon("chevronRight"));
  open.append(appIcon, appName, go);
  card.append(top, bar, open);

  songColors(song.artwork, (c) => {
    card.style.background = "linear-gradient(135deg, " + c[0] + ", " + c[1] + " 55%, " + c[2] + ")";
  });

  let frame = 0;
  const paint = () => {
    const st = maMusic.state();
    const current = st.id === song.id;
    const on = current && st.playing;
    if (play.dataset.state !== String(on)) {
      play.dataset.state = String(on);
      play.innerHTML = sfIcon(on ? "pauseFill" : "playFill");
      play.setAttribute("aria-label", on ? "Pause" : "Play");
      play.classList.remove("sg-swap"); void play.offsetWidth; play.classList.add("sg-swap");
    }
    card.classList.toggle("sg-current", current);
    cancelAnimationFrame(frame);
    if (current) {
      const tick = () => {
        const clock = maMusic.clock();
        const f = clock && clock.durationMs ? clock.positionMs / clock.durationMs : 0;
        fill.style.transform = "scaleX(" + Math.min(1, Math.max(0, f)) + ")";
        if (card.isConnected && maMusic.state().id === song.id) frame = requestAnimationFrame(tick);
      };
      tick();
    } else fill.style.transform = "scaleX(0)";
  };
  paint();
  const unwatch = maMusic.watch(() => { if (!card.isConnected) { unwatch(); return; } paint(); });

  play.addEventListener("click", (e) => {
    e.stopPropagation();
    const st = maMusic.state();
    if (st.id === song.id) { st.playing ? maMusic.pause() : maMusic.resume(); return; }
    try { maMusic.play(song, null).catch(() => {}); } catch (err) { toast((err && err.message) || "Couldn't play this song"); }
  });
  open.addEventListener("click", (e) => {
    e.stopPropagation();
    openMiniAppOnSong("com.alline.music", song);
  });
  return card;
}

/** A song card's "Open": the app joins your chats if needed, then opens on the song. */
async function openMiniAppOnSong(id, song) {
  if (!miniAppCatalog) { try { await loadMiniAppCatalog(); } catch (e) {} }
  const entry = maById(id);
  if (!entry) { toast("Alline Music isn't available here yet."); return; }
  if (!maIsInstalled(id)) maInstall(id);
  await openMiniApp(entry);
  if (runningMiniApp && runningMiniApp.entry === entry && runningMiniApp.host) {
    // Held by the host until the app has started, then shown (index -1: nothing plays yet).
    runningMiniApp.host.music({ song: song, playing: false, index: -1, count: 0, action: "open" });
  }
}

function contactNode(info) {
  const card = el("div", "ct-card");
  const head = el("div", "ct-head");

  const av = el("div", "ct-av");
  av.textContent = (info.name || info.phone || "?").trim().charAt(0).toUpperCase();
  // Same deterministic colour the rest of the app gives a nameless avatar.
  av.style.background = letterBackground(info.name || info.phone || "?");
  av.classList.add("avatar-letter");
  head.appendChild(av);

  const col = el("div", "ct-col");
  const nm = el("div", "ct-name");
  nm.textContent = info.name || "Contact";
  col.appendChild(nm);
  if (info.phone) {
    const ph = el("div", "ct-phone");
    ph.textContent = info.phone;
    col.appendChild(ph);
  }
  head.appendChild(col);
  card.appendChild(head);

  const actions = el("div", "ct-actions");
  if (info.phone) {
    const call = el("a", "ct-btn");
    call.href = "tel:" + info.phone.replace(/[^+\d]/g, "");
    call.textContent = "Call";
    actions.appendChild(call);
  }
  // Only offer "Message" when they are actually on Alline — otherwise the
  // button opens a conversation with a username that does not exist.
  if (info.username) {
    const msg = el("button", "ct-btn");
    msg.type = "button";
    msg.textContent = "Message";
    msg.addEventListener("click", (e) => {
      e.stopPropagation();
      // Same shape selectChat is given everywhere else a conversation is
      // opened by username; the row it belongs to is found on the next render.
      selectChat({ name: info.username, isGroup: false, status: "accepted" });
    });
    actions.appendChild(msg);
  }
  if (actions.childElementCount) card.appendChild(actions);
  return card;
}

function mediaNode(raw) {
  if (!raw) return null;
  // Shares first: they are cheap to test and must never fall through to the
  // text path, which would print the raw marker.
  const loc = Shares.parseLocation(raw);
  if (loc) return locationNode(loc, false);
  const live = Shares.parseLiveLocation(raw);
  if (live) return liveLocationNode(live);
  const contact = Shares.parseContact(raw);
  if (contact) return contactNode(contact);
  const song = Shares.parseSong(raw);
  if (song) return songNode(song);
  if (raw.startsWith("[SONG]")) return null;
  if (raw.startsWith("[IMAGE]")) {
    const p = raw.slice(7).split("|");
    const url = mediaUrlAbs(p[0]);
    const caption = (p[2] || "").trim();
    const build = () => {
      const wrap = el("div", "media-wrap");
      const img = el("img", "media-img");
      img.src = url;
      img.loading = "lazy";
      img.alt = "Photo";
      img.addEventListener("click", () => openMediaFrom(img, "image", url));
      wrap.appendChild(img);
      if (caption) {
        const c = el("div", "media-caption");
        c.textContent = caption;
        wrap.appendChild(c);
      }
      return wrap;
    };
    return autoDownloadOn() ? build() : tapToLoad("photo", caption, build);
  }
  if (raw.startsWith("[VIDEO]")) {
    const p = raw.slice(7).split("|");
    const url = mediaUrlAbs(p[0]);
    const poster = p[1] ? mediaUrlAbs(p[1]) : "";
    const caption = (p[3] || "").trim();
    const build = () => {
    const wrap = el("div", "media-wrap");
    // A preview in the bubble; clicking opens the viewer, which plays it.
    const tile = el("button", "media-video-tile");
    tile.type = "button";
    tile.setAttribute("aria-label", "Play video");
    const v = el("video", "media-video");
    v.src = url;
    v.preload = "metadata";
    v.playsInline = true;
    v.muted = true;
    if (poster) v.poster = poster;
    // Settings → Media Controlling → Autoplay videos: a silent looping preview
    // in the bubble (browsers only autoplay muted).
    if (getPref("media::Autoplay videos", false)) { v.autoplay = true; v.loop = true; }
    tile.appendChild(v);
    const mark = el("span", "media-video-play");
    mark.innerHTML = sfIcon("playFill");
    tile.appendChild(mark);
    tile.addEventListener("click", () => openMediaFrom(tile, "video", url, poster));
    wrap.appendChild(tile);
    if (caption) {
      const c = el("div", "media-caption");
      c.textContent = caption;
      wrap.appendChild(c);
    }
    return wrap;
    };
    return autoDownloadOn() ? build() : tapToLoad("video", caption, build);
  }
  if (raw.startsWith("[VOICE]") || raw.startsWith("[AUDIO]")) {
    const p = raw.slice(7).split("|");
    return voiceNode(mediaUrlAbs(p[0]), parseInt(p[1], 10) || 0);
  }
  if (raw.startsWith("[FILE]")) {
    const p = raw.slice(6).split("|");
    const url = mediaUrlAbs(p[0]);
    const name = p[1] || "File";
    const size = p[2] ? formatBytes(parseInt(p[2], 10)) : "";
    const skin = p[3] ? mediaUrlAbs(p[3]) : "";
    const caption = (p[4] || "").trim();
    const card = el("a", "media-file");
    card.href = url;
    card.target = "_blank";
    card.rel = "noopener";
    card.setAttribute("download", name);
    let ic;
    if (skin) {
      // Custom "skin" preview image set in the document modal.
      ic = el("span", "media-file-ic skin");
      const img = el("img");
      img.src = skin;
      img.alt = "";
      img.loading = "lazy";
      // If the skin can't load, fall back to the generic file glyph (no broken icon).
      img.onerror = () => {
        ic.classList.remove("skin");
        ic.innerHTML = FILE_GLYPH;
      };
      ic.appendChild(img);
    } else {
      ic = el("span", "media-file-ic");
      ic.innerHTML = FILE_GLYPH;
    }
    const meta = el("div", "media-file-meta");
    const nm = el("div", "media-file-name");
    nm.textContent = name;
    const sz = el("div", "media-file-size");
    sz.textContent = size;
    meta.appendChild(nm);
    meta.appendChild(sz);
    card.appendChild(ic);
    card.appendChild(meta);
    if (!caption) return card;
    const wrap = el("div", "media-wrap");
    wrap.appendChild(card);
    const c = el("div", "media-caption");
    c.textContent = caption;
    wrap.appendChild(c);
    return wrap;
  }
  return null;
}

// Decrypt (E2E) if needed, returning the RAW text (no media labelling), or null
// if it can't be decrypted. Never throws.
async function decryptRaw(text, mine, sender) {
  try {
    if (E2E.isEncrypted(text)) {
      const d = await E2E.decrypt(text, !!mine, sender); // may be null
      // PENDING has no raw text to copy, edit or forward — treat it as absent
      // rather than letting a sentinel object reach the UI as "[object Object]".
      return d !== null && d === E2E.PENDING ? null : d;
    }
  } catch (_) {}
  return text;
}

// Fully decode a thread message for display + menu actions:
//   _plain   = display text (labelled, or "Message unavailable.")
//   _raw     = decrypted text without media labelling (for copy/edit/forward)
//   _isMedia = is this an attachment placeholder?
//   _replyPlain = decrypted reply-preview text (matches the apps: the quote is
//                 E2E-encrypted on the wire, decrypted in the same direction).
async function decodeMessage(m) {
  if (m.isDeleted) {
    m._plain = null;
    m._raw = null;
    m._isMedia = false;
    m._replyPlain = null;
    return;
  }
  const mine = isMine(m);
  const raw = await decryptRaw(m.text, mine, m.sender);
  m._raw = raw;
  m._isMedia = isMediaText(raw);
  m._plain = raw == null ? "Message unavailable." : mediaLabel(raw);

  if (m.replyToText || m.replyToId || m.replyToSender) {
    let rp = null;
    // 1) Decrypt the stored encrypted quote (wire-compatible with the apps).
    if (m.replyToText) {
      const r = await decryptRaw(m.replyToText, mine, m.sender);
      if (r != null) rp = mediaLabel(r);
    }
    // 2) Fallback: rebuild the quote from the original message if it's loaded.
    //    Robust against older quotes the server truncated before the fix.
    if (rp == null) rp = await quoteFromOriginal(m.replyToId);
    m._replyPlain = rp == null ? "Message unavailable." : rp;
  } else {
    m._replyPlain = null;
  }
}

// Resolve a reply quote from the referenced message in the open thread (keyed
// on replyToId, which is short and never truncated). Returns a display string
// or null if the original isn't loaded / can't be decrypted.
async function quoteFromOriginal(replyToId) {
  if (!replyToId) return null;
  const orig = currentMsgs.find((x) => x.id === replyToId);
  if (!orig || orig.isDeleted) return null;
  let raw = orig._raw;
  if (raw === undefined) raw = await decryptRaw(orig.text, isMine(orig), orig.sender);
  return raw == null ? null : mediaLabel(raw);
}

// ── sidebar list ────────────────────────────────────────
// The letter avatar, exactly as Android's LiquidAvatar draws it: the palette
// colour for the name, a white sheen fading down from the top, and the
// initial in white rounded bold. Like Android ("Initial follows the label"),
// colour and letter come from the name shown on screen.
function letterBackground(label) {
  return "linear-gradient(180deg, rgba(255,255,255,0.35), rgba(255,255,255,0)), " + avatarColor(label);
}
function letterAvatar(chat, cls) {
  const label = chat.displayName || chat.name || "?";
  const div = el("div", (cls || "avatar") + " avatar-letter");
  div.style.background = letterBackground(label);
  div.textContent = initials(label);
  return div;
}
// Gated photos need the media cookie, which any signed-in request refreshes.
// The list paints avatars from cache before that first request, so a cookie
// that had expired, or that belonged to an account switched away from, made
// every photo 403 and stay a letter. One refresh, shared by all images.
let mediaCookieRefresh = null;
function refreshMediaCookie() {
  return mediaCookieRefresh || (mediaCookieRefresh = API.get("/me").catch(() => {}));
}
/** On a failed load: refresh the cookie, try once more, then show `fallback()`. */
function retryAvatarImage(img, url, fallback) {
  let retried = false;
  img.onerror = () => {
    if (retried) { img.replaceWith(fallback()); return; }
    retried = true;
    refreshMediaCookie().then(() => { img.src = url + (url.includes("?") ? "&" : "?") + "r=1"; });
  };
}
function avatarNode(chat, cls) {
  const url = avatarUrlAbs(chat.avatar);
  if (url) {
    const img = el("img", cls || "avatar");
    img.src = url;
    img.alt = chat.displayName || chat.name;
    retryAvatarImage(img, url, () => letterAvatar(chat, cls));
    return img;
  }
  return letterAvatar(chat, cls);
}

const MUTE_SVG = sfIcon("notificationsOff");

function chatRow(chat) {
  const row = el("div", "chat-row");
  if (current && sameChat(chat, current)) row.classList.add("active");
  // Active-story peers get a gradient ring (grey once viewed); tap → their story.
  if (!chat.isGroup && chat.hasStory) {
    const ring = storyRingWrap(avatarNode(chat), () => openStoryViewer(chat.name));
    if (!storyUnseen(chat)) ring.classList.add("seen");
    row.appendChild(ring);
  } else {
    row.appendChild(avatarNode(chat));
  }

  const main = el("div", "chat-main");
  const top = el("div", "chat-top");
  const name = el("div", "chat-name");
  const nameText = el("span", "cn-text");
  nameText.textContent = chat.displayName || chat.name;
  name.appendChild(nameText);
  if (!chat.isGroup) {
    const pb = plusBadgeNode(chat.name, 12);
    if (pb) name.appendChild(pb);
  }
  if (chat.isChannel) {
    const kind = el("span", "chat-kind");
    kind.title = "Channel";
    kind.innerHTML =
      sfIcon("megaphoneFill");
    name.appendChild(kind);
  }
  if (chat.muted) {
    const mi = el("span", "chat-mute");
    mi.innerHTML = MUTE_SVG;
    name.appendChild(mi);
  }
  if (isFavorite(chat)) {
    const fi = el("span", "chat-fav");
    fi.title = "Favorite";
    fi.innerHTML = sfIcon("starFill");
    name.appendChild(fi);
  }
  if (chat.status === "pending") {
    const pill = el("span", "pill");
    pill.textContent = chat.iSentRequest ? "Sent" : "Request";
    name.appendChild(pill);
  }
  top.appendChild(name);
  const time = el("div", "chat-time");
  // Format client-side from the raw timestamp so "24-hour time" applies; fall
  // back to the server's preformatted string if no timestamp is present.
  time.textContent = chat.lastTimestamp ? fmtClock(chat.lastTimestamp) : chat.time || "";
  top.appendChild(time);
  if (chat._unread > 0) {
    // Muted chats keep a count but render it grey (and don't feed the nav badge).
    const u = el("div", "chat-unread" + (chat.muted ? " muted" : ""));
    u.textContent = chat._unread > 99 ? "99+" : chat._unread;
    top.appendChild(u);
  }

  const last = el("div", "chat-last");
  last.textContent = chat._preview != null ? chat._preview : previewFallback(chat.lastMessage);

  main.appendChild(top);
  main.appendChild(last);
  row.appendChild(main);

  row.dataset.chatKey = chatOrgKey(chat);
  row.dataset.chatName = chat.displayName || chat.name || "";
  row.addEventListener("click", (e) => {
    if (row.dataset.dragged === "1") { row.dataset.dragged = ""; e.preventDefault(); return; } // a drag, not a tap
    selectChat(chat, row);
  });
  row.addEventListener("contextmenu", (e) => {
    e.preventDefault();
    openChatMenu(chat, e.clientX, e.clientY);
  });
  return row;
}

// ── WatchTogether's Messages sidebar borrows the real conversation pane ──
// Moved, not copied: one composer, one encrypted send path, every feature —
// the web twin of Android embedding its real ChatScreen in the watch panel.
// restore() puts the pane back where it lives and reopens whatever chat was
// open before (or the empty state).
const chatPaneHome = { parent: chatViewEl.parentNode, next: chatViewEl.nextSibling };
let chatPaneLoan = null;
const chatPane = {
  /** The 1:1 conversations, newest first, as the sidebar lists them. */
  dms() {
    return allChats
      .filter((c) => !c.isGroup && !c.isChannel && c.name)
      .map((c) => ({
        name: c.name,
        title: c.displayName || c.name,
        preview: c._preview != null ? c._preview : previewFallback(c.lastMessage),
        unread: c._unread || 0,
        avatar: () => avatarNode(c),
      }));
  },
  async open(container, username) {
    if (!chatPaneLoan) {
      chatPaneLoan = { prev: current, chatOpen: homeEl.classList.contains("chat-open") };
    }
    container.appendChild(chatViewEl);
    chatViewEl.classList.add("in-watch");
    const lc = String(username || "").toLowerCase();
    const chat = allChats.find((c) => !c.isGroup && (c.name || "").toLowerCase() === lc) ||
      { name: lc, isGroup: false, status: "accepted" };
    await selectChat(chat);
    try { msgInput.focus({ preventScroll: true }); } catch (_) {}
  },
  restore() {
    if (!chatPaneLoan) return;
    const loan = chatPaneLoan;
    chatPaneLoan = null;
    chatViewEl.classList.remove("in-watch");
    chatPaneHome.parent.insertBefore(chatViewEl, chatPaneHome.next);
    if (loan.prev) {
      selectChat(loan.prev);
    } else {
      current = null;
      chatViewEl.classList.add("hidden");
      emptyStateEl.classList.remove("hidden");
      document.querySelectorAll(".chat-row.active").forEach((r) => r.classList.remove("active"));
    }
    if (!loan.chatOpen) homeEl.classList.remove("chat-open");
    renderCurrent();
  },
};

function sameChat(a, b) {
  if (!a || !b) return false;
  if (a.isGroup || b.isGroup) return a.id === b.id;
  return (a.name || "").toLowerCase() === (b.name || "").toLowerCase();
}

// ── Chat organiser: Favorite and Archive, as on Android (ChatOrganizer) ──
// Like Android, kept on this device, per account. Favourites sit at the top;
// archived chats move into a collapsible "Archived" section at the bottom.
const chatOrg = { archived: new Set(), favorites: new Set(), user: "", open: false };
function chatOrgKey(c) { return c.isGroup || c.id ? String(c.id) : "dm:" + String(c.name || "").toLowerCase(); }
function chatOrgLoad() {
  const u = (me && me.username || "").toLowerCase();
  if (chatOrg.user === u) return;
  chatOrg.user = u;
  const v = getPref("chatOrganizer::" + u, {}) || {};
  chatOrg.archived = new Set(Array.isArray(v.archived) ? v.archived : []);
  chatOrg.favorites = new Set(Array.isArray(v.favorites) ? v.favorites : []);
}
function chatOrgSave() {
  setPref("chatOrganizer::" + chatOrg.user, { archived: [...chatOrg.archived], favorites: [...chatOrg.favorites] });
}
function isArchived(c) { chatOrgLoad(); return chatOrg.archived.has(chatOrgKey(c)); }
function isFavorite(c) { chatOrgLoad(); return chatOrg.favorites.has(chatOrgKey(c)); }
function setChatFlag(set, c, on) {
  chatOrgLoad();
  const k = chatOrgKey(c);
  if (on) chatOrg[set].add(k); else chatOrg[set].delete(k);
  chatOrgSave();
  renderCurrent();
}

function renderList() {
  requestsEl.classList.add("hidden");
  const q = query.trim().toLowerCase();
  const matched = allChats.filter((c) => {
    if (groupsOnly && !c.isGroup) return false;
    if (q && !(c.name || "").toLowerCase().includes(q)) return false;
    return true;
  });
  // A folder other than Inbox shows only its own chats, archived or not —
  // the folder IS the filter (as on Android).
  const inFolder = folderFilter();
  if (inFolder) {
    const rows = matched.filter(inFolder);
    chatsEl.innerHTML = "";
    if (!rows.length) {
      emptyEl.textContent = q ? "No matches." : "Nothing in this folder yet.";
      emptyEl.classList.remove("hidden");
      chatsEl.classList.add("hidden");
      return;
    }
    emptyEl.classList.add("hidden");
    chatsEl.classList.remove("hidden");
    rows.forEach((c) => chatsEl.appendChild(chatRow(c)));
    return;
  }
  // Searching shows everything; otherwise archived chats wait in their section.
  const archivedList = q ? [] : matched.filter(isArchived);
  const list = (q ? matched : matched.filter((c) => !isArchived(c)))
    .map((c, i) => ({ c, i, f: isFavorite(c) ? 0 : 1 }))
    .sort((a, b) => a.f - b.f || a.i - b.i)
    .map((x) => x.c);
  chatsEl.innerHTML = "";
  // Installed Mini Apps sit at the top of the inbox as system rows, the same
  // way Notes and Support do on the other clients. Built before the empty check,
  // not after: an account with no conversations still has its apps, and the
  // early return used to hide them behind "No conversations yet."
  // Notes and Alline Advice first, as on Android (builtin-apps.js).
  const appRows = (window.AllineBuiltins ? AllineBuiltins.rows(q) : []).concat(maInboxRows(q));
  if (list.length === 0 && appRows.length === 0 && archivedList.length === 0) {
    emptyEl.textContent = allChats.length ? "No matches." : "No conversations yet.";
    emptyEl.classList.remove("hidden");
    chatsEl.classList.add("hidden");
    return;
  }
  emptyEl.classList.add("hidden");
  chatsEl.classList.remove("hidden");
  appRows.forEach((r) => chatsEl.appendChild(r));
  list.forEach((c) => chatsEl.appendChild(chatRow(c)));
  if (archivedList.length) {
    const head = el("button", "chat-archived-head" + (chatOrg.open ? " open" : ""));
    head.type = "button";
    head.setAttribute("aria-expanded", chatOrg.open ? "true" : "false");
    head.innerHTML = sfIcon("archive") + '<span>Archived</span><span class="cah-n">' + archivedList.length + "</span>" + sfIcon("chevronDown");
    head.addEventListener("click", () => { chatOrg.open = !chatOrg.open; renderCurrent(); });
    chatsEl.appendChild(head);
    if (chatOrg.open) archivedList.forEach((c) => chatsEl.appendChild(chatRow(c)));
  }
}

/** One inbox row for a Mini App — published or debug. */
function maInboxRow(entry) {
  const row = el("div", "chat-row ma-inbox-row");
  row.appendChild(maIconNode(entry));
  const main = el("div", "chat-main");
  const top = el("div", "chat-top");
  const nm = el("div", "chat-name");
  nm.textContent = entry.name;
  top.appendChild(nm);
  const tag = el("span", "ma-tag" + (entry.debug ? " ma-tag-debug" : ""));
  tag.textContent = entry.debug ? "Debug" : "App";
  top.appendChild(tag);
  main.appendChild(top);
  const last = el("div", "chat-last");
  last.textContent = entry.tagline || entry.category || "";
  main.appendChild(last);
  row.appendChild(main);
  row.addEventListener("click", () => openMiniApp(entry));
  return row;
}

/** Inbox rows for installed Mini Apps, filtered by the same search box. */
function maInboxRows(q) {
  const rows = [];
  // The developer's own debug build sits above everything else: it is the app
  // they are actively working on, and it belongs to this account alone.
  const dbg = maDebugEntry();
  if (dbg && (!q || (dbg.name || "").toLowerCase().includes(q))) rows.push(maInboxRow(dbg));

  const ids = maInstalled();
  if (!ids.length || !miniAppCatalog) return rows;
  return rows.concat(
    ids
      .map(maById)
      .filter(Boolean)
      .filter((a) => !q || (a.name || "").toLowerCase().includes(q))
      .map(maInboxRow)
  );
}

// ── Requests folder ─────────────────────────────────────
function updateReqBadge() {
  const n = requests.length + joinReqCount();
  if (n > 0) {
    reqBadge.textContent = n;
    reqBadge.classList.remove("hidden");
  } else {
    reqBadge.classList.add("hidden");
  }
}

async function fetchRequests() {
  try {
    const r = await API.get("/requests?username=" + encodeURIComponent(me.username));
    requests = Array.isArray(r) ? r : [];
    learnNames();
  } catch (_) {
    requests = [];
  }
  updateReqBadge();
  updateNavBadge();
  if (folder === "requests") renderRequests();
}

async function renderRequests() {
  chatsEl.classList.add("hidden");
  const q = query.trim().toLowerCase();
  const list = requests.filter((r) => !q || (r.sender || "").toLowerCase().includes(q));
  const joins = joinReqList().filter((r) => !q || (r.username + " " + (r.name || "") + " " + r.groupName).toLowerCase().includes(q));
  requestsEl.innerHTML = "";
  if (list.length === 0 && joins.length === 0) {
    emptyEl.textContent = requests.length || joinReqCount() ? "No matches." : "No requests.";
    emptyEl.classList.remove("hidden");
    requestsEl.classList.add("hidden");
    return;
  }
  emptyEl.classList.add("hidden");
  requestsEl.classList.remove("hidden");
  // People asking to join groups you own.
  if (joins.length) {
    requestsEl.appendChild(Object.assign(el("div", "req-section"), { textContent: "Join requests" }));
    joins.forEach((r) => requestsEl.appendChild(joinRequestRow(r)));
  }
  if (list.length) {
    if (joins.length) requestsEl.appendChild(Object.assign(el("div", "req-section"), { textContent: "Message requests" }));
    for (const req of list) requestsEl.appendChild(await requestRow(req));
  }
}
/** "Leo wants to join Group" — Approve / Decline, in the same look as a message request. */
function joinRequestRow(r) {
  const row = el("div", "req-row");
  const top = el("div", "req-top");
  top.appendChild(avatarNode({ name: r.name || r.username, avatar: r.avatar }));
  const main = el("div", "req-main");
  const name = el("div", "req-name");
  name.textContent = r.name || r.username;
  const text = el("div", "req-text");
  text.textContent = "Wants to join " + r.groupName;
  main.append(name, text);
  top.appendChild(main);
  row.appendChild(top);
  const actions = el("div", "req-actions");
  const approve = el("button", "req-btn accept");
  approve.type = "button";
  approve.textContent = "Approve";
  const decline = el("button", "req-btn decline");
  decline.type = "button";
  decline.textContent = "Decline";
  approve.addEventListener("click", () => { approve.disabled = decline.disabled = true; settleJoinRequest(r.groupId, r.username, true); });
  decline.addEventListener("click", () => { approve.disabled = decline.disabled = true; settleJoinRequest(r.groupId, r.username, false); });
  actions.append(approve, decline);
  row.appendChild(actions);
  return row;
}

async function requestRow(req) {
  const row = el("div", "req-row");
  const top = el("div", "req-top");
  top.appendChild(avatarNode({ name: nameFor(req.sender), avatar: req.avatar }));
  const main = el("div", "req-main");
  const name = el("div", "req-name");
  name.textContent = nameFor(req.sender);
  const text = el("div", "req-text");
  const t = await plainOf(req.text, false, req.sender);
  text.textContent = t && t !== "Message unavailable." ? t : "Wants to connect";
  main.appendChild(name);
  main.appendChild(text);
  top.appendChild(main);
  row.appendChild(top);

  const actions = el("div", "req-actions");
  const accept = el("button", "req-btn accept");
  accept.textContent = "Accept";
  const decline = el("button", "req-btn decline");
  decline.textContent = "Decline";
  accept.addEventListener("click", () => respondRequest(req, true, accept, decline));
  decline.addEventListener("click", () => respondRequest(req, false, accept, decline));
  actions.appendChild(accept);
  actions.appendChild(decline);
  row.appendChild(actions);
  return row;
}

async function respondRequest(req, accept, acceptBtn, declineBtn) {
  acceptBtn.disabled = true;
  declineBtn.disabled = true;
  try {
    if (accept) await API.postAuth("/accept_chat", { chatId: req.id });
    else await API.postAuth("/chats/delete", { chatId: req.id, alsoForPeer: false });
    requests = requests.filter((r) => r.id !== req.id);
    updateReqBadge();
    if (accept) await refreshChats(); // it now appears in Inbox
    renderRequests();
  } catch (e) {
    acceptBtn.disabled = false;
    declineBtn.disabled = false;
  }
}

// ── chat view ───────────────────────────────────────────
// ── Photo bubbles ─────────────────────────────────────────
// The picture is the bubble. It is laid out a little past the bubble on the
// tail side (PHOTO_TAIL_OUT) and below it (PHOTO_TAIL_DROP), then clipped to
// ONE path: the rounded bubble plus a larger tail, so the photo runs into the
// tail with no seam and no border. The path depends on the rendered size, so
// it is rebuilt by a ResizeObserver (which runs after layout, before paint).
const PHOTO_TAIL_OUT = 14;   // px past the bubble edge (the text tail: 10.2)
const PHOTO_TAIL_DROP = 2;   // px below the bubble (text: 1.5)
const PHOTO_TAIL_W = 22;     // the tail's box (text: 16 x 18)
const PHOTO_TAIL_H = 26;
const photoClips = new WeakMap(); // media-wrap -> { mine, tail }
const photoObserver = typeof ResizeObserver === "function"
  ? new ResizeObserver((entries) => entries.forEach((e) => clipPhoto(e.target)))
  : null;

function isPhotoBubble(b) {
  // Reaction chips don't count: on a photo they sit over its corner.
  const kids = [...b.children].filter((n) => !n.classList.contains("reactions"));
  if (!b.classList.contains("media") || kids.length !== 1) return false;
  const mw = kids[0];
  if (!mw.classList.contains("media-wrap") || mw.children.length !== 1) return false;
  const media = mw.firstElementChild;
  return media.classList.contains("media-img") || media.classList.contains("media-video-tile");
}

function makePhotoBubble(b, wrap, mine, withTail) {
  const mw = b.querySelector(":scope > .media-wrap");
  b.classList.add("photo");
  if (withTail) {
    const t = wrap.querySelector(":scope > .tail");
    if (t) t.remove();
    mw.classList.add("photo-tail");
  }
  photoClips.set(mw, { mine, tail: withTail });
  if (photoObserver) photoObserver.observe(mw);
}

function clipPhoto(mw) {
  const o = photoClips.get(mw);
  if (!o) return;
  const W = mw.offsetWidth, H = mw.offsetHeight;
  if (!W || !H) return;
  const ext = o.tail ? PHOTO_TAIL_OUT : 0;
  const drop = o.tail ? PHOTO_TAIL_DROP : 0;
  const rad = parseFloat(getComputedStyle(document.documentElement).getPropertyValue("--bubble-radius")) || 28;
  // Theirs: the bubble starts `ext` in from the left; the tail hangs at bottom-left.
  // Mine: the mirror image (x -> W - x).
  const X = (x) => (o.mine ? W - x : x);
  const f = (n) => Math.round(n * 100) / 100;
  const x0 = ext, x1 = W, y0 = 0, y1 = H - drop;
  const r = Math.max(0, Math.min(rad, (x1 - x0) / 2, (y1 - y0) / 2));
  // Rounded rect, clockwise (in mirrored space it flips with the tail, so the
  // two sub-paths always wind the same way and fill as one shape).
  let d = "M" + f(X(x0 + r)) + " " + f(y0) +
    " L" + f(X(x1 - r)) + " " + f(y0) +
    " A" + r + " " + r + " 0 0 " + (o.mine ? 0 : 1) + " " + f(X(x1)) + " " + f(y0 + r) +
    " L" + f(X(x1)) + " " + f(y1 - r) +
    " A" + r + " " + r + " 0 0 " + (o.mine ? 0 : 1) + " " + f(X(x1 - r)) + " " + f(y1) +
    " L" + f(X(x0 + r)) + " " + f(y1) +
    " A" + r + " " + r + " 0 0 " + (o.mine ? 0 : 1) + " " + f(X(x0)) + " " + f(y1 - r) +
    " L" + f(X(x0)) + " " + f(y0 + r) +
    " A" + r + " " + r + " 0 0 " + (o.mine ? 0 : 1) + " " + f(X(x0 + r)) + " " + f(y0) + " Z";
  if (o.tail) {
    // The same hook the text tail draws (20 x 20 units), in a bigger box at the
    // bottom corner: M20 0 L20 11 C20 15 14 17 5 17 C10 15 13 12 13 0 Z.
    const sx = PHOTO_TAIL_W / 20, sy = PHOTO_TAIL_H / 20, top = H - PHOTO_TAIL_H;
    const P = (x, y) => f(X(x * sx)) + " " + f(top + y * sy);
    d += " M" + P(20, 0) + " L" + P(20, 11) +
      " C" + P(20, 15) + " " + P(14, 17) + " " + P(5, 17) +
      " C" + P(10, 15) + " " + P(13, 12) + " " + P(13, 0) + " Z";
  }
  mw.style.clipPath = 'path("' + d + '")';
}

// The tail: the outgoing bubble's bottom-right corner redrawn as
//   from (W, H-12):  C W,H-6  W+2.5,H-2  W+6,H
//                    C W+1,H+0.5  W-3.5,H-1.5  W-6.5,H-4.2
//                    C W-10,H-1.5  W-14.5,H  W-20,H
// Incoming bubbles get it mirrored (CSS).
//
// The bubble itself draws the inner part: its tail corner is an exact 20×12
// ellipse, which runs from (W, H-12) to (W-20, H) with the same tangents as
// the curves above (within 0.8px at the dip). So the .tail element only draws
// the lobe OUTSIDE the bubble (clip-path in styles.css) and never lies on top
// of it: no doubled-up translucency, no second outline.
//
// The browser shrinks every corner of a short bubble to fit (a one-line bubble
// is a pill), which would shrink the 20×12 corner away from the tail. So the
// corners are set in pixels here, already fitted, and the browser never has to.
function shapeTailBubble(b) {
  if (b.dataset.tailAnim) return; // eraseMessages is easing this corner in
  const wrap = b.parentElement;
  if (!wrap || !wrap.querySelector(":scope > .tail")) { b.style.borderRadius = ""; return; }
  const W = b.offsetWidth, H = b.offsetHeight;
  if (!W || !H) return;
  const R = parseFloat(getComputedStyle(document.documentElement).getPropertyValue("--bubble-radius")) || 28;
  const r = Math.max(0, Math.min(R, H / 2, W / 2));
  const top = Math.max(0, Math.min(r, H - 12));   // same side as the tail, above it
  const across = Math.max(0, Math.min(r, W - 20)); // the other bottom corner
  const mine = !!b.closest(".msg-row.mine");
  // top-left, top-right, bottom-right, bottom-left
  b.style.borderRadius = mine
    ? r + "px " + top + "px 20px " + across + "px / " + r + "px " + top + "px 12px " + across + "px"
    : top + "px " + r + "px " + across + "px 20px / " + top + "px " + r + "px " + across + "px 12px";
}
const tailBubbles = typeof ResizeObserver === "function"
  ? new ResizeObserver((entries) => entries.forEach((e) => shapeTailBubble(e.target)))
  : null;
function refreshTailBubbles() {
  document.querySelectorAll(".bubble-wrap > .tail").forEach((t) => {
    const b = t.parentElement.querySelector(":scope > .bubble");
    if (b) shapeTailBubble(b);
  });
}
function tailSvg() {
  return el("span", "tail");
}

// True for a short message made entirely of emoji (the apps render these big).
function isEmojiOnly(s) {
  const t = (s || "").trim();
  if (!t || t.length > 24) return false;
  try {
    const allEmoji = /^(?:\p{Extended_Pictographic}|\p{Emoji_Modifier}|\p{Emoji_Component}|️|‍|\s)+$/u.test(t);
    return allEmoji && /\p{Extended_Pictographic}/u.test(t);
  } catch (_) {
    return false;
  }
}
// ── Centered in-thread notices (time separators + system/service lines) ──
const MOON_SVG = sfIcon("moonZzz");
const CALL_NOTICE_SVG = sfIcon("callMissed");
const GROUP_NOTICE_SVG = sfIcon("personAdd");
// Call events the server stores as plain system messages (saveSystemMessage).
const CALL_SYSTEM_RE = /^(Missed (video|voice) call|(Video|Voice) call ended|Call ended|Missed call|Call declined)$/;

function isSystemMsg(m) {
  if (!m) return false;
  if (m._localNotice) return true;
  if (m.system === "disappearing") return true;
  return !m._isMedia && !m.isDeleted && !!m._plain && CALL_SYSTEM_RE.test(m._plain);
}
function centerNotice(text, cls, iconHtml) {
  const n = el("div", "chat-notice" + (cls ? " " + cls : ""));
  if (iconHtml) {
    const ic = el("span", "cn-ic");
    ic.innerHTML = iconHtml;
    n.appendChild(ic);
  }
  const t = el("span", "cn-txt");
  t.textContent = text;
  n.appendChild(t);
  return n;
}
function dayKey(ms) {
  return new Date(ms).toDateString();
}
function dayLabel(ms) {
  const d = new Date(ms);
  const now = new Date();
  const sameDay = (a, b) => a.toDateString() === b.toDateString();
  const yest = new Date(now);
  yest.setDate(now.getDate() - 1);
  if (sameDay(d, now)) return "Today";
  if (sameDay(d, yest)) return "Yesterday";
  const opts = d.getFullYear() === now.getFullYear()
    ? { weekday: "short", month: "short", day: "numeric" }
    : { year: "numeric", month: "short", day: "numeric" };
  return d.toLocaleDateString([], opts);
}
// A local, ephemeral service line (e.g. "You muted X") shown in the open thread.
function pushLocalNotice(text, iconHtml, onClick, warn) {
  currentMsgs.push({
    _localNotice: true,
    _noticeText: text,
    _noticeIcon: iconHtml || "",
    _noticeClick: onClick || null,
    _noticeWarn: !!warn,
    timestamp: new Date().toISOString(),
  });
  renderMessages();
}

// ── Link detection + preview cards (matches Android/iOS LinkPreviewCard) ──
const URL_RE = /https?:\/\/[^\s]+/gi;
const URL_TRAIL = /[.,)\]}!?;:"'»]+$/; // trailing punctuation that isn't part of the link

// First URL in a string, trailing punctuation trimmed, or null.
function firstUrlIn(text) {
  const m = (text || "").match(URL_RE);
  if (!m) return null;
  return m[0].replace(URL_TRAIL, "");
}

// An Alline invite link → its code, or null. Handles u./apex /join/<code>
// and the /?join=<code> hand-off form.
function inviteCodeFromUrl(url) {
  try {
    const u = new URL(url);
    if (!/(^|\.)allinechat\.com$/i.test(u.hostname)) return null;
    const m = u.pathname.match(/^\/join\/([A-Za-z0-9]+)/);
    if (m) return m[1];
    const j = u.searchParams.get("join");
    if (j) return j.trim() || null;
  } catch (_) {}
  return null;
}

// Render `text` into `node`, turning every URL into a clickable <a>.
// Bold, italic, underline, strikethrough and colour from the apps. They travel
// inside the encrypted text as an invisible trailer of Unicode tag characters;
// see RichText.kt for the format. Only U+E0001 marks one: emoji flags also use
// tag characters, so never strip by range.
const RICH_START = "\u{E0001}";
const RICH_END = "\u{E007F}";
function richPlain(raw) {
  const at = String(raw).lastIndexOf(RICH_START);
  return at < 0 ? raw : raw.slice(0, at);
}
function richDecode(raw) {
  const at = String(raw).lastIndexOf(RICH_START);
  if (at < 0) return { text: raw, spans: [] };
  const text = raw.slice(0, at);
  if (!raw.endsWith(RICH_END)) return { text, spans: [] };
  const payload = Array.from(raw.slice(at + RICH_START.length, -RICH_END.length))
    .map((c) => String.fromCharCode(c.codePointAt(0) - 0xE0000)).join("");
  const spans = [];
  payload.split(";").forEach((entry) => {
    const m = /^([bius])(\d+),(\d+)$|^c(\d+),(\d+),([0-9A-Fa-f]{6})$/.exec(entry);
    if (!m) return;
    spans.push(m[1]
      ? { kind: m[1], from: +m[2], to: Math.min(+m[3], text.length) }
      : { kind: "c", from: +m[4], to: Math.min(+m[5], text.length), color: "#" + m[6] });
  });
  return { text, spans };
}
// Wrap the runs of an already-linkified node, cutting its text nodes at each edge.
function richApply(node, spans) {
  if (!spans.length) return;
  const walker = document.createTreeWalker(node, NodeFilter.SHOW_TEXT);
  const parts = [];
  for (let n = walker.nextNode(); n; n = walker.nextNode()) parts.push(n);
  let at = 0;
  parts.forEach((n) => {
    const start = at, end = at + n.data.length;
    at = end;
    const cuts = new Set([start, end]);
    spans.forEach((s) => [s.from, s.to].forEach((c) => { if (c > start && c < end) cuts.add(c); }));
    const edges = [...cuts].sort((x, y) => x - y);
    const frag = document.createDocumentFragment();
    for (let i = 0; i + 1 < edges.length; i++) {
      const piece = document.createTextNode(n.data.slice(edges[i] - start, edges[i + 1] - start));
      const on = spans.filter((s) => s.from <= edges[i] && s.to >= edges[i + 1]);
      if (!on.length) { frag.appendChild(piece); continue; }
      const w = el("span");
      const lines = [];
      on.forEach((s) => {
        if (s.kind === "b") w.style.fontWeight = "700";
        else if (s.kind === "i") w.style.fontStyle = "italic";
        else if (s.kind === "u") lines.push("underline");
        else if (s.kind === "s") lines.push("line-through");
        else w.style.color = "color-mix(in srgb, " + s.color + " 70%, currentColor)";
      });
      if (lines.length) w.style.textDecoration = lines.join(" ");
      w.appendChild(piece);
      frag.appendChild(w);
    }
    n.replaceWith(frag);
  });
}

function linkifyInto(node, text) {
  node.textContent = "";
  const re = new RegExp(URL_RE.source, "gi");
  let last = 0, mm, found = false;
  while ((mm = re.exec(text))) {
    found = true;
    const raw = mm[0];
    const link = raw.replace(URL_TRAIL, "");
    if (mm.index > last) node.appendChild(document.createTextNode(text.slice(last, mm.index)));
    const a = el("a", "msg-link");
    a.href = link;
    a.target = "_blank";
    a.rel = "noopener noreferrer";
    a.textContent = link;
    const inviteCode = inviteCodeFromUrl(link);
    a.addEventListener("click", (e) => {
      if (selectMode) { e.preventDefault(); return; } // let the row toggle selection
      // An Alline invite link opens the in-app preview instead of navigating.
      if (inviteCode) { e.preventDefault(); e.stopPropagation(); showInvitePreview(inviteCode); return; }
      e.stopPropagation();
    });
    node.appendChild(a);
    if (link.length < raw.length) node.appendChild(document.createTextNode(raw.slice(link.length)));
    last = mm.index + raw.length;
  }
  if (last < text.length) node.appendChild(document.createTextNode(text.slice(last)));
  if (!found) node.textContent = text;
}

// url -> Promise<{url,title,description,image,siteName}|null>. Caches in-flight
// + resolved so re-renders (renderMessages rebuilds the list) don't re-fetch.
const linkPreviewCache = new Map();
function fetchLinkPreview(url) {
  if (linkPreviewCache.has(url)) return linkPreviewCache.get(url);
  const p = API.get("/link-preview?url=" + encodeURIComponent(url)).then((d) => d).catch(() => null);
  linkPreviewCache.set(url, p);
  return p;
}

function hostOf(url) {
  try { return new URL(url).hostname.replace(/^www\./, ""); } catch (_) { return url; }
}

// A tappable preview card (image / HOST / title / description), filled async.
function linkPreviewCard(url) {
  const card = el("a", "link-preview");
  card.href = url;
  card.target = "_blank";
  card.rel = "noopener noreferrer";
  card.addEventListener("click", (e) => {
    if (selectMode) { e.preventDefault(); return; }
    e.stopPropagation();
  });
  const img = el("div", "lp-img");
  img.style.display = "none";
  const body = el("div", "lp-body");
  const hostEl = el("div", "lp-host");
  const titleEl = el("div", "lp-title");
  const descEl = el("div", "lp-desc");
  const host = hostOf(url);
  hostEl.textContent = host.toUpperCase();
  titleEl.textContent = host; // until the real title lands
  body.appendChild(hostEl);
  body.appendChild(titleEl);
  body.appendChild(descEl);
  card.appendChild(img);
  card.appendChild(body);
  fetchLinkPreview(url).then((d) => {
    if (!d) return;
    const site = (d.siteName || host || "").toString();
    if (site) hostEl.textContent = site.toUpperCase();
    if (d.title) titleEl.textContent = d.title;
    descEl.textContent = d.description || "";
    if (d.image) {
      img.style.backgroundImage = 'url("' + String(d.image).replace(/"/g, "%22") + '")';
      img.style.display = "";
    }
  });
  return card;
}

const NOTICE_GAP = 5 * 60 * 1000; // re-show the time only after a 5-minute lull

function renderMessages() {
  messagesEl.innerHTML = "";
  // Comment thread: pin the original channel post at the very top.
  if (current && current._comments && current.post) {
    messagesEl.appendChild(commentsPostCard(current.post));
    const div = centerNotice(currentMsgs.length ? "Discussion" : "No comments yet — start it", "time");
    messagesEl.appendChild(div);
  }
  // Bot chats open with who the bot is and that the chat isn't E2E.
  if (isBotChat(current)) messagesEl.appendChild(botIntroNode(current));
  // Top-of-thread: who created this group (lazy creator from selectChat).
  if (current && current.isGroup && current.creator) {
    const who = current.creator.toLowerCase() === me.username.toLowerCase()
      ? "You"
      : current.creator;
    messagesEl.appendChild(centerNotice(who + " created the group", "system", GROUP_NOTICE_SVG));
  }
  let prevMs = null;
  let prevDay = null;
  currentMsgs.forEach((m, i) => {
    // Centered time/date separator: date when the day changes, time after a
    // ≥5-min lull (deduped so consecutive messages share one stamp).
    const ms = Date.parse(m.timestamp) || 0;
    if (ms) {
      const day = dayKey(ms);
      let sep = null;
      if (prevDay === null || prevDay !== day) sep = dayLabel(ms) + " · " + fmtClock(m.timestamp);
      else if (ms - prevMs >= NOTICE_GAP) sep = fmtClock(m.timestamp);
      if (sep) messagesEl.appendChild(centerNotice(sep, "time"));
      prevMs = ms;
      prevDay = day;
    }
    // System / service message → centered notice, no bubble.
    if (isSystemMsg(m)) {
      const timer = m.system === "disappearing";
      const txt = m._localNotice ? m._noticeText : timer ? Disappearing.noticeText(m) : m._plain;
      const icon = m._localNotice ? m._noticeIcon : timer ? sfIcon("timer") : CALL_NOTICE_SVG;
      const node = centerNotice(txt, "system" + (m._noticeWarn ? " warn" : ""), icon);
      if (m._noticeClick) {
        node.classList.add("actionable");
        node.addEventListener("click", m._noticeClick);
      }
      messagesEl.appendChild(node);
      return;
    }
    // Group events render as a full-width card resolved against the live
    // event list (events.js), so RSVPs and edits update it where it sits.
    if (window.AllineEvents && current && current.isGroup && AllineEvents.idOf(m.text)) {
      const isNewEv = !!m.id && !seenMsgIds.has(m.id) && !firstMsgPaint;
      if (m.id) seenMsgIds.add(m.id);
      messagesEl.appendChild(AllineEvents.cardRow(m, current.id, isNewEv));
      return;
    }
    const mine = isMine(m);
    const next = currentMsgs[i + 1];
    const nextMs = next ? Date.parse(next.timestamp) || 0 : 0;
    const runEnd =
      !next ||
      isSystemMsg(next) ||
      (next.sender || "").toLowerCase() !== (m.sender || "").toLowerCase() ||
      (nextMs && ms && nextMs - ms >= NOTICE_GAP);
    const row = el("div", "msg-row " + (mine ? "mine" : "theirs") + (runEnd ? " run-end" : ""));
    if (m.id) row.dataset.id = m.id;
    row.dataset.idx = i;
    // Selection circle (revealed by CSS only while .messages.selecting).
    const circle = el("div", "sel-circle");
    const ring = el("span", "sc-ring");
    ring.innerHTML = SEL_CHECK_SVG;
    circle.appendChild(ring);
    row.appendChild(circle);
    const wrap = el("div", "bubble-wrap");
    if (runEnd) wrap.appendChild(tailSvg());
    const b = el("div", "bubble");

    if (m.isDeleted) {
      b.classList.add("deleted");
      b.textContent = "This message was deleted";
    } else {
      // Private reply in a group: say who can see it.
      if (m.privateTo) {
        const pv = el("div", "private-tag");
        pv.innerHTML = MENU_ICON.replyPrivate;
        const pt = el("span");
        pt.textContent = mine
          ? "Private reply · only " + nameFor(m.privateTo) + " sees this"
          : "Private reply · only you see this";
        pv.appendChild(pt);
        b.appendChild(pv);
        b.classList.add("private");
      }
      // Reply quote (sender + decrypted preview), like the apps.
      if (m._replyPlain != null || m.replyToSender) {
        const q = el("div", "reply-quote");
        const qs = el("div", "rq-sender");
        qs.textContent = nameFor(m.replyToSender || "");
        const qt = el("div", "rq-text");
        qt.textContent = m._replyPlain != null ? m._replyPlain : "";
        q.appendChild(qs);
        q.appendChild(qt);
        b.appendChild(q);
      }
      let node = null;
      if (m.poll) node = pollNode(m);
      else if (m._isMedia && m._raw) node = mediaNode(m._raw);
      if (m.poll) {
        b.classList.add("poll-bubble");
        b.appendChild(node);
      } else if (node) {
        b.classList.add("media");
        b.appendChild(node);
      } else {
        const rich = richDecode(m._plain != null ? m._plain : mediaLabel(m.text));
        const plain = rich.text;
        const txt = el("div", "bubble-text");
        if (isEmojiOnly(plain)) {
          txt.textContent = plain; // Settings → Larger emoji
          txt.classList.add("emoji-only");
        } else {
          linkifyInto(txt, plain); // clickable URLs
          richApply(txt, rich.spans);
        }
        // Rich link preview above the text (matches Android/iOS).
        const url = firstUrlIn(plain);
        if (url && getPref("chat::Link previews", true)) b.appendChild(linkPreviewCard(url));
        b.appendChild(txt);
      }
      if (m.isEdited) {
        const ed = el("span", "edited-mark");
        ed.textContent = "edited";
        b.appendChild(ed);
      }
      attachMsgMenu(b, m);
    }

    // Reaction chips live INSIDE the bubble (Telegram-style).
    if (!m.isDeleted) {
      const rr = reactionsRow(m);
      if (rr) b.appendChild(rr);
    }
    // Signed posts: stamp the channel name atop each post (owner's choice).
    if (!m.isDeleted && current && current.isChannel && current.signMessages && current.name && !m.poll) {
      const sig = el("div", "post-sign");
      sig.textContent = current.name;
      b.insertBefore(sig, b.firstChild);
    }
    // Channel posts show a view count at the bottom of the bubble.
    if (!m.isDeleted && current && current.isChannel) b.appendChild(viewCountEl(m));
    // …and a Telegram-style "N comments" footer when comments are enabled.
    if (!m.isDeleted && current && current.isChannel && current.commentsOn !== false) {
      b.appendChild(commentBar(m));
    }
    // A photo or video on its own (no caption, quote, reactions…) IS the
    // bubble: the picture fills it and its tail, with no padding round it.
    if (!m.isDeleted && isPhotoBubble(b)) makePhotoBubble(b, wrap, mine, runEnd);
    wrap.appendChild(b);
    // The tail's corner shape follows the bubble's size (shapeTailBubble).
    if (tailBubbles && wrap.querySelector(":scope > .tail")) tailBubbles.observe(b);
    row.appendChild(wrap);
    // A bot's buttons sit right under its bubble, before the time line.
    if (!mine && Array.isArray(m.buttons) && m.buttons.length && isBotChat(current)) row.appendChild(botButtonsNode(m));
    // Per-message time + read status go on their OWN wrapped line in the row
    // (NOT inside .bubble-wrap), so the bubble's tail stays pinned to the
    // bubble instead of dropping down past these. (Settings → Show message
    // timestamps reveals .msg-time via body.show-times; honors 24-hour time.)
    if (runEnd && m.timestamp) {
      const tm = el("div", "msg-time");
      tm.textContent = fmtClock(m.timestamp);
      row.appendChild(tm);
    }
    // Entry animation for messages that weren't on screen before. Re-renders
    // happen constantly (read receipts, reactions, edits), so without this
    // ledger every repaint would replay the animation on the whole thread.
    if (m.id && !seenMsgIds.has(m.id)) {
      seenMsgIds.add(m.id);
      if (!firstMsgPaint) {
        row.classList.add(mine ? "enter-sent" : "enter-recv");
        row.addEventListener("animationend", function done() {
          row.classList.remove("enter-sent", "enter-recv");
          row.removeEventListener("animationend", done);
        });
      }
    }
    messagesEl.appendChild(row);
  });
  // The first paint of a thread shows history — animating all of it at once
  // would look like a slot machine.
  firstMsgPaint = false;
  messagesEl.classList.toggle("selecting", selectMode);
  if (selectMode) updateSelectionUI();
  updateReadStatus(); // Delivered/Read line under my last message
  syncBotComposer(); // a bot chat swaps its Start button for the composer after the first message
  messagesEl.scrollTop = messagesEl.scrollHeight;
}

// ── message context menu (right-click / long-press) ─────
// Clean Material-family glyphs (24px), consistent visual weight.
const MENU_ICON = {
  reply: sfIcon("reply"),
  replyPrivate: sfIcon("lockFill"),
  notes: sfIcon("squareAndPencil"),
  devices: sfIcon("display"),
  copy: sfIcon("contentCopy"),
  forward: sfIcon("forward"),
  edit: sfIcon("edit"),
  trash: sfIcon("deleteOutline"),
  select: sfIcon("checkCircle"),
};
// Small white checkmark drawn inside a selection circle.
const SEL_CHECK_SVG = sfIcon("check");

let menuEl = null;
let reactBoxEl = null;
let menuAnchorX = 0;
let menuAnchorY = 0;

// ── Menu rows and the one-level submenu ──
function menuRow(it) {
  const row = el("button", "mm-item" + (it.danger ? " danger" : ""));
  row.type = "button";
  const ic = el("span", "mm-ic");
  ic.innerHTML = it.icon;
  const lb = el("span", "mm-label");
  lb.textContent = it.label;
  row.appendChild(ic);
  row.appendChild(lb);
  return row;
}
let subMenuEl = null;
let subMenuRow = null;
let subCloseTimer = null;
function openSubMenu(row, subItems, focusFirst) {
  clearTimeout(subCloseTimer);
  if (subMenuEl && subMenuRow === row) {
    if (focusFirst) { const f = subMenuEl.querySelector(".mm-item"); if (f) f.focus(); }
    return;
  }
  closeSubMenu(true);
  const sub = el("div", "msg-menu mm-sub");
  sub.setAttribute("role", "menu");
  subItems.forEach((it) => {
    const r = menuRow(it);
    r.setAttribute("role", "menuitem");
    r.addEventListener("click", () => { closeMsgMenu(); it.fn(); });
    sub.appendChild(r);
  });
  sub.addEventListener("mouseenter", () => clearTimeout(subCloseTimer));
  sub.addEventListener("mouseleave", () => scheduleSubClose());
  sub.addEventListener("keydown", (e) => {
    if (e.key === "ArrowLeft" || e.key === "Escape") { e.preventDefault(); e.stopPropagation(); closeSubMenu(); row.focus(); }
    else if (e.key === "ArrowDown" || e.key === "ArrowUp") {
      e.preventDefault();
      const all = Array.from(sub.querySelectorAll(".mm-item"));
      const i = all.indexOf(document.activeElement);
      const next = all[(i + (e.key === "ArrowDown" ? 1 : all.length - 1)) % all.length];
      if (next) next.focus();
    }
  });
  sub.style.visibility = "hidden";
  document.body.appendChild(sub);
  // Beside the row: to the right, or to the left when there's no room.
  const r = row.getBoundingClientRect();
  const w = sub.offsetWidth, h = sub.offsetHeight;
  const right = r.right + 6;
  const left = right + w <= window.innerWidth - 8 ? right : Math.max(8, r.left - w - 6);
  const top = Math.max(8, Math.min(r.top - 6, window.innerHeight - h - 8));
  sub.style.left = left + "px";
  sub.style.top = top + "px";
  sub.style.transformOrigin = (left < r.left ? "right" : "left") + " top";
  sub.style.visibility = "visible";
  subMenuEl = sub;
  subMenuRow = row;
  row.classList.add("open");
  row.setAttribute("aria-expanded", "true");
  if (focusFirst) { const f = sub.querySelector(".mm-item"); if (f) f.focus(); }
}
function scheduleSubClose(ms) {
  clearTimeout(subCloseTimer);
  // A grace period lets the pointer travel from the row into the submenu.
  subCloseTimer = setTimeout(() => closeSubMenu(), ms == null ? 220 : ms);
}
function closeSubMenu(instant) {
  clearTimeout(subCloseTimer);
  const sub = subMenuEl, row = subMenuRow;
  subMenuEl = null;
  subMenuRow = null;
  if (row) { row.classList.remove("open"); row.setAttribute("aria-expanded", "false"); }
  if (!sub) return;
  if (instant) { sub.remove(); return; }
  sub.classList.add("closing");
  setTimeout(() => sub.remove(), 120);
}

function closeMsgMenu() {
  closeSubMenu();
  const m = menuEl, b = reactBoxEl;
  menuEl = null;
  reactBoxEl = null;
  document.removeEventListener("pointerdown", onMenuOutside, true);
  document.removeEventListener("keydown", onMenuKey, true);
  window.removeEventListener("resize", closeMsgMenu);
  if (messagesEl) messagesEl.removeEventListener("scroll", closeMsgMenu);
  [m, b].forEach((node) => {
    if (node) {
      node.classList.add("closing");
      setTimeout(() => node.remove(), 120); // matches the menu-out animation
    }
  });
}
function onMenuOutside(e) {
  if (subMenuEl && subMenuEl.contains(e.target)) return;
  const inMenu = menuEl && menuEl.contains(e.target);
  const inBox = reactBoxEl && reactBoxEl.contains(e.target);
  if (!inMenu && !inBox) closeMsgMenu();
}
function onMenuKey(e) {
  if (e.key === "Escape") closeMsgMenu();
}

function attachMsgMenu(b, m) {
  b.addEventListener("contextmenu", (e) => {
    e.preventDefault();
    if (selectMode) return; // tapping toggles selection instead
    openMsgMenu(m, e.clientX, e.clientY);
  });
  // Touch: long-press opens the menu.
  let timer = null;
  const cancel = () => {
    if (timer) {
      clearTimeout(timer);
      timer = null;
    }
  };
  b.addEventListener(
    "touchstart",
    (e) => {
      if (selectMode) return; // selection handles touches itself
      const t = e.touches[0];
      const x = t.clientX;
      const y = t.clientY;
      timer = setTimeout(() => {
        timer = null;
        openMsgMenu(m, x, y);
      }, 480);
    },
    { passive: true }
  );
  b.addEventListener("touchmove", cancel, { passive: true });
  b.addEventListener("touchend", cancel);
  b.addEventListener("touchcancel", cancel);
}

function openMsgMenu(m, x, y) {
  closeMsgMenu();
  const mine = isMine(m);
  const comments = isCommentsView(current);
  // Replies work in any plaintext space and in comment threads (no E2E needed).
  const sendable = current && (E2E.ready || isPlaintextChat(current) || comments);
  const hasText = !m.isDeleted && m._plain && m._plain !== "Message unavailable.";
  const editable = mine && !comments && !m.isDeleted && !m._isMedia && hasText;
  const canReact = !!(m.id && current && !m.isDeleted && channelReactionsEnabled(current));
  // Comment author OR the channel owner may delete a comment. Any other
  // message can always be deleted for me; "for everyone" is decided in the
  // delete dialog (canDeleteForEveryone).
  const canDelete = !m.isDeleted && !!m.id &&
    (comments ? (mine || isChannelOwner(current._channel)) : true);

  const items = [];
  if (sendable && !m.isDeleted) items.push({ label: "Reply", icon: MENU_ICON.reply, fn: () => startReply(m) });
  // Someone else's message in a group (not a channel or comments): answer
  // them in the group, where only the two of you see the reply.
  if (sendable && current && current.isGroup && !current.isChannel && !comments && !mine && !m.isDeleted && m.sender)
    items.push({ label: "Reply privately", icon: MENU_ICON.replyPrivate, fn: () => startReply(m, true) });
  if (hasText && !m._isMedia) items.push({ label: "Copy", icon: MENU_ICON.copy, fn: () => copyMsg(m) });
  if (sendable && !comments && hasText && !m._isMedia) items.push({ label: "Forward", icon: MENU_ICON.forward, fn: () => openForward(m) });
  // The same two as the selection bar, for a single message.
  if (hasText && !m._isMedia && window.AllineBuiltins) items.push({ label: "Save to Notes", icon: MENU_ICON.notes, fn: () => {
    AllineBuiltins.pickNoteAndSave(chatTitleOf(current), transcriptOf([m], true), 1);
  }});
  if (sendable && !comments && hasText && !m._isMedia) items.push({ label: "Send to my devices", icon: MENU_ICON.devices, fn: () => {
    forwardList = [m];
    forwardMsg = null;
    forwardTo({ name: me.username, isGroup: false }, { done: "Sent to your devices", failed: "Couldn't send to your devices" });
  }});
  if (editable) items.push({ label: "Edit", icon: MENU_ICON.edit, fn: () => startEdit(m) });
  if (m.id && current && !comments) items.push({ label: "Select", icon: MENU_ICON.select, fn: () => enterSelectMode(m) });
  if (canDelete && comments) items.push({ label: "Delete", icon: MENU_ICON.trash, fn: () => deleteMsg(m), danger: true });
  if (canDelete && !comments) {
    // One "Delete…" row; its submenu holds the choices.
    const sub = [{ label: "Delete for myself", icon: MENU_ICON.trash, fn: () => deleteMsg(m, "me"), danger: true }];
    if (canDeleteForEveryone(m)) sub.push({ label: "Delete for everyone", icon: MENU_ICON.trash, fn: () => deleteMsg(m, "everyone"), danger: true });
    items.push({ label: "Delete…", icon: MENU_ICON.trash, danger: true, sub });
  }
  if (items.length === 0 && !canReact) return;

  menuAnchorX = x;
  menuAnchorY = y;

  // Action menu (reactions now live in the separate box above it).
  const menu = items.length ? el("div", "msg-menu") : null;
  if (menu) {
    items.forEach((it) => {
      const row = menuRow(it);
      if (it.sub) {
        // Opens on hover, and on click / → / Enter for touch and keyboard.
        row.classList.add("has-sub");
        row.setAttribute("aria-haspopup", "menu");
        row.setAttribute("aria-expanded", "false");
        row.insertAdjacentHTML("beforeend", '<span class="mm-chev">' + sfIcon("chevronRight") + "</span>");
        row.addEventListener("mouseenter", () => { clearTimeout(subCloseTimer); openSubMenu(row, it.sub, false); });
        row.addEventListener("mouseleave", () => scheduleSubClose());
        row.addEventListener("click", () => openSubMenu(row, it.sub, true));
        row.addEventListener("keydown", (e) => {
          if (e.key === "ArrowRight") { e.preventDefault(); openSubMenu(row, it.sub, true); }
        });
      } else {
        row.addEventListener("click", () => { closeMsgMenu(); it.fn(); });
        // Pointing at another row puts the open submenu away.
        row.addEventListener("mouseenter", () => scheduleSubClose(80));
      }
      menu.appendChild(row);
    });
    menu.style.visibility = "hidden";
    document.body.appendChild(menu);
    menuEl = menu;
  }

  // Separate reaction box — recent emojis + a chevron that expands a picker.
  if (canReact) {
    const box = buildReactBox(m);
    box.style.visibility = "hidden";
    document.body.appendChild(box);
    reactBoxEl = box;
  }

  positionMenuStack(x, y);

  document.addEventListener("pointerdown", onMenuOutside, true);
  document.addEventListener("keydown", onMenuKey, true);
  window.addEventListener("resize", closeMsgMenu);
  messagesEl.addEventListener("scroll", closeMsgMenu);
}

// Stack the reaction box above the action menu, clamped to the viewport.
function positionMenuStack(x, y) {
  const box = reactBoxEl, menu = menuEl;
  const GAP = 8;
  const boxH = box ? box.offsetHeight : 0;
  const boxW = box ? box.offsetWidth : 0;
  const menuH = menu ? menu.offsetHeight : 0;
  const menuW = menu ? menu.offsetWidth : 0;
  const totalH = boxH + (box && menu ? GAP : 0) + menuH;
  const w = Math.max(boxW, menuW);
  const left = Math.max(8, Math.min(x, window.innerWidth - w - 8));
  const top = Math.max(8, Math.min(y, window.innerHeight - totalH - 8));
  if (box) {
    box.style.left = left + "px";
    box.style.top = top + "px";
    box.style.visibility = "visible";
  }
  if (menu) {
    menu.style.left = left + "px";
    menu.style.top = (top + boxH + (box ? GAP : 0)) + "px";
    menu.style.transformOrigin = "top left";
    menu.style.visibility = "visible";
  }
}

function buildReactBox(m, opts) {
  const box = el("div", "react-box");
  const onPick = (e) => { closeMsgMenu(); pushRecentReaction(e); reactMsg(m, e); };
  const row = el("div", "rb-row");
  const cur = myReaction(m);
  // In a channel that limits reactions, offer ONLY the allowed emoji (no
  // free-pick chevron). Comments aren't limited (opts.unrestricted).
  const set = (opts && opts.unrestricted) ? null : channelReactionSet(current);
  const quick = set || recentReactions();
  quick.forEach((e) => {
    const btn = el("button", "rb-emoji" + (cur === e ? " active" : ""));
    btn.type = "button";
    btn.textContent = e;
    btn.addEventListener("click", () => onPick(e));
    row.appendChild(btn);
  });
  if (!set) {
    const more = el("button", "rb-more");
    more.type = "button";
    more.setAttribute("aria-label", "More reactions");
    more.innerHTML = sfIcon("keyboardArrowDown");
    more.addEventListener("click", (e) => { e.stopPropagation(); expandReactPicker(m); });
    row.appendChild(more);
  }
  box.appendChild(row);
  return box;
}

// Chevron → grow the box into a searchable emoji grid.
function expandReactPicker(m) {
  if (!reactBoxEl) return;
  const onPick = (e) => { closeMsgMenu(); pushRecentReaction(e); reactMsg(m, e); };
  if (menuEl) menuEl.style.display = "none"; // the picker takes over
  reactBoxEl.classList.add("expanded");
  reactBoxEl.innerHTML = "";
  const search = el("input", "rb-search");
  search.type = "text";
  search.placeholder = "Search emoji";
  const grid = el("div", "rb-grid");
  const cur = myReaction(m);
  function render(q) {
    grid.innerHTML = "";
    const ql = (q || "").trim().toLowerCase();
    const list = ql ? EMOJI_ALL.filter((row) => row[1].indexOf(ql) >= 0 || row[0] === q) : EMOJI_ALL;
    if (!list.length) {
      const none = el("div", "rb-none");
      none.textContent = "No emoji found";
      grid.appendChild(none);
      return;
    }
    list.forEach((row) => {
      const btn = el("button", "rb-emoji" + (cur === row[0] ? " active" : ""));
      btn.type = "button";
      btn.textContent = row[0];
      btn.addEventListener("click", () => onPick(row[0]));
      grid.appendChild(btn);
    });
  }
  search.addEventListener("input", () => render(search.value));
  reactBoxEl.appendChild(search);
  reactBoxEl.appendChild(grid);
  render("");
  // Re-clamp around the anchor now that it's bigger.
  const w = reactBoxEl.offsetWidth, h = reactBoxEl.offsetHeight;
  reactBoxEl.style.left = Math.max(8, Math.min(menuAnchorX, window.innerWidth - w - 8)) + "px";
  reactBoxEl.style.top = Math.max(8, Math.min(menuAnchorY, window.innerHeight - h - 8)) + "px";
  setTimeout(() => search.focus(), 30);
}

// ── menu actions ────────────────────────────────────────
function startReply(m, privately) {
  editingMessage = null;
  replyingTo = m;
  replyPrivately = !!privately;
  showComposeContext();
  morphIntoReplyPill(m);
  msgInput.focus();
}

// The message being replied to (or edited) becomes the pill: in one motion
// its bubble rounds into a small ball while travelling down, taking the
// pill's colour, and opens out into the pill with a slight spring bounce. A copy
// does the moving; the real message stays where it is and the real pill
// appears the moment the copy lands on it.
let replyMorph = null;
function morphIntoReplyPill(m) {
  if (replyMorph) replyMorph();
  if (!m || !m.id || !messagesEl || composeCtx.classList.contains("hidden")) return;
  if (window.matchMedia && matchMedia("(prefers-reduced-motion: reduce)").matches) return;
  const row = messagesEl.querySelector('.msg-row[data-id="' + CSS.escape(m.id) + '"]');
  const bubble = row && row.querySelector(".bubble");
  if (!bubble || typeof bubble.animate !== "function") return;
  const S = bubble.getBoundingClientRect();
  // Measured with its own slide-in switched off, or it reads a few px low.
  composeCtx.classList.add("cc-morphing");
  const P = composeCtx.getBoundingClientRect();
  // Only when both ends are on screen; otherwise the pill just appears.
  if (!S.width || !P.width || S.bottom < 0 || S.top > innerHeight) { composeCtx.classList.remove("cc-morphing"); return; }

  const bcs = getComputedStyle(bubble);
  const pcs = getComputedStyle(composeCtx);
  const transparent = (c) => !c || c === "transparent" || /rgba\(.*,\s*0\)$/.test(c);
  const fromBg = transparent(bcs.backgroundColor) ? getComputedStyle(document.documentElement).getPropertyValue("--accent").trim() || "#0a84ff" : bcs.backgroundColor;
  const toBg = pcs.backgroundColor;
  const r0 = bcs.borderTopLeftRadius;
  const BALL = 26;

  const ghost = bubble.cloneNode(true);
  ghost.removeAttribute("id");
  ghost.querySelectorAll("[id]").forEach((n) => n.removeAttribute("id"));
  ghost.classList.add("reply-morph");
  Object.assign(ghost.style, {
    left: S.left + "px", top: S.top + "px", width: S.width + "px", height: S.height + "px",
    borderRadius: r0, backgroundColor: fromBg,
  });
  document.body.appendChild(ghost); // the real pill waits, invisible (cc-morphing)

  // One continuous motion, driven by two springs (iOS-style: response + damping):
  // travel is critically damped, so it glides in without overshooting; shape
  // is a little underdamped, which is the bounce as the pill opens out. The
  // copy never stands still: it shrinks, rounds into a ball and grows into the
  // pill all while it is moving.
  const springFor = (response, damping) => ({
    k: Math.pow((2 * Math.PI) / response, 2), c: (4 * Math.PI * damping) / response, x: 0, v: 0,
  });
  const travel = springFor(0.4, 0.94);
  const shape = springFor(0.56, 0.78);
  const stepSpring = (sp, dt) => { sp.v += (-sp.k * (sp.x - 1) - sp.c * sp.v) * dt; sp.x += sp.v * dt; };
  const settled = (sp) => Math.abs(sp.x - 1) < 0.0015 && Math.abs(sp.v) < 0.01;
  const clamp01 = (n) => Math.max(0, Math.min(1, n));
  const lerp = (p, q, t) => p + (q - p) * t;
  const rgba = (c) => {
    const m = String(c).match(/[\d.]+/g) || [0, 0, 0, 1];
    return [+m[0], +m[1], +m[2], m[3] == null ? 1 : +m[3]];
  };
  // Read back through the copy so any colour form (hex, rgb) arrives as rgb().
  const c0 = rgba(getComputedStyle(ghost).backgroundColor);
  const c1 = rgba(toBg);
  const pillR = parseFloat(pcs.borderTopLeftRadius) || 23;
  const startR = parseFloat(r0) || 28;
  const padY = parseFloat(bcs.paddingTop) || 0, padX = parseFloat(bcs.paddingLeft) || 0;

  const sx = S.left + S.width / 2, sy = S.top + S.height / 2;
  // The target is re-read every frame: the bar can grow under it (an edit
  // fills the message box), and the pill rides on top of the bar.
  let T = P;
  let px = P.left + P.width / 2, py = P.top + P.height / 2;
  // A gentle curve: drifts across first, then drops onto the pill.
  const cx = lerp(sx, px, 0.7), cy = lerp(sy, py, 0.08);
  // Shape progress: bubble → ball by BALL_AT, held round briefly, then → pill.
  const BALL_AT = 0.36, BALL_UNTIL = 0.44;
  const kids = Array.from(ghost.children);

  function paint() {
    const now = composeCtx.getBoundingClientRect();
    if (now.width) { T = now; px = T.left + T.width / 2; py = T.top + T.height / 2; }
    const t = travel.x, q = shape.x;
    const u = 1 - t;
    const x = u * u * sx + 2 * u * t * cx + t * t * px;
    const y = u * u * sy + 2 * u * t * cy + t * t * py;
    let w, h;
    if (q <= BALL_AT) { const k = q / BALL_AT; w = lerp(S.width, BALL, k); h = lerp(S.height, BALL, k); }
    else if (q <= BALL_UNTIL) { w = h = BALL; }
    else { const k = (q - BALL_UNTIL) / (1 - BALL_UNTIL); w = lerp(BALL, T.width, k); h = lerp(BALL, T.height, k); }
    w = Math.max(BALL * 0.9, w); h = Math.max(BALL * 0.9, h);
    const r = Math.min(Math.min(w, h) / 2, lerp(startR, pillR, clamp01(q)));
    const ct = clamp01((q - 0.12) / 0.5);
    const col = c0.map((v, i) => lerp(v, c1[i], ct));
    const pk = clamp01(q / BALL_AT);
    const st = ghost.style;
    st.left = x - w / 2 + "px"; st.top = y - h / 2 + "px";
    st.width = w + "px"; st.height = h + "px";
    st.borderRadius = r + "px";
    st.padding = padY * (1 - pk) + "px " + padX * (1 - pk) + "px";
    st.backgroundColor = "rgba(" + col[0].toFixed(1) + "," + col[1].toFixed(1) + "," + col[2].toFixed(1) + "," + col[3].toFixed(3) + ")";
    const fade = String(1 - clamp01(q / 0.16));
    kids.forEach((n) => { n.style.opacity = fade; });
  }

  let ended = false, raf = 0, last = 0;
  const finish = () => {
    if (ended) return;
    ended = true;
    cancelAnimationFrame(raf);
    replyMorph = null;
    ghost.remove();
    composeCtx.style.animation = "none"; // the copy already brought it in
    composeCtx.classList.remove("cc-morphing");
    Array.from(composeCtx.children).forEach((c) => c.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 140, easing: "ease-out" }));
  };
  const started = performance.now();
  function frame(now) {
    const dt = Math.min(1 / 30, last ? (now - last) / 1000 : 1 / 60);
    last = now;
    // Small fixed substeps keep the springs stable on slow frames.
    for (let i = 0, n = Math.ceil(dt / (1 / 240)); i < n; i++) { stepSpring(travel, dt / n); stepSpring(shape, dt / n); }
    if ((settled(travel) && settled(shape)) || now - started > 1500) { finish(); return; }
    paint();
    raf = requestAnimationFrame(frame);
  }
  paint();
  raf = requestAnimationFrame(frame);
  replyMorph = finish;
}
function startEdit(m) {
  replyingTo = null;
  editingMessage = m;
  msgInput.value = richPlain(m._raw != null ? m._raw : m._plain || "");
  showComposeContext();
  syncComposerMode();
  autoGrowComposer(); // size the bar for the text now, so the pill has its place
  morphIntoReplyPill(m); // same motion as a reply: the message becomes the pill
  msgInput.focus();
}
async function copyText(text) {
  try {
    await navigator.clipboard.writeText(text);
    toast("Copied");
  } catch (_) {
    // Fallback for non-secure contexts.
    const ta = el("textarea");
    ta.value = text;
    ta.style.position = "fixed";
    ta.style.opacity = "0";
    document.body.appendChild(ta);
    ta.select();
    try {
      document.execCommand("copy");
      toast("Copied");
    } catch (_) {}
    ta.remove();
  }
}
function copyMsg(m) {
  return copyText(richPlain(m._raw != null ? m._raw : m._plain || ""));
}
/** The open chat's name as shown in its header. */
function chatTitleOf(chat) {
  if (!chat) return "";
  return chat.isGroup ? (chat.name || "Group") : (chat.displayName || nameFor(chat.name));
}
/**
 * Selected messages as plain text, in order. With withNames, each one is
 * headed "Name, 14:02" (like a pasted conversation) so it still reads when
 * the messages came from more than one person.
 */
function transcriptOf(msgs, withNames) {
  return msgs.map((m) => {
    const text = richPlain(m._raw != null ? m._raw : m._plain || "");
    if (!withNames) return text;
    const who = isMine(m) ? (me.name || me.username) : nameFor(m.sender || "");
    const at = m.timestamp ? fmtClock(m.timestamp) : "";
    return who + (at ? ", " + at : "") + "\n" + text;
  }).join(withNames ? "\n\n" : "\n");
}
// May I delete this message for everyone? My own, always. In a 1:1, theirs
// too. In a group, anyone's, if I'm an owner / admin / moderator who outranks
// them (the server checks the same rule).
function canDeleteForEveryone(m) {
  if (!current || !m || !m.id) return false;
  if (isMine(m)) return true;
  if (current.isGroup) {
    if (current.isChannel) return false;
    const meLc = String(me.username || "").toLowerCase();
    const role = groupRole(current, meLc);
    return (role === "owner" || role === "admin" || role === "moderator") &&
      canModerate(current, meLc, String(m.sender || "").toLowerCase(), "remove");
  }
  return true;
}

// "Delete for everyone" / "Delete for me" / Cancel. Resolves the scope or null.
// ── Disappearing messages (Android: DisappearingMessages.kt) ──
// The timer lives on the server (chat.disappearing); this is the web's half:
// the label, the notice text, the picker, and keeping `disappearingTtlMs` on
// the chat rows current when either side changes it.
const Disappearing = (() => {
  // Smallest first, the way a duration is spoken. A month is 30 days (server).
  const UNITS = [
    ["second", 1000], ["minute", 60000], ["hour", 3600000],
    ["day", 86400000], ["week", 604800000], ["month", 2592000000],
  ];
  const MAX_COUNT = 60;
  const ROW = 40; // px, one wheel row

  function label(ttl) {
    if (!(ttl > 0)) return "Off";
    for (let i = UNITS.length - 1; i >= 0; i--) {
      const [name, ms] = UNITS[i];
      if (ttl >= ms && ttl % ms === 0) { const n = ttl / ms; return n + " " + name + (n === 1 ? "" : "s"); }
    }
    const s = Math.max(1, Math.round(ttl / 1000));
    return s + " second" + (s === 1 ? "" : "s");
  }
  /** (count, unit index) to seed the wheels; a day when off. */
  function split(ttl) {
    if (ttl > 0) {
      for (let i = UNITS.length - 1; i >= 0; i--) {
        const ms = UNITS[i][1];
        if (ttl >= ms && ttl % ms === 0) return [Math.min(MAX_COUNT, Math.max(1, ttl / ms)), i];
      }
    }
    return [1, 3];
  }
  /** The server writes the actor's name; the actor reads "You …". */
  function noticeText(m) {
    const t = m._plain || m.text || "";
    if (!isMine(m)) return t;
    const at = [" enabled disappearing", " turned off disappearing"]
      .map((k) => t.indexOf(k)).filter((i) => i > 0).sort((a, b) => a - b)[0];
    return at === undefined ? t : "You" + t.slice(at);
  }

  function rowsFor(d) {
    return allChats.filter((c) => (d.chatId && c.id === d.chatId) ||
      (!c.isGroup && d.peer && (c.name || "").toLowerCase() === String(d.peer).toLowerCase()));
  }
  function onChanged(d) {
    if (!d) return;
    const ttl = Number(d.ttlMs) || 0;
    rowsFor(d).forEach((c) => { c.disappearingTtlMs = ttl; });
    if (current && rowsFor(d).includes(current)) current.disappearingTtlMs = ttl;
  }

  async function apply(chat, ttl) {
    const prev = chat.disappearingTtlMs || 0;
    chat.disappearingTtlMs = ttl; // optimistic; the socket echo confirms
    const body = chat.isGroup ? { chatId: chat.id, ttlMs: ttl } : { peer: chat.name, ttlMs: ttl };
    try {
      await API.postAuth("/chats/disappearing", body);
    } catch (e) {
      chat.disappearingTtlMs = prev;
      toast("Couldn't change disappearing messages");
    }
  }

  /** One drum: a scroll-snapped column. Arrow keys / wheel / drag all move it. */
  function wheel(count, start, text, onIndex, ariaLabel) {
    const col = el("div", "dm-wheel");
    col.tabIndex = 0;
    col.setAttribute("role", "spinbutton");
    col.setAttribute("aria-label", ariaLabel);
    col.setAttribute("aria-valuemin", "0");
    col.setAttribute("aria-valuemax", String(count - 1));
    const items = [];
    for (let i = 0; i < count; i++) {
      const it = el("div", "dm-item");
      it.addEventListener("click", () => go(i, true));
      col.appendChild(it);
      items.push(it);
    }
    let idx = start;
    function paint() {
      items.forEach((it, i) => { it.textContent = text(i); it.classList.toggle("on", i === idx); });
      col.setAttribute("aria-valuenow", String(idx));
      col.setAttribute("aria-valuetext", text(idx));
    }
    function go(i, smooth) {
      i = Math.max(0, Math.min(count - 1, i));
      col.scrollTo({ top: i * ROW, behavior: smooth ? "smooth" : "auto" });
      set(i);
    }
    function set(i) { if (i === idx) return; idx = i; paint(); onIndex(i); }
    col.addEventListener("scroll", () => set(Math.max(0, Math.min(count - 1, Math.round(col.scrollTop / ROW)))), { passive: true });
    col.addEventListener("keydown", (e) => {
      const step = { ArrowUp: -1, ArrowDown: 1, PageUp: -5, PageDown: 5 }[e.key];
      if (step) { e.preventDefault(); go(idx + step, true); }
      else if (e.key === "Home") { e.preventDefault(); go(0, true); }
      else if (e.key === "End") { e.preventDefault(); go(count - 1, true); }
    });
    paint();
    return { node: col, place: () => { col.scrollTop = idx * ROW; }, repaint: paint };
  }

  function openSheet(chat) {
    if (!chat) return;
    const cur = chat.disappearingTtlMs || 0;
    let [n, u] = split(cur);
    const overlay = el("div", "confirm-overlay");
    const modal = el("div", "confirm-modal dm-sheet");
    modal.setAttribute("role", "dialog");
    modal.setAttribute("aria-modal", "true");
    modal.setAttribute("aria-labelledby", "dm-title");
    const h = el("div", "confirm-title");
    h.id = "dm-title";
    h.textContent = "Disappearing messages";
    modal.appendChild(h);
    const body = el("div", "confirm-body");
    const who = chat.displayName || chat.name;
    // Not a local setting: everyone in the chat sees the notice and the timer.
    body.textContent = (chat.isGroup ? "New messages in " + who : "New messages in your chat with " + who) +
      " will be deleted for everyone once they've been read and the timer runs out.";
    modal.appendChild(body);

    const drum = el("div", "dm-drum");
    drum.appendChild(el("div", "dm-band"));
    const setBtn = el("button", "confirm-btn confirm-ok");
    setBtn.type = "button";
    const ttlNow = () => n * UNITS[u][1];
    const refresh = () => { setBtn.textContent = "Set " + label(ttlNow()); };
    let unitWheel = null;
    const countWheel = wheel(MAX_COUNT, n - 1, (i) => String(i + 1), (i) => {
      n = i + 1;
      if (unitWheel) unitWheel.repaint(); // singular ↔ plural
      refresh();
    }, "Count");
    unitWheel = wheel(UNITS.length, u, (i) => UNITS[i][0] + (n === 1 ? "" : "s"), (i) => { u = i; refresh(); }, "Unit");
    countWheel.node.classList.add("dm-count");
    drum.appendChild(countWheel.node);
    drum.appendChild(unitWheel.node);
    modal.appendChild(drum);

    const actions = el("div", "confirm-actions");
    // Off is only worth offering when there's something to turn off.
    if (cur > 0) {
      const off = el("button", "confirm-btn confirm-del-me");
      off.type = "button";
      off.textContent = "Turn off";
      off.addEventListener("click", () => { close(); apply(chat, 0); });
      actions.appendChild(off);
    }
    setBtn.addEventListener("click", () => { close(); apply(chat, ttlNow()); });
    actions.appendChild(setBtn);
    modal.appendChild(actions);
    refresh();

    overlay.appendChild(modal);
    document.body.appendChild(overlay);
    countWheel.place();
    unitWheel.place();
    requestAnimationFrame(() => overlay.classList.add("show"));
    let done = false;
    function close() {
      if (done) return;
      done = true;
      overlay.classList.remove("show");
      document.removeEventListener("keydown", onKey, true);
      setTimeout(() => overlay.remove(), 180);
    }
    function onKey(e) { if (e.key === "Escape") { e.preventDefault(); close(); } }
    overlay.addEventListener("mousedown", (e) => { if (e.target === overlay) close(); });
    document.addEventListener("keydown", onKey, true);
    countWheel.node.focus({ preventScroll: true });
  }

  return { label, noticeText, onChanged, openSheet };
})();

function deleteChoiceDialog(count, everyone) {
  return new Promise((resolve) => {
    const overlay = el("div", "confirm-overlay");
    const modal = el("div", "confirm-modal");
    modal.setAttribute("role", "dialog");
    modal.setAttribute("aria-modal", "true");
    const h = el("div", "confirm-title");
    h.textContent = count > 1 ? "Delete " + count + " messages?" : "Delete message?";
    modal.appendChild(h);
    const body = el("div", "confirm-body");
    body.textContent = everyone
      ? "Delete for everyone removes it from this chat for everyone in it."
      : "It will be removed for you. Others in this chat will still see it.";
    modal.appendChild(body);
    const actions = el("div", "confirm-actions stack");
    const btn = (label, cls, val) => {
      const b = el("button", "confirm-btn " + cls);
      b.type = "button";
      b.textContent = label;
      b.addEventListener("click", () => close(val));
      actions.appendChild(b);
      return b;
    };
    const first = everyone ? btn("Delete for everyone", "confirm-ok danger", "everyone") : null;
    const mine = btn("Delete for myself", everyone ? "confirm-del-me" : "confirm-ok danger", "me");
    btn("Cancel", "confirm-cancel", null);
    modal.appendChild(actions);
    overlay.appendChild(modal);
    document.body.appendChild(overlay);
    requestAnimationFrame(() => overlay.classList.add("show"));
    let done = false;
    function close(val) {
      if (done) return;
      done = true;
      overlay.classList.remove("show");
      document.removeEventListener("keydown", onKey, true);
      setTimeout(() => overlay.remove(), 180);
      resolve(val);
    }
    function onKey(e) { if (e.key === "Escape") { e.preventDefault(); close(null); } }
    overlay.addEventListener("mousedown", (e) => { if (e.target === overlay) close(null); });
    document.addEventListener("keydown", onKey, true);
    (first || mine).focus();
  });
}

// Take messages out of the open conversation, animated (FLIP):
//   1. note where every row is,
//   2. render the list without them, so tails, grouping and spacing are
//      already final,
//   3. lay a copy of each removed row over where it was and let it shrink and
//      fade, while the remaining rows glide from their old places to their
//      new ones,
//   4. a row that just became the end of its run (and so gained the tail)
//      fades the tail in and eases its corner into the tail shape, instead of
//      the tail jumping onto it.
// No "This message was deleted" is left behind.
function eraseMessages(ids) {
  const gone = new Set(ids.filter(Boolean));
  if (!gone.size || !currentMsgs.some((x) => gone.has(x.id))) return;
  const reduce = window.matchMedia && matchMedia("(prefers-reduced-motion: reduce)").matches;
  const drop = () => { currentMsgs = currentMsgs.filter((x) => !gone.has(x.id)); };
  if (reduce || !messagesEl) { drop(); renderKeepingScroll(); return; }

  const tailOf = (r) => r.querySelector(":scope > .bubble-wrap > .tail");
  const before = new Map();
  const ghosts = [];
  messagesEl.querySelectorAll(".msg-row[data-id]").forEach((r) => {
    const rect = r.getBoundingClientRect();
    if (gone.has(r.dataset.id)) ghosts.push({ node: r.cloneNode(true), rect, mine: r.classList.contains("mine") });
    else before.set(r.dataset.id, { top: rect.top, tail: !!tailOf(r) });
  });

  drop();
  renderKeepingScroll();

  const host = messagesEl.getBoundingClientRect();
  const cs = getComputedStyle(messagesEl);
  const bl = parseFloat(cs.borderLeftWidth) || 0, bt = parseFloat(cs.borderTopWidth) || 0;
  const ghostNodes = ghosts.map((g) => {
    const n = g.node;
    n.removeAttribute("data-id");
    n.classList.remove("enter-sent", "enter-recv");
    n.classList.add("msg-ghost", g.mine ? "mine" : "theirs");
    n.setAttribute("aria-hidden", "true");
    n.style.left = g.rect.left - host.left - bl + messagesEl.scrollLeft + "px";
    n.style.top = g.rect.top - host.top - bt + messagesEl.scrollTop + "px";
    n.style.width = g.rect.width + "px";
    n.style.height = g.rect.height + "px";
    messagesEl.appendChild(n);
    return n;
  });

  const moved = [];
  const tails = [];
  messagesEl.querySelectorAll(".msg-row[data-id]").forEach((r) => {
    const b = before.get(r.dataset.id);
    if (!b) return;
    const dy = b.top - r.getBoundingClientRect().top;
    if (Math.abs(dy) > 0.5) {
      r.style.transition = "none";
      r.style.transform = "translateY(" + dy + "px)";
      moved.push(r);
    }
    const t = tailOf(r);
    if (t && !b.tail) {
      const bubble = r.querySelector(":scope > .bubble-wrap > .bubble");
      t.style.transition = "none";
      t.style.opacity = "0";
      // Start from the plain rounded corner and hold it (shapeTailBubble skips
      // a bubble while it is marked), then ease into the tail corner below.
      if (bubble) { bubble.dataset.tailAnim = "1"; bubble.style.transition = "none"; bubble.style.borderRadius = ""; }
      tails.push({ t, bubble });
    }
  });

  messagesEl.getBoundingClientRect(); // commit the starting frame
  requestAnimationFrame(() => {
    ghostNodes.forEach((n) => n.classList.add("out"));
    moved.forEach((r) => {
      r.style.transition = "transform 0.36s cubic-bezier(0.22, 0.9, 0.3, 1)";
      r.style.transform = "";
    });
    tails.forEach(({ t, bubble }) => {
      t.style.transition = "opacity 0.24s ease-out 0.12s";
      t.style.opacity = "";
      if (bubble) {
        delete bubble.dataset.tailAnim;
        bubble.style.transition = "border-radius 0.32s cubic-bezier(0.22, 0.9, 0.3, 1) 0.06s";
        shapeTailBubble(bubble);
      }
    });
  });
  setTimeout(() => {
    ghostNodes.forEach((n) => n.remove());
    moved.forEach((r) => { r.style.transition = ""; r.style.transform = ""; });
    tails.forEach(({ t, bubble }) => { t.style.transition = ""; if (bubble) bubble.style.transition = ""; });
  }, 460);
}
function eraseMessage(id) { eraseMessages([id]); }

// renderMessages() always scrolls to the newest message. For changes made
// while reading older ones (deleting, undoing a delete), stay put instead.
function renderKeepingScroll() {
  const top = messagesEl ? messagesEl.scrollTop : 0;
  renderMessages();
  if (messagesEl) messagesEl.scrollTop = top;
}

// ── "Delete for myself", undoable for 5 seconds ──────────────────────────
// The messages leave the list at once, but the server is only told when the
// 5 seconds are up (or the page is closing), so Undo is just putting them
// back. Nothing to reverse anywhere else.
const UNDO_MS = 5000;
const pendingHides = new Map(); // key -> { list: [{ m, index }], chat, timer }
let undoBarEl = null;
let undoBarTimer = null;

function hideForMe(msgs) {
  const list = msgs
    .filter((m) => m && m.id)
    .map((m) => ({ m, index: currentMsgs.findIndex((x) => x.id === m.id) }))
    .filter((x) => x.index >= 0);
  if (!list.length) return;
  const key = "h" + Date.now() + "-" + Math.random().toString(36).slice(2);
  pendingHides.set(key, { list, chat: current, timer: setTimeout(() => commitHide(key), UNDO_MS) });
  eraseMessages(list.map((x) => x.m.id));
  showUndoBar(list.length === 1 ? "Message deleted" : list.length + " messages deleted", () => undoHide(key));
}

function commitHide(key) {
  const e = pendingHides.get(key);
  if (!e) return;
  pendingHides.delete(key);
  clearTimeout(e.timer);
  if (socket) e.list.forEach(({ m }) => socket.emit("delete_message", { messageId: m.id, scope: "me" }));
}

function undoHide(key) {
  const e = pendingHides.get(key);
  if (!e) return;
  pendingHides.delete(key);
  clearTimeout(e.timer);
  hideUndoBar();
  // Back in the open chat, each at the place it was. (In another chat there is
  // nothing to do: the server never heard, so it is there when you go back.)
  if (!current || !sameChat(current, e.chat)) return;
  e.list
    .slice()
    .sort((a, b) => a.index - b.index)
    .forEach(({ m, index }) => {
      if (currentMsgs.some((x) => x.id === m.id)) return;
      currentMsgs.splice(Math.min(index, currentMsgs.length), 0, m);
      seenMsgIds.delete(m.id); // so it plays the arrival animation
    });
  renderKeepingScroll();
}

// Closing the tab inside the 5 seconds still deletes: send them now.
window.addEventListener("pagehide", () => {
  Array.from(pendingHides.keys()).forEach(commitHide);
});

function showUndoBar(text, onUndo) {
  hideUndoBar(true);
  const bar = el("div", "undo-bar");
  bar.setAttribute("role", "status");
  bar.setAttribute("aria-live", "polite");
  const t = el("span", "undo-text");
  t.textContent = text;
  const b = el("button", "undo-btn");
  b.type = "button";
  b.textContent = "Undo";
  b.addEventListener("click", onUndo);
  const line = el("span", "undo-line");
  line.style.animationDuration = UNDO_MS + "ms";
  bar.appendChild(t);
  bar.appendChild(b);
  bar.appendChild(line);
  document.body.appendChild(bar);
  undoBarEl = bar;
  requestAnimationFrame(() => bar.classList.add("show"));
  undoBarTimer = setTimeout(() => hideUndoBar(), UNDO_MS);
}

function hideUndoBar(instant) {
  clearTimeout(undoBarTimer);
  const bar = undoBarEl;
  undoBarEl = null;
  if (!bar) return;
  if (instant) { bar.remove(); return; }
  bar.classList.remove("show");
  setTimeout(() => bar.remove(), 240);
}

// scope: "everyone" | "me" (the two menu items).
function deleteMsg(m, scope) {
  if (!socket || !m.id) return;
  // Comments keep their own delete path (keyed by channelId/postId server-side).
  if (m.isComment) {
    socket.emit("delete_comment", { id: m.id });
    eraseMessage(m.id);
    return;
  }
  if (scope !== "everyone") { hideForMe([m]); return; }
  socket.emit("delete_message", { messageId: m.id, scope: "everyone" });
  eraseMessage(m.id); // optimistic — the server confirms with message_deleted
}

// ── Message reactions (basic) ───────────────────────────
// One emoji per user per message; tapping your own again removes it. The set
// must match the server whitelist. reactions live on the message as
// m.reactions = { "<emoji>": [username, ...] }.
const REACTIONS = ["❤️", "👍", "😂", "😮", "😢", "🙏"];

// Default quick reactions + a searchable emoji set for the expanded picker.
const DEFAULT_REACTIONS = ["👍", "❤️", "😂", "😮", "😢", "🙏", "🔥", "🎉"];
const RECENT_REACT_KEY = "alline_recent_reactions";
// [emoji, "space-separated keywords"] — enough to search common reactions.
const EMOJI_ALL = [
  ["😀","grin smile happy"],["😁","beam smile"],["😂","joy laugh tears"],["🤣","rofl laugh"],
  ["😊","blush smile"],["😍","love heart eyes"],["🥰","love hearts"],["😘","kiss"],
  ["😎","cool sunglasses"],["🤩","star struck wow"],["🥳","party celebrate"],["😏","smirk"],
  ["😉","wink"],["🙂","slight smile"],["🙃","upside down"],["😇","angel innocent"],
  ["😡","angry mad"],["😤","triumph steam"],["😭","sob cry"],["😢","cry sad tear"],
  ["😱","scream shock"],["😨","fear scared"],["😳","flushed embarrassed"],["🥺","pleading puppy"],
  ["😴","sleep tired"],["🤔","thinking hmm"],["🤨","raised eyebrow"],["😐","neutral"],
  ["😬","grimace awkward"],["🙄","eye roll"],["😏","smirk"],["🤐","zip mouth"],
  ["🤯","mind blown"],["😵","dizzy"],["🤮","vomit sick"],["🤢","nausea sick"],
  ["🤧","sneeze sick"],["😷","mask sick"],["🥶","cold freezing"],["🥵","hot sweat"],
  ["😈","devil evil"],["👿","imp angry devil"],["💀","skull dead"],["☠️","skull crossbones"],
  ["🤡","clown"],["👻","ghost boo"],["👽","alien"],["🤖","robot"],["💩","poop"],
  ["👍","thumbs up yes like"],["👎","thumbs down no dislike"],["👏","clap applause"],["🙌","raise hands praise"],
  ["🙏","pray thanks please"],["🤝","handshake deal"],["✊","fist"],["👊","punch fist bump"],
  ["✌️","peace victory"],["🤞","fingers crossed luck"],["🤟","love you"],["🤘","rock horns"],
  ["👌","ok perfect"],["🤌","pinch italian"],["👋","wave hi bye hello"],["💪","muscle strong flex"],
  ["🫡","salute respect"],["🫶","heart hands love"],["👀","eyes look"],["🧠","brain smart"],
  ["❤️","heart love red"],["🧡","orange heart"],["💛","yellow heart"],["💚","green heart"],
  ["💙","blue heart"],["💜","purple heart"],["🖤","black heart"],["🤍","white heart"],
  ["🤎","brown heart"],["💔","broken heart"],["❤️‍🔥","heart fire"],["💕","two hearts love"],
  ["💖","sparkling heart"],["💗","growing heart"],["💘","cupid arrow heart"],["💝","heart gift"],
  ["🔥","fire lit hot"],["✨","sparkles shine"],["⭐","star"],["🌟","glowing star"],
  ["💯","hundred perfect"],["💢","anger"],["💥","boom collision"],["💫","dizzy stars"],
  ["🎉","party tada celebrate"],["🎊","confetti party"],["🥂","cheers toast"],["🍾","champagne"],
  ["🎈","balloon"],["🎁","gift present"],["🏆","trophy win"],["🥇","gold medal first"],
  ["👑","crown king queen"],["💎","diamond gem"],["💰","money bag"],["💸","money flying"],
  ["🚀","rocket launch"],["⚡","zap lightning bolt"],["💡","idea bulb"],["✅","check yes done"],
  ["❌","cross no wrong"],["⁉️","interrobang"],["❓","question"],["❗","exclamation"],
  ["👶","baby"],["🐶","dog puppy"],["🐱","cat"],["🦊","fox"],["🐻","bear"],["🐼","panda"],
  ["🦁","lion"],["🐸","frog"],["🐵","monkey"],["🦄","unicorn"],["🐝","bee"],["🦋","butterfly"],
  ["🌹","rose flower"],["🌸","blossom flower"],["🌻","sunflower"],["🌈","rainbow"],
  ["☀️","sun sunny"],["🌙","moon night"],["⛄","snowman"],["💧","drop water"],
  ["🍕","pizza"],["🍔","burger"],["🍟","fries"],["🌮","taco"],["🍣","sushi"],["🍩","donut"],
  ["🍪","cookie"],["🎂","cake birthday"],["☕","coffee"],["🍺","beer"],["🍷","wine"],["🥤","soda drink"],
  ["⚽","soccer ball football"],["🏀","basketball"],["🎮","game controller"],["🎵","music note"],
  ["📌","pin"],["📎","clip"],["💬","speech chat"],["👁️","eye view"],
];

function recentReactions() {
  let saved = [];
  try { saved = JSON.parse(localStorage.getItem(RECENT_REACT_KEY) || "[]"); } catch (_) {}
  const out = [];
  for (const e of saved.concat(DEFAULT_REACTIONS)) {
    if (e && out.indexOf(e) < 0) out.push(e);
    if (out.length >= 8) break;
  }
  return out;
}
function pushRecentReaction(emoji) {
  if (!emoji) return;
  let saved = [];
  try { saved = JSON.parse(localStorage.getItem(RECENT_REACT_KEY) || "[]"); } catch (_) {}
  saved = [emoji].concat(saved.filter((e) => e !== emoji)).slice(0, 16);
  try { localStorage.setItem(RECENT_REACT_KEY, JSON.stringify(saved)); } catch (_) {}
}

function myReaction(m) {
  if (!m || !m.reactions) return null;
  const meLc = me.username.toLowerCase();
  for (const k of Object.keys(m.reactions)) {
    if ((m.reactions[k] || []).some((u) => (u || "").toLowerCase() === meLc)) return k;
  }
  return null;
}
function reactMsg(m, emoji) {
  if (!socket || !m.id) return;
  const next = myReaction(m) === emoji ? "" : emoji; // re-tap your own → clear
  if (!m.reactions) m.reactions = {};
  const meLc = me.username.toLowerCase();
  for (const k of Object.keys(m.reactions)) {
    m.reactions[k] = (m.reactions[k] || []).filter((u) => (u || "").toLowerCase() !== meLc);
    if (!m.reactions[k].length) delete m.reactions[k];
  }
  if (next) (m.reactions[next] = m.reactions[next] || []).push(me.username);
  socket.emit("react_message", { messageId: m.id, emoji: next });
  updateReactionsRow(m); // optimistic; server echoes message_reaction
}
// Build the chips row under a bubble, or null if there are no reactions.
function reactionsRow(m) {
  const r = m.reactions;
  if (!r) return null;
  const keys = Object.keys(r).filter((k) => (r[k] || []).length);
  if (!keys.length) return null;
  const meLc = me.username.toLowerCase();
  const row = el("div", "reactions");
  keys.forEach((k) => {
    const list = r[k] || [];
    const mine = list.some((u) => (u || "").toLowerCase() === meLc);
    const chip = el("button", "reaction-chip" + (mine ? " mine" : ""));
    chip.type = "button";
    chip.title = list.join(", ");
    const em = el("span", "rc-emoji");
    em.textContent = k;
    chip.appendChild(em);
    if (list.length > 1) {
      const c = el("span", "rc-count");
      c.textContent = String(list.length);
      chip.appendChild(c);
    }
    chip.addEventListener("click", (e) => { e.stopPropagation(); reactMsg(m, k); });
    chip.addEventListener("contextmenu", (e) => e.stopPropagation());
    row.appendChild(chip);
  });
  return row;
}
// Refresh just one message's chips in place (no full re-render / scroll jump).
function updateReactionsRow(m) {
  if (!m || !m.id || !messagesEl) return;
  let row = null;
  messagesEl.querySelectorAll(".msg-row").forEach((r) => { if (r.dataset.id === m.id) row = r; });
  if (!row) return;
  const bubble = row.querySelector(".bubble");
  if (!bubble) return;
  const old = bubble.querySelector(".reactions");
  if (old) old.remove();
  const fresh = reactionsRow(m);
  if (fresh) {
    const views = bubble.querySelector(".msg-views");
    if (views) bubble.insertBefore(fresh, views); // keep view count last
    else bubble.appendChild(fresh);
  }
}

// ── Channel post views (👁 N inside the bubble) ──
const EYE_SVG = sfIcon("eye");
function viewCountEl(m) {
  const v = el("span", "msg-views");
  v.innerHTML = EYE_SVG;
  const n = el("span", "mv-n");
  n.textContent = String(m.views || 0);
  v.appendChild(n);
  return v;
}
// Tell the server which channel posts this browser has seen.
function markChannelViews() {
  if (!current || !current.isChannel || !socket) return;
  const ids = currentMsgs.filter((m) => m.id && !m.isDeleted).map((m) => m.id);
  if (ids.length) socket.emit("view_posts", { chatId: current.id, messageIds: ids });
}
function onPostsViewed(d) {
  if (!d || !d.counts || !current || current.id !== d.chatId) return;
  Object.keys(d.counts).forEach((id) => {
    const m = currentMsgs.find((x) => x.id === id);
    if (m) m.views = d.counts[id];
    const row = messagesEl.querySelector('.msg-row[data-id="' + id + '"]');
    const n = row && row.querySelector(".msg-views .mv-n");
    if (n) n.textContent = String(d.counts[id]);
  });
}
function onMessageReaction(p) {
  if (!p || !p.id) return;
  // The pinned post atop a comment thread isn't in currentMsgs — refresh its card.
  if (current && current._comments && current.post && current.post.id === p.id) {
    current.post.reactions = p.reactions || {};
    const card = messagesEl.querySelector(".co-post");
    if (card) card.replaceWith(commentsPostCard(current.post));
    return;
  }
  // Comments live in currentMsgs while their thread is open, so a plain id
  // match covers feed messages AND comments (payload carries channelId/postId).
  const m = currentMsgs.find((x) => x.id === p.id);
  if (!m) return;
  m.reactions = p.reactions || {};
  updateReactionsRow(m);
}

// ── forward picker ──────────────────────────────────────
// Forwards a single message (openForward) or a batch of selected messages
// (openForwardList). forwardList, when set, takes precedence in forwardTo.
let forwardList = null;
function openForwardList(list) {
  forwardMsg = null;
  forwardList = (list || []).slice();
  if (!forwardList.length) return;
  _openForwardPicker();
}
function openForward(m) {
  forwardList = null;
  forwardMsg = m;
  _openForwardPicker();
}
function _openForwardPicker() {
  fwdList.innerHTML = "";
  if (allChats.length === 0) {
    const e = el("div", "fwd-empty");
    e.textContent = "No conversations to forward to.";
    fwdList.appendChild(e);
  }
  allChats.forEach((c) => {
    const row = el("div", "fwd-row");
    row.appendChild(avatarNode(c, "avatar fwd-av"));
    const nm = el("div", "fwd-name");
    nm.textContent = c.isGroup ? c.name : (c.displayName || nameFor(c.name));
    row.appendChild(nm);
    row.addEventListener("click", () => forwardTo(c));
    fwdList.appendChild(row);
  });
  fwdOverlay.classList.remove("hidden");
}
function closeForward() {
  fwdOverlay.classList.add("hidden");
  forwardMsg = null;
  forwardList = null;
  if (chatPick) { const done = chatPick; chatPick = null; fwdHead.textContent = "Forward to…"; done(null); }
}

// The same sheet as Forward, reused as a chooser for Mini Apps (Chat.share,
// Watch.start): resolves the chat the user tapped, or null if they cancelled.
let chatPick = null;
const fwdHead = document.querySelector("#fwd-overlay .fwd-head");
function pickChat(title, filter) {
  if (chatPick) closeForward();
  return new Promise((resolve) => {
    const chats = allChats.filter((c) => !filter || filter(c));
    fwdList.innerHTML = "";
    if (!chats.length) {
      const e = el("div", "fwd-empty");
      e.textContent = "No conversations yet.";
      fwdList.appendChild(e);
    }
    chats.forEach((c) => {
      const row = el("div", "fwd-row");
      row.appendChild(avatarNode(c, "avatar fwd-av"));
      const nm = el("div", "fwd-name");
      nm.textContent = c.isGroup ? c.name : (c.displayName || nameFor(c.name));
      row.appendChild(nm);
      row.addEventListener("click", () => {
        chatPick = null;
        fwdHead.textContent = "Forward to…";
        fwdOverlay.classList.add("hidden");
        resolve(c);
      });
      fwdList.appendChild(row);
    });
    fwdHead.textContent = title;
    chatPick = resolve;
    fwdOverlay.classList.remove("hidden");
  });
}

/** Send one text message to a chat, encrypted for a direct chat. */
async function sendTextTo(chat, text) {
  if (!socket) throw new Error("Not connected");
  if (chat.isGroup) {
    socket.emit("send_message", { chatId: chat.id, text: text });
  } else if (chat.isBot === true) {
    socket.emit("send_message", { recipient: chat.name, text: text });
  } else {
    if (!E2E.ready) throw new Error("Encryption not ready");
    socket.emit("send_message", { recipient: chat.name, text: await E2E.encryptFor(chat.name, text) });
  }
  toast("Sent to " + chat.name);
  return true;
}
async function forwardTo(chat, opts) {
  const o = opts || {};
  // A batch (forwardList) wins over a single (forwardMsg); messages go in order.
  const list = forwardList && forwardList.length ? forwardList.slice() : forwardMsg ? [forwardMsg] : [];
  closeForward();
  if (selectMode) exitSelectMode();
  if (!list.length || !socket) return;
  if (!chat.isGroup && chat.isBot !== true && !E2E.ready) {
    toast("Encryption not ready");
    return;
  }
  try {
    for (const m of list) {
      const body = m._raw != null ? m._raw : m._plain || "";
      if (!body) continue;
      if (chat.isGroup) {
        // An end-to-end group gets the forward encrypted like any message in
        // it; only plaintext spaces (channels, public groups) take it as is.
        const text = isPlaintextChat(chat) ? body : await E2E.encryptForGroup(chat.participants, body);
        socket.emit("send_message", { chatId: chat.id, text });
      } else if (chat.isBot === true) {
        socket.emit("send_message", { recipient: chat.name, text: body });
      } else {
        const cipher = await E2E.encryptFor(chat.name, body);
        socket.emit("send_message", { recipient: chat.name, text: cipher });
      }
    }
    toast(o.done || (list.length > 1 ? "Forwarded " + list.length + " messages" : "Forwarded"));
  } catch (e) {
    console.error("forward failed", e);
    toast(o.failed || "Couldn't forward");
  }
}
fwdCancel.addEventListener("click", closeForward);
fwdOverlay.addEventListener("click", (e) => {
  if (e.target === fwdOverlay) closeForward();
});

// ═══════════════════════════════════════════════════════════════════════
// Multi-select — ports the apps' message-selection system to web.
//   • "Select" in the message menu enters selection mode with that bubble.
//   • Circles appear at the left of every bubble; tap one (or the bubble)
//     to toggle. Press-and-drag up/down over bubbles range-selects them.
//   • A top bar shows the count + an X to cancel; the composer is replaced
//     by a quick-action bar (Reply when one is picked · Copy · Forward ·
//     Delete when every pick is your own).
// ═══════════════════════════════════════════════════════════════════════
let selectMode = false;
const selectedIds = new Set();
let selDrag = null; // { anchorIdx, moved } during a press-drag

const selBar = document.getElementById("sel-bar");
const selCountEl = document.getElementById("sel-count");
const selActions = document.getElementById("sel-actions");

function enterSelectMode(m) {
  selectMode = true;
  selectedIds.clear();
  if (m && m.id) selectedIds.add(m.id);
  closeMsgMenu();
  cancelComposeContext(); // a reply/edit chip makes no sense in select mode
  messagesEl.classList.add("selecting");
  chatViewEl.classList.add("selmode");
  selBar.classList.remove("hidden");
  selActions.style.position = ""; // the pill floats (CSS); drop any inline position
  selActions.classList.remove("hidden");
  updateSelectionUI();
}
function exitSelectMode() {
  if (!selectMode) return;
  selectMode = false;
  selectedIds.clear();
  selDrag = null;
  messagesEl.classList.remove("selecting");
  chatViewEl.classList.remove("selmode");
  selBar.classList.add("hidden");
  selActions.classList.add("hidden");
  Array.from(messagesEl.children).forEach((row) => row.classList.remove("selected", "sel-first", "sel-last"));
}
function toggleSelect(id) {
  if (!id) return;
  if (selectedIds.has(id)) selectedIds.delete(id);
  else selectedIds.add(id);
}
function selectRange(a, b) {
  const lo = Math.min(a, b);
  const hi = Math.max(a, b);
  for (let i = lo; i <= hi; i++) {
    const m = currentMsgs[i];
    if (m && m.id) selectedIds.add(m.id); // drag is additive, like the app
  }
}
function updateSelectionUI() {
  // Selected rows that sit next to each other read as one block: only the
  // first and last of a run get rounded corners (sel-first / sel-last).
  let prevSel = null;
  Array.from(messagesEl.children).forEach((row) => {
    const id = row.dataset.id;
    const on = !!id && selectedIds.has(id);
    row.classList.toggle("selected", on);
    row.classList.remove("sel-first", "sel-last");
    if (on) {
      if (!prevSel) row.classList.add("sel-first");
      prevSel = row;
    } else {
      if (prevSel) prevSel.classList.add("sel-last");
      prevSel = null;
    }
  });
  if (prevSel) prevSel.classList.add("sel-last");
  const n = selectedIds.size;
  selCountEl.textContent = n === 1 ? "1 selected" : n + " selected";
  renderSelActions();
}
function selectedMsgs() {
  // In current thread order, only messages still present.
  return currentMsgs.filter((m) => m.id && selectedIds.has(m.id));
}
// The pill is as wide as its actions. When they change (a photo in the
// selection takes Copy away, say), it eases from its old width to the new one
// instead of jumping.
function renderSelActions() {
  const before = selectMode ? selActions.offsetWidth : 0;
  clearTimeout(selActions._widthTimer);
  selActions.style.transition = "";
  selActions.style.width = "";
  buildSelActions();
  if (!before) return;
  const after = selActions.offsetWidth;
  const reduce = window.matchMedia && matchMedia("(prefers-reduced-motion: reduce)").matches;
  if (!after || reduce || Math.abs(after - before) < 1) return;
  selActions.style.overflow = "clip";
  selActions.style.width = before + "px";
  selActions.getBoundingClientRect(); // commit the old width
  selActions.style.transition = "width 0.32s cubic-bezier(0.2, 0.9, 0.25, 1)";
  selActions.style.width = after + "px";
  selActions._widthTimer = setTimeout(() => {
    selActions.style.transition = "";
    selActions.style.width = "";
    selActions.style.overflow = "";
  }, 360);
}
function buildSelActions() {
  selActions.innerHTML = "";
  const msgs = selectedMsgs();
  if (msgs.length === 0) return;
  const sendable = current && E2E.ready;
  const hasRealText = (m) => !m.isDeleted && m._plain && m._plain !== "Message unavailable.";
  const copyable = msgs.filter((m) => !m._isMedia && hasRealText(m));
  const forwardable = msgs.filter((m) => !m.isDeleted && (m._raw != null || hasRealText(m)));

  const actions = [];
  if (msgs.length === 1 && sendable && !msgs[0].isDeleted) {
    const only = msgs[0];
    actions.push({ label: "Reply", icon: MENU_ICON.reply, fn: () => { exitSelectMode(); startReply(only); } });
  }
  if (copyable.length) {
    actions.push({ label: "Copy", icon: MENU_ICON.copy, fn: () => {
      copyText(transcriptOf(copyable, copyable.length > 1));
      toast(copyable.length > 1 ? "Copied " + copyable.length + " messages" : "Copied");
      exitSelectMode();
    }});
  }
  if (sendable && forwardable.length) {
    actions.push({ label: "Forward", icon: MENU_ICON.forward, fn: () => openForwardList(forwardable) });
  }
  if (forwardable.length && window.AllineBuiltins) {
    actions.push({ label: "Save to Notes", icon: MENU_ICON.notes, fn: () => {
      AllineBuiltins.pickNoteAndSave(chatTitleOf(current), transcriptOf(forwardable, true), forwardable.length);
      exitSelectMode();
    }});
  }
  if (sendable && forwardable.length) {
    // Saved Messages, as on Android: a chat with yourself, encrypted for your
    // own devices, so every device you're signed in on gets them.
    actions.push({ label: "Send to my devices", icon: MENU_ICON.devices, fn: () => {
      forwardList = forwardable.slice();
      forwardMsg = null;
      forwardTo({ name: me.username, isGroup: false }, {
        done: forwardable.length > 1 ? forwardable.length + " messages sent to your devices" : "Sent to your devices",
        failed: "Couldn't send to your devices",
      });
    }});
  }
  // Any selection can be deleted for me; the dialog adds "for everyone" when
  // every selected message allows it.
  if (msgs.some((m) => m.id && !m.isDeleted)) {
    actions.push({ label: "Delete", icon: MENU_ICON.trash, danger: true, fn: () => deleteSelected(msgs) });
  }
  if (actions.length === 0) {
    const hint = el("div", "sa-hint");
    hint.textContent = "No actions available";
    selActions.appendChild(hint);
    return;
  }
  actions.forEach((a) => {
    if (a.danger && selActions.children.length) selActions.appendChild(el("span", "sa-sep"));
    const btn = el("button", "sa-btn" + (a.danger ? " danger" : ""));
    btn.type = "button";
    btn.title = a.label;
    btn.setAttribute("aria-label", a.label);
    const ic = el("span", "sa-ic");
    ic.innerHTML = a.icon;
    const lb = el("span", "sa-label");
    lb.textContent = a.label;
    btn.appendChild(ic);
    btn.appendChild(lb);
    btn.addEventListener("click", a.fn);
    selActions.appendChild(btn);
  });
}
async function deleteSelected(msgs) {
  if (!socket) return;
  const list = msgs.filter((m) => m.id);
  if (!list.length) return;
  const everyone = list.every(canDeleteForEveryone);
  const scope = await deleteChoiceDialog(list.length, everyone);
  if (!scope) return;
  exitSelectMode();
  if (scope === "me") { hideForMe(list); return; }
  list.forEach((m) => socket.emit("delete_message", { messageId: m.id, scope }));
  eraseMessages(list.map((m) => m.id));
}

// Pointer-driven selection: tap toggles, press-drag range-selects. Handlers
// live on the messages container (capture phase) so they pre-empt the
// bubbles' own click/lightbox/menu handlers while selecting.
function selRowFromPoint(x, y) {
  const node = document.elementFromPoint(x, y);
  const row = node && node.closest ? node.closest(".msg-row") : null;
  return row && messagesEl.contains(row) ? row : null;
}
function onSelPointerDown(e) {
  if (!selectMode) return;
  if (e.button != null && e.button !== 0) return; // left button / touch only
  const row = e.target.closest ? e.target.closest(".msg-row") : null;
  if (!row || !messagesEl.contains(row)) return;
  e.stopPropagation();
  if (e.pointerType === "mouse") e.preventDefault(); // no text-selection drag
  const idx = parseInt(row.dataset.idx, 10);
  selDrag = { anchorIdx: idx, moved: false };
  window.addEventListener("pointermove", onSelPointerMove, true);
  window.addEventListener("pointerup", onSelPointerUp, true);
  window.addEventListener("pointercancel", onSelPointerUp, true);
}
function onSelPointerMove(e) {
  if (!selDrag) return;
  const row = selRowFromPoint(e.clientX, e.clientY);
  if (!row) return;
  const idx = parseInt(row.dataset.idx, 10);
  if (isNaN(idx)) return;
  if (idx !== selDrag.anchorIdx) selDrag.moved = true;
  if (selDrag.moved) {
    selectRange(selDrag.anchorIdx, idx);
    updateSelectionUI();
  }
}
function onSelPointerUp() {
  window.removeEventListener("pointermove", onSelPointerMove, true);
  window.removeEventListener("pointerup", onSelPointerUp, true);
  window.removeEventListener("pointercancel", onSelPointerUp, true);
  if (!selDrag) return;
  if (!selDrag.moved) {
    const m = currentMsgs[selDrag.anchorIdx];
    if (m && m.id) toggleSelect(m.id);
  }
  selDrag = null;
  if (selectedIds.size === 0) {
    exitSelectMode();
    // The click that follows this pointerup still belongs to the selection:
    // without this, deselecting the last message on a photo opened the viewer.
    selSwallowClick = true;
    setTimeout(() => { selSwallowClick = false; }, 0);
  } else updateSelectionUI();
}
let selSwallowClick = false;
messagesEl.addEventListener("pointerdown", onSelPointerDown, true);
// Swallow the click that follows a selection tap so media/links don't open.
messagesEl.addEventListener(
  "click",
  (e) => {
    if (selectMode || selSwallowClick) {
      selSwallowClick = false;
      e.stopPropagation();
      e.preventDefault();
    }
  },
  true
);
selBar && document.getElementById("sel-x").addEventListener("click", exitSelectMode);
document.addEventListener("keydown", (e) => {
  if (e.key === "Escape" && selectMode) exitSelectMode();
});

// ── compose context (reply / edit chip) ─────────────────
function showComposeContext() {
  if (editingMessage) {
    ccIcon.innerHTML = MENU_ICON.edit;
    ccLabel.textContent = "Editing message";
    ccText.textContent = editingMessage._plain || "";
    composeCtx.classList.remove("hidden");
    sendBtn.classList.add("editing");
  } else if (replyingTo) {
    const priv = replyPrivately && current && current.isGroup;
    ccIcon.innerHTML = priv ? MENU_ICON.replyPrivate : MENU_ICON.reply;
    ccLabel.textContent = (priv ? "Replying privately to " : "Reply to ") + nameFor(replyingTo.sender || "");
    ccText.textContent = replyingTo._plain || "";
    ccNote.textContent = priv ? "Others won't see your message in this group." : "";
    ccNote.classList.toggle("hidden", !priv);
    composeCtx.classList.toggle("private", !!priv);
    composeCtx.classList.remove("hidden");
    sendBtn.classList.remove("editing");
  } else {
    sendBtn.classList.remove("editing");
    hideComposeContextPill();
    return;
  }
  // Showing again while it was fading out: keep it.
  if (composeCtx._closing) { composeCtx._closing.cancel(); composeCtx._closing = null; }
}
// Closing fades the pill out (a touch smaller, sinking towards the bar)
// rather than cutting it.
function hideComposeContextPill() {
  if (composeCtx.classList.contains("hidden") || composeCtx._closing) return;
  const reduce = window.matchMedia && matchMedia("(prefers-reduced-motion: reduce)").matches;
  const done = () => {
    composeCtx._closing = null;
    composeCtx.classList.add("hidden");
    composeCtx.style.animation = ""; // a later show slides in again
  };
  if (reduce || typeof composeCtx.animate !== "function") { done(); return; }
  const a = composeCtx.animate(
    [{ opacity: 1, transform: "none" }, { opacity: 0, transform: "translateY(6px) scale(0.97)" }],
    { duration: 180, easing: "cubic-bezier(0.4, 0, 1, 1)" }
  );
  composeCtx._closing = a;
  a.onfinish = done;
}
function cancelComposeContext() {
  if (replyMorph) replyMorph();
  const wasEditing = !!editingMessage;
  replyingTo = null;
  replyPrivately = false;
  editingMessage = null;
  if (wasEditing) msgInput.value = "";
  showComposeContext();
  syncComposerMode();
}
ccClose.addEventListener("click", () => {
  cancelComposeContext();
  msgInput.focus();
});

// ── tiny toast ──────────────────────────────────────────
let toastTimer = null;
function toast(msg) {
  let t = document.getElementById("app-toast");
  if (!t) {
    t = el("div", "app-toast");
    t.id = "app-toast";
    document.body.appendChild(t);
  }
  t.textContent = msg;
  t.classList.add("show");
  if (toastTimer) clearTimeout(toastTimer);
  toastTimer = setTimeout(() => t.classList.remove("show"), 1800);
}

// Styled yes/no dialog — replaces native confirm(). Resolves true on confirm.
function confirmDialog(opts) {
  const o = typeof opts === "string" ? { body: opts } : (opts || {});
  return new Promise((resolve) => {
    const overlay = el("div", "confirm-overlay");
    const modal = el("div", "confirm-modal");
    if (o.title) {
      const h = el("div", "confirm-title");
      h.textContent = o.title;
      modal.appendChild(h);
    }
    const body = el("div", "confirm-body");
    body.textContent = o.body || "Are you sure?";
    modal.appendChild(body);
    // Optional switch (o.check = { label, bodyOn }): the body follows it, and the
    // dialog then resolves { ok, checked } instead of a plain boolean.
    let checked = false;
    if (o.check) {
      const row = el("button", "confirm-check");
      row.type = "button";
      row.setAttribute("role", "switch");
      row.setAttribute("aria-checked", "false");
      const lb = el("span", "confirm-check-label");
      lb.textContent = o.check.label;
      // A switch, or with `box: true` a checkbox (e.g. "Do not ask again").
      const sw = el("span", o.check.box ? "c-box" : "s-switch");
      if (o.check.box) sw.innerHTML = sfIcon("checkmark"); else sw.appendChild(el("span", "s-switch-knob"));
      if (o.check.box) { row.appendChild(sw); row.appendChild(lb); row.setAttribute("role", "checkbox"); }
      else { row.appendChild(lb); row.appendChild(sw); }
      row.addEventListener("click", () => {
        checked = !checked;
        sw.classList.toggle("on", checked);
        row.setAttribute("aria-checked", checked ? "true" : "false");
        body.textContent = checked && o.check.bodyOn ? o.check.bodyOn : (o.body || "");
      });
      modal.appendChild(row);
    }
    const actions = el("div", "confirm-actions");
    const cancel = el("button", "confirm-btn confirm-cancel");
    cancel.textContent = o.cancelLabel || "Cancel";
    const ok = el("button", "confirm-btn confirm-ok" + (o.danger ? " danger" : ""));
    ok.textContent = o.confirmLabel || "Confirm";
    if (!o.alertOnly) actions.appendChild(cancel);
    actions.appendChild(ok);
    modal.appendChild(actions);
    overlay.appendChild(modal);
    document.body.appendChild(overlay);
    requestAnimationFrame(() => overlay.classList.add("show"));

    let done = false;
    function close(val) {
      if (done) return;
      done = true;
      overlay.classList.remove("show");
      document.removeEventListener("keydown", onKey, true);
      setTimeout(() => overlay.remove(), 180);
      resolve(o.check ? { ok: !!val, checked } : val);
    }
    function onKey(e) {
      if (e.key === "Escape") { e.preventDefault(); close(false); }
      else if (e.key === "Enter") { e.preventDefault(); close(true); }
    }
    cancel.addEventListener("click", () => close(false));
    ok.addEventListener("click", () => close(true));
    overlay.addEventListener("mousedown", (e) => { if (e.target === overlay) close(false); });
    document.addEventListener("keydown", onKey, true);
    ok.focus();
  });
}

// Styled single-line input dialog — replaces native prompt(). Resolves the
// typed string on Save, or null on cancel. Pass { disabled:true } to show a
// read-only field (e.g. while a change is on cooldown).
function promptDialog(opts) {
  const o = opts || {};
  return new Promise((resolve) => {
    const overlay = el("div", "confirm-overlay");
    const modal = el("div", "confirm-modal prompt-modal");
    if (o.title) { const h = el("div", "confirm-title"); h.textContent = o.title; modal.appendChild(h); }
    const field = el("div", "prompt-field" + (o.disabled ? " disabled" : ""));
    if (o.prefix) { const px = el("span", "prompt-prefix"); px.textContent = o.prefix; field.appendChild(px); }
    const input = document.createElement("input");
    input.type = o.type || "text";
    input.className = "prompt-input";
    input.value = o.value || "";
    if (o.placeholder) input.placeholder = o.placeholder;
    if (o.maxLength) input.maxLength = o.maxLength;
    if (o.disabled) input.disabled = true;
    field.appendChild(input);
    modal.appendChild(field);
    if (o.hint) { const ht = el("div", "prompt-hint"); ht.textContent = o.hint; modal.appendChild(ht); }
    const actions = el("div", "confirm-actions");
    const cancel = el("button", "confirm-btn confirm-cancel"); cancel.textContent = "Cancel";
    const ok = el("button", "confirm-btn confirm-ok"); ok.textContent = o.confirmLabel || "Save";
    if (o.disabled) ok.disabled = true;
    actions.appendChild(cancel); actions.appendChild(ok);
    modal.appendChild(actions);
    overlay.appendChild(modal);
    document.body.appendChild(overlay);
    requestAnimationFrame(() => overlay.classList.add("show"));

    if (o.transform) input.addEventListener("input", () => {
      const p = input.selectionStart;
      input.value = o.transform(input.value);
      try { input.setSelectionRange(p, p); } catch (_) {}
    });

    let done = false;
    function close(val) {
      if (done) return; done = true;
      overlay.classList.remove("show");
      document.removeEventListener("keydown", onKey, true);
      setTimeout(() => overlay.remove(), 180);
      resolve(val);
    }
    function onKey(e) {
      if (e.key === "Escape") { e.preventDefault(); close(null); }
      else if (e.key === "Enter" && !o.disabled) { e.preventDefault(); close(input.value); }
    }
    cancel.addEventListener("click", () => close(null));
    ok.addEventListener("click", () => close(o.disabled ? null : input.value));
    overlay.addEventListener("mousedown", (e) => { if (e.target === overlay) close(null); });
    document.addEventListener("keydown", onKey, true);
    setTimeout(() => { if (!o.disabled) { input.focus(); input.select(); } }, 30);
  });
}

// Human cooldown text from an epoch-ms "allowed again at" stamp (0/past = none).
function cooldownText(allowedAt) {
  if (!allowedAt || allowedAt <= Date.now()) return "";
  const days = Math.ceil((allowedAt - Date.now()) / 86400000);
  return days <= 1 ? "available again in under a day" : "available again in " + days + " days";
}

// Change the editable display name (server enforces a 7-day cooldown).
async function changeName() {
  const locked = cooldownText(me.nameChangeAllowedAt);
  const val = await promptDialog({
    title: "Change name",
    value: me.name || me.username,
    placeholder: "Your name",
    maxLength: 40,
    disabled: !!locked,
    hint: locked
      ? "You changed your name recently — " + locked + "."
      : "This is your display name. You can change it once every 7 days.",
  });
  if (val == null) return;
  const name = val.trim();
  if (!name || name === me.name) return;
  try {
    const r = await API.postAuth("/me/name", { name });
    me.name = r.name;
    me.nameChangeAllowedAt = r.nameChangeAllowedAt || 0;
    renderYou();
    toast("Name updated");
  } catch (e) { toast(e.message || "Couldn't update name"); }
}

// Change the username/handle (server enforces a 30-day cooldown + full rename).
async function changeUsername() {
  const locked = cooldownText(me.usernameChangeAllowedAt);
  const val = await promptDialog({
    title: "Change username",
    value: me.username,
    placeholder: "username",
    prefix: "u.allinechat.com/",
    maxLength: 64,
    disabled: !!locked,
    transform: (s) => s.toLowerCase().replace(/[^a-z0-9_.\-]/g, ""),
    hint: locked
      ? "You changed your username recently — " + locked + "."
      : "This is your public link. Once every 30 days · 3–64 chars: a–z 0–9 _ . -",
  });
  if (val == null) return;
  const uname = val.trim().toLowerCase();
  if (!uname || uname === me.username) return;
  if (uname.length < 3) { toast("Username must be at least 3 characters"); return; }
  try {
    const r = await API.postAuth("/me/username", { username: uname });
    me.username = r.username;
    try { const u = API.user() || {}; u.username = r.username; API.setSession(API.token(), u); } catch (_) {}
    toast("Username updated");
    // Reload so every cached reference to the old handle re-syncs cleanly.
    setTimeout(() => location.reload(), 700);
  } catch (e) { toast(e.message || "Couldn't update username"); }
}

// Channels and public groups are server-stored plaintext (no E2E): anyone who
// joins can read full history, and they can scale to many readers. Private
// groups and 1:1 chats stay end-to-end encrypted.
function isPlaintextChat(c) {
  return !!c && (c.isChannel === true || c.visibility === "public");
}
function isChannelOwner(c) {
  return (
    !!c && c.isChannel === true &&
    (c.creator || "").toLowerCase() === (me.username || "").toLowerCase()
  );
}
// ── Bots (server: bots.ts) ───────────────────────────────────────────────────
// A bot is an account whose 1:1 chat is NOT end-to-end encrypted — the bot has
// to read what it's sent — and the chat says so. Bot usernames always end in
// "bot", so only those are ever looked up.
const botInfoCache = new Map(); // username → info | null
function isBotChat(c) {
  return !!c && !c.isGroup && !c.secret && c.isBot === true;
}
async function loadBotInfo(name, fresh) {
  const lc = (name || "").toLowerCase();
  if (!fresh && botInfoCache.has(lc)) return botInfoCache.get(lc);
  let info = null;
  try { info = await API.get("/bots/info/" + encodeURIComponent(lc)); } catch (_) { info = null; }
  if (info && !info.username) info = null;
  botInfoCache.set(lc, info);
  return info;
}
/** A plaintext 1:1 send to a bot. */
function sendToBot(name, text, extra) {
  if (!socket || !text) return;
  socket.emit("send_message", Object.assign({ recipient: name, text: text }, extra || {}));
  botThinking(name);
}
// Dots while the bot works: shown right after you send, cleared by its reply
// (or after a few seconds if it stays quiet, which a bot may well do).
let botThinkTimer = null;
function botThinking(name) {
  if (!current || !isBotChat(current) || current.name.toLowerCase() !== (name || "").toLowerCase()) return;
  clearTimeout(botThinkTimer);
  botThinkTimer = setTimeout(() => { showTypingIndicator(); }, 250);
}
function botAnswered() {
  clearTimeout(botThinkTimer);
  hideTypingIndicator();
}
/** Run a command (menu, buttons, Start) as if typed. */
function runBotCommand(cmd) {
  if (!current || !isBotChat(current)) return;
  closeBotMenu();
  sendToBot(current.name, cmd);
}

// The accent menu button at the very left of the composer, and its sheet.
const botMenuBtn = document.getElementById("bot-menu-btn");
const botSheet = document.getElementById("bot-sheet");
const botStartBar = document.getElementById("bot-start");
function syncBotComposer() {
  const on = isBotChat(current);
  chatViewEl.classList.toggle("bot-chat", on);
  if (!on) { closeBotMenu(); chatViewEl.classList.remove("bot-fresh"); return; }
  // Before the first message the composer is a single Start button.
  chatViewEl.classList.toggle("bot-fresh", !currentMsgs.length);
}
function openBotMenu() {
  if (!current || !current._bot || !botSheet) return;
  const cmds = current._bot.commands || [];
  botSheet.innerHTML = "";
  cmds.forEach((c, i) => {
    const b = el("button", "bot-cmd");
    b.type = "button";
    b.style.setProperty("--i", i);
    const code = el("span", "bot-cmd-name");
    code.textContent = "/" + c.command;
    const d = el("span", "bot-cmd-desc");
    d.textContent = c.description || "";
    b.appendChild(code);
    b.appendChild(d);
    b.addEventListener("click", () => runBotCommand("/" + c.command));
    botSheet.appendChild(b);
  });
  botSheet.classList.remove("hidden");
  requestAnimationFrame(() => botSheet.classList.add("open"));
  botMenuBtn.classList.add("on");
  botMenuBtn.setAttribute("aria-expanded", "true");
  const first = botSheet.querySelector("button");
  if (first) first.focus({ preventScroll: true });
}
function closeBotMenu() {
  if (!botSheet || botSheet.classList.contains("hidden")) return;
  botSheet.classList.remove("open");
  if (botMenuBtn) { botMenuBtn.classList.remove("on"); botMenuBtn.setAttribute("aria-expanded", "false"); }
  setTimeout(() => { if (!botSheet.classList.contains("open")) botSheet.classList.add("hidden"); }, 200);
}
if (botMenuBtn) {
  botMenuBtn.addEventListener("click", (e) => {
    e.stopPropagation();
    if (botSheet.classList.contains("open")) closeBotMenu(); else openBotMenu();
  });
  document.addEventListener("click", (e) => { if (!botSheet.contains(e.target)) closeBotMenu(); });
  document.addEventListener("keydown", (e) => { if (e.key === "Escape") closeBotMenu(); });
}
if (botStartBar) botStartBar.addEventListener("click", () => runBotCommand("/start"));

/** The top of a bot chat: who it is, what it does, and that it isn't E2E. */
function botIntroNode(chat) {
  const info = chat._bot || {};
  const box = el("div", "bot-intro");
  const av = avatarNode(chat);
  av.classList.add("bot-intro-av");
  box.appendChild(av);
  const name = el("div", "bot-intro-name");
  name.textContent = info.name || chat.displayName || chat.name;
  box.appendChild(name);
  if (info.about) {
    const a = el("div", "bot-intro-about");
    a.textContent = info.about;
    box.appendChild(a);
  }
  if (info.description && !currentMsgs.length) {
    const d = el("div", "bot-intro-desc");
    d.textContent = info.description;
    box.appendChild(d);
  }
  if (info.testing) {
    const t = el("div", "bot-intro-test");
    t.textContent = "Only you can use this bot until Alline approves it.";
    box.appendChild(t);
  } else if (info.beta === false) {
    // Talking to bots is a btw beta (server: bots.ts inBeta).
    const t = el("a", "bot-intro-test");
    t.href = "https://btw.allinechat.com/betas/bots";
    t.target = "_blank";
    t.rel = "noopener";
    t.textContent = "Bots are in beta. Join the Bots beta on btw to chat →";
    box.appendChild(t);
  }
  const n = el("div", "bot-intro-note");
  n.innerHTML = sfIcon("eye") || "";
  n.appendChild(document.createTextNode("Chats with bots aren't end-to-end encrypted. The bot's developer can read what you send."));
  box.appendChild(n);
  return box;
}

/** A bot message's buttons: see-through pills under the bubble; each runs a command. */
function botButtonsNode(m) {
  const wrap = el("div", "bot-btns");
  (m.buttons || []).slice(0, 12).forEach((b) => {
    if (!b || !b.label || !b.command) return;
    const k = el("button", "bot-btn");
    k.type = "button";
    k.textContent = b.label;
    k.addEventListener("click", () => runBotCommand(b.command));
    wrap.appendChild(k);
  });
  return wrap;
}

// In a channel only the owner posts; everywhere else any member can.
function canPostIn(c) {
  if (!c) return false;
  if (c.isChannel === true) return isChannelOwner(c);
  return true;
}
// Channel owners can switch reactions off entirely, or limit them to a set.
function channelReactionsEnabled(c) {
  return !(c && c.isChannel === true) || c.reactionsOn !== false;
}
function channelReactionSet(c) {
  if (!c || c.isChannel !== true) return null; // unrestricted
  return Array.isArray(c.reactionSet) && c.reactionSet.length ? c.reactionSet.slice() : null;
}

// ── Typing indicator ─────────────────────────────────────────────────────────
// The server already relays `typing` / `stop_typing` between clients; web
// neither sent nor displayed them. Fades in and out rather than popping.
function typingRowEl() {
  let row = document.getElementById("typing-row");
  if (!row) {
    row = el("div", "typing-row");
    row.id = "typing-row";
    const b = el("div", "typing-bubble");
    b.appendChild(document.createElement("i"));
    b.appendChild(document.createElement("i"));
    b.appendChild(document.createElement("i"));
    row.appendChild(b);
  }
  return row;
}

function showTypingIndicator() {
  if (!messagesEl) return;
  const row = typingRowEl();
  if (row.parentNode !== messagesEl) messagesEl.appendChild(row);
  else messagesEl.appendChild(row);        // keep it last as messages arrive
  // Next frame, so the transition has a start state to animate from.
  requestAnimationFrame(() => row.classList.add("show"));
  messagesEl.scrollTop = messagesEl.scrollHeight;
  clearTimeout(typingHideTimer);
  // Safety net: peers don't always send stop_typing (tab closed, connection
  // dropped), and a stuck indicator is worse than a slightly early one.
  typingHideTimer = setTimeout(() => hideTypingIndicator(), 6000);
}

function hideTypingIndicator(immediate) {
  clearTimeout(typingHideTimer);
  const row = document.getElementById("typing-row");
  if (!row) return;
  row.classList.remove("show");
  if (immediate) { row.remove(); return; }
  // Let the fade finish before detaching.
  setTimeout(() => { if (!row.classList.contains("show")) row.remove(); }, 260);
}

// ── Chat history: the < > pill at the right of the chat header ──────────
// Back and forward through the chats opened in this tab, like a browser. Opening
// a chat any other way drops the forward part, exactly as a browser does.
const chatHist = { ids: [], pos: -1, moving: false };
function chatHistRecord(chat) {
  if (!chat || !chat.id || chatHist.moving) return;
  if (chatHist.ids[chatHist.pos] === chat.id) return;
  chatHist.ids = chatHist.ids.slice(0, chatHist.pos + 1);
  chatHist.ids.push(chat.id);
  if (chatHist.ids.length > 100) chatHist.ids.shift();
  chatHist.pos = chatHist.ids.length - 1;
  chatHistPaint();
}
/** The nearest chat in that direction that still exists (left or deleted ones are skipped). */
function chatHistTarget(step) {
  for (let i = chatHist.pos + step; i >= 0 && i < chatHist.ids.length; i += step) {
    const c = allChats.find((x) => x.id === chatHist.ids[i]);
    if (c) return { c, i };
  }
  return null;
}
function inComments() {
  const v = document.getElementById("chat-view");
  return !!(v && v.classList.contains("comments-view"));
}
function chatHistPaint() {
  const prev = document.getElementById("cv-prev"), next = document.getElementById("cv-next");
  // In a comments thread, < is "back to the channel" (there is no other back button there).
  if (prev) prev.disabled = !inComments() && !chatHistTarget(-1);
  if (next) next.disabled = !chatHistTarget(1);
}
async function chatHistGo(step) {
  const t = chatHistTarget(step);
  if (!t) return;
  chatHist.pos = t.i;
  chatHist.moving = true;
  try { await selectChat(t.c); } finally { chatHist.moving = false; chatHistPaint(); }
}
document.getElementById("cv-prev").addEventListener("click", () => {
  if (inComments()) { closeComments(); chatHistPaint(); return; }
  chatHistGo(-1);
});
// Entering or leaving a comments thread changes what < can do.
new MutationObserver(chatHistPaint).observe(document.getElementById("chat-view"), { attributes: true, attributeFilter: ["class"] });
document.getElementById("cv-next").addEventListener("click", () => chatHistGo(1));

async function selectChat(chat, rowEl) {
  // A song played from a card stops when you move to another chat.
  if (!runningMiniApp) maMusic.stop();
  // Opening a conversation tears down any Mini App holding the pane.
  closeMiniApp();
  current = chat;
  chatHistRecord(chat);
  document.dispatchEvent(new CustomEvent("alline:mainchat"));
  // New thread: forget which messages have been painted, and suppress entry
  // animations for the history that is about to load.
  seenMsgIds = new Set();
  firstMsgPaint = true;
  hideTypingIndicator(true);
  if (chat) chat._unread = 0; // opening clears its unread
  updateNavBadge();
  closeMsgMenu();
  closeProfile();
  exitSelectMode(); // leave multi-select when switching chats
  if (composer.classList.contains("recording")) stopRecording(false); // drop a half-recorded note
  if (editingMessage) msgInput.value = ""; // drop a half-finished edit from another chat
  replyingTo = null;
  editingMessage = null;
  clearStage(); // drop any staged attachment from the previous chat
  showComposeContext();
  document.querySelectorAll(".chat-row.active").forEach((r) => r.classList.remove("active"));
  if (rowEl) rowEl.classList.add("active");

  emptyStateEl.classList.add("hidden");
  chatViewEl.classList.remove("hidden");
  homeEl.classList.add("chat-open"); // mobile: show only the chat
  cvTitle.textContent = chat.displayName || chat.name;
  cvStatus.textContent = "";
  ChatAura.apply(chat);
  cvStatus.classList.remove("online");
  // A bot? Rows and search results say so; anything else ending in "bot" is
  // asked once. Bots get no calls, no presence, and a plaintext composer.
  if (!chat.isGroup && !chat.secret && (chat.isBot === true || (chat.isBot === undefined && /bot$/i.test(chat.name || "")))) {
    const info = await loadBotInfo(chat.name, chat.isBot === true);
    if (!sameChat(current, chat)) return;
    chat.isBot = !!info;
    if (info) chat._bot = info;
  }
  // Groups call through the SFU (groupcall.js); channels and bots have no calls.
  cvActions.style.display = chat.isChannel || isBotChat(chat) ? "none" : "flex";
  document.getElementById("cv-watch").style.display = chat.isGroup ? "none" : "";
  if (isBotChat(chat)) {
    cvStatus.textContent = "bot";
  } else if (chat.isGroup) {
    // While previewing (not joined) we only know the count, not the roster.
    const n = chat._previewMode ? (chat.memberCount || 0) : (chat.participants || []).length;
    if (chat.isChannel) {
      cvStatus.textContent = n + " subscriber" + (n === 1 ? "" : "s");
    } else {
      cvStatus.textContent = n ? n + " members" : "Group";
    }
    // Full detail (members-only) — creator, permissions and the group's
    // events, which the event cards and the countdown banner draw from.
    // Skipped while previewing a space you haven't joined.
    if (!chat._previewMode) {
      const hadCreator = !!chat.creator;
      const loadDetail = window.AllineEvents
        ? AllineEvents.loadChat(chat)
        : API.get("/groups/" + encodeURIComponent(chat.id)).then((d) => {
            if (d) { chat.creator = d.creator || null; if (Array.isArray(d.participants)) chat.participants = d.participants; }
            return d;
          });
      loadDetail
        .then((d) => {
          if (!sameChat(current, chat) || !d) return;
          if (!hadCreator && chat.creator) renderMessages();
        })
        .catch(() => {});
    }
  } else {
    loadPresence(chat.name); // online / last seen
  }
  if (window.AllineEvents && !chat.isGroup) AllineEvents.refreshBanner(); // no countdown in a 1:1
  const newAv = avatarNode(chat);
  newAv.id = "cv-avatar";
  cvAvatar.replaceWith(newAv);
  cvAvatar = newAv;
  if (!chat.isGroup && !chat._channelDM) refreshHeaderAvatar(chat); // authoritative peer avatar
  updateComposerLock();
  autoGrowComposer(); // size the message box now that the composer is visible
  clearComposeLink(); updateComposeLinkPreview(); // refresh link preview for this chat

  // Fetching history and RSA-unwrapping a couple of hundred messages is not
  // instant, so the thread shows the app loader while it happens.
  messagesEl.innerHTML = "";
  messagesEl.appendChild(loaderBlock("Loading messages"));
  currentMsgs = [];
  try {
    const url = chat.isGroup
      ? `/messages?chatId=${encodeURIComponent(chat.id)}`
      : `/messages?user1=${encodeURIComponent(me.username)}&user2=${encodeURIComponent(chat.name)}`;
    const msgs = await API.get(url);
    // Guard against a slow response after the user switched chats.
    if (!sameChat(current, chat)) return;
    // Show the most recent slice (decrypting a huge history with RSA per
    // message is heavy; the apps page the tail too).
    // Messages deleted before erasing existed are stubs on the server; they
    // are not shown at all.
    currentMsgs = Array.isArray(msgs) ? msgs.filter((x) => !x.isDeleted).slice(-200) : [];
    await decryptThread(currentMsgs);
    if (!sameChat(current, chat)) return;
    renderMessages();
    checkSecurityCode(chat);
    markChatRead(chat); // I've opened it → tell the sender(s) it's seen
    markChannelViews(); // count my view of the channel's posts
  } catch (e) {
    if (e.message !== "Unauthorized") {
      messagesEl.innerHTML = '<div class="state">Couldn\'t load messages.</div>';
    }
  }
}

// Does an incoming message belong to the open conversation?
function belongsToOpen(m) {
  if (!current) return false;
  if (current.isGroup) return m.chatId === current.id;
  if (!m.recipient) return false; // group message, not this 1:1
  const a = (m.sender || "").toLowerCase();
  const b = (m.recipient || "").toLowerCase();
  const meLc = me.username.toLowerCase();
  const peer = current.name.toLowerCase();
  return (a === meLc && b === peer) || (a === peer && b === meLc);
}

async function onNewMessage(m) {
  if (belongsToOpen(m)) {
    if (isBotChat(current) && !isMine(m)) botAnswered();
    await decodeMessage(m);
    currentMsgs.push(m);
    renderMessages();
    if (!isMine(m)) markChatRead(current); // seen it live while the chat is open
    if (current && current.isChannel && m.id && socket) {
      socket.emit("view_posts", { chatId: current.id, messageIds: [m.id] }); // count this live view
    }
  }
  bumpSidebar(m);
}

// Live edit / delete from the server (any of my/their devices).
async function onMessageEdited(p) {
  if (!p || !p.id) return;
  const m = currentMsgs.find((x) => x.id === p.id);
  if (!m) return;
  m.text = p.text;
  m.isEdited = true;
  await decodeMessage(m);
  renderMessages();
}
function onMessageDeleted(p) {
  if (!p || !p.id) return;
  eraseMessage(p.id);
}

// ── Read receipts (Seen / Delivered / Read), mirroring the apps ──
// Tell the server I've seen the open chat's incoming messages (1:1 → {peer},
// group → {chatId}). Gated by the "Read receipts" setting and only when the tab
// is actually visible (you haven't really "seen" a backgrounded tab). The
// server then emits messages_read / group_messages_read to the original sender.
function markChatRead(chat) {
  if (!chat || !socket) return;
  if (document.hidden) return;
  // Disappearing messages count down from when they're read. This tells the
  // server they're on screen; it is not a receipt and goes even with those off.
  if (chat.disappearingTtlMs > 0) socket.emit("disappear_seen", chat.isGroup ? { chatId: chat.id } : { peer: chat.name });
  if (!getPref("chat::Read receipts", true)) return; // privacy: don't send receipts
  if (chat.isGroup) socket.emit("mark_read", { chatId: chat.id });
  else socket.emit("mark_read", { peer: chat.name });
}
// Sender side: my messages were read by the peer (1:1).
function onMessagesRead(d) {
  if (!d || !Array.isArray(d.ids)) return;
  let changed = false;
  for (const id of d.ids) {
    const m = currentMsgs.find((x) => x.id === id);
    if (m && !m.readAt) { m.readAt = d.readAt || new Date().toISOString(); changed = true; }
  }
  if (changed) updateReadStatus();
}
// Sender side: a group member read my messages.
function onGroupMessagesRead(d) {
  if (!d || !Array.isArray(d.ids) || !d.reader) return;
  if (!current || !current.isGroup || current.id !== d.chatId) return;
  const reader = d.reader.toLowerCase();
  let changed = false;
  for (const id of d.ids) {
    const m = currentMsgs.find((x) => x.id === id);
    if (!m) continue;
    if (!Array.isArray(m.readBy)) m.readBy = [];
    if (!m.readBy.some((u) => (u || "").toLowerCase() === reader)) { m.readBy.push(d.reader); changed = true; }
  }
  if (changed) updateReadStatus();
}

function relReadTime(iso) {
  const t = Date.parse(iso);
  if (isNaN(t)) return "";
  const diff = Date.now() - t;
  if (diff < 60000) return "just now";
  if (diff < 3600000) return Math.floor(diff / 60000) + "m ago";
  if (diff < 86400000) return Math.floor(diff / 3600000) + "h ago";
  return fmtClock(iso);
}

// The status row shown under my latest message: Delivered → Read (1:1), or
// reader avatars + "Read"/"Read by N" (group).
function statusNode(m) {
  const st = el("div", "msg-status");
  if (current && current.isGroup) {
    const meLc = me.username.toLowerCase();
    const others = (current.participants || []).filter((p) => (p || "").toLowerCase() !== meLc);
    const readers = (m.readBy || []).filter((u) => (u || "").toLowerCase() !== meLc);
    if (readers.length === 0) {
      st.classList.add("delivered");
      st.textContent = "Delivered";
      return st;
    }
    const allRead = others.length > 0 &&
      others.every((o) => readers.some((r) => (r || "").toLowerCase() === (o || "").toLowerCase()));
    const avs = el("div", "ms-avs");
    readers.slice(0, 3).forEach((r) => avs.appendChild(avatarNode({ name: r }, "avatar ms-av")));
    st.classList.add("read");
    const lbl = el("span", "ms-label");
    lbl.textContent = allRead ? "Read" : "Read by " + readers.length;
    st.appendChild(avs);
    st.appendChild(lbl);
    return st;
  }
  if (m.readAt) {
    st.classList.add("read");
    st.textContent = "Read · " + relReadTime(m.readAt);
  } else {
    st.classList.add("delivered");
    st.textContent = "Delivered";
  }
  return st;
}

// Place (or refresh) the status under the last own, non-deleted message —
// without re-rendering the whole thread (so a read receipt won't scroll-jump).
function updateReadStatus() {
  const old = messagesEl.querySelector(".msg-status");
  if (old) old.remove();
  if (!current || !currentMsgs.length) return;
  let target = null;
  for (let i = currentMsgs.length - 1; i >= 0; i--) {
    const m = currentMsgs[i];
    if (isMine(m) && !m.isDeleted && !m._localNotice && !isSystemMsg(m)) { target = m; break; }
  }
  if (!target || !target.id) return;
  // Find the row by id — centered notices/separators make index lookup wrong.
  let row = null;
  messagesEl.querySelectorAll(".msg-row").forEach((r) => {
    if (r.dataset.id === target.id) row = r;
  });
  if (!row) return;
  row.appendChild(statusNode(target)); // own wrapped line, not the bubble-wrap
}
// Returning focus to the tab (with a chat open) marks its messages seen.
document.addEventListener("visibilitychange", () => {
  if (!document.hidden && current) markChatRead(current);
});
window.addEventListener("focus", () => {
  if (current) markChatRead(current);
});

// Update the matching sidebar row's preview + reorder; refetch if it's new.
async function bumpSidebar(m) {
  const time = fmtClock(m.timestamp);
  let chat;
  if (m.chatId) chat = allChats.find((c) => c.isGroup && c.id === m.chatId);
  if (!chat && m.recipient) {
    const meLc = me.username.toLowerCase();
    const other = (m.sender || "").toLowerCase() === meLc
      ? (m.recipient || "").toLowerCase()
      : (m.sender || "").toLowerCase();
    chat = allChats.find((c) => !c.isGroup && (c.name || "").toLowerCase() === other);
  }
  if (!chat) {
    // Unknown sender → could be a brand-new conversation or a message request.
    if (!isMine(m)) plainOf(m.text, false, m.sender).then((p) => maybeNotify(m, null, p));
    refreshChats();
    fetchRequests();
    return;
  }
  chat.lastMessage = m.text;
  chat._preview = await plainOf(m.text, isMine(m), m.sender);
  chat.time = time;
  // Unread: count incoming messages for chats that aren't currently open.
  const isOpen = current && sameChat(chat, current);
  if (!isMine(m) && !isOpen) chat._unread = (chat._unread || 0) + 1;
  if (chat.muted) {
    // Silenced: refresh the preview but DON'T bump to the top or notify, and
    // it won't feed the nav badge (see updateNavBadge). Position is preserved
    // by leaving lastTimestamp untouched.
    updateNavBadge();
    renderCurrent();
    return;
  }
  chat.lastTimestamp = m.timestamp || new Date().toISOString();
  maybeNotify(m, chat, chat._preview); // OS notification (tab hidden)
  maybeInAppNotify(m, chat, chat._preview); // in-app slide-in (tab visible, other chat)
  allChats.sort((a, b) => (b.lastTimestamp || "").localeCompare(a.lastTimestamp || ""));
  updateNavBadge();
  renderCurrent();
}

// ── E2E helpers ─────────────────────────────────────────
/**
 * Hand control back to the browser so it can paint.
 *
 * `scheduler.yield()` where it exists, a macrotask otherwise. A microtask
 * (await Promise.resolve()) is NOT enough — microtasks drain before the browser
 * gets to render, so the loop would still block a repaint.
 */
function yieldToBrowser() {
  if (window.scheduler && typeof scheduler.yield === "function") return scheduler.yield();
  return new Promise((r) => setTimeout(r, 0));
}

/**
 * Decrypt a thread without freezing the page.
 *
 * `Promise.all(msgs.map(decodeMessage))` looked concurrent but was not:
 * unwrapping the AES key is a synchronous RSA operation in forge, so the whole
 * list ran back to back on the main thread with no chance to paint. On a couple
 * of hundred messages that is seconds of a completely locked UI — which is why
 * the loader appeared to freeze the moment it was needed most.
 *
 * Decrypting in small batches with a yield between them costs a little wall
 * clock and gives back every frame in between.
 */
async function decryptThread(msgs) {
  const BATCH = 12;
  for (let i = 0; i < msgs.length; i += BATCH) {
    await Promise.all(msgs.slice(i, i + BATCH).map((m) => decodeMessage(m)));
    if (i + BATCH < msgs.length) await yieldToBrowser();
  }
}
async function reDecryptAndRender() {
  if (!current) return;
  await decryptThread(currentMsgs);
  renderMessages();
}
async function decryptPreviews() {
  // Same batching as decryptThread: one RSA unwrap per chat, and this runs on
  // every reconnect, so a long chat list would stall the list it is filling.
  const BATCH = 12;
  for (let i = 0; i < allChats.length; i += BATCH) {
    await Promise.all(allChats.slice(i, i + BATCH).map(async (c) => {
      // The list doesn't say who sent the last message; in a 1:1 it's the peer
      // or us, and decrypt() always tries us.
      c._preview = await plainOf(c.lastMessage, false, c.isGroup ? (c.participants || null) : c.name);
    }));
    if (i + BATCH < allChats.length) await yieldToBrowser();
  }
  renderCurrent();
}
// ── Channel subscriber bar (chat · MUTE · share) ──
const channelBar = document.getElementById("channel-bar");
const cbMuteLabel = document.getElementById("cb-mute-label");
function updateChannelBar() {
  if (cbMuteLabel) cbMuteLabel.textContent = current && current.muted ? "Unmute" : "Mute";
}
document.getElementById("cb-mute").addEventListener("click", async () => {
  await toggleMutePeer();
  updateChannelBar();
});
document.getElementById("cb-chat").addEventListener("click", () => openChannelOwnerDM());
// Subscriber → message the channel owner privately, shown with the channel's
// name + avatar (it's a normal E2E 1:1 to the owner under the hood).
function openChannelOwnerDM() {
  if (!current || !current.isChannel || !current.creator) { openProfile(); return; }
  const owner = current.creator;
  if (owner === (me.username || "").toLowerCase()) return; // owner: no self-DM
  selectChat({
    name: owner,
    displayName: current.name,   // show the channel name
    avatar: current.avatar,      // and the channel avatar
    isGroup: false,
    status: "accepted",
    _channelDM: true,            // drives the "Message channel owner…" placeholder
  });
}
document.getElementById("cb-share").addEventListener("click", async () => {
  if (!current || !current.inviteCode) { toast("No invite link for this channel"); return; }
  const link = inviteLinkFor(current.inviteCode);
  if (navigator.share) {
    try { await navigator.share({ title: current.name || "Channel", url: link }); return; } catch (_) {}
  }
  await copyText(link);
  toast("Link copied");
});

function updateComposerLock() {
  if (!current) return;
  // Channel owner → the composer carries the post-settings gear.
  composer.classList.toggle("owner-channel", isChannelOwner(current));
  syncChannelGear();
  chatViewEl.classList.toggle("comments-view", !!current._comments); // reveal the round back button
  if (attachBtn) attachBtn.style.display = ""; // restore (a comment thread may have hidden it)
  // Comment thread → ordinary composer; attachments only if the channel allows media.
  if (current._comments) {
    chatViewEl.classList.remove("preview-mode", "channel-ro");
    msgInput.disabled = false;
    sendBtn.disabled = false;
    msgInput.placeholder = "Comment";
    e2eBanner.classList.add("hidden");
    if (micBtn) micBtn.disabled = current.allowMedia === false;
    if (attachBtn) attachBtn.style.display = current.allowMedia === false ? "none" : "";
    return;
  }
  // Previewing a public space I haven't joined → giant Join bar, no composer.
  if (current._previewMode) {
    chatViewEl.classList.add("preview-mode");
    chatViewEl.classList.remove("channel-ro");
    updateJoinBar();
    return;
  }
  chatViewEl.classList.remove("preview-mode");
  // Channel where I'm NOT the owner → MUTE bar instead of a composer.
  if (current.isChannel && !isChannelOwner(current)) {
    chatViewEl.classList.add("channel-ro");
    updateChannelBar();
    return;
  }
  chatViewEl.classList.remove("channel-ro");
  // Muted in this group by a senior, moderator, admin or the owner.
  if (current.isGroup && me && (current.silenced || []).includes(me.username.toLowerCase())) {
    msgInput.disabled = true;
    sendBtn.disabled = true;
    if (micBtn) micBtn.disabled = true;
    msgInput.placeholder = "You’ve been muted in this group";
    e2eBanner.classList.add("hidden");
    return;
  }
  // Plaintext spaces (my channel / public group) post without E2E.
  if (isPlaintextChat(current)) {
    msgInput.disabled = false;
    sendBtn.disabled = false;
    msgInput.placeholder = current.isChannel ? "Post in the channel" : "Message";
    e2eBanner.classList.add("hidden");
    if (micBtn) micBtn.disabled = false;
    return;
  }
  // A bot reads what it's sent, so its chat is plaintext too. No attachments
  // or voice (a bot only reads text); the command menu takes the + button's place.
  if (isBotChat(current)) {
    msgInput.disabled = false;
    sendBtn.disabled = false;
    msgInput.placeholder = "Message";
    e2eBanner.classList.add("hidden");
    if (micBtn) micBtn.disabled = true;
    syncBotComposer();
    return;
  }
  // Both 1:1 and private-group sends are E2E — they need this browser trusted.
  if (E2E.ready) {
    msgInput.disabled = false;
    sendBtn.disabled = false;
    msgInput.placeholder = current._channelDM ? "Message channel owner…" : "Message";
    e2eBanner.classList.add("hidden");
  } else {
    msgInput.disabled = true;
    sendBtn.disabled = true;
    if (E2E.status === "pending") {
      msgInput.placeholder = "Approve this device on your phone…";
      e2eBanner.textContent =
        "🔒 Approve this browser on your phone (Settings → Devices) to send and read encrypted messages.";
    } else if (E2E.status === "error") {
      msgInput.placeholder = "Encryption unavailable";
      e2eBanner.textContent = "⚠️ End-to-end encryption couldn't start in this browser.";
    } else {
      msgInput.placeholder = "Setting up encryption…";
      e2eBanner.textContent = "Setting up end-to-end encryption…";
    }
    e2eBanner.classList.remove("hidden");
  }
  // Mic follows the send button's locked state.
  if (micBtn) micBtn.disabled = sendBtn.disabled;
}
function onE2EStatus(status) {
  updateComposerLock();
  updateDeviceGate(status);
  // If the Account/Devices settings sub-page is open, refresh it live.
  if (settingsRoute === "account") renderAccountPage();
  if (settingsRoute === "devices") renderDevicesPage();
  if (status === "trusted") {
    if (current) reDecryptAndRender();
    decryptPreviews();
  }
}

// ── Device gate: block the app until this browser is approved, or show a
// removed-device screen if a trusted device revoked it. ──────────────────
const deviceGate = document.getElementById("device-gate");
const DG_ICON = {
  phone: sfIcon("devices"),
  revoked: sfIcon("shield"),
};
function updateDeviceGate(status) {
  const dgIcon = document.getElementById("dg-icon");
  const dgTitle = document.getElementById("dg-title");
  const dgText = document.getElementById("dg-text");
  const dgSpinner = document.getElementById("dg-spinner");
  const dgBtn = document.getElementById("dg-signout");
  if (status === "pending") {
    dgIcon.innerHTML = DG_ICON.phone;
    dgTitle.textContent = "Approve this device";
    dgText.innerHTML =
      "A new sign-in to <b>@" + escapeHtml(me.username) + "</b> is waiting.<br>" +
      "Open Alline on your phone → <b>Settings → Devices</b> and approve this browser to continue.";
    dgSpinner.classList.remove("hidden");
    dgBtn.textContent = "Cancel & sign out";
    deviceGate.classList.remove("hidden", "revoked");
    deviceGate.classList.add("pending");
  } else if (status === "revoked") {
    const info = E2E.revokeInfo || {};
    dgIcon.innerHTML = DG_ICON.revoked;
    dgTitle.textContent = "This device was removed";
    let main = "This browser was signed out" + (info.revokedBy ? " by <b>" + escapeHtml(info.revokedBy) + "</b>" : "") + ".";
    const meta = [];
    if (info.revokedLocation) meta.push(escapeHtml(info.revokedLocation));
    if (info.revokedAt) meta.push(new Date(info.revokedAt).toLocaleString());
    dgText.innerHTML = main + (meta.length ? "<br><span class='dg-meta'>" + meta.join(" · ") + "</span>" : "");
    dgSpinner.classList.add("hidden");
    dgBtn.textContent = "Back to login";
    deviceGate.classList.remove("hidden", "pending");
    deviceGate.classList.add("revoked");
  } else {
    // trusted / generating / init / error → no gate.
    deviceGate.classList.add("hidden");
    deviceGate.classList.remove("pending", "revoked");
  }
}
function escapeHtml(s) {
  return String(s || "").replace(/[&<>"']/g, (c) =>
    ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
}
document.getElementById("dg-signout").addEventListener("click", () => API.logout());

// ── Banned screen ───────────────────────────────────────
// Shown full-screen when the server reports an active ban (on socket connect or
// on a blocked send). Mirrors the device-gate. `b` = {type,reason,until,appealable}.
function showBanned(b) {
  b = b || {};
  const title = {
    ban: "You've been banned",
    strict: "You've been permanently banned",
    delete: "Account scheduled for deletion",
  }[b.type] || "Access restricted";
  document.getElementById("bg-title").textContent = title;
  document.getElementById("bg-text").textContent = b.reason
    ? "Reason: " + b.reason
    : "Your access to Alline Chat has been restricted by an administrator.";
  let until = "";
  if (b.type === "strict") until = "This ban is permanent.";
  else if (b.type === "delete") until = b.until ? "Your account will be deleted on " + new Date(b.until).toLocaleString() + "." : "";
  else until = b.until ? "In effect until " + new Date(b.until).toLocaleString() + "." : "This ban is permanent.";
  document.getElementById("bg-until").textContent = until;
  document.getElementById("bg-appeal").textContent = b.appealable
    ? "You can appeal this decision below."
    : "This decision cannot be appealed.";
  // Reset + toggle the appeal affordance based on whether the ban is appealable.
  const alreadyDone = bannedAppealSent;
  document.getElementById("bg-appeal-btn").classList.toggle("hidden", !b.appealable || alreadyDone);
  document.getElementById("bg-appeal-form").classList.add("hidden");
  document.getElementById("bg-appeal-done").classList.toggle("hidden", !alreadyDone);
  document.getElementById("banned-gate").classList.remove("hidden");
  try { if (socket) socket.disconnect(); } catch (_) {}
}
// ── Appeal from the banned screen (no session — posts username to /appeal) ──
let bannedAppealSent = false;
document.getElementById("bg-appeal-btn").addEventListener("click", () => {
  document.getElementById("bg-appeal-btn").classList.add("hidden");
  document.getElementById("bg-appeal-form").classList.remove("hidden");
  document.getElementById("bg-appeal-text").focus();
});
document.getElementById("bg-appeal-send").addEventListener("click", async () => {
  const text = document.getElementById("bg-appeal-text").value.trim();
  if (!text) { document.getElementById("bg-appeal-text").focus(); return; }
  const u = (API.user() && API.user().username) || (typeof me !== "undefined" && me && me.username) || "";
  const btn = document.getElementById("bg-appeal-send");
  btn.disabled = true; btn.textContent = "Sending…";
  try {
    await API.post("/appeal", { username: u, message: text });
    bannedAppealSent = true;
    document.getElementById("bg-appeal-form").classList.add("hidden");
    document.getElementById("bg-appeal-done").classList.remove("hidden");
  } catch (e) {
    btn.disabled = false; btn.textContent = "Submit appeal";
    toast((e && e.message) || "Couldn't send appeal");
  }
});
function showMuted(m) {
  m = m || {};
  toast("You've been muted" + (m.reason ? ": " + m.reason : "") +
    (m.until ? " (until " + new Date(m.until).toLocaleString() + ")" : ""));
}
document.getElementById("bg-signout").addEventListener("click", () => API.logout());

// ── Support inbox (Contact support / My requests) ───────────────────────────
// A small overlay that reuses the /support + /support/mine endpoints. Feeds the
// "Alline Advice" staff inbox and shows staff replies back to the user.
const SUPPORT_CATEGORIES = ["Question", "Account", "Problem", "Bug", "Feature", "Billing", "Other"];
let supportEls = null, supportView = "list", supportThreadId = null;

function supportAgo(iso) {
  try {
    const d = new Date(iso), s = (Date.now() - d.getTime()) / 1000;
    if (s < 60) return "now";
    if (s < 3600) return Math.floor(s / 60) + "m";
    if (s < 86400) return Math.floor(s / 3600) + "h";
    if (s < 604800) return Math.floor(s / 86400) + "d";
    return d.toLocaleDateString();
  } catch (_) { return ""; }
}
function buildSupportOverlay() {
  if (supportEls) return supportEls;
  const overlay = el("div", "support-overlay");
  overlay.id = "support-overlay";
  const modal = el("div", "support-modal");
  const head = el("div", "support-head");
  const back = el("button", "sh-back hidden"); back.type = "button"; back.innerHTML = "&#8249;";
  const title = el("div", "sh-title"); title.textContent = "Support";
  const x = el("button", "sh-x"); x.type = "button"; x.innerHTML = "&times;";
  head.appendChild(back); head.appendChild(title); head.appendChild(x);
  const body = el("div", "support-body");
  const foot = el("div", "support-foot");
  modal.appendChild(head); modal.appendChild(body); modal.appendChild(foot);
  overlay.appendChild(modal);
  document.body.appendChild(overlay);
  overlay.addEventListener("click", (e) => { if (e.target === overlay) closeSupport(); });
  x.addEventListener("click", closeSupport);
  back.addEventListener("click", () => openSupportList());
  supportEls = { overlay, modal, head, back, title, x, body, foot };
  return supportEls;
}
function closeSupport() {
  if (!supportEls) return;
  supportEls.overlay.classList.remove("show");
  setTimeout(() => { if (supportEls) supportEls.overlay.remove(); supportEls = null; }, 180);
}
function openSupport(preset) {
  buildSupportOverlay();
  requestAnimationFrame(() => supportEls.overlay.classList.add("show"));
  if (preset && preset.compose) openSupportCompose(preset);
  else openSupportList();
}
// List of the user's own requests.
async function openSupportList() {
  supportView = "list"; supportThreadId = null;
  const E = supportEls; E.back.classList.add("hidden");
  E.title.textContent = "Support";
  E.body.innerHTML = '<div class="su-empty">Loading…</div>';
  E.foot.innerHTML = "";
  const newBtn = el("button", "su-btn"); newBtn.textContent = "New request";
  newBtn.addEventListener("click", () => openSupportCompose(null));
  E.foot.appendChild(newBtn);
  let threads = [];
  try { const r = await API.get("/support/mine"); threads = r.threads || []; } catch (_) {}
  if (!threads.length) { E.body.innerHTML = '<div class="su-empty">No requests yet.<br>Tap “New request” to contact support.</div>'; return; }
  E.body.innerHTML = "";
  threads.forEach((t) => {
    const last = (t.messages || [])[t.messages.length - 1] || {};
    const card = el("div", "su-thread");
    const top = el("div", "su-t-top");
    const subj = el("div", "su-t-subject"); subj.textContent = t.subject || "(no subject)";
    const pill = el("span", "su-tpill " + (t.status || "open")); pill.textContent = t.status || "open";
    const time = el("span", "su-t-time"); time.textContent = supportAgo(t.updatedAt);
    top.appendChild(subj); top.appendChild(pill); top.appendChild(time);
    const prev = el("div", "su-t-preview");
    prev.textContent = (last.from === "staff" ? "Support: " : "") + (last.text || "");
    card.appendChild(top); card.appendChild(prev);
    card.addEventListener("click", () => openSupportThread(t));
    E.body.appendChild(card);
  });
}
// Compose a new request. preset = { category, subject, title, type } | null.
function openSupportCompose(preset) {
  buildSupportOverlay();
  requestAnimationFrame(() => supportEls.overlay.classList.add("show"));
  supportView = "compose";
  const E = supportEls; E.back.classList.remove("hidden");
  E.title.textContent = (preset && preset.title) || "New request";
  E.body.innerHTML = "";
  const catField = el("label", "su-field");
  catField.innerHTML = '<div class="su-label">Category</div>';
  const sel = el("select", "su-select");
  SUPPORT_CATEGORIES.forEach((c) => { const o = el("option"); o.value = c; o.textContent = c; sel.appendChild(o); });
  if (preset && preset.category) sel.value = preset.category;
  catField.appendChild(sel);
  const subjField = el("label", "su-field");
  subjField.innerHTML = '<div class="su-label">Subject</div>';
  const subj = el("input", "su-input"); subj.type = "text"; subj.placeholder = "Short summary";
  if (preset && preset.subject) subj.value = preset.subject;
  subjField.appendChild(subj);
  const msgField = el("label", "su-field");
  msgField.innerHTML = '<div class="su-label">Message</div>';
  const msg = el("textarea", "su-textarea"); msg.placeholder = "Describe your issue or question…";
  msgField.appendChild(msg);
  E.body.appendChild(catField); E.body.appendChild(subjField); E.body.appendChild(msgField);
  E.foot.innerHTML = "";
  const send = el("button", "su-btn"); send.textContent = "Send request";
  send.addEventListener("click", async () => {
    const message = msg.value.trim();
    if (!message) { msg.focus(); return; }
    send.disabled = true; send.textContent = "Sending…";
    try {
      await API.postAuth("/support", { category: sel.value, subject: subj.value.trim(), message });
      toast("Request sent — we'll reply here.");
      openSupportList();
    } catch (e) { send.disabled = false; send.textContent = "Send request"; toast((e && e.message) || "Couldn't send"); }
  });
  E.foot.appendChild(send);
  setTimeout(() => msg.focus(), 50);
}
// Conversation view for one request.
async function openSupportThread(t) {
  supportView = "thread"; supportThreadId = t.id;
  const E = supportEls; E.back.classList.remove("hidden");
  E.title.textContent = t.subject || "Request";
  E.body.innerHTML = '<div class="su-conv" id="su-conv"></div>';
  renderSupportConv(t);
  E.foot.innerHTML = "";
  const wrap = el("div", "su-field"); wrap.style.margin = "0";
  const reply = el("textarea", "su-textarea"); reply.placeholder = "Write a reply…"; reply.rows = 2; reply.style.minHeight = "0";
  const send = el("button", "su-btn"); send.textContent = "Send"; send.style.marginTop = "10px";
  send.addEventListener("click", async () => {
    const message = reply.value.trim(); if (!message) return;
    send.disabled = true;
    try {
      const r = await API.postAuth("/support/" + encodeURIComponent(t.id) + "/reply", { message });
      reply.value = ""; renderSupportConv(r.thread);
    } catch (e) { toast((e && e.message) || "Couldn't send"); }
    send.disabled = false;
  });
  wrap.appendChild(reply); wrap.appendChild(send);
  E.foot.appendChild(wrap);
}
function renderSupportConv(t) {
  const conv = document.getElementById("su-conv"); if (!conv) return;
  conv.innerHTML = "";
  (t.messages || []).forEach((m) => {
    const b = el("div", "su-bubble " + (m.from === "staff" ? "them" : "me"));
    b.textContent = m.text;
    const meta = el("span", "su-b-meta");
    meta.textContent = (m.from === "staff" ? "Support" : "You") + " · " + (function () { try { return new Date(m.at).toLocaleString(); } catch (_) { return ""; } })();
    b.appendChild(meta);
    conv.appendChild(b);
  });
  const body = supportEls && supportEls.body; if (body) body.scrollTop = body.scrollHeight;
}

// Resolve a peer's real profile-picture URL (or null) for the call UI.
async function resolveAvatar(username) {
  const lc = (username || "").toLowerCase();
  const known = allChats.find((c) => !c.isGroup && (c.name || "").toLowerCase() === lc);
  if (known && known.avatar) return avatarUrlAbs(known.avatar);
  try {
    const r = await API.get("/search?username=" + encodeURIComponent(username));
    if (r && r.user && r.user.avatar) return avatarUrlAbs(r.user.avatar);
  } catch (_) {}
  return null;
}

// Fetch the peer's authoritative name and avatar for the chat-detail header, so
// neither depends on a stale chat row, or on one opened from search, which knows
// only a username. Keyed purely on the peer username.
async function refreshHeaderAvatar(chat) {
  try {
    const r = await API.get("/search?username=" + encodeURIComponent(chat.name));
    if (!current || !sameChat(current, chat) || !r || !r.user) return;
    chat.avatar = r.user.avatar || null; // keep sidebar in sync too
    const shown = chat.displayName || chat.name;
    if (r.user.name) chat.displayName = r.user.name;
    if (cvTitle.textContent === shown) cvTitle.textContent = chat.displayName || chat.name;
    const node = avatarNode({ name: chat.name, avatar: chat.avatar });
    node.id = "cv-avatar";
    cvAvatar.replaceWith(node);
    cvAvatar = node;
    // The profile may already be open: it drew from the row as it was.
    if (profilePanel.classList.contains("open") && !chat.isGroup) {
      ppName.textContent = chat.displayName || chat.name;
      ppAvatar.innerHTML = "";
      ppAvatar.appendChild(avatarNode(chat, "avatar pp-av"));
    }
  } catch (_) {}
}

// ── presence (online / last seen) ───────────────────────
async function loadPresence(peer) {
  try {
    const p = await API.get("/presence?username=" + encodeURIComponent(peer));
    applyPresence(peer, !!p.online, p.status);
  } catch (_) {}
}
function applyPresence(username, online, status) {
  if (!current || current.isGroup) return;
  if ((current.name || "").toLowerCase() !== (username || "").toLowerCase()) return;
  const look = status && statusLook(status);
  cvStatus.textContent = look ? "" : online ? "online" : "last seen recently";
  if (look) {
    cvStatus.innerHTML = statusGlyph(look);
    cvStatus.appendChild(statusText(look));
  }
  cvStatus.classList.toggle("online", online && !look);
}

// ── your status ─────────────────────────────────────────
const STATUS_ICONS = ["starFill", "heartFill", "boltFill", "sparkles", "faceSmiling", "houseFill",
  "phoneFill", "videoFill", "micFill", "headphones", "musicNote", "film", "cameraFill", "paintpaletteFill",
  "pencil", "wrench", "folderFill", "envelopeFill", "bubbleLeftFill", "megaphoneFill", "paperplaneFill",
  "location", "globe", "clock", "timer", "giftFill", "flag", "pinFill", "bookmarkFill", "handRaisedFill",
  "lockFill", "shieldFill", "eyeFill", "moonZzz", "nosign"];
const STATUS_BUILTIN = {
  online: { label: "Default", dot: true },
  offline: { label: "Offline", icon: "eyeSlash" },
  dnd: { label: "Do Not Disturb", icon: "minusCircleFill" },
  sleep: { label: "Sleep", icon: "moonFill" },
};
function statusColor(c) {
  return typeof c === "string" && /^#[0-9a-f]{6}$/i.test(c) ? c : "";
}
function statusLook(s) {
  if (s.kind === "custom") {
    return {
      label: String(s.text || ""),
      icon: STATUS_ICONS.includes(s.icon) ? s.icon : "",
      iconColor: statusColor(s.iconColor),
      textColor: statusColor(s.textColor),
    };
  }
  return STATUS_BUILTIN[s.kind] || STATUS_BUILTIN.online;
}
function statusGlyph(look) {
  if (look.dot) return '<span class="status-dot"></span>';
  if (!look.icon) return "";
  const svg = sfIcon(look.icon, { cls: "status-ic" });
  return look.iconColor ? svg.replace("<svg", '<svg style="color:' + look.iconColor + '"') : svg;
}
function statusText(look) {
  const t = el("span");
  t.textContent = look.label;
  if (look.textColor) t.style.color = look.textColor;
  return t;
}
function renderMeBox() {
  if (!me) return;
  const av = document.getElementById("me-av");
  av.innerHTML = "";
  av.appendChild(avatarNode({ name: me.username, avatar: me.avatar }, "avatar"));
  document.getElementById("me-name").textContent = me.name || me.username;
  const look = statusLook(me.status || { kind: "online" });
  const btn = document.getElementById("me-status");
  btn.innerHTML = statusGlyph(look);
  btn.appendChild(statusText(look));
}
async function saveStatus(status, statuses) {
  const before = { status: me.status, statuses: me.statuses };
  me.status = status;
  if (statuses) me.statuses = statuses;
  renderMeBox();
  try {
    await API.postAuth("/me/status", statuses ? { status, statuses } : { status });
  } catch (_) {
    me.status = before.status;
    me.statuses = before.statuses;
    renderMeBox();
    toast("Couldn't change your status");
  }
}
function closeStatusMenu() {
  const m = document.querySelector(".status-menu");
  if (m) m.remove();
  document.removeEventListener("mousedown", onStatusMenuOutside, true);
}
function onStatusMenuOutside(e) {
  if (!e.target.closest(".status-menu") && !e.target.closest("#me-status") && !e.target.closest("#me-switch")) closeStatusMenu();
}
function openStatusMenu() {
  if (document.querySelector(".status-menu")) return closeStatusMenu();
  const menu = el("div", "msg-menu status-menu");
  menu.setAttribute("role", "menu");
  const row = (status, cls) => {
    const look = statusLook(status);
    const b = el("button", "mm-item" + (cls ? " " + cls : ""));
    b.type = "button";
    b.innerHTML = statusGlyph(look);
    b.appendChild(statusText(look));
    b.addEventListener("click", () => { closeStatusMenu(); saveStatus(status); });
    menu.appendChild(b);
    return b;
  };
  ["online", "offline", "dnd", "sleep"].forEach((kind) => row({ kind }));
  (me.statuses || []).forEach((s, i) => {
    const b = row(s);
    const x = el("span", "status-del");
    x.setAttribute("role", "button");
    x.setAttribute("aria-label", "Remove " + s.text);
    x.innerHTML = sfIcon("xmark");
    x.addEventListener("click", (e) => {
      e.stopPropagation();
      closeStatusMenu();
      const list = me.statuses.filter((_, n) => n !== i);
      const gone = (me.status || {}).kind === "custom" && me.status.text === s.text;
      saveStatus(gone ? { kind: "online" } : me.status || { kind: "online" }, list);
    });
    b.appendChild(x);
  });
  if ((me.statuses || []).length < 12) {
    const add = el("button", "status-add");
    add.type = "button";
    add.innerHTML = sfIcon("plus") + "<span>Add</span>";
    add.addEventListener("click", () => { closeStatusMenu(); openStatusEditor(); });
    menu.appendChild(add);
  }
  document.body.appendChild(menu);
  const r = document.getElementById("me-status").getBoundingClientRect();
  menu.style.position = "fixed";
  menu.style.left = Math.max(8, r.left - 8) + "px";
  menu.style.top = Math.max(8, r.top - menu.offsetHeight - 8) + "px";
  document.addEventListener("mousedown", onStatusMenuOutside, true);
}
// One colour bubble: the label opens the system colour picker, and the circle
// beside it clears a chosen colour back to the theme's.
function statusColorBubble(label, onChange) {
  const bubble = el("div", "status-bubble");
  const open = el("label", "status-bubble-pick");
  const name = el("span");
  name.textContent = label;
  const input = el("input");
  input.type = "color";
  input.setAttribute("aria-label", label + " colour");
  open.append(name, input);
  const dot = el("button", "status-bubble-dot");
  dot.type = "button";
  dot.setAttribute("aria-label", "Clear " + label.toLowerCase() + " colour");
  dot.innerHTML = sfIcon("xmark");
  const paint = (c) => {
    dot.style.background = c || "";
    bubble.classList.toggle("set", !!c);
    dot.disabled = !c;
  };
  input.addEventListener("input", () => { paint(input.value); onChange(input.value); });
  dot.addEventListener("click", () => { paint(""); onChange(""); });
  paint("");
  bubble.appendChild(open);
  bubble.appendChild(dot);
  return bubble;
}
function openStatusEditor() {
  const overlay = el("div", "confirm-overlay");
  const modal = el("div", "confirm-modal status-editor");
  modal.setAttribute("role", "dialog");
  modal.setAttribute("aria-label", "New status");
  const h = el("div", "confirm-title");
  h.textContent = "New status";
  let icon = STATUS_ICONS[0], iconColor = "", textColor = "";

  // The pill people see at the top of a chat, and the place you type the status.
  const pill = el("div", "status-preview");
  const av = avatarNode({ name: me.username, avatar: me.avatar }, "avatar");
  const who = el("div", "status-preview-who");
  const name = el("div", "status-preview-name");
  name.textContent = me.name || me.username;
  const line = el("div", "status-preview-line");
  const iconBtn = el("button", "status-preview-icon");
  iconBtn.type = "button";
  iconBtn.setAttribute("aria-label", "Choose icon");
  iconBtn.setAttribute("aria-expanded", "false");
  const input = el("input", "status-input");
  input.type = "text";
  input.maxLength = 32;
  input.placeholder = "Your status";
  input.setAttribute("aria-label", "Status name");
  line.append(iconBtn, input);
  who.append(name, line);
  pill.append(av, who);
  const paintIcon = () => {
    iconBtn.innerHTML = statusGlyph({ icon, iconColor });
    input.style.color = textColor;
  };

  const grid = el("div", "status-icons hidden");
  STATUS_ICONS.forEach((n) => {
    const b = el("button", "status-icon" + (n === icon ? " on" : ""));
    b.type = "button";
    b.setAttribute("aria-label", n);
    b.innerHTML = sfIcon(n);
    b.addEventListener("click", () => {
      icon = n;
      grid.querySelectorAll(".on").forEach((x) => x.classList.remove("on"));
      b.classList.add("on");
      paintIcon();
      showGrid(false);
      input.focus();
    });
    grid.appendChild(b);
  });
  const showGrid = (on) => {
    grid.classList.toggle("hidden", !on);
    iconBtn.setAttribute("aria-expanded", String(on));
  };
  iconBtn.addEventListener("click", () => showGrid(grid.classList.contains("hidden")));

  const bubbles = el("div", "status-bubbles");
  bubbles.append(
    statusColorBubble("Icon", (c) => { iconColor = c; paintIcon(); }),
    statusColorBubble("Text", (c) => { textColor = c; paintIcon(); }),
  );
  paintIcon();

  const actions = el("div", "confirm-actions");
  const cancel = el("button", "confirm-btn confirm-cancel");
  cancel.textContent = "Cancel";
  const ok = el("button", "confirm-btn confirm-ok");
  ok.textContent = "Add";
  ok.disabled = true;
  actions.append(cancel, ok);
  modal.append(h, bubbles, pill, grid, actions);
  overlay.appendChild(modal);
  document.body.appendChild(overlay);
  requestAnimationFrame(() => overlay.classList.add("show"));
  const close = () => { overlay.classList.remove("show"); setTimeout(() => overlay.remove(), 180); };
  const submit = () => {
    const text = input.value.trim();
    if (!text) return;
    close();
    const status = { kind: "custom", text, icon };
    if (iconColor) status.iconColor = iconColor;
    if (textColor) status.textColor = textColor;
    saveStatus(status, (me.statuses || []).concat(status));
  };
  input.addEventListener("input", () => { ok.disabled = !input.value.trim(); });
  input.addEventListener("keydown", (e) => {
    if (e.key === "Enter") submit();
    else if (e.key === "Escape") close();
  });
  cancel.addEventListener("click", close);
  ok.addEventListener("click", submit);
  overlay.addEventListener("mousedown", (e) => { if (e.target === overlay) close(); });
  input.focus();
}
document.getElementById("me-status").addEventListener("click", openStatusMenu);

// ── switching accounts ──────────────────────────────────
async function switchAccount(username) {
  try {
    const r = await API.postAuth("/me/accounts/switch", { username });
    localStorage.removeItem(API.TOKEN_KEY); // a legacy Bearer token would outrank the new cookie
    API.setSession(null, r.user);
    location.replace("/");
  } catch (e) {
    toast(e.message || "Couldn't switch account");
  }
}
async function addAccount() {
  try {
    await API.postAuth("/me/accounts/remember", {});
    location.href = "/login?add=1";
  } catch (_) {
    toast("Couldn't add an account");
  }
}
async function openAccountMenu() {
  if (document.querySelector(".status-menu")) return closeStatusMenu();
  let data;
  try {
    data = await API.get("/me/accounts");
  } catch (_) {
    return toast("Couldn't load your accounts");
  }
  const menu = el("div", "msg-menu status-menu account-menu");
  menu.setAttribute("role", "menu");
  data.accounts.forEach((a) => {
    const b = el("button", "mm-item account-row");
    b.type = "button";
    b.appendChild(avatarNode({ name: a.username, avatar: a.avatar }, "avatar"));
    const t = el("span");
    t.textContent = a.name;
    b.appendChild(t);
    if (a.active) {
      b.setAttribute("aria-current", "true");
      b.insertAdjacentHTML("beforeend", sfIcon("checkmark", { cls: "account-check" }));
    }
    b.addEventListener("click", () => {
      closeStatusMenu();
      if (!a.active) switchAccount(a.username);
    });
    menu.appendChild(b);
  });
  if (data.accounts.length < data.limit) {
    const add = el("button", "status-add");
    add.type = "button";
    add.innerHTML = sfIcon("plus") + "<span>Add account</span>";
    add.addEventListener("click", addAccount);
    menu.appendChild(add);
  } else {
    const full = el("div", "account-full");
    full.textContent = data.limit > 3
      ? "You've reached the limit of " + data.limit + " accounts." +
        (data.limit < 100 ? " A bigger Alline Plus plan allows more." : "")
      : "You've reached the limit of 3 accounts. Alline Plus allows up to 100.";
    menu.appendChild(full);
  }
  document.body.appendChild(menu);
  const r = document.querySelector(".me-box").getBoundingClientRect();
  menu.style.position = "fixed";
  menu.style.left = Math.max(8, r.left) + "px";
  menu.style.top = Math.max(8, r.top - menu.offsetHeight - 8) + "px";
  document.addEventListener("mousedown", onStatusMenuOutside, true);
}
document.getElementById("me-switch").addEventListener("click", openAccountMenu);

async function refreshChats() {
  // The inbox draws installed Mini Apps too, and it cannot name them without
  // the catalog. Fetched once, then served from memory.
  if (!miniAppCatalog) { try { await loadMiniAppCatalog(); } catch (e) {} }
  // Re-asked every refresh, not cached: the whole point of a debug build is that
  // it changes, and the extension pushes a new one on every save.
  try { await loadDebugMiniApp(); } catch (e) {}
  try {
    const chats = await API.get(`/chats?username=${encodeURIComponent(me.username)}`);
    allChats = Array.isArray(chats) ? chats : [];
    learnNames();
    // Feed the badge registry from the call every client already makes, so ✦
    // is right everywhere without an extra round-trip. Isolated: a decoration
    // must never be able to stop the inbox rendering.
    try {
      allChats.forEach((c) => { if (!c.isGroup) notePlusBadge(c.name, c.plus); });
    } catch (_) {}
    renderCurrent();
    updateNavBadge();
    paneOpenChat();
  } catch (_) {}
}
var paneOpened = false; // var: refreshChats may run before this line is reached

// ── Join requests (groups that need approval) ──────────────────────────────
// Someone asking to join a group you own is filed on the server. They wait in
// the Requests folder (with message requests) — Approve / Decline — counted in
// its badge, with a toast when a new one arrives. `group_join_requests` keeps
// every device in step.
var joinReqs = new Map(); // groupId → [{ username, name, avatar, requestedAt }]
/** Groups whose join requests are mine to handle: owner, admins, moderators. */
function ownsGroup(c) {
  return !!(c && c.isGroup && me && ROLE_RANK[groupRole(c, me.username)] >= ROLE_RANK.moderator);
}
function joinReqList() {
  const out = [];
  joinReqs.forEach((list, groupId) => {
    const g = allChats.find((x) => x.id === groupId);
    list.forEach((r) => out.push(Object.assign({ groupId, groupName: g ? g.name : "your group" }, r)));
  });
  return out.sort((a, b) => String(b.requestedAt || "").localeCompare(String(a.requestedAt || "")));
}
function joinReqCount() { let n = 0; joinReqs.forEach((l) => { n += l.length; }); return n; }
/** After the list changes: badges, and the folder if it is open. */
function joinReqsChanged() {
  updateReqBadge();
  updateNavBadge();
  if (folder === "requests") renderRequests();
}
function setJoinReqs(groupId, list, announce) {
  const prev = new Set((joinReqs.get(groupId) || []).map((r) => r.username));
  const clean = Array.isArray(list) ? list : [];
  if (clean.length) joinReqs.set(groupId, clean); else joinReqs.delete(groupId);
  if (announce) {
    const g = allChats.find((x) => x.id === groupId);
    clean.filter((r) => !prev.has(r.username)).forEach((r) =>
      toast((r.name || nameFor(r.username)) + " asked to join " + (g ? g.name : "your group")));
  }
}
async function loadJoinRequests() {
  if (PANE_MODE) return;
  const mine = allChats.filter(ownsGroup).slice(0, 30);
  await Promise.all(mine.map(async (c) => {
    try { setJoinReqs(c.id, await API.get("/groups/" + encodeURIComponent(c.id) + "/requests"), false); } catch (_) {}
  }));
  joinReqsChanged();
}
async function settleJoinRequest(groupId, username, approve) {
  try {
    const r = await API.postAuth("/groups/" + encodeURIComponent(groupId) + "/requests/" + (approve ? "approve" : "deny"), { username });
    setJoinReqs(groupId, r && r.requests, false);
    toast(approve ? nameFor(username) + " joined" : "Request declined");
    if (approve) refreshChats();
  } catch (e) {
    toast(e && e.message && e.message !== "Unauthorized" ? e.message : "Couldn't update the request");
  }
  joinReqsChanged();
}
/** In a multitasking pane: open the pane's chat once the chat list is known. */
function paneOpenChat() {
  if (!PANE_MODE || paneOpened) return;
  const c = allChats.find((x) => chatOrgKey(x) === PANE_CHAT);
  if (c) { paneOpened = true; selectChat(c); }
}
// For multitask.js: open a chat (by its organiser key) in the main pane.
// A pane asked for a call (see startCallHere): place it here, in the main window.
window.addEventListener("message", (e) => {
  if (PANE_MODE || e.origin !== location.origin || !e.data || e.data.type !== "alline-pane-call") return;
  const c = allChats.find((x) => chatOrgKey(x) === e.data.key);
  if (!c) return;
  const kind = e.data.kind === "video" ? "video" : "audio";
  if (c.isGroup) {
    if (c.isChannel || !window.GroupCall) return;
    GroupCall.start(c.id, c.name, c.avatar ? avatarUrlAbs(c.avatar) : groupAvatarFor(c.id), kind);
  } else Call.start(c.name, kind);
});
// ── People's names ─────────────────────────────────────────────────────────
// Everywhere a person is shown, their NAME — the handle (@username) only where
// it helps tell people apart. Filled from 1:1 chats (displayName), groups
// (participantNames), message requests (senderName) and profile lookups.
const nameCache = {};
function noteName(username, name) {
  const lc = String(username || "").toLowerCase();
  if (lc && name && name !== lc) nameCache[lc] = String(name);
}
function nameFor(username) {
  const lc = String(username || "").toLowerCase();
  if (!lc) return username || "";
  if (me && lc === String(me.username || "").toLowerCase() && me.name) return me.name;
  if (nameCache[lc]) return nameCache[lc];
  const c = allChats.find((x) => !x.isGroup && String(x.name || "").toLowerCase() === lc);
  return (c && c.displayName) || username;
}
// Shared with call.js, groupcall.js, watch.js and events.js.
window.AllineName = (u) => nameFor(u);
function learnNames() {
  allChats.forEach((c) => {
    if (!c.isGroup) noteName(c.name, c.displayName);
    else if (c.participantNames) Object.entries(c.participantNames).forEach(([u, n]) => noteName(u, n));
  });
  (requests || []).forEach((r) => noteName(r.sender, r.senderName));
}

// For multitask.js: the main pane's chat, and closing it.
window.AllineCurrentChat = function () {
  return current ? { key: chatOrgKey(current), name: current.displayName || current.name } : null;
};
window.AllineCloseChat = function () {
  current = null;
  chatViewEl.classList.add("hidden");
  emptyStateEl.classList.remove("hidden");
  homeEl.classList.remove("chat-open");
  document.querySelectorAll(".chat-row.active").forEach((r) => r.classList.remove("active"));
  document.dispatchEvent(new CustomEvent("alline:mainchat"));
};
window.AllineOpenChatKey = function (key) {
  const c = allChats.find((x) => chatOrgKey(x) === key);
  if (!c) return false;
  setView("chats");
  selectChat(c);
  return true;
};

// ── compose / send ──────────────────────────────────────
composer.addEventListener("submit", async (e) => {
  e.preventDefault();
  if (!current || !socket) return;
  // While recording, the send button finishes + sends the voice note.
  if (composer.classList.contains("recording")) { stopRecording(true); return; }
  let text = msgInput.value.trim();
  // Settings → Chat → Replace emoticons (e.g. ":)" → 🙂).
  if (text && getPref("chat::Replace emoticons", false)) text = replaceEmoticons(text);
  // The group's banned keywords (checked here: the server can't read E2E text).
  if (text && current.isGroup) {
    const hit = bannedKeywordHit(text, current.bannedKeywords);
    if (hit) { toast("\u201C" + hit + "\u201D isn't allowed in this group"); return; }
  }

  // ── Staged attachment → upload + send with the caption (input text) ──
  if (pendingAttach) {
    if (replyingTo && replyPrivately && current.isGroup) { toast("Private replies can only be text for now"); return; }
    if (!E2E.ready && !isPlaintextChat(current) && !current._comments) { toast("Encryption isn't ready yet"); return; }
    if (current._comments && current.allowMedia === false) { toast("Media isn't allowed in comments"); return; }
    if (current.isChannel && !isChannelOwner(current)) return; // read-only
    const a = pendingAttach;
    pendingAttach = null; // take ownership; clearStage would revoke the URLs we still need
    const reply = replyingTo;
    replyingTo = null;
    replyPrivately = false;
    showComposeContext();
    const caption = sanitizeCaption(text);
    attachStage.classList.add("hidden");
    attachStage.innerHTML = "";
    msgInput.value = "";
    msgInput.placeholder = "Message";
    toast("Uploading…");
    try {
      await uploadAndSendStaged(a, caption, reply);
    } catch (err) {
      console.error("upload failed", err);
      toast("Upload failed");
    } finally {
      if (a.previewUrl) URL.revokeObjectURL(a.previewUrl);
      if (a.skinUrl) URL.revokeObjectURL(a.skinUrl);
    }
    syncComposerMode();
    msgInput.focus();
    return;
  }

  if (!text) return;

  // ── EDIT an existing message ──
  if (editingMessage) {
    if (!E2E.ready && !isBotChat(current)) return;
    const target = editingMessage;
    editingMessage = null;
    msgInput.value = "";
    showComposeContext();
    try {
      const payloadText = isBotChat(current) ? text : current.isGroup
        ? await E2E.encryptForGroup(current.participants, text)
        : await E2E.encryptFor(current.name, text);
      socket.emit("edit_message", { messageId: target.id, text: payloadText });
    } catch (err) {
      console.error("edit failed", err);
      toast("Couldn't edit");
    }
    syncComposerMode();
    msgInput.focus();
    return;
  }

  const reply = replyingTo;
  // Who a private reply is for (a group member), or null.
  const privateTo = reply && replyPrivately && current.isGroup && !current.isChannel
    ? String(reply.sender || "").toLowerCase() : null;

  // ── COMMENT on a channel post (full-page discussion thread) ──
  if (current._comments) {
    msgInput.value = "";
    replyingTo = null;
    showComposeContext();
    syncComposerMode();
    emitComment(text);
    msgInput.focus();
    return;
  }

  // ── PLAINTEXT space (channel / public group) — server-stored, no E2E ──
  if (isPlaintextChat(current)) {
    if (!canPostIn(current)) return; // read-only channel for non-owners
    const snippet = reply ? (reply._plain || "").slice(0, 200) : null;
    msgInput.value = "";
    replyingTo = null;
    replyPrivately = false;
    showComposeContext();
    syncComposerMode();
    try {
      const payload = { chatId: current.id, text };
      if (reply) {
        payload.replyToId = reply.id;
        payload.replyToSender = reply.sender;
        payload.replyToText = snippet;
        if (privateTo) payload.privateTo = privateTo;
      }
      socket.emit("send_message", payload);
    } catch (err) {
      console.error("post failed", err);
      msgInput.value = text;
      replyingTo = reply;
      showComposeContext();
      syncComposerMode();
    }
    msgInput.focus();
    return;
  }

  // ── BOT — plaintext 1:1 (the bot has to read it) ──
  if (isBotChat(current)) {
    msgInput.value = "";
    replyingTo = null;
    showComposeContext();
    syncComposerMode();
    const extra = {};
    if (reply) { extra.replyToId = reply.id; extra.replyToSender = reply.sender; extra.replyToText = (reply._plain || "").slice(0, 200); }
    sendToBot(current.name, text, extra);
    msgInput.focus();
    return;
  }

  if (!E2E.ready) return; // composer is locked until the device is trusted

  // ── GROUP send — E2E, wrapped for every member's devices ──
  if (current.isGroup) {
    const snippet = reply ? (reply._plain || "").slice(0, 200) : null;
    msgInput.value = "";
    replyingTo = null;
    replyPrivately = false;
    showComposeContext();
    syncComposerMode();
    // A private reply is encrypted for its two people only: the server never
    // delivers it to anyone else, and nobody else could open it anyway.
    const audience = privateTo ? [me.username, privateTo] : current.participants;
    try {
      const cipher = await E2E.encryptForGroup(audience, text);
      const payload = { chatId: current.id, text: cipher };
      if (reply) {
        payload.replyToId = reply.id;
        payload.replyToSender = reply.sender;
        payload.replyToText = await E2E.encryptForGroup(audience, snippet);
        if (privateTo) payload.privateTo = privateTo;
      }
      socket.emit("send_message", payload);
    } catch (err) {
      console.error("group encrypt failed", err);
      msgInput.value = text;
      replyingTo = reply;
      replyPrivately = !!privateTo;
      showComposeContext();
      syncComposerMode();
    }
    msgInput.focus();
    return;
  }
  msgInput.value = "";
  replyingTo = null;
  showComposeContext();
  try {
    // Encrypt to the peer's + our own trusted devices ([E2E2]). The server
    // echoes `new_message` back, so the bubble appears via onNewMessage.
    const cipher = await E2E.encryptFor(current.name, text);
    const payload = { recipient: current.name, text: cipher };
    if (reply) {
      payload.replyToId = reply.id;
      payload.replyToSender = reply.sender;
      // The quote travels encrypted too (matches the apps' encryptForSend).
      payload.replyToText = await E2E.encryptFor(current.name, (reply._plain || "").slice(0, 200));
    }
    socket.emit("send_message", payload);
  } catch (err) {
    console.error("encrypt failed", err);
    msgInput.value = text; // restore the draft so it isn't lost
    replyingTo = reply; // restore reply context too
    showComposeContext();
    // NO_DEVICE_KEYS means the recipient has never finished setting up a
    // device, so there is nothing to encrypt to. Say that plainly instead of a
    // generic failure — the old code sent it in the clear and said nothing.
    const code = String(err && err.message);
    toast(code === "NO_DEVICE_KEYS"
      ? current.name + " hasn't set up a device yet — can't send securely"
      : code === "KT_MISMATCH"
        ? "Not sent: " + current.name + "'s devices don't match Alline's public key log"
        : code === "E2E3_UNAVAILABLE"
          ? "Not sent: this browser's encryption is still starting — try again in a moment"
          : "Couldn't send");
  }
  syncComposerMode();
  msgInput.focus();
});

// ── attachments (+ photos / files) ──────────────────────
// Android's attachment menu (FileAttach.kt AttachmentMenu): each option is a
// coloured tile, the same GlassIconTile the settings rows use, with these
// symbols and colours.
const ATTACH_ICON = {
  photo: { svg: sfIcon("photoFill"), color: "#34C759" },
  doc: { svg: sfIcon("docFill"), color: "#007AFF" },
  poll: { svg: sfIcon("chartBar"), color: "#AF52DE" },
  location: { svg: sfIcon("mappinAndEllipse"), color: "#30B0C7" },
  contact: { svg: sfIcon("personFill"), color: "#FF9500" },
  event: { svg: sfIcon("clock"), color: "#FF9F0A" },
};

/**
 * Share where you are.
 *
 * The pin is captured, named, and sent down sendTextPayload — the same pipe as
 * text and media — so it is E2E encrypted, forwards, replies and deletes like
 * everything else, with no server change. Exactly what ShareAttachments.kt does
 * on Android.
 */
async function shareMyLocation() {
  let pos;
  try {
    toast("Getting your location…");
    pos = await Shares.currentPosition();
  } catch (e) {
    // Permission, unavailable and timeout are different problems with
    // different fixes, so currentPosition already distinguishes them.
    toast(e.message || "Couldn't get your location");
    return;
  }
  // Naming the place is a nicety, not a requirement: a slow or failing
  // geocoder must not hold up the send.
  let label = "";
  try { label = await Shares.describe(pos.lat, pos.lon); } catch (_) {}
  await sendTextPayload(Shares.encodeLocation(pos.lat, pos.lon, label));
}

/**
 * Share a contact.
 *
 * Android reads the phone's address book. A browser cannot: the Contact Picker
 * API is Chrome-on-Android only and absent everywhere else, so the portable
 * source is the contacts Alline already knows about — the people you have
 * chats with. The native picker is used when it exists, because picking from
 * the real address book is what someone expects, and the in-app list is the
 * fallback rather than the other way round.
 */
async function shareContact() {
  const supported = navigator.contacts && typeof navigator.contacts.select === "function";
  if (supported) {
    try {
      const picked = await navigator.contacts.select(["name", "tel"], { multiple: false });
      if (picked && picked.length) {
        const c = picked[0];
        const name = (c.name && c.name[0]) || "";
        const phone = (c.tel && c.tel[0]) || "";
        if (name || phone) {
          await sendTextPayload(Shares.encodeContact(name, phone, ""));
          return;
        }
      }
      return; // picker opened and the user cancelled — not a failure
    } catch (_) {
      // Fall through: some browsers advertise it and then refuse.
    }
  }
  openAllineContactPicker();
}

/** Pick from the people already in your Alline chats. */
function openAllineContactPicker() {
  const people = (allChats || [])
    .filter((c) => !c.isGroup && !c.isChannel && c.name)
    .map((c) => ({ name: c.displayName || c.name, username: c.name }))
    .sort((a, b) => a.name.localeCompare(b.name));

  const modal = el("div", "confirm-modal ctp-modal");
  const head = el("div", "ctp-head");
  head.textContent = "Share a contact";
  modal.appendChild(head);

  if (!people.length) {
    const empty = el("div", "ctp-empty");
    empty.textContent = "You have no contacts to share yet.";
    modal.appendChild(empty);
  } else {
    const list = el("div", "ctp-list");
    for (const person of people) {
      const row = el("button", "ctp-row");
      row.type = "button";
      const av = el("span", "ctp-av");
      av.textContent = person.name.charAt(0).toUpperCase();
      av.style.background = letterBackground(person.name);
      av.classList.add("avatar-letter");
      const col = el("span", "ctp-col");
      const nm = el("span", "ctp-name");
      nm.textContent = person.name;
      const un = el("span", "ctp-un");
      un.textContent = "@" + person.username;
      col.appendChild(nm);
      col.appendChild(un);
      row.appendChild(av);
      row.appendChild(col);
      row.addEventListener("click", async () => {
        dismiss();
        // No phone number: Alline never had one for them, and inventing a
        // blank field would render a card with an empty Call button.
        await sendTextPayload(Shares.encodeContact(person.name, "", person.username));
      });
      list.appendChild(row);
    }
    modal.appendChild(list);
  }

  const close = el("button", "btn ctp-close");
  close.type = "button";
  close.textContent = "Cancel";
  modal.appendChild(close);

  const overlay = el("div", "confirm-overlay");
  overlay.appendChild(modal);
  document.body.appendChild(overlay);
  // .confirm-overlay is opacity:0 until .show lands on the next frame.
  requestAnimationFrame(() => overlay.classList.add("show"));
  function dismiss() {
    overlay.classList.remove("show");
    setTimeout(() => overlay.remove(), 200);
  }
  close.addEventListener("click", dismiss);
  overlay.addEventListener("click", (e) => { if (e.target === overlay) dismiss(); });
}

let attachMenuEl = null;
function closeAttachMenu() {
  if (attachMenuEl) {
    attachMenuEl.remove();
    attachMenuEl = null;
  }
  document.removeEventListener("pointerdown", onAttachOutside, true);
}
function onAttachOutside(e) {
  if (attachMenuEl && !attachMenuEl.contains(e.target) && !attachBtn.contains(e.target)) {
    closeAttachMenu();
  }
}
function openAttachMenu() {
  if (attachMenuEl) {
    closeAttachMenu();
    return;
  }
  if (!current) return;
  const menu = el("div", "msg-menu attach-menu");
  const items = [
    { label: "Photo or Video", icon: ATTACH_ICON.photo, fn: () => fileMediaInput.click() },
    { label: "Document", icon: ATTACH_ICON.doc, fn: () => fileAnyInput.click() },
    { label: "Location", icon: ATTACH_ICON.location, fn: shareMyLocation },
    { label: "Contact", icon: ATTACH_ICON.contact, fn: shareContact },
  ];
  // Polls live in plaintext spaces (channels / public groups) the server can tally.
  if (isPlaintextChat(current) && canPostIn(current)) {
    items.push({ label: "Poll", icon: ATTACH_ICON.poll, fn: openPollComposer });
  }
  // Events belong to groups — in a 1:1 there is nobody to invite.
  if (window.AllineEvents && AllineEvents.canCreate(current)) {
    const chatId = current.id;
    items.push({ label: "Event", icon: ATTACH_ICON.event, fn: () => AllineEvents.openEditor(chatId) });
  }
  items.forEach((it) => {
    const row = el("button", "mm-item attach-mi");
    row.type = "button";
    const ic = el("span", "set-tile attach-tile");
    ic.style.setProperty("--tile", it.icon.color);
    ic.innerHTML = it.icon.svg;
    const lb = el("span", "mm-label");
    lb.textContent = it.label;
    row.appendChild(ic);
    row.appendChild(lb);
    row.addEventListener("click", () => {
      closeAttachMenu();
      it.fn();
    });
    menu.appendChild(row);
  });
  menu.style.visibility = "hidden";
  document.body.appendChild(menu);
  attachMenuEl = menu;
  const r = attachBtn.getBoundingClientRect();
  const mw = menu.offsetWidth;
  const mh = menu.offsetHeight;
  let left = r.left;
  let top = r.top - mh - 10; // above the button
  if (top < 8) top = r.bottom + 10;
  if (left + mw > window.innerWidth - 8) left = window.innerWidth - mw - 8;
  menu.style.left = Math.max(8, left) + "px";
  menu.style.top = top + "px";
  menu.style.transformOrigin = "bottom left";
  menu.style.visibility = "visible";
  document.addEventListener("pointerdown", onAttachOutside, true);
}
attachBtn.addEventListener("click", openAttachMenu);

// Photos/videos stage a preview above the composer; documents open a config
// modal first. Nothing uploads until the user hits Send/Enter.
fileMediaInput.addEventListener("change", () => {
  const f = fileMediaInput.files && fileMediaInput.files[0];
  fileMediaInput.value = "";
  if (f) stageMedia(f);
});
fileAnyInput.addEventListener("change", () => {
  const f = fileAnyInput.files && fileAnyInput.files[0];
  fileAnyInput.value = "";
  if (f) openDocModal(f);
});

// ── staged attachment (above the input) ─────────────────
function clearStage() {
  if (pendingAttach) {
    if (pendingAttach.previewUrl) URL.revokeObjectURL(pendingAttach.previewUrl);
    if (pendingAttach.skinUrl) URL.revokeObjectURL(pendingAttach.skinUrl);
  }
  pendingAttach = null;
  attachStage.classList.add("hidden");
  attachStage.innerHTML = "";
  if (current) msgInput.placeholder = "Message";
  syncComposerMode();
}

function stageMedia(file) {
  if (!current) return;
  const kind = classifyFile(file) === "video" ? "video" : "image";
  const cap = kind === "video" ? 100 * 1024 * 1024 : 8 * 1024 * 1024;
  if (file.size > cap) { toast("File is too large"); return; }
  // An attachment takes over the composer: an edit is dropped, but a reply
  // stays and goes out with it (the two pills share the row).
  editingMessage = null;
  showComposeContext();
  clearStage();
  pendingAttach = { kind, file, previewUrl: URL.createObjectURL(file) };
  showStage();
  msgInput.placeholder = "Add a caption…";
  msgInput.focus();
}

function showStage() {
  const a = pendingAttach;
  if (!a) return;
  attachStage.innerHTML = "";

  const thumb = el("div", "as-thumb");
  if (a.kind === "image") {
    const img = el("img");
    img.src = a.previewUrl;
    thumb.appendChild(img);
    thumb.addEventListener("click", () => openLightbox("image", a.previewUrl));
  } else if (a.kind === "video") {
    const v = el("video");
    v.src = a.previewUrl;
    v.muted = true;
    thumb.appendChild(v);
    thumb.addEventListener("click", () => openLightbox("video", a.previewUrl));
  } else if (a.skinUrl) {
    const img = el("img");
    img.src = a.skinUrl;
    thumb.appendChild(img);
  } else {
    const ic = el("span", "as-file-ic");
    ic.innerHTML = FILE_GLYPH;
    thumb.appendChild(ic);
  }
  attachStage.appendChild(thumb);

  const info = el("div", "as-info");
  const t = el("div", "as-title");
  t.textContent = a.kind === "file" ? a.name : a.kind === "video" ? "Video" : "Photo";
  const s = el("div", "as-sub");
  s.textContent = a.kind === "file" ? formatBytes(a.size) : "Tap to enlarge · add a caption below";
  info.appendChild(t);
  info.appendChild(s);
  attachStage.appendChild(info);

  const close = el("button", "as-close");
  close.type = "button";
  close.setAttribute("aria-label", "Remove");
  close.innerHTML =
    sfIcon("close");
  close.addEventListener("click", clearStage);
  attachStage.appendChild(close);

  attachStage.classList.remove("hidden");
  syncComposerMode();
}

// ── document compose modal ──────────────────────────────
function openDocModal(file) {
  if (!current) return;
  if (file.size > 100 * 1024 * 1024) { toast("File is too large"); return; }
  if (docState && docState.skinUrl) URL.revokeObjectURL(docState.skinUrl);
  docState = { file, skinFile: null, skinUrl: null };
  document.getElementById("doc-name").value = file.name;
  document.getElementById("doc-caption").value = "";
  setDocSkin(null);
  docOverlay.classList.remove("hidden");
  setTimeout(() => document.getElementById("doc-name").focus(), 60);
}
function setDocSkin(file) {
  const img = document.getElementById("doc-skin-img");
  const ph = document.getElementById("doc-skin-ph");
  if (docState && docState.skinUrl) {
    URL.revokeObjectURL(docState.skinUrl);
    docState.skinUrl = null;
    docState.skinFile = null;
  }
  if (file && docState) {
    const url = URL.createObjectURL(file);
    docState.skinFile = file;
    docState.skinUrl = url;
    img.src = url;
    img.classList.remove("hidden");
    ph.classList.add("hidden");
  } else {
    img.src = "";
    img.classList.add("hidden");
    ph.classList.remove("hidden");
    const ext = docState ? (docState.file.name.split(".").pop() || "FILE").toUpperCase().slice(0, 6) : "";
    document.getElementById("doc-ext").textContent = ext;
  }
}
function cancelDoc() {
  if (docState && docState.skinUrl) URL.revokeObjectURL(docState.skinUrl);
  docState = null;
  docOverlay.classList.add("hidden");
}
function attachDoc() {
  if (!docState) return;
  const name = document.getElementById("doc-name").value.trim() || docState.file.name;
  const caption = document.getElementById("doc-caption").value;
  editingMessage = null; // a reply stays and is sent with the file
  showComposeContext();
  clearStage();
  pendingAttach = {
    kind: "file",
    file: docState.file,
    name,
    size: docState.file.size,
    skinFile: docState.skinFile,
    skinUrl: docState.skinUrl, // ownership transferred to the staged chip
  };
  docState = null; // don't revoke — pendingAttach owns skinUrl now
  docOverlay.classList.add("hidden");
  showStage();
  msgInput.value = caption; // input = caption source on Send
  msgInput.placeholder = "Add a caption…";
  syncComposerMode();
  msgInput.focus();
}
document.getElementById("doc-skin-btn").addEventListener("click", () => docSkinInput.click());
docSkinInput.addEventListener("change", () => {
  const f = docSkinInput.files && docSkinInput.files[0];
  docSkinInput.value = "";
  if (f) setDocSkin(f);
});
document.getElementById("doc-cancel").addEventListener("click", cancelDoc);
document.getElementById("doc-attach").addEventListener("click", attachDoc);
docOverlay.addEventListener("click", (e) => { if (e.target === docOverlay) cancelDoc(); });

// ── Media viewer (media-viewer.js) ──────────────────────
// Settings → Media Controlling, as the viewer's video takes it.
function viewerOptions(extraMenu) {
  return {
    video: {
      muted: getPref("media::Start videos muted", true) !== false,
      pip: getPref("media::Picture-in-picture", true) !== false,
      loopShort: !!getPref("media::Loop short videos", false),
    },
    openMenu: openCtxMenu,
    menu: (it) => [
      { label: "Save", icon: sfIcon("squareAndArrowDown"), fn: () => saveMedia(it.url) },
      ...(extraMenu ? extraMenu(it) : []),
    ],
  };
}
function saveMedia(url) {
  const a = document.createElement("a");
  a.href = url;
  a.download = "";
  a.rel = "noopener";
  document.body.appendChild(a);
  a.click();
  a.remove();
}
// One photo or video on its own (an attachment preview, a post, a profile).
function openLightbox(kind, url, poster) {
  if (!window.MediaViewer) return;
  window.MediaViewer.open([{ kind: kind === "video" ? "video" : "image", url, poster: poster || "" }], 0, viewerOptions());
}
// Every photo and video in the open chat, oldest first, as the viewer's items.
function chatMediaItems() {
  const out = [];
  currentMsgs.forEach((m) => {
    if (!m || m.isDeleted || !m._raw || !m.id) return;
    const raw = m._raw;
    const isImg = raw.startsWith("[IMAGE]"), isVid = raw.startsWith("[VIDEO]");
    if (!isImg && !isVid) return;
    const p = raw.slice(7).split("|");
    const mine = isMine(m);
    const when = m.timestamp ? new Date(m.timestamp) : null;
    out.push({
      kind: isImg ? "image" : "video",
      url: mediaUrlAbs(p[0]),
      poster: isVid && p[1] ? mediaUrlAbs(p[1]) : "",
      caption: ((isImg ? p[2] : p[3]) || "").trim(),
      msgId: m.id,
      who: {
        name: mine ? "You" : nameFor(m.sender),
        avatar: () => userAvatarNode(m.sender || "", "mview-av"),
        time: when && !isNaN(when) ? dayLabel(when.getTime()) + " at " + fmtClock(m.timestamp) : "",
      },
    });
  });
  return out;
}
// Open the chat's media at message `msgId`; anything not in the chat list opens on its own.
function openChatMedia(msgId, kind, url, poster) {
  if (!window.MediaViewer) return;
  const items = chatMediaItems();
  const at = items.findIndex((it) => it.msgId === msgId);
  if (at < 0) { openLightbox(kind, url, poster); return; }
  window.MediaViewer.open(items, at, viewerOptions((it) => [
    { label: "Show in chat", icon: sfIcon("bubbleLeft"), fn: () => { window.MediaViewer.close(); showMessageInChat(it.msgId); } },
  ]));
}
// From a bubble: its row says which message it is.
function openMediaFrom(node, kind, url, poster) {
  const row = node.closest && node.closest(".msg-row[data-id]");
  if (row && current) openChatMedia(row.dataset.id, kind, url, poster);
  else openLightbox(kind, url, poster);
}
function showMessageInChat(id) {
  const row = messagesEl.querySelector('.msg-row[data-id="' + id + '"]');
  if (!row) return;
  row.scrollIntoView({ block: "center", behavior: document.body.classList.contains("reduce-motion") ? "auto" : "smooth" });
  row.classList.remove("msg-found");
  void row.offsetWidth;
  row.classList.add("msg-found");
  setTimeout(() => row.classList.remove("msg-found"), 1600);
}

function sanitizeCaption(t) {
  return (t || "").replace(/[\r\n|]+/g, " ").trim().slice(0, 500);
}

// The /upload/image and /upload/video endpoints only parse the body when the
// Content-Type matches (express.raw type image/* / video/*). Some picked files
// have a missing or odd MIME type, so we derive a matching one from the
// extension — otherwise the server sees an empty body and rejects the upload.
function extOf(name) {
  return (name || "").split(".").pop().toLowerCase();
}
const IMG_EXT = ["jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp"];
const VID_EXT = ["mp4", "mov", "webm", "m4v", "3gp", "mkv", "avi"];
function classifyFile(file) {
  const t = (file.type || "").toLowerCase();
  if (t.startsWith("image/")) return "image";
  if (t.startsWith("video/")) return "video";
  const e = extOf(file.name);
  if (IMG_EXT.includes(e)) return "image";
  if (VID_EXT.includes(e)) return "video";
  return "file";
}
function imageContentType(file) {
  const t = (file.type || "").toLowerCase();
  if (t.startsWith("image/")) return t;
  const e = extOf(file.name);
  if (e === "png") return "image/png";
  if (e === "webp") return "image/webp";
  if (e === "gif") return "image/gif";
  if (e === "heic" || e === "heif") return "image/heic";
  return "image/jpeg";
}
function videoContentType(file) {
  const t = (file.type || "").toLowerCase();
  if (t.startsWith("video/")) return t;
  const e = extOf(file.name);
  if (e === "webm") return "video/webm";
  if (e === "mov") return "video/quicktime";
  return "video/mp4";
}

// Upload a staged attachment + send the apps' payload (E2E for 1:1).
// Chat → HD photo upload. Off (default) → cap the long edge to keep uploads
// light; on → send the original bytes. GIFs are never re-encoded (they'd lose
// animation). Returns the original file when it's already small enough.
async function maybeDownscaleImage(file) {
  if (getPref("chat::HD photo upload", false) === true) return file;
  if (!file || (file.type || "").toLowerCase() === "image/gif") return file;
  const MAX = 1600;
  try {
    const bmp = await createImageBitmap(file);
    const long = Math.max(bmp.width, bmp.height);
    if (long <= MAX) { if (bmp.close) bmp.close(); return file; }
    const scale = MAX / long;
    const w = Math.round(bmp.width * scale), h = Math.round(bmp.height * scale);
    const canvas = document.createElement("canvas");
    canvas.width = w; canvas.height = h;
    canvas.getContext("2d").drawImage(bmp, 0, 0, w, h);
    if (bmp.close) bmp.close();
    const blob = await new Promise((res) => canvas.toBlob(res, "image/jpeg", 0.85));
    return blob || file;
  } catch (_) { return file; }
}
async function uploadAndSendStaged(a, caption, reply) {
  let payload;
  if (a.kind === "image") {
    const upFile = await maybeDownscaleImage(a.file);
    const ct = upFile.type && upFile.type.startsWith("image/") ? upFile.type : imageContentType(a.file);
    // Plus: parallel chunked upload first; null means unavailable and we fall
    // through to the ordinary single-request path.
    const turbo = await turboUpload(upFile, "image", (ct.split("/")[1] || "jpg").replace("jpeg", "jpg"));
    const { url } = turbo ? { url: turbo } : await API.upload("/upload/image", upFile, ct);
    let dim = "";
    try { dim = await imageWxH(upFile); } catch (_) {}
    payload = `[IMAGE]${url}|${dim}|${caption}`;
  } else if (a.kind === "video") {
    const tv = await turboUpload(a.file, "video", (a.file.name.split(".").pop() || "mp4").toLowerCase());
    const { url } = tv ? { url: tv } : await API.upload("/upload/video", a.file, videoContentType(a.file));
    let thumbUrl = "";
    let dim = "";
    try {
      const t = await videoThumb(a.file);
      thumbUrl = t.url;
      dim = t.dim;
    } catch (_) {}
    payload = `[VIDEO]${url}|${thumbUrl}|${dim}|${caption}`;
  } else {
    const ext = extOf(a.file.name) || "bin";
    // Always octet-stream: /upload/file accepts */* and keys the extension off
    // ?ext=, but the server's global express.json() would otherwise swallow an
    // application/json (or other +json) body before express.raw can read it,
    // producing "Empty body". The real type is preserved via the extension.
    const tf = await turboUpload(a.file, "file", ext);
    const { url } = tf ? { url: tf }
      : await API.upload("/upload/file?ext=" + encodeURIComponent(ext), a.file, "application/octet-stream");
    let skinUrl = "";
    if (a.skinFile) {
      try {
        // Re-encode to JPEG so the stored skin is always a renderable image.
        const jpeg = await fileToJpegBlob(a.skinFile);
        const r = await API.upload("/upload/image", jpeg, "image/jpeg");
        if (r && typeof r.url === "string") skinUrl = r.url;
      } catch (e) {
        console.error("skin upload failed", e);
      }
    }
    payload = `[FILE]${url}|${a.name}|${a.size}|${skinUrl}|${caption}`;
  }
  await sendTextPayload(payload, reply);
}

/**
 * Send a ready payload (media, location, contact, voice…) the same way text
 * goes. `reply`, when given, quotes that message exactly as a text reply
 * does: id, sender and a snippet, the snippet encrypted wherever the message is.
 */
async function sendTextPayload(payload, reply) {
  if (!current || !socket) return;
  // Comment thread — media/text goes through add_comment (plaintext).
  if (current._comments) { emitComment(payload); return; }
  const snippet = reply ? (reply._plain || "").slice(0, 200) : null;
  const quote = (o, text) => { if (reply) { o.replyToId = reply.id; o.replyToSender = reply.sender; o.replyToText = text; } return o; };
  // Plaintext spaces (channels / public groups) — send the payload as-is.
  if (isPlaintextChat(current)) {
    socket.emit("send_message", quote({ chatId: current.id, text: payload }, snippet));
    return;
  }
  if (isBotChat(current)) { sendToBot(current.name, payload, quote({}, snippet)); return; }
  if (current.isGroup) {
    const cipher = await E2E.encryptForGroup(current.participants, payload);
    const q = reply ? await E2E.encryptForGroup(current.participants, snippet) : null;
    socket.emit("send_message", quote({ chatId: current.id, text: cipher }, q));
    return;
  }
  const cipher = await E2E.encryptFor(current.name, payload);
  const q = reply ? await E2E.encryptFor(current.name, snippet) : null;
  socket.emit("send_message", quote({ recipient: current.name, text: cipher }, q));
  // Sending implies we stopped typing; don't leave the peer's dots running.
  emitTypingState(false);
}

// ── composer mode: mic (empty) vs send (typing/attachment) ──
// Broadcast our own typing state, at most once per change.
let lastTypingSent = null;
let typingStopTimer = null;
function emitTypingState(active) {
  if (!socket || !current || current.isGroup) return;
  if (getPref("chat::Typing indicators", true) === false) return;
  clearTimeout(typingStopTimer);
  if (active) {
    // Re-arm a stop so the peer's indicator clears if we stop typing without
    // sending — otherwise it would sit there until their 6s safety net.
    typingStopTimer = setTimeout(() => emitTypingState(false), 3500);
  }
  if (lastTypingSent === active) return;
  lastTypingSent = active;
  socket.emit(active ? "typing" : "stop_typing", { recipient: current.name });
}

function syncComposerMode() {
  if (composer.classList.contains("recording")) return;
  const active = msgInput.value.trim().length > 0 || !!pendingAttach;
  composer.classList.toggle("typing", active);
  // Tell the peer. Throttled to one signal per state change rather than one
  // per keystroke, and suppressed entirely when the user has turned typing
  // indicators off (the setting is reciprocal — you don't broadcast either).
  emitTypingState(active);
  autoGrowComposer(); // grow/shrink the box to fit its content
  if (msgInput.value.trim()) scheduleAutocorrect();
  else hideAutocorrect();
  updateComposeLinkPreview(); // live link preview while typing
  syncChannelGear(); // fade the post-settings gear in/out with the input
}
// The channel-owner gear fades in once there's something to post.
const channelGearBtn = document.getElementById("channel-gear");
function syncChannelGear() {
  if (!channelGearBtn) return;
  const show = composer.classList.contains("owner-channel") &&
    msgInput.value.trim().length > 0;
  channelGearBtn.classList.toggle("show", show);
}
channelGearBtn && channelGearBtn.addEventListener("click", openChannelSettings);
msgInput.addEventListener("input", syncComposerMode);

// ── Live composer link preview (Chat → Link previews) ──
const composeLink = document.getElementById("compose-link");
let composeLinkUrl = null;
let composeLinkTimer = null;
function clearComposeLink() {
  composeLinkUrl = null;
  clearTimeout(composeLinkTimer);
  composeLink.innerHTML = "";
  composeLink.classList.add("hidden");
}
function updateComposeLinkPreview() {
  // Off via setting, or while staging an attachment / editing → no preview.
  if (!getPref("chat::Link previews", true) || pendingAttach || editingMessage) {
    if (composeLinkUrl) clearComposeLink();
    return;
  }
  const url = firstUrlIn(msgInput.value || "");
  if (!url) { if (composeLinkUrl) clearComposeLink(); return; }
  if (url === composeLinkUrl) return; // unchanged — leave the card as-is
  composeLinkUrl = url;
  clearTimeout(composeLinkTimer);
  composeLinkTimer = setTimeout(() => { if (composeLinkUrl === url) renderComposeLink(url); }, 300);
}
function renderComposeLink(url) {
  composeLink.innerHTML = "";
  const card = el("div", "cl-card");
  const thumb = el("div", "cl-thumb");
  const txt = el("div", "cl-text");
  const t = el("div", "cl-title");
  const h = el("div", "cl-host");
  const host = hostOf(url);
  t.textContent = host;
  h.textContent = host;
  txt.appendChild(t);
  txt.appendChild(h);
  card.appendChild(thumb);
  card.appendChild(txt);
  composeLink.appendChild(card);
  composeLink.classList.remove("hidden");
  fetchLinkPreview(url).then((d) => {
    if (composeLinkUrl !== url || !d) return;
    if (d.title) t.textContent = d.title;
    h.textContent = (d.siteName || host).toString();
    if (d.image) {
      thumb.style.backgroundImage = 'url("' + String(d.image).replace(/"/g, "%22") + '")';
      thumb.classList.add("has-img");
    }
  });
}
// Settings → Chat → "Enter is send": when off, Enter no longer submits
// (the user sends with the button); on (web default) it sends as before.
// Textarea Enter handling: with "Enter is send" on (web default), Enter sends
// and Shift+Enter makes a newline; with it off, Enter just adds a newline.
msgInput.addEventListener("keydown", (e) => {
  if (e.key === "Enter" && !e.shiftKey && getPref("chat::Enter is send", true)) {
    e.preventDefault();
    composer.requestSubmit();
  } else if (e.key === "Escape") {
    hideAutocorrect();
  }
});
// Re-check the word under the caret when it moves (clicks / arrow keys).
msgInput.addEventListener("keyup", (e) => {
  if (["ArrowLeft", "ArrowRight", "ArrowUp", "ArrowDown", "Home", "End"].includes(e.key)) scheduleAutocorrect();
});
msgInput.addEventListener("click", scheduleAutocorrect);
msgInput.addEventListener("focus", loadSpellchecker);
msgInput.addEventListener("blur", () => setTimeout(hideAutocorrect, 150)); // allow the bubble click first
// Autocorrect bubble: tap the word to apply, × to dismiss for this session.
document.getElementById("ac-word").addEventListener("click", applyAutocorrect);
document.getElementById("ac-close").addEventListener("click", () => {
  if (acTarget) acIgnore.add(acTarget.word.toLowerCase());
  hideAutocorrect();
  msgInput.focus();
});

// ── voice messages ──────────────────────────────────────
function pickAudioMime() {
  const cands = ["audio/webm;codecs=opus", "audio/webm", "audio/mp4", "audio/ogg;codecs=opus", "audio/ogg"];
  if (window.MediaRecorder && MediaRecorder.isTypeSupported) {
    for (const c of cands) if (MediaRecorder.isTypeSupported(c)) return c;
  }
  return "";
}
function mimeToExt(mime) {
  const m = (mime || "").toLowerCase();
  if (m.includes("webm")) return "webm";
  if (m.includes("mp4") || m.includes("m4a") || m.includes("aac")) return "m4a";
  if (m.includes("ogg")) return "ogg";
  return "webm";
}
const MAX_REC_MS = 60000; // voice messages cap at 1 minute
function updateRecTime() {
  const elapsed = Date.now() - recStartMs;
  const s = Math.floor(elapsed / 1000);
  recTimeEl.textContent = Math.floor(s / 60) + ":" + String(s % 60).padStart(2, "0");
  // Hit the cap → auto-stop and send. Guard on state so the interval can't
  // re-trigger between stop() and the async onstop.
  if (elapsed >= MAX_REC_MS && mediaRecorder && mediaRecorder.state === "recording") {
    toast("Voice message limit is 1 minute");
    stopRecording(true);
  }
}
async function startRecording() {
  if (!current || micBtn.disabled || composer.classList.contains("recording")) return;
  if (!E2E.ready) { toast("Encryption isn't ready yet"); return; }
  if (!window.MediaRecorder || !navigator.mediaDevices) { toast("Recording isn't supported here"); return; }
  try {
    recStream = await navigator.mediaDevices.getUserMedia({ audio: true });
  } catch (e) {
    toast("Microphone access denied");
    return;
  }
  // A voice note takes over the composer — drop any edit/reply context.
  editingMessage = null;
  replyingTo = null;
  showComposeContext();
  recMime = pickAudioMime();
  try {
    mediaRecorder = recMime ? new MediaRecorder(recStream, { mimeType: recMime }) : new MediaRecorder(recStream);
  } catch (e) {
    mediaRecorder = new MediaRecorder(recStream);
  }
  recMime = mediaRecorder.mimeType || recMime;
  recChunks = [];
  recSend = false;
  mediaRecorder.ondataavailable = (e) => { if (e.data && e.data.size) recChunks.push(e.data); };
  mediaRecorder.onstop = onRecStop;
  mediaRecorder.start();
  recStartMs = Date.now();
  composer.classList.add("recording");
  recTimerId = setInterval(updateRecTime, 200);
  updateRecTime();
}
function stopRecording(send) {
  recSend = !!send;
  if (mediaRecorder && mediaRecorder.state !== "inactive") {
    try { mediaRecorder.stop(); } catch (_) { onRecStop(); }
  } else {
    onRecStop();
  }
}
async function onRecStop() {
  if (recTimerId) { clearInterval(recTimerId); recTimerId = null; }
  composer.classList.remove("recording");
  syncComposerMode();
  const stream = recStream;
  recStream = null;
  if (stream) stream.getTracks().forEach((t) => t.stop());
  const durationMs = Date.now() - recStartMs;
  const chunks = recChunks;
  recChunks = [];
  const mime = recMime;
  mediaRecorder = null;
  if (!recSend) return; // cancelled
  if (!chunks.length || durationMs < 600) { toast("Recording too short"); return; }
  const raw = new Blob(chunks, { type: mime || "audio/webm" });
  toast("Sending voice message…");
  try {
    // Transcode the recording (webm/opus on Chrome) to WAV/PCM so it plays on
    // EVERY platform — iOS Safari can't decode webm/opus. Fall back to the raw
    // recording if the browser can't decode it for re-encoding.
    let blob = raw;
    let ext = "wav";
    let ct = "audio/wav";
    let waveform = "";
    try {
      ({ blob, waveform } = await blobToWav(raw));
    } catch (e2) {
      console.warn("voice transcode failed; sending raw", e2);
      blob = raw;
      ext = mimeToExt(raw.type || mime);
      ct = raw.type || "audio/webm";
    }
    const { url } = await API.upload("/upload/file?ext=" + encodeURIComponent(ext), blob, ct);
    await sendTextPayload(`[VOICE]${url}|${Math.round(durationMs)}` + (waveform ? `|${waveform}` : ""));
  } catch (e) {
    console.error("voice upload failed", e);
    toast("Couldn't send voice message");
  }
}

// Decode a recorded blob and re-encode it as 16 kHz mono 16-bit WAV — small and
// universally playable (no ffmpeg / no external library needed).
async function blobToWav(blob) {
  const AC = window.AudioContext || window.webkitAudioContext;
  const OAC = window.OfflineAudioContext || window.webkitOfflineAudioContext;
  if (!AC || !OAC) throw new Error("no Web Audio");
  const arrayBuf = await blob.arrayBuffer();
  const ctx = new AC();
  let decoded;
  try {
    decoded = await ctx.decodeAudioData(arrayBuf.slice(0));
  } finally {
    if (ctx.close) ctx.close();
  }
  const rate = 16000;
  const length = Math.max(1, Math.ceil(decoded.duration * rate));
  const off = new OAC(1, length, rate); // 1 channel → auto-downmix to mono
  const src = off.createBufferSource();
  src.buffer = decoded;
  src.connect(off.destination);
  src.start();
  const rendered = await off.startRendering();
  const pcm = rendered.getChannelData(0);
  return { blob: encodeWav(pcm, rate), waveform: waveformOf(pcm) };
}
// The bars a phone draws for a voice note, in the encoding Android writes:
// `count` levels of 0–9, each the peak of its slice, sqrt-scaled against the
// clip's own peak so quiet speech still has a shape.
function waveformOf(pcm, count = 40) {
  let peak = 0;
  for (let i = 0; i < pcm.length; i++) peak = Math.max(peak, Math.abs(pcm[i]));
  if (!pcm.length || peak <= 0) return "";
  const step = pcm.length / count;
  let out = "";
  for (let b = 0; b < count; b++) {
    const from = Math.floor(b * step);
    const to = Math.min(pcm.length, Math.max(from + 1, Math.floor((b + 1) * step)));
    let m = 0;
    for (let i = from; i < to; i++) m = Math.max(m, Math.abs(pcm[i]));
    out += Math.min(9, Math.floor(Math.sqrt(m / peak) * 9));
  }
  return out;
}
function encodeWav(pcm, sampleRate) {
  const n = pcm.length;
  const buf = new ArrayBuffer(44 + n * 2);
  const v = new DataView(buf);
  const str = (o, s) => { for (let i = 0; i < s.length; i++) v.setUint8(o + i, s.charCodeAt(i)); };
  str(0, "RIFF");
  v.setUint32(4, 36 + n * 2, true);
  str(8, "WAVE");
  str(12, "fmt ");
  v.setUint32(16, 16, true);
  v.setUint16(20, 1, true); // PCM
  v.setUint16(22, 1, true); // mono
  v.setUint32(24, sampleRate, true);
  v.setUint32(28, sampleRate * 2, true);
  v.setUint16(32, 2, true);
  v.setUint16(34, 16, true);
  str(36, "data");
  v.setUint32(40, n * 2, true);
  let o = 44;
  for (let i = 0; i < n; i++) {
    const s = Math.max(-1, Math.min(1, pcm[i]));
    v.setInt16(o, s < 0 ? s * 0x8000 : s * 0x7fff, true);
    o += 2;
  }
  return new Blob([buf], { type: "audio/wav" });
}
micBtn.addEventListener("click", startRecording);
cancelBtn.addEventListener("click", () => stopRecording(false));

function imageWxH(file) {
  return new Promise((resolve, reject) => {
    const img = new Image();
    const u = URL.createObjectURL(file);
    img.onload = () => {
      resolve(img.naturalWidth + "x" + img.naturalHeight);
      URL.revokeObjectURL(u);
    };
    img.onerror = () => {
      URL.revokeObjectURL(u);
      reject(new Error("dim"));
    };
    img.src = u;
  });
}

// Re-encode any (browser-decodable) image to a clean JPEG via canvas. Used for
// the document "skin" so the stored file is always a renderable image/jpeg —
// avoids extension/content-type mismatches (e.g. HEIC saved as .jpg) that left
// the thumbnail broken.
function fileToJpegBlob(file) {
  return new Promise((resolve, reject) => {
    const img = new Image();
    const u = URL.createObjectURL(file);
    img.onload = () => {
      try {
        const canvas = document.createElement("canvas");
        canvas.width = img.naturalWidth;
        canvas.height = img.naturalHeight;
        canvas.getContext("2d").drawImage(img, 0, 0);
        canvas.toBlob(
          (b) => {
            URL.revokeObjectURL(u);
            b ? resolve(b) : reject(new Error("encode"));
          },
          "image/jpeg",
          0.85
        );
      } catch (e) {
        URL.revokeObjectURL(u);
        reject(e);
      }
    };
    img.onerror = () => {
      URL.revokeObjectURL(u);
      reject(new Error("load"));
    };
    img.src = u;
  });
}

// Capture a poster frame from a video via canvas and upload it as the thumbnail,
// so the apps (which expect [VIDEO]url|thumbUrl|wxh) render a preview.
function videoThumb(file) {
  return new Promise((resolve, reject) => {
    const v = document.createElement("video");
    v.muted = true;
    v.playsInline = true;
    v.preload = "metadata";
    const u = URL.createObjectURL(file);
    let done = false;
    const fail = (e) => {
      if (done) return;
      done = true;
      URL.revokeObjectURL(u);
      reject(e || new Error("thumb"));
    };
    v.onloadeddata = () => {
      try {
        v.currentTime = Math.min(0.1, (v.duration || 1) / 2);
      } catch (_) {
        fail();
      }
    };
    v.onseeked = () => {
      if (done) return;
      try {
        const w = v.videoWidth;
        const h = v.videoHeight;
        const canvas = document.createElement("canvas");
        canvas.width = w;
        canvas.height = h;
        canvas.getContext("2d").drawImage(v, 0, 0, w, h);
        canvas.toBlob(
          async (blob) => {
            if (!blob) return fail();
            try {
              const { url } = await API.upload("/upload/image", blob, "image/jpeg");
              done = true;
              URL.revokeObjectURL(u);
              resolve({ url, dim: w + "x" + h });
            } catch (e) {
              fail(e);
            }
          },
          "image/jpeg",
          0.8
        );
      } catch (e) {
        fail(e);
      }
    };
    v.onerror = () => fail();
    v.src = u;
  });
}

// ── filters ─────────────────────────────────────────────
searchEl.addEventListener("input", () => {
  query = searchEl.value;
  renderCurrent();
});
filterEl.addEventListener("click", () => {
  groupsOnly = !groupsOnly;
  filterEl.classList.toggle("active", groupsOnly);
  filterEl.title = groupsOnly ? "Showing groups" : "Filter";
  renderCurrent();
});

// ── Contacts / Settings / You panels ───────────────────
let contactQuery = "";
const contactSearchEl = document.getElementById("contact-search");
contactSearchEl.addEventListener("input", () => {
  contactQuery = contactSearchEl.value;
  renderContacts();
});

// Unique 1:1 peers from the chat list.
function contactPeople() {
  const seen = new Set();
  const out = [];
  allChats.forEach((c) => {
    if (c.isGroup || !c.name) return;
    const k = c.name.toLowerCase();
    if (seen.has(k)) return;
    seen.add(k);
    out.push({ name: c.name, label: c.displayName || nameFor(c.name), avatar: c.avatar });
  });
  out.sort((a, b) => (a.label || a.name).toLowerCase().localeCompare((b.label || b.name).toLowerCase()));
  return out;
}
async function renderContacts() {
  const listEl = document.getElementById("contacts-list");
  const emptyC = document.getElementById("contacts-empty");
  const q = contactQuery.trim();
  let people = contactPeople();
  if (q) {
    const ql = q.toLowerCase();
    people = people.filter((p) => p.name.toLowerCase().includes(ql));
    // Not already a contact? Try an exact-username lookup to start a new chat.
    if (people.length === 0) {
      try {
        const r = await API.get("/search?username=" + encodeURIComponent(q));
        if (r && r.user && r.user.username && r.user.username.toLowerCase() !== me.username.toLowerCase()) {
          people = [{ name: r.user.username, avatar: r.user.avatar || null }];
        }
      } catch (_) {}
    }
  }
  listEl.innerHTML = "";
  if (people.length === 0) {
    emptyC.textContent = q ? "No people found." : "No contacts yet.";
    emptyC.classList.remove("hidden");
    return;
  }
  emptyC.classList.add("hidden");
  people.forEach((p) => listEl.appendChild(contactRow(p)));
}
function contactRow(p) {
  const row = el("div", "chat-row");
  row.appendChild(avatarNode({ name: p.label || p.name, avatar: p.avatar }));
  const main = el("div", "chat-main");
  const name = el("div", "chat-name");
  const t = el("span", "cn-text");
  t.textContent = p.label || nameFor(p.name);
  name.appendChild(t);
  main.appendChild(name);
  row.appendChild(main);
  row.addEventListener("click", () => openContactChat(p));
  row.addEventListener("contextmenu", (e) => {
    e.preventDefault();
    openContactMenu(p, e.clientX, e.clientY);
  });
  return row;
}
function contactChat(p) {
  return allChats.find((c) => !c.isGroup && (c.name || "").toLowerCase() === p.name.toLowerCase()) ||
    { name: p.name, avatar: p.avatar, isGroup: false, status: "accepted" };
}
async function openContactChat(p) {
  setView("chats");
  await selectChat(contactChat(p));
}

// ── Right-click menus (chat rows, contacts) ─────────────────────────────
let ctxMenuEl = null;
function closeCtxMenu() {
  if (!ctxMenuEl) return;
  ctxMenuEl.remove();
  ctxMenuEl = null;
  document.removeEventListener("pointerdown", onCtxOutside, true);
  document.removeEventListener("keydown", onCtxKey, true);
  document.removeEventListener("scroll", closeCtxMenu, true);
  window.removeEventListener("blur", closeCtxMenu);
}
function onCtxOutside(e) { if (ctxMenuEl && !ctxMenuEl.contains(e.target)) closeCtxMenu(); }
function onCtxKey(e) { if (e.key === "Escape") closeCtxMenu(); }
/** items: [{ label, icon (svg), fn, danger?, tint? }] */
function openCtxMenu(items, x, y) {
  closeCtxMenu();
  const menu = el("div", "msg-menu ctx-menu");
  menu.setAttribute("role", "menu");
  items.forEach((it) => {
    const row = el("button", "mm-item" + (it.danger ? " danger" : ""));
    row.type = "button";
    row.setAttribute("role", "menuitem");
    const ic = el("span", "mm-ic");
    ic.innerHTML = it.icon;
    if (it.tint) ic.style.setProperty("--mm-tint", it.tint);
    const lb = el("span", "mm-label");
    lb.textContent = it.label;
    row.appendChild(ic);
    row.appendChild(lb);
    if (it.submenu) {
      const chev = el("span", "mm-chev");
      chev.innerHTML = sfIcon("chevronRight");
      row.appendChild(chev);
      row.setAttribute("aria-haspopup", "menu");
      row.addEventListener("click", () => {
        menu.querySelectorAll(".ctx-sub").forEach((n) => n.remove());
        it.fn(row);
      });
    } else {
      row.addEventListener("click", () => { closeCtxMenu(); it.fn(); });
    }
    menu.appendChild(row);
  });
  menu.style.visibility = "hidden";
  document.body.appendChild(menu);
  ctxMenuEl = menu;
  const w = menu.offsetWidth, h = menu.offsetHeight;
  const left = Math.max(8, Math.min(x, window.innerWidth - w - 8));
  const top = Math.max(8, Math.min(y, window.innerHeight - h - 8));
  menu.style.left = left + "px";
  menu.style.top = top + "px";
  menu.style.transformOrigin = (x > left ? "right" : "left") + " " + (y > top ? "bottom" : "top");
  menu.style.visibility = "visible";
  menu.querySelector("button")?.focus({ preventScroll: true });
  document.addEventListener("pointerdown", onCtxOutside, true);
  document.addEventListener("keydown", onCtxKey, true);
  document.addEventListener("scroll", closeCtxMenu, true);
  window.addEventListener("blur", closeCtxMenu);
}

// Right-click on a chat: Android's chat menu (ChatPeek) — Archive, Edit,
// Favorite, Mute, Delete. Edit is for groups (their info page, as on Android);
// a 1:1 chat's Edit on Android is the phone's own address book, which the web
// does not have.
function openChatMenu(chat, x, y) {
  const archived = isArchived(chat), fav = isFavorite(chat);
  const items = [
    { label: archived ? "Unarchive" : "Archive", icon: sfIcon("archive"), fn: () => setChatFlag("archived", chat, !archived) },
  ];
  // Multitasking without dragging (multitask.js).
  const MT = window.AllineMT, mtKey = chatOrgKey(chat), mtName = chat.displayName || chat.name;
  if (MT && MT.enabled() && !MT.isOpen(mtKey)) {
    if (MT.canSplit()) items.push({ label: "Open in split view", icon: sfIcon("sidebarLeft"), fn: () => MT.split(mtKey, mtName) });
    if (MT.canFloat()) items.push({ label: "Open in floating window", icon: sfIcon("rectangleOnRectangle"), fn: () => MT.float(mtKey, mtName) });
  }
  if (chat.isGroup) {
    items.push({ label: "Edit", icon: sfIcon("squareAndPencil"), fn: async () => { setView("chats"); await selectChat(chat); openProfile(); } });
  }
  items.push({
    label: fav ? "Unfavorite" : "Favorite", icon: sfIcon(fav ? "starFill" : "star"),
    tint: fav ? "#FFB300" : null, fn: () => setChatFlag("favorites", chat, !fav),
  });
  if (chat.id) {
    items.push({
      label: chat.muted ? "Unmute" : "Mute", icon: sfIcon(chat.muted ? "bell" : "bellSlash"),
      fn: async () => {
        try {
          const r = await API.postAuth("/chats/mute", { chatId: chat.id, muted: !chat.muted });
          chat.muted = !!r.muted;
          updateNavBadge();
          renderCurrent();
          toast(chat.muted ? "Muted" : "Unmuted");
        } catch (_) { toast(chat.muted ? "Couldn't unmute" : "Couldn't mute"); }
      },
    });
    items.push({ label: "Delete", icon: sfIcon("trash"), danger: true, fn: () => deleteChatFromList(chat) });
  }
  openCtxMenu(items, x, y);
}
// Android's DeleteChatDialog: one switch — "Also delete for {name}" in a 1:1,
// "Leave Group" / "Leave Channel" in a group or channel — with the same words.
async function deleteChatFromList(chat) {
  const name = chat.displayName || chat.name;
  const isGroup = !!chat.isGroup;
  const kind = chat.isChannel ? "channel" : "group";
  const r = await confirmDialog({
    title: "Delete " + name + "?",
    body: isGroup
      ? "This conversation is removed from your device. You'll stay in the " + kind + "."
      : "Every message and piece of media will be wiped from your device.",
    check: isGroup
      ? { label: chat.isChannel ? "Leave Channel" : "Leave Group",
          bodyOn: "You'll leave the " + kind + " and stop receiving its messages. Your past messages stay with the other members." }
      : { label: "Also delete for " + name,
          bodyOn: "Every message and piece of media will be wiped from both sides and " + name + "'s account." },
    confirmLabel: "Delete", danger: true,
  });
  if (!r || !r.ok) return;
  try {
    if (isGroup && r.checked) {
      await API.postAuth("/groups/leave", { groupId: chat.id });
      allChats = allChats.filter((c) => !(c.isGroup && c.id === chat.id));
      if (current && sameChat(current, chat)) {
        current = null;
        chatViewEl.classList.add("hidden");
        emptyStateEl.classList.remove("hidden");
        homeEl.classList.remove("chat-open");
      }
      renderCurrent();
      toast(chat.isChannel ? "Left channel" : "Left group");
      return;
    }
    await API.postAuth("/chats/delete", { chatId: chat.id, alsoForPeer: !isGroup && r.checked });
    if (current && sameChat(current, chat)) { currentMsgs = []; renderMessages(); }
    toast(!isGroup && r.checked ? "Deleted for both of you" : "Chat deleted");
    refreshChats();
  } catch (_) { toast(isGroup && r.checked ? "Couldn't leave" : "Couldn't delete chat"); }
}

// Right-click on a contact: the actions Android offers for a contact that the
// web can actually do — message them, see their profile, watch their story when
// they have one. (Android's Edit / Favourite / Delete act on the phone's own
// address book, which the web does not have.)
function openContactMenu(p, x, y) {
  const chat = contactChat(p);
  const items = [
    { label: "Message", icon: sfIcon("bubbleLeftFill"), fn: () => openContactChat(p) },
    { label: "View profile", icon: sfIcon("personCropCircle"), fn: async () => { await openContactChat(p); openProfile(); } },
  ];
  if (chat.hasStory) items.push({ label: "View story", icon: sfIcon("playCircle"), fn: () => openStoryViewer(chat.name) });
  openCtxMenu(items, x, y);
}

function e2eStatusLabel() {
  if (E2E.ready) return "On";
  if (E2E.status === "pending") return "Approve on phone";
  if (E2E.status === "error") return "Unavailable";
  return "Setting up…";
}

// ── Mini Apps ──────────────────────────────────────────────────────────────
// The web client runs the SAME runtime as every other platform: the Mini App's
// code lives in a sandboxed iframe with no network and no same-origin access,
// and only ever emits a patch stream that the DOM renderer turns into Alline's
// own components. Nothing here parses or evaluates developer code.
const MA_INSTALLED_KEY = "miniapps::installed";
let miniAppCatalog = null;      // null = not fetched yet
let runningMiniApp = null;      // { entry, host, stop() }

function maInstalled() {
  const v = getPref(MA_INSTALLED_KEY, []);
  return Array.isArray(v) ? v : [];
}
function maIsInstalled(id) { return maInstalled().indexOf(id) >= 0; }
function maInstall(id) {
  if (maIsInstalled(id)) return;
  setPref(MA_INSTALLED_KEY, maInstalled().concat([id]));
}
function maUninstall(id) {
  setPref(MA_INSTALLED_KEY, maInstalled().filter(function (x) { return x !== id; }));
}
function maById(id) {
  return (miniAppCatalog || []).find(function (a) { return a.id === id; }) || null;
}

// ── Debug Mini App ─────────────────────────────────────────────────────────
// The build pushed from the VS Code extension. It never goes near the catalog:
// it carries its own manifest and bundle, is visible only to the account that
// pushed it, and is drawn with a Debug badge so it can't be mistaken for a
// published app sitting in the same list.
let debugMiniApp = null;   // { manifest, bundle, updatedAt } | null

function maDebugEntry() {
  if (!debugMiniApp || !debugMiniApp.manifest) return null;
  const m = debugMiniApp.manifest;
  return {
    id: "debug::" + (m.id || m.name || "app"),
    name: m.name || "Untitled Mini App",
    tagline: m.tagline || m.description || "Your local build",
    debug: true,
    manifest: m,
    bundle: debugMiniApp.bundle,
  };
}

async function loadDebugMiniApp() {
  try {
    const r = await API.get("/dev/v1/debug-app");
    debugMiniApp = r && r.app ? r.app : null;
  } catch (e) {
    debugMiniApp = null;   // not a developer, or offline — just no extra row
  }
  return debugMiniApp;
}

// Fetched Mini App assets, kept for the tab's lifetime. The browser cache
// already avoids the network on a second open, but it does NOT avoid the
// request, the revalidation or re-reading the body — and the SDK is the same
// 36KB for every app. Holding the text means the second open costs nothing.
const maAssets = new Map();

/**
 * The build stamp the page's own assets carry (`?v=<BUILD_ID>`), reused for Mini
 * App bundles.
 *
 * Without it these were fetched at a bare path and served from the browser's
 * 4-hour cache, so a rebuilt Mini App did not appear until the cache expired —
 * a deploy looked like it had done nothing. The page's scripts never had this
 * problem because the server stamps them; this borrows the same stamp.
 */
const MA_V = (function () {
  const tag = document.querySelector('script[src*="home.js"], link[href*="styles.css"]');
  const src = tag ? (tag.getAttribute("src") || tag.getAttribute("href") || "") : "";
  const m = /[?&]v=([^&]+)/.exec(src);
  return m ? m[1] : String(Date.now());
})();
function maUrl(path) { return path + (path.indexOf("?") < 0 ? "?v=" : "&v=") + MA_V; }

function maAsset(url, asJson) {
  let p = maAssets.get(url);
  if (!p) {
    p = fetch(maUrl(url), { credentials: "same-origin" })
      .then(function (r) {
        if (!r.ok) throw new Error(url + " → " + r.status);
        return asJson ? r.json() : r.text();
      })
      .catch(function (e) { maAssets.delete(url); throw e; });   // don't cache a failure
    maAssets.set(url, p);
  }
  return p;
}

/**
 * Warm the things a launch will need, while the user is still deciding.
 *
 * The SDK is shared by every Mini App, so it is always worth having. Installed
 * apps are the ones most likely to be opened next. Run at idle so this never
 * competes with the inbox for bandwidth on a cold start.
 */
function maPrefetch() {
  const go = function () {
    maAsset("/miniapps/alline-sdk.js").catch(function () {});
    maInstalled().forEach(function (id) {
      const a = maById(id);
      if (!a) return;
      maAsset("/miniapps/apps/" + a.slug + ".js").catch(function () {});
      maAsset("/miniapps/apps/" + a.slug + ".json", true).catch(function () {});
    });
  };
  if (typeof requestIdleCallback === "function") requestIdleCallback(go, { timeout: 3000 });
  else setTimeout(go, 1200);
}

async function loadMiniAppCatalog() {
  if (miniAppCatalog) return miniAppCatalog;
  try {
    const r = await fetch(maUrl("/miniapps/index.json"), { credentials: "same-origin" });
    const j = await r.json();
    miniAppCatalog = Array.isArray(j.apps) ? j.apps : [];
    maPrefetch();
  } catch (e) {
    miniAppCatalog = [];
  }
  return miniAppCatalog;
}

/**
 * Per-Mini-App pseudonymous user id.
 *
 * SHA-256 of "<appId>|<username>", first 16 bytes as hex — identical to
 * MiniAppScreen.scopedUserId() on Android, deliberately, so a Mini App sees the
 * same id for the same person on either client.
 *
 * Keyed on the USERNAME, not the account id: the account id must not be an
 * input anywhere a Mini App can reach, not even hashed, so that no future
 * change can turn this back into a leak.
 */
async function scopedUserId(appId, username) {
  const raw = String(appId) + "|" + String(username || "anon");
  const buf = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(raw));
  return Array.from(new Uint8Array(buf).slice(0, 16))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

/**
 * A Mini App's icon: the image its developer shipped (approved apps carry an
 * /miniapps/icons/… URL in the catalog), or its initial on Alline's tile when it
 * has none — or the image fails to load.
 */
function maIconNode(entry) {
  const box = el("div", "ma-icon");
  const letter = () => { box.classList.remove("has-img"); box.textContent = (entry.name || "?").trim().charAt(0).toUpperCase(); };
  const src = entry && typeof entry.icon === "string" ? entry.icon : "";
  if (/^(\/miniapps\/icons\/|https:\/\/|data:image\/)/.test(src)) {
    const img = document.createElement("img");
    img.alt = "";
    img.decoding = "async";
    img.onerror = () => { img.remove(); letter(); };
    img.src = src;
    box.classList.add("has-img");
    box.appendChild(img);
  } else {
    letter();
  }
  return box;
}

async function renderMiniApps() {
  const list = document.getElementById("ma-list");
  const head = document.getElementById("ma-head");
  if (!list) return;
  const apps = await loadMiniAppCatalog();
  list.innerHTML = "";
  if (!apps.length) {
    head.classList.add("hidden");
    list.classList.add("hidden");
    return;
  }
  head.classList.remove("hidden");
  list.classList.remove("hidden");
  apps.forEach(function (a) { list.appendChild(miniAppRow(a)); });
}

function miniAppRow(entry) {
  const row = el("div", "comm-row ma-row");
  row.appendChild(maIconNode(entry));
  const main = el("div", "comm-main");
  const nm = el("div", "comm-name");
  const nt = el("span", "cn-text");
  nt.textContent = entry.name;
  nm.appendChild(nt);
  const tag = el("span", "ma-tag");
  tag.textContent = "App";
  nm.appendChild(tag);
  main.appendChild(nm);
  const meta = el("div", "comm-meta");
  meta.textContent = entry.tagline
    ? entry.category + " · " + entry.tagline
    : entry.category;
  main.appendChild(meta);
  row.appendChild(main);

  const installed = maIsInstalled(entry.id);
  const btn = el("button", "comm-join" + (installed ? " joined" : ""));
  btn.type = "button";
  btn.textContent = installed ? "Open" : "Get";
  btn.addEventListener("click", function (e) {
    e.stopPropagation();
    if (maIsInstalled(entry.id)) { openMiniApp(entry); return; }
    maInstall(entry.id);
    maWarm(entry);
    btn.classList.add("joined");
    btn.textContent = "Open";
    renderCurrent();
    toast(entry.name + " added to your chats");
  });
  row.appendChild(btn);
  row.addEventListener("pointerenter", function () { maWarm(entry); }, { once: true });
  row.addEventListener("click", function () { openMiniAppDetail(entry); });
  return row;
}

/** Store page: what it is, what it will be allowed to do, then Get/Open. */
function openMiniAppDetail(entry) {
  const overlay = el("div", "confirm-overlay dev-overlay");
  const modal = el("div", "dev-modal mad-modal");

  const head = el("div", "mad-head");
  const icon = maIconNode(entry);
  icon.classList.add("big");
  head.appendChild(icon);
  const hmain = el("div", "mad-head-main");
  const nm = el("div", "mad-name");
  nm.textContent = entry.name;
  const sub = el("div", "mad-sub");
  sub.textContent = entry.category + " · v" + entry.version;
  hmain.appendChild(nm);
  hmain.appendChild(sub);
  head.appendChild(hmain);
  const get = el("button", "mad-get");
  get.type = "button";
  function syncGet() {
    get.textContent = maIsInstalled(entry.id) ? "Open" : "Get";
    get.classList.toggle("got", maIsInstalled(entry.id));
  }
  syncGet();
  get.addEventListener("click", function () {
    if (maIsInstalled(entry.id)) { close(); openMiniApp(entry); return; }
    maInstall(entry.id);
    syncGet();
    renderCurrent();
    renderMiniApps();
    toast(entry.name + " added to your chats");
  });
  head.appendChild(get);
  modal.appendChild(head);

  if (entry.description) {
    const d = el("div", "mad-desc");
    d.textContent = entry.description;
    modal.appendChild(d);
  }

  const permTitle = el("div", "mad-sec");
  permTitle.textContent = "PERMISSIONS";
  modal.appendChild(permTitle);
  const perms = el("div", "mad-perms");
  if (!entry.permissions.length) {
    const none = el("div", "mad-perm");
    none.textContent = "None. This Mini App asks for nothing.";
    perms.appendChild(none);
  } else {
    entry.permissions.forEach(function (p) {
      const row = el("div", "mad-perm");
      row.textContent = p;
      perms.appendChild(row);
    });
  }
  modal.appendChild(perms);

  const foot = el("div", "dev-foot");
  foot.textContent = "Reviewed by Alline Advice. Runs sandboxed, with no network of its own.";
  modal.appendChild(foot);

  const skip = el("button", "dev-skip");
  skip.type = "button";
  skip.textContent = "Close";
  modal.appendChild(skip);

  overlay.appendChild(modal);
  document.body.appendChild(overlay);
  requestAnimationFrame(function () { overlay.classList.add("show"); });
  let done = false;
  function close() {
    if (done) return;
    done = true;
    overlay.classList.remove("show");
    document.removeEventListener("keydown", onKey, true);
    setTimeout(function () { overlay.remove(); }, 200);
  }
  function onKey(e) { if (e.key === "Escape") { e.preventDefault(); close(); } }
  skip.addEventListener("click", close);
  overlay.addEventListener("mousedown", function (e) { if (e.target === overlay) close(); });
  document.addEventListener("keydown", onKey, true);
}

// ── Running a Mini App ─────────────────────────────────────────────────────
const MA_PERM_TEXT = {
  contacts: "see the names and usernames of people in your contacts",
  notifications: "send you notifications",
  storage: "store its own data (it cannot read Alline's)",
  media: "see photos and videos you pick for it",
  camera: "use your camera while you are using it",
  microphone: "record audio while you are using it",
  location: "see where you are while you are using it",
  chat: "work with chats you explicitly pick",
};
function maGrantKey(appId, perm) { return "miniapps::grant::" + appId + "::" + perm; }

// ── Media for Mini Apps (web) ──────────────────────────────────────────────
// The browser's own file picker, so a Mini App only ever receives what the
// user chose (the same rule as Android's system picker). Picked files stay in
// this tab as blob: URLs until Media.upload is called; the map below is the
// allow-list upload checks, so a Mini App cannot name any other blob.
const maPicked = new Map(); // blob url → { file, kind }

function maPickFiles(accept, multiple) {
  return new Promise(function (resolve) {
    const input = document.createElement("input");
    input.type = "file";
    input.accept = accept;
    input.multiple = !!multiple;
    input.style.display = "none";
    let settled = false;
    function finish(files) {
      if (settled) return;
      settled = true;
      window.removeEventListener("focus", onFocus);
      input.remove();
      resolve(files);
    }
    // Cancelling the dialog: "cancel" where supported; otherwise the window
    // regains focus with no files chosen.
    function onFocus() { setTimeout(function () { if (!input.files || !input.files.length) finish([]); }, 800); }
    input.addEventListener("change", function () { finish(Array.from(input.files || [])); });
    input.addEventListener("cancel", function () { finish([]); });
    document.body.appendChild(input);
    window.addEventListener("focus", onFocus);
    input.click();
  });
}

/** width, height, duration (s) — zeroes when the file will not describe itself. */
function maMediaInfo(url, kind) {
  return new Promise(function (resolve) {
    const fail = function () { resolve({ width: 0, height: 0, duration: 0 }); };
    const timer = setTimeout(fail, 5000);
    if (kind === "video") {
      const v = document.createElement("video");
      v.preload = "metadata";
      v.muted = true;
      v.onloadedmetadata = function () {
        clearTimeout(timer);
        resolve({ width: v.videoWidth || 0, height: v.videoHeight || 0, duration: isFinite(v.duration) ? Math.round(v.duration) : 0 });
      };
      v.onerror = function () { clearTimeout(timer); fail(); };
      v.src = url;
    } else {
      const img = new Image();
      img.onload = function () { clearTimeout(timer); resolve({ width: img.naturalWidth, height: img.naturalHeight, duration: 0 }); };
      img.onerror = function () { clearTimeout(timer); fail(); };
      img.src = url;
    }
  });
}

/** Alline's own URLs leave as absolute https, so they play on every client. */
function maAbsUrl(url) {
  return url && url.charAt(0) === "/" ? location.origin + url : url;
}

function maError(code, message) {
  const err = new Error(message);
  err.code = code;
  return err;
}

// ── Alline.Music ─────────────────────────────────────────────────────────────
// The Apple Music catalogue for Mini Apps: searched straight from this page
// (Apple's search API allows any origin), charts through our server (Apple's
// chart feed doesn't), previews played here. The Mini App's sandbox still has
// no network — it only ever receives plain song objects. Previews only; full
// playback would need the listener's own Apple Music account.
const maMusic = (function () {
  let audio = null;
  let settle = null;
  // Answers kept a while: charts change hourly, searches get repeated. Every
  // hit is a request not made, which is what keeps Apple from throttling us.
  const cache = new Map(); // key → { at, value }
  const cached = (key, ttl) => {
    const hit = cache.get(key);
    return hit && Date.now() - hit.at < ttl ? hit.value : null;
  };
  const keep = (key, value) => {
    cache.set(key, { at: Date.now(), value });
    if (cache.size > 60) cache.delete(cache.keys().next().value);
    return value;
  };
  // Retried once after a short pause when Apple throttles (403/429), has a
  // moment (5xx) or the connection drops.
  async function get(url) {
    for (let attempt = 0; attempt < 2; attempt++) {
      try {
        const res = await fetch(url);
        if (res.ok || (res.status < 500 && res.status !== 403 && res.status !== 429)) return res;
      } catch (_) { /* dropped: try once more */ }
      if (attempt === 0) await new Promise((r) => setTimeout(r, 700));
    }
    return null;
  }
  // The user's store: the region in their browser language, else the US store.
  function country() {
    const tag = (navigator.languages && navigator.languages[0]) || navigator.language || "en-US";
    const m = /[-_]([A-Za-z]{2})\b/.exec(tag);
    return m ? m[1].toLowerCase() : "us";
  }
  function song(r) {
    if (!r || !r.trackId) return null;
    return {
      id: String(r.trackId),
      title: String(r.trackName || ""),
      artist: String(r.artistName || ""),
      album: String(r.collectionName || ""),
      artwork: String(r.artworkUrl100 || "").replace(/\/\d+x\d+bb\./, "/600x600bb."),
      preview: /^https:\/\//.test(r.previewUrl || "") ? r.previewUrl : null,
      url: String(r.trackViewUrl || "").replace(/[?&]uo=\d+$/, ""),
      durationMs: Number(r.trackTimeMillis) || 0,
      year: String(r.releaseDate || "").slice(0, 4),
      explicit: r.trackExplicitness === "explicit",
    };
  }
  async function itunes(path, params) {
    const run = async (cc) => {
      const q = new URLSearchParams(Object.assign({}, params, { country: cc }));
      const res = await get("https://itunes.apple.com/" + path + "?" + q.toString());
      if (!res || !res.ok) throw maError("failed", "Apple Music didn't answer. Try again in a moment.");
      const j = await res.json();
      return (j.results || []).filter((r) => r.kind === "song").map(song).filter(Boolean);
    };
    const cc = country();
    let list = await run(cc);
    if (!list.length && cc !== "us") list = await run("us");
    return list;
  }
  const limit = (o, d) => Math.max(1, Math.min(50, Math.floor(Number(o && o.limit) || d)));
  // Only Apple's own audio and pages: a Mini App can't point these anywhere else.
  const previewOk = (u) => {
    try { const x = new URL(u); return x.protocol === "https:" && /\.(itunes\.apple|mzstatic)\.com$/.test(x.hostname); } catch (_) { return false; }
  };
  const pageOk = (u) => {
    try { const x = new URL(u); return x.protocol === "https:" && /(^|\.)(music|itunes)\.apple\.com$/.test(x.hostname); } catch (_) { return false; }
  };
  // ── The player: a queue of previews, and Alline's own mini player ──────
  let queue = [];
  let index = -1;
  let playing = false;
  const current = () => (index >= 0 ? queue[index] : null);

  /** Tell the running Mini App (Alline.on('music')) and repaint the mini player. */
  // Song cards in chats (songNode) follow the player through these.
  const watchers = new Set();
  function notify(extra) {
    const st = Object.assign({ song: current(), playing, index, count: queue.length }, extra || {});
    try { if (runningMiniApp && runningMiniApp.host) runningMiniApp.host.music(st); } catch (_) {}
    paintPill();
    watchers.forEach((fn) => { try { fn(); } catch (_) {} });
  }

  function startCurrent() {
    if (audio) { audio.pause(); audio.removeAttribute("src"); }
    const song = current();
    if (!song) return finish("ended");
    const a = new Audio(song.preview);
    audio = a;
    playing = true;
    notify();
    const advance = (why) => {
      if (audio !== a) return;
      if (index < queue.length - 1) { index++; startCurrent(); } else finish(why);
    };
    a.addEventListener("ended", () => advance("ended"));
    a.addEventListener("error", () => advance("stopped"));
    a.addEventListener("timeupdate", () => { if (audio === a) paintProgress(a); });
    a.play().catch(() => { if (audio === a) { playing = false; notify(); } });
  }

  /** Playback is over (or replaced): the Mini App's play() resolves with `why`. */
  function finish(why) {
    if (audio) { audio.pause(); audio.removeAttribute("src"); audio = null; }
    const had = queue.length > 0;
    queue = [];
    index = -1;
    playing = false;
    const s = settle;
    settle = null;
    notify();
    if (s) s(why);
    return had;
  }
  const stop = () => finish("stopped");

  // ── The mini player (web): cover, words, previous / play / next ────────
  let pill = null;
  const ico = (name) => (window.sfIcon ? window.sfIcon(name) : "");
  function placePill() {
    const stage = document.getElementById("ma-stage");
    if (!pill || !stage) return;
    const r = stage.getBoundingClientRect();
    const tabs = stage.querySelector(".am-footer-bar");
    pill.style.left = r.left + 12 + "px";
    pill.style.width = Math.max(0, r.width - 24) + "px";
    pill.style.bottom = (window.innerHeight - r.bottom) + (tabs ? tabs.offsetHeight + 28 : 14) + "px";
  }
  function buildPill() {
    const p = el("div", "ma-np");
    p.innerHTML =
      '<img class="ma-np-art" alt="">' +
      '<div class="ma-np-words"><div class="ma-np-title"></div><div class="ma-np-artist"></div></div>' +
      '<button type="button" class="ma-np-btn" data-act="prev" aria-label="Previous">' + ico("backward") + "</button>" +
      '<button type="button" class="ma-np-btn ma-np-play" data-act="toggle" aria-label="Pause"></button>' +
      '<button type="button" class="ma-np-btn" data-act="next" aria-label="Next">' + ico("forward") + "</button>" +
      '<div class="ma-np-bar"><div class="ma-np-fill"></div></div>';
    p.addEventListener("click", (e) => {
      const b = e.target.closest(".ma-np-btn");
      if (!b) { notify({ action: "open" }); return; }   // tapping the pill opens the song
      const act = b.dataset.act;
      if (act === "toggle") (playing ? api.pause() : api.resume());
      else if (act === "next") api.next();
      else if (act === "prev") api.previous();
    });
    window.addEventListener("resize", placePill);
    return p;
  }
  function paintPill() {
    // The pill belongs to a Mini App's screen; a song played from a card in a
    // chat is controlled from the card itself.
    const song = runningMiniApp ? current() : null;
    if (!song) {
      if (pill) { const p = pill; pill = null; p.classList.remove("show"); setTimeout(() => p.remove(), 260); }
      return;
    }
    if (!pill || !document.body.contains(pill)) {
      pill = buildPill();
      document.body.appendChild(pill);
      requestAnimationFrame(() => pill && pill.classList.add("show"));
    }
    placePill();
    const art = pill.querySelector(".ma-np-art");
    const src = String(song.artwork || "").replace(/\/\d+x\d+bb\./, "/120x120bb.");
    if (art.getAttribute("src") !== src) art.setAttribute("src", src);
    pill.querySelector(".ma-np-title").textContent = song.title;
    pill.querySelector(".ma-np-artist").textContent = song.artist;
    const play = pill.querySelector(".ma-np-play");
    if (play.dataset.state !== String(playing)) {
      play.dataset.state = String(playing);
      play.innerHTML = ico(playing ? "pauseFill" : "playFill");
      play.setAttribute("aria-label", playing ? "Pause" : "Play");
    }
  }
  function paintProgress(a) {
    if (!pill || !a.duration) return;
    pill.querySelector(".ma-np-fill").style.width = Math.min(100, (a.currentTime / a.duration) * 100) + "%";
  }

  const api = {
    play(s, o) {
      if (!s || !previewOk(s.preview)) throw maError("failed", "This song has no preview.");
      // The list it was tapped in, minus anything without a preview.
      let list = Array.isArray(o && o.queue) ? o.queue.filter((x) => x && previewOk(x.preview)).slice(0, 200) : [];
      let at = list.findIndex((x) => x.id === s.id);
      if (at < 0) { list = [s]; at = 0; }
      // A new play replaces the old session: its promise resolves "stopped".
      const prev = settle;
      settle = null;
      if (prev) prev("stopped");
      queue = list;
      index = at;
      return new Promise((resolve) => { settle = resolve; startCurrent(); });
    },
    pause() {
      if (!audio || !playing) return false;
      audio.pause();
      playing = false;
      notify();
      return true;
    },
    resume() {
      if (!audio || playing) return false;
      audio.play().catch(() => {});
      playing = true;
      notify();
      return true;
    },
    next() {
      if (index < 0 || index >= queue.length - 1) return false;
      index++;
      startCurrent();
      return true;
    },
    previous() {
      // Like every player: a few seconds in, back to the start of this song.
      if (audio && audio.currentTime > 3) { audio.currentTime = 0; return true; }
      if (index > 0) { index--; startCurrent(); return true; }
      if (audio) { audio.currentTime = 0; return true; }
      return false;
    },
    stop,
  };

  return {
    search(query, o) {
      const term = String(query || "").trim().slice(0, 100);
      if (!term) return Promise.resolve([]);
      const n = limit(o, 25);
      const key = "s|" + country() + "|" + n + "|" + term.toLowerCase();
      const hit = cached(key, 10 * 60000);
      if (hit) return Promise.resolve(hit);
      return itunes("search", { term, entity: "song", media: "music", limit: n }).then((v) => keep(key, v));
    },
    async lookup(id) {
      if (!/^\d{1,20}$/.test(String(id || ""))) return null;
      const list = await itunes("lookup", { id: String(id), entity: "song" });
      return list[0] || null;
    },
    async charts(o) {
      const key = "c|" + country() + "|" + limit(o, 25);
      const hit = cached(key, 30 * 60000);
      if (hit) return hit;
      const r = await API.get("/music/charts?cc=" + country() + "&limit=" + limit(o, 25));
      return keep(key, Array.isArray(r && r.songs) ? r.songs : []);
    },
    play: (s, o) => api.play(s, o),
    pause: () => api.pause(),
    resume: () => api.resume(),
    next: () => api.next(),
    previous: () => api.previous(),
    stop,
    /** What plays, for song cards. */
    state() { const s = current(); return { id: s ? s.id : null, playing }; },
    /** Be told on every change; returns the way to stop listening. */
    watch(fn) { watchers.add(fn); return () => watchers.delete(fn); },
    /** For AllineMusicProgress: what plays and where it is. */
    clock() {
      const s = current();
      if (!s || !audio) return null;
      const d = isFinite(audio.duration) && audio.duration > 0 ? audio.duration * 1000 : 0;
      return { id: s.id, positionMs: (audio.currentTime || 0) * 1000, durationMs: d, playing };
    },
    seek(fraction) {
      if (!audio || !isFinite(audio.duration) || audio.duration <= 0) return;
      audio.currentTime = Math.min(1, Math.max(0, Number(fraction) || 0)) * audio.duration;
    },
    open(s) {
      const url = s && s.url;
      if (!url || !pageOk(url)) throw maError("failed", "This song has no Apple Music link.");
      window.open(url, "_blank", "noopener");
      return true;
    },
  };
})();

function maAdapter(entry, onTitle) {
  const store = "miniapps::store::" + entry.id + "::";
  return {
    platform: "web",
    get theme() { return isDarkTheme() ? "dark" : "light"; },
    language: (navigator.language || "en").slice(0, 2),
    insets: { top: 0, bottom: 0, left: 0, right: 0 },

    // Asked per call, never cached: revoking in settings takes effect at once.
    isGranted: function (p) { return getPref(maGrantKey(entry.id, p), false) === true; },
    requestPermission: async function (p) {
      const ok = await confirmDialog({
        title: "Allow " + entry.name + "?",
        body: entry.name + " wants to " + (MA_PERM_TEXT[p] || 'use the "' + p + '" permission') + ".",
        confirmLabel: "Allow",
        cancelLabel: "Don't allow",
      });
      if (ok) setPref(maGrantKey(entry.id, p), true);
      return ok;
    },
    onError: function (err, where) {
      console.error("[Alline Mini App]", where, err);
    },
    onClose: function () { closeMiniApp(); },
    musicClock: function () { return maMusic.clock(); },
    musicSeek: function (f) { maMusic.seek(f); },

    async invoke(api, args) {
      switch (api) {
        // The Alline account id NEVER crosses into a Mini App. This returns a
        // per-app pseudonym instead, so the same person is a different id in a
        // different Mini App and two developers cannot correlate their users.
        //
        // This host used to return `me.id` — the raw account UUID — which
        // contradicted the SDK's own documented contract and handed every Mini
        // App the identifier the account is keyed on. Android was already doing
        // it correctly (MiniAppScreen.scopedUserId); this matches that byte for
        // byte, so the same person yields the same id on both platforms.
        case "User.getUserId":      return await scopedUserId(entry.id, me.username);
        case "User.getUsername":    return me.username;
        case "User.getDisplayName": return me.name || me.username;
        case "User.getAvatar":      return me.avatar || null;
        case "User.getLanguage":    return (navigator.language || "en").slice(0, 2);
        case "User.getTheme":       return isDarkTheme() ? "dark" : "light";

        case "Storage.get":    return getPref(store + String(args[0]), null);
        case "Storage.set":    setPref(store + String(args[0]), args[1]); return undefined;
        case "Storage.remove":
          try { localStorage.removeItem("set:" + store + String(args[0])); } catch (e) {}
          return undefined;
        case "Storage.keys": {
          const keys = [];
          for (let i = 0; i < localStorage.length; i++) {
            const k = localStorage.key(i);
            if (k && k.indexOf("set:" + store) === 0) keys.push(k.slice(("set:" + store).length));
          }
          return keys;
        }

        case "Notifications.throw":
          toast(String(args[0] || ""));
          return undefined;

        // Names and usernames only — a Mini App never sees phone numbers.
        case "Contacts.getList":
          return (allChats || [])
            .filter(function (c) { return !c.isGroup; })
            .map(function (c) { return { name: c.name, username: c.name }; });

        case "UI.setTitle":  onTitle(String(args[0] || entry.name)); return undefined;
        // Option names are the SDK's (AllineAlertOptions / AllineConfirmOptions):
        // `button`, `confirm`, `cancel` — what Android reads too.
        case "UI.alert":
          await confirmDialog({
            title: (args[1] && args[1].title) || entry.name,
            body: String(args[0] || ""),
            confirmLabel: (args[1] && args[1].button) || "OK",
            alertOnly: true,
          });
          return undefined;
        case "UI.confirm":
          return await confirmDialog({
            title: (args[1] && args[1].title) || entry.name,
            body: String(args[0] || ""),
            confirmLabel: (args[1] && args[1].confirm) || "OK",
            cancelLabel: (args[1] && args[1].cancel) || "Cancel",
            danger: /delete|remove/i.test((args[1] && args[1].confirm) || ""),
          });

        case "Media.pickImage":
        case "Media.pickVideo": {
          const kind = api === "Media.pickVideo" ? "video" : "image";
          const max = Math.max(1, Math.min(10, Number(args[0] && args[0].max) || 1));
          const files = (await maPickFiles(kind === "video" ? "video/*" : "image/*", max > 1)).slice(0, max);
          const out = [];
          for (const f of files) {
            if (kind === "video" ? !/^video\//.test(f.type) : !/^image\//.test(f.type)) continue;
            const url = URL.createObjectURL(f);
            maPicked.set(url, { file: f, kind: kind });
            // The renderer only plays blob: URLs the host itself handed out.
            if (typeof AllineRuntime !== "undefined" && AllineRuntime.allowPickedMedia) AllineRuntime.allowPickedMedia(url);
            const info = await maMediaInfo(url, kind);
            out.push({ url: url, kind: kind, width: info.width, height: info.height, size: f.size, duration: info.duration, poster: null });
          }
          return out;
        }

        // Through the chat's own upload path, so a Mini App upload is encrypted
        // at rest and moderated exactly like a chat attachment.
        case "Media.upload": {
          const picked = args[0] && maPicked.get(String(args[0].url || ""));
          if (!picked) throw maError("failed", "Upload only accepts a file from pickImage or pickVideo.");
          const f = picked.file;
          if (f.size > 100 * 1024 * 1024) throw maError("failed", "That file is larger than 100 MB.");
          let url;
          if (picked.kind === "video") {
            url = await turboUpload(f, "video", (f.name.split(".").pop() || "mp4").toLowerCase());
            if (!url) url = (await API.upload("/upload/video", f, videoContentType(f))).url;
          } else {
            const ct = imageContentType(f);
            url = await turboUpload(f, "image", (ct.split("/")[1] || "jpg").replace("jpeg", "jpg"));
            if (!url) url = (await API.upload("/upload/image", f, ct)).url;
          }
          if (!url) throw maError("failed", "The upload failed.");
          return Object.assign({}, args[0], { url: maAbsUrl(url) });
        }

        case "Shared.add":
        case "Shared.list":
        case "Shared.remove": {
          const col = String(args[0] || "");
          if (!/^[A-Za-z0-9][A-Za-z0-9_-]{0,39}$/.test(col)) throw maError("failed", '"' + col + '" is not a valid collection name.');
          const base = "/miniapps/" + encodeURIComponent(entry.id) + "/shared/" + col;
          try {
            if (api === "Shared.add") {
              const r = await API.postAuth(base, { value: args[1] === undefined ? null : args[1] });
              return (r && r.item) || null;
            }
            if (api === "Shared.list") {
              const o = args[1] || {};
              const limit = Math.max(1, Math.min(100, Number(o.limit) || 50));
              const offset = Math.max(0, Number(o.offset) || 0);
              const r = await API.get(base + "?limit=" + limit + "&offset=" + offset);
              return (r && r.items) || [];
            }
            const id = String(args[1] || "").slice(0, 64);
            const r = await API.deleteAuth(base + "/" + encodeURIComponent(id));
            return !!(r && r.removed);
          } catch (e) {
            throw maError("failed", (e && e.message) || "Couldn't reach Alline.");
          }
        }
        case "UI.close": closeMiniApp(); return undefined;
        // Alline's own picker; the Mini App never learns which chat or person.
        case "Chat.share": {
          const c = args[0] || {};
          // A song goes as a song card, built here from a checked song — never
          // from text the Mini App wrote, so it can't forge one.
          const song = c.song ? Shares.songFrom(c.song) : null;
          const text = song ? Shares.encodeSong(song) : String(c.text || "").slice(0, 4000).trim();
          if (!text) throw maError("failed", "Nothing to share.");
          const chat = await pickChat("Share to…");
          if (!chat) return false;
          return await sendTextTo(chat, text);
        }
        case "Music.search": return await maMusic.search(args[0], args[1]);
        case "Music.lookup": return await maMusic.lookup(args[0]);
        case "Music.charts": return await maMusic.charts(args[0]);
        case "Music.play": return await maMusic.play(args[0], args[1]);
        case "Music.stop": return maMusic.stop();
        case "Music.pause": return maMusic.pause();
        case "Music.resume": return maMusic.resume();
        case "Music.next": return maMusic.next();
        case "Music.previous": return maMusic.previous();
        case "Music.open": return maMusic.open(args[0]);
        case "Watch.start": {
          const m = args[0] || {};
          const url = String(m.url || "");
          if (!/^https:\/\//.test(url)) throw maError("failed", "Watch.start needs an https:// video URL.");
          if (!window.AllineWatch || !AllineWatch.start) throw maError("failed", "WatchTogether isn't available here.");
          if (AllineWatch.busy()) throw maError("failed", "Finish your current WatchTogether first.");
          const chat = await pickChat("Watch together with…", (x) => !x.isGroup && !x.isChannel);
          if (!chat) return false;
          AllineWatch.start(chat.name, { type: "native", src: url, title: String(m.title || "").slice(0, 120) || "Video" });
          return true;
        }

        default: {
          // MiniAppHost rejects unknown APIs before they reach here, so this is
          // an API the registry declares that the web host has not built yet.
          // Never resolve silently — the Mini App must be able to tell.
          const err = new Error(api + " is not available on the web client yet.");
          err.code = "failed";
          throw err;
        }
      }
    },
  };
}

/** Pull one app's bundle into the cache ahead of a launch. */
function maWarm(entry) {
  if (!entry) return;
  maAsset("/miniapps/alline-sdk.js").catch(function () {});
  maAsset("/miniapps/apps/" + entry.slug + ".js").catch(function () {});
  maAsset("/miniapps/apps/" + entry.slug + ".json", true).catch(function () {});
}

/**
 * Open a Mini App, and never fail quietly.
 *
 * This is an async function called from a click handler, so nothing is awaiting
 * its result: any throw became an unhandled rejection the user saw as the tap
 * doing nothing at all. Whatever goes wrong, it says so.
 */
async function openMiniApp(entry) {
  try {
    await openMiniAppImpl(entry);
  } catch (e) {
    console.error("[Alline Mini App] open failed", e);
    toast(
      "Couldn't open " + ((entry && entry.name) || "Mini App") + ": " +
      ((e && e.message) || e)
    );
  }
}

async function openMiniAppImpl(entry) {
  if (typeof AllineRuntime === "undefined") { toast("Mini App runtime failed to load"); return; }
  closeMiniApp();
  setView("chats");

  const stage = document.getElementById("ma-stage");
  const msgs = document.getElementById("messages");
  const chatView = document.getElementById("chat-view");
  // "No chats selected" is the pane's resting state and nothing else clears it —
  // selectChat hides it when a conversation takes the pane, and a Mini App taking
  // the pane is the same claim. Without this it stayed on screen under the app.
  emptyStateEl.classList.add("hidden");
  chatView.classList.remove("hidden");
  chatView.classList.add("ma-open");
  // Narrow layouts (a phone, the VS Code panel) show one pane at a time and keep
  // `.main` at display:none until `chat-open` is set — selectChat does this, and
  // launching a Mini App has exactly the same claim on the pane. Without it the
  // app ran correctly into a pane nobody could see.
  homeEl.classList.add("chat-open");
  // Below 820px the app takes the whole window rather than a column (see
  // .home.ma-full). Harmless on a wide screen, where the rule does not apply.
  homeEl.classList.add("ma-full");
  msgs.classList.add("hidden");
  stage.classList.remove("hidden");
  // Guard against a second launch overtaking this one (tap two apps quickly).
  const token = String(Date.now()) + ":" + entry.id;
  stage.dataset.token = token;
  stage.innerHTML = "";
  // Only show a spinner if loading actually takes long enough to notice. From
  // the cache it never appears, so opening reads as instant instead of flashing.
  const spinner = window.setTimeout(function () {
    if (stage.dataset.token === token && !stage.firstChild) {
      stage.appendChild(loaderBlock());
    }
  }, 120);

  // Alline draws no header over a Mini App — whether it has a title bar is the
  // developer's call. The pane's own header is hidden by .ma-open; only its back
  // button survives, so there is always a way out.
  const prevDocTitle = document.title;

  let bundle, sdk, manifest;
  try {
    if (entry.debug) {
      // A debug app arrives whole — only the shared SDK is still a fetch.
      sdk = await maAsset("/miniapps/alline-sdk.js");
      bundle = entry.bundle;
      manifest = entry.manifest;
    } else {
      const [b, s, m] = await Promise.all([
        maAsset("/miniapps/apps/" + entry.slug + ".js"),
        maAsset("/miniapps/alline-sdk.js"),
        maAsset("/miniapps/apps/" + entry.slug + ".json", true),
      ]);
      bundle = b; sdk = s; manifest = m;
    }
  } catch (e) {
    window.clearTimeout(spinner);
    stage.innerHTML = "";
    const err = el("div", "state");
    err.textContent = "Couldn't load " + entry.name + ".";
    stage.appendChild(err);
    return;
  }
  // A second open resolves from the cache synchronously enough that the user
  // never sees the spinner; bail if they left while the first one was loading.
  if (!document.getElementById("ma-stage") || stage.dataset.token !== token) {
    window.clearTimeout(spinner);
    return;
  }

  window.clearTimeout(spinner);
  stage.innerHTML = "";
  let launched;
  try {
    launched = AllineRuntime.launchMiniApp({
      manifest: manifest,
      bundle: bundle,
      sdkBundle: sdk,
      container: stage,
      // UI.setTitle has no header to write to any more. On the web the honest
      // place for an app's title is the browser tab, so that is where it goes.
      adapter: maAdapter(entry, function (t) { document.title = t + " · Alline"; }),
    });
  } catch (e) {
    // A throw here used to reject openMiniApp with nobody listening: the pane
    // opened, the stage stayed empty and the app simply never appeared. Say what
    // went wrong instead — a blank screen is the one outcome that teaches
    // nothing, and this is the launch path developers debug against.
    console.error("[Alline Mini App] launch failed", e);
    stage.innerHTML = "";
    const err = el("div", "state");
    err.textContent = "Couldn't start " + entry.name + ": " + ((e && e.message) || e);
    stage.appendChild(err);
    return;
  }
  runningMiniApp = {
    entry: entry,
    host: launched.host, // Alline.Music tells the app what's playing through it
    stop: function () {
      try { launched.stop(); } catch (e) {}
      document.title = prevDocTitle;
      chatView.classList.remove("ma-open");
      // Hand the pane back: on a narrow layout that means returning to the list,
      // which is where closing a Mini App should land you. A conversation that
      // was open underneath keeps the pane — only an empty one gives it up.
      homeEl.classList.remove("chat-open");
      homeEl.classList.remove("ma-full");
      if (!current) {
        chatView.classList.add("hidden");
        emptyStateEl.classList.remove("hidden");
      }
      stage.classList.add("hidden");
      stage.innerHTML = "";
      msgs.classList.remove("hidden");
    },
  };
}

function closeMiniApp() {
  maMusic.stop(); // a preview never outlives the Mini App that started it
  if (!runningMiniApp) return;
  const r = runningMiniApp;
  runningMiniApp = null;
  r.stop();
}

// ── Communities (discover & join public groups / channels) ──────────────
const CHANNEL_KIND_SVG = sfIcon("megaphoneFill");
let communitiesCache = [];
async function renderCommunities() {
  const list = document.getElementById("comm-list");
  const empty = document.getElementById("comm-empty");
  empty.classList.add("hidden");
  list.innerHTML = "";
  list.appendChild(loaderBlock());
  try {
    const r = await API.get("/discover");
    communitiesCache = Array.isArray(r.spaces) ? r.spaces : [];
  } catch (_) {
    communitiesCache = [];
  }
  renderCommunityList(document.getElementById("comm-search").value);
}
function renderCommunityList(q) {
  const list = document.getElementById("comm-list");
  const empty = document.getElementById("comm-empty");
  const ql = (q || "").trim().toLowerCase();
  let items = communitiesCache;
  if (ql) {
    items = items.filter(
      (s) => (s.name || "").toLowerCase().includes(ql) || (s.description || "").toLowerCase().includes(ql)
    );
  }
  list.innerHTML = "";
  if (!items.length) {
    empty.textContent = ql ? "No matches." : "No public communities yet.";
    empty.classList.remove("hidden");
    return;
  }
  empty.classList.add("hidden");
  items.forEach((s) => list.appendChild(communityRow(s)));
}
function communityRow(space) {
  const row = el("div", "comm-row");
  row.appendChild(avatarNode({ name: space.name, avatar: space.avatar }));
  const main = el("div", "comm-main");
  const nm = el("div", "comm-name");
  const nt = el("span", "cn-text");
  nt.textContent = space.name;
  nm.appendChild(nt);
  if (space.isChannel) {
    const k = el("span", "chat-kind");
    k.innerHTML = CHANNEL_KIND_SVG;
    nm.appendChild(k);
  }
  main.appendChild(nm);
  const meta = el("div", "comm-meta");
  const n = space.memberCount || 0;
  const count = space.isChannel
    ? n + " subscriber" + (n === 1 ? "" : "s")
    : n + " member" + (n === 1 ? "" : "s");
  meta.textContent = space.description ? count + " · " + space.description : count;
  main.appendChild(meta);
  row.appendChild(main);
  const btn = el("button", "comm-join" + (space.joined ? " joined" : ""));
  btn.type = "button";
  btn.textContent = space.joined ? "Open" : "Join";
  btn.addEventListener("click", (e) => {
    e.stopPropagation();
    if (space.joined) openCommunity(space);
    else joinCommunity(space, btn);
  });
  row.appendChild(btn);
  // Tap the row → open the space (read its posts) with a Join bar on top.
  row.addEventListener("click", () => openSpacePreview(space));
  return row;
}
async function joinCommunity(space, btn) {
  if (!space.inviteCode) { toast("This community can't be joined"); return; }
  btn.disabled = true;
  btn.textContent = "Joining…";
  try {
    const g = await API.postAuth("/groups/join", { inviteCode: space.inviteCode });
    // Approval-only group: the owner has to let us in first.
    if (g && g.pending) { toast("Request sent — the owner will review it"); btn.textContent = "Requested"; return; }
    space.joined = true;
    await refreshChats();
    openCommunity(space);
  } catch (e) {
    toast((e && e.message) || "Couldn't join");
    btn.disabled = false;
    btn.textContent = "Join";
  }
}
function openCommunity(space) {
  let chat = allChats.find((c) => c.isGroup && c.id === space.id);
  if (!chat) {
    chat = {
      id: space.id, name: space.name, avatar: space.avatar, isGroup: true,
      isChannel: space.isChannel, visibility: "public", participants: [],
    };
  }
  setView("chats");
  selectChat(chat);
}
// Open a public space you haven't joined — read its posts, with a giant Join
// bar instead of the composer. If you're already a member, just open it.
function openSpacePreview(space) {
  const existing = allChats.find((c) => c.isGroup && c.id === space.id);
  // Already a member (in our list, or `joined` per discover) → open normally,
  // NO Join bar. Otherwise open read-only preview with the giant Join bar.
  if (existing || space.joined) {
    setView("chats");
    selectChat(existing || {
      id: space.id, name: space.name, avatar: space.avatar, isGroup: true,
      isChannel: space.isChannel === true, visibility: space.visibility || "public",
      participants: [],
    });
    return;
  }
  setView("chats");
  selectChat({
    id: space.id,
    name: space.name,
    avatar: space.avatar,
    isGroup: true,
    isChannel: space.isChannel === true,
    visibility: space.visibility || "public",
    participants: [],
    memberCount: space.memberCount || 0,
    _previewMode: true,
    _inviteCode: space.inviteCode || space.code || null,
  });
}
function updateJoinBar() {
  const btn = document.getElementById("join-big");
  if (current && current.isChannel) btn.textContent = "Join channel";
  else btn.textContent = "Join group";
}
document.getElementById("join-big").addEventListener("click", async () => {
  if (!current || !current._previewMode) return;
  const code = current._inviteCode;
  if (!code) { toast("Can't join this space"); return; }
  const btn = document.getElementById("join-big");
  btn.disabled = true;
  btn.textContent = "Joining…";
  try {
    const g = await API.postAuth("/groups/join", { inviteCode: code });
    if (g && g.pending) { toast("Request sent — the owner will review it"); btn.textContent = "Requested"; return; }
    await refreshChats();
    let chat = allChats.find((c) => c.isGroup && c.id === g.id);
    if (!chat) chat = { id: g.id, name: g.name, avatar: g.avatar, isGroup: true };
    selectChat(chat); // now a member → normal composer
  } catch (e) {
    toast((e && e.message) || "Couldn't join");
    btn.disabled = false;
    updateJoinBar();
  }
});
document.getElementById("comm-search").addEventListener("input", (e) => renderCommunityList(e.target.value));
// ═══════════════════════════════════════════════════════════════════════
// Settings — ported from the Android Settings tab (SettingsScreens.kt).
// A grouped list of colored-icon rows opens detail sub-pages, each a set of
// section cards holding toggles / nav rows / sliders / info / paragraphs,
// with a live search bar that filters controls (same model as the app).
// Toggle & slider state is cosmetic but persisted to localStorage so it
// sticks — matching the app's mostly-cosmetic settings. Account & Devices
// are real pages backed by /me + /devices/me.
// ═══════════════════════════════════════════════════════════════════════
const CHEVRON_SVG = sfIcon("chevronRight");
const SET_X_SVG = sfIcon("close");

// Colored-tile icons for the main list rows, named after the Android
// AppIcons.* entry each row uses — so the two clients show the same glyph
// without anyone re-deciding what "Personalization" looks like.
const SET_ICONS = {
  chat: sfIcon("bubbleLeftFill"),
  bell: sfIcon("bellFill"),
  palette: sfIcon("paintpaletteFill"),
  video: sfIcon("videoFill"),
  storage: sfIcon("internaldriveFill"),
  play: sfIcon("playFill"),
  signal: sfIcon("cellularbars"),
  battery: sfIcon("battery"),
  lock: sfIcon("lockFill"),
  shield: sfIcon("shieldFill"),
  devices: sfIcon("displayFill"),
  hand: sfIcon("handRaisedFill"),
  help: sfIcon("questionmarkCircleFill"),
  feedback: sfIcon("bubbleLeftFill"),
  doc: sfIcon("docFill"),
  // A code chevron is all stroke; there is no interior to fill.
  code: sfIcon("chevronLeftForwardslashChevronRight"),
  policy: sfIcon("shieldFill"),
};

// Main-list groups (icon, title, tile color, route) — mirrors SettingsView.
const SET_GROUPS = [
  { label: "PREFERENCES", items: [
    { icon: "chat", title: "Chat Settings", color: "#34C759", route: "chat" },
    { icon: "bell", title: "Notifications", color: "#FF3B30", route: "notifications" },
    { icon: "palette", title: "Personalization", color: "#AF52DE", route: "personalization" },
    { icon: "video", title: "Calls & Video", color: "#30B0C7", route: "calls" },
  ]},
  { label: "DATA & DEVICE", items: [
    { icon: "storage", title: "Data & Storage", color: "#5856D6", route: "storage" },
    { icon: "play", title: "Media Controlling", color: "#FF9500", route: "media" },
  ]},
  { label: "PRIVACY & SECURITY", items: [
    { icon: "lock", title: "Privacy", color: "#007AFF", route: "privacy" },
    { icon: "shield", title: "Security", color: "#34C759", route: "security" },
    { icon: "devices", title: "Devices", color: "#5856D6", route: "devices" },
  ]},
  { label: "ABOUT & SUPPORT", items: [
    { icon: "help", title: "Help", color: "#007AFF", route: "help" },
    { icon: "feedback", title: "Feedback", color: "#AF52DE", route: "feedback" },
    { icon: "doc", title: "Terms of Service", color: "#8E8E93", route: "terms" },
    { icon: "policy", title: "Privacy Policy", color: "#8E8E93", route: "policy" },
  ]},
  // Last group on purpose: nothing here is needed to use Alline, and burying it
  // keeps people from switching it on just because they scrolled past it.
  { label: "DEVELOPER", items: [
    { icon: "code", title: "Developer mode", color: "#1C1C1E", route: "developer" },
  ]},
];

// Control constructors (T toggle, N nav, S slider, I info, P paragraph).
const T = (title, subtitle = null, def = false, warn = false) => ({ type: "toggle", title, subtitle, def, warn });
/**
 * Does the SYSTEM ask for reduced motion?
 *
 * Used as the DEFAULT for the Reduce motion setting rather than as a hard
 * override. Respecting the OS out of the box is right; making it unanswerable
 * is not — plenty of people turn off Windows animation effects for performance
 * and still want an app's own transitions.
 */
function osPrefersReducedMotion() {
  try { return window.matchMedia("(prefers-reduced-motion: reduce)").matches; }
  catch (_) { return false; }
}
const N = (title, subtitle = null, value = null) => ({ type: "nav", title, subtitle, value });
const S = (title, def, min, max, suffix = "") => ({ type: "slider", title, def, min, max, suffix });
const Inf = (title, value) => ({ type: "info", title, value });
const Par = (title, body) => ({ type: "para", title, body });
const Sec = (header, controls) => ({ header, controls });
// Android's Liquid Glass sliders (GlassSettings.kt): 0–200 %, Dispersion 0–100 %.
const GLASS_TUNE = [
  ["blur", "Blur", 2], ["refraction", "Refraction", 2], ["edge", "Edge width", 2], ["highlight", "Highlight", 2],
  ["tint", "Tint", 2], ["saturation", "Saturation", 2], ["dispersion", "Dispersion", 1],
];

// Per-route page content — a faithful port of settingsPageContent().
const SET_PAGES = {
  chat: { title: "Chat Settings", sections: [
    Sec("MESSAGING", [
      T("Enter is send", "Send messages with the Enter key", true),
      T("Spell check", "Check spelling as you type", true),
      T("Autocorrect", "Suggest spelling fixes as you type (offline)", true),
      T("Replace emoticons", "Turn :) into 🙂 when you send"),
      T("24-hour time", "Show times like 14:30 instead of 2:30 PM"),
      T("Read receipts", "Let others see when you've read", true),
      T("Link previews", "Generate previews for links", true),
    ]),
    Sec("MEDIA", [
      T("Auto-download media", "Load photos and videos automatically", true),
      T("HD photo upload", "Send photos at full resolution"),
    ]),
    Sec("APPEARANCE", [
      S("Message text size", 16, 12, 24, "sp"),
      N("Chat wallpaper", null, "Default"),
      T("Show message timestamps", "Show the time under each message"),
    ]),
  ]},
  notifications: { title: "Notifications", sections: [
    Sec(null, [ T("Allow Notifications", "Master switch for all alerts", true) ]),
    Sec("MESSAGES", [
      T("Message notifications", "Alert me about new messages", true),
      N("Show Previews", null, "When Unlocked"),
    ]),
    Sec("SOUND", [
      T("Play sound", "Play a sound for new messages", true),
      N("Notification sound", null, "Chime"),
      N("Ringtone", null, "Classic"),
    ]),
    Sec("BADGES", [
      T("App icon badge", "Show a count on the tab/app icon", true),
      T("Show unread count", "Show the unread badge in the sidebar", true),
    ]),
    Sec("EVENTS", [
      T("Event reminders", "Reminders, start alerts and updates for group events", true),
      N("Background notifications", "Get them even when Alline is closed", "Off"),
    ]),
    Sec("SCHEDULE", [
      T("Quiet hours", "Silence notifications on a schedule"),
      N("Quiet hours schedule", null, "10 PM – 7 AM"),
    ]),
  ]},
  personalization: { title: "Personalization", sections: [
    Sec("THEME", [
      N("Appearance", null, "System"),
      N("Accent Color", null, "Blue"),
    ]),
    Sec("CHAT", [
      N("Chat Wallpaper", null, "Default"),
      N("Font", null, "System"),
    ]),
    Sec("TEXT", [
      S("Text size", 16, 12, 24, "sp"),
      T("Bold text"),
      T("Larger emoji", "Show standalone emoji bigger", true),
    ]),
    Sec("MOTION & EFFECTS", [
      T("Reduce motion", "Minimize animations", osPrefersReducedMotion()),
      T("Reduce transparency", "Make blurred surfaces more solid"),
      T("Increase contrast"),
    ]),
    Sec("LAYOUT", [
      T("Compact mode", "Tighter spacing for messages and the chat list"),
    ]),
    Sec("SHAPE", [ S("Corner radius", 28, 0, 28, "px") ]),
    // No Components / Liquid Glass sections: the web is Flat only (glass.js).
  ]},
  calls: { title: "Calls & Video", sections: [
    Sec("AUDIO", [
      T("Noise suppression", "Filter out background noise", true),
      T("Echo cancellation", null, true),
      T("Auto gain control", "Normalize microphone volume", true),
    ]),
    Sec("VIDEO", [
      T("HD video", "Send video at higher quality", true),
      T("Mirror front camera", null, true),
      T("Start calls with video off"),
      N("Default camera", null, "Front"),
    ]),
    Sec("DATA", [
      T("Low-data mode", "Use less bandwidth on calls"),
      N("Video quality", null, "Auto"),
    ]),
  ]},
  // "storage" (Data & Storage) is rendered by a custom web-appropriate page
  // (renderStoragePage) — the mobile breakdown / auto-download-on-Wi-Fi /
  // on-device backup sections don't apply to a browser client.
  // Pruned to what a browser can actually do (wired in mediaNode/voiceNode).
  // Dropped: Autoplay GIFs (no distinct GIF handling), Raise to listen +
  // Lock-screen controls (phone sensors), Streaming quality (chat videos are
  // plain files, not adaptive streams), Background audio (browser-managed),
  // Always show captions (chat clips carry no caption tracks).
  media: { title: "Media Controlling", sections: [
    Sec("VIDEO", [
      T("Autoplay videos", "Play videos automatically (muted)"),
      T("Start videos muted", null, true),
      T("Loop short videos", "Repeat clips under ~12 seconds"),
      T("Picture-in-picture", "Allow pop-out video", true),
    ]),
    Sec("VOICE MESSAGES", [
      S("Playback speed", 1, 0.5, 2, "x"),
      T("Continuous playback", "Play the next voice message automatically", true),
    ]),
  ]},
  privacy: { title: "Privacy", sections: [
    Sec("MESSAGING", [
      N("Blocked contacts", "People you've blocked"),
      T("Read receipts", "Let others see when you've read", true),
    ]),
    Sec("LINKS", [
      T("Link previews", "Fetch websites to build previews", true),
    ]),
  ]},
  security: { title: "Security", sections: [
    Sec("ENCRYPTION", [
      Inf("Encryption", "End-to-end"),
      N("Encryption keys", "View and manage this device's keys"),
    ]),
    Sec("SESSIONS", [
      N("Linked devices", "Manage browsers and apps signed in"),
      N("Active sessions", "See where you're signed in and sign out"),
    ]),
    Sec("ACCOUNT", [
      N("Change password", "Update your password and sign out other sessions"),
    ]),
  ]},
  terms: { title: "Terms of Service", sections: [
    Sec(null, [
      Par("Acceptance of Terms", "By using Alline Chat you agree to these Terms of Service. If you do not agree, do not use the app. We may update these terms from time to time and will notify you of material changes."),
      Par("Your Account", "You are responsible for safeguarding your account and for any activity that happens under it. Keep your credentials private and notify us of any unauthorized use."),
      Par("Acceptable Use", "Don't use Alline Chat to break the law, harass others, distribute malware, or infringe anyone's rights. We may suspend accounts that violate these rules."),
      Par("Content", "You retain ownership of the content you send. Messages are end-to-end encrypted; we cannot read them and do not sell your data."),
    ]),
  ]},
  policy: { title: "Privacy Policy", sections: [
    Sec(null, [
      Par("What We Collect", "We collect the minimum needed to run the service: your account identifier, device tokens for notifications, and basic diagnostics. Message content is end-to-end encrypted and never readable by us."),
      Par("How We Use It", "Data is used to deliver messages and calls, secure your account, and improve reliability. We do not sell personal data or use message content for advertising."),
      Par("Encryption", "Conversations are protected with end-to-end encryption. Keys live only on your trusted devices. Approving a new device is required before it can read your chats."),
      Par("Your Rights", "You can request export or deletion of your account data at any time from within the app. Deleting your account removes your data from our servers."),
    ]),
  ]},
  // Two faces. Before it is on, the page has to argue its case, so the
  // explanation IS the page. Once it is on you came here to do something, so
  // the prose moves to Information and the actions take the top.
  developer: {
    title: "Developer mode",
    get sections() { return devModeOn() ? DEV_SECTIONS_ON : DEV_SECTIONS_OFF; },
  },
  developer_info: { title: "Information", get sections() { return DEV_INFO_SECTIONS; } },
  help: { title: "Help", sections: [
    Sec("GET HELP", [
      N("FAQ", "Answers to common questions"),
      N("Contact support"),
      N("Report a problem"),
      N("User guide"),
    ]),
    Sec("ABOUT", [
      Inf("App version", "2.0.16"),
      N("What's new"),
    ]),
  ]},
  feedback: { title: "Feedback", sections: [
    Sec("SHARE YOUR THOUGHTS", [
      N("Rate Alline Chat"),
      N("Suggest a feature"),
      N("Report a bug"),
    ]),
    Sec("DIAGNOSTICS", [
      T("Share usage analytics", "Help improve the app", true),
      T("Crash reports", null, true),
    ]),
  ]},
};

// Cosmetic-but-sticky preference persistence.
function setPref(key, val) {
  try { localStorage.setItem("set:" + key, JSON.stringify(val)); } catch (_) {}
}
function getPref(key, dflt) {
  try {
    const v = localStorage.getItem("set:" + key);
    return v == null ? dflt : JSON.parse(v);
  } catch (_) { return dflt; }
}
function fmtSlider(v, suffix) {
  if (suffix === "x") return Number(v).toFixed(1) + "x";
  if (suffix === "") return String(Math.round(v));
  return Math.round(v) + suffix;
}

// Settings that genuinely change the web app, applied from their stored
// prefs. Called on boot and after any relevant control changes. (Toggles
// read at use-time — notifications, "Enter is send" — don't need a DOM apply.)
function currentTextSize() {
  const a = getPref("chat::Message text size", null);
  const b = getPref("personalization::Text size", null);
  return a != null ? a : b != null ? b : 16;
}
// Accent presets — each carries the base, an rgb triplet (for rgba() tints)
// and a darker "strong" shade for hovers. ACCENTS[0] is the default AND the
// fallback for an unrecognised name, so the two can never disagree.
const ACCENTS = [
  { name: "Blue", hex: "#007aff", rgb: "0, 122, 255", strong: "#0062cc" },
  { name: "Purple", hex: "#6c4ef0", rgb: "108, 78, 240", strong: "#5b3fe0" },
  { name: "Green", hex: "#23c965", rgb: "35, 201, 101", strong: "#1da855" },
  { name: "Teal", hex: "#30b0c7", rgb: "48, 176, 199", strong: "#2796ab" },
  { name: "Orange", hex: "#ff9500", rgb: "255, 149, 0", strong: "#e08400" },
  { name: "Pink", hex: "#ff2d78", rgb: "255, 45, 120", strong: "#e01f64" },
  { name: "Red", hex: "#ff3b30", rgb: "255, 59, 48", strong: "#e02d23" },
];
// ── Appearance (Personalization → Appearance) ──────────────────────────────
// "System" stores nothing: the absence of data-theme is what lets the
// prefers-color-scheme rules in styles.css take over, so the app follows the OS
// live rather than at load time only.
const THEMES = ["System", "Light", "Dark"];
function applyTheme(name) {
  const root = document.documentElement;
  if (window.LG && LG.settings.theme !== (name === "Dark" ? "dark" : name === "Light" ? "light" : "system")) {
    LG.set({ theme: name === "Dark" ? "dark" : name === "Light" ? "light" : "system" });
  }
  if (name === "Light" || name === "Dark") {
    const v = name.toLowerCase();
    root.dataset.theme = v;
    try { localStorage.setItem("alline.theme", v); } catch (e) {}
  } else {
    delete root.dataset.theme;
    try { localStorage.removeItem("alline.theme"); } catch (e) {}
  }
  syncThemeColor();
  ChatAura.refresh();
}
/** Keep the browser chrome (iOS status bar, Android address bar) in step. */
function syncThemeColor() {
  const dark = isDarkTheme();
  const m = document.querySelector('meta[name="theme-color"]');
  if (m) m.content = dark ? "#000000" : "#ffffff";
}
function isDarkTheme() {
  const t = document.documentElement.dataset.theme;
  if (t) return t === "dark";
  return window.matchMedia("(prefers-color-scheme: dark)").matches;
}
// Following the OS means reacting to it changing while the tab is open.
try {
  window.matchMedia("(prefers-color-scheme: dark)")
    .addEventListener("change", () => { if (!document.documentElement.dataset.theme) { syncThemeColor(); ChatAura.refresh(); } });
} catch (e) {}

function applyAccent(name) {
  const a = ACCENTS.find((x) => x.name === name) || ACCENTS[0];
  const s = document.documentElement.style;
  s.setProperty("--accent", a.hex);
  s.setProperty("--accent-rgb", a.rgb);
  s.setProperty("--accent-strong", a.strong);
}

// App font (Personalization → Font). The whole app reads `body { font-family:
// var(--font) }`, so swapping the var re-fonts everything instantly.
// FONTS[0] is the default, and it leads with Inter. It used to be called
// "System" with a stack that had no Inter in it — so the app loaded looking
// right, then this ran at boot and set an inline --font on <html> that beat the
// stylesheet, landing every Windows user on Segoe UI. Android's "System" choice
// maps to SFFontFamily, the app's OWN bundled face rather than the OS one, and
// Inter is the web's equivalent of that; a real OS-font option is kept below
// for anyone who actually wants it.
//
// An unrecognised saved value falls through to FONTS[0], so the users already
// holding "System" land on Default rather than on nothing.
const FONTS = [
  { name: "Default", stack: "'Inter', -apple-system, BlinkMacSystemFont, 'SF Pro Text', 'Segoe UI', Roboto, Helvetica, Arial, sans-serif" },
  { name: "System", stack: "-apple-system, BlinkMacSystemFont, 'SF Pro Text', 'Segoe UI', Roboto, Helvetica, Arial, sans-serif" },
  { name: "Rounded", stack: "'SF Pro Rounded', 'Nunito', 'Quicksand', 'Segoe UI', system-ui, sans-serif" },
  { name: "Serif", stack: "Georgia, 'Iowan Old Style', 'Times New Roman', serif" },
  { name: "Mono", stack: "'SF Mono', ui-monospace, 'Cascadia Code', 'Consolas', 'Roboto Mono', monospace" },
];
function applyFont(name) {
  const f = FONTS.find((x) => x.name === name) || FONTS[0];
  document.documentElement.style.setProperty("--font", f.stack);
}

// ── Chat aura (Android: ChatAura.kt + ProfileAura.kt) ──
// With the Default wallpaper, a chat is painted in the other person's colours:
// three taken from their picture, toned for the theme, drifting slowly behind
// the conversation (app.css .chat-aura), and spilling a little past the pane
// into the page, fading out. Real gradients; the drift is transform-only.
const ChatAura = (() => {
  const cache = new Map(); // picture URL -> three [h, s, l]
  let token = 0;
  let lastRaw = null;
  function rgbToHsl(r, g, b) {
    r /= 255; g /= 255; b /= 255;
    const max = Math.max(r, g, b), min = Math.min(r, g, b), l = (max + min) / 2;
    if (max === min) return [0, 0, l];
    const d = max - min, s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
    let h = max === r ? (g - b) / d + (g < b ? 6 : 0) : max === g ? (b - r) / d + 2 : (r - g) / d + 4;
    return [h * 60, s, l];
  }
  const hueGap = (a, b) => { const d = Math.abs(a - b); return Math.min(d, 360 - d); };
  /** Three from fewer: the missing ones are hue neighbours of the first. */
  function topUp(list) {
    const out = list.slice(0, 3);
    for (let step = 1; out.length < 3; step++) {
      const h = out[0].slice();
      h[0] = (h[0] + 36 * (step % 2 ? 1 : -1) * Math.ceil(step / 2) + 360) % 360;
      out.push(h);
    }
    return out;
  }
  /** The biggest colour areas that differ in hue by 28°+; greys only if nothing else. */
  function pick(px) {
    const buckets = new Map();
    for (let i = 0; i < px.length; i += 4) {
      if (px[i + 3] < 200) continue;
      const k = ((px[i] >> 4) << 8) | ((px[i + 1] >> 4) << 4) | (px[i + 2] >> 4);
      const b = buckets.get(k) || { n: 0, r: 0, g: 0, b: 0 };
      b.n++; b.r += px[i]; b.g += px[i + 1]; b.b += px[i + 2];
      buckets.set(k, b);
    }
    const all = [...buckets.values()].sort((a, b) => b.n - a.n).map((b) => rgbToHsl(b.r / b.n, b.g / b.n, b.b / b.n));
    const colourful = all.filter((h) => h[1] > 0.15 && h[2] > 0.08 && h[2] < 0.95);
    const picked = [];
    for (const h of colourful.length ? colourful : all) {
      if (picked.length === 3) break;
      if (picked.every((p) => hueGap(p[0], h[0]) >= 28)) picked.push(h);
    }
    return topUp(picked.length ? picked : [[230, 0.5, 0.5]]);
  }
  /** Deep and rich in dark mode, soft and light in light mode, never grey. */
  function tone(h, dark) {
    const s = Math.min(0.8, Math.max(0.38, h[1]));
    const l = dark ? Math.min(0.34, Math.max(0.2, h[2])) : Math.min(0.88, Math.max(0.8, h[2]));
    return "hsl(" + h[0].toFixed(1) + " " + (s * 100).toFixed(1) + "% " + (l * 100).toFixed(1) + "%)";
  }
  function fromHex(hex) {
    const m = /^#?([0-9a-f]{6})$/i.exec(hex || "");
    const n = m ? parseInt(m[1], 16) : 0x5856d6;
    return topUp([rgbToHsl((n >> 16) & 255, (n >> 8) & 255, n & 255)]);
  }
  function fromPicture(url) {
    if (cache.has(url)) return Promise.resolve(cache.get(url));
    return new Promise((resolve) => {
      const img = new Image();
      img.decoding = "async";
      if (/^https?:\/\//i.test(url) && !url.startsWith(location.origin)) img.crossOrigin = "anonymous";
      img.onload = () => {
        try {
          const c = document.createElement("canvas");
          c.width = c.height = 40;
          const g = c.getContext("2d", { willReadFrequently: true });
          g.drawImage(img, 0, 0, 40, 40);
          const raw = pick(g.getImageData(0, 0, 40, 40).data);
          cache.set(url, raw);
          resolve(raw);
        } catch (e) { resolve(null); }
      };
      img.onerror = () => resolve(null);
      img.src = url;
    });
  }
  function paint(raw) {
    lastRaw = raw;
    const dark = isDarkTheme();
    const s = document.documentElement.style;
    raw.forEach((h, i) => s.setProperty("--aura" + i, tone(h, dark)));
  }
  async function apply(chat) {
    const my = ++token;
    const on = !!chat && !chat._comments && (getPref("wallpaper", "Default") || "Default") === "Default";
    document.documentElement.classList.toggle("chat-aura-on", on);
    if (!on) return;
    const label = chat.displayName || chat.name || "?";
    // Their letter colour at once, the picture's colours as soon as they're read.
    const url = avatarUrlAbs(chat.avatar);
    const known = url && cache.get(url);
    paint(known || fromHex(avatarColor(label)));
    if (!url || known) return;
    const raw = await fromPicture(url);
    if (raw && my === token) paint(raw);
  }
  return {
    apply,
    /** Theme or wallpaper changed: same chat, re-toned. */
    refresh() { if (lastRaw && document.documentElement.classList.contains("chat-aura-on")) paint(lastRaw); else apply(current); },
  };
})();

// Chat wallpaper (Chat → Chat wallpaper). Paints the messages area.
// "Default" is a plain surface: a chat is for reading, and a pattern behind
// the text is noise. Alline's doodle (app.css, html.doodle-wall; the same
// artwork as Android) is still there for anyone who wants it, as "Doodle".
// (A saved "Plain" — now the same as Default — falls back to Default.)
const WALLPAPERS = [
  { name: "Default", css: "var(--chat-plain)", chip: "var(--chat-plain)" },
  { name: "Doodle", css: "transparent", chip: "linear-gradient(135deg,#c9dbff,#e2d4ff 40%,#cfeff5 70%,#fbd9ea)", doodle: true },
  { name: "Mint", css: "linear-gradient(160deg,#e9f7ef,#d6efe1)", chip: "#dcf2e6" },
  { name: "Sky", css: "linear-gradient(160deg,#e9f1ff,#dae7fb)", chip: "#e0ebfd" },
  { name: "Peach", css: "linear-gradient(160deg,#fdefe5,#fbe0d0)", chip: "#fce4d6" },
  { name: "Dusk", css: "linear-gradient(160deg,#efeafe,#e4dbf9)", chip: "#e9e1fb" },
];
function applyWallpaper(name) {
  const w = WALLPAPERS.find((x) => x.name === name) || WALLPAPERS[0];
  document.documentElement.style.setProperty("--chat-bg", w.css);
  document.documentElement.classList.toggle("doodle-wall", !!w.doodle);
  ChatAura.apply(current && !chatViewEl.classList.contains("hidden") ? current : null);
}

// Time string honouring the "24-hour time" setting (Chat).
function fmtClock(ts) {
  const d = ts instanceof Date ? ts : new Date(ts || Date.now());
  const h24 = !!getPref("chat::24-hour time", false);
  return d.toLocaleTimeString([], { hour: "2-digit", minute: "2-digit", hour12: !h24 });
}

// ── Emoticon → emoji (Chat → Replace emoticons), applied on send ──
const EMOTICONS = {
  ":)": "🙂", ":-)": "🙂", "=)": "🙂", ":D": "😀", ":-D": "😀", ":(": "🙁", ":-(": "🙁",
  ";)": "😉", ";-)": "😉", ":P": "😛", ":-P": "😛", ":p": "😛", ":'(": "😢", ":o": "😮",
  ":O": "😮", ":|": "😐", ":/": "😕", ":\\": "😕", "<3": "❤️", "</3": "💔", "XD": "😆",
  "xD": "😆", ":*": "😘", "B)": "😎", "8)": "😎", ":')": "🥲",
};
function replaceEmoticons(text) {
  // Only replace whitespace-delimited tokens, so URLs (http://) and the like
  // are left intact.
  let t = " " + text + " ";
  for (const k in EMOTICONS) {
    if (t.indexOf(k) === -1) continue;
    t = t.split(" " + k + " ").join(" " + EMOTICONS[k] + " ");
  }
  return t.slice(1, -1);
}

// ── Autocorrect (Chat → Autocorrect) ──
// Spelling powered by Typo.js (Hunspell en_US dictionary) loaded as a static
// asset — runs ENTIRELY in the browser, so message text never leaves the device
// (essential for an end-to-end-encrypted app; a cloud grammar API would not be
// acceptable). A small override map fixes common typos/contractions where the
// raw Hunspell suggestion ranking is poor.
let spell = null;
let spellLoading = false;
function loadSpellchecker() {
  if (spell || spellLoading || typeof Typo === "undefined") return;
  spellLoading = true;
  Promise.all([
    fetch("/en_US.aff").then((r) => r.arrayBuffer()),
    fetch("/en_US.dic").then((r) => r.arrayBuffer()),
  ])
    .then(([aff, dic]) => {
      const dec = new TextDecoder("iso-8859-1"); // dictionary is Latin-1, not UTF-8
      spell = new Typo("en_US", dec.decode(aff), dec.decode(dic));
      updateAutocorrect(); // re-check whatever is currently typed
    })
    .catch((e) => {
      console.warn("spellchecker load failed", e);
      spellLoading = false;
    });
}

// Common fixes Hunspell ranks poorly (or that are intentional contractions).
const COMMON_FIXES = {
  dont: "don't", doesnt: "doesn't", didnt: "didn't", cant: "can't", couldnt: "couldn't",
  wont: "won't", wouldnt: "wouldn't", shouldnt: "shouldn't", isnt: "isn't", arent: "aren't",
  wasnt: "wasn't", werent: "weren't", havent: "haven't", hasnt: "hasn't", hadnt: "hadn't",
  im: "I'm", ive: "I've", youre: "you're", youve: "you've", theyre: "they're",
  theyve: "they've", weve: "we've", whats: "what's", thats: "that's", whos: "who's",
  heres: "here's", theres: "there's", wheres: "where's", hows: "how's", lets: "let's",
  teh: "the", thsi: "this", taht: "that", recieve: "receive", wierd: "weird",
  alot: "a lot", untill: "until", wich: "which", becuase: "because", freind: "friend",
  beleive: "believe", seperate: "separate", occured: "occurred", tommorow: "tomorrow",
  thier: "their", definately: "definitely", goverment: "government", accross: "across",
  truely: "truly", arguement: "argument", calender: "calendar", embarass: "embarrass",
};
function suggestionFor(word) {
  if (word.length < 3) return null;
  if (/[0-9]/.test(word)) return null;
  if (word.length > 1 && word === word.toUpperCase()) return null; // acronyms
  const lower = word.toLowerCase();
  let sug = COMMON_FIXES[lower] || null;
  if (!sug) {
    if (!spell) return null;
    if (spell.check(word)) return null; // already correct
    const s = spell.suggest(word, 1);
    if (s && s.length) sug = s[0];
  }
  if (!sug || sug.toLowerCase() === lower) return null;
  // Preserve a leading capital from the typed word (e.g. "Entusiastic").
  if (/^[A-Z]/.test(word) && /^[a-z]/.test(sug)) sug = sug.charAt(0).toUpperCase() + sug.slice(1);
  return sug;
}

// iOS-style autocorrect bubble above the composer.
let acTarget = null; // { start, end, word, suggestion }
let acDebounce = null;
const acIgnore = new Set(); // words dismissed this session

function hideAutocorrect() {
  const b = document.getElementById("ac-bubble");
  if (b) b.classList.add("hidden");
  acTarget = null;
}
function currentWordAtCaret() {
  const v = msgInput.value;
  const pos = msgInput.selectionStart || 0;
  const left = v.slice(0, pos).match(/[A-Za-z']+$/);
  if (!left) return null;
  const right = v.slice(pos).match(/^[A-Za-z']+/);
  const word = left[0] + (right ? right[0] : "");
  const start = pos - left[0].length;
  return { word, start, end: start + word.length };
}
function updateAutocorrect() {
  const bubble = document.getElementById("ac-bubble");
  if (!bubble) return;
  if (!getPref("chat::Autocorrect", true)) return hideAutocorrect();
  if (selectMode || composer.classList.contains("recording")) return hideAutocorrect();
  loadSpellchecker(); // kick off the dictionary load if needed
  const cw = currentWordAtCaret();
  if (!cw || cw.word.length < 3 || acIgnore.has(cw.word.toLowerCase())) return hideAutocorrect();
  const sug = suggestionFor(cw.word);
  if (!sug) return hideAutocorrect();
  acTarget = { start: cw.start, end: cw.end, word: cw.word, suggestion: sug };
  document.getElementById("ac-word").textContent = sug;
  bubble.classList.remove("hidden");
}
function scheduleAutocorrect() {
  clearTimeout(acDebounce);
  acDebounce = setTimeout(updateAutocorrect, 180);
}
function applyAutocorrect() {
  if (!acTarget) return;
  const v = msgInput.value;
  const head = v.slice(0, acTarget.start) + acTarget.suggestion;
  msgInput.value = head + v.slice(acTarget.end);
  hideAutocorrect();
  msgInput.focus();
  msgInput.setSelectionRange(head.length, head.length);
  autoGrowComposer();
  syncComposerMode();
}

// Auto-grow the message box (one line → up to a cap, then it scrolls).
function autoGrowComposer() {
  const ta = msgInput;
  ta.style.height = "auto";
  const sh = ta.scrollHeight;
  const MAX = 140;
  if (sh > MAX) {
    ta.style.height = MAX + "px";
    ta.style.overflowY = "auto"; // scroll only past the cap
  } else {
    // border-box: scrollHeight excludes the 1px top/bottom border, so add it
    // back or the last line clips and a phantom scrollbar appears.
    ta.style.height = sh + 2 + "px";
    ta.style.overflowY = "hidden";
  }
}
function applyAllSettings() {
  document.documentElement.style.setProperty("--bubble-size", Math.round(currentTextSize()) + "px");
  document.documentElement.style.setProperty("--bubble-radius", Math.round(getPref("personalization::Corner radius", 28)) + "px");
  applyTheme(getPref("theme", "System"));
  applyAccent(getPref("accent", "Blue"));
  applyFont(getPref("font", "Default"));
  applyWallpaper(getPref("wallpaper", "Default"));
  document.body.classList.toggle("bold-text", !!getPref("personalization::Bold text", false));
  document.body.classList.toggle("reduce-motion",
    !!getPref("personalization::Reduce motion", osPrefersReducedMotion()));
  document.body.classList.toggle("reduce-transparency", !!getPref("personalization::Reduce transparency", false));
  if (window.LG) LG.setSolid(!!getPref("personalization::Reduce transparency", false));
  document.body.classList.toggle("increase-contrast", !!getPref("personalization::Increase contrast", false));
  document.body.classList.toggle("big-emoji", getPref("personalization::Larger emoji", true) !== false);
  document.body.classList.toggle("compact", !!getPref("personalization::Compact mode", false));
  document.body.classList.toggle("show-times", !!getPref("chat::Show message timestamps", false));
  if (msgInput) msgInput.spellcheck = getPref("chat::Spell check", true) !== false;
  updateAutocorrect(); // reflect an Autocorrect toggle immediately
}

let settingsRoute = null; // null = main list, otherwise the open sub-page route

// Main list.
function renderSettings() {
  closeSettingsDetail();
  const acc = document.getElementById("set-account");
  acc.innerHTML = "";
  acc.appendChild(avatarNode({ name: me.username, avatar: me.avatar }, "avatar set-acc-av"));
  const info = el("div", "set-acc-info");
  const nm = el("div", "set-name");
  nm.textContent = me.username;
  const hd = el("div", "set-sub");
  hd.textContent = "Account, profile & sign-out";
  info.appendChild(nm);
  info.appendChild(hd);
  acc.appendChild(info);
  const chev = el("span", "set-acc-chev");
  chev.innerHTML = CHEVRON_SVG;
  acc.appendChild(chev);
  acc.onclick = () => openSettingsDetail("account");

  const groupsEl = document.getElementById("settings-groups");
  groupsEl.innerHTML = "";
  SET_GROUPS.forEach((g) => {
    const lbl = el("div", "set-group-label");
    lbl.textContent = g.label;
    groupsEl.appendChild(lbl);
    const card = el("div", "set-group");
    g.items.forEach((it) => card.appendChild(setListRow(it)));
    groupsEl.appendChild(card);
  });
}

function setListRow(it) {
  const row = el("div", "set-row");
  const tile = el("span", "set-tile");
  tile.style.setProperty("--tile", it.color);
  tile.innerHTML = SET_ICONS[it.icon] || "";
  row.appendChild(tile);
  const t = el("div", "set-row-title");
  t.textContent = it.title;
  row.appendChild(t);
  const chev = el("span", "set-row-chev");
  chev.innerHTML = CHEVRON_SVG;
  row.appendChild(chev);
  row.addEventListener("click", () => openSettingsDetail(it.route));
  return row;
}

// ── Detail sub-pages ──
// ── Notifications chevron rows → option sub-pages ──
const SOUND_OPTIONS = [
  { label: "Chime", file: "notification_1" },
  { label: "Note", file: "notification_2" },
  { label: "Beacon", file: "notification_3" },
  { label: "None", file: "" },
];
const RINGTONE_OPTIONS = [
  { label: "Classic", file: "ringtone" },
  { label: "Chime", file: "notification_1" },
  { label: "Note", file: "notification_2" },
  { label: "Beacon", file: "notification_3" },
  { label: "None", file: "" },
];
const QUIET_RANGES = [
  { label: "10 PM – 7 AM", start: 22, end: 7 },
  { label: "11 PM – 8 AM", start: 23, end: 8 },
  { label: "12 AM – 6 AM", start: 0, end: 6 },
  { label: "9 PM – 9 AM", start: 21, end: 9 },
];
// Each chevron (nav) row that has a spec here opens a picker sub-page.
const SETTING_OPTIONS = {
  "notifications::Alert Style": { options: ["Banners", "Alerts", "None"], default: "Banners" },
  "notifications::Show Previews": { options: ["Always", "When Unlocked", "Never"], default: "When Unlocked" },
  "notifications::Notification sound": { options: SOUND_OPTIONS, default: "Chime", sound: true },
  "notifications::Ringtone": { options: RINGTONE_OPTIONS, default: "Classic", sound: true },
  "notifications::Quiet hours schedule": { options: QUIET_RANGES, default: "10 PM – 7 AM" },
};
function optFile(opts, label) { const o = opts.find((x) => x.label === label); return o ? o.file : null; }
function notifSoundFile() {
  const f = optFile(SOUND_OPTIONS, getPref("notifications::Notification sound", "Chime"));
  return f == null ? "notification_1" : f; // "" = None (silent)
}
function ringtoneFile() {
  const f = optFile(RINGTONE_OPTIONS, getPref("notifications::Ringtone", "Classic"));
  return f == null ? "ringtone" : f;
}
function showPreviewsOn() { return getPref("notifications::Show Previews", "When Unlocked") !== "Never"; }
function inQuietHours() {
  if (!getPref("notifications::Quiet hours", false)) return false;
  const r = QUIET_RANGES.find((x) => x.label === getPref("notifications::Quiet hours schedule", "10 PM – 7 AM"));
  if (!r) return false;
  const h = new Date().getHours();
  return r.start <= r.end ? h >= r.start && h < r.end : h >= r.start || h < r.end;
}

let settingsOption = null; // {route,title} while on an option sub-page, else null
function openOptionPage(route, title) {
  const key = route + "::" + title;
  const spec = SETTING_OPTIONS[key];
  if (!spec) return;
  settingsOption = { route, title };
  settingsSlide("settings-detail");
  document.getElementById("sd-searchwrap").classList.add("hidden");
  document.getElementById("sd-title").textContent = title;
  const body = document.getElementById("sd-body");
  body.innerHTML = "";
  body.scrollTop = 0;
  const grp = el("div", "set-group");
  const cur = getPref(key, spec.default);
  spec.options.forEach((o) => {
    const label = typeof o === "string" ? o : o.label;
    const file = typeof o === "object" ? o.file : "";
    const row = el("div", "sc-row sc-nav");
    const t = el("div", "sc-title");
    t.textContent = label;
    t.style.flex = "1";
    row.appendChild(t);
    const check = el("span", "sc-check");
    check.innerHTML = label === cur ? SEL_CHECK_SVG : "";
    row.appendChild(check);
    row.addEventListener("click", () => {
      setPref(key, label);
      grp.querySelectorAll(".sc-check").forEach((c) => (c.innerHTML = ""));
      check.innerHTML = SEL_CHECK_SVG;
      if (spec.sound && file) { try { new Audio("/sounds/" + file + ".wav").play().catch(() => {}); } catch (_) {} } // preview
    });
    grp.appendChild(row);
  });
  body.appendChild(grp);
}
// Back button: option sub-page → its detail page; Plus page → Account (it is
// reached from there, so the list would be a level too far); detail → the list.
// Page changes slide like Android's settings: forward comes in from the right,
// Back from the left. settingsBack() marks its navigation as "back".
let settingsNavBack = false;
function settingsSlide(id) {
  const node = document.getElementById(id);
  if (!node) return;
  const cls = settingsNavBack ? "sd-slide-back" : "sd-slide-fwd";
  node.classList.remove("sd-slide-back", "sd-slide-fwd");
  void node.offsetWidth; // restart the animation
  node.classList.add(cls);
  node.addEventListener("animationend", () => node.classList.remove(cls), { once: true });
}
function settingsBack() {
  settingsNavBack = true;
  try { settingsBackInner(); } finally { settingsNavBack = false; }
}
function settingsBackInner() {
  if (settingsOption) {
    const route = settingsOption.route;
    settingsOption = null;
    openSettingsDetail(route);
  } else if (settingsRoute === "alline_plus") {
    openSettingsDetail("account");
  } else {
    closeSettingsDetail();
  }
}

function openSettingsDetail(route) {
  settingsRoute = route;
  settingsOption = null;
  document.getElementById("sd-body").classList.remove("plus-page");
  document.getElementById("settings-list").classList.add("hidden");
  document.getElementById("settings-detail").classList.remove("hidden");
  settingsSlide("settings-detail");
  const searchWrap = document.getElementById("sd-searchwrap");
  const search = document.getElementById("sd-search");
  search.value = "";
  const body = document.getElementById("sd-body");
  body.scrollTop = 0;

  if (route === "account") { searchWrap.classList.add("hidden"); renderAccountPage(); return; }
  if (route === "devices") { searchWrap.classList.add("hidden"); renderDevicesPage(); return; }
  if (route === "storage") { searchWrap.classList.add("hidden"); renderStoragePage(); return; }

  const page = SET_PAGES[route];
  if (!page) {
    searchWrap.classList.add("hidden");
    document.getElementById("sd-title").textContent = route;
    body.innerHTML = "";
    const e = el("div", "sd-none");
    e.textContent = "Coming soon";
    body.appendChild(e);
    return;
  }
  document.getElementById("sd-title").textContent = page.title;
  searchWrap.classList.remove("hidden");
  search.placeholder = "Search " + page.title;
  renderSettingsBody(route, "");
}

function closeSettingsDetail() {
  settingsRoute = null;
  settingsOption = null;
  document.getElementById("sd-body").classList.remove("plus-page");
  document.getElementById("settings-detail").classList.add("hidden");
  document.getElementById("settings-list").classList.remove("hidden");
  settingsSlide("settings-list");
}

function renderSettingsBody(route, query) {
  const page = SET_PAGES[route];
  const body = document.getElementById("sd-body");
  body.innerHTML = "";
  const q = (query || "").trim().toLowerCase();
  let sections = page.sections;
  if (q) {
    sections = sections
      .map((s) => ({
        header: s.header,
        controls: s.controls.filter(
          (c) =>
            c.title.toLowerCase().includes(q) ||
            (c.type === "para" && c.body.toLowerCase().includes(q))
        ),
      }))
      .filter((s) => s.controls.length);
  }
  if (q && sections.length === 0) {
    const none = el("div", "sd-none");
    none.textContent = "No settings match “" + query.trim() + "”";
    body.appendChild(none);
    return;
  }
  sections.forEach((s) => {
    if (s.header) {
      const h = el("div", "set-group-label");
      h.textContent = s.header;
      body.appendChild(h);
    }
    const card = el("div", "set-group");
    s.controls.forEach((c) => card.appendChild(controlRow(route, c)));
    body.appendChild(card);
  });
}

// Some rows on the Privacy page control the very same preference as their
// Chat-Settings twin, so they share one storage key (no duplicate state).
const SHARED_PREF = {
  "privacy::Read receipts": "chat::Read receipts",
  "privacy::Link previews": "chat::Link previews",
};
function prefKeyFor(route, title) {
  return SHARED_PREF[route + "::" + title] || route + "::" + title;
}
// Nav rows that perform an action (open a sub-page) rather than display a value.
const NAV_ACTIONS = {
  "developer::Information": { open: () => openSettingsDetail("developer_info") },
  "developer::Create a Mini App": { open: () => openDevPortal("/create/mini-app") },
  "developer::My Mini Apps": { open: () => openDevPortal("/apps") },
  "privacy::Blocked contacts": { open: openBlockedPage, value: blockedCountLabel },
  "security::Encryption keys": { open: () => openSettingsDetail("devices") },
  "security::Linked devices": { open: () => openSettingsDetail("devices") },
  "security::Active sessions": { open: () => openSessionsModal() },
  "security::Change password": { open: () => openChangePasswordModal() },
  "notifications::Background notifications": {
    open: () => { if (window.AllineEvents) AllineEvents.openNotificationSetup(); },
    value: async () => (window.AllineEvents ? AllineEvents.notificationStatus().label : null),
  },
  // Support inbox — all feed the "Alline Advice" staff console.
  "help::Contact support": { open: () => openSupport() },
  "help::Report a problem": { open: () => openSupportCompose({ category: "Problem", title: "Report a problem" }) },
  "feedback::Report a bug": { open: () => openSupportCompose({ category: "Bug", title: "Report a bug" }) },
  "feedback::Suggest a feature": { open: () => openSupportCompose({ category: "Feature", title: "Suggest a feature" }) },
};

function controlRow(route, c) {
  // A few nav rows are real, live pickers rather than display rows.
  if (route === "developer" && c.title === "Developer Mode") return developerControl();
  if (route === "developer" && c.title === "Alline Developer+") return devPlusControl();
  if (route === "personalization" && c.title === "Appearance")
    return choiceControl("Appearance", THEMES, "theme", "System", applyTheme);
  if (route === "personalization" && c.title === "Accent Color") return accentControl();
  if (route === "personalization" && c.title === "Font")
    return choiceControl("Font", FONTS.map((f) => f.name), "font", "Default", applyFont);
  if (c.title === "Chat wallpaper" || c.title === "Chat Wallpaper") return wallpaperControl();
  // Calls & Video pickers — read by call.js's getUserMedia constraints (next call).
  if (route === "calls" && c.title === "Default camera")
    return choiceControl("Default camera", ["Front", "Back"], "calls::Default camera", "Front", function () {});
  if (route === "calls" && c.title === "Video quality")
    return choiceControl("Video quality", ["Auto", "High", "Low"], "calls::Video quality", "Auto", function () {});
  if (c.type === "glassComponents") return glassComponentsControl();
  if (c.type === "glassTune") return glassTuneControl(c);
  if (c.type === "toggle") return toggleControl(route, c);
  if (c.type === "nav") return navControl(route, c);
  if (c.type === "slider") return sliderControl(route, c);
  if (c.type === "info") return infoControl(c);
  if (c.type === "para") return paraControl(c);
  return el("div");
}

const DEV_INFO_SECTIONS = [
  Sec("WHAT IT IS", [
    Par("A workbench, not a setting",
      "Developer mode turns Alline into somewhere you can build. It exposes the " +
      "Mini Apps SDK, a live console and the tools for shipping something other " +
      "people can install \u2014 inside the app you already use."),
  ]),
  Sec("WHAT YOU CAN DO", [
    N("Build Mini Apps", "Write against the Alline SDK and run them here"),
    N("Sideload your own builds", "Load a Mini App from your machine before it is published"),
    N("Inspect the bridge", "Every API call a Mini App makes, and what it got back"),
    N("Read the permission ledger", "Exactly which permissions a Mini App asked for, and when"),
    N("Submit for review", "Send a build to Alline Advice, which approves every Mini App"),
  ]),
  Sec("THINGS TO KNOW", [
    Par("It is not a sandbox",
      "Developer tools act on your real account, your real chats and your real " +
      "contacts. A Mini App you are testing sees whatever you grant it. Do not " +
      "run code here that you would not run signed in as yourself."),
    Par("Why we asked for your password",
      "Being signed in is not enough. An unlocked session someone else walked up " +
      "to should not be able to switch this on, so enabling it asks for your " +
      "account password. Turning it back off does not."),
    Par("Every Mini App is reviewed",
      "There is no self-publish path. A build you submit goes to Alline Advice, " +
      "which approves the manifest and the permissions it declares before anyone " +
      "else can install it."),
  ]),
  Sec("REFERENCE", [
    Inf("SDK version", "0.1.0"),
    Inf("Manifest", "alline.json"),
    Inf("Entry point", "app.js"),
  ]),
];

// Off: the argument. On: the tools, with the prose one tap away.
const DEV_SECTIONS_OFF = [Sec(null, [N("Developer Mode")])].concat(DEV_INFO_SECTIONS);
const DEV_SECTIONS_ON = [
  Sec(null, [N("Developer Mode")]),
  Sec(null, [N("Alline Developer+")]),
  Sec("BUILD", [
    N("Create a Mini App", "Upload a folder and submit it for review"),
    N("My Mini Apps", "Status, versions and installs"),
  ]),
  Sec("ABOUT", [
    N("Information", "What developer mode is, and what it can do"),
  ]),
];

// ── Developer mode ─────────────────────────────────────────────────────────
// Enabling is password-gated (see /me/verify-password); disabling is not, so a
// mistake is always one tap to undo. The flag is local — it changes what this
// client shows, and grants nothing server-side on its own.
const DEV_PREF = "developer::enabled";
function devModeOn() { return getPref(DEV_PREF, false) === true; }

// ── Alline Developer+ ──────────────────────────────────────────────────────
// The entitlement lives on the SERVER, not in localStorage, because the point of
// having it is that other things can see it — the VS Code extension asks
// /dev/v1/status for the same flag before it unlocks LIVE preview.
const DEV_PLUS_BENEFITS = [
  "LIVE preview in your IDE",
  "Extended API usage and higher limits",
  "Monetization from Mini Apps",
  "Analytics dashboard",
  "Private Mini Apps",
  "Access to beta features",
];
let devPlusActive = null;   // null = not asked yet

async function refreshDevPlus() {
  try {
    const r = await API.get("/dev/v1/status?userId=" + encodeURIComponent(me.id));
    devPlusActive = r && r.developer === true;
  } catch (e) {
    devPlusActive = false;
  }
  return devPlusActive;
}

function devPlusControl() {
  const wrap = el("div", "dev-ctl dvp");
  const head = el("div", "dev-ctl-head");
  const title = el("div", "dev-ctl-title");
  title.textContent = "Alline Developer+";
  const price = el("span", "dvp-price");
  price.textContent = "$19.99/mo";
  const state = el("span", "dev-pill" + (devPlusActive ? " on" : ""));
  state.textContent = devPlusActive === null ? "…" : devPlusActive ? "Active" : "Off";
  head.appendChild(title);
  head.appendChild(price);
  head.appendChild(state);
  wrap.appendChild(head);

  const list = el("div", "dvp-list");
  DEV_PLUS_BENEFITS.forEach(function (b) {
    const row = el("div", "dvp-item");
    row.textContent = b;
    list.appendChild(row);
  });
  wrap.appendChild(list);

  const btn = el("button", "dev-btn" + (devPlusActive ? " off" : ""));
  btn.type = "button";
  btn.textContent = devPlusActive ? "Turn off Developer+" : "Activate Developer+";
  btn.addEventListener("click", async function () {
    btn.disabled = true;
    btn.textContent = "Working…";
    try {
      const r = await API.postAuth("/dev/v1/subscribe", { active: !devPlusActive });
      devPlusActive = r && r.developer === true;
      renderSettingsBody("developer", "");
      toast(devPlusActive
        ? "Developer+ active — LIVE preview unlocked in VS Code"
        : "Developer+ turned off");
    } catch (e) {
      btn.disabled = false;
      btn.textContent = "Activate Developer+";
      toast((e && e.message) || "Couldn't change your subscription");
    }
  });
  wrap.appendChild(btn);

  // Say plainly that no money changed hands. A test switch that looks like a
  // real purchase is how someone ends up believing they have paid for something.
  const note = el("div", "dvp-note");
  note.textContent =
    "Testing build: activating takes no payment. Billing isn't wired up yet, " +
    "so this is here to exercise the benefits.";
  wrap.appendChild(note);

  // First paint has no answer yet; ask, then redraw once.
  if (devPlusActive === null) {
    refreshDevPlus().then(function () { renderSettingsBody("developer", ""); });
  }
  return wrap;
}

// ── Developer portal ───────────────────────────────────────────────────────
// Publishing lives on developer.allinechat.com, which cannot read this host's session
// cookie. The server mints a single-use code that the portal trades for its own
// session; it expires in 90 seconds and is stripped from the URL on arrival, so
// nothing durable is ever exposed in an address bar, a history entry or a
// Referer header.
const DEV_PORTAL = "https://developer.allinechat.com";

async function openDevPortal(path) {
  const tab = window.open("", "_blank");   // opened in the click, or the popup blocker eats it
  try {
    const r = await API.post("/dev/v1/handoff", {});
    const url = DEV_PORTAL + path + "?c=" + encodeURIComponent(r.code);
    if (tab) tab.location = url;
    else location.href = url;
  } catch (e) {
    if (tab) tab.close();
    toast("Couldn't open the developer portal: " + (e.message || "unknown error"));
  }
}

// ── Create a Mini App ──────────────────────────────────────────────────────
// Everything here is real client-side work: the folder is read, alline.json is
// parsed and validated, and the images are held as data URLs. What does NOT
// exist yet is the review intake endpoint, so Submit saves a draft locally and
// says so rather than pretending to upload.
const MINI_APP_CATEGORIES = [
  "Utilities", "Productivity", "Social", "Games", "Entertainment",
  "Education", "Developer Tools", "Finance", "Health & Fitness",
  "Photo & Video", "Music", "News",
];
const MINI_APP_DRAFT_KEY = "developer::miniAppDraft";

function readAsDataURL(file) {
  return new Promise(function (resolve, reject) {
    const r = new FileReader();
    r.onload = function () { resolve(r.result); };
    r.onerror = function () { reject(r.error || new Error("Could not read file")); };
    r.readAsDataURL(file);
  });
}
function readAsText(file) {
  return new Promise(function (resolve, reject) {
    const r = new FileReader();
    r.onload = function () { resolve(String(r.result || "")); };
    r.onerror = function () { reject(r.error || new Error("Could not read file")); };
    r.readAsText(file);
  });
}
/** Path inside the picked folder, with the folder's own name stripped. */
function relPath(f) {
  const p = f.webkitRelativePath || f.name;
  const i = p.indexOf("/");
  return i < 0 ? p : p.slice(i + 1);
}

function openMiniAppComposer() {
  const overlay = el("div", "confirm-overlay dev-overlay");
  const modal = el("div", "dev-modal mac-modal");

  const head = el("div", "mac-head");
  const h = el("div", "mac-title");
  h.textContent = "Upload your folder here";
  const sub = el("div", "mac-sub");
  sub.textContent = "The folder must contain alline.json and the entry file it names.";
  head.appendChild(h);
  head.appendChild(sub);
  modal.appendChild(head);

  // ── Folder drop zone ──
  const drop = el("div", "mac-drop");
  const dropIcon = el("div", "mac-drop-icon");
  dropIcon.innerHTML = sfIcon("folderFill");
  const dropText = el("div", "mac-drop-text");
  dropText.textContent = "Choose a folder…";
  const dropHint = el("div", "mac-drop-hint");
  dropHint.textContent = "Nothing leaves your device until you submit.";
  drop.appendChild(dropIcon);
  drop.appendChild(dropText);
  drop.appendChild(dropHint);
  modal.appendChild(drop);

  const folderInput = document.createElement("input");
  folderInput.type = "file";
  folderInput.webkitdirectory = true;
  folderInput.multiple = true;
  folderInput.className = "hidden";
  modal.appendChild(folderInput);
  drop.addEventListener("click", function () { folderInput.click(); });

  const manifestBox = el("div", "mac-manifest hidden");
  modal.appendChild(manifestBox);

  // ── Logo ──
  const logoField = macField(modal, "App logo", "One square image, 512×512 or larger.");
  const logoRow = el("div", "mac-logo-row");
  const logoThumb = el("div", "mac-logo-thumb");
  logoThumb.textContent = "—";
  const logoBtn = el("button", "mac-file-btn");
  logoBtn.type = "button";
  logoBtn.textContent = "Choose image";
  const logoInput = document.createElement("input");
  logoInput.type = "file";
  logoInput.accept = "image/*";
  logoInput.className = "hidden";
  logoRow.appendChild(logoThumb);
  logoRow.appendChild(logoBtn);
  logoRow.appendChild(logoInput);
  logoField.appendChild(logoRow);
  logoBtn.addEventListener("click", function () { logoInput.click(); });

  // ── Banners ──
  const bannerField = macField(modal, "Preview banners", "Up to 5 screenshots, shown on your store page.");
  const bannerStrip = el("div", "mac-banners");
  const bannerBtn = el("button", "mac-file-btn");
  bannerBtn.type = "button";
  bannerBtn.textContent = "Add screenshots";
  const bannerInput = document.createElement("input");
  bannerInput.type = "file";
  bannerInput.accept = "image/*";
  bannerInput.multiple = true;
  bannerInput.className = "hidden";
  bannerField.appendChild(bannerStrip);
  bannerField.appendChild(bannerBtn);
  bannerField.appendChild(bannerInput);
  bannerBtn.addEventListener("click", function () { bannerInput.click(); });

  // ── Description ──
  const descField = macField(modal, "Description", "What it does, in the words a stranger would use.");
  const desc = document.createElement("textarea");
  desc.className = "mac-textarea";
  desc.rows = 4;
  desc.placeholder = "Describe your Mini App…";
  descField.appendChild(desc);
  const descCount = el("div", "mac-count");
  descCount.textContent = "0 / 40 minimum";
  descField.appendChild(descCount);
  desc.addEventListener("input", function () {
    const n = desc.value.trim().length;
    descCount.textContent = n < 40 ? n + " / 40 minimum" : n + " characters";
    descCount.classList.toggle("ok", n >= 40);
  });

  // ── Category ──
  const catField = macField(modal, "Category", "Where it appears in Discover.");
  const cats = el("div", "mac-cats");
  let category = "";
  MINI_APP_CATEGORIES.forEach(function (c) {
    const b = el("button", "mac-cat");
    b.type = "button";
    b.textContent = c;
    b.addEventListener("click", function () {
      category = c;
      cats.querySelectorAll(".mac-cat").forEach(function (x) { x.classList.remove("sel"); });
      b.classList.add("sel");
    });
    cats.appendChild(b);
  });
  catField.appendChild(cats);

  // ── State ──
  let manifest = null;
  let fileCount = 0;
  let logoData = null;
  let banners = [];

  folderInput.addEventListener("change", async function () {
    const files = Array.from(folderInput.files || []);
    if (!files.length) return;
    fileCount = files.length;
    manifest = null;
    manifestBox.classList.remove("hidden", "bad");
    manifestBox.textContent = "Reading…";

    const byPath = {};
    files.forEach(function (f) { byPath[relPath(f)] = f; });
    const mf = byPath["alline.json"];
    if (!mf) {
      macManifestError(manifestBox, "No alline.json at the top level of that folder.");
      return;
    }
    let parsed;
    try {
      parsed = JSON.parse(await readAsText(mf));
    } catch (e) {
      macManifestError(manifestBox, "alline.json is not valid JSON.");
      return;
    }
    const missing = ["id", "name", "version", "entry"].filter(function (k) { return !parsed[k]; });
    if (missing.length) {
      macManifestError(manifestBox, "alline.json is missing: " + missing.join(", ") + ".");
      return;
    }
    if (!byPath[parsed.entry]) {
      macManifestError(manifestBox, 'Entry file "' + parsed.entry + '" is not in the folder.');
      return;
    }
    manifest = parsed;
    manifestBox.innerHTML = "";
    manifestBox.appendChild(macKV("Name", parsed.name));
    manifestBox.appendChild(macKV("ID", parsed.id));
    manifestBox.appendChild(macKV("Version", parsed.version + " · SDK " + (parsed.sdk || "?")));
    manifestBox.appendChild(macKV("Entry", parsed.entry));
    manifestBox.appendChild(macKV("Permissions",
      (parsed.permissions && parsed.permissions.length) ? parsed.permissions.join(", ") : "None"));
    manifestBox.appendChild(macKV("Files", String(files.length)));
    dropText.textContent = parsed.name;
    dropHint.textContent = files.length + " files ready";
    drop.classList.add("ok");
    if (!category && parsed.category && MINI_APP_CATEGORIES.indexOf(parsed.category) >= 0) {
      const hit = Array.from(cats.querySelectorAll(".mac-cat")).find(function (x) {
        return x.textContent === parsed.category;
      });
      if (hit) hit.click();
    }
    if (!desc.value && parsed.description) {
      desc.value = parsed.description;
      desc.dispatchEvent(new Event("input"));
    }
  });

  logoInput.addEventListener("change", async function () {
    const f = (logoInput.files || [])[0];
    if (!f) return;
    logoData = await readAsDataURL(f);
    logoThumb.textContent = "";
    logoThumb.style.backgroundImage = 'url("' + logoData + '")';
    logoThumb.classList.add("set");
    logoBtn.textContent = "Replace image";
  });

  bannerInput.addEventListener("change", async function () {
    const picked = Array.from(bannerInput.files || []);
    for (const f of picked) {
      if (banners.length >= 5) break;
      banners.push(await readAsDataURL(f));
    }
    renderBanners();
    bannerInput.value = "";
  });
  function renderBanners() {
    bannerStrip.innerHTML = "";
    banners.forEach(function (src, i) {
      const cell = el("div", "mac-banner");
      cell.style.backgroundImage = 'url("' + src + '")';
      const x = el("button", "mac-banner-x");
      x.type = "button";
      x.innerHTML = "&times;";
      x.addEventListener("click", function () { banners.splice(i, 1); renderBanners(); });
      cell.appendChild(x);
      bannerStrip.appendChild(cell);
    });
    bannerBtn.textContent = banners.length ? "Add more (" + banners.length + "/5)" : "Add screenshots";
    bannerBtn.disabled = banners.length >= 5;
  }

  // ── Actions ──
  const err = el("div", "mac-err hidden");
  modal.appendChild(err);

  const actions = el("div", "mac-actions");
  const cancel = el("button", "confirm-btn confirm-cancel");
  cancel.type = "button";
  cancel.textContent = "Cancel";
  const submit = el("button", "dev-cta mac-submit");
  submit.type = "button";
  submit.textContent = "Submit for review";
  actions.appendChild(cancel);
  actions.appendChild(submit);
  modal.appendChild(actions);

  const foot = el("div", "dev-foot");
  foot.textContent =
    "Every Mini App is reviewed by Alline Advice before anyone can install it.";
  modal.appendChild(foot);

  submit.addEventListener("click", function () {
    const problems = [];
    if (!manifest) problems.push("a folder with a valid alline.json");
    if (!logoData) problems.push("an app logo");
    if (!banners.length) problems.push("at least one preview banner");
    if (desc.value.trim().length < 40) problems.push("a description of at least 40 characters");
    if (!category) problems.push("a category");
    if (problems.length) {
      err.classList.remove("hidden");
      err.textContent = "Still needed: " + problems.join(", ") + ".";
      err.scrollIntoView({ block: "nearest", behavior: "smooth" });
      return;
    }
    // Keep the work. Data URLs for five screenshots can exceed the localStorage
    // quota, so a failure here must not look like a failed submission.
    // setPref() swallows its own exceptions, so calling it here would report
    // success even when the write failed. Write directly to see the error.
    let saved = true;
    try {
      localStorage.setItem("set:" + MINI_APP_DRAFT_KEY, JSON.stringify({
        id: manifest.id,
        name: manifest.name,
        version: manifest.version,
        entry: manifest.entry,
        permissions: manifest.permissions || [],
        fileCount: fileCount,
        category: category,
        description: desc.value.trim(),
        logo: logoData,
        banners: banners,
        savedAt: Date.now(),
      }));
    } catch (e) {
      saved = false;
    }
    close();
    confirmDialog({
      title: "Not submitted yet",
      body: manifest.name + " checks out — manifest, entry file, logo, " +
        banners.length + " banner" + (banners.length === 1 ? "" : "s") +
        ", description and category are all valid. Review intake isn't wired up " +
        "yet, so there is nowhere to send it. " +
        (saved ? "Your draft is saved on this device."
               : "The draft was too large to save locally, so keep the folder handy."),
      confirmLabel: "Got it",
      cancelLabel: "Close",
    });
  });

  overlay.appendChild(modal);
  document.body.appendChild(overlay);
  requestAnimationFrame(function () { overlay.classList.add("show"); });

  let done = false;
  function close() {
    if (done) return;
    done = true;
    overlay.classList.remove("show");
    document.removeEventListener("keydown", onKey, true);
    setTimeout(function () { overlay.remove(); }, 200);
  }
  function onKey(e) { if (e.key === "Escape") { e.preventDefault(); close(); } }
  cancel.addEventListener("click", close);
  overlay.addEventListener("mousedown", function (e) { if (e.target === overlay) close(); });
  document.addEventListener("keydown", onKey, true);
}

function macField(parent, label, hint) {
  const f = el("div", "mac-field");
  const l = el("div", "mac-label");
  l.textContent = label;
  f.appendChild(l);
  if (hint) {
    const hh = el("div", "mac-hint");
    hh.textContent = hint;
    f.appendChild(hh);
  }
  parent.appendChild(f);
  return f;
}
function macKV(k, v) {
  const row = el("div", "mac-kv");
  const kk = el("span", "mac-k");
  kk.textContent = k;
  const vv = el("span", "mac-v");
  vv.textContent = v;
  row.appendChild(kk);
  row.appendChild(vv);
  return row;
}
function macManifestError(box, msg) {
  box.classList.add("bad");
  box.textContent = msg;
}

function developerControl() {
  const wrap = el("div", "dev-ctl");
  const on = devModeOn();

  const head = el("div", "dev-ctl-head");
  const title = el("div", "dev-ctl-title");
  title.textContent = "Developer Mode";
  const state = el("span", "dev-pill" + (on ? " on" : ""));
  state.textContent = on ? "On" : "Off";
  head.appendChild(title);
  head.appendChild(state);
  wrap.appendChild(head);

  const sub = el("div", "dev-ctl-sub");
  sub.textContent = on
    ? "Developer tools are available on this device."
    : "Requires your account password.";
  wrap.appendChild(sub);

  const btn = el("button", "dev-btn" + (on ? " off" : ""));
  btn.type = "button";
  btn.textContent = on ? "Turn off Developer Mode" : "Enable Developer Mode";
  btn.addEventListener("click", async () => {
    if (devModeOn()) {
      setPref(DEV_PREF, false);
      renderSettingsBody("developer", "");
      toast("Developer mode off");
      return;
    }
    const pw = await promptDialog({
      title: "Confirm your password",
      hint: "Enabling developer mode needs your account password.",
      placeholder: "Account password",
      type: "password",
      confirmLabel: "Enable",
    });
    if (!pw) return;
    btn.disabled = true;
    btn.textContent = "Checking\u2026";
    try {
      await API.postAuth("/me/verify-password", { password: pw });
      setPref(DEV_PREF, true);
      renderSettingsBody("developer", "");
      showDeveloperUpsell();
    } catch (e) {
      btn.disabled = false;
      btn.textContent = "Enable Developer Mode";
      toast(e && e.message ? e.message : "Wrong password");
    }
  });
  wrap.appendChild(btn);
  return wrap;
}

// The pitch shown once developer mode is live. Real benefits only; plans are
// bought on developer.allinechat.com, where the CTA goes.
const DEV_BENEFITS = [
  ["Extended API usage", "50x the free allowance on Developer+, 5x more on Pro, 20x more on Max"],
  ["Live preview and debug builds", "Your Mini App beside your editor, and on your own phone"],
  ["Analytics dashboard", "Opens and installs for every app you ship"],
  ["Private Mini Apps", "Ship to your team or your customers, not the public store"],
  ["Priority review", "Pro and Max submissions go to the front of the queue"],
  ["Alline Plus included", "512 GB with Developer Pro, 1 TB with Developer Max"],
];

function showDeveloperUpsell() {
  const overlay = el("div", "confirm-overlay dev-overlay");
  const modal = el("div", "dev-modal");

  const hero = el("div", "dev-hero");
  const kicker = el("div", "dev-kicker");
  kicker.textContent = "ALLINE DEVELOPER";
  const h = el("div", "dev-title");
  h.textContent = "Start like a professional with Alline Developer";
  const price = el("div", "dev-price");
  const amt = el("span", "dev-amt");
  amt.textContent = "from $19.99";
  const per = el("span", "dev-per");
  per.textContent = "/month";
  price.appendChild(amt);
  price.appendChild(per);
  hero.appendChild(kicker);
  hero.appendChild(h);
  hero.appendChild(price);
  modal.appendChild(hero);

  const list = el("div", "dev-benefits");
  DEV_BENEFITS.forEach(function (b) {
    const row = el("div", "dev-benefit");
    const tick = el("span", "dev-tick");
    tick.innerHTML = sfIcon("check");
    const main = el("div", "dev-benefit-main");
    const bt = el("div", "dev-benefit-title");
    bt.textContent = b[0];
    const bs = el("div", "dev-benefit-sub");
    bs.textContent = b[1];
    main.appendChild(bt);
    main.appendChild(bs);
    row.appendChild(tick);
    row.appendChild(main);
    list.appendChild(row);
  });
  modal.appendChild(list);

  const cta = el("button", "dev-cta");
  cta.type = "button";
  cta.textContent = "See the plans";
  cta.addEventListener("click", function () {
    window.open("https://developer.allinechat.com/pricing", "_blank", "noopener");
  });
  modal.appendChild(cta);

  const foot = el("div", "dev-foot");
  foot.textContent =
    "Developer mode is already on \u2014 building and publishing are free. " +
    "A plan adds the tooling, the headroom and priority review.";
  modal.appendChild(foot);

  const skip = el("button", "dev-skip");
  skip.type = "button";
  skip.textContent = "Not now";
  modal.appendChild(skip);

  overlay.appendChild(modal);
  document.body.appendChild(overlay);
  requestAnimationFrame(function () { overlay.classList.add("show"); });

  let done = false;
  function close() {
    if (done) return;
    done = true;
    overlay.classList.remove("show");
    document.removeEventListener("keydown", onKey, true);
    setTimeout(function () { overlay.remove(); }, 200);
  }
  function onKey(e) { if (e.key === "Escape") { e.preventDefault(); close(); } }
  skip.addEventListener("click", close);
  overlay.addEventListener("mousedown", function (e) { if (e.target === overlay) close(); });
  document.addEventListener("keydown", onKey, true);
}

function accentControl() {
  const wrap = el("div", "sc-accent");
  const head = el("div", "sc-title");
  head.textContent = "Accent Color";
  wrap.appendChild(head);
  const row = el("div", "sc-swatches");
  const current = getPref("accent", "Blue");
  ACCENTS.forEach((a) => {
    const sw = el("button", "sc-sw" + (a.name === current ? " sel" : ""));
    sw.type = "button";
    sw.style.background = a.hex;
    sw.title = a.name;
    sw.addEventListener("click", () => {
      setPref("accent", a.name);
      applyAccent(a.name);
      row.querySelectorAll(".sc-sw").forEach((s) => s.classList.remove("sel"));
      sw.classList.add("sel");
    });
    row.appendChild(sw);
  });
  wrap.appendChild(row);
  return wrap;
}

// Generic labelled segmented picker (used for Font).
function choiceControl(title, options, prefKey, dflt, apply) {
  const wrap = el("div", "sc-accent");
  const head = el("div", "sc-title");
  head.textContent = title;
  wrap.appendChild(head);
  const row = el("div", "sc-choices");
  const cur = getPref(prefKey, dflt);
  options.forEach((opt) => {
    const b = el("button", "sc-choice" + (opt === cur ? " sel" : ""));
    b.type = "button";
    b.textContent = opt;
    b.addEventListener("click", () => {
      setPref(prefKey, opt);
      apply(opt);
      row.querySelectorAll(".sc-choice").forEach((x) => x.classList.remove("sel"));
      b.classList.add("sel");
    });
    row.appendChild(b);
  });
  wrap.appendChild(row);
  return wrap;
}

// Wallpaper picker — swatches preview each background.
function wallpaperControl() {
  const wrap = el("div", "sc-accent");
  const head = el("div", "sc-title");
  head.textContent = "Chat wallpaper";
  wrap.appendChild(head);
  const row = el("div", "sc-swatches");
  const cur = getPref("wallpaper", "Default");
  WALLPAPERS.forEach((w) => {
    const sw = el("button", "sc-sw sc-wp" + (w.name === cur ? " sel" : ""));
    sw.type = "button";
    sw.style.background = w.chip;
    sw.title = w.name;
    sw.setAttribute("aria-label", w.name + " wallpaper");
    sw.addEventListener("click", () => {
      setPref("wallpaper", w.name);
      applyWallpaper(w.name);
      row.querySelectorAll(".sc-sw").forEach((s) => s.classList.remove("sel"));
      sw.classList.add("sel");
    });
    row.appendChild(sw);
  });
  wrap.appendChild(row);
  return wrap;
}

function toggleControl(route, c) {
  const row = el("div", "sc-row");
  const main = el("div", "sc-main");
  const t = el("div", "sc-title");
  t.textContent = c.title;
  main.appendChild(t);
  if (c.subtitle) {
    const s = el("div", "sc-sub" + (c.warn ? " warn" : ""));
    s.textContent = c.subtitle;
    main.appendChild(s);
  }
  row.appendChild(main);
  const key = prefKeyFor(route, c.title);
  let on = getPref(key, c.def);
  const sw = el("span", "s-switch" + (on ? " on" : ""));
  sw.appendChild(el("span", "s-switch-knob"));
  row.appendChild(sw);
  row.addEventListener("click", () => {
    on = !on;
    sw.classList.toggle("on", on);
    setPref(key, on);
    applyAllSettings(); // live-apply appearance toggles; others are read at use-time
    if (c.title === "24-hour time") renderCurrent(); // reformat chat-list times now
  });
  return row;
}

function navControl(route, c) {
  const row = el("div", "sc-row sc-nav");
  const main = el("div", "sc-main");
  const t = el("div", "sc-title");
  t.textContent = c.title;
  main.appendChild(t);
  if (c.subtitle) {
    const s = el("div", "sc-sub");
    s.textContent = c.subtitle;
    main.appendChild(s);
  }
  row.appendChild(main);
  // A chevron row with a registered spec opens an option sub-page and shows
  // its persisted value; an action row opens a custom sub-page; otherwise it's
  // a plain display row.
  const key = route + "::" + c.title;
  const spec = SETTING_OPTIONS[key];
  const action = NAV_ACTIONS[key];
  const val = spec ? getPref(key, spec.default) : c.value;
  const v = el("div", "sc-val");
  if (val) v.textContent = val;
  row.appendChild(v);
  const chev = el("span", "sc-chev");
  chev.innerHTML = CHEVRON_SVG;
  row.appendChild(chev);
  if (spec) {
    row.addEventListener("click", () => openOptionPage(route, c.title));
  } else if (action) {
    row.style.cursor = "pointer";
    row.addEventListener("click", action.open);
    if (action.value) action.value().then((txt) => { if (txt != null) v.textContent = txt; }).catch(() => {});
  }
  return row;
}

// Blocked-contacts sub-page (Privacy → Blocked contacts).
async function blockedCountLabel() {
  try {
    const r = await API.get("/blocked");
    const n = Array.isArray(r.blocked) ? r.blocked.length : 0;
    return n ? String(n) : "None";
  } catch (_) { return null; }
}
async function openBlockedPage() {
  settingsOption = { route: "privacy", title: "Blocked contacts" };
  document.getElementById("sd-searchwrap").classList.add("hidden");
  document.getElementById("sd-title").textContent = "Blocked contacts";
  const body = document.getElementById("sd-body");
  body.innerHTML = "";
  body.scrollTop = 0;
  const grp = el("div", "set-group");
  body.appendChild(grp);
  const loading = el("div", "sd-none");
  loading.textContent = "Loading…";
  grp.appendChild(loading);
  try {
    const r = await API.get("/blocked");
    const list = Array.isArray(r.blocked) ? r.blocked : [];
    grp.innerHTML = "";
    if (!list.length) {
      const e = el("div", "sd-none");
      e.textContent = "You haven't blocked anyone.";
      grp.appendChild(e);
      return;
    }
    list.forEach((u) => grp.appendChild(blockedRow(u, grp)));
  } catch (_) {
    grp.innerHTML = "";
    const e = el("div", "sd-none");
    e.textContent = "Couldn't load blocked contacts.";
    grp.appendChild(e);
  }
}
function blockedRow(username, grp) {
  const row = el("div", "sc-row");
  row.appendChild(avatarNode({ name: username }, "avatar blk-av"));
  const main = el("div", "sc-main");
  const t = el("div", "sc-title");
  t.textContent = username;
  main.appendChild(t);
  row.appendChild(main);
  const btn = el("button", "blk-unblock");
  btn.type = "button";
  btn.textContent = "Unblock";
  btn.addEventListener("click", async () => {
    btn.disabled = true;
    try {
      await API.postAuth("/unblock", { targetUsername: username });
      row.remove();
      if (!grp.querySelector(".sc-row")) {
        const e = el("div", "sd-none");
        e.textContent = "You haven't blocked anyone.";
        grp.appendChild(e);
      }
    } catch (_) {
      btn.disabled = false;
      toast("Couldn't unblock");
    }
  });
  row.appendChild(btn);
  return row;
}

function sliderControl(route, c) {
  const wrap = el("div", "sc-srow");
  const head = el("div", "sc-shead");
  const t = el("div", "sc-title");
  t.textContent = c.title;
  const key = route + "::" + c.title;
  let val = getPref(key, c.def);
  const v = el("div", "sc-sval");
  v.textContent = fmtSlider(val, c.suffix);
  head.appendChild(t);
  head.appendChild(v);
  wrap.appendChild(head);
  const inp = document.createElement("input");
  inp.type = "range";
  inp.className = "s-range";
  inp.min = c.min;
  inp.max = c.max;
  inp.step = c.suffix === "x" ? 0.1 : 1;
  inp.value = val;
  paintRange(inp);
  inp.addEventListener("input", () => {
    val = parseFloat(inp.value);
    v.textContent = fmtSlider(val, c.suffix);
    setPref(key, val);
    if (c.title === "Message text size" || c.title === "Text size") {
      document.documentElement.style.setProperty("--bubble-size", Math.round(val) + "px");
    }
    if (c.title === "Corner radius") {
      document.documentElement.style.setProperty("--bubble-radius", Math.round(val) + "px");
      refreshTailBubbles();
    }
  });
  wrap.appendChild(inp);
  return wrap;
}

/** Paints a range's fill up to its value (the rail's blue part). */
function paintRange(inp) {
  const min = parseFloat(inp.min) || 0, max = parseFloat(inp.max) || 100;
  const f = max > min ? (parseFloat(inp.value) - min) / (max - min) : 0;
  inp.style.setProperty("--fill", (Math.max(0, Math.min(1, f)) * 100).toFixed(2) + "%");
}
document.addEventListener("input", (e) => {
  if (e.target && e.target.type === "range") paintRange(e.target);
});

/** Components: Liquid Glass / Floating (soon, as on Android) / Flat. */
function glassComponentsControl() {
  const wrap = el("div");
  const seg = el("div", "lg-comp");
  [["glass", "Liquid Glass"], ["floating", "Floating"], ["flat", "Flat"]].forEach(([v, label]) => {
    const b = el("button");
    b.type = "button";
    b.dataset.v = v;
    b.textContent = label;
    if (v === "floating") { b.disabled = true; const soon = el("small"); soon.textContent = "SOON"; b.appendChild(soon); }
    else b.addEventListener("click", () => window.LG && LG.set({ mode: v }));
    seg.appendChild(b);
  });
  const note = el("div", "lg-note");
  wrap.appendChild(seg);
  wrap.appendChild(note);
  const sync = () => {
    if (!window.LG) return;
    const st = LG.settings;
    seg.querySelectorAll("button").forEach((b) => b.setAttribute("aria-pressed", String(b.dataset.v === st.mode)));
    const solid = !!getPref("personalization::Reduce transparency", false);
    note.textContent = solid ? "Reduce transparency is on, so glass is drawn flat."
      : st.mode === "flat" ? "Flat: solid surfaces, no blur. The lightest way to draw the app."
      : LG.canRefract ? "Glass blurs and bends what's behind it."
      : "Glass blurs what's behind it. Bending the edges needs Chrome or Edge, so Refraction, Edge width and Dispersion do nothing in this browser.";
  };
  sync();
  if (window.LG) { const off = LG.onChange(() => (wrap.isConnected ? sync() : off())); }
  return wrap;
}

/** One Liquid Glass slider, shown like every settings slider, kept in glass.js's settings. */
function glassTuneControl(c) {
  const wrap = el("div", "sc-srow");
  const head = el("div", "sc-shead");
  const t = el("div", "sc-title");
  t.textContent = c.title;
  const v = el("div", "sc-sval");
  head.appendChild(t);
  head.appendChild(v);
  wrap.appendChild(head);
  const inp = document.createElement("input");
  inp.type = "range";
  inp.className = "s-range";
  inp.min = "0";
  inp.max = String(c.max * 100);
  inp.step = "1";
  inp.setAttribute("aria-label", c.title);
  const bends = c.key === "refraction" || c.key === "edge" || c.key === "dispersion";
  const sync = () => {
    if (!window.LG) return;
    const st = LG.settings;
    if (document.activeElement !== inp) inp.value = String(Math.round(st[c.key] * 100));
    v.textContent = Math.round(st[c.key] * 100) + "%";
    inp.disabled = st.mode === "flat" || (bends && !LG.refracting);
    paintRange(inp);
  };
  inp.addEventListener("input", () => {
    if (!window.LG) return;
    const p = {};
    p[c.key] = parseFloat(inp.value) / 100;
    LG.set(p);
  });
  sync();
  if (window.LG) { const off = LG.onChange(() => (wrap.isConnected ? sync() : off())); }
  wrap.appendChild(inp);
  return wrap;
}

function infoControl(c) {
  const row = el("div", "sc-row");
  const t = el("div", "sc-title");
  t.textContent = c.title;
  t.style.flex = "1";
  row.appendChild(t);
  const v = el("div", "sc-val");
  v.textContent = c.value;
  row.appendChild(v);
  return row;
}

function paraControl(c) {
  const wrap = el("div", "sc-para");
  const t = el("div", "sc-para-title");
  t.textContent = c.title;
  const b = el("div", "sc-para-body");
  b.textContent = c.body;
  wrap.appendChild(t);
  wrap.appendChild(b);
  return wrap;
}

// Account page — real identity + encryption status (no search bar).
function renderAccountPage() {
  document.getElementById("sd-title").textContent = "Account";
  const body = document.getElementById("sd-body");
  body.innerHTML = "";
  const card = el("div", "set-identity");
  card.appendChild(avatarNode({ name: me.username, avatar: me.avatar }, "avatar set-id-av"));
  const idinfo = el("div", "set-id-info");
  const nm = el("div", "set-id-name");
  nm.textContent = me.name || me.username;
  const sub = el("div", "set-id-sub");
  sub.textContent = "@" + me.username;
  idinfo.appendChild(nm);
  idinfo.appendChild(sub);
  card.appendChild(idinfo);
  body.appendChild(card);

  // ── Alline Plus ──
  // Android puts a gradient-trimmed upsell CARD here, directly under the
  // identity and above ACCOUNT INFO — not a labelled group with a list row.
  // Same order, same shape.
  body.appendChild(plusAccountCard());

  const h = el("div", "set-group-label");
  h.textContent = "ACCOUNT INFO";
  body.appendChild(h);
  const grp = el("div", "set-group");
  grp.appendChild(infoControl({ title: "Name", value: me.name || me.username }));
  grp.appendChild(infoControl({ title: "Username", value: me.username }));
  grp.appendChild(infoControl({ title: "Encryption", value: e2eStatusLabel() }));
  grp.appendChild(userIdControl());
  body.appendChild(grp);
}

/**
 * The User ID row: hidden until the account password is re-entered.
 *
 * The id used to be printed straight into this row, truncated to 12 characters
 * — which is not redaction, it is a shorter secret in plain sight, readable by
 * anyone glancing at the screen. It is now behind the password, and revealed in
 * a sheet the user has to deliberately unmask.
 */
function userIdControl() {
  const row = el("div", "sc-row sc-tap");
  const t = el("div", "sc-title");
  t.textContent = "User ID";
  t.style.flex = "1";
  const v = el("div", "sc-val sc-action");
  v.textContent = "Click to show";
  row.appendChild(t);
  row.appendChild(v);

  row.addEventListener("click", async () => {
    if (row.dataset.busy === "1") return;
    const pw = await promptDialog({
      title: "Confirm your password",
      hint: "Your User ID identifies your account. Enter your password to see it.",
      placeholder: "Account password",
      type: "password",
      confirmLabel: "Continue",
    });
    if (!pw) return;
    row.dataset.busy = "1";
    v.textContent = "Checking…";
    try {
      // Verified server-side, with the same backoff every other password check
      // uses — a client-side comparison would be no gate at all.
      await API.postAuth("/me/verify-password", { password: pw });
      v.textContent = "Click to show";
      showUserIdSheet();
    } catch (e) {
      v.textContent = "Click to show";
      toast(e && e.message ? e.message : "Wrong password");
    } finally {
      row.dataset.busy = "";
    }
  });
  return row;
}

/**
 * The reveal sheet: dots, and an eye that swaps them for the real id.
 *
 * It opens MASKED even though the password was just accepted. Passing the gate
 * is consent to look, not consent to have it on screen while someone walks past
 * — unmasking stays a separate, deliberate action.
 */
function showUserIdSheet() {
  const id = me.id || "";
  let shown = false;

  const modal = el("div", "confirm-modal uid-modal");
  const head = el("div", "uid-head");
  head.textContent = "User ID";
  const note = el("div", "uid-note");
  note.textContent = "Alline support may ask for this. Do not post it publicly.";

  const field = el("div", "uid-field");
  const val = el("div", "uid-val");
  const eye = el("button", "uid-eye");
  eye.type = "button";
  eye.setAttribute("aria-label", "Show User ID");

  const paint = () => {
    val.textContent = shown ? id : "•".repeat(Math.min(id.length || 24, 36));
    val.classList.toggle("masked", !shown);
    eye.innerHTML = sfIcon(shown ? "visibilityOff" : "eye");
    eye.setAttribute("aria-label", shown ? "Hide User ID" : "Show User ID");
  };
  eye.addEventListener("click", () => { shown = !shown; paint(); });
  paint();

  field.appendChild(val);
  field.appendChild(eye);

  const copy = el("button", "btn uid-copy");
  copy.type = "button";
  copy.textContent = "Copy";
  copy.addEventListener("click", async () => {
    try {
      await navigator.clipboard.writeText(id);
      toast("User ID copied");
    } catch (_) { toast("Couldn't copy"); }
  });

  const done = el("button", "btn uid-done");
  done.type = "button";
  done.textContent = "Done";

  modal.appendChild(head);
  modal.appendChild(note);
  modal.appendChild(field);
  modal.appendChild(copy);
  modal.appendChild(done);

  const overlay = el("div", "confirm-overlay");
  overlay.appendChild(modal);
  document.body.appendChild(overlay);
  // .confirm-overlay is opacity:0 until .show is added — without this the sheet
  // is in the DOM, fully interactive, and completely invisible. On the next
  // frame, so the fade actually has two states to run between.
  requestAnimationFrame(() => overlay.classList.add("show"));
  // Let the fade finish before the node leaves, matching confirmDialog.
  const dismiss = () => {
    overlay.classList.remove("show");
    setTimeout(() => overlay.remove(), 200);
  };
  done.addEventListener("click", dismiss);
  overlay.addEventListener("click", (e) => { if (e.target === overlay) dismiss(); });
}

// The gradient-bordered Plus card (mirrors AccountScreen's card on Android):
// real logo at 42px, gradient "Alline Plus" wordmark, perk line, chevron.
// Tapping it opens the full Plus page.
function plusAccountCard() {
  const cardEl = el("div", "plus-card");
  cardEl.tabIndex = 0;
  cardEl.setAttribute("role", "button");

  const logo = el("div", "plus-card-logo");
  logo.innerHTML = PLUS_LOGO_SVG.replace('width="86" height="86"', 'width="42" height="42"');

  const main = el("div", "plus-card-main");
  const t = el("div", "plus-card-title");
  t.textContent = "Alline Plus";
  const s = el("div", "plus-card-sub");
  s.textContent = "1 TB storage, HD calls & exclusive perks";
  main.appendChild(t);
  main.appendChild(s);

  const chev = el("div", "plus-card-chev");
  chev.innerHTML =
    sfIcon("chevronRight", { size: 13 });

  cardEl.appendChild(logo);
  cardEl.appendChild(main);
  cardEl.appendChild(chev);
  cardEl.addEventListener("click", () => openPlusPage());
  cardEl.addEventListener("keydown", (e) => {
    if (e.key === "Enter" || e.key === " ") { e.preventDefault(); openPlusPage(); }
  });

  // Live status replaces the perk line once we know the user is subscribed.
  API.get("/billing/v1/subscription").then((st) => {
    if (!st || !st.plus) return;
    cardEl.classList.add("active");
    s.textContent =
      (st.state === "trialing" ? "Free trial" : st.state === "grace" ? "Payment issue" : "Active") +
      " · " + (st.willRenew ? "renews " : "ends ") + new Date(st.until).toLocaleDateString();
  }).catch(() => {});

  return cardEl;
}

// The Alline Plus mark, converted 1:1 from the Android vector
// (res/drawable/ic_alline_plus.xml) — gradient disc + white four-petal plus.
const PLUS_LOGO_SVG =
  '<svg viewBox="0 0 222 225" width="86" height="86" aria-hidden="true">' +
  '<defs><linearGradient id="plusg" x1="4.93" y1="234.14" x2="203.37" y2="47.18" gradientUnits="userSpaceOnUse">' +
  '<stop offset="0" stop-color="#0062FF"/><stop offset="0.02" stop-color="#003CFF"/>' +
  '<stop offset="1" stop-color="#DD00FF"/></linearGradient></defs>' +
  '<path fill="url(#plusg)" d="M222,112.11 C222,174.03 172.31,224.22 111,224.22 C49.69,224.22 0,174.03 0,112.11 C0,50.19 49.69,0 111,0 C172.31,0 222,50.19 222,112.11 Z"/>' +
  '<g fill="none" stroke="#fff" stroke-width="30" stroke-linecap="round" stroke-linejoin="round">' +
  '<path d="M54.16,112.3 L167.84,112.3"/>' +
  '<path d="M110.93,51.45 L110.93,173.31"/>' +
  '<path d="M54.16,112.11 L62.92,112.11 C73.33,112.11 83.46,108.73 91.78,102.48 C103.88,93.4 111,79.16 111,64.03 L111,61.74"/>' +
  '<path d="M54.16,112.11 L62.92,112.11 C73.33,112.11 83.46,115.49 91.78,121.74 C103.88,130.82 111,145.07 111,160.19 L111,162.48"/>' +
  '<path d="M167.84,112.65 L159.08,112.65 C148.67,112.65 138.54,116.03 130.22,122.28 C118.12,131.36 111,145.61 111,160.73 L111,163.02"/>' +
  '<path d="M167.84,112.11 L159.08,112.11 C148.67,112.11 138.54,108.73 130.22,102.48 C118.12,93.4 111,79.16 111,64.03 L111,61.74"/>' +
  '</g></svg>';


const PLUS_BENEFITS = [
  ["Up to 1 TB of storage", "100x more space for your photos, videos and files",
    sfIcon("internaldriveFill")],
  ["Exclusive Plus badge", "A unique badge next to your name, everywhere",
    sfIcon("starFill")],
  ["No upload limits", "Send full-quality media with no size caps",
    sfIcon("squareAndArrowUp")],
  ["Turbo uploads", "Push heavy files at the highest speed",
    sfIcon("boltFill")],
  ["HD calls", "Sharper video and crystal-clear voice",
    sfIcon("videoFill")],
  ["Deeper customization", "Exclusive themes, app icons and wallpapers",
    sfIcon("paintpaletteFill")],
  ["Up to 1,000 channels & groups", "Build and join ten times more communities",
    sfIcon("person2Fill")],
  ["Unlimited accounts", "Add as many accounts as you want, switch instantly",
    sfIcon("personCropCircleFill")],
  ["Animated emoji", "Emoji that move, react and celebrate in chat",
    sfIcon("faceSmiling")],
  ["Incognito texting", "Read and type with no receipts or typing indicators",
    sfIcon("eyeSlash")],
  ["Paid messages", "Set a fee others pay to message you",
    sfIcon("dollarsign")],
  ["Voice message transcripts", "Turn any voice message into readable text",
    sfIcon("waveform")],
  ["Priority support", "Skip the queue at Alline Advice",
    sfIcon("headphones")],
  ["Early access", "Try new Alline features before anyone else",
    sfIcon("sparkles")],
  ["Gift Alline Plus", "Give 5 friends a free week of Plus",
    sfIcon("giftFill")],
];

async function openPlusPage() {
  settingsRoute = "alline_plus";
  document.getElementById("settings-list").classList.add("hidden");
  document.getElementById("settings-detail").classList.remove("hidden");
  document.getElementById("sd-searchwrap").classList.add("hidden");
  document.getElementById("sd-title").textContent = "Alline Plus";
  const body = document.getElementById("sd-body");
  body.scrollTop = 0;
  body.innerHTML = "";
  body.classList.add("plus-page");

  // Hero — logo, gradient wordmark, tagline. Mirrors PlusHero() on Android:
  // no coloured card, just the mark on the page background.
  const hero = el("div", "plus-hero");
  const logo = el("div", "plus-logo");
  logo.innerHTML = PLUS_LOGO_SVG;
  const htitle = el("div", "plus-hero-title");
  htitle.textContent = "Alline Plus";
  const hsub = el("div", "plus-hero-sub");
  hsub.textContent = "More space, more style, more power — everything Alline, turned up.";
  hero.appendChild(logo);
  hero.appendChild(htitle);
  hero.appendChild(hsub);
  body.appendChild(hero);

  const lbl = el("div", "set-group-label");
  lbl.textContent = "WHAT'S INCLUDED";
  body.appendChild(lbl);

  const grp = el("div", "set-group");
  const last = PLUS_BENEFITS.length - 1;
  PLUS_BENEFITS.forEach(function (b, i) {
    const r = el("div", "plus-benefit");
    const ic = el("div", "plus-benefit-ic");
    // Chip colour drifts blue -> magenta down the list, echoing the logo.
    const t = last === 0 ? 0 : i / last;
    const mix = function (a, c) { return Math.round(a + (c - a) * t); };
    const base = "rgb(" + mix(0, 221) + "," + mix(98, 0) + "," + mix(255, 255) + ")";
    const light = "rgb(" + mix(52, 232) + "," + mix(133, 56) + "," + mix(255, 255) + ")";
    ic.style.background = "linear-gradient(180deg, " + light + ", " + base + ")";
    ic.innerHTML = b[2];
    const m = el("div", "plus-benefit-main");
    const tt = el("div", "plus-benefit-title"); tt.textContent = b[0];
    const d = el("div", "plus-benefit-sub"); d.textContent = b[1];
    m.appendChild(tt); m.appendChild(d);
    r.appendChild(ic); r.appendChild(m);
    grp.appendChild(r);
  });
  body.appendChild(grp);

  // Three sizes; must match the server's PLUS_PLANS. Yearly is two months free.
  const PLANS = [
    { id: "256", label: "256 GB", price: "3.99", year: "39.99", note: "10 accounts · every Plus feature except gifts" },
    { id: "512", label: "512 GB", price: "5.49", year: "54.99", note: "50 accounts · every Plus feature" },
    { id: "1tb", label: "1 TB", price: "6.99", year: "69.99", note: "100 accounts · every Plus feature" },
  ];
  let plan = "1tb";
  let interval = "month";
  // Which plans can actually be bought, per cycle, from the server's config.
  // Unknown (config not loaded) means don't block; the server still checks.
  let avail = null;
  const canBuy = (id) => !avail || !avail[id] || avail[id][interval];
  // Monthly / Yearly. Hidden until the server confirms yearly prices exist.
  const cycle = el("div", "sc-choices plus-cycle");
  cycle.setAttribute("role", "radiogroup");
  cycle.setAttribute("aria-label", "Billing");
  cycle.hidden = true;
  const picker = el("div", "plus-plans");
  picker.setAttribute("role", "radiogroup");
  picker.setAttribute("aria-label", "Plan");
  const foot = el("div", "plus-foot");
  const cur = () => PLANS.find((p) => p.id === plan);
  const priceText = () => interval === "year" ? "$" + cur().year + "/year" : "$" + cur().price + "/month";
  function paintPlans() {
    cycle.querySelectorAll(".sc-choice").forEach((b) => {
      const on = b.dataset.interval === interval;
      b.classList.toggle("sel", on);
      b.setAttribute("aria-checked", String(on));
    });
    // A plan that can't be bought on this cycle never stays selected.
    if (!canBuy(plan)) {
      const first = PLANS.slice().reverse().find((p) => canBuy(p.id));
      if (first) plan = first.id;
    }
    picker.querySelectorAll(".plus-plan").forEach((b) => {
      const on = b.dataset.plan === plan;
      const ok = canBuy(b.dataset.plan);
      b.classList.toggle("on", on);
      b.classList.toggle("off", !ok);
      b.disabled = !ok;
      b.setAttribute("aria-checked", String(on));
      const p = PLANS.find((x) => x.id === b.dataset.plan);
      b.querySelector(".pp-note").textContent = ok ? p.note : "Not available yet";
      b.querySelector(".pp-price").textContent = interval === "year" ? "$" + p.year + " /yr" : "$" + p.price + " /mo";
    });
    foot.textContent =
      "Renews automatically at " + priceText() + " until cancelled. Cancel anytime in Settings. " +
      "Prices may vary by region; taxes may apply.";
  }
  [["month", "Monthly"], ["year", "Yearly · 2 months free"]].forEach(([id, label]) => {
    const b = el("button", "sc-choice");
    b.type = "button";
    b.dataset.interval = id;
    b.setAttribute("role", "radio");
    b.textContent = label;
    b.addEventListener("click", () => { interval = id; paintPlans(); refreshPill(); });
    cycle.appendChild(b);
  });
  PLANS.forEach((p) => {
    const b = el("button", "plus-plan");
    b.type = "button";
    b.dataset.plan = p.id;
    b.setAttribute("role", "radio");
    const left = el("span", "pp-left");
    const t = el("b"); t.textContent = p.label;
    const n = el("span", "pp-note"); n.textContent = p.note;
    left.append(t, n);
    const pr = el("span", "pp-price");
    b.append(left, pr);
    b.addEventListener("click", () => { plan = p.id; paintPlans(); refreshPill(); });
    picker.appendChild(b);
  });
  paintPlans();
  body.appendChild(cycle);
  body.appendChild(picker);
  body.appendChild(foot);
  let refreshPill = () => {};
  // Mark plans that can't be bought yet; offer Yearly once any size has it.
  fetch("/billing/v1/config").then((r) => r.json()).then((cfg) => {
    const plans = cfg && cfg.tiers && cfg.tiers.plus && cfg.tiers.plus.plans;
    if (!Array.isArray(plans) || !plans.length) return;
    avail = {};
    plans.forEach((x) => { avail[x.id] = { month: !!x.available, year: !!x.yearAvailable }; });
    cycle.hidden = !plans.some((x) => x.yearAvailable);
    paintPlans();
    refreshPill();
  }).catch(() => {});

  // Pinned action pill — sits above the scrolling list, like Android's.
  const bar = el("div", "plus-bar");
  const pill = el("button", "plus-pill");
  pill.type = "button";
  pill.textContent = "Loading…";
  pill.disabled = true;
  bar.appendChild(pill);
  body.appendChild(bar);

  let s = null;
  try { s = await API.get("/billing/v1/subscription"); } catch (_) {}
  pill.disabled = false;
  if (s && s.plus) {
    cycle.remove();
    picker.remove();
    foot.remove();
    const held = PLANS.find((p) => p.id === (s.plan || "1tb"));
    hsub.textContent = (held ? held.label + " · " : "") + (s.interval === "year" ? "Yearly · " : "") +
      (s.includedWith ? "Included with " + s.includedWith + " · " : "") +
      (s.willRenew ? "Renews " : "Ends ") + new Date(s.until).toLocaleDateString();
    if (s.provider === "included") {
      // Comes with Developer Pro / Max: managed where that was bought.
      pill.textContent = "Manage in Alline Developer";
      pill.addEventListener("click", () => window.open("https://developer.allinechat.com/billing", "_blank", "noopener"));
    } else if (s.provider === "paddle") {
      pill.textContent = "Manage subscription";
      pill.addEventListener("click", openPlusPortal);
    } else {
      pill.textContent = "Manage in " + (s.provider === "apple" ? "the App Store" : "Google Play");
      pill.addEventListener("click", async function () {
        try {
          const r = await API.postAuth("/billing/v1/cancel", {});
          if (r.url) window.open(r.url, "_blank");
        } catch (e) { toast(e.message); }
      });
    }
  } else {
    refreshPill = () => {
      pill.textContent = "Subscribe for " + (interval === "year" ? "$" + cur().year + "/yr" : "$" + cur().price + "/mo");
    };
    refreshPill();
    pill.addEventListener("click", () => startPlusCheckout(plan, interval));
  }

  // Dev entitlement toggle, mirroring Android's "Opposite day". The allowlist
  // lives server-side (DEV_PLUS_USERS) and this request carries no secret, so
  // shipping it grants nothing to anyone not on that list — they just get a
  // 403 and a joke.
  const odWrap = el("div", "plus-od-wrap");
  const od = el("button", "plus-od");
  od.type = "button";
  od.textContent = (s && s.plus) ? "Opposite day (off)" : "Opposite day";
  od.addEventListener("click", async () => {
    if (od.disabled) return;
    od.disabled = true;
    const on = !(s && s.plus);
    try {
      const r = await API.postAuth("/billing/v1/dev/" + (on ? "grant" : "revoke"), {});
      if (r && r.plus) {
        toast("✦ You are now a free Plus user. If we find out this button was " +
              "pressed by someone who isn't the developer, you will receive a " +
              "permanent IP ban. Have fun!");
      } else {
        toast("Back to normal — Plus switched off again.");
      }
      openPlusPage();          // re-render against the new entitlement
    } catch (e) {
      od.disabled = false;
      const msg = (e && e.message) || "";
      if (msg === "forbidden") {
        toast("Nice try ✦ — Opposite day only works for the developer account.");
      } else if (msg === "already_subscribed") {
        toast("You have a real subscription — nothing to grant.");
      } else {
        toast("Couldn't complete request (" + (msg || "unknown") + ")");
      }
    }
  });
  odWrap.appendChild(od);
  // Sits above the pinned bar so the pill stays the primary action.
  body.insertBefore(odWrap, bar);
}

async function startPlusCheckout(plan, interval) {
  try {
    const r = await API.postAuth("/billing/v1/paddle/checkout", {
      platform: "web", plan: plan || "1tb", interval: interval === "year" ? "year" : "month",
    });
    if (r && r.url) location.href = r.url; // Paddle-hosted checkout
  } catch (e) {
    toast(e.message === "billing_unavailable"
      ? "Payments aren't open yet — Alline Plus is coming soon."
      : "Couldn't start checkout: " + e.message);
  }
}

async function openPlusPortal() {
  try {
    const r = await API.postAuth("/billing/v1/paddle/portal", {});
    if (r && r.url) location.href = r.url; // Paddle-hosted customer portal
  } catch (e) { toast("Couldn't open billing: " + e.message); }
}

// Devices page — the real device list that can read your E2E messages.
async function renderDevicesPage() {
  document.getElementById("sd-title").textContent = "Devices";
  const body = document.getElementById("sd-body");
  body.innerHTML = "";
  const note = el("div", "sd-intro");
  note.textContent = "Devices that can read your end-to-end encrypted messages.";
  body.appendChild(note);
  // Encryption status + clean-up, filled in once the list loads.
  const encGrp = el("div", "set-group");
  encGrp.classList.add("hidden");
  body.appendChild(encGrp);
  const grp = el("div", "set-group");
  body.appendChild(grp);
  const loading = el("div", "sd-none");
  loading.textContent = "Loading…";
  grp.appendChild(loading);
  try {
    const r = await API.get("/devices/me");
    grp.innerHTML = "";
    let devs = r.devices || [];
    renderEncryptionStatus(encGrp, devs);
    // Pending first (they need action), then trusted, then removed.
    const rank = (s) => (s === "pending" ? 0 : s === "trusted" ? 1 : 2);
    devs = devs.slice().sort((a, b) => rank(a.status) - rank(b.status));
    if (!devs.length) {
      const e = el("div", "sd-none");
      e.textContent = "No devices.";
      grp.appendChild(e);
    } else {
      devs.forEach((d) => grp.appendChild(deviceRow(d)));
    }
  } catch (_) {
    grp.innerHTML = "";
    const e = el("div", "sd-none");
    e.textContent = "Couldn't load devices.";
    grp.appendChild(e);
  }
}

function deviceRow(d) {
  const row = el("div", "sc-row device-row");
  const main = el("div", "sc-main");
  const t = el("div", "sc-title");
  const isThis = d.isThisDevice || d.deviceId === E2E.deviceId;
  t.textContent = (d.label || "Device") + (isThis ? " · This device" : "");
  main.appendChild(t);
  const s = el("div", "sc-sub");
  const statusTxt =
    d.status === "trusted" ? "Trusted" : d.status === "revoked" ? "Removed" : "Pending approval";
  s.textContent = statusTxt + " · " + (d.deviceId || "").slice(0, 8);
  main.appendChild(s);
  if (d.status !== "revoked") {
    const a = el("div", "sc-sub");
    a.textContent = (isThis ? "Active now" : activeText(d.lastActiveAt)) + " · " + (d.e2e === 3 ? "Lockstep" : "Older encryption");
    // Unused for 90+ days: still receives every message. Make it stand out.
    if (d.stale) { a.style.color = "#e08600"; a.style.fontWeight = "600"; }
    main.appendChild(a);
  }
  // Removed devices: show who/where/when it was removed.
  if (d.status === "revoked" && (d.revokedBy || d.revokedAt || d.revokedLocation)) {
    const meta = [];
    if (d.revokedBy) meta.push("by " + d.revokedBy);
    if (d.revokedLocation) meta.push(d.revokedLocation);
    if (d.revokedAt) meta.push(new Date(d.revokedAt).toLocaleString());
    if (meta.length) { const m = el("div", "sc-sub"); m.textContent = meta.join(" · "); main.appendChild(m); }
  }
  row.appendChild(main);

  // Actions — never on the current device (revoking yourself locks you out mid-session).
  const actions = el("div", "device-actions");
  if (!isThis) {
    if (d.status === "pending") {
      actions.appendChild(deviceBtn("Approve", "primary", () => approveDevice(d)));
      actions.appendChild(deviceBtn("Reject", "danger", () => revokeDevice(d)));
    } else if (d.status === "trusted") {
      actions.appendChild(deviceBtn("Remove", "danger", () => revokeDevice(d)));
    } else if (d.status === "revoked") {
      actions.appendChild(deviceBtn("Restore", "primary", () => approveDevice(d)));
    }
  }
  if (actions.children.length) row.appendChild(actions);
  return row;
}

const IDLE_DAYS = 30;
const DAY_MS = 86400000;

// "Active 3h ago", "Active 5 mo ago" — coarse on purpose.
function activeText(ms) {
  if (!ms) return "Activity unknown";
  const diff = Date.now() - ms;
  const d = Math.floor(diff / DAY_MS);
  if (d < 1) {
    const h = Math.floor(diff / 3600000);
    return h < 1 ? "Active just now" : "Active " + h + "h ago";
  }
  if (d < 30) return "Active " + d + "d ago";
  if (d < 365) return "Active " + Math.floor(d / 30) + " mo ago";
  return "Active " + Math.floor(d / 365) + "y ago";
}

// How many devices can take E2E3, plus a one-tap clean-up of unused ones.
// Chats move to E2E3 only once EVERY device on both sides supports it, and
// every trusted device gets a copy of every message — an old tablet in a
// drawer is both a risk and what holds every chat back.
function renderEncryptionStatus(grp, devs) {
  grp.innerHTML = "";
  const trusted = devs.filter((d) => d.status === "trusted");
  if (!trusted.length) { grp.classList.add("hidden"); return; }
  grp.classList.remove("hidden");
  const onE3 = trusted.filter((d) => d.e2e === 3).length;
  const idle = trusted.filter((d) =>
    !(d.isThisDevice || d.deviceId === E2E.deviceId) && d.lastActiveAt &&
    Date.now() - d.lastActiveAt > IDLE_DAYS * DAY_MS);
  const row = el("div", "sc-row device-row");
  const main = el("div", "sc-main");
  const t = el("div", "sc-title");
  const all = onE3 === trusted.length;
  t.textContent = all ? "Forward secrecy is on" : "Lockstep on " + onE3 + " of " + trusted.length + " devices";
  main.appendChild(t);
  const sub = el("div", "sc-sub");
  sub.textContent = all
    ? "Every device on your account uses Lockstep, so a stolen key can't unlock past messages."
    : "Chats switch to Lockstep — where a stolen key can't unlock past messages — once every device supports it. Remove the ones you don't use.";
  main.appendChild(sub);
  row.appendChild(main);
  if (idle.length) {
    const actions = el("div", "device-actions");
    actions.appendChild(deviceBtn(
      "Remove " + idle.length + " unused", "danger", () => revokeIdleDevices(idle.length)));
    row.appendChild(actions);
  }
  grp.appendChild(row);
}

async function revokeIdleDevices(count) {
  const ok = await confirmDialog({
    title: "Remove unused devices",
    body: (count === 1 ? "1 device hasn't" : count + " devices haven't") +
      " been used in " + IDLE_DAYS + "+ days. They'll be signed out and stop getting your messages. You can restore them later.",
    confirmLabel: "Remove",
    danger: true,
  });
  if (!ok) return;
  const pw = await promptDialog({
    title: "Remove unused devices",
    type: "password",
    placeholder: "Account password",
    hint: "Enter your password to remove these devices.",
    confirmLabel: "Remove",
  });
  if (pw == null) return;
  try {
    const r = await API.postAuth("/devices/revoke-idle", { password: pw, days: IDLE_DAYS });
    toast(r.revoked === 1 ? "Removed 1 device" : "Removed " + r.revoked + " devices");
    renderDevicesPage();
  } catch (e) {
    toast((e && e.message) || "Couldn't remove devices");
  }
}

function deviceBtn(label, kind, onClick) {
  const b = el("button", "device-btn " + kind);
  b.type = "button";
  b.textContent = label;
  b.addEventListener("click", async () => {
    b.disabled = true;
    const restore = () => { b.disabled = false; };
    try { await onClick(); } catch (_) {}
    restore();
  });
  return b;
}

// Approve a pending device, or restore (un-revoke) a removed one. Restoring a
// removed device requires the account password (server rule).
async function approveDevice(d) {
  const restoring = d.status === "revoked";
  const body = {};
  // Key transparency: this device signs what it approves.
  try { body.ktSig = await E2E.approvalSignature(d); } catch (_) {}
  if (restoring) {
    const pw = await promptDialog({
      title: "Restore device",
      type: "password",
      placeholder: "Account password",
      hint: "Enter your password to let this device read your encrypted messages again.",
      confirmLabel: "Restore",
    });
    if (pw == null) return;
    body.password = pw;
  }
  try {
    await API.postAuth("/devices/" + encodeURIComponent(d.deviceId) + "/approve", body);
    toast(restoring ? "Device restored" : "Device approved");
    renderDevicesPage();
  } catch (e) {
    toast((e && e.message) || "Couldn't approve device");
  }
}

// Reject a pending device (no password) or remove a trusted one (password +
// confirm). The server refuses to remove your only trusted device.
async function revokeDevice(d) {
  const removingTrusted = d.status === "trusted";
  const name = d.label || "this device";
  const ok = await confirmDialog({
    title: removingTrusted ? "Remove device" : "Reject device",
    body: removingTrusted
      ? "Remove “" + name + "”? It will no longer be able to read your encrypted messages."
      : "Reject “" + name + "”? It won't be approved to read your encrypted messages.",
    confirmLabel: removingTrusted ? "Remove" : "Reject",
    danger: true,
  });
  if (!ok) return;
  const body = {};
  if (removingTrusted) {
    const pw = await promptDialog({
      title: "Remove device",
      type: "password",
      placeholder: "Account password",
      hint: "Enter your password to remove this trusted device.",
      confirmLabel: "Remove",
    });
    if (pw == null) return;
    body.password = pw;
  }
  try {
    await API.postAuth("/devices/" + encodeURIComponent(d.deviceId) + "/revoke", body);
    toast(removingTrusted ? "Device removed" : "Device rejected");
    renderDevicesPage();
  } catch (e) {
    toast((e && e.message) || "Couldn't remove device");
  }
}

// Data & Storage (web) — pruned to what a browser client actually has: real
// origin storage usage (navigator.storage.estimate) + clearing transient
// caches. No on-device media library / Wi-Fi auto-download / local backup.
function fmtBytes(n) {
  n = n || 0;
  if (n < 1024) return n + " B";
  const u = ["KB", "MB", "GB", "TB"];
  let i = -1;
  do { n /= 1024; i++; } while (n >= 1024 && i < u.length - 1);
  return (n < 10 ? n.toFixed(1) : Math.round(n)) + " " + u[i];
}
function storageActionRow(title, subtitle, onClick) {
  const row = el("div", "sc-row sc-nav");
  const main = el("div", "sc-main");
  const t = el("div", "sc-title");
  t.textContent = title;
  main.appendChild(t);
  if (subtitle) {
    const s = el("div", "sc-sub");
    s.textContent = subtitle;
    main.appendChild(s);
  }
  row.appendChild(main);
  const chev = el("span", "sc-chev");
  chev.innerHTML = CHEVRON_SVG;
  row.appendChild(chev);
  row.addEventListener("click", onClick);
  return row;
}
// Clear transient browser caches WITHOUT touching localStorage — your E2E keys,
// sign-in and preferences are preserved.
async function clearWebCache() {
  try {
    if (window.caches && caches.keys) {
      const keys = await caches.keys();
      await Promise.all(keys.map((k) => caches.delete(k)));
    }
    if (window.indexedDB && indexedDB.databases) {
      const dbs = await indexedDB.databases();
      await Promise.all(
        (dbs || []).map((d) =>
          d && d.name
            ? new Promise((res) => {
                const r = indexedDB.deleteDatabase(d.name);
                r.onsuccess = r.onerror = r.onblocked = () => res();
              })
            : Promise.resolve()
        )
      );
    }
    if (navigator.serviceWorker && navigator.serviceWorker.getRegistrations) {
      const regs = await navigator.serviceWorker.getRegistrations();
      await Promise.all(regs.map((r) => r.unregister()));
    }
    toast("Cached data cleared");
  } catch (_) {
    toast("Couldn't clear cache");
  }
  if (settingsRoute === "storage") renderStoragePage(); // refresh the figure
}
async function renderStoragePage() {
  document.getElementById("sd-title").textContent = "Data & Storage";
  const body = document.getElementById("sd-body");
  body.innerHTML = "";

  const introCard = el("div", "set-group");
  introCard.appendChild(
    paraControl({
      title: "On this device",
      body:
        "Alline runs in your browser — your chats and media live on our servers " +
        "(end-to-end encrypted) and load on demand, so almost nothing is stored on " +
        "this device. Only your encryption keys and preferences are kept here.",
    })
  );
  body.appendChild(introCard);

  const h = el("div", "set-group-label");
  h.textContent = "STORAGE";
  body.appendChild(h);
  const grp = el("div", "set-group");
  const used = infoControl({ title: "Storage used", value: "…" });
  grp.appendChild(used);
  grp.appendChild(
    storageActionRow("Clear cached data", "Free up temporary files (keeps your keys & sign-in)", clearWebCache)
  );
  body.appendChild(grp);

  let txt = "Unavailable";
  try {
    if (navigator.storage && navigator.storage.estimate) {
      const est = await navigator.storage.estimate();
      txt = fmtBytes(est.usage || 0);
      if (est.quota) txt += " of " + fmtBytes(est.quota);
    }
  } catch (_) {}
  const v = used.querySelector(".sc-val");
  if (v) v.textContent = txt;
}
const PLAY_FILL_SVG = sfIcon("playArrow");
const THUMB_UP = sfIcon("handThumbsup");
const THUMB_UP_FILL = sfIcon("handThumbsupFill");
const THUMB_DOWN = sfIcon("handThumbsdown");
const THUMB_DOWN_FILL = sfIcon("handThumbsdownFill");
const DOTS_V_SVG = sfIcon("moreVert");
const TRASH_SVG = sfIcon("deleteOutline");
const PENCIL_SQ_SVG = sfIcon("driveFileRenameOutline");
let myHasStory = false;

// Wrap an avatar in a blue-purple story ring; clicking it opens the story.
function storyRingWrap(avatarEl, onClick) {
  const ring = el("div", "story-ring");
  ring.appendChild(avatarEl);
  ring.addEventListener("click", (e) => { e.stopPropagation(); onClick(); });
  return ring;
}
// "Seen" tracking — a viewed story turns the ring grey (per-user, localStorage).
function storySeenKey(u) { return "seenStory:" + (u || "").toLowerCase(); }
function getStorySeen(u) { try { return localStorage.getItem(storySeenKey(u)) || ""; } catch (_) { return ""; } }
function setStorySeen(u, at) { try { localStorage.setItem(storySeenKey(u), at || new Date().toISOString()); } catch (_) {} }
function storyUnseen(chat) { return !!chat.hasStory && (!chat.storyAt || getStorySeen(chat.name) < chat.storyAt); }

function renderYouAvatar() {
  renderMeBox();
  const wrap = document.querySelector(".you-av-wrap");
  const editBtn = document.getElementById("you-av-edit");
  Array.from(wrap.children).forEach((ch) => { if (ch !== editBtn) ch.remove(); });
  const av = avatarNode({ name: me.username, avatar: me.avatar }, "avatar you-avatar");
  av.id = "you-avatar";
  if (myHasStory) {
    wrap.insertBefore(storyRingWrap(av, () => openStoryViewer(me.username)), editBtn);
  } else {
    av.addEventListener("click", () => document.getElementById("you-av-input").click());
    wrap.insertBefore(av, editBtn);
  }
}
function renderYou() {
  renderYouAvatar();
  document.getElementById("you-name").textContent = me.name || me.username;
  document.getElementById("you-handle").textContent = "@" + me.username;
  const banner = document.getElementById("you-banner");
  const burl = me.banner ? mediaUrlAbs(me.banner) : "";
  banner.style.backgroundImage = burl ? "url('" + burl + "')" : "";
  banner.classList.toggle("empty", !burl);
  const bioEl = document.getElementById("you-bio");
  const bio = (me.bio || "").trim();
  bioEl.textContent = bio || "Add a bio…";
  bioEl.classList.toggle("muted", !bio);
  refreshMyStoryState(); // ring on my own avatar
  loadMyPosts();
  if (window.ProfileMusicWeb) ProfileMusicWeb.renderYouPill();
}
async function refreshMyStoryState() {
  try {
    const r = await API.get("/stories/" + encodeURIComponent(me.username));
    const has = Array.isArray(r.stories) && r.stories.length > 0;
    if (has !== myHasStory) { myHasStory = has; renderYouAvatar(); }
  } catch (_) {}
}

// ── Posts (permanent) — my feed at the bottom of the You tab ──
async function loadMyPosts() {
  try {
    const r = await API.get("/posts/" + encodeURIComponent(me.username));
    renderYouPosts(r.posts || []);
  } catch (_) { document.getElementById("you-posts").innerHTML = ""; }
}
function renderYouPosts(list) {
  const box = document.getElementById("you-posts");
  box.innerHTML = "";
  if (!list.length) {
    const e = el("div", "you-posts-empty");
    e.textContent = "No posts yet.";
    box.appendChild(e);
    return;
  }
  list.forEach((p) => box.appendChild(postCell(p)));
}
function postTimeLabel(iso) {
  const t = Date.parse(iso);
  if (isNaN(t)) return "";
  return Date.now() - t < 86400000 ? relReadTime(iso) : dayLabel(t) + " · " + fmtClock(iso);
}
// Full-width X/Reddit-style card: text on top, then a contained image/video.
function postCell(p) {
  const card = el("div", "you-post");
  if (p.text) {
    const t = el("div", "yp-text");
    t.textContent = p.text;
    card.appendChild(t);
  }
  const url = p.mediaUrl ? mediaUrlAbs(p.mediaUrl) : "";
  if (url && (p.mediaType === "image" || p.mediaType === "video")) {
    const m = el("div", "yp-media");
    if (p.mediaType === "video") {
      const v = el("video");
      v.src = url;
      v.muted = true;
      v.preload = "metadata";
      m.appendChild(v);
      const b = el("div", "yp-badge");
      b.innerHTML = PLAY_FILL_SVG;
      m.appendChild(b);
    } else {
      const img = el("img");
      img.src = url;
      img.loading = "lazy";
      m.appendChild(img);
    }
    m.addEventListener("click", () => openLightbox(p.mediaType, url));
    card.appendChild(m);
  }
  const foot = el("div", "yp-foot");
  const time = el("div", "yp-time");
  time.textContent = postTimeLabel(p.createdAt) + (p.editedAt ? " · edited" : "");
  foot.appendChild(time);
  foot.appendChild(postReactions(p));
  card.appendChild(foot);
  // Owner controls (the You tab only shows my own posts).
  const menuBtn = el("button", "yp-menu-btn");
  menuBtn.type = "button";
  menuBtn.title = "More";
  menuBtn.innerHTML = DOTS_V_SVG;
  menuBtn.addEventListener("click", (e) => { e.stopPropagation(); openPostMenu(p, e.clientX, e.clientY); });
  card.appendChild(menuBtn);
  return card;
}
function openPostMenu(post, x, y) {
  closeMsgMenu();
  const items = [
    { label: "Edit", icon: PENCIL_SQ_SVG, fn: () => openPostComposer(post) },
    { label: "Delete", icon: TRASH_SVG, danger: true, fn: () => deletePost(post) },
  ];
  const menu = el("div", "msg-menu");
  items.forEach((it) => {
    const row = el("button", "mm-item" + (it.danger ? " danger" : ""));
    row.type = "button";
    const ic = el("span", "mm-ic");
    ic.innerHTML = it.icon;
    const lb = el("span", "mm-label");
    lb.textContent = it.label;
    row.appendChild(ic);
    row.appendChild(lb);
    row.addEventListener("click", () => { closeMsgMenu(); it.fn(); });
    menu.appendChild(row);
  });
  menu.style.visibility = "hidden";
  document.body.appendChild(menu);
  menuEl = menu;
  const mw = menu.offsetWidth;
  const mh = menu.offsetHeight;
  let px = x, py = y;
  if (px + mw > window.innerWidth - 8) px = window.innerWidth - mw - 8;
  if (py + mh > window.innerHeight - 8) py = window.innerHeight - mh - 8;
  px = Math.max(8, px);
  py = Math.max(8, py);
  menu.style.left = px + "px";
  menu.style.top = py + "px";
  menu.style.transformOrigin = (py < y ? "bottom " : "top ") + (px < x ? "right" : "left");
  menu.style.visibility = "visible";
  document.addEventListener("pointerdown", onMenuOutside, true);
  document.addEventListener("keydown", onMenuKey, true);
  window.addEventListener("resize", closeMsgMenu);
}
async function deletePost(post) {
  if (!(await confirmDialog({ title: "Delete post", body: "This can't be undone.", confirmLabel: "Delete", danger: true }))) return;
  try {
    await API.postAuth("/posts/" + post.id + "/delete", {});
    loadMyPosts();
    toast("Post deleted");
  } catch (e) { console.error("delete post failed", e); toast("Couldn't delete"); }
}
// Like / dislike. The like COUNT shows; dislikes are tracked but never shown.
function postReactions(p) {
  let myReaction = p.myReaction || null;
  let likes = p.likes || 0;
  const wrap = el("div", "yp-actions");
  const likeBtn = el("button", "yp-act yp-like");
  likeBtn.type = "button";
  const likeIc = el("span", "yp-ic");
  const likeCount = el("span", "yp-count");
  likeBtn.appendChild(likeIc);
  likeBtn.appendChild(likeCount);
  const disBtn = el("button", "yp-act yp-dislike");
  disBtn.type = "button";
  disBtn.title = "Dislike";
  const disIc = el("span", "yp-ic");
  disBtn.appendChild(disIc);
  function paint() {
    likeBtn.classList.toggle("active", myReaction === "like");
    disBtn.classList.toggle("active", myReaction === "dislike");
    likeIc.innerHTML = myReaction === "like" ? THUMB_UP_FILL : THUMB_UP;
    disIc.innerHTML = myReaction === "dislike" ? THUMB_DOWN_FILL : THUMB_DOWN;
    likeCount.textContent = likes > 0 ? String(likes) : "";
  }
  paint();
  async function react(target) {
    const next = myReaction === target ? "none" : target;
    const wasLike = myReaction === "like";
    const willLike = next === "like";
    if (wasLike && !willLike) likes = Math.max(0, likes - 1);
    if (!wasLike && willLike) likes++;
    myReaction = next === "none" ? null : next;
    paint(); // optimistic
    try {
      const r = await API.postAuth("/posts/" + p.id + "/react", { reaction: next });
      likes = r.likes;
      myReaction = r.myReaction || null;
      paint(); // authoritative
    } catch (_) {}
  }
  likeBtn.addEventListener("click", () => react("like"));
  disBtn.addEventListener("click", () => react("dislike"));
  wrap.appendChild(likeBtn);
  wrap.appendChild(disBtn);
  return wrap;
}

// ── Story viewer (full-screen, segmented progress, tap to navigate) ──
let svStories = [];
let svIdx = 0;
let svTimer = null;
function storyAvatarFor(username) {
  const lc = (username || "").toLowerCase();
  if (lc === me.username.toLowerCase()) return me.avatar;
  const c = allChats.find((x) => !x.isGroup && (x.name || "").toLowerCase() === lc);
  return c ? c.avatar : null;
}
async function openStoryViewer(username) {
  try {
    const r = await API.get("/stories/" + encodeURIComponent(username));
    const list = r.stories || [];
    if (!list.length) { toast("No story to show"); return; }
    svStories = list;
    svIdx = 0;
    // Viewing someone else's story marks it seen → their ring goes grey.
    if ((username || "").toLowerCase() !== me.username.toLowerCase()) {
      const latest = list.reduce((a, s) => (s.createdAt > a ? s.createdAt : a), "");
      setStorySeen(username, latest);
      renderCurrent();
    }
    document.getElementById("sv-name").textContent = username;
    // Query by CLASS (not id): avatarNode's image-error fallback swaps in a
    // letterAvatar that keeps the class but drops the id, so id lookups go null.
    const av = avatarNode({ name: username, avatar: storyAvatarFor(username) }, "avatar sv-av");
    const head = document.querySelector(".sv-head");
    const oldAv = head.querySelector(".sv-av");
    if (oldAv) oldAv.replaceWith(av);
    else head.insertBefore(av, head.firstChild);
    const bars = document.getElementById("sv-bars");
    bars.innerHTML = "";
    svStories.forEach(() => {
      const seg = el("div", "sv-seg");
      seg.appendChild(el("div", "sv-seg-fill"));
      bars.appendChild(seg);
    });
    // Only my own stories can be deleted.
    const mine = (username || "").toLowerCase() === me.username.toLowerCase();
    document.getElementById("sv-delete").classList.toggle("hidden", !mine);
    document.getElementById("story-viewer").classList.remove("hidden");
    showStorySeg();
  } catch (e) { console.error("story load failed", e); toast("Couldn't load story"); }
}
function animateFill(fill, ms) {
  if (!fill) return;
  fill.style.transition = "none";
  fill.style.width = "0%";
  void fill.offsetWidth; // reflow so the next transition runs
  fill.style.transition = "width " + ms + "ms linear";
  fill.style.width = "100%";
}
function showStorySeg() {
  clearTimeout(svTimer);
  const stage = document.getElementById("sv-stage");
  stage.innerHTML = "";
  const s = svStories[svIdx];
  if (!s) { closeStoryViewer(); return; }
  const segs = document.querySelectorAll("#sv-bars .sv-seg");
  segs.forEach((seg, i) => {
    const f = seg.querySelector(".sv-seg-fill");
    f.style.transition = "none";
    f.style.width = i < svIdx ? "100%" : "0%";
  });
  const curFill = segs[svIdx] ? segs[svIdx].querySelector(".sv-seg-fill") : null;
  document.getElementById("sv-time").textContent = relReadTime(s.createdAt);
  const url = mediaUrlAbs(s.mediaUrl);
  if (s.mediaType === "video") {
    const v = el("video");
    v.src = url;
    v.autoplay = true;
    v.playsInline = true;
    v.addEventListener("loadedmetadata", () => animateFill(curFill, (v.duration || 5) * 1000));
    v.addEventListener("ended", () => advanceStory(1));
    v.play().catch(() => {});
    stage.appendChild(v);
  } else {
    const img = el("img");
    img.src = url;
    stage.appendChild(img);
    animateFill(curFill, 5000);
    svTimer = setTimeout(() => advanceStory(1), 5000);
  }
}
function advanceStory(dir) {
  clearTimeout(svTimer);
  const next = svIdx + dir;
  if (next >= svStories.length) { closeStoryViewer(); return; }
  svIdx = Math.max(0, next);
  showStorySeg();
}
function closeStoryViewer() {
  clearTimeout(svTimer);
  document.getElementById("story-viewer").classList.add("hidden");
  document.getElementById("sv-stage").innerHTML = "";
  svStories = [];
  svIdx = 0;
}
async function deleteCurrentStory() {
  const s = svStories[svIdx];
  if (!s) return;
  clearTimeout(svTimer);
  if (!(await confirmDialog({ title: "Delete story", body: "This can't be undone.", confirmLabel: "Delete", danger: true }))) return;
  try {
    await API.postAuth("/stories/" + s.id + "/delete", {});
    svStories.splice(svIdx, 1);
    toast("Story deleted");
    refreshMyStoryState(); // update my own ring
    if (!svStories.length) { closeStoryViewer(); return; }
    if (svIdx >= svStories.length) svIdx = svStories.length - 1;
    const bars = document.getElementById("sv-bars");
    bars.innerHTML = "";
    svStories.forEach(() => {
      const seg = el("div", "sv-seg");
      seg.appendChild(el("div", "sv-seg-fill"));
      bars.appendChild(seg);
    });
    showStorySeg();
  } catch (e) { console.error("delete story failed", e); toast("Couldn't delete"); }
}

// ── Add to story / New post — wiring + upload ──
async function addToStory(file) {
  toast("Uploading story…");
  try {
    let mediaUrl, mediaType;
    if ((file.type || "").startsWith("video")) {
      const r = await API.upload("/upload/video", file, videoContentType(file));
      mediaUrl = r.url; mediaType = "video";
    } else {
      mediaUrl = await uploadProfileImage(file); mediaType = "image";
    }
    await API.postAuth("/stories", { mediaUrl, mediaType });
    myHasStory = true;
    renderYouAvatar();
    toast("Added to your story");
  } catch (e) { console.error("add story failed", e); toast("Couldn't add story"); }
}
let postFile = null;
let editingPostId = null;
// Pass a post to edit its text; omit to compose a new one.
function openPostComposer(post) {
  editingPostId = post ? post.id : null;
  document.getElementById("post-text").value = post ? post.text || "" : "";
  postFile = null;
  document.getElementById("post-attach-name").textContent = "";
  document.querySelector("#post-overlay .picker-head").textContent = post ? "Edit post" : "New post";
  // Editing changes the text only — hide the attach row.
  document.querySelector("#post-overlay .post-attach-row").style.display = post ? "none" : "flex";
  document.getElementById("post-save").textContent = post ? "Save" : "Post";
  document.getElementById("post-overlay").classList.remove("hidden");
  document.getElementById("post-text").focus();
}
function closePostComposer() { document.getElementById("post-overlay").classList.add("hidden"); }
async function submitPost() {
  const text = document.getElementById("post-text").value.trim();
  if (editingPostId) {
    const id = editingPostId;
    editingPostId = null;
    closePostComposer();
    try {
      await API.postAuth("/posts/" + id + "/edit", { text });
      loadMyPosts();
      toast("Post updated");
    } catch (e) { console.error("edit post failed", e); toast("Couldn't update"); }
    return;
  }
  if (!text && !postFile) { toast("Add text or a file"); return; }
  closePostComposer();
  toast("Posting…");
  try {
    let mediaUrl = null, mediaType = null;
    if (postFile) {
      if ((postFile.type || "").startsWith("video")) {
        const r = await API.upload("/upload/video", postFile, videoContentType(postFile));
        mediaUrl = r.url; mediaType = "video";
      } else {
        mediaUrl = await uploadProfileImage(postFile); mediaType = "image";
      }
    }
    await API.postAuth("/posts", { text, mediaUrl, mediaType });
    loadMyPosts();
    toast("Posted");
  } catch (e) { console.error("post failed", e); toast("Couldn't post"); }
}
(function wireStoriesPosts() {
  document.getElementById("you-add-story").addEventListener("click", () => document.getElementById("you-story-input").click());
  document.getElementById("you-story-input").addEventListener("change", (e) => {
    const f = e.target.files[0];
    e.target.value = "";
    if (f) addToStory(f);
  });
  document.getElementById("you-new-post").addEventListener("click", () => openPostComposer());
  document.getElementById("post-cancel").addEventListener("click", closePostComposer);
  document.getElementById("post-overlay").addEventListener("click", (e) => { if (e.target.id === "post-overlay") closePostComposer(); });
  document.getElementById("post-attach").addEventListener("click", () => document.getElementById("post-file-input").click());
  document.getElementById("post-file-input").addEventListener("change", (e) => {
    postFile = e.target.files[0] || null;
    document.getElementById("post-attach-name").textContent = postFile ? postFile.name : "";
  });
  document.getElementById("post-save").addEventListener("click", submitPost);
  document.getElementById("sv-close").addEventListener("click", closeStoryViewer);
  document.getElementById("sv-delete").addEventListener("click", deleteCurrentStory);
  document.getElementById("sv-prev").addEventListener("click", () => advanceStory(-1));
  document.getElementById("sv-next").addEventListener("click", () => advanceStory(1));
  document.getElementById("story-viewer").addEventListener("click", (e) => { if (e.target.id === "story-viewer") closeStoryViewer(); });
  document.addEventListener("keydown", (e) => {
    if (document.getElementById("story-viewer").classList.contains("hidden")) return;
    if (e.key === "Escape") closeStoryViewer();
    else if (e.key === "ArrowLeft") advanceStory(-1);
    else if (e.key === "ArrowRight") advanceStory(1);
  });
})();

// Upload an avatar/banner image (compressed to JPEG) → returns its URL.
async function uploadProfileImage(file) {
  let blob = file;
  let ct = imageContentType(file);
  try {
    const jpeg = await fileToJpegBlob(file);
    if (jpeg) { blob = jpeg; ct = "image/jpeg"; }
  } catch (_) {}
  const { url } = await API.upload("/upload/image", blob, ct);
  return url;
}
// ── Circular avatar cropper (pan / zoom / effects) ─────────────────────
// A small modal: drag to reposition, slider/wheel to zoom inside the circle,
// pick a quick effect, then it outputs a square JPEG cropped to the framing.
const CROP_EFFECTS = [
  { name: "Original", filter: "none" },
  { name: "Mono", filter: "grayscale(1)" },
  { name: "Sepia", filter: "sepia(0.7)" },
  { name: "Warm", filter: "saturate(1.25) sepia(0.25) brightness(1.03)" },
  { name: "Cool", filter: "saturate(1.1) hue-rotate(-12deg) brightness(1.02)" },
  { name: "Vivid", filter: "saturate(1.5) contrast(1.08)" },
  { name: "Fade", filter: "saturate(0.8) brightness(1.08) contrast(0.92)" },
];

function openImageCropper(file, onDone) {
  const img = new Image();
  const objUrl = URL.createObjectURL(file);
  img.onerror = () => { URL.revokeObjectURL(objUrl); toast("Couldn't read image"); };
  img.onload = () => buildCropper(img, objUrl, onDone);
  img.src = objUrl;
}

function buildCropper(img, objUrl, onDone) {
  const STAGE = 300; // on-screen crop area (px)
  const OUT = 512;   // output resolution (px)
  let zoom = 1;      // 1..3
  let offX = 0, offY = 0; // pan, in stage px
  let filter = "none";
  // Base scale so the image always covers the stage square at zoom 1.
  const coverScale = Math.max(STAGE / img.naturalWidth, STAGE / img.naturalHeight);

  const overlay = el("div", "crop-overlay");
  const modal = el("div", "crop-modal");
  const title = el("div", "crop-title"); title.textContent = "Position your photo";

  const stage = el("div", "crop-stage");
  stage.style.width = STAGE + "px";
  stage.style.height = STAGE + "px";
  const canvas = document.createElement("canvas");
  canvas.className = "crop-canvas";
  canvas.width = STAGE; canvas.height = STAGE;
  const ring = el("div", "crop-ring"); // circular spotlight guide (WYSIWYG of the round avatar)
  stage.appendChild(canvas);
  stage.appendChild(ring);
  const ctx = canvas.getContext("2d");

  // Zoom row
  const zoomRow = el("div", "crop-zoom");
  const zMinus = el("button", "crop-zbtn"); zMinus.textContent = "–";
  const slider = document.createElement("input");
  slider.type = "range"; slider.min = "1"; slider.max = "3"; slider.step = "0.01"; slider.value = "1";
  slider.className = "crop-slider";
  paintRange(slider);
  const zPlus = el("button", "crop-zbtn"); zPlus.textContent = "+";
  zoomRow.appendChild(zMinus); zoomRow.appendChild(slider); zoomRow.appendChild(zPlus);

  // Effects strip (each is a tiny live thumbnail of the chosen filter)
  const fxTitle = el("div", "crop-fx-title"); fxTitle.textContent = "Effects";
  const fx = el("div", "crop-fx");
  CROP_EFFECTS.forEach((ef) => {
    const b = el("button", "crop-fx-item" + (ef.filter === "none" ? " active" : ""));
    const tc = document.createElement("canvas");
    tc.width = 48; tc.height = 48; tc.className = "crop-fx-thumb";
    const tctx = tc.getContext("2d");
    const ts = Math.max(48 / img.naturalWidth, 48 / img.naturalHeight);
    const tw = img.naturalWidth * ts, th = img.naturalHeight * ts;
    tctx.filter = ef.filter;
    tctx.drawImage(img, (48 - tw) / 2, (48 - th) / 2, tw, th);
    const lab = el("span", "crop-fx-name"); lab.textContent = ef.name;
    b.appendChild(tc); b.appendChild(lab);
    b.addEventListener("click", () => {
      filter = ef.filter;
      fx.querySelectorAll(".crop-fx-item.active").forEach((x) => x.classList.remove("active"));
      b.classList.add("active");
      draw();
    });
    fx.appendChild(b);
  });

  const actions = el("div", "crop-actions");
  const cancel = el("button", "crop-btn crop-cancel"); cancel.textContent = "Cancel";
  const save = el("button", "crop-btn crop-save"); save.textContent = "Set photo";
  actions.appendChild(cancel); actions.appendChild(save);

  modal.appendChild(title);
  modal.appendChild(stage);
  modal.appendChild(zoomRow);
  modal.appendChild(fxTitle);
  modal.appendChild(fx);
  modal.appendChild(actions);
  overlay.appendChild(modal);
  document.body.appendChild(overlay);
  requestAnimationFrame(() => overlay.classList.add("show"));

  function clampPan() {
    const s = coverScale * zoom;
    const maxX = Math.max(0, (img.naturalWidth * s - STAGE) / 2);
    const maxY = Math.max(0, (img.naturalHeight * s - STAGE) / 2);
    offX = Math.max(-maxX, Math.min(maxX, offX));
    offY = Math.max(-maxY, Math.min(maxY, offY));
  }
  function draw() {
    clampPan();
    const s = coverScale * zoom;
    const dw = img.naturalWidth * s, dh = img.naturalHeight * s;
    ctx.clearRect(0, 0, STAGE, STAGE);
    ctx.save();
    ctx.filter = filter;
    ctx.drawImage(img, (STAGE - dw) / 2 + offX, (STAGE - dh) / 2 + offY, dw, dh);
    ctx.restore();
  }

  // Drag to reposition
  let dragging = false, sx = 0, sy = 0, bOffX = 0, bOffY = 0;
  stage.addEventListener("pointerdown", (e) => {
    dragging = true; sx = e.clientX; sy = e.clientY; bOffX = offX; bOffY = offY;
    try { stage.setPointerCapture(e.pointerId); } catch (_) {}
  });
  stage.addEventListener("pointermove", (e) => {
    if (!dragging) return;
    offX = bOffX + (e.clientX - sx);
    offY = bOffY + (e.clientY - sy);
    draw();
  });
  const endDrag = () => { dragging = false; };
  stage.addEventListener("pointerup", endDrag);
  stage.addEventListener("pointercancel", endDrag);
  stage.addEventListener("wheel", (e) => {
    e.preventDefault();
    zoom = Math.max(1, Math.min(3, zoom - e.deltaY * 0.0015));
    slider.value = String(zoom);
    draw();
  }, { passive: false });

  slider.addEventListener("input", () => { zoom = parseFloat(slider.value); draw(); });
  zMinus.addEventListener("click", () => { zoom = Math.max(1, zoom - 0.2); slider.value = String(zoom); draw(); });
  zPlus.addEventListener("click", () => { zoom = Math.min(3, zoom + 0.2); slider.value = String(zoom); draw(); });

  function close() {
    overlay.classList.remove("show");
    document.removeEventListener("keydown", onKey, true);
    setTimeout(() => { overlay.remove(); URL.revokeObjectURL(objUrl); }, 180);
  }
  function onKey(e) { if (e.key === "Escape") { e.preventDefault(); close(); } }
  cancel.addEventListener("click", close);
  overlay.addEventListener("mousedown", (e) => { if (e.target === overlay) close(); });
  document.addEventListener("keydown", onKey, true);

  save.addEventListener("click", () => {
    const out = document.createElement("canvas");
    out.width = OUT; out.height = OUT;
    const octx = out.getContext("2d");
    const ratio = OUT / STAGE;
    const s = coverScale * zoom * ratio;
    const dw = img.naturalWidth * s, dh = img.naturalHeight * s;
    octx.fillStyle = "#000"; octx.fillRect(0, 0, OUT, OUT);
    octx.filter = filter;
    octx.drawImage(img, (OUT - dw) / 2 + offX * ratio, (OUT - dh) / 2 + offY * ratio, dw, dh);
    out.toBlob((blob) => { close(); if (blob && onDone) onDone(blob); }, "image/jpeg", 0.9);
  });

  draw();
}

async function changeYouAvatar(file) {
  if (!file) return;
  // Let the user frame it in the circle (with an effect) first.
  openImageCropper(file, applyCroppedAvatar);
}
async function applyCroppedAvatar(blob) {
  toast("Uploading…");
  try {
    const { url } = await API.upload("/upload/image", blob, "image/jpeg");
    await API.postAuth("/me/profile", { avatar: url });
    me.avatar = url;
    renderYou();
    renderSettings(); // refresh the account card avatar
    toast("Profile photo updated");
  } catch (e) { console.error("avatar update failed", e); toast("Couldn't update photo"); }
}
async function changeYouBanner(file) {
  if (!file) return;
  toast("Uploading…");
  try {
    const url = await uploadProfileImage(file);
    await API.postAuth("/me/profile", { banner: url });
    me.banner = url;
    renderYou();
    toast("Banner updated");
  } catch (e) { console.error("banner update failed", e); toast("Couldn't update banner"); }
}

// Bio editor (styled modal).
const bioOverlay = document.getElementById("bio-overlay");
const bioInput = document.getElementById("bio-input");
function openBioEdit() {
  bioInput.value = me.bio || "";
  bioOverlay.classList.remove("hidden");
  bioInput.focus();
}
function closeBioEdit() { bioOverlay.classList.add("hidden"); }
async function saveBio() {
  const bio = bioInput.value.trim().slice(0, 300);
  closeBioEdit();
  try {
    await API.postAuth("/me/profile", { bio });
    me.bio = bio;
    renderYou();
  } catch (e) { console.error("bio update failed", e); toast("Couldn't save bio"); }
}

// QR code — encodes an add-me link, generated entirely client-side (no network).
function openYouQR() {
  const box = document.getElementById("qr-box");
  box.innerHTML = "";
  const link = location.origin + "/add/" + encodeURIComponent(me.username);
  try {
    if (typeof QRCode !== "undefined") {
      new QRCode(box, {
        text: link,
        width: 208,
        height: 208,
        colorDark: "#1c1c1e",
        colorLight: "#ffffff",
        correctLevel: QRCode.CorrectLevel.M,
      });
    } else {
      box.textContent = link;
    }
  } catch (_) { box.textContent = link; }
  document.getElementById("qr-cap").textContent = "@" + me.username;
  document.getElementById("qr-overlay").classList.remove("hidden");
}
function closeYouQR() { document.getElementById("qr-overlay").classList.add("hidden"); }

// Wire the You-tab controls once (avatar/banner pickers, bio modal, QR).
(function wireYouTab() {
  const avInput = document.getElementById("you-av-input");
  const bannerInput = document.getElementById("you-banner-input");
  document.getElementById("you-av-edit").addEventListener("click", () => avInput.click());
  document.getElementById("you-banner-edit").addEventListener("click", () => bannerInput.click());
  avInput.addEventListener("change", () => { if (avInput.files[0]) changeYouAvatar(avInput.files[0]); avInput.value = ""; });
  bannerInput.addEventListener("change", () => { if (bannerInput.files[0]) changeYouBanner(bannerInput.files[0]); bannerInput.value = ""; });
  document.getElementById("you-name-edit").addEventListener("click", changeName);
  document.getElementById("you-username-edit").addEventListener("click", changeUsername);
  document.getElementById("you-bio-edit").addEventListener("click", openBioEdit);
  document.getElementById("you-bio").addEventListener("click", openBioEdit);
  document.getElementById("bio-cancel").addEventListener("click", closeBioEdit);
  document.getElementById("bio-save").addEventListener("click", saveBio);
  bioOverlay.addEventListener("click", (e) => { if (e.target === bioOverlay) closeBioEdit(); });
  document.getElementById("you-qr-btn").addEventListener("click", openYouQR);
  document.getElementById("qr-close").addEventListener("click", closeYouQR);
  document.getElementById("qr-overlay").addEventListener("click", (e) => { if (e.target.id === "qr-overlay") closeYouQR(); });
})();

// ── New conversation (inline) / New group ──────────────
// PRIVACY: we never list the Alline user directory. Suggestions come only from
// your contacts (people you've chatted with). To reach someone new you type
// their exact username, which we resolve via /search — no browsing all users.
const CHECK_SVG = sfIcon("checkmarkCircleFill");

async function peopleFor(q) {
  const ql = q.trim().toLowerCase();
  let people = contactPeople();
  if (ql) people = people.filter((p) => p.name.toLowerCase().includes(ql));
  // Exact-username lookup for someone who isn't in your contacts yet.
  if (ql && !people.some((p) => p.name.toLowerCase() === ql)) {
    try {
      const r = await API.get("/search?username=" + encodeURIComponent(q.trim()));
      if (
        r && r.user && r.user.username &&
        r.user.username.toLowerCase() !== me.username.toLowerCase() &&
        !people.some((p) => p.name.toLowerCase() === r.user.username.toLowerCase())
      ) {
        people.push({ name: r.user.username, avatar: r.user.avatar || null });
      }
    } catch (_) {}
  }
  return people;
}

function personRow(p, multi) {
  const lc = p.name.toLowerCase();
  const selected = multi && groupSel.has(lc);
  const row = el("div", "chat-row" + (selected ? " selected" : ""));
  row.appendChild(avatarNode({ name: p.label || nameFor(p.name), avatar: p.avatar }));
  const main = el("div", "chat-main");
  const nm = el("div", "chat-name");
  const nmt = el("span", "cn-text");
  nmt.textContent = p.label || nameFor(p.name);
  nm.appendChild(nmt);
  main.appendChild(nm);
  row.appendChild(main);
  if (multi) {
    const check = el("span", "pick-check");
    check.innerHTML = selected ? CHECK_SVG : "";
    row.appendChild(check);
    row.addEventListener("click", () => {
      if (groupSel.has(lc)) groupSel.delete(lc);
      else groupSel.set(lc, p.name);
      renderGroupResults(groupSearch.value);
      updateGroupCreate();
    });
  } else {
    row.addEventListener("click", () => {
      closeNewChat();
      let chat = allChats.find((c) => !c.isGroup && (c.name || "").toLowerCase() === lc);
      if (!chat) chat = { name: p.name, avatar: p.avatar, isGroup: false, status: "accepted" };
      selectChat(chat);
    });
  }
  return row;
}

// New conversation — inline search bar inside the Chats panel.
const viewChats = document.getElementById("view-chats");
const ncInput = document.getElementById("nc-input");
const ncResults = document.getElementById("nc-results");
let ncSeq = 0;
function openNewChat() {
  viewChats.classList.add("searching");
  ncInput.value = "";
  renderNewChatResults("");
  setTimeout(() => ncInput.focus(), 30);
}
function closeNewChat() {
  viewChats.classList.remove("searching");
  ncResults.innerHTML = "";
}
async function renderNewChatResults(q) {
  const seq = ++ncSeq;
  const people = await peopleFor(q);
  if (seq !== ncSeq) return; // a newer keystroke superseded this
  ncResults.innerHTML = "";
  if (people.length === 0) {
    ncResults.innerHTML =
      '<div class="state">' +
      (q.trim() ? "No one found — type an exact username." : "Search your contacts, or type a username.") +
      "</div>";
    return;
  }
  people.forEach((p) => ncResults.appendChild(personRow(p, false)));
}
document.getElementById("new-chat").addEventListener("click", openNewChat);
document.getElementById("nc-back").addEventListener("click", closeNewChat);
ncInput.addEventListener("input", () => renderNewChatResults(ncInput.value));
ncInput.addEventListener("keydown", (e) => { if (e.key === "Escape") closeNewChat(); });

// New group — modal, multi-select from contacts + exact search.
const newgroupOverlay = document.getElementById("newgroup-overlay");
const newgroupList = document.getElementById("group-list");
const groupSearch = document.getElementById("group-search");
const groupNameEl = document.getElementById("group-name");
const newgroupCreate = document.getElementById("newgroup-create");
let groupSel = new Map(); // lowercased username -> display username
let grpSeq = 0;
async function renderGroupResults(q) {
  const seq = ++grpSeq;
  const people = await peopleFor(q);
  if (seq !== grpSeq) return;
  newgroupList.innerHTML = "";
  if (people.length === 0) {
    newgroupList.innerHTML =
      '<div class="picker-empty">' +
      (q.trim() ? "No one found — type an exact username." : "Search your contacts, or type a username.") +
      "</div>";
    return;
  }
  people.forEach((p) => newgroupList.appendChild(personRow(p, true)));
}
function updateGroupCreate() {
  newgroupCreate.disabled = !(groupNameEl.value.trim() && groupSel.size >= 2);
  newgroupCreate.textContent = groupSel.size ? "Create (" + groupSel.size + ")" : "Create";
}
function openNewGroup() {
  groupNameEl.value = "";
  groupSearch.value = "";
  groupSel = new Map();
  updateGroupCreate();
  newgroupOverlay.classList.remove("hidden");
  renderGroupResults("");
  setTimeout(() => groupNameEl.focus(), 50);
}
async function createGroup() {
  const name = groupNameEl.value.trim();
  if (!name || groupSel.size < 2) { toast("Add a name and at least 2 people"); return; }
  newgroupCreate.disabled = true;
  try {
    const members = Array.from(groupSel.values());
    const g = await API.postAuth("/groups", { name, members });
    newgroupOverlay.classList.add("hidden");
    await refreshChats();
    let chat = allChats.find((c) => c.isGroup && c.id === g.id);
    if (!chat) chat = { id: g.id, name: g.name, avatar: g.avatar, isGroup: true, participants: g.participants || [] };
    setView("chats");
    selectChat(chat);
  } catch (e) {
    console.error("create group failed", e);
    toast("Couldn't create group");
    updateGroupCreate();
  }
}
// The "+" create menu, as on Android (AppDropdown → GlassMenu): New Group and
// New Channel, one line each, the same symbols (AppIcons.GroupAdd = person.2.fill,
// AppIcons.Notifications = bell), growing out of the button it opens from.
const NEW_MENU_ICON = {
  group: sfIcon("person2Fill"),
  channel: sfIcon("bell"),
};
let newMenuEl = null;
function closeNewMenu() {
  if (newMenuEl) {
    const m = newMenuEl;
    newMenuEl = null;
    m.classList.add("closing");
    setTimeout(() => m.remove(), 160);
  }
  document.removeEventListener("pointerdown", onNewMenuOutside, true);
}
function onNewMenuOutside(e) {
  const btn = document.getElementById("new-group");
  if (newMenuEl && !newMenuEl.contains(e.target) && !btn.contains(e.target)) closeNewMenu();
}
function openNewMenu() {
  if (newMenuEl) { closeNewMenu(); return; }
  const btn = document.getElementById("new-group");
  const menu = el("div", "msg-menu create-menu");
  menu.setAttribute("role", "menu");
  const items = [
    { type: "group", label: "New Group", icon: NEW_MENU_ICON.group },
    { type: "channel", label: "New Channel", icon: NEW_MENU_ICON.channel },
  ];
  items.forEach((it) => {
    const row = el("button", "mm-item create-mi");
    row.type = "button";
    row.setAttribute("role", "menuitem");
    const ic = el("span", "mm-ic");
    ic.innerHTML = it.icon;
    const lb = el("span", "mm-label");
    lb.textContent = it.label;
    row.appendChild(ic);
    row.appendChild(lb);
    row.addEventListener("click", () => { closeNewMenu(); openCreate(it.type); });
    menu.appendChild(row);
  });
  menu.style.visibility = "hidden";
  document.body.appendChild(menu);
  newMenuEl = menu;
  const r = btn.getBoundingClientRect();
  const mw = menu.offsetWidth;
  let left = r.right - mw; // right-align to the button
  let top = r.bottom + 8;
  if (left < 8) left = 8;
  if (left + mw > window.innerWidth - 8) left = window.innerWidth - mw - 8;
  menu.style.left = left + "px";
  menu.style.top = top + "px";
  menu.style.transformOrigin = "top right";
  menu.style.visibility = "visible";
  document.addEventListener("pointerdown", onNewMenuOutside, true);
}
document.getElementById("new-group").addEventListener("click", openNewMenu);
document.getElementById("newgroup-cancel").addEventListener("click", () => newgroupOverlay.classList.add("hidden"));
newgroupOverlay.addEventListener("click", (e) => { if (e.target === newgroupOverlay) newgroupOverlay.classList.add("hidden"); });
groupSearch.addEventListener("input", () => renderGroupResults(groupSearch.value));
groupNameEl.addEventListener("input", updateGroupCreate);
newgroupCreate.addEventListener("click", createGroup);

// ── New channel / public group (plaintext, invite-based) ──
// Channels: owner-broadcast (only the creator posts). Public groups: anyone
// can post. Both join via an invite link; both are server-stored plaintext
// (no E2E) so anyone can read history on join.
const createOverlay = document.getElementById("create-overlay");
const createHead = document.getElementById("create-head");
const createNameEl = document.getElementById("create-name");
const createDescEl = document.getElementById("create-desc");
const createVisBlock = document.getElementById("create-vis");
const createVisSeg = document.getElementById("create-visibility");
const createVisHint = document.getElementById("create-vis-hint");
const createAvBtn = document.getElementById("create-av");
const createAvInput = document.getElementById("create-av-input");
const createSubmit = document.getElementById("create-submit");
const createForm = document.getElementById("create-form");
const createDone = document.getElementById("create-done");
const createDoneTitle = document.getElementById("create-done-title");
const createInvite = document.getElementById("create-invite");
const createCopyBtn = document.getElementById("create-copy");
const createOpenBtn = document.getElementById("create-open");

let createType = "channel"; // "channel" | "group"
let createVis = "public"; // "public" | "private" (channels only)
let createAvatarUrl = null;
let createdChat = null;

function inviteLinkFor(code) { return "https://u.allinechat.com/join/" + code; }

function refreshCreateUI() {
  const isChannel = createType === "channel";
  createHead.textContent = isChannel ? "New channel" : "New group";
  createNameEl.placeholder = isChannel ? "Channel name" : "Group name";
  createVisSeg.querySelectorAll(".seg-btn").forEach((b) =>
    b.classList.toggle("active", b.dataset.vis === createVis));
  if (createVis === "public") {
    createVisHint.textContent = isChannel
      ? "Anyone with the link can find and join. Only you can post."
      : "Anyone with the link can join and post.";
  } else {
    createVisHint.textContent = isChannel
      ? "Invite-only — only people with the link can join."
      : "Invite-only, end-to-end encrypted.";
  }
}
function updateCreateBtn() { createSubmit.disabled = !createNameEl.value.trim(); }

function openCreate(type) {
  createType = type === "group" ? "group" : "channel";
  createVis = "public";
  createAvatarUrl = null;
  createdChat = null;
  createNameEl.value = "";
  createDescEl.value = "";
  createAvBtn.classList.remove("has-img");
  createAvBtn.style.backgroundImage = "";
  createDone.classList.add("hidden");
  createForm.style.display = "";
  createSubmit.textContent = "Create";
  updateCreateBtn();
  refreshCreateUI();
  createOverlay.classList.remove("hidden");
  setTimeout(() => createNameEl.focus(), 50);
}
function closeCreate() { createOverlay.classList.add("hidden"); }

async function submitCreate() {
  const name = createNameEl.value.trim();
  if (!name) return;
  const isChannel = createType === "channel";
  createSubmit.disabled = true;
  createSubmit.textContent = "Creating…";
  try {
    const body = {
      name,
      members: [],
      avatar: createAvatarUrl || null,
      description: createDescEl.value.trim(),
      visibility: createVis, // public | private — chosen in the modal
    };
    if (isChannel) body.isChannel = true;
    const g = await API.postAuth("/groups", body);
    await refreshChats();
    createdChat = allChats.find((c) => c.isGroup && c.id === g.id) || {
      id: g.id, name: g.name, avatar: g.avatar, isGroup: true,
      isChannel: isChannel, creator: me.username.toLowerCase(),
      participants: g.participants || [me.username.toLowerCase()],
      visibility: body.visibility,
    };
    // Show the invite link.
    createInvite.value = inviteLinkFor(g.inviteCode);
    createDoneTitle.textContent = isChannel ? "Channel created" : "Group created";
    createForm.style.display = "none";
    createDone.classList.remove("hidden");
  } catch (e) {
    console.error("create space failed", e);
    // The server returns a friendly message (e.g. the 3-channel cap), so show it.
    toast(e && e.message && e.message !== "Unauthorized" ? e.message : "Couldn't create — try again");
    createSubmit.disabled = false;
    createSubmit.textContent = "Create";
  }
}

document.getElementById("create-cancel").addEventListener("click", closeCreate);
createOverlay.addEventListener("click", (e) => { if (e.target === createOverlay) closeCreate(); });
createNameEl.addEventListener("input", updateCreateBtn);
createSubmit.addEventListener("click", submitCreate);
createVisSeg.addEventListener("click", (e) => {
  const b = e.target.closest(".seg-btn"); if (!b) return;
  createVis = b.dataset.vis; refreshCreateUI();
});
createAvBtn.addEventListener("click", () => createAvInput.click());
createAvInput.addEventListener("change", () => {
  const f = createAvInput.files[0];
  createAvInput.value = "";
  if (!f) return;
  openImageCropper(f, async (blob) => {
    toast("Uploading…");
    try {
      const { url } = await API.upload("/upload/image", blob, "image/jpeg");
      createAvatarUrl = url;
      createAvBtn.classList.add("has-img");
      createAvBtn.style.backgroundImage = 'url("' + mediaUrlAbs(url) + '")';
    } catch (err) { console.error("avatar upload failed", err); toast("Couldn't upload picture"); }
  });
});
createCopyBtn.addEventListener("click", async () => {
  await copyText(createInvite.value);
  createCopyBtn.textContent = "Copied";
  createCopyBtn.classList.add("done");
  setTimeout(() => { createCopyBtn.textContent = "Copy"; createCopyBtn.classList.remove("done"); }, 1600);
});
createOpenBtn.addEventListener("click", () => {
  closeCreate();
  if (createdChat) { setView("chats"); selectChat(createdChat); }
});

// ── Poll composer (channels / public groups) ───────────
const pollOverlay = document.getElementById("poll-overlay");
const pollHeadEl = document.getElementById("poll-head");
const pollQuestionEl = document.getElementById("poll-question");
const pollOptsEl = document.getElementById("poll-opts");
const pollMultipleEl = document.getElementById("poll-multiple");
const pollMultiRow = document.getElementById("poll-multi-row");
const pollQuizEl = document.getElementById("poll-quiz");
const pollQuizHint = document.getElementById("poll-quiz-hint");
const pollCreateBtn = document.getElementById("poll-create");
const pollImgInput = document.getElementById("poll-img-input");
const pollImgPrev = document.getElementById("poll-img-prev");
const pollAddImgBtn = document.getElementById("poll-add-img");
const POLL_MAX_OPTS = 10;
let pollImageUrl = null;

function pollOptionRows() { return Array.from(pollOptsEl.querySelectorAll(".poll-opt-edit")); }
function pollOptionInputs() { return pollOptionRows().map((r) => r.querySelector("input")); }
function filledPollRows() { return pollOptionRows().filter((r) => r.querySelector("input").value.trim()); }
function updatePollCreate() {
  const filled = filledPollRows();
  let ok = pollQuestionEl.value.trim() && filled.length >= 2;
  if (pollQuizEl.checked) ok = ok && filled.some((r) => r.classList.contains("correct"));
  pollCreateBtn.disabled = !ok;
}
function addPollOptionRow() {
  const rows = pollOptionRows();
  if (rows.length >= POLL_MAX_OPTS) return;
  const row = el("div", "poll-opt-edit");
  const mark = el("button", "poll-correct");
  mark.type = "button";
  mark.tabIndex = -1;
  mark.setAttribute("aria-label", "Mark as correct answer");
  mark.addEventListener("click", () => {
    pollOptionRows().forEach((r) => r.classList.remove("correct"));
    row.classList.add("correct");
    updatePollCreate();
  });
  const inp = el("input", "picker-name poll-opt");
  inp.type = "text";
  inp.maxLength = 100;
  inp.placeholder = "Option " + (rows.length + 1);
  inp.addEventListener("input", () => {
    if (pollOptionInputs().every((i) => i.value.trim())) addPollOptionRow();
    updatePollCreate();
  });
  row.appendChild(mark);
  row.appendChild(inp);
  pollOptsEl.appendChild(row);
}
function applyQuizMode() {
  const on = pollQuizEl.checked;
  pollOptsEl.classList.toggle("quiz", on);
  pollQuizHint.hidden = !on;
  // Quiz is single-choice — multiple-answers can't coexist.
  pollMultiRow.style.display = on ? "none" : "";
  if (on) pollMultipleEl.checked = false;
  pollHeadEl.textContent = on ? "New quiz" : "New poll";
  if (!on) pollOptionRows().forEach((r) => r.classList.remove("correct"));
  updatePollCreate();
}
function openPollComposer() {
  pollQuestionEl.value = "";
  pollMultipleEl.checked = false;
  pollQuizEl.checked = false;
  pollImageUrl = null;
  pollImgPrev.classList.add("hidden");
  pollImgPrev.style.backgroundImage = "";
  pollAddImgBtn.classList.remove("hidden");
  pollOptsEl.innerHTML = "";
  addPollOptionRow();
  addPollOptionRow(); // start with two
  applyQuizMode();
  updatePollCreate();
  pollOverlay.classList.remove("hidden");
  setTimeout(() => pollQuestionEl.focus(), 50);
}
function closePollComposer() { pollOverlay.classList.add("hidden"); }
function submitPoll() {
  if (!current || !socket) return;
  const question = pollQuestionEl.value.trim();
  const filled = filledPollRows();
  const options = filled.map((r) => r.querySelector("input").value.trim());
  if (!question || options.length < 2) return;
  const quiz = pollQuizEl.checked;
  let correct = -1;
  if (quiz) {
    correct = filled.findIndex((r) => r.classList.contains("correct"));
    if (correct < 0) { toast("Mark the correct answer"); return; }
  }
  socket.emit("create_poll", {
    chatId: current.id,
    question,
    options,
    multiple: pollMultipleEl.checked,
    quiz,
    correct,
    image: pollImageUrl || null,
  });
  closePollComposer();
}
pollQuestionEl.addEventListener("input", updatePollCreate);
pollQuizEl.addEventListener("change", applyQuizMode);
pollCreateBtn.addEventListener("click", submitPoll);
document.getElementById("poll-cancel").addEventListener("click", closePollComposer);
pollOverlay.addEventListener("click", (e) => { if (e.target === pollOverlay) closePollComposer(); });
pollAddImgBtn.addEventListener("click", () => pollImgInput.click());
pollImgInput.addEventListener("change", () => {
  const f = pollImgInput.files[0];
  pollImgInput.value = "";
  if (!f) return;
  toast("Uploading…");
  API.upload("/upload/image", f, imageContentType(f)).then(({ url }) => {
    pollImageUrl = url;
    pollImgPrev.style.backgroundImage = 'url("' + mediaUrlAbs(url) + '")';
    pollImgPrev.classList.remove("hidden");
    pollAddImgBtn.classList.add("hidden");
  }).catch((e) => { console.error("poll image upload failed", e); toast("Couldn't upload image"); });
});
document.getElementById("poll-img-x").addEventListener("click", () => {
  pollImageUrl = null;
  pollImgPrev.classList.add("hidden");
  pollImgPrev.style.backgroundImage = "";
  pollAddImgBtn.classList.remove("hidden");
});

// Render a poll inside a message bubble. Results (bars + %) show once you've
// voted or if it's your own poll; tapping an option (un)votes.
function pollNode(m) {
  const poll = m.poll;
  const wrap = el("div", "poll");
  // Optional image at the top.
  if (poll.image) {
    const img = el("div", "poll-img");
    img.style.backgroundImage = 'url("' + mediaUrlAbs(poll.image).replace(/"/g, "%22") + '")';
    wrap.appendChild(img);
  }
  const isQuiz = !!poll.quiz;
  if (isQuiz) {
    const tag = el("div", "poll-tag");
    tag.textContent = "Quiz";
    wrap.appendChild(tag);
  }
  const q = el("div", "poll-q");
  q.textContent = poll.question;
  wrap.appendChild(q);
  const meLc = (me.username || "").toLowerCase();
  const totals = poll.options.map((o) => (o.votes || []).length);
  const totalVotes = totals.reduce((a, b) => a + b, 0);
  const myVotes = poll.options.map((o) => (o.votes || []).some((u) => (u || "").toLowerCase() === meLc));
  const iVoted = myVotes.some(Boolean);
  const myPick = myVotes.findIndex(Boolean);
  const showResults = iVoted || isMine(m);
  const correct = typeof poll.correct === "number" ? poll.correct : -1;
  poll.options.forEach((o, i) => {
    let cls = "poll-opt-row" + (myVotes[i] ? " voted" : "");
    if (showResults && isQuiz) {
      if (i === correct) cls += " correct-ans";
      else if (i === myPick) cls += " wrong-ans";
    }
    const row = el("button", cls);
    row.type = "button";
    const pct = totalVotes ? Math.round((totals[i] / totalVotes) * 100) : 0;
    const top = el("div", "poll-opt-top");
    const txt = el("span", "poll-opt-text");
    txt.textContent = o.text;
    top.appendChild(txt);
    if (showResults && isQuiz && i === correct) { const b = el("span", "poll-mark ok"); b.textContent = "✓"; top.appendChild(b); }
    else if (showResults && isQuiz && i === myPick) { const b = el("span", "poll-mark no"); b.textContent = "✗"; top.appendChild(b); }
    if (showResults) {
      const p = el("span", "poll-opt-pct");
      p.textContent = pct + "%";
      top.appendChild(p);
    }
    row.appendChild(top);
    if (showResults) {
      const bar = el("div", "poll-bar");
      const fill = el("div", "poll-bar-fill");
      fill.style.width = pct + "%";
      bar.appendChild(fill);
      row.appendChild(bar);
    }
    row.addEventListener("click", (e) => {
      if (selectMode) return;
      e.stopPropagation();
      // Quiz answers are final — don't re-emit once answered.
      if (isQuiz && iVoted) return;
      if (socket) socket.emit("vote_poll", { messageId: m.id, optionIndex: i });
    });
    wrap.appendChild(row);
  });
  const foot = el("div", "poll-foot");
  if (isQuiz && iVoted) {
    foot.textContent = (myPick === correct ? "Correct 🎉" : "Incorrect") +
      " · " + totalVotes + " answer" + (totalVotes === 1 ? "" : "s");
  } else {
    foot.textContent = totalVotes === 0
      ? (isQuiz ? "Tap an answer" : "No votes yet")
      : totalVotes + (isQuiz ? " answer" : " vote") + (totalVotes === 1 ? "" : "s");
  }
  wrap.appendChild(foot);
  return wrap;
}
function onPollUpdated(d) {
  if (!d || !d.messageId) return;
  const m = currentMsgs.find((x) => x.id === d.messageId);
  if (!m || !d.poll) return;
  m.poll = d.poll;
  const row = messagesEl.querySelector('.msg-row[data-id="' + d.messageId + '"]');
  const oldPoll = row && row.querySelector(".poll");
  if (oldPoll) oldPoll.replaceWith(pollNode(m)); // in-place, no scroll jump
  else renderMessages();
}

// ════════════════════════════════════════════════════════════
//  Channel post settings + post comments (discussion threads)
// ════════════════════════════════════════════════════════════

// Merge channel-settings fields from a groupDetail / settings payload.
function applyChannelSettings(target, d) {
  if (!target || !d) return;
  if (typeof d.reactionsOn === "boolean") target.reactionsOn = d.reactionsOn;
  if (d.reactionSet === null || Array.isArray(d.reactionSet)) target.reactionSet = d.reactionSet;
  if (typeof d.commentsOn === "boolean") target.commentsOn = d.commentsOn;
  if (typeof d.signMessages === "boolean") target.signMessages = d.signMessages;
  if (typeof d.silentPosts === "boolean") target.silentPosts = d.silentPosts;
}

// Cheap username→avatar-URL cache so the comment avatars don't hammer /search.
const avatarCache = {};
function resolveAvatarCached(username) {
  const lc = (username || "").toLowerCase();
  if (avatarCache[lc] !== undefined) return Promise.resolve(avatarCache[lc]);
  return resolveAvatar(username)
    .then((u) => { avatarCache[lc] = u || null; return avatarCache[lc]; })
    .catch(() => null);
}
// A round avatar for `username` (letter fallback, swapped for the photo async).
function userAvatarNode(username, cls) {
  const lc = (username || "").toLowerCase();
  const cached = avatarCache[lc];
  if (cached) { const img = el("img", cls); img.src = cached; img.alt = username; return img; }
  const d = el("div", cls);
  d.textContent = (username || "?").trim().charAt(0).toUpperCase();
  resolveAvatarCached(username).then((u) => {
    if (!u || !d.isConnected) return;
    const img = el("img", cls);
    img.src = u;
    img.alt = username;
    d.replaceWith(img);
  });
  return d;
}

// "N comments" footer beneath a channel post.
const PC_CHEV = sfIcon("chevronRight");
function commentBar(m) {
  const bar = el("button", "post-comments");
  bar.type = "button";
  const n = m.commentCount || 0;
  const people = (m.commenters || []).slice(-3);
  if (people.length) {
    const avs = el("div", "pc-avs");
    people.forEach((u) => avs.appendChild(userAvatarNode(u, "pc-av")));
    bar.appendChild(avs);
  }
  const label = el("span", "pc-label");
  label.textContent = n > 0 ? n + " comment" + (n === 1 ? "" : "s") : "Leave a comment";
  bar.appendChild(label);
  const chev = el("span", "pc-chev");
  chev.innerHTML = PC_CHEV;
  bar.appendChild(chev);
  bar.addEventListener("click", (e) => { e.stopPropagation(); openComments(m); });
  bar.addEventListener("contextmenu", (e) => e.stopPropagation());
  return bar;
}

// ── Post-settings overlay (composer gear) ──
const CHANNEL_REACT_PALETTE = [
  "👍", "👎", "❤️", "🔥", "🥰", "👏", "😁", "🤔",
  "🤯", "😱", "😢", "🎉", "🤩", "🙏", "👌", "💯",
  "🤣", "⚡", "🍌", "🏆", "💔", "😍", "🤝", "🕊️",
];
const chsetOverlay = document.getElementById("chset-overlay");
const csReactionsSw = document.getElementById("cs-reactions-sw");
const csCommentsSw = document.getElementById("cs-comments-sw");
const csMediaSw = document.getElementById("cs-media-sw");
const csMediaRow = document.getElementById("cs-media-row");
const csSignSw = document.getElementById("cs-sign-sw");
const csSilentSw = document.getElementById("cs-silent-sw");
const csEmojiSec = document.getElementById("cs-emoji-sec");
const csEmojiGrid = document.getElementById("cs-emoji-grid");

function swSet(sw, on) { if (sw) sw.classList.toggle("on", !!on); }
function swOn(sw) { return !!sw && sw.classList.contains("on"); }

function buildChsetEmojiGrid(allowed) {
  csEmojiGrid.innerHTML = "";
  // allowed === null → everything is allowed (all selected).
  const allow = allowed === null ? null : new Set(allowed);
  CHANNEL_REACT_PALETTE.forEach((e) => {
    const b = el("button", "cs-emoji" + (!allow || allow.has(e) ? " on" : ""));
    b.type = "button";
    b.textContent = e;
    b.addEventListener("click", () => b.classList.toggle("on"));
    csEmojiGrid.appendChild(b);
  });
}
function refreshChsetEmojiVisibility() {
  csEmojiSec.classList.toggle("off", !swOn(csReactionsSw));
}
// "Allow media" only matters when comments are on.
function refreshChsetMediaVisibility() {
  if (csMediaRow) csMediaRow.classList.toggle("off", !swOn(csCommentsSw));
}
function openChannelSettings() {
  if (!current || !isChannelOwner(current)) return;
  swSet(csReactionsSw, current.reactionsOn !== false);
  swSet(csCommentsSw, current.commentsOn !== false);
  swSet(csMediaSw, current.commentsMedia !== false);
  swSet(csSignSw, current.signMessages === true);
  swSet(csSilentSw, current.silentPosts === true);
  buildChsetEmojiGrid(Array.isArray(current.reactionSet) && current.reactionSet.length ? current.reactionSet : null);
  refreshChsetEmojiVisibility();
  refreshChsetMediaVisibility();
  chsetOverlay.classList.remove("hidden");
}
function closeChannelSettings() { chsetOverlay.classList.add("hidden"); }
function saveChannelSettings() {
  if (!current || !socket) return;
  const reactionsOn = swOn(csReactionsSw);
  const selected = Array.from(csEmojiGrid.querySelectorAll(".cs-emoji.on")).map((b) => b.textContent);
  const allSelected = selected.length === CHANNEL_REACT_PALETTE.length;
  // null = unrestricted; otherwise the explicit allow-list.
  const reactionSet = !reactionsOn || allSelected ? null : selected;
  const payload = {
    chatId: current.id,
    reactionsOn,
    commentsOn: swOn(csCommentsSw),
    commentsMedia: swOn(csMediaSw),
    signMessages: swOn(csSignSw),
    silentPosts: swOn(csSilentSw),
    reactionSet,
  };
  socket.emit("channel_settings", payload);
  // Optimistic: reflect locally right away.
  applyChannelSettings(current, payload);
  const row = allChats.find((c) => c.isGroup && c.id === current.id);
  if (row) applyChannelSettings(row, payload);
  renderMessages();
  closeChannelSettings();
  toast("Post settings saved");
}
[csReactionsSw, csCommentsSw, csMediaSw, csSignSw, csSilentSw].forEach((sw) => {
  const row = sw && sw.closest(".sc-toggle");
  if (row) row.addEventListener("click", () => {
    sw.classList.toggle("on");
    if (sw === csReactionsSw) refreshChsetEmojiVisibility();
    if (sw === csCommentsSw) refreshChsetMediaVisibility();
  });
});
document.getElementById("cs-cancel").addEventListener("click", closeChannelSettings);
document.getElementById("cs-save").addEventListener("click", saveChannelSettings);
chsetOverlay.addEventListener("click", (e) => { if (e.target === chsetOverlay) closeChannelSettings(); });

function onChannelSettingsUpdated(d) {
  if (!d || !d.chatId) return;
  const row = allChats.find((c) => c.isGroup && c.id === d.chatId);
  if (row) applyChannelSettings(row, d);
  if (current && current.id === d.chatId) {
    applyChannelSettings(current, d);
    if (!chsetOverlay.classList.contains("hidden")) {
      // Keep an open editor in sync if another device changed things.
      openChannelSettings();
    }
    renderMessages();
  }
  // A discussion thread open for this channel → reflect the new media rule.
  if (current && current._comments && current.channelId === d.chatId) {
    if (typeof d.commentsMedia === "boolean") current.allowMedia = d.commentsMedia !== false;
    updateComposerLock();
  }
}

// ── Comments thread (opens full-page in the chat view, like a normal chat) ──
const VIEW_EYE = sfIcon("eye");
const PIN_SVG = sfIcon("pinFill");

function isCommentsView(c) { return !!(c && c._comments); }

// Open a channel post's discussion as a full-page chat (reuses the normal
// chat view: real composer, attachments, reactions, replies — not a custom UI).
async function openComments(post) {
  if (!current || !post || !current.isChannel) return;
  const channel = current;
  const disc = {
    id: channel.id + "::" + post.id,
    _comments: true,
    channelId: channel.id,
    postId: post.id,
    post,
    name: channel.name,
    displayName: channel.name,
    avatar: channel.avatar,
    isGroup: false,
    status: "accepted",
    allowMedia: channel.commentsMedia !== false,
    _channel: channel,
  };
  closeMsgMenu();
  closeProfile();
  exitSelectMode();
  if (composer.classList.contains("recording")) stopRecording(false);
  replyingTo = null;
  editingMessage = null;
  clearStage();
  showComposeContext();
  current = disc;
  homeEl.classList.add("chat-open");
  emptyStateEl.classList.add("hidden");
  chatViewEl.classList.remove("hidden");
  cvTitle.textContent = channel.name;
  cvActions.style.display = "none";
  const newAv = avatarNode({ name: channel.name, avatar: channel.avatar });
  newAv.id = "cv-avatar";
  cvAvatar.replaceWith(newAv);
  cvAvatar = newAv;
  updateCommentsHeader();
  updateComposerLock();
  autoGrowComposer();
  messagesEl.innerHTML = "";
  messagesEl.appendChild(loaderBlock("Loading comments"));
  currentMsgs = [];
  try {
    const list = await API.get(
      "/comments?channelId=" + encodeURIComponent(disc.channelId) +
      "&postId=" + encodeURIComponent(disc.postId)
    );
    if (current !== disc) return;
    currentMsgs = Array.isArray(list) ? list.filter((c) => !c.isDeleted) : [];
    await decryptThread(currentMsgs); // plaintext decode → _plain / _isMedia
    if (current !== disc) return;
    renderMessages();
  } catch (e) {
    if (current === disc) messagesEl.innerHTML = '<div class="state">Couldn\'t load comments.</div>';
  }
}
// Back from a discussion → reopen the channel feed.
function closeComments() {
  if (current && current._comments && current._channel) selectChat(current._channel);
}
function updateCommentsHeader() {
  if (!current || !current._comments) return;
  const n = (current.post && current.post.commentCount) || currentMsgs.length || 0;
  cvStatus.textContent = n > 0 ? n + " comment" + (n === 1 ? "" : "s") : "Comments";
  cvStatus.classList.remove("online");
}
// The pinned original post, shown at the top of the thread.
function commentsPostCard(m) {
  const card = el("div", "co-post");
  const pin = el("div", "co-post-pin");
  pin.innerHTML = PIN_SVG + "<span>Channel post</span>";
  card.appendChild(pin);
  const head = el("div", "co-post-head");
  head.appendChild(avatarNode({ name: current.name, avatar: current.avatar }, "co-post-av"));
  const hb = el("div");
  const nm = el("div", "co-post-name");
  nm.textContent = current.name;
  const tm = el("div", "co-post-time");
  tm.textContent = m.timestamp ? fmtClock(m.timestamp) : "";
  hb.appendChild(nm);
  hb.appendChild(tm);
  head.appendChild(hb);
  card.appendChild(head);
  if (m.poll) card.appendChild(pollNode(m));
  else if (m._isMedia && m._raw) card.appendChild(mediaNode(m._raw));
  else {
    const txt = el("div", "co-post-text");
    linkifyInto(txt, m._plain != null ? m._plain : mediaLabel(m.text));
    card.appendChild(txt);
  }
  const rr = reactionsRow(m);
  if (rr) card.appendChild(rr);
  const foot = el("div", "co-post-foot");
  foot.innerHTML = VIEW_EYE + " <span>" + (m.views || 0) + "</span>";
  card.appendChild(foot);
  return card;
}
// Comment send (text or media payload) — routed from the composer/upload paths.
function emitComment(text) {
  if (!socket || !current || !current._comments) return;
  const reply = replyingTo;
  const payload = { channelId: current.channelId, postId: current.postId, text };
  if (reply) {
    payload.replyToId = reply.id;
    payload.replyToSender = reply.sender;
    payload.replyToText = (reply._plain || "").slice(0, 200);
  }
  socket.emit("add_comment", payload);
}
// Live: a comment arrived for the thread we're viewing.
async function onNewComment(c) {
  if (!c || !c.isComment) return;
  if (!(current && current._comments && current.channelId === c.channelId && current.postId === c.postId)) return;
  if (currentMsgs.some((x) => x.id === c.id)) return;
  await decodeMessage(c);
  if (!(current && current._comments && current.postId === c.postId)) return;
  currentMsgs.push(c);
  renderMessages();
}
function onCommentDeleted(d) {
  if (!d || !d.id) return;
  if (current && current._comments && current.channelId === d.channelId && current.postId === d.postId) {
    const m = currentMsgs.find((x) => x.id === d.id);
    if (m) eraseMessage(d.id);
  }
}
// Live: a post's comment count / commenters changed.
function onPostMeta(d) {
  if (!d || !d.postId) return;
  // Channel feed open → refresh the post's footer in place.
  if (current && current.isChannel) {
    const m = currentMsgs.find((x) => x.id === d.postId);
    if (m) {
      m.commentCount = d.commentCount;
      m.commenters = d.commenters || [];
      const row = messagesEl.querySelector('.msg-row[data-id="' + d.postId + '"]');
      const bar = row && row.querySelector(".post-comments");
      if (bar) bar.replaceWith(commentBar(m));
    }
  }
  // Discussion open for this post → keep the header count in sync.
  if (current && current._comments && current.postId === d.postId) {
    if (current.post) { current.post.commentCount = d.commentCount; current.post.commenters = d.commenters || []; }
    updateCommentsHeader();
  }
}

// ── Profile panel (tap the chat header avatar / name) ──
const profilePanel = document.getElementById("profile-panel");
const ppAvatar = document.getElementById("pp-avatar");
const ppName = document.getElementById("pp-name");
const ppStatus = document.getElementById("pp-status");
const ppActions = document.getElementById("pp-actions");
const ppMedia = document.getElementById("pp-media");
let profileBlocked = false;

// The profile's action icons are the filled glyphs, as the app's tiles.
const PI = {
  call: sfIcon("phoneFill"),
  video: sfIcon("videoFill"),
  mute: sfIcon("bellSlashFill"),
  unmute: sfIcon("bellFill"),
  block: sfIcon("handRaisedFill"),
  clear: sfIcon("deleteOutline"),
  play: sfIcon("playCircleOutline"),
  add: sfIcon("personAdd"),
  edit: sfIcon("edit"),
  leave: sfIcon("logout"),
  x: sfIcon("close"),
  verify: sfIcon("checkmarkCircleFill"),
  watch: sfIcon("playCircleFill"),
  timer: sfIcon("timer"),
};

// Open from the chat header (avatar or name) — 1:1 only.
document.querySelector(".chat-header").addEventListener("click", (e) => {
  if (e.target.closest("#cv-actions") || e.target.closest("#cv-back") || e.target.closest("#cv-hist")) return;
  // Lent to WatchTogether's Messages sidebar: the profile would open behind it.
  if (chatViewEl.classList.contains("in-watch")) return;
  if (current && current._comments) return; // discussion header isn't a profile
  // The whole name pill opens it, not just the photo and the text inside it.
  if (e.target.closest(".cv-who") || e.target.closest("#cv-avatar") || e.target.closest(".cv-titlebox")) openProfile();
});
document.getElementById("pp-close").addEventListener("click", closeProfile);
document.getElementById("pp-menu-btn").addEventListener("click", (e) => {
  e.stopPropagation();
  openProfileMenu(e.currentTarget);
});

function closeProfile() {
  closeProfileMenu();
  profilePanel.classList.remove("open");
}
const membersWrap = document.getElementById("pp-members-wrap");

async function openProfile() {
  if (!current) return;
  if (current.isGroup) { openGroupProfile(); return; }
  membersWrap.classList.add("hidden");
  document.getElementById("pp-group").classList.add("hidden");
  ppAvatar.innerHTML = "";
  ppAvatar.appendChild(avatarNode(current, "avatar pp-av"));
  ppName.textContent = current.displayName || current.name;
  ppStatus.textContent = cvStatus.textContent || "";
  renderProfileActions();
  renderSharedMedia();
  if (window.ProfileMusicWeb) ProfileMusicWeb.renderPeerPill(current.name);
  profilePanel.classList.add("open");
  try {
    const r = await API.get("/blocked");
    profileBlocked = Array.isArray(r.blocked) && r.blocked.includes((current.name || "").toLowerCase());
    renderProfileActions();
  } catch (_) {}
}

function groupCountText() {
  const n = (current.participants || []).length;
  if (current.isChannel) return n + (n === 1 ? " subscriber" : " subscribers");
  return n + (n === 1 ? " member" : " members");
}
// Toggle the info-panel sections for the current space type. Channels get a
// Telegram-style layout: Link + Stats, no member list, no group settings/events.
function applyInfoSections() {
  const ch = !!current.isChannel;
  const hasLink = !!current.inviteCode && (ch || current.visibility === "public");
  membersWrap.classList.toggle("hidden", ch); // hide subscribers for channels
  document.getElementById("pp-link-sec").hidden = !hasLink;
  document.getElementById("pp-stats-sec").hidden = !ch;
  document.getElementById("pp-settings-sec").hidden = ch;
  document.getElementById("pp-events-sec").hidden = ch;
}

function renderPanelGroup() {
  applyInfoSections();
  ppName.textContent = current.name;
  ppStatus.textContent = groupCountText();
  renderGroupAvatar();
  renderGroupActions();
  renderChannelLink();
  renderGroupExtras();
  if (current.isChannel) renderChannelStats();
  else renderMembers();
}

async function openGroupProfile() {
  if (window.ProfileMusicWeb) ProfileMusicWeb.renderPeerPill(null);
  document.getElementById("pp-group").classList.remove("hidden");
  renderPanelGroup();
  renderSharedMedia();
  profilePanel.classList.add("open");
  // Authoritative detail (creator/description/settings/events) for the controls.
  try {
    const d = await API.get("/groups/" + encodeURIComponent(current.id));
    if (!current || current.id !== d.id) return;
    current.participants = d.participants || current.participants;
    current.creator = d.creator;
    current.description = d.description || "";
    current.adminOnly = !!d.adminOnly;
    current.requireApproval = !!d.requireApproval;
    current.isChannel = d.isChannel === true;
    current.visibility = d.visibility || current.visibility || "private";
    current.inviteCode = d.inviteCode || current.inviteCode || null;
    current.events = Array.isArray(d.events) ? d.events : [];
    if (window.AllineEvents) AllineEvents.onGroupDetail(d);
    if (d.name) current.name = d.name;
    if (d.avatar !== undefined) current.avatar = d.avatar;
    renderPanelGroup();
  } catch (_) {}
}

// Invite-link row in the panel (channels + public groups).
function renderChannelLink() {
  const sec = document.getElementById("pp-link-sec");
  const box = document.getElementById("pp-link");
  const show = !!current.inviteCode && (current.isChannel || current.visibility === "public");
  sec.hidden = !show;
  if (!show) { box.innerHTML = ""; return; }
  box.innerHTML = "";
  const row = el("div", "invite-row");
  const inp = el("input", "invite-link");
  inp.type = "text";
  inp.readOnly = true;
  inp.value = inviteLinkFor(current.inviteCode);
  inp.addEventListener("focus", () => inp.select());
  const copy = el("button", "invite-copy");
  copy.type = "button";
  copy.textContent = "Copy";
  copy.addEventListener("click", async () => {
    await copyText(inp.value);
    copy.textContent = "Copied";
    copy.classList.add("done");
    setTimeout(() => { copy.textContent = "Copy"; copy.classList.remove("done"); }, 1600);
  });
  row.appendChild(inp);
  row.appendChild(copy);
  box.appendChild(row);
}

// Telegram-style stat rows (posts / photos / videos / files / links).
const STAT_ICON = {
  posts: sfIcon("description"),
  photos: sfIcon("fileImage"),
  videos: sfIcon("videocam"),
  files: sfIcon("attachFile"),
  links: sfIcon("northEast"),
};
function statRow(icon, n, singular) {
  const row = el("div", "pp-stat");
  const ic = el("span", "pp-stat-ic");
  ic.innerHTML = icon;
  const tx = el("span", "pp-stat-n");
  tx.textContent = n + " " + singular + (n === 1 ? "" : "s");
  row.appendChild(ic);
  row.appendChild(tx);
  return row;
}
function renderChannelStats() {
  const box = document.getElementById("pp-stats");
  const chatId = current.id;
  API.get("/groups/" + encodeURIComponent(chatId) + "/stats").then((s) => {
    if (!current || current.id !== chatId || !current.isChannel) return;
    box.innerHTML = "";
    box.appendChild(statRow(STAT_ICON.posts, s.posts || 0, "post"));
    if (s.photos) box.appendChild(statRow(STAT_ICON.photos, s.photos, "photo"));
    if (s.videos) box.appendChild(statRow(STAT_ICON.videos, s.videos, "video"));
    if (s.files) box.appendChild(statRow(STAT_ICON.files, s.files, "file"));
    if (s.links) box.appendChild(statRow(STAT_ICON.links, s.links, "shared link"));
  }).catch(() => {});
}

// Keep the chat-header count (members/subscribers) live.
function refreshChatHeaderCount() {
  if (!current || !current.isGroup) return;
  const n = (current.participants || []).length;
  cvStatus.textContent = current.isChannel
    ? n + " subscriber" + (n === 1 ? "" : "s")
    : (n ? n + " members" : "Group");
}
function renderGroupActions() {
  ppActions.innerHTML = "";
  ppActions.appendChild(ppTile(current.muted ? PI.unmute : PI.mute, current.muted ? "Unmute" : "Mute", { active: !!current.muted, onClick: toggleMutePeer }));
  // Channels are invite-only broadcast — no manual member-adding.
  if (!current.isChannel) {
    ppActions.appendChild(ppTile(PI.add, "Add", { onClick: openAddMembers }));
  }
  ppActions.appendChild(ppTile(PI.edit, "Rename", { onClick: renameGroup }));
  ppActions.appendChild(ppTile(PI.leave, current.isChannel ? "Unsub" : "Leave", { danger: true, onClick: leaveGroup }));
}
function renderMembers() {
  const wrap = document.getElementById("pp-members");
  wrap.innerHTML = "";
  const meLc = me.username.toLowerCase();
  const creatorLc = (current.creator || "").toLowerCase();
  const amCreator = creatorLc && creatorLc === meLc;
  (current.participants || []).forEach((p) => {
    const lc = (p || "").toLowerCase();
    const row = el("div", "pp-member");
    // Their real picture: the coloured letter first, swapped for the photo
    // once it's known (it used to be the letter for everyone, always).
    const av = letterAvatar({ name: p }, "avatar pp-mem-av");
    row.appendChild(av);
    resolveAvatarCached(p).then((u) => {
      if (!u || !av.isConnected) return;
      const img = el("img", "avatar pp-mem-av");
      img.src = u;
      img.alt = p;
      retryAvatarImage(img, u, () => letterAvatar({ name: p }, "avatar pp-mem-av"));
      av.replaceWith(img);
    });
    const info = el("div", "pp-mem-info");
    const nm = el("div", "pp-mem-name");
    nm.textContent = nameFor(p);
    info.appendChild(nm);
    const t = el("div", "pp-mem-tag");
    const role = groupRole(current, lc);
    const bits = [];
    if (lc === meLc) bits.push("You");
    if (role !== "participant") bits.push(ROLE_LABEL[role]);
    if ((current.silenced || []).includes(lc)) bits.push("Muted");
    if (bits.length) {
      t.textContent = bits.join(" · ");
      info.appendChild(t);
    }
    row.appendChild(info);
    if (lc !== meLc) {
      const more = el("button", "pp-mem-more");
      more.type = "button";
      more.title = "More";
      more.setAttribute("aria-label", "More for " + nameFor(p));
      more.innerHTML = sfIcon("ellipsis");
      more.addEventListener("click", (e) => {
        e.stopPropagation();
        const r = more.getBoundingClientRect();
        openMemberMenu(p, r.right, r.bottom + 4);
      });
      row.appendChild(more);
    }
    wrap.appendChild(row);
  });
}
const renameOverlay = document.getElementById("rename-overlay");
const renameInput = document.getElementById("rename-input");
function renameGroup() {
  if (!current || !current.isGroup) return;
  renameInput.value = current.name || "";
  renameOverlay.classList.remove("hidden");
  setTimeout(() => { renameInput.focus(); renameInput.select(); }, 50);
}
async function confirmRename() {
  if (!current || !current.isGroup) return;
  const name = renameInput.value.trim();
  if (!name) { toast("Enter a group name"); return; }
  renameOverlay.classList.add("hidden");
  if (name === current.name) return;
  try {
    const d = await API.postAuth("/groups/update", { groupId: current.id, name });
    current.name = d.name || name;
    ppName.textContent = current.name;
    cvTitle.textContent = current.name;
    renderCurrent();
    toast("Renamed");
  } catch (e) { toast("Couldn't rename"); }
}
document.getElementById("rename-cancel").addEventListener("click", () => renameOverlay.classList.add("hidden"));
document.getElementById("rename-save").addEventListener("click", confirmRename);
renameOverlay.addEventListener("click", (e) => { if (e.target === renameOverlay) renameOverlay.classList.add("hidden"); });
renameInput.addEventListener("keydown", (e) => {
  if (e.key === "Enter") confirmRename();
  else if (e.key === "Escape") renameOverlay.classList.add("hidden");
});
async function leaveGroup() {
  if (!current || !current.isGroup) return;
  if (!(await confirmDialog({ title: "Leave group", body: 'Leave "' + current.name + '"?', confirmLabel: "Leave", danger: true }))) return;
  const id = current.id;
  try {
    await API.postAuth("/groups/leave", { groupId: id });
    closeProfile();
    allChats = allChats.filter((c) => !(c.isGroup && c.id === id));
    current = null;
    chatViewEl.classList.add("hidden");
    emptyStateEl.classList.remove("hidden");
    homeEl.classList.remove("chat-open");
    renderCurrent();
    toast("Left group");
  } catch (e) { toast("Couldn't leave group"); }
}
// ── Member roles: Participant < Senior < Moderator < Admin < Owner ─────────
// The same rules the server enforces (index.ts moderationError / roleChangeError),
// used here only to decide what the menu offers.
const ROLE_RANK = { participant: 0, senior: 1, moderator: 2, admin: 3, owner: 4 };
const ROLE_LABEL = { participant: "Participant", senior: "Senior", moderator: "Moderator", admin: "Admin", owner: "Owner" };
function groupRole(g, u) {
  const lc = String(u || "").toLowerCase();
  if (String(g.creator || "").toLowerCase() === lc) return "owner";
  const r = (g.roles || {})[lc];
  return r && r !== "owner" && ROLE_RANK[r] != null ? r : "participant";
}
function canModerate(g, actor, target, action) {
  if (actor === target) return false;
  const a = groupRole(g, actor), t = groupRole(g, target);
  if (t === "owner") return false;
  if (a === "owner" || a === "admin") return true;
  if (a === "moderator") return t !== "admin";
  if (a === "senior") return action !== "ban" && t === "participant";
  return false;
}
function canSetRole(g, actor, target, role) {
  if (actor === target) return false;
  const a = groupRole(g, actor), t = groupRole(g, target);
  if (t === "owner") return false;
  if (a === "owner" || a === "admin") return true;
  if (a === "moderator") return t !== "admin" && role !== "admin";
  return false;
}

/** The ⋯ menu on a member: Mute, Role ›, Message, View Profile, Remove, Remove and Ban. */
function openMemberMenu(p, x, y) {
  const g = current;
  if (!g || !g.isGroup) return;
  const meLc = me.username.toLowerCase(), lc = String(p).toLowerCase();
  const muted = (g.silenced || []).includes(lc);
  const items = [];
  if (canModerate(g, meLc, lc, "mute")) {
    items.push({ label: muted ? "Unmute" : "Mute", icon: sfIcon(muted ? "speakerWave" : "speakerSlash"), fn: () => setMemberMuted(g, p, !muted) });
  }
  const roleChoices = ["participant", "senior", "moderator", "admin"].filter((r) => canSetRole(g, meLc, lc, r));
  if (roleChoices.length) {
    items.push({ label: "Role", icon: sfIcon("personCropCircle"), submenu: true, fn: (row) => openRoleMenu(g, p, row) });
  }
  items.push({ label: "Message", icon: sfIcon("bubbleLeftFill"), fn: () => openDmWith(p) });
  items.push({ label: "View Profile", icon: sfIcon("personFill"), fn: async () => { await openDmWith(p); openProfile(); } });
  if (canModerate(g, meLc, lc, "remove")) items.push({ label: "Remove", icon: sfIcon("personCropCircle"), danger: true, fn: () => removeMember(p, false) });
  if (canModerate(g, meLc, lc, "ban")) items.push({ label: "Remove and Ban", icon: sfIcon("nosign"), danger: true, fn: () => removeMember(p, true) });
  openCtxMenu(items, x, y);
}
/** The Role submenu, beside the first menu: a check on the current role. */
function openRoleMenu(g, p, anchorRow) {
  const meLc = me.username.toLowerCase(), lc = String(p).toLowerCase();
  const cur = groupRole(g, lc);
  const sub = el("div", "msg-menu ctx-menu ctx-sub");
  sub.setAttribute("role", "menu");
  ["participant", "senior", "moderator", "admin"].forEach((r) => {
    const allowed = canSetRole(g, meLc, lc, r);
    const row = el("button", "mm-item" + (allowed ? "" : " disabled"));
    row.type = "button";
    row.setAttribute("role", "menuitemradio");
    row.setAttribute("aria-checked", String(r === cur));
    row.disabled = !allowed;
    const ic = el("span", "mm-ic");
    ic.innerHTML = r === cur ? sfIcon("checkmark") : "";
    const lb = el("span", "mm-label");
    lb.textContent = ROLE_LABEL[r];
    row.append(ic, lb);
    row.addEventListener("click", () => { closeCtxMenu(); if (r !== cur) changeRole(g, p, r); });
    sub.appendChild(row);
  });
  // Lives inside the open menu so a click on it isn't "outside", and goes with it.
  sub.style.visibility = "hidden";
  document.body.appendChild(sub);
  const menu = anchorRow.closest(".ctx-menu");
  const mr = menu.getBoundingClientRect(), ar = anchorRow.getBoundingClientRect();
  let left = mr.right + 6;
  if (left + sub.offsetWidth > window.innerWidth - 8) left = mr.left - sub.offsetWidth - 6;
  const top = Math.max(8, Math.min(ar.top - 6, window.innerHeight - sub.offsetHeight - 8));
  menu.appendChild(sub);
  sub.style.position = "fixed";
  sub.style.left = left + "px";
  sub.style.top = top + "px";
  sub.style.visibility = "visible";
}
const ROLE_SKIP_KEY = "groups::skipRoleConfirm";
/** Promoting or demoting asks twice, unless "Do not ask again" was ticked. */
async function changeRole(g, p, role) {
  const name = nameFor(p);
  const promote = ROLE_RANK[role] > ROLE_RANK[groupRole(g, p)];
  if (!getPref(ROLE_SKIP_KEY, false)) {
    const first = await confirmDialog({
      title: (promote ? "Promote " : "Demote ") + name + "?",
      body: name + " will become " + (role === "admin" ? "an " : "a ") + ROLE_LABEL[role] + " in " + g.name + ".",
      confirmLabel: promote ? "Promote" : "Demote",
    });
    if (!first) return;
    const second = await confirmDialog({
      title: "Are you sure?",
      body: "Make " + name + " " + (role === "admin" ? "an " : "a ") + ROLE_LABEL[role] + ". You can change it again later.",
      confirmLabel: "Yes, " + (promote ? "promote" : "demote"),
      check: { label: "Do not ask again", box: true },
    });
    if (!second || !second.ok) return;
    if (second.checked) setPref(ROLE_SKIP_KEY, true);
  }
  try {
    const d = await API.postAuth("/groups/members/role", { groupId: g.id, member: p, role });
    g.roles = (d && d.roles) || g.roles;
    renderPanelGroup();
    toast(name + " is now " + (role === "admin" ? "an " : "a ") + ROLE_LABEL[role]);
  } catch (e) { toast(e && e.message && e.message !== "Unauthorized" ? e.message : "Couldn't change the role"); }
}
async function setMemberMuted(g, p, mute) {
  try {
    const d = await API.postAuth("/groups/members/silence", { groupId: g.id, member: p, silenced: mute });
    g.silenced = (d && d.silenced) || g.silenced;
    renderPanelGroup();
    toast(nameFor(p) + (mute ? " is muted" : " can send again"));
  } catch (e) { toast(e && e.message && e.message !== "Unauthorized" ? e.message : "Couldn't do that"); }
}
async function openDmWith(p) {
  const lc = String(p).toLowerCase();
  const chat = allChats.find((c) => !c.isGroup && String(c.name || "").toLowerCase() === lc) ||
    { name: p, isGroup: false, status: "accepted" };
  setView("chats");
  await selectChat(chat);
}

async function removeMember(p, ban) {
  if (!current || !current.isGroup) return;
  if (!(await confirmDialog({
    title: ban ? "Remove and ban" : "Remove member",
    body: ban ? "Remove " + nameFor(p) + " and stop them rejoining until they're unbanned?" : "Remove " + nameFor(p) + " from the group?",
    confirmLabel: ban ? "Remove and ban" : "Remove", danger: true,
  }))) return;
  try {
    const d = await API.postAuth("/groups/members/remove", { groupId: current.id, member: p, ban: ban === true });
    current.participants = d.participants || current.participants;
    if (d.roles) current.roles = d.roles;
    renderMembers();
    ppStatus.textContent = groupCountText();
    toast((ban ? "Removed and banned " : "Removed ") + nameFor(p));
  } catch (e) { toast(e && e.message && e.message !== "Unauthorized" ? e.message : "Couldn't remove"); }
}

// ── add members to the current group ────────────────────
let addMemSel = new Map();
let addmemSeq = 0;
const addmemOverlay = document.getElementById("addmem-overlay");
const addmemList = document.getElementById("addmem-list");
const addmemSearch = document.getElementById("addmem-search");
const addmemAddBtn = document.getElementById("addmem-add");
function updateAddmemBtn() {
  addmemAddBtn.disabled = addMemSel.size === 0;
  addmemAddBtn.textContent = addMemSel.size ? "Add (" + addMemSel.size + ")" : "Add";
}
function openAddMembers() {
  if (!current || !current.isGroup) return;
  addMemSel = new Map();
  addmemSearch.value = "";
  updateAddmemBtn();
  addmemOverlay.classList.remove("hidden");
  renderAddmem("");
  setTimeout(() => addmemSearch.focus(), 50);
}
async function renderAddmem(q) {
  const seq = ++addmemSeq;
  let people = await peopleFor(q);
  if (seq !== addmemSeq) return;
  const existing = new Set((current.participants || []).map((p) => (p || "").toLowerCase()));
  people = people.filter((p) => !existing.has(p.name.toLowerCase()));
  addmemList.innerHTML = "";
  if (!people.length) {
    addmemList.innerHTML =
      '<div class="picker-empty">' +
      (q.trim() ? "No one found — type an exact username." : "Search your contacts, or type a username.") +
      "</div>";
    return;
  }
  people.forEach((p) => {
    const lc = p.name.toLowerCase();
    const sel = addMemSel.has(lc);
    const row = el("div", "chat-row" + (sel ? " selected" : ""));
    row.appendChild(avatarNode({ name: p.label || nameFor(p.name), avatar: p.avatar }));
    const main = el("div", "chat-main");
    const nm = el("div", "chat-name");
    const t = el("span", "cn-text");
    t.textContent = p.label || nameFor(p.name);
    nm.appendChild(t);
    main.appendChild(nm);
    row.appendChild(main);
    const check = el("span", "pick-check");
    check.innerHTML = sel ? CHECK_SVG : "";
    row.appendChild(check);
    row.addEventListener("click", () => {
      if (addMemSel.has(lc)) addMemSel.delete(lc);
      else addMemSel.set(lc, p.name);
      renderAddmem(q);
      updateAddmemBtn();
    });
    addmemList.appendChild(row);
  });
}
async function confirmAddMembers() {
  if (!current || addMemSel.size === 0) return;
  addmemAddBtn.disabled = true;
  try {
    const members = Array.from(addMemSel.values());
    const d = await API.postAuth("/groups/members/add", { groupId: current.id, members });
    current.participants = d.participants || current.participants;
    addmemOverlay.classList.add("hidden");
    if (profilePanel.classList.contains("open")) {
      renderMembers();
      ppStatus.textContent = groupCountText();
    }
    toast("Added");
  } catch (e) {
    toast("Couldn't add members");
    updateAddmemBtn();
  }
}
addmemSearch.addEventListener("input", () => renderAddmem(addmemSearch.value));
document.getElementById("addmem-cancel").addEventListener("click", () => addmemOverlay.classList.add("hidden"));
addmemAddBtn.addEventListener("click", confirmAddMembers);
addmemOverlay.addEventListener("click", (e) => { if (e.target === addmemOverlay) addmemOverlay.classList.add("hidden"); });

// ── live group sync ─────────────────────────────────────
function onGroupUpdated(d) {
  const id = d && (d.id || d.chatId);
  if (!id) return;
  if (window.AllineEvents) AllineEvents.onGroupDetail(d);
  const chat = allChats.find((c) => c.isGroup && c.id === id);
  if (chat) {
    if (Array.isArray(d.participants)) chat.participants = d.participants;
    if (d.roles) chat.roles = d.roles;
    if (Array.isArray(d.silenced)) chat.silenced = d.silenced;
    if (Array.isArray(d.bannedKeywords)) chat.bannedKeywords = d.bannedKeywords;
    if (d.name) chat.name = d.name;
    if (d.avatar !== undefined) chat.avatar = d.avatar;
    if (d.creator) chat.creator = d.creator;
    applyChannelSettings(chat, d);
  }
  if (current && current.isGroup && current.id === id) {
    if (Array.isArray(d.participants)) current.participants = d.participants;
    if (d.roles) current.roles = d.roles;
    if (Array.isArray(d.silenced)) { current.silenced = d.silenced; updateComposerLock(); }
    if (Array.isArray(d.bannedKeywords)) current.bannedKeywords = d.bannedKeywords;
    if (d.name) { current.name = d.name; cvTitle.textContent = d.name; }
    if (d.creator) current.creator = d.creator;
    applyChannelSettings(current, d);
    if (d.description !== undefined) current.description = d.description;
    if (d.adminOnly !== undefined) current.adminOnly = !!d.adminOnly;
    if (d.requireApproval !== undefined) current.requireApproval = !!d.requireApproval;
    if (Array.isArray(d.events)) current.events = d.events;
    if (d.avatar !== undefined) current.avatar = d.avatar;
    refreshChatHeaderCount(); // live subscriber / member count in the header
    if (profilePanel.classList.contains("open")) renderPanelGroup();
  }
  renderCurrent();
}

// ── group settings: photo / description / permissions / events ──
const groupBox = document.getElementById("pp-group");
const groupPhotoInput = document.getElementById("group-photo-input");
const descOverlay = document.getElementById("desc-overlay");
const descInput = document.getElementById("desc-input");
const CAM_ICON = sfIcon("photoCamera");

function groupIsOwner() { return !!current && (current.creator || "").toLowerCase() === me.username.toLowerCase(); }
function groupCanEdit() { return !!current && (groupIsOwner() || !current.adminOnly); }

function renderGroupAvatar() {
  ppAvatar.innerHTML = "";
  ppAvatar.appendChild(avatarNode(current, "avatar pp-av"));
  const editable = current && current.isGroup && groupCanEdit();
  ppAvatar.classList.toggle("editable", !!editable);
  if (editable) {
    const cam = el("span", "pp-cam");
    cam.innerHTML = CAM_ICON;
    ppAvatar.appendChild(cam);
  }
}
ppAvatar.addEventListener("click", () => {
  if (current && current.isGroup && groupCanEdit()) groupPhotoInput.click();
});
groupPhotoInput.addEventListener("change", async () => {
  const f = groupPhotoInput.files && groupPhotoInput.files[0];
  groupPhotoInput.value = "";
  if (!f || !current || !current.isGroup) return;
  toast("Updating photo…");
  try {
    const jpeg = await fileToJpegBlob(f).catch(() => f);
    const { url } = await API.upload("/upload/image", jpeg, "image/jpeg");
    const d = await API.postAuth("/groups/update", { groupId: current.id, avatar: url });
    current.avatar = d.avatar || url;
    renderGroupAvatar();
    renderCurrent();
    const node = avatarNode(current);
    node.id = "cv-avatar";
    cvAvatar.replaceWith(node);
    cvAvatar = node;
    toast("Photo updated");
  } catch (e) { toast("Couldn't update photo (owner only?)"); }
});

function settingRow(label, value, onClick) {
  const row = el("div", "pp-set-row");
  const l = el("div", "pp-set-label");
  l.textContent = label;
  const v = el("div", "pp-set-val");
  v.textContent = value;
  row.appendChild(l);
  row.appendChild(v);
  row.addEventListener("click", onClick);
  return row;
}
function settingToggle(label, on, onClick) {
  const row = el("div", "pp-set-row");
  const l = el("div", "pp-set-label");
  l.textContent = label;
  const sw = el("span", "pp-switch" + (on ? " on" : ""));
  sw.appendChild(el("span", "pp-switch-knob"));
  row.appendChild(l);
  row.appendChild(sw);
  row.addEventListener("click", onClick);
  return row;
}
function renderGroupExtras() {
  if (!current || !current.isGroup) return;
  const descEl = document.getElementById("pp-desc");
  descEl.innerHTML = "";
  const d = (current.description || "").trim();
  const dt = el("div", "pp-desc-text" + (d ? "" : " muted"));
  dt.textContent = d || (current.isChannel ? "Add a channel description…" : "Add a group description…");
  descEl.appendChild(dt);
  const ed = el("button", "pp-desc-edit");
  ed.type = "button";
  ed.textContent = "Edit";
  ed.addEventListener("click", editDescription);
  descEl.appendChild(ed);

  // Channels use the dedicated Link + Stats sections; settings/events hidden.
  if (current.isChannel) return;

  const setEl = document.getElementById("pp-settings");
  setEl.innerHTML = "";
  setEl.appendChild(settingRow("Who can edit", current.adminOnly ? "Only owner" : "All members", toggleAdminOnly));
  setEl.appendChild(settingToggle("Require approval to join", !!current.requireApproval, toggleRequireApproval));
  const kw = current.bannedKeywords || [];
  setEl.appendChild(settingRow("Banned keywords", kw.length ? String(kw.length) : "None", openBannedKeywords));

  renderEvents();
}
function editDescription() {
  if (!current) return;
  if (!groupCanEdit()) { toast("Only the owner can edit"); return; }
  descInput.value = current.description || "";
  descOverlay.classList.remove("hidden");
  setTimeout(() => descInput.focus(), 50);
}
async function confirmDescription() {
  if (!current) return;
  const description = descInput.value.trim();
  descOverlay.classList.add("hidden");
  try {
    const d = await API.postAuth("/groups/update", { groupId: current.id, description });
    current.description = d.description || "";
    renderGroupExtras();
    toast("Saved");
  } catch (e) { toast("Couldn't save"); }
}
async function toggleAdminOnly() {
  if (!groupIsOwner()) { toast("Only the owner can change this"); return; }
  try {
    const d = await API.postAuth("/groups/settings", { groupId: current.id, adminOnly: !current.adminOnly });
    current.adminOnly = !!d.adminOnly;
    renderGroupExtras();
    renderGroupAvatar();
  } catch (e) { toast("Couldn't update"); }
}
// ── Banned keywords ─────────────────────────────────────────────────────────
// Words that can't be sent in the group. Group chats are end-to-end encrypted,
// so the server never reads them: the sending app checks (as on Android —
// GroupManage.kt bannedKeywordHit: anywhere in the text, any case).
function bannedKeywordHit(text, keywords) {
  const lower = String(text || "").toLowerCase();
  return (keywords || []).find((w) => w && lower.includes(String(w).toLowerCase())) || null;
}
function openBannedKeywords() {
  if (!current || !current.isGroup) return;
  const g = current;
  const canEdit = ROLE_RANK[groupRole(g, me.username)] >= ROLE_RANK.moderator;
  let words = (g.bannedKeywords || []).slice();
  const overlay = el("div", "confirm-overlay");
  const modal = el("div", "confirm-modal kw-editor");
  const h = el("div", "confirm-title");
  h.textContent = "Banned keywords";
  const body = el("div", "confirm-body");
  body.textContent = canEdit
    ? "Messages containing any of these words can't be sent in this group."
    : "Messages containing any of these words can't be sent here. The owner, admins and moderators manage the list.";
  modal.append(h, body);
  let input = null;
  if (canEdit) {
    const row = el("form", "kw-add");
    input = el("input");
    input.type = "text";
    input.maxLength = 40;
    input.placeholder = "Add a word or phrase";
    input.setAttribute("aria-label", "Add a banned keyword");
    const add = el("button", "kw-add-btn");
    add.type = "submit";
    add.textContent = "Add";
    row.append(input, add);
    row.addEventListener("submit", (e) => {
      e.preventDefault();
      const w = input.value.trim().toLowerCase().slice(0, 40);
      if (!w) return;
      if (words.includes(w)) { input.value = ""; return; }
      if (words.length >= 50) { toast("Up to 50 keywords"); return; }
      words.push(w);
      input.value = "";
      paint();
    });
    modal.appendChild(row);
  }
  const list = el("div", "kw-list");
  modal.appendChild(list);
  function paint() {
    list.innerHTML = "";
    if (!words.length) { const e = el("div", "kw-empty"); e.textContent = "No banned keywords yet."; list.appendChild(e); return; }
    words.forEach((w, i) => {
      const chip = el("span", "kw-chip");
      const t = el("span");
      t.textContent = w;
      chip.appendChild(t);
      if (canEdit) {
        const x = el("button", "kw-x");
        x.type = "button";
        x.setAttribute("aria-label", "Remove " + w);
        x.innerHTML = sfIcon("xmark");
        x.addEventListener("click", () => { words.splice(i, 1); paint(); });
        chip.appendChild(x);
      }
      list.appendChild(chip);
    });
  }
  paint();
  const actions = el("div", "confirm-actions");
  const cancel = el("button", "confirm-btn confirm-cancel");
  cancel.textContent = canEdit ? "Cancel" : "Close";
  actions.appendChild(cancel);
  let save = null;
  if (canEdit) {
    save = el("button", "confirm-btn confirm-ok");
    save.textContent = "Save";
    actions.appendChild(save);
  }
  modal.appendChild(actions);
  overlay.appendChild(modal);
  document.body.appendChild(overlay);
  requestAnimationFrame(() => overlay.classList.add("show"));
  if (input) setTimeout(() => input.focus(), 60);
  const close = () => { overlay.classList.remove("show"); setTimeout(() => overlay.remove(), 180); document.removeEventListener("keydown", onKey, true); };
  const onKey = (e) => { if (e.key === "Escape") { e.preventDefault(); close(); } };
  document.addEventListener("keydown", onKey, true);
  cancel.addEventListener("click", close);
  overlay.addEventListener("click", (e) => { if (e.target === overlay) close(); });
  if (save) save.addEventListener("click", async () => {
    save.disabled = true;
    try {
      const d = await API.postAuth("/groups/settings", { groupId: g.id, bannedKeywords: words });
      g.bannedKeywords = (d && d.bannedKeywords) || words;
      close();
      renderGroupExtras();
      toast("Saved");
    } catch (e) {
      save.disabled = false;
      toast(e && e.message && e.message !== "Unauthorized" ? e.message : "Couldn't save");
    }
  });
}
async function toggleRequireApproval() {
  if (!groupIsOwner()) { toast("Only the owner can change this"); return; }
  try {
    const d = await API.postAuth("/groups/settings", { groupId: current.id, requireApproval: !current.requireApproval });
    current.requireApproval = !!d.requireApproval;
    renderGroupExtras();
  } catch (e) { toast("Couldn't update"); }
}
// The events section of the group panel is drawn by events.js: upcoming
// events with live countdowns, past ones folded away, and "+ Add" shown only
// to people the server will let create one.
function renderEvents() {
  const wrap = document.getElementById("pp-events");
  if (!wrap || !current || !window.AllineEvents) return;
  AllineEvents.renderProfileSection(wrap, current, document.getElementById("pp-evt-add"));
}
document.getElementById("desc-cancel").addEventListener("click", () => descOverlay.classList.add("hidden"));
document.getElementById("desc-save").addEventListener("click", confirmDescription);
descOverlay.addEventListener("click", (e) => { if (e.target === descOverlay) descOverlay.classList.add("hidden"); });
document.getElementById("pp-evt-add").addEventListener("click", () => {
  if (current && window.AllineEvents) AllineEvents.openEditor(current.id);
});
function onChatDeleted(d) {
  const id = d && d.chatId;
  if (!id) return;
  allChats = allChats.filter((c) => c.id !== id);
  if (current && current.id === id) {
    closeProfile();
    current = null;
    chatViewEl.classList.add("hidden");
    emptyStateEl.classList.remove("hidden");
    homeEl.classList.remove("chat-open");
  }
  renderCurrent();
}

function ppTile(icon, label, opts) {
  opts = opts || {};
  const b = el("button", "pp-tile" + (opts.active ? " active" : "") + (opts.danger ? " danger" : ""));
  b.type = "button";
  b.innerHTML = '<span class="pp-tile-ic">' + icon + '</span><span class="pp-tile-lb">' + label + "</span>";
  b.addEventListener("click", opts.onClick || (() => {}));
  return b;
}
function renderProfileActions() {
  if (!current) return;
  ppActions.innerHTML = "";
  ppActions.appendChild(ppTile(PI.call, "Call", { onClick: () => Call.start(current.name, "audio") }));
  ppActions.appendChild(ppTile(PI.video, "Video", { onClick: () => Call.start(current.name, "video") }));
  if (window.AllineWatch) {
    ppActions.appendChild(ppTile(PI.watch, "Watch", { onClick: () => AllineWatch.openPicker(current.name) }));
  }
  ppActions.appendChild(ppTile(current.muted ? PI.unmute : PI.mute, current.muted ? "Unmute" : "Mute", { active: !!current.muted, onClick: toggleMutePeer }));
  ppActions.appendChild(ppTile(PI.block, profileBlocked ? "Unblock" : "Block", { active: profileBlocked, danger: !profileBlocked, onClick: toggleBlockPeer }));
  ppActions.appendChild(ppTile(PI.verify, "Verify", { onClick: openSafetyNumbers }));
}
async function toggleMutePeer() {
  if (!current || !current.id) { toast("Send a message first"); return; }
  try {
    const r = await API.postAuth("/chats/mute", { chatId: current.id, muted: !current.muted });
    current.muted = !!r.muted;
    // Re-render the RIGHT action tiles — groups/channels have no call/video.
    if (current.isGroup) renderGroupActions();
    else renderProfileActions();
    renderCurrent(); // update the mute icon + badge colour in the list
    updateNavBadge(); // muting drops it from the nav count
    updateChannelBar(); // keep the channel MUTE-bar label in sync
    // In-thread service line confirming the action (ephemeral, session-only).
    const who = current.isChannel ? "this channel" : current.isGroup ? "this group" : current.name;
    if (current.muted) pushLocalNotice("You silenced notifications for " + who, MOON_SVG);
    else pushLocalNotice("You unmuted " + who);
    toast(current.muted ? "Muted" : "Unmuted");
  } catch (_) { toast("Couldn't update mute"); }
}
async function toggleBlockPeer() {
  if (!current) return;
  try {
    await API.postAuth(profileBlocked ? "/unblock" : "/block", { targetUsername: current.name });
    profileBlocked = !profileBlocked;
    renderProfileActions();
    toast(profileBlocked ? "Blocked" : "Unblocked");
  } catch (_) { toast("Couldn't update block"); }
}

function renderSharedMedia() {
  ppMedia.innerHTML = "";
  const items = currentMsgs.filter(
    (m) => !m.isDeleted && m._raw && (m._raw.startsWith("[IMAGE]") || m._raw.startsWith("[VIDEO]"))
  );
  if (items.length === 0) {
    ppMedia.innerHTML = '<div class="pp-media-empty">No shared media yet.</div>';
    return;
  }
  items
    .slice()
    .reverse()
    .forEach((m) => {
      const raw = m._raw;
      const cell = el("div", "pp-mcell");
      if (raw.startsWith("[IMAGE]")) {
        const url = mediaUrlAbs(raw.slice(7).split("|")[0]);
        const img = el("img");
        img.src = url;
        img.loading = "lazy";
        cell.appendChild(img);
        cell.addEventListener("click", () => openChatMedia(m.id, "image", url));
      } else {
        const p = raw.slice(7).split("|");
        const vurl = mediaUrlAbs(p[0]);
        const poster = p[1] ? mediaUrlAbs(p[1]) : "";
        if (poster) {
          const img = el("img");
          img.src = poster;
          img.loading = "lazy";
          cell.appendChild(img);
        }
        const play = el("span", "pp-play");
        play.innerHTML = PI.play;
        cell.appendChild(play);
        cell.addEventListener("click", () => openChatMedia(m.id, "video", vurl, poster));
      }
      ppMedia.appendChild(cell);
    });
}

// 3-dot profile menu (reuses .msg-menu styling).
let ppMenuEl = null;
function closeProfileMenu() {
  if (ppMenuEl) { ppMenuEl.remove(); ppMenuEl = null; }
  document.removeEventListener("pointerdown", onPpMenuOutside, true);
}
function onPpMenuOutside(e) {
  if (e.target.closest && e.target.closest("#pp-menu-btn")) return;
  if (ppMenuEl && !ppMenuEl.contains(e.target)) closeProfileMenu();
}

/**
 * Safety numbers for this conversation.
 *
 * The server decides which devices a message is encrypted to, so a server that
 * quietly adds a device of its own reads everything sent afterwards while the
 * ciphertext still looks completely normal. Comparing these six-digit numbers
 * over some other channel — in person, on a call, anywhere the server is not
 * in the middle — is what makes that visible. The digits are computed exactly
 * as Android and the server compute them, so comparing across platforms works.
 *
 * Fetched live, never from a cache: a cache the server filled cannot be used
 * to check the server.
 */
// ─── Security code ────────────────────────────────────────────────────────
//
// One 30-digit code per contact, covering every trusted device on both
// accounts (E2E.securityInfo). Verification is remembered against the
// CONTACT's device fingerprint only, so cleaning up your own devices doesn't
// undo it; a change on their side raises a notice in the chat.

const Safety = {
  _key() { return "alline_safety_" + me.username.toLowerCase(); },
  _all() {
    try { return JSON.parse(localStorage.getItem(this._key()) || "{}") || {}; } catch (_) { return {}; }
  },
  _save(all) { try { localStorage.setItem(this._key(), JSON.stringify(all)); } catch (_) {} },
  _get(peer) { return this._all()[peer.toLowerCase()] || {}; },
  _put(peer, rec) { const all = this._all(); all[peer.toLowerCase()] = rec; this._save(all); },
  status(peer, peerFp) {
    const v = this._get(peer).v;
    return !v ? "unverified" : v === peerFp ? "verified" : "changed";
  },
  // First sighting is silent (trust on first use); a later difference leaves
  // a notice that stays until the sheet is opened or it's re-verified.
  observe(peer, peerFp) {
    const r = this._get(peer);
    if (r.s === peerFp) return;
    if (r.s) { r.c = Date.now(); r.wv = !!r.v; }
    r.s = peerFp;
    this._put(peer, r);
  },
  notice(peer) { const r = this._get(peer); return r.c ? { wasVerified: !!r.wv } : null; },
  dismiss(peer) { const r = this._get(peer); delete r.c; delete r.wv; this._put(peer, r); },
  markVerified(peer, peerFp) { this._put(peer, { v: peerFp, s: peerFp }); },
  clear(peer) { const r = this._get(peer); delete r.v; this._put(peer, r); },
};

async function checkSecurityCode(chat) {
  if (!chat || chat.isGroup || chat.isChannel) return;
  if ((chat.name || "").toLowerCase() === me.username.toLowerCase()) return;
  let info = null;
  try { info = await E2E.securityInfo(chat.name); } catch (_) { return; }
  if (!info || !sameChat(current, chat)) return;
  // The served device lists don't match the public key log: the one case
  // where the SERVER is the suspect. Said plainly, and before anything else.
  if (info.logOk === false) {
    pushLocalNotice(
      "@" + chat.name + "'s devices don't match Alline's public key log. Don't send anything private until you've compared security codes.",
      PI.verify, () => openSafetyNumbers(), true);
    return;
  }
  Safety.observe(chat.name, info.peerFp);
  const n = Safety.notice(chat.name);
  if (!n) return;
  pushLocalNotice(
    n.wasVerified
      ? "@" + chat.name + "'s devices changed since you verified them · Verify"
      : "Your security code with @" + chat.name + " changed · Verify",
    PI.verify,
    () => openSafetyNumbers(),
    n.wasVerified
  );
}

async function openSafetyNumbers() {
  if (!current || current.isGroup || current.isChannel) { toast("Not available here"); return; }
  const peer = current.name;

  const modal = el("div", "confirm-modal sas-modal");
  const head = el("div", "sas-head");
  head.textContent = "Security code";
  const body = el("div", "sas-body");
  body.textContent = "Loading\u2026";
  const actions = el("div", "sas-actions");
  const close = el("button", "btn sas-close");
  close.type = "button";
  close.textContent = "Done";
  modal.appendChild(head);
  modal.appendChild(body);
  modal.appendChild(actions);
  modal.appendChild(close);

  const overlay = el("div", "confirm-overlay");
  overlay.appendChild(modal);
  document.body.appendChild(overlay);
  // .confirm-overlay is opacity:0 until .show is added — without this the sheet
  // is in the DOM, fully interactive, and completely invisible. On the next
  // frame, so the fade actually has two states to run between.
  requestAnimationFrame(() => overlay.classList.add("show"));
  // Let the fade finish before the node leaves, matching confirmDialog.
  const dismiss = () => {
    overlay.classList.remove("show");
    setTimeout(() => overlay.remove(), 200);
  };
  close.addEventListener("click", dismiss);
  overlay.addEventListener("click", (e) => { if (e.target === overlay) dismiss(); });

  let info = null;
  try { info = await E2E.securityInfo(peer); } catch (_) {}
  if (!info) { body.textContent = "Couldn't load the device lists."; return; }
  let proto = null;
  try { proto = await E2E.chatProtocol(peer); } catch (_) {}
  // Opening the sheet acknowledges a pending change notice.
  Safety.observe(peer, info.peerFp);
  Safety.dismiss(peer);

  function render() {
    body.innerHTML = "";
    actions.innerHTML = "";
    const st = Safety.status(peer, info.peerFp);
    const chip = el("div", "sas-chip " + st);
    chip.textContent = st === "verified" ? "Verified" : st === "changed" ? "Changed since you verified" : "Not verified";
    body.appendChild(chip);

    const qr = el("div", "sas-qr");
    try {
      if (typeof QRCode !== "undefined") {
        new QRCode(qr, {
          text: info.qr, width: 184, height: 184,
          colorDark: "#1c1c1e", colorLight: "#ffffff", correctLevel: QRCode.CorrectLevel.M,
        });
      }
    } catch (_) {}
    body.appendChild(qr);

    // 6 groups of 5, three per line — easy to read aloud.
    const code = el("div", "sas-code");
    const g = info.code.match(/\d{5}/g) || [];
    code.textContent = g.slice(0, 3).join(" ") + "\n" + g.slice(3).join(" ");
    body.appendChild(code);

    // Which protocol this chat uses, and what (if anything) holds it back.
    if (proto) {
      const pchip = el("div", "sas-chip " + (proto.protocol === "E2E3" ? "verified" : ""));
      pchip.style.marginTop = "10px";
      pchip.textContent = proto.protocol === "E2E3"
        ? (proto.pq ? "Lockstep · forward secrecy · post-quantum" : "Lockstep · forward secrecy")
        : "Older encryption";
      body.appendChild(pchip);
      if (proto.protocol !== "E2E3" && proto.blockers.length) {
        const why = el("div", "sas-note");
        why.textContent = "Because " + proto.blockers.slice(0, 4).join(", ") +
          (proto.blockers.length > 4 ? " and " + (proto.blockers.length - 4) + " more" : "") +
          " can't use Lockstep yet. Update or remove " + (proto.blockers.length === 1 ? "it" : "them") + ".";
        body.appendChild(why);
      }
    }

    // Key transparency status for this pair of accounts.
    if (info.logOk !== null && info.logOk !== undefined) {
      const kt = el("div", "sas-chip " + (info.logOk ? "verified" : "changed"));
      kt.style.marginTop = "10px";
      kt.textContent = info.logOk ? "Matches the public key log" : "Doesn't match the public key log";
      body.appendChild(kt);
    }

    const note = el("div", "sas-note");
    note.textContent =
      "If @" + peer + " sees the same numbers, nobody \u2014 Alline's servers included \u2014 has added a " +
      "device to this conversation. Compare them in person or on a call, or scan this with the Alline app on their phone. " +
      "Covers your " + info.myDevices + " and their " + info.peerDevices + " devices.";
    body.appendChild(note);

    const btn = el("button", "confirm-btn " + (st === "verified" ? "confirm-cancel" : "confirm-ok"));
    btn.type = "button";
    btn.textContent = st === "verified" ? "Clear verification" : "Numbers match \u2014 mark verified";
    btn.addEventListener("click", () => {
      if (st === "verified") Safety.clear(peer);
      else { Safety.markVerified(peer, info.peerFp); toast("Verified"); }
      render();
    });
    actions.appendChild(btn);
  }
  render();
}

function openProfileMenu(btn) {
  if (ppMenuEl) { closeProfileMenu(); return; }
  if (!current) return;
  const items = current.isGroup
    ? [
        { label: "Rename group", icon: PI.edit, fn: renameGroup },
        { label: "Add people", icon: PI.add, fn: openAddMembers },
        { label: current.muted ? "Unmute" : "Mute", icon: PI.mute, fn: toggleMutePeer },
        { label: "Clear chat", icon: PI.clear, fn: clearChatHistory },
        { label: "Leave group", icon: PI.leave, fn: leaveGroup, danger: true },
      ]
    : [
        { label: current.muted ? "Unmute" : "Mute", icon: PI.mute, fn: toggleMutePeer },
        { label: "Clear chat", icon: PI.clear, fn: clearChatHistory },
        { label: profileBlocked ? "Unblock" : "Block", icon: PI.block, fn: toggleBlockPeer, danger: !profileBlocked },
      ];
  // The row states the timer, so the menu answers "is it on?" by itself
  // (Android: UserInfoScreen). Channels have no such setting; bots can't honour it.
  if (!current.isChannel && !isBotChat(current)) {
    const ttl = current.disappearingTtlMs || 0;
    const row = {
      label: ttl > 0 ? "Disappearing · " + Disappearing.label(ttl) : "Disappearing messages",
      icon: PI.timer,
      fn: () => Disappearing.openSheet(current),
    };
    items.splice(items.length - 1, 0, row);
  }
  const menu = el("div", "msg-menu");
  items.forEach((it) => {
    const row = el("button", "mm-item" + (it.danger ? " danger" : ""));
    row.type = "button";
    const ic = el("span", "mm-ic");
    ic.innerHTML = it.icon;
    const lb = el("span", "mm-label");
    lb.textContent = it.label;
    row.appendChild(ic);
    row.appendChild(lb);
    row.addEventListener("click", () => { closeProfileMenu(); it.fn(); });
    menu.appendChild(row);
  });
  menu.style.visibility = "hidden";
  document.body.appendChild(menu);
  ppMenuEl = menu;
  const r = btn.getBoundingClientRect();
  const mw = menu.offsetWidth;
  let left = Math.max(8, r.right - mw);
  menu.style.left = left + "px";
  menu.style.top = r.bottom + 6 + "px";
  menu.style.transformOrigin = "top right";
  menu.style.visibility = "visible";
  document.addEventListener("pointerdown", onPpMenuOutside, true);
}
async function clearChatHistory() {
  if (!current || !current.id) { toast("Nothing to clear"); return; }
  try {
    await API.postAuth("/chats/delete", { chatId: current.id, alsoForPeer: false });
    currentMsgs = [];
    renderMessages();
    renderSharedMedia();
    toast("Chat cleared");
    refreshChats();
  } catch (_) { toast("Couldn't clear chat"); }
}

// ═══════════════ SESSION-HARDENING MODALS (sessions + change password) ═══════
// Self-contained overlays (inline-styled so they don't depend on the settings
// CSS). Both use the session APIs added for the token-theft hardening.
function _hmOverlay(title) {
  const overlay = el("div");
  overlay.style.cssText =
    "position:fixed;inset:0;z-index:9000;display:flex;align-items:center;justify-content:center;" +
    "background:rgba(0,0,0,.55);backdrop-filter:blur(6px);-webkit-backdrop-filter:blur(6px);";
  const card = el("div");
  card.style.cssText =
    "width:min(440px,92vw);max-height:82vh;overflow:auto;border-radius:22px;padding:22px;" +
    "background:var(--card,#1c1c1e);color:var(--text,#fff);box-shadow:0 24px 70px rgba(0,0,0,.5);" +
    "font-family:inherit;";
  const head = el("div");
  head.style.cssText = "display:flex;align-items:center;justify-content:space-between;margin-bottom:14px;";
  const h = el("div"); h.textContent = title;
  h.style.cssText = "font-size:19px;font-weight:700;";
  const x = el("button"); x.textContent = "✕";
  x.style.cssText = "border:none;background:transparent;color:inherit;font-size:18px;cursor:pointer;opacity:.6;";
  const close = () => { try { document.body.removeChild(overlay); } catch (_) {} };
  x.addEventListener("click", close);
  overlay.addEventListener("click", (e) => { if (e.target === overlay) close(); });
  head.appendChild(h); head.appendChild(x);
  const body = el("div");
  card.appendChild(head); card.appendChild(body);
  overlay.appendChild(card);
  document.body.appendChild(overlay);
  return { overlay, body, close };
}
function _hmInput(placeholder, type) {
  const i = el("input"); i.type = type || "text"; i.placeholder = placeholder;
  i.style.cssText =
    "width:100%;box-sizing:border-box;margin:6px 0;padding:12px 14px;border-radius:12px;" +
    "border:1px solid rgba(255,255,255,.14);background:rgba(255,255,255,.06);color:inherit;font-size:15px;";
  return i;
}
function _hmButton(label, primary) {
  const b = el("button"); b.textContent = label;
  b.style.cssText =
    "width:100%;margin-top:12px;padding:13px;border:none;border-radius:12px;cursor:pointer;font-size:15px;font-weight:600;" +
    (primary
      ? "background:var(--accent,#007AFF);color:#fff;"
      : "background:rgba(255,255,255,.10);color:inherit;");
  return b;
}
function _hmAgo(ms) {
  if (!ms) return "";
  const s = Math.max(1, Math.floor((Date.now() - ms) / 1000));
  if (s < 60) return "just now";
  const m = Math.floor(s / 60); if (m < 60) return m + "m ago";
  const h = Math.floor(m / 60); if (h < 24) return h + "h ago";
  const d = Math.floor(h / 24); return d + "d ago";
}

async function openSessionsModal() {
  const M = _hmOverlay("Active sessions");
  const list = el("div"); M.body.appendChild(list);
  const render = (sessions) => {
    list.innerHTML = "";
    if (!sessions.length) { list.textContent = "No active sessions."; return; }
    sessions.forEach((s) => {
      const row = el("div");
      row.style.cssText =
        "display:flex;align-items:center;gap:12px;padding:12px 0;border-bottom:1px solid rgba(255,255,255,.08);";
      const info = el("div"); info.style.cssText = "flex:1;min-width:0;";
      const t = el("div");
      t.style.cssText = "font-weight:600;font-size:15px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;display:flex;align-items:center;gap:7px;";
      const name = el("span");
      name.textContent = s.deviceLabel + (s.current ? " · This device" : "");
      t.appendChild(name);
      // Live state dot: green while someone is actually on that session, amber
      // while it's signed in but idle. Refreshed on a timer below, so a second
      // person opening your account shows up without reloading.
      if (s.status === "displaying" || s.status === "background") {
        const dot = el("span");
        const green = s.status === "displaying";
        dot.style.cssText =
          "width:8px;height:8px;border-radius:50%;flex:0 0 auto;background:" +
          (green ? "#34c759" : "#ff9f0a") + ";" +
          (green ? "box-shadow:0 0 0 3px rgba(52,199,89,.18);" : "");
        dot.title = green ? "In use right now" : "Signed in, not in use";
        t.appendChild(dot);
      }
      const sub = el("div");
      const bits = [];
      if (s.ip) bits.push(s.ip);
      bits.push(
        s.status === "displaying" ? "In use right now"
          : s.status === "background" ? "In the background"
          : "last seen " + _hmAgo(s.lastSeenAt)
      );
      sub.textContent = bits.join(" · ");
      sub.style.cssText = "font-size:12px;opacity:.55;margin-top:2px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;";
      info.appendChild(t); info.appendChild(sub);
      row.appendChild(info);
      if (!s.current) {
        const btn = el("button"); btn.textContent = "Sign out";
        btn.style.cssText =
          "border:none;background:rgba(255,59,48,.15);color:#ff453a;padding:8px 12px;border-radius:10px;cursor:pointer;font-size:13px;font-weight:600;";
        btn.addEventListener("click", async () => {
          btn.disabled = true; btn.textContent = "…";
          try { await API.postAuth("/sessions/" + encodeURIComponent(s.tokenId) + "/revoke", {}); refresh(); }
          catch (e) { btn.disabled = false; btn.textContent = "Sign out"; toast((e && e.message) || "Couldn't sign out"); }
        });
        row.appendChild(btn);
      }
      list.appendChild(row);
    });
    // Sign out everywhere (password-gated).
    const all = _hmButton("Sign out all other sessions", false);
    all.style.color = "#ff453a";
    all.addEventListener("click", () => signOutEverywhere(refresh));
    list.appendChild(all);
  };
  async function refresh() {
    try {
      const r = await API.get("/sessions");
      render(r.sessions || []);
    } catch (e) {
      list.textContent = (e && e.message) || "Couldn't load sessions.";
    }
  }
  list.textContent = "Loading…";
  refresh();
  // Keep it live: someone signing in elsewhere, or going idle, shows up within
  // a few seconds instead of needing the modal reopened. Stops as soon as the
  // modal is gone so a closed dialog isn't polling forever.
  const tick = setInterval(() => {
    if (!list.isConnected) { clearInterval(tick); return; }
    refresh();
  }, 5000);
}

function signOutEverywhere(after) {
  const M = _hmOverlay("Sign out other sessions");
  const p = el("div");
  p.textContent = "Enter your password to sign out every other session. This device stays signed in.";
  p.style.cssText = "font-size:14px;opacity:.7;margin-bottom:6px;";
  const pw = _hmInput("Your password", "password");
  const go = _hmButton("Sign out everywhere", true);
  go.addEventListener("click", async () => {
    if (!pw.value) { pw.focus(); return; }
    go.disabled = true; go.textContent = "Signing out…";
    try {
      const r = await API.postAuth("/sessions/revoke-all", { password: pw.value, keepCurrent: true });
      toast("Signed out " + (r.revoked || 0) + " other session" + ((r.revoked === 1) ? "" : "s"));
      M.close();
      if (after) after();
    } catch (e) {
      go.disabled = false; go.textContent = "Sign out everywhere";
      toast((e && e.message) || "Couldn't sign out");
    }
  });
  M.body.appendChild(p); M.body.appendChild(pw); M.body.appendChild(go);
  setTimeout(() => pw.focus(), 50);
}

function openChangePasswordModal() {
  const M = _hmOverlay("Change password");
  const cur = _hmInput("Current password", "password");
  const nw = _hmInput("New password (min 8)", "password");
  const cf = _hmInput("Confirm new password", "password");
  const note = el("div");
  note.textContent = "Changing your password signs out all your other sessions.";
  note.style.cssText = "font-size:12px;opacity:.55;margin:8px 2px 0;";
  const go = _hmButton("Update password", true);
  go.addEventListener("click", async () => {
    if (nw.value.length < 8) { toast("New password must be at least 8 characters"); return; }
    if (nw.value !== cf.value) { toast("Passwords don't match"); return; }
    go.disabled = true; go.textContent = "Updating…";
    try {
      await API.postAuth("/me/password", { currentPassword: cur.value, newPassword: nw.value });
      toast("Password updated — other sessions signed out.");
      M.close();
    } catch (e) {
      go.disabled = false; go.textContent = "Update password";
      toast((e && e.message) || "Couldn't update password");
    }
  });
  M.body.appendChild(cur); M.body.appendChild(nw); M.body.appendChild(cf);
  M.body.appendChild(note); M.body.appendChild(go);
  setTimeout(() => cur.focus(), 50);
}

// Prove possession of this browser's device key to the live socket. Safe to
// call repeatedly (each call fetches a fresh single-use nonce); a no-op until
// both the socket is connected and the E2E device key is generated.
async function proveSocketDevice() {
  try {
    if (!socket || !socket.connected) return;
    if (!window.E2E || !E2E.deviceId) return;
    const proof = await E2E.socketProof();
    if (proof) socket.emit("device_proof", proof);
  } catch (_) {
    /* enforcement is flag-gated; a failed proof just leaves the socket read-only */
  }
}

// ── boot ────────────────────────────────────────────────
async function load() {
  try {
    me = await API.get("/me");
    API.setSession(API.token(), me);
    renderMeBox();
    ensureNotifyPermission(); // ask to enable desktop notifications

    // Live socket. Legacy sessions pass the Bearer token; fresh cookie-auth
    // sessions have no token — withCredentials makes Socket.IO send the
    // httpOnly auth cookie on the handshake so the server can authenticate.
    socket = io({ auth: { token: API.token() }, withCredentials: true });
    socket.on("new_message", onNewMessage);
    // /block in a bot chat: say it happened; writing to the bot again restarts it.
    socket.on("bot_blocked", (d) => {
      if (!d || !d.username) return;
      toast("Blocked @" + d.username + ". Send it a message to start it again.");
      if (current && isBotChat(current) && current.name.toLowerCase() === d.username) botAnswered();
    });
    // Peer typing — only meaningful for the thread that's open, and only when
    // the user hasn't disabled typing indicators in Chat settings.
    socket.on("user_typing", (d) => {
      if (!d || !current || current.isGroup) return;
      if (getPref("chat::Typing indicators", true) === false) return;
      if ((d.sender || "").toLowerCase() !== (current.name || "").toLowerCase()) return;
      showTypingIndicator();
    });
    socket.on("user_stop_typing", (d) => {
      if (!d || !current) return;
      if ((d.sender || "").toLowerCase() !== (current.name || "").toLowerCase()) return;
      hideTypingIndicator();
    });
    socket.on("message_edited", onMessageEdited);
    socket.on("message_deleted", onMessageDeleted);
    socket.on("disappearing_changed", (d) => Disappearing.onChanged(d));
    socket.on("messages_expired", (d) => { if (d && Array.isArray(d.ids)) eraseMessages(d.ids); });
    socket.on("message_reaction", onMessageReaction); // emoji reactions
    socket.on("poll_updated", onPollUpdated); // live poll vote tallies
    socket.on("posts_viewed", onPostsViewed); // live channel view counts
    socket.on("new_comment", onNewComment); // channel-post comments
    socket.on("comment_deleted", onCommentDeleted);
    socket.on("post_meta", onPostMeta); // live comment counts on posts
    socket.on("channel_settings_updated", onChannelSettingsUpdated);
    socket.on("messages_read", onMessagesRead); // 1:1 read receipts
    socket.on("group_messages_read", onGroupMessagesRead); // group read receipts
    socket.on("group_created", () => refreshChats());
    // A new build was pushed from the editor — swap it in and redraw the inbox
    // without a round trip, since the event already carries the whole app.
    socket.on("debug_app", (d) => {
      debugMiniApp = d && d.app ? d.app : null;
      renderCurrent();
    });
    socket.on("group_updated", (d) => onGroupUpdated(d));
    // Events: live edits / RSVPs / cancellations, and the "it has started" nudge.
    socket.on("event_updated", (d) => { if (window.AllineEvents) AllineEvents.onEventUpdated(d); });
    socket.on("group_event_fired", (d) => { if (window.AllineEvents) AllineEvents.onEventFired(d); });
    // My personal alarms changed on another device (or an event moved).
    socket.on("event_alarms", (d) => { if (window.AllineEvents) AllineEvents.onAlarms(d); });
    socket.on("group_left", (d) => onGroupUpdated(d));
    socket.on("chat_deleted", (d) => onChatDeleted(d));
    // Re-check our device trust when the device list changes (phone approval).
    socket.on("device:list-updated", () => E2E.recheck());
    socket.on("device:approved", () => E2E.recheck());
    // A trusted device removed THIS browser → show the removed-device gate.
    socket.on("device:revoked", (d) => {
      if (d && d.deviceId && E2E.deviceId && d.deviceId === E2E.deviceId) E2E.markRevoked(d);
    });
    // Admin moderation: full-screen banned gate, or a mute notice.
    socket.on("banned", (b) => showBanned(b));
    socket.on("muted", (m) => showMuted(m));
    // Support: a staff member replied to one of your requests.
    socket.on("support_reply", (r) => {
      // The Alline Advice view, when open, shows the reply itself.
      const shown = window.AllineBuiltins && AllineBuiltins.onSupportReply(r);
      if (!shown) toast("Support replied: " + (r && r.subject ? r.subject : "your request"));
      // If the thread is open in the overlay, refresh it live.
      if (supportEls && supportView === "thread" && r && r.threadId === supportThreadId) {
        API.get("/support/mine").then((res) => {
          const t = (res.threads || []).find((x) => x.id === supportThreadId);
          if (t) renderSupportConv(t);
        }).catch(() => {});
      }
    });
    socket.on("support_unread", (u) => { if (u && u.unread > 0) toast("You have " + u.unread + " support repl" + (u.unread === 1 ? "y" : "ies")); });
    // Alline Plus — the server pushes verified entitlement to every signed-in
    // device the instant it changes (purchase on ANY platform, renewal,
    // cancellation, refund). The client never decides entitlement itself.
    socket.on("plus:status", (s) => {
      const was = !!me.plus;
      me.plus = !!(s && s.plus);
      me.plusInfo = s || null;
      if (!was && me.plus) toast("✦ Alline Plus is active — welcome aboard!");
      else if (was && !me.plus) toast("Your Alline Plus subscription has ended.");
      if (settingsRoute === "account") renderAccountPage();
    });
    // Presence of the peer in the open chat; announce ourselves online.
    socket.on("presence_update", (p) => applyPresence(p.username, p.online, p.status));
    socket.on("status_changed", (p) => {
      me.status = p.status;
      me.statuses = p.statuses;
      renderMeBox();
    });
    // Device key-proof: prove possession of this browser's registered device
    // key so the socket is allowed to WRITE once SOCKET_KEYPROOF_ENFORCE is on.
    // Re-prove on every (re)connect with a fresh nonce.
    socket.on("send_rejected", (d) => {
      const why = d && d.reason;
      if (why === "muted") toast("You’ve been muted in this group");
      else if (why === "owner_only") toast("Only the owner can send messages here");
      else if (why === "private_target") toast("Couldn't reply privately: they're no longer in this group");
      else if (why === "slow_mode") toast("Slow mode is on — try again in " + Math.ceil(((d && d.retryInMs) || 0) / 1000) + "s");
    });
    // Someone asked to join a group I own (or a request was settled elsewhere).
    socket.on("group_join_requests", (d) => {
      if (!d || !d.groupId) return;
      setJoinReqs(d.groupId, d.requests, true);
      joinReqsChanged();
    });
    // Folders changed on another device: same list everywhere.
    socket.on("folders", (d) => { if (d && Array.isArray(d.folders)) applyFolders(d.folders); });
    socket.on("connect", () => {
      socket.emit("app:foreground");
      proveSocketDevice();
      // A reconnect may have spanned event changes we never heard about.
      if (window.AllineEvents && allChats.length) AllineEvents.sync();
    });
    socket.on("device_proof_ok", () => {});
    socket.on("device_proof_failed", () => console.warn("[socket] device proof failed"));
    socket.emit("app:foreground");

    // Voice calling (WebRTC) — wires its own socket call events.
    // Give the call UI a way to resolve a peer's real profile picture.
    // A multitasking pane never rings: the main window takes calls.
    if (!PANE_MODE) {
      Call.init(socket, me.username, resolveAvatar);
      if (window.GroupCall) GroupCall.init(socket, me.username, resolveAvatar);
    }

    // WatchTogether — same session engine and wire as the Android app, so a
    // browser and a phone can watch together. Wires its own wt_* events.
    if (window.AllineWatch) {
      AllineWatch.init({
        chatPane,
        socket,
        me: me.username,
        api: API,
        toast,
        confirm: confirmDialog,
        avatar: resolveAvatarCached,
        contacts: () => allChats.filter((c) => !c.isGroup && c.name).map((c) => c.name),
        reprove: proveSocketDevice,
        ringtone: () => "/sounds/" + ringtoneFile() + ".wav",
      });
    }

    // Paddle checkout return (?plus=success|cancel). Entitlement comes from
    // the webhook → poll the backend briefly; never trust the redirect alone.
    const plusQ = new URLSearchParams(location.search).get("plus");
    if (plusQ) {
      history.replaceState(null, "", location.pathname);
      if (plusQ === "success") {
        toast("✦ Finishing your Alline Plus activation…");
        let plusTries = 0;
        const plusPoll = setInterval(async () => {
          plusTries++;
          try {
            const s = await API.get("/billing/v1/subscription");
            if (s.plus) {
              clearInterval(plusPoll);
              me.plus = true;
              me.plusInfo = s;
              toast("✦ Alline Plus is active — welcome aboard!");
              if (settingsRoute === "account") renderAccountPage();
            }
          } catch (_) {}
          if (plusTries >= 20) clearInterval(plusPoll);
        }, 3000);
      } else if (plusQ === "cancel") {
        toast("Checkout canceled — no charge was made.");
      }
    }

    // Set up this browser as an E2E device (non-blocking; keygen ~1-2s once).
    // Once the device key exists, prove it to the socket (the connect handler
    // may have fired before the key was ready).
    E2E.onChange(onE2EStatus);
    // Key transparency: problems with OUR account, or with the log itself, are
    // security events — a modal, not a toast that slides away unread.
    if (window.KT) {
      window.KT.onAlert = async (kind) => {
        const text = {
          "unsigned-add": "A device was added to your account without approval from one of your devices.",
          "unknown-signer": "A device was added to your account with an approval from a device that isn't yours.",
          "bad-signature": "A device was added to your account with a forged approval.",
          "unsigned-keys": "This device's encryption keys were replaced on the server, and not by this device.",
          "fp-mismatch": "Alline's public key log is inconsistent about your account.",
          "bad-sth": "Alline's public key log failed its signature check.",
          "rollback": "Alline's public key log got shorter — history was removed.",
          "rewritten": "Alline's public key log no longer matches what this browser saw before — history was changed.",
        }[kind] || "Alline's public key log reported a problem with your account.";
        const open = await confirmDialog({
          title: "Security alert",
          body: text + " If you don't recognise this, remove unknown devices and change your password.",
          confirmLabel: "Review devices",
          danger: true,
        });
        if (open) { setView("settings"); openSettingsDetail("devices"); }
      };
    }
    E2E.init(me.username).then(() => proveSocketDevice()).catch(() => {});

    // The inbox draws Mini App rows too, and it cannot name them without the
    // catalog or this account's debug build. Loading those only in
    // refreshChats() meant a freshly opened page — which comes through here, not
    // there — never asked for either, so the rows appeared on a later refresh
    // and not on open. Fetched alongside the chats, so nothing waits on them.
    const [chats] = await Promise.all([
      API.get(`/chats?username=${encodeURIComponent(me.username)}`),
      loadMiniAppCatalog().catch(() => {}),
      loadDebugMiniApp().catch(() => {}),
    ]);
    allChats = Array.isArray(chats) ? chats : [];
    learnNames();
    loadingEl.classList.add("hidden");
    renderCurrent();
    if (window.AllineEvents) {
      AllineEvents.init({
        api: API,
        me: () => me && me.username,
        current: () => current,
        chatById: (id) => allChats.find((c) => c.id === id) || (current && current.id === id ? current : null),
        openChat: async (chat) => { setView("chats"); if (!sameChat(current, chat)) await selectChat(chat); },
        toast,
        confirm: confirmDialog,
        fmtClock,
        getPref,
        inQuietHours,
        playNotifySound,
        ringtoneFile,
        userAvatar: userAvatarNode,
        linkify: linkifyInto,
        socketConnected: () => !!(socket && socket.connected),
      });
    }
    fetchRequests(); // populate the Requests folder + badge
    handleInviteDeepLink(); // finish a pending /join, or open a deep-linked chat
    if (!PANE_MODE) loadFolders(); // this account's folders, from the server
    if (!PANE_MODE) loadJoinRequests(); // people waiting to join groups I own
    // A multitasking pane opens its chat last, once everything a normal click
    // relies on (events, avatars, requests) is set up.
    paneOpenChat();
  } catch (err) {
    if (err.message !== "Unauthorized") {
      loadingEl.classList.add("hidden");
      emptyEl.textContent = "Couldn't load your chats. " + err.message;
      emptyEl.classList.remove("hidden");
    }
  }
}

// Group-invite deep links. The /join/<code> page either joined already and sent
// us to /?openChat=<id>, or (when the visitor wasn't signed in) stashed the code
// so we finish the join here on first load. Either way: open the group thread.
// Invite preview — open a /join link and see the space (Communities-style)
// before deciding to join.
// Populate + show the preview modal for a space `d` ({name,avatar,description,
// memberCount,isChannel,visibility,id}). `code` is its invite code (for Join).
function renderSpacePreview(d, code) {
  const overlay = document.getElementById("invite-overlay");
  const av = document.getElementById("inv-avatar");
  av.innerHTML = "";
  av.appendChild(avatarNode({ name: d.name, avatar: d.avatar }, "avatar inv-av"));
  document.getElementById("inv-name").textContent = d.name || (d.isChannel ? "Channel" : "Group");
  const n = d.memberCount || 0;
  document.getElementById("inv-meta").textContent = d.isChannel
    ? "Channel · " + n + " subscriber" + (n === 1 ? "" : "s")
    : (d.visibility === "public" ? "Public group" : "Private group") + " · " + n + " member" + (n === 1 ? "" : "s");
  const descEl = document.getElementById("inv-desc");
  descEl.textContent = d.description || "";
  descEl.style.display = d.description ? "" : "none";

  const already = allChats.some((c) => c.isGroup && c.id === d.id);
  const joinBtn = document.getElementById("inv-join");
  joinBtn.disabled = false;
  joinBtn.textContent = already ? "Open" : d.isChannel ? "Join channel" : "Join group";
  joinBtn.onclick = async () => {
    if (already) {
      overlay.classList.add("hidden");
      openCommunity({ id: d.id, name: d.name, avatar: d.avatar, isChannel: d.isChannel, visibility: d.visibility });
      return;
    }
    if (!code) { toast("This space can't be joined"); return; }
    joinBtn.disabled = true;
    joinBtn.textContent = "Joining…";
    try {
      const g = await API.postAuth("/groups/join", { inviteCode: code });
      if (g && g.pending) { toast("Request sent — the owner will review it"); joinBtn.textContent = "Requested"; return; }
      overlay.classList.add("hidden");
      await refreshChats();
      let chat = allChats.find((c) => c.isGroup && c.id === g.id);
      if (!chat) chat = { id: g.id, name: g.name, avatar: g.avatar, isGroup: true, isChannel: !!d.isChannel, visibility: d.visibility };
      setView("chats");
      selectChat(chat);
    } catch (e) {
      toast((e && e.message) || "Couldn't join");
      joinBtn.disabled = false;
      joinBtn.textContent = "Join";
    }
  };
  overlay.classList.remove("hidden");
}
async function showInvitePreview(code) {
  let d;
  try {
    d = await API.get("/api/invite/" + encodeURIComponent(code));
  } catch (_) {
    toast("Invite not found or expired");
    return;
  }
  // Open the space in read-only preview (giant Join bar), like Communities.
  openSpacePreview({
    id: d.id, name: d.name, avatar: d.avatar, isChannel: d.isChannel,
    visibility: d.visibility, memberCount: d.memberCount, inviteCode: code,
  });
}
document.getElementById("inv-cancel").addEventListener("click", () =>
  document.getElementById("invite-overlay").classList.add("hidden"));
document.getElementById("invite-overlay").addEventListener("click", (e) => {
  if (e.target.id === "invite-overlay") e.currentTarget.classList.add("hidden");
});

async function handleInviteDeepLink() {
  const params = new URLSearchParams(location.search);
  const openId = params.get("openChat");
  const openEventId = params.get("event");
  let pending = null;
  try { pending = localStorage.getItem("alline_pending_invite"); } catch (_) {}

  const openGroupById = (id) => {
    const chat = allChats.find((c) => c.isGroup && c.id === id);
    if (chat) { setView("chats"); selectChat(chat); return true; }
    return false;
  };

  try {
    if (pending) {
      try { localStorage.removeItem("alline_pending_invite"); } catch (_) {}
      // Show a preview card first (don't silently auto-join).
      showInvitePreview(pending);
    } else if (openId) {
      // The group should already be in our freshly-loaded chats; refresh once if not.
      if (!openGroupById(openId)) {
        await refreshChats();
        openGroupById(openId);
      }
      if (openEventId && window.AllineEvents) await AllineEvents.openFromNotification(openId, openEventId);
    } else if (!PANE_MODE && /^[a-z0-9_.\-]{3,64}$/i.test(params.get("chat") || "")) {
      // allinechat.com/?chat=<username> — e.g. "Open in Alline" from a bot's
      // page in Alline Developer. Opens (or starts) that 1:1 chat.
      const who = params.get("chat").toLowerCase();
      const row = allChats.find((c) => !c.isGroup && !c.secret && (c.name || "").toLowerCase() === who);
      setView("chats");
      selectChat(row || { name: who, isGroup: false, status: "accepted" });
    }
  } catch (_) {
    // A bad/expired code just no-ops; the user still lands in their inbox.
  } finally {
    if (openId || pending || (!PANE_MODE && params.get("chat"))) {
      try { history.replaceState(null, "", "/"); } catch (_) {}
    }
  }
}

applyAllSettings(); // apply saved appearance prefs (after all settings consts are defined)
if (window.LG) LG.auto({ ".msg-menu": "menu" }); // the chat chrome ([data-glass]) and every menu as it opens
load();

/* Keep --composer-h / --header-h in step with the floating chrome.
   Both overlay the message list now, so the list pads itself by their measured
   height; a hardcoded number cut off the last messages the moment the composer
   grew (a poll composer in a channel is several rows tall). */
(function trackChromeHeights() {
  const root = document.documentElement;
  const measure = () => {
    const c = document.getElementById("composer");
    const h = document.querySelector(".chat-header");
    if (c) root.style.setProperty("--composer-h", c.offsetHeight + "px");
    if (h) root.style.setProperty("--header-h", h.offsetHeight + "px");
  };
  if (typeof ResizeObserver !== "undefined") {
    const ro = new ResizeObserver(measure);
    const attach = () => {
      const c = document.getElementById("composer");
      const h = document.querySelector(".chat-header");
      if (c) ro.observe(c);
      if (h) ro.observe(h);
      measure();
    };
    if (document.readyState === "loading") {
      document.addEventListener("DOMContentLoaded", attach);
    } else attach();
  } else {
    setInterval(measure, 500);
  }
  window.addEventListener("resize", measure);
})();

/* The bottom chrome is a STACK — compose context, poll editor, then the
   composer — so measuring #composer alone under-reports it and the last
   messages stay hidden. Measure from the top of whichever piece starts
   highest to the bottom of the pane instead. */
(function trackBottomStack() {
  const root = document.documentElement;
  const measure = () => {
    const view = document.querySelector(".chat-view");
    const comp = document.getElementById("composer");
    if (!view || !comp) return;
    // A display:none composer has a zero rect, so its `top` reads as 0 and the
    // measurement below becomes the FULL pane height. That is what happened
    // while a Mini App was open: --composer-h ballooned to the whole pane, and
    // the bottom fade grew with it into a huge dark veil over the app.
    if (!comp.offsetParent) return;
    const vr = view.getBoundingClientRect();
    const vb = vr.bottom;
    let top = comp.getBoundingClientRect().top;
    // The reply pill lines up with the message field (between + and mic).
    const field = comp.querySelector(".cv-field");
    if (field && field.offsetParent) {
      const fr = field.getBoundingClientRect();
      const l = Math.round(fr.left - vr.left) + "px", r = Math.round(vr.right - fr.right) + "px";
      if (view._fieldL !== l || view._fieldR !== r) {
        view._fieldL = l; view._fieldR = r;
        view.style.setProperty("--field-l", l);
        view.style.setProperty("--field-r", r);
      }
    }
    // Not .compose-ctx / .attach-stage: those pills float at bottom:
    // --composer-h, so counting them here fed back into itself and sent them
    // up off the screen.
    document.querySelectorAll(".poll-editor, .recording-bar")
      .forEach((n) => {
        if (!n || n.classList.contains("hidden") || !n.offsetParent) return;
        top = Math.min(top, n.getBoundingClientRect().top);
      });
    const h = Math.max(0, Math.round(vb - top));
    if (h > 0) root.style.setProperty("--composer-h", h + "px");
  };
  const loop = () => { measure(); requestAnimationFrame(loop); };
  if (document.readyState === "loading") {
    document.addEventListener("DOMContentLoaded", () => requestAnimationFrame(loop));
  } else requestAnimationFrame(loop);
})();

// No conversation on screen, no aura (the pane is hidden from several places).
new MutationObserver(() => {
  if (chatViewEl.classList.contains("hidden")) ChatAura.apply(null);
}).observe(chatViewEl, { attributes: true, attributeFilter: ["class"] });
