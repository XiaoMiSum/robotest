// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h, shallowRef } from 'vue'
import { flushPromises, mount } from '@vue/test-utils'
import type { UiActionLog } from '@/types'

const mocks = vi.hoisted(() => ({
  fetchAiActionLogs: vi.fn(),
  fetchUiScreenshotAccess: vi.fn(),
}))

vi.mock('@/services/ai', () => ({
  fetchAiActionLogs: mocks.fetchAiActionLogs,
  fetchUiScreenshotAccess: mocks.fetchUiScreenshotAccess,
}))

import { useUiActionLogs } from './useUiActionLogs'

type Logs = ReturnType<typeof useUiActionLogs>

function makeLog(seq: number, overrides: Partial<UiActionLog> = {}): UiActionLog {
  return {
    id: `log-${seq}`,
    executionId: 'exec-1',
    snapshotNodeId: 'node-1',
    caseSort: 0,
    caseTitle: null,
    phase: 'action',
    seq,
    kind: 'action',
    action: 'click',
    targetRef: 'btn',
    params: null,
    actionText: null,
    reasonCode: null,
    observationDigest: null,
    observation: null,
    screenshotRef: null,
    tokensIn: 0,
    tokensOut: 0,
    createdAt: '2026-11-30T00:00:00Z',
    ...overrides,
  }
}

function mountLogs(): { logs: Logs } {
  const holder = shallowRef<Logs | null>(null)
  const Host = defineComponent({
    setup() {
      holder.value = useUiActionLogs({ taskId: 'task-1', executionId: () => 'exec-1' })
      return () => h('div')
    },
  })
  mount(Host)
  return { logs: holder.value as Logs }
}

beforeEach(() => {
  vi.clearAllMocks()
})

describe('useUiActionLogs', () => {
  it('按执行加载轨迹并透传执行 ID', async () => {
    mocks.fetchAiActionLogs.mockResolvedValue({ list: [makeLog(1)], total: 2 })
    const { logs } = mountLogs()

    await logs.load()
    await flushPromises()

    expect(mocks.fetchAiActionLogs).toHaveBeenCalledWith('task-1', {
      executionId: 'exec-1',
      pageNo: 1,
      pageSize: 100,
    })
    expect(logs.logs.value).toHaveLength(1)
    expect(logs.hasMore.value).toBe(true)
  })

  it('加载失败保留空列表并展示错误', async () => {
    mocks.fetchAiActionLogs.mockRejectedValue(new Error('轨迹服务不可用'))
    const { logs } = mountLogs()

    await logs.load()

    expect(logs.error.value).toBe('轨迹服务不可用')
    expect(logs.logs.value).toEqual([])
    expect(logs.loading.value).toBe(false)
  })

  it('加载更多追加而不覆盖已有轨迹，无更多时不再请求', async () => {
    mocks.fetchAiActionLogs
      .mockResolvedValueOnce({ list: [makeLog(1)], total: 2 })
      .mockResolvedValueOnce({ list: [makeLog(2)], total: 2 })
    const { logs } = mountLogs()
    await logs.load()

    await logs.loadMore()
    expect(logs.logs.value.map((row) => row.seq)).toEqual([1, 2])
    expect(logs.hasMore.value).toBe(false)

    await logs.loadMore()
    expect(mocks.fetchAiActionLogs).toHaveBeenCalledTimes(2)
  })

  it('截图换签按引用缓存，失败时返回 null 供组件回退', async () => {
    mocks.fetchUiScreenshotAccess.mockResolvedValue({ url: 'https://objects.example.com/signed', expiresIn: 900 })
    const { logs } = mountLogs()

    expect(await logs.screenshotUrl('ai-ui/a/b.png')).toBe('https://objects.example.com/signed')
    expect(await logs.screenshotUrl('ai-ui/a/b.png')).toBe('https://objects.example.com/signed')
    expect(mocks.fetchUiScreenshotAccess).toHaveBeenCalledTimes(1)

    mocks.fetchUiScreenshotAccess.mockRejectedValueOnce(new Error('签名失败'))
    expect(await logs.screenshotUrl('ai-ui/a/c.png')).toBeNull()
    expect(logs.screenshotUrls.value['ai-ui/a/c.png']).toBeUndefined()
  })

  it('观察摘要标记截断时在列表顶部提示', async () => {
    mocks.fetchAiActionLogs.mockResolvedValue({
      list: [makeLog(1, { observationDigest: 'sha256:... truncated' })],
      total: 1,
    })
    const { logs } = mountLogs()

    await logs.load()

    expect(logs.truncated.value).toBe(true)
  })
})
