-- AI 判定人工抽样复核（详设 2.1.6、3.10.1、4.3）：批次进入 closed / aborted 时，
-- 从本批次 source='ai' 的执行记录中抽取不低于 10%（至少 1 条）登记待复核行；
-- 复核结论只留痕，不覆盖 AI 判定、执行记录与快照状态。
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

-- 回滚说明（只在确认无需保留判定复核记录时执行）
-- DROP TABLE ui_verdict_review;
