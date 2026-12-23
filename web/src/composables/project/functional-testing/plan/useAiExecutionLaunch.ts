import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { submitAiTask } from '@/services/ai'
import { fetchAiExecPrecheck } from '@/services/project/functional-testing/plan'
import type { UiExecBlockType, UiExecSubmitInput, UiExecPrecheck } from '@/types'
import { UI_EXEC_ACTION_FIELDS } from './uiExecutionPresentation'

/** 发起失败码（详设 09 §3.7 / ErrorCodeConstants）：前端只做引导，服务端仍独立复核 */
const SNAPSHOT_MISMATCH = 1000011048
const MODEL_UNAVAILABLE = 1000011044
const RUNNER_BUSY = 1000011045
const NO_CASE = 1000011050

export interface UseAiExecutionLaunchOptions {
  planId: string
  onLaunched?: (taskId: string) => void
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

/** 普通文本框输入：留空或非数字回落默认值，越界仍由 canSubmit 拦截 */
function limitNumber(text: string, fallback: number): number {
  const trimmed = text.trim()
  const value = Number(trimmed)
  return trimmed !== '' && Number.isFinite(value) ? value : fallback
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
  // 上限用普通文本输入承载，留空或非数字回落默认值（交互 07 §2.3）
  const stepActionLimit = ref('')

  const models = computed(() => precheck.value?.models ?? [])
  const environments = computed(() => precheck.value?.environments ?? [])
  const cases = computed(() => precheck.value?.cases ?? [])

  const blockType = computed<UiExecBlockType | null>(() => precheck.value?.blockType ?? null)
  const blockReason = computed(() => precheck.value?.blockReason ?? null)

  const runnerHint = computed(() => {
    // 单形态按需编排：默认提示提交后由服务端拉起一次性执行器，阻断按快照分级（交互 07 §2.3）
    if (precheck.value?.blockReason === 'no_runner') {
      return '执行端编排服务不可用，请稍后重试或联系管理员'
    }
    if (precheck.value?.blockReason === 'runner_busy') {
      return '执行端并发已满，请稍后重试'
    }
    return '提交后由服务端按需启动一次性执行器'
  })

  /** 只有执行端阻断把提示行转红；环境等其它阻断就地提示在各自行 */
  const runnerBlocked = computed(
    () =>
      precheck.value?.blockReason === 'no_runner' || precheck.value?.blockReason === 'runner_busy',
  )

  /** 环境列表为空时就地提示，不渲染独立阻断条（交互 07 §2.3） */
  const environmentHint = computed(() =>
    environments.value.length === 0 ? '请先创建执行环境并配置入口 URL' : '',
  )

  /** 按服务端 correctableActions 定位需高亮的控件，不根据 reason 文案猜测 */
  const correctableFields = computed<Set<CorrectableField>>(() => {
    const fields = new Set<CorrectableField>()
    for (const action of precheck.value?.correctableActions ?? []) {
      const field = UI_EXEC_ACTION_FIELDS[action]
      if (field) fields.add(field)
    }
    return fields
  })

  /** 只有硬阻断在弹窗内不可纠正，其余保留表单供手选或重检（详设 09 §3.7 阻断分级） */
  const formDisabled = computed(() => submitting.value || blockType.value === 'hard')

  const canSubmit = computed(() => {
    const data = precheck.value
    if (!data || !data.runnable || loading.value || submitting.value || loadError.value) return false
    if (!data.snapshotRevision || !modelId.value || !environmentId.value) return false
    if (models.value.length === 0 || environments.value.length === 0) return false
    const params = data.params
    if (!params) return false
    const step = limitNumber(stepActionLimit.value, params.stepActionLimit)
    if (step < 1 || step > params.stepActionLimitMax) return false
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
    // 默认 scope=all 下发全部关联用例，不按结果状态过滤或预勾选（详设 09 §3.8 / 交互 07 §2.3）
    scope.value = 'all'
    selectedCaseIds.value = []
    const params = data.params
    stepActionLimit.value = params ? String(params.stepActionLimit) : ''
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
      stepActionLimit: limitNumber(stepActionLimit.value, 50),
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
    formDisabled,
    runnerHint,
    runnerBlocked,
    environmentHint,
    correctableFields,
    canSubmit,
    modelId,
    scope,
    selectedCaseIds,
    environmentId,
    stepActionLimit,
    open,
    close,
    retry,
    submit,
  }
}
