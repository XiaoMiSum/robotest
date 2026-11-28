import type { CaseNodeType } from '../shared'
import type { RequirementRef } from '../../requirement'
import type { SelectedCaseNode } from './case'

/** 计划编辑载荷（字段可选，沿用后端部分更新语义） */
export interface TestPlanUpdatePayload {
  name?: string
  description?: string
  executorId?: string
  startTime?: string | null
  endTime?: string | null
  /** 仅选中有效环境时提交；空值按不修改处理，避免误清已有绑定 */
  environmentId?: string
  requirementIds?: string[]
  /** 仅在关联需求集合变化且用户确认后为 true */
  replan?: boolean
}

/** 计划创建载荷（列表页创建共用） */
export interface TestPlanCreatePayload {
  name: string
  description?: string
  executorId?: string
  startTime?: string | null
  endTime?: string | null
  environmentId?: string
  /** 关联需求；服务端按需求反查关联用例，未关联用例时允许创建空计划 */
  requirementIds: string[]
  /** 显式选中的用例（AI 助手链路使用，创建面板不再提交） */
  selectedNodes?: SelectedCaseNode[]
}

/** 计划状态（blocked 为阻塞态，仅负责人可恢复为 in_progress） */
export type PlanStatus = 'new' | 'in_progress' | 'completed' | 'blocked' | 'closed'

/** 计划环境绑定：历史自由文本只读回显，不自动匹配环境实体（详设 3.9） */
export interface TestPlanEnvironment {
  environmentId: string | null
  environmentName: string | null
  legacyEnvironmentText: string | null
}

/** 测试计划列表项 */
export interface TestPlanListItem {
  id: string
  name: string
  status: PlanStatus
  environment: TestPlanEnvironment | null
  startTime: string | null
  endTime: string | null
  executor: { id: string; name: string } | null
  createdAt: string
  totalAssociated: number
  passed: number
  progressPercent: number
  passRate: number
  /** 关联需求数量（需求已删除时不计数） */
  requirementCount: number
}

/** 测试计划详情 */
export interface TestPlanDetail {
  id: string
  name: string
  description: string | null
  status: PlanStatus
  environment: TestPlanEnvironment | null
  startTime: string | null
  endTime: string | null
  executor: { id: string; name: string } | null
  createdAt: string
  /** 关联需求（按创建时所选顺序，需求已删除时跳过） */
  requirements: RequirementRef[]
  /** 关联需求原始 ID（含已删除需求），供编辑表单判定集合变化 */
  requirementIds: string[]
}

/** 手动标记四态：跳过仅由 AI 执行产生，服务端拒绝人工提交 skipped */
export type ManualExecutionResult = 'pass' | 'fail' | 'block' | 'untested'

/** 五态：手动四态 + AI 专属跳过 */
export type ExecutionResult = ManualExecutionResult | 'skipped'

/** 计划快照节点 */
export interface TestPlanSnapshotNode {
  id: string
  originalNodeId: string | null
  parentId: string | null
  title: string
  type: CaseNodeType
  priority: string | null
  isAssociated: boolean
  lastResult: ExecutionResult | null
  lastExecutorId: string | null
  lastExecutedAt: string | null
  sortOrder: number
  children: TestPlanSnapshotNode[]
}

/** 计划执行进度 */
export interface TestPlanProgress {
  totalAssociated: number
  passed: number
  failed: number
  blocked: number
  skipped: number
  untested: number
  progressPercent: number
}

/** 执行记录 */
export interface ExecutionRecord {
  id: string
  snapshotNodeId: string
  executorId: string
  executorName: string
  result: ExecutionResult
  note: string | null
  executedAt: string
  createdAt: string
}
