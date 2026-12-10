import { get, post, put } from '@/services'
import type {
  FileUploadIntentReq,
  FileUploadIntentResp,
  PageResult,
  RequirementChangeLog,
  RequirementCreatePayload,
  RequirementDetail,
  RequirementListItem,
  RequirementPageQuery,
  RequirementSplitRecordItem,
  RequirementSplitSubmit,
  RequirementUpdatePayload,
} from '@/types'

// ==================== 需求管理（详设 3.2–3.10） ====================

export function fetchRequirements(
  params: RequirementPageQuery = {},
): Promise<PageResult<RequirementListItem>> {
  return get('/project/requirements', { ...params })
}

export function getRequirement(id: string): Promise<RequirementDetail> {
  return get(`/project/requirements/${id}`)
}

export function createRequirement(data: RequirementCreatePayload): Promise<RequirementDetail> {
  return post('/project/requirements', data)
}

/** 部分更新（C11）：载荷只包含实际变化的字段，null/缺省表示不修改 */
export function updateRequirement(
  id: string,
  data: RequirementUpdatePayload,
): Promise<RequirementDetail> {
  return put(`/project/requirements/${id}`, data)
}

export function confirmRequirement(id: string): Promise<RequirementDetail> {
  return post(`/project/requirements/${id}/confirm`)
}

export function archiveRequirement(id: string): Promise<RequirementDetail> {
  return post(`/project/requirements/${id}/archive`)
}

/** 取消归档：服务端一律回 draft（详设 3.7），前端不承诺恢复归档前状态 */
export function unarchiveRequirement(id: string): Promise<RequirementDetail> {
  return post(`/project/requirements/${id}/unarchive`)
}

/** 导入需求文档：创建上传意向（presigned 直连，详设 4.10） */
export function createRequirementImportIntent(
  payload: FileUploadIntentReq,
): Promise<FileUploadIntentResp> {
  return post('/project/requirements/import/upload-intent', payload)
}

/** 导入需求文档：提交已上传完成的文件 ID */
export function submitRequirementImport(fileId: string): Promise<RequirementSplitSubmit> {
  return post('/project/requirements/import', { fileId })
}

export function fetchRequirementChangeLogs(
  id: string,
  params: { pageNo?: number; pageSize?: number } = {},
): Promise<PageResult<RequirementChangeLog>> {
  return get(`/project/requirements/${id}/change-logs`, { ...params })
}

/** 导入历史（详设 3.10）：拆解记录按创建时间倒序，联查任务态与最新执行产出 */
export function fetchRequirementSplitRecords(
  params: { pageNo?: number; pageSize?: number } = {},
): Promise<PageResult<RequirementSplitRecordItem>> {
  return get('/project/requirements/split-records', { ...params })
}
