import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import test from 'node:test';
import {
  isolateSessionForService,
  readServiceOrigin,
  shouldClearSession,
  writeServiceOrigin,
} from '../src/main/session-isolation.mjs';

test('服务 origin 变化才清理会话', () => {
  assert.equal(shouldClearSession(null, 'https://api.example.com'), false);
  assert.equal(shouldClearSession('https://a.example.com', 'https://a.example.com'), false);
  assert.equal(shouldClearSession('https://a.example.com', 'https://b.example.com'), true);
  assert.equal(shouldClearSession('https://a.example.com', null), false);
  assert.equal(shouldClearSession('https://a.example.com', ''), false);
});

test('标记文件读写保留当前服务 origin', () => {
  const dir = mkdtempSync(path.join(tmpdir(), 'robotest-session-'));
  try {
    assert.equal(readServiceOrigin(dir), null);
    writeServiceOrigin(dir, 'https://api.example.com');
    assert.equal(readServiceOrigin(dir), 'https://api.example.com');
    writeServiceOrigin(dir, null);
    assert.equal(readServiceOrigin(dir), null);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});

test('切换服务时清理存储并写入新标记', async () => {
  const dir = mkdtempSync(path.join(tmpdir(), 'robotest-session-'));
  const cleared = [];
  const session = { clearStorageData: async () => cleared.push(true) };
  try {
    writeServiceOrigin(dir, 'https://old.example.com');
    const changed = await isolateSessionForService(session, dir, 'https://new.example.com');
    assert.deepEqual(changed, { previousOrigin: 'https://old.example.com', nextOrigin: 'https://new.example.com' });
    assert.equal(cleared.length, 1);
    assert.equal(readServiceOrigin(dir), 'https://new.example.com');

    const same = await isolateSessionForService(session, dir, 'https://new.example.com');
    assert.equal(same.previousOrigin, 'https://new.example.com');
    assert.equal(cleared.length, 1);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
});
