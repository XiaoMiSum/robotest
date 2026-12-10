import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { Minder, MinderNode } from '@/minder/types'

const mocks = vi.hoisted(() => ({
  copySelected: vi.fn<(minder: Minder) => boolean>(),
  cutSelected: vi.fn<(minder: Minder) => 'ok' | 'no-node' | 'root'>(),
  pasteToSelected: vi.fn<(minder: Minder) => boolean>(),
  hasClipboard: { value: false },
  ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn() },
}))


vi.mock('@/minder/clipboard', () => ({
  copySelected: mocks.copySelected,
  cutSelected: mocks.cutSelected,
  pasteToSelected: mocks.pasteToSelected,
  hasClipboard: mocks.hasClipboard,
}))

vi.mock('element-plus', () => ({
  ElMessage: mocks.ElMessage,
}))

import { useMindmapNodeOps } from './useMindmapNodeOps'


describe('useMindmapNodeOps', () => {
  let minder: Minder
  let kmEditor: { minder: Minder; history: { undo: ReturnType<typeof vi.fn>; redo: ReturnType<typeof vi.fn>; hasUndo: ReturnType<typeof vi.fn>; hasRedo: ReturnType<typeof vi.fn> }; destroy: ReturnType<typeof vi.fn>; editText: ReturnType<typeof vi.fn> }
  let selectedData: Record<string, unknown> | null

  beforeEach(() => {
    vi.clearAllMocks()
    minder = {
      getSelectedNode: vi.fn(),
      select: vi.fn(),
      refresh: vi.fn(),
      fire: vi.fn(),
      execCommand: vi.fn(),
      createNode: vi.fn(),
    } as unknown as Minder
    kmEditor = {
      minder,
      history: { undo: vi.fn(), redo: vi.fn(), hasUndo: vi.fn(), hasRedo: vi.fn() },
      destroy: vi.fn(),
      editText: vi.fn(),
    }
    selectedData = null
  })

  afterEach(() => {
    vi.restoreAllMocks()
  })

  function makeSut(overrides?: {
    getMinder?: () => Minder | null
    getSelectedNodeData?: () => Record<string, unknown> | null
    updateSelectedState?: ReturnType<typeof vi.fn>
    kmEditorRef?: { value: typeof kmEditor | null }
  }) {
    const getMinder = overrides?.getMinder ?? (() => minder)
    const getSelectedNodeData = overrides?.getSelectedNodeData ?? (() => selectedData)
    const updateSelectedState = overrides?.updateSelectedState ?? vi.fn()
    const kmEditorRef = overrides?.kmEditorRef ?? { value: kmEditor }
    return useMindmapNodeOps(getMinder, getSelectedNodeData, updateSelectedState, kmEditorRef)
  }

  describe('初始状态', () => {
    it('selectedPriority 默认为空', () => {
      const sut = makeSut()
      expect(sut.selectedPriority.value).toBe('')
    })

    it('canUndo 默认为 false', () => {
      const sut = makeSut()
      expect(sut.canUndo.value).toBe(false)
    })

    it('canRedo 默认为 false', () => {
      const sut = makeSut()
      expect(sut.canRedo.value).toBe(false)
    })

  })

  describe('exec', () => {
    it('调用 minder.execCommand 并触发 receiverfocus', () => {
      const sut = makeSut()
      sut.exec('AppendChildNode', 'text')
      expect(minder.execCommand).toHaveBeenCalledWith('AppendChildNode', 'text')
      expect(minder.fire).toHaveBeenCalledWith('receiverfocus')
    })

    it('minder 为 null 时不报错', () => {
      const sut = makeSut({ getMinder: () => null })
      sut.exec('AppendChildNode')
      expect(minder.execCommand).not.toHaveBeenCalled()
    })
  })

  describe('editSelectedText', () => {
    it('调用 kmEditor.editText', () => {
      const sut = makeSut()
      sut.editSelectedText()
      expect(kmEditor.editText).toHaveBeenCalled()
    })

    it('kmEditor 为 null 时不报错', () => {
      const sut = makeSut({ kmEditorRef: { value: null } })
      sut.editSelectedText()
      expect(kmEditor.editText).not.toHaveBeenCalled()
    })
  })

  describe('markAs', () => {
    it('selectedData 为 null 时静默返回', () => {
      const sut = makeSut({ getSelectedNodeData: () => null })
      sut.markAs('case')
      expect(minder.refresh).not.toHaveBeenCalled()
    })

    it('标记为 case 时设置 type 和默认 priority', () => {
      const data: Record<string, unknown> = { id: 'n1', text: 'Test' }
      const sut = makeSut({ getSelectedNodeData: () => data })
      sut.markAs('case')
      expect(data.type).toBe('case')
      expect(data.priority).toBe('P2')
    })

    it('标记为 case 已有 priority 时保留', () => {
      const data: Record<string, unknown> = { id: 'n1', text: 'Test', priority: 'P0' }
      const sut = makeSut({ getSelectedNodeData: () => data })
      sut.markAs('case')
      expect(data.priority).toBe('P0')
    })

    it('标记为非 case 时删除 priority', () => {
      const data: Record<string, unknown> = { id: 'n1', text: 'Test', priority: 'P1' }
      const sut = makeSut({ getSelectedNodeData: () => data })
      sut.markAs('module')
      expect(data.type).toBe('module')
      expect(data.priority).toBeUndefined()
    })

    it('标记后调用 refresh 和 updateSelectedState', () => {
      const data: Record<string, unknown> = { id: 'n1', text: 'Test' }
      const updateSelectedState = vi.fn()
      const sut = makeSut({ getSelectedNodeData: () => data, updateSelectedState })
      sut.markAs('case')
      expect(minder.refresh).toHaveBeenCalled()
      expect(updateSelectedState).toHaveBeenCalled()
    })

  })

  describe('markPriority', () => {
    it('selectedData 为 null 时静默返回', () => {
      const sut = makeSut({ getSelectedNodeData: () => null })
      sut.markPriority('P0')
      expect(minder.refresh).not.toHaveBeenCalled()
    })

    it('设置 priority 并确保 type 为 case', () => {
      const data: Record<string, unknown> = { id: 'n1', text: 'Test' }
      const sut = makeSut({ getSelectedNodeData: () => data })
      sut.markPriority('P1')
      expect(data.priority).toBe('P1')
      expect(data.type).toBe('case')
    })

    it('type 已是 case 时保留', () => {
      const data: Record<string, unknown> = { id: 'n1', text: 'Test', type: 'case' }
      const sut = makeSut({ getSelectedNodeData: () => data })
      sut.markPriority('P3')
      expect(data.type).toBe('case')
    })

    it('标记后调用 refresh 和 updateSelectedState', () => {
      const data: Record<string, unknown> = { id: 'n1', text: 'Test' }
      const updateSelectedState = vi.fn()
      const sut = makeSut({ getSelectedNodeData: () => data, updateSelectedState })
      sut.markPriority('P2')
      expect(minder.refresh).toHaveBeenCalled()
      expect(updateSelectedState).toHaveBeenCalled()
    })
  })

  describe('clearMark', () => {
    it('selectedData 为 null 时静默返回', () => {
      const sut = makeSut({ getSelectedNodeData: () => null })
      sut.clearMark()
      expect(minder.refresh).not.toHaveBeenCalled()
    })

    it('清除 type 和 priority', () => {
      const data: Record<string, unknown> = { id: 'n1', text: 'Test', type: 'case', priority: 'P1' }
      const sut = makeSut({ getSelectedNodeData: () => data })
      sut.clearMark()
      expect(data.type).toBe('normal')
      expect(data.priority).toBeUndefined()
    })

    it('调用 refresh 和 updateSelectedState', () => {
      const data: Record<string, unknown> = { id: 'n1', text: 'Test' }
      const updateSelectedState = vi.fn()
      const sut = makeSut({ getSelectedNodeData: () => data, updateSelectedState })
      sut.clearMark()
      expect(minder.refresh).toHaveBeenCalled()
      expect(updateSelectedState).toHaveBeenCalled()
    })
  })

  describe('addChild / addSibling / deleteNode', () => {
    it('addChild 调用 AppendChildNode', () => {
      const sut = makeSut()
      sut.addChild()
      expect(minder.execCommand).toHaveBeenCalledWith('AppendChildNode', '分支主题')
    })

    it('addSibling 调用 AppendSiblingNode', () => {
      const sut = makeSut()
      sut.addSibling()
      expect(minder.execCommand).toHaveBeenCalledWith('AppendSiblingNode', '分支主题')
    })

    it('deleteNode 调用 RemoveNode', () => {
      const sut = makeSut()
      sut.deleteNode()
      expect(minder.execCommand).toHaveBeenCalledWith('RemoveNode')
    })
  })

  describe('copyNode', () => {
    it('editor 存在时调用 copySelected', () => {
      mocks.copySelected.mockReturnValue(true)
      const sut = makeSut()
      sut.copyNode()
      expect(mocks.copySelected).toHaveBeenCalledWith(minder)
    })

    it('editor 为 null 时不调用', () => {
      const sut = makeSut({ kmEditorRef: { value: null } })
      sut.copyNode()
      expect(mocks.copySelected).not.toHaveBeenCalled()
    })
  })

  describe('cutNode', () => {
    it('剪切成功时无警告', () => {
      mocks.cutSelected.mockReturnValue('ok')
      const sut = makeSut()
      sut.cutNode()
      expect(mocks.cutSelected).toHaveBeenCalledWith(minder)
      expect(mocks.ElMessage.warning).not.toHaveBeenCalled()
    })

    it('根节点剪切时显示警告', () => {
      mocks.cutSelected.mockReturnValue('root')
      const sut = makeSut()
      sut.cutNode()
      expect(mocks.ElMessage.warning).toHaveBeenCalledWith('根节点不能剪切')
    })

    it('无选中节点时静默返回', () => {
      mocks.cutSelected.mockReturnValue('no-node')
      const sut = makeSut()
      sut.cutNode()
      expect(mocks.ElMessage.warning).not.toHaveBeenCalled()
    })

    it('editor 为 null 时不调用', () => {
      const sut = makeSut({ kmEditorRef: { value: null } })
      sut.cutNode()
      expect(mocks.cutSelected).not.toHaveBeenCalled()
    })
  })

  describe('pasteNode', () => {
    it('editor 存在时调用 pasteToSelected', () => {
      mocks.pasteToSelected.mockReturnValue(true)
      const sut = makeSut()
      sut.pasteNode()
      expect(mocks.pasteToSelected).toHaveBeenCalledWith(minder)
    })

    it('editor 为 null 时不调用', () => {
      const sut = makeSut({ kmEditorRef: { value: null } })
      sut.pasteNode()
      expect(mocks.pasteToSelected).not.toHaveBeenCalled()
    })
  })

  describe('undo / redo', () => {
    it('undo 调用 history.undo', () => {
      const sut = makeSut()
      sut.undo()
      expect(kmEditor.history.undo).toHaveBeenCalled()
    })

    it('redo 调用 history.redo', () => {
      const sut = makeSut()
      sut.redo()
      expect(kmEditor.history.redo).toHaveBeenCalled()
    })
  })

  describe('onSelectionChange', () => {
    it('data 为 null 时重置状态', () => {
      const sut = makeSut()
      sut.onSelectionChange(null)
      expect(sut.selectedPriority.value).toBe('')
    })

    it('priority 不存在时置为空字符串', () => {
      const sut = makeSut()
      sut.onSelectionChange({ text: 'test' })
      expect(sut.selectedPriority.value).toBe('')
    })

  })

  describe('hasClipboard', () => {
    it('导出 hasClipboard 引用', () => {
      const sut = makeSut()
      expect(sut.hasClipboard).toBe(mocks.hasClipboard)
    })
  })

  describe('addChildWithType/addSiblingWithType/canAddChildType', () => {
    type TestNode = MinderNode & { parent: MinderNode | null; getChildren: () => TestNode[] }

    function makeNode(data: Record<string, unknown>, children: TestNode[] = [], parent: MinderNode | null = null): TestNode {
      const node = {
        data,
        parent,
        getChildren: () => children as unknown as MinderNode[],
        traverse: (fn: (n: MinderNode) => void) => {
          const walk = (n: TestNode): void => {
            fn(n)
            children.forEach((child) => walk(child))
          }
          walk(node as unknown as TestNode)
        },
      } as unknown as TestNode
      children.forEach((c) => { (c as unknown as { parent: MinderNode | null }).parent = node as unknown as MinderNode })
      return node
    }

    it('normal 节点可新增 case 子节点并默认 P2', () => {
      const root = makeNode({ id: 'root', type: 'normal' }, [])
      const selected = makeNode({ id: 'n1', type: 'normal' }, [], root)
      ;(root as unknown as { getChildren: () => TestNode[] }).getChildren = () => [selected]
      const created = makeNode({ id: 'n2', type: 'normal' }, [], selected)
      const selectedNodeMock = minder.getSelectedNode as ReturnType<typeof vi.fn>
      selectedNodeMock.mockReset()
      selectedNodeMock
        .mockReturnValueOnce(selected)  // addChildWithType 取当前节点
        .mockReturnValueOnce(selected)  // canAddChildType -> getSelectedNode
        .mockReturnValueOnce(created)   // exec 后 refresh 选中新节点
        .mockReturnValueOnce(created)   // addChildWithType 取创建后的节点
      ;(minder as unknown as { getRoot: () => MinderNode }).getRoot = () => root
      const updateSelectedState = vi.fn()
      const sut = makeSut({ updateSelectedState })
      const ok = sut.addChildWithType('case')
      expect(ok).toBe(true)
      expect(minder.execCommand).toHaveBeenCalledWith('AppendChildNode', '分支主题')
      expect(created.data.type).toBe('case')
      expect(created.data.priority).toBe('P2')
      expect(updateSelectedState).toHaveBeenCalled()
    })

    it('同一条线含 case 时 normal 节点不可新增 case（祖先链含 case）', () => {
      const root = makeNode({ id: 'root', type: 'normal' }, [])
      const caseNode = makeNode({ id: 'c1', type: 'case' }, [], root)
      const selected = makeNode({ id: 'n1', type: 'normal' }, [], caseNode)
      ;(root as unknown as { getChildren: () => TestNode[] }).getChildren = () => [caseNode]
      ;(caseNode as unknown as { getChildren: () => TestNode[] }).getChildren = () => [selected]
      ;(minder.getSelectedNode as ReturnType<typeof vi.fn>).mockReturnValue(selected)
      ;(minder as unknown as { getRoot: () => MinderNode }).getRoot = () => root
      const sut = makeSut()
      expect(sut.canAddChildType('case')).toBe(false)
      expect(sut.addChildWithType('case')).toBe(false)
    })

    it('子节点分支已含 case 时 normal 节点仍可新增 case（仅校验祖先链）', () => {
      const root = makeNode({ id: 'root', type: 'normal' }, [])
      const selected = makeNode({ id: 'n1', type: 'normal' }, [], root)
      const caseNode = makeNode({ id: 'c1', type: 'case' }, [], selected)
      ;(root as unknown as { getChildren: () => TestNode[] }).getChildren = () => [selected]
      ;(selected as unknown as { getChildren: () => TestNode[] }).getChildren = () => [caseNode]
      ;(minder.getSelectedNode as ReturnType<typeof vi.fn>).mockReturnValue(selected)
      ;(minder as unknown as { getRoot: () => MinderNode }).getRoot = () => root
      const sut = makeSut()
      expect(sut.canAddChildType('case')).toBe(true)
    })

    it('case 节点可新增 precondition/step/normal，不能新增 case', () => {
      const root = makeNode({ id: 'root', type: 'normal' }, [])
      const selected = makeNode({ id: 'c1', type: 'case' }, [], root)
      ;(root as unknown as { getChildren: () => TestNode[] }).getChildren = () => [selected]
      ;(minder.getSelectedNode as ReturnType<typeof vi.fn>).mockReturnValue(selected)
      ;(minder as unknown as { getRoot: () => MinderNode }).getRoot = () => root
      const sut = makeSut()
      expect(sut.canAddChildType('precondition')).toBe(true)
      expect(sut.canAddChildType('step')).toBe(true)
      expect(sut.canAddChildType('normal')).toBe(true)
      expect(sut.canAddChildType('case')).toBe(false)
    })

    it('step 节点只能新增 expected 子节点', () => {
      const root = makeNode({ id: 'root', type: 'normal' }, [])
      const selected = makeNode({ id: 's1', type: 'step' }, [], root)
      ;(root as unknown as { getChildren: () => TestNode[] }).getChildren = () => [selected]
      ;(minder.getSelectedNode as ReturnType<typeof vi.fn>).mockReturnValue(selected)
      ;(minder as unknown as { getRoot: () => MinderNode }).getRoot = () => root
      const sut = makeSut()
      expect(sut.canAddChildType('expected')).toBe(true)
      expect(sut.canAddChildType('normal')).toBe(false)
      expect(sut.canAddChildType('case')).toBe(false)
    })

    it('precondition/expected 节点不可新增子节点', () => {
      const root = makeNode({ id: 'root', type: 'normal' }, [])
      const pre = makeNode({ id: 'p1', type: 'precondition' }, [], root)
      ;(root as unknown as { getChildren: () => TestNode[] }).getChildren = () => [pre]
      ;(minder.getSelectedNode as ReturnType<typeof vi.fn>).mockReturnValue(pre)
      ;(minder as unknown as { getRoot: () => MinderNode }).getRoot = () => root
      const sut = makeSut()
      expect(sut.canAddChildType('normal')).toBe(false)
      expect(sut.canAddChildType('expected')).toBe(false)
    })

    it('addSiblingWithType 根节点时不创建', () => {
      const root = makeNode({ id: 'root', type: 'normal' }, [])
      ;(minder.getSelectedNode as ReturnType<typeof vi.fn>).mockReturnValue(root)
      ;(minder as unknown as { getRoot: () => MinderNode }).getRoot = () => root
      const sut = makeSut()
      expect(sut.addSiblingWithType('normal')).toBe(false)
      expect(minder.execCommand).not.toHaveBeenCalled()
    })

    it('addSiblingWithType 创建普通同级节点', () => {
      const root = makeNode({ id: 'root', type: 'normal' }, [])
      const selected = makeNode({ id: 'n1', type: 'case' }, [], root)
      const created = makeNode({ id: 'n2', type: 'normal' }, [], root)
      ;(root as unknown as { getChildren: () => TestNode[] }).getChildren = () => [selected]
      const selectedNodeMock = minder.getSelectedNode as ReturnType<typeof vi.fn>
      selectedNodeMock.mockReset()
      selectedNodeMock
        .mockReturnValueOnce(selected)
        .mockReturnValueOnce(created)
        .mockReturnValueOnce(created)
      ;(minder as unknown as { getRoot: () => MinderNode }).getRoot = () => root
      const sut = makeSut()
      const ok = sut.addSiblingWithType('normal')
      expect(ok).toBe(true)
      expect(minder.execCommand).toHaveBeenCalledWith('AppendSiblingNode', '分支主题')
      expect(created.data.type).toBe('normal')
      expect(created.data.priority).toBeUndefined()
    })
  })
})
