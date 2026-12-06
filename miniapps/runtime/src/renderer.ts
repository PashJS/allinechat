/**
 * Alline Mini App runtime — the DOM renderer.
 *
 * Turns the guest's patch stream into real UI. This is the ONE renderer Alline ships
 * initially: it runs inside a WebView on Android/iOS/Windows and directly on web, so
 * all four clients are served by a single implementation (ALLINE_DEV_PLAN.md §2.1).
 *
 * The Mini App never sees this layer and never supplies markup — it names a registry
 * tag and Alline decides what that looks like. That indirection is what lets a native
 * Compose/SwiftUI renderer replace this file later without touching a published
 * Mini App, and what lets an Alline redesign reach every Mini App for free.
 *
 * Hostile input rules, without exception:
 *   · text goes in via textContent — innerHTML appears nowhere in this file
 *   · tags and props are checked against the registry, never taken on trust
 *   · image sources must be packaged assets or Alline URLs; no arbitrary remote
 *     loads, which would otherwise be a side channel out of a network-less sandbox
 */

import { allowedProps, findComponentByTag } from '../../sdk/src/registry';
import { ROOT_NODE } from '../../sdk/src/protocol';
import { ICON_PATHS, ICON_SYMBOLS, ICON_VIEWPORT } from './icons';
import { attachPlayer } from './player';
import { enter, exit, pageIn } from './motion';

/** False until the first batch has painted: the opening render never animates. */
let motionLive = false;
/** Parents that receive (or lose) many children in one batch — a list loading or
 *  a grid rebuilding. Those change instantly; only single changes animate. */
const BULK = 6;
import type { NodeId, PatchOp } from '../../sdk/src/protocol';

export interface RendererCallbacks {
  onEvent(node: NodeId, event: string, payload?: Record<string, unknown>): void;
  onError(err: unknown, where: string): void;
  /** Alline's player, for AllineMusicProgress: what plays and where it is. */
  musicClock?(): MusicClock | null;
  /** Skip the playing preview to `fraction` (0..1) — the progress bar, dragged. */
  musicSeek?(fraction: number): void;
}

export interface MusicClock {
  id: string | null;
  positionMs: number;
  durationMs: number;
  playing: boolean;
}

/** The running Mini App's player hooks (one Mini App runs at a time). */
let musicHooks: Pick<RendererCallbacks, 'musicClock' | 'musicSeek'> = {};

interface RNode {
  id: NodeId;
  tag: string;
  /** The element inserted into the parent. For components with internal structure
   *  (a field's label + input) this is the wrapper. */
  el: HTMLElement;
  /** Where children go, and where props are applied — the same element as `el` for
   *  simple components. */
  content: HTMLElement;
  props: Record<string, unknown>;
  listeners: Map<string, EventListener>;
  children: NodeId[];
  parent: NodeId | null;
}

export class Renderer {
  private readonly nodes = new Map<NodeId, RNode>();
  private readonly cb: RendererCallbacks;
  private readonly rootEl: HTMLElement;

  constructor(mount: HTMLElement, cb: RendererCallbacks) {
    this.cb = cb;
    musicHooks = { musicClock: cb.musicClock, musicSeek: cb.musicSeek };
    this.rootEl = mount;
    mount.classList.add('am-root');
    this.nodes.set(ROOT_NODE, {
      id: ROOT_NODE,
      tag: '__root__',
      el: mount,
      content: mount,
      props: {},
      listeners: new Map(),
      children: [],
      parent: null,
    });
  }

  /**
   * Apply a batch atomically.
   *
   * Ops are validated up front, before anything is mutated, so a batch containing
   * one bad op leaves the tree exactly as it was rather than half-applied — the
   * guest's model and the host's must not diverge (protocol.ts).
   */
  private bulkIn = new Set<NodeId>();
  private bulkOut = new Set<NodeId>();

  apply(ops: PatchOp[]): void {
    this.validate(ops);
    const ins = new Map<NodeId, number>();
    const outs = new Map<NodeId, number>();
    for (const op of ops) {
      if (op.op === 'insert') ins.set(op.parent, (ins.get(op.parent) || 0) + 1);
      if (op.op === 'remove' || op.op === 'detach') {
        const parent = this.nodes.get(op.id)?.parent;
        if (parent != null) outs.set(parent, (outs.get(parent) || 0) + 1);
      }
    }
    this.bulkIn = new Set([...ins].filter(([, n]) => n > BULK).map(([id]) => id));
    this.bulkOut = new Set([...outs].filter(([, n]) => n > BULK).map(([id]) => id));
    for (const op of ops) this.exec(op);
    if (!motionLive && typeof requestAnimationFrame === 'function') {
      requestAnimationFrame(() => requestAnimationFrame(() => { motionLive = true; }));
    }
  }

  /** Fold a node away before it leaves the tree, unless it is part of a bulk change. */
  private animateOut(id: NodeId): void {
    const node = this.nodes.get(id);
    if (!motionLive || !node || node.parent === null || this.bulkOut.has(node.parent)) return;
    if (node.el.offsetHeight > 420) return; // a whole page just goes; the next one fades in
    exit(node.el);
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
  private validate(ops: PatchOp[]): void {
    // Ids that will exist when each op runs, and the tag each one carries.
    const tags = new Map<NodeId, string>();
    for (const [id, node] of this.nodes) tags.set(id, node.tag);

    for (const op of ops) {
      switch (op.op) {
        case 'create': {
          if (tags.has(op.id)) throw new Error(`node ${op.id} already exists`);
          const def = findComponentByTag(op.tag);
          if (!def || def.planned) throw new Error(`unknown component tag "${op.tag}"`);
          tags.set(op.id, op.tag);
          break;
        }
        case 'insert': {
          if (!tags.has(op.id)) throw new Error(`insert of unknown node ${op.id}`);
          const parentTag = tags.get(op.parent);
          if (parentTag === undefined) throw new Error(`insert into unknown parent ${op.parent}`);
          if (parentTag !== '__root__' && !findComponentByTag(parentTag)?.container) {
            throw new Error(`${parentTag} cannot contain children`);
          }
          break;
        }
        case 'remove':
          // Destroyed: a later op in this same batch may not address it again.
          tags.delete(op.id);
          break;
        // detach keeps the node alive, so its id stays known.
        // prop/listen against an unknown node are tolerated: a patch can
        // legitimately race a removal the guest already performed.
      }
    }
  }

  private exec(op: PatchOp): void {
    try {
      switch (op.op) {
        case 'create':
          this.create(op.id, op.tag);
          break;
        case 'prop':
          this.setProp(op.id, op.name, op.value);
          break;
        case 'insert':
          this.insert(op.id, op.parent, op.before);
          break;
        case 'remove':
          this.animateOut(op.id);
          this.remove(op.id);
          break;
        case 'detach': {
          // Out of the tree, still alive — the guest may insert it again.
          this.animateOut(op.id);
          const node = this.nodes.get(op.id);
          if (node) this.detach(node);
          break;
        }
        case 'listen':
          this.listen(op.id, op.event, op.on);
          break;
      }
    } catch (err) {
      // One failed op must not abandon the rest of an already-validated batch.
      this.cb.onError(err, `renderer.${op.op}`);
    }
  }

  // ─── Tree ops ──────────────────────────────────────────────────────────────

  private create(id: NodeId, tag: string): void {
    const built = build(tag);
    const node: RNode = {
      id,
      tag,
      el: built.el,
      content: built.content,
      props: {},
      listeners: new Map(),
      children: [],
      parent: null,
    };
    built.el.dataset.amId = String(id);
    this.nodes.set(id, node);
    // Apply each component's defaults through the same path props take, so there is
    // exactly one place that knows how a prop maps to the DOM.
    for (const [k, v] of Object.entries(built.defaults)) this.setProp(id, k, v);
  }

  private setProp(id: NodeId, name: string, value: unknown): void {
    const node = this.nodes.get(id);
    if (!node) return;
    // Undeclared props are dropped rather than fatal: the SDK already throws at the
    // call site for a typo, so anything arriving here is a version mismatch, where
    // ignoring the unknown prop degrades better than refusing to draw.
    if (!allowedProps(node.tag).includes(name)) return;
    if (value === undefined) delete node.props[name];
    else node.props[name] = value;
    applyProps(node);
  }

  private insert(id: NodeId, parentId: NodeId, before: NodeId | null): void {
    const node = this.nodes.get(id);
    const parent = this.nodes.get(parentId);
    if (!node || !parent) return;
    if (node.parent !== null) {
      // A move (the reply box going to another comment) folds away where it was.
      this.animateOut(id);
      this.detach(node);
    }
    const beforeNode = before !== null ? this.nodes.get(before) : null;
    parent.content.insertBefore(node.el, beforeNode ? beforeNode.el : null);
    const at = beforeNode ? parent.children.indexOf(beforeNode.id) : -1;
    if (at >= 0) parent.children.splice(at, 0, id);
    else parent.children.push(id);
    node.parent = parentId;
    if (motionLive && !this.bulkIn.has(parentId) && parent.content.isConnected && parent.tag !== 'footer') {
      enter(node.el);
    }
    // A footer's layout is a function of its children, and children arrive as
    // inserts rather than as prop changes — so without this a footer shows every
    // page at once until something unrelated patches a prop.
    if (parent.tag === 'footer') applyProps(parent);
  }

  private detach(node: RNode): void {
    const parent = node.parent !== null ? this.nodes.get(node.parent) : null;
    if (parent) {
      const at = parent.children.indexOf(node.id);
      if (at >= 0) parent.children.splice(at, 1);
    }
    node.el.remove();
    node.parent = null;
  }

  private remove(id: NodeId): void {
    const node = this.nodes.get(id);
    if (!node || id === ROOT_NODE) return;
    for (const child of [...node.children]) this.remove(child);
    for (const [event, fn] of node.listeners) eventTarget(node).removeEventListener(domEvent(node.tag, event), fn);
    node.listeners.clear();
    const parentId = node.parent;
    this.detach(node);
    this.nodes.delete(id);
    // Same reason as insert: removing a page renumbers the rest.
    const parent = parentId !== null ? this.nodes.get(parentId) : undefined;
    if (parent?.tag === 'footer') applyProps(parent);
  }

  private listen(id: NodeId, event: string, on: boolean): void {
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

    const fn: EventListener = (e) => {
      if (node.props.disabled) return;
      // null means "this DOM event is not the Alline event" — a keydown that wasn't
      // Enter, a tap inside the sheet rather than on the scrim.
      const payload = eventPayload(node, event, e);
      if (payload === null) return;
      // A tab tap switches the page HERE, before the guest hears about it. The SDK
      // mirrors `selected` silently (no patch comes back), so waiting for the guest
      // meant a tap that never switched anything. Android does the same.
      if (((node.tag === 'footer' || node.tag === 'chips') && event === 'change' ||
          node.tag === 'dropdown' && event === 'select') && typeof payload.selected === 'number') {
        node.props.selected = payload.selected;
        applyProps(node);
      }
      this.cb.onEvent(id, event, payload);
    };
    node.listeners.set(event, fn);
    target.addEventListener(domEvent(node.tag, event), fn);
    // A row the Mini App listens to is a list item: show it as pressable.
    if (node.tag === 'row' && event === 'click') node.el.classList.add('am-pressable');
  }

  destroy(): void {
    for (const id of [...this.nodes.keys()]) if (id !== ROOT_NODE) this.remove(id);
    this.rootEl.replaceChildren();
  }
}

// ─── Component construction ──────────────────────────────────────────────────
//
// One entry per registry tag. Each returns the wrapper element, the element children
// and props attach to, and any default props — expressed as props so they flow
// through applyProps like everything else.

interface Built {
  el: HTMLElement;
  content: HTMLElement;
  defaults: Record<string, unknown>;
}

function el(tag: string, cls: string): HTMLElement {
  const node = document.createElement(tag);
  node.className = cls;
  return node;
}

function build(tag: string): Built {
  switch (tag) {
    case 'text': {
      const node = el('p', 'am-text');
      return { el: node, content: node, defaults: { style: 'body' } };
    }
    case 'button': {
      const node = el('button', 'am-button');
      (node as HTMLButtonElement).type = 'button';
      const label = el('span', 'am-button-label');
      node.append(label);
      return { el: node, content: node, defaults: { style: 'primary' } };
    }
    case 'field': {
      // label + control, so `label` is a real <label> for screen readers rather than
      // decorative text floating above an unlabelled input.
      const wrap = el('div', 'am-field');
      const label = el('label', 'am-field-label');
      const input = el('input', 'am-field-input');
      (input as HTMLInputElement).type = 'text';
      label.hidden = true;
      wrap.append(label, input);
      return { el: wrap, content: input, defaults: { type: 'text' } };
    }
    case 'image': {
      const node = el('img', 'am-image');
      (node as HTMLImageElement).loading = 'lazy';
      (node as HTMLImageElement).decoding = 'async';
      // Deny-by-default: nothing renders until a src passes assetUrl().
      (node as HTMLImageElement).referrerPolicy = 'no-referrer';
      return { el: node, content: node, defaults: { shape: 'rounded', fit: 'cover' } };
    }
    case 'dropdown': {
      // A native <select> renders as the OS widget, which looks like neither
      // Alline nor the rest of the Mini App and cannot be animated. This is the
      // same control drawn by Alline: a button plus a menu the host owns.
      const wrap = el('div', 'am-dropdown');
      const button = el('button', 'am-dd-button');
      (button as HTMLButtonElement).type = 'button';
      button.setAttribute('aria-haspopup', 'listbox');
      button.setAttribute('aria-expanded', 'false');
      const label = el('span', 'am-dd-label');
      const chev = el('span', 'am-dd-chev');
      chev.innerHTML =
        '<svg viewBox="0 0 16 16" aria-hidden="true"><path d="M3.204 5h9.592L8 10.481z"/></svg>';
      button.append(label, chev);
      const menu = el('div', 'am-dd-menu');
      menu.setAttribute('role', 'listbox');
      menu.hidden = true;
      wrap.append(button, menu);

      // Open/close lives entirely in the host. The guest never learns that a
      // menu was opened — only which option was finally chosen.
      const close = () => {
        if (menu.hidden) return;
        menu.classList.remove('am-open');
        button.setAttribute('aria-expanded', 'false');
        // Let the collapse animation finish before it leaves the layout.
        window.setTimeout(() => {
          if (!menu.classList.contains('am-open')) menu.hidden = true;
        }, 140);
      };
      const open = () => {
        if (!menu.hidden) return;
        menu.hidden = false;
        button.setAttribute('aria-expanded', 'true');
        // Next frame, so the browser has a closed state to animate FROM.
        requestAnimationFrame(() => menu.classList.add('am-open'));
      };
      button.addEventListener('click', (e) => {
        e.stopPropagation();
        if (menu.hidden) open(); else close();
      });
      // Any click elsewhere, or Escape, dismisses it.
      document.addEventListener('click', close);
      wrap.addEventListener('keydown', (e) => {
        if ((e as KeyboardEvent).key === 'Escape') { e.stopPropagation(); close(); }
      });
      (wrap as unknown as { _amClose?: () => void })._amClose = close;
      return { el: wrap, content: wrap, defaults: {} };
    }
    case 'chart': {
      // SVG, not canvas: it scales, it inherits the theme's colours through CSS
      // variables, and every mark stays a real element the browser can hit-test
      // for hover. A canvas would need all three rebuilt by hand.
      const wrap = el('figure', 'am-chart');
      const head = el('figcaption', 'am-chart-head');
      const title = el('div', 'am-chart-title');
      title.hidden = true;
      head.append(title);
      const plot = el('div', 'am-chart-plot');
      const svg = document.createElementNS(SVG_NS, 'svg');
      // NO preserveAspectRatio="none". Stretching the viewBox to fit the width
      // scales x and y by different factors, which turns every circle into an
      // oval and makes a 2px stroke thicker on one axis than the other. The
      // viewBox is set to the element's real pixel size instead, so one unit is
      // one pixel and geometry means what it says.
      svg.setAttribute('role', 'img');
      plot.append(svg);
      const tip = el('div', 'am-chart-tip');
      tip.hidden = true;
      plot.append(tip);
      if (typeof ResizeObserver !== 'undefined') {
        const ro = new ResizeObserver(() => {
          const last = (wrap as unknown as { _amChart?: Record<string, unknown> })._amChart;
          if (last) drawChart(wrap, last, true);   // resize: no animation
        });
        ro.observe(plot);
      }
      const axis = el('div', 'am-chart-axis');
      const caption = el('div', 'am-chart-caption');
      caption.hidden = true;
      wrap.append(head, plot, axis, caption);
      return { el: wrap, content: wrap, defaults: { type: 'line', color: 'blue' } };
    }
    case 'card': {
      const wrap = el('section', 'am-card');
      const title = el('h2', 'am-card-title');
      title.hidden = true;
      const body = el('div', 'am-card-body');
      wrap.append(title, body);
      return { el: wrap, content: body, defaults: {} };
    }
    case 'list': {
      const node = el('div', 'am-list');
      return { el: node, content: node, defaults: {} };
    }
    case 'row': {
      const node = el('div', 'am-row');
      return { el: node, content: node, defaults: { gap: 2, align: 'center', justify: 'start' } };
    }
    case 'column': {
      const node = el('div', 'am-column');
      return { el: node, content: node, defaults: { gap: 2, align: 'stretch', justify: 'start' } };
    }
    case 'grid': {
      const node = el('div', 'am-grid');
      return { el: node, content: node, defaults: { columns: 3, gap: 3 } };
    }
    case 'chips': {
      const node = el('div', 'am-chips');
      node.setAttribute('role', 'tablist');
      return { el: node, content: node, defaults: { selected: 0 } };
    }
    case 'icon': {
      const node = el('span', 'am-icon');
      node.setAttribute('aria-hidden', 'true');
      return { el: node, content: node, defaults: { size: 'medium' } };
    }
    case 'avatar': {
      const node = el('span', 'am-avatar');
      node.setAttribute('role', 'img');
      return { el: node, content: node, defaults: { size: 'medium' } };
    }
    case 'modal': {
      const wrap = el('div', 'am-modal');
      const sheet = el('div', 'am-modal-sheet');
      const title = el('h2', 'am-modal-title');
      title.hidden = true;
      const body = el('div', 'am-modal-body');
      const grip = el('div', 'am-modal-grip');
      // A full sheet's way back down (Apple Music's chevron).
      const chev = el('button', 'am-modal-chev') as HTMLButtonElement;
      chev.type = 'button';
      chev.setAttribute('aria-label', 'Close');
      chev.innerHTML = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 9l7 7 7-7" fill="none" stroke="currentColor" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round"/></svg>';
      sheet.append(chev, grip, title, body);
      wrap.append(sheet);
      wrap.hidden = true;
      return { el: wrap, content: body, defaults: { open: false } };
    }
    case 'musicprogress': {
      const node = el('div', 'am-mprog');
      const bar = el('div', 'am-mprog-bar');
      bar.append(el('div', 'am-mprog-fill'));
      const times = el('div', 'am-mprog-times');
      times.append(el('span', 'am-mprog-a'), el('span', 'am-mprog-b'));
      node.append(bar, times);
      wireProgress(node);
      return { el: node, content: node, defaults: {} };
    }
    case 'back': {
      const node = el('button', 'am-back');
      (node as HTMLButtonElement).type = 'button';
      node.setAttribute('aria-label', 'Back');
      const mark = el('span', 'am-back-icon');
      const text = el('span', 'am-back-label');
      text.hidden = true;
      node.append(mark, text);
      return { el: node, content: node, defaults: { visible: true, placement: 'inline', icon: 'chevron', style: 'glass' } };
    }
    case 'spacer': {
      const node = el('div', 'am-spacer');
      return { el: node, content: node, defaults: {} };
    }
    case 'empty': {
      // Icon, title, message, then the developer's own children (an action) in a
      // slot of their own, so a retry button never lands above the headline.
      const wrap = el('div', 'am-empty');
      wrap.setAttribute('role', 'status');
      const mark = el('div', 'am-empty-mark');
      const title = el('p', 'am-empty-title');
      const msg = el('p', 'am-empty-msg');
      const actions = el('div', 'am-empty-actions');
      wrap.append(mark, title, msg, actions);
      return { el: wrap, content: actions, defaults: {} };
    }
    case 'footer': {
      // Pages go in `content`, so the guest's children land there and the tab bar
      // is never something a Mini App can put nodes into. The bar is drawn from
      // `options` by applyProps and is not part of the child list at all.
      const wrap = el('div', 'am-footer');
      const pages = el('div', 'am-footer-pages');
      const bar = el('nav', 'am-footer-bar');
      bar.setAttribute('role', 'tablist');
      wrap.append(pages, bar);
      return { el: wrap, content: pages, defaults: { selected: 0 } };
    }
    case 'video': {
      const wrap = el('div', 'am-video');
      const node = el('video', 'am-video-el') as HTMLVideoElement;
      // playsInline or iOS Safari hijacks the whole screen on play.
      node.playsInline = true;
      node.preload = 'metadata';
      wrap.append(node);
      return { el: wrap, content: node, defaults: { shape: 'rounded' } };
    }
    default:
      // Unreachable: validate() rejects unknown tags before exec() runs.
      throw new Error(`no renderer for tag "${tag}"`);
  }
}

// ─── Prop application ────────────────────────────────────────────────────────

const TEXT_STYLES = new Set(['title', 'heading', 'body', 'caption']);
const BUTTON_STYLES = new Set(['primary', 'secondary', 'destructive', 'plain']);
const AVATAR_SIZES = new Set(['small', 'medium', 'large']);

/** Up to two initials, from the first and last word. */
function initials(name: string): string {
  const words = name.split(/\s+/).filter(Boolean);
  if (!words.length) return '?';
  const first = Array.from(words[0])[0] || '';
  const last = words.length > 1 ? Array.from(words[words.length - 1])[0] || '' : '';
  return (first + last).toUpperCase();
}
const SHAPES = new Set(['square', 'rounded', 'circle']);
const VIDEO_SHAPES = new Set(['square', 'rounded']);
const BACK_PLACEMENTS = new Set(['corner', 'inline']);
const BACK_ICONS = new Set(['chevron', 'arrow', 'close', 'none']);
const BACK_STYLES = new Set(['glass', 'plain', 'text']);
const FITS = new Set(['cover', 'contain']);
const FIELD_TYPES = new Set(['text', 'number', 'password', 'email', 'multiline']);
const ALIGN = new Set(['start', 'center', 'end', 'stretch']);
const JUSTIFY = new Set(['start', 'center', 'end', 'between']);

const str = (v: unknown, fallback = ''): string => (typeof v === 'string' ? v : typeof v === 'number' ? String(v) : fallback);
const bool = (v: unknown): boolean => v === true;
const oneOf = (v: unknown, set: Set<string>, fallback: string): string => (typeof v === 'string' && set.has(v) ? v : fallback);

/**
 * Resolve an image source.
 *
 * A Mini App's sandbox has no network (CSP `default-src 'none'`), so an unrestricted
 * `src` would be the one way to leak data outward — an image request to an attacker's
 * host with the payload in the query string. Only packaged assets and Alline's own
 * media hosts are allowed, and anything else renders nothing.
 */
function assetUrl(v: unknown): string | null {
  const raw = str(v).trim();
  if (!raw) return null;
  // Packaged asset, e.g. "icon.png" or "img/logo.svg", resolved against the bundle.
  if (/^[\w][\w.\-/]*$/.test(raw) && !raw.includes('..')) return `./assets/${raw}`;
  try {
    const url = new URL(raw, location.href);
    if (url.protocol !== 'https:') return null;
    const host = url.hostname.toLowerCase();
    if (host === 'allinechat.com' || host.endsWith('.allinechat.com')) return url.href;
    // Apple Music cover art (Alline.Music). Apple's own CDN, never a host a Mini
    // App controls, so it cannot carry anything out.
    if (host.endsWith('.mzstatic.com')) return url.href;
    return null;
  } catch {
    return null;
  }
}

/**
 * Resolve a video source.
 *
 * Deliberately wider than assetUrl: any https host is allowed, because sharing a
 * video BY URL is the whole point of the feature and every such URL is
 * third-party by definition.
 *
 * The cost is real and worth stating. A <video src> is a network request the
 * sandbox's CSP does not make, so a Mini App can learn a viewer's IP address and
 * rough location by pointing a "video" at a host it controls, and can use the
 * request as a beacon. That is the same exposure as any web page embedding
 * remote media, but it is strictly more than an Alline Mini App otherwise has.
 *
 * If that trade stops being acceptable, the fix is to ingest remote videos
 * server-side and serve them from Alline — at which point this function becomes
 * assetUrl and nothing else changes.
 */
/**
 * blob: URLs the HOST created for media the user just picked (web: the file
 * picker). Only these: a blob: URL names something in Alline's own page, so a
 * Mini App must never be able to point a player at an arbitrary one.
 */
const pickedMedia = new Set<string>();
export function allowPickedMedia(url: string): void {
  if (typeof url === 'string' && url.startsWith('blob:')) pickedMedia.add(url);
}

function mediaUrl(v: unknown): string | null {
  const raw = str(v).trim();
  if (!raw) return null;
  if (raw.startsWith('blob:')) return pickedMedia.has(raw) ? raw : null;
  if (/^[\w][\w.\-/]*$/.test(raw) && !raw.includes('..')) return `./assets/${raw}`;
  try {
    const url = new URL(raw, location.href);
    return url.protocol === 'https:' ? url.href : null;
  } catch {
    return null;
  }
}

function applyProps(node: RNode): void {
  const p = node.props;
  const { el: root, content } = node;

  switch (node.tag) {
    case 'text': {
      content.textContent = str(p.text);
      content.dataset.style = oneOf(p.style, TEXT_STYLES, 'body');
      if (p.weight === 'regular' || p.weight === 'bold') content.dataset.weight = p.weight;
      else delete content.dataset.weight;
      content.dataset.align = oneOf(p.align, ALIGN, 'start');
      content.classList.toggle('am-muted', bool(p.muted));
      // Sticky positioning is exactly this behaviour, so the web renderer gets it
      // for free where Compose needs an explicit scroll-offset translation.
      content.classList.toggle('am-following', bool(p.following));
      break;
    }
    case 'button': {
      const btn = content as HTMLButtonElement;
      (btn.querySelector('.am-button-label') as HTMLElement).textContent = str(p.text);
      setIcon(btn, str(p.icon), 'am-button-icon');
      btn.dataset.style = oneOf(p.style, BUTTON_STYLES, 'primary');
      btn.dataset.size = p.size === 'small' ? 'small' : p.size === 'large' ? 'large' : 'regular';
      // No label, just an icon: a round icon button (play, send…), named for
      // screen readers by `label`.
      const iconOnly = !str(p.text) && !!str(p.icon);
      btn.classList.toggle('am-icon-only', iconOnly);
      if (str(p.label)) btn.setAttribute('aria-label', str(p.label));
      else btn.removeAttribute('aria-label');
      btn.disabled = bool(p.disabled) || bool(p.loading);
      btn.classList.toggle('am-loading', bool(p.loading));
      // Announce the busy state instead of only showing a spinner.
      btn.setAttribute('aria-busy', String(bool(p.loading)));
      break;
    }
    case 'field': {
      const label = root.querySelector('.am-field-label') as HTMLLabelElement;
      const type = oneOf(p.type, FIELD_TYPES, 'text');

      // multiline needs a <textarea>, so the control is swapped in place — carrying
      // listeners and value across, since the guest holds one node id for both.
      const wantTag = type === 'multiline' ? 'TEXTAREA' : 'INPUT';
      if (content.tagName !== wantTag) {
        const next = el(wantTag === 'TEXTAREA' ? 'textarea' : 'input', 'am-field-input');
        if (wantTag === 'INPUT') (next as HTMLInputElement).type = type === 'multiline' ? 'text' : type;
        for (const [event, fn] of node.listeners) {
          content.removeEventListener(domEvent(node.tag, event), fn);
          next.addEventListener(domEvent(node.tag, event), fn);
        }
        content.replaceWith(next);
        node.content = next;
      }

      const input = node.content as HTMLInputElement | HTMLTextAreaElement;
      if (input.tagName === 'INPUT') (input as HTMLInputElement).type = type;
      input.placeholder = str(p.placeholder);
      input.disabled = bool(p.disabled);
      if (typeof p.maxLength === 'number' && p.maxLength > 0) input.maxLength = p.maxLength;
      root.dataset.shape = p.shape === 'pill' && type !== 'multiline' ? 'pill' : 'rounded';
      // Focus on the false → true edge only, so unrelated patches never steal it.
      if (bool(p.focused) && !input.dataset.focused) requestAnimationFrame(() => input.focus());
      if (bool(p.focused)) input.dataset.focused = '1'; else delete input.dataset.focused;
      // Only write when it differs, or every keystroke would reset the caret.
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
    case 'empty': {
      const mark = root.querySelector('.am-empty-mark') as HTMLElement;
      const loading = bool(p.loading);
      mark.classList.toggle('am-empty-loading', loading);
      mark.textContent = '';
      if (!loading) {
        const ic = iconSvg(str(p.icon), 'am-empty-icon');
        if (ic) mark.append(ic);
      }
      mark.hidden = !loading && !mark.firstChild;
      root.setAttribute('aria-busy', String(loading));
      (root.querySelector('.am-empty-title') as HTMLElement).textContent = str(p.title);
      const msg = root.querySelector('.am-empty-msg') as HTMLElement;
      msg.textContent = str(p.message);
      msg.hidden = !str(p.message);
      break;
    }
    case 'footer': {
      const options = Array.isArray(p.options) ? p.options.map((o) => str(o)) : [];
      const icons = Array.isArray(p.icons) ? p.icons.map((i) => str(i)) : [];
      const bar = root.querySelector('.am-footer-bar') as HTMLElement;

      // Clamp rather than blank: a `selected` past the end is a developer bug,
      // and showing the last tab is far easier to diagnose than an empty screen.
      const selected = options.length
        ? Math.min(Math.max(Math.trunc(Number(p.selected) || 0), 0), options.length - 1)
        : 0;

      // Rebuild the bar only when the labels actually changed. Rebuilding on every
      // patch would destroy the button the user is mid-tap on.
      const signature = options.join('\u0000') + '\u0001' + icons.join('\u0000');
      if (bar.dataset.sig !== signature) {
        bar.dataset.sig = signature;
        bar.textContent = '';
        options.forEach((label, i) => {
          const tab = el('button', 'am-footer-tab');
          (tab as HTMLButtonElement).type = 'button';
          tab.dataset.index = String(i);
          tab.setAttribute('role', 'tab');
          const ic = iconSvg(icons[i], 'am-footer-icon');
          if (ic) tab.append(ic);
          const txt = el('span', 'am-footer-label');
          txt.textContent = label;
          tab.append(txt);
          bar.append(tab);
        });
      }

      for (const tab of Array.from(bar.children) as HTMLElement[]) {
        const on = Number(tab.dataset.index) === selected;
        tab.classList.toggle('am-on', on);
        tab.setAttribute('aria-selected', String(on));
        (tab as HTMLButtonElement).tabIndex = on ? 0 : -1;
      }

      // One page per option, by position. Read off the DOM rather than
      // node.children, which holds ids and not nodes.
      const pages = Array.from(content.children) as HTMLElement[];
      // A tab switch slides the new page in from the side it is on.
      const before = Number(root.dataset.shown ?? selected);
      root.dataset.shown = String(selected);
      if (motionLive && before !== selected && pages[selected]) {
        const page = pages[selected];
        requestAnimationFrame(() => pageIn(page, selected > before ? 1 : -1));
      }
      pages.forEach((page, i) => {
        const isPage = i < options.length;
        page.hidden = !isPage || i !== selected;
        page.classList.toggle('am-footer-page', isPage);
      });
      if (pages.length > options.length) {
        console.warn(
          `AllineFooter: ${pages.length} pages but only ${options.length} tabs — ` +
            'the extra pages can never be reached. Children match options by position.',
        );
      }
      break;
    }
    case 'video': {
      const v = content as HTMLVideoElement;
      const thumb = bool(p.thumbnail);
      root.classList.toggle('am-thumb', thumb);
      // A thumbnail is a still: the frame a little in, so it is not a black
      // first frame, and no player. A player gets Alline's controls.
      if (!thumb) attachPlayer(root, v);
      let src = mediaUrl(p.src);
      if (src && thumb && !src.includes('#')) src += '#t=0.5';
      if (src) {
        // Only touch .src when it changed, or assigning it restarts playback on
        // every unrelated prop patch.
        if (v.getAttribute('src') !== src) v.src = src;
      } else {
        v.removeAttribute('src');
      }
      if (thumb && !root.querySelector('.am-thumb-mark')) {
        const mark = el('span', 'am-thumb-mark');
        const ic = iconSvg('play', 'am-thumb-ico');
        if (ic) mark.append(ic);
        root.append(mark);
      }
      const poster = mediaUrl(p.poster);
      if (poster) v.poster = poster;
      else v.removeAttribute('poster');
      v.title = str(p.title);
      v.loop = bool(p.loop);
      // Autoplay is only ever allowed muted, and browsers enforce that anyway —
      // so asking for autoplay implies muted rather than silently doing nothing.
      v.muted = bool(p.muted) || bool(p.autoplay);
      v.autoplay = bool(p.autoplay);
      root.dataset.shape = oneOf(p.shape, VIDEO_SHAPES, 'rounded');
      break;
    }
    case 'image': {
      const img = content as HTMLImageElement;
      const src = assetUrl(p.src);
      if (src) img.src = src;
      else img.removeAttribute('src');
      img.alt = str(p.alt);
      img.dataset.shape = oneOf(p.shape, SHAPES, 'rounded');
      img.dataset.fit = oneOf(p.fit, FITS, 'cover');
      if (p.size === 'small' || p.size === 'medium' || p.size === 'large') img.dataset.size = p.size;
      else delete img.dataset.size;
      break;
    }
    case 'dropdown': {
      const wrap = content as HTMLElement;
      const label = wrap.querySelector('.am-dd-label') as HTMLElement;
      const menu = wrap.querySelector('.am-dd-menu') as HTMLElement;
      const options = Array.isArray(p.options) ? p.options.map((o) => str(o)) : [];
      const placeholder = str(p.placeholder);
      const selected = typeof p.selected === 'number' ? p.selected : -1;
      const valid = selected >= 0 && selected < options.length;

      // Rebuild only when the options actually changed, so reassigning an unrelated
      // prop does not close an open menu under the user's finger.
      const signature = JSON.stringify([options, placeholder]);
      if (wrap.dataset.sig !== signature) {
        wrap.dataset.sig = signature;
        menu.replaceChildren();
        options.forEach((text, i) => {
          const item = el('button', 'am-dd-item');
          (item as HTMLButtonElement).type = 'button';
          item.setAttribute('role', 'option');
          item.dataset.index = String(i);
          item.textContent = text; // textContent, never innerHTML
          // Staggered entrance — cheap, and it makes the menu read as one object
          // unfolding rather than a block appearing.
          item.style.setProperty('--am-dd-i', String(i));
          menu.append(item);
        });
      }
      wrap.dataset.selected = valid ? String(selected) : '';
      label.textContent = valid ? options[selected] : (placeholder || 'Select…');
      label.classList.toggle('am-placeholder', !valid);
      menu.querySelectorAll('.am-dd-item').forEach((n) => {
        const item = n as HTMLElement;
        const on = valid && Number(item.dataset.index) === selected;
        item.classList.toggle('am-sel', on);
        item.setAttribute('aria-selected', on ? 'true' : 'false');
      });
      break;
    }
    case 'chart': {
      drawChart(content as HTMLElement, p);
      break;
    }
    case 'card': {
      const title = root.querySelector('.am-card-title') as HTMLElement;
      const text = str(p.title);
      title.textContent = text;
      title.hidden = !text;
      break;
    }
    case 'row':
    case 'column': {
      content.dataset.align = oneOf(p.align, ALIGN, node.tag === 'row' ? 'center' : 'stretch');
      content.dataset.justify = oneOf(p.justify, JUSTIFY, 'start');
      content.style.gap = `calc(var(--am-unit) * ${clampUnit(p.gap, 2)})`;
      if (node.tag === 'row') content.classList.toggle('am-wrap', bool(p.wrap));
      if (node.tag === 'column') content.classList.toggle('am-narrow', bool(p.narrow));
      if (node.tag === 'column') content.classList.toggle('am-line', bool(p.line));
      if (node.tag === 'column') content.classList.toggle('am-rail', bool(p.rail));
      if (node.tag === 'column') content.classList.toggle('am-branch', bool(p.branch));
      break;
    }
    case 'grid': {
      const cols = Math.max(1, Math.min(6, Math.trunc(Number(p.columns) || 3)));
      content.style.setProperty('--am-cols', String(cols));
      content.style.gap = `calc(var(--am-unit) * ${clampUnit(p.gap, 3)})`;
      break;
    }
    case 'chips': {
      const options = Array.isArray(p.options) ? p.options.map((o) => str(o)) : [];
      const selected = options.length
        ? Math.min(Math.max(Math.trunc(Number(p.selected) || 0), 0), options.length - 1)
        : 0;
      const sig = options.join('\u0000');
      if (content.dataset.sig !== sig) {
        content.dataset.sig = sig;
        content.textContent = '';
        options.forEach((label, i) => {
          const chip = el('button', 'am-chip') as HTMLButtonElement;
          chip.type = 'button';
          chip.setAttribute('role', 'tab');
          chip.dataset.index = String(i);
          chip.textContent = label;
          content.append(chip);
        });
      }
      for (const chip of Array.from(content.children) as HTMLElement[]) {
        const on = Number(chip.dataset.index) === selected;
        chip.classList.toggle('am-on', on);
        chip.setAttribute('aria-selected', String(on));
      }
      break;
    }
    case 'icon': {
      root.dataset.size = oneOf(p.size, AVATAR_SIZES, 'medium');
      root.classList.toggle('am-muted', bool(p.muted));
      setIcon(root, str(p.name), 'am-icon-svg');
      break;
    }
    case 'avatar': {
      const name = str(p.name).trim();
      root.dataset.size = oneOf(p.size, AVATAR_SIZES, 'medium');
      root.setAttribute('aria-label', name || 'Profile picture');
      const src = assetUrl(p.src);
      const img = root.querySelector('img') as HTMLImageElement | null;
      if (src) {
        if (!img || img.getAttribute('src') !== src) {
          const next = document.createElement('img');
          next.alt = '';
          next.decoding = 'async';
          next.referrerPolicy = 'no-referrer';
          // A missing or blocked picture falls back to the initials, never a broken icon.
          next.onerror = () => { next.remove(); root.dataset.initials = initials(name); };
          next.src = src;
          root.textContent = '';
          root.append(next);
        }
        delete root.dataset.initials;
      } else {
        img?.remove();
        root.dataset.initials = initials(name);
      }
      break;
    }
    case 'modal': {
      const title = root.querySelector('.am-modal-title') as HTMLElement;
      const text = str(p.title);
      title.textContent = text;
      title.hidden = !text;
      const open = bool(p.open);
      const sheet = root.querySelector('.am-modal-sheet') as HTMLElement;
      sheet.dataset.size = p.size === 'full' ? 'full' : 'auto';
      paintAmbient(sheet, str(p.ambient));
      // Slide out rather than vanish: keep it on screen for the exit animation.
      const w = root as HTMLElement & { _amHide?: ReturnType<typeof setTimeout> };
      clearTimeout(w._amHide);
      if (open) {
        root.hidden = false;
        root.classList.remove('am-closing');
        root.classList.add('am-open');
      } else if (!root.hidden) {
        root.classList.remove('am-open');
        root.classList.add('am-closing');
        w._amHide = setTimeout(() => { root.hidden = true; root.classList.remove('am-closing'); }, 260);
      }
      break;
    }
    case 'musicprogress': {
      root.dataset.song = str(p.song);
      const d = Number(p.durationMs);
      root.dataset.dur = String(Number.isFinite(d) && d > 0 ? d : 30_000);
      progressEls.add(root);
      tickProgress();
      break;
    }
    case 'back': {
      root.hidden = p.visible === false;
      const icon = oneOf(p.icon, BACK_ICONS, 'chevron');
      const label = str(p.label);
      root.dataset.placement = oneOf(p.placement, BACK_PLACEMENTS, 'inline');
      root.dataset.icon = icon;
      root.dataset.style = oneOf(p.style, BACK_STYLES, 'glass');
      const mark = root.querySelector('.am-back-icon') as HTMLElement;
      const text = root.querySelector('.am-back-label') as HTMLElement;
      mark.hidden = icon === 'none';
      text.textContent = label;
      text.hidden = !label;
      // The label names the control when there is one; otherwise the icon has
      // to carry the whole meaning for a screen reader.
      root.setAttribute('aria-label', label || 'Back');
      break;
    }
    case 'spacer': {
      if (typeof p.size === 'number') {
        root.style.flex = '0 0 auto';
        root.style.minHeight = `calc(var(--am-unit) * ${clampUnit(p.size, 0)})`;
        root.style.minWidth = `calc(var(--am-unit) * ${clampUnit(p.size, 0)})`;
      } else {
        root.style.flex = '1 1 auto';
        root.style.minHeight = '';
        root.style.minWidth = '';
      }
      break;
    }
  }
}

/** Spacing is in Alline units, and clamped — a Mini App must not be able to push
 *  content off-screen or blow out layout with an absurd gap. */
function clampUnit(v: unknown, fallback: number): number {
  const n = typeof v === 'number' && Number.isFinite(v) ? v : fallback;
  return Math.max(0, Math.min(24, n));
}

// ─── Icons ───────────────────────────────────────────────────────────────────

/**
 * An Alline icon as an inline <svg>, or null for an unknown or empty name.
 * Built with createElementNS from generated geometry — never from a string a Mini
 * App supplied, which only ever selects a key.
 */
function iconSvg(name: string | undefined, cls: string): SVGSVGElement | null {
  const symbol = name ? ICON_SYMBOLS[name.toLowerCase()] : undefined;
  const paths = symbol ? ICON_PATHS[symbol] : undefined;
  if (!paths) return null;
  const svg = document.createElementNS(SVG_NS, 'svg');
  svg.setAttribute('viewBox', `0 0 ${ICON_VIEWPORT} ${ICON_VIEWPORT}`);
  svg.setAttribute('fill', 'currentColor');
  svg.setAttribute('aria-hidden', 'true');
  svg.setAttribute('class', cls);
  for (const d of paths) {
    const path = document.createElementNS(SVG_NS, 'path');
    path.setAttribute('d', d);
    svg.append(path);
  }
  return svg;
}

/** Put (or replace, or remove) the icon at the start of `host`. */
function setIcon(host: HTMLElement, name: string, cls: string): void {
  const current = host.querySelector(':scope > .' + cls) as SVGElement | null;
  if (current && current.dataset.icon === name) return;
  const was = current?.dataset.icon || '';
  current?.remove();
  const next = iconSvg(name, cls);
  if (!next) return;
  next.dataset.icon = name;
  host.prepend(next);
  // An outline turning into its filled twin (heart → heart-fill, star → star-fill)
  // is a like or a favourite landing: celebrate it, there and then.
  // Any other swap (play → pause) turns over in place rather than jumping.
  if (was && name !== was + '-fill') {
    next.classList.add('am-swap');
    setTimeout(() => next.classList.remove('am-swap'), 320);
  }
  if (was && name === was + '-fill') {
    next.classList.add('am-pop');
    const burst = el('span', 'am-burst');
    burst.style.left = `${next.getBoundingClientRect().left - host.getBoundingClientRect().left + next.getBoundingClientRect().width / 2}px`;
    host.append(burst);
    setTimeout(() => { burst.remove(); next.classList.remove('am-pop'); }, 600);
  }
}

// ─── Events ──────────────────────────────────────────────────────────────────

/**
 * Which element carries a component's listeners.
 *
 * `content` for most components, because that is the interactive control. A modal is
 * the exception: dismissal is a tap on the scrim, which is the wrapper — listening on
 * the body would mean the close event could never fire.
 */
function eventTarget(node: RNode): HTMLElement {
  // The footer listens on its wrapper: the tab bar is a sibling of `content`
  // (which holds the pages), so listening on content would never see a tap.
  if (node.tag === 'modal' || node.tag === 'footer') return node.el;
  return node.content;
}

const SVG_NS = 'http://www.w3.org/2000/svg';
const CHART_TYPES = new Set(['line', 'bar', 'area']);

/** The eight chart slots. Names, not hex: a Mini App picks identity, Alline keeps
 *  the guarantee that the colour is CVD-separable and legible in both themes. */
const CHART_COLORS = new Set(['blue', 'orange', 'aqua', 'yellow', 'magenta', 'green', 'violet', 'red']);

/** Nice round axis maximum, so the top of the plot is a number a person would say. */
function niceMax(v: number): number {
  if (!(v > 0)) return 1;
  const mag = Math.pow(10, Math.floor(Math.log10(v)));
  const n = v / mag;
  const step = n <= 1 ? 1 : n <= 2 ? 2 : n <= 5 ? 5 : 10;
  return step * mag;
}

/** 1284 → "1,284"; 12900 → "12.9K". Compact, because axis room is scarce. */
function chartNum(v: number): string {
  const abs = Math.abs(v);
  if (abs >= 1_000_000) return (v / 1_000_000).toFixed(abs >= 10_000_000 ? 0 : 1) + 'M';
  if (abs >= 10_000) return (v / 1000).toFixed(abs >= 100_000 ? 0 : 1) + 'K';
  return Number.isInteger(v) ? v.toLocaleString('en-US') : String(Math.round(v * 100) / 100);
}

/**
 * Draw the chart from scratch on every update.
 *
 * A chart is small — tens of nodes — and its whole point is that reassigning
 * `values` shows the new shape. Diffing marks would buy nothing and would make
 * the transition harder to reason about; CSS handles the animation instead.
 */
type ChartState = { values: number[]; raf: number };

/** Ease-out cubic: quick to start, settles gently. */
const easeOut = (t: number) => 1 - Math.pow(1 - t, 3);

/**
 * Draw the chart, animating from whatever is on screen to the new numbers.
 *
 * The shape is interpolated frame by frame rather than left to a CSS transition
 * on `d`: path-data transitions are not supported everywhere, and they cannot
 * morph a path whose point COUNT changed — which is the normal case for a live
 * chart that just gained a reading.
 */
function drawChart(root: HTMLElement, p: Record<string, unknown>, immediate = false): void {
  const host = root as unknown as { _amChart?: Record<string, unknown>; _amState?: ChartState };
  host._amChart = p;

  const target = (Array.isArray(p.values) ? p.values : [])
    .map((v) => (typeof v === 'number' && Number.isFinite(v) ? v : 0));
  const state = host._amState || (host._amState = { values: target.slice(), raf: 0 });
  const raf = typeof requestAnimationFrame === 'function' ? requestAnimationFrame : null;
  const caf = typeof cancelAnimationFrame === 'function' ? cancelAnimationFrame : null;
  if (state.raf && caf) { caf(state.raf); }
  state.raf = 0;

  const reduced = typeof matchMedia === 'function' &&
    matchMedia('(prefers-reduced-motion: reduce)').matches;

  // No rAF (headless, or a host that does not provide it) means no animation —
  // never no chart.
  if (!raf || immediate || reduced || !state.values.length || !target.length) {
    state.values = target.slice();
    paintChart(root, p, target);
    return;
  }

  // A new point animates in from where the line already ended, so the chart
  // extends rather than jumping.
  const from = target.map((_, i) =>
    state.values[i] !== undefined
      ? state.values[i]
      : (state.values[state.values.length - 1] ?? target[i]));

  // Paint the opening frame NOW. Scheduling alone would leave the DOM showing
  // the previous chart until a frame fires — and in a background tab that can
  // be a long time, or never.
  paintChart(root, p, from);

  const start = Date.now();
  const DURATION = 320;
  const step = () => {
    const t = Math.min(1, (Date.now() - start) / DURATION);
    const k = easeOut(t);
    paintChart(root, p, target.map((v, i) => from[i] + (v - from[i]) * k));
    if (t < 1) state.raf = raf(step);
    else { state.raf = 0; state.values = target.slice(); }
  };
  state.raf = raf(step);
}

function paintChart(root: HTMLElement, p: Record<string, unknown>, values: number[]): void {
  const labels = Array.isArray(p.labels) ? p.labels.map((l) => str(l)) : [];
  const type = oneOf(p.type, CHART_TYPES, 'line');
  const color = oneOf(p.color, CHART_COLORS, 'blue');
  const unit = str(p.unit);

  root.dataset.color = color;
  root.dataset.type = type;

  const titleEl = root.querySelector('.am-chart-title') as HTMLElement;
  const titleText = str(p.title);
  titleEl.textContent = titleText;
  titleEl.hidden = !titleText;

  const captionEl = root.querySelector('.am-chart-caption') as HTMLElement;
  const captionText = str(p.caption);
  captionEl.textContent = captionText;
  captionEl.hidden = !captionText;

  const svg = root.querySelector('svg') as SVGSVGElement;
  const axisEl = root.querySelector('.am-chart-axis') as HTMLElement;
  const tip = root.querySelector('.am-chart-tip') as HTMLElement;
  svg.replaceChildren();
  axisEl.replaceChildren();
  tip.hidden = true;

  if (!values.length) {
    svg.setAttribute('aria-label', titleText || 'Chart');
    root.classList.add('am-chart-empty');
    return;
  }
  root.classList.remove('am-chart-empty');

  // One unit == one CSS pixel, so a circle is round and a stroke is even.
  const plotEl = root.querySelector('.am-chart-plot') as HTMLElement;
  const W = Math.max(plotEl.clientWidth || 0, 40);
  const H = Math.max(plotEl.clientHeight || 0, 40);
  svg.setAttribute('viewBox', `0 0 ${W} ${H}`);

  const settled = (Array.isArray(p.values) ? p.values : [])
    .map((v) => (typeof v === 'number' && Number.isFinite(v) ? v : 0));
  const max = niceMax(Math.max(...settled, 0));
  const min = Math.min(...settled, 0);
  const span = max - min || 1;
  const y = (v: number) => H - ((v - min) / span) * H;

  svg.setAttribute(
    'aria-label',
    `${titleText || 'Chart'}: ${values.length} values, from ${chartNum(Math.min(...values))} to ${chartNum(Math.max(...values))}${unit ? ' ' + unit : ''}`
  );

  const mk = (tag: string, attrs: Record<string, string | number>) => {
    const n = document.createElementNS(SVG_NS, tag);
    for (const k in attrs) n.setAttribute(k, String(attrs[k]));
    return n;
  };

  // Baseline. One hairline, recessive — it is the reference, not the data.
  svg.append(mk('line', { x1: 0, y1: y(min), x2: W, y2: y(min), class: 'am-chart-base' }));

  if (type === 'bar') {
    // Bars are capped at 24px and separated by a 2px surface gap — never a
    // stroke. Distributing them across the full width instead left each bar
    // alone in a wide band, which read as scattered rather than as one series;
    // they are packed at the fixed gap and the group is centred.
    const GAP = 2;
    const band = W / values.length;
    const bw = Math.max(Math.min(band - GAP, 24), 1);
    const groupW = values.length * bw + (values.length - 1) * GAP;
    const x0 = Math.max((W - groupW) / 2, 0);
    values.forEach((v, i) => {
      const h = Math.max(Math.abs(y(v) - y(min)), 1.5);
      svg.append(mk('rect', {
        x: x0 + i * (bw + GAP),
        y: Math.min(y(v), y(min)),
        width: bw,
        height: h,
        rx: 2.5,             // rounded data-end
        class: 'am-chart-bar',
        'data-i': i,
      }));
    });
  } else {
    // A single reading still has to look like a chart. Two points at the same
    // height draw it as a level held across the plot — true to the one value
    // there is — instead of a lone dot with no line, which reads as broken.
    const step = values.length > 1 ? W / (values.length - 1) : 0;
    const pts: ReadonlyArray<readonly [number, number]> = values.length === 1
      ? [[0, y(values[0])], [W, y(values[0])]]
      : values.map((v, i) => [i * step, y(v)] as const);
    const d = pts.map((pt, i) => (i ? 'L' : 'M') + pt[0].toFixed(2) + ' ' + pt[1].toFixed(2)).join(' ');
    if (type === 'area') {
      svg.append(mk('path', {
        d: `${d} L ${pts[pts.length - 1][0].toFixed(2)} ${y(min)} L ${pts[0][0].toFixed(2)} ${y(min)} Z`,
        class: 'am-chart-area',
      }));
    }
    svg.append(mk('path', { d, class: 'am-chart-line' }));
    // One end-dot, not a dot on every point: the marker says "here is now".
    const last = pts[pts.length - 1];
    svg.append(mk('circle', { cx: last[0], cy: last[1], r: 4.5, class: 'am-chart-dot' }));
    // Invisible, generously sized hit targets — a 4px dot is not a hover target.
    pts.forEach((pt, i) => {
      svg.append(mk('circle', { cx: pt[0], cy: pt[1], r: 12, class: 'am-chart-hit', 'data-i': i }));
    });
  }

  // The latest value, labelled directly. Three of the light-mode slots sit below
  // 3:1 on the surface, and this label is the relief that rule requires — so it
  // is not optional decoration.
  const latest = settled[settled.length - 1] ?? values[values.length - 1];
  const valueEl = el('div', 'am-chart-value');
  valueEl.textContent = chartNum(latest) + (unit ? ' ' + unit : '');
  const head = root.querySelector('.am-chart-head') as HTMLElement;
  const old = head.querySelector('.am-chart-value');
  if (old) old.remove();
  head.append(valueEl);

  // Axis labels: first and last only. A label under every point is unreadable at
  // this size, and the tooltip carries the rest.
  if (labels.length) {
    const first = el('span', 'am-chart-tick');
    first.textContent = labels[0] || '';
    const lastLabel = el('span', 'am-chart-tick');
    lastLabel.textContent = labels[Math.min(labels.length - 1, values.length - 1)] || '';
    axisEl.append(first, lastLabel);
  }

  // Hover/tap readout. The host draws it; the guest is never told the pointer moved.
  const show = (i: number, target: Element) => {
    const v = values[i];
    if (v === undefined) return;
    const label = labels[i] ? labels[i] + ' · ' : '';
    tip.textContent = label + chartNum(v) + (unit ? ' ' + unit : '');
    tip.hidden = false;
    const box = (target as SVGGraphicsElement).getBoundingClientRect?.();
    const plotBox = (root.querySelector('.am-chart-plot') as HTMLElement).getBoundingClientRect();
    if (box && plotBox.width) {
      const cx = box.left + box.width / 2 - plotBox.left;
      tip.style.left = Math.max(4, Math.min(plotBox.width - 4, cx)) + 'px';
    }
  };
  svg.addEventListener('pointermove', (e) => {
    const hit = (e.target as Element).closest('[data-i]');
    if (hit) show(Number((hit as HTMLElement).dataset.i), hit);
    else tip.hidden = true;
  });
  svg.addEventListener('pointerleave', () => { tip.hidden = true; });
}

function domEvent(tag: string, event: string): string {
  if (tag === 'field') {
    if (event === 'change') return 'input';
    if (event === 'submit') return 'keydown';
  }
  if (tag === 'dropdown' && event === 'select') return 'click';
  if (tag === 'footer' && event === 'change') return 'click';
  if (tag === 'chips' && event === 'change') return 'click';
  if (tag === 'video' && event === 'click') return 'click';
  if (tag === 'modal' && event === 'close') return 'click';
  return event; // click
}

/** Returns null when the DOM event should NOT become an Alline event. */
function eventPayload(node: RNode, event: string, e: Event): Record<string, unknown> | null {
  if (node.tag === 'field') {
    const input = node.content as HTMLInputElement | HTMLTextAreaElement;
    if (event === 'change') return { value: input.value };
    if (event === 'submit') {
      const ke = e as KeyboardEvent;
      // Enter submits; shift-enter in a textarea is a newline, as users expect.
      if (ke.key !== 'Enter' || (input.tagName === 'TEXTAREA' && ke.shiftKey)) return null;
      e.preventDefault();
      return { value: input.value };
    }
  }
  if (node.tag === 'row' && event === 'click') {
    // A tap on a button (or a field) inside the row is that control's, not the row's.
    const t = e.target as HTMLElement | null;
    const control = t?.closest?.('button, a, input, textarea, select, .am-dropdown, .am-video');
    if (control && node.el.contains(control) && control !== node.el) return null;
    return {};
  }
  if (node.tag === 'dropdown' && event === 'select') {
    // Clicks on the button (or the gap between items) open/close the menu and
    // are not a selection — only an item is.
    const item = (e.target as HTMLElement | null)?.closest?.('.am-dd-item') as HTMLElement | null;
    if (!item || !node.el.contains(item)) return null;
    const index = Number(item.dataset.index);
    if (!Number.isFinite(index)) return null;
    (node.el as unknown as { _amClose?: () => void })._amClose?.();
    return { selected: index };
  }
  if (node.tag === 'footer' && event === 'change') {
    const tab = (e.target as HTMLElement | null)?.closest?.('.am-footer-tab') as HTMLElement | null;
    // A tap inside a page is not a tab change.
    if (!tab || !node.el.contains(tab)) return null;
    const index = Number(tab.dataset.index);
    if (!Number.isFinite(index)) return null;
    if (index === Number(node.props.selected ?? 0)) return null;
    return { selected: index };
  }
  // Only a thumbnail is a button; a tap on a player is the player's.
  if (node.tag === 'video' && event === 'click') return node.props.thumbnail ? {} : null;
  if (node.tag === 'chips' && event === 'change') {
    const chip = (e.target as HTMLElement | null)?.closest?.('.am-chip') as HTMLElement | null;
    if (!chip || !node.el.contains(chip)) return null;
    const index = Number(chip.dataset.index);
    if (!Number.isFinite(index) || index === Number(node.props.selected ?? 0)) return null;
    return { selected: index };
  }
  if (node.tag === 'modal' && event === 'close') {
    // Only a tap on the scrim (or a full sheet's chevron) dismisses, not a tap inside the sheet.
    const chev = (e.target as HTMLElement | null)?.closest?.('.am-modal-chev');
    if (e.target !== node.el && !chev) return null;
    return {};
  }
  return {};
}

// ─── Ambient sheets ──────────────────────────────────────────────────────────
//
// A modal's `ambient` image: its three main colours, painted behind the sheet
// as soft drifting light (Apple Music's now-playing look). Sampled once per
// image; only https images Alline already allows (assetUrl) are read.

const ambientCache = new Map<string, string[]>();

function paintAmbient(sheet: HTMLElement, raw: string): void {
  const url = raw ? assetUrl(raw) : null;
  if (!url) {
    sheet.classList.remove('am-ambient');
    delete sheet.dataset.ambient;
    return;
  }
  if (sheet.dataset.ambient === url) return;
  sheet.dataset.ambient = url;
  const apply = (colors: string[]) => {
    if (sheet.dataset.ambient !== url) return; // a newer image took over
    colors.forEach((c, i) => sheet.style.setProperty(`--am-amb${i + 1}`, c));
    sheet.classList.add('am-ambient');
  };
  const hit = ambientCache.get(url);
  if (hit) { apply(hit); return; }
  const img = document.createElement('img');
  img.crossOrigin = 'anonymous';
  img.decoding = 'async';
  img.onload = () => {
    try {
      const c = document.createElement('canvas');
      c.width = 24; c.height = 24;
      const g = c.getContext('2d', { willReadFrequently: true });
      if (!g) return;
      g.drawImage(img, 0, 0, 24, 24);
      const d = g.getImageData(0, 0, 24, 24).data;
      const px: [number, number, number][] = [];
      for (let i = 0; i < d.length; i += 4) px.push([d[i], d[i + 1], d[i + 2]]);
      const colors = pickThree(px).map((rgb) => tone(rgb));
      ambientCache.set(url, colors);
      apply(colors);
    } catch {
      // a picture we may not read; the sheet keeps its plain colour
    }
  };
  img.src = url;
}

/**
 * The three main colours of a picture: the biggest areas of colour (pixels
 * binned coarsely and counted) that differ visibly; shades of the main one
 * when it has fewer. Never invented hues — the colours are the cover's own.
 */
function pickThree(px: [number, number, number][]): [number, number, number][] {
  const bins = new Map<number, { n: number; r: number; g: number; b: number }>();
  for (const [r, g, b] of px) {
    const k = ((r >> 5) << 6) | ((g >> 5) << 3) | (b >> 5);
    const bin = bins.get(k) ?? { n: 0, r: 0, g: 0, b: 0 };
    bin.n++; bin.r += r; bin.g += g; bin.b += b;
    bins.set(k, bin);
  }
  const ranked = [...bins.values()]
    .sort((a, b) => b.n - a.n)
    .map((v) => [v.r / v.n, v.g / v.n, v.b / v.n] as [number, number, number]);
  const dist = (a: number[], b: number[]) => (a[0] - b[0]) ** 2 + (a[1] - b[1]) ** 2 + (a[2] - b[2]) ** 2;
  const out: [number, number, number][] = [];
  for (const c of ranked) {
    if (out.length === 3) break;
    if (out.every((o) => dist(o, c) > 42 * 42)) out.push(c);
  }
  if (!out.length) out.push([58, 58, 60]);
  while (out.length < 3) {
    const f = out.length === 1 ? 0.7 : 1.35;
    const [r, g, b] = out[0];
    out.push([Math.min(255, r * f), Math.min(255, g * f), Math.min(255, b * f)]);
  }
  return out;
}

/** Deep and rich, so white text reads on it (Apple Music's look); greys stay grey. */
function tone([r, g, b]: [number, number, number]): string {
  const max = Math.max(r, g, b) / 255, min = Math.min(r, g, b) / 255;
  let h = 0;
  const l0 = (max + min) / 2;
  if (max !== min) {
    const dd = max - min;
    const rr = r / 255, gg = g / 255, bb = b / 255;
    h = max === rr ? ((gg - bb) / dd) % 6 : max === gg ? (bb - rr) / dd + 2 : (rr - gg) / dd + 4;
    h *= 60;
    if (h < 0) h += 360;
  }
  const s0 = max === min ? 0 : (max - min) / (1 - Math.abs(2 * l0 - 1));
  const sat = s0 > 0.1 ? Math.min(0.85, Math.max(0.3, s0)) : s0;
  const light = Math.min(0.42, Math.max(0.14, l0));
  return `hsl(${Math.round(h)} ${Math.round(sat * 100)}% ${Math.round(light * 100)}%)`;
}

// ─── Music progress ──────────────────────────────────────────────────────────
//
// AllineMusicProgress: Apple Music's scrubber, fed by Alline's own player. One
// animation loop drives every bar on screen, and only while one is showing.

const progressEls = new Set<HTMLElement>();
let progressFrame: unknown = 0;
const nextFrame = (f: () => void): unknown =>
  typeof requestAnimationFrame === 'function' ? requestAnimationFrame(f) : setTimeout(f, 100);

function clockText(ms: number): string {
  const s = Math.round(Math.max(0, ms) / 1000);
  return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;
}

function readProgress(node: HTMLElement): { pos: number; dur: number; current: boolean } {
  const clock = musicHooks.musicClock?.() ?? null;
  const fallback = Number(node.dataset.dur) || 30_000;
  if (!clock || !clock.id || clock.id !== node.dataset.song) return { pos: 0, dur: fallback, current: false };
  const dur = clock.durationMs > 0 ? clock.durationMs : fallback;
  return { pos: Math.min(clock.positionMs, dur), dur, current: true };
}

function paintProgress(node: HTMLElement, fraction: number, dur: number): void {
  const f = Math.min(1, Math.max(0, fraction));
  (node.querySelector('.am-mprog-fill') as HTMLElement).style.transform = `scaleX(${f})`;
  const shown = f * dur;
  (node.querySelector('.am-mprog-a') as HTMLElement).textContent = clockText(shown);
  (node.querySelector('.am-mprog-b') as HTMLElement).textContent = '-' + clockText(dur - shown);
}

function tickProgress(): void {
  if (progressFrame) return;
  const step = () => {
    progressFrame = 0;
    for (const node of [...progressEls]) {
      if (!node.isConnected) { progressEls.delete(node); continue; }
      if (node.dataset.drag) continue;
      const { pos, dur, current } = readProgress(node);
      node.classList.toggle('am-live', current);
      paintProgress(node, pos / dur, dur);
    }
    if (progressEls.size) progressFrame = nextFrame(step);
  };
  progressFrame = nextFrame(step);
}

function wireProgress(node: HTMLElement): void {
  const bar = node.querySelector('.am-mprog-bar') as HTMLElement;
  const at = (e: PointerEvent) => {
    const r = bar.getBoundingClientRect();
    return r.width ? Math.min(1, Math.max(0, (e.clientX - r.left) / r.width)) : 0;
  };
  let f = 0;
  node.addEventListener('pointerdown', (e) => {
    if (!readProgress(node).current) return;
    node.setPointerCapture(e.pointerId);
    f = at(e);
    node.dataset.drag = '1';
    paintProgress(node, f, readProgress(node).dur);
  });
  node.addEventListener('pointermove', (e) => {
    if (!node.dataset.drag) return;
    f = at(e);
    paintProgress(node, f, readProgress(node).dur);
  });
  const end = () => {
    if (!node.dataset.drag) return;
    delete node.dataset.drag;
    musicHooks.musicSeek?.(f);
  };
  node.addEventListener('pointerup', end);
  node.addEventListener('pointercancel', () => { delete node.dataset.drag; });
}
