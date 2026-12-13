import { computed, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  createFtEnvironment,
  deleteFtEnvironment,
  fetchFtEnvironment,
  fetchFtEnvironments,
  setFtEnvironmentDefault,
  testFtEnvironmentConnection,
  updateFtEnvironment,
} from '@/services/project/functional-testing/environment'
import type {
  FtEnvironmentDraft,
  FtEnvironmentFormMode,
  FtEnvironmentListItem,
  FtPresetActionDTO,
} from '@/types'
import {
  buildSavePayload,
  createDraftFromSource,
  createEmptyDraft,
  detailToDraft,
  mapServerCodeToGroup,
  validateEnvironmentForm,
  type FtFormGroup,
  type FtFormIssue,
} from './ftEnvironmentPayload'
import { normalizePresetSteps } from './ftPresetValidation'

interface ServiceFailure extends Error {
  code?: number
}

function errorMessage(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? error.message : fallback
}

function codeOf(error: unknown): number {
  if (!(error instanceof Error)) return 0
  const code = (error as ServiceFailure).code
  return typeof code === 'number' ? code : 0
}

async function confirmDiscard(message: string, confirmText: string): Promise<boolean> {
  try {
    await ElMessageBox.confirm(message, '未保存修改', {
      type: 'warning',
      confirmButtonText: confirmText,
      cancelButtonText: '取消',
    })
    return true
  } catch {
    return false
  }
}

export function useFtEnvironmentPage(options: { onEnvironmentChanged?: () => void } = {}) {
  const list = ref<FtEnvironmentListItem[]>([])
  const listLoading = ref(false)
  const listError = ref('')
  const detailLoading = ref(false)
  const detailError = ref('')
  const selectedId = ref('')
  const lastEditId = ref('')
  const formMode = ref<FtEnvironmentFormMode>('edit')
  const copySourceId = ref('')
  const copySourceName = ref('')
  const draft = ref<FtEnvironmentDraft>(createEmptyDraft())
  const envSteps = ref<FtPresetActionDTO[]>([])
  const dirty = ref(false)
  const saving = ref(false)
  const testing = ref(false)
  const formIssues = ref<FtFormIssue[]>([])
  const highlightGroup = ref<FtFormGroup | ''>('')

  const isNew = computed(() => formMode.value !== 'edit')
  const selected = computed(() => list.value.find((item) => item.id === selectedId.value) ?? null)
  const entryOptions = computed(() =>
    draft.value.entryUrls.map((entry) => entry.name.trim()).filter(Boolean),
  )
  const aliasOptions = computed(() =>
    draft.value.accounts.map((account) => account.alias.trim()).filter(Boolean),
  )
  const environmentReferenceOptions = computed(() => ({
    entryNames: entryOptions.value,
    aliases: aliasOptions.value,
  }))

  function markDirty(): void {
    dirty.value = true
  }

  function clearHighlight(): void {
    highlightGroup.value = ''
  }

  async function loadList(): Promise<void> {
    listLoading.value = true
    listError.value = ''
    try {
      list.value = await fetchFtEnvironments()
    } catch (err) {
      // 失败必须显示错误与重试，不能降级成空列表误导「去创建」
      list.value = []
      listError.value = errorMessage(err, '环境列表加载失败，请重试')
      ElMessage.error(listError.value)
    } finally {
      listLoading.value = false
    }
  }

  async function doSelect(id: string): Promise<boolean> {
    selectedId.value = id
    formMode.value = 'edit'
    copySourceId.value = ''
    copySourceName.value = ''
    detailLoading.value = true
    detailError.value = ''
    try {
      const detail = await fetchFtEnvironment(id)
      selectedId.value = id
      lastEditId.value = id
      draft.value = detailToDraft(detail)
      envSteps.value = normalizePresetSteps(detail.initialActions ?? [])
      formIssues.value = []
      dirty.value = false
      return true
    } catch (err) {
      draft.value = createEmptyDraft()
      envSteps.value = []
      detailError.value = errorMessage(err, '环境详情加载失败，请重试')
      ElMessage.error(detailError.value)
      return false
    } finally {
      detailLoading.value = false
    }
  }

  async function selectEnvironment(id: string, skipConfirm = false): Promise<boolean> {
    if (id === selectedId.value && !isNew.value) return true
    if (
      !skipConfirm &&
      dirty.value &&
      !(await confirmDiscard('当前修改未保存，切换将丢弃。确认切换环境？', '切换'))
    ) {
      return false
    }
    return doSelect(id)
  }

  async function startCreate(skipConfirm = false): Promise<boolean> {
    if (
      !skipConfirm &&
      dirty.value &&
      !(await confirmDiscard('当前修改未保存，新建将丢弃。确认继续？', '继续'))
    ) {
      return false
    }
    lastEditId.value = selectedId.value
    selectedId.value = ''
    formMode.value = 'create'
    copySourceId.value = ''
    copySourceName.value = ''
    draft.value = createEmptyDraft()
    envSteps.value = []
    detailError.value = ''
    formIssues.value = []
    dirty.value = false
    highlightGroup.value = ''
    return true
  }

  async function startCopy(sourceId = '', skipConfirm = false): Promise<boolean> {
    const id = sourceId || selectedId.value
    if (!id) return false
    if (
      !skipConfirm &&
      dirty.value &&
      !(await confirmDiscard('当前修改未保存，复制将丢弃。确认继续？', '继续'))
    ) {
      return false
    }
    detailLoading.value = true
    try {
      // 复制以服务端详情为准，避免把未保存草稿带到新建态
      const source = await fetchFtEnvironment(id)
      lastEditId.value = id
      draft.value = createDraftFromSource(source)
      envSteps.value = normalizePresetSteps(source.initialActions ?? [])
      copySourceId.value = id
      copySourceName.value = source.name
      formMode.value = 'copy'
      selectedId.value = ''
      detailError.value = ''
      formIssues.value = []
      dirty.value = false
      highlightGroup.value = ''
      return true
    } catch (err) {
      ElMessage.error(errorMessage(err, '加载源环境失败，请重试'))
      return false
    } finally {
      detailLoading.value = false
    }
  }

  function resetSelection(): void {
    selectedId.value = ''
    formMode.value = 'edit'
    copySourceId.value = ''
    copySourceName.value = ''
    draft.value = createEmptyDraft()
    envSteps.value = []
    detailError.value = ''
    formIssues.value = []
    dirty.value = false
    highlightGroup.value = ''
  }

  async function cancelCreate(): Promise<void> {
    if (
      lastEditId.value &&
      list.value.some((item) => item.id === lastEditId.value)
    ) {
      await doSelect(lastEditId.value)
      return
    }
    resetSelection()
  }

  async function save(): Promise<boolean> {
    if (detailLoading.value || saving.value) return false
    const issues = validateEnvironmentForm(draft.value, envSteps.value, {
      isNew: isNew.value,
      existingNames: list.value.map((item) => item.name),
      entryNames: entryOptions.value,
      aliases: aliasOptions.value,
    })
    formIssues.value = issues
    if (issues.length) {
      highlightGroup.value = issues[0].group
      ElMessage.error(issues[0].msg)
      return false
    }

    const wasNew = isNew.value
    const targetId = selectedId.value
    saving.value = true
    try {
      const payload = buildSavePayload(draft.value, envSteps.value)
      const saved = wasNew
        ? await createFtEnvironment(payload)
        : await updateFtEnvironment(targetId, payload)
      await loadList()
      const nextId = saved.id || targetId
      if (nextId) await doSelect(nextId)
      dirty.value = false
      options.onEnvironmentChanged?.()
      ElMessage.success(wasNew ? '环境已创建' : '已保存')
      return true
    } catch (err) {
      const group = mapServerCodeToGroup(codeOf(err), errorMessage(err, ''))
      if (group) highlightGroup.value = group
      // 服务端拒绝时保留草稿，用户可直接修正后重试
      ElMessage.error(errorMessage(err, '保存失败，请重试'))
      return false
    } finally {
      saving.value = false
    }
  }

  async function testConnection(id = ''): Promise<boolean> {
    const targetId = id || selectedId.value
    if (!targetId || testing.value) return false
    const entryCount =
      !id && !isNew.value
        ? draft.value.entryUrls.length
        : (list.value.find((item) => item.id === targetId)?.entryCount ?? 0)
    if (!entryCount) {
      ElMessage.warning('请先添加入口 URL')
      return false
    }
    testing.value = true
    try {
      const result = await testFtEnvironmentConnection(targetId)
      if (result.success) {
        ElMessage.success(
          `连接成功：${result.reachable}/${result.total} 个入口可访问（耗时 ${result.durationMs}ms）`,
        )
      } else {
        const failed = result.items.find((item) => !item.success)
        ElMessage.error(
          failed
            ? `连接失败：${failed.name} ${failed.message}`
            : '连接失败，请检查入口 URL 后重试',
        )
      }
      return result.success
    } catch (err) {
      ElMessage.error(errorMessage(err, '连接测试失败，请重试'))
      return false
    } finally {
      testing.value = false
    }
  }

  async function setDefault(id: string): Promise<boolean> {
    const target = list.value.find((item) => item.id === id)
    const confirmed = await confirmDiscard(
      `确认将「${target?.name ?? ''}」设为默认？其他环境的默认标记将取消。`,
      '设为默认',
    )
    if (!confirmed) return false
    try {
      await setFtEnvironmentDefault(id)
      await loadList()
      options.onEnvironmentChanged?.()
      ElMessage.success('已设为默认')
      return true
    } catch (err) {
      ElMessage.error(errorMessage(err, '设为默认失败，请重试'))
      return false
    }
  }

  async function remove(id = ''): Promise<boolean> {
    const targetId = id || selectedId.value
    if (!targetId) return false
    const target = list.value.find((item) => item.id === targetId) ?? selected.value
    const confirmed = await confirmDiscard(
      `删除后被计划引用的展示将降级为已删除环境，执行中批次不受影响。确认删除「${target?.name ?? ''}」？`,
      '删除',
    ).catch(() => false)
    if (!confirmed) return false

    try {
      await deleteFtEnvironment(targetId)
      await loadList()
      options.onEnvironmentChanged?.()
      if (selectedId.value === targetId) resetSelection()
      ElMessage.success('已删除环境')
      return true
    } catch (err) {
      ElMessage.error(errorMessage(err, '删除失败，请重试'))
      return false
    }
  }

  async function confirmLeave(): Promise<boolean> {
    if (!dirty.value) return true
    return confirmDiscard('当前修改未保存，离开将丢弃。确认离开？', '离开')
  }

  return {
    list,
    listLoading,
    listError,
    detailLoading,
    detailError,
    selectedId,
    formMode,
    copySourceId,
    copySourceName,
    draft,
    envSteps,
    dirty,
    saving,
    testing,
    formIssues,
    highlightGroup,
    isNew,
    selected,
    entryOptions,
    aliasOptions,
    environmentReferenceOptions,
    markDirty,
    clearHighlight,
    resetSelection,
    loadList,
    doSelect,
    selectEnvironment,
    startCreate,
    startCopy,
    cancelCreate,
    save,
    testConnection,
    setDefault,
    remove,
    confirmLeave,
  }
}
