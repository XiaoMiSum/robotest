# AGENTS.md — AI 辅助开发约定（总则）

> 本文件为 AI 编程助手（及人类开发者）的快速参考指南。  
> 详细规范请查阅 `docs/00-spec/` 目录下的对应文档。
> 端专属约定见 `web/AGENTS.md` 与 `server/AGENTS.md`。  
> 文档管理与版本规范见 `docs/AGENTS.md`（文档专用 AGENT）。

---

## 1. 项目定位

**软件测试平台** — 前后端分离单体仓库（`web/` + `server/`）。  
五大业务域：**系统管理**（用户/空间/角色）、**空间管理**（成员/项目）、**功能测试**（用例/评审/计划）、**接口测试**（接口、环境、场景、Mock、报告、执行）、**缺陷管理**。

---

## 2. 技术栈

- **前端**：Vue 3.5 + TypeScript（版本以 `web/package.json` 和锁文件为准）+ Vite + Element Plus + Pinia
- **后端**：Spring Boot 4.x + Java 21 + MyBatis-Plus + Spring Security + Spring AI 2.0.x（模型 / 向量调用）
- **数据库**：PostgreSQL 14+ 为优先正式方案，MySQL 仅保留兼容说明
- **协作**：Yjs CRDT（WebSocket 实时协同）

---

## 3. 环境与命令

### 本地开发

```bash
# 前端（端口 5173）
cd web && pnpm install && pnpm run dev

# 后端（端口 58080，dev profile）
cd server && SPRING_PROFILES_ACTIVE=dev mvn spring-boot:run -Pdev

# 一键启动（同时前后端）
bash scripts/dev.sh

# docker compose 全家桶（PG + Redis + SeaweedFS + server + web）
cp .env.example .env            # 首次执行：生成本地环境，凭据禁止入库
docker compose up -d --build    # 管理端 http://localhost:8081（端口表见 runbook §7）
```

### 构建

```bash
# 前端构建 → web/dist/
cd web && pnpm run build

# 后端构建 → server/target/*.jar（prod profile）
cd server && mvn package -Pprod

# 前端构建物合并到后端静态资源（用于一体化部署）
bash scripts/deploy-merged.sh
```

### 验证与质量门禁

| 端   | 命令（POSIX） | 命令（Windows，无 bash） |
| --- | ----------------------------- | ----------------------------- |
| 文档  | `bash scripts/validate-docs.sh` | `node scripts/validate.mjs --docs` |
| 前端  | `bash scripts/validate-web.sh`  | `node scripts/validate.mjs --frontend` |
| 后端  | `bash scripts/validate-backend.sh` | `node scripts/validate.mjs --backend` |
| 执行端 | `bash scripts/validate-runner.sh` | `node scripts/validate.mjs --runner` |
| 桌面壳 | `bash scripts/validate-desktop.sh` | `node scripts/validate.mjs --desktop` |
| 全量  | `bash scripts/validate.sh --all` | `node scripts/validate.mjs --all` |

> 实现为 `scripts/validate.mjs`（Node 单一实现，跨平台），`scripts/validate-*.sh` 为 POSIX 薄封装，两端命令行为一致。

**提交前逐项核对：**

- [ ] lint / typecheck / test 全部通过
- [ ] 覆盖率达标（C8）
- [ ] 无 `any`（C1）、无业务逻辑在 Controller（C2）
- [ ] 所有异常使用 `ServiceExceptionUtil.get(ErrorCode)`，错误码为 10 位（C3）
- [ ] 上下文头未出现在 URL 中（C4）
- [ ] 若涉及数据库，包含迁移说明，UUID 使用框架默认策略且无物理外键（C5）
- [ ] 若涉及数据库，索引符合规范（C9）
- [ ] 注释只写 why（C6）
- [ ] 提交信息符合格式（C7）

> 环境变量：`web/.env.development` / `web/.env.production` 配置 `VITE_API_BASE_URL` 与 `VITE_WS_BASE_URL`；`.env.local` 可覆盖（已 gitignore）。

---

## 4. 共享约定

| 编号  | 规则                                                    | 检查方式      |
| --- | ----------------------------------------------------- | --------- |
| C3  | 业务异常统一通过 migoo `ServiceExceptionUtil.get(ErrorCode)` 抛出，使用 10 位错误码；框架全局错误码 0–999（401 / 403 / 423 / 429 / 500 等）除外      | 代码审查      |
| C4  | 上下文标识（如 workspaceId）**禁止**出现在 URL 或请求体中，仅通过请求头传递      | 代码审查      |
| C5  | 数据库每表必须有 `id`、`created_at`、`updated_at`、`is_deleted`（逻辑删除），UUID 使用框架默认策略，禁止物理外键 | 数据库审查     |
| C7  | Git 提交格式：`<emoji> <type>(<scope>): <description>`（emoji 对照见 `docs/00-spec/30-quality-delivery/02-workflow.md`），一个提交只做一件事   | 审查 squash |
| C9  | 索引规范：关联字段（逻辑外键）与高频查询条件字段必须建索引，联合索引将区分度高的字段放左侧，单表索引原则上不超过 5 个 | 数据库审查     |
| C10 | 后端优先使用 migoo 框架提供的基础功能（验证注解、工具类等），禁止重复造轮子       | 代码审查      |
| C11 | 后端数据更新只更新实际传入字段（部分更新），禁止整行查询结果作 `updateById` 载体   | 代码审查      |

> 端专属约定（C1 前端类型安全、C2 Controller 职责、C3 异常规范、C6 注释规范、C8 覆盖率）及编码示例见各端 `AGENTS.md`；C10 / C11 为后端专属，落地口径见 `server/AGENTS.md`。
> 详细规范索引：`docs/00-spec/00-readme.md`；分类索引：`docs/00-spec/00-governance/00-readme.md`、`docs/00-spec/10-engineering/00-readme.md`、`docs/00-spec/20-contracts/00-readme.md`、`docs/00-spec/30-quality-delivery/00-readme.md`、`docs/00-spec/40-security/00-readme.md`、`docs/00-spec/50-ui/00-readme.md`。

---

## 5. 边界与约束

- **目录隔离**：前端只改 `web/`，后端只改 `server/`，禁止越界修改另一端的代码（端专属边界见各端 `AGENTS.md`）
- **依赖管控**：尽量避免新增外部依赖，确有必要时需经团队讨论

---

## 6. AI 任务执行流程

当被指派开发任务时，**必须**严格遵循以下步骤。每一步完成后再进入下一步，禁止跳步。

### 6.1 执行步骤

1. **理解**  
   - 阅读相关 `docs/00-spec/` 规范（优先），再阅读 `docs/01-requirements/`、`docs/02-high-level-design/`、`docs/03-architecture/`、`docs/04-detailed-design/`、`docs/05-interaction-design/` 中对应的业务文档。
   - 确认需求涉及的前端/后端范围、数据模型、API 变更。
   - 判断任务是否涉及页面样式、布局、交互、视觉状态、响应式行为或动效；涉及时标记为 **UI 变更**。

2. **一致性评估** ← **文档闸门，不符必须先由用户确认**  
   - 对照现有 `docs/01-requirements/`、`docs/02-high-level-design/`、`docs/04-detailed-design/`、`docs/05-interaction-design/`，评估任务（开发任务、需求变更、Bug 修复等）与现有文档是否一致：  
     - **一致**（文档已覆盖，仅为实现或修复偏离文档的缺陷）→ 直接进入下一步。  
     - **不符**（与文档描述冲突、文档未覆盖的新需求/新行为、Bug 的"预期行为"本身与文档不一致）→ 明确列出差异点，**暂停并等待用户确认**以文档为准还是以任务为准。  
   - 用户确认以任务为准后，**先更新对应文档**（按 `docs/AGENTS.md` 的文档管理规范），再进入探查与方案；禁止跳过文档更新直接出方案或编码。

3. **UI 原型闸门** ← **仅 UI 变更适用，必须先改原型并确认**  
   - 若任务涉及页面样式、布局、交互、视觉状态、响应式行为或动效，先修改 `prototype/` 下对应原型页面，必要时同步 `prototype/style-guide.html` 或 `prototype/assets/*`。
   - 输出原型变更说明（变更页面、交互/布局变化、影响范围），**暂停并等待用户确认原型通过**。
   - 用户确认原型通过前，禁止进入 UI 编码；确认通过后，原型作为后续页面实现与验收基准。

4. **探查**  
   - 查看相邻层级的现有代码（同模块的 Controller / Service / Repository，或同页面的 components / services / stores）。  
   - 确认命名模式、导入路径、类型定义，保持风格一致。

5. **方案** ← **必须输出方案并等待用户确认**  
   - 确定需新建/修改哪些文件（Controller、Service、Repository、DTO、Entity、页面、组件、API、类型等）。  
   - 若涉及数据库，提供 DDL 变更（需符合 C5）；若涉及 API，先确定 URL、方法、请求/响应结构。  
   - 评估是否需要新增依赖（**尽量避免**，除非确有必要并经过讨论）。  
   - UI 变更方案必须引用已确认的原型页面路径。
   - 输出方案后**暂停**，等待用户确认再进入编码。

6. **编码**  
   - 严格遵守端内约定（C1–C3、C6、C8），详见各端 `AGENTS.md`。
   - 所有跨域上下文（workspace）通过请求头传递（C4）。
   - UI 变更编码必须与已确认原型一致；实现中发现原型不足时，先回到原型更新并再次确认，不得直接偏离原型编码。
   - 每完成一个逻辑单元（一个功能点或一个修复），立即 commit，禁止堆积多个不相关变更。

7. **验证**  
   - 运行对应端的 lint、类型检查、单元测试（参见第 3 节命令）。  
   - 确保覆盖率满足要求（C8）。  
   - UI 变更需对照已确认原型进行视觉/交互自检，并在交付中说明原型页面与确认状态。
   - 关键路径由**用户人工验收**：交付时说明已验证内容并主动**询问用户验收结果**，根据用户反馈修复后重新交付（参考 `docs/00-spec/30-quality-delivery/04-deployment-runbook.md`）。

8. **自检**  
   - 逐条核对核心约定（C1–C11），确认未引入违规。  
   - 确认 API 文档（SpringDoc）是否需要更新（后端变更时）。
   - UI 变更确认原型已先行更新并获用户确认，且实现未偏离原型。

9. **交付**  
   - 将变更提交至对应的 `feature/*` 或 `fix/*` 分支（提交格式符合 C7）。  
   - 向用户说明改动内容、测试结果，**不主动合并或 push**（待用户确认后发起 PR）。

### 6.2 强制输出格式

每完成一个任务，**必须**在最终回复中包含以下 checklist（可直接复制填写）：

```
## 任务完成报告

### 变更摘要
- [文件列表及变更说明]

### 自检清单（C1–C11）
- [ ] C1 无 `any`（前端）
- [ ] C2 无业务逻辑在 Controller
- [ ] C3 异常使用 `ServiceExceptionUtil.get(ErrorCode)`，错误码为 10 位
- [ ] C4 上下文头传递，不出现在 URL
- [ ] C5 数据库迁移说明，UUID 使用框架默认策略，无物理外键
- [ ] C6 注释只写 why
- [ ] C7 提交格式 `<emoji> <type>(<scope>): <description>`
- [ ] C8 覆盖率达标
- [ ] C9 索引符合规范
- [ ] C10 后端优先复用 migoo 框架功能（后端）
- [ ] C11 数据部分更新（后端）

### 已执行验证
- [ ] lint 通过
- [ ] typecheck 通过（前端）
- [ ] 测试通过
- [ ] 关键路径已由用户人工验收（记录验收结果）

### 提交记录
- [commit hash] <commit message>
```

### 6.3 工具与脚本

- 任务执行模板：`docs/00-spec/00-governance/02-task-template.md` — 编码前必须按模板填写理解、一致性评估、探查、方案
- 质量验证脚本按端拆分，各端 agent 提交前**只运行本端脚本**（Windows 无 bash 时用等价的 `node scripts/validate.mjs <参数>`）：
  - 文档：`bash scripts/validate-docs.sh` — C7 提交格式 + 文档检查（`scripts/check-docs.mjs`）
  - 前端：`bash scripts/validate-web.sh` — C7 + lint + typecheck + 测试/覆盖率（C8）+ any 检查（C1）+ 契约一致性
  - 后端：`bash scripts/validate-backend.sh` — C7 + `mvn test`
  - 执行端：`bash scripts/validate-runner.sh` — C7 + typecheck + build + test + test:browser（浏览器缺失显式失败）
  - 桌面壳：`bash scripts/validate-desktop.sh` — C7 + check（静态与窄桥构建门禁）+ test（覆盖率 C8）
  - 全量编排（人工 / CI）：`bash scripts/validate.sh --all`，亦可 `--docs` / `--frontend` / `--backend` / `--runner` / `--desktop` 转发单端
  - 实现：`scripts/validate.mjs`（Node 单一实现），`validate-*.sh` 为其 POSIX 薄封装

### 6.4 禁止行为

- ❌ 不读文档直接编码
- ❌ 任务与现有需求/设计文档不符时，不经用户确认直接出方案或编码
- ❌ 用户确认需求变更后，不更新文档直接编码
- ❌ 涉及页面样式/布局/交互/视觉状态/响应式/动效变更时，未先更新 `prototype/` 原型并经用户确认就编码
- ❌ 不探查现有代码直接新建文件
- ❌ 不输出方案直接动手
- ❌ 编码完成后不验证（lint/typecheck/test）
- ❌ 验证失败后不修复直接交付
- ❌ 一个提交混合多个不相关变更
- ❌ 不提交就声称完成
- ❌ 不运行本端验证脚本（`scripts/validate-docs.sh` / `scripts/validate-web.sh` / `scripts/validate-backend.sh` / `scripts/validate-runner.sh` / `scripts/validate-desktop.sh`）就提交
- ❌ 非必要不打开浏览器

---

## 7. 参考文档优先级

当信息冲突时，以更高优先级为准：

1. **`docs/00-spec/`** — 工程规范（最高，不可违背）
2. **`docs/03-architecture/*.md`** — 架构设计与技术选型依据  
3. **`docs/04-detailed-design/*.md`** + **`docs/02-high-level-design/*.md`** — 业务逻辑与数据流依据  
4. **`docs/01-requirements/*.md`** — 功能性需求来源  
5. **`docs/05-interaction-design/*.md`** — 前端页面行为参考  
6. **同层邻接代码** — 实现细节风格的参考（次于文档）

> 若规范未覆盖，参考同模块已实现的类似功能。

---

## 8. 沟通与协作

- 所有 API 变更应先后端后前端，通过 OpenAPI 文档同步（`springdoc-openapi`）。  
- 跨端消息格式（WebSocket）需前后端共同确认 handler 匹配。  
- 若遇不确定性，优先查阅 `docs/00-spec/` 或向用户提问，不要臆断。
- 分支策略：`master` ← `develop` ← `feature/*` / `fix/*` / `hotfix/*` / `release/*`，所有合并走 PR。

---
