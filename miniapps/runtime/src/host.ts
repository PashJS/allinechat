/**
 * Alline Mini App runtime — the host bridge.
 *
 * THIS IS THE SECURITY BOUNDARY. The SDK inside the sandbox is ergonomics: it runs
 * in the Mini App's own realm, so every check it makes can be patched out by a
 * hostile bundle. Nothing in this file may trust anything the guest says.
 *
 *   guest (sandboxed, no network, no same-origin)
 *          │  postMessage — the ONLY channel
 *          ▼
 *   MiniAppHost   ← validate shape · verify permission · rate-limit
 *          ▼
 *   HostAdapter   ← per-platform implementation (Android, iOS, web, preview)
 *          ▼
 *   Alline application / server (which checks AGAIN for anything account-touching)
 *
 * Three independent checks stand between a Mini App and a capability:
 *   1. it exists in the registry and is not `planned`
 *   2. the MANIFEST declared the permission — and that manifest was human-approved
 *      in Alline Advice (ALLINE_DEV_PLAN.md §2.7)
 *   3. the USER granted it, and has not since revoked it
 * All three are re-evaluated on every single call. None is cached in the guest.
 */

import { permissionTable, isPermissionId, SDK_VERSION } from '../../sdk/src/registry';
import type { PermissionId } from '../../sdk/src/registry';
import { isGuestMessage, isJsonSafe } from '../../sdk/src/protocol';
import type { ErrorCode, GuestMessage, HostMessage, NodeId, PatchOp } from '../../sdk/src/protocol';
import { Renderer } from './renderer';

/** The approved, signed description of a Mini App. Comes from the server, never
 *  from the bundle itself — a bundle cannot be trusted to describe its own rights. */
export interface MiniAppManifest {
  id: string;
  name: string;
  version: string;
  /** SDK major version the bundle targets. */
  sdk: string;
  /** Permissions declared and approved in review. The runtime never grants anything
   *  outside this list, no matter what the user taps.
   *
   *  OPTIONAL: an app that needs nothing should not have to write an empty
   *  array, and a hand-written manifest routinely omits it. Absent means "no
   *  permissions", which is the safe reading — never "all of them". */
  permissions?: PermissionId[];
  /** SHA-256 of the approved bundle. The loader refuses a bundle that does not match,
   *  so the reviewed artifact and the shipped artifact cannot diverge. */
  bundleHash: string;
}

/** Per-platform implementation of the actual capabilities. */
export interface HostAdapter {
  readonly platform: 'android' | 'ios' | 'web' | 'windows' | 'preview';
  readonly theme: 'light' | 'dark';
  readonly language: string;
  readonly insets: { top: number; bottom: number; left: number; right: number };
  /**
   * Execute an API that has ALREADY passed every permission check.
   *
   * Implementations must still validate their own arguments — "the permission was
   * granted" says nothing about whether the arguments make sense.
   */
  invoke(api: string, args: unknown[]): Promise<unknown>;
  /** Whether the user currently grants this permission. Asked per call rather than
   *  cached, so a revocation in Alline settings takes effect immediately. */
  isGranted(permission: PermissionId): boolean;
  /** Prompt the user. Alline draws this — the Mini App can never fake it. */
  requestPermission(permission: PermissionId): Promise<boolean>;
  /** Report a runtime fault for diagnostics / review. */
  onError?(err: unknown, where: string): void;
  /** The Mini App asked to close, or the host tore it down. */
  onClose?(): void;
  /** Alline's music player, for AllineMusicProgress: what plays and where. */
  musicClock?(): { id: string | null; positionMs: number; durationMs: number; playing: boolean } | null;
  /** Skip the playing preview to `fraction` (0..1). */
  musicSeek?(fraction: number): void;
}

export interface MiniAppHostOptions {
  manifest: MiniAppManifest;
  adapter: HostAdapter;
  /** Where the rendered UI goes. */
  mount: HTMLElement;
  /** The sandboxed frame running the guest bundle. */
  frame: HTMLIFrameElement;
}

const PERMISSION_TABLE = permissionTable();

/** Call budget. Generous for real UI work, low enough that a runaway loop cannot
 *  wedge the host or hammer the server on the user's behalf. */
const RATE_WINDOW_MS = 10_000;
const RATE_MAX_CALLS = 300;

export class MiniAppHost {
  private readonly manifest: MiniAppManifest;
  private readonly adapter: HostAdapter;
  private readonly frame: HTMLIFrameElement;
  private readonly renderer: Renderer;
  private readonly declared: ReadonlySet<PermissionId>;

  /** Permissions the user has answered for this session, so a Mini App cannot
   *  re-prompt after a "no" until the user reopens it. */
  private readonly answered = new Map<PermissionId, boolean>();

  private callTimes: number[] = [];
  private started = false;
  private queuedMusic: Record<string, unknown> | null = null;
  private stopped = false;

  constructor(opts: MiniAppHostOptions) {
    this.manifest = opts.manifest;
    this.adapter = opts.adapter;
    this.frame = opts.frame;
    this.declared = new Set(
      // Defensive: a manifest permission the registry does not know is dropped, not
      // honoured. Prevents a stale approved manifest from outliving a removed API.
      // `?? []` because an omitted `permissions` is a valid manifest, not a
      // broken one. Without it the launcher died with "Cannot read properties
      // of undefined (reading 'filter')" before the app drew a single node,
      // which reads as a runtime bug rather than as a manifest that is fine.
      (opts.manifest.permissions ?? []).filter(isPermissionId),
    );
    this.renderer = new Renderer(opts.mount, {
      onEvent: (node, event, payload) => this.send({ t: 'event', node, event, payload }),
      onError: (err, where) => this.adapter.onError?.(err, where),
      musicClock: () => this.adapter.musicClock?.() ?? null,
      musicSeek: (f) => this.adapter.musicSeek?.(f),
    });

    this.onWindowMessage = this.onWindowMessage.bind(this);
    window.addEventListener('message', this.onWindowMessage);
  }

  // ─── Transport ─────────────────────────────────────────────────────────────

  private onWindowMessage(e: MessageEvent): void {
    // Identity check by window reference, not by origin string: a sandboxed frame
    // without allow-same-origin has the opaque origin "null", which any other
    // sandboxed frame on the page would also present. The reference cannot be forged.
    if (this.stopped || e.source !== this.frame.contentWindow) return;
    if (!isGuestMessage(e.data)) {
      this.fault('malformed message from Mini App');
      return;
    }
    this.handle(e.data);
  }

  private send(msg: HostMessage): void {
    if (this.stopped) return;
    // '*' is correct for an opaque-origin sandboxed frame; see guest.ts. Nothing
    // secret is ever sent down this channel.
    this.frame.contentWindow?.postMessage(msg, '*');
  }

  // ─── Message handling ──────────────────────────────────────────────────────

  private handle(msg: GuestMessage): void {
    switch (msg.t) {
      case 'ready':
        this.onReady(msg.sdk);
        break;
      case 'patch':
        this.onPatch(msg.ops);
        break;
      case 'call':
        void this.onCall(msg.id, msg.api, msg.args);
        break;
    }
  }

  private onReady(sdk: string): void {
    if (this.started) return; // a second 'ready' is a tampered guest; ignore it
    this.started = true;

    // Refuse a bundle built for an SDK this host cannot render. Failing here, loudly,
    // beats rendering three quarters of an interface and leaving the user to guess.
    //
    // Before 1.0 the MINOR is the breaking unit — that is what 0.x means — so a
    // major-only check passes everything and the real failure surfaces later as
    // an unknown tag, which reads to a user as "the Mini App is broken" and to a
    // developer as nothing at all.
    //
    // Newer-than-us is refused; older is fine, because every version of this SDK
    // has only ever added to the surface.
    if (!canRender(sdk)) {
      this.fault(
        `This Mini App needs Alline SDK ${sdk}; this Alline has ${SDK_VERSION}. Update Alline to run it.`,
      );
      return;
    }

    this.send({
      t: 'init',
      // Only permissions that are BOTH declared in the approved manifest AND
      // currently granted. The guest uses this to hide UI; it is not authorization.
      declared: [...this.declared],
      granted: [...this.declared].filter((p) => this.adapter.isGranted(p)),
      context: {
        theme: this.adapter.theme,
        language: this.adapter.language,
        platform: this.adapter.platform,
        insets: this.adapter.insets,
      },
    });
    // A song it was opened on (a song card), held until it could hear it.
    if (this.queuedMusic) {
      const state = this.queuedMusic;
      this.queuedMusic = null;
      this.send({ t: 'music', state });
    }
  }

  private onPatch(ops: PatchOp[]): void {
    if (!this.started) return; // patches before the handshake are out of order
    try {
      this.renderer.apply(ops);
    } catch (err) {
      // A rejected batch means the guest sent something the renderer refuses to
      // draw — an unknown tag, a bad tree shape. Tear down rather than continue
      // against a tree the guest and host no longer agree on.
      this.fault(err instanceof Error ? err.message : 'invalid UI update');
    }
  }

  private async onCall(id: number, api: string, args: unknown[]): Promise<void> {
    const reply = (ok: boolean, value?: unknown, error?: { code: ErrorCode; message: string }) =>
      this.send({ t: 'result', id, ok, value, error });

    if (!this.rateOk()) {
      reply(false, undefined, { code: 'rate_limited', message: 'Too many Alline calls. Slow down.' });
      return;
    }

    // 1. Does the API exist? `hasOwnProperty`, not `in`, so a prototype-chain name
    //    like "toString" or "__proto__" cannot resolve to a truthy entry.
    if (!Object.prototype.hasOwnProperty.call(PERMISSION_TABLE, api)) {
      reply(false, undefined, { code: 'unknown_api', message: `Alline.${api} does not exist in SDK ${SDK_VERSION}.` });
      return;
    }

    if (!args.every((a) => isJsonSafe(a))) {
      reply(false, undefined, { code: 'invalid_args', message: `Alline.${api}: arguments must be plain JSON values.` });
      return;
    }

    const needed = PERMISSION_TABLE[api];
    if (needed) {
      // 2. Did the APPROVED manifest declare it? A Mini App that never passed review
      //    for this capability does not get it, even if the user would say yes.
      if (!this.declared.has(needed)) {
        reply(false, undefined, {
          code: 'permission_not_declared',
          message: `Alline.${api} needs the "${needed}" permission, which this Mini App did not declare.`,
        });
        return;
      }

      // 3. Does the USER grant it, right now?
      const ok = await this.ensureGranted(needed);
      if (!ok) {
        reply(false, undefined, {
          code: 'permission_denied',
          message: `The user did not allow "${needed}".`,
        });
        return;
      }
    }

    try {
      const value = await this.adapter.invoke(api, args);
      if (this.stopped) return;
      if (!isJsonSafe(value)) {
        // An adapter returning something unserialisable is an Alline bug, not a Mini
        // App one — but it must never reach the guest half-formed.
        this.adapter.onError?.(new Error(`adapter returned non-JSON value from ${api}`), 'host.invoke');
        reply(false, undefined, { code: 'failed', message: `Alline.${api} failed.` });
        return;
      }
      reply(true, value);
    } catch (err) {
      if (this.stopped) return;
      // Adapters mark recoverable failures with a `code` (e.g. 'rate_limited' from
      // the server); anything unmarked is an unexpected fault and reports as 'failed'.
      const tagged = (err as { code?: ErrorCode } | null)?.code;
      const code: ErrorCode = err instanceof Error && tagged ? tagged : 'failed';
      // Message text is passed through because adapters write these for developers
      // ("storage quota exceeded"). Adapters must not put user data in them.
      reply(false, undefined, { code, message: err instanceof Error ? err.message : `Alline.${api} failed.` });
    }
  }

  /** Ask once per session, then remember the answer. */
  private async ensureGranted(permission: PermissionId): Promise<boolean> {
    if (this.adapter.isGranted(permission)) return true;
    const prior = this.answered.get(permission);
    if (prior !== undefined) return prior; // already declined; do not nag
    const granted = await this.adapter.requestPermission(permission);
    this.answered.set(permission, granted);
    return granted;
  }

  private rateOk(): boolean {
    const now = Date.now();
    const cutoff = now - RATE_WINDOW_MS;
    this.callTimes = this.callTimes.filter((t) => t > cutoff);
    if (this.callTimes.length >= RATE_MAX_CALLS) return false;
    this.callTimes.push(now);
    return true;
  }

  // ─── Lifecycle ─────────────────────────────────────────────────────────────

  pause(): void {
    this.send({ t: 'lifecycle', phase: 'pause' });
  }

  resume(): void {
    this.send({ t: 'lifecycle', phase: 'resume' });
  }

  /** Alline.Music's player changed: tell the Mini App (Alline.on('music')). */
  music(state: Record<string, unknown>): void {
    // Before the handshake only an "open" is worth keeping (the song the app
    // was launched on); it goes right after init.
    if (!this.started) {
      if (state.action === 'open') this.queuedMusic = state;
      return;
    }
    this.send({ t: 'music', state });
  }

  /** A protocol violation. Stops the Mini App — a guest that is off-protocol is
   *  either tampered with or badly version-mismatched, and neither is recoverable. */
  private fault(reason: string): void {
    this.adapter.onError?.(new Error(reason), 'miniapp.protocol');
    this.stop();
  }

  stop(): void {
    if (this.stopped) return;
    this.send({ t: 'lifecycle', phase: 'stop' });
    this.stopped = true;
    window.removeEventListener('message', this.onWindowMessage);
    this.renderer.destroy();
    // The frame is the sandbox; dropping it is what actually stops the guest's code.
    this.frame.remove();
    this.adapter.onClose?.();
  }
}

/**
 * Can this host render a bundle built against `sdk`?
 *
 * A different major is always a refusal. Within 0.x, a newer minor means the
 * bundle may use components this build has never heard of, so that is a refusal
 * too. Anything at or below our own version is renderable.
 */
function canRender(sdk: string): boolean {
  const [gMaj, gMin] = parseVersion(sdk);
  const [hMaj, hMin] = parseVersion(SDK_VERSION);
  if (gMaj !== hMaj) return false;
  return gMin <= hMin;
}

function parseVersion(v: string): [number, number] {
  const parts = String(v).split('.');
  const maj = Number.parseInt(parts[0], 10);
  const min = Number.parseInt(parts[1], 10);
  // An unparseable version is not a version. Treating it as Infinity means it
  // fails the check rather than being waved through as 0.0.
  return [Number.isFinite(maj) ? maj : Infinity, Number.isFinite(min) ? min : Infinity];
}

function major(v: string): string {
  return v.split('.')[0] ?? '';
}
