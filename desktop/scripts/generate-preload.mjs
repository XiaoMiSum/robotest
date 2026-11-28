#!/usr/bin/env node
import { spawnSync } from 'node:child_process';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { APP_ORIGIN, DEV_ORIGINS, SMOKE_ORIGINS } from '../src/shared/origins.mjs';
import { loadRuntimeConfig } from '../src/shared/runtime-config.mjs';

const SCRIPT_DIR = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(SCRIPT_DIR, '..');
const OUTPUT = path.join(ROOT, 'src/preload/generated.cjs');
const DEV = process.argv.includes('--dev') || process.env.ROBOTEST_DESKTOP_MODE === 'dev';

function withoutModuleSyntax(source) {
  return source.replace(/^import .*?;\r?\n/gm, '').replace(/^export /gm, '');
}

export function renderPreloadBundle(options = {}) {
  const dev = options.dev ?? DEV;
  const config = options.config ?? loadRuntimeConfig(ROOT, dev ? 'dev' : 'production');
  const origins = withoutModuleSyntax(readFileSync(path.join(ROOT, 'src/shared/origins.mjs'), 'utf8'));
  const contract = withoutModuleSyntax(readFileSync(path.join(ROOT, 'src/shared/ipc-contract.mjs'), 'utf8'));
  const bridge = withoutModuleSyntax(readFileSync(path.join(ROOT, 'src/host/narrow-bridge.mjs'), 'utf8'));
  const allowed = dev ? [APP_ORIGIN, ...DEV_ORIGINS, ...SMOKE_ORIGINS] : [APP_ORIGIN];
  const configLiteral = config === null ? 'null' : `Object.freeze(${JSON.stringify(config)})`;

  const output = `// 沙箱 preload 不支持 ESM import：由 scripts/generate-preload.mjs 从单一源码生成单文件 CJS。
const { contextBridge, ipcRenderer } = require('electron');

const RUNTIME_CONFIG = ${configLiteral};
const ALLOWED_RENDERER_ORIGINS = Object.freeze(${JSON.stringify(allowed)});

${origins}

${contract}

${bridge}

const host = {
  invoke: (channel, payload) => {
    const spec = Object.values(INVOKE_METHODS).find((candidate) => candidate.channel === channel);
    if (!spec) return Promise.reject(new Error(DESKTOP_ERRORS.HOST_FAILURE));
    const checked = validatePayload(spec.payload, payload);
    if (!checked.ok) return Promise.reject(new Error(checked.error));
    return ipcRenderer.invoke(channel, checked.value);
  },
  subscribe: (channel, listener) => {
    if (channel !== IPC_CHANNELS.STATE_CHANGED) return () => {};
    const wrapped = (_event, state) => listener(state);
    ipcRenderer.on(channel, wrapped);
    return () => ipcRenderer.removeListener(channel, wrapped);
  },
  getRuntimeConfig: () => {
    if (!isAllowedRendererOrigin(typeof location === 'undefined' ? '' : location.href, ALLOWED_RENDERER_ORIGINS)) return null;
    return RUNTIME_CONFIG;
  },
};

contextBridge.exposeInMainWorld(BRIDGE_KEY, createNarrowBridge(host));
`;

  if (/^\s*(?:import|export)\s/m.test(output)) {
    throw new Error('生成的 preload 仍含 ESM 语句');
  }
  return output;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const output = renderPreloadBundle();
  mkdirSync(path.dirname(OUTPUT), { recursive: true });
  writeFileSync(OUTPUT, output);
  const checked = spawnSync(process.execPath, ['--check', OUTPUT], { encoding: 'utf8' });
  if (checked.status !== 0) {
    console.error(checked.stderr);
    process.exit(1);
  }
  console.log(`沙箱 preload 已生成：src/preload/generated.cjs（${DEV ? 'dev: null config' : 'production: frozen HTTPS config'}）`);
}
