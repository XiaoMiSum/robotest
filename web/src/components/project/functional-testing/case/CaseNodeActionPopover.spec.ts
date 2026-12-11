// @vitest-environment jsdom
import { beforeEach, describe, expect, it } from 'vitest'
import { nextTick } from 'vue'
import { mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import CaseNodeActionPopover from './CaseNodeActionPopover.vue'
import popoverSource from './CaseNodeActionPopover.vue?raw'

const baseProps = {
  visible: true,
  x: 120,
  y: 240,
  nodeHeight: 40,
  aiEntryVisible: true,
  aiGateReason: '',
  canLaunchAi: true,
  selectedPriority: '',
}

type PopoverProps = Partial<typeof baseProps & { to?: string | HTMLElement }>

async function mountPopover(props: PopoverProps = {}) {
  const wrapper = mount(CaseNodeActionPopover, {
    props: { ...baseProps, ...props },
    global: { plugins: [ElementPlus] },
  })
  await nextTick()
  return wrapper
}

function toolbar(): HTMLElement | null {
  return document.body.querySelector('.case-node-popover')
}

function items(): HTMLButtonElement[] {
  return Array.from(document.body.querySelectorAll<HTMLButtonElement>('.case-node-popover button'))
}

function priorityButtons(): HTMLButtonElement[] {
  return Array.from(document.body.querySelectorAll<HTMLButtonElement>('.case-node-popover__priority'))
}

describe('CaseNodeActionPopover', () => {
  beforeEach(() => {
    document.body.innerHTML = ''
  })

  it('默认浮于节点上方居中对齐', async () => {
    await mountPopover()
    const el = toolbar() as HTMLElement
    expect(el).not.toBeNull()
    // jsdom 中浮条尺寸为 0，x 即节点中心；top = 节点上沿 - 间距
    expect(el.style.left).toBe('120px')
    expect(el.style.top).toBe('232px')
    expect(el.style.visibility).toBe('visible')
  })

  it('上方空间不足时翻转到节点下方', async () => {
    await mountPopover({ y: 4 })
    expect((toolbar() as HTMLElement).style.top).toBe('52px')
  })

  it('浮条水平位置按视口钳制，避免溢出屏幕', async () => {
    await mountPopover({ x: 2000 })
    expect((toolbar() as HTMLElement).style.left).toBe('1016px')
  })

  it('渲染 AI 优化、关联需求与 P0-P3 平铺按钮', async () => {
    await mountPopover()
    const all = items()
    expect(all).toHaveLength(6)
    expect(all[0].getAttribute('aria-label')).toBe('AI 优化')
    expect(all[0].querySelector('img')).not.toBeNull()
    expect(all[1].getAttribute('aria-label')).toBe('关联需求')
    expect(all[1].textContent?.trim()).toBe('')
    expect(all[1].querySelector('svg')).not.toBeNull()
    expect(priorityButtons().map((btn) => btn.textContent?.trim())).toEqual(['P0', 'P1', 'P2', 'P3'])
  })

  it('AI 未启用时仅展示关联需求与优先级', async () => {
    await mountPopover({ aiEntryVisible: false })
    expect(items()).toHaveLength(5)
    expect(priorityButtons()).toHaveLength(4)
  })

  it('按门槛置灰 AI 入口，其余入口始终可用', async () => {
    await mountPopover({ canLaunchAi: false })
    expect(items().map((item) => item.disabled)).toEqual([true, false, false, false, false, false])
  })

  it('点击入口透传事件，禁用入口不触发', async () => {
    const wrapper = await mountPopover()
    items()[0].click()
    items()[1].click()
    priorityButtons()[2].click()
    expect(wrapper.emitted('ai-optimize')).toHaveLength(1)
    expect(wrapper.emitted('link-requirement')).toHaveLength(1)
    expect(wrapper.emitted('mark-priority')).toEqual([['P2']])

    document.body.innerHTML = ''
    const disabled = await mountPopover({ canLaunchAi: false })
    items()[0].click()
    expect(disabled.emitted('ai-optimize')).toBeUndefined()
  })

  it('优先级按钮按节点当前等级展示选中态', async () => {
    await mountPopover({ selectedPriority: 'P1' })
    expect(priorityButtons().map((btn) => btn.classList.contains('is-selected'))).toEqual([false, true, false, false])
    expect(priorityButtons().map((btn) => btn.getAttribute('aria-pressed'))).toEqual(['false', 'true', 'false', 'false'])
  })

  it('隐藏时不渲染工具栏', async () => {
    await mountPopover({ visible: false })
    expect(toolbar()).toBeNull()
  })
})

describe('CaseNodeActionPopover · 白底浮条视觉', () => {
  it('浮条为白底圆角卡片并带边框与阴影', () => {
    expect(popoverSource).toContain('background: var(--color-neutral-0);')
    expect(popoverSource).toContain('border: 1px solid var(--color-neutral-200);')
    expect(popoverSource).toContain('border-radius: var(--radius-lg);')
    expect(popoverSource).toContain('box-shadow: var(--shadow-lg);')
    expect(popoverSource).toContain('display: flex;')
    expect(popoverSource).toContain('flex-direction: row;')
  })

  it('AI 与关联需求为仅图标文字按钮', () => {
    expect(popoverSource).toContain('title="AI 优化"')
    expect(popoverSource).toContain('title="关联需求"')
    expect(popoverSource).toContain('--el-button-text-color: var(--color-primary-500);')
    expect(popoverSource).toContain('animation: case-node-ai-pulse')
    expect(popoverSource).not.toContain('<span>关联需求</span>')
  })

  it('悬浮提示均展示在下方', () => {
    expect(popoverSource.match(/placement="bottom"/g) ?? []).toHaveLength(2)
    expect(popoverSource).not.toContain('placement="right"')
  })

  it('默认挂载到 body，可经 to 改写为全屏容器', async () => {
    expect(popoverSource).toContain('<teleport :to="to">')
    expect(popoverSource).toContain("to: 'body',")

    const host = document.createElement('div')
    document.body.appendChild(host)
    await mountPopover({ to: host })
    expect(host.querySelector('.case-node-popover')).not.toBeNull()
  })
})
