package io.github.xiaomisum.robotest.model.dto.request.requirement;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.UUID;

/**
 * 需求导入：通过已直传完成的文件资源 ID 提交导入任务（文件管理详设 4.10）。
 */
@Data
public class RequirementImportByFileIdReqDTO {

    @NotNull(message = "文件ID不能为空")
    private UUID fileId;
}
