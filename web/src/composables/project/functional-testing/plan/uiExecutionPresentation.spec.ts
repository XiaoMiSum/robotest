import { describe, expect, it } from 'vitest'
import {
  abortReasonLabel,
  reasonCodeText,
  reasonCodeTooltip,
  uiExecBlockText,
  UI_EXEC_ACTION_FIELDS,
  uiVerdictCounts,
  verdictLabel,
} from './uiExecutionPresentation'

describe('UI 执行展示口径', () => {
  it('原因码按映射表展示，未知码保留原文并提示升级', () => {
    expect(reasonCodeText('covered')).toBe('元素被遮挡，无法点击')
    expect(reasonCodeText('budget_seq_mismatch')).toBe('执行序号异常（请联系管理员）')
    expect(reasonCodeText('future_code')).toBe('future_code')
    expect(reasonCodeTooltip('future_code')).toBe('未知原因码，请升级客户端')
    expect(reasonCodeTooltip('covered')).toBe('')
    expect(reasonCodeText(null)).toBe('')
  })

  it('阻断文案覆盖硬阻断与可修正分支', () => {
    expect(uiExecBlockText('no_runner')).toBe('无可用执行端（共享与本机均未在线）')
    expect(uiExecBlockText('ui_execution_unavailable')).toBe('批次执行暂不可用')
    expect(uiExecBlockText(null)).toBe('')
  })

  it('可修正动作映射到具体控件', () => {
    expect(UI_EXEC_ACTION_FIELDS.start_runner).toBe('runner')
    expect(UI_EXEC_ACTION_FIELDS.bind_environment).toBe('environment')
    expect(UI_EXEC_ACTION_FIELDS.select_cases).toBe('cases')
    expect(UI_EXEC_ACTION_FIELDS.select_vision_model).toBeUndefined()
  })

  it('四值判定本地化', () => {
    expect(verdictLabel('pass')).toBe('通过')
    expect(verdictLabel('skipped')).toBe('跳过')
    expect(verdictLabel(null)).toBe('待执行')
  })

  it('汇总计数缺失按 0，终止原因按口径本地化', () => {
    expect(uiVerdictCounts({ counts: { pass: 2, skipped: 1 } })).toEqual({
      pass: 2, fail: 0, block: 0, skipped: 1, untested: 0,
    })
    expect(uiVerdictCounts(null)).toEqual({ pass: 0, fail: 0, block: 0, skipped: 0, untested: 0 })
    expect(abortReasonLabel('budget_exhausted')).toBe('预算耗尽')
    expect(abortReasonLabel('future')).toBe('future')
    expect(abortReasonLabel(null)).toBe('')
  })
})
