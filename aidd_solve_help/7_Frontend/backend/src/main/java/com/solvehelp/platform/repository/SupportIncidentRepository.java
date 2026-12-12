package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.SupportIncident;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SupportIncidentRepository extends JpaRepository<SupportIncident, UUID> {

    Page<SupportIncident> findByStatusOrderByCreatedAtAsc(String status, Pageable pageable);

    Page<SupportIncident> findByStatusAndIncidentTypeOrderByCreatedAtAsc(String status, String incidentType, Pageable pageable);

    long countByStatus(String status);

    Optional<SupportIncident> findFirstByChatIdAndStatusInOrderByCreatedAtDesc(UUID chatId, List<String> statuses);

    Optional<SupportIncident> findFirstByDealIdAndIncidentTypeAndStatusInOrderByCreatedAtDesc(
            UUID dealId, String incidentType, List<String> statuses);

    Optional<SupportIncident> findFirstByDepositClaimIdAndStatusInOrderByCreatedAtDesc(
            UUID depositClaimId, List<String> statuses);

    Page<SupportIncident> findAllByOrderByCreatedAtAsc(Pageable pageable);

    Page<SupportIncident> findByIncidentTypeOrderByCreatedAtAsc(String incidentType, Pageable pageable);

    @Query("SELECT COUNT(i) FROM SupportIncident i WHERE i.status IN :statuses")
    long countByStatusIn(@Param("statuses") List<String> statuses);

    List<SupportIncident> findByDealIdOrderByCreatedAtDesc(UUID dealId);
}
