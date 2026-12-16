import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { submitAiTask } from '@/services/ai'
import { fetchAiExecPrecheck } from '@/services/project/functional-testing/plan'
import type { UiExecBlockType, UiExecSubmitInput, UiExecPrecheck } from '@/types'
import { uiExecBlockText, UI_EXEC_ACTION_FIELDS } from './uiExecutionPresentation'

/** 发起失败码（详设 09 §3.7 / ErrorCodeConstants）：前端只做引导，服务端仍独立复核 */
const SNAPSHOT_MISMATCH = 1000011048
const MODEL_UNAVAILABLE = 1000011044
const DUPLICATE_RUNNING = 1000011043
const RUNNER_BUSY = 1000011045
const NO_CASE = 1000011050

export interface UseAiExecutionLaunchOptions {
  planId: string
  onLaunched?: (taskId: string) => void
  onViewRunning?: (taskId: string) => void
}

type CorrectableField = 'runner' | 'environment' | 'cases'

function errorMessage(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? error.message : fallback
}

function errorCode(error: unknown): number | undefined {
  if (error instanceof Error && 'code' in error) {
    const code = (error as Error & { code?: number }).code
    return typeof code === 'number' ? code : undefined
  }
  return undefined
}

export function useAiExecutionLaunch(options: UseAiExecutionLaunchOptions) {
  const visible = ref(false)
  const loading = ref(false)
  const submitting = ref(false)
  const precheck = ref<UiExecPrecheck | null>(null)
  const loadError = ref('')
  const submitError = ref('')
  const relaunch = ref(false)

  const modelId = ref('')
  const scope = ref<'all' | 'selected'>('all')
  const selectedCaseIds = ref<string[]>([])
  const environmentId = ref('')
  const stepActionLimit = ref<number | null>(null)
  const batchActionLimit = ref<number | null>(null)
  const batchTokenLimit = ref<number | null>(null)
  const batchCostLimit = ref<number | null>(null)

  const models = computed(() => precheck.value?.models ?? [])
  const environments = computed(() => precheck.value?.environments ?? [])
  const cases = computed(() => precheck.value?.cases ?? [])

  const blockType = computed<UiExecBlockType | null>(() => precheck.value?.blockType ?? null)
  const blockReason = computed(() => precheck.value?.blockReason ?? null)
  const blockText = computed(() => uiExecBlockText(blockReason.value))
  const runningTaskId = computed(() => precheck.value?.progress?.runningTaskId ?? null)

  const runnerHint = computed(() => {
    const preferred = precheck.value?.runner?.preferred
    if (preferred === 'cli') return '将由共享执行端执行'
    if (preferred === 'desktop-hosted') return '将在本机执行（桌面版）'
    return ''
  })

  /** 按服务端 correctableActions 定位需高亮的控件，不根据 reason 文案猜测 */
  const correctableFields = computed<Set<CorrectableField>>(() => {
    const fields = new Set<CorrectableField>()
    for (const action of precheck.value?.correctableActions ?? []) {
      const field = UI_EXEC_ACTION_FIELDS[action]
      if (field) fields.add(field)
    }
    return fields
  })

  /** no_candidate 是唯一靠手选即可消除的阻断：所选非空即视为已修正，无需重拉预检（交互 07 §2.3） */
  const manualCandidateResolved = computed(
    () =>
      blockReason.value === 'no_candidate' &&
      scope.value === 'selected' &&
      selectedCaseIds.value.length > 0,
  )
  /** 手选候选后收起阻断提示，避免与可提交状态自相矛盾（原型 no_candidate 演示） */
  const blockAlertVisible = computed(
    () => precheck.value !== null && !precheck.value.runnable && !manualCandidateResolved.value,
  )
  /** 只有硬阻断在弹窗内不可纠正，其余保留表单供手选或重检（详设 09 §3.7 阻断分级） */
  const formDisabled = computed(() => submitting.value || blockType.value === 'hard')

  const canSubmit = computed(() => {
    const data = precheck.value
    if (!data || loading.value || submitting.value || loadError.value) return false
    if (!data.runnable && !manualCandidateResolved.value) return false
    if (!data.snapshotRevision || !modelId.value || !environmentId.value) return false
    if (models.value.length === 0 || environments.value.length === 0) return false
    const params = data.params
    if (!params) return false
    const step = stepActionLimit.value ?? params.stepActionLimit
    const batch = batchActionLimit.value ?? params.batchActionLimit
    const tokens = batchTokenLimit.value ?? params.batchTokenLimit
    const cost = batchCostLimit.value ?? params.batchCostLimit
    if (step < 1 || step > params.stepActionLimitMax) return false
    if (batch < 1 || batch > params.batchActionLimitMax) return false
    if (tokens < 1 || cost < 1) return false
    if (scope.value === 'selected' && selectedCaseIds.value.length === 0) return false
    return true
  })

  /** preserve=true 时保留用户已填表单，仅刷新 precheck 快照与用例候选 */
  function applyPrecheck(data: UiExecPrecheck, preserve: boolean): void {
    precheck.value = data
    if (preserve) {
      const validIds = new Set((data.cases ?? []).map((item) => item.id))
      selectedCaseIds.value = selectedCaseIds.value.filter((id) => validIds.has(id))
      return
    }
    const defaultModel = models.value.find((item) => item.isDefault) ?? models.value[0]
    modelId.value = defaultModel?.id ?? ''
    const bound = environments.value.find((item) => item.id === data.boundEnvironmentId)
    const environment = bound ?? environments.value.find((item) => item.isDefault) ?? environments.value[0]
    environmentId.value = environment?.id ?? ''
    scope.value = relaunch.value ? 'selected' : 'all'
    selectedCaseIds.value = relaunch.value
      ? (data.cases ?? [])
          .filter((item) => !item.actionOutcomeUnknown && ['untested', 'block'].includes(item.lastResult))
          .map((item) => item.id)
      : []
    // 零候选没有可预勾选项：直接切到「所选」并清空，让用户逐条手选重跑（交互 07 §2.3）
    if (data.blockReason === 'no_candidate') {
      scope.value = 'selected'
      selectedCaseIds.value = []
    }
    const params = data.params
    stepActionLimit.value = params?.stepActionLimit ?? null
    batchActionLimit.value = params?.batchActionLimit ?? null
    batchTokenLimit.value = params?.batchTokenLimit ?? null
    batchCostLimit.value = params?.batchCostLimit ?? null
  }

  async function loadPrecheck(keepDialog: boolean, preserve = false): Promise<void> {
    loading.value = true
    loadError.value = ''
    try {
      const data = await fetchAiExecPrecheck(options.planId)
      applyPrecheck(data, preserve)
      visible.value = true
    } catch (error) {
      const message = errorMessage(error, '获取 AI 执行预检失败')
      if (keepDialog) loadError.value = message
      else ElMessage.error(message)
    } finally {
      loading.value = false
    }
  }

  async function open(relaunchMode = false): Promise<void> {
    relaunch.value = relaunchMode
    submitError.value = ''
    await loadPrecheck(false)
  }

  async function retry(): Promise<void> {
    submitError.value = ''
    await loadPrecheck(true, true)
  }

  function close(): void {
    visible.value = false
  }

  async function submit(): Promise<void> {
    if (!canSubmit.value || !precheck.value?.snapshotRevision) return
    submitting.value = true
    submitError.value = ''
    const input: UiExecSubmitInput = {
      planId: options.planId,
      scope: scope.value,
      snapshotRevision: precheck.value.snapshotRevision,
      environmentId: environmentId.value,
      modelId: modelId.value,
      stepActionLimit: stepActionLimit.value ?? 50,
      batchActionLimit: batchActionLimit.value ?? 500,
      batchTokenLimit: batchTokenLimit.value ?? 3_000_000,
      batchCostLimit: batchCostLimit.value ?? 50,
    }
    if (scope.value === 'selected') input.caseIds = [...selectedCaseIds.value]
    try {
      const task = await submitAiTask('ui_execution', { ...input }, 0)
      visible.value = false
      options.onLaunched?.(task.taskId)
    } catch (error) {
      const code = errorCode(error)
      const message = errorMessage(error, '发起 AI 执行失败')
      if (code === SNAPSHOT_MISMATCH) {
        submitError.value = '计划已更新，请重新确认用例范围'
        await loadPrecheck(true, true)
      } else if (code === MODEL_UNAVAILABLE) {
        submitError.value = message
        await loadPrecheck(true, true)
      } else if (code === DUPLICATE_RUNNING) {
        submitError.value = message
        const taskId = runningTaskId.value
        if (taskId) options.onViewRunning?.(taskId)
      } else if (code === RUNNER_BUSY) {
        submitError.value = message
        await loadPrecheck(true, true)
      } else if (code === NO_CASE) {
        submitError.value = '无可发起用例，请手动勾选'
      } else {
        submitError.value = message
      }
    } finally {
      submitting.value = false
    }
  }

  return {
    visible,
    loading,
    submitting,
    precheck,
    loadError,
    submitError,
    relaunch,
    models,
    environments,
    cases,
    blockType,
    blockReason,
    blockText,
    blockAlertVisible,
    formDisabled,
    runningTaskId,
    runnerHint,
    correctableFields,
    canSubmit,
    modelId,
    scope,
    selectedCaseIds,
    environmentId,
    stepActionLimit,
    batchActionLimit,
    batchTokenLimit,
    batchCostLimit,
    open,
    close,
    retry,
    submit,
  }
}
