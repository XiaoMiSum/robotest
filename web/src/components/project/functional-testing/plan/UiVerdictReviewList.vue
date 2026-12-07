<script setup lang="ts">
import { reactive, ref, watch } from 'vue'
import { formatDateTime } from '@/utils/format'
import { verdictLabel } from '@/composables/project/functional-testing/plan/uiExecutionPresentation'
import type { UiVerdictReview } from '@/types'

const props = defineProps<{
  items: UiVerdictReview[]
  requiredCount: number
  reviewedCount: number
  loading: boolean
  error: string
  resolveScreenshot: (refValue: string) => Promise<string | null>
  submitReview: (
    recordId: string,
    result: 'consistent' | 'inconsistent',
    note: string,
  ) => Promise<boolean>
  reviewerName: (reviewerId: string | null) => string
}>()

const emit = defineEmits<{ retry: [] }>()

interface ReviewForm {
  result: 'consistent' | 'inconsistent'
  note: string
  noteError: boolean
  submitting: boolean
}

const forms = reactive<Record<string, ReviewForm>>({})

function createForm(): ReviewForm {
  return { result: 'consistent', note: '', noteError: false, submitting: false }
}

function formOf(recordId: string): ReviewForm {
  const existing = forms[recordId]
  if (existing) return existing
  const created = createForm()
  forms[recordId] = created
  return created
}

// 已复核行不再保留表单状态；列表刷新后按最新快照重建待复核行
watch(
  () => props.items,
  (items) => {
    for (const item of items) {
      if (item.reviewResult !== null) delete forms[item.recordId]
      else forms[item.recordId] = forms[item.recordId] ?? createForm()
    }
  },
  { immediate: true },
)

function onResultChange(recordId: string): void {
  formOf(recordId).noteError = false
}

async function handleSubmit(item: UiVerdictReview): Promise<void> {
  const form = formOf(item.recordId)
  const note = form.note.trim()
  if (form.result === 'inconsistent' && !note) {
    form.noteError = true
    return
  }
  form.noteError = false
  form.submitting = true
  const ok = await props.submitReview(item.recordId, form.result, note)
  form.submitting = false
  if (ok) delete forms[item.recordId]
}

function verdictTagType(result: string): 'success' | 'danger' | 'warning' | 'info' {
  if (result === 'pass') return 'success'
  if (result === 'fail') return 'danger'
  if (result === 'block') return 'warning'
  return 'info'
}

function verdictDotClass(result: string): string {
  return `verdict-item__dot--${['pass', 'fail', 'block', 'skipped', 'untested'].includes(result) ? result : 'block'}`
}

const screenshotUrls = ref<Record<string, string | null>>({})

watch(
  () => props.items,
  (items) => {
    for (const item of items) {
      const refValue = item.screenshotRef
      if (!refValue || refValue in screenshotUrls.value) continue
      screenshotUrls.value = { ...screenshotUrls.value, [refValue]: null }
      void props.resolveScreenshot(refValue).then((url) => {
        screenshotUrls.value = { ...screenshotUrls.value, [refValue]: url }
      })
    }
  },
  { immediate: true },
)

function shotUrl(refValue: string): string {
  return screenshotUrls.value[refValue] ?? ''
}

function shotState(refValue: string): 'pending' | 'failed' | 'ready' {
  if (!(refValue in screenshotUrls.value)) return 'pending'
  return screenshotUrls.value[refValue] === null ? 'failed' : 'ready'
}

function previewUrls(refValue: string): string[] {
  const url = shotUrl(refValue)
  return url ? [url] : []
}
</script>

<template>
  <div class="verdict-review">
    <div class="verdict-review__head">
      <span
        class="verdict-review__progress"
        :class="{ 'verdict-review__progress--done': requiredCount > 0 && reviewedCount >= requiredCount }"
      >已复核 {{ reviewedCount }} / 应复核 {{ requiredCount }}</span>
    </div>
    <p class="verdict-review__hint">
      批次终态后按 ≥10%（至少 1 条）抽样；复核结论仅用于判定可信度评测与提示词回归，不覆盖 AI 判定、执行记录与快照状态。
    </p>

    <el-alert
      v-if="error"
      type="error"
      :title="error"
      show-icon
      :closable="false"
      class="verdict-review__alert"
    >
      <template #default>
        <el-button type="danger" plain size="small" @click="emit('retry')">重试</el-button>
      </template>
    </el-alert>

    <div v-loading="loading" class="verdict-review__body">
      <el-empty
        v-if="!loading && !error && items.length === 0"
        description="本批次没有需要复核的判定"
        :image-size="60"
      />

      <article
        v-for="(item, index) in items"
        :key="item.recordId"
        class="verdict-item"
      >
        <header class="verdict-item__head">
          <span class="verdict-item__case">{{ index + 1 }}. {{ item.caseTitle || '用例' }}</span>
          <el-tag size="small" :type="verdictTagType(item.aiResult)" effect="light">
            <span class="verdict-item__dot" :class="verdictDotClass(item.aiResult)" />
            AI {{ verdictLabel(item.aiResult) }}
          </el-tag>
          <span class="verdict-item__state">{{ item.reviewResult !== null ? '已复核' : '待复核' }}</span>
        </header>

        <p class="verdict-item__note">AI 依据：{{ item.aiNote || '—' }}</p>

        <div class="verdict-item__evidence">
          <template v-if="item.screenshotRef">
            <template v-if="shotState(item.screenshotRef) === 'ready'">
              <el-image
                :src="shotUrl(item.screenshotRef)"
                :preview-src-list="previewUrls(item.screenshotRef)"
                fit="cover"
                class="verdict-item__shot"
                alt="判定截图"
              />
              <span class="verdict-item__evidence-note">判定截图</span>
            </template>
            <span v-else class="verdict-item__evidence-note">
              {{ item.screenshotRef }}（{{ shotState(item.screenshotRef) === 'failed' ? '换签失败，暂不展示' : '换签中' }}）
            </span>
          </template>
          <span v-else class="verdict-item__evidence-note">无判定截图</span>
        </div>

        <div v-if="item.reviewResult !== null" class="verdict-item__result">
          <div class="verdict-item__result-row">
            <el-tag
              size="small"
              :type="item.reviewResult === 'consistent' ? 'success' : 'danger'"
              effect="light"
            >{{ item.reviewResult === 'consistent' ? '一致' : '不一致' }}</el-tag>
            <span v-if="item.reviewedAt">{{ reviewerName(item.reviewerId) }} · {{ formatDateTime(item.reviewedAt) }}</span>
            <span class="verdict-item__locked">已提交，不可覆盖</span>
          </div>
          <p v-if="item.reviewNote" class="verdict-item__result-note">说明：{{ item.reviewNote }}</p>
        </div>

        <el-form v-else class="verdict-item__form" @submit.prevent>
          <el-form-item class="verdict-item__radios">
            <el-radio-group
              v-model="formOf(item.recordId).result"
              @change="onResultChange(item.recordId)"
            >
              <el-radio value="consistent">一致</el-radio>
              <el-radio value="inconsistent">不一致</el-radio>
            </el-radio-group>
          </el-form-item>
          <el-form-item
            class="verdict-item__note-field"
            :error="formOf(item.recordId).noteError ? '选择「不一致」时请填写复核说明' : ''"
          >
            <el-input
              v-model="formOf(item.recordId).note"
              type="textarea"
              :autosize="{ minRows: 2, maxRows: 4 }"
              maxlength="1000"
              placeholder="复核说明（可选，≤1000 字）；选择「不一致」时必填"
            />
          </el-form-item>
          <el-form-item class="verdict-item__submit">
            <el-button
              type="primary"
              size="small"
              :loading="formOf(item.recordId).submitting"
              @click="handleSubmit(item)"
            >提交复核</el-button>
          </el-form-item>
        </el-form>
      </article>
    </div>
  </div>
</template>

<style scoped lang="scss">
.verdict-review {
  padding: var(--space-md);
  background: var(--color-neutral-0);
  border: 1px solid var(--color-neutral-200);
  border-radius: var(--radius-md);
}

.verdict-review__head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-sm);
}

.verdict-review__progress {
  color: var(--color-neutral-500);
  font-size: var(--font-size-sm);
  font-variant-numeric: tabular-nums;
}

.verdict-review__progress--done {
  color: var(--color-success-500);
}

.verdict-review__hint {
  margin: var(--space-xs) 0 var(--space-sm);
  color: var(--color-neutral-500);
  font-size: var(--font-size-xs);
}

.verdict-review__alert {
  margin-bottom: var(--space-sm);
}

.verdict-item {
  padding: var(--space-sm) 0;
  border-top: 1px solid var(--color-neutral-200);
}

.verdict-item:first-child {
  padding-top: 0;
  border-top: 0;
}

.verdict-item__head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-sm);
}

.verdict-item__case {
  color: var(--color-neutral-900);
  font-size: var(--font-size-sm);
  font-weight: 600;
}

.verdict-item__state {
  color: var(--color-neutral-400);
  font-size: var(--font-size-xs);
}

.verdict-item__dot {
  display: inline-block;
  width: 6px;
  height: 6px;
  margin-right: 4px;
  border-radius: 50%;
  background: var(--color-neutral-400);
}

.verdict-item__dot--pass {
  background: var(--color-success-500);
}

.verdict-item__dot--fail {
  background: var(--color-danger-500);
}

.verdict-item__dot--block {
  background: var(--color-warning-500);
}

.verdict-item__note {
  margin: var(--space-xs) 0;
  color: var(--color-neutral-600);
  font-size: var(--font-size-xs);
  overflow-wrap: anywhere;
}

.verdict-item__evidence {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-sm);
}

.verdict-item__evidence-note {
  color: var(--color-neutral-500);
  font-size: var(--font-size-xs);
}

.verdict-item__shot {
  width: 64px;
  height: 44px;
  border: 1px solid var(--color-neutral-200);
  border-radius: var(--radius-sm);
}

.verdict-item__form {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  gap: var(--space-sm);
  margin-top: var(--space-sm);
}

.verdict-item__radios {
  flex-shrink: 0;
  margin-bottom: 0;
}

.verdict-item__note-field {
  flex: 1;
  min-width: 220px;
  margin-bottom: 0;
}

.verdict-item__submit {
  margin-bottom: 0;
}

.verdict-item__result {
  margin-top: var(--space-sm);
  padding: var(--space-xs) var(--space-sm);
  background: var(--color-neutral-50);
  border-radius: var(--radius-sm);
}

.verdict-item__result-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-sm);
  color: var(--color-neutral-500);
  font-size: var(--font-size-xs);
}

.verdict-item__result-note {
  margin: var(--space-xs) 0 0;
  color: var(--color-neutral-700);
  font-size: var(--font-size-xs);
  overflow-wrap: anywhere;
}

.verdict-item__locked {
  margin-left: auto;
  color: var(--color-neutral-400);
  font-size: var(--font-size-xs);
}
</style>
