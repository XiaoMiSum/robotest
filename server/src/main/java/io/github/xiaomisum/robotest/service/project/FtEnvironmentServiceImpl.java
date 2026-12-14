package io.github.xiaomisum.robotest.service.project;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.security.ProjectAccessGuard;
import io.github.xiaomisum.robotest.framework.util.SecretCryptoUtil;
import io.github.xiaomisum.robotest.model.dto.request.plan.FtPresetActionDTO;
import io.github.xiaomisum.robotest.model.dto.request.plan.FtEnvironmentSaveReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.FtEnvironmentDetailRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.FtEnvironmentListItemRespDTO;
import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import io.github.xiaomisum.robotest.repository.plan.FtEnvironmentMapper;
import jakarta.annotation.Resource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;
import xyz.migoo.framework.mybatis.core.LambdaUpdateWrapperX;

import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
public class FtEnvironmentServiceImpl implements FtEnvironmentService {

    private static final Set<String> PRESET_MODES = Set.of("inherit", "override", "disabled");

    @Value("${robotest.env.secret-key:}")
    private String base64SecretKey;
    @Resource
    private FtEnvironmentMapper environmentMapper;
    @Resource
    private FtPresetActionValidator presetActionValidator;
    @Resource
    private ProjectAccessGuard projectAccessGuard;

    @Override
    public List<FtEnvironmentListItemRespDTO> list(UUID projectId, UUID userId) {
        projectAccessGuard.requireProjectMember(projectId, userId);
        return environmentMapper.listByProject(projectId).stream().map(env -> {
            FtEnvironmentListItemRespDTO dto = new FtEnvironmentListItemRespDTO();
            dto.setId(env.getId());
            dto.setName(env.getName());
            dto.setIsDefault(env.getIsDefault());
            dto.setDescription(env.getDescription());
            dto.setHasEntry(env.getEntryUrl() != null && !env.getEntryUrl().isBlank());
            dto.setHasAccount(env.getAccount() != null);
            dto.setPresetMode(env.getPresetMode());
            dto.setUpdatedAt(env.getUpdatedAt());
            return dto;
        }).toList();
    }

    @Override
    public FtEnvironmentDetailRespDTO get(UUID projectId, UUID userId, UUID id) {
        projectAccessGuard.requireProjectMember(projectId, userId);
        return toDetail(requireEnv(projectId, id));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public FtEnvironmentDetailRespDTO create(UUID projectId, UUID userId, FtEnvironmentSaveReqDTO reqDTO) {
        projectAccessGuard.requireProjectMember(projectId, userId);
        assertNameUnique(projectId, reqDTO.getName(), null);
        String presetMode = normalizeMode(reqDTO.getPresetMode());
        String entryUrl = normalizeEntryUrl(reqDTO.getEntryUrl());
        FtEnvironment.Account account = buildAccount(reqDTO.getAccount(), null);
        List<FtEnvironment.PresetAction> actions = "override".equals(presetMode)
                ? presetActionValidator.validate(reqDTO.getInitialActions())
                : List.of();
        if ("override".equals(presetMode) && actions.isEmpty()) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_PRESET_ACTION_INVALID);
        }

        FtEnvironment env = new FtEnvironment();
        env.setId(UUID.randomUUID());
        env.setProjectId(projectId);
        env.setName(reqDTO.getName());
        env.setDescription(reqDTO.getDescription());
        env.setIsDefault(Boolean.TRUE.equals(reqDTO.getIsDefault()));
        env.setEntryUrl(entryUrl);
        env.setAccount(account);
        env.setDataState(reqDTO.getDataState());
        env.setTips(reqDTO.getTips());
        env.setPresetMode(presetMode);
        env.setInitialActions(actions);
        env.setExecParams(normalizeExecParams(reqDTO.getExecParams()));
        if (Boolean.TRUE.equals(env.getIsDefault())) {
            environmentMapper.clearDefaultByProjectId(projectId);
        }
        environmentMapper.insert(env);
        return toDetail(env);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public FtEnvironmentDetailRespDTO update(UUID projectId, UUID userId, UUID id, FtEnvironmentSaveReqDTO reqDTO) {
        projectAccessGuard.requireProjectMember(projectId, userId);
        FtEnvironment existing = requireEnv(projectId, id);
        assertNameUnique(projectId, reqDTO.getName(), id);

        boolean entryUrlChanged = reqDTO.getEntryUrl() != null;
        String entryUrl = entryUrlChanged ? normalizeEntryUrl(reqDTO.getEntryUrl()) : existing.getEntryUrl();
        boolean accountChanged = Boolean.TRUE.equals(reqDTO.getAccountPresent());
        FtEnvironment.Account account = accountChanged
                ? buildAccount(reqDTO.getAccount(), existing.getAccount())
                : existing.getAccount();

        String presetMode = reqDTO.getPresetMode() == null
                ? normalizeMode(existing.getPresetMode()) : normalizeMode(reqDTO.getPresetMode());
        List<FtEnvironment.PresetAction> actions = existing.getInitialActions() == null
                ? List.of() : existing.getInitialActions();
        if ("override".equals(presetMode)) {
            List<FtPresetActionDTO> source = reqDTO.getInitialActions() == null
                    ? toActionDTOs(actions) : reqDTO.getInitialActions();
            actions = presetActionValidator.validate(source);
            if (actions.isEmpty()) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_PRESET_ACTION_INVALID);
            }
        }

        FtEnvironment update = new FtEnvironment();
        update.setId(id);
        if (reqDTO.getName() != null) {
            update.setName(reqDTO.getName());
        }
        if (reqDTO.getDescription() != null) {
            update.setDescription(reqDTO.getDescription());
        }
        if (reqDTO.getIsDefault() != null) {
            update.setIsDefault(reqDTO.getIsDefault());
            if (Boolean.TRUE.equals(reqDTO.getIsDefault())) {
                environmentMapper.clearDefaultByProjectId(projectId);
            }
        }
        if (entryUrlChanged && entryUrl != null) {
            update.setEntryUrl(entryUrl);
        }
        if (accountChanged && account != null) {
            update.setAccount(account);
        }
        if (reqDTO.getDataState() != null) {
            update.setDataState(reqDTO.getDataState());
        }
        if (reqDTO.getTips() != null) {
            update.setTips(reqDTO.getTips());
        }
        if (reqDTO.getPresetMode() != null) {
            update.setPresetMode(presetMode);
        }
        if (reqDTO.getInitialActions() != null && "override".equals(presetMode)) {
            update.setInitialActions(actions);
        }
        if (reqDTO.getExecParams() != null) {
            update.setExecParams(normalizeExecParams(reqDTO.getExecParams()));
        }
        environmentMapper.updateById(update);
        // updateById 会忽略 null，清除入口 / 账号必须走 wrapper 显式置空（C11）
        if (entryUrlChanged && entryUrl == null) {
            clearColumn(id, FtEnvironment::getEntryUrl);
        }
        if (accountChanged && account == null) {
            clearColumn(id, FtEnvironment::getAccount);
        }

        FtEnvironment merged = mergeForResponse(existing, update);
        if (entryUrlChanged) {
            merged.setEntryUrl(entryUrl);
        }
        if (accountChanged) {
            merged.setAccount(account);
        }
        return toDetail(merged);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void delete(UUID projectId, UUID userId, UUID id) {
        projectAccessGuard.requireProjectMember(projectId, userId);
        requireEnv(projectId, id);
        environmentMapper.deleteById(id);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void setDefault(UUID projectId, UUID userId, UUID id) {
        projectAccessGuard.requireProjectMember(projectId, userId);
        requireEnv(projectId, id);
        environmentMapper.clearDefaultByProjectId(projectId);
        FtEnvironment update = new FtEnvironment();
        update.setId(id);
        update.setIsDefault(true);
        environmentMapper.updateById(update);
    }

    private void clearColumn(UUID id, com.baomidou.mybatisplus.core.toolkit.support.SFunction<FtEnvironment, ?> column) {
        environmentMapper.update(null, new LambdaUpdateWrapperX<FtEnvironment>()
                .eq(FtEnvironment::getId, id)
                .set(column, null));
    }

    private FtEnvironment requireEnv(UUID projectId, UUID id) {
        FtEnvironment env = environmentMapper.findByProjectIdAndId(projectId, id);
        if (env == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_ENV_NOT_FOUND);
        }
        return env;
    }

    private void assertNameUnique(UUID projectId, String name, UUID excludeId) {
        if (environmentMapper.existsByProjectIdAndNameIgnoreCase(projectId, name, excludeId)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_ENV_NAME_EXISTS);
        }
    }

    private String normalizeEntryUrl(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty()) {
            return null;
        }
        try {
            URI uri = URI.create(value);
            if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_ENV_URL_INVALID);
            }
        } catch (IllegalArgumentException e) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_ENV_URL_INVALID);
        }
        return value;
    }

    /**
     * @param existing 更新时的既有账号，用于保留未修改的密码密文；创建时传 null
     */
    private FtEnvironment.Account buildAccount(FtEnvironmentSaveReqDTO.AccountReqDTO item,
            FtEnvironment.Account existing) {
        if (item == null) {
            return null;
        }
        if (item.getUsername() == null || item.getUsername().isBlank()) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.VALIDATION_FAILED);
        }
        String cipher;
        if (item.getPassword() == null) {
            if (existing == null || existing.getPassword() == null || existing.getPassword().isBlank()) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_ACCOUNT_PASSWORD_REQUIRED);
            }
            cipher = existing.getPassword();
        } else if (item.getPassword().isBlank()) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_ACCOUNT_PASSWORD_REQUIRED);
        } else {
            cipher = encrypt(item.getPassword());
        }
        FtEnvironment.Account account = new FtEnvironment.Account();
        account.setUsername(item.getUsername().trim());
        account.setPassword(cipher);
        account.setRole(item.getRole());
        account.setNote(item.getNote());
        return account;
    }

    private String encrypt(String plain) {
        byte[] key = SecretCryptoUtil.parseKey(base64SecretKey);
        if (key == null) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.VALIDATION_FAILED, "未配置业务加密密钥，无法保存环境账号密码");
        }
        try {
            return SecretCryptoUtil.encrypt(key, plain);
        } catch (IllegalStateException e) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.VALIDATION_FAILED, "账号密码加密失败");
        }
    }

    private String normalizeMode(String mode) {
        if (mode == null || mode.isBlank()) {
            return "inherit";
        }
        String normalized = mode.toLowerCase();
        if (!PRESET_MODES.contains(normalized)) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_PRESET_ACTION_INVALID);
        }
        return normalized;
    }

    private FtEnvironment.ExecParams normalizeExecParams(FtEnvironmentSaveReqDTO.ExecParamsReqDTO params) {
        FtEnvironment.ExecParams result = new FtEnvironment.ExecParams();
        FtEnvironment.Viewport viewport = new FtEnvironment.Viewport();
        if (params == null || params.getViewport() == null) {
            viewport.setWidth(1440);
            viewport.setHeight(900);
        } else {
            viewport.setWidth(positive(params.getViewport().getWidth(), 1440));
            viewport.setHeight(positive(params.getViewport().getHeight(), 900));
        }
        result.setViewport(viewport);
        result.setActionTimeoutMs(params == null ? 10000 : positive(params.getActionTimeoutMs(), 10000));
        boolean readOnly = params != null && Boolean.TRUE.equals(params.getReadOnly());
        result.setReadOnly(readOnly);
        result.setAllowEvaluate(!readOnly && params != null && Boolean.TRUE.equals(params.getAllowEvaluate()));
        return result;
    }

    private Integer positive(Integer value, int fallback) {
        if (value == null) {
            return fallback;
        }
        if (value <= 0) {
            throw ServiceExceptionUtil.get(ErrorCodeConstants.VALIDATION_FAILED);
        }
        return value;
    }

    private List<FtPresetActionDTO> toActionDTOs(List<FtEnvironment.PresetAction> actions) {
        if (actions == null) {
            return List.of();
        }
        return actions.stream().map(action -> {
            FtPresetActionDTO dto = new FtPresetActionDTO();
            dto.setAction(action.getAction());
            dto.setParams(action.getParams());
            return dto;
        }).toList();
    }

    private FtEnvironment mergeForResponse(FtEnvironment existing, FtEnvironment update) {
        FtEnvironment merged = new FtEnvironment();
        merged.setId(existing.getId());
        merged.setName(update.getName() != null ? update.getName() : existing.getName());
        merged.setDescription(update.getDescription() != null ? update.getDescription() : existing.getDescription());
        merged.setIsDefault(update.getIsDefault() != null ? update.getIsDefault() : existing.getIsDefault());
        merged.setEntryUrl(update.getEntryUrl() != null ? update.getEntryUrl() : existing.getEntryUrl());
        merged.setAccount(update.getAccount() != null ? update.getAccount() : existing.getAccount());
        merged.setDataState(update.getDataState() != null ? update.getDataState() : existing.getDataState());
        merged.setTips(update.getTips() != null ? update.getTips() : existing.getTips());
        merged.setPresetMode(update.getPresetMode() != null ? update.getPresetMode() : existing.getPresetMode());
        merged.setInitialActions(update.getInitialActions() != null
                ? update.getInitialActions() : existing.getInitialActions());
        merged.setExecParams(update.getExecParams() != null ? update.getExecParams() : existing.getExecParams());
        merged.setCreatedAt(existing.getCreatedAt());
        merged.setUpdatedAt(existing.getUpdatedAt());
        return merged;
    }

    private FtEnvironmentDetailRespDTO toDetail(FtEnvironment env) {
        FtEnvironmentDetailRespDTO dto = new FtEnvironmentDetailRespDTO();
        dto.setId(env.getId());
        dto.setName(env.getName());
        dto.setDescription(env.getDescription());
        dto.setIsDefault(env.getIsDefault());
        dto.setEntryUrl(env.getEntryUrl());
        if (env.getAccount() != null) {
            FtEnvironmentDetailRespDTO.AccountInfo info = new FtEnvironmentDetailRespDTO.AccountInfo();
            info.setUsername(env.getAccount().getUsername());
            info.setRole(env.getAccount().getRole());
            info.setNote(env.getAccount().getNote());
            info.setPasswordSet(env.getAccount().getPassword() != null && !env.getAccount().getPassword().isBlank());
            dto.setAccount(info);
        }
        dto.setDataState(env.getDataState());
        dto.setTips(env.getTips());
        dto.setPresetMode(env.getPresetMode());
        dto.setInitialActions(env.getInitialActions());
        dto.setExecParams(env.getExecParams());
        dto.setCreatedAt(env.getCreatedAt());
        dto.setUpdatedAt(env.getUpdatedAt());
        return dto;
    }
}
