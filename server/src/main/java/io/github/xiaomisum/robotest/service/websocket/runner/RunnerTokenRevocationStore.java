package io.github.xiaomisum.robotest.service.websocket.runner;

import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * ownerToken 一次性消费与撤销的部署级内存状态。
 * <p>V1 明确单节点（配置保护），故不引入 Redis；多节点方案需粘性路由或集中状态后替换本组件。
 * 这里只保存 jti 与用户标识，不保存令牌原文。
 */
@Component
public class RunnerTokenRevocationStore {

    private final Set<String> consumedJtis = ConcurrentHashMap.newKeySet();
    private final Set<String> revokedJtis = ConcurrentHashMap.newKeySet();
    private final Set<UUID> revokedOwners = ConcurrentHashMap.newKeySet();

    /** 原子消费：返回 false 表示重放或已撤销。 */
    public boolean consume(String jti) {
        if (jti == null || jti.isBlank() || revokedJtis.contains(jti)) {
            return false;
        }
        return consumedJtis.add(jti);
    }

    public boolean isRevoked(String jti, UUID ownerId) {
        return (jti != null && revokedJtis.contains(jti))
                || (ownerId != null && revokedOwners.contains(ownerId));
    }

    /** 尚未消费的令牌可按 jti 撤销；WP-7.1 / 认证链路接入。 */
    public void revokeJti(String jti) {
        if (jti != null && !jti.isBlank()) {
            revokedJtis.add(jti);
        }
    }

    /** 按用户撤销未消费令牌（登出场景）；WP-7.1 / 认证链路接入。 */
    public void revokeOwner(UUID ownerId) {
        if (ownerId != null) {
            revokedOwners.add(ownerId);
        }
    }
}
