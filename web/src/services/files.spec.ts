// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  get: vi.fn(),
  post: vi.fn(),
  del: vi.fn(),
  apiGet: vi.fn(),
}))

vi.mock('@/services', () => ({
  default: { get: mocks.apiGet },
  get: mocks.get,
  post: mocks.post,
  del: mocks.del,
}))

import {
  completeFileUpload,
  completeMultipartUpload,
  createFileUploadIntent,
  deleteFile,
  downloadFile,
  fetchFilePreviewUrl,
  fetchFiles,
} from './files'

describe('文件管理服务（详设 4.1）', () => {
  afterEach(() => {
    Reflect.deleteProperty(window, 'electronBridge')
  })

  beforeEach(() => {
    vi.clearAllMocks()
    URL.createObjectURL = vi.fn(() => 'blob:mock')
    URL.revokeObjectURL = vi.fn()
  })

  it('fetchFiles 组装分页与文件名过滤参数', async () => {
    mocks.get.mockResolvedValue({ list: [], total: 0 })

    await fetchFiles({ fileName: 'SRS', pageNo: 1, pageSize: 20 })

    expect(mocks.get).toHaveBeenCalledWith('/files', {
      fileName: 'SRS',
      pageNo: 1,
      pageSize: 20,
    })
  })

  it('fetchFilePreviewUrl 命中预览换签端点并透传时效', async () => {
    mocks.get.mockResolvedValue({ url: 'http://localhost:9000/robotest/objects/x?sig=1', expiresIn: 900 })

    const result = await fetchFilePreviewUrl('id-1')

    expect(mocks.get).toHaveBeenCalledWith('/files/id-1/preview-url')
    expect(result.expiresIn).toBe(900)
  })

  it('deleteFile 走 DELETE 带资源 ID', async () => {
    mocks.del.mockResolvedValue(undefined)

    await deleteFile('id-1')

    expect(mocks.del).toHaveBeenCalledWith('/files/id-1')
  })

  it('downloadFile 通过换签地址触发下载', async () => {
    mocks.get.mockResolvedValue({ url: 'http://localhost:9000/signed', expiresIn: 900 })
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})

    await downloadFile('id-1', '设计说明.md')

    expect(mocks.get).toHaveBeenCalledWith('/files/id-1/download-url')
    expect(click).toHaveBeenCalledTimes(1)
    click.mockRestore()
  })

  it('createFileUploadIntent 走统一意向端点', async () => {
    mocks.post.mockResolvedValue({ fileId: 'f1', status: 'pending', uploadMode: 'single' })

    await createFileUploadIntent({
      fileName: 'a.png',
      contentType: 'image/png',
      fileSize: 10,
      purpose: 'markdown-image',
    })

    expect(mocks.post).toHaveBeenCalledWith('/files/upload-intents', {
      fileName: 'a.png',
      contentType: 'image/png',
      fileSize: 10,
      purpose: 'markdown-image',
    })
  })

  it('单文件与分片确认共用 /files/{id}/complete', async () => {
    mocks.post.mockResolvedValue(undefined)

    await completeFileUpload('id-1')
    await completeMultipartUpload('id-1', [{ partNumber: 1, etag: 'abc' }])

    expect(mocks.post).toHaveBeenNthCalledWith(1, '/files/id-1/complete')
    expect(mocks.post).toHaveBeenNthCalledWith(2, '/files/id-1/complete', {
      parts: [{ partNumber: 1, etag: 'abc' }],
    })
  })
})
