package io.github.xiaomisum.robotest.service.websocket.runner;

import java.util.UUID;

/**
 * 握手阶段由凭据确定的实例身份；只保存在 WebSocketSession attributes 中。
 * <p>credentialKey 对 ownerToken 为 jti，对 sharedKey 为固定标记，不保存凭据原文。
 */
public record RunnerIdentity(String credentialKind, String expectedMode, UUID ownerId, String credentialKey) {

    public boolean isShared() {
        return RunnerConstants.MODE_CLI.equals(expectedMode);
    }
}
