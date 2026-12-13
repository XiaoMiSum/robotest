import { computed, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  fetchFtPresetActions,
  saveFtPresetActions,
} from '@/services/project/functional-testing/presetActions'
import type { FtPresetActionDTO } from '@/types'
import {
  clonePresetSteps,
  denormalizePresetSteps,
  normalizePresetSteps,
  validatePresetSteps,
  type FtReferenceOptions,
  type FtStepIssue,
} from './ftPresetValidation'

function errorMessage(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? error.message : fallback
}

/** 项目默认流程全页草稿：与环境编辑完全隔离，保存只提交项目默认序列 */
export function useFtPresetActions() {
  const committed = ref<FtPresetActionDTO[]>([])
  const draft = ref<FtPresetActionDTO[]>([])
  const updatedAt = ref<string | null>(null)
  const loading = ref(false)
  const error = ref('')
  const initialized = ref(false)
  const saving = ref(false)
  const issues = ref<FtStepIssue[]>([])
  const dirty = computed(
    () => initialized.value && JSON.stringify(draft.value) !== JSON.stringify(committed.value),
  )

  async function load(): Promise<void> {
    loading.value = true
    error.value = ''
    try {
      const data = await fetchFtPresetActions()
      committed.value = normalizePresetSteps(data.steps ?? [])
      updatedAt.value = data.updatedAt ?? null
    } catch (err) {
      // 总览横幅与项目默认流程页独立显示错误与重试，不阻塞环境配置
      error.value = errorMessage(err, '项目默认流程加载失败，请重试')
    } finally {
      loading.value = false
    }
  }

  function beginEdit(): void {
    draft.value = clonePresetSteps(committed.value)
    issues.value = []
    initialized.value = true
  }

  function cancelEdit(): void {
    draft.value = []
    issues.value = []
    initialized.value = false
  }

  async function confirmLeave(): Promise<boolean> {
    if (!dirty.value) return true
    try {
      await ElMessageBox.confirm('项目默认流程修改未保存，返回将丢弃。确认返回？', '未保存修改', {
        type: 'warning',
        confirmButtonText: '返回',
        cancelButtonText: '取消',
      })
      return true
    } catch {
      return false
    }
  }

  async function save(reference: FtReferenceOptions, complete: boolean): Promise<boolean> {
    // 部分详情失败时选项不完整，宁可阻止保存也不按残缺列表误判引用
    if (!complete) {
      ElMessage.warning('引用选项未加载完整，请重试后再保存')
      return false
    }
    const found = validatePresetSteps(draft.value, reference)
    issues.value = found
    if (found.length) {
      ElMessage.error(found[0].msg)
      return false
    }
    saving.value = true
    try {
      await saveFtPresetActions(denormalizePresetSteps(draft.value))
      committed.value = clonePresetSteps(draft.value)
      updatedAt.value = new Date().toISOString()
      ElMessage.success('项目默认流程已保存')
      return true
    } catch (err) {
      // 失败保留草稿，让用户修改后重试
      ElMessage.error(errorMessage(err, '保存失败，请重试'))
      return false
    } finally {
      saving.value = false
    }
  }

  return {
    committed,
    draft,
    updatedAt,
    loading,
    error,
    initialized,
    saving,
    issues,
    dirty,
    load,
    beginEdit,
    cancelEdit,
    confirmLeave,
    save,
  }
}
