import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import type { RunnerMode } from '../../src/protocol/frames.js';
import { createTestController } from '../helpers/controller.js';
import { REQUEST_ID, SESSION_ID, serverFrame, sessionStart } from '../helpers/frames.js';
import { makeObservation } from '../helpers/stub-executor.js';

const SECRET = 'correct-horse-battery';

function create(mode: RunnerMode = 'cli') {
  return createTestController({ mode });
}

describe('会话帧契约（详设 3.1 / 3.2 / 4.5）', () => {
  it('注册首帧只声明模式与协议版本，不携带凭据', () => {
    const { channel, controller } = create();
    controller.start();
    const frame = channel.last();
    assert.equal(frame?.type, 'register');
    if (frame?.type === 'register') {
      assert.equal(frame.payload.mode, 'cli');
      assert.equal(frame.payload.protocolVersion, 'v1');
      assert.equal(JSON.stringify(frame).includes('sharedKey'), false);
    }
    controller.stop();
  });

  it('session.start 校验通过后尽快回 session.ready，摘要不含密码', async () => {
    const { channel, controller } = create();
    await controller.handle(serverFrame('session.start', sessionStart()));
    const frame = channel.last();
    assert.equal(frame?.type, 'session.ready');
    assert.equal(JSON.stringify(frame).includes(SECRET), false);
  });

  it('evaluate 默认关闭，回传 budgetSeq 原样带回', async () => {
    const { channel, controller } = create();
    await controller.handle(serverFrame('session.start', sessionStart()));
    channel.clearSent();
    await controller.handle(
      serverFrame('action.execute', {
        sessionId: SESSION_ID, action: 'evaluate', params: { source: 'document.title' }, budgetSeq: 5,
      }),
    );
    const frame = channel.last();
    assert.equal(frame?.type, 'action.result');
    if (frame?.type === 'action.result') {
      assert.equal(frame.payload.ok, false);
      assert.equal(frame.payload.budgetSeq, 5);
      assert.equal(frame.payload.reasonCode, 'allow_evaluate_disabled');
    }
  });

  it('readOnly=true 时 allowEvaluate=true 仍被强制关闭', async () => {
    const { channel, controller } = create();
    await controller.handle(
      serverFrame('session.start', sessionStart({ execParams: { readOnly: true, allowEvaluate: true } })),
    );
    channel.clearSent();
    await controller.handle(
      serverFrame('action.execute', {
        sessionId: SESSION_ID, action: 'evaluate', params: { source: 'document.title' }, budgetSeq: 6,
      }),
    );
    const frame = channel.last();
    assert.equal(frame?.type, 'action.result');
    if (frame?.type === 'action.result') assert.equal(frame.payload.reasonCode, 'allow_evaluate_disabled');
  });

  it('越界导航拒收并阻断后续动作', async () => {
    const { channel, controller } = create();
    await controller.handle(serverFrame('session.start', sessionStart()));
    channel.clearSent();
    await controller.handle(
      serverFrame('action.execute', {
        sessionId: SESSION_ID, action: 'navigate', params: { url: 'https://evil.example.net/' }, budgetSeq: 1,
      }),
    );
    const frame = channel.last();
    assert.equal(frame?.type, 'action.result');
    if (frame?.type === 'action.result') assert.equal(frame.payload.reasonCode, 'whitelist_violation');
    channel.clearSent();
    await controller.handle(
      serverFrame('action.execute', {
        sessionId: SESSION_ID, action: 'click', params: { ref: 'e1' }, budgetSeq: 2,
      }),
    );
    assert.equal(channel.sent().length, 0);
  });

  it('预置动作通道含 evaluate 即以 allowlist_violation 拒收', async () => {
    const { channel, controller } = create();
    await controller.handle(serverFrame('session.start', sessionStart()));
    channel.clearSent();
    await controller.handle(
      serverFrame('initial_actions.execute', {
        sessionId: SESSION_ID,
        steps: [{ action: 'evaluate', params: { source: 'window.location' } }],
        presetSource: 'project',
      }),
    );
    const frame = channel.last();
    assert.equal(frame?.type, 'initial_actions.result');
    if (frame?.type === 'initial_actions.result') {
      assert.equal(frame.payload.ok, false);
      assert.equal(frame.payload.failedStep, 0);
      assert.equal(frame.payload.reasonCode, 'allowlist_violation');
      assert.deepEqual(frame.payload.stepResults, []);
    }
  });

  it('预置动作只回最终帧，保留首个失败前的逐步结果及原始选项值', async () => {
    const { channel, executor, controller } = create();
    await controller.handle(serverFrame('session.start', sessionStart()));
    executor.outcomes.set('select', { ok: false, reasonCode: 'not_found' });
    executor.observation = makeObservation({ title: 'x'.repeat(300) });
    channel.clearSent();
    const request = serverFrame('initial_actions.execute', {
      sessionId: SESSION_ID,
      presetSource: 'project',
      steps: [
        { action: 'wait', params: { seconds: 1 } },
        { action: 'select', params: { value: ' cn-east ' } },
        { action: 'click', params: { refHint: { text: '提交' } } },
      ],
    });
    await controller.handle(request);
    await controller.handle(request);
    assert.equal(channel.sent().length, 1);
    assert.deepEqual(executor.calls.map(({ action }) => action), ['wait', 'select']);
    assert.equal(executor.calls[1]?.params.value, ' cn-east ');
    const frame = channel.last();
    assert.equal(frame?.type, 'initial_actions.result');
    if (frame?.type === 'initial_actions.result') {
      const observationSummary = { frameId: 'main', title: 'x'.repeat(256), truncated: false };
      assert.deepEqual(frame.payload.stepResults, [
        { stepIndex: 0, ok: true, observationSummary },
        { stepIndex: 1, ok: false, reasonCode: 'not_found', observationSummary },
      ]);
      assert.equal(frame.payload.failedStep, 1);
      assert.equal(frame.payload.reasonCode, 'not_found');
    }
  });

  it('历史 select 缺值时整组拒收，不执行前序步骤', async () => {
    const { channel, executor, controller } = create();
    await controller.handle(serverFrame('session.start', sessionStart()));
    await controller.handle(serverFrame('initial_actions.execute', {
      sessionId: SESSION_ID,
      presetSource: 'environment',
      steps: [{ action: 'wait', params: { seconds: 1 } }, { action: 'select', params: { value: ' ' } }],
    }));
    assert.equal(executor.calls.length, 0);
    const frame = channel.last();
    assert.equal(frame?.type, 'initial_actions.result');
    if (frame?.type === 'initial_actions.result') {
      assert.deepEqual(frame.payload.stepResults, []);
      assert.equal(frame.payload.failedStep, 1);
    }
  });

  it('预置凭据仅替换标记步骤，且组结束后普通动作不能使用该凭据', async () => {
    const { channel, executor, controller } = create();
    await controller.handle(serverFrame('session.start', sessionStart()));
    executor.observation = makeObservation({ title: SECRET });
    channel.clearSent();
    await controller.handle(serverFrame('initial_actions.execute', {
      sessionId: SESSION_ID, presetSource: 'project',
      credentialGrant: { expiresAt: '2026-11-28T00:01:00.000Z', credentials: { qa: SECRET } },
      steps: [
        { action: 'fill', params: { value: '{{qa}}' } },
        { action: 'fill', credentialAlias: 'qa', params: { value: '{{qa}}' } },
      ],
    }));
    assert.deepEqual(executor.calls.map(({ params }) => params.value), ['{{qa}}', SECRET]);
    assert.equal(channel.last()?.type, 'initial_actions.result');
    assert.equal(JSON.stringify(channel.sent()).includes(SECRET), false);
    await controller.handle(serverFrame('action.execute', {
      sessionId: SESSION_ID, budgetSeq: 1, action: 'fill', params: { value: '{{qa}}' },
    }));
    assert.equal(executor.calls.at(-1)?.params.value, '{{qa}}');
  });

  it('预置授权包含未引用别名时整组拒收', async () => {
    const { channel, executor, controller } = create();
    await controller.handle(serverFrame('session.start', sessionStart()));
    await controller.handle(serverFrame('initial_actions.execute', {
      sessionId: SESSION_ID, presetSource: 'project',
      credentialGrant: { expiresAt: '2026-11-28T00:01:00.000Z', credentials: { qa: SECRET, other: 'fixture' } },
      steps: [{ action: 'fill', credentialAlias: 'qa', params: { value: '{{qa}}' } }],
    }));
    assert.equal(executor.calls.length, 0);
    const frame = channel.last();
    assert.equal(frame?.type, 'initial_actions.result');
    if (frame?.type === 'initial_actions.result') assert.deepEqual(frame.payload.stepResults, []);
  });

  it('预置动作通道越界导航被 Runner 防御性拒收', async () => {
    const { channel, executor, controller } = create();
    await controller.handle(serverFrame('session.start', sessionStart()));
    channel.clearSent();
    await controller.handle(
      serverFrame('initial_actions.execute', {
        sessionId: SESSION_ID,
        steps: [{ action: 'navigate', params: { url: 'https://evil.example.net/' } }],
        presetSource: 'project',
      }),
    );
    const frame = channel.last();
    assert.equal(frame?.type, 'initial_actions.result');
    if (frame?.type === 'initial_actions.result') {
      assert.equal(frame.payload.ok, false);
      assert.equal(frame.payload.failedStep, 0);
      assert.equal(frame.payload.reasonCode, 'whitelist_violation');
    }
    assert.equal(executor.calls.length, 0);
  });

  it('fill 占位符仅内存替换，明文不进回传帧', async () => {
    const { channel, executor, controller } = create();
    await controller.handle(serverFrame('session.start', sessionStart()));
    await controller.handle(
      serverFrame('credential.grant', {
        sessionId: SESSION_ID,
        caseId: 'case-1',
        expiresAt: '2026-11-28T00:10:00.000Z',
        credentials: { qaLogin: SECRET },
      }),
    );
    channel.clearSent();
    await controller.handle(
      serverFrame('action.execute', {
        sessionId: SESSION_ID, action: 'fill', params: { ref: 'e12', value: '{{qaLogin}}' }, budgetSeq: 3,
      }),
    );
    assert.equal(executor.calls.at(-1)?.params.value, SECRET);
    assert.equal(executor.calls.at(-1)?.action, 'fill');
    assert.equal(JSON.stringify(channel.sent()).includes(SECRET), false);
  });

  it('用例切换与过期立即清零旧凭据映射', async () => {
    const { executor, controller } = create();
    await controller.handle(serverFrame('session.start', sessionStart()));
    await controller.handle(
      serverFrame('credential.grant', {
        sessionId: SESSION_ID,
        caseId: 'case-1',
        expiresAt: '2026-11-28T00:10:00.000Z',
        credentials: { qaLogin: SECRET },
      }),
    );
    await controller.handle(
      serverFrame('credential.grant', {
        sessionId: SESSION_ID,
        caseId: 'case-2',
        expiresAt: '2026-11-28T00:10:00.000Z',
        credentials: { opsLogin: 'another-secret-1' },
      }),
    );
    await controller.handle(
      serverFrame('action.execute', {
        sessionId: SESSION_ID, action: 'fill', params: { value: '{{qaLogin}}' }, budgetSeq: 1,
      }),
    );
    assert.equal(executor.calls.at(-1)?.params.value, '{{qaLogin}}');

    await controller.handle(
      serverFrame('credential.grant', {
        sessionId: SESSION_ID,
        caseId: 'case-3',
        expiresAt: '2026-11-27T00:00:00.000Z',
        credentials: { qaLogin: SECRET },
      }),
    );
    await controller.handle(
      serverFrame('action.execute', {
        sessionId: SESSION_ID, action: 'fill', params: { value: '{{qaLogin}}' }, budgetSeq: 2,
      }),
    );
    assert.equal(executor.calls.at(-1)?.params.value, '{{qaLogin}}');
  });

  it('观察含明文凭据时留痕 trajectory.hint 并回传脱敏结果', async () => {
    const { channel, executor, controller } = create();
    executor.observation = makeObservation({
      semantic: { pageType: 'form', toasts: [`token ${SECRET}`], dialogs: [] },
    });
    await controller.handle(serverFrame('session.start', sessionStart()));
    await controller.handle(
      serverFrame('credential.grant', {
        sessionId: SESSION_ID,
        caseId: 'case-1',
        expiresAt: '2026-11-28T00:10:00.000Z',
        credentials: { qaLogin: SECRET },
      }),
    );
    channel.clearSent();
    await controller.handle(serverFrame('observe', { sessionId: SESSION_ID, requestId: REQUEST_ID, reason: 'verify' }));
    assert.ok(channel.sent().some((frame) => frame.type === 'trajectory.hint'));
    const result = channel.sent().find((frame) => frame.type === 'observe.result');
    assert.equal(JSON.stringify(result).includes(SECRET), false);
  });

  it('session.end 清凭据、回 session.closed 并停止后续执行', async () => {
    const { channel, controller } = create();
    await controller.handle(serverFrame('session.start', sessionStart()));
    await controller.handle(
      serverFrame('credential.grant', {
        sessionId: SESSION_ID,
        caseId: 'case-1',
        expiresAt: '2026-11-28T00:10:00.000Z',
        credentials: { qaLogin: SECRET },
      }),
    );
    channel.clearSent();
    await controller.handle(serverFrame('session.end', { sessionId: SESSION_ID, reason: 'done' }));
    assert.equal(channel.last()?.type, 'session.closed');
    channel.clearSent();
    await controller.handle(
      serverFrame('action.execute', {
        sessionId: SESSION_ID, action: 'click', params: { ref: 'e1' }, budgetSeq: 1,
      }),
    );
    assert.equal(channel.sent().length, 0);
  });

  it('心跳携带实例标识与忙闲状态；错误帧消息脱敏', async () => {
    const { channel, controller } = create();
    await controller.handle(serverFrame('session.start', sessionStart()));
    controller.heartbeat({ caseIdx: 1, stepIdx: 2, actionSeq: 3 });
    const heartbeat = channel.last();
    assert.equal(heartbeat?.type, 'heartbeat');
    if (heartbeat?.type === 'heartbeat') {
      assert.equal(heartbeat.payload.runnerId, 'runner-1');
      assert.equal(heartbeat.payload.status, 'busy');
    }
    controller.sendError('BROWSER_CRASHED', 'Authorization: Bearer abcdefghijk');
    const error = channel.last();
    assert.equal(error?.type, 'error');
    if (error?.type === 'error') {
      assert.equal(error.payload.code, 'BROWSER_CRASHED');
      assert.equal(error.payload.message.includes('Bearer ***'), true);
    }
  });
});
