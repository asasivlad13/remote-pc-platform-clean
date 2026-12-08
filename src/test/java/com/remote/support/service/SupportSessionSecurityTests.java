package com.remote.support.service;

import com.remote.core.exception.BusinessException;
import com.remote.core.model.User;
import com.remote.core.repository.UserRepository;
import com.remote.pc.model.Pc;
import com.remote.pc.model.PcStatus;
import com.remote.pc.repository.PcRepository;
import org.springframework.http.HttpStatus;
import com.remote.support.model.SupportSession;
import com.remote.support.model.SupportSessionStatus;
import com.remote.support.repository.SupportSessionRepository;
import com.remote.websocket.client.service.SupportWatchRevokedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SupportSessionSecurityTests {

    private static final String CODE = "123456";
    private static final String OPERATOR = "operator@example.test";
    private static final String CLIENT = "client@example.test";
    private static final String STRANGER = "stranger@example.test";

    private SupportSessionRepository sessions;
    private UserRepository users;
    private PcRepository pcs;
    private ApplicationEventPublisher events;
    private SupportSessionService service;
    private SupportSession session;

    @BeforeEach
    void setUp() {
        sessions = mock(SupportSessionRepository.class);
        users = mock(UserRepository.class);
        pcs = mock(PcRepository.class);
        events = mock(ApplicationEventPublisher.class);

        service = new SupportSessionService(sessions, users, pcs, events);

        User operator = mock(User.class);
        when(operator.getId()).thenReturn(1L);
        when(operator.getUsername()).thenReturn(OPERATOR);

        User client = mock(User.class);
        when(client.getId()).thenReturn(2L);
        when(client.getUsername()).thenReturn(CLIENT);

        User stranger = mock(User.class);
        when(stranger.getId()).thenReturn(3L);

        session = new SupportSession();
        session.setId(100L);
        session.setSessionCode(CODE);
        session.setTitle("Support security test");
        session.setOperator(operator);
        session.setClient(client);
        session.setStatus(SupportSessionStatus.ACTIVE);

        when(users.findByUsername(OPERATOR))
                .thenReturn(Optional.of(operator));

        when(users.findByUsername(CLIENT))
                .thenReturn(Optional.of(client));

        when(users.findByUsername(STRANGER))
                .thenReturn(Optional.of(stranger));

        when(sessions.findBySessionCode(CODE))
                .thenReturn(Optional.of(session));

        when(sessions.findById(100L))
                .thenReturn(Optional.of(session));
    }

    @Test
    void operatorCanReadOwnSupportSession() {
        var response = service.getByCode(OPERATOR, CODE);

        assertEquals(100L, response.id());
        assertEquals(1L, response.operatorId());
        assertEquals(2L, response.clientId());
        assertEquals(CODE, response.sessionCode());

        verify(sessions, never()).save(any());
        verifyNoInteractions(events);
    }

    @Test
    void connectedClientCanReadOwnSupportSession() {
        var response = service.getByCode(CLIENT, CODE);

        assertEquals(100L, response.id());
        assertEquals(2L, response.clientId());
        assertEquals(SupportSessionStatus.ACTIVE, response.status());

        verify(sessions, never()).save(any());
        verifyNoInteractions(events);
    }

    @Test
    void strangerCannotReadActiveSupportSession() {
        assertThrows(
                BusinessException.class,
                () -> service.getByCode(STRANGER, CODE)
        );

        verify(sessions, never()).save(any());
        verifyNoInteractions(events);
    }

    @Test
    void operatorCanReadSessionWaitingForClient() {
        session.setClient(null);
        session.setStatus(SupportSessionStatus.WAITING_CLIENT);

        var response = service.getByCode(OPERATOR, CODE);

        assertNull(response.clientId());
        assertEquals(SupportSessionStatus.WAITING_CLIENT, response.status());
    }

    @Test
    void unconnectedClientCannotReadWaitingSession() {
        session.setClient(null);
        session.setStatus(SupportSessionStatus.WAITING_CLIENT);

        assertThrows(
                BusinessException.class,
                () -> service.getByCode(CLIENT, CODE)
        );

        verify(sessions, never()).save(any());
        verifyNoInteractions(events);
    }

    @Test
    void participantsCannotReadFinishedSession() {
        session.finish();

        assertThrows(
                BusinessException.class,
                () -> service.getByCode(OPERATOR, CODE)
        );

        assertThrows(
                BusinessException.class,
                () -> service.getByCode(CLIENT, CODE)
        );
    }

    @Test
    void unknownSessionCannotBeRead() {
        when(sessions.findBySessionCode("999999"))
                .thenReturn(Optional.empty());

        assertThrows(
                BusinessException.class,
                () -> service.getByCode(OPERATOR, "999999")
        );
    }

    @Test
    void clientCanJoinWithExplicitlySelectedOnlinePc() {
        prepareWaitingSession();

        Pc selectedPc = mock(Pc.class);
        when(selectedPc.getId()).thenReturn(20L);
        when(selectedPc.getStatus()).thenReturn(PcStatus.ONLINE);

        when(pcs.findByIdAndUser_Email(20L, CLIENT))
                .thenReturn(Optional.of(selectedPc));

        when(sessions.save(session)).thenReturn(session);

        var response = service.join(CLIENT, CODE, 20L);

        assertEquals(20L, response.clientPcId());
        assertEquals(2L, response.clientId());
        assertEquals(SupportSessionStatus.ACTIVE, response.status());
        assertFalse(session.isScreenSharing());
        assertFalse(session.isControlAllowed());
        assertFalse(session.isControlRequested());

        verify(sessions).save(session);
        verify(pcs).findByIdAndUser_Email(20L, CLIENT);
        verifyNoInteractions(events);
    }

    @Test
    void clientCannotJoinWithForeignPc() {
        prepareWaitingSession();

        when(pcs.findByIdAndUser_Email(99L, CLIENT))
                .thenReturn(Optional.empty());

        BusinessException error = assertThrows(
                BusinessException.class,
                () -> service.join(CLIENT, CODE, 99L)
        );

        assertEquals(HttpStatus.FORBIDDEN, error.getStatus());
        assertEquals("SUPPORT_PC_ACCESS_FORBIDDEN", error.getCode());
        assertWaitingSessionUnchanged();
    }

    @Test
    void clientCannotJoinWithOfflinePc() {
        prepareWaitingSession();

        Pc offlinePc = mock(Pc.class);
        when(offlinePc.getStatus()).thenReturn(PcStatus.OFFLINE);

        when(pcs.findByIdAndUser_Email(20L, CLIENT))
                .thenReturn(Optional.of(offlinePc));

        BusinessException error = assertThrows(
                BusinessException.class,
                () -> service.join(CLIENT, CODE, 20L)
        );

        assertEquals(HttpStatus.CONFLICT, error.getStatus());
        assertEquals("CLIENT_PC_OFFLINE", error.getCode());
        assertWaitingSessionUnchanged();
    }

    @Test
    void operatorCannotJoinOwnSessionAsClient() {
        prepareWaitingSession();

        assertThrows(
                BusinessException.class,
                () -> service.join(OPERATOR, CODE, 20L)
        );

        verifyNoInteractions(pcs);
        assertWaitingSessionUnchanged();
    }

    @Test
    void anotherClientCannotReplaceActiveSessionPc() {
        Pc existingPc = mock(Pc.class);
        session.setClientPc(existingPc);

        assertThrows(
                BusinessException.class,
                () -> service.join(STRANGER, CODE, 99L)
        );

        assertSame(existingPc, session.getClientPc());
        assertEquals(2L, session.getClient().getId());
        assertEquals(SupportSessionStatus.ACTIVE, session.getStatus());

        verifyNoInteractions(pcs, events);
        verify(sessions, never()).save(any());
    }

    private void prepareWaitingSession() {
        session.setClient(null);
        session.setClientPc(null);
        session.setStatus(SupportSessionStatus.WAITING_CLIENT);
    }

    private void assertWaitingSessionUnchanged() {
        assertNull(session.getClient());
        assertNull(session.getClientPc());
        assertEquals(SupportSessionStatus.WAITING_CLIENT, session.getStatus());

        verify(sessions, never()).save(any());
        verifyNoInteractions(events);
    }

    @Test
    void clientCanEnableScreenSharing() {
        prepareActivePc();

        var response = service.setScreenSharing(CLIENT, CODE, true);

        assertTrue(response.screenSharing());
        assertFalse(response.controlAllowed());
        assertFalse(response.controlRequested());

        verify(sessions).save(session);
        verifyNoInteractions(events);
    }

    @Test
    void operatorCannotEnableClientScreenSharing() {
        prepareActivePc();

        BusinessException error = assertThrows(
                BusinessException.class,
                () -> service.setScreenSharing(OPERATOR, CODE, true)
        );

        assertEquals(HttpStatus.FORBIDDEN, error.getStatus());
        assertFalse(session.isScreenSharing());

        verify(sessions, never()).save(any());
        verifyNoInteractions(events);
    }

    @Test
    void operatorCannotRequestControlWithoutScreenSharing() {
        prepareActivePc();

        assertThrows(
                BusinessException.class,
                () -> service.requestControl(OPERATOR, CODE)
        );

        assertFalse(session.isControlRequested());
        assertFalse(session.isControlAllowed());

        verify(sessions, never()).save(any());
    }

    @Test
    void clientCannotAllowControlWithoutRequest() {
        prepareActivePc();
        session.setScreenSharing(true);

        assertThrows(
                BusinessException.class,
                () -> service.allowControl(CLIENT, CODE)
        );

        assertFalse(session.isControlAllowed());

        verify(sessions, never()).save(any());
    }

    @Test
    void operatorCannotApproveOwnControlRequest() {
        prepareActivePc();
        session.setScreenSharing(true);
        session.setControlRequested(true);

        BusinessException error = assertThrows(
                BusinessException.class,
                () -> service.allowControl(OPERATOR, CODE)
        );

        assertEquals(HttpStatus.FORBIDDEN, error.getStatus());
        assertFalse(session.isControlAllowed());

        verify(sessions, never()).save(any());
    }

    @Test
    void clientCanGrantAndRevokeOperatorControl() {
        prepareActivePc();

        service.setScreenSharing(CLIENT, CODE, true);
        service.requestControl(OPERATOR, CODE);

        assertTrue(session.isControlRequested());
        assertNotNull(session.getControlRequestedAt());
        assertFalse(service.hasOperatorControl(OPERATOR, 100L, 20L));

        service.allowControl(CLIENT, CODE);

        assertTrue(session.isControlAllowed());
        assertNotNull(session.getControlAllowedAt());
        assertTrue(service.hasOperatorControl(OPERATOR, 100L, 20L));

        service.denyControl(CLIENT, CODE);

        assertTrue(session.isScreenSharing());
        assertFalse(session.isControlRequested());
        assertFalse(session.isControlAllowed());
        assertNull(session.getControlRequestedAt());
        assertNull(session.getControlAllowedAt());
        assertFalse(service.hasOperatorControl(OPERATOR, 100L, 20L));

        verifyNoInteractions(events);
    }

    @Test
    void hidingScreenRevokesWatchAndControlPermissions() {
        prepareGrantedControl();

        service.setScreenSharing(CLIENT, CODE, false);

        assertSupportPermissionsCleared();
        assertEquals(SupportSessionStatus.ACTIVE, session.getStatus());
        assertFalse(service.hasOperatorControl(OPERATOR, 100L, 20L));

        verify(events).publishEvent(
                new SupportWatchRevokedEvent(100L, 20L)
        );

        verifyNoMoreInteractions(events);
    }

    @Test
    void finishingSessionRevokesWatchAndControlPermissions() {
        prepareGrantedControl();

        service.finish(CLIENT, CODE);

        assertEquals(SupportSessionStatus.FINISHED, session.getStatus());
        assertNotNull(session.getFinishedAt());
        assertSupportPermissionsCleared();
        assertFalse(service.hasOperatorControl(OPERATOR, 100L, 20L));

        verify(events).publishEvent(
                new SupportWatchRevokedEvent(100L, 20L)
        );

        verifyNoMoreInteractions(events);
    }

    @Test
    void strangerCannotFinishSupportSession() {
        prepareGrantedControl();

        BusinessException error = assertThrows(
                BusinessException.class,
                () -> service.finish(STRANGER, CODE)
        );

        assertEquals(HttpStatus.FORBIDDEN, error.getStatus());
        assertEquals(SupportSessionStatus.ACTIVE, session.getStatus());
        assertTrue(session.isScreenSharing());
        assertTrue(session.isControlAllowed());

        verify(sessions, never()).save(any());
        verifyNoInteractions(events);
    }

    @Test
    void controlPermissionIsRestrictedToOperatorAndSelectedPc() {
        prepareGrantedControl();

        assertTrue(service.hasOperatorControl(OPERATOR, 100L, 20L));
        assertFalse(service.hasOperatorControl(OPERATOR, 100L, 99L));
        assertFalse(service.hasOperatorControl(STRANGER, 100L, 20L));
        assertFalse(service.hasOperatorControl(CLIENT, 100L, 20L));
        assertFalse(service.hasOperatorControl(OPERATOR, 999999L, 20L));

        verify(sessions, never()).save(any());
        verifyNoInteractions(events);
    }

    private void prepareActivePc() {
        Pc pc = mock(Pc.class);
        when(pc.getId()).thenReturn(20L);
        when(pc.getStatus()).thenReturn(PcStatus.ONLINE);

        session.setClientPc(pc);
        session.setStatus(SupportSessionStatus.ACTIVE);

        when(sessions.save(session)).thenReturn(session);
    }

    private void prepareGrantedControl() {
        prepareActivePc();

        session.setScreenSharing(true);
        session.setControlRequested(true);
        session.setControlAllowed(true);
        session.setControlRequestedAt(java.time.Instant.now());
        session.setControlAllowedAt(java.time.Instant.now());
    }

    private void assertSupportPermissionsCleared() {
        assertFalse(session.isScreenSharing());
        assertFalse(session.isControlRequested());
        assertFalse(session.isControlAllowed());
        assertNull(session.getControlRequestedAt());
        assertNull(session.getControlAllowedAt());
    }
}
