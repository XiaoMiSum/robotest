# server 侧 Runner 对接契约（WP-3.1）

**文档版本**：V1.0
**日期**：2026-11-28
**状态**：起草中

---

## 1. 契约地位与单一事实源

本文只把已发布设计中的服务端实现口径收口为 Runner / 前端可对接的契约，**不新增帧、字段、错误码或表结构**。协议与业务规则仍以下列文档为单一事实源：

| 主题 | 单一事实源 |
| ---- | ---------- |
| 帧、字段、原因码、握手凭据、租约心跳 | `docs/04-detailed-design/09-runner/02-runner-core.md` 3、4.7、6.2–6.3 |
| 服务端通道、分派、准入、前置校验、实例表 | `docs/04-detailed-design/03-function-testing/09-ai-ui-testing.md` 2.1.4、2.3、3.7、3.12、4.1 |
| 非浏览器客户端握手例外 | `docs/04-detailed-design/03-realtime-websocket.md` 3.2；`docs/00-spec/20-contracts/03-realtime-protocol.md` 2.2 |
| 工作包边界 | `docs/06-implementation-plan/08-ai-ui-testing-plan.md` WP-3.1、WP-5.1、WP-7.1 |

冲突时以上述文档为准；本文与实现不一致时先修实现，不得据此扩展协议。

## 2. 通道与部署边界

| 项 | 契约 |
| ---- | ---- |
| 端点 | `wss://{server}/ws/runner`（与主服务同端口，默认 58080；本地 Vite `/ws` 代理透传） |
| 隔离 | 不复用 `/ws/documents` 的 migoo 端点、`WebSocketAuthInterceptor`、`MiGooWebSocketHandler` 或按用户路由的 `DistributedWebSocketSessionManager`；连接注册表按 `runner_id` 路由 |
| 方向 | Runner 出站长连接；服务端不反向寻址 Runner |
| 上下文 | 握手与所有 Runner 帧均不携带 `X-Active-Workspace` / `X-Active-Project`；注册为部署级行为。批次归属仅由 `owner_id` 与服务端任务上下文决定（C4） |
| 部署形态 | V1 单节点。`robotest.runner.multi-node=true` 时启动失败；多节点粘性路由 / 跨节点转发为升级项 |
| Origin | 未配置 `robotest.runner.allowed-origins` 时不校验（非浏览器客户端）；配置后仅放行清单内 Origin，禁止 `*`；缺失 Origin 的 CLI 连接允许 |
| 日志 | 仅记录帧类型 / `runnerId` / `budgetSeq` 等元数据；凭据、观察、JS 源码、密码明文不落日志与异常堆栈 |

## 3. 握手鉴权（建连前）

`Authorization` 头提交注册凭据，规范形式 `Authorization: Bearer <credential>`（兼容无前缀原值，不作为协议扩展）：

| 凭据 | 类型判定 | 校验 | 登记归属 |
| ---- | -------- | ---- | -------- |
| `ownerToken` | JWT（框架 `JwtTokenProvider` 验签） | `aud=runner`、`mode=desktop-hosted`、`sub` 为 UUID、`exp-iat≤600s`、`jti` 非空且一次性消费、未进入撤销名单 | `owner_id=sub` |
| `sharedKey` | 非 JWT | 与 `robotest.runner.shared-key` 常量时间比对；非空、未吊销 | `owner_id=null` |

- 校验失败直接拒绝握手（HTTP 401），不创建连接面、不回 `error` 帧；成功 / 失败均记部署级审计日志，不含凭据原文。
- 凭据类型决定期望 `mode`：`ownerToken ↔ desktop-hosted`、`sharedKey ↔ cli`；首帧 `register` 声明不一致时立即关闭连接（`POLICY_VIOLATION`），不回 `register.ack`、不落注册表。模式只能在首帧获知，因此交叉校验发生在建连后的第一帧之前，不做异步补鉴权。
- `sharedKey` 为部署级注册密钥（≥256 bit 随机、90 天轮换、可即时吊销 `robotest.runner.shared-key-revoked=true`），不授予业务权限；**通过握手不等于准入通过**。
- `ownerToken` 由桌面版登录会话签发，服务端只验证、不签发；登出撤销未消费令牌的调用点由 WP-7.1 / 认证链路接入（服务已提供按用户 / 按 `jti` 撤销入口）。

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

会话启动与结束下行已接入，批次提交仍受能力硬闸阻断。服务端可以将 `v2` 的 `session.ready`、`initial_actions.result`、`action.result`、`observe.result`、`session.closed` 关联到单次内部等待；无对应等待或关联不匹配时丢弃。匹配的归属或只读准入拒收结束启动等待；其他批次错误及 `trajectory.hint` 仍待执行器接入。`v1` 收到批次回执按非支持帧处理。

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

1. 在线空闲且通过共享准入的 `cli` 实例（按 `last_heartbeat_at` 最新优先）；
2. 提交人本人在线空闲的 `desktop-hosted` 实例；
3. 均不存在 → `1000011042 no_runner`；有在线但全忙 → `1000011045 runner_busy`，V1 不排队。
4. 抢占与任务行创建由调用方在同一事务完成；失败整笔回滚。

### 5.3 共享准入（表 `ai_runner_admission`，唯一配置事实源）

- 按 `(runner_id, environment_id, credential_alias)` 校验 `enabled=true`、`read_only_verified=true`、`expires_at` 未过期，并要求 `trust_domain` 与部署配置一致；`trust_domain` 通过 `robotest.runner.trust-domain` 提供（实例表无该列），为空时共享实例一律不准入（fail-closed）。
- 无适配准入行时不分派共享实例，回退提交人专属实例；凭据只授予已验收账号，`readOnly=true` 时 `evaluate` 关闭（WP-5 执行期消费）。
- 预检快照无环境与账号上下文：按“该共享实例是否存在任一有效准入行”估算可用性；**该估算不替代本批次全量账号与只读准入的精确校验**——提交事务内仍须按本批次的环境、所需账号集合与只读准入逐条校验（见 `docs/04-detailed-design/03-function-testing/09-ai-ui-testing.md` 3.8），预检只提示、不阻断。

### 5.4 预检容量快照（`GET /api/project/plans/:id/ai-exec/precheck` 的 `runner` 字段，WP-5 接线）

```json
{ "available": true, "busy": false, "preferred": "cli", "count": 2, "capacity": 2, "busyCount": 0 }
```

- `count` / `capacity` / `busyCount` 来自注册表与 `ai_runner_instance` 实时查询（含心跳新鲜度、租约状态与准入过滤）；空闲判据同时要求**存在仍打开的活动连接**，仅表记录 `online` 不计入真实容量，不得写死。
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

`POST /api/ai/runner/screenshots` 使用 `session.start` 下发的独立上传授权，接口契约见 Runner 详设 3.3.2。当前提交硬闸关闭执行能力，现有客户端不会获得上传凭据。

| 配置 | 环境变量 | 默认 | 说明 |
| ---- | -------- | ---- | ---- |
| `robotest.runner.shared-key` | `RUNNER_SHARED_KEY` | 空 | 部署级注册密钥；空值拒绝所有 `cli` 握手 |
| `robotest.runner.shared-key-revoked` | `RUNNER_SHARED_KEY_REVOKED` | `false` | 即时吊销；已建连接在下一次心跳被拒并断开 |
| `robotest.runner.trust-domain` | `RUNNER_TRUST_DOMAIN` | 空 | 共享准入信任域，空值 fail-closed |
| `robotest.runner.allowed-origins` | `RUNNER_ALLOWED_ORIGINS` | 空 | 逗号分隔；空 = 不校验，禁止 `*` |
| `robotest.runner.lease-ttl-seconds` | `RUNNER_LEASE_TTL_SECONDS` | `120` | 租约时长 |
| `robotest.runner.heartbeat-timeout-seconds` | `RUNNER_HEARTBEAT_TIMEOUT_SECONDS` | `60` | 失活阈值 |
| `robotest.runner.sweep-interval-ms` | `RUNNER_SWEEP_INTERVAL_MS` | `15000` | 租约 / 心跳清扫周期 |
| `robotest.runner.multi-node` | `RUNNER_MULTI_NODE` | `false` | 显式声明多节点部署；启动时保护性失败 |

## 8. 实现状态（WP-3.1 已实现 / 待办）

### 8.1 本工作包已实现

| 能力 | 落点 |
| ---- | ---- |
| `/ws/runner` 独立 WSS 端点与握手前鉴权 | `RunnerWebSocketConfigurer`、`RunnerHandshakeInterceptor`、`RunnerCredentialAuthenticator` |
| 首帧模式错配 / 协议版本 / 身份冲突 fail-closed | `RunnerHandler`（不匹配即关闭、不注册、不回 ack）、`RunnerInstanceServiceImpl.register` |
| 跨 owner / mode 重用 `runnerId` 拒绝 | `RunnerInstanceServiceImpl.register`：已存在实例身份不一致返回空，不改写归属 |
| 连接注册表按 sessionId 条件摘除 | `RunnerConnectionRegistry.removeIfCurrent`：旧连接关闭回调不动新连接 |
| 真实在线容量结合活动连接 | `RunnerConnectionRegistry.isActive` + `RunnerInstanceServiceImpl.precheck` / `dispatch` |
| 心跳续租、60s 失活摘除、120s 租约 | `RunnerBatchSessions` 仅为当前连接上已 ready 的匹配会话续租；`RunnerSweeper` 清扫 |
| 原子抢占、按租约所有者释放 | `AiRunnerInstanceMapper.tryAcquire` / `release` |
| 共享准入与专属兜底分派 | `RunnerInstanceServiceImpl.dispatch`、`AiRunnerAdmissionMapper.countValid` |
| precheck 容量快照 | `RunnerInstanceServiceImpl.precheck` |
| 本机实例查询 | `AiRunnerController` → `GET /api/ai/runner-instances/mine` |
| 批次会话启动 | `UiExecutionSessionStarter` 在提交事务之后发起；`RunnerBatchSessions` 绑定抢占时的 `v2` 连接并最多等待 10s；启动失败终止任务并按任务归属释放租约，不重派。批次能力闸保持关闭 |

### 8.2 待后续工作包 / 部署方补齐（非本包范围）

| 项 | 归属 |
| ---- | ---- |
| `ownerToken` 签发、登出撤销接线 | WP-7.1 / 认证链路（本包只验签、一次性消费与撤销入口） |
| `credential.grant` / 批次主循环 / 启动成功后的失活落存与在途动作取消 | WP-5 |
| 共享实例 mTLS / 网络层准入与账号配置 | 部署方 |
| 多节点粘性路由 / 跨节点会话转发 | 升级项（V1 显式配置启动失败） |
| Runner CLI / 桌面壳实现 | 另行实现（本包只提供服务端控制面） |

## 9. 依赖缺口（需后续工作包或部署方补齐）

1. `ownerToken` 签发端点与登出撤销接入：服务端已具备验签与撤销入口，签发与壳生命周期属 WP-7.1 / 认证链路。
2. 实例 `trust_domain` 无表列，按部署配置取值；运行前必须配置，否则共享实例不可分派。
3. 多节点检测无现成运行指标，以显式配置开关保护；正式多节点方案需粘性路由 / 跨节点转发。
4. `mode` 只能在首帧获知，握手阶段只能完成凭据验签，模式错配在首帧 fail-closed 关闭连接。
5. WP-3.1 不创建 / 终止批次；租约清扫释放的 `taskId` 需 WP-5 接入任务 `aborted` 与 `abort_meta`。
