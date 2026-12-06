"use strict";

// sdk/src/registry.ts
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
    note: "Alline shows the chat picker. The Mini App never learns which chats exist unless the user picks one.",
    planned: true
  },
  {
    name: "Media.pickImage",
    permission: "media",
    since: "0.2.0",
    params: [{ name: "options", type: "AllinePickOptions", optional: true, doc: "Selection limits." }],
    returns: "AllineMediaFile[]",
    summary: "Let the user pick photos for this Mini App.",
    note: "Alline shows the picker; the Mini App only receives what the user chose.",
    planned: true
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
export interface AllineShareContent { text?: string; image?: string; }
export interface AllinePickOptions { max?: number; }
export interface AllineMediaFile { url: string; width: number; height: number; }
`.trim();
var API_BY_NAME = new Map(APIS.map((a) => [a.name, a]));
function declarablePermissions() {
  const used = /* @__PURE__ */ new Set();
  for (const a of APIS) if (!a.planned && a.permission) used.add(a.permission);
  return PERMISSION_IDS.filter((p) => used.has(p));
}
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
      { name: "muted", type: "boolean", optional: true, doc: "Show in Alline's secondary text colour." }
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
      { name: "text", type: "string", doc: "Button label." },
      { name: "style", type: "'primary' | 'secondary' | 'destructive'", optional: true, doc: 'Which Alline button style to use. Defaults to "primary".' },
      { name: "disabled", type: "boolean", optional: true, doc: "Whether the button can be pressed." },
      { name: "loading", type: "boolean", optional: true, doc: "Show Alline's loading indicator inside the button." }
    ],
    events: [{ name: "click", doc: "The user pressed the button." }]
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
      { name: "disabled", type: "boolean", optional: true, doc: "Whether the field can be edited." }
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
      { name: "src", type: "string", doc: "An asset packaged with your Mini App, or an Alline URL." },
      { name: "alt", type: "string", optional: true, doc: "Description for screen readers." },
      { name: "shape", type: "'square' | 'rounded' | 'circle'", optional: true, doc: 'How Alline clips the image. Defaults to "rounded".' },
      { name: "fit", type: "'cover' | 'contain'", optional: true, doc: "How the image fills its box." }
    ],
    events: []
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
    events: []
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
      { name: "justify", type: "'start' | 'center' | 'end' | 'between'", optional: true, doc: "How spare vertical space is distributed." }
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
      { name: "open", type: "boolean", optional: true, doc: "Whether the sheet is showing." }
    ],
    events: [{ name: "close", doc: "The user dismissed the sheet." }]
  },
  {
    name: "AllineBackButton",
    tag: "back",
    since: "0.1.0",
    summary: "Alline's own back control, placed where that platform puts back.",
    props: [{ name: "visible", type: "boolean", optional: true, doc: "Whether the control is showing." }],
    events: [{ name: "click", doc: "The user went back." }]
  },
  {
    name: "AllineSpacer",
    tag: "spacer",
    since: "0.1.0",
    summary: "Flexible empty space that pushes siblings apart.",
    props: [{ name: "size", type: "number", optional: true, doc: "Fixed size in Alline spacing units. Omit to expand." }],
    events: []
  }
];
var COMPONENT_BY_NAME = new Map(COMPONENTS.map((c) => [c.name, c]));
var COMPONENT_BY_TAG = new Map(COMPONENTS.map((c) => [c.tag, c]));

// tools/_reg.ts
var live = APIS.filter((a) => !a.planned);
console.log("components      :", COMPONENTS.length, "(planned:", COMPONENTS.filter((c) => c.planned).length + ")");
console.log("APIs live       :", live.length, " planned:", APIS.length - live.length);
console.log("permissions defd:", PERMISSION_IDS.length, "\u2192", PERMISSION_IDS.join(", "));
console.log("declarable now  :", declarablePermissions().join(", "));
console.log("live API names  :", live.map((a) => a.name).join(", "));
