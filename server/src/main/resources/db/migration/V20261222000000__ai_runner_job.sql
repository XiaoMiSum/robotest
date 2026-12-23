-- AI UI 执行端按需编排与数据库编排配置增量迁移
-- 基线版本：V20261222000000；PostgreSQL 14+；开发库迁移清理旧实例表（无业务数据）。
-- 全量基线：db/schema.sql（新库直接初始化）；本脚本供存量库按版本升序执行。

DROP INDEX IF EXISTS uk_ai_task_ui_running_plan;

DROP TABLE IF EXISTS ai_runner_instance;

CREATE TABLE ai_runner_config (
    id                                      uuid PRIMARY KEY,
    orchestrator                            varchar(20) NOT NULL DEFAULT 'docker',
    max_concurrent                          int NOT NULL DEFAULT 4,
    ready_timeout_seconds                   int NOT NULL DEFAULT 60,
    session_start_timeout_seconds           int NOT NULL DEFAULT 10,
    heartbeat_interval_seconds              int NOT NULL DEFAULT 15,
    heartbeat_timeout_seconds               int NOT NULL DEFAULT 60,
    lease_seconds                           int NOT NULL DEFAULT 120,
    sweep_interval_seconds                  int NOT NULL DEFAULT 15,
    orphan_grace_seconds                    int NOT NULL DEFAULT 600,
    max_frame_bytes                         int NOT NULL DEFAULT 524288,
    task_token_ttl_seconds                  int NOT NULL DEFAULT 300,
    upload_credential_ttl_seconds           int NOT NULL DEFAULT 600,
    token_issuer                            varchar(200) NOT NULL DEFAULT 'robotest',
    allowed_origins                         varchar(500) NULL,
    runner_ws_url                           varchar(500) NOT NULL,
    runner_api_base_url                     varchar(500) NOT NULL,
    runner_image                            varchar(500) NOT NULL,
    cpu_limit                               numeric(6,2) NOT NULL DEFAULT 1.00,
    memory_limit_mb                         int NOT NULL DEFAULT 1024,
    pids_limit                              int NOT NULL DEFAULT 256,
    docker_host                             varchar(500) NULL,
    docker_tls_enabled                      boolean NOT NULL DEFAULT FALSE,
    docker_tls_ca_encrypted                 text NULL,
    docker_tls_cert_encrypted               text NULL,
    docker_tls_key_encrypted                text NULL,
    docker_registry_url                     varchar(255) NULL,
    docker_registry_username                varchar(200) NULL,
    docker_registry_password_encrypted      text NULL,
    k8s_namespace                           varchar(100) NULL,
    k8s_use_in_cluster_sa                   boolean NOT NULL DEFAULT TRUE,
    k8s_kubeconfig_encrypted                text NULL,
    k8s_job_ttl_seconds                     int NOT NULL DEFAULT 3600,
    task_token_private_key_encrypted        text NULL,
    upload_credential_private_key_encrypted text NULL,
    updated_by                              uuid NULL,
    created_at                              timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at                              timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted                              boolean NOT NULL DEFAULT FALSE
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

-- 回滚说明（新功能未上线前回滚，无业务数据损失；回滚不恢复旧 ai_runner_instance 实例表）：
-- DROP TABLE ai_runner_job;
-- DROP TABLE ai_runner_config;
-- CREATE UNIQUE INDEX uk_ai_task_ui_running_plan ON ai_task (project_id, (input->>'planId'))
--     WHERE type = 'ui_execution' AND status = 'running' AND is_deleted = FALSE;
