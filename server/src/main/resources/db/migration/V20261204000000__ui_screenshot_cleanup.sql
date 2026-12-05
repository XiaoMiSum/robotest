-- AI 执行截图清理任务（详设 2.1.5、2.4）：批次进入 closed / aborted 时登记，
-- 按保留期删除对象；失败按指数退避重试 3 次后转 failed 等待人工介入。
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

-- 回滚说明（只在确认无需保留截图清理记录时执行）
-- DROP TABLE ui_screenshot_cleanup;
