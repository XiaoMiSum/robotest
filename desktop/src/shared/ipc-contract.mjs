export const BRIDGE_KEY = 'electronBridge';

export const RUNNER_STATES = Object.freeze({
  OFFLINE: 'offline',
  REGISTERING: 'registering',
  ONLINE: 'online',
  FAILED: 'failed',
});

export const IPC_CHANNELS = Object.freeze({
  GET_STATE: 'runner:getState',
  START: 'runner:start',
  STOP: 'runner:stop',
  GET_LOG_TAIL: 'runner:getLogTail',
  STATE_CHANGED: 'runner:stateChanged',
});

export const INVOKE_METHODS = Object.freeze({
  getRunnerState: Object.freeze({ channel: IPC_CHANNELS.GET_STATE, payload: 'none' }),
  startRunner: Object.freeze({ channel: IPC_CHANNELS.START, payload: 'none' }),
  stopRunner: Object.freeze({ channel: IPC_CHANNELS.STOP, payload: 'none' }),
  getRunnerLogTail: Object.freeze({ channel: IPC_CHANNELS.GET_LOG_TAIL, payload: 'lines' }),
});

export const SUBSCRIBE_METHOD = 'subscribeRunnerState';

export const CONFIG_METHOD = 'getRuntimeConfig';

export const LOG_TAIL_LIMIT = Object.freeze({ min: 1, max: 200 });

export const DESKTOP_ERRORS = Object.freeze({
  INVALID_PAYLOAD: 'DESKTOP_INVALID_PAYLOAD',
  HOST_FAILURE: 'DESKTOP_HOST_FAILURE',
  FORBIDDEN_FRAME: 'DESKTOP_FORBIDDEN_FRAME',
});

export function validatePayload(kind, payload) {
  if (kind === 'none') {
    return payload === undefined
      ? { ok: true, value: undefined }
      : { ok: false, error: DESKTOP_ERRORS.INVALID_PAYLOAD };
  }

  if (kind === 'lines') {
    if (
      payload === null ||
      typeof payload !== 'object' ||
      Array.isArray(payload) ||
      (Object.getPrototypeOf(payload) !== Object.prototype && Object.getPrototypeOf(payload) !== null)
    ) {
      return { ok: false, error: DESKTOP_ERRORS.INVALID_PAYLOAD };
    }

    const keys = Reflect.ownKeys(payload);
    if (keys.length !== 1 || keys[0] !== 'lines') {
      return { ok: false, error: DESKTOP_ERRORS.INVALID_PAYLOAD };
    }

    const lines = payload.lines;
    if (!Number.isInteger(lines) || lines < LOG_TAIL_LIMIT.min || lines > LOG_TAIL_LIMIT.max) {
      return { ok: false, error: DESKTOP_ERRORS.INVALID_PAYLOAD };
    }

    return { ok: true, value: { lines } };
  }

  return { ok: false, error: DESKTOP_ERRORS.INVALID_PAYLOAD };
}
