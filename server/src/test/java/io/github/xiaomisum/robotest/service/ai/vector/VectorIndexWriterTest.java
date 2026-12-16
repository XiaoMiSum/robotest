package io.github.xiaomisum.robotest.service.ai.vector;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class VectorIndexWriterTest {

    private static final UUID DOCUMENT_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();

    @Mock
    private VectorIndexService vectorIndexService;
    @Mock
    private PlatformTransactionManager transactionManager;

    private VectorIndexWriter writer;

    @BeforeEach
    void setUp() {
        when(transactionManager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
        writer = new VectorIndexWriter(vectorIndexService, transactionManager);
    }

    @AfterEach
    void tearDown() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void upsertWithoutTransactionReindexesImmediately() {
        writer.upsertTestCase(DOCUMENT_ID, USER_ID);

        verify(vectorIndexService).upsertTestCase(DOCUMENT_ID, USER_ID);
    }

    @Test
    void upsertDefersToAfterCommitWhileTransactionActive() {
        TransactionSynchronizationManager.initSynchronization();

        writer.upsertTestCase(DOCUMENT_ID, USER_ID);
        verifyNoInteractions(vectorIndexService);

        TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
        verify(vectorIndexService).upsertTestCase(DOCUMENT_ID, USER_ID);
    }

    /** 回归：向量底座故障不得回溯业务落库（脑图 add_node 已提交，用例与需求关联必须保留） */
    @Test
    void reindexFailureDoesNotPropagate() {
        doThrow(new RuntimeException("401: Token is invalid."))
                .when(vectorIndexService).upsertTestCase(DOCUMENT_ID, USER_ID);

        assertDoesNotThrow(() -> writer.upsertTestCase(DOCUMENT_ID, USER_ID));
        verify(vectorIndexService).upsertTestCase(DOCUMENT_ID, USER_ID);
    }
}
