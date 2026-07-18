package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Заявка на вывод средств (payout).
 * Статусы: pending → processing → completed | rejected | cancelled.
 * Сумма удерживается с доступного баланса при создании заявки и возвращается при отмене/отклонении.
 */
@Entity
@Table(name = "wallet_payout_requests")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WalletPayoutRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "amount_rub", nullable = false, precision = 12, scale = 2)
    private BigDecimal amountRub;

    /** "card" | "sbp" */
    @Column(name = "destination_type", nullable = false, length = 16)
    private String destinationType;

    /** Маскированные реквизиты получателя (номер карты / телефон СБП). */
    @Column(nullable = false, length = 64)
    private String destination;

    @Column(nullable = false, length = 16)
    private String status;

    /** Идентификатор выплаты у провайдера. */
    @Column(name = "payout_id", length = 128)
    private String payoutId;

    @Column(length = 512)
    private String comment;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "processed_at")
    private Instant processedAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) createdAt = Instant.now();
        if (status == null) status = "pending";
    }
}
