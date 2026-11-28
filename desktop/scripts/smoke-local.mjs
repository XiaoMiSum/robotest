#!/usr/bin/env node
import { spawn, spawnSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { createServer } from 'node:http';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { SMOKE_SERVER_PORT } from '../src/shared/origins.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const ENTRY = path.join(ROOT, 'test-entry/index.html');
const electronCli = path.join(ROOT, 'node_modules/electron/cli.js');

const generated = spawnSync(process.execPath, [path.join(ROOT, 'scripts/generate-preload.mjs'), '--dev'], {
  cwd: ROOT,
  encoding: 'utf8',
});
if (generated.status !== 0) {
  console.error(generated.stderr || generated.stdout);
  process.exit(1);
}

const server = createServer((request, response) => {
  const url = new URL(request.url ?? '/', `http://127.0.0.1:${SMOKE_SERVER_PORT}`);
  if (url.pathname === '/health') {
    response.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
    response.end(JSON.stringify({ ok: true, service: 'desktop-smoke-controlled-server' }));
    return;
  }
  if (url.pathname === '/smoke.html') {
    response.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8' });
    response.end(readFileSync(ENTRY));
    return;
  }
  response.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
  response.end('not found');
});

await new Promise((resolve, reject) => {
  server.once('error', reject);
  server.listen(SMOKE_SERVER_PORT, '127.0.0.1', resolve);
});

const child = spawn(process.execPath, [electronCli, '.', '--smoke-dev'], { cwd: ROOT, stdio: ['ignore', 'pipe', 'pipe'] });
let buffer = '';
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
  if (index >= 0) {
    const line = buffer.slice(index + marker.length).split(/\r?\n/)[0];
    try {
      const result = JSON.parse(line);
      const healthy = result.failed === false && result.details?.config === null && result.checks?.localServer === true;
      console.log(healthy ? '本地受控 Server 冒烟通过' : '本地受控 Server 冒烟失败');
      finish(healthy ? 0 : 1);
    } catch {
      finish(1);
    }
  }
});

child.stderr.on('data', (chunk) => process.stderr.write(chunk));
child.on('exit', (code) => finish(code ?? 1));
