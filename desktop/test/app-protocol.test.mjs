import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { APP_ORIGIN, SMOKE_ROUTE } from '../src/shared/origins.mjs';
import { createAppProtocolHandler, mimeFor, resolveResource } from '../src/main/app-protocol.mjs';

function fixture() {
  const root = mkdtempSync(path.join(tmpdir(), 'robotest-app-protocol-'));
  mkdirSync(path.join(root, 'assets'));
  writeFileSync(path.join(root, 'index.html'), '<html><body>spa</body></html>');
  writeFileSync(path.join(root, 'assets/app.js'), 'console.log(1)');
  const smokeRoot = mkdtempSync(path.join(tmpdir(), 'robotest-smoke-entry-'));
  writeFileSync(path.join(smokeRoot, 'entry.html'), '<html><body>smoke</body></html>');
  return { root, smokeEntry: path.join(smokeRoot, 'entry.html'), cleanup: () => {
    rmSync(root, { recursive: true, force: true });
    rmSync(smokeRoot, { recursive: true, force: true });
  } };
}

test('MIME 映射覆盖 Web 产物常见类型', () => {
  assert.equal(mimeFor('a.js'), 'text/javascript; charset=utf-8');
  assert.equal(mimeFor('a.css'), 'text/css; charset=utf-8');
  assert.equal(mimeFor('a.unknown'), 'application/octet-stream');
});

test('资源解析区分子应用资源、SPA 路由与缺失资源', () => {
  const f = fixture();
  try {
    assert.deepEqual(resolveResource('/assets/app.js', f.root), {
      kind: 'file',
      path: path.join(f.root, 'assets/app.js'),
    });
    assert.deepEqual(resolveResource('/deep/client/route', f.root), { kind: 'spa' });
    assert.deepEqual(resolveResource('/', f.root), { kind: 'spa' });
    assert.deepEqual(resolveResource('/assets/missing.js', f.root), {
      kind: 'error',
      status: 404,
      message: 'resource not found',
    });
  } finally {
    f.cleanup();
  }
});

test('目录越界与畸形路径被拒绝', () => {
  const f = fixture();
  try {
    for (const pathname of ['/../../etc/passwd', '/%2e%2e/%2e%2e/etc/passwd', '/..\\secret', '/bad\0path']) {
      const result = resolveResource(pathname, f.root);
      assert.equal(result.kind, 'error');
      assert.equal(result.status, 403);
    }
  } finally {
    f.cleanup();
  }
});

test('协议处理仅接受 app://robotest 且提供 SPA 回退与错误状态', async () => {
  const f = fixture();
  try {
    const handler = createAppProtocolHandler({ webDist: f.root, smokeEntry: f.smokeEntry, smoke: true });

    const spa = await handler({ url: `${APP_ORIGIN}/deep/route` });
    assert.equal(spa.status, 200);
    assert.match(spa.headers.get('content-type'), /text\/html/);
    assert.match(await spa.text(), /spa/);

    const asset = await handler({ url: `${APP_ORIGIN}/assets/app.js` });
    assert.equal(asset.status, 200);
    assert.match(asset.headers.get('content-type'), /javascript/);

    const missing = await handler({ url: `${APP_ORIGIN}/assets/missing.js` });
    assert.equal(missing.status, 404);

    const foreign = await handler({ url: 'https://evil.example.com/' });
    assert.equal(foreign.status, 403);

    const smoke = await handler({ url: `${APP_ORIGIN}${SMOKE_ROUTE}?mode=production` });
    assert.equal(smoke.status, 200);
    assert.match(await smoke.text(), /smoke/);
  } finally {
    f.cleanup();
  }
});

test('非 smoke 模式不提供测试入口路由', async () => {
  const f = fixture();
  try {
    const handler = createAppProtocolHandler({ webDist: f.root, smokeEntry: f.smokeEntry, smoke: false });
    const response = await handler({ url: `${APP_ORIGIN}${SMOKE_ROUTE}` });
    assert.equal(response.status, 200);
    assert.match(await response.text(), /spa/);
  } finally {
    f.cleanup();
  }
});
