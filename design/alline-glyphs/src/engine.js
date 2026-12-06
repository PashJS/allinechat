/*
 * Alline Glyphs — engine.
 *
 * Every glyph is a small function of its stroke weight. The engine evaluates
 * that function into a layered vector description (the "IR"), derives the
 * standard variants from it (fill, circle, square, slash, badges), and renders
 * the IR either straight to SVG (the gallery, live at any weight) or, through
 * tools/build.js, to outlined filled geometry for Android and the web.
 *
 * The IR, in one breath:
 *   Shape  { k: 's' | 'f' | 'sf', d, w, rule }   stroke / fill / stroke+fill
 *   Group  { add: [Shape|Group], sub: [Shape|Group] }   = ∪add − ∪sub
 *   Layer  { lv: 0|1|2, g: Group, mc, knock }
 *
 * `lv` is the hierarchy level (primary / secondary / tertiary). A `knock`
 * layer is drawn on top in the hierarchical and palette modes, and in
 * monochrome it is cut out of everything beneath it instead — which is what
 * makes `checkmark.circle.fill` a hole in one mode and a crisp mark on a
 * tinted disc in the other.
 *
 * Works unchanged in Node (module.exports) and in a browser (window.AG).
 */
(function (root, factory) {
  if (typeof module === 'object' && module.exports) module.exports = factory();
  else root.AG = factory();
})(typeof self !== 'undefined' ? self : this, function () {
  'use strict';

  // ── Weights, scales, colours ─────────────────────────────────────────────
  // Stroke widths on the 24-unit grid. Nine steps, named like text weights so
  // a glyph can match the label beside it.
  const WEIGHTS = [
    { id: 'ultralight', label: 'Ultralight', w: 0.45 },
    { id: 'thin', label: 'Thin', w: 0.75 },
    { id: 'light', label: 'Light', w: 1.1 },
    { id: 'regular', label: 'Regular', w: 1.42 },
    { id: 'medium', label: 'Medium', w: 1.68 },
    { id: 'semibold', label: 'Semibold', w: 1.95 },
    { id: 'bold', label: 'Bold', w: 2.25 },
    { id: 'heavy', label: 'Heavy', w: 2.6 },
    { id: 'black', label: 'Black', w: 2.95 },
  ];
  const WEIGHT = {};
  WEIGHTS.forEach((x) => (WEIGHT[x.id] = x.w));

  // Symbol scale relative to the point size of adjacent text.
  const SCALES = { small: 0.8, medium: 1, large: 1.27 };

  // Multicolor palette.
  const C = {
    red: '#F4473F', orange: '#FF8C1A', yellow: '#FFC53D', green: '#30C85E',
    mint: '#2FCDB4', teal: '#2BB3D9', cyan: '#3DB9F5', blue: '#2F7BF5',
    indigo: '#5A5CE6', purple: '#A259F2', pink: '#FF4D7D', brown: '#A77B53',
    gray: '#8E8E96', white: '#FFFFFF', black: '#1C1C1E', gold: '#F5B41B',
    skin: '#F6B26B', leaf: '#3DBE57', sky: '#45AAF2', cloud: '#B9C4D2',
  };

  const gapFor = (w) => 0.45 + 0.6 * w;

  /**
   * How far a filled silhouette grows past its centreline, as a fraction of
   * the stroke width. An outline reaches 0.5 (half the stroke); fills stop
   * short of that, which keeps the gaps between parts open (head and body,
   * two bubbles, finger slits, gear teeth) instead of letting them bloat
   * shut — especially at the heavy weights.
   */
  const FILL_GROW = 0.31;

  // ── Number formatting ────────────────────────────────────────────────────
  const fmt = (n) => {
    const r = Math.round(n * 1000) / 1000;
    return Object.is(r, -0) ? '0' : String(r);
  };

  // ── Path parsing & transforming ──────────────────────────────────────────
  // Paths come in as SVG strings; transforms need them as absolute segments.
  function parsePath(d) {
    const toks = d.match(/[a-zA-Z]|[-+]?(?:\d*\.\d+|\d+\.?)(?:[eE][-+]?\d+)?/g) || [];
    const segs = [];
    let i = 0, cmd = '', x = 0, y = 0, sx = 0, sy = 0, lc = null; // lc: last control
    const num = () => parseFloat(toks[i++]);
    while (i < toks.length) {
      if (/[a-zA-Z]/.test(toks[i])) cmd = toks[i++];
      const rel = cmd === cmd.toLowerCase();
      const C = cmd.toUpperCase();
      const ox = rel ? x : 0, oy = rel ? y : 0;
      if (C === 'Z') { segs.push({ c: 'Z' }); x = sx; y = sy; lc = null; continue; }
      if (C === 'M') {
        x = ox + num(); y = oy + num(); sx = x; sy = y;
        segs.push({ c: 'M', x, y }); lc = null;
        cmd = rel ? 'l' : 'L';
      } else if (C === 'L') { x = ox + num(); y = oy + num(); segs.push({ c: 'L', x, y }); lc = null; }
      else if (C === 'H') { x = ox + num(); segs.push({ c: 'L', x, y }); lc = null; }
      else if (C === 'V') { y = oy + num(); segs.push({ c: 'L', x, y }); lc = null; }
      else if (C === 'C') {
        const x1 = ox + num(), y1 = oy + num(), x2 = ox + num(), y2 = oy + num();
        x = ox + num(); y = oy + num();
        segs.push({ c: 'C', x1, y1, x2, y2, x, y }); lc = { t: 'C', x: x2, y: y2 };
      } else if (C === 'S') {
        const x1 = lc && lc.t === 'C' ? 2 * x - lc.x : x, y1 = lc && lc.t === 'C' ? 2 * y - lc.y : y;
        const x2 = ox + num(), y2 = oy + num();
        x = ox + num(); y = oy + num();
        segs.push({ c: 'C', x1, y1, x2, y2, x, y }); lc = { t: 'C', x: x2, y: y2 };
      } else if (C === 'Q') {
        const x1 = ox + num(), y1 = oy + num();
        x = ox + num(); y = oy + num();
        segs.push({ c: 'Q', x1, y1, x, y }); lc = { t: 'Q', x: x1, y: y1 };
      } else if (C === 'T') {
        const x1 = lc && lc.t === 'Q' ? 2 * x - lc.x : x, y1 = lc && lc.t === 'Q' ? 2 * y - lc.y : y;
        x = ox + num(); y = oy + num();
        segs.push({ c: 'Q', x1, y1, x, y }); lc = { t: 'Q', x: x1, y: y1 };
      } else if (C === 'A') {
        const rx = num(), ry = num(), rot = num(), la = num(), sw = num();
        x = ox + num(); y = oy + num();
        segs.push({ c: 'A', rx, ry, rot, la, sw, x, y }); lc = null;
      } else { i++; }
    }
    return segs;
  }

  function serialize(segs) {
    let o = '';
    for (const s of segs) {
      switch (s.c) {
        case 'M': case 'L': o += s.c + fmt(s.x) + ' ' + fmt(s.y); break;
        case 'C': o += 'C' + [s.x1, s.y1, s.x2, s.y2, s.x, s.y].map(fmt).join(' '); break;
        case 'Q': o += 'Q' + [s.x1, s.y1, s.x, s.y].map(fmt).join(' '); break;
        case 'A': o += 'A' + fmt(s.rx) + ' ' + fmt(s.ry) + ' ' + fmt(s.rot) + ' ' + s.la + ' ' + s.sw + ' ' + fmt(s.x) + ' ' + fmt(s.y); break;
        case 'Z': o += 'Z'; break;
      }
    }
    return o;
  }

  /** Uniform scale (optionally mirrored) + translate: p' = (sx·x + tx, sy·y + ty). */
  function xformPath(d, t) {
    const sx = t.sx, sy = t.sy, tx = t.tx || 0, ty = t.ty || 0;
    const flip = sx * sy < 0;
    const X = (v) => sx * v + tx, Y = (v) => sy * v + ty;
    return serialize(parsePath(d).map((s) => {
      switch (s.c) {
        case 'M': case 'L': return { c: s.c, x: X(s.x), y: Y(s.y) };
        case 'C': return { c: 'C', x1: X(s.x1), y1: Y(s.y1), x2: X(s.x2), y2: Y(s.y2), x: X(s.x), y: Y(s.y) };
        case 'Q': return { c: 'Q', x1: X(s.x1), y1: Y(s.y1), x: X(s.x), y: Y(s.y) };
        case 'A': return { c: 'A', rx: Math.abs(sx) * s.rx, ry: Math.abs(sy) * s.ry, rot: flip ? -s.rot : s.rot, la: s.la, sw: flip ? 1 - s.sw : s.sw, x: X(s.x), y: Y(s.y) };
        default: return s;
      }
    }));
  }

  function xformNode(n, t) {
    const m = Math.abs(t.sx);
    if (n.add) return { add: n.add.map((c) => xformNode(c, t)), sub: n.sub.map((c) => xformNode(c, t)) };
    return Object.assign({}, n, { d: xformPath(n.d, t), w: n.w * m });
  }
  function xformLayer(L, t) { return Object.assign({}, L, { g: xformNode(L.g, t) }); }

  // ── Geometry helpers (pure; return path strings) ─────────────────────────
  // Angles are in degrees, 0 = twelve o'clock, increasing clockwise.
  const rad = (a) => (a * Math.PI) / 180;
  const pt = (cx, cy, r, a) => [cx + r * Math.sin(rad(a)), cy - r * Math.cos(rad(a))];
  const P2 = (p) => fmt(p[0]) + ' ' + fmt(p[1]);

  const circle = (cx, cy, r) =>
    `M${fmt(cx - r)} ${fmt(cy)}A${fmt(r)} ${fmt(r)} 0 1 1 ${fmt(cx + r)} ${fmt(cy)}A${fmt(r)} ${fmt(r)} 0 1 1 ${fmt(cx - r)} ${fmt(cy)}Z`;
  const ellipse = (cx, cy, rx, ry) =>
    `M${fmt(cx - rx)} ${fmt(cy)}A${fmt(rx)} ${fmt(ry)} 0 1 1 ${fmt(cx + rx)} ${fmt(cy)}A${fmt(rx)} ${fmt(ry)} 0 1 1 ${fmt(cx - rx)} ${fmt(cy)}Z`;

  /** Rounded rectangle, clockwise. r may be a number or [tl, tr, br, bl]. */
  function rect(x, y, w, h, r) {
    let [a, b, c, d] = Array.isArray(r) ? r : [r || 0, r || 0, r || 0, r || 0];
    const m = Math.min(w, h) / 2;
    a = Math.min(a, m); b = Math.min(b, m); c = Math.min(c, m); d = Math.min(d, m);
    const arc = (rr, ex, ey) => (rr > 0 ? `A${fmt(rr)} ${fmt(rr)} 0 0 1 ${fmt(ex)} ${fmt(ey)}` : `L${fmt(ex)} ${fmt(ey)}`);
    return `M${fmt(x + a)} ${fmt(y)}L${fmt(x + w - b)} ${fmt(y)}` + arc(b, x + w, y + b) +
      `L${fmt(x + w)} ${fmt(y + h - c)}` + arc(c, x + w - c, y + h) +
      `L${fmt(x + d)} ${fmt(y + h)}` + arc(d, x, y + h - d) +
      `L${fmt(x)} ${fmt(y + a)}` + arc(a, x + a, y) + 'Z';
  }
  /** Rect centred on (cx, cy). */
  const crect = (cx, cy, w, h, r) => rect(cx - w / 2, cy - h / 2, w, h, r);

  /** Open arc from a0 to a1 (clockwise when a1 > a0). Optional `move` = false to continue a path. */
  function arc(cx, cy, r, a0, a1, move = true) {
    const span = a1 - a0;
    if (Math.abs(span) >= 359.999) {
      const mid = a0 + span / 2;
      return arc(cx, cy, r, a0, mid, move) + arc(cx, cy, r, mid, a1, false);
    }
    const p0 = pt(cx, cy, r, a0), p1 = pt(cx, cy, r, a1);
    const la = Math.abs(span) > 180 ? 1 : 0, sw = span > 0 ? 1 : 0;
    return (move ? 'M' + P2(p0) : '') + `A${fmt(r)} ${fmt(r)} 0 ${la} ${sw} ${P2(p1)}`;
  }
  function earc(cx, cy, rx, ry, a0, a1, move = true) {
    const p = (a) => [cx + rx * Math.sin(rad(a)), cy - ry * Math.cos(rad(a))];
    const span = a1 - a0;
    const la = Math.abs(span) > 180 ? 1 : 0, sw = span > 0 ? 1 : 0;
    return (move ? 'M' + P2(p(a0)) : '') + `A${fmt(rx)} ${fmt(ry)} 0 ${la} ${sw} ${P2(p(a1))}`;
  }

  const line = (x1, y1, x2, y2) => `M${fmt(x1)} ${fmt(y1)}L${fmt(x2)} ${fmt(y2)}`;
  const pl = (...ps) => 'M' + ps.map(P2).join('L');
  const pg = (...ps) => pl(...ps) + 'Z';

  /** Polygon with corners rounded by quadratic fillets of radius r (number or array per corner). */
  function rpg(ps, r, closed = true) {
    const n = ps.length;
    const rr = (i) => (Array.isArray(r) ? r[i] : r);
    const sub = (a, b) => [a[0] - b[0], a[1] - b[1]];
    const len = (v) => Math.hypot(v[0], v[1]);
    const corner = (i) => {
      const p = ps[i], a = ps[(i - 1 + n) % n], b = ps[(i + 1) % n];
      const va = sub(a, p), vb = sub(b, p);
      const la = len(va), lb = len(vb);
      const t = Math.min(rr(i), la / 2, lb / 2);
      return {
        a: [p[0] + (va[0] / la) * t, p[1] + (va[1] / la) * t],
        p,
        b: [p[0] + (vb[0] / lb) * t, p[1] + (vb[1] / lb) * t],
      };
    };
    if (!closed) {
      let o = 'M' + P2(ps[0]);
      for (let i = 1; i < n - 1; i++) { const c = corner(i); o += 'L' + P2(c.a) + 'Q' + P2(c.p) + ' ' + P2(c.b); }
      return o + 'L' + P2(ps[n - 1]);
    }
    const cs = ps.map((_, i) => corner(i));
    let o = 'M' + P2(cs[0].b);
    for (let i = 1; i <= n; i++) { const c = cs[i % n]; o += 'L' + P2(c.a) + 'Q' + P2(c.p) + ' ' + P2(c.b); }
    return o + 'Z';
  }

  /** Regular polygon / star point lists. */
  const ngon = (cx, cy, r, n, rot = 0) => Array.from({ length: n }, (_, i) => pt(cx, cy, r, rot + (360 / n) * i));
  const star = (cx, cy, ro, ri, n = 5, rot = 0) =>
    Array.from({ length: n * 2 }, (_, i) => pt(cx, cy, i % 2 ? ri : ro, rot + (180 / n) * i));

  /** Four-point sparkle with concave sides; a/b set how pinched the waist is. */
  function sparkle(cx, cy, r, a = 0.07, b = 0.38) {
    const A = r * a, B = r * b, f = fmt;
    return `M${f(cx)} ${f(cy - r)}` +
      `C${f(cx + A)} ${f(cy - B)} ${f(cx + B)} ${f(cy - A)} ${f(cx + r)} ${f(cy)}` +
      `C${f(cx + B)} ${f(cy + A)} ${f(cx + A)} ${f(cy + B)} ${f(cx)} ${f(cy + r)}` +
      `C${f(cx - A)} ${f(cy + B)} ${f(cx - B)} ${f(cy + A)} ${f(cx - r)} ${f(cy)}` +
      `C${f(cx - B)} ${f(cy - A)} ${f(cx - A)} ${f(cy - B)} ${f(cx)} ${f(cy - r)}Z`;
  }

  /**
   * The checkmark. Nearly square: the short leg starts 55% of the way down,
   * the vertex sits 36% of the way across, and the long leg rises steeply to
   * the top-right corner. Every check in the set (badges, seals, enclosures)
   * is drawn from this one definition so they all read as the same mark.
   */
  function check(cx, cy, size) {
    const w = size, h = size * 0.98, x0 = cx - w / 2, y0 = cy - h / 2;
    return pl([x0, y0 + 0.555 * h], [x0 + 0.36 * w, y0 + h], [x0 + w, y0]);
  }

  /** Dot radius that reads as the same weight as a stroke of width w. */
  const dotR = (w) => 0.25 + 0.62 * w;

  /** Rotate a path by `deg` (clockwise) about (cx, cy). */
  function rotate(d, deg, cx = 12, cy = 12) {
    const c = Math.cos(rad(deg)), sn = Math.sin(rad(deg));
    const R = (x, y) => [cx + (x - cx) * c - (y - cy) * sn, cy + (x - cx) * sn + (y - cy) * c];
    return serialize(parsePath(d).map((s) => {
      if (s.c === 'M' || s.c === 'L') { const [x, y] = R(s.x, s.y); return { c: s.c, x, y }; }
      if (s.c === 'C') { const a = R(s.x1, s.y1), b = R(s.x2, s.y2), e = R(s.x, s.y); return { c: 'C', x1: a[0], y1: a[1], x2: b[0], y2: b[1], x: e[0], y: e[1] }; }
      if (s.c === 'Q') { const a = R(s.x1, s.y1), e = R(s.x, s.y); return { c: 'Q', x1: a[0], y1: a[1], x: e[0], y: e[1] }; }
      if (s.c === 'A') { const e = R(s.x, s.y); return Object.assign({}, s, { rot: s.rot + deg, x: e[0], y: e[1] }); }
      return s;
    }));
  }
  /** Scale about (12, 12) then shift. */
  const tr = (d, s = 1, dx = 0, dy = 0) => xformPath(d, { sx: s, sy: s, tx: 12 - 12 * s + dx, ty: 12 - 12 * s + dy });
  /** Mirror left↔right (or top↔bottom with v = true). */
  const mirror = (d, v) => (v ? xformPath(d, { sx: 1, sy: -1, tx: 0, ty: 24 }) : xformPath(d, { sx: -1, sy: 1, tx: 24, ty: 0 }));

  const G = { check, rotate, tr, mirror, pt, circle, ellipse, rect, crect, arc, earc, line, pl, pg, rpg, ngon, star, sparkle, dotR, fmt, P2, xformPath, parsePath, serialize };

  // ── IR constructors ──────────────────────────────────────────────────────
  const isLayer = (x) => x && x.g !== undefined && x.lv !== undefined;
  const isGroup = (x) => x && x.add !== undefined;

  function makeK(w, fill) {
    const gap = gapFor(w);
    const fw = 2 * FILL_GROW * w;
    const k = {
      w, fill, gap,
      s: (d, ww) => ({ k: 's', d, w: ww == null ? w : ww }),
      /** Stroke with flat (butt) ends, for cut-off ends like the link's. */
      sb: (d, ww) => ({ k: 's', d, w: ww == null ? w : ww, cap: 'butt' }),
      f: (d, rule) => ({ k: 'f', d, w: 0, rule }),
      /** Filled silhouette. In a .fill variant it grows by FILL_GROW, in an outline by the full half-stroke. */
      sf: (d, ww) => ({ k: 'sf', d, w: ww == null ? (fill ? fw : w) : ww }),
      fw,
      /** Outline in the regular variant, solid (same silhouette) in .fill. */
      o: (d) => (fill ? { k: 'sf', d, w: fw } : { k: 's', d, w }),
      dot: (x, y, r) => ({ k: 'f', d: circle(x, y, r), w: 0 }),
      /** A knockout version of a shape: same geometry grown by the gap. */
      cut: (sh, extra) => {
        const e = extra == null ? gap : extra;
        if (typeof sh === 'string') sh = { k: 'f', d: sh, w: 0 };
        if (sh.add) return { add: sh.add.map((c) => k.cut(c, e)), sub: [] };
        if (sh.k === 'f') return { k: 'sf', d: sh.d, w: 2 * e, rule: sh.rule };
        return { k: sh.k, d: sh.d, w: sh.w + 2 * e };
      },
      grp: (add, sub) => ({ add: [].concat(add || []), sub: [].concat(sub || []) }),
      /**
       * One continuous contour around several overlapping regions (outline),
       * or their solid union (fill). Outline = grown union − shrunk union, where
       * each region's inner edge band is only removed outside the other regions,
       * so seams where regions overlap disappear.
       */
      u: (regions) => {
        regions = [].concat(regions);
        if (fill) return { add: regions.map((d) => ({ k: 'sf', d, w: fw })), sub: [] };
        const inner = {
          add: regions.map((d) => ({ k: 'f', d, w: 0 })),
          sub: regions.map((d, i) => ({ add: [{ k: 's', d, w }], sub: regions.filter((_, j) => j !== i).map((e) => ({ k: 'f', d: e, w: 0 })) })),
        };
        return { add: regions.map((d) => ({ k: 'sf', d, w })), sub: [inner] };
      },
      L: (lv, add, sub, opt) => Object.assign({ lv, g: { add: [].concat(add || []), sub: [].concat(sub || []) } }, opt || {}),
      /**
       * A body with interior detail. Outline: body + detail (detail on its own
       * level). Fill: a solid body with the detail knocked out of it.
       */
      solid: (body, inner, opt) => {
        opt = opt || {};
        body = [].concat(body); inner = [].concat(inner || []);
        const bsub = [].concat(opt.sub || []);
        if (!inner.length) return [k.L(opt.lv || 0, body, bsub, { mc: opt.mc })];
        if (fill && !opt.layered) {
          // Detail becomes a clean cut-out of the solid body.
          return [k.L(opt.lv || 0, body, bsub.concat(inner), { mc: opt.mc })];
        }
        if (!fill) {
          return [
            k.L(opt.lv || 0, body, bsub, { mc: opt.mc }),
            k.L(opt.innerLv == null ? 1 : opt.innerLv, inner, [], { mc: opt.innerMc || opt.mc }),
          ];
        }
        return [
          k.L(opt.fillLv == null ? 1 : opt.fillLv, body, bsub, { mc: opt.mc }),
          k.L(0, inner, [], { knock: true, mc: opt.knockMc || (opt.mc ? C.white : undefined) }),
        ];
      },
    };
    return k;
  }

  /** Normalise whatever a glyph function returned into a list of layers. */
  function normalize(out) {
    const flat = [].concat(out).flat(Infinity).filter(Boolean);
    const layers = [];
    let loose = null;
    for (const x of flat) {
      if (isLayer(x)) { loose = null; layers.push(x); }
      else {
        if (!loose) { loose = { lv: 0, g: { add: [], sub: [] } }; layers.push(loose); }
        loose.g.add.push(x);
      }
    }
    return layers;
  }

  /** Monochrome composite of a layer list as a single group. */
  function flatten(layers) {
    let g = { add: [], sub: [] };
    for (const L of layers) {
      if (L.knock) g = { add: [g], sub: [L.g] };
      else g.add.push(L.g);
    }
    return g;
  }

  // ── Registry ─────────────────────────────────────────────────────────────
  const REG = new Map(); // name → { name, cat, tags, eval(w) → layers, kind, base }
  const ORDER = [];
  const CATS = [];

  function reg(name, entry) {
    if (REG.has(name)) throw new Error('duplicate glyph ' + name);
    entry.name = name;
    REG.set(name, entry);
    ORDER.push(name);
  }

  const ENC = { R: 9.6, SQ: 18.6, SQR: 4.7, s: 0.58 };

  /** Evaluate a base glyph shrunk into an enclosure, strokes kept at ~w. */
  function shrunk(baseFn, w, fill, meta) {
    const s = meta.es || ENC.s;
    const inner = normalize(baseFn(makeK((w * 0.92) / s, fill)));
    const dx = (meta.ed && meta.ed[0]) || 0, dy = (meta.ed && meta.ed[1]) || 0;
    const t = { sx: s, sy: s, tx: 12 - 12 * s + dx, ty: 12 - 12 * s + dy };
    return inner.map((L) => xformLayer(L, t));
  }

  const BADGE_SYMS = {
    plus: (cx, cy, r, sw) => [line(cx - r * 0.5, cy, cx + r * 0.5, cy), line(cx, cy - r * 0.5, cx, cy + r * 0.5)],
    minus: (cx, cy, r) => [line(cx - r * 0.5, cy, cx + r * 0.5, cy)],
    xmark: (cx, cy, r) => [line(cx - r * 0.37, cy - r * 0.37, cx + r * 0.37, cy + r * 0.37), line(cx + r * 0.37, cy - r * 0.37, cx - r * 0.37, cy + r * 0.37)],
    checkmark: (cx, cy, r) => [check(cx, cy + r * 0.03, r * 0.9)],
    exclamationmark: (cx, cy, r, sw) => [line(cx, cy - r * 0.5, cx, cy + r * 0.1), { dot: [cx, cy + r * 0.5, sw * 0.62] }],
    clock: (cx, cy, r) => [pl([cx, cy - r * 0.5], [cx, cy], [cx + r * 0.36, cy + r * 0.2])],
    arrow: (cx, cy, r) => [line(cx, cy + r * 0.5, cx, cy - r * 0.48), pl([cx - r * 0.4, cy - r * 0.1], [cx, cy - r * 0.5], [cx + r * 0.4, cy - r * 0.1])],
    questionmark: (cx, cy, r, sw) => [`M${fmt(cx - r * 0.34)} ${fmt(cy - r * 0.22)}A${fmt(r * 0.36)} ${fmt(r * 0.34)} 0 1 1 ${fmt(cx + r * 0.06)} ${fmt(cy + r * 0.1)}L${fmt(cx)} ${fmt(cy + r * 0.16)}`, { dot: [cx, cy + r * 0.52, sw * 0.6] }],
  };
  const BADGE_COLORS = { plus: C.green, minus: C.red, xmark: C.red, checkmark: C.green, exclamationmark: C.orange, clock: C.orange, arrow: C.blue, questionmark: C.blue };

  function badgeLayers(kind, w, at) {
    const cx = at[0], cy = at[1];
    const r = at[2] || 4.85 + w * 0.22;
    const sw = Math.min(w * 0.9, r * 0.36);
    const k = makeK(sw, false);
    const sym = BADGE_SYMS[kind](cx, cy, r, sw).map((x) => (typeof x === 'string' ? k.s(x) : k.dot(x.dot[0], x.dot[1], x.dot[2])));
    return {
      cut: { k: 'f', d: circle(cx, cy, r + gapFor(w)), w: 0 },
      layers: [
        { lv: 0, g: { add: [{ k: 'f', d: circle(cx, cy, r), w: 0 }], sub: [] }, mc: BADGE_COLORS[kind] },
        { lv: 0, knock: true, hole: true, g: { add: sym, sub: [] }, mc: C.white },
      ],
    };
  }

  /** Cut every layer of `layers` by `cutter` (a shape). */
  const cutAll = (layers, cutter) => layers.map((L) => Object.assign({}, L, { g: { add: [L.g], sub: [cutter] } }));

  /**
   * Register a glyph and every variant its metadata asks for.
   *
   * meta: {
   *   cat, tags,
   *   f: true            → also `name.fill` (fn sees k.fill)
   *   enc: 'cs' | 'c' | 's' | true   → .circle(.fill) / .square(.fill)
   *   es, ed             → enclosure scale and [dx, dy] optical nudge
   *   encFill: true      → use the fill variant inside enclosures
   *   ec                 → multicolor colour of filled enclosures
   *   slash: true | [x1, y1, x2, y2]
   *   badge: ['plus', …] → name.badge.plus …; 'dot' → name.badge
   *   badgeAt: [cx, cy, r?], dotAt: [cx, cy]
   *   mc                 → default multicolor for primary layers
   * }
   */
  function def(name, meta, fn) {
    meta = meta || {};
    const cat = meta.cat || 'misc';
    if (!CATS.includes(cat)) CATS.push(cat);
    const tags = meta.tags || '';
    const base = (fill) => (w) => applyMc(normalize(fn(makeK(w, fill))), meta.mc);
    const add = (n, ev, extra) => reg(n, Object.assign({ cat, tags, eval: ev, base: name }, extra || {}));

    add(name, base(false));
    if (meta.f) add(name + '.fill', base(true), { fill: true });

    const enc = meta.enc === true ? 'cs' : meta.enc || '';
    const innerFill = !!meta.encFill;
    const ring = (w) => [{ lv: 1, g: { add: [{ k: 's', d: circle(12, 12, ENC.R), w }], sub: [] } }];
    const sq = (w) => crect(12, 12, ENC.SQ, ENC.SQ, ENC.SQR);
    const mkFillEnc = (shape) => (w) => [
      { lv: 1, g: { add: [shape(w)], sub: [] }, mc: meta.ec },
      { lv: 0, knock: true, g: flatten(shrunk(fn, w, innerFill || !!meta.f && meta.encFillInner, meta)), mc: meta.ec ? C.white : undefined },
    ];
    if (enc.includes('c')) {
      add(name + '.circle', (w) => ring(w).concat(shrunk(fn, w, innerFill, meta)), { enc: 'circle' });
      add(name + '.circle.fill', mkFillEnc((w) => ({ k: 'f', d: circle(12, 12, ENC.R + w / 2), w: 0 })), { enc: 'circle', fill: true });
    }
    if (enc.includes('s')) {
      add(name + '.square', (w) => [{ lv: 1, g: { add: [{ k: 's', d: sq(w), w }], sub: [] } }].concat(shrunk(fn, w, innerFill, meta)), { enc: 'square' });
      add(name + '.square.fill', mkFillEnc((w) => ({ k: 'sf', d: sq(w), w })), { enc: 'square', fill: true });
    }

    if (meta.slash) {
      const sl = Array.isArray(meta.slash) ? meta.slash : [3.6, 3.4, 20.4, 20.6];
      const mk = (fill) => (w) => {
        const d = line(sl[0], sl[1], sl[2], sl[3]);
        const layers = cutAll(base(fill)(w), { k: 's', d, w: w + 2 * gapFor(w) });
        layers.push({ lv: 0, g: { add: [{ k: 's', d, w }], sub: [] }, mc: meta.slashMc });
        return layers;
      };
      add(name + '.slash', mk(false), { slash: true });
      if (meta.f) add(name + '.slash.fill', mk(true), { slash: true, fill: true });
    }

    for (const b of meta.badge || []) {
      if (b === 'dot') {
        const at = meta.dotAt || [18.4, 5.6];
        const mk = (fill) => (w) => {
          const r = 3.3 + w * 0.3;
          const cutter = { k: 'f', d: circle(at[0], at[1], r + gapFor(w)), w: 0 };
          return cutAll(base(fill)(w), cutter).concat([{ lv: 0, g: { add: [{ k: 'f', d: circle(at[0], at[1], r), w: 0 }], sub: [] }, mc: C.red, badgeInk: true }]);
        };
        add(name + '.badge', mk(false), { badge: 'dot' });
        if (meta.f) add(name + '.badge.fill', mk(true), { badge: 'dot', fill: true });
        continue;
      }
      const at = meta.badgeAt || [18, 18];
      const mk = (fill) => (w) => {
        const B = badgeLayers(b, w, at);
        return cutAll(base(fill)(w), B.cut).concat(B.layers);
      };
      add(name + '.badge.' + b, mk(false), { badge: b });
      if (meta.f) add(name + '.fill.badge.' + b, mk(true), { badge: b, fill: true });
    }
  }

  function applyMc(layers, mc) {
    if (!mc) return layers;
    return layers.map((L) => (L.mc || L.knock ? L : Object.assign({}, L, { mc })));
  }

  /** Register an alternate name for an existing glyph. */
  function alias(name, target) {
    const e = REG.get(target);
    if (!e) throw new Error('alias ' + name + ' → missing ' + target);
    reg(name, Object.assign({}, e, { aliasOf: target }));
  }

  // ── Evaluation ───────────────────────────────────────────────────────────
  const cache = new Map();
  function layers(name, w) {
    const key = name + '@' + w;
    if (cache.has(key)) return cache.get(key);
    const e = REG.get(name);
    if (!e) throw new Error('unknown glyph ' + name);
    const out = e.eval(w);
    if (cache.size > 6000) cache.clear();
    cache.set(key, out);
    return out;
  }

  // ── SVG rendering ────────────────────────────────────────────────────────
  let uid = 0;
  function shapeSVG(sh, paint) {
    const rule = sh.rule ? ` fill-rule="${sh.rule}"` : '';
    if (sh.k === 'f') return `<path d="${sh.d}" fill="${paint}"${rule}/>`;
    const fill = sh.k === 'sf' ? paint : 'none';
    return `<path d="${sh.d}" fill="${fill}"${rule} stroke="${paint}" stroke-width="${fmt(sh.w)}" stroke-linecap="${sh.cap || 'round'}" stroke-linejoin="round"/>`;
  }
  function groupSVG(g, paint, defs) {
    const body = g.add.map((c) => (c.add ? groupSVG(c, paint, defs) : shapeSVG(c, paint))).join('');
    if (!g.sub.length) return body;
    const id = 'agm' + (uid++).toString(36);
    defs.push(`<mask id="${id}" maskUnits="userSpaceOnUse" x="-6" y="-6" width="36" height="36"><rect x="-6" y="-6" width="36" height="36" fill="#fff"/>${g.sub.map((c) => (c.add ? groupSVG(c, '#000', defs) : shapeSVG(c, '#000'))).join('')}</mask>`);
    return `<g mask="url(#${id})">${body}</g>`;
  }

  const OPACITY = [1, 0.5, 0.25];

  /**
   * Render a glyph to an SVG string.
   * opts: { weight: id | number, mode: 'mono'|'hier'|'palette'|'multi',
   *         color, colors: [c0, c1, c2], size, cls, title }
   */
  function svg(name, opts) {
    opts = opts || {};
    const w = typeof opts.weight === 'number' ? opts.weight : WEIGHT[opts.weight || 'regular'];
    const L = layers(name, w);
    const mode = opts.mode || 'mono';
    const tint = opts.color || 'currentColor';
    const pal = opts.colors || [tint, tint, tint];
    const defs = [];
    let body = '';

    if (mode === 'mono' || (mode === 'multi' && !L.some((x) => x.mc))) {
      let acc = '';
      for (const x of L) {
        if (x.knock) {
          const id = 'agm' + (uid++).toString(36);
          defs.push(`<mask id="${id}" maskUnits="userSpaceOnUse" x="-6" y="-6" width="36" height="36"><rect x="-6" y="-6" width="36" height="36" fill="#fff"/>${groupSVG(x.g, '#000', defs)}</mask>`);
          acc = `<g mask="url(#${id})">${acc}</g>`;
        } else acc += groupSVG(x.g, tint, defs);
      }
      body = acc;
    } else if (mode === 'multi') {
      let acc = '';
      for (const x of L) {
        if (x.knock && !x.mc) {
          const id = 'agm' + (uid++).toString(36);
          defs.push(`<mask id="${id}" maskUnits="userSpaceOnUse" x="-6" y="-6" width="36" height="36"><rect x="-6" y="-6" width="36" height="36" fill="#fff"/>${groupSVG(x.g, '#000', defs)}</mask>`);
          acc = `<g mask="url(#${id})">${acc}</g>`;
        } else {
          const op = x.mc ? 1 : OPACITY[x.lv] || 1;
          const g = groupSVG(x.g, x.mc || tint, defs);
          acc += op < 1 ? `<g opacity="${op}">${g}</g>` : g;
        }
      }
      body = acc;
    } else {
      for (const x of L) {
        if (x.knock && x.hole) {
          const id = 'agm' + (uid++).toString(36);
          defs.push(`<mask id="${id}" maskUnits="userSpaceOnUse" x="-6" y="-6" width="36" height="36"><rect x="-6" y="-6" width="36" height="36" fill="#fff"/>${groupSVG(x.g, '#000', defs)}</mask>`);
          body = `<g mask="url(#${id})">${body}</g>`;
          continue;
        }
        const paint = mode === 'palette' ? pal[x.lv] || pal[0] : tint;
        const op = mode === 'hier' ? OPACITY[x.lv] || 1 : 1;
        const g = groupSVG(x.g, paint, defs);
        body += op < 1 ? `<g opacity="${op}">${g}</g>` : g;
      }
    }
    const size = opts.size ? ` width="${opts.size}" height="${opts.size}"` : '';
    const cls = opts.cls ? ` class="${opts.cls}"` : '';
    const title = opts.title ? `<title>${opts.title}</title>` : '';
    return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"${size}${cls} aria-hidden="true">${title}${defs.length ? '<defs>' + defs.join('') + '</defs>' : ''}${body}</svg>`;
  }

  return {
    WEIGHTS, WEIGHT, SCALES, C, ENC, G, gapFor,
    def, alias, layers, svg, flatten, normalize, makeK,
    REG, ORDER, CATS,
    names: () => ORDER.slice(),
    has: (n) => REG.has(n),
    info: (n) => REG.get(n),
  };
});
