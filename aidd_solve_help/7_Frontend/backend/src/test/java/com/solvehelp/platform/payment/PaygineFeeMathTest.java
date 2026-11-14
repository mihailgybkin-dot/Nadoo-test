package com.solvehelp.platform.payment;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PaygineFeeMathTest {

    @Test
    void cardOutMinEqualsPercentAt3000() {
        assertEquals(new BigDecimal("3000"), PaygineFeeMath.cardOutBreakEvenGross());
        assertEquals(new BigDecimal("30.00"), PaygineFeeMath.cardOutCost(new BigDecimal("300.00")));
        assertEquals(new BigDecimal("30.00"), PaygineFeeMath.cardOutCost(new BigDecimal("2999.00")));
        assertEquals(new BigDecimal("30.00"), PaygineFeeMath.cardOutCost(new BigDecimal("3000.00")));
        assertEquals(new BigDecimal("40.00"), PaygineFeeMath.cardOutCost(new BigDecimal("4000.00")));
    }

    @Test
    void sbpInOutOn100IsProfit() {
        assertEquals(new BigDecimal("12.97"),
                PaygineFeeMath.rentalMargin(new BigDecimal("100.00"), BigDecimal.ZERO, BigDecimal.ZERO,
                        false, false, false));
    }

    @Test
    void cardInCardOutOn100IsLossBecauseOf30Min() {
        assertEquals(new BigDecimal("-17.81"),
                PaygineFeeMath.rentalMargin(new BigDecimal("100.00"), BigDecimal.ZERO, BigDecimal.ZERO,
                        true, true, false));
    }

    @Test
    void cardInSbpOutOn100IsProfit() {
        assertTrue(PaygineFeeMath.cardPayInAllowed(new BigDecimal("100.00"), BigDecimal.ZERO, BigDecimal.ZERO));
        assertEquals(new BigDecimal("11.29"),
                PaygineFeeMath.rentalMargin(new BigDecimal("100.00"), BigDecimal.ZERO, BigDecimal.ZERO,
                        true, false, false));
    }

    @Test
    void cardDepositSplitTakesSecondTransferFromTenantRemainder() {
        PaygineFeeMath.DepositSplitCost split = PaygineFeeMath.depositSplitCost(
                new BigDecimal("1000.00"), new BigDecimal("700.00"), true);
        assertEquals(new BigDecimal("700.00"), split.landlordRub());
        assertEquals(new BigDecimal("267.92"), split.tenantRub());
        assertEquals(new BigDecimal("32.08"), split.feeRub());
        assertFalse(split.tenantViaSbp());

        PaygineFeeMath.DepositSplitCost sbp = PaygineFeeMath.depositSplitCost(
                new BigDecimal("1000.00"), new BigDecimal("700.00"), false);
        assertEquals(new BigDecimal("700.00"), sbp.landlordRub());
        assertEquals(new BigDecimal("300.00"), sbp.tenantRub());
        assertEquals(new BigDecimal("0.00"), sbp.feeRub());

        PaygineFeeMath.DepositSplitCost whole = PaygineFeeMath.depositSplitCost(
                new BigDecimal("1000.00"), new BigDecimal("1000.00"), true);
        assertEquals(new BigDecimal("1000.00"), whole.landlordRub());
        assertEquals(new BigDecimal("0.00"), whole.tenantRub());
        assertEquals(new BigDecimal("0.00"), whole.feeRub());

        PaygineFeeMath.DepositSplitCost tiny = PaygineFeeMath.depositSplitCost(
                new BigDecimal("1000.00"), new BigDecimal("980.00"), true);
        assertEquals(new BigDecimal("980.00"), tiny.landlordRub());
        assertEquals(new BigDecimal("19.79"), tiny.tenantRub());
        assertEquals(new BigDecimal("0.21"), tiny.feeRub());
        assertTrue(tiny.tenantViaSbp());
    }

    @Test
    void smallCardDealKeepsOneRubleAfterUsnTax() {
        assertEquals(new BigDecimal("21.67"), coverRent(new BigDecimal("100.00"), true));
        assertEquals(new BigDecimal("0.00"), coverRent(new BigDecimal("100.00"), false));
        assertEquals(new BigDecimal("15.47"), coverTask(new BigDecimal("150.00"), true));
        assertEquals(new BigDecimal("32.53"), coverFamily(new BigDecimal("50.00"), true));
    }

    @Test
    void oneRubleDealsStayNonNegativeAfterCover() {
        assertMarginAtLeastOne(PaygineFeeMath.rentalOrTaskCharge(new BigDecimal("1.00"), true), true);
        assertMarginAtLeastOne(PaygineFeeMath.rentalOrTaskCharge(new BigDecimal("1.00"), false), false);
        assertMarginAtLeastOne(PaygineFeeMath.familyCharge(new BigDecimal("1.00"), true), true);
        assertMarginAtLeastOne(PaygineFeeMath.familyCharge(new BigDecimal("1.00"), false), false);
    }

    private static void assertMarginAtLeastOne(PaygineFeeMath.CoveredCharge c, boolean card) {
        BigDecimal keep = c.platformKeepRub();
        BigDecimal in = card ? PaygineFeeMath.cardInCost(c.chargeRub()) : PaygineFeeMath.sbpInCost(c.chargeRub());
        BigDecimal out = card
                ? PaygineFeeMath.cardOutCost(c.payoutToFlRub())
                : PaygineFeeMath.sbpOutCost(c.payoutToFlRub());
        BigDecimal costs = in.add(out)
                .add(PaygineFeeMath.ulOutCost(keep))
                .add(PaygineFeeMath.usnTax(keep));
        BigDecimal net = keep.subtract(costs);
        assertTrue(net.compareTo(new BigDecimal("1.00")) >= 0,
                () -> "net=" + net + " keep=" + keep + " charge=" + c.chargeRub()
                        + " cover=" + c.coverRub() + " card=" + card);
    }

    private static BigDecimal coverRent(BigDecimal service, boolean card) {
        BigDecimal guest = service.multiply(new BigDecimal("0.05")).setScale(2, java.math.RoundingMode.HALF_UP);
        BigDecimal host = service.multiply(new BigDecimal("0.10")).setScale(2, java.math.RoundingMode.HALF_UP);
        return PaygineFeeMath.lossCoverRub(guest.add(host), service.add(guest),
                new BigDecimal[]{service.subtract(host)}, card);
    }

    private static BigDecimal coverTask(BigDecimal reward, boolean card) {
        BigDecimal guest = reward.multiply(new BigDecimal("0.05")).setScale(2, java.math.RoundingMode.HALF_UP);
        BigDecimal host = reward.multiply(new BigDecimal("0.10")).setScale(2, java.math.RoundingMode.HALF_UP);
        return PaygineFeeMath.lossCoverRub(guest.add(host), reward.add(guest),
                new BigDecimal[]{reward.subtract(host)}, card);
    }

    private static BigDecimal coverFamily(BigDecimal reward, boolean card) {
        BigDecimal fee = reward.multiply(new BigDecimal("0.06")).setScale(2, java.math.RoundingMode.HALF_UP);
        return PaygineFeeMath.lossCoverRub(fee, reward.add(fee), new BigDecimal[]{reward}, card);
    }

    @Test
    void family300CardOutIsLossSbpIsProfit() {
        assertTrue(PaygineFeeMath.familyMargin(new BigDecimal("300.00"), false, false)
                .compareTo(BigDecimal.ZERO) > 0);
        assertTrue(PaygineFeeMath.familyMargin(new BigDecimal("300.00"), true, true)
                .compareTo(BigDecimal.ZERO) < 0);
        // С lossCover карточка 300 ₽ уже не минус.
        PaygineFeeMath.CoveredCharge covered = PaygineFeeMath.familyCharge(new BigDecimal("300.00"), true);
        BigDecimal keep = covered.platformKeepRub();
        BigDecimal costs = PaygineFeeMath.cardInCost(covered.chargeRub())
                .add(PaygineFeeMath.cardOutCost(covered.payoutToFlRub()))
                .add(PaygineFeeMath.ulOutCost(keep))
                .add(PaygineFeeMath.usnTax(keep));
        assertTrue(keep.subtract(costs).compareTo(new BigDecimal("1.00")) >= 0);
    }
}
