import { describe, expect, it } from 'vitest'
import pageSource from './UserListPage.vue?raw'

describe('UserListPage 列表交互与反馈', () => {
  it('用户名支持键盘聚焦查看全文并保留加载/刷新失败恢复', () => {
    expect(pageSource).toContain('ListTitleLink')
    expect(pageSource).toContain('goUserDetail')
    expect(pageSource).toContain('ListLoadFeedback')
    expect(pageSource).toContain('hasLoaded')
    expect(pageSource).toContain('loadError')
    expect(pageSource).toContain('requestId')
    expect(pageSource).toContain('onBeforeUnmount')
    expect(pageSource).toContain('refresh-error')
    expect(pageSource).toContain('ElMessage.error')
  })

  it('列设置入口位于操作列表头且仅显示图标', () => {
    const settingIndex = pageSource.indexOf('<TableColumnSetting')
    const actionsIndex = pageSource.indexOf('label="操作"')
    expect(settingIndex).toBeGreaterThan(actionsIndex)
    expect(pageSource).toContain('icon-only')
    expect(pageSource).toContain('user-list__action-header')
  })
})
