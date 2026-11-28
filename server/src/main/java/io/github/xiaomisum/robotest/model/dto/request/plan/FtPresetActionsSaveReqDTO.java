package io.github.xiaomisum.robotest.model.dto.request.plan;

import jakarta.validation.Valid;
import lombok.Data;

import java.util.List;

@Data
public class FtPresetActionsSaveReqDTO {

    @Valid
    private List<FtPresetActionDTO> steps;
}
