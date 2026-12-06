package com.remote.auth.repository;

import com.remote.auth.model.AuthSession;
import com.remote.auth.model.AuthSessionRevokeReason;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface AuthSessionRepository
        extends JpaRepository<AuthSession, UUID> {

    /*
     * Блокируем именно строку auth_sessions.
     *
     * User здесь намеренно не join-fetch'ится:
     * security-flow использует единый порядок
     * блокировок и не должен дополнительно
     * блокировать users через этот запрос.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select s
            from AuthSession s
            where s.id = :sessionId
            """)
    Optional<AuthSession> findByIdForUpdate(
            @Param("sessionId") UUID sessionId
    );

    @Modifying(flushAutomatically = true)
    @Query("""
            update AuthSession s
            set s.revokedAt = :revokedAt,
                s.revocationReason = :reason
            where s.user.id = :userId
              and s.revokedAt is null
            """)
    void revokeAllActiveForUser(
            @Param("userId") Long userId,
            @Param("reason") AuthSessionRevokeReason reason,
            @Param("revokedAt") Instant revokedAt
    );
}