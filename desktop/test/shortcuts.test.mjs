import assert from 'node:assert/strict';
import test from 'node:test';
import {
  installEditingShortcuts,
  resolveEditingAction,
  shouldRemoveDefaultMenu,
} from '../src/main/shortcuts.mjs';

function fakeWebContents() {
  const listeners = new Map();
  const calls = [];
  const contents = {
    calls,
    on(event, handler) {
      listeners.set(event, handler);
    },
    removeListener(event) {
      listeners.delete(event);
    },
    emit(event, input) {
      const handler = listeners.get(event);
      if (!handler) return null;
      let prevented = false;
      handler({ preventDefault: () => { prevented = true; } }, input);
      return prevented;
    },
    hasListener: (event) => listeners.has(event),
  };
  for (const action of ['copy', 'paste', 'cut', 'selectAll', 'undo', 'redo']) {
    contents[action] = () => calls.push(action);
  }
  return contents;
}

const keyDown = (key, extra = {}) => ({ type: 'keyDown', key, control: true, alt: false, meta: false, shift: false, ...extra });

test('仅 Windows 移除默认应用菜单', () => {
  assert.equal(shouldRemoveDefaultMenu('win32'), true);
  assert.equal(shouldRemoveDefaultMenu('darwin'), false);
  assert.equal(shouldRemoveDefaultMenu('linux'), false);
});

test('解析受支持的编辑快捷键', () => {
  assert.equal(resolveEditingAction(keyDown('c')), 'copy');
  assert.equal(resolveEditingAction(keyDown('V')), 'paste');
  assert.equal(resolveEditingAction(keyDown('x')), 'cut');
  assert.equal(resolveEditingAction(keyDown('a')), 'selectAll');
  assert.equal(resolveEditingAction(keyDown('z')), 'undo');
  assert.equal(resolveEditingAction(keyDown('z', { shift: true })), 'redo');
  assert.equal(resolveEditingAction(keyDown('y')), 'redo');
});

test('不接管非编辑或用错修饰键的按键', () => {
  assert.equal(resolveEditingAction(keyDown('c', { shift: true })), null);
  assert.equal(resolveEditingAction(keyDown('c', { alt: true })), null);
  assert.equal(resolveEditingAction(keyDown('c', { meta: true })), null);
  assert.equal(resolveEditingAction(keyDown('c', { control: false })), null);
  assert.equal(resolveEditingAction(keyDown('c', { type: 'keyUp' })), null);
  assert.equal(resolveEditingAction(keyDown('r')), null);
  assert.equal(resolveEditingAction(null), null);
});

test('非 Windows 不安装编辑快捷键监听', () => {
  const contents = fakeWebContents();
  const dispose = installEditingShortcuts(contents, 'darwin');
  assert.equal(contents.hasListener('before-input-event'), false);
  assert.doesNotThrow(dispose);
});

test('Windows 编辑快捷键生效且可解除', () => {
  const contents = fakeWebContents();
  const dispose = installEditingShortcuts(contents, 'win32');

  assert.equal(contents.emit('before-input-event', keyDown('c')), true);
  assert.deepEqual(contents.calls, ['copy']);

  assert.equal(contents.emit('before-input-event', keyDown('z', { shift: true })), true);
  assert.deepEqual(contents.calls, ['copy', 'redo']);

  assert.equal(contents.emit('before-input-event', keyDown('r')), false);

  dispose();
  assert.equal(contents.hasListener('before-input-event'), false);
  assert.equal(contents.emit('before-input-event', keyDown('v')), null);
});
