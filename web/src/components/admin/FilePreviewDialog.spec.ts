import { describe, expect, it } from 'vitest'
import componentSource from './FilePreviewDialog.vue?raw'
import { resolvePreviewKind } from '@/composables/admin/useFilePreview'
import type { FileItem } from '@/types'

function item(overrides: Partial<FileItem>): FileItem {
  return {
    id: 'f1',
    fileName: 'a.bin',
    fileSize: 0,
    contentType: null,
    uploaderId: 'u1',
    uploaderName: null,
    createdAt: '2026-01-01T00:00:00Z',
    ...overrides,
  }
}

describe('FilePreviewDialog 文件预览弹窗（交互 4.3）', () => {
  it('按 contentType 判定内联渲染类型', () => {
    expect(resolvePreviewKind(item({ contentType: 'image/png', fileName: 'a.png' }))).toBe('image')
    expect(resolvePreviewKind(item({ contentType: 'application/pdf', fileName: 'a.pdf' }))).toBe('pdf')
    expect(resolvePreviewKind(item({ contentType: 'text/markdown', fileName: 'a.md' }))).toBe('text')
    expect(resolvePreviewKind(item({ contentType: 'video/mp4', fileName: 'a.mp4' }))).toBe('video')
    expect(resolvePreviewKind(item({ contentType: 'audio/mpeg', fileName: 'a.mp3' }))).toBe('audio')
  })

  it('contentType 缺失时按扩展名兜底，未知类型归为不支持', () => {
    expect(resolvePreviewKind(item({ fileName: 'shot.png' }))).toBe('image')
    expect(
      resolvePreviewKind(
        item({
          contentType:
            'application/vnd.openxmlformats-officedocument.wordprocessingml.document',
          fileName: 'a.docx',
        }),
      ),
    ).toBe('unsupported')
    expect(resolvePreviewKind(item({ contentType: 'application/zip', fileName: 'a.zip' }))).toBe(
      'unsupported',
    )
    expect(resolvePreviewKind(null)).toBe('unsupported')
  })

  it('模板按类型内联渲染并在不支持时提示下载', () => {
    expect(componentSource).toContain('el-image')
    expect(componentSource).toContain('<iframe')
    expect(componentSource).toContain('<video')
    expect(componentSource).toContain('<audio')
    expect(componentSource).toContain('该文件类型暂不支持在线预览')
    expect(componentSource).toContain('destroy-on-close')
  })

  it('不再新开浏览器窗口', () => {
    expect(componentSource).not.toContain('window.open')
  })
})
