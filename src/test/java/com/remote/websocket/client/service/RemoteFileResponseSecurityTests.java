package com.remote.websocket.client.service;

import com.remote.education.service.EducationControlService;
import com.remote.support.service.SupportSessionService;
import com.remote.websocket.agent.AgentWebSocketHandler;
import com.remote.websocket.agent.service.AgentSessionRegistry;
import com.remote.websocket.agent.service.AgentSessionService;
import com.remote.websocket.client.WebSocketClientHandler;
import com.remote.websocket.common.WebSocketMessageSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.remote.common.ServerConstants.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RemoteFileResponseSecurityTests {

    private static final Long PC_ID = 20L;
    private static final Long SESSION_ID = 100L;
    private static final String OPERATOR = "operator@example.test";
    private static final String REQUEST_ID = "client-request";

    private AgentWebSocketHandler agent;
    private EducationControlService education;
    private SupportSessionService support;
    private ClientSessionService sessions;
    private WebSocketMessageSender sender;
    private RemoteFileWebSocketService files;
    private ObjectMapper mapper;

    @BeforeEach
    void setUp() {
        agent = mock(AgentWebSocketHandler.class);
        education = mock(EducationControlService.class);
        support = mock(SupportSessionService.class);
        sessions = mock(ClientSessionService.class);
        sender = mock(WebSocketMessageSender.class);

        mapper = new ObjectMapper();

        files = new RemoteFileWebSocketService(
                agent, education, support, sender, mapper, sessions
        );

        when(support.hasOperatorControl(
                OPERATOR, SESSION_ID, PC_ID
        )).thenReturn(true);
    }

    @Test
    void authorizedResponseRestoresClientRequestId() throws Exception {
        var viewer = supportViewer("viewer-1");
        String internalId = requestList(viewer);

        assertNotEquals(REQUEST_ID, internalId);

        files.forwardRemoteFileMessage(
                PC_ID, response(MESSAGE_REMOTE_FILE_LIST_RESULT, internalId)
        );

        JsonNode delivered = deliveredTo(viewer);

        assertEquals(REQUEST_ID, delivered.get("requestId").asString());
        assertEquals(MESSAGE_REMOTE_FILE_LIST_RESULT,
                delivered.get("type").asString());

        files.forwardRemoteFileMessage(
                PC_ID, response(MESSAGE_REMOTE_FILE_LIST_RESULT, internalId)
        );

        verifyNoMoreInteractions(sender);
    }

    @Test
    void simultaneousRequestsWithSameClientIdRemainIndependent() throws Exception {
        var first = supportViewer("viewer-1");
        var second = supportViewer("viewer-2");

        var executor = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);

        try {
            var firstTask = executor.submit(() -> {
                start.await();

                files.handleRemoteFileList(
                        first, request().put("path", "first"),
                        PROFILE_SUPPORT_OPERATOR_VIEW_CLIENT,
                        OPERATOR, null, SESSION_ID
                );

                return null;
            });

            var secondTask = executor.submit(() -> {
                start.await();

                files.handleRemoteFileList(
                        second, request().put("path", "second"),
                        PROFILE_SUPPORT_OPERATOR_VIEW_CLIENT,
                        OPERATOR, null, SESSION_ID
                );

                return null;
            });

            start.countDown();

            firstTask.get(10, TimeUnit.SECONDS);
            secondTask.get(10, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
        }

        var captor = ArgumentCaptor.forClass(JsonNode.class);

        verify(agent, times(2)).sendCommandToAgent(
                eq(PC_ID), captor.capture()
        );

        String firstId = captor.getAllValues().stream()
                .filter(node -> "first".equals(node.get("path").asString()))
                .findFirst().orElseThrow()
                .get("requestId").asString();

        String secondId = captor.getAllValues().stream()
                .filter(node -> "second".equals(node.get("path").asString()))
                .findFirst().orElseThrow()
                .get("requestId").asString();

        assertNotEquals(firstId, secondId);

        files.forwardRemoteFileMessage(
                PC_ID,
                response(MESSAGE_REMOTE_FILE_LIST_RESULT, secondId)
                        .put("path", "second")
        );

        files.forwardRemoteFileMessage(
                PC_ID,
                response(MESSAGE_REMOTE_FILE_LIST_RESULT, firstId)
                        .put("path", "first")
        );

        JsonNode firstResponse = deliveredTo(first);
        JsonNode secondResponse = deliveredTo(second);

        assertEquals("first", firstResponse.get("path").asString());
        assertEquals("second", secondResponse.get("path").asString());

        assertEquals(REQUEST_ID, firstResponse.get("requestId").asString());
        assertEquals(REQUEST_ID, secondResponse.get("requestId").asString());

        verifyNoMoreInteractions(sender);
    }

    @Test
    void responseFromDifferentPcIsIgnored() throws Exception {
        var viewer = supportViewer("viewer-1");
        String internalId = requestList(viewer);

        files.forwardRemoteFileMessage(
                99L, response(MESSAGE_REMOTE_FILE_LIST_RESULT, internalId)
        );

        verifyNoInteractions(sender);

        files.forwardRemoteFileMessage(
                PC_ID, response(MESSAGE_REMOTE_FILE_LIST_RESULT, internalId)
        );

        assertEquals(
                REQUEST_ID,
                deliveredTo(viewer).get("requestId").asString()
        );
    }

    @Test
    void downloadStopsAfterControlPermissionIsRevoked() throws Exception {
        var viewer = supportViewer("viewer-1");

        files.handleRemoteFileDownload(
                viewer, request(),
                PROFILE_SUPPORT_OPERATOR_VIEW_CLIENT,
                OPERATOR, null, SESSION_ID
        );

        String internalId = captureInternalId();

        files.forwardRemoteFileMessage(
                PC_ID,
                response("REMOTE_FILE_DOWNLOAD_CHUNK", internalId)
                        .put("data", "first-chunk")
        );

        assertEquals(
                "first-chunk",
                deliveredTo(viewer).get("data").asString()
        );

        clearInvocations(sender);

        when(support.hasOperatorControl(
                OPERATOR, SESSION_ID, PC_ID
        )).thenReturn(false);

        files.forwardRemoteFileMessage(
                PC_ID,
                response("REMOTE_FILE_DOWNLOAD_CHUNK", internalId)
                        .put("data", "second-chunk")
        );

        JsonNode error = deliveredTo(viewer);

        assertEquals(MESSAGE_REMOTE_FILE_ERROR, error.get("type").asString());
        assertEquals(REQUEST_ID, error.get("requestId").asString());
        assertFalse(error.has("data"));

        when(support.hasOperatorControl(
                OPERATOR, SESSION_ID, PC_ID
        )).thenReturn(true);

        files.forwardRemoteFileMessage(
                PC_ID,
                response("REMOTE_FILE_DOWNLOAD_CHUNK", internalId)
                        .put("data", "third-chunk")
        );

        verifyNoMoreInteractions(sender);
    }

    @Test
    void revokedWatchCannotReceivePendingFileResponse() throws Exception {
        var viewer = supportViewer("viewer-1");
        String internalId = requestList(viewer);

        when(sessions.getWatchContext("viewer-1", PC_ID))
                .thenReturn(null);

        files.forwardRemoteFileMessage(
                PC_ID, response(MESSAGE_REMOTE_FILE_LIST_RESULT, internalId)
        );

        verifyNoInteractions(sender);

        when(sessions.getWatchContext("viewer-1", PC_ID))
                .thenReturn(supportContext());

        files.forwardRemoteFileMessage(
                PC_ID, response(MESSAGE_REMOTE_FILE_LIST_RESULT, internalId)
        );

        verifyNoInteractions(sender);
    }

    @Test
    void changedWatchContextCannotReceivePreviousResponse() throws Exception {
        var viewer = supportViewer("viewer-1");
        String internalId = requestList(viewer);

        when(sessions.getWatchContext("viewer-1", PC_ID))
                .thenReturn(new ClientSessionService.WatchContext(
                        PROFILE_SUPPORT_OPERATOR_VIEW_CLIENT,
                        OPERATOR, null, 101L
                ));

        clearInvocations(support);

        files.forwardRemoteFileMessage(
                PC_ID, response(MESSAGE_REMOTE_FILE_LIST_RESULT, internalId)
        );

        verifyNoInteractions(sender, support);
    }

    @Test
    void removingSupportRequestsPreservesPersonalRequests() throws Exception {
        var operator = supportViewer("support-viewer");
        var personal = viewer("personal-viewer");

        when(sessions.getWatchContext("personal-viewer", PC_ID))
                .thenReturn(new ClientSessionService.WatchContext(
                        PROFILE_PERSONAL,
                        "owner@example.test", null, null
                ));

        String supportId = requestList(operator);

        files.handleRemoteFileList(
                personal, request(),
                PROFILE_PERSONAL,
                "owner@example.test", null, null
        );

        String personalId = captureInternalId();

        files.removeOwnerSession(operator);

        files.forwardRemoteFileMessage(
                PC_ID, response(MESSAGE_REMOTE_FILE_LIST_RESULT, supportId)
        );

        verifyNoInteractions(sender);

        files.forwardRemoteFileMessage(
                PC_ID, response(MESSAGE_REMOTE_FILE_LIST_RESULT, personalId)
        );

        assertEquals(
                REQUEST_ID,
                deliveredTo(personal).get("requestId").asString()
        );

        verifyNoMoreInteractions(sender);
    }

    @Test
    void revokedEducationFilePermissionBlocksPendingResponse() throws Exception {
        String student = "student@example.test";
        var viewer = viewer("education-viewer");

        when(sessions.getWatchContext("education-viewer", PC_ID))
                .thenReturn(new ClientSessionService.WatchContext(
                        PROFILE_EDUCATION_STUDENT,
                        student, SESSION_ID, null
                ));

        when(education.hasAuthorizedControl(
                student, SESSION_ID, PC_ID, true
        )).thenReturn(true);

        files.handleRemoteFileList(
                viewer, request(),
                PROFILE_EDUCATION_STUDENT,
                student, SESSION_ID, null
        );

        String internalId = captureInternalId();

        when(education.hasAuthorizedControl(
                student, SESSION_ID, PC_ID, true
        )).thenReturn(false);

        files.forwardRemoteFileMessage(
                PC_ID,
                response(MESSAGE_REMOTE_FILE_LIST_RESULT, internalId)
                        .put("data", "private-data")
        );

        JsonNode error = deliveredTo(viewer);

        assertEquals(MESSAGE_REMOTE_FILE_ERROR, error.get("type").asString());
        assertEquals(REQUEST_ID, error.get("requestId").asString());
        assertFalse(error.has("data"));
    }

    @Test
    void onlyCurrentlyRegisteredAgentCanForwardResponse() throws Exception {
        var clientHandler = mock(WebSocketClientHandler.class);
        var registry = new AgentSessionRegistry();

        var handler = new AgentWebSocketHandler(
                clientHandler,
                registry,
                mock(AgentSessionService.class),
                sender,
                mock(WebRtcSignallingService.class),
                mapper
        );

        var oldAgent = viewer("old-agent");
        var currentAgent = viewer("current-agent");
        var unknownAgent = viewer("unknown-agent");

        registry.register(PC_ID, oldAgent);
        registry.register(PC_ID, currentAgent);

        ObjectNode json = response(
                MESSAGE_REMOTE_FILE_LIST_RESULT, "internal-id"
        ).put("pcId", 99L);

        TextMessage message = new TextMessage(json.toString());

        handler.handleMessage(oldAgent, message);
        handler.handleMessage(unknownAgent, message);

        verifyNoInteractions(clientHandler);

        handler.handleMessage(currentAgent, message);

        var captor = ArgumentCaptor.forClass(JsonNode.class);

        verify(clientHandler).forwardRemoteFileMessage(
                eq(PC_ID), captor.capture()
        );

        JsonNode forwarded = captor.getValue();

        assertEquals(
                MESSAGE_REMOTE_FILE_LIST_RESULT,
                forwarded.get("type").asString()
        );

        assertEquals(
                "internal-id",
                forwarded.get("requestId").asString()
        );

        assertTrue(forwarded.get("pcId").isIntegralNumber());

        assertEquals(
                99L,
                forwarded.get("pcId").asLong()
        );

        verifyNoMoreInteractions(clientHandler);
    }

    private WebSocketSession viewer(String id) {
        WebSocketSession viewer = mock(WebSocketSession.class);

        when(viewer.getId()).thenReturn(id);
        when(viewer.isOpen()).thenReturn(true);

        return viewer;
    }

    private WebSocketSession supportViewer(String id) {
        WebSocketSession viewer = viewer(id);

        when(sessions.getWatchContext(id, PC_ID))
                .thenReturn(supportContext());

        return viewer;
    }

    private ClientSessionService.WatchContext supportContext() {
        return new ClientSessionService.WatchContext(
                PROFILE_SUPPORT_OPERATOR_VIEW_CLIENT,
                OPERATOR, null, SESSION_ID
        );
    }

    private ObjectNode request() {
        return mapper.createObjectNode()
                .put("pcId", PC_ID)
                .put("requestId", REQUEST_ID)
                .put("path", "ROOTS");
    }

    private ObjectNode response(String type, String requestId) {
        return mapper.createObjectNode()
                .put("type", type)
                .put("requestId", requestId);
    }

    private String requestList(WebSocketSession viewer) throws Exception {
        files.handleRemoteFileList(
                viewer, request(),
                PROFILE_SUPPORT_OPERATOR_VIEW_CLIENT,
                OPERATOR, null, SESSION_ID
        );

        return captureInternalId();
    }

    private String captureInternalId() throws Exception {
        var captor = ArgumentCaptor.forClass(JsonNode.class);

        verify(agent).sendCommandToAgent(
                eq(PC_ID), captor.capture()
        );

        String result = captor.getValue().get("requestId").asString();

        clearInvocations(agent);

        return result;
    }

    private JsonNode deliveredTo(WebSocketSession viewer) throws Exception {
        var captor = ArgumentCaptor.forClass(TextMessage.class);

        verify(sender).send(eq(viewer), captor.capture());

        return mapper.readTree(captor.getValue().getPayload());
    }
}
