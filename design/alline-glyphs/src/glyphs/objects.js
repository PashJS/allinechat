/* Alline Glyphs — objects: documents, folders, storage, tools, security. */
(function (fn) {
  if (typeof module === 'object' && module.exports) module.exports = fn;
  else (self.AG_DEFS = self.AG_DEFS || []).push(fn);
})(function (AG) {
  'use strict';
  const { def, alias, C } = AG;
  const { circle, ellipse, rect, crect, arc, line, pl, rpg, pt, tr, mirror, rotate, dotR, fmt, check, sparkle } = AG.G;
  const f = fmt;

  // ── Documents ────────────────────────────────────────────────────────────
  /** A page with a folded top-right corner. Returns [outline, fold]. */
  function page(x0, y0, x1, y1, r, fx, fy) {
    const outline = `M${f(x0 + r)} ${f(y0)}H${f(fx)}L${f(x1)} ${f(fy - 0.7)}V${f(y1 - r)}` +
      `C${f(x1)} ${f(y1 - r * 0.45)} ${f(x1 - r * 0.45)} ${f(y1)} ${f(x1 - r)} ${f(y1)}H${f(x0 + r)}` +
      `C${f(x0 + r * 0.45)} ${f(y1)} ${f(x0)} ${f(y1 - r * 0.45)} ${f(x0)} ${f(y1 - r)}V${f(y0 + r)}` +
      `C${f(x0)} ${f(y0 + r * 0.45)} ${f(x0 + r * 0.45)} ${f(y0)} ${f(x0 + r)} ${f(y0)}Z`;
    const fold = `M${f(fx)} ${f(y0 + 0.3)}V${f(fy - 1.1)}C${f(fx)} ${f(fy - 0.45)} ${f(fx + 0.55)} ${f(fy)} ${f(fx + 1.1)} ${f(fy)}H${f(x1 - 0.3)}`;
    return [outline, fold];
  }
  const DOC = page(5.6, 3.6, 18.4, 20.4, 2.4, 13, 10);
  const docGlyph = (name, tags, inner, meta) =>
    def(name, Object.assign({ cat: 'objects', tags, f: true }, meta || {}), (k) =>
      k.solid([k.o(DOC[0])], [k.s(DOC[1])].concat(inner ? inner(k) : []), { innerLv: 0 }));
  docGlyph('doc', 'file document page', null, { badge: ['plus', 'arrow'], badgeAt: [17.8, 18] });
  docGlyph('doc.text', 'file document text notes', (k) => [k.s(line(8.7, 14.3, 15.3, 14.3)), k.s(line(8.7, 17.1, 15.3, 17.1))]);
  alias('text.document', 'doc.text');
  docGlyph('doc.plaintext', 'file text lines', (k) => [k.s(line(8.7, 11.6, 11, 11.6)), k.s(line(8.7, 14.3, 15.3, 14.3)), k.s(line(8.7, 17.1, 15.3, 17.1))]);
  docGlyph('doc.zipper', 'archive zip compressed file', (k) => [5.5, 7.3, 9.1, 10.9, 12.7].map((y, i) => k.s(line(i % 2 ? 9.6 : 8.4, y, i % 2 ? 10.8 : 9.6, y), k.w * 0.8)).concat([k.o(crect(9.6, 16.4, 3, 3.6, 0.9))]));
  docGlyph('doc.badge.ellipsis', 'file more options', (k) => [8.8, 12, 15.2].map((x) => k.dot(x, 16, dotR(k.w))));

  // Two stacked pages; the front page cuts the one behind it.
  const BACK = page(9.5, 2.45, 19.5, 17.6, 2, 14.6, 8);
  const FRONT = page(4.5, 6.5, 15.5, 21.7, 2, 9.7, 12.9);
  def('doc.on.doc', { cat: 'objects', tags: 'copy duplicate clone files', f: true }, (k) => [
    k.L(1, [k.o(BACK[0])].concat(k.fill ? [] : [k.s(BACK[1])]), [k.cut(k.sf(FRONT[0]))].concat(k.fill ? [k.s(BACK[1])] : [])),
    k.L(0, [k.o(FRONT[0])].concat(k.fill ? [] : [k.s(FRONT[1])]), k.fill ? [k.s(FRONT[1])] : []),
  ]);

  // A page with a heading letter, two lines and a picture block.
  const SHEET = rect(5, 3, 14, 17.85, 2.4);
  def('doc.richtext', { cat: 'objects', tags: 'pdf rich text page article', f: true }, (k) => {
    const A = [k.s(pl([8.2, 11], [9.85, 6.3], [11.5, 11]), k.w * 0.68), k.s(line(8.8, 9.35, 10.9, 9.35), k.w * 0.68)];
    const lines = [k.s(line(13.2, 7, 16, 7), k.w * 0.85), k.s(line(13.2, 9.8, 16, 9.8), k.w * 0.85)];
    const pic = { add: [k.f(rect(7.6, 12.7, 8.8, 4.7, 0.6))], sub: [k.f(circle(10.4, 14.3, 0.95)), k.f('M7.6 17.4L10 15.4L11.6 16.6L13.6 14.6L16.4 17.4Z')] };
    if (!k.fill) return [k.L(0, [k.s(SHEET)]), k.L(0, A.concat(lines, [pic]))];
    return [k.L(0, [k.sf(SHEET)], A.concat(lines, [k.f(rect(7.6, 12.7, 8.8, 4.7, 0.6))]))];
  });
  alias('richtext.page', 'doc.richtext');

  def('note.text', { cat: 'objects', tags: 'notes memo', f: true }, (k) =>
    k.solid([k.o(rect(3.4, 3.6, 17.2, 16.8, 3))], [k.s(line(3.6, 8, 20.4, 8)), k.s(line(7, 12, 17, 12)), k.s(line(7, 15.6, 13.6, 15.6))], { innerLv: 0 }));
  def('list.clipboard', { cat: 'objects', tags: 'clipboard checklist tasks', f: true }, (k) =>
    k.solid([k.o('M8.4 4.6H6.8C5.6 4.6 4.6 5.6 4.6 6.8V19.2C4.6 20.4 5.6 21.4 6.8 21.4H17.2C18.4 21.4 19.4 20.4 19.4 19.2V6.8C19.4 5.6 18.4 4.6 17.2 4.6H15.6')],
      [k.s(line(9, 11, 15, 11)), k.s(line(9, 14.4, 15, 14.4)), k.s(line(9, 17.8, 13, 17.8))], { innerLv: 0 }).concat([k.L(0, [k.o(crect(12, 4.4, 7.2, 3.2, 1.6))])]));

  // ── Folders, archive, tray ───────────────────────────────────────────────
  const FOLDER = 'M3 6.8C3 5.6 3.9 4.6 5.1 4.6H7.8C8.6 4.6 9.2 4.9 9.8 5.4L10.3 5.9C10.7 6.2 11.2 6.4 11.8 6.4H18.8C20 6.4 21 7.4 21 8.6V18C21 19.2 20 20.2 18.8 20.2H5.2C4 20.2 3 19.2 3 18Z';
  def('folder', { cat: 'objects', tags: 'directory files archive', f: true, badge: ['plus', 'minus', 'questionmark'], badgeAt: [18, 18] }, (k) =>
    k.fill ? [k.L(0, [k.sf(FOLDER)], [k.s(line(1, 9, 23, 9), k.w * 0.6)])] : [k.s(FOLDER), k.s(line(5, 9, 19, 9))]);
  def('archivebox', { cat: 'objects', tags: 'archive storage box', f: true }, (k) => {
    const lid = rect(2.9, 4, 18.2, 3.8, 1.2);
    const box = 'M4.5 7.8V17.9C4.5 19.2 5.6 20.3 6.9 20.3H17.1C18.4 20.3 19.5 19.2 19.5 17.9V7.8';
    const handle = line(9, 11.6, 15, 11.6);
    if (!k.fill) return [k.s(lid), k.s(box), k.s(handle)];
    return [k.L(0, [k.sf(lid)]), k.L(0, [k.sf(box + 'Z')], [k.cut(k.sf(lid), k.w * 0.4), k.s(handle)])];
  });

  // ── Bookmark, tag, flag, pin ─────────────────────────────────────────────
  const BOOKMARK = 'M6.65 20.3V5.2C6.65 4.3 7.35 3.6 8.25 3.6H15.75C16.65 3.6 17.35 4.3 17.35 5.2V20.3L12 15.6Z';
  def('bookmark', { cat: 'objects', tags: 'save favorite read later', f: true, slash: true }, (k) => [k.o(BOOKMARK)]);
  const TAG = rpg([[13, 3.45], [17.5, 3.45], [20.95, 6.9], [20.95, 11.6], [11.25, 21.3], [3.2, 13.25]], [1, 1.6, 1.6, 1.4, 2.6, 2.6]);
  def('tag', { cat: 'objects', tags: 'label price category', f: true }, (k) =>
    k.fill ? [k.L(0, [k.sf(TAG)], [k.f(circle(16.7, 7.8, 1.25))])] : [k.s(TAG), k.f(circle(16.7, 7.8, 1.25))]);
  const FLAG = 'M5.3 4.4C7.2 3.4 9.2 3.3 11.3 4.1C13.4 4.9 15.3 5.1 17.3 4.3C18.2 3.9 19 4.4 19 5.4V13.3C19 14 18.6 14.5 18 14.8C15.8 15.7 13.6 15.6 11.4 14.8C9.3 14 7.3 14.1 5.3 15.1';
  def('flag', { cat: 'objects', tags: 'report mark priority', f: true, slash: true }, (k) =>
    [k.fill ? k.sf(FLAG + 'Z') : k.s(FLAG), k.s(line(5.3, 3.6, 5.3, 21))]);
  const PIN = 'M8.4 3.4H15.6C15.9 3.4 16.05 3.8 15.8 4L13.6 5.6V10.3C16 10.6 17.7 12.4 17.8 14.4C17.8 14.9 17.5 15.2 17 15.2H7' +
    'C6.5 15.2 6.2 14.9 6.2 14.4C6.3 12.4 8 10.6 10.4 10.3V5.6L8.2 4C7.95 3.8 8.1 3.4 8.4 3.4Z';
  def('pin', { cat: 'objects', tags: 'pushpin pinned keep top', f: true, slash: true }, (k) => {
    const needle = `M${f(12 - k.w * 0.55)} 15.2L${f(12 - k.w * 0.25)} 20.7Q12 21.7 ${f(12 + k.w * 0.25)} 20.7L${f(12 + k.w * 0.55)} 15.2Z`;
    return [k.o(PIN), k.f(needle)];
  });

  // ── Paperclip & link ─────────────────────────────────────────────────────
  const CLIP = rotate(
    'M10.8 8.2V16A1.4 1.4 0 0 0 13.6 16V5.6A2.6 2.6 0 0 0 8.4 5.6V17.4A3.6 3.6 0 0 0 15.6 17.4V9.8', 45, 12, 12);
  def('paperclip', { cat: 'objects', tags: 'attach attachment file', f: false }, (k) => [k.s(tr(CLIP, 1.12, 0.2, 0.2))]);
  // Link: two identical C-shaped stadiums on the diagonal, point-symmetric
  // about the centre; each opens where the other passes through it.
  const LINK_A = 'M17.05 13.35L19.8 10.6A4.53 4.53 0 0 0 13.4 4.2L9.86 7.74A4.53 4.53 0 0 0 12.6 15.47';
  const LINK_B = rotate(LINK_A, 180, 12, 12);
  def('link', { cat: 'objects', tags: 'url chain hyperlink connect', f: false, enc: 'c', es: 0.6 }, (k) => [k.sb(LINK_A), k.sb(LINK_B)]);

  // ── Trash ────────────────────────────────────────────────────────────────
  const CAN = 'M5.8 6.5L6.62 19.3C6.7 20.2 7.4 20.9 8.3 20.9H15.7C16.6 20.9 17.3 20.2 17.38 19.3L18.2 6.5';
  const HANDLE = 'M9 6.5V4.7C9 4 9.6 3.4 10.3 3.4H13.7C14.4 3.4 15 4 15 4.7V6.5';
  const SLATS = [line(9.15, 9.4, 9.5, 18.3), line(12, 9.4, 12, 18.3), line(14.85, 9.4, 14.5, 18.3)];
  def('trash', { cat: 'objects', tags: 'delete remove bin garbage', f: true, slash: true, enc: 'c', es: 0.56, ec: C.red }, (k) => {
    if (!k.fill) return [k.s(line(4.2, 6.5, 19.8, 6.5)), k.s(HANDLE), k.s(CAN)].concat(SLATS.map((d) => k.s(d)));
    return [k.L(0, [k.s(line(4.2, 6.5, 19.8, 6.5)), k.s(HANDLE)]), k.L(0, [k.sf(CAN + 'Z')], [k.cut(k.s(line(4.2, 6.5, 19.8, 6.5)), k.w * 0.4)].concat(SLATS.map((d) => k.s(d, k.w * 0.8))))];
  });

  // ── Settings gears ───────────────────────────────────────────────────────
  // gear: a toothed rim with three spokes. gearshape: eight broad teeth, a hub.
  def('gear', { cat: 'objects', tags: 'settings preferences options cog', f: false }, (k) => {
    const teeth = Array.from({ length: 24 }, (_, i) => k.s(line(...pt(12, 12, 8.1, i * 15), ...pt(12, 12, 9.55, i * 15)), k.w * 0.8));
    const spokes = [90, 210, 330].map((a) => k.s(line(12, 12, ...pt(12, 12, 7.3, a)), k.w * 0.85));
    return [k.L(0, [k.s(circle(12, 12, 7.4))].concat(teeth, spokes, [k.dot(12, 12, k.w * 0.95)]), [k.f(circle(12, 12, 0.5))])];
  });
  const GEARSHAPE = (() => {
    const R = 9.5, r = 7.3, pts = [], rad = [];
    for (let i = 0; i < 8; i++) {
      const a = i * 45;
      pts.push(pt(12, 12, r, a - 13.5), pt(12, 12, R, a - 7.8), pt(12, 12, R, a + 7.8), pt(12, 12, r, a + 13.5));
      rad.push(0.6, 0.7, 0.7, 0.6);
    }
    return rpg(pts, rad);
  })();
  def('gearshape', { cat: 'objects', tags: 'settings preferences options cog', f: true }, (k) =>
    k.fill ? [k.L(0, [k.sf(GEARSHAPE)], [k.f(circle(12, 12, 3))])] : [k.s(GEARSHAPE), k.s(circle(12, 12, 2.9))]);
  def('gearshape.2', { cat: 'objects', tags: 'settings advanced', f: true }, (k) => {
    const big = tr(GEARSHAPE, 0.72, -2.6, 2.4), small = tr(GEARSHAPE, 0.46, 6, -5.6);
    if (k.fill) return [k.L(0, [k.sf(big)], [k.f(tr(circle(12, 12, 3), 0.72, -2.6, 2.4))]), k.L(1, [k.sf(small)], [k.cut(k.sf(big)), k.f(tr(circle(12, 12, 3), 0.46, 6, -5.6))])];
    return [k.L(0, [k.s(big), k.s(tr(circle(12, 12, 2.9), 0.72, -2.6, 2.4))]), k.L(1, [k.s(small), k.s(tr(circle(12, 12, 2.9), 0.46, 6, -5.6))], [k.cut(k.sf(big))])];
  });

  // ── Gift ─────────────────────────────────────────────────────────────────
  // Gift: lid, box, a ribbon down the middle, and two teardrop loops that
  // dip into the ribbon at the centre.
  const BOW_L = 'M7.5 8.15C6.5 7.2 6.2 5.9 6.6 4.7C7.1 3.4 8.2 2.95 9.3 2.95C11 2.95 12 4.6 12 8.15';
  const BOW_R = mirror(BOW_L);
  def('gift', { cat: 'objects', tags: 'present birthday reward', f: true }, (k) => {
    const lid = rect(3.6, 8.15, 16.9, 4.55, 1.5);
    const box = 'M5.05 12.7V18.9C5.05 20.2 6.15 21.3 7.45 21.3H16.5C17.8 21.3 18.9 20.2 18.9 18.9V12.7';
    const bows = [k.s(BOW_L), k.s(BOW_R)];
    if (!k.fill) return [k.s(lid), k.s(box), k.s(line(12, 8.15, 12, 21.3), k.w * 1.1)].concat(bows);
    return [k.L(0, [k.sf(lid), k.sf(box + 'Z')], [k.s(line(10.85, 6, 10.85, 23), k.w * 0.5), k.s(line(13.15, 6, 13.15, 23), k.w * 0.5), k.s(line(2, 12.75, 22, 12.75), k.w * 0.5)]), k.L(0, bows)];
  });

  // ── Lock & shield ────────────────────────────────────────────────────────
  const LOCK_BODY = rect(6.2, 10.5, 11.6, 9.9, 2.1);
  def('lock', { cat: 'objects', tags: 'secure private password locked encryption', f: true, slash: true, enc: 'c', es: 0.56 }, (k) =>
    [k.s('M8.4 10.5V6.9A3.6 3.6 0 0 1 15.6 6.9V10.5'), k.o(LOCK_BODY)]);
  def('lock.open', { cat: 'objects', tags: 'unlocked unsecure open', f: true }, (k) =>
    [k.s('M8.4 10.5V6.9A3.6 3.6 0 0 1 15.4 5.8'), k.o(LOCK_BODY)]);
  const SHIELD = 'M12 3.3L18.4 5.7C18.9 5.9 19.2 6.3 19.2 6.9V12.8C19.2 16.2 16.6 18.2 12 20.8C7.4 18.2 4.8 16.2 4.8 12.8V6.9C4.8 6.3 5.1 5.9 5.6 5.7Z';
  def('shield', { cat: 'objects', tags: 'security protection privacy safe', f: true, slash: true }, (k) => [k.o(SHIELD)]);
  def('checkmark.shield', { cat: 'objects', tags: 'verified secure protected', f: true }, (k) =>
    k.solid([k.o(SHIELD)], [k.s(check(12, 11.8, 6.6))], { innerLv: 0, mc: undefined }));
  def('lock.shield', { cat: 'objects', tags: 'security privacy encrypted', f: true }, (k) =>
    k.solid([k.o(SHIELD)], [k.s('M10.2 11V9.6A1.8 1.8 0 0 1 13.8 9.6V11'), k.o(rect(9.1, 11, 5.8, 4.6, 1))].map((x) => Object.assign({}, x)), { innerLv: 0 }));
  // Key: a round bow with a hole, and a blade with two teeth.
  const KEY = 'M12 2.6A4.6 4.6 0 0 1 13.45 11.57V19.6L12 21.2L10.55 19.6V18.4L11.6 17.4L10.55 16.4V15.4L11.6 14.4L10.55 13.4V11.57A4.6 4.6 0 0 1 12 2.6Z';
  def('key', { cat: 'objects', tags: 'password access credential passkey', f: true }, (k) => {
    const d = rotate(KEY, 45, 12, 12), hole = rotate(circle(12, 6.3, 1.25), 45, 12, 12);
    return k.fill ? [k.L(0, [k.sf(d)], [k.f(hole)])] : [k.s(d), k.s(hole, k.w * 0.8)];
  });

  // ── Tools ────────────────────────────────────────────────────────────────
  // Adjustable wrench: a solid head with an angled jaw, a separate sliding
  // lower jaw, three thumbscrew grooves, and a rounded handle with a hole.
  const WRENCH =
    'M3.65 16.23L11 10.6C11.5 9.6 11.5 7.2 12 5.6C12.7 3.4 14.5 2.3 16.4 2.3C18.2 2.3 19.6 3 20.6 4.5L16.9 5.6' +
    'C16.4 5.8 16.3 6.5 16.5 7L18.1 11.75L14.9 12.3C14.2 12.4 13.7 12.9 13.3 13.5L8.05 20.87A3.2 3.2 0 1 1 3.65 16.23Z';
  const JAW = 'M18.9 8.3L21.5 7.55C21.7 9.4 21 11 19.5 11.9Z';
  const GROOVES = [line(13.5, 8.3, 15.5, 7.75), line(13.75, 9.3, 15.75, 8.75), line(14, 10.3, 16, 9.75)];
  def('wrench.adjustable', { cat: 'objects', tags: 'tools settings fix repair wrench', f: true }, (k) => [
    k.L(0, [k.sf(WRENCH, k.w * 0.35), k.sf(JAW, k.w * 0.35)], [k.f(circle(5.85, 18.55, 1.05))].concat(GROOVES.map((d) => k.s(d, 0.62)))),
  ]);
  alias('wrench', 'wrench.adjustable');
  // Hammer: a head with a flat face and a tapered claw, on a diagonal handle.
  const HAMMER_HEAD = 'M6.3 3.6H14.8C15.5 3.6 16.1 3.9 16.6 4.4L18.4 6.2C18.7 6.5 18.5 7 18.1 7H6.3C5.6 7 5 6.4 5 5.7V4.9C5 4.2 5.6 3.6 6.3 3.6Z';
  def('hammer', { cat: 'objects', tags: 'tools build construct', f: true }, (k) => {
    const head = rotate(HAMMER_HEAD, 45, 12, 12), handle = rotate(crect(11.7, 14.2, 2.6, 12.6, 1.3), 45, 12, 12);
    return k.fill ? [k.L(0, [k.sf(head)]), k.L(0, [k.sf(handle)], [k.cut(k.sf(head), 0.5)])] : [k.L(0, [k.s(head)]), k.L(0, [k.s(handle)], [k.cut(k.sf(head), 0.35)])];
  });
  /** A solid pencil: eraser cap, gap, body, pointed tip. Centered at (cx, cy), running at 45°. */
  const pencilShapes = (cx, cy, L, W, gap) => {
    const x0 = cx - W / 2, x1 = cx + W / 2, top = cy - L / 2, cap = W * 1.05, tip = W * 1.55;
    return [
      rect(x0, top, W, cap, [W / 2, W / 2, 0.25, 0.25]),
      `M${f(x0)} ${f(top + cap + gap)}H${f(x1)}V${f(cy + L / 2 - tip)}L${f(cx + W * 0.12)} ${f(cy + L / 2 - 0.1)}Q${f(cx)} ${f(cy + L / 2 + 0.25)} ${f(cx - W * 0.12)} ${f(cy + L / 2 - 0.1)}L${f(x0)} ${f(cy + L / 2 - tip)}Z`,
    ].map((d) => rotate(d, 45, cx, cy));
  };
  def('pencil', { cat: 'editing', tags: 'edit write rename compose', f: false }, (k) => pencilShapes(12, 12, 24.4, 2.4, 1.4).map((d) => k.f(d)));
  def('square.and.pencil', { cat: 'editing', tags: 'compose new message edit write', f: true }, (k) => {
    const box = 'M14.4 5.6H6.6C4.8 5.6 3.4 7 3.4 8.8V17.9C3.4 19.7 4.8 21.1 6.6 21.1H15.7C17.5 21.1 18.9 19.7 18.9 17.9V10.4';
    const pen = pencilShapes(14.6, 9.4, 17, 1.95, 1.1).map((d) => k.f(d));
    if (!k.fill) return [k.L(0, [k.s(box)]), k.L(0, pen)];
    return [k.L(0, [k.sf(AG.G.rect(3.4, 5.6, 15.5, 15.5, 3.2))], pen.map((p) => k.cut(k.sf(p.d)))), k.L(0, pen)];
  });

  // ── Palette ──────────────────────────────────────────────────────────────
  const PALETTE = 'M12.4 3.95C17.6 3.95 21.1 6 21.1 8.5C21.1 10.5 19.3 11.2 17.7 12C16.5 12.6 16.3 13.6 17.1 14.6C18.5 16.4 17.5 19.35 12.5 19.35C6.6 19.35 2.9 16.1 2.9 11.6C2.9 7.2 6.9 3.95 12.4 3.95Z';
  const PAINT = [[6.2, 11.8, 1.35], [9.3, 8.5, 1.7], [13.4, 7.4, 1.35], [17, 8.3, 1.1]];
  def('paintpalette', { cat: 'objects', tags: 'theme color appearance art design', f: true }, (k) => {
    const dots = PAINT.map(([x, y, r]) => k.f(circle(x, y, r)));
    const hole = k.s(circle(12.2, 13.5, 1.65), k.w * 0.75);
    if (!k.fill) return [k.s(PALETTE)].concat(dots, [hole]);
    return [k.L(0, [k.sf(PALETTE)], dots.concat([hole]))];
  });

  // ── Search ───────────────────────────────────────────────────────────────
  def('magnifyingglass', { cat: 'objects', tags: 'search find look zoom', f: false, enc: 'c', es: 0.58, ed: [0.2, 0.2] }, (k) =>
    [k.s(circle(10.3, 10.1, 7.6)), k.s(line(15.8, 15.6, 21, 20.8))]);
  def('plus.magnifyingglass', { cat: 'objects', tags: 'zoom in', f: false }, (k) =>
    [k.s(circle(10.3, 10.1, 7.6)), k.s(line(15.8, 15.6, 21, 20.8)), k.s(line(7, 10.1, 13.6, 10.1)), k.s(line(10.3, 6.8, 10.3, 13.4))]);
  def('minus.magnifyingglass', { cat: 'objects', tags: 'zoom out', f: false }, (k) =>
    [k.s(circle(10.3, 10.1, 7.6)), k.s(line(15.8, 15.6, 21, 20.8)), k.s(line(7, 10.1, 13.6, 10.1))]);

  // ── Reading & learning ───────────────────────────────────────────────────
  const PAGE_L = 'M12 6.6C10 5 7.2 4.4 3.6 4.6C3 4.6 2.6 5 2.6 5.6V17.4C2.6 18 3 18.4 3.6 18.4C7.2 18.2 10 18.8 12 20.4';
  def('book', { cat: 'objects', tags: 'read library guide manual open book', f: true }, (k) => {
    if (!k.fill) return [k.s(PAGE_L), k.s(mirror(PAGE_L)), k.s(line(12, 6.6, 12, 20.4))];
    return [k.L(0, [k.sf(PAGE_L + 'Z'), k.sf(mirror(PAGE_L) + 'Z')], [k.s(line(12, 2, 12, 22), k.w * 0.6)])];
  });
  def('book.closed', { cat: 'objects', tags: 'read library notebook', f: true }, (k) =>
    k.solid([k.o(rect(4.6, 2.6, 14.8, 18.8, [1.6, 2.6, 2.6, 1.6]))], [k.s(line(8.2, 2.6, 8.2, 21.4)), k.s(line(11.4, 7, 16.2, 7), k.w * 0.85)], { innerLv: 0 }));
  def('books.vertical', { cat: 'objects', tags: 'library collection reading', f: true }, (k) => [
    k.o(rect(3, 4.4, 4.6, 16.8, 1.2)), k.o(rect(8.6, 2.8, 4.6, 18.4, 1.2)), k.o(rotate(rect(14.4, 4.6, 4.4, 16.4, 1.2), -14, 16.6, 21)),
  ]);
  def('newspaper', { cat: 'objects', tags: 'news article feed press', f: true }, (k) =>
    k.solid([k.o(rect(2.6, 3.6, 18.8, 16.8, 2.6))], [k.s(line(6, 7.6, 18, 7.6)), k.f(rect(6, 10.4, 5, 5.4, 0.8)), k.s(line(13.6, 11, 18, 11), k.w * 0.85), k.s(line(13.6, 15, 18, 15), k.w * 0.85), k.s(line(6, 18.2, 18, 18.2), k.w * 0.85)], { innerLv: 0 }));
  def('graduationcap', { cat: 'objects', tags: 'school education learn study', f: true }, (k) => {
    const board = rpg([[12, 3.6], [22.4, 8.6], [12, 13.6], [1.6, 8.6]], [0.8, 1.2, 0.8, 1.2]);
    const base = 'M6.2 11V15.8C6.2 17.6 8.8 19.2 12 19.2C15.2 19.2 17.8 17.6 17.8 15.8V11';
    return [k.L(0, [k.o(board)]), k.L(0, [k.fill ? k.sf(base) : k.s(base)], [k.cut(k.sf(board), 0.35)]), k.L(1, [k.s(line(20.2, 9.8, 20.2, 15))])];
  });
  def('briefcase', { cat: 'objects', tags: 'work job business portfolio', f: true }, (k) =>
    k.solid([k.o(rect(2.4, 7.2, 19.2, 13.4, 2.4)), k.s('M8.4 7.2V5.4C8.4 4.4 9.2 3.6 10.2 3.6H13.8C14.8 3.6 15.6 4.4 15.6 5.4V7.2')], [k.s(line(2.4, 13, 21.6, 13))], { innerLv: 0 }));
  const BULB = 'M9 16.6C9 15 8 14 7 12.8C6 11.6 5.4 10.2 5.4 8.6C5.4 4.9 8.4 2.4 12 2.4C15.6 2.4 18.6 4.9 18.6 8.6C18.6 10.2 18 11.6 17 12.8C16 14 15 15 15 16.6Z';
  def('lightbulb', { cat: 'objects', tags: 'idea tip hint suggestion', f: true, slash: true, mc: C.yellow }, (k) =>
    [k.L(0, [k.o(BULB)]), k.L(1, [k.s(line(9.4, 19.2, 14.6, 19.2)), k.s(line(10.4, 21.6, 13.6, 21.6))], [], { mc: C.gray })]);

  // ── Rewards & fun ────────────────────────────────────────────────────────
  def('crown', { cat: 'objects', tags: 'premium king vip owner admin', f: true, mc: C.gold }, (k) => [
    k.o(rpg([[2.8, 6.8], [7.8, 11.2], [12, 4.4], [16.2, 11.2], [21.2, 6.8], [19.4, 18], [4.6, 18]], [0.7, 0.8, 0.8, 0.8, 0.7, 1.4, 1.4])),
    k.s(line(5.4, 21, 18.6, 21)),
  ]);
  def('trophy', { cat: 'objects', tags: 'award winner achievement prize', f: true, mc: C.gold }, (k) => [
    k.o('M6.8 3.4H17.2V8.8C17.2 11.8 14.9 14.2 12 14.2C9.1 14.2 6.8 11.8 6.8 8.8Z'),
    k.s('M6.8 5.4H4.8C4 5.4 3.4 6 3.4 6.8C3.4 9.2 5 10.8 7.2 11.2'), k.s(mirror('M6.8 5.4H4.8C4 5.4 3.4 6 3.4 6.8C3.4 9.2 5 10.8 7.2 11.2')),
    k.s(line(12, 14.2, 12, 17.4)), k.o(rect(7.6, 17.6, 8.8, 3.6, 1)),
  ]);
  def('rosette', { cat: 'objects', tags: 'award badge medal', f: true, mc: C.gold }, (k) => [
    k.L(0, [k.o(circle(12, 9, 6.2))]),
    k.L(1, [k.o(rpg([[8.4, 13.8], [6.6, 21.4], [9.4, 19.8], [11.2, 21.8], [12, 15.2]], 0.5)), k.o(mirror(rpg([[8.4, 13.8], [6.6, 21.4], [9.4, 19.8], [11.2, 21.8], [12, 15.2]], 0.5)))], [k.cut(k.sf(circle(12, 9, 6.2)))]),
  ]);
  def('puzzlepiece', { cat: 'objects', tags: 'extension plugin addon mini app', f: true }, (k) => [
    k.o('M5.4 7.6H8.6C8.3 7.1 8.1 6.6 8.1 6C8.1 4.5 9.4 3.3 11 3.3C12.6 3.3 13.9 4.5 13.9 6C13.9 6.6 13.7 7.1 13.4 7.6H17C17.6 7.6 18.1 8.1 18.1 8.7V12C18.6 11.7 19.1 11.5 19.7 11.5C21.2 11.5 22.4 12.8 22.4 14.4C22.4 16 21.2 17.3 19.7 17.3C19.1 17.3 18.6 17.1 18.1 16.8V19.6C18.1 20.2 17.6 20.7 17 20.7H5.4C4.8 20.7 4.3 20.2 4.3 19.6V8.7C4.3 8.1 4.8 7.6 5.4 7.6Z'),
  ]);
  const PAD = 'M7.4 6.4H16.6C19.6 6.4 21.4 9 21.8 12.4L22.2 16C22.4 18 21.4 19.4 19.8 19.4C18.6 19.4 17.8 18.6 17 17.4L16 15.8C15.6 15.2 15 15 14.4 15H9.6C9 15 8.4 15.2 8 15.8L7 17.4C6.2 18.6 5.4 19.4 4.2 19.4C2.6 19.4 1.6 18 1.8 16L2.2 12.4C2.6 9 4.4 6.4 7.4 6.4Z';
  def('gamecontroller', { cat: 'objects', tags: 'game play gaming controller', f: true }, (k) =>
    k.solid([k.o(PAD)], [k.s(line(5.8, 10.8, 9.4, 10.8), k.w * 0.85), k.s(line(7.6, 9, 7.6, 12.6), k.w * 0.85), k.dot(15.6, 9.8, 0.7 + k.w * 0.2), k.dot(17.8, 12, 0.7 + k.w * 0.2)], { innerLv: 0 }));
  def('die.face.5', { cat: 'objects', tags: 'dice random game chance', f: true }, (k) =>
    k.solid([k.o(rect(3, 3, 18, 18, 4))], [[7.8, 7.8], [16.2, 7.8], [12, 12], [7.8, 16.2], [16.2, 16.2]].map(([x, y]) => k.dot(x, y, 1 + k.w * 0.28)), { innerLv: 0 }));
  def('cube', { cat: 'objects', tags: '3d box ar model', f: true }, (k) =>
    k.solid([k.o(rpg([[12, 2.6], [20.2, 7.2], [20.2, 16.8], [12, 21.4], [3.8, 16.8], [3.8, 7.2]], 1.2))], [k.s(pl([4.2, 7.4], [12, 11.8], [19.8, 7.4])), k.s(line(12, 11.8, 12, 21))], { innerLv: 1 }));
  def('shippingbox', { cat: 'objects', tags: 'package delivery order parcel', f: true }, (k) =>
    k.solid([k.o(rpg([[12, 2.6], [20.2, 7.2], [20.2, 16.8], [12, 21.4], [3.8, 16.8], [3.8, 7.2]], 1.2))], [k.s(pl([4.2, 7.4], [12, 11.8], [19.8, 7.4])), k.s(line(12, 11.8, 12, 21)), k.s(line(7.9, 4.9, 16.1, 9.5))], { innerLv: 1 }));
  def('binoculars', { cat: 'objects', tags: 'search explore discover look', f: true }, (k) =>
    [k.u([rect(3.6, 4.2, 5.8, 9.6, 2), circle(6.5, 15.8, 4.3), rect(14.6, 4.2, 5.8, 9.6, 2), circle(17.5, 15.8, 4.3), rect(8.8, 8.6, 6.4, 4.4, 1)])]);

  // ── Food & celebration ───────────────────────────────────────────────────
  def('cup.and.saucer', { cat: 'objects', tags: 'coffee tea break cafe', f: true }, (k) => [
    k.o('M4.6 6.6H16.6V12.4C16.6 15.4 14.2 17.6 11.2 17.6H10C7 17.6 4.6 15.4 4.6 12.4Z'),
    k.s('M16.6 8.4H18C19.4 8.4 20.4 9.4 20.4 10.8C20.4 12.2 19.4 13.2 18 13.2H16.4'), k.s(line(2.6, 20.6, 18.6, 20.6)),
  ]);
  def('fork.knife', { cat: 'objects', tags: 'food restaurant eat dining', f: false }, (k) => [
    k.s(line(5.2, 2.8, 5.2, 7.6)), k.s(line(7.4, 2.8, 7.4, 7.6)), k.s(line(9.6, 2.8, 9.6, 7.6)),
    k.s('M5.2 7.6C5.2 9.4 6.2 10.6 7.4 10.8C8.6 10.6 9.6 9.4 9.6 7.6'), k.s(line(7.4, 10.8, 7.4, 21.2)),
    k.s('M17.4 21.2V2.8C15.4 3.6 14.2 6 14.2 9.2V13.6H17.4'),
  ]);
  def('birthday.cake', { cat: 'objects', tags: 'birthday celebration party cake', f: true, mc: C.pink }, (k) => [
    k.L(0, [k.o(rect(3.4, 11.6, 17.2, 9.4, 2.2))].concat(k.fill ? [] : [k.s('M3.6 15.4C5.4 15.4 5.6 16.6 7.4 16.6C9.2 16.6 9.4 15.4 11.2 15.4C13 15.4 13.2 16.6 15 16.6C16.8 16.6 17 15.4 18.8 15.4C19.6 15.4 20 15.6 20.4 15.8')]),
      k.fill ? [k.s('M3.6 15.4C5.4 15.4 5.6 16.6 7.4 16.6C9.2 16.6 9.4 15.4 11.2 15.4C13 15.4 13.2 16.6 15 16.6C16.8 16.6 17 15.4 18.8 15.4C19.6 15.4 20 15.6 20.4 15.8', k.w * 0.75)] : []),
    k.L(1, [k.s(line(7.6, 8.4, 7.6, 11.6)), k.s(line(12, 8.4, 12, 11.6)), k.s(line(16.4, 8.4, 16.4, 11.6))]),
    k.L(0, [7.6, 12, 16.4].map((x) => k.f(`M${x} 3.4C${x + 1.1} 4.6 ${x + 1.3} 5.4 ${x + 1.1} 6C${x + 0.9} 6.6 ${x + 0.5} 6.8 ${x} 6.8C${x - 0.5} 6.8 ${x - 0.9} 6.6 ${x - 1.1} 6C${x - 1.3} 5.4 ${x - 1.1} 4.6 ${x} 3.4Z`)), [], { mc: C.orange }),
  ]);
  def('party.popper', { cat: 'objects', tags: 'celebrate congratulations party confetti', f: true }, (k) => [
    k.L(0, [k.o(rpg([[2.8, 21.2], [7.6, 8.6], [15.4, 16.4]], [0.8, 1.4, 1.4]))], [], { mc: C.orange }),
    k.L(1, [k.s('M12 9.6C12.6 7.6 12 5.6 10.2 4.6'), k.s('M14.6 12C16.4 11.2 18.4 11.6 19.4 13.4'), k.o(sparkle(17.4, 5.4, 2.2)), k.dot(13.8, 4, 0.7 + k.w * 0.2), k.dot(20.6, 9.2, 0.7 + k.w * 0.2)], [], { mc: C.purple }),
  ]);
  def('balloon', { cat: 'objects', tags: 'party birthday celebrate', f: true, mc: C.red }, (k) => [
    k.L(0, [k.o(ellipse(12, 9.4, 6.4, 7.4)), k.o(rpg([[12, 16.8], [13.4, 18.6], [10.6, 18.6]], 0.4))]),
    k.L(1, [k.s('M12 18.6C12 19.8 13.2 20.2 12.8 21.2C12.6 21.8 12 22 11.6 22.2')], [], { mc: C.gray }),
  ]);
  const TICKET = 'M2.6 7.4C2.6 6.2 3.6 5.2 4.8 5.2H19.2C20.4 5.2 21.4 6.2 21.4 7.4V9.4C20.2 9.4 19.2 10.6 19.2 12C19.2 13.4 20.2 14.6 21.4 14.6V16.6C21.4 17.8 20.4 18.8 19.2 18.8H4.8C3.6 18.8 2.6 17.8 2.6 16.6V14.6C3.8 14.6 4.8 13.4 4.8 12C4.8 10.6 3.8 9.4 2.6 9.4Z';
  def('ticket', { cat: 'objects', tags: 'event pass admission coupon', f: true }, (k) =>
    k.solid([k.o(TICKET)], [7.4, 10.4, 13.6, 16.6].map((y) => k.s(line(15.4, y - 0.5, 15.4, y + 0.5), k.w * 0.8)), { innerLv: 1 }));

  // ── Health & help ────────────────────────────────────────────────────────
  def('cross', { cat: 'objects', tags: 'medical health hospital first aid', f: true, mc: C.red }, (k) =>
    [k.o(rpg([[9, 2.8], [15, 2.8], [15, 9], [21.2, 9], [21.2, 15], [15, 15], [15, 21.2], [9, 21.2], [9, 15], [2.8, 15], [2.8, 9], [9, 9]], [1.4, 1.4, 0.4, 1.4, 1.4, 0.4, 1.4, 1.4, 0.4, 1.4, 1.4, 0.4]))]);
  def('lifepreserver', { cat: 'objects', tags: 'help support rescue safety', f: true }, (k) => {
    const bands = [];
    for (const a of [45, 135, 225, 315]) bands.push(k.s(line(...pt(12, 12, 4.2, a - 14), ...pt(12, 12, 9.4, a - 7))), k.s(line(...pt(12, 12, 4.2, a + 14), ...pt(12, 12, 9.4, a + 7))));
    if (!k.fill) return [k.s(circle(12, 12, 9.4)), k.s(circle(12, 12, 4.2))].concat(bands);
    return [k.L(1, [k.f(circle(12, 12, 9.4 + k.fw / 2))], [k.f(circle(12, 12, 4.2 - k.fw / 2))]), k.L(0, [45, 135, 225, 315].map((a) => k.f(`M${pt(12, 12, 3.6, a - 20).join(' ')}L${pt(12, 12, 10.1, a - 10).join(' ')}A10.1 10.1 0 0 1 ${pt(12, 12, 10.1, a + 10).join(' ')}L${pt(12, 12, 3.6, a + 20).join(' ')}A3.6 3.6 0 0 0 ${pt(12, 12, 3.6, a - 20).join(' ')}Z`)), [], { knock: true })];
  });
});