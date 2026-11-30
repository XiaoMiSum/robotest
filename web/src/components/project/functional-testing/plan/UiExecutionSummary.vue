<script setup lang="ts">
import { computed } from 'vue'
import {
  abortReasonLabel,
  uiVerdictCounts,
} from '@/composables/project/functional-testing/plan/uiExecutionPresentation'

const props = defineProps<{
  resultMeta: Record<string, unknown> | null
  abortMeta?: Record<string, unknown> | null
}>()

// 终止批次只写 abortMeta；未终止批次才有 resultMeta（详设 09 §2.2）
const counts = computed(() => uiVerdictCounts(props.resultMeta ?? props.abortMeta))

const chips = computed(() => [
  { key: 'pass', label: '通过', value: counts.value.pass, tone: 'pass' },
  { key: 'fail', label: '失败', value: counts.value.fail, tone: 'fail' },
  { key: 'block', label: '阻塞', value: counts.value.block, tone: 'block' },
  { key: 'skipped', label: '跳过', value: counts.value.skipped, tone: 'skipped' },
  { key: 'untested', label: '待执行', value: counts.value.untested, tone: 'untested' },
])

const processNote = computed(() => {
  const meta = props.abortMeta
  if (!meta) return null
  const caseResults = Array.isArray(meta.caseResults) ? meta.caseResults.length : 0
  const budget = meta.budget
  const usage = budget && typeof budget === 'object'
    ? (budget as Record<string, unknown>)
    : {}
  const unknown = Array.isArray(meta.unknownCaseIds) ? meta.unknownCaseIds.length : 0
  return {
    reason: abortReasonLabel(meta.reason),
    caseResults,
    actions: typeof usage.actions === 'number' ? usage.actions : 0,
    tokens: typeof usage.tokens === 'number' ? usage.tokens : 0,
    cost: typeof usage.cost === 'number' ? usage.cost : 0,
    unknown,
  }
})
</script>

<template>
  <div class="ui-summary">
    <div class="ui-summary__chips">
      <span
        v-for="chip in chips"
        :key="chip.key"
        class="ui-summary__chip"
        :class="`ui-summary__chip--${chip.tone}`"
      >{{ chip.label }} {{ chip.value }}</span>
    </div>
    <div v-if="processNote" class="ui-summary__note">
      <span v-if="processNote.reason">中断原因：{{ processNote.reason }}</span>
      <span>已处理用例 {{ processNote.caseResults }} 项</span>
      <span>已执行动作 {{ processNote.actions }}</span>
      <span>token {{ processNote.tokens }} · 成本 {{ processNote.cost }}</span>
      <span v-if="processNote.unknown > 0">{{ processNote.unknown }} 个用例结果未知，请核实后重发</span>
    </div>
  </div>
</template>

<style scoped lang="scss">
.ui-summary {
  padding: var(--space-sm) var(--space-md);
  border: 1px solid var(--color-neutral-200);
  border-radius: var(--radius-md);
  background: var(--color-neutral-0);
}

.ui-summary__chips {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-sm);
}

.ui-summary__chip {
  padding: 2px var(--space-sm);
  border-radius: var(--radius-md);
  background: var(--color-neutral-100);
  color: var(--color-neutral-700);
  font-size: var(--font-size-sm);
}

.ui-summary__chip--pass {
  color: var(--color-success);
  background: var(--color-success-light, var(--color-neutral-100));
}

.ui-summary__chip--fail {
  color: var(--color-danger);
  background: var(--color-danger-light);
}

.ui-summary__chip--block {
  color: var(--color-blocked);
}

.ui-summary__chip--skipped {
  color: var(--color-node-case);
}

.ui-summary__note {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-md);
  margin-top: var(--space-sm);
  color: var(--color-neutral-500);
  font-size: var(--font-size-xs);
}
</style>
