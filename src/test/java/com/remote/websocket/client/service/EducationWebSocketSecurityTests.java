package com.remote.websocket.client.service;

import com.remote.education.service.EducationControlService;
import com.remote.service.SessionPermissionService;
import com.remote.support.service.SupportSessionService;
import com.remote.websocket.agent.AgentWebSocketHandler;
import com.remote.websocket.common.WebSocketMessageSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import static com.remote.common.ServerConstants.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EducationWebSocketSecurityTests {

    private static final String STUDENT = "student@example.test";
    private static final Long SESSION_ID = 100L;
    private static final Long PC_ID = 10L;

    private EducationControlService educationControlService;
    private AgentWebSocketHandler agent;
    private WebSocketMessageSender sender;
    private WebSocketSession viewer;

    private CommandAuthorizationService commandService;
    private RemoteFileWebSocketService fileService;
    private ObjectMapper mapper;

    @BeforeEach
    void setUp() {
        educationControlService = mock(EducationControlService.class);
        agent = mock(AgentWebSocketHandler.class);
        sender = mock(WebSocketMessageSender.class);
        viewer = mock(WebSocketSession.class);

        SupportSessionService supportService =
                mock(SupportSessionService.class);

        mapper = new ObjectMapper();

        commandService = new CommandAuthorizationService(
                mock(SessionPermissionService.class),
                educationControlService,
                supportService
        );

        fileService = new RemoteFileWebSocketService(
                agent,
                educationControlService,
                supportService,
                sender,
                mapper,
                mock(ClientSessionService.class)
        );
    }

    @Test
    void controlCommandUsesServerSessionId() {
        ObjectNode json = mapper.createObjectNode();
        json.put("pcId", PC_ID);

        when(educationControlService.hasAuthorizedControl(
                STUDENT, SESSION_ID, PC_ID, false
        )).thenReturn(true);

        assertTrue(commandService.isAllowed(
                PROFILE_EDUCATION_STUDENT,
                ACTION_MOUSE_MOVE,
                STUDENT,
                PC_ID,
                SESSION_ID,
                null,
                json
        ));

        verify(educationControlService).hasAuthorizedControl(
                STUDENT, SESSION_ID, PC_ID, false
        );
    }

    @Test
    void clientEducationCodeCannotOverrideServerAuthorization() {
        ObjectNode json = mapper.createObjectNode();
        json.put("pcId", PC_ID);
        json.put("educationCode", "654321");

        when(educationControlService.hasAuthorizedControl(
                STUDENT, SESSION_ID, PC_ID, false
        )).thenReturn(false);

        assertFalse(commandService.isAllowed(
                PROFILE_EDUCATION_STUDENT,
                ACTION_MOUSE_MOVE,
                STUDENT,
                PC_ID,
                SESSION_ID,
                null,
                json
        ));

        verify(educationControlService).hasAuthorizedControl(
                STUDENT, SESSION_ID, PC_ID, false
        );

        verifyNoMoreInteractions(educationControlService);
    }

    @Test
    void unsupportedEducationActionIsDenied() {
        ObjectNode json = mapper.createObjectNode();
        json.put("pcId", PC_ID);

        assertFalse(commandService.isAllowed(
                PROFILE_EDUCATION_STUDENT,
                ACTION_GAMEPAD_CONNECT,
                STUDENT,
                PC_ID,
                SESSION_ID,
                null,
                json
        ));

        verifyNoInteractions(educationControlService);
    }

    @Test
    void deniedFileListIsNotSentToAgent() throws Exception {
        ObjectNode json = fileRequest();

        fileService.handleRemoteFileList(
                viewer,
                json,
                PROFILE_EDUCATION_STUDENT,
                STUDENT,
                SESSION_ID,
                null
        );

        verify(educationControlService).hasAuthorizedControl(
                STUDENT, SESSION_ID, PC_ID, true
        );

        verifyNoInteractions(agent);
        verify(sender).send(eq(viewer), any(TextMessage.class));
    }

    @Test
    void deniedFileDownloadIsNotSentToAgent() throws Exception {
        ObjectNode json = fileRequest();

        fileService.handleRemoteFileDownload(
                viewer,
                json,
                PROFILE_EDUCATION_STUDENT,
                STUDENT,
                SESSION_ID,
                null
        );

        verify(educationControlService).hasAuthorizedControl(
                STUDENT, SESSION_ID, PC_ID, true
        );

        verifyNoInteractions(agent);
        verify(sender).send(eq(viewer), any(TextMessage.class));
    }

    @Test
    void authorizedFileListCanBeSentToAgent() throws Exception {
        when(educationControlService.hasAuthorizedControl(
                STUDENT, SESSION_ID, PC_ID, true
        )).thenReturn(true);

        fileService.handleRemoteFileList(
                viewer,
                fileRequest(),
                PROFILE_EDUCATION_STUDENT,
                STUDENT,
                SESSION_ID,
                null
        );

        verify(educationControlService).hasAuthorizedControl(
                STUDENT, SESSION_ID, PC_ID, true
        );

        verify(agent).sendCommandToAgent(
                eq(PC_ID), any(ObjectNode.class)
        );

        verifyNoInteractions(sender);
    }

    @Test
    void authorizedFileDownloadCanBeSentToAgent() throws Exception {
        when(educationControlService.hasAuthorizedControl(
                STUDENT, SESSION_ID, PC_ID, true
        )).thenReturn(true);

        fileService.handleRemoteFileDownload(
                viewer,
                fileRequest(),
                PROFILE_EDUCATION_STUDENT,
                STUDENT,
                SESSION_ID,
                null
        );

        verify(educationControlService).hasAuthorizedControl(
                STUDENT, SESSION_ID, PC_ID, true
        );

        verify(agent).sendCommandToAgent(
                eq(PC_ID), any(ObjectNode.class)
        );

        verifyNoInteractions(sender);
    }

    @Test
    void teacherViewingStudentCannotControlMouse() {
        ObjectNode json = mapper.createObjectNode();
        json.put("pcId", PC_ID);

        String teacher = "teacher@example.test";

        when(educationControlService.hasAuthorizedControl(
                teacher, SESSION_ID, PC_ID, false
        )).thenReturn(true);

        assertFalse(commandService.isAllowed(
                "education_teacher_view_student",
                ACTION_MOUSE_MOVE,
                teacher,
                PC_ID,
                SESSION_ID,
                null,
                json
        ));
    }

    @Test
    void teacherViewingStudentCannotConnectGamepad() {
        ObjectNode json = mapper.createObjectNode();
        json.put("pcId", PC_ID);

        assertFalse(commandService.isAllowed(
                "education_teacher_view_student",
                ACTION_GAMEPAD_CONNECT,
                "teacher@example.test",
                PC_ID,
                SESSION_ID,
                null,
                json
        ));
    }

    @Test
    void teacherViewingStudentCannotListFiles() throws Exception {
        String teacher = "teacher@example.test";

        when(educationControlService.hasAuthorizedControl(
                teacher, SESSION_ID, PC_ID, true
        )).thenReturn(true);

        fileService.handleRemoteFileList(
                viewer,
                fileRequest(),
                "education_teacher_view_student",
                teacher,
                SESSION_ID,
                null
        );

        verifyNoInteractions(agent);
        verify(sender).send(eq(viewer), any(TextMessage.class));
    }

    @Test
    void teacherViewingStudentCannotDownloadFiles() throws Exception {
        String teacher = "teacher@example.test";

        when(educationControlService.hasAuthorizedControl(
                teacher, SESSION_ID, PC_ID, true
        )).thenReturn(true);

        fileService.handleRemoteFileDownload(
                viewer,
                fileRequest(),
                "education_teacher_view_student",
                teacher,
                SESSION_ID,
                null
        );

        verifyNoInteractions(agent);
        verify(sender).send(eq(viewer), any(TextMessage.class));
    }

    private ObjectNode fileRequest() {
        ObjectNode json = mapper.createObjectNode();
        json.put("pcId", PC_ID);
        json.put("requestId", "security-test");
        json.put("educationCode", "654321");
        json.put("path", "security-test.txt");
        return json;
    }
}
