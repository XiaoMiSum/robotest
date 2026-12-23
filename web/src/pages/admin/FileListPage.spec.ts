import { describe, expect, it } from 'vitest'
import pageSource from './FileListPage.vue?raw'
import routerSource from '../../router/index.ts?raw'

describe('FileListPage 交互边界（详设 9）', () => {
  it('列表具备搜索、下载、复制临时链接与权限受控删除', () => {
    expect(pageSource).toContain("hasPermission('file:delete')")
    expect(pageSource).toContain('handleSearch')
    expect(pageSource).toContain('handleDownload')
    expect(pageSource).toContain('handleCopyLink')
    expect(pageSource).toContain('fetchFileAccessUrl')
    expect(pageSource).toContain('handleDelete')
    expect(pageSource).toContain('ElMessageBox.confirm')
    expect(pageSource).toContain('formatFileSize')
    expect(pageSource).toContain('formatDateTime')
    // 加载与刷新失败必须经统一消息提示（UI-PAGE-11）
    expect(pageSource).toContain('ElMessage.error')
  })

  it('文件名可键盘聚焦查看全文并保留加载/刷新失败恢复', () => {
    expect(pageSource).toContain('ListTitleLink')
    expect(pageSource).toContain('ListLoadFeedback')
    expect(pageSource).toContain('hasLoaded')
    expect(pageSource).toContain('loadError')
    expect(pageSource).toContain('requestId')
    expect(pageSource).toContain('onBeforeUnmount')
    expect(pageSource).toContain('refresh-error')
  })

  it('路由以 file:view 注册系统维护菜单（详设 9）', () => {
    expect(routerSource).toContain("path: 'files'")
    expect(routerSource).toContain("name: 'AdminFiles'")
    expect(routerSource).toContain("permission: 'file:view'")
    expect(routerSource).toContain("icon: 'FolderOpened'")
  })

  it('列设置入口位于操作列表头且仅显示图标', () => {
    const settingIndex = pageSource.indexOf('<TableColumnSetting')
    const actionsIndex = pageSource.indexOf('label="操作"')
    expect(settingIndex).toBeGreaterThan(actionsIndex)
    expect(pageSource).toContain('icon-only')
    expect(pageSource).toContain('file-list__action-header')
  })

  it('按状态收敛行操作：仅 ready 提供预览/下载/复制链接，非 ready 仅删除', () => {
    // 非 ready 行此前仍渲染下载/复制链接，点击后端 FILE_NOT_READY（详设 4.6 / 交互 4.3）
    expect(pageSource).toContain('statusTagType')
    expect(pageSource).toContain("(row as FileItem).status === 'ready'")
    expect(pageSource).toContain('handlePreview')
    expect(pageSource).toContain("visibleKeys.includes('status')")
    expect(pageSource).toContain('STATUS_OPTIONS')
  })

  it('文件名点击与预览按钮均在当前页弹窗预览，不再新开窗口', () => {
    expect(pageSource).toContain('FilePreviewDialog')
    expect(pageSource).toContain('previewVisible')
    expect(pageSource).toContain('previewFile')
    expect(pageSource).toContain('@open="handlePreview')
    expect(pageSource).not.toContain('window.open')
  })
})
