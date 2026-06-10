package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "wallet_ledger_entries")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WalletLedgerEntry {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "amount_rub", nullable = false, precision = 12, scale = 2)
    private BigDecimal amountRub;

    /** CREDIT — зачисление на доступный баланс; DEBIT — списание с доступного (в т.ч. заморозка). */
    @Column(nullable = false, length = 16)
    private String direction;

    @Column(nullable = false, length = 32)
    private String category;

    @Column(length = 512)
    private String title;

    @Column(name = "deal_id")
    private UUID dealId;

    @Column(name = "task_listing_id")
    private UUID taskListingId;

    @Column(name = "rental_listing_id")
    private UUID rentalListingId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @PrePersist
    public void prePersist() {
        if (createdAt == null) createdAt = Instant.now();
    }
}
