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
