import { describe, expect, it } from 'vitest'
import pageSource from './StorageConfigPage.vue?raw'
import routerSource from '../../router/index.ts?raw'

describe('存储配置页（文件管理详设 3.1）', () => {
  it('加载 / 保存 / 连接测试分别走对应服务，并复用统一消息提示', () => {
    expect(pageSource).toContain('fetchStorageConfig')
    expect(pageSource).toContain('updateStorageConfig')
    expect(pageSource).toContain('testStorageConfig')
    expect(pageSource).toContain('ElMessage.error')
    expect(pageSource).toContain('ElMessage.success')
  })

  it('Secret Key 密文不回显：占位提示已配置，空值不随载荷提交', () => {
    expect(pageSource).toContain("config.value?.secretConfigured ? '已配置，留空则保持不变'")
    expect(pageSource).toContain('if (form.secretKey.trim())')
    expect(pageSource).toContain('form.secretKey = \'\'')
  })

  it('首次配置须填写 Secret Key，必填项缺失时内联提示', () => {
    expect(pageSource).toContain('首次配置须填写 Secret Key')
    expect(pageSource).toContain('服务端访问地址不能为空')
    expect(pageSource).toContain('Access Key 不能为空')
    expect(pageSource).toContain('Bucket 不能为空')
  })

  it('连接测试成功 / 失败以不同视觉反馈展示', () => {
    expect(pageSource).toContain("testResult.ok ? 'storage-test-result--ok' : 'storage-test-result--fail'")
    expect(pageSource).toContain('连接正常')
  })

  it('路由以 file:view 注册系统维护「存储配置」菜单', () => {
    expect(routerSource).toContain("path: 'storage'")
    expect(routerSource).toContain("name: 'AdminStorage'")
    expect(routerSource).toContain("icon: 'Coin'")
    expect(routerSource).toContain("section: '系统维护'")
    expect(routerSource).toContain("permission: 'file:view'")
  })
})
