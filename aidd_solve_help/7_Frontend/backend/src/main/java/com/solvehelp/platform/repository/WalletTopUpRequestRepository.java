package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.WalletTopUpRequest;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WalletTopUpRequestRepository extends JpaRepository<WalletTopUpRequest, UUID> {

    Optional<WalletTopUpRequest> findByPaymentId(String paymentId);

    List<WalletTopUpRequest> findByUserIdOrderByCreatedAtDesc(UUID userId);
}
