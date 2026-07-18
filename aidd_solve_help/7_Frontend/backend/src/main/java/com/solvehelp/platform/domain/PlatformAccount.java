package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Системный счёт платформы: накопленная комиссия (SERVICE_FEE).
 * Единственная строка с id = 1.
 */
@Entity
@Table(name = "platform_account")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PlatformAccount {

    public static final int PLATFORM_ACCOUNT_ID = 1;

    @Id
    private Integer id;

    @Column(name = "balance_rub", nullable = false, precision = 14, scale = 2)
    private BigDecimal balanceRub;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
