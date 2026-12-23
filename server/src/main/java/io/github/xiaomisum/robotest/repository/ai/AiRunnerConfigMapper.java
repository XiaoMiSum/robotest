package io.github.xiaomisum.robotest.repository.ai;

import io.github.xiaomisum.robotest.model.entity.ai.AiRunnerConfig;
import xyz.migoo.framework.mybatis.core.BaseMapperX;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;

public interface AiRunnerConfigMapper extends BaseMapperX<AiRunnerConfig> {

    /** 单例行（uk_ai_runner_config_singleton）；缺失返回 null 按未配置处理。 */
    default AiRunnerConfig selectSingleton() {
        return selectOne(new LambdaQueryWrapperX<AiRunnerConfig>().last("LIMIT 1"));
    }
}
