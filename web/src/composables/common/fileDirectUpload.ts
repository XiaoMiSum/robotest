import {
  abortFileUpload,
  completeFileUpload,
  completeMultipartUpload,
  createFileUploadIntent,
  fetchMultipartPartUrls,
} from '@/services/files'
import type {
  FilePurpose,
  FileUploadIntentReq,
  FileUploadIntentResp,
  MultipartCompletePart,
} from '@/types'

const PART_SIZE = 8 * 1024 * 1024
const PART_URL_BATCH = 100

export interface DirectUploadResult {
  fileId: string
}

export interface DirectUploadOptions {
  /** 通用通道用途；业务端点（缺陷/需求）由服务端指定，这里不传 */
  purpose?: FilePurpose
  onProgress?: (percent: number) => void
}

async function putToUrl(url: string, file: Blob): Promise<void> {
  const res = await fetch(url, {
    method: 'PUT',
    body: file,
  })
  if (!res.ok) {
    throw new Error(`上传失败: ${res.status}`)
  }
}

async function runDirectUpload(
  file: File,
  intent: FileUploadIntentResp,
  options?: DirectUploadOptions,
): Promise<DirectUploadResult> {
  const fileId = intent.fileId
  try {
    if (intent.uploadMode === 'multipart') {
      const partSize = intent.partSize || PART_SIZE
      const totalParts = intent.partCount || Math.ceil(file.size / partSize)
      const parts: MultipartCompletePart[] = []
      for (let startPart = 1; startPart <= totalParts; startPart += PART_URL_BATCH) {
        const endPart = Math.min(startPart + PART_URL_BATCH - 1, totalParts)
        const partNumbers = Array.from({ length: endPart - startPart + 1 }, (_, i) => startPart + i)
        const urlsResp = await fetchMultipartPartUrls(fileId, partNumbers)
        const urlMap = new Map(urlsResp.parts.map((p: { partNumber: number; url: string }) => [p.partNumber, p.url]))
        for (const pn of partNumbers) {
          const start = (pn - 1) * partSize
          const end = Math.min(start + partSize, file.size)
          const blob = file.slice(start, end)
          const url = urlMap.get(pn)
          if (!url) throw new Error('分片URL缺失')
          const res = await fetch(url, { method: 'PUT', body: blob })
          if (!res.ok) throw new Error(`分片上传失败: ${res.status}`)
          const etag = (res.headers.get('ETag') || '').replaceAll('"', '')
          parts.push({ partNumber: pn, etag })
          options?.onProgress?.(Math.round((parts.length / totalParts) * 100))
        }
      }
      await completeMultipartUpload(fileId, parts)
    } else {
      if (!intent.uploadUrl) throw new Error('缺少上传地址')
      options?.onProgress?.(10)
      await putToUrl(intent.uploadUrl, file)
      options?.onProgress?.(90)
      await completeFileUpload(fileId)
      options?.onProgress?.(100)
    }
    return { fileId }
  } catch (e) {
    try {
      await abortFileUpload(fileId)
    } catch {
      // ignore
    }
    throw e
  }
}

export async function directUploadFile(file: File, options?: DirectUploadOptions): Promise<DirectUploadResult> {
  const intent = await createFileUploadIntent({
    fileName: file.name,
    contentType: file.type || undefined,
    fileSize: file.size,
    purpose: options?.purpose,
  })
  return runDirectUpload(file, intent, options)
}

export async function directUploadFileWithIntent(
  file: File,
  createIntent: (payload: FileUploadIntentReq) => Promise<FileUploadIntentResp>,
  options?: DirectUploadOptions,
): Promise<DirectUploadResult> {
  const intent = await createIntent({
    fileName: file.name,
    contentType: file.type || undefined,
    fileSize: file.size,
  })
  return runDirectUpload(file, intent, options)
}
