/**
 * Focused DOM assertions for the renderer.
 *
 * `runapp` proves a Mini App boots and that every patch batch is accepted. It does
 * NOT prove that a rendered control behaves — which is how a modal that set
 * `hidden` but stayed on screen, and a dropdown whose menu never closed, both
 * passed a full run. These are the behaviours, asserted against the real DOM.
 *
 *   npm run uitest
 */
import { Renderer } from '../runtime/src/renderer';
import type { PatchOp } from '../sdk/src/protocol';

const { JSDOM } = eval('require')('jsdom') as typeof import('jsdom');
const dom = new JSDOM('<!doctype html><body><div id="stage"></div></body>');
(globalThis as Record<string, unknown>).document = dom.window.document;
(globalThis as Record<string, unknown>).window = dom.window;
// The renderer resolves urls against `location`, as a bare global. Without this
// every URL check throws and silently resolves to "no source" — which is why an
// https video src looked rejected here while working perfectly in a browser.
(globalThis as Record<string, unknown>).location = dom.window.location;
(globalThis as Record<string, unknown>).requestAnimationFrame =
  (cb: FrameRequestCallback) => dom.window.setTimeout(() => cb(0), 0);
(globalThis as Record<string, unknown>).cancelAnimationFrame =
  (id: number) => dom.window.clearTimeout(id);

const events: Array<{ id: number; event: string; payload: unknown }> = [];
const stage = dom.window.document.getElementById('stage') as unknown as HTMLElement;
const renderer = new Renderer(stage, {
  onEvent: (id, event, payload) => events.push({ id, event, payload }),
  onError: (err, where) => fail(`renderer ${where}: ${(err as Error).message}`),
});

let failures = 0;
function ok(what: string) { console.log('  ✅ ' + what); }
function fail(what: string) { failures++; console.log('  ❌ ' + what); }
function check(cond: boolean, what: string) { cond ? ok(what) : fail(what); }

const apply = (ops: PatchOp[]) => renderer.apply(ops);

console.log('modal');
// The guest never puts props on `create` — it emits them as separate ops, so
// the test has to drive the renderer the same way a real Mini App does.
apply([
  { op: 'create', id: 1, tag: 'modal' },
  { op: 'prop', id: 1, name: 'title', value: 'Sheet' },
  { op: 'prop', id: 1, name: 'open', value: false },
  { op: 'insert', id: 1, parent: 0, before: null },
]);
const modal = stage.querySelector('.am-modal') as HTMLElement;
check(!!modal, 'renders');
check(modal.hidden === true, 'starts hidden');

apply([{ op: 'prop', id: 1, name: 'open', value: true }]);
check(modal.hidden === false, 'open=true reveals it');
check(modal.classList.contains('am-open'), 'open=true marks it open');

apply([{ op: 'prop', id: 1, name: 'open', value: false }]);
check(modal.classList.contains('am-closing'), 'open=false plays the closing animation');
check(!modal.classList.contains('am-open'), 'open=false clears the open class');

console.log('dropdown');
apply([
  { op: 'create', id: 2, tag: 'dropdown' },
  { op: 'prop', id: 2, name: 'options', value: ['Rounded', 'Exact', 'Vibes'] },
  { op: 'prop', id: 2, name: 'selected', value: 0 },
  { op: 'insert', id: 2, parent: 0, before: null },
  { op: 'listen', id: 2, event: 'select', on: true },
]);
const dd = stage.querySelector('.am-dropdown') as HTMLElement;
const button = dd.querySelector('.am-dd-button') as HTMLElement;
const menu = dd.querySelector('.am-dd-menu') as HTMLElement;
const items = Array.from(dd.querySelectorAll('.am-dd-item')) as HTMLElement[];
check(!dd.querySelector('select'), 'is not a native <select>');
check(items.length === 3, 'renders one item per option');
check((dd.querySelector('.am-dd-label') as HTMLElement).textContent === 'Rounded',
  'label shows the selected option');
check(items[0].classList.contains('am-sel'), 'selected item is marked');
check(menu.hidden === true, 'menu starts closed');

button.dispatchEvent(new dom.window.MouseEvent('click', { bubbles: true }));
check(menu.hidden === false, 'tapping the control opens the menu');
check(button.getAttribute('aria-expanded') === 'true', 'reports expanded to a screen reader');

// Clicking the control itself must NOT be reported as a selection.
const before = events.length;
button.dispatchEvent(new dom.window.MouseEvent('click', { bubbles: true }));
check(events.length === before, 'opening/closing is not reported as a selection');

button.dispatchEvent(new dom.window.MouseEvent('click', { bubbles: true })); // reopen
items[2].dispatchEvent(new dom.window.MouseEvent('click', { bubbles: true }));
const last = events[events.length - 1];
check(!!last && last.event === 'select', 'picking an item emits select');
check(!!last && (last.payload as { selected: number }).selected === 2,
  'select carries the clicked index');
check(!menu.classList.contains('am-open'), 'picking an item closes the menu');

apply([{ op: 'prop', id: 2, name: 'selected', value: 2 }]);
check((dd.querySelector('.am-dd-label') as HTMLElement).textContent === 'Vibes',
  'label follows the selected prop');

console.log('chart');
apply([
  { op: 'create', id: 3, tag: 'chart' },
  { op: 'prop', id: 3, name: 'values', value: [4, 9, 6, 12, 8] },
  { op: 'prop', id: 3, name: 'labels', value: ['Mon', 'Tue', 'Wed', 'Thu', 'Fri'] },
  { op: 'prop', id: 3, name: 'title', value: 'Requests' },
  { op: 'prop', id: 3, name: 'unit', value: 'ms' },
  { op: 'insert', id: 3, parent: 0, before: null },
]);
const chart = stage.querySelector('.am-chart') as HTMLElement;
check(!!chart, 'renders');
check(chart.dataset.color === 'blue', 'defaults to the first palette slot');
check(chart.dataset.type === 'line', 'defaults to a line');
check(!!chart.querySelector('.am-chart-line'), 'draws a line path');
check(chart.querySelectorAll('.am-chart-dot').length === 1,
  'one end marker, not a dot on every point');
check(chart.querySelectorAll('.am-chart-hit').length === 5,
  'every point gets an oversized hit target');
check((chart.querySelector('.am-chart-value') as HTMLElement).textContent === '8 ms',
  'labels the latest value directly (the light-mode contrast relief)');
check(chart.querySelectorAll('.am-chart-tick').length === 2,
  'ticks only at the ends, never one per point');
check(((chart.querySelector('svg') as SVGElement).getAttribute('aria-label') || '').indexOf('Requests') >= 0,
  'the plot describes itself to a screen reader');

// Real time: reassigning values is the whole interface.
apply([{ op: 'prop', id: 3, name: 'values', value: [4, 9, 6, 12, 8, 20] }]);
check(chart.querySelectorAll('.am-chart-hit').length === 6, 'new values redraw the marks');
check((chart.querySelector('.am-chart-value') as HTMLElement).textContent === '20 ms',
  'the direct label follows the new data');

apply([
  { op: 'prop', id: 3, name: 'type', value: 'bar' },
  { op: 'prop', id: 3, name: 'color', value: 'aqua' },
]);
check(chart.dataset.color === 'aqua', 'colour is a named slot, applied as data-color');
check(chart.querySelectorAll('.am-chart-bar').length === 6, 'switches to bars');
check(!chart.querySelector('.am-chart-line'), 'and drops the line');

const bars = Array.from(chart.querySelectorAll('.am-chart-bar')) as SVGRectElement[];
const gaps = bars.slice(1).map((b, i) =>
  Number(b.getAttribute('x')) - (Number(bars[i].getAttribute('x')) + Number(bars[i].getAttribute('width'))));
check(gaps.every((g) => Math.abs(g - 2) < 0.01),
  'bars are packed at a consistent 2px gap, not scattered across the width');
check(bars.every((b) => Number(b.getAttribute('width')) <= 24),
  'and still capped at 24px thick');

// A hex must not slip through — the palette guarantee depends on it.
apply([{ op: 'prop', id: 3, name: 'color', value: '#ff0000' }]);
check(chart.dataset.color === 'blue', 'an arbitrary hex falls back to a valid slot');

apply([{ op: 'prop', id: 3, name: 'type', value: 'line' }, { op: 'prop', id: 3, name: 'values', value: [7] }]);
check(!!chart.querySelector('.am-chart-line'), 'a single value still draws a line, not a lone dot');
check(chart.querySelectorAll('.am-chart-dot').length === 1, 'and still just one marker');

apply([{ op: 'prop', id: 3, name: 'values', value: [] }]);
check(chart.classList.contains('am-chart-empty'), 'empty data is a stated empty state');


console.log('footer');
apply([
  { op: 'create', id: 10, tag: 'footer' },
  { op: 'prop', id: 10, name: 'options', value: ['Home', 'Discover', 'You'] },
  { op: 'insert', id: 10, parent: 0, before: null },
  { op: 'listen', id: 10, event: 'change', on: true },
  // Pages arrive AFTER the props, which is the order `new AllineFooter(...)`
  // then `.add(...)` produces — and the order that used to leave every page
  // visible at once, because applyProps had already run.
  { op: 'create', id: 11, tag: 'column' },
  { op: 'insert', id: 11, parent: 10, before: null },
  { op: 'create', id: 12, tag: 'column' },
  { op: 'insert', id: 12, parent: 10, before: null },
  { op: 'create', id: 13, tag: 'column' },
  { op: 'insert', id: 13, parent: 10, before: null },
]);
const footer = stage.querySelector('.am-footer') as HTMLElement;
const tabs = Array.from(footer.querySelectorAll('.am-footer-tab')) as HTMLElement[];
const pageEls = Array.from(
  footer.querySelector('.am-footer-pages')!.children,
) as HTMLElement[];

check(!!footer, 'renders');
check(tabs.length === 3, 'draws one tab per option');
check(tabs.map((t) => t.textContent).join('|') === 'Home|Discover|You', 'labels are the options, in order');
check(pageEls.length === 3, 'pages go into the page area, not the bar');
check(!pageEls[0].hidden && pageEls[1].hidden && pageEls[2].hidden,
  'only the selected page is showing, even though pages arrived after the props');
check(tabs[0].classList.contains('am-on') && !tabs[1].classList.contains('am-on'),
  'the first tab is marked selected');

apply([{ op: 'prop', id: 10, name: 'selected', value: 2 }]);
check(pageEls[2].hidden === false && pageEls[0].hidden === true,
  'assigning selected switches the page');
check(tabs[2].classList.contains('am-on'), 'and moves the mark');

events.length = 0;
tabs[1].dispatchEvent(new dom.window.MouseEvent('click', { bubbles: true }));
check(events.length === 1 && (events[0].payload as { selected: number }).selected === 1,
  'tapping a tab reports the new index');
// The SDK mirrors `selected` without patching it back, so the renderer must
// switch on its own — the web bug where a tapped tab never changed page.
check(pageEls[1].hidden === false && pageEls[2].hidden === true,
  'tapping a tab switches the page without waiting for the Mini App');
check(tabs[1].classList.contains('am-on') && !tabs[2].classList.contains('am-on'),
  'and moves the mark');

events.length = 0;
tabs[1].dispatchEvent(new dom.window.MouseEvent('click', { bubbles: true }));
check(events.length === 0, 'tapping the tab already open reports nothing');

// A tap inside a page must never read as a tab change.
events.length = 0;
pageEls[2].dispatchEvent(new dom.window.MouseEvent('click', { bubbles: true }));
check(events.length === 0, 'a tap inside a page is not a tab change');

// Out of range is a developer bug; clamping beats a blank screen nobody can explain.
apply([{ op: 'prop', id: 10, name: 'selected', value: 99 }]);
check(pageEls[2].hidden === false, 'an out-of-range index clamps to the last tab');

console.log('icons');
apply([
  { op: 'create', id: 14, tag: 'footer' },
  { op: 'prop', id: 14, name: 'options', value: ['Home', 'Nope'] },
  { op: 'prop', id: 14, name: 'icons', value: ['home', 'not-an-icon'] },
  { op: 'insert', id: 14, parent: 0, before: null },
  { op: 'create', id: 15, tag: 'button' },
  { op: 'prop', id: 15, name: 'text', value: 'Post' },
  { op: 'prop', id: 15, name: 'icon', value: 'upload' },
  { op: 'insert', id: 15, parent: 0, before: null },
]);
const iconTabs = Array.from(stage.querySelectorAll('.am-footer'))[1].querySelectorAll('.am-footer-tab');
check(!!iconTabs[0].querySelector('svg.am-footer-icon path'), 'a known footer icon draws real SF geometry');
check(!iconTabs[1].querySelector('svg'), 'an unknown icon name draws nothing, not a placeholder');
const iconBtn = stage.querySelectorAll('.am-button')[0] as HTMLElement;
check(!!iconBtn.querySelector('svg.am-button-icon') && iconBtn.textContent === 'Post',
  'a button draws its icon before the label');
apply([{ op: 'prop', id: 15, name: 'text', value: 'Posting' }]);
check(iconBtn.querySelectorAll('svg').length === 1 && iconBtn.textContent === 'Posting',
  'changing the label keeps exactly one icon');
apply([{ op: 'prop', id: 15, name: 'icon', value: undefined }]);
check(!iconBtn.querySelector('svg'), 'clearing the icon removes it');

console.log('empty state');
apply([
  { op: 'create', id: 16, tag: 'empty' },
  { op: 'prop', id: 16, name: 'title', value: 'No clips yet' },
  { op: 'prop', id: 16, name: 'message', value: 'Share one from Home.' },
  { op: 'prop', id: 16, name: 'icon', value: 'film' },
  { op: 'insert', id: 16, parent: 0, before: null },
  { op: 'create', id: 17, tag: 'button' },
  { op: 'prop', id: 17, name: 'text', value: 'Retry' },
  { op: 'insert', id: 17, parent: 16, before: null },
]);
const empty = stage.querySelector('.am-empty') as HTMLElement;
check(empty.querySelector('.am-empty-title')!.textContent === 'No clips yet', 'shows the title');
check(empty.querySelector('.am-empty-msg')!.textContent === 'Share one from Home.', 'and the message');
check(!!empty.querySelector('.am-empty-mark svg'), 'and the icon');
check(empty.querySelector('.am-empty-actions .am-button') !== null, 'children go under the text, as actions');
apply([{ op: 'prop', id: 16, name: 'loading', value: true }]);
check(!empty.querySelector('.am-empty-mark svg') && empty.querySelector('.am-empty-mark')!.classList.contains('am-empty-loading'),
  'loading swaps the icon for a spinner');
apply([{ op: 'prop', id: 16, name: 'message', value: '' }]);
check((empty.querySelector('.am-empty-msg') as HTMLElement).hidden, 'an empty message takes no space');

console.log('video');
apply([
  { op: 'create', id: 20, tag: 'video' },
  { op: 'prop', id: 20, name: 'src', value: 'https://example.com/clip.mp4' },
  { op: 'insert', id: 20, parent: 0, before: null },
]);
const video = stage.querySelector('.am-video-el') as HTMLVideoElement;
check(!!video, 'renders a real <video>');
check(video.getAttribute('src') === 'https://example.com/clip.mp4',
  'plays an https source from any host, which is what sharing by URL means');

apply([{ op: 'prop', id: 20, name: 'src', value: 'http://example.com/clip.mp4' }]);
check(!video.hasAttribute('src'), 'refuses plain http');

apply([{ op: 'prop', id: 20, name: 'src', value: 'javascript:alert(1)' }]);
check(!video.hasAttribute('src'), 'refuses a javascript: url');

apply([
  { op: 'prop', id: 20, name: 'src', value: 'https://example.com/clip.mp4' },
  { op: 'prop', id: 20, name: 'autoplay', value: true },
]);
check(video.muted === true, 'autoplay implies muted, since no browser autoplays with sound');

console.log(failures ? `\n${failures} failed` : '\nall passed');
process.exit(failures ? 1 : 0);
