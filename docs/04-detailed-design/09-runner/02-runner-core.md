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
- **执行端形态**：Runner 是服务端在提交 `ui_execution` 批次时按需拉起的一次性执行器——本地开发 / Compose 使用 Docker 引擎创建容器，生产使用 Kubernetes 创建 Job/Pod（统一编排抽象与服务侧编排规则见服务侧分册）。Runner 启动后出站连接服务端 `/ws/runner`，以单次会话完成一个批次，会话结束或连接中断即退出并由编排器销毁资源；不设常驻实例注册、空闲心跳池、实例归属或分派规则。不按环境、账号或信任域区分实例，写操作风险由目标账号权限与环境级开关承担；`readOnly=true` 下 `evaluate` 强制关闭（3.2.1、4.1、4.7）。这是全信任执行环境假设：执行端运行于受服务端管控的隔离容器 / Pod、目标系统为测试副本属于部署前提，不是服务端准入约束。本节约束只作用于 UI 执行批次，不改变 Runner 核心对其他任务类型的既有协议语义。
- **凭据边界**：Runner 不持有长期注册凭据或用户登录态业务 `access token`。服务端编排时为每个批次签发一次性任务令牌（`taskToken`），由编排器经环境变量或受控文件注入，仅用于 `/ws/runner` 握手（`Authorization: Bearer <taskToken>`），`jti` 原子消费后失效，断连不重连续跑。截图上传使用会话内下发的批次级短时上传凭据（`uploadCredential`），绑定任务 / 执行 / 编排资源且仅限 `runner-screenshot` 用途，不依赖用户登录态业务 token。业务凭据（环境账号密码）不在 Runner 持久化，按用例短时授予、内存持有、即时清零（见 3.2.1、4.4）。任务令牌与上传凭据均为服务端独立签发，与业务 `access token` 签名体系隔离；两把签名私钥与编排连接凭据加密存于服务端数据库编排配置（管理端「执行端编排」页维护，服务侧分册 2.1.6），只写不回显、不落日志。
- 对应需求 `docs/01-requirements/03-function-testing/03-srs-ai-ui-testing.md` 的 2.3（系统边界）、3.4（动作原语）、3.5（观察与证据）、3.8（凭据安全）。

### 1.3 定义与缩写

| 术语 | 定义 |
| ---- | ---- |
| 通道 | Runner 作为客户端出站连接服务端的 WebSocket 长连接（`ws://` / `wss://`），动作下发与观察回传的唯一通道 |
| 任务令牌 | `taskToken`，编排时为单个批次签发的短时一次性握手凭据，绑定任务、执行批次与编排资源，握手消费即失效 |
| 上传凭据 | `uploadCredential`，会话内下发的批次级短时截图上传凭据，绑定当前批次并仅限 `runner-screenshot` 用途 |
| 帧 | 通道上的一条 JSON 消息，`{ "type": "...", "payload": {...} }` |
| ref | 观察元素树中交互元素的临时引用（形如 `e12`），跨步稳定、DOM 真实变化后失效 |
| ref_hint | 预置动作中的稳健定位提示（可见文本 / placeholder / 简易选择器），与 ref 属不同执行通道 |
| 原因码 | 动作失败时 Runner 回传的失败分类枚举，服务端决策重试的输入 |

## 2. 数据设计

Runner **不使用数据库**（无 DB 实体，此为裁剪说明）；仅持本地状态，全部生命周期限定在批次内：

| 本地状态 | 存放 | 生命周期 |
| ---- | ---- | ---- |
| 会话状态 | 内存 | `session.start` 创建 → `session.end` 或连接中断即销毁，进程随后退出 |
| 凭据映射 | 内存（明文） | 收到 `credential.grant` 后持有，**用例切换 / 批次结束 / 令牌到期立即清零**；不落盘、不写日志、不进任何回传 |
| ref 映射表 | 内存 | 每次观察重建，stale 时失效 |
| 执行参数 | 内存 | 由 `session.start` 载荷下发（来源为所选环境 `exec_params`），Runner 不自行读库 |

**启动参数（无配置文件）**：Runner 不读取数据库、不承载编排配置，也不依赖独立配置文件；全部进程启动参数由编排器按服务端数据库编排配置 `ai_runner_config`（管理端「执行端编排」页维护）经环境变量或 Kubernetes 每批次 Secret / 受控只读文件注入，包括：通道地址（`ROBOTEST_RUNNER_WS_URL`，取 `runner_ws_url`）、API 基础地址（`ROBOTEST_RUNNER_API_BASE_URL`，取 `runner_api_base_url`）、协议版本（`ROBOTEST_RUNNER_PROTOCOL_VERSION=v3`）、单帧上限（`ROBOTEST_RUNNER_MAX_FRAME_BYTES`，取 `max_frame_bytes`）、日志级别、headless 开关、网络出口代理（可选，部署方按运行环境统一配置）、本地缓存目录（截图临时文件，批次结束清理）。这些均为部署级参数：**不含任何业务数据、不含模型凭据、不含环境账号密码、不含签名私钥。** 一次性任务令牌由编排器经环境变量 `ROBOTEST_RUNNER_TASK_TOKEN` 或受控只读文件注入（不落配置文件、不进命令行参数、不写日志）；上传凭据由服务端在 `session.start` 中经通道下发并在会话内刷新（3.3.2）。

## 3. 接口详细设计（通道协议，单一事实源）

### 3.1 连接与鉴权

- **方向**：Runner 出站连接 `{ws|wss}://{server}/ws/runner`，连接即一个批次的一次性会话，无注册态、无空闲保活、无重连复用。
- **握手鉴权（连接建立前）**：Runner 为受编排器管控的非浏览器客户端，不走 Ticket、不携带工作空间 / 项目上下文，沿用平台「握手即鉴权、不得先建连后补鉴权」的不变式（见 `docs/04-detailed-design/03-realtime-websocket.md` 3.2）。握手必须携带 `Authorization: Bearer <taskToken>` 与 `X-Runner-Protocol-Version: v3`：
  - 服务端验签任务令牌（3.3.1）并校验其绑定的任务、执行批次、编排资源存在且处于待连接状态、未被终止；`jti` 原子消费，重复使用直接拒绝。
  - 令牌缺失、验签失败、过期、重放或编排资源状态不符时，在升级连接前拒绝握手（HTTP 401），不创建会话、不发送任何帧；协议版本不支持时在升级连接前拒绝（HTTP 426）。
  - 握手成功 / 失败记部署级审计日志（不含令牌原文）。
- **会话启动**：握手通过后服务端立即生成 `sessionId` 并下发 `session.start`（含执行参数、预算序号、会话租约与上传凭据，不含任务令牌、用例正文或账号凭据）；Runner 校验执行参数后**尽快回 `session.ready`**。通道不设首帧身份声明（无 `register` / `register.ack`），服务端不维护执行端实例表与分派池。Runner 全程使用隔离浏览器上下文，完成后退出，不保留页面 / Cookie / 凭据 / 本地存储。
- **脚本执行护栏**：`readOnly=true` 或 `allowEvaluate=false` 时 `evaluate` 强制关闭（4.1、4.7）；这是环境级开关语义，不构成只读账号证明或破坏性动作检测。
- **握手就绪**：服务端在资源就绪后对 `session.start` → `session.ready` 有界等待（≤10s）；超时 / 拒收 / 断连即终止批次并销毁编排资源（服务侧分册 3.8），Runner 侧同步清会话状态。
- **租约**：`session.start` 携带 `leaseTtlSec`（默认 120s），Runner 在会话期间通过心跳续租；服务端租约到期未续租即判定会话失败、终止批次并销毁编排资源（不自动重派）。
- **心跳**：Runner 会话期间每 15s 发 `heartbeat`（含 `sessionId` 与当前用例 / 步骤 / 动作序号，用于进度展示、租约续期与失活判定）；服务端 60s 未收到心跳判定会话失活，按任务失败落存口径处理（总册 1.5）并销毁资源。无空闲心跳。
- **断连与退出**：Runner 不重连、不跨连接续跑批次。会话结束收到 `session.end` 并回 `session.closed` 后进程退出；连接异常中断、进程崩溃或容器 / Pod 失败均视为批次失败，由编排器在终态销毁资源。
- **帧格式**：文本帧 JSON，`{ "type": string, "payload": object, "ts": ISO-8601 UTC }`；单帧（UTF-8 文本）上限由服务端数据库编排配置 `ai_runner_config.max_frame_bytes` 读取（缺省 512KB，并由编排器经 `ROBOTEST_RUNNER_MAX_FRAME_BYTES` 注入 Runner 保持一致），须明显大于观察快照上限 128KB（4.3），低于该量级时容器会以 1009 关闭连接并判定批次失败、销毁编排资源；截图不经本通道传输，Runner 通过文件域直传通道上传后以 `screenshotRef`（文件资源 UUID）引用。

### 3.2 帧清单

通道协议当前版本为 `v3`，握手时经 `X-Runner-Protocol-Version` 声明，仅接受 `v3`；`v1` / `v2` 已废止。

`session.start` 由服务端生成新的 UUID `sessionId`，仅用于关联当前连接会话。下表所有帧的 `payload` 均必带该 `sessionId`（含带批次归属的 `error` 与心跳）；进程级错误在会话建立前可不带。服务端只消费来自当前连接、对应当前租约的回执；断连不继承该会话，迟到、重复、缺失或不匹配的回执不推进状态。预置动作每会话最多请求一次。`observe` 使用服务端生成的会话内唯一 UUID `requestId`，`observe.result` 原样回传；`action.result` 原样回传 `budgetSeq`，动作序号不在同一会话复用。

#### 3.2.1 服务端 → Runner

| 帧 | 载荷要点 | 说明 |
| ---- | ---- | ---- |
| `error` | `code`（`PROTOCOL_VERSION` / `WS_PROTOCOL_INVALID`）、`message`（已脱敏） | 建连后报告协议版本不兼容或控制帧无效；与 3.2.2 的 Runner 上报错误方向不同。握手鉴权失败不发送此帧。 |
| `session.start` | `protocolVersion`（`v3`）、`taskId`（任务 UUID）、`leaseTtlSec`（租约时长）、`caseCount`（本批次用例数）、`execParams`（viewport / 动作超时 / `allowEvaluate` / `readOnly`）、`budgetSeq`、`uploadCredential`（截图上传凭据，见 3.3.2）、`uploadCredentialExpiresAt` | 会话开始；**不携带任务令牌、用例正文或账号凭据**，**不携带 `originWhitelist`**；Runner 校验执行参数后回 `session.ready`；`execParams.readOnly=true` 时 `allowEvaluate` 强制视为 false，Runner 二次校验并拒收 evaluate |
| `upload.credential` | `uploadCredential`、`expiresAt` | 会话内刷新截图上传凭据；新凭据下发后旧凭据立即失效，Runner 替换内存值；仅在剩余有效期不足时下发 |
| `credential.grant` | `caseId`、`expiresAt`（≤10 分钟）、`credentials`（当前用例引用账号的 `别名 → 明文密码` 映射） | 按用例最小化授予凭据；用例切换或到期由 Runner 清零，服务端同步记授权 / 使用 / 撤销审计。**帧内容不落日志、不进异常堆栈** |
| `initial_actions.execute` | `steps`（解析后的确定性原语序列）、`presetSource`（`project` / `environment`）、`credentialGrant?`（`expiresAt`、`credentials`） | 预置动作直跑；授权随同一请求下发，仅作用于该组，不带 `caseId` |
| `action.execute` | `action`（15 执行原语枚举）、`params`（ref / 文本 / 占位符原文 / JS 源码 / 键名 / 秒数…）、`budgetSeq`（服务端预算序号，回传时原样带回供对账） | 单动作下发；一个 `action.execute` 对应一次预算计数 |
| `observe` | `requestId`、`reason`（`stale` / `verify` / `manual`） | 主动请求观察（stale 重观察、验证阶段取证） |
| `session.end` | `reason`（`done` / `cancelled` / `timeout`） | 批次结束；Runner 清凭据、关会话、回 `session.closed` |

#### 3.2.2 Runner → 服务端

| 帧 | 载荷要点 | 说明 |
| ---- | ---- | ---- |
| `session.ready` | `resolved`（解析后的入口/账号摘要，不含密码） | 会话就绪（执行参数与上传凭据校验通过，无 origin 白名单校验） |
| `initial_actions.result` | `ok`、`stepResults[]`、`failedStep?`、`reasonCode?`、`observation?` | 整组只回一帧；逐步结果和失败位置见 4.6。`ok=false` → 批次置 `aborted`，不烧 AI 预算（概设 4.9） |
| `action.result` | `budgetSeq`、`ok`、`observation`（成功时）、`reasonCode`（失败时）、`stale`（ref 是否失效）、`screenshotRef?` | 单动作结果；失败时 `observation` 为**带原因码的失败观察**（元素表 + 语义摘要） |
| `observe.result` | `requestId`、`observation`、`screenshotRef?` | 观察回传 |
| `trajectory.hint` | `kind`（`credential_leak` 等）、`masked` | 发现疑似明文密码等需要脱敏留痕的事件（概设 4.8 脱敏兜底的 Runner 侧上报） |
| `heartbeat` | `caseIdx/stepIdx/actionSeq`（会话内进度与租约续期） | 会话心跳；无空闲心跳 |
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

#### 3.3.1 一次性任务令牌

- `taskToken` 由服务端独立私钥签发（紧凑 JWS，`alg=EdDSA` 仅 Ed25519，`typ=robotest-runner-task+jwt`），与登录态业务 `access token` 签名体系隔离；签名私钥加密存于服务端数据库编排配置 `ai_runner_config.task_token_private_key_encrypted`（首次保存由服务端自动生成），只保留在服务端、只在内存解密使用，不下发给 Runner，也不存在 Runner 侧信任公钥表。
- 必填声明：`iss` 取数据库配置 `ai_runner_config.token_issuer`，`aud` 固定为 `robotest-runner-task`，`iat`、`exp` 为整数 Unix 秒且 `0 < exp - iat ≤ 300` 秒（题名有效期取数据库配置 `task_token_ttl_seconds`，需覆盖容器 / Pod 拉起与握手耗时）。达到 `exp` 即拒绝。
- 绑定声明：`taskId`、`executionId`、`jobId`、`ownerId`、`jti`（唯一随机标识）。服务端在 `/ws/runner` 握手时验签并核对编排资源处于待连接状态、任务未终止，随后原子消费 `jti`；重放、过期、编排资源已终止或不匹配一律拒绝升级连接。
- 令牌只用于单次通道握手，不授予文件、模型或业务接口权限，不授予截图上传权限；截图上传使用 3.3.2 的上传凭据。令牌原文、私钥不写入任务、轨迹或日志，编排器注入时不做明文回显。

#### 3.3.2 截图上传

- Runner 截图走**文件域 presigned 直传**（文件管理详设 4.12），不使用 Runner 专用上传端点或服务端 multipart 中转。Runner 使用会话内下发的批次级短时上传凭据 `uploadCredential` 作为 `Authorization: Bearer <uploadCredential>`，不使用用户登录态业务 token。上传凭据为服务端独立签发的紧凑 JWS（`alg=EdDSA`，`typ=robotest-runner-upload+jwt`，`aud=robotest-file-upload`），使用独立于任务令牌的签名私钥（密文存 `ai_runner_config.upload_credential_private_key_encrypted`，首次保存自动生成），绑定 `taskId` / `executionId` / `jobId` / `sessionId` 与用途 `runner-screenshot`，有效期 `0 < exp - iat ≤ 600` 秒（取数据库配置 `upload_credential_ttl_seconds`），可经 `upload.credential` 帧刷新；服务端仅对截图上传意向（`purpose=runner-screenshot`）、完成与中止端点接受该凭据，文件 `uploader_id` 记任务提交人，凭据不得访问其他文件接口或业务接口。API 基础地址由编排器按数据库配置 `runner_api_base_url` 注入（与通道地址分别配置，不从 `ws://` / `wss://` 隐式推导）。
- 步骤固定为三段：
  1. `POST ${apiBaseUrl}/api/files/upload-intents`（`Authorization: Bearer <uploadCredential>`），`purpose=runner-screenshot`、`fileName=ai-ui-screenshot.png`、`contentType=image/png`、`fileSize=实际字节数`；响应为单文件直传意向（截图压缩后 ≤300KB，不触发分片）。
  2. 对响应 `uploadUrl` 发起无鉴权 `PUT`（presigned 已含签名），`Content-Type: image/png`，请求体为 PNG 字节。
  3. `POST ${apiBaseUrl}/api/files/{fileId}/complete`（`Authorization: Bearer <uploadCredential>`）确认；服务端 stat 并校验实际大小、类型与文件头后置 `ready`。
- 截图仍由 Runner 在本地按 1280px 长边、单张不超过 300KB 压缩为 PNG 后上传。三段全部成功后，Runner 取 `fileId`（UUID）作为 `screenshotRef`，附在对应的 `observe.result` / `action.result` 中；帧内不传二进制、URL 或对象 key，观察与动作截图也不携带专用关联头。
- 直传不提供“上传与具体等待项”的强绑定。服务端对回执中的 `screenshotRef` 只做基本校验：UUID 格式、文件资源存在且 `ready`、任务可见，以及该文件已出现在本任务轨迹或允许的截图证据范围；无法证明该文件就是当次 observe / action 当场所产生的截图。该降级为当前版本既定口径。
- 任一步失败、上传凭据缺失 / 过期且刷新失败或确认响应状态非 `ready` 时，Runner 不得生成、猜测或复用 `screenshotRef`，并尽力携带当前凭据调用 `POST /api/files/{fileId}/abort` 回收未完成上传；缺少截图的验证观察按证据不足处理，不判通过。未确认的 `pending` / `uploading` 资源由文件域超时清理回收，已确认但无轨迹引用的截图按 AI UI 模块孤儿策略回收。

```http
POST /api/files/upload-intents
Authorization: Bearer <uploadCredential>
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
Authorization: Bearer <uploadCredential>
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
| `screenshot` | 截图经文件域 presigned 直传（会话上传凭据申请意向 → PUT → 确认）后回文件资源 UUID 作为 `screenshotRef` | — |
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
6. **截图**：验证阶段由 `observe(reason=verify)` 触发，另支持 `grounded` 模式（ref 画框标注后上传）；截图按 1280px 长边、300KB 上限压缩后经文件域直传（会话上传凭据申请上传意向 → presigned PUT → 确认）上传，回传文件资源 UUID 作为 `screenshotRef`。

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
| 截图上传 | 使用会话下发的批次级短时上传凭据走文件域直传（申请意向 → presigned PUT → 确认），以返回文件资源 UUID 作为 `screenshotRef`；服务端按文件域规则校验类型 / 大小 / 归属，并校验 UUID 格式、文件存在且 `ready` 与任务可见；`verdict` 截图保留 30 天、其他动作截图保留 7 天，服务端按批次终态时间调度回收（功能测试分册 09 2.4） |
| 资源 | 浏览器进程崩溃 / OOM → `error(code=BROWSER_CRASHED)`；Runner 本地临时文件在 `session.closed` 时清理，对象存储侧孤儿对象由服务端每日清扫（创建超过 24h 且无轨迹引用）；单批次时长、内存与 CPU 上限由编排器资源限制约束，并由服务端 `session.end` 与资源销毁兜底 |

## 5. 前端设计（裁剪与执行进程）

* **无 Web 前端**：Runner 不属于 `web/`，不产生页面；本条为裁剪说明，交互设计分册不覆盖 Runner。
* **一次性执行进程**：批次提交后由服务端编排器拉起（本地开发 / Compose 为 Docker 容器，生产为 Kubernetes Job/Pod），编排器按服务端数据库编排配置注入通道地址、API 基础地址、协议版本、单帧上限与一次性任务令牌；Runner 进程握手后接受 `session.start`，完成单次会话即退出，或连接中断后由编排器销毁。Runner 不区分桌面托管、用户绑定或 CLI 公共实例等形态，不注册常驻实例，不存在空闲保活与上线 / 下线状态；Runner 不读数据库、不依赖独立配置文件。本地调试可手工以同样的环境变量与单次会话语义启动 Runner 进程或容器，行为与编排拉起一致。日志输出到控制台与本地滚动文件（**统一脱敏过滤器**：密码字段、Authorization、任务令牌、上传凭据与凭据帧内容一律替换为 `***`）。

## 6. 实施说明

### 6.1 仓库落位与依赖（新增依赖，过会项）

    runner/                        # 顶层目录，与 web/、server/ 并列
    ├── package.json               # 独立 npm 包，不进 web/server 构建链
    ├── Dockerfile                 # 一次性执行器镜像，供 Docker / Kubernetes 编排器拉起
    ├── src/
    │   ├── protocol/              # 帧类型与原因码（与本文 3.2 同步）
    │   ├── session/               # 会话、凭据映射、清理
    │   ├── actions/               # 15 执行原语
    │   ├── observe/               # CDP 采集、裁剪、ref、截图
    │   └── entry/                 # 进程启动入口、配置解析与日志脱敏
    └── test/

| 依赖 | 用途 | 必要性说明（C10/依赖管控） |
| ---- | ---- | ---- |
| Playwright | 浏览器驱动与 CDP 观察 | 概设 M1 过会项；browser-use 同路线，动作 actionability 与 CDP 可控性是核心选型依据 |
| ws（WebSocket 客户端） | 通道连接（`ws://` / `wss://`） | 原生 WebSocket 能力不足时引入，随 M1 一并评估 |

### 6.2 构建与运行

* `runner/` 独立构建产出一次性执行器镜像，由编排器按批次拉起；不参与 `scripts/validate.mjs --frontend/--backend` 门禁（M2 落地时纳入镜像构建与测试，并在质量脚本登记）。
* 本地调试：`headless=false` + dev 服务端通道；调试日志同样过脱敏过滤器。
* 版本对齐：握手头 `X-Runner-Protocol-Version` 声明协议版本，服务端仅接受 `v3`；其他版本在升级连接前拒绝（HTTP 426），不创建会话。

### 6.3 与服务侧分册的对接清单

| 项 | 本文位置 | 服务侧消费位置 |
| ---- | ---- | ---- |
| 一次性任务令牌握手 | 3.1、3.3.1 | 服务侧分册编排、握手验签与资源终态销毁 |
| 帧与字段 | 3.2 | 服务侧分册「通道服务」章节 |
| 失败原因码 | 3.2.4 | 服务侧分册决策重试逻辑 |
| 观察结构 | 3.2.3 | 服务侧组包与轨迹落库 |
| 凭据按用例下发 | 3.2.1 `credential.grant` | 服务侧分册凭据最小化授予与审计、日志脱敏 |
| 租约与续期 | 3.1、3.2.1 `session.start`、3.2.2 `heartbeat` | 服务侧分册会话失活判定、任务失败与资源销毁 |
| 握手鉴权与版本 | 3.1、3.3.1 | 服务侧分册握手验签、协议版本拒绝与审计 |
| 握手就绪 `session.ready` | 3.1、3.2.2 | 服务侧分册 3.8 资源拉起后有界等待 ready、失败销毁资源 |
| 上传凭据下发与刷新 | 3.2.1 `upload.credential`、3.3.2 | 服务侧分册截图上传凭据签发与续期 |
| `readOnly` 下 evaluate 强制关闭 | 3.2.1、3.2.4、4.1、4.7 | 服务侧分册 4.1 `evaluate` 拒绝口径 |
| 下载拦截 | 4.4 | 服务侧分册依赖下载的用例按阻塞处理 |
| 截图上传与保留期 | 3.2.3、3.3.2、4.7 | 服务侧分册 2.4 截图保留 / 孤儿回收与文件域上传校验 |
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
| V1.0 | 2026-12-22 | 执行端改为一次性编排：由服务端按批次拉起容器或 Kubernetes Job/Pod，Runner 以一次性任务令牌握手后进入单次 `/ws/runner` 会话，删除常驻注册（`register`/`register.ack`）、实例模式与归属、分派、空闲心跳与重连复用，协议升至 `v3`；截图上传改用会话内短时上传凭据，不再依赖桌面壳登录态 token；删除桌面版托管与 CLI 公共实例交付形态（1.2、1.3、2、3、4.7、5、6）。 |
| V1.0 | 2026-12-22 | 编排配置改为服务端数据库读取、Runner 零配置文件：通道 / API 地址、单帧上限、令牌签发方与有效期、两把 EdDSA 签名私钥均取服务端 `ai_runner_config`（管理端维护），Runner 不读数据库，启动参数全部由编排器经环境变量或每批次 Secret 注入（1.2、2、3.1、3.3.1、3.3.2、5、6.2）。 |
