/**
 * Motion for Mini Apps — Alline animates the tree, not the developer.
 *
 * Anything inserted into what is already on screen grows in; anything removed
 * folds away. A Mini App gets this for free just by changing its tree, and can
 * never opt out of the reduced-motion setting. Bulk changes (a list loading, a
 * filter rebuilding a grid) are left instant: animating forty rows at once is
 * noise, not continuity.
 *
 * Exit animations run on a CLONE left in the removed element's place, so the
 * real node is gone from the tree immediately and the renderer's state never
 * waits on an animation.
 */

const EASE = 'cubic-bezier(0.2, 0.8, 0.2, 1)';
/** Above this an element fades/slides only; growing a whole page's height looks wrong. */
const TALL = 420;

export function motionAllowed(): boolean {
  if (typeof document === 'undefined' || typeof Element === 'undefined') return false;
  if (typeof (Element.prototype as { animate?: unknown }).animate !== 'function') return false;
  if (document.body && document.body.classList.contains('reduce-motion')) return false;
  try {
    return !matchMedia('(prefers-reduced-motion: reduce)').matches;
  } catch {
    return true;
  }
}

/** Grow `el` into place (or fade/slide it in, if it is tall). */
export function enter(el: HTMLElement): void {
  if (!el.isConnected || !motionAllowed()) return;
  const h = el.offsetHeight;
  if (!h) return;
  if (h > TALL) {
    el.animate(
      [{ opacity: 0, transform: 'translateY(14px)' }, { opacity: 1, transform: 'none' }],
      { duration: 280, easing: EASE },
    );
    return;
  }
  const prev = el.style.overflow;
  el.style.overflow = 'hidden';
  const a = el.animate(
    [
      { height: '0px', opacity: 0, transform: 'translateY(-6px) scale(0.98)' },
      { height: `${h}px`, opacity: 1, transform: 'none' },
    ],
    { duration: 260, easing: EASE },
  );
  const done = () => { el.style.overflow = prev; };
  a.onfinish = done;
  a.oncancel = done;
}

/**
 * Fold `el` away. Call BEFORE it is taken out of the tree: a clone takes its
 * place and animates, and the caller removes the real one straight after.
 */
export function exit(el: HTMLElement): void {
  if (!el.isConnected || !el.parentNode || !motionAllowed()) return;
  const h = el.offsetHeight;
  if (!h) return;
  const ghost = el.cloneNode(true) as HTMLElement;
  // A ghost is a picture of what was there: no ids, no media, no focus, no clicks.
  ghost.removeAttribute('id');
  ghost.querySelectorAll('video').forEach((v) => v.removeAttribute('src'));
  ghost.setAttribute('aria-hidden', 'true');
  ghost.style.pointerEvents = 'none';
  ghost.style.overflow = 'hidden';
  el.parentNode.insertBefore(ghost, el);
  const frames = h > TALL
    ? [{ opacity: 1, transform: 'none', height: `${h}px` }, { opacity: 0, transform: 'translateY(10px)', height: `${h}px` }]
    : [
        { height: `${h}px`, opacity: 1, transform: 'none' },
        { height: '0px', opacity: 0, transform: 'translateY(-4px) scale(0.98)' },
      ];
  const a = ghost.animate(frames, { duration: h > TALL ? 160 : 220, easing: EASE, fill: 'forwards' });
  const done = () => ghost.remove();
  a.onfinish = done;
  a.oncancel = done;
}

/** A page coming into view (a tab switched to). */
export function pageIn(el: HTMLElement, direction: number): void {
  if (!el.isConnected || !motionAllowed()) return;
  el.animate(
    [{ opacity: 0, transform: `translateX(${direction * 18}px)` }, { opacity: 1, transform: 'none' }],
    { duration: 240, easing: EASE },
  );
}
