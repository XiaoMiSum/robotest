import { createRouter, createWebHistory, type RouteRecordRaw } from 'vue-router'
import { getAccessToken } from '@/services'
import { useAuthStore } from '@/stores/auth'
import type { NavMode } from '@/types'

declare module 'vue-router' {
  interface RouteMeta {
    public?: boolean
    /** 公开页无论是否持有会话令牌都展示：邀请加入页须在有效/过期会话下均可访问，不被弹去首页或登录页 */
    alwaysPublic?: boolean
    requiresAuth?: boolean
    requiresAdmin?: boolean
    title?: string
    /** 顶栏导航模式；nav store 从当前路由派生 currentMode，命令式 setMode 会造成双真相源 */
    mode?: NavMode
    /** 菜单项：缺省即页面不进任何菜单（详情/创建等页面），路由表就是菜单注册表 */
    menu?: {
      label: string
      icon: string
      /** 排序权重（小者靠前），不依赖路由注册顺序 */
      order: number
      /** 分组标题（管理端侧边栏）；缺省 = 置顶不分组 */
      section?: string
      /** 持该权限码才展示 */
      permission?: string
      /** 持任一权限码即展示 */
      permissionAny?: string[]
    }
  }
}

const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/pages/auth/LoginPage.vue'),
    meta: { public: true, title: '登录' },
  },
  {
    path: '/init',
    name: 'Init',
    component: () => import('@/pages/auth/InitPage.vue'),
    meta: { public: true, title: '初始化' },
  },
  {
    path: '/join',
    name: 'Join',
    component: () => import('@/pages/workspace/JoinPage.vue'),
    meta: { public: true, alwaysPublic: true, title: '加入空间' },
  },
  // === Public report share page ===
  {
    path: '/share/api-report/:id',
    name: 'ShareReport',
    component: () => import('@/pages/project/api-testing/report/ShareReportPage.vue'),
    meta: { public: true, title: '测试报告' },
  },
  // === Admin routes ===
  {
    path: '/admin',
    component: () => import('@/layouts/AdminLayout.vue'),
    meta: { requiresAuth: true, requiresAdmin: true },
    children: [
      { path: '', redirect: '/admin/dashboard' },
      {
        path: 'dashboard',
        name: 'AdminDashboard',
        component: () => import('@/pages/admin/DashboardPage.vue'),
        meta: { title: '数据概览', mode: 'admin', menu: { label: '数据概览', icon: 'Odometer', order: 1 } },
      },
      {
        path: 'users',
        name: 'AdminUsers',
        component: () => import('@/pages/admin/UserListPage.vue'),
        meta: {
          title: '用户管理',
          mode: 'admin',
          menu: { label: '用户管理', icon: 'User', order: 10, section: '组织与权限', permission: 'user:view' },
        },
      },
      {
        path: 'users/create',
        name: 'AdminUserCreate',
        component: () => import('@/pages/admin/UserFormPage.vue'),
        meta: { title: '新建用户', mode: 'admin' },
      },
      {
        path: 'users/:id',
        name: 'AdminUserEdit',
        component: () => import('@/pages/admin/UserFormPage.vue'),
        meta: { title: '编辑用户', mode: 'admin' },
      },
      {
        path: 'workspaces',
        name: 'AdminWorkspaces',
        component: () => import('@/pages/admin/WorkspaceListPage.vue'),
        meta: {
          title: '工作空间管理',
          mode: 'admin',
          menu: { label: '空间管理', icon: 'OfficeBuilding', order: 30, section: '组织与权限', permission: 'workspace:view' },
        },
      },
      {
        path: 'workspaces/:id',
        name: 'AdminWorkspaceDetail',
        component: () => import('@/pages/admin/WorkspaceDetailPage.vue'),
        meta: { title: '工作空间详情', mode: 'admin' },
      },
      {
        path: 'roles',
        name: 'AdminRoles',
        component: () => import('@/pages/admin/RolePage.vue'),
        meta: {
          title: '角色管理',
          mode: 'admin',
          menu: { label: '角色管理', icon: 'Key', order: 20, section: '组织与权限', permission: 'role:view' },
        },
      },
      // AI 配置中心：父壳层（页头全局项 + 分组导航），子路由渲染当前分组（交互 2.1）
      {
        path: 'ai',
        component: () => import('@/pages/admin/ai/AiSettingsPage.vue'),
        meta: {
          title: 'AI 配置',
          mode: 'admin',
          menu: { label: 'AI 配置', icon: 'Setting', order: 40, section: 'AI 能力' },
        },
        children: [
          // redirect 必须用绝对路径：vue-router 的字符串 redirect 按“当前路由”解析，
          // 相对路径会漂移出 /admin/ai 前缀并落入全局兜底重定向到首页
          { path: '', name: 'AdminAi', redirect: '/admin/ai/models' },
          {
            path: 'models',
            name: 'AdminAiModels',
            component: () => import('@/pages/admin/ai/AiModelsGroup.vue'),
            meta: { title: 'AI 配置 · 模型配置', mode: 'admin' },
          },
          {
            path: 'embedding',
            name: 'AdminAiEmbedding',
            component: () => import('@/pages/admin/ai/AiEmbeddingGroup.vue'),
            meta: { title: 'AI 配置 · 向量 API', mode: 'admin' },
          },
          {
            path: 'prompts',
            name: 'AdminAiPrompts',
            component: () => import('@/pages/admin/ai/AiPromptsGroup.vue'),
            meta: { title: 'AI 配置 · 场景提示词', mode: 'admin' },
          },
          {
            path: 'runner',
            name: 'AdminAiRunner',
            component: () => import('@/pages/admin/ai/AiRunnerGroup.vue'),
            meta: { title: 'AI 配置 · 执行端编排', mode: 'admin' },
          },
          {
            path: 'usage',
            name: 'AdminAiUsage',
            component: () => import('@/pages/admin/ai/AiUsageGroup.vue'),
            meta: { title: 'AI 配置 · 用量分析', mode: 'admin' },
          },
          // 分组直达不存在的路径 → 重定向默认分组（交互 2.6）；同上必须用绝对路径
          { path: ':pathMatch(.*)*', redirect: '/admin/ai/models' },
        ],
      },
      {
        path: 'files',
        name: 'AdminFiles',
        component: () => import('@/pages/admin/FileListPage.vue'),
        meta: {
          title: '文件管理',
          mode: 'admin',
          menu: {
            label: '文件管理',
            icon: 'FolderOpened',
            order: 50,
            section: '系统维护',
            permission: 'file:view',
          },
        },
      },
      {
        path: 'storage',
        name: 'AdminStorage',
        component: () => import('@/pages/admin/StorageConfigPage.vue'),
        meta: {
          title: '存储配置',
          mode: 'admin',
          menu: {
            label: '存储配置',
            icon: 'Coin',
            order: 51,
            section: '系统维护',
            permission: 'file:view',
          },
        },
      },
    ],
  },
  // === Business routes ===
  {
    path: '/',
    component: () => import('@/layouts/BusinessLayout.vue'),
    meta: { requiresAuth: true },
    children: [
      { path: '', redirect: '/workspaces' },
      // My workspaces
      {
        path: 'workspaces',
        name: 'Workspaces',
        component: () => import('@/pages/workspace/WorkspaceListPage.vue'),
        meta: { title: '我的空间', mode: 'none' },
      },
      {
        // 个人设置壳层：不携带工作空间/项目上下文，执行端页签由桌面桥存在性控制（交互 07 §2.7）
        path: 'settings',
        name: 'PersonalSettings',
        component: () => import('@/pages/settings/PersonalSettingsPage.vue'),
        meta: { title: '个人设置', mode: 'none' },
      },
      // Workspace context
      {
        path: 'workspace/:workspaceId',
        name: 'WorkspaceInfo',
        component: () => import('@/pages/workspace/WorkspaceInfoPage.vue'),
        meta: {
          title: '空间信息',
          mode: 'workspace',
          menu: { label: '空间信息', icon: 'InfoFilled', order: 10, permission: 'ws-info:view' },
        },
      },
      {
        path: 'workspace/members',
        name: 'WorkspaceMembers',
        component: () => import('@/pages/workspace/MemberListPage.vue'),
        meta: {
          title: '成员管理',
          mode: 'workspace',
          menu: { label: '成员管理', icon: 'UserFilled', order: 20, permission: 'ws-member:view' },
        },
      },
      {
        path: 'workspace/projects',
        name: 'WorkspaceProjects',
        component: () => import('@/pages/workspace/ProjectListPage.vue'),
        meta: {
          title: '项目列表',
          mode: 'workspace',
          menu: { label: '项目列表', icon: 'Folder', order: 30, permission: 'project:view' },
        },
      },
      // Project workspace routes
      {
        path: 'workspace/projects/dashboard',
        name: 'ProjectDashboard',
        component: () => import('@/pages/project/DashboardPage.vue'),
        meta: { title: '项目工作台', mode: 'project' },
      },
      {
        path: 'workspace/projects/functional-testing',
        name: 'FunctionalTesting',
        component: () => import('@/pages/project/functional-testing/FunctionalTestingPage.vue'),
        meta: {
          title: '功能测试',
          mode: 'project',
          menu: { label: '功能测试', icon: 'Monitor', order: 10 },
        },
      },
      {
        path: 'workspace/projects/reviews',
        name: 'ReviewList',
        component: () => import('@/pages/project/functional-testing/ReviewListPage.vue'),
        meta: { title: '测试评审', mode: 'project' },
      },
      {
        path: 'workspace/projects/reviews/:reviewId',
        name: 'ReviewDetail',
        component: () => import('@/pages/project/functional-testing/ReviewDetailPage.vue'),
        meta: { title: '评审详情', mode: 'project' },
      },
      {
        path: 'workspace/projects/plans',
        name: 'PlanList',
        component: () => import('@/pages/project/functional-testing/PlanListPage.vue'),
        meta: { title: '测试计划', mode: 'project' },
      },
      {
        path: 'workspace/projects/plans/:planId',
        name: 'PlanDetail',
        component: () => import('@/pages/project/functional-testing/PlanDetailPage.vue'),
        meta: { title: '计划详情', mode: 'project' },
      },
      {
        path: 'workspace/projects/api-testing',
        name: 'ApiTesting',
        component: () => import('@/pages/project/api-testing/ApiTestingPage.vue'),
        meta: {
          title: '接口测试',
          mode: 'project',
          menu: { label: '接口测试', icon: 'Connection', order: 30 },
        },
      },
      {
        // 旧独立编辑路由：接口定义编辑器已内联于接口管理 Tab（?tab=interfaces&interfaceId= 或 &action=create），此处保持旧链接可用
        path: 'workspace/projects/interfaces/:interfaceId',
        name: 'InterfaceEditor',
        meta: { mode: 'project' },
        redirect: (to) => ({
          path: '/workspace/projects/api-testing',
          query:
            to.params.interfaceId === 'new'
              ? { tab: 'interfaces', action: 'create' }
              : { tab: 'interfaces', interfaceId: to.params.interfaceId as string },
        }),
      },
      {
        // 旧需求管理壳层路径重定向：需求列表已并入功能测试侧栏首位（交互 06 §1）
        path: 'workspace/projects/requirements',
        redirect: { path: '/workspace/projects/functional-testing', query: { tab: 'requirements' } },
      },
      {
        // 不入菜单：由需求列表工具栏「新建需求」进入（交互 06 §2.5）；须先于 :requirementId 注册
        path: 'workspace/projects/requirements/create',
        name: 'RequirementCreate',
        component: () => import('@/pages/project/requirement/RequirementCreatePage.vue'),
        meta: { title: '新建需求', mode: 'project' },
      },
      {
        // 不入菜单：需求导入提交后进入导入结果审核（交互 06 §2.3）；须先于 :requirementId 注册
        path: 'workspace/projects/requirements/import-review/:taskId',
        name: 'RequirementImportReview',
        component: () => import('@/pages/project/requirement/RequirementImportReviewPage.vue'),
        meta: { title: '导入结果审核', mode: 'project' },
      },
      {
        // 不入菜单：需求列表「导入历史」下钻（交互 06 §2.6）；独立过程页，保留页面级容器、不嵌功能测试侧栏
        path: 'workspace/projects/requirements/import-history',
        name: 'RequirementImportHistory',
        component: () => import('@/pages/project/requirement/RequirementImportHistoryPage.vue'),
        meta: { title: '导入历史', mode: 'project' },
      },
      {
        path: 'workspace/projects/requirements/:requirementId',
        name: 'RequirementDetail',
        component: () => import('@/pages/project/requirement/RequirementDetailPage.vue'),
        meta: { title: '需求详情', mode: 'project' },
      },
      {
        // 任务中心不占顶部菜单，由各能力页任务入口下钻（交互 07 §1）
        path: 'workspace/projects/ai/tasks',
        name: 'AiTaskCenter',
        component: () => import('@/pages/project/ai/AiTaskCenterPage.vue'),
        meta: { title: 'AI 任务中心', mode: 'project' },
      },
      {
        path: 'workspace/projects/ai/tasks/:taskId',
        name: 'AiTaskDetail',
        component: () => import('@/pages/project/ai/AiTaskDetailPage.vue'),
        meta: { title: 'AI 任务详情', mode: 'project' },
      },
      {
        path: 'workspace/projects/bugs',
        name: 'BugList',
        component: () => import('@/pages/project/bug/BugListPage.vue'),
        meta: {
          title: '缺陷管理',
          mode: 'project',
          menu: { label: '缺陷管理', icon: 'Warning', order: 20 },
        },
      },
      {
        path: 'workspace/projects/bugs/create',
        name: 'BugCreate',
        component: () => import('@/pages/project/bug/BugCreatePage.vue'),
        meta: { title: '提交缺陷', mode: 'project' },
      },
      {
        path: 'workspace/projects/bugs/:bugId',
        name: 'BugDetail',
        component: () => import('@/pages/project/bug/BugDetailPage.vue'),
        meta: { title: '缺陷详情', mode: 'project' },
      },
    ],
  },
  // Catch-all redirect
  { path: '/:pathMatch(.*)*', redirect: '/' },
]

const router = createRouter({
  history: createWebHistory(),
  routes,
})

// Navigation guard: authentication + admin check
router.beforeEach(async (to, _from, next) => {
  const token = getAccessToken()

  // Public routes (login, invitation join page, etc.)
  if (to.meta.public) {
    // 持令牌访问公开页默认跳首页；alwaysPublic 页例外——过期会话若被弹去受保护页，
    // 会因接口 401 → 刷新失败最终落到登录页，导致邀请加入页实质上需要登录
    if (token && !to.meta.alwaysPublic) {
      next({ path: '/' })
    } else {
      next()
    }
    return
  }

  // Protected routes: only routes that explicitly declare requiresAuth need a token
  if (to.meta.requiresAuth && !token) {
    next({ path: '/login', query: { redirect: to.fullPath } })
    return
  }

  // Admin routes: 校验系统管理员身份；刷新后权限列表尚未从远端加载，
  // 先等待 loadPermissions 完成再判定，避免管理员刷新 /admin 被误重定向
  if (to.meta.requiresAdmin) {
    const authStore = useAuthStore()
    if (authStore.permissions.length === 0) {
      await authStore.loadPermissions()
    }
    if (!authStore.hasSystemRole && !authStore.hasSystemPermission) {
      next({ path: '/' })
      return
    }
  }

  next()
})

router.afterEach((to) => {
  document.title = to.meta.title ? `${to.meta.title} - RoboTest` : 'RoboTest'
})

export default router
