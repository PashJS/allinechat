/**
 * Alline Mini App SDK — the guest-side UI tree.
 *
 * Mini App code manipulates `AllineNode`s; this module turns that into the patch
 * stream the host renders (see protocol.ts). Nothing here touches the DOM — that is
 * the host's job, and keeping the guest free of it is what lets the same Mini App
 * be painted by a DOM renderer today and a native one later.
 *
 * Patches are batched and flushed on a microtask, so a burst of property writes in
 * one function costs a single message and the user never sees a half-built frame:
 *
 *   button.text = 'Saving…'
 *   button.loading = true
 *   button.disabled = true      ─▶ one patch message, one repaint
 */

import { ROOT_NODE, isJsonSafe } from './protocol';
import type { NodeId, PatchOp } from './protocol';

/** Sends a batch of patches to the host. Installed by the bridge at startup. */
export type PatchSink = (ops: PatchOp[]) => void;

let sink: PatchSink | null = null;
let queue: PatchOp[] = [];
let flushScheduled = false;
let nextId: NodeId = 1; // 0 is the root

/** Every live node, so incoming events can be routed back to their handlers. */
const nodes = new Map<NodeId, AllineNode>();

export function installPatchSink(fn: PatchSink): void {
  sink = fn;
  // Anything queued during module init (a Mini App that builds UI at the top level,
  // before the handshake completes) is flushed now rather than dropped.
  if (queue.length) flush();
}

function schedule(): void {
  if (flushScheduled) return;
  flushScheduled = true;
  Promise.resolve().then(flush);
}

function flush(): void {
  flushScheduled = false;
  if (!queue.length || !sink) return;
  const ops = queue;
  queue = [];
  sink(ops);
}

function emit(op: PatchOp): void {
  queue.push(op);
  schedule();
}

/**
 * Base class for every Alline component. Developers never construct this directly
 * and never choose a `tag` — the registry does, which is what stops a Mini App from
 * asking Alline to draw something Alline did not agree to draw.
 */
export class AllineNode {
  /** @internal */ readonly _id: NodeId;
  /** @internal */ readonly _tag: string;
  /** @internal */ _parent: AllineNode | null = null;
  /** @internal */ _children: AllineNode[] = [];
  /** @internal */ _props: Record<string, unknown> = {};
  /** @internal */ _handlers = new Map<string, Set<(payload: any) => void>>();
  /**
   * @internal Events the host forwards whether or not the app subscribed,
   * because they carry state the node mirrors (a field's text, a footer's tab).
   * Without this, `field.value` only ever read back what the user typed in apps
   * that happened to call `onChange` — Clips read empty titles and links.
   */
  _synced = new Set<string>();
  /** @internal */ _destroyed = false;

  /**
   * @param tag   registry tag the host will render
   * @param bound when set, adopts a node that already exists on the host (only the
   *              root) instead of allocating and creating a new one
   */
  constructor(tag: string, bound?: NodeId) {
    this._id = bound ?? nextId++;
    this._tag = tag;
    nodes.set(this._id, this);
    if (bound === undefined) emit({ op: 'create', id: this._id, tag });
  }

  /** @internal Set a prop and patch it across. Undefined clears it. */
  _set(name: string, value: unknown): void {
    if (this._destroyed) return;
    // Identity is the wrong test for arrays and objects. The natural way to drive
    // a live chart is to push onto an array and reassign it — same reference,
    // new contents — and an `===` check skips every update after the first,
    // silently. Compare by value, and keep a COPY, so a later mutation of the
    // caller's array is still seen as a change (and so the guest cannot alter a
    // prop after the patch describing it has already gone out).
    const previous = this._props[name];
    const isComposite = value !== null && typeof value === 'object';
    if (!isComposite && previous === value) return;
    if (value !== undefined && !isJsonSafe(value)) {
      throw new TypeError(
        `Alline: "${name}" must be a plain JSON value (string, number, boolean, null, array or plain object). ` +
          `Functions, class instances and DOM objects cannot cross into Alline's renderer.`,
      );
    }
    if (isComposite) {
      const snapshot = JSON.parse(JSON.stringify(value));
      if (JSON.stringify(previous) === JSON.stringify(snapshot)) return;
      this._props[name] = snapshot;
      emit({ op: 'prop', id: this._id, name, value: snapshot });
      return;
    }
    this._props[name] = value;
    emit({ op: 'prop', id: this._id, name, value });
  }

  /** @internal */ _get(name: string): unknown {
    return this._props[name];
  }

  /**
   * Add children to the end. Only containers accept children; the registry decides
   * which, and the check happens here so the developer gets a clear error instead of
   * a silently missing element.
   */
  add(...children: AllineNode[]): this {
    for (const child of children) this.insertBefore(child, null);
    return this;
  }

  /** Insert `child` before `before` (or at the end when null). Moves it if it is
   *  already in the tree, matching how DOM insertion behaves. */
  insertBefore(child: AllineNode, before: AllineNode | null): this {
    if (this._destroyed) return this;
    if (child === this) throw new Error('Alline: a component cannot contain itself.');
    for (let p: AllineNode | null = this; p; p = p._parent) {
      if (p === child) throw new Error('Alline: cannot add a component to its own descendant.');
    }
    child._parent?._detachLocal(child);
    const at = before ? this._children.indexOf(before) : -1;
    if (at >= 0) this._children.splice(at, 0, child);
    else this._children.push(child);
    child._parent = this;
    emit({ op: 'insert', id: child._id, parent: this._id, before: before ? before._id : null });
    return this;
  }

  /** Remove a child from this node without destroying it — it can be added again. */
  removeChild(child: AllineNode): this {
    if (child._parent !== this) return this;
    this._detachLocal(child);
    // `detach`, not `remove`: this node object stays alive on the guest, so the host
    // must keep its counterpart alive too or a later re-insert would address a node
    // the host had already destroyed.
    emit({ op: 'detach', id: child._id });
    return this;
  }

  /** @internal Detach bookkeeping only; the caller emits the patch. */
  _detachLocal(child: AllineNode): void {
    const at = this._children.indexOf(child);
    if (at >= 0) this._children.splice(at, 1);
    child._parent = null;
  }

  /** Remove this node from its parent. */
  remove(): this {
    this._parent?.removeChild(this);
    return this;
  }

  /** Remove and destroy every child. */
  clear(): this {
    for (const child of [...this._children]) child.destroy();
    return this;
  }

  /**
   * Permanently destroy this node and its subtree. The ids are not reused, so a
   * stale reference in Mini App code becomes inert rather than silently addressing
   * whatever was allocated next.
   */
  destroy(): void {
    if (this._destroyed) return;
    for (const child of [...this._children]) child.destroy();
    this._parent?._detachLocal(this);
    this._destroyed = true;
    this._handlers.clear();
    nodes.delete(this._id);
    emit({ op: 'remove', id: this._id });
  }

  /** @internal Keep an event flowing from the host for the node's own state. */
  _keepInSync(event: string): void {
    if (this._synced.has(event)) return;
    this._synced.add(event);
    if (!this._handlers.has(event)) emit({ op: 'listen', id: this._id, event, on: true });
  }

  /** @internal Subscribe to an event, telling the host to start forwarding it. */
  _on(event: string, fn: (payload: any) => void): this {
    if (typeof fn !== 'function') throw new TypeError('Alline: event handler must be a function.');
    let set = this._handlers.get(event);
    if (!set) {
      set = new Set();
      this._handlers.set(event, set);
      if (!this._synced.has(event)) emit({ op: 'listen', id: this._id, event, on: true });
    }
    set.add(fn);
    return this;
  }

  /** @internal Unsubscribe. Omitting `fn` removes every handler for the event. */
  _off(event: string, fn?: (payload: any) => void): this {
    const set = this._handlers.get(event);
    if (!set) return this;
    if (fn) set.delete(fn);
    else set.clear();
    if (!set.size) {
      this._handlers.delete(event);
      // A synced event keeps flowing: the node still mirrors its state.
      if (!this._synced.has(event)) emit({ op: 'listen', id: this._id, event, on: false });
    }
    return this;
  }
}

/**
 * The root container. Exists on the host before the Mini App starts, so it is bound
 * rather than created — hence the direct field writes instead of `new AllineNode`.
 */
class RootNode extends AllineNode {
  constructor() {
    super('__root__', ROOT_NODE);
  }
  override destroy(): void {
    throw new Error('Alline: the root cannot be destroyed. Use Alline.UI.close() to close your Mini App.');
  }
}

export const root: AllineNode = new RootNode();

/**
 * Route an event from the host to its handlers.
 *
 * Handler exceptions are caught and reported rather than thrown, because a throw
 * here would unwind into the bridge's message loop and take down the whole Mini App
 * over one bad click handler.
 */
export function dispatchEvent(id: NodeId, event: string, payload?: Record<string, unknown>): void {
  const node = nodes.get(id);
  if (!node) return; // destroyed between the user's tap and the message arriving

  // A field's `change` carries the new text; reflect it into the node's own state so
  // reading `field.value` after a change returns what the user actually typed. This
  // happens BEFORE the handler check: most apps read `.value` on a button press and
  // never subscribe to the field at all.
  if (payload && typeof payload.value !== 'undefined') node._props.value = payload.value;
  if (payload && typeof payload.selected === 'number') node._props.selected = payload.selected;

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

/** Installed by the bridge; lets uncaught handler errors reach the developer's
 *  console and Alline Dev instead of vanishing. */
let errorReporter: ((err: unknown, where: string) => void) | null = null;

export function installErrorReporter(fn: (err: unknown, where: string) => void): void {
  errorReporter = fn;
}

export function reportUncaught(err: unknown, where: string): void {
  if (errorReporter) errorReporter(err, where);
  else console.error(`[Alline] uncaught error in ${where}:`, err);
}

/** @internal Test/preview seam: drop all state between runs. */
export function _resetTree(): void {
  nodes.clear();
  queue = [];
  nextId = 1;
  nodes.set(ROOT_NODE, root);
}
