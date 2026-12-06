# RoboTest Runner（执行端）

独立 npm 包，与 `web/`、`server/`、`desktop/` 并列，**不参与两端构建链**。职责严格遵循
`docs/04-detailed-design/09-runner/02-runner-core.md`：只执行、只观察、只上报；不决策、不判定、
不持模型凭据与业务长期密钥。

## 当前阶段（首轮 P0 / WP-0.1 + WP-4.1 前置）

已就绪：

- 协议帧、失败原因码、15 个执行原语、观察结构的类型与校验（详设 3.2）；
- 动作枚举白名单、`evaluate` 本地护栏、内存凭据映射、下载拦截与统一脱敏；
- 会话控制器（帧驱动）与可注入通道接口，配套本地回环通道测试替身；
- 批次帧关联：所有批次帧携带 `sessionId`，`observe.result` 原样回传 `requestId`、`action.result` 原样回传 `budgetSeq`；不匹配、重复及会话结束后迟到的回执一律不推进状态；
- 会话启动令牌验签与绑定防重放：仅信任启动表中的 Ed25519 公钥，校验 `iss`/`aud`/TTL 与连接、任务、模式、归属绑定，同连接已消费的 `sessionId` 不再受理，断连或换 nonce 即作废旧会话状态；
- 截图上传客户端：复用既有 `POST /api/files`（multipart 字段 `file`）与桌面壳注入的登录态 JWT，从响应取文件资源 UUID 作为 `screenshotRef`；上传失败或无 token 时不生成假引用，并通过可注入上传器接入会话控制器；
- 本地固定契约页与契约测试（不依赖真实服务端、不依赖浏览器）。

未就绪（**有意留空，等待契约，不臆造**）：

- 真正可派发的批次处理：CLI 控制面仍注册 `v1`，`v2` 仅以常量导出供后续接线；
- 真实 `{ws|wss}://{server}/ws/runner` 传输适配器与握手鉴权对接（等待 Server P3 契约）；
- 浏览器动作执行器与 CDP 观察采集的完整实现；
- 浏览器侧截图字节采集与 `grounded` 画框标注、预置动作定位解析；上传客户端已就绪但不接触对象存储。

依赖状态：用户已明确授权引入必要的新依赖，`playwright@1.65.1` 作为正式依赖纳入
`package.json` 与锁文件，用于本地固定回环页的普通 UI 验证（计划 §2.5 / WP-0.1）。
浏览器缺失时 `test:browser` 显式失败而非跳过，不把未执行当成通过。

> 仅在部署方授权的自有产品 UI 测试目标上运行：不做目标 origin 白名单校验，不提供任意脚本执行或漏洞利用能力；
> `evaluate` 默认关闭且 `readOnly=true` 时强制关闭，动作只接受服务端下发的帧。

## 命令

```bash
pnpm install                          # 安装 typescript / @types/node / playwright
pnpm exec playwright install chromium # 安装本地浏览器（仅用于固定页验证）
pnpm run typecheck                    # 类型检查（strict，禁止 any）
pnpm run test                         # 协议 / 护栏 / 会话契约测试（node:test，无需浏览器）
pnpm run test:browser                 # 本地固定页 Chromium 用例（须先装浏览器）
pnpm run build                        # 产物 dist/
```

> **验证口径**：`pnpm run test` 与 `pnpm run test:browser` 分别执行，浏览器用例只在
> `http://127.0.0.1` 回环固定页上做普通 UI 观察验证。浏览器未安装或启动失败时该命令
> **失败**，不跳过、不冒充通过；不访问任意目标、不执行任意脚本、不做攻击性自动化。

## 边界

- 只改 `runner/`；服务端通道契约由 `docs/04-detailed-design/09-runner/02-runner-core.md` 单一事实源定义；
- 上下文与业务数据不进 URL、不进 Runner 配置；Runner 配置只含通道地址、注册标识、批次令牌验签配置与运行参数；`cli` 无注册凭据，`desktop-hosted` 的业务 access token 仅经 stdin 注入；
- 凭据仅内存持有、按用例授予、切换 / 到期 / 批次结束即清零，不落盘、不写日志、不进回传帧。
