import assert from 'node:assert/strict';
import test from 'node:test';
import { validateOrigin, validateRuntimeConfig } from '../src/shared/runtime-config.mjs';

const VALID = Object.freeze({ serverOrigin: 'https://api.example.com', publicOrigin: 'https://example.com' });

test('HTTPS origin 归一化为标准 origin', () => {
  assert.deepEqual(validateOrigin('https://api.example.com/'), { ok: true, value: 'https://api.example.com' });
  assert.deepEqual(validateOrigin('https://example.com:443'), { ok: true, value: 'https://example.com' });
});

test('拒绝非 HTTPS、凭据、路径与畸形 origin', () => {
  for (const value of [
    'http://api.example.com',
    'file:///etc/passwd',
    'https://user:pass@api.example.com',
    'https://api.example.com/v1',
    'https://api.example.com/?a=1',
    'https://api.example.com/#x',
    'not a url',
    '',
    42,
    null,
  ]) {
    assert.equal(validateOrigin(value).ok, false, `不应接受 ${String(value)}`);
  }
});

test('运行时配置只接受两个 HTTPS origin 且结果冻结', () => {
  const checked = validateRuntimeConfig(VALID);
  assert.equal(checked.ok, true);
  assert.equal(Object.isFrozen(checked.value), true);
  assert.deepEqual(checked.value, VALID);
});

test('拒绝额外字段、缺失字段与非字符串值', () => {
  for (const value of [
    null,
    [],
    {},
    { serverOrigin: VALID.serverOrigin },
    { ...VALID, extra: 'x' },
    { serverOrigin: VALID.serverOrigin, publicOrigin: VALID.publicOrigin, token: 'secret' },
    { serverOrigin: 1, publicOrigin: VALID.publicOrigin },
  ]) {
    assert.equal(validateRuntimeConfig(value).ok, false);
  }
});
