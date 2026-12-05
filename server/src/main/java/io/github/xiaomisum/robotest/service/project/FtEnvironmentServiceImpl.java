package io.github.xiaomisum.robotest.service.project;

import io.github.xiaomisum.robotest.framework.common.ErrorCodeConstants;
import io.github.xiaomisum.robotest.framework.security.ProjectAccessGuard;
import io.github.xiaomisum.robotest.framework.util.SecretCryptoUtil;
import io.github.xiaomisum.robotest.model.dto.request.plan.FtPresetActionDTO;
import io.github.xiaomisum.robotest.model.dto.request.plan.FtEnvironmentSaveReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.FtEnvironmentConnectionTestRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.FtEnvironmentDetailRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.FtEnvironmentListItemRespDTO;
import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import io.github.xiaomisum.robotest.model.entity.plan.FtPresetActions;
import io.github.xiaomisum.robotest.repository.plan.FtEnvironmentMapper;
import io.github.xiaomisum.robotest.repository.plan.FtPresetActionsMapper;
import jakarta.annotation.Resource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import xyz.migoo.framework.common.exception.ServiceExceptionUtil;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class FtEnvironmentServiceImpl implements FtEnvironmentService {

    private static final Set<String> PRESET_MODES = Set.of("inherit", "override", "disabled");

    @Value("${robotest.env.secret-key:}")
    private String base64SecretKey;
    private FtEnvironmentConnectionTester.HttpProbe connectionProbe = FtEnvironmentConnectionTester::httpGet;
    @Resource
    private FtEnvironmentMapper environmentMapper;
    @Resource
    private FtPresetActionsMapper presetActionsMapper;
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
            dto.setEntryCount(env.getEntryUrls() == null ? 0 : env.getEntryUrls().size());
            dto.setAccountCount(env.getAccounts() == null ? 0 : env.getAccounts().size());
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
        List<FtEnvironment.EntryUrl> entryUrls = validateEntryUrls(reqDTO.getEntryUrls());
        List<FtEnvironment.Account> accounts = buildAccountsOnCreate(reqDTO.getAccounts());
        Set<String> entryNames = FtPresetActionValidator.entryNames(entryUrls);
        Set<String> aliases = FtPresetActionValidator.aliases(accounts);
        List<FtEnvironment.PresetAction> actions = "override".equals(presetMode)
                ? presetActionValidator.validate(reqDTO.getInitialActions(), projectId, false, entryNames, aliases)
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
        env.setEntryUrls(entryUrls);
        env.setAccounts(accounts);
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

        List<FtEnvironment.EntryUrl> entryUrls = reqDTO.getEntryUrls() == null
                ? existing.getEntryUrls() : validateEntryUrls(reqDTO.getEntryUrls());
        List<FtEnvironment.Account> accounts = reqDTO.getAccounts() == null
                ? existing.getAccounts() : buildAccountsOnUpdate(reqDTO.getAccounts(), existing.getAccounts());
        Set<String> entryNames = FtPresetActionValidator.entryNames(entryUrls);
        Set<String> aliases = FtPresetActionValidator.aliases(accounts);
        String presetMode = reqDTO.getPresetMode() == null
                ? normalizeMode(existing.getPresetMode()) : normalizeMode(reqDTO.getPresetMode());
        List<FtEnvironment.PresetAction> actions = existing.getInitialActions() == null
                ? List.of() : existing.getInitialActions();
        if ("override".equals(presetMode)) {
            List<FtPresetActionDTO> source = reqDTO.getInitialActions() == null
                    ? toActionDTOs(actions) : reqDTO.getInitialActions();
            actions = presetActionValidator.validate(source, projectId, false, entryNames, aliases);
            if (actions.isEmpty()) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_PRESET_ACTION_INVALID);
            }
        }
        assertReferencesSurvive(projectId, existing, actions, entryNames, aliases);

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
        if (reqDTO.getEntryUrls() != null) {
            update.setEntryUrls(entryUrls);
        }
        if (reqDTO.getAccounts() != null) {
            update.setAccounts(accounts);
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
        return toDetail(mergeForResponse(existing, update));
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

    @Override
    public FtEnvironmentConnectionTestRespDTO testConnection(UUID projectId, UUID userId, UUID id) {
        projectAccessGuard.requireProjectMember(projectId, userId);
        FtEnvironment env = requireEnv(projectId, id);
        return FtEnvironmentConnectionTester.test(env.getEntryUrls(), connectionProbe);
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

    private void assertReferencesSurvive(UUID projectId, FtEnvironment existing,
            List<FtEnvironment.PresetAction> actions, Set<String> entryNames, Set<String> aliases) {
        Set<String> removedEntries = difference(FtPresetActionValidator.entryNames(existing.getEntryUrls()), entryNames);
        Set<String> removedAliases = difference(FtPresetActionValidator.aliases(existing.getAccounts()), aliases);
        if (removedEntries.isEmpty() && removedAliases.isEmpty()) {
            return;
        }
        presetActionValidator.assertNoBrokenReference(actions, removedEntries, removedAliases);
        FtPresetActions projectActions = presetActionsMapper.findByProjectId(projectId);
        if (projectActions != null) {
            presetActionValidator.assertNoBrokenReference(projectActions.getSteps(), removedEntries, removedAliases);
        }
    }

    private Set<String> difference(Set<String> from, Set<String> to) {
        Set<String> result = new HashSet<>(from);
        result.removeAll(to);
        return result;
    }

    private List<FtEnvironment.EntryUrl> validateEntryUrls(List<FtEnvironmentSaveReqDTO.EntryUrlReqDTO> entries) {
        if (entries == null) {
            return List.of();
        }
        Set<String> names = new HashSet<>();
        List<FtEnvironment.EntryUrl> result = new ArrayList<>(entries.size());
        for (FtEnvironmentSaveReqDTO.EntryUrlReqDTO item : entries) {
            if (item == null || item.getName() == null || item.getName().isBlank()
                    || item.getUrl() == null || item.getUrl().isBlank()) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.VALIDATION_FAILED);
            }
            if (!names.add(item.getName())) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_ENV_ENTRY_DUPLICATE);
            }
            try {
                URI uri = URI.create(item.getUrl());
                if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                        || uri.getHost() == null) {
                    throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_ENV_URL_INVALID);
                }
            } catch (IllegalArgumentException e) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_ENV_URL_INVALID);
            }
            FtEnvironment.EntryUrl entry = new FtEnvironment.EntryUrl();
            entry.setName(item.getName());
            entry.setUrl(item.getUrl());
            result.add(entry);
        }
        return result;
    }

    private List<FtEnvironment.Account> buildAccountsOnCreate(List<FtEnvironmentSaveReqDTO.AccountReqDTO> accounts) {
        return mergeAccounts(accounts, List.of());
    }

    private List<FtEnvironment.Account> buildAccountsOnUpdate(List<FtEnvironmentSaveReqDTO.AccountReqDTO> accounts,
            List<FtEnvironment.Account> existing) {
        return mergeAccounts(accounts, existing == null ? List.of() : existing);
    }

    private List<FtEnvironment.Account> mergeAccounts(List<FtEnvironmentSaveReqDTO.AccountReqDTO> accounts,
            List<FtEnvironment.Account> existing) {
        if (accounts == null) {
            return List.of();
        }
        Map<String, FtEnvironment.Account> byAlias = new HashMap<>();
        existing.forEach(account -> byAlias.put(account.getAlias(), account));
        Set<String> aliases = new HashSet<>();
        List<FtEnvironment.Account> result = new ArrayList<>(accounts.size());
        for (FtEnvironmentSaveReqDTO.AccountReqDTO item : accounts) {
            if (item == null || item.getAlias() == null || item.getAlias().isBlank()) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.VALIDATION_FAILED);
            }
            if (!aliases.add(item.getAlias())) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_ENV_ENTRY_DUPLICATE);
            }
            String cipher;
            if (item.getPassword() == null) {
                FtEnvironment.Account old = byAlias.get(item.getAlias());
                if (old == null || old.getPassword() == null || old.getPassword().isBlank()) {
                    throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_ACCOUNT_PASSWORD_REQUIRED);
                }
                cipher = old.getPassword();
            } else if (item.getPassword().isBlank()) {
                throw ServiceExceptionUtil.get(ErrorCodeConstants.FT_ACCOUNT_PASSWORD_REQUIRED);
            } else {
                cipher = encrypt(item.getPassword());
            }
            FtEnvironment.Account account = new FtEnvironment.Account();
            account.setUsername(item.getUsername());
            account.setAlias(item.getAlias());
            account.setPassword(cipher);
            account.setRole(item.getRole());
            account.setNote(item.getNote());
            result.add(account);
        }
        return result;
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
        merged.setEntryUrls(update.getEntryUrls() != null ? update.getEntryUrls() : existing.getEntryUrls());
        merged.setAccounts(update.getAccounts() != null ? update.getAccounts() : existing.getAccounts());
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
        dto.setEntryUrls(env.getEntryUrls());
        dto.setAccounts(env.getAccounts() == null ? List.of() : env.getAccounts().stream().map(account -> {
            FtEnvironmentDetailRespDTO.AccountInfo info = new FtEnvironmentDetailRespDTO.AccountInfo();
            info.setUsername(account.getUsername());
            info.setAlias(account.getAlias());
            info.setRole(account.getRole());
            info.setNote(account.getNote());
            info.setPasswordSet(account.getPassword() != null && !account.getPassword().isBlank());
            return info;
        }).toList());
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
