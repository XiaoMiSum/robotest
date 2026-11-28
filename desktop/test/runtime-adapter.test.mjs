import assert from 'node:assert/strict';
import test from 'node:test';
import { DESKTOP_ERRORS, INVOKE_METHODS, IPC_CHANNELS } from '../src/shared/ipc-contract.mjs';
import { createIpcHandlers } from '../src/main/handlers.mjs';
import { renderPreloadBundle } from '../scripts/generate-preload.mjs';

function fakeIpcMain() {
  const registered = new Map();
  return {
    registered,
    handle: (channel, listener) => registered.set(channel, listener),
  };
}

test('主进程只注册契约内的通道', () => {
  const ipcMain = fakeIpcMain();
  createIpcHandlers(ipcMain);
  assert.deepEqual([...ipcMain.registered.keys()], Object.values(INVOKE_METHODS).map((spec) => spec.channel));
});

test('状态查询返回离线快照，日志尾部返回空数组', async () => {
  const ipcMain = fakeIpcMain();
  const handlers = createIpcHandlers(ipcMain);
  const state = await ipcMain.registered.get(IPC_CHANNELS.GET_STATE)();

  assert.equal(state.status, 'offline');
  assert.equal(state.mode, 'desktop-hosted');
  assert.equal(handlers.getState(), state);
  assert.deepEqual(await ipcMain.registered.get(IPC_CHANNELS.GET_LOG_TAIL)(), []);
});

test('启动在未接入托管前以统一错误拒绝', async () => {
  const ipcMain = fakeIpcMain();
  createIpcHandlers(ipcMain);
  let thrown = null;
  try {
    ipcMain.registered.get(IPC_CHANNELS.START)();
  } catch (error) {
    thrown = error;
  }
  assert.equal(thrown?.message, DESKTOP_ERRORS.HOST_FAILURE);
});

test('停止重置状态并广播变更', async () => {
  const ipcMain = fakeIpcMain();
  const events = [];
  const handlers = createIpcHandlers(ipcMain, (state) => events.push(state));

  await ipcMain.registered.get(IPC_CHANNELS.STOP)();
  assert.equal(events.length, 1);
  assert.equal(events[0].status, 'offline');
  assert.deepEqual(handlers.getState(), events[0]);
});

test('非法 ipcMain 被拒绝', () => {
  assert.throws(() => createIpcHandlers(null), TypeError);
  assert.throws(() => createIpcHandlers({}), TypeError);
});

test('生成的沙箱 preload 复用窄桥且无 ESM 残留', () => {
  const output = renderPreloadBundle();
  assert.match(output, /require\('electron'\)/);
  assert.match(output, /contextBridge\.exposeInMainWorld\(BRIDGE_KEY, createNarrowBridge\(host\)\)/);
  assert.match(output, /function createNarrowBridge/);
  assert.match(output, /function validatePayload/);
  assert.equal(/^\s*(?:import|export)\s/m.test(output), false);
  assert.equal(/child_process|\bspawn\s*\(|\bexec\s*\(/.test(output), false);
});
