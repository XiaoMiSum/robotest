// ==================== 文件管理（详设 4.2，presigned 直连） ====================

export interface FileItem {
  id: string
  fileName: string
  fileSize: number
  declaredSize?: number | null
  contentType: string | null
  status?: 'pending' | 'uploading' | 'ready' | 'failed' | string
  errorMsg?: string | null
  uploaderId: string
  uploaderName: string | null
  createdAt: string
}

export interface FileQueryParams {
  fileName?: string
  status?: string
  pageNo: number
  pageSize: number
}

export interface FileAccessUrl {
  url: string
  expiresIn: number
}

export type FilePurpose =
  | 'generic'
  | 'markdown-image'
  | 'bug-attachment'
  | 'requirement-import'
  | 'runner-screenshot'

export interface FileUploadIntentReq {
  fileName: string
  contentType?: string
  fileSize: number
  /** 决定扩展名白名单与大小上限；业务端点由服务端指定 */
  purpose?: FilePurpose
}

export interface FileUploadIntentResp {
  fileId: string
  fileName?: string
  status: string
  uploadMode: 'single' | 'multipart' | string
  /** 单文件 presigned PUT 地址 */
  uploadUrl?: string
  uploadId?: string
  partSize?: number
  partCount?: number
  expiresIn?: number
}

export interface MultipartPartUrl {
  partNumber: number
  url: string
}

export interface MultipartPartUrlsResp {
  parts: MultipartPartUrl[]
  expiresIn: number
}

export interface MultipartCompletePart {
  partNumber: number
  etag: string
}
