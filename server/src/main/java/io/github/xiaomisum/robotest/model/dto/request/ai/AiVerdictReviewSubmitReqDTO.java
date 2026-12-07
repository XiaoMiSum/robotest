package io.github.xiaomisum.robotest.model.dto.request.ai;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 判定复核提交（POST /api/ai/tasks/{taskId}/verdict-reviews/{recordId}，详设 3.10.1）：
 * result 只取 consistent / inconsistent；inconsistent 时 note 必填（服务层校验）。
 */
@Data
public class AiVerdictReviewSubmitReqDTO {

    @NotBlank(message = "复核结论不能为空")
    @Pattern(regexp = "consistent|inconsistent", message = "复核结论只能为 consistent 或 inconsistent")
    private String result;

    @Size(max = 1000, message = "复核说明不能超过 1000 字符")
    private String note;
}
