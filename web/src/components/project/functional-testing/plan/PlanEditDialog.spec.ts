import { describe, expect, it } from 'vitest'
import dialogSourceRaw from './PlanEditDialog.vue?raw'

// Windows 工作区按 autocrlf 检出为 CRLF，多行断言前统一归一化（CI 为 LF）
const dialogSource = dialogSourceRaw.replace(/\r\n/g, '\n')

describe('PlanEditDialog environment binding', () => {
  it('环境绑定按环境 Id 回填与提交，空选择不误清关联', () => {
    expect(dialogSource).toContain('form.environmentId = initialEnvironmentId(props.detail.environment)')
    expect(dialogSource).toContain('environmentId: environmentIdForPayload(form.environmentId)')
    expect(dialogSource).toContain('v-model="form.environmentId"')
    expect(dialogSource).not.toContain('environment: form.environment')
  })

  it('历史文本与已删除绑定只提示不自动绑定，无环境时下拉禁用', () => {
    expect(dialogSource).toContain('environmentHint(\n    props.detail?.environment ?? null,')
    expect(dialogSource).toContain('class="plan-edit__env-hint"')
    expect(dialogSource).toContain(':disabled="environmentOptions.length === 0"')
  })

  it('无环境去创建只在加载成功且确实为空时出现，失败给重试', () => {
    expect(dialogSource).toContain(
      'showEnvironmentCreateEntry(\n    environmentLoaded.value,\n    environmentLoadError.value,\n    environmentOptions.value.length,\n    environmentLoading.value,\n  )',
    )
    expect(dialogSource).toContain('v-if="environmentLoadError"')
    expect(dialogSource).toContain('@click="loadEnvironmentOptions">重试')
    expect(dialogSource).toContain('v-else-if="canGoCreateEnvironment"')
    expect(dialogSource).toContain('@click="goCreateEnvironment">去创建')
    expect(dialogSource).toContain(
      "router.push({ name: 'FunctionalTesting', query: { tab: 'ft-environments' } })",
    )
  })
})
