import { del, get, post } from '@/services'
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
