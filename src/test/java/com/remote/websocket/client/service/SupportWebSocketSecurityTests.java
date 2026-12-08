package com.remote.websocket.client.service;

import com.remote.education.service.EducationControlService;
import com.remote.service.SessionPermissionService;
import com.remote.support.service.SupportSessionService;
import com.remote.websocket.agent.AgentWebSocketHandler;
import com.remote.websocket.client.WebSocketClientHandler;
import com.remote.websocket.common.WebSocketMessageSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import static com.remote.common.ServerConstants.*;
import static org.mockito.Mockito.*;

class SupportWebSocketSecurityTests {

    private static final String OPERATOR = "operator@example.test";
    private static final Long SESSION_ID = 100L;
    private static final Long PC_ID = 20L;

    private SupportSessionService supportService;
    private ClientSessionService sessions;
    private CommandDispatchService dispatch;
    private AgentWebSocketHandler agent;
    private WebSocketMessageSender sender;
    private WebSocketSession viewer;
    private WebSocketClientHandler handler;
    private ObjectMapper mapper;

    @BeforeEach
    void setUp() {
        supportService = mock(SupportSessionService.class);
        sessions = mock(ClientSessionService.class);
        dispatch = mock(CommandDispatchService.class);
        agent = mock(AgentWebSocketHandler.class);
        sender = mock(WebSocketMessageSender.class);
        viewer = mock(WebSocketSession.class);

        when(viewer.getId()).thenReturn("support-viewer");
        when(viewer.isOpen()).thenReturn(true);

        mapper = new ObjectMapper();

        SessionPermissionService permissions =
                mock(SessionPermissionService.class);

        EducationControlService education =
                mock(EducationControlService.class);

        CommandAuthorizationService authorization =
                new CommandAuthorizationService(
                        permissions, education, supportService
                );

        RemoteFileWebSocketService files =
                new RemoteFileWebSocketService(
                        agent, education, supportService, sender, mapper, sessions
                );

        handler = new WebSocketClientHandler(
                permissions,
                sessions,
                files,
                authorization,
                mock(ClientBroadcastService.class),
                dispatch,
                sender,
                mock(WebRtcSignallingService.class),
                mapper
        );

        when(sessions.getWatchContext("support-viewer", PC_ID))
                .thenReturn(new ClientSessionService.WatchContext(
                        PROFILE_SUPPORT_OPERATOR_VIEW_CLIENT,
                        OPERATOR,
                        null,
                        SESSION_ID
                ));
    }

    @Test
    void authorizedOperatorCanControlSelectedPc() throws Exception {
        allowControl();

        send("command");

        verify(supportService).hasOperatorControl(
                OPERATOR, SESSION_ID, PC_ID
        );

        verify(dispatch).dispatch(
                eq(PC_ID), any(ObjectNode.class)
        );

        verifyNoInteractions(sender);
    }

    @Test
    void forgedSupportCodeCannotGrantControl() throws Exception {
        send("command");

        verify(supportService).hasOperatorControl(
                OPERATOR, SESSION_ID, PC_ID
        );

        verifyNoMoreInteractions(supportService);
        verifyNoInteractions(dispatch, agent);
        verify(sender).send(eq(viewer), any(TextMessage.class));
    }

    @Test
    void forgedSupportCodeCannotGrantFileListAccess() throws Exception {
        send("remote_file_list");

        verify(supportService).hasOperatorControl(
                OPERATOR, SESSION_ID, PC_ID
        );

        verifyNoMoreInteractions(supportService);
        verifyNoInteractions(agent);
        verify(sender).send(eq(viewer), any(TextMessage.class));
    }

    @Test
    void forgedSupportCodeCannotGrantFileDownloadAccess() throws Exception {
        send("remote_file_download");

        verify(supportService).hasOperatorControl(
                OPERATOR, SESSION_ID, PC_ID
        );

        verifyNoMoreInteractions(supportService);
        verifyNoInteractions(agent);
        verify(sender).send(eq(viewer), any(TextMessage.class));
    }

    @Test
    void authorizedOperatorCanListFiles() throws Exception {
        allowControl();

        send("remote_file_list");

        verify(supportService).hasOperatorControl(
                OPERATOR, SESSION_ID, PC_ID
        );

        verify(agent).sendCommandToAgent(
                eq(PC_ID), any(ObjectNode.class)
        );

        verifyNoInteractions(sender);
    }

    @Test
    void authorizedOperatorCanDownloadFiles() throws Exception {
        allowControl();

        send("remote_file_download");

        verify(supportService).hasOperatorControl(
                OPERATOR, SESSION_ID, PC_ID
        );

        verify(agent).sendCommandToAgent(
                eq(PC_ID), any(ObjectNode.class)
        );

        verifyNoInteractions(sender);
    }

    @Test
    void commandsWithoutAuthorizedWatchAreDenied() throws Exception {
        when(sessions.getWatchContext("support-viewer", PC_ID))
                .thenReturn(null);

        send("command");
        send("remote_file_list");
        send("remote_file_download");

        verifyNoInteractions(supportService, dispatch, agent);
        verify(sender, times(3))
                .send(eq(viewer), any(TextMessage.class));
    }

    @Test
    void missingTrustedSupportSessionIdCannotBeReplacedByPayload() throws Exception {
        when(sessions.getWatchContext("support-viewer", PC_ID))
                .thenReturn(new ClientSessionService.WatchContext(
                        PROFILE_SUPPORT_OPERATOR_VIEW_CLIENT,
                        OPERATOR,
                        null,
                        null
                ));

        send("command");
        send("remote_file_list");
        send("remote_file_download");

        verifyNoInteractions(supportService, dispatch, agent);
        verify(sender, times(3))
                .send(eq(viewer), any(TextMessage.class));
    }

    private void allowControl() {
        when(supportService.hasOperatorControl(
                OPERATOR, SESSION_ID, PC_ID
        )).thenReturn(true);
    }

    private void send(String type) throws Exception {
        ObjectNode json = mapper.createObjectNode()
                .put("type", type)
                .put("pcId", PC_ID)
                .put("action", ACTION_MOUSE_MOVE)
                .put("profile", PROFILE_PERSONAL)
                .put("supportCode", "654321")
                .put("supportSessionId", 999L)
                .put("requestId", "support-test-request")
                .put("path", "ROOTS");

        handler.handleMessage(
                viewer,
                new TextMessage(json.toString())
        );
    }
}