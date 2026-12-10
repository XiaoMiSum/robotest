package io.github.xiaomisum.robotest.model.dto.request.bug;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

import java.util.UUID;

/**
 * 缺陷附件绑定：上传完成后提交已上传的文件资源 ID（文件管理详设 4.9）。
 */
@Data
public class BugAttachmentBindReqDTO {

    @NotNull(message = "文件ID不能为空")
    private UUID fileId;
}
