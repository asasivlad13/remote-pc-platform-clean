package com.remote.education.service;

import com.remote.core.exception.BusinessException;
import com.remote.core.model.User;
import com.remote.core.repository.UserRepository;
import com.remote.education.dto.EducationSessionResponse;
import com.remote.education.model.EducationParticipantStatus;
import com.remote.education.model.EducationSession;
import com.remote.education.model.EducationSessionParticipant;
import com.remote.education.model.EducationSessionStatus;
import com.remote.education.repository.EducationSessionParticipantRepository;
import com.remote.education.repository.EducationSessionRepository;
import com.remote.pc.model.Pc;
import com.remote.pc.repository.PcRepository;
import com.remote.websocket.client.service.EducationWatchRevokedEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EducationSessionAccessTests {

    private static final String CODE = "123456";
    private static final String TEACHER = "teacher@example.test";
    private static final String STUDENT = "student@example.test";
    private static final String STRANGER = "stranger@example.test";

    private EducationSessionRepository sessionRepository;
    private EducationSessionParticipantRepository participantRepository;
    private EducationSessionService service;
    private ApplicationEventPublisher eventPublisher;

    private EducationSession session;
    private EducationSessionParticipant participant;
    private User student;

    @BeforeEach
    void setUp() {
        sessionRepository = mock(EducationSessionRepository.class);
        participantRepository = mock(EducationSessionParticipantRepository.class);

        UserRepository userRepository = mock(UserRepository.class);
        PcRepository pcRepository = mock(PcRepository.class);
        eventPublisher = mock(ApplicationEventPublisher.class);

        service = new EducationSessionService(
                sessionRepository,
                userRepository,
                pcRepository,
                participantRepository,
                eventPublisher
        );

        User teacher = mock(User.class);
        when(teacher.getId()).thenReturn(1L);
        when(teacher.getUsername()).thenReturn(TEACHER);

        student = mock(User.class);
        when(student.getId()).thenReturn(2L);
        when(student.getUsername()).thenReturn(STUDENT);

        User stranger = mock(User.class);
        when(stranger.getId()).thenReturn(3L);

        when(userRepository.findByUsername(TEACHER))
                .thenReturn(Optional.of(teacher));

        when(userRepository.findByUsername(STUDENT))
                .thenReturn(Optional.of(student));

        when(userRepository.findByUsername(STRANGER))
                .thenReturn(Optional.of(stranger));

        Pc teacherPc = mock(Pc.class);
        when(teacherPc.getId()).thenReturn(10L);
        when(teacherPc.getName()).thenReturn("Teacher-PC");
        when(teacherPc.getWebrtcUrl()).thenReturn("http://127.0.0.1:8443");
        when(teacherPc.getStreamName()).thenReturn("desktop");
        when(teacherPc.getScreenWidth()).thenReturn(1920);
        when(teacherPc.getScreenHeight()).thenReturn(1080);

        session = new EducationSession();
        session.setId(100L);
        session.setSessionCode(CODE);
        session.setTitle("Education security test");
        session.setTeacher(teacher);
        session.setTeacherDisplayName("Teacher");
        session.setTeacherPc(teacherPc);
        session.setStatus(EducationSessionStatus.ACTIVE);
        session.setMaxStudents(30);
        session.setAllowStudentControl(true);
        session.setAllowFileTransfer(true);
        session.setAllowStudentScreenShare(true);

        participant = new EducationSessionParticipant();
        participant.setEducationSession(session);
        participant.setStudent(student);
        participant.setStatus(EducationParticipantStatus.APPROVED);

        when(sessionRepository.findBySessionCode(CODE))
                .thenReturn(Optional.of(session));

        when(participantRepository.findByEducationSessionAndStudent(session, student))
                .thenReturn(Optional.of(participant));
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void teacherCanReadOwnSession() {
        assertFullResponse(service.getByCodeResponse(TEACHER, CODE));
    }

    @Test
    void approvedStudentCanReadActiveSession() {
        assertFullResponse(service.getByCodeResponse(STUDENT, CODE));
    }

    @Test
    void waitingStudentReceivesRestrictedResponse() {
        participant.setStatus(EducationParticipantStatus.WAITING);

        assertRestrictedResponse(service.getByCodeResponse(STUDENT, CODE));
    }

    @Test
    void approvedStudentReceivesRestrictedFinishedSession() {
        session.finish();

        EducationSessionResponse response =
                service.getByCodeResponse(STUDENT, CODE);

        assertRestrictedResponse(response);
        assertEquals("FINISHED", response.status());
        assertNotNull(response.finishedAt());
    }

    @Test
    void rejectedStudentCannotReadSession() {
        participant.setStatus(EducationParticipantStatus.REJECTED);

        assertThrows(BusinessException.class,
                () -> service.getByCodeResponse(STUDENT, CODE));
    }

    @Test
    void departedStudentCannotReadSession() {
        participant.setStatus(EducationParticipantStatus.LEFT);

        assertThrows(BusinessException.class,
                () -> service.getByCodeResponse(STUDENT, CODE));
    }

    @Test
    void strangerCannotReadSession() {
        assertThrows(BusinessException.class,
                () -> service.getByCodeResponse(STRANGER, CODE));
    }

    @Test
    void missingSessionReturnsSameErrorAsUnauthorizedSession() {
        BusinessException unauthorized = assertThrows(
                BusinessException.class,
                () -> service.getByCodeResponse(STRANGER, CODE)
        );

        BusinessException missing = assertThrows(
                BusinessException.class,
                () -> service.getByCodeResponse(STRANGER, "999999")
        );

        assertEquals(missing.getMessage(), unauthorized.getMessage());
    }

    @Test
    void waitingStudentRestoresRestrictedActiveSession() {
        participant.setStatus(EducationParticipantStatus.WAITING);
        authenticateStudent();

        assertRestrictedResponse(
                service.getMyActiveStudentSession().orElseThrow()
        );
    }

    @Test
    void approvedStudentRestoresFullActiveSession() {
        authenticateStudent();

        assertFullResponse(
                service.getMyActiveStudentSession().orElseThrow()
        );
    }

    @Test
    void finishedSessionIsNotRestoredAsActive() {
        session.finish();
        authenticateStudent();

        assertTrue(service.getMyActiveStudentSession().isEmpty());
    }

    @Test
    void finishingSessionClearsPermissionsAndRevokesBothDirections() {
        prepareFinishSession();

        participant.setId(200L);
        participant.setHasControl(true);
        participant.setControlGrantedAt(Instant.now());
        participant.setScreenShareActive(true);
        participant.setScreenSharePcId(20L);
        participant.setScreenShareStartedAt(Instant.now());

        EducationSessionParticipant pending =
                new EducationSessionParticipant();

        pending.setId(201L);
        pending.setEducationSession(session);
        pending.setStudent(mock(User.class));
        pending.setStatus(EducationParticipantStatus.APPROVED);
        pending.setControlRequested(true);
        pending.setControlRequestedAt(Instant.now());
        pending.setScreenShareRequested(true);
        pending.setScreenSharePcId(21L);
        pending.setScreenShareRequestedAt(Instant.now());

        Instant joinedAt = Instant.now().minusSeconds(300);

        participant.setJoinedAt(joinedAt);
        pending.setJoinedAt(joinedAt);

        when(participantRepository.findByEducationSessionOrderByJoinedAtAsc(
                session
        )).thenReturn(List.of(participant, pending));

        EducationSession result =
                service.finishSession(TEACHER, CODE);

        assertSame(session, result);
        assertEquals(EducationSessionStatus.FINISHED, result.getStatus());
        assertNotNull(result.getFinishedAt());

        assertPermissionsCleared(participant);
        assertPermissionsCleared(pending);

        assertEquals(200L, participant.getId());
        assertEquals(201L, pending.getId());

        assertEquals(joinedAt, participant.getJoinedAt());
        assertEquals(joinedAt, pending.getJoinedAt());

        assertEquals(
                EducationParticipantStatus.APPROVED,
                participant.getStatus()
        );

        assertEquals(
                EducationParticipantStatus.APPROVED,
                pending.getStatus()
        );

        verify(participantRepository).save(participant);
        verify(participantRepository).save(pending);
        verify(sessionRepository).save(session);

        verify(eventPublisher).publishEvent(
                new EducationWatchRevokedEvent(
                        100L, 20L, TEACHER
                )
        );

        verify(eventPublisher).publishEvent(
                new EducationWatchRevokedEvent(
                        100L, 10L
                )
        );

        verifyNoMoreInteractions(eventPublisher);
    }

    @Test
    void repeatedSessionFinishDoesNotPublishRevocationAgain() {
        prepareFinishSession();

        session.finish();

        Instant finishedAt = session.getFinishedAt();

        EducationSession result =
                service.finishSession(TEACHER, CODE);

        assertSame(session, result);
        assertEquals(EducationSessionStatus.FINISHED, result.getStatus());
        assertEquals(finishedAt, result.getFinishedAt());

        verify(participantRepository, never())
                .findByEducationSessionOrderByJoinedAtAsc(any());

        verify(participantRepository, never()).save(any());

        verifyNoInteractions(eventPublisher);
    }

    @Test
    void unrelatedUserCannotFinishSessionOrRevokePermissions() {
        prepareFinishSession();

        participant.setHasControl(true);
        participant.setScreenShareActive(true);
        participant.setScreenSharePcId(20L);

        assertThrows(BusinessException.class,
                () -> service.finishSession(STRANGER, CODE));

        assertEquals(EducationSessionStatus.ACTIVE, session.getStatus());
        assertTrue(participant.isHasControl());
        assertTrue(participant.isScreenShareActive());
        assertEquals(20L, participant.getScreenSharePcId());

        verify(sessionRepository, never()).save(any());
        verify(participantRepository, never()).save(any());

        verifyNoInteractions(eventPublisher);
    }

    private void prepareFinishSession() {
        when(sessionRepository.findBySessionCodeForUpdate(CODE))
                .thenReturn(Optional.of(session));

        when(sessionRepository.save(session))
                .thenReturn(session);
    }

    private void assertPermissionsCleared(
            EducationSessionParticipant target
    ) {
        assertFalse(target.isHasControl());
        assertFalse(target.isControlRequested());
        assertNull(target.getControlGrantedAt());
        assertNull(target.getControlRequestedAt());

        assertFalse(target.isScreenShareActive());
        assertFalse(target.isScreenShareRequested());
        assertNull(target.getScreenSharePcId());
        assertNull(target.getScreenShareRequestedAt());
        assertNull(target.getScreenShareStartedAt());
    }

    private void authenticateStudent() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        STUDENT,
                        null,
                        List.of()
                )
        );

        when(participantRepository.findFirstByStudentAndStatusInOrderByJoinedAtDesc(
                student,
                List.of(
                        EducationParticipantStatus.WAITING,
                        EducationParticipantStatus.APPROVED
                )
        )).thenReturn(Optional.of(participant));
    }

    private void assertFullResponse(EducationSessionResponse response) {
        assertEquals(100L, response.id());
        assertEquals(CODE, response.sessionCode());
        assertEquals(TEACHER, response.teacherUsername());
        assertEquals("Teacher", response.teacherDisplayName());
        assertEquals(10L, response.teacherPcId());
        assertEquals("Teacher-PC", response.teacherPcName());
        assertEquals("http://127.0.0.1:8443", response.teacherPcWebrtcUrl());
        assertEquals("desktop", response.teacherPcStreamName());
        assertEquals(1920, response.teacherPcScreenWidth());
        assertEquals(1080, response.teacherPcScreenHeight());
        assertEquals(30, response.maxStudents());
        assertEquals(Boolean.TRUE, response.allowStudentControl());
        assertEquals(Boolean.TRUE, response.allowFileTransfer());
        assertEquals(Boolean.TRUE, response.allowStudentScreenShare());
    }

    private void assertRestrictedResponse(EducationSessionResponse response) {
        assertEquals(CODE, response.sessionCode());
        assertEquals(session.getTitle(), response.title());
        assertEquals(session.getStatus().name(), response.status());
        assertEquals(session.getCreatedAt(), response.createdAt());

        assertNull(response.id());
        assertNull(response.teacherUsername());
        assertNull(response.teacherDisplayName());
        assertNull(response.teacherPcId());
        assertNull(response.teacherPcName());
        assertNull(response.teacherPcWebrtcUrl());
        assertNull(response.teacherPcStreamName());
        assertNull(response.teacherPcScreenWidth());
        assertNull(response.teacherPcScreenHeight());
        assertNull(response.maxStudents());

        assertEquals(Boolean.FALSE, response.allowStudentControl());
        assertEquals(Boolean.FALSE, response.allowFileTransfer());
        assertEquals(Boolean.FALSE, response.allowStudentScreenShare());
    }
}
