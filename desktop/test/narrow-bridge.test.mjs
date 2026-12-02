import assert from 'node:assert/strict';
import test from 'node:test';
import {
  CONFIG_METHOD,
  DESKTOP_ERRORS,
  INVOKE_METHODS,
  IPC_CHANNELS,
  SUBSCRIBE_METHOD,
} from '../src/shared/ipc-contract.mjs';
import { createNarrowBridge } from '../src/host/narrow-bridge.mjs';

function fakeHost(result = { ok: true }) {
  const calls = [];
  const subscriptions = [];
  return {
    calls,
    subscriptions,
    invoke: (channel, payload) => {
      calls.push({ channel, payload });
      return result;
    },
    subscribe: (channel, listener) => {
      const entry = { channel, listener };
      subscriptions.push(entry);
      return () => {
        const index = subscriptions.indexOf(entry);
        if (index >= 0) subscriptions.splice(index, 1);
      };
    },
  };
}

test('桥只暴露枚举方法，不提供通用命令或脚本入口', async () => {
  const bridge = createNarrowBridge(fakeHost());
  assert.deepEqual(Object.keys(bridge), [...Object.keys(INVOKE_METHODS), SUBSCRIBE_METHOD, CONFIG_METHOD]);
  for (const forbidden of ['invoke', 'send', 'exec', 'execCommand', 'spawn', 'run', 'evaluate']) {
    assert.equal(forbidden in bridge, false);
  }
  assert.equal(Object.isFrozen(bridge), true);
  assert.throws(() => {
    bridge.exec = () => {};
  }, TypeError);
});

test('无参调用映射到固定通道', async () => {
  const host = fakeHost({ runnerId: 'runner-1' });
  const bridge = createNarrowBridge(host);

  assert.deepEqual(await bridge.getRunnerState(), { ok: true, value: { runnerId: 'runner-1' } });
  await bridge.startRunner({ accessToken: 'token-1' });
  await bridge.stopRunner();

  assert.deepEqual(host.calls, [
    { channel: IPC_CHANNELS.GET_STATE, payload: undefined },
    { channel: IPC_CHANNELS.START, payload: { accessToken: 'token-1' } },
    { channel: IPC_CHANNELS.STOP, payload: undefined },
  ]);
});

test('非法载荷在本地被拒绝，不触达 host', async () => {
  const host = fakeHost();
  const bridge = createNarrowBridge(host);

  assert.deepEqual(await bridge.startRunner({ command: 'sh' }), {
    ok: false,
    error: DESKTOP_ERRORS.INVALID_PAYLOAD,
  });
  assert.deepEqual(await bridge.getRunnerLogTail({ lines: 5, script: 'x' }), {
    ok: false,
    error: DESKTOP_ERRORS.INVALID_PAYLOAD,
  });
  assert.equal(host.calls.length, 0);
});

test('日志尾部载荷以规范化对象传递', async () => {
  const host = fakeHost(['line']);
  const bridge = createNarrowBridge(host);
  assert.deepEqual(await bridge.getRunnerLogTail({ lines: 20 }), { ok: true, value: ['line'] });
  assert.deepEqual(host.calls, [{ channel: IPC_CHANNELS.GET_LOG_TAIL, payload: { lines: 20 } }]);
});

test('host 异常不向渲染进程泄露内部信息', async () => {
  const throwingHost = {
    invoke: () => {
      throw new Error('accessToken=secret');
    },
    subscribe: () => () => {},
  };
  const rejectingHost = {
    invoke: () => Promise.reject(new Error('password=secret')),
    subscribe: () => () => {},
  };

  assert.deepEqual(await createNarrowBridge(throwingHost).getRunnerState(), {
    ok: false,
    error: DESKTOP_ERRORS.HOST_FAILURE,
  });
  assert.deepEqual(await createNarrowBridge(rejectingHost).stopRunner(), {
    ok: false,
    error: DESKTOP_ERRORS.HOST_FAILURE,
  });
});

test('状态订阅固定通道且可退订', () => {
  const host = fakeHost();
  const bridge = createNarrowBridge(host);
  const listener = () => {};
  const unsubscribe = bridge.subscribeRunnerState(listener);

  assert.equal(host.subscriptions.length, 1);
  assert.equal(host.subscriptions[0].channel, IPC_CHANNELS.STATE_CHANGED);
  unsubscribe();
  assert.equal(host.subscriptions.length, 0);
});

test('非法监听器或订阅失败返回空退订', () => {
  const host = fakeHost();
  host.subscribe = () => {
    throw new Error('bridge unavailable');
  };
  const bridge = createNarrowBridge(host);

  assert.equal(typeof bridge.subscribeRunnerState('exec'), 'function');
  assert.equal(host.subscriptions.length, 0);
  assert.equal(typeof bridge.subscribeRunnerState(() => {}), 'function');
});

test('host 适配器必须提供 invoke/subscribe', () => {
  assert.throws(() => createNarrowBridge(null), TypeError);
  assert.throws(() => createNarrowBridge({}), TypeError);
  assert.throws(() => createNarrowBridge({ invoke: () => {} }), TypeError);
  assert.throws(() => createNarrowBridge({ subscribe: () => {} }), TypeError);
});

test('配置读取同步返回 host 提供的冻结配置', () => {
  const config = Object.freeze({ serverOrigin: 'https://api.example.com', publicOrigin: 'https://example.com' });
  const host = fakeHost();
  host.getRuntimeConfig = () => config;
  assert.equal(createNarrowBridge(host).getRuntimeConfig(), config);
  assert.equal(createNarrowBridge(fakeHost()).getRuntimeConfig(), null);
});

test('已知安全错误码透传，未知错误统一脱敏', async () => {
  const host = fakeHost();
  host.invoke = () => {
    throw new Error(DESKTOP_ERRORS.FORBIDDEN_FRAME);
  };
  assert.deepEqual(await createNarrowBridge(host).getRunnerState(), {
    ok: false,
    error: DESKTOP_ERRORS.FORBIDDEN_FRAME,
  });

  host.invoke = () => Promise.reject(new Error('accessToken=secret'));
  assert.deepEqual(await createNarrowBridge(host).getRunnerState(), {
    ok: false,
    error: DESKTOP_ERRORS.HOST_FAILURE,
  });
});
