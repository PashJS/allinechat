// Renders the Security spot from scene.html with headless Chromium.
//
//   node render.js cues   <out.json>
//   node render.js stills <outdir> <t1,t2,...>
//   node render.js video  <master.mkv> <ffmpeg>
//
// The scene is a pure function of time (window.seek(t)), so every frame is
// deterministic. Frames are captured over CDP as PNG and piped to ffmpeg.
// MG_TT=1: the TikTok upload ground (lifted, softer vignette).
// MG_GRAIN=none: no grain (the TikTok upload cut). Otherwise a fine temporal
// grain keeps the dark gradients from banding.
// MG_RANGE=a:b renders only frames [a, b), so workers can split the film.

const fs = require('fs');
const path = require('path');
const { spawn } = require('child_process');
const { chromium } = require('playwright');

const HERE = __dirname;
const KIT = path.resolve(HERE, '..');
const FPS = Number(process.env.MG_FPS || 30);

function page_html() {
  const b64 = (f) => fs.readFileSync(path.join(KIT, f)).toString('base64');
  return fs.readFileSync(path.join(HERE, 'scene.html'), 'utf8')
    .replace('%%INTER%%', 'data:font/woff2;base64,' + b64('assets/fonts/inter-latin.woff2'))
    .replace('%%MONO4%%', 'data:font/woff2;base64,' + b64('assets/fonts/jetbrains-mono-latin-400-normal.woff2'))
    .replace('%%MONO7%%', 'data:font/woff2;base64,' + b64('assets/fonts/jetbrains-mono-latin-700-normal.woff2'))
    .replace(/%%LOGO%%/g, 'data:image/svg+xml;base64,' + b64('assets/logo/alline-wordmark.svg'));
}

(async () => {
  const [mode, out, extra] = process.argv.slice(2);
  const fmt = process.env.MG_FMT || 'tiktok';     // MG_FMT=youtube: 1920x1080
  const size = fmt === 'youtube' ? { width: 1920, height: 1080 } : { width: 1080, height: 1920 };
  const build = path.join(HERE, 'build');
  fs.mkdirSync(build, { recursive: true });
  const htmlPath = path.join(build, `scene-${process.pid}.html`);
  fs.writeFileSync(htmlPath, page_html());

  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM || undefined });
  const page = await browser.newPage({ viewport: size, deviceScaleFactor: 1 });
  page.on('pageerror', (e) => { console.error('page error:', e.message); process.exitCode = 1; });
  page.on('console', (m) => { if (m.type() === 'error') console.error('console:', m.text()); });
  await page.goto('file://' + htmlPath);
  await page.evaluate(([tt, fmt]) => window.setup({ tt, fmt }), [process.env.MG_TT === '1', fmt]);

  if (mode === 'cues') {
    const data = await page.evaluate(() => ({ cues: window.CUES, times: window.TIMES }));
    fs.writeFileSync(out, JSON.stringify(data, null, 1));
  } else if (mode === 'stills') {
    fs.mkdirSync(out, { recursive: true });
    for (const t of extra.split(',').map(Number)) {
      await page.evaluate((t) => window.seek(t), t);
      await page.screenshot({ path: path.join(out, `security-${t.toFixed(2).padStart(5, '0')}.png`) });
    }
  } else if (mode === 'video') {
    const dur = await page.evaluate(() => window.TIMES.DUR);
    const n = Math.round(dur * FPS);
    const [a, b] = (process.env.MG_RANGE || `0:${n}`).split(':').map(Number);
    const grain = process.env.MG_GRAIN === 'none' ? '' : 'noise=alls=4:allf=t,';
    const ff = spawn(extra || 'ffmpeg', ['-y', '-loglevel', 'error', '-f', 'image2pipe', '-c:v', 'png', '-framerate', String(FPS), '-i', '-',
      '-vf', `${grain}format=yuv420p`, '-c:v', 'libx264', '-preset', 'ultrafast', '-crf', '8', out],
      { stdio: ['pipe', 'inherit', 'inherit'] });
    const cdp = await page.context().newCDPSession(page);
    for (let i = a; i < b; i++) {
      await page.evaluate((t) => window.seek(t), i / FPS);
      const { data } = await cdp.send('Page.captureScreenshot',
        { format: 'png', optimizeForSpeed: true, clip: { x: 0, y: 0, width: size.width, height: size.height, scale: 1 } });
      const buf = Buffer.from(data, 'base64');
      if (!ff.stdin.write(buf)) await new Promise((r) => ff.stdin.once('drain', r));
      if ((i - a) % 150 === 0) console.log(`  [security] frame ${i} (${a}-${b})`);
    }
    ff.stdin.end();
    await new Promise((r, j) => ff.on('close', (c) => (c ? j(new Error('ffmpeg ' + c)) : r())));
  }
  await browser.close();
  fs.rmSync(htmlPath, { force: true });
})().catch((e) => { console.error(e); process.exit(1); });
