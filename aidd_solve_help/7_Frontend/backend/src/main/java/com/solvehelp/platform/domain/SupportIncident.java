package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "support_incidents")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class SupportIncident {

    public static final String TYPE_DEAL_DISPUTE = "deal_dispute";
    public static final String TYPE_DEPOSIT_CLAIM = "deposit_claim_support";
    public static final String TYPE_PAYMENT_STUCK = "payment_stuck";
    public static final String TYPE_SUPPORT_THREAD = "support_thread_open";

    public static final String STATUS_OPEN = "open";
    public static final String STATUS_IN_PROGRESS = "in_progress";
    public static final String STATUS_RESOLVED = "resolved";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "incident_type", nullable = false, length = 40)
    private String incidentType;

    @Column(nullable = false, length = 20)
    @Builder.Default
    private String status = STATUS_OPEN;

    @Column(nullable = false, length = 300)
    private String title;

    @Column(name = "chat_id")
    private UUID chatId;

    @Column(name = "deal_id")
    private UUID dealId;

    @Column(name = "deposit_claim_id")
    private UUID depositClaimId;

    @Column(name = "opened_by_user_id")
    private UUID openedByUserId;

    @Column(name = "assignee_admin_id")
    private UUID assigneeAdminId;

    @Column(name = "amount_rub", precision = 14, scale = 2)
    private BigDecimal amountRub;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "resolution_note", columnDefinition = "TEXT")
    private String resolutionNote;

    @PrePersist
    public void prePersist() {
        Instant now = Instant.now();
        if (createdAt == null) createdAt = now;
        if (updatedAt == null) updatedAt = now;
        if (status == null) status = STATUS_OPEN;
    }

    @PreUpdate
    public void preUpdate() {
        updatedAt = Instant.now();
    }
}
