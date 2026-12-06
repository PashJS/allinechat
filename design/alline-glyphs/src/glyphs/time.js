/* Alline Glyphs — time: clocks, timers, calendars. */
(function (fn) {
  if (typeof module === 'object' && module.exports) module.exports = fn;
  else (self.AG_DEFS = self.AG_DEFS || []).push(fn);
})(function (AG) {
  'use strict';
  const { def, alias, C } = AG;
  const { circle, rect, crect, arc, line, pl, rpg, pt, tr, mirror, fmt } = AG.G;

  const HANDS = pl([12, 6.3], [12, 12.4], [7.7, 12.4]);
  def('clock', { cat: 'time', tags: 'time hour schedule history recent', f: true, badge: ['checkmark', 'exclamationmark'], badgeAt: [18.2, 18.2] }, (k) =>
    k.fill ? [k.L(0, [k.f(circle(12, 12, 9.6 + k.fw / 2))], [k.s(HANDS)])] : [k.L(1, [k.s(circle(12, 12, 9.6))]), k.L(0, [k.s(HANDS)])]);

  // Stopwatch: a dial with a crown on top, a side button, and a hand.
  def('stopwatch', { cat: 'time', tags: 'timer countdown duration', f: true }, (k) => {
    const crown = k.s(line(12, 2.3, 12, 4.2), k.w * 1.1), btn = k.s(line(17.9, 6.5, 19.2, 5.2), k.w * 1.1);
    const hand = [k.s(line(12, 8.1, 12, 12.3), k.w * 0.95), k.dot(12, 13.3, 1.15 + k.w * 0.25)];
    if (!k.fill) return [k.L(1, [k.s(circle(12, 13.2, 8.3))]), k.L(0, [crown, btn].concat(hand))];
    return [k.L(0, [k.f(circle(12, 13.2, 8.3 + k.fw / 2)), crown, btn], [k.s(line(12, 8.1, 12, 12.3), k.w * 0.95), k.f(circle(12, 13.3, 1.15 + k.w * 0.25))])];
  });
  alias('timer', 'stopwatch.fill');

  def('alarm', { cat: 'time', tags: 'wake up reminder clock', f: true }, (k) => {
    const face = circle(12, 13, 7.6), hands = pl([12, 9], [12, 13.2], [14.8, 15]);
    const bells = [k.s(arc(5.4, 5.6, 2.6, 215, 395)), k.s(arc(18.6, 5.6, 2.6, -35, 145))];
    const legs = [k.s(line(6.9, 18.4, 5.2, 20.4)), k.s(line(17.1, 18.4, 18.8, 20.4))];
    if (!k.fill) return [k.L(0, [k.s(face), k.s(hands)].concat(legs)), k.L(1, bells)];
    return [k.L(0, [k.sf(face)].concat(legs), [k.s(hands)]), k.L(1, bells)];
  });

  def('hourglass', { cat: 'time', tags: 'waiting loading time sand', f: true }, (k) => {
    const glass = 'M6.6 2.8H17.4M6.6 21.2H17.4M7.8 2.8V5.6C7.8 8.4 10.2 10.2 12 12C13.8 13.8 16.2 15.6 16.2 18.4V21.2M16.2 2.8V5.6C16.2 8.4 13.8 10.2 12 12C10.2 13.8 7.8 15.6 7.8 18.4V21.2';
    const sand = [k.f('M9.4 7.4H14.6C14.2 8.6 13.1 9.6 12 10.6C10.9 9.6 9.8 8.6 9.4 7.4Z'), k.f('M12 15.6C10.6 16.6 9.6 17.6 9.4 19.4H14.6C14.4 17.6 13.4 16.6 12 15.6Z')];
    return [k.L(0, [k.s(glass)]), k.L(1, sand)];
  });

  // Calendar: a page with two rings and a header bar.
  const CAL = rect(3, 4.6, 18, 16.6, 3);
  const RINGS = [line(7.8, 2.6, 7.8, 6.2), line(16.2, 2.6, 16.2, 6.2)];
  def('calendar', { cat: 'time', tags: 'date schedule event planner', f: true, badge: ['plus', 'clock', 'checkmark', 'exclamationmark'], badgeAt: [18.2, 18.4] }, (k) => {
    const days = [];
    for (const [y, xs] of [[13, [8, 12, 16]], [16.8, [8, 12, 16]]]) for (const x of xs) days.push(k.dot(x, y, 0.62 + k.w * 0.22));
    if (!k.fill) return [k.L(0, [k.s(CAL), k.s(line(3, 9.4, 21, 9.4))].concat(RINGS.map((d) => k.s(d)))), k.L(1, days)];
    return [k.L(0, [k.sf(CAL)], [k.s(line(1, 9.4, 23, 9.4), k.w * 0.7)].concat(days, RINGS.map((d) => k.cut(k.s(d), 0.5)))), k.L(0, RINGS.map((d) => k.s(d)))];
  });

  // History: a clock face drawn by a counter-clockwise arrow.
  def('clock.arrow.circlepath', { cat: 'time', tags: 'history recent restore undo', f: false }, (k) => [
    k.s(arc(12, 12, 8.6, -60, 255)), k.s(pl([1.8, 7.6], [3.9, 10.1], [6.6, 8.2])), k.s(pl([12, 7.4], [12, 12.4], [15.2, 14.2])),
  ]);
});
