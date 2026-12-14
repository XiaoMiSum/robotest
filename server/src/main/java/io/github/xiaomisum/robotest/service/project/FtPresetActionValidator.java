package io.github.xiaomisum.robotest.service.project;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.model.dto.request.plan.FtPresetActionDTO;
import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import org.springframework.stereotype.Component;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 预置动作结构校验（详设 4.4，环境级与项目级共用同一口径）；入口/账号在解析时自动绑定，不再做引用校验 */
@Component
public class FtPresetActionValidator {

    private static final Set<String> ALLOWED_ACTIONS = Set.of(
            "navigate", "click", "fill", "press", "select", "wait", "find_text");
    private static final int MAX_STEPS = 20;

    public List<FtEnvironment.PresetAction> validate(List<FtPresetActionDTO> actions) {
        if (actions == null || actions.isEmpty()) {
            return List.of();
        }
        if (actions.size() > MAX_STEPS) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_PRESET_ACTION_INVALID);
        }
        List<FtEnvironment.PresetAction> result = new ArrayList<>(actions.size());
        for (FtPresetActionDTO item : actions) {
            if (item == null || item.getAction() == null || !ALLOWED_ACTIONS.contains(item.getAction())) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_PRESET_ACTION_INVALID);
            }
            FtEnvironment.PresetAction action = new FtEnvironment.PresetAction();
            action.setAction(item.getAction());
            Map<String, Object> params = item.getParams() == null ? new HashMap<>() : new HashMap<>(item.getParams());
            if ("select".equals(item.getAction()) && !hasSelectParams(params)) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_PRESET_ACTION_INVALID);
            }
            action.setParams(params);
            result.add(action);
        }
        return result;
    }

    public static boolean hasSelectParams(Map<String, Object> params) {
        return params != null && hintOf(params) != null
                && params.get("value") instanceof String value && !value.isBlank();
    }

    /** 编辑器新结构 hintType/hintValue 优先，历史数据回退 hint（详设 4.4） */
    public static String hintOf(Map<String, Object> params) {
        if (params == null) {
            return null;
        }
        if (params.get("hintValue") instanceof String value && !value.isBlank()) {
            String type = "placeholder".equals(params.get("hintType")) ? "placeholder" : "text";
            return type + "=" + value;
        }
        return params.get("hint") instanceof String hint && !hint.isBlank() ? hint : null;
    }

    /** find_text 使用原始文本，不附加定位前缀 */
    public static String rawTextOf(Map<String, Object> params) {
        if (params == null) {
            return null;
        }
        if (params.get("hintValue") instanceof String value && !value.isBlank()) {
            return value;
        }
        if (params.get("hint") instanceof String hint && !hint.isBlank()) {
            return hint;
        }
        return params.get("value") instanceof String value && !value.isBlank() ? value : null;
    }
}
