package com.remote.websocket.client.service;

import com.remote.auth.service.AuthSessionSecurityService;
import com.remote.auth.service.AuthSessionSecurityService.ValidatedSessionAccess;
import com.remote.core.model.User;
import com.remote.core.repository.UserRepository;
import com.remote.education.model.EducationParticipantStatus;
import com.remote.education.model.EducationSession;
import com.remote.education.model.EducationSessionParticipant;
import com.remote.education.model.EducationSessionStatus;
import com.remote.education.repository.EducationSessionParticipantRepository;
import com.remote.education.repository.EducationSessionRepository;
import com.remote.pc.model.Pc;
import com.remote.pc.repository.PcRepository;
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

class EducationTeacherWatchAuthorizationTests {

    private static final String TEACHER = "teacher@example.test";
    private static final String STUDENT = "student@example.test";
    private static final String CODE = "123456";
    private static final String PROFILE = "education_teacher_view_student";

    private static final Long SESSION_ID = 100L;
    private static final Long PC_ID = 20L;
    private static final Long OTHER_PC_ID = 21L;

    private EducationSessionParticipantRepository participants;
    private WatchAuthorizationService service;

    private User teacher;
    private User student;
    private Pc pc;
    private EducationSession session;
    private EducationSessionParticipant participant;

    private UUID authSessionId;
    private Instant expiresAt;

    private final ObjectMapper mapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        AuthSessionSecurityService authSecurity =
                mock(AuthSessionSecurityService.class);

        UserRepository users = mock(UserRepository.class);
        PcRepository pcs = mock(PcRepository.class);

        EducationSessionRepository educationSessions =
                mock(EducationSessionRepository.class);

        participants =
                mock(EducationSessionParticipantRepository.class);

        SupportSessionRepository supportSessions =
                mock(SupportSessionRepository.class);

        service = new WatchAuthorizationService(
                authSecurity,
                users,
                pcs,
                educationSessions,
                participants,
                supportSessions
        );

        teacher = mock(User.class);

        when(teacher.getId()).thenReturn(1L);
        when(teacher.getUsername()).thenReturn(TEACHER);
        when(teacher.getEmail()).thenReturn(TEACHER);
        when(teacher.isEnabled()).thenReturn(true);
        when(teacher.isAccountNonLocked()).thenReturn(true);
        when(teacher.isAccountNonExpired()).thenReturn(true);
        when(teacher.isCredentialsNonExpired()).thenReturn(true);

        student = mock(User.class);

        when(student.getId()).thenReturn(2L);
        when(student.getUsername()).thenReturn(STUDENT);
        when(student.getEmail()).thenReturn(STUDENT);

        pc = mock(Pc.class);

        when(pc.getId()).thenReturn(PC_ID);
        when(pc.getUser()).thenReturn(student);

        Pc otherPc = mock(Pc.class);

        when(otherPc.getId()).thenReturn(OTHER_PC_ID);
        when(otherPc.getUser()).thenReturn(student);

        session = new EducationSession();
        session.setId(SESSION_ID);
        session.setSessionCode(CODE);
        session.setTeacher(teacher);
        session.setStatus(EducationSessionStatus.ACTIVE);
        session.setAllowStudentScreenShare(true);

        participant = new EducationSessionParticipant();
        participant.setId(200L);
        participant.setEducationSession(session);
        participant.setStudent(student);
        participant.setStatus(EducationParticipantStatus.APPROVED);
        participant.setScreenSharePcId(PC_ID);
        participant.setScreenShareActive(true);

        authSessionId = UUID.randomUUID();
        expiresAt = Instant.now().plusSeconds(300);

        when(authSecurity.validateSessionAccess("test-token"))
                .thenReturn(Optional.of(
                        new ValidatedSessionAccess(
                                authSessionId,
                                TEACHER,
                                expiresAt
                        )
                ));

        when(users.findByEmail(TEACHER))
                .thenReturn(Optional.of(teacher));

        when(pcs.findById(PC_ID))
                .thenReturn(Optional.of(pc));

        when(pcs.findById(OTHER_PC_ID))
                .thenReturn(Optional.of(otherPc));

        when(educationSessions.findBySessionCode(CODE))
                .thenReturn(Optional.of(session));

        when(participants.findByEducationSessionAndStudent(
                session, student
        )).thenReturn(Optional.of(participant));
    }

    @Test
    void teacherCanWatchConsentedStudentPc() {
        var result = service.authorize(
                watchRequest(PC_ID),
                PROFILE
        ).orElseThrow();

        assertSame(teacher, result.user());
        assertSame(pc, result.pc());
        assertEquals(PROFILE, result.profile());
        assertEquals(SESSION_ID, result.educationSessionId());
        assertNull(result.supportSessionId());
        assertEquals(authSessionId, result.authSessionId());
        assertEquals(expiresAt, result.expiresAt());

        verify(participants)
                .findByEducationSessionAndStudent(session, student);
    }

    @Test
    void teacherCannotWatchWithoutStudentConsent() {
        participant.setScreenShareActive(false);
        participant.setScreenSharePcId(null);

        assertDenied(PC_ID);
    }

    @Test
    void pendingScreenShareRequestDoesNotAuthorizeWatch() {
        participant.setScreenShareRequested(true);
        participant.setScreenShareActive(false);

        assertDenied(PC_ID);
    }

    @Test
    void consentDoesNotAuthorizeAnotherPcOfSameStudent() {
        assertDenied(OTHER_PC_ID);
    }

    @Test
    void unrelatedTeacherCannotWatchStudent() {
        User anotherTeacher = mock(User.class);

        when(anotherTeacher.getId()).thenReturn(3L);

        session.setTeacher(anotherTeacher);

        assertDenied(PC_ID);
    }

    @Test
    void waitingStudentCannotBeWatched() {
        participant.setStatus(EducationParticipantStatus.WAITING);

        assertDenied(PC_ID);
    }

    @Test
    void departedOrRejectedStudentCannotBeWatched() {
        participant.setStatus(EducationParticipantStatus.LEFT);

        assertDenied(PC_ID);

        participant.setStatus(EducationParticipantStatus.REJECTED);

        assertDenied(PC_ID);
    }

    @Test
    void finishedSessionCannotAuthorizeScreenShare() {
        session.finish();

        assertDenied(PC_ID);
    }

    @Test
    void disabledScreenShareCannotAuthorizeWatch() {
        session.setAllowStudentScreenShare(false);

        assertDenied(PC_ID);
    }

    @Test
    void pcOwnerMustBeSessionParticipant() {
        when(participants.findByEducationSessionAndStudent(
                session, student
        )).thenReturn(Optional.empty());

        assertDenied(PC_ID);
    }

    @Test
    void missingEducationCodeCannotAuthorizeWatch() {
        ObjectNode json = watchRequest(PC_ID);
        json.remove("educationCode");

        assertTrue(service.authorize(json, PROFILE).isEmpty());
    }

    private ObjectNode watchRequest(Long pcId) {
        ObjectNode json = mapper.createObjectNode();

        json.put("pcId", pcId);
        json.put("token", "test-token");
        json.put("educationCode", CODE);
        json.put("mode", "Education");

        return json;
    }

    private void assertDenied(Long pcId) {
        assertTrue(
                service.authorize(watchRequest(pcId), PROFILE)
                        .isEmpty()
        );
    }
}