/* Alline Glyphs — people, faces, hands. */
(function (fn) {
  if (typeof module === 'object' && module.exports) module.exports = fn;
  else (self.AG_DEFS = self.AG_DEFS || []).push(fn);
})(function (AG) {
  'use strict';
  const { def, C } = AG;
  const { circle, ellipse, rect, crect, arc, line, pl, pt, tr, mirror, rotate, dotR, fmt } = AG.G;

  // ── Person ───────────────────────────────────────────────────────────────
  // Heads are a touch taller than wide, as Apple draws them.
  const HEAD = ellipse(12, 7.05, 3.55, 3.85);
  const BODY = 'M5.2 20.4H18.8C19.9 20.4 20.5 19.6 20.3 18.6C19.6 15.8 16.3 14 12 14C7.7 14 4.4 15.8 3.7 18.6C3.5 19.6 4.1 20.4 5.2 20.4Z';
  def('person', { cat: 'people', tags: 'user profile account contact', f: true, enc: 'c', es: 0.62, ed: [0, 0.3], badge: ['plus', 'minus', 'checkmark', 'xmark', 'clock'], badgeAt: [18.2, 17.4] },
    (k) => [k.o(HEAD), k.o(BODY)]);
  const person = (s, dx, dy) => [tr(HEAD, s, dx, dy), tr(BODY, s, dx, dy)];
  def('person.2', { cat: 'people', tags: 'group users friends contacts', f: true, enc: 'c', es: 0.6, badge: ['plus'], badgeAt: [18.4, 17.6] }, (k) => {
    const back = person(0.7, -4.4, 1.5), front = person(0.7, 4.4, 1.5);
    return [k.L(1, back.map(k.o), front.map((d) => k.cut(k.sf(d)))), k.L(0, front.map(k.o))];
  });
  def('person.3', { cat: 'people', tags: 'group community team', f: true }, (k) => {
    const mid = person(0.66, 0, 2.6), l = person(0.54, -7, 0.2), r = person(0.54, 7, 0.2);
    return [k.L(1, l.concat(r).map(k.o), mid.map((d) => k.cut(k.sf(d)))), k.L(0, mid.map(k.o))];
  });

  // Person cropped by a circle — the classic avatar.
  const shoulders = (r, hy) => {
    const a = pt(12, 12, r, 224), b = pt(12, 12, r, 136);
    return `M${fmt(a[0])} ${fmt(a[1])}C7.3 16.4 9.4 ${fmt(hy)} 12 ${fmt(hy)}C14.6 ${fmt(hy)} 16.7 16.4 ${fmt(b[0])} ${fmt(b[1])}`;
  };
  def('person.crop.circle', { cat: 'people', tags: 'avatar profile account user', f: true, badge: ['plus', 'minus', 'checkmark', 'xmark', 'exclamationmark', 'questionmark'], badgeAt: [5.6, 17.8] }, (k) => {
    const head = ellipse(12, 9.25, 3.45, 3.72);
    const ring = (r) => {
      const a = pt(12, 12, r, 222), b = pt(12, 12, r, 138);
      return shoulders(r, 15.1) + `A${fmt(r)} ${fmt(r)} 0 0 1 ${fmt(a[0])} ${fmt(a[1])}Z`;
    };
    if (!k.fill) {
      // A solid figure inside the ring, cropped by it.
      return [k.L(1, [k.s(circle(12, 12, 9.6))]), k.L(0, [k.f(head), k.f(ring(9.6))])];
    }
    const r = 9.6 - k.w * 0.5;
    return [
      k.L(1, [k.f(circle(12, 12, 9.6 + k.w / 2))]),
      k.L(0, [k.f(ellipse(12, 9.25, 3.45 + k.w * 0.2, 3.72 + k.w * 0.2)), k.f(ring(r))], [], { knock: true }),
    ];
  });
  def('person.crop.square', { cat: 'people', tags: 'avatar profile contact card', f: true }, (k) => {
    const sq = crect(12, 12, 18.6, 18.6, 4.6);
    const head = ellipse(12, 9.15, 3.3, 3.55);
    const sh = 'M5.8 20.2C6.8 17.2 9.2 15.2 12 15.2C14.8 15.2 17.2 17.2 18.2 20.2';
    if (!k.fill) return [k.s(sq), k.s(head), k.s(sh)];
    return [k.L(1, [k.sf(sq)]), k.L(0, [k.sf(head), k.sf(sh + 'Z')], [], { knock: true })];
  });
  def('person.text.rectangle', { cat: 'people', tags: 'id card identity contact badge', f: true },
    (k) => k.solid([k.o(rect(1.8, 4.6, 20.4, 14.8, 3))],
      [k.o(ellipse(7.6, 10, 1.9, 2.1)), k.o('M4.8 16.2C5.2 14.6 6.3 13.6 7.6 13.6C8.9 13.6 10 14.6 10.4 16.2Z'), k.s(line(13.4, 9.6, 18.6, 9.6)), k.s(line(13.4, 13.6, 17, 13.6))]
        .map((s) => (k.fill ? Object.assign({}, s, { k: s.k === 'sf' ? 'sf' : 's' }) : s)), { innerLv: 1 }));

  // ── Faces ────────────────────────────────────────────────────────────────
  const eyes = (k, y) => [k.dot(9, y, 1.05 + k.w * 0.22), k.dot(15, y, 1.05 + k.w * 0.22)];
  def('face.smiling', { cat: 'people', tags: 'emoji smile happy reaction sticker', f: true, enc: '' }, (k) =>
    k.solid([k.o(circle(12, 12, 9.6))], eyes(k, 9.6).concat([k.s(arc(12, 11.4, 4.6, 124, 236))]), { innerLv: 0, mc: undefined }));
  def('face.dashed', { cat: 'people', tags: 'emoji add reaction', }, (k) =>
    Array.from({ length: 12 }, (_, i) => k.s(arc(12, 12, 9.6, i * 30 + 6, i * 30 + 18))).concat(eyes(k, 9.6), [k.s(arc(12, 11.4, 4.6, 124, 236))]));
  def('face.smiling.inverse', { cat: 'people', tags: 'emoji smile', }, (k) =>
    [k.L(0, [k.f(circle(12, 12, 9.6 + k.w / 2))], eyes(k, 9.6).concat([k.s(arc(12, 11.4, 4.6, 124, 236))]))]);

  // ── Eye ──────────────────────────────────────────────────────────────────
  const ALMOND = 'M2.4 12C5.6 8.3 8.7 6.35 12 6.35C15.3 6.35 18.4 8.3 21.6 12C18.4 15.7 15.3 17.65 12 17.65C8.7 17.65 5.6 15.7 2.4 12Z';
  def('eye', { cat: 'people', tags: 'view see visible show watch preview', f: true, slash: [3.6, 3.6, 20.4, 20.4], enc: 'c', es: 0.6 }, (k) => {
    if (!k.fill) return [k.s(ALMOND), k.L(0, [k.f(circle(12, 12, 4.1))], [k.f(circle(12, 12, 1.35))])];
    return [k.L(0, [k.sf(ALMOND)], [{ add: [k.f(circle(12, 12, 4.1))], sub: [k.f(circle(12, 12, 1.5))] }])];
  });
  def('eyeglasses', { cat: 'people', tags: 'glasses read vision accessibility', }, (k) =>
    [k.s(circle(6.6, 14.4, 3.8)), k.s(circle(17.4, 14.4, 3.8)), k.s('M10.2 13.2C11.2 12.4 12.8 12.4 13.8 13.2'), k.s('M2.8 14.2L4.4 7.8C4.7 6.6 5.6 6 6.6 6'), k.s('M21.2 14.2L19.6 7.8C19.3 6.6 18.4 6 17.4 6')]);

  // ── Hands ────────────────────────────────────────────────────────────────
  // ── Raised hand: one outer contour, with short divider strokes hanging
  // between the fingers. Right hand, palm out, thumb on the right.
  // Four slim fingers with round tips (middle tallest, little shortest), a
  // palm, and a thumb that swings out from the index finger's base.
  // The outline is drawn on the fill's skeleton: the same finger centres and
  // heights, the same valley depths, palm and thumb. Its fingers touch, so a
  // single line separates each pair where the fill has a rounded gap.
  const HAND = tr(
    'M5.87 16.7V8.065A1.365 1.365 0 0 1 8.6 8.065V4.865A1.365 1.365 0 0 1 11.33 4.865V3.965A1.365 1.365 0 0 1 14.06 3.965' +
    'V5.265A1.365 1.365 0 0 1 16.79 5.265V14.6C16.79 15.2 17.7 14.9 18.5 13.3L19.05 12.35A1.07 1.07 0 0 1 20.95 13.3' +
    'L19.2 17.4C18.4 19.7 16.3 21.4 12.6 21.4H10.5C7.9 21.4 5.87 19.4 5.87 16.7Z', 1, -1.3, 0);
  const DIVIDERS = [line(8.6, 8.065, 8.6, 13.1), line(11.33, 4.865, 11.33, 12.6), line(14.06, 5.265, 14.06, 12.9)].map((d) => tr(d, 1, -1.3, 0));
  // The fill is built from separate parts: four finger columns standing
  // apart with real gaps, a palm they sink into, and an angled thumb.
  // Fingers about as wide as a stroke-and-a-half with narrow gaps; a palm that
  // narrows toward a flat wrist; a thumb that grows out of the lower palm
  // through a curved web and tapers to a small round tip.
  // Fingers make up almost half the hand's height; the gaps between them are
  // rounded slots that end in round valleys at slightly different depths.
  const FILL_FINGERS = [[6.9, 6.7], [9.85, 3.5], [12.8, 2.6], [15.75, 3.9]].map(([cx, top]) => rect(cx - 1.03, top, 2.06, 14.2 - top, 1.03));
  const FILL_PALM = 'M5.87 12H16.79V16.7C16.79 19.4 15 21.4 12.3 21.4H10.5C7.9 21.4 5.87 19.4 5.87 16.7Z';
  const GAP_SLOTS = [[8.375, 13.1], [11.325, 12.6], [14.275, 12.9]].map(([gx, bottom]) => rect(gx - 0.36, 1, 0.72, bottom - 1, [0, 0, 0.36, 0.36]));
  // The thumb's outer edge sweeps on into the curve of the palm's base, so there is no notch where they meet.
  const FILL_THUMB = 'M16.4 15.1C17.3 14.9 18 14.2 18.5 13.3L19.05 12.35A1.07 1.07 0 0 1 20.95 13.3L19.2 17.4C18.4 19.7 16.3 21.4 12.6 21.4V16Z';
  const HAND_FILL = FILL_FINGERS.concat([FILL_PALM, FILL_THUMB]).map((d) => tr(d, 1, -1.3, 0));
  def('hand.raised', { cat: 'people', tags: 'stop wave hello raise hand moderation report', f: true, slash: true }, (k) =>
    k.fill ? [k.L(0, HAND_FILL.map((d) => k.sf(d, 0.06 + 0.08 * k.w)), GAP_SLOTS.map((d) => k.f(tr(d, 1, -1.3, 0))))] : [k.s(HAND)].concat(DIVIDERS.map((d) => k.s(d))));

  // ── Thumbs up: one mitten contour with four knuckles, plus a D-shaped cuff.
  // Knuckles: shallow arcs strung between notch points, so the notches stay
  // crisp instead of folding back on themselves.
  const knuckles = 'L19.2 10.35A1.38 1.38 0 0 1 19.75 13A1.27 1.27 0 0 1 19.55 15.45A1.27 1.27 0 0 1 19.15 17.85A1.55 1.55 0 0 1 18.2 20.5';
  const MITTEN =
    'M8.4 10.85L13.97 3.95A0.9 0.9 0 0 1 15.6 4.61C15.3 5.6 13.6 8 13.7 9.2C13.8 10 14.2 10.35 14.8 10.35' +
    knuckles + 'C17.9 20.85 17.5 20.95 17 20.95H11.8C9.6 20.95 8.2 20.2 7.6 18.6C6.9 16.4 7 13.4 8.4 10.85Z';
  const CUFF_OPEN = 'M8.4 10.85H7.1C4.9 10.85 3.4 13 3.4 15.6C3.4 18.2 4.9 20.4 7.1 20.4H9.3';
  const CUFF = CUFF_OPEN + 'C8.4 19.9 7.9 19.3 7.6 18.6C6.9 16.4 7 13.4 8.4 10.85Z';
  const thumb = (k, fn) => {
    if (!k.fill) return [k.s(fn(MITTEN)), k.s(fn(CUFF_OPEN))];
    return [k.L(0, [k.sf(fn(MITTEN))]), k.L(0, [k.sf(fn(CUFF))], [k.cut(k.sf(fn(MITTEN)), 0.35 + k.w * 0.3)])];
  };
  def('hand.thumbsup', { cat: 'people', tags: 'like approve good yes agree', f: true }, (k) => thumb(k, (d) => d));
  def('hand.thumbsdown', { cat: 'people', tags: 'dislike disapprove bad no', f: true }, (k) => thumb(k, (d) => rotate(d, 180)));

  def('accessibility', { cat: 'people', tags: 'a11y universal access', f: false, enc: '' }, (k) => [
    k.s(circle(12, 12, 9.6)), k.dot(12, 6.9, 1.35 + k.w * 0.4),
    k.s(pl([6.8, 9.6], [12, 10.6], [17.2, 9.6])), k.s(pl([12, 10.6], [12, 13.4], [9.6, 18])), k.s(line(12, 13.4, 14.4, 18)),
  ]);
});
