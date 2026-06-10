package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.VerificationDocument;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface VerificationDocumentRepository extends JpaRepository<VerificationDocument, UUID> {
    List<VerificationDocument> findByUserIdOrderByCreatedAtDesc(UUID userId);

    List<VerificationDocument> findByStatusOrderByCreatedAtAsc(String status);

    long countByStatus(String status);

    java.util.Optional<VerificationDocument> findFirstByUserIdOrderByCreatedAtDesc(UUID userId);
}
