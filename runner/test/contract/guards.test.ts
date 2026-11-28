import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import { Redactor, redactObservation } from '../../src/cli/redaction.js';
import { guardEvaluate } from '../../src/guards/evaluate-guard.js';
import { isAllowedOrigin } from '../../src/guards/origin-whitelist.js';
import { buildObservation, type DomSnapshot } from '../../src/observe/observation.js';
import { makeObservation } from '../helpers/stub-executor.js';

describe('本地护栏（详设 4.1 / 4.3 / 4.4 / 4.7）', () => {
  it('origin 白名单拒绝伪装域名与非 http(s) 协议', () => {
    const whitelist = ['https://app.example.com'];
    assert.equal(isAllowedOrigin('https://app.example.com/orders?x=1', whitelist), true);
    assert.equal(isAllowedOrigin('https://app.example.com.evil.net/', whitelist), false);
    assert.equal(isAllowedOrigin('javascript:alert(1)', whitelist), false);
    assert.equal(isAllowedOrigin('data:text/html,hi', whitelist), false);
    assert.equal(isAllowedOrigin('not a url', whitelist), false);
  });

  it('evaluate 默认关闭，readOnly 优先于 allowEvaluate', () => {
    assert.deepEqual(guardEvaluate({ actionTimeout: 10_000, allowEvaluate: false, readOnly: false }), {
      allowed: false,
      code: 'allow_evaluate_disabled',
    });
    assert.deepEqual(guardEvaluate({ actionTimeout: 10_000, allowEvaluate: true, readOnly: false }), {
      allowed: true,
    });
    assert.deepEqual(guardEvaluate({ actionTimeout: 10_000, allowEvaluate: true, readOnly: true }), {
      allowed: false,
      code: 'allow_evaluate_disabled',
    });
  });

  it('统一脱敏覆盖凭据、Authorization 与观察字段', () => {
    const redactor = new Redactor();
    redactor.remember('s3cr3t-value');
    assert.equal(redactor.redact('Authorization: Bearer abcdefghijk').includes('Bearer ***'), true);
    assert.equal(redactor.redact('{"password":"hunter22"}'), '{"password":"***"}');
    assert.equal(redactor.redact('{"credentials":{"qa":"s3cr3t-value"}}').includes('s3cr3t-value'), false);
    assert.equal(redactor.redact('prefix s3cr3t-value suffix'), 'prefix *** suffix');
    assert.equal(redactor.redact('document.title'), 'document.title');

    const observation = makeObservation({
      semantic: { pageType: 'form', toasts: ['token s3cr3t-value'], dialogs: [] },
    });
    const clean = redactObservation(observation, redactor);
    assert.equal(JSON.stringify(clean).includes('s3cr3t-value'), false);
    assert.equal(redactor.leaks(JSON.stringify(observation)), true);
  });

  it('观察裁剪剔除密码值并做数量截断', () => {
    const snapshot: DomSnapshot = {
      frameId: 'main',
      url: 'https://app.example.com/login',
      title: '登录',
      pageType: 'form',
      toasts: [],
      dialogs: [],
      tabs: [{ handle: 't1', url: 'https://app.example.com/login', title: '登录', active: true }],
      elements: [
        { depth: 0, text: '登录', role: 'heading', interactable: false },
        { depth: 1, text: 'fixture-secret-value', role: 'textbox', name: '密码', inputType: 'password', interactable: true },
      ],
    };
    const observation = buildObservation(snapshot);
    assert.equal(observation.elements.length, 2);
    assert.equal(observation.elements[0]?.ref, 'e1');
    assert.equal(observation.elements[1]?.ref, 'e2');
    assert.equal(observation.elements[1]?.text, '密码');
    assert.equal(JSON.stringify(observation).includes('fixture-secret-value'), false);

    const many: DomSnapshot = {
      ...snapshot,
      elements: Array.from({ length: 1001 }, () => ({ depth: 0, text: 'x', role: 'text', interactable: false })),
    };
    const truncated = buildObservation(many);
    assert.equal(truncated.elements.length, 1000);
    assert.equal(truncated.truncated, true);
  });
});
