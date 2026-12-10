/**
 * 脑图节点操作（标记/编辑/工具栏命令）
 * 编辑内核由 contenteditable 接收器实现，双击节点由内核监听，
 * 这里只是工具栏/右键菜单的编辑入口
 */
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { copySelected, cutSelected, pasteToSelected, hasClipboard } from '@/minder/clipboard'
import { DEFAULT_NODE_TEXT } from '@/minder/jumping'
import type { Minder, MinderNode } from '@/minder/types'
import type { CaseNodeType } from '@/types'

interface KMEditorLike {
  minder: Minder
  history: { undo(): void; redo(): void; hasUndo(): boolean; hasRedo(): boolean }
  destroy(): void
  editText(): void
}

export function useMindmapNodeOps(
  getMinder: () => Minder | null,
  getSelectedNodeData: () => Record<string, unknown> | null,
  updateSelectedState: () => void,
  kmEditorRef: { value: KMEditorLike | null },
) {
  const selectedPriority = ref('')
  const canUndo = ref(false)
  const canRedo = ref(false)

  function exec(command: string, ...args: unknown[]) {
    getMinder()?.execCommand(command, ...args)
    kmEditorRef.value?.minder.fire('receiverfocus')
  }

  function editSelectedText() {
    kmEditorRef.value?.editText()
  }

  function applyType(data: Record<string, unknown>, type: CaseNodeType): void {
    data.type = type
    if (type === 'case') {
      if (!data.priority) data.priority = 'P2'
    } else {
      delete data.priority
    }
  }

  function getSelectedNode(): MinderNode | null {
    return getMinder()?.getSelectedNode() ?? null
  }

  function markAs(type: string) {
    const data = getSelectedNodeData()
    if (!data) return
    applyType(data, type as CaseNodeType)
    getMinder()?.refresh()
    updateSelectedState()
  }

  function markPriority(p: string) {
    const data = getSelectedNodeData()
    if (!data) return
    data.priority = p
    if (data.type !== 'case') data.type = 'case'
    getMinder()?.refresh()
    updateSelectedState()
  }

  function clearMark() {
    const data = getSelectedNodeData()
    if (!data) return
    data.type = 'normal'
    delete data.priority
    getMinder()?.refresh()
    updateSelectedState()
  }

  function addChild() { exec('AppendChildNode', DEFAULT_NODE_TEXT) }
  function addSibling() { exec('AppendSiblingNode', DEFAULT_NODE_TEXT) }

  type NodeWithParent = MinderNode & { parent?: NodeWithParent | null }

  function hasCaseInLine(node: MinderNode): boolean {
    const root = getMinder()?.getRoot()
    if (!root) return false
    // 仅祖先链（根 -> 该节点，含自身）限制：子节点分支已含用例不影响该节点新增用例
    let current: NodeWithParent | null = node as NodeWithParent
    while (current) {
      if (current.data.type === 'case') return true
      if ((current as unknown as MinderNode) === root) break
      current = current.parent ?? null
    }
    return false
  }

  function canAddChildType(type: CaseNodeType): boolean {
    const node = getSelectedNode()
    if (!node) return false
    const sourceType = (node.data.type as CaseNodeType | undefined) ?? 'normal'
    if (sourceType === 'precondition' || sourceType === 'expected') return false
    if (sourceType === 'step') return type === 'expected'
    if (sourceType === 'case') return type === 'normal' || type === 'precondition' || type === 'step'
    // normal
    if (type === 'normal') return true
    if (type === 'case') return !hasCaseInLine(node)
    return false
  }

  function addChildWithType(type: CaseNodeType): boolean {
    const node = getSelectedNode()
    if (!node) return false
    if (!canAddChildType(type)) return false
    exec('AppendChildNode', DEFAULT_NODE_TEXT)
    const created = getMinder()?.getSelectedNode()
    if (!created) return false
    applyType(created.data, type)
    getMinder()?.refresh()
    updateSelectedState()
    return true
  }

  function addSiblingWithType(type: CaseNodeType): boolean {
    const node = getSelectedNode()
    const minder = getMinder()
    if (!node || !minder) return false
    if (node === minder.getRoot()) return false
    exec('AppendSiblingNode', DEFAULT_NODE_TEXT)
    const created = minder.getSelectedNode()
    if (!created) return false
    applyType(created.data, type)
    minder.refresh()
    updateSelectedState()
    return true
  }

  function deleteNode() { exec('RemoveNode') }

  function copyNode() {
    const editor = kmEditorRef.value
    if (editor) copySelected(editor.minder)
  }

  function cutNode() {
    const editor = kmEditorRef.value
    if (!editor) return
    if (cutSelected(editor.minder) === 'root') ElMessage.warning('根节点不能剪切')
  }

  function pasteNode() {
    const editor = kmEditorRef.value
    if (editor) pasteToSelected(editor.minder)
  }

  function undo() { kmEditorRef.value?.history.undo() }
  function redo() { kmEditorRef.value?.history.redo() }

  function onSelectionChange(data: Record<string, unknown> | null) {
    selectedPriority.value = data ? (data.priority as string) || '' : ''
  }

  return {
    selectedPriority,
    canUndo,
    canRedo,
    exec,
    editSelectedText,
    markAs,
    markPriority,
    clearMark,
    addChild,
    addSibling,
    addChildWithType,
    addSiblingWithType,
    canAddChildType,
    deleteNode,
    copyNode,
    cutNode,
    pasteNode,
    undo,
    redo,
    hasClipboard,
    onSelectionChange,
  }
}
