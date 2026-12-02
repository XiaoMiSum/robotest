import assert from 'node:assert/strict';
import test from 'node:test';
import { RUNNER_STATES } from '../src/shared/ipc-contract.mjs';
import { initialRunnerState, reduceRunnerState, RUNNER_EVENTS } from '../src/host/runner-lifecycle.mjs';

test('初始状态为离线专属实例且字段固定', () => {
  const state = initialRunnerState();
  assert.deepEqual(state, {
    status: RUNNER_STATES.OFFLINE,
    mode: 'desktop-hosted',
    runnerId: null,
    lastHeartbeatAt: null,
    failureSummary: null,
  });
  assert.equal(Object.isFrozen(state), true);
});

test('启动、注册与心跳推进在线状态', () => {
  const registering = reduceRunnerState(initialRunnerState(), { type: RUNNER_EVENTS.START_REQUESTED });
  assert.equal(registering.status, RUNNER_STATES.REGISTERING);

  const online = reduceRunnerState(registering, {
    type: RUNNER_EVENTS.REGISTERED,
    runnerId: 'runner-7',
    lastHeartbeatAt: '2026-11-28T00:00:00Z',
    accessToken: 'must-not-leak',
  });
  assert.equal(online.status, RUNNER_STATES.ONLINE);
  assert.equal(online.runnerId, 'runner-7');
  assert.equal(online.lastHeartbeatAt, '2026-11-28T00:00:00Z');
  assert.equal(Object.keys(online).includes('accessToken'), false);

  const beat = reduceRunnerState(online, { type: RUNNER_EVENTS.HEARTBEAT, at: '2026-11-28T00:01:00Z' });
  assert.equal(beat.lastHeartbeatAt, '2026-11-28T00:01:00Z');
  assert.equal(beat.runnerId, 'runner-7');
});

test('停止、会话结束与失败回到受控状态', () => {
  const online = reduceRunnerState(initialRunnerState(), {
    type: RUNNER_EVENTS.REGISTERED,
    runnerId: 'runner-7',
  });

  assert.deepEqual(reduceRunnerState(online, { type: RUNNER_EVENTS.STOPPED }), initialRunnerState());
  assert.deepEqual(reduceRunnerState(online, { type: RUNNER_EVENTS.SESSION_ENDED }), initialRunnerState());

  const failed = reduceRunnerState(online, {
    type: RUNNER_EVENTS.FAILED,
    summary: '启动失败\n凭据=***\u0000',
  });
  assert.equal(failed.status, RUNNER_STATES.FAILED);
  assert.equal(failed.failureSummary, '启动失败凭据=***');
  assert.equal(failed.runnerId, null);
});

test('非在线状态忽略心跳，未知事件保留当前状态', () => {
  const failed = reduceRunnerState(initialRunnerState(), { type: RUNNER_EVENTS.FAILED, summary: 'x' });
  assert.deepEqual(reduceRunnerState(failed, { type: RUNNER_EVENTS.HEARTBEAT, at: 'now' }), failed);

  const online = reduceRunnerState(initialRunnerState(), { type: RUNNER_EVENTS.REGISTERED, runnerId: 'r' });
  assert.deepEqual(reduceRunnerState(online, { type: 'exec' }), online);
});

test('畸形输入回到初始状态', () => {
  assert.deepEqual(reduceRunnerState(null, { type: RUNNER_EVENTS.START_REQUESTED }), initialRunnerState());
  assert.deepEqual(reduceRunnerState(initialRunnerState(), null), initialRunnerState());
  assert.deepEqual(reduceRunnerState('state', { type: RUNNER_EVENTS.START_REQUESTED }), initialRunnerState());
});

test('文本字段截断且剔除控制字符', () => {
  const long = `x\u0007${'y'.repeat(300)}`;
  const state = reduceRunnerState(initialRunnerState(), {
    type: RUNNER_EVENTS.REGISTERED,
    runnerId: long,
    lastHeartbeatAt: 42,
  });
  assert.equal(state.runnerId.length, 120);
  assert.equal(state.runnerId.startsWith('xy'), true);
  assert.equal(state.lastHeartbeatAt, null);

  const failed = reduceRunnerState(initialRunnerState(), { type: RUNNER_EVENTS.FAILED, summary: long });
  assert.equal(failed.failureSummary.length, 200);
});
