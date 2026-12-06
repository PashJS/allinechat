// Packs the Alline doodle motifs into one seamless tile and writes the SVG
// every client ships.
//
//   node tools/doodle/build.mjs            → assets/doodle/alline-doodle.svg
//                                            + the Android and web copies
//
// The tile is a transparent image whose only ink is black line art, which is
// the shape a pattern wallpaper wants: clients never show it directly, they
// use it as a mask over a four-colour gradient (see docs/DOODLE_BACKGROUND.md).
//
// Layout is deterministic — same SEED, same tile — so a rebuild after adding
// a motif only moves things as much as the new motif forces.
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { MOTIFS, FILLERS, MICRO } from "./motifs.mjs";

const here = path.dirname(fileURLToPath(import.meta.url));
const root = path.resolve(here, "../..");
const metrics = JSON.parse(fs.readFileSync(path.join(here, "metrics.json"), "utf8"));

// One unit = 1 dp / pt / CSS px. A phone is ~400 wide, so one tile covers a
// whole screen and the repeat only shows on tablets and desktops.
export const W = 432;
export const H = 864;
const STROKE = 1.4;          // line weight, same for every motif at any scale
const SEED = 0xA11;
const BIG_R = [26.5, 31];  // packed radius of a big motif
const GAP = 14;              // clear space aimed for between big motifs
const MINI_R = [8, 10.5];    // packed radius of a gap filler
const MINI_PAD = 7;          // clear space around a filler
const MICRO_PAD = 5.5;       // clear space around a dot / ring / plus
const MICRO_MAX = 56;        // cap, so the gaps stay calm rather than busy

// ── deterministic rng ────────────────────────────────────────────────
let seed = SEED >>> 0;
const rnd = () => {
  seed = (seed + 0x6d2b79f5) >>> 0;
  let t = seed;
  t = Math.imul(t ^ (t >>> 15), t | 1);
  t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
  return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
};
const between = ([a, b]) => a + (b - a) * rnd();
const shuffle = (list) => {
  const a = list.slice();
  for (let i = a.length - 1; i > 0; i--) {
    const j = Math.floor(rnd() * (i + 1));
    [a[i], a[j]] = [a[j], a[i]];
  }
  return a;
};

// Distance on the torus: the tile's edges are glued, so a motif near the
// right edge is a neighbour of one near the left.
const wrap = (d, size) => {
  d %= size;
  if (d > size / 2) d -= size;
  if (d < -size / 2) d += size;
  return d;
};
const delta = (a, b) => [wrap(b.x - a.x, W), wrap(b.y - a.y, H)];

const angleFor = (m) =>
  m.rot === "any" ? rnd() * 360 : (m.tilt ?? 0) + (rnd() * 2 - 1) * m.rot;

// ── 1. big motifs: one of each, sized alike, relaxed until evenly spread ──
const placed = shuffle(MOTIFS).map((m) => {
  const mt = metrics[m.id];
  const R = between(BIG_R);
  return { m, mt, R, s: R / mt.r, a: angleFor(m), flip: m.flip && rnd() < 0.5, x: 0, y: 0 };
});

// Seed positions by best-candidate sampling so relaxation starts spread out.
placed.forEach((it, i) => {
  let best = null;
  for (let k = 0; k < 80; k++) {
    const c = { x: rnd() * W, y: rnd() * H };
    let room = Infinity;
    for (let j = 0; j < i; j++) {
      const [dx, dy] = delta(c, placed[j]);
      room = Math.min(room, Math.hypot(dx, dy) - placed[j].R - it.R);
    }
    if (!best || room > best.room) best = { ...c, room };
  }
  it.x = best.x;
  it.y = best.y;
});

// Push apart anything closer than its two radii plus the gap. The target gap
// is a little more than the tile can give, so the leftover spreads evenly.
for (let pass = 0; pass < 900; pass++) {
  const strength = 0.5 * (1 - pass / 1100);
  for (let i = 0; i < placed.length; i++) {
    for (let j = i + 1; j < placed.length; j++) {
      const a = placed[i], b = placed[j];
      let [dx, dy] = delta(a, b);
      let d = Math.hypot(dx, dy);
      const want = a.R + b.R + GAP;
      if (d >= want) continue;
      if (d < 0.01) { dx = rnd() - 0.5; dy = rnd() - 0.5; d = Math.hypot(dx, dy); }
      const push = ((want - d) / d) * strength * 0.5;
      a.x -= dx * push; a.y -= dy * push;
      b.x += dx * push; b.y += dy * push;
    }
  }
  for (const it of placed) {
    it.x = ((it.x % W) + W) % W;
    it.y = ((it.y % H) + H) % H;
  }
}
let tightest = Infinity;
for (let i = 0; i < placed.length; i++)
  for (let j = i + 1; j < placed.length; j++) {
    const [dx, dy] = delta(placed[i], placed[j]);
    tightest = Math.min(tightest, Math.hypot(dx, dy) - placed[i].R - placed[j].R);
  }

// ── 2. fillers: repeatedly drop one into the largest remaining hole ───────
const STEP = 3;
const cols = Math.floor(W / STEP), rows = Math.floor(H / STEP);
const room = new Float32Array(cols * rows).fill(1e9);
const claim = (it) => {
  for (let gy = 0; gy < rows; gy++)
    for (let gx = 0; gx < cols; gx++) {
      const [dx, dy] = delta({ x: gx * STEP, y: gy * STEP }, it);
      const r = Math.hypot(dx, dy) - it.R;
      const k = gy * cols + gx;
      if (r < room[k]) room[k] = r;
    }
};
placed.forEach(claim);

const widest = () => {
  let k = 0;
  for (let i = 1; i < room.length; i++) if (room[i] > room[k]) k = i;
  return { x: (k % cols) * STEP, y: Math.floor(k / cols) * STEP, room: room[k] };
};
const decks = new Map();
const draw = (list, near) => {
  // Deal from a shuffled deck so types rotate; skip a type whose last copy is
  // close by, so two identical fillers never sit side by side.
  if (!decks.has(list) || decks.get(list).length === 0) decks.set(list, shuffle(list));
  const deck = decks.get(list);
  for (let i = 0; i < deck.length; i++) {
    const m = deck[i];
    const twin = placed.findLast((p) => p.m === m);
    if (twin) {
      const [dx, dy] = delta(near, twin);
      if (Math.hypot(dx, dy) < 110) continue;
    }
    return deck.splice(i, 1)[0];
  }
  return deck.shift();
};

let minis = 0, micros = 0;
for (;;) {
  const hole = widest();
  if (hole.room < MINI_R[0] + MINI_PAD) break;
  const m = draw(FILLERS, hole);
  const mt = metrics[m.id];
  const R = Math.min(between(MINI_R), hole.room - MINI_PAD);
  const it = { m, mt, R, s: R / mt.r, a: angleFor(m), flip: false, x: hole.x, y: hole.y };
  placed.push(it);
  claim(it);
  minis++;
}
while (micros < MICRO_MAX) {
  const hole = widest();
  const m = draw(MICRO, hole);
  const mt = metrics[m.id];
  const R = mt.r * between([0.5, 0.62]);
  if (hole.room < R + MICRO_PAD) break;
  const it = { m, mt, R, s: R / mt.r, a: angleFor(m), flip: false, x: hole.x, y: hole.y };
  placed.push(it);
  // Reserve extra room so dots don't cluster in one wide hole.
  claim({ ...it, R: R + 9 });
  micros++;
}

// ── 3. write the tile ────────────────────────────────────────────────────
const f = (v) => +v.toFixed(2);
const group = (it, ox, oy) => {
  const sx = it.flip ? -it.s : it.s;
  return (
    `<g transform="translate(${f(it.x + ox)} ${f(it.y + oy)}) rotate(${f(it.a)}) scale(${f(sx)} ${f(it.s)}) ` +
    `translate(${f(-it.mt.cx)} ${f(-it.mt.cy)})" stroke-width="${f(STROKE / it.s)}">${it.m.art}</g>`
  );
};
let body = "";
for (const it of placed) {
  // Anything that pokes over an edge is drawn again on the opposite side,
  // which is what makes the tile seamless.
  const reach = (Math.hypot(it.mt.w, it.mt.h) / 2) * it.s + STROKE;
  const xs = [0], ys = [0];
  if (it.x - reach < 0) xs.push(W);
  if (it.x + reach > W) xs.push(-W);
  if (it.y - reach < 0) ys.push(H);
  if (it.y + reach > H) ys.push(-H);
  for (const ox of xs) for (const oy of ys) body += group(it, ox, oy) + "\n";
}
const svg =
  `<svg xmlns="http://www.w3.org/2000/svg" width="${W}" height="${H}" viewBox="0 0 ${W} ${H}" ` +
  `fill="none" stroke="#000" stroke-linecap="round" stroke-linejoin="round">\n` +
  `<!-- Alline doodle tile. Original artwork, generated by tools/doodle/build.mjs: edit the motifs there, not here. -->\n` +
  body +
  `</svg>\n`;

const outputs = [
  "assets/doodle/alline-doodle.svg",
  "app/src/main/assets/svg/alline_doodle.svg",
  "server/public/web/alline-doodle.svg",
];
if (!process.argv.includes("--dry")) {
  for (const rel of outputs) {
    const file = path.join(root, rel);
    fs.mkdirSync(path.dirname(file), { recursive: true });
    fs.writeFileSync(file, svg);
  }
}
console.log(
  `${MOTIFS.length} motifs, ${minis} fillers, ${micros} dots · tightest gap ${tightest.toFixed(1)} · ${(svg.length / 1024).toFixed(0)} KB`
);
