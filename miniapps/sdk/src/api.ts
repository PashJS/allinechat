/**
 * Alline Mini App SDK — the `Alline.*` API namespaces.
 *
 * Like the components, these are BUILT FROM registry.ts so the callable surface, the
 * .d.ts, the docs, SKILL.md and the host's permission table can never disagree.
 *
 * Every API is async and every call is a round trip to the host, which is where the
 * permission is actually enforced. The pre-flight check here exists purely to give a
 * developer a good error at the call site — it is NOT security, because this code
 * runs inside the Mini App's own context where it can be patched out. See
 * ALLINE_DEV_PLAN.md §2.2.
 */

import { APIS, findApi } from './registry';
import type { ApiDef, PermissionId } from './registry';
import { AllineError } from './protocol';
import type { CallMessage, ErrorCode } from './protocol';
import { isJsonSafe } from './protocol';

/** Sends a call to the host. Installed by the bridge at startup. */
export type CallSink = (msg: CallMessage) => void;

interface Pending {
  resolve: (v: unknown) => void;
  reject: (e: unknown) => void;
  api: string;
  timer: ReturnType<typeof setTimeout>;
}

let sink: CallSink | null = null;
let nextCallId = 1;
const pending = new Map<number, Pending>();

/** Permissions the user actually granted, from the init handshake. */
let granted: ReadonlySet<PermissionId> = new Set();
/** Permissions the approved manifest declared, which is not the same question. */
let declared: ReadonlySet<PermissionId> = new Set();
let closed = false;

/**
 * How long the guest waits for a host reply before giving up.
 *
 * Generous, because several APIs are gated on a human: a permission sheet or a
 * payment flow legitimately sits for a minute. The timeout exists so a host that
 * dies never leaves a Mini App awaiting a promise that can never settle — not to
 * police slow users.
 */
const CALL_TIMEOUT_MS = 120_000;

export function installCallSink(fn: CallSink): void {
  sink = fn;
}

export function setGranted(permissions: PermissionId[]): void {
  granted = new Set(permissions);
}

/** What the approved manifest asked for — see the pre-flight check below. */
export function setDeclared(permissions: PermissionId[]): void {
  declared = new Set(permissions);
}

/** Resolve a pending call with the host's reply. */
export function resolveCall(id: number, ok: boolean, value?: unknown, error?: { code: ErrorCode; message: string }): void {
  const p = pending.get(id);
  if (!p) return; // already timed out, or a duplicate reply
  pending.delete(id);
  clearTimeout(p.timer);
  if (ok) p.resolve(value);
  else p.reject(new AllineError(error?.code ?? 'failed', error?.message ?? `Alline.${p.api} failed.`));
}

/** Reject everything outstanding — the Mini App is stopping. */
export function rejectAllCalls(reason: string): void {
  closed = true;
  for (const [id, p] of pending) {
    clearTimeout(p.timer);
    pending.delete(id);
    p.reject(new AllineError('closed', reason));
  }
}

function call(def: ApiDef, args: unknown[]): Promise<unknown> {
  if (closed) return Promise.reject(new AllineError('closed', 'This Mini App is closing.'));

  if (def.planned) {
    return Promise.reject(
      new AllineError('unknown_api', `Alline.${def.name} is not available yet. It is planned for Alline SDK ${def.since}.`),
    );
  }

  // Pre-flight permission check — and now genuinely a courtesy rather than a
  // gate. It fires only when the manifest never declared the permission, which
  // no round trip to the host can fix, and names the exact edit. A permission
  // that IS declared but not yet granted goes through: the host is what shows
  // the sheet, and it cannot show it for a call that never arrives.
  if (def.permission && !declared.has(def.permission)) {
    return Promise.reject(
      new AllineError(
        'permission_denied',
        `Alline.${def.name} needs the "${def.permission}" permission. ` +
          `Add "${def.permission}" to the permissions array in your alline.json, and the user must allow it.`,
      ),
    );
  }

  for (let i = 0; i < args.length; i++) {
    if (!isJsonSafe(args[i])) {
      return Promise.reject(
        new AllineError(
          'invalid_args',
          `Alline.${def.name}: argument ${i + 1} must be a plain JSON value. Functions and class instances cannot cross into Alline.`,
        ),
      );
    }
  }

  if (!sink) {
    return Promise.reject(new AllineError('failed', 'Alline is not ready yet. Await Alline.ready before calling APIs.'));
  }

  const id = nextCallId++;
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => {
      pending.delete(id);
      reject(new AllineError('failed', `Alline.${def.name} timed out.`));
    }, CALL_TIMEOUT_MS);
    pending.set(id, { resolve, reject, api: def.name, timer });
    sink!({ t: 'call', id, api: def.name, args });
  });
}

/**
 * Build the nested namespace object from the flat registry: `User.getUsername`
 * becomes `Alline.User.getUsername`.
 */
function buildNamespaces(): Record<string, Record<string, (...args: unknown[]) => Promise<unknown>>> {
  const out: Record<string, Record<string, (...args: unknown[]) => Promise<unknown>>> = {};
  for (const def of APIS) {
    const dot = def.name.lastIndexOf('.');
    const ns = def.name.slice(0, dot);
    const fn = def.name.slice(dot + 1);
    (out[ns] ??= {})[fn] = (...args: unknown[]) => call(def, args);
    Object.defineProperty(out[ns][fn], 'name', { value: fn, configurable: true });
  }
  return out;
}

export const namespaces = buildNamespaces();

export { findApi };
