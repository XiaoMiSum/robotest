import assert from 'node:assert/strict';
import test from 'node:test';
import { BRIDGE_KEY, CONFIG_METHOD, INVOKE_METHODS, SUBSCRIBE_METHOD } from '../src/shared/ipc-contract.mjs';
import { installNarrowBridge, isDesktopForm } from '../src/host/bootstrap.mjs';

function host() {
  return { invoke: () => ({}), subscribe: () => () => {} };
}

test('全局桥安装为不可枚举、不可重写的单例', () => {
  const target = {};
  assert.equal(isDesktopForm(target), false);

  const first = installNarrowBridge(target, host());
  const second = installNarrowBridge(target, host());
  assert.equal(first, second);
  assert.equal(isDesktopForm(target), true);

  const descriptor = Object.getOwnPropertyDescriptor(target, BRIDGE_KEY);
  assert.equal(descriptor.enumerable, false);
  assert.equal(descriptor.configurable, false);
  assert.equal(descriptor.writable, false);
  assert.deepEqual(Object.keys(first), [...Object.keys(INVOKE_METHODS), SUBSCRIBE_METHOD, CONFIG_METHOD]);
});

test('形态判别仅检查全局桥存在', () => {
  assert.equal(isDesktopForm(null), false);
  assert.equal(isDesktopForm(1), false);
  assert.equal(isDesktopForm({ [BRIDGE_KEY]: undefined }), true);
});

test('非法目标对象被拒绝', () => {
  assert.throws(() => installNarrowBridge(null, host()), TypeError);
  assert.throws(() => installNarrowBridge('window', host()), TypeError);
});
