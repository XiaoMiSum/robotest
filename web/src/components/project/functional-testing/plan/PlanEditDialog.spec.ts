import { describe, expect, it } from 'vitest'
import dialogSource from './PlanEditDialog.vue?raw'

describe('PlanEditDialog environment binding', () => {
  it('环境绑定按环境 Id 回填与提交，空选择不误清关联', () => {
    expect(dialogSource).toContain('form.environmentId = initialEnvironmentId(props.detail.environment)')
    expect(dialogSource).toContain('environmentId: environmentIdForPayload(form.environmentId)')
    expect(dialogSource).toContain('v-model="form.environmentId"')
    expect(dialogSource).not.toContain('environment: form.environment')
  })

  it('历史文本与已删除绑定只提示不自动绑定，无环境时下拉禁用', () => {
    expect(dialogSource).toContain('environmentHint(props.detail?.environment ?? null')
    expect(dialogSource).toContain('class="plan-edit__env-hint"')
    expect(dialogSource).toContain(':disabled="environmentOptions.length === 0"')
  })
})
