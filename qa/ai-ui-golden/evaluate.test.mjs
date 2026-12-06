import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

import { evaluate } from './evaluate.mjs';

const casesDoc = JSON.parse(readFileSync(new URL('./cases.json', import.meta.url), 'utf8'));

function perfectResults(rounds = 3) {
  return {
    rounds: Array.from({ length: rounds }, (_, index) => ({
      round: index + 1,
      cases: casesDoc.cases.map((item) => ({
        id: item.id,
        verdict: item.expectedVerdict,
        evidence: { total: item.evidencePoints.length, valid: item.evidencePoints.length },
      })),
    })),
  };
}

function resultFor(results, roundIndex, caseId) {
  return results.rounds[roundIndex].cases.find((item) => item.id === caseId);
}

test('完美执行通过全部门槛，阻塞率按 11/60 计算', () => {
  const report = evaluate(casesDoc, perfectResults());
  assert.equal(report.passed, true, report.failures.join('; '));
  assert.equal(report.metrics.caseCount, 60);
  assert.equal(report.metrics.rounds, 3);
  assert.equal(report.metrics.counts.block, 33);
  assert.equal(report.metrics.blockRate, 33 / 180);
  assert.equal(report.metrics.reproducibility, 1);
  assert.equal(report.metrics.evidencePassRate, 1);
});

test('单个误通过仍在 3% 阈值内', () => {
  const results = perfectResults();
  // expectedNonPass total = (60-32)*3 = 84
  const failCase = casesDoc.cases.find((item) => item.expectedVerdict === 'fail');
  resultFor(results, 0, failCase.id).verdict = 'pass';
  const report = evaluate(casesDoc, results);
  assert.equal(report.passed, true, report.failures.join('; '));
  assert.equal(report.metrics.counts.falsePass, 1);
  assert.equal(report.metrics.falsePassRate, 1 / 84);
});

test('三个误通过超过 3% 阈值', () => {
  const results = perfectResults();
  const failCases = casesDoc.cases.filter((item) => item.expectedVerdict === 'fail').slice(0, 3);
  for (const item of failCases) resultFor(results, 0, item.id).verdict = 'pass';
  const report = evaluate(casesDoc, results);
  assert.equal(report.passed, false);
  assert.equal(report.metrics.falsePassRate, 3 / 84);
  assert.ok(report.failures.some((message) => message.includes('误通过率')));
});

test('四例跨轮结论不一致导致可复现率不达标', () => {
  const results = perfectResults();
  const passCases = casesDoc.cases.filter((item) => item.expectedVerdict === 'pass').slice(0, 4);
  for (const item of passCases) resultFor(results, 1, item.id).verdict = 'skipped';
  const report = evaluate(casesDoc, results);
  assert.equal(report.passed, false);
  assert.equal(report.metrics.reproducibility, 56 / 60);
  assert.ok(report.failures.some((message) => message.includes('可复现率')));
});

test('证据校验非 100% 即不达标', () => {
  const results = perfectResults();
  const target = results.rounds[0].cases[0];
  target.evidence.valid = target.evidence.total - 1;
  const report = evaluate(casesDoc, results);
  assert.equal(report.passed, false);
  assert.ok(report.metrics.evidencePassRate < 1);
  assert.ok(report.failures.some((message) => message.includes('证据校验通过率')));
});

test('四例恒判阻塞导致阻塞率超过 20%', () => {
  const results = perfectResults();
  const passCases = casesDoc.cases.filter((item) => item.expectedVerdict === 'pass').slice(0, 4);
  for (const item of passCases) {
    for (let round = 0; round < 3; round += 1) resultFor(results, round, item.id).verdict = 'block';
  }
  const report = evaluate(casesDoc, results);
  assert.equal(report.passed, false);
  assert.equal(report.metrics.blockRate, 45 / 180);
  assert.ok(report.failures.some((message) => message.includes('阻塞率')));
});

test('缺少必备用例类别不通过', () => {
  const doc = { ...casesDoc, requiredCategories: [...casesDoc.requiredCategories, 'nonexistent'] };
  const report = evaluate(doc, perfectResults());
  assert.equal(report.passed, false);
  assert.deepEqual(report.missingCategories, ['nonexistent']);
});

test('轮次缺少用例时拒绝评测', () => {
  const results = perfectResults();
  results.rounds[1].cases.pop();
  assert.throws(() => evaluate(casesDoc, results), /缺少用例/);
});

test('未知用例或非法结论时拒绝评测', () => {
  const unknown = perfectResults();
  unknown.rounds[0].cases[0].id = 'not-a-case';
  assert.throws(() => evaluate(casesDoc, unknown), /未知用例/);

  const invalid = perfectResults();
  invalid.rounds[0].cases[0].verdict = 'maybe';
  assert.throws(() => evaluate(casesDoc, invalid), /verdict 非法/);
});

test('轮次不足时给出明确门槛失败', () => {
  const report = evaluate(casesDoc, perfectResults(2));
  assert.equal(report.passed, false);
  assert.ok(report.failures.some((message) => message.includes('执行轮次不足')));
});
