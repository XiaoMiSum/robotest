package io.github.xiaomisum.robotest.model.dto.request.plan;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.List;

/** 未传字段表示不修改（更新）/使用默认值（创建）；entryUrls、accounts 传入时整体替换 */
@Data
public class FtEnvironmentSaveReqDTO {

    @NotBlank(message = "环境名称不能为空")
    private String name;

    private String description;
    private Boolean isDefault;

    @Valid
    private List<EntryUrlReqDTO> entryUrls;

    @Valid
    private List<AccountReqDTO> accounts;

    private String dataState;
    private String tips;
    private String presetMode;

    @Valid
    private List<FtPresetActionDTO> initialActions;

    @Valid
    private ExecParamsReqDTO execParams;

    @Data
    public static class EntryUrlReqDTO {
        @NotBlank(message = "入口名称不能为空")
        private String name;
        @NotBlank(message = "入口 URL 不能为空")
        private String url;
    }

    @Data
    public static class AccountReqDTO {
        private String username;
        @NotBlank(message = "账号别名不能为空")
        private String alias;
        /** 创建必填；更新时不传沿用原密文，传空串视为非法 */
        private String password;
        private String role;
        private String note;
    }

    @Data
    public static class ExecParamsReqDTO {
        @Valid
        private ViewportReqDTO viewport;
        private Integer actionTimeoutMs;
        private Boolean allowEvaluate;
        private Boolean readOnly;
    }

    @Data
    public static class ViewportReqDTO {
        private Integer width;
        private Integer height;
    }
}
