import { computed, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  fetchFtPresetActions,
  saveFtPresetActions,
} from '@/services/project/functional-testing/presetActions'
import type { FtPresetActionDTO } from '@/types'
import {
  clonePresetSteps,
  validatePresetSteps,
  type FtReferenceOptions,
  type FtStepIssue,
} from './ftPresetValidation'

function errorMessage(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? error.message : fallback
}

export function useFtPresetActions() {
  const committed = ref<FtPresetActionDTO[]>([])
  const draft = ref<FtPresetActionDTO[]>([])
  const updatedAt = ref<string | null>(null)
  const loading = ref(false)
  const error = ref('')
  const expanded = ref(false)
  const saving = ref(false)
  const issues = ref<FtStepIssue[]>([])
  // 只有展开且与已提交序列不同才算脏，避免打开编辑器却不修改也拦截离开
  const dirty = computed(
    () => expanded.value && JSON.stringify(draft.value) !== JSON.stringify(committed.value),
  )

  async function load(): Promise<void> {
    loading.value = true
    error.value = ''
    try {
      const data = await fetchFtPresetActions()
      committed.value = clonePresetSteps(data.steps ?? [])
      updatedAt.value = data.updatedAt ?? null
    } catch (err) {
      // 置顶区块独立显示错误与重试，不阻塞右侧环境表单
      error.value = errorMessage(err, '预置动作加载失败，请重试')
    } finally {
      loading.value = false
    }
  }

  function beginEdit(): void {
    draft.value = clonePresetSteps(committed.value)
    issues.value = []
    expanded.value = true
  }

  function cancelEdit(): void {
    expanded.value = false
    issues.value = []
    draft.value = []
  }

  async function confirmLeave(): Promise<boolean> {
    if (!dirty.value) return true
    try {
      await ElMessageBox.confirm('项目预置动作修改未保存，离开将丢弃。确认离开？', '未保存修改', {
        type: 'warning',
        confirmButtonText: '离开',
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
      await saveFtPresetActions(clonePresetSteps(draft.value))
      committed.value = clonePresetSteps(draft.value)
      expanded.value = false
      ElMessage.success('项目默认预置动作已保存')
      return true
    } catch (err) {
      // 失败保持展开并保留草稿，让用户修改后重试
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
    expanded,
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
