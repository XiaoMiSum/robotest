<script setup lang="ts">
import { computed, ref } from 'vue'
import { useAiExecutionBatch } from '@/composables/project/functional-testing/plan/useAiExecutionBatch'
import { verdictLabel } from '@/composables/project/functional-testing/plan/uiExecutionPresentation'

const props = defineProps<{ planId: string }>()
const emit = defineEmits<{ relaunch: [] }>()

const {
  loading,
  task,
  hasBatch,
  running,
  completed,
  canceled,
  terminated,
  failed,
  counts,
  reasonText,
  progressText,
  percent,
  canAbort,
  canRelaunch,
  load: loadBatch,
  adoptTask: adoptBatch,
  abort,
} = useAiExecutionBatch({ planId: props.planId })

const dismissed = ref(false)
const visible = computed(() => hasBatch.value && !dismissed.value)

const batchClass = computed(() => ({
  'ai-batch--running': running.value,
  'ai-batch--completed': completed.value,
  'ai-batch--failed': failed.value,
}))

const title = computed(() => {
  if (running.value) return 'AI 执行中'
  if (completed.value) return 'AI 执行完成'
  if (canceled.value) return 'AI 执行已取消'
  if (terminated.value) return 'AI 执行已终止'
  if (failed.value) return 'AI 执行失败'
  return 'AI 执行'
})

const summary = computed(() => {
  if (running.value) return progressText.value
  if (completed.value) {
    return [
      '通过',
      counts.value.pass ?? 0,
      '失败',
      counts.value.fail ?? 0,
      '阻塞',
      counts.value.block ?? 0,
      '跳过',
      counts.value.skipped ?? 0,
    ].join(' ')
  }
  return reasonText.value || verdictLabel('untested')
})

function dismiss(): void {
  dismissed.value = true
}

/** 新批次接管或重发后恢复显示，避免旧批次关闭态遗留 */
async function adoptTask(taskId: string): Promise<void> {
  dismissed.value = false
  await adoptBatch(taskId)
}

async function reload(): Promise<void> {
  dismissed.value = false
  await loadBatch()
}

defineExpose({ adoptTask, reload })
</script>

<template>
  <div v-if="visible" class="ai-batch" :class="batchClass">
    <div class="ai-batch__head">
      <strong class="ai-batch__title">{{ title }}</strong>
      <span class="ai-batch__summary">{{ summary }}</span>
      <span v-if="loading" class="ai-batch__hint">加载中…</span>
    </div>
    <el-progress
      v-if="running"
      :percentage="percent"
      :stroke-width="6"
      class="ai-batch__progress"
    />
    <div class="ai-batch__actions">
      <router-link
        v-if="task"
        :to="{ path: `/workspace/projects/ai/tasks/${task.taskId}`, query: { planId: props.planId } }"
        class="ai-batch__link"
      >查看详情</router-link>
      <el-button v-if="canAbort" size="small" plain @click="abort">取消</el-button>
      <el-button v-if="canRelaunch" size="small" plain @click="emit('relaunch')">重新发起</el-button>
      <el-button v-if="!running" size="small" link @click="dismiss">关闭</el-button>
    </div>
  </div>
</template>

<style scoped lang="scss">
.ai-batch {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-sm);
  margin-bottom: var(--space-md);
  padding: var(--space-sm) var(--space-md);
  border: 1px solid var(--color-neutral-200);
  border-radius: var(--radius-md);
  background: var(--color-neutral-0);
}

.ai-batch--running {
  border-color: var(--color-warning-border);
  background: var(--color-warning-light);
}

.ai-batch--completed {
  border-color: var(--color-primary-300);
}

.ai-batch--failed {
  border-color: var(--color-danger-border);
  background: var(--color-danger-light);
}

.ai-batch__head {
  display: flex;
  flex: 1 1 360px;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-sm);
}

.ai-batch__title {
  font-size: var(--font-size-sm);
}

.ai-batch__summary,
.ai-batch__hint {
  color: var(--color-neutral-600);
  font-size: var(--font-size-sm);
}

.ai-batch__progress {
  flex: 0 0 180px;
}

.ai-batch__actions {
  display: flex;
  align-items: center;
  gap: var(--space-sm);
  margin-left: auto;
}

.ai-batch__link {
  color: var(--color-primary-500);
  font-size: var(--font-size-sm);
  text-decoration: none;
}
</style>
