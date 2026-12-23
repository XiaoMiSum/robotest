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
    totalAssociated: 3,
    cases: [
      { id: 'c1', title: '用例一', priority: 'P0', documentId: 'd1', lastResult: 'untested' },
      { id: 'c2', title: '用例二', priority: 'P1', documentId: 'd1', lastResult: 'block' },
      { id: 'c3', title: '用例三', priority: 'P2', documentId: 'd2', lastResult: 'pass' },
    ],
    params: {
      stepActionLimit: 50,
      stepActionLimitMax: 200,
    },
    runner: { available: true, busy: false, orchestrator: 'docker', running: 0, maxConcurrent: 4 },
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
    expect(launch.runnerHint.value).toBe('提交后由服务端按需启动一次性执行器')
    expect(launch.runnerBlocked.value).toBe(false)
    expect(launch.environmentHint.value).toBe('')
    expect(launch.canSubmit.value).toBe(true)
  })

  it('硬阻断不可提交且禁用表单', async () => {
    mocks.fetchAiExecPrecheck.mockResolvedValue(makePrecheck({
      runnable: false,
      blockReason: 'plan_not_allowed',
      blockType: 'hard',
    }))
    const launch = create()

    await launch.open()

    expect(launch.canSubmit.value).toBe(false)
    expect(launch.formDisabled.value).toBe(true)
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

  // 编排器不可用 / 并发已满时提示行转红给出原因，环境为空时就地提示（交互 07 §2.3）
  it('执行端阻断给出红字原因，环境为空时就地提示', async () => {
    mocks.fetchAiExecPrecheck.mockResolvedValueOnce(makePrecheck({
      runnable: false,
      blockReason: 'no_runner',
      blockType: 'correctable',
      correctableActions: ['start_runner'],
      runner: { available: false, busy: false, orchestrator: '', running: 0, maxConcurrent: 4 },
      // 服务端装载顺序修正前的兼容场景：列表为空也要提示，而不是静默空下拉
      environments: [],
      boundEnvironmentId: null,
      boundEnvironmentName: null,
    }))
    const noRunner = create()
    await noRunner.open()
    expect(noRunner.runnerHint.value).toBe('执行端编排服务不可用，请稍后重试或联系管理员')
    expect(noRunner.runnerBlocked.value).toBe(true)
    expect(noRunner.environmentHint.value).toBe('请先创建执行环境并配置入口 URL')

    mocks.fetchAiExecPrecheck.mockResolvedValueOnce(makePrecheck({
      runnable: false,
      blockReason: 'runner_busy',
      blockType: 'correctable',
      correctableActions: ['wait_runner'],
      runner: { available: false, busy: true, orchestrator: 'docker', running: 4, maxConcurrent: 4 },
    }))
    const busy = create()
    await busy.open()
    expect(busy.runnerHint.value).toBe('执行端并发已满，请稍后重试')
    expect(busy.runnerBlocked.value).toBe(true)
    expect(busy.environmentHint.value).toBe('')
  })

  // 服务端已在可修正阻断下回填列表：模型 / 环境 / 用例仍可回显，只有提交被拦
  it('no_runner 下仍回显模型、环境与用例，仅不可提交', async () => {
    mocks.fetchAiExecPrecheck.mockResolvedValue(makePrecheck({
      runnable: false,
      blockReason: 'no_runner',
      blockType: 'correctable',
      correctableActions: ['start_runner'],
      runner: { available: false, busy: false, orchestrator: '', running: 0, maxConcurrent: 4 },
    }))
    const launch = create()

    await launch.open()

    expect(launch.models.value).toHaveLength(2)
    expect(launch.environments.value).toHaveLength(2)
    expect(launch.cases.value).toHaveLength(3)
    expect(launch.modelId.value).toBe('m1')
    expect(launch.environmentId.value).toBe('env-1')
    expect(launch.formDisabled.value).toBe(false)
    expect(launch.canSubmit.value).toBe(false)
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

  // 重新发起默认 scope=all，不按结果状态过滤或预勾选（详设 09 §3.8）
  it('重发默认回到全部范围且不预勾选用例', async () => {
    mocks.fetchAiExecPrecheck.mockResolvedValue(makePrecheck())
    const launch = create()

    await launch.open(true)

    expect(launch.scope.value).toBe('all')
    expect(launch.selectedCaseIds.value).toEqual([])
  })

  it('步级上限为普通文本：留空或非数字回落默认值后提交数字', async () => {
    mocks.fetchAiExecPrecheck.mockResolvedValue(makePrecheck())
    mocks.submitAiTask.mockResolvedValue({ taskId: 'task-limits' })
    const launch = create()

    await launch.open()
    expect(launch.stepActionLimit.value).toBe('50')

    launch.stepActionLimit.value = 'abc'
    expect(launch.canSubmit.value).toBe(true)
    await launch.submit()

    const input = mocks.submitAiTask.mock.calls[0][1] as Record<string, unknown>
    expect(input.stepActionLimit).toBe(50)
    expect('batchActionLimit' in input).toBe(false)
  })

  it('上限越界时不可提交', async () => {
    mocks.fetchAiExecPrecheck.mockResolvedValue(makePrecheck())
    const launch = create()

    await launch.open()
    launch.stepActionLimit.value = '201'

    expect(launch.canSubmit.value).toBe(false)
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

    await launch.open()
    launch.scope.value = 'selected'
    launch.selectedCaseIds.value = ['c1', 'c2']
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

    await launch.open()
    launch.scope.value = 'selected'
    launch.selectedCaseIds.value = ['c1', 'c2']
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
