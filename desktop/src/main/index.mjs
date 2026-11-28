import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { app, BrowserWindow, ipcMain } from 'electron';
import { IPC_CHANNELS } from '../shared/ipc-contract.mjs';
import { createIpcHandlers } from './handlers.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../..');
const PRELOAD = path.join(ROOT, 'src/preload/generated.cjs');
const TEST_ENTRY = path.join(ROOT, 'test-entry/index.html');
const SMOKE = process.argv.includes('--smoke');

function notifyStateChanged(state) {
  for (const window of BrowserWindow.getAllWindows()) {
    if (!window.isDestroyed()) window.webContents.send(IPC_CHANNELS.STATE_CHANGED, state);
  }
}

function runSmoke(window) {
  const deadline = Date.now() + 15000;
  const poll = async () => {
    try {
      const status = await window.webContents.executeJavaScript('document.body.dataset.smoke');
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
  setTimeout(poll, 100);
}

function createWindow() {
  const window = new BrowserWindow({
    width: 720,
    height: 480,
    show: !SMOKE,
    webPreferences: {
      preload: PRELOAD,
      sandbox: true,
      contextIsolation: true,
      nodeIntegration: false,
      nodeIntegrationInWorker: false,
      webSecurity: true,
      webviewTag: false,
    },
  });

  window.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
  window.webContents.on('will-navigate', (event, url) => {
    if (!url.startsWith('file://')) event.preventDefault();
  });
  window.loadFile(TEST_ENTRY);
  if (SMOKE) runSmoke(window);
  return window;
}

app.whenReady().then(() => {
  createIpcHandlers(ipcMain, notifyStateChanged);
  createWindow();
});

app.on('activate', () => {
  if (BrowserWindow.getAllWindows().length === 0) createWindow();
});

app.on('window-all-closed', () => app.quit());
