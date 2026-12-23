package io.github.xiaomisum.robotest.repository.file;

import io.github.xiaomisum.robotest.model.entity.file.StorageConfig;
import xyz.migoo.framework.mybatis.core.BaseMapperX;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;

public interface StorageConfigMapper extends BaseMapperX<StorageConfig> {

    /** 单例行（uk_storage_config_singleton）；缺失返回 null 按未配置处理。 */
    default StorageConfig selectSingleton() {
        return selectOne(new LambdaQueryWrapperX<StorageConfig>().last("LIMIT 1"));
    }
}
