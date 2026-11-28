# RoboTest Runner（执行端）

独立 npm 包，与 `web/`、`server/`、`desktop/` 并列，**不参与两端构建链**。职责严格遵循
`docs/04-detailed-design/09-runner/02-runner-core.md`：只执行、只观察、只上报；不决策、不判定、
不持模型凭据与业务长期密钥。

## 当前阶段（首轮 P0 / WP-0.1 + WP-4.1 前置）

已就绪：

- 协议帧、失败原因码、15 个执行原语、观察结构的类型与校验（详设 3.2）；
- origin 白名单、动作白名单、`evaluate` 本地护栏、内存凭据映射与统一脱敏；
- 会话控制器（帧驱动）与可注入通道接口，配套本地回环通道测试替身；
- 本地固定契约页与契约测试（不依赖真实服务端、不依赖浏览器）。

未就绪（**有意留空，等待契约或批准，不臆造**）：

- **Playwright 依赖待团队过会批准**（计划 §2.5 / WP-0.1）：当前**未引入**该包及其锁文件项；需它的浏览器用例停放 `test/pending/`，不参与默认构建与测试；
- 真实 `wss://{server}/ws/runner` 传输适配器与握手鉴权对接（等待 Server P3 契约）；
- 浏览器动作执行器与 CDP 观察采集的完整实现；
- 截图上传、预置动作定位解析的浏览器侧执行。

> 不提供任意目标导航、任意脚本执行或漏洞利用能力：`navigate` 仅接受 `originWhitelist` 内的 origin，
> `evaluate` 默认关闭且 `readOnly=true` 时强制关闭，动作只接受服务端下发的帧。

## 命令

```bash
pnpm install                  # 仅安装构建工具 typescript / @types/node，无 Playwright 等运行时依赖
pnpm run typecheck            # 类型检查（strict，禁止 any）
pnpm run test                 # 协议 / 护栏 / 会话契约测试（node:test，无需浏览器）
pnpm run build                # 产物 dist/
```

> **Playwright 依赖待批准**：`test/pending/fixed-page.browser.test.ts` 只保留浏览器用例意图，
> 未被编译、未被默认测试发现。过会批准且完成 WP-0.2 浏览器安装后再接入并实际执行；
> 接入并真实通过前，不把该路径记为已验证。

## 边界

- 只改 `runner/`；服务端通道契约由 `docs/04-detailed-design/09-runner/02-runner-core.md` 单一事实源定义；
- 上下文与业务数据不进 URL、不进 Runner 配置；Runner 配置只含通道地址、注册标识、注册凭据与运行参数；
- 凭据仅内存持有、按用例授予、切换 / 到期 / 批次结束即清零，不落盘、不写日志、不进回传帧。
