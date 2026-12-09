// 本地 CONNECT 隧道：把 github.com 的流量固定到能连通的 IP。
// 背景：这台机器的 DNS 把 github.com 解析到 20.205.243.166（连不上），
// 而 140.82.112.4 / 140.82.113.4 是通的。只监听 127.0.0.1，不对外。
const net = require('net');
const http = require('http');

const PIN = { 'github.com': ['140.82.112.4', '140.82.113.4'] };
const PORT = 18080;

const server = http.createServer((req, res) => {
  res.writeHead(405, { 'Content-Type': 'text/plain' });
  res.end('CONNECT only\n');
});

server.on('connect', (req, clientSocket, head) => {
  const [host, portStr] = String(req.url).split(':');
  const port = Number(portStr || 443);
  const targets = PIN[host] || [host];
  let i = 0;
  let done = false;

  clientSocket.on('error', () => clientSocket.destroy());

  const attempt = () => {
    if (done) return;
    if (i >= targets.length) {
      clientSocket.end('HTTP/1.1 502 Bad Gateway\r\n\r\n');
      return;
    }
    const target = targets[i++];
    const up = net.connect(port, target, () => {
      done = true;
      clientSocket.write('HTTP/1.1 200 Connection Established\r\n\r\n');
      if (head && head.length) up.write(head);
      up.pipe(clientSocket);
      clientSocket.pipe(up);
    });
    up.on('error', () => {
      up.destroy();
      if (!done) attempt();
    });
    up.on('close', () => { if (done) clientSocket.destroy(); });
  };

  attempt();
});

server.listen(PORT, '127.0.0.1', () => console.log('tunnel listening on 127.0.0.1:' + PORT));
