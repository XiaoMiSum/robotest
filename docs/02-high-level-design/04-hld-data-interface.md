# 软件测试平台——数据与接口设计

**文档版本**：V1.0
**日期**：2026-09-23
**状态**：起草中

---

## 1. 数据设计

### 1.1 核心实体关系图

    User ──── UserRole ──── Role (type: system / workspace, scope: global / workspace, full_access: bool)
    User ──── UserWorkspace (workspaceRole: UUID → sys_role.id) ──── Workspace
    User ──── AiAssistantConversation ──── AiAssistantMessage（按用户归属）
    AiConfig ──── AiModelConfig / AiEmbeddingConfig / AiPromptTemplate（全局配置，不挂工作空间）
    Workspace ──── Project ──── TestCaseModule
                     ├── Requirement ─── RequirementChangeLog / RequirementSplitRecord
                     ├── AiTask ─┬─ AiTaskExecution ─┬─ AiTaskTraceEvent
                     │           │                   └─ AiTaskProposal ── AiTaskAdoption
                     │           ├─ AiTaskTool（白名单）/ AiUsageLog（挂执行）
                     │           └─ UiActionLog（AI 执行动作轨迹）
                     ├── VectorIndexEntry（向量索引条目）
                     ├── FtEnvironment（功能测试环境）
                     ├── TestPlan ─── PlanModuleSnapshot
                     │                PlanNodeSnapshot
                     │                PlanExecutionRecord
                     ├── TestReview ─── ReviewModuleSnapshot
                     │                  ReviewNodeSnapshot
                     │                  ReviewRecord
                     ├── Bug
                     ├── ApiInterface ─── ApiInterfaceFollow
                     │                    ApiInterfaceChangeLog
                     │                    MockDefinition ─── MockAccessLog
                     ├── ApiScene ─── ApiExecutionRecord ─── ApiReport
                     │                 ApiChangeHistory
                     ├── ApiEnvironment ─── ApiDatasource / ApiEnvironmentVariable / ApiProcessor
                     ├── ApiScheduledTask ─── ApiScheduledTaskExecution
                     ├── ApiComponent（公共组件）
                     └── ApiDebugRecord / ApiImportRecord

### 1.2 核心数据对象概要

| 对象                   | 描述                                  |
| -------------------- | ----------------------------------- |
| User                 | 账号、邮箱、密码哈希、状态                       |
| Role                 | 名称、类型（system/workspace）、作用域（global/workspace）、全量权限标记、权限点列表、是否系统预置 |
| UserRole             | 用户与角色多对多关联                          |
| Workspace            | 名称、描述、状态                            |
| UserWorkspace        | 用户-工作空间关联，含 `workspaceRole` 和加入时间   |
| Project              | 名称、描述、状态、所属工作空间                     |
| TestCaseModule       | 模块树节点（目录/文档）                        |
| TestCaseNode         | 脑图节点（用例/普通），树形结构                    |
| TestPlan             | 计划基本信息（执行环境关联功能测试环境）             |
| PlanModuleSnapshot   | 计划-模块快照                             |
| PlanNodeSnapshot     | 计划-节点快照，冗余最后执行结果                    |
| PlanExecutionRecord  | 执行记录（含来源维度：人工 / AI，结果值含跳过）        |
| TestReview           | 评审基本信息（发起人、参与者）                     |
| ReviewModuleSnapshot | 评审-模块快照                             |
| ReviewNodeSnapshot   | 评审-节点快照，冗余最后评审标记                    |
| ReviewRecord         | 评审记录（标记/评论）                         |
| Bug                  | 缺陷信息，状态流转                           |
| ApiInterface         | 接口定义（协议、方法、路径、参数、响应示例），场景与 Mock 的资产底座 |
| ApiInterfaceFollow   | 接口关注关系，支撑「我关注的」视图              |
| ApiInterfaceChangeLog | 接口变更历史，含变更序号                      |
| MockDefinition       | Mock 规则（匹配条件、响应定义、启停、命中统计）      |
| MockAccessLog        | Mock 访问流水，支撑命中统计与审计                |
| ApiScene             | 测试场景（名称、模块、优先级、参数与步骤树载体）        |
| ApiEnvironment       | 环境（默认配置、数据源、全局变量、全局前后置处理器）      |
| ApiComponent         | 公共组件资产（处理器 / 验证器 / 提取器）           |
| ApiDebugRecord       | 服务端调试请求快照与执行结果                     |
| ApiExecutionRecord   | 场景执行历史，与报告关联                       |
| ApiReport            | 场景 / 套件报告结果快照，含分享令牌与有效期           |
| ApiScheduledTask     | 定时任务（类型、Cron、启用状态、绑定对象）           |
| ApiScheduledTaskExecution | 任务触发记录，关联套件报告或导入结果           |
| ApiChangeHistory     | 接口与场景的变更历史（共享追溯载体）                |
| ApiImportRecord      | 导入结果统计与失败明细                        |
| Requirement          | 需求条目（编号、标题、描述、状态机、归属模块），追溯链起点   |
| RequirementChangeLog | 需求变更记录（字段级前后摘要），支撑时间线与变更前后对照        |
| RequirementSplitRecord | 拆解记录（来源文档与采纳结果），回溯拆分链            |
| AiConfig / AiModelConfig / AiEmbeddingConfig / AiPromptTemplate | AI 配置中心四类配置（全局，管理端） |
| AiRunnerConfig     | 执行端编排配置（单例，全局管理端维护；编排参数、连接与加密凭据、加密签名私钥） |
| AiRunnerJob        | 一次性执行端编排任务记录（编排器类型、资源引用、状态、会话租约、销毁时间） |
| AiTask               | AI 任务（类型、输入、生命周期状态），AI Task 框架（`ai_task_` 域六实体：AiTask / AiTaskExecution / AiTaskTraceEvent / AiTaskProposal / AiTaskAdoption / AiTaskTool） |
| AiTaskAdoption       | AI 提案采纳记录（采纳方式、操作人与落库引用）             |
| AiTaskExecution      | AI 任务一次执行：工具白名单与预算快照、执行状态与终止原因       |
| AiTaskTraceEvent     | 执行轨迹事件：决策、工具调用与结果摘要的只增时序记录           |
| AiTaskProposal       | 提案：结构化产物与证据链，待采纳态载体（不属业务库）           |
| AiTaskTool           | 工具注册项：参数结构、作用域校验方式与副作用级别           |
| AiUsageLog           | AI 用量明细（按次调用），支撑统计与下钻               |
| AiAssistantConversation | 助手会话（按登录用户归属 + 上下文快照）           |
| AiAssistantMessage   | 助手消息（正文、来源引用与工具调用载荷）               |
| VectorIndexEntry     | 向量索引条目（业务归属、分块向量，RAG 检索载体）         |
| FtEnvironment        | 功能测试环境（入口 URL、账号、数据状态、操作提示、预置动作、执行参数） |
| UiActionLog          | AI 执行动作轨迹（阶段、序号、动作与参数、失败原因、截图引用与 token 消耗） |

### 1.3 数据隔离与生命周期

业务数据通过所属项目 → 工作空间间接隔离，业务接口在数据库查询层自动附加 `workspace_id` 或 `project_id` 过滤条件，防止越权访问；查询时强制附加上下文条件。管理端接口不注入工作空间上下文，按系统权限做全局查询。

---

## 2. 接口设计概要

### 2.1 接口风格与约定

* 协议：HTTPS，数据格式 JSON。
* 认证：请求头 `Authorization: Bearer <token>`。
* 接口分类：
  * 管理接口：`/api/admin`，需要系统角色。
  * 工作空间级业务接口：`/api/workspace`，需头 `X-Active-Workspace`。
  * 项目内业务接口：`/api/project`，需头 `X-Active-Project`。
  * AI 能力接口：`/api/ai`，管理配置位于系统管理端、业务调用免 RBAC 权限码校验并保留项目成员归属校验；涉及业务数据时按需附 `X-Active-Workspace` / `X-Active-Project`。
* 上下文传递：工作空间和项目 ID 通过请求头传递，不在 URL 中暴露。
* 通用响应格式：`{ "code": 200, "message": "success", "data": {...} }`

### 2.2 认证与初始化接口

* **初始化状态**：`GET /api/auth/init/status`，返回 `{ initialized: boolean }`，无需认证。
* **初始化设置**：`POST /api/auth/init/setup`，提交管理员密码创建 admin 账号，无需认证。
* **登录**：`POST /api/auth/login`，返回双令牌及用户信息。
* **刷新令牌**：`POST /api/auth/refresh`，通过刷新令牌延长会话。
* **修改密码**：`POST /api/auth/change-password`，需认证。

### 2.3 管理端接口概要

* **用户管理**：CRUD，支持多系统角色分配，状态启用/禁用/锁定。
* **数据概览**：平台指标统计聚合（无独立权限点，可访问管理端即可读取）。
* **工作空间管理**：创建、归档/重新启用、成员管理（含设置空间管理员）。
* **系统角色管理**：CRUD，权限配置（仅系统角色）。
* **权限点树**：获取管理端权限树（按模块分组）。
* **AI 配置与用量**：总开关、模型配置、向量 API、场景提示词的维护与连通性测试，用量统计与任务下钻查询。

### 2.4 业务端接口概要

* **我的工作空间**：查看归属列表、切换活跃空间、编辑信息。
* **工作空间成员管理**：邀请、移除、设置空间管理员。
* **项目管理**：CRUD、归档。
* **测试用例**：模块树、脑图节点、用例详情。
* **需求管理**：需求 CRUD 与归档确认、文档导入、变更状态流转与重新确认；概要设计见 `docs/02-high-level-design/03-function-testing/03-hld-requirement-management.md`。
* **AI 能力**：AI Task 任务资源（任务 · 执行 · 轨迹 · 提案）、助手会话与意图预览执行；概要设计见 `docs/02-high-level-design/07-ai-capability/02-hld-ai-capability.md`。
* **测试评审**：发起、快照树、模块快照树、评审记录、同步、调整用例。
* **测试计划**：创建、快照树、模块快照树、执行记录、同步、调整用例。
* **功能测试环境**：环境条目维护、掩码展示与保存、预置动作与执行参数配置；概要设计见 `docs/02-high-level-design/03-function-testing/03-hld-ai-ui-testing.md`。
* **AI 执行**：批次发起（模型 / 用例范围 / 环境 / 批次参数）、进度查询、取消、批次汇总与轨迹查询；概要设计见 `docs/02-high-level-design/03-function-testing/03-hld-ai-ui-testing.md`。
* **缺陷管理**：CRUD、状态流转。
* **接口测试**：调试执行与调试记录、接口定义与导入、Mock 规则与命中统计、测试场景与执行、执行状态、报告与分享、定时任务与执行记录、环境与数据源、公共组件；报告分享访问为免登录公开入口。概要设计见 `docs/02-high-level-design/05-api-testing/02-hld-api-overview.md` 第 5 节。

详细端点定义参见《API 详细设计文档》。

### 2.5 WebSocket 接口概要

* 端点：`/ws/documents/:docId`
* 认证：连接时通过查询参数传递 Token。
* 消息基于 JSON，支持节点增删改移、布局更新。
* 广播至同一文档的在线用户。
* AI 任务轨迹与状态推送（复用既有 WS 通道，按执行订阅）。

## 修改记录

| 版本 | 日期 | 说明 |
| ---- | ---- | ---- |
| V1.0 | 2026-09-24 | 初始版本 |
| V1.0 | 2026-10-01 | 数据对象与业务端接口概要补入接口测试模块 |
| V1.0 | 2026-10-02 | 吸收数据隔离通用口径，作为跨模块单一事实源 |
| V1.0 | 2026-10-02 | 补入需求管理与 AI 能力的数据对象和接口概要 |
| V1.0 | 2026-10-16 | 数据对象与接口概要对齐 AI Task 框架：实体关系图与数据对象表按 `ai_task_` 域六实体改写（AiArtifactConfirm 替换为 AiTaskAdoption 并补执行 / 轨迹 / 提案 / 工具），业务端 AI 能力概要改任务资源，WebSocket 概要补任务轨迹推送 |
| V1.0 | 2026-10-17 | 追溯矩阵需求整体取消：实体关系图与数据对象表移除 TraceEdge / TraceCoverageResult，业务端需求管理与 AI 能力接口概要移除追溯查询与矩阵 / 覆盖 / 影响能力 |
| V1.0 | 2026-11-18 | 数据与接口概要同步业务模块免 RBAC 权限码校验：AI 工具注册项移除权限点，AI 业务调用改按成员归属校验 |
| V1.0 | 2026-11-22 | 智能助手移除变更类能力：助手消息数据对象说明改为正文、来源引用与工具调用载荷，不再登记意图预览与执行回执 |
| V1.0 | 2026-11-25 | 补入 AI 执行的数据对象（功能测试环境、动作轨迹）与接口概要 |
