/* Squircles — Apple-style continuous corners for the web app.
 *
 * Apple's corners are not superellipses: each is a circular arc in the middle,
 * eased into the straight edges by two cubic Béziers on either side, so the
 * curvature ramps up instead of jumping. This draws exactly that curve, using
 * Figma's published corner-smoothing construction at 60% (Figma's "iOS"
 * preset) — the same maths as the figma-squircle library.
 *
 * CSS cannot draw this curve, so every element whose computed corners make a
 * rounded RECTANGLE (not a circle or pill at its current size) is:
 *   · clipped to the exact path (clip-path: path(), recomputed on resize), and
 *   · given its border back as an exact squircle ring, painted as the top
 *     background layer in the element's own border colour (re-read on theme
 *     change, hover and focus), with the CSS border made transparent so layout
 *     does not move. A keyboard focus ring is drawn inside the same shape.
 * Outer shadows on these elements are clipped away — the trade-off chosen for
 * an exact curve. An element whose content spills outside it (a dropdown, a
 * badge) is left alone, so nothing it holds is ever cut off. Message bubbles
 * are skipped: their tails are drawn to fit their exact radius. Elements keep their CSS border-radius, which is also the
 * fallback where clip-path: path() is unsupported (then nothing here runs).
 */
(function () {
  "use strict";
  if (typeof CSS === "undefined" || !CSS.supports("clip-path", "path('M0 0 L1 1 Z')")) return;

  const SMOOTHING = 0.6; // Figma "iOS"

  // ── geometry (figma-squircle, preserveSmoothing) ───────────────────────────
  const rad = (deg) => (deg * Math.PI) / 180;
  function cornerParams(R, budget) {
    R = Math.min(R, budget);
    if (R <= 0.5) return null;
    let p = (1 + SMOOTHING) * R;
    const arcMeasure = 90 * (1 - SMOOTHING);
    const arc = Math.sin(rad(arcMeasure / 2)) * R * Math.SQRT2;
    const alpha = (90 - arcMeasure) / 2;
    const p3p4 = R * Math.tan(rad(alpha / 2));
    const beta = 45 * SMOOTHING;
    const c = p3p4 * Math.cos(rad(beta));
    const d = c * Math.tan(rad(beta));
    let b = (p - arc - c - d) / 3;
    let a = 2 * b;
    if (p > budget) {
      const max = budget - d - arc - c;
      const minA = max / 6;
      b = Math.min(b, max - minA);
      a = max - b;
      p = budget;
    }
    return { a, b, c, d, p, arc, R };
  }

  const f = (n) => Math.round(n * 100) / 100;
  /** The path of a w×h box at (x, y), radii [tl, tr, br, bl]. */
  function squirclePath(x, y, w, h, radii) {
    const budget = Math.min(w, h) / 2;
    const [tl, tr, br, bl] = radii.map((r) => cornerParams(r, budget));
    const P = (k) => (k ? k.p : 0);
    let s = `M ${f(x + w - P(tr))} ${f(y)}`;
    if (tr) s += ` c ${f(tr.a)} 0 ${f(tr.a + tr.b)} 0 ${f(tr.a + tr.b + tr.c)} ${f(tr.d)} a ${f(tr.R)} ${f(tr.R)} 0 0 1 ${f(tr.arc)} ${f(tr.arc)} c ${f(tr.d)} ${f(tr.c)} ${f(tr.d)} ${f(tr.b + tr.c)} ${f(tr.d)} ${f(tr.a + tr.b + tr.c)}`;
    s += ` L ${f(x + w)} ${f(y + h - P(br))}`;
    if (br) s += ` c 0 ${f(br.a)} 0 ${f(br.a + br.b)} ${f(-br.d)} ${f(br.a + br.b + br.c)} a ${f(br.R)} ${f(br.R)} 0 0 1 ${f(-br.arc)} ${f(br.arc)} c ${f(-br.c)} ${f(br.d)} ${f(-(br.b + br.c))} ${f(br.d)} ${f(-(br.a + br.b + br.c))} ${f(br.d)}`;
    s += ` L ${f(x + P(bl))} ${f(y + h)}`;
    if (bl) s += ` c ${f(-bl.a)} 0 ${f(-(bl.a + bl.b))} 0 ${f(-(bl.a + bl.b + bl.c))} ${f(-bl.d)} a ${f(bl.R)} ${f(bl.R)} 0 0 1 ${f(-bl.arc)} ${f(-bl.arc)} c ${f(-bl.d)} ${f(-bl.c)} ${f(-bl.d)} ${f(-(bl.b + bl.c))} ${f(-bl.d)} ${f(-(bl.a + bl.b + bl.c))}`;
    s += ` L ${f(x)} ${f(y + P(tl))}`;
    if (tl) s += ` c 0 ${f(-tl.a)} 0 ${f(-(tl.a + tl.b))} ${f(tl.d)} ${f(-(tl.a + tl.b + tl.c))} a ${f(tl.R)} ${f(tl.R)} 0 0 1 ${f(tl.arc)} ${f(-tl.arc)} c ${f(tl.c)} ${f(-tl.d)} ${f(tl.b + tl.c)} ${f(-tl.d)} ${f(tl.a + tl.b + tl.c)} ${f(-tl.d)}`;
    return s + " Z";
  }

  // ── per-element state ──────────────────────────────────────────────────────
  const state = new WeakMap(); // el → { key, layer, base }
  // Never reshaped: bubbles and their parts, SVG internals, the media viewer's stage.
  const SKIP = ".bubble, .bubble *, .tail, .media-wrap, .photo-tail, svg, svg *, .mview-slide, video";

  const px = (v) => parseFloat(v) || 0;
  const svgUrl = (w, h, body) =>
    'url("data:image/svg+xml,' + encodeURIComponent(
      `<svg xmlns="http://www.w3.org/2000/svg" width="${f(w)}" height="${f(h)}" viewBox="0 0 ${f(w)} ${f(h)}">${body}</svg>`
    ) + '")';

  /** Read the cascade's border colour/width as it is right now (our override lifted). */
  function cascadeBorder(el, st) {
    const prev = el.style.borderColor;
    if (st && st.borderOff) el.style.borderColor = "";
    const cs = getComputedStyle(el);
    const out = {
      widths: [cs.borderTopWidth, cs.borderRightWidth, cs.borderBottomWidth, cs.borderLeftWidth].map(px),
      styles: [cs.borderTopStyle, cs.borderRightStyle, cs.borderBottomStyle, cs.borderLeftStyle],
      color: cs.borderTopColor,
    };
    if (st && st.borderOff) el.style.borderColor = prev;
    return out;
  }

  function render(el) {
    if (!el.isConnected) return;
    const w = el.offsetWidth, h = el.offsetHeight;
    if (!w || !h) return;
    let st = state.get(el);
    if (!st) { st = {}; state.set(el, st); }
    const cs = getComputedStyle(el);
    const radii = [cs.borderTopLeftRadius, cs.borderTopRightRadius, cs.borderBottomRightRadius, cs.borderBottomLeftRadius].map(px);
    if (!radii.some((r) => r > 0.5)) { clear(el); return; }
    // A circle or pill at this size stays one (radius ≥ half the short side).
    if (radii.every((r) => r >= Math.min(w, h) / 2 - 0.5)) { clear(el); return; }
    // Content reaching outside the box (a menu, a badge) would be clipped.
    if (cs.overflowX === "visible" && cs.overflowY === "visible" &&
        (el.scrollWidth > el.clientWidth + 2 || el.scrollHeight > el.clientHeight + 2)) { clear(el); return; }

    const bd = cascadeBorder(el, st);
    const uniform = bd.widths.every((x) => x === bd.widths[0]) && bd.styles.every((x) => x === "solid");
    const bw = uniform ? bd.widths[0] : 0;
    const focused = el.matches(":focus-visible");
    const accent = getComputedStyle(document.documentElement).getPropertyValue("--accent").trim() || "#007aff";
    const key = [w, h, radii.join(), bw, bd.color, focused].join("|");
    if (st.key === key) return;
    st.key = key;

    el.style.clipPath = `path('${squirclePath(0, 0, w, h, radii)}')`;

    // The border (and a focus ring) as an exact squircle ring on top.
    let layer = "";
    const rings = [];
    if (bw > 0 && bd.color && !/rgba\(0, 0, 0, 0\)|transparent/.test(bd.color)) {
      const inner = squirclePath(bw, bw, w - 2 * bw, h - 2 * bw, radii.map((r) => Math.max(0, r - bw)));
      rings.push(`<path fill-rule="evenodd" fill="${bd.color}" d="${squirclePath(0, 0, w, h, radii)} ${inner}"/>`);
    }
    if (focused) {
      const t = 2;
      const inner = squirclePath(t, t, w - 2 * t, h - 2 * t, radii.map((r) => Math.max(0, r - t)));
      rings.push(`<path fill-rule="evenodd" fill="${accent}" d="${squirclePath(0, 0, w, h, radii)} ${inner}"/>`);
      el.style.outline = "none";
      st.outlineOff = true;
    } else if (st.outlineOff) {
      el.style.outline = "";
      st.outlineOff = false;
    }
    if (rings.length) layer = svgUrl(w, h, rings.join(""));

    if (bw > 0 && uniform) {
      el.style.borderColor = "transparent";
      st.borderOff = true;
    }
    paintLayer(el, st, layer);
  }

  /** Put our ring on top of the element's own backgrounds, keeping theirs intact. */
  function paintLayer(el, st, layer) {
    if (st.layer === layer) return;
    // The element's own background lists, read with our layer lifted.
    if (st.layer) {
      el.style.backgroundImage = st.base.image;
      el.style.backgroundSize = st.base.size;
      el.style.backgroundRepeat = st.base.repeat;
      el.style.backgroundPosition = st.base.position;
      el.style.backgroundOrigin = st.base.origin;
      el.style.backgroundClip = st.base.clip;
    }
    st.base = {
      image: el.style.backgroundImage, size: el.style.backgroundSize, repeat: el.style.backgroundRepeat,
      position: el.style.backgroundPosition, origin: el.style.backgroundOrigin, clip: el.style.backgroundClip,
    };
    st.layer = layer;
    if (!layer) return;
    const cs = getComputedStyle(el);
    const own = cs.backgroundImage === "none" ? "" : cs.backgroundImage;
    const join = (ours, theirs) => (own ? `${ours}, ${theirs}` : ours);
    el.style.backgroundImage = join(layer, own);
    el.style.backgroundSize = join("100% 100%", cs.backgroundSize);
    el.style.backgroundRepeat = join("no-repeat", cs.backgroundRepeat);
    el.style.backgroundPosition = join("0 0", cs.backgroundPosition);
    el.style.backgroundOrigin = join("border-box", cs.backgroundOrigin);
    el.style.backgroundClip = join("border-box", cs.backgroundClip);
  }

  function clear(el) {
    const st = state.get(el);
    if (!st) return;
    el.style.clipPath = "";
    if (st.borderOff) el.style.borderColor = "";
    if (st.outlineOff) el.style.outline = "";
    if (st.layer) paintLayer(el, st, "");
    state.delete(el);
  }

  // ── tracking ───────────────────────────────────────────────────────────────
  const ro = new ResizeObserver((entries) => entries.forEach((e) => render(e.target)));
  const tracked = new Set();
  let queued = new Set(), frame = 0;
  const schedule = (el) => {
    queued.add(el);
    if (!frame) frame = requestAnimationFrame(() => {
      frame = 0;
      const list = queued; queued = new Set();
      list.forEach((x) => { if (tracked.has(x)) render(x); else consider(x); });
    });
  };
  const dirty = (el) => { const st = state.get(el); if (st) st.key = ""; schedule(el); };

  /** Track `el` if its corners are rounded at all; render() decides the rest. */
  function consider(el) {
    if (tracked.has(el) || !el.isConnected || el.matches(SKIP)) return;
    const cs = getComputedStyle(el);
    if (px(cs.borderTopLeftRadius) + px(cs.borderTopRightRadius) + px(cs.borderBottomRightRadius) + px(cs.borderBottomLeftRadius) <= 1) return;
    tracked.add(el);
    ro.observe(el);
    schedule(el);
  }
  function scan(root) {
    if (root.nodeType !== 1) return;
    consider(root);
    root.querySelectorAll("*").forEach(consider);
  }
  function untrack(el) {
    if (!tracked.has(el)) return;
    clear(el);
    tracked.delete(el);
    ro.unobserve(el);
  }

  // State changes that move the border colour or radius: hover, press, focus.
  const refresh = (e) => {
    for (let n = e.target; n && n.nodeType === 1; n = n.parentElement) if (tracked.has(n)) dirty(n);
  };
  ["pointerover", "pointerout", "focusin", "focusout", "pointerdown", "pointerup"].forEach((t) =>
    document.addEventListener(t, (e) => { refresh(e); setTimeout(() => refresh(e), 220); }, true));

  new MutationObserver((muts) => {
    for (const m of muts) {
      if (m.type === "childList") {
        m.addedNodes.forEach(scan);
        m.removedNodes.forEach((n) => {
          if (n.nodeType !== 1) return;
          [n, ...n.querySelectorAll("*")].forEach((x) => { if (tracked.has(x)) { tracked.delete(x); ro.unobserve(x); } });
        });
        // New or removed content can start or stop spilling out of a box.
        for (let n = m.target; n && n.nodeType === 1; n = n.parentElement) if (tracked.has(n)) dirty(n);
      } else if (m.type === "attributes" && m.target.nodeType === 1) {
        if (m.target === document.documentElement || m.target === document.body) {
          tracked.forEach(dirty); // theme change
          if (m.target === document.body) scan(document.body);
        } else if (tracked.has(m.target)) {
          dirty(m.target);
        } else {
          consider(m.target); // a class change can round an element
        }
      }
    }
  }).observe(document.documentElement, { childList: true, subtree: true, attributes: true, attributeFilter: ["class", "data-theme", "data-style", "data-size", "data-shape", "hidden"] });

  const start = () => scan(document.body);
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", start);
  else start();
})();
