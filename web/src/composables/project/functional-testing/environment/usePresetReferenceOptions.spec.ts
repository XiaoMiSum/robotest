import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  projectId: null as string | null,
  fetchDetail: vi.fn(),
}))

vi.mock('@/stores/auth', () => ({
  useAuthStore: () => ({
    get activeProjectId() {
      return mocks.projectId
    },
  }),
}))

vi.mock('@/services/project/functional-testing/environment', () => ({
  fetchFtEnvironment: mocks.fetchDetail,
}))

import { usePresetReferenceOptions } from './usePresetReferenceOptions'

function detail(id: string, entry: string, alias: string) {
  return {
    id,
    name: id,
    isDefault: false,
    entryUrls: [{ name: entry, url: 'https://example.com' }],
    accounts: [
      { username: 'u', alias, role: 'r', note: '', passwordSet: true },
      { username: 'u2', alias, role: 'r', note: '', passwordSet: true },
    ],
    presetMode: 'inherit',
    initialActions: [],
    execParams: {
      viewport: { width: 1440, height: 900 },
      actionTimeoutMs: 10000,
      allowEvaluate: false,
      readOnly: false,
    },
  }
}

describe('usePresetReferenceOptions', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mocks.projectId = 'project-1'
    mocks.fetchDetail.mockImplementation(async (id: string) => {
      if (id === 'env-1') return detail(id, 'Web端', '管理员')
      if (id === 'env-2') return detail(id, '移动端', '测试员')
      throw new Error('未找到环境')
    })
  })

  it('首次展开并行拉详情并汇总去重，命中缓存不再请求', async () => {
    const state = usePresetReferenceOptions(() => ['env-1', 'env-2'])
    expect(await state.load()).toBe(true)
    expect(state.entryNames.value).toEqual(['Web端', '移动端'])
    expect(state.aliases.value).toEqual(['管理员', '测试员'])
    expect(state.complete.value).toBe(true)
    expect(mocks.fetchDetail).toHaveBeenCalledTimes(2)

    expect(await state.load()).toBe(true)
    expect(mocks.fetchDetail).toHaveBeenCalledTimes(2)
  })

  it('环境变更后失效，下次加载重新拉取', async () => {
    let ids = ['env-1']
    const state = usePresetReferenceOptions(() => ids)
    await state.load()
    expect(state.entryNames.value).toEqual(['Web端'])
    state.invalidate()
    ids = ['env-1', 'env-2']
    expect(await state.load()).toBe(true)
    expect(state.entryNames.value).toEqual(['Web端', '移动端'])
    expect(mocks.fetchDetail).toHaveBeenCalledTimes(3)
  })

  it('部分失败显示错误且 complete=false，重试成功后可缓存', async () => {
    const state = usePresetReferenceOptions(() => ['env-1', 'env-missing'])
    expect(await state.load()).toBe(false)
    expect(state.failedCount.value).toBe(1)
    expect(state.complete.value).toBe(false)
    expect(state.error.value).toContain('引用选项不完整')

    const retry = usePresetReferenceOptions(() => ['env-1'])
    expect(await retry.load()).toBe(true)
    expect(retry.complete.value).toBe(true)
    expect(retry.error.value).toBe('')
  })

  it('项目切换后旧响应被作废，不写入新项目状态', async () => {
    const state = usePresetReferenceOptions(() => ['env-1'])
    const pending = state.load()
    mocks.projectId = 'project-2'
    state.invalidate()
    await pending

    expect(state.entryNames.value).toEqual([])
    expect(state.complete.value).toBe(false)
    expect(state.loading.value).toBe(false)
  })
})
