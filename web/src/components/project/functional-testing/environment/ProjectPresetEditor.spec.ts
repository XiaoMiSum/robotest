// @vitest-environment jsdom
import { describe, expect, it } from 'vitest'
import { mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { ref } from 'vue'
import ProjectPresetEditor from './ProjectPresetEditor.vue'
import type { FtPresetActionDTO } from '@/types'

function mountEditor(
  steps: FtPresetActionDTO[] = [],
  props: Record<string, unknown> = {},
) {
  const model = ref(steps)
  const wrapper = mount(ProjectPresetEditor, {
    props: {
      loading: false,
      error: '',
      saving: false,
      dirty: false,
      issues: [],
      entryNames: ['Web端'],
      aliases: ['管理员'],
      usageCount: 1,
      referenceLoading: false,
      referenceError: '',
      modelValue: model.value,
      'onUpdate:modelValue': (value: FtPresetActionDTO[]) => {
        model.value = value
        void wrapper.setProps({ modelValue: value })
      },
      ...props,
    },
    global: { plugins: [ElementPlus] },
  })
  return { wrapper, model }
}

function buttonByText(wrapper: VueWrapper, text: string) {
  const target = wrapper.findAll('button').find((button) => button.text().trim() === text)
  if (!target) throw new Error(`未找到按钮：${text}`)
  return target
}

describe('ProjectPresetEditor', () => {
  it('渲染步骤编辑器与引用说明，页头不再重复标题', () => {
    const { wrapper } = mountEditor([
      { action: 'navigate', params: { entryName: 'Web端' } },
      { action: 'fill', params: { hint: 'placeholder=用户名', mode: 'text', text: 'admin' } },
    ])
    const text = wrapper.text()
    expect(text).not.toContain('项目默认初始化流程')
    expect(text).not.toContain('项目下环境默认复用这套流程')
    expect(text).toContain('流程步骤')
    expect(text).toContain('2 / 20')
    expect(text).toContain('1 个环境')
    expect(text).toContain('Web端')
    expect(text).toContain('管理员')
    expect(buttonByText(wrapper, '← 返回列表').classes()).toContain('is-link')
  })

  it('空引用展示暂无，空序列沿用项目级空提示', () => {
    const { wrapper } = mountEditor([], { entryNames: [], aliases: [] })
    const text = wrapper.text()
    expect(text).toContain('未配置项目默认流程，AI 将自主完成登录等前置。')
    expect(text.match(/暂无/g)).toHaveLength(2)
  })

  it('未保存与步数错误分别展示提示，保存按钮透传事件', async () => {
    const { wrapper } = mountEditor(
      [{ action: 'navigate', params: {} }],
      {
        dirty: true,
        issues: [
          { index: 0, msg: '步骤 1：入口引用不存在' },
          { index: -1, msg: '预置动作步数不能超过 20' },
        ],
      },
    )
    expect(wrapper.text()).toContain('未保存')
    expect(wrapper.text()).toContain('有 1 个步骤需要修正，请检查标红步骤。')
    await buttonByText(wrapper, '保存默认流程').trigger('click')
    expect(wrapper.emitted('save')).toHaveLength(1)
    await buttonByText(wrapper, '← 返回列表').trigger('click')
    expect(wrapper.emitted('back')).toHaveLength(1)
  })

  it('加载中渲染骨架并禁用保存，加载失败禁用保存并可重试', async () => {
    const loading = mountEditor([], { loading: true })
    expect(loading.wrapper.find('.el-skeleton').exists()).toBe(true)
    expect(loading.wrapper.find('.preset-page__layout').exists()).toBe(false)
    expect(buttonByText(loading.wrapper, '保存默认流程').attributes('disabled')).toBeDefined()

    const failed = mountEditor([], { error: '默认流程加载失败' })
    expect(failed.wrapper.text()).toContain('默认流程加载失败')
    expect(buttonByText(failed.wrapper, '保存默认流程').attributes('disabled')).toBeDefined()
    await buttonByText(failed.wrapper, '重试').trigger('click')
    expect(failed.wrapper.emitted('retry')).toHaveLength(1)
  })

  it('引用加载失败独立提示并支持重新加载', async () => {
    const { wrapper } = mountEditor([], { referenceError: '引用加载失败' })
    expect(wrapper.text()).toContain('引用加载失败')
    await buttonByText(wrapper, '重新加载引用').trigger('click')
    expect(wrapper.emitted('retry-reference')).toHaveLength(1)
  })
})
