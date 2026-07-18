package com.solvehelp.platform.repository;



import com.solvehelp.platform.domain.WalletPayoutRequest;

import org.springframework.data.jpa.repository.JpaRepository;



import java.util.Collection;

import java.util.List;

import java.util.UUID;



public interface WalletPayoutRequestRepository extends JpaRepository<WalletPayoutRequest, UUID> {



    List<WalletPayoutRequest> findByUserIdOrderByCreatedAtDesc(UUID userId);



    List<WalletPayoutRequest> findByStatusOrderByCreatedAtAsc(String status);



    boolean existsByUserIdAndStatusIn(UUID userId, Collection<String> statuses);

}

