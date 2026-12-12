package com.solvehelp.platform.service;

import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.RentalListing;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.payment.PaygineFeeMath;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.RentalListingRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.util.RentalDescriptionMeta;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Автосписание аренды: после актов приёма-передачи выплачиваем предоплаченные
 * часы/сутки арендодателю (и комиссию площадки), таймер следующего списания —
 * на конец этой предоплаты. Дальше каждый час или сутки. Залог в Кубышке не трогаем.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RentalRenewalService {

    private final DealRepository dealRepository;
    private final RentalListingRepository rentalListingRepository;
    private final UserRepository userRepository;
    private final WalletService walletService;
    private final NotificationService notificationService;
    private final RentalCardPaymentService rentalCardPaymentService;
    private final EscrowPaymentService escrowPaymentService;
    private final ClientErrorReportService clientErrorReportService;
    private final PlatformFinanceProperties financeProperties;

    private static BigDecimal nz(BigDecimal b) {
        return b != null ? b : BigDecimal.ZERO;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void renewOne(UUID dealId) {
        chargeInternal(dealId, false);
    }

    /**
     * Приоритет поддержки: списать час/сутки без ожидания актов и таймера.
     * Залог в Кубышке по-прежнему не трогаем.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean forceChargePeriod(UUID dealId) {
        return chargeInternal(dealId, true);
    }

    private boolean chargeInternal(UUID dealId, boolean supportPriority) {
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null || !"rental".equals(d.getDealType())) {
            return false;
        }
        String status = d.getStatus();
        boolean canCharge = "active".equals(status) || "return_requested".equals(status)
                || (supportPriority && ("dispute".equals(status) || "completed".equals(status)));
        if (!canCharge || "cancelled".equals(status)) {
            return false;
        }
        if (d.getTenantId() == null || d.getLandlordId() == null || d.getRentalListingId() == null) {
            return false;
        }
        if (!d.isFirstPeriodPaidToLandlord() && !supportPriority && !bothHandoverActsSigned(d)) {
            return false;
        }
        RentalListing listing = rentalListingRepository.findById(d.getRentalListingId()).orElse(null);
        if (listing == null) {
            return false;
        }
        PeriodSpec spec = periodSpec(d, listing);
        boolean paygine = RentalCardPaymentService.isPaygineRail(d.getPaymentRail());
        if (!d.isFirstPeriodPaidToLandlord()) {
            // Короткий backoff после сбоя (2 мин) соблюдаем; старый 6-часовой не держит Кубышку.
            if (!supportPriority && d.getRentalNextChargeAt() != null
                    && d.getRentalNextChargeAt().isAfter(Instant.now())
                    && Duration.between(Instant.now(), d.getRentalNextChargeAt()).compareTo(Duration.ofMinutes(5)) <= 0) {
                return false;
            }
            BigDecimal firstAmount = firstPayoutAmount(d, spec);
            BigDecimal settled = nz(escrowPaymentService.settledGrossRub(d.getId()));
            // p0 мог уйти частично (hold-fee ошибочно резервировали в piggy) — не крутить PayOut forever.
            boolean p0Done = firstAmount.compareTo(BigDecimal.ZERO) > 0
                    && (settled.compareTo(firstAmount) >= 0
                    || escrowPaymentService.isPaygineP0Settled(d.getId()));
            if (p0Done) {
                Duration covered = spec.period().multipliedBy(Math.max(1, prepaidUnits(d)));
                log.info("First period already settled in escrow, mark paid deal {} settled={} need={}",
                        d.getId(), settled, firstAmount);
                markPeriodPaid(d, covered, true);
                return true;
            }
            if (dealClosed(d) && d.getRentalNextChargeAt() != null
                    && d.getRentalNextChargeAt().isAfter(Instant.now())) {
                return false;
            }
            if (paygine) {
                if (!escrowPaymentService.completeAuthorizedPeriodHold(d.getId())) {
                    log.warn("Paygine SDComplete before first period failed deal {}", d.getId());
                    return false;
                }
                escrowPaymentService.preparePaygineSplit(d.getId(), true);
            }
            return chargePeriod(d, listing, spec, 0, true, supportPriority);
        }
        if (!supportPriority) {
            if (!"active".equals(status)) {
                return false;
            }
            if (d.getRentalNextChargeAt() == null || d.getRentalNextChargeAt().isAfter(Instant.now())) {
                return false;
            }
        }
        // forceChargePeriod после первого часа обходит таймер (админка). Urgent-retry после актов
        // не должен сюда заходить, если firstPeriodPaid уже true — см. scheduleUrgentFirstPeriodRetries.
        if (supportPriority && paygine) {
            escrowPaymentService.preparePaygineSplit(d.getId(), true);
        }
        return chargePeriod(d, listing, spec, nextPeriodIndex(d, spec.period()), false, supportPriority);
    }

    private boolean chargePeriod(Deal d, RentalListing listing, PeriodSpec spec, int periodIndex, boolean first,
                                 boolean supportPriority) {
        int units = first ? prepaidUnits(d) : 1;
        BigDecimal amount = first ? firstPayoutAmount(d, spec) : spec.amount();
        Duration covered = spec.period().multipliedBy(Math.max(1, units));
        String periodLabel = first ? prepaidLabel(spec, units) : spec.label();
        String shortTitle = listing.getTitle();
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            markPeriodPaid(d, covered, first);
            return true;
        }
        boolean ok;
        if (RentalCardPaymentService.RAIL_CARD_HOLD.equals(d.getPaymentRail())) {
            if (first) {
                ok = true;
            } else {
                ok = rentalCardPaymentService.chargeRenewalFromCard(d, amount, periodLabel, shortTitle);
                d = dealRepository.findById(d.getId()).orElse(d);
                if (ok && d.getRentalPendingRenewalPaymentId() != null
                        && !d.getRentalPendingRenewalPaymentId().isBlank()) {
                    return true;
                }
            }
        } else if (RentalCardPaymentService.isPaygineRail(d.getPaymentRail())) {
            ok = chargePayginePeriod(d, amount, periodIndex, periodLabel, shortTitle, supportPriority);
        } else if (first && escrowPaymentService.isEscrowHeld(d.getId())) {
            ok = supportPriority
                    ? escrowPaymentService.settleHeldEscrowPriority(d.getId(), d.getLandlordId(), amount, "p" + periodIndex)
                    : escrowPaymentService.settleHeldEscrow(d.getId(), d.getLandlordId(), amount, "p" + periodIndex);
        } else {
            ok = chargeFromWallet(d, amount, periodLabel, shortTitle);
        }
            if (!ok) {
            // «Недостаточно средств для продления» — только живая аренда (следующий час/сутки).
            // Первый период, закрытые сделки и догон Кубышки не спамят уведомлениями.
            boolean liveRenewal = !first && !supportPriority && "active".equals(d.getStatus());
            if (liveRenewal) {
                notificationService.notifyRentalRenewalFailed(
                        d.getTenantId(), d.getLandlordId(), d.getId(), d.getRentalListingId(), amount, shortTitle);
            }
            Duration backoff;
            if (first && dealClosed(d)) {
                backoff = Duration.ofDays(7);
            } else if (first) {
                // После актов цель ≤10 с: короткий backoff, не 2 минуты.
                backoff = Duration.ofSeconds(5);
            } else if (liveRenewal) {
                backoff = Duration.ofMinutes(60);
            } else {
                backoff = Duration.ofHours(6);
            }
            d.setRentalNextChargeAt(Instant.now().plus(backoff));
            dealRepository.save(d);
            return false;
        }
        markPeriodPaid(d, covered, first);
        if (first) {
            notificationService.notifyRentalFirstPayout(
                    d.getTenantId(), d.getLandlordId(), d.getId(), d.getRentalListingId(),
                    amount, BigDecimal.ZERO, shortTitle);
        } else {
            notificationService.notifyRentalRenewalCharged(
                    d.getTenantId(), d.getLandlordId(), d.getId(), d.getRentalListingId(),
                    amount, periodLabel, shortTitle);
        }
        return true;
    }

    private boolean chargePayginePeriod(Deal d, BigDecimal amount, int periodIndex,
                                        String periodLabel, String shortTitle, boolean supportPriority) {
        String kind = "p" + periodIndex;
        boolean cardRail = RentalCardPaymentService.RAIL_PAYGINE.equals(d.getPaymentRail());
        // Продление (не первый период): guest 5% + lossCover обязательны, иначе мелкий час в минус.
        PaygineFeeMath.CoveredCharge covered = periodIndex > 0
                ? financeProperties.rentalOrTaskCover(amount, cardRail)
                : null;
        BigDecimal renewalGuest = covered != null ? covered.guestOrFamilyFeeRub() : BigDecimal.ZERO;
        BigDecimal needInPiggy = covered != null ? covered.chargeRub() : amount;
        BigDecimal reserved = reservedInPiggy(d);
        BigDecimal fees = nz(escrowPaymentService.platformFeesDueRub(d));
        Optional<BigDecimal> live = Optional.ofNullable(escrowPaymentService.livePiggyBalanceRub(d.getId()))
                .orElse(Optional.empty());
        BigDecimal ledger = nz(escrowPaymentService.escrowRemainingRub(d.getId()));
        // Живой 0 ≠ «неизвестно»: иначе ledger (холд на карте) даёт ложный available и SDPayOut 245.
        BigDecimal piggy = live.orElse(ledger);
        BigDecimal available = piggy.subtract(reserved).subtract(fees).max(BigDecimal.ZERO);
        if (available.compareTo(needInPiggy) < 0) {
            if (periodIndex == 0) {
                BigDecimal settled = nz(escrowPaymentService.settledGrossRub(d.getId()));
                if (settled.compareTo(amount) >= 0 || escrowPaymentService.isPaygineP0Settled(d.getId())) {
                    return true;
                }
                if (available.compareTo(BigDecimal.ZERO) <= 0) {
                    // AUTHORIZED ещё на карте — дожать Complete, не слать PayOut в пустую Кубышку.
                    if (escrowPaymentService.completeAuthorizedPeriodHold(d.getId())
                            || escrowPaymentService.materializeAuthorizedHoldToPiggy(d.getId())) {
                        live = Optional.ofNullable(escrowPaymentService.livePiggyBalanceRub(d.getId()))
                                .orElse(Optional.empty());
                        piggy = live.orElse(ledger);
                        available = piggy.subtract(reserved).subtract(fees).max(BigDecimal.ZERO);
                    }
                }
                if (available.compareTo(BigDecimal.ZERO) <= 0) {
                    if (dealClosed(d)) {
                        log.warn("Skip first-period catch-up, piggy empty after close deal {} need={}",
                                d.getId(), amount);
                        return false;
                    }
                    clientErrorReportService.reportPaymentFailure(
                            "rental.period",
                            "Недостаточно средств аренды без залога",
                            d.getLandlordId(), d.getId(),
                            "available=" + available + " need=" + amount + " reserved=" + reserved);
                    return false;
                }
                if (available.compareTo(needInPiggy) < 0) {
                    amount = available;
                }
            } else {
                boolean topped = escrowPaymentService.topUpPayginePiggyFromSavedCard(
                        d.getId(), d.getTenantId(), needInPiggy, kind);
                if (!topped) {
                    String err = escrowPaymentService.lastPaygineError();
                    clientErrorReportService.reportPaymentFailure(
                            "rental.period",
                            "Не удалось списать " + periodLabel + " аренды с карты арендатора",
                            d.getTenantId(), d.getId(), err);
                    return false;
                }
            }
        }
        boolean ok = supportPriority
                ? escrowPaymentService.settleHeldEscrowPriority(d.getId(), d.getLandlordId(), amount, kind)
                : escrowPaymentService.settleHeldEscrow(d.getId(), d.getLandlordId(), amount, kind);
        if (!ok) {
            clientErrorReportService.reportPaymentFailure(
                    "rental.period",
                    "Не удалось перечислить " + periodLabel + " аренды арендодателю",
                    d.getLandlordId(), d.getId(), escrowPaymentService.lastPaygineError());
            return false;
        }
        if (renewalGuest.compareTo(BigDecimal.ZERO) > 0) {
            String feeKind = periodIndex < 10 ? "r" + periodIndex : "rn";
            if (!escrowPaymentService.capturePaygineFeeAmount(d.getId(), renewalGuest, feeKind)) {
                log.warn("Paygine renewal guest/cover capture failed deal {} amount {} kind {}",
                        d.getId(), renewalGuest, feeKind);
            }
        }
        return true;
    }

    private boolean chargeFromWallet(Deal d, BigDecimal amount, String periodLabel, String shortTitle) {
        User tenant = userRepository.findById(d.getTenantId()).orElse(null);
        if (tenant == null) {
            return false;
        }
        // Внутренний баланс: без эквайринга Paygine, но guest+host всё равно; cover не нужен (нет B2P).
        BigDecimal guest = financeProperties.guestFeeOf(amount);
        BigDecimal need = amount.add(guest).setScale(2, RoundingMode.HALF_UP);
        if (nz(tenant.getBalanceRub()).compareTo(need) < 0) {
            return false;
        }
        boolean ok = walletService.transferRentRenewalFromBalance(
                d.getTenantId(), d.getLandlordId(), amount, d.getId(), d.getRentalListingId(),
                periodLabel, shortTitle);
        if (ok && guest.compareTo(BigDecimal.ZERO) > 0) {
            walletService.creditPlatformServiceFee(d.getTenantId(), guest, d.getId(),
                    d.getRentalListingId(), "Сервисный сбор: продление аренды");
        }
        return ok;
    }

    private void markPeriodPaid(Deal d, Duration period, boolean first) {
        Instant now = Instant.now();
        if (first) {
            d.setFirstPeriodPaidToLandlord(true);
            d.setRentalNextChargeAt(now.plus(period));
        } else if (d.getRentalNextChargeAt() != null) {
            Instant next = d.getRentalNextChargeAt().plus(period);
            if (next.isBefore(now)) {
                next = now.plus(period);
            }
            d.setRentalNextChargeAt(next);
        } else {
            d.setRentalNextChargeAt(now.plus(period));
        }
        dealRepository.save(d);
    }

    static boolean bothHandoverActsSigned(Deal d) {
        return d != null
                && d.getLandlordHandoverConfirmedAt() != null
                && d.getTenantReceiptConfirmedAt() != null;
    }

    static boolean dealClosed(Deal d) {
        return d != null && ("completed".equals(d.getStatus())
                || d.getCompletedAt() != null
                || "cancelled".equals(d.getStatus()));
    }

    static BigDecimal reservedInPiggy(Deal d) {
        BigDecimal deposit = nz(d.getEscrowDepositRub());
        String method = d.getDepositMethod() != null ? d.getDepositMethod().trim().toLowerCase() : "platform";
        String depStatus = d.getDepositHoldStatus() != null ? d.getDepositHoldStatus().trim().toLowerCase() : "";
        // Залог резервируем в копилке только после фактического списания на акте.
        boolean depositInPiggy = "platform".equals(method)
                && ("held".equals(depStatus) || "captured".equals(depStatus));
        // После закрытия/отмены залог уже ушёл из копилки (возврат/удержание) — не резервируем снова,
        // иначе догон аренды/комиссии видит «недостаточно средств».
        boolean depositStillReserved = depositInPiggy
                && !"completed".equals(d.getStatus())
                && d.getCompletedAt() == null
                && !"cancelled".equals(d.getStatus());
        if (!depositStillReserved) {
            deposit = BigDecimal.ZERO;
        }
        BigDecimal delivery = d.isDeliveryFeePaidToLandlord() ? BigDecimal.ZERO : nz(d.getDeliveryFeeRub());
        return deposit.add(delivery).setScale(2, RoundingMode.HALF_UP);
    }

    static int nextPeriodIndex(Deal d, Duration period) {
        if (d.getStartedAt() == null || period == null || period.isZero()) {
            return 1;
        }
        Instant end = d.getRentalNextChargeAt() != null ? d.getRentalNextChargeAt() : Instant.now();
        long units = Duration.between(d.getStartedAt(), end).dividedBy(period);
        return (int) Math.max(1, units);
    }

    static int prepaidUnits(Deal d) {
        Integer n = d != null ? d.getRentalDurationDays() : null;
        return n != null && n > 1 ? n : 1;
    }

    static BigDecimal firstPayoutAmount(Deal d, PeriodSpec spec) {
        BigDecimal stored = nz(d.getEscrowFirstPeriodRub());
        if (stored.compareTo(BigDecimal.ZERO) > 0) {
            return stored.setScale(2, RoundingMode.HALF_UP);
        }
        int n = prepaidUnits(d);
        return spec.amount().multiply(BigDecimal.valueOf(n)).setScale(2, RoundingMode.HALF_UP);
    }

    static String prepaidLabel(PeriodSpec spec, int units) {
        if (units <= 1) {
            return spec.label();
        }
        if (spec.period().equals(Duration.ofHours(1))) {
            return units + " ч.";
        }
        return units + " сут.";
    }

    static PeriodSpec periodSpec(Deal d, RentalListing listing) {
        String desc = listing.getDescription() != null ? listing.getDescription() : "";
        String mode = d.getRentalPeriodMode() != null ? d.getRentalPeriodMode() : "daily";
        if ("hourly".equals(mode)) {
            BigDecimal hourly = RentalDescriptionMeta.hourlyRateRub(desc).setScale(2, RoundingMode.HALF_UP);
            if (hourly.compareTo(BigDecimal.ZERO) <= 0 && nz(d.getEscrowFirstPeriodRub()).compareTo(BigDecimal.ZERO) > 0) {
                int n = prepaidUnits(d);
                hourly = nz(d.getEscrowFirstPeriodRub())
                        .divide(BigDecimal.valueOf(n), 2, RoundingMode.HALF_UP);
            }
            return new PeriodSpec(hourly, Duration.ofHours(1), "1 час");
        }
        return new PeriodSpec(
                nz(listing.getPricePerPeriod()).setScale(2, RoundingMode.HALF_UP),
                Duration.ofHours(24),
                "1 сутки");
    }

    record PeriodSpec(BigDecimal amount, Duration period, String label) {}
}
