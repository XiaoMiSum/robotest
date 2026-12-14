#!/usr/bin/env node
import { createHash } from 'node:crypto';
import { existsSync, mkdirSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { CONFIG_METHOD, INVOKE_METHODS, IPC_CHANNELS, SUBSCRIBE_METHOD } from '../src/shared/ipc-contract.mjs';
import { validateRuntimeConfig } from '../src/shared/runtime-config.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const CHECK_ONLY = process.argv.includes('--check-only');
const FORBIDDEN_SPECIFIERS = new Set(['child_process', 'node:child_process', 'vm', 'node:vm']);
const ELECTRON_SPECIFIERS = new Set(['electron', 'electron/renderer', 'electron/common']);
const ELECTRON_IMPORTERS = new Set(['src/main/index.mjs', 'src/preload/generated.cjs']);
const FORBIDDEN_CALLS = /\b(?:exec|execFile|spawn|fork)\s*\(|\bnew Function\s*\(/;
const RUNNER_HOST_FILE = 'src/host/runner-host.mjs';
const RUNNER_SPAWN_CALL = /\bspawn\s*\(\s*process\.execPath\s*,/;
const DANGEROUS_CHANNEL = /(?:exec|spawn|shell|command|script|eval)/i;

function collectSources(dir, found = []) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) collectSources(full, found);
    else if (entry.isFile() && /\.(?:mjs|cjs)$/.test(entry.name)) found.push(full);
  }
  return found;
}

function collectAllFiles(dir, found = []) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) collectAllFiles(full, found);
    else if (entry.isFile()) found.push(full);
  }
  return found;
}

function sha256(filePath) {
  return createHash('sha256').update(readFileSync(filePath)).digest('hex');
}

const failures = [];
const sourceFiles = collectSources(path.join(ROOT, 'src')).sort();

if (!existsSync(path.join(ROOT, 'src/preload/generated.cjs'))) {
  failures.push('缺少 src/preload/generated.cjs，请先运行 pnpm run generate:preload');
}

for (const file of sourceFiles) {
  const source = readFileSync(file, 'utf8');
  const rel = path.relative(ROOT, file).split(path.sep).join('/');
  for (const match of source.matchAll(/(?:from\s+|import\s*\(|require\s*\()(['"])([^'"]+)\1/g)) {
    const specifier = match[2];
    if (ELECTRON_SPECIFIERS.has(specifier)) {
      if (!ELECTRON_IMPORTERS.has(rel)) failures.push(`${rel}: 仅主进程与生成的 preload 可引入 ${specifier}`);
    } else if (specifier === 'node:child_process') {
      if (rel !== RUNNER_HOST_FILE) failures.push(`${rel}: 仅执行端托管模块可引入 node:child_process`);
    } else if (FORBIDDEN_SPECIFIERS.has(specifier) || (!specifier.startsWith('node:') && !specifier.startsWith('.'))) {
      failures.push(`${rel}: 禁止依赖 ${specifier}`);
    }
  }
  const isRunnerHost = rel === RUNNER_HOST_FILE;
  const callSource = isRunnerHost ? source.replace(RUNNER_SPAWN_CALL, '') : source;
  if (FORBIDDEN_CALLS.test(callSource)) failures.push(`${rel}: 禁止通用命令或脚本执行调用`);
  if (isRunnerHost) {
    if (!RUNNER_SPAWN_CALL.test(source)) failures.push('执行端托管必须以 process.execPath 受控拉起 Runner');
    if (/\bshell\s*:\s*true/.test(source)) failures.push('执行端托管禁止 shell 执行');
    if (!/stdio\s*:\s*\[\s*'pipe'\s*,\s*'pipe'\s*,\s*'pipe'\s*\]/.test(source)) {
      failures.push('执行端托管必须使用受控 stdio');
    }
  }
}

for (const channel of Object.values(IPC_CHANNELS)) {
  if (!channel.startsWith('runner:') || DANGEROUS_CHANNEL.test(channel)) {
    failures.push(`IPC 通道不在白名单内: ${channel}`);
  }
}
for (const method of Object.keys(INVOKE_METHODS)) {
  if (!/^[a-z][a-zA-Z]+$/.test(method)) failures.push(`IPC 方法名非法: ${method}`);
}
if (SUBSCRIBE_METHOD !== 'subscribeRunnerState') failures.push('订阅方法名变更需重新评审窄接口');
if (CONFIG_METHOD !== 'getRuntimeConfig') failures.push('配置桥方法名变更需与 Web 端重新约定');
if (!Object.isFrozen(IPC_CHANNELS) || !Object.isFrozen(INVOKE_METHODS)) {
  failures.push('IPC 契约必须冻结');
}

const configPath = path.join(ROOT, 'runtime-config.json');
let runtimeConfig = null;
if (!existsSync(configPath)) {
  failures.push('缺少 runtime-config.json');
} else {
  try {
    const checked = validateRuntimeConfig(JSON.parse(readFileSync(configPath, 'utf8')));
    if (!checked.ok) failures.push(`runtime-config.json 校验失败: ${checked.error}`);
    else runtimeConfig = checked.value;
  } catch (error) {
    failures.push(`runtime-config.json 解析失败: ${error.message}`);
  }
}

const webDist = path.join(ROOT, '../web/dist');
const webDistExists = existsSync(path.join(webDist, 'index.html'));
if (!webDistExists) {
  const message = '缺少 web/dist/index.html，生产打包需同一次构建的 Web 产物';
  if (CHECK_ONLY) console.warn(`⚠ ${message}`);
  else failures.push(message);
}

if (failures.length > 0) {
  console.error('桌面壳构建门禁失败：');
  for (const failure of failures) console.error(`  - ${failure}`);
  process.exitCode = 1;
} else if (CHECK_ONLY) {
  console.log(`桌面壳检查通过：${sourceFiles.length} 个源文件，${Object.keys(INVOKE_METHODS).length + 2} 个窄桥方法`);
} else {
  const webFiles = collectAllFiles(webDist).sort();
  const manifest = {
    schemaVersion: 3,
    package: 'robotest-desktop',
    electronPackaging: 'approved-unsigned-local-test',
    protocol: { scheme: 'app', host: 'robotest', spaFallback: true, traversalGuard: true },
    runtimeConfig,
    files: sourceFiles.map((file) => ({ path: path.relative(ROOT, file), sha256: sha256(file) })),
    webDist: {
      root: '../web/dist',
      files: webFiles.map((file) => ({ path: path.relative(ROOT, file), sha256: sha256(file) })),
    },
    ipc: {
      channels: Object.values(IPC_CHANNELS),
      methods: [...Object.keys(INVOKE_METHODS), SUBSCRIBE_METHOD, CONFIG_METHOD],
    },
  };
  const outputDir = path.join(ROOT, '.build');
  mkdirSync(outputDir, { recursive: true });
  writeFileSync(path.join(outputDir, 'manifest.json'), `${JSON.stringify(manifest, null, 2)}\n`);
  console.log(`桌面壳清单已生成：.build/manifest.json（web/dist ${webFiles.length} 个文件）`);
  console.log('Electron 测试打包请用 pnpm run package:test；本清单不是安装包。');
}
