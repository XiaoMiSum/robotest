import { CONFIG_METHOD, DESKTOP_ERRORS, INVOKE_METHODS, IPC_CHANNELS } from '../shared/ipc-contract.mjs';
import { matchesOrigin } from '../shared/origins.mjs';
import { createRunnerHost } from '../host/runner-host.mjs';

export function assertTrustedFrame(event, allowedOrigins) {
  const frame = event !== null && typeof event === 'object' ? event.senderFrame : null;
  if (frame === null || typeof frame !== 'object' || frame.parent !== null) {
    throw new Error(DESKTOP_ERRORS.FORBIDDEN_FRAME);
  }
  if (!matchesOrigin(frame.url, allowedOrigins)) {
    throw new Error(DESKTOP_ERRORS.FORBIDDEN_FRAME);
  }
}

export function createIpcHandlers(ipcMain, notifyStateChanged = () => {}, allowedOrigins = [], runnerHost = undefined) {
  if (ipcMain === null || typeof ipcMain !== 'object' || typeof ipcMain.handle !== 'function') {
    throw new TypeError('ipcMain 必须提供 handle');
  }
  if (!Array.isArray(allowedOrigins) || allowedOrigins.length === 0) {
    throw new TypeError('必须提供可信渲染来源白名单');
  }

  const host = runnerHost ?? createRunnerHost({ onChange: notifyStateChanged });
  const handlers = Object.freeze({
    [IPC_CHANNELS.GET_STATE]: () => host.getState(),
    [IPC_CHANNELS.START]: (payload) => host.start(payload.accessToken),
    [IPC_CHANNELS.STOP]: () => host.stop(),
    [IPC_CHANNELS.GET_LOG_TAIL]: (payload) => host.getLogTail(payload.lines),
  });

  for (const spec of Object.values(INVOKE_METHODS)) {
    ipcMain.handle(spec.channel, (event, ...args) => {
      assertTrustedFrame(event, allowedOrigins);
      return handlers[spec.channel](...args);
    });
  }

  return Object.freeze({
    getState: () => host.getState(),
    channels: Object.freeze(Object.keys(handlers)),
    configMethod: CONFIG_METHOD,
  });
}
