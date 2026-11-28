# RoboTest Desktop（P0 零依赖安全壳骨架）

本目录是桌面版的顶层壳工程占位，当前只交付**不依赖外部包**的安全壳骨架、窄 IPC 契约与独立校验/清单构建链。不包含页面、面板 UI、打包配置、Runner 子进程托管或任何凭据处理。

## 依赖门禁

- Electron / electron-builder 在 `docs/06-implementation-plan/08-ai-ui-testing-plan.md` §2.5 与 `docs/04-detailed-design/03-function-testing/09-ai-ui-testing.md` §6.4 中登记为**过会项**，仓库尚无过会决议记录；本目录不声明这两个依赖可用，也不引入它们。
- 真实 Electron 主进程、打包产物与 Runner 托管待依赖过会、`runner/` 接口与 P7 依赖就绪后实现；`desktop/` 的 lint / 构建 / 测试纳入 `scripts/validate.mjs` 属 WP-8.3，当前未登记，不以本目录脚本替代全量门禁。
- 本机执行端面板见 `docs/05-interaction-design/03-function-testing/07-workspace-ui-ai-execution.md` §2.7；原型未确认前不编码 UI。

## 本地命令

```bash
cd desktop
pnpm run check   # 零依赖静态门禁：禁止外部/执行类依赖、非法 IPC 通道
pnpm run test    # node:test + 覆盖率阈值（70%）
pnpm run build   # 生成 .build/manifest.json（源码清单与 IPC 契约），非 Electron 打包
```

## 安全边界

- `window.electronBridge` 只暴露 `getRunnerState`、`startRunner`、`stopRunner`、`getRunnerLogTail`、`subscribeRunnerState`；载荷按方法白名单校验，未知方法、任意命令/脚本/参数对象不进入主进程。
- 形态判别只是呈现策略（存在全局桥即桌面版），不是授权边界；服务端仍按既有成员归属与执行端可用性校验。
- 日志尾部最多 200 行并交由统一脱敏层处理；桥不返回 ownerToken、sharedKey、环境账号密码或配置路径。
- 壳骨架通过注入 host 适配器工作，不引入 `child_process`、不执行脚本、不读取配置文件；真实托管只在过会后接入 Runner 窄接口。
