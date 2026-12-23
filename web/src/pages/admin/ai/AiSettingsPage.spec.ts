import { describe, expect, it } from 'vitest'
import layoutSource from '@/layouts/AdminLayout.vue?raw'
import routerSource from '@/router/index.ts?raw'
import embeddingSource from './AiEmbeddingGroup.vue?raw'
import modelsSource from './AiModelsGroup.vue?raw'
import promptsSource from './AiPromptsGroup.vue?raw'
import runnerSource from './AiRunnerGroup.vue?raw'
import shellSource from './AiSettingsPage.vue?raw'
import usageSource from './AiUsageGroup.vue?raw'

describe('AI 配置中心 · 壳层（交互 2.1）', () => {
  it('总开关关闭二次确认，未就绪与默认模型可用性由状态驱动', () => {
    expect(shellSource).toContain('关闭后业务端 AI 入口将隐藏，历史任务与产物保留')
    expect(shellSource).toContain('AI 总开关已关闭')
    expect(shellSource).toContain('请先添加并启用模型')
    expect(shellSource).toContain(
      ':disabled="store.settings === null || store.enabledModels.length === 0"',
    )
  })

  it('重建引导条覆盖进行中 / 待发起 / 失败三态并复用 aiTask 轮询收口', () => {
    expect(shellSource).toContain('向量重建进行中')
    expect(shellSource).toContain('向量维度已变更，需全量重建')
    expect(shellSource).toContain('向量重建失败：')
    expect(shellSource).toContain('发起重建')
    expect(shellSource).toContain('aiTaskStore.startPolling(store.reindexTaskId)')
    expect(shellSource).toContain('shouldStopTaskDetailPolling(cached.status)')
    expect(shellSource).toContain("store.settleReindex(cached.terminateReason?.msg ?? '向量重建失败')")
    // 新状态机终态：closed 成功、aborted 失败；旧 succeeded / failed / cancelled 不再出现
    expect(shellSource).toContain("cached.status === 'closed'")
    expect(shellSource).not.toContain("cached.status === 'succeeded'")
    expect(shellSource).not.toContain("cached.status === 'failed'")
    expect(shellSource).not.toContain("cached.status === 'cancelled'")
    expect(shellSource).not.toContain('cached.error?.msg')
  })

  it('重建进度取执行快照 steps/maxSteps 与 plan 文案，不再依赖任务 progress/phase', () => {
    expect(shellSource).toContain('(steps / maxSteps) * 100')
    expect(shellSource).toContain('execution?.plan?.steps')
    expect(shellSource).not.toContain('cached.progress')
    expect(shellSource).not.toContain('cached.phase')
  })

  it('设置加载失败由页面捕获并可重试，首载完成前不渲染分组（防表单闪空值）', () => {
    expect(shellSource).toContain('v-if="store.settingsError"')
    expect(shellSource).toContain('@click="store.loadSettings()"')
    expect(shellSource).toContain('v-if="shellReady"')
  })

  it('五分组导航与子路由渲染路由出口', () => {
    for (const label of ['模型配置', '向量 API', '场景提示词', '执行端编排', '用量分析']) {
      expect(shellSource).toContain(label)
    }
    expect(shellSource).toContain('<router-view v-if="shellReady" />')
  })
})

describe('AI 配置中心 · 模型配置（交互 2.2）', () => {
  it('空态引导添加第一个模型，保存失败内联展示且保留输入', () => {
    expect(modelsSource).toContain('还没有模型配置，添加第一个模型')
    expect(modelsSource).toContain('保存失败')
    expect(modelsSource).toContain('formError.value = error instanceof Error && error.message')
  })

  it('添加入口在操作列表头以 link 按钮右对齐，表格上方不再设工具栏', () => {
    expect(modelsSource).toContain('<template #header>')
    expect(modelsSource).toContain('link type="primary" size="small" @click="openCreate"')
    expect(modelsSource).toContain('model-group__actions-head')
    expect(modelsSource).not.toContain('model-group__toolbar')
    // 列表头只留新增入口，不再显示「操作」标题
    expect(modelsSource).not.toContain('<span>操作</span>')
  })

  it('编辑空密钥不入载荷，避免空串覆盖既有密钥', () => {
    expect(modelsSource).toContain('if (form.apiKey.trim()) payload.apiKey = form.apiKey.trim()')
    expect(modelsSource).toContain('已配置（输入新值以替换）')
  })

  it('默认模型不可停用，连通性测试失败不阻塞且刷新列表', () => {
    expect(modelsSource).toContain('该模型为默认模型，请先切换默认再停用')
    expect(modelsSource).toContain(':loading="testingId === row.id"')
    expect(modelsSource).toContain('void store.loadModels()')
    expect(modelsSource).toContain('连接成功（')
  })

  it('列表能力列以对话 / 视觉 tag 展示，支撑识别 vision 模型', () => {
    expect(modelsSource).toContain('<el-table-column label="能力"')
    expect(modelsSource).toContain('capabilityLabel(cap)')
    expect(modelsSource).toContain('model-group__capabilities')
  })
})

describe('AI 配置中心 · 向量 API（交互 2.3 / 2.6）', () => {
  it('维度变更走危险确认，重建期间维度输入只读', () => {
    expect(embeddingSource).toContain('维度变更将使既有向量失效，需全量重建后方可继续检索')
    expect(embeddingSource).toContain('confirmButtonClass: \'el-button--danger\'')
    expect(embeddingSource).toContain(':disabled="dimensionsReadonly"')
    expect(embeddingSource).toContain('需全量重建完成前维度不可变更')
  })

  it('切换分组未保存编辑三选一拦截，保存失败留在当前分组', () => {
    expect(embeddingSource).toContain('onBeforeRouteLeave')
    expect(embeddingSource).toContain('保存后离开')
    expect(embeddingSource).toContain('放弃修改')
    expect(embeddingSource).toContain("return error !== 'close'")
    expect(embeddingSource).toContain('return await submit()')
  })

  it('首次保存密钥必填，已配置时空值不替换', () => {
    expect(embeddingSource).toContain('首次保存需填写密钥')
    expect(embeddingSource).toContain('if (form.apiKey.trim()) payload.apiKey = form.apiKey.trim()')
  })

  it('测试连接按当前表单值发起、不写 saveError，测试后刷新连通性', () => {
    expect(embeddingSource).toContain("import { testAiEmbedding } from '@/services/aiAdmin'")
    expect(embeddingSource).toContain('const payload: AiEmbeddingTestPayload = {')
    expect(embeddingSource).toContain('await testAiEmbedding(payload)')
    expect(embeddingSource).toContain('实测维度')
    expect(embeddingSource).toContain(':loading="testing" @click="runTest"')
    expect(embeddingSource).toContain('void store.loadEmbedding()')
    expect(embeddingSource).toContain('store.embedding.lastTest.success')
    // 操作行两端对齐：测试连接在前贴左，保存在后贴右
    expect(embeddingSource.indexOf('@click="runTest"')).toBeLessThan(
      embeddingSource.indexOf('@click="submit"'),
    )
    const actionsStyle = embeddingSource.slice(embeddingSource.indexOf('.embedding-group__actions'))
    expect(actionsStyle).toContain('justify-content: space-between')
    expect(actionsStyle).not.toContain('justify-content: flex-end')
  })
})

describe('AI 配置中心 · 场景提示词（交互 2.4）', () => {
  it('恢复默认二次确认，内容非空校验内联报错', () => {
    expect(promptsSource).toContain('恢复后自定义内容将丢失')
    expect(promptsSource).toContain('提示词内容不能为空')
    expect(promptsSource).toContain('saveError.value =')
  })

  it('切换分组复用缓存，可用变量悬浮说明并点击插入占位', () => {
    expect(promptsSource).toContain('if (store.prompts.length === 0) await load()')
    expect(promptsSource).toContain('insertVariable(variable.name)')
    expect(promptsSource).toContain('${variable.desc}${variable.required ? \'（必填）\' : \'（可选）\'}')
  })
})

describe('AI 配置中心 · 用量分析（交互 2.5 / 2.6）', () => {
  it('范围预设与自定义、四指标页签、四分组维度齐备', () => {
    for (const label of ['近 7 天', '近 30 天', '自定义']) {
      expect(usageSource).toContain(label)
    }
    expect(usageSource).toContain('调用次数')
    expect(usageSource).toContain('Tokens')
    expect(usageSource).toContain('耗时')
    expect(usageSource).toContain('成本')
    for (const group of ['按天', '按模型', '按场景', '按调用类型']) {
      expect(usageSource).toContain(group)
    }
  })

  it('各分组数据点下钻均映射到接口筛选参数（含 callType）', () => {
    expect(usageSource).toContain('filters.from = item.key')
    expect(usageSource).toContain('filters.to = item.key')
    expect(usageSource).toContain('filters.modelId = item.key')
    expect(usageSource).toContain('filters.scene = item.key')
    expect(usageSource).toContain('filters.callType = item.key')
    // 无任务调用（taskId 为 null）不可跳转详情
    expect(usageSource).toContain('if (!row.taskId) return')
  })

  it('下钻状态徽标取用量记录结果 success/failed，不套用任务状态机', () => {
    expect(usageSource).toContain("if (status === 'success') return { label: '成功'")
    expect(usageSource).toContain("if (status === 'failed') return { label: '失败'")
    expect(usageSource).not.toContain('aiTaskStatusMeta')
  })

  it('空区间给范围调整引导，echarts 按需注册', () => {
    expect(usageSource).toContain('所选范围暂无用量数据，可调整时间范围后重试')
    expect(usageSource).toContain('重置为近 30 天')
    expect(usageSource).toContain("import { BarChart, LineChart } from 'echarts/charts'")
    expect(usageSource).toContain("import { CanvasRenderer } from 'echarts/renderers'")
    expect(usageSource).toContain('请选择起止日期')
  })
})

describe('AI 配置中心 · 路由与侧栏高亮', () => {
  it('父路由挂菜单（AI 能力分组），子路由叶子声明 mode，未知分组重定向默认组', () => {
    expect(routerSource).toContain("path: 'ai'")
    expect(routerSource).toContain("section: 'AI 能力'")
    // 绝对路径是回归关键：相对 redirect 会按当前路由解析、漂出 /admin/ai 落到首页（见 router/index.spec.ts）
    expect(routerSource).toContain("{ path: ':pathMatch(.*)*', redirect: '/admin/ai/models' }")
    expect(routerSource).toContain("{ path: '', name: 'AdminAi', redirect: '/admin/ai/models' },")
    expect(routerSource).toContain("meta: { title: 'AI 配置 · 用量分析', mode: 'admin' }")
  })

  it('侧栏高亮取最长菜单路径前缀，子路由归属父菜单', () => {
    expect(layoutSource).toContain('current.startsWith(`${item.path}/`)')
    expect(layoutSource).toContain('item.path.length > matched.length')
  })
})

describe('AI 配置中心 · 执行端编排（交互 2.6）', () => {
  it('顶部状态条展示编排器 / 配置状态 / 编排服务 / 并发占用', () => {
    for (const text of ['当前编排器', '配置状态', '编排服务', '并发占用']) {
      expect(runnerSource).toContain(text)
    }
  })

  it('编排器切换、资源限制、时序清理、Docker / K8s 分节齐备', () => {
    expect(runnerSource).toContain('编排基础')
    expect(runnerSource).toContain('资源限制')
    expect(runnerSource).toContain('时序与清理')
    expect(runnerSource).toContain("form.orchestrator === 'docker'")
    expect(runnerSource).toContain('value="kubernetes"')
    expect(runnerSource).toContain('最大并发批次')
  })

  it('敏感字段只写不回显：占位提示、清除与必填校验', () => {
    expect(runnerSource).toContain('已配置（输入新值以替换）')
    expect(runnerSource).toContain('未配置（输入后加密保存）')
    expect(runnerSource).toContain('保存后清除')
    expect(runnerSource).toContain('clearSecrets')
    expect(runnerSource).toContain('启用 Docker TLS 后须配置 CA 证书、客户端证书与客户端私钥')
  })

  it('连接测试使用已保存配置只读探测，存在未保存修改时禁用', () => {
    expect(runnerSource).toContain('测试 Docker 连接')
    expect(runnerSource).toContain('测试 Kubernetes 连接')
    expect(runnerSource).toContain('存在未保存修改，保存后可测试')
    expect(runnerSource).toContain('使用已保存配置做只读探测，不修改配置')
  })

  it('签名密钥仅只读状态，不提供输入 / 替换 / 导出入口', () => {
    expect(runnerSource).toContain('任务令牌签名私钥（Ed25519）')
    expect(runnerSource).toContain('上传凭据签名私钥（Ed25519，与任务令牌密钥独立）')
    expect(runnerSource).toContain('保存后自动生成')
    expect(runnerSource).toContain('首次保存配置时由服务端自动生成并加密入库')
  })

  it('切换分组存在未保存编辑时离开前二次确认', () => {
    expect(runnerSource).toContain('onBeforeRouteLeave')
    expect(runnerSource).toContain('保存后离开')
    expect(runnerSource).toContain('放弃修改')
    expect(runnerSource).toContain("return error !== 'close'")
  })
})
