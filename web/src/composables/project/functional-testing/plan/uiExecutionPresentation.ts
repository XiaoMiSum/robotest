import type { UiExecBlockReason } from '@/types'

/** 失败原因码中文映射（交互 07 §4.2）；未知码保留原文并提示升级客户端 */
const REASON_CODE_TEXT: Record<string, string> = {
  not_visible: '元素不可见',
  covered: '元素被遮挡，无法点击',
  no_response: '点击后页面无响应',
  not_found: '元素已不存在',
  timeout: '动作超时',
  evaluate_error: '脚本执行出错',
  whitelist_violation: '导航目标超出允许范围',
  allowlist_violation: '动作不在允许清单内',
  allow_evaluate_disabled: '该环境未开启脚本执行',
  readonly_violation: '只读模式下识别到破坏性动作',
  budget_seq_mismatch: '执行序号异常（请联系管理员）',
}

export function reasonCodeText(code: string | null | undefined): string {
  if (!code) return ''
  return REASON_CODE_TEXT[code] ?? code
}

/** 未知码原文仍展示，提示只放 tooltip，避免把引导文案混进原始码（交互 07 §4.2） */
export function reasonCodeTooltip(code: string | null | undefined): string {
  if (!code || code in REASON_CODE_TEXT) return ''
  return '未知原因码，请升级客户端'
}

/** 预检阻断文案：前端不靠 blockReason 文案推断分级，仅按 blockType 决定弹窗保留与否 */
const BLOCK_TEXT: Record<UiExecBlockReason, string> = {
  ai_disabled: 'AI 能力未启用，无法发起 UI 执行',
  plan_not_allowed: '当前计划状态不可发起 AI 执行',
  ui_execution_unavailable: '批次执行暂不可用',
  duplicate_running: '该计划已有进行中的批次',
  no_runner: '无可用执行端（共享与本机均未在线）',
  runner_busy: '执行端忙，请稍后重试',
  environment_required: '请先选择已配置入口 URL 的执行环境',
  no_candidate: '当前没有默认重发候选，请手动勾选用例',
  image_capability_required: '请先在 AI 配置中心启用支持图像输入的模型',
  no_plan_cases: '当前计划没有关联用例，请先同步用例',
}

export function uiExecBlockText(reason: UiExecBlockReason | null): string {
  return reason ? BLOCK_TEXT[reason] : ''
}

/** 可修正动作落到具体表单控件，供高亮与引导使用 */
export const UI_EXEC_ACTION_FIELDS: Record<string, 'runner' | 'environment' | 'model' | 'cases'> = {
  start_runner: 'runner',
  wait_runner: 'runner',
  bind_environment: 'environment',
  select_vision_model: 'model',
  select_cases: 'cases',
}

export const UI_VERDICT_LABEL: Record<string, string> = {
  pass: '通过',
  fail: '失败',
  block: '阻塞',
  skipped: '跳过',
  untested: '待执行',
}

export function verdictLabel(result: string | null | undefined): string {
  return result ? (UI_VERDICT_LABEL[result] ?? result) : '待执行'
}

export interface UiVerdictCounts {
  pass: number
  fail: number
  block: number
  skipped: number
  untested: number
}

/** resultMeta / 终止 partialMeta 的 counts 统一收口，字段缺失按 0 展示（交互 07 §2.5） */
export function uiVerdictCounts(meta: Record<string, unknown> | null | undefined): UiVerdictCounts {
  const counts = meta?.counts
  if (!counts || typeof counts !== 'object') {
    return { pass: 0, fail: 0, block: 0, skipped: 0, untested: 0 }
  }
  const raw = counts as Record<string, unknown>
  const number = (key: string): number => {
    const value = raw[key]
    return typeof value === 'number' && Number.isFinite(value) ? value : 0
  }
  return {
    pass: number('pass'),
    fail: number('fail'),
    block: number('block'),
    skipped: number('skipped'),
    untested: number('untested'),
  }
}

const ABORT_REASON_LABEL: Record<string, string> = {
  model_unavailable: '模型不可用',
  inactive: '执行端断开',
  budget_exhausted: '预算耗尽',
  execution_error: '执行异常',
  consecutive_block: '连续阻塞',
  preset_failed: '预置动作失败',
  preset_unresolved: '预置动作引用无法解析',
  session_start_failed: '执行端会话启动失败',
}

export function abortReasonLabel(reason: unknown): string {
  if (typeof reason !== 'string' || reason.length === 0) return ''
  return ABORT_REASON_LABEL[reason] ?? reason
}
