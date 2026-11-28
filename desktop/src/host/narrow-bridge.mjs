import { CONFIG_METHOD, DESKTOP_ERRORS, INVOKE_METHODS, IPC_CHANNELS, SUBSCRIBE_METHOD, validatePayload } from '../shared/ipc-contract.mjs';

const KNOWN_ERRORS = new Set(Object.values(DESKTOP_ERRORS));

function normalizedError(reason) {
  const message = reason !== null && typeof reason === 'object' ? reason.message : null;
  return KNOWN_ERRORS.has(message) ? message : DESKTOP_ERRORS.HOST_FAILURE;
}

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
      } catch (error) {
        return rejected(normalizedError(error));
      }

      return Promise.resolve(pending).then(
        (value) => ({ ok: true, value }),
        (error) => ({ ok: false, error: normalizedError(error) }),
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

  bridge[CONFIG_METHOD] = () => (typeof host.getRuntimeConfig === 'function' ? host.getRuntimeConfig() : null);

  return Object.freeze(bridge);
}
