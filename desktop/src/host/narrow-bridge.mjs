import {
  DESKTOP_ERRORS,
  INVOKE_METHODS,
  IPC_CHANNELS,
  SUBSCRIBE_METHOD,
  validatePayload,
} from '../shared/ipc-contract.mjs';

function rejected(error) {
  return Promise.resolve({ ok: false, error });
}

export function createNarrowBridge(host) {
  if (host === null || typeof host !== 'object') {
    throw new TypeError('桌面壳 host 必须为对象');
  }
  if (typeof host.invoke !== 'function' || typeof host.subscribe !== 'function') {
    throw new TypeError('桌面壳 host 必须提供 invoke/subscribe');
  }

  const bridge = Object.create(null);

  for (const [name, spec] of Object.entries(INVOKE_METHODS)) {
    bridge[name] = (payload) => {
      const checked = validatePayload(spec.payload, payload);
      if (!checked.ok) return rejected(checked.error);

      let pending;
      try {
        pending = host.invoke(spec.channel, checked.value);
      } catch {
        return rejected(DESKTOP_ERRORS.HOST_FAILURE);
      }

      return Promise.resolve(pending).then(
        (value) => ({ ok: true, value }),
        () => ({ ok: false, error: DESKTOP_ERRORS.HOST_FAILURE }),
      );
    };
  }

  bridge[SUBSCRIBE_METHOD] = (listener) => {
    if (typeof listener !== 'function') return () => {};
    try {
      return host.subscribe(IPC_CHANNELS.STATE_CHANGED, listener);
    } catch {
      return () => {};
    }
  };

  return Object.freeze(bridge);
}
