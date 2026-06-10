package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.ListingPublishEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.UUID;

public interface ListingPublishEventRepository extends JpaRepository<ListingPublishEvent, UUID> {
    int countByUserIdAndPublishedAtGreaterThanEqualAndPublishedAtLessThan(
            UUID userId, Instant from, Instant to);
}
