#!/usr/bin/env node
import { spawn } from 'node:child_process';
import { createServer, request as httpRequest } from 'node:http';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { CORS_PROBE_PORT } from '../src/shared/origins.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const electronCli = path.join(ROOT, 'node_modules/electron/cli.js');
const recorded = [];

function record(request) {
  recorded.push({
    method: request.method,
    url: request.url,
    origin: request.headers.origin ?? null,
    accessControlRequestMethod: request.headers['access-control-request-method'] ?? null,
    accessControlRequestHeaders: request.headers['access-control-request-headers'] ?? null,
    secFetchMode: request.headers['sec-fetch-mode'] ?? null,
    secFetchSite: request.headers['sec-fetch-site'] ?? null,
  });
}

const server = createServer((request, response) => {
  if (request.url === '/report') {
    response.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
    response.end(JSON.stringify(recorded));
    return;
  }

  record(request);
  response.writeHead(request.method === 'OPTIONS' ? 204 : 200, {
    'Content-Type': 'application/json; charset=utf-8',
  });
  response.end(request.method === 'OPTIONS' ? undefined : JSON.stringify({ ok: true }));
});

await new Promise((resolve, reject) => {
  server.once('error', reject);
  server.listen(CORS_PROBE_PORT, '127.0.0.1', resolve);
});

const child = spawn(process.execPath, [electronCli, '.', '--cors-probe'], {
  cwd: ROOT,
  stdio: ['ignore', 'pipe', 'pipe'],
});
let buffer = '';
let clientResult = null;
let finished = false;

function finish(code) {
  if (finished) return;
  finished = true;
  child.kill();
  server.close();
  process.exitCode = code;
}

child.stdout.on('data', (chunk) => {
  const text = chunk.toString();
  process.stdout.write(text);
  buffer += text;
  const marker = '[desktop-smoke] ';
  const index = buffer.lastIndexOf(marker);
  if (index >= 0 && clientResult === null) {
    try {
      clientResult = JSON.parse(buffer.slice(index + marker.length).split(/\r?\n/)[0]);
    } catch {
      clientResult = { error: '无法解析客户端结果' };
    }
  }
});
child.stderr.on('data', (chunk) => process.stderr.write(chunk));

child.on('exit', async () => {
  const report = await new Promise((resolve) => {
    const probe = httpRequest(
      { hostname: '127.0.0.1', port: CORS_PROBE_PORT, path: '/report', method: 'GET' },
      (response) => {
        let body = '';
        response.on('data', (chunk) => { body += chunk; });
        response.on('end', () => {
          try { resolve(JSON.parse(body)); } catch { resolve([]); }
        });
      },
    );
    probe.on('error', () => resolve([]));
    probe.end();
  });

  console.log('\n=== Electron 实际请求（自有回环测试服务，无 CORS 响应头）===');
  console.log(JSON.stringify({ client: clientResult, serverObserved: report }, null, 2));
  if (report.length === 0) console.log('⚠ 服务未收到请求：可能被浏览器策略在发出前拦截');
  finish(report.length > 0 ? 0 : 1);
});
