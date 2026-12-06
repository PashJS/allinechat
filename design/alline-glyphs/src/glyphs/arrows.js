/* Alline Glyphs — arrows, chevrons, arrowshapes. */
(function (fn) {
  if (typeof module === 'object' && module.exports) module.exports = fn;
  else (self.AG_DEFS = self.AG_DEFS || []).push(fn);
})(function (AG) {
  'use strict';
  const { def, alias, C } = AG;
  const { line, pl, rpg, pt, arc, rect, crect, mirror, rotate, fmt } = AG.G;

  /** Straight arrow from (x1,y1) to (x2,y2) with an open head of arm length h. */
  function arrow(x1, y1, x2, y2, h = 6.6, spread = 45) {
    const a = Math.atan2(y2 - y1, x2 - x1);
    const arm = (s) => [x2 - h * Math.cos(a + (s * spread * Math.PI) / 180), y2 - h * Math.sin(a + (s * spread * Math.PI) / 180)];
    return [line(x1, y1, x2, y2), pl(arm(1), [x2, y2], arm(-1))];
  }
  /** Arc from a0 to a1 with a head at the a1 end. */
  function arcArrow(cx, cy, r, a0, a1, h = 5.2) {
    const e = pt(cx, cy, r, a1);
    const dir = a1 > a0 ? 1 : -1;
    const ra = (a1 * Math.PI) / 180;
    // Motion direction at the end of the arc.
    const t = [Math.cos(ra) * dir, Math.sin(ra) * dir];
    const ang = Math.atan2(t[1], t[0]);
    // Rotate the head slightly toward the centre so it reads as following the curve.
    const bend = (-dir * 14 * Math.PI) / 180;
    const arm = (s) => [e[0] - h * Math.cos(ang + bend + (s * Math.PI) / 4), e[1] - h * Math.sin(ang + bend + (s * Math.PI) / 4)];
    return [arc(cx, cy, r, a0, a1), pl(arm(1), e, arm(-1))];
  }
  AG.G.arrow = arrow;
  AG.G.arcArrow = arcArrow;

  const S = (k, ds) => ds.map((d) => k.s(d));
  const dirs = {
    up: [12, 20.2, 12, 3.8], down: [12, 3.8, 12, 20.2], left: [20.2, 12, 3.8, 12], right: [3.8, 12, 20.2, 12],
    'up.right': [5.6, 18.4, 18.4, 5.6], 'up.left': [18.4, 18.4, 5.6, 5.6], 'down.right': [5.6, 5.6, 18.4, 18.4], 'down.left': [18.4, 5.6, 5.6, 18.4],
  };
  for (const [dname, c] of Object.entries(dirs)) {
    const diag = dname.includes('.');
    def('arrow.' + dname, { cat: 'arrows', tags: 'direction ' + dname.replace('.', ' '), enc: 'cs', es: diag ? 0.66 : 0.6, ec: C.blue },
      (k) => S(k, arrow(...c, diag ? 8.2 : 7.2)));
  }
  alias('arrow.forward', 'arrow.right');
  alias('arrow.backward', 'arrow.left');

  def('arrow.up.to.line', { cat: 'arrows', tags: 'upload top', enc: 'c', es: 0.6 }, (k) => S(k, arrow(12, 20.4, 12, 8, 6.4).concat([line(4.6, 3.6, 19.4, 3.6)])));
  def('arrow.down.to.line', { cat: 'arrows', tags: 'download bottom save', enc: 'c', es: 0.6 }, (k) => S(k, arrow(12, 3.6, 12, 16, 6.4).concat([line(4.6, 20.4, 19.4, 20.4)])));
  def('arrow.left.to.line', { cat: 'arrows', tags: 'start beginning' }, (k) => S(k, arrow(20.4, 12, 8, 12, 6.4).concat([line(3.6, 4.6, 3.6, 19.4)])));
  def('arrow.right.to.line', { cat: 'arrows', tags: 'end tab' }, (k) => S(k, arrow(3.6, 12, 16, 12, 6.4).concat([line(20.4, 4.6, 20.4, 19.4)])));
  def('arrow.up.and.down', { cat: 'arrows', tags: 'resize vertical sort', enc: 'c', es: 0.62 }, (k) => S(k, [line(12, 3.8, 12, 20.2), pl([7.4, 8.4], [12, 3.8], [16.6, 8.4]), pl([7.4, 15.6], [12, 20.2], [16.6, 15.6])]));
  def('arrow.left.and.right', { cat: 'arrows', tags: 'resize horizontal width', enc: 'c', es: 0.62 }, (k) => S(k, [line(3.8, 12, 20.2, 12), pl([8.4, 7.4], [3.8, 12], [8.4, 16.6]), pl([15.6, 7.4], [20.2, 12], [15.6, 16.6])]));
  def('arrow.up.arrow.down', { cat: 'arrows', tags: 'sort order swap', enc: 'c', es: 0.62 }, (k) => S(k, arrow(7.6, 19.8, 7.6, 4.2, 5).concat(arrow(16.4, 4.2, 16.4, 19.8, 5))));
  def('arrow.left.arrow.right', { cat: 'arrows', tags: 'swap exchange transfer', enc: 'c', es: 0.62 }, (k) => S(k, arrow(4.2, 7.6, 19.8, 7.6, 5).concat(arrow(19.8, 16.4, 4.2, 16.4, 5))));

  // Refresh: an open circle whose top end carries a level '>' head.
  const REFRESH = [arc(12, 14, 7.6, 85, 380), pl([12.2, 3.2], [16, 7], [12.2, 10.8])];
  def('arrow.clockwise', { cat: 'arrows', tags: 'refresh reload redo rotate retry', enc: 'c', es: 0.62 }, (k) => S(k, REFRESH.map((d) => AG.G.tr(d, 1, 0, -0.6))));
  def('arrow.counterclockwise', { cat: 'arrows', tags: 'undo back rotate replay', enc: 'c', es: 0.62 }, (k) => S(k, REFRESH.map((d) => mirror(AG.G.tr(d, 1, 0, -0.6)))));
  // Sync: two arcs, each ending in a filled triangle.
  const tri = (cx, tipY, dir) => AG.G.rpg([[cx - 1.85, tipY - dir * 3.1], [cx + 1.85, tipY - dir * 3.1], [cx, tipY]], 0.45);
  def('arrow.2.circlepath', { cat: 'arrows', tags: 'sync refresh repeat update', enc: 'c', es: 0.62 }, (k) => [
    k.s(arc(12, 12, 7.9, 310, 451)), k.sf(tri(19.9, 14.3, 1)),
    k.s(arc(12, 12, 7.9, 130, 271)), k.sf(tri(4.1, 9.7, -1)),
  ]);
  // Skip back / forward: an open circle with its head at twelve o'clock,
  // optionally carrying the number of seconds.
  const GOBACK = [arc(12, 12.8, 8.4, 25, 352), pl([11.2, 1.6], [8.4, 4.4], [11.2, 7.2])];
  const ten = (k) => [k.s('M8.3 10.5L9.7 9.5V16.2', k.w * 0.85), k.s(AG.G.crect(14.1, 12.85, 3.5, 6.7, 1.75), k.w * 0.85)];
  def('gobackward', { cat: 'arrows', tags: 'rewind replay back skip', }, (k) => S(k, GOBACK));
  def('goforward', { cat: 'arrows', tags: 'skip forward ahead', }, (k) => S(k, GOBACK.map((d) => mirror(d))));
  def('gobackward.10', { cat: 'arrows', tags: 'rewind 10 seconds' }, (k) => S(k, GOBACK).concat(ten(k)));
  def('goforward.10', { cat: 'arrows', tags: 'skip 10 seconds' }, (k) => S(k, GOBACK.map((d) => mirror(d))).concat(ten(k)));
  def('gobackward.15', { cat: 'arrows', tags: 'rewind 15 seconds' }, (k) => S(k, GOBACK).concat([k.s('M8.3 10.5L9.7 9.5V16.2', k.w * 0.85), k.s('M16 9.6H12.6L12.3 12.6C12.8 12.2 13.4 12.1 14 12.1C15.3 12.1 16.1 13 16.1 14.2C16.1 15.4 15.2 16.3 13.9 16.3C13.1 16.3 12.4 16 12.1 15.4', k.w * 0.85)]));
  def('goforward.15', { cat: 'arrows', tags: 'skip 15 seconds' }, (k) => S(k, GOBACK.map((d) => mirror(d))).concat([k.s('M8.3 10.5L9.7 9.5V16.2', k.w * 0.85), k.s('M16 9.6H12.6L12.3 12.6C12.8 12.2 13.4 12.1 14 12.1C15.3 12.1 16.1 13 16.1 14.2C16.1 15.4 15.2 16.3 13.9 16.3C13.1 16.3 12.4 16 12.1 15.4', k.w * 0.85)]));

  def('arrow.uturn.left', { cat: 'arrows', tags: 'undo back return', enc: 'c', es: 0.6 }, (k) => S(k, ['M19.6 19.4V12.4C19.6 9.4 17.2 7 14.2 7H4.6', pl([9.4, 2.2], [4.6, 7], [9.4, 11.8])]));
  def('arrow.uturn.right', { cat: 'arrows', tags: 'redo forward', enc: 'c', es: 0.6 }, (k) => S(k, [mirror('M19.6 19.4V12.4C19.6 9.4 17.2 7 14.2 7H4.6'), mirror(pl([9.4, 2.2], [4.6, 7], [9.4, 11.8]))]));
  def('arrow.turn.down.left', { cat: 'arrows', tags: 'return enter newline', enc: 'c', es: 0.6 }, (k) => S(k, ['M19.4 4.4V10.8C19.4 13.3 17.4 15.3 14.9 15.3H4.6', pl([9.2, 10.7], [4.6, 15.3], [9.2, 19.9])]));
  alias('return', 'arrow.turn.down.left');
  def('arrow.turn.up.right', { cat: 'arrows', tags: 'forward redirect', }, (k) => S(k, ['M4.6 19.6V13.2C4.6 10.7 6.6 8.7 9.1 8.7H19.4', pl([14.8, 4.1], [19.4, 8.7], [14.8, 13.3])]));

  // ── Chevrons ─────────────────────────────────────────────────────────────
  const CH = { right: pl([8.6, 3.8], [16.6, 12], [8.6, 20.2]) };
  CH.left = mirror(CH.right); CH.down = rotate(CH.right, 90); CH.up = rotate(CH.right, -90);
  for (const [n, d] of Object.entries(CH)) {
    const off = { right: [0.6, 0], left: [-0.6, 0], up: [0, -0.6], down: [0, 0.6] }[n];
    def('chevron.' + n, { cat: 'arrows', tags: 'disclosure navigate ' + n, enc: 'cs', es: 0.6, ed: off.map((v) => v) }, (k) => [k.s(d)]);
  }
  alias('chevron.forward', 'chevron.right');
  alias('chevron.backward', 'chevron.left');
  def('chevron.up.chevron.down', { cat: 'arrows', tags: 'popup menu select picker', }, (k) => S(k, [pl([7, 8.4], [12, 3.6], [17, 8.4]), pl([7, 15.6], [12, 20.4], [17, 15.6])]));
  def('chevron.left.2', { cat: 'arrows', tags: 'rewind back double', }, (k) => S(k, [pl([12.4, 4.8], [5.4, 12], [12.4, 19.2]), pl([19.4, 4.8], [12.4, 12], [19.4, 19.2])]));
  def('chevron.right.2', { cat: 'arrows', tags: 'forward double', }, (k) => S(k, [mirror(pl([12.4, 4.8], [5.4, 12], [12.4, 19.2])), mirror(pl([19.4, 4.8], [12.4, 12], [19.4, 19.2]))]));
  def('chevron.left.forwardslash.chevron.right', { cat: 'editing', tags: 'code developer html source', }, (k) =>
    S(k, [pl([7, 6.6], [1.8, 12], [7, 17.4]), pl([17, 6.6], [22.2, 12], [17, 17.4]), line(14, 3.4, 10, 20.6)]));

  // ── Expand / collapse ────────────────────────────────────────────────────
  def('arrow.up.left.and.arrow.down.right', { cat: 'arrows', tags: 'expand fullscreen enlarge maximize', }, (k) =>
    S(k, [line(10.2, 10.2, 4, 4), pl([10.2, 4], [4, 4], [4, 10.2]), line(13.8, 13.8, 20, 20), pl([13.8, 20], [20, 20], [20, 13.8])]));
  def('arrow.down.right.and.arrow.up.left', { cat: 'arrows', tags: 'collapse shrink minimize exit fullscreen', }, (k) =>
    S(k, [line(9.8, 9.8, 3.6, 3.6), pl([9.8, 4.2], [9.8, 9.8], [4.2, 9.8]), line(14.2, 14.2, 20.4, 20.4), pl([14.2, 19.8], [14.2, 14.2], [19.8, 14.2])]));
  def('arrow.up.forward.square', { cat: 'arrows', tags: 'open external link new window', f: true }, (k) => {
    const box = 'M11 3.6H7Q3.6 3.6 3.6 7V17Q3.6 20.4 7 20.4H17Q20.4 20.4 20.4 17V13';
    const arr = [line(10.6, 13.4, 20.4, 3.6), pl([14.2, 3.6], [20.4, 3.6], [20.4, 9.8])];
    if (!k.fill) return S(k, [box].concat(arr));
    return [k.L(0, [k.sf(AG.G.rect(3.6, 3.6, 16.8, 16.8, 3.4))], [k.cut(k.s(line(10.6, 13.4, 22, 2)), k.gap), k.f('M10.4 0H26V13.6H10.4Z')]), k.L(0, S(k, arr))];
  });

  // ── Share / save ─────────────────────────────────────────────────────────
  const BOX_OPEN = 'M8.4 9.2H7Q4.6 9.2 4.6 11.6V18.8Q4.6 21.2 7 21.2H17Q19.4 21.2 19.4 18.8V11.6Q19.4 9.2 17 9.2H15.6';
  const BOX_SOLID = AG.G.rect(4.6, 9.2, 14.8, 12, 2.4);
  const boxArrow = (name, tags, arr, shaft) =>
    def(name, { cat: 'arrows', tags, f: true }, (k) => {
      if (!k.fill) return S(k, [BOX_OPEN].concat(arr));
      return [k.L(0, [k.sf(BOX_SOLID)], [k.cut(k.s(shaft))]), k.L(0, S(k, arr))];
    });
  boxArrow('square.and.arrow.up', 'share export send', arrow(12, 15, 12, 2.6, 5), line(12, 15, 12, 2));
  boxArrow('square.and.arrow.down', 'save download import', arrow(12, 2.6, 12, 15, 5), line(12, 2, 12, 15));

  def('rectangle.portrait.and.arrow.right', { cat: 'arrows', tags: 'logout sign out exit leave', f: true }, (k) => {
    const door = 'M13.6 7.6V5.8Q13.6 3.4 11.2 3.4H5.6Q3.2 3.4 3.2 5.8V18.2Q3.2 20.6 5.6 20.6H11.2Q13.6 20.6 13.6 18.2V16.4';
    const arr = arrow(8.8, 12, 21, 12, 4.8);
    if (!k.fill) return S(k, [door].concat(arr));
    return [k.L(0, [k.sf(AG.G.rect(3.2, 3.4, 10.4, 17.2, 2.4))], [k.cut(k.s(line(8.8, 12, 16, 12)))]), k.L(0, S(k, arr))];
  });
  alias('rectangle.portrait.and.arrow.forward', 'rectangle.portrait.and.arrow.right');
  def('rectangle.portrait.and.arrow.left', { cat: 'arrows', tags: 'login sign in enter', }, (k) =>
    S(k, ['M10.4 7.6V5.8Q10.4 3.4 12.8 3.4H18.4Q20.8 3.4 20.8 5.8V18.2Q20.8 20.6 18.4 20.6H12.8Q10.4 20.6 10.4 18.2V16.4'].concat(arrow(3, 12, 15.2, 12, 4.8))));

  // ── Arrowshapes ──────────────────────────────────────────────────────────
  const TURN = 'M10.4 4.3C10.4 3.6 9.6 3.2 9 3.7L2.9 9.4C2.5 9.8 2.5 10.4 2.9 10.8L9 16.5C9.6 17 10.4 16.6 10.4 15.9V13.1' +
    'C14.8 13.1 17.8 14.3 20.3 18.4C20.6 18.9 21.4 18.7 21.3 18.1C20.6 12.4 17.4 8.3 10.4 7.9Z';
  def('arrowshape.turn.up.left', { cat: 'arrows', tags: 'reply respond back', f: true, enc: 'c', es: 0.6, ed: [-0.2, 0.4] }, (k) => [k.o(TURN)]);
  def('arrowshape.turn.up.right', { cat: 'arrows', tags: 'forward share', f: true, enc: 'c', es: 0.6, ed: [0.2, 0.4] }, (k) => [k.o(mirror(TURN))]);
  const TURN2 = 'M14 4.3C14 3.6 13.2 3.2 12.6 3.7L6.5 9.4C6.1 9.8 6.1 10.4 6.5 10.8L12.6 16.5C13.2 17 14 16.6 14 15.9V13.1' +
    'C17 13.1 19.4 14.3 21.2 17.4C21.5 17.9 22.2 17.7 22.1 17.1C21.6 12.4 19 8.3 14 7.9Z';
  def('arrowshape.turn.up.left.2', { cat: 'arrows', tags: 'reply all', f: true }, (k) => [k.o(TURN2), k.s('M8.4 3.9L2.5 9.4C2.1 9.8 2.1 10.4 2.5 10.8L8.4 16.3')]);
  const BLOCK = rpg([[2.4, 12], [11.6, 3.2], [11.6, 8.2], [21.6, 8.2], [21.6, 15.8], [11.6, 15.8], [11.6, 20.8]], [1.2, 1, 0.5, 1.2, 1.2, 0.5, 1]);
  def('arrowshape.left', { cat: 'arrows', tags: 'back previous', f: true }, (k) => [k.o(BLOCK)]);
  def('arrowshape.right', { cat: 'arrows', tags: 'next forward', f: true }, (k) => [k.o(mirror(BLOCK))]);
  def('arrowshape.up', { cat: 'arrows', tags: 'upvote', f: true }, (k) => [k.o(rotate(mirror(BLOCK), -90))]);
  def('arrowshape.down', { cat: 'arrows', tags: 'downvote', f: true }, (k) => [k.o(rotate(mirror(BLOCK), 90))]);

  const TRI = rpg([[12, 5.4], [20.2, 18.6], [3.8, 18.6]], 2.2);
  def('arrowtriangle.up', { cat: 'arrows', tags: 'triangle up', f: true, enc: 'c', es: 0.6, ed: [0, -0.6] }, (k) => [k.o(AG.G.tr(TRI, 1, 0, -0.4))]);
  def('arrowtriangle.down', { cat: 'arrows', tags: 'triangle down dropdown', f: true, enc: 'c', es: 0.6, ed: [0, 0.6] }, (k) => [k.o(AG.G.tr(rotate(TRI, 180), 1, 0, 0.4))]);
  def('arrowtriangle.left', { cat: 'arrows', tags: 'triangle left', f: true, enc: 'c', es: 0.6, ed: [-0.6, 0] }, (k) => [k.o(AG.G.tr(rotate(TRI, -90), 1, -0.4, 0))]);
  def('arrowtriangle.right', { cat: 'arrows', tags: 'triangle right', f: true, enc: 'c', es: 0.6, ed: [0.6, 0] }, (k) => [k.o(AG.G.tr(rotate(TRI, 90), 1, 0.4, 0))]);
});
