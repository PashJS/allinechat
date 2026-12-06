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
  const ops = queue;
  queue = [];
  sink(ops);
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
  installPatchSink((ops) => post({ t: "patch", ops }));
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

// tools/smoke.ts
var failures = 0;
function check(label, cond) {
  if (cond) {
    console.log(`  ok   ${label}`);
  } else {
    failures++;
    console.log(`  FAIL ${label}`);
  }
}
var sent = [];
var toHost = start((msg) => sent.push(msg));
var patches = () => sent.filter((m) => m.t === "patch").flatMap((m) => m.ops);
var calls = () => sent.filter((m) => m.t === "call");
var flush2 = () => new Promise((r) => setTimeout(r, 0));
async function run() {
  const A = globalThis.Alline;
  console.log("handshake");
  check("sends ready with an SDK version", sent[0]?.t === "ready" && typeof sent[0].sdk === "string");
  toHost({ t: "init", granted: ["storage"], context: { theme: "dark", language: "tr", platform: "android", insets: { top: 24, bottom: 12, left: 0, right: 0 } } });
  await A.ready;
  check("exposes context after init", A.platform === "android" && A.theme === "dark" && A.language === "tr");
  check("exposes granted permissions", JSON.stringify(A.permissions) === '["storage"]');
  console.log("components");
  const g = globalThis;
  const title = new g.AllineText("Hello");
  const button = new g.AllineButton({ text: "Save", style: "secondary" });
  const column = new g.AllineColumn({ gap: 3 });
  column.add(title, button);
  A.root.add(column);
  await flush2();
  const ops = patches();
  check("creates a node per component", ops.filter((o) => o.op === "create").length === 3);
  check("shorthand constructor sets its prop", ops.some((o) => o.op === "prop" && o.name === "text" && o.value === "Hello"));
  check("object constructor sets every prop", ops.some((o) => o.op === "prop" && o.name === "style" && o.value === "secondary"));
  check("inserts children under their parent", ops.some((o) => o.op === "insert" && o.parent === column._id && o.id === title._id));
  check("inserts the container under the root", ops.some((o) => o.op === "insert" && o.id === column._id && o.parent === 0));
  console.log("props and events");
  sent.length = 0;
  button.text = "Saving\u2026";
  button.loading = true;
  await flush2();
  check("property writes patch across", patches().some((o) => o.op === "prop" && o.name === "text" && o.value === "Saving\u2026"));
  check("batches a burst into one message", sent.filter((m) => m.t === "patch").length === 1);
  let clicked = 0;
  button.onClick(() => clicked++);
  await flush2();
  {
    const chart = new g.AllineChart({ values: [1] });
    const live = [1];
    await flush2();
    const before = patches().length;
    live.push(2);
    chart.values = live;
    await flush2();
    const emitted = patches().slice(before).filter((o) => o.op === "prop" && o.name === "values");
    check("a mutated-and-reassigned array still patches across", emitted.length === 1);
    check(
      "the patch carries the new contents",
      JSON.stringify(emitted[0].value) === "[1,2]"
    );
    const mid = patches().length;
    chart.values = [1, 2];
    await flush2();
    check(
      "an equal array does not patch again",
      patches().slice(mid).filter((o) => o.op === "prop" && o.name === "values").length === 0
    );
  }
  check("subscribing sends a listen op", patches().some((o) => o.op === "listen" && o.id === button._id && o.event === "click" && o.on));
  toHost({ t: "event", node: button._id, event: "click" });
  check("routes an event to its handler", clicked === 1);
  const field = new g.AllineField({ label: "Name" });
  let typed = "";
  field.onChange(({ value }) => typed = value);
  toHost({ t: "event", node: field._id, event: "change", payload: { value: "Pavel" } });
  check("delivers the event payload", typed === "Pavel");
  check("reflects the new value onto the node", field.value === "Pavel");
  console.log("guardrails");
  let threw = "";
  try {
    new g.AllineButton({ txt: "typo" });
  } catch (e) {
    threw = e.message;
  }
  check("rejects an unknown prop by name", threw.includes("txt") && threw.includes("Available"));
  threw = "";
  try {
    title.add(button);
  } catch (e) {
    threw = e.message;
  }
  check("rejects children on a leaf component", threw.includes("cannot contain"));
  threw = "";
  try {
    button.onClick("not a function");
  } catch (e) {
    threw = e.message;
  }
  check("rejects a non-function handler", threw.includes("must be a function"));
  const bad = new g.AllineText("x");
  threw = "";
  try {
    bad.text = { toString() {
      return "x";
    } };
  } catch (e) {
    threw = e.message;
  }
  check("rejects a non-JSON prop value", threw.includes("plain JSON"));
  console.log("api calls");
  sent.length = 0;
  const p = A.Storage.set("k", "v");
  await flush2();
  const call2 = calls()[0];
  check("sends a granted call to the host", call2?.api === "Storage.set" && JSON.stringify(call2?.args) === '["k","v"]');
  toHost({ t: "result", id: call2.id, ok: true, value: void 0 });
  await p;
  check("resolves on the host result", true);
  const denied = await A.Contacts.getList().then(() => null, (e) => e);
  check("blocks an ungranted API before the wire", denied?.code === "permission_denied");
  check("names the manifest fix in the error", String(denied?.message).includes("alline.json"));
  const planned = await A.Payments.owns("pro").then(() => null, (e) => e);
  check("rejects a planned API", planned?.code === "unknown_api");
  sent.length = 0;
  const failing = A.Storage.get("k").then(() => null, (e) => e);
  await flush2();
  toHost({ t: "result", id: calls()[0].id, ok: false, error: { code: "failed", message: "disk full" } });
  const err = await failing;
  check("surfaces a host error with its code", err?.code === "failed" && err.message === "disk full");
  console.log("lifecycle");
  let paused = 0;
  A.on("pause", () => paused++);
  toHost({ t: "lifecycle", phase: "pause" });
  check("runs lifecycle handlers", paused === 1);
  sent.length = 0;
  const orphan = A.Storage.get("k").then(() => null, (e) => e);
  await flush2();
  toHost({ t: "lifecycle", phase: "stop" });
  const stopped = await orphan;
  check("rejects pending calls on stop", stopped?.code === "closed");
  console.log(failures ? `
${failures} check(s) failed` : "\nall checks passed");
  process.exit(failures ? 1 : 0);
}
run().catch((err) => {
  console.error(err);
  process.exit(1);
});
