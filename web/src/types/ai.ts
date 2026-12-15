/**
 * AI 任务类型层（总册 3.6 任务 · 执行 · 提案三资源）。
 * 状态机与字段以 server 端 Constants / AiTask*DTO 为唯一事实源。
 */

/** 任务状态（Constants.AiTaskFlowStatus）：running → proposals_ready → closed；中止为 aborted */
export type AiTaskStatus = 'running' | 'proposals_ready' | 'closed' | 'aborted'

/** 执行状态（Constants.AiTaskExecutionStatus）：running →（waiting_confirmation）→ succeeded / aborted */
export type AiTaskExecutionStatus = 'running' | 'waiting_confirmation' | 'succeeded' | 'aborted'

/** 轨迹事件类型（Constants.AiTraceEventType，只增不改） */
export type AiTraceEventType =
  | 'plan'
  | 'ai_decision'
  | 'tool_call'
  | 'tool_result'
  | 'proposal_emitted'
  | 'status_change'

/**
 * 提案确认状态（Constants.AiProposalConfirmStatus + 总册 3.6.3 回填）：
 * pending / not_applicable 为提案侧状态，adopted 等为已有采纳记录回填的动作。
 */
export type AiProposalConfirmStatus =
  | 'pending'
  | 'not_applicable'
  | 'adopted'
  | 'adopted_edited'
  | 'rejected'

/** 提案采纳动作（Constants.AiProposalAction） */
export type AiProposalAction = 'adopted' | 'adopted_edited' | 'rejected'

/** 任务类型（Constants.AiTaskType，单一事实源） */
export type AiTaskType =
  | 'requirement_import'
  | 'case_optimize'
  | 'mindmap_case_generation'
  | 'plan_order'
  | 'assistant_parse'
  | 'vector_reindex'
  | 'review_case_review'
  | 'bug_draft_suggest'
  | 'ui_execution'

/** 终止原因（terminate_code / terminate_msg 响应投影，10 位错误码） */
export interface AiTaskTerminateReason {
  code: number | null
  msg: string | null
}

/** 预算快照（总册 2.6.2）：类型默认 + 请求下调，执行期不可调高 */
export interface AiTaskBudget {
  maxSteps?: number | null
  maxTokens?: number | null
  maxCost?: number | null
}

/** 执行消耗（详设 3.6.3 consumed） */
export interface AiTaskConsumed {
  durationMs: number | null
  tokensIn: number | null
  tokensOut: number | null
  cost: number | null
}

/** 计划步骤快照（plan，AI 自主规划的展示参考，不作为执行依据） */
export interface AiTaskPlanSnapshot {
  steps?: string[]
  [key: string]: unknown
}

/** 任务执行（AiTaskExecutionRespDTO）：步数、预算、消耗、计划与执行级终止原因 */
export interface AiTaskExecutionItem {
  executionId: string
  /** 同任务内第几次执行（首次 1，再次执行自增） */
  seq: number | null
  status: AiTaskExecutionStatus
  steps: number | null
  budget: AiTaskBudget | null
  consumed: AiTaskConsumed | null
  plan: AiTaskPlanSnapshot | null
  terminateReason: AiTaskTerminateReason | null
  /** 执行批次列表标注（详情接口下发） */
  createdAt?: string | null
  proposalCount?: number | null
}

/** 文档级识别元数据（详设 3.6.3 documentMeta）：导入任务识别版本与依据引语 */
export interface AiTaskDocumentMeta {
  detectedVersion: string | null
  versionEvidence: string | null
}

/** 提案清单摘要（详设 3.6.3 proposals，不含 content） */
export interface AiTaskProposalSummary {
  /** 提案在本次执行产出中的定位键 */
  key: string
  kind: string
  title: string | null
  /** 树形提案的父提案键，非树形为 null */
  parentKey: string | null
  confirmStatus: AiProposalConfirmStatus
  /** 采纳记录 note（驳回原因），无采纳记录为 null */
  note: string | null
}

/** 提案详情（详设 3.6.3 提案详情端点）：结构化产物 + 证据链 */
export interface AiTaskProposalPayload extends AiTaskProposalSummary {
  content: Record<string, unknown>
}

/** 任务响应（AiTaskRespDTO）：列表项以 latestExecution 摘要呈现 */
export interface AiTaskItem {
  taskId: string
  /** 提交 / 再次执行响应携带本次执行 ID，其余场景为 null */
  executionId: string | null
  type: string
  /** 提交创建时按「类型描述 - 来源标题」生成，执行不改写（存量空串按类型名兜底） */
  title: string
  status: AiTaskStatus
  /** 提交 / 再次执行响应携带本次签发的预算快照，其余场景为 null */
  budget: AiTaskBudget | null
  /** 列表与详情的最新一次执行，提交响应为 null */
  latestExecution: AiTaskExecutionItem | null
  submittedBy: string | null
  /** 任务级 token 汇总（跨全部执行累加） */
  tokensIn: number | null
  tokensOut: number | null
  createdAt: string
  /** 任务级终止原因（aborted 时携带），其余状态为 null */
  terminateReason: AiTaskTerminateReason | null
}

/** 任务详情（详设 3.6.3）：列表项外另附 documentMeta、resultMeta 与最新执行的提案清单 */
export interface AiTaskDetail extends AiTaskItem {
  /** result_meta 原始值（确认面板预填数据源） */
  resultMeta: Record<string, unknown> | null
  /** 失败 / 取消的过程补充记录（中断阶段、已处理条目、消耗等，详设 09 §2.2） */
  abortMeta?: Record<string, unknown> | null
  documentMeta: AiTaskDocumentMeta | null
  /** 当前执行（缺省最新）的提案清单摘要，非完成态为 null */
  proposals: AiTaskProposalSummary[] | null
  /** 全部执行摘要（seq 倒序），供业务面板切换执行批次；列表 / 提交响应为 null */
  executions?: AiTaskExecutionItem[] | null
}

/** 任务详情按执行查看参数（缺省最新执行） */
export interface AiTaskDetailQuery {
  executionId?: string
}

/** AI 决策请求摘要（detail.rawRequest，仅业务上下文与工具名，不含密钥） */
export interface AiTraceRawRequest {
  model: string | null
  promptScene: string | null
  context: {
    taskType: string | null
    input: unknown
    feedback: string | null
    /** UI 执行等业务场景的其余上下文（caseNodeId / step / observation 等）按原样透传 */
    [key: string]: unknown
  }
  tools: string[]
}

/** AI 决策完整模型响应（detail.rawResponse） */
export interface AiTraceRawResponse {
  content: string | null
  toolCalls: Array<{ id: string; name: string; arguments: string }>
  finishReason: string | null
  usage: Record<string, unknown>
}

/** 轨迹事件行（详设 3.6.4 events，只增不改） */
export interface AiTaskTraceEvent {
  seq: number
  eventType: AiTraceEventType
  summary: string | null
  detail: Record<string, unknown> | null
  createdAt: string
}

/** 轨迹查询响应：items 按 seq 升序，nextSeq 为下次请求的 afterSeq 游标 */
export interface AiTaskEventsResult {
  items: AiTaskTraceEvent[]
  nextSeq: number | null
}

/** 任务列表查询参数（type / status 精确筛选） */
export interface AiTaskPageQuery {
  type?: string
  status?: string
  pageNo?: number
  pageSize?: number
}

/** 按文档 / 节点 / 评审 / 计划查询最近一次任务的参数（详设 3.6.3）：按传入的定位字段匹配 */
export interface AiTaskLatestQuery {
  documentId?: string
  nodeId?: string
  reviewId?: string
  planId?: string
}

/** 轨迹查询参数（afterSeq 游标，默认 0；pageSize 默认 200 上限 500） */
export interface AiTaskEventsQuery {
  afterSeq?: number
  pageSize?: number
}

/** 提案确认项（content 仅 adopted_edited 携带编辑后内容，note 仅 rejected 携带） */
export interface AiProposalConfirmItem {
  key: string
  action: AiProposalAction
  content?: Record<string, unknown>
  note?: string
}

/** 确认面板落库目标（systemVersion null=未设置回退、空白串=显式清空，详设 4.5） */
export interface AiProposalConfirmTarget {
  systemVersion?: string
  moduleId?: string
  position?: string
  /** 承接的用例文档（用例优化），缺省回退任务入参 documentId */
  documentId?: string
  /** 承接的测试计划（执行顺序建议），缺省回退任务入参 planId */
  planId?: string
  /** 推荐轮次（执行顺序建议） */
  round?: number
}

export interface AiProposalConfirmPayload {
  items: AiProposalConfirmItem[]
  /** 目标执行：审核旧执行时携带，采纳记录归属该执行；缺省按最新执行 */
  executionId?: string
  target?: AiProposalConfirmTarget
}

/** 逐项回执（整体 200，逐项成败；请求级错误才返回错误码） */
export interface AiProposalConfirmResult {
  key: string
  action: string
  success: boolean
  createdId: string | null
  errorCode: number | null
  errorMsg: string | null
}

/** 审核面板逐项回执（结果与展示标题合流，供各业务面板回执组件复用） */
export interface ConfirmItemResult {
  key: string
  title: string
  action: string
  success: boolean
  errorCode: number | null
  errorMsg: string
  /** 落库资源 id（承接服务返回新建资源时用于成功跳转等后续动作） */
  createdId: string | null
}

export interface AiProposalConfirmReceipt {
  results: AiProposalConfirmResult[]
}

// ==================== 辅助建议（辅助功能详设 3.2–3.4） ====================

/** 辅助任务类型（脑图工具栏、计划详情与评审详情各自发起，提案形态见详设 3.2–3.4 与 AI 评审 3.4） */
export type AiAssistTaskType =
  | 'case_optimize'
  | 'mindmap_case_generation'
  | 'plan_order'
  | 'review_case_review'

/** 来源引用（详设 3.2 / 3.3）：用例优化带 quote，执行顺序建议不带 */
export interface AiAssistSourceRef {
  id: string
  title: string
  quote: string
}

/** 节点级操作指令（辅助功能详设 3.2）：更新按 nodeId 原地改写，新增按 parentId 挂子节点 */
export type AiCaseOptimizeField = 'title' | 'priority' | 'tags'
export type AiCaseOptimizeNodeType = 'precondition' | 'step' | 'expected' | 'normal'

export interface AiCaseOptimizeUpdateOperation {
  op: 'update'
  nodeId: string
  field: AiCaseOptimizeField
  /** 归一为列表：title / priority 单元素，tags 多元素 */
  existing: string[]
  suggested: string[]
  path: string
  reason: string
}

export interface AiCaseOptimizeAddOperation {
  op: 'add'
  parentId: string
  nodeType: AiCaseOptimizeNodeType
  title: string
  path: string
  reason: string
}

export type AiCaseOptimizeOperation = AiCaseOptimizeUpdateOperation | AiCaseOptimizeAddOperation

export interface AiCaseOptimizeOperationSuggestion {
  nodeId: string
  operations: AiCaseOptimizeOperation[]
  sourceRefs: AiAssistSourceRef[]
}

/** 顺序建议条目（详设 3.4）：suggestedRank 已连续化，覆盖计划全部关联用例 */
export interface AiPlanOrderItem {
  nodeId: string
  caseTitle: string
  suggestedRank: number
  reason: string
}

/** 脑图生成用例提案（详设 3.4）：逐用例一条，含完整属性与来源引用 */
export interface AiCaseGenerationSuggestion {
  priority: string
  precondition: string[]
  steps: string[]
  expected: string[]
  tags: string[]
  sourceRefs: AiAssistSourceRef[]
}

export interface AiPlanOrderSuggestion {
  planId: string
  items: AiPlanOrderItem[]
  beforeOrder: string[]
  afterOrder: string[]
}

/** AI 评审问题项（AI 评审详设 3.4）：suggestedMark = fail 时至少一项 */
export interface AiReviewIssue {
  severity: 'high' | 'medium' | 'low'
  category: string
  description: string
  path: string
}

/** AI 评审建议（AI 评审详设 3.4）：逐用例一条，snapshotNodeId 为采纳定位锚点 */
export interface AiReviewSuggestion {
  reviewId: string
  snapshotNodeId: string
  caseTitle: string
  suggestedMark: 'pass' | 'fail'
  reason: string
  issues: AiReviewIssue[]
  sourceRefs: AiAssistSourceRef[]
}

export type AiAssistSuggestion =
  | AiCaseOptimizeOperationSuggestion
  | AiCaseGenerationSuggestion
  | AiPlanOrderSuggestion
  | AiReviewSuggestion

// ==================== UI 执行批次（详设 09 §3.7–3.10 / 交互 07 §2.3–2.5） ====================

/** 阻断分级由服务端 blockType 决定，前端不靠文案推断（交互 07 §2.3） */
export type UiExecBlockType = 'hard' | 'correctable'

export type UiExecBlockReason =
  | 'ai_disabled'
  | 'plan_not_allowed'
  | 'ui_execution_unavailable'
  | 'duplicate_running'
  | 'no_runner'
  | 'runner_busy'
  | 'environment_required'
  | 'no_candidate'
  | 'no_plan_cases'

export interface UiExecModelOption {
  id: string
  name: string
  isDefault: boolean
  /** 由底座 capabilities.vision 映射；兼容信息字段，不影响发起与模型调用 */
  imageInput: boolean
}

export interface UiExecEnvironmentOption {
  id: string
  name: string
  isDefault: boolean
}

export interface UiExecCaseItem {
  id: string
  title: string
  priority: string
  documentId: string
  lastResult: string
  /** 目标状态未知时不得默认勾选，须先人工核实 */
  actionOutcomeUnknown: boolean
}

export interface UiExecParams {
  stepActionLimit: number
  stepActionLimitMax: number
  batchActionLimit: number
  batchActionLimitMax: number
  batchTokenLimit: number
  batchCostLimit: number
}

export interface UiExecRunnerSnapshot {
  available: boolean
  busy: boolean
  /** cli / desktop-hosted / null */
  preferred: string | null
  count: number
  capacity: number
  busyCount: number
}

export interface UiExecPrecheck {
  runnable: boolean
  blockReason: UiExecBlockReason | null
  blockType: UiExecBlockType | null
  correctableActions: string[]
  snapshotRevision: string | null
  scopes: string[]
  /** 硬阻断可能发生在字段装载之前，列表与配置一律按可空消费 */
  models: UiExecModelOption[] | null
  environments: UiExecEnvironmentOption[] | null
  boundEnvironmentId: string | null
  boundEnvironmentName: string | null
  /** 历史自由文本只读回显，不参与环境实体匹配 */
  legacyEnvironmentText: string | null
  totalAssociated: number
  candidateCount: number
  cases: UiExecCaseItem[] | null
  params: UiExecParams | null
  runner: UiExecRunnerSnapshot | null
  progress: { runningTaskId: string | null } | null
}

/** ui_execution 提交输入：all 不附 caseIds，selected 必须非空（详设 09 §3.8） */
export interface UiExecSubmitInput {
  planId: string
  scope: 'all' | 'selected'
  snapshotRevision: string
  environmentId: string
  modelId: string
  stepActionLimit: number
  batchActionLimit: number
  batchTokenLimit: number
  batchCostLimit: number
  caseIds?: string[]
}

/** 批次进度事件（events detail.kind=ui_progress） */
export interface UiProgressDetail {
  kind: 'ui_progress'
  status: string
  nodeId: string
  caseSort: number
  /** 用例标题（取冻结快照），缺失时进度文案只展示序号 */
  caseTitle?: string | null
  step: number
  stepTotal: number
  actions: number
  actionLimit: number
  ok: boolean
}

/** 批次结果汇总（task.resultMeta / 终止 partialMeta） */
export interface UiResultMeta {
  counts: {
    pass?: number
    fail?: number
    block?: number
    skipped?: number
    untested?: number
    [key: string]: number | undefined
  }
  caseResults: Array<{ nodeId: string; title: string; result: string }>
  budget: { actions: number; tokens: number; cost: number }
}

/** 动作明细行（ui_action_log，交互 07 §2.5；observation 仅失败与判定行展开） */
export interface UiActionLog {
  id: string
  executionId: string
  snapshotNodeId: string | null
  caseSort: number | null
  /** 用例标题（取执行冻结快照），供轨迹按用例分组 */
  caseTitle: string | null
  phase: string | null
  seq: number | null
  kind: string
  action: string | null
  targetRef: string | null
  params: Record<string, unknown> | null
  /** 动作的自然语言描述；存量行为 null，前端按 action + params 降级推导 */
  actionText: string | null
  reasonCode: string | null
  observationDigest: string | null
  observation: Record<string, unknown> | null
  screenshotRef: string | null
  tokensIn: number | null
  tokensOut: number | null
  createdAt: string
}

export interface UiActionLogsQuery {
  executionId?: string
  snapshotNodeId?: string
  pageNo?: number
  pageSize?: number
}

export interface UiActionLogsResult {
  list: UiActionLog[]
  total: number
}

/** 截图换签响应（对象 key → 临时 URL，禁止持久化） */
export interface UiScreenshotAccess {
  url: string
  expiresIn: number
}

/** 判定复核项（详设 09 §3.10.1）：AI 判定与证据为抽样快照，结论不覆盖执行记录 */
export interface UiVerdictReview {
  id: string
  recordId: string
  snapshotNodeId: string
  caseSort: number | null
  caseTitle: string
  aiResult: string
  aiNote: string | null
  screenshotRef: string | null
  /** consistent / inconsistent；null 表示待复核 */
  reviewResult: string | null
  reviewNote: string | null
  reviewerId: string | null
  reviewedAt: string | null
}

/** 判定复核清单（详设 09 §3.10.1）：requiredCount = 抽样条数，reviewedCount = 已提交条数 */
export interface UiVerdictReviewsResult {
  list: UiVerdictReview[]
  total: number
  requiredCount: number
  reviewedCount: number
}

export interface UiVerdictReviewSubmitPayload {
  result: 'consistent' | 'inconsistent'
  note?: string
}

/** 本机执行端状态（详设 09 §3.12）：仅当前用户的 desktop-hosted 实例 */
export interface RunnerInstanceMine {
  runnerId: string
  mode: string
  /** online / offline */
  status: string
  protocolVersion: string | null
  lastHeartbeatAt: string | null
  /** 非空表示当前批次占用 */
  currentTaskId: string | null
}
