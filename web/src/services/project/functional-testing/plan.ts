import { get, post, put, del } from '@/services'
import type {
  ManualExecutionResult,
  PageResult,
  PlannedCases,
  PlanStatus,
  SnapshotModule,
  TestPlanCreatePayload,
  TestPlanDetail,
  TestPlanUpdatePayload,
  TestPlanListItem,
  TestPlanProgress,
  TestPlanSnapshotNode,
  UiExecPrecheck,
} from '@/types'

// ==================== 测试计划 ====================

export function fetchPlans(params: {
  status?: PlanStatus | ''
  keyword?: string
  pageNo?: number
  pageSize?: number
}): Promise<PageResult<TestPlanListItem>> {
  return get('/project/plans', { ...params })
}

export function createPlan(data: TestPlanCreatePayload): Promise<TestPlanDetail> {
  return post('/project/plans', data)
}

export function getPlanDetail(id: string): Promise<TestPlanDetail> {
  return get(`/project/plans/${id}`)
}

export function updatePlan(id: string, data: TestPlanUpdatePayload): Promise<TestPlanDetail> {
  return put(`/project/plans/${id}`, data)
}

export function getPlanSnapshotTree(
  id: string,
  documentId?: string,
): Promise<TestPlanSnapshotNode[]> {
  return get(`/project/plans/${id}/modules`, documentId ? { documentId } : undefined)
}

export function getPlanModuleTree(id: string): Promise<SnapshotModule[]> {
  return get(`/project/plans/${id}/module-tree`)
}

export function getPlanPlannedCases(id: string): Promise<PlannedCases[]> {
  return get(`/project/plans/${id}/cases`)
}

export function updatePlanCases(id: string, selectedNodes: PlannedCases[]): Promise<void> {
  return put(`/project/plans/${id}/cases`, { selectedNodes })
}

export function submitExecutionRecord(
  planId: string,
  data: { snapshotNodeId: string; result: ManualExecutionResult; note?: string },
): Promise<void> {
  return post(`/project/plans/${planId}/records`, data)
}

export function syncPlan(id: string): Promise<void> {
  return post(`/project/plans/${id}/sync`)
}

export function completePlan(id: string): Promise<void> {
  return post(`/project/plans/${id}/complete`)
}

/** 阻塞：未开始/进行中 → 已阻塞（仅负责人，后端 1000011020/1000011025 兜底） */
export function blockPlan(id: string): Promise<void> {
  return post(`/project/plans/${id}/block`)
}

/** 恢复：已阻塞 → 执行中（仅负责人，后端 1000011024 兜底） */
export function resumePlan(id: string): Promise<void> {
  return post(`/project/plans/${id}/resume`)
}

export function deletePlan(id: string): Promise<void> {
  return del(`/project/plans/${id}`)
}

export function getPlanProgress(id: string): Promise<TestPlanProgress> {
  return get(`/project/plans/${id}/progress`)
}

/** AI 执行发起前只读预检（详设 09 §3.7）：不写库、不抢占执行端 */
export function fetchAiExecPrecheck(planId: string): Promise<UiExecPrecheck> {
  return get(`/project/plans/${encodeURIComponent(planId)}/ai-exec/precheck`)
}
