package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.SecurityEvent;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface SecurityEventRepository extends JpaRepository<SecurityEvent, UUID> {

    long countByStatusIn(Collection<String> statuses);

    Page<SecurityEvent> findByStatusOrderByUpdatedAtDesc(String status, Pageable pageable);

    Page<SecurityEvent> findByStatusInOrderByUpdatedAtDesc(Collection<String> statuses, Pageable pageable);

    Page<SecurityEvent> findAllByOrderByUpdatedAtDesc(Pageable pageable);

    List<SecurityEvent> findByUserIdOrderByCreatedAtDesc(UUID userId, Pageable pageable);

    @Query("""
            SELECT e FROM SecurityEvent e
            WHERE e.fingerprint = :fp
              AND e.createdAt >= :since
              AND e.status <> 'resolved'
            ORDER BY e.updatedAt DESC
            """)
    List<SecurityEvent> findOpenDuplicates(
            @Param("fp") String fingerprint,
            @Param("since") Instant since,
            Pageable pageable);
}
