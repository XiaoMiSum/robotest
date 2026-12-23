# 软件测试平台——文件管理模块详细设计

**文档版本**：V1.0
**日期**：2026-12-08
**状态**：起草中

---

## 1. 引言

### 1.1 编写目的

引入对象存储（SeaweedFS）与**泛化附件资源**（`file_resource`），建设文件管理模块，统一承载：

1. 需求导入源文件的存储与回看下载（需求管理详设 3.8 / SRS 来源附件）；
2. 需求详情（含图片）、缺陷正文（重现步骤贴图）等业务内容的图片引用；
3. 既有缺陷附件（`bug_attachment`，本地磁盘）及其下载/删除的迁移改造；
4. 文件治理页面（系统管理 → 文件管理）与 docker-compose 全家桶发行。

文件上传、预览与下载统一采用 **presigned 直连对象存储**：后端只签发上传凭证并落库，浏览器 / 执行端直传 S3；后端不再代理文件字节。`file_resource.status` 承载上传生命周期，`pending` / `uploading` 超时与无资源行对象由清理任务闭环回收。

### 1.2 背景与依据

- 实施计划「计划外独立任务登记——文件管理模块改造」（`docs/06-implementation-plan/02-ai-requirement-development-plan.md` §1.2）：
  引入对象存储、设计**不挂工作空间 / 项目**的泛化附件资源（使用方以访问 URL 关联）、以 docker-compose 全家桶发行；随 WP-2.0 实施。
- 需求侧已预留的引用字段：`requirement.source_file_id`、`requirement_split_record.source_file_id`（当前恒为 NULL，由本模块承载）。
- 缺陷附件现状：本地磁盘 `robotest.upload.dir`（默认 `./uploads/bug`）+ `bug_attachment.storage_path` 相对路径，须迁移至对象存储。
- 安全规范（`docs/00-spec/40-security/01-security.md`）：文件类型不得仅按扩展名判断，须文件头内容嗅探；附件下载必须重新校验。
- 数据规范（`docs/00-spec/20-contracts/02-database.md`）：C5（全字段、逻辑删除、UUID 默认策略、无物理外键）、C9（索引）、§5 迁移规范（`schema.sql` 唯一事实源 + 存量库人工增量 SQL）。

### 1.3 术语

| 术语 | 含义 |
| ---- | ---- |
| 泛化附件资源 | `file_resource` 行，不挂工作空间 / 项目 / 任何业务实体，仅由使用方以 ID 或稳定内容引用关联 |
| objectKey | 对象存储 bucket 内的对象键，由服务端生成，不含任何用户可控路径成分 |
| 上传意向（upload intent） | 服务端创建 `file_resource`（`pending` / `uploading`）并签发 presigned 上传凭证，客户端据此直传 S3 |
| presigned URL | S3 服务端签名的临时地址，时效内可直连对象存储，过期失效；上传与读取分别签发 |
| 分片上传 | S3 Multipart Upload：大文件按固定分片并发直传，完成后由服务端合并并校验 |
| 稳定内容引用 | `/api/files/{id}/content`，仅作为正文内资源标识持久化，**不是 HTTP 接口**；渲染前必须换签为 presigned 预览地址 |
| pending / uploading | 上传意向已创建、尚未确认完成；`uploading` 表示分片上传已初始化 |
| ready | 对象已确认存在且通过大小 / 类型 / 文件头校验，可预览与下载 |
| failed | 确认或校验失败；对象已即时回收，行保留供管理页排查与人工删除 |

---

## 2. 数据设计

### 2.1 file_resource 表（泛化附件资源）

```sql
CREATE TABLE file_resource (
    id            UUID         PRIMARY KEY,
    object_key    VARCHAR(500) NOT NULL,
    file_name     VARCHAR(255) NOT NULL,
    content_type  VARCHAR(100) NULL,
    file_size     BIGINT       NULL,
    declared_size BIGINT       NULL,
    status        VARCHAR(20)  NOT NULL DEFAULT 'pending',
    upload_id     VARCHAR(200) NULL,
    part_size     INT          NULL,
    part_count    INT          NULL,
    error_msg     VARCHAR(500) NULL,
    uploader_id   UUID         NOT NULL,
    created_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted    BOOLEAN      NOT NULL DEFAULT FALSE
);

CREATE UNIQUE INDEX uk_file_resource_object_key ON file_resource (object_key);
CREATE INDEX idx_file_resource_uploader ON file_resource (uploader_id);
CREATE INDEX idx_file_resource_status_created ON file_resource (status, created_at);
CREATE INDEX idx_file_resource_created ON file_resource (created_at);

COMMENT ON TABLE file_resource IS '泛化附件资源：不挂工作空间/项目，使用方以 ID 或稳定内容引用关联（文件管理详设 2.1）';
COMMENT ON COLUMN file_resource.object_key IS '对象存储对象键（服务端生成 objects/{uuid}{ext}，不含用户可控路径）';
COMMENT ON COLUMN file_resource.file_size IS '确认完成后的实际字节数；pending / uploading / failed 可为空';
COMMENT ON COLUMN file_resource.declared_size IS '创建上传意向时客户端声明的字节数，用于上限与分片规划';
COMMENT ON COLUMN file_resource.status IS '上传生命周期：pending / uploading / ready / failed（见 2.2）';
COMMENT ON COLUMN file_resource.upload_id IS 'S3 Multipart Upload 标识；仅分片上传使用';
COMMENT ON COLUMN file_resource.error_msg IS 'failed 状态的失败原因摘要，供管理页排查';
COMMENT ON COLUMN file_resource.uploader_id IS '上传者（sys_user.id，逻辑外键）';
```

- **C5**：全字段齐备、UUID 主键走框架 `BaseUuidDO` 默认策略、`is_deleted` 逻辑删除、无物理外键。
- **刻意不含的字段**：`workspace_id` / `project_id` / `biz_type`——登记明确「不挂工作空间 / 项目」，业务归属由使用方自行维护（如 `bug_attachment.file_resource_id`）。
- **C9**：`object_key` 唯一（对象键由服务端生成、天然唯一）、`uploader_id`（上传者筛选）、`(status, created_at)`（待清理扫描）、`created_at`（列表排序），共 4 个。
- `file_size` 允许为空：上传意向阶段只有 `declared_size`，确认完成后回填实际大小；列表展示时 `ready` 取 `file_size`，其余状态取 `declared_size`。

### 2.2 状态机

```text
pending ──(单文件确认通过)──────────────────────────────► ready
   │
   ├──(分片意向创建)──► uploading ──(分片合并 + 校验通过)──► ready
   │                        │
   │                        ├──(客户端取消)──► 逻辑删除行
   │                        ├──(超时清理)────► 逻辑删除行
   │                        └──(确认/校验失败)──► failed
   │
   ├──(客户端取消)──────────► 逻辑删除行
   ├──(超时清理)────────────► 逻辑删除行
   └──(确认/校验失败)────────► failed
```

- **pending**：上传意向已创建；单文件直传进行中，分片上传尚未初始化。
- **uploading**：分片上传已创建 S3 Multipart Upload，等待客户端上传分片。
- **ready**：对象已存在且通过实际大小、扩展名白名单、文件头嗅探校验，可签发预览 / 下载地址。
- **failed**：确认或校验失败；对象已在失败时即时删除 / abort，行保留供管理页排查，由管理员删除，不参与自动清理。
- 状态更新使用部分更新（C11），只写 `status`、`file_size`、`content_type`、`upload_id`、`part_size`、`part_count`、`error_msg` 等实际变更列。

### 2.3 权限点与角色授权

`sys_permission` 新增（系统管理顶模块，编号顺延 a000…031–033）：

| code | 名称 | parent | scope |
| ---- | ---- | ---- | ---- |
| `file` | 文件管理 | NULL | global |
| `file:view` | 查看文件 | `file` | global |
| `file:delete` | 删除文件 | `file` | global |

系统管理员角色（`b0000000-0000-0000-0000-000000000001`）`permissions` JSONB 追加 `"file","file:view","file:delete"`。

- 管理页与列表/删除接口以 `@PreAuthorize("hasAnyAuthority('file:view' …)")` 收口（同 `AdminUserController` 模式）。
- 上传意向、分片签名、确认、取消、预览 / 下载换签为**登录即可**的通用能力，不设权限点；业务宿主权限由使用方接口把关（缺陷项目成员、需求项目成员、AI 任务归属）。

### 2.4 迁移与基线

| 载体 | 内容 |
| ---- | ---- |
| `server/src/main/resources/db/schema.sql` | 全量基线同步（新建库初始化，含 §2.1–2.3 全部 DDL、`storage_config`（§3.1）与种子，唯一事实源） |
| 存量库增量 SQL | 取本文 §2.1–2.3 的 DDL、§7.1 的存量行补列 SQL 与 `storage_config` 建表 SQL，按 runbook §10 手工执行：备份 → 执行 → 回滚方案核对 → 发应用（仓库不保留迁移脚本文件） |

部署顺序：**先执行 DDL，后发应用**（新列可空，反序会导致新代码读列失败）。存量 `file_resource` 行统一补为 `status = 'ready'`、`declared_size = file_size`。存量库升级时 `storage_config` 为空由 `StorageConfigBootstrapRunner` 用既有 `S3_*` 环境变量一次性初始化（§3.1），之后以数据库为准。

---

## 3. 存储设计（SeaweedFS 对象存储）

### 3.1 依赖与配置

- 引擎：**SeaweedFS**（S3 兼容对象存储，Apache-2.0，活跃维护）——MinIO 社区版已停止维护（CE 镜像停发、GitHub 仓库归档，
  官方镜像不可再获取），且 `seaweedfs/seaweedfs` 新官方镜像命名空间在 Docker Hub 尚未就绪，发行镜像固定为其官方发布仓库
  `chrislusf/seaweedfs` 的版本标签（§8.1）。
- 客户端：**`io.minio:minio` SDK**（经讨论引入的外部依赖，登记于实施计划 §2.5）作为 **S3 协议客户端**使用；
  服务端对象操作（stat / 读取文件头 / 删除 / 分片合并 / abort / presigned 签名）全部经 SDK 标准 S3 操作，不自实现对象存储 HTTP 调用，引擎可在任意 S3 兼容服务间切换。
- 配置项（数据库单例表 `storage_config`，由管理端「存储配置」页维护，运行时不读配置文件或环境变量；Secret Key 仅存 AES-256-GCM 密文，只写不回显）：

| 配置 | 默认值 | 说明 |
| ---- | ---- | ---- |
| `endpoint` | `http://localhost:9000` | S3 API 地址（服务端访问，compose 内为 `http://seaweed:9000`） |
| `public_endpoint` | 空 = 同 `endpoint` | presigned 签名地址（浏览器 / 执行端 Runner 可达；容器内 Runner 须能访问，如 `http://host.docker.internal:9000`） |
| `access_key` | `robotest` | dev 默认值；prod 显式配置 |
| `secret_key_encrypted` | —（首次必填） | Secret Key 密文；禁止真实凭据入库 |
| `bucket` | `robotest` | 对象桶 |
| `presign_ttl_seconds` | `900`（15 分钟） | presigned 上传 / 预览 / 下载地址时效 |

- 模块级大小与分片阈值（2GB / 20MB / 8MB）为代码常量，见 §5.2；`pending` / `uploading` 超时回收时长走 `robotest.file.pending-ttl-hours`（§5.3）；浏览器直连 CORS 白名单由 SeaweedFS 启动参数 `S3_ALLOWED_ORIGINS` 控制（§8.1）。
- 首次部署：`storage_config` 为空时由 `StorageConfigBootstrapRunner` 用既有 `S3_*` 环境变量一次性初始化（幂等），之后以数据库为准；SeaweedFS 进程凭据仍经根 `.env` 的 `AWS_ACCESS_KEY_ID` / `AWS_SECRET_ACCESS_KEY` 注入（compose 映射，§8.1）。

### 3.2 对象键与桶保证

- 对象键：`objects/{uuid}{ext}`——`uuid` 为服务端生成，`ext` 取自原始文件名扩展名（白名单校验后小写；无扩展名则省略）。
  文件名原样存 `file_name` 列，**永不进入对象键**（防路径注入）。
- bucket 懒确保：首次存储操作时 `bucketExists → createBucket`（单次标记），失败抛 `FILE_UPLOAD_FAILED`；
  不在应用启动期强依赖对象存储（本地开发未起 SeaweedFS 时应用可正常启动，仅文件能力不可用）。
- 桶保持私有：不配置匿名读写；上传 / 预览 / 下载全部经短时效 presigned URL。

### 3.3 上传模型（直连对象存储）

| 模式 | 触发 | 流程 |
| ---- | ---- | ---- |
| 单文件直传 | `declared_size ≤ multipart-threshold-bytes` | 创建意向 → 返回一次 PUT 的 presigned URL → 客户端直传 → 调确认接口 → 服务端 stat + 文件头校验 → `ready` |
| 分片直传 | `declared_size > multipart-threshold-bytes` | 创建意向时服务端 `createMultipartUpload` → `uploading`；客户端按 `partSize` 切片，按批取分片 presigned URL 直传 → 调确认接口提交分片 ETag 列表 → 服务端 `completeMultipartUpload` + stat + 文件头校验 → `ready` |

- 分片规划：`partCount = ceil(declaredSize / partSize)`，最多 10000 片；当前 2GB 上限下最多 256 片。
- 分片 URL 时效 15 分钟；长传可重新调用分片签名接口续签，`uploadId` 不变。
- 客户端取消或超时：服务端 abort 分片并删除已上传对象；`failed` 对象在确认失败时即时回收。

### 3.4 访问模型（presigned 直连）

| 通道 | 用途 | 约束 |
| ---- | ---- | ---- |
| presigned GET（`preview-url`） | 详情页 `<img>`、内嵌预览、新标签页预览 | 登录换签、15 分钟时效、`response-content-disposition=inline`、服务端归一化安全 `Content-Type` |
| presigned GET（`download-url`） | 下载按钮、回看原文 | 登录换签、15 分钟时效、`response-content-disposition=attachment; filename*=UTF-8''…` |
| 稳定内容引用 `/api/files/{id}/content` | 业务正文内持久化（Markdown 图片等） | **不是 HTTP 接口**；渲染前由前端换签为 presigned 预览地址，presigned 地址不入库 |
| 分片 presigned PUT | 大文件分片直传 | 登录签发、绑定 `uploadId` + `partNumber`、15 分钟时效 |
| 单文件 presigned PUT | 小文件直传 | 登录签发、对象键服务端生成、15 分钟时效 |

**使用方关联约定**：

- 结构化引用存 `file_resource.id`（`source_file_id` / `file_resource_id` / `screenshot_ref`）；
- 内容内嵌（Markdown 图片等）存**稳定内容引用** `/api/files/{id}/content`；历史正文中的 `/api/files/{id}/download` 在读取 / 渲染边界归一化为 `/content`，不批量改写历史数据；
- **禁止**把 presigned 签名 URL 持久化进任何业务内容（过期即裂图）。

---

## 4. 接口设计

统一响应 `Result`（`docs/00-spec/20-contracts/01-api.md`）；本模块**不含任何工作空间 / 项目上下文头**（C4：无上下文可传）。

### 4.1 接口总表

| 方法 | 路径 | 说明 | 鉴权 |
| ---- | ---- | ---- | ---- |
| POST | `/api/files/upload-intents` | 创建上传意向并签发上传凭证 | 登录 |
| POST | `/api/files/{id}/multipart/part-urls` | 批量签发分片上传地址 | 登录（上传者本人） |
| POST | `/api/files/{id}/complete` | 确认上传完成并校验对象 | 登录（上传者本人） |
| POST | `/api/files/{id}/abort` | 客户端取消上传 | 登录（上传者本人） |
| GET | `/api/files/{id}/preview-url` | 换取预览 presigned URL | 登录 |
| GET | `/api/files/{id}/download-url` | 换取下载 presigned URL | 登录 |
| GET | `/api/files` | 分页列表（`pageNo/pageSize/fileName/status`） | `file:view` |
| DELETE | `/api/files/{id}` | 删除（abort 未完成上传 + 删对象 + 逻辑删行） | `file:delete` |

旧的服务端中转接口 `POST /api/files`（multipart）与 `GET /api/files/{id}/download` **删除**，不保留兼容通道。

### 4.2 创建上传意向

`POST /api/files/upload-intents`

```json
{
  "fileName": "SRS-登录模块.md",
  "contentType": "text/markdown",
  "fileSize": 18432000,
  "purpose": "requirement-import"
}
```

| 字段 | 说明 |
| ---- | ---- |
| `fileName` | 原始文件名，仅存库，不进对象键 |
| `contentType` | 客户端声明类型，可空；服务端确认后按白名单归一化 |
| `fileSize` | 声明字节数，用于上限与分片规划 |
| `purpose` | 用途：`generic` / `markdown-image` / `bug-attachment` / `requirement-import` / `runner-screenshot`，决定白名单与上限（§5.2） |

响应（单文件）：

```json
{
  "fileId": "7f3a…",
  "fileName": "SRS-登录模块.md",
  "status": "pending",
  "uploadMode": "single",
  "uploadUrl": "http://localhost:9000/robotest/objects/…?X-Amz-…",
  "expiresIn": 900
}
```

响应（分片）：

```json
{
  "fileId": "7f3a…",
  "fileName": "大文件.zip",
  "status": "uploading",
  "uploadMode": "multipart",
  "uploadId": "…",
  "partSize": 8388608,
  "partCount": 3,
  "expiresIn": 900
}
```

- 服务端生成 `fileId` 与 `objectKey`，插入 `file_resource`；单文件为 `pending`，分片为 `uploading`（已创建 Multipart Upload）。
- 分片模式不一次性返回全部分片 URL，避免大响应；改用 §4.3 批量签发。
- 意向创建失败（对象存储不可用 / 分片创建失败）抛 `FILE_UPLOAD_FAILED`，不留下不可用行。

### 4.3 批量签发分片地址

`POST /api/files/{id}/multipart/part-urls`

```json
{ "partNumbers": [1, 2, 3] }
```

响应：

```json
{
  "parts": [
    { "partNumber": 1, "url": "http://localhost:9000/…&partNumber=1&uploadId=…" },
    { "partNumber": 2, "url": "http://localhost:9000/…&partNumber=2&uploadId=…" }
  ],
  "expiresIn": 900
}
```

- 仅上传者本人、`uploadMode=multipart`、状态 `uploading` 可调用；单次最多 100 个分片号。
- 分片号必须在 `1..partCount` 内，否则 `FILE_MULTIPART_INVALID`。
- 上传地址绑定 `uploadId` + `partNumber`，不包含任何用户可控对象键。

### 4.4 确认上传完成

`POST /api/files/{id}/complete`

单文件请求体为空对象；分片请求体：

```json
{
  "parts": [
    { "partNumber": 1, "etag": "\"9b2cf5…\"" },
    { "partNumber": 2, "etag": "\"4d8a12…\"" },
    { "partNumber": 3, "etag": "\"7c1e90…\"" }
  ]
}
```

处理顺序：

1. 校验上传者、状态（`pending` 单文件 / `uploading` 分片）；
2. 分片：`completeMultipartUpload` 合并对象；单文件：跳过；
3. `statObject` 读取实际大小与内容类型；
4. 实际大小 > 0、≤ 用途上限；扩展名白名单；读取前 512 字节做文件头嗅探；
5. 通过后写入 `file_size`、归一化 `content_type`，`status = ready`，清空 `upload_id / part_size / part_count`；
6. 返回资源信息 + 预览 / 下载 presigned URL。

响应：

```json
{
  "id": "7f3a…",
  "fileName": "SRS-登录模块.md",
  "fileSize": 18432,
  "contentType": "text/markdown",
  "status": "ready",
  "contentPath": "/api/files/7f3a…/content",
  "previewUrl": "http://localhost:9000/robotest/objects/…?X-Amz-…",
  "downloadUrl": "http://localhost:9000/robotest/objects/…?X-Amz-…",
  "expiresIn": 900,
  "createdAt": "2026-12-07T12:00:00Z"
}
```

- 校验或合并失败：abort 分片 / 删除已上传对象，`status = failed` + `error_msg`，抛对应错误码；对象不残留。
- 确认接口幂等：`ready` 再次调用直接返回当前资源信息；`failed` 拒绝（`FILE_STATUS_NOT_ALLOWED`）。

### 4.5 取消上传

`POST /api/files/{id}/abort`

- 仅上传者本人、`pending` / `uploading` 可调用；abort 分片、删除已上传对象、逻辑删除行。
- `ready` / `failed` 拒绝（`FILE_STATUS_NOT_ALLOWED`）。

### 4.6 预览与下载换签

`GET /api/files/{id}/preview-url`、`GET /api/files/{id}/download-url`

```json
{ "url": "http://localhost:9000/robotest/objects/…?X-Amz-…", "expiresIn": 900 }
```

- 仅 `ready` 可换签；其余状态 `FILE_NOT_READY`。
- `preview-url` 使用 `response-content-disposition=inline`，`Content-Type` 取服务端归一化后的安全类型；文本类（`text/*`、`application/json`、`application/xml`、`+json` / `+xml`）在换签响应上补充 `charset=utf-8`，避免浏览器按默认编码解析导致中文乱码；
- `download-url` 使用 `response-content-disposition=attachment; filename*=UTF-8''<URL 编码后的原始文件名>`。
- 登录即可换签；业务宿主权限由使用方接口先行校验（§4.7–4.10）。

### 4.7 列表

`GET /api/files?pageNo=1&pageSize=20&fileName=SRS&status=ready`

```json
{
  "pageNo": 1,
  "pageSize": 20,
  "total": 1,
  "list": [
    {
      "id": "7f3a…",
      "fileName": "SRS-登录模块.md",
      "fileSize": 18432,
      "declaredSize": 18432,
      "contentType": "text/markdown",
      "status": "ready",
      "uploaderId": "u1…",
      "uploaderName": "张三",
      "createdAt": "2026-12-07T12:00:00Z"
    }
  ]
}
```

- `status` 可选，用于管理页按 pending / uploading / ready / failed 筛选与治理。
- 列表不返回 presigned URL（避免批量签名与短时效地址展示）。

### 4.8 删除

`DELETE /api/files/{id}`

- `file:delete` 权限点；未完成上传先 abort / 删除对象，再逻辑删行；对象删除失败保留行可重试。
- 被引用文件删除属管理员治理职责（泛化资源无引用约束，§1.3 设计取舍）。

### 4.9 缺陷附件接入（业务端点重设计）

缺陷侧不再接收 / 返回文件字节，改为「申请上传意向 → 直传 → 确认 → 绑定附件」：

| 方法 | 路径 | 说明 |
| ---- | ---- | ---- |
| POST | `/api/project/bugs/{id}/attachments/upload-intent` | 校验缺陷可上传 + 项目成员，创建 10MB 附件上传意向 |
| POST | `/api/project/bugs/{id}/attachments` | 请求体 `{ "fileId": "…" }`，校验文件 ready + 上传者本人，写 `bug_attachment` 与 `bug_log` |
| GET | `/api/project/bugs/{id}/attachments` | 附件列表（响应不变） |
| GET | `/api/project/bugs/attachments/{attachmentId}/download-url` | 校验项目成员后换取 presigned 下载地址 |
| DELETE | `/api/project/bugs/attachments/{attachmentId}` | 逻辑删附件行 + `bug_log`；对象保留供审计，孤儿由管理页治理 |

- 上传意向请求：`{ "fileName", "contentType", "fileSize" }`，响应结构同 §4.2。
- 附件绑定校验：缺陷未关闭、项目成员、`file_resource.status = ready`、`uploader_id = 当前用户`、扩展名与文件头仍符合附件白名单；失败沿用 `BUG_ATTACHMENT_*` 错误码。
- 历史行 `file_resource_id` 为 NULL 时：下载换签先尝试把本地 `storage_path` 按需迁入对象存储并回填；本地文件不存在返回 `BUG_ATTACHMENT_NOT_FOUND`。
- 旧的多段上传 / 代理下载端点删除。

### 4.10 需求导入接入（业务端点重设计）

| 方法 | 路径 | 说明 |
| ---- | ---- | ---- |
| POST | `/api/project/requirements/import/upload-intent` | 校验项目成员与导入类型/20MB，创建导入源文件上传意向 |
| POST | `/api/project/requirements/import` | 请求体 `{ "fileId": "…" }`，校验文件 ready + 上传者本人后提交 AI 导入任务 |

- 上传意向请求：`{ "fileName", "contentType", "fileSize" }`；响应结构同 §4.2。
- 导入提交校验：文件 ready、上传者本人、扩展名属于 `md / docx / png / jpg / jpeg / gif / webp / bmp`、实际大小 ≤20MB；失败沿用 `REQUIREMENT_IMPORT_*` / `REQUIREMENT_SOURCE_FILE_NOT_FOUND`。
- 任务仍以 `fileId` 写入 `ai_task.input`，拆解记录写 `source_file_id`；AI 执行期由服务端内部读取对象字节（不改变「模型 / 向量调用」路径）。
- 旧的 multipart 导入端点删除。

### 4.11 Markdown 正文图片接入

- 编辑器粘贴、拖拽、工具栏上传时：创建 `markdown-image` 上传意向（≤10MB，图片白名单）→ 直传 → 确认 → 把稳定内容引用 `/api/files/{id}/content` 写入正文。
- 渲染（编辑器与只读视图）时：前端识别 `/api/files/{id}/content` 与历史 `/api/files/{id}/download`，调用 `GET /api/files/{id}/preview-url` 换签后替换 `src`；换签失败显示占位。
- 编辑器读取正文时把 presigned 地址归一化回 `/api/files/{id}/content`，presigned 地址不回写正文、不入库。
- 上传失败提示并跳过，正文其余内容保留；未随正文保存的图片为 ready 孤儿，由管理页人工治理（§5.3）。

### 4.12 Runner 截图接入

- Runner 使用服务端在 `session.start` 下发的批次级短时上传凭据（JWS `typ=robotest-runner-upload+jwt`、`aud=robotest-file-upload`、`purpose=runner-screenshot`、TTL ≤600s，剩余有效期不足时经 `upload.credential` 刷新；见 `docs/04-detailed-design/09-runner/02-runner-core.md` 3.3.2）调用：
  1. `POST /api/files/upload-intents`（`purpose=runner-screenshot`，固定文件名 `ai-ui-screenshot.png`，PNG，≤300KB 压缩后；`Authorization: Bearer <uploadCredential>` 或 `X-Upload-Credential`）；
  2. 对返回的 `uploadUrl` 发起无鉴权 PUT（presigned 已含签名）；
  3. `POST /api/files/{id}/complete`（同一上传凭据）；
  4. 取 `id` 作为 `screenshotRef`。
- 上传凭据仅授权当前批次绑定 `taskId` / `executionId` / `jobId` / `sessionId` 下的 `runner-screenshot` 上传意向、确认与取消，不授予其他用途或其他文件 / 业务接口权限；文件资源 `uploader_id` 记任务提交人（批次执行身份 = 提交人），凭据与任务令牌均不入库、不落日志、不进入轨迹。
- 任一步失败不生成、不猜测、不复用 `screenshotRef`；验证观察缺少截图按证据不足处理。
- 截图保留期与业务清理仍由 AI UI 执行模块管理（verdict 30 天 / 其他动作 7 天），不属于通用 ready 孤儿自动清理范围。

---

## 5. 权限与安全

### 5.1 鉴权口径

- 上传意向、分片签名、确认、取消、预览 / 下载换签：`/api/**` 默认登录鉴权（SecurityConfig，未进 permit-all）；
- **Runner 上传凭据例外**：`POST /api/files/upload-intents`（仅 `purpose=runner-screenshot`）、`POST /api/files/{fileId}/complete`、`POST /api/files/{fileId}/abort` 同时接受 Runner 短时上传凭据鉴权——验签 `aud=robotest-file-upload`、`typ=robotest-runner-upload+jwt`、用途 `runner-screenshot`，核对绑定批次与会话与文件归属；`uploader_id` 记任务提交人，文件归属校验以任务提交人身份进行（4.12）；上传凭据不授予其他文件接口或业务接口权限；
- 列表 / 删除：`file:view` / `file:delete` 权限点（§2.3）；
- 上传者本人校验：分片签名、确认、取消只允许 `file_resource.uploader_id = 当前用户`（Runner 截图按批次提交人身份），否则按 `FILE_NOT_FOUND` 处理，避免探测；
- **泛化资源无宿主归属可校验**（登记明确不挂上下文），安全边界为：登录态 + 128 位不可猜测 UUID + presigned 短时效 + 管理页权限点；
  使用方（需求详情、缺陷详情、AI 任务）在已通过**宿主实体权限**的页面内才发起换签 / 下载，宿主权限由各业务模块自己的接口把关。

### 5.2 文件校验与大小

| 用途 | 扩展名 | 上限 | 说明 |
| ---- | ---- | ---- | ---- |
| `generic` | 附件白名单（图片、办公文档、文本、压缩包；排除 html/svg/js/可执行体） | 2GB | 仅通用文件管理 |
| `markdown-image` | jpg / jpeg / png / gif / webp / bmp | 10MB | 正文贴图、助手附图 |
| `bug-attachment` | 附件白名单 | 10MB | 缺陷附件 |
| `requirement-import` | md / docx / png / jpg / jpeg / gif / webp / bmp | 20MB | 需求导入 |
| `runner-screenshot` | png | 1MB | Runner 本地压缩至 300KB，服务端留余量 |

- **意向阶段**按声明大小与扩展名做快速拒绝；**确认阶段**以对象实际大小重新校验，不能只信客户端声明。
- 确认阶段读取对象前 512 字节执行文件头嗅探（复用 `AttachmentFileValidator`），扩展名与内容不一致拒绝；校验失败即时 abort / 删除对象，`status = failed`。
- 服务端按扩展名映射安全 `content_type`（图片 / 文本 / 办公文档 / 二进制），不直接信任客户端声明；预览与下载的 `response-content-type` 使用该归一化值。
- `failed` 行保留 `error_msg` 供管理页排查；不自动删除，避免丢失审计线索。

### 5.3 清理闭环

| 对象 | 触发 | 处理 |
| ---- | ---- | ---- |
| `pending` / `uploading` 超时 | 每日 04:30 扫描 `created_at < now - pending-ttl-hours`（默认 24h），批量 500 | abort 分片（如有）→ 删除对象（忽略不存在）→ 逻辑删除行 |
| 无 `file_resource` 行的对象 | 每日扫描 `objects/` 下 `lastModified < now - orphan-grace-hours`（默认 24h） | 无有效资源行则物理删除对象 |
| 孤儿 Multipart Upload | 每日扫描初始化超过 24h 的分片任务（尽力而为） | `abortMultipartUpload`，避免未完成分片长期占用存储 |
| `ready` 但无业务引用 | **不自动清理** | 由文件管理页人工删除；业务模块自有保留策略（如 UI 截图 30/7 天）单独执行 |
| `failed` | **不自动清理** | 管理页可见，人工排查后删除 |

- 清理任务失败不阻断下次调度；单批失败记录 WARN，下次扫描重试。
- 清理只使用 `file_resource` 行与对象键，不依赖业务引用表，避免泛化资源耦合业务域。

### 5.4 其他

- 对象键服务端生成，原始文件名只落库不进路径（防路径注入）；
- 下载 / 预览 `Content-Disposition` 与 `Content-Type` 通过 presigned 响应参数覆盖，避免客户端声明类型逃逸；
- 存储域与业务域隔离（独立 S3 端口 / 域名），配合归一化 `Content-Type` 与附件白名单，阻断 HTML/SVG/脚本内联执行；
- presigned 地址短时效、不落库、不进日志；生成后仅在响应中返回；
- CORS 仅放行配置的精确 Origin，暴露 `ETag`（分片上传读取响应头必需），不允许凭据模式。

---

## 6. 错误码

**号段：1000018021–1000018039**（文件管理模块专用；需求 1000018001–014、AI 1000018101+ 互不重叠）。

| 错误码 | 常量 | 说明 |
| ---- | ---- | ---- |
| 1000018021 | `FILE_NOT_FOUND` | 文件不存在、已删除或非本人上传 |
| 1000018022 | `FILE_EMPTY` | 空文件 |
| 1000018023 | `FILE_SIZE_EXCEEDED` | 超过用途上限 |
| 1000018024 | `FILE_TYPE_NOT_ALLOWED` | 类型不在白名单或文件头不一致 |
| 1000018025 | `FILE_UPLOAD_FAILED` | 上传意向 / 对象存储操作失败 |
| 1000018026 | `FILE_DOWNLOAD_FAILED` | 读取 / 删除对象失败 |
| 1000018027 | `FILE_ACCESS_URL_FAILED` | presigned URL 签发失败 |
| 1000018028 | `FILE_DELETE_FAILED` | 删除失败 |
| 1000018029 | `FILE_NOT_READY` | 文件尚未上传完成或已失败 |
| 1000018030 | `FILE_STATUS_NOT_ALLOWED` | 当前状态不允许该操作 |
| 1000018031 | `FILE_MULTIPART_INVALID` | 分片号 / ETag / 分片数量无效 |
| 1000018032 | `FILE_UPLOAD_ABORT_FAILED` | 取消分片上传失败 |

缺陷附件既有错误码（`BUG_ATTACHMENT_*`）与需求导入错误码（`REQUIREMENT_IMPORT_*`）不变，仅在上传意向 / 绑定阶段复用。

---

## 7. 存量迁移与发布

### 7.1 DDL 执行

按 runbook §10：备份 → 执行 §2.1 与下列补列 SQL → 核对回滚方案 → 发应用。

```sql
ALTER TABLE file_resource ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT 'ready';
ALTER TABLE file_resource ADD COLUMN declared_size BIGINT NULL;
ALTER TABLE file_resource ADD COLUMN upload_id VARCHAR(200) NULL;
ALTER TABLE file_resource ADD COLUMN part_size INT NULL;
ALTER TABLE file_resource ADD COLUMN part_count INT NULL;
ALTER TABLE file_resource ADD COLUMN error_msg VARCHAR(500) NULL;
ALTER TABLE file_resource ALTER COLUMN file_size DROP NOT NULL;
UPDATE file_resource SET declared_size = file_size WHERE declared_size IS NULL;
ALTER TABLE file_resource ALTER COLUMN status SET DEFAULT 'pending';
CREATE UNIQUE INDEX uk_file_resource_object_key ON file_resource (object_key);
CREATE INDEX idx_file_resource_status_created ON file_resource (status, created_at);
```

存量库升级另需建对象存储配置单例表（§3.1）：

```sql
CREATE TABLE storage_config (
    id                   UUID         PRIMARY KEY,
    endpoint             VARCHAR(500) NOT NULL DEFAULT 'http://localhost:9000',
    public_endpoint      VARCHAR(500) NULL,
    access_key           VARCHAR(255) NOT NULL DEFAULT 'robotest',
    secret_key_encrypted TEXT         NULL,
    bucket               VARCHAR(255) NOT NULL DEFAULT 'robotest',
    presign_ttl_seconds  INT          NOT NULL DEFAULT 900,
    updated_by           UUID         NULL,
    created_at           TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at           TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted           BOOLEAN      NOT NULL DEFAULT FALSE
);
CREATE UNIQUE INDEX uk_storage_config_singleton ON storage_config ((TRUE)) WHERE is_deleted = FALSE;
```

`storage_config` 为空时由 `StorageConfigBootstrapRunner` 用既有 `S3_*` 环境变量一次性落库（幂等，§3.1），无需手工插入；亦可在管理端「存储配置」页显式维护。

### 7.2 本地存量文件回填（应用启动，幂等）

```text
FileResourceBackfillRunner（ApplicationRunner，事务外逐行）：
  SELECT bug_attachment WHERE file_resource_id IS NULL AND is_deleted = FALSE AND storage_path 非空
  → 逐行：本地文件存在？
      是 → 服务端内部 put（迁移专用，不暴露 HTTP）→ INSERT file_resource(status=ready, file_size=实际大小) → UPDATE bug_attachment.file_resource_id
      否 → 记 WARN 跳过（文件已丢失，管理页可见该行仍指向 NULL）
  → 对象存储不可达 → 整体本轮跳过 + WARN，下次启动重试
```

- 迁移专用内部 put 只用于历史本地文件回填与缺陷附件按需迁移，不属于对外上传通道。
- 幂等：以 `file_resource_id IS NULL` 为唯一驱动，重复执行无副作用；
- 不阻塞启动：回填失败只告警，不影响应用就绪；
- 历史 Markdown 正文中的 `/api/files/{id}/download` 在读取 / 渲染时归一化为 `/content`，无需批量改库。

### 7.3 回滚与影响评估

| 项 | 方案 |
| ---- | ---- |
| 回滚 | 应用与前端需同版本回退：旧前端仍调用已删除的中转接口，单独回退服务端不可用；`file_resource` 新列保留，旧代码可忽略 |
| 部署顺序 | DDL → 应用 → 前端；回滚时前端 → 应用（可选不回滚 DDL，列可空无副作用） |
| 锁影响 | `ALTER TABLE … ADD COLUMN`（空表/小表秒级，无长事务风险）、`CREATE INDEX` 非 CONCURRENTLY（开发期数据量小；存量大表上线前按 §5 评估改 CONCURRENTLY） |
| 租户隔离 | 泛化资源本体无租户字段（设计取舍 §5.1），管理页 `global` scope；索引/逻辑删除检查见 §2 |

---

## 8. docker-compose 全家桶发行

### 8.1 服务拓扑

| 服务 | 镜像 / 构建 | 宿主端口 → 容器 | 卷 | 说明 |
| ---- | ---- | ---- | ---- | ---- |
| `postgres` | `pgvector/pgvector:pg14` | `5433 → 5432` | `pgdata` | 初始化挂 `schema.sql`（空卷首启自动建基线）；健康检查 `pg_isready` |
| `redis` | `redis:7-alpine` | `6380 → 6379` | `redisdata` | 会话与 WS 分布式；健康检查 `redis-cli ping` |
| `seaweed` | `chrislusf/seaweedfs:<固定版本>` | `9000 → 9000`（S3 API）、`9001 → 8888`（filer 控制台） | `weeddata` | `server -s3` 单进程（master/volume/filer/S3 网关）；`-s3.allowedOrigins` 放行前端 Origin；凭据经根 `.env` 的 `S3_*` 以 `AWS_ACCESS_KEY_ID` / `AWS_SECRET_ACCESS_KEY` 注入；健康检查 master `:9333/cluster/status` |
| `server` | `build ./server`（多阶段） | `58080 → 58080` | — | `SPRING_PROFILES_ACTIVE=prod`，数据源/Redis/S3/密钥全量环境变量注入；`depends_on` 健康服务 |
| `web` | `build ./web`（多阶段） | `8081 → 80` | — | nginx 托管 dist + 反代 `server:58080` |

- 宿主端口刻意避开本地开发占用（本地 PG 5432 / Redis 6379），`server` 沿用 58080 与 `web/vite.config.ts` 代理一致，支持「compose 中间件 + 本地前端」混合调试。
- **Redis 为必选服务**：应用强依赖（`spring.data.redis`），不含则 server 无法启动。
- **存储引擎与镜像来源**：MinIO 社区版已停止维护、官方镜像不可获取；SeaweedFS 新官方命名空间（`seaweedfs/seaweedfs`）在 Docker Hub 尚未就绪，
  故固定其官方发布仓库 `chrislusf/seaweedfs` 的版本标签（二者内容同源），不使用 `latest` 漂移标签。

### 8.2 构建与配置

| 文件 | 职责 |
| ---- | ---- |
| `docker-compose.yml`（仓库根） | 服务编排、健康检查、卷与网络；SeaweedFS 增加 `-s3.allowedOrigins=${S3_ALLOWED_ORIGINS}` |
| `server/Dockerfile` | 多阶段：`maven` 构建（`-DskipTests -Pprod`）→ `eclipse-temurin:21-jre` 运行 |
| `web/Dockerfile` | 多阶段：`node` + pnpm 构建 dist → `nginx` 托管 |
| `docker/web/nginx.conf` | 以 `scripts/nginx.conf.example` 为基线（日志脱敏 map、WS Upgrade、SPA 回退），补：`/api/` 段 `proxy_buffering off`（SSE 流式）、upstream 指 `server:58080`；直传不经 nginx，`client_max_body_size` 仅供其余 multipart 端点 |
| `.env.example`（仓库根） | compose 环境变量模板（数据源、Redis、S3 凭据、`S3_PUBLIC_ENDPOINT`、`S3_ALLOWED_ORIGINS`、`ENV_SECRET_KEY` / `JWT_SECRET_KEY` / `PASSWORD_SECRET`），复制为 `.env` 使用；真实凭据禁止入库 |
| `server/.dockerignore`、`web/.dockerignore` | 排除 `target/`、`node_modules/`、`.git/` 等构建噪音 |

### 8.3 CORS 与桶配置

- 浏览器直传 / 预览必须允许前端 Origin 对 S3 发起 `GET / PUT / POST / HEAD`，并暴露 `ETag`（分片 ETag 读取）。
- 首选 SeaweedFS 全局参数：`-s3.allowedOrigins=http://localhost:5173,http://localhost:8081`（生产改为实际前端 Origin，禁止 `*`）。
- 需要更细粒度时，用 `aws s3api put-bucket-cors` 配 bucket 级规则（允许上述方法、`*` 请求头、`ExposeHeaders: ETag`、MaxAge 3600）。
- `S3_PUBLIC_ENDPOINT` 必须与浏览器实际访问的协议 / 主机 / 端口一致，否则 presigned 签名不匹配。
- 桶保持私有；仅通过 presigned URL 访问，不配置匿名读写。

### 8.4 使用与文档同步

```bash
cp .env.example .env   # 按需修改密钥、端口与 S3_ALLOWED_ORIGINS
docker compose up -d --build
# 首启：postgres 空卷自动执行 schema.sql；server 起动后懒确保 bucket 并回填存量附件
```

- runbook（`docs/00-spec/30-quality-delivery/04-deployment-runbook.md`）设「docker compose 全家桶」小节与 S3 CORS / 清理任务说明；根 `AGENTS.md` 环境命令同步。

---

## 9. 文件管理页（前端）

- 路由：`/admin/files`，`web/src/pages/admin/FileListPage.vue`，admin 菜单 `meta.menu` 注册（文件管理，icon `FolderOpened`），`file:view` 控显隐；
- 交互：

| 元素 | 行为 |
| ---- | ---- |
| 搜索框 | 文件名模糊过滤，回车/按钮触发 |
| 状态筛选 | 全部 / pending / uploading / ready / failed 单选或下拉，用于治理未完成与失败资源 |
| 表格 | 文件名、状态、大小（ready 取实际大小，其余取声明大小）、类型、上传者、上传时间；分页 20/页 |
| 预览 | `GET /api/files/{id}/preview-url` 换签后新标签页打开；仅 ready 可用 |
| 下载 | `GET /api/files/{id}/download-url` 换签后触发浏览器保存；仅 ready 可用 |
| 复制链接 | 换取下载 presigned 地址并写入剪贴板，提示有效时长（访问 URL 走通验收入口） |
| 删除 | 确认弹窗（提示不可恢复）→ `DELETE /api/files/{id}` → 刷新；pending / uploading / failed / ready 均可删 |
| 空态 / 加载 / 错误 | 空态引导、表格 loading、错误按 10 位码提示（C1 无 `any`） |

- 权限：菜单与页面按钮按 `file:view` / `file:delete` 显隐；无权限用户不注册该菜单项。

---

## 10. 修改记录

| 版本 | 日期 | 说明 | 作者 |
| ---- | ---- | ---- | ---- |
| V1.0 | 2026-10-04 | 随 WP-2.0 补建：泛化附件资源与 MinIO 存储、缺陷附件迁移、文件管理页、docker-compose 全家桶 | AI |
| V1.0 | 2026-10-04 | 编码前探查修正：`storage_path` 放宽可空（历史列不再写入）、presigned 补 `public-endpoint`（签名地址须浏览器可达）、缺陷附件删除保持既有语义（对象保留供审计，孤儿由管理页治理）与校验分工（缺陷侧错误码契约不变） | AI |
| V1.0 | 2026-10-05 | 交互补：文件管理页增加「复制临时链接」（presigned 换签写剪贴板），承接「访问 URL 走通」验收入口 | AI |
| V1.0 | 2026-10-05 | 存储引擎定标 MinIO → SeaweedFS：§3 引擎与配置中性化（`robotest.s3.*` / `S3_*`、默认凭据 `robotest`、实现类改名 `S3StorageService`，SDK 与调用逻辑不变）、§8.1 服务/镜像/端口定标（`chrislusf/seaweedfs:<固定版本>`，9001 映射 filer 控制台 8888）、runbook 章节顺延联动（§9 → §10） | AI |
| V1.0 | 2026-10-10 | 补使用方：缺陷正文（重现步骤）贴图接入 §4.4，§1.1 范围与 §5.2 校验分层同步登记 10MB 业务层上限 | AI |
| V1.0 | 2026-10-10 | 正文贴图接入口径更新：编辑器定标 Vditor 所见即所得，上传经其 `upload` 配置接入，渲染换签外补读取归一化（presigned 地址不入库） | AI |
| V1.0 | 2026-10-18 | 迁移基线口径收敛：§2.4 移除 `db/migration/V20261004180000__file_management.sql` 引用，改为 schema.sql 唯一事实源 + 存量库人工增量 SQL | AI |
| V1.0 | 2026-12-08 | 服务端中转改 presigned 直连：上传退化为「上传意向 + 确认」、预览/下载统一换签并删除代理接口；`file_resource` 增加 `status`（pending/uploading/ready/failed）、声明大小与分片字段；大文件走 S3 Multipart；新增 pending 超时与无行对象孤儿清理闭环；缺陷附件、需求导入、Markdown 正文贴图、Runner 截图全部改为直传 + 稳定内容引用（§2–§9） | AI |
| V1.0 | 2026-12-22 | Runner 截图接入改为会话内下发的批次级短时上传凭据（`aud=robotest-file-upload`、仅限 `runner-screenshot`），文件归 `uploader_id` 任务提交人；文件接口对上传意向、确认、取消接受上传凭据鉴权，不授予其他用途或业务接口权限（§4.12、§5.1） | AI |
| V1.0 | 2026-12-23 | 对象存储连接配置改由数据库单例表 `storage_config` 维护、运行时不再读配置文件或环境变量（Secret Key 仅存 AES-256-GCM 密文、只写不回显）：新增管理端「存储配置」页与 `/api/admin/storage-config` 查询 / 保存 / 连接测试接口；删除 `application.yaml` `robotest.s3` 段，新增 `StorageConfigBootstrapRunner` 在表空时用 `S3_*` 一次性初始化；`S3StorageService` 按配置指纹重建 client/presigner（§2.4、§3.1、§7.1） | AI |
| V1.0 | 2026-12-23 | 预览 / 下载换签对文本类 `Content-Type` 补充 `charset=utf-8`，修复文本 / Markdown 内联预览中文乱码（§4.6） | AI |
