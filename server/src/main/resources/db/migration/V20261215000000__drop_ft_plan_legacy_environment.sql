-- 移除测试计划历史环境文本列：环境统一使用 environment_id 绑定，不再保留 legacy 文本。
ALTER TABLE ft_plan DROP COLUMN IF EXISTS environment;
