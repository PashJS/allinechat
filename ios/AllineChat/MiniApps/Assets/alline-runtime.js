"use strict";
var AllineRuntime = (() => {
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

  // runtime/src/index.ts
  var src_exports = {};
  __export(src_exports, {
    MiniAppHost: () => MiniAppHost,
    createNativeAdapter: () => createNativeAdapter,
    launchMiniApp: () => launchMiniApp,
    launchNative: () => launchNative,
    startHeadless: () => startHeadless
  });

  // sdk/src/registry.ts
  var SDK_VERSION = "0.1.0";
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
  function isPermissionId(v) {
    return typeof v === "string" && Object.prototype.hasOwnProperty.call(PERMISSIONS, v);
  }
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
  function permissionTable() {
    const out = {};
    for (const a of APIS) if (!a.planned) out[a.name] = a.permission;
    return out;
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
        { name: "muted", type: "boolean", optional: true, doc: "Show in Alline's secondary text colour." },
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
  function findComponentByTag(tag) {
    return COMPONENT_BY_TAG.get(tag);
  }
  function allowedProps(tag) {
    return findComponentByTag(tag)?.props.map((p) => p.name) ?? [];
  }

  // sdk/src/protocol.ts
  var ROOT_NODE = 0;
  function isGuestMessage(v) {
    if (!v || typeof v !== "object") return false;
    const m = v;
    switch (m.t) {
      case "ready":
        return typeof m.sdk === "string";
      case "patch":
        return Array.isArray(m.ops) && m.ops.every(isPatchOp);
      case "call":
        return typeof m.id === "number" && typeof m.api === "string" && Array.isArray(m.args);
      default:
        return false;
    }
  }
  function isNodeId(v) {
    return typeof v === "number" && Number.isInteger(v) && v >= 0;
  }
  function isPatchOp(v) {
    if (!v || typeof v !== "object") return false;
    const o = v;
    switch (o.op) {
      case "create":
        return isNodeId(o.id) && typeof o.tag === "string";
      case "prop":
        return isNodeId(o.id) && typeof o.name === "string";
      case "insert":
        return isNodeId(o.id) && isNodeId(o.parent) && (o.before === null || isNodeId(o.before));
      case "remove":
      case "detach":
        return isNodeId(o.id);
      case "listen":
        return isNodeId(o.id) && typeof o.event === "string" && typeof o.on === "boolean";
      default:
        return false;
    }
  }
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

  // runtime/src/renderer.ts
  var Renderer = class {
    constructor(mount, cb) {
      this.nodes = /* @__PURE__ */ new Map();
      this.cb = cb;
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
    /**
     * Apply a batch atomically.
     *
     * Ops are validated up front, before anything is mutated, so a batch containing
     * one bad op leaves the tree exactly as it was rather than half-applied — the
     * guest's model and the host's must not diverge (protocol.ts).
     */
    apply(ops) {
      this.validate(ops);
      for (const op of ops) this.exec(op);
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
    validate(ops) {
      const tags = /* @__PURE__ */ new Map();
      for (const [id, node] of this.nodes) tags.set(id, node.tag);
      for (const op of ops) {
        switch (op.op) {
          case "create": {
            if (tags.has(op.id)) throw new Error(`node ${op.id} already exists`);
            const def = findComponentByTag(op.tag);
            if (!def || def.planned) throw new Error(`unknown component tag "${op.tag}"`);
            tags.set(op.id, op.tag);
            break;
          }
          case "insert": {
            if (!tags.has(op.id)) throw new Error(`insert of unknown node ${op.id}`);
            const parentTag = tags.get(op.parent);
            if (parentTag === void 0) throw new Error(`insert into unknown parent ${op.parent}`);
            if (parentTag !== "__root__" && !findComponentByTag(parentTag)?.container) {
              throw new Error(`${parentTag} cannot contain children`);
            }
            break;
          }
          case "remove":
            tags.delete(op.id);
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
            this.remove(op.id);
            break;
          case "detach": {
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
      if (node.parent !== null) this.detach(node);
      const beforeNode = before !== null ? this.nodes.get(before) : null;
      parent.content.insertBefore(node.el, beforeNode ? beforeNode.el : null);
      const at = beforeNode ? parent.children.indexOf(beforeNode.id) : -1;
      if (at >= 0) parent.children.splice(at, 0, id);
      else parent.children.push(id);
      node.parent = parentId;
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
      this.detach(node);
      this.nodes.delete(id);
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
        this.cb.onEvent(id, event, payload);
      };
      node.listeners.set(event, fn);
      target.addEventListener(domEvent(node.tag, event), fn);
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
        const svg = document.createElementNS(SVG_NS, "svg");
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
      case "modal": {
        const wrap = el("div", "am-modal");
        const sheet = el("div", "am-modal-sheet");
        const title = el("h2", "am-modal-title");
        title.hidden = true;
        const body = el("div", "am-modal-body");
        const grip = el("div", "am-modal-grip");
        sheet.append(grip, title, body);
        wrap.append(sheet);
        wrap.hidden = true;
        return { el: wrap, content: body, defaults: { open: false } };
      }
      case "back": {
        const node = el("button", "am-back");
        node.type = "button";
        node.setAttribute("aria-label", "Back");
        return { el: node, content: node, defaults: { visible: true } };
      }
      case "spacer": {
        const node = el("div", "am-spacer");
        return { el: node, content: node, defaults: {} };
      }
      default:
        throw new Error(`no renderer for tag "${tag}"`);
    }
  }
  var TEXT_STYLES = /* @__PURE__ */ new Set(["title", "heading", "body", "caption"]);
  var BUTTON_STYLES = /* @__PURE__ */ new Set(["primary", "secondary", "destructive"]);
  var SHAPES = /* @__PURE__ */ new Set(["square", "rounded", "circle"]);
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
      return null;
    } catch {
      return null;
    }
  }
  function applyProps(node) {
    const p = node.props;
    const { el: root, content } = node;
    switch (node.tag) {
      case "text": {
        content.textContent = str(p.text);
        content.dataset.style = oneOf(p.style, TEXT_STYLES, "body");
        content.dataset.align = oneOf(p.align, ALIGN, "start");
        content.classList.toggle("am-muted", bool(p.muted));
        content.classList.toggle("am-following", bool(p.following));
        break;
      }
      case "button": {
        const btn = content;
        btn.textContent = str(p.text);
        btn.dataset.style = oneOf(p.style, BUTTON_STYLES, "primary");
        btn.disabled = bool(p.disabled) || bool(p.loading);
        btn.classList.toggle("am-loading", bool(p.loading));
        btn.setAttribute("aria-busy", String(bool(p.loading)));
        break;
      }
      case "field": {
        const label = root.querySelector(".am-field-label");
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
      case "image": {
        const img = content;
        const src = assetUrl(p.src);
        if (src) img.src = src;
        else img.removeAttribute("src");
        img.alt = str(p.alt);
        img.dataset.shape = oneOf(p.shape, SHAPES, "rounded");
        img.dataset.fit = oneOf(p.fit, FITS, "cover");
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
        const title = root.querySelector(".am-card-title");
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
        break;
      }
      case "modal": {
        const title = root.querySelector(".am-modal-title");
        const text = str(p.title);
        title.textContent = text;
        title.hidden = !text;
        const open = bool(p.open);
        root.hidden = !open;
        root.classList.toggle("am-open", open);
        break;
      }
      case "back": {
        root.hidden = p.visible === false;
        break;
      }
      case "spacer": {
        if (typeof p.size === "number") {
          root.style.flex = "0 0 auto";
          root.style.minHeight = `calc(var(--am-unit) * ${clampUnit(p.size, 0)})`;
          root.style.minWidth = `calc(var(--am-unit) * ${clampUnit(p.size, 0)})`;
        } else {
          root.style.flex = "1 1 auto";
          root.style.minHeight = "";
          root.style.minWidth = "";
        }
        break;
      }
    }
  }
  function clampUnit(v, fallback) {
    const n = typeof v === "number" && Number.isFinite(v) ? v : fallback;
    return Math.max(0, Math.min(24, n));
  }
  function eventTarget(node) {
    return node.tag === "modal" ? node.el : node.content;
  }
  var SVG_NS = "http://www.w3.org/2000/svg";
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
  function drawChart(root, p, immediate = false) {
    const host = root;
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
      paintChart(root, p, target);
      return;
    }
    const from = target.map((_, i) => state.values[i] !== void 0 ? state.values[i] : state.values[state.values.length - 1] ?? target[i]);
    paintChart(root, p, from);
    const start = Date.now();
    const DURATION = 320;
    const step = () => {
      const t = Math.min(1, (Date.now() - start) / DURATION);
      const k = easeOut(t);
      paintChart(root, p, target.map((v, i) => from[i] + (v - from[i]) * k));
      if (t < 1) state.raf = raf(step);
      else {
        state.raf = 0;
        state.values = target.slice();
      }
    };
    state.raf = raf(step);
  }
  function paintChart(root, p, values) {
    const labels = Array.isArray(p.labels) ? p.labels.map((l) => str(l)) : [];
    const type = oneOf(p.type, CHART_TYPES, "line");
    const color = oneOf(p.color, CHART_COLORS, "blue");
    const unit = str(p.unit);
    root.dataset.color = color;
    root.dataset.type = type;
    const titleEl = root.querySelector(".am-chart-title");
    const titleText = str(p.title);
    titleEl.textContent = titleText;
    titleEl.hidden = !titleText;
    const captionEl = root.querySelector(".am-chart-caption");
    const captionText = str(p.caption);
    captionEl.textContent = captionText;
    captionEl.hidden = !captionText;
    const svg = root.querySelector("svg");
    const axisEl = root.querySelector(".am-chart-axis");
    const tip = root.querySelector(".am-chart-tip");
    svg.replaceChildren();
    axisEl.replaceChildren();
    tip.hidden = true;
    if (!values.length) {
      svg.setAttribute("aria-label", titleText || "Chart");
      root.classList.add("am-chart-empty");
      return;
    }
    root.classList.remove("am-chart-empty");
    const plotEl = root.querySelector(".am-chart-plot");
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
      const n = document.createElementNS(SVG_NS, tag);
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
    const head = root.querySelector(".am-chart-head");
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
      const plotBox = root.querySelector(".am-chart-plot").getBoundingClientRect();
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
    if (node.tag === "dropdown" && event === "select") {
      const item = e.target?.closest?.(".am-dd-item");
      if (!item || !node.el.contains(item)) return null;
      const index = Number(item.dataset.index);
      if (!Number.isFinite(index)) return null;
      node.el._amClose?.();
      return { selected: index };
    }
    if (node.tag === "modal" && event === "close") {
      if (e.target !== node.el) return null;
      return {};
    }
    return {};
  }

  // runtime/src/host.ts
  var PERMISSION_TABLE = permissionTable();
  var RATE_WINDOW_MS = 1e4;
  var RATE_MAX_CALLS = 300;
  var MiniAppHost = class {
    constructor(opts) {
      /** Permissions the user has answered for this session, so a Mini App cannot
       *  re-prompt after a "no" until the user reopens it. */
      this.answered = /* @__PURE__ */ new Map();
      this.callTimes = [];
      this.started = false;
      this.stopped = false;
      this.manifest = opts.manifest;
      this.adapter = opts.adapter;
      this.frame = opts.frame;
      this.declared = new Set(
        // Defensive: a manifest permission the registry does not know is dropped, not
        // honoured. Prevents a stale approved manifest from outliving a removed API.
        opts.manifest.permissions.filter(isPermissionId)
      );
      this.renderer = new Renderer(opts.mount, {
        onEvent: (node, event, payload) => this.send({ t: "event", node, event, payload }),
        onError: (err, where) => this.adapter.onError?.(err, where)
      });
      this.onWindowMessage = this.onWindowMessage.bind(this);
      window.addEventListener("message", this.onWindowMessage);
    }
    // ─── Transport ─────────────────────────────────────────────────────────────
    onWindowMessage(e) {
      if (this.stopped || e.source !== this.frame.contentWindow) return;
      if (!isGuestMessage(e.data)) {
        this.fault("malformed message from Mini App");
        return;
      }
      this.handle(e.data);
    }
    send(msg) {
      if (this.stopped) return;
      this.frame.contentWindow?.postMessage(msg, "*");
    }
    // ─── Message handling ──────────────────────────────────────────────────────
    handle(msg) {
      switch (msg.t) {
        case "ready":
          this.onReady(msg.sdk);
          break;
        case "patch":
          this.onPatch(msg.ops);
          break;
        case "call":
          void this.onCall(msg.id, msg.api, msg.args);
          break;
      }
    }
    onReady(sdk) {
      if (this.started) return;
      this.started = true;
      if (major(sdk) !== major(SDK_VERSION)) {
        this.fault(`Mini App targets Alline SDK ${sdk}, this Alline supports ${SDK_VERSION}`);
        return;
      }
      this.send({
        t: "init",
        // Only permissions that are BOTH declared in the approved manifest AND
        // currently granted. The guest uses this to hide UI; it is not authorization.
        granted: [...this.declared].filter((p) => this.adapter.isGranted(p)),
        context: {
          theme: this.adapter.theme,
          language: this.adapter.language,
          platform: this.adapter.platform,
          insets: this.adapter.insets
        }
      });
    }
    onPatch(ops) {
      if (!this.started) return;
      try {
        this.renderer.apply(ops);
      } catch (err) {
        this.fault(err instanceof Error ? err.message : "invalid UI update");
      }
    }
    async onCall(id, api, args) {
      const reply = (ok, value, error) => this.send({ t: "result", id, ok, value, error });
      if (!this.rateOk()) {
        reply(false, void 0, { code: "rate_limited", message: "Too many Alline calls. Slow down." });
        return;
      }
      if (!Object.prototype.hasOwnProperty.call(PERMISSION_TABLE, api)) {
        reply(false, void 0, { code: "unknown_api", message: `Alline.${api} does not exist in SDK ${SDK_VERSION}.` });
        return;
      }
      if (!args.every((a) => isJsonSafe(a))) {
        reply(false, void 0, { code: "invalid_args", message: `Alline.${api}: arguments must be plain JSON values.` });
        return;
      }
      const needed = PERMISSION_TABLE[api];
      if (needed) {
        if (!this.declared.has(needed)) {
          reply(false, void 0, {
            code: "permission_not_declared",
            message: `Alline.${api} needs the "${needed}" permission, which this Mini App did not declare.`
          });
          return;
        }
        const ok = await this.ensureGranted(needed);
        if (!ok) {
          reply(false, void 0, {
            code: "permission_denied",
            message: `The user did not allow "${needed}".`
          });
          return;
        }
      }
      try {
        const value = await this.adapter.invoke(api, args);
        if (this.stopped) return;
        if (!isJsonSafe(value)) {
          this.adapter.onError?.(new Error(`adapter returned non-JSON value from ${api}`), "host.invoke");
          reply(false, void 0, { code: "failed", message: `Alline.${api} failed.` });
          return;
        }
        reply(true, value);
      } catch (err) {
        if (this.stopped) return;
        const tagged = err?.code;
        const code = err instanceof Error && tagged ? tagged : "failed";
        reply(false, void 0, { code, message: err instanceof Error ? err.message : `Alline.${api} failed.` });
      }
    }
    /** Ask once per session, then remember the answer. */
    async ensureGranted(permission) {
      if (this.adapter.isGranted(permission)) return true;
      const prior = this.answered.get(permission);
      if (prior !== void 0) return prior;
      const granted = await this.adapter.requestPermission(permission);
      this.answered.set(permission, granted);
      return granted;
    }
    rateOk() {
      const now = Date.now();
      const cutoff = now - RATE_WINDOW_MS;
      this.callTimes = this.callTimes.filter((t) => t > cutoff);
      if (this.callTimes.length >= RATE_MAX_CALLS) return false;
      this.callTimes.push(now);
      return true;
    }
    // ─── Lifecycle ─────────────────────────────────────────────────────────────
    pause() {
      this.send({ t: "lifecycle", phase: "pause" });
    }
    resume() {
      this.send({ t: "lifecycle", phase: "resume" });
    }
    /** A protocol violation. Stops the Mini App — a guest that is off-protocol is
     *  either tampered with or badly version-mismatched, and neither is recoverable. */
    fault(reason) {
      this.adapter.onError?.(new Error(reason), "miniapp.protocol");
      this.stop();
    }
    stop() {
      if (this.stopped) return;
      this.send({ t: "lifecycle", phase: "stop" });
      this.stopped = true;
      window.removeEventListener("message", this.onWindowMessage);
      this.renderer.destroy();
      this.frame.remove();
      this.adapter.onClose?.();
    }
  };
  function major(v) {
    return v.split(".")[0] ?? "";
  }

  // runtime/src/index.ts
  var GUEST_CSP = [
    "default-src 'none'",
    "script-src 'unsafe-inline'",
    "style-src 'unsafe-inline'",
    "img-src data: blob:",
    "font-src data:",
    "form-action 'none'",
    "base-uri 'none'",
    "frame-src 'none'",
    // a Mini App cannot nest another frame
    "child-src 'none'",
    "worker-src 'none'"
    // no worker to smuggle a second execution context into
  ].join("; ");
  function guestDocument(sdkBundle, bundle) {
    const safe = (js) => js.replace(/<\/script/gi, "<\\/script");
    return `<!doctype html>
<html>
<head>
<meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="${GUEST_CSP}">
</head>
<body>
<script>${safe(sdkBundle)}<\/script>
<script>
try {
  ${safe(bundle)}
} catch (err) {
  console.error('[Alline] Mini App failed to start:', err);
}
<\/script>
</body>
</html>`;
  }
  function launchMiniApp(opts) {
    const { manifest, bundle, sdkBundle, adapter, container } = opts;
    container.replaceChildren();
    const mount = document.createElement("div");
    mount.className = "am-root";
    mount.dataset.theme = adapter.theme;
    mount.style.setProperty("--am-inset-top", `${adapter.insets.top}px`);
    mount.style.setProperty("--am-inset-bottom", `${adapter.insets.bottom}px`);
    container.append(mount);
    const frame = document.createElement("iframe");
    frame.setAttribute("sandbox", "allow-scripts");
    frame.setAttribute("title", manifest.name);
    frame.setAttribute("aria-hidden", "true");
    frame.style.cssText = "position:absolute;width:0;height:0;border:0;visibility:hidden";
    frame.srcdoc = guestDocument(sdkBundle, bundle);
    container.append(frame);
    const host = new MiniAppHost({ manifest, adapter, mount, frame });
    return {
      host,
      stop() {
        host.stop();
        mount.remove();
      }
    };
  }
  function createNativeAdapter() {
    const native = window.AllineNative;
    if (!native) throw new Error("[Alline] no native bridge on this WebView.");
    const ctx = JSON.parse(native.context());
    let nextRequest = 1;
    const waiting = /* @__PURE__ */ new Map();
    window.__allineResolve = (requestId, ok, json) => {
      const w = waiting.get(requestId);
      if (!w) return;
      waiting.delete(requestId);
      let payload;
      try {
        payload = json ? JSON.parse(json) : void 0;
      } catch {
        w.reject(new Error("Alline returned a malformed response."));
        return;
      }
      if (ok) w.resolve(payload);
      else {
        const e = payload;
        const err = new Error(e?.message ?? "Alline call failed.");
        err.code = e?.code ?? "failed";
        w.reject(err);
      }
    };
    const request = (send) => new Promise((resolve, reject) => {
      const id = nextRequest++;
      waiting.set(id, { resolve, reject });
      try {
        send(id);
      } catch (err) {
        waiting.delete(id);
        reject(err);
      }
    });
    return {
      platform: ctx.platform,
      theme: ctx.theme,
      language: ctx.language,
      insets: ctx.insets,
      invoke: (api, args) => request((id) => native.invoke(id, api, JSON.stringify(args))),
      isGranted: (permission) => native.isGranted(permission),
      requestPermission: (permission) => request((id) => native.requestPermission(id, permission)),
      onClose: () => native.close(),
      onError: (err, where) => console.error(`[Alline] ${where}:`, err)
    };
  }
  function launchNative(container) {
    const native = window.AllineNative;
    if (!native) throw new Error("[Alline] no native bridge on this WebView.");
    return launchMiniApp({
      manifest: JSON.parse(native.manifest()),
      bundle: native.appBundle(),
      sdkBundle: native.sdkBundle(),
      adapter: createNativeAdapter(),
      container
    });
  }
  function startHeadless() {
    const render = window.AllineRender;
    const native = window.AllineNative;
    if (!render || !native) throw new Error("[Alline] no native bridge on this WebView.");
    const frame = document.createElement("iframe");
    frame.setAttribute("sandbox", "allow-scripts");
    frame.style.cssText = "position:absolute;width:0;height:0;border:0;visibility:hidden";
    frame.srcdoc = guestDocument(native.sdkBundle(), native.appBundle());
    document.body.append(frame);
    const post = (msg) => frame.contentWindow?.postMessage(msg, "*");
    window.addEventListener("message", (e) => {
      if (e.source !== frame.contentWindow) return;
      const msg = e.data;
      if (!isGuestMessage(msg)) {
        render.fault("malformed message from Mini App");
        return;
      }
      switch (msg.t) {
        case "ready":
          render.ready(msg.sdk);
          break;
        case "patch":
          render.patch(JSON.stringify(msg.ops));
          break;
        case "call":
          render.call(msg.id, msg.api, JSON.stringify(msg.args));
          break;
      }
    });
    window.__allineInit = (json) => post({ t: "init", ...JSON.parse(json) });
    window.__allineEvent = (nodeId, event, payloadJson) => post({ t: "event", node: nodeId, event, payload: payloadJson ? JSON.parse(payloadJson) : {} });
    window.__allineLifecycle = (phase) => post({ t: "lifecycle", phase });
    window.__allineResolve = (requestId, ok, json) => {
      const payload = typeof json === "string" ? json ? JSON.parse(json) : void 0 : json;
      post(ok ? { t: "result", id: requestId, ok: true, value: payload } : { t: "result", id: requestId, ok: false, error: payload });
    };
    window.__allineStop = () => frame.remove();
  }
  return __toCommonJS(src_exports);
})();
