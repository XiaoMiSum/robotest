import { describe, expect, it } from 'vitest'
import pageSource from './FtEnvironmentPage.vue?raw'

describe('FtEnvironmentPage wiring', () => {
  it('置顶项目预置动作与左右分栏环境编辑同页，项目步骤用于条目引用保护', () => {
    expect(pageSource).toContain('<ProjectPresetBar')
    expect(pageSource).toContain('<EnvironmentListPanel')
    expect(pageSource).toContain('<EnvironmentFormPanel')
    expect(pageSource).toContain(':project-steps="presetSteps"')
    expect(pageSource).toContain('v-model:steps="envSteps"')
  })

  it('项目级编辑器首展开加载引用选项，保存按完整度拦截', () => {
    expect(pageSource).toContain('if (!listError.value) await loadReference()')
    expect(pageSource).toContain('savePresetSteps(referenceOptions.value, presetReferenceComplete.value)')
    expect(pageSource).toContain('invalidateReference = () => reference.invalidate()')
  })

  it('列表加载失败不伪装空态，重试成功后才选中首个环境', () => {
    expect(pageSource).toContain(':error="listError"')
    expect(pageSource).toContain('!listError.value && environments.value.length')
    expect(pageSource).toContain('@retry="retryList"')
    expect(pageSource).toContain(':loading="detailLoading || listLoading"')
  })

  it('向侧栏暴露离开确认，合并环境与项目预置动作脏数据', () => {
    expect(pageSource).toContain('defineExpose({ confirmLeave })')
    expect(pageSource).toContain('confirmEnvironmentLeave()')
    expect(pageSource).toContain('confirmPresetLeave()')
  })

  it('测试连接按当前环境触发并回传 loading 与结果', () => {
    expect(pageSource).toContain(':testing="environmentTesting"')
    expect(pageSource).toContain('@test="testEnvironmentConnection"')
  })
})
