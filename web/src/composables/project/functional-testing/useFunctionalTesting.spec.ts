import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  useRoute: vi.fn(() => ({ query: {} })),
  useRouter: vi.fn(() => ({ replace: vi.fn() })),
}))

vi.mock('vue-router', () => ({
  useRoute: mocks.useRoute,
  useRouter: mocks.useRouter,
}))

import { useFunctionalTesting } from './useFunctionalTesting'

describe('useFunctionalTesting', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mocks.useRoute.mockReturnValue({ query: {} } as never)
    mocks.useRouter.mockReturnValue({ replace: vi.fn() } as never)
  })

  describe('初始状态', () => {
    it('activeMenu 默认为 cases', () => {
      const { activeMenu } = useFunctionalTesting()
      expect(activeMenu.value).toBe('cases')
    })

    it('activeMenu 根据 route.query.tab 派生', () => {
      mocks.useRoute.mockReturnValue({ query: { tab: 'reviews' } } as never)
      const { activeMenu } = useFunctionalTesting()
      expect(activeMenu.value).toBe('reviews')
    })

    it('route.query.tab 不在可见子项中时回退到 cases', () => {
      mocks.useRoute.mockReturnValue({ query: { tab: 'invalid' } } as never)
      const { activeMenu } = useFunctionalTesting()
      expect(activeMenu.value).toBe('cases')
    })

    it('需求列表常驻侧栏首位，测试环境为第 5 项', () => {
      mocks.useRoute.mockReturnValue({ query: { tab: 'requirements' } } as never)
      const { activeMenu, visibleItems } = useFunctionalTesting()
      expect(visibleItems.value.map((m) => m.key)).toEqual([
        'requirements',
        'cases',
        'reviews',
        'plans',
        'ft-environments',
      ])
      expect(activeMenu.value).toBe('requirements')
    })

    it('?tab=ft-environments 可落在测试环境页', () => {
      mocks.useRoute.mockReturnValue({ query: { tab: 'ft-environments' } } as never)
      const { activeMenu } = useFunctionalTesting()
      expect(activeMenu.value).toBe('ft-environments')
    })

    it('无 ?tab 时缺省落测试用例', () => {
      const { activeMenu } = useFunctionalTesting()
      expect(activeMenu.value).toBe('cases')
    })
  })

  describe('handleMenuSelect', () => {
    it('选择当前菜单时不做任何操作', async () => {
      const replace = vi.fn()
      mocks.useRouter.mockReturnValue({ replace } as never)
      const { handleMenuSelect } = useFunctionalTesting()
      await handleMenuSelect('cases')
      expect(replace).not.toHaveBeenCalled()
    })

    it('切换菜单并更新路由', async () => {
      const replace = vi.fn()
      mocks.useRouter.mockReturnValue({ replace } as never)
      const { handleMenuSelect } = useFunctionalTesting()
      await handleMenuSelect('reviews')
      expect(replace).toHaveBeenCalledWith({ name: 'FunctionalTesting', query: { tab: 'reviews' } })
    })

    it('从 cases 切换时如果 testCaseRef 确认离开失败则取消切换', async () => {
      const replace = vi.fn()
      mocks.useRouter.mockReturnValue({ replace } as never)
      const { activeMenu, testCaseRef, handleMenuSelect } = useFunctionalTesting()
      testCaseRef.value = { confirmLeave: vi.fn(async () => false) } as never
      await handleMenuSelect('reviews')
      expect(replace).not.toHaveBeenCalled()
      expect(activeMenu.value).toBe('cases')
    })

    it('从 cases 切换时确认离开成功则继续切换', async () => {
      const replace = vi.fn()
      mocks.useRouter.mockReturnValue({ replace } as never)
      const { testCaseRef, handleMenuSelect } = useFunctionalTesting()
      testCaseRef.value = { confirmLeave: vi.fn(async () => true) } as never
      await handleMenuSelect('reviews')
      expect(replace).toHaveBeenCalledWith({ name: 'FunctionalTesting', query: { tab: 'reviews' } })
    })

    it('非 cases 页面切换时不需要确认', async () => {
      mocks.useRoute.mockReturnValue({ query: { tab: 'reviews' } } as never)
      const replace = vi.fn()
      mocks.useRouter.mockReturnValue({ replace } as never)
      const { handleMenuSelect } = useFunctionalTesting()
      await handleMenuSelect('plans')
      expect(replace).toHaveBeenCalledWith({ name: 'FunctionalTesting', query: { tab: 'plans' } })
    })

    it('切换到需求列表时写入 requirements tab 并保留既有查询参数', async () => {
      mocks.useRoute.mockReturnValue({ query: { tab: 'cases', foo: 'bar' } } as never)
      const replace = vi.fn()
      mocks.useRouter.mockReturnValue({ replace } as never)
      const { testCaseRef, handleMenuSelect } = useFunctionalTesting()
      testCaseRef.value = { confirmLeave: vi.fn(async () => true) } as never
      await handleMenuSelect('requirements')
      expect(replace).toHaveBeenCalledWith({ name: 'FunctionalTesting', query: { tab: 'requirements', foo: 'bar' } })
    })

    it('从测试环境页切换时未保存修改确认失败则取消切换', async () => {
      mocks.useRoute.mockReturnValue({ query: { tab: 'ft-environments' } } as never)
      const replace = vi.fn()
      mocks.useRouter.mockReturnValue({ replace } as never)
      const { environmentRef, handleMenuSelect } = useFunctionalTesting()
      environmentRef.value = { confirmLeave: vi.fn(async () => false) } as never
      await handleMenuSelect('plans')
      expect(replace).not.toHaveBeenCalled()
    })

    it('从测试环境页切换时确认成功则写入目标 tab', async () => {
      mocks.useRoute.mockReturnValue({ query: { tab: 'ft-environments' } } as never)
      const replace = vi.fn()
      mocks.useRouter.mockReturnValue({ replace } as never)
      const { environmentRef, handleMenuSelect } = useFunctionalTesting()
      environmentRef.value = { confirmLeave: vi.fn(async () => true) } as never
      await handleMenuSelect('plans')
      expect(replace).toHaveBeenCalledWith({ name: 'FunctionalTesting', query: { tab: 'plans' } })
    })
  })
})
