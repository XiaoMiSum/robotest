import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  fetch: vi.fn(),
  save: vi.fn(),
  success: vi.fn(),
  error: vi.fn(),
  warning: vi.fn(),
  confirm: vi.fn(),
}))

vi.mock('element-plus', () => ({
  ElMessage: { success: mocks.success, error: mocks.error, warning: mocks.warning },
  ElMessageBox: { confirm: mocks.confirm },
}))

vi.mock('@/services/project/functional-testing/presetActions', () => ({
  fetchFtPresetActions: mocks.fetch,
  saveFtPresetActions: mocks.save,
}))

import { useFtPresetActions } from './useFtPresetActions'

const validSteps = [{ action: 'navigate', params: { entryName: 'Web端' } }]

describe('useFtPresetActions', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mocks.fetch.mockResolvedValue({ steps: validSteps, updatedAt: '2026-11-28T00:00:00Z' })
    mocks.save.mockResolvedValue(true)
    mocks.success.mockImplementation(() => undefined)
    mocks.error.mockImplementation(() => undefined)
    mocks.warning.mockImplementation(() => undefined)
  })

  it('加载成功填充 committed 与更新时间，失败时保留错误供重试', async () => {
    const state = useFtPresetActions()
    await state.load()
    expect(state.committed.value).toEqual(validSteps)
    expect(state.updatedAt.value).toBe('2026-11-28T00:00:00Z')
    expect(state.error.value).toBe('')

    mocks.fetch.mockRejectedValueOnce(new Error('预置动作加载失败'))
    await state.load()
    expect(state.error.value).toBe('预置动作加载失败')
    expect(state.loading.value).toBe(false)
  })

  it('编辑草稿是副本，取消后不污染已提交序列且退出编辑态', async () => {
    const state = useFtPresetActions()
    await state.load()
    state.beginEdit()
    state.draft.value[0].params!.entryName = '移动端'
    expect(state.committed.value[0].params!.entryName).toBe('Web端')
    expect(state.dirty.value).toBe(true)

    state.cancelEdit()
    expect(state.initialized.value).toBe(false)
    expect(state.draft.value).toEqual([])
    expect(state.dirty.value).toBe(false)
  })

  it('历史 hint 载入时拆成结构化字段，保存前再写回旧契约', async () => {
    mocks.fetch.mockResolvedValueOnce({
      steps: [{ action: 'fill', params: { hint: 'placeholder=用户名', mode: 'text', text: 'admin' } }],
      updatedAt: '2026-11-28T00:00:00Z',
    })
    const state = useFtPresetActions()
    await state.load()
    state.beginEdit()
    expect(state.draft.value[0].params).toMatchObject({
      hintType: 'placeholder',
      hintValue: '用户名',
    })

    await state.save({ entryNames: [], aliases: [] }, true)
    expect(mocks.save).toHaveBeenCalledWith([
      {
        action: 'fill',
        params: { hint: 'placeholder=用户名', mode: 'text', text: 'admin' },
      },
    ])
  })

  it('引用选项不完整时阻止保存，不按残缺列表误判', async () => {
    const state = useFtPresetActions()
    await state.load()
    state.beginEdit()
    expect(await state.save({ entryNames: ['Web端'], aliases: [] }, false)).toBe(false)
    expect(mocks.warning).toHaveBeenCalled()
    expect(mocks.save).not.toHaveBeenCalled()
  })

  it('步骤校验失败时写入行内错误并保留草稿', async () => {
    const state = useFtPresetActions()
    await state.load()
    state.beginEdit()
    state.draft.value = [{ action: 'navigate', params: { entryName: '幽灵' } }]
    expect(await state.save({ entryNames: ['Web端'], aliases: [] }, true)).toBe(false)
    expect(state.issues.value[0].msg).toContain('入口引用「幽灵」不存在')
    expect(state.draft.value).toHaveLength(1)
    expect(mocks.save).not.toHaveBeenCalled()
  })

  it('保存成功更新 committed 与更新时间，失败保留草稿', async () => {
    const state = useFtPresetActions()
    await state.load()
    state.beginEdit()
    expect(await state.save({ entryNames: ['Web端'], aliases: [] }, true)).toBe(true)
    expect(state.committed.value).toEqual(validSteps)
    expect(state.dirty.value).toBe(false)
    expect(state.updatedAt.value).not.toBe('2026-11-28T00:00:00Z')

    state.beginEdit()
    state.draft.value = []
    mocks.save.mockRejectedValueOnce(new Error('保存失败'))
    expect(await state.save({ entryNames: [], aliases: [] }, true)).toBe(false)
    expect(state.draft.value).toEqual([])
    expect(mocks.error).toHaveBeenCalledWith('保存失败')
  })

  it('仅编辑态且有改动时离开确认生效', async () => {
    const state = useFtPresetActions()
    await state.load()
    expect(await state.confirmLeave()).toBe(true)
    expect(mocks.confirm).not.toHaveBeenCalled()

    state.beginEdit()
    expect(state.dirty.value).toBe(false)
    state.draft.value = []
    expect(state.dirty.value).toBe(true)
    mocks.confirm.mockResolvedValueOnce(undefined)
    expect(await state.confirmLeave()).toBe(true)
  })
})
