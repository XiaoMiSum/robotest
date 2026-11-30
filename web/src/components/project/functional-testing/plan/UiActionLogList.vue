<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { formatDateTime } from '@/utils/format'
import type { UiActionLog } from '@/types'
import {
  reasonCodeText,
  reasonCodeTooltip,
  verdictLabel,
} from '@/composables/project/functional-testing/plan/uiExecutionPresentation'

const props = defineProps<{
  logs: UiActionLog[]
  total: number
  loading: boolean
  loadingMore: boolean
  error: string
  hasMore: boolean
  truncated: boolean
  canRedecide: boolean
  resolveScreenshot: (refValue: string) => Promise<string | null>
}>()

const emit = defineEmits<{
  retry: []
  loadMore: []
  redecide: [log: UiActionLog]
}>()

interface TraceGroup {
  key: string
  caseLabel: string
  phaseLabel: string
  precondition: boolean
  failed: boolean
  logs: UiActionLog[]
}

const PHASE_LABEL: Record<string, string> = {
  precondition: '预置动作（直接执行）',
  action: '执行与取证',
  verify: '执行与取证',
}
const PHASE_RANK: Record<string, number> = { precondition: 0, action: 1, verify: 1 }

function isRecord(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
}

function phaseKey(log: UiActionLog): string {
  return log.kind === 'verdict' ? 'verdict' : log.phase ?? 'action'
}

function phaseLabel(log: UiActionLog): string {
  if (log.kind === 'verdict') return '判定'
  return PHASE_LABEL[phaseKey(log)] ?? log.phase ?? '阶段'
}

function rank(log: UiActionLog): number {
  return PHASE_RANK[phaseKey(log)] ?? 2
}

const groups = computed<TraceGroup[]>(() => {
  const buckets = new Map<string, TraceGroup>()
  for (const log of props.logs) {
    const key = `${log.caseSort ?? -1}|${phaseKey(log)}`
    let group = buckets.get(key)
    if (!group) {
      group = {
        key,
        caseLabel: log.caseSort === null ? '批次' : `用例 ${log.caseSort + 1}`,
        phaseLabel: phaseLabel(log),
        precondition: phaseKey(log) === 'precondition',
        failed: false,
        logs: [],
      }
      buckets.set(key, group)
    }
    if (log.kind === 'action_failed') group.failed = true
    group.logs.push(log)
  }
  return [...buckets.values()].sort((left, right) => {
    const rankLeft = rank(left.logs[0] as UiActionLog)
    const rankRight = rank(right.logs[0] as UiActionLog)
    if (rankLeft !== rankRight) return rankLeft - rankRight
    const sortLeft = left.logs[0]?.caseSort ?? -1
    const sortRight = right.logs[0]?.caseSort ?? -1
    return sortLeft - sortRight
  })
})

const openSeqs = ref<Set<number>>(new Set())

function isOpen(seq: number | null): boolean {
  return openSeqs.value.has(seq ?? 0)
}

function toggle(seq: number | null): void {
  const key = seq ?? 0
  const next = new Set(openSeqs.value)
  if (next.has(key)) next.delete(key)
  else next.add(key)
  openSeqs.value = next
}

function actionText(log: UiActionLog): string {
  return log.action ?? log.kind
}

function observationText(log: UiActionLog): string {
  const value: unknown = log.observation
  if (!isRecord(value)) return log.observationDigest ?? ''
  if (typeof value.summary === 'string' && value.summary) return value.summary
  if (typeof value.text === 'string' && value.text) return value.text
  return JSON.stringify(value)
}

function evaluateSource(log: UiActionLog): string {
  if (log.action !== 'evaluate' || !log.params) return ''
  for (const key of ['source', 'script', 'expression']) {
    const value = log.params[key]
    if (typeof value === 'string') return value
  }
  return ''
}

function verdictOf(log: UiActionLog): string {
  const value = log.params?.verdict
  return typeof value === 'string' ? value.toLowerCase() : 'block'
}

function verdictTagType(log: UiActionLog): 'success' | 'danger' | 'info' {
  const value = verdictOf(log)
  if (value === 'pass') return 'success'
  if (value === 'fail') return 'danger'
  return 'info'
}

function verdictReason(log: UiActionLog): string {
  const value = log.params?.reason
  return typeof value === 'string' && value ? value : '判定完成'
}

function expectedItems(log: UiActionLog): Array<Record<string, unknown>> {
  const value: unknown = log.observation?.expected ?? log.params?.expected
  return Array.isArray(value) ? value.filter(isRecord) : []
}

function expectedVerdict(item: Record<string, unknown>): string {
  const value = item.verdict ?? item.result
  return typeof value === 'string' ? value.toLowerCase() : 'block'
}

function expectedText(item: Record<string, unknown>): string {
  const value = item.expectation ?? item.text
  return typeof value === 'string' ? value : '—'
}

function expectedEvidence(item: Record<string, unknown>): string {
  const value = item.evidence
  return typeof value === 'string' ? value : '—'
}

function expectedRef(item: Record<string, unknown>): string {
  const evidence = item.evidence
  if (isRecord(evidence) && typeof evidence.screenshotRef === 'string') return evidence.screenshotRef
  return ''
}

const screenshotUrls = ref<Record<string, string | null>>({})

function refsOf(log: UiActionLog): string[] {
  const refs: string[] = []
  if (log.screenshotRef) refs.push(log.screenshotRef)
  for (const item of expectedItems(log)) {
    const refValue = expectedRef(item)
    if (refValue) refs.push(refValue)
  }
  return refs
}

watch(
  () => props.logs,
  (logs) => {
    for (const log of logs) {
      for (const refValue of refsOf(log)) {
        if (refValue in screenshotUrls.value) continue
        screenshotUrls.value = { ...screenshotUrls.value, [refValue]: null }
        void props.resolveScreenshot(refValue).then((url) => {
          screenshotUrls.value = { ...screenshotUrls.value, [refValue]: url }
        })
      }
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
  <div class="ui-trace">
    <div class="trace-events__head">
      <span class="trace-events__section-title">静态时间线 · GET /api/ai/tasks/{taskId}/action-logs（100/页，seq 升序）</span>
      <span class="trace-events__count">共 {{ total }} 条（seq 升序）</span>
    </div>

    <el-alert
      v-if="truncated"
      type="warning"
      title="观察内容超限已截断"
      show-icon
      :closable="false"
      class="ui-trace__alert"
    />

    <el-alert
      v-if="error"
      type="error"
      :title="error"
      show-icon
      :closable="false"
      class="ui-trace__alert"
    >
      <template #default>
        <el-button type="danger" plain size="small" @click="emit('retry')">重试</el-button>
      </template>
    </el-alert>

    <div v-loading="loading" class="ui-trace__body">
      <el-empty
        v-if="!loading && !error && groups.length === 0"
        description="尚未产生轨迹"
        :image-size="60"
      />

      <section
        v-for="group in groups"
        :key="group.key"
        class="ui-trace__group"
        :class="{ 'ui-trace__group--failed': group.failed }"
      >
        <header class="ui-trace__group-head">
          <span class="ui-trace__case">{{ group.caseLabel }}</span>
          <el-tag size="small" :type="group.precondition ? 'danger' : 'info'" effect="plain">
            {{ group.phaseLabel }}
          </el-tag>
          <span v-if="group.failed" class="ui-trace__group-note">
            预置失败即整批终止，不生成用例判定
          </span>
        </header>

        <ul class="ui-trace__list">
          <li
            v-for="log in group.logs"
            :key="log.id"
            class="ui-trace__item"
            :class="{
              'ui-trace__item--failed': log.kind === 'action_failed',
              'ui-trace__item--verdict': log.kind === 'verdict',
            }"
          >
            <div class="ui-trace__row">
              <span class="ui-trace__seq">#{{ log.seq ?? '-' }}</span>

              <template v-if="log.kind === 'action_failed'">
                <span class="ui-trace__summary ui-trace__reason">
                  ✕ {{ actionText(log) }} · {{ reasonCodeText(log.reasonCode) }}
                </span>
                <el-tooltip
                  v-if="reasonCodeTooltip(log.reasonCode)"
                  :content="reasonCodeTooltip(log.reasonCode)"
                  placement="top"
                >
                  <el-tag size="small" type="danger" effect="plain">⚠ {{ log.reasonCode }}</el-tag>
                </el-tooltip>
                <el-tag v-else size="small" type="danger" effect="plain">⚠ {{ log.reasonCode }}</el-tag>
              </template>

              <template v-else-if="log.kind === 'verdict'">
                <el-tag size="small" :type="verdictTagType(log)" effect="dark">
                  {{ verdictLabel(verdictOf(log)) }}
                </el-tag>
                <span class="ui-trace__summary">{{ verdictReason(log) }}</span>
                <el-button
                  v-if="canRedecide"
                  link
                  type="primary"
                  size="small"
                  @click="emit('redecide', log)"
                >改判</el-button>
              </template>

              <template v-else-if="log.kind === 'decompose'">
                <span class="ui-trace__summary ui-trace__note">
                  ℹ {{ observationText(log) || '无步骤用例拆解完成' }}
                </span>
              </template>

              <template v-else>
                <span class="ui-trace__summary">
                  ▶ {{ actionText(log) }}
                  <span v-if="log.targetRef" class="ui-trace__target"> · {{ log.targetRef }}</span>
                </span>
                <el-button
                  v-if="observationText(log)"
                  link
                  size="small"
                  @click="toggle(log.seq)"
                >{{ isOpen(log.seq) ? '收起观察 ▴' : '展开观察 ▾' }}</el-button>
              </template>

              <time class="ui-trace__time">{{ formatDateTime(log.createdAt) }}</time>
            </div>

            <div
              v-if="observationText(log) && (log.kind !== 'action' || isOpen(log.seq))"
              class="ui-trace__detail"
            >
              <p class="ui-trace__observe">
                {{ log.kind === 'action_failed' ? '失败观察' : '观察' }}：{{ observationText(log) }}
              </p>
            </div>

            <code v-if="evaluateSource(log)" class="ui-trace__code">{{ evaluateSource(log) }}</code>

            <div v-if="log.kind === 'verdict'" class="ui-trace__detail ui-trace__detail--verdict">
              <p class="ui-trace__observe">判定依据：{{ observationText(log) }}</p>
              <div v-for="(item, index) in expectedItems(log)" :key="index" class="ui-trace__expected">
                <el-tag size="small" effect="plain">{{ verdictLabel(expectedVerdict(item)) }}</el-tag>
                <span class="ui-trace__expected-text">预期：{{ expectedText(item) }}</span>
                <span class="ui-trace__note">证据：{{ expectedEvidence(item) }}</span>
                <span v-if="expectedRef(item)" class="ui-trace__shots">
                  <template v-if="shotState(expectedRef(item)) === 'ready'">
                    <el-image
                      :src="shotUrl(expectedRef(item))"
                      :preview-src-list="previewUrls(expectedRef(item))"
                      fit="cover"
                      class="ui-trace__shot"
                      alt="证据截图"
                    />
                  </template>
                  <span v-else class="ui-trace__note">
                    {{ expectedRef(item) }}（{{ shotState(expectedRef(item)) === 'failed' ? '换签失败，暂不展示' : '换签中' }}）
                  </span>
                </span>
              </div>
              <p v-if="expectedItems(log).length === 0" class="ui-trace__note">
                逐项预期证据未在明细中返回，见执行记录
              </p>
              <p class="ui-trace__note">
                人工改判保留原判定与证据历史，新判定追加留痕，不覆盖原记录
              </p>

              <span v-if="log.screenshotRef" class="ui-trace__shots">
                <template v-if="shotState(log.screenshotRef) === 'ready'">
                  <el-image
                    :src="shotUrl(log.screenshotRef)"
                    :preview-src-list="previewUrls(log.screenshotRef)"
                    fit="cover"
                    class="ui-trace__shot"
                    alt="证据截图"
                  />
                </template>
                <span v-else class="ui-trace__note">
                  {{ log.screenshotRef }}（{{ shotState(log.screenshotRef) === 'failed' ? '换签失败，暂不展示' : '换签中' }}）
                </span>
              </span>
            </div>
          </li>
        </ul>
      </section>
    </div>

    <div v-if="hasMore" class="ui-trace__more">
      <el-button size="small" plain :loading="loadingMore" @click="emit('loadMore')">加载更多</el-button>
    </div>
  </div>
</template>

<style scoped lang="scss">
.ui-trace {
  padding: var(--space-md);
  border: 1px solid var(--color-neutral-200);
  border-radius: var(--radius-md);
  background: var(--color-neutral-0);
}

.trace-events__head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-sm);
  margin-bottom: var(--space-sm);
}

.trace-events__section-title,
.trace-events__count {
  color: var(--color-neutral-500);
  font-size: var(--font-size-xs);
}

.ui-trace__alert {
  margin-bottom: var(--space-sm);
}

.ui-trace__group {
  margin-bottom: var(--space-md);
  padding-left: var(--space-sm);
  border-left: 3px solid var(--color-neutral-200);

  &--failed {
    border-left-color: var(--color-danger);
  }
}

.ui-trace__group-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-sm);
  margin-bottom: var(--space-xs);
}

.ui-trace__case {
  color: var(--color-neutral-900);
  font-weight: 600;
}

.ui-trace__group-note,
.ui-trace__note {
  color: var(--color-danger);
  font-size: var(--font-size-xs);
}

.ui-trace__list {
  margin: 0;
  padding: 0;
  list-style: none;
}

.ui-trace__item {
  padding: var(--space-xs) 0;
  border-bottom: 1px solid var(--color-neutral-100);

  &--failed {
    border-left: 3px solid var(--color-danger);
    padding-left: var(--space-sm);
  }

  &--verdict {
    border-left: 3px solid var(--color-primary-500);
    padding-left: var(--space-sm);
  }
}

.ui-trace__row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-sm);
}

.ui-trace__seq,
.ui-trace__time {
  color: var(--color-neutral-500);
  font-size: var(--font-size-xs);
}

.ui-trace__summary {
  flex: 1 1 240px;
  color: var(--color-neutral-700);
  font-size: var(--font-size-sm);
}

.ui-trace__reason,
.ui-trace__target {
  color: var(--color-danger);
}

.ui-trace__detail {
  margin-top: var(--space-xs);
  padding: var(--space-xs) var(--space-sm);
  border-radius: var(--radius-md);
  background: var(--color-neutral-100);
}

.ui-trace__observe,
.ui-trace__expected {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-sm);
  margin: 0 0 var(--space-xs);
  color: var(--color-neutral-700);
  font-size: var(--font-size-xs);
}

.ui-trace__expected-text {
  color: var(--color-neutral-900);
}

.ui-trace__code {
  display: block;
  margin-top: var(--space-xs);
  padding: var(--space-xs) var(--space-sm);
  border-radius: var(--radius-md);
  background: var(--color-neutral-900);
  color: var(--color-neutral-0);
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: var(--font-size-xs);
  white-space: pre-wrap;
  word-break: break-all;
}

.ui-trace__shots {
  display: inline-flex;
  flex-wrap: wrap;
  gap: var(--space-xs);
}

.ui-trace__shot {
  width: 96px;
  height: 64px;
  border-radius: var(--radius-md);
}

.ui-trace__more {
  margin-top: var(--space-sm);
}
</style>
