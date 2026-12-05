package io.github.xiaomisum.robotest.model.dto.response.plan;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/** 环境连接测试结果（详细设计 3.5.1）：逐入口只读探测，任一失败仅影响本次结果 */
@Data
public class FtEnvironmentConnectionTestRespDTO {

    private Boolean success;
    private Integer total;
    private Integer reachable;
    private Long durationMs;
    private List<Item> items = new ArrayList<>();

    @Data
    public static class Item {
        private String name;
        private String url;
        private Boolean success;
        private Integer statusCode;
        private Long durationMs;
        private String message;
    }
}
