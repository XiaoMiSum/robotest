import { readFileSync } from 'node:fs';
import path from 'node:path';

export const RUNTIME_CONFIG_FILE = 'runtime-config.json';

export function validateOrigin(value) {
  if (typeof value !== 'string' || value.length === 0) {
    return { ok: false, error: 'origin 必须为非空字符串' };
  }

  let url;
  try {
    url = new URL(value);
  } catch {
    return { ok: false, error: 'origin 不是合法 URL' };
  }

  if (url.protocol !== 'https:') return { ok: false, error: 'origin 必须使用 HTTPS' };
  if (url.username || url.password) return { ok: false, error: 'origin 不得包含凭据' };
  if (url.pathname !== '/' || url.search || url.hash) {
    return { ok: false, error: 'origin 不得包含路径、查询串或片段' };
  }
  if (!url.hostname || url.hostname.includes(' ')) return { ok: false, error: 'origin 主机名非法' };

  return { ok: true, value: url.origin };
}

export function validateRuntimeConfig(input) {
  if (input === null || typeof input !== 'object' || Array.isArray(input)) {
    return { ok: false, error: 'runtime config 必须为对象' };
  }

  const keys = Reflect.ownKeys(input);
  if (keys.length !== 2 || !keys.includes('serverOrigin') || !keys.includes('publicOrigin')) {
    return { ok: false, error: 'runtime config 只接受 serverOrigin 与 publicOrigin' };
  }

  const server = validateOrigin(input.serverOrigin);
  if (!server.ok) return { ok: false, error: `serverOrigin: ${server.error}` };
  const publicOrigin = validateOrigin(input.publicOrigin);
  if (!publicOrigin.ok) return { ok: false, error: `publicOrigin: ${publicOrigin.error}` };

  return {
    ok: true,
    value: Object.freeze({ serverOrigin: server.value, publicOrigin: publicOrigin.value }),
  };
}

export function loadRuntimeConfig(root, mode) {
  if (mode === 'dev') return null;

  const raw = readFileSync(path.join(root, RUNTIME_CONFIG_FILE), 'utf8');
  let parsed;
  try {
    parsed = JSON.parse(raw);
  } catch {
    throw new Error('runtime-config.json 不是合法 JSON');
  }

  const checked = validateRuntimeConfig(parsed);
  if (!checked.ok) throw new Error(`runtime-config.json 校验失败: ${checked.error}`);
  return checked.value;
}
