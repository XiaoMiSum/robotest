package io.github.xiaomisum.robotest.model.dto.response.plan;

import lombok.Data;

/**
 * 测试计划执行进度统计响应 DTO
 */
@Data
public class TestPlanProgressRespDTO {

    /**
     * 关联用例总数
     */
    private long totalAssociated;

    /**
     * 通过数
     */
    private long passed;

    /**
     * 失败数
     */
    private long failed;

    /**
     * 阻塞数
     */
    private long blocked;

    /**
     * 未执行数
     */
    private long untested;

    /**
     * 跳过数（仅 AI 执行产生，计入已执行、不计入通过）
     */
    private long skipped;

    /**
     * 执行进度百分比（0-100）
     */
    private double progressPercent;
}
