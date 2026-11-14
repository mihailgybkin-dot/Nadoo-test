package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.UserPaymentMethod;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserPaymentMethodRepository extends JpaRepository<UserPaymentMethod, UUID> {
    List<UserPaymentMethod> findByUserIdOrderByPrimaryDescCreatedAtDesc(UUID userId);

    Optional<UserPaymentMethod> findByUserIdAndPaymentMethodId(UUID userId, String paymentMethodId);

    Optional<UserPaymentMethod> findFirstByUserIdAndPrimaryTrue(UUID userId);

    Optional<UserPaymentMethod> findByIdAndUserId(UUID id, UUID userId);
}
