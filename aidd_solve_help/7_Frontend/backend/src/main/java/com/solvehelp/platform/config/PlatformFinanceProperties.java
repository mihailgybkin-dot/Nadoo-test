package com.solvehelp.platform.config;

import com.solvehelp.platform.payment.PaygineFeeMath;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Финансовые параметры платформы — application.yml / platform.*.
 * Split: host 10% + guest 5%; семья 6%; холд залога cover 4.5% (min 49).
 */
@Component
public class PlatformFinanceProperties {

    @Value("${platform.host-fee-percent:${platform.commission-percent:10}}")
    private BigDecimal hostFeePercent;

    @Value("${platform.guest-fee-percent:5}")
    private BigDecimal guestFeePercent;

    @Value("${platform.family-fee-percent:6}")
    private BigDecimal familyFeePercent;

    @Value("${platform.deposit-hold-fee-percent:4.5}")
    private BigDecimal depositHoldFeePercent;

    @Value("${platform.deposit-hold-fee-min-rub:49}")
    private BigDecimal depositHoldFeeMinRub;

    @Value("${platform.deposit-max-rub:200000}")
    private BigDecimal depositMaxRub;

    @Value("${platform.family-min-reward-rub:300}")
    private BigDecimal familyMinRewardRub;

    @Value("${platform.vat-rate-percent:0}")
    private BigDecimal vatRatePercent;

    @Value("${platform.cancellation-penalty-percent:50}")
    private BigDecimal cancellationPenaltyPercent;

    @Value("${platform.payout-hold-hours:72}")
    private int payoutHoldHours;

    /**
     * Ниже — на приёме только СБП. 0 = СБП без минимума, карта на входе не режется суммой
     * (убыток даёт min 30 ₽ на <em>выводе</em> карты).
     */
    @Value("${platform.card-payment-min-rub:0}")
    private BigDecimal cardPaymentMinRub;

    /**
     * Вывод на карту ФЛ: 1% с минимумом 30 ₽ → порог 3000 ₽. Ниже — только СБП / накопление.
     */
    @Value("${platform.card-payout-min-rub:3000}")
    private BigDecimal cardPayoutMinRub;

    /** @deprecated use hostFeePercent / hostFeeOf — оставлено для совместимости. */
    public BigDecimal commissionPercent() {
        return hostFeePercent;
    }

    public BigDecimal hostFeePercent() {
        return hostFeePercent;
    }

    public BigDecimal guestFeePercent() {
        return guestFeePercent;
    }

    public BigDecimal familyFeePercent() {
        return familyFeePercent;
    }

    public BigDecimal depositHoldFeePercent() {
        return depositHoldFeePercent;
    }

    public BigDecimal depositHoldFeeMinRub() {
        return depositHoldFeeMinRub;
    }

    public BigDecimal depositMaxRub() {
        return depositMaxRub;
    }

    public BigDecimal familyMinRewardRub() {
        return familyMinRewardRub;
    }

    public BigDecimal vatRatePercent() {
        return vatRatePercent;
    }

    public int payoutHoldHours() {
        return payoutHoldHours;
    }

    public BigDecimal cardPaymentMinRub() {
        return nz(cardPaymentMinRub).setScale(2, RoundingMode.HALF_UP);
    }

    public BigDecimal cardPayoutMinRub() {
        return nz(cardPayoutMinRub).setScale(2, RoundingMode.HALF_UP);
    }

    /** Карта на приёме по сумме платежа (СБП этим порогом не режется). */
    public boolean cardPaymentAllowed(BigDecimal amount) {
        BigDecimal min = cardPaymentMinRub();
        if (min.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        return nz(amount).compareTo(min) >= 0;
    }

    /**
     * Карта на входе в Кубышку: маржа при выплатах ФЛ по СБП ≥ 0.
     * СБП на входе всегда можно.
     */
    public boolean cardPayInAllowed(BigDecimal service, BigDecimal depositInPiggy, BigDecimal holdFee) {
        if (!cardPaymentAllowed(customerChargeOf(service).add(nz(depositInPiggy)).add(nz(holdFee)))) {
            return false;
        }
        return PaygineFeeMath.cardPayInAllowed(service, depositInPiggy, holdFee);
    }

    /** Вывод на карту ФЛ: не ниже 3000 ₽, иначе min 30 ₽ съедает 1%. */
    public boolean cardPayoutAllowed(BigDecimal amount) {
        return nz(amount).compareTo(cardPayoutMinRub()) >= 0;
    }

    public BigDecimal cancellationPenaltyPercent() {
        return cancellationPenaltyPercent;
    }

    public BigDecimal hostFeeRate() {
        return hostFeePercent.movePointLeft(2);
    }

    public BigDecimal guestFeeRate() {
        return guestFeePercent.movePointLeft(2);
    }

    public BigDecimal familyFeeRate() {
        return familyFeePercent.movePointLeft(2);
    }

    public BigDecimal depositHoldFeeRate() {
        return depositHoldFeePercent.movePointLeft(2);
    }

    public BigDecimal cancellationPenaltyRate() {
        return cancellationPenaltyPercent.movePointLeft(2);
    }

    public BigDecimal vatRate() {
        return vatRatePercent.movePointLeft(2);
    }

    /** Комиссия с выплаты исполнителю/арендодателю (host fee). */
    public BigDecimal hostFeeOf(BigDecimal gross) {
        return pct(gross, hostFeeRate());
    }

    /** Сервисный сбор с заказчика/арендатора (guest fee). */
    public BigDecimal guestFeeOf(BigDecimal gross) {
        return pct(gross, guestFeeRate());
    }

    /** Сколько платит заказчик/арендатор за услугу: gross + guest fee (+ НДС на fee если vat&gt;0). */
    public BigDecimal customerChargeOf(BigDecimal gross) {
        BigDecimal g = nz(gross).setScale(2, RoundingMode.HALF_UP);
        BigDecimal guest = guestFeeOf(g);
        return g.add(guest).add(vatOn(guest)).setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Оплата периода аренды/задания с обязательным lossCover (даже с 1 ₽):
     * gross + guest(+НДС) + надбавка, чтобы после Paygine и УСН 6% осталось ≥ 1 ₽.
     */
    public BigDecimal customerChargeWithCoverOf(BigDecimal gross, boolean cardRail) {
        return rentalOrTaskCover(gross, cardRail).chargeRub();
    }

    /** Guest (+НДС) + lossCover для периода аренды/задания. */
    public BigDecimal guestFeeWithCoverOf(BigDecimal gross, boolean cardRail) {
        return rentalOrTaskCover(gross, cardRail).guestOrFamilyFeeRub();
    }

    public PaygineFeeMath.CoveredCharge rentalOrTaskCover(BigDecimal gross, boolean cardRail) {
        BigDecimal g = nz(gross).setScale(2, RoundingMode.HALF_UP);
        BigDecimal guestBase = guestFeeOf(g);
        BigDecimal guest = guestBase.add(vatOn(guestBase)).setScale(2, RoundingMode.HALF_UP);
        BigDecimal host = hostFeeOf(g);
        BigDecimal landlordNet = hostPayoutOf(g);
        BigDecimal cover = PaygineFeeMath.lossCoverRub(
                guest.add(host), g.add(guest), new BigDecimal[]{landlordNet}, cardRail);
        BigDecimal guestWithCover = guest.add(cover).setScale(2, RoundingMode.HALF_UP);
        return new PaygineFeeMath.CoveredCharge(
                g.add(guestWithCover).setScale(2, RoundingMode.HALF_UP),
                guestWithCover,
                host,
                landlordNet,
                cover);
    }

    /** К выплате исполнителю/арендодателю. */
    public BigDecimal hostPayoutOf(BigDecimal gross) {
        BigDecimal g = nz(gross).setScale(2, RoundingMode.HALF_UP);
        return g.subtract(hostFeeOf(g)).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
    }

    /** Семейный сервисный сбор с родителя (ребёнок получает reward целиком). */
    public BigDecimal familyFeeOf(BigDecimal reward) {
        return pct(reward, familyFeeRate());
    }

    public BigDecimal familyChargeOf(BigDecimal reward) {
        BigDecimal r = nz(reward).setScale(2, RoundingMode.HALF_UP);
        BigDecimal fee = familyFeeOf(r);
        return r.add(fee).add(vatOn(fee)).setScale(2, RoundingMode.HALF_UP);
    }

    /** Семейное поручение с lossCover (карта/СБП). */
    public PaygineFeeMath.CoveredCharge familyCover(BigDecimal reward, boolean cardRail) {
        BigDecimal r = nz(reward).setScale(2, RoundingMode.HALF_UP);
        BigDecimal feeBase = familyFeeOf(r);
        BigDecimal fee = feeBase.add(vatOn(feeBase)).setScale(2, RoundingMode.HALF_UP);
        BigDecimal cover = PaygineFeeMath.lossCoverRub(fee, r.add(fee), new BigDecimal[]{r}, cardRail);
        BigDecimal feeWithCover = fee.add(cover).setScale(2, RoundingMode.HALF_UP);
        return new PaygineFeeMath.CoveredCharge(
                r.add(feeWithCover).setScale(2, RoundingMode.HALF_UP),
                feeWithCover,
                BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
                r,
                cover);
    }

    /**
     * Сбор за резервирование залога: max(minRub, percent × D). Без потолка «ради UX».
     * НДС на hold_fee при vat&gt;0 — сверху.
     */
    public BigDecimal holdFeeOf(BigDecimal deposit) {
        BigDecimal d = nz(deposit).setScale(2, RoundingMode.HALF_UP);
        if (d.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal pctFee = d.multiply(depositHoldFeeRate()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal fee = pctFee.max(nz(depositHoldFeeMinRub)).setScale(2, RoundingMode.HALF_UP);
        return fee.add(vatOn(fee)).setScale(2, RoundingMode.HALF_UP);
    }

    /** @deprecated используйте {@link #hostFeeOf(BigDecimal)}. */
    public BigDecimal commissionOf(BigDecimal gross) {
        return hostFeeOf(gross);
    }

    public BigDecimal cancellationPenaltyOf(BigDecimal base) {
        return pct(base, cancellationPenaltyRate());
    }

    public boolean depositWithinMax(BigDecimal deposit) {
        BigDecimal d = nz(deposit);
        return d.compareTo(BigDecimal.ZERO) <= 0 || d.compareTo(nz(depositMaxRub)) <= 0;
    }

    private BigDecimal vatOn(BigDecimal feeNet) {
        if (vatRatePercent == null || vatRatePercent.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return nz(feeNet).multiply(vatRate()).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal pct(BigDecimal gross, BigDecimal rate) {
        return nz(gross).multiply(rate).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal nz(BigDecimal b) {
        return b != null ? b : BigDecimal.ZERO;
    }
}
