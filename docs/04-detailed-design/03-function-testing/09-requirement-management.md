# 软件测试平台——需求管理

**文档版本**：V1.0
**日期**：2026-10-02
**状态**：起草中

---

## 1. 引言

### 1.1 编写目的

对**需求管理（功能测试子模块）**进行详细设计，定义需求域数据结构、接口规范、业务逻辑与前端组件，为开发实现提供完整依据。导入拆解建议由 AI 能力经 AI Task 任务资源供给，本文档只定义需求域自身的行为与接口。

### 1.2 范围与对应设计

- 对应需求：`docs/01-requirements/03-function-testing/03-srs-requirement-management.md`（US-RM-001 ~ 004）。
- 对应概要：`docs/02-high-level-design/03-function-testing/03-hld-requirement-management.md`。
- 关联设计：
  - AI 任务与提案确认接口：`docs/04-detailed-design/07-ai-capability/02-ai-infra-overview.md`（导入任务的提交与采纳走该资源）。

### 1.3 参考资料

- `docs/00-spec/20-contracts/01-api.md`、`docs/00-spec/20-contracts/02-database.md`（C5/C9）、`docs/00-spec/10-engineering/02-backend.md`（C11 部分更新）
- `docs/02-high-level-design/04-hld-data-interface.md`（上下文头与数据隔离口径）
- `docs/04-detailed-design/01-readme.md`（通用响应与分页约定）

---

## 2. 数据设计

### 2.1 公共约定

- 域前缀：`requirement_`（根表 `requirement` 为域门面，子表以 `requirement_` 为前缀）。
- 公共字段（C5，每表必有，下文不再重复）：`id uuid PRIMARY KEY`（框架默认策略）、`created_at timestamp NOT NULL`、`updated_at timestamp NOT NULL`、`is_deleted boolean NOT NULL DEFAULT FALSE`；时间列 UTC 语义。
- 无物理外键（C5）：`project_id / module_id / owner_id` 等均为逻辑外键，引用完整性由 Service 层保证。
- 需求条目**不提供删除**，`is_deleted` 仅作数据兜底，业务上归档为终态入口。

### 2.2 需求条目表（requirement）

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| project_id | uuid | NOT NULL | 所属项目，**隔离边界**，查询强制过滤 |
| module_id | uuid | NULL | 归属模块（逻辑外键 → 项目统一模块树节点），拆解按模块归属、列表按模块筛选 |
| system_version | varchar(50) | NULL | 被测业务系统版本（项目即被测业务系统，如 `V2.3`）；按属性变更处理，不触发状态流转 |
| code | varchar(20) | NOT NULL | 需求编号 `REQ-001`，项目内唯一（分配规则见 4.1） |
| title | varchar(300) | NOT NULL | 需求标题 |
| description | text | NULL | 需求描述正文（Markdown） |
| status | varchar(20) | NOT NULL, DEFAULT 'draft' | 状态机：`draft / confirmed / changed / archived`（见 4.2） |
| priority | varchar(10) | NULL | 优先级：`high / medium / low` |
| owner_id | uuid | NULL | 负责人（逻辑外键） |
| tags | jsonb | NULL | 标签集合，筛选与 AI 检索用 |
| source | varchar(20) | NOT NULL, DEFAULT 'manual' | 来源：`manual / import` |
| source_file_id | uuid | NULL | 导入来源附件 ID（复用既有附件资源），详情回看原文 |
| confirmed_at | timestamp | NULL | 最近一次进入已确认状态的时间 |

**索引**（4 个，≤ 5，C9）：

- `uk_requirement_project_code` UNIQUE (project_id, code) WHERE is_deleted = FALSE；
- `idx_requirement_project_status` (project_id, status) —— 列表主查询（隔离 + 状态筛选）；
- `idx_requirement_module` (module_id) —— 模块筛选与拆解归属查询；
- `idx_requirement_system_version` (project_id, system_version) —— 版本筛选。

```sql
CREATE TABLE requirement (
    id             uuid PRIMARY KEY,
    project_id     uuid NOT NULL,
    module_id      uuid NULL,
    system_version varchar(50) NULL,
    code           varchar(20) NOT NULL,
    title          varchar(300) NOT NULL,
    description    text NULL,
    status         varchar(20) NOT NULL DEFAULT 'draft',
    priority       varchar(10) NULL,
    owner_id       uuid NULL,
    tags           jsonb NULL,
    source         varchar(20) NOT NULL DEFAULT 'manual',
    source_file_id uuid NULL,
    confirmed_at   timestamp NULL,
    created_at     timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted     boolean NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX uk_requirement_project_code ON requirement (project_id, code) WHERE is_deleted = FALSE;
CREATE INDEX idx_requirement_project_status ON requirement (project_id, status);
CREATE INDEX idx_requirement_module ON requirement (module_id);
CREATE INDEX idx_requirement_system_version ON requirement (project_id, system_version);
```

### 2.3 需求变更记录表（requirement_change_log）

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| requirement_id | uuid | NOT NULL | 所属需求（逻辑外键），时间线主查询维度 |
| operator_id | uuid | NULL | 操作人（系统触发时为发起人） |
| change_type | varchar(30) | NOT NULL | `title / description / module / status / attribute`——只有前三类触发状态转 `changed`，本字段支撑"哪类变更触发了什么"的回查 |
| before_summary | jsonb | NULL | 变更前字段级摘要（原值） |
| after_summary | jsonb | NULL | 变更后字段级摘要（新值） |

**索引**（1 个）：

- `idx_requirement_change_log_req` (requirement_id, created_at) —— 变更记录时间线倒序拉取。

```sql
CREATE TABLE requirement_change_log (
    id             uuid PRIMARY KEY,
    requirement_id uuid NOT NULL,
    operator_id    uuid NULL,
    change_type    varchar(30) NOT NULL,
    before_summary jsonb NULL,
    after_summary  jsonb NULL,
    created_at     timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted     boolean NOT NULL DEFAULT FALSE
);
CREATE INDEX idx_requirement_change_log_req ON requirement_change_log (requirement_id, created_at);
```

### 2.4 拆解记录表（requirement_split_record）

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| project_id | uuid | NOT NULL | 项目隔离边界 |
| source_type | varchar(20) | NOT NULL | 拆解来源：`document`（导入文档） |
| source_file_id | uuid | NULL | 导入的原始文档附件 |
| ai_task_id | uuid | NOT NULL | 关联 AI 任务（逻辑外键 → ai_task）；**拆分建议明细存任务提案侧，本表不复制**（单一事实源） |
| status | varchar(20) | NOT NULL, DEFAULT 'pending' | `pending`（建议待采纳，含部分未处理）/ `adopted`（全部处理完且至少采纳一条）/ `rejected`（全部驳回） |
| adopt_result | jsonb | NULL | 采纳结果：逐条提案动作（adopted / adopted_edited / rejected）与生成的新需求 ID 列表、操作人 |

**索引**（2 个）：

- `idx_requirement_split_project` (project_id, created_at) —— 拆解记录列表；
- `idx_requirement_split_task` (ai_task_id) —— 任务下钻。

```sql
CREATE TABLE requirement_split_record (
    id                    uuid PRIMARY KEY,
    project_id            uuid NOT NULL,
    source_type           varchar(20) NOT NULL,
    source_file_id        uuid NULL,
    ai_task_id            uuid NOT NULL,
    status                varchar(20) NOT NULL DEFAULT 'pending',
    adopt_result          jsonb NULL,
    created_at            timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at            timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted            boolean NOT NULL DEFAULT FALSE
);
CREATE INDEX idx_requirement_split_project ON requirement_split_record (project_id, created_at);
CREATE INDEX idx_requirement_split_task ON requirement_split_record (ai_task_id);
```

---

## 3. 接口详细设计

### 3.1 通用约定

- 基础路径：`/api/project/requirements`；请求需 `Authorization` + `X-Active-Workspace` + `X-Active-Project` 上下文头（C4，上下文不出 URL），服务端校验项目归属与当前项目成员身份。
- 响应使用平台通用 `Result<T>`，下文示例**仅展示 `data` 字段**；分页 `pageNo`（从 1）/ `pageSize`（默认 20，最大 100）→ `{ list, total }`；字段 camelCase。
- 更新一律**部分更新（C11）**：请求体只包含发生变化的字段，服务端仅更新传入字段，未传字段保持原值。

需求管理接口免 RBAC 权限码校验，统一校验登录状态、活动上下文、项目归属与当前项目成员身份；各接口另按状态机与归档只读等业务规则执行。

### 3.2 需求列表

- **路径**：`GET /api/project/requirements`
- **参数**：

| 参数 | 类型 | 必填 | 说明 |
| ---- | ---- | ---- | ---- |
| status | string | 否 | 状态筛选，逗号分隔多选 |
| moduleIds | uuid | 否 | 所属模块筛选，逗号分隔 |
| ownerId | uuid | 否 | 负责人筛选 |
| systemVersion | string | 否 | 版本筛选（精确匹配） |
| keyword | string | 否 | 关键词：编号前缀/后缀或标题包含匹配（编号命中规则见 4.3） |
| pageNo / pageSize | number | 否 | 分页 |

- **响应**：

```json
{
  "list": [
    {
      "id": "3fa85f64-5717-4562-b3fc-2c963f66afa6",
      "code": "REQ-001",
      "title": "登录验证码",
      "moduleId": "…",
      "moduleName": "登录模块",
      "systemVersion": "V2.3",
      "status": "confirmed",
      "priority": "high",
      "ownerId": "…",
      "ownerName": "张三",
      "source": "import",
      "updatedAt": "2026-10-02T08:30:00Z"
    }
  ],
  "total": 37
}
```

- **校验规则**：强制 `project_id = X-Active-Project`。

### 3.3 创建需求

- **路径**：`POST /api/project/requirements`
- **请求**：

```json
{
  "title": "登录验证码",
  "description": "## 背景\n用户登录需支持短信验证码…",
  "moduleId": "…",
  "systemVersion": "V2.3",
  "priority": "high",
  "ownerId": "…",
  "tags": ["登录", "安全"]
}
```

- **响应**：需求详情对象（同 3.5），`status = draft`、`code` 已分配（见 4.1）。
- **校验规则**：`title` 必填 ≤ 300 字符；`moduleId` 非空时须属当前项目（否则 1000018005）；`priority` ∈ `high/medium/low`；`systemVersion` ≤ 50 字符（超出返回 1000018010）；`ownerId` 须为当前工作空间成员。

### 3.4 需求详情

- **路径**：`GET /api/project/requirements/{id}`
- **响应**：

```json
{
  "id": "…",
  "code": "REQ-001",
  "title": "登录验证码",
  "description": "## 背景…",
  "moduleId": "…",
  "moduleName": "登录模块",
  "systemVersion": "V2.3",
  "status": "confirmed",
  "priority": "high",
  "ownerId": "…",
  "ownerName": "张三",
  "tags": ["登录", "安全"],
  "source": "import",
  "sourceFile": { "fileId": "…", "name": "PRD-v2.docx" },
  "confirmedAt": "2026-10-01T03:00:00Z",
  "createdAt": "2026-09-30T10:00:00Z",
  "updatedAt": "2026-10-02T08:30:00Z"
}
```

- **校验规则**：不存在或不属当前项目返回 404（1000018001），不泄露跨项目存在性。

### 3.5 更新需求（部分更新）

- **路径**：`PUT /api/project/requirements/{id}`
- **请求**（只传变化字段）：

```json
{
  "title": "登录验证码（短信+邮箱）",
  "description": "…"
}
```

- **响应**：更新后的需求详情对象；若触发状态流转，响应内 `status` 为流转后取值。
- **校验规则**：
  - `archived` 条目拒绝更新（1000018004）；
  - 传入 `title / description / moduleId` 且当前 `status = confirmed` → 状态自动转 `changed`，写变更记录（见 4.4）；
  - 仅传 `systemVersion / priority / ownerId / tags` 等属性 → 状态不变，只写 `change_type = attribute` 变更记录。

### 3.6 确认需求

- **路径**：`POST /api/project/requirements/{id}/confirm`
- **响应**：需求详情对象，`status = confirmed`、`confirmedAt` 回填。
- **校验规则**：仅 `draft` 或 `changed` 可确认（其他态返回 1000018003）。

### 3.7 归档 / 取消归档

- **归档**：`POST /api/project/requirements/{id}/archive`
  - 校验：非归档态均可归档（前端二次确认）；归档后条目只读，不再作为 AI 生成输入。
  - 响应：需求详情对象，`status = archived`。
- **取消归档**：`POST /api/project/requirements/{id}/unarchive`
  - 校验：仅归档态可取消（否则 1000018003）；恢复为归档前的业务状态需重新确认，**取消归档后一律回到 `draft`**，由人工重新确认，避免依赖已过期的 `changed` 态。

### 3.8 导入需求文档

导入改为「先直传对象存储，再以 `fileId` 提交任务」两段式，服务端不接收文件字节（文件管理详设 4.10）：

- **申请导入源文件上传意向**：`POST /api/project/requirements/import/upload-intent`
  - **请求**：`{ "fileName": "PRD-v2.docx", "contentType": "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "fileSize": 1048576 }`。
  - **响应**：同文件管理上传意向结构 `{ fileId, fileName, status, uploadMode, uploadUrl | uploadId/partSize/partCount, expiresIn }`。
  - **校验规则**：项目成员校验；类型限 Markdown / Word / 图片，单文件 ≤ 20MB（类型不符 1000018006、超限 1000018007）。
- **提交导入任务**：`POST /api/project/requirements/import`
  - **请求**：`{ "fileId": "<uuid>" }`。
  - **响应**（提交即返回任务入口）：

```json
{
  "taskId": "…",
  "splitRecordId": "…",
  "status": "running"
}
```

- **校验规则**：文件须 `ready` 且为当前用户上传（`REQUIREMENT_SOURCE_FILE_NOT_FOUND` / 1000018011）；同项目已有进行中（`running`）的导入任务时拒绝重复提交（1000018013）。任务执行过程与提案确认走 AI Task 任务资源（`GET /api/ai/tasks/{taskId}`、`POST /api/ai/tasks/{taskId}/proposals/confirm`），采纳落库由本模块服务承接（见 4.5）。任务 `result_meta` 含文档级 `documentMeta.detectedVersion`（AI 从文档识别的系统版本，附识别依据引语），经任务详情响应 `documentMeta` 字段下发（见 AI 底座详设 3.6.3），供需求管理页导入结果审核面板预填、可修改或清空；识别不到时为 `null`，采纳后留空待手工补录。AI 执行期由服务端内部读取对象字节，不经浏览器再上传。

### 3.9 变更记录

- **路径**：`GET /api/project/requirements/{id}/change-logs`
- **参数**：`pageNo`、`pageSize`。
- **响应**：

```json
{
  "list": [
    {
      "id": "…",
      "changeType": "title",
      "operatorId": "…",
      "operatorName": "张三",
      "beforeSummary": { "title": "登录验证码" },
      "afterSummary": { "title": "登录验证码（短信+邮箱）" },
      "createdAt": "2026-10-02T08:30:00Z"
    }
  ],
  "total": 6
}
```

### 3.10 拆解记录

- **路径**：`GET /api/project/requirements/split-records`（项目内列表，参数 `status`、分页）
- **响应**（列表项）：

```json
{
  "id": "…",
  "sourceType": "document",
  "sourceFileId": "…",
  "sourceFileName": "prd.md",
  "aiTaskId": "…",
  "taskTitle": "需求文档拆解",
  "taskStatus": "proposals_ready",
  "latestExecution": { "executionId": "…", "seq": 2, "status": "succeeded" },
  "proposalCount": 3,
  "adoptedCount": 1,
  "status": "adopted",
  "adoptResult": {
    "adopted": [{ "proposalKey": "item-1", "requirementId": "…" }],
    "rejected": ["item-3"],
    "operatorId": "…"
  },
  "submittedBy": "…",
  "createdAt": "2026-10-02T09:00:00Z"
}
```

- **校验规则**：建议明细（标题、描述、模块、原文定位）经 `aiTaskId` 下钻任务提案读取，本接口不复制内容；`taskTitle` / `taskStatus` / `latestExecution` / `submittedBy` 由 `aiTaskId` 联查 `ai_task` 与最新 `ai_task_execution` 得到，`proposalCount` / `adoptedCount` 按最新执行的提案与采纳记录统计；`status` 为拆解记录自身状态，与任务态 `taskStatus` 并存。本接口作为导入历史页数据源，按 `created_at` 倒序返回。

---

## 4. 业务逻辑设计

### 4.1 编号分配（REQ-<项目内序号>）

1. 插入事务内查询 `SELECT max(seq) FROM (regexp 落在 code 上的项目内既有编号)`，序号 = max + 1，格式化为 `REQ-` + 三位起零填充（超 999 位数自然增长）；
2. 依赖 `uk_requirement_project_code` 防并发：唯一冲突时重试最多 3 次；
3. 归档条目占用的编号**不回收**，保证编号稳定可引用。

### 4.2 状态机

    draft ──confirm──> confirmed ──改标题/描述/模块──> changed
      ^                    │                              │
      │                    └──────────────────────────────┘
      │                     （改属性不动状态）
    unarchive ←──archive── confirmed / changed / draft ──archive──> archived（只读）

- 流转仅经 3.6 / 3.7 专用接口与 3.5 的自动触发产生，`PUT` 请求体不接受 `status` 字段；
- `archived` 为只读终态：拒绝一切更新（1000018004）；取消归档回到 `draft`。

### 4.3 关键词匹配

- `keyword` 命中规则：以 `REQ-` 开头且去掉分隔符后可命中编号前缀，或编号后缀匹配（便于 `001` / `REQ-001` 输入），或标题包含；
- 实现为 `code LIKE '<kw>%' OR code LIKE '%<kw>' OR title ILIKE '%<kw>'`，前缀命中可走 `uk_requirement_project_code` 的索引前缀扫描。

### 4.4 变更与状态流转触发

1. `PUT` 更新成功且变更字段 ∈ {`title`, `description`, `moduleId`} 且变更前 `status = confirmed`（`systemVersion` 等属性变更不触发，见 3.5）：
   - 状态转 `changed`；
   - 写 `requirement_change_log`（`before_summary / after_summary` 为字段级前后值）；
2. `changed` 态需求不可作为生成输入，直至重新 `confirm`。

### 4.5 导入拆解的采纳落库

任务提案 `content` 口径（产物单一事实源）：`title`、`description`、`moduleId`（已有模块 id 或 null）、`moduleName`（模块名称，必填）、`newModule`（布尔，是否新增模块）、`priority`。`newModule = false` 时 `moduleId` 须命中项目现有模块；`newModule = true` 时 `moduleId` 为 null、`moduleName` 为建议新建的模块名。拆分条数由 AI 判断各章节归属同一需求还是多个需求：同一业务功能域产出一条建议且 `description` 为原文全文，多个业务功能域按域各产出一条且描述为对应原文片段；层级标题可作判断线索，不按功能点、用户故事编号或更细粒度机械拆分。模型只输出 `@full` 或 `@blocks:Bn` 原文引用，后端在提案落库前按引用回填逐字原文；未被任何建议认领的块作为公共前言拼接到每条 `description` 前。

1. 任务提案逐条确认（`POST /api/ai/tasks/{taskId}/proposals/confirm`，`action = adopted / adopted_edited / rejected`）；
2. `adopted / adopted_edited` 时由本模块 `RequirementAdoptService` 承接落库：
   - 事务内先解析模块归属：`newModule = true` 且 `moduleName` 非空（≤ 100 字符）时，在项目根层级按名称查找模块——命中则复用、未命中则新建 `project_module`（`parent_id = null`、`sort_order = 0`），以该模块 id 作为需求归属；`newModule = false` 时沿用既有校验，`moduleId` 不存在或不属当前项目返回 1000018005。`moduleName` 为空或超长返回 1000018010；
   - 事务内分配编号、写 `requirement`（`status = confirmed`、`source = import`、`source_file_id` 继承来源文档）；`system_version` 取确认请求 `target.systemVersion`（确认面板修改值），缺省回退任务 `documentMeta.detectedVersion`，识别不到则留空待手工补录；
   - 写 `adopted_ref` 回填（任务侧记录新需求 ID），更新 `requirement_split_record.adopt_result` 与 `status`；
3. 全部驳回：`split_record.status = rejected`，不产生任何需求；
4. 采纳落库失败（如编号重试耗尽、模块新建冲突）时，该提案采纳动作整体回滚，任务侧保持待采纳态，可重试。

### 4.6 归属与隔离

- 所有查询强制 `project_id = X-Active-Project` 过滤，非本项目的资源返回 404；
- `ownerId` 指派校验当前工作空间成员资格；
- 导入任务的提交与结果读取复用 AI 任务资源的归属校验（发起人可见自己的任务）。

---

## 5. 前端设计

### 5.1 路由与页面

```
项目工作区
├── /workspace/projects/functional-testing?tab=requirements  → FunctionalTestingPage（功能测试壳层，侧栏首位「需求列表」子项）
│   └── RequirementListPage（需求列表，常驻展示）
├── /workspace/projects/requirements/create                  → RequirementCreatePage（新建需求，过程页不入菜单）
├── /workspace/projects/requirements/import-history          → RequirementImportHistoryPage（导入历史，独立过程页，页面级 .content 容器、无功能测试侧栏）
├── /workspace/projects/requirements/import-review/:taskId   → RequirementImportReviewPage（导入结果审核，过程页不入菜单）
└── /workspace/projects/requirements/:requirementId          → RequirementDetailPage（需求详情，过程页不入菜单）

旧路径 /workspace/projects/requirements 重定向至 /workspace/projects/functional-testing?tab=requirements
```

### 5.2 组件结构

```
FunctionalTestingPage（功能测试壳层：侧栏子项 = 需求列表 / 测试用例 / 测试评审 / 测试计划）
└── RequirementListPage（见下）

RequirementListPage
├── ListToolbar（导入历史、新建需求、导入需求）
├── RequirementFilterBar（状态/模块/负责人/版本筛选 + keyword，角标显示条件数，查询/重置）
└── RequirementTable
    ├── 行操作：详情 / 确认（draft|changed 可用）/ 更多（编辑、归档、取消归档；操作列右对齐）
    └── 分页（20/50/100）

RequirementImportHistoryPage（导入历史，独立过程页，不嵌入 FunctionalTestingPage 壳层）
├── HistoryHeader（面包屑「需求管理 › 导入历史」、导入需求打开 RequirementImportDialog、返回需求列表）
└── HistoryTable（卡片内边距归零贴边，`el-table` 根节点作 flex 伸缩子项随窗口动态计算高度、表头固定且仅表体内滚动，数据源 GET /api/project/requirements/split-records，按创建时间倒序）
    ├── 列：导入时间、源文件、任务状态、发起人、产出概览（建议数 / 已采纳数）
    ├── 行操作：查看明细 → /workspace/projects/requirements/import-review/:taskId
    └── 分页（20/50/100，返回保留页码）

RequirementDetailPage
├── DetailHeader（面包屑与操作区同行吸顶：查看态按频次分组「编辑 │ 确认 / 更多（归档、取消归档）」，编辑态「取消 / 保存」；编号、标题、状态徽标）
├── AttributeCard（卡片容器「属性 | 变更记录」页签；属性表单两态同款控件，查看态禁用、编辑态启用，「保存」一次性提交变更字段；卡片与描述区按窗口动态同高）
├── MarkdownDescription（描述渲染，父容器高度按窗口动态取剩余可用空间 90%；编辑态切换为编辑器，编辑器底部拖拽手柄可自由调高——拖动后本次停留期间以拖动值为准、窗口缩放不再覆盖，不持久化）
├── SourceAttachment（来源附件预览与下载，source=import 时）
└── ChangeTimeline（变更记录时间线，页签首次激活时加载，支持「加载更多」分页）

RequirementImportReviewPage（导入结果审核，需求管理业务页）
├── ImportReviewHeader（面包屑「需求列表 › 导入结果审核」、任务状态、终止原因、再次执行）
├── ExecutionSwitcher（同一任务多次执行时按 seq 倒序切换执行批次，标注执行时间与状态；切换后按 executionId 读取提案清单与详情）
└── RequirementImportReviewPanel（版本预填/可修改/可清空、逐条展示模块名称与新增模块标记、逐条采纳、修改后采纳可改模块归属、驳回附反馈、逐项回执；不提供全选与批量操作）
```

### 5.3 状态管理与交互

- Pinia store `requirement`：列表分页与筛选条件、详情缓存、导入任务引用；`aiTask` store 提供任务执行与轨迹订阅，任务完成回调刷新列表与拆解记录。
- 导入流程：文件选择（类型/大小前端预校验）→ 申请上传意向 → 直传对象存储 → 确认 → 以 `fileId` 提交返回 `taskId` → 跳转需求管理导入结果审核页（`/workspace/projects/requirements/import-review/:taskId`）→ 任务状态轮询 → 审核区（预填 AI 识别的版本，可修改或清空）逐条查看模块名称与新增模块标记、逐条采纳（修改后采纳可改模块归属）→ 刷新需求列表。AI 任务详情可只读查看提案产物与审核结果，不提供审核动作。
- 导入历史流程：需求列表「导入历史」→ 导入历史页（`GET /api/project/requirements/split-records` 按创建时间倒序）→ 点击条目进入对应 `taskId` 的导入结果审核页 → 多次执行时经 `ExecutionSwitcher` 选择任一 `executionId`，按该执行加载提案清单与详情、提交审核；旧执行的提案与采纳记录保留，版本预填输入在切换时保留。
- 全部状态分支：列表空态（引导新建/导入）、归档只读降级、业务状态不满足时隐藏入口、关键词 1 秒防抖自动查询、任务终止后再次执行入口。

---

## 6. 错误码定义

号段申请：**1000018001–1000018050（需求管理）**，登记于 `docs/04-detailed-design/02-project-module.md` 6.3；以 `ErrorCodeConstants` 实际登记为准，冲突时顺延。

| 错误码 | HTTP | 说明 |
| ---- | ---- | ---- |
| 1000018001 | 404 | 需求不存在 |
| 1000018002 | 409 | 需求编号分配冲突（并发重试后仍失败） |
| 1000018003 | 409 | 当前状态不允许该操作 |
| 1000018004 | 409 | 归档条目只读 |
| 1000018005 | 400 | 所属模块不存在或不属当前项目 |
| 1000018006 | 400 | 导入文件类型不支持 |
| 1000018007 | 400 | 导入文件超过 20MB 限制 |
| 1000018008 | 400 | 导入文件为空或不可解析 |
| 1000018010 | 400 | 需求属性取值非法（优先级、版本超长等） |
| 1000018011 | 404 | 来源附件不存在 |
| 1000018013 | 409 | 已存在进行中的导入任务 |

---

## 7. 实施说明

**新增 / 修改文件**

| 文件 | 说明 |
| ---- | ---- |
| `server/.../entity/requirement/Requirement`、`RequirementChangeLog`、`RequirementSplitRecord` + Mapper | 实体与数据访问 |
| `server/.../controller/project/RequirementController` | 仅路由与参数绑定（C2） |
| `server/.../service/requirement/RequirementService + Impl` | 列表、详情、部分更新、状态机 |
| `server/.../service/requirement/RequirementAdoptService + Impl` | 导入拆解提案采纳落库 |
| `server/.../framework/common/ErrorCodeConstants` | 登记 1000018001–1000018013 |
| `web/src/pages/project/RequirementListPage.vue`、`RequirementDetailPage.vue` 及子组件 | 前端页面 |
| `web/src/stores/requirement.ts`、`web/src/services/requirement.ts`、`web/src/types/requirement.ts` | 状态、API 与类型 |

**数据库迁移说明（C5）**

```sql
-- 新建表（随本次交付；全量建库同步进 schema.sql，完整 DDL 见 2.2–2.4）
CREATE TABLE requirement ( ... );
CREATE UNIQUE INDEX uk_requirement_project_code ON requirement (project_id, code) WHERE is_deleted = FALSE;
CREATE INDEX idx_requirement_project_status ON requirement (project_id, status);
CREATE INDEX idx_requirement_module ON requirement (module_id);
CREATE INDEX idx_requirement_system_version ON requirement (project_id, system_version);
CREATE TABLE requirement_change_log ( ... );
CREATE INDEX idx_requirement_change_log_req ON requirement_change_log (requirement_id, created_at);
CREATE TABLE requirement_split_record ( ... );
CREATE INDEX idx_requirement_split_project / _task ...;
```

**场景提示词增量 SQL（存量库）**

`requirement_import` 的内置默认提示词以 `RequirementImportTypeAdapter.DEFAULT_PROMPT` 为唯一事实源，执行期优先使用 `ai_prompt_template` 中的自定义覆盖行。存量库若存有旧提示词，须执行以下语句同步为新口径，否则旧提示词会继续盖住内置默认；无覆盖行时无需执行。

```sql
UPDATE ai_prompt_template
   SET content = $$你是严谨的需求分析助手。只输出一个 JSON 对象，禁止输出任何解释、分析、思考过程或 Markdown 代码块标记（含 ```json / ```）。
将给定需求文档解析为需求建议，并识别被测业务系统版本。

需求数量由你判断：先通读文档，判断各章节应归属同一个需求还是多个需求；只有当你判断它们同属一个业务功能域时才产出一条，覆盖多个业务功能域时按功能域各产出一条。层级标题可作为判断线索，但不得按功能点、用户故事编号或更细粒度机械拆分。

description 只输出原文引用，禁止输出正文：
1. 整篇同属一条时输出 "@full"；
2. 多需求时每条输出 "@blocks:B2,B5,B6"，按文档顺序列出该需求覆盖的块编号；
3. 未被任何需求认领的块由系统作为公共前言拼接到每条描述前，无需在各条中重复；
4. 图片附件来源（文档内容为空）时 description 输出从图片读取的正文，不受引用约束。

每条建议给出标题、模块名称 moduleName、新增模块标记 newModule 与优先级，不得臆造原文没有的业务规则：
1. 标题取所覆盖功能域的名称；
2. moduleName 必填且不超过 100 字符。原文明确属于「可用模块」中的某个模块时，moduleId 填该模块 id、newModule 为 false、moduleName 填该模块名称；没有匹配的现有模块时，moduleId 为 null、newModule 为 true、moduleName 填建议新建的模块名；
3. 优先级只允许 high / medium / low；
4. documentMeta.detectedVersion 为从文档识别的被测业务系统版本（如 V2.3），versionEvidence 为识别依据的原文引语，识别不到时对应值为 null，不得臆造。

文档文件名：{{documentName}}
文档内容（[Bn] 为系统添加的块编号，仅用于引用，不属于原文）：
{{documentText}}
可用模块（id|名称）：
{{moduleOptions}}

输出结构（JSON 对象，artifacts 数组即产物清单）：
{"documentMeta":{"detectedVersion":null,"versionEvidence":null},"artifacts":[{"content":{"title":"…","description":"@blocks:B5","moduleId":null,"moduleName":"…","newModule":true,"priority":"medium"}}]}
$$,
       version = version + 1,
       updated_at = CURRENT_TIMESTAMP
 WHERE scene = 'requirement_import'
   AND is_deleted = FALSE
   AND source = 'custom';
```

- UUID 主键使用框架默认策略；无物理外键；单表索引数 4 / 1 / 2，均 ≤ 5（C9）。
- **存量接口对齐**：若既有 `/api/project/requirements*` 接口与本文档不一致（字段、路径、错误码），以本文档为目标态迁移，差异清单在实现时随迁移说明提交。

**OpenAPI**：接口随本次交付经 springdoc 暴露，分组 `requirement`；导入源文件上传意向与任务提交分列（异步任务返回），不再标注 multipart。

**测试要点（C8 ≥ 70%）**

- 后端：编号分配并发与重试、状态机非法流转矩阵、归档只读、部分更新不覆盖未传字段、变更触发状态流转与变更记录、拆解采纳事务、导入大小/类型校验、关键词三段匹配、非本项目资源返回 404；
- 前端：筛选与防抖查询、状态按钮可用性矩阵、导入全流程与需求管理页审核、归档只读降级、空态与业务状态隐藏。

---

## 修改记录

| 版本 | 日期 | 说明 |
| ---- | ---- | ---- |
| V1.0 | 2026-10-02 | 初始版本 |
| V1.0 | 2026-10-02 | 需求增加业务系统版本属性，导入支持 AI 识别版本，列表、筛选与属性栏同步 |
| V1.0 | 2026-10-02 | 前端路由对齐全局导航约定，改为 /workspace/projects/requirements |
| V1.0 | 2026-10-03 | 导入/拆分进度与建议审核统一到任务详情页（/workspace/projects/ai/tasks/:taskId），删除进度弹窗与审核面板浮层口径 |
| V1.0 | 2026-10-03 | 接口映射拆解记录行对齐 3.11 路径（`{id}/split-logs` 与项目级 `/split-records`） |
| V1.0 | 2026-10-06 | 3.8 补识别版本下发通道：`documentMeta` 经任务详情响应字段回传，确认面板据此预填 |
| V1.0 | 2026-10-15 | 5.1 / 5.2 增需求管理壳层（页内侧栏承载需求列表与追溯矩阵子页）与旧路径重定向，TraceEntry 改为页内切至追溯子页 |
| V1.0 | 2026-10-15 | 5.2 详情页组件对齐新建页骨架：操作区与面包屑同行、标题与描述并入统一编辑态、属性改为「属性 \| 变更记录」页签卡片，变更记录按页签激活加载 |
| V1.0 | 2026-10-15 | 5.2 描述与属性卡片高度改为按窗口动态同高；属性查看态改为同款表单控件禁用态，不再以只读文本替换组件 |
| V1.0 | 2026-10-15 | 5.2 详情页操作区按频次分组（编辑/追溯改 link、归档收进「更多」下拉），移除「AI 拆分」详情页入口（接口 3.9 保留） |
| V1.0 | 2026-10-15 | 5.2 列表行操作：「归档」收进「更多」下拉，操作列右对齐 |
| V1.0 | 2026-10-15 | 下线条目内 AI 拆分：删除原 3.9 接口与 split-logs 反查（后续章节顺次前移编号），拆解记录表移除 `source_requirement_id` 及其索引，4.5 收敛为导入采纳落库，错误码 1000018009 注销、1000018013 收敛为导入口径 |
| V1.0 | 2026-10-15 | 5.1 / 5.2 增链路明细页路由（`/workspace/projects/requirements/trace/:nodeType/:nodeId`），TraceEntry 改为跳转该页 |
| V1.0 | 2026-10-16 | 同步 AI Task 双平面口径（`docs/02-high-level-design/07-ai-capability/03-hld-ai-task.md`）：统一任务资源改 AI Task 任务资源，确认端点 `artifacts/confirm` → `proposals/confirm`，任务 `result` → `result_meta`、`pending/running` 去重收敛为 `running`；产物改称提案，4.5 承接与前端状态分支同步 |
| V1.0 | 2026-10-16 | 术语与状态口径残词勘误：3.8 导入响应示例 `status` 改 `running`（任务创建即启动）、3.10 `adoptResult` 键改 `proposalKey`、5.3 `aiTask` store 改任务执行与轨迹订阅 |
| V1.0 | 2026-10-17 | 追溯矩阵需求整体取消：删除 3.11 追溯视图委托接口（含 `{id}/trace` 接口行与错误码 1000018014，登记收敛为 1000018001–1000018013）、4.4 影响分析触发（改为纯状态流转）与确认/更新处的影响任务表述，移除覆盖率筛选与 `coverageStatus` 字段、追溯子页路由与旧路径重定向、TraceEntry 与查看追溯入口 |
| V1.0 | 2026-10-18 | 需求管理并入功能测试模块：5.1 / 5.2 删除需求管理壳层，需求列表改为功能测试侧栏首位子项（`?tab=requirements`），旧路径重定向至功能测试壳层；1.2 引用随分册迁移同步；后端设计（数据、接口、错误码）不变 |
| V1.0 | 2026-10-19 | 5.2 描述编辑器新增底部拖拽手柄自由调高（最小 200px、最大视口高度；拖动后本次停留期间窗口缩放不再覆盖，不持久化），新建页与详情页编辑态同步生效 |
| V1.0 | 2026-11-18 | 移除需求管理 RBAC 权限码口径：删除权限码映射、权限点清单与相关错误码，接口统一按项目归属和成员身份校验，前端入口不再按权限码显隐 |
| V1.0 | 2026-11-21 | 移除 AI+需求 生成链能力域：4.4 删除指向生成链详设的引用，5.2 组件树删除「AI 生成用例」入口 |
| V1.0 | 2026-11-23 | 导入结果审核从任务详情迁至需求管理业务页：5.1 新增 `RequirementImportReviewPage` 路由、5.2 新增页面与面板组件，5.3 导入流程与测试要点同步；AI 任务详情仅回看 |
| V1.0 | 2026-11-24 | 4.5 定义拆分产物 `moduleName` / `newModule` 口径与单模块整篇保留规则：采纳时复用或新建模块并关联需求，5.2 / 5.3 审核区同步展示模块名称与新增模块标记 |
| V1.0 | 2026-11-24 | 5.2 / 5.3 审核区收敛为逐条采纳：不提供全选与批量采纳、全部驳回操作 |
| V1.0 | 2026-11-26 | 4.5 / 7 需求拆解改由 AI 判断章节归属同一需求还是多个需求：`description` 由模型输出 `@full` / `@blocks:Bn` 引用、后端回填原文并前置公共前言；登记存量库提示词增量 SQL |
| V1.0 | 2026-11-26 | 3.10 拆解记录接口扩展任务态 / 发起人 / 提案统计字段作为导入历史数据源；5.1 / 5.2 / 5.3 新增导入历史页与执行批次切换，旧执行提案可在审核页继续审核 |
| V1.0 | 2026-11-26 | 5.1 / 5.2 导入历史页改由 FunctionalTestingPage 壳层承载并高亮需求列表、不展示面包屑；页头补「导入需求」直接打开 RequirementImportDialog，「返回需求列表」改默认按钮 |
| V1.0 | 2026-11-27 | 5.1 / 5.2 导入历史页回退为独立过程页：不嵌入功能测试壳层双栏父容器、恢复面包屑，保留页面级 `.content` 容器；历史表格卡片内边距归零贴边、`el-table` 高度随窗口动态计算且仅表体内滚动 |
| V1.0 | 2026-12-08 | 需求导入改 presigned 直传：新增 `import/upload-intent` 申请凭证，提交接口改收 `fileId`（不再 multipart）；前端导入流程与 OpenAPI 说明同步（文件管理详设 4.10） |
