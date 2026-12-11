<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Link } from '@element-plus/icons-vue'
import aiIcon from '@/assets/icon/ai.svg'

const props = withDefaults(defineProps<{
  visible: boolean
  x: number
  y: number
  nodeHeight?: number
  aiEntryVisible: boolean
  aiGateReason: string
  canLaunchAi: boolean
  selectedPriority?: string
  to?: string | HTMLElement
}>(), {
  nodeHeight: 0,
  selectedPriority: '',
  to: 'body',
})

const emit = defineEmits<{
  'ai-optimize': []
  'link-requirement': []
  'mark-priority': [priority: string]
}>()

const PRIORITIES = ['P0', 'P1', 'P2', 'P3'] as const

const GAP = 8
const VIEWPORT_PADDING = 8

const toolbarRef = ref<HTMLElement | null>(null)
const position = ref({ left: 0, top: 0 })
const placed = ref(false)

// 锚点为节点上沿中心：优先浮于节点上方，上方空间不足时翻转到节点下方并做视口钳制
function placeToolbar(): void {
  const el = toolbarRef.value
  if (!el) return
  const width = el.offsetWidth
  const height = el.offsetHeight
  const maxLeft = Math.max(VIEWPORT_PADDING, window.innerWidth - width - VIEWPORT_PADDING)
  const left = Math.min(Math.max(props.x - width / 2, VIEWPORT_PADDING), maxLeft)
  const maxTop = Math.max(VIEWPORT_PADDING, window.innerHeight - height - VIEWPORT_PADDING)
  let top = props.y - height - GAP
  if (top < VIEWPORT_PADDING) top = props.y + props.nodeHeight + GAP
  position.value = {
    left: Math.round(left),
    top: Math.round(Math.min(Math.max(top, VIEWPORT_PADDING), maxTop)),
  }
  placed.value = true
}

function schedulePlace(): void {
  placed.value = false
  void nextTick(placeToolbar)
}

function onResize(): void {
  if (props.visible) placeToolbar()
}

watch(
  () => [props.visible, props.aiEntryVisible, props.x, props.y, props.nodeHeight],
  () => {
    if (props.visible) schedulePlace()
  },
)

onMounted(() => {
  if (props.visible) placeToolbar()
  window.addEventListener('resize', onResize)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
})

const style = computed(() => ({
  left: `${position.value.left}px`,
  top: `${position.value.top}px`,
  visibility: (placed.value ? 'visible' : 'hidden') as 'visible' | 'hidden',
}))

function onAiOptimize(): void {
  if (!props.canLaunchAi) return
  emit('ai-optimize')
}

function onLinkRequirement(): void {
  emit('link-requirement')
}

function onMarkPriority(priority: string): void {
  emit('mark-priority', priority)
}
</script>

<template>
  <teleport :to="to">
    <div
      v-if="visible"
      ref="toolbarRef"
      class="case-node-popover"
      :style="style"
      role="toolbar"
      aria-label="用例节点工具栏"
      @click.stop
      @contextmenu.prevent
    >
      <template v-if="aiEntryVisible">
        <el-tooltip :content="aiGateReason || '对选中用例发起 AI 优化'" placement="bottom">
          <el-button
            text
            class="case-node-popover__item case-node-popover__item--ai"
            title="AI 优化"
            aria-label="AI 优化"
            :disabled="!canLaunchAi"
            @click="onAiOptimize"
          >
            <img :src="aiIcon" alt="" class="case-node-popover__ai-icon" />
          </el-button>
        </el-tooltip>
      </template>

      <el-tooltip content="关联需求" placement="bottom">
        <el-button
          text
          class="case-node-popover__item case-node-popover__item--link"
          title="关联需求"
          aria-label="关联需求"
          @click="onLinkRequirement"
        >
          <el-icon><Link /></el-icon>
        </el-button>
      </el-tooltip>

      <span class="case-node-popover__divider" aria-hidden="true" />

      <el-button
        v-for="p in PRIORITIES"
        :key="p"
        text
        :class="[
          'case-node-popover__priority',
          `case-node-popover__priority--${p.toLowerCase()}`,
          { 'is-selected': selectedPriority === p },
        ]"
        :title="`标记优先级 ${p}`"
        :aria-pressed="selectedPriority === p"
        @click="onMarkPriority(p)"
      >{{ p }}</el-button>
    </div>
  </teleport>
</template>

<style scoped lang="scss">
.case-node-popover {
  position: fixed;
  /* 高于画布节点与快捷新增按钮，低于 Element Plus 浮层，避免 tooltip 被遮挡 */
  z-index: 300;
  display: flex;
  flex-direction: row;
  align-items: center;
  gap: 2px;
  padding: 4px;
  background: var(--color-neutral-0);
  border: 1px solid var(--color-neutral-200);
  border-radius: var(--radius-lg);
  box-shadow: var(--shadow-lg);
}

.case-node-popover__item {
  width: 28px;
  height: 28px;
  padding: 0;
}

.case-node-popover__item--ai {
  --el-button-text-color: var(--color-success);
  --el-button-hover-text-color: var(--color-success-strong);
  animation: case-node-ai-pulse 1.6s ease-in-out infinite;

  &.is-disabled { animation: none; }
}

.case-node-popover__ai-icon {
  width: 15px;
  height: 15px;
}

.case-node-popover__item--link {
  --el-button-text-color: var(--color-primary-500);
  --el-button-hover-text-color: var(--color-primary-600);
}

.case-node-popover__divider {
  width: 1px;
  height: 16px;
  margin: 0 2px;
  background: var(--color-neutral-200);
  flex-shrink: 0;
}

.case-node-popover__priority {
  min-width: 28px;
  height: 28px;
  padding: 0 4px;
  font-weight: 500;
}

$priorities: p0, p1, p2, p3;

@each $p in $priorities {
  .case-node-popover__priority--#{$p} {
    --el-button-text-color: var(--color-priority-#{$p});
    --el-button-hover-text-color: var(--color-priority-#{$p});
  }
  .case-node-popover__priority--#{$p}.is-selected {
    background-color: var(--color-priority-#{$p});
    --el-fill-color-light: var(--color-priority-#{$p});
  }
}

.case-node-popover__priority.is-selected {
  --el-button-text-color: #fff;
  --el-button-hover-text-color: #fff;
}

@keyframes case-node-ai-pulse {
  0%, 100% { opacity: 1; }
  50% { opacity: 0.45; }
}
</style>
