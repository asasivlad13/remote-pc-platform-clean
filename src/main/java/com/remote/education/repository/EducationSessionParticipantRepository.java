package com.remote.education.repository;

import com.remote.education.model.EducationParticipantStatus;
import com.remote.education.model.EducationSession;
import com.remote.education.model.EducationSessionParticipant;
import com.remote.education.model.EducationSessionStatus;
import com.remote.core.model.User;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface EducationSessionParticipantRepository extends JpaRepository<EducationSessionParticipant, Long> {

    @EntityGraph(attributePaths = {
            "student",
            "educationSession",
            "educationSession.teacher",
            "educationSession.teacherPc"
    })
    List<EducationSessionParticipant> findByEducationSessionOrderByJoinedAtAsc(EducationSession educationSession);

    @EntityGraph(attributePaths = {
            "student",
            "educationSession",
            "educationSession.teacher",
            "educationSession.teacherPc"
    })
    List<EducationSessionParticipant> findByEducationSessionAndStatusOrderByJoinedAtAsc(
            EducationSession educationSession,
            EducationParticipantStatus status
    );

    @EntityGraph(attributePaths = {
            "student",
            "educationSession",
            "educationSession.teacher",
            "educationSession.teacherPc"
    })
    Optional<EducationSessionParticipant> findByEducationSessionAndStudent(
            EducationSession educationSession,
            User student
    );

    @EntityGraph(attributePaths = {
            "student",
            "educationSession",
            "educationSession.teacher",
            "educationSession.teacherPc"
    })
    Optional<EducationSessionParticipant> findWithDetailsById(Long id);

    @Query("select p.educationSession.id from EducationSessionParticipant p where p.id = :participantId")
    Optional<Long> findSessionIdByParticipantId(@Param("participantId") Long participantId);

    @Query("""
            select case when count(p) > 0 then true else false end
            from EducationSessionParticipant p
            join p.educationSession s
            where s.id = :sessionId
              and s.teacherPc.id = :pcId
              and p.student.email = :username
              and s.status = :sessionStatus
              and p.status = :participantStatus
              and s.allowStudentControl = true
              and p.hasControl = true
              and (:requireFileTransfer = false or s.allowFileTransfer = true)
            """)
    boolean existsAuthorizedControl(
            @Param("sessionId") Long sessionId,
            @Param("pcId") Long pcId,
            @Param("username") String username,
            @Param("sessionStatus") EducationSessionStatus sessionStatus,
            @Param("participantStatus") EducationParticipantStatus participantStatus,
            @Param("requireFileTransfer") boolean requireFileTransfer
    );

    long countByEducationSessionAndStatus(
            EducationSession educationSession,
            EducationParticipantStatus status
    );
    List<EducationSessionParticipant> findByEducationSessionAndHasControlTrue(EducationSession educationSession);

    Optional<EducationSessionParticipant> findFirstByStudentAndStatusInOrderByJoinedAtDesc(
            User student,
            Collection<EducationParticipantStatus> statuses
    );
}