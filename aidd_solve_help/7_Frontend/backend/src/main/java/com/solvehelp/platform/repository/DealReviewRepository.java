package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.DealReview;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface DealReviewRepository extends JpaRepository<DealReview, UUID> {

    boolean existsByDealIdAndReviewerId(UUID dealId, UUID reviewerId);

    List<DealReview> findByReviewerIdOrderByCreatedAtDesc(UUID reviewerId);

    List<DealReview> findByRevieweeIdOrderByCreatedAtDesc(UUID revieweeId);

    long countByRevieweeId(UUID revieweeId);

    @Query("SELECT AVG(r.stars) FROM DealReview r WHERE r.revieweeId = :uid")
    Double averageStarsByRevieweeId(@Param("uid") UUID uid);
}
