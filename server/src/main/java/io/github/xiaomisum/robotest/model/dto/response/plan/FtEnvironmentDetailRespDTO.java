package io.github.xiaomisum.robotest.model.dto.response.plan;

import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Data
public class FtEnvironmentDetailRespDTO {

    private UUID id;
    private String name;
    private String description;
    private Boolean isDefault;
    private List<FtEnvironment.EntryUrl> entryUrls;
    private List<AccountInfo> accounts;
    private String dataState;
    private String tips;
    private String presetMode;
    private List<FtEnvironment.PresetAction> initialActions;
    private FtEnvironment.ExecParams execParams;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    @Data
    public static class AccountInfo {
        private String username;
        private String alias;
        private String role;
        private String note;
        /** 只回是否配置密码，永不回显密文或明文 */
        private Boolean passwordSet;
    }
}
