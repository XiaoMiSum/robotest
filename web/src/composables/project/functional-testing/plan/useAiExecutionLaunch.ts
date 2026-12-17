import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { submitAiTask } from '@/services/ai'
import { fetchAiExecPrecheck } from '@/services/project/functional-testing/plan'
import type { UiExecBlockType, UiExecSubmitInput, UiExecPrecheck } from '@/types'
import { UI_EXEC_ACTION_FIELDS } from './uiExecutionPresentation'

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

/** 普通文本框输入：留空或非数字回落默认值，越界仍由 canSubmit 拦截 */
function limitNumber(text: string, fallback: number): number {
  const trimmed = text.trim()
  const value = Number(trimmed)
  return trimmed !== '' && Number.isFinite(value) ? value : fallback
}

/** 批次上限按用例数放大：base 为最低保障，perCase 为每用例增量，max 为绝对安全阀。 */
function scaleLimit(count: number, base: number, perCase: number, max: number): number {
  return Math.min(max, Math.max(base, count * perCase))
}

export interface UiExecBudgetLimit {
  caseCount: number
  action: number
  token: number
  cost: number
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
  const batchActionLimit = ref('')
  const batchTokenLimit = ref('')
  const batchCostLimit = ref('')

  const models = computed(() => precheck.value?.models ?? [])
  const environments = computed(() => precheck.value?.environments ?? [])
  const cases = computed(() => precheck.value?.cases ?? [])

  /** 当前用例范围的计算上限：all 按全部关联用例，selected 按实际勾选数（详设 09 §3.8） */
  const budgetLimit = computed<UiExecBudgetLimit | null>(() => {
    const data = precheck.value
    const params = data?.params
    if (!data || !params) return null
    const caseCount = scope.value === 'selected' ? selectedCaseIds.value.length : data.totalAssociated
    const formula = params.budgetFormula
    if (!formula) {
      // 旧服务端未下发公式时退回 precheck 计算值，仍按当前范围收口
      return {
        caseCount,
        action: params.batchActionLimitMax,
        token: params.batchTokenLimitMax,
        cost: params.batchCostLimitMax,
      }
    }
    return {
      caseCount,
      action: scaleLimit(caseCount, formula.actionBase, formula.actionPerCase, formula.actionAbsoluteMax),
      token: scaleLimit(caseCount, formula.tokenBase, formula.tokenPerCase, formula.tokenAbsoluteMax),
      cost: scaleLimit(caseCount, formula.costBase, formula.costPerCase, formula.costAbsoluteMax),
    }
  })

  const blockType = computed<UiExecBlockType | null>(() => precheck.value?.blockType ?? null)
  const blockReason = computed(() => precheck.value?.blockReason ?? null)
  const runningTaskId = computed(() => precheck.value?.progress?.runningTaskId ?? null)

  const runnerHint = computed(() => {
    // 执行端自身的阻断优先于模式文案，否则无在线实例时整行提示为空（交互 07 §2.3）
    if (precheck.value?.blockReason === 'no_runner') return '公共与本机执行端均未在线'
    if (precheck.value?.blockReason === 'runner_busy') return '执行端忙，请稍后重试'
    const preferred = precheck.value?.runner?.preferred
    if (preferred === 'cli') return '将由公共执行端执行'
    if (preferred === 'desktop-hosted') return '将在本机执行（桌面版）'
    return ''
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
    const limits = budgetLimit.value
    if (!limits) return false
    const step = limitNumber(stepActionLimit.value, params.stepActionLimit)
    const batch = limitNumber(batchActionLimit.value, limits.action)
    const tokens = limitNumber(batchTokenLimit.value, limits.token)
    const cost = limitNumber(batchCostLimit.value, limits.cost)
    if (step < 1 || step > params.stepActionLimitMax) return false
    if (batch < 1 || batch > limits.action) return false
    if (tokens < 1 || tokens > limits.token) return false
    if (cost < 1 || cost > limits.cost) return false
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
    const params = data.params
    stepActionLimit.value = params ? String(params.stepActionLimit) : ''
    // 批次上限不预填：切换范围或勾选用例后残留旧值会误导用户，留空由 placeholder + 服务端按用例数计算
    batchActionLimit.value = ''
    batchTokenLimit.value = ''
    batchCostLimit.value = ''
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
    const limits = budgetLimit.value
    if (!limits) return
    submitting.value = true
    submitError.value = ''
    const input: UiExecSubmitInput = {
      planId: options.planId,
      scope: scope.value,
      snapshotRevision: precheck.value.snapshotRevision,
      environmentId: environmentId.value,
      modelId: modelId.value,
      stepActionLimit: limitNumber(stepActionLimit.value, 50),
      batchActionLimit: limitNumber(batchActionLimit.value, limits.action),
      batchTokenLimit: limitNumber(batchTokenLimit.value, limits.token),
      batchCostLimit: limitNumber(batchCostLimit.value, limits.cost),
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
    budgetLimit,
    models,
    environments,
    cases,
    blockType,
    blockReason,
    formDisabled,
    runningTaskId,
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
    batchActionLimit,
    batchTokenLimit,
    batchCostLimit,
    open,
    close,
    retry,
    submit,
  }
}
