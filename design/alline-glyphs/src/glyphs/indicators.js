/* Alline Glyphs — indicators, math and shapes. */
(function (fn) {
  if (typeof module === 'object' && module.exports) module.exports = fn;
  else (self.AG_DEFS = self.AG_DEFS || []).push(fn);
})(function (AG) {
  'use strict';
  const { def, C } = AG;
  const { circle, crect, arc, line, pl, rpg, pt, star, ngon, sparkle, dotR } = AG.G;

  // ── Marks ────────────────────────────────────────────────────────────────
  const CHECK = AG.G.check(12, 12, 14);
  def('checkmark', { cat: 'indicators', tags: 'done ok tick yes confirm', enc: 'cs', ec: C.green, es: 0.55, ed: [0, 0.25] },
    (k) => [k.s(CHECK)]);
  def('xmark', { cat: 'indicators', tags: 'close cancel dismiss delete x', enc: 'cs', ec: C.gray, es: 0.6 },
    (k) => [k.s(line(5.6, 5.6, 18.4, 18.4)), k.s(line(18.4, 5.6, 5.6, 18.4))]);
  def('plus', { cat: 'math', tags: 'add new create', enc: 'cs', ec: C.green, es: 0.62 },
    (k) => [k.s(line(12, 4.4, 12, 19.6)), k.s(line(4.4, 12, 19.6, 12))]);
  def('minus', { cat: 'math', tags: 'remove subtract', enc: 'cs', ec: C.red, es: 0.62 },
    (k) => [k.s(line(4.4, 12, 19.6, 12))]);
  def('multiply', { cat: 'math', tags: 'times x', enc: 'cs', es: 0.7 },
    (k) => [k.s(line(6.6, 6.6, 17.4, 17.4)), k.s(line(17.4, 6.6, 6.6, 17.4))]);
  def('divide', { cat: 'math', tags: 'division', enc: 'cs', es: 0.66 },
    (k) => [k.s(line(4.8, 12, 19.2, 12)), k.dot(12, 6.4, dotR(k.w)), k.dot(12, 17.6, dotR(k.w))]);
  def('equal', { cat: 'math', tags: 'equals same', enc: 'cs', es: 0.66 },
    (k) => [k.s(line(5, 8.9, 19, 8.9)), k.s(line(5, 15.1, 19, 15.1))]);
  def('plus.forwardslash.minus', { cat: 'math', tags: 'plusminus toggle sign' },
    (k) => [k.s(line(4, 7.6, 11, 7.6)), k.s(line(7.5, 4.1, 7.5, 11.1)), k.s(line(13, 16.4, 20, 16.4)), k.s(line(17.6, 4.2, 6.4, 19.8))]);
  def('percent', { cat: 'math', tags: 'percentage discount', enc: 'cs', es: 0.62 },
    (k) => [k.s(line(18.2, 5.2, 5.8, 18.8)), k.o(circle(7.4, 7.4, 2.5)), k.o(circle(16.6, 16.6, 2.5))]);
  def('number', { cat: 'math', tags: 'hash hashtag pound channel', enc: 'cs', es: 0.62 },
    (k) => [k.s(line(10, 4.2, 8, 19.8)), k.s(line(16, 4.2, 14, 19.8)), k.s(line(4.9, 9, 19.6, 9)), k.s(line(4.4, 15, 19.1, 15))]);
  def('at', { cat: 'math', tags: 'mention email address', enc: 'c', es: 0.66 },
    (k) => [k.s(circle(12, 12, 3.7)), k.s('M15.7 8.4V13.5A2.6 2.6 0 0 0 20.9 13.5V12A8.9 8.9 0 1 0 17.4 19.1')]);
  def('asterisk', { cat: 'math', tags: 'star required wildcard', enc: 'cs', es: 0.66 },
    (k) => [0, 60, 120].map((a) => k.s(line(...pt(12, 12, 8, a), ...pt(12, 12, 8, a + 180)))));
  def('infinity', { cat: 'math', tags: 'forever loop endless', enc: 'c', es: 0.62 },
    (k) => [k.s('M12 12C10 9 8.8 7.9 6.9 7.9C4.6 7.9 2.8 9.7 2.8 12C2.8 14.3 4.6 16.1 6.9 16.1C8.8 16.1 10 15 12 12C14 9 15.2 7.9 17.1 7.9C19.4 7.9 21.2 9.7 21.2 12C21.2 14.3 19.4 16.1 17.1 16.1C15.2 16.1 14 15 12 12Z')]);
  def('lessthan', { cat: 'math', tags: 'less smaller', enc: 'c', es: 0.62 }, (k) => [k.s(pl([17.4, 5.2], [6.6, 12], [17.4, 18.8]))]);
  def('greaterthan', { cat: 'math', tags: 'greater bigger', enc: 'c', es: 0.62 }, (k) => [k.s(pl([6.6, 5.2], [17.4, 12], [6.6, 18.8]))]);

  def('exclamationmark', { cat: 'indicators', tags: 'warning alert important attention', enc: 'cs', ec: C.orange, es: 0.58 },
    (k) => [k.s(line(12, 4.3, 12, 14.4)), k.dot(12, 19.3, dotR(k.w))]);
  const QMARK = arc(12, 8.3, 4.1, 282, 525) + 'Q12 12.54 12 13.7L12 14.5';
  def('questionmark', { cat: 'indicators', tags: 'help question unknown support faq', enc: 'cs', ec: C.blue, es: 0.58 },
    (k) => [k.s(QMARK), k.dot(12, 19.3, dotR(k.w))]);
  def('info', { cat: 'indicators', tags: 'information about details', enc: 'cs', ec: C.blue, es: 0.6 },
    (k) => [k.dot(12, 5.9, dotR(k.w) * 1.05), k.s(pl([9.8, 10.2], [12, 10.2], [12, 18.6])), k.s(line(9.4, 18.6, 14.6, 18.6))]);
  def('ellipsis', { cat: 'indicators', tags: 'more menu options overflow dots', enc: 'cs', es: 0.6 },
    (k) => [4.9, 12, 19.1].map((x) => k.dot(x, 12, 0.75 + 0.67 * k.w)));

  def('nosign', { cat: 'indicators', tags: 'block ban prohibited forbidden stop', mc: C.red },
    (k) => [k.s(circle(12, 12, 9.6)), k.s(line(...pt(12, 12, 9.6, 315), ...pt(12, 12, 9.6, 135)))]);

  const TRI = [[12, 3.3], [21.5, 19.7], [2.5, 19.7]];
  def('exclamationmark.triangle', { cat: 'indicators', tags: 'warning alert caution danger', f: true },
    (k) => k.solid([k.o(rpg(TRI, 2.6))], [k.s(line(12, 9.3, 12, 13.8)), k.dot(12, 16.8, dotR(k.w) * 0.95)],
      { mc: C.yellow, knockMc: C.black, innerLv: 0, layered: true }));
  const OCT = rpg(ngon(12, 12, 10, 8, 22.5), 1.7);
  def('exclamationmark.octagon', { cat: 'indicators', tags: 'stop error alert', f: true },
    (k) => k.solid([k.o(OCT)], [k.s(line(12, 6.9, 12, 13.3)), k.dot(12, 17, dotR(k.w) * 0.95)], { mc: C.red, innerLv: 0, layered: true }));
  def('xmark.octagon', { cat: 'indicators', tags: 'stop error close', f: true },
    (k) => k.solid([k.o(OCT)], [k.s(line(8.6, 8.6, 15.4, 15.4)), k.s(line(15.4, 8.6, 8.6, 15.4))], { mc: C.red, innerLv: 0, layered: true }));

  // ── Shapes ───────────────────────────────────────────────────────────────
  def('circle', { cat: 'shapes', tags: 'round dot ring', f: true }, (k) => [k.o(circle(12, 12, 9.6))]);
  def('circle.lefthalf.filled', { cat: 'shapes', tags: 'appearance dark mode contrast theme' },
    (k) => [k.s(circle(12, 12, 9.6)), k.L(0, [k.f('M12 2.4A9.6 9.6 0 0 0 12 21.6Z')])]);
  def('circle.dashed', { cat: 'shapes', tags: 'dotted outline empty' },
    (k) => Array.from({ length: 12 }, (_, i) => k.s(arc(12, 12, 9.6, i * 30 + 6, i * 30 + 18))));
  def('largecircle.fill.circle', { cat: 'shapes', tags: 'radio selected option' },
    (k) => [k.L(1, [k.s(circle(12, 12, 9.6))]), k.L(0, [k.f(circle(12, 12, 5.4))])]);
  def('square', { cat: 'shapes', tags: 'box rectangle', f: true }, (k) => [k.o(crect(12, 12, 18, 18, 3.8))]);
  def('app', { cat: 'shapes', tags: 'application rounded square squircle', f: true, badge: ['dot'], dotAt: [18.6, 5.4] },
    (k) => [k.o(crect(12, 12, 18.4, 18.4, 5.6))]);
  def('rectangle', { cat: 'shapes', tags: 'box wide', f: true }, (k) => [k.o(crect(12, 12, 20, 13.6, 3.2))]);
  def('rectangle.portrait', { cat: 'shapes', tags: 'box tall card', f: true }, (k) => [k.o(crect(12, 12, 13.6, 20, 3.2))]);
  def('capsule', { cat: 'shapes', tags: 'pill rounded', f: true }, (k) => [k.o(crect(12, 12, 20.4, 11, 5.5))]);
  def('triangle', { cat: 'shapes', tags: 'delta', f: true }, (k) => [k.o(rpg(TRI, 2.6))]);
  def('diamond', { cat: 'shapes', tags: 'rhombus', f: true }, (k) => [k.o(rpg([[12, 2.4], [21.6, 12], [12, 21.6], [2.4, 12]], 2.4))]);
  def('hexagon', { cat: 'shapes', tags: 'polygon', f: true }, (k) => [k.o(rpg(ngon(12, 12, 10, 6, 0), 2))]);
  def('octagon', { cat: 'shapes', tags: 'stop polygon', f: true }, (k) => [k.o(OCT)]);
  def('pentagon', { cat: 'shapes', tags: 'polygon', f: true }, (k) => [k.o(rpg(ngon(12, 12.6, 10, 5, 0), 2))]);

  const SEAL = rpg(star(12, 12, 10.2, 8.5, 12, 0), Array.from({ length: 24 }, (_, i) => (i % 2 ? 1.3 : 1.9)));
  def('seal', { cat: 'shapes', tags: 'badge rosette', f: true }, (k) => [k.o(SEAL)]);
  def('checkmark.seal', { cat: 'indicators', tags: 'verified approved official badge', f: true },
    (k) => k.solid([k.o(SEAL)], [k.s(AG.G.check(12, 12.2, 7.6))], { mc: C.blue, innerLv: 0, layered: true }));

  const HEART = 'M12 19.6C9.3 17.6 3.2 13.6 3.2 8.9C3.2 6.1 5.3 4.2 7.7 4.2C9.6 4.2 11.1 5.3 12 6.9C12.9 5.3 14.4 4.2 16.3 4.2C18.7 4.2 20.8 6.1 20.8 8.9C20.8 13.6 14.7 17.6 12 19.6Z';
  def('heart', { cat: 'shapes', tags: 'love like favorite health', f: true, mc: C.pink, enc: 'cs', es: 0.6, ed: [0, 0.4], encFill: true, ec: C.pink, slash: true },
    (k) => [k.o(HEART)]);
  // A true pentagram star (inner radius 0.382 of outer), so the shoulders run level.
  const STAR = rpg(star(12, 12.5, 9.7, 3.7, 5, 0), Array.from({ length: 10 }, (_, i) => (i % 2 ? 0.25 : 0.55)));
  def('star', { cat: 'shapes', tags: 'favorite rating bookmark', f: true, mc: C.yellow, enc: 'cs', es: 0.6, encFill: true, ec: C.yellow, slash: true },
    (k) => [k.o(STAR)]);
  def('star.leadinghalf.filled', { cat: 'shapes', tags: 'rating half', mc: C.yellow },
    (k) => [k.s(STAR), k.L(0, [k.sf(STAR)], [k.f('M12 0H26V26H12Z')], { mc: C.yellow })]);
  def('sparkle', { cat: 'shapes', tags: 'shine new magic ai', f: true, mc: C.yellow }, (k) => [k.o(sparkle(12, 12, 9.4))]);
  def('sparkles', { cat: 'shapes', tags: 'magic ai new shine clean auto', f: true, mc: C.yellow },
    (k) => [k.L(0, [k.o(sparkle(13.7, 13.6, 7.5))]), k.L(1, [k.o(sparkle(5.6, 5.8, 3.3)), k.o(sparkle(5.4, 18.6, 2.1))])]);

  def('circle.grid.3x3', { cat: 'shapes', tags: 'dialpad keypad grid dots', f: true },
    (k) => [5, 12, 19].flatMap((y) => [5, 12, 19].map((x) => k.o(circle(x, y, Math.max(0.5, 2.75 - k.w / 2))))));
  def('circle.grid.2x2', { cat: 'shapes', tags: 'grid apps dots', f: true },
    (k) => [7.4, 16.6].flatMap((y) => [7.4, 16.6].map((x) => k.o(circle(x, y, 3.3)))));
  def('square.grid.2x2', { cat: 'shapes', tags: 'grid apps widgets', f: true },
    (k) => { const a = Math.max(1, 8.4 - k.w); return [[7.1, 7.1], [16.9, 7.1], [7.1, 16.9], [16.9, 16.9]].map(([x, y]) => k.o(AG.G.crect(x, y, a, a, Math.min(2, a / 2)))); });
  def('square.grid.3x3', { cat: 'shapes', tags: 'grid apps gallery', f: true },
    (k) => { const a = Math.max(0.6, 5.3 - k.w); return [5.4, 12, 18.6].flatMap((y) => [5.4, 12, 18.6].map((x) => k.o(AG.G.crect(x, y, a, a, Math.min(1.1, a / 2))))); });
});
