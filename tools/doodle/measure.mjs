// Measures every motif's real bounding box in a headless browser and writes
// metrics.json, which build.mjs uses to pack by true size instead of by the
// nominal 100-box. Re-run after editing motifs.mjs:  node tools/doodle/measure.mjs
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { chromium } from "playwright";
import { MOTIFS, FILLERS, MICRO } from "./motifs.mjs";

const here = path.dirname(fileURLToPath(import.meta.url));
const all = [...MOTIFS, ...FILLERS, ...MICRO];
const svg =
  `<svg xmlns="http://www.w3.org/2000/svg" viewBox="-60 -60 120 120" width="120" height="120" fill="none" stroke="#000" stroke-width="2.6">` +
  all.map((m) => `<g id="${m.id}">${m.art}</g>`).join("") +
  `</svg>`;

const browser = await chromium.launch();
const page = await browser.newPage();
await page.setContent(`<!doctype html><body>${svg}</body>`);
const boxes = await page.evaluate(() =>
  Object.fromEntries(
    [...document.querySelectorAll("svg > g")].map((g) => {
      const b = g.getBBox();
      return [g.id, [b.x, b.y, b.width, b.height]];
    })
  )
);
await browser.close();

const r2 = (v) => Math.round(v * 100) / 100;
const metrics = {};
for (const [id, [x, y, w, h]] of Object.entries(boxes)) {
  // Centre of the box, and the radius of the circle the packer reserves. A
  // box's corners are almost never inked, so the half-diagonal is trimmed.
  const half = Math.hypot(w, h) / 2;
  const r = Math.max(Math.max(w, h) / 2, half * 0.86) + 1.3;
  metrics[id] = { cx: r2(x + w / 2), cy: r2(y + h / 2), w: r2(w), h: r2(h), r: r2(r) };
}
fs.writeFileSync(path.join(here, "metrics.json"), JSON.stringify(metrics, null, 1) + "\n");
console.log(`measured ${Object.keys(metrics).length} motifs`);
