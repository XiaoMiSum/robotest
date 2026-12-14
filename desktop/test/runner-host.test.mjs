import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { DESKTOP_ERRORS, ACCESS_TOKEN_LIMIT, RUNNER_STATES } from '../src/shared/ipc-contract.mjs';
import {
  createLogBuffer,
  createRunnerHost,
  HOST_STATUS_PREFIX,
  parseRunnerStatusLine,
  redactLogText,
  resolveRunnerHostConfig,
  toLifecycleEvent,
  validateRunnerHostConfig,
} from '../src/host/runner-host.mjs';
import { RUNNER_EVENTS } from '../src/host/runner-lifecycle.mjs';

function fakeChild() {
  const child = new EventEmitter();
  child.stdout = new EventEmitter();
  child.stderr = new EventEmitter();
  child.stdin = {
    write(text, callback) {
      child.written = text;
      callback?.(null);
      return true;
    },
  };
  child.kills = [];
  child.kill = (signal) => {
    child.kills.push(signal);
    return true;
  };
  return child;
}

function setup({ config = {}, writeConfig } = {}) {
  const dir = mkdtempSync(path.join(tmpdir(), 'robotest-host-test-'));
  const validConfig = {
    serverUrl: 'wss://api.example.com/ws/runner',
    apiBaseUrl: 'https://api.example.com',
    batchTokenIssuer: 'robotest',
    batchTokenPublicKeys: { k1: 'pem' },
    runnerEntry: path.join(dir, 'runner', 'bin.js'),
    configDir: dir,
  };
  const calls = [];
  let child;
  const spawnProcess = (command, args, options) => {
    calls.push({ command, args, options });
    child = fakeChild();
    return child;
  };
  const defaultWriteConfig = (configDir, cfg) => {
    const file = path.join(configDir, 'runner.config.json');
    writeFileSync(file, JSON.stringify({
      serverUrl: cfg.serverUrl,
      apiBaseUrl: cfg.apiBaseUrl,
      mode: 'desktop-hosted',
      batchTokenIssuer: cfg.batchTokenIssuer,
      batchTokenPublicKeys: cfg.batchTokenPublicKeys,
      headless: true,
    }), { mode: 0o600 });
    return { dir: configDir, file };
  };
  const changes = [];
  const host = createRunnerHost({
    config: Object.keys(config).length > 0 ? config : validConfig,
    spawn: spawnProcess,
    writeConfig: writeConfig ?? defaultWriteConfig,
    onChange: (state) => changes.push(state),
  });
  return { host, dir, calls, changes, child: () => child, config: validConfig };
}

function cleanup(dir) {
  rmSync(dir, { recursive: true, force: true });
}

test('日志脱敏二次兜底，控制字符与超长文本被裁剪', () => {
  const masked = redactLogText('accessToken=secret\u0000 Authorization: Bearer abc "password":"pw"');
  assert.equal(masked.includes('secret'), false);
  assert.equal(masked.includes('abc'), false);
  assert.equal(masked.includes('pw'), false);
  assert.equal(masked.includes('\u0000'), false);
  assert.equal(masked.includes('***'), true);
  assert.equal(redactLogText(null), '');
  assert.ok(redactLogText('x'.repeat(1000)).length <= 500);
});

test('状态行仅接受白名单事件，映射为生命周期 reducer 事件', () => {
  const line = `${HOST_STATUS_PREFIX}{"event":"online","runnerId":"r-1","at":"now"}`;
  assert.deepEqual(parseRunnerStatusLine(line), { event: 'online', runnerId: 'r-1', at: 'now' });
  assert.equal(parseRunnerStatusLine('plain log'), null);
  assert.equal(parseRunnerStatusLine(`${HOST_STATUS_PREFIX}{bad`), null);
  assert.equal(parseRunnerStatusLine(`${HOST_STATUS_PREFIX}{"event":"exec"}`), null);

  assert.deepEqual(toLifecycleEvent({ event: 'registering' }), { type: RUNNER_EVENTS.START_REQUESTED });
  assert.deepEqual(toLifecycleEvent({ event: 'online', runnerId: 'r', at: 't' }), {
    type: RUNNER_EVENTS.REGISTERED,
    runnerId: 'r',
    lastHeartbeatAt: 't',
  });
  assert.deepEqual(toLifecycleEvent({ event: 'heartbeat', at: 't2' }), { type: RUNNER_EVENTS.HEARTBEAT, at: 't2' });
  assert.deepEqual(toLifecycleEvent({ event: 'failed', summary: 'x' }), { type: RUNNER_EVENTS.FAILED, summary: 'x' });
  assert.deepEqual(toLifecycleEvent({ event: 'offline' }), { type: RUNNER_EVENTS.STOPPED });
  assert.equal(toLifecycleEvent({ event: 'unknown' }), null);
});

test('日志尾部按容量滚动且只返回副本', () => {
  const buffer = createLogBuffer(3);
  for (let i = 0; i < 5; i += 1) buffer.push(`line ${i}`, i);
  assert.equal(buffer.tail(10).length, 3);
  assert.deepEqual(buffer.tail(2).map((line) => line.message), ['line 3', 'line 4']);
  const copy = buffer.tail(1);
  copy[0].message = 'mutated';
  assert.equal(buffer.tail(1)[0].message, 'line 4');
});

test('部署配置从 HTTP(S) origin 派生 ws/wss 与 API 基础地址，验签公钥仅接受合法对象', () => {
  const resolved = resolveRunnerHostConfig({
    runtimeConfig: { serverOrigin: 'https://api.example.com/' },
    env: {
      ROBOTEST_RUNNER_BATCH_ISSUER: 'robotest',
      ROBOTEST_RUNNER_BATCH_PUBLIC_KEYS: '{"k1":"pem"}',
    },
  });
  assert.equal(resolved.serverUrl, 'wss://api.example.com/ws/runner');
  assert.equal(resolved.apiBaseUrl, 'https://api.example.com/');
  assert.equal(resolved.batchTokenIssuer, 'robotest');
  assert.deepEqual(resolved.batchTokenPublicKeys, { k1: 'pem' });

  const local = resolveRunnerHostConfig({
    runtimeConfig: { serverOrigin: 'http://127.0.0.1:58080' },
    env: { ROBOTEST_RUNNER_API_BASE_URL: 'http://127.0.0.1:58080' },
  });
  assert.equal(local.serverUrl, 'ws://127.0.0.1:58080/ws/runner');
  assert.equal(local.apiBaseUrl, 'http://127.0.0.1:58080');

  const invalid = resolveRunnerHostConfig({
    env: { ROBOTEST_RUNNER_BATCH_PUBLIC_KEYS: '{"k1":123}' },
  });
  assert.equal(invalid.batchTokenPublicKeys, null);
  assert.equal(invalid.serverUrl, null);
  assert.equal(validateRunnerHostConfig(invalid), '缺少合法的 ws:// 或 wss:// 通道地址');

  assert.equal(
    validateRunnerHostConfig({ ...resolved, apiBaseUrl: null }),
    '缺少合法的 http:// 或 https:// API 基础地址',
  );
});

test('dev 模式缺省指向本机后端并内置联调批次公钥，生产仍要求显式配置', () => {
  const dev = resolveRunnerHostConfig({ dev: true, env: {}, runnerEntry: 'bin.js' });
  assert.equal(dev.serverUrl, 'ws://127.0.0.1:58080/ws/runner');
  assert.equal(dev.apiBaseUrl, 'http://127.0.0.1:58080');
  assert.equal(dev.batchTokenIssuer, 'robotest-dev');
  assert.deepEqual(Object.keys(dev.batchTokenPublicKeys), ['dev']);
  assert.equal(validateRunnerHostConfig(dev), null);

  const overridden = resolveRunnerHostConfig({
    dev: true,
    runnerEntry: 'bin.js',
    env: {
      ROBOTEST_RUNNER_WS_URL: 'ws://127.0.0.1:59000/ws/runner',
      ROBOTEST_RUNNER_API_BASE_URL: 'http://127.0.0.1:59000',
      ROBOTEST_RUNNER_BATCH_ISSUER: 'custom',
      ROBOTEST_RUNNER_BATCH_PUBLIC_KEYS: '{"k9":"pem"}',
    },
  });
  assert.equal(overridden.serverUrl, 'ws://127.0.0.1:59000/ws/runner');
  assert.equal(overridden.apiBaseUrl, 'http://127.0.0.1:59000');
  assert.equal(overridden.batchTokenIssuer, 'custom');
  assert.deepEqual(overridden.batchTokenPublicKeys, { k9: 'pem' });

  const production = resolveRunnerHostConfig({ env: {} });
  assert.equal(production.serverUrl, null);
  assert.equal(validateRunnerHostConfig(production), '缺少合法的 ws:// 或 wss:// 通道地址');
});

test('启动只经 stdin 注入 accessToken，命令行与配置文件均不含凭据', async () => {
  const { host, dir, calls, child, config } = setup();
  try {
    const state = await host.start('one-time-token');
    assert.equal(state.status, RUNNER_STATES.REGISTERING);

    assert.equal(calls.length, 1);
    assert.equal(calls[0].command, process.execPath);
    assert.deepEqual(calls[0].args, [config.runnerEntry, 'start', '--config', path.join(dir, 'runner.config.json')]);
    assert.deepEqual(calls[0].options.stdio, ['pipe', 'pipe', 'pipe']);
    assert.equal(calls[0].options.shell, undefined);
    assert.equal(calls[0].options.env.ELECTRON_RUN_AS_NODE, '1');
    assert.equal(child().written, 'one-time-token\n');

    const written = readFileSync(path.join(dir, 'runner.config.json'), 'utf8');
    assert.equal(written.includes('one-time-token'), false);
    assert.ok(written.includes('"mode":"desktop-hosted"'));
    assert.ok(written.includes('"apiBaseUrl":"https://api.example.com"'));

    const allCalls = JSON.stringify(calls);
    assert.equal(allCalls.includes('one-time-token'), false);
  } finally {
    cleanup(dir);
  }
});

test('状态行推进注册→在线→心跳→失败，其余输出进入脱敏日志尾部', async () => {
  const { host, dir, child, changes } = setup();
  try {
    await host.start('token');
    const processHandle = child();
    processHandle.stdout.emit('data', `${HOST_STATUS_PREFIX}{"event":"registering"}\n`);
    processHandle.stdout.emit('data', `${HOST_STATUS_PREFIX}{"event":"on`);
    processHandle.stdout.emit('data', `line","runnerId":"r-7","at":"2026-11-30T12:00:00Z"}\n`);
    assert.equal(host.getState().status, RUNNER_STATES.ONLINE);
    assert.equal(host.getState().runnerId, 'r-7');

    processHandle.stdout.emit('data', `${HOST_STATUS_PREFIX}{"event":"heartbeat","at":"2026-11-30T12:00:05Z"}\n`);
    assert.equal(host.getState().lastHeartbeatAt, '2026-11-30T12:00:05Z');

    processHandle.stderr.emit('data', 'accessToken=secret 拒绝注册\n');
    const logs = host.getLogTail(10);
    assert.equal(logs.length, 1);
    assert.equal(logs[0].message.includes('secret'), false);
    assert.equal(logs[0].message.includes('***'), true);

    processHandle.stdout.emit('data', `${HOST_STATUS_PREFIX}{"event":"failed","summary":"握手失败"}\n`);
    assert.equal(host.getState().status, RUNNER_STATES.FAILED);
    assert.equal(host.getState().failureSummary, '握手失败');
    assert.ok(changes.some((state) => state.status === RUNNER_STATES.ONLINE));
  } finally {
    cleanup(dir);
  }
});

test('停止发送 SIGTERM 并回到离线；重复启动在进程存活时幂等', async () => {
  const { host, dir, calls, child } = setup();
  try {
    await host.start('token');
    const first = child();
    await host.start('token-2');
    assert.equal(calls.length, 1);
    assert.equal(first.written, 'token\n');

    const stopping = host.stop();
    first.emit('exit', 0);
    const state = await stopping;
    assert.deepEqual(first.kills, ['SIGTERM']);
    assert.equal(state.status, RUNNER_STATES.OFFLINE);
    assert.equal(host.getState().runnerId, null);
  } finally {
    cleanup(dir);
  }
});

test('配置或凭据缺失时拒绝启动并进入失败态，不拉起子进程', async () => {
  const { host, dir, calls } = setup({ config: { serverUrl: null } });
  const other = setup();
  try {
    await assert.rejects(host.start('token'), new RegExp(DESKTOP_ERRORS.HOST_FAILURE));
    assert.equal(calls.length, 0);
    assert.equal(host.getState().status, RUNNER_STATES.FAILED);

    await assert.rejects(other.host.start(''), new RegExp(DESKTOP_ERRORS.HOST_FAILURE));
    assert.equal(other.calls.length, 0);
    assert.ok(ACCESS_TOKEN_LIMIT.max > 0);
  } finally {
    cleanup(dir);
    cleanup(other.dir);
  }
});
