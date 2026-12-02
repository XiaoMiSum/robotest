package io.github.xiaomisum.robotest.service.websocket.runner;

import java.util.UUID;

/**
 * 握手阶段确定的实例身份；只保存在 WebSocketSession attributes 中。
 * <p>公共 CLI 实例没有 owner；desktop-hosted 的 owner 来自登录态业务 access token。
 */
public record RunnerIdentity(String expectedMode, UUID ownerId) {

    public boolean isShared() {
        return RunnerConstants.MODE_CLI.equals(expectedMode);
    }
}
