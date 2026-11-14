package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Эскроу по сделке на номинальном счёте (Сбер).
 * Статусы: pending_payment → held → settled | refunded | failed
 */
@Entity
@Table(name = "deal_escrow")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DealEscrow {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "deal_id", nullable = false, unique = true)
    private UUID dealId;

    @Column(name = "payer_user_id", nullable = false)
    private UUID payerUserId;

    @Column(name = "amount_rub", nullable = false, precision = 14, scale = 2)
    private BigDecimal amountRub;

    /** pending_payment | held | settled | refunded | failed */
    @Column(nullable = false, length = 32)
    private String status;

    @Column(name = "provider_id", length = 32)
    private String providerId;

    @Column(name = "external_payment_id", length = 128)
    private String externalPaymentId;

    @Column(name = "deposit_rub", precision = 14, scale = 2)
    private BigDecimal depositRub;

    @Column(name = "rent_or_task_rub", precision = 14, scale = 2)
    private BigDecimal rentOrTaskRub;

    @Column(name = "delivery_rub", precision = 14, scale = 2)
    private BigDecimal deliveryRub;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "held_at")
    private Instant heldAt;

    @Column(name = "settled_at")
    private Instant settledAt;

    @Column(name = "refunded_at")
    private Instant refundedAt;

    /** Исполнитель / арендодатель — бенефициар номинального счёта. */
    @Column(name = "beneficiary_user_id")
    private UUID beneficiaryUserId;

    @Column(name = "external_deal_id", length = 128)
    private String externalDealId;

    @Column(name = "external_settlement_id", length = 128)
    private String externalSettlementId;

    @Column(name = "commission_rub", precision = 14, scale = 2)
    private BigDecimal commissionRub;

    @Column(name = "settled_gross_rub", precision = 14, scale = 2)
    private BigDecimal settledGrossRub;

    @Column(name = "refunded_gross_rub", precision = 14, scale = 2)
    private BigDecimal refundedGrossRub;

    /** ID неразнесённой транзакции Сбера после identify (ЮKassa → номинальный счёт). */
    @Column(name = "sber_identified_tx_id", length = 128)
    private String sberIdentifiedTxId;
}
