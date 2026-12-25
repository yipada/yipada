const http = require('http');

http.createServer((req, res) => {
  let body = '';
  req.on('data', c => body += c);
  req.on('end', () => {
    console.log('\n--- Webhook received ---');
    console.log(req.method, req.url);
    console.log('Headers:', req.headers);
    console.log('Body:', body);

    if (req.url === '/fail') {
      res.writeHead(500, { 'Content-Type': 'text/plain' });
      return res.end('simulated server error');
    }
    if (req.url === '/fail-permanent') {
      res.writeHead(404, { 'Content-Type': 'text/plain' });
      return res.end('simulated permanent error');
    }

    res.writeHead(200, { 'Content-Type': 'text/plain' });
    res.end('ok');
  });
}).listen(9999, () => {
  console.log('Listening on http://0.0.0.0:9999');
});
