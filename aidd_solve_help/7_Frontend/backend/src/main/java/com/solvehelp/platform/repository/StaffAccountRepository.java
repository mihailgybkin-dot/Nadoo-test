package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.StaffAccount;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface StaffAccountRepository extends JpaRepository<StaffAccount, UUID> {

    Optional<StaffAccount> findByEmail(String email);

    boolean existsByEmail(String email);

    boolean existsByRole(String role);

    List<StaffAccount> findAllByOrderByCreatedAtDesc();

    List<StaffAccount> findByStatus(String status);
}
