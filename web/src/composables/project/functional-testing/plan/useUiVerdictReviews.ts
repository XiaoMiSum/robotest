import { computed, ref, toValue } from 'vue'
import type { MaybeRefOrGetter } from 'vue'
import { ElMessage } from 'element-plus'
import { fetchUiVerdictReviews, submitUiVerdictReview } from '@/services/ai'
import type { UiVerdictReview } from '@/types'

export interface UseUiVerdictReviewsOptions {
  taskId: MaybeRefOrGetter<string>
  executionId?: MaybeRefOrGetter<string | null | undefined>
}

function errorMessage(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? error.message : fallback
}

/** 判定复核清单与提交（详设 09 §3.10.1）：结论只留痕，不修改 AI 判定与执行记录 */
export function useUiVerdictReviews(options: UseUiVerdictReviewsOptions) {
  const items = ref<UiVerdictReview[]>([])
  const requiredCount = ref(0)
  const reviewedCount = ref(0)
  const loading = ref(false)
  const error = ref('')
  const submittingId = ref<string | null>(null)

  const reviewedAll = computed(
    () => requiredCount.value > 0 && reviewedCount.value >= requiredCount.value,
  )

  async function load(): Promise<void> {
    loading.value = true
    error.value = ''
    try {
      const result = await fetchUiVerdictReviews(
        toValue(options.taskId),
        toValue(options.executionId) ?? undefined,
      )
      items.value = result.list
      requiredCount.value = result.requiredCount
      reviewedCount.value = result.reviewedCount
    } catch (cause) {
      error.value = errorMessage(cause, '判定复核加载失败')
      items.value = []
      requiredCount.value = 0
      reviewedCount.value = 0
    } finally {
      loading.value = false
    }
  }

  /** 返回是否提交成功；失败由调用方保留表单内容，避免复核说明丢失 */
  async function submit(
    recordId: string,
    result: 'consistent' | 'inconsistent',
    note: string,
  ): Promise<boolean> {
    if (submittingId.value) return false
    submittingId.value = recordId
    try {
      const trimmed = note.trim()
      const updated = await submitUiVerdictReview(toValue(options.taskId), recordId, {
        result,
        ...(trimmed ? { note: trimmed } : {}),
      })
      items.value = items.value.map((item) => (item.recordId === recordId ? updated : item))
      reviewedCount.value = items.value.filter((item) => item.reviewResult !== null).length
      ElMessage.success('复核已提交')
      return true
    } catch (cause) {
      ElMessage.error(errorMessage(cause, '复核提交失败'))
      return false
    } finally {
      submittingId.value = null
    }
  }

  return {
    items,
    requiredCount,
    reviewedCount,
    loading,
    error,
    submittingId,
    reviewedAll,
    load,
    submit,
  }
}
