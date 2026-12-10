import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { downloadFile, fetchFilePreviewUrl } from '@/services/files'
import type { RequirementSourceFile } from '@/types'

/** 来源附件不存在（1000018011）：文件行或对象已清理，仅提示不阻断页面（需求详设 6） */
const SOURCE_ATTACHMENT_NOT_FOUND = 1000018011

function errorCodeOf(error: unknown): number | undefined {
  if (error instanceof Error && 'code' in error) {
    const code = (error as Error & { code?: number }).code
    return typeof code === 'number' ? code : undefined
  }
  return undefined
}

function errorMessageOf(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? error.message : fallback
}

/** 来源附件预览与下载（交互 07 §2.2.2）：presigned 换签，附件缺失时降级提示 */
export function useRequirementSourceFile() {
  const busy = ref(false)

  async function preview(source: RequirementSourceFile | null | undefined): Promise<void> {
    if (source === null || source === undefined || busy.value) return
    busy.value = true
    try {
      const { url } = await fetchFilePreviewUrl(source.fileId)
      window.open(url, '_blank', 'noopener')
    } catch (err) {
      if (errorCodeOf(err) === SOURCE_ATTACHMENT_NOT_FOUND) {
        ElMessage.warning('来源附件不存在或已被清理')
      } else {
        ElMessage.error(errorMessageOf(err, '预览来源附件失败'))
      }
    } finally {
      busy.value = false
    }
  }

  async function download(source: RequirementSourceFile | null | undefined): Promise<void> {
    if (source === null || source === undefined || busy.value) return
    busy.value = true
    try {
      await downloadFile(source.fileId, source.name)
    } catch (err) {
      if (errorCodeOf(err) === SOURCE_ATTACHMENT_NOT_FOUND) {
        ElMessage.warning('来源附件不存在或已被清理')
      } else {
        ElMessage.error(errorMessageOf(err, '下载来源附件失败'))
      }
    } finally {
      busy.value = false
    }
  }

  return { busy, preview, download }
}
