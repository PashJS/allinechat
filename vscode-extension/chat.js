/**
 * Alline Chat inside the editor.
 *
 * This is the real web client in an iframe, not a reimplementation. Messaging,
 * contacts, communities, settings, Mini Apps — whatever the web app can do, this
 * can do, and it stays current on its own because the server serves it.
 *
 * Rebuilding a chat client here would mean a second E2E implementation, a second
 * socket layer and a second set of bugs, all drifting from the real one. The
 * iframe has none of that: it IS the client.
 *
 * Free for everyone. Only LIVE preview is gated on Alline Developer.
 */
const vscode = require('vscode');

let panel = null;

function serverUrl() {
  return String(
    vscode.workspace.getConfiguration('alline').get('server') || 'https://allinechat.com'
  ).replace(/\/+$/, '');
}

function open(context) {
  if (panel) {
    panel.reveal(panel.viewColumn);
    return;
  }

  panel = vscode.window.createWebviewPanel(
    'alline.chat',
    'Alline Chat',
    vscode.ViewColumn.Active,
    {
      enableScripts: true,
      // Keep the socket connected and the conversation scrolled where you left
      // it when the tab goes background. Reloading on every tab switch would
      // drop the websocket and re-fetch the inbox.
      retainContextWhenHidden: true,
    }
  );
  panel.onDidDispose(() => { panel = null; });
  panel.webview.html = shell(panel.webview, serverUrl());
}

function shell(webview, origin) {
  // frame-src is the only thing opened up, and only to the Alline origin the
  // extension is configured for. The frame runs as allinechat.com — its own
  // origin — so the session, the E2E keys and the socket all behave exactly as
  // they do in a browser tab. The editor cannot read into it and it cannot
  // reach the editor.
  const csp =
    `default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; ` +
    `frame-src ${origin};`;

  return `<!doctype html>
<html><head>
<meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="${csp}">
<style>
  html, body { margin: 0; height: 100%; overflow: hidden; background: var(--vscode-editor-background); }
  iframe { display: block; width: 100%; height: 100%; border: 0; }
  .fallback {
    position: absolute; inset: 0; display: none; place-items: center; text-align: center;
    padding: 40px; font: 13px/1.6 var(--vscode-font-family); color: var(--vscode-foreground);
  }
</style>
</head><body>
<iframe
  src="${origin}/"
  allow="camera; microphone; clipboard-read; clipboard-write; autoplay"
  referrerpolicy="origin"></iframe>
<div class="fallback" id="fallback">
  Alline Chat couldn't load. Check your connection, or open
  <strong>${origin}</strong> in a browser.
</div>
<script>
  // A blocked or failed frame leaves a blank panel with no explanation, which
  // reads as a broken extension rather than a network problem.
  setTimeout(() => {
    const f = document.querySelector('iframe');
    let alive = false;
    try { alive = !!(f.contentWindow && f.contentWindow.length >= 0); } catch (e) { alive = true; }
    if (!alive) document.getElementById('fallback').style.display = 'grid';
  }, 6000);
</script>
</body></html>`;
}

module.exports = { open };
