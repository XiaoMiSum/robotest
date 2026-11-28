package io.github.xiaomisum.robotest.model.dto.response.ai;

import lombok.Data;

/**
 * precheck 的 runner 字段（AI UI 详设 3.7）。
 * <p>只提示，不替代提交事务内按环境 / 账号 / 只读准入的精确校验。
 */
@Data
public class RunnerPrecheckSnapshotDTO {

    private boolean available;

    private boolean busy;

    /** cli / desktop-hosted / null */
    private String preferred;

    private int count;

    private int capacity;

    private int busyCount;
}
