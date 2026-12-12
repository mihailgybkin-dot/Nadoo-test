package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "user_discipline_event")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UserDisciplineEvent {

    public static final String TYPE_STRIKE = "strike";
    public static final String TYPE_BLOCK_OPEN = "block_open";
    public static final String TYPE_BLOCK_EXTEND = "block_extend";
    public static final String TYPE_OVERTURN = "overturn";

    public static final String STATUS_CONFIRMED = "confirmed";
    public static final String STATUS_OVERTURNED = "overturned";

    public static final String ROLE_EXECUTOR = "executor";
    public static final String ROLE_CUSTOMER = "customer";
    public static final String ROLE_TENANT = "tenant";
    public static final String ROLE_LANDLORD = "landlord";

    public static final String REASON_EXEC_CANCEL_AFTER_TRAVEL = "exec_cancel_after_travel";
    public static final String REASON_EXEC_NOSHOW_CONFIRMED = "exec_noshow_confirmed";
    public static final String REASON_CUST_CANCEL_AFTER_TRAVEL = "cust_cancel_after_travel";
    public static final String REASON_CUST_NOSHOW_CONFIRMED = "cust_noshow_confirmed";
    public static final String REASON_MISMATCH_CONFIRMED = "mismatch_confirmed";
    /** Подтверждённое повреждение вещи / удержание из залога (арендатор). */
    public static final String REASON_DEPOSIT_DAMAGE_CONFIRMED = "deposit_damage_confirmed";
    /** Отмена аренды арендатором со штрафом (после бесплатного окна). */
    public static final String REASON_TENANT_CANCEL_WITH_PENALTY = "tenant_cancel_with_penalty";
    /** Автоотмена брони: арендатор не забрал вещь в срок (hang / grace). */
    public static final String REASON_TENANT_BOOKING_NOSHOW = "tenant_booking_noshow";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(nullable = false, length = 16)
    private String scale;

    @Column(nullable = false, length = 32)
    private String role;

    @Column(name = "event_type", nullable = false, length = 32)
    private String eventType;

    @Column(name = "reason_code", nullable = false, length = 64)
    private String reasonCode;

    @Column(name = "family_key", length = 120)
    private String familyKey;

    @Column(name = "deal_id")
    private UUID dealId;

    @Column(name = "listing_id")
    private UUID listingId;

    @Column(nullable = false, length = 24)
    private String status;

    @Column(name = "actor_user_id")
    private UUID actorUserId;

    @Column(name = "block_from")
    private Instant blockFrom;

    @Column(name = "block_to")
    private Instant blockTo;

    @Column(name = "month_ym", nullable = false, length = 7)
    private String monthYm;

    @Column(name = "idempotency_key", nullable = false, unique = true, length = 160)
    private String idempotencyKey;

    @Column(columnDefinition = "TEXT")
    private String comment;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "overturned_at")
    private Instant overturnedAt;

    @Column(name = "overturned_by")
    private UUID overturnedBy;

    @Column(name = "overturn_of_event_id")
    private UUID overturnOfEventId;
}
