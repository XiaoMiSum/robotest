import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  list: vi.fn(),
  detail: vi.fn(),
  create: vi.fn(),
  update: vi.fn(),
  remove: vi.fn(),
  setDefault: vi.fn(),
  testConnection: vi.fn(),
  success: vi.fn(),
  error: vi.fn(),
  warning: vi.fn(),
  confirm: vi.fn(),
}))

vi.mock('element-plus', () => ({
  ElMessage: { success: mocks.success, error: mocks.error, warning: mocks.warning },
  ElMessageBox: { confirm: mocks.confirm },
}))

vi.mock('@/services/project/functional-testing/environment', () => ({
  fetchFtEnvironments: mocks.list,
  fetchFtEnvironment: mocks.detail,
  createFtEnvironment: mocks.create,
  updateFtEnvironment: mocks.update,
  deleteFtEnvironment: mocks.remove,
  setFtEnvironmentDefault: mocks.setDefault,
  testFtEnvironmentConnection: mocks.testConnection,
}))

import { useFtEnvironmentPage } from './useFtEnvironmentPage'

function listItem(id: string, name: string, isDefault = false) {
  return { id, name, isDefault }
}

function detail(id = 'env-1', name = 'staging', alias = '管理员') {
  return {
    id,
    name,
    description: '',
    isDefault: false,
    entryUrls: [{ name: 'Web端', url: 'https://example.com' }],
    accounts: [
      { username: 'admin', alias, role: 'admin', note: '', passwordSet: true },
    ],
    dataState: '',
    tips: '',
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

describe('useFtEnvironmentPage', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mocks.list.mockResolvedValue([listItem('env-1', 'staging'), listItem('env-2', 'dev')])
    mocks.detail.mockImplementation(async (id: string) => detail(id))
    mocks.create.mockImplementation(async (payload: { name: string }) => detail('env-new', payload.name))
    mocks.update.mockImplementation(async (id: string) => detail(id))
    mocks.remove.mockResolvedValue(true)
    mocks.setDefault.mockResolvedValue(true)
    mocks.testConnection.mockResolvedValue({
      success: true,
      total: 1,
      reachable: 1,
      durationMs: 12,
      items: [
        { name: 'Web端', url: 'https://example.com', success: true, statusCode: 200, durationMs: 12, message: '连接成功' },
      ],
    })
    mocks.success.mockImplementation(() => undefined)
    mocks.error.mockImplementation(() => undefined)
    mocks.confirm.mockResolvedValue(undefined)
  })

  it('列表失败保留错误与空列表，不伪装成空态', async () => {
    const state = useFtEnvironmentPage()
    mocks.list.mockRejectedValueOnce(new Error('环境列表加载失败'))
    await state.loadList()
    expect(state.list.value).toEqual([])
    expect(state.listError.value).toBe('环境列表加载失败')
    expect(mocks.error).toHaveBeenCalled()
  })

  it('选中环境加载详情并填充草稿，未保存切换可取消', async () => {
    const state = useFtEnvironmentPage()
    await state.loadList()
    expect(await state.selectEnvironment('env-1')).toBe(true)
    expect(state.draft.value.name).toBe('staging')
    expect(state.draft.value.accounts[0].passwordSet).toBe(true)

    state.markDirty()
    mocks.confirm.mockRejectedValueOnce('cancel')
    expect(await state.selectEnvironment('env-2')).toBe(false)
    expect(state.selectedId.value).toBe('env-1')
  })

  it('新建与复制种子：复制账号按新账号重填密码', async () => {
    const state = useFtEnvironmentPage()
    await state.loadList()
    await state.selectEnvironment('env-1')
    expect(await state.startCreate()).toBe(true)
    expect(state.draft.value.name).toBe('')

    await state.selectEnvironment('env-1')
    expect(await state.startCopy()).toBe(true)
    expect(state.isNew.value).toBe(true)
    expect(state.draft.value.name).toBe('')
    expect(state.draft.value.accounts[0]).toMatchObject({ passwordSet: false, password: '' })
  })

  it('新建态取消回到原选中环境，无原环境时回到空态', async () => {
    const state = useFtEnvironmentPage()
    await state.loadList()
    await state.selectEnvironment('env-1')
    await state.startCreate()
    expect(state.isNew.value).toBe(true)
    await state.cancelCreate()
    expect(state.selectedId.value).toBe('env-1')
    expect(state.draft.value.name).toBe('staging')

    const empty = useFtEnvironmentPage()
    await empty.loadList()
    await empty.startCreate()
    await empty.cancelCreate()
    expect(empty.isNew.value).toBe(false)
    expect(empty.draft.value.name).toBe('')
  })

  it('保存时省略既有账号 password，成功后刷新列表并通知缓存失效', async () => {
    const changed = vi.fn()
    const state = useFtEnvironmentPage({ onEnvironmentChanged: changed })
    await state.loadList()
    await state.selectEnvironment('env-1')
    state.markDirty()
    expect(await state.save()).toBe(true)

    const payload = mocks.update.mock.calls[0][1] as { accounts: Array<Record<string, unknown>> }
    expect(payload.accounts[0]).not.toHaveProperty('password')
    expect(changed).toHaveBeenCalledTimes(1)
    expect(state.dirty.value).toBe(false)
  })

  it('服务端拒绝时保留草稿并按错误码定位分组', async () => {
    const state = useFtEnvironmentPage()
    await state.loadList()
    await state.selectEnvironment('env-1')
    state.markDirty()
    const failure = new Error('入口 URL 不合法') as Error & { code: number }
    failure.code = 1000011032
    mocks.update.mockRejectedValueOnce(failure)
    expect(await state.save()).toBe(false)
    expect(state.highlightGroup.value).toBe('entries')
    expect(state.draft.value.name).toBe('staging')
  })

  it('设默认需要二次确认，取消时不调用接口', async () => {
    const state = useFtEnvironmentPage()
    await state.loadList()
    mocks.confirm.mockRejectedValueOnce('cancel')
    expect(await state.setDefault('env-2')).toBe(false)
    expect(mocks.setDefault).not.toHaveBeenCalled()
  })

  it('设默认与删除均触发缓存失效，删除确认可取消', async () => {
    const changed = vi.fn()
    const state = useFtEnvironmentPage({ onEnvironmentChanged: changed })
    await state.loadList()
    await state.selectEnvironment('env-1')
    expect(await state.setDefault('env-2')).toBe(true)

    mocks.confirm.mockRejectedValueOnce('cancel')
    expect(await state.remove()).toBe(false)
    expect(mocks.remove).not.toHaveBeenCalled()

    expect(await state.remove()).toBe(true)
    expect(mocks.remove).toHaveBeenCalledWith('env-1')
    expect(changed).toHaveBeenCalledTimes(2)
  })

  it('测试连接仅探测当前已保存环境，成功汇总入口数与耗时', async () => {
    const state = useFtEnvironmentPage()
    await state.loadList()
    await state.selectEnvironment('env-1')
    expect(await state.testConnection()).toBe(true)
    expect(mocks.testConnection).toHaveBeenCalledWith('env-1')
    expect(mocks.success).toHaveBeenCalledWith('连接成功：1/1 个入口可访问（耗时 12ms）')
    expect(state.testing.value).toBe(false)
  })

  it('测试连接存在失败入口时提示首个失败项，新建态不调用', async () => {
    const state = useFtEnvironmentPage()
    await state.loadList()
    await state.selectEnvironment('env-1')
    mocks.testConnection.mockResolvedValueOnce({
      success: false,
      total: 2,
      reachable: 1,
      durationMs: 20,
      items: [
        { name: 'Web端', url: 'https://ok.example.com', success: true, statusCode: 200, durationMs: 8, message: '连接成功' },
        { name: '管理后台', url: 'https://bad.example.com', success: false, statusCode: null, durationMs: 12, message: 'Connection refused' },
      ],
    })
    expect(await state.testConnection()).toBe(false)
    expect(mocks.error).toHaveBeenCalledWith('连接失败：管理后台 Connection refused')

    await state.startCreate()
    expect(await state.testConnection()).toBe(false)
    expect(mocks.testConnection).toHaveBeenCalledTimes(1)
  })

  it('离开确认只在脏数据时触发', async () => {
    const state = useFtEnvironmentPage()
    expect(await state.confirmLeave()).toBe(true)
    expect(mocks.confirm).not.toHaveBeenCalled()
    state.markDirty()
    mocks.confirm.mockRejectedValueOnce('cancel')
    expect(await state.confirmLeave()).toBe(false)
  })
})
