/**
 * Alline Mini App SDK — guest bootstrap.
 *
 * Runs inside the sandbox, before the Mini App's own code. Wires the one channel out
 * (postMessage to the host), completes the init handshake, and installs the `Alline`
 * global plus the component classes.
 *
 * Deliberately minimal: everything this file does is plumbing, because the sandbox —
 * not this code — is what contains a hostile Mini App. See ALLINE_DEV_PLAN.md §2.2.
 */

import { SDK_VERSION } from './registry';
import type { PermissionId } from './registry';
import { installComponents } from './components';
import { installCallSink, namespaces, resolveCall, rejectAllCalls, setGranted, setDeclared } from './api';
import { dispatchEvent, installErrorReporter, installPatchSink, root } from './tree';
import type { GuestMessage, HostMessage, InitMessage } from './protocol';
import { AllineError } from './protocol';

type Post = (msg: GuestMessage) => void;

/** Context from the init handshake, exposed read-only on the `Alline` global. */
let context: InitMessage['context'] = {
  theme: 'light',
  language: 'en',
  platform: 'web',
  insets: { top: 0, bottom: 0, left: 0, right: 0 },
};
let grantedPermissions: PermissionId[] = [];

let resolveReady: () => void;
const ready = new Promise<void>((r) => {
  resolveReady = r;
});

type LifecycleName = 'pause' | 'resume' | 'stop';
const lifecycleHandlers: Record<LifecycleName, Set<() => void>> = {
  pause: new Set(),
  resume: new Set(),
  stop: new Set(),
};
/** Alline.on('music', fn): the player's state (Alline.Music), on every change. */
const musicHandlers = new Set<(state: Record<string, unknown>) => void>();
/**
 * A music message that came before anything listened — the song a Mini App was
 * opened from arrives right after init, usually before Alline.on('music') runs.
 * Handed to the first listener instead of being dropped.
 */
let pendingMusic: Record<string, unknown> | null = null;

/**
 * The `Alline` global.
 *
 * Frozen, with non-writable namespace properties, so a bug in Mini App code cannot
 * accidentally clobber the SDK and produce an error that looks like an Alline fault.
 * This is robustness, not security — a determined Mini App shares this realm.
 */
function buildAllineGlobal(post: Post) {
  const api: Record<string, unknown> = {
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
    get permissions(): PermissionId[] {
      return [...grantedPermissions];
    },

    /**
     * Listen for 'pause', 'resume' or 'stop' (save state on 'pause'), or for
     * 'music': the player's state on every change — what is playing, whether it
     * plays, and action 'open' when the user taps Alline's mini player.
     */
    on(event: LifecycleName | 'music', fn: (state?: any) => void) {
      if (event === 'music') {
        musicHandlers.add(fn);
        if (pendingMusic) {
          const state = pendingMusic;
          pendingMusic = null;
          queueMicrotask(() => {
            try { fn(state); } catch (err) { console.error('[Alline] uncaught error in music handler:', err); }
          });
        }
      }
      else lifecycleHandlers[event]?.add(fn as () => void);
    },
    off(event: LifecycleName | 'music', fn: (state?: any) => void) {
      if (event === 'music') musicHandlers.delete(fn);
      else lifecycleHandlers[event]?.delete(fn as () => void);
    },

    /** The error class every rejected Alline call throws. Has a `.code`. */
    Error: AllineError,
  };

  for (const [name, ns] of Object.entries(namespaces)) {
    Object.defineProperty(api, name, { value: Object.freeze(ns), enumerable: true, writable: false });
  }

  return Object.freeze(api);
}

function runLifecycle(phase: LifecycleName): void {
  for (const fn of [...lifecycleHandlers[phase]]) {
    try {
      fn();
    } catch (err) {
      console.error(`[Alline] uncaught error in ${phase} handler:`, err);
    }
  }
}

function handleHostMessage(msg: HostMessage): void {
  switch (msg.t) {
    case 'init':
      context = msg.context;
      grantedPermissions = msg.granted;
      setGranted(msg.granted);
      // A host that predates this field sends nothing, in which case the old
      // behaviour is kept by treating the granted set as the declared one.
      setDeclared(msg.declared ?? msg.granted);
      resolveReady();
      break;
    case 'result':
      resolveCall(msg.id, msg.ok, msg.value, msg.error);
      break;
    case 'event':
      dispatchEvent(msg.node, msg.event, msg.payload);
      break;
    case 'music':
      if (!musicHandlers.size) {
        pendingMusic = msg.state && typeof msg.state === 'object' ? { ...msg.state } : {};
        break;
      }
      for (const fn of [...musicHandlers]) {
        try {
          fn(msg.state && typeof msg.state === 'object' ? { ...msg.state } : {});
        } catch (err) {
          console.error('[Alline] uncaught error in music handler:', err);
        }
      }
      break;
    case 'lifecycle':
      if (msg.phase === 'stop') {
        runLifecycle('stop');
        rejectAllCalls('This Mini App is closing.');
      } else {
        runLifecycle(msg.phase);
      }
      break;
  }
}

/**
 * Start the SDK against a transport.
 *
 * Split from `startInFrame` so the same guest runtime can be driven by an in-process
 * transport in tests and in Alline Dev's live preview, without a real iframe.
 */
export function start(post: Post): (msg: unknown) => void {
  installPatchSink((ops) => post({ t: 'patch', ops }));
  installCallSink((msg) => post(msg));
  installErrorReporter((err, where) => {
    // Surfaced to the developer's console and, in preview, to Alline Dev. Not sent
    // to the host as a crash: one bad click handler should not kill the Mini App.
    console.error(`[Alline] uncaught error in ${where}:`, err);
  });

  const Alline = buildAllineGlobal(post);
  Object.defineProperty(globalThis, 'Alline', { value: Alline, writable: false, configurable: false, enumerable: false });
  installComponents();

  post({ t: 'ready', sdk: SDK_VERSION });

  return (raw: unknown) => {
    if (!raw || typeof raw !== 'object') return;
    handleHostMessage(raw as HostMessage);
  };
}

/**
 * Start the SDK inside a sandboxed frame, talking to the host over postMessage.
 *
 * `postMessage(msg, '*')` is correct here despite looking loose: the frame is
 * sandboxed WITHOUT `allow-same-origin`, so its origin is the opaque value `null`
 * and there is no meaningful target origin to name. Confidentiality comes from the
 * host never sending secrets down, and integrity from the host validating every
 * message it receives — not from this argument.
 */
export function startInFrame(): void {
  // `parent === self` means this is the top-level window, i.e. the bundle is running
  // outside an Alline host — a developer opening it directly, or an attempt to run a
  // Mini App as a plain web page.
  const parent = globalThis.parent as Window | undefined;
  if (!parent || parent === (globalThis as unknown as Window)) {
    throw new Error('[Alline] the Mini App SDK must run inside an Alline host.');
  }
  const onHostMessage = start((msg) => parent.postMessage(msg, '*'));
  globalThis.addEventListener('message', (e: MessageEvent) => {
    // Only the host can reach a sandboxed frame's message port in practice, but
    // checking the source keeps a nested frame from spoofing the host.
    if (e.source !== parent) return;
    onHostMessage(e.data);
  });
}
