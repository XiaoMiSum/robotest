package io.github.xiaomisum.robotest.model.convert;

import io.github.xiaomisum.robotest.model.dto.request.plan.TestPlanCreateReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.TestPlanDetailRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.TestPlanSnapshotNodeRespDTO;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlan;
import io.github.xiaomisum.robotest.model.entity.plan.TestPlanNodeSnapshot;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(componentModel = "spring")
public interface TestPlanConvertMapper {

    @Mapping(target = "environment", ignore = true)
    @Mapping(target = "executor", ignore = true)
    @Mapping(target = "requirements", ignore = true)
    TestPlanDetailRespDTO toDetailDTO(TestPlan plan);

    @Mapping(target = "children", ignore = true)
    TestPlanSnapshotNodeRespDTO toSnapshotNodeDTO(TestPlanNodeSnapshot snapshot);

    @Mapping(target = "id", ignore = true)
    @Mapping(target = "projectId", ignore = true)
    @Mapping(target = "environment", ignore = true)
    @Mapping(target = "status", ignore = true)
    @Mapping(target = "createdAt", ignore = true)
    @Mapping(target = "updatedAt", ignore = true)
    @Mapping(target = "isDeleted", ignore = true)
    TestPlan toEntity(TestPlanCreateReqDTO dto);
}
