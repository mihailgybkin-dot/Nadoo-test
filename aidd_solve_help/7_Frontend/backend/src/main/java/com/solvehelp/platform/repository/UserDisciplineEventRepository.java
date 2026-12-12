package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.UserDisciplineEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserDisciplineEventRepository extends JpaRepository<UserDisciplineEvent, UUID> {

    Optional<UserDisciplineEvent> findByIdempotencyKey(String idempotencyKey);

    Optional<UserDisciplineEvent> findByUserIdAndScaleAndFamilyKeyAndStatusAndEventType(
            UUID userId, String scale, String familyKey, String status, String eventType);

    List<UserDisciplineEvent> findByUserIdAndScaleOrderByCreatedAtDesc(UUID userId, String scale);

    List<UserDisciplineEvent> findByDealIdOrderByCreatedAtDesc(UUID dealId);

    long countByUserIdAndScaleAndMonthYmAndEventTypeAndStatus(
            UUID userId, String scale, String monthYm, String eventType, String status);
}
