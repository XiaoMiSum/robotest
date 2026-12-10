package io.github.xiaomisum.robotest.model.dto.request.file;

import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

/**
 * 分片上传完成请求（文件管理详设 4.4）：uploadId 由服务端按 fileId 读取，客户端只提交分片列表。
 */
@Data
public class FileMultipartCompleteReqDTO {

    @NotEmpty(message = "分片列表不能为空")
    private List<Part> parts;

    @Data
    public static class Part {
        private int partNumber;
        private String etag;
    }
}
