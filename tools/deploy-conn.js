// SSH credentials for every deploy / diagnostic script — from ONE untracked file.
//
//   const conn = require('./tools/deploy-conn');
//   client.connect(conn());                 // full connect options
//   { host, port, username, ...conn.auth() } // just the auth half
//
// Until 2026-10-05 the server's root password was a literal in ~36 tracked
// scripts (and copied into docs). It now lives nowhere in the repo: scripts
// authenticate with an SSH key whose path is in deploy.secrets.json, which is
// gitignored. The old password was rotated, so the copies left in git history
// open nothing.
//
// deploy.secrets.json (repo root, never committed):
//   {
//     "host": "ORIGIN_SERVER_IP", "port": 22, "username": "root",
//     "privateKeyPath": "C:/Users/<you>/.ssh/alline_deploy_ed25519",
//     "rootPassword": "<console recovery only — scripts never use it>"
//   }

const fs = require('fs');
const os = require('os');
const path = require('path');

const FILE = path.join(__dirname, '..', 'deploy.secrets.json');

function load() {
  let cfg;
  try {
    cfg = JSON.parse(fs.readFileSync(FILE, 'utf8'));
  } catch (e) {
    throw new Error(
      'deploy-conn: cannot read ' + FILE + ' — create it (see tools/deploy-conn.js for the shape). ' +
      'It is deliberately not in the repo.');
  }
  const keyPath = String(cfg.privateKeyPath || '').replace(/^~(?=\/|\\)/, os.homedir());
  let privateKey;
  try { privateKey = fs.readFileSync(keyPath); }
  catch { throw new Error('deploy-conn: private key not found at ' + keyPath); }
  return { cfg, privateKey };
}

/** The authentication half of ssh2's connect options. */
function auth() {
  return { privateKey: load().privateKey };
}

/** Full ssh2 connect options. */
function conn() {
  const { cfg, privateKey } = load();
  return {
    host: cfg.host || 'ORIGIN_SERVER_IP',
    port: cfg.port || 22,
    username: cfg.username || 'root',
    privateKey,
    readyTimeout: 30000,
  };
}

module.exports = conn;
module.exports.auth = auth;
module.exports.conn = conn;
