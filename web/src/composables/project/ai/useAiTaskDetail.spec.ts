// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h, nextTick } from 'vue'
import { mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import type { AiTaskDetail } from '@/types'
import { useAiTaskStore } from '@/stores/aiTask'

const mocks = vi.hoisted(() => ({
  fetchAiTask: vi.fn(),
  fetchAiStatus: vi.fn(),
  fetchAiRunningCount: vi.fn(),
  abortAiExecution: vi.fn(),
  reExecuteAiTask: vi.fn(),
  fetchMembers: vi.fn(),
  route: { params: { taskId: 't1' }, query: {} } as Record<string, unknown>,
  router: { push: vi.fn(), replace: vi.fn() },
  ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
  ElMessageBox: { confirm: vi.fn() },
}))

vi.mock('@/services/ai', () => ({
  fetchAiTask: mocks.fetchAiTask,
  fetchAiStatus: mocks.fetchAiStatus,
  fetchAiRunningCount: mocks.fetchAiRunningCount,
  abortAiExecution: mocks.abortAiExecution,
  reExecuteAiTask: mocks.reExecuteAiTask,
}))

vi.mock('@/services/workspace', () => ({
  fetchMembers: mocks.fetchMembers,
}))

vi.mock('element-plus', () => ({
  ElMessage: mocks.ElMessage,
  ElMessageBox: mocks.ElMessageBox,
}))

vi.mock('vue-router', () => ({
  useRoute: () => mocks.route,
  useRouter: () => mocks.router,
}))

import { useAiTaskDetail } from './useAiTaskDetail'

type DetailState = ReturnType<typeof useAiTaskDetail>

const DONE_PLAN = { steps: ['读取需求', '生成提示词', '模型生成', '落库校验'] }

function makeDetail(overrides: Partial<AiTaskDetail> = {}): AiTaskDetail {
  return {
    taskId: 't1',
    executionId: 'e1',
    type: 'requirement_import',
    title: '',
    status: 'proposals_ready',
    budget: { maxSteps: 4 },
    latestExecution: {
      executionId: 'e1',
      seq: 1,
      status: 'succeeded',
      steps: 4,
      budget: { maxSteps: 4 },
      consumed: { durationMs: 1200, tokensIn: 10, tokensOut: 20, cost: 0 },
      plan: DONE_PLAN,
      terminateReason: null,
    },
    submittedBy: 'u1',
    tokensIn: 10,
    tokensOut: 20,
    createdAt: '2026-10-03T02:00:00Z',
    terminateReason: null,
    resultMeta: null,
    documentMeta: null,
    proposals: [
      {
        key: 'a1',
        kind: 'requirement_suggestion',
        title: '登录验证码',
        parentKey: null,
        confirmStatus: 'pending',
        note: null,
      },
      {
        key: 'a2',
        kind: 'requirement_suggestion',
        title: '订单超时',
        parentKey: null,
        confirmStatus: 'pending',
        note: null,
      },
    ],
    ...overrides,
  }
}

function makeRunningDetail(): AiTaskDetail {
  return makeDetail({
    status: 'running',
    proposals: null,
    latestExecution: {
      executionId: 'e1',
      seq: 1,
      status: 'running',
      steps: 1,
      budget: { maxSteps: 4 },
      consumed: { durationMs: 0, tokensIn: 0, tokensOut: 0, cost: 0 },
      plan: DONE_PLAN,
      terminateReason: null,
    },
  })
}

function makeAbortedDetail(): AiTaskDetail {
  return makeDetail({
    status: 'aborted',
    proposals: null,
    terminateReason: { code: 1000018127, msg: '用户终止' },
    latestExecution: {
      executionId: 'e1',
      seq: 1,
      status: 'aborted',
      steps: 1,
      budget: { maxSteps: 4 },
      consumed: { durationMs: 0, tokensIn: 0, tokensOut: 0, cost: 0 },
      plan: DONE_PLAN,
      terminateReason: { code: 1000018127, msg: '用户终止' },
    },
  })
}

function setup(): void {
  setActivePinia(createPinia())
  mocks.route = { params: { taskId: 't1' }, query: {} }
  mocks.router.push.mockReset()
  mocks.router.replace.mockReset()
  mocks.fetchAiTask.mockResolvedValue(makeDetail())
  mocks.fetchAiStatus.mockResolvedValue({ available: true, reason: null })
  mocks.fetchAiRunningCount.mockResolvedValue({ count: 0 })
  mocks.fetchMembers.mockResolvedValue({
    list: [{ userId: 'u1', username: 'zhangsan', name: '张三', workspaceRole: 'member' }],
    total: 1,
  })
  mocks.abortAiExecution.mockResolvedValue(makeAbortedDetail())
  mocks.reExecuteAiTask.mockResolvedValue(makeRunningDetail())
  mocks.ElMessageBox.confirm.mockResolvedValue('confirm')
}

/** 详情页初始化在 onMounted，需经真实组件挂载触发 */
function mountDetail(): DetailState {
  let state: DetailState | null = null
  mount(
    defineComponent({
      setup() {
        state = useAiTaskDetail()
        return () => h('div')
      },
    }),
  )
  if (state === null) throw new Error('composable 未初始化')
  return state
}

function apiError(code: number, message: string): Error {
  const err = new Error(message) as Error & { code?: number }
  err.code = code
  return err
}

describe('useAiTaskDetail', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    setup()
  })

  describe('加载与状态分支', () => {
    it('成功加载后填充派生状态', async () => {
      const s = mountDetail()
      await vi.waitFor(() => expect(s.loading.value).toBe(false))
      expect(s.detail.value?.taskId).toBe('t1')
      expect(s.name.value).toBe('需求导入')
      expect(s.statusMeta.value.label).toBe('待采纳')
      expect(s.typeMeta.value.domain).toBe('需求')
      expect(s.planSteps.value.every((step) => step.state === 'done')).toBe(true)
      expect(s.proposals.value).toHaveLength(2)
      await vi.waitFor(() => expect(s.submitterText.value).toBe('张三'))
    })

    it('任务名优先展示回填标题', async () => {
      mocks.fetchAiTask.mockResolvedValue(makeDetail({ title: '登录用例生成' }))
      const s = mountDetail()
      await vi.waitFor(() => expect(s.name.value).toBe('登录用例生成'))
    })

    it('任务不存在（1000018110）展示 404 而非错误条', async () => {
      mocks.fetchAiTask.mockRejectedValue(apiError(1000018110, '任务不存在'))
      const s = mountDetail()
      await vi.waitFor(() => expect(s.notFound.value).toBe(true))
      expect(s.loadError.value).toBe('')
      expect(s.loading.value).toBe(false)
    })

    it('普通失败记录错误条并可重试', async () => {
      mocks.fetchAiTask.mockRejectedValueOnce(new Error('网络中断'))
      const s = mountDetail()
      await vi.waitFor(() => expect(s.loadError.value).toBe('网络中断'))
      expect(s.notFound.value).toBe(false)

      s.load()
      await vi.waitFor(() => expect(s.loadError.value).toBe(''))
      expect(s.detail.value?.taskId).toBe('t1')
    })

    it('保活缓存先行展示再刷新', async () => {
      const first = mountDetail()
      await vi.waitFor(() => expect(first.loading.value).toBe(false))
      first.backToCenter()
      expect(mocks.router.push).toHaveBeenCalledWith('/workspace/projects/ai/tasks')

      mocks.fetchAiTask.mockResolvedValueOnce(makeDetail({ status: 'closed', proposals: null }))
      const second = mountDetail()
      // 缓存命中：不再走骨架屏
      expect(second.loading.value).toBe(false)
      expect(second.detail.value?.status).toBe('proposals_ready')
      await vi.waitFor(() => expect(second.detail.value?.status).toBe('closed'))
    })

    it('非终态启动轮询，终态不轮询', async () => {
      mocks.fetchAiTask.mockResolvedValue(makeRunningDetail())
      const s = mountDetail()
      await vi.waitFor(() => expect(s.shouldPoll.value).toBe(true))
      expect(s.isRunning.value).toBe(true)

      mocks.fetchAiTask.mockResolvedValue(makeDetail({ status: 'closed' }))
      const terminal = mountDetail()
      await vi.waitFor(() => expect(terminal.shouldPoll.value).toBe(false))
      expect(terminal.isRunning.value).toBe(false)
    })

    it('已终止展示终止原因与再次执行入口', async () => {
      mocks.fetchAiTask.mockResolvedValue(makeAbortedDetail())
      const s = mountDetail()
      await vi.waitFor(() => expect(s.loading.value).toBe(false))
      expect(s.terminateText.value).toBe('用户终止（错误码 1000018127）')
      expect(s.canReExecute.value).toBe(true)
      expect(s.canAbort.value).toBe(false)
    })

    it('ui_execution 终止仍可再次执行，assistant_parse 终止不展示再次执行', async () => {
      mocks.fetchAiTask.mockResolvedValue({ ...makeAbortedDetail(), type: 'ui_execution' })
      const ui = mountDetail()
      await vi.waitFor(() => expect(ui.loading.value).toBe(false))
      expect(ui.canReExecute.value).toBe(true)

      mocks.fetchAiTask.mockResolvedValue({ ...makeAbortedDetail(), type: 'assistant_parse' })
      const assistant = mountDetail()
      await vi.waitFor(() => expect(assistant.loading.value).toBe(false))
      expect(assistant.canReExecute.value).toBe(false)
    })

    it('待采纳但无提案时不展示只读提案区', async () => {
      mocks.fetchAiTask.mockResolvedValue(makeDetail({ proposals: null }))
      const s = mountDetail()
      await vi.waitFor(() => expect(s.loading.value).toBe(false))
      expect(s.showProposalPanel.value).toBe(false)
      expect(s.showEmptyProposals.value).toBe(true)
      expect(s.proposals.value).toEqual([])
    })

    it('待采纳有提案时展示只读提案区', async () => {
      const s = mountDetail()
      await vi.waitFor(() => expect(s.loading.value).toBe(false))
      expect(s.detail.value?.status).toBe('proposals_ready')
      expect(s.showProposalPanel.value).toBe(true)
      expect(s.showEmptyProposals.value).toBe(false)
    })

    it('已结束按提案确认状态派生任务级结果并展示只读回看', async () => {
      mocks.fetchAiTask.mockResolvedValue(makeDetail({
        status: 'closed',
        proposals: [
          {
            key: 'a1',
            kind: 'requirement_suggestion',
            title: '登录验证码',
            parentKey: null,
            confirmStatus: 'adopted',
            note: null,
          },
          {
            key: 'a2',
            kind: 'requirement_suggestion',
            title: '短信登录',
            parentKey: null,
            confirmStatus: 'rejected',
            note: '本期不支持',
          },
        ],
      }))
      const s = mountDetail()
      await vi.waitFor(() => expect(s.showProposalPanel.value).toBe(true))
      expect(s.adoptionResult.value?.label).toBe('部分采纳')
      expect(s.detail.value?.proposals?.[1].note).toBe('本期不支持')
    })

    it('已终止不展示只读提案区', async () => {
      mocks.fetchAiTask.mockResolvedValue(makeAbortedDetail())
      const s = mountDetail()
      await vi.waitFor(() => expect(s.loading.value).toBe(false))
      expect(s.showProposalPanel.value).toBe(false)
      expect(s.showEmptyProposals.value).toBe(false)
      expect(s.adoptionResult.value).toBeNull()
    })

    it('执行中展示计划步骤与轮询状态', async () => {
      mocks.fetchAiTask.mockResolvedValue(makeRunningDetail())
      const s = mountDetail()
      await vi.waitFor(() => expect(s.isRunning.value).toBe(true))
      expect(s.planSteps.value.map((step) => step.state)).toEqual([
        'done',
        'current',
        'pending',
        'pending',
      ])
    })

    it('AI 状态接口失败按不可用处理', async () => {
      mocks.fetchAiStatus.mockRejectedValue(new Error('down'))
      const s = mountDetail()
      await vi.waitFor(() => expect(s.aiAvailable.value).toBe(false))
    })

    it('路由参数缺失时 taskId 为空串', () => {
      mocks.route = { params: {}, query: {} }
      const s = useAiTaskDetail()
      expect(s.taskId).toBe('')
    })

    it('发起人映射不到或接口失败时显示短 UUID，无发起人显示系统', async () => {
      mocks.fetchAiTask.mockResolvedValue(makeDetail({ submittedBy: null }))
      const s = mountDetail()
      await vi.waitFor(() => expect(s.submitterText.value).toBe('系统'))

      mocks.fetchAiTask.mockResolvedValue(
        makeDetail({ submittedBy: 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee' }),
      )
      mocks.fetchMembers.mockRejectedValue(new Error('down'))
      const t = mountDetail()
      await vi.waitFor(() => expect(t.submitterText.value).toBe('aaaaaaaa…'))

      mocks.fetchMembers.mockResolvedValue({ list: [], total: 0 })
      const u = mountDetail()
      await vi.waitFor(() => expect(u.submitterText.value).toBe('aaaaaaaa…'))
    })

    it('成员映射可解析复核人，未知用户与空值按兜底展示', async () => {
      const s = mountDetail()
      await vi.waitFor(() => expect(s.memberName('u1')).toBe('张三'))

      expect(s.memberName('aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee')).toBe('aaaaaaaa…')
      expect(s.memberName(null)).toBe('系统')
    })
  })

  describe('行操作', () => {
    it('终止需二次确认，成功后停止轮询', async () => {
      mocks.fetchAiTask.mockResolvedValue(makeRunningDetail())
      const s = mountDetail()
      await vi.waitFor(() => expect(s.loading.value).toBe(false))
      expect(s.canAbort.value).toBe(true)

      await s.handleAbort()
      expect(mocks.ElMessageBox.confirm).toHaveBeenCalled()
      expect(mocks.abortAiExecution).toHaveBeenCalledWith('t1', 'e1')
      expect(s.detail.value?.status).toBe('aborted')
      expect(mocks.ElMessage.success).toHaveBeenCalledWith('执行已终止')
    })

    it('终止被放弃时不发请求', async () => {
      mocks.fetchAiTask.mockResolvedValue(makeRunningDetail())
      const s = mountDetail()
      await vi.waitFor(() => expect(s.loading.value).toBe(false))
      mocks.ElMessageBox.confirm.mockRejectedValueOnce(new Error('cancel'))
      await s.handleAbort()
      expect(mocks.abortAiExecution).not.toHaveBeenCalled()
    })

    it('终止失败提示错误', async () => {
      mocks.fetchAiTask.mockResolvedValue(makeRunningDetail())
      const s = mountDetail()
      await vi.waitFor(() => expect(s.loading.value).toBe(false))
      mocks.abortAiExecution.mockRejectedValueOnce(new Error('状态不允许'))
      await s.handleAbort()
      expect(mocks.ElMessage.error).toHaveBeenCalledWith('状态不允许')
    })

    it('再次执行成功刷新详情', async () => {
      mocks.fetchAiTask.mockResolvedValue(makeAbortedDetail())
      const s = mountDetail()
      await vi.waitFor(() => expect(s.loading.value).toBe(false))
      mocks.fetchAiTask.mockResolvedValue(makeRunningDetail())
      await s.handleReExecute()
      expect(mocks.reExecuteAiTask).toHaveBeenCalledWith('t1')
      expect(mocks.ElMessage.success).toHaveBeenCalledWith('已发起再次执行')
      await vi.waitFor(() => expect(s.detail.value?.status).toBe('running'))
    })

    it('再次执行失败提示错误', async () => {
      mocks.fetchAiTask.mockResolvedValue(makeAbortedDetail())
      const s = mountDetail()
      await vi.waitFor(() => expect(s.loading.value).toBe(false))
      mocks.reExecuteAiTask.mockRejectedValueOnce(new Error('任务不存在'))
      await s.handleReExecute()
      expect(mocks.ElMessage.error).toHaveBeenCalledWith('任务不存在')
    })
  })

  describe('执行批次切换', () => {
    function makeOldExecutionDetail(): AiTaskDetail {
      return makeDetail({
        latestExecution: {
          ...makeDetail().latestExecution!,
          executionId: 'e0',
          seq: 1,
        },
        proposals: [
          {
            key: 'old-a1',
            kind: 'requirement_suggestion',
            title: '首次执行提案',
            parentKey: null,
            confirmStatus: 'pending',
            note: null,
          },
        ],
        executions: [
          {
            executionId: 'e1', seq: 2, status: 'succeeded', createdAt: '2026-11-26T14:20:00Z',
            steps: 4, budget: { maxSteps: 4 }, consumed: null, plan: DONE_PLAN, terminateReason: null,
          },
          {
            executionId: 'e0', seq: 1, status: 'succeeded', createdAt: '2026-11-25T09:10:00Z',
            steps: 4, budget: { maxSteps: 4 }, consumed: null, plan: DONE_PLAN, terminateReason: null,
          },
        ],
      })
    }

    it('按 executionId 读取旧执行详情，轮询缓存不得覆盖回看态', async () => {
      const oldDetail = makeOldExecutionDetail()
      mocks.fetchAiTask.mockResolvedValueOnce(makeDetail()).mockResolvedValueOnce(oldDetail)
      const s = mountDetail()
      await vi.waitFor(() => expect(s.loading.value).toBe(false))

      await s.switchExecution('e0')
      expect(mocks.fetchAiTask).toHaveBeenLastCalledWith('t1', { executionId: 'e0' })
      expect(s.selectedExecutionId.value).toBe('e0')
      expect(s.executions.value).toHaveLength(2)
      expect(s.proposals.value[0].key).toBe('old-a1')

      useAiTaskStore().cacheDetail(makeDetail())
      await nextTick()
      expect(s.detail.value?.proposals?.[0].key).toBe('old-a1')
    })

    it('刷新保留当前执行批次，load 回到最新执行', async () => {
      mocks.fetchAiTask.mockResolvedValue(makeOldExecutionDetail())
      const s = mountDetail()
      await vi.waitFor(() => expect(s.loading.value).toBe(false))
      await s.switchExecution('e0')

      await s.reload()
      expect(mocks.fetchAiTask).toHaveBeenLastCalledWith('t1', { executionId: 'e0' })
      await s.load()
      expect(mocks.fetchAiTask).toHaveBeenLastCalledWith('t1', undefined)
      expect(s.selectedExecutionId.value).toBeNull()
    })

    it('终止始终针对最新执行，避免回看旧批次时终止错对象', async () => {
      mocks.fetchAiTask.mockResolvedValue(makeOldExecutionDetail())
      const s = mountDetail()
      await vi.waitFor(() => expect(s.loading.value).toBe(false))
      await s.switchExecution('e0')

      await s.handleAbort()
      expect(mocks.abortAiExecution).toHaveBeenCalledWith('t1', 'e1')
    })
  })
})
