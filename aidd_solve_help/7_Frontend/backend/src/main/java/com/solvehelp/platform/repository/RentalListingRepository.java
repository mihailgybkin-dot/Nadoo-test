package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.RentalListing;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Repository
public interface RentalListingRepository extends JpaRepository<RentalListing, UUID> {
    List<RentalListing> findByOwnerId(UUID ownerId);

    @Query("SELECT r FROM RentalListing r WHERE r.latitude BETWEEN :latMin AND :latMax AND r.longitude BETWEEN :lonMin AND :lonMax "
            + "AND r.listingStatus = 'open' AND r.moderationStatus = 'approved'")
    List<RentalListing> findByBbox(@Param("latMin") BigDecimal latMin, @Param("latMax") BigDecimal latMax,
                                    @Param("lonMin") BigDecimal lonMin, @Param("lonMax") BigDecimal lonMax);

    long countByModerationStatus(String moderationStatus);

    @Query("SELECT r FROM RentalListing r WHERE (:status IS NULL OR :status = '' OR r.moderationStatus = :status) "
            + "ORDER BY r.createdAt DESC")
    Page<RentalListing> adminList(@Param("status") String status, Pageable pageable);

    List<RentalListing> findByOwnerIdOrderByCreatedAtDesc(UUID ownerId);

    List<RentalListing> findByTitleContainingIgnoreCase(String title);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE RentalListing r SET r.viewCount = r.viewCount + 1 WHERE r.id = :id")
    int incrementViewCount(@Param("id") UUID id);
}
