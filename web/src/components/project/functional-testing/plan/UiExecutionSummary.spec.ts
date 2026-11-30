// @vitest-environment jsdom
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import UiExecutionSummary from './UiExecutionSummary.vue'

function render(resultMeta: Record<string, unknown> | null, abortMeta: Record<string, unknown> | null = null) {
  return mount(UiExecutionSummary, {
    props: { resultMeta, abortMeta },
    global: {
      stubs: { 'el-tag': { template: '<span><slot /></span>' } },
    },
  })
}

describe('UiExecutionSummary', () => {
  it('完成批次显示五态计数，缺省字段按 0', () => {
    const wrapper = render({ counts: { pass: 2, fail: 1, skipped: 3 } })

    expect(wrapper.text()).toContain('通过 2')
    expect(wrapper.text()).toContain('失败 1')
    expect(wrapper.text()).toContain('阻塞 0')
    expect(wrapper.text()).toContain('跳过 3')
    expect(wrapper.text()).toContain('待执行 0')
    wrapper.unmount()
  })

  it('终止批次从 abortMeta 派生计数与过程记录', () => {
    const wrapper = render(null, {
      reason: 'budget_exhausted',
      caseResults: [{ nodeId: 'n1' }],
      unknownCaseIds: ['n2'],
      budget: { actions: 12, tokens: 340, cost: 0.02 },
    })

    expect(wrapper.text()).toContain('通过 0')
    expect(wrapper.text()).toContain('中断原因：预算耗尽')
    expect(wrapper.text()).toContain('已处理用例 1 项')
    expect(wrapper.text()).toContain('已执行动作 12')
    expect(wrapper.text()).toContain('token 340 · 成本 0.02')
    expect(wrapper.text()).toContain('1 个用例结果未知，请核实后重发')
    wrapper.unmount()
  })
})
