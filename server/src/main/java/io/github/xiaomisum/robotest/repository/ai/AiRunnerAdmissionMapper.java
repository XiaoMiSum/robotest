package io.github.xiaomisum.robotest.repository.ai;

import io.github.xiaomisum.robotest.model.entity.ai.AiRunnerAdmission;
import xyz.migoo.framework.mybatis.core.BaseMapperX;
import xyz.migoo.framework.mybatis.core.LambdaQueryWrapperX;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 共享执行端准入查询（AI UI 详设 2.1.4、4.1）。
 * <p>逻辑删除由框架自动过滤；信任域为空时调用方必须 fail-closed，不在此放行。
 */
public interface AiRunnerAdmissionMapper extends BaseMapperX<AiRunnerAdmission> {

    default long countValid(String runnerId, UUID environmentId, String credentialAlias,
                            String trustDomain, LocalDateTime now) {
        return selectCount(validWrapper(runnerId, trustDomain, now)
                .eq(AiRunnerAdmission::getEnvironmentId, environmentId)
                .eq(AiRunnerAdmission::getCredentialAlias, credentialAlias));
    }

    /** 预检估算：未知环境与账号时，只判断是否存在任一有效准入记录。 */
    default long countAnyValid(String runnerId, String trustDomain, LocalDateTime now) {
        return selectCount(validWrapper(runnerId, trustDomain, now));
    }

    private static LambdaQueryWrapperX<AiRunnerAdmission> validWrapper(String runnerId,
                                                                       String trustDomain,
                                                                       LocalDateTime now) {
        return new LambdaQueryWrapperX<AiRunnerAdmission>()
                .eq(AiRunnerAdmission::getRunnerId, runnerId)
                .eq(AiRunnerAdmission::getTrustDomain, trustDomain)
                .eq(AiRunnerAdmission::getEnabled, true)
                .eq(AiRunnerAdmission::getReadOnlyVerified, true)
                .and(w -> w.isNull(AiRunnerAdmission::getExpiresAt)
                        .or().gt(AiRunnerAdmission::getExpiresAt, now));
    }
}
