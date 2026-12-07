// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h, shallowRef } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import type { UiVerdictReview } from '@/types'

const mocks = vi.hoisted(() => ({
  fetchUiVerdictReviews: vi.fn(),
  submitUiVerdictReview: vi.fn(),
  success: vi.fn(),
  error: vi.fn(),
}))

vi.mock('@/services/ai', () => ({
  fetchUiVerdictReviews: mocks.fetchUiVerdictReviews,
  submitUiVerdictReview: mocks.submitUiVerdictReview,
}))

vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal<typeof import('element-plus')>()
  return {
    ...actual,
    ElMessage: { success: mocks.success, error: mocks.error },
  }
})

import { useUiVerdictReviews } from './useUiVerdictReviews'

type Reviews = ReturnType<typeof useUiVerdictReviews>

function makeReview(overrides: Partial<UiVerdictReview> = {}): UiVerdictReview {
  return {
    id: 'review-1',
    recordId: 'record-1',
    snapshotNodeId: 'node-1',
    caseSort: 0,
    caseTitle: '订单新建-正常流程',
    aiResult: 'fail',
    aiNote: '出现反证判失败',
    screenshotRef: null,
    reviewResult: null,
    reviewNote: null,
    reviewerId: null,
    reviewedAt: null,
    ...overrides,
  }
}

function mountReviews(): { reviews: Reviews } {
  const holder = shallowRef<Reviews | null>(null)
  const Host = defineComponent({
    setup() {
      holder.value = useUiVerdictReviews({ taskId: 'task-1', executionId: () => 'exec-1' })
      return () => h('div')
    },
  })
  mount(Host)
  return { reviews: holder.value as Reviews }
}

beforeEach(() => {
  vi.clearAllMocks()
})

describe('useUiVerdictReviews', () => {
  it('按执行加载复核清单并回填抽样进度', async () => {
    mocks.fetchUiVerdictReviews.mockResolvedValue({
      list: [makeReview()],
      total: 2,
      requiredCount: 2,
      reviewedCount: 1,
    })
    const { reviews } = mountReviews()

    await reviews.load()

    expect(mocks.fetchUiVerdictReviews).toHaveBeenCalledWith('task-1', 'exec-1')
    expect(reviews.items.value).toHaveLength(1)
    expect(reviews.requiredCount.value).toBe(2)
    expect(reviews.reviewedCount.value).toBe(1)
    expect(reviews.reviewedAll.value).toBe(false)
  })

  it('加载失败保留空清单并展示错误', async () => {
    mocks.fetchUiVerdictReviews.mockRejectedValue(new Error('复核服务不可用'))
    const { reviews } = mountReviews()

    await reviews.load()

    expect(reviews.error.value).toBe('复核服务不可用')
    expect(reviews.items.value).toEqual([])
    expect(reviews.requiredCount.value).toBe(0)
    expect(reviews.loading.value).toBe(false)
  })

  it('提交一致结论后替换行并推进已复核计数', async () => {
    const pending = makeReview()
    mocks.fetchUiVerdictReviews.mockResolvedValue({
      list: [pending],
      total: 1,
      requiredCount: 1,
      reviewedCount: 0,
    })
    mocks.submitUiVerdictReview.mockResolvedValue({
      ...pending,
      reviewResult: 'consistent',
      reviewedAt: '2026-12-07T10:00:00Z',
    })
    const { reviews } = mountReviews()
    await reviews.load()

    const ok = await reviews.submit('record-1', 'consistent', '')

    expect(ok).toBe(true)
    expect(mocks.submitUiVerdictReview).toHaveBeenCalledWith('task-1', 'record-1', {
      result: 'consistent',
    })
    expect(reviews.items.value[0]?.reviewResult).toBe('consistent')
    expect(reviews.reviewedCount.value).toBe(1)
    expect(reviews.reviewedAll.value).toBe(true)
    expect(mocks.success).toHaveBeenCalledWith('复核已提交')
  })

  it('提交不一致结论时携带去除首尾空白的说明', async () => {
    const pending = makeReview()
    mocks.fetchUiVerdictReviews.mockResolvedValue({
      list: [pending],
      total: 1,
      requiredCount: 1,
      reviewedCount: 0,
    })
    mocks.submitUiVerdictReview.mockResolvedValue({ ...pending, reviewResult: 'inconsistent' })
    const { reviews } = mountReviews()
    await reviews.load()

    await reviews.submit('record-1', 'inconsistent', '  AI 误判  ')

    expect(mocks.submitUiVerdictReview).toHaveBeenCalledWith('task-1', 'record-1', {
      result: 'inconsistent',
      note: 'AI 误判',
    })
  })

  it('提交失败保留原清单并提示错误', async () => {
    const pending = makeReview()
    mocks.fetchUiVerdictReviews.mockResolvedValue({
      list: [pending],
      total: 1,
      requiredCount: 1,
      reviewedCount: 0,
    })
    mocks.submitUiVerdictReview.mockRejectedValue(new Error('已被他人复核'))
    const { reviews } = mountReviews()
    await reviews.load()

    const ok = await reviews.submit('record-1', 'consistent', '')

    expect(ok).toBe(false)
    expect(reviews.items.value[0]?.reviewResult).toBeNull()
    expect(reviews.reviewedCount.value).toBe(0)
    expect(mocks.error).toHaveBeenCalledWith('已被他人复核')
  })

  it('提交中拒绝重复点击，避免覆盖同一条复核', async () => {
    const pending = makeReview()
    mocks.fetchUiVerdictReviews.mockResolvedValue({
      list: [pending],
      total: 1,
      requiredCount: 1,
      reviewedCount: 0,
    })
    let resolveSubmit: ((value: UiVerdictReview) => void) | undefined
    mocks.submitUiVerdictReview.mockReturnValue(new Promise((resolve) => {
      resolveSubmit = resolve
    }))
    const { reviews } = mountReviews()
    await reviews.load()

    const first = reviews.submit('record-1', 'consistent', '')
    const second = await reviews.submit('record-1', 'consistent', '')
    expect(second).toBe(false)
    expect(mocks.submitUiVerdictReview).toHaveBeenCalledTimes(1)

    resolveSubmit?.({ ...pending, reviewResult: 'consistent' })
    await flushPromises()
    expect(await first).toBe(true)
  })
})
