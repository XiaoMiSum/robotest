import type { FtPresetActionDTO } from '@/types'

/** 配置编辑器只开放这七个原语；evaluate 由执行端能力承载，不出现在编辑器 */
export const FT_PRESET_PRIMITIVES = [
  'navigate',
  'click',
  'fill',
  'press',
  'select',
  'wait',
  'find_text',
] as const

export type FtHintType = 'placeholder' | 'text'

export interface FtHint {
  type: FtHintType
  value: string
}

export interface FtStepIssue {
  /** -1 表示整段序列级错误，不落在具体行 */
  index: number
  msg: string
}

export interface FtStepValidationOptions {
  /** 环境级保存时校验「当前环境账号」模式是否已配置账号；项目级不做环境绑定校验 */
  requireAccount?: boolean
  accountConfigured?: boolean
}

/** 服务端要求 override 必须提交非空序列；清空后须显式改为不使用初始化流程 */
export const OVERRIDE_EMPTY_MESSAGE =
  '使用本环境自己的流程时至少需要 1 个步骤；如需清空请选择「不使用初始化流程」'

const STEP_LABELS: Record<string, string> = {
  navigate: '打开页面',
  fill: '输入内容',
  click: '点击元素',
  press: '按下按键',
  select: '选择选项',
  wait: '等待',
  find_text: '确认文本出现',
}

const LOCATOR_ACTIONS = new Set(['fill', 'click', 'select', 'find_text'])

export function stepTypeLabel(action: string): string {
  return STEP_LABELS[action] ?? '未配置步骤'
}

export function buildHint(type: FtHintType, value: string): string {
  const trimmed = value.trim()
  if (!trimmed) return ''
  return `${type === 'placeholder' ? 'placeholder=' : 'text='}${trimmed}`
}

/** 兼容无前缀的历史值（按可见文本处理）与带前缀的 `placeholder=` / `text=` */
export function parseHint(raw: string): FtHint {
  const value = raw.trim()
  if (value.startsWith('placeholder=')) {
    return { type: 'placeholder', value: value.slice('placeholder='.length) }
  }
  if (value.startsWith('text=')) {
    return { type: 'text', value: value.slice('text='.length) }
  }
  return { type: 'text', value }
}

/** 契约 params 是自由对象，读取前统一走类型守卫，避免 any */
function readText(params: Record<string, unknown>, key: string): string {
  const value = params[key]
  return typeof value === 'string' ? value.trim() : ''
}

/** 新结构化字段优先，历史数据回退到 `hint` / find_text 的 `value` */
export function readHint(params: Record<string, unknown> | undefined): FtHint {
  const source = params ?? {}
  const value = readText(source, 'hintValue')
  if (value) {
    return {
      type: source.hintType === 'placeholder' ? 'placeholder' : 'text',
      value,
    }
  }
  return parseHint(readText(source, 'hint') || readText(source, 'value'))
}

export function locatorSummary(hint: FtHint): string {
  if (!hint.value) return '未指定目标'
  return hint.type === 'placeholder' ? `占位符「${hint.value}」` : `文本「${hint.value}」`
}

export function stepSummary(step: FtPresetActionDTO): string {
  const params = step.params ?? {}
  switch (step.action) {
    case 'navigate':
      // 环境入口唯一，步骤不再绑定入口名称
      return '打开当前环境的入口 URL'
    case 'fill': {
      const target = locatorSummary(readHint(params))
      if (params.mode === 'account') {
        return `在${target}输入当前环境账号`
      }
      return `在${target}输入文本「${readText(params, 'text') || '未填写'}」`
    }
    case 'click':
      return `点击${locatorSummary(readHint(params))}`
    case 'press':
      return `按下按键「${readText(params, 'key') || '未选择'}」`
    case 'select':
      return `在${locatorSummary(readHint(params))}选择「${readText(params, 'value') || '未填写选项'}」`
    case 'wait': {
      const seconds = params.seconds
      return `等待 ${typeof seconds === 'number' && seconds > 0 ? seconds : '未设置'} 秒`
    }
    case 'find_text':
      return `确认页面出现文本「${readHint(params).value || '未填写'}」`
    default:
      return '请选择步骤类型并填写内容'
  }
}

export function summarizePresetSteps(steps: FtPresetActionDTO[]): string[] {
  return steps.map((step) => stepSummary(step))
}

export function blankPresetStep(action = ''): FtPresetActionDTO {
  const params: Record<string, unknown> = {}
  if (action === 'fill') Object.assign(params, { hintType: 'placeholder', hintValue: '', mode: 'text', text: '' })
  if (action === 'click') Object.assign(params, { hintType: 'text', hintValue: '' })
  if (action === 'select') Object.assign(params, { hintType: 'text', hintValue: '', value: '' })
  if (action === 'press') params.key = 'Enter'
  if (action === 'wait') params.seconds = 3
  if (action === 'find_text') Object.assign(params, { hintType: 'text', hintValue: '' })
  return { action, params }
}

export function clonePresetSteps(steps: FtPresetActionDTO[]): FtPresetActionDTO[] {
  return steps.map((step) => ({
    action: step.action,
    params: { ...(step.params ?? {}) },
  }))
}

/**
 * 编辑器使用结构化 hintType + hintValue；读取时把历史 `hint` 拆开，
 * 保存前再由 denormalizePresetSteps 写回旧契约，保证存量数据与后端解析兼容。
 */
export function normalizePresetSteps(steps: FtPresetActionDTO[]): FtPresetActionDTO[] {
  return steps.map((step) => {
    if (step.action === 'navigate') {
      // 历史 entryName 已废弃：执行时自动使用环境唯一入口
      return { action: step.action, params: {} }
    }
    if (!LOCATOR_ACTIONS.has(step.action)) {
      return { action: step.action, params: { ...(step.params ?? {}) } }
    }
    const hint = readHint(step.params)
    const params: Record<string, unknown> = {
      ...(step.params ?? {}),
      hintType: step.action === 'find_text' ? 'text' : hint.type,
      hintValue: hint.value,
      hint: step.action === 'find_text' ? hint.value : buildHint(hint.type, hint.value),
    }
    delete params.entryName
    delete params.credentialAlias
    if (step.action === 'fill') {
      params.mode = params.mode === 'account' ? 'account' : 'text'
      if (params.mode === 'account') delete params.text
    }
    return { action: step.action, params }
  })
}

export function denormalizePresetSteps(steps: FtPresetActionDTO[]): FtPresetActionDTO[] {
  return steps.map((step) => {
    if (step.action === 'navigate') {
      return { action: step.action, params: {} }
    }
    const params = { ...(step.params ?? {}) }
    delete params.entryName
    delete params.credentialAlias
    if (step.action === 'fill' || step.action === 'click' || step.action === 'select') {
      params.hint = buildHint(readHint(params).type, readHint(params).value)
      delete params.hintType
      delete params.hintValue
    } else if (step.action === 'find_text') {
      params.hint = readHint(params).value
      delete params.hintType
      delete params.hintValue
      // find_text 旧契约只认 hint，value 是兼容读取的临时来源，保存前清掉
      delete params.value
    }
    if (step.action === 'fill') {
      params.mode = params.mode === 'account' ? 'account' : 'text'
      if (params.mode === 'account') delete params.text
    }
    return { action: step.action, params }
  })
}

/** 初始化流程是否依赖本环境的入口 / 账号；项目级流程执行时自动绑定，不再选择引用条目 */
export function missingPresetEnvironment(
  steps: FtPresetActionDTO[],
  env: { entryUrl?: string | null; account?: { username?: string | null } | null },
): string[] {
  const missing: string[] = []
  steps.forEach((step) => {
    if (step.action === 'navigate' && !env.entryUrl?.trim()) missing.push('入口 URL')
    if (step.action === 'fill' && step.params?.mode === 'account' && !env.account?.username?.trim()) {
      missing.push('账号')
    }
  })
  return [...new Set(missing)]
}

export function validatePresetSteps(
  steps: FtPresetActionDTO[],
  options: FtStepValidationOptions = {},
): FtStepIssue[] {
  const issues: FtStepIssue[] = []
  if (steps.length > 20) {
    issues.push({ index: -1, msg: '预置动作步数不能超过 20' })
  }

  steps.forEach((step, index) => {
    const params = step.params ?? {}
    let msg = ''
    const need = (condition: boolean, text: string): void => {
      if (!condition && !msg) msg = text
    }

    if (!step.action) {
      msg = '未选择步骤类型'
    } else if (step.action === 'navigate') {
      // 执行时自动使用当前环境入口，无需配置
    } else if (step.action === 'fill') {
      need(Boolean(readHint(params).value), '缺少定位内容')
      if (readText(params, 'mode') === 'account') {
        if (options.requireAccount && !options.accountConfigured) {
          msg = '本环境未配置测试账号'
        }
      } else {
        need(Boolean(readText(params, 'text')), '缺少输入文本')
      }
    } else if (step.action === 'click' || step.action === 'select') {
      need(Boolean(readHint(params).value), '缺少定位内容')
      if (step.action === 'select') need(Boolean(readText(params, 'value')), '缺少选项值')
    } else if (step.action === 'find_text') {
      need(Boolean(readHint(params).value), '缺少文本内容')
    } else if (step.action === 'press') {
      need(Boolean(readText(params, 'key')), '未选择按键')
    } else if (step.action === 'wait') {
      const seconds = Number(params.seconds)
      need(Boolean(params.seconds) && seconds >= 1 && seconds <= 10, '等待秒数须为 1–10')
    } else {
      need(false, `不支持的原语：${step.action}`)
    }

    if (msg) issues.push({ index, msg: `步骤 ${index + 1}：${msg}` })
  })

  return issues
}
