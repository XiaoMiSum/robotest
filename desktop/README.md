# RoboTest Desktop（P0 安全壳与未签名测试打包）

本目录交付桌面版壳的最小可运行骨架：Electron 主进程、沙箱 preload 适配、既有窄 IPC 桥，以及本机未签名测试打包流程。**不包含产品面板 UI、Runner 子进程托管或 ownerToken 处理**；本机执行端面板须待原型单独确认，真实托管待 `runner/` 接口与 WP-7.1 依赖就绪。

## 依赖决议与版本

用户已授权引入必要依赖，Electron / electron-builder 的依赖决议阻塞解除。版本按维护状态固定（精确版本，无 `^`）：

| 依赖 | 固定版本 | 依据 |
| ---- | -------- | ---- |
| `electron` | `45.5.0` | 当前最新稳定版，Node 24.22.3 / Chromium 156，官方支持至 2027-04-27；不使用 46 alpha |
| `electron-builder` | `26.18.1` | 当前最新稳定 v26 补丁；v27 仍为 alpha 且含破坏性变更，暂不采用 |

`pnpm-workspace.yaml` 的 `allowBuilds` 只放行 `electron` 与 `electron-winstaller` 的安装脚本，满足 pnpm 供应链策略；未修改全局配置。

## 本地命令

```bash
cd desktop
pnpm install
pnpm run check            # 静态门禁：依赖白名单、IPC 白名单、无通用执行调用
pnpm run test             # node:test + 覆盖率阈值（70%）
pnpm run generate:preload # 由窄桥 ESM 源码生成单文件沙箱 preload（generated.cjs 不入库）
pnpm run manifest         # 源码清单：.build/manifest.json
pnpm start                # 启动 Electron 加载内部测试入口（非产品 UI）
pnpm run smoke            # 启动并在 stdout 输出内部测试入口结果后退出
pnpm run package:test     # 本机未签名测试打包：--mac --arm64 --dir → dist-test/
```

内部测试入口仅位于 `test-entry/index.html`，用于验证 `electronBridge` 注入、只读状态查询、日志尾部与非法载荷拒绝；不作为设置区面板，也不对接任何业务接口。

## 安全边界

- `BrowserWindow` 固定 `sandbox: true`、`contextIsolation: true`、`nodeIntegration: false`、`nodeIntegrationInWorker: false`、`webSecurity: true`、`webviewTag: false`；新窗口请求一律拒绝，导航仅允许 `file://` 内部入口。
- `window.electronBridge` 只暴露 `getRunnerState` / `startRunner` / `stopRunner` / `getRunnerLogTail` / `subscribeRunnerState`；无论渲染进程传入何种方法名或命令/脚本字段，均在桥层拒绝，主进程只注册契约内的 `ipcMain.handle`。
- 沙箱 preload 不支持 ESM import，因此 `scripts/generate-preload.mjs` 从 `src/shared/ipc-contract.mjs` 与 `src/host/narrow-bridge.mjs` 生成单文件 CommonJS preload，**复用同一份窄 IPC 源码**，不另写一套桥逻辑，也不关闭 sandbox。
- `getRunnerState` 返回本机四态离线快照；`startRunner` 在 WP-7.1 前以统一错误拒绝（不会拉起进程）；`getRunnerLogTail` 返回空数组；不接触 ownerToken、sharedKey、环境凭据或配置路径。
- 形态判别仅作呈现策略，不是授权边界；服务端仍按既有成员归属与执行端可用性校验。
- 测试打包显式 `identity: null`、不启用 hardened runtime、不发布；产物仅本机验证，不能作为签名分发包。`desktop/` 纳入 `scripts/validate.mjs` 仍属 WP-8.3，本端脚本不替代全量门禁。

## 基线文档

- 依赖与工作包：`docs/06-implementation-plan/08-ai-ui-testing-plan.md` §2.5、WP-0.1 / WP-7.1
- 桌面版职责与组件：`docs/04-detailed-design/03-function-testing/09-ai-ui-testing.md` §6.4
- 本机执行端面板（未确认原型，本轮未实现）：`docs/05-interaction-design/03-function-testing/07-workspace-ui-ai-execution.md` §2.7
- 执行端托管协议（待 WP-7.1）：`docs/04-detailed-design/09-runner/02-runner-core.md` §5
