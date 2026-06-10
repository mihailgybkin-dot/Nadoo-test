package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.Offer;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface OfferRepository extends JpaRepository<Offer, UUID> {
    List<Offer> findByUserIdOrderBySignedAtDesc(UUID userId);
}
