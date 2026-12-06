/**
 * Alline's own video controls for <AllineVideo> on the web.
 *
 * The browser's native controls look different in every browser and like none
 * of them is Alline; these are drawn once, here, for every Mini App. Built from
 * DOM the renderer owns — a Mini App never reaches any of it.
 *
 *   tap / Space / K   play or pause        ← / →   back / forward 5 s
 *   M                 mute                 F       fullscreen
 */

import { ICON_PATHS, ICON_VIEWPORT } from './icons';

const SVG_NS = 'http://www.w3.org/2000/svg';

function glyph(symbol: string, cls: string): SVGSVGElement {
  const svg = document.createElementNS(SVG_NS, 'svg');
  svg.setAttribute('viewBox', `0 0 ${ICON_VIEWPORT} ${ICON_VIEWPORT}`);
  svg.setAttribute('fill', 'currentColor');
  svg.setAttribute('aria-hidden', 'true');
  svg.setAttribute('class', cls);
  for (const d of ICON_PATHS[symbol] || []) {
    const path = document.createElementNS(SVG_NS, 'path');
    path.setAttribute('d', d);
    svg.append(path);
  }
  return svg;
}

function btn(cls: string, label: string): HTMLButtonElement {
  const b = document.createElement('button');
  b.type = 'button';
  b.className = cls;
  b.setAttribute('aria-label', label);
  return b;
}

function setGlyph(b: HTMLElement, symbol: string): void {
  if (b.dataset.glyph === symbol) return;
  b.dataset.glyph = symbol;
  b.replaceChildren(glyph(symbol, 'am-vc-ico'));
}

function clock(t: number): string {
  if (!Number.isFinite(t) || t < 0) t = 0;
  const s = Math.floor(t);
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const ss = String(s % 60).padStart(2, '0');
  return h ? `${h}:${String(m).padStart(2, '0')}:${ss}` : `${m}:${ss}`;
}

/** Duration, falling back to what is seekable for streams that report Infinity. */
function duration(v: HTMLVideoElement): number {
  if (Number.isFinite(v.duration) && v.duration > 0) return v.duration;
  if (v.seekable.length) return v.seekable.end(v.seekable.length - 1);
  return 0;
}

/** Build the controls inside `wrap` (which already holds `v`). Idempotent. */
export function attachPlayer(wrap: HTMLElement, v: HTMLVideoElement): void {
  if (wrap.querySelector('.am-vc')) return;
  v.controls = false;
  wrap.tabIndex = 0;

  const ui = document.createElement('div');
  ui.className = 'am-vc';

  const big = btn('am-vc-big', 'Play');
  setGlyph(big, 'playFill');

  const bar = document.createElement('div');
  bar.className = 'am-vc-bar';
  const play = btn('am-vc-btn', 'Play');
  setGlyph(play, 'playFill');
  const time = document.createElement('span');
  time.className = 'am-vc-time';
  time.textContent = '0:00';

  const track = document.createElement('div');
  track.className = 'am-vc-track';
  track.setAttribute('role', 'slider');
  track.setAttribute('aria-label', 'Seek');
  track.tabIndex = 0;
  const buffered = document.createElement('div');
  buffered.className = 'am-vc-buf';
  const fill = document.createElement('div');
  fill.className = 'am-vc-fill';
  const knob = document.createElement('div');
  knob.className = 'am-vc-knob';
  track.append(buffered, fill, knob);

  const mute = btn('am-vc-btn', 'Mute');
  setGlyph(mute, 'speakerWave');
  const full = btn('am-vc-btn', 'Full screen');
  setGlyph(full, 'arrowUpLeftAndArrowDownRight');

  bar.append(play, time, track, mute, full);
  ui.append(big, bar);
  wrap.append(ui);

  const toggle = () => { if (v.paused || v.ended) void v.play().catch(() => {}); else v.pause(); };
  const seekTo = (t: number) => { const d = duration(v); if (d) v.currentTime = Math.max(0, Math.min(d, t)); };

  // ── state → UI ──
  let raf = 0;
  const paint = () => {
    const d = duration(v);
    const f = d ? v.currentTime / d : 0;
    fill.style.transform = `scaleX(${f})`;
    knob.style.left = `${f * 100}%`;
    if (v.buffered.length && d) buffered.style.transform = `scaleX(${v.buffered.end(v.buffered.length - 1) / d})`;
    time.textContent = d ? `${clock(v.currentTime)} / ${clock(d)}` : clock(v.currentTime);
    track.setAttribute('aria-valuenow', String(Math.round(v.currentTime)));
    track.setAttribute('aria-valuemax', String(Math.round(d)));
  };
  const loop = () => { paint(); raf = v.paused ? 0 : requestAnimationFrame(loop); };
  const syncPlay = () => {
    const playing = !v.paused && !v.ended;
    wrap.classList.toggle('am-playing', playing);
    setGlyph(play, playing ? 'pauseFill' : 'playFill');
    setGlyph(big, playing ? 'pauseFill' : 'playFill');
    play.setAttribute('aria-label', playing ? 'Pause' : 'Play');
    big.setAttribute('aria-label', playing ? 'Pause' : 'Play');
    if (playing && !raf) raf = requestAnimationFrame(loop);
    paint();
    poke();
  };
  const syncMute = () => {
    const off = v.muted || v.volume === 0;
    setGlyph(mute, off ? 'speakerSlash' : 'speakerWave');
    mute.setAttribute('aria-label', off ? 'Unmute' : 'Mute');
  };
  v.addEventListener('play', syncPlay);
  v.addEventListener('pause', syncPlay);
  v.addEventListener('ended', syncPlay);
  v.addEventListener('loadedmetadata', paint);
  v.addEventListener('durationchange', paint);
  v.addEventListener('progress', paint);
  v.addEventListener('seeked', paint);
  v.addEventListener('volumechange', syncMute);
  v.addEventListener('waiting', () => wrap.classList.add('am-waiting'));
  v.addEventListener('playing', () => wrap.classList.remove('am-waiting'));

  // ── controls hide while playing and idle ──
  let idle = 0;
  function poke(): void {
    wrap.classList.remove('am-idle');
    clearTimeout(idle);
    if (!v.paused) idle = window.setTimeout(() => {
      if (!ui.matches(':hover') || wrap.classList.contains('am-touch')) wrap.classList.add('am-idle');
    }, 2500);
  }
  wrap.addEventListener('pointermove', (e) => { wrap.classList.toggle('am-touch', e.pointerType === 'touch'); poke(); });
  wrap.addEventListener('pointerleave', () => { if (!v.paused) wrap.classList.add('am-idle'); });

  // ── input ──
  big.addEventListener('click', (e) => { e.stopPropagation(); toggle(); });
  play.addEventListener('click', (e) => { e.stopPropagation(); toggle(); });
  mute.addEventListener('click', (e) => { e.stopPropagation(); v.muted = !v.muted; if (!v.muted && v.volume === 0) v.volume = 1; });
  full.addEventListener('click', (e) => {
    e.stopPropagation();
    if (document.fullscreenElement) void document.exitFullscreen().catch(() => {});
    else void wrap.requestFullscreen?.().catch(() => {});
  });
  // A tap on the picture itself: touch shows the controls first, a mouse toggles.
  v.addEventListener('click', () => {
    if (wrap.classList.contains('am-touch') && wrap.classList.contains('am-idle')) { poke(); return; }
    toggle();
  });

  const fromPointer = (e: PointerEvent) => {
    const r = track.getBoundingClientRect();
    return Math.max(0, Math.min(1, (e.clientX - r.left) / (r.width || 1))) * duration(v);
  };
  let resume = false;
  track.addEventListener('pointerdown', (e) => {
    e.stopPropagation();
    track.setPointerCapture(e.pointerId);
    resume = !v.paused;
    v.pause();
    wrap.classList.add('am-scrub');
    seekTo(fromPointer(e));
    paint();
  });
  track.addEventListener('pointermove', (e) => {
    if (!track.hasPointerCapture(e.pointerId)) return;
    seekTo(fromPointer(e));
    paint();
  });
  const end = (e: PointerEvent) => {
    if (!track.hasPointerCapture(e.pointerId)) return;
    track.releasePointerCapture(e.pointerId);
    wrap.classList.remove('am-scrub');
    if (resume) void v.play().catch(() => {});
  };
  track.addEventListener('pointerup', end);
  track.addEventListener('pointercancel', end);
  track.addEventListener('click', (e) => e.stopPropagation());

  wrap.addEventListener('keydown', (e) => {
    if (e.target !== wrap && e.target !== track) return;
    const k = e.key;
    if (k === ' ' || k === 'k' || k === 'K') toggle();
    else if (k === 'ArrowLeft') seekTo(v.currentTime - 5);
    else if (k === 'ArrowRight') seekTo(v.currentTime + 5);
    else if (k === 'm' || k === 'M') v.muted = !v.muted;
    else if (k === 'f' || k === 'F') full.click();
    else return;
    e.preventDefault();
    poke();
  });

  syncPlay();
  syncMute();
}
