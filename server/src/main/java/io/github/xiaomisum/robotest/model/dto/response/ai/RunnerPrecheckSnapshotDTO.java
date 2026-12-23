package io.github.xiaomisum.robotest.model.dto.response.ai;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

/**
 * precheck 的 runner 字段（AI UI 详设 3.7）：编排器可用性与并发容量提示。
 * <p>只提示，不替代提交事务内的编排可用性与并发容量校验。
 */
@Data
@Schema(description = "执行端编排可用性与并发容量快照")
public class RunnerPrecheckSnapshotDTO {

    @Schema(description = "编排器可用且 running < maxConcurrent")
    private boolean available;

    @Schema(description = "编排器可用但并发已满")
    private boolean busy;

    @Schema(description = "当前生效编排器：docker / kubernetes；未配置为空串")
    private String orchestrator;

    @Schema(description = "非终态 ai_runner_job 数量")
    private int running;

    @Schema(description = "配置的并发上限")
    private int maxConcurrent;
}
