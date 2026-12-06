/**
 * Alline Mini App runtime — the launcher.
 *
 * Builds the sandbox, injects the SDK plus the Mini App's bundle, and wires the
 * result to a MiniAppHost. This is the file that decides what "sandboxed" concretely
 * means, so every choice here is load-bearing:
 *
 *   sandbox="allow-scripts"          scripts run, but the frame gets an OPAQUE origin
 *   (no allow-same-origin)           → no access to Alline's DOM, cookies, storage,
 *                                      IndexedDB or any Alline-origin network call
 *   CSP default-src 'none'           → no fetch, XHR, WebSocket, image, font or
 *                                      script load of any kind. The Mini App has NO
 *                                      network. Everything goes through the bridge.
 *   srcdoc, never a URL              → the bundle cannot be swapped after approval
 *
 * Deliberately NOT granted: allow-same-origin (would defeat the whole sandbox),
 * allow-popups, allow-top-navigation, allow-modals, allow-downloads.
 */

import { MiniAppHost } from './host';
import type { HostAdapter, MiniAppManifest } from './host';
import { isGuestMessage } from '../../sdk/src/protocol';

export { MiniAppHost };
export { allowPickedMedia } from './renderer';
export type { HostAdapter, MiniAppManifest };

export interface LaunchOptions {
  manifest: MiniAppManifest;
  /** The Mini App's built bundle (esbuild output). */
  bundle: string;
  /** The SDK guest runtime, bundled as an IIFE that calls `startInFrame()`. */
  sdkBundle: string;
  adapter: HostAdapter;
  /** Container in the Alline page/WebView. Cleared before mounting. */
  container: HTMLElement;
}

export interface LaunchedMiniApp {
  host: MiniAppHost;
  stop(): void;
}

/**
 * `default-src 'none'` is the ceiling; each directive below only ever narrows what
 * the Mini App can reach. `script-src 'unsafe-inline'` looks alarming and is not:
 * the bundle IS inline (srcdoc), the frame has an opaque origin, and with no
 * connect/img/media source there is nowhere for injected script to send anything.
 */
/**
 * How the guest frame is kept out of sight. NOT visibility:hidden / 0×0: Chrome
 * deprioritises a hidden cross-origin frame, and the Mini App's JavaScript then
 * took 2–4 s (15 s on a busy page) to start — measured. A 1px fully transparent
 * frame that ignores the pointer is just as invisible and boots in ~140 ms.
 */
const GUEST_FRAME_STYLE =
  'position:fixed;left:0;top:0;width:1px;height:1px;border:0;opacity:0;pointer-events:none';

const GUEST_CSP = [
  "default-src 'none'",
  "script-src 'unsafe-inline'",
  "style-src 'unsafe-inline'",
  "img-src data: blob:",
  "font-src data:",
  "form-action 'none'",
  "base-uri 'none'",
  "frame-src 'none'",     // a Mini App cannot nest another frame
  "child-src 'none'",
  "worker-src 'none'",    // no worker to smuggle a second execution context into
].join('; ');

function guestDocument(sdkBundle: string, bundle: string): string {
  // Both scripts are injected as text. They are never parsed as HTML by the host and
  // never concatenated into markup with user data, so there is nothing to escape —
  // but a bundle containing "</script>" would end the tag early, so it is neutralised.
  const safe = (js: string) => js.replace(/<\/script/gi, '<\\/script');
  return `<!doctype html>
<html>
<head>
<meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="${GUEST_CSP}">
</head>
<body>
<script>${safe(sdkBundle)}</script>
<script>
try {
  ${safe(bundle)}
} catch (err) {
  console.error('[Alline] Mini App failed to start:', err);
}
</script>
</body>
</html>`;
}

export function launchMiniApp(opts: LaunchOptions): LaunchedMiniApp {
  const { manifest, bundle, sdkBundle, adapter, container } = opts;

  container.replaceChildren();

  // Theme comes from Alline, not from prefers-color-scheme: a user running Alline in
  // dark must not get a light Mini App because their OS says light.
  const mount = document.createElement('div');
  mount.className = 'am-root';
  mount.dataset.theme = adapter.theme;
  mount.style.setProperty('--am-inset-top', `${adapter.insets.top}px`);
  mount.style.setProperty('--am-inset-bottom', `${adapter.insets.bottom}px`);
  container.append(mount);

  const frame = document.createElement('iframe');
  frame.setAttribute('sandbox', 'allow-scripts'); // NOT allow-same-origin. Ever.
  frame.setAttribute('title', manifest.name);
  frame.setAttribute('aria-hidden', 'true');
  frame.tabIndex = -1; // visible to Chrome now, so keep it out of the Tab order
  // The guest draws nothing itself — it only computes. All UI is in `mount`.
  frame.style.cssText = GUEST_FRAME_STYLE;
  frame.srcdoc = guestDocument(sdkBundle, bundle);
  container.append(frame);

  const host = new MiniAppHost({ manifest, adapter, mount, frame });

  return {
    host,
    stop() {
      host.stop();
      mount.remove();
    },
  };
}

/**
 * Adapter for a Mini App running inside a native Alline WebView (Android, iOS,
 * Windows). The native side injects `AllineNative` and calls `__allineResolve` when
 * a request completes.
 *
 * Kept deliberately thin: it is a transport, and every real decision — whether an
 * API exists, whether the permission was declared, whether the user granted it — has
 * already been made by MiniAppHost before an invoke reaches here.
 */
export interface NativeBridge {
  /** Native handler. Returns nothing; the result arrives via `__allineResolve`. */
  invoke(requestId: number, api: string, argsJson: string): void;
  requestPermission(requestId: number, permission: string): void;
  isGranted(permission: string): boolean;
  close(): void;
  /** JSON: { platform, theme, language, insets }. */
  context(): string;
  /** The approved manifest, as JSON. Supplied by the native side — never read from
   *  the bundle, which cannot be trusted to describe its own rights. */
  manifest(): string;
  /** The SDK guest runtime source. */
  sdkBundle(): string;
  /** The Mini App's bundle source, already verified against manifest.bundleHash by
   *  the native side before it reaches here. */
  appBundle(): string;
}

declare global {
  interface Window {
    AllineNative?: NativeBridge;
    __allineResolve?: (requestId: number, ok: boolean, json: string) => void;
    /** Tears down the sandbox. Called by the native side on close. */
    __allineStop?: () => void;
  }
}

export function createNativeAdapter(): HostAdapter {
  const native = window.AllineNative;
  if (!native) throw new Error('[Alline] no native bridge on this WebView.');

  const ctx = JSON.parse(native.context()) as {
    platform: HostAdapter['platform'];
    theme: 'light' | 'dark';
    language: string;
    insets: { top: number; bottom: number; left: number; right: number };
  };

  let nextRequest = 1;
  const waiting = new Map<number, { resolve: (v: unknown) => void; reject: (e: unknown) => void }>();

  window.__allineResolve = (requestId, ok, json) => {
    const w = waiting.get(requestId);
    if (!w) return;
    waiting.delete(requestId);
    let payload: unknown;
    try {
      payload = json ? JSON.parse(json) : undefined;
    } catch {
      w.reject(new Error('Alline returned a malformed response.'));
      return;
    }
    if (ok) w.resolve(payload);
    else {
      const e = payload as { code?: string; message?: string } | undefined;
      const err = new Error(e?.message ?? 'Alline call failed.');
      (err as { code?: string }).code = e?.code ?? 'failed';
      w.reject(err);
    }
  };

  const request = <T>(send: (id: number) => void): Promise<T> =>
    new Promise<T>((resolve, reject) => {
      const id = nextRequest++;
      waiting.set(id, { resolve: resolve as (v: unknown) => void, reject });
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
    requestPermission: (permission) => request<boolean>((id) => native.requestPermission(id, permission)),
    onClose: () => native.close(),
    onError: (err, where) => console.error(`[Alline] ${where}:`, err),
  };
}

/**
 * One-call launch for a native WebView host. The page in the WebView does nothing
 * but call this, so Android, iOS and Windows share the same startup path and cannot
 * drift apart in what they set up.
 */
export function launchNative(container: HTMLElement): LaunchedMiniApp {
  const native = window.AllineNative;
  if (!native) throw new Error('[Alline] no native bridge on this WebView.');
  return launchMiniApp({
    manifest: JSON.parse(native.manifest()) as MiniAppManifest,
    bundle: native.appBundle(),
    sdkBundle: native.sdkBundle(),
    adapter: createNativeAdapter(),
    container,
  });
}

// ─── Headless mode: native rendering ─────────────────────────────────────────

/**
 * Start a Mini App with NO JavaScript renderer at all.
 *
 * The WebView keeps doing the one thing it is genuinely good at — being a hardened
 * JS sandbox with an opaque origin and a CSP — and stops doing the thing it does
 * badly, which is pretending to be Alline's UI. Patches are forwarded to the native
 * side, which paints them with Compose / SwiftUI / Win32.
 *
 * Nothing about the sandbox changes: same iframe, same `allow-scripts` without
 * `allow-same-origin`, same `default-src 'none'`. The Mini App cannot tell the
 * difference, which is exactly the property that lets a published Mini App outlive
 * the renderer it was written against.
 */
export interface NativeRenderBridge {
  /** A validated batch of patches, as a JSON array string. */
  patch(json: string): void;
  /** An API call: the native side replies via `__allineResolve`. */
  call(id: number, api: string, argsJson: string): void;
  /** The guest completed its handshake and reported its SDK version. */
  ready(sdk: string): void;
  /** A protocol violation — the native side tears the Mini App down. */
  fault(reason: string): void;
}

declare global {
  interface Window {
    AllineRender?: NativeRenderBridge;
    /** native → guest: deliver a UI event. */
    __allineEvent?: (nodeId: number, event: string, payloadJson: string) => void;
    /** native → host page: create the guest frame and run the Mini App. */
    __allineStart?: () => void;
    /** native → guest: complete the init handshake. */
    __allineInit?: (json: string) => void;
    /** native → guest: pause / resume / stop. */
    __allineLifecycle?: (phase: string) => void;
    /** native → guest: the music player changed (Alline.on('music')). */
    __allineMusic?: (json: string) => void;
  }
}

export function startHeadless(): void {
  const render = window.AllineRender;
  const native = window.AllineNative;
  if (!render || !native) throw new Error('[Alline] no native bridge on this WebView.');

  // The frame is created by __allineStart(), not here.
  //
  // This function used to build it immediately, which meant the page could not
  // be loaded until the Mini App's bundle was already in hand — so every launch
  // paid for a WebView, a page parse and ~70KB of runtime evaluation while the
  // user watched. Splitting the two lets a host warm this page up in advance and
  // then start a Mini App in it with one call.
  let frame: HTMLIFrameElement | null = null;

  const post = (msg: unknown) => frame?.contentWindow?.postMessage(msg, '*');

  window.addEventListener('message', (e: MessageEvent) => {
    // Identity by window reference, not origin string: a sandboxed frame's origin is
    // the opaque value "null", which any other sandboxed frame would also present.
    // A null frame means nothing has been started yet, so there is no legitimate
    // sender and every message is rejected.
    if (!frame || e.source !== frame.contentWindow) return;
    const msg = e.data;
    if (!isGuestMessage(msg)) {
      render.fault('malformed message from Mini App');
      return;
    }
    switch (msg.t) {
      case 'ready':
        render.ready(msg.sdk);
        break;
      case 'patch':
        // Validation and permission checks live natively now — this is transport.
        render.patch(JSON.stringify(msg.ops));
        break;
      case 'call':
        render.call(msg.id, msg.api, JSON.stringify(msg.args));
        break;
    }
  });

  /**
   * Create the guest frame and run the Mini App.
   *
   * Separate from startHeadless so the page can be warmed before anyone has
   * chosen an app. Idempotent: a second call is a tampered or confused host, and
   * replacing a running guest would strand its pending calls.
   */
  window.__allineStart = () => {
    if (frame) return;
    frame = document.createElement('iframe');
    frame.setAttribute('sandbox', 'allow-scripts'); // NOT allow-same-origin. Ever.
    frame.style.cssText = GUEST_FRAME_STYLE;
    // Read at START time, not at warm time — the bundles belong to the app being
    // launched, which is not known when the page loads.
    frame.srcdoc = guestDocument(native.sdkBundle(), native.appBundle());
    document.body.append(frame);
  };

  window.__allineInit = (json) => post({ t: 'init', ...JSON.parse(json) });
  window.__allineEvent = (nodeId, event, payloadJson) =>
    post({ t: 'event', node: nodeId, event, payload: payloadJson ? JSON.parse(payloadJson) : {} });
  window.__allineLifecycle = (phase) => post({ t: 'lifecycle', phase });
  window.__allineMusic = (json) => post({ t: 'music', state: JSON.parse(json) });
  window.__allineResolve = (requestId, ok, json) => {
    const payload = typeof json === 'string' ? (json ? JSON.parse(json) : undefined) : json;
    post(ok
      ? { t: 'result', id: requestId, ok: true, value: payload }
      : { t: 'result', id: requestId, ok: false, error: payload });
  };
  // Also clears the reference, so a stopped page can be started again — which is
  // what makes a warm WebView reusable instead of single-use.
  window.__allineStop = () => {
    frame?.remove();
    frame = null;
  };
}
