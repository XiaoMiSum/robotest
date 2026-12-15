// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h, shallowRef } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import type { AiTaskDetail, AiTaskTraceEvent } from '@/types'

const mocks = vi.hoisted(() => ({
  fetchAiTask: vi.fn(),
  fetchAiTaskEvents: vi.fn(),
  fetchLatestAiTask: vi.fn(),
  abortAiExecution: vi.fn(),
  ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
  ElMessageBox: { confirm: vi.fn() },
}))

vi.mock('@/services/ai', () => ({
  fetchAiTask: mocks.fetchAiTask,
  fetchAiTaskEvents: mocks.fetchAiTaskEvents,
  fetchLatestAiTask: mocks.fetchLatestAiTask,
  abortAiExecution: mocks.abortAiExecution,
}))

vi.mock('element-plus', () => ({
  ElMessage: mocks.ElMessage,
  ElMessageBox: mocks.ElMessageBox,
}))

import { useAiExecutionBatch } from './useAiExecutionBatch'

type Batch = ReturnType<typeof useAiExecutionBatch>

function makeTask(overrides: Partial<AiTaskDetail> = {}): AiTaskDetail {
  return {
    taskId: 'task-1',
    executionId: 'exec-1',
    type: 'ui_execution',
    title: '计划批次',
    status: 'running',
    budget: null,
    latestExecution: {
      executionId: 'exec-1',
      seq: 1,
      status: 'running',
      steps: 0,
      budget: null,
      consumed: null,
      plan: null,
      terminateReason: null,
    },
    submittedBy: 'u1',
    tokensIn: 0,
    tokensOut: 0,
    createdAt: '2026-11-30T00:00:00Z',
    terminateReason: null,
    resultMeta: null,
    documentMeta: null,
    proposals: null,
    ...overrides,
  }
}

function progressEvent(step: number, caseTitle: string | null = null): AiTaskTraceEvent {
  return {
    seq: 1,
    eventType: 'status_change',
    summary: '进度',
    detail: {
      kind: 'ui_progress',
      status: 'running',
      nodeId: 'node-1',
      caseSort: 2,
      caseTitle,
      step,
      stepTotal: 5,
      actions: 7,
      actionLimit: 50,
      ok: true,
    },
    createdAt: '2026-11-30T00:00:00Z',
  }
}

function mountBatch(): { batch: Batch; unmount: () => void } {
  const holder = shallowRef<Batch | null>(null)
  const Host = defineComponent({
    setup() {
      holder.value = useAiExecutionBatch({ planId: 'plan-1' })
      return () => h('div')
    },
  })
  const wrapper = mount(Host)
  return { batch: holder.value as Batch, unmount: () => wrapper.unmount() }
}

beforeEach(() => {
  vi.clearAllMocks()
  mocks.fetchAiTaskEvents.mockResolvedValue({ items: [], nextSeq: 0 })
})

describe('useAiExecutionBatch', () => {
  it('加载最近批次并识别进行中状态', async () => {
    mocks.fetchLatestAiTask.mockResolvedValue(makeTask())
    const { batch } = mountBatch()
    await flushPromises()

    expect(batch.hasBatch.value).toBe(true)
    expect(batch.running.value).toBe(true)
    expect(batch.canAbort.value).toBe(true)
  })

  it('ui_progress 事件更新副行文案与百分比', async () => {
    vi.useFakeTimers()
    try {
      mocks.fetchLatestAiTask.mockResolvedValue(makeTask())
      mocks.fetchAiTask.mockResolvedValue(makeTask())
      mocks.fetchAiTaskEvents.mockResolvedValue({ items: [progressEvent(2, '创建订单')], nextSeq: 1 })
      const { batch } = mountBatch()
      await flushPromises()

      await vi.advanceTimersByTimeAsync(2000)
      await flushPromises()

      expect(batch.progressText.value).toBe('用例 3 · 创建订单 · 步骤 2/5 · 已 7 动作')
      expect(batch.percent.value).toBe(40)
    } finally {
      vi.useRealTimers()
    }
  })

  it('标题缺失时进度文案只展示用例序号', async () => {
    vi.useFakeTimers()
    try {
      mocks.fetchLatestAiTask.mockResolvedValue(makeTask())
      mocks.fetchAiTaskEvents.mockResolvedValue({ items: [progressEvent(2)], nextSeq: 1 })
      const { batch } = mountBatch()
      await flushPromises()

      await vi.advanceTimersByTimeAsync(2000)
      await flushPromises()

      expect(batch.progressText.value).toBe('用例 3 · 步骤 2/5 · 已 7 动作')
    } finally {
      vi.useRealTimers()
    }
  })

  it('完成态消费 resultMeta 四色计数', async () => {
    mocks.fetchLatestAiTask.mockResolvedValue(makeTask({
      status: 'closed',
      resultMeta: {
        counts: { pass: 8, fail: 2, block: 1, skipped: 1, untested: 0 },
        caseResults: [],
        budget: { actions: 12, tokens: 100, cost: 1 },
      },
    }))
    const { batch } = mountBatch()
    await flushPromises()

    expect(batch.completed.value).toBe(true)
    expect(batch.counts.value.pass).toBe(8)
    expect(batch.counts.value.skipped).toBe(1)
  })

  it('用户中止识别为已取消，预算耗尽识别为已终止', async () => {
    mocks.fetchLatestAiTask.mockResolvedValue(makeTask({
      status: 'aborted',
      terminateReason: { code: 1000018128, msg: '用户中止' },
    }))
    const canceled = mountBatch()
    await flushPromises()
    expect(canceled.batch.canceled.value).toBe(true)

    mocks.fetchLatestAiTask.mockResolvedValue(makeTask({
      status: 'aborted',
      terminateReason: { code: 1000018132, msg: '预算耗尽' },
    }))
    const terminated = mountBatch()
    await flushPromises()
    expect(terminated.batch.terminated.value).toBe(true)
    expect(terminated.batch.reasonText.value).toBe('预算耗尽')
  })

  it('轮询失败保留上次进度值并自动续拉', async () => {
    vi.useFakeTimers()
    try {
      mocks.fetchLatestAiTask.mockResolvedValue(makeTask())
      mocks.fetchAiTask
        .mockResolvedValueOnce(makeTask())
        .mockRejectedValueOnce(new Error('网络抖动'))
      mocks.fetchAiTaskEvents.mockResolvedValue({ items: [progressEvent(3)], nextSeq: 1 })
      const { batch } = mountBatch()
      await flushPromises()
      await vi.advanceTimersByTimeAsync(2000)
      await flushPromises()
      expect(batch.percent.value).toBe(60)

      await vi.advanceTimersByTimeAsync(2000)
      await flushPromises()

      expect(batch.pollError.value).toBe(true)
      expect(batch.percent.value).toBe(60)
      expect(mocks.fetchAiTask).toHaveBeenCalledTimes(2)
    } finally {
      vi.useRealTimers()
    }
  })

  it('取消走二次确认并提示正在取消', async () => {
    mocks.fetchLatestAiTask.mockResolvedValue(makeTask())
    mocks.ElMessageBox.confirm.mockResolvedValue(true)
    mocks.abortAiExecution.mockResolvedValue(makeTask({
      status: 'aborted',
      terminateReason: { code: 1000018128, msg: '用户中止' },
    }))
    const { batch } = mountBatch()
    await flushPromises()

    await batch.abort()

    expect(mocks.ElMessageBox.confirm).toHaveBeenCalled()
    expect(mocks.ElMessage.success).toHaveBeenCalledWith('正在取消')
    expect(batch.canceled.value).toBe(true)
  })
})
