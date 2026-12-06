"use strict";
var __defProp = Object.defineProperty;
var __getOwnPropDesc = Object.getOwnPropertyDescriptor;
var __getOwnPropNames = Object.getOwnPropertyNames;
var __hasOwnProp = Object.prototype.hasOwnProperty;
var __export = (target, all) => {
  for (var name in all)
    __defProp(target, name, { get: all[name], enumerable: true });
};
var __copyProps = (to, from, except, desc) => {
  if (from && typeof from === "object" || typeof from === "function") {
    for (let key of __getOwnPropNames(from))
      if (!__hasOwnProp.call(to, key) && key !== except)
        __defProp(to, key, { get: () => from[key], enumerable: !(desc = __getOwnPropDesc(from, key)) || desc.enumerable });
  }
  return to;
};
var __toCommonJS = (mod) => __copyProps(__defProp({}, "__esModule", { value: true }), mod);

// tools/codegen-kotlin.ts
var codegen_kotlin_exports = {};
__export(codegen_kotlin_exports, {
  generateKotlin: () => generateKotlin
});
module.exports = __toCommonJS(codegen_kotlin_exports);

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

// tools/codegen-kotlin.ts
var q = (s) => JSON.stringify(s);
function kotlinSet(values) {
  return values.length ? `setOf(${values.map(q).join(", ")})` : "emptySet()";
}
function generateKotlin() {
  const live = APIS.filter((a) => !a.planned);
  const components = COMPONENTS.filter((c) => !c.planned);
  const apiPerms = live.map((a) => `        ${q(a.name)} to ${a.permission ? q(a.permission) : "null"},`).join("\n");
  const permInfo = Object.entries(PERMISSIONS).map(
    ([id, p]) => `        ${q(id)} to PermissionInfo(
            title = ${q(p.title)},
            prompt = ${q(p.prompt)},
            detail = ${q(p.detail)}
        ),`
  ).join("\n");
  const props = components.map((c) => `        ${q(c.tag)} to ${kotlinSet(c.props.map((p) => p.name))},`).join("\n");
  const events = components.map((c) => `        ${q(c.tag)} to ${kotlinSet(c.events.map((e) => e.name))},`).join("\n");
  const pascal = (s) => s.charAt(0).toUpperCase() + s.slice(1);
  const icons = Object.entries(ICONS).map(([name, symbol]) => `        ${q(name)} to SFIcons.${pascal(symbol)},`).join("\n");
  return `package com.alline.chat.miniapp

import androidx.compose.ui.graphics.vector.ImageVector
import com.alline.chat.SFIcons

/**
 * GENERATED FILE \u2014 DO NOT EDIT.
 *
 * Produced from miniapps/sdk/src/registry.ts by miniapps/tools/codegen-kotlin.ts.
 * Run \`npm run codegen\` in miniapps/ after changing the registry.
 *
 * This is the Android half of the Mini App contract: which APIs exist, what each one
 * requires, which components can be drawn and what they accept. The renderer and the
 * permission checks read from here, so Kotlin and TypeScript cannot disagree about
 * the surface a Mini App is allowed to use.
 */
object MiniAppRegistry {

    /** SDK version this build renders. A bundle with a different MAJOR is refused. */
    const val SDK_VERSION = ${q(SDK_VERSION)}

    /** User-facing copy for a permission prompt. Alline draws it; the app never can. */
    data class PermissionInfo(val title: String, val prompt: String, val detail: String)

    val PERMISSIONS: Map<String, PermissionInfo> = mapOf(
${permInfo}
    )

    /**
     * Every callable API \u2192 the permission it needs, or null for none.
     *
     * An API absent from this map DOES NOT EXIST and must be rejected outright \u2014
     * never treat a missing entry as "no permission required".
     */
    val API_PERMISSIONS: Map<String, String?> = mapOf(
${apiPerms}
    )

    /** Component tags the renderer may instantiate. Anything else is a tampered or
     *  version-mismatched bundle, and the whole patch batch is rejected. */
    val TAGS: Set<String> = ${kotlinSet(components.map((c) => c.tag))}

    /** Tags that accept children. */
    val CONTAINERS: Set<String> = ${kotlinSet(components.filter((c) => c.container).map((c) => c.tag))}

    /** Props each tag accepts. Anything else is dropped rather than drawn. */
    val PROPS: Map<String, Set<String>> = mapOf(
${props}
    )

    /** Events each tag can raise. */
    val EVENTS: Map<String, Set<String>> = mapOf(
${events}
    )

    /** Icon names a Mini App may use \u2192 the SF Symbol drawn for each. Lazy: the
     *  vectors are only built once a Mini App actually shows an icon. */
    val ICONS: Map<String, ImageVector> by lazy {
        mapOf(
${icons}
        )
    }

    fun isContainer(tag: String): Boolean = tag in CONTAINERS
    fun allowsProp(tag: String, name: String): Boolean = PROPS[tag]?.contains(name) == true
    fun hasEvent(tag: String, event: String): Boolean = EVENTS[tag]?.contains(event) == true

    /** True when the API exists in this SDK version. */
    fun exists(api: String): Boolean = API_PERMISSIONS.containsKey(api)

    /** The permission [api] needs, or null when it needs none. Call [exists] first \u2014
     *  a null here means "no permission", not "unknown API". */
    fun permissionFor(api: String): String? = API_PERMISSIONS[api]
}
`;
}
if (typeof require !== "undefined" && require.main === module) {
  const fs = require("fs");
  const path = require("path");
  const out = path.resolve(
    __dirname,
    "../../app/src/main/java/com/alline/chat/miniapp/MiniAppRegistry.kt"
  );
  fs.mkdirSync(path.dirname(out), { recursive: true });
  fs.writeFileSync(out, generateKotlin(), "utf8");
  console.log(`wrote ${path.relative(process.cwd(), out)}`);
}
// Annotate the CommonJS export names for ESM import in node:
0 && (module.exports = {
  generateKotlin
});
