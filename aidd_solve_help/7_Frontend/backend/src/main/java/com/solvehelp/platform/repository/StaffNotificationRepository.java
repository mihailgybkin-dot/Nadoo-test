package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.StaffNotification;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public interface StaffNotificationRepository extends JpaRepository<StaffNotification, UUID> {

    List<StaffNotification> findByStaffIdOrderByCreatedAtDesc(UUID staffId, Pageable pageable);

    long countByStaffIdAndReadAtIsNull(UUID staffId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE StaffNotification n SET n.readAt = :now WHERE n.staffId = :staffId AND n.readAt IS NULL")
    int markAllReadForStaff(@Param("staffId") UUID staffId, @Param("now") Instant now);
}
