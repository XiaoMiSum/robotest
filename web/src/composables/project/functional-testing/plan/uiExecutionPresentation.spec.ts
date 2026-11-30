import { describe, expect, it } from 'vitest'
import {
  reasonCodeText,
  uiExecBlockText,
  UI_EXEC_ACTION_FIELDS,
  verdictLabel,
} from './uiExecutionPresentation'

describe('UI 执行展示口径', () => {
  it('原因码按映射表展示，未知码保留原文并提示升级', () => {
    expect(reasonCodeText('covered')).toBe('元素被遮挡，无法点击')
    expect(reasonCodeText('budget_seq_mismatch')).toBe('执行序号异常（请联系管理员）')
    expect(reasonCodeText('future_code')).toContain('future_code')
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
    expect(UI_EXEC_ACTION_FIELDS.select_vision_model).toBe('model')
    expect(UI_EXEC_ACTION_FIELDS.select_cases).toBe('cases')
  })

  it('四值判定本地化', () => {
    expect(verdictLabel('pass')).toBe('通过')
    expect(verdictLabel('skipped')).toBe('跳过')
    expect(verdictLabel(null)).toBe('待执行')
  })
})
