package io.github.xiaomisum.robotest.repository.plan;

import io.github.xiaomisum.robotest.model.entity.plan.FtPresetActions;
import xyz.migoo.framework.mybatis.core.BaseMapperX;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;

import java.util.UUID;

public interface FtPresetActionsMapper extends BaseMapperX<FtPresetActions> {

    default FtPresetActions findByProjectId(UUID projectId) {
        return selectOne(new LambdaQueryWrapperX<FtPresetActions>()
                .eq(FtPresetActions::getProjectId, projectId));
    }
}
