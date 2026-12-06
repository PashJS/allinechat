/*
 * ACS encoder: turns Lottie JSON and Telegram .tgs stickers into ACS, re-saves ACS stickers on
 * their own or as a new pack, and builds pack libraries. Runs in browsers and in Node.
 *
 *   const { sticker, warnings } = AcsEncoder.fromLottie(json, { loop: 0 });   // or await fromFile(bytes)
 *   const bytes = await AcsEncoder.encode(sticker);                          // a standalone .acs
 *   const back = await AcsEncoder.decode(bytes, library);                    // ACS -> the same structure
 *   const lib = AcsEncoder.buildLibrary([a, b, c]);                          // a pack: lib.bytes(),
 *   await AcsEncoder.encode(a, { library: lib });                            // and each sticker against it
 *
 * The sticker structure is the format's own tree: groups, shapes, geometries, paint uses and
 * keyframe tracks, with numbers already in fixed point. FORMAT.md specifies the bytes. On the
 * Lottie the owl rig writes, this encoder writes exactly the bytes acs.py writes.
 *
 * Lottie support: shape, null, solid and precomp layers; parenting; layer in and out points and
 * start offsets; groups and their transforms; paths, ellipses, rectangles, stars and polygons;
 * solid and gradient fills and strokes, dashes; trim paths; merge paths in "merge" mode; eased,
 * held and spatially curved keyframes. Anything else (masks, mattes, text, images, expressions,
 * time remapping, 3D, repeaters...) is refused with a clear error, or with { lenient: true } left
 * out with a warning.
 */
(function (root) {
  'use strict';

  const VERSION = 1, FLAG_DEFLATE = 1, FLAG_LIBRARY = 2;
  const POINT = 1, SCALE = 2, ANGLE = 3, OPACITY = 4, WEIGHT = 5, PATH = 6, COLOR = 7, LENGTH = 8, GRADIENT = 9, MOTION = 10;
  const KINDS = { 1: [2, 16], 2: [2, 10], 3: [1, 10], 4: [1, 10], 5: [1, 1000], 6: [1, 1], 7: [3, 1], 8: [1, 16], 9: [0, 255], 10: [2, 16] };
  const COORD = 16, LINEAR = 0, HOLD = 1, CUSTOM = 255;
  const PRESETS = { 2: [0.42, 0, 0.58, 1], 3: [0.18, 0.7, 0.35, 1], 4: [0.65, 0, 0.85, 0.5], 5: [0.3, 0.3, 0.25, 1],
                    6: [0.2, 0.6, 0.4, 1], 7: [0.6, 0, 0.8, 0.4], 8: [0.37, 0, 0.63, 1] };
  const GROUP = 1, SHAPE = 2;
  const G_PATH = 0, G_ELLIPSE = 1, G_BLEND = 2, G_KEYED = 3, G_TRANSFORM = 4, G_TRIM = 5;
  const U_STROKE = 1, U_OPACITY_TRACK = 2, U_EVENODD = 4, U_COLOR_TRACK = 8, U_WIDTH_TRACK = 16, U_GRADIENT = 32, U_DASHES = 64;
  // transform parts: bit, name, kind, rest value
  const CLIP = 0;                                // a group's clip rectangle: x, y, width, height, never animated
  const PARTS = [[1, 'a', POINT, [0, 0]], [2, 'p', POINT, [0, 0]], [4, 's', SCALE, [100, 100]], [8, 'r', ANGLE, [0]], [16, 'o', OPACITY, [100]],
                 [32, 'c', CLIP, null]];
  const TRIM_PARTS = [[1, 's', OPACITY, [0]], [2, 'e', OPACITY, [100]], [4, 'o', ANGLE, [0]]];
  const KAPPA = 0.5519;                          // lottie's handle length for quarter circles

  // --- bytes ---------------------------------------------------------------------------
  class Out {
    constructor() { this.b = new Uint8Array(256); this.n = 0; }
    grow(k) {
      if (this.n + k <= this.b.length) return;
      const b = new Uint8Array(Math.max(this.b.length * 2, this.n + k));
      b.set(this.b.subarray(0, this.n)); this.b = b;
    }
    u8(v) {
      if (!(v >= 0 && v < 256 && v === Math.floor(v))) throw new Error('u8 out of range: ' + v);
      this.grow(1); this.b[this.n++] = v;
    }
    uv(v) {
      if (!(v >= 0 && v === Math.floor(v))) throw new Error('uv out of range: ' + v);
      do { const byte = v % 128; v = Math.floor(v / 128); this.u8(byte | (v ? 128 : 0)); } while (v);
    }
    sv(v) { this.uv(v >= 0 ? 2 * v : -2 * v - 1); }
    u16(v) { this.u8(v & 255); this.u8(v >> 8); }
    u32(v) { for (let k = 0; k < 4; k++) this.u8(Math.floor(v / 2 ** (8 * k)) % 256); }
    raw(data) { this.grow(data.length); this.b.set(data, this.n); this.n += data.length; }
    bytes() { return this.b.slice(0, this.n); }
  }

  class In {
    constructor(d, i) { this.d = d; this.i = i || 0; }
    u8() { if (this.i >= this.d.length) throw new Error('unexpected end of data'); return this.d[this.i++]; }
    uv() { let v = 0, m = 1, b; do { b = this.u8(); v += (b & 127) * m; m *= 128; } while (b & 128); return v; }
    sv() { const v = this.uv(); return v % 2 ? -(v + 1) / 2 : v / 2; }
  }

  const isNode = typeof process !== 'undefined' && process.versions && process.versions.node && typeof require === 'function';
  const zlib = isNode ? require('zlib') : null;

  async function pipe(bytes, stream) {
    return new Uint8Array(await new Response(new Blob([bytes]).stream().pipeThrough(stream)).arrayBuffer());
  }
  async function deflate(bytes) {
    if (zlib) return new Uint8Array(zlib.deflateRawSync(bytes, { level: 9, memLevel: 9 }));
    return pipe(bytes, new CompressionStream('deflate-raw'));
  }
  async function inflate(bytes) {
    if (zlib) return new Uint8Array(zlib.inflateRawSync(bytes));
    return pipe(bytes, new DecompressionStream('deflate-raw'));
  }
  async function gunzip(bytes) {
    if (zlib) return new Uint8Array(zlib.gunzipSync(bytes));
    return pipe(bytes, new DecompressionStream('gzip'));
  }
  async function gzip(bytes) {
    if (zlib) return new Uint8Array(zlib.gzipSync(bytes, { level: 9 }));
    return pipe(bytes, new CompressionStream('gzip'));
  }

  function fnv1a(bytes) {
    let h = 0x811c9dc5;
    for (const b of bytes) h = Math.imul(h ^ b, 0x01000193) >>> 0;
    return h;
  }
  const keyOf = bytes => { let s = ''; for (const b of bytes) s += String.fromCharCode(b); return s; };
  const bytesOf = key => Uint8Array.from(key, c => c.charCodeAt(0));

  /** Fixed point, rounding halves to even as Python's round() does, so both encoders agree. */
  function q(v, scale) {
    const x = v * scale, f = Math.floor(x), d = x - f;
    return d > 0.5 ? f + 1 : d < 0.5 ? f : (f % 2 === 0 ? f : f + 1);
  }
  const clamp = (v, lo, hi) => Math.max(lo, Math.min(hi, v));

  // --- problems ------------------------------------------------------------------------
  class AcsConvertError extends Error {
    constructor(errors, warnings) {
      super(errors.join('\n'));
      this.name = 'AcsConvertError'; this.errors = errors; this.warnings = warnings;
    }
  }

  // --- easing ----------------------------------------------------------------------------
  function bez(a, b, s) { return 3 * (1 - s) * (1 - s) * s * a + 3 * (1 - s) * s * s * b + s * s * s; }
  function progress(h, u) {
    if (h[0] === h[1] && h[2] === h[3]) return u;
    let lo = 0, hi = 1;
    for (let n = 0; n < 40; n++) { const m = (lo + hi) / 2; if (bez(h[0], h[2], m) < u) lo = m; else hi = m; }
    return bez(h[1], h[3], (lo + hi) / 2);
  }
  const first = v => (Array.isArray(v) ? v[0] : v);
  const dimOf = (v, j) => (Array.isArray(v) ? (v[j] === undefined ? v[0] : v[j]) : v);

  /** The ease byte (or custom curve) of handles [x1, y1, x2, y2]. */
  function easeId(h) {
    const near = p => h.every((v, j) => Math.abs(v - p[j]) < 1e-6);
    if (near([0, 0, 1, 1])) return LINEAR;
    for (const id in PRESETS) if (near(PRESETS[id])) return +id;
    return { c: [clamp(q(h[0], 255), 0, 255), q(h[1], 200), clamp(q(h[2], 255), 0, 255), q(h[3], 200)] };
  }
  /**
   * The part of an ease curve between times u0 and u1 (0..1), as an ease of its own: the cubic
   * cut out by de Casteljau and scaled back to the unit square. Null when it cannot be one
   * (a part that does not move, or handles that would leave the square).
   */
  function subEase(h, u0, u1) {
    const sAt = u => { let lo = 0, hi = 1; for (let n = 0; n < 50; n++) { const m = (lo + hi) / 2; if (bez(h[0], h[2], m) < u) lo = m; else hi = m; } return (lo + hi) / 2; };
    const P = [[0, 0], [h[0], h[1]], [h[2], h[3]], [1, 1]];
    const lerp = (a, b, t) => [a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t];
    const after = (Q, t) => {
      const ab = lerp(Q[0], Q[1], t), bc = lerp(Q[1], Q[2], t), cd = lerp(Q[2], Q[3], t), abc = lerp(ab, bc, t), bcd = lerp(bc, cd, t);
      return [lerp(abc, bcd, t), bcd, cd, Q[3]];
    };
    const s0 = u0 > 0 ? sAt(u0) : 0, s1 = u1 < 1 ? sAt(u1) : 1;
    let Q = s0 > 0 ? after(P, s0) : P;
    if (s1 < 1) {                                   // the part before s1, in the cut curve's own parameter
      const R = after([Q[3], Q[2], Q[1], Q[0]], 1 - (s1 - s0) / (1 - s0));
      Q = [R[3], R[2], R[1], R[0]];
    }
    const dx = Q[3][0] - Q[0][0], dy = Q[3][1] - Q[0][1];
    if (Math.abs(dx) < 1e-9 || Math.abs(dy) < 1e-6) return null;
    const out = [(Q[1][0] - Q[0][0]) / dx, (Q[1][1] - Q[0][1]) / dy, (Q[2][0] - Q[0][0]) / dx, (Q[2][1] - Q[0][1]) / dy];
    if (out[0] < -1e-6 || out[0] > 1 + 1e-6 || out[2] < -1e-6 || out[2] > 1 + 1e-6) return null;
    if (Math.abs(out[1]) > 160 || Math.abs(out[3]) > 160) return null;
    return [clamp(out[0], 0, 1), out[1], clamp(out[2], 0, 1), out[3]];
  }

  // --- Lottie properties -------------------------------------------------------------------
  const isAnimated = p => !!p && Array.isArray(p.k) && p.k.length > 0 && typeof p.k[0] === 'object' && p.k[0] !== null && 't' in p.k[0];
  const asArray = v => (Array.isArray(v) ? v : [v]);

  /** A property's keyframes, normalized: t, s (array; a shape for paths), h, o, i, to, ti. */
  function keyframes(p, isShape) {
    if (p._keys) return p._keys;
    const ks = p.k, out = [];
    for (let n = 0; n < ks.length; n++) {
      const k = ks[n], prev = ks[n - 1];
      let s = k.s !== undefined ? k.s : prev && prev.e;
      if (s === undefined) continue;
      s = isShape ? (Array.isArray(s) ? s[0] : s) : asArray(s);
      out.push({ t: k.t, s, h: !!k.h, o: k.o, i: k.i, to: k.to, ti: k.ti, e: k.e });
    }
    // the last key may carry no value of its own: it is the previous key's end value
    for (let n = 0; n < out.length - 1; n++) {
      if (out[n].e !== undefined && ks[n + 1] && ks[n + 1].s === undefined) {
        out[n + 1].s = isShape ? (Array.isArray(out[n].e) ? out[n].e[0] : out[n].e) : asArray(out[n].e);
      }
    }
    // like lottie-web, motion whose handles lie on the line between its two positions is a straight move
    const onLine = (a, b, c) => Math.abs(a[0] * b[1] + a[1] * c[0] + b[0] * c[1] - c[0] * b[1] - c[1] * a[0] - b[0] * a[1]) < 0.001;
    for (let n = 0; !isShape && n < out.length - 1; n++) {
      const k = out[n], s = k.s, e = out[n + 1].s, to = k.to, ti = k.ti;
      if (!to || !ti || s.length < 2 || (s[2] || 0) !== 0 || (e[2] || 0) !== 0) continue;
      if (s[0] === e[0] && s[1] === e[1]) continue;
      if (onLine(s, e, [s[0] + to[0], s[1] + to[1]]) && onLine(s, e, [e[0] + ti[0], e[1] + ti[1]])) k.to = k.ti = null;
    }
    Object.defineProperty(p, '_keys', { value: out, enumerable: false });
    return out;
  }

  const hasTangents = k => (k.to && k.to.some(v => Math.abs(v) > 1e-9)) || (k.ti && k.ti.some(v => Math.abs(v) > 1e-9));

  function cubicPoint(p0, p1, p2, p3, s) {
    const u = 1 - s;
    return p0.map((_, j) => u * u * u * p0[j] + 3 * u * u * s * p1[j] + 3 * u * s * s * p2[j] + s * s * s * p3[j]);
  }

  /** A point a fraction of the way along a spatial bezier, by length, as lottie moves along motion paths. */
  function alongCurve(a, b, to, ti, perc) {
    const p1 = a.map((v, j) => v + (to[j] || 0)), p2 = b.map((v, j) => v + (ti[j] || 0));
    const N = 150, pts = [], lens = [0];
    for (let n = 0; n < N; n++) pts.push(cubicPoint(a, p1, p2, b, n / (N - 1)));
    for (let n = 1; n < N; n++) lens.push(lens[n - 1] + Math.hypot(...pts[n].map((v, j) => v - pts[n - 1][j])));
    const d = clamp(perc, 0, 1) * lens[N - 1];
    if (d <= 0) return pts[0];
    for (let n = 1; n < N; n++) {
      if (d <= lens[n]) {
        const u = lens[n] === lens[n - 1] ? 0 : (d - lens[n - 1]) / (lens[n] - lens[n - 1]);
        return pts[n].map((v, j) => pts[n - 1][j] + (v - pts[n - 1][j]) * u);
      }
    }
    return pts[N - 1];
  }

  /** A property's value at time t of its own layer, as lottie-web works it out. */
  function evalProp(p, t) {
    if (!isAnimated(p)) return asArray(p.k);
    const ks = keyframes(p, false), n = ks.length;
    if (t <= ks[0].t) return ks[0].s;
    if (t >= ks[n - 1].t) return ks[n - 1].s;
    let a = 0;
    while (ks[a + 1].t <= t) a++;
    const A = ks[a], B = ks[a + 1];
    if (A.h) return A.s;
    const u = (t - A.t) / (B.t - A.t);
    if (A.to && hasTangents(A)) {
      const perc = progress([first(A.o.x), first(A.o.y), first(A.i.x), first(A.i.y)], u);
      return alongCurve(A.s, B.s, A.to, A.ti || [0, 0, 0], perc);
    }
    return A.s.map((v, j) => {
      const perc = progress([dimOf(A.o.x, j), dimOf(A.o.y, j), dimOf(A.i.x, j), dimOf(A.i.y, j)], u);
      return v + ((B.s[j] === undefined ? v : B.s[j]) - v) * perc;
    });
  }

  /** A path property's shape at time t: the keyed shapes blended as lottie-web does. */
  function evalShape(p, t) {
    if (!isAnimated(p)) return p.k;
    const ks = keyframes(p, true), n = ks.length;
    if (t <= ks[0].t) return ks[0].s;
    if (t >= ks[n - 1].t) return ks[n - 1].s;
    let a = 0;
    while (ks[a + 1].t <= t) a++;
    const A = ks[a], B = ks[a + 1];
    if (A.h) return A.s;
    const perc = progress([first(A.o.x), first(A.o.y), first(A.i.x), first(A.i.y)], (t - A.t) / (B.t - A.t));
    const mix = (P, Q) => P.map((pt, k) => pt.map((v, j) => v + ((Q[k] || pt)[j] - v) * perc));
    return { c: A.s.c, v: mix(A.s.v, B.s.v), i: mix(A.s.i, B.s.i), o: mix(A.s.o, B.s.o) };
  }

  // --- the converter ---------------------------------------------------------------------
  class Converter {
    constructor(lottie, opts) {
      this.lottie = lottie;
      this.opts = opts || {};
      this.errors = new Set();
      this.warnings = new Set();
      this.frames = Math.round(lottie.op - lottie.ip);
      this.assets = {};
      for (const a of lottie.assets || []) this.assets[a.id] = a;
    }

    /** Something ACS cannot draw: an error, or with lenient a warning saying what is left out. */
    unsupported(what, leftOut) {
      if (this.opts.lenient) this.warnings.add(`${what}: ${leftOut}`);
      else this.errors.add(`${what} ${/s$/.test(what) ? 'are' : 'is'} not supported`);
    }
    warn(msg) { this.warnings.add(msg); }

    // ---- time -----------------------------------------------------------------------
    /**
     * Keyframes as sticker keys on whole frames: [{ t, v, e }]. A stretch between two keys that
     * sit on whole frames and that one ease describes becomes a key with that ease; any other
     * stretch (keys between frames, motion along a curve, a different ease per axis, a cut at
     * frame 0) is sampled on every frame it covers, so it is exact on every frame.
     *   value(k): a keyframe's own value; at(f): the value at sticker frame f; ease(k): its ease or null
     */
    timeline(ks, offset, value, at, ease, curved) {
      const keys = [], F = this.frames, whole = x => Math.abs(x - Math.round(x)) < 1e-3;
      const T = x => (whole(x) ? Math.round(x) : Math.ceil(x));
      const push = (t, v, e) => {
        if (keys.length && keys[keys.length - 1].t >= t) keys.pop();   // two keys on one frame: the later one wins
        keys.push({ t, v, e });
      };
      for (let n = 0; n < ks.length; n++) {
        const A = ks[n], B = ks[n + 1], ta = A.t + offset;
        if (!B) { if (T(ta) >= 0 || !keys.length) push(Math.max(0, T(ta)), value(A), null); break; }
        const tb = B.t + offset;
        if (T(tb) <= 0) continue;                                      // wholly before the sticker starts
        if (keys.length && keys[keys.length - 1].t > F) break;          // already past its end
        if (A.h) { push(Math.max(0, T(ta)), value(A), HOLD); continue; }
        const h = ease(A);
        if (h && whole(ta) && whole(tb) && ta > -1e-3) {
          push(Math.round(ta), value(A), easeId(h));
          if (curved && curved(A)) keys[keys.length - 1].tan = curved(A);
          continue;
        }
        if (T(ta) > F) { push(T(ta), value(A), LINEAR); continue; }    // starts after the last frame: its start is enough
        if (!keys.length && ta > 0 && !whole(ta)) push(Math.floor(ta), value(A), LINEAR);   // what shows before it starts
        // between frames: the part of the ease from the first whole frame to the last is itself an ease
        const f0 = Math.max(0, T(ta)), f1 = whole(tb) ? Math.round(tb) : Math.floor(tb);
        const sub = h && f1 > f0 && !(curved && curved(A)) ? subEase(h, (f0 - ta) / (tb - ta), (f1 - ta) / (tb - ta)) : null;
        if (sub) {
          push(f0, at(f0), easeId(sub));
          if (!whole(tb)) push(f1, at(f1), LINEAR);
        } else for (let f = f0; f < tb - 1e-3 && f <= F + 1; f++) push(f, at(f), LINEAR);
      }
      if (keys.length) keys[keys.length - 1].e = null;
      return keys;
    }

    /**
     * A Lottie property as a track or a static value: { static: [ints] } or { track }.
     * conv turns a Lottie value into fixed-point integers.
     */
    prop(p, kind, offset, conv) {
      if (!p) return null;
      if (!isAnimated(p)) return { static: conv(asArray(p.k)) };
      const ks = keyframes(p, false), compat = this.opts.compat;
      if (ks.length === 1 && !compat) return { static: conv(ks[0].s) };
      // motion along curves keeps its handles: a motion track (kind 10) moves along them by length, as lottie does
      const curved = kind === POINT && ks.some(hasTangents) ? A => (hasTangents(A) ? conv(A.to).concat(conv(A.ti || [0, 0])) : null) : null;
      const ease = A => {
        if (curved && hasTangents(A)) return [first(A.o.x), first(A.o.y), first(A.i.x), first(A.i.y)];
        const dims = Math.min(A.s.length, KINDS[kind][0] || A.s.length);
        const h = j => [dimOf(A.o.x, j), dimOf(A.o.y, j), dimOf(A.i.x, j), dimOf(A.i.y, j)];
        for (let j = 1; j < dims; j++) if (h(j).some((v, m) => Math.abs(v - h(0)[m]) > 1e-6)) return null;
        return h(0);
      };
      const keys = this.timeline(ks, offset, A => conv(A.s), f => conv(evalProp(p, f - offset)), ease, curved);
      if (keys.some(k => k.tan)) {
        for (const k of keys) if (!k.tan) k.tan = [0, 0, 0, 0];
        return { track: { kind: MOTION, keys } };
      }
      if (!compat && (keys.length === 1 || keys.every(k => k.v.every((v, j) => v === keys[0].v[j])))) return { static: keys[0].v };
      return { track: { kind, keys } };
    }

    // ---- transforms ---------------------------------------------------------------------
    /** A Lottie transform (layer ks or group tr) as transform parts; opacity optional. */
    transform(ks, offset, withOpacity, where) {
      if (ks.sk && (isAnimated(ks.sk) || first(ks.sk.k) !== 0)) this.unsupported('Skew', 'drawn without skew');
      for (const k of ['rx', 'ry']) if (ks[k] && (isAnimated(ks[k]) || first(ks[k].k) !== 0)) this.unsupported('3D rotation', 'drawn flat');
      const tr = {};
      const put = (name, kind, v, rest) => {
        if (!v) return;
        if (v.track || v.static.some((x, j) => x !== q(rest[j], KINDS[kind][1]))) tr[name] = v;
      };
      const pt = sc => v => [q(v[0] || 0, sc), q(v[1] || 0, sc)];
      put('a', POINT, this.prop(ks.a, POINT, offset, pt(COORD)), [0, 0]);
      if (ks.p && ks.p.s) {                                            // position split into x and y
        tr.split = { x: this.prop(ks.p.x, POINT, offset, v => [q(v[0], COORD), 0]), y: this.prop(ks.p.y, POINT, offset, v => [0, q(v[0], COORD)]) };
      } else put('p', POINT, this.prop(ks.p, POINT, offset, pt(COORD)), [0, 0]);
      put('s', SCALE, this.prop(ks.s, SCALE, offset, pt(10)), [100, 100]);
      put('r', ANGLE, this.prop(ks.r || ks.rz, ANGLE, offset, v => [q(v[0], 10)]), [0]);
      if (withOpacity) put('o', OPACITY, this.prop(ks.o, OPACITY, offset, v => [q(v[0], 10)]), [100]);
      return tr;
    }

    /** A group node for a transform; a split position becomes an outer group moving along x. */
    groupNode(tr, children) {
      if (!tr.split) return { t: 'group', tr, children };
      const inner = Object.assign({}, tr);
      delete inner.split;
      const x = tr.split.x, y = tr.split.y, part = v => (v.track || v.static.some(z => z) ? v : null);
      if (part(y)) inner.p = y;
      const node = { t: 'group', tr: inner, children };
      return part(x) ? { t: 'group', tr: { p: x }, children: [node] } : node;
    }

    // ---- geometry -----------------------------------------------------------------------
    /** One Lottie shape item (sh, el, rc, sr) as an ACS geometry. */
    geometry(it, offset) {
      if (it.ty === 'el' && !isAnimated(it.p) && !isAnimated(it.s) && it.d !== 3) {
        const [cx, cy] = it.p.k, [w, h] = it.s.k;
        return { g: 'ellipse', v: [q(cx, COORD), q(cy, COORD), q(w, COORD), q(h, COORD)] };
      }
      const shapeEase = A => [first(A.o.x), first(A.o.y), first(A.i.x), first(A.i.y)];
      if (it.ty === 'sh') {
        if (!isAnimated(it.ks)) return this.pathGeom([{ t: 0, shape: it.ks.k, e: null }]);
        const keys = this.timeline(keyframes(it.ks, true), offset, A => A.s, f => evalShape(it.ks, f - offset), shapeEase);
        return this.pathGeom(keys.map(k => ({ t: k.t, shape: k.v, e: k.e })));
      }
      // ellipses, rectangles and stars: their outline as keyed paths
      const props = it.ty === 'el' ? [it.p, it.s] : it.ty === 'rc' ? [it.p, it.s, it.r] : [it.p, it.or, it.ir, it.os, it.is, it.r, it.pt];
      const outline = t => (it.ty === 'el' ? ellipsePath(it, t) : it.ty === 'rc' ? rectPath(it, t) : starPath(it, t));
      const animated = props.filter(isAnimated);
      if (!animated.length) return this.pathGeom([{ t: 0, shape: outline(0), e: null }]);
      // one animated property, or several keyed alike: the outline is keyed at the same keys
      // (el and rc outlines are linear in their properties); otherwise sample every frame
      const ks = keyframes(animated[0], false);
      const uniform = k => ['o', 'i'].every(h => ['x', 'y'].every(c => asArray(k[h][c]).every(v => Math.abs(v - first(k[h][c])) < 1e-6)));
      const sig = k => (k.h ? 'h' : [first(k.o.x), first(k.o.y), first(k.i.x), first(k.i.y)].map(v => (+v).toFixed(6)).join());
      const alike = it.ty !== 'sr' && !animated.some(isSpatial) && animated.every(p => {
        const k2 = keyframes(p, false);
        return k2.length === ks.length && k2.every((k, n) => Math.abs(k.t - ks[n].t) < 1e-9 &&
          (n === k2.length - 1 || (!!k.h === !!ks[n].h && (k.h || (uniform(k) && sig(k) === sig(ks[n]))))));
      });
      if (alike) {
        const keys = this.timeline(ks, offset, A => outline(A.t), f => outline(f - offset), shapeEase);
        return this.pathGeom(keys.map(k => ({ t: k.t, shape: k.v, e: k.e })));
      }
      let lo = Infinity, hi = -Infinity;
      for (const p of animated) for (const k of keyframes(p, false)) { lo = Math.min(lo, Math.floor(k.t + offset)); hi = Math.max(hi, Math.ceil(k.t + offset)); }
      lo = clamp(lo, 0, this.frames); hi = clamp(hi, 0, this.frames);
      const keys = [];
      for (let f = lo; f <= hi; f++) keys.push({ t: f, shape: outline(f - offset), e: f < hi ? LINEAR : null });
      return this.pathGeom(keys);
    }

    /**
     * Keyed shapes as a geometry, as acs.py does: one static path; two shapes and a blend weight
     * when every key lies on the line between the first shape and the farthest; else keyed paths.
     */
    pathGeom(keys) {
      const A = keys[0].shape, fa = flat(A), origin = A.v.length ? [q(A.v[0][0], COORD), q(A.v[0][1], COORD)] : [0, 0];
      if (keys.length === 1) return { g: 'path', path: pathKey(A, origin), dx: origin[0], dy: origin[1] };
      let far = A, best = -1;
      for (const k of keys) {
        const f = flat(k.shape), d = f.length === fa.length ? f.reduce((s, x, j) => s + (x - fa[j]) ** 2, 0) : Infinity;
        if (d > best) { best = d; far = k.shape; }
      }
      const fb = flat(far), same = keys.every(k => k.shape.v.length === A.v.length && !!k.shape.c === !!A.c);
      if (same && best === 0) return { g: 'path', path: pathKey(A, origin), dx: origin[0], dy: origin[1] };
      if (same) {
        const d = fb.map((y, j) => y - fa[j]), dd = d.reduce((s, x) => s + x * x, 0), weights = [];
        let blend = true;
        for (const k of keys) {
          const fs = flat(k.shape), w = fs.reduce((s, x, j) => s + (x - fa[j]) * d[j], 0) / dd;
          if (fs.some((x, j) => Math.abs(x - (fa[j] + w * d[j])) > 0.02)) { blend = false; break; }
          weights.push(w);
        }
        if (blend) {
          return { g: 'blend', a: pathKey(A, origin), b: pathKey(far, origin), dx: origin[0], dy: origin[1],
                   track: { kind: WEIGHT, keys: keys.map((k, n) => ({ t: k.t, v: [q(weights[n], 1000)], e: k.e })) } };
        }
      }
      // keyed paths blend point by point between keys, so keys whose point counts differ are held
      const out = keys.map((k, n) => {
        const next = keys[n + 1];
        const e = next && k.e !== HOLD && (next.shape.v.length !== k.shape.v.length) ? HOLD : k.e;
        return { t: k.t, v: [pathKey(k.shape, origin)], e };
      });
      return { g: 'keyed', track: { kind: PATH, keys: out }, dx: origin[0], dy: origin[1] };
    }

    /** A trim paths item as trim parts, or null when it trims nothing. */
    trim(it, offset) {
      const parts = {};
      for (const [, name, kind, rest] of TRIM_PARTS) {
        const v = this.prop(it[name], kind, offset, x => [q(x[0], 10)]);
        if (v && (v.track || v.static[0] !== q(rest[0], 10))) parts[name] = v;
      }
      if (!Object.keys(parts).length) return null;
      return { mode: it.m === 2 ? 2 : 1, parts };
    }

    // ---- paints -------------------------------------------------------------------------
    /** A fill, stroke or gradient item as an ACS paint use. */
    paintUse(it, offset) {
      const stroke = it.ty === 'st' || it.ty === 'gs';
      const use = { stroke, evenodd: it.r === 2, opacity: this.prop(it.o, OPACITY, offset, v => [q(v[0], 10)]) || { static: [1000] } };
      if (use.opacity.static) use.opacity.static = [Math.max(0, use.opacity.static[0])];
      if (it.ty === 'fl' || it.ty === 'st') {
        const c = this.prop(it.c, COLOR, offset, rgb);
        use.paint = c.track ? { color: c.track } : { table: solidKey(c.static) };
      } else use.paint = this.gradient(it, offset);
      if (stroke) {
        const w = this.prop(it.w, LENGTH, offset, v => [Math.max(0, q(v[0], COORD))]);
        use.width = w;
        use.cap = { 1: 0, 2: 1, 3: 2 }[it.lc || 2] || 0;
        use.join = { 1: 0, 2: 1, 3: 2 }[it.lj || 2] || 0;
        const ml = typeof it.ml === 'number' ? it.ml : it.ml2 ? first(isAnimated(it.ml2) ? keyframes(it.ml2, false)[0].s : it.ml2.k) : 4;
        if (use.join === 0) use.miter = Math.max(0, q(ml, 10));
        if (it.d && it.d.length) use.dashes = this.dashes(it.d);
      }
      return use;
    }

    dashes(d) {
      const lengths = [];
      let offset = 0;
      for (const x of d) {
        if (isAnimated(x.v)) this.unsupported('Animated dashes', 'drawn with their first value');
        const v = first(isAnimated(x.v) ? keyframes(x.v, false)[0].s : x.v.k);
        if (x.n === 'o') offset = v; else lengths.push(Math.max(0, q(v, COORD)));
      }
      if (!lengths.length || lengths.every(v => v === 0)) return null;
      if (lengths.length % 2) lengths.push(...lengths);               // as canvas does with odd counts
      return { lengths, offset: q(offset, COORD) };
    }

    gradient(it, offset) {
      if (it.h && (isAnimated(it.h) || first(it.h.k))) this.warn('A radial gradient highlight is drawn as a plain radial gradient');
      const type = it.t === 2 ? 2 : 1, n = it.g.p;
      const pt = v => [q(v[0], COORD), q(v[1], COORD)];
      const s = this.prop(it.s, POINT, offset, pt), e = this.prop(it.e, POINT, offset, pt);
      const stops = this.prop(it.g.k, GRADIENT, offset, v => v.map(x => clamp(q(x, 255), 0, 255)));
      if (stops.track && new Set(stops.track.keys.map(k => k.v.length)).size > 1) {
        this.unsupported('Gradients that change their number of stops', 'drawn with the first key\'s stops');
        stops.static = stops.track.keys[0].v; delete stops.track;
      }
      const flatStops = stops.static || stops.track.keys[0].v;
      if (flatStops.length < 4 * n) throw new Error('a gradient has fewer colour stops than it says');
      if (!s.track && !e.track && !stops.track) return { table: gradientKey(type, s.static, e.static, n, stops.static) };
      if (stops.track) stops.track.dims = flatStops.length;
      return { grad: { type, n, s, e, stops } };
    }

    // ---- groups ---------------------------------------------------------------------------
    /**
     * The geometries of items[0..end), including those inside subgroups (moved by the subgroup's
     * transform), with every trim that follows them applied. This is what a paint at `end` draws.
     */
    geomsOf(items, end, outerTrims, offset) {
      const out = [];
      for (let n = 0; n < end; n++) {
        const it = items[n];
        if (it.hd) continue;
        const trims = this.trimsAfter(items, n, offset).concat(outerTrims);
        if (it.ty === 'gr') {
          const sub = this.geomsOf(it.it, it.it.length, trims, offset);
          if (!sub.length) continue;
          const tr = this.transform(groupTransform(it), offset, false);
          if (tr.split) throw new Error('unexpected split position in a group');
          if (Object.keys(tr).length) out.push({ g: 'transform', tr, geoms: sub });
          else out.push(...sub);
        } else if (['sh', 'el', 'rc', 'sr'].includes(it.ty)) {
          let g = this.geometry(it, offset);
          for (const t of trims) g = { g: 'trim', trim: t, geoms: [g] };
          out.push(g);
        }
      }
      return out;
    }

    trimsAfter(items, n, offset) {
      const out = [];
      for (let m = n + 1; m < items.length; m++) {
        if (items[m].ty === 'tm' && !items[m].hd) { const t = this.trim(items[m], offset); if (t) out.push(t); }
      }
      return out;
    }

    /** A Lottie item list as ACS children, bottom first, as lottie-web stacks them. */
    children(items, outerTrims, offset) {
      const out = [];
      this.checkItems(items);
      for (let n = items.length - 1; n >= 0; n--) {
        const it = items[n];
        if (it.hd) continue;
        if (['fl', 'st', 'gf', 'gs'].includes(it.ty)) {
          const geoms = this.geomsOf(items, n, outerTrims, offset);
          if (!geoms.length) continue;
          const use = this.paintUse(it, offset), last = out[out.length - 1];
          if (last && last.t === 'shape' && sameGeoms(last.geoms, geoms)) last.uses.push(use);
          else out.push({ t: 'shape', geoms, uses: [use] });
        } else if (it.ty === 'gr') {
          const trims = this.trimsAfter(items, n, offset).concat(outerTrims);
          const tr = this.transform(groupTransform(it), offset, true);
          out.push(this.groupNode(tr, this.children(it.it, trims, offset)));
        }
      }
      return out;
    }

    checkItems(items) {
      for (const it of items) {
        if (it.hd) continue;
        switch (it.ty) {
          case 'gr': case 'sh': case 'el': case 'rc': case 'sr': case 'fl': case 'st': case 'gf': case 'gs': case 'tr': case 'tm': break;
          case 'mm':
            if (it.mm !== 1 && it.mm !== undefined) this.unsupported('Merge paths in add, subtract, intersect or exclude modes', 'merged plainly, as lottie-web does');
            break;
          case 'rd':
            if (isAnimated(it.r) || first(it.r && it.r.k)) this.unsupported('Round corners', 'left sharp');
            break;
          case 'rp': this.unsupported('Repeaters', 'drawn once'); break;
          case 'pb': this.unsupported('Pucker and bloat', 'left out'); break;
          case 'zz': this.unsupported('Zig zag', 'left out'); break;
          case 'op': this.unsupported('Offset paths', 'left out'); break;
          case 'tw': this.unsupported('Twist', 'left out'); break;
          default: this.warn(`Unknown shape item "${it.ty}" left out`);
        }
        if (it.ty === 'tm' && it.m === 2) this.trimIndividually = true;
      }
    }

    // ---- layers ----------------------------------------------------------------------------
    /** A composition's layers as ACS children, bottom first. compOffset maps its time to sticker frames. */
    comp(layers, compOffset, depth) {
      if (depth > 32) throw new Error('precomps nest too deeply');
      const byIndex = {};
      for (const l of layers) if (l.ind !== undefined) byIndex[l.ind] = l;
      const out = [];
      for (let n = layers.length - 1; n >= 0; n--) {
        const node = this.layer(layers[n], byIndex, compOffset, depth);
        if (node) out.push(...node);
      }
      return out;
    }

    layer(l, byIndex, compOffset, depth) {
      if (l.hd) return null;
      const name = l.nm ? `"${l.nm}"` : 'a layer';
      if (l.td) { this.unsupported('Track mattes', 'the matte layers are left out and what they matte is drawn whole'); return null; }
      if (l.tt) this.unsupported('Track mattes', 'the matte layers are left out and what they matte is drawn whole');
      if (l.hasMask || (l.masksProperties && l.masksProperties.length)) this.unsupported('Masks', 'drawn unmasked');
      if (l.ddd) this.unsupported('3D layers', 'drawn flat');
      if (l.ao) this.unsupported('Auto-orient', 'left unrotated');
      if (l.ef && l.ef.length) this.warn('Layer effects are left out');
      if (l.bm) this.warn('Blend modes are drawn as normal');
      if ((l.sr || 1) !== 1) this.unsupported('Time stretching', 'played at normal speed');
      if (l.ty === 2) { this.unsupported('Images', 'left out'); return null; }
      if (l.ty === 5) { this.unsupported('Text layers', 'left out'); return null; }
      // keyframes are in the composition's time; a layer's start time only shifts a precomp's contents
      const offset = compOffset;
      let content;
      if (l.ty === 4) content = this.children(l.shapes || [], [], offset);
      else if (l.ty === 1) {
        const w = l.sw || 0, h = l.sh || 0, c = hexColor(l.sc || '#000000');
        const shape = { c: true, v: [[0, 0], [w, 0], [w, h], [0, h]], i: [[0, 0], [0, 0], [0, 0], [0, 0]], o: [[0, 0], [0, 0], [0, 0], [0, 0]] };
        content = [{ t: 'shape', geoms: [this.pathGeom([{ t: 0, shape, e: null }])], uses: [{ stroke: false, evenodd: false, paint: { table: solidKey(c) }, opacity: { static: [1000] } }] }];
      } else if (l.ty === 0) {
        const asset = this.assets[l.refId];
        if (!asset || !asset.layers) { this.warn(`Precomp ${name} has no layers`); return null; }
        if (l.tm) this.unsupported('Time remapping', 'played at normal speed');
        content = this.comp(asset.layers, (l.st || 0) + compOffset, depth + 1);
      } else return null;                                              // null layers, audio, cameras...
      if (!content.length) return null;
      const tr = this.transform(l.ks || {}, offset, true, name);
      // in and out points: the layer shows from ip until op
      const ip = Math.ceil((l.ip || 0) + compOffset - 1e-3), op = Math.ceil((l.op === undefined ? 1e9 : l.op) + compOffset - 1e-3);
      if (op <= 0 || ip >= this.frames || op <= ip) return null;
      let vis = null;
      if (ip > 0 || op < this.frames) {
        const keys = [];
        if (ip > 0) keys.push({ t: 0, v: [0], e: HOLD });
        keys.push({ t: Math.max(0, ip), v: [1000], e: HOLD });
        if (op < this.frames) keys.push({ t: op, v: [0], e: HOLD });
        keys[keys.length - 1].e = null;
        vis = { track: { kind: OPACITY, keys } };
      }
      let node;
      if (vis && !tr.o) { tr.o = vis; vis = null; }
      else if (vis && tr.o.static) {
        const o = tr.o.static[0];
        tr.o = { track: { kind: OPACITY, keys: vis.track.keys.map(k => ({ t: k.t, v: [k.v[0] ? o : 0], e: k.e })) } };
        vis = null;
      }
      // a precomp shows only what lies inside its own width and height
      if (l.ty === 0 && l.w > 0 && l.h > 0) tr.c = { static: [0, 0, q(l.w, COORD), q(l.h, COORD)] };
      node = this.groupNode(tr, content);
      if (vis) node = { t: 'group', tr: { o: vis }, children: [node] };
      // parents move their children but do not fade them
      const seen = new Set([l]);
      for (let p = byIndex[l.parent]; l.parent !== undefined && p; p = byIndex[p.parent]) {
        if (seen.has(p)) throw new Error('layers parent each other in a loop');
        seen.add(p);
        const ptr = this.transform(p.ks || {}, compOffset, false, p.nm);
        if (Object.keys(ptr).length) node = this.groupNode(ptr, [node]);
        if (p.parent === undefined) break;
      }
      // a layer that does nothing to its content adds no group of its own
      if (node.t === 'group' && !Object.keys(node.tr).length) return node.children;
      return [node];
    }

    run() {
      const L = this.lottie;
      if (!L || !Array.isArray(L.layers)) throw new Error('not a Lottie animation');
      if (L.fr === undefined || L.op === undefined || L.w === undefined) throw new Error('not a Lottie animation');
      if (Math.abs(L.fr - Math.round(L.fr)) > 1e-6) this.warn(`${L.fr} fps is played at ${Math.round(L.fr)} fps`);
      const fps = Math.round(L.fr);
      if (fps < 1 || fps > 255) throw new Error(`${L.fr} fps is out of range`);
      if (this.frames < 1 || this.frames > 65535) throw new Error('the animation is too long');
      if (L.w > 65535 || L.h > 65535 || L.w < 1 || L.h < 1) throw new Error('the canvas size is out of range');
      if (hasExpressions(L.layers) || hasExpressions(L.assets)) this.unsupported('Expressions', 'their keyframed values are used instead');
      const root = { t: 'group', tr: {}, children: this.comp(L.layers, -(L.ip || 0), 0) };
      if (this.trimIndividually) this.warn('Trims set to "individually" trim each path on its own');
      let loop = this.opts.loop;
      if (loop === undefined || loop === null) {
        const m = (L.markers || []).find(m => /^loop$/i.test(String(m.cm || '').trim()));
        loop = m ? Math.round(m.tm - (L.ip || 0)) : 0;
      }
      if (loop === 'none') loop = this.frames;
      loop = clamp(Math.round(loop), 0, this.frames);
      return { fps, frames: this.frames, loop, width: Math.round(L.w), height: Math.round(L.h), root };
    }
  }

  const groupTransform = gr => (gr.it || []).find(x => x.ty === 'tr') || {};

  /** Is a bodymovin version string older than [major, minor, patch]? (lottie-web's checkVersion) */
  function olderThan(min, v) {
    const have = String(v || '100.100.100').split('.').map(Number);
    for (let k = 0; k < 3; k++) { if ((have[k] || 0) < min[k]) return true; if ((have[k] || 0) > min[k]) return false; }
    return false;
  }

  /** Brings files from old bodymovin versions up to date, as lottie-web does when it loads them. */
  function upgrade(L) {
    const comps = [L.layers].concat((L.assets || []).filter(a => a.layers).map(a => a.layers));
    const shapesOf = fn => { const walk = items => (items || []).forEach(it => { if (it.ty === 'gr') walk(it.it); else fn(it); });
      for (const layers of comps) for (const l of layers) if (l.ty === 4) walk(l.shapes); };
    if (olderThan([4, 1, 9], L.v)) {                 // colours were 0-255
      shapesOf(it => {
        if (it.ty !== 'fl' && it.ty !== 'st') return;
        const scale = a => { if (Array.isArray(a)) for (let j = 0; j < 4 && j < a.length; j++) a[j] /= 255; };
        if (isAnimated(it.c)) it.c.k.forEach(k => { scale(k.s); scale(k.e); }); else scale(it.c.k);
      });
    }
    if (olderThan([4, 4, 18], L.v)) {                // paths kept "closed" on the item
      shapesOf(it => {
        if (it.ty !== 'sh') return;
        if (isAnimated(it.ks)) it.ks.k.forEach(k => { if (k.s) k.s[0].c = it.closed; if (k.e) k.e[0].c = it.closed; });
        else if (it.ks.k) it.ks.k.c = it.closed;
      });
    }
    return L;
  }

  /** Does anything in the file carry an expression? */
  function hasExpressions(o) {
    if (Array.isArray(o)) return o.some(hasExpressions);
    if (!o || typeof o !== 'object') return false;
    if (typeof o.x === 'string' && 'k' in o) return true;
    for (const k in o) if (o[k] && typeof o[k] === 'object' && hasExpressions(o[k])) return true;
    return false;
  }
  const isSpatial = p => isAnimated(p) && keyframes(p, false).some(hasTangents);
  const flat = s => [].concat(...['v', 'i', 'o'].map(k => [].concat(...s[k].map(pt => [pt[0], pt[1]]))));
  const rgb = v => [0, 1, 2].map(j => clamp(q(v[j] === undefined ? 0 : v[j], 255), 0, 255));
  function hexColor(hex) {
    const h = String(hex).replace('#', '');
    return [0, 2, 4].map(j => parseInt(h.substr(j, 2), 16) || 0);
  }
  const sameGeoms = (a, b) => JSON.stringify(a) === JSON.stringify(b);

  function ellipsePath(it, t) {
    const [p0, p1] = evalProp(it.p, t), s = evalProp(it.s, t), s0 = s[0] / 2, s1 = s[1] / 2, cw = it.d !== 3, k = KAPPA;
    const X = d => (cw ? p0 + d : p0 - d);
    const v = [[p0, p1 - s1], [X(s0), p1], [p0, p1 + s1], [X(-s0), p1]];
    const i = [[X(-s0 * k), p1 - s1], [X(s0), p1 - s1 * k], [X(s0 * k), p1 + s1], [X(-s0), p1 + s1 * k]];
    const o = [[X(s0 * k), p1 - s1], [X(s0), p1 + s1 * k], [X(-s0 * k), p1 + s1], [X(-s0), p1 - s1 * k]];
    return relative(true, v, i, o);
  }

  function rectPath(it, t) {
    const [p0, p1] = evalProp(it.p, t), s = evalProp(it.s, t), v0 = s[0] / 2, v1 = s[1] / 2;
    const round = Math.min(v0, v1, it.r ? evalProp(it.r, t)[0] : 0), c = round * (1 - KAPPA);
    const pts = [];
    const add = (vx, vy, ox, oy, ix, iy) => pts.push([[vx, vy], [ix, iy], [ox, oy]]);
    if (it.d === 2 || it.d === 1 || it.d === undefined) {
      add(p0 + v0, p1 - v1 + round, p0 + v0, p1 - v1 + round, p0 + v0, p1 - v1 + c);
      add(p0 + v0, p1 + v1 - round, p0 + v0, p1 + v1 - c, p0 + v0, p1 + v1 - round);
      if (round !== 0) {
        add(p0 + v0 - round, p1 + v1, p0 + v0 - round, p1 + v1, p0 + v0 - c, p1 + v1);
        add(p0 - v0 + round, p1 + v1, p0 - v0 + c, p1 + v1, p0 - v0 + round, p1 + v1);
        add(p0 - v0, p1 + v1 - round, p0 - v0, p1 + v1 - round, p0 - v0, p1 + v1 - c);
        add(p0 - v0, p1 - v1 + round, p0 - v0, p1 - v1 + c, p0 - v0, p1 - v1 + round);
        add(p0 - v0 + round, p1 - v1, p0 - v0 + round, p1 - v1, p0 - v0 + c, p1 - v1);
        add(p0 + v0 - round, p1 - v1, p0 + v0 - c, p1 - v1, p0 + v0 - round, p1 - v1);
      } else {
        add(p0 - v0, p1 + v1, p0 - v0 + c, p1 + v1, p0 - v0, p1 + v1);
        add(p0 - v0, p1 - v1, p0 - v0, p1 - v1 + c, p0 - v0, p1 - v1);
      }
    } else {
      add(p0 + v0, p1 - v1 + round, p0 + v0, p1 - v1 + c, p0 + v0, p1 - v1 + round);
      if (round !== 0) {
        add(p0 + v0 - round, p1 - v1, p0 + v0 - round, p1 - v1, p0 + v0 - c, p1 - v1);
        add(p0 - v0 + round, p1 - v1, p0 - v0 + c, p1 - v1, p0 - v0 + round, p1 - v1);
        add(p0 - v0, p1 - v1 + round, p0 - v0, p1 - v1 + round, p0 - v0, p1 - v1 + c);
        add(p0 - v0, p1 + v1 - round, p0 - v0, p1 + v1 - c, p0 - v0, p1 + v1 - round);
        add(p0 - v0 + round, p1 + v1, p0 - v0 + round, p1 + v1, p0 - v0 + c, p1 + v1);
        add(p0 + v0 - round, p1 + v1, p0 + v0 - c, p1 + v1, p0 + v0 - round, p1 + v1);
        add(p0 + v0, p1 + v1 - round, p0 + v0, p1 + v1 - round, p0 + v0, p1 + v1 - c);
      } else {
        add(p0 - v0, p1 - v1, p0 - v0 + c, p1 - v1, p0 - v0, p1 - v1);
        add(p0 - v0, p1 + v1, p0 - v0, p1 + v1 - c, p0 - v0, p1 + v1);
        add(p0 + v0, p1 + v1, p0 + v0 - c, p1 + v1, p0 + v0, p1 + v1);
      }
    }
    return relative(true, pts.map(x => x[0]), pts.map(x => x[1]), pts.map(x => x[2]));
  }

  function starPath(it, t) {
    const star = it.sy !== 2, [p0, p1] = evalProp(it.p, t), dir = it.d === 3 ? -1 : 1;
    const ptsN = Math.floor(evalProp(it.pt, t)[0]) * (star ? 2 : 1), angle = Math.PI * 2 / ptsN;
    const or = evalProp(it.or, t)[0], os = evalProp(it.os, t)[0] / 100;
    const ir = star ? evalProp(it.ir, t)[0] : 0, is = star ? evalProp(it.is, t)[0] / 100 : 0;
    let ang = -Math.PI / 2 + evalProp(it.r, t)[0] * Math.PI / 180, long = true;
    const v = [], i = [], o = [];
    for (let n = 0; n < ptsN; n++) {
      const rad = star ? (long ? or : ir) : or, round = star ? (long ? os : is) : os;
      const perim = star ? 2 * Math.PI * rad / (ptsN * 2) : 2 * Math.PI * rad / (ptsN * 4);
      let x = rad * Math.cos(ang), y = rad * Math.sin(ang);
      const len = Math.hypot(x, y), ox = len ? y / len : 0, oy = len ? -x / len : 0;
      x += p0; y += p1;
      v.push([x, y]);
      o.push([x - ox * perim * round * dir, y - oy * perim * round * dir]);
      i.push([x + ox * perim * round * dir, y + oy * perim * round * dir]);
      long = !long; ang += angle * dir;
    }
    return relative(true, v, i, o);
  }

  /** Absolute handles (as lottie-web builds them) to a Lottie shape with relative tangents. */
  function relative(c, v, i, o) {
    return { c, v, i: i.map((p, n) => [p[0] - v[n][0], p[1] - v[n][1]]), o: o.map((p, n) => [p[0] - v[n][0], p[1] - v[n][1]]) };
  }

  // --- table entries, as canonical bytes ---------------------------------------------------
  function pathKey(shape, origin) {
    const o = new Out(), v = shape.v;
    o.u8(shape.c ? 1 : 0);
    o.uv(v.length);
    let prev = null;
    for (const [x, y] of v) {
      const p = [q(x, COORD) - origin[0], q(y, COORD) - origin[1]];
      if (!prev) { o.sv(p[0]); o.sv(p[1]); } else { o.sv(p[0] - prev[0]); o.sv(p[1] - prev[1]); }
      prev = p;
    }
    for (let k = 0; k < v.length; k++) {
      const [ix, iy] = shape.i[k] || [0, 0], [ox, oy] = shape.o[k] || [0, 0];
      o.sv(q(ix, COORD)); o.sv(q(iy, COORD)); o.sv(q(ox, COORD)); o.sv(q(oy, COORD));
    }
    return keyOf(o.bytes());
  }

  function solidKey(c) { return keyOf(Uint8Array.of(0, c[0], c[1], c[2])); }

  function writeStops(o, n, flatStops) {
    const stops = flatStops.slice(0, 4 * n), alphas = flatStops.slice(4 * n);
    o.u8(n);
    for (let j = 0; j < n; j++) for (let c = 0; c < 4; c++) o.u8(stops[4 * j + c]);
    o.u8(alphas.length >> 1);
    for (let j = 0; j + 1 < alphas.length; j += 2) { o.u8(alphas[j]); o.u8(alphas[j + 1]); }
  }

  function gradientKey(type, s, e, n, flatStops) {
    const o = new Out();
    o.u8(type);
    for (const v of s.concat(e)) o.sv(v);
    writeStops(o, n, flatStops);
    return keyOf(o.bytes());
  }

  // --- the tree -> bytes -----------------------------------------------------------------------
  const trackKey = t => (t._key || (t._key = JSON.stringify([t.kind, t.dims || 0, t.keys.map(k => (k.tan ? [k.t, k.v, k.e, k.tan] : [k.t, k.v, k.e]))])));

  /** Every path, paint and track of a sticker, in first-seen order (the order acs.py uses). */
  function collect(s) {
    const paths = new Map(), paints = new Map(), tracks = new Map();
    const add = (m, k, v) => { if (!m.has(k)) m.set(k, v === undefined ? m.size : v); };
    const track = t => {
      if (t.kind === PATH) for (const k of t.keys) add(paths, k.v[0]);
      add(tracks, trackKey(t), t);
    };
    const part = v => { if (v && v.track) track(v.track); };
    const geom = g => {
      if (g.g === 'path') add(paths, g.path);
      else if (g.g === 'blend') { add(paths, g.a); add(paths, g.b); track(g.track); }
      else if (g.g === 'keyed') track(g.track);
      else if (g.g === 'transform') { for (const [, n] of PARTS) part(g.tr[n]); g.geoms.forEach(geom); }
      else if (g.g === 'trim') { for (const [, n] of TRIM_PARTS) part(g.trim.parts[n]); g.geoms.forEach(geom); }
    };
    const node = n => {
      if (n.t === 'group') { for (const [, name] of PARTS) part(n.tr[name]); n.children.forEach(node); return; }
      n.geoms.forEach(geom);
      for (const u of n.uses) {
        if (u.paint.table !== undefined) add(paints, u.paint.table);
        else if (u.paint.color) track(u.paint.color);
        else { part(u.paint.grad.s); part(u.paint.grad.e); part(u.paint.grad.stops); }
        part(u.opacity);
        if (u.stroke) part(u.width);
      }
    };
    node(s.root);
    return { paths: [...paths.keys()], paints: [...paints.keys()], tracks: [...tracks.values()] };
  }

  function writeEase(o, e) {
    if (typeof e === 'object') { o.u8(CUSTOM); o.u8(e.c[0]); o.sv(e.c[1]); o.u8(e.c[2]); o.sv(e.c[3]); }
    else o.u8(e);
  }

  function writeTrack(o, t, pathIndex) {
    o.u8(t.kind);
    if (t.kind === GRADIENT) o.u8(t.dims);
    o.uv(t.keys.length);
    let prev = null;
    for (const k of t.keys) {
      if (prev) { writeEase(o, prev.e); o.uv(k.t - prev.t); } else o.uv(k.t);
      if (t.kind === PATH) o.uv(pathIndex.get(k.v[0]));
      else k.v.forEach((v, j) => o.sv(prev ? v - prev.v[j] : v));
      if (t.kind === MOTION && prev) prev.tan.forEach(v => o.sv(v));   // the handles of the stretch that ends here
      prev = k;
    }
  }

  function writeParts(o, parts, table, trackIndex) {
    let present = 0, animated = 0;
    for (const [bit, name] of table) {
      if (parts[name]) { present |= bit; if (parts[name].track) animated |= bit; }
    }
    o.u8(present); o.u8(animated);
    for (const [, name] of table) {
      const v = parts[name];
      if (!v) continue;
      if (v.track) o.uv(trackIndex.get(trackKey(v.track))); else v.static.forEach(x => o.sv(x));
    }
  }

  function writeGeom(o, g, ix) {
    if (g.g === 'path') { o.u8(G_PATH); o.uv(ix.path.get(g.path)); o.sv(g.dx); o.sv(g.dy); }
    else if (g.g === 'ellipse') { o.u8(G_ELLIPSE); g.v.forEach(v => o.sv(v)); }
    else if (g.g === 'blend') {
      o.u8(G_BLEND); o.uv(ix.path.get(g.a)); o.uv(ix.path.get(g.b)); o.sv(g.dx); o.sv(g.dy); o.uv(ix.track.get(trackKey(g.track)));
    } else if (g.g === 'keyed') { o.u8(G_KEYED); o.uv(ix.track.get(trackKey(g.track))); o.sv(g.dx); o.sv(g.dy); }
    else if (g.g === 'transform') {
      o.u8(G_TRANSFORM); writeParts(o, g.tr, PARTS.slice(0, 4), ix.track);
      o.uv(g.geoms.length); g.geoms.forEach(c => writeGeom(o, c, ix));
    } else {
      o.u8(G_TRIM); o.u8(g.trim.mode); writeParts(o, g.trim.parts, TRIM_PARTS, ix.track);
      o.uv(g.geoms.length); g.geoms.forEach(c => writeGeom(o, c, ix));
    }
  }

  function writeNode(o, n, ix) {
    if (n.t === 'group') {
      o.u8(GROUP); writeParts(o, n.tr, PARTS, ix.track);
      o.uv(n.children.length); n.children.forEach(c => writeNode(o, c, ix));
      return;
    }
    o.u8(SHAPE);
    o.uv(n.geoms.length); n.geoms.forEach(g => writeGeom(o, g, ix));
    o.uv(n.uses.length);
    const tr = v => ix.track.get(trackKey(v.track));
    for (const u of n.uses) {
      const p = u.paint;
      let f = (u.stroke ? U_STROKE : 0) | (u.opacity.track ? U_OPACITY_TRACK : 0) | (u.evenodd ? U_EVENODD : 0);
      if (p.color) f |= U_COLOR_TRACK;
      if (p.grad) f |= U_GRADIENT;
      if (u.stroke && u.width.track) f |= U_WIDTH_TRACK;
      if (u.stroke && u.dashes) f |= U_DASHES;
      o.u8(f);
      if (p.table !== undefined) o.uv(ix.paint.get(p.table));
      else if (p.color) o.uv(ix.track.get(trackKey(p.color)));
      else {
        const gr = p.grad;
        o.u8(gr.type);
        o.u8((gr.s.track ? 1 : 0) | (gr.e.track ? 2 : 0) | (gr.stops.track ? 4 : 0));
        for (const v of [gr.s, gr.e]) { if (v.track) o.uv(tr(v)); else v.static.forEach(x => o.sv(x)); }
        if (gr.stops.track) { o.u8(gr.n); o.uv(tr(gr.stops)); } else writeStops(o, gr.n, gr.stops.static);
      }
      if (u.opacity.track) o.uv(tr(u.opacity)); else o.uv(u.opacity.static[0]);
      if (u.stroke) {
        if (u.width.track) o.uv(tr(u.width)); else o.uv(u.width.static[0]);
        o.u8(u.cap | (u.join << 4));
        if (u.join === 0) o.uv(u.miter);
        if (u.dashes) { o.uv(u.dashes.lengths.length); u.dashes.lengths.forEach(v => o.uv(v)); o.sv(u.dashes.offset); }
      }
    }
  }

  function writeTables(o, paints, paths) {
    o.uv(paints.length); paints.forEach(p => o.raw(bytesOf(p)));
    o.uv(paths.length); paths.forEach(p => o.raw(bytesOf(p)));
  }

  /** A sticker's uncompressed body. */
  function body(s, library) {
    const { paths, paints, tracks } = collect(s);
    const libPaths = library ? library.paths : [], libPaints = library ? library.paints : [];
    const inLibPath = new Set(libPaths), inLibPaint = new Set(libPaints);
    const localPaths = paths.filter(p => !inLibPath.has(p)), localPaints = paints.filter(p => !inLibPaint.has(p));
    const ix = {
      path: new Map(libPaths.concat(localPaths).map((p, n) => [p, n])),
      paint: new Map(libPaints.concat(localPaints).map((p, n) => [p, n])),
      track: new Map(tracks.map((t, n) => [trackKey(t), n])),
    };
    const o = new Out();
    writeTables(o, localPaints, localPaths);
    o.uv(tracks.length);
    tracks.forEach(t => writeTrack(o, t, ix.path));
    writeNode(o, s.root, ix);
    return o.bytes();
  }

  /** A sticker as .acs bytes: standalone, or against a pack library. */
  async function encode(s, opts) {
    opts = opts || {};
    const library = opts.library || null, compress = opts.compress !== false;
    const raw = body(s, library);
    const h = new Out();
    h.raw(Uint8Array.of(65, 67, 83, VERSION, (compress ? FLAG_DEFLATE : 0) | (library ? FLAG_LIBRARY : 0), s.fps));
    h.u16(s.frames); h.u16(s.loop); h.u16(s.width); h.u16(s.height);
    if (library) h.u32(library.id);
    h.raw(compress ? await deflate(raw) : raw);
    return h.bytes();
  }

  /** Shapes and paints that stickers share, shipped once as the pack's .acsl. */
  function buildLibrary(stickers) {
    const countPaths = new Map(), countPaints = new Map();
    for (const s of stickers) {
      const c = collect(s);
      for (const p of c.paths) countPaths.set(p, (countPaths.get(p) || 0) + 1);
      for (const p of c.paints) countPaints.set(p, (countPaints.get(p) || 0) + 1);
    }
    const paths = [...countPaths].filter(([, n]) => n > 1).map(([p]) => p);
    const paints = [...countPaints].filter(([, n]) => n > 1).map(([p]) => p);
    return libraryOf(paints, paths);
  }

  function libraryOf(paints, paths) {
    const o = new Out();
    writeTables(o, paints, paths);
    const raw = o.bytes();
    return {
      paints, paths, id: fnv1a(raw), body: raw,
      async bytes() { const h = Uint8Array.of(65, 67, 76, VERSION, FLAG_DEFLATE), d = await deflate(raw); const b = new Uint8Array(5 + d.length); b.set(h); b.set(d, 5); return b; },
    };
  }

  // --- bytes -> the tree -----------------------------------------------------------------------
  function readTables(r) {
    const paints = [], paths = [];
    for (let n = r.uv(); n > 0; n--) {
      const start = r.i, type = r.u8();
      if (type === 0) r.i += 3;
      else if (type === 1 || type === 2) { for (let k = 0; k < 4; k++) r.sv(); const n = r.u8(); r.i += 4 * n; const m = r.u8(); r.i += 2 * m; }
      else throw new Error('unknown paint type ' + type);
      if (r.i > r.d.length) throw new Error('unexpected end of data');
      paints.push(keyOf(r.d.subarray(start, r.i)));
    }
    for (let n = r.uv(); n > 0; n--) {
      const start = r.i;
      r.u8();
      const count = r.uv();
      for (let k = 0; k < 6 * count; k++) r.sv();
      paths.push(keyOf(r.d.subarray(start, r.i)));
    }
    return { paints, paths };
  }

  async function decodeLibrary(bytes) {
    bytes = new Uint8Array(bytes);
    if (bytes[0] !== 65 || bytes[1] !== 67 || bytes[2] !== 76) throw new Error('not an ACS pack library');
    if (bytes[3] !== VERSION) throw new Error('unsupported ACS library version ' + bytes[3]);
    const raw = bytes[4] & FLAG_DEFLATE ? await inflate(bytes.subarray(5)) : bytes.subarray(5);
    const t = readTables(new In(raw));
    return libraryOf(t.paints, t.paths);
  }

  /** The header of an .acs file: enough to tell which library it needs. */
  function header(bytes) {
    bytes = new Uint8Array(bytes);
    if (bytes.length < 14 || bytes[0] !== 65 || bytes[1] !== 67 || bytes[2] !== 83) throw new Error('not an ACS sticker');
    if (bytes[3] !== VERSION) throw new Error('unsupported ACS version ' + bytes[3]);
    const u16 = i => bytes[i] | (bytes[i + 1] << 8), flags = bytes[4];
    return { flags, fps: bytes[5], frames: u16(6), loop: u16(8), width: u16(10), height: u16(12),
             library: flags & FLAG_LIBRARY ? (bytes[14] | (bytes[15] << 8) | (bytes[16] << 16) | (bytes[17] << 24)) >>> 0 : null,
             bodyStart: flags & FLAG_LIBRARY ? 18 : 14 };
  }

  /** ACS bytes back to the sticker structure, to re-save it on its own or into another pack. */
  async function decode(bytes, library) {
    bytes = new Uint8Array(bytes);
    const h = header(bytes);
    if (h.library !== null && (!library || library.id !== h.library)) throw new Error('this sticker needs its pack library (.acsl)');
    const raw = h.flags & FLAG_DEFLATE ? await inflate(bytes.subarray(h.bodyStart)) : bytes.subarray(h.bodyStart);
    const r = new In(raw), local = readTables(r);
    const paints = (h.library !== null ? library.paints : []).concat(local.paints);
    const paths = (h.library !== null ? library.paths : []).concat(local.paths);
    const at = (list, i, what) => { if (i >= list.length) throw new Error(`${what} ${i} does not exist`); return list[i]; };
    const tracks = [];
    for (let n = r.uv(); n > 0; n--) {
      const kind = r.u8();
      if (!KINDS[kind]) throw new Error('unknown track kind ' + kind);
      const dims = kind === GRADIENT ? r.u8() : KINDS[kind][0], keys = [];
      for (let k = r.uv(), m = 0; m < k; m++) {
        let t;
        if (m) {
          const id = r.u8();
          keys[m - 1].e = id === CUSTOM ? { c: [r.u8(), r.sv(), r.u8(), r.sv()] } : id;
          t = keys[m - 1].t + r.uv();
        } else t = r.uv();
        const v = kind === PATH ? [at(paths, r.uv(), 'path')] : [];
        if (kind !== PATH) for (let j = 0; j < dims; j++) v.push(r.sv() + (m ? keys[m - 1].v[j] : 0));
        if (kind === MOTION && m) keys[m - 1].tan = [r.sv(), r.sv(), r.sv(), r.sv()];
        keys.push(kind === MOTION ? { t, v, e: null, tan: [0, 0, 0, 0] } : { t, v, e: null });
      }
      tracks.push(kind === GRADIENT ? { kind, dims, keys } : { kind, keys });
    }
    const track = () => at(tracks, r.uv(), 'track');
    const readParts = (table, dimsOf) => {
      const present = r.u8(), animated = r.u8(), parts = {};
      for (const [bit, name, kind] of table) {
        if (!(present & bit)) continue;
        if (animated & bit) parts[name] = { track: track() };
        else { const v = []; for (let j = 0; j < (kind === CLIP ? 4 : KINDS[kind][0]); j++) v.push(r.sv()); parts[name] = { static: v }; }
      }
      return parts;
    };
    const geom = () => {
      const g = r.u8();
      if (g === G_PATH) return { g: 'path', path: at(paths, r.uv(), 'path'), dx: r.sv(), dy: r.sv() };
      if (g === G_ELLIPSE) return { g: 'ellipse', v: [r.sv(), r.sv(), r.sv(), r.sv()] };
      if (g === G_BLEND) return { g: 'blend', a: at(paths, r.uv(), 'path'), b: at(paths, r.uv(), 'path'), dx: r.sv(), dy: r.sv(), track: track() };
      if (g === G_KEYED) return { g: 'keyed', track: track(), dx: r.sv(), dy: r.sv() };
      if (g === G_TRANSFORM) { const tr = readParts(PARTS.slice(0, 4)); const geoms = []; for (let n = r.uv(); n > 0; n--) geoms.push(geom()); return { g: 'transform', tr, geoms }; }
      if (g === G_TRIM) {
        const mode = r.u8(), parts = readParts(TRIM_PARTS), geoms = [];
        for (let n = r.uv(); n > 0; n--) geoms.push(geom());
        return { g: 'trim', trim: { mode, parts }, geoms };
      }
      throw new Error('unknown geometry ' + g);
    };
    const point = animated => (animated ? { track: track() } : { static: [r.sv(), r.sv()] });
    const node = () => {
      const tag = r.u8();
      if (tag === GROUP) { const tr = readParts(PARTS), children = []; for (let n = r.uv(); n > 0; n--) children.push(node()); return { t: 'group', tr, children }; }
      if (tag !== SHAPE) throw new Error('unknown node ' + tag);
      const geoms = [], uses = [];
      for (let n = r.uv(); n > 0; n--) geoms.push(geom());
      for (let n = r.uv(); n > 0; n--) {
        const f = r.u8(), u = { stroke: !!(f & U_STROKE), evenodd: !!(f & U_EVENODD) };
        if (f & U_COLOR_TRACK) u.paint = { color: track() };
        else if (f & U_GRADIENT) {
          const type = r.u8(), a = r.u8(), s = point(a & 1), e = point(a & 2);
          let n2, stops;
          if (a & 4) { n2 = r.u8(); stops = { track: track() }; }
          else {
            n2 = r.u8(); const flatStops = [];
            for (let k = 0; k < 4 * n2; k++) flatStops.push(r.u8());
            for (let k = 2 * r.u8(); k > 0; k--) flatStops.push(r.u8());
            stops = { static: flatStops };
          }
          u.paint = { grad: { type, n: n2, s, e, stops } };
        } else u.paint = { table: at(paints, r.uv(), 'paint') };
        u.opacity = f & U_OPACITY_TRACK ? { track: track() } : { static: [r.uv()] };
        if (u.stroke) {
          u.width = f & U_WIDTH_TRACK ? { track: track() } : { static: [r.uv()] };
          const cj = r.u8();
          u.cap = cj & 15; u.join = cj >> 4;
          if (u.join === 0) u.miter = r.uv();
          if (f & U_DASHES) { const lengths = []; for (let k = r.uv(); k > 0; k--) lengths.push(r.uv()); u.dashes = { lengths, offset: r.sv() }; }
        }
        uses.push(u);
      }
      return { t: 'shape', geoms, uses };
    };
    const rootNode = node();
    if (r.i !== raw.length) throw new Error('trailing bytes after the sticker');
    return { fps: h.fps, frames: h.frames, loop: h.loop, width: h.width, height: h.height, root: rootNode };
  }

  // --- conveniences ----------------------------------------------------------------------------
  /** Lottie JSON (an object, a string or bytes) to the sticker structure. Throws AcsConvertError. */
  function fromLottie(lottie, opts) {
    if (typeof lottie === 'string') lottie = JSON.parse(lottie);
    else if (lottie instanceof Uint8Array || lottie instanceof ArrayBuffer) lottie = JSON.parse(new TextDecoder().decode(lottie));
    else lottie = JSON.parse(JSON.stringify(lottie));       // never change the caller's copy
    const c = new Converter(upgrade(lottie), opts);
    const sticker = c.run();
    const warnings = [...c.warnings], errors = [...c.errors];
    if (errors.length) throw new AcsConvertError(errors, warnings);
    return { sticker, warnings };
  }

  /** Lottie JSON or .tgs bytes to the sticker structure. */
  async function fromFile(bytes, opts) {
    bytes = new Uint8Array(bytes);
    if (bytes[0] === 0x1f && bytes[1] === 0x8b) bytes = await gunzip(bytes);
    return fromLottie(bytes, opts);
  }

  /** What is inside a sticker structure, for display. */
  function stats(s) {
    const c = collect(s);
    let groups = 0, shapes = 0, keys = 0;
    const walk = n => { if (n.t === 'group') { groups++; n.children.forEach(walk); } else shapes++; };
    walk(s.root);
    for (const t of c.tracks) keys += t.keys.length;
    return { groups, shapes, paths: c.paths.length, paints: c.paints.length, tracks: c.tracks.length, keys };
  }

  const AcsEncoder = { fromLottie, fromFile, encode, decode, decodeLibrary, buildLibrary, header, stats, body,
                       deflate, inflate, gzip, gunzip, AcsConvertError, Converter, evalProp };
  root.AcsEncoder = AcsEncoder;
  if (typeof module !== 'undefined' && module.exports) module.exports = AcsEncoder;
})(typeof window !== 'undefined' ? window : globalThis);
