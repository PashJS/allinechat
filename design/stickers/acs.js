/*
 * ACS player for the web: decodes Alline Chat Stickers and draws them on a <canvas>.
 * No dependencies; the body is inflated with the browser's DecompressionStream.
 *
 *   const lib = await AcsLibrary.load(packBytes);            // pack.acsl, once per pack
 *   const sticker = await AcsSticker.load(bytes, lib);       // a .acs file
 *   sticker.draw(ctx, sticker.frameAt(seconds), sizeInPixels);
 *   const player = new AcsPlayer(canvas, sticker).play();    // or let the player run it
 *
 * Playback: every frame once (the intro), then frames loop..end over and over.
 * The format is specified in FORMAT.md.
 */
(function (root) {
  'use strict';
  // track kinds: [values per key, fixed-point scale]; kind 9 states its own count
  const KINDS = { 1: [2, 16], 2: [2, 10], 3: [1, 10], 4: [1, 10], 5: [1, 1000], 6: [1, 1], 7: [3, 1], 8: [1, 16], 9: [0, 255], 10: [2, 16] };
  const PRESETS = {
    0: [0, 0, 1, 1], 2: [0.42, 0, 0.58, 1], 3: [0.18, 0.7, 0.35, 1], 4: [0.65, 0, 0.85, 0.5],
    5: [0.3, 0.3, 0.25, 1], 6: [0.2, 0.6, 0.4, 1], 7: [0.6, 0, 0.8, 0.4], 8: [0.37, 0, 0.63, 1],
  };
  const HOLD = 1, CUSTOM = 255, COORD = 16, KAPPA = 0.5519;

  class Reader {
    constructor(bytes, pos) { this.d = bytes; this.i = pos || 0; }
    u8() { if (this.i >= this.d.length) throw new Error('unexpected end of data'); return this.d[this.i++]; }
    uv() {
      let v = 0, shift = 0, b;
      do { b = this.u8(); v += (b & 0x7f) * 2 ** shift; shift += 7; } while (b & 0x80);
      return v;
    }
    sv() { const v = this.uv(); return v % 2 ? -(v + 1) / 2 : v / 2; }
  }

  async function inflate(bytes) {
    const stream = new Blob([bytes]).stream().pipeThrough(new DecompressionStream('deflate-raw'));
    return new Uint8Array(await new Response(stream).arrayBuffer());
  }

  function fnv1a(bytes) {
    let h = 0x811c9dc5;
    for (const b of bytes) h = Math.imul(h ^ b, 0x01000193) >>> 0;
    return h;
  }

  /** Colour stops [pos, r, g, b] (0-255 colours) and opacity stops [pos, alpha]. */
  function readStops(r) {
    const stops = [], alphas = [];
    for (let m = r.u8(); m > 0; m--) stops.push([r.u8() / 255, r.u8(), r.u8(), r.u8()]);
    for (let m = r.u8(); m > 0; m--) alphas.push([r.u8() / 255, r.u8() / 255]);
    return { stops, alphas };
  }

  function readTables(r) {
    const paints = [], paths = [];
    for (let n = r.uv(); n > 0; n--) {
      const type = r.u8();
      if (type === 0) { paints.push({ type, color: [r.u8(), r.u8(), r.u8()] }); continue; }
      if (type !== 1 && type !== 2) throw new Error('unknown paint type ' + type);
      const s = [r.sv() / COORD, r.sv() / COORD], e = [r.sv() / COORD, r.sv() / COORD];
      paints.push(Object.assign({ type, s, e }, readStops(r)));
    }
    for (let n = r.uv(); n > 0; n--) {
      const closed = r.u8() === 1, count = r.uv();
      const v = new Float32Array(2 * count), i = new Float32Array(2 * count), o = new Float32Array(2 * count);
      let x = 0, y = 0;
      for (let k = 0; k < count; k++) { x += r.sv(); y += r.sv(); v[2 * k] = x / COORD; v[2 * k + 1] = y / COORD; }
      for (let k = 0; k < count; k++) {
        i[2 * k] = r.sv() / COORD; i[2 * k + 1] = r.sv() / COORD;
        o[2 * k] = r.sv() / COORD; o[2 * k + 1] = r.sv() / COORD;
      }
      paths.push({ closed, v, i, o });
    }
    return { paints, paths };
  }

  // --- easing: cubic bezier from (0, 0) to (1, 1) ------------------------------------
  function bez(a, b, s) { return 3 * (1 - s) * (1 - s) * s * a + 3 * (1 - s) * s * s * b + s * s * s; }
  function progress(h, u) {
    if (h[0] === h[1] && h[2] === h[3]) return u;               // linear
    let lo = 0, hi = 1;
    for (let n = 0; n < 24; n++) { const m = (lo + hi) / 2; if (bez(h[0], h[2], m) < u) lo = m; else hi = m; }
    return bez(h[1], h[3], (lo + hi) / 2);
  }

  function readTrack(r) {
    const kind = r.u8();
    if (!KINDS[kind]) throw new Error('unknown track kind ' + kind);
    const dims = kind === 9 ? r.u8() : KINDS[kind][0], scale = KINDS[kind][1], n = r.uv();
    const t = new Float64Array(n), v = new Float64Array(n * dims), e = new Array(n);
    const tan = kind === 10 ? new Float64Array(4 * n) : null, raw = new Array(dims).fill(0);
    for (let k = 0; k < n; k++) {
      if (k) {
        const id = r.u8();
        e[k - 1] = id === HOLD ? null : id === CUSTOM ? [r.u8() / 255, r.sv() / 200, r.u8() / 255, r.sv() / 200] : PRESETS[id];
        if (e[k - 1] === undefined) throw new Error('unknown ease ' + id);
        t[k] = t[k - 1] + r.uv();
      } else t[k] = r.uv();
      for (let j = 0; j < dims; j++) {
        raw[j] = kind === 6 ? r.uv() : raw[j] * (k ? 1 : 0) + r.sv();
        v[k * dims + j] = kind === 6 ? raw[j] : raw[j] / scale;
      }
      if (tan && k) for (let j = 0; j < 4; j++) tan[4 * (k - 1) + j] = r.sv() / COORD;   // handles of the stretch ending here
    }
    return { kind, dims, t, v, e, tan, curves: tan && [], last: 0 };
  }

  /** A track's value at frame f, written into out; returns the segment and its eased progress. */
  function evaluate(trk, f, out) {
    const { t, v, e, dims } = trk, n = t.length;
    let a, p = 0;
    if (f <= t[0]) a = 0;
    else if (f >= t[n - 1]) a = n - 1;
    else {
      a = trk.last < n - 1 && t[trk.last] <= f ? trk.last : 0;
      while (t[a + 1] <= f) a++;
      trk.last = a;
      p = e[a] && t[a + 1] > t[a] ? progress(e[a], (f - t[a]) / (t[a + 1] - t[a])) : 0;
      const h = trk.tan;
      if (h && p && (h[4 * a] || h[4 * a + 1] || h[4 * a + 2] || h[4 * a + 3])) { along(trk, a, p, out); return [a, p]; }
    }
    for (let j = 0; j < dims; j++) {
      const x = v[a * dims + j];
      out[j] = a < n - 1 && p ? x + (v[(a + 1) * dims + j] - x) * p : x;
    }
    return [a, p];
  }

  /** Motion along a curved stretch of a kind-10 track: the point a fraction p of its length along. */
  const CURVE_SAMPLES = 64;
  function along(trk, a, p, out) {
    let c = trk.curves[a];
    if (!c) {
      const v = trk.v, h = trk.tan, x0 = v[2 * a], y0 = v[2 * a + 1], x3 = v[2 * a + 2], y3 = v[2 * a + 3];
      const x1 = x0 + h[4 * a], y1 = y0 + h[4 * a + 1], x2 = x3 + h[4 * a + 2], y2 = y3 + h[4 * a + 3];
      const pts = new Float64Array(2 * (CURVE_SAMPLES + 1)), len = new Float64Array(CURVE_SAMPLES + 1);
      for (let k = 0; k <= CURVE_SAMPLES; k++) {
        const s = k / CURVE_SAMPLES, u = 1 - s, b0 = u * u * u, b1 = 3 * u * u * s, b2 = 3 * u * s * s, b3 = s * s * s;
        pts[2 * k] = b0 * x0 + b1 * x1 + b2 * x2 + b3 * x3; pts[2 * k + 1] = b0 * y0 + b1 * y1 + b2 * y2 + b3 * y3;
        if (k) len[k] = len[k - 1] + Math.hypot(pts[2 * k] - pts[2 * k - 2], pts[2 * k + 1] - pts[2 * k - 1]);
      }
      c = trk.curves[a] = { pts, len };
    }
    const d = Math.min(1, Math.max(0, p)) * c.len[CURVE_SAMPLES];
    let k = 1;
    while (k < CURVE_SAMPLES && c.len[k] < d) k++;
    const span = c.len[k] - c.len[k - 1], u = span > 0 ? (d - c.len[k - 1]) / span : 0;
    out[0] = c.pts[2 * k - 2] + (c.pts[2 * k] - c.pts[2 * k - 2]) * u;
    out[1] = c.pts[2 * k - 1] + (c.pts[2 * k + 1] - c.pts[2 * k - 1]) * u;
  }

  /** A part that is either static ({ value }) or animated ({ track, out }). */
  function value(spec, tracks, f) {
    if (spec.track === undefined) return spec.value;
    evaluate(tracks[spec.track], f, spec.out);
    return spec.out;
  }

  class AcsLibrary {
    static async load(bytes) {
      bytes = new Uint8Array(bytes);
      if (String.fromCharCode(bytes[0], bytes[1], bytes[2]) !== 'ACL' || bytes[3] !== 1) throw new Error('not an ACS library');
      const body = bytes[4] & 1 ? await inflate(bytes.subarray(5)) : bytes.subarray(5);
      const lib = new AcsLibrary();
      Object.assign(lib, readTables(new Reader(body)), { id: fnv1a(body) });
      return lib;
    }
  }

  class AcsSticker {
    static async load(bytes, library) {
      bytes = new Uint8Array(bytes);
      if (String.fromCharCode(bytes[0], bytes[1], bytes[2]) !== 'ACS' || bytes[3] !== 1) throw new Error('not an ACS sticker');
      const dv = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
      const flags = bytes[4], s = new AcsSticker();
      s.fps = bytes[5];
      s.frames = dv.getUint16(6, true); s.loop = dv.getUint16(8, true);
      s.width = dv.getUint16(10, true); s.height = dv.getUint16(12, true);
      let pos = 14;
      if (flags & 2) {
        const id = dv.getUint32(14, true);
        if (!library || library.id !== id) throw new Error('this sticker needs its pack library');
        pos = 18;
      }
      const body = flags & 1 ? await inflate(bytes.subarray(pos)) : bytes.subarray(pos);
      const r = new Reader(body), local = readTables(r);
      s.paints = (flags & 2 ? library.paints : []).concat(local.paints);
      s.paths = (flags & 2 ? library.paths : []).concat(local.paths);
      s.tracks = [];
      for (let n = r.uv(); n > 0; n--) s.tracks.push(readTrack(r));
      s.root = readNode(r);
      if (r.i !== body.length) throw new Error('trailing bytes after the sticker');
      return s;
    }

    /** The frame to show `seconds` after the sticker started: the intro once, then the loop. */
    frameAt(seconds) {
      const f = seconds * this.fps;
      if (f < this.frames) return f;
      if (this.loop >= this.frames) return this.frames - 1;
      return this.loop + ((f - this.loop) % (this.frames - this.loop));
    }

    /** The frame a still sticker shows: the last one, the sticker's expression. */
    get restingFrame() { return this.frames - 1; }

    /** Draws frame f into a 2D context, scaled to size x size pixels at the context's current origin. */
    draw(ctx, f, size) {
      const k = (size || this.width) / this.width, base = ctx.getTransform();
      drawNode(this, ctx, this.root, f, base.multiply(new DOMMatrix([k, 0, 0, k, 0, 0])), 1);
      ctx.setTransform(base);
      ctx.globalAlpha = 1;
      ctx.setLineDash([]);
    }
  }

  // transform parts: bit, name, values, scale, rest value
  const PARTS = [[1, 'a', 2, COORD, [0, 0]], [2, 'p', 2, COORD, [0, 0]], [4, 's', 2, 10, [100, 100]],
                 [8, 'r', 1, 10, [0]], [16, 'o', 1, 10, [100]], [32, 'c', 4, COORD, null]];
  const TRIM_PARTS = [[1, 's', 1, 10, [0]], [2, 'e', 1, 10, [100]], [4, 'o', 1, 10, [0]]];

  function readParts(r, table) {
    const present = r.u8(), animated = r.u8(), tr = {};
    for (const [bit, name, dims, scale, rest] of table) {
      if (!(present & bit)) { tr[name] = { value: rest }; continue; }
      if (animated & bit) { tr[name] = { track: r.uv(), out: new Float64Array(dims) }; continue; }
      const value = [];
      for (let j = 0; j < dims; j++) value.push(r.sv() / scale);
      tr[name] = { value };
    }
    return tr;
  }

  function readGeom(r) {
    const g = r.u8();
    if (g === 0) return { path: r.uv(), dx: r.sv() / COORD, dy: r.sv() / COORD };
    if (g === 1) return { ellipse: [r.sv() / COORD, r.sv() / COORD, r.sv() / COORD, r.sv() / COORD] };
    if (g === 2) return { a: r.uv(), b: r.uv(), dx: r.sv() / COORD, dy: r.sv() / COORD, weight: r.uv() };
    if (g === 3) return { keyed: r.uv(), dx: r.sv() / COORD, dy: r.sv() / COORD };
    if (g === 4) {
      const tr = readParts(r, PARTS.slice(0, 4)), geoms = [];
      for (let n = r.uv(); n > 0; n--) geoms.push(readGeom(r));
      return { transform: tr, geoms };
    }
    if (g === 5) {
      const mode = r.u8(), tr = readParts(r, TRIM_PARTS), geoms = [];
      for (let n = r.uv(); n > 0; n--) geoms.push(readGeom(r));
      return { trim: tr, mode, geoms };
    }
    throw new Error('unknown geometry ' + g);
  }

  const point = (r, animated) => (animated ? { track: r.uv(), out: new Float64Array(2) } : { value: [r.sv() / COORD, r.sv() / COORD] });

  function readNode(r) {
    const tag = r.u8();
    if (tag === 1) {
      const tr = readParts(r, PARTS), children = [];
      for (let n = r.uv(); n > 0; n--) children.push(readNode(r));
      return { group: true, tr, children };
    }
    if (tag !== 2) throw new Error('unknown node ' + tag);
    const geoms = [], uses = [];
    for (let n = r.uv(); n > 0; n--) geoms.push(readGeom(r));
    for (let n = r.uv(); n > 0; n--) {
      const f = r.u8(), u = { stroke: !!(f & 1), evenodd: !!(f & 4) };
      if (f & 8) u.color = { track: r.uv(), out: new Float64Array(3) };
      else if (f & 32) {
        const type = r.u8(), a = r.u8(), g = { type, s: point(r, a & 1), e: point(r, a & 2) };
        if (a & 4) { g.n = r.u8(); g.stopTrack = r.uv(); } else Object.assign(g, readStops(r));
        u.gradient = g;
      } else u.paint = r.uv();
      u.opacity = f & 2 ? { track: r.uv(), out: new Float64Array(1) } : { value: [r.uv() / 10] };
      if (u.stroke) {
        u.width = f & 16 ? { track: r.uv(), out: new Float64Array(1) } : { value: [r.uv() / COORD] };
        const cj = r.u8();
        u.cap = ['butt', 'round', 'square'][cj & 15]; u.join = ['miter', 'round', 'bevel'][cj >> 4];
        u.miter = u.join === 'miter' ? r.uv() / 10 : 10;
        if (f & 64) {
          u.dashes = [];
          for (let k = r.uv(); k > 0; k--) u.dashes.push(r.uv() / COORD);
          u.dashOffset = r.sv() / COORD;
        }
      }
      uses.push(u);
    }
    return { group: false, geoms, uses };
  }

  // --- geometry: traced into a sink (a Path2D, or a wrapper) as cubic segments --------------
  /** A sink that applies an affine matrix [a, b, c, d, e, f] before passing points on. */
  class MatrixSink {
    constructor(next, m) { this.next = next; this.m = m; }
    x(x, y) { const m = this.m; return m[0] * x + m[2] * y + m[4]; }
    y(x, y) { const m = this.m; return m[1] * x + m[3] * y + m[5]; }
    moveTo(x, y) { this.next.moveTo(this.x(x, y), this.y(x, y)); }
    bezierCurveTo(a, b, c, d, x, y) {
      this.next.bezierCurveTo(this.x(a, b), this.y(a, b), this.x(c, d), this.y(c, d), this.x(x, y), this.y(x, y));
    }
    closePath() { this.next.closePath(); }
  }

  /** A sink that keeps contours as data, [x0, y0, then 6 numbers per segment], to be trimmed. */
  class Collector {
    constructor() { this.contours = []; this.cur = null; }
    moveTo(x, y) { this.cur = { closed: false, p: [x, y] }; this.contours.push(this.cur); }
    bezierCurveTo(a, b, c, d, x, y) { this.cur.p.push(a, b, c, d, x, y); }
    closePath() { this.cur.closed = true; }
  }

  function trace(sink, P, dx, dy, Q, w) {
    // P, and optionally Q blended in by w: v, i, o arrays of the same length
    const n = P.v.length / 2, at = (arr, brr, j) => (Q ? arr[j] + (brr[j] - arr[j]) * w : arr[j]);
    if (!n) return;
    const vx = k => at(P.v, Q && Q.v, 2 * k) + dx, vy = k => at(P.v, Q && Q.v, 2 * k + 1) + dy;
    sink.moveTo(vx(0), vy(0));
    const seg = (a, b) => sink.bezierCurveTo(
      vx(a) + at(P.o, Q && Q.o, 2 * a), vy(a) + at(P.o, Q && Q.o, 2 * a + 1),
      vx(b) + at(P.i, Q && Q.i, 2 * b), vy(b) + at(P.i, Q && Q.i, 2 * b + 1), vx(b), vy(b));
    for (let k = 1; k < n; k++) seg(k - 1, k);
    if (P.closed) { seg(n - 1, 0); sink.closePath(); }
  }

  /** An ellipse as four cubic arcs, clockwise from the top, as lottie draws it. */
  function ellipse(sink, cx, cy, w, h) {
    const rx = w / 2, ry = h / 2, kx = rx * KAPPA, ky = ry * KAPPA;
    sink.moveTo(cx, cy - ry);
    sink.bezierCurveTo(cx + kx, cy - ry, cx + rx, cy - ky, cx + rx, cy);
    sink.bezierCurveTo(cx + rx, cy + ky, cx + kx, cy + ry, cx, cy + ry);
    sink.bezierCurveTo(cx - kx, cy + ry, cx - rx, cy + ky, cx - rx, cy);
    sink.bezierCurveTo(cx - rx, cy - ky, cx - kx, cy - ry, cx, cy - ry);
    sink.closePath();
  }

  const scratch = new Float64Array(2);
  function traceGeom(s, sink, g, f) {
    if (g.ellipse) ellipse(sink, g.ellipse[0], g.ellipse[1], g.ellipse[2], g.ellipse[3]);
    else if (g.path !== undefined) trace(sink, s.paths[g.path], g.dx, g.dy);
    else if (g.a !== undefined) {
      evaluate(s.tracks[g.weight], f, scratch);
      trace(sink, s.paths[g.a], g.dx, g.dy, s.paths[g.b], scratch[0]);
    } else if (g.keyed !== undefined) {
      const trk = s.tracks[g.keyed], [k, prog] = evaluate(trk, f, scratch);
      const A = s.paths[trk.v[k]], B = s.paths[trk.v[Math.min(k + 1, trk.t.length - 1)]];
      trace(sink, A, g.dx, g.dy, B.v.length === A.v.length ? B : null, prog);
    } else if (g.transform) {
      const m = matrixOf(g.transform, s.tracks, f), inner = new MatrixSink(sink, [m.a, m.b, m.c, m.d, m.e, m.f]);
      for (const c of g.geoms) traceGeom(s, inner, c, f);
    } else {
      const st = value(g.trim.s, s.tracks, f)[0], en = value(g.trim.e, s.tracks, f)[0], off = value(g.trim.o, s.tracks, f)[0];
      const runs = [];
      if (g.mode === 2) { const c = new Collector(); for (const x of g.geoms) traceGeom(s, c, x, f); runs.push(c.contours); }
      else for (const x of g.geoms) { const c = new Collector(); traceGeom(s, c, x, f); runs.push(c.contours); }
      for (const run of runs) for (const c of trim(run, st, en, off)) emit(sink, c);
    }
  }

  function emit(sink, c) {
    const p = c.p;
    sink.moveTo(p[0], p[1]);
    for (let k = 2; k < p.length; k += 6) sink.bezierCurveTo(p[k], p[k + 1], p[k + 2], p[k + 3], p[k + 4], p[k + 5]);
    if (c.closed) sink.closePath();
  }

  // --- trim paths, cut as lottie cuts them ------------------------------------------------
  const SAMPLES = 24;
  /** The cumulative lengths of a cubic at SAMPLES + 1 evenly spaced parameters. */
  function lengths(q) {
    const out = new Float64Array(SAMPLES + 1);
    let px = q[0], py = q[1];
    for (let k = 1; k <= SAMPLES; k++) {
      const t = k / SAMPLES, u = 1 - t, a = u * u * u, b = 3 * u * u * t, c = 3 * u * t * t, d = t * t * t;
      const x = a * q[0] + b * q[2] + c * q[4] + d * q[6], y = a * q[1] + b * q[3] + c * q[5] + d * q[7];
      out[k] = out[k - 1] + Math.hypot(x - px, y - py);
      px = x; py = y;
    }
    return out;
  }
  /** The parameter at a length along a segment, from its length table. */
  function paramAt(table, d) {
    if (d <= 0) return 0;
    if (d >= table[SAMPLES]) return 1;
    let k = 1;
    while (table[k] < d) k++;
    return (k - 1 + (d - table[k - 1]) / (table[k] - table[k - 1])) / SAMPLES;
  }
  /** The part of a cubic [x0, y0, x1, y1, x2, y2, x3, y3] after parameter t. */
  function after(q, t) {
    const l = (u, v) => u + (v - u) * t;
    const abx = l(q[0], q[2]), aby = l(q[1], q[3]), bcx = l(q[2], q[4]), bcy = l(q[3], q[5]), cdx = l(q[4], q[6]), cdy = l(q[5], q[7]);
    const abcx = l(abx, bcx), abcy = l(aby, bcy), bcdx = l(bcx, cdx), bcdy = l(bcy, cdy);
    return [l(abcx, bcdx), l(abcy, bcdy), bcdx, bcdy, cdx, cdy, q[6], q[7]];
  }
  /** The part of a cubic between parameters t0 and t1. */
  function between(q, t0, t1) {
    if (t0 > 0) q = after(q, t0);
    const t = t0 >= 1 ? 1 : (t1 - t0) / (1 - t0);
    if (t >= 1) return q;
    const r = after([q[6], q[7], q[4], q[5], q[2], q[3], q[0], q[1]], 1 - t);   // reversed: the part before t
    return [r[6], r[7], r[4], r[5], r[2], r[3], r[0], r[1]];
  }

  /** Trims a run of contours to start..end percent, turned by offset degrees, as lottie-web does. */
  function trim(contours, start, end, offset) {
    let o = (offset % 360) / 360;
    if (o < 0) o += 1;
    let s = Math.min(1, Math.max(0, start / 100)) + o, e = Math.min(1, Math.max(0, end / 100)) + o;
    if (s > e) [s, e] = [e, s];
    s = Math.round(s * 10000) * 0.0001; e = Math.round(e * 10000) * 0.0001;
    if (s === e) return [];
    if ((s === 0 && e === 1) || (s === 1 && e === 0)) return contours;
    const segs = [];
    let total = 0;
    contours.forEach((c, ci) => {
      for (let k = 2; k < c.p.length; k += 6) {
        const q = c.p.slice(k - 2, k + 6), table = lengths(q);
        segs.push({ ci, q, table, at: total, len: table[SAMPLES] });
        total += table[SAMPLES];
      }
    });
    const cut = (a, b) => {
      const out = [];
      let cur = null;
      for (const g of segs) {
        if (g.at + g.len < a || g.at > b) { cur = null; continue; }
        const whole = a <= g.at && b >= g.at + g.len;
        const q = whole ? g.q : between(g.q, paramAt(g.table, a - g.at), paramAt(g.table, b - g.at));
        if (!cur || cur.ci !== g.ci) { cur = { closed: false, p: [q[0], q[1]], whole: true, ci: g.ci }; out.push(cur); }
        cur.p.push(q[2], q[3], q[4], q[5], q[6], q[7]);
        if (!whole) cur.whole = false;
      }
      for (const c of out) {                    // a closed contour that survives whole stays closed
        const src = contours[c.ci];
        if (c.whole && src.closed && c.p.length === src.p.length) c.closed = true;
      }
      return out;
    };
    if (e <= 1) return cut(s * total, e * total);
    if (s >= 1) return cut((s - 1) * total, (e - 1) * total);
    const A = cut(s * total, total), B = cut(0, (e - 1) * total), last = contours[contours.length - 1];
    if (A.length && B.length && last && last.closed) {
      // across the start of a closed path the two pieces are one stroke
      const tail = A[A.length - 1], head = B.shift(), x = tail.p[tail.p.length - 2], y = tail.p[tail.p.length - 1];
      tail.closed = false;
      if (x !== head.p[0] || y !== head.p[1]) tail.p.push(x, y, head.p[0], head.p[1], head.p[0], head.p[1]);
      for (let k = 2; k < head.p.length; k++) tail.p.push(head.p[k]);
    }
    return A.concat(B);
  }

  function matrixOf(tr, tracks, f) {
    const p = value(tr.p, tracks, f), a = value(tr.a, tracks, f);
    const sc = value(tr.s, tracks, f), rot = value(tr.r, tracks, f)[0];
    return new DOMMatrix().translate(p[0], p[1]).rotate(rot).scale(sc[0] / 100, sc[1] / 100).translate(-a[0], -a[1]);
  }

  function drawNode(s, ctx, node, f, m, alpha) {
    if (node.group) {
      const a2 = alpha * value(node.tr.o, s.tracks, f)[0] / 100;
      if (a2 <= 0) return;
      const m2 = m.multiply(matrixOf(node.tr, s.tracks, f)), clip = node.tr.c.value;
      if (clip) {                               // children show only inside the clip rectangle
        ctx.save();
        ctx.setTransform(m2);
        ctx.beginPath();
        ctx.rect(clip[0], clip[1], clip[2], clip[3]);
        ctx.clip();
      }
      for (const c of node.children) drawNode(s, ctx, c, f, m2, a2);
      if (clip) ctx.restore();
      return;
    }
    const path2d = new Path2D();
    for (const g of node.geoms) traceGeom(s, path2d, g, f);
    ctx.setTransform(m);
    for (const u of node.uses) {
      const o = value(u.opacity, s.tracks, f)[0];
      if (o <= 0) continue;
      ctx.globalAlpha = Math.min(1, alpha * o / 100);
      const style = u.color ? cssColor(value(u.color, s.tracks, f), 1)
        : u.gradient ? gradientStyle(ctx, s, u.gradient, f) : paintStyle(ctx, s.paints[u.paint]);
      if (u.stroke) {
        const w = value(u.width, s.tracks, f)[0];
        if (w <= 0) continue;
        ctx.strokeStyle = style; ctx.lineWidth = w; ctx.lineCap = u.cap; ctx.lineJoin = u.join; ctx.miterLimit = u.miter;
        ctx.setLineDash(u.dashes || []);
        ctx.lineDashOffset = u.dashes ? u.dashOffset : 0;
        ctx.stroke(path2d);
      } else {
        ctx.fillStyle = style;
        ctx.fill(path2d, u.evenodd ? 'evenodd' : 'nonzero');
      }
    }
  }

  const cssColor = (c, a) => `rgba(${Math.round(c[0])},${Math.round(c[1])},${Math.round(c[2])},${a})`;

  /** Colour stops and opacity stops, interpolated separately, merged into the gradient's stops. */
  function addStops(g, stops, alphas) {
    const at = (list, x) => {                       // piecewise linear lookup in [pos, ...values]
      if (x <= list[0][0]) return list[0].slice(1);
      for (let k = 1; k < list.length; k++) {
        if (x <= list[k][0]) {
          const a = list[k - 1], b = list[k], u = b[0] === a[0] ? 0 : (x - a[0]) / (b[0] - a[0]);
          return a.slice(1).map((v, j) => v + (b[j + 1] - v) * u);
        }
      }
      return list[list.length - 1].slice(1);
    };
    if (!stops.length) return g;
    const positions = [...new Set(stops.map(x => x[0]).concat(alphas.map(x => x[0])))].sort((a, b) => a - b);
    for (const x of positions) g.addColorStop(Math.min(1, Math.max(0, x)), cssColor(at(stops, x), alphas.length ? at(alphas, x)[0] : 1));
    return g;
  }

  function makeGradient(ctx, type, s, e) {
    return type === 1 ? ctx.createLinearGradient(s[0], s[1], e[0], e[1])
      : ctx.createRadialGradient(s[0], s[1], 0, s[0], s[1], Math.hypot(e[0] - s[0], e[1] - s[1]));
  }

  function paintStyle(ctx, p) {
    if (p.type === 0) return `rgb(${p.color[0]},${p.color[1]},${p.color[2]})`;
    return addStops(makeGradient(ctx, p.type, p.s, p.e), p.stops, p.alphas);
  }

  function gradientStyle(ctx, s, g, f) {
    const grad = makeGradient(ctx, g.type, value(g.s, s.tracks, f), value(g.e, s.tracks, f));
    if (g.stopTrack === undefined) return addStops(grad, g.stops, g.alphas);
    const trk = s.tracks[g.stopTrack], v = g.out || (g.out = new Float64Array(trk.dims)), stops = [], alphas = [];
    evaluate(trk, f, v);
    for (let k = 0; k < g.n; k++) stops.push([v[4 * k], v[4 * k + 1] * 255, v[4 * k + 2] * 255, v[4 * k + 3] * 255]);
    for (let k = 4 * g.n; k + 1 < trk.dims; k += 2) alphas.push([v[k], v[k + 1]]);
    return addStops(grad, stops, alphas);
  }

  /** Plays a sticker on a canvas: the intro once, then the loop, sized to the canvas. */
  class AcsPlayer {
    constructor(canvas, sticker) { this.canvas = canvas; this.sticker = sticker; this.raf = 0; }
    play() {
      const ctx = this.canvas.getContext('2d'), start = performance.now();
      const tick = now => {
        ctx.setTransform(1, 0, 0, 1, 0, 0);
        ctx.clearRect(0, 0, this.canvas.width, this.canvas.height);
        this.sticker.draw(ctx, this.sticker.frameAt((now - start) / 1000), Math.min(this.canvas.width, this.canvas.height));
        this.raf = requestAnimationFrame(tick);
      };
      this.raf = requestAnimationFrame(tick);
      return this;
    }
    stop() { cancelAnimationFrame(this.raf); }
  }

  Object.assign(root, { AcsSticker, AcsLibrary, AcsPlayer });
})(typeof window !== 'undefined' ? window : globalThis);
