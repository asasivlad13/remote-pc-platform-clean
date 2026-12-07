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
}
