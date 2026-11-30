import { computed, onScopeDispose, ref } from 'vue'
import { fetchRunnerInstanceMine, issueRunnerOwnerToken } from '@/services/ai'
import type { RunnerInstanceMine } from '@/types'
import { readBridge, type RunnerBridgeState, type RunnerLogLine } from '@/utils/runtimeConfig'

export type RunnerPanelState =
  | 'loading'
  | 'queryError'
  | 'registering'
  | 'failed'
  | 'online'
  | 'offline'

const POLL_INTERVAL_MS = 5000
const LOG_TAIL_LINES = 200

// 壳侧已脱敏，界面仍做一次兜底，避免任何异常文案把凭据带回渲染层。
const SECRET_PATTERNS = [
  /(Bearer\s+)\S+/gi,
  /((?:password|passwd|pwd|ownerToken|sharedKey|token|Authorization)\s*[:=]\s*)\S+/gi,
]

function maskSummary(value: string): string {
  return SECRET_PATTERNS.reduce((text, pattern) => text.replace(pattern, '$1***'), value)
}

function errorText(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? maskSummary(error.message) : fallback
}

/** 本机执行端面板状态源：服务端注册表为准，壳生命周期态叠加注册中/失败摘要（交互 07 §2.7）。 */
export function useDesktopRunner() {
  const bridge = readBridge()
  const instance = ref<RunnerInstanceMine | null>(null)
  const bridgeState = ref<RunnerBridgeState | null>(null)
  const loading = ref(true)
  const queryError = ref('')
  const actionBusy = ref(false)
  const actionError = ref('')
  const logLines = ref<RunnerLogLine[]>([])
  const logLoading = ref(false)
  let loadedOnce = false

  const state = computed<RunnerPanelState>(() => {
    if (bridgeState.value?.status === 'failed') return 'failed'
    if (bridgeState.value?.status === 'registering') return 'registering'
    if (queryError.value !== '') return 'queryError'
    if (loading.value && !loadedOnce) return 'loading'
    return instance.value?.status === 'online' ? 'online' : 'offline'
  })
  const runnerId = computed(() => instance.value?.runnerId ?? bridgeState.value?.runnerId ?? null)
  const heartbeatAt = computed(
    () => instance.value?.lastHeartbeatAt ?? bridgeState.value?.lastHeartbeatAt ?? null,
  )
  const busy = computed(() => Boolean(instance.value?.currentTaskId))
  const currentTaskId = computed(() => instance.value?.currentTaskId ?? null)
  const failureSummary = computed(() => maskSummary(bridgeState.value?.failureSummary ?? ''))

  async function load(): Promise<void> {
    loading.value = instance.value === null && !loadedOnce
    try {
      instance.value = await fetchRunnerInstanceMine()
      queryError.value = ''
    } catch (error) {
      queryError.value = errorText(error, '状态获取失败')
    } finally {
      loading.value = false
      loadedOnce = true
    }
  }

  async function start(): Promise<boolean> {
    const invoke = bridge?.startRunner
    if (typeof invoke !== 'function') {
      actionError.value = '当前客户端不支持启动本机执行端'
      return false
    }
    actionBusy.value = true
    actionError.value = ''
    try {
      const credential = await issueRunnerOwnerToken()
      if (typeof credential?.token !== 'string' || credential.token === '') {
        throw new Error('凭据签发失败')
      }
      const result = await invoke({ ownerToken: credential.token })
      if (!result.ok) {
        actionError.value = maskSummary(result.error)
        return false
      }
      bridgeState.value = result.value
      await load()
      return true
    } catch (error) {
      actionError.value = errorText(error, '启动失败，请查看本地日志')
      return false
    } finally {
      actionBusy.value = false
    }
  }

  async function stop(): Promise<boolean> {
    const invoke = bridge?.stopRunner
    if (typeof invoke !== 'function') {
      actionError.value = '当前客户端不支持停止本机执行端'
      return false
    }
    actionBusy.value = true
    actionError.value = ''
    try {
      const result = await invoke()
      if (!result.ok) {
        actionError.value = maskSummary(result.error)
        return false
      }
      bridgeState.value = result.value
      await load()
      return true
    } catch (error) {
      actionError.value = errorText(error, '停止失败，请查看本地日志')
      return false
    } finally {
      actionBusy.value = false
    }
  }

  async function loadLogs(): Promise<void> {
    const invoke = bridge?.getRunnerLogTail
    if (typeof invoke !== 'function') return
    logLoading.value = true
    try {
      const result = await invoke({ lines: LOG_TAIL_LINES })
      if (result.ok) logLines.value = [...result.value]
      else actionError.value = maskSummary(result.error)
    } catch (error) {
      actionError.value = errorText(error, '日志读取失败')
    } finally {
      logLoading.value = false
    }
  }

  const unsubscribe = typeof bridge?.subscribeRunnerState === 'function'
    ? bridge.subscribeRunnerState((next) => {
        bridgeState.value = next
        if (next.status !== 'registering') void load()
      })
    : null

  let timer: ReturnType<typeof setInterval> | null = null

  function startPolling(): void {
    if (timer !== null) return
    void load()
    timer = setInterval(() => { void load() }, POLL_INTERVAL_MS)
  }

  function stopPolling(): void {
    if (timer !== null) clearInterval(timer)
    timer = null
  }

  onScopeDispose(() => {
    stopPolling()
    unsubscribe?.()
  })

  return {
    state,
    instance,
    runnerId,
    heartbeatAt,
    busy,
    currentTaskId,
    failureSummary,
    loading,
    queryError,
    actionBusy,
    actionError,
    logLines,
    logLoading,
    load,
    start,
    stop,
    loadLogs,
    startPolling,
    stopPolling,
  }
}
