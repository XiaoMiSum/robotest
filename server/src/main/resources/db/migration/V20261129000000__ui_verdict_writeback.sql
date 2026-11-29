ALTER TABLE ft_plan_execution_record ADD COLUMN execution_id uuid NULL;
COMMENT ON COLUMN ft_plan_execution_record.execution_id IS 'AI 批次执行实例 ID（逻辑关联 ai_task_execution.id）；人工及历史记录为空';
CREATE UNIQUE INDEX uk_ft_plan_execution_record_node_execution
    ON ft_plan_execution_record (snapshot_node_id, execution_id)
    WHERE is_deleted = FALSE AND execution_id IS NOT NULL;

-- 仅在确认无需保留执行关联时回滚；不删除执行记录。
-- DROP INDEX uk_ft_plan_execution_record_node_execution;
-- ALTER TABLE ft_plan_execution_record DROP COLUMN execution_id;
