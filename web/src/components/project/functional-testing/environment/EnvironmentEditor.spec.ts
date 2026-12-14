// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { ref } from 'vue'
import EnvironmentEditor from './EnvironmentEditor.vue'
import type { FtEnvironmentDraft, FtPresetActionDTO } from '@/types'

const mocks = vi.hoisted(() => ({
  warning: vi.fn(),
  confirm: vi.fn(),
}))

vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal<typeof import('element-plus')>()
  return {
    ...actual,
    ElMessage: { ...actual.ElMessage, warning: mocks.warning },
    ElMessageBox: { ...actual.ElMessageBox, confirm: mocks.confirm },
  }
})

function makeDraft(overrides: Partial<FtEnvironmentDraft> = {}): FtEnvironmentDraft {
  return {
    name: 'staging',
    description: '预发环境',
    isDefault: false,
    entryUrl: 'https://example.com',
    account: { username: 'admin', role: '管理员', note: '', passwordSet: true, password: '' },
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
    ...overrides,
  }
}

function mountEditor(
  options: {
    draft?: FtEnvironmentDraft
    steps?: FtPresetActionDTO[]
    props?: Record<string, unknown>
  } = {},
) {
  const draft = ref(options.draft ?? makeDraft())
  const steps = ref(options.steps ?? [])
  const wrapper = mount(EnvironmentEditor, {
    props: {
      mode: 'edit',
      wizardStep: 3,
      loading: false,
      error: '',
      saving: false,
      dirty: false,
      issues: [],
      highlightGroup: '',
      projectSteps: [],
      copySourceName: '',
      modelValue: draft.value,
      steps: steps.value,
      'onUpdate:modelValue': (value: FtEnvironmentDraft) => {
        draft.value = value
        void wrapper.setProps({ modelValue: value })
      },
      'onUpdate:steps': (value: FtPresetActionDTO[]) => {
        steps.value = value
        void wrapper.setProps({ steps: value })
      },
      ...options.props,
    },
    global: { plugins: [ElementPlus] },
  })
  return { wrapper, draft, steps }
}

function buttonByText(wrapper: VueWrapper, text: string) {
  const target = wrapper.findAll('button').find((button) => button.text().trim() === text)
  if (!target) throw new Error(`未找到按钮：${text}`)
  return target
}

describe('EnvironmentEditor', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mocks.confirm.mockResolvedValue(undefined)
  })

  it('详情模式渲染全部配置区块与侧栏概览', async () => {
    const { wrapper } = mountEditor()
    const text = wrapper.text()
    expect(text).toContain('staging')
    for (const title of ['基本信息', '入口与账号', '初始化流程', '执行参数']) {
      expect(text).toContain(title)
    }
    expect(text).toContain('已保存')
    expect(text).toContain('项目默认')
    expect(text).not.toContain('测试连接')
    expect(wrapper.text()).not.toContain('1. 基本信息')
    const back = buttonByText(wrapper, '← 返回列表')
    expect(back.classes()).toContain('is-link')
    await back.trigger('click')
    expect(wrapper.emitted('back')).toHaveLength(1)
  })

  it('切换为自定义时从项目默认复制步骤并提示', async () => {
    const { wrapper, draft, steps } = mountEditor({
      props: { projectSteps: [{ action: 'navigate', params: {} }] },
    })
    await wrapper
      .findAll('button')
      .find((button) => button.text().includes('使用本环境自己的流程'))
      ?.trigger('click')
    expect(draft.value.presetMode).toBe('override')
    expect(steps.value).toHaveLength(1)
    expect(wrapper.text()).toContain('已从项目默认复制 1 步，可修改或清空。')
    expect(wrapper.emitted('change')).toHaveLength(1)
  })

  it('切换为不使用流程不会复制项目默认步骤', async () => {
    const { wrapper, draft, steps } = mountEditor({
      props: { projectSteps: [{ action: 'navigate', params: {} }] },
    })
    await wrapper
      .findAll('button')
      .find((button) => button.text().includes('不使用初始化流程'))
      ?.trigger('click')
    expect(draft.value.presetMode).toBe('disabled')
    expect(steps.value).toEqual([])
  })

  it('override 空序列展示清空提示，inherit 缺少入口在卡片告警', () => {
    const override = mountEditor({ draft: makeDraft({ presetMode: 'override' }) })
    expect(override.wrapper.text()).toContain('从项目默认复制后可按需修改。')

    const inherit = mountEditor({
      draft: makeDraft({ entryUrl: '' }),
      props: {
        projectSteps: [{ action: 'navigate', params: {} }],
      },
    })
    expect(inherit.wrapper.text()).toContain('本环境缺少：入口 URL')
  })

  it('清除账号需二次确认，确认后草稿账号置空', async () => {
    const { wrapper, draft } = mountEditor()
    await buttonByText(wrapper, '清除账号').trigger('click')
    expect(mocks.confirm).toHaveBeenCalled()
    expect(draft.value.account).toBeNull()
    expect(wrapper.emitted('change')).toHaveLength(1)
  })

  it('清除账号取消时保留账号', async () => {
    const { wrapper, draft } = mountEditor()
    mocks.confirm.mockRejectedValueOnce('cancel')
    await buttonByText(wrapper, '清除账号').trigger('click')
    expect(draft.value.account).not.toBeNull()
  })

  it('未配置账号时可重新配置', async () => {
    const { wrapper, draft } = mountEditor({ draft: makeDraft({ account: null }) })
    expect(wrapper.text()).toContain('未配置测试账号')
    await buttonByText(wrapper, '配置账号').trigger('click')
    expect(draft.value.account).toEqual({
      username: '',
      role: '',
      note: '',
      passwordSet: false,
      password: '',
    })
  })

  it('只读环境强制关闭 JS 执行', () => {
    const { draft } = mountEditor({
      draft: makeDraft({
        execParams: {
          viewport: { width: 1440, height: 900 },
          actionTimeoutMs: 10000,
          allowEvaluate: true,
          readOnly: true,
        },
      }),
    })
    expect(draft.value.execParams.allowEvaluate).toBe(false)
  })

  it('详情操作按钮透传保存、删除与复制事件', async () => {
    const { wrapper } = mountEditor()
    await buttonByText(wrapper, '保存环境').trigger('click')
    await buttonByText(wrapper, '删除').trigger('click')
    await buttonByText(wrapper, '复制为新环境').trigger('click')

    expect(wrapper.emitted('save')).toHaveLength(1)
    expect(wrapper.emitted('delete')).toHaveLength(1)
    expect(wrapper.emitted('copy')).toHaveLength(1)
  })

  it('向导按步骤只展示对应区块，并透传取消、上一步、下一步', async () => {
    const stepOne = mountEditor({ props: { mode: 'create', wizardStep: 1 } })
    expect(stepOne.wrapper.text()).toContain('1. 基本信息')
    expect(stepOne.wrapper.text()).toContain('基本信息')
    expect(stepOne.wrapper.text()).not.toContain('入口 URL')
    await buttonByText(stepOne.wrapper, '取消').trigger('click')
    await buttonByText(stepOne.wrapper, '下一步').trigger('click')
    expect(stepOne.wrapper.emitted('cancel')).toHaveLength(1)
    expect(stepOne.wrapper.emitted('next')).toHaveLength(1)

    const stepTwo = mountEditor({ props: { mode: 'create', wizardStep: 2 } })
    expect(stepTwo.wrapper.text()).toContain('入口与账号')
    expect(stepTwo.wrapper.text()).not.toContain('浏览器视口')
    await buttonByText(stepTwo.wrapper, '上一步').trigger('click')
    expect(stepTwo.wrapper.emitted('prev')).toHaveLength(1)

    const stepThree = mountEditor({ props: { mode: 'copy', wizardStep: 3, copySourceName: 'dev' } })
    expect(stepThree.wrapper.text()).toContain('复制环境 · dev')
    const text = stepThree.wrapper.text()
    for (const title of ['初始化流程', '执行参数', '确认配置']) {
      expect(text).toContain(title)
    }
    expect(text).toContain('staging')
    expect(text).toContain('https://example.com')
    expect(text).toContain('使用项目默认流程')
    expect(text).toContain('1440×900')
    await buttonByText(stepThree.wrapper, '保存并创建').trigger('click')
    expect(stepThree.wrapper.emitted('next')).toHaveLength(1)
  })

  it('失败态展示错误与重试，脏状态在标题与侧栏提示', async () => {
    const failed = mountEditor({ props: { error: '详情加载失败' } })
    expect(failed.wrapper.text()).toContain('详情加载失败')
    await buttonByText(failed.wrapper, '重试').trigger('click')
    expect(failed.wrapper.emitted('retry')).toHaveLength(1)

    const dirty = mountEditor({ props: { dirty: true } })
    expect(dirty.wrapper.text()).toContain('有未保存修改')
  })
})
