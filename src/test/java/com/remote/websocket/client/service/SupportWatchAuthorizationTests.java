package com.remote.websocket.client.service;

import com.remote.auth.service.AuthSessionSecurityService;
import com.remote.auth.service.AuthSessionSecurityService.ValidatedSessionAccess;
import com.remote.core.model.User;
import com.remote.core.repository.UserRepository;
import com.remote.education.repository.EducationSessionParticipantRepository;
import com.remote.education.repository.EducationSessionRepository;
import com.remote.pc.model.Pc;
import com.remote.pc.repository.PcRepository;
import com.remote.support.model.SupportSession;
import com.remote.support.model.SupportSessionStatus;
import com.remote.support.repository.SupportSessionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SupportWatchAuthorizationTests {

    private static final String OPERATOR = "operator@example.test";
    private static final String CODE = "123456";
    private static final String PROFILE = "support_operator_view_client";

    private static final Long SESSION_ID = 100L;
    private static final Long PC_ID = 20L;
    private static final Long OTHER_PC_ID = 21L;

    private AuthSessionSecurityService authSecurity;
    private SupportSessionRepository supportSessions;
    private WatchAuthorizationService service;

    private User operator;
    private User client;
    private Pc pc;
    private SupportSession session;

    private UUID authSessionId;
    private Instant expiresAt;

    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        authSecurity = mock(AuthSessionSecurityService.class);
        supportSessions = mock(SupportSessionRepository.class);

        UserRepository users = mock(UserRepository.class);
        PcRepository pcs = mock(PcRepository.class);

        service = new WatchAuthorizationService(
                authSecurity,
                users,
                pcs,
                mock(EducationSessionRepository.class),
                mock(EducationSessionParticipantRepository.class),
                supportSessions
        );

        operator = mock(User.class);

        when(operator.getId()).thenReturn(1L);
        when(operator.getEmail()).thenReturn(OPERATOR);
        when(operator.getUsername()).thenReturn(OPERATOR);
        when(operator.isEnabled()).thenReturn(true);
        when(operator.isAccountNonLocked()).thenReturn(true);
        when(operator.isAccountNonExpired()).thenReturn(true);
        when(operator.isCredentialsNonExpired()).thenReturn(true);

        client = mock(User.class);

        when(client.getId()).thenReturn(2L);

        pc = mock(Pc.class);

        when(pc.getId()).thenReturn(PC_ID);
        when(pc.getUser()).thenReturn(client);

        Pc otherPc = mock(Pc.class);

        when(otherPc.getId()).thenReturn(OTHER_PC_ID);
        when(otherPc.getUser()).thenReturn(client);

        session = new SupportSession();

        session.setId(SESSION_ID);
        session.setSessionCode(CODE);
        session.setOperator(operator);
        session.setClient(client);
        session.setClientPc(pc);
        session.setStatus(SupportSessionStatus.ACTIVE);
        session.setScreenSharing(true);

        authSessionId = UUID.randomUUID();
        expiresAt = Instant.now().plusSeconds(300);

        when(authSecurity.validateSessionAccess("test-token"))
                .thenReturn(Optional.of(
                        new ValidatedSessionAccess(
                                authSessionId,
                                OPERATOR,
                                expiresAt
                        )
                ));

        when(users.findByEmail(OPERATOR))
                .thenReturn(Optional.of(operator));

        when(pcs.findById(PC_ID))
                .thenReturn(Optional.of(pc));

        when(pcs.findById(OTHER_PC_ID))
                .thenReturn(Optional.of(otherPc));

        when(supportSessions.findBySessionCode(CODE))
                .thenReturn(Optional.of(session));
    }

    @Test
    void operatorCanWatchConsentedClientPc() {
        session.setControlAllowed(false);

        var result = service.authorize(
                watchRequest(PC_ID)
                        .put("supportSessionId", 999L),
                PROFILE
        ).orElseThrow();

        assertSame(operator, result.user());
        assertSame(pc, result.pc());

        assertEquals(PROFILE, result.profile());
        assertEquals(SESSION_ID, result.supportSessionId());

        assertNull(result.educationSessionId());

        assertEquals(authSessionId, result.authSessionId());
        assertEquals(expiresAt, result.expiresAt());

        verify(supportSessions).findBySessionCode(CODE);
    }

    @Test
    void operatorCannotWatchWithoutClientConsent() {
        session.setScreenSharing(false);

        assertDenied(PC_ID);
    }

    @Test
    void consentDoesNotAuthorizeAnotherPcOfSameClient() {
        assertDenied(OTHER_PC_ID);
    }

    @Test
    void unrelatedOperatorCannotWatchClient() {
        User anotherOperator = mock(User.class);

        when(anotherOperator.getId()).thenReturn(3L);

        session.setOperator(anotherOperator);

        assertDenied(PC_ID);
    }

    @Test
    void inactiveSessionsCannotAuthorizeWatch() {
        SupportSessionStatus[] statuses = {
                SupportSessionStatus.WAITING_CLIENT,
                SupportSessionStatus.FINISHED,
                SupportSessionStatus.CANCELLED
        };

        for (SupportSessionStatus status : statuses) {
            session.setStatus(status);

            assertDenied(PC_ID);
        }
    }

    @Test
    void missingSupportCodeCannotAuthorizeWatch() {
        ObjectNode json = watchRequest(PC_ID);

        json.remove("supportCode");

        assertTrue(
                service.authorize(json, PROFILE).isEmpty()
        );

        verifyNoInteractions(supportSessions);
    }

    @Test
    void incorrectSupportCodeCannotAuthorizeWatch() {
        ObjectNode json = watchRequest(PC_ID)
                .put("supportCode", "654321");

        assertTrue(
                service.authorize(json, PROFILE).isEmpty()
        );

        verify(supportSessions)
                .findBySessionCode("654321");
    }

    @Test
    void incompleteSupportSessionCannotAuthorizeWatch() {
        session.setClient(null);

        assertDenied(PC_ID);

        session.setClient(client);
        session.setClientPc(null);

        assertDenied(PC_ID);
    }

    @Test
    void invalidAuthSessionCannotAuthorizeWatch() {
        when(authSecurity.validateSessionAccess("test-token"))
                .thenReturn(Optional.empty());

        assertDenied(PC_ID);

        verifyNoInteractions(supportSessions);
    }

    private ObjectNode watchRequest(Long pcId) {
        return mapper.createObjectNode()
                .put("pcId", pcId)
                .put("token", "test-token")
                .put("supportCode", CODE)
                .put("mode", "Control");
    }

    private void assertDenied(Long pcId) {
        assertTrue(
                service.authorize(
                        watchRequest(pcId),
                        PROFILE
                ).isEmpty()
        );
    }
}
