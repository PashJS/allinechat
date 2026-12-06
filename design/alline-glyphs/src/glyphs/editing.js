/* Alline Glyphs — editing, text formatting, developer. */
(function (fn) {
  if (typeof module === 'object' && module.exports) module.exports = fn;
  else (self.AG_DEFS = self.AG_DEFS || []).push(fn);
})(function (AG) {
  'use strict';
  const { def, alias, C } = AG;
  const { circle, ellipse, rect, crect, arc, line, pl, rpg, pt, tr, mirror, rotate, sparkle, check, fmt } = AG.G;
  const f = fmt;

  // ── Lists ────────────────────────────────────────────────────────────────
  const ROWS = [6.6, 12, 18];
  def('list.bullet', { cat: 'editing', tags: 'list items menu bullets', f: false }, (k) =>
    ROWS.flatMap((y) => [k.s(line(3.9, y, 5.5, y)), k.s(line(8.7, y, 21, y))]));
  def('list.dash', { cat: 'editing', tags: 'list items', f: false }, (k) =>
    ROWS.flatMap((y) => [k.s(line(3.2, y, 6, y)), k.s(line(9, y, 21, y))]));
  def('list.number', { cat: 'editing', tags: 'ordered numbered list', f: false }, (k) => [
    k.s(pl([3.4, 4.9], [4.7, 4.1], [4.7, 8.9]), k.w * 0.72),
    k.s('M3.4 11C3.6 10.2 4.2 9.8 4.9 9.8C5.7 9.8 6.3 10.4 6.3 11.1C6.3 12.3 3.4 13.3 3.4 14.6H6.4', k.w * 0.72),
    k.s('M3.5 16.2H6.2L4.8 17.8C5.8 17.8 6.4 18.4 6.4 19.2C6.4 20 5.7 20.6 4.9 20.6C4.2 20.6 3.7 20.3 3.4 19.8', k.w * 0.72),
  ].concat([6.6, 12.2, 18.2].map((y) => k.s(line(9.4, y, 21, y)))));
  def('checklist', { cat: 'editing', tags: 'tasks todo done', f: false }, (k) =>
    ROWS.flatMap((y) => [k.s(check(4.6, y, 3.4), k.w * 0.9), k.s(line(9.6, y, 21, y))]));
  def('line.3.horizontal', { cat: 'editing', tags: 'menu hamburger lines', f: false }, (k) => [6.2, 12, 17.8].map((y) => k.s(line(3.4, y, 20.6, y))));
  def('line.3.horizontal.decrease', { cat: 'editing', tags: 'filter sort lines', f: false, enc: 'c', es: 0.62 }, (k) =>
    [k.s(line(3, 7, 21, 7)), k.s(line(5.6, 12, 18.4, 12)), k.s(line(8.2, 17, 15.8, 17))]);
  const align = (name, spans) => def(name, { cat: 'editing', tags: 'text alignment paragraph', f: false }, (k) => [5.4, 9.8, 14.2, 18.6].map((y, i) => k.s(line(spans[i][0], y, spans[i][1], y))));
  align('text.alignleft', [[3.2, 20.8], [3.2, 15.4], [3.2, 20.8], [3.2, 13.2]]);
  align('text.aligncenter', [[3.2, 20.8], [6.4, 17.6], [3.2, 20.8], [7.4, 16.6]]);
  align('text.alignright', [[3.2, 20.8], [8.6, 20.8], [3.2, 20.8], [10.8, 20.8]]);
  align('text.justify', [[3.2, 20.8], [3.2, 20.8], [3.2, 20.8], [3.2, 13.2]]);

  // ── Type styles ──────────────────────────────────────────────────────────
  def('bold', { cat: 'editing', tags: 'text weight strong', f: false }, (k) => [
    k.s('M7.2 4.2H12.8C15.3 4.2 16.9 5.6 16.9 7.7C16.9 9.6 15.5 11.1 13.2 11.1H7.2ZM7.2 11.1H13.4C16.1 11.1 17.8 12.6 17.8 15C17.8 17.6 16 19.8 12.9 19.8H7.2Z', k.w * 1.5),
  ]);
  def('italic', { cat: 'editing', tags: 'text slanted emphasis', f: false }, (k) => [k.s(line(14.4, 4.2, 9.6, 19.8)), k.s(line(10.8, 4.2, 18, 4.2)), k.s(line(6, 19.8, 13.2, 19.8))]);
  def('underline', { cat: 'editing', tags: 'text underline', f: false }, (k) => [k.s('M7 3.6V10.8C7 14 9.2 16.1 12 16.1C14.8 16.1 17 14 17 10.8V3.6'), k.s(line(5.2, 20.4, 18.8, 20.4))]);
  def('strikethrough', { cat: 'editing', tags: 'text strike delete', f: false }, (k) => [
    k.s('M16.6 7C16.1 5 14.3 3.8 12 3.8C9.2 3.8 7.4 5.4 7.4 7.4C7.4 8.8 8.2 9.8 9.6 10.4'),
    k.s('M15.6 13.8C16.2 14.4 16.6 15.2 16.6 16.2C16.6 18.6 14.6 20.2 11.8 20.2C9.4 20.2 7.6 19 7.2 17.2'),
    k.s(line(3.6, 12, 20.4, 12)),
  ]);
  def('textformat', { cat: 'editing', tags: 'font typography Aa text size', f: false }, (k) => [
    k.s(pl([2.2, 19.6], [8, 4.4], [13.8, 19.6])), k.s(line(4.4, 14.2, 11.6, 14.2)),
    k.s(ellipse(17.5, 15.9, 2.75, 3.55)), k.s(line(20.25, 12.2, 20.25, 19.6)),
  ]);
  def('character.cursor.ibeam', { cat: 'editing', tags: 'text cursor caret input', f: false }, (k) => [
    k.s(line(12, 5.6, 12, 18.4)), k.s('M8.6 3.4C10.6 3.4 12 4.2 12 5.6C12 4.2 13.4 3.4 15.4 3.4'), k.s('M8.6 20.6C10.6 20.6 12 19.8 12 18.4C12 19.8 13.4 20.6 15.4 20.6'),
  ]);
  def('quote.opening', { cat: 'editing', tags: 'quotation citation', f: true }, (k) =>
    [7.6, 16].flatMap((x) => [k.o(circle(x, 14.4, 2.4)), k.s(`M${f(x - 2.4)} 14.4C${f(x - 2.4)} 10.8 ${f(x - 0.6)} 8 ${f(x + 2.2)} 6.4`)]));
  def('quote.closing', { cat: 'editing', tags: 'quotation citation', f: true }, (k) =>
    [7.6, 16].flatMap((x) => [k.o(rotate(circle(x, 14.4, 2.4), 180, x, 12)), k.s(rotate(`M${f(x - 2.4)} 14.4C${f(x - 2.4)} 10.8 ${f(x - 0.6)} 8 ${f(x + 2.2)} 6.4`, 180, x, 12))]));
  def('signature', { cat: 'editing', tags: 'sign handwriting', f: false }, (k) => [
    k.s('M3 14.4C5.4 10.2 8 6.4 9.4 6.8C10.8 7.2 8.4 13.2 7.6 16.2C9.6 12.6 11.6 10.4 12.6 11C13.6 11.6 12.2 14.2 12.8 14.6C13.6 15.2 15.6 12.2 16.8 12.8C17.6 13.2 16.8 14.8 17.6 15C18.4 15.2 19.6 14.2 21 13.6'),
    k.s(line(3, 19.4, 21, 19.4)),
  ]);

  // ── Tools ────────────────────────────────────────────────────────────────
  def('scissors', { cat: 'editing', tags: 'cut trim clip', f: false }, (k) => [
    k.s(circle(6.8, 17.4, 3.1)), k.s(circle(17.2, 17.4, 3.1)),
    k.s(line(9, 15.2, 16.2, 3)), k.s(line(15, 15.2, 7.8, 3)),
  ]);
  def('paintbrush', { cat: 'editing', tags: 'brush paint draw art', f: true }, (k) => {
    const R = (d) => rotate(d, 40, 12, 12);
    return [k.s(R(line(12, 2.2, 12, 11.2)), k.w * 1.15), k.o(R(rect(9.9, 12, 4.2, 2.9, 0.7))), k.o(R('M9.9 16.1C9.9 18.4 9.3 20.2 7.8 21.8C10.8 22 14.1 20.6 14.1 17.4V16.1Z'))];
  });
  def('crop', { cat: 'editing', tags: 'image trim resize', f: false }, (k) => [k.s(pl([6.6, 2.4], [6.6, 17.4], [21.6, 17.4])), k.s(pl([2.4, 6.6], [17.4, 6.6], [17.4, 21.6]))]);
  const sliders = (k, knobs) => {
    const out = [];
    [6, 12, 18].forEach((y, i) => {
      const kx = knobs[i];
      out.push(k.L(0, [k.s(line(3, y, 21, y))], [k.cut(k.f(circle(kx, y, 2.4)), k.w / 2 + 0.2)]), k.L(0, [k.o(circle(kx, y, 2.4))]));
    });
    return out;
  };
  def('slider.horizontal.3', { cat: 'editing', tags: 'settings adjust filters controls', f: true }, (k) => sliders(k, [15.4, 8.6, 13.4]));
  def('slider.vertical.3', { cat: 'editing', tags: 'equalizer adjust controls', f: true }, (k) => sliders(k, [15.4, 8.6, 13.4]).map((L) => Object.assign({}, L, { g: rot90(L.g) })));
  function rot90(g) {
    if (g.add) return { add: g.add.map(rot90), sub: g.sub.map(rot90) };
    return Object.assign({}, g, { d: rotate(g.d, 90, 12, 12) });
  }
  def('wand.and.stars', { cat: 'editing', tags: 'magic enhance auto ai effects', f: true }, (k) => [
    k.L(0, [k.s(line(3.6, 20.4, 13, 11)), k.s(line(14.6, 9.4, 16.4, 7.6), k.w * 1.2)]),
    k.L(1, [k.o(sparkle(17.6, 4, 2.4)), k.o(sparkle(20.4, 11.6, 1.7)), k.o(sparkle(10.2, 4.4, 1.5))], [], { mc: C.yellow }),
  ]);
  def('eyedropper', { cat: 'editing', tags: 'color picker pipette sample', f: true }, (k) => {
    const R = (d) => rotate(d, 45, 12, 12);
    return [k.o(R(crect(12, 5.8, 5.2, 4.6, 1.8))), k.s(R(line(8.6, 8.9, 15.4, 8.9))), k.o(R('M10.4 9V17.6L12 20.6L13.6 17.6V9'))];
  });

  // ── Developer ────────────────────────────────────────────────────────────
  const BRACE = 'M8.6 3.6C6.8 3.6 6 4.4 6 6.2V9.4C6 10.8 5.2 11.6 3.8 12C5.2 12.4 6 13.2 6 14.6V17.8C6 19.6 6.8 20.4 8.6 20.4';
  def('curlybraces', { cat: 'editing', tags: 'code json developer', f: false }, (k) => [k.s(BRACE), k.s(mirror(BRACE))]);
  def('terminal', { cat: 'editing', tags: 'console command line developer shell', f: true }, (k) =>
    k.solid([k.o(rect(2.4, 3.8, 19.2, 16.4, 2.6))], [k.s(pl([6.6, 9], [9.6, 12], [6.6, 15])), k.s(line(11.4, 15.2, 16.4, 15.2))], { innerLv: 0 }));
  def('cursorarrow', { cat: 'editing', tags: 'pointer mouse click', f: true }, (k) =>
    [k.o(rpg([[5.4, 3], [17.6, 14.6], [12.2, 14.8], [15.2, 20.6], [12.8, 21.6], [10, 15.8], [5.4, 19.4]], [0.7, 0.8, 0.4, 0.7, 0.7, 0.4, 0.8]))]);
  def('ladybug', { cat: 'editing', tags: 'bug debug issue report', f: true, mc: C.red }, (k) => {
    const body = ellipse(12, 13.4, 6.6, 7.4);
    const spots = [[9.4, 11.4], [14.6, 11.4], [9, 16], [15, 16]].map(([x, y]) => k.dot(x, y, 0.9 + k.w * 0.15));
    return k.solid([k.o(body)], [k.s(line(12, 7.6, 12, 20.4))].concat(spots), { innerLv: 0 }).concat([k.L(0, [k.s(arc(12, 6.6, 2.8, 270, 450)), k.s(line(9.6, 4.2, 8.2, 2.6)), k.s(line(14.4, 4.2, 15.8, 2.6))])]);
  });
});
