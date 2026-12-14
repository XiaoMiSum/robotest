# server 侧 Runner 对接契约（WP-3.1）

**文档版本**：V1.0
**日期**：2026-12-05
**状态**：起草中

---

## 1. 契约地位与单一事实源

本文只把已发布设计中的服务端实现口径收口为 Runner / 前端可对接的契约，**不新增帧、字段、错误码或表结构**。协议与业务规则仍以下列文档为单一事实源：

| 主题 | 单一事实源 |
| ---- | ---------- |
| 帧、字段、原因码、握手凭据、租约心跳 | `docs/04-detailed-design/09-runner/02-runner-core.md` 3、4.7、6.2–6.3 |
| 服务端通道、分派、前置校验、实例表 | `docs/04-detailed-design/03-function-testing/09-ai-ui-testing.md` 2.1.4、2.3、3.7、3.12、4.1 |
| 非浏览器客户端握手例外 | `docs/04-detailed-design/03-realtime-websocket.md` 3.2；`docs/00-spec/20-contracts/03-realtime-protocol.md` 2.2 |
| 工作包边界 | `docs/06-implementation-plan/08-ai-ui-testing-plan.md` WP-3.1、WP-5.1、WP-7.1 |

冲突时以上述文档为准；本文与实现不一致时先修实现，不得据此扩展协议。

## 2. 通道与部署边界

| 项 | 契约 |
| ---- | ---- |
| 端点 | `{ws|wss}://{server}/ws/runner`（与主服务同端口，默认 58080；本地 Vite `/ws` 代理透传） |
| 隔离 | 不复用 `/ws/documents` 的 migoo 端点、`WebSocketAuthInterceptor`、`MiGooWebSocketHandler` 或按用户路由的 `DistributedWebSocketSessionManager`；连接注册表按 `runner_id` 路由 |
| 方向 | Runner 出站长连接；服务端不反向寻址 Runner |
| 上下文 | 握手与所有 Runner 帧均不携带 `X-Active-Workspace` / `X-Active-Project`；注册为部署级行为。实例类型与归属由 `mode` + `owner_id` 表达；批次归属由服务端任务上下文决定（C4） |
| 部署形态 | V1 单节点。`robotest.runner.multi-node=true` 时启动失败；多节点粘性路由 / 跨节点转发为升级项 |
| Origin | WebSocket 握手层部署白名单：未配置 `robotest.runner.allowed-origins` 时不校验（非浏览器客户端）；配置后仅放行清单内 Origin，禁止 `*`；缺失 Origin 的 CLI 连接允许。该配置与批次浏览器导航无关，批次不做目标 origin 校验 |
| 日志 | 仅记录帧类型 / `runnerId` / `budgetSeq` 等元数据；凭据、观察、JS 源码、密码明文不落日志与异常堆栈 |

## 3. 握手鉴权（建连前）

`desktop-hosted` 在 `Authorization: Bearer <access token>` 头提交登录态业务 access token（兼容无前缀原值，不作为协议扩展）；`cli` 公共实例**不带 `Authorization` 头**：

| 凭据 | 类型判定 | 校验 | 登记归属 |
| ---- | -------- | ---- | -------- |
| 业务 `access token` | JWT（框架 `JwtTokenProvider` 验签） | 有效签名、未过期、`sub` / `userId` 为 UUID（不设 runner 专用 `aud` / `type` / TTL / `jti` 约束） | `owner_id=sub`，`mode=desktop-hosted` |
| 无凭据 | 无 `Authorization` 头 | 直接放行 | `owner_id=null`，`mode=cli` |

- 带凭据但校验失败直接拒绝握手（HTTP 401），不创建连接面、不回 `error` 帧；成功 / 失败均记部署级审计日志，不含凭据原文。
- 凭据存在性决定期望 `mode`：带有效 token ↔ `desktop-hosted`，无 token ↔ `cli`；首帧 `register` 声明不一致时立即关闭连接（`POLICY_VIOLATION`），不回 `register.ack`、不落注册表。模式只能在首帧获知，因此交叉校验发生在建连后的第一帧之前，不做异步补鉴权。
- 注册身份只决定实例类型与归属，不构成任何环境 / 账号访问授权；公共实例无注册凭据、无 mTLS / 网络层准入门槛。

## 4. 帧契约（WP-3.1 实现范围）

统一信封：文本帧 JSON `{ "type": string, "payload": object, "ts": ISO-8601 UTC }`。

注册接受 `v1` 和 `v2`，两个版本均可保持控制连接。批次预检与分派仅统计当前连接协商为 `v2` 的实例；批次提交仍受执行能力硬闸约束。协议版本由实现固定，旧 `RUNNER_PROTOCOL_VERSION` 不再参与协商。

### 4.1 服务端 ← Runner

| type | payload | WP-3.1 行为 |
| ---- | ------- | ----------- |
| `register` | `{ mode, protocolVersion, runnerId? }` | 建连后首帧，仅一次；`runnerId` 为空时服务端生成 UUID（≤64 字符），重连时复用原值；按 `runner_id` upsert 注册表并置 `online`；回 `register.ack` |
| `heartbeat` | `{ runnerId, status }`（`idle` / `busy`；批次 `busy` 附 `sessionId`，可附 `caseIdx/stepIdx/actionSeq`） | 刷新 `last_heartbeat_at`；仅当前 `v2` 连接上已就绪且会话匹配的 `busy` 心跳为对应任务续租。 |

### 4.2 服务端 → Runner

| type | payload | 触发 |
| ---- | ------- | ---- |
| `register.ack` | `{ runnerId, owner, protocolVersion, connectionNonce? }` | `register` 校验通过；`owner` 为 `owner_id` 字符串或 `null`（共享）；`v2` 返回本次注册生成的 nonce |
| `error` | `{ code, message }` | `protocolVersion` 不兼容 → `PROTOCOL_VERSION`；结构非法 / 未声明帧 → `WS_PROTOCOL_INVALID`；消息已脱敏 |

### 4.3 明确不实现（WP-5 / WP-4 边界）

会话启动与结束下行已接入，批次提交仍受能力硬闸阻断。服务端可以将 `v2` 的 `session.ready`、`initial_actions.result`、`action.result`、`observe.result`、`session.closed` 关联到单次内部等待；无对应等待或关联不匹配时丢弃。匹配的归属拒收结束启动等待；其他批次错误及 `trajectory.hint` 仍待执行器接入。`v1` 收到批次回执按非支持帧处理。

### 4.4 时序与超时

| 项 | 值 |
| ---- | ---- |
| Runner 心跳周期 | 15s（Runner 侧实现） |
| 失活摘除 | 60s 无心跳 → `status=offline`，释放租约 |
| 租约 TTL | 120s（`leaseTtlSec` 默认，会话中由心跳续期） |
| `session.ready` 有界等待 | ≤10s（WP-5 消费，本包不实现） |
| 断线 | 注册表摘除连接；DB 置 `offline` 并清 `current_task_id` / `lease_expires_at` |

## 5. 注册表、容量与分派

### 5.1 实例状态（表 `ai_runner_instance`，无新增列）

- `status=online` 且 `last_heartbeat_at` 未超过 60s 才进入分派池；忙闲由 `current_task_id` 与未过期租约派生（V1 `capacity=1`）。
- `register` upsert 只更新 `mode` / `owner_id` / `status` / `protocol_version` / `last_heartbeat_at`，不清空已有租约；断连与清扫才释放。
- 原子抢占：`WHERE status='online' AND current_task_id IS NULL AND (lease_expires_at IS NULL OR lease_expires_at < now)` 条件 UPDATE 写入 `current_task_id` + `lease_expires_at`；影响 0 行视为忙。释放按 `WHERE id=? AND current_task_id=?` 条件更新，避免误释他人租约。
- 租约到期未续租：实例摘除并释放，占用批次转 `aborted` / `abort_meta` 的落存动作属于 WP-5；本包只返回被释放的 `taskId` 列表供其消费，不改写任务表。

### 5.2 分派顺序（WP-5 调用入口已提供，本包不创建任务）

1. 在线空闲的 `cli` 公共实例（按 `last_heartbeat_at` 最新优先）；
2. 提交人本人在线空闲的 `desktop-hosted` 实例；
3. 均不存在 → `1000011042 no_runner`；有在线但全忙 → `1000011045 runner_busy`，V1 不排队。两类实例均只按在线 / 连接 / 空闲 / 租约可用判断，不做环境、账号、信任域或准入过滤。
4. 抢占与任务行创建由调用方在同一事务完成；失败整笔回滚。

### 5.3 预检容量快照（`GET /api/project/plans/:id/ai-exec/precheck` 的 `runner` 字段，WP-5 接线）

```json
{ "available": true, "busy": false, "preferred": "cli", "count": 2, "capacity": 2, "busyCount": 0 }
```

- `count` / `capacity` / `busyCount` 来自注册表与 `ai_runner_instance` 实时查询（含心跳新鲜度与租约状态，无准入过滤）；空闲判据同时要求**存在仍打开的活动连接**，仅表记录 `online` 不计入真实容量，不得写死。
- `available = count > 0`；`busy = count == 0 && busyCount > 0`；`preferred` 为 `cli` / `desktop-hosted` / `null`。
- 该快照只提示，不替代 `POST /api/ai/tasks` 提交时的强制校验。

## 6. 本机执行端查询（3.12）

`GET /api/ai/runner-instances/mine`：只返回当前登录用户持有的 `desktop-hosted` 实例，不接收工作空间 / 项目上下文头。

```json
{ "runnerId": "…", "mode": "desktop-hosted", "status": "online", "protocolVersion": "v1", "lastHeartbeatAt": "2026-11-28T03:00:00Z", "currentTaskId": null }
```

无实例返回 `data: null`；`status` 结合心跳新鲜度派生；`currentTaskId` 非空表示忙。前端轮询 5s 或由壳推送触发重查，面板不直连 Runner。

## 7. 配置项

批次启动令牌使用 `robotest.runner.batch-issuer`、`robotest.runner.batch-key-id` 和 `robotest.runner.batch-private-key`（Ed25519 PKCS#8 DER 的标准 Base64）。三项均不配置时禁止签发；仅配置部分字段时报错。私钥应由部署机密配置注入。

截图上传复用既有 `POST /api/files`（multipart 字段 `file`），由 Runner 使用桌面壳注入的登录态 JWT 提交，以返回的文件资源 UUID 作为 `screenshotRef`；服务端不新增 Runner 专用截图上传端点，也不再下发上传授权。

| 配置 | 环境变量 | 默认 | 说明 |
| ---- | -------- | ---- | ---- |
| `robotest.runner.allowed-origins` | `RUNNER_ALLOWED_ORIGINS` | 空 | WebSocket 握手层 Origin 白名单，逗号分隔；空 = 不校验，禁止 `*`；与批次浏览器导航无关 |
| `robotest.runner.lease-ttl-seconds` | `RUNNER_LEASE_TTL_SECONDS` | `120` | 租约时长 |
| `robotest.runner.heartbeat-timeout-seconds` | `RUNNER_HEARTBEAT_TIMEOUT_SECONDS` | `60` | 失活阈值 |
| `robotest.runner.sweep-interval-ms` | `RUNNER_SWEEP_INTERVAL_MS` | `15000` | 租约 / 心跳清扫周期 |
| `robotest.runner.multi-node` | `RUNNER_MULTI_NODE` | `false` | 显式声明多节点部署；启动时保护性失败 |
| `robotest.runner.batch-issuer` / `batch-key-id` / `batch-private-key` | `ROBOTEST_RUNNER_BATCH_*` | dev：`robotest-dev` / `dev` / 本地联调私钥；prod：空 | dev 内置值只与 desktop `--dev` 内置公钥配对，禁止用于共享或生产环境；未完整配置时禁止签发 |

## 8. 实现状态（WP-3.1 已实现 / 待办）

### 8.1 本工作包已实现

| 能力 | 落点 |
| ---- | ---- |
| `/ws/runner` 独立 WebSocket 端点与握手前验签（desktop-hosted 业务 token / cli 免鉴权） | `RunnerWebSocketConfigurer`、`RunnerHandshakeInterceptor`、`RunnerCredentialAuthenticator` |
| 首帧模式错配 / 协议版本 / 身份冲突 fail-closed | `RunnerHandler`（不匹配即关闭、不注册、不回 ack）、`RunnerInstanceServiceImpl.register` |
| 跨 owner / mode 重用 `runnerId` 拒绝 | `RunnerInstanceServiceImpl.register`：已存在实例身份不一致返回空，不改写归属 |
| 连接注册表按 sessionId 条件摘除 | `RunnerConnectionRegistry.removeIfCurrent`：旧连接关闭回调不动新连接 |
| 真实在线容量结合活动连接 | `RunnerConnectionRegistry.isActive` + `RunnerInstanceServiceImpl.precheck` / `dispatch` |
| 心跳续租、60s 失活摘除、120s 租约 | `RunnerBatchSessions` 仅为当前连接上已 ready 的匹配会话续租；`RunnerSweeper` 清扫 |
| 原子抢占、按租约所有者释放 | `AiRunnerInstanceMapper.tryAcquire` / `release` |
| 公共实例优先与专属兜底分派 | `RunnerInstanceServiceImpl.dispatch` |
| precheck 容量快照 | `RunnerInstanceServiceImpl.precheck` |
| 本机实例查询 | `AiRunnerController` → `GET /api/ai/runner-instances/mine` |
| 批次会话启动 | `UiExecutionSessionStarter` 在提交事务之后发起；`RunnerBatchSessions` 绑定抢占时的 `v2` 连接并最多等待 10s；启动失败终止任务并按任务归属释放租约，不重派。批次能力闸保持关闭 |

### 8.2 待后续工作包 / 部署方补齐（非本包范围）

| 项 | 归属 |
| ---- | ---- |
| `credential.grant` / 批次主循环 / 启动成功后的失活落存与在途动作取消 | WP-5 |
| 执行端部署在可信网络、目标系统为测试副本（全信任执行环境前提） | 部署方 |
| 多节点粘性路由 / 跨节点会话转发 | 升级项（V1 显式配置启动失败） |
| Runner CLI / 桌面壳实现 | 另行实现（本包只提供服务端控制面） |

## 9. 依赖缺口（需后续工作包或部署方补齐）

1. 多节点检测无现成运行指标，以显式配置开关保护；正式多节点方案需粘性路由 / 跨节点转发。
2. `mode` 只能在首帧获知，握手阶段只能完成业务 token 验签或无凭据放行，模式错配在首帧 fail-closed 关闭连接。
3. WP-3.1 不创建 / 终止批次；租约清扫释放的 `taskId` 需 WP-5 接入任务 `aborted` 与 `abort_meta`。

## 10. 修改记录

| 版本 | 日期 | 说明 |
| ---- | ---- | ---- |
| V1.0 | 2026-12-01 | 收敛执行端模型：公共实例免鉴权、桌面壳复用登录态业务 `access token` 握手验签取 `owner_id`；删除 `ownerToken` / `sharedKey` / 信任域 / 准入表与准入分派；删除批次目标 origin 白名单（WSS 握手层 Origin 白名单保留）；`readOnly` 仅保留关闭 `evaluate` 语义。 |
| V1.0 | 2026-12-05 | 通道端点放开为 `ws://` / `wss://`；截图上传改用既有 `POST /api/files` 与登录态 JWT，删除 Runner 专用截图上传端点与上传授权。 |
