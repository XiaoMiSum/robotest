# 软件测试平台——项目工作区详细设计说明书总览

**文档版本**：V1.0
**日期**：2026-11-27
**状态**：已发布

---

## 1. 引言

### 1.1 编写目的

本文档对软件测试平台中的**功能测试模块**进行详细设计，定义数据结构、接口规范、业务逻辑、前端组件及交互流程，为开发实现提供完整依据。

### 1.2 范围

功能测试模块面向**业务用户**，在已选定的项目内提供需求列表、测试用例管理、测试评审、测试计划及缺陷管理功能。所有操作限定在当前活跃工作空间和项目上下文中，活动上下文通过请求头 `X-Active-Workspace` 与 `X-Active-Project` 传递。

### 1.3 参考资料

- 《软件测试平台需求规格说明书》
- 《软件测试平台概要设计说明书》
- 《项目工作区页面交互设计》
- 《脑图组件实现设计》

---


## 2. 数据设计

### 2.1 数据库表设计

数据库字段使用 snake_case，接口 JSON 使用 camelCase。

本域表名域前缀统一使用 `ft_`（功能测试业务域），如 `ft_case_document` / `ft_plan` / `ft_review`；共享模块树 `project_module` 不带本域前缀（跨功能测试与接口测试共享，见 `docs/04-detailed-design/02-project-module.md` 2.1）。索引前缀 `idx_ft_*`。

#### 2.1.1 项目模块表（project_module）

项目级统一模块树：功能用例文档、接口定义、测试场景等测试资产共享同一棵树组织。目录节点存于本表，用例文档作为独立资产存于 `ft_case_document`（见 2.1.3），接口与场景通过各自 `module_id` 挂载。表结构、索引与同级名称唯一约束见 `docs/04-detailed-design/02-project-module.md` 2.1，此处不重复描述。

各资产表通过 `module_id` 引用 `project_module.id`，`NULL` 表示未分组。

#### 2.1.2 测试用例节点表（ft_case_node）

| 字段          | 类型                                                     | 约束                                    | 说明             |
| ----------- | ------------------------------------------------------ | ------------------------------------- | -------------- |
| id          | binary(16)                                             | PK                                     | 节点ID           |
| document_id | binary(16)                                             | NOT NULL                               | 所属文档           |
| parent_id   | binary(16)                                             | NULL                                   | 父节点ID          |
| type        | enum('case','normal','precondition','step','expected') | NOT NULL, DEFAULT 'normal'            | 节点类型           |
| title       | varchar(200)                                           | NOT NULL                              | 标题             |
| priority    | varchar(2)                                             | NULL                                  | 优先级编码（仅case节点） |
| requirement_id | binary(16)                                          | NULL                                  | 关联需求ID（仅case节点，逻辑外键） |
| sort_order  | int                                                    | NOT NULL, DEFAULT 0                   | 排序号            |
| version     | int                                                    | NOT NULL, DEFAULT 1                   | 乐观锁版本号         |
| created_at  | datetime                                               | NOT NULL, DEFAULT CURRENT_TIMESTAMP   | 创建时间           |
| updated_at  | datetime                                               | NOT NULL, ON UPDATE CURRENT_TIMESTAMP | 更新时间           |
| is_deleted  | tinyint(1)                                             | NOT NULL, DEFAULT 0                   | 是否删除           |

**索引**：`idx_document_id` (document_id), `idx_parent_id` (parent_id), `idx_requirement_id` (requirement_id)

#### 2.1.3 用例文档表（ft_case_document）

用例以脑图文档形式存储，`module_id` 引用 `project_module.id`（见 2.1.1），脑图布局以 `layout` 列内嵌保存（原 `test_case_document_layout` 表已废弃，布局数据合并至本表）。表结构、`layout` JSON 格式与索引见 `docs/04-detailed-design/03-function-testing/07-document-management.md` 2.1，此处不重复描述。

#### 2.1.4 测试计划表（ft_plan）

| 字段          | 类型                                             | 约束                                    | 说明   |
| ----------- | ---------------------------------------------- | ------------------------------------- | ---- |
| id          | binary(16)                                         | PK                                     | 计划ID |
| project_id  | binary(16)                                         | NOT NULL                               | 所属项目 |
| name        | varchar(100)                                   | NOT NULL                              | 计划名称 |
| description | text                                           | NULL                                  | 描述   |
| status      | enum('new','in_progress','completed','closed') | NOT NULL, DEFAULT 'new'               | 状态   |
| executor_id | binary(16)                                         | NULL                                   | 负责人  |
| start_time  | datetime                                       | NULL                                  | 开始时间 |
| end_time    | datetime                                       | NULL                                  | 结束时间 |
| environment | varchar(200)                                   | NULL                                  | 执行环境（存 `ft_environment.id`，见 2.1.15） |
| created_at  | datetime                                       | NOT NULL, DEFAULT CURRENT_TIMESTAMP   | 创建时间 |
| updated_at  | datetime                                       | NOT NULL, ON UPDATE CURRENT_TIMESTAMP | 更新时间 |
| is_deleted  | tinyint(1)                                     | NOT NULL, DEFAULT 0                   | 是否删除 |

#### 2.1.5 计划模块快照表（ft_plan_module_snapshot）

| 字段                 | 类型                           | 约束                                      | 说明      |
| ------------------ | ---------------------------- | --------------------------------------- | ------- |
| id                 | uuid                         | PK                                     | 快照模块ID  |
| plan_id            | uuid                         | NOT NULL                               | 关联计划    |
| original_module_id | uuid                         | NULL                                   | 原始模块ID  |
| parent_id          | uuid                         | NULL                                   | 父快照模块ID |
| name               | varchar(100)                 | NOT NULL                                | 名称      |
| type               | varchar(20)                  | NOT NULL                                | 类型（`directory` / `document`） |
| sort_order         | int                          | NOT NULL, DEFAULT 0                     | 排序      |
| is_deleted         | boolean                      | NOT NULL, DEFAULT FALSE                 | 是否已删除   |
| created_at         | timestamp                    | NOT NULL, DEFAULT CURRENT_TIMESTAMP     | 创建时间    |
| updated_at         | timestamp                    | NOT NULL, DEFAULT CURRENT_TIMESTAMP     | 更新时间    |

#### 2.1.6 计划节点快照表（ft_plan_node_snapshot）

| 字段                   | 类型                                                     | 约束                                    | 说明          |
| -------------------- | ------------------------------------------------------ | ------------------------------------- | ----------- |
| id                   | uuid                                                   | PK                                     | 快照节点ID      |
| plan_id              | uuid                                                   | NOT NULL                               | 关联计划        |
| original_node_id     | uuid                                                   | NULL                                   | 原始节点ID      |
| document_snapshot_id | uuid                                                   | NOT NULL                               | 所属文档快照模块    |
| parent_id            | uuid                                                   | NULL                                   | 父快照节点ID     |
| title                | varchar(200)                                           | NOT NULL                              | 标题          |
| type                 | varchar(20)                                            | NOT NULL                              | 类型（`case` / `normal` / `precondition` / `step` / `expected`，AI 执行按此提取结构化数据，见 `09-ai-ui-testing.md`） |
| priority             | varchar(2)                                             | NULL                                  | 优先级编码（完整拷贝） |
| is_associated        | boolean                                                | NOT NULL, DEFAULT FALSE                | 是否为关联节点     |
| is_deleted           | boolean                                                | NOT NULL, DEFAULT FALSE                | 是否已删除       |
| last_result          | varchar(20)                                            | DEFAULT 'untested'                    | 最后执行结果（`pass` / `fail` / `block` / `untested` / `skipped`；`skipped` 仅 AI 执行可写） |
| last_executor_id     | uuid                                                   | NULL                                   | 最后执行人       |
| last_executed_at     | timestamp                                              | NULL                                  | 最后执行时间      |
| sort_order           | int                                                    | NOT NULL, DEFAULT 0                   | 排序          |
| created_at           | timestamp                                              | NOT NULL, DEFAULT CURRENT_TIMESTAMP   | 创建时间        |
| updated_at           | timestamp                                              | NOT NULL, DEFAULT CURRENT_TIMESTAMP   | 更新时间        |

#### 2.1.7 计划执行记录表（ft_plan_execution_record）

| 字段               | 类型                                     | 约束                                        | 说明     |
| ---------------- | -------------------------------------- | ----------------------------------------- | ------ |
| id               | binary(16)                                             | PK                                     | 记录ID   |
| plan_id          | binary(16)                                             | NOT NULL                               | 计划ID   |
| snapshot_node_id | binary(16)                                             | NOT NULL                               | 快照节点ID |
| executor_id      | binary(16)                                             | NOT NULL                               | 执行人    |
| result           | varchar(20)                                            | NOT NULL                              | 执行结果（`pass` / `fail` / `block` / `untested` / `skipped`；`skipped` 仅 AI 执行可写，见 `09-ai-ui-testing.md` 3.9） |
| source           | varchar(10)                                            | NOT NULL, DEFAULT 'manual'            | 结果来源（manual/ai） |
| note             | text                                                   | NULL                                   | 备注     |
| executed_at      | datetime                                               | NOT NULL, DEFAULT CURRENT_TIMESTAMP    | 执行时间   |
| created_at       | datetime                                               | NOT NULL, DEFAULT CURRENT_TIMESTAMP   | 创建时间   |
| updated_at       | datetime                                               | NOT NULL, ON UPDATE CURRENT_TIMESTAMP | 更新时间   |
| is_deleted       | tinyint(1)                                             | NOT NULL, DEFAULT 0                   | 是否删除   |

#### 2.1.8 测试评审表（ft_review）

| 字段              | 类型                              | 约束                                  | 说明      |
| --------------- | ------------------------------- | ----------------------------------- | ------- |
| id              | binary(16)                     | PK                                     | 评审ID    |
| project_id      | binary(16)                     | NOT NULL                               | 所属项目    |
| title           | varchar(200)                    | NOT NULL                            | 标题      |
| description     | text                            | NULL                                | 描述      |
| initiator_id    | binary(16)                     | NOT NULL                             | 发起人     |
| participant_ids | json                            | NOT NULL                            | 参与者ID列表 |
| status          | enum('new','in_progress','completed') | NOT NULL, DEFAULT 'new'     | 状态      |
| created_at      | datetime                        | NOT NULL, DEFAULT CURRENT_TIMESTAMP | 创建时间    |
| updated_at      | datetime                        | NOT NULL, ON UPDATE CURRENT_TIMESTAMP | 更新时间  |
| is_deleted      | tinyint(1)                      | NOT NULL, DEFAULT 0                 | 是否删除    |

#### 2.1.9 评审模块快照表（ft_review_module_snapshot）

| 字段                 | 类型                           | 约束                                        | 说明      |
| ------------------ | ---------------------------- | ----------------------------------------- | ------- |
| id                 | binary(16)                  | PK                                     | 快照模块ID  |
| review_id          | binary(16)                  | NOT NULL                               | 关联评审    |
| original_module_id | binary(16)                  | NULL                                   | 原始模块ID  |
| parent_id          | binary(16)                  | NULL                                   | 父快照模块ID |
| name               | varchar(100)                 | NOT NULL                                  | 名称      |
| type               | enum('directory','document') | NOT NULL                                  | 类型      |
| sort_order         | int                          | NOT NULL, DEFAULT 0                       | 排序      |
| is_deleted         | tinyint(1)                   | NOT NULL, DEFAULT 0                       | 是否已删除   |
| created_at         | datetime                     | NOT NULL, DEFAULT CURRENT_TIMESTAMP       | 创建时间    |
| updated_at         | datetime                     | NOT NULL, ON UPDATE CURRENT_TIMESTAMP     | 更新时间    |

#### 2.1.10 评审节点快照表（ft_review_node_snapshot）

| 字段                   | 类型                                                     | 约束                                      | 说明          |
| -------------------- | ------------------------------------------------------ | --------------------------------------- | ----------- |
| id                   | binary(16)                                             | PK                                     | 快照节点ID      |
| review_id            | binary(16)                                             | NOT NULL                               | 关联评审        |
| original_node_id     | binary(16)                                             | NULL                                   | 原始节点ID      |
| document_snapshot_id | binary(16)                                             | NOT NULL                               | 所属文档快照模块    |
| parent_id            | binary(16)                                             | NULL                                   | 父快照节点ID     |
| title                | varchar(200)                                           | NOT NULL                                | 标题          |
| type                 | enum('case','normal','precondition','step','expected') | NOT NULL                                | 类型          |
| priority             | varchar(2)                                             | NULL                                    | 优先级编码（完整拷贝） |
| is_associated        | tinyint(1)                                             | NOT NULL, DEFAULT 0                     | 是否为关联节点     |
| is_deleted           | tinyint(1)                                             | NOT NULL, DEFAULT 0                     | 是否已删除       |
| last_mark            | enum('pass','fail')                                    | NULL                                    | 最后评审标记      |
| last_reviewer_id     | binary(16)                                             | NULL                                   | 最后评审人       |
| last_reviewed_at     | datetime                                               | NULL                                    | 最后评审时间      |
| sort_order           | int                                                    | NOT NULL, DEFAULT 0                     | 排序          |
| created_at           | datetime                                               | NOT NULL, DEFAULT CURRENT_TIMESTAMP     | 创建时间        |
| updated_at           | datetime                                               | NOT NULL, ON UPDATE CURRENT_TIMESTAMP   | 更新时间        |

#### 2.1.11 评审记录表（ft_review_record）

| 字段               | 类型                     | 约束                                          | 说明     |
| ---------------- | ---------------------- | ------------------------------------------- | ------ |
| id               | binary(16)                     | PK                                      | 记录ID   |
| review_id        | binary(16)                     | NOT NULL                               | 评审ID   |
| snapshot_node_id | binary(16)                     | NOT NULL                               | 快照节点ID |
| reviewer_id      | binary(16)                     | NOT NULL                               | 评审人    |
| operation_type   | enum('mark','comment')         | NOT NULL                                    | 操作类型   |
| mark             | enum('pass','fail')            | NULL                                        | 标记     |
| comment          | text                           | NULL                                        | 评论内容   |
| created_at       | datetime                       | NOT NULL, DEFAULT CURRENT_TIMESTAMP         | 创建时间   |
| updated_at       | datetime                       | NOT NULL, ON UPDATE CURRENT_TIMESTAMP       | 更新时间   |
| is_deleted       | tinyint(1)                     | NOT NULL, DEFAULT 0                         | 是否删除   |

#### 2.1.12 缺陷表（bug）

| 字段                  | 类型                                        | 约束                                    | 说明                    |
| ------------------- | ----------------------------------------- | ------------------------------------- | --------------------- |
| id                  | binary(16)                                | PK                                     | 缺陷ID                  |
| project_id          | binary(16)                                | NOT NULL                               | 所属项目                  |
| title               | varchar(300)                              | NOT NULL                               | 标题                    |
| severity            | enum('fatal','serious','general','minor') | NOT NULL                               | 严重等级                  |
| priority            | enum('high','medium','low')               | NOT NULL                               | 优先级                   |
| status              | enum('active','resolved','rejected','closed') | NOT NULL, DEFAULT 'active'         | 状态（激活/已解决/已拒绝/已关闭）   |
| bug_type            | varchar(30)                               | NOT NULL, DEFAULT 'code_error'         | 缺陷类型，枚举见下文           |
| repro_steps         | text                                      | NULL                                   | 重现步骤（Markdown 原文）    |
| module_id           | binary(16)                                | NULL                                   | 所属模块，引用 project_module 统一模块树（见 2.1.1） |
| keywords            | varchar(255)                              | NULL                                   | 关键词                   |
| due_date            | date                                      | NULL                                   | 截止日期                  |
| confirmed           | tinyint(1)                                | NOT NULL, DEFAULT 0                    | 是否确认                  |
| reopen_count        | int                                       | NOT NULL, DEFAULT 0                    | 重开（激活）次数            |
| last_reopened_at    | datetime                                  | NULL                                   | 最近重开时间                |
| resolution          | varchar(30)                               | NULL                                   | 解决方案，枚举见下文           |
| duplicate_of_bug_id | binary(16)                                | NULL                                   | resolution=duplicate 时指向的原始缺陷 |
| resolved_by         | binary(16)                                | NULL                                   | 解决人                   |
| resolved_at         | datetime                                  | NULL                                   | 解决时间                  |
| rejected_by         | binary(16)                                | NULL                                   | 拒绝人（重开时处理人回设为此人）       |
| closed_by           | binary(16)                                | NULL                                   | 关闭人                   |
| closed_at           | datetime                                  | NULL                                   | 关闭时间                  |
| reporter_id         | binary(16)                                | NOT NULL                               | 发现人                   |
| assignee_id         | binary(16)                                | NULL                                   | 处理人                   |
| related_case_id     | binary(16)                                | NULL                                   | 关联原始用例ID             |
| related_plan_id     | binary(16)                                | NULL                                   | 关联计划ID               |
| created_at          | datetime                                  | NOT NULL, DEFAULT CURRENT_TIMESTAMP    | 创建时间                  |
| updated_at          | datetime                                  | NOT NULL, ON UPDATE CURRENT_TIMESTAMP  | 更新时间                  |
| is_deleted          | tinyint(1)                                | NOT NULL, DEFAULT 0                    | 是否删除                  |

枚举取值（业界惯例的语义化 snake_case 命名）：

- **bug_type**：`code_error` 代码错误、`ui_improvement` 界面优化、`design_defect` 设计缺陷、`configuration` 配置相关、`installation` 安装部署、`security` 安全相关、`performance` 性能问题、`standard_spec` 标准规范、`other` 其他。
- **resolution**：`fixed` 已修复、`by_design` 设计如此、`duplicate` 重复缺陷、`external` 外部原因、`cannot_reproduce` 无法重现、`deferred` 延期处理、`wont_fix` 不予解决。

状态机（禅道式四态模型）：

```
                    ┌──────────┐
                    │  active  │
                    └────┬─────┘
                  ┌──────┴──────┐
                  ▼              ▼
            ┌──────────┐  ┌──────────┐
            │ resolved │  │ rejected │
            └─────┬────┘  └─────┬────┘
                  │              │
                  └──────┬──────┘
                         ▼
                   ┌──────────┐
                   │  closed  │
                   └────┬─────┘
                        │
                        ▼
                     active（重开）
```

- **解决** active → resolved：必填 resolution + 备注说明；resolution=duplicate 时必填 duplicate_of_bug_id（校验存在、非自身且同项目）；记录 resolved_by/resolved_at；**处理人回设为创建人**（由创建人验证）。
- **拒绝** active → rejected：必填说明；处理人回设为创建人；记录 rejected_by（拒绝人），重开时处理人回设给拒绝人。
- **关闭** resolved/rejected → closed：必填说明；记录 closed_by/closed_at。
- **重开（激活）** resolved/rejected/closed → active：必填说明；reopen_count+1、last_reopened_at=now，清空 resolution/duplicate_of_bug_id/resolved_by/resolved_at/rejected_by/closed_by/closed_at；**处理人流转**：若从 resolved 重开则回设给解决人，若从 rejected 重开则回设给拒绝人，无可追溯的修复/拒绝人时保持原处理人不变。
- **确认**：独立操作，仅 active 且未确认时可执行，confirmed=true，写 bug_log。

#### 2.1.13 缺陷日志表（bug_log）

| 字段             | 类型          | 约束                         | 说明   |
| -------------- | ----------- | -------------------------- | ---- |
| id             | binary(16)  | PK                                  | 日志ID |
| bug_id         | binary(16)  | NOT NULL                            | 缺陷ID |
| operator_id    | binary(16)  | NOT NULL                            | 操作人  |
| operation_type | varchar(50) | NOT NULL                            | 操作类型 |
| content        | text        | NULL                                | 变更内容 |
| created_at     | datetime    | NOT NULL, DEFAULT CURRENT_TIMESTAMP  | 创建时间 |
| updated_at     | datetime    | NOT NULL, ON UPDATE CURRENT_TIMESTAMP | 更新时间 |
| is_deleted     | tinyint(1)  | NOT NULL, DEFAULT 0                 | 是否删除 |

#### 2.1.14 缺陷附件表（bug_attachment）

| 字段           | 类型           | 约束                                    | 说明       |
| ------------ | ------------ | ------------------------------------- | -------- |
| id           | binary(16)   | PK                                     | 附件ID     |
| bug_id       | binary(16)   | NOT NULL                               | 所属缺陷     |
| file_name    | varchar(255) | NOT NULL                               | 原始文件名    |
| storage_path | varchar(500) | NOT NULL                               | 磁盘相对路径   |
| file_size    | bigint       | NOT NULL                               | 文件大小（字节） |
| content_type | varchar(100) | NULL                                   | MIME 类型  |
| uploader_id  | binary(16)   | NOT NULL                               | 上传人      |
| created_at   | datetime     | NOT NULL, DEFAULT CURRENT_TIMESTAMP    | 创建时间     |
| updated_at   | datetime     | NOT NULL, ON UPDATE CURRENT_TIMESTAMP  | 更新时间     |
| is_deleted   | tinyint(1)   | NOT NULL, DEFAULT 0                    | 是否删除     |

附件文件存储于服务端本地磁盘（目录由 `robotest.upload.dir` 配置，默认 `./uploads/bug`），按 `{bugId}/{uuid}.{ext}` 落盘，单文件上限 10MB。

#### 2.1.15 AI 执行与功能测试环境表

功能测试环境、项目级默认预置动作、AI 执行动作轨迹与执行端编排任务四张表（`ft_environment`、`ft_preset_actions`、`ui_action_log`、`ai_runner_job`）为 AI 执行功能新增，DDL、索引与生命周期统一定义于 `docs/04-detailed-design/03-function-testing/09-ai-ui-testing.md` 2.1 / 2.3，此处不重复描述。

---


### 2.2 通用约定

- 项目内接口基础路径：`/api/project`
- 认证：`Authorization: Bearer <token>`
- 业务请求头：`X-Active-Workspace` + `X-Active-Project`（项目域请求两者必带，见 2.2.1）
- 命名风格：camelCase
- 分页：`pageNo`、`pageSize` → `{ list: [], total: number }`
- 通用响应：`{ "code": 200, "msg": "success", "data": {} }`

### 2.2.1 项目域上下文边界

项目域的活动上下文由 `X-Active-Workspace` 和 `X-Active-Project` 表示；本域各接口按以下业务边界执行：

| 场景 | 上下文入口 | 允许出现在路径/请求体中的 ID | 校验要求 |
| --- | --- | --- | --- |
| 项目、模块、用例、评审、计划、缺陷等资源操作 | 两个活动上下文 Header | 被操作资源自身的 `moduleId`、`docId`、`reviewId`、`planId`、`bugId` 等 | 服务端以 Header 归属为权威，资源 ID 只能定位资源，不能改变上下文 |
| 项目列表筛选和分页 | 两个活动上下文 Header | 筛选条件中的资源 ID（如 `moduleId`） | 必须验证资源属于当前项目 |
| 项目工作台和统计 | 两个活动上下文 Header | 无 | 缺少或非法上下文时拒绝请求 |

工作空间切换和个人默认项目设置属于工作空间域，见 `../02-space-management/02-space-management-overview.md` 2.2.1；项目域接口不得自行在请求体中接收活动项目 ID。


### 2.3 评审/执行记录与状态更新

每次提交记录时，事务中插入记录表并更新快照节点的最后状态字段。评审中仅用例节点可标记，所有节点可评论。执行中仅关联用例节点可标记执行结果，默认根节点不可执行。


### 2.4 访问控制

所有接口校验登录状态、活动上下文与当前项目成员身份；项目工作台数据接口继续校验 `project:view`。功能测试（用例、模块、用例文档、评审、计划、测试环境、预置动作）、需求管理、接口测试、缺陷管理以及 AI 执行发起与取消等业务能力免 RBAC 权限码校验，均沿用既有成员归属与项目角色校验，不新增 RBAC 权限码；服务端不再按业务权限码放行或拒绝请求。前端顶部动态菜单与页面入口不按业务权限码过滤，按成员归属与业务状态呈现（见 2.5）。

项目成员归属校验之外的业务约束保持不变：评审仅发起人可完成/同步/删除，参与者均可提交记录；计划同步、完成、阻塞与恢复及关联用例调整对项目成员开放，删除计划仅计划负责人可操作，执行人可提交执行记录。

---


### 2.5 总体布局

从项目列表点击「进入项目」，或切换到设有默认项目的工作空间后，平台进入**项目模式**（路由 `meta.mode` 为 `project`，导航状态由路由注册表派生），并默认落在项目工作台。顶栏自左向右为：Logo（点击回项目工作台）→ 空间名 / 项目名胶囊 → 顶部动态菜单 → 我的空间、我的项目、空间管理、系统管理 → 用户头像下拉（修改密码、退出登录）。

顶部动态菜单取 `mode: 'project'` 且带 `meta.menu` 的路由记录，按 `order` 升序排列；项目模式下以下菜单项均展示，不按业务权限码过滤：

| 顺序 | 菜单项 | 路由 | 图标 |
| --- | --- | --- | --- |
| 10 | 功能测试 | `/workspace/projects/functional-testing` | Monitor |
| 20 | 缺陷管理 | `/workspace/projects/bugs` | Warning |
| 30 | 接口测试 | `/workspace/projects/api-testing` | Connection |

项目工作台、评审/计划/缺陷详情、新建需求/需求详情等页面的路由不带 `meta.menu`，不进顶部菜单，由菜单项或页面跳转进入。功能测试与接口测试均为独立框架页，进入后子模块在框架内部切换，不再依赖顶部菜单。

#### 2.5.1 功能测试工作区

功能测试采用独立的框架页（FunctionalTestingPage）承载，路由 `/workspace/projects/functional-testing`。页面内部分为左右结构：左侧为模块侧栏白卡（el-menu，含需求列表、测试用例、测试评审、测试计划、测试环境五个入口，需求列表为首位子项并常驻展示），右侧为主内容卡，按选中项渲染 RequirementListPage、TestCasePage、ReviewListPage、PlanListPage、FtEnvironmentPage。侧栏与内容卡等高并排，当前选中项为浅蓝底胶囊高亮；该路由下业务布局内容区 padding 归零，由页内两张白卡自行成形。

```
┌─────────────────────────────────────────────────────┐
│ ┌──────────────┐  ┌───────────────────────────────┐ │
│ │  需求列表      │  │                               │ │
│ │  测试用例      │  │         子模块内容区            │ │
│ │  测试评审      │  │    (按侧栏选中项渲染对应页面)     │ │
│ │  测试计划      │  │                               │ │
│ │  测试环境      │  │                               │ │
│ └──────────────┘  └───────────────────────────────┘ │
│  ←模块侧栏白卡→      ←──────── 主内容卡 ────────→      │
└─────────────────────────────────────────────────────┘
```

子模块切换只更新 `?tab=cases|reviews|plans|requirements|ft-environments` 查询参数，不新增路由；刷新或外部链接经 `?tab=` 还原，默认进入测试用例。侧栏入口按成员归属与业务状态呈现，不按权限码显隐；测试环境入口的数据接口沿用既有成员归属与项目角色校验，不新增 RBAC 权限码。处于用例文档编辑态时切换子模块或离开页面需二次确认，取消则停留在原页面。

#### 2.5.2 接口测试

接口测试为独立框架页（ApiTestingPage），路由 `/workspace/projects/api-testing`，与功能测试同构：左侧模块侧栏白卡 + 右侧内容卡，子模块经 `?tab=` 还原，菜单项常驻展示且不按业务权限码过滤。主菜单：快速调试、接口管理、Mock 服务、测试场景、测试报告、定时任务；「项目设置」分组：环境管理、函数管理、公共组件。测试报告分享页 `/share/api-report/:id` 为公开路由，不经本框架页。

#### 2.5.3 缺陷管理

独立页面（BugListPage），包含看板和列表两种视图：视图切换按钮组、状态快捷筛选（全部、未修复的、由我创建、指派给我、由我修复、由我关闭）、关键字搜索与更多筛选（状态、类型、严重等级、优先级）弹层；看板按状态分列，列间拖拽按四态状态机流转状态，拖至「已解决」弹解决对话框，其余合法目标列弹说明输入，非法目标列置灰不可落。相关操作页为提交缺陷与缺陷详情（见 2.6）。

#### 2.5.4 模块树与项目上下文状态

- **模块树**：`ProjectModuleTree` 组件封装 el-tree，逻辑下沉到 `useProjectModuleTree`。`assetType=testcase` 为文档模式：目录可新建、重命名、删除与拖拽排序，用例文档为叶子节点，点击文档在右侧打开脑图，切换已打开文档需二次确认；顶部关键字过滤命中后自动展开祖先链。`assetType=interface|scene` 为筛选模式：只有目录节点，点击目录仅过滤父页列表。树数据来自 `GET /api/project/modules?assetType=`，状态（treeData、loading、currentDocId）由 composable 持有，组件通过 emit 通知页面选中项。
- **项目上下文状态**：活动项目 ID 与名称由 auth store 持有并持久化（`robotest_active_project`），切换或退出空间时先清空项目；请求层按 URL scope 注入 `X-Active-Workspace`、`X-Active-Project` 头，活动项目 ID 不出现在 URL 与请求体中（C4）。导航模式与顶部菜单由 nav store 从当前路由 `meta.mode`、`meta.menu` 派生，`dynamicMenuItems` 即当前模式下的菜单项。


### 2.6 路由规划

项目域路由均挂在业务布局（BusinessLayout）下，`meta.mode` 为 `project`；带 `meta.menu` 的路由同时是顶部动态菜单注册项（见 2.5）。

| 路由 | 页面 | 菜单/校验 | 说明 |
| --------------------------------------------- | ------------------ | ---------------- | ------------------------------------ |
| `/workspace/projects/dashboard` | 项目工作台（DashboardPage） | 不进菜单；数据接口 `project:view` | 进入项目默认落地页，展示统计、快捷入口与最近动态 |
| `/workspace/projects/functional-testing` | 功能测试框架页（FunctionalTestingPage） | 菜单「功能测试」；业务免 RBAC 权限码校验 | `?tab=cases\|reviews\|plans\|requirements\|ft-environments` 切换子模块，默认测试用例 |
| `/workspace/projects/reviews` | 评审列表（ReviewListPage） | 不进菜单；业务免 RBAC 权限码校验 | 独立直达路由，内容同功能测试「测试评审」子模块 |
| `/workspace/projects/reviews/:reviewId` | 评审详情（ReviewDetailPage） | 不进菜单；业务免 RBAC 权限码校验 | 快照树 + 评审标记/评论 |
| `/workspace/projects/plans` | 计划列表（PlanListPage） | 不进菜单；业务免 RBAC 权限码校验 | 独立直达路由，内容同功能测试「测试计划」子模块 |
| `/workspace/projects/plans/:planId` | 计划详情（PlanDetailPage） | 不进菜单；业务免 RBAC 权限码校验 | 快照树 + 执行跟踪 |
| `/workspace/projects/requirements` | 需求列表（RequirementListPage） | 不进菜单；业务免 RBAC 权限码校验 | 旧路径重定向至 `/workspace/projects/functional-testing?tab=requirements` |
| `/workspace/projects/requirements/create` | 新建需求（RequirementCreatePage） | 不进菜单；业务免 RBAC 权限码校验 | 页头吸顶，创建成功进入需求详情 |
| `/workspace/projects/requirements/:requirementId` | 需求详情与编辑（RequirementDetailPage） | 不进菜单；业务免 RBAC 权限码校验 | 查看/编辑双态，属性与变更记录页签 |
| `/workspace/projects/api-testing` | 接口测试框架页（ApiTestingPage） | 菜单「接口测试」；业务免 RBAC 权限码校验 | `?tab=` 还原子模块 |
| `/workspace/projects/interfaces/:interfaceId` | 接口定义编辑（旧路由） | 不进菜单；业务免 RBAC 权限码校验 | 重定向至 `/workspace/projects/api-testing?tab=interfaces`（`new` 转 `action=create`） |
| `/workspace/projects/bugs` | 缺陷管理（BugListPage） | 菜单「缺陷管理」；业务免 RBAC 权限码校验 | 看板/列表视图 |
| `/workspace/projects/bugs/create` | 提交缺陷（BugCreatePage） | 不进菜单；业务免 RBAC 权限码校验 | 禅道式表单，重现步骤 Markdown 编辑 |
| `/workspace/projects/bugs/:bugId` | 缺陷详情（BugDetailPage） | 不进菜单；业务免 RBAC 权限码校验 | 状态流转、日志与附件 |

项目上下文入口为项目列表 `/workspace/projects`（workspace 模式，菜单权限 `project:view`）：「进入项目」时写入活动项目并跳转 `/workspace/projects/dashboard`；工作空间设有默认项目时切换空间也直接进入工作台。


## 3. 错误码补充

| 错误码 | 说明 |
| --- | --- |
| 1000011010 | 测试计划不存在 |
| 1000011011 | 评审不存在 |
| 1000011012 | 非发起人不能执行该操作 |
| 1000011013 | 计划关闭时存在未执行用例 |
| 1000011014 | 节点版本冲突，请刷新后重试 |
| 1000011015 | 只有用例节点可标记评审结果 |
| 1000011016 | 只有关联的用例节点可标记执行结果 |
| 1000011017 | 默认根节点不可执行 |
| 1000011020 | 仅未开始或进行中的计划可阻塞 |
| 1000011024 | 仅已阻塞的计划可恢复 |
| 1000011025 | 计划已阻塞，请先恢复后再操作 |
| 1000011026 | 评审已完成，无法执行该操作 |
| 1000011027 | 计划已结束，无法执行该操作 |

AI 执行与功能测试环境管理错误码（1000011031–1000011060 号段），清单见 `docs/04-detailed-design/03-function-testing/09-ai-ui-testing.md` 3.12。

缺陷相关错误码（1000012xxx 系列）：

| 错误码        | 说明                  |
| ---------- | ------------------- |
| 1000012001 | 缺陷状态流转不合法           |
| 1000012003 | 重开缺陷时必须填写说明         |
| 1000012004 | 关闭缺陷时必须填写关闭说明       |
| 1000012005 | 处理人不在当前工作空间中        |
| 1000012011 | 解决缺陷时必须选择解决方案       |
| 1000012012 | 解决方案不合法             |
| 1000012013 | 解决方案为重复缺陷时必须指定原始缺陷 |
| 1000012014 | 指定的原始缺陷不存在或不合法      |
| 1000012015 | 所属模块不存在或不属于当前项目     |
| 1000012016 | 缺陷已确认，无需重复确认        |
| 1000012017 | 仅激活状态的缺陷可确认         |
| 1000012018 | 缺陷类型不合法             |
| 1000012019 | 缺陷已关闭，不可编辑         |
| 1000012020 | 解决缺陷时必须填写备注说明       |
| 1000012021 | 拒绝缺陷时必须填写说明         |
| 1000012022 | 关联用例或计划标识不合法        |

---

**文档结束**

## 分册-章节对照表

| 分册 | 文件 | 覆盖章节 |
|---|---|---|
| 总览 | `02-project-workspace-overview.md` | 1. 引言、2. 数据设计（2.1 数据库表设计、2.2 通用约定、2.2.1 项目域上下文边界、2.3 评审/执行记录与状态更新、2.4 访问控制、2.5 总体布局（2.5.1 功能测试工作区、2.5.2 接口测试、2.5.3 缺陷管理、2.5.4 模块树与项目上下文状态）、2.6 路由规划）、3. 错误码补充 |
| 项目工作台 | `03-project-workspace-workbench.md` | 1. 项目工作台接口（1.1 获取项目工作台数据、1.2 项目动态数据、1.3 项目工作台页面）、2. 约束与实施说明 |
| 测试用例管理 | `04-project-workspace-test-case.md` | 1. 测试用例管理接口、2. 文档创建与默认根节点、3. 脑图实时协作（3.1 用例管理页） |
| 测试评审管理 | `05-project-workspace-test-review.md` | 1. 测试评审管理接口、2. 快照生成与裁剪（2.1 评审列表页、2.2 评审详情页） |
| 测试计划管理 | `06-project-workspace-test-plan.md` | 1. 测试计划管理接口、2. 同步最新用例（2.1 计划列表页、2.2 计划详情页） |
| 用例资产管理 | `07-document-management.md` | 1. 引言、2. 数据设计、3. 接口详细设计、4. 业务逻辑设计（4.3 页面集成与状态分支）、5. 实施说明 |
| 脑图组件 | `08-mindmap-component.md` | 1. 概述、2. 技术选型、3. 组件架构、4. 数据模型与模式映射、5. 工具栏设计、6. 右键菜单设计、7. 评审状态与执行状态展示、8. 关联 Bug 标签与跳转、9. 评论功能、10. 初始化加载流程（10.4 状态分支）、11. 实时协作设计、12. 与后端交互总结、13. Vue 组件代码骨架、14. 实施要点 |
| 缺陷管理 | `../04-bug-management/02-project-workspace-bug.md` | 1. 缺陷管理接口（1.13 缺陷管理页、1.14 提交缺陷页、1.15 缺陷详情页） |
| AI 执行与环境管理 | `09-ai-ui-testing.md` | 1. 引言、2. 数据设计、3. 接口详细设计、4. 业务逻辑设计、5. 前端设计、6. 实施说明 |

---

## 修改记录

| 版本 | 日期 | 说明 |
| --- | --- | --- |
| V1.0 | 2026-10-02 | 对齐前端实现：模块划分与总体布局、项目态路由与顶部菜单注册、模块树与项目上下文状态、数据表口径及分册-章节对照表 |
| V1.0 | 2026-10-18 | 功能测试域表名登记并统一改用 `ft_` 域前缀：`test_plan*` / `test_review*` / `test_case_node` / `test_case_document` → `ft_plan*` / `ft_review*` / `ft_case_node` / `ft_case_document`，索引同步 `idx_ft_*` |
| V1.0 | 2026-10-03 | 分册-章节对照表与交叉引用一致性复检 |
| V1.0 | 2026-10-20 | 2.4 访问控制口径更新：计划同步、完成、阻塞、恢复与删除统一按业务归属规则校验，删除计划仍限负责人 |
| V1.0 | 2026-11-13 | 功能测试侧栏子项对齐实际实现：「需求池」更名为「需求列表」并居首位，组件名更正为 RequirementListPage，路由表补新建/详情两行与 `/requirements` 重定向说明 |
| V1.0 | 2026-11-18 | 移除功能测试、需求管理、接口测试与缺陷管理的 RBAC 权限码口径：2.4 改为登录/项目成员归属校验与业务规则说明，顶部菜单、框架页入口及路由表不再按业务权限码过滤 |
| V1.0 | 2026-11-18 | 移除重规划状态机制对应的错误码 1000011028 |
| V1.0 | 2026-11-20 | 2.1.2 `ft_case_node` 字段清单补 `requirement_id` 及对应索引（用例关联需求改为节点字段存储） |
| V1.0 | 2026-11-25 | 2.1 执行环境与结果口径（环境存 `ft_environment.id`、结果新增 `skipped` 与 `source`）、2.1.15 新表指针、2.4 免 RBAC 覆盖环境与 AI 执行、2.5.1/2.6 测试环境子模块、3 错误码号段指针、分册-章节对照表 |
| V1.0 | 2026-11-27 | 2.1.5 / 2.1.6 快照表字段类型对齐 PostgreSQL（uuid / boolean / timestamp / varchar），明确节点 type 为结构化冻结类型；2.1.7 结果列改 varchar(20)；2.1.15 补 `ai_runner_instance` 指针 |
| V1.0 | 2026-12-22 | 2.1.15 AI 执行表指针改为 `ai_runner_job`（按需编排任务表替换执行端实例注册表） |
| V1.0 | 2026-11-26 | 2.5 总体布局顶栏入口移除消息中心 |
