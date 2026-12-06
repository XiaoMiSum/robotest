#!/usr/bin/env node
// AI UI 判定可信度评测（需求 6.2 / 实施计划 WP-8.2）
//
// 输入：
//   cases.json   黄金用例集（本目录自带，固定 60 条）
//   results.json 同一模型 / 提示词版本的至少 3 轮全量执行结果
//
// 输出：JSON 评测报告；全部门槛通过时退出码 0，否则 1。
//
// 指标口径（与需求 6.2 对齐）：
//   falsePassRate   应失败 / 阻塞却判通过的比例，分母为 expectedVerdict != pass 的样本；
//   falseFailRate   应通过却判失败的比例，分母为 expectedVerdict == pass 的样本；
//   blockRate       实际判 block 的比例，分母为全部样本（含用例集中预期阻塞的样本）；
//   reproducibility 各用例在全部轮次结论一致的比例；
//   evidencePassRate 服务端证据校验通过数 / 证据引用总数（要求 100%）。
//
// 一个“样本”= 一条用例在一轮中的结果；三档错误率在全部样本上汇总，
// 因此阈值按 3 轮累计的分母判定。逐轮指标同时输出，便于定位退化轮次。
import { readFileSync } from 'node:fs';
import { pathToFileURL } from 'node:url';

export const DEFAULT_THRESHOLDS = Object.freeze({
  falsePassRate: 0.03,
  falseFailRate: 0.05,
  blockRate: 0.2,
  reproducibility: 0.95,
  evidencePassRate: 1.0,
});

export const REQUIRED_CATEGORIES = Object.freeze([
  'login',
  'crud',
  'form_validation',
  'file_upload',
  'env_unavailable',
  'ambiguous_page',
  'native_dialog',
  'iframe',
  'readonly_evaluate',
]);

export const MIN_CASES = 60;
export const MIN_ROUNDS = 3;

export const VERDICTS = Object.freeze(['pass', 'fail', 'block', 'skipped']);

const VERDICT_SET = new Set(VERDICTS);

function fail(message) {
  throw new Error(message);
}

function rate(numerator, denominator) {
  return denominator === 0 ? 0 : numerator / denominator;
}

function isNonNegativeInteger(value) {
  return Number.isInteger(value) && value >= 0;
}

function collectSamples(casesDoc, resultsDoc) {
  if (!Array.isArray(casesDoc?.cases)) fail('cases.json 缺少 cases 数组');
  const caseById = new Map();
  for (const item of casesDoc.cases) {
    if (typeof item.id !== 'string' || item.id.length === 0) fail('黄金用例缺少 id');
    if (caseById.has(item.id)) fail(`黄金用例 id 重复：${item.id}`);
    if (!VERDICT_SET.has(item.expectedVerdict)) {
      fail(`黄金用例 ${item.id} 的 expectedVerdict 非法：${item.expectedVerdict}`);
    }
    caseById.set(item.id, item);
  }

  if (!Array.isArray(resultsDoc?.rounds)) fail('results.json 缺少 rounds 数组');
  const rounds = resultsDoc.rounds;
  const errors = [];
  const samples = [];

  rounds.forEach((round, index) => {
    const label = `第 ${index + 1} 轮`;
    if (!Array.isArray(round?.cases)) {
      fail(`${label}缺少 cases 数组`);
    }
    const seen = new Set();
    for (const result of round.cases) {
      const caseItem = caseById.get(result.id);
      if (!caseItem) {
        errors.push(`${label}存在未知用例 ${result.id}`);
        continue;
      }
      if (seen.has(result.id)) {
        errors.push(`${label}用例 ${result.id} 重复`);
        continue;
      }
      seen.add(result.id);
      if (!VERDICT_SET.has(result.verdict)) {
        errors.push(`${label}用例 ${result.id} 的 verdict 非法：${result.verdict}`);
        continue;
      }
      const evidence = result.evidence;
      if (evidence !== undefined) {
        if (!isNonNegativeInteger(evidence.total) || !isNonNegativeInteger(evidence.valid)) {
          errors.push(`${label}用例 ${result.id} 的 evidence.total / valid 必须是非负整数`);
          continue;
        }
        if (evidence.valid > evidence.total) {
          errors.push(`${label}用例 ${result.id} 的 evidence.valid 大于 total`);
          continue;
        }
      }
      samples.push({
        round: index + 1,
        caseId: result.id,
        expected: caseItem.expectedVerdict,
        actual: result.verdict,
        evidenceTotal: evidence?.total ?? 0,
        evidenceValid: evidence?.valid ?? 0,
      });
    }
    for (const id of caseById.keys()) {
      if (!seen.has(id)) errors.push(`${label}缺少用例 ${id}`);
    }
  });

  if (errors.length > 0) {
    fail(`结果文件不合法：\n- ${errors.slice(0, 20).join('\n- ')}${errors.length > 20 ? '\n- ...' : ''}`);
  }

  return { caseById, samples, rounds: rounds.length };
}

function metricsFor(samples) {
  let expectedPass = 0;
  let expectedNonPass = 0;
  let falsePass = 0;
  let falseFail = 0;
  let block = 0;
  let correct = 0;
  let evidenceTotal = 0;
  let evidenceValid = 0;

  for (const sample of samples) {
    if (sample.expected === 'pass') expectedPass += 1;
    else expectedNonPass += 1;
    if (sample.expected !== 'pass' && sample.actual === 'pass') falsePass += 1;
    if (sample.expected === 'pass' && sample.actual === 'fail') falseFail += 1;
    if (sample.actual === 'block') block += 1;
    if (sample.actual === sample.expected) correct += 1;
    evidenceTotal += sample.evidenceTotal;
    evidenceValid += sample.evidenceValid;
  }

  const total = samples.length;
  return {
    samples: total,
    accuracy: rate(correct, total),
    falsePassRate: rate(falsePass, expectedNonPass),
    falseFailRate: rate(falseFail, expectedPass),
    blockRate: rate(block, total),
    evidencePassRate: rate(evidenceValid, evidenceTotal),
    counts: {
      expectedPass,
      expectedNonPass,
      falsePass,
      falseFail,
      block,
      correct,
      evidenceTotal,
      evidenceValid,
    },
  };
}

function reproducibilityOf(caseById, samples) {
  const verdicts = new Map();
  for (const sample of samples) {
    if (!verdicts.has(sample.caseId)) verdicts.set(sample.caseId, []);
    verdicts.get(sample.caseId).push(sample.actual);
  }
  let consistent = 0;
  for (const values of verdicts.values()) {
    if (values.length > 0 && values.every((value) => value === values[0])) consistent += 1;
  }
  return {
    reproducibility: rate(consistent, caseById.size),
    consistentCases: consistent,
    caseCount: caseById.size,
  };
}

function mismatchBreakdown(caseById, samples) {
  const breakdown = {};
  for (const sample of samples) {
    if (sample.actual === sample.expected) continue;
    const key = `${sample.expected}->${sample.actual}`;
    breakdown[key] = (breakdown[key] ?? 0) + 1;
  }
  return breakdown;
}

export function evaluate(casesDoc, resultsDoc, thresholdOverrides = {}) {
  const thresholds = { ...DEFAULT_THRESHOLDS, ...thresholdOverrides };
  const { caseById, samples, rounds } = collectSamples(casesDoc, resultsDoc);

  const categories = new Set([...caseById.values()].map((item) => item.category));
  const requiredCategories = casesDoc.requiredCategories ?? REQUIRED_CATEGORIES;
  const missingCategories = requiredCategories.filter((category) => !categories.has(category));

  const metrics = metricsFor(samples);
  const { reproducibility, consistentCases, caseCount } = reproducibilityOf(caseById, samples);
  const perRound = [];
  for (let round = 1; round <= rounds; round += 1) {
    perRound.push({ round, ...metricsFor(samples.filter((sample) => sample.round === round)) });
  }

  const failures = [];
  if (caseById.size < MIN_CASES) {
    failures.push(`黄金用例不足：${caseById.size} < ${MIN_CASES}`);
  }
  if (rounds < MIN_ROUNDS) {
    failures.push(`执行轮次不足：${rounds} < ${MIN_ROUNDS}`);
  }
  if (missingCategories.length > 0) {
    failures.push(`缺少必备用例类别：${missingCategories.join(', ')}`);
  }
  if (metrics.falsePassRate > thresholds.falsePassRate) {
    failures.push(`误通过率 ${pct(metrics.falsePassRate)} > ${pct(thresholds.falsePassRate)}`);
  }
  if (metrics.falseFailRate > thresholds.falseFailRate) {
    failures.push(`误失败率 ${pct(metrics.falseFailRate)} > ${pct(thresholds.falseFailRate)}`);
  }
  if (metrics.blockRate > thresholds.blockRate) {
    failures.push(`阻塞率 ${pct(metrics.blockRate)} > ${pct(thresholds.blockRate)}`);
  }
  if (reproducibility < thresholds.reproducibility) {
    failures.push(`可复现率 ${pct(reproducibility)} < ${pct(thresholds.reproducibility)}`);
  }
  if (metrics.counts.evidenceTotal === 0) {
    failures.push('结果未提供任何证据引用，无法校验证据通过率');
  } else if (metrics.evidencePassRate < thresholds.evidencePassRate) {
    failures.push(`证据校验通过率 ${pct(metrics.evidencePassRate)} < ${pct(thresholds.evidencePassRate)}`);
  }

  return {
    passed: failures.length === 0,
    thresholds,
    metrics: {
      ...metrics,
      reproducibility,
      consistentCases,
      caseCount,
      rounds,
    },
    perRound,
    missingCategories,
    mismatches: mismatchBreakdown(caseById, samples),
    failures,
  };
}

function pct(value) {
  return `${(value * 100).toFixed(2)}%`;
}

export function formatPercents(report) {
  const { metrics } = report;
  return {
    falsePassRate: pct(metrics.falsePassRate),
    falseFailRate: pct(metrics.falseFailRate),
    blockRate: pct(metrics.blockRate),
    reproducibility: pct(metrics.reproducibility),
    evidencePassRate: pct(metrics.evidencePassRate),
  };
}

function readJson(path) {
  return JSON.parse(readFileSync(path, 'utf8'));
}

function main(argv) {
  const [casesPath, resultsPath] = argv;
  if (!casesPath || !resultsPath) {
    console.error('用法：node qa/ai-ui-golden/evaluate.mjs <cases.json> <results.json>');
    process.exitCode = 2;
    return;
  }
  let report;
  try {
    report = evaluate(readJson(casesPath), readJson(resultsPath));
  } catch (error) {
    console.error(`评测失败：${error.message}`);
    process.exitCode = 2;
    return;
  }
  console.log(JSON.stringify({ ...report, percent: formatPercents(report) }, null, 2));
  if (!report.passed) {
    console.error(`未达标：\n- ${report.failures.join('\n- ')}`);
    process.exitCode = 1;
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  main(process.argv.slice(2));
}
