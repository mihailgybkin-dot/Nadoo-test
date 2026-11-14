package com.solvehelp.platform.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlatformFinancePropertiesTest {

    private PlatformFinanceProperties props;

    @BeforeEach
    void setUp() {
        props = new PlatformFinanceProperties();
        ReflectionTestUtils.setField(props, "hostFeePercent", new BigDecimal("10"));
        ReflectionTestUtils.setField(props, "guestFeePercent", new BigDecimal("5"));
        ReflectionTestUtils.setField(props, "familyFeePercent", new BigDecimal("6"));
        ReflectionTestUtils.setField(props, "depositHoldFeePercent", new BigDecimal("4.5"));
        ReflectionTestUtils.setField(props, "depositHoldFeeMinRub", new BigDecimal("49"));
        ReflectionTestUtils.setField(props, "depositMaxRub", new BigDecimal("200000"));
        ReflectionTestUtils.setField(props, "familyMinRewardRub", new BigDecimal("300"));
        ReflectionTestUtils.setField(props, "vatRatePercent", BigDecimal.ZERO);
        ReflectionTestUtils.setField(props, "cancellationPenaltyPercent", new BigDecimal("50"));
        ReflectionTestUtils.setField(props, "payoutHoldHours", 72);
        ReflectionTestUtils.setField(props, "cardPaymentMinRub", BigDecimal.ZERO);
        ReflectionTestUtils.setField(props, "cardPayoutMinRub", new BigDecimal("3000"));
    }

    @Test
    void splitFeesOn1000() {
        BigDecimal p = new BigDecimal("1000.00");
        assertEquals(new BigDecimal("50.00"), props.guestFeeOf(p));
        assertEquals(new BigDecimal("100.00"), props.hostFeeOf(p));
        assertEquals(new BigDecimal("1050.00"), props.customerChargeOf(p));
        assertEquals(new BigDecimal("900.00"), props.hostPayoutOf(p));
    }

    @Test
    void holdFeeUsesPercentOrMin() {
        assertEquals(new BigDecimal("49.00"), props.holdFeeOf(new BigDecimal("100")));
        assertEquals(new BigDecimal("450.00"), props.holdFeeOf(new BigDecimal("10000")));
    }

    @Test
    void familyCharge() {
        BigDecimal r = new BigDecimal("1000.00");
        assertEquals(new BigDecimal("60.00"), props.familyFeeOf(r));
        assertEquals(new BigDecimal("1060.00"), props.familyChargeOf(r));
    }

    @Test
    void paygineRentalChargeMatchesBookingFormula() {
        BigDecimal rent = new BigDecimal("1500.00");
        BigDecimal deposit = BigDecimal.ZERO.setScale(2);
        BigDecimal total = deposit.add(props.customerChargeOf(rent)).add(props.holdFeeOf(deposit));
        assertEquals(new BigDecimal("1575.00"), total);
    }

    @Test
    void paygineRentalChargeWithPlatformDeposit() {
        BigDecimal rent = new BigDecimal("1000.00");
        BigDecimal deposit = new BigDecimal("500.00");
        BigDecimal total = deposit.add(props.customerChargeOf(rent)).add(props.holdFeeOf(deposit));
        assertEquals(new BigDecimal("1599.00"), total);
    }

    @Test
    void sbpHasNoPayInFloorCardOutMinIs3000() {
        assertEquals(new BigDecimal("0.00"), props.cardPaymentMinRub());
        assertEquals(new BigDecimal("3000.00"), props.cardPayoutMinRub());
        assertTrue(props.cardPaymentAllowed(new BigDecimal("50.00")));
        assertFalse(props.cardPayoutAllowed(new BigDecimal("2999.00")));
        assertTrue(props.cardPayoutAllowed(new BigDecimal("3000.00")));
        assertTrue(props.cardPayInAllowed(new BigDecimal("100.00"), BigDecimal.ZERO, BigDecimal.ZERO));
    }
}
