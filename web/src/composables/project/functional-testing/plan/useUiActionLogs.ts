import { computed, ref, toValue } from 'vue'
import type { MaybeRefOrGetter } from 'vue'
import { fetchAiActionLogs, fetchUiScreenshotAccess } from '@/services/ai'
import type { UiActionLog, UiActionLogsQuery } from '@/types'

export interface UseUiActionLogsOptions {
  taskId: string
  executionId?: MaybeRefOrGetter<string | null | undefined>
}

/** 轨迹加载与截图换签：签名 URL 只缓存于内存，不写入任何持久化状态（详设 09 §3.10） */
export function useUiActionLogs(options: UseUiActionLogsOptions) {
  const logs = ref<UiActionLog[]>([])
  const loading = ref(false)
  const error = ref('')
  const total = ref(0)
  const screenshotUrls = ref<Record<string, string>>({})

  const truncated = computed(() => logs.value.some((row) => {
    const digest = row.observationDigest?.toLowerCase() ?? ''
    return digest.includes('truncated') || digest.includes('截断')
  }))

  function query() {
    const params: UiActionLogsQuery = {}
    const executionId = toValue(options.executionId)
    if (executionId) params.executionId = executionId
    return fetchAiActionLogs(options.taskId, params)
  }

  /** 批次动作上限 500，接口一次性返回该执行全部轨迹，进入页面即可看到所有用例卡片 */
  async function load(): Promise<void> {
    loading.value = true
    error.value = ''
    try {
      const result = await query()
      logs.value = result.list
      total.value = result.total
    } catch (cause) {
      error.value = cause instanceof Error && cause.message ? cause.message : '轨迹加载失败'
      logs.value = []
      total.value = 0
    } finally {
      loading.value = false
    }
  }

  /** 换签失败返回 null，调用方退回显示对象 key，不渲染 broken img */
  async function screenshotUrl(refValue: string | null): Promise<string | null> {
    if (!refValue) return null
    const cached = screenshotUrls.value[refValue]
    if (cached) return cached
    try {
      const signed = await fetchUiScreenshotAccess(options.taskId, refValue)
      screenshotUrls.value = { ...screenshotUrls.value, [refValue]: signed.url }
      return signed.url
    } catch {
      return null
    }
  }

  return {
    logs,
    loading,
    error,
    total,
    truncated,
    screenshotUrls,
    load,
    screenshotUrl,
  }
}
