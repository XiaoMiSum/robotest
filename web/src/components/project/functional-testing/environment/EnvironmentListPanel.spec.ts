// @vitest-environment jsdom
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import EnvironmentListPanel from './EnvironmentListPanel.vue'

const list = [
  { id: 'dev', name: 'dev', isDefault: false, presetMode: 'override', entryCount: 1, accountCount: 2 },
  { id: 'staging', name: 'staging', isDefault: true, presetMode: 'inherit', entryCount: 2, accountCount: 3 },
  { id: 'prod', name: 'prod', isDefault: false, presetMode: 'disabled', entryCount: 1, accountCount: 1 },
]

function render(overrides: Record<string, unknown> = {}) {
  return mount(EnvironmentListPanel, {
    props: {
      list,
      loading: false,
      error: '',
      selectedId: 'staging',
      canCopy: true,
      ...overrides,
    },
    global: {
      stubs: {
        'el-button': {
          template: '<button :disabled="disabled"><slot /></button>',
          props: ['disabled'],
        },
        'el-tag': { template: '<span><slot /></span>' },
        'el-tooltip': { template: '<span><slot /></span>' },
        'el-skeleton': { template: '<div class="skeleton" />' },
      },
    },
  })
}

describe('EnvironmentListPanel', () => {
  it('默认环境置顶并展示三态副行文案', () => {
    const wrapper = render()
    const names = wrapper.findAll('.env-list-panel__name').map((node) => node.text())
    expect(names).toEqual(['staging', 'dev', 'prod'])
    expect(wrapper.text()).toContain('预置动作：项目默认')
    expect(wrapper.text()).toContain('预置动作：已覆盖')
    expect(wrapper.text()).toContain('预置动作：已禁用')
    wrapper.unmount()
  })

  it('错误态显示重试，空态显示新建，加载态显示骨架', () => {
    const error = render({ error: '网络错误' })
    expect(error.text()).toContain('环境列表加载失败，请重试')
    error.unmount()

    const empty = render({ list: [] })
    expect(empty.text()).toContain('暂无环境')
    empty.unmount()

    const loading = render({ loading: true })
    expect(loading.find('.skeleton').exists()).toBe(true)
    loading.unmount()
  })

  it('复制按钮禁用由 canCopy 控制，选中与设默认发出事件', () => {
    const wrapper = render({ canCopy: false })
    const copy = wrapper.findAll('button').find((button) => button.text() === '复制所选环境')
    expect(copy?.attributes('disabled')).toBeDefined()
    wrapper.unmount()

    const active = render()
    active.findAll('.env-list-panel__select')[1].trigger('click')
    expect(active.emitted('select')?.[0]).toEqual(['dev'])
    const defaults = active.findAll('button').filter((button) => button.text() === '设为默认')
    defaults[0].trigger('click')
    expect(active.emitted('set-default')?.[0]).toEqual(['dev'])
    active.unmount()
  })
})
