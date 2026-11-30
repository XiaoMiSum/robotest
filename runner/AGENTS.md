# runner/AGENTS.md — 执行端约定

> 总则见根目录 `AGENTS.md`；通道协议单一事实源见
> `docs/04-detailed-design/09-runner/02-runner-core.md`。

## 定位

- 独立 npm 包（Node + TypeScript + Playwright），不进 `web/` / `server/` 构建链；Playwright 已获用户授权引入，仅限本地固定回环页 UI 验证；
- 只执行、只观察、只上报：不决策、不判定、不计预算、不持模型凭据与业务长期密钥；
- 服务端通道契约未就绪前不实现真实 WSS 传输，不用臆造字段补设计空缺。

## 核心约定

| 编号 | 规则 |
| ---- | ---- |
| R1 | 帧、原因码、15 执行原语、观察结构以 Runner 详设 3 为准；`done` 不在 Runner 实现 |
| R2 | `navigate` / `evaluate` / 全帧导航均校验 `originWhitelist`；越界回 `whitelist_violation` |
| R3 | 动作只允许详设 4.1 的 15 个执行原语；预置动作通道不接受 `evaluate`（`allowlist_violation`） |
| R4 | `evaluate` 默认关闭；`readOnly=true` 时**优先**强制关闭，回 `allow_evaluate_disabled` |
| R5 | 凭据内存持有、按用例授予、切换 / 到期 / 批次结束清零；明文不回传、不落日志、不进异常 |
| R6 | 日志与回传统一脱敏：密码值、`Authorization`、凭据帧内容一律 `***` |
| R7 | 不使用 `any`（`unknown` + 类型守卫）；注释只写 why |
| R8 | 仅对接授权的常规自有产品 UI 测试；禁止任意目标导航 / 任意脚本执行 / 漏洞利用自动化 |

## 验证与边界

- 本端命令：`bash scripts/validate-runner.sh`（Windows 无 bash 时 `node scripts/validate.mjs --runner`），依次执行 C7 + `pnpm run typecheck` + `pnpm run build` + `pnpm run test` + `pnpm run test:browser`；浏览器用例须先 `pnpm exec playwright install chromium`，缺失时显式失败，不跳过、不冒充通过；
- 只改 `runner/`；其他端目录与服务端 P3 契约由各自负责方推进；
- 提交按 C7，一个提交一件事，不 push。
