/* Alline Liquid Glass for the web.
 *
 * A port of the Android `liquidglass` module's behaviour, kept small:
 *
 *  - The switch and slider are plain controls moved by CSS transitions. The
 *    tab bar's pill keeps the module's motion: GlassSpring (unit mass,
 *    semi-implicit Euler in 2 ms steps) and GlassWobble with the Smooth jelly,
 *    numbers copied from GlassMotion.kt.
 *  - Frost, tint and the rim are CSS (glass.css). Refraction — the rim bending
 *    what's under it — is an SVG displacement filter inside backdrop-filter,
 *    which only Chromium renders; elsewhere it is simply not drawn, never faked.
 *  - One requestAnimationFrame loop runs while anything moves, and stops.
 *
 *   LG.toggle(el, { checked, onChange })
 *   LG.slider(el, { value, onChange, onEnd, steps })
 *   LG.tabbar(el, { tabs: [{ label, icon }], selected, onSelect })
 *   LG.surface(el, { radius, bevel, refraction, blur, saturation })
 *   LG.set({ blur: 1.2, ... }) / LG.settings / LG.onChange(fn)
 */
(function () {
  "use strict";

  const clamp = (v, a, b) => (v < a ? a : v > b ? b : v);
  const mm = (q) => { try { return window.matchMedia(q).matches; } catch (e) { return false; } };

  // ── Springs ───────────────────────────────────────────────────────────────
  class Spring {
    constructor(stiffness, damping, initial = 0) {
      this.k = stiffness; this.z = damping;
      this.value = initial; this.velocity = 0; this.target = initial;
    }
    step(dt) {
      const c = 2 * this.z * Math.sqrt(this.k);
      let left = dt;
      while (left > 0) {
        const h = Math.min(left, 0.002);
        this.velocity += (-this.k * (this.value - this.target) - c * this.velocity) * h;
        this.value += this.velocity * h;
        left -= h;
      }
    }
    settled(e) { return Math.abs(this.value - this.target) < e && Math.abs(this.velocity) < e * 10; }
    snapTo(v) { this.value = v; this.target = v; this.velocity = 0; }
    set(k, z) { this.k = k; this.z = z; }
  }

  // GlassJelly.Smooth (the tab bar's), as in GlassMotion.kt.
  const JELLY = {
    smooth: { follow: 700, hopK: 230, hopZ: 0.72, speedK: 260, speedZ: 0.45, widthZ: 0.55, heightZ: 0.65,
      gainX: 0.06, gainY: 0.02, clampX: 0.12, clampY: 0.08, signed: false, squashOnHop: true },
  };

  // One frame loop for everything that moves.
  const moving = new Set();
  let raf = 0, lastT = 0;
  function tick(t) {
    const dt = lastT ? Math.min((t - lastT) / 1000, 1 / 30) : 1 / 60;
    lastT = t;
    for (const w of Array.from(moving)) if (w.step(dt)) moving.delete(w);
    if (moving.size) raf = requestAnimationFrame(tick);
    else { raf = 0; lastT = 0; }
  }
  function run(w) { moving.add(w); if (!raf) { lastT = 0; raf = requestAnimationFrame(tick); } }

  let reduceMotion = mm("(prefers-reduced-motion: reduce)");

  /** GlassWobble: a value moved by a finger, with the jelly of the glass. */
  class Wobble {
    constructor({ initial = 0, min = 0, max = 1, pressedScale = 1.5, sensitivity = 1, jelly = "smooth", onFrame }) {
      this.min = min; this.max = max; this.span = max - min > 0 ? max - min : 1;
      this.pressedScale = pressedScale; this.sensitivity = sensitivity;
      this.j = JELLY[jelly] || JELLY.smooth;
      this.pos = new Spring(this.j.follow, 1, clamp(initial, min, max));
      this.speed = new Spring(this.j.speedK, this.j.speedZ);
      this.held = new Spring(1000, 1);
      this.width = new Spring(250, this.j.widthZ, 1);
      this.height = new Spring(250, this.j.heightZ, 1);
      this.letGo = false; this.following = true;
      this.onFrame = onFrame || (() => {});
      this.onFrame(this);
    }
    get value() { return this.pos.value; }
    get targetValue() { return this.pos.target; }
    get press() { return this.held.value; }
    get wobble() { return reduceMotion ? 0 : this.speed.value * this.sensitivity; }
    get scaleX() { return this.width.value / (1 - clamp(this.wobble * this.j.gainX, -this.j.clampX, this.j.clampX)); }
    get scaleY() { return this.height.value * (1 - clamp(this.wobble * this.j.gainY, -this.j.clampY, this.j.clampY)); }
    pressDown() {
      this.letGo = false;
      this.held.target = 1; this.width.target = this.pressedScale; this.height.target = this.pressedScale;
      run(this);
    }
    release() { this.letGo = true; run(this); }
    moveTo(t) {
      this.following = true;
      this.pos.set(this.j.follow, 1);
      this.pos.target = clamp(t, this.min, this.max);
      run(this);
    }
    hopTo(t) {
      this.pressDown();
      this.following = false;
      this.pos.set(this.j.hopK, this.j.hopZ);
      this.pos.target = clamp(t, this.min, this.max);
      this.release();
    }
    snapTo(t) { this.pos.snapTo(clamp(t, this.min, this.max)); this.speed.snapTo(0); this.onFrame(this); }
    step(dt) {
      const all = [this.pos, this.speed, this.held, this.width, this.height];
      if (reduceMotion) { this.pos.snapTo(this.pos.target); this.speed.snapTo(0); }
      else {
        this.pos.step(dt);
        this.speed.target = !this.following && !this.j.squashOnHop ? 0
          : this.j.signed ? this.pos.velocity / this.span : Math.abs(this.pos.velocity) / this.span;
        this.speed.step(dt);
      }
      if (this.letGo && Math.abs(this.pos.value - this.pos.target) < this.span * 0.025) {
        this.letGo = false;
        this.held.target = 0; this.width.target = 1; this.height.target = 1;
      }
      for (const s of [this.held, this.width, this.height]) reduceMotion ? s.snapTo(s.target) : s.step(dt);
      const done = !this.letGo && this.pos.settled(this.span * 0.0005) && this.speed.settled(0.002) &&
        this.held.settled(0.001) && this.width.settled(0.001) && this.height.settled(0.001);
      if (done) for (const s of all) s.snapTo(s.target);
      this.onFrame(this);
      return done;
    }
  }

  // ── Settings: Android's GlassCustomization, plus the components choice ─────
  const DEFAULTS = { mode: "glass", theme: "system", refract: true,
    blur: 1, refraction: 1, edge: 1, highlight: 1, tint: 1, saturation: 1, dispersion: 0 };
  // v2: an earlier build saved refraction off on mid-range devices; start everyone fresh.
  const KEY = "alline.glass.v2";
  const ua = navigator.userAgent;
  const brands = (navigator.userAgentData && navigator.userAgentData.brands) || [];
  /** Only Chromium draws an SVG filter inside backdrop-filter. */
  const canRefract = !/Firefox|FxiOS|CriOS|EdgiOS|OPiOS/.test(ua) &&
    (brands.some((b) => b.brand === "Chromium") || (/\bChrome\/\d+/.test(ua) && !/iPhone|iPad/.test(ua)));
  const cores = navigator.hardwareConcurrency || 4;
  const memory = navigator.deviceMemory || 4;
  /**
   * Weak hardware gets Flat by default. Refraction itself is on everywhere it
   * can be drawn: with small maps and compositor-only motion it costs about
   * what plain blur does (measured: 0.2-0.5 ms a frame scrolling or dragging).
   */
  const weak = cores <= 2 || memory <= 2;
  const reduceTransparency = mm("(prefers-reduced-transparency: reduce)");

  let settings = Object.assign({}, DEFAULTS);
  try { Object.assign(settings, JSON.parse(localStorage.getItem(KEY) || "{}")); } catch (e) {}
  // The web has no Liquid Glass any more: every surface is drawn Flat (solid,
  // no blur, refraction, rim or highlight), whatever was saved before. The
  // switches, sliders and tab bar still come from here; only the glass is gone.
  settings.mode = "flat";
  settings.refract = false;
  const listeners = [];

  function dark() {
    return settings.theme === "dark" || (settings.theme === "system" && mm("(prefers-color-scheme: dark)"));
  }
  /** Whether refraction is being drawn right now (and why not, if it isn't). */
  let solid = false;
  const flat = () => settings.mode === "flat" || solid;
  function refracting() { return canRefract && settings.refract && !flat(); }

  function apply() {
    const r = document.documentElement;
    r.style.setProperty("--lg-blur", settings.blur);
    r.style.setProperty("--lg-tint", settings.tint);
    r.style.setProperty("--lg-hl", settings.highlight);
    r.style.setProperty("--lg-sat", settings.saturation);
    r.classList.toggle("lg-flat", flat());
    r.classList.toggle("lg-dark", dark());
    refreshFilters();
    listeners.slice().forEach((fn) => fn(settings));
  }
  function set(patch) {
    const mapsChange = "edge" in patch && patch.edge !== settings.edge;
    Object.assign(settings, patch, { mode: "flat", refract: false });
    try { localStorage.setItem(KEY, JSON.stringify(settings)); } catch (e) {}
    if (mapsChange) scheduleMaps();
    apply();
  }
  function reset() {
    const keep = { mode: "flat", theme: settings.theme, refract: false };
    settings = Object.assign({}, DEFAULTS, keep);
    try { localStorage.setItem(KEY, JSON.stringify(settings)); } catch (e) {}
    scheduleMaps();
    apply();
  }
  try { window.matchMedia("(prefers-color-scheme: dark)").addEventListener("change", apply); } catch (e) {}
  try { window.matchMedia("(prefers-reduced-motion: reduce)").addEventListener("change", (e) => { reduceMotion = e.matches; }); } catch (e) {}

  // ── Refraction (Chromium): a displacement map per surface size ─────────────
  const NS = "http://www.w3.org/2000/svg";
  let defs = null;
  const surfaces = new Set();
  let nextId = 0;
  const mapCache = new Map();

  function ensureDefs() {
    if (defs) return defs;
    const svg = document.createElementNS(NS, "svg");
    svg.setAttribute("width", "0"); svg.setAttribute("height", "0"); svg.setAttribute("aria-hidden", "true");
    svg.style.position = "absolute";
    defs = document.createElementNS(NS, "defs");
    svg.appendChild(defs);
    document.body.appendChild(svg);
    return defs;
  }

  /**
   * The rim of a rounded rect as a displacement map: neutral grey inside, and
   * across the bevel a push towards the middle that grows to the edge on a
   * circular profile, so the edge magnifies what's under it (the module's
   * positive refraction). Sampling inward keeps every read inside the backdrop.
   *
   * Drawn SMALL on purpose: Chromium re-processes an feImage on the main
   * thread every frame the glass redraws, at a cost that grows with its pixel
   * count (measured while scrolling: a screen-resolution map cost 12 ms a
   * frame, a half-resolution one 0.3 ms). The filter blurs the small map back
   * into a smooth field, so the bend never steps.
   */
  function makeMap(w, h, r, bevel, k) {
    const key = [Math.round(w), Math.round(h), Math.round(r), Math.round(bevel), k.toFixed(3)].join("x");
    if (mapCache.has(key)) return mapCache.get(key);
    const cw = Math.max(2, Math.round(w * k)), ch = Math.max(2, Math.round(h * k));
    const sx = cw / w, sy = ch / h;
    const cv = document.createElement("canvas");
    cv.width = cw; cv.height = ch;
    const ctx = cv.getContext("2d");
    const img = ctx.createImageData(cw, ch);
    const data = img.data;
    const hw = w / 2, hh = h / 2, rr = Math.min(r, hw, hh);
    const ex = hw - rr, ey = hh - rr;
    for (let j = 0; j < ch; j++) {
      const y = (j + 0.5) / sy - hh, ay = Math.abs(y), syn = y < 0 ? -1 : 1;
      for (let i = 0; i < cw; i++) {
        const x = (i + 0.5) / sx - hw, ax = Math.abs(x), sxn = x < 0 ? -1 : 1;
        // Distance inside the rounded rect, and the outward normal, exactly.
        const qx = ax - ex, qy = ay - ey;
        let depth, nx, ny;
        if (qx > 0 && qy > 0) {
          const d = Math.hypot(qx, qy) || 1e-6;
          depth = rr - d; nx = sxn * qx / d; ny = syn * qy / d;
        } else if (qx > qy) { depth = rr - qx; nx = sxn; ny = 0; }
        else { depth = rr - qy; nx = 0; ny = syn; }
        let R = 128, G = 128;
        if (depth > 0 && depth < bevel) {
          const t = 1 - depth / bevel;
          const m = 1 - Math.sqrt(1 - t * t); // a lens: steepest at the very edge
          R = 128 - 127 * nx * m;
          G = 128 - 127 * ny * m;
        }
        const o = (j * cw + i) * 4;
        data[o] = R; data[o + 1] = G; data[o + 2] = 128; data[o + 3] = 255;
      }
    }
    ctx.putImageData(img, 0, 0);
    const url = cv.toDataURL();
    mapCache.set(key, url);
    return url;
  }

  /**
   * The bend along one axis, as a strip one pixel thick at full screen
   * resolution: across the bevel at each end, a push inward on the lens
   * profile (steepest at the very edge), neutral between. A surface's lens is
   * two of these, the side edges' (red, horizontal) and the top and bottom's
   * (green, vertical), stretched across it and added. Thin strips keep the rim
   * as crisp as a full map at a few hundred pixels, which is what makes the
   * filter cheap (its per-frame cost follows the map's pixel count).
   */
  function makeStrip(len, bevel, axis) {
    const k = Math.min(window.devicePixelRatio || 1, 3);
    const n = Math.max(2, Math.min(2048, Math.round(len * k)));
    const b = Math.min(bevel, len / 2);
    const key = axis + [Math.round(len), Math.round(b * 10), n].join("x");
    if (mapCache.has(key)) return mapCache.get(key);
    const cv = document.createElement("canvas");
    cv.width = axis === "x" ? n : 1; cv.height = axis === "x" ? 1 : n;
    const ctx = cv.getContext("2d");
    const img = ctx.createImageData(cv.width, cv.height);
    for (let i = 0; i < n; i++) {
      const pos = (i + 0.5) * len / n;
      const near = Math.min(pos, len - pos);          // distance in from the nearer end
      const out = pos < len / 2 ? -1 : 1;             // the outward normal there
      let v = 128;
      if (near < b) {
        const t = 1 - near / b;
        v = 128 - 127 * out * (1 - Math.sqrt(1 - t * t));
      }
      const o = i * 4;
      img.data[o] = axis === "x" ? v : 0;
      img.data[o + 1] = axis === "x" ? 0 : v;
      img.data[o + 2] = 0;
      img.data[o + 3] = 255;
    }
    ctx.putImageData(img, 0, 0);
    const url = cv.toDataURL();
    mapCache.set(key, url);
    return url;
  }

  function el(tag, attrs) { const e = document.createElementNS(NS, tag); for (const a in attrs) e.setAttribute(a, attrs[a]); return e; }

  /** The colour split this surface draws: its style's own plus the person's. */
  const dispersionOf = (s) => (s.o.dispersion || 0) + settings.dispersion;

  /**
   * (Re)builds one surface's lens: its displacement field (two crisp strips for
   * a surface; a small exact map, smoothed, for a knob or pill lens), then the
   * bend (three bends, one per colour, when it splits colour like the app's
   * chromatic aberration). Frost and saturation happen before it, in CSS, where
   * the compositor does them and a slider never rebuilds anything.
   */
  function buildFilter(s) {
    const w = s.o.lens ? s.o.w : s.el.offsetWidth, h = s.o.lens ? s.o.h : s.el.offsetHeight;
    if (!(w >= 2 && h >= 2)) return;
    const radius = s.o.radius === "capsule" ? Math.min(w, h) / 2 : (s.o.radius || 0);
    const bevel = Math.max(1, s.o.bevel * settings.edge);
    if (!s.filter) {
      s.id = "lg-f" + (nextId++);
      s.filter = el("filter", { id: s.id, x: "0", y: "0", filterUnits: "userSpaceOnUse", primitiveUnits: "userSpaceOnUse", "color-interpolation-filters": "sRGB" });
      ensureDefs().appendChild(s.filter);
    }
    s.filter.setAttribute("width", w); s.filter.setAttribute("height", h);
    while (s.filter.firstChild) s.filter.removeChild(s.filter.firstChild);
    const img = (href, result) => el("feImage", { href, x: "0", y: "0", width: w, height: h, preserveAspectRatio: "none", result });
    if (s.o.lens) {
      // A knob or pill: small, so an exact map (its caps are true half-circles).
      const k = 1.5;
      const map = makeMap(w, h, radius, bevel, k);
      s.maps = [map];
      s.filter.appendChild(img(map, "raw"));
      s.filter.appendChild(el("feGaussianBlur", { in: "raw", stdDeviation: (0.7 / k).toFixed(2), edgeMode: "duplicate", result: "map" }));
    } else {
      const sx = makeStrip(w, bevel, "x"), sy = makeStrip(h, bevel, "y");
      s.maps = [sx, sy];
      s.filter.appendChild(img(sx, "mx"));
      s.filter.appendChild(img(sy, "my"));
      // red from the side strip + green from the top-and-bottom strip
      s.filter.appendChild(el("feComposite", { in: "mx", in2: "my", operator: "arithmetic", k1: "0", k2: "1", k3: "1", k4: "0", result: "map" }));
    }
    s.disp = [];
    const split = dispersionOf(s) > 0;
    if (split) {
      // Red bends further than green, blue less: the rainbow at the rim.
      const keep = ["1 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 0 1 0", "0 0 0 0 0 0 1 0 0 0 0 0 0 0 0 0 0 0 1 0", "0 0 0 0 0 0 0 0 0 0 0 0 1 0 0 0 0 0 1 0"];
      ["r", "g", "b"].forEach((c, i) => {
        const n = el("feDisplacementMap", { in: "SourceGraphic", in2: "map", xChannelSelector: "R", yChannelSelector: "G", result: "d" + c });
        n.dataset.c = String(1 - i); // +1 red, 0 green, -1 blue
        s.disp.push(n);
        s.filter.appendChild(n);
        s.filter.appendChild(el("feColorMatrix", { in: "d" + c, type: "matrix", values: keep[i], result: "k" + c }));
      });
      s.filter.appendChild(el("feBlend", { in: "kr", in2: "kg", mode: "screen", result: "rg" }));
      s.filter.appendChild(el("feBlend", { in: "rg", in2: "kb", mode: "screen" }));
    } else {
      const n = el("feDisplacementMap", { in: "SourceGraphic", in2: "map", xChannelSelector: "R", yChannelSelector: "G" });
      n.dataset.c = "0";
      s.disp.push(n);
      s.filter.appendChild(n);
    }
    s.split = split;
    tune(s);
  }

  /** How far the lens bends, and how far apart the colours go. */
  function tune(s) {
    if (!s.filter) return;
    const depth = s.o.refraction * settings.refraction;
    const d = dispersionOf(s);
    s.disp.forEach((n) => n.setAttribute("scale", String(2 * depth * (1 + 0.3 * d * Number(n.dataset.c)))));
  }

  /**
   * Maps decoded so far. A filter whose feImage hasn't decoded yet draws black
   * (it bends by a map of zeros), and Chromium doesn't always redraw once the
   * image arrives, so a surface keeps its plain frost until its map is ready.
   */
  const decoded = new Set();
  function whenDecoded(url, then) {
    if (decoded.has(url)) return true;
    const im = new Image();
    im.src = url;
    const done = () => { decoded.add(url); then(); };
    (im.decode ? im.decode() : Promise.resolve()).then(done, done);
    return false;
  }

  function attach(s) {
    if (refracting()) {
      if (!s.filter || s.split !== dispersionOf(s) > 0) buildFilter(s);
      else tune(s);
      if (s.filter && !s.maps.every((u) => whenDecoded(u, () => attach(s)))) { clear(s); return; }
      if (s.filter) {
        // Frost before the lens, as the module draws it, from the same CSS
        // variables the plain glass uses, so the blur and saturation sliders
        // stay live without touching the filter.
        const v = s.o.lens ? "url(#" + s.id + ")"
          : "blur(calc(var(--lg-b, 5px) * var(--lg-blur))) saturate(calc(var(--lg-s, 1.5) * var(--lg-sat))) brightness(1.04) url(#" + s.id + ")";
        if (s.o.lens) { s.el.style.backdropFilter = v; s.el.style.webkitBackdropFilter = v; warm(s); }
        else s.el.style.setProperty("--lg-bf", v);
      }
    } else clear(s);
  }
  /**
   * Draws a lens once, invisibly, as soon as it can refract: Chromium builds a
   * filter the first time it draws it, and that first build would otherwise
   * land on the frame a finger first touches the knob.
   */
  function warm(s) {
    if (s.warmed || s.shown > 0) return;
    s.warmed = true;
    const el = s.el;
    el.style.visibility = "visible";
    el.style.opacity = "0.004";
    requestAnimationFrame(() => requestAnimationFrame(() => {
      if (s.shown > 0) return; // held meanwhile: the control owns it now
      el.style.visibility = "hidden";
      el.style.opacity = "0";
    }));
  }

  /** Back to plain frost (or, for a lens, nothing). */
  function clear(s) {
    if (s.o.lens) { s.el.style.backdropFilter = ""; s.el.style.webkitBackdropFilter = ""; }
    else s.el.style.removeProperty("--lg-bf");
  }
  // Settings sliders fire many times a frame; the lenses follow once per frame.
  let refreshQueued = false;
  function refreshFilters() {
    if (refreshQueued) return;
    refreshQueued = true;
    requestAnimationFrame(() => { refreshQueued = false; surfaces.forEach(attach); });
  }
  let mapsTimer = 0;
  function scheduleMaps() {
    clearTimeout(mapsTimer);
    mapsTimer = setTimeout(() => { mapCache.clear(); surfaces.forEach((s) => { if (s.filter) buildFilter(s); attach(s); }); }, 120);
  }
  // A resize rebuilds only the glass that changed size, once it has settled.
  const pendingResize = new Set();
  let resizeTimer = 0;
  const resized = typeof ResizeObserver === "function" ? new ResizeObserver((entries) => {
    entries.forEach((e) => { const s = e.target.__lg; if (s) { glintReach(s.el); pendingResize.add(s); } });
    clearTimeout(resizeTimer);
    resizeTimer = setTimeout(() => {
      if (refracting()) pendingResize.forEach((s) => { buildFilter(s); attach(s); });
      pendingResize.clear();
    }, 100);
  }) : null;

  /**
   * How far a surface's highlight glints run: along each side, about 40 % of
   * that side (so a long bar gets a long sweep of light), and never less than
   * enough to wrap the corner's curve.
   */
  function glintReach(node) {
    const w = node.offsetWidth, h = node.offsetHeight;
    if (!(w > 0 && h > 0)) return;
    const wrap = Math.min(Math.min(w, h) * 1.15, 110);
    node.style.setProperty("--lg-hl-x", Math.round(Math.min(Math.max(w * 0.42, wrap), 340)) + "px");
    node.style.setProperty("--lg-hl-y", Math.round(Math.min(Math.max(h * 0.42, wrap), 220)) + "px");
  }

  /**
   * Registers glass for refraction. Options are the style's own numbers from
   * GlassTokens.kt (px): radius ("capsule" or px), bevel, refraction,
   * dispersion. lens: a layer of a control (knob, tab pill) at a fixed size
   * w x h that the control scales and fades in; at rest it is not drawn at all.
   */
  function surface(node, opts) {
    if (!opts || !opts.lens) {
      // the glass layer (::before) needs a positioned box; leave positioned ones be
      if (getComputedStyle(node).position === "static") node.style.position = "relative";
    }
    const s = { el: node, o: Object.assign({ radius: 0, bevel: 16, refraction: 16, dispersion: 0, lens: false }, opts), shown: -1 };
    node.__lg = s;
    if (!s.o.lens) glintReach(node);
    surfaces.add(s);
    if (resized && !s.o.lens) resized.observe(node);
    attach(s);
    return {
      /** A lens's strength this frame, as opacity: nothing is rebuilt while it moves. */
      amount(p) {
        const q = p < 0.003 ? 0 : Math.min(1, p);
        if (q === s.shown) return;
        if (s.shown < 0 || (q === 0) !== (s.shown === 0)) node.style.visibility = q === 0 ? "hidden" : "visible";
        s.shown = q;
        node.style.opacity = q.toFixed(3);
      },
      /** A lens whose resting size changed (the tab pill, when the bar resizes). */
      setBase(w, h) { s.o.w = w; s.o.h = h; if (s.filter && refracting()) { buildFilter(s); attach(s); } },
      remove() { surfaces.delete(s); if (resized) resized.unobserve(node); if (s.filter) s.filter.remove(); },
    };
  }

  // ── Switch: a plain toggle. A white knob slides across a track that turns
  // green; CSS transitions do the motion (transform and opacity only). Tap it,
  // drag the knob across, or use Space / Enter.
  function toggle(node, { checked = false, onChange = () => {}, label } = {}) {
    node.classList.add("lg-switch");
    node.type = "button";
    node.setAttribute("role", "switch");
    if (label) node.setAttribute("aria-label", label);
    node.innerHTML = '<span class="lg-track"></span><span class="lg-track lg-on"></span><span class="lg-knob"></span>';
    const on = node.children[1], knob = node.children[2];
    const travel = 20, inset = 2;
    let cur = !!checked, swallowClick = false;
    const place = (f) => {
      knob.style.transform = "translate3d(" + (inset + travel * f).toFixed(2) + "px,0,0)";
      on.style.opacity = f.toFixed(3);
    };
    const show = () => { node.setAttribute("aria-checked", String(cur)); place(cur ? 1 : 0); };
    show();
    node.addEventListener("pointerdown", (e) => {
      if (node.disabled || e.button > 0) return;
      e.preventDefault();
      node.setPointerCapture(e.pointerId);
      node.classList.add("lg-dragging");
      let f = cur ? 1 : 0, moved = 0, lastX = e.clientX;
      const move = (ev) => {
        const dx = ev.clientX - lastX; lastX = ev.clientX;
        if (!dx) return;
        moved += Math.abs(dx);
        f = clamp(f + dx / travel, 0, 1);
        place(f);
      };
      const up = () => {
        node.removeEventListener("pointermove", move);
        node.removeEventListener("pointerup", up);
        node.removeEventListener("pointercancel", up);
        node.classList.remove("lg-dragging");
        // a drag lands on the nearer side; a tap flips it
        const target = moved > 6 ? f >= 0.5 : !cur;
        swallowClick = true;
        const changed = target !== cur;
        cur = target;
        show();
        if (changed) onChange(cur);
      };
      node.addEventListener("pointermove", move);
      node.addEventListener("pointerup", up);
      node.addEventListener("pointercancel", up);
    });
    node.addEventListener("click", () => {
      if (swallowClick) { swallowClick = false; return; }
      if (node.disabled) return;
      cur = !cur; show(); onChange(cur);
    });
    return {
      get checked() { return cur; },
      set(v) { v = !!v; if (v === cur) return; cur = v; show(); },
      disable(d) { node.disabled = !!d; },
    };
  }

  // ── Slider: a plain slider. A rail filled to the value and a white knob on
  // it. Drag the knob, tap the rail to jump there, or use the arrow keys.
  function slider(node, { value = 0, onChange = () => {}, onEnd = () => {}, steps = 0, label } = {}) {
    node.classList.add("lg-slider");
    node.setAttribute("role", "slider");
    node.tabIndex = 0;
    if (label) node.setAttribute("aria-label", label);
    node.setAttribute("aria-valuemin", "0"); node.setAttribute("aria-valuemax", "100");
    node.innerHTML = '<span class="lg-rail"><span class="lg-fill"></span></span><span class="lg-knob"></span>';
    const fill = node.firstChild.firstChild, knob = node.lastChild;
    const knobW = 40;
    let trackW = node.clientWidth || 1, dragging = false, val = clamp(value, 0, 1);
    const snap = (v) => (steps > 0 ? Math.round(v * steps) / steps : v);
    const place = (v) => {
      const x = clamp(trackW * v - knobW / 2, -knobW / 4, Math.max(trackW - knobW * 3 / 4, -knobW / 4));
      knob.style.transform = "translate3d(" + x.toFixed(2) + "px,0,0)";
      fill.style.transform = "translate3d(" + (trackW * (v - 1)).toFixed(2) + "px,0,0)";
    };
    const show = () => { node.setAttribute("aria-valuenow", String(Math.round(val * 100))); place(val); };
    show();
    if (typeof ResizeObserver === "function") new ResizeObserver(() => { trackW = node.clientWidth || 1; place(val); }).observe(node);
    const emit = (v) => { if (v === val) return; val = v; show(); onChange(v); };
    node.addEventListener("pointerdown", (e) => {
      if (node.getAttribute("aria-disabled") === "true" || e.button > 0) return;
      e.preventDefault();
      node.setPointerCapture(e.pointerId);
      const box = node.getBoundingClientRect();
      const at = (ev) => snap(clamp((ev.clientX - box.left) / trackW, 0, 1));
      const knobAt = trackW * val;
      const onKnob = Math.abs(e.clientX - box.left - knobAt) <= knobW / 2;
      if (!onKnob) { emit(at(e)); onEnd(val); return; } // the rail: jump there
      dragging = true;
      node.classList.add("lg-dragging");
      // keep the grab point: the knob doesn't jump under the finger
      const grab = e.clientX - box.left - knobAt;
      const move = (ev) => emit(snap(clamp((ev.clientX - box.left - grab) / trackW, 0, 1)));
      const up = () => {
        node.removeEventListener("pointermove", move);
        node.removeEventListener("pointerup", up);
        node.removeEventListener("pointercancel", up);
        node.classList.remove("lg-dragging");
        dragging = false;
        onEnd(val);
      };
      node.addEventListener("pointermove", move);
      node.addEventListener("pointerup", up);
      node.addEventListener("pointercancel", up);
    });
    node.addEventListener("keydown", (e) => {
      const step = steps > 0 ? 1 / steps : 0.05;
      const map = { ArrowRight: step, ArrowUp: step, ArrowLeft: -step, ArrowDown: -step, Home: -1, End: 1 };
      if (!(e.key in map)) return;
      e.preventDefault();
      emit(snap(clamp(val + map[e.key], 0, 1)));
      onEnd(val);
    });
    return {
      get value() { return val; },
      set(v) { v = clamp(v, 0, 1); if (dragging || v === val) return; val = v; show(); },
    };
  }

  // ── Tab bar: the module's GlassTabBar on the Smooth jelly ──────────────────
  function tabbar(node, { tabs, selected = 0, onSelect = () => {} }) {
    node.classList.add("lg-tabbar");
    node.setAttribute("role", "tablist");
    const pill = document.createElement("span");
    pill.className = "lg-pill";
    // the lens it becomes when held, the pill at rest (a shade darker than the bar), its rim
    pill.innerHTML = '<span class="lg-lens"></span><span class="lg-body"></span><span class="lg-rim"></span>';
    node.appendChild(pill);
    const buttons = tabs.map((t) => {
      const b = document.createElement("button");
      b.type = "button"; b.className = "lg-tab"; b.setAttribute("role", "tab");
      b.innerHTML = (t.icon || "") + "<span>" + t.label + "</span>";
      b.tabIndex = -1;
      node.appendChild(b);
      return b;
    });
    const count = tabs.length, pad = 4;
    const lens = surface(pill.firstChild, { radius: "capsule", bevel: 12, refraction: 20, dispersion: 1.6, lens: true, w: 80, h: 56 });
    const body = pill.children[1], rim = pill.children[2];
    let sel = selected, tabW = 0, dragging = false, hidden = false, lastP = -1;
    const measure = () => {
      const nw = Math.max(1, (node.clientWidth - pad * 2) / count);
      if (Math.abs(nw - tabW) < 0.5) return;
      tabW = nw;
      pill.style.width = tabW.toFixed(2) + "px";
      lens.setBase(tabW, 56);
    };
    const draw = (w) => {
      pill.style.transform = "translate3d(" + (pad + w.value * tabW).toFixed(2) + "px,0,0) scale(" + w.scaleX.toFixed(4) + "," + w.scaleY.toFixed(4) + ")";
      const p = w.press;
      if (Math.abs(p - lastP) < 0.002) return;
      lastP = p;
      body.style.opacity = (1 - p).toFixed(3);
      rim.style.opacity = p.toFixed(3);
      lens.amount(p);
    };
    const w = new Wobble({ initial: sel, min: 0, max: count - 1, pressedScale: 78 / 56, jelly: "smooth", onFrame: draw });
    measure(); draw(w);
    if (typeof ResizeObserver === "function") new ResizeObserver(() => { measure(); draw(w); }).observe(node);
    const show = () => { pill.style.visibility = hidden ? "hidden" : ""; };
    const aria = () => buttons.forEach((b, i) => { b.setAttribute("aria-selected", String(i === sel && !hidden)); b.tabIndex = i === sel ? 0 : -1; });
    aria();
    const choose = (i) => { hidden = false; show(); if (i !== sel) { sel = i; aria(); onSelect(i); } else aria(); };
    node.addEventListener("pointerdown", (e) => {
      if (e.button > 0) return;
      const box = node.getBoundingClientRect();
      const x = e.clientX - box.left;
      const centre = pad + w.targetValue * tabW + tabW / 2;
      const onPill = !hidden && Math.abs(x - centre) <= tabW / 2;
      node.setPointerCapture(e.pointerId);
      let raw = w.targetValue, moved = 0, lastX = e.clientX;
      if (onPill) { dragging = true; w.pressDown(); }
      const move = (ev) => {
        if (!onPill) return;
        const dx = ev.clientX - lastX; lastX = ev.clientX;
        if (!dx) return;
        moved += Math.abs(dx);
        raw = clamp(raw + dx / tabW, 0, count - 1);
        w.moveTo(raw);
      };
      const up = (ev) => {
        node.removeEventListener("pointermove", move);
        node.removeEventListener("pointerup", up);
        node.removeEventListener("pointercancel", up);
        dragging = false;
        if (onPill && moved > 6) { const i = Math.round(raw); w.hopTo(i); choose(i); return; }
        if (onPill) w.release();
        if (ev.type !== "pointerup") return;
        const i = clamp(Math.floor((ev.clientX - box.left - pad) / tabW), 0, count - 1);
        if (i !== sel || hidden) { hidden = false; w.hopTo(i); choose(i); }
      };
      node.addEventListener("pointermove", move);
      node.addEventListener("pointerup", up);
      node.addEventListener("pointercancel", up);
    });
    // Enter / Space on a focused tab (pointer taps are handled above).
    buttons.forEach((b, i) => b.addEventListener("click", (e) => { if (e.detail === 0) { w.hopTo(i); choose(i); } }));
    node.addEventListener("keydown", (e) => {
      const d = e.key === "ArrowRight" ? 1 : e.key === "ArrowLeft" ? -1 : 0;
      if (!d) return;
      e.preventDefault();
      const i = clamp(sel + d, 0, count - 1);
      w.hopTo(i); choose(i); buttons[i].focus();
    });
    return {
      get selected() { return hidden ? -1 : sel; },
      /** Select tab [i]; -1 hides the pill (nothing here is selected). */
      set(i) {
        if (i < 0) { hidden = true; aria(); show(); return; }
        const was = hidden; hidden = false; show();
        if (i !== sel || was) { sel = i; aria(); if (!dragging) (was ? w.snapTo(i) : w.hopTo(i)); }
      },
    };
  }

  // ── Auto glass: elements an app creates and removes on its own ────────────
  // Glass styles from GlassTokens.kt, px.
  const STYLES = {
    regular: { bevel: 16, refraction: 16 },
    clear: { bevel: 16, refraction: 16 },
    bar: { bevel: 24, refraction: 24 },
    menu: { bevel: 24, refraction: 26 },
    thick: { bevel: 20, refraction: 18 },
  };
  /** Radius for a surface: its data-glass value, else what its CSS rounds it to. */
  function radiusOf(node) {
    const v = node.getAttribute("data-glass");
    if (v === "capsule") return "capsule";
    if (v && !isNaN(+v)) return +v;
    const r = parseFloat(getComputedStyle(node).borderTopLeftRadius) || 0;
    return r >= Math.min(node.offsetWidth, node.offsetHeight) / 2 - 0.5 ? "capsule" : r;
  }
  function glassify(node, style) {
    if (node.__lgHandle) return;
    const st = style || node.getAttribute("data-glass-style") || "regular";
    node.classList.add("lg");
    if (st !== "regular") node.classList.add("lg-" + st);
    node.__lgHandle = surface(node, Object.assign({ radius: radiusOf(node) }, STYLES[st] || STYLES.regular));
  }
  function unglass(node) {
    if (!node.__lgHandle) return;
    node.__lgHandle.remove();
    node.__lgHandle = null;
  }
  /**
   * Turns every [data-glass] element into glass, now and whenever one is added,
   * plus anything matching [rules] (selector -> style), e.g. an app's menus;
   * and releases their filters when they are removed.
   */
  function auto(rules = {}) {
    const sels = Object.keys(rules);
    const visit = (n, add) => {
      if (n.nodeType !== 1) return;
      const hits = [];
      if (n.matches("[data-glass]")) hits.push([n, null]);
      sels.forEach((q) => { if (n.matches(q)) hits.push([n, rules[q]]); });
      n.querySelectorAll("[data-glass]").forEach((m) => hits.push([m, null]));
      sels.forEach((q) => n.querySelectorAll(q).forEach((m) => hits.push([m, rules[q]])));
      hits.forEach(([m, st]) => (add ? glassify(m, st) : unglass(m)));
    };
    visit(document.body, true);
    new MutationObserver((list) => list.forEach((r) => {
      r.removedNodes.forEach((n) => visit(n, false));
      r.addedNodes.forEach((n) => visit(n, true));
    })).observe(document.body, { childList: true, subtree: true });
  }

  window.LG = {
    Wobble, Spring, surface, toggle, slider, tabbar, auto,
    canRefract, weak, reduceTransparency,
    get settings() { return Object.assign({}, settings); },
    get dark() { return dark(); },
    get refracting() { return refracting(); },
    set, reset, apply,
    /** Reduce transparency: draw glass as Flat, whatever Components says. */
    setSolid(v) { v = !!v; if (v === solid) return; solid = v; apply(); },
    /** Calls fn on every settings change; returns a function that stops it. */
    onChange(fn) { listeners.push(fn); return () => { const i = listeners.indexOf(fn); if (i >= 0) listeners.splice(i, 1); }; },
  };
  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", apply);
  else apply();
})();
