<script setup lang="ts">
import { useMinderInstance } from '@/minder/useMinderInstance'
import MinderContextMenu from '../minder/MinderContextMenu.vue'
import MinderNavigator from '../minder/MinderNavigator.vue'
import { KMEditor } from '@/minder/editor'
import { useMindmapPersistence } from '@/composables/project/functional-testing/mindmap/useMindmapPersistence'
import { useMindmapLayout } from '@/composables/project/functional-testing/mindmap/useMindmapLayout'
import { useMindmapNodeOps } from '@/composables/project/functional-testing/mindmap/useMindmapNodeOps'
import { useMindmapYjs } from '@/composables/project/functional-testing/mindmap/useMindmapYjs'
import { useAuthStore } from '@/stores/auth'
import { useMindmapInit } from '@/composables/project/functional-testing/mindmap/useMindmapInit'
import { useCaseRequirementLink } from '@/composables/project/functional-testing/mindmap/useCaseRequirementLink'
import { useCaseAssistEntry } from '@/composables/project/ai/useCaseAssistEntry'
import { useCaseGenerationEntry } from '@/composables/project/ai/useCaseGenerationEntry'
import { useCaseOptimizeExecution } from '@/composables/project/functional-testing/mindmap/useCaseOptimizeExecution'
import { useCaseGenerationInsert } from '@/composables/project/functional-testing/mindmap/useCaseGenerationInsert'
import { useCaseNodePopover } from '@/composables/project/functional-testing/mindmap/useCaseNodePopover'
import type { ClickedMinderNode } from '@/composables/project/functional-testing/mindmap/useMindmapInit'
import CaseNodeActionPopover from './CaseNodeActionPopover.vue'
import AssistComparePanel from '@/components/project/ai/AssistComparePanel.vue'
import AiCaseGenerationPanel from '@/components/project/functional-testing/case/AiCaseGenerationPanel.vue'
import RequirementPickerDialog from '@/components/common/RequirementPickerDialog.vue'
import { computed, ref, watch, onMounted, onBeforeUnmount, nextTick } from 'vue'
import { CirclePlus } from '@element-plus/icons-vue'
import type { CaseNodeType } from '@/types'
import aiIcon from '@/assets/icon/ai.svg'

const props = defineProps<{ docId: string }>()

const kmEditorRef = { value: null as KMEditor | null }

const {
  containerRef,
  loading,
  minder,
  selectedNodeId,
  selectedType,
  beginInit,
  isStale,
  invalidate,
  getMinder,
  getSelectedNodeData,
  updateSelectedState,
  destroyMinder,
} = useMinderInstance({
  onSelectionChange(data) {
    nodeOps.onSelectionChange(data)
  },
})

const getMinderTyped = () => getMinder() as unknown as import('@/minder/types').Minder | null

const persistence = useMindmapPersistence(getMinderTyped)

// 布局模板无界面切换入口，仍用于初始化时应用持久化模板并随内容变更回写
const layout = useMindmapLayout((cmd, ...args) => {
  getMinder()?.execCommand?.(cmd, ...args)
  kmEditorRef.value?.minder.fire('receiverfocus')
})

const nodeOps = useMindmapNodeOps(getMinderTyped, () => getSelectedNodeData(), updateSelectedState, kmEditorRef)

const authStore = useAuthStore()
const yjs = useMindmapYjs(
  getMinderTyped,
  persistence.setWsProvider,
  persistence.setApplyingRemote,
  persistence.syncSnapshotFromRemote,
  persistence.schedulePersist,
  () => ({ id: authStore.user?.id, name: authStore.displayName, avatarUrl: authStore.avatarUrl }),
)

// 左键单击用例节点展开节点工具栏：按节点渲染框定位，浮于节点上方（交互 04 §1.2）
const caseNodePopover = useCaseNodePopover()
// 上方空间不足时工具栏需翻转到节点下方，故记录被点击节点高度
const caseNodePopoverNodeHeight = ref(0)

type AddMode = 'child' | 'sibling'
interface QuickAddOption { type: CaseNodeType; label: string }

const quickAddVisible = ref(false)
const quickAddMode = ref<AddMode>('child')
const quickAddChildAnchor = ref({ x: 0, y: 0 })
const quickAddChildPlacement = ref<'left' | 'right'>('right')
const quickAddSiblingAnchor = ref({ x: 0, y: 0 })
const quickAddMenuAnchor = ref({ x: 0, y: 0 })
const quickAddOptions = ref<QuickAddOption[]>([])

function selectedMinderNode() {
  return getMinderTyped()?.getSelectedNode() ?? null
}

type QuickAddNode = {
  data: Record<string, unknown>
  parent?: QuickAddNode | null
  getChildren: () => QuickAddNode[]
  traverse: (fn: (n: QuickAddNode) => void) => void
}

function hasCaseInLine(node: QuickAddNode): boolean {
  const root = getMinderTyped()?.getRoot() as unknown as QuickAddNode | null
  if (!root) return false
  // 仅祖先链（根 -> 该节点，含自身）限制：子节点分支已含用例不影响该节点新增用例
  let current: QuickAddNode | null = node
  while (current) {
    if (current.data.type === 'case') return true
    if (current === root) break
    current = current.parent ?? null
  }
  return false
}

function quickAddChildOptions(node: QuickAddNode): QuickAddOption[] {
  const t = (node.data.type as CaseNodeType | undefined) ?? 'normal'
  if (t === 'precondition' || t === 'expected') return []
  if (t === 'case') return [
    { type: 'normal', label: '普通节点' },
    { type: 'precondition', label: '前置条件' },
    { type: 'step', label: '执行步骤' },
  ]
  if (t === 'step') return [{ type: 'expected', label: '预期结果' }]
  // normal
  if (hasCaseInLine(node)) return [{ type: 'normal', label: '普通节点' }]
  return [{ type: 'normal', label: '普通节点' }, { type: 'case', label: '测试用例' }]
}

const canShowQuickAdd = computed(() => {
  // 依赖选中态，确保节点类型变化后重算
  void selectedNodeId.value
  void selectedType.value
  const node = selectedMinderNode()
  if (!node) return false
  const t = (node.data.type as CaseNodeType | undefined) ?? 'normal'
  return t !== 'precondition' && t !== 'expected'
})

const canShowQuickAddSibling = computed(() => {
  void selectedNodeId.value
  const node = selectedMinderNode()
  const minder = getMinderTyped()
  if (!node || !minder) return false
  if (node === minder.getRoot()) return false
  return canShowQuickAdd.value
})

function sameAnchor(a: { x: number; y: number }, b: { x: number; y: number }): boolean {
  return a.x === b.x && a.y === b.y
}

interface QuickAddBox {
  x: number
  y: number
  width: number
  height: number
}

type QuickAddRenderable = {
  getRenderBox?: (rendererType?: string, refer?: string) => QuickAddBox
  getRenderer?: (type: string) => {
    getRenderShape?: () => { getRenderBox?: (refer?: string) => QuickAddBox } | null
  } | null
}

// 定位取节点边框盒：OutlineRenderer 的边框已含类型/优先级徽标；
// getContentBox 会不对称地并入展开器等 outside 渲染器，导致下方按钮不居中、右侧按钮压住边框
function quickAddBorderBox(node: QuickAddRenderable | null): QuickAddBox | null {
  const outlineBox = node?.getRenderer?.('OutlineRenderer')?.getRenderShape?.()?.getRenderBox?.('screen')
  if (outlineBox && outlineBox.width > 0 && outlineBox.height > 0) return outlineBox
  // 新建节点尚未完成渲染时 contentBox 可能为空，交给后续 layoutapply 帧重算
  const fallback = node?.getRenderBox?.(undefined, 'screen')
  return fallback && fallback.width > 0 && fallback.height > 0 ? fallback : null
}

function refreshQuickAddAnchor(): void {
  const node = selectedMinderNode() as unknown as QuickAddRenderable | null
  const box = quickAddBorderBox(node)
  if (!box) return
  const root = getMinderTyped()?.getRoot() as unknown as QuickAddRenderable | null
  const rootBox = quickAddBorderBox(root)
  const nodeCenterX = box.x + box.width / 2
  const rootCenterX = rootBox ? rootBox.x + rootBox.width / 2 : nodeCenterX
  const placeChildOnRight = nodeCenterX >= rootCenterX
  const nextChild = placeChildOnRight
    ? { x: Math.round(box.x + box.width + 8), y: Math.round(box.y + box.height / 2 - 10) }
    : { x: Math.round(box.x - 28), y: Math.round(box.y + box.height / 2 - 10) }
  // 用例节点下方会显示 case 悬浮窗，向下错开避免重叠
  const siblingOffsetY = caseNodePopover.visible.value ? 44 : 8
  const nextSibling = { x: Math.round(box.x + (box.width - 20) / 2), y: Math.round(box.y + box.height + siblingOffsetY) }
  const nextMenu = placeChildOnRight
    ? { x: nextChild.x + 26, y: nextChild.y - 8 }
    : { x: nextChild.x - 140, y: nextChild.y - 8 }
  quickAddChildPlacement.value = placeChildOnRight ? 'right' : 'left'
  if (!sameAnchor(quickAddChildAnchor.value, nextChild)) quickAddChildAnchor.value = nextChild
  if (!sameAnchor(quickAddSiblingAnchor.value, nextSibling)) quickAddSiblingAnchor.value = nextSibling
  if (!sameAnchor(quickAddMenuAnchor.value, nextMenu)) quickAddMenuAnchor.value = nextMenu
}

let quickAddListenersAttached = false

function removeQuickAddListeners(): void {
  if (!quickAddListenersAttached) return
  document.removeEventListener('mousedown', closeQuickAddOnOutsidePress, true)
  document.removeEventListener('keydown', closeQuickAddOnEsc, true)
  document.removeEventListener('wheel', closeQuickAdd, true)
  quickAddListenersAttached = false
}

function addQuickAddListeners(): void {
  if (quickAddListenersAttached) return
  document.addEventListener('mousedown', closeQuickAddOnOutsidePress, true)
  document.addEventListener('keydown', closeQuickAddOnEsc, true)
  document.addEventListener('wheel', closeQuickAdd, true)
  quickAddListenersAttached = true
}

function closeQuickAdd(): void {
  quickAddVisible.value = false
  removeQuickAddListeners()
}

function closeQuickAddOnOutsidePress(event: MouseEvent): void {
  const target = event.target as HTMLElement | null
  if (target?.closest?.('.quick-add-menu') || target?.closest?.('.quick-add-btn')) return
  closeQuickAdd()
}

function closeQuickAddOnEsc(event: KeyboardEvent): void {
  if (event.key !== 'Escape') return
  event.stopPropagation()
  closeQuickAdd()
}

watch(quickAddVisible, (v) => {
  if (v) addQuickAddListeners()
  else removeQuickAddListeners()
})

// 布局动画的 layoutapply 每帧会为每个节点各触发一次，用 rAF 合并为每帧一次重算
let quickAddRefreshFrame = 0

function scheduleQuickAddRefresh(): void {
  if (quickAddRefreshFrame) return
  quickAddRefreshFrame = window.requestAnimationFrame(() => {
    quickAddRefreshFrame = 0
    refreshQuickAddAnchor()
  })
}

onBeforeUnmount(() => {
  window.removeEventListener('resize', refreshQuickAddAnchor)
  if (quickAddRefreshFrame) {
    window.cancelAnimationFrame(quickAddRefreshFrame)
    quickAddRefreshFrame = 0
  }
  unbindQuickAddAnchorSync()
  removeQuickAddListeners()
})

async function openQuickAddChild(): Promise<void> {
  const node = selectedMinderNode() as unknown as QuickAddNode | null
  if (!node) return
  const opts = quickAddChildOptions(node)
  if (opts.length === 0) return
  // step：直接新增预期结果子节点，不弹选择
  if (opts.length === 1 && opts[0].type === 'expected' && node.data.type === 'step') {
    nodeOps.addChildWithType('expected')
    await nextTick()
    scheduleQuickAddRefresh()
    return
  }
  refreshQuickAddAnchor()
  quickAddMode.value = 'child'
  quickAddOptions.value = opts
  quickAddVisible.value = true
}

async function onQuickAddSibling(): Promise<void> {
  closeQuickAdd()
  nodeOps.addSiblingWithType('normal')
  await nextTick()
  scheduleQuickAddRefresh()
}

async function onQuickAddSelect(type: CaseNodeType): Promise<void> {
  if (quickAddMode.value === 'child') {
    nodeOps.addChildWithType(type)
  }
  closeQuickAdd()
  await nextTick()
  scheduleQuickAddRefresh()
}

watch([selectedNodeId, selectedType], async () => {
  closeQuickAdd()
  bindQuickAddAnchorSync()
  await nextTick()
  scheduleQuickAddRefresh()
})

function handleMinderViewChangeForQuickAdd(): void {
  // 画布平移/缩放/布局后重算按钮位置，避免脱离节点
  if (!selectedMinderNode()) {
    closeQuickAdd()
    return
  }
  scheduleQuickAddRefresh()
}

// layoutapply 覆盖布局动画逐帧变化，避免只用动画结束事件导致按钮在动画期间脱离节点
const QUICK_ADD_SYNC_EVENTS = ['viewchange', 'viewchanged', 'layoutapply', 'layoutallfinish', 'selectionchange'] as const
let quickAddAnchorBound = false

function bindQuickAddAnchorSync(): void {
  const m = getMinderTyped() as unknown as { on?: (event: string, cb: () => void) => void } | null
  if (!m?.on || quickAddAnchorBound) return
  QUICK_ADD_SYNC_EVENTS.forEach((event) => m.on?.(event, handleMinderViewChangeForQuickAdd))
  quickAddAnchorBound = true
}

function unbindQuickAddAnchorSync(): void {
  const m = getMinderTyped() as unknown as { off?: (event: string, cb: () => void) => void } | null
  if (!m?.off || !quickAddAnchorBound) return
  QUICK_ADD_SYNC_EVENTS.forEach((event) => m.off?.(event, handleMinderViewChangeForQuickAdd))
  quickAddAnchorBound = false
}

watch(() => minder.value, (next, prev) => {
  if (prev) {
    const oldM = prev as unknown as { off?: (event: string, cb: () => void) => void }
    QUICK_ADD_SYNC_EVENTS.forEach((event) => oldM.off?.(event, handleMinderViewChangeForQuickAdd))
    quickAddAnchorBound = false
  }
  if (next) {
    bindQuickAddAnchorSync()
    void nextTick().then(refreshQuickAddAnchor)
  }
})

const { menuVisible, menuPos, onContextMenu, closeContextMenu, initMinder, loadError } = useMindmapInit({
  docId: () => props.docId,
  containerRef,
  loading,
  selectedNodeId,
  beginInit,
  isStale,
  invalidate,
  getMinder,
  minder,
  updateSelectedState,
  destroyMinder,
  kmEditorRef,
  persistence,
  yjs,
  layout,
  nodeOps,
  onNodeClick: handleNodeClick,
})

function handleNodeClick(node: ClickedMinderNode): void {
  closeContextMenu()
  const nodeId = node.data.id
  if (node.data.type !== 'case' || typeof nodeId !== 'string' || !nodeId) {
    caseNodePopover.close()
    return
  }
  const box = node.getRenderBox?.(undefined, 'screen')
  if (!box) {
    caseNodePopover.close()
    return
  }
  caseNodePopoverNodeHeight.value = box.height
  // 锚点取节点上沿中心，工具栏默认浮于节点上方
  caseNodePopover.open(nodeId, { x: Math.round(box.x + box.width / 2), y: Math.round(box.y) })
}

// 右键菜单与节点悬浮窗互斥，避免两层浮叠在同一节点上
watch(menuVisible, (visible) => {
  if (visible) {
    caseNodePopover.close()
    closeQuickAdd()
  }
})

// 用例优化的节点操作在当前脑图树上执行，不再重载整棵脑图（交互 2.1.2）
const caseOptimizeExecution = useCaseOptimizeExecution(
  getMinderTyped,
  persistence.flushPersistenceNow,
)

// AI 优化入口（详设 5.1）：选中用例节点发起，采纳后即时更新脑图节点并落库
const {
  entryVisible: assistEntryVisible,
  gateReason: assistGateReason,
  canLaunch: canLaunchAssist,
  canAdopt: canAdoptAssist,
  panelVisible: assistPanelVisible,
  rows: assistRows,
  loading: assistLoading,
  confirming: assistConfirming,
  receipt: assistReceipt,
  running: assistRunning,
  failed: assistFailed,
  failedReason: assistFailedReason,
  retryable: assistRetryable,
  progressText: assistProgressText,
  loadError: assistLoadError,
  launchOptimize,
  retry: retryAssist,
  refresh: refreshAssist,
  adopt: adoptAssist,
  adoptEdited: adoptAssistEdited,
  reject: rejectAssist,
  clearReceipt: clearAssistReceipt,
  openSource: openAssistSource,
  closePanel: closeAssistPanel,
} = useCaseAssistEntry({
  documentId: () => props.docId,
  selectedNodeId: () => selectedNodeId.value,
  selectedType: () => selectedType.value,
  isReadonly: () => getMinder()?.getStatus?.() === 'readonly',
  executeOperations: (operations, caseNodeId) => caseOptimizeExecution.execute(operations, caseNodeId),
})

// 脑图生成用例：提案节点插入当前文档根节点下，再走既有 WS 持久化管道（详设 4.4）
const caseGenerationInsert = useCaseGenerationInsert(getMinderTyped, persistence.flushPersistenceNow)

const {
  entryVisible: caseGenEntryVisible,
  gateReason: caseGenGateReason,
  pickerVisible: caseGenPickerVisible,
  pickerPicks: caseGenPickerPicks,
  selectedRequirement: caseGenRequirement,
  panelVisible: caseGenPanelVisible,
  rows: caseGenRows,
  loading: caseGenLoading,
  confirming: caseGenConfirming,
  receipt: caseGenReceipt,
  running: caseGenRunning,
  failed: caseGenFailed,
  failedReason: caseGenFailedReason,
  retryable: caseGenRetryable,
  progressText: caseGenProgressText,
  loadError: caseGenLoadError,
  openRadar: openCaseGeneration,
  confirmRequirement: confirmCaseGenerationRequirement,
  adopt: adoptGeneratedCases,
  retry: retryCaseGeneration,
  confirmAgain: confirmCaseGenerationAgain,
  refresh: refreshCaseGeneration,
  clearReceipt: clearCaseGenerationReceipt,
} = useCaseGenerationEntry({
  documentId: () => props.docId,
  isReadonly: () => getMinder()?.getStatus?.() === 'readonly',
  insertCases: (cases) => caseGenerationInsert.execute(cases),
})

// 悬浮窗与选取器复用同一实例，保证回显与全量覆盖语义一致
const requirementLink = useCaseRequirementLink({
  caseId: () => selectedNodeId.value,
  getMinder: getMinderTyped,
  flushPersistence: persistence.flushPersistenceNow,
})

function openOptimizeFromPopover(): void {
  // 悬浮窗记录的是被点击节点；先取值再关窗，避免关闭时清空目标节点
  const nodeId = caseNodePopover.targetNodeId.value
  caseNodePopover.close()
  void launchOptimize(nodeId)
}

function openRequirementFromPopover(): void {
  caseNodePopover.close()
  void requirementLink.open()
}

function markPriorityFromPopover(priority: string): void {
  nodeOps.markPriority(priority)
  // 工具栏是轻量操作层，标记后立即收起，避免持续遮挡节点内容
  caseNodePopover.close()
}


// 工具条形态跟随 MinderNavigator 的原生全屏，避免窄编辑区按钮溢出
const isFullscreen = ref(false)
const syncFullscreen = () => {
  isFullscreen.value = Boolean(document.fullscreenElement)
}
onMounted(() => {
  document.addEventListener('fullscreenchange', syncFullscreen)
  window.addEventListener('resize', refreshQuickAddAnchor)
})
onBeforeUnmount(() => document.removeEventListener('fullscreenchange', syncFullscreen))

const mindmapContainerRef = ref<HTMLElement | null>(null)
// 原生全屏只渲染全屏元素子树，默认 body 下的 teleport 菜单会消失，故全屏时改挂到脑图容器
const menuTeleportTarget = computed(() =>
  isFullscreen.value && mindmapContainerRef.value ? mindmapContainerRef.value : 'body',
)

</script>

<template>
  <div ref="mindmapContainerRef" v-loading="loading" class="mindmap-container">
    <div v-if="loadError" class="mindmap-load-error" role="alert">
      <el-empty description="脑图加载失败">
        <el-button type="danger" plain size="small" @click="initMinder()">重试</el-button>
      </el-empty>
    </div>

    <template v-else>
    <div v-if="!yjs.isConnected.value" class="mindmap-disconnect-banner">
      连接已断开，正在重连...
    </div>

    <div class="mindmap-canvas-area">
      <div
        ref="containerRef"
        class="minder-canvas"
        @contextmenu.prevent="onContextMenu"
      />

      <!-- AI覆盖雷达：仅图标按钮，悬浮于画布右上角，全屏 / 非全屏均常驻（详设 5.1） -->
      <div v-if="caseGenEntryVisible" class="mindmap-radar">
        <el-tooltip :content="caseGenGateReason || '扫描需求测试用例覆盖率并补齐缺漏'" placement="bottom">
          <el-button
            text
            title="AI覆盖雷达"
            aria-label="AI覆盖雷达"
            :disabled="Boolean(caseGenGateReason)"
            @click="openCaseGeneration"
          >
            <img :src="aiIcon" alt="" class="ai-icon" />
          </el-button>
        </el-tooltip>
      </div>

      <!-- 在线用户头像：位于雷达按钮下方纵向排列，样式与顶部导航栏用户头像一致 -->
      <div v-if="yjs.onlineUsers.value.length" class="online-users">
        <el-tooltip v-for="user in yjs.onlineUsers.value" :key="user.id" :content="user.name" placement="left">
          <el-avatar :size="30" :src="user.avatarUrl || undefined">{{ user.name.charAt(0).toUpperCase() || '?' }}</el-avatar>
        </el-tooltip>
      </div>
    </div>

    <MinderNavigator v-if="minder && !loading" :minder="minder" />

    <MinderContextMenu
      v-if="menuVisible"
      :to="menuTeleportTarget"
      :x="menuPos.x"
      :y="menuPos.y"
      @close="closeContextMenu"
    >
      <div class="mindmap-context-menu__item menu-action" @click="nodeOps.addChild"><span>新建下级节点</span><span class="menu-shortcut">Tab</span></div>
      <div class="mindmap-context-menu__item menu-action" @click="nodeOps.addSibling"><span>新建同级节点</span><span class="menu-shortcut">Enter</span></div>
      <div class="mindmap-context-menu__divider" />
      <div class="mindmap-context-menu__item menu-action" @click="nodeOps.copyNode"><span>复制</span><span class="menu-shortcut">Ctrl+C</span></div>
      <div class="mindmap-context-menu__item menu-action" @click="nodeOps.cutNode"><span>剪切</span><span class="menu-shortcut">Ctrl+X</span></div>
      <div :class="['mindmap-context-menu__item', 'menu-action', { 'is-disabled': !nodeOps.hasClipboard }]" @click="nodeOps.pasteNode"><span>粘贴</span><span class="menu-shortcut">Ctrl+V</span></div>
      <div class="mindmap-context-menu__divider" />
      <div class="menu-chip-row">
        <span class="menu-chip-label">类型</span>
        <span :class="['menu-chip', { 'is-selected': selectedType === 'case' }]" @click="nodeOps.markAs('case')"><span class="type-dot type-dot--case" />用例</span>
        <span :class="['menu-chip', { 'is-selected': selectedType === 'precondition' }]" @click="nodeOps.markAs('precondition')"><span class="type-dot type-dot--precondition" />前置</span>
        <span :class="['menu-chip', { 'is-selected': selectedType === 'step' }]" @click="nodeOps.markAs('step')"><span class="type-dot type-dot--step" />步骤</span>
        <span :class="['menu-chip', { 'is-selected': selectedType === 'expected' }]" @click="nodeOps.markAs('expected')"><span class="type-dot type-dot--expected" />预期</span>
        <span class="menu-chip" title="取消标记" @click="nodeOps.clearMark"><el-icon><CircleClose /></el-icon></span>
      </div>
      <div class="mindmap-context-menu__divider" />
      <div class="mindmap-context-menu__item mindmap-context-menu__item--danger menu-action" @click="nodeOps.deleteNode"><span>删除节点</span><span class="menu-shortcut">Delete</span></div>
    </MinderContextMenu>

    <CaseNodeActionPopover
      :to="menuTeleportTarget"
      :visible="caseNodePopover.visible.value"
      :x="caseNodePopover.anchor.value.x"
      :y="caseNodePopover.anchor.value.y"
      :node-height="caseNodePopoverNodeHeight"
      :ai-entry-visible="assistEntryVisible"
      :ai-gate-reason="assistGateReason"
      :can-launch-ai="canLaunchAssist"
      :selected-priority="nodeOps.selectedPriority.value"
      @ai-optimize="openOptimizeFromPopover"
      @link-requirement="openRequirementFromPopover"
      @mark-priority="markPriorityFromPopover"
    />

    <teleport :to="menuTeleportTarget">
      <button
        v-if="canShowQuickAdd"
        class="quick-add-btn quick-add-btn--child"
        :class="quickAddChildPlacement === 'right' ? 'is-right' : 'is-left'"
        :style="{ left: quickAddChildAnchor.x + 'px', top: quickAddChildAnchor.y + 'px' }"
        type="button"
        :title="quickAddChildPlacement === 'right' ? '新增下级节点（右侧）' : '新增下级节点（左侧）'"
        aria-label="新增下级节点"
        @click.stop="openQuickAddChild"
      >
        <el-icon><CirclePlus /></el-icon>
      </button>
      <button
        v-if="canShowQuickAddSibling"
        class="quick-add-btn quick-add-btn--sibling"
        :style="{ left: quickAddSiblingAnchor.x + 'px', top: quickAddSiblingAnchor.y + 'px' }"
        type="button"
        title="新增同级节点"
        aria-label="新增同级节点"
        @click.stop="onQuickAddSibling"
      >
        <el-icon><CirclePlus /></el-icon>
      </button>
      <div
        v-if="quickAddVisible"
        class="quick-add-menu"
        :style="{ left: quickAddMenuAnchor.x + 'px', top: quickAddMenuAnchor.y + 'px' }"
        @click.stop
      >
        <button
          v-for="opt in quickAddOptions"
          :key="opt.type"
          type="button"
          class="quick-add-menu__item"
          @click="onQuickAddSelect(opt.type)"
        >
          {{ opt.label }}
        </button>
      </div>
    </teleport>

    <!-- AI 优化面板：进行中展示进度入口，完成后切换为对照面板（交互 2.3） -->
    <el-dialog
      v-model="assistPanelVisible"
      title="AI 优化"
      width="720px"
      class="ai-assist-dialog"
      :close-on-click-modal="false"
      @closed="closeAssistPanel"
    >
      <div v-if="assistRunning" class="ai-assist-progress">
        <div class="ai-assist-progress__status">
          <el-icon class="is-loading ai-assist-progress__spinner"><Loading /></el-icon>
          <div class="ai-assist-progress__text">
            <span class="ai-assist-progress__title">AI 正在生成建议…</span>
            <span v-if="assistProgressText" class="ai-assist-progress__detail">
              {{ assistProgressText }}
            </span>
          </div>
          <el-button size="small" plain @click="closeAssistPanel">关闭弹窗</el-button>
        </div>
        <el-alert
          type="info"
          :closable="false"
          show-icon
          title="关闭弹窗后任务仍在后台运行，可在顶部 AI 任务角标或 AI 任务中心查看进度"
        />
      </div>
      <el-alert
        v-else-if="assistFailed"
        type="error"
        :closable="false"
        show-icon
        :title="assistFailedReason || '建议生成失败'"
      >
        <el-button type="danger" plain size="small" @click="retryAssist">重试</el-button>
      </el-alert>
      <el-alert
        v-else-if="assistLoadError"
        type="error"
        :closable="false"
        show-icon
        :title="assistLoadError"
      >
        <el-button type="danger" plain size="small" @click="refreshAssist">重试</el-button>
        <el-button size="small" plain @click="closeAssistPanel">关闭</el-button>
      </el-alert>
      <AssistComparePanel
        v-else
        :rows="assistRows"
        :can-adopt="canAdoptAssist"
        :confirming="assistConfirming"
        :loading="assistLoading"
        :receipt="assistReceipt"
        :retryable="assistRetryable"
        @adopt="adoptAssist"
        @adopt-edited="adoptAssistEdited"
        @reject="rejectAssist"
        @open-source="openAssistSource"
        @clear-receipt="clearAssistReceipt"
        @retry="retryAssist"
        @close="closeAssistPanel"
      />
    </el-dialog>

    <RequirementPickerDialog
      v-model="requirementLink.visible.value"
      :initial="requirementLink.picks()"
      :multiple="false"
      allow-empty
      @confirm="(ids) => void requirementLink.confirm(ids)"
    />

    <!-- AI覆盖雷达：命中最近任务直接回显，未命中需求单选 → 生成提案 → 勾选插入当前文档（详设 5.2） -->
    <RequirementPickerDialog
      v-model="caseGenPickerVisible"
      :initial="caseGenPickerPicks"
      :multiple="false"
      @confirm="(ids, picks) => void confirmCaseGenerationRequirement(ids, picks)"
    />

    <AiCaseGenerationPanel
      v-model="caseGenPanelVisible"
      :requirement="caseGenRequirement"
      :rows="caseGenRows"
      :loading="caseGenLoading"
      :confirming="caseGenConfirming"
      :running="caseGenRunning"
      :failed="caseGenFailed"
      :failed-reason="caseGenFailedReason"
      :progress-text="caseGenProgressText"
      :retryable="caseGenRetryable"
      :receipt="caseGenReceipt"
      :load-error="caseGenLoadError"
      @adopt="adoptGeneratedCases"
      @retry="retryCaseGeneration"
      @retry-item="(key) => void confirmCaseGenerationAgain(key)"
      @refresh="refreshCaseGeneration"
      @clear-receipt="clearCaseGenerationReceipt"
    />
    </template>
  </div>
</template>

<style scoped lang="scss">
@use '../minder/minder-base';
@use '../minder/minder-menu' as menu;

.mindmap-load-error {
  display: flex;
  align-items: center;
  justify-content: center;
  flex: 1;
  min-height: 0;
}

.mindmap-disconnect-banner {
  background: var(--el-color-warning-light-9);
  color: var(--el-color-warning);
  text-align: center;
  padding: 4px;
  font-size: 12px;
  flex-shrink: 0;
}

.mindmap-canvas-area {
  position: relative;
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.mindmap-radar {
  position: absolute;
  top: 12px;
  right: 12px;
  z-index: 20;
  display: flex;

  :deep(.el-button) {
    width: 30px;
    height: 30px;
    margin: 0;
    padding: 0;
    border: 1px solid var(--color-neutral-200);
    border-radius: var(--radius-md);
    background: var(--el-bg-color);
    box-shadow: var(--el-box-shadow-light);

    &:hover {
      background: var(--color-primary-50);
      border-color: var(--color-primary-300);
    }
  }

  .ai-icon {
    width: 15px;
    height: 15px;
  }
}

.online-users {
  position: absolute;
  top: 50px;
  right: 12px;
  z-index: 10;
  display: flex;
  flex-direction: column;
  gap: 6px;

  /* 与顶部导航栏用户头像一致：主色底白字，图片缺失时回退字数首字 */
  :deep(.el-avatar) {
    background: var(--color-primary-500);
    color: #fff;
    font-size: 12px;
    font-weight: 600;
  }
}

.type-dot {
  display: inline-block;
  width: 8px;
  height: 8px;
  border-radius: 50%;
  margin-right: 4px;
  flex-shrink: 0;
}

.type-dot--case { background: var(--color-node-case); }
.type-dot--precondition { background: var(--color-node-precondition); }
.type-dot--step { background: var(--color-node-step); }
.type-dot--expected { background: var(--color-node-expected); }

.menu-action {
  @include menu.minder-menu-row;

  &.is-disabled {
    color: var(--el-text-color-disabled);
    cursor: not-allowed;
    &:hover { background: none; color: var(--el-text-color-disabled); }
  }
}

.menu-shortcut {
  margin-left: auto;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.menu-chip-row {
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 5px 12px;

  .menu-chip-label {
    font-size: 12px;
    color: var(--el-text-color-secondary);
    margin-right: 4px;
    flex-shrink: 0;
  }
}

.menu-chip {
  display: inline-flex;
  align-items: center;
  padding: 3px 8px;
  border-radius: var(--radius-sm);
  font-size: 12px;
  color: var(--color-neutral-700);
  cursor: pointer;
  transition: background var(--transition-fast);

  &:hover { background: var(--el-fill-color-light); }
  &.is-selected { background: var(--color-primary-50); color: var(--color-primary-600); }
  &.is-disabled { opacity: 0.45; cursor: not-allowed; pointer-events: none; }
}

.minder-canvas :deep(.km-receiver) {
  position: absolute;
  z-index: 20;
  opacity: 0;
  pointer-events: none;
  padding: 0;
  width: max-content;
  min-width: 1em;
  max-width: 300px;
  border: none;
  outline: none;
  background: transparent;
  white-space: pre-wrap;
  word-break: break-all;

  &.input {
    opacity: 1;
    pointer-events: auto;
    caret-color: var(--el-color-primary);
  }
}

.quick-add-btn {
  position: fixed;
  z-index: 240;
  width: 20px;
  height: 20px;
  padding: 0;
  border: 1px solid var(--el-color-primary-light-5);
  border-radius: 50%;
  background: var(--el-bg-color);
  color: var(--el-color-primary);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  box-shadow: var(--el-box-shadow-lighter);
}
.quick-add-btn:hover {
  color: var(--el-color-primary-dark-2);
  border-color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}
.quick-add-btn :deep(.el-icon) { font-size: 14px; }

.quick-add-menu {
  position: fixed;
  z-index: 250;
  min-width: 132px;
  padding: 4px;
  background: var(--el-bg-color);
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  box-shadow: var(--el-box-shadow-light);
}
.quick-add-menu__item {
  display: flex;
  width: 100%;
  padding: 7px 10px;
  border: none;
  border-radius: 6px;
  background: none;
  font: inherit;
  font-size: 13px;
  color: var(--el-text-color-regular);
  text-align: left;
  cursor: pointer;
}
.quick-add-menu__item:hover {
  background: var(--el-fill-color-light);
  color: var(--el-text-color-primary);
}

.ai-assist-progress {
  display: flex;
  flex-direction: column;
  gap: var(--space-md);
}

.ai-assist-progress__status {
  display: flex;
  align-items: center;
  gap: var(--space-md);
  padding: var(--space-lg);
  border: 1px solid var(--color-primary-100);
  border-radius: var(--radius-lg);
  background: var(--color-primary-50);
}

.ai-assist-progress__spinner {
  flex-shrink: 0;
  font-size: var(--font-size-xl);
  color: var(--color-primary-500);
}

.ai-assist-progress__text {
  display: flex;
  flex: 1;
  min-width: 0;
  flex-direction: column;
  gap: var(--space-xs);
  font-size: var(--font-size-sm);
}

.ai-assist-progress__title {
  color: var(--color-neutral-800);
  font-weight: 600;
}

.ai-assist-progress__detail {
  color: var(--color-neutral-500);
}
</style>

<style lang="scss">
/*
 * CODE-008 例外：Element Plus el-dropdown-item 为多根 Fragment 子组件，父组件 scopeId 不会透传到下拉项 li，
 * scoped 选择器无法命中，故在全局作用域按 popper-class 锚定，避免扩散到其它下拉。
 * 规则来源：docs/00-spec/10-engineering/01-frontend.md §8。
 */
@use '../minder/minder-menu' as menu;

// Dialog 根节点 Teleport 到 body 且无 scopeId，scoped 选择器无法命中，按 class 锚定仅收紧本弹窗容器 padding
.ai-assist-dialog {
  .el-dialog__header,
  .el-dialog__body,
  .el-dialog__footer {
    padding: 12px 16px;
  }
}

</style>
