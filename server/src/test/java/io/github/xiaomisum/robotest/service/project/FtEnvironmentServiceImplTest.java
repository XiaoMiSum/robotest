package io.github.xiaomisum.robotest.service.project;

import io.github.xiaomisum.robotest.framework.security.ProjectAccessGuard;
import io.github.xiaomisum.robotest.framework.util.SecretCryptoUtil;
import io.github.xiaomisum.robotest.model.dto.request.plan.FtEnvironmentSaveReqDTO;
import io.github.xiaomisum.robotest.model.dto.response.plan.FtEnvironmentDetailRespDTO;
import io.github.xiaomisum.robotest.model.entity.plan.FtEnvironment;
import io.github.xiaomisum.robotest.repository.plan.FtEnvironmentMapper;
import io.github.xiaomisum.robotest.repository.plan.FtPresetActionsMapper;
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
        FtEnvironmentSaveReqDTO reqDTO = environmentRequest("staging", "admin", "plain-secret");
        FtEnvironmentDetailRespDTO result = service.create(projectId, UUID.randomUUID(), reqDTO);

        ArgumentCaptor<FtEnvironment> captor = ArgumentCaptor.forClass(FtEnvironment.class);
        verify(environmentMapper).insert(captor.capture());
        FtEnvironment stored = captor.getValue();
        assertNotEquals("plain-secret", stored.getAccounts().get(0).getPassword());
        assertNotNull(SecretCryptoUtil.decrypt(new byte[32], stored.getAccounts().get(0).getPassword()));

        assertEquals(1, result.getAccounts().size());
        assertTrue(result.getAccounts().get(0).getPasswordSet());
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
                () -> service.create(projectId, UUID.randomUUID(), environmentRequest("staging", "admin", "secret")));
        verify(environmentMapper, never()).insert(any(FtEnvironment.class));
    }

    @Test
    void create_missingPasswordRejected() {
        assertThrows(ServiceException.class,
                () -> service.create(projectId, UUID.randomUUID(), environmentRequest("staging", "admin", null)));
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
        assertNull(update.getEntryUrls());
        assertNull(update.getAccounts());
        assertNull(update.getIsDefault());
    }

    @Test
    void update_blankPasswordRejectedAndOmittedPasswordKeepsCipher() {
        when(environmentMapper.findByProjectIdAndId(projectId, envId)).thenReturn(existing("staging", "old-cipher"));
        FtEnvironmentSaveReqDTO blank = new FtEnvironmentSaveReqDTO();
        blank.setName("staging");
        blank.setAccounts(List.of(account("admin", "")));
        assertThrows(ServiceException.class, () -> service.update(projectId, UUID.randomUUID(), envId, blank));

        FtEnvironmentSaveReqDTO omitted = new FtEnvironmentSaveReqDTO();
        omitted.setName("staging");
        omitted.setAccounts(List.of(account("admin", null)));
        service.update(projectId, UUID.randomUUID(), envId, omitted);

        ArgumentCaptor<FtEnvironment> captor = ArgumentCaptor.forClass(FtEnvironment.class);
        verify(environmentMapper).updateById(captor.capture());
        assertEquals("old-cipher", captor.getValue().getAccounts().get(0).getPassword());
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

    @Test
    void testConnection_probesEveryEntryAndAggregatesResult() {
        FtEnvironment env = existing("staging", "cipher");
        FtEnvironment.EntryUrl web = entry("Web端", "https://ok.example.com");
        FtEnvironment.EntryUrl admin = entry("管理后台", "https://bad.example.com");
        env.setEntryUrls(List.of(web, admin));
        when(environmentMapper.findByProjectIdAndId(projectId, envId)).thenReturn(env);
        ReflectionTestUtils.setField(service, "connectionProbe",
                (FtEnvironmentConnectionTester.HttpProbe) url -> {
                    if (url.contains("bad")) {
                        throw new java.net.ConnectException("Connection refused");
                    }
                    return 200;
                });

        var result = service.testConnection(projectId, UUID.randomUUID(), envId);

        assertFalse(result.getSuccess());
        assertEquals(2, result.getTotal());
        assertEquals(1, result.getReachable());
        assertEquals("连接成功", result.getItems().get(0).getMessage());
        assertEquals(200, result.getItems().get(0).getStatusCode());
        assertFalse(result.getItems().get(1).getSuccess());
        assertNull(result.getItems().get(1).getStatusCode());
        assertTrue(result.getItems().get(1).getMessage().contains("Connection refused"));
        verify(projectAccessGuard).requireProjectMember(eq(projectId), any());
    }

    @Test
    void testConnection_withoutEntriesReturnsEmptyResult() {
        when(environmentMapper.findByProjectIdAndId(projectId, envId))
                .thenReturn(existing("staging", "cipher"));

        var result = service.testConnection(projectId, UUID.randomUUID(), envId);

        assertFalse(result.getSuccess());
        assertEquals(0, result.getTotal());
        assertEquals(0, result.getReachable());
        assertTrue(result.getItems().isEmpty());
    }

    private FtEnvironment.EntryUrl entry(String name, String url) {
        FtEnvironment.EntryUrl entry = new FtEnvironment.EntryUrl();
        entry.setName(name);
        entry.setUrl(url);
        return entry;
    }

    private FtEnvironmentSaveReqDTO environmentRequest(String name, String alias, String password) {
        FtEnvironmentSaveReqDTO reqDTO = new FtEnvironmentSaveReqDTO();
        reqDTO.setName(name);
        FtEnvironmentSaveReqDTO.AccountReqDTO account = account(alias, password);
        account.setUsername("admin");
        reqDTO.setAccounts(List.of(account));
        return reqDTO;
    }

    private FtEnvironmentSaveReqDTO.AccountReqDTO account(String alias, String password) {
        FtEnvironmentSaveReqDTO.AccountReqDTO account = new FtEnvironmentSaveReqDTO.AccountReqDTO();
        account.setAlias(alias);
        account.setPassword(password);
        return account;
    }

    private FtEnvironment existing(String name, String cipher) {
        FtEnvironment env = new FtEnvironment();
        env.setId(envId);
        env.setProjectId(projectId);
        env.setName(name);
        env.setPresetMode("inherit");
        FtEnvironment.Account account = new FtEnvironment.Account();
        account.setAlias("admin");
        account.setUsername("admin");
        account.setPassword(cipher);
        env.setAccounts(List.of(account));
        env.setEntryUrls(List.of());
        return env;
    }
}
