import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import { EXECUTION_ACTIONS, isExecutionAction, isPresetAction } from '../../src/protocol/action.js';
import type { ActionExecutePayload } from '../../src/protocol/frames.js';
import { isReasonCode, REASON_CODES } from '../../src/protocol/reason-code.js';
import { isRunnerFrame, isServerFrame, validateActionExecute, validateSessionStart } from '../../src/protocol/validate.js';
import { runnerFrame, SESSION_ID, serverFrame, sessionStart } from '../helpers/frames.js';

describe('协议帧与枚举（详设 3.2 / 4.1）', () => {
  it('15 个执行原语且不含 done', () => {
    assert.equal(EXECUTION_ACTIONS.length, 15);
    assert.equal((EXECUTION_ACTIONS as readonly string[]).includes('done'), false);
    assert.equal(isExecutionAction('click'), true);
    assert.equal(isExecutionAction('done'), false);
    assert.equal(isPresetAction('evaluate'), false);
    assert.equal(isPresetAction('click'), true);
  });

  it('9 个失败原因码为完整枚举', () => {
    assert.deepEqual([...REASON_CODES], [
      'not_visible',
      'covered',
      'no_response',
      'not_found',
      'timeout',
      'evaluate_error',
      'allowlist_violation',
      'allow_evaluate_disabled',
      'budget_seq_mismatch',
    ]);
    assert.equal(isReasonCode('allow_evaluate_disabled'), true);
    assert.equal(isReasonCode('unknown'), false);
  });

  it('服务端下行 error 帧可被识别，且与上行 error 方向区分', () => {
    const down = serverFrame('error', { code: 'WS_PROTOCOL_INVALID', message: 'bad frame' });
    assert.equal(isServerFrame(down), true);
    assert.equal(isServerFrame({ ...down, payload: { code: 1, message: 'x' } }), false);
  });

  it('帧结构校验拒绝畸形 ts 与未知类型', () => {
    const frame = serverFrame('session.start', sessionStart());
    assert.equal(isServerFrame(frame), true);
    assert.equal(isServerFrame({ ...frame, ts: '2026-11-28 00:00:00' }), false);
    assert.equal(isServerFrame({ ...frame, payload: [] }), false);
    assert.equal(isServerFrame({ type: 'unknown', payload: {}, ts: frame.ts }), false);
    assert.equal(
      isRunnerFrame(runnerFrame('heartbeat', { sessionId: SESSION_ID })),
      true,
    );
  });

  it('session.start 校验要求 v3 与有效上传凭据', () => {
    const valid = validateSessionStart(sessionStart());
    assert.equal(valid.ok, true);
    if (valid.ok) {
      assert.equal(valid.value.uploadCredential, 'upload-credential-fixture');
      assert.equal(valid.value.leaseTtlSec, 120);
    }
    assert.equal(validateSessionStart(sessionStart({ protocolVersion: 'v2' })).ok, false);
    assert.equal(validateSessionStart(sessionStart({ uploadCredential: '' })).ok, false);
  });

  it('session.start 校验只读强制关闭 evaluate', () => {
    const valid = validateSessionStart(sessionStart());
    assert.equal(valid.ok, true);

    const readonly = validateSessionStart(sessionStart({ execParams: { readOnly: true, allowEvaluate: true } }));
    assert.equal(readonly.ok, true);
    if (readonly.ok) {
      assert.equal(readonly.value.execParams.allowEvaluate, false);
      assert.equal(readonly.value.leaseTtlSec, 120);
    }
  });

  it('动作校验：仅接受 15 个原语，越界等待拒收', () => {
    const allowed = validateActionExecute(
      { sessionId: SESSION_ID, action: 'navigate', params: { url: 'https://app.example.com/orders' }, budgetSeq: 1 },
    );
    assert.equal(allowed.ok, true);

    const bogus = { sessionId: SESSION_ID, action: 'exec', params: {}, budgetSeq: 3 } as unknown as ActionExecutePayload;
    const offList = validateActionExecute(bogus);
    assert.equal(offList.ok, false);
    if (!offList.ok) assert.equal(offList.code, 'allowlist_violation');

    const longWait = validateActionExecute(
      { sessionId: SESSION_ID, action: 'wait', params: { seconds: 11 }, budgetSeq: 4 },
    );
    assert.equal(longWait.ok, false);
  });
});
