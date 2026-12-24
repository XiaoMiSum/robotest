<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { deleteFile, downloadFile, fetchFileAccessUrl, fetchFiles } from '@/services/files'
import { useAuthStore } from '@/stores/auth'
import type { FileItem } from '@/types'
import { formatDateTime, formatFileSize } from '@/utils/format'
import ListPagination from '@/components/common/ListPagination.vue'
import ListWorkspace from '@/components/common/ListWorkspace.vue'
import ListTitleLink from '@/components/common/ListTitleLink.vue'
import ListLoadFeedback from '@/components/common/ListLoadFeedback.vue'
import TableColumnSetting from '@/components/common/TableColumnSetting.vue'
import FilePreviewDialog from '@/components/admin/FilePreviewDialog.vue'
import { useTableColumns, type TableColumnMeta } from '@/composables/common/useTableColumns'

const FILE_COLUMNS: TableColumnMeta[] = [
  { key: 'name', label: '文件名' },
  { key: 'status', label: '状态' },
  { key: 'size', label: '大小' },
  { key: 'type', label: '类型' },
  { key: 'uploader', label: '上传者' },
  { key: 'uploadedAt', label: '上传时间' },
  { key: 'actions', label: '操作', pinned: true },
]
const { visibleKeys, setVisible, selectAll, reset } = useTableColumns({
  pageKey: 'file-list',
  columns: FILE_COLUMNS,
})

type StatusTagType = 'warning' | 'info' | 'success' | 'danger'
const STATUS_META: Record<string, { label: string; type: StatusTagType }> = {
  pending: { label: '待上传', type: 'warning' },
  uploading: { label: '上传中', type: 'info' },
  ready: { label: '可用', type: 'success' },
  failed: { label: '失败', type: 'danger' },
}
const STATUS_OPTIONS: { value: string; label: string }[] = [
  { value: '', label: '全部状态' },
  { value: 'pending', label: '待上传' },
  { value: 'uploading', label: '上传中' },
  { value: 'ready', label: '可用' },
  { value: 'failed', label: '失败' },
]

function statusLabel(status?: string): string {
  return (status && STATUS_META[status]?.label) || status || '未知'
}
function statusTagType(status?: string): StatusTagType {
  return (status && STATUS_META[status]?.type) || 'info'
}
// ready 取实际大小，其余取声明大小；失败行实际对象已回收，不再展示数值（详设 4.2）
function sizeText(row: FileItem): string {
  if (row.status === 'ready') return formatFileSize(row.fileSize)
  if (row.status === 'failed') return '—'
  return formatFileSize(row.declaredSize)
}
function sizeHint(row: FileItem): string {
  if (row.status === 'ready') return ''
  if (row.status === 'failed')
    return row.declaredSize ? `声明 ${formatFileSize(row.declaredSize)}` : ''
  return '声明大小'
}

const authStore = useAuthStore()
// 删除即回收空间且不可恢复（详设 5.3），仅 file:delete 可见
const canDelete = computed(() => authStore.hasPermission('file:delete'))

const loading = ref(false)
const hasLoaded = ref(false)
const loadError = ref('')
const files = ref<FileItem[]>([])
const total = ref(0)
let requestId = 0

const query = reactive({
  fileName: '',
  status: '',
  pageNo: 1,
  pageSize: 20,
})

const hasFilters = computed(() => Boolean(query.fileName || query.status))
const emptyMode = computed(() =>
  loading.value ? 'loading' : loadError.value ? 'error' : hasFilters.value ? 'filtered' : 'empty',
)
const emptyTitle = computed(() => {
  if (loading.value) return '正在加载文件…'
  if (loadError.value) return '加载文件列表失败'
  if (hasFilters.value) return '无匹配结果'
  return '暂无文件'
})

async function loadFiles() {
  const current = ++requestId
  loading.value = true
  loadError.value = ''
  try {
    const page = await fetchFiles({
      fileName: query.fileName || undefined,
      status: query.status || undefined,
      pageNo: query.pageNo,
      pageSize: query.pageSize,
    })
    if (current !== requestId) return
    files.value = page.list
    total.value = page.total
    hasLoaded.value = true
  } catch (err) {
    if (current !== requestId) return
    loadError.value = err instanceof Error ? err.message : '加载文件列表失败'
    ElMessage.error(loadError.value)
  } finally {
    if (current === requestId) loading.value = false
  }
}

function handleSearch() {
  query.pageNo = 1
  void loadFiles()
}

function handleReset() {
  query.fileName = ''
  query.status = ''
  handleSearch()
}

const previewVisible = ref(false)
const previewFile = ref<FileItem | null>(null)

// 预览改为当前页弹窗内联渲染（图片/文本/PDF/音视频），不再新开浏览器窗口
function handlePreview(row: FileItem) {
  previewFile.value = row
  previewVisible.value = true
}

async function handleDownload(row: FileItem) {
  try {
    await downloadFile(row.id, row.fileName)
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '下载失败')
  }
}

async function handleCopyLink(row: FileItem) {
  try {
    const { url, expiresIn } = await fetchFileAccessUrl(row.id)
    const minutes = Math.max(1, Math.round(expiresIn / 60))
    try {
      await navigator.clipboard.writeText(url)
      ElMessage.success(`临时链接已复制（${minutes} 分钟内有效）`)
    } catch {
      // 剪贴板不可用（非安全上下文等）：回退展示链接，验收入口仍可用
      ElMessage.warning(`临时链接（${minutes} 分钟内有效）：${url}`)
    }
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '获取临时链接失败')
  }
}

async function handleDelete(row: FileItem) {
  try {
    await ElMessageBox.confirm(`确定删除文件「${row.fileName}」？删除后不可恢复。`, '删除文件', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消',
    })
  } catch {
    // 用户取消确认
    return
  }
  try {
    await deleteFile(row.id)
    ElMessage.success('已删除')
    await loadFiles()
  } catch (err) {
    ElMessage.error(err instanceof Error ? err.message : '删除失败')
  }
}

onBeforeUnmount(() => {
  requestId += 1
})

onMounted(() => {
  void loadFiles()
})
</script>

<template>
  <div class="file-list">
    <div class="file-list__head">
      <div>
        <h1 class="file-list__title">文件管理</h1>
        <p class="file-list__desc">对象存储资源、上传状态与生命周期治理</p>
      </div>
    </div>

    <ListWorkspace label="文件列表" :loading="loading">
      <template #toolbar>
        <div class="file-list__filters">
          <el-input
            v-model="query.fileName"
            placeholder="搜索文件名"
            clearable
            :prefix-icon="'Search'"
            style="width: 220px"
            @keyup.enter="handleSearch"
          />
          <el-select
            v-model="query.status"
            placeholder="全部状态"
            style="width: 130px"
            @change="handleSearch"
          >
            <el-option
              v-for="opt in STATUS_OPTIONS"
              :key="opt.value"
              :label="opt.label"
              :value="opt.value"
            />
          </el-select>
          <el-button @click="handleSearch">
            <el-icon><Search /></el-icon>查询
          </el-button>
          <el-button @click="handleReset">重置</el-button>
        </div>
        <span class="file-list__count">共 {{ total }} 个文件</span>
      </template>

      <template v-if="hasLoaded && loadError" #feedback>
        <ListLoadFeedback
          mode="refresh-error"
          title="刷新失败，当前显示上次加载的数据"
          :description="loadError"
          :retrying="loading"
          @retry="loadFiles"
        />
      </template>

      <template v-if="hasLoaded || !loadError">
        <el-table :data="files" row-key="id" height="100%">
          <el-table-column v-if="visibleKeys.includes('name')" label="文件名" min-width="240">
            <template #default="{ row }">
              <ListTitleLink
                v-if="(row as FileItem).status === 'ready'"
                :title="(row as FileItem).fileName"
                @open="handlePreview(row as FileItem)"
              />
              <span v-else class="file-list__name-plain">{{ (row as FileItem).fileName }}</span>
            </template>
          </el-table-column>
          <el-table-column v-if="visibleKeys.includes('status')" label="状态" width="110">
            <template #default="{ row }">
              <el-tag
                :type="statusTagType((row as FileItem).status)"
                size="small"
                effect="light"
                round
              >
                {{ statusLabel((row as FileItem).status) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column v-if="visibleKeys.includes('size')" label="大小" width="120">
            <template #default="{ row }">
              <span class="file-list__num">{{ sizeText(row as FileItem) }}</span>
              <span v-if="sizeHint(row as FileItem)" class="file-list__muted file-list__size-hint">
                {{ sizeHint(row as FileItem) }}
              </span>
            </template>
          </el-table-column>
          <el-table-column v-if="visibleKeys.includes('type')" label="类型" min-width="160">
            <template #default="{ row }">
              <span class="file-list__muted">{{
                (row as FileItem).contentType || 'application/octet-stream'
              }}</span>
            </template>
          </el-table-column>
          <el-table-column v-if="visibleKeys.includes('uploader')" label="上传者" width="140">
            <template #default="{ row }">
              <span>{{ (row as FileItem).uploaderName || '-' }}</span>
            </template>
          </el-table-column>
          <el-table-column v-if="visibleKeys.includes('uploadedAt')" label="上传时间" width="170">
            <template #default="{ row }">
              <span class="file-list__num">{{ formatDateTime((row as FileItem).createdAt) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="260" fixed="right">
            <template #header>
              <div class="file-list__action-header">
                <span>操作</span>
                <TableColumnSetting
                  icon-only
                  :columns="FILE_COLUMNS"
                  :visible-keys="visibleKeys"
                  @change="(key, visible) => setVisible(key, visible)"
                  @select-all="selectAll"
                  @reset="reset"
                />
              </div>
            </template>
            <template #default="{ row }">
              <template v-if="(row as FileItem).status === 'ready'">
                <el-button link type="primary" @click="handlePreview(row as FileItem)"
                  >预览</el-button
                >
                <el-button link type="primary" @click="handleDownload(row as FileItem)"
                  >下载</el-button
                >
                <el-button link type="primary" @click="handleCopyLink(row as FileItem)"
                  >复制链接</el-button
                >
              </template>
              <el-button v-if="canDelete" link type="danger" @click="handleDelete(row as FileItem)"
                >删除</el-button
              >
            </template>
          </el-table-column>
          <template #empty>
            <ListLoadFeedback
              v-if="loading || !hasLoaded || !loadError"
              :mode="emptyMode"
              :title="emptyTitle"
              :description="loadError"
              @retry="loadFiles"
              @reset="handleReset"
            />
          </template>
        </el-table>
      </template>

      <div v-else class="file-list__first-error">
        <ListLoadFeedback
          mode="error"
          :title="emptyTitle"
          :description="loadError"
          :retrying="loading"
          @retry="loadFiles"
        />
      </div>

      <template v-if="hasLoaded || !loadError" #pagination>
        <ListPagination
          v-model:page-no="query.pageNo"
          v-model:page-size="query.pageSize"
          :total="total"
          @change="loadFiles"
        />
      </template>
    </ListWorkspace>

    <FilePreviewDialog v-model="previewVisible" :file="previewFile" />
  </div>
</template>

<style scoped lang="scss">
.file-list {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  gap: 16px;
}

.file-list__head {
  display: flex;
  flex-shrink: 0;
  align-items: center;
  justify-content: space-between;
}

.file-list__title {
  margin: 0;
  font-size: 18px;
  font-weight: 600;
}

.file-list__desc {
  margin: 4px 0 0;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

.file-list__filters {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.file-list__action-header {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 4px;
  width: 100%;
}

.file-list__first-error {
  padding: 8px 0;
}

.file-list__count {
  margin-left: auto;
  white-space: nowrap;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

.file-list__muted {
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

.file-list__name-plain {
  display: block;
  color: var(--el-text-color-regular);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.file-list__size-hint {
  display: block;
  font-size: 12px;
}

.file-list__num {
  font-variant-numeric: tabular-nums;
}
</style>
