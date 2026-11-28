#!/usr/bin/env node
import { spawnSync } from 'node:child_process';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const SCRIPT_DIR = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(SCRIPT_DIR, '..');
const OUTPUT = path.join(ROOT, 'src/preload/generated.cjs');

export function renderPreloadBundle() {
  const contract = readFileSync(path.join(ROOT, 'src/shared/ipc-contract.mjs'), 'utf8')
    .replace(/^export /gm, '');
  const bridge = readFileSync(path.join(ROOT, 'src/host/narrow-bridge.mjs'), 'utf8')
    .replace(/^import .*?;\r?\n/gm, '')
    .replace(/^export /gm, '');

  const output = `// 沙箱 preload 不支持 ESM import：由 scripts/generate-preload.mjs 从窄桥源码生成单文件 CJS。
const { contextBridge, ipcRenderer } = require('electron');

${contract}
${bridge}
const host = {
  invoke: (channel, payload) => {
    const spec = Object.values(INVOKE_METHODS).find((candidate) => candidate.channel === channel);
    if (!spec) return Promise.reject(new Error('unsupported channel'));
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
  console.log('沙箱 preload 已生成：src/preload/generated.cjs');
}
