package io.github.xiaomisum.robotest.repository;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanModuleSnapshot;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanNodeSnapshot;
import io.github.xiaomisum.robotest.model.entity.review.TestReviewModuleSnapshot;
import io.github.xiaomisum.robotest.model.entity.review.TestReviewNodeSnapshot;
import io.github.xiaomisum.robotest.model.entity.tcase.TestCaseNode;
import io.github.xiaomisum.robotest.repository.plan.TestPlanModuleSnapshotMapper;
import io.github.xiaomisum.robotest.repository.plan.TestPlanNodeSnapshotMapper;
import io.github.xiaomisum.robotest.repository.review.TestReviewModuleSnapshotMapper;
import io.github.xiaomisum.robotest.repository.review.TestReviewNodeSnapshotMapper;
import io.github.xiaomisum.robotest.repository.tcase.TestCaseNodeMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;
import xyz.migoo.framework.mybatis.core.handler.UUIDTypeHandler;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.CALLS_REAL_METHODS;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 脑图 / 快照树节点顺序回归：建树时 children 依赖查询返回顺序，
 * 查询缺少 ORDER BY 会让 sort_order 失效，故锁死 sort_order + id 稳定排序。
 */
class MindmapNodeOrderMapperTest {

    private static final UUID ID = UUID.randomUUID();

    @BeforeAll
    static void initTableInfo() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.getTypeHandlerRegistry().register(UUID.class, UUIDTypeHandler.class);
        initTableInfo(configuration, TestCaseNode.class);
        initTableInfo(configuration, TestReviewNodeSnapshot.class);
        initTableInfo(configuration, TestReviewModuleSnapshot.class);
        initTableInfo(configuration, TestPlanNodeSnapshot.class);
        initTableInfo(configuration, TestPlanModuleSnapshot.class);
    }

    @Test
    void caseDocumentNodesOrderBySortOrderThenId() {
        TestCaseNodeMapper mapper = mock(TestCaseNodeMapper.class, CALLS_REAL_METHODS);
        when(mapper.selectList(any(LambdaQueryWrapperX.class))).thenReturn(List.of());
        clearInvocations(mapper);

        mapper.listByDocumentId(ID);

        String sql = captureSelectSql(mapper);
        assertTrue(sql.contains("document_id"), sql);
        assertOrderedBySortOrderThenId(sql);
    }

    @Test
    void reviewSnapshotNodesOrderBySortOrderThenId() {
        TestReviewNodeSnapshotMapper mapper = mock(TestReviewNodeSnapshotMapper.class, CALLS_REAL_METHODS);
        when(mapper.selectList(any(LambdaQueryWrapperX.class))).thenReturn(List.of());
        clearInvocations(mapper);

        mapper.listByReviewIdAndDocumentId(ID, ID);

        String sql = captureSelectSql(mapper);
        assertTrue(sql.contains("review_id"), sql);
        assertTrue(sql.contains("document_snapshot_id"), sql);
        assertOrderedBySortOrderThenId(sql);
    }

    @Test
    void reviewSnapshotModulesOrderBySortOrderThenId() {
        TestReviewModuleSnapshotMapper mapper = mock(TestReviewModuleSnapshotMapper.class, CALLS_REAL_METHODS);
        when(mapper.selectList(any(LambdaQueryWrapperX.class))).thenReturn(List.of());
        clearInvocations(mapper);

        mapper.listByReviewId(ID);

        String sql = captureSelectSql(mapper);
        assertTrue(sql.contains("review_id"), sql);
        assertOrderedBySortOrderThenId(sql);
    }

    @Test
    void planSnapshotNodesOrderBySortOrderThenId() {
        TestPlanNodeSnapshotMapper mapper = mock(TestPlanNodeSnapshotMapper.class, CALLS_REAL_METHODS);
        when(mapper.selectList(any(LambdaQueryWrapperX.class))).thenReturn(List.of());
        clearInvocations(mapper);

        mapper.listByPlanIdAndDocumentId(ID, ID);

        String sql = captureSelectSql(mapper);
        assertTrue(sql.contains("plan_id"), sql);
        assertTrue(sql.contains("document_snapshot_id"), sql);
        assertOrderedBySortOrderThenId(sql);
    }

    @Test
    void planSnapshotModulesOrderBySortOrderThenId() {
        TestPlanModuleSnapshotMapper mapper = mock(TestPlanModuleSnapshotMapper.class, CALLS_REAL_METHODS);
        when(mapper.selectList(any(LambdaQueryWrapperX.class))).thenReturn(List.of());
        clearInvocations(mapper);

        mapper.listSortedByPlanId(ID);

        String sql = captureSelectSql(mapper);
        assertTrue(sql.contains("plan_id"), sql);
        assertOrderedBySortOrderThenId(sql);
    }

    private static <T> String captureSelectSql(BaseMapper<T> mapper) {
        ArgumentCaptor<Wrapper<T>> captor = wrapperCaptor();
        verify(mapper).selectList(captor.capture());
        return captor.getValue().getSqlSegment();
    }

    private static void assertOrderedBySortOrderThenId(String sql) {
        int index = sql.toUpperCase(Locale.ROOT).indexOf("ORDER BY");
        assertTrue(index >= 0, "查询必须显式排序：" + sql);
        String orderBy = sql.substring(index);
        assertTrue(orderBy.contains("sort_order"), "排序需以 sort_order 为准：" + sql);
        assertTrue(orderBy.contains("id"), "排序需以 id 兜底：" + sql);
    }

    private static void initTableInfo(MybatisConfiguration configuration, Class<?> entityClass) {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(configuration, entityClass.getName()), entityClass);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static <T> ArgumentCaptor<Wrapper<T>> wrapperCaptor() {
        return (ArgumentCaptor) ArgumentCaptor.forClass(Wrapper.class);
    }
}
