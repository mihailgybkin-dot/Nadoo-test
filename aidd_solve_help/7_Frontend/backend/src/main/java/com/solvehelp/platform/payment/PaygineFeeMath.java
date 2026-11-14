package com.solvehelp.platform.payment;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Издержки Best2Pay / Paygine по тарифу площадки:
 * карта in 2,6%; СБП in 1%; карта out 1% (min 30 ₽); СБП out 1%; ЮЛ out 0,5%.
 * НДС на комиссию ПЦ в тариф не включён (если появится в счетах — включить {@link #VAT}).
 */
public final class PaygineFeeMath {

    public static final BigDecimal CARD_IN_K = new BigDecimal("0.026");
    public static final BigDecimal SBP_IN_K = new BigDecimal("0.01");
    public static final BigDecimal CARD_OUT_K = new BigDecimal("0.01");
    public static final BigDecimal SBP_OUT_K = new BigDecimal("0.01");
    public static final BigDecimal UL_OUT_K = new BigDecimal("0.005");
    public static final BigDecimal CARD_OUT_MIN_RUB = new BigDecimal("30.00");
    public static final BigDecimal GUEST_K = new BigDecimal("0.05");
    public static final BigDecimal HOST_K = new BigDecimal("0.10");
    public static final BigDecimal FAMILY_K = new BigDecimal("0.06");
    /** УСН «доходы»: налог с нашей выручки, банковская комиссия из базы не вычитается. */
    public static final BigDecimal USN_INCOME_K = new BigDecimal("0.06");
    /** Минимум, который должен остаться площадке после банка и налога. */
    public static final BigDecimal MIN_AFTER_TAX_RUB = new BigDecimal("1.00");
    /** 0 — как в тарифе письма; не умножаем 2,6% на НДС. */
    public static final BigDecimal VAT = BigDecimal.ZERO;

    private PaygineFeeMath() {}

    public static BigDecimal cardInCost(BigDecimal amount) {
        BigDecimal fee = nz(amount).multiply(CARD_IN_K);
        if (VAT.compareTo(BigDecimal.ZERO) > 0) {
            fee = fee.multiply(BigDecimal.ONE.add(VAT));
        }
        return fee.setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal sbpInCost(BigDecimal amount) {
        return nz(amount).multiply(SBP_IN_K).setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal cardOutCost(BigDecimal amount) {
        BigDecimal pct = nz(amount).multiply(CARD_OUT_K).setScale(2, RoundingMode.HALF_UP);
        return pct.max(CARD_OUT_MIN_RUB);
    }

    public static BigDecimal sbpOutCost(BigDecimal amount) {
        return nz(amount).multiply(SBP_OUT_K).setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal ulOutCost(BigDecimal amount) {
        return nz(amount).multiply(UL_OUT_K).setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * P&amp;L аренды: выручка Nadoo (guest 5% + host 10% + hold fee)
     * минус in + выплата ФЛ + возврат залога + SDPurchase на р/с.
     */
    public static BigDecimal rentalMargin(BigDecimal service,
                                          BigDecimal depositInPiggy,
                                          BigDecimal holdFee,
                                          boolean cardIn,
                                          boolean cardOutToLandlord,
                                          boolean cardOutDepositRefund) {
        BigDecimal s = nz(service).setScale(2, RoundingMode.HALF_UP);
        BigDecimal d = nz(depositInPiggy).setScale(2, RoundingMode.HALF_UP);
        BigDecimal h = nz(holdFee).setScale(2, RoundingMode.HALF_UP);
        BigDecimal guest = s.multiply(GUEST_K).setScale(2, RoundingMode.HALF_UP);
        BigDecimal host = s.multiply(HOST_K).setScale(2, RoundingMode.HALF_UP);
        BigDecimal payer = s.add(guest).add(d).add(h);
        BigDecimal revenue = guest.add(host).add(h);
        BigDecimal fl = s.subtract(host).max(BigDecimal.ZERO);
        BigDecimal in = cardIn ? cardInCost(payer) : sbpInCost(payer);
        BigDecimal outFl = fl.compareTo(BigDecimal.ZERO) <= 0
                ? BigDecimal.ZERO.setScale(2)
                : (cardOutToLandlord ? cardOutCost(fl) : sbpOutCost(fl));
        BigDecimal outDep = d.compareTo(BigDecimal.ZERO) <= 0
                ? BigDecimal.ZERO.setScale(2)
                : (cardOutDepositRefund ? cardOutCost(d) : sbpOutCost(d));
        BigDecimal outIp = ulOutCost(revenue);
        return revenue.subtract(in).subtract(outFl).subtract(outDep).subtract(outIp)
                .setScale(2, RoundingMode.HALF_UP);
    }

    /** Карта на входе, выплаты ФЛ по СБП (предпочтительный контур). */
    public static boolean cardPayInAllowed(BigDecimal service, BigDecimal depositInPiggy, BigDecimal holdFee) {
        return rentalMargin(service, depositInPiggy, holdFee, true, false, false)
                .compareTo(BigDecimal.ZERO) >= 0;
    }

    public static BigDecimal familyMargin(BigDecimal reward, boolean cardIn, boolean cardOutToFl) {
        BigDecimal r = nz(reward).setScale(2, RoundingMode.HALF_UP);
        BigDecimal fee = r.multiply(FAMILY_K).setScale(2, RoundingMode.HALF_UP);
        BigDecimal payer = r.add(fee);
        BigDecimal in = cardIn ? cardInCost(payer) : sbpInCost(payer);
        BigDecimal out = cardOutToFl ? cardOutCost(r) : sbpOutCost(r);
        return fee.subtract(in).subtract(out).subtract(ulOutCost(fee))
                .setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Грубый P&amp;L сделки: platformRevenue − (inCost + outToFl + commissionToIpCost).
     */
    public static BigDecimal roughMargin(BigDecimal platformRevenue,
                                         BigDecimal payerAmount,
                                         BigDecimal flPayout,
                                         BigDecimal ipCommission,
                                         boolean cardIn,
                                         boolean cardOutToFl) {
        BigDecimal in = cardIn ? cardInCost(payerAmount) : sbpInCost(payerAmount);
        BigDecimal outFl = cardOutToFl ? cardOutCost(flPayout) : sbpOutCost(flPayout);
        BigDecimal outIp = ulOutCost(ipCommission);
        return nz(platformRevenue).subtract(in).subtract(outFl).subtract(outIp)
                .setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Минимальный payout на карту ФЛ, при котором 1% ≥ 30 ₽.
     * 30 / 0.01 = 3000 ₽.
     */
    public static BigDecimal cardOutBreakEvenGross() {
        return CARD_OUT_MIN_RUB.divide(CARD_OUT_K, 0, RoundingMode.CEILING);
    }

    /**
     * Делёж отмены: площадка удерживает не меньше своего сбора и не меньше круга Paygine
     * (вход + выход возврата + выход контрагенту + 0,5% вывода комиссии).
     * Если суммы не хватает на всё, сначала режется выплата контрагенту, затем возврат.
     * keep + counterparty + refund = paid.
     */
    public static CancelSplit cancelSplit(BigDecimal productKeep, BigDecimal paid,
                                          BigDecimal counterparty, boolean cardRail) {
        paid = nz(paid).setScale(2, RoundingMode.HALF_UP).max(BigDecimal.ZERO);
        productKeep = nz(productKeep).setScale(2, RoundingMode.HALF_UP).max(BigDecimal.ZERO).min(paid);
        counterparty = nz(counterparty).setScale(2, RoundingMode.HALF_UP).max(BigDecimal.ZERO);
        BigDecimal keep = productKeep;
        for (int i = 0; i < 6; i++) {
            if (keep.add(counterparty).compareTo(paid) > 0) {
                counterparty = paid.subtract(keep).max(BigDecimal.ZERO);
            }
            BigDecimal refund = paid.subtract(keep).subtract(counterparty).max(BigDecimal.ZERO);
            BigDecimal need = roundTripCost(paid, keep, refund, counterparty, cardRail).max(productKeep).min(paid);
            if (need.compareTo(keep) == 0) {
                return new CancelSplit(keep, counterparty, refund);
            }
            keep = need;
        }
        if (keep.add(counterparty).compareTo(paid) > 0) {
            counterparty = paid.subtract(keep).max(BigDecimal.ZERO);
        }
        BigDecimal refund = paid.subtract(keep).subtract(counterparty).max(BigDecimal.ZERO);
        return new CancelSplit(keep, counterparty, refund);
    }

    private static BigDecimal roundTripCost(BigDecimal paid, BigDecimal keep, BigDecimal refund,
                                            BigDecimal counterparty, boolean cardRail) {
        BigDecimal in = cardRail ? cardInCost(paid) : sbpInCost(paid);
        BigDecimal outRefund = refund.signum() > 0
                ? (cardRail ? cardOutCost(refund) : sbpOutCost(refund))
                : BigDecimal.ZERO;
        BigDecimal outParty = counterparty.signum() > 0
                ? (cardRail ? cardOutCost(counterparty) : sbpOutCost(counterparty))
                : BigDecimal.ZERO;
        return in.add(outRefund).add(outParty).add(ulOutCost(keep)).setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal usnTax(BigDecimal revenue) {
        return nz(revenue).multiply(USN_INCOME_K).setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Сколько добавить к оплате, чтобы после банка и налога 6% осталось не меньше 1 ₽.
     * Карта: выход 1% и не меньше 30 ₽. СБП: 1% без минимума.
     * Выбранный способ задаёт и вход, и выход. Налог считается со всей нашей выручки.
     * Даже для услуги 1 ₽ надбавка обязательна — плательщик покрывает круг Paygine.
     */
    public static BigDecimal lossCoverRub(BigDecimal productRevenue, BigDecimal payerBase,
                                          BigDecimal[] payouts, boolean cardRail) {
        productRevenue = nz(productRevenue).setScale(2, RoundingMode.HALF_UP).max(BigDecimal.ZERO);
        payerBase = nz(payerBase).setScale(2, RoundingMode.HALF_UP).max(BigDecimal.ZERO);
        BigDecimal surcharge = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        for (int i = 0; i < 24; i++) {
            BigDecimal payer = payerBase.add(surcharge);
            BigDecimal revenue = productRevenue.add(surcharge);
            BigDecimal in = cardRail ? cardInCost(payer) : sbpInCost(payer);
            BigDecimal outs = BigDecimal.ZERO;
            if (payouts != null) {
                for (BigDecimal p : payouts) {
                    BigDecimal amt = nz(p).setScale(2, RoundingMode.HALF_UP).max(BigDecimal.ZERO);
                    if (amt.signum() <= 0) {
                        continue;
                    }
                    outs = outs.add(cardRail ? cardOutCost(amt) : sbpOutCost(amt));
                }
            }
            BigDecimal need = in.add(outs).add(ulOutCost(revenue)).add(usnTax(revenue))
                    .add(MIN_AFTER_TAX_RUB).setScale(2, RoundingMode.HALF_UP);
            if (revenue.compareTo(need) >= 0) {
                return surcharge;
            }
            surcharge = surcharge.add(need.subtract(revenue)).setScale(2, RoundingMode.HALF_UP);
        }
        return surcharge;
    }

    /**
     * Период аренды / задание: gross + guest 5% + lossCover.
     * landlordNet = gross − host 10%. platformKeep = guest + host + cover.
     */
    public static CoveredCharge rentalOrTaskCharge(BigDecimal gross, boolean cardRail) {
        BigDecimal g = nz(gross).setScale(2, RoundingMode.HALF_UP).max(BigDecimal.ZERO);
        BigDecimal guest = g.multiply(GUEST_K).setScale(2, RoundingMode.HALF_UP);
        BigDecimal host = g.multiply(HOST_K).setScale(2, RoundingMode.HALF_UP);
        BigDecimal landlordNet = g.subtract(host).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        BigDecimal cover = lossCoverRub(guest.add(host), g.add(guest), new BigDecimal[]{landlordNet}, cardRail);
        BigDecimal guestWithCover = guest.add(cover).setScale(2, RoundingMode.HALF_UP);
        return new CoveredCharge(
                g.add(guestWithCover).setScale(2, RoundingMode.HALF_UP),
                guestWithCover,
                host,
                landlordNet,
                cover);
    }

    /** Семейное поручение: reward + 6% + lossCover. Ребёнку уходит reward целиком. */
    public static CoveredCharge familyCharge(BigDecimal reward, boolean cardRail) {
        BigDecimal r = nz(reward).setScale(2, RoundingMode.HALF_UP).max(BigDecimal.ZERO);
        BigDecimal fee = r.multiply(FAMILY_K).setScale(2, RoundingMode.HALF_UP);
        BigDecimal cover = lossCoverRub(fee, r.add(fee), new BigDecimal[]{r}, cardRail);
        BigDecimal feeWithCover = fee.add(cover).setScale(2, RoundingMode.HALF_UP);
        return new CoveredCharge(
                r.add(feeWithCover).setScale(2, RoundingMode.HALF_UP),
                feeWithCover,
                BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
                r,
                cover);
    }

    public record CoveredCharge(BigDecimal chargeRub, BigDecimal guestOrFamilyFeeRub,
                                BigDecimal hostFeeRub, BigDecimal payoutToFlRub, BigDecimal coverRub) {
        public BigDecimal platformKeepRub() {
            return nz(guestOrFamilyFeeRub).add(nz(hostFeeRub)).setScale(2, RoundingMode.HALF_UP);
        }
    }

    /**
     * Раздел залога. Арендодатель получает согласованную сумму целиком.
     * Если залог оплачен картой и уходит двумя карточными выплатами, из остатка арендатора
     * удерживается стоимость второго перевода (минимум банка уже оплачен один раз при брони)
     * вместе с налогом 6% и выводом 0,5% с этой суммы. Это не процент от залога.
     * Если остатка не хватает на вторую карточную выплату, остаток уходит по СБП.
     * Одна выплата и раздел по СБП дополнительной суммы не дают.
     */
    public static DepositSplitCost depositSplitCost(BigDecimal deposit, BigDecimal penalty, boolean cardRail) {
        deposit = nz(deposit).setScale(2, RoundingMode.HALF_UP).max(BigDecimal.ZERO);
        penalty = nz(penalty).setScale(2, RoundingMode.HALF_UP).max(BigDecimal.ZERO).min(deposit);
        BigDecimal remainder = deposit.subtract(penalty).setScale(2, RoundingMode.HALF_UP);
        if (!cardRail || penalty.signum() <= 0 || remainder.signum() <= 0) {
            return new DepositSplitCost(penalty, remainder, BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
                    !cardRail && remainder.signum() > 0);
        }
        BigDecimal reserved = cardOutCost(deposit);
        DepositSplitCost card = coverDepositSplit(penalty, remainder, reserved, true);
        if (card.tenantRub().signum() > 0) {
            return card;
        }
        return coverDepositSplit(penalty, remainder, reserved, false);
    }

    private static DepositSplitCost coverDepositSplit(BigDecimal penalty, BigDecimal remainder,
                                                      BigDecimal reserved, boolean cardRemainder) {
        BigDecimal fee = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        for (int i = 0; i < 12; i++) {
            BigDecimal tenant = remainder.subtract(fee).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
            BigDecimal second = tenant.signum() <= 0
                    ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
                    : (cardRemainder ? cardOutCost(tenant) : sbpOutCost(tenant));
            BigDecimal extra = cardOutCost(penalty).add(second).subtract(reserved).max(BigDecimal.ZERO)
                    .setScale(2, RoundingMode.HALF_UP);
            BigDecimal need = extra.add(ulOutCost(fee)).add(usnTax(fee)).setScale(2, RoundingMode.HALF_UP);
            if (cardRemainder && need.compareTo(remainder) > 0) {
                return new DepositSplitCost(penalty, BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
                        remainder, false);
            }
            if (fee.compareTo(need) >= 0 && tenant.signum() > 0) {
                return new DepositSplitCost(penalty, tenant, fee, !cardRemainder);
            }
            fee = need.min(remainder).setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal tenant = remainder.subtract(fee).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        if (cardRemainder && tenant.signum() <= 0) {
            return new DepositSplitCost(penalty, BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
                    remainder, false);
        }
        return new DepositSplitCost(penalty, tenant, fee, !cardRemainder);
    }

    public record DepositSplitCost(BigDecimal landlordRub, BigDecimal tenantRub,
                                    BigDecimal feeRub, boolean tenantViaSbp) {}

    public record CancelSplit(BigDecimal keep, BigDecimal counterparty, BigDecimal refund) {}

    private static BigDecimal nz(BigDecimal b) {
        return b != null ? b : BigDecimal.ZERO;
    }
}
