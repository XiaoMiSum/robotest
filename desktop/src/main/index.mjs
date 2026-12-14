import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { app, BrowserWindow, ipcMain, Menu, protocol, session, shell } from 'electron';
import { IPC_CHANNELS } from '../shared/ipc-contract.mjs';
import { APP_ORIGIN, CORS_PROBE_ROUTE, DEV_ORIGINS, SMOKE_ORIGINS, SMOKE_ROUTE } from '../shared/origins.mjs';
import { loadRuntimeConfig } from '../shared/runtime-config.mjs';
import { installAppProtocol, registerAppScheme } from './app-protocol.mjs';
import { NAVIGATION, classifyNavigation, safeDownloadFilename } from './navigation.mjs';
import { isolateSessionForService } from './session-isolation.mjs';
import { createIpcHandlers } from './handlers.mjs';
import { installEditingShortcuts, shouldRemoveDefaultMenu } from './shortcuts.mjs';
import { createRunnerHost, resolveRunnerHostConfig } from '../host/runner-host.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const PRELOAD = path.join(ROOT, 'src/preload/generated.cjs');
const SMOKE_ENTRY = path.join(ROOT, 'test-entry/index.html');
const CORS_ENTRY = path.join(ROOT, 'test-entry/cors-probe.html');
const WEB_DIST = app.isPackaged ? path.join(process.resourcesPath, 'web-dist') : path.join(ROOT, '../web/dist');
const RUNNER_ENTRY = app.isPackaged
  ? path.join(process.resourcesPath, 'runner', 'dist', 'src', 'cli', 'bin.js')
  : path.join(ROOT, '../runner/dist/src/cli/bin.js');

const DEBUG = process.env.ROBOTEST_DESKTOP_DEBUG === '1';
const debug = (message) => {
  if (DEBUG) console.error(`[desktop:debug] ${message}`);
};

// 打包后的 argv 没有 `electron .` 的脚本位，标志位必须在完整 argv 中查找。
const ARGS = process.argv;
const SMOKE = ARGS.includes('--smoke');
const SMOKE_DEV = ARGS.includes('--smoke-dev');
const CORS_PROBE = ARGS.includes('--cors-probe');
const DEV = ARGS.includes('--dev') || SMOKE_DEV;
const MODE = DEV ? 'dev' : 'production';
const CONFIG = loadRuntimeConfig(ROOT, MODE);
const LOCAL_ORIGINS = DEV ? [...DEV_ORIGINS, ...(SMOKE_DEV ? SMOKE_ORIGINS : [])] : [];
const TRUSTED_ORIGINS = DEV ? LOCAL_ORIGINS : [APP_ORIGIN];

// 特权 scheme 注册必须在 app.whenReady() 之前，且是全局注册（对所有 session 生效）。
registerAppScheme(protocol);

function targetUrl() {
  if (CORS_PROBE) return `${APP_ORIGIN}${CORS_PROBE_ROUTE}`;
  if (SMOKE) return `${APP_ORIGIN}${SMOKE_ROUTE}?mode=production`;
  if (SMOKE_DEV) return `${SMOKE_ORIGINS[0]}/smoke.html?mode=dev`;
  if (DEV) return `${DEV_ORIGINS[0]}/`;
  return `${APP_ORIGIN}/`;
}

function notifyStateChanged(state) {
  for (const window of BrowserWindow.getAllWindows()) {
    if (!window.isDestroyed() && !window.webContents.isDestroyed()) {
      window.webContents.send(IPC_CHANNELS.STATE_CHANGED, state);
    }
  }
}

function applyNavigationPolicy(window) {
  const context = { appOrigin: APP_ORIGIN, localOrigins: LOCAL_ORIGINS };

  window.webContents.setWindowOpenHandler(({ url }) => {
    const kind = classifyNavigation(url, context);
    if (kind === NAVIGATION.EXTERNAL_HTTPS) {
      shell.openExternal(url).catch(() => {});
      return { action: 'deny' };
    }
    return { action: kind === NAVIGATION.APP ? 'allow' : 'deny' };
  });

  window.webContents.on('will-navigate', (event, url) => {
    const kind = classifyNavigation(url, context);
    if (kind === NAVIGATION.EXTERNAL_HTTPS) {
      event.preventDefault();
      shell.openExternal(url).catch(() => {});
      return;
    }
    if (kind !== NAVIGATION.APP) event.preventDefault();
  });
}

function applyDownloadPolicy(appSession) {
  appSession.on('will-download', (_event, item) => {
    const downloads = app.getPath('downloads');
    item.setSavePath(path.join(downloads, safeDownloadFilename(item.getFilename())));
  });
}

function runSmoke(window) {
  const deadline = Date.now() + 20000;
  const poll = async () => {
    try {
      const status = await window.webContents.executeJavaScript('document.body && document.body.dataset.smoke');
      if (status === 'done' || status === 'error') {
        const result = await window.webContents.executeJavaScript('document.getElementById("result").textContent');
        console.log(`[desktop-smoke] ${result}`);
        if (status === 'error') app.exit(1);
        else app.quit();
        return;
      }
    } catch (error) {
      console.error(`[desktop-smoke] 读取测试入口失败: ${error.message}`);
      app.exit(1);
      return;
    }
    if (Date.now() >= deadline) {
      console.error('[desktop-smoke] 超时');
      app.exit(1);
      return;
    }
    setTimeout(poll, 100);
  };
  debug('smoke poller started');
  setTimeout(poll, 100);
}

function createWindow(appSession) {
  const window = new BrowserWindow({
    width: 1180,
    height: 760,
    show: !SMOKE && !SMOKE_DEV && !CORS_PROBE,
    webPreferences: {
      session: appSession,
      preload: PRELOAD,
      sandbox: true,
      contextIsolation: true,
      nodeIntegration: false,
      nodeIntegrationInWorker: false,
      webSecurity: true,
      webviewTag: false,
    },
  });

  applyNavigationPolicy(window);
  installEditingShortcuts(window.webContents);
  debug(`loading ${targetUrl()}`);
  window.webContents.on('did-fail-load', (_event, code, description, url) => {
    console.error(`[desktop] 页面加载失败 ${code} ${description} ${url}`);
    if (SMOKE || SMOKE_DEV || CORS_PROBE) app.exit(1);
  });
  window.loadURL(targetUrl()).catch((error) => {
    console.error(`[desktop] loadURL 失败: ${error.message}`);
    if (SMOKE || SMOKE_DEV || CORS_PROBE) app.exit(1);
  });
  if (SMOKE || SMOKE_DEV || CORS_PROBE) runSmoke(window);
  return window;
}

debug(`startup packaged=${app.isPackaged} args=${JSON.stringify(ARGS)}`);

let runnerHost = null;

app.whenReady().then(async () => {
  debug('ready');
  if (shouldRemoveDefaultMenu()) Menu.setApplicationMenu(null);
  const appSession = session.fromPartition('persist:robotest');
  // protocol.handle 作用于调用它的 session：窗口使用独立 partition，必须在同一 session 上注册。
  installAppProtocol(appSession.protocol, {
    webDist: WEB_DIST,
    smokeEntry: SMOKE_ENTRY,
    corsEntry: CORS_ENTRY,
    smoke: SMOKE,
    corsProbe: CORS_PROBE,
  });
  debug('protocol installed');
  await isolateSessionForService(appSession, app.getPath('userData'), CONFIG?.serverOrigin ?? null);
  debug('session isolated');
  applyDownloadPolicy(appSession);
  runnerHost = createRunnerHost({
    config: resolveRunnerHostConfig({
      runtimeConfig: CONFIG,
      env: process.env,
      configDir: app.getPath('userData'),
      runnerEntry: RUNNER_ENTRY,
      dev: DEV,
    }),
    onChange: notifyStateChanged,
  });
  createIpcHandlers(ipcMain, notifyStateChanged, TRUSTED_ORIGINS, runnerHost);
  debug('ipc registered');
  createWindow(appSession);
  debug('window created');
}).catch((error) => {
  console.error('[desktop] 启动失败:', error.message);
  app.exit(1);
});

app.on('activate', () => {
  if (BrowserWindow.getAllWindows().length === 0) createWindow(session.fromPartition('persist:robotest'));
});

let quitting = false;
app.on('before-quit', (event) => {
  if (quitting) return;
  event.preventDefault();
  quitting = true;
  void runnerHost?.stop().finally(() => app.quit());
});

app.on('window-all-closed', () => app.quit());
