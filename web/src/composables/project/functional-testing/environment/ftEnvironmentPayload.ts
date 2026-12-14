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
    entryUrl: detail.entryUrl ?? '',
    account: detail.account
      ? {
          username: detail.account.username,
          role: detail.account.role,
          note: detail.account.note,
          passwordSet: detail.account.passwordSet,
          password: '',
        }
      : null,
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
    entryUrl: '',
    account: null,
    dataState: '',
    tips: '',
    presetMode: 'inherit',
    initialActions: [],
    execParams: defaultExecParams(),
  }
}

/** 复制按新账号处理：名称清空、默认关闭、密码留空重填 */
export function createDraftFromSource(source: FtEnvironmentDetail | null): FtEnvironmentDraft {
  if (!source) return createEmptyDraft()
  const draft = detailToDraft(source)
  draft.name = ''
  draft.isDefault = false
  if (draft.account) {
    draft.account = { ...draft.account, passwordSet: false, password: '' }
  }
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
    entryUrl: draft.entryUrl.trim(),
    account: draft.account
      ? (() => {
          const saved: FtAccountSave = {
            username: draft.account.username.trim(),
            role: draft.account.role.trim(),
            note: draft.account.note.trim(),
          }
          // 既有账号留空即不修改：省略 password，避免空串被服务端视为改密（1000011034）
          if (draft.account.password) saved.password = draft.account.password
          return saved
        })()
      : null,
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

  const entryUrl = draft.entryUrl.trim()
  if (entryUrl && !/^https?:\/\//i.test(entryUrl)) {
    issues.push({ group: 'entries', msg: '入口 URL 须以 http(s):// 开头' })
  }

  if (draft.account) {
    const username = draft.account.username.trim()
    if (!username) {
      issues.push({ group: 'accounts', msg: '账号用户名必填' })
    }
    if (!draft.account.passwordSet && !draft.account.password) {
      issues.push({
        group: 'accounts',
        msg: `1000011034 新账号「${username || '未填写用户名'}」密码不能为空`,
      })
    }
  }

  if (draft.presetMode === 'override') {
    if (!envSteps.length) {
      issues.push({ group: 'preset', msg: OVERRIDE_EMPTY_MESSAGE, stepIndex: -1 })
    } else {
      validatePresetSteps(envSteps, {
        requireAccount: true,
        accountConfigured: Boolean(draft.account?.username.trim()),
      }).forEach((issue) => issues.push({ group: 'preset', msg: issue.msg, stepIndex: issue.index }))
    }
  }

  return issues
}

/** 服务端错误按错误码定位到表单分组 */
export function mapServerCodeToGroup(code: number, _msg: string): FtFormGroup | undefined {
  if (code === 1000011031) return 'basic'
  if (code === 1000011032) return 'entries'
  if (code === 1000011033) return 'preset'
  if (code === 1000011034) return 'accounts'
  return undefined
}

export function presetModeText(mode: FtPresetMode): string {
  if (mode === 'override') return '已覆盖'
  if (mode === 'disabled') return '已禁用'
  return '项目默认'
}
