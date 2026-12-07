<script setup lang="ts">
import { watch } from 'vue'
import { formatDateTime } from '@/utils/format'
import AiProposalReviewPanel from '@/components/project/ai/AiProposalReviewPanel.vue'
import ExecutionPanel from '@/components/project/ai/ExecutionPanel.vue'
import PlanTimeline from '@/components/project/ai/PlanTimeline.vue'
import TraceEventList from '@/components/project/ai/TraceEventList.vue'
import UiActionLogList from '@/components/project/functional-testing/plan/UiActionLogList.vue'
import UiExecutionSummary from '@/components/project/functional-testing/plan/UiExecutionSummary.vue'
import UiVerdictReviewList from '@/components/project/functional-testing/plan/UiVerdictReviewList.vue'
import { useAiTaskDetail } from '@/composables/project/ai/useAiTaskDetail'
import { useUiActionLogs } from '@/composables/project/functional-testing/plan/useUiActionLogs'
import { useUiVerdictReviews } from '@/composables/project/functional-testing/plan/useUiVerdictReviews'

const {
  loading,
  loadError,
  notFound,
  detail,
  submitterText,
  memberName,
  aiAvailable,
  statusMeta,
  typeMeta,
  isUiExecution,
  sourcePlanId,
  name,
  execution,
  planSteps,
  proposals,
  adoptionResult,
  showProposalPanel,
  showEmptyProposals,
  terminateText,
  canAbort,
  canReExecute,
  taskId,
  load,
  handleAbort,
  handleReExecute,
  backToCenter,
  redecide,
} = useAiTaskDetail()

const {
  logs: uiLogs,
  loading: uiLogsLoading,
  loadingMore: uiLogsLoadingMore,
  error: uiLogsError,
  total: uiLogsTotal,
  hasMore: uiLogsHasMore,
  truncated: uiLogsTruncated,
  load: loadUiLogs,
  loadMore: loadMoreUiLogs,
  screenshotUrl: resolveUiScreenshot,
} = useUiActionLogs({
  taskId,
  executionId: () => execution.value?.executionId ?? null,
})

const {
  items: verdictReviews,
  requiredCount: verdictReviewRequired,
  reviewedCount: verdictReviewReviewed,
  loading: verdictReviewLoading,
  error: verdictReviewError,
  load: loadVerdictReviews,
  submit: submitVerdictReview,
} = useUiVerdictReviews({
  taskId,
  executionId: () => execution.value?.executionId ?? null,
})

// 切换执行批次或任务类型时重拉轨迹，避免把旧批次的动作明细挂到新执行上
watch(
  [isUiExecution, () => execution.value?.executionId],
  ([ui, executionId]) => {
    if (ui && executionId) void loadUiLogs()
  },
  { immediate: true },
)

// 复核清单按批次隔离，切换执行或批次进入终态后必须重拉，避免旧批次结论串到新批次
watch(
  [isUiExecution, () => execution.value?.executionId, () => execution.value?.status],
  ([ui, executionId]) => {
    if (ui && executionId) void loadVerdictReviews()
  },
  { immediate: true },
)
</script>

<template>
  <main class="ai-task-detail">
    <!-- 面包屑：内容区顶部回退入口（UI-BC-01） -->
    <nav class="task-breadcrumb" aria-label="面包屑">
      <router-link to="/workspace/projects/ai/tasks">AI 任务中心</router-link>
      <span class="task-breadcrumb__sep" aria-hidden="true">›</span>
      <span class="task-breadcrumb__current" :title="name">{{ name || '任务详情' }}</span>
    </nav>

    <el-result
      v-if="notFound"
      status="404"
      title="任务不存在或无权访问"
      sub-title="任务可能已被删除，或当前账号无权查看"
    >
      <template #extra>
        <router-link to="/workspace/projects/ai/tasks">返回任务中心</router-link>
      </template>
    </el-result>

    <el-skeleton
      v-else-if="!detail && !loadError && loading"
      :rows="8"
      animated
      class="detail-skeleton"
    />

    <el-alert
      v-else-if="loadError"
      type="error"
      :title="loadError"
      show-icon
      :closable="false"
      class="detail-error"
    >
      <template #default>
        <el-button type="danger" plain size="small" @click="load">重试</el-button>
      </template>
    </el-alert>

    <template v-else-if="detail">
      <!-- AI 未启用 / 未配置模型：整页降级提示（交互 2.1.3） -->
      <el-result
        v-if="!aiAvailable"
        status="warning"
        title="AI 能力未启用 / 未配置模型"
        sub-title="开启 AI 总开关并配置可用模型后可继续使用"
      />

      <template v-else>
        <header class="task-head">
          <div class="task-head__main">
            <div class="task-head__title-row">
              <h1 class="task-head__title" :title="name">{{ name }}</h1>
              <el-tag :type="statusMeta.tagType" size="small" effect="light">
                {{ statusMeta.label }}
              </el-tag>
              <el-tag v-if="adoptionResult" :type="adoptionResult.tagType" size="small" effect="plain">
                {{ adoptionResult.label }}
              </el-tag>
            </div>
            <p class="task-head__meta">
              类型 {{ typeMeta.label }} · 发起人 {{ submitterText }} · 发起时间
              {{ formatDateTime(detail.createdAt) }}
              <template v-if="execution && (execution.seq ?? 0) > 1">
                · 第 {{ execution.seq }} 次执行
              </template>
            </p>
          </div>
          <div class="task-head__actions">
            <el-button
              v-if="canAbort"
              link
              type="danger"
              size="small"
              @click="handleAbort"
            >终止</el-button>
            <el-button
              v-if="canReExecute"
              link
              type="primary"
              size="small"
              @click="handleReExecute"
            >重新执行</el-button>
          </div>
        </header>

        <!-- 执行区：步数与预算消耗、终止原因，2 秒轮询至 aborted / closed（交互 2.2） -->
        <section class="task-section">
          <ExecutionPanel
            :execution="execution"
            :task-status="detail.status"
            :terminate-text="terminateText"
          />
        </section>

        <!-- UI 执行批次汇总：完成取 result_meta，中断取 abort_meta 的过程补充记录（交互 07 §2.5） -->
        <section v-if="isUiExecution" class="task-section">
          <h2 class="task-section__title">批次结果</h2>
          <UiExecutionSummary :result-meta="detail.resultMeta" :abort-meta="detail.abortMeta" />
        </section>

        <!-- 判定复核：批次终态按 ≥10%（至少 1 条）抽样，结论不覆盖 AI 判定（详设 09 §3.10.1、§5.4） -->
        <section
          v-if="isUiExecution && (verdictReviews.length > 0 || verdictReviewLoading || verdictReviewError)"
          class="task-section"
        >
          <h2 class="task-section__title">判定复核</h2>
          <UiVerdictReviewList
            :items="verdictReviews"
            :required-count="verdictReviewRequired"
            :reviewed-count="verdictReviewReviewed"
            :loading="verdictReviewLoading"
            :error="verdictReviewError"
            :resolve-screenshot="resolveUiScreenshot"
            :submit-review="submitVerdictReview"
            :reviewer-name="memberName"
            @retry="loadVerdictReviews"
          />
        </section>

        <!-- 计划步骤：plan 快照驱动，AI 自主规划不承诺固定序列（交互 2.2） -->
        <section v-if="planSteps.length > 0" class="task-section">
          <h2 class="task-section__title">计划步骤</h2>
          <PlanTimeline :steps="planSteps" />
        </section>

        <!-- 轨迹区：游标增量拉取，实时通道接入前以展开刷新兜底（交互 2.2） -->
        <section v-if="execution" class="task-section">
          <TraceEventList :task-id="taskId" :execution-id="execution.executionId" />
        </section>

        <!-- UI 执行动作明细：唯一事实源 action-logs，与通用轨迹按 taskId / executionId 对账（详设 09 §3.10） -->
        <section v-if="isUiExecution" class="task-section">
          <h2 class="task-section__title">执行轨迹（按用例 → 阶段）</h2>
          <UiActionLogList
            :logs="uiLogs"
            :total="uiLogsTotal"
            :loading="uiLogsLoading"
            :loading-more="uiLogsLoadingMore"
            :error="uiLogsError"
            :has-more="uiLogsHasMore"
            :truncated="uiLogsTruncated"
            :can-redecide="!!sourcePlanId"
            :resolve-screenshot="resolveUiScreenshot"
            @retry="loadUiLogs"
            @load-more="loadMoreUiLogs"
            @redecide="redecide"
          />
        </section>

        <!-- 提案与审核结果：只读查看产物与确认状态，不提供审核动作（交互 2.2/2.3） -->
        <section v-if="showProposalPanel" class="task-section">
          <AiProposalReviewPanel
            :task-id="detail.taskId"
            :task-type="detail.type"
            :proposals="proposals"
            readonly
            @leave="backToCenter"
          />
        </section>

        <section v-else-if="showEmptyProposals" class="task-section">
          <el-empty
            description="任务完成，但没有需要审核的提案"
            :image-size="80"
          >
            <router-link to="/workspace/projects/ai/tasks">返回任务中心</router-link>
          </el-empty>
        </section>
      </template>
    </template>
  </main>
</template>

<style scoped lang="scss">
.task-breadcrumb {
  display: flex;
  align-items: center;
  gap: var(--space-xs);
  margin-bottom: var(--space-md);
  font-size: var(--font-size-sm);
}

.task-breadcrumb a {
  color: var(--color-primary-500);
  font-weight: 500;
  text-decoration: none;
}

.task-breadcrumb__sep {
  color: var(--color-neutral-400);
}

.el-result__extra a,
.el-empty__bottom a {
  color: var(--color-primary-500);
  text-decoration: none;
}

.task-breadcrumb__current {
  color: var(--color-neutral-500);
}

.detail-skeleton,
.detail-error {
  padding: var(--space-md);
  background: var(--color-neutral-0);
  border: 1px solid var(--color-neutral-200);
  border-radius: var(--radius-md);
}

.task-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-lg);
  margin-bottom: var(--block-gap);
}

.task-head__title-row {
  display: flex;
  align-items: center;
  gap: var(--space-sm);
}

.task-head__title {
  margin: 0;
  color: var(--color-neutral-900);
  font-size: var(--font-size-2xl);
  font-weight: 650;
  letter-spacing: -0.01em;
}

.task-head__meta {
  margin: var(--space-xs) 0 0;
  color: var(--color-neutral-500);
  font-size: var(--font-size-sm);
}

.task-head__actions {
  display: flex;
  gap: var(--space-sm);
  flex-shrink: 0;
}

.task-section {
  margin-bottom: var(--block-gap);
}

.task-section__title {
  margin: 0 0 var(--space-sm);
  color: var(--color-neutral-900);
  font-size: var(--font-size-lg);
  font-weight: 650;
}
</style>
