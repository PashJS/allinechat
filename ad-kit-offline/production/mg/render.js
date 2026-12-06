// Renders the motion-graphics spot from scene.html with headless Chromium.
//
//   node render.js <tiktok|youtube> cues  <out.json>
//   node render.js <tiktok|youtube> stills <outdir> <t1,t2,...>
//   node render.js <tiktok|youtube> video <master.mkv> <ffmpeg>
//
// MG_SCALE=2 renders at twice the pixel density (4K: 2160x3840 / 3840x2160).
// The scene is vector, so nothing is upscaled.
// MG_FPS sets the frame rate (default 30); the scene is sampled at exactly
// i/FPS, so 120 fps is 120 real frames, not interpolated or slowed down.
// MG_RANGE=a:b renders only frames [a, b), so several workers can split a film.
// The scene is a pure function of time (window.seek(t)), so every frame is
// deterministic; frames are screenshotted and piped to ffmpeg as PNG.

const fs = require('fs');
const path = require('path');
const { spawn } = require('child_process');
const { chromium } = require('playwright');

const HERE = __dirname;
const KIT = path.resolve(HERE, '..', '..');
const FPS = Number(process.env.MG_FPS || 30);

function page_html() {
  const b64 = (f) => fs.readFileSync(path.join(KIT, f)).toString('base64');
  return fs.readFileSync(path.join(HERE, 'scene.html'), 'utf8')
    .replace('%%FONT%%', 'data:font/woff2;base64,' + b64('assets/fonts/inter-latin.woff2'))
    .replace(/%%LOGO%%/g, 'data:image/svg+xml;base64,' + b64('assets/logo/alline-wordmark.svg'))
    .replace('%%ICONS%%', fs.readFileSync(path.join(HERE, 'icons.json'), 'utf8'));
}

(async () => {
  const [fmt, mode, out, extra] = process.argv.slice(2);
  const size = fmt === 'youtube' ? { width: 1920, height: 1080 } : { width: 1080, height: 1920 };
  const build = path.join(HERE, '..', 'build', 'mg');
  fs.mkdirSync(build, { recursive: true });
  const htmlPath = path.join(build, `scene-${fmt}-${process.pid}.html`);   // one per worker
  fs.writeFileSync(htmlPath, page_html());

  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM || undefined });
  const scale = Number(process.env.MG_SCALE || 1);
  const page = await browser.newPage({ viewport: size, deviceScaleFactor: scale });
  page.on('pageerror', (e) => { console.error('page error:', e.message); process.exitCode = 1; });
  await page.goto('file://' + htmlPath);
  // MG_SAFE=1: the Promote-safe cut (see scene.html)
  // MG_TT=1: the TikTok-optimised ground (see scene.html)
  await page.evaluate(([f, safe, tt]) => window.setup(f, { safe, tt }), [fmt, process.env.MG_SAFE === '1', process.env.MG_TT === '1']);

  if (mode === 'cues') {
    const data = await page.evaluate(() => ({ cues: window.CUES, times: window.TIMES }));
    fs.writeFileSync(out, JSON.stringify(data, null, 1));
  } else if (mode === 'stills') {
    fs.mkdirSync(out, { recursive: true });
    for (const t of extra.split(',').map(Number)) {
      await page.evaluate((t) => window.seek(t), t);
      await page.screenshot({ path: path.join(out, `${fmt}-${t.toFixed(2).padStart(5, '0')}.png`) });
    }
  } else if (mode === 'video') {
    const dur = await page.evaluate(() => window.TIMES.DUR);
    const n = Math.round(dur * FPS);
    const [a, b] = (process.env.MG_RANGE || `0:${n}`).split(':').map(Number);
    const ff = spawn(extra || 'ffmpeg', ['-y', '-loglevel', 'error', '-f', 'image2pipe', '-c:v', 'png', '-framerate', String(FPS), '-i', '-',
      // fine temporal grain keeps the dark gradients from banding after compression
      // (finer and lighter at 4K, where each grain is a quarter of the size).
      // MG_GRAIN=static: a fixed dither instead, for platforms that re-encode
      // hard (TikTok): it stops banding but costs their encoder almost nothing.
      // The noise filter's seed is fixed, so split workers get the same dither.
      // MG_GRAIN=none: no grain at all (TikTok's encoder smears it into blotches).
      '-vf', `${process.env.MG_GRAIN === 'none' ? '' : process.env.MG_GRAIN === 'static' ? 'noise=alls=3,' : `noise=alls=${scale > 1 ? 3 : 4}:allf=t,`}format=yuv420p`,
      '-c:v', 'libx264', '-preset', 'ultrafast', '-crf', '8', out],
      { stdio: ['pipe', 'inherit', 'inherit'] });
    // CDP capture with optimizeForSpeed: still lossless PNG, ~7x faster at 4K
    // than page.screenshot() (which spends most of its time compressing).
    const cdp = await page.context().newCDPSession(page);
    for (let i = a; i < b; i++) {
      await page.evaluate((t) => window.seek(t), i / FPS);
      // (the clip's scale is what makes CDP honour MG_SCALE; without it you get 1x)
      const { data } = await cdp.send('Page.captureScreenshot',
        { format: 'png', optimizeForSpeed: true, clip: { x: 0, y: 0, width: size.width, height: size.height, scale } });
      const buf = Buffer.from(data, 'base64');
      if (!ff.stdin.write(buf)) await new Promise((r) => ff.stdin.once('drain', r));
      if ((i - a) % 300 === 0) console.log(`  [mg] ${fmt} frame ${i} (${a}-${b})`);
    }
    ff.stdin.end();
    await new Promise((r, j) => ff.on('close', (c) => (c ? j(new Error('ffmpeg ' + c)) : r())));
  }
  await browser.close();
  fs.rmSync(htmlPath, { force: true });
})().catch((e) => { console.error(e); process.exit(1); });
