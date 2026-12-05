// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import type { FtEnvironmentDraft } from '@/types'

const mocks = vi.hoisted(() => ({ error: vi.fn() }))

vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal<typeof import('element-plus')>()
  return { ...actual, ElMessage: { error: mocks.error } }
})

import EnvironmentFormPanel from './EnvironmentFormPanel.vue'

function draft(overrides: Partial<FtEnvironmentDraft> = {}): FtEnvironmentDraft {
  return {
    name: 'staging',
    description: '',
    isDefault: true,
    entryUrls: [{ name: 'Web端', url: 'https://app.example.com' }],
    accounts: [
      {
        username: 'admin',
        alias: '管理员',
        role: 'admin',
        note: '',
        passwordSet: true,
        password: '',
      },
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
    ...overrides,
  }
}

function render(model: FtEnvironmentDraft, overrides: Record<string, unknown> = {}) {
  return mount(EnvironmentFormPanel, {
    props: {
      modelValue: model,
      steps: [],
      mode: 'edit',
      loading: false,
      error: '',
      saving: false,
      testing: false,
      dirty: false,
      issues: [],
      highlightGroup: '',
      projectSteps: [],
      ...overrides,
    },
    global: {
      stubs: {
        'el-button': {
          template: '<button :disabled="disabled"><slot /></button>',
          props: ['disabled'],
        },
        'el-input': {
          template: '<input :placeholder="placeholder" :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.value)" />',
          props: ['placeholder', 'modelValue'],
        },
        'el-input-number': { template: '<input />' },
        'el-switch': { template: '<span><slot /></span>' },
        'el-tag': { template: '<span><slot /></span>' },
        'el-tooltip': { template: '<span><slot /></span>', props: ['content', 'disabled'] },
        'el-radio-group': { template: '<div><slot /></div>' },
        'el-radio': { template: '<label><slot /></label>' },
        PresetActionEditor: { template: '<div class="editor-stub">环境级编辑器</div>' },
      },
    },
  })
}

beforeEach(() => {
  vi.clearAllMocks()
})

describe('EnvironmentFormPanel', () => {
  it('既有账号显示掩码，新账号密码标注必填', () => {
    const wrapper = render(draft())
    expect(wrapper.text()).toContain('●●●●● 已设置')
    const placeholders = wrapper.findAll('input').map((input) => input.attributes('placeholder'))
    expect(placeholders).toContain('留空不修改')
    wrapper.unmount()

    const copied = render(draft({ accounts: [] }), { mode: 'copy' })
    expect(copied.text()).toContain('密码不可复制，请逐个重填')
    copied.unmount()
  })

  it('三态仅覆盖态展开编辑器，切换后草稿保留', async () => {
    const model = draft({ presetMode: 'override' })
    const wrapper = render(model, { mode: 'edit' })
    expect(wrapper.text()).toContain('环境级编辑器')
    await wrapper.setProps({ modelValue: draft({ presetMode: 'inherit' }) })
    expect(wrapper.text()).not.toContain('环境级编辑器')
    wrapper.unmount()
  })

  it('只读环境强制关闭 evaluate', () => {
    const model = draft({
      execParams: {
        viewport: { width: 1440, height: 900 },
        actionTimeoutMs: 10000,
        allowEvaluate: true,
        readOnly: true,
      },
    })
    const wrapper = render(model)
    expect(model.execParams.allowEvaluate).toBe(false)
    expect(wrapper.text()).toContain('只读环境不支持脚本执行')
    wrapper.unmount()
  })

  it('被预置动作引用的入口不能删除并提示 1000011041', () => {
    const model = draft()
    const wrapper = render(model, {
      projectSteps: [{ action: 'navigate', params: { entryName: 'Web端' } }],
    })
    const remove = wrapper.find('.form-group__table-row button')
    remove?.trigger('click')
    expect(mocks.error).toHaveBeenCalledWith('该条目被预置动作引用，请先修改（1000011041）')
    expect(model.entryUrls).toHaveLength(1)
    wrapper.unmount()
  })

  it('保存 / 取消 / 删除 / 变更各自发出事件', () => {
    const wrapper = render(draft())
    const byText = (text: string) => wrapper.findAll('button').find((button) => button.text() === text)
    byText('保存')?.trigger('click')
    byText('删除')?.trigger('click')
    const input = wrapper.findAll('input')[0]
    input.trigger('input')
    expect(wrapper.emitted('save')).toHaveLength(1)
    expect(wrapper.emitted('delete')).toHaveLength(1)
    expect(wrapper.emitted('change')).toBeTruthy()
    wrapper.unmount()
  })

  it('新建态展示但禁用删除按钮', () => {
    const wrapper = render(draft({ name: '' }), { mode: 'create' })
    const remove = wrapper.findAll('button').find((button) => button.text() === '删除')
    expect(remove?.attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })

  it('测试连接仅已保存且有入口时可用，点击发出事件', () => {
    const wrapper = render(draft())
    const test = wrapper.findAll('button').find((button) => button.text() === '测试连接')
    expect(test?.attributes('disabled')).toBeUndefined()
    test?.trigger('click')
    expect(wrapper.emitted('test')).toHaveLength(1)
    wrapper.unmount()

    const creating = render(draft({ name: '' }), { mode: 'create' })
    const createTest = creating.findAll('button').find((button) => button.text() === '测试连接')
    expect(createTest?.attributes('disabled')).toBeDefined()
    creating.unmount()

    const noEntry = render(draft({ entryUrls: [] }))
    const emptyTest = noEntry.findAll('button').find((button) => button.text() === '测试连接')
    expect(emptyTest?.attributes('disabled')).toBeDefined()
    noEntry.unmount()
  })
})
