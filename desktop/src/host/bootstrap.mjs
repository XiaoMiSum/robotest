import { BRIDGE_KEY } from '../shared/ipc-contract.mjs';
import { createNarrowBridge } from './narrow-bridge.mjs';

export function installNarrowBridge(target, host) {
  if (target === null || typeof target !== 'object') {
    throw new TypeError('全局对象必须为对象');
  }

  if (Object.prototype.hasOwnProperty.call(target, BRIDGE_KEY)) {
    return target[BRIDGE_KEY];
  }

  const bridge = createNarrowBridge(host);
  Object.defineProperty(target, BRIDGE_KEY, {
    value: bridge,
    enumerable: false,
    configurable: false,
    writable: false,
  });
  return bridge;
}

export function isDesktopForm(target) {
  return target !== null && typeof target === 'object' && Object.prototype.hasOwnProperty.call(target, BRIDGE_KEY);
}
