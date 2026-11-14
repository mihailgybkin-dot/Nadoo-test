package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.ClientErrorReport;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface ClientErrorReportRepository extends JpaRepository<ClientErrorReport, UUID> {

    long countByStatusIn(Collection<String> statuses);

    Page<ClientErrorReport> findByStatusOrderByUpdatedAtDesc(String status, Pageable pageable);

    Page<ClientErrorReport> findByStatusInOrderByUpdatedAtDesc(Collection<String> statuses, Pageable pageable);

    Page<ClientErrorReport> findAllByOrderByUpdatedAtDesc(Pageable pageable);

    @Query("""
            SELECT r FROM ClientErrorReport r
            WHERE r.fingerprint = :fp
              AND r.createdAt >= :since
              AND r.status <> 'resolved'
            ORDER BY r.updatedAt DESC
            """)
    List<ClientErrorReport> findOpenDuplicates(
            @Param("fp") String fingerprint,
            @Param("since") Instant since,
            Pageable pageable);
}
