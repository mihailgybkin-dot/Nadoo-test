package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Deal;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DepositStepCompleteTest {

    @Test
    void zeroDepositIsComplete() {
        Deal d = Deal.builder()
                .escrowDepositRub(BigDecimal.ZERO)
                .depositMethod("none")
                .build();
        assertTrue(DealsService.isDepositStepComplete(d));
    }

    @Test
    void pendingPlatformDepositBlocksActs() {
        Deal d = Deal.builder()
                .escrowDepositRub(new BigDecimal("1000.00"))
                .depositMethod("platform")
                .depositHoldStatus("pending")
                .build();
        assertFalse(DealsService.isDepositStepComplete(d));
    }

    @Test
    void heldDepositAllowsActs() {
        Deal d = Deal.builder()
                .escrowDepositRub(new BigDecimal("1000.00"))
                .depositMethod("platform")
                .depositHoldStatus("held")
                .depositConfirmedAt(Instant.now())
                .build();
        assertTrue(DealsService.isDepositStepComplete(d));
    }

    @Test
    void cashAckedAllowsActs() {
        Deal d = Deal.builder()
                .escrowDepositRub(new BigDecimal("500.00"))
                .depositMethod("cash")
                .depositHoldStatus("cash_acked")
                .depositConfirmedAt(Instant.now())
                .build();
        assertTrue(DealsService.isDepositStepComplete(d));
    }
}
