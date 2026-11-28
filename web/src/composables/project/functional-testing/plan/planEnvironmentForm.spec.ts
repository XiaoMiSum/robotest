import { flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({ fetchFtEnvironments: vi.fn() }))

vi.mock('@/services/project/functional-testing/environment', () => ({
  fetchFtEnvironments: mocks.fetchFtEnvironments,
}))

import formSource from './planEnvironmentForm.ts?raw'
import {
  environmentHint,
  environmentIdForPayload,
  initialEnvironmentId,
  showEnvironmentCreateEntry,
  usePlanEnvironmentOptions,
} from './planEnvironmentForm'

beforeEach(() => {
  vi.clearAllMocks()
})

describe('planEnvironmentForm', () => {
  it('空选择不写入 environmentId，编辑其他字段不误清关联', () => {
    expect(environmentIdForPayload('')).toBeUndefined()
    expect(environmentIdForPayload('env-1')).toBe('env-1')
  })

  it('表单回显只接受有效绑定，已删除绑定与历史文本都留空待手动选择', () => {
    expect(initialEnvironmentId(null)).toBe('')
    expect(
      initialEnvironmentId({
        environmentId: 'env-1',
        environmentName: 'staging',
        legacyEnvironmentText: null,
      }),
    ).toBe('env-1')
    expect(
      initialEnvironmentId({
        environmentId: 'env-1',
        environmentName: null,
        legacyEnvironmentText: 'UAT',
      }),
    ).toBe('')
    expect(
      initialEnvironmentId({
        environmentId: null,
        environmentName: null,
        legacyEnvironmentText: 'UAT',
      }),
    ).toBe('')
  })

  it('提示覆盖无环境 / 已删除绑定 / 历史文本三种缺口，加载失败不算空态', () => {
    expect(environmentHint(null, false)).toBe('暂无测试环境')
    expect(environmentHint(null, false, true)).toBe('')
    expect(environmentHint(null, true)).toBe('')
    expect(
      environmentHint(
        { environmentId: 'env-1', environmentName: null, legacyEnvironmentText: null },
        true,
      ),
    ).toBe('原绑定环境已删除，请重新选择')
    expect(
      environmentHint(
        { environmentId: null, environmentName: null, legacyEnvironmentText: ' UAT（旧文本） ' },
        true,
      ),
    ).toBe('旧文本值「UAT（旧文本）」不自动匹配环境，请手动绑定')
  })

  it('表单候选锁定功能测试环境服务，防止回归到接口测试环境 mock', () => {
    expect(formSource).toContain("from '@/services/project/functional-testing/environment'")
    expect(formSource).not.toContain("from '@/services/project/api-testing/environment'")
  })

  it('去创建入口只在加载成功且确实为空时出现', () => {
    expect(showEnvironmentCreateEntry(false, '', 0)).toBe(false)
    expect(showEnvironmentCreateEntry(true, '网络错误', 0)).toBe(false)
    expect(showEnvironmentCreateEntry(true, '', 1)).toBe(false)
    expect(showEnvironmentCreateEntry(true, '', 0, true)).toBe(false)
    expect(showEnvironmentCreateEntry(true, '', 0)).toBe(true)
  })

  it('候选项加载失败记录错误与重试态，不伪装成空环境', async () => {
    mocks.fetchFtEnvironments.mockRejectedValueOnce(new Error('网络错误'))
    const { options, loaded, loadError, loadEnvironmentOptions } = usePlanEnvironmentOptions()
    await loadEnvironmentOptions()
    await flushPromises()
    expect(mocks.fetchFtEnvironments).toHaveBeenCalledOnce()
    expect(options.value).toEqual([])
    expect(loaded.value).toBe(true)
    expect(loadError.value).toBe('网络错误')
    expect(showEnvironmentCreateEntry(loaded.value, loadError.value, options.value.length)).toBe(false)
  })

  it('候选项加载成功映射为 id/name', async () => {
    mocks.fetchFtEnvironments.mockResolvedValueOnce([{ id: 'env-2', name: 'production' }])
    const { options, loadEnvironmentOptions } = usePlanEnvironmentOptions()
    await loadEnvironmentOptions()
    await flushPromises()
    expect(mocks.fetchFtEnvironments).toHaveBeenCalledOnce()
    expect(options.value).toEqual([{ id: 'env-2', name: 'production' }])
  })
})
