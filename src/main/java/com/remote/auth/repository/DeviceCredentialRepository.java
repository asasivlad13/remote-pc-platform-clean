package com.remote.auth.repository;

import com.remote.auth.model.DeviceCredential;
import com.remote.auth.model.DeviceCredentialRevokeReason;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface DeviceCredentialRepository
        extends JpaRepository<DeviceCredential, Long> {

    @Modifying(flushAutomatically = true)
    @Query("""
            update DeviceCredential c
            set c.revokedAt = :revokedAt,
                c.revocationReason = :reason
            where c.pc.id in (
                select p.id
                from Pc p
                where p.user.id = :userId
            )
            and c.revokedAt is null
            """)
    void revokeAllActiveForUser(
            @Param("userId") Long userId,
            @Param("reason") DeviceCredentialRevokeReason reason,
            @Param("revokedAt") Instant revokedAt
    );


    /*
     * Rotation, revocation и успешная device-auth
     * изменяют одну и ту же credential-запись.
     *
     * Поэтому такие операции должны сериализоваться
     * блокировкой строки.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select credential
            from DeviceCredential credential
            where credential.pc.id = :pcId
            """)
    Optional<DeviceCredential> findByPcIdForUpdate(
            @Param("pcId")
            Long pcId
    );
}
