import assert from 'node:assert/strict';
import test from 'node:test';
import { APP_ORIGIN, DEV_ORIGINS } from '../src/shared/origins.mjs';
import { NAVIGATION, classifyNavigation, safeDownloadFilename } from '../src/main/navigation.mjs';

const CONTEXT = { appOrigin: APP_ORIGIN, localOrigins: [] };

test('同应用链接保留在应用内', () => {
  for (const url of [`${APP_ORIGIN}/`, `${APP_ORIGIN}/workspace?tab=x`, `${APP_ORIGIN}`]) {
    assert.equal(classifyNavigation(url, CONTEXT), NAVIGATION.APP);
  }
});

test('开发 Vite 来源仅开发环境视为应用内', () => {
  assert.equal(classifyNavigation(DEV_ORIGINS[0], { ...CONTEXT, localOrigins: DEV_ORIGINS }), NAVIGATION.APP);
  assert.equal(classifyNavigation(DEV_ORIGINS[0], CONTEXT), NAVIGATION.DENY);
});

test('外部 HTTPS 交系统浏览器，其余协议一律拒绝', () => {
  assert.equal(classifyNavigation('https://docs.example.com/a', CONTEXT), NAVIGATION.EXTERNAL_HTTPS);
  for (const url of [
    'http://evil.example.com/',
    'file:///etc/passwd',
    'javascript:alert(1)',
    'data:text/html,x',
    'app://robotest.evil.com/',
    'not a url',
  ]) {
    assert.equal(classifyNavigation(url, CONTEXT), NAVIGATION.DENY, `不应放行 ${url}`);
  }
});

test('下载文件名去除路径与危险字符', () => {
  assert.equal(safeDownloadFilename('report.pdf'), 'report.pdf');
  assert.equal(safeDownloadFilename('../../etc/passwd'), 'passwd');
  assert.equal(safeDownloadFilename('a\\b:c*d?.txt'), 'a_b_c_d_.txt');
  assert.equal(safeDownloadFilename(''), 'download');
  assert.equal(safeDownloadFilename('x'.repeat(300)).length, 120);
});
