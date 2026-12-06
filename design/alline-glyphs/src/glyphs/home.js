/* Alline Glyphs — home & buildings. */
(function (fn) {
  if (typeof module === 'object' && module.exports) module.exports = fn;
  else (self.AG_DEFS = self.AG_DEFS || []).push(fn);
})(function (AG) {
  'use strict';
  const { def } = AG;
  const { rect, line } = AG.G;

  // House: eaves that overhang the walls, a chimney, and a solid door.
  // Drawn a step heavier than the base weight, as Apple's is.
  const ROOF = 'M2.8 11.6L10.95 4.6C11.55 4.1 12.45 4.1 13.05 4.6L21.2 11.6';
  const WALLS = 'M5.35 9.9V18C5.35 19.05 6.2 19.9 7.25 19.9H16.8C17.85 19.9 18.7 19.05 18.7 18V9.9';
  const BODY = 'M5 12.6L11.2 7.3C11.65 6.9 12.35 6.9 12.8 7.3L19 12.6V18.6C19 19.7 18.1 20.6 17 20.6H7C5.9 20.6 5 19.7 5 18.6Z';
  const CHIMNEY = line(17.7, 5.7, 17.7, 8.6);
  def('house', { cat: 'home', tags: 'home main start', f: true }, (k) => {
    const w = k.w * 1.15;
    if (!k.fill) return [k.s(ROOF, w), k.s(WALLS, w), k.s(CHIMNEY, w), k.f(rect(9.6, 13.8, 4.8, 6.1 + w / 2, [0.7, 0.7, 0, 0]))];
    return [k.L(0, [k.s(ROOF, w), k.s(CHIMNEY, w)]), k.L(0, [k.f(BODY)], [k.f(rect(9.6, 13.8, 4.8, 6, [0.7, 0.7, 0, 0]))])];
  });

  const { crect, circle, arc, pl } = AG.G;
  def('door.left.hand.closed', { cat: 'home', tags: 'door exit enter room', f: true }, (k) =>
    k.solid([k.o(rect(5.6, 2.8, 12.8, 18.4, [1.8, 1.8, 0.4, 0.4]))], [k.dot(15.2, 12.4, 0.75 + k.w * 0.25)], { innerLv: 0 }).concat([k.L(0, [k.s(line(3.2, 21.2, 20.8, 21.2))])]));
  def('bed.double', { cat: 'home', tags: 'sleep bedroom hotel night', f: true }, (k) => [
    k.L(0, [k.s(line(2.8, 5.2, 2.8, 19.8)), k.o(rect(2.8, 11.8, 18.4, 5.2, [0, 1.6, 0, 0])), k.s(line(21.2, 17, 21.2, 19.8))]),
    k.L(1, [k.o(rect(5, 8, 6.2, 3.8, 1.2)), k.o(rect(12.6, 8, 6.2, 3.8, 1.2))]),
  ]);
  // Sofa: a back cushion over a base whose arms and seat are one contour.
  const SOFA_BACK = 'M5.2 11.6V7.4C5.2 6.2 6.2 5.2 7.4 5.2H16.6C17.8 5.2 18.8 6.2 18.8 7.4V11.6';
  const SOFA_BASE = 'M4.6 9.6C3.4 9.6 2.4 10.6 2.4 11.8V16C2.4 17.2 3.4 18.2 4.6 18.2H19.4C20.6 18.2 21.6 17.2 21.6 16V11.8C21.6 10.6 20.6 9.6 19.4 9.6C18.2 9.6 17.2 10.6 17.2 11.8V13.4H6.8V11.8C6.8 10.6 5.8 9.6 4.6 9.6Z';
  def('sofa', { cat: 'home', tags: 'couch living room furniture', f: true }, (k) => [
    k.L(0, [k.fill ? k.sf(SOFA_BACK + 'Z') : k.s(SOFA_BACK)], k.fill ? [k.cut(k.sf(SOFA_BASE))] : []),
    k.L(0, [k.o(SOFA_BASE), k.s(line(5, 18.2, 5, 20.4)), k.s(line(19, 18.2, 19, 20.4))]),
  ]);
  def('building.2', { cat: 'home', tags: 'city company office business', f: true }, (k) => {
    const wins = [];
    for (const y of [8.4, 11.6, 14.8]) wins.push(k.s(line(6.6, y, 7.8, y), k.w * 0.85), k.s(line(10.2, y, 11.4, y), k.w * 0.85));
    for (const y of [12.6, 15.8]) wins.push(k.s(line(16.6, y, 17.8, y), k.w * 0.85));
    return k.solid([k.o(rect(3.8, 3.8, 11.2, 17.4, [1.4, 1.4, 0, 0])), k.o(rect(15, 9, 5.8, 12.2, [0, 1.4, 0, 0]))], wins, { innerLv: 1 });
  });
  def('building.columns', { cat: 'home', tags: 'bank government institution museum', f: true }, (k) => [
    k.o(AG.G.rpg([[12, 2.6], [21.4, 7.6], [2.6, 7.6]], [0.8, 0.8, 0.8])),
    k.L(1, [6, 10, 14, 18].map((x) => k.s(line(x, 10.2, x, 17.4)))),
    k.s(line(3.2, 20.4, 20.8, 20.4)),
  ]);
});