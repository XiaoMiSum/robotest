import assert from 'node:assert/strict';
import test from 'node:test';
import { CONFIG_METHOD, DESKTOP_ERRORS, INVOKE_METHODS, IPC_CHANNELS } from '../src/shared/ipc-contract.mjs';
import { assertTrustedFrame, createIpcHandlers } from '../src/main/handlers.mjs';
import { RUNNER_STATES } from '../src/shared/ipc-contract.mjs';

function fakeIpcMain() {
  const handlers = new Map();
  return {
    handlers,
    handle(channel, fn) {
      handlers.set(channel, fn);
    },
  };
}

const TRUSTED = [{ senderFrame: { url: 'app://robotest/settings', parent: null } }];

function fakeHost() {
  const calls = [];
  let state = { status: RUNNER_STATES.OFFLINE, mode: 'desktop-hosted', runnerId: null };
  return {
    calls,
    getState: () => state,
    start: async (token) => {
      calls.push({ method: 'start', token });
      state = { ...state, status: RUNNER_STATES.REGISTERING };
      return state;
    },
    stop: async () => {
      calls.push({ method: 'stop' });
      state = { status: RUNNER_STATES.OFFLINE, mode: 'desktop-hosted', runnerId: null };
      return state;
    },
    getLogTail: (limit) => {
      calls.push({ method: 'getLogTail', limit });
      return [{ time: 't', level: 'INFO', message: '***' }];
    },
  };
}

test('可信帧判定只允许无父帧的白名单来源', () => {
  assert.doesNotThrow(() => assertTrustedFrame(TRUSTED[0], ['app://robotest']));
  for (const event of [
    null,
    {},
    { senderFrame: null },
    { senderFrame: { url: 'app://robotest/', parent: {} } },
    { senderFrame: { url: 'https://evil.example/', parent: null } },
  ]) {
    assert.throws(() => assertTrustedFrame(event, ['app://robotest']), new RegExp(DESKTOP_ERRORS.FORBIDDEN_FRAME));
  }
});

test('IPC 仅注册枚举通道，启动载荷只把 accessToken 交给托管模块', async () => {
  const ipcMain = fakeIpcMain();
  const host = fakeHost();
  const api = createIpcHandlers(ipcMain, () => {}, ['app://robotest'], host);

  assert.deepEqual([...ipcMain.handlers.keys()], Object.values(INVOKE_METHODS).map((spec) => spec.channel));
  assert.equal(api.configMethod, CONFIG_METHOD);
  assert.deepEqual(api.getState(), host.getState());

  const started = await ipcMain.handlers.get(IPC_CHANNELS.START)(TRUSTED[0], { accessToken: 'one-time' });
  assert.equal(started.status, RUNNER_STATES.REGISTERING);
  assert.deepEqual(host.calls[0], { method: 'start', token: 'one-time' });

  const stopped = await ipcMain.handlers.get(IPC_CHANNELS.STOP)(TRUSTED[0]);
  assert.equal(stopped.status, RUNNER_STATES.OFFLINE);

  const logs = await ipcMain.handlers.get(IPC_CHANNELS.GET_LOG_TAIL)(TRUSTED[0], { lines: 20 });
  assert.deepEqual(logs, [{ time: 't', level: 'INFO', message: '***' }]);
  assert.deepEqual(host.calls[2], { method: 'getLogTail', limit: 20 });

  assert.equal(Object.keys(INVOKE_METHODS).length, 4);
});

test('不可信来源在触及托管模块前被拒绝', async () => {
  const ipcMain = fakeIpcMain();
  const host = fakeHost();
  createIpcHandlers(ipcMain, () => {}, ['app://robotest'], host);

  const event = { senderFrame: { url: 'https://evil.example/', parent: null } };
  assert.throws(
    () => ipcMain.handlers.get(IPC_CHANNELS.START)(event, { accessToken: 'leak' }),
    /FORBIDDEN_FRAME/,
  );
  assert.equal(host.calls.length, 0);
});
