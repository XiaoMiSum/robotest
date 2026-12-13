import type {
  FtAccountSave,
  FtEnvironmentDetail,
  FtEnvironmentDraft,
  FtEnvironmentSavePayload,
  FtExecParams,
  FtPresetActionDTO,
  FtPresetMode,
} from '@/types'
import {
  OVERRIDE_EMPTY_MESSAGE,
  clonePresetSteps,
  denormalizePresetSteps,
  validatePresetSteps,
} from './ftPresetValidation'

export type FtFormGroup = 'basic' | 'entries' | 'accounts' | 'preset'

export interface FtFormIssue {
  group: FtFormGroup
  msg: string
  /** 预置动作错误保留步骤序号，供编辑器在行内红字定位 */
  stepIndex?: number
}

export interface FtFormValidationOptions {
  isNew: boolean
  existingNames: string[]
  entryNames: string[]
  aliases: string[]
}

export function defaultExecParams(): FtExecParams {
  return {
    viewport: { width: 1440, height: 900 },
    actionTimeoutMs: 10000,
    allowEvaluate: false,
    readOnly: false,
  }
}

function isPresetMode(value: string): value is FtPresetMode {
  return value === 'inherit' || value === 'override' || value === 'disabled'
}

export function detailToDraft(detail: FtEnvironmentDetail): FtEnvironmentDraft {
  return {
    name: detail.name,
    description: detail.description ?? '',
    isDefault: detail.isDefault,
    entryUrls: detail.entryUrls.map((entry) => ({ name: entry.name, url: entry.url })),
    accounts: detail.accounts.map((account) => ({
      username: account.username,
      alias: account.alias,
      role: account.role,
      note: account.note,
      passwordSet: account.passwordSet,
      password: '',
    })),
    dataState: detail.dataState ?? '',
    tips: detail.tips ?? '',
    presetMode: isPresetMode(detail.presetMode) ? detail.presetMode : 'inherit',
    initialActions: clonePresetSteps(detail.initialActions ?? []),
    execParams: {
      viewport: { ...detail.execParams.viewport },
      actionTimeoutMs: detail.execParams.actionTimeoutMs,
      allowEvaluate: detail.execParams.allowEvaluate,
      readOnly: detail.execParams.readOnly,
    },
  }
}

export function createEmptyDraft(): FtEnvironmentDraft {
  return {
    name: '',
    description: '',
    isDefault: false,
    entryUrls: [],
    accounts: [],
    dataState: '',
    tips: '',
    presetMode: 'inherit',
    initialActions: [],
    execParams: defaultExecParams(),
  }
}

/** 复制按新账号处理：名称清空、默认关闭、密码全部留空重填 */
export function createDraftFromSource(source: FtEnvironmentDetail | null): FtEnvironmentDraft {
  if (!source) return createEmptyDraft()
  const draft = detailToDraft(source)
  draft.name = ''
  draft.isDefault = false
  draft.accounts = draft.accounts.map((account) => ({
    ...account,
    passwordSet: false,
    password: '',
  }))
  return draft
}

export function buildSavePayload(
  draft: FtEnvironmentDraft,
  envSteps: FtPresetActionDTO[],
): FtEnvironmentSavePayload {
  const payload: FtEnvironmentSavePayload = {
    name: draft.name.trim(),
    description: draft.description,
    isDefault: draft.isDefault,
    entryUrls: draft.entryUrls.map((entry) => ({
      name: entry.name.trim(),
      url: entry.url.trim(),
    })),
    accounts: draft.accounts.map((account) => {
      const saved: FtAccountSave = {
        username: account.username.trim(),
        alias: account.alias.trim(),
        role: account.role.trim(),
        note: account.note.trim(),
      }
      // 既有账号留空即不修改：省略 password，避免空串被服务端视为改密（1000011034）
      if (account.password) saved.password = account.password
      return saved
    }),
    dataState: draft.dataState,
    tips: draft.tips,
    presetMode: draft.presetMode,
    execParams: draft.execParams,
  }
  // 非覆盖态不带环境级步骤，避免把禁用的序列误写成生效配置
  if (draft.presetMode === 'override') {
    payload.initialActions = denormalizePresetSteps(envSteps)
  }
  return payload
}

export function validateEnvironmentForm(
  draft: FtEnvironmentDraft,
  envSteps: FtPresetActionDTO[],
  options: FtFormValidationOptions,
): FtFormIssue[] {
  const issues: FtFormIssue[] = []
  const name = draft.name.trim()

  if (!name) issues.push({ group: 'basic', msg: '环境名称必填' })
  if (
    options.isNew &&
    options.existingNames.some((existing) => existing.trim().toLowerCase() === name.toLowerCase())
  ) {
    issues.push({ group: 'basic', msg: '1000011031 环境名称已存在' })
  }

  const entryNames = new Set<string>()
  const aliasSet = new Set<string>()
  draft.entryUrls.forEach((entry, index) => {
    if (!entry.name || !entry.url) {
      issues.push({ group: 'entries', msg: `入口 ${index + 1}：名称与 URL 均必填` })
    }
    if (entry.url && !/^https?:\/\//i.test(entry.url.trim())) {
      issues.push({
        group: 'entries',
        msg: `1000011032 入口 URL 不合法（须 http(s)）：${entry.url}`,
      })
    }
    if (entry.name.trim()) {
      if (entryNames.has(entry.name.trim())) {
        issues.push({ group: 'entries', msg: `1000011046 入口名称重复：${entry.name}` })
      }
      entryNames.add(entry.name.trim())
    }
  })

  draft.accounts.forEach((account, index) => {
    if (!account.username.trim()) {
      issues.push({ group: 'accounts', msg: `账号 ${index + 1}：用户名必填` })
    }
    if (!account.alias.trim()) {
      issues.push({ group: 'accounts', msg: `账号 ${index + 1}：别名必填` })
    }
    if (!account.passwordSet && !account.password) {
      issues.push({
        group: 'accounts',
        msg: `1000011034 新账号「${account.alias.trim() || index + 1}」密码不能为空`,
      })
    }
    if (account.alias.trim()) {
      if (aliasSet.has(account.alias.trim())) {
        issues.push({ group: 'accounts', msg: `1000011046 账号别名重复：${account.alias}` })
      }
      aliasSet.add(account.alias.trim())
    }
  })

  if (draft.presetMode === 'override') {
    if (!envSteps.length) {
      issues.push({ group: 'preset', msg: OVERRIDE_EMPTY_MESSAGE, stepIndex: -1 })
    } else {
      validatePresetSteps(envSteps, {
        entryNames: options.entryNames,
        aliases: options.aliases,
      }).forEach((issue) => issues.push({ group: 'preset', msg: issue.msg, stepIndex: issue.index }))
    }
  }

  return issues
}

/** 服务端错误按错误码定位到表单分组；文案含「别名」时把重复错误归到账号分组 */
export function mapServerCodeToGroup(code: number, msg: string): FtFormGroup | undefined {
  if (code === 1000011031) return 'basic'
  if (code === 1000011032) return 'entries'
  if (code === 1000011033 || code === 1000011047) return 'preset'
  if (code === 1000011034) return 'accounts'
  if (code === 1000011046) return msg.includes('别名') ? 'accounts' : 'entries'
  if (code === 1000011041) return 'entries'
  return undefined
}

export function presetModeText(mode: FtPresetMode): string {
  if (mode === 'override') return '已覆盖'
  if (mode === 'disabled') return '已禁用'
  return '项目默认'
}
