<script setup lang="ts">
import { computed } from 'vue'
import { useAiExecutionLaunch } from '@/composables/project/functional-testing/plan/useAiExecutionLaunch'
import type { UiExecCaseItem } from '@/types'

const props = defineProps<{ planId: string }>()
const emit = defineEmits<{
  launched: [taskId: string]
  'view-running': [taskId: string]
}>()

const {
  visible,
  loading,
  submitting,
  precheck,
  loadError,
  submitError,
  formDisabled,
  runnerHint,
  runnerBlocked,
  environmentHint,
  correctableFields,
  canSubmit,
  budgetLimit,
  modelId,
  scope,
  selectedCaseIds,
  environmentId,
  stepActionLimit,
  batchActionLimit,
  batchTokenLimit,
  batchCostLimit,
  models,
  environments,
  cases,
  open,
  retry,
  close,
  submit,
} = useAiExecutionLaunch({
  planId: props.planId,
  onLaunched: (taskId) => emit('launched', taskId),
  onViewRunning: (taskId) => emit('view-running', taskId),
})

/** precheck 仅回 documentId，按文档分组便于树形勾选 */
const caseGroups = computed(() => {
  const groups = new Map<string, UiExecCaseItem[]>()
  for (const item of cases.value) {
    const key = item.documentId || '其他用例'
    const list = groups.get(key) ?? []
    list.push(item)
    groups.set(key, list)
  }
  return [...groups.entries()].map(([documentId, items]) => ({ documentId, items }))
})

const params = computed(() => precheck.value?.params ?? null)

/** 批次上限提示随范围与勾选数刷新，展示当前范围的计算值与可填上界 */
const budgetHint = computed(() => {
  const limit = budgetLimit.value
  if (!limit) return ''
  const format = (value: number) => value.toLocaleString('en-US')
  return `动作 / token / 成本留空按当前用例数自动计算（${limit.caseCount} 条用例：动作 ≤${format(limit.action)}、token ≤${format(limit.token)}、成本 ≤${format(limit.cost)}）；只允许下调`
})

defineExpose({ open })
</script>

<template>
  <el-dialog
    v-model="visible"
    title="AI 执行"
    width="760px"
    :close-on-click-modal="false"
    :show-close="!submitting"
    class="ai-exec-dialog"
    @close="close"
  >
    <div v-loading="loading" class="ai-exec-dialog__body">
      <el-alert v-if="loadError" type="error" show-icon :closable="false" :title="loadError">
        <template #default>
          <el-button size="small" plain @click="retry">重试</el-button>
        </template>
      </el-alert>

      <template v-else-if="precheck">
        <el-alert
          v-if="submitError"
          type="error"
          show-icon
          :closable="false"
          :title="submitError"
        />

        <el-form label-width="112px" :disabled="formDisabled">
          <el-form-item label="模型">
            <el-select
              v-model="modelId"
              placeholder="请选择模型"
            >
              <el-option
                v-for="model in models"
                :key="model.id"
                :label="model.name"
                :value="model.id"
              />
            </el-select>
          </el-form-item>

          <el-form-item label="用例范围">
            <el-radio-group v-model="scope">
              <el-radio value="all">全部（{{ precheck.totalAssociated }} 项）</el-radio>
              <el-radio value="selected">自定义</el-radio>
            </el-radio-group>
          </el-form-item>

          <el-form-item v-if="scope === 'selected'" label="勾选用例">
            <div
              class="ai-exec-dialog__cases"
              :class="{ 'ai-exec-field--alert': correctableFields.has('cases') }"
            >
              <el-alert
                v-if="caseGroups.length === 0"
                type="info"
                :closable="false"
                title="当前计划没有关联用例"
              />
              <div v-for="group in caseGroups" :key="group.documentId" class="ai-exec-dialog__case-group">
                <div class="ai-exec-dialog__case-title">
                  文档 {{ group.documentId.slice(0, 8) }} · {{ group.items.length }} 项
                </div>
                <el-checkbox-group v-model="selectedCaseIds">
                  <el-checkbox v-for="item in group.items" :key="item.id" :value="item.id">
                    {{ item.title }}
                    <span v-if="item.actionOutcomeUnknown" class="ai-exec-dialog__unknown">
                      状态未知，请先核实
                    </span>
                  </el-checkbox>
                </el-checkbox-group>
              </div>
            </div>
          </el-form-item>

          <el-form-item label="计划快照">
            <span class="ai-exec-dialog__hint">r{{ precheck.snapshotRevision }} · 过期须重新确认范围</span>
          </el-form-item>

          <el-form-item label="执行环境">
            <el-select
              v-model="environmentId"
              placeholder="请选择执行环境"
              :class="{ 'ai-exec-field--alert': correctableFields.has('environment') }"
            >
              <el-option
                v-for="environment in environments"
                :key="environment.id"
                :label="environment.name"
                :value="environment.id"
              />
            </el-select>
            <span v-if="environmentHint" class="ai-exec-dialog__hint">
              {{ environmentHint }}
            </span>
          </el-form-item>

          <el-form-item label="步级动作上限">
            <el-input
              v-model="stepActionLimit"
              class="ai-exec-dialog__limit-input"
              inputmode="numeric"
              :placeholder="String(params?.stepActionLimit ?? 50)"
            />
            <span class="ai-exec-dialog__hint">
              1–{{ params?.stepActionLimitMax ?? 200 }}，留空取默认
            </span>
          </el-form-item>

          <el-form-item label="批次上限">
            <div class="ai-exec-dialog__limits">
              <div>
                <span>动作</span>
                <el-input
                  v-model="batchActionLimit"
                  class="ai-exec-dialog__limit-input"
                  inputmode="numeric"
                  :placeholder="String(budgetLimit?.action ?? '')"
                />
              </div>
              <div>
                <span>token</span>
                <el-input
                  v-model="batchTokenLimit"
                  class="ai-exec-dialog__limit-input"
                  inputmode="numeric"
                  :placeholder="String(budgetLimit?.token ?? '')"
                />
              </div>
              <div>
                <span>成本</span>
                <el-input
                  v-model="batchCostLimit"
                  class="ai-exec-dialog__limit-input"
                  inputmode="numeric"
                  :placeholder="String(budgetLimit?.cost ?? '')"
                />
              </div>
            </div>
            <span class="ai-exec-dialog__hint">{{ budgetHint }}</span>
          </el-form-item>

          <el-form-item v-if="runnerHint" label="执行端">
            <span
              class="ai-exec-dialog__hint"
              :class="{ 'ai-exec-dialog__hint--blocked': runnerBlocked }"
            >{{ runnerHint }}</span>
          </el-form-item>

          <el-form-item label="说明">
            <span class="ai-exec-dialog__hint">未同步的脑图修改不进本次执行</span>
          </el-form-item>
        </el-form>
      </template>
    </div>

    <template #footer>
      <el-button :disabled="submitting" @click="close">取消</el-button>
      <el-button type="primary" :loading="submitting" :disabled="!canSubmit" @click="submit">
        开始执行
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped lang="scss">
.ai-exec-dialog__body {
  min-height: 200px;
}

.ai-exec-dialog__cases {
  width: 100%;
  max-height: 220px;
  overflow-y: auto;
  padding: var(--space-sm);
  border: 1px solid var(--color-neutral-200);
  border-radius: var(--radius-md);
}

.ai-exec-dialog__case-group + .ai-exec-dialog__case-group {
  margin-top: var(--space-sm);
}

.ai-exec-dialog__case-title {
  margin-bottom: var(--space-xs);
  color: var(--color-neutral-500);
  font-size: var(--font-size-xs);
}

.ai-exec-dialog__unknown {
  margin-left: var(--space-xs);
  color: var(--color-warning-strong);
  font-size: var(--font-size-xs);
}

.ai-exec-dialog__hint {
  color: var(--color-neutral-500);
  font-size: var(--font-size-sm);
}

.ai-exec-dialog__hint--blocked {
  color: var(--color-danger);
}

.ai-exec-dialog__limit-input {
  width: 140px;
}

.ai-exec-dialog__limits {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-md);

  > div {
    display: flex;
    align-items: center;
    gap: var(--space-xs);
  }
}

// 仅描边提示聚焦控件，不重写 Element Plus 内部结构（UI-DS-09）
.ai-exec-field--alert {
  outline: 2px solid var(--color-primary-300);
  outline-offset: 2px;
}
</style>
