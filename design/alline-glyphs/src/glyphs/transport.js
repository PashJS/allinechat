/* Alline Glyphs — transport & places. */
(function (fn) {
  if (typeof module === 'object' && module.exports) module.exports = fn;
  else (self.AG_DEFS = self.AG_DEFS || []).push(fn);
})(function (AG) {
  'use strict';
  const { def, C } = AG;
  const { circle, ellipse, rect, crect, arc, line, pl, rpg, pt, tr, mirror, rotate } = AG.G;

  // ── Location ─────────────────────────────────────────────────────────────
  const ARROW = rpg([[20.6, 3.5], [12.4, 20.4], [11.95, 12.05], [3.6, 11.6]], [1.2, 1.4, 0.4, 1.4]);
  def('location', { cat: 'transport', tags: 'gps navigation current position share', f: true, slash: [3, 3.4, 21, 21], enc: 'cs', es: 0.58, ed: [-0.2, 0.2], encFill: true, mc: C.blue, ec: C.blue }, (k) => [k.o(ARROW)]);
  def('mappin', { cat: 'transport', tags: 'place pin map location marker', f: true, mc: C.red }, (k) =>
    k.solid([k.o(circle(12, 7.6, 4.6))], [], {}).concat([k.s(line(12, 12.2 + (k.fill ? 0 : 0), 12, 21.2))]));
  def('mappin.and.ellipse', { cat: 'transport', tags: 'place location check in', f: true, mc: C.red }, (k) => [
    k.L(0, [k.o(circle(12, 6.6, 4.2)), k.s(line(12, 10.8, 12, 17.6))]),
    k.L(1, [k.s(ellipse(12, 17.8, 8, 3))], [k.cut(k.s(line(12, 10.8, 12, 17.6)))], { mc: C.gray }),
  ]);
  const DROP = 'M12 21.4C12 21.4 4.8 14.6 4.8 9.6C4.8 5.6 8 2.6 12 2.6C16 2.6 19.2 5.6 19.2 9.6C19.2 14.6 12 21.4 12 21.4Z';
  def('mappin.circle', { cat: 'transport', tags: 'place marker map', f: true, mc: C.red }, (k) =>
    k.solid([k.o(DROP)], [k.o(circle(12, 9.6, 2.6))], { innerLv: 0 }));
  def('map', { cat: 'transport', tags: 'maps directions navigation', f: true }, (k) =>
    k.solid([k.o('M2.8 5.8L8.6 3.6L15.4 6L21.2 3.8V18.2L15.4 20.4L8.6 18L2.8 20.2Z')], [k.s(line(8.6, 3.6, 8.6, 18)), k.s(line(15.4, 6, 15.4, 20.4))], { innerLv: 0 }));
  def('signpost.right', { cat: 'transport', tags: 'direction sign way', f: true }, (k) =>
    [k.s(line(10.4, 9.2, 10.4, 21.4)), k.o(rpg([[4, 3.2], [16.8, 3.2], [20.2, 6.1], [16.8, 9], [4, 9]], [1, 0.6, 0.6, 0.6, 1]))]);

  // ── Vehicles ─────────────────────────────────────────────────────────────
  const CAR_BODY = rect(2.6, 11, 18.8, 6.8, 2.4);
  const CAR_CABIN = 'M4.8 11.2L6.4 6.8C6.8 5.6 7.8 4.8 9 4.8H15C16.2 4.8 17.2 5.6 17.6 6.8L19.2 11.2Z';
  def('car', { cat: 'transport', tags: 'drive vehicle ride taxi', f: true }, (k) => {
    const wheels = [k.o(rect(4.2, 17.8, 3.6, 2.8, [0, 0, 1.2, 1.2])), k.o(rect(16.2, 17.8, 3.6, 2.8, [0, 0, 1.2, 1.2]))];
    const lamps = [k.dot(6.6, 14.4, 0.8 + k.w * 0.2), k.dot(17.4, 14.4, 0.8 + k.w * 0.2)];
    if (!k.fill) return [k.u([CAR_BODY, CAR_CABIN])].concat(lamps, wheels);
    return [k.L(0, k.u([CAR_BODY, CAR_CABIN]).add.concat(wheels), lamps.concat([k.s(line(5, 11.2, 19, 11.2), k.w * 0.6)]))];
  });
  def('bus', { cat: 'transport', tags: 'transit public transport', f: true }, (k) =>
    k.solid([k.o(rect(4, 2.6, 16, 16.2, 3)), k.o(rect(5.6, 18.8, 3, 2.6, [0, 0, 1, 1])), k.o(rect(15.4, 18.8, 3, 2.6, [0, 0, 1, 1]))],
      [k.s(line(4, 11.2, 20, 11.2)), k.dot(7.6, 15, 0.8 + k.w * 0.2), k.dot(16.4, 15, 0.8 + k.w * 0.2), k.s(line(8.6, 5.6, 15.4, 5.6), k.w * 0.8)], { innerLv: 0 }));
  def('airplane', { cat: 'transport', tags: 'flight travel trip plane', f: true }, (k) => [
    k.u([crect(12.6, 12, 18.2, 2.8, 1.4), rpg([[9.4, 11], [7, 3.2], [8.8, 3.2], [14.6, 11]], 0.7), rpg([[9.4, 13], [7, 20.8], [8.8, 20.8], [14.6, 13]], 0.7), rpg([[3.8, 11], [3, 7.6], [4.2, 7.6], [6.6, 11]], 0.4), rpg([[3.8, 13], [3, 16.4], [4.2, 16.4], [6.6, 13]], 0.4)]),
  ]);
  def('bicycle', { cat: 'transport', tags: 'bike cycle ride', f: false }, (k) => [
    k.s(circle(5.6, 15.6, 4)), k.s(circle(18.4, 15.6, 4)),
    k.s(pl([5.6, 15.6], [9.2, 8.6], [15.4, 8.6], [18.4, 15.6])), k.s(pl([9.2, 8.6], [12, 15.6], [15.4, 8.6])),
    k.s(line(7.6, 6.4, 10.6, 6.4)), k.s(pl([15.4, 8.6], [14.6, 5.4], [16.8, 5.4])),
  ]);
});
