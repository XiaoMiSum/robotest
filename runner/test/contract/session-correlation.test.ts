import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import type { ExecutionAction, ActionParams } from '../../src/protocol/action.js';
import type { Observation } from '../../src/protocol/observation.js';
import { PROTOCOL_VERSION, PROTOCOL_VERSION_V2 } from '../../src/protocol/version.js';
import { SessionController } from '../../src/session/controller.js';
import type { ActionExecutor, ExecutionOutcome } from '../../src/session/executor.js';
import { RunnerControlClient } from '../../src/channel/control-client.js';
import { LoopbackChannel } from '../helpers/loopback-channel.js';
import { startMockRunnerServer, type MockRunnerServer } from '../helpers/mock-runner-server.js';
import {
  OTHER_REQUEST_ID,
  OTHER_SESSION_ID,
  REQUEST_ID,
  SESSION_ID,
  serverFrame,
  sessionStart,
} from '../helpers/frames.js';
import { makeObservation, StubExecutor } from '../helpers/stub-executor.js';

interface Deferred {
  readonly promise: Promise<void>;
  readonly resolve: () => void;
}

/** 只在本地回环契约里挂起回执，验证异步结束后的归属，不接触浏览器。 */
class DeferredExecutor implements ActionExecutor {
  readonly calls: string[] = [];
  private readonly pending: Deferred[] = [];

  release(index: number): void {
    this.pending[index]?.resolve();
  }

  async execute(action: ExecutionAction, _params: ActionParams): Promise<ExecutionOutcome> {
    this.calls.push(action);
    await this.defer();
    return { ok: true, observation: makeObservation(), stale: false };
  }

  async observe(): Promise<Observation> {
    this.calls.push('observe');
    await this.defer();
    return makeObservation();
  }

  private defer(): Promise<void> {
    let resolve: () => void = () => undefined;
    const promise = new Promise<void>((done) => { resolve = done; });
    this.pending.push({ promise, resolve });
    return promise;
  }
}

function makeController(executor: ActionExecutor) {
  const channel = new LoopbackChannel();
  const controller = new SessionController(channel, executor, {
    mode: 'cli',
    runnerId: 'runner-1',
  });
  return { channel, controller };
}

async function sleep(ms: number): Promise<void> {
  await new Promise((resolve) => setTimeout(resolve, ms));
}

describe('批次会话关联隔离（详设 3.2，本地回环）', () => {
  it('v2 仅导出常量；CLI 与会话控制器注册仍声明 v1，不宣称可派发', () => {
    assert.equal(PROTOCOL_VERSION, 'v1');
    assert.equal(PROTOCOL_VERSION_V2, 'v2');
    const { channel, controller } = makeController(new StubExecutor());
    controller.start();
    const register = channel.last();
    if (register?.type === 'register') assert.equal(register.payload.protocolVersion, 'v1');
    controller.stop();
  });

  it('缺 sessionId 的 session.start 不建会话，后续动作不执行', async () => {
    const executor = new StubExecutor();
    const { channel, controller } = makeController(executor);
    await controller.handle(serverFrame('session.start', sessionStart({ sessionId: '' })));
    assert.equal(channel.sent().length, 0);
    await controller.handle(
      serverFrame('action.execute', { sessionId: '', action: 'click', params: { ref: 'e1' }, budgetSeq: 1 }),
    );
    assert.equal(channel.sent().length, 0);
    assert.equal(executor.calls.length, 0);
  });

  it('批次帧 sessionId 不匹配时静默拒绝，不误结束当前会话', async () => {
    const executor = new StubExecutor();
    const { channel, controller } = makeController(executor);
    await controller.handle(serverFrame('session.start', sessionStart()));
    channel.clearSent();

    await controller.handle(serverFrame('credential.grant', {
      sessionId: OTHER_SESSION_ID, caseId: 'case-9', expiresAt: '2026-11-28T00:10:00.000Z',
      credentials: { alias: 'secret' },
    }));
    await controller.handle(serverFrame('initial_actions.execute', {
      sessionId: OTHER_SESSION_ID, steps: [{ action: 'click', params: { ref: 'e1' } }], presetSource: 'project',
    }));
    await controller.handle(serverFrame('action.execute', {
      sessionId: OTHER_SESSION_ID, action: 'click', params: { ref: 'e1' }, budgetSeq: 1,
    }));
    await controller.handle(serverFrame('observe', {
      sessionId: OTHER_SESSION_ID, requestId: REQUEST_ID, reason: 'verify',
    }));
    await controller.handle(serverFrame('session.end', { sessionId: OTHER_SESSION_ID, reason: 'done' }));

    assert.equal(channel.sent().length, 0);
    assert.equal(executor.calls.length, 0);
    await controller.handle(serverFrame('action.execute', {
      sessionId: SESSION_ID, action: 'click', params: { ref: 'e2' }, budgetSeq: 1,
    }));
    assert.ok(channel.sent().some((frame) => frame.type === 'action.result'));
  });

  it('回执原样带回 sessionId / requestId / budgetSeq，busy 心跳带归属', async () => {
    const executor = new StubExecutor();
    executor.observation = makeObservation({ semantic: { pageType: 'form', toasts: ['token leaked-secret'], dialogs: [] } });
    const { channel, controller } = makeController(executor);
    await controller.handle(serverFrame('session.start', sessionStart()));
    await controller.handle(serverFrame('credential.grant', {
      sessionId: SESSION_ID, caseId: 'case-1', expiresAt: '2026-11-28T00:10:00.000Z',
      credentials: { alias: 'leaked-secret' },
    }));
    channel.clearSent();

    await controller.handle(serverFrame('action.execute', {
      sessionId: SESSION_ID, action: 'click', params: { ref: 'e1' }, budgetSeq: 17,
    }));
    await controller.handle(serverFrame('observe', {
      sessionId: SESSION_ID, requestId: REQUEST_ID, reason: 'verify',
    }));
    controller.heartbeat();

    const actionResult = channel.sent().find((frame) => frame.type === 'action.result');
    if (actionResult?.type === 'action.result') {
      assert.equal(actionResult.payload.sessionId, SESSION_ID);
      assert.equal(actionResult.payload.budgetSeq, 17);
    } else {
      assert.fail('missing action.result');
    }
    const observeResult = channel.sent().find((frame) => frame.type === 'observe.result');
    if (observeResult?.type === 'observe.result') {
      assert.equal(observeResult.payload.sessionId, SESSION_ID);
      assert.equal(observeResult.payload.requestId, REQUEST_ID);
    } else {
      assert.fail('missing observe.result');
    }
    const hint = channel.sent().find((frame) => frame.type === 'trajectory.hint');
    if (hint?.type === 'trajectory.hint') assert.equal(hint.payload.sessionId, SESSION_ID);
    const busy = channel.sent().find((frame) => frame.type === 'heartbeat');
    if (busy?.type === 'heartbeat') assert.equal(busy.payload.sessionId, SESSION_ID);

    channel.clearSent();
    await controller.handle(serverFrame('session.end', { sessionId: SESSION_ID, reason: 'done' }));
    const closed = channel.last();
    if (closed?.type === 'session.closed') assert.equal(closed.payload.sessionId, SESSION_ID);
    channel.clearSent();
    controller.heartbeat();
    const idle = channel.last();
    if (idle?.type === 'heartbeat') assert.equal(idle.payload.sessionId, undefined);
  });

  it('同会话重复 budgetSeq / requestId / 预置动作不重复执行或回执', async () => {
    const executor = new StubExecutor();
    const { channel, controller } = makeController(executor);
    await controller.handle(serverFrame('session.start', sessionStart()));
    channel.clearSent();

    for (let i = 0; i < 2; i += 1) {
      await controller.handle(serverFrame('action.execute', {
        sessionId: SESSION_ID, action: 'click', params: { ref: 'e1' }, budgetSeq: 9,
      }));
      await controller.handle(serverFrame('observe', {
        sessionId: SESSION_ID, requestId: REQUEST_ID, reason: 'verify',
      }));
      await controller.handle(serverFrame('initial_actions.execute', {
        sessionId: SESSION_ID, steps: [{ action: 'click', params: { ref: 'e3' } }], presetSource: 'environment',
      }));
    }

    assert.equal(channel.sent().filter((frame) => frame.type === 'action.result').length, 1);
    assert.equal(channel.sent().filter((frame) => frame.type === 'observe.result').length, 1);
    assert.equal(channel.sent().filter((frame) => frame.type === 'initial_actions.result').length, 1);
    assert.equal(executor.calls.length, 2);
  });

  it('异步动作在会话结束后迟到，不挂到新会话', async () => {
    const executor = new DeferredExecutor();
    const { channel, controller } = makeController(executor);
    await controller.handle(serverFrame('session.start', sessionStart({ sessionId: SESSION_ID })));
    const pending = controller.handle(serverFrame('action.execute', {
      sessionId: SESSION_ID, action: 'click', params: { ref: 'e1' }, budgetSeq: 1,
    }));
    assert.equal(executor.calls.length, 1);

    await controller.handle(serverFrame('session.end', { sessionId: SESSION_ID, reason: 'cancelled' }));
    assert.equal(channel.last()?.type, 'session.closed');
    await controller.handle(serverFrame('session.start', sessionStart({ sessionId: OTHER_SESSION_ID })));
    channel.clearSent();

    executor.release(0);
    await pending;
    assert.equal(channel.sent().length, 0);

    const next = controller.handle(serverFrame('action.execute', {
      sessionId: OTHER_SESSION_ID, action: 'click', params: { ref: 'e2' }, budgetSeq: 1,
    }));
    executor.release(1);
    await next;
    const result = channel.sent().find((frame) => frame.type === 'action.result');
    if (result?.type === 'action.result') {
      assert.equal(result.payload.sessionId, OTHER_SESSION_ID);
      assert.equal(result.payload.budgetSeq, 1);
    } else {
      assert.fail('missing action.result for the new session');
    }
  });

  it('异步观察在会话结束后迟到，不产生回执', async () => {
    const executor = new DeferredExecutor();
    const { channel, controller } = makeController(executor);
    await controller.handle(serverFrame('session.start', sessionStart()));
    const pending = controller.handle(serverFrame('observe', {
      sessionId: SESSION_ID, requestId: REQUEST_ID, reason: 'stale',
    }));
    await controller.handle(serverFrame('session.end', { sessionId: SESSION_ID, reason: 'done' }));
    channel.clearSent();

    executor.release(0);
    await pending;
    assert.equal(channel.sent().length, 0);
  });

  it('控制面 CLI 仍只注册与心跳，不消费批次帧', async () => {
    const key = 'shared-secret-12345678901234567890';
    let server: MockRunnerServer | undefined;
    let client: RunnerControlClient | undefined;
    try {
      server = await startMockRunnerServer({
        expectedAuthorization: `Bearer ${key}`,
        onRegister: (_frame, ws) => {
          server?.send(ws, {
            type: 'register.ack', ts: new Date().toISOString(),
            payload: { runnerId: 'runner-cli', owner: null, protocolVersion: 'v1' },
          });
        },
      });
      client = new RunnerControlClient({
        url: server.url, mode: 'cli', sharedKey: key, allowInsecureLocal: true, heartbeatIntervalMs: 60_000,
      });
      void client.start();
      for (let i = 0; i < 50 && client.currentState !== 'ready'; i += 1) await sleep(20);
      assert.equal(client.currentState, 'ready');
      const register = server.received.find((frame) => frame['type'] === 'register');
      const payload = register?.['payload'] as Record<string, unknown> | undefined;
      assert.equal(payload?.['protocolVersion'], 'v1');

      const ws = server.connections[0];
      if (ws) server.send(ws, { type: 'session.start', ts: new Date().toISOString(), payload: sessionStart() });
      await sleep(60);
      const batchReplies = server.received.filter((frame) => [
        'session.ready', 'initial_actions.result', 'action.result', 'observe.result', 'session.closed',
      ].includes(String(frame['type'])));
      assert.deepEqual(batchReplies, []);
    } finally {
      client?.stop();
      await server?.close();
    }
  });
});
