# 质量保障规范

**文档版本**：V1.0
**日期**：2026-09-24
**状态**：已发布

---

## 1. 质量门禁原则

质量门禁分为三类：

| 类型 | 含义 | 失败行为 |
| --- | --- | --- |
| Blocking | 编译、类型、安全或核心行为错误 | 禁止合并 |
| Advisory | 风险提示或非核心质量问题 | 记录并限期处理 |
| Informational | 趋势、覆盖率和文档提示 | 不阻断当前合并 |

本文定义目标门禁。只有在仓库脚本、CI 或测试配置中实际配置后，才能将目标描述为“已强制执行”。

## 2. 代码检查

| 范围 | 工具 | 要求 | 当前状态 |
| --- | --- | --- | --- |
| 前端格式 | Prettier | 统一格式 | 以项目脚本为准 |
| 前端质量 | ESLint + Vue ESLint | Blocking | `pnpm run lint` |
| 前端类型 | TypeScript / vue-tsc | Blocking | `pnpm run typecheck` |
| 前端测试 | Vitest | Blocking | `pnpm run test:unit` |
| 后端编译 | Maven Compiler | Blocking | `mvn test` / `mvn verify` |
| 后端测试 | JUnit 5 / Spring Boot Test | Blocking | `mvn test` |
| 依赖与安全扫描 | 依赖漏洞、Secret、许可证扫描 | 目标门禁 | 以实际 CI 配置为准 |

`web/eslint.config.mjs` 中的层级门禁是前端架构检查的一部分，不能被普通代码审查替代。

本规范不将 SpotBugs、ArchUnit 和 JaCoCo 作为强制门禁；相关代码通过编译、单元/集成测试、依赖扫描、契约检查和人工审查保障。若未来重新引入，必须单独记录原因、配置和验收标准。

## 3. 测试策略

| 层级 | 目标 | 主要内容 | 要求 |
| --- | --- | --- | --- |
| 单元测试 | 核心业务逻辑 | Service、composable、纯函数、数据组装 | 必须覆盖正常和异常分支 |
| 组件测试 | UI 行为 | 渲染、交互、加载、空态、错误态 | 关键组件必须覆盖 |
| API 测试 | 契约和授权 | MockMvc/OpenAPI、响应、分页、错误码、越权 | 变更接口必须覆盖 |
| 契约测试 | 前后端一致性 | OpenAPI JSON 与前端生成类型 | 契约基线存在时必须执行 |
| E2E | 核心流程 | 登录、空间切换、项目编辑、协作 | 核心流程按发布风险执行 |
| 安全测试 | 认证和隔离 | Token、作用域、WebSocket、越权 | 高风险变更必须执行 |
| 性能测试 | 关键路径 | 分页、列表、协作和导入导出 | 有容量风险时执行 |

测试工具必须锁定在项目依赖或 CI 环境中。Postman、Cypress、Playwright 等候选工具不能同时作为“强制工具”而不说明实际选择。

## 4. 覆盖率

- 核心模块覆盖率目标为 **不低于 70%（C8）**。
- 覆盖率范围必须明确：全仓库、核心模块或变更模块。
- 新增或修改的核心逻辑不得通过删除测试、排除目录或降低阈值绕过门禁。
- 前端阈值已配置于 `web/vite.config.ts`：核心范围 `src/**`（排除 `src/main.ts` 应用引导入口——由 E2E 与发布验收覆盖；`src/types/**` 纯类型声明——无运行时代码；测试文件自身不计入），lines / functions / branches / statements 任一低于 70% 即失败；`pnpm run test:unit` 内联 `--coverage`，本地门禁与 CI（随 QA-002）执行同一阈值，报告输出至 `web/coverage`（text / html / clover / json，已 gitignore）。
- 后端覆盖率**未配置**（QA-006 已决定不引入 JaCoCo，不作为门禁），对外报告必须标记“未配置”，不得写成“已通过”。
- 当前如果尚未配置 Vitest/JUnit 覆盖率阈值，必须在报告中标记为“未配置”，不能写成“已通过”。
- 覆盖率报告应随 CI 或验证产物保存。

## 5. 前端测试要求

- 纯函数、composable、Store 和请求适配器使用单元测试。
- 组件测试必须覆盖加载、空数据、错误、权限不足和提交中状态。
- 权限不足状态仅适用于存在权限门禁的模块；功能测试、需求管理、接口测试、缺陷管理、AI 能力 5 个业务模块免 RBAC 权限码校验，不设权限状态分支，无需覆盖该状态（见 `docs/00-spec/40-security/01-security.md` §3.4）。
- API service 测试必须断言 `Result` 解包、业务错误和 HTTP 错误。
- 时间处理测试必须覆盖 UTC `Z`、带 offset、无时区兼容输入、非法输入和浏览器时区变化。
- 涉及页面样式、布局、交互、视觉状态、响应式行为或动效的变更，必须先更新 `prototype/` 原型并经用户确认后再编码；验证时需对照已确认原型记录验收结果。
- 滚动和响应式行为按 `docs/00-spec/50-ui/03-scroll-container.md` 由用户人工验收，交付时询问用户验收结果。

示例：

```ts
it('加载失败时保留可重试状态', async () => {
  const wrapper = mount(UserList)
  await wrapper.find('[data-test="retry"]').trigger('click')
  expect(wrapper.text()).toContain('加载失败')
})
```

## 6. 后端测试要求

- Service 测试必须覆盖权限、状态流转、事务和异常分支。
- Controller 测试必须验证参数校验、响应包装和授权边界。
- Mapper 测试必须验证 Wrapper 条件、分页、影响行数和逻辑删除。
- C11 必须验证更新载荷、显式置空和并发冲突。
- 跨作用域的资源访问必须有越权测试。
- WebSocket 测试必须覆盖连接鉴权、房间权限、编辑权限和错误帧。

示例中的类型、类名和构造方式必须与当前代码一致；无法编译的伪代码必须明确标注。

## 7. 契约和安全检查

API 变更必须验证：

- `Result.code/msg/data`；
- `pageNo/pageSize` 和 `list/total`；
- 10 位错误码（框架全局错误码 0–999，如 401 / 403 / 423 / 429 / 500，除外）；
- 认证、匿名接口和作用域上下文；
- OpenAPI 与前端生成类型；
- SSE、文件和 WebSocket 的特殊响应。

安全变更必须验证：

- 管理端接口不能只依赖前端路由守卫；
- 作用域越权访问被拒绝；
- Token、密码、API Key 和连接信息不出现在日志；
- 生产环境没有默认密钥；
- 外部 URL、文件上传和 WebSocket Origin 受到限制。

## 8. 本地验证命令

```bash
# 前端
cd web
pnpm run lint
pnpm run typecheck
pnpm run test:unit

# 后端
cd server
mvn test
mvn verify

# 统一编排（全量）
bash scripts/validate.sh --all

# 按端（各端 agent 提交前只运行本端）
bash scripts/validate-docs.sh
bash scripts/validate-web.sh
bash scripts/validate-backend.sh
bash scripts/validate-runner.sh
```

Windows 无 bash 时改用等价命令（同一实现 `scripts/validate.mjs`）：

```powershell
node scripts/validate.mjs --all
node scripts/validate.mjs --docs
node scripts/validate.mjs --frontend
node scripts/validate.mjs --backend
node scripts/validate.mjs --runner
```

`runner/` 门禁执行 `typecheck`、`build`、`test` 与 `test:browser`（浏览器缺失时显式失败，不跳过）；
不设桌面壳（`--desktop`）门禁，平台仅单一 Web 形态。

脚本实际行为以 `scripts/validate.mjs` 为准，`scripts/validate-*.sh` 与编排器 `scripts/validate.sh` 是其 POSIX 薄封装，两端命令行为一致。若脚本尚未覆盖覆盖率、静态分析或安全扫描，应补充实现或降低文档中的门禁表述。

## 9. 质量红线

以下情况不得合并：

- 编译、类型检查或核心测试失败；
- 引入前端 `any` 或无理由的类型逃逸；
- Controller 出现业务逻辑；
- 业务异常绕过统一错误码；
- 上下文边界违反对应业务详细设计，或服务端未校验上下文归属；
- 数据库出现物理外键或缺少 C5 字段；
- 覆盖率低于已配置的核心模块阈值；
- 生产配置提交可预测密钥；
- 认证、授权、作用域隔离或实时连接权限存在已知高风险绕过；
- 敏感信息进入日志、审计或错误响应。

## 10. 缺陷和例外

- 测试失败不得通过删除断言、跳过测试或扩大排除范围解决。
- 紧急修复可以先走 hotfix 流程，但仍必须完成最小回归和风险评估。
- 质量例外必须记录范围、原因、批准人、失效时间和补救计划。
- 质量门禁的例外不能由个人口头决定。

## 11. 参考

- API 契约：`docs/00-spec/20-contracts/01-api.md`
- 安全基线：`docs/00-spec/40-security/01-security.md`
- 构建与 CI：`docs/00-spec/30-quality-delivery/03-deploy.md`
- AI 任务流程：`docs/00-spec/00-governance/02-task-template.md`

## 12. 修改记录

| 版本 | 日期 | 说明 |
| --- | --- | --- |
| V1.0 | 2026-11-18 | 补建修改记录；明确组件测试的「权限不足」状态覆盖不适用于免 RBAC 权限码校验的 5 个业务模块 |
| V1.0 | 2026-11-24 | 前端测试要求补充 UI 原型闸门：样式/布局/交互/视觉状态/响应式/动效变更先改 `prototype/` 并经确认后编码 |
| V1.0 | 2026-11-30 | 统一编排新增 `--runner` / `--desktop` 及对应 POSIX 薄封装，登记执行端与桌面壳的门禁命令 |
| V1.0 | 2026-12-22 | 移除桌面壳门禁 `--desktop` / `validate-desktop.sh`，保留 `runner/` 门禁并明确平台仅单一 Web 形态（§8） |

---

## 修改记录

| 版本 | 日期 | 说明 |
| --- | --- | --- |

---

**文档结束**
