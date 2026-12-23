# 软件测试平台——AI 能力详细设计总览

**文档版本**：V1.0
**日期**：2026-11-27
**状态**：起草中

---

## 1. 引言

### 1.1 编写目的

对 **AI 能力模块的 AI 底座**进行详细设计：定义 AI 域 14 张表的 DDL、AI 配置与用量接口、AI Task 任务资源（任务 · 执行 · 轨迹 · 提案）及通用约定，作为三个能力域分册（智能助手、缺陷分析、辅助功能）的公共事实源；分册只定义各自的接口与业务逻辑，不重复底座约定。任务框架（Agent 执行核、工具注册表、预算护栏、提案采纳）的机制见 `docs/02-high-level-design/07-ai-capability/03-hld-ai-task.md`。

### 1.2 范围与对应设计

- 对应需求：`docs/01-requirements/07-ai-capability/02-srs-ai-capability.md`（总册）及三个分册。
- 对应概要：`docs/02-high-level-design/07-ai-capability/02-hld-ai-capability.md`。
- 能力域分册：[04-ai-assistant](04-ai-assistant.md)、[05-ai-defect-analysis](05-ai-defect-analysis.md)、[06-ai-assisted-features](06-ai-assisted-features.md)。

### 1.3 参考资料

- `docs/00-spec/20-contracts/01-api.md`、`docs/00-spec/20-contracts/02-database.md`（C5/C9、pgvector 约定）、`docs/00-spec/40-security/01-security.md`（密钥与审计）
- `docs/02-high-level-design/04-hld-data-interface.md`（上下文头、`/api/ai` 分类）
- `docs/04-detailed-design/01-readme.md`（通用响应与分页约定）

---

## 2. 数据设计

### 2.1 公共约定

- 域前缀：`ai_`（AI 实现类资源：配置、任务、用量、助手、向量）；任务框架六表收敛 `ai_task_` 前缀（该前缀为框架专用）；索引前缀 `idx_ai_*` / `uk_ai_*`。
- 公共字段（C5，每表必有，下文不再重复）：`id uuid PRIMARY KEY`（框架默认策略）、`created_at timestamp NOT NULL`、`updated_at timestamp NOT NULL`、`is_deleted boolean NOT NULL DEFAULT FALSE`；时间列 UTC 语义。
- 无物理外键（C5）：`model_id / task_id / conversation_id` 等均为逻辑外键，引用完整性由 Service 层保证。
- 本文档全部为**新建表**，随本交付一次性迁移，无存量结构变更。

### 2.2 AI 总开关表（ai_config，单例）

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| enabled | boolean | NOT NULL, DEFAULT FALSE | AI 总开关；关闭后全平台 AI 入口不可用、进行中任务终止（4.2） |
| default_model_id | uuid | NULL | 默认模型（逻辑外键 → ai_model_config），各能力域可覆盖 |
| task_timeout_seconds | int | NOT NULL, DEFAULT 600 | 任务超时，超时由清扫器置失败 |
| task_max_retries | int | NOT NULL, DEFAULT 2 | 自动重试上限（调用失败的短重试，与用户再次执行独立） |

**索引**（1 个）：`uk_ai_config_singleton` UNIQUE ((true)) WHERE is_deleted = FALSE —— 保证单例行。

```sql
CREATE TABLE ai_config (
    id                   uuid PRIMARY KEY,
    enabled              boolean NOT NULL DEFAULT FALSE,
    default_model_id     uuid NULL,
    task_timeout_seconds int NOT NULL DEFAULT 600,
    task_max_retries     int NOT NULL DEFAULT 2,
    created_at           timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at           timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted           boolean NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX uk_ai_config_singleton ON ai_config ((true)) WHERE is_deleted = FALSE;
```

### 2.3 模型配置表（ai_model_config）

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| name | varchar(50) | NOT NULL, UNIQUE | 配置名称（展示用），唯一 |
| provider | varchar(30) | NOT NULL | 供应商类别：`openai / anthropic / azure / gemini / ollama / custom` |
| base_url | varchar(500) | NOT NULL | 模型端点，可为云端 API 或私有化部署 |
| api_key_encrypted | varchar(500) | NOT NULL | 密钥密文（AES 加密存储；接口永不回显，仅支持替换） |
| model_name | varchar(100) | NOT NULL | 实际调用的模型标识 |
| capabilities | jsonb | NOT NULL, DEFAULT '[]' | 能力标签：`chat / vision`（向量能力由独立的 `ai_embedding_config` 承载，不在模型配置中声明）；`vision` 表示支持单图输入，业务端 `imageInput` 由此映射，不新增字段 |
| priority | int | NOT NULL, DEFAULT 100 | 选型排序（能力选型内按 priority 升序取首，见 4.2 模型选型） |
| enabled | boolean | NOT NULL, DEFAULT TRUE | 启停开关 |
| input_price | numeric(14,6) | NOT NULL, DEFAULT 0 | 输入侧每百万 token 单价（0 = 不计价；仅作用量记账值，不设币种口径） |
| output_price | numeric(14,6) | NOT NULL, DEFAULT 0 | 输出侧每百万 token 单价（同上） |
| last_test_at | timestamp | NULL | 最近连通性测试时间 |
| last_test_result | jsonb | NULL | 最近连通性测试结果 `{ success, latencyMs, msg }`；失败时 `msg` 为脱敏后的底层真实原因（见 4.5） |

**索引**（2 个）：

- `uk_ai_model_config_name` UNIQUE (name) WHERE is_deleted = FALSE；
- `idx_ai_model_config_enabled` (enabled, priority) —— 选模型扫描。

```sql
CREATE TABLE ai_model_config (
    id                 uuid PRIMARY KEY,
    name               varchar(50) NOT NULL,
    provider           varchar(30) NOT NULL,
    base_url           varchar(500) NOT NULL,
    api_key_encrypted  varchar(500) NOT NULL,
    model_name         varchar(100) NOT NULL,
    capabilities       jsonb NOT NULL DEFAULT '[]',
    priority           int NOT NULL DEFAULT 100,
    enabled            boolean NOT NULL DEFAULT TRUE,
    input_price        numeric(14,6) NOT NULL DEFAULT 0,
    output_price       numeric(14,6) NOT NULL DEFAULT 0,
    last_test_at       timestamp NULL,
    last_test_result   jsonb NULL,
    created_at         timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted         boolean NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX uk_ai_model_config_name ON ai_model_config (name) WHERE is_deleted = FALSE;
CREATE INDEX idx_ai_model_config_enabled ON ai_model_config (enabled, priority);
```

### 2.4 向量 API 配置表（ai_embedding_config，单例）

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| provider | varchar(30) | NOT NULL | 供应商类别，取值同 2.3 `provider` |
| base_url | varchar(500) | NOT NULL | 向量端点（独立于生成模型，可来自不同供应商） |
| api_key_encrypted | varchar(500) | NOT NULL | 密钥密文（永不回显，仅支持替换） |
| embedding_model | varchar(100) | NOT NULL | 嵌入模型标识 |
| dimensions | int | NOT NULL | 向量维度（决定 `ai_vector_index.embedding` 的列维度） |
| operator | varchar(20) | NOT NULL, DEFAULT 'cosine' | 距离算子：`cosine / l2 / inner_product` |
| index_type | varchar(20) | NOT NULL, DEFAULT 'hnsw' | 索引类型：`hnsw / ivfflat` |
| enabled | boolean | NOT NULL, DEFAULT FALSE | 启停；未启用则 RAG 与相似检测不可用 |
| versions | jsonb | NOT NULL, DEFAULT '[]' | 历史版本记录：`[{ version, embeddingModel, dimensions, operator, retiredAt }]` |
| last_test_at / last_test_result | timestamp / jsonb | NULL | 最近连通性测试；失败时 `last_test_result.msg` 为脱敏后的底层真实原因（见 4.5） |

**索引**（1 个）：`uk_ai_embedding_config_singleton` UNIQUE ((true)) WHERE is_deleted = FALSE。

```sql
CREATE TABLE ai_embedding_config (
    id                uuid PRIMARY KEY,
    provider          varchar(30) NOT NULL,
    base_url          varchar(500) NOT NULL,
    api_key_encrypted varchar(500) NOT NULL,
    embedding_model   varchar(100) NOT NULL,
    dimensions        int NOT NULL,
    operator          varchar(20) NOT NULL DEFAULT 'cosine',
    index_type        varchar(20) NOT NULL DEFAULT 'hnsw',
    enabled           boolean NOT NULL DEFAULT FALSE,
    versions          jsonb NOT NULL DEFAULT '[]',
    last_test_at      timestamp NULL,
    last_test_result  jsonb NULL,
    created_at        timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at        timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted        boolean NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX uk_ai_embedding_config_singleton ON ai_embedding_config ((true)) WHERE is_deleted = FALSE;
```

> **维度变更是重建级变更**（见 4.4）：`ai_vector_index.embedding` 为固定维度列，维度 / 算子变更后旧数据不可继续写入同列——变更时旧版本追加进 `versions`，检索临时置不可用（1000018122），由全量重建任务用新维度重嵌全部实体后恢复。

### 2.5 场景提示词表（ai_prompt_template）

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| scene | varchar(50) | NOT NULL, UNIQUE | 场景编码（如 `requirement_import`、`case_optimize`、`ui_execution_decision`）；一般与任务 `type` 对应，`ui_execution` 的两个场景 `ui_execution_decision` / `ui_execution_verdict` 由处理器在模型调用时直接传入，执行行 `promptScene` 仍记任务类型 |
| name | varchar(100) | NOT NULL | 场景名称（展示用） |
| content | text | NOT NULL | 模板正文，支持 `{{variable}}` 占位 |
| variables | jsonb | NOT NULL, DEFAULT '[]' | 可用变量清单 `[{ name, desc, required }]`，保存时校验占位与清单一致 |
| source | varchar(20) | NOT NULL, DEFAULT 'custom' | `default`（内置默认）/ `custom`（自定义覆盖） |
| version | int | NOT NULL, DEFAULT 1 | 自定义版本号，重置后归 1 |
| updated_by | uuid | NULL | 最近更新人（交互「更新人」列，按用户表回填展示名） |

**索引**（1 个）：`uk_ai_prompt_template_scene` UNIQUE (scene) WHERE is_deleted = FALSE。

```sql
CREATE TABLE ai_prompt_template (
    id         uuid PRIMARY KEY,
    scene      varchar(50) NOT NULL,
    name       varchar(100) NOT NULL,
    content    text NOT NULL,
    variables  jsonb NOT NULL DEFAULT '[]',
    source     varchar(20) NOT NULL DEFAULT 'custom',
    version    int NOT NULL DEFAULT 1,
    updated_by uuid NULL,
    created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted boolean NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX uk_ai_prompt_template_scene ON ai_prompt_template (scene) WHERE is_deleted = FALSE;
```

- 无行即用内置默认模板（代码常量）；自定义覆盖仅影响该场景**后续**调用，不改变已采纳的产出；`reset` 将行恢复为 `source = default`、`version` 归 1（或删除自定义行）。

### 2.6 AI 任务框架表（ai_task_ 域，与 2.7 共六表）

> 任务框架机制见 `docs/02-high-level-design/07-ai-capability/03-hld-ai-task.md`；`ai_task_` 域前缀为框架专用，其他模块不得复用。

#### 2.6.1 任务表（ai_task）

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| type | varchar(30) | NOT NULL | 任务类型，全量枚举见 3.6.1 |
| title | varchar(200) | NOT NULL, DEFAULT '' | 任务标题：提交创建时按「类型描述 - 来源标题」生成（超长截断至 200，见 3.6.1）；执行不改写；存量空串按类型名兜底 |
| status | varchar(20) | NOT NULL, DEFAULT 'running' | `running / proposals_ready / closed / aborted`（`running` 期间执行可挂起 `waiting_confirmation`） |
| project_id | uuid | NULL | 项目内任务的隔离归属（NULL = 不限项目的个人任务；助手解析任务取 `X-Active-Project` 头） |
| workspace_id | uuid | NULL | 执行作用域（助手类任务经 `X-Active-Workspace` 头写入），RAG 限权过滤依据 |
| submitted_by | uuid | NOT NULL | 发起人（创建人）：任务列表作为提交人字段下发（按项目上下文过滤，不按当前用户过滤），完成通知与再次执行的归属 |
| input | jsonb | NOT NULL | 任务输入：源引用 + 参数（存引用不复制全文） |
| result_meta | jsonb | NULL | 文档级元数据（如 `requirement_import` 的 `documentMeta`），供确认面板预填 |
| tokens_in / tokens_out | int | NOT NULL, DEFAULT 0 | 任务级 token 汇总（跨全部执行累加） |
| terminate_code | int | NULL | 终止原因错误码（10 位；用户中止 / 预算耗尽 / 执行错误 / 总开关关闭） |
| terminate_msg | varchar(500) | NULL | 终止原因摘要 |

**索引**（3 个）：

- `idx_ai_task_project` (project_id, created_at) —— 项目任务中心列表；
- `idx_ai_task_submitter` (submitted_by, created_at) —— 按发起人检索与完成通知；
- `idx_ai_task_status` (status, updated_at) —— 任务态筛选与清扫。

```sql
CREATE TABLE ai_task (
    id             uuid PRIMARY KEY,
    type           varchar(30) NOT NULL,
    title          varchar(200) NOT NULL DEFAULT '',
    status         varchar(20) NOT NULL DEFAULT 'running',
    project_id     uuid NULL,
    workspace_id   uuid NULL,
    submitted_by   uuid NOT NULL,
    input          jsonb NOT NULL,
    result_meta    jsonb NULL,
    tokens_in      int NOT NULL DEFAULT 0,
    tokens_out     int NOT NULL DEFAULT 0,
    terminate_code int NULL,
    terminate_msg  varchar(500) NULL,
    created_at     timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted     boolean NOT NULL DEFAULT FALSE
);
CREATE INDEX idx_ai_task_project ON ai_task (project_id, created_at);
CREATE INDEX idx_ai_task_submitter ON ai_task (submitted_by, created_at);
CREATE INDEX idx_ai_task_status ON ai_task (status, updated_at);
```

#### 2.6.2 执行表（ai_task_execution）

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| task_id | uuid | NOT NULL | 所属任务 |
| seq | int | NOT NULL | 同任务内第几次执行（首次 1，再次执行自增） |
| status | varchar(20) | NOT NULL, DEFAULT 'running' | `running / waiting_confirmation / succeeded / aborted` |
| started_by | uuid | NOT NULL | 执行发起人 |
| prompt_scene | varchar(50) | NULL | 实际使用的提示词场景（关联 `ai_prompt_template.scene`），用量按场景归因 |
| model_id | uuid | NULL | 执行期解析的模型（关联 `ai_model_config` 稳定 ID）；**再次执行按最新默认模型重新解析**，不沿用上次执行的模型 |
| plan | jsonb | NULL | AI 在执行开始产出的计划步骤快照（可见思考产物，不作为应用层执行依据） |
| budget | jsonb | NOT NULL | 预算快照 `{maxSteps, maxTokens, maxCost}`，按任务类型默认值签发，只可下调 |
| steps | int | NOT NULL, DEFAULT 0 | 已执行步数（每次工具调用或决策计一步） |
| tokens_in / tokens_out | int | NOT NULL, DEFAULT 0 | 执行级 token 汇总 |
| cost | numeric(14,6) | NOT NULL, DEFAULT 0 | 执行级成本汇总 |
| duration_ms | int | NOT NULL, DEFAULT 0 | 执行时长 |
| terminate_code / terminate_msg | int / varchar(500) | NULL | 终止原因（同任务表口径；预算耗尽 1000018127、执行错误 1000018117） |
| retry_of_execution_id | uuid | NULL | 再次执行时指向原执行（保留原执行与轨迹） |
| heartbeat_at | timestamp | NOT NULL | 执行心跳，超时清扫器扫描依据 |

**索引**（2 个）：

- `uk_ai_task_execution` UNIQUE (task_id, seq) WHERE is_deleted = FALSE —— 同任务内执行序号唯一，同任务至多一个进行中执行由 Service 层保证；
- `idx_ai_task_execution_status` (status, heartbeat_at) —— 超时清扫器扫描。

```sql
CREATE TABLE ai_task_execution (
    id                    uuid PRIMARY KEY,
    task_id               uuid NOT NULL,
    seq                   int NOT NULL,
    status                varchar(20) NOT NULL DEFAULT 'running',
    started_by            uuid NOT NULL,
    prompt_scene          varchar(50) NULL,
    model_id              uuid NULL,
    plan                  jsonb NULL,
    budget                jsonb NOT NULL,
    steps                 int NOT NULL DEFAULT 0,
    tokens_in             int NOT NULL DEFAULT 0,
    tokens_out            int NOT NULL DEFAULT 0,
    cost                  numeric(14,6) NOT NULL DEFAULT 0,
    duration_ms           int NOT NULL DEFAULT 0,
    terminate_code        int NULL,
    terminate_msg         varchar(500) NULL,
    retry_of_execution_id uuid NULL,
    heartbeat_at          timestamp NOT NULL,
    created_at            timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at            timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted            boolean NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX uk_ai_task_execution ON ai_task_execution (task_id, seq) WHERE is_deleted = FALSE;
CREATE INDEX idx_ai_task_execution_status ON ai_task_execution (status, heartbeat_at);
```

#### 2.6.3 轨迹事件表（ai_task_trace_event）

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| execution_id | uuid | NOT NULL | 所属执行 |
| seq | int | NOT NULL | 执行内单调递增序号 |
| event_type | varchar(30) | NOT NULL | `plan / ai_decision / tool_call / tool_result / proposal_emitted / status_change` |
| summary | varchar(500) | NOT NULL | 事件摘要（面向用户展示） |
| detail | jsonb | NULL | 事件明细（工具参数与结果摘要、决策上下文摘要等）；`ai_decision` 事件另含 `rawRequest`（请求摘要）与 `rawResponse`（完整模型响应）两个键，结构见 3.6.4 |

**索引**（1 个）：`uk_ai_task_trace_event` UNIQUE (execution_id, seq) WHERE is_deleted = FALSE —— 轨迹只增不改，游标增量拉取（3.6.4）。

```sql
CREATE TABLE ai_task_trace_event (
    id           uuid PRIMARY KEY,
    execution_id uuid NOT NULL,
    seq          int NOT NULL,
    event_type   varchar(30) NOT NULL,
    summary      varchar(500) NOT NULL,
    detail       jsonb NULL,
    created_at   timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted   boolean NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX uk_ai_task_trace_event ON ai_task_trace_event (execution_id, seq) WHERE is_deleted = FALSE;
```

> **`ai_decision` 事件的 `detail` 扩展键**：`rawRequest` 为请求摘要（`model` 模型标识、`promptScene` 场景、`context` 业务上下文摘要含任务类型 / 来源引用 / 用户反馈、`tools` 工具声明名称清单），不含 system 提示词全文、模型 options 与密钥；`rawResponse` 为完整模型响应（`content` 正文全文、`toolCalls` 工具调用原文数组含 `id/name/arguments`、`finishReason` 结束原因、`usage` token 用量）。两键仅 `ai_decision` 事件写入，其余事件沿用既有摘要字段；字段按原样完整保存、不截断，密钥 / Token 禁止进入任一键。

> **输出修复重试留痕**：修复重试的每次模型调用按既有 `ai_decision` 事件记录（不新增 `event_type`、不改表结构），`summary` 标注「输出校验失败，自动修复重试（第 n/2 次）」；`detail` 在 `rawRequest` / `rawResponse` 之外另含 `repairAttempt`（第几次）与 `validationError`（脱敏后的校验错误摘要）。前端沿用既有 AI 决策事件展示（请求摘要 / 完整响应折叠下钻），不新增状态分支。

#### 2.6.4 提案表（ai_task_proposal）

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| task_id | uuid | NOT NULL | 所属任务 |
| execution_id | uuid | NOT NULL | 所属执行：提案键按执行命名空间——再次执行产生新提案，键与原提案并存不冲突（3.6.4） |
| proposal_key | varchar(100) | NOT NULL | 提案在本次执行产出中的定位键 |
| kind | varchar(50) | NOT NULL | 提案类型（枚举由各分册定义，如 `case_optimize_suggestion`） |
| parent_key | varchar(100) | NULL | 树形提案的父提案键 |
| title | varchar(200) | NOT NULL | 提案标题 |
| content | jsonb | NOT NULL | 结构化产物 + 证据链（结构由各分册定义） |
| confirm_status | varchar(20) | NOT NULL, DEFAULT 'pending' | `pending`（待采纳）/ `not_applicable`（只读建议，无人工确认动作；可按适配器默认写入采纳记录后以 `adopted` 回显） |

> 任务标题在提交创建时生成，执行不改写（规则见 3.6.1）；提案标题独立存储于 `ai_task_proposal.title`，与任务标题无回填关系。

**索引**（2 个）：

- `uk_ai_task_proposal` UNIQUE (execution_id, proposal_key) WHERE is_deleted = FALSE —— 同一次执行内提案键唯一；键在任务内不唯一（再次执行的同名键属不同执行）；
- `idx_ai_task_proposal_task` (task_id, confirm_status) —— 待采纳提案清单。

```sql
CREATE TABLE ai_task_proposal (
    id             uuid PRIMARY KEY,
    task_id        uuid NOT NULL,
    execution_id   uuid NOT NULL,
    proposal_key   varchar(100) NOT NULL,
    kind           varchar(50) NOT NULL,
    parent_key     varchar(100) NULL,
    title          varchar(200) NOT NULL,
    content        jsonb NOT NULL,
    confirm_status varchar(20) NOT NULL DEFAULT 'pending',
    created_at     timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted     boolean NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX uk_ai_task_proposal ON ai_task_proposal (execution_id, proposal_key) WHERE is_deleted = FALSE;
CREATE INDEX idx_ai_task_proposal_task ON ai_task_proposal (task_id, confirm_status);
```

#### 2.6.5 工具注册表（ai_task_tool）

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| tool_code | varchar(50) | NOT NULL, UNIQUE | 工具标识（代码注册，随迁移种子数据落库） |
| name | varchar(100) | NOT NULL | 工具名称（轨迹与确认闸门展示用） |
| task_types | jsonb | NOT NULL | 适用任务类型数组（白名单签发依据；`["*"]` 表示全部类型） |
| param_schema | jsonb | NOT NULL | 参数结构声明（执行前按此校验） |
| side_effect | varchar(20) | NOT NULL, DEFAULT 'readonly' | `readonly / confirmation`；写库与出网副作用禁止注册 |
| enabled | boolean | NOT NULL, DEFAULT TRUE | 停用后不出现在任何白名单 |

```sql
CREATE TABLE ai_task_tool (
    id              uuid PRIMARY KEY,
    tool_code       varchar(50) NOT NULL,
    name            varchar(100) NOT NULL,
    task_types      jsonb NOT NULL,
    param_schema    jsonb NOT NULL,
    side_effect     varchar(20) NOT NULL DEFAULT 'readonly',
    enabled         boolean NOT NULL DEFAULT TRUE,
    created_at      timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted      boolean NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX uk_ai_task_tool ON ai_task_tool (tool_code) WHERE is_deleted = FALSE;
```

### 2.7 采纳记录表（ai_task_adoption）

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| project_id | uuid | NULL | 落库目标项目（确认列表过滤），经请求头上报 |
| task_id | uuid | NOT NULL | 所属任务 |
| execution_id | uuid | NOT NULL | 所采纳提案所属执行（与 `ai_task_proposal.execution_id` 对齐，再次执行的同名提案各自独立采纳） |
| proposal_key | varchar(100) | NOT NULL | 所采纳提案在 `ai_task_proposal` 中的定位键 |
| action | varchar(20) | NOT NULL | `adopted / adopted_edited / rejected` |
| operator_id | uuid | NOT NULL | 确认操作人（审计：AI 产出必经人工采纳） |
| adopted_ref | jsonb | NULL | 采纳落库后的目标实体引用（新建 ID、变更版本），反查"这条用例来自哪个提案" |
| note | varchar(500) | NULL | 驳回 / 编辑原因 |

**索引**（2 个）：

- `uk_ai_task_adoption` UNIQUE (execution_id, proposal_key) WHERE is_deleted = FALSE —— 同一执行内同一提案仅一条采纳记录，重复提交幂等拦截（1000018113）；
- `idx_ai_task_adoption_project` (project_id, created_at) —— 业务模块按项目检索采纳记录。

```sql
CREATE TABLE ai_task_adoption (
    id           uuid PRIMARY KEY,
    project_id   uuid NULL,
    task_id      uuid NOT NULL,
    execution_id uuid NOT NULL,
    proposal_key varchar(100) NOT NULL,
    action       varchar(20) NOT NULL,
    operator_id  uuid NOT NULL,
    adopted_ref  jsonb NULL,
    note         varchar(500) NULL,
    created_at   timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted   boolean NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX uk_ai_task_adoption ON ai_task_adoption (execution_id, proposal_key) WHERE is_deleted = FALSE;
CREATE INDEX idx_ai_task_adoption_project ON ai_task_adoption (project_id, created_at);
```

### 2.8 用量明细表（ai_usage_log）

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| project_id | uuid | NULL | 项目内调用的统计维度；管理端测试等全局调用为 NULL |
| task_id | uuid | NULL | 关联任务（统计 → 单次调用 → 任务详情的下钻链）；助手交互调用为 NULL |
| execution_id | uuid | NULL | 关联执行（归因到具体一次执行；助手交互调用为 NULL） |
| user_id | uuid | NOT NULL | 调用者 |
| model_id | uuid | NULL | 调用的模型，**按模型分组统计**维度；向量 API 调用无模型配置行，为 NULL |
| prompt_scene | varchar(50) | NULL | 场景归因，按场景统计维度 |
| call_type | varchar(20) | NOT NULL | `chat / vision / embedding`（`vision` 为媒体随行的带图调用；向量重建同样计用量） |
| prompt_tokens / completion_tokens / total_tokens | int | NOT NULL, DEFAULT 0 | token 消耗 |
| latency_ms | int | NOT NULL, DEFAULT 0 | 单次调用耗时 |
| status | varchar(20) | NOT NULL | `success / failed` |
| error_code | int | NULL | 失败归因 |
| cost | numeric(14,6) | NOT NULL, DEFAULT 0 | 本次调用成本 = `prompt_tokens / 1e6 × input_price + completion_tokens / 1e6 × output_price`（单价取调用模型的当时配置，4.3；未配置单价恒 0） |

**索引**（3 个）：`idx_ai_usage_log_project` (project_id, created_at)、`idx_ai_usage_log_model` (model_id, created_at)、`idx_ai_usage_log_task` (task_id, execution_id)。

```sql
CREATE TABLE ai_usage_log (
    id                uuid PRIMARY KEY,
    project_id        uuid NULL,
    task_id           uuid NULL,
    execution_id      uuid NULL,
    user_id           uuid NOT NULL,
    model_id          uuid NULL,
    prompt_scene      varchar(50) NULL,
    call_type         varchar(20) NOT NULL,
    prompt_tokens     int NOT NULL DEFAULT 0,
    completion_tokens int NOT NULL DEFAULT 0,
    total_tokens      int NOT NULL DEFAULT 0,
    latency_ms        int NOT NULL DEFAULT 0,
    status            varchar(20) NOT NULL,
    error_code        int NULL,
    cost              numeric(14,6) NOT NULL DEFAULT 0,
    created_at        timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at        timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted        boolean NOT NULL DEFAULT FALSE
);
CREATE INDEX idx_ai_usage_log_project ON ai_usage_log (project_id, created_at);
CREATE INDEX idx_ai_usage_log_model ON ai_usage_log (model_id, created_at);
CREATE INDEX idx_ai_usage_log_task ON ai_usage_log (task_id, execution_id);
```

> 概要设计中的 `AiUsageStat` 为**统计口径实体**，落地为本明细表 + 聚合查询（3.7），不建预聚合表。

### 2.9 助手表（ai_assistant_conversation / ai_assistant_message）

**ai_assistant_conversation（会话，按登录用户归属；`workspace_id + project_id` 归属作用域过滤）**

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| title | varchar(100) | NOT NULL | 会话标题（首问自动生成，可重命名） |
| user_id | uuid | NOT NULL | **归属人 = 唯一隔离维度**：列表与归属可见性只看它；仅本人可见可操作 |
| workspace_id | uuid | NOT NULL | **归属工作空间**（创建时取 `X-Active-Workspace`，创建后不变）：会话列表按当前活跃空间过滤；**不参与归属判定**（可见性与隔离仍只看 `user_id`） |
| project_id | uuid | NOT NULL | **归属项目**（创建时取 `X-Active-Project`，创建后不变）：会话列表按当前活跃项目过滤；发送 / 执行须与头中项目一致（1000018263）；**不参与归属判定** |
| status | varchar(20) | NOT NULL, DEFAULT 'active' | `active / archived` |
| context_snapshot | jsonb | NULL | 会话创建时的活跃工作空间与页面实体引用：默认上下文、预览来源展示、消息 `attachments` 兜底；**不参与归属判定** |

**索引**（1 个）：`idx_ai_assistant_conversation_user_scope` (user_id, workspace_id, project_id, created_at)。

**ai_assistant_message（消息）**

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| conversation_id | uuid | NOT NULL | 所属会话（逻辑外键） |
| role | varchar(20) | NOT NULL | `user / assistant / system / tool` |
| content | text | NULL | 消息正文（Markdown）；流式结束后落盘，断线重连续读 |
| attachments | jsonb | NULL | 用户选中的上下文实体引用集合（可含所属项目标识，属数据引用非 API 上下文） |
| images | jsonb | NULL | 用户随消息上传的图片文件引用集合 `[{ fileId, name }]`（≤3 张，vision 调用的媒体来源，接口见助手分册 3.5） |
| tool_calls | jsonb | NULL | assistant 消息的工具调用载荷（名称与入参），工具结果消息经 `tool_call_id` 与之配对 |
| tool_call_id | varchar(64) | NULL | 工具结果消息（`role = tool`）回指的调用标识，保证 `tool_calls` 后必有回填 |
| intent | jsonb | NULL | 意图预览载荷（列保留但不写入、不暴露） |
| citations | jsonb | NULL | 来源引用集合（只读问答附带的可跳转引用） |
| execution | jsonb | NULL | 执行回执载荷（列保留但不写入、不暴露） |
| status | varchar(20) | NOT NULL, DEFAULT 'done' | `streaming / done / interrupted / error` |

**索引**（1 个）：`idx_ai_assistant_message_conversation` (conversation_id, created_at)。

```sql
CREATE TABLE ai_assistant_conversation (
    id               uuid PRIMARY KEY,
    title            varchar(100) NOT NULL,
    user_id          uuid NOT NULL,
    workspace_id     uuid NOT NULL,
    project_id       uuid NOT NULL,
    status           varchar(20) NOT NULL DEFAULT 'active',
    context_snapshot jsonb NULL,
    created_at       timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at       timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted       boolean NOT NULL DEFAULT FALSE
);
CREATE INDEX idx_ai_assistant_conversation_user_scope ON ai_assistant_conversation (user_id, workspace_id, project_id, created_at);

CREATE TABLE ai_assistant_message (
    id              uuid PRIMARY KEY,
    conversation_id uuid NOT NULL,
    role            varchar(20) NOT NULL,
    content         text NULL,
    attachments     jsonb NULL,
    images          jsonb NULL,
    tool_calls      jsonb NULL,
    tool_call_id    varchar(64) NULL,
    intent          jsonb NULL,
    citations       jsonb NULL,
    execution       jsonb NULL,
    status          varchar(20) NOT NULL DEFAULT 'done',
    created_at      timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted      boolean NOT NULL DEFAULT FALSE
);
CREATE INDEX idx_ai_assistant_message_conversation ON ai_assistant_message (conversation_id, created_at);
```

### 2.10 向量索引表（ai_vector_index，pgvector）

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| project_id | uuid | NOT NULL | **业务归属之一**：先按项目过滤再做向量检索，禁止全库比对 |
| entity_type | varchar(30) | NOT NULL | **业务归属之二**：`requirement / test_case / mindmap_node / bug / review_comment` |
| entity_id | uuid | NOT NULL | 业务实体 ID（逻辑外键，重建时定位源） |
| chunk_index | int | NOT NULL, DEFAULT 0 | 分块序号（同实体多块向量） |
| content | text | NOT NULL | 嵌入原文分块（命中后直接回显上下文） |
| embedding | vector | NOT NULL | 向量本体，列维度取 `ai_embedding_config.dimensions`（建表时以 `vector(n)` 生成） |
| embedding_version | varchar(64) | NOT NULL | 生成时的「模型 + 维度 + 算子」版本标识，审计与重建判断依据 |
| indexed_at | timestamp | NOT NULL, DEFAULT CURRENT_TIMESTAMP | 最近重建时间 |

**索引**（3 个）：

- `uk_ai_vector_index_chunk` UNIQUE (entity_type, entity_id, chunk_index) WHERE is_deleted = FALSE；
- `idx_ai_vector_index_scope` (project_id, entity_type) —— **业务归属过滤先行**；
- `idx_ai_vector_index_embedding` USING hnsw (embedding vector_cosine_ops) —— 向量检索（算子按 2.4 `operator` 取 `vector_cosine_ops / vector_l2_ops / vector_ip_ops`）。

```sql
-- n = ai_embedding_config.dimensions（部署时以配置值生成；变更走 4.4 全量重建）
CREATE TABLE ai_vector_index (
    id               uuid PRIMARY KEY,
    project_id       uuid NOT NULL,
    entity_type      varchar(30) NOT NULL,
    entity_id        uuid NOT NULL,
    chunk_index      int NOT NULL DEFAULT 0,
    content          text NOT NULL,
    embedding        vector({n}) NOT NULL,
    embedding_version varchar(64) NOT NULL,
    indexed_at       timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at       timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at       timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted       boolean NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX uk_ai_vector_index_chunk ON ai_vector_index (entity_type, entity_id, chunk_index) WHERE is_deleted = FALSE;
CREATE INDEX idx_ai_vector_index_scope ON ai_vector_index (project_id, entity_type);
CREATE INDEX idx_ai_vector_index_embedding ON ai_vector_index USING hnsw (embedding vector_cosine_ops);
```

---

## 3. 接口详细设计

### 3.1 通用约定

- 基础路径：`/api/ai`（`docs/02-high-level-design/04-hld-data-interface.md` 2.1 已登记）：
  - **管理配置与用量**（3.2–3.5、3.7）：免 RBAC 权限码校验（登录即可），**不携带**工作空间 / 项目上下文头；
  - **任务**（3.6）：免 RBAC 权限码校验（登录即可提交），仅保留任务归属可见性（3.6.3）；涉及业务数据时按需附 `X-Active-Workspace` / `X-Active-Project`（C4，上下文不出 URL）。
  - **助手**（各分册）：免 RBAC 权限码校验，仅保留会话归属可见性（4.4）；全部接口统一携带 `X-Active-Workspace` + `X-Active-Project`，目标项目取头中项目。
- 响应使用平台通用 `Result<T>`，下文示例**仅展示 `data` 字段**；分页 `pageNo` / `pageSize` → `{ list, total }`；字段 camelCase。
- 密钥字段（`apiKey`）**写入可用、读取永不返回**，列表与详情仅返回 `keyConfigured` 布尔。
- 任务是全部 AI 执行的唯一收口：能力域分册的业务动作统一映射到 3.6 的任务资源，不另设平行的 AI 执行端点。

### 3.2 总开关与全局设置

- **查询**：`GET /api/ai/settings`（免 RBAC 权限码校验，登录即可）

```json
{
  "enabled": false,
  "defaultModelId": "…",
  "defaultModelName": "gpt-x",
  "taskTimeoutSeconds": 600,
  "taskMaxRetries": 2,
  "modelReady": true,
  "embeddingReady": false,
  "available": true
}
```

  - `modelReady / embeddingReady / available` 为入口可见性依据：`available = enabled && modelReady`；RAG 类能力额外要求 `embeddingReady`。

- **业务端可用性**：`GET /api/ai/status`（登录即可，免 RBAC 权限码校验）→ `{ "enabled": true, "modelReady": true, "available": true }`
  - 仅回这三个布尔口径（`available = enabled && modelReady`），供业务端入口显隐；不返回任何配置明细或模型信息。

- **更新**：`PUT /api/ai/settings`（部分更新）

```json
{ "enabled": true, "defaultModelId": "…", "taskTimeoutSeconds": 900 }
```

  - 校验：`defaultModelId` 须存在且启用（否则 1000018104）；`taskTimeoutSeconds ∈ [30, 3600]`、`taskMaxRetries ∈ [0, 5]`（超出由参数校验统一拒绝）；
  - **开关关闭的副作用**（4.2）：存量 `running / waiting_confirmation` 执行批量终止置 `aborted`（`terminate_msg = "AI 总开关关闭"`）；`available` 变为 false 后业务端入口隐藏。

### 3.3 模型配置

- **列表**：`GET /api/ai/models`

```json
{
  "list": [
    {
      "id": "…",
      "name": "gpt-x",
      "provider": "openai",
      "baseUrl": "https://api.example.com/v1",
      "modelName": "gpt-x-mini",
      "capabilities": ["chat", "vision"],
      "priority": 100,
      "enabled": true,
      "inputPrice": 0.5,
      "outputPrice": 1.5,
      "keyConfigured": true,
      "lastTest": { "success": true, "latencyMs": 420, "at": "2026-10-02T08:00:00Z" }
    }
  ],
  "total": 3
}
```

- **创建**：`POST /api/ai/models`

```json
{
  "name": "gpt-x",
  "provider": "openai",
  "baseUrl": "https://api.example.com/v1",
  "apiKey": "sk-…",
  "modelName": "gpt-x-mini",
  "capabilities": ["chat", "vision"],
  "priority": 100,
  "enabled": true,
  "inputPrice": 0.5,
  "outputPrice": 1.5
}
```

  - 校验：`name` 唯一（冲突 1000018103）；`baseUrl` 合法 URL；`apiKey / modelName` 必填；`capabilities ⊆ {chat, vision}`；`inputPrice / outputPrice ≥ 0`（否则 1000018103）。
- **更新**：`PUT /api/ai/models/{modelId}`（部分更新；`apiKey` 传入即替换、不传保持原值）。
- **删除**：`DELETE /api/ai/models/{modelId}`（逻辑删除）——被 `default_model_id` 引用时拒绝（1000018104），须先切换默认模型。
- **连通性测试**：`POST /api/ai/models/{modelId}/test`

```json
{ "success": true, "latencyMs": 420, "msg": "ok" }
```

  - 以该配置发起最小 chat 调用（不计业务用量，计入 `ai_usage_log.call_type = chat`、`task_id = NULL`）；失败返回 1000018105，响应 `msg` 与 `last_test_result.msg` 记录脱敏后的底层真实失败原因（见 4.5），不得仅为错误码通用文案。

### 3.4 向量 API 配置

- **查询**：`GET /api/ai/embedding`

```json
{
  "provider": "openai",
  "baseUrl": "https://api.example.com/v1",
  "embeddingModel": "text-embedding-x",
  "dimensions": 1536,
  "operator": "cosine",
  "indexType": "hnsw",
  "enabled": true,
  "keyConfigured": true,
  "versions": [],
  "requiresReindex": false,
  "lastTest": null
}
```

- **保存（单例创建或更新）**：`PUT /api/ai/embedding`

```json
{
  "provider": "openai",
  "baseUrl": "https://api.example.com/v1",
  "apiKey": "sk-…",
  "embeddingModel": "text-embedding-x",
  "dimensions": 1536,
  "enabled": true
}
```

  - 校验：`dimensions ∈ [64, 4096]`；**`dimensions / operator` 相对原值发生变化** → 旧配置追加进 `versions`，响应 `requiresReindex = true`，由前端引导发起全量重建任务（`type = vector_reindex`）；
- **连通性测试**：`POST /api/ai/embedding/test` → `{ success, dimensions, latencyMs, msg }`；失败返回 1000018107。请求体可选，携带前端表单中尚未保存的配置：

```json
{
  "provider": "openai",
  "baseUrl": "https://api.example.com/v1",
  "apiKey": "sk-…",
  "embeddingModel": "text-embedding-x",
  "dimensions": 1536,
  "operator": "cosine"
}
```

  - 传请求体时以表单值为依据发起最小向量化，**不写回配置字段**；`apiKey` 为空则沿用已保存密钥密文，非空则仅加密用于本次调用（不落库、不回显、不进日志）；不传请求体时沿用已保存配置，兼容旧调用；
  - 合并后 `baseUrl / embeddingModel / dimensions` 仍有缺失 → 按 1000018107 返回「请先保存配置或填写完整测试参数」；实测维度与表单配置不一致时前端提示核对；
  - 成功 / 失败均只把 `lastTest` 写回已保存配置行（尚无配置行时不持久化）；失败响应 `msg` 与 `last_test_result.msg` 记录脱敏后的底层真实失败原因（见 4.5）；调用按 4.3 记 `ai_usage_log.call_type = embedding`、`task_id = NULL`。

### 3.5 场景提示词

- **列表**：`GET /api/ai/prompts`（按 `scene` 升序）
- **详情**：`GET /api/ai/prompts/{scene}` → `{ scene, name, content, variables, source, version, updatedAt }`（无自定义行时返回内置默认内容，`source = default`）。
- **保存**：`PUT /api/ai/prompts/{scene}`

```json
{ "content": "你是测试设计助手，基于需求 {{requirementText}} 生成用例…" }
```

  - 校验：场景已登记（否则 1000018108）；`content` 中全部 `{{变量}}` 必须在 `variables` 清单内且必填变量齐全（否则 1000018109）；保存后 `source = custom`、`version + 1`。
- **重置**：`POST /api/ai/prompts/{scene}/reset` → 恢复内置默认。
- 生效规则：仅影响该场景**后续**任务调用，不改变已采纳的产出。
- 任务场景的默认提示词由类型适配器唯一声明，管理端展示、重置与执行期回落使用同一来源；执行期优先使用已保存的自定义模板。

### 3.6 AI Task 任务资源（任务 · 执行 · 轨迹 · 提案）

> 拆解、用例优化、顺序建议等**目标型 AI 执行**均通过本资源提交与管理（双平面机制见 `docs/02-high-level-design/07-ai-capability/03-hld-ai-task.md`）；助手为对话式执行通道，不走 Agent 循环（分册 04）。各分册只定义 `type` 取值、`input` 结构与提案语义。

#### 3.6.1 任务类型枚举（全量，单一事实源）

| type | 能力域 | input 要点 | 提案 kind | 落库承接 |
| ---- | ---- | ---- | ---- | ---- |
| requirement_import | 需求 | `fileId` | `requirement_suggestion` | 需求模块采纳服务 |
| case_optimize | 辅助 | `nodeIds` | `case_optimize_suggestion` | 用例采纳服务 |
| mindmap_case_generation | 辅助 | `documentId`、`requirementId` | `mindmap_case_suggestion` | 脑图面板采纳（后端只记录状态） |
| plan_order | 辅助 | `planId`、`round?` | `order_suggestion` | 计划排序采纳 |
| review_case_review | 辅助 | `reviewId` | `review_suggestion` | 评审标记写回采纳服务 |
| ui_execution | 功能测试（AI 执行） | `planId`、`scope`、`snapshotRevision`、`environmentId` 必填；`caseIds` 仅在 `scope=selected` 时必填且非空；`modelId?`、`stepActionLimit?`（冻结的结构化用例数据写入 `ai_task.input`；不设批次总量上限） | 无（判定结果不属生成物 / 提案；判定写执行记录，动作明细写 `ui_action_log`，终止原因写 `abort_meta`） | AI 执行服务（功能测试分册 09） |
| bug_draft_suggest | 缺陷 | `title`、`steps?`、`moduleId?` | `bug_draft_suggestion` | 只读建议提案并默认采纳：按提交人写采纳记录，前端覆盖回填新建缺陷表单，不写缺陷业务数据、不调用人工提案确认 |
| assistant_parse | 助手 | `messageId`（对话式工具调用循环，不走 Agent 循环，见分册 04 §4.1） | `intent_preview / answer` | 助手执行接口（分册 04） |
| vector_reindex | 底座（系统） | `scope?`（`entityTypes` 数组：`requirement / testcase / bug`，缺省全量） | 无 | 向量索引重建 |

**AI 执行任务权限口径**：`ui_execution` 批次的发起、取消与轨迹查询仅校验当前用户是否为当前项目成员，不新增 RBAC 权限码、不校验项目角色；**已接受风险**：项目内只读成员亦可编辑环境与发起执行，后续引入只读 / 访客角色时须拆分「查看 / 编辑环境 / 发起执行」三档能力。任务提交与取消复用 3.6 通用资源，输入校验、执行与预算细则见 `docs/04-detailed-design/03-function-testing/09-ai-ui-testing.md`。

**任务标题生成规则（单一事实源）**：提交创建时按「<类型描述> - <来源标题>」生成并写入 `ai_task.title`；类型描述复用任务类型中文名，来源标题按类型从输入指向的来源对象解析（校验阶段已加载来源时直接复用，不重复查询）。来源缺失或解析失败时只保留类型描述；标题整体超长截断至 200 字符（末位以 `…` 标记），与列宽一致。执行成功产出提案不再改写任务标题。

| type | 类型描述 | 来源标题 |
| ---- | ---- | ---- |
| requirement_import | 需求导入 | 需求文档文件名（`fileId` → `FileResource.fileName`） |
| case_optimize | 用例优化 | 用例文档名称（`documentId` → `TestCaseDocument.name`；多节点场景取文档名保证单一来源） |
| mindmap_case_generation | 脑图用例生成 | 需求标题（`requirementId` → `Requirement.title`） |
| plan_order | 计划排序 | 计划名称（`planId` → `TestPlan.name`） |
| review_case_review | AI 评审 | 评审标题（`reviewId` → `TestReview.title`） |
| ui_execution | AI 执行 | 执行计划名称（`planId` → `TestPlan.name`） |
| bug_draft_suggest | 缺陷建议 | 缺陷标题（`input.title`，截断后作为来源标题） |
| assistant_parse | 助手解析 | 会话标题（`messageId` → `AiAssistantMessage.conversationId` → `AiAssistantConversation.title`） |
| vector_reindex | 向量索引重建 | 索引范围（`scope.entityTypes` 映射为「需求 / 用例 / 缺陷」，缺省「全量」） |

每个任务类型在 2.6.5 工具注册表登记**工具白名单**（该类型可用工具集合，执行期 AI 只能调用白名单内工具）；**预算默认值**（`maxSteps / maxTokens / maxCost`）与**输出格式约束**（是否启用 JSON 对象模式，见 4.2）由对应类型适配器声明（`service/ai/task/type/*TypeAdapter`，2.6.5 表无预算列），提交时仅可下调（3.6.2）。

普通目标型任务（上述枚举中除 `assistant_parse / vector_reindex / ui_execution` 外的五类）的首版默认预算统一为 `{maxSteps: 40, maxTokens: 200000, maxCost: 5}`；成本沿用 4.3 的计价单位，请求仅可下调。该默认值不适用于助手、向量重建与 AI 执行策略：`ui_execution` 的适配器不声明批次预算维度，`BudgetGuard` 签发的预算快照为空，步数 / token / 成本闸门对该类型不生效，批次只受步级动作上限约束、不设总量与时长上限（见 `docs/04-detailed-design/03-function-testing/09-ai-ui-testing.md` 4.6）。

`assistant_parse` 与 `vector_reindex` 的首版默认预算由各自类型适配器单独声明：`assistant_parse` 为 `{maxSteps: 5, maxTokens: 200000, maxCost: 5}`（steps 与单消息 5 跳上限一致，分册 04 §4.1）；`vector_reindex` 为 `{maxSteps: 500, maxTokens: 10000000, maxCost: 20}`（steps 按 embedding 批次与索引替换动作计，不按实体逐条计）。两者同样仅可下调，首版值按实际用量另行调优。

#### 3.6.2 提交任务（创建即启动执行）

- **路径**：`POST /api/ai/tasks`（免 RBAC 权限码校验，登录即可提交）
- **请求**：

```json
{
  "type": "requirement_import",
  "input": { "fileId": "…" },
  "budget": { "maxSteps": 40 },
  "waitSeconds": 0
}
```

- **参数**：`type` 必填（枚举见 3.6.1，否则 1000018114）；`input` 按 type 分发校验（否则 1000018115）；`budget` 可选，仅可低于类型默认值，超上限或取值越界返回 1000018126；`waitSeconds ∈ [0, 10]`（否则 1000018123）——**同步等待**：执行在等待期内完成则响应直接携带 `proposals`，超时返回执行中状态转轮询（交互式反馈的快路径；新建缺陷 AI 建议通过 `bug_draft_suggest` 任务使用该快路径，见缺陷分析分册 3.4）。
- **响应**：

```json
{
  "taskId": "…",
  "executionId": "…",
  "type": "requirement_import",
  "title": "",
  "status": "running",
  "budget": { "maxSteps": 40, "maxTokens": 200000, "maxCost": 5 },
  "tokensIn": 0,
  "tokensOut": 0,
  "terminateReason": null,
  "resultMeta": null,
  "proposals": null
}
```

- **校验顺序**：总开关（1000018101）→ 类型 → 输入 → 预算 → 可用模型（1000018118；必需能力选型见 4.2，无候选 1000018124）；RAG 依赖型任务在向量不可用时拒绝（1000018119 / 1000018122）。任务端点免 RBAC 权限码校验（登录即可），仅详情 / 操作的归属可见性按 3.6.3 判定。
- **任务标题**：提交时按 3.6.1 规则生成并入库，执行不改写，列表与详情均下发；存量空标题按类型名兜底。

#### 3.6.3 任务列表与详情

- **列表**：`GET /api/ai/tasks`
  - 参数：`type`、`status`、`pageNo`、`pageSize`；**列表不再按 `ai_task.submitted_by` 过滤当前用户**：附带 `X-Active-Project` 头时返回该项目内全部任务，未附带时不过滤提交人（返回全部任务）；列表项下发 `submittedBy` 供前端展示发起人。
  - 响应列表项：`{ taskId, type, title, status, latestExecution: { executionId, seq, status, steps, budget }, submittedBy, tokensIn, tokensOut, createdAt, terminateReason }`；`title` 为空串（存量任务）时前端按类型名兜底展示。
- **进行中计数**：`GET /api/ai/tasks/running-count`——顶栏指示器轮询专用，统计 `status = running`（含执行挂起）的任务数，过滤口径与列表一致（按项目头过滤，不按提交人过滤）。
  - 响应：`{ "count": 2 }`。
- **按文档 / 节点 / 评审 / 计划查询最近任务**：`GET /api/ai/tasks/{type}/latest`
  - 参数：`documentId` / `reviewId` / `planId`、`nodeId`（可选）；`reviewId` 用于 `review_case_review`（按任务输入的 `reviewId` 匹配），`planId` 用于 `plan_order`（按任务输入的 `planId` 匹配，轮次随任务输入回显），`documentId` 用于其他类型——传 `nodeId` 时按任务输入中的 `documentId` 与 `nodeIds` 匹配（节点级任务），省略 `nodeId` 时仅按 `documentId` 匹配（文档级任务）；返回 `created_at` 最新的一条任务详情（结构同 3.6.3 详情）。
  - 可见范围：当前项目内任意成员提交的任务（`project_id = X-Active-Project`），以及当前用户自己的个人任务（`project_id IS NULL`）；无匹配时 `data` 为 `null`。
  - 用途：用例节点「AI 优化」按节点、脑图「AI覆盖雷达」按当前文档、评审详情页「AI 评审」按评审 id、测试计划详情「执行顺序建议」按计划 id 复用最近一次任务，避免重复发起；仅取最近一次，不回放更早历史。
- **详情**：`GET /api/ai/tasks/{taskId}`
  - 可选参数 `executionId`：指定时 `latestExecution` 与 `proposals` 改为对应执行的摘要与提案清单；未指定时取 `seq` 最大的最新执行。响应始终附 `executions` 列表（全部执行摘要，按 `seq` 倒序），供业务面板切换执行批次。
  - 当前执行的状态、步数、预算消耗与计划步骤摘要（`plan`）随详情下发；`title` 创建时生成、执行不改写（见 3.6.1）；`status = proposals_ready / closed` 时附**最新一次执行**的提案清单摘要（再次执行后旧执行提案不在本清单内，可指定 `executionId` 读取任一执行的提案清单与详情并审核，轨迹仍可回看），`confirmStatus` 已采纳 / 已驳回时附采纳记录 `note`（驳回原因）供 `closed` 态只读回看；`result_meta` 顶层含文档级元数据的任务（如 `requirement_import`）同时附 `documentMeta`，供确认面板预填（见需求管理详设 3.8）；其余任务与非完成态该字段为 `null`，列表项不下发：

```json
{
  "taskId": "…",
  "type": "requirement_import",
  "title": "需求文档拆解",
  "status": "proposals_ready",
  "submittedBy": "…",
  "latestExecution": {
    "executionId": "…",
    "seq": 1,
    "status": "succeeded",
    "steps": 23,
    "budget": { "maxSteps": 40, "maxTokens": 200000, "maxCost": 5 },
    "consumed": { "durationMs": 94000, "tokensIn": 1200, "tokensOut": 3400, "cost": 0.21 },
    "plan": { "steps": ["解析文档", "识别需求条目", "生成提案"] },
    "terminateReason": null
  },
  "executions": [
    { "executionId": "…", "seq": 2, "status": "succeeded", "proposalCount": 3, "createdAt": "…" },
    { "executionId": "…", "seq": 1, "status": "succeeded", "proposalCount": 3, "createdAt": "…" }
  ],
  "tokensIn": 1200,
  "tokensOut": 3400,
  "terminateReason": null,
  "documentMeta": null,
  "proposals": [
    { "key": "req-1", "kind": "requirement_suggestion", "title": "登录验证码", "parentKey": null, "confirmStatus": "pending", "note": null },
    { "key": "req-2", "kind": "requirement_suggestion", "title": "找回密码", "parentKey": null, "confirmStatus": "adopted", "note": null },
    { "key": "req-3", "kind": "requirement_suggestion", "title": "短信登录", "parentKey": null, "confirmStatus": "rejected", "note": "本期不支持短信登录" }
  ]
}
```

- 任务级采纳结果由前端按 `proposals[].confirmStatus` 聚合派生，仅统计 `adopted / adopted_edited / rejected`（`pending` 与无采纳记录的 `not_applicable` 不参与；缺陷建议的默认采纳记录按 `adopted` 参与统计）：全部采纳 → 已采纳，全部驳回 → 已驳回，混合 → 部分采纳；不新增后端字段。任务详情有提案时展示只读审核面板：复用 `AiProposalReviewPanel` 的信息展示结构（头部、导航、产物明细、compare、来源引用、警示），仅禁用审核动作；`closed` 展示聚合结果与确认状态，`proposals_ready` 展示待采纳状态与产物明细。切换时按需调用提案详情端点（`GET /api/ai/tasks/{taskId}/proposals/{proposalKey}`）取完整 `content`，已加载内容缓存复用。
- **提案详情**：`GET /api/ai/tasks/{taskId}/proposals/{proposalKey}` → 单个提案的完整内容（业务面板审核与任务详情只读查看共用，内容结构由各分册定义）；支持可选参数 `executionId`，未指定时在最新一次执行的提案中定位（键按执行命名空间，见 2.6.4），指定时按对应执行定位；旧执行提案据此仍可读取完整内容。业务面板按自身提案清单定位当前项，切换时按 `proposalKey` 与 `executionId` 调用该端点获取当前产物完整信息；任务详情只读区首次展开时按需调用，详情下发时仍只给清单摘要，不做全量拉取。

#### 3.6.4 执行管理与轨迹

- **终止**：`POST /api/ai/tasks/{taskId}/executions/{executionId}/abort` —— 仅 `running / waiting_confirmation` 的执行可终止（否则 1000018127）；执行置 `aborted`、任务置 `aborted`（终止原因「用户中止」）；终止不产生任何提案与落库数据。
- **再次执行**：`POST /api/ai/tasks/{taskId}/executions` —— 任务处于 `aborted`（终止后重跑）或 `proposals_ready`（附反馈重新生成）时可发起；创建新执行实例，`retry_of_execution_id` 指向原执行、`model_id` 按最新默认模型重新解析（选型规则见 4.2），不沿用上次执行的模型；同任务同时至多一个进行中执行；新执行产生新提案（`execution_id` 指向新执行，同名键与原提案并存不冲突，见 2.6.4），原提案与采纳记录保留。`ui_execution` 批次终止（`aborted`）后同样经本端点再次执行：复用 `ai_task.input` 的 `planId` / `scope` / `caseIds` / `environmentId` / `modelId` / 步级上限，按**当前**计划快照、环境与模型重新校验并重新冻结 `ai_task.input`，创建新执行实例（`retry_of_execution_id` 指向原执行）与新的编排任务 `ai_runner_job` 并拉起一次性 Runner，不跳回计划详情、不由业务入口新建任务（细则见 `docs/04-detailed-design/03-function-testing/09-ai-ui-testing.md` 3.8）；`assistant_parse` 仍禁止经本端点重跑。
- **轨迹查询**：`GET /api/ai/tasks/{taskId}/executions/{executionId}/events`——参数 `afterSeq`（游标，默认 0）、`pageSize`（默认 200，上限 500）；响应 `{ items: [ { seq, eventType, summary, detail, createdAt } ], nextSeq, total }`，其中 `total` 为该执行实例的全部轨迹条数（按 `execution_id` 计数，不随 `afterSeq` / `pageSize` 变化），供界面展示真实总条数而非已加载条数。轨迹同时经既有 WebSocket 通道按执行订阅实时推送；前端未接通时以游标轮询兜底。UI 执行（`ui_execution`）不消费 WebSocket 推送，需新增前端轮询逻辑，以本端点的 `afterSeq` 游标轮询取进度（`status_change` 事件的 `detail.kind=ui_progress` / `ui_decompose`）与状态摘要。轨迹只增不改，是通用执行过程审计与回放的事实源；**UI 执行的动作明细事实源为 `ui_action_log`**（功能测试分册 09 2.1.3 / 3.10），本端点在 UI 批次中不重复落动作明细。`ai_decision` 事件的 `detail.rawRequest` / `detail.rawResponse` 随本接口原样下发，供前端展开查看；沿用任务归属可见性，不新增权限码；完整响应可能较大，前端按折叠方式渲染，不进入日志与审计详情。
  - **UI 执行动作明细查询**：`GET /api/ai/tasks/{taskId}/action-logs`（免 RBAC 权限码校验，仅校验项目成员与任务归属）——参数 `executionId?`、`snapshotNodeId?`，按 `(caseSort, seq)` 升序一次性返回该执行全部 `ui_action_log`，不分页；仅 `ui_execution` 类型任务消费，字段结构与错误码见功能测试分册 09 3.10。本端点在 AI 能力总览登记路径与职责，不重复定义报文。

#### 3.6.5 提案确认（采纳 / 驳回）

- **路径**：`POST /api/ai/tasks/{taskId}/proposals/confirm`（免 RBAC 权限码校验，登录且任务可见即可）
- **请求**（批量，部分采纳支持逐条动作与编辑内容；落库目标项目经 `X-Active-Project` 头传递，不出请求体）：

```json
{
  "executionId": "…",
  "items": [
    { "key": "module-1", "action": "adopted" },
    { "key": "case-3", "action": "adopted_edited", "content": { "priority": "high" } },
    { "key": "case-4", "action": "rejected", "note": "与 TC-002 重复" }
  ],
  "target": { "moduleId": "…", "position": "child" }
}
```

- **响应**（回执式，整体 200，逐项成败；请求级错误才返回错误码）：

```json
{
  "results": [
    { "key": "module-1", "action": "adopted", "success": true, "createdId": "…" },
    { "key": "case-3", "action": "adopted_edited", "success": true, "createdId": "…" },
    { "key": "case-4", "action": "rejected", "success": false, "errorCode": 1000018113, "errorMsg": "提案已确认，不可重复操作" }
  ]
}
```

- **校验与事务**：
  - 任务须 `proposals_ready`（否则 1000018111）、提案存在（1000018112，按请求 `executionId` 对应执行的提案定位，未指定时按**最新一次执行**）、未确认过（1000018113，`uk_ai_task_adoption (execution_id, proposal_key)` 兜底）；旧执行提案在任务处于 `proposals_ready` 时可审核，采纳记录归属其自身 `execution_id`，不覆盖新执行提案；
  - **逐项事务**：每项「`ai_task_adoption` 采纳记录 + 业务落库」在同一事务，失败仅该项回滚，其余项继续（部分失败，成功项保留）；
  - 落库由 3.6.1 的承接服务执行；采纳写 `adopted_ref`，驳回写 `note`；全部提案处置完毕后任务转 `closed`；每次动作记审计。

### 3.7 用量统计

- **聚合**：`GET /api/ai/usage/statistics`（免 RBAC 权限码校验，登录即可）
- **参数**：

| 参数 | 类型 | 必填 | 说明 |
| ---- | ---- | ---- | ---- |
| from / to | date | 否 | 时间范围（UTC），默认最近 30 天；`to - from ≤ 366 天`（否则 1000018120） |
| groupBy | string | 否 | `day`（默认）/ `model` / `scene` / `callType` |

- **响应**：

```json
{
  "summary": { "totalCalls": 1523, "failedCalls": 31, "successRate": 0.98, "totalTokens": 4210000, "avgLatencyMs": 1830, "totalCost": 12.34 },
  "series": [
    { "key": "2026-10-01", "calls": 60, "failed": 1, "tokens": 180000, "avgLatencyMs": 1700, "cost": 0.42 }
  ]
}
```

  - `groupBy = model` 时 `key` 形如 `modelId`，响应附 `keyName`（分组展示名）：优先取 `ai_model_config.name`（配置名称），名称缺失时回退 `ai_model_config.modelName`（实际调用的模型标识）；向量 API 调用无模型配置行（`model_id` 为 NULL、`key` 为空串），`keyName` 取当前 `ai_embedding_config.embedding_model`（向量模型标识）。`scene` 同理。

- **下钻**：`GET /api/ai/usage/tasks`
  - 参数：`from / to`、`modelId`、`scene`、`status`、`callType`（`chat / vision / embedding`，按调用类型下钻）、`pageNo`、`pageSize`；
  - 响应列表项：`{ taskId, executionId, type, status, modelName, scene, totalTokens, latencyMs, createdAt }`，点击跳任务详情（3.6.3）。

### 3.8 权限口径

AI 能力域（配置、任务、助手、缺陷分析、辅助功能）全部免 RBAC 权限码校验（登录即可），不设权限点；仅保留任务 / 会话归属可见性（3.6.3、分册 04 4.4）与项目 / 空间成员归属隔离等非 RBAC 控制。AI 执行批次（`ui_execution`）发起、取消与轨迹查询同样仅校验当前用户是否为当前项目成员、不校验项目角色，已接受「只读成员亦可编辑环境与发起执行」风险，详见 3.6.1。

---

## 4. 业务逻辑设计

### 4.1 配置生效与密钥安全

- 配置读取带短 TTL 缓存（≤ 30s）或写后失效通知；任务提交时以最新配置解析模型与提示词（`prompt_scene / model_id` 回写任务，保证用量可归因）。
- `api_key_encrypted` 以 AES 加密落库（密钥管理沿用平台既有密钥派生机制）；接口、日志、审计一律脱敏，只记录"已配置 / 已替换"事件。
- 执行端编排配置（`ai_runner_config`，功能测试分册 09 管理）同为数据库读取、短 TTL 缓存 + 写后失效，不读取配置文件或环境变量；Docker TLS 凭据、私有仓库凭据、Kubernetes kubeconfig 与任务令牌 / 上传凭据签名私钥同样 AES 加密落库、只写不回显、不入日志，签名私钥首次保存由服务端生成。
- 全部配置写操作记审计（操作人、时间、配置项、变更摘要，不含密钥值）。

### 4.2 Agent 执行核与护栏

- **执行入口与策略分派**：九个 type 共用任务与执行资源，由执行入口按类型适配器注册的策略分派，不在 Agent 循环中硬编码任务类型。目标型 AI 任务使用 `AgentExecutionRunner`；`assistant_parse` 委托助手既有 `AssistantToolLoop`，保留消息落库、流式事件与助手确认接口，不再套一层 Agent 循环；`vector_reindex` 使用确定性执行器完成重嵌与索引替换，不由模型决定是否执行；`ui_execution` 使用 AI 执行任务处理器（决策、判定与落库在服务端，执行端只执行动作，见 `docs/04-detailed-design/03-function-testing/09-ai-ui-testing.md` 4.2）。四条路径均使用平台既有异步能力，不保留旧 `TaskHandler` 引擎或兼容双轨。
- **共享执行生命周期**：分派入口统一承接事务提交后的单次启动；各类执行策略共享心跳、预算检查、中止检查、轨迹记录和终态提交机制。终态竞争必须条件写，失败不得继续写提案或重复累计用量；执行成功、提案及任务状态更新须保持事务一致性。助手的澄清与回答仍按分册 04 处理，不转为通用提案确认、不经人工确认落库；向量重建无待采纳提案，成功后任务直接 `closed`。助手调用明细继续遵循 4.3 的独立归因口径。
- **助手与向量策略口径**：`vector_reindex` 豁免 chat 模型选型，仅要求向量能力可用（`embeddingReady`，4.5）；执行期仍受共享成本 / 中止护栏约束，steps 按 embedding 批次与索引替换动作计。`assistant_parse` 的共享 steps 按模型跳计，查询工具执行不额外计步；单消息 5 跳硬上限（分册 04 §4.1）与预算护栏**先到者终止**——预算耗尽走任务中止口径，5 跳用尽仍按助手正常终止。终态竞争失败后到达的迟到模型调用仍写独立 `ai_usage_log`（4.3），但不再改写任务 / 执行汇总与消息终态。
- **调用层（技术口径）**：模型 chat、向量 embedding 与连通性测试调用统一经 Spring AI 2.0.x 执行（传输、序列化、响应解析与内建重试）；平台代码不自实现 HTTP 调用，仅保留门面——按行配置解析、密钥解密、逐次用量记账与 10 位错误码映射。chat 类调用（任务执行核、助手、缺陷建议）经 Spring AI `stream()` 流式读取并聚合响应，平台仅在响应流上编排首 token 超时与空闲超时（首 token 600s、空闲 30s，内置常量、不开放配置；超时按 1000018117 终止），不接管传输层；向量 embedding 与模型连通性测试仍走阻塞式 `call()`。流式调用沿用心跳超时清扫口径（4.2），不改变其判定。声明通道（`chatWithToolDeclarations`）的流式订阅被护栏掐断、上游 5xx 或连接中断时，由门面在逻辑调用层重试（最多 4 次尝试、递增退避 1s / 3s / 8s；仅对连接中断 / 超时 / 上游 5xx / IO 类瞬时故障），仍失败才按 1000018117 终止；delta 通道（助手正文）不重试，避免重放增量污染正文。
- **JSON 对象模式**：终态产出必须是 JSON 对象的任务由类型适配器声明启用（首版仅 `requirement_import`），执行核在每次模型调用的请求上透传该标记（含输出修复重试）；平台经 Spring AI `OpenAiChatOptions.responseFormat(JSON_OBJECT)` 下传 `response_format`，由模型侧保证正文为合法 JSON，禁止解释文字与 Markdown 代码围栏。工具声明与多模态媒体随同一请求正常携带，不因该模式改变工具循环与用量记账；其他任务类型保持默认文本模式。模型不支持该模式时按 4.5 记录真实失败原因，输出校验与固定 2 次修复重试口径不变（见「输出修复重试」）。
- **原文引用回填（`requirement_import`）**：长文档不得要求模型回显正文，否则 JSON 输出会被截断。类型适配器在 `prepare()` 阶段按 Markdown 标题行把原文切成带编号的块（`[Bn]`，仅为寻址、不是需求边界；各块按序拼接严格等于原文），提示词只注入标记版；模型产出几条需求及每条覆盖哪些块均由模型判断，`description` 只输出 `@full` 或 `@blocks:B2,B5` 引用。解析器在提案落库前一次性查表替换为逐字原文：未被任何建议认领的块按原文顺序作为公共前言拼接到每条描述前；非法 / 缺失引用回退整篇原文，保证零数据丢失；图片来源（无文本）保留模型正文。该替换是确定性查表，不做语义解析，不改变提案 / 采纳结构与前端 Markdown 只读渲染口径。
- **模型选型（能力 + 优先级）**：执行启动期按「任务必需能力」解析模型并回写执行行 `model_id`（维持启动时解析、执行不漂移），执行期以执行行 `model_id` 按同一规则复验；必需能力由类型适配器从任务输入派生——`requirement_import` 图片文件、`assistant_parse` 消息附图为 `vision`，`ui_execution` 不派生必需能力，按启用模型可用性选型，判定输入为结构化观察文本、截图仅留证不随行。业务端 `imageInput=true` 与模型配置 `capabilities` 含 `vision` 等价，不新增独立能力字段。解析规则：任务指定模型（启用且满足能力）→ 默认模型（启用且满足能力）→ 必需 `vision` 时在启用且含 `vision` 的模型中按 `priority` 升序取首 → 无候选 1000018124；纯文本调用无候选仍为 1000018118。`ui_execution` 不再把无 `vision` 映射为 1000011051，该码保留为存量兼容、不再由 UI 执行触发。再次执行（3.6.4）不将上次执行 `model_id` 作为指定模型，按同一规则从当前默认模型重新解析；单次执行内的自动短重试（同 `model_id`，见「失败与自动重试」）不受影响。
- **类型适配**：`type → 类型适配器`（每个适配器注册：input 校验器、工具白名单与预算默认值、提案结构定义、落库承接器）；通用执行核是 Agent 循环——AI 自主规划步骤（`plan` 事件入轨迹）、在白名单内选择并调用工具（参数校验 → 作用域鉴权 → [确认型工具触发人工闸门] → 执行 → 结果回喂）、失败自行决定重试 / 改道 / 终止；应用层不在循环内预设业务流程。**`ui_execution` 为例外：注册独立步进式执行策略（每动作一次模型调用、步骤由冻结上下文锚定），不复用通用 Agent tool-loop，仅共享状态机、预算护栏、轨迹、取消与失活清扫**。执行在平台既有异步执行能力上运行，不引入新的外部中间件依赖。
- **预算护栏**：执行启动时按「类型默认值 + 请求下调」签发预算快照（2.6.2）；步数 / token / 成本任一超限即终止执行与任务（`terminate_code = 1000018127`）；预算不可在执行中调高。`ExecutionControl` 在调用后累计基础上提供 `reserve(maxTokens, maxCost) → reservationId`、`commit(reservationId, actualTokens, actualCost)`、`release(reservationId)`：预留不足时拒绝发起调用，调用成功后按实际用量结算，失败 / 终态竞争失败时释放；预留仍受同一预算硬闸约束，不产生第二条预算账。普通任务沿用调用后累计，`ui_execution` 按功能测试分册 09 4.6 在每次模型调用前使用预留。
- **生命周期**：执行 `running →（waiting_confirmation）→ succeeded / aborted`；任务 `running → proposals_ready → closed`，用户中止 / 预算耗尽 / 执行错误 / 总开关关闭时任务置 `aborted`；默认采纳型只读产出（缺陷建议）执行完成即按提交人写采纳记录并 `closed`，轨迹记录「建议已默认采纳」；其余无待采纳提案的只读产出执行完成即 `closed`；心跳超时清扫器按 `task_timeout_seconds` 扫描 `status + heartbeat_at` 索引（2.6.2），超时置 `aborted`（`terminate_code = 1000018117`）。
- **同步等待**：`waitSeconds > 0` 时提交线程等待执行完成，超时返回执行中状态；等待不改变异步语义。
- **失败与自动重试**：模型调用失败先按 `task_max_retries` 自动短重试（同 `model_id`），耗尽后执行终止；用户再次执行走 3.6.4（新执行实例）。重试由 Spring AI 内建重试策略执行，最大尝试次数按 `task_max_retries` 注入，平台不自实现 HTTP 重试循环。流式订阅中断（护栏超时 / 上游 5xx / 连接中断）不在框架 HTTP 重试覆盖范围内，由门面在逻辑调用层重试（最多 4 次尝试、递增退避 1s / 3s / 8s，见「调用层」），与 `task_max_retries` 独立计数，用量仍按一次逻辑调用记账。
- **输出修复重试（固定 2 次）**：仅走 `AgentExecutionRunner` 的目标型任务触发（`assistant_parse`、`vector_reindex` 除外）。类型适配器对产出做结构化校验（JSON 解析、必需字段 / 结构、来源引用），校验失败时由执行核以本次执行同一 `model_id` 发起修复调用——请求携带任务目标与产出约束、原始 `content`、脱敏后的校验错误，要求重新产出合规结构化结果；修复调用按 4.2 调用层与 4.3 用量记账执行，每次计 1 步并计入 token / 成本，与预算护栏共用同一硬闸门。校验通过则继续生成提案；连续 2 次修复仍失败则执行终止（`terminate_code = 1000018129`，`terminate_msg` 按 4.5 记录最后一次校验错误），不产出提案。调用失败短重试与输出修复重试独立计数、互不占用次数，重试期间模型不漂移。修复过程按 2.6.3 的 `ai_decision` 事件留轨迹；修复成功仍产出待采纳提案，不绕过采纳平面。
- **失败原因记录**：执行终止时 `ai_task_execution.terminate_msg` 与 `ai_task.terminate_msg` 写入脱敏后的底层真实失败原因（见 4.5），错误码 `terminate_code` 保持稳定；不得仅以 `1000018117` 等通用文案代替真实原因。
- **总开关联动**：开关关闭 → 新提交拒绝（1000018101）；存量 `running / waiting_confirmation` 执行批量终止置 `aborted`（原因「AI 总开关关闭」）；任务、提案与轨迹数据保留可查。
- **审计**：提交、终止、再次执行、采纳、驳回全部记审计（含任务 ID、执行 ID、提案键、操作人）；轨迹只增不改。
- **决策原始数据留存**：`AiModelClient` 在任务域模型调用处统一采集——请求侧仅保留业务上下文与工具声明摘要（`detail.rawRequest`），响应侧保留聚合后的完整 `content`、工具调用原文、`finishReason` 与 `usage`（`detail.rawResponse`），随当次 `ai_decision` 事件写入轨迹；采集不改动 Spring AI 传输与重试机制，不记录 API Key / Token，不另写日志。请求摘要与完整响应均不做长度截断，沿用项目 / 任务归属可见性（3.8）。`ui_execution` 的决策与判定调用同属任务域，按同一口径写入，其 `rawRequest.context` 为用例上下文与观察摘要（`docs/04-detailed-design/03-function-testing/09-ai-ui-testing.md` 4.5）。

### 4.3 用量记录

- 每次模型 / 向量调用（成功与失败）写一条 `ai_usage_log`：延迟为调用端到端耗时，token 以响应账单为准（缺省按字符估算并标记）；执行级汇总累加到 `ai_task_execution.tokens_in / tokens_out / cost` 并同步累加任务级汇总，明细经 `task_id / execution_id` 归因（2.8）；带图（媒体随行）的模型调用记 `call_type = vision`（2.8）；`ui_execution` 的截图仅留证、不随模型请求发送，其决策与判定调用记 `call_type = chat`。
- 成本 `cost` 按调用模型的当时单价计：`prompt_tokens / 1e6 × input_price + completion_tokens / 1e6 × output_price`，连通性测试等无任务调用同样计价；单价未配置（0）时 `cost = 0`。
- 任务的多次调用（解析、生成、后处理）各记一条明细并共享 `task_id`；助手交互调用 `task_id = NULL`、`prompt_scene` 归因到助手场景——单条消息的工具调用循环每跳各记一条，判别与查询跳归因 `assistant_parse`、末跳回答生成归因 `assistant_answer`。
- 统计查询按 UTC 日期分组；失败率 = `failed / total`；空区间补 0（前端图表不出现断点）。

### 4.4 RAG 与向量索引维护

- **写侧**：业务实体变更事件（需求保存、用例保存、缺陷保存等）触发分块重嵌——按实体维度 upsert（`entity_type + entity_id` 旧分块先逻辑删除）；归档与逻辑删除的实体**移出索引**，不再被检索。重嵌在业务事务提交后以独立事务执行，失败只记 `WARN`（含实体类型、ID 与失败原因）并保留已提交的业务数据——脑图节点帧持久化等写入不因向量底座故障回滚或丢帧；索引滞后由 `vector_reindex` 全量重建补偿。未配置 / 未启用 / 全量重建中静默跳过。
- **读侧（限权）**：检索先按业务归属过滤——项目内任务与助手类任务均取 `project_id = X-Active-Project`（助手为项目级能力，经头传递）——**再**执行向量相似检索；范围外数据不得进入任何 AI 上下文。
- **维度 / 算子变更**：置向量能力不可用（查询返回 1000018122）→ 提交 `vector_reindex` 全量重建（新 `embedding_version`）→ 完成后恢复；重建期间依赖检索的能力提示不可用，**不降级为无引用生成**。

### 4.5 降级与容错

- 模型不可用 / 超时 / 限流 → 执行终止置 `aborted` 并给出原因（`1000018117`，文案见「失败原因口径」），可再次执行；配置页连通性测试失败给出摘要与排查提示。
- **失败原因口径**（单一事实源）：所有模型 / 向量调用失败落点——任务终止原因（`terminate_msg`）、连通性测试摘要（`last_test_result.msg`）、助手 SSE `error.msg` 与服务端日志——统一保留底层失败原因，而非仅记录 `1000018117` / `1000018105` / `1000018107` 等错误码通用文案：
  - **提取**：优先取异常链顶层的业务消息；仅当其为通用包装文案时，沿 cause 链取最深层根因消息，必要时拼接为「顶层原因: 根因」摘要（复用 migoo `ExceptionUtils`）；项目通用包装词表由平台维护。
  - **脱敏**：`Authorization` / `Bearer` / `api_key` / `token` / `sk-` 等凭据及密钥值替换为占位符；不记录原始异常对象、堆栈或完整请求 / 响应体（遵循 `docs/00-spec/40-security/01-security.md` 6.4）。
  - **截断**：按落点既有长度上限截断——`terminate_msg` 500 字符、`last_test_result.msg` 300 字符，超出保留前缀；SSE `error.msg` 沿用助手事件载荷上限。
  - **日志**：服务端日志记录异常类型与脱敏后的原因，不打印密钥、令牌与原始堆栈；同一失败在日志与用户可见落点使用同一份脱敏原因。
- 图片（vision）调用在提交期无可用视觉模型 → 快速失败（`1000018124`），不静默丢图；执行期已回写模型失效时按选型规则复验（4.2），无候选同码失败。该分支适用于 `requirement_import` / `assistant_parse` 等图片随行任务，不适用于 `ui_execution` 的纯文本判定。
- 向量 API 未配置或未启用 → `embeddingReady = false`，RAG 问答、相似检测等依赖检索的能力入口不可用并说明原因。
- 总开关关闭 → `available = false`，业务端 AI 入口隐藏；既有数据（提案、采纳记录）全部保留可查。

---

## 5. 前端设计

### 5.1 管理端路由（AI 配置中心）

```
/admin
└── /ai                        → AiSettingsPage（AI 配置与用量，/admin/ai 重定向 /admin/ai/models）
    ├── 页头全局项（SettingsSwitch、DefaultModelSelect）与重建引导条（requiresReindex 全宽横幅），跨分组常驻
    ├── /models     模型配置区块（ModelListTable + ModelEditDialog + 连通性测试）
    ├── /embedding  向量 API 区块（EmbeddingForm + 维度变更重建引导）
    ├── /prompts    场景提示词区块（ScenePromptTable + PromptEditor + 重置）
    ├── /runner     执行端编排区块（RunnerOrchestratorForm + 连接测试，字段与接口见功能测试分册 09 2.1.6 / 3.11）
    └── /usage      用量分析区块（UsageRangePicker + UsageChart + TaskDrillTable）
```

### 5.2 业务端组件与状态

```
顶栏 AI 任务指示器（AppLayout 层，项目模式 + AI 可用时显隐）
└── 进行中任务数角标（15s 轮询 running-count，0 时不显示角标），点击跳任务中心

任务中心（项目工作区 /workspace/projects/ai/tasks → AiTaskCenterPage）
├── TaskFilter（类型/状态筛选，列表为项目内全部任务）
└── TaskTable（任务标题（创建时生成，存量空则类型名兜底）、发起人、执行摘要、终止原因、终止 / 再次执行，「详情」跳转详情页）

任务详情页（/workspace/projects/ai/tasks/:taskId → AiTaskDetailPage）
├── ExecutionPanel（执行区：预算消耗、当前步骤、终止原因、终止 / 再次执行）
├── PlanTimeline（AI 计划步骤时间线，随轨迹更新）
├── TraceEventList（轨迹事件流，WS 实时推送 + 游标轮询兜底；AI 决策事件可展开查看 `detail.rawRequest` 请求摘要与 `detail.rawResponse` 完整响应，复用折叠 JSON 展示；响应 `content` 先按 JSON 解析（含剥离 Markdown 代码围栏后重试）再展示，失败保留原文，复制内容与展示一致）
└── AiProposalReviewPanel（readonly：复用审核面板信息展示，去掉审核动作；任务详情只读查看提案产物与审核结果）
    ├── AdoptionCard（卡片头 + 展开/收起，首次展开按需拉取提案详情）
    └── ProposalDetailView（按任务类型解析 content：描述、结构化字段、来源引用、既有 vs 建议对照与警示，复用 ProposalCompareView）
```

- Pinia store：
  - `aiAdmin`：设置、模型、向量、提示词、用量、执行端编排配置（仅管理端装载）；
  - `aiTask`：任务轮询（详情 `GET /api/ai/tasks/{id}` 按 2s 间隔轮询，仅 `running`（进行中）继续，状态非进行中即停止）、轨迹事件增量拉取（`events?afterSeq=`，WS 推送时即时合并）、任务中心列表、顶栏指示器进行中计数（`GET /api/ai/tasks/running-count` 按 15s 间隔轮询，随业务布局装载/卸载启停）；
- 提案处置统一在业务面板完成：`requirement_import` 在需求管理页导入结果审核区（见 `docs/04-detailed-design/03-function-testing/09-requirement-management.md`），`review_case_review` 在评审详情页 AI 评审面板（见分册 07），`case_optimize` / `mindmap_case_generation` 在脑图面板（见分册 06）。任务详情页展示执行过程、轨迹、提案产物与审核结果，只读查看，不渲染审核动作。
- 密钥输入框：`keyConfigured = true` 时显示占位「已配置（输入新值以替换）」，提交为空则不修改；执行端编排页的 TLS 凭据、仓库密码、kubeconfig 同口径，签名私钥仅显示「已生成」不提供输入。

### 5.3 状态分支

- 配置未就绪（`available = false`）：业务端 AI 入口隐藏或置灰并提示"AI 能力未启用/未配置模型"；执行端编排未配置或不可用时，AI 执行入口展示编排不可用提示并禁止发起（`no_runner` / 1000011042）；
- 执行端编排配置页：首次配置空表单、已配置表单、敏感值只写不回显、连接测试成功 / 失败（失败展示脱敏原因且不阻塞保存）、未保存编辑离开拦截（交互见 `docs/05-interaction-design/07-ai-capability/02-ai-admin-ui.md`）；
- 任务态：执行中（步数与预算消耗、当前步骤）、挂起（待人工批准副作用）、待采纳（只读展示提案产物与待采纳状态，无审核动作）、已结束（任务级结果标识 + 只读展示提案产物与已采纳 / 已驳回结果）、已终止（原因 + 再次执行；有提案时可只读回看，无提案不展示回看区）；
- 用量空区间补 0、图表加载与无数据态；向量重建中的 `requiresReindex` 引导条。

---

## 6. 错误码定义

号段申请：**1000018101–1000018150（AI 配置与任务框架）**，登记于 `docs/04-detailed-design/02-project-module.md` 6.3；以 `ErrorCodeConstants` 实际登记为准，冲突时顺延。各能力域分册错误码号段见其对应章节（助手 251–279、缺陷分析 281–299、辅助功能 301–329）。

| 错误码 | HTTP | 说明 |
| ---- | ---- | ---- |
| 1000018101 | 403 | AI 能力未启用（总开关关闭） |
| 1000018102 | 404 | 模型配置不存在 |
| 1000018103 | 400 | 模型配置参数非法 |
| 1000018104 | 409 | 默认模型引用冲突（不可删除或停用默认模型） |
| 1000018105 | 502 | 模型连通性测试失败 |
| 1000018106 | 400 | 向量 API 配置参数非法 |
| 1000018107 | 502 | 向量 API 连通性测试失败 |
| 1000018108 | 404 | 提示词场景不存在 |
| 1000018109 | 400 | 提示词模板校验失败（变量缺失或非法） |
| 1000018110 | 404 | 任务不存在 |
| 1000018111 | 409 | 任务状态不允许该操作 |
| 1000018112 | 404 | 任务提案不存在 |
| 1000018113 | 409 | 提案已确认，不可重复操作 |
| 1000018114 | 400 | 不支持的任务类型 |
| 1000018115 | 400 | 任务输入参数非法 |
| 1000018117 | 500 | 模型服务调用失败（不可用、超时或限流） |
| 1000018118 | 400 | 未配置可用模型 |
| 1000018119 | 400 | 向量 API 未配置或未启用，检索能力不可用 |
| 1000018120 | 400 | 用量查询时间范围非法 |
| 1000018122 | 409 | 向量索引不可用（全量重建中） |
| 1000018123 | 400 | 同步等待参数超限（0–10 秒） |
| 1000018124 | 400 | 未配置支持视觉能力的已启用模型 |
| 1000018125 | 404 | 执行不存在 |
| 1000018126 | 400 | 执行预算参数非法（超类型默认上限或取值越界） |
| 1000018127 | 409 | 执行已结束，不可终止（预算耗尽终止原因亦用此码） |
| 1000018128 | 409 | 用户中止（终止原因专用码：abort 端点执行与任务的 terminate_code） |
| 1000018129 | 500 | AI 输出校验失败且修复重试耗尽（终止原因专用码） |

失败类错误码（1000018105 / 1000018107 / 1000018117）仅标识失败类别，响应 `msg` 与落盘原因按 4.5「失败原因口径」记录脱敏后的底层真实原因。

---

## 7. 实施说明

**新增 / 修改文件**

| 文件 | 说明 |
| ---- | ---- |
| `server/.../entity/ai/*`（14 实体）+ Mapper | 实体与数据访问 |
| `server/.../controller/ai/AiConfigController`、`AiModelController`、`AiEmbeddingController`、`AiPromptController`、`AiUsageController`、`AiRunnerConfigController` | 管理配置路由（仅路由，C2；执行端编排路由实现见功能测试分册 09 3.11） |
| `server/.../controller/ai/AiTaskController` | 任务资源路由（任务 / 执行 / 轨迹 / 提案） |
| `server/.../service/ai/config/*`、`service/ai/task/*`、`service/ai/rag/*` | 配置、Agent 执行核（循环 · 工具注册表 · 预算护栏 · 轨迹 · 提案采纳）、向量索引服务；执行端编排配置服务实现见功能测试分册 09 4.1 |
| `server/.../service/ai/task/type/*TypeAdapter` | 各 `type` 的类型适配器（input 校验、工具白名单与预算默认、提案结构、落库承接，分册实现） |
| `server/.../framework/common/ErrorCodeConstants` | 登记 1000018101–1000018129 及各分册号段 |
| `server/pom.xml` | 引入 Spring AI 2.0.x（BOM + openai 模块）：模型 / 向量 HTTP 调用全量由框架执行（WP-4.6），替代自实现调用 |
| `web/src/pages/admin/AiSettingsPage.vue`、`web/src/pages/project/AiTaskCenterPage.vue`、`AiTaskDetailPage.vue` 及组件 | 管理端配置中心、任务中心与任务详情页 |
| `web/src/stores/aiAdmin.ts`、`aiTask.ts`、`web/src/services/ai.ts`、`web/src/types/ai.ts` | 状态、API 与类型 |

**数据库迁移说明（C5）**

```sql
-- 全部为新建表，完整 DDL 见 2.2–2.10；全量建库同步进 schema.sql
-- 向量列维度 n 以 ai_embedding_config 配置值生成（初始部署默认 1536）
CREATE TABLE ai_config / ai_model_config / ai_embedding_config / ai_prompt_template / ai_task / ai_task_execution / ai_task_trace_event / ai_task_proposal / ai_task_adoption / ai_task_tool / ai_usage_log / ai_assistant_conversation / ai_assistant_message / ai_vector_index ( ... );

-- 存量库补列（首次建库随 schema.sql 直接含列，无需本迁移）
ALTER TABLE ai_task ADD COLUMN title varchar(200) NOT NULL DEFAULT '';
ALTER TABLE ai_model_config ADD COLUMN input_price numeric(14,6) NOT NULL DEFAULT 0;
ALTER TABLE ai_model_config ADD COLUMN output_price numeric(14,6) NOT NULL DEFAULT 0;
ALTER TABLE ai_usage_log ADD COLUMN cost numeric(14,6) NOT NULL DEFAULT 0;
```

- `ai_task.title` 存量行默认空串且不做历史回填，新任务创建时按 3.6.1 规则生成；列表对存量空串按类型名兜底；
- UUID 主键使用框架默认策略；无物理外键；单表索引数均 ≤ 5（C9）；
- 依赖：PostgreSQL + pgvector 扩展启用（`docs/00-spec/20-contracts/02-database.md` 既定决策）；未启用 pgvector 时仅向量索引表不可建，AI 配置、任务与用量功能不受影响（RAG 类能力按 4.5 降级）。

**OpenAPI**：接口随本次交付经 springdoc 暴露，分组 `ai`；`apiKey` 字段标注 writeOnly；`waitSeconds` 与 SSE（助手分册）单独标注。

**测试要点（C8 ≥ 70%）**

- 后端：单例配置唯一性、密钥不回显与替换语义、默认模型引用校验、执行状态机与预算超限终止、心跳超时清扫、工具白名单越权拒绝、轨迹只增与游标增量、同步等待超时转异步、提案确认逐项事务与幂等冲突、总开关关闭批量终止、用量聚合口径（空区间补 0）、向量限权过滤（跨工作空间不可检索）、维度变更重建流程、输出修复重试（校验失败修复成功 / 2 次耗尽终止、修复计入步数与用量、轨迹字段完整、`assistant_parse` 与 `vector_reindex` 不触发）；
- 前端：配置表单校验与密钥占位、任务与轨迹轮询启停、业务面板提案审核操作与任务详情只读回看、用量图表与下钻、`available = false` 各降级分支。

---

## 修改记录

| 版本 | 日期 | 说明 |
| ---- | ---- | ---- |
| V1.0 | 2026-12-23 | 4.2 声明通道流式订阅重试由「一次（退避 1s）」改为「最多 4 次尝试、递增退避 1s / 3s / 8s」，仅对连接中断 / 超时 / 上游 5xx / IO 类瞬时故障重试，用量仍按一次逻辑调用记账。 |
| V1.0 | 2026-11-07 | 明确十一类普通任务首版默认预算 |
| V1.0 | 2026-12-15 | 4.2 声明通道流式订阅在护栏超时 / 上游 5xx / 连接中断时重试一次（delta 通道不重试），用量仍按一次逻辑调用记账。 |
| V1.0 | 2026-11-07 | 4.2 明确注册策略分派：目标型任务走 Agent 循环、助手复用对话循环、向量重建走确定性执行；统一启动、心跳、预算、中止、轨迹与终态事务，不恢复旧任务引擎 |
| V1.0 | 2026-10-02 | 初始版本 |
| V1.0 | 2026-10-02 | 前端路由对齐全局导航约定，改为 /workspace/projects/ai/tasks |
| V1.0 | 2026-10-03 | AI 配置中心改为页头全局项 + 左侧分组导航 + 子路由（/admin/ai/{models,embedding,prompts,usage}） |
| V1.0 | 2026-10-03 | 任务详情抽屉与产物审核面板合并为任务详情页（/workspace/projects/ai/tasks/:taskId → AiTaskDetailPage） |
| V1.0 | 2026-10-03 | 新增业务端可用性查询 `GET /api/ai/status`（登录即可，三布尔口径），供业务端入口显隐 |
| V1.0 | 2026-10-04 | 用量成本口径落地：`ai_model_config` 补 `input_price / output_price` 单价、`ai_usage_log` 补 `cost`，模型接口与用量统计响应补对应字段 |
| V1.0 | 2026-10-04 | 勘误 2.8：`ai_usage_log.model_id` 约束改为 NULL——向量 API 调用按 4.3 记账但无模型配置行 |
| V1.0 | 2026-10-04 | 2.5 补 `updated_by` 列：场景提示词列表「更新人」列的数据来源 |
| V1.0 | 2026-10-04 | 3.7 下钻补 `callType` 筛选参数（`chat / embedding`），支撑按调用类型分组的图表下钻 |
| V1.0 | 2026-10-04 | 3.6.1 补 `vector_reindex` 的 `scope` 语义：`entityTypes` 数组（`requirement / testcase / bug`），缺省全量重建 |
| V1.0 | 2026-10-04 | 调用层技术口径登记：模型 / 向量 HTTP 调用全量迁移 Spring AI 2.0.x（4.2 调用层与重试口径、7 依赖行），平台仅保留门面记账与错误码 |
| V1.0 | 2026-10-06 | 3.6.3 详情响应补 `documentMeta` 下发口径：`result` 顶层含文档级元数据的任务（导入）succeeded 时附带，供确认面板预填识别版本 |
| V1.0 | 2026-10-15 | 双层任务入口落地：3.6.3 补顶栏指示器计数接口 `GET /api/ai/tasks/running-count`，5.2 补指示器与能力页任务中心按钮组件，`aiTask` store 补 15s 计数轮询 |
| V1.0 | 2026-10-15 | 任务类型枚举注销 `requirement_split`（条目内拆分下线，拆解统一由 `requirement_import` 承载），2.5 场景编码示例同步 |
| V1.0 | 2026-10-15 | 模型配置能力标签移除 `embedding`：向量能力由独立的 `ai_embedding_config`（2.4 / 3.4）承载，模型配置的 `capabilities` 收窄为 `{chat, vision}`；2.3 字段说明与 3.3 校验规则同步更新 |
| V1.0 | 2026-10-16 | vision 能力落地（方案见 `docs/06-implementation-plan/04-ai-vision-capability-plan.md`）：2.3 `priority` 改为选型排序、2.9 消息表补 `images` 列、2.8 / 3.7 / 4.3 用量 `call_type` 扩展 `vision`；3.6.2 校验顺序补能力选型、4.2 新增模型选型规则（必需能力派生 + priority 升序扫描）、4.5 补无视觉模型降级、6 登记 1000018124 |
| V1.0 | 2026-10-16 | 助手执行机制切换为工具调用循环（分册 04 §4.1）：2.9 消息表补 `tool_calls / tool_call_id` 两列与 `role = tool`、3.6.1 `assistant_parse` 补执行语义、4.3 补单条消息多跳用量归因 |
| V1.0 | 2026-10-16 | 2.9 会话表补 `workspace_id`（NOT NULL 归属空间，列表按当前活跃空间过滤），索引改为 (user_id, workspace_id, created_at) |
| V1.0 | 2026-10-16 | 2.9 `context_snapshot` 补会话私有项目状态（`projectId / projectName`，仅会话内生效、不改全局、不进请求头） |
| V1.0 | 2026-10-16 | WP-V.5 口径细化：4.2 必需能力派生补 `bug_classify` 批量需结合项目范围解析缺陷集判定（仅查附件元数据，不读字节） |
| V1.0 | 2026-10-16 | 统一任务资源切换为 AI Task 任务资源（双平面，机制见 `docs/02-high-level-design/07-ai-capability/03-hld-ai-task.md`）：2.6 改为框架五表（`ai_task` 去 `progress/phase/result`，新增 `ai_task_execution / ai_task_trace_event / ai_task_proposal / ai_task_tool`），2.7 `ai_artifact_confirm` 改名 `ai_task_adoption`（`artifact_key → proposal_key`），2.8 补 `execution_id` 归因；3.6 重写为任务 · 执行 · 轨迹 · 提案资源（终止 / 再次执行 / 轨迹游标 / 提案确认，状态机 `running → proposals_ready → closed / aborted`），4.2 改为 Agent 执行核与预算护栏，5.2 / 5.3 前端组件与任务态同步，6 补 1000018125–1000018127，7 实体数与迁移清单同步 |
| V1.0 | 2026-10-16 | 术语与状态口径残词勘误：1.2 范围改「14 张 AI 表」，2.6 标题改「与 2.7 共六表」，2.5 / 3.5 生效规则改「不改变已采纳的产出」，3.8 权限 `ai:confirm` 改「AI 提案采纳」 |
| V1.0 | 2026-10-17 | 追溯矩阵需求整体取消：1.2 删除矩阵领域资源说明，3.6.1 注销 `coverage_analysis` / `impact_analysis` 任务类型，3.2 / 3.6.4 / 4.5 / 5.2 移除覆盖状态列、追溯边与追溯子页入口相关表述 |
| V1.0 | 2026-10-19 | AI 任务端点移除后端权限校验：3.1 / 3.6.2–3.6.5 删除 `ai:task` · `ai:confirm` 与任务类型资源权限校验（归属可见性保留），3.8 权限点用途改为前端入口显隐，错误码表注销 1000018116 |
| V1.0 | 2026-10-20 | 新建缺陷建议改实时同步接口（缺陷分析分册 3.5）：3.6.2 `waitSeconds` 同步等待示例移除该场景；3.6.1 `bug_classify` 收窄为存量批量（`bugIds` / 筛选），草稿建议不再走任务 |
| V1.0 | 2026-10-20 | 移除能力页「任务中心」按钮（`AiTaskEntryButton` 组件下线）：3.8 `ai:task` 用途收敛为顶栏指示器，5.2 组件树删除该按钮 |
| V1.0 | 2026-10-27 | 3.6.1 预算默认值落点勘正：工具白名单登记于 2.6.5，预算默认由类型适配器声明（2.6.5 表无预算列），提交仅可下调 |
| V1.0 | 2026-11-07 | 提案与采纳表挂 `execution_id`（再次执行唯一键冲突裁决）：2.6.4 / 2.7 增 `execution_id` 列、uk 改 `(execution_id, proposal_key)`；3.6.3 详情提案清单改「最新一次执行」口径，3.6.4 / 3.6.5 联动（同名键跨执行并存、确认按最新执行定位） |
| V1.0 | 2026-11-07 | 6 补登 1000018128「用户中止」：abort 端点执行与任务的 `terminate_code` 此前无登记码（预算耗尽 127 / 执行错误 117 / 总开关 101 沿用） |
| V1.0 | 2026-11-07 | 助手与向量执行策略裁决落册：3.6.1 补两类首版默认预算与 steps 计法，4.2 补 vector chat 模型豁免、助手 5 跳与预算先到者终止、迟到用量只记明细不改汇总 |
| V1.0 | 2026-11-18 | AI 能力域整体免 RBAC 权限码校验：3.1 / 3.2 / 3.6 / 3.7 / 5.2 移除 `ai:admin` · `ai:task` · `ai:confirm` 与前端权限显隐口径（保留任务归属可见性与项目 / 空间成员校验），2.6.5 工具注册表去 `permission_code` 列，3.8 权限点表改为权限口径说明，6 注销 1000018121，7 删除权限点迁移脚本行 |
| V1.0 | 2026-11-18 | 任务标题与采纳结果回看、可见范围收窄：2.6.1 `ai_task` 加 `title`（执行后由主提案回填），2.6.4 记回填规则，3.6.2 / 3.6.3 响应补 `title` 与提案 `note`（驳回原因）、列表与计数统一按当前用户过滤，5.2 增 `AiTaskAdoptionResultPanel`、5.3 补 `closed` 只读态，7 补存量库增列迁移 |
| V1.0 | 2026-12-22 | AI 配置中心新增「执行端编排」分组（`/admin/ai/runner`）与数据库配置安全口径：路由与组件树、`aiAdmin` store、状态分支、配置生效与密钥安全、实施文件登记同步；配置表 `ai_runner_config` 与接口详情见功能测试分册 09（2.1.6 / 3.11）。 |
| V1.0 | 2026-11-18 | 助手改为项目级能力：2.9 会话表增 `project_id`（NOT NULL，取 `X-Active-Project`）、索引改 `(user_id, workspace_id, project_id, created_at)`、去 `context_snapshot` 会话私有项目，3.1 助手上下文头统一含项目头、4.4 RAG 读侧助手按 `X-Active-Project` 限权，2.6.1 助手解析任务 `project_id` 取头 |
| V1.0 | 2026-11-18 | 辅助功能类型合并：3.6.1 注销 `case_complete` / `case_priority` 与 `case_suggestion` / `priority_suggestion`，改单一 `case_optimize` / `case_optimize_suggestion`；任务类型总数十一类→十类、普通目标型任务九类→八类，场景示例与执行入口统计同步 |
| V1.0 | 2026-11-18 | 3.6.3 新增按节点查询最近任务端点 `GET /api/ai/tasks/{type}/latest`（`documentId` / `nodeId`，项目内成员任务可见），供用例节点 AI 优化复用最近一次任务 |
| V1.0 | 2026-11-18 | AI 任务列表与进行中计数取消当前登录用户过滤：2.6.1 `submitted_by` 与索引说明改为提交人展示 / 按发起人检索，3.6.3 列表与计数改按项目头过滤、无项目头不过滤提交人，5.2 组件树补发起人列 |
| V1.0 | 2026-11-19 | 3.6.3 / 5.2 `closed` 态采纳结果回看改为可展开收起的只读卡片，首次展开按需拉取提案详情并按任务类型解析展示，组件结构同步 |
| V1.0 | 2026-11-19 | 5.2 通用提案审核区改明细卡片直出待处理前 3 条并移除勾选与批量操作；新增 `ProposalCompareView` 三列分区对照组件，回看明细一并复用 |
| V1.0 | 2026-11-19 | 5.2 审核区组件树口径改为只展示当前 1 条待处理提案，确认成功后刷新清单并自动切换下一条 |
| V1.0 | 2026-11-19 | 5.2 审核区扁平化为单卡：组件树移除 ProposalCard 层级，对比组件改卡内轻量三列，动作区右对齐 link |
| V1.0 | 2026-11-19 | 3.6.1 登记辅助域新任务类型 `mindmap_case_generation`（`documentId` + `requirementId` → `mindmap_case_suggestion`，采纳由脑图面板执行、后端只记录状态）；任务类型总数十类→十一类、普通目标型任务八类→九类，4.2 执行入口统计同步 |
| V1.0 | 2026-11-20 | 3.4 向量连通性测试支持携带表单未保存配置：请求体可选、合并后临时向量化不写回配置，空密钥沿用已保存密文，仅刷新 `lastTest`（无配置行不持久化） |
| V1.0 | 2026-11-20 | 3.6.3 `/latest` 查询支持文档级复用：`nodeId` 改可选，省略时仅按 `documentId` 匹配，供脑图「AI覆盖雷达」回显当前文档最近一次生成任务 |
| V1.0 | 2026-11-20 | 3.7 明确按模型分组 `keyName` 的兜底口径：配置名称缺失时回退 `modelName`，向量调用取 `ai_embedding_config.embedding_model` |
| V1.0 | 2026-11-20 | 再次执行模型选型改为按最新默认模型解析、不沿用上次执行 `model_id`：2.6.2 字段说明、3.6.4 再次执行语义、4.2 选型规则同步；自动短重试仍沿用本次执行模型 |
| V1.0 | 2026-11-20 | 4.2 调用层技术口径补充：chat 类调用改经 Spring AI `stream()` 流式读取并聚合响应，平台仅编排首 token / 空闲超时（内置常量、不开放配置）；embedding 与连通性测试仍走阻塞式 `call()`，任务总预算与心跳口径不变 |
| V1.0 | 2026-11-21 | 移除 AI+需求 生成链能力域：1.1 / 1.2 分册口径、2.5 场景示例、2.6.4 提案示例、3.5 提示词规则、3.6 任务类型枚举与接口示例、4.2 执行入口统计、6 错误码号段说明同步删除；任务类型总数十一类→十类、普通目标型任务九类→八类 |
| V1.0 | 2026-11-21 | 移除趋势摘要与存量批量分类：3.6.1 注销 `bug_classify` / `bug_trend_summary` 两类任务（总数十类→八类、普通目标型八类→六类），3.6 目标型执行示例、4.2 必需能力派生与只读产出口径同步收窄 |
| V1.0 | 2026-11-22 | 新增辅助域任务类型 `review_case_review`（`reviewId` → `review_suggestion`，采纳写回评审标记）：3.6.1 任务枚举登记，`/latest` 支持 `reviewId` 复用，细则见 `docs/04-detailed-design/07-ai-capability/07-ai-review.md` |
| V1.0 | 2026-11-22 | 智能助手移除变更类能力：2.9 `intent` / `execution` 列改为存量兼容说明（不产生新数据、表结构不变），4.2 助手策略分派去掉变更预览与人工确认口径 |
| V1.0 | 2026-11-21 | 移除存量重复扫描任务：3.6.1 注销 `bug_duplicate_scan` / `duplicate_group`（总数九类→八类、普通目标型七类→六类），3.6 目标型执行示例与 4.2 执行入口统计改引保留类型 |
| V1.0 | 2026-11-23 | 任务标题改创建时生成：3.6.1 登记「类型描述 - 来源标题」生成规则与八类来源映射，2.6.1 / 2.6.4 / 3.6.2 / 3.6.3 / 5.2 / 7 移除执行回填口径，存量空串仍按类型名兜底 |
| V1.0 | 2026-11-23 | 3.6.3 / 5.2 / 5.3 登记审核区产物导航：按 `proposals[]` 全量定位（已处置只读），切换按 `proposalKey` 按需加载；`review_case_review` 等只读类型任务详情以只读模式展示提案、无审核动作 |
| V1.0 | 2026-11-23 | AI 决策轨迹下钻：2.6.3 detail 约定 `rawRequest`（请求摘要）与 `rawResponse`（完整响应）键及结构，3.6.4 随轨迹接口原样下发，4.2 登记门面层统一采集口径与脱敏边界，5.2 轨迹组件支持展开查看 |
| V1.0 | 2026-11-23 | 任务列表与详情移除审核动作：5.2 「详情 / 审核」改「详情」，任务详情保留提案产物与审核结果只读查看、不提供审核动作；提案详情端点供业务面板与任务详情只读区共用，5.3 状态分支同步 |
| V1.0 | 2026-11-23 | 5.2 轨迹组件模型响应展示细化：`content` 先按 JSON 解析（含 Markdown 代码围栏剥离）为可折叠节点，失败保留原文，复制内容与展示一致；存储与接口不变 |
| V1.0 | 2026-11-24 | 4.5 新增「失败原因口径」：任务终止原因、连通性测试摘要、助手错误事件与服务端日志统一记录脱敏后的底层真实原因（提取 / 脱敏 / 截断 / 日志），2.3 / 2.4 / 3.3 / 3.4 / 4.2 / 6 引用 |
| V1.0 | 2026-11-25 | `bug_draft_suggest` 改为默认采纳：3.6.1 承接与 2.6.4 状态回显、3.6.3 聚合统计、4.2 生命周期同步采纳记录口径 |
| V1.0 | 2026-11-25 | 预算护栏移除时长维度：2.6.2 预算快照、3.6.1 默认预算、3.6.2 报文示例与 4.2 预算 / 调用层口径同步为步数 / token / 成本，流式首 token 超时定为 600s |
| V1.0 | 2026-11-25 | 新增输出修复重试：2.6.3 登记 `ai_decision` 修复留痕扩展键、4.2 定义固定 2 次修复调用与耗尽终止口径、6 登记 1000018129、7 补测试要点 |
| V1.0 | 2026-11-26 | 3.6.1 / 4.2 新增类型适配器声明的 JSON 对象模式：终态产出须为 JSON 对象的任务经 Spring AI `response_format=json_object` 约束模型正文，首版仅 `requirement_import` 启用，修复重试同样透传 |
| V1.0 | 2026-11-26 | 4.2 登记 `requirement_import` 原文引用回填：模型只输出 `@full` / `@blocks:Bn`，块切分与公共前言由后端确定性查表，避免长文档回显截断 |
| V1.0 | 2026-11-26 | 3.6.3 详情支持指定 `executionId` 并下发 `executions` 列表，提案详情与 3.6.5 确认按 `executionId` 定位，旧执行提案可继续审核 |
| V1.0 | 2026-11-26 | 3.6.3 `/latest` 增 `planId` 查询参数：按任务输入 `planId` 匹配 `plan_order` 最近任务，供测试计划详情回显进度 / 提案 / 审核结果，可见范围沿用项目内成员共享口径 |
| V1.0 | 2026-11-25 | 登记 AI 执行任务类型 `ui_execution`（3.6.1）与场景示例 `ui_execution_decision`（2.5）：判定写执行记录、轨迹写动作日志，批次发起沿用成员归属校验、不新增 RBAC 权限码 |
| V1.0 | 2026-11-26 | 3.6.4 明确 UI 执行不消费 WebSocket 推送、仅以轨迹 `afterSeq` 游标轮询取进度事件（`ui_progress` / `ui_decompose`） |
| V1.0 | 2026-11-26 | 登记 UI 执行独立步进式策略例外（4.2）；明确动作明细事实源为 `ui_action_log`、通用轨迹仅承载摘要（3.6.4）；场景提示词在模型调用时传入、执行行 `promptScene` 沿用任务类型（2.5、3.6.1） |
| V1.0 | 2026-11-27 | `ui_execution` 输入补批次上限、环境改为必填、`modelId` 生效；权限口径改为仅项目成员并登记已接受风险（3.6.1、3.8）；预算改专用 profile + 多维度先到者终止（3.6.1）；3.6.4 登记 `GET /api/ai/tasks/{taskId}/action-logs` 路径与职责 |
| V1.0 | 2026-11-28 | 登记 UI 执行显式范围与快照版本必填契约。 |
| V1.0 | 2026-11-28 | 补齐 `ui_execution` 与底座的映射：2.3 明确 `capabilities.vision` 与业务端 `imageInput` 等价，4.2 将 `ui_execution` 纳入必需 `vision` 选型并把无候选映射为 1000011051；`ExecutionControl` 增 `reserve/commit/release` 支撑调用前硬预留，普通任务仍按调用后累计（2.3、3.6.1、3.6.2、4.2）。 |
| V1.0 | 2026-11-30 | `ui_execution` 取消必需 `vision` 能力：3.6.1 不要求图像能力、4.2 改为纯文本选型且不再映射 1000011051、4.3 记 `call_type=chat`、4.5 明确图片无候选分支不适用于 UI 执行；`imageInput` 保留为兼容字段。 |
| V1.0 | 2026-12-15 | 明确 `ui_execution` 的决策与判定调用同属任务域，按 4.2 决策原始数据留存口径写入 `ai_decision.detail.rawRequest` / `rawResponse`（4.2）。 |
| V1.0 | 2026-12-16 | 4.4 写侧重嵌改为业务事务提交后独立事务执行：索引失败只记 `WARN`、不回滚已提交业务数据（脑图帧持久化不因向量故障丢帧），索引滞后由 `vector_reindex` 重建补偿。 |
| V1.0 | 2026-12-17 | 3.6.4 的 `action-logs` 取消分页参数，一次性返回该执行全部动作明细。 |
| V1.0 | 2026-12-17 | 3.6.4 轨迹查询响应补 `total`（该执行全部轨迹条数，不随游标分页变化），支撑界面展示真实总条数而非已加载条数。 |
| V1.0 | 2026-12-17 | 3.6.1 明确 `ui_execution` 批次动作 / token / 成本上限按本次实际执行用例数动态计算、只允许下调，专用预算 profile 以最终批次上限推导（3.6.1）。 |
| V1.0 | 2026-12-17 | 3.6.1 移除 `ui_execution` 批次动作 / token / 成本入参与专用预算 profile：该类型不签发批次预算维度，批次只受步级动作上限约束（3.6.1）。 |
| V1.0 | 2026-12-23 | 3.6.4 明确 `ui_execution` 批次终止后经 `POST /api/ai/tasks/{taskId}/executions` 直接再次执行：复用原任务输入、按当前计划快照重新校验并重新冻结、创建新执行与编排任务并拉起一次性 Runner，不再限定为跳回计划重新发起。 |
