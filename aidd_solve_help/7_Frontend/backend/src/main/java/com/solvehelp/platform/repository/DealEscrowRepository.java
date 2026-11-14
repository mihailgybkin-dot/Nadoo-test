package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.DealEscrow;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface DealEscrowRepository extends JpaRepository<DealEscrow, UUID> {

    Optional<DealEscrow> findByDealId(UUID dealId);

    Optional<DealEscrow> findByExternalPaymentId(String externalPaymentId);

    Optional<DealEscrow> findByExternalDealId(String externalDealId);

    java.util.List<DealEscrow> findByStatus(String status);
}
