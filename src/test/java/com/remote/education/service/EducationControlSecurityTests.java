package com.remote.education.service;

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

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EducationControlSecurityTests {

    private static final String CODE = "123456";
    private static final String TEACHER = "teacher@example.test";
    private static final String STUDENT = "student@example.test";
    private static final String STRANGER = "stranger@example.test";

    private EducationSessionRepository sessionRepository;
    private EducationSessionParticipantRepository participantRepository;
    private EducationSessionEventService eventService;
    private EducationControlService service;

    private EducationSession session;
    private EducationSessionParticipant participant;

    @BeforeEach
    void setUp() {
        sessionRepository = mock(EducationSessionRepository.class);
        participantRepository = mock(EducationSessionParticipantRepository.class);
        UserRepository userRepository = mock(UserRepository.class);
        eventService = mock(EducationSessionEventService.class);

        service = new EducationControlService(
                sessionRepository,
                participantRepository,
                userRepository,
                eventService
        );

        User teacher = mock(User.class);
        when(teacher.getId()).thenReturn(1L);
        when(teacher.getUsername()).thenReturn(TEACHER);

        User student = mock(User.class);
        when(student.getId()).thenReturn(2L);
        when(student.getUsername()).thenReturn(STUDENT);

        session = new EducationSession();
        session.setId(100L);
        session.setSessionCode(CODE);
        session.setTeacher(teacher);
        session.setStatus(EducationSessionStatus.ACTIVE);
        session.setAllowStudentControl(true);

        participant = new EducationSessionParticipant();
        participant.setId(200L);
        participant.setEducationSession(session);
        participant.setStudent(student);
        participant.setDisplayName("Student");
        participant.setStatus(EducationParticipantStatus.APPROVED);

        when(userRepository.findByUsername(STUDENT))
                .thenReturn(Optional.of(student));

        when(sessionRepository.findBySessionCodeForUpdate(CODE))
                .thenReturn(Optional.of(session));

        when(sessionRepository.findByIdForUpdate(100L))
                .thenReturn(Optional.of(session));

        when(participantRepository.findByEducationSessionAndStudent(session, student))
                .thenReturn(Optional.of(participant));

        when(participantRepository.findSessionIdByParticipantId(200L))
                .thenReturn(Optional.of(100L));

        when(participantRepository.findWithDetailsById(200L))
                .thenReturn(Optional.of(participant));

        when(participantRepository.save(any(EducationSessionParticipant.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void approvedStudentCanRequestControl() {
        EducationSessionParticipant result =
                service.requestControl(STUDENT, CODE);

        assertTrue(result.isControlRequested());
        assertFalse(result.isHasControl());
        assertNotNull(result.getControlRequestedAt());

        verify(sessionRepository).findBySessionCodeForUpdate(CODE);
        verify(participantRepository).save(participant);
    }

    @Test
    void disabledSessionCannotRequestControl() {
        session.setAllowStudentControl(false);

        assertThrows(IllegalArgumentException.class,
                () -> service.requestControl(STUDENT, CODE));

        assertFalse(participant.isControlRequested());
        verify(participantRepository, never()).save(any());
        verifyNoInteractions(eventService);
    }

    @Test
    void finishedSessionCannotRequestControl() {
        session.finish();

        assertThrows(IllegalArgumentException.class,
                () -> service.requestControl(STUDENT, CODE));

        assertFalse(participant.isControlRequested());
        verify(participantRepository, never()).save(any());
        verifyNoInteractions(eventService);
    }

    @Test
    void waitingStudentCannotRequestControl() {
        participant.setStatus(EducationParticipantStatus.WAITING);

        assertThrows(IllegalArgumentException.class,
                () -> service.requestControl(STUDENT, CODE));

        assertFalse(participant.isControlRequested());
        verify(participantRepository, never()).save(any());
        verifyNoInteractions(eventService);
    }

    @Test
    void teacherCanTransferControlToAnotherStudent() {
        User previousStudent = mock(User.class);
        when(previousStudent.getId()).thenReturn(3L);

        EducationSessionParticipant previous =
                new EducationSessionParticipant();

        previous.setId(201L);
        previous.setStudent(previousStudent);
        previous.setEducationSession(session);
        previous.setStatus(EducationParticipantStatus.APPROVED);
        previous.setHasControl(true);

        participant.setControlRequested(true);

        when(participantRepository.findByEducationSessionAndHasControlTrue(session))
                .thenReturn(List.of(previous));

        EducationSessionParticipant result =
                service.grantControl(TEACHER, 200L);

        assertFalse(previous.isHasControl());
        assertTrue(result.isHasControl());
        assertFalse(result.isControlRequested());
        assertNotNull(result.getControlGrantedAt());

        InOrder order = inOrder(sessionRepository, participantRepository);

        order.verify(participantRepository)
                .findSessionIdByParticipantId(200L);

        order.verify(sessionRepository)
                .findByIdForUpdate(100L);

        order.verify(participantRepository)
                .findWithDetailsById(200L);

        order.verify(participantRepository)
                .findByEducationSessionAndHasControlTrue(session);

        order.verify(participantRepository).save(previous);
        order.verify(participantRepository).save(participant);
    }

    @Test
    void unrelatedUserCannotGrantControl() {
        assertThrows(IllegalArgumentException.class,
                () -> service.grantControl(STRANGER, 200L));

        assertFalse(participant.isHasControl());
        verify(participantRepository, never()).save(any());
        verifyNoInteractions(eventService);
    }

    @Test
    void finishedSessionCannotGrantControl() {
        session.finish();

        assertThrows(IllegalArgumentException.class,
                () -> service.grantControl(TEACHER, 200L));

        assertFalse(participant.isHasControl());
        verify(participantRepository, never()).save(any());
        verifyNoInteractions(eventService);
    }

    @Test
    void disabledSessionCannotGrantControl() {
        session.setAllowStudentControl(false);

        assertThrows(IllegalArgumentException.class,
                () -> service.grantControl(TEACHER, 200L));

        assertFalse(participant.isHasControl());
        verify(participantRepository, never()).save(any());
        verifyNoInteractions(eventService);
    }

    @Test
    void teacherCanRevokeControl() {
        participant.setHasControl(true);

        EducationSessionParticipant result =
                service.revokeControl(TEACHER, 200L);

        assertFalse(result.isHasControl());
        assertFalse(result.isControlRequested());

        verify(sessionRepository).findByIdForUpdate(100L);
        verify(participantRepository).save(participant);
    }

    @Test
    void authorizedControlUsesExactSessionAndPc() {
        when(participantRepository.existsAuthorizedControl(
                100L,
                10L,
                STUDENT,
                EducationSessionStatus.ACTIVE,
                EducationParticipantStatus.APPROVED,
                false
        )).thenReturn(true);

        assertTrue(service.hasAuthorizedControl(
                STUDENT, 100L, 10L, false));

        verify(participantRepository).existsAuthorizedControl(
                100L,
                10L,
                STUDENT,
                EducationSessionStatus.ACTIVE,
                EducationParticipantStatus.APPROVED,
                false
        );
    }

    @Test
    void fileOperationsRequireFileTransferPermission() {
        when(participantRepository.existsAuthorizedControl(
                100L,
                10L,
                STUDENT,
                EducationSessionStatus.ACTIVE,
                EducationParticipantStatus.APPROVED,
                true
        )).thenReturn(true);

        assertTrue(service.hasAuthorizedControl(
                STUDENT, 100L, 10L, true));

        verify(participantRepository).existsAuthorizedControl(
                100L,
                10L,
                STUDENT,
                EducationSessionStatus.ACTIVE,
                EducationParticipantStatus.APPROVED,
                true
        );
    }

    @Test
    void deniedRepositoryResultCannotAuthorizeControl() {
        when(participantRepository.existsAuthorizedControl(
                100L,
                10L,
                STUDENT,
                EducationSessionStatus.ACTIVE,
                EducationParticipantStatus.APPROVED,
                false
        )).thenReturn(false);

        assertFalse(service.hasAuthorizedControl(
                STUDENT, 100L, 10L, false));

        verify(participantRepository).existsAuthorizedControl(
                100L,
                10L,
                STUDENT,
                EducationSessionStatus.ACTIVE,
                EducationParticipantStatus.APPROVED,
                false
        );
    }

    @Test
    void invalidWatchContextCannotAuthorizeControl() {
        assertFalse(service.hasAuthorizedControl(
                null, 100L, 10L, false));

        assertFalse(service.hasAuthorizedControl(
                "", 100L, 10L, false));

        assertFalse(service.hasAuthorizedControl(
                STUDENT, null, 10L, false));

        assertFalse(service.hasAuthorizedControl(
                STUDENT, 0L, 10L, false));

        assertFalse(service.hasAuthorizedControl(
                STUDENT, 100L, null, false));

        assertFalse(service.hasAuthorizedControl(
                STUDENT, 100L, 0L, false));

        verify(participantRepository, never()).existsAuthorizedControl(
                anyLong(),
                anyLong(),
                anyString(),
                any(EducationSessionStatus.class),
                any(EducationParticipantStatus.class),
                anyBoolean()
        );
    }

    @Test
    void teacherCanRejectControlRequest() {
        participant.setControlRequested(true);

        EducationSessionParticipant result =
                service.rejectControl(TEACHER, 200L);

        assertFalse(result.isControlRequested());
        assertFalse(result.isHasControl());

        verify(sessionRepository).findByIdForUpdate(100L);
        verify(participantRepository).save(participant);
    }
}
