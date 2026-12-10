# 项目部署 Runbook

**文档版本**：V1.0
**日期**：2026-11-27
**状态**：已发布

---

## 1. 文档定位

本文是 RoboTest 当前仓库的部署操作手册，记录实际命令、端口、脚本、配置入口和已知限制。

通用部署要求见 `docs/00-spec/30-quality-delivery/03-deploy.md`。当本文与脚本或配置不一致时，以实际代码和配置为当前事实，并按规范冲突流程登记差异。

## 2. 当前环境基线

| 项目 | 当前值 | 事实来源 |
| --- | --- | --- |
| 前端开发端口 | `5173` | `web/vite.config.ts` |
| 后端默认端口 | `58080` | `server/src/main/resources/application.yaml` |
| 前端 API 代理 | `/api` | `web/vite.config.ts` |
| 前端 WebSocket 代理 | `/ws` | `web/vite.config.ts` |
| 前端包管理器 | pnpm | `web/package.json`、`web/pnpm-lock.yaml` |
| 后端构建 | Maven | `server/pom.xml` |
| 正式数据库 | PostgreSQL 14+ | `server/src/main/resources/db/schema.sql` |
| Redis | Redis 7+ | `server/pom.xml`、运行配置 |
| 后端框架 | migoo `1.4.0` | `server/pom.xml` |

`PORT` 可以覆盖后端端口，但本地默认值为 `58080`。修改端口时必须同步 Vite 代理、启动脚本、Nginx 和环境配置。

## 3. 本地开发

### 3.1 一键启动

```bash
bash scripts/dev.sh
```

脚本会：

1. 启动后端 `mvn spring-boot:run -Pdev`；
2. 启动前端 `pnpm run dev`；
3. 在退出时清理后端进程。

### 3.2 分端启动

```bash
# 终端 1：后端
cd server
SPRING_PROFILES_ACTIVE=dev mvn spring-boot:run -Pdev

# 终端 2：前端
cd web
pnpm install --frozen-lockfile
pnpm run dev
```

## 4. 构建

### 4.1 前端

```bash
cd web
pnpm install --frozen-lockfile
pnpm run lint
pnpm run typecheck
pnpm run test:unit
pnpm run build
```

产物：

```text
web/dist/
```

### 4.2 后端

```bash
cd server
mvn clean verify
mvn package -Pprod
```

产物：

```text
server/target/robotest-server.jar
```

当前 Maven 配置不将 SpotBugs、ArchUnit 和 JaCoCo 作为强制门禁。依赖漏洞、Secret 和许可证扫描由 CI 任务负责。

## 5. 分离部署

```bash
bash scripts/deploy-separate.sh
```

脚本产物：

```text
dist-deploy/
├── web/
├── robotest-server.jar
└── nginx.conf.example
```

发布模式不得使用：

```text
--skip-checks
--skip-tests
```

这些参数只允许本地临时构建使用。

## 6. 合并部署

```bash
bash scripts/deploy-merged.sh
```

脚本会：

1. 调用前端构建；
2. 清理 `server/src/main/resources/static/`；
3. 复制 `web/dist/`；
4. 校验 `static/index.html`；
5. 调用后端构建脚本。

### 6.1 当前限制

当前 `server/pom.xml` 只声明 `dev` 和 `prod` profile，尚未声明 `merged` profile。

在 `merged` profile 实现并验证前：

- 可以执行脚本做本地验证；
- 不得将合并部署标记为生产可发布能力；
- 不得把 `mvn package -Pmerged` 视为有效构建约束。

## 7. docker compose 全家桶

一键启动全部中间件与前后端，用于演示、验收与一体化发行；服务拓扑与配置细节见 `docs/04-detailed-design/08-file-management/02-file-management.md` §8。

### 7.1 启动与入口

```bash
cp .env.example .env    # 首次执行：生成本地环境，按需修改密钥与端口；真实凭据禁止入库
docker compose up -d --build
```

- 管理端：`http://localhost:8081`（nginx 托管前端静态资源并反代 `/api`、`/ws` 至 `server:58080`）；
- 后端 API 亦可直连 `http://localhost:58080`。

### 7.2 服务与端口

| 服务 | 宿主端口 | 说明 |
| --- | --- | --- |
| `postgres` | `5433` | 空卷首启自动执行 `schema.sql`；健康检查 `pg_isready` |
| `redis` | `6380` | `requirepass`，会话与 WS 分布式 |
| `seaweed` | `9000` / `9001` | `9000` = S3 API（应用访问与 presigned 地址）；`9001` = filer 控制台（对象浏览） |
| `server` | `58080` | `SPRING_PROFILES_ACTIVE=prod`，数据源 / Redis / S3 / 密钥全量环境变量注入，依赖上述服务健康 |
| `web` | `8081` | nginx：前端静态 + `/api`、`/ws` 反代 |

宿主端口刻意避开本地开发占用（本机 PG `5432` / Redis `6379`），支持「compose 中间件 + 本地前后端」混合调试（本地 server 连 `localhost:5433` / `6380` / `9000`）。

### 7.3 首启初始化与回填

- 数据库：空卷首启由 Postgres 挂载执行 `server/src/main/resources/db/schema.sql`；存量库增量 SQL 按 §10 手工执行；
- 对象桶：`robotest` 桶由 server 首次存储操作懒创建（S3 CreateBucket），无需手工建桶；
- 存量附件回填：server 启动时幂等回填 `bug_attachment` 存量行（文件管理详设 7.2），无存量则无待办；
- 对象存储镜像来源：MinIO 社区版已停止维护、官方镜像不可获取，采用 SeaweedFS 官方发布仓库 `chrislusf/seaweedfs` 固定版本标签（文件管理详设 8.1）。

### 7.4 文件直连、CORS 与清理

- **presigned 地址**：浏览器 / 执行端直连对象存储，地址由 `S3_PUBLIC_ENDPOINT` 决定，必须与浏览器实际访问的协议、主机、端口完全一致（compose 默认 `http://localhost:9000`）；仅配容器内地址会导致签名后浏览器无法直连。
- **CORS**：SeaweedFS 以 `-s3.allowedOrigins=${S3_ALLOWED_ORIGINS}` 放行前端 Origin（默认 `http://localhost:5173,http://localhost:8081`），允许 `GET / PUT / POST / HEAD` 并暴露 `ETag`（分片上传读取响应头必需）；生产改为实际前端 Origin，禁止 `*` 与凭据模式。需要更细粒度时用 `aws s3api put-bucket-cors` 配 bucket 级规则。
- **清理任务**：每日 04:30 扫描——`pending` / `uploading` 超过 24 小时（`S3_PENDING_TTL_HOURS`）的分片先 abort 再删对象并逻辑删行；`objects/` 下无有效 `file_resource` 行且超过 24 小时（`S3_ORPHAN_GRACE_HOURS`）的对象物理删除；`failed` 行保留供排查，不自动删除。批次大小 `S3_CLEANUP_BATCH_SIZE`（默认 500）。
- **发布后自检**：① 浏览器直传 ≤20MB 小文件并经预览 / 下载换签打开；② 分片上传 >20MB 文件并确认完成；③ 断开对象存储时应用仍可启动、文件能力报错可读；④ filer 控制台（`http://localhost:9001`）核对对象存在与回收结果。

## 8. 环境变量

### 8.1 本地后端环境文件

后端本地环境文件为：

```text
server/.env
```

- 文件采用 Java Properties 格式，只使用 `KEY=value`，不写 `export`。
- `server/.env` 已被 Git 忽略，只能保存本机凭据和本地密钥，不得提交。
- `server/.env.example` 是可提交模板，变量清单以模板为准。
- Spring Boot 启动时优先加载工作目录下的 `.env`；从 `server/` 启动可直接读取该文件。
- ENV、JWT、PASSWORD 必须使用不同密钥域；本地值也不得复用于测试或生产环境。

本地启动继续显式指定 profile：

```bash
cd server
SPRING_PROFILES_ACTIVE=dev mvn spring-boot:run -Pdev
```

### 8.2 关键变量

```text
SPRING_PROFILES_ACTIVE
PORT
DATABASE_DRIVER
DATASOURCE_URL
DATASOURCE_USERNAME
DATASOURCE_PASSWORD
REDIS_HOST
REDIS_PORT
REDIS_USER
REDIS_PASSWORD
UPLOAD_DIR
ENV_SECRET_KEY
IMPORT_URL_POLICY
MOCK_ACCESS_ENABLED
MOCK_PORT
MOCK_BASE_URL
MOCK_PATH_QPS
SCHEDULER_POOL_SIZE
TASK_EXECUTION_TIMEOUT_MINUTES
TASK_POLL_INTERVAL_MS
DEBUG_STATUS
JWT_SECRET_KEY
PASSWORD_SECRET
```

### 8.3 测试与生产环境

生产环境必须设置：

```bash
export SPRING_PROFILES_ACTIVE=prod
java -jar server/target/robotest-server.jar
```

`application-prod.yaml` 中的数据源、Redis 和安全密钥没有开发默认值，缺少变量时应用必须启动失败。

当前前端环境文件：

```text
web/.env.development
web/.env.production
```

test/prod 的后端配置优先通过部署环境变量或密钥管理服务注入，不依赖本地 `.env` 或仓库中新增未验证的 profile 文件。

## 9. Nginx 参考配置

### 9.1 API 和 SSE

```nginx
location /api/ {
    proxy_pass http://backend:58080;
    proxy_buffering off;
    proxy_read_timeout 3600s;
    client_max_body_size 10m;
}
```

SSE 接口必须关闭代理缓冲，并配置足够的读取超时。

### 9.2 WebSocket

```nginx
location /ws/ {
    proxy_pass http://backend:58080;
    proxy_http_version 1.1;
    proxy_set_header Upgrade $http_upgrade;
    proxy_set_header Connection "upgrade";
    proxy_read_timeout 3600s;
}
```

生产环境还必须配置：

- TLS；
- Origin 白名单；
- 真实 IP Header；
- 请求体大小；
- 安全响应头；
- 连接和业务 Token 日志脱敏。

## 10. 数据库发布

发布物包含两类，二者必须描述同一目标状态（数据库规范 §5）：

```text
server/src/main/resources/db/schema.sql              # 新建库初始化基线
server/src/main/resources/db/migration/V<yyyyMMddHHmmss>__<desc>.sql  # 版本化增量脚本（只追加）
```

`schema.sql` 是初始化基线，不应直接用于已迁移环境；已迁移环境按版本号顺序应用 `db/migration/` 中未执行的脚本，执行记录由迁移工具维护。

发布前必须：

1. 备份数据库；
2. 记录当前已应用的迁移版本号，确认脚本按版本升序且无跳号；
3. 在预发环境按版本顺序执行迁移脚本并核对结果（迁移工具或等价执行器）；
4. 验证回滚或恢复方案（脚本尾部注释或独立回滚脚本）；
5. 发布应用；
6. 验证核心表、索引与权限，并按 §10.1 起的专项清单核对；
7. CI 迁移测试通过：空库跑 `schema.sql` 与空库顺序跑全量迁移脚本结构一致，存量库升级后模块接口冒烟通过（数据库规范 §5.1）。

### 10.0 版本化迁移落地状态

数据库规范 §5 已要求全量基线 + 版本化迁移双交付，当前仓库的迁移工具与目录在 P1 阶段落地（详见 `docs/06-implementation-plan/08-ai-ui-testing-plan.md` WP-1.1）。工具落地前，`db/migration/` 脚本仍须按 §5 命名与顺序维护，并在发布单中登记执行版本；落地后由工具自动执行与记录，禁止以「手工临时增量 SQL」替代版本化脚本。

### 10.1 AI 任务六表重建（破坏性，AI Task 迁移 S3 执行时点）

> 裁决记录：AI Task 迁移采用「清空重建」——旧 `ai_task` / `ai_artifact_confirm` 数据不迁移、不回填（开发环境无保留数据）；生产化发布前须重新评估并补数据迁移方案。依据：`docs/06-implementation-plan/06-ai-task-migration-plan.md` 2.3.3。

**前置**（S1 已随 `schema.sql` §17 落库，存量库先行执行）：

```sql
-- 五新表（ai_task_execution / ai_task_trace_event / ai_task_proposal / ai_task_adoption / ai_task_tool）
-- 与 ai_usage_log.execution_id 列：语句见 schema.sql §17，此处不重复
```

**S3 收口时执行**（先按 §10 第 1 条备份）：

```sql
-- 提案 / 采纳表补 execution_id（S1 建表后口径更新：uk 改挂执行，见总册 2.6.4 / 2.7；
-- 按清空重建裁决两表无存量数据，直接改结构；新装库以 schema.sql 为准无需执行）
ALTER TABLE ai_task_proposal ADD COLUMN execution_id uuid;
DROP INDEX IF EXISTS uk_ai_task_proposal;
CREATE UNIQUE INDEX uk_ai_task_proposal ON ai_task_proposal (execution_id, proposal_key) WHERE is_deleted = FALSE;

ALTER TABLE ai_task_adoption ADD COLUMN execution_id uuid;
DROP INDEX IF EXISTS uk_ai_task_adoption;
CREATE UNIQUE INDEX uk_ai_task_adoption ON ai_task_adoption (execution_id, proposal_key) WHERE is_deleted = FALSE;

DROP TABLE IF EXISTS ai_artifact_confirm;
DROP TABLE IF EXISTS ai_task;

CREATE TABLE ai_task (
    id             uuid PRIMARY KEY,
    type           varchar(30) NOT NULL,
    title          varchar(200) NOT NULL DEFAULT '',
    status         varchar(20) NOT NULL DEFAULT 'running',
    project_id     uuid NULL,
    workspace_id   uuid NULL,
    submitted_by   uuid NOT NULL,
    input          jsonb NOT NULL,
    result_meta    jsonb NULL,
    tokens_in      int NOT NULL DEFAULT 0,
    tokens_out     int NOT NULL DEFAULT 0,
    terminate_code int NULL,
    terminate_msg  varchar(500) NULL,
    created_at     timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at     timestamp NOT NULL DEFAULT CURRENT_TIMESTAMP,
    is_deleted     boolean NOT NULL DEFAULT FALSE
);
CREATE INDEX idx_ai_task_project ON ai_task (project_id, created_at);
CREATE INDEX idx_ai_task_submitter ON ai_task (submitted_by, created_at);
CREATE INDEX idx_ai_task_status ON ai_task (status, updated_at);
```

**执行后验证**：

- [ ] `ai_artifact_confirm` 不存在，`ai_task` 为新结构（无 `progress / phase / result / retry_of_task_id` 列）；
- [ ] `ai_task_proposal` / `ai_task_adoption` 均含 `execution_id` 列，唯一索引为 `(execution_id, proposal_key)`；
- [ ] 六表齐备且索引与 `schema.sql` §17 一致；
- [ ] 旧任务历史已清空（符合清空重建裁决）；
- [ ] 应用启动后任务中心可提交新任务并正常产生执行与轨迹。

### 10.2 AI 任务标题列增补（增量）

S3 已执行的环境按以下语句增补标题列；存量行默认空串、不做历史回填，列表按任务类型名兜底；新任务在提交创建时按「类型描述 - 来源标题」生成，执行不改写（见详设 3.6.1）：

```sql
ALTER TABLE ai_task ADD COLUMN title varchar(200) NOT NULL DEFAULT '';
COMMENT ON COLUMN ai_task.title IS '任务标题：创建时按类型描述与来源标题生成，执行不改写';
```

**执行后验证**：

- [ ] `ai_task.title` 存在且类型为 `varchar(200) NOT NULL DEFAULT ''`；
- [ ] 存量任务标题为空串时任务中心列表仍按类型名展示。

## 11. 发布前检查

```bash
# 文档和契约检查
cd web
pnpm run contract:gen

# 统一验证脚本
cd ../..
bash scripts/validate.sh --all
```

Windows 无 bash 时改用等价命令：`node scripts/validate.mjs --all`。

发布前人工确认：

- [ ] 后端端口和前端代理一致；
- [ ] 生产密钥已注入且无默认值；
- [ ] PostgreSQL 可连接；
- [ ] Redis 可连接；
- [ ] 数据库迁移已备份并可恢复；
- [ ] 前端构建产物存在；
- [ ] 后端 jar 存在且版本可追溯；
- [ ] 合并部署 profile 状态已确认；
- [ ] SSE 和 WebSocket 代理已验证。

## 12. 发布后 smoke test

```text
1. GET /api/health
2. 登录并获取 Token
3. 刷新 Token
4. 获取当前 workspace 列表
5. 切换 workspace
6. 访问 project 页面
7. 验证管理端权限
8. 建立实时连接并收发消息
9. 检查日志和审计
10. 检查数据库迁移结果
```

接口路径、认证方式和业务断言以当前 OpenAPI 和对应业务设计为准。

## 13. 故障排查

| 现象 | 优先检查 |
| --- | --- |
| 前端 502 | Vite 代理、后端端口、进程状态 |
| WebSocket 连接失败 | `/ws` 代理、Upgrade Header、Origin、Ticket |
| SSE 不流式返回 | `proxy_buffering`、读取超时 |
| 登录失败 | Key 注入、Token 配置、Redis、数据库 |
| 权限异常 | workspace/project Header、服务端 Guard、角色 |
| 数据库连接失败 | `DATASOURCE_*`、网络、迁移状态 |
| 附件上传 413 | Nginx `client_max_body_size`、后端上传限制 |
| 合并部署 404 | `static/index.html`、SPA fallback、`/api` 和 `/ws` 排除 |

## 14. 已知限制

- `merged` Maven profile 尚未建立；
- 版本化数据库迁移工具在 P1 阶段落地，脚本按数据库规范 §5 先行维护；
- CI、覆盖率、Secret 扫描和分支保护尚未全部接入；
- 端口和脚本注释仍需持续与配置同步；
- SQL 日志配置仍需单独整改。

## 15. 参考

- 通用部署规范：`docs/00-spec/30-quality-delivery/03-deploy.md`
- 质量门禁：`docs/00-spec/30-quality-delivery/01-quality.md`
- 安全：`docs/00-spec/40-security/01-security.md`
- 数据库：`docs/00-spec/20-contracts/02-database.md`
- 通用实时协议：`docs/00-spec/20-contracts/03-realtime-protocol.md`
- 项目脚本：`scripts/`

---

## 修改记录

| 版本 | 日期 | 说明 |
| ---- | ---- | ---- |
| V1.0 | 2026-10-05 | 首次修改补建本表；新增「docker compose 全家桶」小节，原 7–14 章顺延为 8–15 |
| V1.0 | 2026-10-27 | §10 增补 10.1「AI 任务六表重建（破坏性，S3 执行时点）」：前置五表与 `execution_id` 说明、`DROP ai_artifact_confirm / ai_task` 与新结构 DDL、执行后验证清单（C5 迁移说明，裁决见 AI Task 迁移计划 2.3.3） |
| V1.0 | 2026-11-07 | §10.1 补提案 / 采纳表 `execution_id` 增列与 uk 改挂执行（再次执行唯一键冲突裁决，见总册 2.6.4 / 2.7），验证清单联动 |
| V1.0 | 2026-11-18 | §10.1 重建 DDL 补 `ai_task.title`；新增 §10.2 增量增列脚本与验证清单（存量行默认空串、不回填，列表按类型名兜底，见详设 2.6.1） |
| V1.0 | 2026-11-23 | §10.2 标题列口径改为创建时生成、执行不改写，列注释与验证清单同步（详见详设 3.6.1） |
| V1.0 | 2026-11-27 | §10 数据库发布改为「全量基线 + 版本化迁移脚本」双交付流程，补版本号核对、CI 迁移测试（结构比对 + 升级冒烟）与 §10.0 落地状态；§14 已知限制同步 |
| V1.0 | 2026-12-08 | 新增 §7.4 文件直连、CORS 与清理：`S3_PUBLIC_ENDPOINT` 一致性、Compose CORS 参数与 ETag 暴露、pending/孤儿/分片清理周期、发布后自检清单 |

---

**文档结束**
