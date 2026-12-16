import assert from 'node:assert/strict';
import { describe, it } from 'node:test';
import {
  ACTION_DELAY_MAX_MS,
  ACTION_DELAY_MIN_MS,
  actionDelayIn,
  randomActionDelay,
} from '../../src/browser/pacing.js';

describe('操作节奏（详设 4.2）', () => {
  it('区间边界由随机源决定，缺省落在 500–1000ms', () => {
    assert.equal(actionDelayIn(500, 1000, () => 0), 500);
    assert.equal(actionDelayIn(500, 1000, () => 1), 1000);
    assert.equal(actionDelayIn(500, 1000, () => 0.5), 750);

    const samples = Array.from({ length: 64 }, () => randomActionDelay());
    for (const sample of samples) {
      assert.ok(
        sample >= ACTION_DELAY_MIN_MS && sample <= ACTION_DELAY_MAX_MS,
        `节奏等待越界：${sample}`,
      );
    }
    // 固定值会让节奏可被目标系统预测，随机源必须真的参与取值。
    assert.ok(new Set(samples).size > 1);
  });
});
