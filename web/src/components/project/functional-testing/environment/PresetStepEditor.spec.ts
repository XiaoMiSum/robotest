// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import { ref } from 'vue'
import PresetStepEditor from './PresetStepEditor.vue'
import type { FtPresetActionDTO } from '@/types'
import type { FtStepIssue } from '@/composables/project/functional-testing/environment/ftPresetValidation'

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

function step(action: string, params: Record<string, unknown> = {}): FtPresetActionDTO {
  return { action, params }
}

function mountEditor(
  initial: FtPresetActionDTO[] = [],
  props: { issues?: FtStepIssue[] } = {},
) {
  const steps = ref(initial)
  const wrapper = mount(PresetStepEditor, {
    props: {
      issues: props.issues ?? [],
      modelValue: steps.value,
      'onUpdate:modelValue': (value: FtPresetActionDTO[]) => {
        steps.value = value
        void wrapper.setProps({ modelValue: value })
      },
    },
    global: { plugins: [ElementPlus] },
  })
  return { wrapper, steps }
}

function buttonByText(wrapper: VueWrapper, text: string) {
  const target = wrapper.findAll('button').find((button) => button.text().trim() === text)
  if (!target) throw new Error(`未找到按钮：${text}`)
  return target
}

describe('PresetStepEditor', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mocks.confirm.mockResolvedValue(undefined)
  })

  it('空序列展示引导文案与 0/20 计数，执行预览为空提示', () => {
    const { wrapper } = mountEditor([])
    expect(wrapper.text()).toContain('还没有步骤')
    expect(wrapper.text()).toContain('0 / 20')
    expect(wrapper.text()).toContain('未配置步骤，AI 将根据环境信息自主完成前置。')
  })

  it('添加步骤时按所选类型初始化参数并发出变更', async () => {
    const { wrapper, steps } = mountEditor([])
    await buttonByText(wrapper, '＋ 添加步骤').trigger('click')
    expect(steps.value).toHaveLength(1)
    expect(steps.value[0].action).toBe('navigate')
    expect(wrapper.emitted('change')).toHaveLength(1)
    expect(wrapper.text()).toContain('1 / 20')
  })

  it('达到 20 步上限时阻止继续添加', async () => {
    const { wrapper, steps } = mountEditor(
      Array.from({ length: 20 }, () => step('wait', { seconds: 1 })),
    )
    await buttonByText(wrapper, '＋ 添加步骤').trigger('click')
    expect(steps.value).toHaveLength(20)
    expect(mocks.warning).toHaveBeenCalledWith('预置动作最多 20 步')
  })

  it('上移、下移、复制与删除均更新序列并发出变更', async () => {
    const { wrapper, steps } = mountEditor([
      step('navigate', {}),
      step('wait', { seconds: 2 }),
    ])
    expect(buttonByText(wrapper, '↑').attributes('disabled')).toBeDefined()
    expect(buttonByText(wrapper, '↓').attributes('disabled')).toBeUndefined()

    await wrapper.findAll('button').filter((button) => button.text().trim() === '↓')[0].trigger('click')
    expect(steps.value.map((item) => item.action)).toEqual(['wait', 'navigate'])

    await wrapper.findAll('button').filter((button) => button.text().trim() === '复制')[0].trigger('click')
    expect(steps.value).toHaveLength(3)
    expect(steps.value[1]).toEqual(steps.value[0])

    await wrapper.findAll('button').filter((button) => button.text().trim() === '删除')[0].trigger('click')
    expect(steps.value).toHaveLength(2)
    expect(wrapper.emitted('change')?.length).toBeGreaterThanOrEqual(3)
  })

  it('展开后渲染各原语字段，导航与账号模式使用环境唯一配置', async () => {
    const { wrapper } = mountEditor(
      [
        step('navigate', {}),
        step('fill', { hintType: 'placeholder', hintValue: '密码', mode: 'account' }),
        step('click', { hintType: 'text', hintValue: '登录' }),
        step('select', { hintType: 'text', hintValue: '地区', value: 'cn-east' }),
        step('press', { key: 'Enter' }),
        step('wait', { seconds: 3 }),
        step('find_text', { hintType: 'text', hintValue: '欢迎回来' }),
        step(''),
      ],
      {
        issues: [
          { index: 1, msg: '步骤 2：缺少定位内容' },
          { index: -1, msg: '预置动作步数不能超过 20' },
        ],
      },
    )
    for (const summary of wrapper.findAll('.preset-step__summary')) {
      await summary.trigger('click')
    }
    const text = wrapper.text()
    for (const label of ['目标', '定位方式', '内容', '选项值', '按键', '等待秒数', '文本', '步骤类型']) {
      expect(text).toContain(label)
    }
    expect(text).toContain('打开当前环境的入口 URL，执行时读取。')
    expect(text).toContain('使用当前环境配置的唯一测试账号，执行时读取。')
    expect(text).toContain('步骤 2：缺少定位内容')
    expect(text).toContain('预置动作步数不能超过 20')
  })

  it('清空需确认，取消时保留序列，确认后清空并折叠', async () => {
    const { wrapper, steps } = mountEditor([step('wait', { seconds: 1 })])
    const exposed = wrapper.vm as unknown as { clearSteps: () => Promise<void> }
    mocks.confirm.mockRejectedValueOnce('cancel')
    await exposed.clearSteps()
    expect(steps.value).toHaveLength(1)

    mocks.confirm.mockResolvedValueOnce(undefined)
    await exposed.clearSteps()
    expect(steps.value).toEqual([])
    expect(wrapper.emitted('change')).toHaveLength(1)
  })
})
