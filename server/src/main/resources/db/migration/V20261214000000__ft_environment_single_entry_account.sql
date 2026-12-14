-- 测试环境入口 / 账号由数组收敛为单条：新增 entry_url 与 account，回填首条后删除旧列。
-- 入口名称与账号别名不再保留；历史首条中的 name / alias 在回填时剔除。
-- 新库由 schema.sql / 基础脚本直接创建新结构，本脚本只对按旧结构初始化过的存量库生效，
-- 因此使用 IF EXISTS / 条件回填，重复执行安全。

ALTER TABLE ft_environment ADD COLUMN IF NOT EXISTS entry_url text NULL;
ALTER TABLE ft_environment ADD COLUMN IF NOT EXISTS account jsonb NULL;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = current_schema()
          AND table_name = 'ft_environment' AND column_name = 'entry_urls'
    ) THEN
        UPDATE ft_environment
        SET entry_url = CASE
                WHEN jsonb_typeof(entry_urls) = 'array' AND jsonb_array_length(entry_urls) > 0
                    THEN entry_urls->0->>'url'
                ELSE NULL
            END,
            account = CASE
                WHEN jsonb_typeof(accounts) = 'array' AND jsonb_array_length(accounts) > 0
                    THEN (accounts->0) - 'alias'
                ELSE NULL
            END;
    END IF;
END $$;

ALTER TABLE ft_environment DROP COLUMN IF EXISTS entry_urls;
ALTER TABLE ft_environment DROP COLUMN IF EXISTS accounts;

COMMENT ON COLUMN ft_environment.entry_url IS '被测系统唯一入口 URL；执行导航起点';
COMMENT ON COLUMN ft_environment.account IS '唯一测试账号，password 为密文，接口永不明文回显';
