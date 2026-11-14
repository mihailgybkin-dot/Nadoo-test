package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.TaskListing;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public interface TaskListingRepository extends JpaRepository<TaskListing, UUID> {
    List<TaskListing> findByCustomerId(UUID customerId);

    List<TaskListing> findByListingStatusAndExecutorSelectionDeadlineAtIsNotNullAndExecutorSelectionDeadlineAtBefore(
            String listingStatus,
            Instant before);

    @Query("SELECT t FROM TaskListing t WHERE t.latitude BETWEEN :latMin AND :latMax AND t.longitude BETWEEN :lonMin AND :lonMax "
            + "AND t.listingStatus IN ('open', 'pending_selection') AND t.moderationStatus = 'approved'")
    List<TaskListing> findByBbox(@Param("latMin") BigDecimal latMin, @Param("latMax") BigDecimal latMax,
                                 @Param("lonMin") BigDecimal lonMin, @Param("lonMax") BigDecimal lonMax);

    @Query("SELECT t FROM TaskListing t WHERE t.latitude BETWEEN :latMin AND :latMax AND t.longitude BETWEEN :lonMin AND :lonMax AND t.childFriendly = true "
            + "AND t.listingStatus IN ('open', 'pending_selection') AND t.moderationStatus = 'approved'")
    List<TaskListing> findChildFriendlyByBbox(@Param("latMin") BigDecimal latMin, @Param("latMax") BigDecimal latMax,
                                              @Param("lonMin") BigDecimal lonMin, @Param("lonMax") BigDecimal lonMax);

    long countByModerationStatus(String moderationStatus);

    @Query("SELECT t FROM TaskListing t WHERE (:status IS NULL OR :status = '' OR t.moderationStatus = :status) "
            + "ORDER BY t.createdAt DESC")
    Page<TaskListing> adminList(@Param("status") String status, Pageable pageable);

    List<TaskListing> findByCustomerIdOrderByCreatedAtDesc(UUID customerId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE TaskListing t SET t.viewCount = t.viewCount + 1 WHERE t.id = :id")
    int incrementViewCount(@Param("id") UUID id);
}
