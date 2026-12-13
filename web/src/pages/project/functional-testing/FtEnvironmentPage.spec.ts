// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import FtEnvironmentPage from './FtEnvironmentPage.vue'
import type { FtEnvironmentDetail, FtEnvironmentDraft } from '@/types'

const mocks = vi.hoisted(() => ({
  route: { query: {} as Record<string, string> },
  replace: vi.fn(),
  list: vi.fn(),
  detail: vi.fn(),
  create: vi.fn(),
  update: vi.fn(),
  remove: vi.fn(),
  setDefault: vi.fn(),
  testConnection: vi.fn(),
  presetFetch: vi.fn(),
  presetSave: vi.fn(),
  success: vi.fn(),
  error: vi.fn(),
  warning: vi.fn(),
  confirm: vi.fn(),
}))

vi.mock('vue-router', () => ({
  useRoute: () => mocks.route,
  useRouter: () => ({ replace: mocks.replace }),
}))

vi.mock('element-plus', () => ({
  ElMessage: { success: mocks.success, error: mocks.error, warning: mocks.warning },
  ElMessageBox: { confirm: mocks.confirm },
}))

vi.mock('@/stores/auth', () => ({
  useAuthStore: () => ({ activeProjectId: 'project-1' }),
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

vi.mock('@/services/project/functional-testing/presetActions', () => ({
  fetchFtPresetActions: mocks.presetFetch,
  saveFtPresetActions: mocks.presetSave,
}))

function listItem(id: string, name: string, isDefault = false) {
  return { id, name, isDefault, entryCount: 1, accountCount: 1, presetMode: 'inherit' }
}

function detail(id = 'env-1', name = 'staging'): FtEnvironmentDetail {
  return {
    id,
    name,
    description: '',
    isDefault: false,
    entryUrls: [{ name: 'Web端', url: 'https://example.com' }],
    accounts: [{ username: 'admin', alias: '管理员', role: 'admin', note: '', passwordSet: true }],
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

function render() {
  return mount(FtEnvironmentPage, {
    global: {
      stubs: {
        EnvironmentOverview: true,
        EnvironmentEditor: true,
        ProjectPresetEditor: true,
        ElButton: true,
        ElTag: true,
        ElTooltip: true,
        ElSkeleton: true,
      },
    },
  })
}

async function mountPage(query: Record<string, string> = {}) {
  mocks.route.query = { tab: 'ft-environments', ...query }
  const wrapper = render()
  await flushPromises()
  return wrapper
}

describe('FtEnvironmentPage', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mocks.route.query = {}
    mocks.replace.mockImplementation(async ({ query }: { query: Record<string, string> }) => {
      mocks.route.query = query
    })
    mocks.list.mockResolvedValue([listItem('env-1', 'staging', true), listItem('env-2', 'dev')])
    mocks.detail.mockImplementation(async (id: string) => detail(id, id === 'env-2' ? 'dev' : 'staging'))
    mocks.create.mockImplementation(async (payload: { name: string }) => detail('env-new', payload.name))
    mocks.update.mockImplementation(async (id: string) => detail(id))
    mocks.remove.mockResolvedValue(true)
    mocks.setDefault.mockResolvedValue(true)
    mocks.testConnection.mockResolvedValue({
      success: true,
      total: 1,
      reachable: 1,
      durationMs: 12,
      items: [],
    })
    mocks.presetFetch.mockResolvedValue({ steps: [], updatedAt: '2026-12-11T10:20:00Z' })
    mocks.presetSave.mockResolvedValue(true)
    mocks.success.mockImplementation(() => undefined)
    mocks.error.mockImplementation(() => undefined)
    mocks.warning.mockImplementation(() => undefined)
    mocks.confirm.mockResolvedValue(undefined)
  })

  it('总览形态加载环境与项目默认流程，不预选环境', async () => {
    const wrapper = await mountPage()
    expect(wrapper.findComponent({ name: 'EnvironmentOverview' }).exists()).toBe(true)
    expect(mocks.list).toHaveBeenCalled()
    expect(mocks.presetFetch).toHaveBeenCalled()
    expect(mocks.detail).not.toHaveBeenCalled()
  })

  it('直链 id 进入详情，复制直链带入源环境并停在向导第一步', async () => {
    await mountPage({ id: 'env-1' })
    expect(mocks.detail).toHaveBeenCalledWith('env-1')

    const copy = await mountPage({ mode: 'copy', sourceId: 'env-2' })
    const editor = copy.findComponent({ name: 'EnvironmentEditor' })
    expect(editor.props('mode')).toBe('copy')
    expect(editor.props('copySourceName')).toBe('dev')
    expect(editor.props('wizardStep')).toBe(1)
  })

  it('复制 inherit 环境时把项目默认步骤带入向导草稿', async () => {
    mocks.presetFetch.mockResolvedValue({
      steps: [{ action: 'navigate', params: { entryName: 'Web端' } }],
      updatedAt: '2026-12-11T10:20:00Z',
    })
    const wrapper = await mountPage({ mode: 'copy', sourceId: 'env-2' })
    const editor = wrapper.findComponent({ name: 'EnvironmentEditor' })
    expect(editor.props('steps')).toEqual([{ action: 'navigate', params: { entryName: 'Web端' } }])
  })

  it('卡片操作切换到新建 / 编辑 / 复制 query', async () => {
    const wrapper = await mountPage()
    const overview = wrapper.findComponent({ name: 'EnvironmentOverview' })

    overview.vm.$emit('create')
    await flushPromises()
    expect(mocks.replace).toHaveBeenLastCalledWith({
      query: { tab: 'ft-environments', mode: 'new' },
    })

    overview.vm.$emit('edit', 'env-2')
    await flushPromises()
    expect(mocks.detail).toHaveBeenCalledWith('env-2')
    expect(mocks.replace).toHaveBeenLastCalledWith({
      query: { tab: 'ft-environments', id: 'env-2' },
    })

    overview.vm.$emit('copy', 'env-2')
    await flushPromises()
    expect(mocks.replace).toHaveBeenLastCalledWith({
      query: { tab: 'ft-environments', mode: 'copy', sourceId: 'env-2' },
    })
  })

  it('卡片设默认 / 删除 / 测试连接透传目标环境', async () => {
    const wrapper = await mountPage()
    const overview = wrapper.findComponent({ name: 'EnvironmentOverview' })

    overview.vm.$emit('set-default', 'env-2')
    await flushPromises()
    expect(mocks.setDefault).toHaveBeenCalledWith('env-2')

    overview.vm.$emit('test', 'env-1')
    await flushPromises()
    expect(mocks.testConnection).toHaveBeenCalledWith('env-1')

    overview.vm.$emit('delete', 'env-2')
    await flushPromises()
    expect(mocks.remove).toHaveBeenCalledWith('env-2')
    expect(mocks.replace).toHaveBeenLastCalledWith({ query: { tab: 'ft-environments' } })
  })

  it('总览编辑默认流程时聚合引用并进入项目预置页', async () => {
    const wrapper = await mountPage()
    wrapper.findComponent({ name: 'EnvironmentOverview' }).vm.$emit('edit-preset')
    await flushPromises()

    expect(mocks.detail).toHaveBeenCalledWith('env-1')
    expect(mocks.detail).toHaveBeenCalledWith('env-2')
    expect(mocks.replace).toHaveBeenLastCalledWith({
      query: { tab: 'ft-environments', view: 'project-preset' },
    })
  })

  it('向导首步名称为空不前进，填写后进入第二步', async () => {
    const wrapper = await mountPage({ mode: 'new' })
    const editor = wrapper.findComponent({ name: 'EnvironmentEditor' })
    expect(editor.props('wizardStep')).toBe(1)

    editor.vm.$emit('next')
    await flushPromises()
    expect(mocks.error).toHaveBeenCalledWith('环境名称必填')
    expect(editor.props('wizardStep')).toBe(1)

    const draft = editor.props('modelValue') as FtEnvironmentDraft
    editor.vm.$emit('update:modelValue', { ...draft, name: '新环境' })
    await flushPromises()
    editor.vm.$emit('next')
    await flushPromises()
    expect(editor.props('wizardStep')).toBe(2)
  })

  it('向导第三步保存后回到详情 query', async () => {
    const wrapper = await mountPage({ mode: 'new' })
    const editor = wrapper.findComponent({ name: 'EnvironmentEditor' })
    const draft = editor.props('modelValue') as FtEnvironmentDraft
    editor.vm.$emit('update:modelValue', { ...draft, name: '新环境' })
    await flushPromises()

    editor.vm.$emit('prev')
    editor.vm.$emit('next')
    await flushPromises()
    editor.vm.$emit('next')
    await flushPromises()
    editor.vm.$emit('next')
    await flushPromises()

    expect(mocks.create).toHaveBeenCalled()
    expect(mocks.replace).toHaveBeenLastCalledWith({
      query: { tab: 'ft-environments', id: 'env-new' },
    })
  })

  it('详情删除与返回列表均同步 query', async () => {
    const wrapper = await mountPage({ id: 'env-1' })
    const editor = wrapper.findComponent({ name: 'EnvironmentEditor' })

    editor.vm.$emit('delete')
    await flushPromises()
    expect(mocks.remove).toHaveBeenCalledWith('env-1')
    expect(mocks.replace).toHaveBeenLastCalledWith({ query: { tab: 'ft-environments' } })
  })

  it('保存项目默认流程成功后返回总览', async () => {
    const wrapper = await mountPage({ view: 'project-preset' })
    const editor = wrapper.findComponent({ name: 'ProjectPresetEditor' })
    editor.vm.$emit('update:modelValue', [{ action: 'navigate', params: { entryName: 'Web端' } }])
    await flushPromises()
    editor.vm.$emit('save')
    await flushPromises()

    expect(mocks.presetSave).toHaveBeenCalledWith([
      { action: 'navigate', params: { entryName: 'Web端' } },
    ])
    expect(mocks.replace).toHaveBeenLastCalledWith({ query: { tab: 'ft-environments' } })
  })

  it('项目默认流程加载失败时展示错误并支持重试', async () => {
    mocks.presetFetch.mockRejectedValueOnce(new Error('加载失败'))
    const wrapper = await mountPage({ view: 'project-preset' })
    const editor = wrapper.findComponent({ name: 'ProjectPresetEditor' })
    expect(editor.props('error')).toBe('加载失败')

    mocks.presetFetch.mockResolvedValueOnce({ steps: [], updatedAt: null })
    editor.vm.$emit('retry')
    await flushPromises()
    expect(editor.props('error')).toBe('')
  })

  it('离开确认合并环境与项目默认流程脏状态', async () => {
    const wrapper = await mountPage({ id: 'env-1' })
    const page = wrapper.vm as unknown as { confirmLeave: () => Promise<boolean> }
    expect(await page.confirmLeave()).toBe(true)

    wrapper.findComponent({ name: 'EnvironmentEditor' }).vm.$emit('change')
    mocks.confirm.mockRejectedValueOnce('cancel')
    expect(await page.confirmLeave()).toBe(false)
  })
})
