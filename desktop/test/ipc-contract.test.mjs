import assert from 'node:assert/strict';
import test from 'node:test';
import {
  DESKTOP_ERRORS,
  INVOKE_METHODS,
  IPC_CHANNELS,
  LOG_TAIL_LIMIT,
  ACCESS_TOKEN_LIMIT,
  SUBSCRIBE_METHOD,
  validatePayload,
} from '../src/shared/ipc-contract.mjs';

test('IPC 契约冻结且通道限于 runner 生命周期', () => {
  assert.equal(Object.isFrozen(INVOKE_METHODS), true);
  assert.equal(Object.isFrozen(IPC_CHANNELS), true);
  assert.deepEqual(Object.values(IPC_CHANNELS), [
    'runner:getState',
    'runner:start',
    'runner:stop',
    'runner:getLogTail',
    'runner:stateChanged',
  ]);
  assert.equal(SUBSCRIBE_METHOD, 'subscribeRunnerState');
  for (const channel of Object.values(IPC_CHANNELS)) {
    assert.equal(channel.startsWith('runner:'), true);
    assert.equal(/exec|spawn|shell|command|script|eval/i.test(channel), false);
  }
});

test('无参方法只接受 undefined', () => {
  assert.deepEqual(validatePayload('none', undefined), { ok: true, value: undefined });
  for (const payload of [null, {}, [], 0, '', { command: 'ls' }]) {
    assert.deepEqual(validatePayload('none', payload), {
      ok: false,
      error: DESKTOP_ERRORS.INVALID_PAYLOAD,
    });
  }
});

test('日志尾部载荷只接受单行数字上限', () => {
  assert.deepEqual(validatePayload('lines', { lines: LOG_TAIL_LIMIT.min }), {
    ok: true,
    value: { lines: 1 },
  });
  assert.deepEqual(validatePayload('lines', { lines: LOG_TAIL_LIMIT.max }), {
    ok: true,
    value: { lines: 200 },
  });

  for (const payload of [
    { lines: 0 },
    { lines: 201 },
    { lines: 1.5 },
    { lines: '10' },
    { lines: 10, command: 'sh' },
    { lines: 10, script: 'x' },
    [],
    null,
    undefined,
  ]) {
    assert.equal(validatePayload('lines', payload).ok, false);
  }

  const symbolKey = Symbol('extra');
  assert.equal(validatePayload('lines', { lines: 5, [symbolKey]: 1 }).ok, false);
  class Payload {
    constructor() {
      this.lines = 5;
    }
  }
  assert.equal(validatePayload('lines', new Payload()).ok, false);
});

test('启动载荷只接受单字段登录态业务 accessToken', () => {
  assert.equal(INVOKE_METHODS.startRunner.payload, 'accessToken');
  assert.deepEqual(validatePayload('accessToken', { accessToken: 'abc' }), {
    ok: true,
    value: { accessToken: 'abc' },
  });

  for (const payload of [
    undefined,
    null,
    {},
    [],
    'abc',
    { accessToken: '' },
    { accessToken: 1 },
    { accessToken: 'a\nb' },
    { accessToken: 'abc', command: 'sh' },
    { accessToken: 'x'.repeat(ACCESS_TOKEN_LIMIT.max + 1) },
  ]) {
    assert.equal(validatePayload('accessToken', payload).ok, false);
  }
});

test('未知载荷类型被拒绝', () => {
  assert.deepEqual(validatePayload('exec', { command: 'ls' }), {
    ok: false,
    error: DESKTOP_ERRORS.INVALID_PAYLOAD,
  });
  assert.deepEqual(validatePayload(undefined, undefined), {
    ok: false,
    error: DESKTOP_ERRORS.INVALID_PAYLOAD,
  });
});
