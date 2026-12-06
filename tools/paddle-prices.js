// Runs on the server from /root/allinechat-server. Creates the Alline Plus
// prices that don't exist yet on the existing product, then records their ids
// in .env. Idempotent: a price is matched by its description before creating.
// Never prints the API key; ids are shortened in the output.
require('dotenv').config();
const fs = require('fs');

const key = process.env.PADDLE_API_KEY || '';
const env = process.env.PADDLE_ENV || (key.startsWith('pdl_sdbx_') ? 'sandbox' : 'production');
const base = env === 'sandbox' ? 'https://sandbox-api.paddle.com' : 'https://api.paddle.com';
const H = { Authorization: 'Bearer ' + key, 'Content-Type': 'application/json' };
const short = (id) => String(id || '').slice(0, 10) + '…';

const WANT = [
  { envKey: 'PADDLE_PRICE_PLUS_512', desc: 'Alline Plus 512 GB, monthly', name: '512 GB · Monthly', amount: '549', interval: 'month' },
  { envKey: 'PADDLE_PRICE_PLUS_256', desc: 'Alline Plus 256 GB, monthly', name: '256 GB · Monthly', amount: '399', interval: 'month' },
  { envKey: 'PADDLE_PRICE_PLUS_YEAR', desc: 'Alline Plus 1 TB, yearly', name: '1 TB · Yearly', amount: '6999', interval: 'year' },
  { envKey: 'PADDLE_PRICE_PLUS_512_YEAR', desc: 'Alline Plus 512 GB, yearly', name: '512 GB · Yearly', amount: '5499', interval: 'year' },
  { envKey: 'PADDLE_PRICE_PLUS_256_YEAR', desc: 'Alline Plus 256 GB, yearly', name: '256 GB · Yearly', amount: '3999', interval: 'year' },
];

async function api(method, path, body) {
  const r = await fetch(base + path, { method, headers: H, body: body ? JSON.stringify(body) : undefined });
  const j = await r.json().catch(() => ({}));
  if (!r.ok) throw new Error(method + ' ' + path + ' ' + r.status + ' ' + JSON.stringify(j.error || j).slice(0, 300));
  return j.data;
}

(async () => {
  if (!key || !process.env.PADDLE_PRICE_PLUS) throw new Error('Paddle key or the existing Plus price is missing');
  const existing = await api('GET', '/prices/' + process.env.PADDLE_PRICE_PLUS);
  const productId = existing.product_id;
  console.log('environment', env, 'product', short(productId), 'existing 1 TB monthly', existing.unit_price.amount, existing.unit_price.currency_code);

  const onProduct = await api('GET', '/prices?product_id=' + productId + '&per_page=100');
  const ids = {};
  for (const w of WANT) {
    if (process.env[w.envKey]) { ids[w.envKey] = process.env[w.envKey]; console.log('keep', w.envKey, '(already set)'); continue; }
    const found = onProduct.find((p) => p.description === w.desc && p.status === 'active');
    if (found) { ids[w.envKey] = found.id; console.log('reuse', w.desc, short(found.id)); continue; }
    const p = await api('POST', '/prices', {
      description: w.desc,
      name: w.name,
      product_id: productId,
      unit_price: { amount: w.amount, currency_code: 'USD' },
      billing_cycle: { interval: w.interval, frequency: 1 },
      tax_mode: 'account_setting',
    });
    ids[w.envKey] = p.id;
    console.log('created', w.desc, '$' + (Number(w.amount) / 100).toFixed(2), short(p.id));
  }

  // Record in .env, after a backup. Only lines for keys not already present.
  const envPath = '.env';
  const before = fs.readFileSync(envPath, 'utf8');
  const add = Object.entries(ids).filter(([k]) => !new RegExp('^' + k + '=', 'm').test(before));
  if (add.length) {
    fs.copyFileSync(envPath, '.env.bak-' + Date.now());
    const sep = before.endsWith('\n') ? '' : '\n';
    fs.writeFileSync(envPath, before + sep + '# Alline Plus plans (added ' + new Date().toISOString().slice(0, 10) + ')\n' +
      add.map(([k, v]) => k + '=' + v).join('\n') + '\n');
    console.log('.env: added', add.map(([k]) => k).join(', '));
  } else {
    console.log('.env: nothing to add');
  }
})().catch((e) => { console.error('FAILED', e.message); process.exit(1); });
