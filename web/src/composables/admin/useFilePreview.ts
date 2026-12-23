import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { downloadFile, fetchFilePreviewUrl } from '@/services/files'
import type { FileItem } from '@/types'

export type PreviewKind = 'image' | 'pdf' | 'video' | 'audio' | 'text' | 'unsupported'

function extOf(name: string): string {
  const index = name.lastIndexOf('.')
  return index >= 0 ? name.slice(index + 1).toLowerCase() : ''
}

// 以 contentType 为主、扩展名兜底判定内联渲染方式；Office / 压缩包等无原生渲染能力归为不支持
export function resolvePreviewKind(file: FileItem | null): PreviewKind {
  if (!file) return 'unsupported'
  const contentType = (file.contentType || '').toLowerCase()
  if (contentType.startsWith('image/')) return 'image'
  if (contentType === 'application/pdf') return 'pdf'
  if (contentType.startsWith('video/')) return 'video'
  if (contentType.startsWith('audio/')) return 'audio'
  if (
    contentType.startsWith('text/') ||
    contentType === 'application/json' ||
    contentType === 'application/xml' ||
    contentType.endsWith('+json') ||
    contentType.endsWith('+xml')
  ) {
    return 'text'
  }
  const ext = extOf(file.fileName)
  if (['png', 'jpg', 'jpeg', 'gif', 'webp', 'svg', 'bmp', 'ico'].includes(ext)) return 'image'
  if (ext === 'pdf') return 'pdf'
  if (['mp4', 'webm', 'ogg', 'mov', 'm4v'].includes(ext)) return 'video'
  if (['mp3', 'wav', 'ogg', 'm4a', 'flac'].includes(ext)) return 'audio'
  if (
    ['md', 'markdown', 'txt', 'log', 'json', 'xml', 'csv', 'yaml', 'yml', 'html', 'htm'].includes(ext)
  ) {
    return 'text'
  }
  return 'unsupported'
}

/**
 * 文件预览弹窗的数据编排：仅在可内联渲染时换取 presigned 地址，关闭即丢弃本次地址（不缓存）；
 * 下载复用统一 downloadFile，与页面其余下载行为一致。
 */
export function useFilePreview() {
  const loading = ref(false)
  const errorMsg = ref('')
  const previewUrl = ref('')
  const kind = ref<PreviewKind>('unsupported')
  let requestId = 0

  async function load(file: FileItem | null) {
    kind.value = resolvePreviewKind(file)
    if (!file || kind.value === 'unsupported') {
      errorMsg.value = ''
      previewUrl.value = ''
      loading.value = false
      return
    }
    const current = ++requestId
    loading.value = true
    errorMsg.value = ''
    previewUrl.value = ''
    try {
      const { url } = await fetchFilePreviewUrl(file.id)
      if (current !== requestId) return
      previewUrl.value = url
    } catch (err) {
      if (current !== requestId) return
      errorMsg.value = err instanceof Error ? err.message : '获取预览地址失败'
    } finally {
      if (current === requestId) loading.value = false
    }
  }

  function reset() {
    requestId += 1
    previewUrl.value = ''
    errorMsg.value = ''
    loading.value = false
  }

  async function download(file: FileItem | null) {
    if (!file) return
    try {
      await downloadFile(file.id, file.fileName)
    } catch (err) {
      ElMessage.error(err instanceof Error ? err.message : '下载失败')
    }
  }

  return { loading, errorMsg, previewUrl, kind, load, reset, download }
}
