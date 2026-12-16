import { beforeEach, describe, expect, it, vi } from 'vitest'
import type {
  PlannedCases,
  SnapshotModule,
  TestPlanDetail,
  TestPlanProgress,
  TestPlanSnapshotNode,
} from '@/types'

const mocks = vi.hoisted(() => ({
  getPlanDetail: vi.fn<() => Promise<TestPlanDetail>>(),
  getPlanProgress: vi.fn<() => Promise<TestPlanProgress>>(),
  getPlanModuleTree: vi.fn<() => Promise<SnapshotModule[]>>(),
  getPlanSnapshotTree: vi.fn<(id: string, documentId?: string) => Promise<TestPlanSnapshotNode[]>>(),
  getPlanPlannedCases: vi.fn<() => Promise<PlannedCases[]>>(),
  updatePlanCases: vi.fn<() => Promise<void>>(),
  completePlan: vi.fn<() => Promise<void>>(),
  blockPlan: vi.fn<() => Promise<void>>(),
  resumePlan: vi.fn<() => Promise<void>>(),
  syncPlan: vi.fn<() => Promise<void>>(),
  fetchAiStatus: vi.fn<() => Promise<{ available: boolean }>>(),
  ElMessage: { success: vi.fn(), error: vi.fn(), info: vi.fn() },
  ElMessageBox: { confirm: vi.fn<() => Promise<void>>() },
}))

vi.mock('vue', async () => {
  const actual = await vi.importActual<typeof import('vue')>('vue')
  return {
    ...actual,
    onMounted: (cb: () => void) => { cb() },
  }
})

vi.mock('element-plus', () => ({
  ElMessage: mocks.ElMessage,
  ElMessageBox: mocks.ElMessageBox,
}))

vi.mock('@/services/project', () => ({
  getPlanDetail: mocks.getPlanDetail,
  getPlanProgress: mocks.getPlanProgress,
  getPlanModuleTree: mocks.getPlanModuleTree,
  getPlanSnapshotTree: mocks.getPlanSnapshotTree,
  getPlanPlannedCases: mocks.getPlanPlannedCases,
  updatePlanCases: mocks.updatePlanCases,
  completePlan: mocks.completePlan,
  blockPlan: mocks.blockPlan,
  resumePlan: mocks.resumePlan,
  syncPlan: mocks.syncPlan,
}))

vi.mock('@/services/ai', () => ({
  fetchAiStatus: mocks.fetchAiStatus,
}))

vi.mock('@/components/project/functional-testing/plan/PlanMindMap.vue', () => ({ default: {} }))

import { usePlanDetail } from './usePlanDetail'

function makePlan(overrides?: Partial<TestPlanDetail>): TestPlanDetail {
  return {
    id: 'plan-1',
    name: '测试计划',
    description: null,
    status: 'new',
    environment: null,
    startTime: null,
    endTime: null,
    executor: { id: 'user-1', name: '执行者' },
    requirements: [],
    requirementIds: [],
    createdAt: '2025-01-01T00:00:00',
    ...overrides,
  }
}

function makeProgress(overrides?: Partial<TestPlanProgress>): TestPlanProgress {
  return {
    totalAssociated: 10,
    passed: 3,
    failed: 2,
    blocked: 1,
    skipped: 1,
    untested: 4,
    progressPercent: 30,
    ...overrides,
  }
}

function makeModule(id: string, name: string, type: 'directory' | 'document' = 'directory', children: SnapshotModule[] = []): SnapshotModule {
  return { id, parentId: null, name, type, sortOrder: 0, children }
}

function setupMocks(overrides?: {
  plan?: TestPlanDetail
  progress?: TestPlanProgress
  tree?: SnapshotModule[]
  snapshotTree?: TestPlanSnapshotNode[]
  plannedCases?: PlannedCases[]
}) {
  mocks.getPlanDetail.mockResolvedValue(overrides?.plan ?? makePlan())
  mocks.getPlanProgress.mockResolvedValue(overrides?.progress ?? makeProgress())
  mocks.getPlanModuleTree.mockResolvedValue(overrides?.tree ?? [])
  mocks.getPlanSnapshotTree.mockResolvedValue(overrides?.snapshotTree ?? [])
  mocks.getPlanPlannedCases.mockResolvedValue(overrides?.plannedCases ?? [])
  mocks.fetchAiStatus.mockResolvedValue({ available: true })
}

describe('usePlanDetail', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  function init() {
    return usePlanDetail({ planId: 'plan-1' })
  }

  describe('初始状态', () => {
    it('detail 和 progress 初始为 null', () => {
      const s = init()
      expect(s.detail.value).toBeNull()
      expect(s.progress.value).toBeNull()
    })

    it('moduleTree 初始为空数组', () => {
      const s = init()
      expect(s.moduleTree.value).toEqual([])
    })

    it('selectedDocId 初始为空字符串', () => {
      const s = init()
      expect(s.selectedDocId.value).toBe('')
    })

    it('selectorVisible 初始为 false', () => {
      const s = init()
      expect(s.selectorVisible.value).toBe(false)
    })

    it('plannedCases 初始为空数组', () => {
      const s = init()
      expect(s.plannedCases.value).toEqual([])
    })

    it('handleBlock 确认后调用 blockPlan 并重新加载', async () => {
      setupMocks({ plan: makePlan({ status: 'in_progress' }) })
      const s = init()
      await vi.dynamicImportSettled()
      await s.handleBlock()
      expect(mocks.blockPlan).toHaveBeenCalledWith('plan-1')
      expect(mocks.getPlanDetail).toHaveBeenCalledTimes(2)
    })

    it('handleResume 确认后调用 resumePlan', async () => {
      setupMocks({ plan: makePlan({ status: 'blocked' }) })
      const s = init()
      await vi.dynamicImportSettled()
      await s.handleResume()
      expect(mocks.resumePlan).toHaveBeenCalledWith('plan-1')
    })

    it('handleBlock 取消确认时不调用接口', async () => {
      setupMocks({ plan: makePlan({ status: 'in_progress' }) })
      const s = init()
      await vi.dynamicImportSettled()
      mocks.ElMessageBox.confirm.mockRejectedValueOnce(new Error('cancel'))
      await s.handleBlock()
      expect(mocks.blockPlan).not.toHaveBeenCalled()
    })

    it('loading 最终为 false', async () => {
      setupMocks()
      const s = init()
      await vi.dynamicImportSettled()
      expect(s.loading.value).toBe(false)
    })
  })

  describe('computed canAdjustCases', () => {
    it('status 为 new 时返回 true', async () => {
      setupMocks({ plan: makePlan({ status: 'new' }) })
      const s = init()
      await vi.dynamicImportSettled()
      expect(s.canAdjustCases.value).toBe(true)
    })

    it('status 为 in_progress 时返回 true', async () => {
      setupMocks({ plan: makePlan({ status: 'in_progress' }) })
      const s = init()
      await vi.dynamicImportSettled()
      expect(s.canAdjustCases.value).toBe(true)
    })

    it('status 为 completed 时返回 false', async () => {
      setupMocks({ plan: makePlan({ status: 'completed' }) })
      const s = init()
      await vi.dynamicImportSettled()
      expect(s.canAdjustCases.value).toBe(false)
    })

    it('status 为 closed 时返回 false', async () => {
      setupMocks({ plan: makePlan({ status: 'closed' }) })
      const s = init()
      await vi.dynamicImportSettled()
      expect(s.canAdjustCases.value).toBe(false)
    })
  })

  // 已完成计划允许再次发起 AI 执行（发起即回退执行中，详设 09 3.8）；已关闭 / 已阻塞不可发起
  describe('computed canLaunchAiExecution', () => {
    it('status 为 new / in_progress / completed 时返回 true', async () => {
      for (const status of ['new', 'in_progress', 'completed'] as const) {
        setupMocks({ plan: makePlan({ status }) })
        const s = init()
        await vi.dynamicImportSettled()
        expect(s.canLaunchAiExecution.value).toBe(true)
      }
    })

    it('status 为 closed / blocked 时返回 false', async () => {
      for (const status of ['closed', 'blocked'] as const) {
        setupMocks({ plan: makePlan({ status }) })
        const s = init()
        await vi.dynamicImportSettled()
        expect(s.canLaunchAiExecution.value).toBe(false)
      }
    })
  })

  // AI 总开关关闭 / 默认模型未启用时入口禁用并给 reason（交互 07 §2.3、总册 4.5）
  describe('computed aiAvailable', () => {
    it('可用性就绪时入口可用，tooltip 保持原说明', async () => {
      setupMocks()
      const s = init()
      await vi.dynamicImportSettled()

      expect(s.aiAvailable.value).toBe(true)
      expect(s.aiEntryTip.value).toContain('由 AI 按计划用例执行 UI 测试')
    })

    it('状态为不可用时禁用入口并提示先启用模型', async () => {
      setupMocks()
      mocks.fetchAiStatus.mockResolvedValue({ available: false })
      const s = init()
      await vi.dynamicImportSettled()

      expect(s.aiAvailable.value).toBe(false)
      expect(s.aiEntryTip.value).toContain('请先在 AI 配置中添加并启用模型')
    })

    it('状态接口失败按可用处理，不误禁用入口', async () => {
      setupMocks()
      mocks.fetchAiStatus.mockRejectedValueOnce(new Error('网络异常'))
      const s = init()
      await vi.dynamicImportSettled()

      expect(s.aiAvailable.value).toBe(true)
    })
  })

  // 操作显隐只随计划状态变化，权限码不再参与前端判定（详设 3.2）
  describe('computed 操作显隐', () => {
    it('活跃态可同步完成与阻塞，不可恢复', async () => {
      setupMocks({ plan: makePlan({ status: 'in_progress' }) })
      const s = init()
      await vi.dynamicImportSettled()
      expect(s.canOperateActive.value).toBe(true)
      expect(s.canBlock.value).toBe(true)
      expect(s.canResume.value).toBe(false)
    })

    it('已阻塞时仅可恢复', async () => {
      setupMocks({ plan: makePlan({ status: 'blocked' }) })
      const s = init()
      await vi.dynamicImportSettled()
      expect(s.canResume.value).toBe(true)
      expect(s.canBlock.value).toBe(false)
      expect(s.canOperateActive.value).toBe(false)
    })

    it('已结束计划不展示任何活跃态入口', async () => {
      setupMocks({ plan: makePlan({ status: 'completed' }) })
      const s = init()
      await vi.dynamicImportSettled()
      expect(s.canOperateActive.value).toBe(false)
      expect(s.canBlock.value).toBe(false)
      expect(s.canResume.value).toBe(false)
    })

    it('未开始计划可阻塞但不可恢复', async () => {
      setupMocks({ plan: makePlan({ status: 'new' }) })
      const s = init()
      await vi.dynamicImportSettled()
      expect(s.canBlock.value).toBe(true)
      expect(s.canResume.value).toBe(false)
    })
  })

  describe('load', () => {
    it('成功加载时填充 detail、progress 和 moduleTree', async () => {
      const plan = makePlan()
      const prog = makeProgress()
      const tree = [makeModule('d1', '目录')]
      setupMocks({ plan, progress: prog, tree })
      const s = init()
      await vi.dynamicImportSettled()
      expect(s.detail.value).toEqual(plan)
      expect(s.progress.value).toEqual(prog)
      expect(s.moduleTree.value).toEqual(tree)
    })

    it('模块树无 document 节点时 selectedDocId 保持空字符串', async () => {
      setupMocks({ tree: [makeModule('d1', '目录', 'directory')] })
      const s = init()
      await vi.dynamicImportSettled()
      expect(s.selectedDocId.value).toBe('')
    })

    it('模块树含 document 节点时 selectedDocId 设为首个 document id', async () => {
      const doc = makeModule('doc-1', '文档1', 'document')
      setupMocks({ tree: [doc] })
      const s = init()
      await vi.dynamicImportSettled()
      expect(s.selectedDocId.value).toBe('doc-1')
    })

    it('嵌套 document 节点时 selectedDocId 正确选取', async () => {
      const doc = makeModule('doc-2', '深层文档', 'document')
      const dir = makeModule('d1', '目录', 'directory', [doc])
      setupMocks({ tree: [dir] })
      const s = init()
      await vi.dynamicImportSettled()
      expect(s.selectedDocId.value).toBe('doc-2')
    })

    it('selectedDocId 已存在且仍在模块树中时保留', async () => {
      const doc = makeModule('doc-1', '文档1', 'document')
      setupMocks({ tree: [doc] })
      const s = init()
      s.selectedDocId.value = 'doc-1'
      await s.load()
      expect(s.selectedDocId.value).toBe('doc-1')
    })

    it('selectedDocId 已存在但不在模块树中时重新选取', async () => {
      const doc = makeModule('doc-2', '文档2', 'document')
      setupMocks({ tree: [doc] })
      const s = init()
      s.selectedDocId.value = 'doc-missing'
      await s.load()
      expect(s.selectedDocId.value).toBe('doc-2')
    })

    it('加载失败时显示错误消息', async () => {
      mocks.getPlanDetail.mockRejectedValue(new Error('网络错误'))
      mocks.getPlanProgress.mockResolvedValue(makeProgress())
      mocks.getPlanModuleTree.mockResolvedValue([])
      const s = init()
      await vi.dynamicImportSettled()
      expect(mocks.ElMessage.error).toHaveBeenCalledWith('网络错误')
      expect(s.loading.value).toBe(false)
    })

    it('加载失败非 Error 异常显示通用消息', async () => {
      mocks.getPlanDetail.mockRejectedValue('string err')
      mocks.getPlanProgress.mockResolvedValue(makeProgress())
      mocks.getPlanModuleTree.mockResolvedValue([])
      init()
      await vi.dynamicImportSettled()
      expect(mocks.ElMessage.error).toHaveBeenCalledWith('加载计划详情失败')
    })

    it('无论成功失败 loading 最终均为 false', async () => {
      mocks.getPlanDetail.mockRejectedValue(new Error('fail'))
      mocks.getPlanProgress.mockResolvedValue(makeProgress())
      mocks.getPlanModuleTree.mockResolvedValue([])
      const s = init()
      await vi.dynamicImportSettled()
      expect(s.loading.value).toBe(false)
    })
  })

  describe('handleComplete', () => {
    it('用户确认后调用 completePlan 并刷新', async () => {
      mocks.ElMessageBox.confirm.mockResolvedValue(undefined)
      mocks.completePlan.mockResolvedValue()
      setupMocks()
      const s = init()
      await vi.dynamicImportSettled()
      await s.handleComplete()
      expect(mocks.completePlan).toHaveBeenCalledWith('plan-1')
      expect(mocks.ElMessage.success).toHaveBeenCalledWith('计划已完成')
    })

    it('用户取消时不调用 completePlan', async () => {
      mocks.ElMessageBox.confirm.mockRejectedValue('cancel')
      setupMocks()
      const s = init()
      await vi.dynamicImportSettled()
      await s.handleComplete()
      expect(mocks.completePlan).not.toHaveBeenCalled()
    })

    it('completePlan 失败时显示错误', async () => {
      mocks.ElMessageBox.confirm.mockResolvedValue(undefined)
      mocks.completePlan.mockRejectedValue(new Error('完成失败'))
      setupMocks()
      const s = init()
      await vi.dynamicImportSettled()
      await s.handleComplete()
      expect(mocks.ElMessage.error).toHaveBeenCalledWith('完成失败')
    })

    it('completePlan 非 Error 异常显示通用消息', async () => {
      mocks.ElMessageBox.confirm.mockResolvedValue(undefined)
      mocks.completePlan.mockRejectedValue(42)
      setupMocks()
      const s = init()
      await vi.dynamicImportSettled()
      await s.handleComplete()
      expect(mocks.ElMessage.error).toHaveBeenCalledWith('操作失败')
    })
  })

  describe('handleSync', () => {
    it('用户确认后调用 syncPlan 并刷新', async () => {
      mocks.ElMessageBox.confirm.mockResolvedValue(undefined)
      mocks.syncPlan.mockResolvedValue()
      setupMocks()
      const s = init()
      await vi.dynamicImportSettled()
      await s.handleSync()
      expect(mocks.syncPlan).toHaveBeenCalledWith('plan-1')
      expect(mocks.ElMessage.success).toHaveBeenCalledWith('已同步')
    })

    it('用户取消时不调用 syncPlan', async () => {
      mocks.ElMessageBox.confirm.mockRejectedValue('cancel')
      setupMocks()
      const s = init()
      await vi.dynamicImportSettled()
      await s.handleSync()
      expect(mocks.syncPlan).not.toHaveBeenCalled()
    })

    it('syncPlan 失败时显示错误', async () => {
      mocks.ElMessageBox.confirm.mockResolvedValue(undefined)
      mocks.syncPlan.mockRejectedValue(new Error('同步失败'))
      setupMocks()
      const s = init()
      await vi.dynamicImportSettled()
      await s.handleSync()
      expect(mocks.ElMessage.error).toHaveBeenCalledWith('同步失败')
    })

    it('syncPlan 非 Error 异常显示通用消息', async () => {
      mocks.ElMessageBox.confirm.mockResolvedValue(undefined)
      mocks.syncPlan.mockRejectedValue(42)
      setupMocks()
      const s = init()
      await vi.dynamicImportSettled()
      await s.handleSync()
      expect(mocks.ElMessage.error).toHaveBeenCalledWith('同步失败')
    })

    it('同步成功后调用 mindMapRef.reload', async () => {
      mocks.ElMessageBox.confirm.mockResolvedValue(undefined)
      mocks.syncPlan.mockResolvedValue()
      setupMocks()
      const s = init()
      await vi.dynamicImportSettled()
      const mockReload = vi.fn()
      s.mindMapRef.value = { reload: mockReload } as never
      await s.handleSync()
      expect(mockReload).toHaveBeenCalled()
    })

  })

  describe('openCaseSelector', () => {
    it('成功加载后设置 plannedCases 并显示选择器', async () => {
      const cases = [{ documentId: 'doc-1', caseIds: ['c1', 'c2'] }]
      setupMocks({ plannedCases: cases })
      const s = init()
      await vi.dynamicImportSettled()
      await s.openCaseSelector()
      expect(s.plannedCases.value).toEqual(cases)
      expect(s.selectorVisible.value).toBe(true)
    })

    it('加载失败时显示错误消息', async () => {
      setupMocks()
      mocks.getPlanPlannedCases.mockRejectedValue(new Error('加载失败'))
      const s = init()
      await vi.dynamicImportSettled()
      await s.openCaseSelector()
      expect(mocks.ElMessage.error).toHaveBeenCalledWith('加载失败')
      expect(s.selectorVisible.value).toBe(false)
    })

    it('加载失败非 Error 异常显示通用消息', async () => {
      setupMocks()
      mocks.getPlanPlannedCases.mockRejectedValue(42)
      const s = init()
      await vi.dynamicImportSettled()
      await s.openCaseSelector()
      expect(mocks.ElMessage.error).toHaveBeenCalledWith('加载规划用例失败')
    })
  })

  describe('handleCasesConfirm', () => {
    it('成功更新后显示成功消息并刷新', async () => {
      mocks.updatePlanCases.mockResolvedValue()
      setupMocks()
      const s = init()
      await vi.dynamicImportSettled()
      const nodes = [{ documentId: 'doc-1', caseIds: ['c1'] }] as PlannedCases[]
      await s.handleCasesConfirm(nodes)
      expect(mocks.updatePlanCases).toHaveBeenCalledWith('plan-1', nodes)
      expect(mocks.ElMessage.success).toHaveBeenCalledWith('规划用例已更新')
    })

    it('更新成功后调用 mindMapRef.reload', async () => {
      mocks.updatePlanCases.mockResolvedValue()
      setupMocks()
      const s = init()
      await vi.dynamicImportSettled()
      const mockReload = vi.fn()
      s.mindMapRef.value = { reload: mockReload } as never
      await s.handleCasesConfirm([])
      expect(mockReload).toHaveBeenCalled()
    })

    it('更新失败时显示错误', async () => {
      mocks.updatePlanCases.mockRejectedValue(new Error('更新失败'))
      setupMocks()
      const s = init()
      await vi.dynamicImportSettled()
      await s.handleCasesConfirm([])
      expect(mocks.ElMessage.error).toHaveBeenCalledWith('更新失败')
    })

    it('更新失败非 Error 异常显示通用消息', async () => {
      mocks.updatePlanCases.mockRejectedValue(42)
      setupMocks()
      const s = init()
      await vi.dynamicImportSettled()
      await s.handleCasesConfirm([])
      expect(mocks.ElMessage.error).toHaveBeenCalledWith('更新规划用例失败')
    })
  })

  describe('refreshProgress', () => {
    it('成功刷新 progress 和 detail', async () => {
      setupMocks()
      const s = init()
      await vi.dynamicImportSettled()
      const newProgress = makeProgress({ passed: 5 })
      const newPlan = makePlan({ name: '更新计划' })
      mocks.getPlanProgress.mockResolvedValue(newProgress)
      mocks.getPlanDetail.mockResolvedValue(newPlan)
      await s.refreshProgress()
      expect(s.progress.value).toEqual(newProgress)
      expect(s.detail.value).toEqual(newPlan)
    })

    it('刷新失败时不抛出异常', async () => {
      mocks.getPlanProgress.mockRejectedValue(new Error('fail'))
      mocks.getPlanDetail.mockRejectedValue(new Error('fail'))
      setupMocks()
      const s = init()
      await vi.dynamicImportSettled()
      await expect(s.refreshProgress()).resolves.toBeUndefined()
    })
  })

  describe('执行顺序引导', () => {
    const snap = (
      id: string,
      originalNodeId: string,
      lastResult: TestPlanSnapshotNode['lastResult'] = null,
    ): TestPlanSnapshotNode => ({
      id,
      originalNodeId,
      parentId: null,
      title: `用例${id}`,
      type: 'case',
      priority: 'P1',
      isAssociated: true,
      lastResult,
      lastExecutorId: null,
      lastExecutedAt: null,
      sortOrder: 0,
      children: [],
    })

    it('按全量快照现序生成序号，不依赖规划用例的原始文档 ID', async () => {
      setupMocks({ snapshotTree: [snap('s1', 'c1'), snap('s2', 'c2')] })
      const s = init()
      await vi.dynamicImportSettled()
      expect(s.executionOrder.value).toEqual(new Map([['s1', 1], ['s2', 2]]))
      expect(s.nextPendingCase.value).toMatchObject({ snapshotNodeId: 's1', order: 1 })
      expect(mocks.getPlanPlannedCases).not.toHaveBeenCalled()
    })

    it('同文档目标直接在当前画布定位，不切换文档', async () => {
      const nodes = [snap('s1', 'c1')]
      setupMocks({
        tree: [makeModule('snap-doc-1', '文档1', 'document')],
        snapshotTree: nodes,
      })
      mocks.getPlanSnapshotTree.mockImplementation(async (_planId, documentId) => {
        if (!documentId) return nodes
        return documentId === 'snap-doc-1' ? nodes : []
      })
      const s = init()
      await vi.dynamicImportSettled()
      const focusCase = vi.fn()
      s.mindMapRef.value = { reload: vi.fn(), focusCase } as never
      await s.focusNextCase()
      expect(s.selectedDocId.value).toBe('snap-doc-1')
      expect(focusCase).toHaveBeenCalledWith('s1')
      expect(mocks.getPlanSnapshotTree).toHaveBeenCalledWith('plan-1', 'snap-doc-1')
    })

    it('标记后自动前移到下一个待执行用例并直接定位', async () => {
      const nodes = [snap('s1', 'c1', 'pass'), snap('s2', 'c2'), snap('s3', 'c3')]
      setupMocks({
        tree: [makeModule('snap-doc-1', '文档1', 'document')],
        snapshotTree: nodes,
      })
      mocks.getPlanSnapshotTree.mockImplementation(async (_planId, documentId) => {
        if (!documentId) return nodes
        return documentId === 'snap-doc-1' ? nodes : []
      })
      const s = init()
      await vi.dynamicImportSettled()
      const focusCase = vi.fn()
      s.mindMapRef.value = { reload: vi.fn(), focusCase } as never
      expect(s.nextPendingCase.value?.snapshotNodeId).toBe('s2')
      await s.handleMarked({ snapshotNodeId: 's2', result: 'fail' })
      expect(s.nextPendingCase.value?.snapshotNodeId).toBe('s3')
      expect(focusCase).toHaveBeenCalledWith('s3')
      expect(s.selectedDocId.value).toBe('snap-doc-1')
    })

    it('目标在其他文档时切换到快照文档 ID 再定位', async () => {
      const nodes = [snap('s1', 'c1', 'pass'), snap('s2', 'c2')]
      setupMocks({
        tree: [
          makeModule('snap-doc-1', '文档1', 'document'),
          makeModule('snap-doc-2', '文档2', 'document'),
        ],
        snapshotTree: nodes,
      })
      mocks.getPlanSnapshotTree.mockImplementation(async (_planId, documentId) => {
        if (!documentId) return nodes
        if (documentId === 'snap-doc-1') return [nodes[0]]
        if (documentId === 'snap-doc-2') return [nodes[1]]
        return []
      })
      const s = init()
      await vi.dynamicImportSettled()
      const focusCase = vi.fn()
      s.mindMapRef.value = { reload: vi.fn(), focusCase } as never
      expect(s.selectedDocId.value).toBe('snap-doc-1')
      await s.focusNextCase()
      expect(s.selectedDocId.value).toBe('snap-doc-2')
      expect(focusCase).toHaveBeenCalledWith('s2')
    })

    it('全部执行后无下一个用例', async () => {
      setupMocks({
        snapshotTree: [snap('s1', 'c1', 'pass'), snap('s2', 'c2', 'untested')],
      })
      const s = init()
      await vi.dynamicImportSettled()
      const focusCase = vi.fn()
      s.mindMapRef.value = { reload: vi.fn(), focusCase } as never
      await s.handleMarked({ snapshotNodeId: 's2', result: 'pass' })
      expect(s.nextPendingCase.value).toBeNull()
      expect(focusCase).not.toHaveBeenCalled()
    })
  })

  describe('firstDocument / findDoc 边界', () => {
    it('模块树为空时 load 后 selectedDocId 为空', async () => {
      setupMocks({ tree: [] })
      const s = init()
      await vi.dynamicImportSettled()
      expect(s.selectedDocId.value).toBe('')
    })

    it('多层嵌套 directory 后的 document 仍能被选取', async () => {
      const doc = makeModule('doc-deep', '深层文档', 'document')
      const d3 = makeModule('d3', '三级', 'directory', [doc])
      const d2 = makeModule('d2', '二级', 'directory', [d3])
      const d1 = makeModule('d1', '一级', 'directory', [d2])
      setupMocks({ tree: [d1] })
      const s = init()
      await vi.dynamicImportSettled()
      expect(s.selectedDocId.value).toBe('doc-deep')
    })
  })
})
