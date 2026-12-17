<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { formatDateTime } from '@/utils/format'
import { useAiTaskStore } from '@/stores/aiTask'
import JsonResponseView from '@/components/common/JsonResponseView.vue'
import {
  aiTraceEventLabel,
  aiTraceRawRequest,
  aiTraceRawResponse,
  aiTraceResponseForDisplay,
  isAiDecisionEvent,
} from '@/composables/project/ai/taskPresentation'
import type { AiTaskTraceEvent } from '@/types'

const props = defineProps<{
  taskId: string
  /** 最新一次执行 ID，无执行时不渲染轨迹入口 */
  executionId: string | null
}>()

const store = useAiTaskStore()
const expanded = ref(false)
/** 手风琴：同一时刻只展开一条 AI 决策的原始详情，seq 为 null 表示全部收起 */
const openDetailSeq = ref<number | null>(null)

const events = computed(() => store.events)
const total = computed(() => store.eventsTotal)
const loading = computed(() => store.eventsLoading)
const loadError = computed(() => store.eventsError)
const hasMore = computed(() => store.eventsHasMore)

async function load(reset: boolean): Promise<void> {
  if (!props.executionId) return
  await store.loadEvents(props.taskId, props.executionId, reset)
}

// 换执行实例（再次执行）后旧轨迹作废：展开态重拉，收起态只清缓存
watch(
  () => props.executionId,
  (executionId) => {
    if (!executionId) {
      store.resetEvents()
      return
    }
    openDetailSeq.value = null
    if (expanded.value) void load(true)
    else store.resetEvents()
  },
  { immediate: true },
)

function toggle(): void {
  expanded.value = !expanded.value
  if (!expanded.value) openDetailSeq.value = null
  if (expanded.value && store.eventsExecutionId !== props.executionId) void load(true)
}

function canExpand(event: AiTaskTraceEvent): boolean {
  return isAiDecisionEvent(event.eventType)
}

function toggleDetail(seq: number): void {
  openDetailSeq.value = openDetailSeq.value === seq ? null : seq
}

function requestOf(event: AiTaskTraceEvent) {
  return aiTraceRawRequest(event.detail?.rawRequest)
}

function responseOf(event: AiTaskTraceEvent) {
  return aiTraceRawResponse(event.detail?.rawResponse)
}

function displayResponseOf(event: AiTaskTraceEvent) {
  const response = responseOf(event)
  return response ? aiTraceResponseForDisplay(response) : null
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
}

/** 存量事件只落了动作与参数：原文缺失时用它说明模型当时做了什么，而不是留空态 */
function decisionOf(event: AiTaskTraceEvent): Record<string, unknown> | null {
  const detail = event.detail
  if (!isRecord(detail) || !('action' in detail)) return null
  const decision: Record<string, unknown> = { action: detail.action ?? null, params: detail.params ?? null }
  if (detail.repairAttempt !== undefined) decision.repairAttempt = detail.repairAttempt
  if (detail.validationError !== undefined) decision.validationError = detail.validationError
  return decision
}

function hasRaw(event: AiTaskTraceEvent): boolean {
  return Boolean(requestOf(event) || responseOf(event))
}

async function copy(section: unknown): Promise<void> {
  try {
    await navigator.clipboard.writeText(JSON.stringify(section, null, 2))
    ElMessage.success('已复制')
  } catch {
    ElMessage.warning('复制失败，请手动选择复制')
  }
}
</script>

<template>
  <div v-if="executionId" class="trace-events">
    <div class="trace-events__head">
      <span class="trace-events__section-title">任务执行轨迹</span>
      <template v-if="expanded">
        <span class="trace-events__count">共 {{ total }} 条（已显示 {{ events.length }} 条）</span>
      </template>
      <el-button link type="primary" class="trace-events__toggle" @click="toggle">
        {{ expanded ? '收起轨迹 ▴' : '展开轨迹 ▾' }}
      </el-button>
    </div>

    <div v-if="expanded" class="trace-events__body">
      <el-alert
        v-if="loadError"
        type="error"
        title="轨迹加载失败"
        show-icon
        :closable="false"
        class="trace-events__error"
      >
        <template #default>
          <el-button :disabled="loading" type="danger" plain size="small" @click="void load(false)">
            重试
          </el-button>
        </template>
      </el-alert>

      <el-skeleton v-else-if="loading && events.length === 0" :rows="3" animated />

      <el-empty
        v-else-if="events.length === 0"
        description="暂无轨迹事件"
        :image-size="60"
      />

      <ul v-else class="trace-events__list">
        <li v-for="event in events" :key="event.seq" class="trace-events__item">
          <div class="trace-events__row">
            <span class="trace-events__seq">#{{ event.seq }}</span>
            <el-tag size="small" effect="plain" class="trace-events__type">
              {{ aiTraceEventLabel(event.eventType) }}
            </el-tag>
            <span class="trace-events__summary">{{ event.summary || '—' }}</span>
            <el-button
              v-if="canExpand(event)"
              link
              type="primary"
              class="trace-events__detail-toggle"
              @click="toggleDetail(event.seq)"
            >
              {{ openDetailSeq === event.seq ? '收起详情 ▴' : '查看详情 ▾' }}
            </el-button>
            <time class="trace-events__time">{{ formatDateTime(event.createdAt) }}</time>
          </div>

          <div v-if="canExpand(event) && openDetailSeq === event.seq" class="trace-events__detail">
            <template v-if="hasRaw(event)">
              <section class="trace-events__section">
                <div class="trace-events__section-head">
                  <span class="trace-events__section-title">请求摘要</span>
                  <el-button
                    v-if="requestOf(event)"
                    link
                    size="small"
                    :disabled="!requestOf(event)"
                    @click="void copy(requestOf(event))"
                  >
                    复制
                  </el-button>
                </div>
                <div v-if="requestOf(event)" class="trace-events__json">
                  <JsonResponseView
                    :value="requestOf(event)"
                    path="rawRequest"
                    :depth="0"
                    :initially-collapsed="true"
                  />
                </div>
                <div v-else class="trace-events__empty">本次调用未留存请求摘要</div>
              </section>

              <section class="trace-events__section">
                <div class="trace-events__section-head">
                  <span class="trace-events__section-title">模型响应</span>
                  <el-button
                    v-if="displayResponseOf(event)"
                    link
                    size="small"
                    @click="void copy(displayResponseOf(event))"
                  >
                    复制
                  </el-button>
                </div>
                <div v-if="displayResponseOf(event)" class="trace-events__json">
                  <JsonResponseView
                    :value="displayResponseOf(event)"
                    path="rawResponse"
                    :depth="0"
                    :initially-collapsed="true"
                  />
                </div>
                <div v-else class="trace-events__empty">本次调用未留存模型响应</div>
              </section>
            </template>
            <section v-else-if="decisionOf(event)" class="trace-events__section">
              <div class="trace-events__section-head">
                <span class="trace-events__section-title">决策明细</span>
                <el-button link size="small" @click="void copy(decisionOf(event))">复制</el-button>
              </div>
              <div class="trace-events__json">
                <JsonResponseView
                  :value="decisionOf(event)"
                  path="decision"
                  :depth="0"
                  :initially-collapsed="false"
                />
              </div>
            </section>
            <div v-else class="trace-events__empty">该事件按设计不采集模型原文</div>
          </div>
        </li>
      </ul>

      <div v-if="hasMore && !loadError" class="trace-events__more">
        <el-button
          size="small"
          :loading="loading"
          :disabled="loading"
          @click="void load(false)"
        >
          加载更多
        </el-button>
      </div>
    </div>
  </div>
</template>

<style scoped lang="scss">
.trace-events {
  padding: var(--space-sm) var(--space-md);
  background: var(--color-neutral-0);
  border: 1px solid var(--color-neutral-200);
  border-radius: var(--radius-md);
}

.trace-events__head {
  display: flex;
  align-items: center;
  gap: var(--space-sm);
}

.trace-events__count {
  color: var(--color-neutral-500);
  font-size: var(--font-size-xs);
}

/* 展开 / 收起是卡头最右侧的次要操作：标题与条数靠左，按钮靠右（交互 07 §2.5） */
.trace-events__section-title {
  color: var(--color-neutral-700);
  font-weight: 600;
}

.trace-events__toggle {
  margin-left: auto;
}

.trace-events__body {
  margin-top: var(--space-sm);
}

.trace-events__error {
  margin-bottom: var(--space-sm);
}

.trace-events__list {
  margin: 0;
  padding: 0;
  list-style: none;
}

.trace-events__item {
  padding: var(--space-xs) 0;
  border-bottom: 1px solid var(--color-neutral-100, var(--color-neutral-200));
  font-size: var(--font-size-sm);
}

.trace-events__row {
  display: flex;
  align-items: baseline;
  gap: var(--space-sm);
}

.trace-events__seq {
  flex-shrink: 0;
  color: var(--color-neutral-400);
  font-variant-numeric: tabular-nums;
}

.trace-events__type {
  flex-shrink: 0;
}

.trace-events__summary {
  flex: 1;
  min-width: 0;
  color: var(--color-neutral-700);
  overflow-wrap: anywhere;
}

.trace-events__detail-toggle {
  flex-shrink: 0;
  height: auto;
  padding: 0;
}

.trace-events__time {
  flex-shrink: 0;
  color: var(--color-neutral-400);
  font-size: var(--font-size-xs);
}

.trace-events__detail {
  display: flex;
  flex-direction: column;
  gap: var(--space-sm);
  margin-top: var(--space-xs);
  padding: var(--space-sm);
  background: var(--color-neutral-50, var(--color-neutral-100));
  border-radius: var(--radius-sm);
}

.trace-events__section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.trace-events__section-title {
  color: var(--color-neutral-700);
  font-weight: 600;
}

.trace-events__json {
  margin-top: var(--space-xs);
  border-radius: var(--radius-sm);
  overflow: hidden;
}

.trace-events__empty {
  padding: var(--space-xs) 0;
  color: var(--color-neutral-400);
}

.trace-events__more {
  display: flex;
  justify-content: center;
  padding-top: var(--space-sm);
}
</style>
