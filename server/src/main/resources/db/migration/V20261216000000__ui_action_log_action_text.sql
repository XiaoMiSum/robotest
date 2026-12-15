-- 轨迹可读化（详设 2.1.3、4.5）：动作写回时生成自然语言描述（动作 + 目标元素 + 写入内容），
-- 供轨迹行直接展示；存量行不回填，前端按同一规则由 action + params 降级推导。
ALTER TABLE ui_action_log ADD COLUMN action_text varchar(500) NULL;
COMMENT ON COLUMN ui_action_log.action_text IS '动作的自然语言描述，轨迹行直接展示；目标元素取动作前观察的元素表';

-- 回滚说明（只在确认无需保留动作描述时执行，观察与判定证据不受影响）
-- ALTER TABLE ui_action_log DROP COLUMN action_text;
