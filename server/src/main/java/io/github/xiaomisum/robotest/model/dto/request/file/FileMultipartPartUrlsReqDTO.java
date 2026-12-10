package io.github.xiaomisum.robotest.model.dto.request.file;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

/**
 * 批量签发分片上传地址（文件管理详设 4.3）。
 */
@Data
public class FileMultipartPartUrlsReqDTO {

    @NotEmpty(message = "partNumbers 不能为空")
    @Size(max = 100, message = "单次最多 100 个分片号")
    private List<@NotNull Integer> partNumbers;
}
