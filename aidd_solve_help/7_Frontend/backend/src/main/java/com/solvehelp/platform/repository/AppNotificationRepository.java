package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.AppNotification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public interface AppNotificationRepository extends JpaRepository<AppNotification, UUID> {
    List<AppNotification> findByUserIdOrderByCreatedAtDesc(UUID userId);
    long countByUserIdAndReadAtIsNull(UUID userId);

    boolean existsByUserIdAndTypeAndPayloadJson(UUID userId, String type, String payloadJson);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE AppNotification n SET n.readAt = :now WHERE n.userId = :userId AND n.readAt IS NULL")
    int markAllReadForUser(@Param("userId") UUID userId, @Param("now") Instant now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("DELETE FROM AppNotification n WHERE n.payloadJson LIKE CONCAT('%', :dealId, '%')")
    int deleteByPayloadContainingDealId(@Param("dealId") String dealId);
}
