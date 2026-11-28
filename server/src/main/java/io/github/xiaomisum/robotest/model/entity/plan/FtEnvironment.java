package io.github.xiaomisum.robotest.model.entity.plan;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.Jackson3TypeHandler;
import lombok.Data;
import lombok.EqualsAndHashCode;
import xyz.migoo.framework.mybatis.core.dataobject.BaseUuidDO;
import xyz.migoo.framework.mybatis.core.handler.UUIDTypeHandler;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@Data
@EqualsAndHashCode(callSuper = true)
@TableName(value = "ft_environment", autoResultMap = true)
public class FtEnvironment extends BaseUuidDO<FtEnvironment> {

    @TableField(typeHandler = UUIDTypeHandler.class)
    private UUID projectId;
    private String name;
    private String description;
    private Boolean isDefault;
    @TableField(typeHandler = Jackson3TypeHandler.class)
    private List<EntryUrl> entryUrls;
    @TableField(typeHandler = Jackson3TypeHandler.class)
    private List<Account> accounts;
    private String dataState;
    private String tips;
    private String presetMode;
    @TableField(typeHandler = Jackson3TypeHandler.class)
    private List<PresetAction> initialActions;
    @TableField(typeHandler = Jackson3TypeHandler.class)
    private ExecParams execParams;

    @Data
    public static class EntryUrl {
        private String name;
        private String url;
    }

    @Data
    public static class Account {
        private String username;
        private String alias;
        /** AES-256-GCM 密文，接口永不回显 */
        private String password;
        private String role;
        private String note;
    }

    @Data
    public static class PresetAction {
        private String action;
        private Map<String, Object> params;
    }

    @Data
    public static class ExecParams {
        private Viewport viewport;
        private Integer actionTimeoutMs;
        private Boolean allowEvaluate;
        private Boolean readOnly;
    }

    @Data
    public static class Viewport {
        private Integer width;
        private Integer height;
    }
}
