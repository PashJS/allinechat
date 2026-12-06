/**
 * Alline Dev — VS Code extension.
 *
 * The panel is a webview in the activity bar. It has three states, and which one
 * you see depends on a single call to /dev/v1/status:
 *
 *   not connected  → welcome + the id field, with where to find the id
 *   connected      → the free tools (skill file, docs) + why LIVE preview is off
 *   subscriber     → the same tools plus LIVE preview
 *
 * The entitlement is asked of the server every time the panel opens rather than
 * trusted from storage: a lapsed subscription must not keep working because the
 * last answer is still cached in the editor.
 */
const vscode = require('vscode');
const fs = require('fs');
const path = require('path');

const USER_ID_KEY = 'alline.userId';
const DEBUG_APP_KEY = 'alline.debugApp';
const DOCS_URL = 'https://developer.allinechat.com/docs';
const SUBSCRIBE_URL = 'https://allinechat.com/pricing';

function serverUrl() {
  return String(
    vscode.workspace.getConfiguration('alline').get('server') || 'https://allinechat.com'
  ).replace(/\/+$/, '');
}

/**
 * Ask the server what this id is entitled to.
 *
 * Network failure is reported as its own state — never as "not subscribed".
 * Silently downgrading someone who is paying because their wifi dropped is worse
 * than saying the check failed.
 */
async function fetchStatus(userId) {
  const url = `${serverUrl()}/dev/v1/status?userId=${encodeURIComponent(userId)}`;
  try {
    const res = await fetch(url, { headers: { Accept: 'application/json' } });
    if (!res.ok) return { state: 'error', message: `Server returned ${res.status}` };
    const data = await res.json();
    if (!data.found) return { state: 'unknown-id' };
    return {
      state: 'ok',
      name: data.name || data.username,
      username: data.username,
      developer: data.developer === true,
    };
  } catch (err) {
    return { state: 'error', message: (err && err.message) || 'Could not reach Alline' };
  }
}

/**
 * Get a session token for this id, minting one if we do not have it.
 *
 * Lazy on purpose: an account connected before this existed has an id in storage
 * but no token, and `connect` never fires again for it. Minting only there meant
 * the chat frame loaded signed-out and looped on the front door forever.
 */
async function ensureToken(context, userId) {
  const existing = await context.secrets.get('alline.token');
  if (existing) return existing;
  try {
    const res = await fetch(`${serverUrl()}/dev/v1/session`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ userId }),
    });
    const data = await res.json();
    if (res.ok && data.token) {
      await context.secrets.store('alline.token', data.token);
      return data.token;
    }
  } catch (e) { /* reported by the status call */ }
  return null;
}

/**
 * Push the workspace Mini App into this account's chat list, or take it out.
 *
 * The bundle is sent to the server rather than kept in the editor because the
 * chat list is drawn by the phone and the web app too — a build that only the
 * extension knew about could never appear in either.
 */
async function pushDebugApp(context, remove, silent) {
  const userId = context.globalState.get(USER_ID_KEY);
  if (!userId) {
    if (!silent) vscode.window.showErrorMessage('Connect your Alline account first.');
    return;
  }
  const token = await ensureToken(context, userId);
  if (!token) {
    if (!silent) {
      vscode.window.showErrorMessage('Could not sign in to Alline. Try reconnecting your account.');
    }
    return;
  }

  let body = null;
  if (!remove) {
    const folder = (vscode.workspace.workspaceFolders || [])[0];
    if (!folder) {
      if (!silent) vscode.window.showErrorMessage('Open your Mini App folder first.');
      return;
    }
    try {
      const app = await require('./preview').readApp(folder);
      body = JSON.stringify({ manifest: app.manifest, bundle: app.bundle });
    } catch (err) {
      if (!silent) vscode.window.showErrorMessage(err.message || 'Could not read this Mini App.');
      return;
    }
  }

  try {
    const res = await fetch(`${serverUrl()}/dev/v1/debug-app`, {
      method: remove ? 'DELETE' : 'PUT',
      headers: Object.assign(
        { Authorization: `Bearer ${token}` },
        remove ? {} : { 'Content-Type': 'application/json' }
      ),
      body: body || undefined,
    });
    if (!res.ok) {
      const data = await res.json().catch(() => ({}));
      throw new Error(data.error || `Server returned ${res.status}`);
    }
    // Once it is in the chat list, saves keep it current (see watchDebugApp).
    await context.globalState.update(DEBUG_APP_KEY, !remove);
    if (!silent) {
      vscode.window.showInformationMessage(
        remove
          ? 'Removed your Mini App from your Alline chat list.'
          : 'Added to your Alline chat list with a Debug badge. Every save now updates it live; ' +
            'run "Alline: Remove Mini App from Chat List" to take it out.'
      );
    }
  } catch (err) {
    if (!silent) {
      vscode.window.showErrorMessage(`Couldn't reach Alline: ${err.message || 'unknown error'}`);
    }
  }
}

/**
 * Keep the pushed build in step with the editor.
 *
 * Only runs once the app is actually in the chat list, and only re-pushes on an
 * explicit save — not on every keystroke, which would upload a syntactically
 * broken bundle several times a second. Failures here are silent: a save is not
 * the moment to interrupt someone with a network error, and the next save
 * retries anyway.
 */
function watchDebugApp(context) {
  let timer = null;
  return vscode.workspace.onDidSaveTextDocument((doc) => {
    if (context.globalState.get(DEBUG_APP_KEY) !== true) return;
    const folder = (vscode.workspace.workspaceFolders || [])[0];
    if (!folder || !doc.uri.fsPath.startsWith(folder.uri.fsPath)) return;
    if (timer) clearTimeout(timer);
    timer = setTimeout(() => pushDebugApp(context, false, true), 250);
  });
}

class AllinePanel {
  constructor(context) {
    this.context = context;
    this.view = null;
    this.mode = 'tools';   // 'tools' | 'chat'
  }

  resolveWebviewView(view) {
    this.view = view;
    view.webview.options = {
      enableScripts: true,
      localResourceRoots: [vscode.Uri.joinPath(this.context.extensionUri, 'media')],
    };
    view.webview.onDidReceiveMessage((msg) => this.onMessage(msg));
    view.onDidChangeVisibility(() => { if (view.visible) this.refresh(); });
    this.render({ state: 'loading' });
    this.refresh();
  }

  async onMessage(msg) {
    switch (msg && msg.type) {
      case 'connect': {
        const id = String(msg.userId || '').trim();
        if (!id) return;
        await this.context.globalState.update(USER_ID_KEY, id);
        // Sign in straight away: the id IS the credential now, so there is
        // nothing else to ask for. A stale token from a previous id must go
        // first, or the new account would inherit the old session.
        await this.context.secrets.delete('alline.token');
        await ensureToken(this.context, id);
        this.refresh();
        break;
      }
      case 'disconnect':
        await this.context.globalState.update(USER_ID_KEY, undefined);
        await this.context.globalState.update('alline.account', undefined);
        await this.context.secrets.delete('alline.token');
        this.refresh();
        break;
      case 'retry':
        this.refresh();
        break;
      case 'skill':
        vscode.commands.executeCommand('alline.addSkillFile');
        break;
      case 'docs':
        vscode.commands.executeCommand('alline.openDocs');
        break;
      case 'preview':
        vscode.commands.executeCommand('alline.livePreview');
        break;
      case 'addDebugApp':
        vscode.commands.executeCommand('alline.addDebugApp');
        break;
      case 'removeDebugApp':
        vscode.commands.executeCommand('alline.removeDebugApp');
        break;
      case 'chat':
        // In the panel itself, not a separate tab — this is where people expect
        // a sidebar app to live.
        this.mode = 'chat';
        this.refresh();
        break;
      case 'tools':
        this.mode = 'tools';
        this.refresh();
        break;
      case 'subscribe':
        vscode.env.openExternal(vscode.Uri.parse(SUBSCRIBE_URL));
        break;
    }
  }

  async refresh() {
    if (!this.view) return;
    const userId = this.context.globalState.get(USER_ID_KEY);
    if (!userId) return this.render({ state: 'welcome' });
    this.render({ state: 'loading' });
    if (this.mode === 'chat') {
      const token = await ensureToken(this.context, userId);
      return this.render({ state: 'chat', token });
    }
    const status = await fetchStatus(userId);
    // Only a real answer moves the entitlement. A failed lookup must not silently
    // downgrade someone who is paying — but it also must not pretend to know, so
    // the last good answer is what the offline screen shows.
    if (status.state === 'ok') {
      this.context.globalState.update('alline.developer', status.developer === true);
    } else if (status.state === 'error') {
      status.developer = this.context.globalState.get('alline.developer') === true;
    }
    // The preview signs in as the account whose id was entered here, so a Mini App
    // sees the same user it would on the phone. Kept only on a successful lookup —
    // a network error must not overwrite a good answer with a blank one.
    if (status.state === 'ok') {
      this.context.globalState.update('alline.account', {
        id: userId,
        username: status.username,
        name: status.name,
      });
    }
    this.render(Object.assign({ userId }, status));
  }

  render(model) {
    if (!this.view) return;
    this.view.webview.html = html(this.view.webview, this.context.extensionUri, model);
  }
}

/** Everything the webview needs, inline — a panel this small does not need a bundle. */
function html(webview, extensionUri, model) {
  const nonce = String(Date.now()) + Math.random().toString(36).slice(2);
  const csp =
    `default-src 'none'; style-src ${webview.cspSource} 'unsafe-inline'; ` +
    `script-src 'nonce-${nonce}'; img-src ${webview.cspSource}; ` +
    `frame-src ${serverUrl()};`;
  return `<!doctype html>
<html><head>
<meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="${csp}">
<style>
  :root { color-scheme: light dark; }
  body {
    margin: 0; padding: 16px 14px 24px;
    font: 13px/1.5 var(--vscode-font-family);
    color: var(--vscode-foreground);
  }
  h1 { font-size: 16px; margin: 0 0 6px; }
  p { margin: 0 0 12px; color: var(--vscode-descriptionForeground); }
  .card {
    border: 1px solid var(--vscode-panel-border, rgba(128,128,128,.3));
    border-radius: 6px; padding: 12px; margin-bottom: 12px;
  }
  .steps { margin: 0; padding-left: 18px; color: var(--vscode-descriptionForeground); }
  .steps li { margin-bottom: 3px; }
  code {
    background: var(--vscode-textCodeBlock-background, rgba(128,128,128,.15));
    padding: 1px 5px; border-radius: 3px; font-family: var(--vscode-editor-font-family);
  }
  input {
    width: 100%; box-sizing: border-box; margin: 8px 0;
    padding: 6px 8px; border-radius: 3px;
    background: var(--vscode-input-background); color: var(--vscode-input-foreground);
    border: 1px solid var(--vscode-input-border, transparent);
    font-family: var(--vscode-editor-font-family);
  }
  button {
    width: 100%; padding: 7px 10px; margin-bottom: 8px;
    border: 0; border-radius: 3px; cursor: pointer;
    font: inherit; font-weight: 600;
    background: var(--vscode-button-background); color: var(--vscode-button-foreground);
  }
  button:hover { background: var(--vscode-button-hoverBackground); }
  button.ghost {
    background: var(--vscode-button-secondaryBackground);
    color: var(--vscode-button-secondaryForeground);
  }
  button.ghost:hover { background: var(--vscode-button-secondaryHoverBackground); }
  .who { display: flex; align-items: center; gap: 8px; margin-bottom: 12px; }
  .who .name { font-weight: 600; }
  .badge {
    font-size: 10px; font-weight: 700; letter-spacing: .4px; text-transform: uppercase;
    padding: 2px 6px; border-radius: 999px;
    background: var(--vscode-badge-background); color: var(--vscode-badge-foreground);
  }
  .badge.pro { background: var(--vscode-charts-purple, #8957e5); color: #fff; }
  .locked { opacity: .55; }
  .note {
    font-size: 12px; color: var(--vscode-descriptionForeground);
    border-left: 2px solid var(--vscode-charts-purple, #8957e5);
    padding-left: 10px; margin: 10px 0 12px;
  }
  .err { color: var(--vscode-errorForeground); }
  a { color: var(--vscode-textLink-foreground); }
  /* Chat mode: the web client fills the panel, with one row to get back. */
  body:has(.chat) { padding: 0; height: 100vh; display: flex; flex-direction: column; overflow: hidden; }
  .chatbar { flex: 0 0 auto; padding: 4px 6px; }
  .back {
    width: auto; margin: 0; padding: 3px 9px; border-radius: 999px;
    font-size: 11.5px; background: transparent; color: var(--vscode-foreground); opacity: .8;
  }
  .back:hover { background: rgba(128,128,128,.2); }
  iframe.chat { flex: 1; width: 100%; border: 0; }
</style>
</head><body>
${body(model)}
<script nonce="${nonce}">
  const vscode = acquireVsCodeApi();
  const send = (type, extra) => vscode.postMessage(Object.assign({ type }, extra || {}));
  document.querySelectorAll('[data-send]').forEach((b) => {
    b.addEventListener('click', () => send(b.dataset.send));
  });
  // The embedded app cannot reach the extension directly — it is a cross-origin
  // frame — so it posts up and this relays.
  window.addEventListener('message', (e) => {
    if (e.data && e.data.type === 'alline:preview') send('preview');
  });
  const form = document.getElementById('connect');
  if (form) {
    const go = () => send('connect', { userId: document.getElementById('uid').value });
    document.getElementById('connect-btn').addEventListener('click', go);
    document.getElementById('uid').addEventListener('keydown', (e) => {
      if (e.key === 'Enter') go();
    });
  }
</script>
</body></html>`;
}

function body(model) {
  if (model.state === 'chat') {
    // ?t= is read once by home.js, written to this frame's own storage and
    // stripped from the URL. Without it the partitioned cookie never sticks and
    // the app loops back to the front door.
    const handoff = '/?embed=vscode' +
      (model.token ? '&t=' + encodeURIComponent(model.token) : '');
    return `<div class="chatbar"><button class="back" data-send="tools">&#8592; Alline Dev</button></div>
      <iframe class="chat" src="${serverUrl()}${handoff}" referrerpolicy="origin"
        allow="camera; microphone; clipboard-read; clipboard-write; autoplay"></iframe>`;
  }
  if (model.state === 'loading') return `<h1>Alline</h1><p>Checking your account…</p>`;

  if (model.state === 'welcome' || model.state === 'unknown-id') {
    const problem =
      model.state === 'unknown-id'
        ? `<p class="err">No Alline account has that ID. Check for a typo and try again.</p>`
        : '';
    return `
      <h1>Welcome to Alline VS Code extension!</h1>
      <p>Build Alline Mini Apps without leaving your editor.</p>
      <div class="card" id="connect">
        <strong>Enter your Alline user ID</strong>
        <ol class="steps">
          <li>Open Alline</li>
          <li>Go to <code>Settings → Account</code></li>
          <li>Tap <code>User ID</code> to copy it</li>
        </ol>
        <input id="uid" placeholder="e.g. a1b2c3d4e5f60718" spellcheck="false" autofocus>
        ${problem}
        <button id="connect-btn">Connect</button>
      </div>
      <p>Your ID identifies you — it is not a password, and the extension never asks for one.</p>`;
  }

  if (model.state === 'error') {
    // Offline is not signed-out, and it is not unsubscribed. The tools that work
    // without the network keep working — LIVE preview falls back to the bundled
    // runtime, and the entitlement is the one this account last checked out as.
    // Hiding everything behind a retry button meant losing wifi took the whole
    // extension with it, including a preview that needs nothing from the server.
    const offlineTools = model.developer
      ? `<button data-send="preview">Open LIVE preview</button>
         <button class="ghost" data-send="skill">Add ALLINE_SKILL.md</button>`
      : `<button class="ghost" data-send="skill">Add ALLINE_SKILL.md</button>`;
    return `
      <h1>Alline</h1>
      <p class="err">Couldn't reach Alline: ${escapeHtml(model.message || 'unknown error')}</p>
      <p>Your account is still connected — this is a connection problem, not a
         subscription one. Anything needing the server (chat, pushing a Mini App
         to your chat list) waits until you are back.</p>
      ${offlineTools}
      <button class="ghost" data-send="retry">Try again</button>
      <button class="ghost" data-send="disconnect">Disconnect account</button>`;
  }

  const who = `
    <div class="who">
      <span class="name">${escapeHtml(model.name || '')}</span>
      <span class="badge ${model.developer ? 'pro' : ''}">${
        model.developer ? 'Developer' : 'Free'
      }</span>
    </div>`;

  const tools = `
    <button data-send="chat">Open Alline Chat</button>
    <button class="ghost" data-send="addDebugApp">Add my mini-app to my chatlists</button>
    <button class="ghost" data-send="skill">Add ALLINE_SKILL.md</button>
    <button class="ghost" data-send="docs">Explore documentation</button>`;

  if (model.developer) {
    return `
      <h1>Welcome to Alline VS Code extension!</h1>
      ${who}
      <button data-send="preview">Open LIVE preview</button>
      ${tools}
      <button class="ghost" data-send="disconnect">Disconnect account</button>`;
  }

  return `
    <h1>Welcome to Alline VS Code extension!</h1>
    ${who}
    ${tools}
    <div class="card locked">
      <strong>LIVE preview</strong>
      <p style="margin:4px 0 0">Run your Mini App as you type, on Alline's real runtime.</p>
    </div>
    <p class="note">For LIVE Preview, subscribe to Alline Developer subscription</p>
    <button data-send="subscribe">See Alline Developer</button>
    <button class="ghost" data-send="disconnect">Disconnect account</button>`;
}

function escapeHtml(s) {
  return String(s).replace(/[&<>"']/g, (c) =>
    ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c])
  );
}

// ── Commands ────────────────────────────────────────────────────────────────

async function addSkillFile(context) {
  const folder = (vscode.workspace.workspaceFolders || [])[0];
  if (!folder) {
    vscode.window.showErrorMessage('Open a folder first — there is nowhere to put the file.');
    return;
  }
  const source = path.join(context.extensionPath, 'media', 'ALLINE_SKILL.md');
  const target = vscode.Uri.joinPath(folder.uri, 'ALLINE_SKILL.md');

  try {
    await vscode.workspace.fs.stat(target);
    const overwrite = await vscode.window.showWarningMessage(
      'ALLINE_SKILL.md already exists in this workspace.',
      { modal: true },
      'Overwrite'
    );
    if (overwrite !== 'Overwrite') return;
  } catch (_) {
    // Not there — nothing to confirm.
  }

  const contents = fs.readFileSync(source);
  await vscode.workspace.fs.writeFile(target, contents);
  vscode.window.showTextDocument(await vscode.workspace.openTextDocument(target));
}

function activate(context) {
  const panel = new AllinePanel(context);
  context.subscriptions.push(
    vscode.window.registerWebviewViewProvider('alline.panel', panel),
    vscode.commands.registerCommand('alline.addSkillFile', () => addSkillFile(context)),
    vscode.commands.registerCommand('alline.openChat', () => require('./chat').open(context)),
    vscode.commands.registerCommand('alline.openDocs', () =>
      vscode.env.openExternal(vscode.Uri.parse(DOCS_URL))
    ),
    watchDebugApp(context),
    vscode.commands.registerCommand('alline.addDebugApp', () => pushDebugApp(context, false)),
    vscode.commands.registerCommand('alline.removeDebugApp', () => pushDebugApp(context, true)),
    vscode.commands.registerCommand('alline.signOut', async () => {
      await context.globalState.update(USER_ID_KEY, undefined);
      panel.refresh();
    }),
    vscode.commands.registerCommand('alline.livePreview', () => {
      // Gate the command too, not just the button: a command is reachable from
      // the palette, and a gate only on the UI is not a gate.
      if (context.globalState.get('alline.developer') !== true) {
        vscode.window
          .showInformationMessage(
            'LIVE preview needs an Alline Developer subscription.',
            'See Alline Developer'
          )
          .then((pick) => {
            if (pick) vscode.env.openExternal(vscode.Uri.parse(SUBSCRIBE_URL));
          });
        return;
      }
      require('./preview').open(context);
    })
  );
}

function deactivate() {}

// pushDebugApp is exported for the offline test harness (tools/selftest.js),
// which drives these flows without a running editor.
module.exports = { activate, deactivate, pushDebugApp };
