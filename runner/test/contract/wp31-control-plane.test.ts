import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { afterEach, describe, it } from 'node:test';
import { RunnerControlClient } from '../../src/channel/control-client.js';
import { CONNECTION_NONCE, OWNER_ID } from '../helpers/frames.js';
import { startMockRunnerServer, type MockRunnerServer } from '../helpers/mock-runner-server.js';

const servers: MockRunnerServer[] = [];
const clients: RunnerControlClient[] = [];
const rawServers: Array<{ close: () => Promise<void> }> = [];

async function sleep(ms: number): Promise<void> {
  await new Promise((resolve) => setTimeout(resolve, ms));
}

afterEach(async () => {
  for (const client of clients.splice(0)) client.stop();
  for (const server of servers.splice(0)) await server.close();
  for (const server of rawServers.splice(0)) await server.close();
});

describe('WP-3.1 注册控制面（本端受控合约）', () => {
  it('握手 Authorization 成功，register 后收到 register.ack 并复用 runnerId', async () => {
    const server = await startMockRunnerServer({
      expectedAuthorization: 'Bearer shared-secret-12345678901234567890',
      onRegister: (_frame, ws) => {
        server.send(ws, {
          type: 'register.ack',
          ts: new Date().toISOString(),
          payload: { runnerId: 'runner-1', owner: null, protocolVersion: 'v1' },
        });
      },
    });
    servers.push(server);

    const client = new RunnerControlClient({
      url: server.url,
      mode: 'cli',
      sharedKey: 'shared-secret-12345678901234567890',
      allowInsecureLocal: true,
      heartbeatIntervalMs: 60_000,
    });
    clients.push(client);
    void client.start();

    for (let i = 0; i < 50 && client.currentState !== 'ready'; i++) await sleep(20);
    assert.equal(client.currentState, 'ready');
    assert.equal(client.currentRunnerId, 'runner-1');
    assert.equal(server.received[0]?.['type'], 'register');
  });

  it('401 认证拒绝自然终止，不退避重试', async () => {
    let hits = 0;
    const http = createServer((req, res) => {
      if (req.headers.upgrade) {
        hits += 1;
        res.statusCode = 401;
        res.setHeader('x-secret', 'do-not-log');
        res.end('unauthorized');
        return;
      }
      res.statusCode = 404;
      res.end();
    });
    await new Promise<void>((resolve) => http.listen(0, '127.0.0.1', () => resolve()));
    rawServers.push({ close: () => new Promise<void>((resolve) => http.close(() => resolve())) });
    const addr = http.address();
    const port = typeof addr === 'object' && addr ? addr.port : 0;

    const warnings: string[] = [];
    const client = new RunnerControlClient({
      url: `ws://127.0.0.1:${port}/ws/runner`,
      mode: 'cli',
      sharedKey: 'wrong-secret-12345678901234567890',
      allowInsecureLocal: true,
      initialBackoffMs: 10,
      maxBackoffMs: 10,
      logger: { info: () => {}, warn: (m) => warnings.push(String(m)), error: () => {} },
    });
    clients.push(client);

    await client.start();
    await sleep(80);

    assert.equal(client.currentState, 'stopped');
    assert.equal(hits, 1);
    assert.ok(warnings.some((m) => m.includes('rejected')));
    assert.equal(warnings.some((m) => m.includes('do-not-log')), false);
  });

  it('403 策略拒绝自然终止，不退避重试', async () => {
    let hits = 0;
    const http = createServer((req, res) => {
      if (req.headers.upgrade) {
        hits += 1;
        res.statusCode = 403;
        res.end('forbidden');
        return;
      }
      res.statusCode = 404;
      res.end();
    });
    await new Promise<void>((resolve) => http.listen(0, '127.0.0.1', () => resolve()));
    rawServers.push({ close: () => new Promise<void>((resolve) => http.close(() => resolve())) });
    const addr = http.address();
    const port = typeof addr === 'object' && addr ? addr.port : 0;

    const client = new RunnerControlClient({
      url: `ws://127.0.0.1:${port}/ws/runner`,
      mode: 'cli',
      sharedKey: 'shared-secret-12345678901234567890',
      allowInsecureLocal: true,
      initialBackoffMs: 10,
      maxBackoffMs: 10,
      logger: { info: () => {}, warn: () => {}, error: () => {} },
    });
    clients.push(client);
    await client.start();
    await sleep(80);
    assert.equal(client.currentState, 'stopped');
    assert.equal(hits, 1);
  });

  it('临时握手失败保持退避重连，stop 可中止', async () => {
    let hits = 0;
    const http = createServer((req, res) => {
      if (req.headers.upgrade) {
        hits += 1;
        res.statusCode = 503;
        res.end('busy');
        return;
      }
      res.statusCode = 404;
      res.end();
    });
    await new Promise<void>((resolve) => http.listen(0, '127.0.0.1', () => resolve()));
    rawServers.push({ close: () => new Promise<void>((resolve) => http.close(() => resolve())) });
    const addr = http.address();
    const port = typeof addr === 'object' && addr ? addr.port : 0;

    const client = new RunnerControlClient({
      url: `ws://127.0.0.1:${port}/ws/runner`,
      mode: 'cli',
      sharedKey: 'shared-secret-12345678901234567890',
      allowInsecureLocal: true,
      initialBackoffMs: 10,
      maxBackoffMs: 20,
      logger: { info: () => {}, warn: () => {}, error: () => {} },
    });
    clients.push(client);
    const p = client.start();
    await sleep(120);
    assert.ok(hits >= 2);
    client.stop();
    await p;
    assert.equal(client.currentState, 'stopped');
  });

  it('15s idle 心跳发送（测试用短周期）', async () => {
    const server = await startMockRunnerServer({
      expectedAuthorization: 'Bearer shared-secret-12345678901234567890',
      onRegister: (_frame, ws) => {
        server.send(ws, {
          type: 'register.ack', ts: new Date().toISOString(),
          payload: { runnerId: 'runner-hb', owner: null, protocolVersion: 'v1' },
        });
      },
    });
    servers.push(server);
    const client = new RunnerControlClient({
      url: server.url,
      mode: 'cli',
      sharedKey: 'shared-secret-12345678901234567890',
      allowInsecureLocal: true,
      heartbeatIntervalMs: 30,
    });
    clients.push(client);
    void client.start();
    for (let i = 0; i < 50 && client.currentState !== 'ready'; i++) await sleep(20);
    await sleep(120);
    const heartbeats = server.received.filter((f) => f['type'] === 'heartbeat');
    assert.ok(heartbeats.length >= 2);
    const hb = heartbeats[0] as { payload?: { runnerId?: string; status?: string } };
    assert.equal(hb.payload?.runnerId, 'runner-hb');
    assert.equal(hb.payload?.status, 'idle');
  });

  it('断连后指数退避重连并复用 runnerId', async () => {
    let registerCount = 0;
    const server = await startMockRunnerServer({
      expectedAuthorization: 'Bearer shared-secret-12345678901234567890',
      onRegister: (_frame, ws) => {
        registerCount += 1;
        server.send(ws, {
          type: 'register.ack', ts: new Date().toISOString(),
          payload: { runnerId: 'runner-re', owner: null, protocolVersion: 'v1' },
        });
        if (registerCount === 1) setTimeout(() => { try { ws.terminate(); } catch {} }, 20);
      },
    });
    servers.push(server);
    const client = new RunnerControlClient({
      url: server.url,
      mode: 'cli',
      sharedKey: 'shared-secret-12345678901234567890',
      allowInsecureLocal: true,
      heartbeatIntervalMs: 60_000,
      initialBackoffMs: 20,
      maxBackoffMs: 40,
    });
    clients.push(client);
    void client.start();
    for (let i = 0; i < 150 && registerCount < 2; i++) await sleep(20);
    client.stop();
    assert.ok(registerCount >= 2);
    const registers = server.received.filter((f) => f['type'] === 'register') as Array<{ payload?: { runnerId?: string } }>;
    assert.equal(registers[1]?.payload?.runnerId, 'runner-re');
  });

  it('协议不兼容 error 后停止重试', async () => {
    let registerCount = 0;
    const server = await startMockRunnerServer({
      expectedAuthorization: 'Bearer shared-secret-12345678901234567890',
      onRegister: (_frame, ws) => {
        registerCount += 1;
        server.send(ws, {
          type: 'error', ts: new Date().toISOString(),
          payload: { code: 'PROTOCOL_VERSION', message: 'unsupported' },
        });
        ws.close(1008, 'protocol');
      },
    });
    servers.push(server);
    const client = new RunnerControlClient({
      url: server.url,
      mode: 'cli',
      sharedKey: 'shared-secret-12345678901234567890',
      allowInsecureLocal: true,
      initialBackoffMs: 20,
      maxBackoffMs: 20,
    });
    clients.push(client);
    await client.start();
    assert.equal(registerCount, 1);
    assert.equal(client.currentState, 'stopped');
  });

  it('register.ack 带 nonce 时形成绑定身份，断连即清空', async () => {
    const key = 'shared-secret-12345678901234567890';
    const server = await startMockRunnerServer({
      expectedAuthorization: `Bearer ${key}`,
      onRegister: (_frame, ws) => {
        server.send(ws, {
          type: 'register.ack', ts: new Date().toISOString(),
          payload: {
            runnerId: 'runner-bind', owner: OWNER_ID, protocolVersion: 'v2', connectionNonce: CONNECTION_NONCE,
          },
        });
      },
    });
    servers.push(server);
    const client = new RunnerControlClient({
      url: server.url, mode: 'cli', sharedKey: key, allowInsecureLocal: true, heartbeatIntervalMs: 60_000,
    });
    clients.push(client);
    void client.start();
    for (let i = 0; i < 50 && client.currentState !== 'ready'; i += 1) await sleep(20);
    assert.deepEqual(client.currentBinding, {
      runnerId: 'runner-bind', mode: 'cli', ownerId: OWNER_ID, connectionNonce: CONNECTION_NONCE,
    });

    server.connections[0]?.terminate();
    for (let i = 0; i < 50 && client.currentBinding !== null; i += 1) await sleep(20);
    assert.equal(client.currentBinding, null);
  });

  it('WS_PROTOCOL_INVALID 在注册阶段视为不可恢复策略拒绝', async () => {
    let registerCount = 0;
    const server = await startMockRunnerServer({
      expectedAuthorization: 'Bearer shared-secret-12345678901234567890',
      onRegister: (_frame, ws) => {
        registerCount += 1;
        server.send(ws, {
          type: 'error', ts: new Date().toISOString(),
          payload: { code: 'WS_PROTOCOL_INVALID', message: 'bad frame' },
        });
      },
    });
    servers.push(server);
    const client = new RunnerControlClient({
      url: server.url,
      mode: 'cli',
      sharedKey: 'shared-secret-12345678901234567890',
      allowInsecureLocal: true,
      initialBackoffMs: 20,
      maxBackoffMs: 20,
    });
    clients.push(client);
    await client.start();
    assert.equal(registerCount, 1);
  });
});
