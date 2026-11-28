#!/usr/bin/env node
import { createHash } from 'node:crypto';
import { mkdirSync, readFileSync, readdirSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { INVOKE_METHODS, IPC_CHANNELS, SUBSCRIBE_METHOD } from '../src/shared/ipc-contract.mjs';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const CHECK_ONLY = process.argv.includes('--check-only');
const FORBIDDEN_SPECIFIERS = new Set(['electron', 'child_process', 'node:child_process', 'vm', 'node:vm']);
const FORBIDDEN_CALLS = /\b(?:exec|execFile|spawn|fork)\s*\(|\bnew Function\s*\(/;
const DANGEROUS_CHANNEL = /(?:exec|spawn|shell|command|script|eval)/i;

function collectSources(dir, found = []) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) collectSources(full, found);
    else if (entry.isFile() && entry.name.endsWith('.mjs')) found.push(full);
  }
  return found;
}

const failures = [];
const sourceFiles = collectSources(path.join(ROOT, 'src')).sort();

for (const file of sourceFiles) {
  const source = readFileSync(file, 'utf8');
  const rel = path.relative(ROOT, file);
  for (const match of source.matchAll(/(?:from\s+|import\s*\(|require\s*\()(['"])([^'"]+)\1/g)) {
    const specifier = match[2];
    if (FORBIDDEN_SPECIFIERS.has(specifier) || (!specifier.startsWith('node:') && !specifier.startsWith('.'))) {
      failures.push(`${rel}: 禁止依赖 ${specifier}`);
    }
  }
  if (FORBIDDEN_CALLS.test(source)) failures.push(`${rel}: 禁止通用命令或脚本执行调用`);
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
if (!Object.isFrozen(IPC_CHANNELS) || !Object.isFrozen(INVOKE_METHODS)) {
  failures.push('IPC 契约必须冻结');
}

if (failures.length > 0) {
  console.error('桌面壳构建门禁失败：');
  for (const failure of failures) console.error(`  - ${failure}`);
  process.exitCode = 1;
} else if (CHECK_ONLY) {
  console.log(`桌面壳检查通过：${sourceFiles.length} 个源文件，${Object.keys(INVOKE_METHODS).length + 1} 个窄桥方法`);
} else {
  const manifest = {
    schemaVersion: 1,
    package: 'robotest-desktop',
    electronPackaging: 'pending-dependency-approval',
    files: sourceFiles.map((file) => ({
      path: path.relative(ROOT, file),
      sha256: createHash('sha256').update(readFileSync(file)).digest('hex'),
    })),
    ipc: {
      channels: Object.values(IPC_CHANNELS),
      methods: [...Object.keys(INVOKE_METHODS), SUBSCRIBE_METHOD],
    },
  };
  const outputDir = path.join(ROOT, '.build');
  mkdirSync(outputDir, { recursive: true });
  writeFileSync(path.join(outputDir, 'manifest.json'), `${JSON.stringify(manifest, null, 2)}\n`);
  console.log('桌面壳零依赖清单已生成：.build/manifest.json');
  console.log('Electron 打包在依赖过会前不提供，本产物不是可执行安装包。');
}
