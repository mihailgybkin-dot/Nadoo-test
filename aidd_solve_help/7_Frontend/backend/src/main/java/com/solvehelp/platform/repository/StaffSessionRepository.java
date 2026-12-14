package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.StaffSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Repository
public interface StaffSessionRepository extends JpaRepository<StaffSession, UUID> {

    @Transactional
    @Modifying
    @Query("UPDATE StaffSession s SET s.revokedAt = :now WHERE s.staffId = :staffId AND s.revokedAt IS NULL")
    int revokeAllForStaff(@Param("staffId") UUID staffId, @Param("now") Instant now);

    @Transactional
    @Modifying
    @Query("UPDATE StaffSession s SET s.revokedAt = :now "
            + "WHERE s.staffId = :staffId AND s.id <> :keepId AND s.revokedAt IS NULL")
    int revokeOthersForStaff(@Param("staffId") UUID staffId,
                             @Param("keepId") UUID keepId,
                             @Param("now") Instant now);

    /** Сдвиг idle-таймаута; вызывается из фильтра вне сервисной транзакции. */
    @Transactional
    @Modifying
    @Query("UPDATE StaffSession s SET s.expiresAt = :expiresAt WHERE s.id = :id AND s.revokedAt IS NULL")
    int touch(@Param("id") UUID id, @Param("expiresAt") Instant expiresAt);
}
