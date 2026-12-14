-- 文件管理切换 presigned 直连上传（文件管理详设 2.1 / 2.2）：
-- 文件生命周期由「创建即完成」改为「意向 → 上传 → 确认」，file_size 改为确认后回填。
-- 存量行均为已完成的旧流程数据，按 file_size 非空回填 status = ready；其余新增列保持 NULL。
-- 重复执行安全：列/索引均带 IF NOT EXISTS，回填只命中原先仍为 pending 且 file_size 非空的行。

ALTER TABLE file_resource ALTER COLUMN file_size DROP NOT NULL;
ALTER TABLE file_resource ADD COLUMN IF NOT EXISTS declared_size bigint NULL;
ALTER TABLE file_resource ADD COLUMN IF NOT EXISTS status varchar(20) NOT NULL DEFAULT 'pending';
ALTER TABLE file_resource ADD COLUMN IF NOT EXISTS upload_id varchar(200) NULL;
ALTER TABLE file_resource ADD COLUMN IF NOT EXISTS part_size int NULL;
ALTER TABLE file_resource ADD COLUMN IF NOT EXISTS part_count int NULL;
ALTER TABLE file_resource ADD COLUMN IF NOT EXISTS error_msg varchar(500) NULL;

UPDATE file_resource
SET status = 'ready'
WHERE file_size IS NOT NULL
  AND status = 'pending';

CREATE UNIQUE INDEX IF NOT EXISTS uk_file_resource_object_key ON file_resource (object_key);
CREATE INDEX IF NOT EXISTS idx_file_resource_status_created ON file_resource (status, created_at);

COMMENT ON TABLE file_resource IS '泛化附件资源：不挂工作空间/项目，使用方以 ID 或稳定内容引用关联（文件管理详设 2.1）';
COMMENT ON COLUMN file_resource.file_size IS '确认完成后的实际字节数；pending / uploading / failed 可为空';
COMMENT ON COLUMN file_resource.declared_size IS '创建上传意向时客户端声明的字节数，用于上限与分片规划';
COMMENT ON COLUMN file_resource.status IS '上传生命周期：pending / uploading / ready / failed（见 2.2）';
COMMENT ON COLUMN file_resource.upload_id IS 'S3 Multipart Upload 标识；仅分片上传使用';
COMMENT ON COLUMN file_resource.error_msg IS 'failed 状态的失败原因摘要，供管理页排查';

-- 回滚说明（只在确认无需保留直传结构、且已确认无 pending / uploading 行时逆序执行）
-- DROP INDEX idx_file_resource_status_created;
-- DROP INDEX uk_file_resource_object_key;
-- ALTER TABLE file_resource DROP COLUMN error_msg;
-- ALTER TABLE file_resource DROP COLUMN part_count;
-- ALTER TABLE file_resource DROP COLUMN part_size;
-- ALTER TABLE file_resource DROP COLUMN upload_id;
-- ALTER TABLE file_resource DROP COLUMN status;
-- ALTER TABLE file_resource DROP COLUMN declared_size;
-- ALTER TABLE file_resource ALTER COLUMN file_size SET NOT NULL;
