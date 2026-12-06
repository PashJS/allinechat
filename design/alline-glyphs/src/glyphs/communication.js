/* Alline Glyphs — communication: bubbles, phone, video, mic, mail, bell. */
(function (fn) {
  if (typeof module === 'object' && module.exports) module.exports = fn;
  else (self.AG_DEFS = self.AG_DEFS || []).push(fn);
})(function (AG) {
  'use strict';
  const { def, C } = AG;
  const { circle, ellipse, rect, crect, arc, line, pl, rpg, pt, tr, mirror, rotate, dotR, check, sparkle } = AG.G;

  // ── Speech bubbles ───────────────────────────────────────────────────────
  // The oval bubble: an ellipse with a small curled foot at bottom-left.
  const OVAL = { cx: 12.1, cy: 11.9, rx: 8.9, ry: 7.5 };
  const onOval = (a) => [OVAL.cx + OVAL.rx * Math.sin((a * Math.PI) / 180), OVAL.cy - OVAL.ry * Math.cos((a * Math.PI) / 180)];
  const [t0x, t0y] = onOval(232), [t1x, t1y] = onOval(204);
  const f = AG.G.fmt;
  const BUBBLE =
    `M${f(t1x)} ${f(t1y)}A${OVAL.rx} ${OVAL.ry} 0 1 0 ${f(t0x)} ${f(t0y)}` +
    `C${f(t0x + 0.55)} ${f(t0y + 0.75)} ${f(t0x + 0.35)} ${f(t0y + 2.05)} 3.75 19.55` +
    `C5.3 19.75 6.9 19.35 ${f(t1x)} ${f(t1y)}Z`;
  const BUBBLE_R = mirror(BUBBLE);
  const BCX = 12.1, BCY = 11.9; // optical centre of the body

  // The rectangular bubble: rounded rect with a small right-angled tail.
  const rectBubble = (x0, y0, x1, y1, r, tx, tip, side) => {
    // side 'l': vertical edge on the left of the tail; 'r': mirrored.
    if (side === 'l') {
      return `M${f(x0 + r)} ${f(y0)}H${f(x1 - r)}A${r} ${r} 0 0 1 ${f(x1)} ${f(y0 + r)}V${f(y1 - r)}A${r} ${r} 0 0 1 ${f(x1 - r)} ${f(y1)}` +
        `H${f(tx + tip)}L${f(tx)} ${f(y1 + tip)}V${f(y1)}H${f(x0 + r)}A${r} ${r} 0 0 1 ${f(x0)} ${f(y1 - r)}V${f(y0 + r)}A${r} ${r} 0 0 1 ${f(x0 + r)} ${f(y0)}Z`;
    }
    return `M${f(x0 + r)} ${f(y0)}H${f(x1 - r)}A${r} ${r} 0 0 1 ${f(x1)} ${f(y0 + r)}V${f(y1 - r)}A${r} ${r} 0 0 1 ${f(x1 - r)} ${f(y1)}` +
      `H${f(tx)}V${f(y1 + tip)}L${f(tx - tip)} ${f(y1)}H${f(x0 + r)}A${r} ${r} 0 0 1 ${f(x0)} ${f(y1 - r)}V${f(y0 + r)}A${r} ${r} 0 0 1 ${f(x0 + r)} ${f(y0)}Z`;
  };
  const RBUBBLE = rectBubble(3.2, 4.3, 20.8, 17.2, 3.9, 8.1, 2.9, 'l');

  const bubbleDef = (name, shape, extra) =>
    def(name, Object.assign({ cat: 'communication', f: true }, extra.meta), (k) =>
      k.solid([k.o(shape)], extra.inner ? extra.inner(k) : [], { innerLv: 0 }));

  bubbleDef('bubble.left', BUBBLE, { meta: { tags: 'chat message comment talk speech', badge: ['dot'], dotAt: [19.4, 4.6] } });
  bubbleDef('bubble.right', BUBBLE_R, { meta: { tags: 'chat message comment talk speech', badge: ['dot'], dotAt: [19.4, 4.6] } });
  bubbleDef('bubble', RBUBBLE, { meta: { tags: 'chat message comment speech rectangle', badge: ['dot'], dotAt: [19.6, 4.9] } });
  bubbleDef('text.bubble', RBUBBLE, {
    meta: { tags: 'chat message text comment feedback' },
    inner: (k) => [k.s(line(7.6, 8.6, 16.4, 8.6)), k.s(line(7.6, 12.6, 13.4, 12.6))],
  });
  bubbleDef('ellipsis.bubble', BUBBLE, {
    meta: { tags: 'typing chat more' },
    inner: (k) => [7.7, 12.1, 16.5].map((x) => k.dot(x, BCY, dotR(k.w) * 0.95)),
  });
  bubbleDef('quote.bubble', BUBBLE, {
    meta: { tags: 'quote reply chat' },
    inner: (k) => [9.1, 14.6].flatMap((x) => [k.dot(x, 10.5, 1.25 + k.w * 0.35), k.s(`M${x + 1.5} 10.6C${x + 1.5} 12.4 ${x + 0.6} 13.7 ${x - 1} 14.5`)]),
  });
  bubbleDef('exclamationmark.bubble', BUBBLE, {
    meta: { tags: 'report alert chat' },
    inner: (k) => [k.s(line(BCX, 8.2, BCX, 12.7)), k.dot(BCX, 15.6, dotR(k.w) * 0.9)],
  });
  bubbleDef('plus.bubble', BUBBLE, {
    meta: { tags: 'new chat compose add comment' },
    inner: (k) => [k.s(line(BCX, BCY - 3.6, BCX, BCY + 3.6)), k.s(line(BCX - 3.6, BCY, BCX + 3.6, BCY))],
  });
  bubbleDef('checkmark.bubble', BUBBLE, {
    meta: { tags: 'read seen delivered chat' },
    inner: (k) => [k.s(check(BCX, BCY + 0.1, 7))],
  });
  bubbleDef('heart.bubble', BUBBLE, {
    meta: { tags: 'love reaction chat' },
    inner: (k) => [k.o(tr('M12 19.6C9.3 17.6 3.2 13.6 3.2 8.9C3.2 6.1 5.3 4.2 7.7 4.2C9.6 4.2 11.1 5.3 12 6.9C12.9 5.3 14.4 4.2 16.3 4.2C18.7 4.2 20.8 6.1 20.8 8.9C20.8 13.6 14.7 17.6 12 19.6Z', 0.38, 0.1, 0))],
  });
  bubbleDef('sparkles.bubble', BUBBLE, {
    meta: { tags: 'ai assistant smart reply chat' },
    inner: (k) => [k.o(sparkle(13, 12.5, 3.7)), k.o(sparkle(8.7, 8.9, 1.5))],
  });

  // Two oval bubbles, and the two rectangular ones that are Alline's Chats mark.
  // The front bubble always cuts the back one.
  const twoBubbles = (name, tags, back, front) =>
    def(name, { cat: 'communication', tags, f: true }, (k) => [
      k.L(1, [k.o(back)], [k.cut(k.sf(front))]),
      k.L(0, [k.o(front)]),
    ]);
  twoBubbles('bubble.left.and.bubble.right', 'chats conversations messages discussion',
    tr(BUBBLE, 0.68, -3.4, 2.6), tr(BUBBLE_R, 0.6, 4.6, -3.6));
  twoBubbles('bubble.2', 'chats conversations messages group',
    rectBubble(3.1, 4.9, 16.3, 15.3, 3.4, 5.6, 2.2, 'l'), rectBubble(9.7, 8.3, 20.9, 17.5, 3.4, 18.3, 2.4, 'r'));
  AG.alias('bubbles', 'bubble.2');

  // ── Phone ────────────────────────────────────────────────────────────────
  // The handset is mirror-symmetric across the anti-diagonal (x + y = 24):
  // the mouthpiece is the earpiece reflected. Draw half, reflect the rest.
  const HALF = [
    // [c1, c2, end] cubic segments, starting from the back of the handle on the axis.
    [[5.83, 12.93], [3.62, 11.2], [3.62, 7.5]],      // back, sweeping up to the earpiece
    [[3.65, 5.4], [4.75, 3.65], [6.35, 3.65]],       // earpiece cap
    [[6.9, 3.65], [7.13, 3.94], [7.4, 4.3]],
    [[8.12, 5.28], [8.83, 6.27], [9.55, 7.25]],      // earpiece inner face, long and straight
    [[9.9, 7.74], [10.1, 8.16], [9.75, 8.65]],       // knuckle
    [[9.5, 9.0], [9.25, 9.35], [9.0, 9.7]],          // step back into the handle
    [[8.55, 10.32], [8.55, 10.78], [8.95, 11.22]],   // notch, softly rounded
    [[9.45, 11.85], [10.11, 12.61], [10.75, 13.25]], // inner edge of the handle (concave), to the axis
  ];
  const HANDSET = (() => {
    const B = [8.45, 15.55];
    const R = (p) => [24 - p[1], 24 - p[0]];
    const P = (p) => AG.G.P2(p);
    let d = 'M' + P(B);
    for (const [c1, c2, e] of HALF) d += 'C' + P(c1) + ' ' + P(c2) + ' ' + P(e);
    // Walk the half back to front, reflected.
    const pts = [B].concat(HALF.map((h) => h[2]));
    for (let i = HALF.length - 1; i >= 0; i--) {
      const [c1, c2] = HALF[i];
      d += 'C' + P(R(c2)) + ' ' + P(R(c1)) + ' ' + P(R(pts[i]));
    }
    return d + 'Z';
  })();
  const phoneArrow = (k, inward) => {
    const a = [13.9, 10.1], b = [20.6, 3.4];
    const [from, to] = inward ? [b, a] : [a, b];
    const head = inward
      ? pl([a[0], a[1] - 5.2], a, [a[0] + 5.2, a[1]])
      : pl([b[0] - 5.2, b[1]], b, [b[0], b[1] + 5.2]);
    return [k.s(line(...from, ...to)), k.s(head)];
  };
  def('phone', { cat: 'communication', tags: 'call telephone voice', f: true, enc: 'cs', es: 0.56, encFill: true, ec: C.green, mc: undefined, slash: true, badge: ['plus', 'checkmark'], badgeAt: [17.4, 6.6] },
    (k) => [k.o(HANDSET)]);
  def('phone.arrow.up.right', { cat: 'communication', tags: 'outgoing call dial', f: true },
    (k) => [k.L(0, [k.o(tr(HANDSET, 0.84, -1.8, 1.8))]), k.L(0, phoneArrow(k, false))]);
  def('phone.arrow.down.left', { cat: 'communication', tags: 'incoming missed call', f: true },
    (k) => [k.L(0, [k.o(tr(HANDSET, 0.84, -1.8, 1.8))]), k.L(0, phoneArrow(k, true), [], { mc: C.red })]);
  const HANGUP = AG.G.xformPath(rotate(HANDSET, 135, 12, 12), { sx: 1.05, sy: 0.86, tx: 12 - 12 * 1.05, ty: 12 - 12 * 0.86 + 2.3 });
  def('phone.down', { cat: 'communication', tags: 'end call hang up decline', f: true, enc: 'c', es: 0.54, encFill: true, ec: C.red },
    (k) => [k.o(HANGUP)]);
  def('phone.connection', { cat: 'communication', tags: 'calling ringing connecting', f: true },
    (k) => [k.L(0, [k.o(tr(HANDSET, 0.86, -1.6, 1.6))]), k.L(1, [k.s(arc(13.4, 10.6, 4.2, 0, 90)), k.s(arc(13.4, 10.6, 8, 0, 90))])]);

  // ── Video ────────────────────────────────────────────────────────────────
  const CAM_BODY = rect(1.9, 6, 13.9, 12, 3.3);
  const CAM_HORN = rpg([[17.6, 10.2], [21.9, 7.6], [21.9, 16.4], [17.6, 13.8]], [1.1, 1.6, 1.6, 1.1]);
  def('video', { cat: 'communication', tags: 'camera facetime call film record', f: true, slash: [3, 3.2, 21, 20.8], enc: 'c', es: 0.52, encFill: true, ec: C.green, badge: ['plus', 'checkmark'], badgeAt: [17.6, 17.4] },
    (k) => [k.o(CAM_BODY), k.o(CAM_HORN)]);

  // ── Microphone ───────────────────────────────────────────────────────────
  const MIC_CAP = crect(12, 8.1, 6.6, 11.6, 3.3);
  def('mic', { cat: 'communication', tags: 'microphone record voice audio dictate', f: true, slash: [4.4, 3, 19.6, 21], enc: 'cs', es: 0.58, encFill: true, ec: C.orange },
    (k) => [k.o(MIC_CAP), k.s(arc(12, 11.2, 6.6, 270, 90)), k.s(line(12, 17.8, 12, 20.8)), k.s(line(8.6, 20.8, 15.4, 20.8))]);

  // ── Mail ─────────────────────────────────────────────────────────────────
  const ENV = rect(2.75, 5.55, 18.5, 12.9, 2);
  const FLAP = 'M3.6 6.5L10.6 12.6C11.4 13.3 12.6 13.3 13.4 12.6L20.4 6.5';
  const FOLDS = [line(3.6, 17.5, 9.4, 11.7), line(20.4, 17.5, 14.6, 11.7)];
  def('envelope', { cat: 'communication', tags: 'mail email message letter inbox', f: true, badge: ['dot'], dotAt: [19.6, 5.4], enc: 'c', es: 0.56, ec: C.blue },
    (k) => k.solid([k.o(ENV)], [k.s(FLAP)].concat(FOLDS.map((d) => k.s(d))), { innerLv: 0 }));
  def('envelope.open', { cat: 'communication', tags: 'mail read opened letter', f: true },
    (k) => k.solid([k.o(rpg([[2.4, 10.2], [12, 3.2], [21.6, 10.2], [21.6, 20.6], [2.4, 20.6]], [2.4, 2, 2.4, 2.8, 2.8]))],
      [k.s(rpg([[3.2, 11], [12, 16.6], [20.8, 11]], 1.4, false))], { innerLv: 0 }));
  def('paperplane', { cat: 'communication', tags: 'send message share telegram', f: true, enc: 'c', es: 0.55, ed: [-0.4, 0.4], encFill: true, ec: C.blue },
    (k) => k.solid([k.o(rpg([[21.1, 2.9], [14.1, 21.2], [10.6, 13.4], [2.8, 9.9]], [1.1, 1.6, 0.4, 1.6]))],
      [k.s(line(10.9, 13.1, 16.6, 7.4))], { innerLv: 0 }));
  def('tray', { cat: 'communication', tags: 'inbox mail', f: true },
    (k) => k.solid([k.o(rect(2.5, 4.6, 19, 14.8, 3.2))],
      [k.s('M3 12.6H7.3C7.9 12.6 8.3 13 8.5 13.6C8.9 14.9 10.2 15.8 12 15.8C13.8 15.8 15.1 14.9 15.5 13.6C15.7 13 16.1 12.6 16.7 12.6H21')], { innerLv: 0 }));
  const TRAY_OPEN = 'M7.4 9.2H6.4C5.5 9.2 4.8 9.7 4.5 10.5L2.6 15.4V18C2.6 19.3 3.7 20.4 5 20.4H19C20.3 20.4 21.4 19.3 21.4 18V15.4L19.5 10.5C19.2 9.7 18.5 9.2 17.6 9.2H16.6';
  const TRAY_LIP = 'M2.8 15.4H7.4C7.9 15.4 8.2 15.7 8.4 16.2C8.8 17.3 10.2 18 12 18C13.8 18 15.2 17.3 15.6 16.2C15.8 15.7 16.1 15.4 16.6 15.4H21.2';
  def('tray.and.arrow.down', { cat: 'communication', tags: 'inbox download save receive' }, (k) => [
    k.L(0, [k.s(TRAY_OPEN), k.s(TRAY_LIP)]),
    k.L(0, [k.s(line(12, 2.6, 12, 12.6)), k.s(pl([8.6, 9.3], [12, 12.7], [15.4, 9.3]))]),
  ]);
  def('tray.and.arrow.up', { cat: 'communication', tags: 'outbox upload send' }, (k) => [
    k.L(0, [k.s(TRAY_OPEN), k.s(TRAY_LIP)]),
    k.L(0, [k.s(line(12, 12.6, 12, 2.6)), k.s(pl([8.6, 6], [12, 2.6], [15.4, 6]))]),
  ]);

  // ── Bell ─────────────────────────────────────────────────────────────────
  // Bell: small knob, upright sides, a flared rim, and a U-shaped clapper.
  const BELL =
    'M10.5 6C8.2 6.6 6.75 8.6 6.75 11.2V13.8C6.75 15 6.1 15.8 5 16.6C4.2 17.2 4.4 17.6 5.2 17.6H18.8' +
    'C19.6 17.6 19.8 17.2 19 16.6C17.9 15.8 17.25 15 17.25 13.8V11.2C17.25 8.6 15.8 6.6 13.5 6A1.7 1.7 0 1 0 10.5 6Z';
  const CLAPPER = 'M9.3 17.6V18.7A2.7 2.7 0 0 0 14.7 18.7V17.6';
  def('bell', { cat: 'communication', tags: 'notification alert alarm ring', f: true, slash: true, badge: ['dot'], dotAt: [18.2, 5.4], enc: 'cs', es: 0.58, encFill: true, ec: C.red },
    // In the fill, a thin gap separates the clapper from the rim above it.
    (k) => (k.fill
      ? [k.L(0, [k.sf(BELL)]), k.L(0, [k.sf(CLAPPER + 'Z')], [k.cut(k.sf(BELL), 0.3 + 0.25 * k.w)])]
      : [k.o(BELL), k.s(CLAPPER)]));

  // Megaphone: a block at the back, a flaring cone, a tall capsule mouth, a slanted handle.
  def('megaphone', { cat: 'communication', tags: 'announcement channel broadcast loud promote', f: true }, (k) => {
    const back = 'M8.2 7.8H5.2C4 7.8 3 8.8 3 10V13.4C3 14.6 4 15.6 5.2 15.6H8.2Z';
    const top = 'M8.2 7.8C12 7.7 15.6 6.8 18.4 5', bottom = 'M8.2 15.6C12 15.7 15.6 16.6 18.4 18.3';
    const mouth = crect(19.35, 11.65, 1.9, 15.6, 0.95);
    const handle = 'M6.6 15.6L8.4 19.9C8.75 20.7 9.6 20.8 10 20.3C10.25 19.95 10.15 19.6 10.05 19.2L9.2 15.6';
    if (!k.fill) return [k.s(back), k.s(top), k.s(bottom), k.s(mouth), k.s(handle)];
    const cone = top + 'L18.4 18.3C15.6 16.6 12 15.7 8.2 15.6Z';
    return [k.L(0, [k.sf(back), k.sf(cone), k.sf(handle + 'Z')], [k.cut(k.sf(mouth)), k.s(line(8.2, 6, 8.2, 17.4), k.w * 0.6)]), k.L(0, [k.sf(mouth)])];
  });

  def('antenna.radiowaves.left.and.right', { cat: 'communication', tags: 'broadcast signal live podcast cellular', f: false }, (k) => [
    k.L(0, [k.dot(12, 9.6, 1.4 + k.w * 0.55), k.s(line(12, 10.6, 12, 21))]),
    k.L(1, [k.s(arc(12, 9.6, 4.6, 225, 315)), k.s(arc(12, 9.6, 4.6, 45, 135))]),
    k.L(2, [k.s(arc(12, 9.6, 8.6, 220, 320)), k.s(arc(12, 9.6, 8.6, 40, 140))]),
  ]);
  // Waves keep their outer reach and spread apart as the stroke gets heavier.
  const waveRadii = (w) => { const sp = 2.35 + 0.42 * w; return [9.9 - 2 * sp, 9.9 - sp, 9.9]; };
  def('dot.radiowaves.left.and.right', { cat: 'communication', tags: 'broadcast signal wireless nearby', f: false }, (k) => {
    const [r1, r2, r3] = waveRadii(k.w);
    return [
      k.L(0, [k.dot(12, 12, 1.05 + k.w * 0.42)]),
      k.L(1, [k.s(arc(12, 12, r1, 228, 312)), k.s(arc(12, 12, r1, 48, 132))]),
      k.L(1, [k.s(arc(12, 12, r2, 222, 318)), k.s(arc(12, 12, r2, 42, 138))]),
      k.L(2, [k.s(arc(12, 12, r3, 218, 322)), k.s(arc(12, 12, r3, 38, 142))]),
    ];
  });
  def('dot.radiowaves.right', { cat: 'communication', tags: 'nfc contactless pay tap', f: false }, (k) => [
    k.L(0, [k.dot(6.6, 12, 1.5 + k.w * 0.55)]),
    k.L(1, [k.s(arc(6.6, 12, 5.2, 45, 135))]),
    k.L(2, [k.s(arc(6.6, 12, 9.8, 40, 140))]),
  ]);

  def('captions.bubble', { cat: 'communication', tags: 'subtitles cc transcript', f: true },
    (k) => k.solid([k.o(RBUBBLE)], [k.s(line(7.4, 8.8, 11.2, 8.8)), k.s(line(13.6, 8.8, 16.6, 8.8)), k.s(line(7.4, 12.6, 9.2, 12.6)), k.s(line(11.6, 12.6, 16.6, 12.6))], { innerLv: 0 }));
});
