package io.github.xiaomisum.robotest.model.dto.response.ai;

import lombok.Data;

/**
 * 桌面版执行端注册凭据（AI UI 详设 3.13）：短时一次性 ownerToken，不承载业务权限。
 */
@Data
public class RunnerOwnerTokenRespDTO {

    private String token;

    /** 有效期（秒） */
    private int expiresIn;
}
