package com.remote.websocket.client.service;

import com.remote.websocket.agent.service.AgentSessionRegistry;
import com.remote.websocket.common.WebSocketMessageSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WebRtcSignallingSecurityTests {

    private static final Long PC_ID = 20L;

    private ClientSessionService clientSessions;
    private AgentSessionRegistry agents;
    private WebRtcSignallingService signalling;

    private WebSocketSession agent;
    private WebSocketSession viewer;
    private WebSocketSession anotherViewer;

    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        clientSessions = mock(ClientSessionService.class);

        agents = new AgentSessionRegistry();

        agent = socket("agent");
        viewer = socket("viewer");
        anotherViewer = socket("another-viewer");

        agents.register(PC_ID, agent);

        when(clientSessions.isWatchingPc(
                viewer.getId(), PC_ID
        )).thenReturn(true);

        when(clientSessions.isWatchingPc(
                anotherViewer.getId(), PC_ID
        )).thenReturn(true);

        signalling = new WebRtcSignallingService(
                clientSessions,
                agents,
                new WebSocketMessageSender(),
                mapper
        );
    }

    @Test
    void normalClosePreservesIndependentViewer() throws Exception {
        String first = signalling.open(viewer, PC_ID);
        String second = signalling.open(anotherViewer, PC_ID);

        assertNotNull(first);
        assertNotNull(second);
        assertNotEquals(first, second);

        clearInvocations(agent);

        signalling.closeForViewer(viewer, first);

        verify(agent).sendMessage(argThat(message ->
                message instanceof TextMessage text
                        && text.getPayload().contains("webrtc_signal_close")
                        && text.getPayload().contains(first)
        ));

        verify(agent, never()).close(any(CloseStatus.class));

        assertFalse(signalling.fromViewer(
                viewer, first, signal()
        ));

        assertTrue(signalling.fromViewer(
                anotherViewer, second, signal()
        ));
    }

    @Test
    void failedCloseDeliveryDisconnectsAgent() throws Exception {
        String connectionId = signalling.open(viewer, PC_ID);

        assertNotNull(connectionId);

        failCloseDelivery();

        signalling.closeForViewer(viewer);

        verify(agent).close(CloseStatus.SERVER_ERROR);

        assertFalse(signalling.fromViewer(
                viewer, connectionId, signal()
        ));

        assertFalse(signalling.fromAgent(
                agent,
                mapper.createObjectNode()
                        .put("viewerId", connectionId)
                        .set("payload", signal())
        ));
    }

    @Test
    void failedAgentDisconnectDoesNotRestoreAuthorization() throws Exception {
        String connectionId = signalling.open(viewer, PC_ID);

        assertNotNull(connectionId);

        failCloseDelivery();

        doThrow(new IOException("Test agent close failure"))
                .when(agent).close(CloseStatus.SERVER_ERROR);

        assertDoesNotThrow(() ->
                signalling.closeForViewer(viewer)
        );

        verify(agent).close(CloseStatus.SERVER_ERROR);

        assertFalse(signalling.fromViewer(
                viewer, connectionId, signal()
        ));
    }

    @Test
    void anotherViewerCannotCloseForeignConnection() throws Exception {
        String connectionId = signalling.open(viewer, PC_ID);

        assertNotNull(connectionId);

        clearInvocations(agent);

        signalling.closeForViewer(
                anotherViewer, connectionId
        );

        verifyNoInteractions(agent);

        assertTrue(signalling.fromViewer(
                viewer, connectionId, signal()
        ));
    }

    private void failCloseDelivery() throws IOException {
        doThrow(new IOException("Test signalling close failure"))
                .when(agent).sendMessage(argThat(message ->
                        message instanceof TextMessage text
                                && text.getPayload().contains("webrtc_signal_close")
                ));
    }

    private WebSocketSession socket(String id) {
        WebSocketSession session =
                mock(WebSocketSession.class);

        when(session.getId()).thenReturn(id);
        when(session.isOpen()).thenReturn(true);

        return session;
    }

    private tools.jackson.databind.JsonNode signal() {
        return mapper.createObjectNode()
                .put("type", "list");
    }
}
