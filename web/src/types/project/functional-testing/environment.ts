/** 功能测试环境候选；与接口测试环境分属不同资源，不能互相当作计划绑定目标 */
export interface FtEnvironmentListItem {
  id: string
  name: string
  isDefault: boolean
  description?: string | null
  entryCount?: number
  accountCount?: number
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

export interface FtEntryUrl {
  name: string
  url: string
}

export interface FtEnvironmentConnectionTestItem {
  name: string
  url: string
  success: boolean
  statusCode?: number | null
  durationMs: number
  message: string
}

/** 已保存环境的逐入口连通结果；任一失败仅影响本次探测 */
export interface FtEnvironmentConnectionTestResult {
  success: boolean
  total: number
  reachable: number
  durationMs: number
  items: FtEnvironmentConnectionTestItem[]
}

/** 详情响应只回密码是否设置，永不回明文 */
export interface FtAccountInfo {
  username: string
  alias: string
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
  entryUrls: FtEntryUrl[]
  accounts: FtAccountInfo[]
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
  alias: string
  role: string
  note: string
  passwordSet: boolean
  password: string
}

export interface FtEnvironmentDraft {
  name: string
  description: string
  isDefault: boolean
  entryUrls: FtEntryUrl[]
  accounts: FtAccountDraft[]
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
  alias: string
  role: string
  note: string
  password?: string
}

export interface FtEnvironmentSavePayload {
  name: string
  description?: string
  isDefault?: boolean
  entryUrls: FtEntryUrl[]
  accounts: FtAccountSave[]
  dataState?: string
  tips?: string
  presetMode?: FtPresetMode
  initialActions?: FtPresetActionDTO[]
  execParams?: FtExecParams
}
