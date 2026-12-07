// Windows 下彻底移除默认应用菜单后，菜单提供的编辑快捷键加速器一并失效；
// 这里在窗口焦点内恢复常用编辑快捷键，避免复制粘贴等基础操作不可用。
export const DEFAULT_MENU_SUPPRESSED_PLATFORMS = Object.freeze(['win32']);

export function shouldRemoveDefaultMenu(platform = process.platform) {
  return DEFAULT_MENU_SUPPRESSED_PLATFORMS.includes(platform);
}

const EDITING_ACTIONS = Object.freeze({
  a: 'selectAll',
  c: 'copy',
  v: 'paste',
  x: 'cut',
  y: 'redo',
});

export function resolveEditingAction(input) {
  if (!input || input.type !== 'keyDown' || !input.control || input.alt || input.meta) return null;
  if (typeof input.key !== 'string') return null;
  const key = input.key.toLowerCase();
  if (key === 'z') return input.shift ? 'redo' : 'undo';
  if (input.shift) return null;
  return EDITING_ACTIONS[key] ?? null;
}

export function installEditingShortcuts(webContents, platform = process.platform) {
  if (!shouldRemoveDefaultMenu(platform)) return () => {};

  const handler = (event, input) => {
    const action = resolveEditingAction(input);
    if (action === null) return;
    event.preventDefault();
    webContents[action]();
  };

  webContents.on('before-input-event', handler);
  return () => webContents.removeListener('before-input-event', handler);
}
