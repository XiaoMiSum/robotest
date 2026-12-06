import assert from 'node:assert/strict';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { Readable } from 'node:stream';
import { afterEach, describe, it } from 'node:test';
import { loadConfig } from '../../src/cli/config.js';
import { formatHostStatus, HOST_STATUS_PREFIX } from '../../src/cli/host-status.js';
import { readAccessTokenFromStdin } from '../../src/cli/access-token.js';
import { RunnerControlClient } from '../../src/channel/control-client.js';
import { startMockRunnerServer, type MockRunnerServer } from '../helpers/mock-runner-server.js';

const servers: MockRunnerServer[] = [];
const clients: RunnerControlClient[] = [];
const dirs: string[] = [];

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, ms));
}

afterEach(async () => {
  for (const client of clients.splice(0)) client.stop();
  for (const server of servers.splice(0)) await server.close();
  for (const dir of dirs.splice(0)) rmSync(dir, { recursive: true, force: true });
});

function writeConfig(config: Record<string, unknown>): string {
  const dir = mkdtempSync(path.join(tmpdir(), 'runner-host-'));
  dirs.push(dir);
  const file = path.join(dir, 'runner.config.json');
  writeFileSync(file, JSON.stringify(config), { mode: 0o600 });
  return file;
}

function baseConfig(extra: Record<string, unknown> = {}): Record<string, unknown> {
  return {
    serverUrl: 'wss://robotest.example.com/ws/runner',
    apiBaseUrl: 'https://robotest.example.com',
    mode: 'desktop-hosted',
    batchTokenIssuer: 'robotest',
    batchTokenPublicKeys: { k1: '-----BEGIN PUBLIC KEY-----\nx\n-----END PUBLIC KEY-----' },
    ...extra,
  };
}

describe('desktop-hosted 凭据受控注入', () => {
  it('stdin 只读取第一行作为 access token，剔除 CR 与首尾空白', async () => {
    const input = Readable.from(['  one-time-token  \r\n后续内容不应被读取\n']);
    const token = await readAccessTokenFromStdin(input, 1000);
    assert.equal(token, 'one-time-token');
  });

  it('空行、流结束、超时各自明确失败，不返回空凭据', async () => {
    await assert.rejects(readAccessTokenFromStdin(Readable.from(['\n']), 1000), /为空/);
    await assert.rejects(readAccessTokenFromStdin(Readable.from(['partial']), 1000), /关闭/);
    await assert.rejects(
      readAccessTokenFromStdin(new Readable({ read() {} }), 20),
      /超时/,
    );
  });

  it('desktop-hosted 配置不接受注册凭据且要求验签配置', () => {
    assert.throws(() => loadConfig(writeConfig(baseConfig({ sharedKey: 'x'.repeat(32) }))), /不接受字段: sharedKey/);
    assert.doesNotThrow(() => loadConfig(writeConfig(baseConfig())));
    assert.throws(
      () => loadConfig(writeConfig(baseConfig({ batchTokenPublicKeys: undefined }))),
      /batchTokenIssuer 与 batchTokenPublicKeys/,
    );
  });

  it('通道同时接受 ws/wss，截图上传要求显式 http(s) API 基础地址', () => {
    assert.equal(loadConfig(writeConfig(baseConfig({ serverUrl: 'ws://127.0.0.1:58081/ws/runner' }))).serverUrl,
      'ws://127.0.0.1:58081/ws/runner');
    assert.equal(loadConfig(writeConfig(baseConfig({ apiBaseUrl: 'http://127.0.0.1:58080' }))).apiBaseUrl,
      'http://127.0.0.1:58080');
    assert.throws(
      () => loadConfig(writeConfig(baseConfig({ apiBaseUrl: undefined }))),
      /desktop-hosted 模式必须配置 apiBaseUrl/,
    );
    assert.throws(
      () => loadConfig(writeConfig(baseConfig({ apiBaseUrl: 'ws://robotest.example.com' }))),
      /apiBaseUrl 必须是 http/,
    );
    assert.throws(
      () => loadConfig(writeConfig(baseConfig({ serverUrl: 'https://robotest.example.com/ws/runner' }))),
      /serverUrl 必须是 ws/,
    );
  });

  it('结构化状态只序列化白名单字段并脱敏摘要', () => {
    const online = formatHostStatus({
      event: 'online',
      runnerId: 'runner-1',
      at: '2026-11-30T12:00:00Z',
    });
    assert.ok(online.startsWith(HOST_STATUS_PREFIX));
    assert.deepEqual(JSON.parse(online.slice(HOST_STATUS_PREFIX.length)), {
      event: 'online',
      runnerId: 'runner-1',
      at: '2026-11-30T12:00:00Z',
    });

    const failed = formatHostStatus({
      event: 'failed',
      summary: '握手失败 accessToken=secret\u0000 Authorization: Bearer abc',
    });
    const parsed = JSON.parse(failed.slice(HOST_STATUS_PREFIX.length)) as Record<string, string>;
    assert.deepEqual(Object.keys(parsed), ['event', 'summary']);
    const summary = parsed['summary'] ?? '';
    assert.equal(summary.includes('secret'), false);
    assert.equal(summary.includes('abc'), false);
    assert.equal(summary.includes('***'), true);
  });

  it('access token 进入握手头，状态经回调按 registering→online→heartbeat 推进', async () => {
    const accessToken = 'business-access-token';
    const server = await startMockRunnerServer({
      expectedAuthorization: `Bearer ${accessToken}`,
      onRegister: (_frame, ws) => {
        server.send(ws, {
          type: 'register.ack',
          ts: new Date().toISOString(),
          payload: { runnerId: 'runner-desktop', owner: 'user-1', protocolVersion: 'v2' },
        });
      },
    });
    servers.push(server);

    const statuses: Array<Record<string, unknown>> = [];
    const client = new RunnerControlClient({
      url: server.url,
      mode: 'desktop-hosted',
      accessToken,
      heartbeatIntervalMs: 30,
      onStatus: (status) => statuses.push(status as unknown as Record<string, unknown>),
    });
    clients.push(client);
    void client.start();
    for (let i = 0; i < 50 && client.currentState !== 'ready'; i += 1) await sleep(20);
    await sleep(80);

    assert.equal(client.currentState, 'ready');
    assert.equal(statuses.some((item) => item['event'] === 'registering'), true);
    const online = statuses.find((item) => item['event'] === 'online');
    assert.equal(online?.['runnerId'], 'runner-desktop');
    assert.ok(typeof online?.['at'] === 'string');
    const heartbeats = statuses.filter((item) => item['event'] === 'heartbeat');
    assert.ok(heartbeats.length >= 1);
    assert.equal(statuses.some((item) => JSON.stringify(item).includes(accessToken)), false);
  });

  it('凭据被拒时发射失败态且不再重连', async () => {
    const server = await startMockRunnerServer({ expectedAuthorization: 'Bearer expected-some-other-token' });
    servers.push(server);
    const statuses: string[] = [];
    const client = new RunnerControlClient({
      url: server.url,
      mode: 'desktop-hosted',
      accessToken: 'wrong-token',
      initialBackoffMs: 10,
      maxBackoffMs: 10,
      onStatus: (status) => statuses.push(status.event),
      logger: { info: () => {}, warn: () => {}, error: () => {} },
    });
    clients.push(client);
    await client.start();

    assert.equal(client.currentState, 'stopped');
    assert.equal(statuses.includes('failed'), true);
    assert.equal(statuses.includes('accessToken'), false);
  });
});
