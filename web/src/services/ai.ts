import { get, post } from '@/services'
import type {
  AiProposalConfirmPayload,
  AiProposalConfirmReceipt,
  AiStatus,
  AiTaskDetail,
  AiTaskDetailQuery,
  AiTaskEventsQuery,
  AiTaskEventsResult,
  AiTaskItem,
  AiTaskLatestQuery,
  AiTaskPageQuery,
  AiTaskProposalPayload,
  AiTaskType,
  RunnerInstanceMine,
  UiActionLogsQuery,
  UiActionLogsResult,
  UiScreenshotAccess,
  UiVerdictReview,
  UiVerdictReviewSubmitPayload,
  UiVerdictReviewsResult,
} from '@/types'
import type { PageResult } from '@/types'

/** 业务端 AI 可用性（详设 3.2）：登录即可，路径不属业务域，请求上下文按 scope=none 不带头 */
export function fetchAiStatus(): Promise<AiStatus> {
  return get('/ai/status')
}

/** 提交任务（详设 3.6.2，创建即启动）：input 按任务类型分发校验；waitSeconds ∈ [0,10] 同步等待快路径 */
export function submitAiTask(
  type: AiTaskType,
  input: Record<string, unknown> = {},
  waitSeconds = 0,
): Promise<AiTaskItem> {
  return post('/ai/tasks', { type, input, waitSeconds })
}

/** 任务列表（详设 3.6.3）：项目范围经 X-Active-Project 头过滤，未附带则返回本人提交的任务 */
export function fetchAiTasks(params: AiTaskPageQuery): Promise<PageResult<AiTaskItem>> {
  return get('/ai/tasks', { ...params })
}

/** 进行中任务计数（详设 3.6.3）：顶栏指示器轮询专用，status = running 语义 */
export function fetchAiRunningCount(): Promise<{ count: number }> {
  return get('/ai/tasks/running-count')
}

/** 任务详情（详设 3.6.3）：指定执行（缺省最新）+ 全部执行摘要 + 提案清单 + documentMeta */
export function fetchAiTask(taskId: string, params: AiTaskDetailQuery = {}): Promise<AiTaskDetail> {
  return get(`/ai/tasks/${taskId}`, Object.keys(params).length > 0 ? { ...params } : undefined)
}

/** 按文档 / 节点 / 评审 / 计划查询最近一次任务（详设 3.6.3）：无匹配时 data 为 null，按类型择一匹配 */
export function fetchLatestAiTask(
  type: AiTaskType,
  params: AiTaskLatestQuery,
): Promise<AiTaskDetail | null> {
  return get(`/ai/tasks/${type}/latest`, { ...params })
}

/** 提案详情（详设 3.6.3）：完整内容，键在指定执行的提案中定位（缺省最新一次执行） */
export function fetchAiProposal(
  taskId: string,
  proposalKey: string,
  executionId?: string,
): Promise<AiTaskProposalPayload> {
  return get(`/ai/tasks/${taskId}/proposals/${encodeURIComponent(proposalKey)}`,
    executionId ? { executionId } : {})
}

/** 轨迹查询（详设 3.6.4）：afterSeq 游标增量，默认 200 上限 500 */
export function fetchAiTaskEvents(
  taskId: string,
  executionId: string,
  params: AiTaskEventsQuery = {},
): Promise<AiTaskEventsResult> {
  return get(`/ai/tasks/${taskId}/executions/${executionId}/events`, { ...params })
}

/** UI 执行动作明细分页（详设 09 §3.10）：按 seq 升序，observation 仅失败与判定行展开 */
export function fetchAiActionLogs(
  taskId: string,
  params: UiActionLogsQuery = {},
): Promise<UiActionLogsResult> {
  return get(`/ai/tasks/${taskId}/action-logs`, { ...params })
}

/** 截图对象 key 换签（详设 09 §3.10）：URL 只用于即时渲染，不持久化 */
export function fetchUiScreenshotAccess(taskId: string, ref: string): Promise<UiScreenshotAccess> {
  return get(`/ai/tasks/${encodeURIComponent(taskId)}/screenshots/access-url`, { ref })
}

/** 判定复核清单（详设 09 §3.10.1）：executionId 缺省最新；非 UI 任务或无 AI 判定返回空集合 */
export function fetchUiVerdictReviews(
  taskId: string,
  executionId?: string,
): Promise<UiVerdictReviewsResult> {
  return get(`/ai/tasks/${taskId}/verdict-reviews`, executionId ? { executionId } : {})
}

/** 提交复核结论（详设 09 §3.10.1）：recordId 必须命中当前执行且未复核，否则 1000011053 */
export function submitUiVerdictReview(
  taskId: string,
  recordId: string,
  payload: UiVerdictReviewSubmitPayload,
): Promise<UiVerdictReview> {
  return post(`/ai/tasks/${taskId}/verdict-reviews/${recordId}`, payload)
}

/** 本机执行端状态（详设 09 §3.12）：无实例返回 null，按 none 作用域不携带上下文头 */
export function fetchRunnerInstanceMine(): Promise<RunnerInstanceMine | null> {
  return get('/ai/runner-instances/mine')
}

/** 终止执行（详设 3.6.4）：仅 running / waiting_confirmation 可终止，否则 1000018127 */
export function abortAiExecution(taskId: string, executionId: string): Promise<AiTaskDetail> {
  return post(`/ai/tasks/${taskId}/executions/${executionId}/abort`)
}

/** 再次执行（详设 3.6.4）：沿用同一任务新建执行实例，反馈并入任务输入随新执行下发 */
export function reExecuteAiTask(taskId: string, feedback?: string): Promise<AiTaskDetail> {
  return post(`/ai/tasks/${taskId}/executions`, feedback ? { feedback } : {})
}

/** 提案确认（详设 3.6.5）：批量逐项，整体 200 + 逐项成败回执 */
export function confirmAiProposals(
  taskId: string,
  payload: AiProposalConfirmPayload,
): Promise<AiProposalConfirmReceipt> {
  return post(`/ai/tasks/${taskId}/proposals/confirm`, payload)
}
