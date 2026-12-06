/* Alline Glyphs — layout: windows, panes, grids, stacks, controls. */
(function (fn) {
  if (typeof module === 'object' && module.exports) module.exports = fn;
  else (self.AG_DEFS = self.AG_DEFS || []).push(fn);
})(function (AG) {
  'use strict';
  const { def, C } = AG;
  const { circle, rect, crect, line, mirror } = AG.G;

  const PANE = rect(3.1, 5.5, 17.8, 13.4, 2.8);
  def('sidebar.left', { cat: 'layout', tags: 'sidebar panel navigation menu', f: false }, (k) =>
    [k.s(PANE), k.s(line(9.2, 5.5, 9.2, 18.9))].concat([8.4, 10.4, 12.4].map((y) => k.s(line(5.5, y, 6.9, y), k.w * 0.72))));
  def('sidebar.right', { cat: 'layout', tags: 'sidebar panel inspector', f: false }, (k) =>
    [k.s(PANE), k.s(line(14.8, 5.5, 14.8, 18.9))].concat([8.4, 10.4, 12.4].map((y) => k.s(line(17.1, y, 18.5, y), k.w * 0.72))));
  def('tablecells', { cat: 'layout', tags: 'table spreadsheet grid sheet', f: true }, (k) => {
    const grid = [line(12, 5.5, 12, 18.9), line(3.1, 10, 20.9, 10), line(3.1, 14.4, 20.9, 14.4)];
    if (!k.fill) return [k.s(PANE)].concat(grid.map((d) => k.s(d)));
    return [k.L(0, [k.sf(PANE)], [line(12, 4, 12, 20.4), line(1.6, 10, 22.4, 10), line(1.6, 14.4, 22.4, 14.4)].map((d) => k.s(d, k.w * 0.7)))];
  });
  const twoRects = (name, tags, back, front) =>
    def(name, { cat: 'layout', tags, f: true }, (k) => [k.L(1, [k.o(back)], [k.cut(k.sf(front))]), k.L(0, [k.o(front)])]);
  twoRects('rectangle.on.rectangle', 'slides presentation windows copy', rect(3.1, 4.1, 13.3, 11.4, 2.2), rect(6.8, 8.1, 14.1, 11.8, 2.2));
  twoRects('square.on.square', 'duplicate copy layers', rect(3.2, 3.2, 12.2, 12.2, 2.4), rect(8.6, 8.6, 12.2, 12.2, 2.4));
  def('rectangle.stack', { cat: 'layout', tags: 'cards stack collection', f: true }, (k) =>
    [k.L(0, [k.o(rect(2.6, 8.6, 18.8, 12.6, 2.4))]), k.L(1, [k.s(line(4.6, 5.6, 19.4, 5.6))]), k.L(2, [k.s(line(6.8, 2.8, 17.2, 2.8))])]);
  const split = (name, tags, lines) => def(name, { cat: 'layout', tags, f: true }, (k) => {
    const box = rect(2.6, 4.4, 18.8, 15.2, 2.6);
    if (!k.fill) return [k.s(box)].concat(lines.map((d) => k.s(d)));
    return [k.L(0, [k.sf(box)], lines.map((d) => k.s(d, k.w * 0.7)))];
  });
  split('rectangle.split.2x1', 'split view columns', [line(12, 4.4, 12, 19.6)]);
  split('rectangle.split.3x1', 'columns three', [line(8.9, 4.4, 8.9, 19.6), line(15.1, 4.4, 15.1, 19.6)]);
  split('rectangle.split.1x2', 'split rows', [line(2.6, 12, 21.4, 12)]);
  split('rectangle.split.2x2', 'grid quadrants', [line(12, 4.4, 12, 19.6), line(2.6, 12, 21.4, 12)]);
  def('window', { cat: 'layout', tags: 'app window browser', f: true }, (k) =>
    k.solid([k.o(rect(2.4, 3.8, 19.2, 16.4, 2.6))], [k.s(line(2.4, 8.2, 21.6, 8.2))].concat([5.4, 7.8, 10.2].map((x) => k.dot(x, 6, 0.55 + k.w * 0.18))), { innerLv: 0 }));
  def('switch.2', { cat: 'layout', tags: 'toggle settings on off controls', f: false }, (k) => [
    k.L(1, [k.s(crect(12, 7, 17, 7, 3.5))]), k.L(0, [k.f(circle(16, 7, 2.3))]),
    k.L(1, [k.s(crect(12, 17, 17, 7, 3.5))]), k.L(0, [k.s(circle(8, 17, 2.1))]),
  ]);
  def('togglepower', { cat: 'layout', tags: 'toggle switch enable', f: true }, (k) =>
    k.solid([k.o(crect(12, 12, 20, 11, 5.5))], [k.f(circle(17, 12, 3.4))], { innerLv: 0 }));
});
