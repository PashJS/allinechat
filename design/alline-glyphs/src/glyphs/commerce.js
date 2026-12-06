/* Alline Glyphs — commerce: money, shopping, charts. */
(function (fn) {
  if (typeof module === 'object' && module.exports) module.exports = fn;
  else (self.AG_DEFS = self.AG_DEFS || []).push(fn);
})(function (AG) {
  'use strict';
  const { def, C } = AG;
  const { circle, ellipse, rect, crect, arc, line, pl, rpg, pt, tr, mirror } = AG.G;

  // ── Money ────────────────────────────────────────────────────────────────
  const DOLLAR_S = 'M16.4 7.9C15.9 6 14.2 4.8 12 4.8C9.2 4.8 7.3 6.3 7.3 8.4C7.3 10.6 9.2 11.6 12 12.2C15.2 12.9 17.2 13.9 17.2 16.2C17.2 18.4 15 19.6 12 19.6C9.4 19.6 7.4 18.4 6.9 16.2';
  def('dollarsign', { cat: 'commerce', tags: 'money price payment currency usd', f: false, enc: 'cs', es: 0.6, ec: C.green }, (k) => [k.s(DOLLAR_S), k.s(line(12, 2.6, 12, 21.4))]);
  def('eurosign', { cat: 'commerce', tags: 'money currency eur', f: false, enc: 'c', es: 0.6, ec: C.blue }, (k) => [
    k.s('M18 6.4C16.8 5 15 4.2 13.2 4.2C9.2 4.2 6.4 7.6 6.4 12C6.4 16.4 9.2 19.8 13.2 19.8C15 19.8 16.8 19 18 17.6'), k.s(line(3.8, 10.2, 13.2, 10.2)), k.s(line(3.8, 13.8, 12.6, 13.8)),
  ]);
  def('creditcard', { cat: 'commerce', tags: 'payment card bank pay', f: true }, (k) => {
    const card = rect(2, 4.8, 20, 14.4, 2.6);
    if (!k.fill) return [k.s(card), k.s(line(2, 9.4, 22, 9.4), k.w * 1.25), k.s(line(5.4, 15.4, 9.2, 15.4))];
    return [k.L(0, [k.sf(card)], [k.s(line(0, 9.4, 24, 9.4), k.w * 1.25), k.s(line(5.4, 15.4, 9.2, 15.4))])];
  });
  def('banknote', { cat: 'commerce', tags: 'money cash bill', f: true }, (k) =>
    k.solid([k.o(rect(2, 5.6, 20, 12.8, 2))], [k.s(circle(12, 12, 2.6)), k.dot(5.8, 12, 0.6 + k.w * 0.3), k.dot(18.2, 12, 0.6 + k.w * 0.3)], { innerLv: 0 }));
  def('wallet', { cat: 'commerce', tags: 'money pass cards', f: true }, (k) =>
    k.solid([k.o(rect(2.6, 6.2, 18.8, 14.4, 2.6)), k.s('M4.6 6.4L15.6 3.2C16.8 2.8 17.8 3.6 17.8 4.8V6.2')], [k.s(crect(17.8, 13.4, 5.4, 4.2, 1.4)), k.dot(17.4, 13.4, 0.55 + k.w * 0.2)], { innerLv: 0 }));

  // ── Shopping ─────────────────────────────────────────────────────────────
  const BASKET = 'M6.2 6.6H20.4C21 6.6 21.4 7.2 21.2 7.8L19.8 12.4C19.6 13 19.1 13.4 18.5 13.4H7.3';
  def('cart', { cat: 'commerce', tags: 'shopping buy store checkout', f: true, badge: ['plus', 'minus'], badgeAt: [18.2, 18.4] }, (k) => [
    k.s('M2.4 3.4H4.4C5 3.4 5.5 3.8 5.6 4.4L7.5 15.2C7.6 15.8 8.1 16.2 8.7 16.2H18.6'),
    k.fill ? k.sf(BASKET + 'Z') : k.s(BASKET),
    k.o(circle(9.4, 19.6, 1.45)), k.o(circle(17.4, 19.6, 1.45)),
  ]);
  def('bag', { cat: 'commerce', tags: 'shopping store purchase', f: true, badge: ['plus'], badgeAt: [18.2, 18.4] }, (k) =>
    [k.o(rect(3.8, 7.4, 16.4, 13.8, 2.6)), k.s('M8.4 10V6.4C8.4 4.2 10 2.6 12 2.6C14 2.6 15.6 4.2 15.6 6.4V10')].map((s, i) => (k.fill && i === 1 ? k.s(s.d) : s)));
  def('giftcard', { cat: 'commerce', tags: 'gift card voucher', f: true }, (k) =>
    k.solid([k.o(rect(2, 4.8, 20, 14.4, 2.6))], [k.s(line(8.4, 4.8, 8.4, 19.2)), k.s(line(2, 12.6, 22, 12.6)), k.s('M8.4 12.6C6.4 12.6 4.8 11.6 4.8 10.2C4.8 8.8 6.6 8.6 8.4 12.6C10.2 8.6 12 8.8 12 10.2C12 11.6 10.4 12.6 8.4 12.6')], { innerLv: 0 }));
  def('storefront', { cat: 'commerce', tags: 'store shop business market', f: true }, (k) => [
    k.o('M3.4 3.6H20.6L21.6 8.4C21.6 9.8 20.4 10.8 19 10.8C17.6 10.8 16.6 9.8 16.6 8.4C16.6 9.8 15.4 10.8 14 10.8C12.6 10.8 11.6 9.8 11.6 8.4V8.6C11.6 9.8 10.4 10.8 9 10.8C7.6 10.8 6.6 9.8 6.6 8.4C6.6 9.8 5.4 10.8 4 10.8C2.6 10.8 2.4 9.8 2.4 8.4Z'),
    k.s('M4 12.6V19C4 20.1 4.9 21 6 21H18C19.1 21 20 20.1 20 19V12.6'), k.f(rect(9.4, 14.6, 5.2, 6.4 + k.w / 2, [0.6, 0.6, 0, 0])),
  ]);

  // ── Charts ───────────────────────────────────────────────────────────────
  const CHART = [rect(3.2, 9.8, 3.8, 9, 1.2), rect(10.1, 7.6, 3.8, 11.2, 1.2), rect(17, 5.6, 3.8, 13.2, 1.2)];
  def('chart.bar', { cat: 'commerce', tags: 'stats analytics poll graph', f: true }, (k) => CHART.map(k.o));
  def('chart.pie', { cat: 'commerce', tags: 'stats share analytics graph', f: true }, (k) => [
    k.L(0, [k.o('M11.2 12.8V4A8.8 8.8 0 1 0 20 12.8Z')]),
    k.L(1, [k.o('M13.4 10.6V1.8A8.8 8.8 0 0 1 22.2 10.6Z')]),
  ]);
  def('chart.line.uptrend.xyaxis', { cat: 'commerce', tags: 'growth stats trend graph', f: false }, (k) => [
    k.L(1, [k.s(pl([3, 3.4], [3, 20.6], [21, 20.6]))]), k.L(0, [k.s(pl([6.6, 15.6], [10.6, 11], [14, 13.8], [20.2, 6.4]))]),
  ]);
});
