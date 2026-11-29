package io.github.xiaomisum.robotest.model.dto.request.plan;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.Map;

/** 预置动作条目；引用式参数保存时解析，不落明文凭据 */
@Data
public class FtPresetActionDTO {

    @NotBlank(message = "预置动作不能为空")
    private String action;

    @Schema(description = "原语参数。select 保存时须提供非空白字符串 hint 和 value；value 按原值精确匹配选项。")
    private Map<String, Object> params;
}
