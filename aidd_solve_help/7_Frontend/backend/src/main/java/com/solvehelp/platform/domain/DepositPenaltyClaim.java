package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Претензия по залогу аренды (дефекты / ущерб) с частичным раскрытием.
 * Статусы: open | accepted | rejected | resolved | cancelled
 */
@Entity
@Table(name = "deposit_penalty_claims")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DepositPenaltyClaim {

    @Id
    private UUID id;

    @Column(name = "deal_id", nullable = false)
    private UUID dealId;

    @Column(name = "claimant_user_id", nullable = false)
    private UUID claimantUserId;

    @Column(name = "respondent_user_id")
    private UUID respondentUserId;

    @Column(name = "claimed_amount_rub", nullable = false, precision = 14, scale = 2)
    private BigDecimal claimedAmountRub;

    @Column(name = "approved_amount_rub", precision = 14, scale = 2)
    private BigDecimal approvedAmountRub;

    @Column(nullable = false, columnDefinition = "text")
    private String reason;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "evidence_urls", columnDefinition = "jsonb")
    private List<String> evidenceUrls;

    /** open | accepted | rejected | resolved | cancelled */
    @Column(nullable = false, length = 32)
    private String status;

    @Column(name = "resolution_comment", columnDefinition = "text")
    private String resolutionComment;

    @Column(name = "resolved_by")
    private UUID resolvedBy;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "updated_at")
    private Instant updatedAt;
}
