// @vitest-environment jsdom
import { describe, expect, it } from 'vitest'
import { mount, type VueWrapper } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import EnvironmentOverview from './EnvironmentOverview.vue'
import type { FtEnvironmentListItem, FtPresetActionDTO } from '@/types'

function item(overrides: Partial<FtEnvironmentListItem> = {}): FtEnvironmentListItem {
  return {
    id: 'env-1',
    name: 'staging',
    isDefault: false,
    description: '预发环境',
    entryCount: 1,
    accountCount: 2,
    presetMode: 'inherit',
    updatedAt: '2026-12-11T10:20:00Z',
    ...overrides,
  }
}

const steps: FtPresetActionDTO[] = [
  { action: 'navigate', params: { entryName: 'Web端' } },
  { action: 'fill', params: { hint: 'placeholder=用户名', mode: 'text', text: 'admin' } },
]

function mountOverview(props: Record<string, unknown> = {}) {
  return mount(EnvironmentOverview, {
    props: {
      list: [item()],
      loading: false,
      error: '',
      presetSteps: steps,
      presetLoading: false,
      presetError: '',
      presetUpdatedAt: '2026-12-11T10:20:00Z',
      inheritCount: 1,
      ...props,
    },
    global: { plugins: [ElementPlus] },
  })
}

function buttonByText(wrapper: VueWrapper, text: string) {
  const target = wrapper.findAll('button').find((button) => button.text().trim() === text)
  if (!target) throw new Error(`未找到按钮：${text}`)
  return target
}

describe('EnvironmentOverview', () => {
  it('渲染项目默认流程横幅与环境卡片关键信息', () => {
    const wrapper = mountOverview({
      list: [
        item({ id: 'env-1', name: 'staging', isDefault: true }),
        item({ id: 'env-2', name: 'prod', presetMode: 'disabled', entryCount: 0 }),
      ],
    })
    const text = wrapper.text()
    expect(text).toContain('项目默认初始化流程')
    expect(text).toContain('2 步')
    expect(text).toContain('1 个环境正在使用')
    expect(text).toContain('staging')
    expect(text).toContain('默认')
    expect(text).toContain('项目默认流程')
    expect(text).toContain('不使用初始化流程')
    expect(text).toContain('未配置入口 URL，AI 执行无法从这个环境开始。')
    expect(text).toContain('共 2 个环境')
  })

  it('服务端默认流程加载失败时展示横幅错误与重试，不影响环境列表', async () => {
    const wrapper = mountOverview({ presetError: '加载失败' })
    expect(wrapper.text()).toContain('项目默认流程加载失败，环境配置仍可继续编辑。')
    await buttonByText(wrapper, '重试').trigger('click')
    expect(wrapper.emitted('retry-preset')).toHaveLength(1)
    expect(wrapper.find('.env-card').exists()).toBe(true)
  })

  it('项目默认流程为空时给出自主完成提示', () => {
    const wrapper = mountOverview({ presetSteps: [] })
    expect(wrapper.text()).toContain('未配置项目默认流程，AI 将自主完成前置。')
    expect(wrapper.text()).toContain('0 步')
  })

  it('搜索按名称与描述过滤，并支持清空恢复', async () => {
    const wrapper = mountOverview({
      list: [
        item({ id: 'env-1', name: 'staging', description: '预发环境' }),
        item({ id: 'env-2', name: 'prod', description: '生产观察' }),
      ],
    })
    const search = wrapper.find('input')
    await search.setValue('prod')
    expect(wrapper.text()).toContain('共 1 个环境（匹配“prod”）')
    expect(wrapper.text()).toContain('prod')
    expect(wrapper.text()).not.toContain('staging')

    await search.setValue('不存在')
    expect(wrapper.text()).toContain('没有匹配的环境')
    await buttonByText(wrapper, '清空搜索').trigger('click')
    expect(wrapper.text()).toContain('共 2 个环境')
  })

  it('列表为空展示首建引导，加载中展示骨架，列表失败展示重试', async () => {
    const empty = mountOverview({ list: [] })
    expect(empty.text()).toContain('还没有测试环境')
    await buttonByText(empty, '新建第一个环境').trigger('click')
    expect(empty.emitted('create')).toHaveLength(1)

    const loading = mountOverview({ loading: true })
    expect(loading.find('.env-card:not(.env-card--skeleton)').exists()).toBe(false)
    expect(loading.text()).toContain('项目默认初始化流程')

    const failed = mountOverview({ error: '网络错误' })
    expect(failed.text()).toContain('环境列表加载失败，请重试。')
    await buttonByText(failed, '重新加载').trigger('click')
    expect(failed.emitted('retry-list')).toHaveLength(1)
  })

  it('卡片与横幅操作按目标环境透传事件', async () => {
    const wrapper = mountOverview({
      list: [item({ id: 'env-1', name: 'staging', entryCount: 1 })],
    })
    await buttonByText(wrapper, '编辑').trigger('click')
    await buttonByText(wrapper, '测试连接').trigger('click')
    await buttonByText(wrapper, '复制').trigger('click')
    await buttonByText(wrapper, '设为默认').trigger('click')
    await buttonByText(wrapper, '删除').trigger('click')
    await buttonByText(wrapper, '编辑默认流程').trigger('click')
    await buttonByText(wrapper, '＋ 新建环境').trigger('click')

    expect(wrapper.emitted('edit')).toEqual([['env-1']])
    expect(wrapper.emitted('test')).toEqual([['env-1']])
    expect(wrapper.emitted('copy')).toEqual([['env-1']])
    expect(wrapper.emitted('set-default')).toEqual([['env-1']])
    expect(wrapper.emitted('delete')).toEqual([['env-1']])
    expect(wrapper.emitted('edit-preset')).toHaveLength(1)
    expect(wrapper.emitted('create')).toHaveLength(1)
  })

  it('默认环境不渲染设为默认，无入口时禁用测试连接', () => {
    const wrapper = mountOverview({
      list: [item({ id: 'env-1', isDefault: true, entryCount: 0 })],
    })
    expect(wrapper.findAll('button').some((button) => button.text().trim() === '设为默认')).toBe(false)
    const disabled = wrapper
      .findAll('button')
      .find((button) => button.text().trim() === '测试连接')
    expect(disabled?.attributes('disabled')).toBeDefined()
  })
})
