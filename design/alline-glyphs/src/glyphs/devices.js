/* Alline Glyphs — devices & connectivity. */
(function (fn) {
  if (typeof module === 'object' && module.exports) module.exports = fn;
  else (self.AG_DEFS = self.AG_DEFS || []).push(fn);
})(function (AG) {
  'use strict';
  const { def, alias, C } = AG;
  const { circle, ellipse, rect, crect, arc, line, pl, rpg, pt, tr, mirror, rotate, fmt } = AG.G;
  const f = fmt;

  // ── Computers & screens ──────────────────────────────────────────────────
  // Display: a bezel with a deeper chin, a short neck and a foot.
  def('display', { cat: 'devices', tags: 'monitor screen desktop computer devices', f: true }, (k) => {
    const outer = rect(2.4, 3.6, 19.2, 13.8, 1.8);
    const inset = k.w, chin = 2.8;
    const screen = rect(2.4 + inset, 3.6 + inset, 19.2 - 2 * inset, 13.8 - inset - chin, 0.6);
    const stand = [k.f(rect(9.4, 17.2, 5.2, 2.2)), k.f(crect(12, 19.75, 7.6, 1.2 + k.w * 0.25, 0.7))];
    if (k.fill) return [k.L(0, [k.f(outer)].concat(stand))];
    return [k.L(0, [k.f(outer)].concat(stand), [k.f(screen)])];
  });
  alias('desktopcomputer', 'display');
  def('laptopcomputer', { cat: 'devices', tags: 'macbook notebook computer', f: true }, (k) =>
    [k.o(rect(4.4, 5, 15.2, 10.6, 1.6)), k.s(line(2.2, 18.6, 21.8, 18.6), k.w * 1.15)]);
  def('smartphone', { cat: 'devices', tags: 'phone mobile device cell', f: true }, (k) =>
    k.solid([k.o(rect(6.8, 2.4, 10.4, 19.2, 2.8))], [k.s(line(10.8, 4.9, 13.2, 4.9), k.w * 0.9)], { innerLv: 0 }));
  def('tablet', { cat: 'devices', tags: 'ipad device', f: true }, (k) =>
    k.solid([k.o(rect(4, 2.6, 16, 18.8, 2.2))], [k.dot(12, 4.6, 0.55 + k.w * 0.15)], { innerLv: 0 }));
  def('watch', { cat: 'devices', tags: 'smartwatch wearable time', f: true }, (k) => [
    k.o(rect(6, 6, 12, 12, 3.2)),
    k.s('M8.4 6V4.6C8.4 3.4 9.2 2.6 10.4 2.6H13.6C14.8 2.6 15.6 3.4 15.6 4.6V6'),
    k.s('M8.4 18V19.4C8.4 20.6 9.2 21.4 10.4 21.4H13.6C14.8 21.4 15.6 20.6 15.6 19.4V18'),
    k.s(line(19.4, 10.6, 19.4, 13.4), k.w * 1.1),
  ]);
  def('tv', { cat: 'devices', tags: 'television screen video watch', f: true }, (k) =>
    [k.o(rect(2.2, 4.2, 19.6, 12.8, 2)), k.s(line(7.6, 20, 16.4, 20))]);
  def('keyboard', { cat: 'devices', tags: 'type input keys', f: true }, (k) => {
    const keys = [];
    for (const [y, xs] of [[9.6, [6.2, 9.4, 12.6, 15.8, 19]], [12.6, [7.8, 11, 14.2, 17.4]]]) for (const x of xs) keys.push(k.dot(x, y, 0.55 + k.w * 0.22));
    return k.solid([k.o(rect(2, 5.8, 20, 12.4, 2.4))], keys.concat([k.s(line(8.4, 15.6, 15.6, 15.6), k.w * 0.9)]), { innerLv: 0 });
  });
  // Printer: input sheet on top, body with a status light, and a printed
  // sheet coming out the front. In .fill the body is solid and the sheet sits
  // in front of it, separated by a gap, with its lines of text knocked out.
  const PR_TOP = 'M7 7.2V4.4C7 3.6 7.6 3 8.4 3H15.6C16.4 3 17 3.6 17 4.4V7.2';
  const PR_BODY_OPEN = 'M7 17H4.8C3.6 17 2.6 16 2.6 14.8V9.4C2.6 8.2 3.6 7.2 4.8 7.2H19.2C20.4 7.2 21.4 8.2 21.4 9.4V14.8C21.4 16 20.4 17 19.2 17H17';
  const PR_BODY = rect(2.6, 7.2, 18.8, 9.8, 2.2);
  const PR_SHEET = rect(7, 13, 10, 8.2, 1.2);
  const PR_LINES = [line(9.4, 16.2, 14.6, 16.2), line(9.4, 18.6, 12.8, 18.6)];
  def('printer', { cat: 'devices', tags: 'print paper document', f: true }, (k) => {
    const light = k.dot(17.8, 10.4, 0.55 + k.w * 0.22);
    if (!k.fill) return [k.L(0, [k.s(PR_TOP), k.s(PR_BODY_OPEN), k.s(PR_SHEET), light]), k.L(1, PR_LINES.map((d) => k.s(d, k.w * 0.8)))];
    return [
      k.L(0, [k.s(PR_TOP)]),
      k.L(1, [k.sf(PR_BODY)], [k.cut(k.sf(PR_SHEET)), light]),
      k.L(0, [k.sf(PR_SHEET)], PR_LINES.map((d) => k.s(d, k.w * 0.8))),
    ];
  });

  // ── Storage ──────────────────────────────────────────────────────────────
  def('internaldrive', { cat: 'devices', tags: 'storage disk hard drive data', f: true }, (k) => {
    const top = 'M4.3 13.2L7.3 6.9C7.7 6.1 8.5 5.6 9.4 5.6H14.6C15.5 5.6 16.3 6.1 16.7 6.9L19.7 13.2';
    const body = rect(3.1, 12.2, 17.8, 6.6, 3.2);
    const led = k.dot(17.4, 15.5, 0.75 + k.w * 0.25);
    if (!k.fill) return [k.s(top), k.s(body), led];
    return [k.L(0, [k.sf(top + 'Z'), k.sf(body)], [k.s(line(1, 12.2, 23, 12.2), k.w * 0.6), led])];
  });
  def('externaldrive', { cat: 'devices', tags: 'storage usb disk backup', f: true }, (k) =>
    k.solid([k.o(rect(2.8, 7.4, 18.4, 9.2, 3))], [k.dot(17.2, 12, 0.75 + k.w * 0.25)], { innerLv: 0 }));
  def('server.rack', { cat: 'devices', tags: 'server hosting data center', f: true }, (k) =>
    [4.8, 12, 19.2].flatMap((y) => k.solid([k.o(crect(12, y, 18.4, 5.4, 1.6))], [k.dot(6.8, y, 0.6 + k.w * 0.22), k.s(line(14.6, y, 17.4, y), k.w * 0.8)], { innerLv: 0 })));
  def('cpu', { cat: 'devices', tags: 'processor chip hardware', f: true }, (k) => {
    const pins = [];
    for (const p of [8.6, 12, 15.4]) pins.push(k.s(line(p, 2.2, p, 4.6)), k.s(line(p, 19.4, p, 21.8)), k.s(line(2.2, p, 4.6, p)), k.s(line(19.4, p, 21.8, p)));
    return k.solid([k.o(rect(5.2, 5.2, 13.6, 13.6, 2.4))], [k.o(rect(9, 9, 6, 6, 1))], { innerLv: 0 }).concat([k.L(0, pins)]);
  });
  const SIM = rpg([[9.6, 2.6], [17.2, 2.6], [19, 4.4], [19, 21.4], [5, 21.4], [5, 7.2]], [1.6, 1.4, 1.4, 1.8, 1.8, 0.8]);
  def('simcard', { cat: 'devices', tags: 'sim cellular mobile esim', f: true }, (k) =>
    k.solid([k.o(SIM)], [k.o(rect(8.2, 10.6, 7.6, 8.2, 1.3)), k.s(line(8.2, 14.7, 15.8, 14.7), k.w * 0.8), k.s(line(12, 10.6, 12, 18.8), k.w * 0.8)], { innerLv: 0 }));
  def('sdcard', { cat: 'devices', tags: 'memory card storage camera', f: true }, (k) =>
    k.solid([k.o(rpg([[5, 2.6], [15.2, 2.6], [19, 6.4], [19, 21.4], [5, 21.4]], [1.6, 0.8, 1.2, 1.8, 1.8]))],
      [8.2, 10.8, 13.4].map((x) => k.s(line(x, 5, x, 8.6), k.w * 0.9)), { innerLv: 0 }));

  // ── Battery ──────────────────────────────────────────────────────────────
  const CASE = rect(2.9, 8.1, 16.5, 7.9, 2.2);
  const TERMINAL = 'M20.6 10.1A1.1 1.9 0 0 1 20.6 13.9Z';
  const battery = (name, level, extra) =>
    def(name, Object.assign({ cat: 'devices', tags: 'battery power charge energy ' + Math.round(level * 100) }, extra || {}), (k) => {
      const inset = k.w / 2 + 0.45, x0 = 2.9 + inset, full = 16.5 - 2 * inset;
      const out = [k.s(CASE), k.f(TERMINAL)];
      if (level > 0) out.push(k.f(rect(x0, 8.1 + inset, Math.max(1.2, full * level), 7.9 - 2 * inset, 1)));
      return out;
    });
  battery('battery.0', 0); battery('battery.25', 0.25, { mc: C.red }); battery('battery.50', 0.5); battery('battery.75', 0.75);
  battery('battery.100', 1, { mc: C.green });
  alias('battery', 'battery.100');
  // Charging: a bolt laid over the full battery, crossing the case edges;
  // case and charge are cut around it so it reads at any size.
  const CHARGE_BOLT = tr(rpg([[14.7, 3], [12.5, 10.6], [17.6, 10.6], [9.3, 21.3], [11.5, 13.4], [6.4, 13.4]], [0.6, 0.35, 0.6, 0.6, 0.35, 0.6]), 0.6, -0.6, -0.1);
  def('battery.100.bolt', { cat: 'devices', tags: 'charging battery power plugged in', f: false }, (k) => {
    const inset = k.w / 2 + 0.45;
    const bolt = k.sf(CHARGE_BOLT, 0.25 + k.w * 0.3);
    const cut = k.cut(bolt, 0.4 + k.w * 0.3);
    return [
      k.L(0, [k.s(CASE), k.f(TERMINAL)], [cut]),
      k.L(1, [k.f(rect(2.9 + inset, 8.1 + inset, 16.5 - 2 * inset, 7.9 - 2 * inset, 1))], [cut], { mc: C.green }),
      k.L(0, [bolt]),
    ];
  });
  alias('battery.100percent.bolt', 'battery.100.bolt');

  // ── Signal ───────────────────────────────────────────────────────────────
  // Four bars on a shared baseline, evenly stepped; they widen with the weight.
  const cellBars = (w) => {
    const bw = 2.3 + 0.62 * w, step = (19.2 - bw) / 3;
    return [4.2, 7.6, 11, 14.4].map((h, i) => rect(2.4 + i * step, 19.8 - h, bw, h, bw * 0.32));
  };
  def('cellularbars', { cat: 'devices', tags: 'signal cellular network reception mobile data', f: false }, (k) => cellBars(k.w).map((d) => k.f(d)));
  // Wi-Fi: a dot and three concentric arcs fanned ±46°. The dot, the stroke
  // and one shared gap are solved together against a fixed outer reach, so
  // every gap is identical and the fan stays balanced at every weight.
  const wifiParts = (k) => {
    const w = k.w, R = 12.6 + 0.2 * w, rd = 0.85 + 0.35 * w;
    const g = Math.max(0.6, (R - rd - 3 * w) / 3);
    const cy = 12 + (R - rd) / 2;
    const radii = [0, 1, 2].map((i) => rd + g + w / 2 + i * (w + g));
    return { cy, rd, arcs: radii.map((r) => arc(12, cy, r, -46, 46)) };
  };
  def('wifi', { cat: 'devices', tags: 'wireless internet network signal hotspot', f: false, slash: [3.4, 3.2, 20.6, 20.8] }, (k) => {
    const { cy, rd, arcs } = wifiParts(k);
    return [k.L(0, [k.dot(12, cy, rd)].concat(arcs.map((d) => k.s(d))))];
  });
  def('wifi.router', { cat: 'devices', tags: 'router modem internet network', f: true }, (k) =>
    k.solid([k.o(rect(2.6, 12.8, 18.8, 7.4, 2.4))], [k.dot(6.4, 16.5, 0.6 + k.w * 0.25), k.dot(9.4, 16.5, 0.6 + k.w * 0.25), k.s(line(13.4, 16.5, 17.6, 16.5), k.w * 0.85)], { innerLv: 0 })
      .concat([k.L(0, [k.s(line(6.6, 12.8, 5.4, 5.6)), k.s(line(17.4, 12.8, 18.6, 5.6))])]));
  def('power', { cat: 'devices', tags: 'on off shutdown', f: false, enc: 'c', es: 0.6 }, (k) => [k.s(arc(12, 12.6, 8.2, 35, 325)), k.s(line(12, 2.6, 12, 11.4))]);

  // ── Codes & capture ──────────────────────────────────────────────────────
  // QR code: three rounded finder squares packed close, each with a large
  // solid centre a narrow gap inside its ring, and a 3×3 data block that
  // fills the fourth corner edge to edge.
  const qrParts = (k) => {
    const w = k.w, fs = 6.6 + 0.3 * w, outer = fs + w;
    const lo = 6.75, hi = 17.25;
    const c = Math.max(1.4, fs - w - 2 * (0.72 + 0.12 * w));
    const finder = (cx, cy) => [k.s(crect(cx, cy, fs, fs, 1.9)), k.f(crect(cx, cy, c, c, 0.7))];
    const start = hi - outer / 2, pitch = outer / 3, b = Math.min(pitch - 0.42, 1.85 + 0.22 * w);
    const cell = (i, j) => k.f(crect(start + pitch * (i + 0.5), start + pitch * (j + 0.5), b, b, 0.45));
    return finder(lo, lo).concat(finder(hi, lo), finder(lo, hi), [cell(0, 0), cell(2, 0), cell(1, 1), cell(0, 2), cell(2, 2), cell(1, 2)]);
  };
  def('qrcode', { cat: 'devices', tags: 'scan code link share invite', f: false }, (k) => qrParts(k));
  const CORNERS = [pl([2.6, 7.4], [2.6, 4.8], [4.8, 2.6], [7.4, 2.6]), pl([16.6, 2.6], [19.2, 2.6], [21.4, 4.8], [21.4, 7.4]),
    pl([21.4, 16.6], [21.4, 19.2], [19.2, 21.4], [16.6, 21.4]), pl([7.4, 21.4], [4.8, 21.4], [2.6, 19.2], [2.6, 16.6])]
    .map((d) => AG.G.rpg(AG.G.parsePath(d).map((s) => [s.x, s.y]), 2.2, false));
  const shrink = (shapes, s) => shapes.map((sh) => Object.assign({}, sh, { d: tr(sh.d, s) }));
  def('qrcode.viewfinder', { cat: 'devices', tags: 'scan qr camera code', f: false }, (k) =>
    [k.L(1, CORNERS.map((d) => k.s(d)))].concat([k.L(0, shrink(qrParts(AG.makeK(k.w / 0.56, false)), 0.56).map((sh) => Object.assign(sh, { w: sh.w * 0.56 })))]));
  // Barcode: bars built from a module of 1, 2 or 3 units with even gaps,
  // the way a real code is laid out; the module thickens with the weight.
  const BAR_UNITS = [2, 1, 1, 3, 1, 2, 1, 1, 3, 2, 1];
  const barcodeBars = (k, x0, x1, y0, y1) => {
    const n = BAR_UNITS.length, units = BAR_UNITS.reduce((a, b) => a + b, 0);
    const span = x1 - x0, gapFrac = 0.42;
    const unit = (span * (1 - gapFrac)) / units, gap = (span * gapFrac) / (n - 1);
    let x = x0;
    return BAR_UNITS.map((u) => { const r = rect(x, y0, unit * u, y1 - y0, Math.min(0.35, unit * u / 2)); x += unit * u + gap; return k.f(r); });
  };
  def('barcode', { cat: 'devices', tags: 'scan product price', f: false }, (k) => barcodeBars(k, 3.2 - k.w * 0.15, 20.8 + k.w * 0.15, 5 - k.w * 0.2, 19 + k.w * 0.2));
  def('barcode.viewfinder', { cat: 'devices', tags: 'scan product camera', f: false }, (k) =>
    [k.L(1, CORNERS.map((d) => k.s(d)))].concat([k.L(0, barcodeBars(k, 6.6, 17.4, 7.8, 16.2))]));
  def('viewfinder', { cat: 'devices', tags: 'scan frame focus camera', f: false }, (k) => CORNERS.map((d) => k.s(d)));

  // ── Camera ───────────────────────────────────────────────────────────────
  const CAM = 'M4.7 6.6H7.9L9.1 5C9.5 4.5 10 4.3 10.6 4.3H13.4C14 4.3 14.5 4.5 14.9 5L16.1 6.6H19.3C20.5 6.6 21.5 7.6 21.5 8.8V17.6C21.5 18.8 20.5 19.8 19.3 19.8H4.7C3.5 19.8 2.5 18.8 2.5 17.6V8.8C2.5 7.6 3.5 6.6 4.7 6.6Z';
  def('camera', { cat: 'devices', tags: 'photo picture capture', f: true, enc: 'c', es: 0.56 }, (k) => {
    const flash = k.f(circle(18.5, 9.6, 0.65 + k.w * 0.22));
    if (!k.fill) return [k.s(CAM), k.s(circle(12, 13.1, 3.9)), flash];
    return [k.L(0, [k.sf(CAM)], [k.s(circle(12, 13.1, 4.05), k.w * 0.85), flash])];
  });
  const tri = (cx, tipY, dir, s) => AG.G.rpg([[cx - s, tipY - dir * s * 1.15], [cx + s, tipY - dir * s * 1.15], [cx, tipY]], 0.3);
  def('camera.rotate', { cat: 'devices', tags: 'flip switch camera selfie', f: true }, (k) => {
    const arrows = [k.s(arc(12, 13.1, 4.1, 300, 449)), k.sf(tri(16.1, 15.1, 1, 1.5), 0.2 + k.w * 0.25), k.s(arc(12, 13.1, 4.1, 120, 269)), k.sf(tri(7.9, 11.1, -1, 1.5), 0.2 + k.w * 0.25)];
    if (!k.fill) return [k.L(0, [k.s(CAM)]), k.L(0, arrows)];
    return [k.L(0, [k.sf(CAM)], arrows.map((a) => k.cut(a, 0.15)))];
  });
  def('video.badge.waveform', { cat: 'devices', tags: 'live video audio', f: false }, (k) =>
    [k.s(rect(1.9, 6, 13.9, 12, 3.3)), k.s(rpg([[17.6, 10.2], [21.9, 7.6], [21.9, 16.4], [17.6, 13.8]], [1.1, 1.6, 1.6, 1.1]))]
      .concat([[6.4, 10.4, 13.6], [8.8, 9, 15], [11.2, 10.6, 13.4]].map(([x, a, b]) => k.s(line(x, a, x, b), k.w * 0.8))));

  // ── Accessories ──────────────────────────────────────────────────────────
  def('computermouse', { cat: 'devices', tags: 'mouse pointer click input', f: true }, (k) =>
    k.solid([k.o(crect(12, 12, 10.4, 17.8, 5.2))], [k.s(line(12, 6.4, 12, 9.4))], { innerLv: 0 }));
  def('powerplug', { cat: 'devices', tags: 'charge plug electricity cable', f: true }, (k) => [
    k.s(line(9.4, 2.6, 9.4, 6.4)), k.s(line(14.6, 2.6, 14.6, 6.4)),
    k.o('M6.4 6.4H17.6V10.4C17.6 13.4 15.2 15.8 12.2 15.8H11.8C8.8 15.8 6.4 13.4 6.4 10.4Z'), k.s(line(12, 15.8, 12, 21.4)),
  ]);
  def('hifispeaker', { cat: 'devices', tags: 'speaker audio sound music', f: true }, (k) =>
    k.solid([k.o(rect(5, 2.6, 14, 18.8, 2.8))], [k.s(circle(12, 7.4, 1.5)), k.s(circle(12, 14.8, 3.8)), k.dot(12, 14.8, 0.55 + k.w * 0.25)], { innerLv: 0 }));
  def('flashlight.on', { cat: 'devices', tags: 'torch light flash', f: true }, (k) => [
    k.L(0, [k.o('M7.4 8.8H16.6L15 12.8V20C15 20.9 14.3 21.6 13.4 21.6H10.6C9.7 21.6 9 20.9 9 20V12.8Z')], k.fill ? [k.f(circle(12, 15.8, 0.9 + k.w * 0.2))] : []),
    k.L(0, k.fill ? [] : [k.dot(12, 15.8, 0.7 + k.w * 0.2)]),
    k.L(1, [k.s(line(12, 2.2, 12, 5)), k.s(line(6.6, 3.4, 7.9, 5.6)), k.s(line(17.4, 3.4, 16.1, 5.6))], [], { mc: C.yellow }),
  ]);

  // ── Phones, back view ────────────────────────────────────────────────────
  // One builder for every model: body, an optional camera
  // island or plateau, lenses and flashes. Lenses are small solid dots in the
  // outline and clean holes in the fill; a model can opt into ringed lenses
  // with a glass centre instead (the round-module phone).
  const PHONE_BODY = rect(5.6, 1.8, 12.8, 20.4, 3);
  const phoneBack = (name, tags, spec) =>
    def(name, { cat: 'devices', tags: 'phone smartphone mobile back camera ' + tags, f: true }, (k) => {
      // Camera details thicken with the weight only up to a point, so heavy
      // weights keep the lenses readable while the body carries the weight.
      const dw = Math.min(k.w, 1.55);
      const ring = 0.32 + 0.36 * dw;
      // Each lens is a small solid dot (a hole in the fill), unless it, or the
      // whole phone, asks for a ring with a glass centre.
      const lenses = spec.lenses.map(([x, y, r, style]) => {
        const ringed = (style || spec.lensStyle) === 'ring';
        return { x, y, r: r + (ringed ? 0.08 : 0.12) * dw, ringed };
      });
      const flashes = (spec.flashes || []).map(([x, y, r]) => k.f(circle(x, y, r + 0.1 * dw)));
      const outlines = [].concat(spec.island ? [spec.island] : [], spec.lines || []);
      // Secondary surfaces (light strips, a sensor ring) draw lighter than the camera hardware.
      const thin = spec.thin || [];
      const glass = lenses.filter((l) => l.ringed).map((l) => k.f(circle(l.x, l.y, l.r * 0.4)));
      if (!k.fill) {
        const lensShapes = lenses.map((l) => (l.ringed ? k.s(circle(l.x, l.y, l.r), ring) : k.f(circle(l.x, l.y, l.r)))).concat(glass);
        return [
          k.L(0, [k.s(PHONE_BODY)]),
          k.L(1, outlines.map((d) => k.s(d, dw * 0.85)).concat(thin.map((d) => k.s(d, dw * 0.62)))),
          k.L(0, lensShapes),
          k.L(1, flashes, [], { mc: C.yellow }),
        ];
      }
      const holes = lenses.map((l) => k.f(circle(l.x, l.y, l.ringed ? l.r + ring / 2 : l.r)));
      const out = [k.L(0, [k.sf(PHONE_BODY)], holes.concat(flashes, outlines.map((d) => k.s(d, dw * 0.55)), thin.map((d) => k.s(d, dw * 0.45))))];
      if (glass.length) out.push(k.L(0, glass));
      return out;
    });

  // phone1: three small lenses stacked down the left, flash and sensor beside the top one.
  phoneBack('phone1', 'triple vertical lenses android', {
    lenses: [[8.9, 5, 0.9], [8.9, 8.2, 0.9], [8.9, 11.4, 0.9]],
    flashes: [[11.3, 4.8, 0.4], [11.3, 6.2, 0.24]],
  });
  // phone2: a square island; two small lenses stacked vertically, flash and sensor beside them.
  phoneBack('phone2', 'dual lenses square camera island android', {
    island: rect(7, 3.1, 7.4, 7.4, 2.3),
    lenses: [[9.55, 5.25, 0.9], [9.55, 8.35, 0.9]],
    flashes: [[12.2, 5.1, 0.42], [12.2, 6.6, 0.26]],
  });
  // phone3: a plateau that runs the full width across the top, flush with
  // both sides and rounding into them at its lower corners; three lenses in a
  // triangle on the left, flash, microphone and LiDAR down the right.
  const PLATEAU = 'M5.6 8.1C5.6 9.55 6.65 10.6 8.1 10.6H15.9C17.35 10.6 18.4 9.55 18.4 8.1';
  phoneBack('phone3', 'pro triple lenses plateau camera', {
    lines: [PLATEAU],
    lenses: [[8.85, 4.65, 1.1], [8.85, 8.05, 1.1], [11.9, 6.35, 1.1]],
    flashes: [[15.45, 4.55, 0.48], [15.45, 6.35, 0.18], [15.45, 8.15, 0.58]],
  });
  // phone4: one large circular module with four ringed lenses, flash below it.
  phoneBack('phone4', 'circle round camera module quad lenses android', {
    lensStyle: 'ring',
    island: circle(12, 7.6, 4.55),
    lenses: [[10.35, 5.95, 0.92], [13.65, 5.95, 0.92], [10.35, 9.25, 0.92], [13.65, 9.25, 0.92]],
    flashes: [[12, 14, 0.5]],
  });
  // phone5: a floating pill-shaped camera bar, centred, with two lenses,
  // a flash and a microphone inside it.
  phoneBack('phone5', 'camera bar pill dual lenses android', {
    island: crect(12, 6.4, 9.4, 4.2, 2.1),
    lenses: [[9.5, 6.4, 0.88], [12.1, 6.4, 0.88]],
    flashes: [[14.5, 6.4, 0.4], [15.65, 6.4, 0.2]],
  });
  // phone6: two lenses side by side in a pill module, with thin light
  // strips on the back: one running off the module, a broken ring in the
  // middle, and a short bar with a dot near the bottom.
  phoneBack('phone6', 'transparent light strips dual lenses android', {
    island: crect(10, 4.85, 7.4, 3.6, 1.8),
    thin: [line(14.5, 7.6, 16.7, 9.8), arc(12, 13.4, 3.5, 25, 95), arc(12, 13.4, 3.5, 145, 215), arc(12, 13.4, 3.5, 265, 335), line(12, 18.3, 12, 19.5)],
    lenses: [[8.75, 4.85, 0.9], [11.25, 4.85, 0.9]],
    flashes: [[12, 20.75, 0.28], [15.2, 4.2, 0.36]],
  });
  // phone7: a round camera module set against the left edge, three lenses
  // in a triangle inside it, flash outside to the right.
  phoneBack('phone7', 'round camera module left triple lenses android', {
    island: circle(10.05, 7.05, 3.95),
    lenses: [[8.6, 5.75, 0.88], [11.5, 5.75, 0.88], [10.05, 8.45, 0.88]],
    flashes: [[15.6, 4.6, 0.45]],
  });
  // phone8: a narrow vertical island holding two lenses; a small third lens
  // and the flash sit outside it.
  phoneBack('phone8', 'vertical camera island dual lenses android', {
    island: rect(7.2, 3, 4.6, 8.8, 2.3),
    lenses: [[9.5, 5.35, 0.9], [9.5, 9.45, 0.9], [13.7, 4.8, 0.6]],
    flashes: [[13.7, 6.75, 0.42]],
  });
  // phone9: a centred octagonal module, three lenses in a triangle with the flash above them.
  phoneBack('phone9', 'octagon centred camera module triple lenses android', {
    island: rpg(AG.G.ngon(12, 7.5, 4.65, 8, 22.5), 1.5),
    lenses: [[10.35, 6.65, 0.88], [13.65, 6.65, 0.88], [12, 9.45, 0.88]],
    flashes: [[12, 4.55, 0.4]],
  });
  // phone10: a vertical island with one large ringed main lens over a small
  // lens and the flash.
  phoneBack('phone10', 'big main lens camera island android', {
    island: rect(6.9, 3, 7, 9.8, 2.4),
    lenses: [[10.4, 6.5, 1.65, 'ring'], [9.05, 10.65, 0.7]],
    flashes: [[11.75, 10.65, 0.42]],
  });
  // phone11: two large ringed lenses stacked down the left, flash and a small sensor beside them.
  phoneBack('phone11', 'two large ring lenses android', {
    lensStyle: 'ring',
    lenses: [[9.25, 5.45, 1.45], [9.25, 10.05, 1.45]],
    flashes: [[12.85, 4.95, 0.45], [12.85, 6.55, 0.27]],
  });
  // phone12: a small pill island with two lenses and the flash, and a round
  // fingerprint sensor in the middle of the back.
  phoneBack('phone12', 'budget dual lenses fingerprint sensor android', {
    island: crect(9.1, 6.8, 4, 7.6, 2),
    thin: [circle(12, 13.4, 1.7)],
    lenses: [[9.1, 4.85, 0.85], [9.1, 7.3, 0.85]],
    flashes: [[9.1, 9.4, 0.36]],
  });
});