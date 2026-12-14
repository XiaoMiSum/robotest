# RoboTest Desktop（P0 安全壳与未签名测试打包）

本目录交付桌面版应用壳：Electron 主进程、沙箱 preload、窄 IPC 桥、开发期本机 Vite 加载、生产期 `app://robotest` 受控协议与同一次构建的 `web/dist` 打包。已包含真实 Runner 子进程托管：`process.execPath` + `ELECTRON_RUN_AS_NODE=1` 受控拉起 Runner CLI，登录态业务 `access token` 仅经 stdin 注入，不落配置文件、不进命令行、不写日志；桌面与 Runner 不直接交互，注册与心跳一律走服务端 WebSocket（`ws://` / `wss://`）。截图上传由 Runner 使用同一登录态 JWT 调用既有 `POST /api/files`，API 基础地址由壳显式注入。

## 依赖决议与版本

用户已授权引入必要依赖，Electron / electron-builder 的依赖决议阻塞解除。版本按维护状态固定（精确版本，无 `^`）：

| 依赖 | 固定版本 | 依据 |
| ---- | -------- | ---- |
| `electron` | `45.5.0` | 当前最新稳定版；不使用 46 alpha |
| `electron-builder` | `26.18.1` | 当前最新稳定 v26 补丁；v27 仍为 alpha 且含破坏性变更 |

`pnpm-workspace.yaml` 的 `allowBuilds` 只放行 `electron` 与 `electron-winstaller`，未修改全局配置。运行时零外部依赖。

## 加载模型

| 模式 | 入口 | 运行时配置 | 资源来源 |
| ---- | ---- | ---------- | -------- |
| `pnpm start:dev` | `http://127.0.0.1:5173`（或 `localhost:5173`） | `null`，Web 继续走 Vite 同源 `/api` / `/ws` | 本机 Vite |
| `pnpm start` | `app://robotest/` | `runtime-config.json` 的冻结 HTTPS origin | 仓库 `../web/dist` |
| 测试包 | `app://robotest/` | 打包进 `app.asar` 的 `runtime-config.json` | `Resources/web-dist` |

`app://robotest` 在 `app.whenReady()` 前以 `standard` / `secure` / `supportFetchAPI` / `stream` 注册为特权 scheme；handler 注册在窗口实际使用的 `session.fromPartition('persist:robotest').protocol` 上（注册在全局 `protocol` 只覆盖默认 session，会导致 `ERR_FAILED (-2)`）。无扩展名路径回退 `index.html`，带扩展名资源缺失返回 404，解码后路径必须严格位于资源根目录内。

生产配置只接受两个字段 `serverOrigin` / `publicOrigin`，均须为无凭据、无路径/查询/片段的 HTTPS origin；当前值是本机测试占位（`https://api.robotest.example.com` / `https://robotest.example.com`），正式发布前须由部署负责人替换为真实地址。

## 给 Web 侧的桥契约

- 键名：`window.electronBridge`，冻结对象，由沙箱 preload 注入；只暴露以下六个方法。
- `getRuntimeConfig()`：同步返回 `{ serverOrigin: string, publicOrigin: string }` 或 `null`（开发模式）。生产值在 preload 内 `Object.freeze` 且经过 HTTPS/origin 校验；`contextBridge` 会结构化克隆返回值，**渲染侧拿到的对象不再保持 `Object.isFrozen === true`**，请按只读值使用，不要依赖冻结标记跨 world 传递。建议按 `web/src/utils/runtimeConfig.ts` 的现状自行缓存并再次校验。
- `getRunnerState()` / `stopRunner()` / `startRunner({ accessToken })` / `getRunnerLogTail({ lines })`：异步返回 `{ ok, value | error }`。`startRunner` 只接受单字段非空 `accessToken`（1–4096 字符、无控制字符），凭据只写入子进程 stdin；`getRunnerLogTail` 的 `lines` 限制 1–200，默认尾部 200 行，敏感字段显示 `***`，无导出通道。
- `subscribeRunnerState(listener)`：返回退订函数；仅 `runner:stateChanged` 通道，子进程状态经白名单事件映射后推送。
- 未授权调用、iframe / 外页 sender、非白名单 origin、缺部署配置或启动失败分别由 `DESKTOP_FORBIDDEN_FRAME` / `DESKTOP_INVALID_PAYLOAD` / `DESKTOP_HOST_FAILURE` 拒绝，不回传内部细节。

### 执行端部署参数（不入库、不进命令行）

| 来源 | 用途 | 说明 |
| ---- | ---- | ---- |
| `runtime-config.json` 的 `serverOrigin` | 派生 Runner 的 WebSocket 地址与 API 基础地址 | 生产配置必须为冻结 HTTPS origin；WebSocket 按 `https→wss` / `http→ws` 派生，`ROBOTEST_RUNNER_WS_URL` 可显式覆盖，接受 `ws://` / `wss://`；`ROBOTEST_RUNNER_API_BASE_URL` 可显式覆盖截图上传 API 基础地址 |
| `--dev` 缺省值 | 本地联调 | 仅本地开发生效：WebSocket 缺省 `ws://127.0.0.1:58080/ws/runner`、API 缺省 `http://127.0.0.1:58080`，批次签发方 `robotest-dev` / kid `dev` 与 `server` dev profile 的内置公钥配对；显式环境变量优先 |
| `ROBOTEST_RUNNER_BATCH_ISSUER` | 批次令牌签发方 | 缺失时启动以 `DESKTOP_HOST_FAILURE` 拒绝，不臆造部署值（`--dev` 除外） |
| `ROBOTEST_RUNNER_BATCH_PUBLIC_KEYS` | 批次令牌验签公钥 JSON 对象 | 键为 kid、值为 PEM 字符串；配置文件以 `0600` 写入临时目录并在退出时清理 |
| `ROBOTEST_RUNNER_ENTRY` / 内置路径 | Runner CLI 入口 | 开发期指向 `../runner/dist/src/cli/bin.js`，打包期指向 `Resources/runner/dist/src/cli/bin.js`；修改 Runner 源码后需先 `cd runner && pnpm run build`，否则壳会拉起旧产物 |

业务 `access token` 由渲染进程复用当前登录态后直接交给窄桥，桌面壳不持久化、不广播、不写入配置或日志；退出时先 `SIGTERM` 终止子进程，超时再 `SIGKILL`。

## 本地命令

```bash
cd desktop
pnpm install
pnpm run check            # 静态门禁：依赖白名单、IPC 白名单、无通用执行调用、配置校验
pnpm run test             # node:test + 覆盖率阈值（70%）
pnpm run generate:preload # 由窄桥 ESM 源码生成单文件沙箱 preload（generated.cjs 不入库）
pnpm run manifest         # 源码 + web/dist 哈希清单：.build/manifest.json
pnpm run build            # 生成 preload + check + manifest
pnpm run smoke            # app://robotest 生产烟测：桥/SPA/404/越界/真实 web 入口与脚本
pnpm run smoke:local      # 本机受控回环 Server：dev 模式 config=null 与普通 fetch
pnpm run cors:probe       # 自有回环服务，记录 Electron 实际 Origin 与简单/预检请求
pnpm run package:test     # 未签名测试打包：--mac --arm64 --dir → dist-test/
```

打包后复验：

```bash
./dist-test/mac-arm64/RoboTestDesktop.app/Contents/MacOS/RoboTestDesktop --smoke
```

`test-entry/index.html` 与 `test-entry/cors-probe.html` 仅用于 smoke，不是产品页面，也不对接业务接口。

## 实测 CORS / 安全策略（自有临时回环服务，未探测外部目标）

`pnpm run cors:probe` 从 `app://robotest/__cors__` 向 `http://127.0.0.1:5201` 发普通 `fetch`，服务端不返回任何 CORS 响应头：

| 请求 | 服务端实际收到 | 客户端结果 |
| ---- | -------------- | ---------- |
| 简单 GET `/simple` | `Origin: app://robotest`、`Sec-Fetch-Mode: cors`、`Sec-Fetch-Site: cross-site` | `TypeError: Failed to fetch`（缺少 `Access-Control-Allow-Origin`） |
| 自定义头 `/preflight` | `OPTIONS`，`Origin: app://robotest`、`Access-Control-Request-Method: GET`、`Access-Control-Request-Headers: content-type,x-robotest-probe` | `TypeError: Failed to fetch`（预检未通过） |

结论：**Origin 不是 `null`，而是精确的 `app://robotest`**，与代码推断一致；Server 侧当前无 CORS 响应头，真实生产桌面请求会被浏览器端拦截。真实业务 HTTP 接入待规范决议，本目录不加入任何绕过，也未关闭 `webSecurity` 或放宽证书信任。受控 TLS fixture 在未放宽证书信任的前提下会被 TLS 校验先行拒绝，因此本轮用回环 HTTP 观测 Origin 与请求类型。

## 安全边界

- `BrowserWindow` 固定 `sandbox: true`、`contextIsolation: true`、`nodeIntegration: false`、`nodeIntegrationInWorker: false`、`webSecurity: true`、`webviewTag: false`。
- IPC 检查 `event.senderFrame` 必须为无父帧且来源在白名单内；iframe / 外页 / 无帧调用被拒绝。
- 导航仅允许同应用链接（生产 `app://robotest`，开发为本机 Vite）；外部 HTTPS 交系统浏览器；`file:` / `javascript:` / `data:` / 仿冒 `app://robotest.evil.com` 一律拒绝。下载路径经文件名净化。
- 服务 origin 变化时清理 `persist:robotest` 会话存储，避免跨服务残留登录态。
- `pnpm run manifest` 记录 `web/dist` 全部文件 SHA-256，供确认打包产物与 Web 提交一致；`web/dist` 由 Web 侧构建，本目录不改 `web/`。
- 测试打包显式 `identity: null`、不启用 hardened runtime、不发布；产物仅本机验证。`desktop/` 纳入 `scripts/validate.mjs` 仍属 WP-8.3。

## 基线文档

- 依赖与工作包：`docs/06-implementation-plan/08-ai-ui-testing-plan.md` §2.5、WP-0.1 / WP-7.1
- 桌面版职责与组件：`docs/04-detailed-design/03-function-testing/09-ai-ui-testing.md` §6.4
- 本机执行端面板（原型已确认）：`docs/05-interaction-design/03-function-testing/07-workspace-ui-ai-execution.md` §2.7
- 执行端托管协议：`docs/04-detailed-design/09-runner/02-runner-core.md` §5
- 业务 access token 注入口径：`docs/04-detailed-design/03-function-testing/09-ai-ui-testing.md` §6.4
