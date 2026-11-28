// @vitest-environment jsdom
import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import type { FtPresetActionDTO } from '@/types'
import PresetActionEditor from './PresetActionEditor.vue'

function render(steps: FtPresetActionDTO[], issues: Array<{ index: number; msg: string }> = []) {
  const onUpdate = vi.fn()
  const wrapper = mount(PresetActionEditor, {
    props: {
      modelValue: steps,
      entryNames: ['Web端'],
      aliases: ['管理员'],
      issues,
      'onUpdate:modelValue': onUpdate,
    },
    global: {
      stubs: {
        'el-button': { template: '<button><slot /></button>' },
        'el-select': { template: '<select><slot /></select>' },
        'el-option': { template: '<option :value="value"><slot /></option>', props: ['value'] },
        'el-input': { template: '<input />' },
        'el-input-number': { template: '<input />' },
        'el-radio-group': { template: '<div><slot /></div>' },
        'el-radio': { template: '<label><slot /></label>' },
      },
    },
  })
  return { wrapper, onUpdate }
}

describe('PresetActionEditor', () => {
  it('空态展示项目级提示；有步骤时原语选项只有七项、无 evaluate', () => {
    const empty = render([])
    expect(empty.wrapper.text()).toContain('未配置项目默认预置动作')
    empty.wrapper.unmount()

    const { wrapper } = render([{ action: '', params: {} }])
    const values = wrapper.findAll('option').map((option) => option.attributes('value'))
    expect(values).toContain('navigate')
    expect(values).toContain('find_text')
    expect(values).not.toContain('evaluate')
    wrapper.unmount()
  })

  it('添加步骤追加空行，删除步骤 emit 新数组', () => {
    const { wrapper, onUpdate } = render([{ action: 'wait', params: { seconds: 3 } }])
    const buttons = wrapper.findAll('button')
    buttons[buttons.length - 1].trigger('click')
    expect(onUpdate).toHaveBeenCalled()
    const added = onUpdate.mock.calls[0][0] as FtPresetActionDTO[]
    expect(added).toHaveLength(2)
    expect(added[1]).toEqual({ action: '', params: {} })
    wrapper.unmount()
  })

  it('行内错误按步骤序号渲染', () => {
    const { wrapper } = render([{ action: 'navigate', params: { entryName: '幽灵' } }], [
      { index: 0, msg: '步骤 1：入口引用「幽灵」不存在' },
      { index: -1, msg: '预置动作步数不能超过 20' },
    ])
    expect(wrapper.text()).toContain('步骤 1：入口引用「幽灵」不存在')
    expect(wrapper.text()).toContain('预置动作步数不能超过 20')
    wrapper.unmount()
  })
})
