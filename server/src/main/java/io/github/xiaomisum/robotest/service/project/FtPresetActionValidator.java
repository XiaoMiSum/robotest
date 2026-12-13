package io.github.xiaomisum.robotest.service.project;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.model.dto.request.plan.FtPresetActionDTO;
import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import io.github.xiaomisum.robotest.repository.plan.FtEnvironmentMapper;
import jakarta.annotation.Resource;
import org.springframework.stereotype.Component;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 预置动作结构与引用校验（详设 4.4，环境级与项目级共用同一口径） */
@Component
public class FtPresetActionValidator {

    private static final Set<String> ALLOWED_ACTIONS = Set.of(
            "navigate", "click", "fill", "press", "select", "wait", "find_text");
    private static final int MAX_STEPS = 20;

    @Resource
    private FtEnvironmentMapper environmentMapper;

    public List<FtEnvironment.PresetAction> validate(List<FtPresetActionDTO> actions, UUID projectId,
            boolean projectLevel, Set<String> entryNames, Set<String> aliases) {
        if (actions == null || actions.isEmpty()) {
            return List.of();
        }
        if (actions.size() > MAX_STEPS) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_PRESET_ACTION_INVALID);
        }
        Set<String> validEntries = projectLevel ? projectEntryNames(projectId) : nullToEmpty(entryNames);
        Set<String> validAliases = projectLevel ? projectAliases(projectId) : nullToEmpty(aliases);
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
            requireResolvable(params.get("entryName"), validEntries);
            requireResolvable(params.get("credentialAlias"), validAliases);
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

    /** 删除 / 重命名入口或账号前调用：被任一预置动作引用即拒绝 */
    public void assertNoBrokenReference(List<FtEnvironment.PresetAction> actions,
            Set<String> removedEntryNames, Set<String> removedAliases) {
        if (actions == null || (removedEntryNames.isEmpty() && removedAliases.isEmpty())) {
            return;
        }
        for (FtEnvironment.PresetAction action : actions) {
            if (action == null || action.getParams() == null) {
                continue;
            }
            Object entryName = action.getParams().get("entryName");
            Object alias = action.getParams().get("credentialAlias");
            if ((entryName instanceof String name && removedEntryNames.contains(name))
                    || (alias instanceof String value && removedAliases.contains(value))) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_ENV_ENTRY_REFERENCED);
            }
        }
    }

    public static Set<String> entryNames(List<FtEnvironment.EntryUrl> entries) {
        Set<String> names = new HashSet<>();
        if (entries != null) {
            entries.stream().map(FtEnvironment.EntryUrl::getName).filter(name -> name != null && !name.isBlank())
                    .forEach(names::add);
        }
        return names;
    }

    public static Set<String> aliases(List<FtEnvironment.Account> accounts) {
        Set<String> names = new HashSet<>();
        if (accounts != null) {
            accounts.stream().map(FtEnvironment.Account::getAlias).filter(alias -> alias != null && !alias.isBlank())
                    .forEach(names::add);
        }
        return names;
    }

    private void requireResolvable(Object reference, Set<String> available) {
        if (reference instanceof String value && !value.isBlank() && !available.contains(value)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_PRESET_REFERENCE_UNRESOLVED);
        }
    }

    private Set<String> projectEntryNames(UUID projectId) {
        Set<String> names = new HashSet<>();
        for (FtEnvironment env : environmentMapper.listByProject(projectId)) {
            names.addAll(entryNames(env.getEntryUrls()));
        }
        return names;
    }

    private Set<String> projectAliases(UUID projectId) {
        Set<String> names = new HashSet<>();
        for (FtEnvironment env : environmentMapper.listByProject(projectId)) {
            names.addAll(aliases(env.getAccounts()));
        }
        return names;
    }

    private Set<String> nullToEmpty(Set<String> values) {
        return values == null ? Set.of() : values;
    }
}
