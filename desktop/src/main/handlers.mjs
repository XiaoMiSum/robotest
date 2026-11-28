import { DESKTOP_ERRORS, INVOKE_METHODS, IPC_CHANNELS } from '../shared/ipc-contract.mjs';
import { initialRunnerState } from '../host/runner-lifecycle.mjs';

export function createIpcHandlers(ipcMain, notifyStateChanged = () => {}) {
  if (ipcMain === null || typeof ipcMain !== 'object' || typeof ipcMain.handle !== 'function') {
    throw new TypeError('ipcMain 必须提供 handle');
  }

  let state = initialRunnerState();
  const handlers = Object.freeze({
    [IPC_CHANNELS.GET_STATE]: () => state,
    [IPC_CHANNELS.START]: () => {
      throw new Error(DESKTOP_ERRORS.HOST_FAILURE);
    },
    [IPC_CHANNELS.STOP]: () => {
      state = initialRunnerState();
      notifyStateChanged(state);
      return state;
    },
    [IPC_CHANNELS.GET_LOG_TAIL]: () => [],
  });

  for (const spec of Object.values(INVOKE_METHODS)) {
    ipcMain.handle(spec.channel, handlers[spec.channel]);
  }

  return Object.freeze({
    getState: () => state,
    channels: Object.freeze(Object.keys(handlers)),
  });
}
