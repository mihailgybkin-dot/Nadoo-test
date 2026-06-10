package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.UserNadoPurchase;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface UserNadoPurchaseRepository extends JpaRepository<UserNadoPurchase, UUID> {

    boolean existsByUserIdAndItemId(UUID userId, UUID itemId);

    boolean existsByUserIdAndItemIdAndMascot(UUID userId, UUID itemId, String mascot);

    List<UserNadoPurchase> findByUserId(UUID userId);

    List<UserNadoPurchase> findByUserIdAndMascot(UUID userId, String mascot);
}
