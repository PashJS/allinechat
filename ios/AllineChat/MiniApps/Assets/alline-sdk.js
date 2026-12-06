"use strict";
(() => {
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
    /** @internal Subscribe to an event, telling the host to start forwarding it. */
    _on(event, fn) {
      if (typeof fn !== "function") throw new TypeError("Alline: event handler must be a function.");
      let set = this._handlers.get(event);
      if (!set) {
        set = /* @__PURE__ */ new Set();
        this._handlers.set(event, set);
        emit({ op: "listen", id: this._id, event, on: true });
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
        emit({ op: "listen", id: this._id, event, on: false });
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
    const set = node._handlers.get(event);
    if (!set || !set.size) return;
    if (payload && typeof payload.value !== "undefined") node._props.value = payload.value;
    if (payload && typeof payload.selected === "number") node._props.selected = payload.selected;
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
    class Component extends AllineNode {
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
      }
    }
    Component.componentName = def.name;
    Component.tag = def.tag;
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
  var closed = false;
  var CALL_TIMEOUT_MS = 12e4;
  function installCallSink(fn) {
    sink2 = fn;
  }
  function setGranted(permissions) {
    granted = new Set(permissions);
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
    if (def.permission && !granted.has(def.permission)) {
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
      (out[ns] ?? (out[ns] = {}))[fn] = (...args) => call(def, args);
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
      /** Listen for 'pause', 'resume' or 'stop'. Save state on 'pause'. */
      on(event, fn) {
        lifecycleHandlers[event]?.add(fn);
      },
      off(event, fn) {
        lifecycleHandlers[event]?.delete(fn);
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
        resolveReady();
        break;
      case "result":
        resolveCall(msg.id, msg.ok, msg.value, msg.error);
        break;
      case "event":
        dispatchEvent(msg.node, msg.event, msg.payload);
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
  function startInFrame() {
    const parent = globalThis.parent;
    if (!parent || parent === globalThis) {
      throw new Error("[Alline] the Mini App SDK must run inside an Alline host.");
    }
    const onHostMessage = start((msg) => parent.postMessage(msg, "*"));
    globalThis.addEventListener("message", (e) => {
      if (e.source !== parent) return;
      onHostMessage(e.data);
    });
  }

  // sdk/src/entry.ts
  startInFrame();
})();
