// @vitest-environment jsdom
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import ProjectPresetBar from './ProjectPresetBar.vue'

function render(overrides: Record<string, unknown> = {}) {
  return mount(ProjectPresetBar, {
    props: {
      modelValue: [{ action: 'navigate', params: { entryName: 'Web端' } }],
      count: 1,
      loading: false,
      error: '',
      expanded: false,
      saving: false,
      issues: [],
      referenceError: '',
      referenceLoading: false,
      referenceComplete: true,
      entryNames: ['Web端'],
      aliases: ['管理员'],
      ...overrides,
    },
    global: {
      stubs: {
        'el-button': { template: '<button :disabled="disabled"><slot /></button>', props: ['disabled'] },
        'el-skeleton': { template: '<div />' },
        PresetActionEditor: { template: '<div class="editor-stub"><slot /></div>' },
      },
    },
  })
}

describe('ProjectPresetBar', () => {
  it('加载失败时显示独立错误条与重试，不阻塞编辑入口之外的区域', () => {
    const wrapper = render({ error: '预置动作加载失败' })
    expect(wrapper.text()).toContain('预置动作加载失败，环境表单其余部分仍可操作')
    const buttons = wrapper.findAll('button')
    buttons[0].trigger('click')
    expect(wrapper.emitted('retry')).toHaveLength(1)
    wrapper.unmount()
  })

  it('默认显示步数与编辑入口', () => {
    const wrapper = render()
    expect(wrapper.text()).toContain('1 步')
    expect(wrapper.text()).toContain('编辑')
    wrapper.unmount()
  })

  it('展开后引用选项不完整时禁用完成并展示重试', () => {
    const wrapper = render({
      expanded: true,
      referenceComplete: false,
      referenceError: '1 个环境详情加载失败，引用选项不完整，请重试',
    })
    expect(wrapper.text()).toContain('引用选项不完整')
    const done = wrapper.findAll('button').find((button) => button.text() === '完成')
    expect(done?.attributes('disabled')).toBeDefined()
    wrapper.unmount()
  })

  it('引用完整时完成按钮可点击并发出 save', () => {
    const wrapper = render({ expanded: true })
    const done = wrapper.findAll('button').find((button) => button.text() === '完成')
    done?.trigger('click')
    expect(wrapper.emitted('save')).toHaveLength(1)
    wrapper.unmount()
  })
})
