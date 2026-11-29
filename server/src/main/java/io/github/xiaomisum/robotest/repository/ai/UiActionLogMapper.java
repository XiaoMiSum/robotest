package io.github.xiaomisum.robotest.repository.ai;

import io.github.xiaomisum.robotest.model.entity.ai.UiActionLog;
import xyz.migoo.framework.mybatis.core.BaseMapperX;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;

import java.util.List;
import java.util.UUID;

public interface UiActionLogMapper extends BaseMapperX<UiActionLog> {

    default Integer nextSeq(UUID executionId, int caseSort) {
        var last = selectOne(new LambdaQueryWrapperX<UiActionLog>()
                .eq(UiActionLog::getExecutionId, executionId)
                .eq(UiActionLog::getCaseSort, caseSort)
                .orderByDesc(UiActionLog::getSeq)
                .last("LIMIT 1"));
        return last == null || last.getSeq() == null ? 1 : last.getSeq() + 1;
    }

    default List<UiActionLog> selectByCase(UUID executionId, int caseSort) {
        return selectList(new LambdaQueryWrapperX<UiActionLog>()
                .eq(UiActionLog::getExecutionId, executionId)
                .eq(UiActionLog::getCaseSort, caseSort)
                .orderByAsc(UiActionLog::getSeq));
    }
}
