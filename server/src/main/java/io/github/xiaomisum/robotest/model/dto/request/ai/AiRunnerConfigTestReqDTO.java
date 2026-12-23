package io.github.xiaomisum.robotest.model.dto.request.ai;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 执行端编排连接测试（POST /api/ai/runner-config/test，AI UI 详设 3.11.3）。
 * <p>仅允许 docker / kubernetes；使用已保存配置只读探测，不接收未保存表单值。</p>
 */
@Data
public class AiRunnerConfigTestReqDTO {

    @NotBlank(message = "测试目标不能为空")
    private String target;
}
