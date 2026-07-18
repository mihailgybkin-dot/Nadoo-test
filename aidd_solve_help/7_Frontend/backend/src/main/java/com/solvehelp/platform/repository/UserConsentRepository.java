package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.UserConsent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface UserConsentRepository extends JpaRepository<UserConsent, UUID> {
    boolean existsByUserIdAndDocumentType(UUID userId, String documentType);

    Optional<UserConsent> findFirstByUserIdAndDocumentTypeOrderByAcceptedAtDesc(UUID userId, String documentType);
}
