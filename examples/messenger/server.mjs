/**
 * Dev server for the messenger example.
 *
 *   node server.mjs          →  http://localhost:5173
 *
 * It exists so nobody has to copy credentials out of a web console and paste
 * them into source. It reads ONE value — your secret key — from .env, asks
 * Alline for the project's own app id and publishable key, and injects those
 * two public values into the page as it serves it.
 *
 * The secret key never leaves this process. It is not written into the HTML, it
 * is not sent to the browser, and it is not in any response. That separation is
 * the whole point: the publishable key is meant to be shipped, the secret key
 * never is.
 *
 * This is also the shape a real deployment takes — a small backend that holds
 * the secret and hands the front end only what it may hold. The /token endpoint
 * below shows the production version of sign-in, where your server decides who
 * someone is instead of letting them in anonymously.
 */
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const PORT = Number(process.env.PORT) || 5173;
const BASE_URL = process.env.ALLINE_BASE_URL || 'https://allinechat.com';

// ── Find the secret key ─────────────────────────────────────────────────────
// Environment first, then a .env walking up from here, so it works whether you
// run it from this folder or from the repo root.
function readEnvFile() {
  let dir = here;
  for (let i = 0; i < 5; i++) {
    const f = path.join(dir, '.env');
    if (fs.existsSync(f)) return fs.readFileSync(f, 'utf-8');
    const up = path.dirname(dir);
    if (up === dir) break;
    dir = up;
  }
  return '';
}
function fromEnvFile(name) {
  // Deliberately not a full dotenv parser: one name, one line, quotes trimmed.
  const m = new RegExp(`^\\s*${name}\\s*=\\s*(.*)$`, 'm').exec(readEnvFile());
  return m ? m[1].trim().replace(/^["']|["']$/g, '') : '';
}

const SECRET = process.env.ALLINE_API_KEY || fromEnvFile('ALLINE_API_KEY');

function die(msg) {
  console.error(`\n  ${msg}\n`);
  process.exit(1);
}

if (!SECRET) {
  die('No ALLINE_API_KEY found.\n' +
      '  Put your secret key in .env:  ALLINE_API_KEY=alline_sk_live_…\n' +
      '  Get one at https://dev.allinechat.com → Alline APIs.');
}
if (!/^alline_sk_/.test(SECRET)) {
  die(`ALLINE_API_KEY is not a secret key (it starts "${SECRET.slice(0, 14)}…").\n` +
      '  This server needs the SECRET key, alline_sk_live_… — it stays here and never\n' +
      '  reaches the browser. The publishable key is fetched automatically.');
}

// ── Ask Alline who we are ───────────────────────────────────────────────────
async function loadProject() {
  const r = await fetch(`${BASE_URL}/v1/project`, { headers: { Authorization: `Bearer ${SECRET}` } });
  const body = await r.json().catch(() => ({}));
  if (!r.ok) {
    die(`Alline refused the key: ${body?.error?.message || `HTTP ${r.status}`}\n` +
        '  If you rotated or revoked it, put the new one in .env.');
  }
  return body;
}

const project = await loadProject();

if (!project.publishableKey) {
  die('This project has no publishable key, so a browser has nothing it is allowed to hold.\n' +
      '  Create one at https://dev.allinechat.com → your project → API keys → New publishable key.');
}
// Messages is the only one this app cannot run without. The rest are told
// about, not enforced — the page checks the same list and does without them.
const OPTIONAL = { users: 'display names in the chat list', presence: 'online dots' };
const missing = Object.keys(OPTIONAL).filter((k) => project.services[k] === false);

if (!project.services.messages) {
  die(`"${project.name}" does not have the Messages service enabled.\n` +
      '  Turn it on at https://dev.allinechat.com → your project → Services.');
}
/**
 * Is "Sign in with Alline" actually usable from here?
 *
 * It only works if THIS exact URL is on the project's allowed redirect list,
 * and the list is exact-match by design. Computed per request from the port the
 * server really bound to, not the one it asked for — the port fallback below
 * can land on 5174, and a readiness check for 5173 would then be a lie that
 * shows a button leading straight to Alline's error page.
 */
function signInState(port) {
  const redirectUri = `http://localhost:${port}/`;
  // A link straight to the panel that fixes it, rather than a trail of
  // breadcrumbs through a console the developer has not opened before.
  const panel = 'https://dev.allinechat.com/platform/projects/' + project.id;
  const listed = (project.redirectUris || []).includes(redirectUri);
  const on = project.allineSignIn !== false;
  const open = '<a href="' + panel + '" target="_blank" rel="noreferrer">Open the project →</a>';
  let why = '';
  if (!on) {
    why = 'Sign in with Alline is switched off for this project.<br><br>' + open;
  } else if (!listed) {
    why = 'To enable <b>Sign in with Alline</b>, add <code>' + redirectUri + '</code> to this ' +
      'project’s allowed redirect URLs, then restart this server.<br><br>' + open;
  }
  return { redirectUri, signInReady: on && listed, signInWhy: why };
}

/** The port actually in use, filled in once the server is listening. */
let boundPort = PORT;

if (!project.allowAnonymous) {
  console.warn('  Note: anonymous sign-in is off for this project, so the page cannot sign itself in.\n' +
               '        Either enable it (Project → Services → Auth) or point the page at /token below.');
}

// ── Serve ───────────────────────────────────────────────────────────────────
const html = fs.readFileSync(path.join(here, 'index.html'), 'utf-8');

const server = http.createServer(async (req, res) => {
  const url = new URL(req.url, `http://localhost:${PORT}`);

  /**
   * The production sign-in path, for when you turn anonymous access off.
   *
   * A real version authenticates the caller FIRST — a session cookie, a JWT,
   * whatever you already use — and passes that identity as `userId`. As written
   * it trusts a query parameter, which is fine for a demo on your own machine
   * and is an open door on the public internet. Do not ship it as-is.
   */
  if (url.pathname === '/token') {
    const userId = url.searchParams.get('userId');
    if (!userId) {
      res.writeHead(400, { 'Content-Type': 'application/json' });
      return res.end(JSON.stringify({ error: 'pass ?userId=' }));
    }
    const r = await fetch(`${BASE_URL}/v1/auth/tokens`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${SECRET}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({ userId, displayName: url.searchParams.get('name') || userId }),
    });
    const body = await r.text();
    res.writeHead(r.status, { 'Content-Type': 'application/json' });
    return res.end(body);
  }

  if (url.pathname === '/' || url.pathname === '/index.html') {
    // The two public values, injected. The page reads window.ALLINE_CONFIG and
    // falls back to its own constants if this server is not the one serving it.
    const inject =
      `<script>window.ALLINE_CONFIG=${JSON.stringify({
        appId: project.id,
        publicKey: project.publishableKey,
        baseUrl: BASE_URL,
        ...signInState(boundPort),
        // So the page can skip calls to services that would 404 anyway.
        services: project.services,
        // Version-stamped by the server, so a fixed SDK reaches the browser on
        // the next load instead of after a cache expires.
        sdkUrl: project.sdkUrl || undefined,
      })};</script>\n`;
    const page = html.replace('<script type="module">', inject + '<script type="module">');
    res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' });
    return res.end(page);
  }

  res.writeHead(404, { 'Content-Type': 'text/plain' });
  res.end('Not found');
});

function banner(port) {
  boundPort = port;
  const st = signInState(port);
  console.log(`
  Messenger — built on Alline APIs

  project   ${project.name}  (${project.id})
  plan      ${project.plan}
  key       ${project.publishableKey.slice(0, 18)}…   (publishable — the secret one stays here)

  sign-in   ${st.signInReady
              ? 'Sign in with Alline is live'
              : 'guest only — add ' + st.redirectUri + ' to the project\'s allowed redirect URLs'}

${missing.length ? `  note      ${missing.map((k) => k + ' is off — no ' + OPTIONAL[k]).join('\n            ')}
            turn them on at dev.allinechat.com → your project → Services

` : ''}  open      http://localhost:${port}
            …and again in a second window, then copy one ID into the other's "New chat".
`);
}

/**
 * A busy port is not a crash.
 *
 * Node's default is an unhandled 'error' event and a stack trace about
 * `uv_handle`, which says nothing about the actual problem: something else is
 * already on this port — very often an earlier copy of this same script. Step
 * forward a few ports and say so; give up with an instruction, not a trace.
 *
 * The success callback is attached ONCE here rather than passed to
 * server.listen(port, cb). listen() registers its callback on 'listening', and
 * a failed attempt never fires it — so retrying with a callback each time left
 * the earlier ones attached and printed a banner per attempt, announcing ports
 * the server was not actually on.
 */
server.once('listening', () => banner(server.address().port));

function listen(port, attemptsLeft = 10) {
  const onError = (e) => {
    if (e.code !== 'EADDRINUSE') throw e;
    if (attemptsLeft <= 0) {
      die(`Ports ${PORT}–${port} are all busy.\n` +
          `  Pick one yourself:  PORT=8080 node server.mjs`);
    }
    console.log(`  port ${port} is busy — trying ${port + 1}`);
    listen(port + 1, attemptsLeft - 1);
  };
  server.once('error', onError);
  // Drop the retry handler once we are up, so a later runtime error is not
  // mistaken for a bind failure.
  server.once('listening', () => server.removeListener('error', onError));
  server.listen(port);
}
listen(PORT);

// Ctrl-C should actually free the port, so the next run is clean.
for (const sig of ['SIGINT', 'SIGTERM']) {
  process.on(sig, () => { server.close(() => process.exit(0)); });
}
