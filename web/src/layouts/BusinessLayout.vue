<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/stores/auth'
import { useNavStore } from '@/stores/nav'
import { isDesktopClient } from '@/utils/clientForm'
import ChangePasswordDialog from '@/components/common/ChangePasswordDialog.vue'
import AiAssistantEntry from '@/components/ai/assistant/AiAssistantEntry.vue'
import AiTaskIndicator from '@/components/ai/AiTaskIndicator.vue'
import { fetchMyWorkspaces, fetchProjects, setActiveWorkspacePreference } from '@/services/workspace'
import type { Project, WorkspaceItem } from '@/types'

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

const showWorkspaceManage = computed(
  () => (navStore.isWorkspaceMode || navStore.isProjectMode) && authStore.hasWorkspaceAccess,
)
const showSystemAdmin = computed(() => authStore.hasSystemPermission)

const isFullHeightPage = computed(
  () =>
    route.path.startsWith('/workspace/projects/functional-testing') ||
    route.path.startsWith('/workspace/projects/api-testing'),
)

const wsPopoverVisible = ref(false)
const projectPopoverVisible = ref(false)
const wsKeyword = ref('')
const projectKeyword = ref('')
const workspaces = ref<WorkspaceItem[]>([])
const projects = ref<Project[]>([])
const wsLoading = ref(false)
const projectLoading = ref(false)
const switchingWorkspaceId = ref<string | null>(null)
const switchingProjectId = ref<string | null>(null)

const filteredWorkspaces = computed(() => {
  const q = wsKeyword.value.trim().toLowerCase()
  if (!q) return workspaces.value
  return workspaces.value.filter((item) => item.name.toLowerCase().includes(q))
})

const filteredProjects = computed(() => {
  const q = projectKeyword.value.trim().toLowerCase()
  const list = projects.value.filter((item) => item.status === 'active')
  if (!q) return list
  return list.filter((item) => item.name.toLowerCase().includes(q))
})

async function loadWorkspaces(): Promise<void> {
  if (wsLoading.value) return
  wsLoading.value = true
  try {
    const page = await fetchMyWorkspaces({ pageNo: 1, pageSize: 50, scope: 'all' })
    workspaces.value = (page.list ?? []).filter((item) => item.status !== 'archived')
  } catch {
    workspaces.value = []
    ElMessage.error('加载工作空间失败')
  } finally {
    wsLoading.value = false
  }
}

async function loadProjects(): Promise<void> {
  if (!authStore.activeWorkspaceId || projectLoading.value) return
  projectLoading.value = true
  try {
    const page = await fetchProjects({ pageNo: 1, pageSize: 100, status: 'active' })
    projects.value = page.list ?? []
  } catch {
    projects.value = []
    ElMessage.error('加载项目失败')
  } finally {
    projectLoading.value = false
  }
}

watch(wsPopoverVisible, (visible) => {
  if (visible) {
    wsKeyword.value = ''
    void loadWorkspaces()
  }
})

watch(projectPopoverVisible, (visible) => {
  if (visible) {
    projectKeyword.value = ''
    void loadProjects()
  }
})

async function selectWorkspace(workspace: WorkspaceItem): Promise<void> {
  if (switchingWorkspaceId.value) return
  if (workspace.status === 'archived') return
  if (workspace.id === authStore.activeWorkspaceId) {
    wsPopoverVisible.value = false
    return
  }
  switchingWorkspaceId.value = workspace.id
  try {
    await setActiveWorkspacePreference(workspace.id)
    authStore.setActiveWorkspace({
      id: workspace.id,
      name: workspace.name,
      workspaceRole: workspace.workspaceRole,
    })
    wsPopoverVisible.value = false
    if (workspace.defaultProjectId) {
      authStore.setActiveProject(workspace.defaultProjectId, workspace.defaultProjectName)
      await router.push({ name: 'ProjectDashboard' })
    } else {
      authStore.setActiveProject(null)
      await router.push({ name: 'WorkspaceProjects' })
    }
  } catch {
    ElMessage.error('切换工作空间失败')
  } finally {
    switchingWorkspaceId.value = null
  }
}

async function selectProject(project: Project): Promise<void> {
  if (switchingProjectId.value || project.status !== 'active') return
  if (project.id === authStore.activeProjectId) {
    projectPopoverVisible.value = false
    return
  }
  switchingProjectId.value = project.id
  try {
    authStore.setActiveProject(project.id, project.name)
    projectPopoverVisible.value = false
    await router.push({ name: 'ProjectDashboard' })
  } finally {
    switchingProjectId.value = null
  }
}

function handleDynamicMenuClick(path: string) {
  router.push(path)
}

function goHome() {
  if (navStore.isProjectMode) {
    router.push({ name: 'ProjectDashboard' })
  } else {
    router.push({ name: 'Workspaces' })
  }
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

function goWorkspaceList() {
  wsPopoverVisible.value = false
  router.push({ name: 'Workspaces' })
}

function goProjectList() {
  projectPopoverVisible.value = false
  router.push({ name: 'WorkspaceProjects' })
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

      <div class="top-nav__divider" />

      <div class="top-nav__context" aria-label="上下文切换">
        <template v-if="!authStore.activeWorkspace?.name">
          <el-popover
            v-model:visible="wsPopoverVisible"
            placement="bottom-start"
            :width="300"
            trigger="click"
            popper-class="ctx-popover"
          >
            <template #reference>
              <button type="button" class="ctx-trigger ctx-trigger--cta">
                <el-icon><FolderOpened /></el-icon>
                <span>选择工作空间</span>
                <el-icon class="ctx-trigger__chev"><ArrowDown /></el-icon>
              </button>
            </template>
            <div class="ctx-panel">
              <el-input v-model="wsKeyword" size="small" placeholder="搜索工作空间" clearable />
              <div class="ctx-panel__group">可进入的空间</div>
              <div v-loading="wsLoading" class="ctx-panel__list">
                <button
                  v-for="item in filteredWorkspaces"
                  :key="item.id"
                  type="button"
                  class="ctx-item"
                  @click="selectWorkspace(item)"
                >
                  <el-icon class="ctx-item__icon"><OfficeBuilding /></el-icon>
                  <span class="ctx-item__name">{{ item.name }}</span>
                </button>
                <div v-if="!wsLoading && !filteredWorkspaces.length" class="ctx-panel__empty">暂无可用空间</div>
              </div>
              <div class="ctx-panel__footer">
                <button type="button" class="ctx-panel__footer-link" @click="goWorkspaceList">
                  <el-icon><FolderOpened /></el-icon><span>查看全部空间</span>
                </button>
              </div>
            </div>
          </el-popover>
        </template>

        <template v-else>
          <el-popover
            v-model:visible="wsPopoverVisible"
            placement="bottom-start"
            :width="300"
            trigger="click"
            popper-class="ctx-popover"
          >
            <template #reference>
              <button type="button" class="ctx-trigger">
                <span class="ctx-trigger__kind">空间</span>
                <span class="ctx-trigger__label">{{ authStore.activeWorkspace?.name }}</span>
                <el-icon class="ctx-trigger__chev"><ArrowDown /></el-icon>
              </button>
            </template>
            <div class="ctx-panel">
              <el-input v-model="wsKeyword" size="small" placeholder="搜索工作空间" clearable />
              <div class="ctx-panel__group">我参与的空间</div>
              <div v-loading="wsLoading" class="ctx-panel__list">
                <button
                  v-for="item in filteredWorkspaces"
                  :key="item.id"
                  type="button"
                  class="ctx-item"
                  :class="{ 'is-current': item.id === authStore.activeWorkspaceId }"
                  :disabled="switchingWorkspaceId === item.id"
                  @click="selectWorkspace(item)"
                >
                  <el-icon class="ctx-item__icon"><OfficeBuilding /></el-icon>
                  <span class="ctx-item__name">{{ item.name }}</span>
                  <el-icon v-if="item.id === authStore.activeWorkspaceId" class="ctx-item__check"><Check /></el-icon>
                </button>
                <div v-if="!wsLoading && !filteredWorkspaces.length" class="ctx-panel__empty">无匹配空间</div>
              </div>
              <div class="ctx-panel__footer">
                <button type="button" class="ctx-panel__footer-link" @click="goWorkspaceList">
                  <el-icon><FolderOpened /></el-icon><span>查看全部空间</span>
                </button>
              </div>
            </div>
          </el-popover>

          <template v-if="navStore.isProjectMode">
            <span class="ctx-sep">/</span>
            <el-popover
              v-model:visible="projectPopoverVisible"
              placement="bottom-start"
              :width="300"
              trigger="click"
              popper-class="ctx-popover"
            >
              <template #reference>
                <button type="button" class="ctx-trigger">
                  <span class="ctx-trigger__kind">项目</span>
                  <span class="ctx-trigger__label">{{ authStore.activeProjectName || '选择项目' }}</span>
                  <el-icon class="ctx-trigger__chev"><ArrowDown /></el-icon>
                </button>
              </template>
              <div class="ctx-panel">
                <el-input v-model="projectKeyword" size="small" placeholder="搜索项目" clearable />
                <div class="ctx-panel__group">当前空间下的项目</div>
                <div v-loading="projectLoading" class="ctx-panel__list">
                  <button
                    v-for="item in filteredProjects"
                    :key="item.id"
                    type="button"
                    class="ctx-item"
                    :class="{ 'is-current': item.id === authStore.activeProjectId }"
                    :disabled="switchingProjectId === item.id"
                    @click="selectProject(item)"
                  >
                    <el-icon class="ctx-item__icon"><Folder /></el-icon>
                    <span class="ctx-item__name">{{ item.name }}</span>
                    <el-icon v-if="item.id === authStore.activeProjectId" class="ctx-item__check"><Check /></el-icon>
                  </button>
                  <div v-if="!projectLoading && !filteredProjects.length" class="ctx-panel__empty">无匹配项目</div>
                </div>
                <div class="ctx-panel__footer">
                  <button type="button" class="ctx-panel__footer-link" @click="goProjectList">
                    <el-icon><Menu /></el-icon><span>查看项目列表</span>
                  </button>
                </div>
              </div>
            </el-popover>
          </template>
        </template>
      </div>

      <nav class="top-nav__dynamic-menu" aria-label="主导航">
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
      </nav>

      <div class="top-nav__icons">
        <AiTaskIndicator />

        <el-tooltip v-if="showWorkspaceManage" content="空间管理" placement="bottom" :show-after="300">
          <button type="button" class="top-nav__icon-btn top-nav__icon-btn--icon-only" aria-label="空间管理" @click="goWorkspaceManage">
            <el-icon><Grid /></el-icon>
          </button>
        </el-tooltip>

        <el-tooltip v-if="showSystemAdmin" content="系统管理" placement="bottom" :show-after="300">
          <button type="button" class="top-nav__icon-btn top-nav__icon-btn--icon-only" aria-label="系统管理" @click="goSystemAdmin">
            <el-icon><Setting /></el-icon>
          </button>
        </el-tooltip>

        <el-divider direction="vertical" />

        <el-dropdown trigger="click" @command="handleUserCommand">
          <div class="top-nav__user">
            <el-avatar :size="30" :src="authStore.avatarUrl || undefined">
              {{ authStore.avatarChar }}
            </el-avatar>
            <span class="top-nav__username">{{ authStore.displayName }}</span>
            <el-icon class="top-nav__user-arrow"><ArrowDown /></el-icon>
          </div>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="settings">
                <el-icon><User /></el-icon>个人设置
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
  margin-right: 4px;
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

.top-nav__divider {
  width: 1px;
  height: 18px;
  background: var(--color-neutral-200);
  flex-shrink: 0;
  margin: 0 4px;
}

.top-nav__context {
  display: flex;
  align-items: center;
  gap: 2px;
  flex-shrink: 0;
  min-width: 0;
}

.ctx-trigger {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 220px;
  padding: 6px 10px;
  border-radius: 8px;
  border: 1px solid transparent;
  background: transparent;
  color: var(--color-neutral-800);
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  transition: all var(--transition-fast);
  white-space: nowrap;
  font-family: inherit;

  &:hover {
    background: var(--shell-item-hover);
    color: var(--shell-text-strong);
  }

  &--cta {
    border: 1px dashed var(--color-primary-300);
    background: var(--color-primary-50);
    color: var(--color-primary-600);
    font-weight: 500;
  }

  &--cta:hover {
    background: #e8f1ff;
    border-color: var(--color-primary-400);
  }
}

.ctx-trigger__kind {
  font-size: 11px;
  font-weight: 500;
  color: var(--color-neutral-400);
  margin-right: 2px;
  flex-shrink: 0;
}

.ctx-trigger__label {
  overflow: hidden;
  text-overflow: ellipsis;
}

.ctx-trigger__chev {
  font-size: 12px;
  color: var(--color-neutral-400);
  flex-shrink: 0;
}

.ctx-sep {
  color: var(--color-neutral-300);
  font-size: 14px;
  padding: 0 2px;
  flex-shrink: 0;
  user-select: none;
}

.ctx-panel__group {
  padding: 10px 4px 4px;
  font-size: 11px;
  font-weight: 600;
  color: var(--color-neutral-400);
}

.ctx-panel__list {
  max-height: 280px;
  overflow: auto;
  margin-top: 6px;
}

.ctx-panel__empty {
  padding: 16px 8px;
  font-size: 12px;
  color: var(--color-neutral-400);
  text-align: center;
}

.ctx-item {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 9px 10px;
  border-radius: 8px;
  border: 0;
  background: transparent;
  font-size: 13px;
  color: var(--color-neutral-700);
  cursor: pointer;
  transition: all var(--transition-fast);
  text-align: left;
  font-family: inherit;

  &:hover {
    background: var(--color-neutral-50);
    color: var(--shell-text-strong);
  }

  &.is-current {
    background: var(--color-primary-50);
    color: var(--color-primary-700);
    font-weight: 500;
  }

  &:disabled {
    opacity: 0.7;
    cursor: default;
  }
}

.ctx-item__icon {
  color: var(--color-neutral-400);
  flex-shrink: 0;
}

.ctx-item.is-current .ctx-item__icon,
.ctx-item__check {
  color: var(--color-primary-500);
}

.ctx-item__name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ctx-panel__footer {
  margin-top: 6px;
  padding-top: 6px;
  border-top: 1px solid var(--color-neutral-100);
}

.ctx-panel__footer-link {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  border-radius: 8px;
  border: 0;
  background: transparent;
  font-size: 12px;
  color: var(--color-neutral-600);
  cursor: pointer;
  font-family: inherit;

  &:hover {
    background: var(--color-neutral-50);
    color: var(--shell-text-strong);
  }
}

.top-nav__dynamic-menu {
  display: flex;
  align-items: center;
  gap: 2px;
  flex: 1;
  min-width: 0;
  margin-left: 10px;
  overflow-x: auto;
  overflow-y: hidden;

  &::-webkit-scrollbar {
    display: none;
  }
}

.top-nav__menu-item {
  position: relative;
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 8px 12px;
  border-radius: var(--radius-md);
  font-size: 13px;
  font-weight: 500;
  color: var(--shell-text);
  cursor: pointer;
  transition: all var(--transition-fast);
  white-space: nowrap;
  user-select: none;
  flex-shrink: 0;

  &:hover {
    color: var(--shell-text-strong);
    background: var(--shell-item-hover);
  }

  &--active {
    color: var(--color-primary-500);
    font-weight: 600;
  }

  &--active::after {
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
  border: 0;
  background: transparent;
  font-family: inherit;

  &:hover {
    color: var(--color-neutral-900);
    background: var(--shell-item-hover);
  }

  &--active {
    color: var(--color-primary-700);
    background: var(--shell-item-active);
    font-weight: 500;
  }

  &--icon-only {
    padding: 7px 11px;
    min-width: 34px;
    justify-content: center;
  }
}

.top-nav__user {
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  padding: 4px 8px;
  border-radius: var(--radius-md);
  transition: background-color var(--transition-fast);

  &:hover {
    background: var(--shell-item-hover);
  }
}

.top-nav__username {
  font-size: 13px;
  font-weight: 500;
  color: var(--color-neutral-900);
  max-width: 100px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.top-nav__user-arrow {
  font-size: 12px;
  color: var(--color-neutral-400);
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

@media (max-width: 1100px) {
  .top-nav__username {
    display: none;
  }
}
</style>
