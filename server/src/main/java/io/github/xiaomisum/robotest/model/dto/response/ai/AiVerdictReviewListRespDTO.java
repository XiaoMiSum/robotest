package io.github.xiaomisum.robotest.model.dto.response.ai;

import lombok.Data;

import java.util.List;

/**
 * 判定复核清单（详设 3.10.1）：requiredCount = 抽样条数，reviewedCount = 已提交结论条数。
 */
@Data
public class AiVerdictReviewListRespDTO {

    private List<AiVerdictReviewRespDTO> list;
    private Long total;
    private Long requiredCount;
    private Long reviewedCount;
}
