package io.github.xiaomisum.robotest.model.dto.request.plan;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.Map;

/** 预置动作条目；引用式参数保存时解析，不落明文凭据 */
@Data
public class FtPresetActionDTO {

    @NotBlank(message = "预置动作不能为空")
    private String action;

    private Map<String, Object> params;
}
