package com.remote.education.service;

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
import com.remote.websocket.client.service.EducationWatchRevokedEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class EducationScreenShareSecurityTests {

    private static final String CODE = "123456";
    private static final String TEACHER = "teacher@example.test";
    private static final String STUDENT = "student@example.test";
    private static final String STRANGER = "stranger@example.test";

    private static final Long SESSION_ID = 100L;
    private static final Long PARTICIPANT_ID = 200L;
    private static final Long PC_ID = 20L;

    private PcRepository pcRepository;
    private EducationSessionParticipantRepository participantRepository;
    private EducationSessionEventService eventService;
    private ApplicationEventPublisher eventPublisher;
    private EducationScreenShareService service;

    private EducationSession session;
    private EducationSessionParticipant participant;

    @BeforeEach
    void setUp() {
        pcRepository = mock(PcRepository.class);

        UserRepository userRepository =
                mock(UserRepository.class);

        EducationSessionRepository sessionRepository =
                mock(EducationSessionRepository.class);

        participantRepository =
                mock(EducationSessionParticipantRepository.class);

        eventService = mock(EducationSessionEventService.class);
        eventPublisher = mock(ApplicationEventPublisher.class);

        service = new EducationScreenShareService(
                pcRepository,
                userRepository,
                sessionRepository,
                participantRepository,
                eventService,
                eventPublisher
        );

        User teacher = mock(User.class);

        when(teacher.getId()).thenReturn(1L);
        when(teacher.getUsername()).thenReturn(TEACHER);

        User student = mock(User.class);

        when(student.getId()).thenReturn(2L);
        when(student.getUsername()).thenReturn(STUDENT);

        session = new EducationSession();
        session.setId(SESSION_ID);
        session.setSessionCode(CODE);
        session.setTeacher(teacher);
        session.setStatus(EducationSessionStatus.ACTIVE);
        session.setAllowStudentScreenShare(true);

        participant = new EducationSessionParticipant();
        participant.setId(PARTICIPANT_ID);
        participant.setEducationSession(session);
        participant.setStudent(student);
        participant.setDisplayName("Student");
        participant.setStatus(EducationParticipantStatus.APPROVED);

        when(userRepository.findByUsername(STUDENT))
                .thenReturn(Optional.of(student));

        when(sessionRepository.findBySessionCodeForUpdate(CODE))
                .thenReturn(Optional.of(session));

        when(sessionRepository.findByIdForUpdate(SESSION_ID))
                .thenReturn(Optional.of(session));

        when(participantRepository.findByEducationSessionAndStudent(
                session, student
        )).thenReturn(Optional.of(participant));

        when(participantRepository.findSessionIdByParticipantId(
                PARTICIPANT_ID
        )).thenReturn(Optional.of(SESSION_ID));

        when(participantRepository.findWithDetailsById(
                PARTICIPANT_ID
        )).thenReturn(Optional.of(participant));

        when(participantRepository.findByEducationSessionOrderByJoinedAtAsc(
                session
        )).thenReturn(List.of(participant));

        when(participantRepository.save(
                any(EducationSessionParticipant.class)
        )).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void studentCanRequestOwnOnlinePc() {
        prepareOnlinePc();

        var result = service.requestScreenShare(
                STUDENT, CODE, PC_ID);

        assertSame(participant, result);
        assertEquals(PC_ID, result.getScreenSharePcId());
        assertTrue(result.isScreenShareRequested());
        assertFalse(result.isScreenShareActive());
        assertNotNull(result.getScreenShareRequestedAt());

        verify(participantRepository).save(participant);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void studentCannotRequestForeignPc() {
        when(pcRepository.findByIdAndUser_Email(99L, STUDENT))
                .thenReturn(Optional.empty());

        assertThrows(IllegalArgumentException.class,
                () -> service.requestScreenShare(
                        STUDENT, CODE, 99L));

        assertFalse(participant.isScreenShareRequested());
        assertFalse(participant.isScreenShareActive());
        assertNull(participant.getScreenSharePcId());

        verify(participantRepository, never()).save(any());
        verifyNoInteractions(eventService, eventPublisher);
    }

    @Test
    void waitingStudentCannotRequestScreenShare() {
        participant.setStatus(EducationParticipantStatus.WAITING);

        assertThrows(IllegalArgumentException.class,
                () -> service.requestScreenShare(
                        STUDENT, CODE, PC_ID));

        verifyNoInteractions(pcRepository);
        verify(participantRepository, never()).save(any());
        verifyNoInteractions(eventService, eventPublisher);
    }

    @Test
    void disabledScreenShareCannotBeRequested() {
        session.setAllowStudentScreenShare(false);

        assertThrows(IllegalArgumentException.class,
                () -> service.requestScreenShare(
                        STUDENT, CODE, PC_ID));

        verifyNoInteractions(pcRepository);
        verify(participantRepository, never()).save(any());
        verifyNoInteractions(eventService, eventPublisher);
    }

    @Test
    void teacherCannotGrantWithoutStudentRequest() {
        assertThrows(IllegalArgumentException.class,
                () -> service.grantScreenShare(
                        TEACHER, PARTICIPANT_ID));

        assertFalse(participant.isScreenShareActive());

        verify(participantRepository, never()).save(any());
        verifyNoInteractions(eventService, eventPublisher);
    }

    @Test
    void teacherCanGrantRequestedScreenShare() {
        prepareOnlinePc();
        prepareRequest();

        var result = service.grantScreenShare(
                TEACHER, PARTICIPANT_ID);

        assertTrue(result.isScreenShareActive());
        assertFalse(result.isScreenShareRequested());
        assertEquals(PC_ID, result.getScreenSharePcId());
        assertNotNull(result.getScreenShareStartedAt());
        assertNull(result.getScreenShareRequestedAt());

        verify(participantRepository).save(participant);
        verifyNoInteractions(eventPublisher);
    }

    @Test
    void studentStoppingScreenSharePublishesTargetedRevocation() {
        prepareActiveShare();

        service.stopMyScreenShare(STUDENT, CODE);

        assertShareCleared(participant);

        verify(eventPublisher).publishEvent(
                new EducationWatchRevokedEvent(
                        SESSION_ID, PC_ID, TEACHER));

        verify(participantRepository).save(participant);
    }

    @Test
    void teacherStoppingScreenSharePublishesTargetedRevocation() {
        prepareActiveShare();

        service.stopScreenShare(TEACHER, PARTICIPANT_ID);

        assertShareCleared(participant);

        verify(eventPublisher).publishEvent(
                new EducationWatchRevokedEvent(
                        SESSION_ID, PC_ID, TEACHER));

        verify(participantRepository).save(participant);
    }

    @Test
    void cancellingPendingRequestDoesNotRevokeNonexistentWatch() {
        prepareRequest();

        service.stopMyScreenShare(STUDENT, CODE);

        assertShareCleared(participant);

        verifyNoInteractions(eventPublisher);
        verify(participantRepository).save(participant);
    }

    @Test
    void grantingAnotherStudentRevokesPreviousScreenShare() {
        prepareOnlinePc();
        prepareRequest();

        User previousStudent = mock(User.class);

        when(previousStudent.getId()).thenReturn(3L);

        EducationSessionParticipant previous =
                new EducationSessionParticipant();

        previous.setId(201L);
        previous.setEducationSession(session);
        previous.setStudent(previousStudent);
        previous.setStatus(EducationParticipantStatus.APPROVED);
        previous.setScreenSharePcId(21L);
        previous.setScreenShareActive(true);
        previous.setScreenShareStartedAt(Instant.now());

        when(participantRepository.findByEducationSessionOrderByJoinedAtAsc(
                session
        )).thenReturn(List.of(previous, participant));

        service.grantScreenShare(TEACHER, PARTICIPANT_ID);

        assertShareCleared(previous);

        assertTrue(participant.isScreenShareActive());
        assertEquals(PC_ID, participant.getScreenSharePcId());

        verify(eventPublisher).publishEvent(
                new EducationWatchRevokedEvent(
                        SESSION_ID, 21L, TEACHER));

        verifyNoMoreInteractions(eventPublisher);

        verify(participantRepository).save(previous);
        verify(participantRepository).save(participant);
    }

    @Test
    void strangerCannotStopStudentScreenShare() {
        prepareActiveShare();

        assertThrows(IllegalArgumentException.class,
                () -> service.stopScreenShare(
                        STRANGER, PARTICIPANT_ID));

        assertTrue(participant.isScreenShareActive());
        assertEquals(PC_ID, participant.getScreenSharePcId());

        verify(participantRepository, never()).save(any());
        verifyNoInteractions(eventService, eventPublisher);
    }

    @Test
    void rejectingActiveScreenShareRevokesWatch() {
        prepareActiveShare();

        service.rejectScreenShare(TEACHER, PARTICIPANT_ID);

        assertShareCleared(participant);

        verify(eventPublisher).publishEvent(
                new EducationWatchRevokedEvent(
                        SESSION_ID, PC_ID, TEACHER));

        verify(participantRepository).save(participant);
    }

    private void prepareOnlinePc() {
        Pc pc = mock(Pc.class);

        when(pc.getId()).thenReturn(PC_ID);

        when(pc.getStatus()).thenAnswer(invocation ->
                Arrays.stream(
                        invocation.getMethod()
                                .getReturnType()
                                .getEnumConstants()
                )
                .filter(value -> ((Enum<?>) value).name().equals("ONLINE"))
                .findFirst()
                .orElseThrow()
        );

        when(pcRepository.findByIdAndUser_Email(PC_ID, STUDENT))
                .thenReturn(Optional.of(pc));
    }

    private void prepareRequest() {
        participant.setScreenSharePcId(PC_ID);
        participant.setScreenShareRequested(true);
        participant.setScreenShareActive(false);
        participant.setScreenShareRequestedAt(Instant.now());
    }

    private void prepareActiveShare() {
        participant.setScreenSharePcId(PC_ID);
        participant.setScreenShareRequested(false);
        participant.setScreenShareActive(true);
        participant.setScreenShareStartedAt(Instant.now());
    }

    private void assertShareCleared(
            EducationSessionParticipant target
    ) {
        assertFalse(target.isScreenShareRequested());
        assertFalse(target.isScreenShareActive());
        assertNull(target.getScreenSharePcId());
        assertNull(target.getScreenShareRequestedAt());
        assertNull(target.getScreenShareStartedAt());
    }
}