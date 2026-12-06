// Release an address from an AIS ban: writes ["<ip>"] to data/unblock.json on
// the server (AIS drains it every 5 s, which also clears strikes), then checks
// the btw page over the server's loopback, which AIS exempts.
//   node tools/ais-unblock-self.js <ip> [host-to-check]
const { Client } = require('ssh2');
const ip = process.argv[2];
const host = process.argv[3] || 'btw.allinechat.com';
if (!/^[0-9a-f:.]+$/i.test(ip || '')) { console.error('usage: node tools/ais-unblock-self.js <ip> [host]'); process.exit(1); }
const conn = new Client();
conn.on('ready', () => {
  const cmd =
    `echo '${JSON.stringify([ip])}' > /root/allinechat-server/data/unblock.json && sleep 7 && ` +
    `cat /root/allinechat-server/data/unblock.json; echo; ` +
    `curl -s -o /dev/null -w "loopback ${host}: %{http_code}\\n" -A Mozilla/5.0 -H "Host: ${host}" http://127.0.0.1:5000/`;
  conn.exec(cmd, (e, s) => {
    if (e) throw e;
    s.on('data', (d) => process.stdout.write(String(d)));
    s.stderr.on('data', (d) => process.stdout.write('ERR ' + d));
    s.on('close', () => conn.end());
  });
}).connect({ host: 'ORIGIN_SERVER_IP', port: 22, username: 'root', ...require('./deploy-conn').auth() });
