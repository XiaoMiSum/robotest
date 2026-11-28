package io.github.xiaomisum.robotest.model.dto.response.plan;

import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
public class FtPresetActionsRespDTO {

    private List<FtEnvironment.PresetAction> steps;
    private LocalDateTime updatedAt;
}
