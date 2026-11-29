import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import { EXECUTION_ACTIONS, isExecutionAction, isPresetAction } from '../../src/protocol/action.js';
import type { ActionExecutePayload } from '../../src/protocol/frames.js';
import { isReasonCode, REASON_CODES } from '../../src/protocol/reason-code.js';
import { isRunnerFrame, isServerFrame, validateActionExecute, validateSessionStart } from '../../src/protocol/validate.js';
import { PROTOCOL_VERSION } from '../../src/protocol/version.js';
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

  it('11 个失败原因码为完整枚举', () => {
    assert.deepEqual([...REASON_CODES], [
      'not_visible',
      'covered',
      'no_response',
      'not_found',
      'timeout',
      'evaluate_error',
      'whitelist_violation',
      'allowlist_violation',
      'allow_evaluate_disabled',
      'readonly_violation',
      'budget_seq_mismatch',
    ]);
    assert.equal(isReasonCode('readonly_violation'), true);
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
      isRunnerFrame(runnerFrame('register', { mode: 'cli', protocolVersion: PROTOCOL_VERSION })),
      true,
    );
  });

  it('session.start 校验白名单与只读强制关闭 evaluate', () => {
    const valid = validateSessionStart(sessionStart());
    assert.equal(valid.ok, true);

    const readonly = validateSessionStart(sessionStart({ execParams: { readOnly: true, allowEvaluate: true } }));
    assert.equal(readonly.ok, true);
    if (readonly.ok) {
      assert.equal(readonly.value.execParams.allowEvaluate, false);
      assert.equal(readonly.value.leaseTtlSec, 120);
    }

    const badWhitelist = validateSessionStart(sessionStart({ originWhitelist: ['https://app.example.com/path'] }));
    assert.equal(badWhitelist.ok, false);
    const emptyToken = validateSessionStart(sessionStart({ batchToken: '' }));
    assert.equal(emptyToken.ok, false);
  });

  it('动作校验：越界导航与清单外原语拒收', () => {
    const whitelist = ['https://app.example.com'];
    const allowed = validateActionExecute(
      { sessionId: SESSION_ID, action: 'navigate', params: { url: 'https://app.example.com/orders' }, budgetSeq: 1 },
      whitelist,
    );
    assert.equal(allowed.ok, true);

    const offWhitelist = validateActionExecute(
      { sessionId: SESSION_ID, action: 'navigate', params: { url: 'https://evil.example.net/orders' }, budgetSeq: 2 },
      whitelist,
    );
    assert.equal(offWhitelist.ok, false);
    if (!offWhitelist.ok) assert.equal(offWhitelist.code, 'whitelist_violation');

    const bogus = { sessionId: SESSION_ID, action: 'exec', params: {}, budgetSeq: 3 } as unknown as ActionExecutePayload;
    const offList = validateActionExecute(bogus, whitelist);
    assert.equal(offList.ok, false);
    if (!offList.ok) assert.equal(offList.code, 'allowlist_violation');

    const longWait = validateActionExecute(
      { sessionId: SESSION_ID, action: 'wait', params: { seconds: 11 }, budgetSeq: 4 },
      whitelist,
    );
    assert.equal(longWait.ok, false);
  });
});
