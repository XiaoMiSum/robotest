package io.github.xiaomisum.robotest.model.dto.response.plan;

import lombok.Data;

import java.time.LocalDateTime;
import java.util.UUID;

@Data
public class FtEnvironmentListItemRespDTO {

    private UUID id;
    private String name;
    private Boolean isDefault;
    private String description;
    private Integer entryCount;
    private Integer accountCount;
    private String presetMode;
    private LocalDateTime updatedAt;
}
