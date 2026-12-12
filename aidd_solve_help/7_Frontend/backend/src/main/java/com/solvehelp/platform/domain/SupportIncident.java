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
    /** Истечение travel/no-start: review без авто-strike и без смены finance. */
    public static final String TYPE_TASK_TIMEOUT_REVIEW = "task_timeout_review";
    /** Исполнитель отменил после старта дороги — review без авто-strike. */
    public static final String TYPE_TASK_EXEC_CANCEL_REVIEW = "task_exec_cancel_review";
    /** Заказчик отменил после старта дороги исполнителя — review + возможная компенсация из холда. */
    public static final String TYPE_TASK_CUST_CANCEL_REVIEW = "task_cust_cancel_review";
    /** Заказчик не встретил исполнителя — review без авто-strike. */
    public static final String TYPE_TASK_CUST_NOSHOW_REVIEW = "task_cust_noshow_review";
    /** Несоответствие описания задания — холд сохраняется до решения поддержки. */
    public static final String TYPE_TASK_MISMATCH_REVIEW = "task_mismatch_review";

    public static final String STATUS_OPEN = "open";
    public static final String STATUS_IN_PROGRESS = "in_progress";
    public static final String STATUS_NEEDS_INFO = "needs_info";
    public static final String STATUS_RESOLVED = "resolved";

    public static final String MONEY_NONE = "none";
    public static final String MONEY_NOT_APPLICABLE = "not_applicable";
    public static final String MONEY_PENDING = "pending";
    public static final String MONEY_SUCCEEDED = "succeeded";
    public static final String MONEY_FAILED = "failed";
    public static final String MONEY_BLOCKED_HOLD = "blocked_hold_state";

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

    @Column(name = "subject_user_id")
    private UUID subjectUserId;

    @Column(name = "subject_role", length = 32)
    private String subjectRole;

    @Column(name = "reason_code", length = 64)
    private String reasonCode;

    @Column(name = "money_status", length = 32)
    private String moneyStatus;

    @Column(name = "money_detail", columnDefinition = "TEXT")
    private String moneyDetail;

    @Column(name = "money_op_key", length = 160)
    private String moneyOpKey;

    @Column(name = "discipline_event_id")
    private UUID disciplineEventId;

    @Column(name = "evidence_json", columnDefinition = "TEXT")
    private String evidenceJson;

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
        if (moneyStatus == null) moneyStatus = MONEY_NONE;
    }

    @PreUpdate
    public void preUpdate() {
        updatedAt = Instant.now();
    }
}
