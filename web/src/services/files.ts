import { del, get, post, put } from '@/services'
import { resolveReturnedUrl } from '@/utils/runtimeConfig'
import type {
  FileAccessUrl,
  FileItem,
  FileQueryParams,
  FileUploadIntentReq,
  FileUploadIntentResp,
  MultipartCompletePart,
  MultipartPartUrlsResp,
  PageResult,
  StorageConfig,
  StorageConfigTestResult,
  StorageConfigUpdatePayload,
} from '@/types'

export function createFileUploadIntent(payload: FileUploadIntentReq): Promise<FileUploadIntentResp> {
  return post('/files/upload-intents', payload)
}

export function fetchMultipartPartUrls(id: string, partNumbers: number[]): Promise<MultipartPartUrlsResp> {
  return post<MultipartPartUrlsResp>(`/files/${id}/multipart/part-urls`, { partNumbers })
}

export function completeFileUpload(id: string): Promise<void> {
  return post(`/files/${id}/complete`)
}

export function completeMultipartUpload(id: string, parts: MultipartCompletePart[]): Promise<void> {
  return post(`/files/${id}/complete`, { parts })
}

export function abortFileUpload(id: string): Promise<void> {
  return post(`/files/${id}/abort`)
}

export function fetchFiles(params: FileQueryParams): Promise<PageResult<FileItem>> {
  return get('/files', { ...params })
}

export function fetchFilePreviewUrl(id: string): Promise<FileAccessUrl> {
  return get<FileAccessUrl>(`/files/${id}/preview-url`).then((result) => ({
    ...result,
    url: resolveReturnedUrl(result.url),
  }))
}

export function fetchFileDownloadUrl(id: string): Promise<FileAccessUrl> {
  return get<FileAccessUrl>(`/files/${id}/download-url`).then((result) => ({
    ...result,
    url: resolveReturnedUrl(result.url),
  }))
}

/** 兼容旧调用：等价 preview-url */
export function fetchFileAccessUrl(id: string): Promise<FileAccessUrl> {
  return fetchFilePreviewUrl(id)
}

export async function downloadFile(id: string, fileName: string): Promise<void> {
  const { url } = await fetchFileDownloadUrl(id)
  const link = document.createElement('a')
  link.href = url
  link.download = fileName
  link.click()
}

export function deleteFile(id: string): Promise<void> {
  return del(`/files/${id}`)
}

// ==================== 对象存储配置（文件管理详设 3.1） ====================

export function fetchStorageConfig(): Promise<StorageConfig> {
  return get('/admin/storage-config')
}

/** 部分更新：未提供字段保持原值；secretKey 缺省或空串表示保持已存密文 */
export function updateStorageConfig(payload: StorageConfigUpdatePayload): Promise<StorageConfig> {
  return put('/admin/storage-config', payload)
}

/** 只读连接测试：使用已保存配置探活，不修改配置 */
export function testStorageConfig(): Promise<StorageConfigTestResult> {
  return post('/admin/storage-config/test')
}
