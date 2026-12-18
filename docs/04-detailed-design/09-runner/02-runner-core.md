# 软件测试平台——Runner 核心与通道协议

**文档版本**：V1.0  
**日期**：2026-12-05
**状态**：已发布

---

## 1. 引言

### 1.1 编写目的

定义执行端（Runner）的进程结构、通道协议与执行语义，为 Runner 开发与 AI 执行服务侧对接提供依据。**服务端 ↔ 执行端通道协议（帧、字段、原因码）以本文为单一事实源**，服务侧分册 `docs/04-detailed-design/03-function-testing/09-ai-ui-testing.md` 只消费不重复定义。

### 1.2 范围与对应设计

- 对应概设 `docs/02-high-level-design/03-function-testing/03-hld-ai-ui-testing.md` 第 2.1（总体架构与两条通道）、4.4（观察采集）、4.5（动作原语）、4.7（三层重试与执行 JS 护栏）、4.8（会话与凭据）、4.9（预置动作）节。
- 职责切分：**决策、判定、预算计数、落库全部在服务端**（服务侧分册）；本文只覆盖 Runner 侧的执行、观察、上报与本地护栏。Runner 不决策、不判定、不持有模型凭据与业务长期密钥。
- **实例边界**：公共 / 私有仅由 `mode` + `owner_id` 表达（`cli` 无归属、公共实例免鉴权注册；`desktop-hosted` 绑定用户），不设独立准入表，也不按环境、账号或信任域限制实例可承接的批次。公共实例不强制只读，写操作风险由目标账号权限与环境级开关承担；`readOnly=true` 下 `evaluate` 强制关闭（3.2.1、4.1、4.7）。这是全信任执行环境假设：执行端部署在可信网络、目标系统为测试副本属于部署前提，不是服务端准入约束。当前发布版本以桌面版托管为交付形态，不提供独立 Runner / CLI 部署；协议保留 `cli` 取值用于本地联调与兼容。本节约束只作用于 UI 执行批次，不改变 Runner 核心对其他任务类型的既有协议语义。
- **凭据边界**：Runner 不持有实例注册凭据——`cli` 握手不带任何凭据；`desktop-hosted` 仅持有桌面壳经 stdin 注入的登录态业务 `access token`，用于握手验签与取 `userId` 归属，不作为实例专用长期密钥；该 token 也用于文件域直传通道提交截图（申请上传意向 → presigned PUT → 确认；`cli` 无 token 时截图上传明确失败，不生成引用）。业务凭据（环境账号密码）不在 Runner 持久化，按用例短时授予、内存持有、即时清零（见 3.2.1、4.4）。批次令牌（`batchToken`）为服务端签发、单批次有效的凭据，与业务 `access token` 签名体系隔离。
- 对应需求 `docs/01-requirements/03-function-testing/03-srs-ai-ui-testing.md` 的 2.3（系统边界）、3.4（动作原语）、3.5（观察与证据）、3.8（凭据安全）。

### 1.3 定义与缩写

| 术语 | 定义 |
| ---- | ---- |
| 通道 | Runner 作为客户端出站连接服务端的 WebSocket 长连接（`ws://` / `wss://`），动作下发与观察回传的唯一通道 |
| 批次令牌 | `session.start` 前用于通道鉴权的短时凭据，由服务端签发、单批次有效 |
| 帧 | 通道上的一条 JSON 消息，`{ "type": "...", "payload": {...} }` |
| ref | 观察元素树中交互元素的临时引用（形如 `e12`），跨步稳定、DOM 真实变化后失效 |
| ref_hint | 预置动作中的稳健定位提示（可见文本 / placeholder / 简易选择器），与 ref 属不同执行通道 |
| 原因码 | 动作失败时 Runner 回传的失败分类枚举，服务端决策重试的输入 |

## 2. 数据设计

Runner **不使用数据库**（无 DB 实体，此为裁剪说明）；仅持本地状态，全部生命周期限定在批次内：

| 本地状态 | 存放 | 生命周期 |
| ---- | ---- | ---- |
| 会话状态 | 内存 | `session.start` 创建 → `session.end` 或断线超时销毁 |
| 凭据映射 | 内存（明文） | 收到 `credential.grant` 后持有，**用例切换 / 批次结束 / 令牌到期立即清零**；不落盘、不写日志、不进任何回传 |
| ref 映射表 | 内存 | 每次观察重建，stale 时失效 |
| 执行参数 | 内存 | 由 `session.start` 载荷下发（来源为所选环境 `exec_params`），Runner 不自行读库 |

**配置文件**（`runner.config`，进程级、与单个批次无关）仅含：服务端通道地址、Runner 注册标识、日志级别、headless 开关、网络出口代理（可选）、本地缓存目录（截图临时文件，批次结束清理），以及批次令牌验签配置 `batchTokenIssuer`（签发方）与 `batchTokenPublicKeys`（`kid → Ed25519 公钥 PEM` 信任表，见 3.3.1）。这些均为部署级配置，不绑定任何单个批次：**不含任何业务数据、不含模型凭据、不含环境账号密码、不含实例注册凭据。** `cli` 模式必须同时配置签发方与非空信任公钥表；`desktop-hosted` 模式的业务 `access token` 由桌面壳经 stdin 受控注入（不落配置文件、不进命令行参数、不写日志），批次令牌验签公钥由壳生成的进程级配置提供。

## 3. 接口详细设计（通道协议，单一事实源）

### 3.1 连接与鉴权

- **方向**：Runner 出站连接 `{ws|wss}://{server}/ws/runner`（服务端不反向寻址 Runner，此为多实例可扩展的架构前提，概设 2.1）。连接为**长连接注册态**：握手完成即注册为执行端实例，空闲时保活，被分派批次时进入会话态。
- **握手鉴权（连接建立前）**：Runner 按模式决定是否携带凭据，服务端在建连前完成处理；Runner 为部署级非浏览器客户端，不走 Ticket、不携带工作空间 / 项目上下文，沿用平台「握手即鉴权、不得先建连后补鉴权」的不变式（见 `docs/04-detailed-design/03-realtime-websocket.md` 3.2）：
  - `desktop-hosted`：桌面壳复用当前登录态业务 `access token`，经窄 IPC 桥由壳以 stdin 注入 Runner，握手时经 `Authorization: Bearer <access token>` 提交；服务端验签业务 token 并从 `sub` / `userId` 取 `owner_id`，不设 runner 专用 `aud` / `type` / TTL / `jti` 一次性约束。验签失败直接拒绝握手；通过后登记为**用户绑定实例**。
  - `cli`：公共实例**不带任何凭据**（无 `Authorization` 头），服务端直接放行并登记为**公共实例**（`owner_id = NULL`）；当前发布版本不部署该形态，仅用于本地联调。
  - 服务端根据是否携带有效 token 确定允许的模式（带有效 token ↔ `desktop-hosted`，无 token ↔ `cli`）；首帧声明的 `mode` 与允许模式不符时立即关闭连接，不登记实例、不回 `register.ack`。
  - **审计**：握手成功 / 失败记部署级审计日志（不含令牌原文）。
- **首帧身份声明**：握手成功后 Runner→服务端首帧仍为 `register`，载荷 `{ mode, protocolVersion, runnerId? }`（`runnerId` 仅重连复用时带），按 `runner_id` upsert 实例并回 `register.ack`；**帧内不再承载任何凭据**。
- **批次分派**：批次开始时由**服务端**按分派规则选择在线且空闲实例（规则见服务侧分册），被选中实例收到 `session.start`（内含 `batchToken`，Runner 校验其为本批次签发即接受）；**desktop-hosted 实例只接受 `owner_id` = 本人所属用户的批次**，收到他人批次以 `error(code=OWNER_MISMATCH)` 拒收；`cli` 公共实例接受任意用户批次，不做环境 / 账号 / 信任域 / 准入过滤，也不强制只读。两类实例**批次间均使用隔离浏览器上下文**、不保留页面 / Cookie / 凭据 / 本地存储。
- **脚本执行护栏**：`readOnly=true` 或 `allowEvaluate=false` 时 `evaluate` 强制关闭（4.1、4.7）；这是环境级开关语义，不构成只读账号证明或破坏性动作检测。批次令牌验签仅校验授权归属（`OWNER_MISMATCH`），无只读证明拒绝分支。
- **握手就绪**：Runner 校验 `batchToken` 与归属通过后**尽快回 `session.ready`**；服务端有界等待 ready（≤10s），超时 / 拒收 / 断连即终止批次并按租约所有者条件释放实例（服务侧分册 3.8），Runner 侧同步清会话状态。
- **租约**：`session.start` 携带 `leaseTtlSec`（默认 120s），Runner 在会话期间通过心跳续租；服务端租约到期未续租即回收实例并终止批次（V1 不自动重派）。
- **心跳**：Runner 每 15s 发 `heartbeat`（空闲时仅 `runnerId` 与状态，会话中含当前用例/步骤/动作序号，供服务端分派判断、进度展示、租约续期与失活判定）；服务端 60s 未收到心跳判定实例失活并从分派池摘除、释放租约，会话中失活按任务失败落存口径处理（总册 1.5）。
- **重连**：断线后 Runner 以指数退避（1s 起、上限 30s）重新发起握手——`desktop-hosted` 由壳重新注入业务 `access token`，`cli` 无凭据重连；握手成功后以原 `runnerId` 重新 `register`（会话中断时以任务失败落存口径处理，不跨连接续跑批次）。
- **帧格式**：文本帧 JSON，`{ "type": string, "payload": object, "ts": ISO-8601 UTC }`；单帧（UTF-8 文本）上限由服务端 `robotest.runner.max-frame-bytes` 配置，缺省 512KB 且须明显大于观察快照上限 128KB（4.3），低于该量级时容器会以 1009 关闭连接并连带释放批次租约；截图不经本通道传输，Runner 通过文件域直传通道上传后以 `screenshotRef`（文件资源 UUID）引用。

### 3.2 帧清单

批次执行要求注册协商 `protocolVersion="v2"`；`v1` 仅保留注册与心跳，不计入可派发容量。`register.ack` 返回本连接接受的版本。

`session.start` 由服务端生成新的 UUID `sessionId`，仅用于关联，不能替代 `batchToken` 的鉴权。下表所有批次帧的 `payload` 均必带该 `sessionId`（包括带批次归属的 `error` 和 `busy` 心跳）；注册、空闲心跳和进程级错误不带。服务端只消费来自当前注册连接、对应当前租约及待处理会话的回执；断连不继承该会话，迟到、重复、缺失或不匹配的回执不推进状态。预置动作每会话最多请求一次。`observe` 使用服务端生成的会话内唯一 UUID `requestId`，`observe.result` 原样回传；`action.result` 原样回传 `budgetSeq`，动作序号不在同一会话复用。

#### 3.2.1 服务端 → Runner

| 帧 | 载荷要点 | 说明 |
| ---- | ---- | ---- |
| `register.ack` | `runnerId`、`owner`（`owner_id` 或 null 摘要）、`protocolVersion`、`connectionNonce`（仅 `v2`，每次注册生成的新 UUID） | 注册确认；`connectionNonce` 用于会话启动令牌绑定，重连不得复用 |
| `error` | `code`（`PROTOCOL_VERSION` / `WS_PROTOCOL_INVALID`）、`message`（已脱敏） | 建连后报告注册版本不兼容或控制帧无效；与 3.2.2 的 Runner 上报错误方向不同。握手鉴权失败不发送此帧。 |
| `session.start` | `taskId`（任务 UUID）、`batchToken`（会话启动授权，见 3.3）、`leaseTtlSec`（租约时长）、`caseCount`（本批次用例数）、`execParams`（viewport / 动作超时 / `allowEvaluate` / `readOnly`）、`budgetSeq` | 批次开始；**不携带用例正文或账号凭据**，**不携带 `originWhitelist`**；Runner 校验签名、授权归属与执行参数后回 `session.ready`；`execParams.readOnly=true` 时 `allowEvaluate` 强制视为 false，Runner 二次校验并拒收 evaluate |
| `credential.grant` | `caseId`、`expiresAt`（≤10 分钟）、`credentials`（当前用例引用账号的 `别名 → 明文密码` 映射） | 按用例最小化授予凭据；用例切换或到期由 Runner 清零，服务端同步记授权 / 使用 / 撤销审计。**帧内容不落日志、不进异常堆栈** |
| `initial_actions.execute` | `steps`（解析后的确定性原语序列）、`presetSource`（`project` / `environment`）、`credentialGrant?`（`expiresAt`、`credentials`） | 预置动作直跑；授权随同一请求下发，仅作用于该组，不带 `caseId` |
| `action.execute` | `action`（15 执行原语枚举）、`params`（ref / 文本 / 占位符原文 / JS 源码 / 键名 / 秒数…）、`budgetSeq`（服务端预算序号，回传时原样带回供对账） | 单动作下发；一个 `action.execute` 对应一次预算计数 |
| `observe` | `requestId`、`reason`（`stale` / `verify` / `manual`） | 主动请求观察（stale 重观察、验证阶段取证） |
| `session.end` | `reason`（`done` / `cancelled` / `timeout`） | 批次结束；Runner 清凭据、关会话、回 `session.closed` |

#### 3.2.2 Runner → 服务端

| 帧 | 载荷要点 | 说明 |
| ---- | ---- | ---- |
| `register` | `mode`（`desktop-hosted` / `cli`）、`protocolVersion`、`runnerId?`（重连复用） | 握手成功后的首帧身份声明，凭据不进帧载荷 |
| `session.ready` | `resolved`（解析后的入口/账号摘要，不含密码） | 会话就绪（凭据、授权归属与执行参数校验通过，无 origin 白名单校验） |
| `initial_actions.result` | `ok`、`stepResults[]`、`failedStep?`、`reasonCode?`、`observation?` | 整组只回一帧；逐步结果和失败位置见 4.6。`ok=false` → 批次置 `aborted`，不烧 AI 预算（概设 4.9） |
| `action.result` | `budgetSeq`、`ok`、`observation`（成功时）、`reasonCode`（失败时）、`stale`（ref 是否失效）、`screenshotRef?` | 单动作结果；失败时 `observation` 为**带原因码的失败观察**（元素表 + 语义摘要） |
| `observe.result` | `requestId`、`observation`、`screenshotRef?` | 观察回传 |
| `trajectory.hint` | `kind`（`credential_leak` 等）、`masked` | 发现疑似明文密码等需要脱敏留痕的事件（概设 4.8 脱敏兜底的 Runner 侧上报） |
| `heartbeat` | `runnerId`、状态（`idle` / `busy`）；会话中附 `caseIdx/stepIdx/actionSeq` | 心跳与进度 |
| `error` | `code`、`message`（已脱敏） | 进程级错误（浏览器崩溃、通道异常） |
| `session.closed` | — | 确认清理完成（凭据已清零） |

#### 3.2.3 观察对象结构（`observation` 统一结构）

```json
{
  "frameId": "main",
  "url": "https://app.example.com/orders",
  "title": "订单管理",
  "semantic": { "pageType": "list", "toasts": ["保存成功"], "dialogs": [] },
  "tabs": [
    { "handle": "t1", "url": "https://app.example.com/orders", "title": "订单管理", "active": true },
    { "handle": "t2", "url": "https://app.example.com/help", "title": "帮助中心", "active": false }
  ],
  "elements": [
    { "ref": "e1", "depth": 0, "text": "销售管理 / 订单管理", "role": "heading" },
    { "ref": "e12", "depth": 2, "text": "新建", "role": "button", "name": "新建", "interactable": true }
  ],
  "truncated": false,
  "screenshotRef": "b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3"
}
```

- `elements` 为**按帧合并、iframe 拼接**后的扁平有序数组（`depth` 表达层级缩进），跨域 frame 内元素直接带 `ref` 混入，服务端与模型无感知（概设 4.4）；`text` 为元素**自身文本节点**（不含子孙聚合），容器不携带页面全量文本，避免模型从文本块里读到已消失的按钮并反复点击。
- `tabs` 为当前浏览器上下文的全部标签页（`handle` 为会话内稳定句柄），AI 以 `handle` 切换 / 关闭标签，不使用序号猜测。
- **敏感值**：密码类字段的 `value` 一律不进入 `elements`、截图文本与轨迹；其余输入值按字段类型脱敏后提供（概设 4.4）。
- `truncated=true` 时服务端组包必须注入截断提示。
- `screenshotRef` 为截图经文件域直传通道（申请意向 → presigned PUT → 确认）上传成功后返回的文件资源 UUID（非 URL、非 `file://`），帧内不传二进制；上传与证据校验见 3.3。

#### 3.2.4 失败原因码枚举（单一事实源）

| reasonCode | 含义 | 典型处置（服务端决策面消费） |
| ---- | ---- | ---- |
| `not_visible` | 元素不可见 | 重观察 / 重试 |
| `covered` | 被上层遮挡点不到 | 等待或换路 |
| `no_response` | 点击后无预期变化 | 重试或换路 |
| `not_found` | ref 对应元素已不存在 | 重观察 |
| `timeout` | 动作超时 | 重试或止损 |
| `evaluate_error` | JS 执行报错 | 换路或判阻塞 |
| `allowlist_violation` | 原语不在白名单 | 拒收（协议级防御） |
| `allow_evaluate_disabled` | 环境开关关闭仍下发 evaluate | 拒收 |
| `budget_seq_mismatch` | 预算序号对账失败 | 服务端以本地预算为准并记录异常 |

> 原因码表只在此登记；服务端的重试、换路、止损决策逻辑见服务侧分册，Runner 不做任何决策。`readOnly=true` 或 `allowEvaluate=false` 时下发 `evaluate` 一律回 `allow_evaluate_disabled`（强制关闭）。无 origin 白名单校验与破坏性动作检测原因码；服务端在下发前另做 `evaluate` 源码内容护栏（服务侧分册 4.2），Runner 不做内容审查、不新增原因码。

### 3.3 会话启动与截图上传

#### 3.3.1 会话启动令牌

- `batchToken` 是由服务端独立私钥签发的紧凑 JWS（`alg=EdDSA`，仅 Ed25519；`typ=robotest-runner-batch+jwt`）。头部 `kid` 只从 `runner.config.batchTokenPublicKeys` 这张启动时为该服务配置的信任公钥表中选键；拒绝未知 `kid`、其他算法、令牌内的公钥或远程取钥指示。私钥不下发，与登录态业务 `access token` 签名体系隔离。轮换时先分发新公钥，再切换签发密钥，旧令牌过期后移除旧公钥。
- 必填声明：`iss` 精确匹配 `runner.config.batchTokenIssuer`，`aud` 固定为 `robotest-runner-batch`，`iat`、`exp` 为整数 Unix 秒，且 `0 < exp - iat ≤ 30` 秒。Runner 允许 `iat` 最多超前本机 5 秒，达到 `exp` 即拒绝。签名和声明均有效才可使用；启动后令牌过期不替代会话租约与终止规则。
- 签名声明还包括 `runnerId`、`connectionNonce`、`sessionId`、`taskId`、`mode`、`ownerId`。Runner 对照当前已认证注册连接、启动帧和本地模式逐一校验；专属模式还要求 `ownerId` 等于注册确认中的本人 UUID，公共 `cli` 模式要求 `ownerId=null`（不再要求执行配置为只读）。令牌只用于启动，不授予文件、模型或业务接口权限。同一连接已消费的 `sessionId` 在令牌有效期内不得再次接受；断连丢弃注册绑定和启动状态，旧令牌因 `connectionNonce` 改变而失效。
- 缺失、无效、过期或重放的令牌不创建会话、不回 `session.ready`，由服务端有界等待收尾。签名和其他会话绑定通过但用户归属错误时回 `OWNER_MISMATCH`；不回 `session.ready`。令牌、私钥和业务 `access token` 不写入任务、轨迹或日志。

#### 3.3.2 截图上传

- Runner 截图走**文件域 presigned 直传**（文件管理详设 4.12），不再使用 Runner 专用上传端点、一次性上传授权或服务端 multipart 中转。Runner 使用桌面壳经 stdin 注入的登录态业务 `access token` 作为 `Authorization: Bearer <access token>`；API 基础地址由桌面壳显式注入（与通道地址分别配置，不从 `ws://` / `wss://` 隐式推导）。
- 步骤固定为三段：
  1. `POST ${apiBaseUrl}/api/files/upload-intents`，`purpose=runner-screenshot`、`fileName=ai-ui-screenshot.png`、`contentType=image/png`、`fileSize=实际字节数`；响应为单文件直传意向（截图压缩后 ≤300KB，不触发分片）。
  2. 对响应 `uploadUrl` 发起无鉴权 `PUT`（presigned 已含签名），`Content-Type: image/png`，请求体为 PNG 字节。
  3. `POST ${apiBaseUrl}/api/files/{fileId}/complete` 确认；服务端 stat 并校验实际大小、类型与文件头后置 `ready`。
- 截图仍由 Runner 在本地按 1280px 长边、单张不超过 300KB 压缩为 PNG 后上传。三段全部成功后，Runner 取 `fileId`（UUID）作为 `screenshotRef`，附在对应的 `observe.result` / `action.result` 中；帧内不传二进制、URL 或对象 key，观察与动作截图也不携带专用关联头。
- 直传不提供“上传与具体等待项”的强绑定。服务端对回执中的 `screenshotRef` 只做基本校验：UUID 格式、文件资源存在且 `ready`、任务可见，以及该文件已出现在本任务轨迹或允许的截图证据范围；无法证明该文件就是当次 observe / action 当场所产生的截图。该降级为当前版本既定口径。
- 任一步失败、无登录态 token 或确认响应状态非 `ready` 时，Runner 不得生成、猜测或复用 `screenshotRef`，并尽力调用 `POST /api/files/{fileId}/abort` 回收未完成上传；缺少截图的验证观察按证据不足处理，不判通过。未确认的 `pending` / `uploading` 资源由文件域超时清理回收，已确认但无轨迹引用的截图按 AI UI 模块孤儿策略回收。

```http
POST /api/files/upload-intents
Authorization: Bearer <access token>
Content-Type: application/json

{ "fileName": "ai-ui-screenshot.png", "contentType": "image/png", "fileSize": 184320, "purpose": "runner-screenshot" }
```

```json
{
  "fileId": "b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3",
  "fileName": "ai-ui-screenshot.png",
  "status": "pending",
  "uploadMode": "single",
  "uploadUrl": "http://localhost:9000/robotest/objects/…?X-Amz-…",
  "expiresIn": 900
}
```

```http
PUT <uploadUrl>
Content-Type: image/png

<PNG bytes>
```

```http
POST /api/files/b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3/complete
Authorization: Bearer <access token>
Content-Type: application/json

{}
```

```json
{
  "id": "b6e0f7e5-56b4-4fd0-9635-6a0a785b72a3",
  "fileName": "ai-ui-screenshot.png",
  "fileSize": 184320,
  "contentType": "image/png",
  "status": "ready"
}
```

响应示例仅展示 `data`。确认成功且状态为 `ready` 后，Runner 才将文件资源 `id` 作为 `screenshotRef` 附在对应回执中；验证观察缺少有效截图时按证据不足处理，不判通过。

## 4. 业务逻辑设计

### 4.1 动作执行语义（15 个执行原语）

| 原语 | Runner 执行语义 | 本地护栏（双侧校验中的 Runner 侧） |
| ---- | ---- | ---- |
| `navigate` | 打开 URL | 不做目标 origin 白名单校验（无 `originWhitelist`） |
| `back` / `switch_tab` / `close_tab` | 浏览器历史 / 标签切换与关闭 | 标签数为 1 时 `close_tab` 回失败（不崩会话）；`switch_tab` 以 `handle` 定位 |
| `click` | 按 ref 点击（先机械等待可点） | ref stale → `not_found` |
| `fill` | 按 ref 填充；**参数中密码位置为占位符，Runner 用内存凭据映射本地替换后注入**，回传与留痕均为占位符原文 | 替换后明文不回传、不落日志 |
| `press` | 按键（Enter/Tab/Esc…）；不带定位提示时作用于当前焦点 | 键名白名单 |
| `select` | 按 ref 下拉选择 | 选项不存在 → `not_found` |
| `hover` / `scroll` | 悬停 / 滚动（方向或锚点） | — |
| `find_text` | 滚动定位文本（文本取 `params.value`，兼容模型用的 `anchor`），回"找到与否 + 位置观察" | — |
| `wait` | 等待 ≤10s（服务端已校验，Runner 二次校验） | >10s 拒收 |
| `screenshot` | 截图经文件域 presigned 直传（申请意向 → PUT → 确认）后回文件资源 UUID 作为 `screenshotRef` | — |
| `dialog` | accept / dismiss 原生弹窗 | 无弹窗时回 `no_response` |
| `evaluate` | 主 frame 执行 JS，结果序列化截断（≤64KB）回传 | **四道本地校验**：`readOnly` 开关（**`readOnly=true` 时 evaluate 强制关闭，先于 `allowEvaluate` 判定**）→ `allowEvaluate` 开关（**默认关闭，环境级显式开启**）→ 源码逐字进轨迹回传（不可关闭）→ 仅接受服务端下发（Runner 无任何人机输入入口）；`readOnly=true` 或开关关闭时拒收并回 `allow_evaluate_disabled`；无 origin 白名单校验；源码内容护栏在服务端下发前完成（服务侧分册 4.2），Runner 不重复审查 |
| `done` | **不存在于 Runner**——`done` 由服务端消费模型输出后转为 `session.end`，Runner 侧不实现该原语 | 概设清单共 16 项，对 Runner 而言为 15 执行 + 1 服务端语义，见下方说明 |

> **`done` 口径**：概设 4.5 的第 16 原语「提交判定」是**模型与服务端之间的控制原语**（循环出口），不产生下发帧；通道协议的 `action.execute.action` 枚举因此为 15 个执行原语。该拆分不改变动作白名单语义——白名单校验发生在服务端组包前，Runner 二次校验的是其可执行的 15 个。

### 4.2 机械等待层（三层重试的第一层）

* 采用 Playwright 内建 actionability 等待（元素渲染、可点击窗口、导航稳定），等待窗口取 `execParams.actionTimeout`（默认 10s）。
* **定位即等待**：`ref` / `ref_hint` 解析在窗口内轮询元素出现（页面渲染常晚于 `domcontentloaded`，立即判定会把刚打开的页面误判为 `not_found`）；窗口耗尽仍零命中才回 `not_found`。
* 机械等待**不产生失败帧**：窗口内等到即执行成功；窗口耗尽才回带原因码的失败观察。
* **回执等稳**：动作执行成功后不立即抓快照，而是等到界面连续两次快照一致且安静期 500ms（预算 1500ms，耗尽按当时界面返回）。界面更新是异步的（点「确定」后前端发请求、拿到回执才卸载弹窗），立即抓取会把「动作前」的界面当成「动作后」的结果，模型据此原样重试同一动作必 `not_found`。`observe` 同样走等稳，取证快照不得早于界面稳定。
* **操作节奏**：每次执行原语执行前插入 500–1000ms 随机等待（本地实现，不经协议下发），避免连续原语以机器速度压到目标界面——按钮防重复提交与埋点节流会把过快连发的输入当作重复或无效操作吞掉。该等待不计入 `execParams.actionTimeout`，也不改变动作成败语义（每次 `action.execute` 仍恰好消耗一次预算）；`wait` 原语的显式等待与之叠加。`observe`、截图上传与通道帧不加该等待。
* Runner 不计预算、不做重试决策；每次 `action.execute` 无论成败恰好消耗一次预算（服务端按 `budgetSeq` 对账），三层重试的边界见概设 4.7。

### 4.3 观察采集流水线

1. **采集**：CDP 直采 DOM 快照 + 无障碍树 + JS 求值结果；逐 frame 采集后按 frame 树序合并，跨域 frame 同样纳入（iframe 拼接，概设 4.4）；同时采集标签页列表（`handle` / `url` / `title` / `active`）。
2. **裁剪**：剔除 `script`/`style`/`hidden`；**遮挡过滤**（被上层完全遮挡、点不到的元素不进快照）；属性白名单仅保留可访问名 / role / placeholder / value 等少量字段，不做全量属性 dump；**密码类字段的 `value` 一律剔除**，其余输入值按字段类型脱敏。
3. **语义摘要**：标题、URL、页面类型、toast、原生/自定义弹窗——Runner 侧规则提取（不走模型），且**与元素同规则只取可见节点**：已关闭但仍残留在 DOM 的弹窗 / toast 节点不得进入摘要。
4. **ref 分配**：交互元素分配临时引用 `eN`；**页面未变 ref 保持有效，真实 DOM 变化（子树增删改）即整体重建映射并标 stale**，服务端收到 `stale=true` 后组织重观察。
5. **截断**：元素数 >1000 或体积 >128KB 时按可见区域截断，`truncated=true`，截断规则文本由服务端注入提示词。
6. **截图**：验证阶段由 `observe(reason=verify)` 触发，另支持 `grounded` 模式（ref 画框标注后上传）；截图按 1280px 长边、300KB 上限压缩后经文件域直传（申请上传意向 → presigned PUT → 确认）上传，回传文件资源 UUID 作为 `screenshotRef`。

> 定位纪律：AI 决策只用 ref，Runner 执行也只接受 ref（预置动作通道除外，见 4.6）；**不提供 CSS / 文本语义定位兜底**（概设 4.4）。

### 4.4 导航与下载拦截

* **导航**：`navigate`、`back`、`switch_tab` 按动作语义执行，不做目标 origin 白名单校验；`window.open` / `target=_blank` 产生的新标签页进入 `tabs` 列表供 AI 通过 `handle` 切换。
* **下载拦截**：所有下载请求一律拦截（V1 不支持文件下载，依赖下载的用例按阻塞处理），不写本地磁盘。
* **网络出口**：由部署方按运行环境统一配置代理，Runner 不按批次做域名级放行 / 阻断；浏览器仅受目标环境自身网络策略约束。

### 4.5 会话与登录

* 批次内复用同一浏览器上下文（真实连续会话，概设 4.8）；`session.start` 创建、`session.end` 销毁并清凭据；**批次间使用隔离上下文**，不保留页面、Cookie、本地存储与凭据。
* 登录两类路径：**预置动作固化执行**（4.6）或 **AI 自主决策**（经 `action.execute` 下发 navigate/fill/click）；Runner 对两者一视同仁，仅凭据替换逻辑相同。
* 换账号由用例前置条件触发：服务端下发新的 `credential.grant`（仅该用例引用的账号），Runner 用新映射替换内存凭据并清零旧映射；**会话不换、账号换登录**，换账号动作即一次普通登录流程。

### 4.6 预置动作执行（确定性通道）

* `initial_actions.execute` 的 `steps` 由**服务端**完成三态解析（环境 `override` → 本环境序列；`disabled` → 不下发；`inherit` → 项目级序列，概设 4.9）与引用解析（entryName → 当前环境 URL、accountAlias → 当前环境凭据）后下发，Runner 收到的是**已解析、已过动作枚举校验**（无 origin 白名单校验）的确定性序列。
* Runner 直跑、不经模型、**不接受 evaluate**（下发含 evaluate 即以 `allowlist_violation` 拒收）；允许 `ref_hint` 定位（与 AI 决策通道的 ref 纪律不冲突，概设 4.9）。
* 定位解析顺序（`ref_hint`）：可见文本精确匹配 → placeholder 匹配 → 简易选择器（限定 `data-testid` / `name` / `id` 属性）；多命中或零命中 → `failedStep` + `not_found`，服务端将批次置 `aborted`（`abort_meta.reason=preset_failed`）并写明第几步。
* 每次请求只回一帧最终 `initial_actions.result`。`stepResults[]` 按执行顺序记录实际执行的步骤，最多 20 条；每项包含从 0 开始的 `stepIndex`、`ok`，失败项包含 `reasonCode`，有观察时可附脱敏的 `observationSummary: {frameId, title, truncated}`（`title` 最多 256 字符）。顶层 `observation` 仍可携带最后一步的脱敏观察。全部成功时逐步结果覆盖整组；执行中失败时失败项为最后一项，顶层 `failedStep` 和 `reasonCode` 与该项一致。执行前整组校验拒绝时 `stepResults=[]`，`failedStep` 指向校验失败位置。`failedStep` 为从 0 开始的索引；界面展示时加 1。未执行项不得出现在逐步结果里。
* 服务端校验结果与本次下发的步序一致后，按实际执行项写预置动作轨迹（阶段为 `precondition`）；缺失或不一致的回执不得推进到用例执行。预置 `select` 的 `params.value` 为非空白选项值，按原值精确选择，不用标签或第一项替代。
* 账号型 `fill` 步骤携带 `credentialAlias`，`params.value` 为该别名的 `{{别名}}` 占位符；普通文本不做替换。组级 `credentialGrant` 仅含本组引用别名，最长 10 分钟且不超过批次截止时间；Runner 在整组预检时拒绝缺少、过期或多授的授权，并在每次使用前检查到期。若授权在组执行期间到期，下一个需要凭据的步骤不执行，顶层回 `timeout` 并指向该步，`stepResults` 只含此前已执行的步骤。组结束、拒绝、会话结束、断连或到期均清除组级凭据映射。用于观察脱敏的遮罩信息可保留至会话结束，不可用于凭据注入。

### 4.7 护栏汇总（Runner 侧落地）

| 护栏 | 落地 |
| ---- | ---- |
| 动作 allowlist | `action.execute` 枚举校验（15 执行原语），清单外拒收 |
| 凭据最小化 | 按用例 `credential.grant` 授予、内存持有、用例切换 / 到期 / 批次结束清零；明文只进内存替换、不回传不落日志；`trajectory.hint(credential_leak)` 兜底上报 |
| 执行 JS | `allowEvaluate` 默认关闭、环境级显式开启，**`readOnly=true` 时强制关闭（优先判定）**；开关校验 + 逐字回传 + 纪律（服务端提示词承担，Runner 侧只保证可审计） |
| 下载拦截 | 所有下载请求拦截、不写本地磁盘（见 4.4） |
| 截图上传 | 使用桌面壳注入的登录态业务 JWT 走文件域直传（申请意向 → presigned PUT → 确认），以返回文件资源 UUID 作为 `screenshotRef`；服务端按文件域规则校验类型 / 大小 / 归属，并校验 UUID 格式、文件存在且 `ready` 与任务可见；`verdict` 截图保留 30 天、其他动作截图保留 7 天，服务端按批次终态时间调度回收（功能测试分册 09 2.4） |
| 资源 | 浏览器进程崩溃 / OOM → `error(code=BROWSER_CRASHED)`；Runner 本地临时文件在 `session.closed` 时清理，对象存储侧孤儿对象由服务端每日清扫（创建超过 24h 且无轨迹引用）；单批次时长与内存上限由服务端 `session.end` 强制 |

## 5. 前端设计（裁剪与桌面托管）

* **无 Web 前端**：Runner 不属于 `web/`，不产生页面；本条为裁剪说明，交互设计分册不覆盖 Runner。
* **CLI 壳（本地联调，非发布形态）**：`runner start --config <path>` 启动，握手头**不带任何凭据**、首帧 `register` 声明 `mode=cli`，注册为**公共实例**；仅用于本地联调，不随桌面版发布，且因无登录态 token 不支持截图上传。日志输出到控制台与本地滚动文件（**统一脱敏过滤器**：密码字段、Authorization、凭据帧内容一律替换为 `***`）；退出时 `session.end` 清理。
* **桌面版托管（当前发布形态）**：`desktop/`（Electron 壳）随桌面版启动以子进程拉起 Runner 核心，渲染进程复用当前登录态业务 `access token` 并经窄 IPC 桥交给壳，壳以受控通道（stdin）注入子进程、握手头携带该 token，首帧 `register` 声明 `mode=desktop-hosted`，注册为**用户绑定实例**——仅绑定用户的批次可被分派到本机。壳同时向子进程注入 API 基础地址，供截图申请上传意向、直传与确认使用。**下线**：用户登出或关闭桌面版时壳负责结束子进程（Runner 侧断连即被服务端摘除）；超时未连接（断连或 60s 心跳缺失）由服务端心跳清扫置 `offline`。Runner 核心与协议不因托管方式而异，本文前述语义对壳透明。

## 6. 实施说明

### 6.1 仓库落位与依赖（新增依赖，过会项）

    runner/                        # 顶层目录，与 web/、server/ 并列
    ├── package.json               # 独立 npm 包，不进 web/server 构建链
    ├── src/
    │   ├── protocol/              # 帧类型与原因码（与本文 3.2 同步）
    │   ├── session/               # 会话、凭据映射、清理
    │   ├── actions/               # 15 执行原语
    │   ├── observe/               # CDP 采集、裁剪、ref、截图
    │   └── cli/                   # 进程启动入口、配置解析与日志脱敏
    └── test/

| 依赖 | 用途 | 必要性说明（C10/依赖管控） |
| ---- | ---- | ---- |
| Playwright | 浏览器驱动与 CDP 观察 | 概设 M1 过会项；browser-use 同路线，动作 actionability 与 CDP 可控性是核心选型依据 |
| ws（WebSocket 客户端） | 通道连接（`ws://` / `wss://`） | 原生 WebSocket 能力不足时引入，随 M1 一并评估 |
| Electron / electron-builder | 桌面版托管（`desktop/` 壳拉起 Runner 子进程） | 由 `desktop/` 工程引入，`runner/` 本身不依赖；见功能测试分册 09 6.4 |

### 6.2 构建与运行

* `runner/` 独立 `pnpm build` 产出可由桌面壳拉起的 Runner 进程；不参与 `scripts/validate.mjs --frontend/--backend` 门禁（M2 落地时再纳入，需在质量脚本登记）。
* 本地调试：`headless=false` + dev 服务端通道；调试日志同样过脱敏过滤器。
* 版本对齐：`register` 携带协议版本号。服务端接受 `v1`（注册与心跳）和 `v2`（含批次关联契约），其他版本回 `error(code=PROTOCOL_VERSION)`。不得向 `v1` 派发批次，亦不得把 `v1` 的在线状态算作批次可用容量。

### 6.3 与服务侧分册的对接清单

| 项 | 本文位置 | 服务侧消费位置 |
| ---- | ---- | ---- |
| 注册与归属 | 3.1、3.2.2 `register` | 服务侧分册执行端注册表与分派规则 |
| 帧与字段 | 3.2 | 服务侧分册「通道服务」章节 |
| 失败原因码 | 3.2.4 | 服务侧分册决策重试逻辑 |
| 观察结构 | 3.2.3 | 服务侧组包与轨迹落库 |
| 凭据按用例下发 | 3.2.1 `credential.grant` | 服务侧分册凭据最小化授予与审计、日志脱敏 |
| 租约与续期 | 3.1、3.2.1 `session.start` | 服务侧分册实例容量与租约回收 |
| 握手与实例归属 | 3.1 | 服务侧分册 4.1 握手验签（desktop-hosted 业务 token / cli 免鉴权） |
| 握手就绪 `session.ready` | 3.1、3.2.2 | 服务侧分册 3.8 提交后有界等待 ready、失败释放租约 |
| `readOnly` 下 evaluate 强制关闭 | 3.2.1、3.2.4、4.1、4.7 | 服务侧分册 4.1 `evaluate` 拒绝口径 |
| 下载拦截 | 4.4 | 服务侧分册依赖下载的用例按阻塞处理 |
| 截图上传与保留期 | 3.2.3、4.7 | 服务侧分册 2.4 截图保留 / 孤儿回收与文件域上传校验 |
| 预置动作解析 | 4.6 | 服务侧三态解析与引用解析 |

## 修改记录

| 版本 | 日期 | 说明 |
| ---- | ---- | ---- |
| V1.0 | 2026-10-14 | 初始版本 |
| V1.0 | 2026-10-14 | 执行端注册与归属：连接改长连接注册态（`register`/`register.ack`），实例分 desktop-hosted（用户绑定、仅本人批次、共享缺失时兜底）与 cli（共享、任意用户、分派优先）两种模式；原 M3 独立桌面壳由桌面版托管取代（3.1、3.2、5、6） |
| V1.0 | 2026-10-14 | 托管实例下线触发明确为登出 / 关闭桌面版（主动退出）与超时未连接（心跳清扫）两类（5） |
| V1.0 | 2026-11-25 | 同步当前分支文档口径（双平面架构、提案 / 待采纳术语），执行端通道协议与职责边界不变 |
| V1.0 | 2026-11-26 | 凭据鉴权前移 WS 握手阶段（`Authorization` 头），`register` 首帧退化为身份声明、不再承载 ownerToken / sharedKey；重连重新握手并复用 `runnerId` |
| V1.0 | 2026-11-27 | 收敛安全与通道口径：`ownerToken` 补受众 / TTL / 一次性消费 / 撤销，`sharedKey` 明确为部署级注册密钥（可轮换可吊销）并消除“不持有长期密钥”歧义；`session.start` 移除用例正文与凭据、新增 `credential.grant` 按用例最小化授予；观察补 `tabs[]` 与密码值剔除、`screenshotRef` 统一为对象 key 并补上传授权；新增全帧导航 / 新标签 / 下载拦截与网络出口 allowlist（4.4）；`evaluate` 改为默认关闭、环境级显式开启；补租约与续期、只读模式原因码；预置动作改三态解析、失败口径改 `aborted` |
| V1.0 | 2026-11-28 | 隔离试点：共享实例单独准入、同运维信任域 / 最小权限、须目标系统真实只读账号在 `readOnly=true` 下证明只读、写操作限隔离副本，不满足即 `error(READONLY_NOT_PROVEN)` 拒收会话（1.2、3.1、4.7）；`readOnly=true` 时 `evaluate` 强制关闭并先于 `allowEvaluate` 判定（3.2.1、3.2.4、4.1、4.7）；Runner 校验 `batchToken` 后尽快回 `session.ready`、服务端有界等待（3.1、3.2.2）；增量字段保持向后兼容、不破坏其他任务类型（6.2、6.3） |
| V1.0 | 2026-11-29 | 定义批次协议版本与会话、观察、动作回执的关联规则（3.2、6.2）。 |
| V1.0 | 2026-11-30 | 明确批次令牌验签配置的落点：`runner.config` 增列 `batchTokenIssuer` 与 `batchTokenPublicKeys`（2、3.3.1）。 |
| V1.0 | 2026-11-30 | 补齐 desktop-hosted 的凭据来源与受控注入口径：`ownerToken` 经服务端签发端点由壳换取，验签公钥由壳生成的进程级配置提供（2、3.1、5）。 |
| V1.0 | 2026-11-28 | 准入事实源落到服务侧 `ai_runner_admission`（3.1、6.3），Runner 侧拒收只作兜底；截图生命周期细化为本地临时文件 `session.closed` 清理、对象按 `verdict` 30 天 / 其他 7 天保留与 24 小时孤儿清扫（4.7、6.3） |
| V1.0 | 2026-11-28 | 首次发布 Runner 核心与通道协议 V1.0 详细设计基线。 |
| V1.0 | 2026-11-28 | 明确握手凭据校验与首帧模式校验的时机及拒绝行为。 |
| V1.0 | 2026-11-28 | 补齐服务端下行控制通道 `error` 帧及其与 Runner 上报错误的区别（3.2）。 |
| V1.0 | 2026-11-29 | 定义独立签名的会话启动令牌和限范围截图上传授权（3.2、3.3）。 |
| V1.0 | 2026-11-29 | 明确预置动作单次最终回执、逐步结果和选项值语义（3.2、4.6）。 |
| V1.0 | 2026-11-29 | 定义独立的批次预置凭据授权（3.2、4.6）。 |
| V1.0 | 2026-11-29 | 明确预置授权执行中到期的回执与轨迹边界（4.6）。 |
| V1.0 | 2026-12-01 | 收敛执行端模型：删除准入表 / 信任域 / 只读证明与 `READONLY_NOT_PROVEN`，公共 / 私有仅由 `mode` + `owner_id` 表达（1.2、3.1、4.7、6.3）；`cli` 免鉴权、`desktop-hosted` 复用登录态业务 `access token` 经 stdin 注入（2、3.1、5）；删除 `originWhitelist` 与 `whitelist_violation`，取消全帧导航 / 出口域名拦截（3.2、3.3、4.1、4.4、4.7）；`readOnly` 仅保留关闭 `evaluate` 语义（3.2.4、4.1）。 |
| V1.0 | 2026-12-05 | 放开通道协议为 `ws://` / `wss://`；截图上传改用既有文件上传 `POST /api/files` 与桌面壳注入的登录态 JWT，`screenshotRef` 改为文件资源 UUID，删除 `uploadGrant` 与专用截图上传端点、等待项强绑定及相关关联头（1.2、2、3.1、3.2、3.3、4.1、4.3、4.7、5、6）；当前发布版本以桌面版托管为交付形态，协议保留 `cli` 取值用于本地联调，`cli` 无 token 时截图上传明确失败。 |
| V1.0 | 2026-12-08 | 截图上传改 presigned 直连：固定为「申请上传意向 → PUT 对象存储 → 确认完成」三段，失败尽力 abort；`screenshotRef` 仍为文件资源 UUID（1.2、2、3.3、4.1、4.3、4.7、5） |
| V1.0 | 2026-12-15 | 定位解析改为等待窗口内轮询（窗口耗尽才 `not_found`），`press` 明确可只带键名作用于当前焦点，`find_text` 兼容 `anchor` 并等待文本出现（4.1、4.2、4.6） |
| V1.0 | 2026-12-15 | 明确通道单帧上限由服务端配置并须明显大于观察快照上限，避免容器 1009 断连连带释放批次租约（3.1）。 |
| V1.0 | 2026-12-15 | 语义摘要的 toast / 弹窗与元素同规则只取可见节点，文本与 placeholder 定位只认可见命中，隐藏残留命中回 `not_found`（4.3、4.6）。 |
| V1.0 | 2026-12-15 | 动作回执与 `observe` 增加回执等稳（连续两次快照一致且安静期 500ms，预算 1500ms），避免把异步更新的旧界面当成动作结果（4.2）。 |
| V1.0 | 2026-12-15 | 元素 `text` 收敛为自身文本节点，容器不再携带页面聚合文本（3.2.3）。 |
| V1.0 | 2026-12-16 | 动作原语执行前插入 500–1000ms 随机等待（操作节奏，本地实现、可注入，不改协议），不计入动作超时（4.2）。 |
| V1.0 | 2026-12-18 | 澄清口径（协议不变）：`evaluate` 源码内容护栏在服务端下发前完成（服务侧分册 4.2），Runner 仍只做开关与来源校验、不做内容审查，不新增原因码（3.2.4、4.1）。 |
