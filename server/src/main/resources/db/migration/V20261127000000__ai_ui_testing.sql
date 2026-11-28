-- AI UI 执行与功能测试环境管理增量迁移（上一版全量基线 → 当前全量基线）
-- 基线版本：V20261127000000；PostgreSQL 14+；历史数据不回填、不自动匹配。
-- 全量基线：db/schema.sql（新库直接初始化）；本脚本供存量库按版本升序执行。

-- ============================================================
-- 既有表改造
-- ============================================================

ALTER TABLE ft_plan ADD COLUMN environment_id uuid NULL;
CREATE INDEX idx_ft_plan_environment_id ON ft_plan (environment_id);
COMMENT ON COLUMN ft_plan.environment_id IS '绑定的功能测试环境 ID（逻辑外键 → ft_environment.id）；历史文本列 environment 保留只读展示，不自动匹配';

ALTER TABLE ft_plan_execution_record ADD COLUMN source varchar(10) NOT NULL DEFAULT 'manual';
COMMENT ON COLUMN ft_plan_execution_record.source IS '执行记录来源：manual/ai；既有行默认 manual，无回填脚本';
COMMENT ON COLUMN ft_plan_execution_record.result IS '执行结果：pass/fail/block/untested/skipped';
COMMENT ON COLUMN ft_plan_node_snapshot.last_result IS '最新执行结果：pass/fail/block/untested/skipped';

ALTER TABLE ai_task ADD COLUMN abort_meta jsonb NULL;
CREATE UNIQUE INDEX uk_ai_task_ui_running_plan ON ai_task (project_id, (input->>'planId'))
    WHERE type = 'ui_execution' AND status = 'running' AND is_deleted = FALSE;
COMMENT ON COLUMN ai_task.abort_meta IS 'UI 执行失败 / 终止的过程补充记录，含 unknownCaseIds；不复用 result_meta';

-- ============================================================
-- 新增表
-- ============================================================

CREATE TABLE ft_environment (
    id              uuid PRIMARY KEY,
    project_id      uuid NOT NULL,
    name            varchar(100) NOT NULL,
    description     varchar(500) NULL,
    is_default      boolean NOT NULL DEFAULT FALSE,
    entry_urls      jsonb NOT NULL DEFAULT '[]',
    accounts        jsonb NOT NULL DEFAULT '[]',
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
COMMENT ON COLUMN ft_environment.accounts IS '账号列表，password 为密文，接口永不明文回显；alias 环境内唯一';
COMMENT ON COLUMN ft_environment.preset_mode IS '预置动作三态：inherit 继承项目默认 / override 自定义覆盖 / disabled 禁用';
COMMENT ON COLUMN ft_environment.initial_actions IS '环境级预置动作，仅 preset_mode=override 时生效';
COMMENT ON COLUMN ft_environment.exec_params IS '执行参数；allowEvaluate 默认 false（环境级显式开启），readOnly 默认 false';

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
COMMENT ON COLUMN ui_action_log.observation IS '完整观察，仅失败动作与验证阶段留存，用于审计与回放';
COMMENT ON COLUMN ui_action_log.screenshot_ref IS '文件域对象 key，非 file:// 或直链；访问经服务端签名';
COMMENT ON COLUMN ui_action_log.tokens_in IS '动作级用量明细，不参与 ai_task / ai_task_execution 汇总对账';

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
COMMENT ON TABLE ai_runner_instance IS 'AI 执行端实例注册表（cli 共享优先分派 / desktop-hosted 用户绑定兜底）';
COMMENT ON COLUMN ai_runner_instance.owner_id IS 'desktop-hosted 绑定用户；cli 为 NULL（任意用户可用）';
COMMENT ON COLUMN ai_runner_instance.current_task_id IS '当前占用批次；与 lease_expires_at 共同表达忙闲，空闲均为 NULL';
COMMENT ON COLUMN ai_runner_instance.capacity IS '并发容量；V1 固定 1，为后续多批次调度预留';

CREATE TABLE ai_runner_admission (
    id                 uuid PRIMARY KEY,
    runner_id          varchar(64) NOT NULL,
    environment_id     uuid NOT NULL,
    credential_alias   varchar(100) NOT NULL,
    trust_domain       varchar(100) NOT NULL,
    read_only_verified boolean NOT NULL DEFAULT FALSE,
    verified_by        uuid NOT NULL,
    verified_at        timestamp NOT NULL,
    expires_at         timestamp NULL,
    enabled            boolean NOT NULL DEFAULT TRUE,
    created_at         timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted         boolean NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX uk_ai_runner_admission_scope ON ai_runner_admission (runner_id, environment_id, credential_alias) WHERE is_deleted = FALSE;
CREATE INDEX idx_ai_runner_admission_dispatch ON ai_runner_admission (enabled, trust_domain) WHERE enabled = TRUE AND is_deleted = FALSE;
COMMENT ON TABLE ai_runner_admission IS '共享执行端只读准入登记（运维按环境 + 账号验收，服务端分派前校验）';
COMMENT ON COLUMN ai_runner_admission.read_only_verified IS '以目标系统真实只读账号的数据状态验收，不从页面表现推断';

-- ============================================================
-- 回滚说明（只在确认新功能未上线、无需保留 AI 执行数据时逆序执行）
-- DROP TABLE ai_runner_admission;
-- DROP TABLE ai_runner_instance;
-- DROP TABLE ui_action_log;
-- DROP TABLE ft_preset_actions;
-- DROP TABLE ft_environment;
-- DROP INDEX uk_ai_task_ui_running_plan;
-- ALTER TABLE ai_task DROP COLUMN abort_meta;
-- DROP INDEX idx_ft_plan_environment_id;
-- ALTER TABLE ft_plan DROP COLUMN environment_id;
-- ALTER TABLE ft_plan_execution_record DROP COLUMN source;
-- COMMENT ON COLUMN ft_plan_node_snapshot.last_result IS '最新执行结果：pass/fail/block/untested';
-- COMMENT ON COLUMN ft_plan_execution_record.result IS '执行结果：pass/fail/block/untested';
-- ft_plan.environment 历史列不删不改，回滚后旧值原样保留。
