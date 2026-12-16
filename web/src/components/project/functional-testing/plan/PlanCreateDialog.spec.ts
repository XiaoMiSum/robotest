import { describe, expect, it } from 'vitest'
import dialogSourceRaw from './PlanCreateDialog.vue?raw'

// Windows 工作区按 autocrlf 检出为 CRLF，多行断言前统一归一化（CI 为 LF）
const dialogSource = dialogSourceRaw.replace(/\r\n/g, '\n')

describe('PlanCreateDialog time fields', () => {
  it('起止时间以无时区墙钟值提交', () => {
    // 00-spec 01-api.md §4.3：缺 value-format 会让 Date 被 JSON 序列化为 Z 串，
    // 服务端按服务器时区二次换算导致起止日期整体前移
    expect(dialogSource.match(/value-format="YYYY-MM-DDTHH:mm:ss"/g)).toHaveLength(2)
    expect(dialogSource).toContain('startTime: form.startTime || null')
    expect(dialogSource).toContain('endTime: form.endTime || null')
  })

  it('执行环境下拉提交 environmentId，空选择不写入该字段', () => {
    expect(dialogSource).toContain('environmentId: environmentIdForPayload(form.environmentId)')
    expect(dialogSource).toContain('v-model="form.environmentId"')
    expect(dialogSource).toContain(':disabled="environmentOptions.length === 0"')
    expect(dialogSource).toContain('class="plan-form__env-hint"')
    expect(dialogSource).not.toContain('environment: form.environment')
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
    expect(dialogSource).not.toContain('v-if="envHint && environmentOptions.length === 0"')
  })
})
