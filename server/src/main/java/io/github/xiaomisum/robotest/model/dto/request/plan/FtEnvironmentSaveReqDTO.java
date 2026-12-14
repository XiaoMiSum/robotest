package io.github.xiaomisum.robotest.model.dto.request.plan;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonSetter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.List;

/** 未传字段表示不修改（更新）/使用默认值（创建）；entryUrl 传空串表示清除入口 */
@Data
public class FtEnvironmentSaveReqDTO {

    @NotBlank(message = "环境名称不能为空")
    private String name;

    private String description;
    private Boolean isDefault;
    private String entryUrl;

    @Valid
    private AccountReqDTO account;

    /**
     * 区分「未传 account」与「显式传 null 清除账号」；partial update 仅靠字段值无法表达。
     */
    @JsonIgnore
    private Boolean accountPresent;

    @JsonSetter("account")
    public void setAccount(AccountReqDTO account) {
        this.account = account;
        this.accountPresent = Boolean.TRUE;
    }

    @JsonIgnore
    public Boolean getAccountPresent() {
        return accountPresent;
    }

    private String dataState;
    private String tips;
    private String presetMode;

    @Valid
    private List<FtPresetActionDTO> initialActions;

    @Valid
    private ExecParamsReqDTO execParams;

    @Data
    public static class AccountReqDTO {
        @NotBlank(message = "账号用户名不能为空")
        private String username;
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
