package io.github.xiaomisum.robotest.model.dto.response.ai;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.UUID;

/**
 * 判定复核项（详设 3.10.1）：AI 判定四值与证据为抽样快照，
 * reviewResult 为空表示待复核；复核不覆盖原执行记录。
 */
@Data
public class AiVerdictReviewRespDTO {

    private UUID id;
    private UUID recordId;
    private UUID snapshotNodeId;
    private Integer caseSort;
    private String caseTitle;
    private String aiResult;
    private String aiNote;
    private String screenshotRef;
    private String reviewResult;
    private String reviewNote;
    private UUID reviewerId;
    private LocalDateTime reviewedAt;
}
