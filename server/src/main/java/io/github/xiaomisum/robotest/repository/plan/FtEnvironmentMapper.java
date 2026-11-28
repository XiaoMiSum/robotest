package io.github.xiaomisum.robotest.repository.plan;

import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import xyz.migoo.framework.mybatis.core.BaseMapperX;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;
import xyz.migoo.framework.mybatis.core.LambdaUpdateWrapperX;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface FtEnvironmentMapper extends BaseMapperX<FtEnvironment> {

    default List<FtEnvironment> listByProject(UUID projectId) {
        return selectList(new LambdaQueryWrapperX<FtEnvironment>()
                .eq(FtEnvironment::getProjectId, projectId)
                .orderByDesc(FtEnvironment::getIsDefault)
                .orderByDesc(FtEnvironment::getCreatedAt));
    }

    default FtEnvironment findByProjectIdAndId(UUID projectId, UUID id) {
        return selectOne(new LambdaQueryWrapperX<FtEnvironment>()
                .eq(FtEnvironment::getProjectId, projectId)
                .eq(FtEnvironment::getId, id));
    }

    default boolean existsByProjectIdAndNameIgnoreCase(UUID projectId, String name, UUID excludeId) {
        return selectCount(new LambdaQueryWrapperX<FtEnvironment>()
                .eq(FtEnvironment::getProjectId, projectId)
                .apply("lower(name) = lower({0})", name)
                .ne(excludeId != null, FtEnvironment::getId, excludeId)) > 0;
    }

    default void clearDefaultByProjectId(UUID projectId) {
        update(null, new LambdaUpdateWrapperX<FtEnvironment>()
                .eq(FtEnvironment::getProjectId, projectId)
                .eq(FtEnvironment::getIsDefault, true)
                .set(FtEnvironment::getIsDefault, false));
    }

    default List<FtEnvironment> listByIds(Collection<UUID> ids) {
        return selectList(new LambdaQueryWrapperX<FtEnvironment>().in(FtEnvironment::getId, ids));
    }
}
