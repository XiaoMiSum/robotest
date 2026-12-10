// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  fetchFilePreviewUrl: vi.fn(),
  downloadFile: vi.fn(),
  ElMessage: { warning: vi.fn(), error: vi.fn() },
}))

vi.mock('@/services/files', () => ({
  fetchFilePreviewUrl: mocks.fetchFilePreviewUrl,
  downloadFile: mocks.downloadFile,
}))

vi.mock('element-plus', () => ({
  ElMessage: mocks.ElMessage,
}))

import { useRequirementSourceFile } from './useRequirementSourceFile'

const SOURCE = { fileId: '11111111-2222-3333-4444-555555555555', name: 'PRD.docx' }

function notFoundError(): Error & { code: number } {
  const err = new Error('来源附件不存在') as Error & { code: number }
  err.code = 1000018011
  return err
}

describe('useRequirementSourceFile（需求详设 3.4 / 交互 07 §2.2.2）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.spyOn(window, 'open').mockImplementation(() => null)
    mocks.fetchFilePreviewUrl.mockResolvedValue({ url: 'https://s3.example.com/preview', expiresIn: 900 })
    mocks.downloadFile.mockResolvedValue(undefined)
  })

  it('预览打开换签地址新窗口', async () => {
    const s = useRequirementSourceFile()

    await s.preview(SOURCE)

    expect(mocks.fetchFilePreviewUrl).toHaveBeenCalledWith(SOURCE.fileId)
    expect(window.open).toHaveBeenCalledWith('https://s3.example.com/preview', '_blank', 'noopener')
    expect(s.busy.value).toBe(false)
  })

  it('下载按换签地址触发，文件名沿用来源附件', async () => {
    const s = useRequirementSourceFile()

    await s.download(SOURCE)

    expect(mocks.downloadFile).toHaveBeenCalledWith(SOURCE.fileId, SOURCE.name)
    expect(s.busy.value).toBe(false)
  })

  it('附件缺失（1000018011）预览降级为警告提示', async () => {
    mocks.fetchFilePreviewUrl.mockRejectedValueOnce(notFoundError())
    const s = useRequirementSourceFile()

    await s.preview(SOURCE)

    expect(mocks.ElMessage.warning).toHaveBeenCalledWith('来源附件不存在或已被清理')
    expect(mocks.ElMessage.error).not.toHaveBeenCalled()
    expect(window.open).not.toHaveBeenCalled()
  })

  it('附件缺失（1000018011）下载降级为警告提示', async () => {
    mocks.downloadFile.mockRejectedValueOnce(notFoundError())
    const s = useRequirementSourceFile()

    await s.download(SOURCE)

    expect(mocks.ElMessage.warning).toHaveBeenCalledWith('来源附件不存在或已被清理')
    expect(mocks.ElMessage.error).not.toHaveBeenCalled()
  })

  it('其他失败展示错误消息', async () => {
    mocks.fetchFilePreviewUrl.mockRejectedValueOnce(new Error('服务不可用'))
    const s = useRequirementSourceFile()

    await s.preview(SOURCE)

    expect(mocks.ElMessage.error).toHaveBeenCalledWith('服务不可用')
  })

  it('无来源附件时短路不发请求', async () => {
    const s = useRequirementSourceFile()

    await s.preview(null)
    await s.download(undefined)

    expect(mocks.fetchFilePreviewUrl).not.toHaveBeenCalled()
    expect(mocks.downloadFile).not.toHaveBeenCalled()
  })
})
