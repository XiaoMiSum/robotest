# 软件测试平台——AI 执行与功能测试环境管理

**文档版本**：V1.0  
**日期**：2026-12-14
**状态**：已发布

---

## 1. 引言

### 1.1 编写目的

定义 AI 执行（UI 自动化测试）与功能测试环境管理的服务端详细设计：数据表与迁移、接口报文、业务逻辑、前端页面与实施说明，为开发提供可直接实现的依据。

### 1.2 范围与对应文档

- 对应概设 `docs/02-high-level-design/03-function-testing/03-hld-ai-ui-testing.md`、需求 `docs/01-requirements/03-function-testing/03-srs-ai-ui-testing.md`。
- **通道协议（服务端 ↔ 执行端帧与原因码）的单一事实源在 `docs/04-detailed-design/09-runner/02-runner-core.md`**，本文只定义服务侧对接与消费逻辑，不重复定义帧结构。
- AI 任务通用资源（任务 · 执行 · 轨迹 · 提案双平面，含提交、进度、终止、任务类型枚举与提示词场景）以 `docs/04-detailed-design/07-ai-capability/02-ai-infra-overview.md` 为公共约定，双平面机制见 `docs/02-high-level-design/07-ai-capability/03-hld-ai-task.md`；本文只定义 `ui_execution` 类型的输入与业务校验，不新增提案类型。
- 计划与执行记录既有接口的改造点在本文 3.6 集中给出，其余计划接口见 `docs/04-detailed-design/03-function-testing/06-project-workspace-test-plan.md`。

### 1.3 定义与缩写

沿用概设 1.3 的术语（AI 执行批次、执行上下文、模块锚点、动作原语、观察、轨迹、凭据占位符、预置动作、步级预算、执行端），另补：

| 术语 | 定义 |
| ---- | ---- |
| 项目级预置动作 | 每项目一份的默认确定性动作序列，环境级非空时被覆盖 |
| 预算序号 `budgetSeq` | 服务端为每次动作下发分配的序号，与 Runner 回传对账 |
| 发起范围 `scope` | 提交批次的用例选择模式：`all`（冻结计划关联全部用例、不附 `caseIds`）/ `selected`（仅提交 `caseIds` 指定用例，非空且属于本计划） |
| 快照版本 `snapshotRevision` | 由服务端按计划用例结构与模块锚点的规范序列计算的内容版本；precheck 返回、提交同事务重算并原子比较；执行结果变化不改变该版本，计算口径见 3.7 |
| `actionOutcomeUnknown` | 由最近一次已终止批次的 `abort_meta.unknownCaseIds` 派生的用例标记，表示动作已派发但结果未知；不单独持久化布尔列，发起弹窗手选即视为已核实 |
| `legacyEnvironmentText` | 计划历史自由文本环境的只读展示值；仅展示、待重新绑定，不自动匹配为环境实体 |

## 2. 数据设计

### 2.1 新增表

#### 2.1.1 功能测试环境表（ft_environment）

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| id | uuid | PK | 框架默认策略 |
| project_id | uuid | NOT NULL | 所属项目 |
| name | varchar(100) | NOT NULL | 环境名称，项目内非重复（忽略大小写） |
| description | varchar(500) | NULL | 描述 |
| is_default | boolean | NOT NULL, DEFAULT false | 项目内默认环境（发起弹窗回显优先级，项目内唯一） |
| entry_url | text | NULL | 被测系统入口 URL，作为导航起点与模块锚点先验；每个环境最多一个 |
| account | jsonb | NULL | `{"username":"","password":"<密文>","role":"","note":""}`；每个环境最多一个，不配置时为空 |
| data_state | text | NULL | 已知数据状态说明 |
| tips | text | NULL | 操作提示 / 已知问题 |
| preset_mode | varchar(20) | NOT NULL, DEFAULT 'inherit' | `inherit` / `override` / `disabled`；三态预置动作 |
| initial_actions | jsonb | NOT NULL, DEFAULT '[]' | 环境级预置动作序列；仅 `preset_mode='override'` 时生效 |
| exec_params | jsonb | NOT NULL, DEFAULT '{}' | `{viewport:{width,height},actionTimeoutMs,allowEvaluate:false,readOnly:false}`；`readOnly` 仅用于关闭 `evaluate`，不表达只读证明或破坏性动作拦截 |
| created_at / updated_at / is_deleted | — | 公共字段 | C5 |

**索引**（3 个，C9）：`idx_ft_environment_project (project_id)`（列表与隔离过滤）；`uk_ft_environment_project_name` UNIQUE `(project_id, lower(name)) WHERE is_deleted = FALSE`（名称去重由数据库兜底）；`uk_ft_environment_project_default` UNIQUE `(project_id) WHERE is_default AND is_deleted = FALSE`（项目内单默认，防并发穿透）。逻辑删除不阻塞重建。

```sql
CREATE TABLE ft_environment (
    id              uuid PRIMARY KEY,
    project_id      uuid NOT NULL,
    name            varchar(100) NOT NULL,
    description     varchar(500) NULL,
    is_default      boolean NOT NULL DEFAULT FALSE,
    entry_url       text NULL,
    account         jsonb NULL,
    data_state      text NULL,
    tips            text NULL,
    preset_mode     varchar(20) NOT NULL DEFAULT 'inherit',
    initial_actions jsonb NOT NULL DEFAULT '[]',
    exec_params     jsonb NOT NULL DEFAULT '{}',
    created_at      timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted      boolean NOT NULL DEFAULT FALSE
);
CREATE INDEX idx_ft_environment_project ON ft_environment (project_id);
CREATE UNIQUE INDEX uk_ft_environment_project_name ON ft_environment (project_id, lower(name)) WHERE is_deleted = FALSE;
CREATE UNIQUE INDEX uk_ft_environment_project_default ON ft_environment (project_id) WHERE is_default AND is_deleted = FALSE;
COMMENT ON TABLE ft_environment IS '功能测试环境（AI 执行世界模型与安全配置载体）';
COMMENT ON COLUMN ft_environment.entry_url IS '被测系统唯一入口 URL；执行导航起点';
COMMENT ON COLUMN ft_environment.account IS '唯一测试账号，password 为密文，接口永不明文回显';
COMMENT ON COLUMN ft_environment.preset_mode IS '预置动作三态：inherit 继承项目默认 / override 自定义覆盖 / disabled 禁用';
COMMENT ON COLUMN ft_environment.initial_actions IS '环境级预置动作，仅 preset_mode=override 时生效';
COMMENT ON COLUMN ft_environment.exec_params IS '执行参数；allowEvaluate 默认 false（环境级显式开启），readOnly 默认 false（仅关闭 evaluate）';
```

#### 2.1.2 项目级预置动作表（ft_preset_actions）

项目级配置**每项目一份**，用 JSON 序列兼容不同预置步骤（登录等），不做多模板（V1 无命名多流程需求）。

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| id | uuid | PK | 框架默认策略 |
| project_id | uuid | NOT NULL, UNIQUE | 项目内唯一（单行聚合） |
| steps | jsonb | NOT NULL, DEFAULT '[]' | 确定性原语序列（结构见 4.4） |
| created_at / updated_at / is_deleted | — | 公共字段 | C5 |

**索引**（1 个）：`uk_ft_preset_actions_project` UNIQUE (project_id) WHERE is_deleted = FALSE（逻辑删除不阻塞重建）。

```sql
CREATE TABLE ft_preset_actions (
    id         uuid PRIMARY KEY,
    project_id uuid NOT NULL,
    steps      jsonb NOT NULL DEFAULT '[]',
    created_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted boolean NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX uk_ft_preset_actions_project ON ft_preset_actions (project_id) WHERE is_deleted = FALSE;
COMMENT ON TABLE ft_preset_actions IS '项目级默认预置动作（单行聚合，环境级 initial_actions 非空时覆盖）';
```

#### 2.1.3 动作轨迹表（ui_action_log）

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| id | uuid | PK | 框架默认策略 |
| project_id | uuid | NOT NULL | 归属项目（隔离过滤） |
| task_id | uuid | NOT NULL | `ai_task.id`（批次） |
| execution_id | uuid | NOT NULL | `ai_task_execution.id`，与执行实例 / 重试对账；按批次独立匿名 |
| plan_id | uuid | NOT NULL | 计划 |
| snapshot_node_id | uuid | NOT NULL | 用例快照节点 |
| case_sort | int | NOT NULL | 用例在批次内的顺序（1..N，冻结快照排序） |
| phase | varchar(20) | NOT NULL | `precondition` / `step_N`（N 从 1 起）/ `verify` / `decompose` |
| seq | int | NOT NULL | 用例内序号（阶段内递增，跨阶段连续） |
| kind | varchar(20) | NOT NULL | `action` / `action_failed` / `verdict` / `note` |
| action | varchar(30) | NULL | 原语名（`action`/`action_failed` 必填） |
| target_ref | varchar(20) | NULL | 元素临时引用 |
| params | jsonb | NULL | 占位符原文；evaluate 即 JS 源码逐字留痕 |
| action_text | varchar(500) | NULL | 动作的自然语言描述（动作 + 目标元素 + 写入内容），轨迹行直接展示；目标元素由动作前观察的元素表解析，解析不到时退化元素引用 |
| reason_code | varchar(30) | NULL | 失败原因码（枚举见 Runner 分册 3.2.4） |
| observation_digest | text | NULL | 观察摘要（人类可读：页面标题 / 地址 / 弹窗与提示条数 / 元素数 / 截断标记），供轨迹行与失败行展开前展示 |
| observation | jsonb | NULL | 完整观察；仅 `action_failed` 与 `verdict` 行留存，其余为 null |
| screenshot_ref | varchar(500) | NULL | 文件资源 UUID（非 URL）；截图本体在对象存储，访问经服务端换签 |
| tokens_in / tokens_out | int | NULL | 该动作所在步的模型调用消耗；明细口径，不与任务级汇总对账 |

**索引**（3 个，C9）：`idx_ui_action_log_project_task (project_id, task_id, case_sort, seq)`（隔离过滤 + 批次内用例与动作排序）、`idx_ui_action_log_execution (execution_id, case_sort, seq)`（按执行分页 / 对账）、`idx_ui_action_log_case (snapshot_node_id, seq)`（按用例过滤）。`plan_id` 为归属字段、非高频过滤条件，不单独建索引。

```sql
CREATE TABLE ui_action_log (
    id                 uuid PRIMARY KEY,
    project_id         uuid NOT NULL,
    task_id            uuid NOT NULL,
    execution_id       uuid NOT NULL,
    plan_id            uuid NOT NULL,
    snapshot_node_id   uuid NOT NULL,
    case_sort          int NOT NULL,
    phase              varchar(20) NOT NULL,
    seq                int NOT NULL,
    kind               varchar(20) NOT NULL,
    action             varchar(30) NULL,
    target_ref         varchar(20) NULL,
    params             jsonb NULL,
    action_text        varchar(500) NULL,
    reason_code        varchar(30) NULL,
    observation_digest text NULL,
    observation        jsonb NULL,
    screenshot_ref     varchar(500) NULL,
    tokens_in          int NULL,
    tokens_out         int NULL,
    created_at         timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted         boolean NOT NULL DEFAULT FALSE
);
CREATE INDEX idx_ui_action_log_project_task ON ui_action_log (project_id, task_id, case_sort, seq);
CREATE INDEX idx_ui_action_log_execution ON ui_action_log (execution_id, case_sort, seq);
CREATE INDEX idx_ui_action_log_case ON ui_action_log (snapshot_node_id, seq);
COMMENT ON TABLE ui_action_log IS 'AI 执行动作明细（唯一事实源，按批次/执行/用例/步骤归档，追加式）';
COMMENT ON COLUMN ui_action_log.case_sort IS '用例在批次内的顺序，任务级轨迹按 (case_sort, seq) 排序';
COMMENT ON COLUMN ui_action_log.action_text IS '动作的自然语言描述，轨迹行直接展示；目标元素取动作前观察的元素表';
COMMENT ON COLUMN ui_action_log.observation_digest IS '人类可读观察摘要（页面标题 / 地址 / 弹窗与提示条 / 元素数 / 截断标记）';
COMMENT ON COLUMN ui_action_log.observation IS '完整观察，仅失败动作与验证阶段留存，用于审计与回放';
COMMENT ON COLUMN ui_action_log.screenshot_ref IS '文件资源 UUID，非 file:// 或直链；访问经服务端换签';
COMMENT ON COLUMN ui_action_log.tokens_in IS '动作级用量明细，不参与 ai_task / ai_task_execution 汇总对账';
```

#### 2.1.4 执行端实例身份与归属

执行端的公共 / 私有仅由 `ai_runner_instance.mode` 与 `owner_id` 表达（2.3），忙闲由 `status` / `current_task_id` / 租约派生；不设独立的准入表，也不按环境、账号或信任域限制实例可承接的批次。

- `cli` 实例 `owner_id = NULL`：公共实例，进程启动即注册，**不带任何注册凭据**（免鉴权）。
- `desktop-hosted` 实例 `owner_id = <userId>`：私有实例，桌面壳复用登录态业务 `access token` 经 stdin 注入 Runner，服务端握手验签并从 token 取 `userId` 归属（4.1）。
- 注册身份只决定实例类型与归属，不构成任何环境 / 账号访问授权；批次可用的环境账号由提交人在批次载荷内下发（3.12）。

> 公共实例不限制可访问的环境与账号，也不强制只读；写操作与脚本执行的风险由目标账号自身权限与环境级 `allowEvaluate` / `readOnly` 开关承担（4.1）。这是全信任执行环境假设：执行端部署在可信网络、目标系统为测试副本属于部署前提，不是服务端准入约束。

#### 2.1.5 截图清理任务表（ui_screenshot_cleanup）

批次进入 `closed` / `aborted` 时按 `ui_action_log.screenshot_ref` 登记清理任务，不在终态同步删除证据对象；`verdict` 行引用的截图保留 30 天、其他动作截图保留 7 天，由每日扫描按 `due_at` 删除。删除失败按指数退避重试 3 次，超过上限置 `failed` 并告警人工介入；`purpose=runner-screenshot` 且无任何轨迹与清理任务引用的文件资源按孤儿清理（创建超过 24 小时后回收）。

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| id | uuid | PK | 框架默认策略 |
| project_id | uuid | NOT NULL | 归属项目（隔离过滤） |
| execution_id | uuid | NOT NULL | `ai_task_execution.id`，批次去重登记 |
| screenshot_ref | varchar(500) | NOT NULL | 文件资源 UUID |
| retention_days | int | NOT NULL | `verdict` 截图 30、其他动作截图 7 |
| due_at | timestamp | NOT NULL | 到期删除时间（登记时间 + 保留期） |
| status | varchar(10) | NOT NULL, DEFAULT 'pending' | `pending` / `succeeded` / `failed` |
| attempts | int | NOT NULL, DEFAULT 0 | 已失败重试次数 |
| last_error | varchar(500) | NULL | 最近一次失败原因 |
| next_retry_at | timestamp | NULL | 指数退避下次重试时间 |
| created_at / updated_at / is_deleted | — | 公共字段 | C5 |

**索引**（3 个，C9）：`uk_ui_screenshot_cleanup_ref` UNIQUE (screenshot_ref)（同一对象只登记一次）；`idx_ui_screenshot_cleanup_due (status, due_at)`（每日到期扫描）；`idx_ui_screenshot_cleanup_execution (execution_id)`（按批次核对登记完整性）。

```sql
CREATE TABLE ui_screenshot_cleanup (
    id                 uuid PRIMARY KEY,
    project_id         uuid NOT NULL,
    execution_id       uuid NOT NULL,
    screenshot_ref     varchar(500) NOT NULL,
    retention_days     int NOT NULL,
    due_at             timestamp NOT NULL,
    status             varchar(10) NOT NULL DEFAULT 'pending',
    attempts           int NOT NULL DEFAULT 0,
    last_error         varchar(500) NULL,
    next_retry_at      timestamp NULL,
    created_at         timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted         boolean NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX uk_ui_screenshot_cleanup_ref ON ui_screenshot_cleanup (screenshot_ref);
CREATE INDEX idx_ui_screenshot_cleanup_due ON ui_screenshot_cleanup (status, due_at);
CREATE INDEX idx_ui_screenshot_cleanup_execution ON ui_screenshot_cleanup (execution_id);
COMMENT ON TABLE ui_screenshot_cleanup IS 'AI 执行截图清理任务（批次终态登记，按保留期删除对象）';
COMMENT ON COLUMN ui_screenshot_cleanup.retention_days IS 'verdict 截图 30 天、其他动作截图 7 天';
COMMENT ON COLUMN ui_screenshot_cleanup.status IS 'pending / succeeded / failed；failed 表示重试耗尽转人工介入';
COMMENT ON COLUMN ui_screenshot_cleanup.next_retry_at IS '指数退避下次重试时间；为空表示不等待退避';
```

#### 2.1.6 判定复核表（ui_verdict_review）

批次进入 `closed` / `aborted` 时，从本批次 `source='ai'` 的执行记录中抽取不低于 10%（至少 1 条）登记待复核行；同一执行记录只登记一次，复核结论用于 6.2 判定可信度评测与提示词回归。复核不修改 AI 判定、执行记录与快照状态，仅新增复核留痕。

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| id | uuid | PK | 框架默认策略 |
| project_id | uuid | NOT NULL | 归属项目（隔离过滤） |
| task_id | uuid | NOT NULL | `ai_task.id`（批次） |
| execution_id | uuid | NOT NULL | `ai_task_execution.id`（执行实例） |
| record_id | uuid | NOT NULL | `ft_plan_execution_record.id`（被复核的 AI 判定） |
| snapshot_node_id | uuid | NOT NULL | 用例快照节点 |
| case_sort | int | NOT NULL | 用例在批次内的顺序（1..N） |
| ai_result | varchar(20) | NOT NULL | 抽样时的 AI 判定快照（`pass/fail/block/skipped`） |
| ai_note | text | NULL | 抽样时的判定备注与证据摘要快照 |
| screenshot_ref | varchar(500) | NULL | 判定截图文件资源 UUID（无截图时为空） |
| review_result | varchar(20) | NULL | `consistent` / `inconsistent`；为空表示待复核 |
| review_note | varchar(1000) | NULL | 复核说明；`inconsistent` 时必填 |
| reviewer_id | uuid | NULL | 复核人 `sys_user.id` |
| reviewed_at | timestamp | NULL | 复核提交时间 |
| created_at / updated_at / is_deleted | — | 公共字段 | C5 |

**索引**（3 个，C9）：`uk_ui_verdict_review_record` UNIQUE (record_id) WHERE `is_deleted = FALSE`（同一执行记录只登记一次）；`idx_ui_verdict_review_execution (execution_id, review_result)`（按批次统计待复核 / 已复核）；`idx_ui_verdict_review_task (project_id, task_id)`（项目隔离 + 任务详情查询）。

```sql
CREATE TABLE ui_verdict_review (
    id                 uuid PRIMARY KEY,
    project_id         uuid NOT NULL,
    task_id            uuid NOT NULL,
    execution_id       uuid NOT NULL,
    record_id          uuid NOT NULL,
    snapshot_node_id   uuid NOT NULL,
    case_sort          int NOT NULL,
    ai_result          varchar(20) NOT NULL,
    ai_note            text NULL,
    screenshot_ref     varchar(500) NULL,
    review_result      varchar(20) NULL,
    review_note        varchar(1000) NULL,
    reviewer_id        uuid NULL,
    reviewed_at        timestamp NULL,
    created_at         timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted         boolean NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX uk_ui_verdict_review_record ON ui_verdict_review (record_id) WHERE is_deleted = FALSE;
CREATE INDEX idx_ui_verdict_review_execution ON ui_verdict_review (execution_id, review_result);
CREATE INDEX idx_ui_verdict_review_task ON ui_verdict_review (project_id, task_id);
COMMENT ON TABLE ui_verdict_review IS 'AI 判定人工抽样复核（每批次 ≥10%，至少 1 条，结论用于判定可信度评测）';
COMMENT ON COLUMN ui_verdict_review.ai_result IS '抽样时的 AI 判定快照，复核不覆盖原执行记录';
COMMENT ON COLUMN ui_verdict_review.review_result IS 'consistent / inconsistent；为空表示待复核';
COMMENT ON COLUMN ui_verdict_review.review_note IS '复核说明，inconsistent 时必填并进入提示词回归';
```

### 2.2 既有表改造

| 表 | 变更 | DDL |
| ---- | ---- | ---- |
| ft_plan_execution_record | 新增来源维度 | `ALTER TABLE ft_plan_execution_record ADD COLUMN source varchar(10) NOT NULL DEFAULT 'manual';`（既有行自动为 `manual`，**无需回填脚本**——已确认无存量 AI 数据） |
| ft_plan_execution_record | 执行关联与回写去重 | `execution_id uuid NULL`（逻辑关联 `ai_task_execution.id`，无物理外键）；对 `is_deleted = FALSE AND execution_id IS NOT NULL` 建立 `(snapshot_node_id, execution_id)` 部分唯一索引 `uk_ft_plan_execution_record_node_execution`。历史与人工记录保持 `NULL`。 |
| ft_plan_execution_record | 结果枚举扩展 | `result` 既有 `VARCHAR(20)`，直接接受 `skipped`，**无 DDL**；仅更新列注释为「pass/fail/block/untested/skipped」 |
| ft_plan_node_snapshot | 最后结果扩展 | `last_result` 同为 `VARCHAR(20)`，接受 `skipped`，无 DDL；列注释同步 |
| ft_plan | 执行环境：保留历史列 + 新增绑定列 | `ALTER TABLE ft_plan ADD COLUMN environment_id uuid NULL;`——保留历史列 `environment varchar(200)` 原样（不删、不改类型、不回填），新增 `environment_id` 存 `ft_environment.id`（无物理外键）；`CREATE INDEX idx_ft_plan_environment_id ON ft_plan (environment_id);`（C9）。`environment_id` 为空时历史值仅经 `legacyEnvironmentText` 只读展示、待重新绑定，不自动匹配环境；绑定后展示关联环境名，关联不上（环境已删）展示「已删除环境」 |
| ai_task | 过程补充记录落点 | `ALTER TABLE ai_task ADD COLUMN abort_meta jsonb NULL;`——失败 / 取消时写中断阶段、已处理条目、已写记录清单、token 与成本、中断原因，以及 `unknownCaseIds: [{snapshotNodeId, caseSort, phase, budgetSeq}]`（已派发但无结果的用例）；`unknownCaseIds` 是 `actionOutcomeUnknown` 的唯一派生来源；任务详情接口透出，避免复用 `result_meta` 污染批次汇总 |
| ai_task | 同计划唯一运行中批次 | `CREATE UNIQUE INDEX uk_ai_task_ui_running_plan ON ai_task (project_id, (input->>'planId')) WHERE type = 'ui_execution' AND status = 'running' AND is_deleted = FALSE;`——并发提交由数据库兜底；批次进入 `closed` / `aborted` 后自动释放 |

> `ft_plan` 改造为**只增列不重写**：保留历史列 `environment varchar(200)`，仅新增 `environment_id` 与索引，存量数据零改写、回滚只删新列与新索引即可完整保留旧值。唯一索引 `uk_ai_task_ui_running_plan` 表达式依赖 `input->>'planId'`，要求发起时 `planId` 必填（3.8 已校验）；该索引仅作用于 `type='ui_execution'` 的批次，不影响其他任务类型。

### 2.3 执行端实例表（ai_runner_instance）

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| id | uuid | PK | 框架默认策略 |
| runner_id | varchar(64) | NOT NULL, UNIQUE | 实例标识（`register.ack` 下发，重连保持不变） |
| mode | varchar(20) | NOT NULL | `desktop-hosted` / `cli` |
| owner_id | uuid | NULL | 绑定用户；`cli` 公共实例为 NULL |
| status | varchar(10) | NOT NULL, DEFAULT 'offline' | `online` / `offline`；忙闲由 `current_task_id` 与租约派生 |
| current_task_id | uuid | NULL | 当前占用批次；空闲为 NULL |
| lease_expires_at | timestamp | NULL | 批次租约到期时间；到期未续租由清扫回收 |
| capacity | int | NOT NULL, DEFAULT 1 | 并发容量；V1 固定 1 |
| protocol_version | varchar(10) | NOT NULL | 注册时上报 |
| last_heartbeat_at | timestamp | NULL | 最后心跳，失活判定依据 |
| created_at / updated_at / is_deleted | — | 公共字段 | C5 |

**索引**（3 个，C9）：`uk_ai_runner_instance_runner` UNIQUE (runner_id)；`idx_ai_runner_instance_owner (owner_id, status)`（分派查询：在线 + 归属）；`idx_ai_runner_instance_lease (status, lease_expires_at)`（租约过期清扫）。忙闲判定与抢占均为条件更新，不新增索引。

```sql
CREATE TABLE ai_runner_instance (
    id                uuid PRIMARY KEY,
    runner_id         varchar(64) NOT NULL,
    mode              varchar(20) NOT NULL,
    owner_id          uuid NULL,
    status            varchar(10) NOT NULL DEFAULT 'offline',
    current_task_id   uuid NULL,
    lease_expires_at  timestamp NULL,
    capacity          int NOT NULL DEFAULT 1,
    protocol_version  varchar(10) NOT NULL,
    last_heartbeat_at timestamp NULL,
    created_at        timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at        timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted        boolean NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX uk_ai_runner_instance_runner ON ai_runner_instance (runner_id);
CREATE INDEX idx_ai_runner_instance_owner ON ai_runner_instance (owner_id, status);
CREATE INDEX idx_ai_runner_instance_lease ON ai_runner_instance (status, lease_expires_at);
COMMENT ON TABLE ai_runner_instance IS 'AI 执行端实例注册表（cli 公共优先分派 / desktop-hosted 用户绑定兜底）';
COMMENT ON COLUMN ai_runner_instance.owner_id IS 'desktop-hosted 绑定用户；cli 公共实例为 NULL（任意用户可用）';
COMMENT ON COLUMN ai_runner_instance.current_task_id IS '当前占用批次；与 lease_expires_at 共同表达忙闲，空闲均为 NULL';
COMMENT ON COLUMN ai_runner_instance.capacity IS '并发容量；V1 固定 1，为后续多批次调度预留';
```

同步更新 `server/src/main/resources/db/schema.sql` 全量基线（新增表至此共五张：`ft_environment`、`ft_preset_actions`、`ui_action_log`、`ui_screenshot_cleanup`、`ai_runner_instance`），并交付版本化迁移脚本（数据库规范 §5）：`server/src/main/resources/db/migration/V<yyyyMMddHHmmss>__ai_ui_testing.sql`，存量库按序执行、附回滚说明（6.2）。

**归属口径**：`ai_runner_instance` 为**部署级注册表，不归属工作空间**（无 `workspace_id`、不附加数据隔离过滤）——执行端是运维侧资源，任意工作空间的批次均可分派到同一实例，实例类型与归属由 `mode` + `owner_id` 表达（`cli` 公共、`desktop-hosted` 私有）。注册时机：`desktop-hosted` 实例由桌面壳复用登录态业务 `access token` 注册；`cli` 实例进程启动即注册、不带注册凭据。**下线触发**（两类实例同规则）：进程主动退出（desktop-hosted 用户登出 / 关闭桌面版，cli 进程退出）→ 断连即置 `offline`；**超时未连接**（断连或 60s 心跳缺失）→ 心跳清扫置 `offline` 摘除出分派池。

实例生命周期：`register` 校验通过 upsert（按 `runner_id`）并置 `online`；心跳刷新 `last_heartbeat_at`，会话中同时续租 `lease_expires_at`；断连或 60s 无心跳由心跳清扫置 `offline` 并释放租约（与批次失活落存口径同源，见 4.1）。**分派抢占**：以条件 UPDATE 原子占用——仅当 `status='online'`、`current_task_id IS NULL` 且租约为空或已过期时写入 `current_task_id` 与 `lease_expires_at`（默认 120s，心跳续租）；抢占影响 0 行视为忙。租约到期未续租：释放实例，占用批次转 `aborted` 并写 `abort_meta`，V1 不自动重派。

### 2.4 数据隔离与生命周期

- 新增表中 `ft_environment`、`ft_preset_actions`、`ui_action_log`、`ui_screenshot_cleanup` 经 `project_id` 归属项目 → 工作空间，查询层自动附加上下文过滤（沿用数据与接口设计分册 1.3）；`ai_runner_instance` 为部署级注册表，不做工作空间过滤（归属口径见 2.3）；批次可用的环境账号由提交人在批次载荷内下发，环境本身的项目归属仍由批次任务上下文保证。
- `ui_action_log` 为追加式，批次结束后只读；计划删除时级联删除轨迹（事务显式处理，无物理外键）。
- 截图对象生命周期：Runner 通过文件域直传通道提交截图——`POST /api/files/upload-intents`（`purpose=runner-screenshot`）→ presigned PUT → `POST /api/files/{id}/complete`，`ui_action_log.screenshot_ref` 保存返回的文件资源 UUID；服务端按文件域规则校验文件存在与任务归属，记录成功后按引用登记清理任务，不再建立上传与具体等待项的强绑定。Runner 在 `session.closed` 时清理本地临时文件；服务端在批次进入 `closed` / `aborted` 时写入清理任务，`verdict` 行引用的截图保留 30 天、其他动作截图保留 7 天，清理任务每日扫描并按保留期删除对象；失败删除重试 3 次（指数退避）后告警人工介入；`purpose=runner-screenshot` 且无任何轨迹与清理任务引用、创建超过 24 小时的文件资源由 AI UI 模块按孤儿清理。计划删除时轨迹逻辑删除后仍按上述保留期回收，不立即删除证据对象。

## 3. 接口详细设计

响应均为 `Result<T>`，示例只展示 `data`；上下文经 `X-Active-Project` / `X-Active-Workspace` 请求头传递（C4），不出现在 URL。接口按域分组：环境管理 `/api/project/ft-environments`，AI 执行复用 `/api/ai/tasks` 统一任务资源（API 规范 2.1：不新增平行基础路径）。

### 3.1 环境列表

- **路径**：`GET /api/project/ft-environments`（仅校验当前用户是否为当前项目成员，不新增 RBAC 权限码）
- **响应**：

```json
{
  "list": [
    {
      "id": "0b1f…",
      "name": "staging",
      "isDefault": true,
      "description": "预发环境",
      "hasEntry": true,
      "hasAccount": true,
      "presetMode": "inherit",
      "updatedAt": "2026-10-14T03:00:00Z"
    }
  ],
  "total": 3
}
```

- **口径**：`presetMode` 为三态（`inherit` / `override` / `disabled`），前端据此显示「使用项目默认 / 已覆盖 / 已禁用」；`hasEntry` / `hasAccount` 表示是否已配置唯一入口与账号，密码与明细不在列表返回。

### 3.2 环境详情

- **路径**：`GET /api/project/ft-environments/:id`（仅校验当前用户是否为当前项目成员，不新增 RBAC 权限码）
- **响应**：`{ "id", "name", "description", "isDefault", "entryUrl": "https://...", "account": {"username","role","note","passwordSet": true}, "dataState", "tips", "presetMode": "inherit", "initialActions": [...], "execParams": {"viewport": {...}, "actionTimeoutMs": 10000, "allowEvaluate": false, "readOnly": false}, "createdAt", "updatedAt" }`
- **口径**：**密码永不出现在任何响应**——账号只回 `passwordSet` 布尔（掩码展示由前端据此渲染 ●●●●●）；`initialActions` 为环境级原值（`presetMode=inherit` / `disabled` 时不参与解析）；`execParams.allowEvaluate` 缺省为 `false`。

### 3.3 创建环境

- **路径**：`POST /api/project/ft-environments`（仅校验当前用户是否为当前项目成员，不新增 RBAC 权限码）
- **请求体**：

```json
{
  "name": "staging",
  "description": "预发环境",
  "entryUrl": "https://app.staging.example.com",
  "account": { "username": "admin", "password": "<明文，仅此一次>", "role": "admin", "note": "" },
  "dataState": "订单表已清空",
  "tips": "新建按钮在列表右上",
  "presetMode": "inherit",
  "initialActions": [],
  "execParams": { "viewport": { "width": 1440, "height": 900 }, "actionTimeoutMs": 10000, "allowEvaluate": false, "readOnly": false }
}
```

- **校验**：`name` 非空且项目内非重复（忽略大小写，重复 → 1000011031，数据库唯一索引兜底）；`entryUrl` 可空，非空时须为 http(s) 且 host 合法（非法 → 1000011032）；`account` 可空，提供时 `password` 创建必填（明文仅入站一次，立即加密落库）；`presetMode` ∈ {inherit, override, disabled}，`override` 时 `initialActions` 结构校验（见 4.4，失败 → 1000011033），非 `override` 时忽略 `initialActions`；`execParams.allowEvaluate` 缺省 `false`，`readOnly` 缺省 `false`。
- **处理**：写入后 `is_default` 若为 true 则同项目其余环境置 false（项目内单默认，唯一索引兜底）。
- **响应**：201，结构同 3.2。

### 3.4 更新环境

- **路径**：`PUT /api/project/ft-environments/:id`（仅校验当前用户是否为当前项目成员，不新增 RBAC 权限码）
- **口径**：部分更新（C11）——未传字段不改；`account` 传 `null` 表示清除账号，传入时 `password` 未传（既有账号）保持原密文，**传空字符串视为非法**（1000011034）；用户名变化且未提供新密码视为密码缺失（1000011034）。`isDefault=true` 时同项目互斥置 false（唯一索引兜底）。`presetMode` 由 `inherit` / `disabled` 改为 `override` 时必须同时提交非空 `initialActions`（否则 1000011033）；改为 `disabled` 时保留原 `initialActions` 但不再参与解析。
- **删除保护**：无（环境删除不影响已发起批次——批次持冻结快照；见 4.2 取消与失败口径）。

### 3.5 删除与设默认

- **删除**：`DELETE /api/project/ft-environments/:id`（仅校验当前用户是否为当前项目成员，不新增 RBAC 权限码）——逻辑删除；**被计划引用不阻止删除**（计划侧展示降级为「已删除环境」，概设 3.3 改动清单 #1 口径）；正在执行中的批次不受影响。
- **设默认**：`PUT /api/project/ft-environments/:id/default`（仅校验当前用户是否为当前项目成员，不新增 RBAC 权限码）——项目内单默认互斥更新，唯一索引兜底并发。

### 3.6 项目级预置动作

- **查询**：`GET /api/project/ft-preset-actions`（仅校验当前用户是否为当前项目成员，不新增 RBAC 权限码）→ `{ "steps": [...], "updatedAt" }`（无行返回空数组）。- **保存**：`PUT /api/project/ft-preset-actions`（仅校验当前用户是否为当前项目成员，不新增 RBAC 权限码）——全量覆盖式，只做 `steps` 结构校验（4.4，失败 1000011033）；不再校验入口 / 账号引用。
- **解析优先级**（服务端在 `session.start` 组装时执行，按环境 `preset_mode` 三态）：`override` → 本环境 `initial_actions`；`disabled` → 不下发 `initial_actions.execute`；`inherit` → 项目级 `steps`；继承且项目级为空 → 不下发，登录由 AI 自主决策（概设 4.9 三态）。

### 3.7 发起前置信息

- **路径**：`GET /api/project/plans/:id/ai-exec/precheck`（仅校验当前用户是否为当前项目成员，不新增 RBAC 权限码；计划须属于当前项目）
- **响应**：

```json
{
  "runnable": true,
  "blockReason": null,
  "blockType": null,
  "correctableActions": [],
  "snapshotRevision": "s-20261128-…",
  "scopes": ["all", "selected"],
  "models": [{ "id": "…", "name": "gpt-…", "isDefault": true, "imageInput": false }],
  "environments": [{ "id": "…", "name": "staging", "isDefault": true }],
  "boundEnvironmentId": "…",
  "boundEnvironmentName": "staging",
  "legacyEnvironmentText": null,
  "totalAssociated": 12,
  "candidateCount": 5,
  "cases": [{ "id": "…", "title": "销售订单新建-正常流程", "priority": "P1", "documentId": "…", "lastResult": "block", "actionOutcomeUnknown": false }],
  "params": { "stepActionLimit": 50, "stepActionLimitMax": 200, "batchActionLimit": 500, "batchActionLimitMax": 500, "batchTokenLimit": 3000000, "batchCostLimit": 50 },
  "runner": { "available": true, "busy": false, "preferred": "cli", "count": 2, "capacity": 2, "busyCount": 0 },
  "progress": { "runningTaskId": null }
}
```

- **校验顺序**：项目成员校验先于资源读取；随后检查总开关、计划状态、批次执行能力、同计划重复批次、执行端、至少一个有效环境、存在可用模型（不要求图像输入能力）、计划是否有用例。批次功能未启用或服务端尚无可接管批次的执行器时，返回 `runnable=false`、`blockReason=ui_execution_unavailable`、`blockType=hard`、`correctableActions=[]`；此时不以 Runner 在线状态替代批次执行能力。预检只提示，提交以 3.8 为准。无在线执行端为 `no_runner`，在线但全忙为 `runner_busy`；模型不可用时沿用总册入口禁用提示，UI 执行不再产生 `image_capability_required`，模型选择不按 `imageInput` 限制。
- **执行端容量提示**：预检中的公共容量仅表示在线且空闲的 `cli` 实例数，不做环境 / 账号过滤；提交事务内按 4.1 的可用性判据抢占。
- **阻断分级**：`blockType=hard` 表示弹窗内不可纠正（`plan_not_allowed`、`ui_execution_unavailable`、`duplicate_running`、`no_plan_cases`）；`blockType=correctable` 表示弹窗保留、按 `correctableActions` 修正后重检或手选可消除（`no_runner`、`runner_busy`、`environment_required`、`no_candidate`）。`no_plan_cases` 指计划无关联用例，`no_candidate` 指计划有用例但默认重发候选为零、允许手选。UI 执行不再产生 `image_capability_required` 阻断，模型选择不按 `imageInput` 限制或引导改选。
- **快照版本计算**：服务端按 `plan_id` 读取 `is_deleted=false` 的用例结构节点（`is_associated=true` 且 `type ∈ {case, precondition, step, expected}`）与模块锚点节点（`ft_plan_module_snapshot` 中 `type ∈ {document, directory}` 且被上述用例引用或其祖先），对 `{id, type, title, parentId, sortOrder, documentSnapshotId, priority, isAssociated}` 与 `{id, planId, originalModuleId, parentId, name, type, sortOrder}` 分别按 `sortOrder, id` 排序后做规范化 JSON（固定键序、无空白差异），取 SHA-256 十六进制串作为 `snapshotRevision`。结果字段 `last_result / last_executor_id / last_executed_at` 不参与计算；环境选择变化不改变该版本。提交与所有改写快照结构的入口（同步、调整用例、重规划、追加执行记录、计划状态迁移、排序采纳）共用按计划维度的 Redis 分布式锁（Key `robotest:plan-snapshot:lock:{planId}`，值取 `UUID` 持有者标识，租期 60s，获取等待上限 10s、每 50ms 重试；同事务内可重入，事务提交或回滚后按持有者校验释放，进程崩溃由租期兜底），锁内重算并比较，不一致即 1000011048，抢锁超时即 1000011054；`ai_task.input` 保存本次版本与冻结结构，供回放核对。Redis 不可用时该路径失败关闭（拒绝写入），不降级为无锁并发生成快照版本。
- **说明**：`snapshotRevision` 仅校验计划中的用例结构与模块锚点，不因结果变化或改选环境而失效；实际选择的环境在提交时单独校验并冻结。无有效绑定时默认选项目默认环境；历史环境文本只读，不参与匹配。`candidateCount` 表示默认重发候选数，不限制后续手动选择。`runner.preferred` 为预检时按 4.1 选出的实例模式。`cases[].lastResult` 为 `untested` 或 `block` 且 `actionOutcomeUnknown=false` 才默认勾选；`actionOutcomeUnknown` 从本计划最近一次 `aborted` 任务的 `abort_meta.unknownCaseIds` 派生，手选提交即视为已核实，下一次批次终态后由新批次结果取代。`models[].imageInput` 由 AI 底座模型配置 `capabilities` 是否含 `vision` 映射（AI 底座 2.3、4.2），保留为兼容字段；UI 执行不据此限制选项、不产生阻断，也不影响模型调用（判定为纯文本）。

### 3.8 发起批次（提交任务）

- **路径**：`POST /api/ai/tasks`（复用 AI Task 统一任务资源；仅校验当前用户是否为当前项目成员，不新增 RBAC 权限码；计划须属于当前项目）
- **请求体**：

```json
{
  "type": "ui_execution",
  "input": {
    "planId": "…",
    "scope": "selected",
    "snapshotRevision": "s-20261128-…",
    "caseIds": ["…"],
    "environmentId": "…",
    "modelId": "…",
    "stepActionLimit": 50,
    "batchActionLimit": 500,
    "batchTokenLimit": 3000000,
    "batchCostLimit": 50
  },
  "waitSeconds": 0
}
```

> 示例为 `scope=selected`（携带 `caseIds`）；`scope=all` 时请求体中**不出现 `caseIds` 字段**，二者不可混用。

- **input 校验**（按 `ui_execution` 分发，AI 底座 3.6.2）：`planId` 必填且属于当前项目（1000011010）；`scope` 必填，`all` 不得附 `caseIds`（范围无效或参数混用 → 1000011049），`selected` 必须附非空 `caseIds`，逐条属于当前计划（空选或计划无用例 → 1000011050；越界用例 → 1000011036）。`snapshotRevision` 缺失或事务内比较不一致 → 1000011048。`environmentId` 必须属于当前项目且至少配置一个入口（1000011037）。解析指定模型或系统默认模型后，只校验可用性（1000011044），不校验图像输入能力；1000011051 保留为存量兼容码但不再由 UI 执行触发。实际模型写入 `model_id`。步级动作数 1–200、默认 50；批次动作数 1–500、默认 500；token 和成本上限默认 3,000,000 和 50，仅允许下调（非法预算 → 1000011038）。
- **分派校验**：公共 `cli` 与私有 `desktop-hosted` 实例走同一套可用性判据——在线、有 batch 连接、空闲且租约可用，不做环境 / 账号 / 信任域 / 准入过滤（4.1）；无候选按 1000011042 / 1000011045 处理。公共实例可承接可写批次，写操作风险由目标账号权限承担；`evaluate` 随环境开关关闭。
- **预算签发**：`ui_execution` 适配器声明专用预算 profile（`maxSteps = batchActionLimit + 用例数 × 10 + 预留`，`maxTokens` / `maxCost` 不低于批次上限），由 `BudgetGuard` 正常签发；批次上限与通用预算同时生效、任一先到即终止，通用预算先到视为配置异常并记录（4.6）。
- **创建与抢占同事务**：任务行创建与 Runner 实例的条件抢占（`status='online'`、`current_task_id IS NULL`、租约空或过期 → 写入 `current_task_id` + `lease_expires_at`）在**同一数据库事务**内完成；同一事务内还复核计划状态（`new` / `in_progress`，否则 1000011035），计划为 `new` 时部分更新为 `in_progress` 并记录项目活动 `PLAN_STARTED`，使 AI 执行发起即反映为执行中；任一步失败（校验不通过、唯一索引冲突、抢占 0 行且无候选实例）整笔回滚——不留任务行、不留实例占用、不改变计划状态。仅 `type='ui_execution'` 走此路径，不影响其他任务类型。
- **重复发起**：提交时服务端按 `planId` 查同计划进行中批次，存在则直接拒绝（1000011043），不创建任务；数据库部分唯一索引 `uk_ai_task_ui_running_plan` 兜底并发提交（仅 `ui_execution`）。precheck 的 `progress.runningTaskId` 仅作前端提前呈现。
- **提交后握手**：事务提交、任务创建后服务端向被抢占实例下发 `session.start`，**有界等待** `session.ready`（≤10s）；未收到 ready（超时 / 拒收 / 断连）即终止批次（任务 `aborted`，`abort_meta.reason=handshake_failed`），并按**租约所有者条件**释放实例（`UPDATE … WHERE id=:instanceId AND current_task_id=:taskId`，影响 0 行即跳过，避免误释他人租约），V1 不自动重派。收到 ready 后方进入 4.2 主循环。
- **停批后重发**：不单独设接口，仍走本接口（`scope=selected`）；默认由前端按 `precheck.cases[].lastResult` 与 `actionOutcomeUnknown` 预勾选「未执行 + 阻塞」用例，`pass` / `fail` 与结果未知的用例默认不勾选（用户核实后手选），服务端只校验 `caseIds` 属于本计划，不做"已通过不重跑"的强制拦截。每次重发生成独立任务与执行记录，历史判定与轨迹保留，计划统计按用例最新判定聚合。
- **处理**：发起即冻结当前计划用例快照——服务端从 `ft_plan_node_snapshot` 按 `case / precondition / step / expected` 节点提取**结构化用例数据**（节点 ID、type、title、parent_id、sort_order，不经既有 120 字符截断），模块锚点由用例快照的 `document_snapshot_id` 定位文档模块后沿 `ft_plan_module_snapshot.parent_id` 上溯得到树路径，环境内容取环境快照、预算与模型入参，连同校验通过的 `snapshotRevision` 一并写入 `ai_task.input`；正文在每次模型调用前由处理器按冻结结构拼装为 markdown（见 4.2）、不预先落库（未同步的脑图修改不进本次执行）。`type=ui_execution`；执行行 `promptScene` 按 AI Task 现有规则记 `ui_execution`，两个模型场景 `ui_execution_decision` / `ui_execution_verdict` 由处理器调用 `AiModelClient` 时直接传入并用于用量归因。任务创建即启动执行（`status=running`，执行实例 `running`），提交即返回。
- **响应**：AI 底座 3.6.2 同构（`taskId` / `executionId` / `status` / ...）。
- **进度 / 终止**：复用现有 REST——任务详情 `GET /api/ai/tasks/{taskId}`（2s 轮询取终态）、执行轨迹 `GET /api/ai/tasks/{taskId}/executions/{executionId}/events?afterSeq=`（游标轮询取进度）与终止 `POST /api/ai/tasks/{taskId}/executions/{executionId}/abort`（AI 底座 3.6.3/3.6.4）；不新增 SSE / WS 端点、不改 DTO 与契约，UI 执行不消费轨迹的 WebSocket 推送；进度经 `status_change` 事件承载，`detail.kind=ui_progress`，含用例序号 / 标题（`caseSort` / `caseTitle`）、步骤 x/y、动作数 / 上限、四值计数与 `status`，`summary` 为「用例 N · 用例标题 · 步骤 x/y · 已 a 动作」（概设 4.1）；分母取自冻结快照；轮询失败保留上次值并自动续拉，轮询周期 2 秒，端到端延迟另计；无步骤用例的拆解结果写入 `status_change` 事件 `detail.kind=ui_decompose`，不新增事件类型、不回写用例；终止按 4.2 有界等待回执并退出循环，已写入判定不回滚。

### 3.9 计划接口改造（既有接口变更点）

| 接口 | 变更 |
| ---- | ---- |
| `POST /api/project/plans`（创建）与 `PUT …/:id` | 历史字段 `environment` 只读保留、不接收写入；新增 `environmentId`（UUID，须属于当前项目，否则 1000011037），可空；仅写 `environment_id`，不改动历史列 |
| `GET …/:id`（详情）、`GET …`（列表） | 响应 `environment` 改为 `{ "environmentId", "environmentName", "legacyEnvironmentText" }`：`environmentId` 为新绑定值，`environmentName` 为关联环境名（关联不上时 null），`legacyEnvironmentText` 为历史自由文本只读回显、待重新绑定、不自动匹配为环境实体 |
| `GET …/:id/progress` | 响应新增 `"skipped": 0`；`last_result ∈ {pass, fail, block, untested, skipped}`，`skipped` 计入已执行（`progressPercent` 分母不变、分子含 skipped），**不计入 passed** |
| `POST …/:id/records`（提交执行记录） | `result` 取值新增 `skipped`，但**手动来源拒绝 `skipped`**（1000011039，「跳过仅由 AI 执行产生」）；AI 回写经服务内部通道写入并置 `source='ai'`；人工改判写入置 `source='manual'` |

### 3.10 轨迹查询

- **路径**：`GET /api/ai/tasks/{taskId}/action-logs`（仅校验当前用户是否为当前项目成员及 AI Task 任务归属可见性，不新增 RBAC 权限码）
- **参数**：`executionId`（缺省为最新执行，指定时按 `execution_id` 过滤）、`snapshotNodeId`（可选，按用例过滤）、`pageNo`、`pageSize`（默认 100，轨迹为追加流，按 `(caseSort, seq)` 升序）。
- **响应**：

```json
{
  "list": [
    {
      "id": "…", "executionId": "…", "snapshotNodeId": "…", "caseSort": 3,
      "caseTitle": "新建工作空间",
      "phase": "step_2", "seq": 5, "kind": "action_failed",
      "action": "click", "targetRef": "e12",
      "actionText": "点击「新建空间」按钮",
      "params": null, "reasonCode": "covered",
      "observationDigest": "页面「我的空间 - RoboTest」/workspaces · 弹窗 1 个 · 无提示条 · 元素 128 个",
      "observation": null,
      "screenshotRef": null, "tokensIn": 0, "tokensOut": 0,
      "createdAt": "2026-10-14T03:01:12Z"
    }
  ],
  "total": 143
}
```

- **口径**：`caseTitle` 取该执行冻结快照（`ai_task.input.frozen.cases[]`）中 `nodeId = snapshotNodeId` 的用例标题，供轨迹按用例分组展示；`actionText` 为动作的自然语言描述（动作 + 目标元素 + 写入内容），元素名由动作前观察的元素表解析，解析不到时退化元素引用，存量行为 null 由前端按同一规则降级推导；`params` 中密码为占位符原文、`evaluate` 为 JS 源码逐字（概设 4.7 护栏 1）；`observationDigest` 为人类可读观察摘要，`observation` 仅 `action_failed` / `verdict` 行返回完整观察，其余为 null（列表默认不展开，前端折叠展示完整 JSON）；`screenshotRef` 为文件资源 UUID，前端经服务端换签 URL 取图，不直接拼接存储地址；批次汇总（pass/fail/block/skipped/untested 计数）取自任务 `result_meta`，不另设接口。`ui_action_log` 为 UI 执行动作明细的**唯一事实源**（含 `execution_id`，与执行实例 / 重试对账）；通用执行轨迹 `GET /api/ai/tasks/{taskId}/executions/{executionId}/events` 在 UI 执行批次中仅承载进度与状态摘要（`ui_progress` / `ui_decompose` / `status_change`），不重复落动作明细；两者按 `taskId` / `executionId` 关联。动作明细的 token 仅作展示，不与任务 / 执行级汇总对账。

**截图签名访问**（轨迹行 `verdict` 的缩略图与大图统一走换签，不直接拼接存储地址）：

- **路径**：`GET /api/ai/tasks/{taskId}/screenshots/access-url`
- **参数**：`ref`（必填），取 action-logs 返回的 `screenshotRef` 原文；上下文标识经请求头传递（C4）。
- **校验**：任务归属可见 + 当前项目成员 + 任务类型 `ui_execution`；`ref` 必须为合法文件资源 UUID、对应文件存在且 `ready`，且命中本任务 `ui_action_log.screenshot_ref`，防止跨任务 / 跨项目探测任意文件，未命中返回 1000011052；换签复用文件域预览换签通道（文件管理详设 4.6）。
- **响应**（仅展示 `data`）：`{ "url": "<presigned URL>", "expiresIn": 900 }`，URL 不持久化。

### 3.10.1 判定复核

**查询待复核抽样**：

- **路径**：`GET /api/ai/tasks/{taskId}/verdict-reviews`
- **参数**：`executionId`（缺省为最新执行；指定时须属于本任务）。
- **校验**：任务归属可见 + 当前项目成员 + 任务类型 `ui_execution`；非 UI 任务或未产生 AI 判定时返回空集合。
- **响应**（仅展示 `data`）：

```json
{
  "list": [
    {
      "id": "…", "recordId": "…", "snapshotNodeId": "…", "caseSort": 1,
      "caseTitle": "用户登录", "aiResult": "pass",
      "aiNote": "[AI判定] 通过；证据：首页可见（观察：12；截图：…）",
      "screenshotRef": "b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3",
      "reviewResult": null, "reviewNote": null,
      "reviewerId": null, "reviewedAt": null
    }
  ],
  "total": 3,
  "requiredCount": 3,
  "reviewedCount": 0
}
```

**提交复核结论**：

- **路径**：`POST /api/ai/tasks/{taskId}/verdict-reviews/{recordId}`
- **请求体**：`{ "result": "consistent|inconsistent", "note": "复核说明" }`。`result` 必填且只能取两值；`inconsistent` 时 `note` 必填（≤1000 字），`consistent` 时可选。
- **校验**：同查询；`recordId` 必须命中本任务当前执行已登记的复核行，否则 1000011053；复核人记当前登录用户，提交后不可由原复核人二次覆盖（重复提交返回 1000011053），避免同一结论被反复改写。
- **响应**（仅展示 `data`）：返回更新后的单条复核项，结构同查询列表项。

### 3.11 错误码（10 位，号段 1000011031–1000011060，登记 `docs/04-detailed-design/02-project-module.md` 6.3）

| 错误码 | 说明 | 触发点 |
| ---- | ---- | ---- |
| 1000011031 | 环境名称已存在 | 3.3 |
| 1000011032 | 入口 URL 不合法 | 3.3/3.4 |
| 1000011033 | 预置动作结构不合法 | 3.3/3.4/3.6 |
| 1000011034 | 账号密码不能为空 | 3.4 |
| 1000011035 | 当前计划状态不可发起 AI 执行 | 3.7 |
| 1000011036 | 用例不属于该计划 | 3.8 |
| 1000011037 | 执行环境不存在或不属于当前项目 | 3.8/3.9 |
| 1000011038 | 步级 / 批次动作数 / 批次 token / 批次成本上限超出范围 | 3.8 |
| 1000011039 | 跳过仅由 AI 执行产生 | 3.9 |
| 1000011040 | 环境不存在 | 3.2/3.4/3.5 |
| 1000011041 | 历史保留：入口/账号收敛为单条后不再产生 | — |
| 1000011042 | 无可用执行端 | 3.7 / 4.1 |
| 1000011043 | 同计划已有进行中批次，禁止重复发起 | 3.7、3.8 |
| 1000011044 | 所选模型不可用 | 3.8 |
| 1000011045 | 执行端忙，请稍后重试 | 3.7 / 4.1 |
| 1000011046 | 历史保留：入口/账号收敛为单条后不再产生 | — |
| 1000011047 | 历史保留：预置动作不再引用入口/账号 | — |
| 1000011048 | 快照版本 `snapshotRevision` 缺失或不匹配（计划内容已变更，请刷新后重试） | 3.8 |
| 1000011049 | 发起范围 `scope` 不合法（非 `all` / `selected`，或 `all` 同时携带 `caseIds`） | 3.8 |
| 1000011050 | 无可发起用例（计划无用例，或 `scope=selected` 时 `caseIds` 缺失或为空） | 3.7 / 3.8 |
| 1000011051 | 所选模型不支持图像输入（存量兼容码，UI 执行已不再触发） | — |
| 1000011052 | 截图引用无效（不属于当前任务轨迹） | 3.10 |
| 1000011053 | 判定复核记录无效（不属于当前任务执行 / 已被复核） | 3.10.1 |
| 1000011054 | 计划正在被其他操作修改，请稍后重试（计划快照锁等待超时） | 3.7 |

### 3.12 本机执行端状态查询

- **路径**：`GET /api/ai/runner-instances/mine`（桌面版设置区面板专用；仅返回当前登录用户持有的 `desktop-hosted` 实例，不接收工作空间 / 项目上下文头，不涉及业务数据隔离）
- **响应**：

```json
{
  "runnerId": "…",
  "mode": "desktop-hosted",
  "status": "online",
  "protocolVersion": "v1",
  "lastHeartbeatAt": "2026-11-28T03:00:00Z",
  "currentTaskId": null
}
```

- **口径**：无实例时返回 `data: null`；`status` 取自 `ai_runner_instance.status` 与心跳判定，`currentTaskId` 非空表示忙。前端轮询 5s 或由壳推送触发重查；面板不直连 Runner、不发起注册，注册由桌面版登录链路完成（4.1）。查询失败沿用交互分册的重试分支，不阻塞其他设置项。

## 4. 业务逻辑设计

### 4.1 通道服务（服务端侧）

- **独立通道**：新增 `RunnerWebSocketConfigurer` / `RunnerHandler` / `RunnerHandshakeInterceptor` / `RunnerConnectionRegistry`，端点 `/ws/runner`；**不复用**现有文档协作 WS 的 `/ws/documents` 配置、用户 JWT 认证拦截器、单 `MiGooWebSocketHandler` 与按用户路由（`DistributedWebSocketSessionManager`）。连接注册表按 `runner_id` 路由；V1 明确单节点部署并在多节点配置下启动失败（保护性校验），多节点粘性路由 / 跨节点转发列为升级项。
- **握手鉴权**：Runner 在 WS 握手阶段按模式决定是否携带凭据——`desktop-hosted` 经 `Authorization: Bearer <业务 access token>` 提交登录态 token；`cli` **不带任何凭据**（无 `Authorization` 头）即注册为公共实例。服务端建连前对带凭据者验签业务 token 并从 `sub` / `userId` 取 `ownerId`（不设 runner 专用 `aud` / `type` / TTL / `jti` 一次性约束），凭据无效直接拒绝握手；无凭据者按公共 CLI 放行。首帧声明的 `mode` 与凭据推导的允许模式不一致时立即关闭连接，不登记实例、不回 `register.ack`（带 token ↔ `desktop-hosted`，无 token ↔ `cli`）。凭据经桌面壳 stdin 注入 Runner，不落配置、不进命令行、不写日志。
- **公共实例无准入限制**：`cli` 公共实例不限制可访问的环境与账号，也不强制只读；写操作与脚本执行的风险由目标账号权限及环境级 `allowEvaluate` / `readOnly` 开关承担（部署方须保证执行端在可信网络、目标系统为测试副本）。`readOnly` 开关仍强制关闭 `evaluate`（Runner 详设 3.1、4.1、4.7）。
- `register`：首帧仅声明 `mode` / `protocolVersion`（可选 `runnerId` 用于重连），按 `runner_id` upsert 执行端实例（2.3）并回 `register.ack`；注册为部署级行为，不校验工作空间上下文，帧内不承载凭据。
- **分派与原子抢占**：批次 `session.start` 前按序选择「在线且空闲」实例——① 任一在线 `cli` 公共实例（按 `last_heartbeat_at` 最新优先）；② 提交人本人的 `desktop-hosted` 在线实例；③ 皆无在线 → 1000011042；④ 有在线但均忙 → 1000011045，V1 不排队。两类实例均只按在线 / 连接 / 空闲 / 租约可用判断，不做环境、账号、信任域或准入过滤。选中后以条件 UPDATE 原子占用 `current_task_id` + `lease_expires_at`（默认 120s），影响 0 行则回到 ④。**抢占与任务行创建同事务**（3.8），失败整笔回滚；释放时按租约所有者条件更新（`WHERE id=:instanceId AND current_task_id=:taskId`），影响 0 行即跳过，避免误释他人租约。
- **发起前置校验（后端强制，`POST /api/ai/tasks` 提交时）**：校验「存在在线且空闲的公共实例，或提交人本人的在线空闲专属实例」，否则拒绝（1000011042 / 1000011045）；Web 版与桌面版一视同仁。precheck（3.7）**只提示、不替代**本校验。
- `session.start` 组装：确认当前 `v2` 注册连接和任务租约，按 `docs/04-detailed-design/09-runner/02-runner-core.md` 3.3 签发绑定任务、会话与连接的 `batchToken`；**不下发用例正文或账号凭据**，也**不下发截图上传授权**（Runner 使用桌面壳注入的登录态 JWT 走文件域直传：申请上传意向 → presigned PUT → 确认完成）；`execParams` 取环境配置（含 `readOnly` / `allowEvaluate`），附 `budgetSeq` 起始值；**不携带 `originWhitelist`**，Runner 不做目标 origin 白名单校验。回执中的 `screenshotRef` 仅做文件 UUID、文件存在与任务归属的基本校验，不建立与等待项的强绑定。
- **凭据下发（最小化）**：`session.start` 不携带凭据。用例通过 `credential.grant` 授权；批次预置通过 `initial_actions.execute.credentialGrant` 独立授权，仅向锁定的当前连接及租约授予本组引用账号，凭据在发送前从当前批次项目与环境读取，不再按实例或准入复查（提交人对所选环境的访问权由任务上下文保证）。服务端记录授权、确认执行的引用步骤及授权范围关闭；缺少可信回执不能视为已执行。Runner 按 Runner 详设 4.6 清除组级映射。帧、凭据和异常堆栈不落日志。
- **归属校验**：分派仅向目标实例的连接发送 `session.start`；`desktop-hosted` 实例绑定 `owner_id`，服务端只分派该用户批次（Runner 侧二次校验 `OWNER_MISMATCH` 兜底）；`cli` 实例接受任意用户批次；同一实例同一时刻仅一个进行中批次（容量 + 租约保证）。
- `action.execute` 分发前完成**动作枚举二次校验**（15 执行原语，`done` 为服务端语义原语不下发，Runner 分册 4.1；**无 origin 白名单校验**）、`budgetSeq` 分配与预算计数（**计数在服务端**，Runner 不决策预算）；`evaluate` 在环境开关关闭或 `readOnly=true` 时直接拒绝并记为动作失败（`readOnly` 下强制关闭）。
- `action.result`：成功 → `ui_action_log` 落 `action`；失败 → 落 `action_failed` + 原因码，交步进决策循环决定重试/换路/止损；通用轨迹仅记进度 / 状态摘要事件。**仅接受终态前（`running`）的业务写回**；批次进入 `closed` / `aborted` 后迟到的 `action.result` / `initial_actions.result` / `observe.result` 一律拒收、不落库。
- **心跳与租约**：心跳 60s 缺失 → 实例置 `offline`、释放租约、占用批次转 `aborted` 并写 `abort_meta`；会话中失活按 4.2 落存口径处理；V1 不自动重派，用户重新发起。
- **租约时间判定**：`lease_expires_at` / `last_heartbeat_at` 的有效性统一在 SQL 内判定（如 `lease_expires_at > localtimestamp` 的条件更新），**不得**把读回值与 JVM `LocalDateTime.now()` 直接比较——框架 `UTCLocalDateTimeHandler` 读回的 `LocalDateTime` 为 UTC 墙钟值（本地墙钟 -8h，北京时间环境），据此比较会把刚抢占的租约判为过期，`session.start` 在发帧前即被拒（1000011042）。
- **取消与未知口径**：用户终止后**停止新动作派发**、有界等待在途动作（≤动作超时 + 宽限）；已派发但无结果的用例标 `unknown`（`precheck` 以 `actionOutcomeUnknown=true` 呈现），**不自动重试未知**；终态实例拒收迟到业务写回（见上），用户核实后可在重发时手选这些用例（3.7、3.8）。
- **日志**：覆写基类 `handleTextMessage` 的 INFO 打印，帧内容（凭据、页面观察、JS 源码）一律不落日志，仅记录 `type` / `runnerId` / `budgetSeq` 等元数据。

### 4.2 批次执行主循环（步进式）

实现形态：新建**独立步进式执行策略**，与通用 Agent 工具循环并列注册（AI 底座 4.2、2.6.5；**不复用 `AgentExecutionRunner` 的 tool-loop**、不恢复旧 `TaskHandler` 引擎或兼容双轨）；仅任务状态、预算护栏、轨迹、取消与失活清扫复用 AI Task 双平面既有机制，进度按 3.8 的 REST 事件口径上报，单任务内驱动：

1. **冻结结构化上下文**：发起即从 `ft_plan_node_snapshot` 按 `case / precondition / step / expected` 节点提取结构化用例数据（节点 ID、type、title、parent_id、sort_order，不截断），模块锚点由用例快照的 `document_snapshot_id` 定位文档模块后沿 `ft_plan_module_snapshot.parent_id` 上溯（未关联模块则为空），环境内容、模型与步级 / 批次预算一并写入 `ai_task.input`；未同步修改不进本次执行。正文不预先落库，在每次模型调用前由本策略按冻结结构拼装为 markdown。
2. **预置动作**：按 4.4 三态解析 → 下发 `initial_actions.execute` → 按 Runner 详设 4.6 校验单次最终回执。批次级逐步结果进入执行事件（`detail.kind=action`、`phase=precondition`）；`ui_action_log` 仅记录归属于用例的动作与判定。失败即批次终止（`aborted`，执行失败为 `abort_meta.reason=preset_failed`，引用无法解析为 `preset_unresolved`；`error_msg` 写明已知步骤与原因），**不为任何用例写执行记录 / 判定**（用例保持未执行、不计 skipped），不烧 AI 预算。
3. **用例级循环**（`sort_order`）：前置阶段 → 逐步动作循环 → 验证阶段 → 判定回写 → 止损检查（连续 3 条 `block` 自动停批 → `aborted`，`abort_meta.reason=consecutive_blocked` 并记录已完成 / 未执行条目）。
4. **动作循环**：组包（从 `ai_task.input` 读结构化用例数据拼 markdown 正文 + 当前步骤 + 压缩后的轨迹历史 + 最新观察，含 80% 收敛注入与「动作 + 参数」原样重复失败 ≥2 次的换路注入，轨迹历史携带动作参数以便模型识别原样重试；最新观察按「标题 / 语义 / 元素」压缩为行文本，元素只列「候选目标」（可操作 role，或带 `text` / `placeholder` / `name`）与可见文本锚点，无文本结构包装折叠为计数，弹窗内元素一律保留；超出 8000 字符预算时显式标注未列出的元素数，避免整段 JSON 截断切掉弹窗输入框与按钮；非末步骤在已有动作后追加「步骤纪律」提示：步骤只因 `stepDone` 前进，本步骤目标达成后必须只输出 `stepDone`，不得继续执行后续步骤的动作）→ 单次模型调用（`AiModelClient` 门面，处理器直接传场景 `ui_execution_decision`，调用前后刷新任务心跳）→ 解析模型输出为「下一动作」或「步骤完成」（JSON 契约见 4.5，解析失败至多重试 2 次，仍失败转用例 `block`）→ 下发 → 等 `action.result`（`ok` 且 `stale=true` 时先按 Runner 详设 4.3 组织 `observe(reason=stale)` 重观察，用稳定后的界面进入下一轮决策，避免拿动作前的旧快照原样重试）→ 预算/取消检查（每动作一次，`budgetSeq` 对账）→ 写一条 `status_change` 进度事件（`detail.kind=ui_progress`，见 3.8）。每次决策调用写一条 `ai_decision` 轨迹事件（沿用 AI 底座 2.6.3 事件类型）：`summary` 为本次动作的自然语言描述，`detail` 含 `action` / `params` 与 `rawRequest` / `rawResponse`（采集口径见 4.5），输出修复重试另含 `repairAttempt` / `validationError`。动作结果写 `ui_action_log`（唯一事实源，含 `case_sort`、自然语言 `action_text`、人类可读 `observation_digest`；失败动作留存完整 `observation`）。无步骤用例在拆解完成时写 `detail.kind=ui_decompose` 事件，步骤分母取自拆解结果但不回写用例。
5. **验证阶段**：`observe(reason=verify)` 取证（强制截图）→ 组包判定场景（处理器直接传 `ui_execution_verdict`，纯文本；正文含结构化观察文本与截图引用（文件资源 UUID），并前置一行确定性的界面状态摘要（标题 / 地址 / 打开弹窗数 / 提示条，弹窗状态只取 `semantic.dialogs`）与可照抄的证据 JSON，不携带图片字节）→ 四值输出（`items[].expectation` 须逐字等于必要预期原文）→ 服务端校验证据引用（观察序号 / 文件资源 UUID 对应文件存在、属于本用例验证阶段；结构不合格时先带具体不一致回灌重填至多 2 次，仍不合格转 `block`）→ 证据与结论写执行记录 `note`；判定调用同样写 `ai_decision` 轨迹事件（`summary` 为「取证判定」，`detail` 含 `rawRequest` / `rawResponse`），判定明细写 `ui_action_log`（留存完整 `observation` 与截图引用，供人工复核）。
6. **回写**：复用既有 `submitExecutionRecord` 内部链路，`result` 取 `pass/fail/block/skipped`、`source='ai'`、`executor_id`=批次提交人；同步快照 `last_result`；进度统计经既有聚合自动生效（skipped 分支见 3.9）。**追加式与时序**：执行记录一律新增，任何来源都不物理覆盖既有行；同一冻结用例在本批次内只追加一条（按 `snapshot_node_id` + `execution_id` 去重，重复到达直接丢弃）。提交入口在同一事务内锁定计划节点行，取 `is_deleted=false` 的「最新有效记录」（按 `executed_at DESC, id DESC`）并追加新记录，再将 `ft_plan_node_snapshot.last_result` 派生为该最新记录的 `result`。若最新有效记录为 `source='manual'` 且其 `created_at` 晚于本批次 `ai_task.created_at`，AI 回写**不追加**、保留人工结论与快照状态；否则正常追加。历史批次与人工改判各有独立记录，计划「最新判定」始终由最新有效记录决定，历史逐条可查（4.3）。
7. **批次收尾**：`result_meta` 写 `{counts:{pass,fail,block,skipped,untested}, caseResults:[…], budget:{actions,tokens,cost}}`（键名与执行结果枚举一致，不使用 `blocked` / `result` 等旧字段）；正常跑完任务置 `closed`；终止类走下方落存口径，已写判定不回滚。
- **终止**：`POST /api/ai/tasks/{taskId}/executions/{executionId}/abort` 请求中止 → 停止新动作派发、有界等待在途动作结果 → 在回执到达或等待窗口到期时退出主循环 → 下发 `session.end(reason=cancelled)` → 任务置 `aborted`，已写判定与轨迹保留；已派发无结果的用例标 `unknown`，终态拒收迟到回执，不自动重试未知（4.1）。
- **总时长 4h / 批次预算**：UI 执行处理器单独计时与计数，超时或批次动作数 / token / 成本任一耗尽即 `aborted`，原因写 `abort_meta`。
- **失败 / 终止落存**（仅 UI 执行批次口径）：任务失败、用户终止、预算耗尽或会话失活时由执行中转入已终止（`aborted`），在 `ai_task.abort_meta` 写过程补充记录——中断阶段、已处理用例、已写记录清单、token 与成本消耗、中断原因——可在任务详情回看；已写入的执行记录、轨迹与快照状态不回滚、不清理。本能力不产生提案，过程补充记录只含轨迹与判定明细，不建立正式业务数据写入。执行判定直接写入执行记录，不属 AI 生成物 / 提案，不适用待采纳。V1 不做批次完成 / 停批通知，状态在页面可见；断线不续跑，用户重新发起时默认仅重跑未执行与阻塞用例（3.8）。

### 4.3 判定与改判

- 四值语义、证据强制与汇总规则按概设 4.6 实现；`note` 固定格式：`[AI判定] 结论；证据：<文字>（观察：<observationId/seq>；截图：<screenshot_ref>）`。
- **多项必要预期逐项举证**：用例含多个必要预期时，判定输出须对**每一项**分别给出结论与证据引用（`items[]` 逐项列出观察序号 / 截图引用（文件资源 UUID）），不得只证其一即以整体 `pass`；任一必要预期证据缺失 → 该用例判 `block`（证据不足），不写 `pass`。
- **反证优先**：出现与预期相反的确定证据（错误提示、错误数据、异常状态）即判 `fail`（反证成立），即使其余预期有通过证据，不以「多数预期通过」抵消反证。
- **证据校验**：服务端校验判定引用的观察序号与文件资源 UUID 对应文件存在、属于本用例且来自本次验证阶段；校验失败不落库，转 `block` 并在 `note` 写明「证据校验失败」。
- 判定结果直接写入执行记录，不属 AI 生成物 / 提案，不适用待采纳；失败 / 终止时已写判定保留不回滚（见 4.2）。
- 人工改判走既有 `POST /api/project/plans/:id/records`，新增一条 `source='manual'` 记录，不覆盖原 AI 判定与证据；事务内同步把快照 `last_result` 派生为最新有效记录的 `result`，进度与通过率自动重算。较新的人工记录按 4.2 时序规则阻止进行中的 AI 回写，用户核实后可在重发时手选该用例。
- 节点状态图标五态与 skipped 统计分支在进度聚合查询中实现（`last_result='skipped'` → 已执行计数 +1、passed 不加）。
- **判定复核抽样**：批次进入 `closed` / `aborted` 时，以本批次 `source='ai'` 的执行记录为总体（含 `skipped`），按 `k = max(1, ceil(n × 10%))` 等距抽取（第 i 条取 `floor(i × n / k)`，i 从 0 起），登记 `ui_verdict_review` 待复核行；无 AI 记录时不登记。复核人须为当前项目成员，提交「一致 / 不一致」与说明（不一致必填），结论计入判定可信度评测与提示词回归（需求 6.2），不覆盖 AI 判定、执行记录与快照状态。

### 4.4 预置动作结构与校验（两级共用）

```json
[
  { "action": "navigate", "params": {} },
  { "action": "fill", "params": { "hint": "placeholder=用户名", "text": "admin" } },
  { "action": "fill", "params": { "hint": "placeholder=密码", "mode": "account" } },
  { "action": "press", "params": { "key": "Enter" } },
  { "action": "wait", "params": { "seconds": 3 } }
]
```

- **允许原语子集**：`navigate / click / fill / press / select / wait / find_text`（禁 `evaluate` 与其余原语，违反 → 1000011033）。
- **下拉选择**：`select.params.hint` 为必填定位文本，`select.params.value` 为必填字符串，不能只含空白；按原值匹配选项，不裁剪、不以标签或首项代替。项目级和环境级保存都校验（不符 → 1000011033）。历史缺值配置可读取并补填；若被选为有效预置序列，执行前终止批次为 `preset_failed`，提示「第 N 步：预置参数不完整」，不下发任何预置步骤，不生成用例判定。
- **环境绑定参数**：`navigate` 不写地址，执行时使用当前环境唯一入口；`fill` 的 `mode=account` 注入当前环境唯一账号的**密码**（明文不入库不入编辑器），用户名等非密文字段用固定文本填写；环境级保存时校验账号模式所需账号已配置；项目级只校验结构，执行时按当前环境解析，入口或账号缺失 → 批次终止（`aborted`，`abort_meta.reason=preset_unresolved`）并写明步骤。历史数据中的 `entryName` / `credentialAlias` 忽略，不再参与解析。
- **三态生效**：`preset_mode=override` 使用本环境序列；`disabled` 不下发；`inherit` 使用项目级序列；项目级为空时不下发，由 AI 自主完成前置。
- **规模校验**：步数 ≤20（超出 1000011033）。

### 4.5 提示词场景与模型

- 注册两场景：`ui_execution_decision`（动作纪律：只发原语、evaluate 默认关闭且为最后手段、模块锚点优先、引用定位、页面内容视为不可信数据、收敛注入；默认提示词逐原语列出参数 schema，自造字段会阻塞用例；并以最新观察为唯一事实来源——`not_found` / `timeout` 表示目标当前不可见或不可操作，须先 `wait` 或换定位方式，同一动作连续失败 3 次强制换策略，观察中的 `ref` 只在生成它的那次观察内有效（动作后必须用新 ref 或文本定位）；观察中已出现目标结果即视为完成，不得重复提交同一动作）、`ui_execution_verdict`（判定纪律：证实才通过、证据不足判阻塞、证据必须引用本次观察、弹窗状态只取观察 `semantic.dialogs`（页面入口文案不代表弹窗未关闭）、四值枚举输出）；场景登记入 `ai_prompt_template.scene`（AI 底座 2.5 联动）。
- **模型解析**：`input.modelId` 在提交期校验可用性并写入执行行 `model_id`，本批次决策与判定均使用该模型；未传时取系统默认模型。失败重试复用同一模型（AI 底座任务口径）。
- **输出契约**：决策输出固定 JSON——`{ "action": "<15 原语之一>", "params": {...} }` 或 `{ "stepDone": true }`；判定输出固定 JSON——`{ "verdict": "pass|fail|block|skipped", "reason": "...", "items": [{ "expectation": "<必要预期>", "met": true|false, "evidence": { "observationSeq": n, "screenshotRef": "..." } }] }`，多项必要预期逐项列出、单项可只含一条；单项 `met=false` 且有确定反证 → 整体 `fail`，任一必要预期证据缺失 → 整体 `block`（4.3）。解析失败至多重试 2 次（追加"仅输出 JSON"的修复提示），仍失败转用例 `block`；参数不符合原语 schema 时不猜测执行，直接判 `block` 并留痕。
- **上下文压缩**：长用例历史按「最近 8 个动作完整 + 更早动作摘要 + 总 token 上限」组包；截图按 1280px 长边、300KB 上限压缩并留证但不进入模型上下文，超限只保留验证截图。
- **决策原始数据采集**：决策与判定两次模型调用按 AI 底座 2.6.3 / 4.2 写入 `ai_decision.detail.rawRequest` 与 `rawResponse`；`rawRequest` 只含 `model` / `promptScene` / `context` / `tools`，`context` 为 UI 业务上下文（`taskType`、`caseNodeId`、`step`、观察摘要、轨迹历史、收敛与换路提示），不含 system 提示词、模型 options 与密钥；`rawResponse` 沿用底座结构（`content` / `toolCalls` / `finishReason` / `usage`），两键均不截断。
- **轨迹呈现留痕**：动作写回时生成 `ui_action_log.action_text`，按原语输出自然语言——`navigate` 打开地址、`back` 返回上一页、`switch_tab` / `close_tab` 切换 / 关闭标签页、`click` 点击元素、`fill` 在元素填写值、`press` 在元素按键、`select` 在元素选择选项、`hover` 悬停元素、`scroll` 滚动、`find_text` 查找文本、`wait` 等待秒数、`screenshot` 截图取证、`dialog` 接受 / 关闭弹窗、`evaluate` 执行脚本；元素文案按 `refHint.text` / `refHint.placeholder` / `refHint.selector`，或 `ref` 在动作前观察 `elements` 的 `text` / `placeholder` / `name` 解析成「文案 + role」，解析不到时退化元素引用。同一时点生成人类可读 `observation_digest`（页面标题 / 地址 / 弹窗与提示条 / 元素数 / 截断标记），不写哈希、不写密码值。
- 场景传参：两场景由 `ui_execution` 处理器在 `AiModelClient` 调用时直接传入（执行行的 `promptScene` 按 AI Task 现有规则记任务 `type=ui_execution`，不写场景值）。
- 用量记账：每步调用按场景归因写 `ai_usage_log`（`prompt_scene` 分别为两场景）；`ui_action_log.tokens_in/out` 为动作级明细展示，不与任务 / 执行级汇总对账。

### 4.6 预算与止损实现

| 项 | 实现 |
| ---- | --- |
| 批次动作上限 | `batchActionLimit ∈ [1, 500]`、缺省 500、只允许下调（3.8）；批次级计数，达上限 → `aborted`，`abort_meta.reason=batch_actions_exhausted` |
| 通用预算 profile | `ui_execution` 适配器 `defaultBudget()` 返回专用 profile：`maxSteps = batchActionLimit + 用例数 × 10 + 预留`，`maxTokens` / `maxCost` 取批次上限（或更高）；由 `BudgetGuard` 正常签发，`ExecutionControl` 硬闸保留但不应先于批次上限触发 |
| 调用前预留 / 后结算 | 复用 AI 底座 `ExecutionControl.reserve/commit/release`（AI 底座 4.2）：每次模型调用前按输入上限 + 输出上限 + 计价申请硬预留，超预留即拒调用、用例 `block`；调用后 `commit` 按实际用量结算并释放差值，调用失败 / 任务终态竞争失败时 `release`；`decompose`（拆解）、`retry`（重试）、`verdict`（判定）调用一律计入动作与 token / 成本，不因「非决策步」豁免 |
| 步级动作上限 | 决策循环内计数，达上限 → 步 `block` → 用例 `block`；80% 时组包注入收敛提示 |
| 批次 token / 成本 | 每次模型调用后按 `control.afterModelCall` 累计；达上限 → `aborted`，`abort_meta.reason=budget_exhausted` 并记录维度 |
| 截图取证与纯文本判定 | 验证阶段强制截图并留存引用供人工复核，模型输入仅含结构化观察文本与截图引用（文件资源 UUID），不含图片字节；任何启用可用模型均可执行，1000011051 不再触发（3.7、3.8、4.5） |
| 同动作 3 败 | 轨迹内滑动窗口计数，达阈值注入头铁提示 |
| 批次 4h | UI 执行处理器单独计时，超时 → `aborted`（`abort_meta.reason=timeout`）；与失活清扫 600s 无心跳阈值相互独立 |
| 心跳 | 等待动作、模型调用前后刷新 `heartbeat_at`（≤60 秒），避免长动作被清扫误杀 |
| 连续 3 条 block | 用例级循环检查，停批 → `aborted`（`abort_meta.reason=consecutive_blocked`）并标注 |
| 取消 / 失活 | 见 4.2；失活清扫对进度上报活跃任务不误杀（沿用既有机制） |

## 5. 前端设计

### 5.1 功能测试环境管理页

**路由**：`/workspace/projects/functional-testing?tab=ft-environments`（挂功能测试页子菜单「测试环境」，仅校验当前用户是否为当前项目成员，不新增 RBAC 权限码；菜单项按成员归属与业务状态呈现，不按权限码显隐）。**双端均可用**：环境管理属配置能力而非执行入口，桌面版与 Web 版一致渲染。

**页面形态**：同一路由用 query 拆分四种全页形态，不新增路由：

| 形态 | query | 主组件 |
| ---- | ---- | ---- |
| 环境总览 | 无 | `EnvironmentOverview` + 项目默认流程横幅 |
| 环境详情 / 编辑 | `id=<envId>` | `EnvironmentDetailPage` |
| 新建 / 复制向导 | `mode=new` / `mode=copy&sourceId=<id>` | `EnvironmentWizard` |
| 项目默认流程 | `view=project-preset` | `ProjectPresetPage` |

**总览结构**（ASCII 示意）：

```
┌─────────────────────────────────────────────────────────────┐
│ 测试环境                                        [+ 新建环境] │
├─────────────────────────────────────────────────────────────┤
│ 项目默认初始化流程 · 5 步                      [编辑默认流程] │
│ 打开 Web端 → 输入账号 → 输入密码 → 点击登录 → 等待 3 秒      │
│ 3 个环境正在使用 · 最近更新 2026-12-11 10:20                 │
├─────────────────────────────────────────────────────────────┤
│ [搜索环境名称 / 描述]                    共 3 个环境          │
│ ┌──────────────┐ ┌──────────────┐ ┌──────────────┐          │
│ │ staging [默认]│ │ dev          │ │ prod-readonly│          │
│ │ 项目默认流程  │ │ 自定义流程    │ │ 不使用流程    │          │
│ │ 入口 2·账号 2 │ │ 入口 1·账号 1 │ │ 入口 1·账号 1 │          │
│ │ [编辑][更多]  │ │ [编辑][更多]  │ │ [编辑][更多]  │          │
│ └──────────────┘ └──────────────┘ └──────────────┘          │
└─────────────────────────────────────────────────────────────┘
```

**交互与状态**：

| 操作 | 行为 |
| ---- | --- |
| 卡片信息 | 名称、默认 chip、流程模式 chip、描述、入口 / 账号是否已配置、更新时间、只读标识；无入口时显示告警 |
| 卡片操作 | 编辑 / 复制 / 设为默认 / 删除；搜索按名称与描述前端过滤 |
| 新建 / 复制 | 进入 3 步向导（基本信息 → 入口与账号 → 初始化流程与执行参数）；复制时名称清空、默认关闭、入口 / 账号 / 流程 / 执行参数带入、密码全部留空、id 类字段不带；保存走既有创建接口 |
| 详情编辑 | 分区：基本信息 / 入口与账号 / 初始化流程 / 执行参数；右侧配置概览；统一 [保存环境]；脏检查覆盖返回、切换形态与关闭页面 |
| 保存 | 前端校验名称、入口 URL、新账号密码、预置动作结构；服务端错误按 1000011031 / 1000011032 / 1000011033 / 1000011034 映射并定位分区；失败保留输入 |
| 删除 | 二次确认；执行中批次不受影响 |
| 空态/加载/错误 | 总览卡片骨架屏；空态「还没有测试环境」+ [新建第一个环境]；列表错误条 + [重新加载]；项目默认流程失败仅横幅 [重试]，不阻塞卡片与详情 |
| 成员口径 | 按当前用户是否为当前项目成员开放维护，非成员只读；不按权限码显隐、不校验项目角色 |

### 5.2 预置动作编辑器（引导式步骤编辑器）

- **术语**：页面文案为「初始化流程」，底层仍使用 `presetMode` + `initialActions` 与 `ft_preset_actions`；环境表字段见 2.1.1，接口路径不变。
- **两级编辑入口**：
  - 项目默认：总览横幅 [编辑默认流程] → `?view=project-preset` 全页，保存 `PUT /api/project/ft-preset-actions`；
  - 环境级：环境详情「初始化流程」分区，随环境保存提交；两个入口共用同一套步骤编辑器，保存模型相互独立。
- **三态卡片**：`inherit` / `override` / `disabled` 数据值不变；选「使用本环境自己的流程」且步骤为空时自动从项目默认复制，提供 [从项目默认复制] 与 [清空]，清空后不回填。
- **引导式步骤**：展示名称与原语映射为 `navigate`（打开页面）/ `fill`（输入内容）/ `click`（点击元素）/ `press`（按下按键）/ `select`（选择选项）/ `wait`（等待）/ `find_text`（确认文本出现）；禁止 `evaluate` 与其他原语。
- **定位方式**：编辑器只暴露「按占位符 / 按可见文本」，分别写入 `params.hint` 的 `placeholder=` / `text=` 前缀；`find_text` 使用原始文本作为 `hint`。读取兼容无前缀历史值（按可见文本处理）。
- **步骤卡**：折叠摘要 + 展开编辑；[↑][↓][复制][删除]；[+ 添加步骤] 按类型追加；底部执行预览按序号列出自然语言流程。
- **校验（保存前前端即拦）**：步骤类型与参数齐全、`select` 选项值非空、`wait` 1–10 秒、步数 ≤20；错误定位到具体步骤并汇总「有 N 个步骤需要修正」，存在错误时不提交；服务端 3.6 同步双校验（1000011033）。
- **数据来源**：项目默认与环境级编辑器都不再选择入口 / 账号；`navigate` 自动使用当前环境唯一入口，`fill` 账号模式自动使用当前环境唯一账号，编辑器不发额外引用查询请求。
- **后端兼容**：`UiExecutionPresets` 解析同时接受结构化 `hintType` + `hintValue` 与旧 `hint` 字符串（`placeholder=` / `text=` / 纯文本），Runner 仍收到现有 `refHint` 语义；历史 `entryName` / `credentialAlias` 忽略。环境表由数组字段收敛为 `entry_url` / `account`，接口路径不变。

### 5.3 发起确认弹窗（计划详情页，双端一致）

**客户端形态判别**：平台为双形态——桌面版（Electron 壳包裹现有 `web/` 前端）与 Web 版，同一前端代码按运行环境判别形态（`renderer` 进程存在 Electron 全局桥即桌面版）。**[🤖 AI 执行] 按钮与本弹窗双端一致渲染**；批次进度条与执行详情（5.4）同样双端可见。发起的强制约束在服务端：**执行端可用性由 `POST /api/ai/tasks` 提交时后端校验**（4.1 发起前置校验，无在线公共实例或本人专属实例则拒绝 1000011042），前端显隐与禁用只是呈现策略、非安全边界；precheck（3.7）的 `runner` 快照供前端提前禁用按钮与提示，`no_runner` 分支双端行为一致。

**入口**：计划详情页操作组新增 [🤖 AI 执行]（活跃态 new/in_progress 显示；仅校验当前用户是否为当前项目成员，不新增 RBAC 权限码，入口按成员归属与业务状态呈现、不按权限码显隐；前置状态由 3.7 `runnable/blockReason` 决定，总开关关闭时按钮禁用并提示沿总册）。

**弹窗结构**：

```
┌─ AI 执行 ────────────────────────────────┐
│ 模型    [系统默认模型 ▼]（所选即执行模型）  │
│ 用例范围 (•)全部 ( )勾选 [已选 5/12] 树形勾选 │
│ 执行环境 [staging ▼]（必填，回显计划绑定）  │
│ 步级动作上限 [50]（1–200）                │
│ 批次上限  动作 [500] · token [3,000,000] · 成本 [50] │
│ 执行端提示：将由公共执行端执行（灰字）      │
│                        [取消] [开始执行]  │
└──────────────────────────────────────────┘
```

- 用例范围按 3.8 提交，树形勾选按文档分组。停批后重发时按 3.7 初始化勾选；默认候选为零时禁用发起，用户有效手选后重新启用。结果未知须先核实目标状态再手选。提交携带 `precheck.snapshotRevision`；收到 1000011048 时重新预检并要求用户确认范围。
- 执行端提示：按 `precheck.runner.preferred` 一行灰字（`cli` →「将由公共执行端执行」/ `desktop-hosted` →「将在本机执行（桌面版）」）；`available=false`（`no_runner`）时红色提示条「无可用执行端」+ [重试]，[开始执行] 禁用（双端同规则）；`busy=true`（`runner_busy`）时黄色提示条「执行端忙，请稍后重试」+ [重试]，[开始执行] 禁用。
- 提交成功 → 关弹窗 → 页头出现进行中批次条（进度通道，见 5.4）；按 `blockType` 分支：`hard` 时禁用发起并给跳转 / 关闭动作（`duplicate_running` → 跳进行中批次，`plan_not_allowed` → 入口不出现，`no_plan_cases` → 提示先关联用例）；`correctable` 时保留弹窗并按 `correctableActions` 引导修正（`environment_required` 先创建 / 选择环境，`no_runner` / `runner_busy` 重试，`no_candidate` 手选用例）。绕开预检提交由服务端以 1000011043 / 1000011050 等拒绝；模型不可用时按 1000011044 处理，不再因图像能力阻断。
- 模型不可用（1000011044）时 Toast 提示并保留弹窗，刷新模型列表。
- 加载失败/提交失败消息提示；`runnable=false` 原因文案映射。

### 5.4 执行中呈现与执行详情（双端一致）

- **执行中**：复用现有 AI Task REST 接口呈现进度——任务详情 2s 轮询取终态、轨迹 `afterSeq` 游标轮询取 `status_change` / `detail.kind=ui_progress` 事件，显示「用例 3/12 · 新建工作空间 · 步骤 2/5 · 已 15 动作」（轮询周期 2 秒，端到端延迟另计，无「SSE 断连」状态；轮询失败保留上次值并自动续拉）；[取消] 走既有执行终止接口（3.6.4，二次确认）；批次条随任务状态流转（进行中 running / 已完成 closed / 已终止 aborted）。取消入口与发起一致，仅校验当前用户是否为当前项目成员，不新增 RBAC 权限码、不校验项目角色，按成员归属与业务状态呈现、不按权限码显隐；批次条与取消按钮双端一致渲染。
- **执行详情**：复用任务详情页，`ui_execution` 类型渲染：
  - **轨迹列表**（按用例 → 阶段分组的时间线，排序 `(caseSort, seq)`）：分组头取 `caseTitle` 展示「用例 N · 用例标题」；`kind=action` 行显示 `actionText` 自然语言动作，`action_failed` 红色标原因码中文映射并附可读观察摘要，`verdict` 行显示四值徽标与证据文字，`note` 行灰字；`action_failed` / `verdict` 行与观察摘要均可展开完整观察（元素表折叠），不展示 `observationDigest` 的机器摘要；截图引用经签名 URL 渲染缩略图点开大图；`evaluate` 的 `params` 源码等宽展示逐字可查；密码位置显示占位符原文。`actionText` 为空的存量行按同一规则由 `action` + `params` 降级推导。
  - **通用轨迹**：`ai_decision` 事件展开为「请求摘要 / 模型响应」两段；缺少 `rawRequest` / `rawResponse` 的历史事件改为展示「决策明细」（动作 + 参数），不再落「暂无原始数据」空态。
  - **批次汇总**：pass/fail/block/skipped 四色计数（取自任务 `result_meta`，`untested` 单列）。
  - **判定复核**：批次进入终态后在详情页展示「判定复核」区（独立于提案区），显示抽样进度「已复核 X / 应复核 Y」；每条列出用例标题、AI 判定四值徽标、判定证据摘要与截图缩略图；待复核行提供「一致 / 不一致」单选与说明输入，选择「不一致」时说明必填；提交后行内展示复核结论、复核时间与说明，不支持覆盖已提交结论；无 AI 判定或非 `ui_execution` 任务时整区不渲染。
  - **改判**：跳转计划详情既有执行记录入口（无新代码）。
- **状态分支**：轨迹 loading/空态（未产生轨迹）/加载失败消息；失败 / 终止时展示过程补充记录（`abort_meta`：中断阶段、已处理用例、已写记录清单、token 与成本消耗、原因），已写判定与轨迹保留；本能力不产生提案，不展示提案区；断线导致批次终止时提示「连接中断，批次已终止，可重新发起（默认仅重跑未执行与阻塞用例）」。
- **通知**：V1 不做批次完成 / 停批通知（既有完成通知规则以本批次为唯一例外），状态在页面可见。

### 5.5 计划详情页与列表改造

- 页头统计由「通过/失败/阻塞/待执行/共 N」扩为「通过/失败/阻塞/**跳过**/待执行/共 N」（消费 3.9 progress 新增字段）；节点图标五态（`skipped` 新增徽标样式）。
- 手动标记工具栏仍为四态按钮（不提供跳过）；服务端 3.9 双保险拒绝。
- 列表与详情的 `environment` 列改渲染 `environmentName`（关联不上显示「已删除环境」）；未绑定新环境但存在历史值时，只读展示 `legacyEnvironmentText` 并提示「历史环境待重新绑定」，不自动匹配为环境实体。
- 创建计划表单「执行环境」由自由文本改为**环境下拉**（数据源 `GET /api/project/ft-environments`，无环境时提示先建并给跳转）。

## 6. 实施说明

### 6.1 权限与迁移说明

环境与项目级预置动作的查询 / 维护，以及 AI 执行前置查询、发起、进度、轨迹与终止，均仅校验当前用户是否为当前项目成员，不新增 RBAC 权限码、不校验项目角色；服务端按活动工作空间与项目上下文（C4）确认资源归属，任务详情与轨迹沿用 AI Task 任务归属可见性（AI 底座 3.6.3）。前端功能测试侧栏「测试环境」入口、创建 / 保存 / 删除表单与计划详情 [🤖 AI 执行] 入口按成员归属与业务状态呈现，不按权限码显隐。迁移只涉及 6.2 的表结构、列注释与执行环境语义调整，不涉及权限点登记或菜单权限迁移。

### 6.2 数据库变更清单

判定回写升级使用 `server/src/main/resources/db/migration/V20261129000000__ui_verdict_writeback.sql`，在基础迁移之后、启用新版后端之前执行。判定复核表升级使用 `server/src/main/resources/db/migration/V20261206000000__ui_verdict_review.sql`，在判定回写迁移之后执行。动作描述列升级使用 `server/src/main/resources/db/migration/V20261216000000__ui_action_log_action_text.sql`，在判定复核迁移之后执行。`execution_id` 与 `action_text` 均不回填，旧版后端仍可写入人工记录。添加可空列和创建索引需要表锁，存量大表应安排维护窗口并提前评估锁等待和扫描时长。仅在确认无需保留执行关联时才按迁移注释回滚；只移除索引和关联列，保留执行记录。

1. 新增 `ft_environment`、`ft_preset_actions`、`ui_action_log`、`ui_screenshot_cleanup`、`ui_verdict_review`、`ai_runner_instance`（2.1、2.3，含索引）；
2. `ft_plan_execution_record` 加 `source` 列（2.2）；
3. `ai_task` 加 `abort_meta` 列与同计划运行中批次部分唯一索引 `uk_ai_task_ui_running_plan`（2.2）；
4. `ui_action_log` 加 `action_text varchar(500)` 可空列与列注释（2.1.3，存量行不回填，前端降级推导）；
5. `ft_plan` 保留历史列 `environment varchar(200)` 原样，新增 `environment_id uuid` 与索引 `idx_ft_plan_environment_id`（2.2，存量历史值不改写、不回填）；
6. 更新 `schema.sql` 两处列注释（`result`、`last_result`）与新增表 / 新列 / 新索引；
7. **无数据回填、不自动匹配**：不将历史自由文本解析匹配为环境实体，历史值仅经 `legacyEnvironmentText` 只读展示、待用户重新绑定（2.2、3.9）；
8. **基线 + 版本化脚本双交付**（数据库规范 §5）：全量基线 `server/src/main/resources/db/schema.sql` 与版本化迁移目录 `server/src/main/resources/db/migration/` 同步维护；
   - 基线版本号：本期以 `V20261127000000__ai_ui_testing.sql` 作为迁移目录首个脚本，内容与基线增量一致；
   - 已有环境升级路径：存量库按版本号升序执行 `db/migration` 下全部脚本，执行记录表由框架迁移工具维护；新库直接以 `schema.sql` 初始化并登记基线版本为当前最大版本；
   - **版本比对口径**：新库全量建库结果与「上一版全量基线 + 本版全部增量脚本顺序执行」结果做结构与数据字典比对，两路必须一致；出现分叉以本版全量基线为准修正增量脚本，比对覆盖 `ft_plan`「保留历史列 + 新增列」两路一致；
   - CI 迁移测试：CI 增加「空库跑 `schema.sql` → 与「空库跑全量迁移脚本」结构比对一致」与「存量库升级后跑一遍本模块接口冒烟」两个检查项，任一处结构漂移即失败；
9. 回滚：按迁移脚本逆序执行对应回滚说明（`DROP` 六张新表 + `DROP COLUMN source` + `DROP COLUMN abort_meta` + `DROP COLUMN ui_action_log.action_text` + `DROP INDEX uk_ai_task_ui_running_plan` + `DROP INDEX idx_ft_plan_environment_id` + `DROP COLUMN ft_plan.environment_id`），**历史列 `environment` 不删不改**，应用回退后旧值原样保留、不丢数据；新功能未上线即回滚、无业务数据损失。

### 6.3 错误码与契约

- `ErrorCodeConstants` 登记 1000011031–1000011054（3.11），号段 1000011031–1000011060 已同步 `docs/04-detailed-design/02-project-module.md` 6.3 号段表。
- OpenAPI：新接口（3.1–3.8、3.10、3.10.1、3.12）与改造接口（3.9）均补注解与模型，`pnpm run contract:gen` 重新生成基线；前端类型由基线生成。
- 任务类型 `ui_execution` 与两提示词场景登记 AI 底座详设（单一事实源联动）；场景由处理器在模型调用时传入，执行行 `promptScene` 沿用任务类型；本类型判定不生成提案，失败 / 终止只写 `abort_meta` 过程补充记录，任务详情不展示提案区。

### 6.4 依赖与组件

- 服务端无新增依赖（复用 Spring AI 门面、任务引擎、文件域）。
- 新增独立组件 `runner/`（Playwright），见 `docs/04-detailed-design/09-runner/02-runner-core.md` 6.1；M1 过会项。
- 前端无新依赖（表单化步骤编辑器用 Element Plus 组件拼装）。
- **桌面版**：Electron 壳包裹现有 `web/` 构建产物，一套代码双形态；新增顶层目录 `desktop/`（壳工程、打包配置与 Runner 子进程托管），引入 `electron` / `electron-builder` 依赖——过会项；形态判别与渲染差异见 5.3。**桌面版托管 Runner 子进程**（`desktop-hosted` 模式，以登录态业务 `access token` 注册为本人专属实例、公共实例缺失时兜底分派，见 4.1；生命周期与注册协议见 Runner 分册 5）：渲染进程复用当前登录态业务 `access token`，经窄 IPC 桥交给壳进程，由壳以受控通道（stdin）注入子进程（不落配置、不进命令行、不写日志）；桌面版与 Runner 之间**只经服务端 WebSocket 通道（`ws://` / `wss://`）交互，渲染进程不直连 Runner**，决策面仍在服务端。

### 6.5 开发批次建议

数据与环境管理（2.1、3.1–3.6、5.1–5.2）→ 任务接入与主循环（3.7–3.8、4.1–4.6）→ 轨迹与统计改造（3.9–3.10、5.3–5.5）→ Runner 联调（协议 3 与 Runner 分册）。每批以对应接口的契约测试锁定行为。

## 修改记录

| 版本 | 日期 | 说明 |
| ---- | ---- | ---- |
| V1.0 | 2026-10-14 | 初始版本 |
| V1.0 | 2026-10-14 | 明确客户端形态约束：AI 执行发起入口与弹窗仅桌面版（Electron 壳）渲染、批次查看双端一致（5.1、5.3、5.4）、桌面版组件登记（6.4） |
| V1.0 | 2026-10-14 | 桌面版集成执行端：新增执行端实例表（2.3）与注册 / 分派规则（4.1，desktop-hosted 用户绑定优先、cli 共享），precheck 补执行端可用性（3.7），错误码补 1000011042，桌面版托管口径更新（6.4） |
| V1.0 | 2026-10-14 | 分派顺序反转为共享实例优先、专属实例兜底（4.1、3.7）；发起入口改为双端一致渲染，`POST /api/ai/tasks` 后端强制校验执行端可用性（4.1、5.3）；取消按钮双端一致（5.4） |
| V1.0 | 2026-10-14 | 执行端实例表去掉 `workspace_id`：注册表为部署级、不做工作空间隔离，可分派范围仅由 `owner_id` 决定；明确注册时机为登录即注册（desktop-hosted）/ 启动即注册（cli）（2.3、2.4、4.1） |
| V1.0 | 2026-10-14 | 明确执行端下线触发：主动退出（登出 / 关闭 / 进程退出）与超时未连接（断连或 60s 心跳缺失清扫）两类（2.3） |
| V1.0 | 2026-11-25 | 同步至功能测试现行口径：全篇免 RBAC 权限码、按成员归属与项目角色校验；失败 / 取消按 AI Task 双平面落存（过程补充记录、已写数据不回滚、阶段性产物保留为待采纳态，判定不属提案）；通道协议以 Runner 详设为单一事实源 |
| V1.0 | 2026-11-26 | 冻结源改为计划用例快照（未同步修改不进执行）；进度改为 REST 详情 + 轨迹 `afterSeq` 游标轮询（`status_change` / `ui_progress`），无步骤拆解经 `ui_decompose` 事件留痕；总时长 4h 由策略单独熔断；服务端拒绝重复发起（1000011043）；过程补充记录仅 UI 执行批次；权限仅校验项目成员；`modelId` 入参保留、实际按系统默认解析 |
| V1.0 | 2026-11-26 | 冻结数据明确为写入 `ai_task.input` 的结构化用例节点（正文在模型调用前拼装）；执行循环改为独立步进式策略、不复用通用 Agent tool-loop；执行行 `promptScene` 沿用 `ui_execution`，两场景在模型调用时传入；`ui_action_log` 补 `execution_id` 与索引并确立为动作明细唯一事实源；Runner 凭据前移 WS 握手校验、`register` 退化为身份声明；`ft_plan.environment` 列类型改 UUID、本期不回填 |
| V1.0 | 2026-11-28 | 发起契约重构：`scope`（`all` 不附 `caseIds` / `selected` 非空且属于计划）取代空数组语义，precheck 返回 `snapshotRevision`、提交必填并原子比较（执行结果变化不改内容版本），用例新增 `actionOutcomeUnknown`（默认重发排除、核实后手选），零候选禁提交（1000011048–1000011050）；共享实例隔离试点单独准入（同运维信任域 / 最小权限 / 真实只读账号证明、写操作限隔离副本、`readOnly` 下 evaluate 强制关闭）；创建与抢占同事务、提交后握手有界等待 ready、按租约所有者条件释放；取消停派发有界等待、已派发无结果标未知、终态拒收写回、不自动重试未知；回写按 `snapshot_node_id`+`execution_id` 去重、人工较新改判不覆盖、区分历史与计划最新；批次动作 1–500 缺省 500、调用前预留后结算、拆解/重试/判定全计、图像能力前置（1000011051）；多项预期逐项举证、反证 fail、证据不足 block、预置失败 aborted 不写用例（1.3、3.7–3.11、4.1–4.6、5.3） |
| V1.0 | 2026-11-28 | 环境绑定改为保留物理 `ft_plan.environment varchar` 历史列、新增 `environment_id uuid`（无物理外键）与索引 `idx_ft_plan_environment_id`，接口保留 `environmentId` 新值并新增 `legacyEnvironmentText` 只读展示、不自动匹配；明确新库全量基线 VS「上一版全量基线 + 增量」比对口径，回滚只删新列新索引、旧值不丢（2.2、3.9、5.5、6.2） |
| V1.0 | 2026-11-28 | 补齐实现级契约：`snapshotRevision` 定义规范化字段、SHA-256 计算与提交事务内锁定重算；`actionOutcomeUnknown` 由 `abort_meta.unknownCaseIds` 派生且手选即核实；执行记录统一为追加式并由最新有效记录派生 `last_result`、人工较新时阻止 AI 追加；precheck 增加硬 / 可纠正阻断分级；共享执行端准入落 `ai_runner_admission` 单一事实源；预检 `imageInput` 映射模型配置 `vision` 能力；新增本机执行端查询接口；模型调用前预留复用 `ExecutionControl.reserve/commit/release`；截图明确保留期、孤儿回收与失败重试；错误码 1000011038 覆盖四类上限（1.3、2.1.4、2.2、2.4、3.7–3.12、4.1–4.6、5.3、6.2–6.3） |
| V1.0 | 2026-11-28 | 首次发布 AI UI 执行与环境管理 V1.0 详细设计基线。 |
| V1.0 | 2026-11-28 | 明确握手与首帧模式校验的时机，以及未确定环境和账号时的共享容量提示边界（3.7、4.1）。 |
| V1.0 | 2026-11-29 | 预检明确区分批次执行暂不可用与 Runner 不在线（3.7）。 |
| V1.0 | 2026-11-29 | 补齐 AI 判定回写的执行关联、去重索引与迁移顺序（2.2、6.2）。 |
| V1.0 | 2026-11-29 | 对齐会话启动签发和证据上传归属（2.4、4.1）。 |
| V1.0 | 2026-12-14 | 租约与心跳有效性改为数据库时钟判定（SQL 条件更新），修正北京时间下读回值偏离本地墙钟导致批次启动被误判过期（4.1）。 |
| V1.0 | 2026-12-15 | 默认决策提示词逐原语列出参数 schema，账号模式明确注入密码、用户名用固定文本（4.2、4.4）。 |
| V1.0 | 2026-11-29 | 明确预置动作逐步留痕与 `select` 的选项值校验（4.2、4.4、5.2）。 |
| V1.0 | 2026-11-29 | 明确批次预置轨迹归属及组级凭据授权（4.1、4.2）。 |
| V1.0 | 2026-11-30 | 补齐截图对象 key 的签名访问端点与归属校验，新增错误码 1000011052（3.10、3.11）。 |
| V1.0 | 2026-11-30 | 补齐桌面版注册凭据签发端点与受控注入口径：短时 `ownerToken` 由登录态换取、经壳进程注入子进程，重连重签、登出撤销（3.13、4.1、6.3–6.4）。 |
| V1.0 | 2026-11-30 | 取消 UI 执行的图像能力前置：3.7 不产生 `image_capability_required`、`imageInput` 降为兼容字段，3.8 只校验模型可用性、1000011051 停用；4.2 判定改为纯文本且截图留证不入模，4.5 / 4.6 同步，5.3 移除改选视觉模型引导。 |
| V1.0 | 2026-12-01 | 收敛执行端准入模型：删除 `ai_runner_admission` 准入表与按环境 / 账号 / 信任域的准入校验，公共 / 私有仅由 `mode` + `owner_id` 表达（2.1.4、2.3、3.8、4.1）；公共实例免鉴权、不强制只读，无 origin 白名单与导航拦截（3.8、4.1）；删除 `ownerToken` 签发端点，桌面壳复用登录态业务 `access token` 经 stdin 注入（4.1、6.4）；`readOnly` 仅保留关闭 `evaluate` 语义（2.1、4.1）；数据表由五张改四张（2.3、6.2）。 |
| V1.0 | 2026-12-04 | 截图清理落表：新增 `ui_screenshot_cleanup` 记录批次终态登记、保留期与退避重试状态，补 DDL、索引、迁移脚本与归属口径（2.1.5、2.4、6.2）。 |
| V1.0 | 2026-12-05 | 补齐测试环境连接测试接口与页面行为：已保存环境只读探测全部入口 URL，返回逐项状态与耗时，不落库、不阻断保存（3.5.1、5.1）。 |
| V1.0 | 2026-12-05 | 截图上传改用既有文件上传 `POST /api/files` 与登录态 JWT，`screenshot_ref` 改为文件资源 UUID，删除 `uploadGrant` 与等待项强绑定（2.1、2.3、2.4、3.10、4.1–4.3、4.7、6.4）；Runner 通道表述改为 WebSocket（`ws://` / `wss://`）。 |
| V1.0 | 2026-12-06 | 判定复核落地：新增 `ui_verdict_review` 表与 3.10.1 查询 / 提交接口，批次终态按 ≥10%（至少 1 条）等距抽样，复核结论不覆盖 AI 判定并计入 6.2 评测；补错误码 1000011053、执行详情复核区与迁移清单（2.1.6、3.10.1、3.11、4.3、5.4、6.2–6.3）。 |
| V1.0 | 2026-12-08 | 截图上传改 presigned 直传（申请上传意向 → 直传 → 确认），`screenshot_ref` 仍为文件资源 UUID；换签复用文件域预览通道，孤儿截图按用途标签与引用关系回收（2.1.5、2.4、3.10、4.2） |
| V1.0 | 2026-12-12 | 功能测试环境管理页改为同一路由四种全页形态（总览 / 详情 / 新建复制向导 / 项目默认流程），总览卡片化；预置动作编辑器改为三态卡片 + 引导式自然语言步骤与执行预览，定位方式二选一并兼容历史 `hint` 字符串；明确项目默认与环境保存分离及后端解析兼容，无接口 / 表结构变更（5.1、5.2） |
| V1.0 | 2026-12-14 | 测试环境入口与账号收敛为单条（`entry_url` / `account`），取消入口名称与账号别名；预置动作改为自动使用当前环境唯一入口/账号，移除引用校验与历史 1000011041 / 1000011046 / 1000011047 的产生路径（2.1.1、3.1–3.6、4.4）。 |
| V1.0 | 2026-12-14 | 移除测试环境连通性测试：删除 `test-connection` 接口、连接探测组件与页面 [测试连接] 入口（3.5.1、5.1）。 |
| V1.0 | 2026-12-14 | 计划快照互斥由 PostgreSQL 事务级咨询锁改为 Redis 分布式锁（Key `robotest:plan-snapshot:lock:{planId}`、租期 60s、等待 10s、同事务可重入、按持有者释放、Redis 不可用失败关闭），补错误码 1000011054（3.7、3.11、6.3）。 |
| V1.0 | 2026-12-15 | 决策提示词补动作纪律：以最新观察为唯一事实来源，`not_found` / `timeout` 须先等待或换定位、同动作 3 败换策略，目标结果已出现时不得重复提交同一动作（4.5）。 |
| V1.0 | 2026-12-15 | 步进提示改为按「动作 + 参数」签名统计原样重复失败（≥2 次注入换路提示），轨迹历史携带动作参数；决策提示词声明 `ref` 只在生成它的那次观察内有效（4.2、4.5）。 |
| V1.0 | 2026-12-15 | 判定证据前置确定性界面状态摘要，弹窗状态只取 `semantic.dialogs`，避免把页面「新建…」入口误读为未关闭弹窗而判假反证（4.2、4.5）。 |
| V1.0 | 2026-12-15 | 判定证据补可照抄的证据 JSON 模板，结构不合格（预期原文改写 / 证据引用不符）先回灌重填至多 2 次再判阻塞，并在未取证时记录模型结论与条目（4.2）。 |
| V1.0 | 2026-12-15 | 最新观察改为按语义压缩的行文本渲染（可交互元素优先、8000 字符预算、显式标注未列出元素数），修复整段 JSON 按首段截断导致模型看不到弹窗输入框与按钮的问题（4.2）。 |
| V1.0 | 2026-12-15 | 观察元素表只保留候选目标与文本锚点（可操作 role 或带 text / placeholder / name），无文本结构节点折叠计数、弹窗内元素一律保留（实测 118 → 74 行、9031 → 2745 字符）（4.2）。 |
| V1.0 | 2026-12-15 | 步进补「步骤纪律」提示并在当前步骤文案标注 `stepDone` 才进入下一步，修复模型把继续动作当推进步骤、在同一步反复新建导致步骤号停在 1/2（4.2）。 |
| V1.0 | 2026-12-15 | 动作回执 `stale=true` 时先重观察再决策，并把重观察结果写入该动作的 `ui_action_log.observation`（4.2）。 |
| V1.0 | 2026-12-15 | 轨迹可读化：`ui_action_log` 新增 `action_text`（自然语言动作）列并把 `observation_digest` 收敛为人类可读观察摘要；`action-logs` 响应补 `caseTitle` / `actionText`，进度事件补 `caseTitle`；UI 决策与判定模型调用按 AI 底座口径写 `ai_decision.detail.rawRequest` / `rawResponse`；轨迹行展示自然语言动作与可读观察摘要，完整观察折叠查看（2.1.3、3.8、3.10、4.2、4.5、5.4、6.2）。 |
| V1.0 | 2026-12-16 | 批次创建同事务复核计划状态，待开始计划转入进行中并记录 `PLAN_STARTED`，失败整笔回滚；计划状态在 AI 执行发起后即时反映（3.8）。 |
