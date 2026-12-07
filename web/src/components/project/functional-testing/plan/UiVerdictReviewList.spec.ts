// @vitest-environment jsdom
import { describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import type { UiVerdictReview } from '@/types'
import UiVerdictReviewList from './UiVerdictReviewList.vue'

function makeReview(overrides: Partial<UiVerdictReview> = {}): UiVerdictReview {
  return {
    id: 'review-1',
    recordId: 'record-1',
    snapshotNodeId: 'node-1',
    caseSort: 0,
    caseTitle: '订单新建-正常流程',
    aiResult: 'fail',
    aiNote: '提交后提示「库存不足」',
    screenshotRef: null,
    reviewResult: null,
    reviewNote: null,
    reviewerId: null,
    reviewedAt: null,
    ...overrides,
  }
}

function render(overrides: Record<string, unknown> = {}) {
  return mount(UiVerdictReviewList, {
    props: {
      items: [makeReview()],
      requiredCount: 1,
      reviewedCount: 0,
      loading: false,
      error: '',
      resolveScreenshot: vi.fn().mockResolvedValue(null),
      submitReview: vi.fn().mockResolvedValue(true),
      reviewerName: (id: string | null) => (id ? '张三' : ''),
      ...overrides,
    },
    global: {
      plugins: [ElementPlus],
    },
  })
}

describe('UiVerdictReviewList', () => {
  it('展示抽样进度、四值判定与 AI 依据', () => {
    const wrapper = render({
      items: [makeReview()],
      requiredCount: 2,
      reviewedCount: 1,
    })

    expect(wrapper.text()).toContain('已复核 1 / 应复核 2')
    expect(wrapper.text()).toContain('AI 失败')
    expect(wrapper.text()).toContain('待复核')
    expect(wrapper.text()).toContain('AI 依据：提交后提示「库存不足」')
    expect(wrapper.text()).toContain('无判定截图')
    wrapper.unmount()
  })

  it('已复核行展示结论并锁定，不再渲染表单', () => {
    const wrapper = render({
      items: [makeReview({
        reviewResult: 'inconsistent',
        reviewNote: 'AI 误判，库存提示属于环境数据问题',
        reviewerId: 'u-1',
        reviewedAt: '2026-12-07T10:00:00Z',
      })],
      reviewedCount: 1,
    })

    expect(wrapper.text()).toContain('不一致')
    expect(wrapper.text()).toContain('张三')
    expect(wrapper.text()).toContain('已提交，不可覆盖')
    expect(wrapper.text()).toContain('说明：AI 误判，库存提示属于环境数据问题')
    expect(wrapper.find('textarea').exists()).toBe(false)
    wrapper.unmount()
  })

  it('默认按一致提交，空说明不携带到服务层', async () => {
    const submitReview = vi.fn().mockResolvedValue(true)
    const wrapper = render({ submitReview })

    await wrapper.find('button').trigger('click')
    await flushPromises()

    expect(submitReview).toHaveBeenCalledWith('record-1', 'consistent', '')
    wrapper.unmount()
  })

  it('选择不一致但未填写说明时就地报错且不提交', async () => {
    const submitReview = vi.fn().mockResolvedValue(true)
    const wrapper = render({ submitReview })

    await wrapper.find('input[type="radio"][value="inconsistent"]').setValue()
    await wrapper.find('button').trigger('click')
    // el-form-item 的校验态经 100ms 防抖后才展示，等待溢出不掩盖真实交互结果
    await new Promise((resolve) => setTimeout(resolve, 150))
    await flushPromises()

    expect(submitReview).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('选择「不一致」时请填写复核说明')
    wrapper.unmount()
  })

  it('不一致填写说明后提交并透传给服务层', async () => {
    const submitReview = vi.fn().mockResolvedValue(true)
    const wrapper = render({ submitReview })

    await wrapper.find('input[type="radio"][value="inconsistent"]').setValue()
    await wrapper.find('textarea').setValue('  期望提示应为支付成功  ')
    await wrapper.find('button').trigger('click')
    await flushPromises()

    expect(submitReview).toHaveBeenCalledWith('record-1', 'inconsistent', '期望提示应为支付成功')
    wrapper.unmount()
  })

  it('空清单展示空态；加载失败可重试', async () => {
    const empty = render({ items: [], requiredCount: 0, reviewedCount: 0 })
    expect(empty.text()).toContain('本批次没有需要复核的判定')
    empty.unmount()

    const failed = render({ items: [], error: '复核加载失败' })
    expect(failed.text()).toContain('复核加载失败')
    const retry = failed.findAll('button').find((button) => button.text() === '重试')
    await retry?.trigger('click')
    expect(failed.emitted('retry')).toHaveLength(1)
    failed.unmount()
  })
})
