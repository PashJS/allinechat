// YouTube thumbnail: a frame of the 16:9 film (the message turning into
// ciphertext on your phone) with thumbnail-sized type over it.
//
//   node thumbnail.js [t] [out.png]      (default t = 4.2 s)
//
// Rendered at 1920x1080, saved at 1280x720 by the caller (see README).

const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const HERE = __dirname;
const KIT = path.resolve(HERE, '..');
const b64 = (f) => fs.readFileSync(path.join(KIT, f)).toString('base64');

(async () => {
  const t = Number(process.argv[2] || 4.2);
  const out = process.argv[3] || path.join(HERE, 'build', 'thumb-1920.png');
  const html = fs.readFileSync(path.join(HERE, 'scene.html'), 'utf8')
    .replace('%%INTER%%', 'data:font/woff2;base64,' + b64('assets/fonts/inter-latin.woff2'))
    .replace('%%MONO4%%', 'data:font/woff2;base64,' + b64('assets/fonts/jetbrains-mono-latin-400-normal.woff2'))
    .replace('%%MONO7%%', 'data:font/woff2;base64,' + b64('assets/fonts/jetbrains-mono-latin-700-normal.woff2'))
    .replace(/%%LOGO%%/g, 'data:image/svg+xml;base64,' + b64('assets/logo/alline-wordmark.svg'));
  fs.mkdirSync(path.join(HERE, 'build'), { recursive: true });
  const file = path.join(HERE, 'build', `thumb-${process.pid}.html`);
  fs.writeFileSync(file, html);
  const browser = await chromium.launch({ executablePath: process.env.CHROMIUM || undefined });
  const page = await browser.newPage({ viewport: { width: 1920, height: 1080 } });
  await page.goto('file://' + file);
  await page.evaluate(() => window.setup({ fmt: 'youtube' }));
  await page.evaluate((t) => window.seek(t), t);
  await page.evaluate((logo) => {
    for (const id of ['tl0', 'tl1']) document.getElementById(id).style.display = 'none';
    const st = document.getElementById('stage');
    const glow = document.createElement('div');
    Object.assign(glow.style, { position: 'absolute', left: '-200px', top: '120px', width: '1300px', height: '900px',
      background: 'radial-gradient(ellipse at 40% 50%, rgba(0,0,0,.85) 0%, rgba(0,0,0,.55) 45%, rgba(0,0,0,0) 72%)' });
    st.appendChild(glow);
    const box = document.createElement('div');
    Object.assign(box.style, { position: 'absolute', left: '96px', top: '300px', fontFamily: 'Inter', fontWeight: 800,
      fontSize: '176px', lineHeight: '168px', letterSpacing: '-0.045em', color: '#F2F3F5', whiteSpace: 'pre',
      textShadow: '0 6px 40px rgba(0,0,0,.9)' });
    box.innerHTML = 'We can’t\nread <span style="color:#3A97FF">this.</span>';
    st.appendChild(box);
    const tag = document.createElement('div');
    Object.assign(tag.style, { position: 'absolute', left: '104px', top: '680px', fontFamily: 'JBM', fontSize: '40px',
      letterSpacing: '.02em', color: 'rgba(242,243,245,.7)', whiteSpace: 'pre' });
    tag.textContent = 'end-to-end encrypted, by default';
    st.appendChild(tag);
    const img = document.createElement('img');
    img.src = logo;
    Object.assign(img.style, { position: 'absolute', left: '100px', top: '110px', width: '300px' });
    st.appendChild(img);
    return new Promise((r) => (img.complete ? r() : (img.onload = r)));
  }, 'data:image/svg+xml;base64,' + b64('assets/logo/alline-wordmark.svg'));
  await page.screenshot({ path: out });
  await browser.close();
  fs.rmSync(file, { force: true });
})().catch((e) => { console.error(e); process.exit(1); });
