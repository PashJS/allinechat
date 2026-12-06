"use strict";

// sdk/src/registry.ts
var SDK_VERSION = "0.3.0";
var PERMISSIONS = {
  contacts: {
    title: "Contacts",
    // Shown verbatim in Alline's own permission sheet. Written from the USER's point
    // of view, because the user is the one deciding — never the developer's.
    prompt: "See your Alline contacts",
    detail: "This Mini App will be able to see the names and usernames of people in your contacts."
  },
  notifications: {
    title: "Notifications",
    prompt: "Send you notifications",
    detail: "This Mini App will be able to send you notifications from Alline."
  },
  storage: {
    title: "Storage",
    prompt: "Save data on your device",
    detail: "This Mini App will be able to store its own data. It cannot read data belonging to Alline or to other Mini Apps."
  },
  media: {
    title: "Photos & videos",
    prompt: "Access photos and videos you choose",
    detail: "This Mini App will be able to see photos and videos you pick for it. It cannot browse your gallery on its own."
  },
  camera: {
    title: "Camera",
    prompt: "Use your camera",
    detail: "This Mini App will be able to take photos or video while you are using it."
  },
  microphone: {
    title: "Microphone",
    prompt: "Use your microphone",
    detail: "This Mini App will be able to record audio while you are using it."
  },
  location: {
    title: "Location",
    prompt: "See your location",
    detail: "This Mini App will be able to see where you are while you are using it."
  },
  chat: {
    title: "Chats",
    prompt: "Work with chats you choose",
    detail: "This Mini App will be able to send to, or read from, chats you explicitly pick. It can never read your other conversations."
  }
};
var PERMISSION_IDS = Object.keys(PERMISSIONS);
var APIS = [
  // ── Alline.User ────────────────────────────────────────────────────────────
  //
  // Identity is readable without a permission because a Mini App only ever runs
  // after the user deliberately opened it inside their own account; hiding the
  // account's own display name would be theatre. Anything about OTHER people
  // (contacts) is permissioned.
  {
    name: "User.getUserId",
    permission: null,
    since: "0.1.0",
    params: [],
    returns: "string",
    summary: "The current user's stable id for this Mini App.",
    note: "Scoped per Mini App: the same person yields a different id in a different Mini App, so two developers cannot correlate their users. Not the Alline account id."
  },
  {
    name: "User.getUsername",
    permission: null,
    since: "0.1.0",
    params: [],
    returns: "string",
    summary: "The current user's Alline username."
  },
  {
    name: "User.getDisplayName",
    permission: null,
    since: "0.1.0",
    params: [],
    returns: "string",
    summary: "The current user's display name, which may differ from the username."
  },
  {
    name: "User.getAvatar",
    permission: null,
    since: "0.1.0",
    params: [],
    returns: "string | null",
    summary: "A URL for the current user's profile photo, or null if they have none.",
    note: "A short-lived Alline URL. Do not store it \u2014 fetch it again when you need it."
  },
  {
    name: "User.getLanguage",
    permission: null,
    since: "0.1.0",
    params: [],
    returns: "string",
    summary: `The user's Alline language as a BCP-47 tag, e.g. "en" or "tr".`
  },
  {
    name: "User.getTheme",
    permission: null,
    since: "0.1.0",
    params: [],
    returns: "'light' | 'dark'",
    summary: "The theme Alline is currently using.",
    note: "You rarely need this \u2014 Alline components already follow the theme. Use it only for artwork you draw yourself."
  },
  // ── Alline.Storage ─────────────────────────────────────────────────────────
  //
  // Sandboxed per (Mini App, user), server-backed so it survives reinstalls and
  // follows the user across devices. Counts against the account storage quota.
  {
    name: "Storage.get",
    permission: "storage",
    since: "0.1.0",
    params: [{ name: "key", type: "string", doc: "Key to read." }],
    returns: "unknown",
    summary: "Read a value this Mini App previously stored. Resolves to undefined if absent."
  },
  {
    name: "Storage.set",
    permission: "storage",
    since: "0.1.0",
    params: [
      { name: "key", type: "string", doc: "Key to write." },
      { name: "value", type: "unknown", doc: "Any JSON-serializable value." }
    ],
    returns: "void",
    summary: "Store a value for this Mini App.",
    note: "Storage is private to this Mini App and this user, and counts against their Alline storage quota. Never put credentials or secrets here."
  },
  {
    name: "Storage.remove",
    permission: "storage",
    since: "0.1.0",
    params: [{ name: "key", type: "string", doc: "Key to delete." }],
    returns: "void",
    summary: "Delete a stored value."
  },
  {
    name: "Storage.keys",
    permission: "storage",
    since: "0.1.0",
    params: [],
    returns: "string[]",
    summary: "List every key this Mini App has stored."
  },
  // ── Alline.Notifications ───────────────────────────────────────────────────
  {
    name: "Notifications.throw",
    permission: "notifications",
    since: "0.1.0",
    params: [
      { name: "text", type: "string", doc: "The notification body." },
      { name: "options", type: "AllineNotificationOptions", optional: true, doc: "Optional title and tag." }
    ],
    returns: "void",
    summary: "Send the user a notification from this Mini App.",
    note: "Alline draws the notification and always attributes it to your Mini App, so it can never impersonate Alline or another app. Rate-limited; excessive use is a review failure."
  },
  // ── Alline.Contacts ────────────────────────────────────────────────────────
  {
    name: "Contacts.getList",
    permission: "contacts",
    since: "0.1.0",
    params: [],
    returns: "AllineContact[]",
    summary: "The user's Alline contacts.",
    note: 'Requires the "contacts" permission, declared in your manifest. Returns Alline contacts only \u2014 never the device address book, and never phone numbers or emails.'
  },
  // ── Alline.UI ──────────────────────────────────────────────────────────────
  //
  // Host-drawn surfaces. These are APIs rather than components because Alline owns
  // the whole presentation: a Mini App must not be able to draw something that
  // looks like an Alline system prompt.
  {
    name: "UI.alert",
    permission: null,
    since: "0.1.0",
    params: [
      { name: "text", type: "string", doc: "Message to show." },
      { name: "options", type: "AllineAlertOptions", optional: true, doc: "Optional title and button label." }
    ],
    returns: "void",
    summary: "Show an Alline-styled alert and resolve when it is dismissed."
  },
  {
    name: "UI.confirm",
    permission: null,
    since: "0.1.0",
    params: [
      { name: "text", type: "string", doc: "Question to ask." },
      { name: "options", type: "AllineConfirmOptions", optional: true, doc: "Optional title and button labels." }
    ],
    returns: "boolean",
    summary: "Ask the user to confirm something. Resolves true if they accept."
  },
  {
    name: "UI.setTitle",
    permission: null,
    since: "0.1.0",
    params: [{ name: "title", type: "string", doc: "Title for the Alline header." }],
    returns: "void",
    summary: "Set the title Alline shows in the Mini App header."
  },
  {
    name: "UI.close",
    permission: null,
    since: "0.1.0",
    params: [],
    returns: "void",
    summary: "Close this Mini App and return the user to Alline."
  },
  // ── Alline.Media ───────────────────────────────────────────────────────────
  //
  // The Mini App never touches the gallery. Alline runs the system picker, the
  // user chooses, and only the chosen files come back — so "access photos" can
  // never quietly mean "enumerate photos".
  {
    name: "Media.pickImage",
    permission: "media",
    since: "0.2.0",
    params: [{ name: "options", type: "AllinePickOptions", optional: true, doc: "Selection limits." }],
    returns: "AllineMediaFile[]",
    summary: "Let the user pick photos for this Mini App. Resolves to what they chose, or an empty array if they cancelled.",
    note: "Alline shows the picker; the Mini App only receives what the user picked, never a list of what exists."
  },
  {
    name: "Media.pickVideo",
    permission: "media",
    since: "0.2.0",
    params: [{ name: "options", type: "AllinePickOptions", optional: true, doc: "Selection limits." }],
    returns: "AllineMediaFile[]",
    summary: "Let the user pick videos for this Mini App. Resolves to what they chose, or an empty array if they cancelled.",
    note: "Same rules as pickImage. Large videos are rejected rather than silently truncated \u2014 check `duration` and tell the user."
  },
  {
    name: "Media.upload",
    permission: "media",
    since: "0.2.0",
    params: [{ name: "file", type: "AllineMediaFile", doc: "A file from pickImage or pickVideo." }],
    returns: "AllineMediaFile",
    summary: "Upload a picked file to Alline and get back a durable URL you can store and share.",
    note: "A picked file's url is local and dies with the session. Upload it if you intend to keep it. Uploads count against the user's Alline storage and are moderated like chat media."
  },
  // ── Alline.Shared ──────────────────────────────────────────────────────────
  //
  // Per-Mini-App collections every user of THAT Mini App can read. This is the
  // one place a Mini App can hold data that is not private to one person, so it
  // is deliberately small and deliberately loud about being public.
  // No permission on any of these. Publishing is not a capability to be granted
  // in advance — the user PRESSES the button that posts, and that action is the
  // consent. A sheet asking "may this app post things others can see?" before
  // anything has been posted asks about a decision the user has not made yet,
  // and trains them to dismiss prompts. Reading a public feed needs less still.
  {
    name: "Shared.add",
    permission: null,
    since: "0.2.0",
    params: [
      { name: "collection", type: "string", doc: 'Which collection to post into, e.g. "videos".' },
      { name: "value", type: "unknown", doc: "Any JSON-serializable value." }
    ],
    returns: "AllineSharedItem",
    summary: "Post an item everyone using this Mini App can see.",
    note: "Public within this Mini App and attributed to the user who posted it. Never put anything private here \u2014 there is no way to make an item visible to only some people."
  },
  {
    name: "Shared.list",
    permission: null,
    since: "0.2.0",
    params: [
      { name: "collection", type: "string", doc: "Which collection to read." },
      { name: "options", type: "AllineListOptions", optional: true, doc: "Paging." }
    ],
    returns: "AllineSharedItem[]",
    summary: "Read a shared collection, newest first."
  },
  {
    name: "Shared.remove",
    permission: null,
    since: "0.2.0",
    params: [
      { name: "collection", type: "string", doc: "Which collection the item is in." },
      { name: "id", type: "string", doc: "The item id returned by add()." }
    ],
    returns: "boolean",
    summary: "Delete an item. Resolves false if it was not yours to delete.",
    note: "A user can only delete what they posted. Alline enforces this on the server, not here."
  },
  // ── Alline.Music ───────────────────────────────────────────────────────────
  //
  // The Apple Music catalogue: search it, look a song up, read the charts, play
  // a song's 30-second preview, and open it in Apple Music. No permission: the
  // catalogue is public and nothing about the user leaves Alline — the host
  // makes the requests, the sandbox still has no network.
  //
  // Previews only. Full playback needs the listener's own Apple Music account,
  // which this API deliberately does not touch. Wherever songs are shown, credit
  // Apple Music and offer Music.open — that is the catalogue's condition of use.
  {
    name: "Music.search",
    permission: null,
    since: "0.3.0",
    params: [
      { name: "query", type: "string", doc: "What to search for: a song, artist or album." },
      { name: "options", type: "AllineMusicSearchOptions", optional: true, doc: "How many results." }
    ],
    returns: "AllineSong[]",
    summary: "Search the Apple Music catalogue for songs.",
    note: "Results come from the user's own country's store, falling back to the US one."
  },
  {
    name: "Music.lookup",
    permission: null,
    since: "0.3.0",
    params: [{ name: "id", type: "string", doc: "A song id from a previous result." }],
    returns: "AllineSong | null",
    summary: "One song by its id. Resolves null if the store no longer has it."
  },
  {
    name: "Music.charts",
    permission: null,
    since: "0.3.0",
    params: [{ name: "options", type: "AllineMusicSearchOptions", optional: true, doc: "How many songs." }],
    returns: "AllineSong[]",
    summary: "The most played songs on Apple Music right now, in the user's country."
  },
  {
    name: "Music.play",
    permission: null,
    since: "0.3.0",
    params: [
      { name: "song", type: "AllineSong", doc: "A song from search, lookup or charts." },
      { name: "options", type: "AllineMusicPlayOptions", optional: true, doc: "The list it was picked from, for next / previous." }
    ],
    returns: "'ended' | 'stopped'",
    summary: `Play the song's 30-second preview \u2014 and, given a queue, carry on through it. Alline shows its own mini player while music plays. Resolves when playback ends, or "stopped" if it is stopped or replaced.`,
    note: `One player at a time. Only Apple's own preview audio plays. Follow what is playing with Alline.on("music", state => \u2026): it fires on every change (play, pause, next) with an AllineMusicState, and with action "open" when the mini player is tapped or your Mini App is opened from a song card in a chat (index -1: show the song, nothing plays yet).`
  },
  {
    name: "Music.pause",
    permission: null,
    since: "0.3.0",
    params: [],
    returns: "boolean",
    summary: "Pause the music. Resolves false if nothing was playing."
  },
  {
    name: "Music.resume",
    permission: null,
    since: "0.3.0",
    params: [],
    returns: "boolean",
    summary: "Carry on after Music.pause. Resolves false if there is nothing to resume."
  },
  {
    name: "Music.next",
    permission: null,
    since: "0.3.0",
    params: [],
    returns: "boolean",
    summary: "Skip to the next song in the queue. Resolves false at the end of it."
  },
  {
    name: "Music.previous",
    permission: null,
    since: "0.3.0",
    params: [],
    returns: "boolean",
    summary: "Back to the previous song in the queue (or the start of this one)."
  },
  {
    name: "Music.stop",
    permission: null,
    since: "0.3.0",
    params: [],
    returns: "boolean",
    summary: "Stop the preview that is playing. Resolves false if nothing was."
  },
  {
    name: "Music.open",
    permission: null,
    since: "0.3.0",
    params: [{ name: "song", type: "AllineSong", doc: "The song to open." }],
    returns: "boolean",
    summary: "Open the song in Apple Music (the app if it is installed, the web page otherwise)."
  },
  // ── Planned ────────────────────────────────────────────────────────────────
  //
  // Declared now so the shape is agreed and SKILL.md can say "not yet available"
  // instead of an AI inventing a plausible signature. The runtime rejects these.
  {
    name: "Chat.share",
    permission: "chat",
    since: "0.2.0",
    params: [{ name: "content", type: "AllineShareContent", doc: "What to share." }],
    returns: "boolean",
    summary: "Let the user share content from this Mini App into a chat they pick.",
    note: "Alline shows the chat picker. The Mini App never learns which chats exist, or which one was picked. Resolves false if the user cancels."
  },
  {
    name: "Watch.start",
    permission: null,
    since: "0.2.0",
    params: [{ name: "media", type: "AllineWatchMedia", doc: "The video to watch: { url, title }." }],
    returns: "boolean",
    summary: "Start an Alline WatchTogether with someone the user picks, playing this video for both of them.",
    note: "Alline shows its own people picker and rings them; the Mini App never learns who. Resolves false if the user cancels."
  },
  {
    name: "Payments.subscribe",
    permission: null,
    since: "0.3.0",
    params: [{ name: "productId", type: "string", doc: "A product configured in your developer dashboard." }],
    returns: "boolean",
    summary: "Start an Alline-run purchase flow. Resolves true if the user now owns it.",
    planned: true
  },
  {
    name: "Payments.owns",
    permission: null,
    since: "0.3.0",
    params: [{ name: "productId", type: "string", doc: "A product configured in your developer dashboard." }],
    returns: "boolean",
    summary: "Check whether the user owns a product or subscription.",
    note: "Ask Alline every time rather than caching the answer \u2014 subscriptions lapse.",
    planned: true
  }
];
var API_TYPES = `
export interface AllineContact {
  /** Per-Mini-App scoped id, stable for this user. */
  id: string;
  username: string;
  displayName: string;
  avatar: string | null;
}

export interface AllineNotificationOptions { title?: string; tag?: string; }
export interface AllineAlertOptions { title?: string; button?: string; }
export interface AllineConfirmOptions { title?: string; confirm?: string; cancel?: string; }
export interface AllineShareContent {
  text?: string;
  image?: string;
  /**
   * A song from Alline.Music. Alline sends it as a song card \u2014 cover, title,
   * artist, a play button right in the chat, and Open in your Mini App \u2014 rather
   * than a link. Takes precedence over "text".
   */
  song?: AllineSong;
}
export interface AllineWatchMedia { url: string; title?: string; }
export interface AllinePickOptions {
  /** Most files the user may choose. Defaults to 1. */
  max?: number;
}

export interface AllineMediaFile {
  /** Where the file is. Local and short-lived until you Media.upload() it. */
  url: string;
  /** 'image' or 'video'. */
  kind: 'image' | 'video';
  width: number;
  height: number;
  /** Bytes. */
  size: number;
  /** Seconds, for video. 0 for images. */
  duration: number;
  /** A still frame for video, once uploaded. Null for images and local files. */
  poster?: string | null;
}

export interface AllineListOptions {
  /** How many items to return. Defaults to 50, capped at 100. */
  limit?: number;
  /** Skip this many, for paging. */
  offset?: number;
}

export interface AllineMusicSearchOptions {
  /** How many songs. Defaults to 25, capped at 50. */
  limit?: number;
}

export interface AllineMusicPlayOptions {
  /** The songs around it (the list it was tapped in). Next and previous move through these. */
  queue?: AllineSong[];
}

/** What Alline.on('music') hands you. */
export interface AllineMusicState {
  /** The song loaded in the player, or null once it has stopped. */
  song: AllineSong | null;
  playing: boolean;
  /** Where the song sits in the queue, and how long the queue is. */
  index: number;
  count: number;
  /**
   * 'open': show the song. Sent when the user taps the mini player, and when they
   * open your Mini App from a song card in a chat \u2014 then index is -1 and
   * nothing is playing yet.
   */
  action?: 'open';
}

/** A song from the Apple Music catalogue. */
export interface AllineSong {
  /** Apple's id for the song. Stable: store it, look it up later. */
  id: string;
  title: string;
  artist: string;
  album: string;
  /** Square cover art (600\xD7600), usable as an AllineImage src. */
  artwork: string;
  /** The 30-second preview, or null when Apple has none for this song. */
  preview: string | null;
  /** The song's Apple Music page. Put it in what you share so people can find it. */
  url: string;
  /** Full length in milliseconds. */
  durationMs: number;
  /** Year of release, e.g. "2020". Empty when unknown. */
  year: string;
  explicit: boolean;
}

export interface AllineSharedItem {
  id: string;
  /** Whatever was passed to Shared.add. */
  value: unknown;
  /** Per-Mini-App scoped id of whoever posted it. */
  authorId: string;
  /** Their display name at the time of posting. */
  authorName: string;
  /** Their current profile picture (an https URL), or null if they have none. */
  authorAvatar: string | null;
  /** Milliseconds since the epoch. */
  createdAt: number;
  /** True when the current user posted this, so you can offer a delete. */
  mine: boolean;
}
`.trim();
var API_BY_NAME = new Map(APIS.map((a) => [a.name, a]));
function findApi(name) {
  return API_BY_NAME.get(name);
}
var ICONS = {
  home: "houseFill",
  chat: "bubbleLeft",
  search: "magnifyingglass",
  discover: "magnifyingglass",
  person: "personFill",
  account: "personFill",
  people: "person2Fill",
  settings: "gear",
  history: "clock",
  clock: "clock",
  star: "star",
  "star-fill": "starFill",
  heart: "heart",
  "heart-fill": "heartFill",
  bookmark: "bookmarkFill",
  add: "plus",
  play: "playFill",
  pause: "pauseFill",
  backward: "backward",
  forward: "forward",
  video: "videoFill",
  film: "film",
  photo: "photo",
  camera: "camera",
  share: "squareAndArrowUp",
  upload: "squareAndArrowUp",
  download: "squareAndArrowDown",
  bell: "bell",
  trash: "trash",
  link: "link",
  refresh: "arrowClockwise",
  close: "xmark",
  check: "checkmark",
  edit: "pencil",
  more: "ellipsis",
  send: "paperplaneFill",
  globe: "globe",
  lock: "lock",
  flag: "flag",
  sparkles: "sparkles",
  music: "musicNote",
  folder: "folder",
  filter: "line3HorizontalDecrease",
  list: "listBullet",
  chart: "chartBar",
  eye: "eye",
  gift: "gift",
  tag: "tag"
};
var ICON_NAMES = Object.keys(ICONS);
var ICON_DOC = "One of Alline's icon names: " + ICON_NAMES.join(", ") + ".";
var COMPONENTS = [
  {
    name: "AllineText",
    tag: "text",
    since: "0.1.0",
    summary: "A line or paragraph of text, styled by Alline.",
    shorthand: { prop: "text", type: "string" },
    props: [
      { name: "text", type: "string", doc: "The text to show." },
      { name: "style", type: "'title' | 'heading' | 'body' | 'caption'", optional: true, doc: 'Which Alline text style to use. Defaults to "body".' },
      { name: "align", type: "'start' | 'center' | 'end'", optional: true, doc: "Horizontal alignment." },
      { name: "muted", type: "boolean", optional: true, doc: "Show in Alline's secondary text colour." },
      { name: "weight", type: "'regular' | 'bold'", optional: true, doc: "Override the style's own weight, e.g. a regular-weight caption for an artist under a song title." },
      {
        name: "following",
        type: "boolean",
        optional: true,
        doc: "Make this a section header that follows the scroll: it stays pinned to the top of the screen while its section is in view, then gets pushed off by the next one."
      }
    ],
    events: []
  },
  {
    name: "AllineButton",
    tag: "button",
    since: "0.1.0",
    summary: "A button, drawn and animated by Alline.",
    shorthand: { prop: "text", type: "string" },
    props: [
      { name: "text", type: "string", optional: true, doc: "Button label. Leave it out (with an icon) for a round icon-only button, e.g. play." },
      { name: "label", type: "string", optional: true, doc: 'What an icon-only button does, read by screen readers ("Play", "Send").' },
      { name: "style", type: "'primary' | 'secondary' | 'destructive' | 'plain'", optional: true, doc: 'Which Alline button style to use. "plain" is a quiet text action (Like, Reply). Defaults to "primary".' },
      { name: "disabled", type: "boolean", optional: true, doc: "Whether the button can be pressed." },
      { name: "loading", type: "boolean", optional: true, doc: "Show Alline's loading indicator inside the button." },
      { name: "icon", type: "string", optional: true, doc: "An icon before the label. " + ICON_DOC },
      { name: "size", type: "'regular' | 'small' | 'large'", optional: true, doc: `Small is for secondary actions beside content (Refresh, Delete). Large is for the one main action on a screen, like a player's play. Defaults to "regular".` }
    ],
    events: [{ name: "click", doc: "The user pressed the button. Changing its icon (play \u2192 pause) animates." }]
  },
  {
    name: "AllineField",
    tag: "field",
    since: "0.1.0",
    summary: "A text input, drawn by Alline.",
    shorthand: { prop: "placeholder", type: "string" },
    props: [
      { name: "placeholder", type: "string", optional: true, doc: "Hint shown when empty." },
      { name: "value", type: "string", optional: true, doc: "Current text." },
      { name: "label", type: "string", optional: true, doc: "Label shown above the field." },
      { name: "type", type: "'text' | 'number' | 'password' | 'email' | 'multiline'", optional: true, doc: "What kind of input this is. Controls the on-screen keyboard." },
      { name: "maxLength", type: "number", optional: true, doc: "Maximum number of characters." },
      { name: "disabled", type: "boolean", optional: true, doc: "Whether the field can be edited." },
      { name: "shape", type: "'rounded' | 'pill'", optional: true, doc: 'Pill gives the field fully round ends, like a comment or search bar. Defaults to "rounded".' },
      { name: "focused", type: "boolean", optional: true, doc: "Set true to put the cursor in the field (e.g. after tapping Reply). Set false first to focus it again." }
    ],
    events: [
      { name: "change", doc: "The text changed. The new value is on the event." },
      { name: "submit", doc: "The user pressed enter or the keyboard's done key." }
    ]
  },
  {
    name: "AllineImage",
    tag: "image",
    since: "0.1.0",
    summary: "An image, sized and clipped by Alline.",
    shorthand: { prop: "src", type: "string" },
    props: [
      { name: "src", type: "string", doc: "An asset packaged with your Mini App, an Alline URL, or a song's artwork from Alline.Music." },
      { name: "alt", type: "string", optional: true, doc: "Description for screen readers." },
      { name: "shape", type: "'square' | 'rounded' | 'circle'", optional: true, doc: 'How Alline clips the image. Defaults to "rounded".' },
      { name: "fit", type: "'cover' | 'contain'", optional: true, doc: "How the image fills its box." },
      { name: "size", type: "'small' | 'medium' | 'large'", optional: true, doc: "A square: small (48) for list rows, medium (72), large fills the width (cover art, a hero). Omit for the image's own size." }
    ],
    events: []
  },
  {
    name: "AllineChart",
    tag: "chart",
    since: "0.2.0",
    summary: "A chart Alline draws from your numbers. Reassign `values` and it animates to the new shape, so a live figure is just an assignment on a timer.",
    props: [
      { name: "values", type: "number[]", doc: "The numbers to plot, in order." },
      { name: "labels", type: "string[]", optional: true, doc: "One label per value, along the bottom." },
      {
        name: "type",
        type: "'line' | 'bar' | 'area'",
        optional: true,
        doc: 'Which shape to draw. Defaults to "line".'
      },
      {
        name: "color",
        type: "'blue' | 'orange' | 'aqua' | 'yellow' | 'magenta' | 'green' | 'violet' | 'red'",
        optional: true,
        doc: `Which of Alline's chart colours to use. Not a hex value: the palette is validated for colour-blind separation and for contrast in both themes, so picking a slot keeps that guarantee. Defaults to "blue".`
      },
      { name: "title", type: "string", optional: true, doc: "Heading above the chart." },
      { name: "caption", type: "string", optional: true, doc: "Small note under the chart." },
      { name: "unit", type: "string", optional: true, doc: 'Appended to displayed values, e.g. "ms" or "%".' }
    ],
    events: [{ name: "select", doc: "The user tapped a point. The index and value are on the event." }]
  },
  {
    name: "AllineDropdown",
    tag: "dropdown",
    since: "0.1.0",
    summary: "A menu of options, presented the way Alline presents menus on each platform.",
    variadic: { prop: "options", type: "string" },
    props: [
      { name: "options", type: "string[]", doc: "The options to offer." },
      { name: "selected", type: "number", optional: true, doc: "Index of the selected option." },
      { name: "placeholder", type: "string", optional: true, doc: "Shown when nothing is selected." }
    ],
    events: [{ name: "select", doc: "The user picked an option. The index is on the event." }]
  },
  {
    name: "AllineCard",
    tag: "card",
    since: "0.1.0",
    summary: "A grouped surface, with Alline's corner radius and elevation.",
    container: true,
    props: [{ name: "title", type: "string", optional: true, doc: "Optional heading for the card." }],
    events: []
  },
  {
    name: "AllineList",
    tag: "list",
    since: "0.1.0",
    summary: "A vertical list with Alline's separators and scrolling behaviour.",
    container: true,
    props: [],
    events: []
  },
  {
    name: "AllineRow",
    tag: "row",
    since: "0.1.0",
    summary: "Lays its children out horizontally.",
    container: true,
    props: [
      { name: "gap", type: "number", optional: true, doc: "Space between children, in Alline spacing units." },
      { name: "align", type: "'start' | 'center' | 'end' | 'stretch'", optional: true, doc: "Vertical alignment of the children." },
      { name: "justify", type: "'start' | 'center' | 'end' | 'between'", optional: true, doc: "How spare horizontal space is distributed." },
      { name: "wrap", type: "boolean", optional: true, doc: "Allow children to wrap onto more lines." }
    ],
    events: [{ name: "click", doc: "The row was tapped (not a button inside it). Listening makes the row pressable, like a list item." }]
  },
  {
    name: "AllineColumn",
    tag: "column",
    since: "0.1.0",
    summary: "Lays its children out vertically.",
    container: true,
    props: [
      { name: "gap", type: "number", optional: true, doc: "Space between children, in Alline spacing units." },
      { name: "align", type: "'start' | 'center' | 'end' | 'stretch'", optional: true, doc: "Horizontal alignment of the children." },
      { name: "justify", type: "'start' | 'center' | 'end' | 'between'", optional: true, doc: "How spare vertical space is distributed." },
      { name: "narrow", type: "boolean", optional: true, doc: "Cap the width at a comfortable form width, centred \u2014 for forms and reading on wide screens." },
      { name: "line", type: "boolean", optional: true, doc: "Indent the column behind a thin line on its leading side \u2014 for a quote." },
      { name: "branch", type: "boolean", optional: true, doc: "Draw a thread line into each child: from above it, curving into a small avatar at its top-left, and on down to the next child \u2014 stopping at the last. Pair it with a rail above, offset by a small avatar." },
      { name: "rail", type: "boolean", optional: true, doc: "Run a thin line down from below its content to the bottom of the row it sits in. Put an avatar in it and the line joins a comment to the replies beside it." }
    ],
    events: []
  },
  {
    name: "AllineGrid",
    tag: "grid",
    since: "0.2.0",
    summary: "Lays its children out in equal columns, wrapping onto new rows. On a narrow screen Alline uses fewer columns rather than squeezing tiles too small to use.",
    container: true,
    props: [
      { name: "columns", type: "number", optional: true, doc: "Columns when there is room, 1\u20136. Defaults to 3." },
      { name: "gap", type: "number", optional: true, doc: "Space between tiles, in Alline spacing units." }
    ],
    events: []
  },
  {
    name: "AllineChips",
    tag: "chips",
    since: "0.2.0",
    summary: "A row of selectable pills, e.g. categories or filters. Scrolls sideways when they do not fit.",
    variadic: { prop: "options", type: "string" },
    props: [
      { name: "options", type: "string[]", doc: "The labels, in order." },
      { name: "selected", type: "number", optional: true, doc: "Index of the selected chip. Alline updates it when the user taps." }
    ],
    events: [{ name: "change", doc: "The user picked a chip. The new index is on the event." }]
  },
  {
    name: "AllineIcon",
    tag: "icon",
    since: "0.2.0",
    summary: "One of Alline\u2019s icons on its own, sized to sit inline with text.",
    shorthand: { prop: "name", type: "string" },
    props: [
      { name: "name", type: "string", doc: "Which icon. " + ICON_DOC },
      { name: "size", type: "'small' | 'medium' | 'large'", optional: true, doc: '12, 18 or 24 px. Defaults to "medium".' },
      { name: "muted", type: "boolean", optional: true, doc: "Draw it in the secondary text colour, to sit beside a muted caption." }
    ],
    events: []
  },
  {
    name: "AllineAvatar",
    tag: "avatar",
    since: "0.2.0",
    summary: "A person's round profile picture, with Alline's initials fallback when there is no picture.",
    shorthand: { prop: "src", type: "string" },
    props: [
      { name: "src", type: "string", optional: true, doc: "An Alline image URL, e.g. a Shared item\u2019s authorAvatar." },
      { name: "name", type: "string", optional: true, doc: "Their name: read by screen readers and used for the initials fallback." },
      { name: "size", type: "'small' | 'medium' | 'large'", optional: true, doc: '24, 36 or 56 px. Defaults to "medium".' }
    ],
    events: []
  },
  {
    name: "AllineModal",
    tag: "modal",
    since: "0.1.0",
    summary: "A sheet Alline presents over your Mini App, using each platform's own sheet behaviour.",
    container: true,
    props: [
      { name: "title", type: "string", optional: true, doc: "Title shown at the top of the sheet." },
      { name: "open", type: "boolean", optional: true, doc: "Whether the sheet is showing. It slides in and out." },
      { name: "size", type: "'auto' | 'full'", optional: true, doc: 'Full covers the whole screen and scrolls, like a now-playing screen, with a chevron at the top to close it. Defaults to "auto" (a sheet as tall as its content).' },
      { name: "ambient", type: "string", optional: true, doc: "An image (e.g. a song's artwork) whose main colours Alline paints behind the sheet, drifting slowly. Text and icons on it turn white." }
    ],
    events: [{ name: "close", doc: "The user dismissed the sheet." }]
  },
  {
    name: "AllineMusicProgress",
    tag: "musicprogress",
    since: "0.3.0",
    summary: "The playing position of a song, the way Apple Music shows it: a thin bar with the time played on the left and the time left on the right. Alline draws it from its own player, so it moves on its own while `song` is the one playing, and the listener can drag it to skip around.",
    props: [
      { name: "song", type: "string", doc: "The id of the song (AllineSong.id) this bar follows. While another song plays, it rests at the start." },
      { name: "durationMs", type: "number", optional: true, doc: "Length to show before the song starts playing. Defaults to 30 seconds, a preview's length." }
    ],
    events: []
  },
  {
    name: "AllineBackButton",
    tag: "back",
    since: "0.1.0",
    summary: "The way out of your Mini App. Alline draws one in the corner automatically; add this anywhere and yours replaces it, wherever and however you put it.",
    props: [
      { name: "visible", type: "boolean", optional: true, doc: "Whether the control is showing." },
      {
        name: "placement",
        type: "'corner' | 'inline'",
        optional: true,
        doc: 'Where it sits. "corner" floats it over the top-left, where Alline puts its own. "inline" is the default for one you place yourself: it goes in the layout, exactly where you added it.'
      },
      {
        name: "icon",
        type: "'chevron' | 'arrow' | 'close' | 'none'",
        optional: true,
        doc: 'Which mark to draw. Use "none" with a label for a text-only control.'
      },
      { name: "label", type: "string", optional: true, doc: "Text beside the icon. Omit for icon only." },
      {
        name: "style",
        type: "'glass' | 'plain' | 'text'",
        optional: true,
        doc: "How it is drawn: Alline's glass circle, a plain surface, or bare text."
      }
    ],
    events: [{ name: "click", doc: "The user went back." }]
  },
  {
    name: "AllineFooter",
    tag: "footer",
    since: "0.2.0",
    summary: "A tab bar pinned to the bottom, with one page per tab. Alline draws the bar the way that platform draws tab bars and switches pages when the user taps; you design what is inside each page.",
    // new AllineFooter('Home', 'History', 'Account') as well as the options form,
    // because three string literals is by far the most common footer there is.
    variadic: { prop: "options", type: "string" },
    container: true,
    props: [
      { name: "options", type: "string[]", doc: "The tab labels, in order." },
      {
        name: "icons",
        type: "string[]",
        optional: true,
        doc: "One icon name per tab. Omit for labels only. " + ICON_DOC
      },
      {
        name: "selected",
        type: "number",
        optional: true,
        doc: "Index of the open tab. Assign it to change tabs yourself; Alline updates it when the user taps."
      }
    ],
    events: [{ name: "change", doc: "The user switched tabs. The new index is on the event." }]
  },
  {
    name: "AllineVideo",
    tag: "video",
    since: "0.2.0",
    summary: "A video, played by Alline's own player.",
    shorthand: { prop: "src", type: "string" },
    props: [
      { name: "src", type: "string", doc: "An Alline media URL, an asset packaged with your Mini App, or an https:// URL." },
      { name: "poster", type: "string", optional: true, doc: "Still frame to show before playback starts." },
      { name: "title", type: "string", optional: true, doc: "Shown over the player and read by screen readers." },
      { name: "autoplay", type: "boolean", optional: true, doc: "Start muted playback when it comes on screen." },
      { name: "loop", type: "boolean", optional: true, doc: "Restart when it reaches the end." },
      { name: "muted", type: "boolean", optional: true, doc: "Start without sound." },
      { name: "shape", type: "'square' | 'rounded'", optional: true, doc: 'How Alline clips the player. Defaults to "rounded".' },
      { name: "thumbnail", type: "boolean", optional: true, doc: "Show a still preview with a play mark instead of a player. Tapping it raises `click` \u2014 open your own watch page from there." }
    ],
    events: [
      { name: "play", doc: "Playback started." },
      { name: "ended", doc: "Playback reached the end." },
      { name: "click", doc: "A thumbnail was tapped." }
    ]
  },
  {
    name: "AllineSpacer",
    tag: "spacer",
    since: "0.1.0",
    summary: "Flexible empty space that pushes siblings apart.",
    props: [{ name: "size", type: "number", optional: true, doc: "Fixed size in Alline spacing units. Omit to expand." }],
    events: []
  },
  {
    name: "AllineEmptyState",
    tag: "empty",
    since: "0.2.0",
    summary: "What a screen shows when there is nothing to show yet, or it could not load: an icon, a title and a line of explanation, centred. Add a button as a child to offer the next step.",
    shorthand: { prop: "title", type: "string" },
    container: true,
    props: [
      { name: "title", type: "string", doc: 'The headline, e.g. "No clips yet".' },
      { name: "message", type: "string", optional: true, doc: "One or two sentences on why, and what to do." },
      { name: "icon", type: "string", optional: true, doc: "Drawn large above the title. " + ICON_DOC },
      { name: "loading", type: "boolean", optional: true, doc: "Show Alline's loading indicator in place of the icon." }
    ],
    events: []
  }
];
var COMPONENT_BY_NAME = new Map(COMPONENTS.map((c) => [c.name, c]));
var COMPONENT_BY_TAG = new Map(COMPONENTS.map((c) => [c.tag, c]));
function findComponentByTag(tag) {
  return COMPONENT_BY_TAG.get(tag);
}
function allowedTags() {
  return COMPONENTS.filter((c) => !c.planned).map((c) => c.tag);
}
function allowedProps(tag) {
  return findComponentByTag(tag)?.props.map((p) => p.name) ?? [];
}

// sdk/src/protocol.ts
var ROOT_NODE = 0;
var AllineError = class extends Error {
  constructor(code, message) {
    super(message);
    this.name = "AllineError";
    this.code = code;
  }
};
function isJsonSafe(v, depth = 0) {
  if (depth > 32) return false;
  if (v === null) return true;
  switch (typeof v) {
    case "string":
      return v.length <= 1e6;
    case "boolean":
      return true;
    case "number":
      return Number.isFinite(v);
    case "undefined":
      return true;
    case "object": {
      if (Array.isArray(v)) return v.length <= 1e4 && v.every((x) => isJsonSafe(x, depth + 1));
      const proto = Object.getPrototypeOf(v);
      if (proto !== Object.prototype && proto !== null) return false;
      const entries = Object.entries(v);
      if (entries.length > 1e3) return false;
      return entries.every(([k, x]) => k !== "__proto__" && isJsonSafe(x, depth + 1));
    }
    default:
      return false;
  }
}

// sdk/src/tree.ts
var sink = null;
var queue = [];
var flushScheduled = false;
var nextId = 1;
var nodes = /* @__PURE__ */ new Map();
function installPatchSink(fn) {
  sink = fn;
  if (queue.length) flush();
}
function schedule() {
  if (flushScheduled) return;
  flushScheduled = true;
  Promise.resolve().then(flush);
}
function flush() {
  flushScheduled = false;
  if (!queue.length || !sink) return;
  const ops2 = queue;
  queue = [];
  sink(ops2);
}
function emit(op) {
  queue.push(op);
  schedule();
}
var AllineNode = class {
  /**
   * @param tag   registry tag the host will render
   * @param bound when set, adopts a node that already exists on the host (only the
   *              root) instead of allocating and creating a new one
   */
  constructor(tag, bound) {
    /** @internal */
    this._parent = null;
    /** @internal */
    this._children = [];
    /** @internal */
    this._props = {};
    /** @internal */
    this._handlers = /* @__PURE__ */ new Map();
    /**
     * @internal Events the host forwards whether or not the app subscribed,
     * because they carry state the node mirrors (a field's text, a footer's tab).
     * Without this, `field.value` only ever read back what the user typed in apps
     * that happened to call `onChange` — Clips read empty titles and links.
     */
    this._synced = /* @__PURE__ */ new Set();
    /** @internal */
    this._destroyed = false;
    this._id = bound ?? nextId++;
    this._tag = tag;
    nodes.set(this._id, this);
    if (bound === void 0) emit({ op: "create", id: this._id, tag });
  }
  /** @internal Set a prop and patch it across. Undefined clears it. */
  _set(name, value) {
    if (this._destroyed) return;
    const previous = this._props[name];
    const isComposite = value !== null && typeof value === "object";
    if (!isComposite && previous === value) return;
    if (value !== void 0 && !isJsonSafe(value)) {
      throw new TypeError(
        `Alline: "${name}" must be a plain JSON value (string, number, boolean, null, array or plain object). Functions, class instances and DOM objects cannot cross into Alline's renderer.`
      );
    }
    if (isComposite) {
      const snapshot = JSON.parse(JSON.stringify(value));
      if (JSON.stringify(previous) === JSON.stringify(snapshot)) return;
      this._props[name] = snapshot;
      emit({ op: "prop", id: this._id, name, value: snapshot });
      return;
    }
    this._props[name] = value;
    emit({ op: "prop", id: this._id, name, value });
  }
  /** @internal */
  _get(name) {
    return this._props[name];
  }
  /**
   * Add children to the end. Only containers accept children; the registry decides
   * which, and the check happens here so the developer gets a clear error instead of
   * a silently missing element.
   */
  add(...children) {
    for (const child of children) this.insertBefore(child, null);
    return this;
  }
  /** Insert `child` before `before` (or at the end when null). Moves it if it is
   *  already in the tree, matching how DOM insertion behaves. */
  insertBefore(child, before) {
    if (this._destroyed) return this;
    if (child === this) throw new Error("Alline: a component cannot contain itself.");
    for (let p = this; p; p = p._parent) {
      if (p === child) throw new Error("Alline: cannot add a component to its own descendant.");
    }
    child._parent?._detachLocal(child);
    const at = before ? this._children.indexOf(before) : -1;
    if (at >= 0) this._children.splice(at, 0, child);
    else this._children.push(child);
    child._parent = this;
    emit({ op: "insert", id: child._id, parent: this._id, before: before ? before._id : null });
    return this;
  }
  /** Remove a child from this node without destroying it — it can be added again. */
  removeChild(child) {
    if (child._parent !== this) return this;
    this._detachLocal(child);
    emit({ op: "detach", id: child._id });
    return this;
  }
  /** @internal Detach bookkeeping only; the caller emits the patch. */
  _detachLocal(child) {
    const at = this._children.indexOf(child);
    if (at >= 0) this._children.splice(at, 1);
    child._parent = null;
  }
  /** Remove this node from its parent. */
  remove() {
    this._parent?.removeChild(this);
    return this;
  }
  /** Remove and destroy every child. */
  clear() {
    for (const child of [...this._children]) child.destroy();
    return this;
  }
  /**
   * Permanently destroy this node and its subtree. The ids are not reused, so a
   * stale reference in Mini App code becomes inert rather than silently addressing
   * whatever was allocated next.
   */
  destroy() {
    if (this._destroyed) return;
    for (const child of [...this._children]) child.destroy();
    this._parent?._detachLocal(this);
    this._destroyed = true;
    this._handlers.clear();
    nodes.delete(this._id);
    emit({ op: "remove", id: this._id });
  }
  /** @internal Keep an event flowing from the host for the node's own state. */
  _keepInSync(event) {
    if (this._synced.has(event)) return;
    this._synced.add(event);
    if (!this._handlers.has(event)) emit({ op: "listen", id: this._id, event, on: true });
  }
  /** @internal Subscribe to an event, telling the host to start forwarding it. */
  _on(event, fn) {
    if (typeof fn !== "function") throw new TypeError("Alline: event handler must be a function.");
    let set = this._handlers.get(event);
    if (!set) {
      set = /* @__PURE__ */ new Set();
      this._handlers.set(event, set);
      if (!this._synced.has(event)) emit({ op: "listen", id: this._id, event, on: true });
    }
    set.add(fn);
    return this;
  }
  /** @internal Unsubscribe. Omitting `fn` removes every handler for the event. */
  _off(event, fn) {
    const set = this._handlers.get(event);
    if (!set) return this;
    if (fn) set.delete(fn);
    else set.clear();
    if (!set.size) {
      this._handlers.delete(event);
      if (!this._synced.has(event)) emit({ op: "listen", id: this._id, event, on: false });
    }
    return this;
  }
};
var RootNode = class extends AllineNode {
  constructor() {
    super("__root__", ROOT_NODE);
  }
  destroy() {
    throw new Error("Alline: the root cannot be destroyed. Use Alline.UI.close() to close your Mini App.");
  }
};
var root = new RootNode();
function dispatchEvent(id, event, payload) {
  const node = nodes.get(id);
  if (!node) return;
  if (payload && typeof payload.value !== "undefined") node._props.value = payload.value;
  if (payload && typeof payload.selected === "number") node._props.selected = payload.selected;
  const set = node._handlers.get(event);
  if (!set || !set.size) return;
  for (const fn of [...set]) {
    try {
      fn(payload ?? {});
    } catch (err) {
      reportUncaught(err, `${node._tag}.${event} handler`);
    }
  }
}
var errorReporter = null;
function installErrorReporter(fn) {
  errorReporter = fn;
}
function reportUncaught(err, where) {
  if (errorReporter) errorReporter(err, where);
  else console.error(`[Alline] uncaught error in ${where}:`, err);
}

// sdk/src/components.ts
function capitalize(s) {
  return s.charAt(0).toUpperCase() + s.slice(1);
}
function buildComponent(def) {
  const propNames = new Set(def.props.map((p) => p.name));
  const syncsState = def.events.some((e) => e.name === "change") && (propNames.has("value") || propNames.has("selected"));
  class Component extends AllineNode {
    static {
      this.componentName = def.name;
    }
    static {
      this.tag = def.tag;
    }
    constructor(props, ...rest) {
      super(def.tag);
      let initial = {};
      if (def.variadic && (typeof props === "string" || typeof props === "number")) {
        initial[def.variadic.prop] = [props, ...rest];
      } else if (def.variadic && Array.isArray(props)) {
        initial[def.variadic.prop] = props;
      } else if (def.shorthand && (typeof props === "string" || typeof props === "number")) {
        initial[def.shorthand.prop] = props;
      } else if (props && typeof props === "object") {
        initial = props;
      } else if (props !== void 0) {
        throw new TypeError(
          `${def.name}: expected ${def.shorthand ? `a ${def.shorthand.type} or ` : ""}an options object, got ${typeof props}.`
        );
      }
      for (const [key, value] of Object.entries(initial)) {
        if (value === void 0) continue;
        if (!propNames.has(key)) {
          throw new TypeError(
            `${def.name}: unknown option "${key}". Available: ${[...propNames].join(", ") || "(none)"}.`
          );
        }
        this._set(key, value);
      }
      if (syncsState) this._keepInSync("change");
    }
  }
  for (const prop of def.props) {
    Object.defineProperty(Component.prototype, prop.name, {
      get() {
        return this._get(prop.name);
      },
      set(value) {
        this._set(prop.name, value);
      },
      enumerable: true,
      configurable: true
    });
  }
  for (const ev of def.events) {
    const on = `on${capitalize(ev.name)}`;
    const off = `off${capitalize(ev.name)}`;
    Object.defineProperty(Component.prototype, on, {
      value(fn) {
        return this._on(ev.name, fn);
      },
      enumerable: false,
      configurable: true,
      writable: true
    });
    Object.defineProperty(Component.prototype, off, {
      value(fn) {
        return this._off(ev.name, fn);
      },
      enumerable: false,
      configurable: true,
      writable: true
    });
  }
  if (!def.container) {
    for (const method of ["add", "insertBefore", "clear"]) {
      Object.defineProperty(Component.prototype, method, {
        value() {
          throw new TypeError(
            `${def.name} cannot contain other components. Put them in an AllineColumn, AllineRow or AllineCard instead.`
          );
        },
        enumerable: false,
        configurable: true,
        writable: true
      });
    }
  }
  Object.defineProperty(Component, "name", { value: def.name, configurable: true });
  return Component;
}
var componentClasses = Object.fromEntries(
  COMPONENTS.filter((c) => !c.planned).map((c) => [c.name, buildComponent(c)])
);
function installComponents(target = globalThis) {
  for (const [name, cls] of Object.entries(componentClasses)) {
    Object.defineProperty(target, name, { value: cls, writable: false, configurable: false, enumerable: false });
  }
  for (const def of COMPONENTS.filter((c) => c.planned)) {
    Object.defineProperty(target, def.name, {
      value: function NotYetAvailable() {
        throw new Error(`${def.name} is not available yet. It is planned for Alline SDK ${def.since}.`);
      },
      writable: false,
      configurable: false,
      enumerable: false
    });
  }
}

// sdk/src/api.ts
var sink2 = null;
var nextCallId = 1;
var pending = /* @__PURE__ */ new Map();
var granted = /* @__PURE__ */ new Set();
var declared = /* @__PURE__ */ new Set();
var closed = false;
var CALL_TIMEOUT_MS = 12e4;
function installCallSink(fn) {
  sink2 = fn;
}
function setGranted(permissions) {
  granted = new Set(permissions);
}
function setDeclared(permissions) {
  declared = new Set(permissions);
}
function resolveCall(id, ok, value, error) {
  const p = pending.get(id);
  if (!p) return;
  pending.delete(id);
  clearTimeout(p.timer);
  if (ok) p.resolve(value);
  else p.reject(new AllineError(error?.code ?? "failed", error?.message ?? `Alline.${p.api} failed.`));
}
function rejectAllCalls(reason) {
  closed = true;
  for (const [id, p] of pending) {
    clearTimeout(p.timer);
    pending.delete(id);
    p.reject(new AllineError("closed", reason));
  }
}
function call(def, args) {
  if (closed) return Promise.reject(new AllineError("closed", "This Mini App is closing."));
  if (def.planned) {
    return Promise.reject(
      new AllineError("unknown_api", `Alline.${def.name} is not available yet. It is planned for Alline SDK ${def.since}.`)
    );
  }
  if (def.permission && !declared.has(def.permission)) {
    return Promise.reject(
      new AllineError(
        "permission_denied",
        `Alline.${def.name} needs the "${def.permission}" permission. Add "${def.permission}" to the permissions array in your alline.json, and the user must allow it.`
      )
    );
  }
  for (let i = 0; i < args.length; i++) {
    if (!isJsonSafe(args[i])) {
      return Promise.reject(
        new AllineError(
          "invalid_args",
          `Alline.${def.name}: argument ${i + 1} must be a plain JSON value. Functions and class instances cannot cross into Alline.`
        )
      );
    }
  }
  if (!sink2) {
    return Promise.reject(new AllineError("failed", "Alline is not ready yet. Await Alline.ready before calling APIs."));
  }
  const id = nextCallId++;
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => {
      pending.delete(id);
      reject(new AllineError("failed", `Alline.${def.name} timed out.`));
    }, CALL_TIMEOUT_MS);
    pending.set(id, { resolve, reject, api: def.name, timer });
    sink2({ t: "call", id, api: def.name, args });
  });
}
function buildNamespaces() {
  const out = {};
  for (const def of APIS) {
    const dot = def.name.lastIndexOf(".");
    const ns = def.name.slice(0, dot);
    const fn = def.name.slice(dot + 1);
    (out[ns] ??= {})[fn] = (...args) => call(def, args);
    Object.defineProperty(out[ns][fn], "name", { value: fn, configurable: true });
  }
  return out;
}
var namespaces = buildNamespaces();

// sdk/src/guest.ts
var context = {
  theme: "light",
  language: "en",
  platform: "web",
  insets: { top: 0, bottom: 0, left: 0, right: 0 }
};
var grantedPermissions = [];
var resolveReady;
var ready = new Promise((r) => {
  resolveReady = r;
});
var lifecycleHandlers = {
  pause: /* @__PURE__ */ new Set(),
  resume: /* @__PURE__ */ new Set(),
  stop: /* @__PURE__ */ new Set()
};
var musicHandlers = /* @__PURE__ */ new Set();
var pendingMusic = null;
function buildAllineGlobal(post) {
  const api = {
    /** SDK version this Mini App was built against. */
    version: SDK_VERSION,
    /** Resolves once Alline has handed over context and permissions. Await it before
     *  calling APIs if you do work at the top level of your bundle. */
    ready,
    /** The root container. Add your components to it. */
    root,
    /** Which platform Alline is running on. */
    get platform() {
      return context.platform;
    },
    /** 'light' or 'dark'. Alline components follow this already. */
    get theme() {
      return context.theme;
    },
    /** The user's language as a BCP-47 tag. */
    get language() {
      return context.language;
    },
    /**
     * Safe-area insets, in Alline density-independent pixels.
     *
     * ALLINE HAS ALREADY APPLIED THESE. Your Mini App is laid out inside the safe
     * area by default, so you never have to think about notches, status bars or
     * gesture handles — do NOT pad by these values again. They are reported so you
     * can reason about the screen you are on.
     */
    get insets() {
      return { ...context.insets };
    },
    /** Permissions the user granted. Never treat this as authorization — Alline
     *  re-checks every call. Use it to hide UI you cannot support. */
    get permissions() {
      return [...grantedPermissions];
    },
    /**
     * Listen for 'pause', 'resume' or 'stop' (save state on 'pause'), or for
     * 'music': the player's state on every change — what is playing, whether it
     * plays, and action 'open' when the user taps Alline's mini player.
     */
    on(event, fn) {
      if (event === "music") {
        musicHandlers.add(fn);
        if (pendingMusic) {
          const state = pendingMusic;
          pendingMusic = null;
          queueMicrotask(() => {
            try {
              fn(state);
            } catch (err) {
              console.error("[Alline] uncaught error in music handler:", err);
            }
          });
        }
      } else lifecycleHandlers[event]?.add(fn);
    },
    off(event, fn) {
      if (event === "music") musicHandlers.delete(fn);
      else lifecycleHandlers[event]?.delete(fn);
    },
    /** The error class every rejected Alline call throws. Has a `.code`. */
    Error: AllineError
  };
  for (const [name, ns] of Object.entries(namespaces)) {
    Object.defineProperty(api, name, { value: Object.freeze(ns), enumerable: true, writable: false });
  }
  return Object.freeze(api);
}
function runLifecycle(phase) {
  for (const fn of [...lifecycleHandlers[phase]]) {
    try {
      fn();
    } catch (err) {
      console.error(`[Alline] uncaught error in ${phase} handler:`, err);
    }
  }
}
function handleHostMessage(msg) {
  switch (msg.t) {
    case "init":
      context = msg.context;
      grantedPermissions = msg.granted;
      setGranted(msg.granted);
      setDeclared(msg.declared ?? msg.granted);
      resolveReady();
      break;
    case "result":
      resolveCall(msg.id, msg.ok, msg.value, msg.error);
      break;
    case "event":
      dispatchEvent(msg.node, msg.event, msg.payload);
      break;
    case "music":
      if (!musicHandlers.size) {
        pendingMusic = msg.state && typeof msg.state === "object" ? { ...msg.state } : {};
        break;
      }
      for (const fn of [...musicHandlers]) {
        try {
          fn(msg.state && typeof msg.state === "object" ? { ...msg.state } : {});
        } catch (err) {
          console.error("[Alline] uncaught error in music handler:", err);
        }
      }
      break;
    case "lifecycle":
      if (msg.phase === "stop") {
        runLifecycle("stop");
        rejectAllCalls("This Mini App is closing.");
      } else {
        runLifecycle(msg.phase);
      }
      break;
  }
}
function start(post) {
  installPatchSink((ops2) => post({ t: "patch", ops: ops2 }));
  installCallSink((msg) => post(msg));
  installErrorReporter((err, where) => {
    console.error(`[Alline] uncaught error in ${where}:`, err);
  });
  const Alline = buildAllineGlobal(post);
  Object.defineProperty(globalThis, "Alline", { value: Alline, writable: false, configurable: false, enumerable: false });
  installComponents();
  post({ t: "ready", sdk: SDK_VERSION });
  return (raw) => {
    if (!raw || typeof raw !== "object") return;
    handleHostMessage(raw);
  };
}

// runtime/src/icons.ts
var ICON_VIEWPORT = 3080;
var ICON_SYMBOLS = { "home": "houseFill", "chat": "bubbleLeft", "search": "magnifyingglass", "discover": "magnifyingglass", "person": "personFill", "account": "personFill", "people": "person2Fill", "settings": "gear", "history": "clock", "clock": "clock", "star": "star", "star-fill": "starFill", "heart": "heart", "heart-fill": "heartFill", "bookmark": "bookmarkFill", "add": "plus", "play": "playFill", "pause": "pauseFill", "backward": "backward", "forward": "forward", "video": "videoFill", "film": "film", "photo": "photo", "camera": "camera", "share": "squareAndArrowUp", "upload": "squareAndArrowUp", "download": "squareAndArrowDown", "bell": "bell", "trash": "trash", "link": "link", "refresh": "arrowClockwise", "close": "xmark", "check": "checkmark", "edit": "pencil", "more": "ellipsis", "send": "paperplaneFill", "globe": "globe", "lock": "lock", "flag": "flag", "sparkles": "sparkles", "music": "musicNote", "folder": "folder", "filter": "line3HorizontalDecrease", "list": "listBullet", "chart": "chartBar", "eye": "eye", "gift": "gift", "tag": "tag" };
var ICON_PATHS = { "houseFill": ["M1270,2431 L1810,2431 L1810,1843 Q1810,1809 1790,1788 Q1769,1767 1734,1767 L1347,1767 Q1312,1767 1291,1788 Q1270,1809 1270,1843 L1270,2431 Z M658,2372 L658,1578 L1480,889 Q1540,838 1600,889 L2422,1578 L2422,2372 Q2422,2476 2363,2534 Q2303,2592 2198,2592 L883,2592 Q777,2592 718,2534 Q658,2476 658,2372 Z M432,1557 Q392,1557 369,1532 Q346,1508 346,1477 Q346,1438 378,1412 L1420,537 Q1476,489 1540,489 Q1604,489 1660,537 L2702,1412 Q2734,1438 2734,1477 Q2734,1508 2712,1532 Q2689,1557 2648,1557 Q2627,1557 2610,1547 Q2592,1537 2577,1525 L1575,684 Q1559,670 1540,670 Q1521,670 1505,684 L504,1525 Q488,1537 471,1547 Q453,1557 432,1557 Z M2191,1026 L2191,787 Q2191,754 2211,734 Q2231,715 2263,715 L2370,715 Q2403,715 2423,734 Q2442,754 2442,787 L2442,1238 L2191,1026 Z"], "bubbleLeft": ["M1540,2514 Q1221,2514 963,2400 Q886,2453 788,2483 Q690,2514 596,2514 Q544,2514 516,2484 Q487,2454 489,2413 Q491,2372 530,2338 Q564,2308 578,2275 Q592,2242 592,2202 Q592,2171 578,2133 Q564,2095 528,2042 Q480,1971 446,1890 Q412,1810 395,1721 Q377,1633 377,1540 Q377,1328 464,1150 Q550,972 707,841 Q863,710 1076,638 Q1288,567 1540,567 Q1791,567 2004,638 Q2216,710 2373,841 Q2530,972 2617,1150 Q2703,1328 2703,1540 Q2703,1751 2617,1929 Q2530,2107 2374,2238 Q2217,2369 2005,2441 Q1792,2514 1540,2514 Z M1540,2353 Q1760,2353 1944,2292 Q2128,2232 2262,2122 Q2396,2013 2469,1864 Q2542,1716 2542,1540 Q2542,1364 2469,1215 Q2396,1067 2262,957 Q2128,848 1944,788 Q1760,728 1540,728 Q1319,728 1136,788 Q952,848 818,957 Q684,1067 611,1215 Q538,1364 538,1540 Q538,1655 570,1759 Q602,1864 662,1951 Q710,2023 732,2084 Q753,2146 753,2202 Q753,2241 743,2271 Q733,2302 718,2329 Q756,2321 793,2304 Q830,2288 862,2268 Q908,2241 947,2236 Q985,2231 1033,2252 Q1142,2301 1270,2327 Q1397,2353 1540,2353 Z"], "magnifyingglass": ["M563,1352 Q563,1187 625,1042 Q687,898 797,788 Q907,678 1052,616 Q1196,554 1361,554 Q1526,554 1671,616 Q1815,678 1925,788 Q2035,898 2097,1042 Q2159,1187 2159,1352 Q2159,1489 2116,1612 Q2072,1735 1995,1835 L2484,2327 Q2500,2343 2509,2364 Q2517,2385 2517,2409 Q2517,2442 2503,2469 Q2488,2496 2462,2511 Q2436,2527 2402,2527 Q2378,2527 2357,2518 Q2335,2510 2317,2493 L1825,2000 Q1727,2070 1609,2110 Q1491,2150 1361,2150 Q1196,2150 1052,2088 Q907,2026 797,1916 Q687,1806 625,1661 Q563,1517 563,1352 Z M734,1352 Q734,1482 783,1595 Q831,1709 918,1795 Q1004,1881 1118,1930 Q1231,1979 1361,1979 Q1491,1979 1605,1930 Q1718,1881 1804,1795 Q1890,1709 1939,1595 Q1988,1482 1988,1352 Q1988,1222 1939,1108 Q1890,995 1804,908 Q1718,822 1605,773 Q1491,725 1361,725 Q1231,725 1118,773 Q1004,822 918,908 Q831,995 783,1108 Q734,1222 734,1352 Z"], "personFill": ["M870,2439 Q790,2439 744,2404 Q699,2368 699,2306 Q699,2209 757,2103 Q815,1996 925,1903 Q1035,1809 1190,1751 Q1346,1692 1540,1692 Q1735,1692 1890,1751 Q2046,1809 2155,1903 Q2265,1996 2323,2103 Q2382,2209 2382,2306 Q2382,2368 2336,2404 Q2291,2439 2211,2439 L870,2439 Z M1541,1513 Q1434,1513 1343,1455 Q1252,1396 1196,1297 Q1141,1197 1141,1073 Q1141,951 1196,853 Q1252,755 1343,698 Q1434,641 1541,641 Q1648,641 1739,697 Q1830,753 1885,851 Q1941,948 1941,1071 Q1941,1196 1885,1296 Q1830,1396 1739,1455 Q1648,1513 1541,1513 Z"], "person2Fill": ["M1433,2439 Q1315,2439 1268,2406 Q1220,2372 1220,2306 Q1220,2209 1278,2103 Q1336,1996 1446,1903 Q1556,1809 1712,1751 Q1867,1692 2061,1692 Q2256,1692 2412,1751 Q2567,1809 2677,1903 Q2786,1996 2845,2103 Q2903,2209 2903,2306 Q2903,2372 2855,2406 Q2807,2439 2689,2439 L1433,2439 Z M2062,1513 Q1954,1513 1863,1455 Q1772,1396 1717,1297 Q1662,1197 1662,1073 Q1662,951 1718,853 Q1773,755 1864,698 Q1955,641 2062,641 Q2169,641 2260,697 Q2351,753 2406,851 Q2461,948 2461,1071 Q2461,1196 2406,1296 Q2351,1396 2260,1455 Q2169,1513 2062,1513 Z M353,2439 Q258,2439 218,2403 Q177,2366 177,2298 Q177,2195 228,2088 Q279,1980 375,1890 Q470,1800 606,1745 Q741,1689 910,1689 Q1050,1689 1159,1726 Q1267,1762 1351,1818 Q1270,1881 1209,1964 Q1147,2046 1112,2134 Q1077,2222 1075,2302 Q1073,2382 1112,2439 L353,2439 Z M910,1536 Q817,1536 738,1485 Q658,1434 610,1347 Q562,1260 562,1153 Q562,1046 611,961 Q659,876 739,827 Q818,777 910,777 Q1003,777 1083,826 Q1162,874 1210,959 Q1258,1043 1258,1151 Q1258,1259 1210,1347 Q1162,1434 1083,1485 Q1004,1536 910,1536 Z"], "gear": ["M1540,2689 Q1520,2689 1506,2676 Q1491,2662 1486,2626 L1475,2546 Q1472,2520 1458,2506 Q1443,2491 1416,2488 Q1387,2485 1369,2495 Q1350,2505 1341,2528 L1311,2604 Q1296,2638 1279,2646 Q1262,2654 1243,2650 Q1223,2645 1213,2629 Q1202,2612 1205,2576 L1217,2495 Q1221,2468 1209,2451 Q1196,2433 1172,2423 Q1125,2403 1093,2443 L1043,2507 Q1020,2538 1002,2542 Q983,2545 966,2534 Q947,2524 942,2507 Q936,2489 950,2454 L981,2379 Q1001,2331 958,2299 Q935,2283 914,2282 Q893,2280 872,2295 L808,2345 Q779,2368 760,2367 Q740,2366 726,2353 Q712,2338 711,2319 Q710,2299 732,2270 L783,2205 Q814,2164 781,2123 Q765,2103 745,2095 Q725,2087 700,2098 L625,2131 Q590,2144 572,2139 Q554,2133 545,2115 Q534,2097 538,2079 Q541,2060 572,2037 L636,1987 Q676,1956 656,1907 Q632,1855 583,1861 L504,1872 Q467,1877 451,1867 Q434,1856 429,1837 Q424,1818 433,1801 Q441,1783 475,1768 L551,1737 Q575,1727 585,1709 Q594,1690 590,1664 Q586,1638 574,1624 Q561,1609 533,1604 L453,1594 Q416,1589 403,1575 Q390,1560 390,1540 Q390,1520 403,1506 Q416,1491 453,1486 L533,1476 Q561,1471 574,1456 Q586,1441 590,1415 Q600,1363 551,1341 L476,1311 Q441,1296 433,1279 Q424,1262 429,1243 Q434,1223 451,1213 Q467,1202 503,1206 L584,1217 Q633,1222 655,1174 Q677,1125 636,1093 L572,1043 Q545,1023 539,1004 Q532,985 545,965 Q555,945 574,941 Q593,937 625,950 L700,981 Q726,991 744,985 Q762,978 780,958 Q816,913 784,873 L733,809 Q695,759 726,727 Q742,711 762,712 Q782,713 809,733 L873,784 Q895,800 916,799 Q937,797 958,781 Q1001,749 981,701 L950,625 Q936,591 942,574 Q947,556 966,545 Q984,535 1003,540 Q1021,544 1043,572 L1093,637 Q1123,675 1173,656 Q1198,647 1210,630 Q1222,612 1218,585 L1207,505 Q1202,472 1211,454 Q1220,436 1243,430 Q1265,424 1282,435 Q1298,446 1312,476 L1343,552 Q1352,575 1370,585 Q1388,594 1414,591 Q1442,589 1457,575 Q1471,560 1476,535 L1486,452 Q1491,417 1506,404 Q1520,391 1541,391 Q1560,391 1575,404 Q1589,417 1594,453 L1605,534 Q1608,561 1623,575 Q1637,588 1664,592 Q1691,596 1710,586 Q1729,576 1739,552 L1769,476 Q1782,445 1799,435 Q1816,425 1837,430 Q1859,435 1869,452 Q1878,468 1874,504 L1862,585 Q1855,635 1905,655 Q1956,676 1987,637 L2037,572 Q2058,545 2077,540 Q2095,534 2115,545 Q2133,555 2139,573 Q2144,591 2130,625 L2099,701 Q2080,746 2123,781 Q2143,797 2165,800 Q2186,802 2207,785 L2272,734 Q2300,712 2320,713 Q2339,713 2354,727 Q2368,741 2369,761 Q2369,781 2347,810 L2297,874 Q2268,913 2299,957 Q2314,977 2334,985 Q2354,992 2379,982 L2455,949 Q2488,936 2507,941 Q2525,946 2536,966 Q2546,983 2542,1002 Q2538,1020 2508,1043 L2444,1093 Q2405,1122 2424,1174 Q2432,1197 2451,1210 Q2470,1222 2496,1218 L2576,1207 Q2612,1202 2629,1213 Q2645,1224 2651,1243 Q2656,1262 2648,1280 Q2639,1297 2605,1312 L2529,1342 Q2482,1362 2489,1414 Q2493,1440 2506,1456 Q2519,1471 2547,1476 L2627,1486 Q2663,1491 2677,1506 Q2690,1520 2690,1540 Q2690,1560 2677,1575 Q2663,1589 2627,1594 L2547,1604 Q2520,1608 2506,1623 Q2492,1638 2489,1663 Q2483,1720 2529,1738 L2604,1769 Q2639,1783 2647,1801 Q2655,1818 2651,1837 Q2646,1857 2630,1868 Q2613,1878 2577,1873 L2495,1862 Q2444,1857 2425,1906 Q2405,1956 2444,1987 L2508,2037 Q2538,2060 2542,2079 Q2546,2097 2535,2114 Q2525,2133 2508,2139 Q2490,2144 2455,2130 L2379,2099 Q2354,2088 2335,2095 Q2315,2101 2300,2121 Q2266,2167 2296,2206 L2346,2271 Q2369,2299 2368,2319 Q2367,2338 2354,2353 Q2339,2367 2320,2368 Q2300,2368 2271,2346 L2206,2296 Q2185,2280 2165,2282 Q2145,2283 2124,2298 Q2078,2330 2099,2379 L2130,2454 Q2144,2489 2139,2507 Q2133,2524 2115,2534 Q2097,2545 2079,2542 Q2060,2538 2037,2507 L1987,2442 Q1956,2402 1908,2423 Q1854,2447 1861,2495 L1872,2575 Q1877,2612 1867,2628 Q1856,2644 1837,2650 Q1818,2655 1801,2647 Q1783,2638 1768,2604 L1737,2528 Q1727,2505 1710,2495 Q1692,2484 1666,2489 Q1639,2492 1624,2506 Q1608,2520 1604,2545 L1594,2627 Q1589,2663 1575,2676 Q1560,2689 1540,2689 Z M960,2124 Q1006,2171 1053,2162 Q1099,2153 1132,2096 L1401,1632 Q1429,1584 1429,1541 Q1429,1498 1402,1450 L1131,983 Q1098,926 1052,917 Q1006,908 960,955 Q845,1067 779,1217 Q713,1367 713,1540 Q713,1712 779,1863 Q845,2013 960,2124 Z M1535,2361 Q1678,2361 1807,2315 Q1935,2269 2040,2186 Q2145,2103 2219,1991 Q2292,1879 2326,1746 Q2344,1682 2314,1647 Q2284,1611 2217,1611 L1682,1611 Q1576,1611 1523,1702 L1255,2166 Q1221,2224 1237,2268 Q1252,2312 1316,2330 Q1369,2345 1424,2353 Q1478,2361 1535,2361 Z M1532,1599 Q1556,1599 1573,1582 Q1589,1565 1589,1542 Q1589,1518 1573,1501 Q1556,1484 1532,1484 Q1508,1484 1492,1501 Q1475,1518 1475,1542 Q1475,1565 1492,1582 Q1508,1599 1532,1599 Z M1682,1469 L2218,1469 Q2284,1469 2314,1434 Q2344,1398 2326,1334 Q2293,1201 2219,1089 Q2145,976 2040,893 Q1935,810 1807,764 Q1678,718 1535,718 Q1478,718 1423,726 Q1368,734 1316,749 Q1253,766 1238,811 Q1222,855 1254,912 L1525,1379 Q1576,1469 1682,1469 Z"], "clock": ["M1017,1648 L1539,1648 Q1569,1648 1589,1628 Q1609,1608 1609,1578 L1609,904 Q1609,875 1589,855 Q1569,835 1539,835 Q1510,835 1490,855 Q1470,875 1470,904 L1470,1509 L1017,1509 Q987,1509 967,1529 Q947,1549 947,1578 Q947,1608 967,1628 Q987,1648 1017,1648 Z M1540,2560 Q1329,2560 1144,2481 Q959,2401 819,2261 Q679,2120 600,1936 Q520,1751 520,1540 Q520,1329 600,1144 Q679,959 819,819 Q959,679 1144,600 Q1329,520 1540,520 Q1751,520 1936,600 Q2121,679 2261,819 Q2401,959 2481,1144 Q2560,1329 2560,1540 Q2560,1751 2481,1936 Q2401,2120 2261,2261 Q2121,2401 1936,2481 Q1751,2560 1540,2560 Z"], "star": ["M856,2580 Q825,2557 818,2518 Q812,2479 831,2425 L1040,1803 L506,1419 Q459,1386 441,1351 Q423,1316 435,1279 Q447,1243 482,1225 Q517,1207 575,1208 L1230,1212 L1429,587 Q1447,532 1474,504 Q1502,476 1540,476 Q1579,476 1606,504 Q1634,532 1652,587 L1851,1212 L2506,1208 Q2564,1207 2599,1225 Q2634,1243 2646,1279 Q2658,1316 2640,1351 Q2622,1386 2575,1419 L2041,1803 L2250,2425 Q2269,2479 2262,2518 Q2256,2557 2225,2580 Q2194,2604 2155,2597 Q2116,2589 2070,2556 L1540,2167 L1011,2556 Q965,2589 926,2597 Q887,2604 856,2580 Z M1000,2382 Q1002,2385 1009,2380 L1490,2013 Q1514,1994 1540,1994 Q1567,1994 1591,2013 L2072,2380 Q2079,2385 2081,2382 Q2082,2380 2081,2373 L1882,1801 Q1875,1782 1875,1765 Q1876,1748 1885,1734 Q1894,1719 1911,1707 L2409,1363 Q2416,1359 2414,1355 Q2413,1352 2405,1352 L1800,1363 Q1769,1364 1749,1351 Q1729,1337 1720,1306 L1546,727 Q1544,719 1540,719 Q1537,719 1535,727 L1361,1306 Q1352,1337 1332,1351 Q1312,1364 1281,1363 L676,1352 Q668,1352 667,1355 Q665,1359 672,1363 L1170,1707 Q1187,1719 1196,1734 Q1205,1748 1205,1765 Q1206,1782 1199,1801 L1000,2373 Q998,2380 1000,2382 Z"], "starFill": ["M856,2580 Q825,2557 818,2518 Q812,2479 831,2425 L1040,1803 L506,1419 Q459,1386 441,1351 Q423,1316 435,1279 Q447,1243 482,1226 Q517,1208 575,1208 L1230,1208 L1429,587 Q1447,532 1474,504 Q1502,476 1540,476 Q1579,476 1606,504 Q1634,532 1652,587 L1851,1208 L2506,1208 Q2564,1208 2599,1226 Q2634,1243 2646,1279 Q2658,1316 2640,1351 Q2622,1386 2575,1419 L2041,1803 L2250,2425 Q2269,2479 2262,2518 Q2256,2557 2225,2580 Q2194,2604 2155,2597 Q2116,2589 2070,2556 L1540,2167 L1011,2556 Q965,2589 926,2597 Q887,2604 856,2580 Z"], "heart": ["M547,1226 Q547,1093 590,983 Q632,872 709,791 Q786,710 890,666 Q993,622 1114,622 Q1253,622 1363,683 Q1473,744 1540,845 Q1608,744 1718,683 Q1827,622 1966,622 Q2088,622 2192,666 Q2295,710 2372,791 Q2448,872 2491,983 Q2533,1093 2533,1226 Q2533,1439 2421,1648 Q2308,1856 2102,2054 Q1895,2251 1613,2431 Q1597,2441 1577,2450 Q1556,2458 1540,2458 Q1525,2458 1505,2450 Q1484,2441 1468,2431 Q1186,2251 979,2054 Q772,1856 660,1648 Q547,1439 547,1226 Z M708,1226 Q708,1365 775,1508 Q842,1650 957,1787 Q1072,1924 1218,2049 Q1363,2173 1520,2277 Q1536,2289 1540,2289 Q1544,2289 1561,2277 Q1718,2173 1864,2049 Q2009,1924 2124,1787 Q2238,1650 2305,1508 Q2372,1365 2372,1226 Q2372,1093 2320,994 Q2267,894 2176,839 Q2084,783 1968,783 Q1874,783 1807,817 Q1739,850 1691,901 Q1642,951 1608,1000 Q1586,1029 1572,1040 Q1558,1051 1540,1051 Q1522,1051 1508,1041 Q1493,1030 1472,1000 Q1440,950 1392,900 Q1344,850 1275,817 Q1206,783 1112,783 Q996,783 905,839 Q813,894 761,994 Q708,1093 708,1226 Z"], "heartFill": ["M1540,2458 Q1525,2458 1505,2450 Q1484,2441 1468,2431 Q1186,2251 979,2054 Q772,1856 660,1648 Q547,1439 547,1226 Q547,1093 590,983 Q632,872 708,791 Q784,710 885,666 Q986,622 1104,622 Q1251,622 1362,697 Q1473,772 1540,895 Q1608,771 1719,697 Q1830,622 1976,622 Q2094,622 2196,666 Q2297,710 2373,791 Q2448,872 2491,983 Q2533,1093 2533,1226 Q2533,1439 2421,1648 Q2308,1856 2102,2054 Q1895,2251 1613,2431 Q1597,2441 1577,2450 Q1556,2458 1540,2458 Z"], "bookmarkFill": ["M972,2613 Q922,2613 894,2581 Q866,2549 866,2491 L866,755 Q866,612 937,540 Q1008,468 1149,468 L1931,468 Q2072,468 2143,540 Q2214,612 2214,755 L2214,2491 Q2214,2549 2186,2581 Q2158,2613 2108,2613 Q2071,2613 2040,2588 Q2008,2563 1940,2498 L1549,2113 Q1540,2103 1531,2113 L1140,2498 Q1072,2564 1040,2588 Q1008,2613 972,2613 Z"], "plus": ["M1630,2276 Q1630,2312 1604,2339 Q1577,2365 1540,2365 Q1503,2365 1477,2339 Q1451,2312 1451,2276 L1451,804 Q1451,768 1477,742 Q1503,715 1540,715 Q1577,715 1604,742 Q1630,768 1630,804 L1630,2276 Z M804,1629 Q768,1629 742,1603 Q715,1577 715,1540 Q715,1503 742,1477 Q768,1450 804,1450 L2276,1450 Q2312,1450 2339,1477 Q2365,1503 2365,1540 Q2365,1577 2339,1603 Q2312,1629 2276,1629 L804,1629 Z"], "playFill": ["M794,2234 L794,846 Q794,771 831,736 Q868,700 919,700 Q964,700 1011,726 L2176,1407 Q2238,1443 2262,1472 Q2287,1500 2287,1540 Q2287,1579 2262,1608 Q2238,1637 2176,1673 L1011,2354 Q964,2380 919,2380 Q868,2380 831,2344 Q794,2308 794,2234 Z"], "pauseFill": ["M1063,2367 Q997,2367 964,2333 Q930,2299 930,2233 L930,846 Q930,780 964,747 Q997,713 1063,713 L1291,713 Q1356,713 1390,745 Q1424,777 1424,846 L1424,2233 Q1424,2299 1390,2333 Q1356,2367 1291,2367 L1063,2367 Z M1790,2367 Q1724,2367 1690,2333 Q1656,2299 1656,2233 L1656,846 Q1656,780 1690,747 Q1724,713 1790,713 L2017,713 Q2083,713 2117,745 Q2150,777 2150,846 L2150,2233 Q2150,2299 2117,2333 Q2083,2367 2017,2367 L1790,2367 Z"], "backward": ["M182,2165 L182,914 Q182,844 217,810 Q253,776 301,776 Q345,776 388,801 L1439,1413 Q1495,1446 1519,1474 Q1543,1502 1543,1540 Q1543,1578 1519,1606 Q1495,1634 1439,1667 L388,2279 Q345,2304 301,2304 Q253,2304 217,2270 Q182,2236 182,2165 Z M343,2086 Q343,2106 361,2106 Q367,2106 373,2102 L1306,1555 Q1316,1549 1316,1540 Q1316,1531 1306,1525 L373,978 Q367,974 361,974 Q343,974 343,994 L343,2086 Z M1538,2165 L1538,914 Q1538,844 1573,810 Q1608,776 1657,776 Q1701,776 1744,801 L2794,1413 Q2851,1446 2875,1474 Q2899,1502 2899,1540 Q2899,1578 2875,1606 Q2851,1634 2794,1667 L1744,2279 Q1701,2304 1657,2304 Q1608,2304 1573,2270 Q1538,2236 1538,2165 Z M1699,2086 Q1699,2106 1716,2106 Q1722,2106 1728,2102 L2662,1555 Q2672,1549 2672,1540 Q2672,1531 2662,1525 L1728,978 Q1722,974 1716,974 Q1699,974 1699,994 L1699,2086 Z"], "forward": ["M182,2165 L182,914 Q182,844 217,810 Q253,776 301,776 Q345,776 388,801 L1439,1413 Q1495,1446 1519,1474 Q1543,1502 1543,1540 Q1543,1578 1519,1606 Q1495,1634 1439,1667 L388,2279 Q345,2304 301,2304 Q253,2304 217,2270 Q182,2236 182,2165 Z M343,2086 Q343,2106 361,2106 Q367,2106 373,2102 L1306,1555 Q1316,1549 1316,1540 Q1316,1531 1306,1525 L373,978 Q367,974 361,974 Q343,974 343,994 L343,2086 Z M1538,2165 L1538,914 Q1538,844 1573,810 Q1608,776 1657,776 Q1701,776 1744,801 L2794,1413 Q2851,1446 2875,1474 Q2899,1502 2899,1540 Q2899,1578 2875,1606 Q2851,1634 2794,1667 L1744,2279 Q1701,2304 1657,2304 Q1608,2304 1573,2270 Q1538,2236 1538,2165 Z M1699,2086 Q1699,2106 1716,2106 Q1722,2106 1728,2102 L2662,1555 Q2672,1549 2672,1540 Q2672,1531 2662,1525 L1728,978 Q1722,974 1716,974 Q1699,974 1699,994 L1699,2086 Z"], "videoFill": ["M634,2352 Q483,2352 398,2269 Q313,2186 313,2035 L313,1044 Q313,894 401,811 Q490,728 634,728 L1718,728 Q1869,728 1949,811 Q2029,894 2029,1044 L2029,2035 Q2029,2186 1944,2269 Q1859,2352 1708,2352 L634,2352 Z M2165,1835 L2165,1244 L2529,930 Q2555,907 2583,894 Q2612,881 2639,881 Q2697,881 2732,920 Q2768,958 2768,1020 L2768,2060 Q2768,2122 2732,2161 Q2697,2199 2639,2199 Q2612,2199 2583,2186 Q2555,2172 2529,2150 L2165,1835 Z"], "film": ["M564,2461 Q472,2461 417,2407 Q361,2352 361,2261 L361,818 Q361,728 417,674 Q472,619 564,619 L2516,619 Q2609,619 2664,674 Q2719,728 2719,818 L2719,2261 Q2719,2352 2664,2407 Q2609,2461 2516,2461 L564,2461 Z M565,2300 L690,2300 Q712,2300 725,2286 Q738,2272 738,2251 L738,2135 Q738,2114 725,2101 Q712,2087 690,2087 L561,2087 Q539,2087 526,2101 Q512,2114 512,2135 L512,2248 Q512,2300 565,2300 Z M561,1969 L690,1969 Q712,1969 725,1955 Q738,1940 738,1921 L738,1807 Q738,1785 725,1772 Q712,1758 690,1758 L561,1758 Q539,1758 526,1772 Q512,1785 512,1807 L512,1921 Q512,1940 526,1955 Q539,1969 561,1969 Z M561,1645 L690,1645 Q712,1645 725,1631 Q738,1617 738,1598 L738,1484 Q738,1462 725,1449 Q712,1435 690,1435 L561,1435 Q539,1435 526,1449 Q512,1462 512,1484 L512,1598 Q512,1617 526,1631 Q539,1645 561,1645 Z M561,1324 L690,1324 Q712,1324 725,1310 Q738,1296 738,1277 L738,1162 Q738,1140 725,1127 Q712,1113 690,1113 L561,1113 Q539,1113 526,1127 Q512,1140 512,1162 L512,1277 Q512,1296 526,1310 Q539,1324 561,1324 Z M561,993 L690,993 Q712,993 725,979 Q738,965 738,946 L738,829 Q738,807 725,794 Q712,780 690,780 L565,780 Q512,780 512,833 L512,946 Q512,965 526,979 Q539,993 561,993 Z M927,2300 L2154,2300 Q2176,2300 2189,2288 Q2201,2275 2201,2252 L2201,1669 Q2201,1647 2189,1635 Q2176,1622 2154,1622 L927,1622 Q904,1622 892,1635 Q879,1647 879,1669 L879,2252 Q879,2275 892,2288 Q904,2300 927,2300 Z M927,1460 L2154,1460 Q2176,1460 2189,1448 Q2201,1435 2201,1413 L2201,826 Q2201,804 2189,792 Q2176,780 2154,780 L927,780 Q904,780 892,792 Q879,804 879,826 L879,1413 Q879,1435 892,1448 Q904,1460 927,1460 Z M2390,2300 L2515,2300 Q2568,2300 2568,2248 L2568,2135 Q2568,2114 2555,2101 Q2541,2087 2519,2087 L2390,2087 Q2369,2087 2356,2101 Q2342,2114 2342,2135 L2342,2251 Q2342,2272 2356,2286 Q2369,2300 2390,2300 Z M2390,1969 L2519,1969 Q2541,1969 2555,1955 Q2568,1940 2568,1921 L2568,1807 Q2568,1785 2555,1772 Q2542,1758 2519,1758 L2390,1758 Q2369,1758 2356,1772 Q2342,1785 2342,1807 L2342,1921 Q2342,1940 2356,1955 Q2369,1969 2390,1969 Z M2390,1645 L2519,1645 Q2541,1645 2555,1631 Q2568,1617 2568,1598 L2568,1484 Q2568,1462 2555,1449 Q2542,1435 2519,1435 L2390,1435 Q2369,1435 2356,1449 Q2342,1462 2342,1484 L2342,1598 Q2342,1617 2356,1631 Q2369,1645 2390,1645 Z M2390,1324 L2519,1324 Q2541,1324 2555,1310 Q2568,1296 2568,1277 L2568,1162 Q2568,1140 2555,1127 Q2542,1113 2519,1113 L2390,1113 Q2369,1113 2356,1127 Q2342,1140 2342,1162 L2342,1277 Q2342,1296 2356,1310 Q2369,1324 2390,1324 Z M2390,993 L2519,993 Q2541,993 2555,979 Q2568,965 2568,946 L2568,833 Q2568,780 2515,780 L2390,780 Q2369,780 2356,794 Q2342,807 2342,829 L2342,946 Q2342,965 2356,979 Q2369,993 2390,993 Z"], "photo": ["M668,2391 Q556,2391 500,2322 Q444,2254 439,2118 L820,1774 Q851,1745 883,1731 Q915,1718 949,1718 Q984,1718 1019,1732 Q1053,1747 1084,1775 L1269,1942 L1721,1538 Q1756,1508 1793,1493 Q1830,1478 1871,1478 Q1912,1478 1951,1493 Q1989,1509 2022,1540 L2616,2098 Q2616,2242 2548,2316 Q2480,2391 2344,2391 L668,2391 Z M1106,1550 Q1041,1550 988,1518 Q934,1487 902,1433 Q870,1379 870,1314 Q870,1250 902,1196 Q934,1142 988,1110 Q1041,1078 1106,1078 Q1171,1078 1224,1110 Q1277,1142 1309,1196 Q1341,1250 1341,1314 Q1341,1379 1309,1433 Q1277,1487 1224,1518 Q1171,1550 1106,1550 Z M675,2461 Q518,2461 440,2383 Q361,2306 361,2152 L361,930 Q361,775 440,697 Q518,620 675,620 L2405,620 Q2563,620 2641,698 Q2719,776 2719,930 L2719,2152 Q2719,2306 2641,2383 Q2563,2461 2405,2461 L675,2461 Z M677,2300 L2403,2300 Q2477,2300 2518,2260 Q2558,2221 2558,2143 L2558,939 Q2558,861 2518,821 Q2477,781 2403,781 L677,781 Q602,781 562,821 Q522,861 522,939 L522,2143 Q522,2221 562,2260 Q602,2300 677,2300 Z"], "camera": ["M2384,1354 Q2436,1354 2473,1317 Q2509,1281 2509,1230 Q2509,1178 2473,1142 Q2436,1106 2384,1106 Q2333,1106 2297,1142 Q2260,1178 2260,1230 Q2260,1281 2297,1317 Q2333,1354 2384,1354 Z M626,2494 Q469,2494 391,2416 Q312,2339 312,2184 L312,1137 Q312,983 391,905 Q469,828 626,828 L905,828 Q964,828 992,813 Q1020,799 1053,762 L1133,672 Q1171,631 1216,609 Q1260,587 1337,587 L1736,587 Q1813,587 1858,609 Q1903,631 1940,672 L2020,762 Q2043,787 2062,801 Q2080,816 2104,822 Q2128,828 2168,828 L2454,828 Q2610,828 2689,905 Q2768,983 2768,1137 L2768,2184 Q2768,2339 2689,2416 Q2610,2494 2454,2494 L626,2494 Z M1540,2199 Q1653,2199 1752,2157 Q1851,2115 1926,2040 Q2001,1965 2043,1866 Q2085,1767 2085,1652 Q2085,1500 2012,1376 Q1939,1252 1815,1179 Q1691,1106 1540,1106 Q1426,1106 1327,1148 Q1228,1190 1154,1265 Q1079,1340 1037,1439 Q994,1538 994,1652 Q994,1767 1037,1866 Q1079,1965 1154,2040 Q1228,2115 1327,2157 Q1426,2199 1540,2199 Z M1540,2047 Q1431,2047 1342,1994 Q1252,1941 1199,1851 Q1145,1762 1145,1652 Q1145,1543 1199,1453 Q1252,1364 1342,1310 Q1431,1257 1540,1257 Q1649,1257 1739,1310 Q1828,1364 1881,1453 Q1934,1543 1934,1652 Q1934,1762 1881,1851 Q1828,1941 1739,1994 Q1649,2047 1540,2047 Z"], "squareAndArrowUp": ["M1201,884 Q1170,884 1149,864 Q1129,844 1129,814 Q1129,785 1153,761 L1482,443 Q1498,428 1511,423 Q1525,417 1540,417 Q1556,417 1569,423 Q1583,428 1598,443 L1928,761 Q1951,785 1951,814 Q1951,844 1930,864 Q1909,884 1878,884 Q1845,884 1824,860 L1670,695 L1540,558 L1411,695 L1256,860 Q1235,884 1201,884 Z M1540,1880 Q1508,1880 1484,1858 Q1461,1835 1461,1803 L1461,786 L1473,516 Q1475,489 1494,469 Q1513,449 1540,449 Q1568,449 1587,469 Q1606,489 1608,516 L1620,786 L1620,1803 Q1620,1835 1596,1858 Q1573,1880 1540,1880 Z M1071,2663 Q870,2663 761,2555 Q653,2446 653,2245 L653,1475 Q653,1274 761,1166 Q870,1057 1071,1057 L1273,1057 L1273,1218 L1071,1218 Q948,1218 881,1285 Q814,1352 814,1475 L814,2245 Q814,2369 881,2436 Q948,2502 1071,2502 L2009,2502 Q2133,2502 2200,2436 Q2267,2369 2267,2245 L2267,1475 Q2267,1352 2200,1285 Q2133,1218 2009,1218 L1807,1218 L1807,1057 L2009,1057 Q2211,1057 2319,1166 Q2428,1274 2428,1475 L2428,2245 Q2428,2446 2319,2555 Q2211,2663 2009,2663 L1071,2663 Z"], "squareAndArrowDown": ["M1071,2609 Q870,2609 761,2501 Q653,2392 653,2191 L653,1421 Q653,1220 761,1112 Q870,1003 1071,1003 L1273,1003 L1273,1164 L1071,1164 Q948,1164 881,1231 Q814,1298 814,1421 L814,2191 Q814,2314 881,2381 Q948,2448 1071,2448 L2009,2448 Q2133,2448 2200,2381 Q2267,2314 2267,2191 L2267,1421 Q2267,1298 2200,1231 Q2133,1164 2009,1164 L1807,1164 L1807,1003 L2009,1003 Q2211,1003 2319,1112 Q2428,1220 2428,1421 L2428,2191 Q2428,2392 2319,2501 Q2211,2609 2009,2609 L1071,2609 Z M1541,471 Q1573,471 1596,494 Q1620,517 1620,548 L1620,1566 L1608,1835 Q1606,1863 1587,1883 Q1568,1902 1541,1902 Q1513,1902 1494,1883 Q1475,1863 1473,1835 L1461,1566 L1461,548 Q1461,517 1484,494 Q1508,471 1541,471 Z M1201,1467 Q1235,1467 1256,1491 L1411,1656 L1541,1794 L1670,1656 L1825,1491 Q1845,1467 1879,1467 Q1910,1467 1931,1487 Q1952,1507 1952,1537 Q1952,1566 1928,1590 L1598,1908 Q1583,1923 1569,1929 Q1556,1935 1541,1935 Q1525,1935 1511,1929 Q1498,1923 1483,1908 L1153,1590 Q1129,1566 1129,1537 Q1129,1507 1149,1487 Q1170,1467 1201,1467 Z"], "bell": ["M597,2090 Q597,2040 626,1993 Q655,1946 698,1901 Q742,1856 785,1811 Q818,1777 836,1722 Q855,1667 864,1605 Q873,1543 877,1485 Q880,1288 918,1139 Q956,989 1037,889 Q1119,789 1252,741 Q1277,643 1353,575 Q1430,507 1540,507 Q1651,507 1727,575 Q1804,643 1829,741 Q1962,789 2043,889 Q2124,989 2162,1139 Q2201,1288 2204,1485 Q2208,1543 2217,1605 Q2226,1667 2244,1722 Q2263,1777 2296,1811 Q2339,1856 2382,1901 Q2426,1946 2455,1993 Q2484,2040 2484,2090 Q2484,2145 2444,2178 Q2404,2211 2333,2211 L1911,2211 Q1907,2308 1858,2391 Q1810,2473 1728,2523 Q1646,2573 1540,2573 Q1435,2573 1353,2523 Q1271,2472 1222,2390 Q1174,2308 1170,2211 L748,2211 Q677,2211 637,2178 Q597,2145 597,2090 Z M791,2060 L2289,2060 L2289,2048 Q2280,2034 2259,2011 Q2239,1987 2212,1959 Q2186,1931 2159,1902 Q2132,1872 2112,1833 Q2092,1793 2078,1743 Q2065,1693 2056,1632 Q2048,1571 2045,1498 Q2041,1280 1999,1152 Q1958,1024 1889,962 Q1821,899 1735,875 Q1717,871 1706,861 Q1696,850 1696,831 Q1693,753 1651,704 Q1610,654 1540,654 Q1471,654 1429,704 Q1388,753 1385,831 Q1384,850 1374,861 Q1364,871 1345,875 Q1259,899 1190,962 Q1122,1024 1081,1152 Q1040,1280 1036,1498 Q1032,1571 1024,1632 Q1016,1693 1002,1743 Q988,1793 968,1833 Q948,1872 921,1902 Q895,1931 868,1959 Q842,1987 821,2011 Q800,2034 791,2048 L791,2060 Z M1326,2211 Q1331,2313 1390,2373 Q1450,2432 1540,2432 Q1631,2432 1690,2373 Q1749,2313 1755,2211 L1326,2211 Z"], "trash": ["M1244,2332 Q1216,2332 1199,2316 Q1182,2300 1181,2273 L1151,1204 Q1150,1178 1168,1161 Q1185,1145 1213,1145 Q1240,1145 1258,1161 Q1275,1177 1275,1203 L1306,2273 Q1306,2299 1289,2315 Q1272,2332 1244,2332 Z M1540,2332 Q1512,2332 1494,2315 Q1476,2299 1476,2273 L1476,1204 Q1476,1178 1494,1161 Q1512,1145 1540,1145 Q1569,1145 1587,1161 Q1605,1178 1605,1204 L1605,2273 Q1605,2299 1587,2315 Q1569,2332 1540,2332 Z M1837,2332 Q1808,2332 1791,2315 Q1774,2299 1775,2273 L1805,1204 Q1806,1177 1823,1161 Q1840,1145 1867,1145 Q1896,1145 1913,1161 Q1930,1178 1929,1204 L1899,2273 Q1898,2300 1881,2316 Q1864,2332 1837,2332 Z M1101,884 L1101,660 Q1101,552 1168,489 Q1234,427 1349,427 L1729,427 Q1844,427 1911,489 Q1977,552 1977,660 L1977,884 L1818,884 L1818,670 Q1818,628 1791,602 Q1763,576 1718,576 L1360,576 Q1315,576 1288,602 Q1260,628 1260,670 L1260,884 L1101,884 Z M647,964 Q617,964 595,941 Q572,919 572,888 Q572,858 595,835 Q617,813 647,813 L2434,813 Q2464,813 2486,835 Q2508,857 2508,888 Q2508,919 2487,941 Q2465,964 2434,964 L647,964 Z M1082,2654 Q974,2654 908,2590 Q841,2527 836,2419 L765,945 L922,945 L993,2401 Q995,2445 1024,2474 Q1053,2503 1096,2503 L1983,2503 Q2027,2503 2056,2474 Q2085,2446 2087,2401 L2154,945 L2315,945 L2245,2418 Q2240,2526 2173,2590 Q2106,2654 1999,2654 L1082,2654 Z"], "link": ["M1553,1128 Q1649,1145 1713,1178 Q1777,1210 1824,1258 Q1946,1379 1986,1525 Q2026,1670 1985,1815 Q1945,1960 1825,2080 L1483,2423 Q1364,2542 1219,2583 Q1074,2623 928,2583 Q783,2543 661,2421 Q540,2300 500,2155 Q460,2009 500,1864 Q541,1719 660,1599 L954,1306 Q946,1355 951,1409 Q957,1462 978,1509 L782,1705 Q695,1792 666,1897 Q637,2002 666,2108 Q695,2213 782,2301 Q869,2388 974,2417 Q1080,2445 1185,2416 Q1290,2387 1377,2300 L1704,1974 Q1791,1887 1819,1782 Q1848,1677 1819,1572 Q1790,1466 1703,1378 Q1654,1329 1586,1300 Q1519,1271 1420,1263 L1553,1128 Z M1528,1952 Q1432,1935 1368,1903 Q1304,1870 1257,1822 Q1135,1701 1095,1556 Q1055,1410 1095,1265 Q1136,1120 1256,1000 L1597,658 Q1717,538 1862,498 Q2007,457 2152,497 Q2298,537 2420,659 Q2541,780 2581,926 Q2621,1071 2580,1216 Q2540,1361 2421,1481 L2127,1774 Q2135,1725 2129,1672 Q2124,1619 2103,1571 L2299,1375 Q2386,1288 2415,1183 Q2444,1078 2415,973 Q2386,867 2299,780 Q2211,692 2106,664 Q2001,635 1896,664 Q1791,693 1703,780 L1377,1106 Q1290,1193 1261,1298 Q1232,1403 1261,1509 Q1290,1614 1378,1702 Q1427,1751 1494,1780 Q1562,1809 1661,1817 L1528,1952 Z"], "arrowClockwise": ["M1540,2614 Q1357,2614 1197,2546 Q1037,2477 916,2356 Q794,2234 726,2074 Q657,1914 657,1731 Q657,1548 726,1388 Q794,1228 916,1107 Q1037,985 1197,917 Q1357,848 1540,848 Q1620,848 1696,862 Q1772,876 1841,902 Q1862,910 1884,927 Q1906,944 1905,982 Q1905,1013 1888,1033 Q1870,1052 1844,1058 Q1818,1063 1793,1053 Q1733,1031 1670,1020 Q1607,1008 1540,1008 Q1391,1008 1260,1064 Q1129,1120 1030,1220 Q930,1319 874,1450 Q818,1581 818,1730 Q818,1880 874,2011 Q930,2142 1030,2241 Q1129,2340 1260,2396 Q1391,2452 1540,2452 Q1690,2452 1821,2396 Q1952,2340 2051,2241 Q2150,2142 2206,2011 Q2262,1880 2262,1730 Q2262,1697 2286,1674 Q2310,1650 2343,1650 Q2376,1650 2400,1674 Q2423,1697 2423,1730 Q2423,1914 2355,2074 Q2286,2234 2165,2356 Q2043,2477 1883,2546 Q1723,2614 1540,2614 Z M1811,968 L1447,606 Q1435,594 1430,579 Q1425,564 1425,548 Q1425,514 1448,490 Q1470,466 1503,466 Q1537,466 1562,491 L1973,909 Q1999,934 1999,969 Q1999,986 1993,1001 Q1987,1016 1973,1029 L1561,1443 Q1537,1466 1503,1466 Q1470,1466 1448,1443 Q1425,1420 1425,1385 Q1425,1370 1430,1355 Q1435,1340 1448,1329 L1811,968 Z"], "xmark": ["M2180,774 Q2198,756 2221,750 Q2243,745 2266,750 Q2289,756 2307,774 Q2324,791 2330,814 Q2336,837 2330,860 Q2324,883 2307,900 L900,2307 Q883,2324 860,2330 Q837,2336 814,2330 Q791,2324 773,2307 Q755,2290 750,2267 Q744,2244 750,2221 Q756,2198 773,2181 L2180,774 Z M2307,2181 Q2324,2198 2330,2221 Q2335,2244 2330,2267 Q2324,2290 2307,2307 Q2290,2325 2267,2330 Q2243,2336 2220,2330 Q2197,2324 2180,2307 L773,900 Q756,883 751,860 Q745,837 751,814 Q756,791 773,774 Q790,756 813,750 Q836,745 860,750 Q883,756 900,774 L2307,2181 Z"], "checkmark": ["M1331,2395 Q1272,2395 1227,2337 L708,1676 Q693,1658 686,1639 Q679,1621 679,1603 Q679,1562 706,1535 Q733,1509 775,1509 Q825,1509 861,1558 L1327,2168 L2225,737 Q2243,709 2262,697 Q2281,686 2311,686 Q2352,686 2377,711 Q2402,736 2402,777 Q2402,795 2396,812 Q2390,830 2377,851 L1432,2339 Q1395,2395 1331,2395 Z"], "pencil": ["M1018,2240 L787,2329 Q769,2336 754,2320 Q740,2305 747,2287 L842,2064 L1934,974 L2109,1150 L1018,2240 Z M2197,1064 L2020,888 L2121,788 Q2159,751 2198,748 Q2238,745 2272,779 L2306,813 Q2341,848 2339,887 Q2337,926 2298,965 L2197,1064 Z"], "ellipsis": ["M797,1730 Q744,1730 701,1704 Q658,1679 633,1636 Q607,1593 607,1541 Q607,1488 633,1445 Q658,1402 701,1376 Q744,1351 797,1351 Q849,1351 892,1376 Q935,1402 961,1445 Q986,1488 986,1541 Q986,1593 961,1636 Q935,1679 892,1704 Q849,1730 797,1730 Z M1540,1730 Q1487,1730 1444,1704 Q1401,1679 1376,1636 Q1350,1593 1350,1541 Q1350,1488 1376,1445 Q1401,1402 1444,1376 Q1487,1351 1540,1351 Q1592,1351 1635,1376 Q1678,1402 1704,1445 Q1729,1488 1729,1541 Q1729,1593 1704,1636 Q1678,1679 1635,1704 Q1592,1730 1540,1730 Z M2283,1730 Q2230,1730 2187,1704 Q2144,1679 2119,1636 Q2093,1593 2093,1541 Q2093,1488 2119,1445 Q2144,1402 2187,1376 Q2230,1351 2283,1351 Q2335,1351 2378,1376 Q2421,1402 2447,1445 Q2473,1488 2473,1541 Q2473,1593 2447,1636 Q2421,1679 2378,1704 Q2335,1730 2283,1730 Z"], "paperplaneFill": ["M1745,2588 Q1675,2588 1644,2538 Q1613,2488 1591,2413 L1432,1885 Q1418,1835 1422,1804 Q1426,1774 1455,1743 L2476,642 Q2485,633 2485,622 Q2485,611 2477,604 Q2469,597 2458,596 Q2448,596 2439,605 L1342,1630 Q1309,1660 1278,1663 Q1247,1667 1199,1652 L659,1488 Q587,1466 540,1435 Q493,1405 493,1336 Q493,1282 536,1243 Q579,1204 642,1180 L2362,521 Q2397,508 2427,500 Q2458,493 2483,493 Q2532,493 2560,521 Q2588,549 2588,598 Q2588,624 2580,654 Q2573,684 2560,719 L1905,2430 Q1877,2502 1838,2545 Q1799,2588 1745,2588 Z"], "globe": ["M1540,2504 Q1436,2504 1345,2432 Q1253,2360 1184,2230 Q1114,2100 1075,1925 Q1035,1749 1035,1542 Q1035,1335 1075,1159 Q1114,982 1183,852 Q1252,721 1344,649 Q1435,577 1540,577 Q1645,577 1737,649 Q1828,721 1898,852 Q1967,982 2006,1159 Q2045,1335 2045,1542 Q2045,1749 2006,1925 Q1966,2100 1897,2230 Q1827,2360 1736,2432 Q1644,2504 1540,2504 Z M1540,2382 Q1613,2382 1680,2315 Q1747,2247 1799,2130 Q1851,2012 1881,1861 Q1911,1710 1911,1542 Q1911,1372 1881,1220 Q1851,1067 1799,950 Q1747,833 1680,766 Q1613,698 1540,698 Q1467,698 1400,766 Q1333,833 1281,950 Q1229,1067 1199,1220 Q1169,1372 1169,1542 Q1169,1710 1199,1861 Q1229,2012 1281,2130 Q1333,2247 1400,2315 Q1467,2382 1540,2382 Z M1540,2531 Q1513,2531 1494,2512 Q1475,2492 1475,2465 L1475,624 Q1475,597 1494,578 Q1513,558 1540,558 Q1567,558 1587,578 Q1606,597 1606,624 L1606,2465 Q1606,2492 1587,2512 Q1567,2531 1540,2531 Z M918,2210 Q896,2227 871,2229 Q845,2230 825,2211 Q806,2192 806,2166 Q805,2139 826,2120 Q893,2059 1002,2013 Q1111,1967 1249,1942 Q1386,1916 1540,1916 Q1694,1916 1832,1942 Q1970,1967 2079,2013 Q2187,2059 2254,2120 Q2275,2139 2275,2166 Q2274,2192 2255,2211 Q2235,2230 2210,2229 Q2184,2227 2162,2210 Q2095,2157 2002,2121 Q1909,2084 1793,2066 Q1676,2047 1540,2047 Q1404,2047 1288,2066 Q1171,2084 1078,2121 Q985,2157 918,2210 Z M640,1605 Q613,1605 594,1586 Q574,1567 574,1540 Q574,1513 594,1494 Q613,1474 640,1474 L2460,1474 Q2487,1474 2507,1494 Q2526,1513 2526,1540 Q2526,1567 2507,1586 Q2487,1605 2460,1605 L640,1605 Z M1540,1169 Q1386,1169 1249,1143 Q1111,1117 1002,1071 Q893,1025 826,965 Q805,946 806,920 Q806,893 825,874 Q845,855 871,856 Q896,857 918,875 Q985,928 1078,965 Q1171,1001 1288,1020 Q1404,1038 1540,1038 Q1676,1038 1793,1020 Q1909,1001 2002,965 Q2095,928 2162,875 Q2184,857 2210,856 Q2235,855 2255,874 Q2274,893 2275,920 Q2275,946 2254,965 Q2187,1025 2079,1071 Q1970,1117 1832,1143 Q1694,1169 1540,1169 Z M1540,2560 Q1329,2560 1144,2481 Q959,2401 819,2261 Q679,2121 600,1936 Q520,1751 520,1540 Q520,1329 600,1144 Q679,959 819,819 Q959,678 1144,599 Q1329,520 1540,520 Q1751,520 1936,599 Q2121,678 2261,819 Q2401,959 2481,1144 Q2560,1329 2560,1540 Q2560,1751 2481,1936 Q2401,2121 2261,2261 Q2121,2401 1936,2481 Q1751,2560 1540,2560 Z M1540,2424 Q1723,2424 1883,2355 Q2043,2286 2165,2165 Q2287,2043 2356,1883 Q2424,1723 2424,1540 Q2424,1357 2356,1197 Q2287,1036 2165,915 Q2043,793 1883,725 Q1723,656 1540,656 Q1357,656 1197,725 Q1037,793 915,915 Q793,1036 725,1197 Q656,1357 656,1540 Q656,1723 725,1883 Q793,2043 915,2165 Q1037,2286 1197,2355 Q1357,2424 1540,2424 Z"], "lock": ["M1083,2521 Q973,2521 915,2461 Q858,2402 858,2283 L858,1594 Q858,1476 915,1416 Q973,1357 1083,1357 L1998,1357 Q2108,1357 2165,1416 Q2223,1476 2223,1594 L2223,2283 Q2223,2402 2165,2461 Q2108,2521 1998,2521 L1083,2521 Z M1088,2370 L1993,2370 Q2026,2370 2043,2350 Q2061,2331 2061,2294 L2061,1583 Q2061,1546 2043,1527 Q2026,1508 1993,1508 L1088,1508 Q1056,1508 1038,1527 Q1020,1546 1020,1583 L1020,2294 Q1020,2331 1038,2350 Q1056,2370 1088,2370 Z M1033,1434 L1033,1118 Q1033,930 1105,806 Q1178,682 1294,621 Q1410,560 1540,560 Q1671,560 1787,621 Q1903,682 1975,806 Q2048,930 2048,1118 L2048,1434 L1890,1434 L1890,1097 Q1890,971 1841,885 Q1793,799 1713,755 Q1634,711 1540,711 Q1447,711 1367,755 Q1288,799 1240,885 Q1192,971 1192,1097 L1192,1434 L1033,1434 Z"], "flag": ["M728,2521 Q697,2521 675,2499 Q652,2476 652,2446 L652,784 Q652,716 684,675 Q715,633 766,610 Q804,593 841,582 Q878,570 929,565 Q979,559 1057,559 Q1196,559 1314,586 Q1431,613 1541,649 Q1651,685 1765,713 Q1879,740 2011,740 Q2140,740 2214,719 Q2287,698 2324,698 Q2368,698 2398,720 Q2428,742 2428,783 L2428,1798 Q2428,1867 2397,1909 Q2366,1950 2314,1973 Q2276,1990 2239,2002 Q2202,2013 2152,2019 Q2102,2024 2024,2024 Q1892,2024 1778,1997 Q1664,1969 1554,1934 Q1444,1898 1327,1871 Q1209,1843 1070,1843 Q960,1843 892,1863 Q823,1882 804,1890 L804,2446 Q804,2477 782,2499 Q760,2521 728,2521 Z M2024,1873 Q2141,1873 2204,1846 Q2267,1819 2277,1794 L2277,859 Q2227,873 2160,882 Q2093,891 2011,891 Q1874,891 1757,864 Q1639,836 1529,801 Q1418,765 1304,738 Q1189,710 1057,710 Q940,710 877,737 Q814,764 804,789 L804,1728 Q846,1711 917,1702 Q988,1692 1070,1692 Q1214,1692 1335,1720 Q1456,1747 1567,1783 Q1677,1818 1788,1846 Q1899,1873 2024,1873 Z"], "sparkles": ["M2711,1630 L2257,1847 L2502,2366 Q2520,2402 2520,2433 Q2520,2470 2496,2493 Q2472,2517 2437,2517 Q2422,2517 2406,2512 Q2390,2507 2372,2497 L1793,2154 L1633,2646 Q1619,2687 1595,2707 Q1570,2728 1540,2728 Q1511,2728 1486,2707 Q1461,2687 1447,2646 L1288,2154 L708,2497 Q691,2507 675,2512 Q658,2518 643,2518 Q607,2518 584,2493 Q561,2469 561,2432 Q561,2400 578,2366 L823,1847 L369,1630 Q326,1609 305,1580 Q283,1552 283,1523 Q283,1493 305,1466 Q327,1439 369,1425 L842,1262 L640,847 Q625,818 625,785 Q625,743 653,715 Q681,688 723,688 Q737,688 753,691 Q769,694 784,702 L1214,912 L1437,433 Q1456,393 1483,373 Q1510,353 1540,353 Q1570,353 1598,373 Q1625,393 1643,433 L1867,912 L2296,702 Q2312,694 2328,691 Q2343,688 2357,688 Q2399,688 2427,715 Q2455,743 2455,785 Q2455,818 2441,847 L2238,1262 L2711,1425 Q2754,1440 2776,1466 Q2797,1492 2797,1522 Q2797,1552 2776,1580 Q2754,1609 2711,1630 Z"], "musicNote": ["M2150,994 Q2150,1019 2135,1036 Q2120,1054 2095,1060 L1638,1160 Q1602,1168 1592,1181 Q1581,1195 1581,1234 L1581,2149 Q1581,2258 1545,2334 Q1509,2411 1453,2458 Q1396,2505 1333,2526 Q1269,2548 1214,2548 Q1089,2548 1010,2475 Q930,2403 930,2288 Q930,2175 1002,2100 Q1074,2025 1224,1993 L1383,1960 Q1453,1946 1445,1870 L1443,758 Q1443,675 1542,653 L2056,541 Q2094,533 2122,555 Q2150,578 2150,618 L2150,994 Z"], "folder": ["M719,2455 Q562,2455 483,2378 Q405,2300 405,2145 L405,926 Q405,775 477,700 Q549,625 681,625 L966,625 Q1015,625 1051,632 Q1088,639 1118,655 Q1149,671 1182,699 L1243,749 Q1281,781 1316,795 Q1351,808 1402,808 L2362,808 Q2518,808 2597,886 Q2676,964 2676,1118 L2676,2145 Q2676,2300 2601,2378 Q2526,2455 2392,2455 L719,2455 Z M721,2294 L2359,2294 Q2433,2294 2474,2255 Q2515,2215 2515,2138 L2515,1127 Q2515,1049 2474,1009 Q2433,969 2359,969 L1360,969 Q1311,969 1274,962 Q1237,955 1206,939 Q1175,923 1143,896 L1082,845 Q1044,813 1009,799 Q975,785 925,785 L714,785 Q642,785 604,823 Q566,861 566,935 L566,2137 Q566,2215 606,2255 Q646,2294 721,2294 Z M690,1277 L690,1216 Q690,1168 714,1145 Q739,1121 789,1121 L2291,1121 Q2341,1121 2365,1145 Q2390,1168 2390,1216 L2390,1277 L690,1277 Z"], "line3HorizontalDecrease": ["M1025,2136 Q991,2136 968,2113 Q945,2090 945,2056 Q945,2022 968,1998 Q991,1975 1025,1975 L2061,1975 Q2095,1975 2118,1998 Q2142,2022 2142,2056 Q2142,2090 2118,2113 Q2095,2136 2061,2136 L1025,2136 Z M820,1621 Q786,1621 762,1598 Q739,1575 739,1541 Q739,1507 762,1483 Q786,1460 820,1460 L2267,1460 Q2300,1460 2323,1483 Q2347,1507 2347,1541 Q2347,1575 2323,1598 Q2300,1621 2267,1621 L820,1621 Z M609,1106 Q576,1106 552,1083 Q529,1060 529,1026 Q529,992 552,968 Q576,945 609,945 L2472,945 Q2506,945 2529,968 Q2552,992 2552,1026 Q2552,1060 2529,1083 Q2506,1106 2472,1106 L609,1106 Z"], "listBullet": ["M632,1035 Q591,1035 562,1006 Q533,976 533,936 Q533,894 562,865 Q591,836 632,836 L803,836 Q844,836 873,865 Q903,894 903,936 Q903,976 873,1006 Q844,1035 803,1035 L632,1035 Z M1201,1016 Q1167,1016 1143,993 Q1120,970 1120,936 Q1120,902 1143,879 Q1167,855 1201,855 L2466,855 Q2500,855 2524,879 Q2548,902 2548,936 Q2548,970 2524,993 Q2500,1016 2466,1016 L1201,1016 Z M632,1640 Q591,1640 562,1611 Q533,1581 533,1540 Q533,1499 562,1470 Q591,1441 632,1441 L803,1441 Q844,1441 873,1470 Q903,1499 903,1540 Q903,1581 873,1611 Q844,1640 803,1640 L632,1640 Z M1201,1621 Q1167,1621 1143,1598 Q1120,1574 1120,1540 Q1120,1506 1143,1483 Q1167,1460 1201,1460 L2466,1460 Q2500,1460 2524,1483 Q2548,1506 2548,1540 Q2548,1574 2524,1598 Q2500,1621 2466,1621 L1201,1621 Z M632,2244 Q591,2244 562,2215 Q533,2186 533,2145 Q533,2103 562,2074 Q591,2045 632,2045 L803,2045 Q844,2045 873,2074 Q903,2103 903,2145 Q903,2186 873,2215 Q844,2244 803,2244 L632,2244 Z M1201,2225 Q1167,2225 1143,2202 Q1120,2179 1120,2145 Q1120,2111 1143,2088 Q1167,2064 1201,2064 L2466,2064 Q2500,2064 2524,2088 Q2548,2111 2548,2145 Q2548,2179 2524,2202 Q2500,2225 2466,2225 L1201,2225 Z"], "chartBar": ["M506,2482 Q389,2482 329,2426 Q270,2370 270,2259 L270,1406 Q270,1295 329,1238 Q389,1182 506,1182 L775,1182 Q892,1182 952,1238 Q1012,1295 1012,1406 L1012,2259 Q1012,2370 952,2426 Q892,2482 775,2482 L506,2482 Z M532,2331 L749,2331 Q807,2331 830,2308 Q853,2286 853,2230 L853,1435 Q853,1378 830,1355 Q807,1333 749,1333 L532,1333 Q475,1333 452,1355 Q429,1378 429,1435 L429,2230 Q429,2286 452,2308 Q475,2331 532,2331 Z M1405,2482 Q1288,2482 1228,2426 Q1169,2370 1169,2259 L1169,1115 Q1169,1004 1228,947 Q1288,891 1405,891 L1675,891 Q1792,891 1851,947 Q1911,1004 1911,1115 L1911,2259 Q1911,2370 1851,2426 Q1792,2482 1675,2482 L1405,2482 Z M1432,2331 L1649,2331 Q1706,2331 1729,2308 Q1752,2286 1752,2230 L1752,1144 Q1752,1088 1729,1065 Q1706,1042 1649,1042 L1432,1042 Q1374,1042 1351,1065 Q1328,1088 1328,1144 L1328,2230 Q1328,2286 1351,2308 Q1374,2331 1432,2331 Z M2304,2482 Q2188,2482 2128,2426 Q2069,2370 2069,2259 L2069,823 Q2069,712 2128,655 Q2188,599 2304,599 L2574,599 Q2691,599 2751,655 Q2811,712 2811,823 L2811,2259 Q2811,2370 2751,2426 Q2691,2482 2574,2482 L2304,2482 Z M2331,2331 L2548,2331 Q2606,2331 2629,2308 Q2652,2286 2652,2230 L2652,852 Q2652,795 2629,772 Q2606,750 2548,750 L2331,750 Q2274,750 2251,772 Q2228,795 2228,852 L2228,2230 Q2228,2286 2251,2308 Q2274,2331 2331,2331 Z"], "eye": ["M1541,2397 Q1341,2397 1162,2349 Q984,2300 831,2221 Q679,2141 558,2045 Q437,1949 351,1853 Q265,1756 219,1674 Q174,1591 174,1540 Q174,1489 219,1407 Q265,1324 351,1228 Q437,1131 558,1035 Q680,939 832,860 Q985,780 1163,732 Q1342,683 1541,683 Q1742,683 1921,732 Q2101,780 2253,860 Q2406,939 2526,1035 Q2647,1131 2732,1228 Q2817,1324 2862,1407 Q2907,1489 2907,1540 Q2907,1591 2862,1674 Q2817,1756 2732,1853 Q2647,1949 2526,2045 Q2406,2141 2254,2221 Q2102,2300 1922,2349 Q1743,2397 1541,2397 Z M1541,2239 Q1705,2239 1856,2198 Q2008,2157 2141,2090 Q2274,2022 2382,1942 Q2491,1862 2569,1784 Q2647,1705 2689,1640 Q2732,1575 2732,1540 Q2732,1510 2689,1448 Q2647,1386 2569,1307 Q2491,1227 2382,1146 Q2274,1065 2141,996 Q2008,926 1856,884 Q1705,841 1541,841 Q1376,841 1224,884 Q1072,926 939,996 Q806,1065 698,1146 Q590,1227 511,1307 Q433,1386 391,1448 Q349,1510 349,1540 Q349,1575 391,1640 Q433,1705 511,1784 Q590,1862 698,1942 Q806,2022 939,2090 Q1072,2157 1224,2198 Q1376,2239 1541,2239 Z M1541,2099 Q1425,2099 1323,2056 Q1221,2012 1144,1935 Q1067,1858 1023,1756 Q979,1654 979,1538 Q979,1422 1023,1320 Q1067,1218 1144,1141 Q1221,1064 1323,1021 Q1425,977 1541,977 Q1657,977 1758,1021 Q1860,1064 1937,1141 Q2015,1218 2058,1320 Q2102,1422 2102,1538 Q2102,1654 2058,1756 Q2015,1858 1937,1935 Q1860,2012 1758,2056 Q1657,2099 1541,2099 Z M1541,1725 Q1618,1725 1672,1671 Q1727,1616 1727,1539 Q1727,1462 1672,1408 Q1618,1353 1541,1353 Q1464,1353 1409,1408 Q1355,1462 1355,1539 Q1355,1616 1409,1671 Q1464,1725 1541,1725 Z"], "gift": ["M1015,2588 Q873,2588 797,2515 Q722,2442 722,2300 L722,1686 L715,1686 Q649,1672 614,1621 Q579,1570 579,1494 L579,1231 Q579,1140 630,1086 Q681,1032 769,1032 L971,1032 Q931,993 908,940 Q886,886 886,824 Q886,727 932,652 Q979,577 1057,535 Q1136,492 1233,492 Q1339,492 1420,547 Q1502,602 1540,703 Q1578,602 1660,547 Q1742,492 1847,492 Q1944,492 2022,535 Q2101,577 2147,652 Q2194,727 2194,824 Q2194,886 2172,940 Q2150,993 2110,1032 L2312,1032 Q2404,1032 2453,1086 Q2502,1140 2502,1231 L2502,1494 Q2502,1570 2466,1621 Q2431,1672 2365,1686 L2358,1686 L2358,2300 Q2358,2442 2282,2515 Q2207,2588 2066,2588 L1015,2588 Z M1451,2438 L1451,1693 L883,1693 L883,2308 Q883,2370 917,2404 Q951,2438 1013,2438 L1451,2438 Z M1629,2438 L2067,2438 Q2130,2438 2163,2404 Q2197,2370 2197,2308 L2197,1693 L1629,1693 L1629,2438 Z M1451,1542 L1451,1183 L810,1183 Q772,1183 756,1199 Q740,1215 740,1253 L740,1471 Q740,1509 756,1526 Q772,1542 810,1542 L1451,1542 Z M1629,1542 L2272,1542 Q2309,1542 2325,1526 Q2341,1509 2341,1471 L2341,1253 Q2341,1215 2325,1199 Q2309,1183 2272,1183 L1629,1183 L1629,1542 Z M1458,1032 L1458,897 Q1458,786 1395,723 Q1333,659 1243,659 Q1161,659 1107,705 Q1053,750 1053,833 Q1053,916 1118,974 Q1184,1032 1302,1032 L1458,1032 Z M1622,1032 L1778,1032 Q1896,1032 1961,974 Q2027,916 2027,833 Q2027,750 1973,705 Q1920,659 1837,659 Q1748,659 1685,723 Q1622,786 1622,897 L1622,1032 Z"], "tag": ["M1603,2549 Q1496,2656 1386,2657 Q1276,2657 1166,2548 L533,1916 Q423,1806 424,1696 Q425,1586 532,1479 L1510,503 Q1547,466 1578,449 Q1609,432 1644,428 Q1680,423 1732,423 L2113,423 Q2166,423 2199,433 Q2233,442 2261,465 Q2289,487 2327,524 L2557,754 Q2595,792 2617,821 Q2639,849 2648,883 Q2658,916 2658,969 L2658,1349 Q2658,1402 2654,1438 Q2650,1473 2633,1504 Q2616,1534 2578,1572 L1603,2549 Z M1495,2428 L2465,1458 Q2480,1443 2488,1426 Q2497,1409 2497,1384 L2497,962 Q2497,921 2465,889 L2193,617 Q2160,584 2119,584 L1698,584 Q1673,584 1655,593 Q1638,602 1623,617 L652,1586 Q599,1639 598,1696 Q598,1752 653,1807 L1274,2427 Q1385,2539 1495,2428 Z M1996,1223 Q1937,1223 1898,1183 Q1859,1143 1859,1086 Q1859,1028 1898,989 Q1937,949 1996,949 Q2055,949 2094,989 Q2133,1028 2133,1086 Q2133,1143 2094,1183 Q2055,1223 1996,1223 Z"], "speakerWave": ["M1276,2423 Q1241,2423 1210,2408 Q1179,2393 1145,2360 L719,1956 Q709,1947 694,1947 L407,1947 Q306,1947 252,1892 Q198,1837 198,1728 L198,1356 Q198,1248 252,1193 Q306,1137 407,1137 L694,1137 Q709,1137 719,1128 L1145,728 Q1183,691 1211,675 Q1239,659 1274,659 Q1325,659 1357,694 Q1389,728 1389,777 L1389,2311 Q1389,2359 1358,2391 Q1326,2423 1276,2423 Z M1745,1966 Q1715,1945 1711,1912 Q1707,1879 1730,1847 Q1773,1786 1797,1707 Q1821,1627 1821,1540 Q1821,1453 1798,1373 Q1774,1293 1730,1233 Q1706,1202 1711,1169 Q1715,1135 1745,1114 Q1771,1096 1802,1102 Q1833,1108 1853,1137 Q1911,1213 1944,1319 Q1976,1425 1976,1540 Q1976,1655 1944,1761 Q1911,1867 1853,1943 Q1833,1972 1802,1978 Q1771,1983 1745,1966 Z M2117,2227 Q2090,2208 2086,2177 Q2082,2145 2103,2114 Q2184,1997 2230,1849 Q2275,1700 2275,1540 Q2275,1380 2230,1231 Q2185,1082 2103,966 Q2081,935 2086,904 Q2090,872 2117,853 Q2145,834 2176,840 Q2207,846 2227,875 Q2324,1005 2377,1180 Q2430,1355 2430,1540 Q2430,1725 2377,1899 Q2323,2073 2227,2205 Q2207,2234 2176,2240 Q2145,2245 2117,2227 Z M2492,2492 Q2464,2473 2460,2441 Q2456,2408 2477,2378 Q2554,2264 2611,2131 Q2667,1997 2698,1849 Q2729,1700 2729,1540 Q2729,1379 2698,1231 Q2667,1082 2611,950 Q2554,817 2477,702 Q2456,671 2460,639 Q2464,607 2492,588 Q2518,569 2550,576 Q2582,582 2602,613 Q2688,740 2751,888 Q2814,1035 2848,1199 Q2882,1363 2882,1540 Q2882,1717 2849,1881 Q2815,2045 2753,2193 Q2690,2340 2602,2467 Q2582,2497 2550,2504 Q2518,2511 2492,2492 Z"], "speakerSlash": ["M1010,1882 Q908,1882 857,1830 Q806,1777 806,1669 L806,1286 Q806,1242 815,1208 Q824,1174 842,1150 L962,1270 L962,1682 Q962,1710 975,1723 Q989,1736 1017,1736 L1341,1736 Q1360,1736 1372,1740 Q1384,1744 1399,1758 L1882,2191 L1998,2306 Q1981,2332 1957,2345 Q1933,2358 1904,2358 Q1868,2358 1838,2343 Q1808,2327 1771,2295 L1320,1891 Q1310,1882 1296,1882 L1010,1882 Z M2017,1735 L1861,1579 L1861,811 Q1861,797 1848,797 Q1843,797 1839,799 Q1835,801 1831,805 L1441,1159 L1334,1051 L1771,663 Q1811,628 1838,611 Q1866,594 1902,594 Q1952,594 1984,629 Q2017,663 2017,712 L2017,1735 Z M2343,2463 L629,751 Q607,729 607,697 Q607,664 629,642 Q652,619 684,620 Q716,620 739,642 L2451,2354 Q2474,2377 2474,2409 Q2474,2440 2451,2463 Q2430,2486 2397,2486 Q2365,2486 2343,2463 Z"], "arrowUpLeftAndArrowDownRight": ["M770,1217 L770,1301 Q770,1342 745,1368 Q719,1394 679,1394 Q639,1394 613,1368 Q587,1341 587,1301 L587,747 Q587,671 630,629 Q672,586 748,586 L1303,586 Q1344,586 1371,612 Q1397,638 1397,678 Q1397,718 1370,743 Q1343,768 1303,768 L1220,768 L741,740 L770,1217 Z M800,683 L1147,1011 L1456,1320 Q1469,1333 1476,1351 Q1483,1369 1483,1388 Q1483,1431 1455,1457 Q1427,1482 1384,1482 Q1346,1482 1321,1456 L1013,1146 L684,798 Q660,773 657,746 Q653,719 665,698 Q677,676 699,664 Q720,652 747,656 Q773,659 800,683 Z M2309,1862 L2309,1778 Q2309,1738 2335,1712 Q2361,1685 2400,1685 Q2440,1685 2467,1712 Q2493,1739 2493,1778 L2493,2333 Q2493,2409 2451,2452 Q2408,2494 2331,2494 L1776,2494 Q1736,2494 1709,2468 Q1682,2442 1682,2402 Q1682,2362 1709,2337 Q1736,2311 1776,2311 L1860,2311 L2338,2340 L2309,1862 Z M2280,2396 L1932,2068 L1624,1760 Q1610,1747 1603,1729 Q1596,1711 1596,1691 Q1596,1649 1625,1624 Q1653,1598 1695,1598 Q1734,1598 1759,1624 L2066,1934 L2395,2281 Q2419,2307 2423,2334 Q2426,2360 2415,2382 Q2403,2404 2382,2416 Q2360,2428 2333,2425 Q2306,2421 2280,2396 Z"] };

// runtime/src/player.ts
var SVG_NS = "http://www.w3.org/2000/svg";
function glyph(symbol, cls) {
  const svg = document.createElementNS(SVG_NS, "svg");
  svg.setAttribute("viewBox", `0 0 ${ICON_VIEWPORT} ${ICON_VIEWPORT}`);
  svg.setAttribute("fill", "currentColor");
  svg.setAttribute("aria-hidden", "true");
  svg.setAttribute("class", cls);
  for (const d of ICON_PATHS[symbol] || []) {
    const path2 = document.createElementNS(SVG_NS, "path");
    path2.setAttribute("d", d);
    svg.append(path2);
  }
  return svg;
}
function btn(cls, label) {
  const b = document.createElement("button");
  b.type = "button";
  b.className = cls;
  b.setAttribute("aria-label", label);
  return b;
}
function setGlyph(b, symbol) {
  if (b.dataset.glyph === symbol) return;
  b.dataset.glyph = symbol;
  b.replaceChildren(glyph(symbol, "am-vc-ico"));
}
function clock(t) {
  if (!Number.isFinite(t) || t < 0) t = 0;
  const s = Math.floor(t);
  const h = Math.floor(s / 3600);
  const m = Math.floor(s % 3600 / 60);
  const ss = String(s % 60).padStart(2, "0");
  return h ? `${h}:${String(m).padStart(2, "0")}:${ss}` : `${m}:${ss}`;
}
function duration(v) {
  if (Number.isFinite(v.duration) && v.duration > 0) return v.duration;
  if (v.seekable.length) return v.seekable.end(v.seekable.length - 1);
  return 0;
}
function attachPlayer(wrap, v) {
  if (wrap.querySelector(".am-vc")) return;
  v.controls = false;
  wrap.tabIndex = 0;
  const ui = document.createElement("div");
  ui.className = "am-vc";
  const big = btn("am-vc-big", "Play");
  setGlyph(big, "playFill");
  const bar = document.createElement("div");
  bar.className = "am-vc-bar";
  const play = btn("am-vc-btn", "Play");
  setGlyph(play, "playFill");
  const time = document.createElement("span");
  time.className = "am-vc-time";
  time.textContent = "0:00";
  const track = document.createElement("div");
  track.className = "am-vc-track";
  track.setAttribute("role", "slider");
  track.setAttribute("aria-label", "Seek");
  track.tabIndex = 0;
  const buffered = document.createElement("div");
  buffered.className = "am-vc-buf";
  const fill = document.createElement("div");
  fill.className = "am-vc-fill";
  const knob = document.createElement("div");
  knob.className = "am-vc-knob";
  track.append(buffered, fill, knob);
  const mute = btn("am-vc-btn", "Mute");
  setGlyph(mute, "speakerWave");
  const full = btn("am-vc-btn", "Full screen");
  setGlyph(full, "arrowUpLeftAndArrowDownRight");
  bar.append(play, time, track, mute, full);
  ui.append(big, bar);
  wrap.append(ui);
  const toggle = () => {
    if (v.paused || v.ended) void v.play().catch(() => {
    });
    else v.pause();
  };
  const seekTo = (t) => {
    const d = duration(v);
    if (d) v.currentTime = Math.max(0, Math.min(d, t));
  };
  let raf = 0;
  const paint = () => {
    const d = duration(v);
    const f = d ? v.currentTime / d : 0;
    fill.style.transform = `scaleX(${f})`;
    knob.style.left = `${f * 100}%`;
    if (v.buffered.length && d) buffered.style.transform = `scaleX(${v.buffered.end(v.buffered.length - 1) / d})`;
    time.textContent = d ? `${clock(v.currentTime)} / ${clock(d)}` : clock(v.currentTime);
    track.setAttribute("aria-valuenow", String(Math.round(v.currentTime)));
    track.setAttribute("aria-valuemax", String(Math.round(d)));
  };
  const loop = () => {
    paint();
    raf = v.paused ? 0 : requestAnimationFrame(loop);
  };
  const syncPlay = () => {
    const playing = !v.paused && !v.ended;
    wrap.classList.toggle("am-playing", playing);
    setGlyph(play, playing ? "pauseFill" : "playFill");
    setGlyph(big, playing ? "pauseFill" : "playFill");
    play.setAttribute("aria-label", playing ? "Pause" : "Play");
    big.setAttribute("aria-label", playing ? "Pause" : "Play");
    if (playing && !raf) raf = requestAnimationFrame(loop);
    paint();
    poke();
  };
  const syncMute = () => {
    const off = v.muted || v.volume === 0;
    setGlyph(mute, off ? "speakerSlash" : "speakerWave");
    mute.setAttribute("aria-label", off ? "Unmute" : "Mute");
  };
  v.addEventListener("play", syncPlay);
  v.addEventListener("pause", syncPlay);
  v.addEventListener("ended", syncPlay);
  v.addEventListener("loadedmetadata", paint);
  v.addEventListener("durationchange", paint);
  v.addEventListener("progress", paint);
  v.addEventListener("seeked", paint);
  v.addEventListener("volumechange", syncMute);
  v.addEventListener("waiting", () => wrap.classList.add("am-waiting"));
  v.addEventListener("playing", () => wrap.classList.remove("am-waiting"));
  let idle = 0;
  function poke() {
    wrap.classList.remove("am-idle");
    clearTimeout(idle);
    if (!v.paused) idle = window.setTimeout(() => {
      if (!ui.matches(":hover") || wrap.classList.contains("am-touch")) wrap.classList.add("am-idle");
    }, 2500);
  }
  wrap.addEventListener("pointermove", (e) => {
    wrap.classList.toggle("am-touch", e.pointerType === "touch");
    poke();
  });
  wrap.addEventListener("pointerleave", () => {
    if (!v.paused) wrap.classList.add("am-idle");
  });
  big.addEventListener("click", (e) => {
    e.stopPropagation();
    toggle();
  });
  play.addEventListener("click", (e) => {
    e.stopPropagation();
    toggle();
  });
  mute.addEventListener("click", (e) => {
    e.stopPropagation();
    v.muted = !v.muted;
    if (!v.muted && v.volume === 0) v.volume = 1;
  });
  full.addEventListener("click", (e) => {
    e.stopPropagation();
    if (document.fullscreenElement) void document.exitFullscreen().catch(() => {
    });
    else void wrap.requestFullscreen?.().catch(() => {
    });
  });
  v.addEventListener("click", () => {
    if (wrap.classList.contains("am-touch") && wrap.classList.contains("am-idle")) {
      poke();
      return;
    }
    toggle();
  });
  const fromPointer = (e) => {
    const r = track.getBoundingClientRect();
    return Math.max(0, Math.min(1, (e.clientX - r.left) / (r.width || 1))) * duration(v);
  };
  let resume = false;
  track.addEventListener("pointerdown", (e) => {
    e.stopPropagation();
    track.setPointerCapture(e.pointerId);
    resume = !v.paused;
    v.pause();
    wrap.classList.add("am-scrub");
    seekTo(fromPointer(e));
    paint();
  });
  track.addEventListener("pointermove", (e) => {
    if (!track.hasPointerCapture(e.pointerId)) return;
    seekTo(fromPointer(e));
    paint();
  });
  const end = (e) => {
    if (!track.hasPointerCapture(e.pointerId)) return;
    track.releasePointerCapture(e.pointerId);
    wrap.classList.remove("am-scrub");
    if (resume) void v.play().catch(() => {
    });
  };
  track.addEventListener("pointerup", end);
  track.addEventListener("pointercancel", end);
  track.addEventListener("click", (e) => e.stopPropagation());
  wrap.addEventListener("keydown", (e) => {
    if (e.target !== wrap && e.target !== track) return;
    const k = e.key;
    if (k === " " || k === "k" || k === "K") toggle();
    else if (k === "ArrowLeft") seekTo(v.currentTime - 5);
    else if (k === "ArrowRight") seekTo(v.currentTime + 5);
    else if (k === "m" || k === "M") v.muted = !v.muted;
    else if (k === "f" || k === "F") full.click();
    else return;
    e.preventDefault();
    poke();
  });
  syncPlay();
  syncMute();
}

// runtime/src/motion.ts
var EASE = "cubic-bezier(0.2, 0.8, 0.2, 1)";
var TALL = 420;
function motionAllowed() {
  if (typeof document === "undefined" || typeof Element === "undefined") return false;
  if (typeof Element.prototype.animate !== "function") return false;
  if (document.body && document.body.classList.contains("reduce-motion")) return false;
  try {
    return !matchMedia("(prefers-reduced-motion: reduce)").matches;
  } catch {
    return true;
  }
}
function enter(el2) {
  if (!el2.isConnected || !motionAllowed()) return;
  const h = el2.offsetHeight;
  if (!h) return;
  if (h > TALL) {
    el2.animate(
      [{ opacity: 0, transform: "translateY(14px)" }, { opacity: 1, transform: "none" }],
      { duration: 280, easing: EASE }
    );
    return;
  }
  const prev = el2.style.overflow;
  el2.style.overflow = "hidden";
  const a = el2.animate(
    [
      { height: "0px", opacity: 0, transform: "translateY(-6px) scale(0.98)" },
      { height: `${h}px`, opacity: 1, transform: "none" }
    ],
    { duration: 260, easing: EASE }
  );
  const done = () => {
    el2.style.overflow = prev;
  };
  a.onfinish = done;
  a.oncancel = done;
}
function exit(el2) {
  if (!el2.isConnected || !el2.parentNode || !motionAllowed()) return;
  const h = el2.offsetHeight;
  if (!h) return;
  const ghost = el2.cloneNode(true);
  ghost.removeAttribute("id");
  ghost.querySelectorAll("video").forEach((v) => v.removeAttribute("src"));
  ghost.setAttribute("aria-hidden", "true");
  ghost.style.pointerEvents = "none";
  ghost.style.overflow = "hidden";
  el2.parentNode.insertBefore(ghost, el2);
  const frames = h > TALL ? [{ opacity: 1, transform: "none", height: `${h}px` }, { opacity: 0, transform: "translateY(10px)", height: `${h}px` }] : [
    { height: `${h}px`, opacity: 1, transform: "none" },
    { height: "0px", opacity: 0, transform: "translateY(-4px) scale(0.98)" }
  ];
  const a = ghost.animate(frames, { duration: h > TALL ? 160 : 220, easing: EASE, fill: "forwards" });
  const done = () => ghost.remove();
  a.onfinish = done;
  a.oncancel = done;
}
function pageIn(el2, direction) {
  if (!el2.isConnected || !motionAllowed()) return;
  el2.animate(
    [{ opacity: 0, transform: `translateX(${direction * 18}px)` }, { opacity: 1, transform: "none" }],
    { duration: 240, easing: EASE }
  );
}

// runtime/src/renderer.ts
var motionLive = false;
var BULK = 6;
var musicHooks = {};
var Renderer = class {
  constructor(mount, cb) {
    this.nodes = /* @__PURE__ */ new Map();
    /**
     * Apply a batch atomically.
     *
     * Ops are validated up front, before anything is mutated, so a batch containing
     * one bad op leaves the tree exactly as it was rather than half-applied — the
     * guest's model and the host's must not diverge (protocol.ts).
     */
    this.bulkIn = /* @__PURE__ */ new Set();
    this.bulkOut = /* @__PURE__ */ new Set();
    this.cb = cb;
    musicHooks = { musicClock: cb.musicClock, musicSeek: cb.musicSeek };
    this.rootEl = mount;
    mount.classList.add("am-root");
    this.nodes.set(ROOT_NODE, {
      id: ROOT_NODE,
      tag: "__root__",
      el: mount,
      content: mount,
      props: {},
      listeners: /* @__PURE__ */ new Map(),
      children: [],
      parent: null
    });
  }
  apply(ops2) {
    this.validate(ops2);
    const ins = /* @__PURE__ */ new Map();
    const outs = /* @__PURE__ */ new Map();
    for (const op of ops2) {
      if (op.op === "insert") ins.set(op.parent, (ins.get(op.parent) || 0) + 1);
      if (op.op === "remove" || op.op === "detach") {
        const parent = this.nodes.get(op.id)?.parent;
        if (parent != null) outs.set(parent, (outs.get(parent) || 0) + 1);
      }
    }
    this.bulkIn = new Set([...ins].filter(([, n]) => n > BULK).map(([id]) => id));
    this.bulkOut = new Set([...outs].filter(([, n]) => n > BULK).map(([id]) => id));
    for (const op of ops2) this.exec(op);
    if (!motionLive && typeof requestAnimationFrame === "function") {
      requestAnimationFrame(() => requestAnimationFrame(() => {
        motionLive = true;
      }));
    }
  }
  /** Fold a node away before it leaves the tree, unless it is part of a bulk change. */
  animateOut(id) {
    const node = this.nodes.get(id);
    if (!motionLive || !node || node.parent === null || this.bulkOut.has(node.parent)) return;
    if (node.el.offsetHeight > 420) return;
    exit(node.el);
  }
  /**
   * Validate the whole batch against the tree AS IT WILL BE once the batch is
   * applied — not as it is now.
   *
   * A single batch routinely creates a node and inserts it a few ops later, because
   * the guest coalesces a burst of calls into one message. Checking each op against
   * the *current* tree would reject that as "insert of unknown node", which is
   * exactly the bug this replaced.
   */
  validate(ops2) {
    const tags2 = /* @__PURE__ */ new Map();
    for (const [id, node] of this.nodes) tags2.set(id, node.tag);
    for (const op of ops2) {
      switch (op.op) {
        case "create": {
          if (tags2.has(op.id)) throw new Error(`node ${op.id} already exists`);
          const def = findComponentByTag(op.tag);
          if (!def || def.planned) throw new Error(`unknown component tag "${op.tag}"`);
          tags2.set(op.id, op.tag);
          break;
        }
        case "insert": {
          if (!tags2.has(op.id)) throw new Error(`insert of unknown node ${op.id}`);
          const parentTag = tags2.get(op.parent);
          if (parentTag === void 0) throw new Error(`insert into unknown parent ${op.parent}`);
          if (parentTag !== "__root__" && !findComponentByTag(parentTag)?.container) {
            throw new Error(`${parentTag} cannot contain children`);
          }
          break;
        }
        case "remove":
          tags2.delete(op.id);
          break;
      }
    }
  }
  exec(op) {
    try {
      switch (op.op) {
        case "create":
          this.create(op.id, op.tag);
          break;
        case "prop":
          this.setProp(op.id, op.name, op.value);
          break;
        case "insert":
          this.insert(op.id, op.parent, op.before);
          break;
        case "remove":
          this.animateOut(op.id);
          this.remove(op.id);
          break;
        case "detach": {
          this.animateOut(op.id);
          const node = this.nodes.get(op.id);
          if (node) this.detach(node);
          break;
        }
        case "listen":
          this.listen(op.id, op.event, op.on);
          break;
      }
    } catch (err) {
      this.cb.onError(err, `renderer.${op.op}`);
    }
  }
  // ─── Tree ops ──────────────────────────────────────────────────────────────
  create(id, tag) {
    const built = build(tag);
    const node = {
      id,
      tag,
      el: built.el,
      content: built.content,
      props: {},
      listeners: /* @__PURE__ */ new Map(),
      children: [],
      parent: null
    };
    built.el.dataset.amId = String(id);
    this.nodes.set(id, node);
    for (const [k, v] of Object.entries(built.defaults)) this.setProp(id, k, v);
  }
  setProp(id, name, value) {
    const node = this.nodes.get(id);
    if (!node) return;
    if (!allowedProps(node.tag).includes(name)) return;
    if (value === void 0) delete node.props[name];
    else node.props[name] = value;
    applyProps(node);
  }
  insert(id, parentId, before) {
    const node = this.nodes.get(id);
    const parent = this.nodes.get(parentId);
    if (!node || !parent) return;
    if (node.parent !== null) {
      this.animateOut(id);
      this.detach(node);
    }
    const beforeNode = before !== null ? this.nodes.get(before) : null;
    parent.content.insertBefore(node.el, beforeNode ? beforeNode.el : null);
    const at = beforeNode ? parent.children.indexOf(beforeNode.id) : -1;
    if (at >= 0) parent.children.splice(at, 0, id);
    else parent.children.push(id);
    node.parent = parentId;
    if (motionLive && !this.bulkIn.has(parentId) && parent.content.isConnected && parent.tag !== "footer") {
      enter(node.el);
    }
    if (parent.tag === "footer") applyProps(parent);
  }
  detach(node) {
    const parent = node.parent !== null ? this.nodes.get(node.parent) : null;
    if (parent) {
      const at = parent.children.indexOf(node.id);
      if (at >= 0) parent.children.splice(at, 1);
    }
    node.el.remove();
    node.parent = null;
  }
  remove(id) {
    const node = this.nodes.get(id);
    if (!node || id === ROOT_NODE) return;
    for (const child of [...node.children]) this.remove(child);
    for (const [event, fn] of node.listeners) eventTarget(node).removeEventListener(domEvent(node.tag, event), fn);
    node.listeners.clear();
    const parentId = node.parent;
    this.detach(node);
    this.nodes.delete(id);
    const parent = parentId !== null ? this.nodes.get(parentId) : void 0;
    if (parent?.tag === "footer") applyProps(parent);
  }
  listen(id, event, on) {
    const node = this.nodes.get(id);
    if (!node) return;
    const def = findComponentByTag(node.tag);
    if (!def?.events.some((e) => e.name === event)) return;
    const target = eventTarget(node);
    const existing = node.listeners.get(event);
    if (!on) {
      if (existing) {
        target.removeEventListener(domEvent(node.tag, event), existing);
        node.listeners.delete(event);
      }
      return;
    }
    if (existing) return;
    const fn = (e) => {
      if (node.props.disabled) return;
      const payload = eventPayload(node, event, e);
      if (payload === null) return;
      if (((node.tag === "footer" || node.tag === "chips") && event === "change" || node.tag === "dropdown" && event === "select") && typeof payload.selected === "number") {
        node.props.selected = payload.selected;
        applyProps(node);
      }
      this.cb.onEvent(id, event, payload);
    };
    node.listeners.set(event, fn);
    target.addEventListener(domEvent(node.tag, event), fn);
    if (node.tag === "row" && event === "click") node.el.classList.add("am-pressable");
  }
  destroy() {
    for (const id of [...this.nodes.keys()]) if (id !== ROOT_NODE) this.remove(id);
    this.rootEl.replaceChildren();
  }
};
function el(tag, cls) {
  const node = document.createElement(tag);
  node.className = cls;
  return node;
}
function build(tag) {
  switch (tag) {
    case "text": {
      const node = el("p", "am-text");
      return { el: node, content: node, defaults: { style: "body" } };
    }
    case "button": {
      const node = el("button", "am-button");
      node.type = "button";
      const label = el("span", "am-button-label");
      node.append(label);
      return { el: node, content: node, defaults: { style: "primary" } };
    }
    case "field": {
      const wrap = el("div", "am-field");
      const label = el("label", "am-field-label");
      const input = el("input", "am-field-input");
      input.type = "text";
      label.hidden = true;
      wrap.append(label, input);
      return { el: wrap, content: input, defaults: { type: "text" } };
    }
    case "image": {
      const node = el("img", "am-image");
      node.loading = "lazy";
      node.decoding = "async";
      node.referrerPolicy = "no-referrer";
      return { el: node, content: node, defaults: { shape: "rounded", fit: "cover" } };
    }
    case "dropdown": {
      const wrap = el("div", "am-dropdown");
      const button = el("button", "am-dd-button");
      button.type = "button";
      button.setAttribute("aria-haspopup", "listbox");
      button.setAttribute("aria-expanded", "false");
      const label = el("span", "am-dd-label");
      const chev = el("span", "am-dd-chev");
      chev.innerHTML = '<svg viewBox="0 0 16 16" aria-hidden="true"><path d="M3.204 5h9.592L8 10.481z"/></svg>';
      button.append(label, chev);
      const menu = el("div", "am-dd-menu");
      menu.setAttribute("role", "listbox");
      menu.hidden = true;
      wrap.append(button, menu);
      const close = () => {
        if (menu.hidden) return;
        menu.classList.remove("am-open");
        button.setAttribute("aria-expanded", "false");
        window.setTimeout(() => {
          if (!menu.classList.contains("am-open")) menu.hidden = true;
        }, 140);
      };
      const open = () => {
        if (!menu.hidden) return;
        menu.hidden = false;
        button.setAttribute("aria-expanded", "true");
        requestAnimationFrame(() => menu.classList.add("am-open"));
      };
      button.addEventListener("click", (e) => {
        e.stopPropagation();
        if (menu.hidden) open();
        else close();
      });
      document.addEventListener("click", close);
      wrap.addEventListener("keydown", (e) => {
        if (e.key === "Escape") {
          e.stopPropagation();
          close();
        }
      });
      wrap._amClose = close;
      return { el: wrap, content: wrap, defaults: {} };
    }
    case "chart": {
      const wrap = el("figure", "am-chart");
      const head = el("figcaption", "am-chart-head");
      const title = el("div", "am-chart-title");
      title.hidden = true;
      head.append(title);
      const plot = el("div", "am-chart-plot");
      const svg = document.createElementNS(SVG_NS2, "svg");
      svg.setAttribute("role", "img");
      plot.append(svg);
      const tip = el("div", "am-chart-tip");
      tip.hidden = true;
      plot.append(tip);
      if (typeof ResizeObserver !== "undefined") {
        const ro = new ResizeObserver(() => {
          const last = wrap._amChart;
          if (last) drawChart(wrap, last, true);
        });
        ro.observe(plot);
      }
      const axis = el("div", "am-chart-axis");
      const caption = el("div", "am-chart-caption");
      caption.hidden = true;
      wrap.append(head, plot, axis, caption);
      return { el: wrap, content: wrap, defaults: { type: "line", color: "blue" } };
    }
    case "card": {
      const wrap = el("section", "am-card");
      const title = el("h2", "am-card-title");
      title.hidden = true;
      const body = el("div", "am-card-body");
      wrap.append(title, body);
      return { el: wrap, content: body, defaults: {} };
    }
    case "list": {
      const node = el("div", "am-list");
      return { el: node, content: node, defaults: {} };
    }
    case "row": {
      const node = el("div", "am-row");
      return { el: node, content: node, defaults: { gap: 2, align: "center", justify: "start" } };
    }
    case "column": {
      const node = el("div", "am-column");
      return { el: node, content: node, defaults: { gap: 2, align: "stretch", justify: "start" } };
    }
    case "grid": {
      const node = el("div", "am-grid");
      return { el: node, content: node, defaults: { columns: 3, gap: 3 } };
    }
    case "chips": {
      const node = el("div", "am-chips");
      node.setAttribute("role", "tablist");
      return { el: node, content: node, defaults: { selected: 0 } };
    }
    case "icon": {
      const node = el("span", "am-icon");
      node.setAttribute("aria-hidden", "true");
      return { el: node, content: node, defaults: { size: "medium" } };
    }
    case "avatar": {
      const node = el("span", "am-avatar");
      node.setAttribute("role", "img");
      return { el: node, content: node, defaults: { size: "medium" } };
    }
    case "modal": {
      const wrap = el("div", "am-modal");
      const sheet = el("div", "am-modal-sheet");
      const title = el("h2", "am-modal-title");
      title.hidden = true;
      const body = el("div", "am-modal-body");
      const grip = el("div", "am-modal-grip");
      const chev = el("button", "am-modal-chev");
      chev.type = "button";
      chev.setAttribute("aria-label", "Close");
      chev.innerHTML = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 9l7 7 7-7" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"/></svg>';
      sheet.append(chev, grip, title, body);
      wrap.append(sheet);
      wrap.hidden = true;
      return { el: wrap, content: body, defaults: { open: false } };
    }
    case "musicprogress": {
      const node = el("div", "am-mprog");
      const bar = el("div", "am-mprog-bar");
      bar.append(el("div", "am-mprog-fill"));
      const times = el("div", "am-mprog-times");
      times.append(el("span", "am-mprog-a"), el("span", "am-mprog-b"));
      node.append(bar, times);
      wireProgress(node);
      return { el: node, content: node, defaults: {} };
    }
    case "back": {
      const node = el("button", "am-back");
      node.type = "button";
      node.setAttribute("aria-label", "Back");
      const mark = el("span", "am-back-icon");
      const text = el("span", "am-back-label");
      text.hidden = true;
      node.append(mark, text);
      return { el: node, content: node, defaults: { visible: true, placement: "inline", icon: "chevron", style: "glass" } };
    }
    case "spacer": {
      const node = el("div", "am-spacer");
      return { el: node, content: node, defaults: {} };
    }
    case "empty": {
      const wrap = el("div", "am-empty");
      wrap.setAttribute("role", "status");
      const mark = el("div", "am-empty-mark");
      const title = el("p", "am-empty-title");
      const msg = el("p", "am-empty-msg");
      const actions = el("div", "am-empty-actions");
      wrap.append(mark, title, msg, actions);
      return { el: wrap, content: actions, defaults: {} };
    }
    case "footer": {
      const wrap = el("div", "am-footer");
      const pages = el("div", "am-footer-pages");
      const bar = el("nav", "am-footer-bar");
      bar.setAttribute("role", "tablist");
      wrap.append(pages, bar);
      return { el: wrap, content: pages, defaults: { selected: 0 } };
    }
    case "video": {
      const wrap = el("div", "am-video");
      const node = el("video", "am-video-el");
      node.playsInline = true;
      node.preload = "metadata";
      wrap.append(node);
      return { el: wrap, content: node, defaults: { shape: "rounded" } };
    }
    default:
      throw new Error(`no renderer for tag "${tag}"`);
  }
}
var TEXT_STYLES = /* @__PURE__ */ new Set(["title", "heading", "body", "caption"]);
var BUTTON_STYLES = /* @__PURE__ */ new Set(["primary", "secondary", "destructive", "plain"]);
var AVATAR_SIZES = /* @__PURE__ */ new Set(["small", "medium", "large"]);
function initials(name) {
  const words = name.split(/\s+/).filter(Boolean);
  if (!words.length) return "?";
  const first = Array.from(words[0])[0] || "";
  const last = words.length > 1 ? Array.from(words[words.length - 1])[0] || "" : "";
  return (first + last).toUpperCase();
}
var SHAPES = /* @__PURE__ */ new Set(["square", "rounded", "circle"]);
var VIDEO_SHAPES = /* @__PURE__ */ new Set(["square", "rounded"]);
var BACK_PLACEMENTS = /* @__PURE__ */ new Set(["corner", "inline"]);
var BACK_ICONS = /* @__PURE__ */ new Set(["chevron", "arrow", "close", "none"]);
var BACK_STYLES = /* @__PURE__ */ new Set(["glass", "plain", "text"]);
var FITS = /* @__PURE__ */ new Set(["cover", "contain"]);
var FIELD_TYPES = /* @__PURE__ */ new Set(["text", "number", "password", "email", "multiline"]);
var ALIGN = /* @__PURE__ */ new Set(["start", "center", "end", "stretch"]);
var JUSTIFY = /* @__PURE__ */ new Set(["start", "center", "end", "between"]);
var str = (v, fallback = "") => typeof v === "string" ? v : typeof v === "number" ? String(v) : fallback;
var bool = (v) => v === true;
var oneOf = (v, set, fallback) => typeof v === "string" && set.has(v) ? v : fallback;
function assetUrl(v) {
  const raw = str(v).trim();
  if (!raw) return null;
  if (/^[\w][\w.\-/]*$/.test(raw) && !raw.includes("..")) return `./assets/${raw}`;
  try {
    const url = new URL(raw, location.href);
    if (url.protocol !== "https:") return null;
    const host = url.hostname.toLowerCase();
    if (host === "allinechat.com" || host.endsWith(".allinechat.com")) return url.href;
    if (host.endsWith(".mzstatic.com")) return url.href;
    return null;
  } catch {
    return null;
  }
}
var pickedMedia = /* @__PURE__ */ new Set();
function mediaUrl(v) {
  const raw = str(v).trim();
  if (!raw) return null;
  if (raw.startsWith("blob:")) return pickedMedia.has(raw) ? raw : null;
  if (/^[\w][\w.\-/]*$/.test(raw) && !raw.includes("..")) return `./assets/${raw}`;
  try {
    const url = new URL(raw, location.href);
    return url.protocol === "https:" ? url.href : null;
  } catch {
    return null;
  }
}
function applyProps(node) {
  const p = node.props;
  const { el: root2, content } = node;
  switch (node.tag) {
    case "text": {
      content.textContent = str(p.text);
      content.dataset.style = oneOf(p.style, TEXT_STYLES, "body");
      if (p.weight === "regular" || p.weight === "bold") content.dataset.weight = p.weight;
      else delete content.dataset.weight;
      content.dataset.align = oneOf(p.align, ALIGN, "start");
      content.classList.toggle("am-muted", bool(p.muted));
      content.classList.toggle("am-following", bool(p.following));
      break;
    }
    case "button": {
      const btn2 = content;
      btn2.querySelector(".am-button-label").textContent = str(p.text);
      setIcon(btn2, str(p.icon), "am-button-icon");
      btn2.dataset.style = oneOf(p.style, BUTTON_STYLES, "primary");
      btn2.dataset.size = p.size === "small" ? "small" : p.size === "large" ? "large" : "regular";
      const iconOnly = !str(p.text) && !!str(p.icon);
      btn2.classList.toggle("am-icon-only", iconOnly);
      if (str(p.label)) btn2.setAttribute("aria-label", str(p.label));
      else btn2.removeAttribute("aria-label");
      btn2.disabled = bool(p.disabled) || bool(p.loading);
      btn2.classList.toggle("am-loading", bool(p.loading));
      btn2.setAttribute("aria-busy", String(bool(p.loading)));
      break;
    }
    case "field": {
      const label = root2.querySelector(".am-field-label");
      const type = oneOf(p.type, FIELD_TYPES, "text");
      const wantTag = type === "multiline" ? "TEXTAREA" : "INPUT";
      if (content.tagName !== wantTag) {
        const next = el(wantTag === "TEXTAREA" ? "textarea" : "input", "am-field-input");
        if (wantTag === "INPUT") next.type = type === "multiline" ? "text" : type;
        for (const [event, fn] of node.listeners) {
          content.removeEventListener(domEvent(node.tag, event), fn);
          next.addEventListener(domEvent(node.tag, event), fn);
        }
        content.replaceWith(next);
        node.content = next;
      }
      const input = node.content;
      if (input.tagName === "INPUT") input.type = type;
      input.placeholder = str(p.placeholder);
      input.disabled = bool(p.disabled);
      if (typeof p.maxLength === "number" && p.maxLength > 0) input.maxLength = p.maxLength;
      root2.dataset.shape = p.shape === "pill" && type !== "multiline" ? "pill" : "rounded";
      if (bool(p.focused) && !input.dataset.focused) requestAnimationFrame(() => input.focus());
      if (bool(p.focused)) input.dataset.focused = "1";
      else delete input.dataset.focused;
      const value = str(p.value);
      if (input.value !== value) input.value = value;
      const labelText = str(p.label);
      label.textContent = labelText;
      label.hidden = !labelText;
      if (labelText) {
        if (!input.id) input.id = `am-f-${node.id}`;
        label.htmlFor = input.id;
      }
      break;
    }
    case "empty": {
      const mark = root2.querySelector(".am-empty-mark");
      const loading = bool(p.loading);
      mark.classList.toggle("am-empty-loading", loading);
      mark.textContent = "";
      if (!loading) {
        const ic = iconSvg(str(p.icon), "am-empty-icon");
        if (ic) mark.append(ic);
      }
      mark.hidden = !loading && !mark.firstChild;
      root2.setAttribute("aria-busy", String(loading));
      root2.querySelector(".am-empty-title").textContent = str(p.title);
      const msg = root2.querySelector(".am-empty-msg");
      msg.textContent = str(p.message);
      msg.hidden = !str(p.message);
      break;
    }
    case "footer": {
      const options = Array.isArray(p.options) ? p.options.map((o) => str(o)) : [];
      const icons = Array.isArray(p.icons) ? p.icons.map((i) => str(i)) : [];
      const bar = root2.querySelector(".am-footer-bar");
      const selected = options.length ? Math.min(Math.max(Math.trunc(Number(p.selected) || 0), 0), options.length - 1) : 0;
      const signature = options.join("\0") + "" + icons.join("\0");
      if (bar.dataset.sig !== signature) {
        bar.dataset.sig = signature;
        bar.textContent = "";
        options.forEach((label, i) => {
          const tab = el("button", "am-footer-tab");
          tab.type = "button";
          tab.dataset.index = String(i);
          tab.setAttribute("role", "tab");
          const ic = iconSvg(icons[i], "am-footer-icon");
          if (ic) tab.append(ic);
          const txt = el("span", "am-footer-label");
          txt.textContent = label;
          tab.append(txt);
          bar.append(tab);
        });
      }
      for (const tab of Array.from(bar.children)) {
        const on = Number(tab.dataset.index) === selected;
        tab.classList.toggle("am-on", on);
        tab.setAttribute("aria-selected", String(on));
        tab.tabIndex = on ? 0 : -1;
      }
      const pages = Array.from(content.children);
      const before = Number(root2.dataset.shown ?? selected);
      root2.dataset.shown = String(selected);
      if (motionLive && before !== selected && pages[selected]) {
        const page = pages[selected];
        requestAnimationFrame(() => pageIn(page, selected > before ? 1 : -1));
      }
      pages.forEach((page, i) => {
        const isPage = i < options.length;
        page.hidden = !isPage || i !== selected;
        page.classList.toggle("am-footer-page", isPage);
      });
      if (pages.length > options.length) {
        console.warn(
          `AllineFooter: ${pages.length} pages but only ${options.length} tabs \u2014 the extra pages can never be reached. Children match options by position.`
        );
      }
      break;
    }
    case "video": {
      const v = content;
      const thumb = bool(p.thumbnail);
      root2.classList.toggle("am-thumb", thumb);
      if (!thumb) attachPlayer(root2, v);
      let src = mediaUrl(p.src);
      if (src && thumb && !src.includes("#")) src += "#t=0.5";
      if (src) {
        if (v.getAttribute("src") !== src) v.src = src;
      } else {
        v.removeAttribute("src");
      }
      if (thumb && !root2.querySelector(".am-thumb-mark")) {
        const mark = el("span", "am-thumb-mark");
        const ic = iconSvg("play", "am-thumb-ico");
        if (ic) mark.append(ic);
        root2.append(mark);
      }
      const poster = mediaUrl(p.poster);
      if (poster) v.poster = poster;
      else v.removeAttribute("poster");
      v.title = str(p.title);
      v.loop = bool(p.loop);
      v.muted = bool(p.muted) || bool(p.autoplay);
      v.autoplay = bool(p.autoplay);
      root2.dataset.shape = oneOf(p.shape, VIDEO_SHAPES, "rounded");
      break;
    }
    case "image": {
      const img = content;
      const src = assetUrl(p.src);
      if (src) img.src = src;
      else img.removeAttribute("src");
      img.alt = str(p.alt);
      img.dataset.shape = oneOf(p.shape, SHAPES, "rounded");
      img.dataset.fit = oneOf(p.fit, FITS, "cover");
      if (p.size === "small" || p.size === "medium" || p.size === "large") img.dataset.size = p.size;
      else delete img.dataset.size;
      break;
    }
    case "dropdown": {
      const wrap = content;
      const label = wrap.querySelector(".am-dd-label");
      const menu = wrap.querySelector(".am-dd-menu");
      const options = Array.isArray(p.options) ? p.options.map((o) => str(o)) : [];
      const placeholder = str(p.placeholder);
      const selected = typeof p.selected === "number" ? p.selected : -1;
      const valid = selected >= 0 && selected < options.length;
      const signature = JSON.stringify([options, placeholder]);
      if (wrap.dataset.sig !== signature) {
        wrap.dataset.sig = signature;
        menu.replaceChildren();
        options.forEach((text, i) => {
          const item = el("button", "am-dd-item");
          item.type = "button";
          item.setAttribute("role", "option");
          item.dataset.index = String(i);
          item.textContent = text;
          item.style.setProperty("--am-dd-i", String(i));
          menu.append(item);
        });
      }
      wrap.dataset.selected = valid ? String(selected) : "";
      label.textContent = valid ? options[selected] : placeholder || "Select\u2026";
      label.classList.toggle("am-placeholder", !valid);
      menu.querySelectorAll(".am-dd-item").forEach((n) => {
        const item = n;
        const on = valid && Number(item.dataset.index) === selected;
        item.classList.toggle("am-sel", on);
        item.setAttribute("aria-selected", on ? "true" : "false");
      });
      break;
    }
    case "chart": {
      drawChart(content, p);
      break;
    }
    case "card": {
      const title = root2.querySelector(".am-card-title");
      const text = str(p.title);
      title.textContent = text;
      title.hidden = !text;
      break;
    }
    case "row":
    case "column": {
      content.dataset.align = oneOf(p.align, ALIGN, node.tag === "row" ? "center" : "stretch");
      content.dataset.justify = oneOf(p.justify, JUSTIFY, "start");
      content.style.gap = `calc(var(--am-unit) * ${clampUnit(p.gap, 2)})`;
      if (node.tag === "row") content.classList.toggle("am-wrap", bool(p.wrap));
      if (node.tag === "column") content.classList.toggle("am-narrow", bool(p.narrow));
      if (node.tag === "column") content.classList.toggle("am-line", bool(p.line));
      if (node.tag === "column") content.classList.toggle("am-rail", bool(p.rail));
      if (node.tag === "column") content.classList.toggle("am-branch", bool(p.branch));
      break;
    }
    case "grid": {
      const cols = Math.max(1, Math.min(6, Math.trunc(Number(p.columns) || 3)));
      content.style.setProperty("--am-cols", String(cols));
      content.style.gap = `calc(var(--am-unit) * ${clampUnit(p.gap, 3)})`;
      break;
    }
    case "chips": {
      const options = Array.isArray(p.options) ? p.options.map((o) => str(o)) : [];
      const selected = options.length ? Math.min(Math.max(Math.trunc(Number(p.selected) || 0), 0), options.length - 1) : 0;
      const sig = options.join("\0");
      if (content.dataset.sig !== sig) {
        content.dataset.sig = sig;
        content.textContent = "";
        options.forEach((label, i) => {
          const chip = el("button", "am-chip");
          chip.type = "button";
          chip.setAttribute("role", "tab");
          chip.dataset.index = String(i);
          chip.textContent = label;
          content.append(chip);
        });
      }
      for (const chip of Array.from(content.children)) {
        const on = Number(chip.dataset.index) === selected;
        chip.classList.toggle("am-on", on);
        chip.setAttribute("aria-selected", String(on));
      }
      break;
    }
    case "icon": {
      root2.dataset.size = oneOf(p.size, AVATAR_SIZES, "medium");
      root2.classList.toggle("am-muted", bool(p.muted));
      setIcon(root2, str(p.name), "am-icon-svg");
      break;
    }
    case "avatar": {
      const name = str(p.name).trim();
      root2.dataset.size = oneOf(p.size, AVATAR_SIZES, "medium");
      root2.setAttribute("aria-label", name || "Profile picture");
      const src = assetUrl(p.src);
      const img = root2.querySelector("img");
      if (src) {
        if (!img || img.getAttribute("src") !== src) {
          const next = document.createElement("img");
          next.alt = "";
          next.decoding = "async";
          next.referrerPolicy = "no-referrer";
          next.onerror = () => {
            next.remove();
            root2.dataset.initials = initials(name);
          };
          next.src = src;
          root2.textContent = "";
          root2.append(next);
        }
        delete root2.dataset.initials;
      } else {
        img?.remove();
        root2.dataset.initials = initials(name);
      }
      break;
    }
    case "modal": {
      const title = root2.querySelector(".am-modal-title");
      const text = str(p.title);
      title.textContent = text;
      title.hidden = !text;
      const open = bool(p.open);
      const sheet = root2.querySelector(".am-modal-sheet");
      sheet.dataset.size = p.size === "full" ? "full" : "auto";
      paintAmbient(sheet, str(p.ambient));
      const w = root2;
      clearTimeout(w._amHide);
      if (open) {
        root2.hidden = false;
        root2.classList.remove("am-closing");
        root2.classList.add("am-open");
      } else if (!root2.hidden) {
        root2.classList.remove("am-open");
        root2.classList.add("am-closing");
        w._amHide = setTimeout(() => {
          root2.hidden = true;
          root2.classList.remove("am-closing");
        }, 260);
      }
      break;
    }
    case "musicprogress": {
      root2.dataset.song = str(p.song);
      const d = Number(p.durationMs);
      root2.dataset.dur = String(Number.isFinite(d) && d > 0 ? d : 3e4);
      progressEls.add(root2);
      tickProgress();
      break;
    }
    case "back": {
      root2.hidden = p.visible === false;
      const icon = oneOf(p.icon, BACK_ICONS, "chevron");
      const label = str(p.label);
      root2.dataset.placement = oneOf(p.placement, BACK_PLACEMENTS, "inline");
      root2.dataset.icon = icon;
      root2.dataset.style = oneOf(p.style, BACK_STYLES, "glass");
      const mark = root2.querySelector(".am-back-icon");
      const text = root2.querySelector(".am-back-label");
      mark.hidden = icon === "none";
      text.textContent = label;
      text.hidden = !label;
      root2.setAttribute("aria-label", label || "Back");
      break;
    }
    case "spacer": {
      if (typeof p.size === "number") {
        root2.style.flex = "0 0 auto";
        root2.style.minHeight = `calc(var(--am-unit) * ${clampUnit(p.size, 0)})`;
        root2.style.minWidth = `calc(var(--am-unit) * ${clampUnit(p.size, 0)})`;
      } else {
        root2.style.flex = "1 1 auto";
        root2.style.minHeight = "";
        root2.style.minWidth = "";
      }
      break;
    }
  }
}
function clampUnit(v, fallback) {
  const n = typeof v === "number" && Number.isFinite(v) ? v : fallback;
  return Math.max(0, Math.min(24, n));
}
function iconSvg(name, cls) {
  const symbol = name ? ICON_SYMBOLS[name.toLowerCase()] : void 0;
  const paths = symbol ? ICON_PATHS[symbol] : void 0;
  if (!paths) return null;
  const svg = document.createElementNS(SVG_NS2, "svg");
  svg.setAttribute("viewBox", `0 0 ${ICON_VIEWPORT} ${ICON_VIEWPORT}`);
  svg.setAttribute("fill", "currentColor");
  svg.setAttribute("aria-hidden", "true");
  svg.setAttribute("class", cls);
  for (const d of paths) {
    const path2 = document.createElementNS(SVG_NS2, "path");
    path2.setAttribute("d", d);
    svg.append(path2);
  }
  return svg;
}
function setIcon(host, name, cls) {
  const current = host.querySelector(":scope > ." + cls);
  if (current && current.dataset.icon === name) return;
  const was = current?.dataset.icon || "";
  current?.remove();
  const next = iconSvg(name, cls);
  if (!next) return;
  next.dataset.icon = name;
  host.prepend(next);
  if (was && name !== was + "-fill") {
    next.classList.add("am-swap");
    setTimeout(() => next.classList.remove("am-swap"), 320);
  }
  if (was && name === was + "-fill") {
    next.classList.add("am-pop");
    const burst = el("span", "am-burst");
    burst.style.left = `${next.getBoundingClientRect().left - host.getBoundingClientRect().left + next.getBoundingClientRect().width / 2}px`;
    host.append(burst);
    setTimeout(() => {
      burst.remove();
      next.classList.remove("am-pop");
    }, 600);
  }
}
function eventTarget(node) {
  if (node.tag === "modal" || node.tag === "footer") return node.el;
  return node.content;
}
var SVG_NS2 = "http://www.w3.org/2000/svg";
var CHART_TYPES = /* @__PURE__ */ new Set(["line", "bar", "area"]);
var CHART_COLORS = /* @__PURE__ */ new Set(["blue", "orange", "aqua", "yellow", "magenta", "green", "violet", "red"]);
function niceMax(v) {
  if (!(v > 0)) return 1;
  const mag = Math.pow(10, Math.floor(Math.log10(v)));
  const n = v / mag;
  const step = n <= 1 ? 1 : n <= 2 ? 2 : n <= 5 ? 5 : 10;
  return step * mag;
}
function chartNum(v) {
  const abs = Math.abs(v);
  if (abs >= 1e6) return (v / 1e6).toFixed(abs >= 1e7 ? 0 : 1) + "M";
  if (abs >= 1e4) return (v / 1e3).toFixed(abs >= 1e5 ? 0 : 1) + "K";
  return Number.isInteger(v) ? v.toLocaleString("en-US") : String(Math.round(v * 100) / 100);
}
var easeOut = (t) => 1 - Math.pow(1 - t, 3);
function drawChart(root2, p, immediate = false) {
  const host = root2;
  host._amChart = p;
  const target = (Array.isArray(p.values) ? p.values : []).map((v) => typeof v === "number" && Number.isFinite(v) ? v : 0);
  const state = host._amState || (host._amState = { values: target.slice(), raf: 0 });
  const raf = typeof requestAnimationFrame === "function" ? requestAnimationFrame : null;
  const caf = typeof cancelAnimationFrame === "function" ? cancelAnimationFrame : null;
  if (state.raf && caf) {
    caf(state.raf);
  }
  state.raf = 0;
  const reduced = typeof matchMedia === "function" && matchMedia("(prefers-reduced-motion: reduce)").matches;
  if (!raf || immediate || reduced || !state.values.length || !target.length) {
    state.values = target.slice();
    paintChart(root2, p, target);
    return;
  }
  const from = target.map((_, i) => state.values[i] !== void 0 ? state.values[i] : state.values[state.values.length - 1] ?? target[i]);
  paintChart(root2, p, from);
  const start2 = Date.now();
  const DURATION = 320;
  const step = () => {
    const t = Math.min(1, (Date.now() - start2) / DURATION);
    const k = easeOut(t);
    paintChart(root2, p, target.map((v, i) => from[i] + (v - from[i]) * k));
    if (t < 1) state.raf = raf(step);
    else {
      state.raf = 0;
      state.values = target.slice();
    }
  };
  state.raf = raf(step);
}
function paintChart(root2, p, values) {
  const labels = Array.isArray(p.labels) ? p.labels.map((l) => str(l)) : [];
  const type = oneOf(p.type, CHART_TYPES, "line");
  const color = oneOf(p.color, CHART_COLORS, "blue");
  const unit = str(p.unit);
  root2.dataset.color = color;
  root2.dataset.type = type;
  const titleEl = root2.querySelector(".am-chart-title");
  const titleText = str(p.title);
  titleEl.textContent = titleText;
  titleEl.hidden = !titleText;
  const captionEl = root2.querySelector(".am-chart-caption");
  const captionText = str(p.caption);
  captionEl.textContent = captionText;
  captionEl.hidden = !captionText;
  const svg = root2.querySelector("svg");
  const axisEl = root2.querySelector(".am-chart-axis");
  const tip = root2.querySelector(".am-chart-tip");
  svg.replaceChildren();
  axisEl.replaceChildren();
  tip.hidden = true;
  if (!values.length) {
    svg.setAttribute("aria-label", titleText || "Chart");
    root2.classList.add("am-chart-empty");
    return;
  }
  root2.classList.remove("am-chart-empty");
  const plotEl = root2.querySelector(".am-chart-plot");
  const W = Math.max(plotEl.clientWidth || 0, 40);
  const H = Math.max(plotEl.clientHeight || 0, 40);
  svg.setAttribute("viewBox", `0 0 ${W} ${H}`);
  const settled = (Array.isArray(p.values) ? p.values : []).map((v) => typeof v === "number" && Number.isFinite(v) ? v : 0);
  const max = niceMax(Math.max(...settled, 0));
  const min = Math.min(...settled, 0);
  const span = max - min || 1;
  const y = (v) => H - (v - min) / span * H;
  svg.setAttribute(
    "aria-label",
    `${titleText || "Chart"}: ${values.length} values, from ${chartNum(Math.min(...values))} to ${chartNum(Math.max(...values))}${unit ? " " + unit : ""}`
  );
  const mk = (tag, attrs) => {
    const n = document.createElementNS(SVG_NS2, tag);
    for (const k in attrs) n.setAttribute(k, String(attrs[k]));
    return n;
  };
  svg.append(mk("line", { x1: 0, y1: y(min), x2: W, y2: y(min), class: "am-chart-base" }));
  if (type === "bar") {
    const GAP = 2;
    const band = W / values.length;
    const bw = Math.max(Math.min(band - GAP, 24), 1);
    const groupW = values.length * bw + (values.length - 1) * GAP;
    const x0 = Math.max((W - groupW) / 2, 0);
    values.forEach((v, i) => {
      const h = Math.max(Math.abs(y(v) - y(min)), 1.5);
      svg.append(mk("rect", {
        x: x0 + i * (bw + GAP),
        y: Math.min(y(v), y(min)),
        width: bw,
        height: h,
        rx: 2.5,
        // rounded data-end
        class: "am-chart-bar",
        "data-i": i
      }));
    });
  } else {
    const step = values.length > 1 ? W / (values.length - 1) : 0;
    const pts = values.length === 1 ? [[0, y(values[0])], [W, y(values[0])]] : values.map((v, i) => [i * step, y(v)]);
    const d = pts.map((pt, i) => (i ? "L" : "M") + pt[0].toFixed(2) + " " + pt[1].toFixed(2)).join(" ");
    if (type === "area") {
      svg.append(mk("path", {
        d: `${d} L ${pts[pts.length - 1][0].toFixed(2)} ${y(min)} L ${pts[0][0].toFixed(2)} ${y(min)} Z`,
        class: "am-chart-area"
      }));
    }
    svg.append(mk("path", { d, class: "am-chart-line" }));
    const last = pts[pts.length - 1];
    svg.append(mk("circle", { cx: last[0], cy: last[1], r: 4.5, class: "am-chart-dot" }));
    pts.forEach((pt, i) => {
      svg.append(mk("circle", { cx: pt[0], cy: pt[1], r: 12, class: "am-chart-hit", "data-i": i }));
    });
  }
  const latest = settled[settled.length - 1] ?? values[values.length - 1];
  const valueEl = el("div", "am-chart-value");
  valueEl.textContent = chartNum(latest) + (unit ? " " + unit : "");
  const head = root2.querySelector(".am-chart-head");
  const old = head.querySelector(".am-chart-value");
  if (old) old.remove();
  head.append(valueEl);
  if (labels.length) {
    const first = el("span", "am-chart-tick");
    first.textContent = labels[0] || "";
    const lastLabel = el("span", "am-chart-tick");
    lastLabel.textContent = labels[Math.min(labels.length - 1, values.length - 1)] || "";
    axisEl.append(first, lastLabel);
  }
  const show = (i, target) => {
    const v = values[i];
    if (v === void 0) return;
    const label = labels[i] ? labels[i] + " \xB7 " : "";
    tip.textContent = label + chartNum(v) + (unit ? " " + unit : "");
    tip.hidden = false;
    const box = target.getBoundingClientRect?.();
    const plotBox = root2.querySelector(".am-chart-plot").getBoundingClientRect();
    if (box && plotBox.width) {
      const cx = box.left + box.width / 2 - plotBox.left;
      tip.style.left = Math.max(4, Math.min(plotBox.width - 4, cx)) + "px";
    }
  };
  svg.addEventListener("pointermove", (e) => {
    const hit = e.target.closest("[data-i]");
    if (hit) show(Number(hit.dataset.i), hit);
    else tip.hidden = true;
  });
  svg.addEventListener("pointerleave", () => {
    tip.hidden = true;
  });
}
function domEvent(tag, event) {
  if (tag === "field") {
    if (event === "change") return "input";
    if (event === "submit") return "keydown";
  }
  if (tag === "dropdown" && event === "select") return "click";
  if (tag === "footer" && event === "change") return "click";
  if (tag === "chips" && event === "change") return "click";
  if (tag === "video" && event === "click") return "click";
  if (tag === "modal" && event === "close") return "click";
  return event;
}
function eventPayload(node, event, e) {
  if (node.tag === "field") {
    const input = node.content;
    if (event === "change") return { value: input.value };
    if (event === "submit") {
      const ke = e;
      if (ke.key !== "Enter" || input.tagName === "TEXTAREA" && ke.shiftKey) return null;
      e.preventDefault();
      return { value: input.value };
    }
  }
  if (node.tag === "row" && event === "click") {
    const t = e.target;
    const control = t?.closest?.("button, a, input, textarea, select, .am-dropdown, .am-video");
    if (control && node.el.contains(control) && control !== node.el) return null;
    return {};
  }
  if (node.tag === "dropdown" && event === "select") {
    const item = e.target?.closest?.(".am-dd-item");
    if (!item || !node.el.contains(item)) return null;
    const index = Number(item.dataset.index);
    if (!Number.isFinite(index)) return null;
    node.el._amClose?.();
    return { selected: index };
  }
  if (node.tag === "footer" && event === "change") {
    const tab = e.target?.closest?.(".am-footer-tab");
    if (!tab || !node.el.contains(tab)) return null;
    const index = Number(tab.dataset.index);
    if (!Number.isFinite(index)) return null;
    if (index === Number(node.props.selected ?? 0)) return null;
    return { selected: index };
  }
  if (node.tag === "video" && event === "click") return node.props.thumbnail ? {} : null;
  if (node.tag === "chips" && event === "change") {
    const chip = e.target?.closest?.(".am-chip");
    if (!chip || !node.el.contains(chip)) return null;
    const index = Number(chip.dataset.index);
    if (!Number.isFinite(index) || index === Number(node.props.selected ?? 0)) return null;
    return { selected: index };
  }
  if (node.tag === "modal" && event === "close") {
    const chev = e.target?.closest?.(".am-modal-chev");
    if (e.target !== node.el && !chev) return null;
    return {};
  }
  return {};
}
var ambientCache = /* @__PURE__ */ new Map();
function paintAmbient(sheet, raw) {
  const url = raw ? assetUrl(raw) : null;
  if (!url) {
    sheet.classList.remove("am-ambient");
    delete sheet.dataset.ambient;
    return;
  }
  if (sheet.dataset.ambient === url) return;
  sheet.dataset.ambient = url;
  const apply = (colors) => {
    if (sheet.dataset.ambient !== url) return;
    colors.forEach((c, i) => sheet.style.setProperty(`--am-amb${i + 1}`, c));
    sheet.classList.add("am-ambient");
  };
  const hit = ambientCache.get(url);
  if (hit) {
    apply(hit);
    return;
  }
  const img = document.createElement("img");
  img.crossOrigin = "anonymous";
  img.decoding = "async";
  img.onload = () => {
    try {
      const c = document.createElement("canvas");
      c.width = 24;
      c.height = 24;
      const g = c.getContext("2d", { willReadFrequently: true });
      if (!g) return;
      g.drawImage(img, 0, 0, 24, 24);
      const d = g.getImageData(0, 0, 24, 24).data;
      const px = [];
      for (let i = 0; i < d.length; i += 4) px.push([d[i], d[i + 1], d[i + 2]]);
      const colors = pickThree(px).map((rgb) => tone(rgb));
      ambientCache.set(url, colors);
      apply(colors);
    } catch {
    }
  };
  img.src = url;
}
function pickThree(px) {
  const bins = /* @__PURE__ */ new Map();
  for (const [r, g, b] of px) {
    const k = r >> 5 << 6 | g >> 5 << 3 | b >> 5;
    const bin = bins.get(k) ?? { n: 0, r: 0, g: 0, b: 0 };
    bin.n++;
    bin.r += r;
    bin.g += g;
    bin.b += b;
    bins.set(k, bin);
  }
  const ranked = [...bins.values()].sort((a, b) => b.n - a.n).map((v) => [v.r / v.n, v.g / v.n, v.b / v.n]);
  const dist = (a, b) => (a[0] - b[0]) ** 2 + (a[1] - b[1]) ** 2 + (a[2] - b[2]) ** 2;
  const out = [];
  for (const c of ranked) {
    if (out.length === 3) break;
    if (out.every((o) => dist(o, c) > 42 * 42)) out.push(c);
  }
  if (!out.length) out.push([58, 58, 60]);
  while (out.length < 3) {
    const f = out.length === 1 ? 0.7 : 1.35;
    const [r, g, b] = out[0];
    out.push([Math.min(255, r * f), Math.min(255, g * f), Math.min(255, b * f)]);
  }
  return out;
}
function tone([r, g, b]) {
  const max = Math.max(r, g, b) / 255, min = Math.min(r, g, b) / 255;
  let h = 0;
  const l0 = (max + min) / 2;
  if (max !== min) {
    const dd = max - min;
    const rr = r / 255, gg = g / 255, bb = b / 255;
    h = max === rr ? (gg - bb) / dd % 6 : max === gg ? (bb - rr) / dd + 2 : (rr - gg) / dd + 4;
    h *= 60;
    if (h < 0) h += 360;
  }
  const s0 = max === min ? 0 : (max - min) / (1 - Math.abs(2 * l0 - 1));
  const sat = s0 > 0.1 ? Math.min(0.85, Math.max(0.3, s0)) : s0;
  const light = Math.min(0.42, Math.max(0.14, l0));
  return `hsl(${Math.round(h)} ${Math.round(sat * 100)}% ${Math.round(light * 100)}%)`;
}
var progressEls = /* @__PURE__ */ new Set();
var progressFrame = 0;
var nextFrame = (f) => typeof requestAnimationFrame === "function" ? requestAnimationFrame(f) : setTimeout(f, 100);
function clockText(ms) {
  const s = Math.round(Math.max(0, ms) / 1e3);
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`;
}
function readProgress(node) {
  const clock2 = musicHooks.musicClock?.() ?? null;
  const fallback = Number(node.dataset.dur) || 3e4;
  if (!clock2 || !clock2.id || clock2.id !== node.dataset.song) return { pos: 0, dur: fallback, current: false };
  const dur = clock2.durationMs > 0 ? clock2.durationMs : fallback;
  return { pos: Math.min(clock2.positionMs, dur), dur, current: true };
}
function paintProgress(node, fraction, dur) {
  const f = Math.min(1, Math.max(0, fraction));
  node.querySelector(".am-mprog-fill").style.transform = `scaleX(${f})`;
  const shown = f * dur;
  node.querySelector(".am-mprog-a").textContent = clockText(shown);
  node.querySelector(".am-mprog-b").textContent = "-" + clockText(dur - shown);
}
function tickProgress() {
  if (progressFrame) return;
  const step = () => {
    progressFrame = 0;
    for (const node of [...progressEls]) {
      if (!node.isConnected) {
        progressEls.delete(node);
        continue;
      }
      if (node.dataset.drag) continue;
      const { pos, dur, current } = readProgress(node);
      node.classList.toggle("am-live", current);
      paintProgress(node, pos / dur, dur);
    }
    if (progressEls.size) progressFrame = nextFrame(step);
  };
  progressFrame = nextFrame(step);
}
function wireProgress(node) {
  const bar = node.querySelector(".am-mprog-bar");
  const at = (e) => {
    const r = bar.getBoundingClientRect();
    return r.width ? Math.min(1, Math.max(0, (e.clientX - r.left) / r.width)) : 0;
  };
  let f = 0;
  node.addEventListener("pointerdown", (e) => {
    if (!readProgress(node).current) return;
    node.setPointerCapture(e.pointerId);
    f = at(e);
    node.dataset.drag = "1";
    paintProgress(node, f, readProgress(node).dur);
  });
  node.addEventListener("pointermove", (e) => {
    if (!node.dataset.drag) return;
    f = at(e);
    paintProgress(node, f, readProgress(node).dur);
  });
  const end = () => {
    if (!node.dataset.drag) return;
    delete node.dataset.drag;
    musicHooks.musicSeek?.(f);
  };
  node.addEventListener("pointerup", end);
  node.addEventListener("pointercancel", () => {
    delete node.dataset.drag;
  });
}

// tools/runapp.ts
var problems = [];
var originalError = console.error;
console.error = (...args) => {
  problems.push(args.map((a) => a instanceof Error ? `${a.message}` : String(a)).join(" "));
  originalError(...args);
};
var appPath = process.argv[2];
if (!appPath) {
  originalError("usage: node dist/runapp.cjs <path-to-bundle>");
  process.exit(1);
}
var storage = /* @__PURE__ */ new Map();
var calls = [];
var ops = [];
var ready2 = false;
var { JSDOM } = eval("require")("jsdom");
var dom = new JSDOM('<!doctype html><body><div id="stage"></div></body>');
globalThis.document = dom.window.document;
globalThis.location = dom.window.location;
var stage = dom.window.document.getElementById("stage");
var renderer = new Renderer(stage, {
  onEvent: () => {
  },
  onError: (err, where) => problems.push(`renderer ${where}: ${err.message}`)
});
var send = (msg) => queueMicrotask(() => toGuest(msg));
var respond = (id, ok, value, error) => send({ t: "result", id, ok, value, error });
function stubValue(api, args) {
  switch (api) {
    case "User.getUserId":
      return "a1b2c3d4e5f60718";
    case "User.getUsername":
      return "pavel";
    case "User.getDisplayName":
      return "Pavel";
    case "User.getAvatar":
      return "https://allinechat.com/avatars/pavel.jpg";
    case "User.getLanguage":
      return "en";
    case "User.getTheme":
      return "dark";
    case "Storage.get":
      return storage.get(String(args[0]));
    case "Storage.set":
      storage.set(String(args[0]), args[1]);
      return void 0;
    case "Storage.remove":
      storage.delete(String(args[0]));
      return void 0;
    case "Storage.keys":
      return [...storage.keys()];
    case "Notifications.throw":
      return void 0;
    case "Contacts.getList":
      return [{ id: "c1", username: "ada", displayName: "Ada", avatar: null }];
    case "UI.alert":
      return void 0;
    case "UI.confirm":
      return true;
    case "UI.setTitle":
      return void 0;
    case "UI.close":
      return void 0;
    case "Shared.list":
      return [
        { id: "s1", value: { title: "Sunset at the pier", url: "https://example.com/a.mp4" }, mine: false, authorName: "Mira", createdAt: Date.now() - 36e5 },
        { id: "s2", value: { title: "Desk setup timelapse", url: "https://example.com/b.mp4" }, mine: true, authorName: "Pavel", createdAt: Date.now() - 864e5 }
      ];
    case "Music.search":
    case "Music.charts":
      return [STUB_SONG, { ...STUB_SONG, id: "2", title: "No Preview Song", preview: null, explicit: true }];
    case "Music.lookup":
      return STUB_SONG;
    case "Music.play":
      return "ended";
    case "Music.stop":
      return false;
    case "Music.open":
      return true;
    default:
      return void 0;
  }
}
var STUB_SONG = {
  id: "1",
  title: "Blinding Lights",
  artist: "The Weeknd",
  album: "After Hours",
  artwork: "https://is1-ssl.mzstatic.com/image/thumb/Music/x/600x600bb.jpg",
  preview: "https://audio-ssl.itunes.apple.com/itunes-assets/preview.m4a",
  url: "https://music.apple.com/us/album/after-hours/1?i=1",
  durationMs: 200040,
  year: "2020",
  explicit: false
};
var toGuest = start((msg) => {
  switch (msg.t) {
    case "ready":
      ready2 = true;
      send({
        t: "init",
        granted: ["storage", "notifications", "contacts"],
        context: { theme: "dark", language: "en", platform: "preview", insets: { top: 24, bottom: 12, left: 0, right: 0 } }
      });
      break;
    case "patch":
      ops.push(...msg.ops);
      try {
        renderer.apply(msg.ops);
      } catch (err) {
        problems.push(`renderer REJECTED a patch batch: ${err.message}`);
      }
      break;
    case "call": {
      calls.push(msg.api);
      const def = findApi(msg.api);
      if (!def) {
        respond(msg.id, false, void 0, { code: "unknown_api", message: `${msg.api} does not exist.` });
      } else if (def.planned) {
        respond(msg.id, false, void 0, { code: "unknown_api", message: `${msg.api} is not available yet.` });
      } else {
        respond(msg.id, true, stubValue(msg.api, msg.args));
      }
      break;
    }
  }
});
var settle = async (turns = 50) => {
  for (let i = 0; i < turns; i++) await new Promise((r) => setTimeout(r, 0));
};
async function run() {
  const load = eval("require");
  const path = eval("require")("path");
  load(path.resolve(appPath));
  await settle();
  const snapshotTo = eval("process").env.RUNAPP_SNAPSHOT;
  if (snapshotTo) eval("require")("fs").writeFileSync(snapshotTo, stage.innerHTML);
  const subscriptions = ops.filter((o) => o.op === "listen" && o.on).map((o) => ({ node: o.id, event: o.event }));
  for (const { node, event } of subscriptions) {
    const payload = event === "change" || event === "submit" ? { value: "42" } : event === "select" ? { selected: 1 } : {};
    send({ t: "event", node, event, payload });
    await settle(12);
  }
  await settle(200);
  const created = ops.filter((o) => o.op === "create");
  const tags = [...new Set(created.map((o) => o.tag))].sort();
  const listens = [...new Set(ops.filter((o) => o.op === "listen").map((o) => o.event))].sort();
  const uniqueCalls = [...new Set(calls)].sort();
  console.log(`handshake        : ${ready2 ? "ok" : "NEVER READY"}`);
  console.log(`nodes created    : ${created.length}`);
  console.log(`patch ops        : ${ops.length}`);
  console.log(`components used  : ${tags.length}/${allowedTags().length} \u2192 ${tags.join(", ")}`);
  console.log(`events subscribed: ${listens.join(", ") || "(none)"}`);
  console.log(`APIs called      : ${uniqueCalls.length} \u2192 ${uniqueCalls.join(", ")}`);
  console.log(`DOM rendered     : ${stage.querySelectorAll("*").length} elements, ${stage.textContent?.trim().length ?? 0} chars of text`);
  const liveNames = APIS.filter((a) => !a.planned).map((a) => a.name);
  const missed = liveNames.filter((n) => !uniqueCalls.includes(n));
  if (missed.length) console.log(`live APIs unused : ${missed.join(", ")}`);
  const reported = ops.filter((o) => o.op === "prop" && o.name === "text").map((o) => String(o.value)).filter((t) => /^[✅❌]/.test(t) || /\d+ passed, \d+ failed/.test(t));
  if (reported.length) {
    console.log("\nself-check output:");
    for (const line of reported) console.log(`  ${line}`);
    if (reported.some((t) => t.startsWith("\u274C"))) problems.push("the Mini App reported failing self-checks");
  }
  if (problems.length) {
    console.log(`
${problems.length} problem(s):`);
    for (const p of problems) console.log(`  \xB7 ${p}`);
    process.exit(1);
  }
  console.log("\nno errors");
  process.exit(0);
}
run().catch((err) => {
  originalError(err);
  process.exit(1);
});
