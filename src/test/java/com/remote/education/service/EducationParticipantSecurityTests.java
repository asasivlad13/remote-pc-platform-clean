package com.remote.education.service;

import com.remote.core.exception.BusinessException;
import com.remote.core.model.User;
import com.remote.core.repository.UserRepository;
import com.remote.education.model.EducationParticipantStatus;
import com.remote.education.model.EducationSession;
import com.remote.education.model.EducationSessionParticipant;
import com.remote.education.model.EducationSessionStatus;
import com.remote.education.repository.EducationSessionParticipantRepository;
import com.remote.education.repository.EducationSessionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.context.ApplicationEventPublisher;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EducationParticipantSecurityTests {

    private static final String TEACHER = "teacher@example.test";
    private static final String STRANGER = "stranger@example.test";

    private EducationSessionRepository sessionRepository;
    private EducationSessionParticipantRepository participantRepository;
    private EducationSessionEventService eventService;
    private UserRepository userRepository;
    private ApplicationEventPublisher eventPublisher;
    private EducationParticipantService service;

    private EducationSession session;
    private EducationSessionParticipant participant;

    @BeforeEach
    void setUp() {
        sessionRepository = mock(EducationSessionRepository.class);
        participantRepository = mock(EducationSessionParticipantRepository.class);
        eventService = mock(EducationSessionEventService.class);
        userRepository = mock(UserRepository.class);
        eventPublisher = mock(ApplicationEventPublisher.class);

        service = new EducationParticipantService(
                sessionRepository,
                participantRepository,
                userRepository,
                eventService,
                eventPublisher
        );

        User teacher = mock(User.class);
        when(teacher.getId()).thenReturn(1L);
        when(teacher.getUsername()).thenReturn(TEACHER);

        User student = mock(User.class);
        when(student.getId()).thenReturn(2L);
        when(student.getUsername()).thenReturn("student@example.test");

        session = new EducationSession();
        session.setId(100L);
        session.setSessionCode("123456");
        session.setTeacher(teacher);
        session.setStatus(EducationSessionStatus.ACTIVE);
        session.setMaxStudents(2);

        participant = new EducationSessionParticipant();
        participant.setId(200L);
        participant.setEducationSession(session);
        participant.setStudent(student);
        participant.setDisplayName("Student");
        participant.setStatus(EducationParticipantStatus.WAITING);

        when(participantRepository.findSessionIdByParticipantId(200L))
                .thenReturn(Optional.of(100L));

        when(sessionRepository.findByIdForUpdate(100L))
                .thenReturn(Optional.of(session));

        when(participantRepository.findWithDetailsById(200L))
                .thenReturn(Optional.of(participant));

        when(participantRepository.save(participant))
                .thenReturn(participant);
    }

    @Test
    void teacherCanApproveWaitingStudent() {
        when(participantRepository.countByEducationSessionAndStatus(
                session, EducationParticipantStatus.APPROVED
        )).thenReturn(1L);

        EducationSessionParticipant result =
                service.approveParticipant(TEACHER, 200L);

        assertEquals(EducationParticipantStatus.APPROVED, result.getStatus());
        assertNotNull(result.getApprovedAt());

        verify(participantRepository).save(participant);
    }

    @Test
    void studentLimitCannotBeExceeded() {
        when(participantRepository.countByEducationSessionAndStatus(
                session, EducationParticipantStatus.APPROVED
        )).thenReturn(2L);

        assertThrows(BusinessException.class,
                () -> service.approveParticipant(TEACHER, 200L));

        assertEquals(EducationParticipantStatus.WAITING, participant.getStatus());
        assertNull(participant.getApprovedAt());

        verify(participantRepository, never()).save(any());
        verifyNoInteractions(eventService);
    }

    @Test
    void repeatedApprovalDoesNotConsumeAnotherPlace() {
        participant.setStatus(EducationParticipantStatus.APPROVED);

        EducationSessionParticipant result =
                service.approveParticipant(TEACHER, 200L);

        assertSame(participant, result);

        verify(participantRepository, never())
                .countByEducationSessionAndStatus(any(), any());

        verify(participantRepository, never()).save(any());
        verifyNoInteractions(eventService);
    }

    @Test
    void rejectedStudentCannotBeApprovedWithoutNewRequest() {
        participant.setStatus(EducationParticipantStatus.REJECTED);

        assertThrows(BusinessException.class,
                () -> service.approveParticipant(TEACHER, 200L));

        assertEquals(EducationParticipantStatus.REJECTED, participant.getStatus());

        verify(participantRepository, never()).save(any());
        verifyNoInteractions(eventService);
    }

    @Test
    void finishedSessionCannotApproveStudent() {
        session.finish();

        assertThrows(BusinessException.class,
                () -> service.approveParticipant(TEACHER, 200L));

        assertEquals(EducationParticipantStatus.WAITING, participant.getStatus());

        verify(participantRepository, never()).save(any());
        verifyNoInteractions(eventService);
    }

    @Test
    void finishedSessionCannotRejectStudent() {
        session.finish();

        assertThrows(BusinessException.class,
                () -> service.rejectParticipant(TEACHER, 200L));

        assertEquals(EducationParticipantStatus.WAITING, participant.getStatus());

        verify(participantRepository, never()).save(any());
        verifyNoInteractions(eventService);
    }

    @Test
    void unrelatedUserCannotApproveOrRejectStudent() {
        assertThrows(BusinessException.class,
                () -> service.approveParticipant(STRANGER, 200L));

        assertThrows(BusinessException.class,
                () -> service.rejectParticipant(STRANGER, 200L));

        assertEquals(EducationParticipantStatus.WAITING, participant.getStatus());

        verify(participantRepository, never()).save(any());
        verifyNoInteractions(eventService);
    }

    @Test
    void sessionIsLockedBeforeParticipantReadAndLimitCheck() {
        when(participantRepository.countByEducationSessionAndStatus(
                session, EducationParticipantStatus.APPROVED
        )).thenReturn(0L);

        service.approveParticipant(TEACHER, 200L);

        InOrder order = inOrder(sessionRepository, participantRepository);

        order.verify(participantRepository)
                .findSessionIdByParticipantId(200L);

        order.verify(sessionRepository)
                .findByIdForUpdate(100L);

        order.verify(participantRepository)
                .findWithDetailsById(200L);

        order.verify(participantRepository)
                .countByEducationSessionAndStatus(
                        session, EducationParticipantStatus.APPROVED);

        order.verify(participantRepository)
                .save(participant);
    }

    @Test
    void rejectedApprovedStudentProducesTargetedRevocation() {
        com.remote.pc.model.Pc teacherPc =
                mock(com.remote.pc.model.Pc.class);

        when(teacherPc.getId()).thenReturn(10L);

        session.setTeacherPc(teacherPc);
        participant.setStatus(EducationParticipantStatus.APPROVED);
        participant.setHasControl(true);
        participant.setScreenShareActive(true);
        participant.setScreenSharePcId(20L);

        service.rejectParticipant(TEACHER, 200L);

        assertEquals(EducationParticipantStatus.REJECTED,
                participant.getStatus());

        assertFalse(participant.isHasControl());
        assertFalse(participant.isScreenShareActive());

        verify(eventPublisher).publishEvent(
                new com.remote.websocket.client.service.EducationWatchRevokedEvent(
                        100L, 10L, "student@example.test"
                )
        );

        verify(eventPublisher).publishEvent(
                new com.remote.websocket.client.service.EducationWatchRevokedEvent(
                        100L, 20L, TEACHER
                )
        );

        assertNull(participant.getScreenSharePcId());

        verifyNoMoreInteractions(eventPublisher);
    }

    @Test
    void rejectingWaitingStudentDoesNotRevokeActiveWatches() {
        service.rejectParticipant(TEACHER, 200L);

        assertEquals(EducationParticipantStatus.REJECTED,
                participant.getStatus());

        verifyNoInteractions(eventPublisher);
    }

    @Test
    void unrelatedUserCannotPublishRevocation() {
        participant.setStatus(EducationParticipantStatus.APPROVED);

        assertThrows(BusinessException.class,
                () -> service.rejectParticipant(STRANGER, 200L));

        assertEquals(EducationParticipantStatus.APPROVED,
                participant.getStatus());

        verifyNoInteractions(eventPublisher);
    }

    private void prepareStudentSession() {
        com.remote.pc.model.Pc teacherPc =
                mock(com.remote.pc.model.Pc.class);

        when(teacherPc.getId()).thenReturn(10L);

        session.setTeacherPc(teacherPc);

        when(userRepository.findByUsername("student@example.test"))
                .thenReturn(Optional.of(participant.getStudent()));

        when(sessionRepository.findBySessionCodeForUpdate("123456"))
                .thenReturn(Optional.of(session));

        when(participantRepository.findByEducationSessionAndStudent(
                session, participant.getStudent()
        )).thenReturn(Optional.of(participant));
    }

    @Test
    void leavingApprovedStudentRevokesAccess() {
        prepareStudentSession();

        participant.setStatus(EducationParticipantStatus.APPROVED);
        participant.setHasControl(true);
        participant.setControlRequested(true);
        participant.setScreenShareActive(true);
        participant.setScreenSharePcId(20L);

        service.leaveSession(
                "student@example.test", "123456");

        assertEquals(EducationParticipantStatus.LEFT,
                participant.getStatus());

        assertFalse(participant.isHasControl());
        assertFalse(participant.isControlRequested());
        assertFalse(participant.isScreenShareActive());

        verify(eventPublisher).publishEvent(
                new com.remote.websocket.client.service.EducationWatchRevokedEvent(
                        100L, 10L, "student@example.test"
                )
        );

        verify(eventPublisher).publishEvent(
                new com.remote.websocket.client.service.EducationWatchRevokedEvent(
                        100L, 20L, TEACHER
                )
        );

        assertNull(participant.getScreenSharePcId());

        verifyNoMoreInteractions(eventPublisher);

        verify(sessionRepository)
                .findBySessionCodeForUpdate("123456");
    }

    @Test
    void leavingWaitingStudentDoesNotRevokeActiveWatches() {
        prepareStudentSession();

        participant.setStatus(EducationParticipantStatus.WAITING);

        service.leaveSession(
                "student@example.test", "123456");

        assertEquals(EducationParticipantStatus.LEFT,
                participant.getStatus());

        verifyNoInteractions(eventPublisher);
    }

    @Test
    void approvedStudentSubmittingNewRequestLosesPreviousPermissions() {
        prepareStudentSession();

        participant.setStatus(EducationParticipantStatus.APPROVED);
        participant.setHasControl(true);
        participant.setControlRequested(true);
        participant.setScreenShareActive(true);
        participant.setScreenSharePcId(20L);
        participant.setScreenShareRequested(true);

        EducationSessionParticipant result = service.joinSession(
                "student@example.test",
                "123456",
                "Student"
        );

        assertSame(participant, result);

        assertEquals(EducationParticipantStatus.WAITING,
                result.getStatus());

        assertFalse(result.isHasControl());
        assertFalse(result.isControlRequested());
        assertFalse(result.isScreenShareActive());
        assertFalse(result.isScreenShareRequested());

        assertNull(result.getApprovedAt());
        assertNull(result.getControlGrantedAt());
        assertNull(result.getScreenShareStartedAt());

        verify(eventPublisher).publishEvent(
                new com.remote.websocket.client.service.EducationWatchRevokedEvent(
                        100L, 10L, "student@example.test"
                )
        );

        verify(eventPublisher).publishEvent(
                new com.remote.websocket.client.service.EducationWatchRevokedEvent(
                        100L, 20L, TEACHER
                )
        );

        assertNull(participant.getScreenSharePcId());

        verifyNoMoreInteractions(eventPublisher);
    }
}
