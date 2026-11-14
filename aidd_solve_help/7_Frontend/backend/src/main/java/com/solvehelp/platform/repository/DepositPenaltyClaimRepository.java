package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.DepositPenaltyClaim;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DepositPenaltyClaimRepository extends JpaRepository<DepositPenaltyClaim, UUID> {

    List<DepositPenaltyClaim> findByDealIdOrderByCreatedAtDesc(UUID dealId);

    List<DepositPenaltyClaim> findByStatusIn(Collection<String> statuses);

    Optional<DepositPenaltyClaim> findFirstByDealIdAndStatusInOrderByCreatedAtDesc(UUID dealId, List<String> statuses);

    boolean existsByDealIdAndStatusIn(UUID dealId, List<String> statuses);
}
