package io.github.xiaomisum.robotest.model.dto.response.ai;

import lombok.Data;

/**
 * 执行端编排连接测试结果（POST /api/ai/runner-config/test，AI UI 详设 3.11.3）。
 */
@Data
public class AiRunnerConfigTestRespDTO {

    private Boolean success;

    private Integer latencyMs;

    private String msg;
}
