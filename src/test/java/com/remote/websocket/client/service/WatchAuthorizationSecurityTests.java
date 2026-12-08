package com.remote.websocket.client.service;

import com.remote.auth.event.AuthSessionRevokedEvent;
import com.remote.auth.service.AuthSessionSecurityService;
import com.remote.auth.service.AuthSessionSecurityService.ValidatedSessionAccess;
import com.remote.core.model.User;
import com.remote.pc.model.Pc;
import com.remote.remoteaccess.model.RemoteSession;
import com.remote.remoteaccess.repository.RemoteSessionRepository;
import com.remote.websocket.agent.AgentWebSocketHandler;
import com.remote.websocket.common.WebSocketMessageSender;
import com.remote.websocket.client.service.WatchAuthorizationService.AuthorizedWatch;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WatchAuthorizationSecurityTests {

    private static final Long PC_ID = 10L;
    private static final String EMAIL = "owner@remodesk.test";

    private RemoteSessionRepository repository;
    private AgentWebSocketHandler agent;
    private VideoStreamControlService video;
    private WebSocketMessageSender sender;
    private WatchAuthorizationService watchAuthorization;
    private AuthSessionSecurityService authSecurity;
    private WebRtcSignallingService signalling;

    private ClientViewerRegistry registry;
    private ClientSessionService sessions;
    private ActiveWatchRevocationService revocation;

    private User user;
    private Pc pc;
    private UUID authSessionId;
    private long nextHistoryId;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        repository = mock(RemoteSessionRepository.class);
        agent = mock(AgentWebSocketHandler.class);
        video = mock(VideoStreamControlService.class);
        sender = mock(WebSocketMessageSender.class);
        watchAuthorization = mock(WatchAuthorizationService.class);
        authSecurity = mock(AuthSessionSecurityService.class);
        signalling = mock(WebRtcSignallingService.class);

        registry = new ClientViewerRegistry();

        sessions = new ClientSessionService(
                repository,
                agent,
                video,
                sender,
                watchAuthorization,
                authSecurity
        );

        revocation = new ActiveWatchRevocationService(
                registry,
                sessions,
                signalling
        );

        user = mock(User.class);
        pc = mock(Pc.class);

        when(user.getEmail()).thenReturn(EMAIL);
        when(pc.getId()).thenReturn(PC_ID);
        when(pc.getName()).thenReturn("Security-Test-PC");

        authSessionId = UUID.randomUUID();
        nextHistoryId = 1L;

        doAnswer(invocation -> {
            registry.addViewer(
                    invocation.getArgument(0),
                    invocation.getArgument(1)
            );
            return null;
        }).when(video).viewerJoined(
                anyLong(),
                any(WebSocketSession.class)
        );

        doAnswer(invocation -> {
            registry.removeSessionEverywhere(
                    invocation.getArgument(0)
            );
            return null;
        }).when(video).viewerDisconnected(
                any(WebSocketSession.class)
        );
    }

    private WebSocketSession openWatch(
            String socketId,
            UUID sessionId,
            Instant expiresAt
    ) throws Exception {
        WebSocketSession socket = mock(WebSocketSession.class);

        when(socket.getId()).thenReturn(socketId);
        when(socket.isOpen()).thenReturn(true);

        long historyId = nextHistoryId++;

        RemoteSession history = mock(RemoteSession.class);

        when(history.getId()).thenReturn(historyId);
        when(repository.save(any(RemoteSession.class)))
                .thenReturn(history);
        when(repository.findById(historyId))
                .thenReturn(Optional.of(history));

        when(watchAuthorization.authorize(
                any(JsonNode.class),
                eq("personal")
        )).thenReturn(Optional.of(
                new AuthorizedWatch(
                        user,
                        pc,
                        "personal",
                        null,
                        null,
                        sessionId,
                        expiresAt
                )
        ));

        sessions.handleWatch(
                socket,
                objectMapper.createObjectNode()
                        .put("pcId", PC_ID)
                        .put("token", "test-token")
                        .put("mode", "Control"),
                "personal"
        );

        return socket;
    }

    private Instant futureExpiry() {
        return Instant.now().plusSeconds(300);
    }

    private Instant pastExpiry() {
        return Instant.now().minusSeconds(10);
    }

    private void validRenewal(
            String token,
            UUID sessionId,
            String email,
            Instant expiresAt
    ) {
        when(authSecurity.validateSessionAccess(token))
                .thenReturn(Optional.of(
                        new ValidatedSessionAccess(
                                sessionId,
                                email,
                                expiresAt
                        )
                ));
    }

    @Test
    void activeAuthorizationAllowsOnlyWatchedPc() throws Exception {
        var socket = openWatch(
                "viewer-1",
                authSessionId,
                futureExpiry()
        );

        assertTrue(sessions.isWatchingPc(socket.getId(), PC_ID));
        assertFalse(sessions.isWatchingPc(socket.getId(), 99L));
        assertFalse(sessions.isWatchingPc("unknown-viewer", PC_ID));
    }

    @Test
    void expiredAuthorizationDeniesAccess() throws Exception {
        var socket = openWatch(
                "viewer-1",
                authSessionId,
                pastExpiry()
        );

        assertFalse(sessions.isWatchingPc(socket.getId(), PC_ID));
    }

    @Test
    void sameSessionRenewalDoesNotRestartWatchOrHistory() throws Exception {
        var socket = openWatch(
                "viewer-1",
                authSessionId,
                futureExpiry()
        );

        Instant newExpiry = Instant.now().plusSeconds(900);

        validRenewal(
                "fresh-token",
                authSessionId,
                EMAIL,
                newExpiry
        );

        clearInvocations(repository, video, agent, sender);

        assertEquals(
                Optional.of(newExpiry),
                sessions.renewAuthorization(socket, "fresh-token")
        );

        assertTrue(sessions.isWatchingPc(socket.getId(), PC_ID));
        assertEquals(Set.of(socket), registry.getViewers(PC_ID));

        verifyNoInteractions(repository, video, agent, sender);
    }

    @Test
    void renewalFromDifferentAuthSessionIsDenied() throws Exception {
        var socket = openWatch(
                "viewer-1",
                authSessionId,
                futureExpiry()
        );

        validRenewal(
                "different-session-token",
                UUID.randomUUID(),
                EMAIL,
                futureExpiry()
        );

        assertTrue(sessions.renewAuthorization(
                socket,
                "different-session-token"
        ).isEmpty());
    }

    @Test
    void renewalFromDifferentUserIsDenied() throws Exception {
        var socket = openWatch(
                "viewer-1",
                authSessionId,
                futureExpiry()
        );

        validRenewal(
                "different-user-token",
                authSessionId,
                "another@remodesk.test",
                futureExpiry()
        );

        assertTrue(sessions.renewAuthorization(
                socket,
                "different-user-token"
        ).isEmpty());
    }

    @Test
    void invalidTokenCannotRenewAuthorization() throws Exception {
        var socket = openWatch(
                "viewer-1",
                authSessionId,
                futureExpiry()
        );

        when(authSecurity.validateSessionAccess("invalid-token"))
                .thenReturn(Optional.empty());

        assertTrue(sessions.renewAuthorization(
                socket,
                "invalid-token"
        ).isEmpty());
    }

    @Test
    void expiredWatchCannotBeRestoredByRenewal() throws Exception {
        var socket = openWatch(
                "viewer-1",
                authSessionId,
                pastExpiry()
        );

        validRenewal(
                "fresh-token",
                authSessionId,
                EMAIL,
                futureExpiry()
        );

        assertTrue(sessions.renewAuthorization(
                socket,
                "fresh-token"
        ).isEmpty());

        assertFalse(sessions.isWatchingPc(socket.getId(), PC_ID));
    }

    @Test
    void expiredNewAuthorizationIsDenied() throws Exception {
        var socket = openWatch(
                "viewer-1",
                authSessionId,
                futureExpiry()
        );

        validRenewal(
                "expired-token",
                authSessionId,
                EMAIL,
                pastExpiry()
        );

        assertTrue(sessions.renewAuthorization(
                socket,
                "expired-token"
        ).isEmpty());
    }

    @Test
    void logoutRevokesOnlyMatchingAuthSession() throws Exception {
        var first = openWatch(
                "viewer-1",
                authSessionId,
                futureExpiry()
        );

        var sameSession = openWatch(
                "viewer-2",
                authSessionId,
                futureExpiry()
        );

        var independent = openWatch(
                "viewer-3",
                UUID.randomUUID(),
                futureExpiry()
        );

        revocation.onAuthSessionRevoked(
                new AuthSessionRevokedEvent(authSessionId)
        );

        assertFalse(sessions.isWatchingPc(first.getId(), PC_ID));
        assertFalse(sessions.isWatchingPc(sameSession.getId(), PC_ID));
        assertTrue(sessions.isWatchingPc(independent.getId(), PC_ID));

        assertEquals(
                Set.of(independent),
                registry.getViewers(PC_ID)
        );

        verify(first).close(CloseStatus.POLICY_VIOLATION);
        verify(sameSession).close(CloseStatus.POLICY_VIOLATION);
        verify(independent, never()).close(any(CloseStatus.class));

        verify(signalling).closeForViewer(first);
        verify(signalling).closeForViewer(sameSession);
        verify(signalling, never()).closeForViewer(independent);
    }

    @Test
    void expirationSweepRevokesOnlyExpiredWatch() throws Exception {
        var expired = openWatch(
                "viewer-1",
                authSessionId,
                pastExpiry()
        );

        var active = openWatch(
                "viewer-2",
                UUID.randomUUID(),
                futureExpiry()
        );

        revocation.revokeExpiredAuthorizations();

        assertFalse(sessions.isWatchingPc(expired.getId(), PC_ID));
        assertTrue(sessions.isWatchingPc(active.getId(), PC_ID));

        assertEquals(
                Set.of(active),
                registry.getViewers(PC_ID)
        );

        verify(expired).close(CloseStatus.POLICY_VIOLATION);
        verify(active, never()).close(any(CloseStatus.class));

        verify(signalling).closeForViewer(expired);
        verify(signalling, never()).closeForViewer(active);
    }

    @Test
    void closedWatchCannotBeRenewed() throws Exception {
        var socket = openWatch(
                "viewer-1",
                authSessionId,
                futureExpiry()
        );

        sessions.closeSession(socket);

        validRenewal(
                "fresh-token",
                authSessionId,
                EMAIL,
                futureExpiry()
        );

        assertTrue(sessions.renewAuthorization(
                socket,
                "fresh-token"
        ).isEmpty());

        assertFalse(sessions.isWatchingPc(socket.getId(), PC_ID));
        assertTrue(registry.getViewers(PC_ID).isEmpty());
    }

    private WebSocketSession openEducationWatch(
            String socketId,
            String username,
            Long educationSessionId
    ) throws Exception {
        return openEducationWatch(
                socketId,
                username,
                educationSessionId,
                "education_student"
        );
    }

    private WebSocketSession openEducationWatch(
            String socketId,
            String username,
            Long educationSessionId,
            String profile
    ) throws Exception {
        WebSocketSession socket = mock(WebSocketSession.class);

        when(socket.getId()).thenReturn(socketId);
        when(socket.isOpen()).thenReturn(true);

        User student = mock(User.class);
        when(student.getEmail()).thenReturn(username);

        long historyId = nextHistoryId++;

        RemoteSession history = mock(RemoteSession.class);

        when(history.getId()).thenReturn(historyId);

        when(repository.save(any(RemoteSession.class)))
                .thenReturn(history);

        when(repository.findById(historyId))
                .thenReturn(Optional.of(history));

        when(watchAuthorization.authorize(
                any(JsonNode.class),
                eq(profile)
        )).thenReturn(Optional.of(
                new AuthorizedWatch(
                        student,
                        pc,
                        profile,
                        educationSessionId,
                        null,
                        UUID.randomUUID(),
                        futureExpiry()
                )
        ));

        sessions.handleWatch(
                socket,
                objectMapper.createObjectNode()
                        .put("pcId", PC_ID)
                        .put("token", "test-token")
                        .put("mode", "Education"),
                profile
        );

        assertTrue(sessions.isWatchingPc(socketId, PC_ID));

        return socket;
    }

    @Test
    void targetedEducationRevocationPreservesOtherViewers() throws Exception {
        var first = openEducationWatch(
                "student-1-tab-1", "first@example.test", 100L);

        var secondTab = openEducationWatch(
                "student-1-tab-2", "first@example.test", 100L);

        var anotherStudent = openEducationWatch(
                "student-2", "second@example.test", 100L);

        var anotherSession = openEducationWatch(
                "another-session", "first@example.test", 101L);

        var personal = openWatch(
                "personal-viewer", authSessionId, futureExpiry());

        revocation.onEducationWatchRevoked(
                new EducationWatchRevokedEvent(
                        100L, PC_ID, "first@example.test")
        );

        assertFalse(sessions.isWatchingPc(first.getId(), PC_ID));
        assertFalse(sessions.isWatchingPc(secondTab.getId(), PC_ID));

        assertNull(sessions.getWatchContext(first.getId(), PC_ID));
        assertNull(sessions.getWatchContext(secondTab.getId(), PC_ID));

        assertTrue(sessions.isWatchingPc(anotherStudent.getId(), PC_ID));
        assertTrue(sessions.isWatchingPc(anotherSession.getId(), PC_ID));
        assertTrue(sessions.isWatchingPc(personal.getId(), PC_ID));

        assertEquals(
                Set.of(anotherStudent, anotherSession, personal),
                registry.getViewers(PC_ID)
        );

        verify(signalling).closeForViewer(first);
        verify(signalling).closeForViewer(secondTab);

        verify(signalling, never()).closeForViewer(anotherStudent);
        verify(signalling, never()).closeForViewer(anotherSession);
        verify(signalling, never()).closeForViewer(personal);
    }

    @Test
    void finishedEducationSessionRevokesOnlyItsStudents() throws Exception {
        var first = openEducationWatch(
                "student-1", "first@example.test", 100L);

        var second = openEducationWatch(
                "student-2", "second@example.test", 100L);

        var anotherSession = openEducationWatch(
                "student-3", "third@example.test", 101L);

        var personal = openWatch(
                "personal-viewer", authSessionId, futureExpiry());

        revocation.onEducationWatchRevoked(
                new EducationWatchRevokedEvent(100L, PC_ID)
        );

        assertFalse(sessions.isWatchingPc(first.getId(), PC_ID));
        assertFalse(sessions.isWatchingPc(second.getId(), PC_ID));

        assertTrue(sessions.isWatchingPc(anotherSession.getId(), PC_ID));
        assertTrue(sessions.isWatchingPc(personal.getId(), PC_ID));

        assertEquals(
                Set.of(anotherSession, personal),
                registry.getViewers(PC_ID)
        );

        verify(signalling).closeForViewer(first);
        verify(signalling).closeForViewer(second);

        verify(signalling, never()).closeForViewer(anotherSession);
        verify(signalling, never()).closeForViewer(personal);
    }

    @Test
    void targetedTeacherRevocationPreservesIndependentViewers() throws Exception {
        String teacher = "teacher@example.test";
        String profile = "education_teacher_view_student";

        var first = openEducationWatch(
                "teacher-tab-1", teacher, 100L, profile);

        var secondTab = openEducationWatch(
                "teacher-tab-2", teacher, 100L, profile);

        var anotherTeacher = openEducationWatch(
                "another-teacher", "other@example.test", 100L, profile);

        var anotherSession = openEducationWatch(
                "another-session", teacher, 101L, profile);

        var personal = openWatch(
                "personal-owner", authSessionId, futureExpiry());

        clearInvocations(signalling, sender);

        revocation.onEducationWatchRevoked(
                new EducationWatchRevokedEvent(
                        100L, PC_ID, teacher)
        );

        assertFalse(sessions.isWatchingPc(first.getId(), PC_ID));
        assertFalse(sessions.isWatchingPc(secondTab.getId(), PC_ID));

        assertNull(sessions.getWatchContext(first.getId(), PC_ID));
        assertNull(sessions.getWatchContext(secondTab.getId(), PC_ID));

        assertTrue(sessions.isWatchingPc(
                anotherTeacher.getId(), PC_ID));

        assertTrue(sessions.isWatchingPc(
                anotherSession.getId(), PC_ID));

        assertTrue(sessions.isWatchingPc(
                personal.getId(), PC_ID));

        assertEquals(
                Set.of(anotherTeacher, anotherSession, personal),
                registry.getViewers(PC_ID)
        );

        verify(signalling).closeForViewer(first);
        verify(signalling).closeForViewer(secondTab);

        verify(signalling, never()).closeForViewer(anotherTeacher);
        verify(signalling, never()).closeForViewer(anotherSession);
        verify(signalling, never()).closeForViewer(personal);

        verify(sender).send(
                eq(first),
                any(org.springframework.web.socket.TextMessage.class)
        );

        verify(sender).send(
                eq(secondTab),
                any(org.springframework.web.socket.TextMessage.class)
        );

        verifyNoMoreInteractions(sender);
    }

    @Test
    void bulkEducationRevocationIncludesTeacherViewingProfile() throws Exception {
        String profile = "education_teacher_view_student";

        var teacher = openEducationWatch(
                "teacher-viewer", "teacher@example.test", 100L, profile);

        var student = openEducationWatch(
                "student-viewer", "student@example.test", 100L);

        var independent = openEducationWatch(
                "independent-teacher", "teacher@example.test", 101L, profile);

        var personal = openWatch(
                "personal-owner", authSessionId, futureExpiry());

        revocation.onEducationWatchRevoked(
                new EducationWatchRevokedEvent(100L, PC_ID)
        );

        assertFalse(sessions.isWatchingPc(teacher.getId(), PC_ID));
        assertFalse(sessions.isWatchingPc(student.getId(), PC_ID));

        assertNull(sessions.getWatchContext(teacher.getId(), PC_ID));
        assertNull(sessions.getWatchContext(student.getId(), PC_ID));

        assertTrue(sessions.isWatchingPc(independent.getId(), PC_ID));
        assertTrue(sessions.isWatchingPc(personal.getId(), PC_ID));

        assertEquals(
                Set.of(independent, personal),
                registry.getViewers(PC_ID)
        );

        verify(signalling).closeForViewer(teacher);
        verify(signalling).closeForViewer(student);

        verify(signalling, never()).closeForViewer(independent);
        verify(signalling, never()).closeForViewer(personal);
    }

    @Test
    void teacherRevocationClosesOnlyMatchingRealSignallingBridge() throws Exception {
        String teacher = "teacher@example.test";

        var teacherViewer = openEducationWatch(
                "teacher-viewer",
                teacher,
                100L,
                "education_teacher_view_student"
        );

        var personalViewer = openWatch(
                "personal-owner",
                authSessionId,
                futureExpiry()
        );

        var agentRegistry = mock(
                com.remote.websocket.agent.service.AgentSessionRegistry.class
        );

        WebSocketSession agentSocket = mock(WebSocketSession.class);

        when(agentSocket.getId()).thenReturn("agent-socket");
        when(agentSocket.isOpen()).thenReturn(true);
        when(agentRegistry.getByPcId(PC_ID)).thenReturn(agentSocket);

        WebRtcSignallingService realSignalling =
                new WebRtcSignallingService(
                        sessions,
                        agentRegistry,
                        sender,
                        objectMapper
                );

        ActiveWatchRevocationService realRevocation =
                new ActiveWatchRevocationService(
                        registry,
                        sessions,
                        realSignalling
                );

        String teacherConnectionId =
                realSignalling.open(teacherViewer, PC_ID);

        String personalConnectionId =
                realSignalling.open(personalViewer, PC_ID);

        assertNotNull(teacherConnectionId);
        assertNotNull(personalConnectionId);
        assertNotEquals(teacherConnectionId, personalConnectionId);

        clearInvocations(sender);

        realRevocation.onEducationWatchRevoked(
                new EducationWatchRevokedEvent(
                        100L, PC_ID, teacher
                )
        );

        assertFalse(sessions.isWatchingPc(
                teacherViewer.getId(), PC_ID));

        assertTrue(sessions.isWatchingPc(
                personalViewer.getId(), PC_ID));

        assertEquals(
                Set.of(personalViewer),
                registry.getViewers(PC_ID)
        );

        var captor = org.mockito.ArgumentCaptor.forClass(
                org.springframework.web.socket.TextMessage.class
        );

        verify(sender).send(
                eq(agentSocket),
                captor.capture()
        );

        JsonNode closeCommand = objectMapper.readTree(
                captor.getValue().getPayload()
        );

        assertEquals(
                "webrtc_signal_close",
                closeCommand.get("type").asString()
        );

        assertEquals(
                teacherConnectionId,
                closeCommand.get("viewerId").asString()
        );

        var signal = objectMapper.createObjectNode()
                .put("type", "list");

        assertFalse(realSignalling.fromViewer(
                teacherViewer,
                teacherConnectionId,
                signal
        ));

        assertNull(realSignalling.open(
                teacherViewer,
                PC_ID
        ));

        assertTrue(realSignalling.fromViewer(
                personalViewer,
                personalConnectionId,
                signal
        ));

        var agentResponse = objectMapper.createObjectNode();

        agentResponse.put("viewerId", teacherConnectionId);
        agentResponse.set("payload", signal);

        assertFalse(realSignalling.fromAgent(
                agentSocket, agentResponse));

        agentResponse.put("viewerId", personalConnectionId);

        assertTrue(realSignalling.fromAgent(
                agentSocket, agentResponse));
    }

    @Test
    void signallingFailureDoesNotPreserveRevokedAuthorization() throws Exception {
        var student = openEducationWatch(
                "student-1", "first@example.test", 100L);

        doThrow(new IllegalStateException("Test signalling failure"))
                .when(signalling).closeForViewer(student);

        revocation.onEducationWatchRevoked(
                new EducationWatchRevokedEvent(
                        100L, PC_ID, "first@example.test")
        );

        assertFalse(sessions.isWatchingPc(student.getId(), PC_ID));
        assertNull(sessions.getWatchContext(student.getId(), PC_ID));
        assertTrue(registry.getViewers(PC_ID).isEmpty());

        verify(signalling).closeForViewer(student);
    }

    @Test
    void supportRevocationPreservesIndependentViewers() throws Exception {
        var first = openSupportWatch("support-tab-1", 100L);
        var second = openSupportWatch("support-tab-2", 100L);
        var anotherSupport = openSupportWatch("another-support", 101L);

        var education = openEducationWatch(
                "education-viewer", "student@example.test", 100L
        );

        var personal = openWatch(
                "personal-owner", authSessionId, futureExpiry()
        );

        assertEquals(
                100L,
                sessions.getWatchContext(first.getId(), PC_ID)
                        .supportSessionId()
        );

        assertNull(
                sessions.getWatchContext(first.getId(), PC_ID)
                        .educationSessionId()
        );

        clearInvocations(signalling, sender);

        revocation.onSupportWatchRevoked(
                new SupportWatchRevokedEvent(100L, PC_ID)
        );

        assertFalse(sessions.isWatchingPc(first.getId(), PC_ID));
        assertFalse(sessions.isWatchingPc(second.getId(), PC_ID));

        assertNull(sessions.getWatchContext(first.getId(), PC_ID));
        assertNull(sessions.getWatchContext(second.getId(), PC_ID));

        assertTrue(sessions.isWatchingPc(anotherSupport.getId(), PC_ID));
        assertTrue(sessions.isWatchingPc(education.getId(), PC_ID));
        assertTrue(sessions.isWatchingPc(personal.getId(), PC_ID));

        assertEquals(
                Set.of(anotherSupport, education, personal),
                registry.getViewers(PC_ID)
        );

        verify(signalling).closeForViewer(first);
        verify(signalling).closeForViewer(second);
        verifyNoMoreInteractions(signalling);

        verify(sender).send(
                eq(first),
                any(org.springframework.web.socket.TextMessage.class)
        );

        verify(sender).send(
                eq(second),
                any(org.springframework.web.socket.TextMessage.class)
        );

        verifyNoMoreInteractions(sender);
    }

    @Test
    void supportRevocationClosesOnlyMatchingRealSignallingBridge() throws Exception {
        var operator = openSupportWatch("support-operator", 100L);

        var personal = openWatch(
                "personal-owner", authSessionId, futureExpiry()
        );

        var agentRegistry = mock(
                com.remote.websocket.agent.service.AgentSessionRegistry.class
        );

        WebSocketSession agentSocket = mock(WebSocketSession.class);

        when(agentSocket.getId()).thenReturn("agent-socket");
        when(agentSocket.isOpen()).thenReturn(true);
        when(agentRegistry.getByPcId(PC_ID)).thenReturn(agentSocket);

        WebRtcSignallingService realSignalling =
                new WebRtcSignallingService(
                        sessions,
                        agentRegistry,
                        sender,
                        objectMapper
                );

        ActiveWatchRevocationService realRevocation =
                new ActiveWatchRevocationService(
                        registry,
                        sessions,
                        realSignalling
                );

        String supportConnectionId =
                realSignalling.open(operator, PC_ID);

        String personalConnectionId =
                realSignalling.open(personal, PC_ID);

        assertNotNull(supportConnectionId);
        assertNotNull(personalConnectionId);
        assertNotEquals(supportConnectionId, personalConnectionId);

        clearInvocations(sender);

        realRevocation.onSupportWatchRevoked(
                new SupportWatchRevokedEvent(100L, PC_ID)
        );

        assertFalse(sessions.isWatchingPc(operator.getId(), PC_ID));
        assertTrue(sessions.isWatchingPc(personal.getId(), PC_ID));

        assertEquals(
                Set.of(personal),
                registry.getViewers(PC_ID)
        );

        var captor = org.mockito.ArgumentCaptor.forClass(
                org.springframework.web.socket.TextMessage.class
        );

        verify(sender).send(
                eq(agentSocket),
                captor.capture()
        );

        JsonNode closeCommand = objectMapper.readTree(
                captor.getValue().getPayload()
        );

        assertEquals(
                "webrtc_signal_close",
                closeCommand.get("type").asString()
        );

        assertEquals(
                supportConnectionId,
                closeCommand.get("viewerId").asString()
        );

        var signal = objectMapper.createObjectNode()
                .put("type", "list");

        assertFalse(realSignalling.fromViewer(
                operator, supportConnectionId, signal
        ));

        assertNull(realSignalling.open(operator, PC_ID));

        assertTrue(realSignalling.fromViewer(
                personal, personalConnectionId, signal
        ));

        var agentResponse = objectMapper.createObjectNode();

        agentResponse.put("viewerId", supportConnectionId);
        agentResponse.set("payload", signal);

        assertFalse(realSignalling.fromAgent(
                agentSocket, agentResponse
        ));

        agentResponse.put("viewerId", personalConnectionId);

        assertTrue(realSignalling.fromAgent(
                agentSocket, agentResponse
        ));
    }

    @Test
    void supportSignallingFailureDoesNotPreserveAuthorization() throws Exception {
        var operator = openSupportWatch("support-operator", 100L);

        doThrow(new IllegalStateException("Test support signalling failure"))
                .when(signalling).closeForViewer(operator);

        revocation.onSupportWatchRevoked(
                new SupportWatchRevokedEvent(100L, PC_ID)
        );

        assertFalse(sessions.isWatchingPc(operator.getId(), PC_ID));
        assertNull(sessions.getWatchContext(operator.getId(), PC_ID));
        assertTrue(registry.getViewers(PC_ID).isEmpty());

        verify(signalling).closeForViewer(operator);
    }

    private WebSocketSession openSupportWatch(
            String socketId,
            Long supportSessionId
    ) throws Exception {
        WebSocketSession socket = mock(WebSocketSession.class);

        when(socket.getId()).thenReturn(socketId);
        when(socket.isOpen()).thenReturn(true);

        User operator = mock(User.class);

        when(operator.getEmail())
                .thenReturn("operator@example.test");

        long historyId = nextHistoryId++;

        RemoteSession history = mock(RemoteSession.class);

        when(history.getId()).thenReturn(historyId);

        when(repository.save(any(RemoteSession.class)))
                .thenReturn(history);

        when(repository.findById(historyId))
                .thenReturn(Optional.of(history));

        String profile = "support_operator_view_client";

        when(watchAuthorization.authorize(
                any(JsonNode.class),
                eq(profile)
        )).thenReturn(Optional.of(
                new AuthorizedWatch(
                        operator,
                        pc,
                        profile,
                        null,
                        supportSessionId,
                        UUID.randomUUID(),
                        futureExpiry()
                )
        ));

        sessions.handleWatch(
                socket,
                objectMapper.createObjectNode()
                        .put("pcId", PC_ID)
                        .put("token", "test-token")
                        .put("mode", "Control"),
                profile
        );

        assertTrue(sessions.isWatchingPc(socketId, PC_ID));

        return socket;
    }
}
