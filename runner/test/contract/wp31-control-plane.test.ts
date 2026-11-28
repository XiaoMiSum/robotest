import assert from 'node:assert/strict';
import { afterEach, describe, it } from 'node:test';
import { RunnerControlClient } from '../../src/channel/control-client.js';
import { startMockRunnerServer, type MockRunnerServer } from '../helpers/mock-runner-server.js';

const servers: MockRunnerServer[] = [];
const clients: RunnerControlClient[] = [];

async function sleep(ms: number): Promise<void> {
  await new Promise((resolve) => setTimeout(resolve, ms));
}

afterEach(async () => {
  for (const client of clients.splice(0)) client.stop();
  for (const server of servers.splice(0)) await server.close();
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

  it('认证拒绝时不重试风暴：连接失败后可停止', async () => {
    const server = await startMockRunnerServer({ expectedAuthorization: 'Bearer expected-secret-1234567890123456' });
    servers.push(server);
    const client = new RunnerControlClient({
      url: server.url,
      mode: 'cli',
      sharedKey: 'wrong-secret-12345678901234567890',
      allowInsecureLocal: true,
      initialBackoffMs: 20,
      maxBackoffMs: 20,
      connectTimeoutMs: 500,
    });
    clients.push(client);
    const p = client.start();
    await sleep(120);
    client.stop();
    await p;
    assert.ok(server.received.length === 0);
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
      onRegister: (frame, ws) => {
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
