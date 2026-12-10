# 软件测试平台——缺陷管理

**文档版本**：V1.0
**日期**：2026-10-10
**状态**：已发布

---

## 1. 缺陷管理接口

缺陷管理接口免 RBAC 权限码校验，统一校验登录状态、活动上下文与当前项目成员身份；状态机、处理人成员资格等业务约束按各接口执行。

### 1.1 缺陷列表

- **路径**：`GET /api/project/bugs`

- **参数**：

| 参数         | 类型     | 必填  | 说明                                    |
| ---------- | ------ | --- | ------------------------------------- |
| status     | string | 否   | 状态筛选（active/resolved/rejected/closed） |
| severity   | string | 否   | 严重等级筛选                                |
| priority   | string | 否   | 优先级筛选                                 |
| bugType    | string | 否   | 缺陷类型                                  |
| assigneeId | UUID   | 否   | 按处理人筛选                                |
| reporterId | UUID   | 否   | 按报告人（由我创建）筛选                          |
| resolvedBy | UUID   | 否   | 按解决人筛选                                |
| closedBy   | UUID   | 否   | 按关闭人筛选                                |
| keyword    | string | 否   | 关键词搜索：支持 UUID **前缀/后缀**匹配与标题 **包含** 匹配 |
| pageNo     | number | 否   | 页码，从 1 开始，默认 1 |
| pageSize   | number | 否   | 每页数量，默认 20，最大 100 |

- **取值枚举**（筛选、创建与详情表单共用）：

| 枚举 | 取值（中文标签） |
| --- | --- |
| status | `active` 激活、`resolved` 已修复、`rejected` 已拒绝、`closed` 已关闭 |
| severity | `fatal` 致命、`serious` 严重、`general` 一般、`minor` 轻微 |
| priority | `high` 高、`medium` 中、`low` 低 |
| bugType | `code_error` 代码错误、`ui_improvement` 界面优化、`design_defect` 设计缺陷、`configuration` 配置相关、`installation` 安装部署、`security` 安全相关、`performance` 性能问题、`standard_spec` 标准规范、`other` 其他 |
| resolution | `fixed` 已解决、`by_design` 设计如此、`duplicate` 重复缺陷、`external` 外部原因、`cannot_reproduce` 无法重现、`deferred` 延期处理、`wont_fix` 不予解决 |

- **响应**（分页结构 `list` + `total`）：

  ```json
  {
  "list": [
    {
      "id": "3fa85f64-5717-4562-b3fc-2c963f66afa6",
      "title": "登录页面崩溃",
      "severity": "fatal",
      "priority": "high",
      "status": "active",
      "bugType": "code_error",
      "confirmed": true,
      "resolution": null,
      "dueDate": "2026-07-20",
      "reporter": { "id": "7c9e6679-7425-40de-944b-e07fc1f90ae7", "name": "张三" },
      "assignee": { "id": "1f0c1a2e-8f1e-4f2f-9a1c-6c3d5b7a9e01", "name": "李四" },
      "resolvedBy": null,
      "resolvedAt": null,
      "rejectedBy": null,
      "closedBy": null,
      "closedAt": null,
      "createdAt": "2026-07-06T10:00:00Z"
    }
  ],
  "total": 20
  }
  ```

  示例仅列核心字段，实际还返回 `projectId`、`reproSteps`、`moduleId`、`keywords`、`reopenCount`、`lastReopenedAt`、`duplicateOfBugId`、`relatedCaseId`、`relatedPlanId`、`updatedAt` 等。

- **列表列**：ID（缩略展示，前 4 位 + `...` + 后 4 位）、标题（按实际列宽单行省略，悬停或键盘聚焦显示全文，点击进入详情）、类型、严重等级、优先级、状态（`confirmed=true` 时追加「已确认」标记）、创建人、处理人、解决人、解决时间、解决方案、关闭时间、创建时间、操作；时间列格式统一为 `MM-dd HH:mm`，空值显示 `-`。

### 1.2 创建缺陷

- **路径**：`POST /api/project/bugs`

- **请求体**：
  
  ```json
  {
  "title": "登录页面崩溃",
  "severity": "fatal",
  "priority": "high",
  "bugType": "code_error",
  "reproSteps": "1. 打开登录页\n2. 点击登录按钮\n3. 页面白屏",
  "moduleId": "<uuid>",
  "keywords": "登录 白屏",
  "dueDate": "2026-07-20",
  "assigneeId": "1f0c1a2e-8f1e-4f2f-9a1c-6c3d5b7a9e01",
  "relatedCaseId": "b2f1c0d4-9a3e-4a1b-8c7d-2e5f6a7b8c9d",
  "relatedPlanId": "5d1e2f3a-4b5c-4d6e-8f7a-1b2c3d4e5f60"
  }
  ```

- **处理**：发现人默认为当前用户，状态初始为 active；bugType 必填且限枚举值；assigneeId 必填且校验为当前工作空间成员；moduleId 非空时校验属于当前项目的 test_case_module；reproSteps 以 Markdown 原文存储，正文内嵌图片以本站稳定内容引用 `/api/files/{id}/content` 形式存在于原文中（文件管理详设 3.4），后端不解析、不校验图片引用；写入 bug_log。

- **响应**：201，`data` 为新缺陷 ID（前端随后据此逐个上传创建时选择的附件）。

### 1.3 更新缺陷

- **路径**：`PUT /api/project/bugs/:id`
- **请求体**：可更新 title、severity、priority、bugType、reproSteps、moduleId、keywords、dueDate、assigneeId、relatedCaseId、relatedPlanId（status 不可通过本接口修改，须走 1.6 变更缺陷状态）。
- **处理**：缺陷已关闭（closed）时拒绝编辑（错误码 1000012019），须先激活；修改 assigneeId 时校验其为当前工作空间成员；关联字段采用三态语义：null=不修改、空串=清空、UUID 串=更新；记录变更到 bug_log。

### 1.4 获取缺陷详情

- **路径**：`GET /api/project/bugs/:id`
- **响应**：
  
  ```json
  {
  "id": "3fa85f64-5717-4562-b3fc-2c963f66afa6",
  "title": "登录页面崩溃",
  "severity": "fatal",
  "priority": "high",
  "status": "active",
  "bugType": "code_error",
  "reproSteps": "1. 打开登录页",
  "moduleId": "8f62b1a0-1c2d-4e3f-9a4b-5c6d7e8f9a0b",
  "moduleName": "登录模块",
  "keywords": "登录 白屏",
  "dueDate": "2026-07-20",
  "confirmed": true,
  "reopenCount": 0,
  "lastReopenedAt": null,
  "resolution": null,
  "duplicateOfBugId": null,
  "resolvedBy": null,
  "resolvedAt": null,
  "closedBy": null,
  "closedAt": null,
  "reporter": { "id": "7c9e6679-7425-40de-944b-e07fc1f90ae7", "name": "张三" },
  "assignee": { "id": "1f0c1a2e-8f1e-4f2f-9a1c-6c3d5b7a9e01", "name": "李四" },
  "relatedCaseId": null,
  "relatedPlanId": null,
  "createdAt": "2026-07-06T10:00:00Z",
  "updatedAt": "2026-07-06T10:00:00Z",
  "recentLogs": []
  }
  ```
- **处理**：与列表接口相比额外返回 `moduleName`（所属模块名称）与 `recentLogs`（最近操作日志，最多 10 条）；前端详情页同时并行请求本接口、日志接口与工作空间成员列表。

### 1.5 获取缺陷日志

- **路径**：`GET /api/project/bugs/:id/logs`
- **响应**：按时间排序的操作记录列表（`id`、`operatorId`、`operatorName`、`operationType`、`content`、`createdAt`）。

### 1.6 变更缺陷状态

- **路径**：`PATCH /api/project/bugs/:id/status`
- **请求体**：`{ "status": "resolved|rejected|closed|active", "resolution": "fixed", "duplicateOfBugId": "<uuid>", "comment": "变更说明" }`（resolution/duplicateOfBugId 仅 status=resolved 时使用，comment 在 reject/close/reopen 时必填）
- **处理**：按四态状态机校验流转合法性（active→resolved/rejected、resolved/rejected→closed/active、closed→active）；解决时 resolution 必填且需备注说明，resolution=duplicate 时 duplicateOfBugId 必填（校验存在、非自身且同项目），并自动置 confirmed=true（解决即视为确认），**处理人自动回设为创建人**；拒绝时 comment 必填，处理人回设为创建人，记录 rejected_by；关闭与重开时 comment 必填；重开时 reopen_count+1 并清空解决/关闭字段，**重开处理人流转**：已解决→回设给解决人，已拒绝→回设给拒绝人；写入 bug_log（RESOLVE/REJECT/CLOSE/REOPEN）。
- **前端约束**：前端持有与后端一致的转移矩阵，列表行按钮、看板拖拽与详情页底部按钮只暴露当前状态的合法目标；关闭、拒绝与重开统一弹出必填说明输入框，解决统一走 BugResolveDialog。

### 1.7 确认缺陷

- **路径**：`PATCH /api/project/bugs/:id/confirm`
- **处理**：仅 active 且未确认的缺陷可执行；confirmed=true，写入 bug_log。

### 1.8 指派处理人

- **路径**：`PUT /api/project/bugs/:id/assign`
- **请求体**：`{ "assigneeId": "<uuid>" }`
- **处理**：缺陷已关闭（closed）时拒绝改派（错误码 1000012019）；校验处理人为当前工作空间成员，写入 bug_log。

### 1.9 申请附件上传意向

- **路径**：`POST /api/project/bugs/:id/attachments/upload-intent`
- **请求**：`{ "fileName": "日志.zip", "contentType": "application/zip", "fileSize": 1048576 }`。
- **处理**：缺陷已关闭时拒绝；校验项目成员与单文件 ≤10MB；以 `purpose = bug-attachment` 调文件管理创建上传意向（文件管理详设 4.2），返回直传凭证。缺陷侧不接收文件字节。
- **响应**：同文件管理上传意向结构 `{ fileId, fileName, status, uploadMode, uploadUrl | uploadId/partSize/partCount, expiresIn }`。

### 1.10 绑定附件

- **路径**：`POST /api/project/bugs/:id/attachments`
- **请求**：`{ "fileId": "<uuid>" }`。
- **处理**：缺陷已关闭时拒绝；校验项目成员、`file_resource.status = ready`、`uploader_id = 当前用户`、扩展名与文件头符合附件白名单（安全规范 6.3）；写入 `bug_attachment`（`file_resource_id` 指向该文件）与 bug_log。上传与校验失败沿用 `BUG_ATTACHMENT_*` 错误码。
- **响应**：附件信息 `{ "id", "fileName", "fileSize", "contentType", "uploaderId", "uploaderName", "createdAt" }`。

### 1.11 附件列表

- **路径**：`GET /api/project/bugs/:id/attachments`
- **响应**：按上传时间排序的附件列表。

### 1.12 下载附件

- **路径**：`GET /api/project/bugs/attachments/:attachmentId/download-url`
- **处理**：校验项目成员与附件归属后换取 presigned 下载地址（文件管理详设 4.6），不经服务端代理文件字节；`file_resource_id` 为空的历史行先按需迁移本地文件（文件管理详设 7.2），本地文件缺失返回 `BUG_ATTACHMENT_NOT_FOUND`。
- **响应**：`{ "url": "<presigned>", "expiresIn": 900 }`，浏览器直连对象存储下载，`Content-Disposition` 携带原始文件名。

### 1.13 删除附件

- **路径**：`DELETE /api/project/bugs/attachments/:attachmentId`
- **处理**：缺陷已关闭时拒绝删除；逻辑删除附件记录并写入 bug_log；对象保留供审计，由文件管理页治理（文件管理详设 5.3）。

---

### 1.14 缺陷管理页

**路由**：`/workspace/projects/bugs`（name `BugList`），通过顶部动态菜单「缺陷管理」（icon `Warning`，order 20，不按权限码过滤）进入；列表接口免 RBAC 权限码校验，仅校验活动上下文与当前项目成员身份。

**视图**：列表与看板两种，筛选栏右侧单选切换，**默认列表**；列表模式筛选卡片粘性悬浮于顶部，看板列采用 DynamicSizeList 虚拟滚动。

```
┌──────────────────────────────────────────────────┐
│ [全部][未修复的][由我创建][指派给我][由我修复][由我关闭]  搜索框  更多筛选   [列表][看板] [+提交缺陷] │
├──────────────┬──────────────────┬──────────────┤
│  激活(3)       │    已修复(2)       │  已关闭(1)     │
│  ┌──────┐    │  ┌────────────┐  │  ┌──────┐    │
│  │登录   │    │  │支付        │  │  │首页   │    │
│  │致命🔴 │    │  │严重🟠      │  │  │轻微🟢 │    │
│  └──────┘    │  └────────────┘  │  └──────┘    │
└──────────────┴──────────────────┴──────────────┘
```

**筛选栏**（两种视图共用）：

| 区域 | 内容 |
| --- | --- |
| 快捷筛选 | 单选按钮组：全部 / 未修复的 / 由我创建 / 指派给我 / 由我修复 / 由我关闭；「未修复的」映射 `status=active`，其余分别映射 `reporterId`、`assigneeId`、`resolvedBy`、`closedBy` 为当前登录用户 |
| 关键词 | 输入框（占位「搜索 ID（前缀/后缀）或标题」），回车、失焦、清空触发搜索，连续输入停顿 1 秒自动搜索 |
| 更多筛选 | 弹层含状态 / 类型 / 严重等级 / 优先级四项与 [查询]、[重置]，按钮徽标显示已选条件数；选择过程中弹层保持展开，点 [查询] 收起并刷新，点 [重置] 清空全部条件 |
| 右侧 | 视图切换（[列表]/[看板]）与 [提交缺陷] |

**列表视图**：

- 列与分页见 1.1（每页 20/50/100，默认 20，布局 `total, sizes, prev, pager, next`）；空列表由表格默认空态提示，加载中显示 loading 遮罩，请求失败弹出错误消息。
- 表格高度：`el-table` 取 `height="100%"`，高度沿页面高度链路（页面 → 列表卡片 → 表体容器）取窗口剩余可用空间，随窗口缩放动态变化且不随内容变化；数据超出仅表体内部滚动，表头、筛选卡片与分页条为固定控件不滚动（`UI-SC-01` / `UI-SC-02` / `UI-SC-06`），纵向视觉滚动条按 `UI-SC-05` 组件级策略隐藏，横向视觉滚动条保留显示。
- 行操作：

| 操作 | 显示条件 | 行为 |
| --- | --- | --- |
| 详情 | 始终 | 进入详情页 |
| 解决 | status=active | 弹 BugResolveDialog（选 resolution + 备注必填，`duplicate` 时选择原始缺陷） |
| 拒绝 | status=active | 弹必填说明输入框 |
| 关闭 | status=resolved/rejected | 弹必填说明输入框 |
| 激活 | status=closed | 弹必填说明输入框 |
| 更多·确认 | status=active 且未 confirmed | 二次确认弹窗后调用确认接口 |
| 更多·激活 | status=resolved/rejected | 弹必填说明输入框 |
| 更多·指派 | status≠closed | 弹「指派处理人」对话框（成员单选，必选） |
| 更多·复制 | 始终 | 跳转创建页并经 `?copyFrom=<id>` 回填源信息（处理人留空，由提交人重新指派） |

**看板视图**：

- 三列：激活 / 已修复 / 已关闭，列头显示该列总数；列内虚拟滚动（卡片高 76px），滚动到底加载下一页；列底显示「加载中…」，空列显示空态。
- 卡片：标题 + 严重等级标签 + 处理人，点击进入详情，可拖拽。
- 拖拽流转：仅合法目标列高亮，非法目标列半透明置灰且落点被忽略；拖至「已修复」列弹 BugResolveDialog，拖至「已关闭」「激活」列弹必填说明输入框；看板不设「已拒绝」列。
- 快捷筛选或高级筛选的 `status` 与列状态不一致时，该列不发起请求（保持空态）。

---

### 1.15 提交缺陷页

**路由**：`/workspace/projects/bugs/create`（name `BugCreate`，`meta.title` 提交缺陷，不挂菜单）；入口为列表页/详情页的 [提交缺陷] 与列表行「复制」。

**页头**：左侧为面包屑「缺陷管理 › 提交缺陷」（结构与视觉遵循 `docs/00-spec/50-ui/05-breadcrumb.md` UI-BC-01～05），同行右对齐 [取消] 与 [提交缺陷]；无页面标题行与底部操作条。面包屑与 [取消] 均回到列表页。

**布局**：两栏（主列 + 320px 属性侧栏，视口 ≤1024px 时单列）。四个分区均不渲染分区标题；基本信息与附件（主列）不套卡片，属性与指派与关联（侧栏）保留无 header 的 `el-card`（`shadow="never"`）容器承载，靠卡片间距区分。

| 分区 | 字段 |
| --- | --- |
| 基本信息（主列） | 标题\*（≤300 字，实时字数）、重现步骤（Vditor 所见即所得编辑器，可选；编辑区即渲染效果，支持粘贴、拖拽与工具栏上传图片，单张 ≤10MB、类型同附件白名单；工具栏最右侧边缘独立放置「预览」按钮（最大化图标，与左侧工具按钮断开贴边），点击将编辑器最大化为 70% 视口宽高的带遮罩浮层，点遮罩或按 Esc 退出）；标题输入框尾部以 append 挂载「AI 建议」按钮（图标 + 「AI 建议」）：AI 未启用时挂载点隐藏、输入组按无 append 形态收口，标题为空时禁用置灰，填入标题后启用并以呼吸光晕 + 魔棒微晃作闪烁提示；点击开启 AI 建议审核弹窗，并按标题 / 已填重现步骤 / 所属模块提交 `bug_draft_suggest` AI 任务，产物在弹窗中审核，采纳后立即写入表单（口径见 `docs/04-detailed-design/07-ai-capability/05-ai-defect-analysis.md` 3.4） |
| 附件（主列） | 仅渲染拖拽上传组件（紧凑高度，无卡片包裹）、多选、暂存不自动上传；单文件 >10MB 忽略并提示；提交成功后逐个「申请上传意向 → 直传 S3 → 确认 → 绑定附件」 |
| 属性（侧栏） | 缺陷类型\*、所属模块（项目模块树，可选）、严重等级\*、优先级\*、截止日期（`YYYY-MM-DD`，可选）、关键词（≤255，可选） |
| 指派与关联（侧栏） | 指派给\*（工作空间成员，单选可搜索）、关联用例（CaseSelector 单选，选中后显示已选数量）、关联计划（进行中的计划，可选） |

**控件形态**：严重等级与优先级用按钮型单选（分段按钮），选中态底色与边框注入色系令牌——严重等级取缺陷等级色 `--color-bug-*`（视觉规范 4.3），优先级取 `--color-priority-p1/p2/p3`（视觉规范 4.2），与列表、详情标签色同源；标题与重现步骤不渲染表单标签（占位符与默认模板承担语义）；其余字段保持下拉 / 树选择 / 日期选择器。

**默认值与校验**：缺陷类型默认 `code_error`、严重等级默认 `general`、优先级默认 `medium`；重现步骤默认填充模板（`##### 执行步骤` / `##### 实际结果` / `##### 期望结果` 三段 H5 标题），用户未修改模板时按未填处理——不随创建接口提交、不参与 AI 建议（含重复缺陷检测）；title / bugType / severity / priority / assigneeId 必填（失焦或变更触发），其余字段可选。

**提交流程**：表单校验 → 创建缺陷 → 逐个申请附件上传意向、直传对象存储、确认并把 `fileId` 绑定到缺陷 → 提示成功并跳回列表页；任一步失败提示错误且停留当前页（已直传成功的文件留待文件管理页治理）。模块树、计划与成员列表加载失败不阻塞表单（对应下拉为空，可重进页面重试）。

**正文图片**：粘贴、拖拽或经工具栏上传时立即创建 `markdown-image` 上传意向并直传 S3，确认成功后在正文写入稳定内容引用 `/api/files/{id}/content`（文件管理详设 4.11），故创建与更新接口只接收 Markdown 原文、不感知图片；编辑器读取正文时将已换签的 presigned 地址还原为稳定内容引用，保证 presigned 地址不入库（文件管理详设 3.4）；上传失败提示并跳过，正文其余内容保留，未随正文保存的图片留作孤儿资源由文件管理页治理（文件管理详设 5.3）。

---

### 1.16 缺陷详情页

**路由**：`/workspace/projects/bugs/:bugId`（name `BugDetail`，`meta.title` 缺陷详情，不挂菜单）。

**页头**：两级面包屑「缺陷管理 › 缺陷详情」（`docs/00-spec/50-ui/05-breadcrumb.md` UI-BC-01～05），点击「缺陷管理」回列表，同行右对齐状态标签、「激活 N 次」标签（reopenCount>0 红色）与 [提交缺陷]；第二行为缩略 ID 标签 + 标题（active / rejected 为行内输入框 ≤300 字，其余状态为纯文本、超 60 字悬停显示全文）。页面各卡片均不渲染 header（分区标题）。

**主区（左）**：

| 分区 | 说明 |
| --- | --- |
| 重现步骤 | 无卡片包裹直接放置。active / rejected 用 Vditor 所见即所得编辑器可编辑（粘贴、拖拽与工具栏上传图片，口径同 1.15）；resolved / closed 用 MarkdownView 只读渲染；正文内嵌图片渲染时经 `GET /api/files/{id}/preview-url` 换签为 presigned 地址显示（文件管理详设 4.6），换签或加载失败显示占位提示，presigned 地址不写入正文；无内容显示「暂无重现步骤」空态。工具栏最右侧边缘独立放置「预览」按钮（最大化图标，与左侧工具按钮断开贴边），点击将编辑器最大化为 70% 视口宽高的带遮罩浮层，点遮罩或按 Esc 退出。编辑器支持高度调整：编辑器底部提供横贯底边的拖拽手柄，上下拖动自由调整高度（最小 200px、最大视口高度），拖动结束后本次停留期间以拖动值为准、窗口缩放不再覆盖，不持久化（刷新或离开页面恢复默认）；编辑区无法完整显示内容时底部出现 [完整显示]，点击后编辑器高度撑至内容完整展示、按钮变 [收起]，再次点击恢复默认高度；展开状态下内容继续增长时高度自动跟随、拖拽手柄隐藏，正文变更与窗口尺寸变化时重新测量；只读渲染态不提供该入口与预览入口 |
| 附件 | 独立无 header 边框卡片，位于重现步骤下方（与编辑器之间留较大间距）：[上传附件]（仅 active / rejected，单文件 ≤10MB，右对齐 link 按钮，卡片紧凑内边距）+ 表格：文件名 / 大小 / 上传人 / 上传时间 / 操作（下载任意状态可用，active / rejected 时删除）；上传走「申请意向 → 直传 S3 → 确认 → 绑定」，下载经 `download-url` 换签后浏览器直连；删除前二次确认；空态「暂无附件」，加载失败不阻塞详情 |

**右侧栏（BugSidebar，border-card 页签，无父容器包裹）**：

- 页签为 border-card 类型（属性 / 解决信息 / 操作记录），默认激活「属性」，解决信息固定第二位；页签高度按窗口剩余空间动态计算（下限 320px、取 90% 剩余高度），不随内容变化，内容超出在页签内滚动。
- **属性页签**：属性表单：缺陷类型、所属模块（详情页仅展示模块树目录节点）、严重等级、优先级、截止日期、关键词、指派给、关联用例、关联计划；仅 active / rejected 可编辑，resolved / closed 全部只读展示。
- **解决信息页签**：解决方案、重复缺陷（`duplicateOfBugId` 存在时给出跳转原始缺陷的链接）、解决人（含解决时间）、关闭人（仅 closed）；active / rejected 无解决数据，显示「暂无解决信息」空态。
- **操作记录页签**：时间线：操作人 + 操作类型 + 说明内容；无日志显示「暂无操作记录」空态。
- **关联用例**：已关联时悬停弹出用例明细（标题、优先级、所属文档、前置条件/步骤/预期结果行），可 [打开所在文档] 跳转用例管理；未关联时可 [选择用例]，已关联时可 [更换]/[清除]。

**底部操作条（粘性）**：

| 按钮 | 显示条件 | 行为 |
| --- | --- | --- |
| 确认 | active 且未 confirmed | 二次确认弹窗后调用确认接口 |
| 解决 | active | 弹 BugResolveDialog |
| 拒绝 | active | 弹必填说明输入框 |
| 关闭 | resolved / rejected | 弹必填说明输入框 |
| 激活 | resolved / rejected / closed | 弹必填说明输入框 |
| 保存 | active / rejected | 提交标题、严重等级、优先级、缺陷类型、所属模块、关键词、截止日期、重现步骤；关联用例/计划按三态仅在变更时提交；处理人变更时另调指派接口；成功后整页重新加载 |

**状态分支**：整页加载中显示 loading；详情、日志或保存请求失败弹出错误消息；加载详情失败时仅展示面包屑，不渲染内容分区。

---

## 修改记录

| 版本 | 日期 | 说明 |
| --- | --- | --- |
| V1.0 | 2026-10-02 | 对齐前端实现：补齐取值枚举与详情接口、重写列表列/筛选/行操作/看板流转口径、新增提交缺陷页与缺陷详情页分区，移除未实现的缺陷统计接口 |
| V1.0 | 2026-10-03 | 提交缺陷页与缺陷详情页返回入口改为面包屑 |
| V1.0 | 2026-10-10 | 缺陷正文贴图：提交/详情编辑器支持粘贴与插入图片（≤10MB、类型同附件），正文内嵌图片经 `POST /api/files` 上传并存稳定下载路径，详情与关闭态渲染时换签展示 |
| V1.0 | 2026-10-10 | 重现步骤编辑器定标 Vditor 所见即所得（替换 md-editor-v3 源码 + 预览形态），编辑器读取正文时 presigned 地址归一化为稳定下载路径 |
| V1.0 | 2026-10-19 | 提交缺陷页改版：页头同行右对齐 [取消]/[提交缺陷] 并去掉底部粘性操作条，四分区去卡片与分区标题，严重等级/优先级改单选组，重现步骤默认填充模板（未修改不提交、不参与查重与建议），附件仅留紧凑拖拽上传组件 |
| V1.0 | 2026-10-19 | AI 建议入口改挂标题输入框 append（图标 + 「AI 建议」，AI 未启用隐藏、标题空禁用、可操作态闪烁提示），移除页头页面标题行 |
| V1.0 | 2026-10-19 | 侧栏属性/指派与关联恢复无 header 卡片容器（此前误去整个卡片）；严重等级/优先级改按钮型单选，选中态按 `--color-bug-*` / `--color-priority-p1~p3` 色系令牌着色 |
| V1.0 | 2026-10-19 | 去掉标题/重现步骤表单标签；「AI 建议」按钮去加粗；相似缺陷检测改标题失焦触发 + 弹窗展示（组件 BugDuplicateDialog），不可用或无命中静默 |
| V1.0 | 2026-10-19 | 缺陷详情页改版：页头改两级面包屑（同行右对齐状态/激活次数/提交缺陷，标题移至第二行），各卡片去 header；操作记录并入右栏 card 页签（属性/操作记录），解决信息并入属性页签顶部；附件并入重现步骤卡片下方；重现步骤编辑器新增 [完整显示]/[收起] 高度调整 |
| V1.0 | 2026-10-19 | 缺陷详情页可编辑口径收敛为 active / rejected（resolved / closed 全部只读，正文用 MarkdownView 渲染、隐藏 [保存]）；解决信息改为独立页签并固定第二位；右栏去父容器改 border-card 页签；主区拆分——重现步骤去卡片包裹、附件独立无 header 边框卡片 |
| V1.0 | 2026-10-19 | 缺陷详情页微调：[上传附件] 改右对齐 link 按钮并收紧附件卡内边距，编辑器与附件卡片间距加大；右栏页签高度按窗口剩余空间动态固定（内容超出在页签内滚动，不随内容变化） |
| V1.0 | 2026-10-19 | 重现步骤编辑器新增底部拖拽手柄自由调高（最小 200px、最大视口高度；拖动后本次停留期间窗口缩放不再覆盖，不持久化；与 [完整显示] 并存，展开态手柄隐藏） |
| V1.0 | 2026-10-20 | 提交/详情重现步骤编辑器新增弹窗预览：工具栏最右侧边缘独立放置「预览」按钮（最大化图标，与左侧工具按钮断开贴边），最大化为 70% 视口宽高带遮罩浮层，点遮罩或 Esc 退出，只读态不提供 |
| V1.0 | 2026-10-20 | 缺陷列表视图表格改固定高度（`height="100%"` 沿页面高度链路取窗口剩余可用空间），数据超出仅表体内部滚动，表头/筛选卡片/分页条固定不动 |
| V1.0 | 2026-11-15 | 缺陷列表标题改为按实际列宽省略，支持悬停与键盘聚焦查看全文 |
| V1.0 | 2026-11-18 | 移除缺陷管理 RBAC 权限码口径：菜单入口不按权限码过滤，接口统一校验活动上下文与项目成员身份 |
| V1.0 | 2026-11-18 | 缺陷列表表格横向视觉滚动条保留显示（UI-SC-05 调整为仅隐藏纵向自绘条），横向滚动能力不变 |
| V1.0 | 2026-11-21 | 同步缺陷分析详设章节重编号：实时建议 3.5→3.4、录入重复检测 3.8→3.6 |
| V1.0 | 2026-11-23 | 重现步骤不参与 AI 建议的口径补充为「含重复缺陷检测」，与缺陷分析合并后的单次建议入口对齐 |
| V1.0 | 2026-11-23 | 新建缺陷 AI 建议改为审核弹窗：点击开启弹窗审核 AI 产物，采纳后立即写入表单；同步修正 1.14 存量“标题失焦触发相似缺陷检测弹窗”漂移描述 |
| V1.0 | 2026-11-23 | 新建缺陷 AI 建议接入通用 AI 任务资源：提交缺陷页入口改为提交 `bug_draft_suggest` 任务并审核提案 |
| V1.0 | 2026-12-08 | 附件改 presigned 直连：新增「申请上传意向」与「绑定附件」（以 fileId 绑定），下载改 `download-url` 换签、不再经服务端代理；正文贴图改稳定内容引用 `/api/files/{id}/content` 并在渲染时换签（文件管理详设 4.9 / 4.11） |
