package com.remote.websocket.agent.service;

import com.remote.pc.repository.PcRepository;
import com.remote.websocket.client.service.VideoStreamControlService;
import com.remote.websocket.common.WebSocketMessageSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentSessionReplacementTests {

    private static final Long PC_ID = 20L;

    private AgentSessionRegistry registry;
    private AgentSessionService service;
    private PcRepository repository;
    private WebSocketMessageSender sender;
    private VideoStreamControlService video;

    private WebSocketSession previous;
    private WebSocketSession replacement;

    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        registry = new AgentSessionRegistry();

        repository = mock(PcRepository.class);
        sender = mock(WebSocketMessageSender.class);
        video = mock(VideoStreamControlService.class);

        AgentPcRegistrationService registration =
                mock(AgentPcRegistrationService.class);

        AgentPcRegistrationService.RegistrationResult result =
                mock(AgentPcRegistrationService.RegistrationResult.class);

        when(result.isAccepted()).thenReturn(true);
        when(result.pcId()).thenReturn(PC_ID);
        when(result.pcName()).thenReturn("Test-PC");
        when(result.email()).thenReturn("owner@example.test");

        when(registration.register(any(), any()))
                .thenReturn(result);

        service = new AgentSessionService(
                registration,
                repository,
                registry,
                sender,
                video,
                mock(PlatformTransactionManager.class)
        );

        previous = socket("previous-agent");
        replacement = socket("replacement-agent");

        registry.register(PC_ID, previous);
    }

    @Test
    void replacementClosesPreviousConnection() throws Exception {
        doAnswer(invocation -> {
            assertSame(replacement, registry.getByPcId(PC_ID));
            assertNull(registry.getPcIdBySession(previous));
            return null;
        }).when(previous).close(CloseStatus.NORMAL);

        service.register(replacement, registrationMessage());

        verify(previous).close(CloseStatus.NORMAL);
        verify(replacement, never()).close(any(CloseStatus.class));

        assertSame(replacement, registry.getByPcId(PC_ID));
        assertEquals(PC_ID, registry.getPcIdBySession(replacement));
        assertNull(registry.getPcIdBySession(previous));

        service.closeSession(previous);

        assertSame(replacement, registry.getByPcId(PC_ID));

        verifyNoInteractions(repository);
        verify(video).agentRegistered(PC_ID);
    }

    @Test
    void repeatedRegistrationDoesNotCloseSameConnection()
            throws Exception {
        service.register(previous, registrationMessage());

        verify(previous, never()).close(any(CloseStatus.class));

        assertSame(previous, registry.getByPcId(PC_ID));
        assertEquals(PC_ID, registry.getPcIdBySession(previous));

        verify(video).agentRegistered(PC_ID);
    }

    @Test
    void replacementDoesNotDisconnectAnotherPc() throws Exception {
        WebSocketSession independent = socket("independent-agent");

        registry.register(30L, independent);

        service.register(replacement, registrationMessage());

        verify(previous).close(CloseStatus.NORMAL);
        verify(independent, never()).close(any(CloseStatus.class));

        assertSame(independent, registry.getByPcId(30L));
        assertSame(replacement, registry.getByPcId(PC_ID));
    }

    @Test
    void failedPreviousCloseDoesNotRestoreOldRegistration()
            throws Exception {
        doThrow(new IOException("Test replaced agent close failure"))
                .when(previous).close(CloseStatus.NORMAL);

        assertDoesNotThrow(() ->
                service.register(replacement, registrationMessage())
        );

        verify(previous).close(CloseStatus.NORMAL);

        assertSame(replacement, registry.getByPcId(PC_ID));
        assertNull(registry.getPcIdBySession(previous));
        assertEquals(PC_ID, registry.getPcIdBySession(replacement));

        verify(sender).send(
                eq(replacement),
                argThat(message ->
                        message instanceof TextMessage text
                                && text.getPayload().contains("registered")
                )
        );

        verify(video).agentRegistered(PC_ID);
    }

    private WebSocketSession socket(String id) {
        WebSocketSession session =
                mock(WebSocketSession.class);

        when(session.getId()).thenReturn(id);
        when(session.isOpen()).thenReturn(true);
        when(session.getAttributes()).thenReturn(new HashMap<>());

        return session;
    }

    private ObjectNode registrationMessage() {
        return mapper.createObjectNode()
                .put("type", "register")
                .put("pcName", "Test-PC")
                .put("installationId",
                        "f633a4a7-01cb-4933-9306-2dd18c915731")
                .put("deviceName", "Test-PC")
                .put("osName", "Windows")
                .put("osVersion", "11")
                .put("agentVersion", "1.0-SNAPSHOT")
                .put("protocolVersion", 1);
    }
}
