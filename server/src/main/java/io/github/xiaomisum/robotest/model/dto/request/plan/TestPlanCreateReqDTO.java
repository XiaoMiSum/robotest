package io.github.xiaomisum.robotest.model.dto.request.plan;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Data
public class TestPlanCreateReqDTO {

    @NotBlank(message = "计划名称不能为空")
    private String name;

    private String description;

    private UUID executorId;

    private LocalDateTime startTime;

    private LocalDateTime endTime;

    /** 新绑定环境，可空；历史自由文本 environment 不再接收写入 */
    private UUID environmentId;

    /** 关联需求；与 selectedNodes 均可为空，均由服务端合并为最终用例集合 */
    private List<UUID> requirementIds;

    private List<SelectedNode> selectedNodes;

    @Data
    public static class SelectedNode {

        private UUID documentId;

        @NotEmpty(message = "请选择用例")
        private List<UUID> caseIds;
    }
}
