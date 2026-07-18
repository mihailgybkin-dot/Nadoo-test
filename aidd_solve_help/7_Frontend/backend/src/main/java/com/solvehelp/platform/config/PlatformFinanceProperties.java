package com.solvehelp.platform.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Финансовые параметры платформы (комиссия, штрафы) — задаются в application.yml,
 * ключи platform.commission-percent / platform.cancellation-penalty-percent.
 */
@Component
public class PlatformFinanceProperties {

    @Value("${platform.commission-percent:10}")
    private BigDecimal commissionPercent;

    @Value("${platform.cancellation-penalty-percent:50}")
    private BigDecimal cancellationPenaltyPercent;

    /** Доля комиссии платформы, например 0.10 при 10%. */
    public BigDecimal commissionRate() {
        return commissionPercent.movePointLeft(2);
    }

    /** Доля штрафа за отмену, например 0.50 при 50%. */
    public BigDecimal cancellationPenaltyRate() {
        return cancellationPenaltyPercent.movePointLeft(2);
    }

    public BigDecimal commissionPercent() {
        return commissionPercent;
    }

    public BigDecimal cancellationPenaltyPercent() {
        return cancellationPenaltyPercent;
    }

    /** Комиссия с суммы (округление HALF_UP до копеек). */
    public BigDecimal commissionOf(BigDecimal gross) {
        return gross.multiply(commissionRate()).setScale(2, RoundingMode.HALF_UP);
    }

    /** Штраф за отмену с суммы (округление HALF_UP до копеек). */
    public BigDecimal cancellationPenaltyOf(BigDecimal base) {
        return base.multiply(cancellationPenaltyRate()).setScale(2, RoundingMode.HALF_UP);
    }
}
