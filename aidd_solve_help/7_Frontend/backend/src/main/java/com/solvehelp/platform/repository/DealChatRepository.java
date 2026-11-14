package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.DealChat;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface DealChatRepository extends JpaRepository<DealChat, UUID> {
    Optional<DealChat> findByRentalListingId(UUID rentalListingId);

    Optional<DealChat> findByTaskListingIdAndResponderId(UUID taskListingId, UUID responderId);

    Optional<DealChat> findByFamilyParentIdAndFamilyChildId(UUID familyParentId, UUID familyChildId);

    Optional<DealChat> findBySupportRequesterId(UUID supportRequesterId);

    List<DealChat> findByTaskListingIdOrderByCreatedAtAsc(UUID taskListingId);

    long countByTaskListingId(UUID taskListingId);

    @Query("SELECT DISTINCT c.taskListingId FROM DealChat c WHERE c.responderId = :responderId AND c.taskListingId IS NOT NULL")
    List<UUID> findDistinctTaskListingIdsByResponderId(@Param("responderId") UUID responderId);
}
