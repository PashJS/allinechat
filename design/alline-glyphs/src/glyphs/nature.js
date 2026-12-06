/* Alline Glyphs — nature, weather, globe. */
(function (fn) {
  if (typeof module === 'object' && module.exports) module.exports = fn;
  else (self.AG_DEFS = self.AG_DEFS || []).push(fn);
})(function (AG) {
  'use strict';
  const { def, C } = AG;
  const { circle, ellipse, rect, crect, arc, line, pl, rpg, pt, tr, mirror, rotate, sparkle, fmt } = AG.G;

  // ── Globe ────────────────────────────────────────────────────────────────
  // Meridian ellipse, centre line, equator, and two latitudes that bow toward it.
  const GLOBE_LINES = [ellipse(12, 12, 4.4, 9.45), line(12, 2.55, 12, 21.45), line(2.55, 12, 21.45, 12), 'M4.9 5.8Q12 9.4 19.1 5.8', 'M4.9 18.2Q12 14.6 19.1 18.2'];
  def('globe', { cat: 'nature', tags: 'world internet language web public', f: true }, (k) =>
    k.fill ? [k.L(0, [k.sf(circle(12, 12, 9.45))], GLOBE_LINES.map((d) => k.s(d, k.w * 0.75)))] : [k.s(circle(12, 12, 9.45))].concat(GLOBE_LINES.map((d) => k.s(d))));
  // The Americas: a coastline sweeping from the top-left of the ring down to a southern tip.
  const COAST = 'M5.3 5.1C5.2 7.6 6.6 9.4 8.4 10.9C9.4 11.7 9.2 12.6 8.9 13.4C8.6 14.4 9.6 15 10.6 15.6C11.6 16.2 11 17.2 11.2 18C11.4 19 12.6 19.2 13.4 18' +
    'C14.4 16.4 15.8 14.6 15.4 13.2C15.1 12.1 13.8 12.1 12.8 11.6C11.6 11 11.2 10.4 12 9.6C12.6 9 13.2 9.4 13.8 8.6C14.6 7.4 17 6.4 18.5 5.1';
  def('globe.americas', { cat: 'nature', tags: 'world earth public spaces community', f: true }, (k) => {
    const ring = k.s(circle(12, 12, 9.6));
    if (!k.fill) return [ring, k.s(COAST)];
    return [ring, k.sf(COAST + 'A9.6 9.6 0 0 0 5.3 5.1Z')];
  });

  // ── Lightning ────────────────────────────────────────────────────────────
  const BOLT = rpg([[14.7, 3], [12.5, 10.6], [17.6, 10.6], [9.3, 21.3], [11.5, 13.4], [6.4, 13.4]], [0.5, 0.35, 0.5, 0.5, 0.35, 0.5]);
  def('bolt', { cat: 'nature', tags: 'flash power energy lightning fast charge', f: true, slash: true, enc: 'c', es: 0.6, encFill: true, mc: C.yellow, ec: C.yellow }, (k) => [k.o(BOLT)]);

  // ── Sun & moon ───────────────────────────────────────────────────────────
  const rays = (k, cx, cy, r0, r1, n = 8) => Array.from({ length: n }, (_, i) => k.s(line(...pt(cx, cy, r0, (360 / n) * i), ...pt(cx, cy, r1, (360 / n) * i))));
  def('sun.max', { cat: 'nature', tags: 'brightness day light weather sunny', f: true, mc: C.yellow }, (k) => [k.L(0, [k.o(circle(12, 12, 4.1))]), k.L(1, rays(k, 12, 12, 6.9, 9.7))]);
  def('sun.min', { cat: 'nature', tags: 'brightness dim low', f: true, mc: C.yellow }, (k) => [k.L(0, [k.o(circle(12, 12, 4.1))]), k.L(1, Array.from({ length: 8 }, (_, i) => k.dot(...pt(12, 12, 7.8, i * 45), 0.6 + k.w * 0.3)))]);
  const MOON_ZZZ = 'M8.6 8C5.4 9.2 3.5 12 3.5 14.9C3.5 18.6 6.6 21.3 10.6 21.3C13.6 21.3 16.2 19.8 17.6 17.6C12.6 18.4 8.4 14.8 8.6 8Z';
  const MOON = tr(MOON_ZZZ, 1.28, 1.86, -3.39);
  def('moon', { cat: 'nature', tags: 'night dark mode sleep', f: true, mc: C.indigo }, (k) => [k.o(MOON)]);
  def('moon.zzz', { cat: 'nature', tags: 'sleep do not disturb night quiet', f: true, mc: C.indigo }, (k) => [
    k.L(0, [k.o(MOON_ZZZ)]),
    k.L(1, [pl([12.6, 3], [15.6, 3], [12.6, 6.6], [15.6, 6.6]), pl([17.6, 8.3], [20, 8.3], [17.6, 11.1], [20, 11.1]), pl([13.6, 10.8], [15.6, 10.8], [13.6, 13], [15.6, 13])].map((d) => k.s(d, k.w * 0.82))),
  ]);
  def('moon.stars', { cat: 'nature', tags: 'night sleep evening', f: true, mc: C.indigo }, (k) => [
    k.L(0, [k.o(tr(MOON_ZZZ, 1.08, 0, -1.4))]),
    k.L(1, [k.o(sparkle(17.4, 5.6, 2.6)), k.o(sparkle(13.6, 10.4, 1.6))]),
  ]);

  // ── Clouds ───────────────────────────────────────────────────────────────
  // CLOUD sits high, leaving room underneath for rain, snow or a bolt.
  const CLOUD = 'M6 15.6C4.2 15.6 2.9 14.4 2.9 12.8C2.9 11.2 4.1 10.1 5.6 10C5.6 7.9 7 6.5 8.8 6.5C9.3 6.5 9.7 6.6 10.1 6.8' +
    'C11 5 12.6 3.8 14.6 3.8C17.4 3.8 19.6 6 19.6 9V10C20.8 10.3 21.6 11.5 21.6 12.8C21.6 14.4 20.4 15.6 18.8 15.6Z';
  const CLOUD_MID = tr(CLOUD, 1, 0, 2.3);
  def('cloud', { cat: 'nature', tags: 'weather sky icloud storage sync', f: true, mc: C.cloud, slash: true }, (k) => [k.o(CLOUD_MID)]);
  const cloudOver = (name, tags, under, mcUnder) =>
    def(name, { cat: 'nature', tags, f: true }, (k) => [k.L(0, [k.o(CLOUD)], [], { mc: C.cloud }), k.L(1, under(k), [], { mc: mcUnder })]);
  cloudOver('cloud.rain', 'weather rain rainy wet', (k) => [[8, 18, 7, 21], [12, 18, 11, 21], [16, 18, 15, 21]].map((c) => k.s(line(...c))), C.blue);
  cloudOver('cloud.drizzle', 'weather drizzle light rain', (k) => [[7.6, 18.4], [11.6, 18.4], [15.6, 18.4], [9.6, 21], [13.6, 21]].map(([x, y]) => k.dot(x, y, 0.6 + k.w * 0.3)), C.blue);
  cloudOver('cloud.snow', 'weather snow cold winter', (k) => [[7.6, 18.6], [12, 18.6], [16.4, 18.6], [9.8, 21.4], [14.2, 21.4]].map(([x, y]) => k.dot(x, y, 0.65 + k.w * 0.3)), C.cyan);
  def('cloud.bolt', { cat: 'nature', tags: 'weather storm thunder lightning', f: true }, (k) => {
    const bolt = tr(BOLT, 0.5, 0.4, 5.6);
    return [k.L(0, [k.o(CLOUD)], [k.cut(k.sf(bolt, k.w * 0.4))], { mc: C.cloud }), k.L(1, [k.sf(bolt, k.w * 0.4)], [], { mc: C.yellow })];
  });
  def('cloud.sun', { cat: 'nature', tags: 'weather partly cloudy', f: true }, (k) => {
    const cloud = tr(CLOUD, 0.86, 2.4, 4.6);
    return [k.L(1, [k.o(circle(8.6, 8.6, 3.4))].concat(rays(k, 8.6, 8.6, 5.6, 7.4).filter((_, i) => [0, 5, 6, 7].includes(i))), [k.cut(k.sf(cloud))], { mc: C.yellow }), k.L(0, [k.o(cloud)], [], { mc: C.cloud })];
  });
  def('cloud.moon', { cat: 'nature', tags: 'weather night cloudy', f: true }, (k) => {
    const cloud = tr(CLOUD, 0.86, 2.4, 4.6);
    return [k.L(1, [k.o(tr(MOON_ZZZ, 0.62, -2.8, -4.4))], [k.cut(k.sf(cloud))], { mc: C.indigo }), k.L(0, [k.o(cloud)], [], { mc: C.cloud })];
  });
  def('cloud.arrow.up', { cat: 'nature', tags: 'upload backup icloud sync', f: false }, (k) => [
    k.s('M10.2 16.2H6C4.2 16.2 2.9 15 2.9 13.4C2.9 11.8 4.1 10.7 5.6 10.6C5.6 8.5 7 7.1 8.8 7.1C9.3 7.1 9.7 7.2 10.1 7.4C11 5.6 12.6 4.4 14.6 4.4C17.4 4.4 19.6 6.6 19.6 9.6V10.6C20.8 10.9 21.6 12.1 21.6 13.4C21.6 15 20.4 16.2 18.8 16.2H13.8'),
    k.s(line(12, 20.8, 12, 9.8)), k.s(pl([9.3, 12.5], [12, 9.8], [14.7, 12.5])),
  ]);
  def('cloud.arrow.down', { cat: 'nature', tags: 'download restore', f: false }, (k) => [
    k.s('M10.2 16.2H6C4.2 16.2 2.9 15 2.9 13.4C2.9 11.8 4.1 10.7 5.6 10.6C5.6 8.5 7 7.1 8.8 7.1C9.3 7.1 9.7 7.2 10.1 7.4C11 5.6 12.6 4.4 14.6 4.4C17.4 4.4 19.6 6.6 19.6 9.6V10.6C20.8 10.9 21.6 12.1 21.6 13.4C21.6 15 20.4 16.2 18.8 16.2H13.8'),
    k.s(line(12, 9.8, 12, 20.8)), k.s(pl([9.3, 18.1], [12, 20.8], [14.7, 18.1])),
  ]);

  // ── Elements ─────────────────────────────────────────────────────────────
  def('snowflake', { cat: 'nature', tags: 'cold winter freeze snow', f: false, mc: C.cyan }, (k) => {
    const out = [];
    for (const a of [0, 60, 120, 180, 240, 300]) {
      out.push(k.s(line(12, 12, ...pt(12, 12, 9.4, a))));
      const tip = pt(12, 12, 6.6, a);
      out.push(k.s(pl(pt(...tip, 2.4, a - 50), tip, pt(...tip, 2.4, a + 50))));
    }
    return out;
  });
  def('wind', { cat: 'nature', tags: 'weather breeze air', f: false }, (k) => [
    k.s('M3 9.4H14.6C16.4 9.4 17.6 8.2 17.6 6.6C17.6 5 16.4 3.8 14.8 3.8C13.4 3.8 12.4 4.8 12.2 6'),
    k.s('M3 13.4H18.6C20.4 13.4 21.4 14.6 21.4 16.2C21.4 17.8 20.2 18.8 18.8 18.8C17.4 18.8 16.4 17.8 16.2 16.6'),
    k.s(line(3, 17.4, 10.4, 17.4)),
  ]);
  const DROP = 'M12 2.8C12 2.8 5.2 10.2 5.2 14.6C5.2 18.4 8.2 21.2 12 21.2C15.8 21.2 18.8 18.4 18.8 14.6C18.8 10.2 12 2.8 12 2.8Z';
  def('drop', { cat: 'nature', tags: 'water liquid humidity', f: true, mc: C.blue, slash: true }, (k) => [k.o(DROP)]);
  const FLAME = 'M12 21.2C8 21.2 5.4 18.4 5.4 14.8C5.4 10.8 8.6 8.4 9.6 3.6C12.4 5.2 13.4 7.6 13.2 10C14.2 9.4 15 8.4 15.2 7.2C17.4 9 18.6 11.8 18.6 14.8C18.6 18.4 16 21.2 12 21.2Z';
  def('flame', { cat: 'nature', tags: 'fire hot trending streak', f: true, mc: C.orange }, (k) => [k.o(FLAME)]);
  const LEAF = 'M5.6 18.4C5.2 10.8 10.2 4.4 20.4 3.6C20.4 13.6 14.6 19.2 5.6 18.4Z';
  def('leaf', { cat: 'nature', tags: 'eco green plant nature', f: true, mc: C.leaf }, (k) =>
    k.solid([k.o(LEAF)], [k.s('M3.6 20.4C7.4 15.8 10.8 12.4 15.6 8.4')], { innerLv: 0 }));
  def('thermometer', { cat: 'nature', tags: 'temperature heat weather', f: false }, (k) => [
    k.u([crect(12, 9, 4.4, 13.2, 2.2), circle(12, 17.4, 3.7)]),
    k.L(0, [k.s(line(12, 9, 12, 16.4), k.w * 0.9), k.dot(12, 17.4, 1.3 + k.w * 0.3)], [], { mc: C.red }),
  ]);
  const CANOPY = 'M2.6 12C2.6 6.8 6.8 3 12 3C17.2 3 21.4 6.8 21.4 12C20.6 11 19.6 10.6 18.6 10.6C17.4 10.6 16.2 11.2 15.4 12C14.6 11.2 13.4 10.6 12 10.6C10.6 10.6 9.4 11.2 8.6 12C7.8 11.2 6.6 10.6 5.4 10.6C4.4 10.6 3.4 11 2.6 12Z';
  def('umbrella', { cat: 'nature', tags: 'rain weather protection insurance', f: true }, (k) =>
    [k.o(CANOPY), k.s('M12 10.6V18.8C12 20.2 13 21.2 14.4 21.2C15.8 21.2 16.8 20.2 16.8 18.8')]);
  def('rainbow', { cat: 'nature', tags: 'pride color spectrum', f: false }, (k) => [
    k.L(0, [k.s(arc(12, 18, 9.6, 270, 450))], [], { mc: C.red }),
    k.L(1, [k.s(arc(12, 18, 6.8, 270, 450))], [], { mc: C.yellow }),
    k.L(2, [k.s(arc(12, 18, 4, 270, 450))], [], { mc: C.blue }),
  ]);

  // ── Landscape & life ─────────────────────────────────────────────────────
  def('mountain.2', { cat: 'nature', tags: 'landscape outdoors hike', f: true }, (k) =>
    [k.o(rpg([[1.8, 19.4], [8.6, 8.2], [11.6, 12.8], [14.8, 5.8], [22.2, 19.4]], [0.8, 1.2, 0.8, 1.2, 0.8]))]);
  def('tree', { cat: 'nature', tags: 'nature park plant outdoors', f: true, mc: C.leaf }, (k) => [
    k.L(0, [k.u([circle(12, 8.6, 5.6), circle(7.4, 12.4, 3.6), circle(16.6, 12.4, 3.6)])]),
    k.L(1, [k.s(line(12, 13.4, 12, 21.4))], [], { mc: C.brown }),
  ]);
  const TOES = [[5.9, 10.6, 1.9, 2.4, -22], [9.7, 5.9, 2, 2.6, -8], [14.3, 5.9, 2, 2.6, 8], [18.1, 10.6, 1.9, 2.4, 22]];
  const PAD = 'M12 11.6C9.4 11.6 6.4 15.6 6.4 18C6.4 19.8 7.6 20.8 9.2 20.8C10.4 20.8 11 20.2 12 20.2C13 20.2 13.6 20.8 14.8 20.8C16.4 20.8 17.6 19.8 17.6 18C17.6 15.6 14.6 11.6 12 11.6Z';
  def('pawprint', { cat: 'nature', tags: 'pet dog cat animal', f: true }, (k) =>
    TOES.map(([x, y, rx, ry, a]) => k.o(rotate(ellipse(x, y, rx, ry), a, x, y))).concat([k.o(PAD)]));
});
