import assert from 'node:assert/strict';
import test from 'node:test';
import {
  CONFIG_METHOD,
  DESKTOP_ERRORS,
  INVOKE_METHODS,
  IPC_CHANNELS,
} from '../src/shared/ipc-contract.mjs';
import { APP_ORIGIN } from '../src/shared/origins.mjs';
import { assertTrustedFrame, createIpcHandlers } from '../src/main/handlers.mjs';
import { renderPreloadBundle } from '../scripts/generate-preload.mjs';

const TRUSTED = Object.freeze([APP_ORIGIN]);

function fakeIpcMain() {
  const registered = new Map();
  return {
    registered,
    handle: (channel, listener) => registered.set(channel, listener),
  };
}

function trustedEvent() {
  return { senderFrame: { url: `${APP_ORIGIN}/`, parent: null } };
}

test('主进程只注册契约内的通道', () => {
  const ipcMain = fakeIpcMain();
  createIpcHandlers(ipcMain, () => {}, TRUSTED);
  assert.deepEqual([...ipcMain.registered.keys()], Object.values(INVOKE_METHODS).map((spec) => spec.channel));
});

test('状态查询返回离线快照，日志尾部返回空数组', async () => {
  const ipcMain = fakeIpcMain();
  const handlers = createIpcHandlers(ipcMain, () => {}, TRUSTED);
  const state = ipcMain.registered.get(IPC_CHANNELS.GET_STATE)(trustedEvent());

  assert.equal(state.status, 'offline');
  assert.equal(state.mode, 'desktop-hosted');
  assert.equal(handlers.getState(), state);
  assert.deepEqual(ipcMain.registered.get(IPC_CHANNELS.GET_LOG_TAIL)(trustedEvent(), { lines: 20 }), []);
});

test('缺少部署配置时启动以统一错误拒绝并进入失败态', async () => {
  const ipcMain = fakeIpcMain();
  const handlers = createIpcHandlers(ipcMain, () => {}, TRUSTED);
  await assert.rejects(
    ipcMain.registered.get(IPC_CHANNELS.START)(trustedEvent(), { accessToken: 'one-time' }),
    (error) => error.message === DESKTOP_ERRORS.HOST_FAILURE,
  );
  assert.equal(handlers.getState().status, 'failed');
});

test('停止重置状态并广播变更', async () => {
  const ipcMain = fakeIpcMain();
  const events = [];
  const handlers = createIpcHandlers(ipcMain, (state) => events.push(state), TRUSTED);

  await ipcMain.registered.get(IPC_CHANNELS.STOP)(trustedEvent());
  assert.equal(events.length, 1);
  assert.equal(events[0].status, 'offline');
  assert.deepEqual(handlers.getState(), events[0]);
});

test('iframe、外页与无帧来源均被拒绝', () => {
  const ipcMain = fakeIpcMain();
  createIpcHandlers(ipcMain, () => {}, TRUSTED);
  const denied = [
    null,
    {},
    { senderFrame: { url: `${APP_ORIGIN}/`, parent: {} } },
    { senderFrame: { url: 'https://evil.example.com/', parent: null } },
    { senderFrame: { url: 'app://robotest.evil.com/', parent: null } },
  ];
  for (const event of denied) {
    assert.throws(
      () => ipcMain.registered.get(IPC_CHANNELS.GET_STATE)(event),
      (error) => error.message === DESKTOP_ERRORS.FORBIDDEN_FRAME,
    );
  }
});

test('可信来源需显式提供且断言函数可直接复用', () => {
  assert.throws(() => createIpcHandlers(fakeIpcMain()), TypeError);
  assert.throws(() => createIpcHandlers(fakeIpcMain(), () => {}, []), TypeError);
  assert.doesNotThrow(() => assertTrustedFrame(trustedEvent(), TRUSTED));
});

test('生成的沙箱 preload 复用窄桥且不暴露执行能力', () => {
  const output = renderPreloadBundle({ dev: true, config: null });
  assert.match(output, /require\('electron'\)/);
  assert.match(output, /contextBridge\.exposeInMainWorld\(BRIDGE_KEY, createNarrowBridge\(host\)\)/);
  assert.match(output, /function createNarrowBridge/);
  assert.match(output, /function validatePayload/);
  assert.match(output, new RegExp(`const RUNTIME_CONFIG = null;`));
  assert.match(output, new RegExp(`${CONFIG_METHOD}:`));
  assert.equal(/^\s*(?:import|export)\s/m.test(output), false);
  assert.equal(/child_process|\bspawn\s*\(|\bexec\s*\(/.test(output), false);
});

test('生产 preload 内嵌冻结 HTTPS 配置', () => {
  const output = renderPreloadBundle({
    dev: false,
    config: Object.freeze({ serverOrigin: 'https://api.example.com', publicOrigin: 'https://example.com' }),
  });
  assert.match(output, /const RUNTIME_CONFIG = Object\.freeze\(\{"serverOrigin":"https:\/\/api\.example\.com"/);
  assert.equal(/const RUNTIME_CONFIG = null;/.test(output), false);
});
