// @vitest-environment jsdom
import { describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import type { UiActionLog } from '@/types'
import UiActionLogList from './UiActionLogList.vue'

function makeLog(seq: number, overrides: Partial<UiActionLog> = {}): UiActionLog {
  return {
    id: `log-${seq}`,
    executionId: 'exec-1',
    snapshotNodeId: 'node-1',
    caseSort: 0,
    phase: 'action',
    seq,
    kind: 'action',
    action: 'click',
    targetRef: 'btn',
    params: null,
    reasonCode: null,
    observationDigest: null,
    observation: null,
    screenshotRef: null,
    tokensIn: 0,
    tokensOut: 0,
    createdAt: '2026-11-30T00:00:00Z',
    ...overrides,
  }
}

function render(overrides: Record<string, unknown> = {}) {
  return mount(UiActionLogList, {
    props: {
      logs: [],
      total: 0,
      loading: false,
      loadingMore: false,
      error: '',
      hasMore: false,
      truncated: false,
      canRedecide: false,
      resolveScreenshot: vi.fn().mockResolvedValue(null),
      ...overrides,
    },
    global: {
      directives: { loading: {} },
      stubs: {
        'el-alert': { props: ['title'], template: '<div class="alert">{{ title }}<slot /></div>' },
        'el-button': { template: '<button><slot /></button>' },
        'el-empty': { props: ['description'], template: '<div class="empty">{{ description }}</div>' },
        'el-image': { props: ['src', 'alt'], template: '<img :src="src" :alt="alt" />' },
        'el-tag': { template: '<span class="tag"><slot /></span>' },
        'el-tooltip': { props: ['content'], template: '<span :title="content"><slot /></span>' },
      },
    },
  })
}

describe('UiActionLogList', () => {
  it('无轨迹与加载失败分别显示空态和重试', () => {
    const empty = render()
    expect(empty.text()).toContain('尚未产生轨迹')
    empty.unmount()

    const failed = render({ error: '轨迹加载失败' })
    expect(failed.text()).toContain('轨迹加载失败')
    failed.find('button').trigger('click')
    expect(failed.emitted('retry')).toHaveLength(1)
    failed.unmount()
  })

  it('预置动作阶段置顶并标记分组失败', () => {
    const wrapper = render({
      logs: [
        makeLog(2, { caseSort: 1, phase: 'action' }),
        makeLog(1, { caseSort: 0, phase: 'precondition', kind: 'action_failed', reasonCode: 'no_response' }),
      ],
      total: 2,
    })

    const groups = wrapper.findAll('.ui-trace__group')
    expect(groups).toHaveLength(2)
    expect(groups[0]?.text()).toContain('预置动作（直接执行）')
    expect(groups[0]?.text()).toContain('预置失败即整批终止，不生成用例判定')
    expect(groups[1]?.text()).toContain('用例 2')
    wrapper.unmount()
  })

  it('未知原因码显示原始码并把引导文案放到 tooltip', () => {
    const wrapper = render({
      logs: [makeLog(1, { kind: 'action_failed', reasonCode: 'future_code' })],
      total: 1,
    })

    expect(wrapper.text()).toContain('future_code')
    expect(wrapper.text()).not.toContain('未知原因码，请升级客户端')
    expect(wrapper.find('[title="未知原因码，请升级客户端"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('evaluate 源码逐字展示在代码块', () => {
    const source = 'return document.querySelector("#submit-btn").disabled;'
    const wrapper = render({
      logs: [makeLog(1, { action: 'evaluate', params: { source } })],
      total: 1,
    })

    expect(wrapper.find('code').text()).toBe(source)
    wrapper.unmount()
  })

  it('判定行换签失败时显示对象 key，改判只发出事件', async () => {
    const verdict = makeLog(3, {
      kind: 'verdict',
      phase: 'verify',
      params: { verdict: 'pass', reason: 'necessary_evidence_met' },
      screenshotRef: 'ai-ui/task/session/shot.png',
    })
    const wrapper = render({ logs: [verdict], total: 1, canRedecide: true })
    await flushPromises()

    expect(wrapper.text()).toContain('通过')
    expect(wrapper.text()).toContain('ai-ui/task/session/shot.png（换签失败，暂不展示）')
    const button = wrapper.findAll('button').find((item) => item.text() === '改判')
    button?.trigger('click')
    expect(wrapper.emitted('redecide')?.[0]).toEqual([verdict])
    wrapper.unmount()
  })

  it('分页与截断提示走独立事件与提示条', () => {
    const wrapper = render({
      logs: [makeLog(1, { observationDigest: 'sha256:abc truncated' })],
      total: 2,
      hasMore: true,
      truncated: true,
    })

    expect(wrapper.text()).toContain('观察内容超限已截断')
    expect(wrapper.text()).toContain('共 2 条（seq 升序）')
    wrapper.findAll('button').find((item) => item.text() === '加载更多')?.trigger('click')
    expect(wrapper.emitted('loadMore')).toHaveLength(1)
    wrapper.unmount()
  })
})
