package io.github.xiaomisum.robotest.service.websocket.runner;

import io.github.xiaomisum.robotest.framework.config.RunnerProperties;
import io.github.xiaomisum.robotest.model.dto.response.ai.RunnerInstanceMineRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.RunnerPrecheckSnapshotDTO;
import io.github.xiaomisum.robotest.model.entity.ai.AiRunnerInstance;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerAdmissionMapper;
import io.github.xiaomisum.robotest.repository.ai.AiRunnerInstanceMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import xyz.migoo.framework.common.exception.ServiceException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 注册身份冲突、原子抢占、共享准入兜底、活动连接容量与清扫回归。 */
@ExtendWith(MockitoExtension.class)
class RunnerInstanceServiceImplTest {

    @Mock
    private AiRunnerInstanceMapper instanceMapper;
    @Mock
    private AiRunnerAdmissionMapper admissionMapper;
    @Mock
    private RunnerConnectionRegistry connectionRegistry;
    @Mock
    private RunnerCredentialAuthenticator authenticator;

    private RunnerProperties properties;
    private RunnerInstanceServiceImpl service;

    @BeforeEach
    void setUp() {
        properties = new RunnerProperties();
        properties.setTrustDomain("trust.example.com");
        service = new RunnerInstanceServiceImpl(instanceMapper, admissionMapper, connectionRegistry,
                authenticator, properties);
    }

    @Test
    void register_existingDifferentOwner_rejectsWithoutRewriting() {
        UUID previousOwner = UUID.randomUUID();
        AiRunnerInstance existing = instance("runner-1", RunnerConstants.MODE_DESKTOP_HOSTED,
                previousOwner, null, null, LocalDateTime.now());
        when(instanceMapper.selectByRunnerId("runner-1")).thenReturn(existing);
        RunnerIdentity identity = new RunnerIdentity("ownerToken", RunnerConstants.MODE_DESKTOP_HOSTED,
                UUID.randomUUID(), "jti-new");

        assertTrue(service.register("runner-1", identity, "v1").isEmpty());
        verify(instanceMapper, never()).markRegistered(anyString(), anyString(), any(), anyString(), any());
    }

    @Test
    void register_existingDifferentMode_rejectsWithoutRewriting() {
        AiRunnerInstance existing = instance("runner-1", RunnerConstants.MODE_CLI,
                null, null, null, LocalDateTime.now());
        when(instanceMapper.selectByRunnerId("runner-1")).thenReturn(existing);
        RunnerIdentity identity = new RunnerIdentity("ownerToken", RunnerConstants.MODE_DESKTOP_HOSTED,
                UUID.randomUUID(), "jti-new");

        assertTrue(service.register("runner-1", identity, "v1").isEmpty());
        verify(instanceMapper, never()).markRegistered(anyString(), anyString(), any(), anyString(), any());
    }

    @Test
    void register_newInstance_insertsWithUuidAndCapacityOne() {
        when(instanceMapper.selectByRunnerId("runner-1")).thenReturn(null);
        RunnerIdentity identity = new RunnerIdentity("sharedKey", RunnerConstants.MODE_CLI, null, "shared");

        Optional<RunnerInstanceService.RegisteredRunner> result =
                service.register("runner-1", identity, "v1");

        assertTrue(result.isPresent());
        ArgumentCaptor<AiRunnerInstance> inserted = ArgumentCaptor.forClass(AiRunnerInstance.class);
        verify(instanceMapper).insert(inserted.capture());
        AiRunnerInstance value = inserted.getValue();
        assertNotNull(value.getId());
        assertEquals(RunnerConstants.MODE_CLI, value.getMode());
        assertEquals(Integer.valueOf(1), value.getCapacity());
        assertEquals(RunnerConstants.STATUS_ONLINE, value.getStatus());
    }

    @Test
    void heartbeat_busyAloneDoesNotRenewLease() {
        RunnerIdentity identity = new RunnerIdentity("sharedKey", RunnerConstants.MODE_CLI, null, "shared");
        when(authenticator.isStillValid(identity)).thenReturn(true);
        when(instanceMapper.selectByRunnerId("runner-1")).thenReturn(
                instance("runner-1", RunnerConstants.MODE_CLI, null, UUID.randomUUID(),
                        LocalDateTime.now().plusMinutes(1), LocalDateTime.now()));
        when(instanceMapper.refreshHeartbeat(eq("runner-1"), any())).thenReturn(true);

        assertTrue(service.heartbeat("runner-1", identity, "busy"));

        verify(instanceMapper, never()).renewLease(any(), any(), any(), any());
    }

    @Test
    void heartbeat_revokedCredential_isRejectedWithoutDbWrite() {
        RunnerIdentity identity = new RunnerIdentity("sharedKey", RunnerConstants.MODE_CLI, null, "shared");
        when(authenticator.isStillValid(identity)).thenReturn(false);

        assertFalse(service.heartbeat("runner-1", identity, "idle"));

        verify(instanceMapper, never()).refreshHeartbeat(anyString(), any());
    }

    @Test
    void dispatch_sharedIdle_isPreferredAndAcquired() {
        UUID submitter = UUID.randomUUID();
        UUID envId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        AiRunnerInstance cli = instance("cli-1", RunnerConstants.MODE_CLI, null, null, null, LocalDateTime.now());
        when(instanceMapper.listOnlineByMode(eq(RunnerConstants.MODE_CLI), eq(null), any()))
                .thenReturn(List.of(cli));
        when(connectionRegistry.batchConnectionId("cli-1")).thenReturn(Optional.of("connection-cli"));
        when(admissionMapper.countValid(eq("cli-1"), eq(envId), eq("readonly"), anyString(), any()))
                .thenReturn(1L);
        when(instanceMapper.tryAcquire(eq("cli-1"), eq(RunnerConstants.MODE_CLI), eq(null),
                eq(taskId), any(), any())).thenReturn(true);

        RunnerInstanceService.DispatchResult result = service.dispatch(command(submitter, taskId, envId));

        assertEquals("cli-1", result.runnerId());
        assertEquals(RunnerConstants.MODE_CLI, result.mode());
        assertEquals("connection-cli", result.connectionId());
        verify(instanceMapper, never()).listOnlineByMode(eq(RunnerConstants.MODE_DESKTOP_HOSTED), any(), any());
    }

    @Test
    void dispatch_sharedNotAdmitted_fallsBackToOwnDedicated() {
        UUID submitter = UUID.randomUUID();
        UUID envId = UUID.randomUUID();
        UUID taskId = UUID.randomUUID();
        AiRunnerInstance cli = instance("cli-1", RunnerConstants.MODE_CLI, null, null, null, LocalDateTime.now());
        AiRunnerInstance dedicated = instance("desk-1", RunnerConstants.MODE_DESKTOP_HOSTED,
                submitter, null, null, LocalDateTime.now());
        when(instanceMapper.listOnlineByMode(eq(RunnerConstants.MODE_CLI), eq(null), any()))
                .thenReturn(List.of(cli));
        when(connectionRegistry.batchConnectionId("cli-1")).thenReturn(Optional.of("connection-cli"));
        when(instanceMapper.listOnlineByMode(eq(RunnerConstants.MODE_DESKTOP_HOSTED), eq(submitter), any()))
                .thenReturn(List.of(dedicated));
        when(connectionRegistry.batchConnectionId("desk-1")).thenReturn(Optional.of("connection-desk"));
        when(instanceMapper.tryAcquire(eq("desk-1"), eq(RunnerConstants.MODE_DESKTOP_HOSTED),
                eq(submitter), eq(taskId), any(), any())).thenReturn(true);

        RunnerInstanceService.DispatchResult result = service.dispatch(command(submitter, taskId, envId));

        assertEquals("desk-1", result.runnerId());
        assertEquals(RunnerConstants.MODE_DESKTOP_HOSTED, result.mode());
        verify(admissionMapper).countValid(eq("cli-1"), eq(envId), eq("readonly"), anyString(), any());
    }

    @Test
    void dispatch_noOnlineInstance_throwsNoRunner() {
        UUID submitter = UUID.randomUUID();
        UUID envId = UUID.randomUUID();
        when(instanceMapper.listOnlineByMode(anyString(), any(), any())).thenReturn(List.of());

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.dispatch(command(submitter, UUID.randomUUID(), envId)));

        assertEquals(1000011042, ex.getCode());
    }

    @Test
    void dispatch_onlineButBusy_throwsRunnerBusy() {
        UUID submitter = UUID.randomUUID();
        UUID envId = UUID.randomUUID();
        AiRunnerInstance busy = instance("cli-1", RunnerConstants.MODE_CLI, null,
                UUID.randomUUID(), LocalDateTime.now().plusMinutes(1), LocalDateTime.now());
        when(instanceMapper.listOnlineByMode(eq(RunnerConstants.MODE_CLI), eq(null), any()))
                .thenReturn(List.of(busy));
        when(connectionRegistry.batchConnectionId("cli-1")).thenReturn(Optional.of("connection-cli"));
        when(admissionMapper.countValid(eq("cli-1"), eq(envId), eq("readonly"), anyString(), any()))
                .thenReturn(1L);
        when(instanceMapper.listOnlineByMode(eq(RunnerConstants.MODE_DESKTOP_HOSTED), eq(submitter), any()))
                .thenReturn(List.of());

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.dispatch(command(submitter, UUID.randomUUID(), envId)));

        assertEquals(1000011045, ex.getCode());
    }

    @Test
    void dispatch_inactiveConnection_isNotCountedAsOnline() {
        UUID submitter = UUID.randomUUID();
        UUID envId = UUID.randomUUID();
        AiRunnerInstance cli = instance("cli-1", RunnerConstants.MODE_CLI, null, null, null, LocalDateTime.now());
        when(instanceMapper.listOnlineByMode(eq(RunnerConstants.MODE_CLI), eq(null), any()))
                .thenReturn(List.of(cli));
        when(instanceMapper.listOnlineByMode(eq(RunnerConstants.MODE_DESKTOP_HOSTED), eq(submitter), any()))
                .thenReturn(List.of());

        ServiceException ex = assertThrows(ServiceException.class,
                () -> service.dispatch(command(submitter, UUID.randomUUID(), envId)));

        assertEquals(1000011042, ex.getCode());
        verify(instanceMapper, never()).tryAcquire(anyString(), anyString(), any(), any(), any(), any());
    }

    @Test
    void precheck_countsOnlyActiveIdleInstancesWithValidAdmission() {
        UUID submitter = UUID.randomUUID();
        AiRunnerInstance cliIdle = instance("cli-1", RunnerConstants.MODE_CLI, null, null, null, LocalDateTime.now());
        AiRunnerInstance cliBusy = instance("cli-2", RunnerConstants.MODE_CLI, null,
                UUID.randomUUID(), LocalDateTime.now().plusMinutes(1), LocalDateTime.now());
        AiRunnerInstance cliInactive = instance("cli-3", RunnerConstants.MODE_CLI, null, null, null, LocalDateTime.now());
        AiRunnerInstance dedicated = instance("desk-1", RunnerConstants.MODE_DESKTOP_HOSTED,
                submitter, null, null, LocalDateTime.now());
        when(instanceMapper.listOnlineByMode(eq(RunnerConstants.MODE_CLI), eq(null), any()))
                .thenReturn(List.of(cliIdle, cliBusy, cliInactive));
        when(connectionRegistry.isBatchCapable("cli-1")).thenReturn(true);
        when(connectionRegistry.isBatchCapable("cli-2")).thenReturn(true);
        when(connectionRegistry.isBatchCapable("cli-3")).thenReturn(false);
        when(admissionMapper.countAnyValid(anyString(), anyString(), any())).thenReturn(1L);
        when(instanceMapper.listOnlineByMode(eq(RunnerConstants.MODE_DESKTOP_HOSTED), eq(submitter), any()))
                .thenReturn(List.of(dedicated));
        when(connectionRegistry.isBatchCapable("desk-1")).thenReturn(true);

        RunnerPrecheckSnapshotDTO snapshot = service.precheck(submitter);

        assertTrue(snapshot.isAvailable());
        assertEquals(2, snapshot.getCount());
        assertEquals(2, snapshot.getCapacity());
        assertEquals(1, snapshot.getBusyCount());
        assertEquals(RunnerConstants.MODE_CLI, snapshot.getPreferred());
    }

    @Test
    void precheck_withoutTrustDomain_ignoresSharedInstances() {
        properties.setTrustDomain("");

        RunnerPrecheckSnapshotDTO snapshot = service.precheck(null);

        assertFalse(snapshot.isAvailable());
        assertEquals(0, snapshot.getCount());
        assertEquals(null, snapshot.getPreferred());
        verify(instanceMapper, never()).listOnlineByMode(anyString(), any(), any());
        verify(connectionRegistry, never()).isBatchCapable("cli-1");
    }

    @Test
    void findMine_withoutActiveConnection_reportsOffline() {
        UUID owner = UUID.randomUUID();
        AiRunnerInstance instance = instance("desk-1", RunnerConstants.MODE_DESKTOP_HOSTED,
                owner, null, null, LocalDateTime.now());
        when(instanceMapper.selectMine(eq(owner), any())).thenReturn(instance);
        when(connectionRegistry.isActive("desk-1")).thenReturn(false);

        RunnerInstanceMineRespDTO dto = service.findMine(owner);

        assertEquals(RunnerConstants.STATUS_OFFLINE, dto.getStatus());
        assertEquals("desk-1", dto.getRunnerId());
    }

    @Test
    void sweep_staleHeartbeat_offlinesAndReturnsReleasedTaskIds() {
        UUID taskId = UUID.randomUUID();
        AiRunnerInstance stale = instance("runner-1", RunnerConstants.MODE_CLI, null,
                taskId, LocalDateTime.now().plusMinutes(1), LocalDateTime.now().minusMinutes(2));
        when(instanceMapper.listStaleOrLeaseExpired(any(), any())).thenReturn(List.of(stale));
        when(instanceMapper.markOffline(eq("runner-1"), any())).thenReturn(List.of(taskId));

        List<UUID> released = service.sweep();

        assertEquals(List.of(taskId), released);
        verify(instanceMapper, never()).clearExpiredLease(anyString(), any(), any());
    }

    @Test
    void sweep_expiredLeaseWithFreshHeartbeat_clearsLeaseOnly() {
        UUID taskId = UUID.randomUUID();
        AiRunnerInstance expired = instance("runner-1", RunnerConstants.MODE_CLI, null,
                taskId, LocalDateTime.now().minusSeconds(1), LocalDateTime.now());
        when(instanceMapper.listStaleOrLeaseExpired(any(), any())).thenReturn(List.of(expired));
        when(instanceMapper.clearExpiredLease(eq("runner-1"), eq(taskId), any())).thenReturn(true, false);

        List<UUID> released = service.sweep();

        assertEquals(List.of(taskId), released);
        verify(instanceMapper, never()).markOffline(anyString(), any());
        assertTrue(service.sweep().isEmpty());
        verify(instanceMapper, times(2)).clearExpiredLease(eq("runner-1"), eq(taskId), any());
    }

    @Test
    void release_delegatesConditionalUpdate() {
        UUID taskId = UUID.randomUUID();
        when(instanceMapper.release(eq("runner-1"), eq(taskId), any())).thenReturn(true);
        assertTrue(service.release("runner-1", taskId));
        verify(instanceMapper).release(eq("runner-1"), eq(taskId), any());
    }

    private static RunnerInstanceService.DispatchCommand command(UUID submitter, UUID taskId, UUID envId) {
        return new RunnerInstanceService.DispatchCommand(submitter, taskId, envId,
                Set.of("readonly"), true);
    }

    private static AiRunnerInstance instance(String runnerId, String mode, UUID ownerId,
                                             UUID taskId, LocalDateTime leaseExpiresAt,
                                             LocalDateTime heartbeatAt) {
        AiRunnerInstance instance = new AiRunnerInstance();
        instance.setId(UUID.randomUUID());
        instance.setRunnerId(runnerId);
        instance.setMode(mode);
        instance.setOwnerId(ownerId);
        instance.setStatus(RunnerConstants.STATUS_ONLINE);
        instance.setCurrentTaskId(taskId);
        instance.setLeaseExpiresAt(leaseExpiresAt);
        instance.setCapacity(1);
        instance.setProtocolVersion("v1");
        instance.setLastHeartbeatAt(heartbeatAt);
        return instance;
    }
}
