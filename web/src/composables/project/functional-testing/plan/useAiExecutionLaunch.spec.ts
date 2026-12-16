// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { UiExecPrecheck } from '@/types'

const mocks = vi.hoisted(() => ({
  fetchAiExecPrecheck: vi.fn(),
  submitAiTask: vi.fn(),
  ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
}))

vi.mock('@/services/project/functional-testing/plan', () => ({
  fetchAiExecPrecheck: mocks.fetchAiExecPrecheck,
}))

vi.mock('@/services/ai', () => ({
  submitAiTask: mocks.submitAiTask,
}))

vi.mock('element-plus', () => ({
  ElMessage: mocks.ElMessage,
}))

import { useAiExecutionLaunch } from './useAiExecutionLaunch'

function makePrecheck(overrides: Partial<UiExecPrecheck> = {}): UiExecPrecheck {
  return {
    runnable: true,
    blockReason: null,
    blockType: null,
    correctableActions: [],
    snapshotRevision: 'r1',
    scopes: ['all', 'selected'],
    models: [
      { id: 'm1', name: '默认模型', isDefault: true, imageInput: true },
      { id: 'm2', name: '文本模型', isDefault: false, imageInput: false },
    ],
    environments: [
      { id: 'env-1', name: 'staging', isDefault: false },
      { id: 'env-2', name: '默认环境', isDefault: true },
    ],
    boundEnvironmentId: 'env-1',
    boundEnvironmentName: 'staging',
    legacyEnvironmentText: null,
    totalAssociated: 3,
    candidateCount: 2,
    cases: [
      { id: 'c1', title: '用例一', priority: 'P0', documentId: 'd1', lastResult: 'untested', actionOutcomeUnknown: false },
      { id: 'c2', title: '用例二', priority: 'P1', documentId: 'd1', lastResult: 'block', actionOutcomeUnknown: false },
      { id: 'c3', title: '用例三', priority: 'P2', documentId: 'd2', lastResult: 'pass', actionOutcomeUnknown: true },
    ],
    params: {
      stepActionLimit: 50,
      stepActionLimitMax: 200,
      batchActionLimit: 500,
      batchActionLimitMax: 500,
      batchTokenLimit: 3_000_000,
      batchCostLimit: 50,
    },
    runner: { available: true, busy: false, preferred: 'cli', count: 1, capacity: 1, busyCount: 0 },
    progress: { runningTaskId: null },
    ...overrides,
  }
}

function codedError(code: number, message = '服务端拒绝'): Error {
  return Object.assign(new Error(message), { code })
}

function create(overrides: Partial<Parameters<typeof useAiExecutionLaunch>[0]> = {}) {
  return useAiExecutionLaunch({ planId: 'plan-1', ...overrides })
}

beforeEach(() => {
  vi.clearAllMocks()
})

describe('useAiExecutionLaunch', () => {
  it('打开时以 precheck 初始化并允许 runnable 提交', async () => {
    mocks.fetchAiExecPrecheck.mockResolvedValue(makePrecheck())
    const launch = create()

    await launch.open()

    expect(launch.visible.value).toBe(true)
    expect(launch.modelId.value).toBe('m1')
    expect(launch.environmentId.value).toBe('env-1')
    expect(launch.scope.value).toBe('all')
    expect(launch.stepActionLimit.value).toBe('50')
    expect(launch.runnerHint.value).toBe('将由共享执行端执行')
    expect(launch.canSubmit.value).toBe(true)
  })

  it('硬阻断不可提交且文案来自 blockReason', async () => {
    mocks.fetchAiExecPrecheck.mockResolvedValue(makePrecheck({
      runnable: false,
      blockReason: 'ui_execution_unavailable',
      blockType: 'hard',
    }))
    const launch = create()

    await launch.open()

    expect(launch.canSubmit.value).toBe(false)
    expect(launch.blockText.value).toBe('批次执行暂不可用')
  })

  it('可修正阻断按 correctableActions 定位控件', async () => {
    mocks.fetchAiExecPrecheck.mockResolvedValue(makePrecheck({
      runnable: false,
      blockReason: 'no_runner',
      blockType: 'correctable',
      correctableActions: ['start_runner'],
    }))
    const launch = create()

    await launch.open()

    expect(launch.correctableFields.value.has('runner')).toBe(true)
    expect(launch.correctableFields.value.has('cases')).toBe(false)
  })

  it('纯文本模型可选中并正常提交', async () => {
    mocks.fetchAiExecPrecheck.mockResolvedValue(makePrecheck({
      models: [{ id: 'm2', name: '文本模型', isDefault: true, imageInput: false }],
    }))
    mocks.submitAiTask.mockResolvedValue({ taskId: 'task-text' })
    const launch = create()

    await launch.open()

    expect(launch.modelId.value).toBe('m2')
    expect(launch.canSubmit.value).toBe(true)
    await launch.submit()
    expect(mocks.submitAiTask).toHaveBeenCalledTimes(1)
  })

  it('模型不可用仍按模型错误重拉预检', async () => {
    mocks.fetchAiExecPrecheck
      .mockResolvedValueOnce(makePrecheck())
      .mockResolvedValueOnce(makePrecheck({ snapshotRevision: 'r2' }))
    mocks.submitAiTask.mockRejectedValueOnce(codedError(1000011044, '所选模型不可用'))
    const launch = create()

    await launch.open()
    await launch.submit()

    expect(launch.submitError.value).toBe('所选模型不可用')
    expect(mocks.fetchAiExecPrecheck).toHaveBeenCalledTimes(2)
  })

  it('重发默认仅勾选未执行与阻塞且状态已知用例', async () => {
    mocks.fetchAiExecPrecheck.mockResolvedValue(makePrecheck())
    const launch = create()

    await launch.open(true)

    expect(launch.scope.value).toBe('selected')
    expect(launch.selectedCaseIds.value).toEqual(['c1', 'c2'])
  })

  it('零候选不阻断发起，按当前范围直接可提交', async () => {
    mocks.fetchAiExecPrecheck.mockResolvedValue(makePrecheck({ candidateCount: 0 }))
    const launch = create()

    await launch.open()

    expect(launch.blockReason.value).toBeNull()
    expect(launch.blockText.value).toBe('')
    expect(launch.scope.value).toBe('all')
    expect(launch.formDisabled.value).toBe(false)
    expect(launch.canSubmit.value).toBe(true)
  })

  it('硬阻断禁用表单，可修正阻断保留表单供手选', async () => {
    mocks.fetchAiExecPrecheck.mockResolvedValueOnce(makePrecheck({
      runnable: false,
      blockReason: 'plan_not_allowed',
      blockType: 'hard',
    }))
    const hard = create()
    await hard.open()
    expect(hard.formDisabled.value).toBe(true)

    mocks.fetchAiExecPrecheck.mockResolvedValueOnce(makePrecheck({
      runnable: false,
      blockReason: 'runner_busy',
      blockType: 'correctable',
      correctableActions: ['wait_runner'],
    }))
    const soft = create()
    await soft.open()
    expect(soft.formDisabled.value).toBe(false)
    expect(soft.canSubmit.value).toBe(false)
  })

  it('重试重新拉取预检并保留手选用例', async () => {
    mocks.fetchAiExecPrecheck
      .mockResolvedValueOnce(makePrecheck({
        runnable: false,
        blockReason: 'runner_busy',
        blockType: 'correctable',
        correctableActions: ['wait_runner'],
      }))
      .mockResolvedValueOnce(makePrecheck({ snapshotRevision: 'r2' }))
    const launch = create()

    await launch.open(true)
    expect(launch.canSubmit.value).toBe(false)

    await launch.retry()

    expect(launch.canSubmit.value).toBe(true)
    expect(launch.selectedCaseIds.value).toEqual(['c1', 'c2'])
  })

  it('scope=all 不附 caseIds，selected 原样提交勾选项', async () => {
    mocks.fetchAiExecPrecheck.mockResolvedValue(makePrecheck())
    mocks.submitAiTask.mockResolvedValue({ taskId: 'task-1' })
    const onLaunched = vi.fn()
    const launch = create({ onLaunched })

    await launch.open()
    await launch.submit()
    const firstInput = mocks.submitAiTask.mock.calls[0][1] as Record<string, unknown>
    expect('caseIds' in firstInput).toBe(false)
    expect(onLaunched).toHaveBeenCalledWith('task-1')
    expect(launch.visible.value).toBe(false)

    await launch.open(true)
    await launch.submit()
    const input = mocks.submitAiTask.mock.calls[1][1] as { caseIds: string[] }
    expect(input.caseIds).toEqual(['c1', 'c2'])
  })

  it('快照过期保留表单并重拉 precheck', async () => {
    mocks.fetchAiExecPrecheck
      .mockResolvedValueOnce(makePrecheck())
      .mockResolvedValueOnce(makePrecheck({ snapshotRevision: 'r2' }))
    mocks.submitAiTask.mockRejectedValueOnce(codedError(1000011048, '快照不匹配'))
    const launch = create()

    await launch.open()
    launch.modelId.value = 'm2'
    await launch.submit()

    expect(launch.submitError.value).toBe('计划已更新，请重新确认用例范围')
    expect(launch.precheck.value?.snapshotRevision).toBe('r2')
    expect(launch.modelId.value).toBe('m2')
    expect(mocks.fetchAiExecPrecheck).toHaveBeenCalledTimes(2)
  })

  it('预检失败只 Toast，不打开弹窗', async () => {
    mocks.fetchAiExecPrecheck.mockRejectedValueOnce(new Error('网络异常'))
    const launch = create()

    await launch.open()

    expect(launch.visible.value).toBe(false)
    expect(mocks.ElMessage.error).toHaveBeenCalledWith('网络异常')
  })

  it('上限为普通文本：留空或非数字回落默认值后提交数字', async () => {
    mocks.fetchAiExecPrecheck.mockResolvedValue(makePrecheck())
    mocks.submitAiTask.mockResolvedValue({ taskId: 'task-limits' })
    const launch = create()

    await launch.open()
    expect(launch.stepActionLimit.value).toBe('50')

    launch.stepActionLimit.value = ''
    launch.batchTokenLimit.value = 'abc'
    expect(launch.canSubmit.value).toBe(true)
    await launch.submit()

    const input = mocks.submitAiTask.mock.calls[0][1] as Record<string, unknown>
    expect(input.stepActionLimit).toBe(50)
    expect(input.batchTokenLimit).toBe(3_000_000)
  })

  it('上限越界时不可提交', async () => {
    mocks.fetchAiExecPrecheck.mockResolvedValue(makePrecheck())
    const launch = create()

    await launch.open()
    launch.stepActionLimit.value = '201'

    expect(launch.canSubmit.value).toBe(false)
  })

  it('重试保留已填表单并关闭错误提示', async () => {
    mocks.fetchAiExecPrecheck
      .mockResolvedValueOnce(makePrecheck())
      .mockResolvedValueOnce(makePrecheck({ snapshotRevision: 'r2' }))
    const launch = create()

    await launch.open()
    launch.stepActionLimit.value = '20'
    await launch.retry()

    expect(launch.precheck.value?.snapshotRevision).toBe('r2')
    expect(launch.stepActionLimit.value).toBe('20')
    expect(launch.loadError.value).toBe('')
  })
})
