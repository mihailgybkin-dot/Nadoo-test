package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.UserBeneficiary;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface UserBeneficiaryRepository extends JpaRepository<UserBeneficiary, UUID> {

    Optional<UserBeneficiary> findByInn(String inn);

    boolean existsByInnAndUserIdNot(String inn, UUID userId);
}
