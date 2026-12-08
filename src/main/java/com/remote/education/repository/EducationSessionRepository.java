package com.remote.education.repository;

import com.remote.education.model.EducationSession;
import com.remote.education.model.EducationSessionStatus;
import com.remote.core.model.User;
import org.springframework.data.jpa.repository.EntityGraph;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface EducationSessionRepository extends JpaRepository<EducationSession, Long> {

    @EntityGraph(attributePaths = {"teacher", "teacherPc"})
    Optional<EducationSession> findBySessionCode(String sessionCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from EducationSession s where s.sessionCode = :sessionCode")
    Optional<EducationSession> findBySessionCodeForUpdate(@Param("sessionCode") String sessionCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from EducationSession s where s.id = :id")
    Optional<EducationSession> findByIdForUpdate(@Param("id") Long id);

    boolean existsBySessionCode(String sessionCode);

    @EntityGraph(attributePaths = {"teacher", "teacherPc"})
    List<EducationSession> findByTeacherOrderByCreatedAtDesc(User teacher);

    Optional<EducationSession> findFirstByTeacherAndStatusOrderByCreatedAtDesc(
            User teacher,
            EducationSessionStatus status
    );
}