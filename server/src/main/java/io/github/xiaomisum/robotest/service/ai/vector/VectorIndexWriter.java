package io.github.xiaomisum.robotest.service.ai.vector;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;

/**
 * 向量索引写侧入口（详设 4.4）：业务事务提交后以独立事务重嵌。
 * <p>索引属旁路能力，失败只记 WARN、绝不影响已提交的业务数据——脑图帧持久化等写入
 * 不因向量底座故障回滚或丢帧；索引滞后由 {@code vector_reindex} 全量重建补偿。</p>
 */
@Slf4j
@Component
public class VectorIndexWriter {

    private final VectorIndexService vectorIndexService;
    private final TransactionTemplate reindexTxTemplate;

    public VectorIndexWriter(VectorIndexService vectorIndexService, PlatformTransactionManager transactionManager) {
        this.vectorIndexService = vectorIndexService;
        this.reindexTxTemplate = new TransactionTemplate(transactionManager);
        // 独立事务：重嵌须读到已提交的业务数据，失败也只回滚索引分块，不牵连业务事务
        this.reindexTxTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public void upsertRequirement(UUID requirementId, UUID userId) {
        afterCommit(VectorIndexService.TYPE_REQUIREMENT, requirementId,
                () -> vectorIndexService.upsertRequirement(requirementId, userId));
    }

    public void upsertTestCase(UUID documentId, UUID userId) {
        afterCommit(VectorIndexService.TYPE_TESTCASE, documentId,
                () -> vectorIndexService.upsertTestCase(documentId, userId));
    }

    public void upsertBug(UUID bugId, UUID userId) {
        afterCommit(VectorIndexService.TYPE_BUG, bugId,
                () -> vectorIndexService.upsertBug(bugId, userId));
    }

    private void afterCommit(String type, UUID entityId, Runnable reindex) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    reindexBestEffort(type, entityId, reindex);
                }
            });
            return;
        }
        reindexBestEffort(type, entityId, reindex);
    }

    private void reindexBestEffort(String type, UUID entityId, Runnable reindex) {
        try {
            reindexTxTemplate.executeWithoutResult(status -> reindex.run());
        } catch (Exception e) {
            log.warn("[VectorIndex][{} {} 重嵌失败，业务数据已保留: {}]", type, entityId, e.getMessage());
        }
    }
}
