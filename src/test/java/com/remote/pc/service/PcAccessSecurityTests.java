package com.remote.pc.service;

import com.remote.auth.service.DeviceCredentialService;
import com.remote.core.repository.UserRepository;
import com.remote.pc.model.Pc;
import com.remote.pc.repository.PcRepository;
import com.remote.websocket.agent.AgentWebSocketHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PcAccessSecurityTests {

    private static final String OWNER = "owner@remodesk.test";
    private static final String OTHER = "other@remodesk.test";
    private static final Long PC_ID = 10L;
    private static final Long MISSING_PC_ID = 99999L;

    private PcRepository pcRepository;
    private DeviceCredentialService deviceCredentialService;
    private AgentWebSocketHandler agentWebSocketHandler;
    private PcService pcService;
    private PcPowerService pcPowerService;
    private Pc pc;

    @BeforeEach
    void setUp() {
        pcRepository = mock(PcRepository.class);
        UserRepository userRepository = mock(UserRepository.class);
        deviceCredentialService = mock(DeviceCredentialService.class);
        agentWebSocketHandler = mock(AgentWebSocketHandler.class);

        pcService = new PcService(
                pcRepository,
                userRepository,
                deviceCredentialService
        );

        pcPowerService = new PcPowerService(
                pcRepository,
                pcService,
                agentWebSocketHandler,
                new ObjectMapper()
        );

        pc = mock(Pc.class);

        when(pc.getId()).thenReturn(PC_ID);

        when(pcRepository.findByIdAndUser_Email(PC_ID, OWNER))
                .thenReturn(Optional.of(pc));

        when(pcRepository.save(pc)).thenReturn(pc);
    }

    @Test
    void ownerCanReadOwnPc() {
        assertNotNull(pcService.getMyPcById(PC_ID, OWNER));

        verify(pcRepository).findByIdAndUser_Email(PC_ID, OWNER);
    }

    @Test
    void anotherUserCannotReadPc() {
        var exception = assertThrows(
                ResponseStatusException.class,
                () -> pcService.getMyPcById(PC_ID, OTHER)
        );

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatusCode());
        assertEquals("ПК не найден", exception.getReason());
    }

    @Test
    void missingPcReturnsSameError() {
        var foreign = assertThrows(
                ResponseStatusException.class,
                () -> pcService.getMyPcById(PC_ID, OTHER)
        );

        var missing = assertThrows(
                ResponseStatusException.class,
                () -> pcService.getMyPcById(MISSING_PC_ID, OWNER)
        );

        assertEquals(foreign.getStatusCode(), missing.getStatusCode());
        assertEquals(foreign.getReason(), missing.getReason());
    }

    @Test
    void anotherUserCannotPutPcToSleep() {
        var exception = assertThrows(
                ResponseStatusException.class,
                () -> pcPowerService.enableSoftSleep(PC_ID, OTHER)
        );

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatusCode());

        verifyNoInteractions(agentWebSocketHandler);
        verify(pcRepository, never()).save(any(Pc.class));
    }

    @Test
    void anotherUserCannotWakePc() {
        var exception = assertThrows(
                ResponseStatusException.class,
                () -> pcPowerService.disableSoftSleep(PC_ID, OTHER)
        );

        assertEquals(HttpStatus.NOT_FOUND, exception.getStatusCode());

        verifyNoInteractions(agentWebSocketHandler);
        verify(pcRepository, never()).save(any(Pc.class));
    }

    @Test
    void invalidDeviceCredentialCannotRenamePc() {
        UUID installationId = UUID.randomUUID();

        when(deviceCredentialService.authenticate(
                installationId, "invalid-test-credential"
        )).thenReturn(Optional.empty());

        var exception = assertThrows(
                ResponseStatusException.class,
                () -> pcService.renamePcForDevice(
                        installationId,
                        "invalid-test-credential",
                        "Unauthorized name"
                )
        );

        assertEquals(HttpStatus.UNAUTHORIZED, exception.getStatusCode());

        verifyNoInteractions(pcRepository);
    }

    @Test
    void authenticatedDeviceCanRenameItsPc() {
        UUID installationId = UUID.randomUUID();

        when(deviceCredentialService.authenticate(
                installationId, "valid-test-credential"
        )).thenReturn(Optional.of(
                new DeviceCredentialService.AuthenticatedDevice(
                        PC_ID,
                        installationId,
                        1L,
                        OWNER
                )
        ));

        when(pcRepository.findById(PC_ID))
                .thenReturn(Optional.of(pc));

        assertNotNull(pcService.renamePcForDevice(
                installationId,
                "valid-test-credential",
                "Device name"
        ));

        verify(pcRepository).findById(PC_ID);
        verify(pc).setName("Device name");
        verify(pcRepository).save(pc);
    }
}
