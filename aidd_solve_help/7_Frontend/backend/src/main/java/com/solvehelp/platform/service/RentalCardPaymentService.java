package com.solvehelp.platform.service;

import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.payment.PaymentProvider;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Короткие аренды (≤7 дней): ЮKassa — списание аренды/доставки + guest fee + hold fee
 * одним capture, затем отдельный холд залога (capture=false).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RentalCardPaymentService {

    public static final String RAIL_CARD_HOLD = "card_hold";
    public static final String RAIL_SBER_SAFE = "sber_safe";
    public static final String RAIL_PAYGINE = "paygine";
    public static final String RAIL_PAYGINE_SBP = "paygine_sbp";
    public static final int SHORT_MAX_DAYS = 7;

    public static boolean isPaygineRail(String rail) {
        if (rail == null || rail.isBlank()) {
            return false;
        }
        String r = rail.trim().toLowerCase();
        return RAIL_PAYGINE.equals(r) || RAIL_PAYGINE_SBP.equals(r);
    }

    public static boolean isPaygineSbp(String rail) {
        return rail != null && RAIL_PAYGINE_SBP.equals(rail.trim().toLowerCase());
    }

    public static final String FLOW_RENT_CAPTURE = "rental_rent_capture";
    public static final String FLOW_DEPOSIT_HOLD = "rental_deposit_hold";
    public static final String FLOW_DEPOSIT_HOLD_FEE = "rental_deposit_hold_fee";
    public static final String FLOW_RENTAL_RENEWAL = "rental_renewal_capture";

    private final DealRepository dealRepository;
    private final UserRepository userRepository;
    private final PaymentProvider paymentProvider;
    private final WalletService walletService;
    private final CardPaymentsService cardPaymentsService;
    private final NotificationService notificationService;
    private final PlatformFinanceProperties financeProperties;
    private final EscrowPaymentService escrowPaymentService;
    private final RentalListingAvailabilityService rentalListingAvailabilityService;

    @Value("${app.frontend-url:http://localhost:3000}")
    private String frontendUrl;

    /** Сколько ждать оплату первого шага, пока объявление занято pending_payment. */
    @Value("${app.rental.pending-payment-timeout-seconds:600}")
    private int pendingPaymentTimeoutSeconds;

    public static boolean isShortDuration(Integer durationDays) {
        int days = durationDays != null ? durationDays : 1;
        return days <= SHORT_MAX_DAYS;
    }

    /** Для почасовой брони durationCount — часы; рельс выбираем по целым суткам. */
    public static boolean isShortDuration(String periodMode, int durationCount) {
        int n = durationCount > 0 ? durationCount : 1;
        int days = "hourly".equals(periodMode) ? Math.max(1, (n + 23) / 24) : n;
        return days <= SHORT_MAX_DAYS;
    }

    /** Сутки × дни или час × часы — списываем сразу, дальше автопродление по периоду. */
    public static BigDecimal rentForDuration(BigDecimal periodPrice, String periodMode, int durationDays) {
        BigDecimal p = periodPrice != null ? periodPrice : BigDecimal.ZERO;
        int n = durationDays > 0 ? durationDays : 1;
        if (n > 1 && ("daily".equals(periodMode) || "hourly".equals(periodMode))) {
            return p.multiply(BigDecimal.valueOf(n)).setScale(2, RoundingMode.HALF_UP);
        }
        return p.setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Создаёт платёж: serviceBase + guestFee + holdFee (если platform deposit) одним capture.
     * Затем после успеха — отдельный холд залога. Возвращает URL первого шага.
     */
    @Transactional
    public Optional<Map<String, Object>> startCardHoldBooking(Deal deal, User tenant, String listingTitle) {
        if (deal == null || tenant == null) {
            return Optional.empty();
        }
        BigDecimal rent = nz(deal.getEscrowFirstPeriodRub()).add(nz(deal.getDeliveryFeeRub()))
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal deposit = nz(deal.getEscrowDepositRub()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal serviceBase = rent;
        BigDecimal guestFee = financeProperties.guestFeeOf(serviceBase);
        BigDecimal hostFee = financeProperties.hostFeeOf(serviceBase);

        deal.setPaymentRail(RAIL_CARD_HOLD);
        deal.setStatus("pending_payment");
        deal.setGuestFeeRub(guestFee);
        deal.setHostFeeRub(hostFee);

        String depositMethod = normalizeDepositMethod(deal.getDepositMethod(), deposit);
        deal.setDepositMethod(depositMethod);

        BigDecimal holdFee = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        boolean holdFeeInCapture = false;
        if (isCashOrNoneDeposit(depositMethod, deposit)) {
            deal.setHoldFeeRub(holdFee);
            deal.setDepositHoldFeeStatus("skipped");
            deal.setDepositHoldStatus("held");
        } else {
            holdFee = financeProperties.holdFeeOf(deposit);
            deal.setHoldFeeRub(holdFee);
            holdFeeInCapture = holdFee.compareTo(BigDecimal.ZERO) > 0;
            deal.setDepositHoldFeeStatus(holdFeeInCapture ? "pending" : "skipped");
            deal.setDepositHoldStatus("pending");
        }

        BigDecimal captureAmount = serviceBase.add(guestFee).add(holdFeeInCapture ? holdFee : BigDecimal.ZERO)
                .setScale(2, RoundingMode.HALF_UP);
        deal.setRentPaymentStatus(captureAmount.compareTo(BigDecimal.ZERO) > 0 ? "pending" : "succeeded");

        String returnUrl = frontendUrl.replaceAll("/$", "")
                + "/app/rentals?tab=active&deal=" + deal.getId() + "&pay=rent";

        Map<String, Object> result = new HashMap<>();
        result.put("payment_rail", RAIL_CARD_HOLD);
        result.put("deal_id", deal.getId().toString());
        result.put("rent_amount_rub", captureAmount.toPlainString());
        result.put("hold_fee_included", holdFeeInCapture);
        if (holdFeeInCapture) {
            result.put("hold_fee_amount_rub", holdFee.toPlainString());
        }

        if (captureAmount.compareTo(BigDecimal.ZERO) > 0) {
            Map<String, String> meta = baseMeta(deal, tenant);
            meta.put("flow", FLOW_RENT_CAPTURE);
            meta.put("save_payment_method", "true");
            meta.put("capture", "true");
            meta.put("receipt_description", "Аренда и сборы Nadoo");
            if (holdFeeInCapture) {
                meta.put("hold_fee_included", "true");
                meta.put("hold_fee_rub", holdFee.toPlainString());
            }
            // Ниже порога карты — только СБП; сохранённую карту не подставляем.
            if (!financeProperties.cardPaymentAllowed(captureAmount)) {
                meta.put("sbp_only", "true");
                result.put("sbp_only", true);
                result.put("card_payment_min_rub", financeProperties.cardPaymentMinRub().toPlainString());
            } else {
                putPrimaryCardMethod(meta, tenant);
            }
            Optional<PaymentProvider.CreatedPayment> pay = paymentProvider.createPayment(
                    captureAmount, returnUrl, "Аренда: " + shortTitle(listingTitle), meta);
            if (pay.isEmpty()) {
                return Optional.empty();
            }
            deal.setRentPaymentId(pay.get().paymentId());
            deal.setYookassaPaymentId(pay.get().paymentId());
            if (holdFeeInCapture) {
                // Тот же платёж покрывает hold fee — отдельный invoice не создаём.
                deal.setDepositHoldFeePaymentId(pay.get().paymentId());
            }
            result.put("rent_confirmation_url", pay.get().confirmationUrl());
        }

        dealRepository.save(deal);

        if (captureAmount.compareTo(BigDecimal.ZERO) <= 0) {
            if (isPlatformDeposit(deal) && needsHoldFee(deal)) {
                return startDepositHoldFee(deal, tenant, listingTitle).map(fee -> {
                    result.putAll(fee);
                    return result;
                });
            }
            if (isPlatformDeposit(deal)) {
                return startDepositHold(deal, tenant, listingTitle).map(dep -> {
                    result.putAll(dep);
                    return result;
                });
            }
            activateIfReady(deal, listingTitle);
            result.put("activated", true);
        }
        return Optional.of(result);
    }

    @Transactional
    public Optional<Map<String, Object>> startDepositHoldFee(Deal deal, User tenant, String listingTitle) {
        if (deal == null || tenant == null) {
            return Optional.empty();
        }
        if ("succeeded".equals(deal.getDepositHoldFeeStatus())
                || "skipped".equals(deal.getDepositHoldFeeStatus())) {
            return startDepositHold(deal, tenant, listingTitle);
        }
        BigDecimal holdFee = nz(deal.getHoldFeeRub()).setScale(2, RoundingMode.HALF_UP);
        if (holdFee.compareTo(BigDecimal.ZERO) <= 0) {
            deal.setDepositHoldFeeStatus("skipped");
            dealRepository.save(deal);
            return startDepositHold(deal, tenant, listingTitle);
        }
        String returnUrl = frontendUrl.replaceAll("/$", "")
                + "/app/rentals?tab=active&deal=" + deal.getId() + "&pay=hold_fee";
        Map<String, String> meta = baseMeta(deal, tenant);
        meta.put("flow", FLOW_DEPOSIT_HOLD_FEE);
        meta.put("capture", "true");
        meta.put("save_payment_method", "true");
        meta.put("receipt_description", "Сбор за резервирование залога Nadoo");
        putPrimaryCardMethod(meta, tenant);
        Optional<PaymentProvider.CreatedPayment> pay = paymentProvider.createPayment(
                holdFee, returnUrl, "Сбор за залог: " + shortTitle(listingTitle), meta);
        if (pay.isEmpty()) {
            return Optional.empty();
        }
        deal.setDepositHoldFeePaymentId(pay.get().paymentId());
        deal.setDepositHoldFeeStatus("pending");
        dealRepository.save(deal);
        Map<String, Object> m = new HashMap<>();
        m.put("hold_fee_confirmation_url", pay.get().confirmationUrl());
        m.put("hold_fee_amount_rub", holdFee.toPlainString());
        m.put("payment_rail", RAIL_CARD_HOLD);
        return Optional.of(m);
    }

    @Transactional
    public boolean onDepositHoldFeeSucceeded(UUID dealId, String paymentId) {
        Deal deal = dealRepository.findById(dealId).orElse(null);
        if (deal == null || !RAIL_CARD_HOLD.equals(deal.getPaymentRail())) {
            return false;
        }
        if ("succeeded".equals(deal.getDepositHoldFeeStatus())) {
            User tenant = userRepository.findById(deal.getTenantId()).orElse(null);
            if (tenant != null) {
                startDepositHold(deal, tenant, "Аренда");
            }
            return true;
        }
        deal.setDepositHoldFeePaymentId(paymentId);
        deal.setDepositHoldFeeStatus("succeeded");
        paymentProvider.extractSavedPaymentMethod(paymentId).ifPresent(pm ->
                cardPaymentsService.upsertCard(deal.getTenantId(), pm, true));
        BigDecimal holdFee = nz(deal.getHoldFeeRub());
        if (holdFee.compareTo(BigDecimal.ZERO) > 0) {
            walletService.creditPlatformServiceFee(holdFee, deal.getId(), deal.getRentalListingId(),
                    "Сбор за резервирование залога");
        }
        dealRepository.save(deal);
        User tenant = userRepository.findById(deal.getTenantId()).orElse(null);
        if (tenant != null) {
            startDepositHold(deal, tenant, "Аренда");
        }
        return true;
    }

    @Transactional
    public Optional<Map<String, Object>> startDepositHold(Deal deal, User tenant, String listingTitle) {
        if (!isPlatformDeposit(deal)) {
            deal.setDepositHoldStatus("held");
            dealRepository.save(deal);
            activateIfReady(deal, listingTitle);
            return Optional.of(Map.of("deposit_hold_status", "held", "activated", true));
        }
        BigDecimal deposit = nz(deal.getEscrowDepositRub()).setScale(2, RoundingMode.HALF_UP);
        if (deposit.compareTo(BigDecimal.ZERO) <= 0) {
            deal.setDepositHoldStatus("held");
            dealRepository.save(deal);
            activateIfReady(deal, listingTitle);
            return Optional.of(Map.of("deposit_hold_status", "held", "activated", true));
        }
        String returnUrl = frontendUrl.replaceAll("/$", "")
                + "/app/rentals?tab=active&deal=" + deal.getId() + "&pay=deposit";
        Map<String, String> meta = baseMeta(deal, tenant);
        meta.put("flow", FLOW_DEPOSIT_HOLD);
        meta.put("capture", "false");
        meta.put("save_payment_method", "true");
        meta.put("receipt_description", "Залог аренды Nadoo (блокировка)");
        putPrimaryCardMethod(meta, tenant);
        Optional<PaymentProvider.CreatedPayment> hold = paymentProvider.createPayment(
                deposit, returnUrl, "Залог: " + shortTitle(listingTitle), meta);
        if (hold.isEmpty()) {
            return Optional.empty();
        }
        deal.setDepositHoldPaymentId(hold.get().paymentId());
        deal.setDepositHoldStatus("pending");
        dealRepository.save(deal);
        Map<String, Object> m = new HashMap<>();
        m.put("deposit_confirmation_url", hold.get().confirmationUrl());
        m.put("deposit_amount_rub", deposit.toPlainString());
        m.put("payment_rail", RAIL_CARD_HOLD);
        return Optional.of(m);
    }

    /** Аренда оплачена (capture succeeded). */
    @Transactional
    public boolean onRentCaptureSucceeded(UUID dealId, String paymentId) {
        Deal deal = dealRepository.findById(dealId).orElse(null);
        if (deal == null || !RAIL_CARD_HOLD.equals(deal.getPaymentRail())) {
            return false;
        }
        if ("succeeded".equals(deal.getRentPaymentStatus())) {
            activateIfReady(deal, null);
            return true;
        }
        deal.setRentPaymentId(paymentId);
        deal.setRentPaymentStatus("succeeded");
        deal.setYookassaPaymentId(paymentId);

        paymentProvider.extractSavedPaymentMethod(paymentId).ifPresent(pm ->
                cardPaymentsService.upsertCard(deal.getTenantId(), pm, true));

        BigDecimal rent = nz(deal.getEscrowFirstPeriodRub()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal delivery = nz(deal.getDeliveryFeeRub()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal guestFee = nz(deal.getGuestFeeRub());
        if (guestFee.compareTo(BigDecimal.ZERO) <= 0) {
            guestFee = financeProperties.guestFeeOf(rent.add(delivery));
            deal.setGuestFeeRub(guestFee);
        }
        creditAndFreezeRentOnly(deal, rent, delivery, guestFee);

        // Hold fee включён в тот же capture — зачисляем и помечаем succeeded.
        markHoldFeeIncludedIfPending(deal, paymentId);

        dealRepository.save(deal);
        // Платформенный залог — клиент продолжает через continueCardPayment (холд).
        if (!isPlatformDeposit(deal)) {
            deal.setDepositHoldStatus("held");
            if (!"succeeded".equals(deal.getDepositHoldFeeStatus())) {
                deal.setDepositHoldFeeStatus("skipped");
            }
            dealRepository.save(deal);
        }
        activateIfReady(deal, null);
        return true;
    }

    private void markHoldFeeIncludedIfPending(Deal deal, String paymentId) {
        if (!isPlatformDeposit(deal)) {
            return;
        }
        if ("succeeded".equals(deal.getDepositHoldFeeStatus())
                || "skipped".equals(deal.getDepositHoldFeeStatus())) {
            return;
        }
        BigDecimal holdFee = nz(deal.getHoldFeeRub());
        if (holdFee.compareTo(BigDecimal.ZERO) <= 0) {
            deal.setDepositHoldFeeStatus("skipped");
            return;
        }
        // Включён в rent capture, если paymentId совпадает или отдельного платежа нет.
        String feePid = deal.getDepositHoldFeePaymentId();
        boolean included = feePid == null || feePid.isBlank() || feePid.equals(paymentId);
        if (!included) {
            return;
        }
        deal.setDepositHoldFeePaymentId(paymentId);
        deal.setDepositHoldFeeStatus("succeeded");
        walletService.creditPlatformServiceFee(holdFee, deal.getId(), deal.getRentalListingId(),
                "Сбор за резервирование залога");
    }

    /** Синхронизация статусов платежей ЮKassa (после возврата с оплаты / stub). */
    @Transactional
    public Optional<Map<String, Object>> syncCardPayments(UUID dealId, UUID userId) {
        Deal deal = dealRepository.findById(dealId).orElse(null);
        if (deal == null || !userId.equals(deal.getTenantId())
                || !RAIL_CARD_HOLD.equals(deal.getPaymentRail())) {
            return Optional.empty();
        }
        if (deal.getRentPaymentId() != null && !"succeeded".equals(deal.getRentPaymentStatus())) {
            String st = paymentProvider.checkPaymentStatus(deal.getRentPaymentId()).orElse("");
            if ("succeeded".equals(st)) {
                onRentCaptureSucceeded(dealId, deal.getRentPaymentId());
                deal = dealRepository.findById(dealId).orElse(deal);
            }
        }
        if (deal.getDepositHoldFeePaymentId() != null
                && !"succeeded".equals(deal.getDepositHoldFeeStatus())
                && !"skipped".equals(deal.getDepositHoldFeeStatus())) {
            String st = paymentProvider.checkPaymentStatus(deal.getDepositHoldFeePaymentId()).orElse("");
            if ("succeeded".equals(st)) {
                onDepositHoldFeeSucceeded(dealId, deal.getDepositHoldFeePaymentId());
                deal = dealRepository.findById(dealId).orElse(deal);
            }
        }
        if (deal.getDepositHoldPaymentId() != null && !"held".equals(deal.getDepositHoldStatus())
                && !"canceled".equals(deal.getDepositHoldStatus())
                && !"captured".equals(deal.getDepositHoldStatus())) {
            String st = paymentProvider.checkPaymentStatus(deal.getDepositHoldPaymentId()).orElse("");
            if ("waiting_for_capture".equals(st) || "succeeded".equals(st)) {
                onDepositHoldAuthorized(dealId, deal.getDepositHoldPaymentId());
                deal = dealRepository.findById(dealId).orElse(deal);
            }
        }
        Map<String, Object> m = new HashMap<>();
        m.put("status", deal.getStatus());
        m.put("rent_payment_status", deal.getRentPaymentStatus());
        m.put("deposit_hold_status", deal.getDepositHoldStatus());
        m.put("deposit_hold_fee_status", deal.getDepositHoldFeeStatus());
        m.put("payment_rail", deal.getPaymentRail());
        return Optional.of(m);
    }

    /** Продолжение: hold fee / холд залога после оплаты аренды. */
    @Transactional
    public Optional<Map<String, Object>> continueCardPayment(UUID dealId, UUID userId) {
        Deal deal = dealRepository.findById(dealId).orElse(null);
        if (deal == null || !userId.equals(deal.getTenantId())
                || !RAIL_CARD_HOLD.equals(deal.getPaymentRail())) {
            return Optional.empty();
        }
        syncCardPayments(dealId, userId);
        deal = dealRepository.findById(dealId).orElse(deal);

        BigDecimal serviceBase = nz(deal.getEscrowFirstPeriodRub()).add(nz(deal.getDeliveryFeeRub()));
        if (!"succeeded".equals(deal.getRentPaymentStatus())
                && serviceBase.compareTo(BigDecimal.ZERO) > 0) {
            return Optional.empty();
        }

        if ("held".equals(deal.getDepositHoldStatus())
                || "skipped".equals(deal.getDepositHoldStatus())
                || "active".equals(deal.getStatus())) {
            if (!isPlatformDeposit(deal)) {
                activateIfReady(deal, null);
            }
            Map<String, Object> m = new HashMap<>();
            m.put("activated", "active".equals(deal.getStatus()));
            m.put("deposit_hold_status", deal.getDepositHoldStatus());
            return Optional.of(m);
        }

        // Cash/none: активируем без холда.
        if (!isPlatformDeposit(deal)) {
            deal.setDepositHoldStatus("held");
            deal.setDepositHoldFeeStatus("skipped");
            dealRepository.save(deal);
            activateIfReady(deal, null);
            Map<String, Object> m = new HashMap<>();
            m.put("activated", "active".equals(deal.getStatus()));
            m.put("deposit_hold_status", deal.getDepositHoldStatus());
            return Optional.of(m);
        }

        User tenant = userRepository.findById(userId).orElse(null);
        if (tenant == null) {
            return Optional.empty();
        }

        if (needsHoldFee(deal)) {
            Optional<Map<String, Object>> feePay = startDepositHoldFee(deal, tenant, "Аренда");
            deal = dealRepository.findById(dealId).orElse(deal);
            if (deal.getDepositHoldFeePaymentId() != null
                    && deal.getDepositHoldFeePaymentId().startsWith("stub-")) {
                onDepositHoldFeeSucceeded(dealId, deal.getDepositHoldFeePaymentId());
                Map<String, Object> m = new HashMap<>();
                m.put("activated", "active".equals(
                        dealRepository.findById(dealId).map(Deal::getStatus).orElse("")));
                m.put("deposit_hold_fee_status", "succeeded");
                return Optional.of(m);
            }
            return feePay;
        }

        Optional<Map<String, Object>> started = startDepositHold(deal, tenant, "Аренда");
        deal = dealRepository.findById(dealId).orElse(deal);
        // stub: холд сразу в waiting_for_capture
        if (deal.getDepositHoldPaymentId() != null && deal.getDepositHoldPaymentId().startsWith("stub-hold-")) {
            onDepositHoldAuthorized(dealId, deal.getDepositHoldPaymentId());
            Map<String, Object> m = new HashMap<>();
            m.put("activated", true);
            m.put("deposit_hold_status", "held");
            return Optional.of(m);
        }
        return started;
    }

    /** Залог захолдирован (waiting_for_capture). */
    @Transactional
    public boolean onDepositHoldAuthorized(UUID dealId, String paymentId) {
        Deal deal = dealRepository.findById(dealId).orElse(null);
        if (deal == null || !RAIL_CARD_HOLD.equals(deal.getPaymentRail())) {
            return false;
        }
        deal.setDepositHoldPaymentId(paymentId);
        deal.setDepositHoldStatus("held");
        paymentProvider.extractSavedPaymentMethod(paymentId).ifPresent(pm ->
                cardPaymentsService.upsertCard(deal.getTenantId(), pm, true));
        dealRepository.save(deal);
        activateIfReady(deal, null);
        return true;
    }

    @Transactional
    public boolean releaseDepositHold(Deal deal) {
        if (deal == null || !RAIL_CARD_HOLD.equals(deal.getPaymentRail())) {
            return false;
        }
        if (!isPlatformDeposit(deal)) {
            deal.setDepositHoldStatus("canceled");
            dealRepository.save(deal);
            return true;
        }
        String pid = deal.getDepositHoldPaymentId();
        if (pid == null || pid.isBlank()) {
            deal.setDepositHoldStatus("canceled");
            dealRepository.save(deal);
            return true;
        }
        if ("canceled".equals(deal.getDepositHoldStatus()) || "captured".equals(deal.getDepositHoldStatus())) {
            return true;
        }
        boolean ok = paymentProvider.cancelPayment(pid);
        if (ok) {
            deal.setDepositHoldStatus("canceled");
            dealRepository.save(deal);
        }
        return ok;
    }

    /** Частичное/полное списание залога при порче. */
    @Transactional
    public boolean captureDepositHold(Deal deal, BigDecimal amount) {
        if (deal == null || !RAIL_CARD_HOLD.equals(deal.getPaymentRail())) {
            return false;
        }
        if (!isPlatformDeposit(deal)) {
            return false;
        }
        String pid = deal.getDepositHoldPaymentId();
        if (pid == null || pid.isBlank()) {
            return false;
        }
        BigDecimal cap = amount != null ? amount.setScale(2, RoundingMode.HALF_UP) : nz(deal.getEscrowDepositRub());
        boolean ok = paymentProvider.capturePayment(pid, cap);
        if (ok) {
            deal.setDepositHoldStatus("captured");
            dealRepository.save(deal);
            if (cap.compareTo(BigDecimal.ZERO) > 0 && deal.getLandlordId() != null) {
                walletService.payoutEarning(deal.getLandlordId(), cap, "RENTAL_DEPOSIT_CLAIM",
                        "Удержание залога при порче", deal.getId(), deal.getRentalListingId());
            }
        }
        return ok;
    }

    private void creditAndFreezeRentOnly(Deal deal, BigDecimal rent, BigDecimal delivery, BigDecimal guestFee) {
        BigDecimal serviceBase = rent.add(delivery);
        BigDecimal fee = nz(guestFee).setScale(2, RoundingMode.HALF_UP);
        BigDecimal captureAmount = serviceBase.add(fee).setScale(2, RoundingMode.HALF_UP);
        if (captureAmount.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        UUID tenantId = deal.getTenantId();
        walletService.creditUserBalance(tenantId, captureAmount, "RENTAL_CARD_RENT_IN",
                "Оплата аренды картой", deal.getId(), deal.getRentalListingId());
        if (serviceBase.compareTo(BigDecimal.ZERO) > 0) {
            walletService.freezeRentalBookingSplit(tenantId, BigDecimal.ZERO, rent, delivery,
                    deal.getId(), deal.getRentalListingId(), "Аренда");
        }
        if (fee.compareTo(BigDecimal.ZERO) > 0) {
            walletService.creditPlatformServiceFee(tenantId, fee, deal.getId(), deal.getRentalListingId(),
                    "Сервисный сбор арендатора");
        }
    }

    private void activateIfReady(Deal deal, String listingTitle) {
        if (!"succeeded".equals(deal.getRentPaymentStatus())) {
            return;
        }
        if (isPlatformDeposit(deal)) {
            if (needsHoldFee(deal)) {
                return;
            }
            if (!"held".equals(deal.getDepositHoldStatus())
                    && !"canceled".equals(deal.getDepositHoldStatus())
                    && !"skipped".equals(deal.getDepositHoldStatus())) {
                return;
            }
        } else {
            // cash / none: held или skipped — ок; hold fee skipped
            String dhs = deal.getDepositHoldStatus();
            if (dhs != null && !"held".equals(dhs) && !"skipped".equals(dhs)
                    && !"canceled".equals(dhs)) {
                return;
            }
        }
        String st = deal.getStatus() != null ? deal.getStatus() : "";
        if ("active".equals(st)) {
            return;
        }
        // Не откатывать return_requested / completed обратно в active (гонка с завершением аренды).
        if (!"pending_payment".equals(st) && !"pending_escrow".equals(st)
                && !"draft".equals(st) && !"pending_confirmation".equals(st)) {
            return;
        }
        deal.setStatus("active");
        Instant now = Instant.now();
        deal.setStartedAt(now);
        deal.setBookingFreeUntilAt(now.plus(60, ChronoUnit.MINUTES));
        deal.setRentalNextChargeAt(null);
        dealRepository.save(deal);
        rentalListingAvailabilityService.markBooked(deal.getRentalListingId());
        if (deal.getTenantId() != null && deal.getLandlordId() != null) {
            notificationService.notifyRentalBooked(
                    deal.getTenantId(), deal.getLandlordId(), deal.getId(),
                    deal.getRentalListingId(), listingTitle != null ? listingTitle : "Аренда");
        }
        log.info("Card-hold rental deal {} activated (booking 60 min, period timer after handover)", deal.getId());
    }

    /**
     * Автопродление с привязанной карты: gross + guest 5% + lossCover (без минуса на мелких суммах).
     * @return true если списание прошло (или уже учтено), false если карта/платёж недоступны
     */
    @Transactional
    public boolean chargeRenewalFromCard(Deal deal, BigDecimal amount, String periodLabel, String listingTitle) {
        if (deal == null || !RAIL_CARD_HOLD.equals(deal.getPaymentRail())) {
            return false;
        }
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        BigDecimal base = amount.setScale(2, RoundingMode.HALF_UP);
        var covered = financeProperties.rentalOrTaskCover(base, true);
        BigDecimal charge = covered.chargeRub();
        BigDecimal guestWithCover = covered.guestOrFamilyFeeRub();
        // Дождаться / допровести уже созданный платёж.
        if (deal.getRentalPendingRenewalPaymentId() != null && !deal.getRentalPendingRenewalPaymentId().isBlank()) {
            String pending = deal.getRentalPendingRenewalPaymentId();
            String st = paymentProvider.checkPaymentStatus(pending).orElse("");
            if ("succeeded".equals(st) || pending.startsWith("stub-")) {
                return onRenewalCaptureSucceeded(deal.getId(), pending, base, periodLabel, listingTitle);
            }
            if ("canceled".equals(st) || "cancelled".equals(st)) {
                deal.setRentalPendingRenewalPaymentId(null);
                dealRepository.save(deal);
                return false;
            }
            return true;
        }
        User tenant = userRepository.findById(deal.getTenantId()).orElse(null);
        if (tenant == null) {
            return false;
        }
        String pmId = tenant.getWalletPaymentMethodId();
        if (pmId == null || pmId.isBlank()) {
            Map<String, Object> primary = cardPaymentsService.primaryCard(deal.getTenantId());
            Object id = primary.get("payment_method_id");
            pmId = id != null ? id.toString() : null;
        }
        if (pmId == null || pmId.isBlank()) {
            log.warn("No saved card for renewal deal {}", deal.getId());
            return false;
        }
        Map<String, String> meta = baseMeta(deal, tenant);
        meta.put("flow", FLOW_RENTAL_RENEWAL);
        meta.put("capture", "true");
        meta.put("payment_method_id", pmId);
        meta.put("amount_rub", base.toPlainString());
        meta.put("guest_fee_rub", guestWithCover.toPlainString());
        meta.put("period_label", periodLabel != null ? periodLabel : "период");
        meta.put("receipt_description", "Продление аренды Nadoo");
        String returnUrl = frontendUrl.replaceAll("/$", "")
                + "/app/rentals?tab=active&deal=" + deal.getId();
        Optional<PaymentProvider.CreatedPayment> pay = paymentProvider.createPayment(
                charge,
                returnUrl,
                "Продление: " + shortTitle(listingTitle),
                meta);
        if (pay.isEmpty()) {
            return false;
        }
        String paymentId = pay.get().paymentId();
        deal.setRentalPendingRenewalPaymentId(paymentId);
        dealRepository.save(deal);
        String st = paymentProvider.checkPaymentStatus(paymentId).orElse("");
        if ("succeeded".equals(st) || paymentId.startsWith("stub-")) {
            return onRenewalCaptureSucceeded(deal.getId(), paymentId, base, periodLabel, listingTitle);
        }
        log.info("Renewal payment {} pending for deal {}", paymentId, deal.getId());
        return true;
    }

    @Transactional
    public boolean onRenewalCaptureSucceeded(UUID dealId, String paymentId,
                                             BigDecimal amountHint, String periodLabel, String listingTitle) {
        Deal deal = dealRepository.findById(dealId).orElse(null);
        if (deal == null || !RAIL_CARD_HOLD.equals(deal.getPaymentRail())) {
            return false;
        }
        if (paymentId != null && paymentId.equals(deal.getRentalLastRenewalPaymentId())) {
            return true;
        }
        String st = paymentProvider.checkPaymentStatus(paymentId).orElse("");
        if (!"succeeded".equals(st) && !paymentId.startsWith("stub-")) {
            log.warn("Renewal payment {} for deal {} status {}", paymentId, dealId, st);
            return false;
        }
        BigDecimal amount = amountHint != null ? amountHint.setScale(2, RoundingMode.HALF_UP) : null;
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        var covered = financeProperties.rentalOrTaskCover(amount, true);
        BigDecimal charge = covered.chargeRub();
        BigDecimal guestFee = covered.guestOrFamilyFeeRub();
        walletService.creditUserBalance(deal.getTenantId(), charge, "RENTAL_CARD_RENEWAL_IN",
                "Автопродление с карты", deal.getId(), deal.getRentalListingId());
        boolean ok = walletService.transferRentRenewalFromBalance(
                deal.getTenantId(), deal.getLandlordId(), amount,
                deal.getId(), deal.getRentalListingId(),
                periodLabel != null ? periodLabel : "период",
                listingTitle != null ? listingTitle : "аренда");
        if (!ok) {
            log.error("Renewal wallet transfer failed after card charge deal {} payment {}", dealId, paymentId);
            return false;
        }
        if (guestFee.compareTo(BigDecimal.ZERO) > 0) {
            walletService.creditPlatformServiceFee(deal.getTenantId(), guestFee, deal.getId(),
                    deal.getRentalListingId(), "Сервисный сбор: продление аренды");
        }
        deal.setRentalLastRenewalPaymentId(paymentId);
        deal.setRentalPendingRenewalPaymentId(null);
        String mode = deal.getRentalPeriodMode() != null ? deal.getRentalPeriodMode() : "daily";
        Duration period = "hourly".equals(mode) ? Duration.ofHours(1) : Duration.ofHours(24);
        Instant base = deal.getRentalNextChargeAt() != null && !deal.getRentalNextChargeAt().isAfter(Instant.now())
                ? deal.getRentalNextChargeAt()
                : Instant.now();
        deal.setRentalNextChargeAt(base.plus(period));
        dealRepository.save(deal);
        return true;
    }

    /**
     * Отмена неоплаченных card_hold броней по таймауту — объявление снова доступно.
     */
    @Transactional
    public int processAbandonedPendingPayments(Instant now) {
        int timeoutSec = Math.max(pendingPaymentTimeoutSeconds, 60);
        Instant cutoff = now.minus(timeoutSec, ChronoUnit.SECONDS);
        List<Deal> abandoned = dealRepository.findAbandonedCardHoldPendingPayments(RAIL_CARD_HOLD, cutoff);
        int n = 0;
        for (Deal d : abandoned) {
            try {
                if (cancelAbandonedPendingBooking(d, "Таймаут оплаты брони")) {
                    n++;
                }
            } catch (Exception e) {
                log.warn("abandon pending payment failed for deal {}: {}", d.getId(), e.getMessage());
            }
        }
        for (Deal d : dealRepository.findAbandonedPendingEscrow(cutoff)) {
            try {
                if (escrowPaymentService.cancelUnpaidPendingEscrow(d, "Таймаут оплаты брони")) {
                    n++;
                }
            } catch (Exception e) {
                log.warn("abandon pending escrow failed for deal {}: {}", d.getId(), e.getMessage());
            }
        }
        return n;
    }

    /**
     * Перед новой бронью: снять свои незавершённые и просроченные чужие pending_payment по объявлению.
     */
    @Transactional
    public void releaseBlockingPendingBookings(UUID listingId, UUID tenantId) {
        if (listingId == null) {
            return;
        }
        Instant now = Instant.now();
        int timeoutSec = Math.max(pendingPaymentTimeoutSeconds, 60);
        Instant cutoff = now.minus(timeoutSec, ChronoUnit.SECONDS);
        List<Deal> blockers = dealRepository.findByRentalListingIdAndStatusIn(
                listingId, List.of("pending_payment", "draft", "pending_escrow"));
        for (Deal d : blockers) {
            boolean own = tenantId != null && tenantId.equals(d.getTenantId());
            boolean timedOut = d.getStartedAt() != null && !d.getStartedAt().isAfter(cutoff);
            if ("pending_escrow".equals(d.getStatus())) {
                if (own || timedOut) {
                    escrowPaymentService.cancelUnpaidPendingEscrow(d, own
                            ? "Повторная попытка бронирования"
                            : "Таймаут оплаты брони");
                }
                continue;
            }
            if ("succeeded".equals(d.getRentPaymentStatus())) {
                // Аренда уже оплачена — нельзя сбрасывать (идёт холд залога).
                continue;
            }
            if (own || timedOut || "draft".equals(d.getStatus())) {
                cancelAbandonedPendingBooking(d, own
                        ? "Повторная попытка бронирования"
                        : "Таймаут оплаты брони");
            }
        }
    }

    @Transactional
    public boolean cancelAbandonedPendingBooking(Deal deal, String reason) {
        if (deal == null) {
            return false;
        }
        if (!List.of("pending_payment", "draft").contains(deal.getStatus())) {
            return false;
        }
        if ("succeeded".equals(deal.getRentPaymentStatus())) {
            return false;
        }
        String rentPid = deal.getRentPaymentId();
        if (rentPid != null && !rentPid.isBlank()) {
            try {
                paymentProvider.cancelPayment(rentPid);
            } catch (Exception e) {
                log.warn("cancel rent payment {} failed: {}", rentPid, e.getMessage());
            }
        }
        String feePid = deal.getDepositHoldFeePaymentId();
        if (feePid != null && !feePid.isBlank() && !feePid.equals(rentPid)) {
            try {
                paymentProvider.cancelPayment(feePid);
            } catch (Exception e) {
                log.warn("cancel hold-fee payment {} failed: {}", feePid, e.getMessage());
            }
        }
        String holdPid = deal.getDepositHoldPaymentId();
        if (holdPid != null && !holdPid.isBlank()) {
            try {
                paymentProvider.cancelPayment(holdPid);
            } catch (Exception e) {
                log.warn("cancel deposit hold {} failed: {}", holdPid, e.getMessage());
            }
            deal.setDepositHoldStatus("canceled");
        }
        deal.setStatus("cancelled");
        deal.setCompletedAt(Instant.now());
        deal.setRentPaymentStatus("canceled");
        if ("pending".equals(deal.getDepositHoldFeeStatus())) {
            deal.setDepositHoldFeeStatus("canceled");
        }
        dealRepository.save(deal);
        rentalListingAvailabilityService.reopenIfIdle(deal.getRentalListingId());
        log.info("Cancelled abandoned pending booking {} ({})", deal.getId(), reason);
        return true;
    }

    private Map<String, String> baseMeta(Deal deal, User tenant) {
        Map<String, String> meta = new HashMap<>();
        meta.put("deal_id", deal.getId().toString());
        meta.put("user_id", tenant.getId().toString());
        if (tenant.getEmail() != null && !tenant.getEmail().isBlank()) {
            meta.put("customer_email", tenant.getEmail().trim());
        }
        if (tenant.getPhone() != null && !tenant.getPhone().isBlank()) {
            meta.put("customer_phone", tenant.getPhone().trim());
        }
        return meta;
    }

    private static boolean isPlatformDeposit(Deal deal) {
        return deal != null
                && "platform".equalsIgnoreCase(nzStr(deal.getDepositMethod()))
                && nz(deal.getEscrowDepositRub()).compareTo(BigDecimal.ZERO) > 0;
    }

    private static boolean isCashOrNoneDeposit(String method, BigDecimal deposit) {
        if (deposit == null || deposit.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        String m = method != null ? method.trim().toLowerCase() : "none";
        return "cash".equals(m) || "none".equals(m);
    }

    private static String normalizeDepositMethod(String method, BigDecimal deposit) {
        if (deposit == null || deposit.compareTo(BigDecimal.ZERO) <= 0) {
            return "none";
        }
        if (method == null || method.isBlank()) {
            return "platform";
        }
        String m = method.trim().toLowerCase();
        if ("cash".equals(m) || "platform".equals(m) || "none".equals(m)) {
            return m;
        }
        return "platform";
    }

    private static boolean needsHoldFee(Deal deal) {
        if (!isPlatformDeposit(deal)) {
            return false;
        }
        if ("succeeded".equals(deal.getDepositHoldFeeStatus())
                || "skipped".equals(deal.getDepositHoldFeeStatus())) {
            return false;
        }
        return nz(deal.getHoldFeeRub()).compareTo(BigDecimal.ZERO) > 0;
    }

    private void putPrimaryCardMethod(Map<String, String> meta, User tenant) {
        if (meta == null) {
            return;
        }
        String pmId = tenant != null ? tenant.getWalletPaymentMethodId() : null;
        if (pmId == null || pmId.isBlank()) {
            UUID userId = tenant != null ? tenant.getId() : null;
            if (userId != null) {
                Object id = cardPaymentsService.primaryCard(userId).get("payment_method_id");
                pmId = id != null ? id.toString() : null;
            }
        }
        if (pmId != null && !pmId.isBlank()) {
            meta.put("payment_method_id", pmId);
        }
    }

    private static BigDecimal nz(BigDecimal b) {
        return b != null ? b : BigDecimal.ZERO;
    }

    private static String nzStr(String s) {
        return s != null ? s : "";
    }

    private static String shortTitle(String t) {
        if (t == null || t.isBlank()) return "Nadoo";
        return t.length() > 80 ? t.substring(0, 77) + "..." : t;
    }
}
