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
- **通道协议（服务端 ↔ 执行端帧与原因码）的单一事实源在 `docs/04-detailed-design/09-runner/02-runner-core.md`**，本文只定义服务侧对接、执行端按需编排与消费逻辑，不重复定义帧结构。执行端编排统一抽象为 `RunnerOrchestrator`，本地开发 / Compose 使用 Docker 引擎实现，生产使用 Kubernetes（Job/Pod）实现，按管理端「执行端编排」配置（存平台数据库）切换。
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
| 编排任务 `ai_runner_job` | 一次批次对应的一次性执行器编排资源记录，记录编排器类型、资源引用、状态、会话租约与销毁时间 |
| 编排器 `RunnerOrchestrator` | 服务端创建与销毁一次性执行器的统一抽象，提供 Docker 与 Kubernetes 两种实现 |
| 执行端编排配置 `ai_runner_config` | 管理端「执行端编排」维护并通过平台数据库持久化的单例配置，含编排器、并发与时序、镜像与资源、Docker / Kubernetes 连接、加密凭据与签名私钥；服务端运行时读取，不读取配置文件或环境变量 |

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
| exec_params | jsonb | NOT NULL, DEFAULT '{}' | `{viewport:{width,height},actionTimeoutMs,allowEvaluate:false,readOnly:false}`；`readOnly` 仅用于关闭 `evaluate`，不表达只读证明；执行 JS 的存储 / 登录态内容护栏恒生效，与 `readOnly` 无关（4.2） |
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
COMMENT ON COLUMN ft_environment.exec_params IS '执行参数；allowEvaluate 默认 false（环境级显式开启），readOnly 默认 false（仅关闭 evaluate；evaluate 内容护栏与开关无关）';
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

**索引**（3 个，C9）：`idx_ui_action_log_project_task (project_id, task_id, case_sort, seq)`（隔离过滤 + 批次内用例与动作排序）、`idx_ui_action_log_execution (execution_id, case_sort, seq)`（按执行查询 / 对账）、`idx_ui_action_log_case (snapshot_node_id, seq)`（按用例过滤）。`plan_id` 为归属字段、非高频过滤条件，不单独建索引。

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

#### 2.1.4 执行端编排模型

执行端不再常驻注册或维护实例池：每次提交 `ui_execution` 批次时，服务端在任务事务内写入一条编排任务（`ai_runner_job`，2.3），事务提交后由 `RunnerOrchestrator` 按配置拉起一次性 Runner（Docker 容器或 Kubernetes Job/Pod），Runner 连接 `/ws/runner` 完成单次会话，终态即销毁资源。执行端不按环境、账号或信任域区分实例，也不存在公共 / 私有、桌面托管或 CLI 实例类型。

- 编排实现按管理端「执行端编排」保存的数据库配置 `ai_runner_config.orchestrator`（`docker` / `kubernetes`）切换，业务层只依赖统一接口；服务端运行时从数据库读取最新配置（短 TTL 缓存 ≤30s + 写后失效），不读取 `application.yaml` 或环境变量中的 Runner 编排配置；Docker 与 Kubernetes 的具体参数在 4.1 定义。
- 编排配置全部字段（含 Docker TLS 凭据、私有仓库凭据、Kubernetes kubeconfig、任务令牌与上传凭据签名私钥）加密存入 `ai_runner_config`：敏感字段只写不回显、不落日志，签名私钥首次保存由服务端自动生成 Ed25519 密钥并加密入库；配置不完整、凭据不可用或编排器不可达时按编排服务不可用 fail-closed（1000011042）。
- 一次性任务令牌在编排时按数据库配置签发并经环境变量 / 受控文件注入 Runner；截图上传使用会话内下发的批次级短时上传凭据，不依赖用户登录态业务 token。
- 批次可用的环境账号由提交人在批次载荷内下发，不构成任何环境 / 账号访问授权；写操作与脚本执行的风险由目标账号自身权限与环境级 `allowEvaluate` / `readOnly` 开关承担（4.1）。这是全信任执行环境假设：执行器运行在受服务端管控的隔离容器 / Pod、目标系统为测试副本属于部署前提，不是服务端准入约束。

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

#### 2.1.6 执行端编排配置表（ai_runner_config，单例）

管理端 AI 配置中心「执行端编排」分组维护的唯一配置来源；单例行（首次保存创建，缺失按未配置处理）。服务端运行时从本表读取最新配置，不读取配置文件或环境变量中的 Runner 编排项。**敏感值加密落库（复用平台既有 AES-256-GCM 敏感值加密能力，主密钥沿用平台既有密钥派生机制、不属于本配置项）**，接口与日志只回「是否已配置 / 已生成」标记；签名私钥首次保存自动生成、不可手工录入或导出。

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| id | uuid | PK | 框架默认策略 |
| orchestrator | varchar(20) | NOT NULL, DEFAULT 'docker' | 当前编排器：`docker` / `kubernetes` |
| max_concurrent | int | NOT NULL, DEFAULT 4 | 最大并发编排批次数（非终态 `ai_runner_job` 上限，1–50） |
| ready_timeout_seconds | int | NOT NULL, DEFAULT 60 | 资源创建至 `session.ready` 有界等待（10–300） |
| session_start_timeout_seconds | int | NOT NULL, DEFAULT 10 | `session.start` → `session.ready` 超时（5–60） |
| heartbeat_interval_seconds | int | NOT NULL, DEFAULT 15 | Runner 期望心跳间隔（5–60） |
| heartbeat_timeout_seconds | int | NOT NULL, DEFAULT 60 | 心跳失活阈值（秒，≥ 2×心跳间隔且 ≤ 600） |
| lease_seconds | int | NOT NULL, DEFAULT 120 | 会话租约时长（≥ 心跳失活阈值且 ≤ 1800） |
| sweep_interval_seconds | int | NOT NULL, DEFAULT 15 | 租约 / 心跳 / 孤儿资源清扫周期（5–300） |
| orphan_grace_seconds | int | NOT NULL, DEFAULT 600 | 终态未销毁资源与带标签孤儿资源宽限（60–86400） |
| max_frame_bytes | int | NOT NULL, DEFAULT 524288 | 通道单帧上限（256KB–8MB，须明显大于观察快照 128KB） |
| task_token_ttl_seconds | int | NOT NULL, DEFAULT 300 | 一次性任务令牌有效期（30–300，符合 Runner 令牌 `0 < exp - iat ≤ 300`） |
| upload_credential_ttl_seconds | int | NOT NULL, DEFAULT 600 | 截图上传凭据有效期（60–600） |
| token_issuer | varchar(200) | NOT NULL, DEFAULT 'robotest' | 任务令牌与上传凭据的 `iss` 声明 |
| allowed_origins | varchar(500) | NULL | WSS 握手 Origin 精确白名单（逗号分隔，不支持通配）；空表示不校验（Runner 非浏览器客户端） |
| runner_ws_url | varchar(500) | NOT NULL | Runner 回连通道地址，如 `ws://server:58080/ws/runner` |
| runner_api_base_url | varchar(500) | NOT NULL | Runner 访问文件域 API 的基础地址（与通道地址分开配置） |
| runner_image | varchar(500) | NOT NULL | 执行器镜像引用（如 `robotest/runner:1.0.0`） |
| cpu_limit | numeric(6,2) | NOT NULL, DEFAULT 1.00 | 容器 / Pod CPU 上限（0.1–64） |
| memory_limit_mb | int | NOT NULL, DEFAULT 1024 | 容器 / Pod 内存上限 MB（128–65536） |
| pids_limit | int | NOT NULL, DEFAULT 256 | PID 上限（64–4096，Docker 生效） |
| docker_host | varchar(500) | NULL | Docker 引擎地址（如 `unix:///var/run/docker.sock` 或 `tcp://host:2376`） |
| docker_tls_enabled | boolean | NOT NULL, DEFAULT FALSE | Docker 是否启用 TLS |
| docker_tls_ca_encrypted | text | NULL | Docker TLS CA 证书密文 |
| docker_tls_cert_encrypted | text | NULL | Docker TLS 客户端证书密文 |
| docker_tls_key_encrypted | text | NULL | Docker TLS 客户端私钥密文 |
| docker_registry_url | varchar(255) | NULL | 私有镜像仓库地址（可选） |
| docker_registry_username | varchar(200) | NULL | 私有镜像仓库认证用户名（可选） |
| docker_registry_password_encrypted | text | NULL | 私有镜像仓库认证密码密文（可选） |
| k8s_namespace | varchar(100) | NULL | Kubernetes Job 所在命名空间 |
| k8s_use_in_cluster_sa | boolean | NOT NULL, DEFAULT TRUE | 集群内 ServiceAccount 优先接入；不可用时回落 kubeconfig |
| k8s_kubeconfig_encrypted | text | NULL | kubeconfig 密文（兜底接入） |
| k8s_job_ttl_seconds | int | NOT NULL, DEFAULT 3600 | Job 完成清理保留时间 `ttlSecondsAfterFinished`（60–86400） |
| task_token_private_key_encrypted | text | NULL | 任务令牌 Ed25519 私钥密文；首次保存自动生成，只写不导出 |
| upload_credential_private_key_encrypted | text | NULL | 上传凭据 Ed25519 私钥密文；首次保存自动生成，与任务令牌密钥独立 |
| updated_by | uuid | NULL | 最后修改人 |
| created_at / updated_at / is_deleted | — | 公共字段 | C5 |

**索引**（1 个，C9）：`uk_ai_runner_config_singleton` UNIQUE ((true)) WHERE is_deleted = FALSE —— 保证单例行（沿用 `ai_config` 口径）。

```sql
CREATE TABLE ai_runner_config (
    id                                    uuid PRIMARY KEY,
    orchestrator                          varchar(20) NOT NULL DEFAULT 'docker',
    max_concurrent                        int NOT NULL DEFAULT 4,
    ready_timeout_seconds                 int NOT NULL DEFAULT 60,
    session_start_timeout_seconds         int NOT NULL DEFAULT 10,
    heartbeat_interval_seconds            int NOT NULL DEFAULT 15,
    heartbeat_timeout_seconds             int NOT NULL DEFAULT 60,
    lease_seconds                         int NOT NULL DEFAULT 120,
    sweep_interval_seconds                int NOT NULL DEFAULT 15,
    orphan_grace_seconds                  int NOT NULL DEFAULT 600,
    max_frame_bytes                       int NOT NULL DEFAULT 524288,
    task_token_ttl_seconds                int NOT NULL DEFAULT 300,
    upload_credential_ttl_seconds         int NOT NULL DEFAULT 600,
    token_issuer                          varchar(200) NOT NULL DEFAULT 'robotest',
    allowed_origins                       varchar(500) NULL,
    runner_ws_url                         varchar(500) NOT NULL,
    runner_api_base_url                   varchar(500) NOT NULL,
    runner_image                          varchar(500) NOT NULL,
    cpu_limit                             numeric(6,2) NOT NULL DEFAULT 1.00,
    memory_limit_mb                       int NOT NULL DEFAULT 1024,
    pids_limit                            int NOT NULL DEFAULT 256,
    docker_host                           varchar(500) NULL,
    docker_tls_enabled                    boolean NOT NULL DEFAULT FALSE,
    docker_tls_ca_encrypted               text NULL,
    docker_tls_cert_encrypted             text NULL,
    docker_tls_key_encrypted              text NULL,
    docker_registry_url                   varchar(255) NULL,
    docker_registry_username              varchar(200) NULL,
    docker_registry_password_encrypted    text NULL,
    k8s_namespace                         varchar(100) NULL,
    k8s_use_in_cluster_sa                 boolean NOT NULL DEFAULT TRUE,
    k8s_kubeconfig_encrypted              text NULL,
    k8s_job_ttl_seconds                   int NOT NULL DEFAULT 3600,
    task_token_private_key_encrypted      text NULL,
    upload_credential_private_key_encrypted text NULL,
    updated_by                            uuid NULL,
    created_at                            timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at                            timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted                            boolean NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX uk_ai_runner_config_singleton ON ai_runner_config ((true)) WHERE is_deleted = FALSE;
COMMENT ON TABLE ai_runner_config IS 'AI 执行端编排配置（单例，管理端「执行端编排」维护；敏感值与签名私钥加密存储）';
COMMENT ON COLUMN ai_runner_config.orchestrator IS 'docker（本地开发 / Compose）或 kubernetes（生产 Job/Pod）';
COMMENT ON COLUMN ai_runner_config.max_frame_bytes IS '通道单帧 UTF-8 文本上限；须明显大于观察快照上限 128KB';
COMMENT ON COLUMN ai_runner_config.allowed_origins IS 'WSS 握手 Origin 精确白名单，逗号分隔；空表示不校验';
COMMENT ON COLUMN ai_runner_config.docker_tls_ca_encrypted IS 'Docker TLS CA 证书密文，只写不回显';
COMMENT ON COLUMN ai_runner_config.k8s_kubeconfig_encrypted IS 'kubeconfig 密文，只写不回显';
COMMENT ON COLUMN ai_runner_config.task_token_private_key_encrypted IS '任务令牌 Ed25519 私钥密文；首次保存生成，不可导出';
COMMENT ON COLUMN ai_runner_config.upload_credential_private_key_encrypted IS '上传凭据 Ed25519 私钥密文；与任务令牌密钥独立';
```

> 配置表不归属项目 / 工作空间，不参与数据隔离过滤；写操作（保存、连接测试）全部记审计，审计只记录变更项与「已配置 / 已替换 / 已清除」摘要，不含任何密文或明文。

### 2.2 既有表改造

| 表 | 变更 | DDL |
| ---- | ---- | ---- |
| ft_plan_execution_record | 新增来源维度 | `ALTER TABLE ft_plan_execution_record ADD COLUMN source varchar(10) NOT NULL DEFAULT 'manual';`（既有行自动为 `manual`，**无需回填脚本**——已确认无存量 AI 数据） |
| ft_plan_execution_record | 执行关联与回写去重 | `execution_id uuid NULL`（逻辑关联 `ai_task_execution.id`，无物理外键）；对 `is_deleted = FALSE AND execution_id IS NOT NULL` 建立 `(snapshot_node_id, execution_id)` 部分唯一索引 `uk_ft_plan_execution_record_node_execution`。历史与人工记录保持 `NULL`。 |
| ft_plan_execution_record | 结果枚举扩展 | `result` 既有 `VARCHAR(20)`，直接接受 `skipped`，**无 DDL**；仅更新列注释为「pass/fail/block/untested/skipped」 |
| ft_plan_node_snapshot | 最后结果扩展 | `last_result` 同为 `VARCHAR(20)`，接受 `skipped`，无 DDL；列注释同步 |
| ft_plan | 执行环境绑定 | `environment_id uuid` 存 `ft_environment.id`（无物理外键）；`CREATE INDEX idx_ft_plan_environment_id ON ft_plan (environment_id);`（C9）。绑定后展示关联环境名，关联不上（环境已删）展示「已删除环境」；未绑定展示未绑定。 |
| ai_task | 过程补充记录落点 | `ALTER TABLE ai_task ADD COLUMN abort_meta jsonb NULL;`——失败 / 取消时写中断阶段、已处理条目、已写记录清单、token 与成本、中断原因，以及 `unknownCaseIds: [{snapshotNodeId, caseSort, phase, budgetSeq}]`（已派发但无结果的用例）；`unknownCaseIds` 仅作过程留痕，不参与发起用例过滤或默认勾选；任务详情接口透出，避免复用 `result_meta` 污染批次汇总 |
| ai_task | 同计划并发批次 | 不设「同计划唯一运行中批次」索引，同一计划允许同时存在多个运行中批次；每次发起创建独立任务行、执行行与编排任务，批次之间独立执行与取消 |

> `ft_plan` 改造为**只增列不重写**：保留历史列 `environment varchar(200)`，仅新增 `environment_id` 与索引，存量数据零改写、回滚只删新列与新索引即可完整保留旧值。同计划允许并发批次，不建立运行中批次唯一索引，也不影响其他任务类型。

### 2.3 执行端编排任务表（ai_runner_job）

| 字段 | 类型 | 约束 | 说明 |
| ---- | ---- | ---- | ---- |
| id | uuid | PK | 框架默认策略；作为任务令牌与上传凭据绑定的 `jobId` |
| task_id | uuid | NOT NULL | `ai_task.id` |
| execution_id | uuid | NOT NULL, UNIQUE | `ai_task_execution.id`；一次执行对应一个编排任务 |
| orchestrator | varchar(20) | NOT NULL | `docker` / `kubernetes` |
| resource_ref | varchar(255) | NULL | 编排资源引用，如 `docker:<containerId>` / `kubernetes:<namespace>/<jobName>`；创建成功后写入 |
| status | varchar(16) | NOT NULL, DEFAULT 'pending' | `pending` / `provisioning` / `running` / `finished` / `failed` / `cancelled` |
| lease_expires_at | timestamp | NULL | 会话租约到期时间；Runner 心跳续租，到期未续租按失败回收 |
| last_heartbeat_at | timestamp | NULL | 最后会话心跳时间 |
| destroyed_at | timestamp | NULL | 资源确认销毁时间；为空且任务已终态的记录由孤儿清扫重试销毁 |
| error_msg | varchar(500) | NULL | 编排、握手、运行或销毁失败摘要（已脱敏，不含令牌与凭据） |
| created_at / updated_at / is_deleted | — | 公共字段 | C5 |

**索引**（4 个，C9）：`uk_ai_runner_job_execution` UNIQUE (execution_id)（一次执行仅一个编排任务）；`idx_ai_runner_job_task (task_id)`（按任务查询批次资源）；`idx_ai_runner_job_lease (status, lease_expires_at)`（会话租约过期清扫）；`idx_ai_runner_job_cleanup (status, updated_at) WHERE destroyed_at IS NULL`（终态未销毁资源与挂起编排任务的孤儿清扫）。

```sql
CREATE TABLE ai_runner_job (
    id                uuid PRIMARY KEY,
    task_id           uuid NOT NULL,
    execution_id      uuid NOT NULL,
    orchestrator      varchar(20) NOT NULL,
    resource_ref      varchar(255) NULL,
    status            varchar(16) NOT NULL DEFAULT 'pending',
    lease_expires_at  timestamp NULL,
    last_heartbeat_at timestamp NULL,
    destroyed_at      timestamp NULL,
    error_msg         varchar(500) NULL,
    created_at        timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at        timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted        boolean NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX uk_ai_runner_job_execution ON ai_runner_job (execution_id);
CREATE INDEX idx_ai_runner_job_task ON ai_runner_job (task_id);
CREATE INDEX idx_ai_runner_job_lease ON ai_runner_job (status, lease_expires_at);
CREATE INDEX idx_ai_runner_job_cleanup ON ai_runner_job (status, updated_at) WHERE destroyed_at IS NULL;
COMMENT ON TABLE ai_runner_job IS 'AI 执行端一次性编排任务记录（按需创建容器 / Kubernetes Job，终态销毁）';
COMMENT ON COLUMN ai_runner_job.orchestrator IS 'docker（本地开发 / Compose）或 kubernetes（生产 Job/Pod）';
COMMENT ON COLUMN ai_runner_job.status IS 'pending 待编排 / provisioning 已请求创建 / running 会话就绪 / finished 正常结束 / failed 失败 / cancelled 用户取消';
COMMENT ON COLUMN ai_runner_job.resource_ref IS '编排器资源引用，例如 docker:<containerId> 或 kubernetes:<namespace>/<jobName>';
COMMENT ON COLUMN ai_runner_job.destroyed_at IS '资源确认销毁时间；为空表示尚未确认销毁，终态后由销毁重试 / 孤儿清扫兜底';
```

同步更新 `server/src/main/resources/db/schema.sql` 全量基线（新增表：`ft_environment`、`ft_preset_actions`、`ui_action_log`、`ui_screenshot_cleanup`、`ai_runner_config`、`ai_runner_job`；`ui_verdict_review` 为历史遗留表保持只读），并交付版本化迁移脚本（数据库规范 §5）：`server/src/main/resources/db/migration/V20261222000000__ai_runner_job.sql`（创建 `ai_runner_config` 与 `ai_runner_job` 及索引、清理旧 `ai_runner_instance` 表），存量库按序执行、附回滚说明（6.2）。

**归属口径**：`ai_runner_job` 为**执行级内部编排记录，不归属工作空间**（无 `workspace_id`、不附数据隔离过滤，也不提供直接查询接口）——仅由任务处理器按 `task_id` / `execution_id` 读写，业务访问仍经任务与项目归属校验。

编排任务生命周期：提交事务内写入 `pending` → 事务提交后异步调用编排器创建资源并置 `provisioning`（写入 `resource_ref`），同时为 Runner 准备一次性任务令牌 → Runner 握手成功并回 `session.ready` 后置 `running`（建立会话租约，默认 120s，心跳续租）→ 批次正常结束置 `finished`，用户取消置 `cancelled`，编排失败 / 握手超时 / 心跳失活 / 连接中断 / 进程异常置 `failed`；任一终态均调用编排器销毁资源并写 `destroyed_at`，销毁失败记 `error_msg` 由定时清扫重试。终态后迟到回执不推进任务状态。

### 2.4 数据隔离与生命周期

- 新增表中 `ft_environment`、`ft_preset_actions`、`ui_action_log`、`ui_screenshot_cleanup` 经 `project_id` 归属项目 → 工作空间，查询层自动附加上下文过滤（沿用数据与接口设计分册 1.3）；`ai_runner_job` 为执行级内部编排记录、`ai_runner_config` 为管理端全局单例配置，两者均不做工作空间过滤（归属口径见 2.1.6、2.3）；批次可用的环境账号由提交人在批次载荷内下发，环境本身的项目归属仍由批次任务上下文保证。
- `ui_action_log` 为追加式，批次结束后只读；计划删除时级联删除轨迹（事务显式处理，无物理外键）。
- 截图对象生命周期：Runner 通过文件域直传通道提交截图——使用会话内下发的短时上传凭据调用 `POST /api/files/upload-intents`（`purpose=runner-screenshot`）→ presigned PUT → `POST /api/files/{id}/complete`，`ui_action_log.screenshot_ref` 保存返回的文件资源 UUID；服务端按文件域规则校验文件存在与任务归属，文件 `uploader_id` 记任务提交人，记录成功后按引用登记清理任务，不建立上传与具体等待项的强绑定。Runner 在 `session.closed` 时清理本地临时文件；服务端在批次进入 `closed` / `aborted` 时写入清理任务，`verdict` 行引用的截图保留 30 天、其他动作截图保留 7 天，清理任务每日扫描并按保留期删除对象；失败删除重试 3 次（指数退避）后告警人工介入；`purpose=runner-screenshot` 且无任何轨迹与清理任务引用、创建超过 24 小时的文件资源由 AI UI 模块按孤儿清理。计划删除时轨迹逻辑删除后仍按上述保留期回收，不立即删除证据对象。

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
  "totalAssociated": 12,
  "cases": [{ "id": "…", "title": "销售订单新建-正常流程", "priority": "P1", "documentId": "…", "lastResult": "block" }],
  "params": {
    "stepActionLimit": 50,
    "stepActionLimitMax": 200
  },
  "runner": { "available": true, "busy": false, "orchestrator": "docker", "running": 1, "maxConcurrent": 4 }
}
```

- **校验顺序**：项目成员校验先于资源读取；随后检查总开关、计划状态（`new` / `in_progress` / `completed` 允许发起；已关闭 / 已阻塞返回 `plan_not_allowed`）、执行端编排可用性与并发容量、至少一个有效环境、存在可用模型（不要求图像输入能力）、计划是否有用例。预检只提示，提交以 3.8 为准。编排器未配置或不可达为 `no_runner`，编排器可用但并发已满为 `runner_busy`；模型不可用时沿用总册入口禁用提示，UI 执行不再产生 `image_capability_required`，模型选择不按 `imageInput` 限制。`cases` 返回计划全部关联用例，不按 `lastResult` 或其他执行状态过滤、排序或预勾选；同计划已有进行中批次不构成阻断。
- **预算参数**：`params` 只返回步级动作上限（`stepActionLimit` / `stepActionLimitMax`）；批次不设动作总数、token、成本与时长上限，预检不再下发批次上限与计算公式。
- **执行端编排容量提示**：`runner` 快照表示服务端编排器的可用性与并发容量——`orchestrator` 为当前生效实现（`docker` / `kubernetes`），`running` 为非终态 `ai_runner_job` 数量，`maxConcurrent` 为配置的并发上限；`available=true` 表示编排器可用且 `running < maxConcurrent`，`busy=true` 表示编排器可用但并发已满，两者皆 false 表示编排器未配置或不可达。预检不做环境 / 账号过滤；提交事务内按 4.1 再次校验并写入编排任务。
- **阻断分级**：`blockType=hard` 表示弹窗内不可纠正（`plan_not_allowed`、`no_plan_cases`）；`blockType=correctable` 表示弹窗保留、按 `correctableActions` 修正后重检（`no_runner`、`runner_busy`、`environment_required`）。前端不渲染独立阻断提示条，`hard` 只禁用表单与 [开始执行] 并给跳转 / 关闭动作，`correctable` 只在执行环境行或执行端提示行就地显示原因。`no_plan_cases` 指计划无关联用例。UI 执行不再产生 `image_capability_required` 阻断，模型选择不按 `imageInput` 限制或引导改选。`plan_not_allowed` 仅由计划已关闭 / 已阻塞产生，已完成计划允许再次发起（发起即回退为 `in_progress`，见 3.8）。
- **快照版本计算**：服务端按 `plan_id` 读取 `is_deleted=false` 的用例结构节点（`is_associated=true` 且 `type ∈ {case, precondition, step, expected}`）与模块锚点节点（`ft_plan_module_snapshot` 中 `type ∈ {document, directory}` 且被上述用例引用或其祖先），对 `{id, type, title, parentId, sortOrder, documentSnapshotId, priority, isAssociated}` 与 `{id, planId, originalModuleId, parentId, name, type, sortOrder}` 分别按 `sortOrder, id` 排序后做规范化 JSON（固定键序、无空白差异），取 SHA-256 十六进制串作为 `snapshotRevision`。结果字段 `last_result / last_executor_id / last_executed_at` 不参与计算；环境选择变化不改变该版本。提交与所有改写快照结构的入口（同步、调整用例、重规划、追加执行记录、计划状态迁移、排序采纳）共用按计划维度的 Redis 分布式锁（Key `robotest:plan-snapshot:lock:{planId}`，值取 `UUID` 持有者标识，租期 60s，获取等待上限 10s、每 50ms 重试；同事务内可重入，事务提交或回滚后按持有者校验释放，进程崩溃由租期兜底），锁内重算并比较，不一致即 1000011048，抢锁超时即 1000011054；`ai_task.input` 保存本次版本与冻结结构，供回放核对。Redis 不可用时该路径失败关闭（拒绝写入），不降级为无锁并发生成快照版本。
- **说明**：`snapshotRevision` 仅校验计划中的用例结构与模块锚点，不因结果变化或改选环境而失效；实际选择的环境在提交时单独校验并冻结。无有效绑定时默认选项目默认环境；历史环境文本只读，不参与匹配。`cases` 返回计划全部关联用例，不按用例执行结果（含 `untested` / `pass` / `fail` / `block` / `skipped`）或动作结果未知状态过滤、预勾选或限制可选性；用例选择默认 `scope=all`，`scope=selected` 时由用户自由勾选任意子集。`models[].imageInput` 由 AI 底座模型配置 `capabilities` 是否含 `vision` 映射（AI 底座 2.3、4.2），保留为兼容字段；UI 执行不据此限制选项、不产生阻断，也不影响模型调用（判定为纯文本）。

### 3.8 发起批次（提交任务）

- **路径**：`POST /api/ai/tasks`（复用 AI Task 统一任务资源；仅校验当前用户是否为当前项目成员，不新增 RBAC 权限码；计划须属于当前项目）
- **请求体**：

```json
{
  "type": "ui_execution",
  "input": {
    "planId": "…",
    "scope": "all",
    "snapshotRevision": "s-20261128-…",
    "environmentId": "…",
    "modelId": "…",
    "stepActionLimit": 50
  },
  "waitSeconds": 0
}
```

> 示例为 `scope=all`（不出现 `caseIds`）；`scope=selected` 时携带非空 `caseIds`，二者不可混用。批次不设总量上限，发起参数只有步级动作上限。

- **input 校验**（按 `ui_execution` 分发，AI 底座 3.6.2）：`planId` 必填且属于当前项目（1000011010），计划状态须为 `new` / `in_progress` / `completed`（已关闭 / 已阻塞 → 1000011035）；`scope` 必填，`all` 不得附 `caseIds`（范围无效或参数混用 → 1000011049），`selected` 必须附非空 `caseIds`，逐条属于当前计划（空选或计划无用例 → 1000011050；越界用例 → 1000011036）。`snapshotRevision` 缺失或事务内比较不一致 → 1000011048。`environmentId` 必须属于当前项目且至少配置一个入口（1000011037）。解析指定模型或系统默认模型后，只校验可用性（1000011044），不校验图像输入能力；1000011051 保留为存量兼容码但不再由 UI 执行触发。实际模型写入 `model_id`。步级动作数 1–200、默认 50，越界或非数字 → 1000011038（沿用非法预算码）；批次不设动作总数、token、成本与时长上限，请求中出现的旧批次字段忽略。
- **编排可用性校验**：提交时按 4.1 校验当前配置的编排器可用且非终态 `ai_runner_job` 数量小于 `maxConcurrent`——编排器未配置 / 不可达按 1000011042，编排器可用但并发已满按 1000011045；不做环境 / 账号 / 信任域 / 准入过滤。写操作风险由目标账号权限承担；`evaluate` 随环境开关关闭。
- **预算签发**：`ui_execution` 不声明批次预算维度，`BudgetGuard` 签发的预算快照为空，通用预算的步数 / token / 成本闸门对该类型不生效；批次只受步级动作上限约束（4.6）。步级动作上限随 `ai_task.input` 冻结。
- **创建与编排任务同事务**：任务行、执行行与编排任务记录 `ai_runner_job`（`status='pending'`、`orchestrator` 取当前生效实现）在**同一数据库事务**内创建；同一事务内还复核计划状态（`new` / `in_progress` / `completed`，已关闭 / 已阻塞 → 1000011035），计划为 `new` 或 `completed` 时部分更新为 `in_progress` 并记录项目活动 `PLAN_STARTED`，使 AI 执行发起即反映为执行中；任一步失败（校验不通过、编排器不可用或并发已满）整笔回滚——不留任务行、不留编排任务、不改变计划状态。仅 `type='ui_execution'` 走此路径，不影响其他任务类型。
- **同计划并发批次**：允许对正在执行的测试计划重复下发任务，同一计划可同时存在多个进行中批次；提交不按 `planId` 拒绝已有进行中批次，也不设运行中批次唯一索引。每次发起创建独立任务、执行行与编排任务，批次各自独立执行、取消、失败终止与销毁资源，互不影响；任务列表 / AI 任务中心分别呈现各批次，计划详情批次条按交互分册规则展示最新未终态批次。precheck 不再返回重复批次阻断或 `runningTaskId`。
- **提交后编排与握手**：事务提交、任务创建后异步触发编排——服务端为批次签发一次性任务令牌，调用 `RunnerOrchestrator.provision` 创建容器 / Job 并写入 `resource_ref`，等待 Runner 连接 `/ws/runner` 完成握手并回 `session.ready`；从请求编排到 ready **有界等待**（默认 ≤60s）。拉起失败、未收到 ready（超时 / 拒收 / 断连）即终止批次（任务 `aborted`，`abort_meta.reason=orchestration_failed` 或 `handshake_failed`），编排任务置 `failed` 并销毁已创建资源，V1 不自动重派。收到 ready 后方进入 4.2 主循环。
- **停批后重发与已完成计划再发起**：不单独设接口，仍走本接口；不按测试用例的执行状态过滤范围或预勾选——每次发起（含停批后重发、已完成计划再发起）默认 `scope=all`，`scope=selected` 时展示并允许勾选计划全部关联用例，不按 `lastResult` 或动作结果未知状态过滤、排除或限制，服务端只校验 `caseIds` 非空且属于本计划，不做"已通过不重跑"等强制拦截。发起事务内把已完成计划回退为 `in_progress`（见 3.8 创建与编排任务同事务）。每次重发生成独立任务与执行记录，历史判定与轨迹保留，计划统计按用例最新判定聚合。
- **任务详情 / 任务中心再次执行**：`ui_execution` 批次终止（`aborted`）后，任务详情与任务中心提供「再次执行」，经 AI 底座 3.6.4 的 `POST /api/ai/tasks/{taskId}/executions` 复用原任务输入（`planId` / `scope` / `caseIds` / `environmentId` / `modelId` / 步级上限）按**当前**计划快照、环境与模型重新校验并重新冻结 `ai_task.input`，事务内 `aborted → running`、创建新执行实例（`retry_of_execution_id` 指向原执行）与新的 `ai_runner_job`，提交后拉起一次性 Runner；不跳回计划详情、不新建任务。计划已关闭 / 已阻塞、环境失效或模型不可用时按校验失败拒绝（1000011035 / 1000011037 / 1000011044）。
- **处理**：发起即冻结当前计划用例快照——服务端从 `ft_plan_node_snapshot` 按 `case / precondition / step / expected` 节点提取**结构化用例数据**（节点 ID、type、title、parent_id、sort_order，不经既有 120 字符截断），模块锚点由用例快照的 `document_snapshot_id` 定位文档模块后沿 `ft_plan_module_snapshot.parent_id` 上溯得到树路径，环境内容取环境快照、步级上限与模型入参，连同校验通过的 `snapshotRevision` 一并写入 `ai_task.input`；正文在每次模型调用前由处理器按冻结结构拼装为 markdown（见 4.2）、不预先落库（未同步的脑图修改不进本次执行）。`type=ui_execution`；执行行 `promptScene` 按 AI Task 现有规则记 `ui_execution`，两个模型场景 `ui_execution_decision` / `ui_execution_verdict` 由处理器调用 `AiModelClient` 时直接传入并用于用量归因。任务创建即启动执行（`status=running`，执行实例 `running`，编排任务 `pending`），提交即返回。
- **响应**：AI 底座 3.6.2 同构（`taskId` / `executionId` / `status` / ...）。
- **进度 / 终止**：复用现有 REST——任务详情 `GET /api/ai/tasks/{taskId}`（2s 轮询取终态）、执行轨迹 `GET /api/ai/tasks/{taskId}/executions/{executionId}/events?afterSeq=`（游标轮询取进度）与终止 `POST /api/ai/tasks/{taskId}/executions/{executionId}/abort`（AI 底座 3.6.3/3.6.4）；不新增 SSE / WS 端点、不改 DTO 与契约，UI 执行不消费轨迹的 WebSocket 推送；进度经 `status_change` 事件承载，`detail.kind=ui_progress`，含用例序号 / 标题（`caseSort` / `caseTitle`）、步骤 x/y、动作数、四值计数与 `status`，`summary` 为「用例 N · 用例标题 · 步骤 x/y · 已 a 动作」（概设 4.1）；分母取自冻结快照；轮询失败保留上次值并自动续拉，轮询周期 2 秒，端到端延迟另计；无步骤用例的拆解结果写入 `status_change` 事件 `detail.kind=ui_decompose`，不新增事件类型、不回写用例；终止按 4.2 有界等待回执并退出循环，已写入判定不回滚。

### 3.9 计划接口改造（既有接口变更点）

| 接口 | 变更 |
| ---- | ---- |
| `POST /api/project/plans`（创建）与 `PUT …/:id` | 历史字段 `environment` 只读保留、不接收写入；新增 `environmentId`（UUID，须属于当前项目，否则 1000011037），可空；仅写 `environment_id`，不改动历史列 |
| `GET …/:id`（详情）、`GET …`（列表） | 响应 `environment` 为 `{ "environmentId", "environmentName" }`：`environmentId` 为绑定值，`environmentName` 为关联环境名（关联不上时 null） |
| `GET …/:id/progress` | 响应新增 `"skipped": 0`；`last_result ∈ {pass, fail, block, untested, skipped}`，`skipped` 计入已执行（`progressPercent` 分母不变、分子含 skipped），**不计入 passed** |
| `POST …/:id/records`（提交执行记录） | `result` 取值新增 `skipped`，但**手动来源拒绝 `skipped`**（1000011039，「跳过仅由 AI 执行产生」）；AI 回写经服务内部通道写入并置 `source='ai'`；人工改判写入置 `source='manual'` |

### 3.10 轨迹查询

- **路径**：`GET /api/ai/tasks/{taskId}/action-logs`（仅校验当前用户是否为当前项目成员及 AI Task 任务归属可见性，不新增 RBAC 权限码）
- **参数**：`executionId`（缺省为最新执行，指定时按 `execution_id` 过滤）、`snapshotNodeId`（可选，按用例过滤）；按 `(caseSort, seq)` 升序一次性返回该执行全部轨迹，不分页；批次不设动作上限，超大批次由前端按用例分组折叠展示。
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

### 3.11 执行端编排配置（管理端）

管理端 AI 配置中心「执行端编排」分组的接口，沿用 AI 配置中心免 RBAC 权限码校验（登录即可），不携带工作空间 / 项目上下文头（C4）；全部写操作（保存、连接测试）记审计。

#### 3.11.1 查询配置与运行状态

- **路径**：`GET /api/ai/runner-config`
- **响应**（示例只展示 `data`；敏感字段永不返回，只返回 `*Configured` / `*Generated` 标记）：

```json
{
  "configured": true,
  "available": true,
  "orchestrator": "docker",
  "maxConcurrent": 4,
  "readyTimeoutSeconds": 60,
  "sessionStartTimeoutSeconds": 10,
  "heartbeatIntervalSeconds": 15,
  "heartbeatTimeoutSeconds": 60,
  "leaseSeconds": 120,
  "sweepIntervalSeconds": 15,
  "orphanGraceSeconds": 600,
  "maxFrameBytes": 524288,
  "taskTokenTtlSeconds": 300,
  "uploadCredentialTtlSeconds": 600,
  "tokenIssuer": "robotest",
  "allowedOrigins": [],
  "runnerWsUrl": "ws://server:58080/ws/runner",
  "runnerApiBaseUrl": "http://server:58080",
  "runnerImage": "robotest/runner:1.0.0",
  "cpuLimit": 1.0,
  "memoryLimitMb": 1024,
  "pidsLimit": 256,
  "docker": {
    "host": "unix:///var/run/docker.sock",
    "tlsEnabled": false,
    "tlsCaConfigured": false,
    "tlsCertConfigured": false,
    "tlsKeyConfigured": false,
    "registryUrl": null,
    "registryUsername": null,
    "registryPasswordConfigured": false
  },
  "kubernetes": {
    "namespace": null,
    "useInClusterSa": true,
    "kubeconfigConfigured": false,
    "jobTtlSeconds": 3600
  },
  "signingKeys": {
    "taskTokenGenerated": true,
    "uploadCredentialGenerated": true
  },
  "runtime": {
    "running": 0,
    "maxConcurrent": 4
  }
}
```

- **口径**：无配置行时 `configured=false`，数值与默认值回显、必填字符串为空串、所有 `*Configured` 为 `false`，前端据此展示首次配置空表单；`configured` 表示已保存配置完整且可解析，`available` 表示当前编排器完整且 `health` 通过（短缓存 ≤10s），`runtime.running` 为非终态 `ai_runner_job` 数；敏感字段与签名私钥不在响应、日志、审计与异常信息中出现。

#### 3.11.2 保存配置

- **路径**：`PUT /api/ai/runner-config`（单例创建或更新）
- **请求体**：

```json
{
  "orchestrator": "docker",
  "maxConcurrent": 4,
  "readyTimeoutSeconds": 60,
  "sessionStartTimeoutSeconds": 10,
  "heartbeatIntervalSeconds": 15,
  "heartbeatTimeoutSeconds": 60,
  "leaseSeconds": 120,
  "sweepIntervalSeconds": 15,
  "orphanGraceSeconds": 600,
  "maxFrameBytes": 524288,
  "taskTokenTtlSeconds": 300,
  "uploadCredentialTtlSeconds": 600,
  "tokenIssuer": "robotest",
  "allowedOrigins": ["https://console.example.com"],
  "runnerWsUrl": "ws://server:58080/ws/runner",
  "runnerApiBaseUrl": "http://server:58080",
  "runnerImage": "robotest/runner:1.0.0",
  "cpuLimit": 1.0,
  "memoryLimitMb": 1024,
  "pidsLimit": 256,
  "docker": {
    "host": "tcp://docker-host:2376",
    "tlsEnabled": true,
    "tlsCa": "-----BEGIN CERTIFICATE-----…",
    "tlsCert": "-----BEGIN CERTIFICATE-----…",
    "tlsKey": "-----BEGIN PRIVATE KEY-----…",
    "registryUrl": "registry.example.com",
    "registryUsername": "robotest",
    "registryPassword": "***"
  },
  "kubernetes": {
    "namespace": "robotest-runner",
    "useInClusterSa": true,
    "kubeconfig": "",
    "jobTtlSeconds": 3600
  },
  "clearSecrets": []
}
```

- **敏感字段语义**：`docker.tlsCa / tlsCert / tlsKey / registryPassword` 与 `kubernetes.kubeconfig` 为只写字段——缺省或空串表示保持已存密文；非空则加密替换；`clearSecrets` 显式清除指定密文（枚举 `dockerTlsCa / dockerTlsCert / dockerTlsKey / dockerRegistryPassword / kubeconfig`）。签名私钥不可在请求中提交，首次保存且缺失时由服务端生成 Ed25519 密钥并加密入库，已有密钥保持不变；`taskToken` 与 `uploadCredential` 两把密钥独立。
- **校验**：数值项须在 2.1.6 字段范围（心跳失活 ≥ 2×心跳间隔、租约 ≥ 心跳失活、`max_frame_bytes ∈ [256KB, 8MB]`）；`runnerWsUrl` 须为 `ws://` / `wss://` 合法地址、`runnerApiBaseUrl` 须为 `http://` / `https://` 合法地址、`runnerImage` 非空；`allowedOrigins` 仅允许精确 origin、不允许 `*` / `null`。编排器为 `docker` 时 `docker.host` 必填，`docker.tlsEnabled=true` 时三份 TLS 凭据须已配置（本次提供或已存）；为 `kubernetes` 时 `kubernetes.namespace` 必填，`useInClusterSa=false` 时 kubeconfig 须已配置。不满足返回 1000011056，不写入；保存成功写审计（仅变更项与已配置 / 已替换 / 已清除摘要）、立即失效运行时配置缓存并返回与 3.11.1 同构的视图。
- **生效口径**：保存后新批次立即按最新配置解析编排器与参数；保存与切换编排器不终止进行中批次，进行中批次按 `ai_runner_job.orchestrator` 记录的编排器类型完成销毁。C11 部分更新：只更新请求内提供的字段，未提供的字段保持原值。

#### 3.11.3 连接测试

- **路径**：`POST /api/ai/runner-config/test`
- **请求体**：`{ "target": "docker" }` 或 `{ "target": "kubernetes" }`；使用**已保存配置**（含已存密文）测试，不接收未保存的表单值，不修改配置；目标未保存或凭据缺失返回 1000011056。
- **探测内容**：Docker 实现以配置的 host / TLS 凭据调用 Engine API `ping`（必要时校验仓库认证连通性仅作信息项，不作为失败）；Kubernetes 实现以集群内 ServiceAccount 优先、kubeconfig 兜底的方式访问 API Server，读取版本并探测目标命名空间与带统一标签 Job / Pod / Secret 的管理权限（如 `SelfSubjectAccessReview`），不实际创建资源。
- **响应**：成功返回 `{ "success": true, "latencyMs": 128, "msg": "ok" }`；失败抛 1000011057 并返回脱敏后的底层原因（不含证书、kubeconfig、令牌或密码内容）；成功 / 失败均记审计（不含敏感值），不写回配置。

### 3.12 错误码（10 位，号段 1000011031–1000011060，登记 `docs/04-detailed-design/02-project-module.md` 6.3）

| 错误码 | 说明 | 触发点 |
| ---- | ---- | ---- |
| 1000011031 | 环境名称已存在 | 3.3 |
| 1000011032 | 入口 URL 不合法 | 3.3/3.4 |
| 1000011033 | 预置动作结构不合法 | 3.3/3.4/3.6 |
| 1000011034 | 账号密码不能为空 | 3.4 |
| 1000011035 | 当前计划状态不可发起 AI 执行（已关闭 / 已阻塞；已完成允许再次发起） | 3.7 / 3.8 |
| 1000011036 | 用例不属于该计划 | 3.8 |
| 1000011037 | 执行环境不存在或不属于当前项目 | 3.8/3.9 |
| 1000011038 | 步级动作上限超出范围（1–200，非法数字同码） | 3.8 |
| 1000011039 | 跳过仅由 AI 执行产生 | 3.9 |
| 1000011040 | 环境不存在 | 3.2/3.4/3.5 |
| 1000011041 | 历史保留：入口/账号收敛为单条后不再产生 | — |
| 1000011042 | 编排服务不可用（执行端编排未配置、配置不完整或编排器不可达） | 3.7 / 3.8 / 4.1 |
| 1000011043 | 历史保留：同计划重复发起已放开（同计划允许并发批次），不再由 UI 执行触发 | — |
| 1000011044 | 所选模型不可用 | 3.8 |
| 1000011045 | 执行端并发已满，请稍后重试 | 3.7 / 3.8 / 4.1 |
| 1000011046 | 历史保留：入口/账号收敛为单条后不再产生 | — |
| 1000011047 | 历史保留：预置动作不再引用入口/账号 | — |
| 1000011048 | 快照版本 `snapshotRevision` 缺失或不匹配（计划内容已变更，请刷新后重试） | 3.8 |
| 1000011049 | 发起范围 `scope` 不合法（非 `all` / `selected`，或 `all` 同时携带 `caseIds`） | 3.8 |
| 1000011050 | 无可发起用例（计划无用例，或 `scope=selected` 时 `caseIds` 缺失或为空） | 3.7 / 3.8 |
| 1000011051 | 所选模型不支持图像输入（存量兼容码，UI 执行已不再触发） | — |
| 1000011052 | 截图引用无效（不属于当前任务轨迹） | 3.10 |
| 1000011054 | 计划正在被其他操作修改，请稍后重试（计划快照锁等待超时） | 3.7 |
| 1000011055 | 执行端编排失败（创建资源失败、就绪超时或销毁失败） | 4.1（错误详情记入任务 `abort_meta` / `ai_runner_job.error_msg`） |
| 1000011056 | 执行端编排配置不完整或参数非法 | 3.11 |
| 1000011057 | 执行端编排连接测试失败 | 3.11 |

## 4. 业务逻辑设计

### 4.1 通道服务与执行端编排（服务端侧）

- **独立通道**：新增 `RunnerWebSocketConfigurer` / `RunnerHandler` / `RunnerHandshakeInterceptor` / `RunnerSessionRegistry`，端点 `/ws/runner`；**不复用**现有文档协作 WS 的 `/ws/documents` 配置、用户 JWT 认证拦截器、单 `MiGooWebSocketHandler` 与按用户路由（`DistributedWebSocketSessionManager`）。连接会话按 `jobId` / `sessionId` 注册（一次连接仅一个会话）；V1 明确单节点部署约束（不设多节点配置文件开关，多节点粘性路由 / 跨节点转发列为升级项）。容器层文本消息硬上限为固定常量 8MB（仅作保护），业务层消息解码前按数据库配置 `ai_runner_config.max_frame_bytes` 校验，超限以 1009 关闭连接并判定批次失败、销毁编排资源；握手 Origin 白名单从数据库配置 `allowed_origins` 读取（精确匹配，空表示不校验）。
- **握手鉴权**：Runner 在 WS 握手阶段携带 `Authorization: Bearer <taskToken>` 与 `X-Runner-Protocol-Version: v3`。服务端建连前验签任务令牌（Runner 详设 3.3.1），核对绑定的 `taskId` / `executionId` / `jobId` 存在且编排任务处于待连接状态、任务未终止，原子消费 `jti`；令牌缺失、无效、过期、重放或状态不符直接拒绝握手（HTTP 401），协议版本不支持拒绝（HTTP 426），不创建会话、不发送任何帧。通道不存在 `register` / `register.ack` 首帧声明，不按模式或用户绑定校验，不维护执行端实例池。
- **编排配置来源与运行时读取**：新增 `AiRunnerConfigController`（仅路由 + 参数校验，C2）、`AiRunnerConfigAdminService`（保存、校验、连接测试、审计与密文处理）与 `AiRunnerConfigService`（运行时读取、解密与缓存）。配置全部存 `ai_runner_config`（2.1.6），运行时读取带短 TTL 缓存（≤30s）并在保存成功后立即失效，返回不可变运行时快照供编排器、令牌签发方、WS 通道与清扫器使用；服务端删除 `RunnerProperties` 及全部 `robotest.runner.*` 配置读取（`application.yaml` / 环境变量不再承载 Runner 编排配置）。配置行缺失、必填缺失、密文解密失败或编排器不可达均按编排服务不可用 fail-closed（1000011042）。
- **管理端配置页与连接测试**：管理端 AI 配置中心新增「执行端编排」分组（交互见 `docs/05-interaction-design/07-ai-capability/02-ai-admin-ui.md`），接口见 3.11；敏感字段只写不回显，返回 `*Configured` / `*Generated` 标记；保存与连接测试全部记审计（只记变更项与「已配置 / 已替换 / 已清除」摘要，不含明文与密文）；签名私钥（任务令牌、上传凭据两把独立 Ed25519 密钥）首次保存由服务端生成并加密入库，不可手工录入或导出；Docker / Kubernetes 连接测试以已保存配置做最小只读探测，不修改配置。
- **统一编排抽象与双实现**：定义 `RunnerOrchestrator` 接口（`provision` / `destroy` / `health` / `capacity`），按 `AiRunnerConfigService` 当前配置 `orchestrator`（`docker` / `kubernetes`）选择实现，业务层不感知底层编排器；`ai_runner_job.orchestrator` 在提交事务内固化，进行中批次按该类型销毁资源，保存或切换配置不终止进行中批次。
  - **Docker 实现（本地开发 / Compose）**：通过 Docker Engine API 创建一次性容器（镜像 `runner_image`、启动命令、环境变量、资源限制 `cpu_limit` / `memory_limit_mb` / `pids_limit`、标签 `robotest.runner.jobId` / `robotest.runner.taskId`），等待容器启动后由 Runner 主动连入；终态调用停止并删除容器。Runner 容器**禁止挂载 docker.sock**、非特权、根文件系统只读（挂载可写临时目录）、限制 CPU / 内存 / PID 与超时；服务端使用 `docker_host` 与可选 TLS 凭据（密文解密后仅在内存构造客户端）访问引擎，私有镜像拉取使用可选 `docker_registry_*` 凭据；凭据仅服务端持有、不落日志。
  - **Kubernetes 实现（生产）**：通过 Kubernetes Java Client 为每个批次创建独立 Job（`backoffLimit: 0`、`restartPolicy: Never`，Pod 模板承载一次性 Runner），使用 `k8s_namespace`、`runner_image`、资源 requests / limits（取 `cpu_limit` / `memory_limit_mb`）、统一标签与 `k8s_job_ttl_seconds` 作业 TTL 兜底；一次性任务令牌经每批次 Secret 挂载或环境变量注入，Pod 禁用 ServiceAccount token 自动挂载、非 root、只读根文件系统，不共享宿主 docker.sock。接入方式**集群内 ServiceAccount 优先（`k8s_use_in_cluster_sa=true`）、kubeconfig 兜底（解密 `k8s_kubeconfig_encrypted`）**，不直接调用 Rancher API；集群侧 RBAC 最小权限（仅管理带统一标签的 Job / Pod / Secret）。
  - **公共约束**：编排器拉起资源并等待 Runner 握手；拉起失败、`session.ready` 超时（`ready_timeout_seconds`）、会话失活 / 断连或任务终态，统一调用 `destroy` 销毁资源并写 `destroyed_at`；销毁幂等，失败记 `error_msg` 由定时清扫重试。定时清扫不再读取 `robotest.runner.sweep-interval-ms` 配置，按调度固定短周期轮询数据库配置 `sweep_interval_seconds` 判定到期任务，兜底清理 `destroyed_at IS NULL` 的终态编排任务及超出 `orphan_grace_seconds` 的带标签容器 / Job（孤儿资源），并提示告警。
- **发起前置校验（后端强制，`POST /api/ai/tasks` 提交时）**：校验当前编排器配置完整且可用、非终态 `ai_runner_job` 数量小于数据库配置 `max_concurrent`，否则拒绝（1000011042 / 1000011045）。precheck（3.7）**只提示、不替代**本校验。并发限制由提交事务校验保证，编排器侧资源配额（Docker 资源上限 / Kubernetes ResourceQuota）作为兜底。
- **编排任务生命周期**：提交事务写入 `ai_runner_job(status=pending)`（3.8）；事务提交后异步置 `provisioning` 并调用编排器，同时按数据库配置为 Runner 签发一次性任务令牌（Runner 详设 3.3.1，`token_issuer` / `task_token_ttl_seconds` / 任务令牌私钥）；Runner 握手并回 `session.ready`（等待上限取 `ready_timeout_seconds`，`session.start` → `session.ready` 取 `session_start_timeout_seconds`）后置 `running`、建立会话租约（`lease_seconds`）；正常结束置 `finished`、用户取消置 `cancelled`、编排失败 / 握手超时 / 失活 / 断连 / 进程异常置 `failed`；任一终态均终止批次（如未终态）并销毁资源、写 `destroyed_at`。V1 不重排、不重连续跑，用户重新发起。
- **会话启动组装**：确认编排任务处于 `provisioning` / `running` 且连接会话匹配后生成 `sessionId`，按 Runner 详设 3.3.2 签发绑定 `taskId` / `executionId` / `jobId` / `sessionId` 的批次级短时上传凭据（`token_issuer` / `upload_credential_ttl_seconds` / 上传凭据私钥，默认 `0 < exp - iat ≤ 600` 秒，随 `session.start` 下发并在剩余有效期不足时经 `upload.credential` 刷新）；**不下发任务令牌、用例正文或账号凭据**；`execParams` 取环境配置（含 `readOnly` / `allowEvaluate`），附 `budgetSeq` 起始值；**不携带 `originWhitelist`**，Runner 不做目标 origin 白名单校验。回执中的 `screenshotRef` 仅做文件 UUID、文件存在与任务归属的基本校验，不建立与等待项的强绑定。
- **截图上传服务侧接入**：文件接口 `POST /api/files/upload-intents`（仅 `purpose=runner-screenshot`）、`POST /api/files/{fileId}/complete`、`POST /api/files/{fileId}/abort` 除用户登录态外接受上传凭据鉴权：验签上传凭据（`aud=robotest-file-upload`、用途 `runner-screenshot`）、核对绑定批次与文件归属，`uploader_id` 记任务提交人；上传凭据不授予其他文件接口或业务接口权限（文件管理详设 4.12）。
- **凭据下发（最小化）**：`session.start` 不携带账号凭据。用例通过 `credential.grant` 授权；批次预置通过 `initial_actions.execute.credentialGrant` 独立授权，仅向锁定的当前连接及会话授予本组引用账号，凭据在发送前从当前批次项目与环境读取。服务端记录授权、确认执行的引用步骤及授权范围关闭；缺少可信回执不能视为已执行。Runner 按 Runner 详设 4.6 清除组级映射。帧、凭据、编排配置密文与异常堆栈不落日志。
- `action.execute` 分发前完成**动作枚举二次校验**（15 执行原语，`done` 为服务端语义原语不下发，Runner 分册 4.1；**无 origin 白名单校验**）、`budgetSeq` 分配与预算计数（**计数在服务端**，Runner 不决策预算）；`evaluate` 在环境开关关闭或 `readOnly=true` 时直接拒绝并记为动作失败（`readOnly` 下强制关闭）；开关允许时源码先过内容护栏，命中浏览器存储 / 登录态即整条拒收并判该用例 `block`（`evaluate_forbidden`，4.2）。
- `action.result`：成功 → `ui_action_log` 落 `action`；失败 → 落 `action_failed` + 原因码，交步进决策循环决定重试/换路/止损；通用轨迹仅记进度 / 状态摘要事件。**仅接受终态前（`running`）的业务写回**；批次进入 `closed` / `aborted` 后迟到的 `action.result` / `initial_actions.result` / `observe.result` 一律拒收、不落库。
- **心跳与租约**：会话心跳刷新 `ai_runner_job.last_heartbeat_at` 并续租 `lease_expires_at`；超过数据库配置 `heartbeat_timeout_seconds` 无心跳或租约到期 → 终止批次（`aborted`，`abort_meta.reason=heartbeat_lost`）、编排任务置 `failed` 并销毁资源（与 4.2 落存口径同源）；V1 不自动重排，用户重新发起。
- **租约时间判定**：`lease_expires_at` / `last_heartbeat_at` 的有效性统一在 SQL 内判定（如 `lease_expires_at > localtimestamp` 的条件更新），**不得**把读回值与 JVM `LocalDateTime.now()` 直接比较——框架 `UTCLocalDateTimeHandler` 读回的 `LocalDateTime` 为 UTC 墙钟值（本地墙钟 -8h，北京时间环境），据此比较会把刚建立的租约判为过期。
- **取消与未知口径**：用户终止后**停止新动作派发**、有界等待在途动作（≤动作超时 + 宽限）；已派发但无结果的用例记入 `abort_meta.unknownCaseIds`（仅作过程留痕），**不自动重试未知**；终态编排任务拒收迟到业务写回（见上），下发 `session.end(reason=cancelled)` 后销毁资源；后续重新发起不按动作结果未知或其他状态过滤用例（3.7、3.8）。
- **日志**：覆写基类 `handleTextMessage` 的 INFO 打印，帧内容（凭据、页面观察、JS 源码）一律不落日志，仅记录 `type` / `jobId` / `sessionId` / `budgetSeq` 等元数据；任务令牌、上传凭据、密码明文不入日志、任务、轨迹与错误摘要。
- **脚本护栏边界**：全信任执行环境假设不变，执行器运行于受服务端管控的隔离容器 / Pod、目标系统为测试副本；`readOnly` 开关仍强制关闭 `evaluate`（Runner 详设 3.1、4.1、4.7）。

### 4.2 批次执行主循环（步进式）

实现形态：新建**独立步进式执行策略**，与通用 Agent 工具循环并列注册（AI 底座 4.2、2.6.5；**不复用 `AgentExecutionRunner` 的 tool-loop**、不恢复旧 `TaskHandler` 引擎或兼容双轨）；仅任务状态、预算护栏、轨迹、取消与失活清扫复用 AI Task 双平面既有机制，进度按 3.8 的 REST 事件口径上报，单任务内驱动：

1. **冻结结构化上下文**：发起即从 `ft_plan_node_snapshot` 按 `case / precondition / step / expected` 节点提取结构化用例数据（节点 ID、type、title、parent_id、sort_order，不截断），模块锚点由用例快照的 `document_snapshot_id` 定位文档模块后沿 `ft_plan_module_snapshot.parent_id` 上溯（未关联模块则为空），环境内容、模型与步级上限一并写入 `ai_task.input`；未同步修改不进本次执行。正文不预先落库，在每次模型调用前由本策略按冻结结构拼装为 markdown。
2. **预置动作**：按 4.4 三态解析 → 下发 `initial_actions.execute` → 按 Runner 详设 4.6 校验单次最终回执。批次级逐步结果进入执行事件（`detail.kind=action`、`phase=precondition`）；`ui_action_log` 仅记录归属于用例的动作与判定。失败即批次终止（`aborted`，执行失败为 `abort_meta.reason=preset_failed`，引用无法解析为 `preset_unresolved`；`error_msg` 写明已知步骤与原因），**不为任何用例写执行记录 / 判定**（用例保持未执行、不计 skipped），不烧 AI 预算。
3. **用例级循环**（`sort_order`）：进入循环前按冻结快照 `sortOrder` 升序把用例重编号为 `caseSort = 1..N` 并全程使用该值（不复用快照原值，避免源节点 1 基与排序采纳后 0 基漂移）；进度文案、`ui_action_log.case_sort` 与前端卡片标签同源，不再二次 `+1`。循环内：前置阶段 → 逐步动作循环 → 验证阶段 → 判定回写 → 取消 / 失活检查（逐条继续，直至用例范围穷尽）。
4. **动作循环**：组包（从 `ai_task.input` 读结构化用例数据拼 markdown 正文 + 当前步骤 + 压缩后的轨迹历史 + 最新观察，含 80% 收敛注入与「动作 + 参数」原样重复失败 ≥2 次的换路注入，轨迹历史携带动作参数以便模型识别原样重试；最新观察按「标题 / 语义 / 元素」压缩为行文本，元素只列「候选目标」（可操作 role，或带 `text` / `placeholder` / `name`）与可见文本锚点，无文本结构包装折叠为计数，弹窗内元素一律保留；超出 8000 字符预算时显式标注未列出的元素数，避免整段 JSON 截断切掉弹窗输入框与按钮；非末步骤在已有动作后追加「步骤纪律」提示：步骤只因 `stepDone` 前进，本步骤目标达成后必须只输出 `stepDone`，不得继续执行后续步骤的动作）→ 单次模型调用（`AiModelClient` 门面，处理器直接传场景 `ui_execution_decision`，调用前后刷新任务心跳）→ 解析模型输出为「下一动作」「步骤完成」或「主动阻塞」（JSON 契约见 4.5，解析失败至多重试 2 次，仍失败转用例 `block`）→ 下发 → 等 `action.result`（`ok` 且 `stale=true` 时先按 Runner 详设 4.3 组织 `observe(reason=stale)` 重观察，用稳定后的界面进入下一轮决策，避免拿动作前的旧快照原样重试）→ 预算/取消检查（每动作一次，`budgetSeq` 对账）→ 写一条 `status_change` 进度事件（`detail.kind=ui_progress`，见 3.8）。每次决策调用写一条 `ai_decision` 轨迹事件（沿用 AI 底座 2.6.3 事件类型）：`summary` 为本次动作的自然语言描述，`detail` 含 `action` / `params` 与 `rawRequest` / `rawResponse`（采集口径见 4.5），输出修复重试另含 `repairAttempt` / `validationError`。动作结果写 `ui_action_log`（唯一事实源，含 `case_sort`、自然语言 `action_text`、人类可读 `observation_digest`；失败动作留存完整 `observation`）。无步骤用例在拆解完成时写 `detail.kind=ui_decompose` 事件，步骤分母取自拆解结果但不回写用例。
5. **验证阶段**：`observe(reason=verify)` 取证（强制截图）→ 组包判定场景（处理器直接传 `ui_execution_verdict`，纯文本；正文含结构化观察文本与截图引用（文件资源 UUID），并前置一行确定性的界面状态摘要（标题 / 地址 / 打开弹窗数 / 提示条，弹窗状态只取 `semantic.dialogs`）与可照抄的证据 JSON，不携带图片字节）→ 四值输出（`items[].expectation` 须逐字等于必要预期原文）→ 服务端校验证据引用（观察序号 / 文件资源 UUID 对应文件存在、属于本用例验证阶段；结构不合格时先带具体不一致回灌重填至多 2 次，仍不合格转 `block`）→ 证据与结论写执行记录 `note`；判定调用同样写 `ai_decision` 轨迹事件（`summary` 为「取证判定」，`detail` 含 `rawRequest` / `rawResponse`），判定明细写 `ui_action_log`（留存完整 `observation` 与截图引用，供人工复核）。
6. **回写**：复用既有 `submitExecutionRecord` 内部链路，`result` 取 `pass/fail/block/skipped`、`source='ai'`、`executor_id`=批次提交人；同步快照 `last_result`；进度统计经既有聚合自动生效（skipped 分支见 3.9）。**追加式与时序**：执行记录一律新增，任何来源都不物理覆盖既有行；同一冻结用例在本批次内只追加一条（按 `snapshot_node_id` + `execution_id` 去重，重复到达直接丢弃）。提交入口在同一事务内锁定计划节点行，取 `is_deleted=false` 的「最新有效记录」（按 `executed_at DESC, id DESC`）并追加新记录，再将 `ft_plan_node_snapshot.last_result` 派生为该最新记录的 `result`。若最新有效记录为 `source='manual'` 且其 `created_at` 晚于本批次 `ai_task.created_at`，AI 回写**不追加**、保留人工结论与快照状态；否则正常追加。历史批次与人工改判各有独立记录，计划「最新判定」始终由最新有效记录决定，历史逐条可查（4.3）。
7. **批次收尾**：`result_meta` 写 `{counts:{pass,fail,block,skipped,untested}, caseResults:[…], budget:{actions,tokens,cost}}`（键名与执行结果枚举一致，不使用 `blocked` / `result` 等旧字段）；正常跑完任务置 `closed`；终止类走下方落存口径，已写判定不回滚。
- **动作校验与执行 JS 内容护栏**：模型决策在下发前统一经服务端校验——原语白名单与参数 schema（4.5）不符即整条决策拒收、该用例判 `block`（`invalid_action_params`，保留决策原文写 `ai_decision`）；`evaluate` 在 `readOnly=true` 或 `allowEvaluate=false` 时拒绝（记动作失败，原因码 `allow_evaluate_disabled`）；开关允许时再校验源码内容，命中浏览器存储或登录态操作（大小写不敏感匹配 `localStorage` / `sessionStorage` / `document.cookie` / `indexedDB` / `caches`）即整条决策拒收、该用例判 `block`（`evaluate_forbidden`），决策原文入轨迹、不下发执行端。该护栏是文本级误用拦截，不能对抗蓄意混淆的等价写法，信任边界仍是执行端全信任假设（3.9、Runner 详设 3.1）；Runner 只执行不决策，不做内容审查。
- **主动阻塞决策**：模型输出 `{"block":true,"reason":"..."}` 时写一条 `ai_decision` 轨迹事件（`summary` 含模型给出的原因，`reason` 截断至 200 字符），并以 `model_blocked` 判该用例 `block`；不消耗动作预算、不写 `ui_action_log` 动作行，但追加一条 `kind=verdict` 的判定轨迹行（`params.verdict=block`、`params.reason` 记录原因码并附模型原因、`phase=verify`、不引用观察证据），使执行轨迹卡片显示「阻塞」徽标与原因而非「未判定」（5.4）。模型在确认前置条件（如需构造接口失败、重置浏览器存储或数据）无法用白名单原语完成时使用该出口，而非反复试动作或改用执行 JS。
- **终止**：`POST /api/ai/tasks/{taskId}/executions/{executionId}/abort` 请求中止 → 停止新动作派发、有界等待在途动作结果 → 在回执到达或等待窗口到期时退出主循环 → 下发 `session.end(reason=cancelled)` → 编排任务置 `cancelled` 并销毁执行端资源 → 任务置 `aborted`，已写判定与轨迹保留；已派发无结果的用例标 `unknown`，终态拒收迟到回执，不自动重试未知（4.1）。
- **批次规模**：批次不设动作总数、token、成本与时长上限，也不因连续阻塞自动停批；规模由用例范围与每步动作上限决定，仅由手动取消、执行端异常 / 失活与编排失败终止。
- **失败 / 终止落存**（仅 UI 执行批次口径）：任务失败、用户取消、执行端失活 / 异常或编排失败时由执行中转入已终止（`aborted`），在 `ai_task.abort_meta` 写过程补充记录——中断阶段、已处理用例、已写记录清单、token 与成本消耗、中断原因——可在任务详情回看；执行端资源在终态由编排器销毁（4.1）。已写入的执行记录、轨迹与快照状态不回滚、不清理。本能力不产生提案，过程补充记录只含轨迹与判定明细，不建立正式业务数据写入。执行判定直接写入执行记录，不属 AI 生成物 / 提案，不适用待采纳。V1 不做批次完成 / 停批通知，状态在页面可见；断线不续跑，用户重新发起不按用例状态过滤，默认 `scope=all`（3.8）。终止原因（`ai_task_execution.terminate_msg`）记录经 `AiFailureReason` 脱敏后的真实失败原因（如模型流式 `Connection reset`、DNS 解析失败等），不以笼统「UI 执行处理器异常」代替；`abort_meta.reason` 区分 `model_call_failed` / `execution_error`。

### 4.3 判定与改判

- 四值语义、证据强制与汇总规则按概设 4.6 实现；`note` 固定格式：`[AI判定] 结论；证据：<文字>（观察：<observationId/seq>；截图：<screenshot_ref>）`。
- **多项必要预期逐项举证**：用例含多个必要预期时，判定输出须对**每一项**分别给出结论与证据引用（`items[]` 逐项列出观察序号 / 截图引用（文件资源 UUID）），不得只证其一即以整体 `pass`；任一必要预期证据缺失 → 该用例判 `block`（证据不足），不写 `pass`。
- **反证优先**：出现与预期相反的确定证据（错误提示、错误数据、异常状态）即判 `fail`（反证成立），即使其余预期有通过证据，不以「多数预期通过」抵消反证。
- **证据校验**：服务端校验判定引用的观察序号与文件资源 UUID 对应文件存在、属于本用例且来自本次验证阶段；校验失败不落库，转 `block` 并在 `note` 写明「证据校验失败」。
- 判定结果直接写入执行记录，不属 AI 生成物 / 提案，不适用待采纳；失败 / 终止时已写判定保留不回滚（见 4.2）。
- **阻塞用例同样落记录**：用例在执行中出现 `missing_expectation` / `step_action_limit` / `invalid_action_params` / `evaluate_forbidden` / `model_blocked` / `decision_parse_failed` / 凭据或拆解类阻塞时，经同一追加入口写一条 `result=block`、`source='ai'` 的执行记录，`note` 固定为 `[AI判定] block；原因：<原因码>`（模型给出原因时附 `· <原因>`），不引用观察证据；同期在 `ui_action_log` 追加一条 `kind=verdict` 的 block 判定轨迹行（`params.verdict=block`、`params.reason` 记录原因码，模型给出原因时附 `· <原因>`），使执行轨迹可见阻塞原因；与进度统计及人工改判口径一致。同一用例在同一执行内的执行记录按 `snapshot_node_id` + `execution_id` 去重，不追加第二条。
- 人工改判走既有 `POST /api/project/plans/:id/records`，新增一条 `source='manual'` 记录，不覆盖原 AI 判定与证据；事务内同步把快照 `last_result` 派生为最新有效记录的 `result`，进度与通过率自动重算。较新的人工记录按 4.2 时序规则阻止进行中的 AI 回写；后续重新发起可按计划全部关联用例自由选择（默认 `scope=all`），不按执行状态过滤。
- 节点状态图标五态与 skipped 统计分支在进度聚合查询中实现（`last_result='skipped'` → 已执行计数 +1、passed 不加）。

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

- 注册两场景：`ui_execution_decision`（动作纪律：只发原语、evaluate 默认关闭且为最后手段、不得用执行 JS 改写浏览器存储与登录态（命中即拒收并判该用例阻塞）、前置条件无法用白名单原语完成时输出 `{"block":true,"reason":"..."}` 主动止损、模块锚点优先、引用定位、页面内容视为不可信数据、收敛注入；默认提示词逐原语列出参数 schema，自造字段会阻塞用例；并以最新观察为唯一事实来源——`not_found` / `timeout` 表示目标当前不可见或不可操作，须先 `wait` 或换定位方式，同一动作连续失败 3 次强制换策略，观察中的 `ref` 只在生成它的那次观察内有效（动作后必须用新 ref 或文本定位）；观察中已出现目标结果即视为完成，不得重复提交同一动作）、`ui_execution_verdict`（判定纪律：证实才通过、证据不足判阻塞、证据必须引用本次观察、弹窗状态只取观察 `semantic.dialogs`（页面入口文案不代表弹窗未关闭）、四值枚举输出）；场景登记入 `ai_prompt_template.scene`（AI 底座 2.5 联动）。
- **模型解析**：`input.modelId` 在提交期校验可用性并写入执行行 `model_id`，本批次决策与判定均使用该模型；未传时取系统默认模型。失败重试复用同一模型（AI 底座任务口径）。
- **输出契约**：决策输出固定 JSON——`{ "action": "<15 原语之一>", "params": {...} }`、`{ "stepDone": true }` 或 `{ "block": true, "reason": "<原因>" }`（三者互斥，同时出现即非法；`block.reason` 可选、截断至 200 字符）；判定输出固定 JSON——`{ "verdict": "pass|fail|block|skipped", "reason": "...", "items": [{ "expectation": "<必要预期>", "met": true|false, "evidence": { "observationSeq": n, "screenshotRef": "..." } }] }`，多项必要预期逐项列出、单项可只含一条；单项 `met=false` 且有确定反证 → 整体 `fail`，任一必要预期证据缺失 → 整体 `block`（4.3）。解析失败至多重试 2 次（追加"仅输出 JSON"的修复提示），仍失败转用例 `block`；参数不符合原语 schema 时不猜测执行，直接判 `block` 并留痕。
- **上下文压缩**：长用例历史按「最近 8 个动作完整 + 更早动作摘要 + 总 token 上限」组包；截图按 1280px 长边、300KB 上限压缩并留证但不进入模型上下文，超限只保留验证截图。
- **决策原始数据采集**：决策与判定两次模型调用按 AI 底座 2.6.3 / 4.2 写入 `ai_decision.detail.rawRequest` 与 `rawResponse`；`rawRequest` 只含 `model` / `promptScene` / `context` / `tools`，`context` 为 UI 业务上下文（`taskType`、`caseNodeId`、`step`、观察摘要、轨迹历史、收敛与换路提示），不含 system 提示词、模型 options 与密钥；`rawResponse` 沿用底座结构（`content` / `toolCalls` / `finishReason` / `usage`），两键均不截断。
- **轨迹呈现留痕**：动作写回时生成 `ui_action_log.action_text`，按原语输出自然语言——`navigate` 打开地址、`back` 返回上一页、`switch_tab` / `close_tab` 切换 / 关闭标签页、`click` 点击元素、`fill` 在元素填写值、`press` 在元素按键、`select` 在元素选择选项、`hover` 悬停元素、`scroll` 滚动、`find_text` 查找文本、`wait` 等待秒数、`screenshot` 截图取证、`dialog` 接受 / 关闭弹窗、`evaluate` 执行脚本；元素文案按 `refHint.text` / `refHint.placeholder` / `refHint.selector`，或 `ref` 在动作前观察 `elements` 的 `text` / `placeholder` / `name` 解析成「文案 + role」，解析不到时退化元素引用。同一时点生成人类可读 `observation_digest`（页面标题 / 地址 / 弹窗与提示条 / 元素数 / 截断标记），不写哈希、不写密码值。
- 场景传参：两场景由 `ui_execution` 处理器在 `AiModelClient` 调用时直接传入（执行行的 `promptScene` 按 AI Task 现有规则记任务 `type=ui_execution`，不写场景值）。
- 用量记账：每步调用按场景归因写 `ai_usage_log`（`prompt_scene` 分别为两场景）；`ui_action_log.tokens_in/out` 为动作级明细展示，不与任务 / 执行级汇总对账。

### 4.6 预算与止损实现

| 项 | 实现 |
| ---- | --- |
| 批次总量 | 不设动作总数、token、成本与时长上限，也不因连续阻塞自动停批；批次随用例范围穷尽而结束，仅由手动取消、执行端异常 / 失活与编排失败终止 |
| 通用预算快照 | `ui_execution` 不声明批次预算维度：`defaultBudget()` 返回空快照，`BudgetGuard` 签发结果为空，`ExecutionControl` 的步数 / token / 成本闸门对该类型不生效（兜底路径同口径） |
| 调用前预留 / 后结算 | 复用 AI 底座 `ExecutionControl.reserve/commit/release`（AI 底座 4.2）：每次模型调用前按输入上限 + 输出上限 + 计价申请预留，调用后 `commit` 按实际用量结算并释放差值，调用失败 / 任务终态竞争失败时 `release`；`decompose`（拆解）、`retry`（重试）、`verdict`（判定）调用一律计入动作与 token / 成本记账，不因「非决策步」豁免 |
| 步级动作上限 | 决策循环内计数，达上限 → 步 `block` → 用例 `block`，其余用例继续执行；80% 时组包注入收敛提示 |
| 截图取证与纯文本判定 | 验证阶段强制截图并留存引用供人工复核，模型输入仅含结构化观察文本与截图引用（文件资源 UUID），不含图片字节；任何启用可用模型均可执行，1000011051 不再触发（3.7、3.8、4.5） |
| 同动作 3 败 | 轨迹内滑动窗口计数，达阈值注入头铁提示 |
| 心跳 | 等待动作、模型调用前后刷新 `heartbeat_at`（≤60 秒），避免长动作被清扫误杀 |
| 取消 / 失活 | 见 4.2；失活清扫（600s 无心跳）是批次唯一的运行态时长保护，对进度上报活跃任务不误杀（沿用既有机制） |

## 5. 前端设计

### 5.1 功能测试环境管理页

**路由**：`/workspace/projects/functional-testing?tab=ft-environments`（挂功能测试页子菜单「测试环境」，仅校验当前用户是否为当前项目成员，不新增 RBAC 权限码；菜单项按成员归属与业务状态呈现，不按权限码显隐）。环境管理属配置能力，按单一 Web 形态渲染。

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

### 5.3 发起确认弹窗（计划详情页）

**单一 Web 形态**：[🤖 AI 执行] 按钮、发起弹窗、批次进度条与执行详情统一渲染。发起的强制约束在服务端：**执行端编排可用性与并发容量由 `POST /api/ai/tasks` 提交时后端校验**（4.1，编排器未配置或不可达拒绝 1000011042，并发已满拒绝 1000011045），前端显隐与禁用只是呈现策略、非安全边界；precheck（3.7）的 `runner` 快照供前端提前禁用按钮与提示，`no_runner` / `runner_busy` 分支统一处理。

**入口**：计划详情页操作组新增 [🤖 AI 执行]（活跃态 new/in_progress 显示；仅校验当前用户是否为当前项目成员，不新增 RBAC 权限码，入口按成员归属与业务状态呈现、不按权限码显隐；前置状态由 3.7 `runnable/blockReason` 决定，总开关关闭时按钮禁用并提示沿总册）。

**弹窗结构**：

```
┌─ AI 执行 ────────────────────────────────┐
│ 模型    [系统默认模型 ▼]（所选即执行模型）  │
│ 用例范围 (•)全部 ( )勾选 [已选 5/12] 树形勾选 │
│ 执行环境 [staging ▼]（必填，回显计划绑定）  │
│ 步级动作上限 [50]（1–200）                │
│ 执行端提示：提交后由服务端按需启动执行器（灰字） │
│                        [取消] [开始执行]  │
└──────────────────────────────────────────┘
```

- 用例范围按 3.8 提交，树形勾选按文档分组并展示计划全部关联用例；每次打开（含停批后重发、已完成计划再发起）默认 `scope=all`，切到「自定义」时默认不勾选且不对任何执行状态的用例过滤或禁用，由用户自由勾选任意子集。提交携带 `precheck.snapshotRevision`；收到 1000011048 时重新预检并要求用户确认范围。
- 执行端提示：默认一行灰字「提交后由服务端按需启动一次性执行器」；`available=false`（`no_runner`）时该行改为红色「执行端编排服务不可用，请稍后重试或联系管理员」，`busy=true`（`runner_busy`）时改为「执行端并发已满，请稍后重试」，两种情况 [开始执行] 禁用，重新打开弹窗即重新预检。
- 提交成功 → 关弹窗 → 页头出现进行中批次条（进度通道，见 5.4）；弹窗不渲染独立阻断提示条，`blockType` 只决定表单可用性：`hard` 时禁用表单与 [开始执行]（`plan_not_allowed`（已关闭 / 已阻塞）→ 入口不出现，`no_plan_cases` → 用户关闭弹窗后先同步用例）；`correctable` 时保留表单并按 `correctableActions` 提示需引导的控件（`environment_required` 在执行环境行提示先创建环境，`no_runner` / `runner_busy` 在执行端提示行显示原因），[开始执行] 由 `runnable` 决定。绕开预检提交由服务端以 1000011050 等拒绝；模型不可用时按 1000011044 处理，不再因图像能力阻断。
- 模型不可用（1000011044）时 Toast 提示并保留弹窗，刷新模型列表。
- 加载失败/提交失败消息提示；加载失败只在弹窗内给 [重试]，不设 [关闭]。

### 5.4 执行中呈现与执行详情

- **执行中**：复用现有 AI Task REST 接口呈现进度——任务详情 2s 轮询取终态、轨迹 `afterSeq` 游标轮询取 `status_change` / `detail.kind=ui_progress` 事件，显示「用例 3/12 · 新建工作空间 · 步骤 2/5 · 已 15 动作」（轮询周期 2 秒，端到端延迟另计，无「SSE 断连」状态；轮询失败保留上次值并自动续拉）；[取消] 走既有执行终止接口（3.6.4，二次确认）；批次条随任务状态流转（进行中 running / 已完成 closed / 已终止 aborted）。取消入口与发起一致，仅校验当前用户是否为当前项目成员，不新增 RBAC 权限码、不校验项目角色，按成员归属与业务状态呈现、不按权限码显隐。
- **执行详情**：复用任务详情页，`ui_execution` 类型渲染：
  - **轨迹列表**（按用例一张卡片的时间线，进入页面一次性加载当前执行全部轨迹，卡片内按 `(caseSort, seq)` 排序）：卡片头取 `caseTitle` 展示「用例 N · 用例标题」、该用例最后一条判定的四值徽标与轨迹条数，右侧 [展开 ▾ / 收起 ▴]，默认收起；卡片背景按判定取左深右浅渐变（通过浅绿 / 失败浅红 / 阻塞浅灰红 / 跳过浅灰），无判定但有失败节点时降级为浅红并提示「存在失败节点，未生成用例判定」，两者皆无则不着色；`phase=precondition` 行前插灰字分隔行「预置动作（直接执行）」；`kind=action` 行显示 `actionText` 自然语言动作，`action_failed` 红色标原因码中文映射并附可读观察摘要，`verdict` 行显示四值徽标与证据文字，`note` 行灰字；`action_failed` / `verdict` 行与观察摘要均可展开完整观察（元素表折叠），不展示 `observationDigest` 的机器摘要；截图引用经签名 URL 渲染缩略图点开大图；`evaluate` 的 `params` 源码等宽展示逐字可查；密码位置显示占位符原文。`actionText` 为空的存量行按同一规则由 `action` + `params` 降级推导。
  - **通用轨迹**（卡头左侧标题 + 条数，右侧 [展开轨迹 ▾ / 收起轨迹 ▴]，默认收起）：`ai_decision` 事件展开为「请求摘要 / 模型响应」两段；缺少 `rawRequest` / `rawResponse` 的历史事件改为展示「决策明细」（动作 + 参数），不再落「暂无原始数据」空态。
  - **批次汇总**：pass/fail/block/skipped 四色计数（取自任务 `result_meta`，`untested` 单列）。
  - **改判**：跳转计划详情既有执行记录入口（无新代码）。
- **状态分支**：轨迹 loading/空态（未产生轨迹）/加载失败消息；失败 / 终止时展示过程补充记录（`abort_meta`：中断阶段、已处理用例、已写记录清单、token 与成本消耗、原因），已写判定与轨迹保留；本能力不产生提案，不展示提案区；执行器异常或连接中断导致批次终止时提示「执行端异常中断，批次已终止，可再次执行」。
- **通知**：V1 不做批次完成 / 停批通知（既有完成通知规则以本批次为唯一例外），状态在页面可见。

### 5.5 计划详情页与列表改造

- 页头统计由「通过/失败/阻塞/待执行/共 N」扩为「通过/失败/阻塞/**跳过**/待执行/共 N」（消费 3.9 progress 新增字段）；节点图标五态（`skipped` 新增徽标样式）。
- 手动标记工具栏仍为四态按钮（不提供跳过）；服务端 3.9 双保险拒绝。
- 列表与详情的 `environment` 列改渲染 `environmentName`（关联不上显示「已删除环境」）；未绑定时显示未绑定。
- 创建计划表单「执行环境」由自由文本改为**环境下拉**（数据源 `GET /api/project/ft-environments`，无环境时提示先建并给跳转）。

### 5.6 管理端「执行端编排」配置页

管理端 AI 配置中心新增「执行端编排」分组（`/admin/ai/runner`），交互与状态分支以 `docs/05-interaction-design/07-ai-capability/02-ai-admin-ui.md` 为单一事实源；接口见 3.11，字段与校验见 2.1.6。页面提供编排器选择（Docker / Kubernetes）、并发与时序清理参数、Runner 地址 / 镜像 / 资源限制、Docker（地址 / TLS / 仓库凭据）与 Kubernetes（命名空间 / 集群内 SA / kubeconfig / Job TTL）连接配置、签名密钥已生成状态、保存与连接测试；敏感字段只写不回显（已配置时显示「已配置（输入新值以替换）」占位），保存成功后即时生效。配置未完成或不可用时页面展示未配置 / 不可用状态与并发占用，AI 执行入口同步按 `no_runner` / 1000011042 处理。前端仅持 `*Configured` / `*Generated` 标记，不缓存任何明文密文。

## 6. 实施说明

### 6.1 权限与迁移说明

环境与项目级预置动作的查询 / 维护，以及 AI 执行前置查询、发起、进度、轨迹与终止，均仅校验当前用户是否为当前项目成员，不新增 RBAC 权限码、不校验项目角色；服务端按活动工作空间与项目上下文（C4）确认资源归属，任务详情与轨迹沿用 AI Task 任务归属可见性（AI 底座 3.6.3）。执行端编排配置页归属管理端 AI 配置中心，沿用免 RBAC 权限码校验（登录即可），全部保存与连接测试记审计，不新增权限点。前端功能测试侧栏「测试环境」入口、创建 / 保存 / 删除表单与计划详情 [🤖 AI 执行] 入口按成员归属与业务状态呈现，不按权限码显隐。迁移只涉及 6.2 的表结构、列注释与执行环境语义调整，不涉及权限点登记或菜单权限迁移。

### 6.2 数据库变更清单

判定回写升级使用 `server/src/main/resources/db/migration/V20261129000000__ui_verdict_writeback.sql`，在基础迁移之后、启用新版后端之前执行。`ui_verdict_review` 表为已移除的判定复核功能遗留表，结构随 `server/src/main/resources/db/migration/V20261206000000__ui_verdict_review.sql` 保留在建库基线中，应用不再读写、历史数据不清理。动作描述列升级使用 `server/src/main/resources/db/migration/V20261216000000__ui_action_log_action_text.sql`，在判定回写迁移之后执行。`execution_id` 与 `action_text` 均不回填，旧版后端仍可写入人工记录。添加可空列和创建索引需要表锁，存量大表应安排维护窗口并提前评估锁等待和扫描时长。仅在确认无需保留执行关联时才按迁移注释回滚；只移除索引和关联列，保留执行记录。

1. 新增 `ft_environment`、`ft_preset_actions`、`ui_action_log`、`ui_screenshot_cleanup`、`ai_runner_config`、`ai_runner_job` 六张表（2.1、2.3，含索引；`ui_verdict_review` 为历史遗留表保留在基线、应用不再读写）；移除旧 `ai_runner_instance` 实例表（开发库迁移清理，无业务数据）;
2. `ft_plan_execution_record` 加 `source` 列（2.2）；
3. `ai_task` 加 `abort_meta` 列（2.2），不设同计划运行中批次唯一索引；
4. `ui_action_log` 加 `action_text varchar(500)` 可空列与列注释（2.1.3，存量行不回填，前端降级推导）；
5. `ft_plan` 保留历史列 `environment varchar(200)` 原样，新增 `environment_id uuid` 与索引 `idx_ft_plan_environment_id`（2.2，存量历史值不改写、不回填）；
6. 更新 `schema.sql` 两处列注释（`result`、`last_result`）与新增表 / 新列 / 新索引；
7. **环境绑定**：计划环境通过 `environment_id` 绑定 `ft_environment`，不保留历史自由文本字段（2.2、3.9）；
8. **基线 + 版本化脚本双交付**（数据库规范 §5）：全量基线 `server/src/main/resources/db/schema.sql` 与版本化迁移目录 `server/src/main/resources/db/migration/` 同步维护；
   - 基线版本号：本期以 `V20261127000000__ai_ui_testing.sql` 作为迁移目录首个脚本，内容与基线增量一致；编排配置表、编排任务表与旧实例表清理由 `V20261222000000__ai_runner_job.sql` 承接；
   - 已有环境升级路径：存量库按版本号升序执行 `db/migration` 下全部脚本，执行记录表由框架迁移工具维护；新库直接以 `schema.sql` 初始化并登记基线版本为当前最大版本；
   - **版本比对口径**：新库全量建库结果与「上一版全量基线 + 本版全部增量脚本顺序执行」结果做结构与数据字典比对，两路必须一致；出现分叉以本版全量基线为准修正增量脚本，比对覆盖 `ft_plan`「保留历史列 + 新增列」两路一致、`ai_runner_config` 单例唯一索引两路一致；
   - CI 迁移测试：CI 增加「空库跑 `schema.sql` → 与「空库跑全量迁移脚本」结构比对一致」与「存量库升级后跑一遍本模块接口冒烟」两个检查项，任一处结构漂移即失败；
9. 回滚：按迁移脚本逆序执行对应回滚说明（`DROP` 新表含 `ai_runner_config` 与 `ai_runner_job` + `DROP COLUMN source` + `DROP COLUMN abort_meta` + `DROP COLUMN ui_action_log.action_text` + `DROP INDEX idx_ft_plan_environment_id` + `DROP COLUMN ft_plan.environment_id`），**历史列 `environment` 不删不改**，应用回退后旧值原样保留、不丢数据；新功能未上线即回滚、无业务数据损失；回滚不恢复旧 `ai_runner_instance` 表。

### 6.3 错误码与契约

- `ErrorCodeConstants` 登记 1000011031–1000011057（3.12，1000011053 已随判定复核移除注销），号段 1000011031–1000011060 已同步 `docs/04-detailed-design/02-project-module.md` 6.3 号段表。
- OpenAPI：新接口（3.1–3.8、3.10、3.11）与改造接口（3.9）均补注解与模型，`pnpm run contract:gen` 重新生成基线；前端类型由基线生成；`/api/ai/runner-config` 敏感字段标注 `writeOnly`、响应仅含 `*Configured` / `*Generated` 标记。删除本机执行端查询接口 `/api/ai/runner-instances/mine` 的契约与前端调用。
- 任务类型 `ui_execution` 与两提示词场景登记 AI 底座详设（单一事实源联动）；场景由处理器在模型调用时传入，执行行 `promptScene` 沿用任务类型；本类型判定不生成提案，失败 / 终止只写 `abort_meta` 过程补充记录，任务详情不展示提案区。

### 6.4 依赖与组件

- 服务端新增依赖：Docker Engine API 客户端（如 `docker-java`）与 Kubernetes 官方 Java 客户端（`client-java`），用于 `RunnerOrchestrator` 的 Docker / Kubernetes 双实现；依赖引入为过会项且已批准，不引入 Rancher 专用 SDK（Kubernetes 接入为集群内 ServiceAccount 优先、kubeconfig 兜底，不直接调用 Rancher API）。其余复用 Spring AI 门面、任务引擎、文件域。
- 新增独立组件 `runner/`（Playwright）与执行器镜像（`runner/Dockerfile`），见 `docs/04-detailed-design/09-runner/02-runner-core.md` 6.1；M1 过会项。
- 前端无新依赖（表单化步骤编辑器与执行端编排配置页用 Element Plus 组件拼装）；桌面版壳与 `electron` / `electron-builder` 依赖移除。
- 编排配置（零配置文件）：删除 `RunnerProperties` 与全部 `robotest.runner.*` 读取，配置全部由 `ai_runner_config` 数据库表承载，经管理端「执行端编排」配置页维护；新增 `AiRunnerConfigController`、`AiRunnerConfigAdminService`、`AiRunnerConfigService`（短 TTL 缓存 + 写后失效），Docker / Kubernetes 凭据与签名私钥加密入库、只写不回显、不落日志；Runner 进程启动参数由编排器按数据库配置注入，Runner 自身不读数据库。

### 6.5 开发批次建议

数据与环境管理（2.1、3.1–3.6、5.1–5.2）→ 管理端执行端编排配置（2.1.6、3.11、加密存储与连接测试、前端配置页）→ 任务接入与主循环（3.7–3.8、4.1–4.6）→ 执行端编排（`RunnerOrchestrator` Docker / Kubernetes 双实现与资源清理，读取数据库配置）→ 轨迹与统计改造（3.9–3.10、5.3–5.5）→ Runner 联调（协议 3 与 Runner 分册）。每批以对应接口的契约测试锁定行为。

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
| V1.0 | 2026-12-16 | 发起前置计划状态放开已完成：`new` / `in_progress` / `completed` 均可发起，已完成计划发起即回退为 `in_progress` 并记录 `PLAN_STARTED`；已关闭 / 已阻塞仍为 `plan_not_allowed`；再次发起默认仅重跑未执行 + 阻塞，已执行用例可手选重跑（3.7、3.8、5.3）。 |
| V1.0 | 2026-12-16 | 执行轨迹改为按用例一张卡片：默认收起、卡头展示判定徽标与轨迹条数、右侧展开 / 收起，卡片背景按判定取左深右浅渐变（无判定降级为存在失败节点）；预置动作改为卡内分隔行（5.4）。 |
| V1.0 | 2026-12-16 | 移除判定复核：删除 2.1.6、3.10.1 与抽样登记，错误码 1000011053 注销，执行详情不再渲染复核区；`ui_verdict_review` 表与迁移保留在基线中，应用不再读写（2.1、3.11、4.3、5.4、6.2）。 |
| V1.0 | 2026-12-17 | `action-logs` 取消分页参数，一次性返回该执行全部轨迹，执行详情不再提供「加载更多」（2.1、3.10、5.4）。 |
| V1.0 | 2026-12-16 | 取消零候选阻断：默认重发候选为零不再产生 `no_candidate`、不再提示手选，仅影响「自定义」下的预勾选（3.7）。 |
| V1.0 | 2026-12-16 | 用例范围「所选」更名为「自定义」；步级动作上限与批次上限改普通文本输入，留空或非数字取默认（5.3）。 |
| V1.0 | 2026-12-16 | 发起弹窗移除独立阻断提示条及其 [重试] / [查看进行中批次] / [去同步用例] / [去创建环境] / [关闭] 按钮，阻断改为表单禁用与执行环境行 / 执行端提示行就地提示（3.7、5.3）。 |
| V1.0 | 2026-12-16 | 预检失败提示条只保留 [重试]，移除 [关闭]，退出用右上角 × 或 [取消]（5.3）。 |
| V1.0 | 2026-12-17 | 批次动作数 / token / 成本上限改为按本次实际执行用例数动态计算（动作 `min(2000, max(500, 用例数 × 100))`，token / 成本同步缩放），请求值只允许下调；precheck `params` 补 `batchTokenLimitMax` / `batchCostLimitMax` 与 `budgetFormula`，前端按勾选数重算（3.7、3.8、3.10、4.6、5.3）。 |
| V1.0 | 2026-12-17 | 移除批次级总量限制：precheck `params` 与提交入参不再包含批次动作 / token / 成本字段，批次总时长 4 小时与连续 3 条阻塞停批取消；通用预算对 `ui_execution` 签发空快照，批次只受步级动作上限约束（3.7、3.8、3.10、4.2、4.6、5.3）。 |
| V1.0 | 2026-12-18 | 执行 JS 与决策止损加固：`evaluate` 源码在下发前新增服务端内容护栏（`localStorage` / `sessionStorage` / `document.cookie` / `indexedDB` / `caches` 命中即整条拒收、该用例判阻塞 `evaluate_forbidden`）；决策输出契约新增互斥的主动阻塞 `{"block":true,"reason":"..."}`（判阻塞 `model_blocked`，不耗动作预算）；`caseSort` 明确为进入用例循环前按冻结快照排序重编号的 1..N，进度、`ui_action_log` 与前端标签同源不再 `+1`；用例因阻塞信号中止时补写一条 `result=block` 的执行记录（2.1、4.2、4.3、4.5）。 |
| V1.0 | 2026-12-22 | 执行端改为按需编排一次性 Runner：新增 `ai_runner_job` 编排任务表替换 `ai_runner_instance` 实例注册表，`RunnerOrchestrator` 统一抽象（Docker 容器 / Kubernetes Job，配置切换，SA 优先、kubeconfig 兜底）；提交事务创建编排任务并异步编排，有界等待 `session.ready`，终态销毁资源与孤儿清扫；握手改为一次性任务令牌，移除常驻注册、分派与实例池；截图上传改用会话内短时上传凭据并归 `uploader_id` 任务提交人；precheck `runner` 快照改为编排器可用性与并发容量，错误码补充 1000011055；删除桌面版双形态与 `/api/ai/runner-instances/mine`，删除 `desktop/` 与 Electron 依赖，服务端新增 Docker / Kubernetes 客户端依赖（1.2、1.3、2.1.4、2.3、2.4、3.7、3.8、3.10、3.11、4.1、4.2、4.6、5.1、5.3、5.4、6.2–6.5）。 |
| V1.0 | 2026-12-22 | 执行端编排配置改为数据库读取并新增管理端「执行端编排」配置页：新增单例表 `ai_runner_config`（编排器、并发与时序清理、通道帧上限与 Origin 白名单、Runner 地址 / 镜像 / 资源、Docker 连接 / TLS / 仓库凭据、Kubernetes 命名空间 / SA / kubeconfig / Job TTL、任务令牌与上传凭据签名私钥），敏感字段与签名私钥加密入库、只写不回显、不落日志；新增 `GET/PUT /api/ai/runner-config` 与连接测试接口（3.11），错误码补充 1000011056 / 1000011057；运行时由 `AiRunnerConfigService` 读取数据库最新配置并删除 `RunnerProperties` 与全部 `robotest.runner.*` 读取，配置缺失或不完整 fail-closed（1000011042）；同步 2.1.4、2.3、2.4、3.7、3.8、3.12、4.1、5.6、6.1–6.5。 |
| V1.0 | 2026-12-22 | 放开同计划重复发起与用例状态过滤：移除 `duplicate_running` 阻断、1000011043 触发与 `uk_ai_task_ui_running_plan` 唯一索引，允许同一计划并发多个独立批次；precheck 移除 `candidateCount` / `actionOutcomeUnknown` / `progress.runningTaskId`，`cases` 返回全部关联用例且不按状态过滤或预勾选；停批后重发与已完成计划再发起默认 `scope=all`，`selected` 不按 `lastResult` 或动作结果未知状态限制（1.3、2.2、3.7、3.8、3.11、4.1、5.3、5.4、6.2）。 |
| V1.0 | 2026-12-23 | `ui_execution` 批次终止后支持在任务详情 / 任务中心直接「再次执行」：复用原任务输入按当前计划快照重新校验并重新冻结、创建新执行与编排任务、拉起一次性 Runner，不跳回计划详情；同步 3.8、5.4 与关联交互文档。 |
| V1.0 | 2026-12-23 | 主动阻塞在轨迹可见：模型主动阻塞及其他 `CaseBlockSignal` 阻塞（`model_blocked` / `step_action_limit` / `invalid_action_params` / `evaluate_forbidden` / `missing_expectation` / `decision_parse_failed`）除写 `result=block` 执行记录外，追加一条 `kind=verdict`（`params.verdict=block`、`params.reason` 含原因码与模型原因、不引用观察证据）的 `ui_action_log` 判定轨迹行，执行轨迹卡片据此显示「阻塞」徽标与原因而非「未判定」；模型原因截断上限与 `ai_decision` 对齐为 200 字符（4.2、4.3、5.4）。 |
| V1.0 | 2026-12-23 | 终止原因真实化：UI 执行批次因模型调用 / 运行时异常终止时，`ai_task_execution.terminate_msg` 记录经 `AiFailureReason` 脱敏后的真实失败原因（如模型流式 `Connection reset`、DNS 解析失败），不以笼统「UI 执行处理器异常」代替；`abort_meta.reason` 区分 `model_call_failed` / `execution_error`（4.2）。 |
