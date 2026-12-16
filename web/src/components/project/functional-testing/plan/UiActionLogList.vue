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

interface TraceEntry {
  log: UiActionLog
  /** 紧紧跟在取证观察后的判定：作为观察的结论挂在同一行，避免时间线出现两条并列的「步骤」 */
  verdict: UiActionLog | null
  /** 预置动作行前的分隔文案：同一用例卡内按阶段分隔，不再单独成组 */
  separator: string | null
}

interface TraceCase {
  key: string
  caseLabel: string
  count: number
  /** 该用例最后一条判定的原始取值：卡头徽标与背景着色都取它，重判后自然跟随最新判定 */
  verdict: string | null
  /** 判定优先，无判定时降级为「存在失败节点」，两者皆无则不着色 */
  tone: string
  entries: TraceEntry[]
}

/** 判定取值到卡片色调的映射：跳过在视觉上沿用弱化灰，与批次汇总色保持一致 */
const TONE_BY_VERDICT: Record<string, string> = {
  pass: 'pass',
  fail: 'fail',
  block: 'block',
  skipped: 'skip',
}

/** 存量行 action_text 为空时按原语名给出动作标签，保证老数据也能读 */
const ACTION_LABEL: Record<string, string> = {
  navigate: '打开地址',
  back: '返回上一页',
  switch_tab: '切换标签页',
  close_tab: '关闭标签页',
  click: '点击',
  fill: '填写',
  press: '按键',
  select: '选择',
  hover: '悬停',
  scroll: '滚动',
  find_text: '查找文本',
  wait: '等待',
  screenshot: '截图取证',
  dialog: '处理弹窗',
  evaluate: '执行脚本',
  observe: '观察页面并截图取证',
  verdict: '取证判定',
}

/** 存量 observation_digest 是 64 位哈希：机器摘要对使用者没有信息量，按无摘要处理 */
const MACHINE_DIGEST = /^[0-9a-f]{64}$/i

function isRecord(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
}

/**
 * 动作、取证观察与判定属于同一次执行（`phase=action` 与 `phase=verify` 只是落库区分）：
 * 同一用例只出一张卡片，预置动作改为卡内分隔行，避免同一用例被拆成多个同名分组。
 */
function caseKeyOf(log: UiActionLog): string {
  return String(log.caseSort ?? 'batch')
}

function caseLabelOf(log: UiActionLog): string {
  if (log.caseSort === null) return '批次'
  const title = log.caseTitle?.trim()
  return title ? `用例 ${log.caseSort + 1} · ${title}` : `用例 ${log.caseSort + 1}`
}

/**
 * 判定是取证观察的结论而非独立步骤：紧跟 `observe` 的 `verdict` 合并成一条，确保页面时间线与
 * 原型一致（卡内一条执行记录 + 缩进的判定子行）。没有前置观察的判定（人工改判追加）仍单独成行。
 */
function buildEntries(logs: UiActionLog[]): TraceEntry[] {
  const ordered = [...logs].sort((left, right) => (left.seq ?? 0) - (right.seq ?? 0))
  const entries: TraceEntry[] = []
  let preconditionMarked = false
  for (let index = 0; index < ordered.length; index++) {
    const log = ordered[index] as UiActionLog
    const next = ordered[index + 1]
    let separator: string | null = null
    if (log.phase === 'precondition' && !preconditionMarked) {
      separator = '预置动作（直接执行）'
      preconditionMarked = true
    }
    if (log.kind === 'observe' && next?.kind === 'verdict') {
      entries.push({ log, verdict: next, separator })
      index++
      continue
    }
    entries.push({ log, verdict: null, separator })
  }
  return entries
}

function verdictLog(entry: TraceEntry): UiActionLog {
  return entry.verdict ?? entry.log
}

function verdictValueOf(log: UiActionLog | null): string | null {
  const value = log?.params?.verdict
  return typeof value === 'string' ? value.toLowerCase() : null
}

const cases = computed<TraceCase[]>(() => {
  const buckets = new Map<string, UiActionLog[]>()
  for (const log of props.logs) {
    const key = caseKeyOf(log)
    const bucket = buckets.get(key)
    if (bucket) bucket.push(log)
    else buckets.set(key, [log])
  }
  return [...buckets.entries()]
    .sort(([left], [right]) => {
      const rank = (key: string): number => (key === 'batch' ? Number.MAX_SAFE_INTEGER : Number(key))
      return rank(left) - rank(right)
    })
    .map(([key, logs]) => {
      const entries = buildEntries(logs)
      const failed = logs.some((log) => log.kind === 'action_failed')
      let verdict: string | null = null
      for (const entry of entries) {
        const log = verdictLog(entry)
        if (log.kind !== 'verdict') continue
        verdict = verdictValueOf(log) ?? verdict
      }
      const tone = verdict ? TONE_BY_VERDICT[verdict] ?? '' : failed ? 'failed' : ''
      return {
        key,
        caseLabel: caseLabelOf(logs[0] as UiActionLog),
        count: logs.length,
        verdict,
        tone,
        entries,
      }
    })
})

/** 默认全部收起：轨迹条数多时先给用例清单，逐条展开按需查看 */
const openCases = ref<Set<string>>(new Set())

function isCaseOpen(key: string): boolean {
  return openCases.value.has(key)
}

function toggleCase(key: string): void {
  const next = new Set(openCases.value)
  if (next.has(key)) next.delete(key)
  else next.add(key)
  openCases.value = next
}

/** 完整观察仍按行折叠：整页 JSON 默认不铺开，避免把卡片撑满 */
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

function hintText(value: unknown): string {
  if (typeof value === 'string') {
    const split = value.indexOf('=')
    return split >= 0 && split < value.length - 1 ? value.slice(split + 1).trim() : value.trim()
  }
  if (!isRecord(value)) return ''
  for (const key of ['text', 'placeholder', 'selector'] as const) {
    const candidate = value[key]
    if (typeof candidate === 'string' && candidate.trim()) return candidate.trim()
  }
  return ''
}

/** 存量行的降级推导与后端同一规则：动作名 + 参数里的目标 / 取值，推导不出时只留动作名 */
function fallbackActionText(log: UiActionLog): string {
  const label = log.action ? (ACTION_LABEL[log.action] ?? log.action) : ACTION_LABEL[log.kind] ?? log.kind
  const params = log.params ?? {}
  const target = hintText(params.refHint) || (typeof params.ref === 'string' ? `元素 ${params.ref}` : '')
  const value = typeof params.value === 'string' ? params.value : ''
  const url = typeof params.url === 'string' ? params.url : ''
  const detail = url || target
  const suffix = value ? `${detail}「${value}」` : detail
  return suffix ? `${label} · ${suffix}` : label
}

function actionText(log: UiActionLog): string {
  return log.actionText?.trim() || fallbackActionText(log)
}

function digestText(log: UiActionLog): string {
  const digest = log.observationDigest?.trim() ?? ''
  return digest && !MACHINE_DIGEST.test(digest) ? digest : ''
}

function observationSummary(value: Record<string, unknown>): string {
  const semantic = isRecord(value.semantic) ? value.semantic : {}
  const dialogs = Array.isArray(semantic.dialogs) ? semantic.dialogs : []
  const toasts = Array.isArray(semantic.toasts) ? semantic.toasts : []
  const elements = Array.isArray(value.elements) ? value.elements : []
  const title = typeof value.title === 'string' && value.title ? value.title : '—'
  const url = typeof value.url === 'string' && value.url ? value.url : '—'
  const dialogText = dialogs.length === 0 ? '无弹窗' : `弹窗 ${dialogs.length} 个`
  const toastText =
    toasts.length === 0 ? '无提示条' : `提示条「${toasts.map((item) => String(item)).join(' | ')}」`
  const parts = [`页面「${title}」${url}`, dialogText, toastText, `元素 ${elements.length} 个`]
  if (value.truncated === true) parts.push('已截断')
  return parts.join(' · ')
}

/** 观察摘要：优先服务端可读摘要，存量行（哈希 / 缺失）按完整观察就地生成 */
function observationText(log: UiActionLog): string {
  const digest = digestText(log)
  if (digest) return digest
  const value: unknown = log.observation
  return isRecord(value) ? observationSummary(value) : ''
}

/** 完整观察只在失败与判定行留存；列表默认折叠，避免把整页 JSON 糊在行内 */
function fullObservation(log: UiActionLog): string {
  const value: unknown = log.observation
  return isRecord(value) ? JSON.stringify(value, null, 2) : ''
}

function observeLabel(log: UiActionLog): string {
  if (log.kind === 'action_failed') return '失败观察'
  if (log.kind === 'verdict') return '判定依据'
  return '观察'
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

function verdictTagTypeOf(value: string | null): 'success' | 'danger' | 'info' {
  if (value === 'pass') return 'success'
  if (value === 'fail') return 'danger'
  return 'info'
}

function verdictTagType(log: UiActionLog): 'success' | 'danger' | 'info' {
  return verdictTagTypeOf(verdictOf(log))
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
        v-if="!loading && !error && cases.length === 0"
        description="尚未产生轨迹"
        :image-size="60"
      />

      <section
        v-for="card in cases"
        :key="card.key"
        class="ui-trace__card"
        :class="card.tone ? `ui-trace__card--${card.tone}` : ''"
      >
        <header class="ui-trace__card-head">
          <span class="ui-trace__case">{{ card.caseLabel }}</span>
          <el-tag
            v-if="card.verdict"
            size="small"
            :type="verdictTagTypeOf(card.verdict)"
            effect="dark"
          >
            {{ verdictLabel(card.verdict) }}
          </el-tag>
          <el-tag v-else size="small" type="info" effect="plain">未判定</el-tag>
          <span class="ui-trace__meta">{{ card.count }} 条轨迹</span>
          <span v-if="card.tone === 'failed'" class="ui-trace__group-note">
            存在失败节点，未生成用例判定
          </span>
          <el-button link size="small" class="ui-trace__toggle" @click="toggleCase(card.key)">
            {{ isCaseOpen(card.key) ? '收起 ▴' : '展开 ▾' }}
          </el-button>
        </header>

        <ul v-if="isCaseOpen(card.key)" class="ui-trace__list">
          <template v-for="entry in card.entries" :key="entry.log.id">
            <li v-if="entry.separator" class="ui-trace__phase">{{ entry.separator }}</li>
            <li
              class="ui-trace__item"
              :class="{
                'ui-trace__item--failed': entry.log.kind === 'action_failed',
                'ui-trace__item--verdict': entry.log.kind === 'verdict' || entry.log.kind === 'observe',
              }"
            >
            <template v-if="entry.log.kind !== 'verdict'">
              <div class="ui-trace__row">
                <span class="ui-trace__seq">#{{ entry.log.seq ?? '-' }}</span>

                <template v-if="entry.log.kind === 'action_failed'">
                  <span class="ui-trace__summary ui-trace__reason">
                    ✕ {{ actionText(entry.log) }} · {{ reasonCodeText(entry.log.reasonCode) }}
                  </span>
                  <el-tooltip
                    v-if="reasonCodeTooltip(entry.log.reasonCode)"
                    :content="reasonCodeTooltip(entry.log.reasonCode)"
                    placement="top"
                  >
                    <el-tag size="small" type="danger" effect="plain">⚠ {{ entry.log.reasonCode }}</el-tag>
                  </el-tooltip>
                  <el-tag v-else size="small" type="danger" effect="plain">⚠ {{ entry.log.reasonCode }}</el-tag>
                  <el-button
                    v-if="fullObservation(entry.log)"
                    link
                    size="small"
                    @click="toggle(entry.log.seq)"
                  >{{ isOpen(entry.log.seq) ? '收起完整观察 ▴' : '查看完整观察 ▾' }}</el-button>
                </template>

                <template v-else-if="entry.log.kind === 'decompose'">
                  <span class="ui-trace__summary ui-trace__note">
                    ℹ {{ observationText(entry.log) || '无步骤用例拆解完成' }}
                  </span>
                </template>

                <template v-else-if="entry.log.kind === 'observe'">
                  <span class="ui-trace__summary">观察页面并截图取证</span>
                  <el-button
                    v-if="fullObservation(entry.log)"
                    link
                    size="small"
                    @click="toggle(entry.log.seq)"
                  >{{ isOpen(entry.log.seq) ? '收起完整观察 ▴' : '查看完整观察 ▾' }}</el-button>
                </template>

                <template v-else>
                  <span class="ui-trace__summary">▶ {{ actionText(entry.log) }}</span>
                </template>

                <time class="ui-trace__time">{{ formatDateTime(entry.log.createdAt) }}</time>
              </div>

              <p v-if="observationText(entry.log) && entry.log.kind !== 'decompose'" class="ui-trace__observe">
                {{ observeLabel(entry.log) }}：{{ observationText(entry.log) }}
              </p>

              <code v-if="evaluateSource(entry.log)" class="ui-trace__code">{{ evaluateSource(entry.log) }}</code>

              <pre
                v-if="fullObservation(entry.log) && isOpen(entry.log.seq)"
                class="ui-trace__code ui-trace__json"
              >{{ fullObservation(entry.log) }}</pre>
            </template>

            <div
              v-if="entry.verdict || entry.log.kind === 'verdict'"
              :class="{ 'ui-trace__child': entry.verdict !== null }"
            >
              <div class="ui-trace__row">
                <span v-if="entry.verdict" class="ui-trace__child-label">判定</span>
                <span class="ui-trace__seq">#{{ verdictLog(entry).seq ?? '-' }}</span>
                <el-tag size="small" :type="verdictTagType(verdictLog(entry))" effect="dark">
                  {{ verdictLabel(verdictOf(verdictLog(entry))) }}
                </el-tag>
                <span class="ui-trace__summary">{{ verdictReason(verdictLog(entry)) }}</span>
                <el-button
                  v-if="fullObservation(verdictLog(entry))"
                  link
                  size="small"
                  @click="toggle(verdictLog(entry).seq)"
                >{{ isOpen(verdictLog(entry).seq) ? '收起完整观察 ▴' : '查看完整观察 ▾' }}</el-button>
                <el-button
                  v-if="canRedecide"
                  link
                  type="primary"
                  size="small"
                  @click="emit('redecide', verdictLog(entry))"
                >改判</el-button>
                <time class="ui-trace__time">{{ formatDateTime(verdictLog(entry).createdAt) }}</time>
              </div>

              <p v-if="entry.verdict === null && observationText(entry.log)" class="ui-trace__observe">
                {{ observeLabel(entry.log) }}：{{ observationText(entry.log) }}
              </p>

              <div class="ui-trace__detail ui-trace__detail--verdict">
                <div v-for="(item, index) in expectedItems(verdictLog(entry))" :key="index" class="ui-trace__expected">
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
                <p v-if="expectedItems(verdictLog(entry)).length === 0" class="ui-trace__note">
                  逐项预期证据未在明细中返回，见执行记录
                </p>
                <p class="ui-trace__note">
                  人工改判保留原判定与证据历史，新判定追加留痕，不覆盖原记录
                </p>

                <span v-if="verdictLog(entry).screenshotRef" class="ui-trace__shots">
                  <template v-if="shotState(verdictLog(entry).screenshotRef ?? '') === 'ready'">
                    <el-image
                      :src="shotUrl(verdictLog(entry).screenshotRef ?? '')"
                      :preview-src-list="previewUrls(verdictLog(entry).screenshotRef ?? '')"
                      fit="cover"
                      class="ui-trace__shot"
                      alt="证据截图"
                    />
                  </template>
                  <span v-else class="ui-trace__note">
                    {{ verdictLog(entry).screenshotRef }}（{{ shotState(verdictLog(entry).screenshotRef ?? '') === 'failed' ? '换签失败，暂不展示' : '换签中' }}）
                  </span>
                </span>
              </div>

              <pre
                v-if="fullObservation(verdictLog(entry)) && isOpen(verdictLog(entry).seq)"
                class="ui-trace__code ui-trace__json"
              >{{ fullObservation(verdictLog(entry)) }}</pre>
            </div>
          </li>
          </template>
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

/* 用例卡片：背景按判定取左深右浅渐变；无判定时降级为「存在失败节点」，两者皆无不着色 */
.ui-trace__card {
  padding: var(--space-xs) var(--space-sm) var(--space-sm);
  border-radius: var(--radius-md);

  & + & {
    margin-top: var(--space-sm);
  }

  &--pass {
    background: linear-gradient(90deg, var(--color-success-light), transparent 60%);
  }

  &--fail,
  &--failed {
    background: linear-gradient(90deg, var(--color-danger-light), transparent 60%);
  }

  &--block {
    background: linear-gradient(90deg, var(--color-blocked-light), transparent 60%);
  }

  &--skip {
    background: linear-gradient(90deg, var(--color-neutral-100), transparent 60%);
  }
}

.ui-trace__card-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-sm);
  margin-bottom: var(--space-xs);
}

.ui-trace__toggle {
  margin-left: auto;
}

.ui-trace__meta {
  color: var(--color-neutral-500);
  font-size: var(--font-size-xs);
}

/* 预置动作是同一用例卡内的阶段分隔行，不再单独成组 */
.ui-trace__phase {
  padding: var(--space-xs) 0;
  border-bottom: 1px solid var(--color-neutral-100);
  color: var(--color-neutral-500);
  font-size: var(--font-size-xs);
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

/* 时间线竖线只由轨迹行绘制一条：分组不再叠第二层，失败 / 取证判定行只换线色 */
.ui-trace__item {
  padding: var(--space-xs) 0 var(--space-xs) var(--space-sm);
  border-bottom: 1px solid var(--color-neutral-100);
  border-left: 2px solid var(--color-neutral-200);

  &--failed {
    border-left-color: var(--color-danger);
  }

  &--verdict {
    border-left-color: var(--color-primary-500);
  }
}

/* 判定挂在取证观察行内：靠缩进与「判定」标签表达从属，不再加第二条竖线 */
.ui-trace__child {
  margin-top: var(--space-xs);
  padding: var(--space-xs) 0 0 var(--space-sm);
}

.ui-trace__child-label {
  color: var(--color-primary-600);
  font-size: var(--font-size-xs);
  font-weight: 600;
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

.ui-trace__reason {
  color: var(--color-danger);
}

.ui-trace__detail {
  margin-top: var(--space-xs);
  padding: var(--space-xs) var(--space-sm);
  border-radius: var(--radius-md);
  background: var(--color-neutral-100);
}

.ui-trace__observe {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-sm);
  margin: var(--space-xs) 0;
  color: var(--color-neutral-600);
  font-size: var(--font-size-xs);
}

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

.ui-trace__json {
  max-height: 200px;
  overflow: auto;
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
