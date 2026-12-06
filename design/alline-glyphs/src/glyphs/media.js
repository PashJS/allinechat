/* Alline Glyphs — media: playback, audio, music, photo & film. */
(function (fn) {
  if (typeof module === 'object' && module.exports) module.exports = fn;
  else (self.AG_DEFS = self.AG_DEFS || []).push(fn);
})(function (AG) {
  'use strict';
  const { def, alias, C } = AG;
  const { circle, ellipse, rect, crect, arc, line, pl, rpg, pt, tr, mirror, rotate, fmt } = AG.G;

  // ── Transport controls ───────────────────────────────────────────────────
  const PLAY = rpg([[4.8, 3.7], [19.8, 12], [4.8, 20.3]], [1.7, 1.5, 1.7]);
  def('play', { cat: 'media', tags: 'start resume video audio', f: true, enc: 'cs', encFill: true, es: 0.52, ed: [0.7, 0], ec: C.blue }, (k) => [k.o(PLAY)]);
  def('pause', { cat: 'media', tags: 'stop hold', f: true, enc: 'cs', encFill: true, es: 0.55 }, (k) =>
    k.fill ? [k.sf(crect(7.9, 12, 3.7, 16.4, 1.2)), k.sf(crect(16.1, 12, 3.7, 16.4, 1.2))] : [k.s(line(8.2, 3.8, 8.2, 20.2)), k.s(line(15.8, 3.8, 15.8, 20.2))]);
  def('stop', { cat: 'media', tags: 'end halt', f: true, enc: 'c', encFill: true, es: 0.55 }, (k) => [k.o(crect(12, 12, 15.6, 15.6, 2.6))]);
  def('record.circle', { cat: 'media', tags: 'record capture screenshot', f: true, mc: C.red }, (k) =>
    k.fill ? [k.L(0, [k.f(circle(12, 12, 9.6 + k.w / 2))], [k.s(circle(12, 12, 6.75 + k.w * 0.2), k.w * 0.85)])] : [k.L(1, [k.s(circle(12, 12, 9.4))]), k.L(0, [k.f(circle(12, 12, 6.6))])]);
  alias('screenshot', 'record.circle');
  const SKIP = [rpg([[3, 7.6], [11.8, 12], [3, 16.4]], [1.2, 1.1, 1.2]), rpg([[12.6, 7.6], [21.4, 12], [12.6, 16.4]], [1.2, 1.1, 1.2])];
  def('forward', { cat: 'media', tags: 'fast forward skip next', f: true }, (k) => SKIP.map(k.o));
  def('backward', { cat: 'media', tags: 'rewind previous', f: true }, (k) => SKIP.map((d) => k.o(mirror(d))));
  const END = [rpg([[5.4, 6.4], [15.4, 12], [5.4, 17.6]], [1.3, 1.2, 1.3])];
  def('forward.end', { cat: 'media', tags: 'next track skip', f: true }, (k) => [k.o(END[0]), k.s(line(18.8, 6.4, 18.8, 17.6))]);
  def('backward.end', { cat: 'media', tags: 'previous track', f: true }, (k) => [k.o(mirror(END[0])), k.s(mirror(line(18.8, 6.4, 18.8, 17.6)))]);
  def('shuffle', { cat: 'media', tags: 'random mix', f: false }, (k) => [
    k.s('M3 7H6.6C8.4 7 9.6 7.8 10.6 9.4L13.4 14.6C14.4 16.2 15.6 17 17.4 17H20.4'), k.s(pl([18.2, 14.6], [20.6, 17], [18.2, 19.4])),
    k.s('M3 17H6.6C8 17 9 16.5 9.8 15.6'), k.s('M14.2 8.4C15 7.5 16 7 17.4 7H20.4'), k.s(pl([18.2, 4.6], [20.6, 7], [18.2, 9.4])),
  ]);
  def('repeat', { cat: 'media', tags: 'loop again', f: false }, (k) => [
    k.s('M4 11.4V10C4 8.2 5.4 6.8 7.2 6.8H19.6'), k.s(pl([17, 4.2], [19.6, 6.8], [17, 9.4])),
    k.s('M20 12.6V14C20 15.8 18.6 17.2 16.8 17.2H4.4'), k.s(pl([7, 14.6], [4.4, 17.2], [7, 19.8])),
  ]);

  // ── Speaker ──────────────────────────────────────────────────────────────
  // The small solid speaker that carries the volume waves.
  const SPEAKER_SOLID = 'M3.6 9.3H6.1L9 6C9.5 5.5 10.3 5.8 10.3 6.5V17.5C10.3 18.2 9.5 18.5 9 18L6.1 14.7H3.6C3 14.7 2.5 14.2 2.5 13.6V10.4C2.5 9.8 3 9.3 3.6 9.3Z';
  const WAVES = [[4.8, 57], [7.9, 55], [11, 53]];
  const waves = (k, n) => WAVES.slice(0, n).map(([r, a], i) => k.L(i === 0 ? 0 : i, [k.s(arc(9.4, 12, r, a, 180 - a))]));
  def('speaker.wave.1', { cat: 'media', tags: 'volume sound audio low', f: false }, (k) => [k.L(0, [k.sf(SPEAKER_SOLID, k.w * 0.35)])].concat(waves(k, 1)));
  def('speaker.wave.2', { cat: 'media', tags: 'volume sound audio', f: false }, (k) => [k.L(0, [k.sf(SPEAKER_SOLID, k.w * 0.35)])].concat(waves(k, 2)));
  def('speaker.wave.3', { cat: 'media', tags: 'volume sound audio loud', f: false }, (k) => [k.L(0, [k.sf(SPEAKER_SOLID, k.w * 0.35)])].concat(waves(k, 3)));
  alias('speaker.wave', 'speaker.wave.3');
  // The larger outline speaker, used on its own and slashed for mute.
  const SPEAKER = 'M5.4 8.6H8.6L14.3 4.4C15.1 3.8 16.3 4.3 16.3 5.4V18.6C16.3 19.7 15.1 20.2 14.3 19.6L8.6 15.4H5.4C4.6 15.4 4 14.8 4 14V10C4 9.2 4.6 8.6 5.4 8.6Z';
  def('speaker', { cat: 'media', tags: 'sound audio mute', f: true, slash: [3.6, 3.6, 20.6, 20.6] }, (k) => [k.o(SPEAKER)]);

  // ── Music ────────────────────────────────────────────────────────────────
  const note = (k, dx) => [
    k.f(AG.G.xformPath(rotate(ellipse(9.1, 18.6, 3.1, 2.45), -18, 9.1, 18.6), { sx: 1, sy: 1, tx: dx, ty: 0 })),
    k.f(rect(11.55 + dx, 4.3, 1.3, 13.9, 0.2)),
    k.f(rpg([[11.55 + dx, 4.6], [17.6 + dx, 3.1], [17.6 + dx, 7.1], [12.85 + dx, 8.2]], [0.4, 0.6, 0.6, 0.2])),
  ];
  def('music.note', { cat: 'media', tags: 'song audio music track', f: false }, (k) => note(k, 0));
  def('music.note.list', { cat: 'media', tags: 'playlist songs queue', f: false }, (k) =>
    note(k, 3.7).concat([6.6, 9.9, 13.2].map((y) => k.s(line(2.6, y, 11, y)))));

  // ── Waveforms ────────────────────────────────────────────────────────────
  const BARS = [[4, 10.6, 13.4], [7.4, 7.8, 17], [10.6, 3, 21], [13.8, 9, 16], [17, 6.2, 18.4], [20.2, 10.4, 13.8]];
  def('waveform', { cat: 'media', tags: 'audio voice sound recording', f: false, enc: 'c', es: 0.6 }, (k) => BARS.map(([x, a, b]) => k.s(line(x, a, x, b))));
  def('waveform.path', { cat: 'media', tags: 'audio signal equalizer', f: false }, (k) => [
    k.s(pl([2.6, 12.6], [5, 12.6], [6, 10.2], [7.4, 16.4], [9, 7.6], [10.4, 18.6], [12, 3.4], [13.6, 18.6], [15, 7.6], [16.6, 16.4], [18, 10.2], [19, 12.6], [21.4, 12.6])),
  ]);

  // ── Headphones ───────────────────────────────────────────────────────────
  const CUP = crect(6, 17.6, 3.4, 7.2, 1.7);
  def('headphones', { cat: 'media', tags: 'audio listen music support', f: false }, (k) => [
    k.s(arc(12, 13, 8.7, 254, 466)),
    k.sf(rotate(CUP, -16, 6, 17.6), k.w * 0.35), k.sf(mirror(rotate(CUP, -16, 6, 17.6)), k.w * 0.35),
  ]);

  // ── Film & photo ─────────────────────────────────────────────────────────
  def('film', { cat: 'media', tags: 'video movie cinema', f: false }, (k) => {
    const holes = [6.6, 9.3, 12, 14.7, 17.4].flatMap((y) => [k.f(crect(4.3, y, 1.6, 1.6, 0.35)), k.f(crect(19.7, y, 1.6, 1.6, 0.35))]);
    return [k.L(0, [k.sf(rect(2.4, 4.6, 19.2, 14.8, 1.6), k.w * 0.4)], holes.concat([k.f(rect(7.3, 5.8, 9.4, 5.6, 0.5)), k.f(rect(7.3, 12.6, 9.4, 5.6, 0.5))]))];
  });
  const FRAME = rect(2.9, 4.3, 18.2, 16, 2.6);
  const SUN = circle(8.4, 10.2, 1.95);
  const HILLS = 'M3.2 16.6L6.3 14C6.8 13.6 7.5 13.6 8 14L9.8 15.4L13.6 12C14.1 11.6 14.9 11.6 15.4 12L20.8 16.6V18C20.8 19.4 19.7 20.3 18.4 20.3H5.6C4.3 20.3 3.2 19.4 3.2 18Z';
  def('photo', { cat: 'media', tags: 'image picture gallery', f: true }, (k) =>
    k.fill ? [k.L(0, [k.sf(FRAME)], [k.f(SUN), k.cut(k.f(HILLS), 0)])] : [k.s(FRAME), k.f(SUN), k.f(HILLS)]);
  def('photo.on.rectangle', { cat: 'media', tags: 'photos gallery album', f: false }, (k) => [
    k.L(1, [k.s('M5.6 4.6V4.2C5.6 3.1 6.5 2.2 7.6 2.2H19.8C20.9 2.2 21.8 3.1 21.8 4.2V14C21.8 15.1 20.9 16 19.8 16H19.4')]),
    k.L(0, [k.s(AG.G.tr(FRAME, 0.82, -1.6, 2.6)), k.f(AG.G.tr(SUN, 0.82, -1.6, 2.6)), k.f(AG.G.tr(HILLS, 0.82, -1.6, 2.6))]),
  ]);
});
