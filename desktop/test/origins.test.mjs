import assert from 'node:assert/strict';
import test from 'node:test';
import {
  APP_ORIGIN,
  DEV_ORIGINS,
  SMOKE_ORIGINS,
  isAllowedRendererOrigin,
  isAppUrl,
  isExternalHttps,
  matchesOrigin,
  originOf,
} from '../src/shared/origins.mjs';

test('允许列表仅含本机开发来源与受控协议', () => {
  assert.equal(APP_ORIGIN, 'app://robotest');
  assert.deepEqual([...DEV_ORIGINS], ['http://127.0.0.1:5173', 'http://localhost:5173']);
  for (const origin of SMOKE_ORIGINS) {
    assert.match(origin, /^http:\/\/(127\.0\.0\.1|localhost):5199$/);
  }
});

test('origin 比较精确匹配 host 与协议', () => {
  assert.equal(originOf(new URL('app://robotest/a')), 'app://robotest');
  assert.equal(isAppUrl('app://robotest/a'), true);
  assert.equal(isAppUrl('app://robotest.evil.com/a'), false);
  assert.equal(matchesOrigin('http://127.0.0.1:5173/x', DEV_ORIGINS), true);
  assert.equal(matchesOrigin('http://127.0.0.1:5174/x', DEV_ORIGINS), false);
  assert.equal(isAllowedRendererOrigin('https://evil.example.com/', [APP_ORIGIN]), false);
});

test('外部 HTTPS 判定排除非 HTTPS 与畸形 URL', () => {
  assert.equal(isExternalHttps('https://docs.example.com/a'), true);
  assert.equal(isExternalHttps('http://docs.example.com/a'), false);
  assert.equal(isExternalHttps('javascript:alert(1)'), false);
  assert.equal(isExternalHttps('bad url'), false);
});
