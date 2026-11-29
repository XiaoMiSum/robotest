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

export interface FtStepIssue {
  /** -1 表示整段序列级错误，不落在具体行 */
  index: number
  msg: string
}

export interface FtReferenceOptions {
  entryNames: string[]
  aliases: string[]
}

export function blankPresetStep(): FtPresetActionDTO {
  return { action: '', params: {} }
}

export function clonePresetSteps(steps: FtPresetActionDTO[]): FtPresetActionDTO[] {
  return steps.map((step) => ({
    action: step.action,
    params: { ...(step.params ?? {}) },
  }))
}

/** 契约 params 是自由对象，读取前统一走类型守卫，避免 any */
function readText(params: Record<string, unknown>, key: string): string {
  const value = params[key]
  return typeof value === 'string' ? value.trim() : ''
}

export function validatePresetSteps(
  steps: FtPresetActionDTO[],
  options: FtReferenceOptions,
): FtStepIssue[] {
  const issues: FtStepIssue[] = []
  if (steps.length > 20) {
    issues.push({ index: -1, msg: '预置动作步数不能超过 20' })
  }
  const entries = options.entryNames.map((name) => name.trim())
  const aliases = options.aliases.map((alias) => alias.trim())

  steps.forEach((step, index) => {
    const params = step.params ?? {}
    let msg = ''
    const need = (condition: boolean, text: string): void => {
      if (!condition && !msg) msg = text
    }

    if (!step.action) {
      msg = '未选择原语'
    } else if (step.action === 'navigate') {
      const entryName = readText(params, 'entryName')
      need(Boolean(entryName), '未选择入口条目')
      need(!entryName || entries.includes(entryName), `入口引用「${entryName}」不存在`)
    } else if (step.action === 'fill') {
      need(Boolean(readText(params, 'hint')), '缺少定位文本')
      if (readText(params, 'mode') === 'account') {
        const alias = readText(params, 'credentialAlias')
        need(Boolean(alias), '未选择账号别名')
        need(!alias || aliases.includes(alias), `账号引用「${alias}」不存在`)
      } else {
        need(Boolean(readText(params, 'text')), '缺少文本内容')
      }
    } else if (step.action === 'click' || step.action === 'select' || step.action === 'find_text') {
      need(Boolean(readText(params, 'hint')), '缺少定位文本')
      if (step.action === 'select') need(Boolean(readText(params, 'value')), '缺少选项值')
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

/** 删除 / 重命名入口前的前端拦截；服务端仍以 1000011041 兜底 */
export function isEntryReferenced(steps: FtPresetActionDTO[], name: string): boolean {
  return steps.some(
    (step) => step.action === 'navigate' && readText(step.params ?? {}, 'entryName') === name.trim(),
  )
}

/** 删除 / 重命名账号别名前的前端拦截 */
export function isAliasReferenced(steps: FtPresetActionDTO[], alias: string): boolean {
  return steps.some(
    (step) =>
      step.action === 'fill' &&
      readText(step.params ?? {}, 'mode') === 'account' &&
      readText(step.params ?? {}, 'credentialAlias') === alias.trim(),
  )
}
