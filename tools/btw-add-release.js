// Add (or replace) one version in btw's changelog on the server, from release.json
// and build.gradle.kts. Same read → modify → atomic-write rule as the panel.
//   node tools/btw-add-release.js <YYYY-MM-DD> [platform]
const { Client } = require('ssh2');
const fs = require('fs');
const path = require('path');
const ROOT = path.join(__dirname, '..');
const date = process.argv[2];
const platform = process.argv[3] || 'Android';
if (!/^\d{4}-\d{2}-\d{2}$/.test(date || '')) { console.error('usage: node tools/btw-add-release.js YYYY-MM-DD [platform]'); process.exit(1); }
const gradle = fs.readFileSync(path.join(ROOT, 'app', 'build.gradle.kts'), 'utf8');
const version = /versionName\s*=\s*"([^"]+)"/.exec(gradle)[1];
const rel = JSON.parse(fs.readFileSync(path.join(ROOT, 'release.json'), 'utf8'));
const items = rel.notes.split('\n').filter((l) => l.startsWith('•')).map((l) => l.replace(/^•\s*/, '').trim() + (/[.!?]$/.test(l) ? '' : '.'));
const entry = { id: platform.toLowerCase() + '-' + version.replace(/\./g, '-'), version, codename: rel.codename, platform, date, items };
const script = `
const fs=require('fs');const f='/root/allinechat-server/data/btw.json';
const d=JSON.parse(fs.readFileSync(f,'utf8'));
if(!Array.isArray(d.changelog)){console.log('no changelog yet');process.exit(1)}
const e=${JSON.stringify(entry)};
d.changelog=d.changelog.filter(x=>x.id!==e.id);d.changelog.push(e);
fs.writeFileSync(f+'.tmp',JSON.stringify(d,null,2));fs.renameSync(f+'.tmp',f);
console.log('changelog now has',d.changelog.length,'versions; added',e.platform,e.version);`;
const c = new Client();
// Base64 through the shell: no quoting to get wrong.
c.on('ready', () => c.exec(`echo ${Buffer.from(script).toString('base64')} | base64 -d | node`, (e, s) => {
  if (e) throw e;
  s.on('data', (x) => process.stdout.write(String(x)));
  s.stderr.on('data', (x) => process.stdout.write('ERR ' + x));
  s.on('close', () => c.end());
})).connect({ host: 'ORIGIN_SERVER_IP', port: 22, username: 'root', ...require('./deploy-conn').auth() });
