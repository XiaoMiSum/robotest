<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { useAuthStore } from '@/stores/auth'
import { useNavStore } from '@/stores/nav'
import { isDesktopClient } from '@/utils/clientForm'
import ChangePasswordDialog from '@/components/common/ChangePasswordDialog.vue'
import AiAssistantEntry from '@/components/ai/assistant/AiAssistantEntry.vue'
import AiTaskIndicator from '@/components/ai/AiTaskIndicator.vue'

const router = useRouter()
const route = useRoute()
const authStore = useAuthStore()
const navStore = useNavStore()
const desktop = isDesktopClient()

const activeDynamicMenu = computed(() => {
  const p = route.path
  const items = navStore.dynamicMenuItems
  const match = items.find((item) => p.startsWith(item.path))
  return match?.path ?? ''
})

const showMyProject = computed(() => navStore.isProjectMode && authStore.hasPermission('project:view'))
const showWorkspaceManage = computed(() => (navStore.isWorkspaceMode || navStore.isProjectMode) && authStore.hasWorkspaceAccess)
const showSystemAdmin = computed(() => authStore.hasSystemPermission)

// 项目 tag 仅 project 模式显示：workspace 模式（项目列表页）下 activeProjectName 可能是上次进入的残留
const showProjectTag = computed(() => navStore.isProjectMode && Boolean(authStore.activeProjectName))

// 侧边栏布局页面需内容区 padding 归零，侧边栏才能贴边通高（功能测试 / 接口测试）。
// 需求列表已并入功能测试侧栏，随功能测试壳层路径一并覆盖；详情与新建是壳层外的过程页，不归零内边距
const isFullHeightPage = computed(
  () =>
    route.path.startsWith('/workspace/projects/functional-testing') ||
    route.path.startsWith('/workspace/projects/api-testing'),
)

function handleDynamicMenuClick(path: string) {
  router.push(path)
}

function goHome() {
  // 管理端由 AdminLayout 承载，业务布局内模式只可能是 project / 其他（Logo 回当前上下文首页）
  if (navStore.isProjectMode) {
    router.push({ name: 'ProjectDashboard' })
  } else {
    router.push({ name: 'Workspaces' })
  }
}

function goMyProjects() {
  router.push({ name: 'WorkspaceProjects' })
}

// 我的空间固定回空间列表；goHome 是 logo 的"回当前上下文首页"语义，两者不可复用
function goMyWorkspaces() {
  router.push({ name: 'Workspaces' })
}

function goWorkspaceManage() {
  const workspaceId = authStore.activeWorkspace?.id
  if (workspaceId) {
    router.push({ name: 'WorkspaceInfo', params: { workspaceId } })
  }
}

function goSystemAdmin() {
  router.push({ name: 'AdminDashboard' })
}

async function handleLogout() {
  await authStore.logout()
  router.push({ name: 'Login' })
}

const pwdDialogVisible = ref(false)

function handleUserCommand(cmd: string) {
  if (cmd === 'logout') {
    handleLogout()
  } else if (cmd === 'settings') {
    router.push({ name: 'PersonalSettings' })
  } else if (cmd === 'change-password') {
    pwdDialogVisible.value = true
  }
}
</script>

<template>
  <div class="business-layout">
    <header class="top-nav">
      <div class="top-nav__logo" @click="goHome">
        <span class="top-nav__logo-mark"><el-icon><Lightning /></el-icon></span>
        <span class="top-nav__logo-text">RoboTest</span>
      </div>

      <!-- 当前上下文名称（视觉设计 8.2：空间=品牌浅底胶囊 / 项目=中性胶囊）：空间名 + 项目名 -->
      <div class="top-nav__context-tags">
        <span v-if="authStore.activeWorkspace?.name" class="top-nav__context-tag top-nav__context-tag--brand">
          {{ authStore.activeWorkspace.name }}
        </span>
        <span v-if="showProjectTag" class="top-nav__context-tag top-nav__context-tag--neutral">
          {{ authStore.activeProjectName }}
        </span>
      </div>

      <nav class="top-nav__dynamic-menu">
        <template v-if="navStore.dynamicMenuItems.length">
          <div
            v-for="item in navStore.dynamicMenuItems"
            :key="item.path"
            class="top-nav__menu-item"
            :class="{ 'top-nav__menu-item--active': activeDynamicMenu === item.path }"
            @click="handleDynamicMenuClick(item.path)"
          >
            <el-icon><component :is="item.icon" /></el-icon>
            <span>{{ item.label }}</span>
          </div>
        </template>
        <span v-else class="top-nav__menu-hint">请选择一个工作空间</span>
      </nav>

      <div class="top-nav__icons">
        <div v-if="authStore.hasWorkspace" class="top-nav__icon-btn" @click="goMyWorkspaces">
          <el-icon><FolderOpened /></el-icon>
          <span>我的空间</span>
        </div>

        <div v-if="showMyProject" class="top-nav__icon-btn top-nav__icon-btn--active" @click="goMyProjects">
          <el-icon><Folder /></el-icon>
          <span>我的项目</span>
        </div>

        <div v-if="showWorkspaceManage" class="top-nav__icon-btn" @click="goWorkspaceManage">
          <el-icon><Setting /></el-icon>
          <span>空间管理</span>
        </div>

        <div
          v-if="showSystemAdmin"
          class="top-nav__icon-btn"
          @click="goSystemAdmin"
        >
          <el-icon><Monitor /></el-icon>
          <span>系统管理</span>
        </div>

        <!-- 顶栏 AI 任务指示器（交互 07 §1）：项目模式显隐，进行中任务数角标 -->
        <AiTaskIndicator />

        <el-divider direction="vertical" />

        <el-dropdown trigger="click" @command="handleUserCommand">
          <div class="top-nav__user">
            <el-avatar :size="30" :src="authStore.avatarUrl || undefined">
              {{ authStore.avatarChar }}
            </el-avatar>
            <span class="top-nav__username">{{ authStore.displayName }}</span>
          </div>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="settings">
                <el-icon><Setting /></el-icon>个人设置
              </el-dropdown-item>
              <el-dropdown-item command="change-password">
                <el-icon><Lock /></el-icon>修改密码
              </el-dropdown-item>
              <el-dropdown-item command="logout">
                <el-icon><SwitchButton /></el-icon>退出登录
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>

        <ChangePasswordDialog v-model="pwdDialogVisible" />
      </div>
    </header>

    <main
      class="business-layout__content"
      :class="{
        'business-layout__content--full': isFullHeightPage,
        'business-layout__content--desktop': desktop,
      }"
    >
      <RouterView />
    </main>

    <AiAssistantEntry />
  </div>
</template>

<style scoped lang="scss">
.business-layout {
  display: flex;
  flex-direction: column;
  height: 100%;
}

.top-nav {
  display: flex;
  align-items: center;
  height: var(--header-height);
  background: var(--shell-bg);
  padding: 0 20px;
  z-index: 100;
  flex-shrink: 0;
  gap: 8px;
  border-bottom: 1px solid var(--shell-border);
}

.top-nav__logo {
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  margin-right: 12px;
  flex-shrink: 0;
}

.top-nav__logo-mark {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  font-size: 14px;
  border-radius: 5px;
  background: var(--color-primary-500);
  color: #fff;
  flex-shrink: 0;
}

.top-nav__logo-text {
  font-size: 16px;
  font-weight: 700;
  color: var(--shell-text-strong);
  letter-spacing: -0.01em;
}

.top-nav__context-tags {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-right: 8px;
  flex-shrink: 0;
}

.top-nav__context-tag {
  font-size: 10px;
  letter-spacing: 0.04em;
  padding: 2px 8px;
  border-radius: 999px;
  white-space: nowrap;
  border: 1px solid transparent;

  &--brand {
    background: var(--color-primary-50);
    color: var(--color-primary-700);
    border-color: var(--color-primary-100);
  }

  &--neutral {
    background: var(--color-neutral-100);
    color: var(--color-neutral-600);
    border-color: var(--color-neutral-200);
  }
}

.top-nav__dynamic-menu {
  display: flex;
  align-items: center;
  gap: 2px;
  flex: 1;
  min-width: 0;
}

.top-nav__menu-item {
  display: flex;
  align-items: center;
  gap: 5px;
  padding: 6px 14px;
  border-radius: var(--radius-md);
  font-size: 13px;
  font-weight: 500;
  color: var(--shell-text);
  cursor: pointer;
  transition: all var(--transition-fast);
  white-space: nowrap;
  user-select: none;

  &:hover {
    background: var(--shell-item-hover);
    color: var(--shell-text-strong);
  }

  /* 视觉设计 6.2：动态菜单选中为蓝字 + 底部指示条（区别于侧栏的浅蓝底胶囊选中） */
  &--active {
    background: transparent;
    color: var(--color-primary-500);
    font-weight: 600;
    position: relative;

    &::after {
      content: '';
      position: absolute;
      bottom: -10px;
      left: 50%;
      transform: translateX(-50%);
      width: 60%;
      height: 2px;
      background: var(--color-primary-500);
      border-radius: 1px;
    }
  }

  &--active:hover {
    background: var(--shell-item-active);
    color: var(--color-primary-500);
  }
}

.top-nav__menu-hint {
  font-size: 13px;
  color: var(--color-neutral-400);
}

.top-nav__icons {
  display: flex;
  align-items: center;
  gap: 2px;
  flex-shrink: 0;
}

.top-nav__icon-btn {
  display: flex;
  align-items: center;
  gap: 5px;
  padding: 6px 10px;
  border-radius: var(--radius-md);
  font-size: 12px;
  color: var(--shell-text);
  cursor: pointer;
  transition: all var(--transition-fast);
  white-space: nowrap;
  user-select: none;

  &:hover {
    color: var(--color-neutral-900);
    background: var(--shell-item-hover);
  }

  &--active {
    color: var(--color-primary-700);
    background: var(--shell-item-active);
    font-weight: 500;
  }
}

.top-nav__user {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 8px;
  border-radius: var(--radius-md);
  cursor: pointer;
  transition: background-color var(--transition-fast);

  &:hover {
    background: var(--shell-item-hover);
  }
}

.top-nav__username {
  font-size: 13px;
  font-weight: 500;
  color: var(--color-neutral-900);
  max-width: 80px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.top-nav :deep(.el-avatar) {
  background: var(--color-primary-500);
  color: #fff;
}

/* 方案B：主体整体一张悬浮白卡，四周 16px 页边距（视觉设计 6.1） */
.business-layout__content {
  flex: 1;
  overflow: auto;
  margin: var(--float-gap);
  padding: var(--page-pad);
  background: var(--color-neutral-0);
  border: 1px solid var(--shell-border);
  border-radius: var(--radius-xl);
  box-shadow: var(--shadow-float);

  /* 双栏页容器透明让位，由页内「模块侧栏卡 + 主内容卡」自行成形 */
  &--full {
    padding: 0;
    background: transparent;
    border: none;
    border-radius: 0;
    box-shadow: none;
  }

  /* 桌面版页面主体左右页边距归零，贴视口外缘去圆角/浮影（视觉设计 6.1） */
  &--desktop {
    margin-left: 0;
    margin-right: 0;
    border-radius: 0;
    box-shadow: none;
  }

  &--desktop.business-layout__content--full {
    :deep(.func-testing__sidebar),
    :deep(.api-testing__sidebar) {
      border-radius: 0 var(--radius-xl) var(--radius-xl) 0;
      box-shadow: none;
    }

    :deep(.func-testing__main),
    :deep(.api-testing__main) {
      border-radius: var(--radius-xl) 0 0 var(--radius-xl);
      box-shadow: none;
    }
  }
}
</style>
