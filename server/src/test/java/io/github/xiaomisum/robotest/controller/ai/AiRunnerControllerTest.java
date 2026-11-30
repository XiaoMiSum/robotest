package io.github.xiaomisum.robotest.controller.ai;

import io.github.xiaomisum.robotest.framework.security.LoginUser;
import io.github.xiaomisum.robotest.model.dto.response.ai.RunnerInstanceMineRespDTO;
import io.github.xiaomisum.robotest.model.dto.response.ai.RunnerOwnerTokenRespDTO;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerInstanceService;
import io.github.xiaomisum.robotest.service.websocket.runner.RunnerOwnerTokenIssuer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import xyz.migoo.framework.common.pojo.Result;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Controller 仅路由，身份从 LoginUser 传递，不读取上下文头或 URL 参数。 */
@ExtendWith(MockitoExtension.class)
class AiRunnerControllerTest {

    @Mock
    private RunnerInstanceService service;
    @Mock
    private RunnerOwnerTokenIssuer issuer;
    @Mock
    private LoginUser loginUser;
    @InjectMocks
    private AiRunnerController controller;

    @Test
    void mine_delegatesOwnerIdAndWrapsResult() {
        UUID owner = UUID.randomUUID();
        RunnerInstanceMineRespDTO dto = new RunnerInstanceMineRespDTO();
        dto.setRunnerId("runner-1");
        when(loginUser.getId()).thenReturn(owner);
        when(service.findMine(owner)).thenReturn(dto);

        Result<RunnerInstanceMineRespDTO> result = controller.mine(loginUser);

        assertEquals(200, result.getCode());
        assertEquals(dto, result.getData());
        verify(service).findMine(owner);
    }

    @Test
    void ownerToken_delegatesOwnerIdAndWrapsResult() {
        UUID owner = UUID.randomUUID();
        RunnerOwnerTokenRespDTO dto = new RunnerOwnerTokenRespDTO();
        dto.setToken("token");
        dto.setExpiresIn(600);
        when(loginUser.getId()).thenReturn(owner);
        when(issuer.issue(owner)).thenReturn(dto);

        Result<RunnerOwnerTokenRespDTO> result = controller.ownerToken(loginUser);

        assertEquals(200, result.getCode());
        assertEquals(dto, result.getData());
        verify(issuer).issue(owner);
    }
}
