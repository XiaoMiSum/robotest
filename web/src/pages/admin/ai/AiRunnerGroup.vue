<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useAiAdminStore } from '@/stores/aiAdmin'
import type {
  AiRunnerClearSecret,
  AiRunnerConfig,
  AiRunnerConfigTestTarget,
  AiRunnerConfigUpdatePayload,
  AiRunnerDockerUpdate,
  AiRunnerKubernetesUpdate,
  AiRunnerOrchestrator,
} from '@/types'

const store = useAiAdminStore()

/** 保存 / 连接测试错误内联展示（失败保留输入，不阻塞继续修改） */
const saveError = ref('')
const saving = ref(false)
const testingDocker = ref(false)
const testingK8s = ref(false)
const dockerTestResult = ref<{ ok: boolean; text: string } | null>(null)
const k8sTestResult = ref<{ ok: boolean; text: string } | null>(null)

/** 允许的 Origin 新增输入（精确 origin 标签，可增删） */
const originInput = ref('')

interface SecretField {
  configured: boolean
  value: string
  pendingClear: boolean
}

type SecretKey = 'dockerTlsCa' | 'dockerTlsCert' | 'dockerTlsKey' | 'dockerRegistryPassword' | 'kubeconfig'

const SECRET_LABELS: Record<SecretKey, string> = {
  dockerTlsCa: 'CA 证书',
  dockerTlsCert: '客户端证书',
  dockerTlsKey: '客户端私钥',
  dockerRegistryPassword: '仓库密码',
  kubeconfig: 'kubeconfig',
}

const SECRET_KEYS: SecretKey[] = [
  'dockerTlsCa',
  'dockerTlsCert',
  'dockerTlsKey',
  'dockerRegistryPassword',
  'kubeconfig',
]

const form = reactive({
  orchestrator: 'docker' as AiRunnerOrchestrator,
  maxConcurrent: 4 as number | null,
  tokenIssuer: '',
  runnerWsUrl: '',
  runnerApiBaseUrl: '',
  runnerImage: '',
  allowedOrigins: [] as string[],
  // 资源限制
  cpuLimit: 1 as number | null,
  memoryLimitMb: 1024 as number | null,
  pidsLimit: 256 as number | null,
  // 时序与清理
  readyTimeoutSeconds: 60 as number | null,
  sessionStartTimeoutSeconds: 10 as number | null,
  heartbeatIntervalSeconds: 15 as number | null,
  heartbeatTimeoutSeconds: 60 as number | null,
  leaseSeconds: 120 as number | null,
  sweepIntervalSeconds: 15 as number | null,
  orphanGraceSeconds: 600 as number | null,
  maxFrameKb: 512 as number | null,
  taskTokenTtlSeconds: 300 as number | null,
  uploadCredentialTtlSeconds: 600 as number | null,
  // Docker
  dockerHost: '',
  dockerTlsEnabled: false,
  dockerRegistryUrl: '',
  dockerRegistryUsername: '',
  // Kubernetes
  k8sNamespace: '',
  k8sUseInClusterSa: true,
  k8sJobTtlSeconds: 3600 as number | null,
})

const secrets = reactive<Record<SecretKey, SecretField>>({
  dockerTlsCa: { configured: false, value: '', pendingClear: false },
  dockerTlsCert: { configured: false, value: '', pendingClear: false },
  dockerTlsKey: { configured: false, value: '', pendingClear: false },
  dockerRegistryPassword: { configured: false, value: '', pendingClear: false },
  kubeconfig: { configured: false, value: '', pendingClear: false },
})

/** 已保存配置的快照，用于离开拦截与连接测试禁用判断 */
const originalSnapshot = ref('')

function errorMessage(error: unknown, fallback: string): string {
  return error instanceof Error && error.message ? error.message : fallback
}

function snapshot(): string {
  return JSON.stringify({
    form,
    secrets: SECRET_KEYS.map((key) => ({
      configured: secrets[key].configured,
      value: secrets[key].value,
      pendingClear: secrets[key].pendingClear,
    })),
  })
}

/** 从服务端视图回填表单：密文不回显，仅记录 *Configured 并清空本地新输入 */
function fillForm(config: AiRunnerConfig): void {
  form.orchestrator = config.orchestrator === 'kubernetes' ? 'kubernetes' : 'docker'
  form.maxConcurrent = config.maxConcurrent
  form.tokenIssuer = config.tokenIssuer
  form.runnerWsUrl = config.runnerWsUrl
  form.runnerApiBaseUrl = config.runnerApiBaseUrl
  form.runnerImage = config.runnerImage
  form.allowedOrigins = [...(config.allowedOrigins ?? [])]
  form.cpuLimit = config.cpuLimit
  form.memoryLimitMb = config.memoryLimitMb
  form.pidsLimit = config.pidsLimit
  form.readyTimeoutSeconds = config.readyTimeoutSeconds
  form.sessionStartTimeoutSeconds = config.sessionStartTimeoutSeconds
  form.heartbeatIntervalSeconds = config.heartbeatIntervalSeconds
  form.heartbeatTimeoutSeconds = config.heartbeatTimeoutSeconds
  form.leaseSeconds = config.leaseSeconds
  form.sweepIntervalSeconds = config.sweepIntervalSeconds
  form.orphanGraceSeconds = config.orphanGraceSeconds
  form.maxFrameKb = Math.round((config.maxFrameBytes ?? 524288) / 1024)
  form.taskTokenTtlSeconds = config.taskTokenTtlSeconds
  form.uploadCredentialTtlSeconds = config.uploadCredentialTtlSeconds
  form.dockerHost = config.docker?.host ?? ''
  form.dockerTlsEnabled = config.docker?.tlsEnabled === true
  form.dockerRegistryUrl = config.docker?.registryUrl ?? ''
  form.dockerRegistryUsername = config.docker?.registryUsername ?? ''
  form.k8sNamespace = config.kubernetes?.namespace ?? ''
  form.k8sUseInClusterSa = config.kubernetes?.useInClusterSa !== false
  form.k8sJobTtlSeconds = config.kubernetes?.jobTtlSeconds ?? 3600

  secrets.dockerTlsCa.configured = config.docker?.tlsCaConfigured === true
  secrets.dockerTlsCert.configured = config.docker?.tlsCertConfigured === true
  secrets.dockerTlsKey.configured = config.docker?.tlsKeyConfigured === true
  secrets.dockerRegistryPassword.configured = config.docker?.registryPasswordConfigured === true
  secrets.kubeconfig.configured = config.kubernetes?.kubeconfigConfigured === true
  for (const key of SECRET_KEYS) {
    secrets[key].value = ''
    secrets[key].pendingClear = false
  }

  // 密文回填后以当前表单为新基准，避免误判未保存
  originalSnapshot.value = snapshot()
}

/** 读取的当前值做一次安全兜底：控件清空时回落 0，交给 validate 拦截 */
function num(value: number | null): number {
  return value ?? 0
}

function originValid(origin: string): boolean {
  try {
    const parsed = new URL(origin)
    return (parsed.protocol === 'http:' || parsed.protocol === 'https:') && parsed.origin === origin
  } catch {
    return false
  }
}

function addOrigin(): void {
  const value = originInput.value.trim()
  if (!value) return
  if (!originValid(value)) {
    ElMessage.warning('Origin 须为精确的 http(s) 地址，不支持通配符或路径')
    return
  }
  if (form.allowedOrigins.includes(value)) {
    ElMessage.info('该 Origin 已在白名单中')
    return
  }
  form.allowedOrigins.push(value)
  originInput.value = ''
}

function removeOrigin(index: number): void {
  form.allowedOrigins.splice(index, 1)
}

/** 敏感字段是否「存在有效值」：已保存且未标记清除，或本次输入了新值 */
function secretPresent(key: SecretKey): boolean {
  return (secrets[key].configured && !secrets[key].pendingClear) ||
    (secrets[key].value.trim().length > 0 && !secrets[key].pendingClear)
}

function toggleClear(key: SecretKey): void {
  if (secrets[key].pendingClear) {
    secrets[key].pendingClear = false
    return
  }
  secrets[key].pendingClear = true
  secrets[key].value = ''
}

function secretPlaceholder(key: SecretKey): string {
  if (secrets[key].pendingClear) return '保存后清除'
  return secrets[key].configured ? '已配置（输入新值以替换）' : '未配置（输入后加密保存）'
}

/** 前端校验：必填、数值范围与跨字段时序约束（交互 07 §2.6），返回首个错误 */
function validate(): string | null {
  if (!form.tokenIssuer.trim()) return '请填写令牌签发方'
  if (!/^wss?:\/\/[^\s]+$/i.test(form.runnerWsUrl.trim())) {
    return 'Runner 通道地址须为 ws:// 或 wss:// 合法地址'
  }
  if (!/^https?:\/\/[^\s]+$/i.test(form.runnerApiBaseUrl.trim())) {
    return 'Runner API 基础地址须为 http:// 或 https:// 合法地址'
  }
  if (!form.runnerImage.trim()) return '请填写 Runner 镜像'

  const maxConcurrent = num(form.maxConcurrent)
  if (!Number.isInteger(maxConcurrent) || maxConcurrent < 1 || maxConcurrent > 50) {
    return '最大并发编排批次数须为 1–50 的整数'
  }
  const cpu = num(form.cpuLimit)
  if (!(cpu >= 0.1 && cpu <= 64)) return 'CPU 上限须在 0.1–64 之间'
  const memory = num(form.memoryLimitMb)
  if (!Number.isInteger(memory) || memory < 128 || memory > 65536) {
    return '内存上限须为 128–65536 MB 的整数'
  }
  const pids = num(form.pidsLimit)
  if (!Number.isInteger(pids) || pids < 64 || pids > 4096) return 'PID 上限须为 64–4096 的整数'

  const ready = num(form.readyTimeoutSeconds)
  if (!Number.isInteger(ready) || ready < 10 || ready > 300) return '资源就绪超时须为 10–300 秒的整数'
  const sessionStart = num(form.sessionStartTimeoutSeconds)
  if (!Number.isInteger(sessionStart) || sessionStart < 5 || sessionStart > 60) {
    return '会话启动超时须为 5–60 秒的整数'
  }
  const hbInterval = num(form.heartbeatIntervalSeconds)
  if (!Number.isInteger(hbInterval) || hbInterval < 5 || hbInterval > 60) {
    return '心跳间隔须为 5–60 秒的整数'
  }
  const hbTimeout = num(form.heartbeatTimeoutSeconds)
  if (!Number.isInteger(hbTimeout) || hbTimeout < 10 || hbTimeout > 600) {
    return '心跳失活阈值须为 10–600 秒的整数'
  }
  if (hbTimeout < hbInterval * 2) return '心跳失活阈值须 ≥ 2×心跳间隔'
  const lease = num(form.leaseSeconds)
  if (!Number.isInteger(lease) || lease < 10 || lease > 1800) return '会话租约须为 10–1800 秒的整数'
  if (lease < hbTimeout) return '会话租约须 ≥ 心跳失活阈值'
  const sweep = num(form.sweepIntervalSeconds)
  if (!Number.isInteger(sweep) || sweep < 5 || sweep > 300) return '清扫周期须为 5–300 秒的整数'
  const orphan = num(form.orphanGraceSeconds)
  if (!Number.isInteger(orphan) || orphan < 60 || orphan > 86400) {
    return '孤儿资源宽限须为 60–86400 秒的整数'
  }
  const frameKb = num(form.maxFrameKb)
  if (!Number.isInteger(frameKb) || frameKb < 256 || frameKb > 8192) {
    return '单帧上限须在 256KB–8MB 之间'
  }
  const taskTtl = num(form.taskTokenTtlSeconds)
  if (!Number.isInteger(taskTtl) || taskTtl < 30 || taskTtl > 300) {
    return '任务令牌有效期须为 30–300 秒的整数'
  }
  const uploadTtl = num(form.uploadCredentialTtlSeconds)
  if (!Number.isInteger(uploadTtl) || uploadTtl < 60 || uploadTtl > 600) {
    return '上传凭据有效期须为 60–600 秒的整数'
  }

  if (form.orchestrator === 'docker') {
    if (!form.dockerHost.trim()) return 'Docker 模式须填写引擎地址'
    if (form.dockerTlsEnabled) {
      if (!secretPresent('dockerTlsCa') || !secretPresent('dockerTlsCert') || !secretPresent('dockerTlsKey')) {
        return '启用 Docker TLS 后须配置 CA 证书、客户端证书与客户端私钥'
      }
    }
  } else {
    if (!form.k8sNamespace.trim()) return 'Kubernetes 模式须填写命名空间'
    const jobTtl = num(form.k8sJobTtlSeconds)
    if (!Number.isInteger(jobTtl) || jobTtl < 60 || jobTtl > 86400) {
      return 'Job 完成清理保留时间须为 60–86400 秒的整数'
    }
    if (!form.k8sUseInClusterSa && !secretPresent('kubeconfig')) {
      return '关闭集群内 ServiceAccount 优先后须配置 kubeconfig'
    }
  }
  return null
}

/** 组装保存载荷：公共字段 + 当前两份连接配置；密文只提交新值，待清除字段入 clearSecrets */
function buildPayload(): AiRunnerConfigUpdatePayload {
  const clearSecrets: AiRunnerClearSecret[] = []
  const docker: AiRunnerDockerUpdate = {
    host: form.dockerHost.trim(),
    tlsEnabled: form.dockerTlsEnabled,
    registryUrl: form.dockerRegistryUrl.trim(),
    registryUsername: form.dockerRegistryUsername.trim(),
  }
  const dockerSecretMap: Array<[SecretKey, (value: string) => void]> = [
    ['dockerTlsCa', (value) => (docker.tlsCa = value)],
    ['dockerTlsCert', (value) => (docker.tlsCert = value)],
    ['dockerTlsKey', (value) => (docker.tlsKey = value)],
    ['dockerRegistryPassword', (value) => (docker.registryPassword = value)],
  ]
  for (const [key, assign] of dockerSecretMap) {
    if (secrets[key].pendingClear) clearSecrets.push(key)
    else if (secrets[key].value.trim()) assign(secrets[key].value.trim())
  }

  const kubernetes: AiRunnerKubernetesUpdate = {
    namespace: form.k8sNamespace.trim(),
    useInClusterSa: form.k8sUseInClusterSa,
    jobTtlSeconds: num(form.k8sJobTtlSeconds),
  }
  if (secrets.kubeconfig.pendingClear) clearSecrets.push('kubeconfig')
  else if (secrets.kubeconfig.value.trim()) kubernetes.kubeconfig = secrets.kubeconfig.value.trim()

  const payload: AiRunnerConfigUpdatePayload = {
    orchestrator: form.orchestrator,
    maxConcurrent: num(form.maxConcurrent),
    tokenIssuer: form.tokenIssuer.trim(),
    runnerWsUrl: form.runnerWsUrl.trim(),
    runnerApiBaseUrl: form.runnerApiBaseUrl.trim(),
    runnerImage: form.runnerImage.trim(),
    allowedOrigins: [...form.allowedOrigins],
    cpuLimit: num(form.cpuLimit),
    memoryLimitMb: num(form.memoryLimitMb),
    pidsLimit: num(form.pidsLimit),
    readyTimeoutSeconds: num(form.readyTimeoutSeconds),
    sessionStartTimeoutSeconds: num(form.sessionStartTimeoutSeconds),
    heartbeatIntervalSeconds: num(form.heartbeatIntervalSeconds),
    heartbeatTimeoutSeconds: num(form.heartbeatTimeoutSeconds),
    leaseSeconds: num(form.leaseSeconds),
    sweepIntervalSeconds: num(form.sweepIntervalSeconds),
    orphanGraceSeconds: num(form.orphanGraceSeconds),
    maxFrameBytes: num(form.maxFrameKb) * 1024,
    taskTokenTtlSeconds: num(form.taskTokenTtlSeconds),
    uploadCredentialTtlSeconds: num(form.uploadCredentialTtlSeconds),
    docker,
    kubernetes,
  }
  if (clearSecrets.length > 0) payload.clearSecrets = clearSecrets
  return payload
}

async function submit(): Promise<boolean> {
  const error = validate()
  if (error) {
    saveError.value = error
    return false
  }
  saving.value = true
  saveError.value = ''
  try {
    const config = await store.saveRunnerConfig(buildPayload())
    fillForm(config)
    dockerTestResult.value = null
    k8sTestResult.value = null
    ElMessage.success('保存成功')
    return true
  } catch (submitError) {
    saveError.value = errorMessage(submitError, '保存失败')
    return false
  } finally {
    saving.value = false
  }
}

const dirty = computed(() => snapshot() !== originalSnapshot.value)

/** 连接测试仅用已保存配置：存在未保存修改或当前编排器未配置时禁用 */
const dockerTestable = computed(
  () => !dirty.value && store.runnerConfig?.configured === true && form.dockerHost.trim().length > 0,
)

const k8sTestable = computed(() => {
  if (dirty.value || store.runnerConfig?.configured !== true) return false
  if (!form.k8sNamespace.trim()) return false
  return form.k8sUseInClusterSa || secretPresent('kubeconfig')
})

const dockerTestHint = computed(() => {
  if (dirty.value) return '存在未保存修改，保存后可测试'
  if (store.runnerConfig?.configured !== true) return '请先保存执行端编排配置'
  if (!form.dockerHost.trim()) return '请先填写并保存 Docker 引擎地址'
  return '使用已保存配置做只读探测，不修改配置'
})

const k8sTestHint = computed(() => {
  if (dirty.value) return '存在未保存修改，保存后可测试'
  if (store.runnerConfig?.configured !== true) return '请先保存执行端编排配置'
  if (!form.k8sNamespace.trim()) return '请先填写并保存命名空间'
  if (!form.k8sUseInClusterSa && !secretPresent('kubeconfig')) return '请先配置并保存 kubeconfig'
  return '使用已保存配置做只读探测，不修改配置'
})

async function runTest(target: AiRunnerConfigTestTarget): Promise<void> {
  const testing = target === 'docker' ? testingDocker : testingK8s
  const result = target === 'docker' ? dockerTestResult : k8sTestResult
  const testable = target === 'docker' ? dockerTestable.value : k8sTestable.value
  if (!testable) return
  testing.value = true
  result.value = null
  try {
    const outcome = await store.testRunnerConnection(target)
    if (outcome.success) {
      result.value = { ok: true, text: `✔ ${outcome.latencyMs ?? 0}ms` }
      ElMessage.success(`连接测试通过 · ${outcome.latencyMs ?? 0}ms`)
    } else {
      result.value = { ok: false, text: `✘ ${outcome.msg ?? '连接失败'}` }
      ElMessage.warning(`连接测试失败：${outcome.msg ?? '连接失败'}`)
    }
  } catch (testError) {
    const message = errorMessage(testError, '连接测试失败')
    result.value = { ok: false, text: `✘ ${message}` }
    ElMessage.error(message)
  } finally {
    testing.value = false
  }
}

// ---------- 顶部状态条（交互 07 §2.6） ----------

const orchestratorLabel = computed(() => (form.orchestrator === 'kubernetes' ? 'Kubernetes' : 'Docker'))
const configuredTag = computed(() =>
  store.runnerConfig?.configured
    ? { type: 'success' as const, text: '已配置' }
    : { type: 'warning' as const, text: '未配置' },
)
const availableTag = computed(() => {
  if (store.runnerConfig?.configured !== true) return { type: 'info' as const, text: '未校验' }
  return store.runnerConfig.available
    ? { type: 'success' as const, text: '可用' }
    : { type: 'danger' as const, text: '不可用' }
})
const runtimeText = computed(() => {
  const config = store.runnerConfig
  if (!config) return '并发占用 —'
  return `并发占用 ${config.runtime?.running ?? 0} / ${config.runtime?.maxConcurrent ?? config.maxConcurrent}`
})
const statusAlert = computed(() => {
  const config = store.runnerConfig
  if (!config || !config.configured) {
    return { type: 'warning' as const, text: '尚未配置执行端编排，保存后 AI 执行才可用' }
  }
  if (!config.available) {
    return { type: 'error' as const, text: '执行端编排服务不可用，请联系管理员排查编排器连接' }
  }
  return null
})

const keyStatus = computed(() => ({
  taskToken: store.runnerConfig?.signingKeys?.taskTokenGenerated ? '已生成' : '保存后自动生成',
  upload: store.runnerConfig?.signingKeys?.uploadCredentialGenerated ? '已生成' : '保存后自动生成',
}))

async function handleRetry(): Promise<void> {
  await store.loadRunnerConfig()
  if (store.runnerConfig) fillForm(store.runnerConfig)
}

onMounted(async () => {
  if (!store.runnerConfig) await store.loadRunnerConfig()
  if (store.runnerConfig) fillForm(store.runnerConfig)
})

// 切换分组存在未保存编辑：离开前拦截（交互 07 §2.7）
onBeforeRouteLeave(async () => {
  if (!dirty.value) return true
  try {
    await ElMessageBox.confirm('当前修改尚未保存，如何处理？', '离开分组', {
      type: 'warning',
      confirmButtonText: '保存后离开',
      cancelButtonText: '放弃修改',
      distinguishCancelAndClose: true,
      closeOnClickModal: false,
    })
    return await submit()
  } catch (error) {
    // 关闭（X）= 取消离开；取消按钮 = 放弃修改
    return error !== 'close'
  }
})
</script>

<template>
  <div class="runner-group">
    <div v-if="store.runnerConfigError || !store.runnerConfig" class="runner-group__error">
      <span>{{ store.runnerConfigError || '执行端编排配置加载失败' }}</span>
      <el-button type="danger" plain size="small" @click="handleRetry">重试</el-button>
    </div>

    <template v-else>
      <!-- 顶部状态条：编排器 / 配置状态 / 编排服务 / 并发占用 -->
      <div class="runner-status">
        <div class="runner-status__left">
          <span class="runner-status__label">当前编排器</span>
          <el-tag size="small" type="info">{{ orchestratorLabel }}</el-tag>
          <span class="runner-status__label">配置状态</span>
          <el-tag size="small" :type="configuredTag.type">{{ configuredTag.text }}</el-tag>
          <span class="runner-status__label">编排服务</span>
          <el-tag size="small" :type="availableTag.type">{{ availableTag.text }}</el-tag>
          <span class="runner-status__runtime">{{ runtimeText }}</span>
        </div>
        <el-alert
          v-if="statusAlert"
          class="runner-status__alert"
          :type="statusAlert.type === 'error' ? 'error' : 'warning'"
          :title="statusAlert.text"
          :closable="false"
          show-icon
        />
      </div>

      <el-alert
        type="info"
        :closable="false"
        title="配置从平台数据库读取，保存后新批次即时生效，无需修改配置文件或环境变量；保存与切换编排器不终止进行中批次（进行中批次按提交时编排器类型销毁）。凭据与签名私钥加密入库、只写不回显。"
      />

      <el-alert v-if="saveError" type="error" :closable="false" :title="saveError" />

      <el-form label-width="140px" class="runner-form" @submit.prevent>
        <!-- 编排基础 -->
        <section class="runner-section">
          <header class="runner-section__head">
            <h2 class="runner-section__title">编排基础</h2>
            <span class="runner-section__desc">编排器类型、启动注入地址与镜像、并发上限、签发方与 Origin 白名单</span>
          </header>
          <el-form-item label="编排器">
            <el-radio-group v-model="form.orchestrator">
              <el-radio-button value="docker">Docker（本地 / Compose）</el-radio-button>
              <el-radio-button value="kubernetes">Kubernetes（Job/Pod）</el-radio-button>
            </el-radio-group>
          </el-form-item>
          <el-form-item label="最大并发批次">
            <el-input-number v-model="form.maxConcurrent" :min="1" :max="50" :precision="0" />
            <span class="runner-hint">1–50，非终态编排任务上限，超出拒绝发起（1000011045）</span>
          </el-form-item>
          <el-form-item label="令牌签发方">
            <el-input v-model="form.tokenIssuer" maxlength="200" placeholder="robotest" />
            <span class="runner-hint">任务令牌与上传凭据的 iss 声明</span>
          </el-form-item>
          <el-form-item label="Runner 通道地址">
            <el-input v-model="form.runnerWsUrl" maxlength="500" placeholder="ws://server:58080/ws/runner" />
          </el-form-item>
          <el-form-item label="Runner API 地址">
            <el-input v-model="form.runnerApiBaseUrl" maxlength="500" placeholder="http://server:58080" />
          </el-form-item>
          <el-form-item label="Runner 镜像">
            <el-input v-model="form.runnerImage" maxlength="500" placeholder="robotest/runner:1.0.0" />
          </el-form-item>
          <el-form-item label="Origin 白名单">
            <div class="runner-origins">
              <div class="runner-origins__tags">
                <el-tag
                  v-for="(origin, index) in form.allowedOrigins"
                  :key="origin"
                  closable
                  size="small"
                  @close="removeOrigin(index)"
                >
                  {{ origin }}
                </el-tag>
                <span v-if="form.allowedOrigins.length === 0" class="runner-hint">空表示不校验</span>
              </div>
              <div class="runner-origins__add">
                <el-input
                  v-model="originInput"
                  size="small"
                  placeholder="https://console.example.com"
                  maxlength="500"
                  class="runner-origins__input"
                  @keyup.enter="addOrigin"
                />
                <el-button size="small" @click="addOrigin">添加</el-button>
              </div>
            </div>
          </el-form-item>
        </section>

        <!-- 资源限制 -->
        <section class="runner-section">
          <header class="runner-section__head">
            <h2 class="runner-section__title">资源限制</h2>
            <span class="runner-section__desc">容器 / Pod 资源上限与安全约束（统一用于一次性 Runner）</span>
          </header>
          <div class="runner-grid">
            <el-form-item label="CPU 上限">
              <el-input-number v-model="form.cpuLimit" :min="0.1" :max="64" :step="0.1" :precision="2" />
              <span class="runner-hint">核</span>
            </el-form-item>
            <el-form-item label="内存上限">
              <el-input-number v-model="form.memoryLimitMb" :min="128" :max="65536" :precision="0" />
              <span class="runner-hint">MB</span>
            </el-form-item>
            <el-form-item label="PID 上限">
              <el-input-number v-model="form.pidsLimit" :min="64" :max="4096" :precision="0" />
              <span class="runner-hint">Docker 生效，K8s 取 requests / limits</span>
            </el-form-item>
          </div>
        </section>

        <!-- 时序与清理 -->
        <section class="runner-section">
          <header class="runner-section__head">
            <h2 class="runner-section__title">时序与清理</h2>
            <span class="runner-section__desc">会话与通道时序、令牌 / 凭据有效期、清扫与孤儿回收</span>
          </header>
          <div class="runner-grid">
            <el-form-item label="资源就绪超时">
              <el-input-number v-model="form.readyTimeoutSeconds" :min="10" :max="300" :precision="0" />
              <span class="runner-hint">秒</span>
            </el-form-item>
            <el-form-item label="会话启动超时">
              <el-input-number v-model="form.sessionStartTimeoutSeconds" :min="5" :max="60" :precision="0" />
              <span class="runner-hint">秒</span>
            </el-form-item>
            <el-form-item label="心跳间隔">
              <el-input-number v-model="form.heartbeatIntervalSeconds" :min="5" :max="60" :precision="0" />
              <span class="runner-hint">秒</span>
            </el-form-item>
            <el-form-item label="心跳失活阈值">
              <el-input-number v-model="form.heartbeatTimeoutSeconds" :min="10" :max="600" :precision="0" />
              <span class="runner-hint">须 ≥ 2×心跳间隔</span>
            </el-form-item>
            <el-form-item label="会话租约">
              <el-input-number v-model="form.leaseSeconds" :min="10" :max="1800" :precision="0" />
              <span class="runner-hint">须 ≥ 心跳失活阈值</span>
            </el-form-item>
            <el-form-item label="清扫周期">
              <el-input-number v-model="form.sweepIntervalSeconds" :min="5" :max="300" :precision="0" />
              <span class="runner-hint">秒</span>
            </el-form-item>
            <el-form-item label="孤儿资源宽限">
              <el-input-number v-model="form.orphanGraceSeconds" :min="60" :max="86400" :precision="0" />
              <span class="runner-hint">秒</span>
            </el-form-item>
            <el-form-item label="单帧上限">
              <el-input-number v-model="form.maxFrameKb" :min="256" :max="8192" :precision="0" />
              <span class="runner-hint">KB（保存为字节数）</span>
            </el-form-item>
            <el-form-item label="任务令牌有效期">
              <el-input-number v-model="form.taskTokenTtlSeconds" :min="30" :max="300" :precision="0" />
              <span class="runner-hint">秒（30–300）</span>
            </el-form-item>
            <el-form-item label="上传凭据有效期">
              <el-input-number v-model="form.uploadCredentialTtlSeconds" :min="60" :max="600" :precision="0" />
              <span class="runner-hint">秒（60–600）</span>
            </el-form-item>
          </div>
        </section>

        <!-- Docker 连接 -->
        <section v-if="form.orchestrator === 'docker'" class="runner-section">
          <header class="runner-section__head">
            <h2 class="runner-section__title">Docker 连接</h2>
            <span class="runner-section__desc">Docker Engine API 连接与可选私有镜像仓库凭据</span>
          </header>
          <el-form-item label="引擎地址">
            <el-input
              v-model="form.dockerHost"
              maxlength="500"
              placeholder="unix:///var/run/docker.sock 或 tcp://host:2376"
            />
          </el-form-item>
          <el-form-item label="TLS">
            <el-switch v-model="form.dockerTlsEnabled" />
            <span class="runner-hint">启用后须提供 CA 证书、客户端证书与客户端私钥</span>
          </el-form-item>
          <template v-if="form.dockerTlsEnabled">
            <el-form-item
              v-for="key in (['dockerTlsCa', 'dockerTlsCert', 'dockerTlsKey'] as SecretKey[])"
              :key="key"
              :label="SECRET_LABELS[key]"
            >
              <el-input
                v-model="secrets[key].value"
                type="textarea"
                :rows="3"
                :placeholder="secretPlaceholder(key)"
                class="runner-secret"
              />
              <el-button
                v-if="secrets[key].configured || secrets[key].pendingClear"
                link
                type="danger"
                @click="toggleClear(key)"
              >
                {{ secrets[key].pendingClear ? '取消清除' : '清除' }}
              </el-button>
            </el-form-item>
          </template>
          <el-form-item label="镜像仓库地址">
            <el-input v-model="form.dockerRegistryUrl" maxlength="255" placeholder="registry.example.com（可选）" />
          </el-form-item>
          <el-form-item label="仓库用户名">
            <el-input v-model="form.dockerRegistryUsername" maxlength="200" placeholder="robotest（可选）" />
          </el-form-item>
          <el-form-item label="仓库密码">
            <el-input
              v-model="secrets.dockerRegistryPassword.value"
              type="password"
              show-password
              maxlength="500"
              :placeholder="secretPlaceholder('dockerRegistryPassword')"
            />
            <el-button
              v-if="secrets.dockerRegistryPassword.configured || secrets.dockerRegistryPassword.pendingClear"
              link
              type="danger"
              @click="toggleClear('dockerRegistryPassword')"
            >
              {{ secrets.dockerRegistryPassword.pendingClear ? '取消清除' : '清除' }}
            </el-button>
          </el-form-item>
          <div class="runner-conn-actions">
            <span
              v-if="dockerTestResult"
              class="runner-test-result"
              :class="dockerTestResult.ok ? 'runner-test-result--ok' : 'runner-test-result--fail'"
            >
              {{ dockerTestResult.text }}
            </span>
            <div class="runner-conn-actions__right">
              <span class="runner-hint">{{ dockerTestHint }}</span>
              <el-button
                size="small"
                :loading="testingDocker"
                :disabled="!dockerTestable"
                @click="runTest('docker')"
              >
                测试 Docker 连接
              </el-button>
            </div>
          </div>
        </section>

        <!-- Kubernetes 连接 -->
        <section v-else class="runner-section">
          <header class="runner-section__head">
            <h2 class="runner-section__title">Kubernetes 连接</h2>
            <span class="runner-section__desc">集群内 ServiceAccount 优先、kubeconfig 兜底；不直接调用 Rancher API</span>
          </header>
          <el-form-item label="命名空间">
            <el-input v-model="form.k8sNamespace" maxlength="100" placeholder="robotest-runner" />
          </el-form-item>
          <el-form-item label="Job 清理保留">
            <el-input-number v-model="form.k8sJobTtlSeconds" :min="60" :max="86400" :precision="0" />
            <span class="runner-hint">秒（ttlSecondsAfterFinished 兜底清理）</span>
          </el-form-item>
          <el-form-item label="集群内 SA 优先">
            <el-switch v-model="form.k8sUseInClusterSa" />
            <span class="runner-hint">开启时优先集群内 ServiceAccount；不可用时回落 kubeconfig</span>
          </el-form-item>
          <el-form-item label="kubeconfig">
            <el-input
              v-model="secrets.kubeconfig.value"
              type="textarea"
              :rows="5"
              :placeholder="secretPlaceholder('kubeconfig')"
              class="runner-secret"
            />
            <el-button
              v-if="secrets.kubeconfig.configured || secrets.kubeconfig.pendingClear"
              link
              type="danger"
              @click="toggleClear('kubeconfig')"
            >
              {{ secrets.kubeconfig.pendingClear ? '取消清除' : '清除' }}
            </el-button>
          </el-form-item>
          <div class="runner-conn-actions">
            <span
              v-if="k8sTestResult"
              class="runner-test-result"
              :class="k8sTestResult.ok ? 'runner-test-result--ok' : 'runner-test-result--fail'"
            >
              {{ k8sTestResult.text }}
            </span>
            <div class="runner-conn-actions__right">
              <span class="runner-hint">{{ k8sTestHint }}</span>
              <el-button
                size="small"
                :loading="testingK8s"
                :disabled="!k8sTestable"
                @click="runTest('kubernetes')"
              >
                测试 Kubernetes 连接
              </el-button>
            </div>
          </div>
        </section>

        <!-- 签名密钥：只读状态 -->
        <section class="runner-section">
          <header class="runner-section__head">
            <h2 class="runner-section__title">签名密钥</h2>
            <span class="runner-section__desc">只读状态，不提供输入、替换或导出入口</span>
          </header>
          <div class="runner-key-row">
            <span>任务令牌签名私钥（Ed25519）</span>
            <el-tag size="small" :type="keyStatus.taskToken === '已生成' ? 'success' : 'info'">
              {{ keyStatus.taskToken }}
            </el-tag>
          </div>
          <div class="runner-key-row">
            <span>上传凭据签名私钥（Ed25519，与任务令牌密钥独立）</span>
            <el-tag size="small" :type="keyStatus.upload === '已生成' ? 'success' : 'info'">
              {{ keyStatus.upload }}
            </el-tag>
          </div>
          <span class="runner-hint">首次保存配置时由服务端自动生成并加密入库；提交请求不含私钥字段。</span>
        </section>

        <div class="runner-actions">
          <el-button type="primary" :loading="saving" @click="submit">保存</el-button>
        </div>
      </el-form>
    </template>
  </div>
</template>

<style scoped lang="scss">
.runner-group {
  display: flex;
  flex-direction: column;
  gap: var(--space-md);
  max-width: 920px;
  padding-bottom: var(--space-lg);
}

.runner-group__error {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-sm);
  padding: var(--space-sm) var(--space-md);
  font-size: var(--font-size-sm);
  color: var(--color-danger);
  background: var(--color-danger-light);
  border: 1px solid var(--color-danger-border);
  border-radius: var(--radius-md);
}

.runner-status {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: var(--space-sm);
  padding: var(--space-sm) var(--space-md);
  border: 1px solid var(--color-neutral-200);
  border-radius: var(--radius-md);
  background: var(--color-neutral-0);
}

.runner-status__left {
  display: flex;
  align-items: center;
  gap: var(--space-sm);
  flex-wrap: wrap;
}

.runner-status__label {
  font-size: var(--font-size-sm);
  color: var(--color-neutral-600);
}

.runner-status__runtime {
  font-size: var(--font-size-sm);
  color: var(--color-neutral-700);
  font-variant-numeric: tabular-nums;
}

.runner-status__alert {
  flex-basis: 100%;
}

.runner-section {
  padding: var(--space-md);
  border: 1px solid var(--color-neutral-200);
  border-radius: var(--radius-md);
  background: var(--color-neutral-0);
}

.runner-section__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--space-md);
  margin-bottom: var(--space-md);
  flex-wrap: wrap;
}

.runner-section__title {
  margin: 0;
  font-size: var(--font-size-base);
  font-weight: 600;
  color: var(--color-neutral-900);
}

.runner-section__desc {
  font-size: var(--font-size-xs);
  color: var(--color-neutral-500);
}

.runner-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  column-gap: var(--space-lg);
}

.runner-hint {
  margin-left: var(--space-sm);
  font-size: var(--font-size-xs);
  color: var(--color-neutral-500);
}

.runner-secret {
  width: 100%;
}

.runner-origins {
  display: flex;
  flex-direction: column;
  gap: var(--space-xs);
  width: 100%;
}

.runner-origins__tags {
  display: flex;
  align-items: center;
  gap: var(--space-xs);
  flex-wrap: wrap;
}

.runner-origins__add {
  display: flex;
  align-items: center;
  gap: var(--space-sm);
}

.runner-origins__input {
  max-width: 320px;
}

.runner-conn-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-sm);
  margin-top: var(--space-md);
  padding-top: var(--space-sm);
  border-top: 1px solid var(--color-neutral-100);
  flex-wrap: wrap;
}

.runner-conn-actions__right {
  display: flex;
  align-items: center;
  gap: var(--space-sm);
}

.runner-test-result {
  font-size: var(--font-size-xs);

  &--ok {
    color: var(--color-success);
  }

  &--fail {
    display: inline-block;
    max-width: 420px;
    color: var(--color-danger);
    white-space: nowrap;
    overflow: hidden;
    text-overflow: ellipsis;
    vertical-align: bottom;
  }
}

.runner-key-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-md);
  padding: var(--space-sm) 0;
  border-bottom: 1px solid var(--color-neutral-100);
  font-size: var(--font-size-sm);
  color: var(--color-neutral-700);
}

.runner-key-row:last-of-type {
  border-bottom: none;
}

.runner-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: var(--space-md);
}

@media (max-width: 900px) {
  .runner-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
