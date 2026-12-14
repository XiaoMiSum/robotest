/** 功能测试环境候选；与接口测试环境分属不同资源，不能互相当作计划绑定目标 */
export interface FtEnvironmentListItem {
  id: string
  name: string
  isDefault: boolean
  description?: string | null
  /** 是否已配置唯一入口 URL */
  hasEntry?: boolean
  /** 是否已配置唯一测试账号 */
  hasAccount?: boolean
  presetMode?: string | null
  updatedAt?: string
}

export type FtPresetMode = 'inherit' | 'override' | 'disabled'

/** 预置动作仅开放配置原语；evaluate 由执行端能力承载，不在编辑器出现 */
export type FtPresetPrimitive =
  | 'navigate'
  | 'click'
  | 'fill'
  | 'press'
  | 'select'
  | 'wait'
  | 'find_text'

export interface FtPresetActionDTO {
  action: string
  params?: Record<string, unknown>
}

export interface FtPresetActions {
  steps: FtPresetActionDTO[]
  updatedAt?: string
}

/** 详情响应只回密码是否设置，永不回明文 */
export interface FtAccountInfo {
  username: string
  role: string
  note: string
  passwordSet: boolean
}

export interface FtViewport {
  width: number
  height: number
}

export interface FtExecParams {
  viewport: FtViewport
  actionTimeoutMs: number
  allowEvaluate: boolean
  readOnly: boolean
}

export interface FtEnvironmentDetail {
  id: string
  name: string
  description?: string | null
  isDefault: boolean
  /** 唯一入口 URL，未配置为 null */
  entryUrl?: string | null
  /** 唯一测试账号，未配置为 null */
  account?: FtAccountInfo | null
  dataState?: string | null
  tips?: string | null
  presetMode: string
  initialActions: FtPresetActionDTO[]
  execParams: FtExecParams
  createdAt?: string
  updatedAt?: string
}

/** 表单草稿：密码是一次性明文输入，不落在详情响应里 */
export interface FtAccountDraft {
  username: string
  role: string
  note: string
  passwordSet: boolean
  password: string
}

export interface FtEnvironmentDraft {
  name: string
  description: string
  isDefault: boolean
  entryUrl: string
  account: FtAccountDraft | null
  dataState: string
  tips: string
  presetMode: FtPresetMode
  initialActions: FtPresetActionDTO[]
  execParams: FtExecParams
}

export type FtEnvironmentFormMode = 'edit' | 'create' | 'copy'

/** password 仅在本次确需写入时出现；既有账号留空时不带该键 */
export interface FtAccountSave {
  username: string
  role: string
  note: string
  password?: string
}

export interface FtEnvironmentSavePayload {
  name: string
  description?: string
  isDefault?: boolean
  /** 空串等价清空入口 */
  entryUrl: string
  /** null 显式清空账号；不带 password 表示保留原密码 */
  account: FtAccountSave | null
  dataState?: string
  tips?: string
  presetMode?: FtPresetMode
  initialActions?: FtPresetActionDTO[]
  execParams?: FtExecParams
}
