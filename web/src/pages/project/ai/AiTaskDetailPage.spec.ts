import { describe, expect, it } from 'vitest'
import pageSource from './AiTaskDetailPage.vue?raw'
import composableSource from '../../../composables/project/ai/useAiTaskDetail.ts?raw'
import batchSource from '../../../components/project/functional-testing/plan/AiExecutionBatchBar.vue?raw'

describe('AI 任务详情 UI 执行追加区', () => {
  it('汇总与动作轨迹仅在 ui_execution 任务渲染', () => {
    expect(pageSource).toContain('<UiExecutionSummary')
    expect(pageSource).toContain('<UiActionLogList')
    expect(pageSource).toContain('v-if="isUiExecution"')
    expect(pageSource).toContain('执行轨迹（按用例 → 阶段）')
  })

  it('动作轨迹接线 action-logs composable，不直接依赖 services', () => {
    expect(pageSource).toContain('useUiActionLogs')
    expect(pageSource).toContain(':resolve-screenshot="resolveUiScreenshot"')
    expect(pageSource).toContain('@retry="loadUiLogs"')
    expect(pageSource).toContain('@redecide="redecide"')
    expect(pageSource).not.toContain('@load-more="loadMoreUiLogs"')
    expect(pageSource).not.toContain("from '@/services/ai'")
  })

  it('改判仅跳计划详情既有入口，不内嵌表单', () => {
    expect(composableSource).toContain("route.query.planId")
    expect(composableSource).toContain('/workspace/projects/plans/${sourcePlanId}')
    expect(pageSource).toContain(':can-redecide="!!sourcePlanId"')
    expect(pageSource).not.toContain('<el-form')
    expect(batchSource).toContain('query: { planId: props.planId }')
  })
})
