<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { fetchStorageConfig, testStorageConfig, updateStorageConfig } from '@/services/files'
import type { StorageConfig, StorageConfigUpdatePayload } from '@/types'

const loading = ref(false)
const saving = ref(false)
const testing = ref(false)
const errorMsg = ref('')
const testResult = ref<{ ok: boolean; text: string } | null>(null)
const config = ref<StorageConfig | null>(null)

const form = reactive({
  endpoint: '',
  publicEndpoint: '',
  accessKey: '',
  secretKey: '',
  bucket: '',
  presignTtlSeconds: 900 as number | null,
})

const secretPlaceholder = computed(() =>
  config.value?.secretConfigured ? '已配置，留空则保持不变' : '请输入 Secret Key',
)

function errorMessage(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? error.message : fallback
}

function fillForm(next: StorageConfig): void {
  form.endpoint = next.endpoint
  form.publicEndpoint = next.publicEndpoint ?? ''
  form.accessKey = next.accessKey
  // 密文不回显：清空本地输入，仅保留 configured 标记用于占位
  form.secretKey = ''
  form.bucket = next.bucket
  form.presignTtlSeconds = next.presignTtlSeconds
}

async function load(): Promise<void> {
  loading.value = true
  errorMsg.value = ''
  try {
    const result = await fetchStorageConfig()
    config.value = result
    fillForm(result)
  } catch (error) {
    errorMsg.value = errorMessage(error, '加载存储配置失败')
    ElMessage.error(errorMsg.value)
  } finally {
    loading.value = false
  }
}

function validate(): string {
  if (!form.endpoint.trim()) return '服务端访问地址不能为空'
  if (!form.accessKey.trim()) return 'Access Key 不能为空'
  if (!form.bucket.trim()) return 'Bucket 不能为空'
  if (form.presignTtlSeconds == null) return '签名有效期不能为空'
  if (!config.value?.secretConfigured && !form.secretKey.trim()) return '首次配置须填写 Secret Key'
  return ''
}

async function handleSave(): Promise<void> {
  const message = validate()
  if (message) {
    errorMsg.value = message
    return
  }
  saving.value = true
  errorMsg.value = ''
  try {
    const payload: StorageConfigUpdatePayload = {
      endpoint: form.endpoint.trim(),
      // 空串表示清空签名地址（回退服务端访问地址）
      publicEndpoint: form.publicEndpoint.trim(),
      accessKey: form.accessKey.trim(),
      bucket: form.bucket.trim(),
      presignTtlSeconds: form.presignTtlSeconds ?? undefined,
    }
    if (form.secretKey.trim()) {
      payload.secretKey = form.secretKey.trim()
    }
    const result = await updateStorageConfig(payload)
    config.value = result
    fillForm(result)
    testResult.value = null
    ElMessage.success('存储配置已保存')
  } catch (error) {
    errorMsg.value = errorMessage(error, '保存失败')
  } finally {
    saving.value = false
  }
}

async function handleTest(): Promise<void> {
  testing.value = true
  testResult.value = null
  try {
    const result = await testStorageConfig()
    testResult.value = { ok: true, text: `连接正常 · ${result.latencyMs}ms` }
    ElMessage.success('连接测试通过')
    await load()
  } catch (error) {
    testResult.value = { ok: false, text: errorMessage(error, '连接测试失败') }
  } finally {
    testing.value = false
  }
}

onMounted(load)
</script>

<template>
  <div v-loading="loading" class="storage-page">
    <div class="page-head">
      <div>
        <h1 class="page-head__title">存储配置</h1>
        <p class="page-head__desc">对象存储（SeaweedFS / S3 兼容）连接参数；影响预览、下载与直传签名地址</p>
      </div>
    </div>

    <el-alert
      v-if="errorMsg"
      class="storage-page__alert"
      type="error"
      :closable="false"
      show-icon
      :title="errorMsg"
    />

    <el-card shadow="never" class="storage-page__status">
      <div class="storage-status">
        <span class="storage-status__label">配置状态</span>
        <el-tag :type="config?.configured ? 'success' : 'info'" size="small">
          {{ config?.configured ? '已配置' : '未配置' }}
        </el-tag>
        <span class="storage-status__label">连接</span>
        <el-tag :type="config?.available ? 'success' : 'warning'" size="small">
          {{ config?.available ? '正常' : '未验证' }}
        </el-tag>
        <span class="storage-status__hint">bucket 就绪与连接可用性以「测试连接」结果为准</span>
      </div>
    </el-card>

    <el-card shadow="never">
      <template #header>
        <div class="storage-card__head">
          <span class="storage-card__title">连接参数</span>
          <span class="storage-card__desc">保存后立即生效，并用于签发新的预览 / 下载 / 直传地址</span>
        </div>
      </template>

      <el-form label-position="top" class="storage-form">
        <el-form-item label="服务端访问地址" required>
          <el-input v-model="form.endpoint" placeholder="http://localhost:9000" maxlength="500" />
          <p class="storage-field__hint">后端进程访问对象存储的地址（读取 / 删除 / 分片合并 / 签名）</p>
        </el-form-item>

        <el-form-item label="签名地址（前端 / 执行端可达）">
          <el-input
            v-model="form.publicEndpoint"
            placeholder="留空则同服务端访问地址"
            maxlength="500"
          />
          <p class="storage-field__hint">浏览器与执行端 Runner 必须能访问该地址；留空时回退服务端访问地址</p>
        </el-form-item>

        <div class="storage-form__row">
          <el-form-item label="访问密钥（Access Key）" required>
            <el-input v-model="form.accessKey" placeholder="访问密钥" maxlength="255" />
          </el-form-item>
          <el-form-item label="密钥（Secret Key）">
            <el-input
              v-model="form.secretKey"
              type="password"
              show-password
              :placeholder="secretPlaceholder"
            />
            <p class="storage-field__hint">敏感值加密存储、不回显；留空表示沿用已保存值</p>
          </el-form-item>
        </div>

        <div class="storage-form__row">
          <el-form-item label="存储桶（Bucket）" required>
            <el-input v-model="form.bucket" placeholder="存储桶" maxlength="255" />
          </el-form-item>
          <el-form-item label="签名有效期（秒）" required>
            <el-input-number v-model="form.presignTtlSeconds" :min="1" :max="86400" :step="60" />
          </el-form-item>
        </div>
      </el-form>

      <div class="storage-actions">
        <div class="storage-actions__test">
          <el-button :loading="testing" @click="handleTest">测试连接</el-button>
          <span
            v-if="testResult"
            class="storage-test-result"
            :class="testResult.ok ? 'storage-test-result--ok' : 'storage-test-result--fail'"
          >
            {{ testResult.ok ? '✔ ' : '✘ ' }}{{ testResult.text }}
          </span>
        </div>
        <div class="storage-actions__buttons">
          <span class="storage-saved-hint">修改连接参数后需保存再生效</span>
          <el-button :disabled="saving" @click="load">重置</el-button>
          <el-button type="primary" :loading="saving" @click="handleSave">保存</el-button>
        </div>
      </div>
    </el-card>
  </div>
</template>

<style scoped>
.storage-page {
  display: flex;
  flex-direction: column;
  gap: 16px;
  max-width: 960px;
}

.storage-page__alert {
  max-width: 960px;
}

.storage-status {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.storage-status__label {
  font-size: 13px;
  color: var(--el-text-color-secondary);
}

.storage-status__hint {
  font-size: 12px;
  color: var(--el-text-color-placeholder);
}

.storage-card__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.storage-card__title {
  font-size: 15px;
  font-weight: 600;
}

.storage-card__desc {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}

.storage-form__row {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 24px;
}

.storage-field__hint {
  margin: 4px 0 0;
  font-size: 12px;
  line-height: 1.5;
  color: var(--el-text-color-secondary);
}

.storage-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-top: 8px;
  padding-top: 12px;
  border-top: 1px solid var(--el-border-color-lighter);
}

.storage-actions__test,
.storage-actions__buttons {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
}

.storage-saved-hint {
  font-size: 12px;
  color: var(--el-text-color-placeholder);
}

.storage-test-result {
  font-size: 12px;
}

.storage-test-result--ok {
  color: var(--el-color-success);
}

.storage-test-result--fail {
  color: var(--el-color-danger);
}
</style>
