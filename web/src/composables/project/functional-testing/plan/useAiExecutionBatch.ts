import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { abortAiExecution, fetchAiTask, fetchAiTaskEvents, fetchLatestAiTask } from '@/services/ai'
import type { AiTaskDetail, AiTaskTraceEvent, UiProgressDetail, UiResultMeta } from '@/types'

const POLL_INTERVAL_MS = 2000
const EVENTS_PAGE_SIZE = 200

function errorMessage(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? error.message : fallback
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
}

function asResultMeta(value: unknown): UiResultMeta | null {
  if (!isRecord(value) || !isRecord(value.counts)) return null
  const caseResults = Array.isArray(value.caseResults)
    ? value.caseResults.filter(isRecord).map((item) => ({
        nodeId: String(item.nodeId ?? ''),
        title: String(item.title ?? ''),
        result: String(item.result ?? ''),
      }))
    : []
  const budget = isRecord(value.budget)
    ? {
        actions: Number(value.budget.actions ?? 0),
        tokens: Number(value.budget.tokens ?? 0),
        cost: Number(value.budget.cost ?? 0),
      }
    : { actions: 0, tokens: 0, cost: 0 }
  return { counts: value.counts as UiResultMeta['counts'], caseResults, budget }
}

/** events.detail.kind=ui_progress 才更新批次条，其他事件只推进游标 */
function asUiProgress(value: Record<string, unknown> | null): UiProgressDetail | null {
  if (!value || value.kind !== 'ui_progress') return null
  const step = Number(value.step)
  const stepTotal = Number(value.stepTotal)
  if (!Number.isFinite(step) || !Number.isFinite(stepTotal)) return null
  return {
    kind: 'ui_progress',
    status: String(value.status ?? ''),
    nodeId: String(value.nodeId ?? ''),
    caseSort: Number(value.caseSort ?? 0),
    // 服务端带上用例标题后批次条要能说清在跑哪条用例；缺失时按只展示序号处理
    caseTitle: typeof value.caseTitle === 'string' && value.caseTitle.trim() ? value.caseTitle.trim() : null,
    step,
    stepTotal,
    actions: Number(value.actions ?? 0),
    actionLimit: Number(value.actionLimit ?? 0),
    ok: value.ok === true,
  }
}

function isUiProgressEvent(event: AiTaskTraceEvent): boolean {
  return event.eventType === 'status_change' && asUiProgress(event.detail) !== null
}

export interface UseAiExecutionBatchOptions {
  planId: string
}

export function useAiExecutionBatch(options: UseAiExecutionBatchOptions) {
  const loading = ref(false)
  const busy = ref(false)
  const pollError = ref(false)
  const task = ref<AiTaskDetail | null>(null)
  const progress = ref<UiProgressDetail | null>(null)
  const eventsNextSeq = ref(0)
  const timer = ref<ReturnType<typeof setInterval> | null>(null)

  const hasBatch = computed(() => task.value !== null)
  const running = computed(() => task.value?.status === 'running')
  const resultMeta = computed(() => asResultMeta(task.value?.resultMeta ?? null))
  const counts = computed(() => resultMeta.value?.counts ?? {})
  const reasonText = computed(() =>
    task.value?.terminateReason?.msg ?? task.value?.latestExecution?.terminateReason?.msg ?? '',
  )
  const canceled = computed(() => running.value === false && reasonText.value === '用户中止')
  const completed = computed(() => task.value?.status === 'closed')
  const terminated = computed(
    () => task.value?.status === 'aborted' && !canceled.value && reasonText.value.length > 0,
  )
  const failed = computed(
    () => task.value?.status === 'aborted' && !canceled.value && !terminated.value,
  )

  const progressText = computed(() => {
    const value = progress.value
    if (!value) return ''
    const title = value.caseTitle?.trim()
    const caseLabel = title ? `用例 ${value.caseSort + 1} · ${title}` : `用例 ${value.caseSort + 1}`
    return `${caseLabel} · 步骤 ${value.step}/${value.stepTotal} · 已 ${value.actions} 动作`
  })

  const percent = computed(() => {
    if (completed.value) return 100
    const value = progress.value
    if (!value || value.stepTotal <= 0) return 0
    return Math.min(100, Math.round((value.step / value.stepTotal) * 100))
  })

  const executionId = computed(() => task.value?.latestExecution?.executionId ?? null)
  const canAbort = computed(
    () => running.value && executionId.value !== null && task.value?.latestExecution?.status !== undefined,
  )
  const canRelaunch = computed(() => task.value?.status === 'aborted' || completed.value || failed.value)

  function stopPolling(): void {
    if (timer.value !== null) {
      clearInterval(timer.value)
      timer.value = null
    }
  }

  function startPolling(): void {
    stopPolling()
    timer.value = setInterval(() => {
      void tick()
    }, POLL_INTERVAL_MS)
  }

  /** 轮询失败仅置内部标记，保留上次进度值并等待下一轮自动续拉（交互 07 §2.4） */
  async function tick(): Promise<void> {
    if (busy.value || !task.value) return
    busy.value = true
    const requestTaskId = task.value.taskId
    try {
      const detail = await fetchAiTask(requestTaskId)
      if (task.value?.taskId !== requestTaskId) return
      task.value = detail
      pollError.value = false
      const execution = detail.latestExecution?.executionId
      if (detail.status === 'running' && execution) {
        const events = await fetchAiTaskEvents(requestTaskId, execution, {
          afterSeq: eventsNextSeq.value,
          pageSize: EVENTS_PAGE_SIZE,
        })
        if (task.value?.taskId !== requestTaskId) return
        const latest = events.items.filter(isUiProgressEvent).pop()
        const value = latest ? asUiProgress(latest.detail) : null
        if (value) progress.value = value
        eventsNextSeq.value = events.nextSeq ?? eventsNextSeq.value
      }
      if (detail.status !== 'running') stopPolling()
    } catch {
      if (task.value?.taskId === requestTaskId) pollError.value = true
    } finally {
      busy.value = false
    }
  }

  async function load(): Promise<void> {
    loading.value = true
    try {
      const latest = await fetchLatestAiTask('ui_execution', { planId: options.planId })
      task.value = latest
      progress.value = null
      eventsNextSeq.value = 0
      if (latest?.status === 'running') startPolling()
      else stopPolling()
    } catch {
      pollError.value = true
    } finally {
      loading.value = false
    }
  }

  /** 发起成功后立即接管批次，不等下一轮预检 */
  async function adoptTask(taskId: string): Promise<void> {
    try {
      const detail = await fetchAiTask(taskId)
      task.value = detail
      progress.value = null
      eventsNextSeq.value = 0
      if (detail.status === 'running') startPolling()
    } catch {
      pollError.value = true
    }
  }

  async function abort(): Promise<void> {
    const current = task.value
    const execution = current?.latestExecution?.executionId
    if (!current || !execution) return
    try {
      await ElMessageBox.confirm(
        '取消后已写入的执行结果保留，已发出的动作可能已生效',
        '确认取消 AI 执行',
        { type: 'warning', confirmButtonText: '取消执行', cancelButtonText: '继续等待' },
      )
    } catch {
      return
    }
    try {
      const updated = await abortAiExecution(current.taskId, execution)
      task.value = updated
      ElMessage.success('正在取消')
    } catch (error) {
      ElMessage.error(errorMessage(error, '取消失败'))
      await load()
    }
  }

  onMounted(() => {
    void load()
  })

  onBeforeUnmount(() => {
    stopPolling()
  })

  return {
    loading,
    pollError,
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
    load,
    adoptTask,
    abort,
  }
}
