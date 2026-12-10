package io.github.xiaomisum.robotest.model.dto.request.file;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 上传意向请求（文件管理详设 4.2）：用途决定扩展名白名单与大小上限。
 */
@Data
public class FileUploadIntentReqDTO {

    @NotBlank(message = "文件名不能为空")
    private String fileName;

    private String contentType;

    @NotNull(message = "文件大小不能为空")
    private Long fileSize;

    /**
     * generic | markdown-image | bug-attachment | requirement-import | runner-screenshot；
     * 为空按 generic 处理，业务端点由服务端覆盖为对应用途。
     */
    private String purpose;
}
