package io.github.xiaomisum.robotest.service.project;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import io.github.xiaomisum.robotest.framework.security.ProjectAccessGuard;
import io.github.xiaomisum.robotest.framework.util.SecretCryptoUtil;
import io.github.xiaomisum.robotest.model.dto.request.plan.FtEnvironmentSaveReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.FtEnvironmentDetailRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.FtEnvironmentListItemRespDTO;
import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import io.github.xiaomisum.robotest.repository.plan.FtEnvironmentMapper;
import io.github.xiaomisum.robotest.repository.plan.FtPresetActionsMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.InOrder;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import xyz.migoo.framework.common.exception.ServiceException;
import xyz.migoo.framework.mybatis.core.handler.UUIDTypeHandler;

import java.lang.reflect.Field;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class FtEnvironmentServiceImplTest {

    @Mock
    private FtEnvironmentMapper environmentMapper;
    @Mock
    private FtPresetActionsMapper presetActionsMapper;
    @Mock
    private FtPresetActionValidator presetActionValidator;
    @Mock
    private ProjectAccessGuard projectAccessGuard;
    @InjectMocks
    private FtEnvironmentServiceImpl service;

    private UUID projectId;
    private UUID envId;

    @BeforeAll
    static void initTableInfo() {
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.getTypeHandlerRegistry().register(UUID.class, UUIDTypeHandler.class);
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(configuration, FtEnvironment.class.getName()), FtEnvironment.class);
    }

    @BeforeEach
    void setUp() {
        projectId = UUID.randomUUID();
        envId = UUID.randomUUID();
        ReflectionTestUtils.setField(service, "base64SecretKey",
                Base64.getEncoder().encodeToString(SecretCryptoUtil.parseKey(
                        Base64.getEncoder().encodeToString(new byte[32]))));
    }

    @Test
    void create_encryptsPasswordAndNeverExposesIt() throws Exception {
        FtEnvironmentSaveReqDTO reqDTO = environmentRequest("staging", "plain-secret");
        FtEnvironmentDetailRespDTO result = service.create(projectId, UUID.randomUUID(), reqDTO);

        ArgumentCaptor<FtEnvironment> captor = ArgumentCaptor.forClass(FtEnvironment.class);
        verify(environmentMapper).insert(captor.capture());
        FtEnvironment stored = captor.getValue();
        assertEquals("https://staging.example.com", stored.getEntryUrl());
        assertNotEquals("plain-secret", stored.getAccount().getPassword());
        assertNotNull(SecretCryptoUtil.decrypt(new byte[32], stored.getAccount().getPassword()));

        assertEquals("admin", result.getAccount().getUsername());
        assertTrue(result.getAccount().getPasswordSet());
        for (Field field : FtEnvironmentDetailRespDTO.AccountInfo.class.getDeclaredFields()) {
            assertFalse("password".equals(field.getName()), "响应 DTO 不得包含 password 字段");
        }
        assertEquals(1440, result.getExecParams().getViewport().getWidth());
        assertFalse(result.getExecParams().getAllowEvaluate());
    }

    @Test
    void create_duplicateNameRejected() {
        when(environmentMapper.existsByProjectIdAndNameIgnoreCase(projectId, "staging", null)).thenReturn(true);
        assertThrows(ServiceException.class,
                () -> service.create(projectId, UUID.randomUUID(), environmentRequest("staging", "secret")));
        verify(environmentMapper, never()).insert(any(FtEnvironment.class));
    }

    @Test
    void create_missingPasswordRejected() {
        assertThrows(ServiceException.class,
                () -> service.create(projectId, UUID.randomUUID(), environmentRequest("staging", null)));
    }

    @Test
    void create_invalidEntryUrlRejected() {
        FtEnvironmentSaveReqDTO reqDTO = environmentRequest("staging", "secret");
        reqDTO.setEntryUrl("ftp://staging.example.com");
        assertThrows(ServiceException.class,
                () -> service.create(projectId, UUID.randomUUID(), reqDTO));
        verify(environmentMapper, never()).insert(any(FtEnvironment.class));
    }

    @Test
    void create_withoutEntryAndAccountAllowed() {
        FtEnvironmentSaveReqDTO reqDTO = new FtEnvironmentSaveReqDTO();
        reqDTO.setName("empty");
        service.create(projectId, UUID.randomUUID(), reqDTO);

        ArgumentCaptor<FtEnvironment> captor = ArgumentCaptor.forClass(FtEnvironment.class);
        verify(environmentMapper).insert(captor.capture());
        assertNull(captor.getValue().getEntryUrl());
        assertNull(captor.getValue().getAccount());
    }

    @Test
    void update_partialLeavesUnspecifiedFieldsUntouched() {
        when(environmentMapper.findByProjectIdAndId(projectId, envId)).thenReturn(existing("staging", "cipher"));
        FtEnvironmentSaveReqDTO reqDTO = new FtEnvironmentSaveReqDTO();
        reqDTO.setName("staging");
        reqDTO.setDescription("新描述");

        service.update(projectId, UUID.randomUUID(), envId, reqDTO);

        ArgumentCaptor<FtEnvironment> captor = ArgumentCaptor.forClass(FtEnvironment.class);
        verify(environmentMapper).updateById(captor.capture());
        FtEnvironment update = captor.getValue();
        assertEquals("新描述", update.getDescription());
        assertNull(update.getEntryUrl());
        assertNull(update.getAccount());
        assertNull(update.getIsDefault());
        verify(environmentMapper, never()).update(isNull(), any());
    }

    @Test
    void update_blankPasswordRejectedAndOmittedPasswordKeepsCipher() {
        when(environmentMapper.findByProjectIdAndId(projectId, envId)).thenReturn(existing("staging", "old-cipher"));
        FtEnvironmentSaveReqDTO blank = new FtEnvironmentSaveReqDTO();
        blank.setName("staging");
        blank.setAccount(account(""));
        assertThrows(ServiceException.class, () -> service.update(projectId, UUID.randomUUID(), envId, blank));

        FtEnvironmentSaveReqDTO omitted = new FtEnvironmentSaveReqDTO();
        omitted.setName("staging");
        omitted.setAccount(account(null));
        service.update(projectId, UUID.randomUUID(), envId, omitted);

        ArgumentCaptor<FtEnvironment> captor = ArgumentCaptor.forClass(FtEnvironment.class);
        verify(environmentMapper).updateById(captor.capture());
        assertEquals("old-cipher", captor.getValue().getAccount().getPassword());
    }

    @Test
    void update_blankEntryUrlClearsColumnWithWrapper() {
        when(environmentMapper.findByProjectIdAndId(projectId, envId)).thenReturn(existing("staging", "cipher"));
        FtEnvironmentSaveReqDTO reqDTO = new FtEnvironmentSaveReqDTO();
        reqDTO.setName("staging");
        reqDTO.setEntryUrl("  ");

        FtEnvironmentDetailRespDTO result = service.update(projectId, UUID.randomUUID(), envId, reqDTO);

        assertNull(result.getEntryUrl());
        verify(environmentMapper).update(isNull(), any());
    }

    @Test
    void update_nullAccountClearsColumnWithWrapper() {
        when(environmentMapper.findByProjectIdAndId(projectId, envId)).thenReturn(existing("staging", "cipher"));
        FtEnvironmentSaveReqDTO reqDTO = new FtEnvironmentSaveReqDTO();
        reqDTO.setName("staging");
        reqDTO.setAccount(null);

        FtEnvironmentDetailRespDTO result = service.update(projectId, UUID.randomUUID(), envId, reqDTO);

        assertNull(result.getAccount());
        verify(environmentMapper).update(isNull(), any());
    }

    @Test
    void update_changedAccountReencryptsPassword() {
        when(environmentMapper.findByProjectIdAndId(projectId, envId)).thenReturn(existing("staging", "cipher"));
        FtEnvironmentSaveReqDTO reqDTO = new FtEnvironmentSaveReqDTO();
        reqDTO.setName("staging");
        reqDTO.setAccount(account("new-secret"));

        service.update(projectId, UUID.randomUUID(), envId, reqDTO);

        ArgumentCaptor<FtEnvironment> captor = ArgumentCaptor.forClass(FtEnvironment.class);
        verify(environmentMapper).updateById(captor.capture());
        assertNotEquals("new-secret", captor.getValue().getAccount().getPassword());
        assertNotEquals("cipher", captor.getValue().getAccount().getPassword());
    }

    @Test
    void list_reportsEntryAndAccountPresence() {
        FtEnvironment withBoth = existing("staging", "cipher");
        FtEnvironment empty = new FtEnvironment();
        empty.setId(UUID.randomUUID());
        empty.setName("empty");
        empty.setIsDefault(false);
        empty.setPresetMode("inherit");
        when(environmentMapper.listByProject(projectId)).thenReturn(List.of(withBoth, empty));

        List<FtEnvironmentListItemRespDTO> result = service.list(projectId, UUID.randomUUID());

        assertTrue(result.get(0).getHasEntry());
        assertTrue(result.get(0).getHasAccount());
        assertFalse(result.get(1).getHasEntry());
        assertFalse(result.get(1).getHasAccount());
    }

    @Test
    void setDefault_clearsPreviousDefaultBeforePromoting() {
        when(environmentMapper.findByProjectIdAndId(projectId, envId)).thenReturn(existing("staging", "cipher"));
        service.setDefault(projectId, UUID.randomUUID(), envId);

        InOrder inOrder = inOrder(environmentMapper);
        inOrder.verify(environmentMapper).clearDefaultByProjectId(projectId);
        ArgumentCaptor<FtEnvironment> captor = ArgumentCaptor.forClass(FtEnvironment.class);
        inOrder.verify(environmentMapper).updateById(captor.capture());
        assertEquals(envId, captor.getValue().getId());
        assertTrue(captor.getValue().getIsDefault());
    }

    @Test
    void delete_environmentNotFoundRejected() {
        assertThrows(ServiceException.class, () -> service.delete(projectId, UUID.randomUUID(), envId));
        verify(environmentMapper, never()).deleteById(any());
    }

    private FtEnvironmentSaveReqDTO environmentRequest(String name, String password) {
        FtEnvironmentSaveReqDTO reqDTO = new FtEnvironmentSaveReqDTO();
        reqDTO.setName(name);
        reqDTO.setEntryUrl("https://staging.example.com");
        reqDTO.setAccount(account(password));
        return reqDTO;
    }

    private FtEnvironmentSaveReqDTO.AccountReqDTO account(String password) {
        FtEnvironmentSaveReqDTO.AccountReqDTO account = new FtEnvironmentSaveReqDTO.AccountReqDTO();
        account.setUsername("admin");
        account.setRole("管理员");
        account.setPassword(password);
        return account;
    }

    private FtEnvironment existing(String name, String cipher) {
        FtEnvironment env = new FtEnvironment();
        env.setId(envId);
        env.setProjectId(projectId);
        env.setName(name);
        env.setPresetMode("inherit");
        env.setEntryUrl("https://staging.example.com");
        FtEnvironment.Account account = new FtEnvironment.Account();
        account.setUsername("admin");
        account.setPassword(cipher);
        env.setAccount(account);
        return env;
    }
}
