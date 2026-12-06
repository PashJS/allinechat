/**
 * Alline Mini App SDK — the guest↔host wire protocol.
 *
 * The Mini App never touches the DOM or a native widget. It builds a UI tree and
 * emits a stream of patches; the host decides how to paint them (ALLINE_DEV_PLAN.md
 * §2.1). Everything crossing the sandbox boundary is one of the messages below, and
 * everything is plain JSON — no functions, no DOM nodes, no object identity.
 *
 *   guest (Mini App JS, sandboxed)          host (Alline client)
 *   ─────────────────────────────           ────────────────────
 *   ready  ──────────────────────────────▶  create the surface
 *          ◀────────────────────────────── init (user context, permissions)
 *   patch  ──────────────────────────────▶  render
 *   call   ──────────────────────────────▶  check permission, execute
 *          ◀────────────────────────────── result
 *          ◀────────────────────────────── event (user interaction)
 *          ◀────────────────────────────── lifecycle
 *
 * The indirection is the point: because the wire carries a serialized tree rather
 * than DOM calls, a native Compose/SwiftUI renderer can replace the DOM one later
 * without changing a single published Mini App.
 */

import type { PermissionId } from './registry';

/** Node handle. Allocated by the guest, opaque to the host. 0 is always the root. */
export type NodeId = number;

export const ROOT_NODE: NodeId = 0;

// ─── Patches (guest → host) ──────────────────────────────────────────────────
//
// Ordering matters: the host applies ops in array order, and a batch is applied
// atomically so the user never sees a half-built frame.

export type PatchOp =
  /** Allocate a node. `tag` must be in registry.allowedTags(); the host rejects the
   *  whole batch otherwise rather than skipping the op — a bundle asking for an
   *  unknown tag is tampered with or version-mismatched, and partially applying it
   *  would leave the tree in a state the guest does not believe in. */
  | { op: 'create'; id: NodeId; tag: string }
  /** Set one prop. `value` must be JSON-safe; the host drops props the component
   *  does not declare (registry.allowedProps). */
  | { op: 'prop'; id: NodeId; name: string; value: unknown }
  /** Attach `id` under `parent`, before sibling `before` (null = append). Also used
   *  to move an existing node — the host detaches it from its old parent first. */
  | { op: 'insert'; id: NodeId; parent: NodeId; before: NodeId | null }
  /** Detach and destroy `id` and its subtree. The id is never valid again. */
  | { op: 'remove'; id: NodeId }
  /** Detach `id` from its parent but keep it alive, so it can be inserted again.
   *  Distinct from `remove` because the guest keeps the node object either way —
   *  if the host destroyed on both, re-adding a detached node would address a node
   *  the host had already forgotten. */
  | { op: 'detach'; id: NodeId }
  /** Subscribe/unsubscribe an event. The host only forwards events that were asked
   *  for, so an idle Mini App costs nothing across the bridge. */
  | { op: 'listen'; id: NodeId; event: string; on: boolean };

// ─── Guest → host messages ───────────────────────────────────────────────────

export interface ReadyMessage {
  t: 'ready';
  /** SDK version the bundle was built against. The host refuses a bundle whose
   *  major version it cannot render, rather than failing later in strange ways. */
  sdk: string;
}

export interface PatchMessage {
  t: 'patch';
  ops: PatchOp[];
}

export interface CallMessage {
  t: 'call';
  /** Guest-allocated, monotonic. Correlates with the matching ResultMessage. */
  id: number;
  /** Dotted API name, e.g. `Contacts.getList`. */
  api: string;
  args: unknown[];
}

export type GuestMessage = ReadyMessage | PatchMessage | CallMessage;

// ─── Host → guest messages ───────────────────────────────────────────────────

export interface InitMessage {
  t: 'init';
  /**
   * Permissions the approved manifest declared.
   *
   * Distinct from `granted`: this is what the Mini App is ALLOWED to ask for,
   * which is a fact about the manifest, while `granted` is what the user has
   * said yes to so far. The SDK needs both to tell a developer's missing
   * manifest entry apart from a prompt that simply has not happened yet.
   */
  declared?: PermissionId[];
  /** Permissions actually granted — the manifest asks, the user decides, this is the
   *  answer. The guest may use it to hide UI it cannot support, but must never treat
   *  it as authorization: the host re-checks every call regardless. */
  granted: PermissionId[];
  /** Non-sensitive context handed over up front so a Mini App can draw its first
   *  frame without a round trip. */
  context: {
    theme: 'light' | 'dark';
    language: string;
    platform: 'android' | 'ios' | 'web' | 'windows' | 'preview';
    /** Safe-area insets in CSS pixels, so a Mini App can sit under system chrome
     *  without knowing anything about the device. */
    insets: { top: number; bottom: number; left: number; right: number };
  };
}

export interface ResultMessage {
  t: 'result';
  /** Matches CallMessage.id. */
  id: number;
  ok: boolean;
  /** Present when ok. */
  value?: unknown;
  /** Present when !ok. */
  error?: { code: ErrorCode; message: string };
}

export interface EventMessage {
  t: 'event';
  node: NodeId;
  event: string;
  /** Event-specific data, e.g. `{ value: "typed text" }` for a field's change. */
  payload?: Record<string, unknown>;
}

export interface LifecycleMessage {
  t: 'lifecycle';
  phase: 'pause' | 'resume' | 'stop';
}

/** The player changed (Alline.Music): what is loaded, whether it plays, or the mini player was tapped. */
export interface MusicMessage {
  t: 'music';
  state: Record<string, unknown>;
}

export type HostMessage = InitMessage | ResultMessage | EventMessage | LifecycleMessage | MusicMessage;

// ─── Errors ──────────────────────────────────────────────────────────────────

export type ErrorCode =
  /** The API does not exist in this SDK version, or is still `planned`. */
  | 'unknown_api'
  /** The manifest never declared the permission this API needs. A publish-time
   *  validator should have caught it, but the runtime is what actually enforces. */
  | 'permission_not_declared'
  /** Declared, but the user said no (or revoked it later). */
  | 'permission_denied'
  /** Arguments failed validation at the boundary. */
  | 'invalid_args'
  /** The host tried and failed — network, storage full, cancelled by the user. */
  | 'failed'
  /** Too many calls too quickly. */
  | 'rate_limited'
  /** The Mini App is stopping and will not service further calls. */
  | 'closed';

/** Error surfaced to Mini App code. Carries a machine-readable `code` so developers
 *  can branch on it instead of matching on message text. */
export class AllineError extends Error {
  readonly code: ErrorCode;
  constructor(code: ErrorCode, message: string) {
    super(message);
    this.name = 'AllineError';
    this.code = code;
  }
}

// ─── Validation ──────────────────────────────────────────────────────────────
//
// The host must treat everything arriving from the guest as hostile: the sandbox
// stops a Mini App from reaching the system, but nothing stops it from sending
// malformed or malicious messages across the one channel it does have.

export function isGuestMessage(v: unknown): v is GuestMessage {
  if (!v || typeof v !== 'object') return false;
  const m = v as Record<string, unknown>;
  switch (m.t) {
    case 'ready':
      return typeof m.sdk === 'string';
    case 'patch':
      return Array.isArray(m.ops) && m.ops.every(isPatchOp);
    case 'call':
      return typeof m.id === 'number' && typeof m.api === 'string' && Array.isArray(m.args);
    default:
      return false;
  }
}

function isNodeId(v: unknown): v is NodeId {
  return typeof v === 'number' && Number.isInteger(v) && v >= 0;
}

export function isPatchOp(v: unknown): v is PatchOp {
  if (!v || typeof v !== 'object') return false;
  const o = v as Record<string, unknown>;
  switch (o.op) {
    case 'create':
      return isNodeId(o.id) && typeof o.tag === 'string';
    case 'prop':
      return isNodeId(o.id) && typeof o.name === 'string';
    case 'insert':
      return isNodeId(o.id) && isNodeId(o.parent) && (o.before === null || isNodeId(o.before));
    case 'remove':
    case 'detach':
      return isNodeId(o.id);
    case 'listen':
      return isNodeId(o.id) && typeof o.event === 'string' && typeof o.on === 'boolean';
    default:
      return false;
  }
}

/**
 * Depth-limited, size-limited JSON check for values crossing the boundary.
 *
 * Rejects rather than sanitises: a prop value or call argument that isn't plain JSON
 * means the guest is doing something unintended, and quietly repairing it would hide
 * that from both the developer and the reviewer. Cyclic structures are caught by the
 * depth limit, so this never hangs on hostile input.
 */
export function isJsonSafe(v: unknown, depth = 0): boolean {
  if (depth > 32) return false;
  if (v === null) return true;
  switch (typeof v) {
    case 'string':
      return v.length <= 1_000_000;
    case 'boolean':
      return true;
    case 'number':
      return Number.isFinite(v);
    case 'undefined':
      return true;
    case 'object': {
      if (Array.isArray(v)) return v.length <= 10_000 && v.every((x) => isJsonSafe(x, depth + 1));
      const proto = Object.getPrototypeOf(v);
      // Plain objects only — no class instances, no Map/Set/Date, and nothing
      // carrying a prototype that could smuggle behaviour across.
      if (proto !== Object.prototype && proto !== null) return false;
      const entries = Object.entries(v as Record<string, unknown>);
      if (entries.length > 1000) return false;
      return entries.every(([k, x]) => k !== '__proto__' && isJsonSafe(x, depth + 1));
    }
    default:
      // functions, symbols, bigint
      return false;
  }
}
