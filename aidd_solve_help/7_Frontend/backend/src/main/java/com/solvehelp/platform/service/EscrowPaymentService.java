package com.solvehelp.platform.service;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.DealEscrow;
import com.solvehelp.platform.payment.PaygineFeeMath;
import com.solvehelp.platform.payment.EscrowPaymentProvider;
import com.solvehelp.platform.payment.EscrowProviderSelector;
import com.solvehelp.platform.payment.PaygineKubyshkaEscrowProvider;
import com.solvehelp.platform.payment.SberNominalAccountClient;
import com.solvehelp.platform.payment.SberNominalEscrowProvider;
import com.solvehelp.platform.payment.YooKassaClient;
import com.solvehelp.platform.payment.paygine.PaygineKubyshkaClient;
import com.solvehelp.platform.repository.ChildTaskRepository;
import com.solvehelp.platform.repository.DealEscrowRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.RentalListingRepository;
import com.solvehelp.platform.repository.TaskListingRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Оркестрация эскроу на номинальном счёте Сбера.
 * Приём оплаты — ЮKassa; hold/settle/refund — API Сбера (или stub в dev).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EscrowPaymentService {

    private final EscrowProviderSelector escrowProviderSelector;
    private final EscrowPaymentProperties escrowProperties;
    private final PlatformFinanceProperties financeProperties;
    private final DealEscrowRepository dealEscrowRepository;
    private final DealRepository dealRepository;
    private final TaskListingRepository taskListingRepository;
    private final WalletService walletService;
    private final BeneficiaryService beneficiaryService;
    private final SberNominalAccountClient sberNominalAccountClient;
    private final YooKassaClient yooKassaClient;
    private final PaygineKubyshkaClient paygineKubyshkaClient;
    private final NotificationService notificationService;
    private final RentalListingRepository rentalListingRepository;
    private final CardPaymentsService cardPaymentsService;
    private final ChildTaskRepository childTaskRepository;
    private final RentalListingAvailabilityService rentalListingAvailabilityService;
    private final DepositChargeCommitter depositChargeCommitter;

    @PersistenceContext
    private EntityManager entityManager;

    @Value("${app.frontend-url:http://localhost:3000}")
    private String frontendUrl;

    /** Повторный опрос Кубышки, если баланс неизвестен, не чаще раза в 10 минут на сделку. */
    private final Map<UUID, Instant> piggyUnknownBackoffUntil = new ConcurrentHashMap<>();
    private static final Duration PIGGY_UNKNOWN_BACKOFF = Duration.ofMinutes(10);
    /** Order id, для которого уже отдали CVV/Debit URL — повторно не отдаём (анти-цикл формы). */
    private final ConcurrentHashMap<UUID, String> browserDebitIssuedOrder = new ConcurrentHashMap<>();

    private EscrowPaymentProvider escrowProvider() {
        return escrowProviderSelector.active();
    }

    private static boolean isSimulatedPaygineOrderId(String orderId) {
        return PaygineKubyshkaEscrowProvider.isSimulatedOrderId(orderId);
    }

    private static BigDecimal nz(BigDecimal b) {
        return b != null ? b : BigDecimal.ZERO;
    }

    public boolean escrowAvailable() {
        EscrowPaymentProvider p = escrowProvider();
        return escrowProperties.enabled() && (p.isConfigured() || p.isStubMode());
    }

    public Map<String, Object> escrowStatus() {
        EscrowPaymentProvider p = escrowProvider();
        Map<String, Object> m = new HashMap<>();
        m.put("enabled", escrowProperties.enabled());
        m.put("provider", escrowProperties.provider());
        m.put("scheme", escrowProperties.sberScheme());
        m.put("configured", p.isConfigured());
        m.put("stub_mode", p.isStubMode());
        m.put("sber_api_configured", escrowProperties.sberConfigured());
        m.put("sber_signing_configured", escrowProperties.sberSigningConfigured());
        m.put("sber_nominal_account_configured", escrowProperties.sberNominalAccountConfigured());
        // Client ID не отдаём публично — достаточно флагов configured
        m.put("yookassa_configured", yooKassaClient.isConfigured());
        m.put("paygine_configured", escrowProperties.paygineConfigured());
        m.put("paygine_sbp_available", escrowProperties.paygineConfigured());
        m.put("card_payment_min_rub", financeProperties.cardPaymentMinRub().toPlainString());
        m.put("card_payout_min_rub", financeProperties.cardPayoutMinRub().toPlainString());
        m.put("sbp_pay_in_no_minimum", true);
        m.put("wallet_topup_disabled", true);
        if (escrowProperties.isPaygineProvider()) {
            m.put("message", p.isConfigured()
                    ? "Тестовый Best2Pay: оплата сделок тестовыми картами"
                    : "Paygine выбран, но не настроен — задайте PAYGINE_API_URL, PAYGINE_SECTOR, PAYGINE_PASSWORD");
        } else {
        m.put("message", p.isConfigured()
                ? "Короткие сделки — карта ЮKassa (аренда и резерв залога); длинные — номинальный счёт Сбера"
                : p.isStubMode()
                ? "Dev: карта/эскроу в stub-режиме (подключите SBER_* и YUKASSA_* для prod)"
                : "Подключите API номинального счёта Сбера и ключи ЮKassa");
        }
        if (!escrowProperties.sberSigningConfigured()) {
            m.put("warning", "Нет SBER_SIGN_URL / SBER_SIGN_COMMAND / ГОСТ PKCS12 — POST в Сбер (подпись) недоступны");
        }
        if (!escrowProperties.sberNominalAccountConfigured()) {
            m.put("warning_nominal", "SBER_NOMINAL_ACCOUNT_ID пуст — укажите ID номинального счёта");
        }
        return m;
    }

    public String lastPaygineError() {
        EscrowPaymentProvider p = escrowProvider();
        if (p instanceof PaygineKubyshkaEscrowProvider paygine) {
            String reason = paygine.lastFailReason();
            if (reason != null && !reason.isBlank()) {
                return reason;
            }
        }
        String e = lastPaygineClientError();
        if (e == null || e.isBlank()) {
            return e;
        }
        String t = e.trim().toLowerCase();
        if (t.contains("non-xml") || t.contains("empty http") || t.contains("empty HTTP".toLowerCase())
                || t.contains("страница оплаты")) {
            return "Не удалось тихо списать с привязанной карты. Повторите через минуту; если снова отказ — проблема на стороне тестового Best2Pay (нужен тихий Debit/ACS).";
        }
        return e;
    }

    /** Только ответ последнего вызова Paygine API, без stale lastFailReason с других сделок. */
    public String lastPaygineClientError() {
        return paygineKubyshkaClient.lastError();
    }

    /** Возврат с Best2Pay / опрос статуса заказа, если вебхук ещё не пришёл. */
    @Transactional
    public boolean confirmPaygineOrderIfPaid(UUID dealId) {
        if (!escrowProperties.isPaygineProvider() || !paygineKubyshkaClient.isConfigured()) {
            return false;
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null || escrow.getExternalPaymentId() == null || escrow.getExternalPaymentId().isBlank()) {
            return false;
        }
        Deal deal = dealRepository.findById(dealId).orElse(null);
        if (deal != null && ("cancelled".equals(deal.getStatus()) || "completed".equals(deal.getStatus()))) {
            return false;
        }
        if ("held".equals(escrow.getStatus()) || "settled".equals(escrow.getStatus())
                || "authorized".equalsIgnoreCase(escrow.getStatus())) {
            return onHoldSucceeded(dealId, escrow.getExternalPaymentId(),
                    "authorized".equalsIgnoreCase(escrow.getStatus()) ? "authorized" : null);
        }
        Optional<PaygineKubyshkaClient.OrderInfo> info =
                paygineKubyshkaClient.fetchOrder(escrow.getExternalPaymentId());
        if (info.isEmpty() || !info.get().paid()) {
            return false;
        }
        // Debit → AUTHORIZED (холд); Complete/PayIn → COMPLETED (деньги в Кубышке).
        String st = info.get().state();
        String stUp = st == null ? "" : st.trim().toUpperCase(java.util.Locale.ROOT);
        String holdStatus = stUp.contains("AUTHORIZ") ? "authorized" : "held";
        return onHoldSucceeded(dealId, escrow.getExternalPaymentId(), holdStatus);
    }

    private boolean confirmPaygineOrderIfPaidWithRetry(UUID dealId, int attempts) {
        int n = Math.max(1, attempts);
        for (int i = 0; i < n; i++) {
            if (confirmPaygineOrderIfPaid(dealId)) {
                return true;
            }
            if (i + 1 < n) {
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return false;
    }

    public String unpaidConfirmHint(UUID dealId) {
        Deal deal = dealRepository.findById(dealId).orElse(null);
        if (isPaygineSbpTestDeal(deal)) {
            return "Paygine ещё не видит оплату по заказу. Подождите подтверждения или откройте оплату снова.";
        }
        return "Платёж по сделке ещё не подтверждён";
    }

    @Transactional
    public DealEscrow registerPendingEscrow(UUID dealId, UUID payerId, UUID beneficiaryUserId,
                                            BigDecimal total, BigDecimal deposit, BigDecimal rentOrTask,
                                            BigDecimal delivery) {
        final BigDecimal totalAmount = nz(total).setScale(2, RoundingMode.HALF_UP);
        if (totalAmount.compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }
        final BigDecimal depositAmount = nz(deposit).setScale(2, RoundingMode.HALF_UP);
        final BigDecimal rentOrTaskAmount = nz(rentOrTask).setScale(2, RoundingMode.HALF_UP);
        final BigDecimal deliveryAmount = nz(delivery).setScale(2, RoundingMode.HALF_UP);
        return dealEscrowRepository.findByDealId(dealId).orElseGet(() -> {
            DealEscrow e = DealEscrow.builder()
                    .dealId(dealId)
                    .payerUserId(payerId)
                    .beneficiaryUserId(beneficiaryUserId)
                    .amountRub(totalAmount)
                    .depositRub(depositAmount)
                    .rentOrTaskRub(rentOrTaskAmount)
                    .deliveryRub(deliveryAmount)
                    .status("pending_payment")
                    .providerId(escrowProvider().providerId())
                    .createdAt(Instant.now())
                    .build();
            return dealEscrowRepository.save(e);
        });
    }

    /** Backward-compatible overload without beneficiary. */
    @Transactional
    public DealEscrow registerPendingEscrow(UUID dealId, UUID payerId, BigDecimal total,
                                            BigDecimal deposit, BigDecimal rentOrTask, BigDecimal delivery) {
        return registerPendingEscrow(dealId, payerId, null, total, deposit, rentOrTask, delivery);
    }

    /**
     * Оплата брони (Register/Debit). NOT_SUPPORTED — как у залога: нельзя держать TX на deals/escrow
     * через весь Paygine HTTP. Иначе при prepaid duration&gt;1 (крупнее сумма) туннель/таймаут
     * даёт «Платёжный сервис сейчас недоступен». Короткие записи — repo.save / onHoldSucceeded.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public Optional<Map<String, Object>> initiateDealPayment(UUID dealId, UUID userId) {
        Deal deal = dealRepository.findById(dealId).orElse(null);
        if (deal == null) {
            return Optional.empty();
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null || !escrow.getPayerUserId().equals(userId)) {
            return Optional.empty();
        }
        if ("held".equals(escrow.getStatus()) || "settled".equals(escrow.getStatus())
                || "authorized".equals(escrow.getStatus())) {
            // Дожимаем active + booking_free_until (раньше charged без onHoldSucceeded).
            onHoldSucceeded(dealId, escrow.getExternalPaymentId(),
                    "authorized".equalsIgnoreCase(escrow.getStatus()) ? "authorized" : null);
            escrow = dealEscrowRepository.findByDealId(dealId).orElse(escrow);
            deal = dealRepository.findById(dealId).orElse(deal);
            Map<String, Object> done = paymentResultMap(escrow, deal, null);
            done.put("charged", true);
            done.put("escrow_status", escrow.getStatus());
            return Optional.of(done);
        }
        if (!"pending_payment".equals(escrow.getStatus())) {
            return Optional.empty();
        }
        Optional<Map<String, Object>> existingSbp = existingPaygineSbpForm(deal, escrow);
        if (existingSbp.isPresent()) {
            // На тесте дожимаем SBPTestCase по уже зарегистрированному заказу (без окна банков).
            Optional<Map<String, Object>> auto = tryAutoCompletePaygineSbpTest(dealId, userId, deal, escrow);
            if (auto.isPresent()) {
                return auto;
            }
            return existingSbp;
        }
        // Карта: не плодим второй Register/Debit — тот же order или уже оплаченный.
        Optional<Map<String, Object>> existingCard = existingPaygineCardHold(deal, escrow);
        if (existingCard.isPresent()) {
            return existingCard;
        }
        if (!escrowAvailable()) {
            return Optional.empty();
        }

        // Один поток на сделку: параллельный /escrow/pay + createDeal не делают два Debit.
        if (escrowProvider() instanceof PaygineKubyshkaEscrowProvider paygineLock) {
            synchronized (paygineLock.dealLock(dealId)) {
                escrow = dealEscrowRepository.findByDealId(dealId).orElse(escrow);
                if (escrow != null && ("held".equals(escrow.getStatus())
                        || "settled".equals(escrow.getStatus())
                        || "authorized".equals(escrow.getStatus()))) {
                    onHoldSucceeded(dealId, escrow.getExternalPaymentId(),
                            "authorized".equalsIgnoreCase(escrow.getStatus()) ? "authorized" : null);
                    escrow = dealEscrowRepository.findByDealId(dealId).orElse(escrow);
                    deal = dealRepository.findById(dealId).orElse(deal);
                    Map<String, Object> done = paymentResultMap(escrow, deal, null);
                    done.put("charged", true);
                    done.put("escrow_status", escrow.getStatus());
                    return Optional.of(done);
                }
                Optional<Map<String, Object>> again = existingPaygineCardHold(deal, escrow);
                if (again.isPresent()) {
                    return again;
                }
                return initiateDealPaymentCreateHold(dealId, userId, deal, escrow);
            }
        }
        return initiateDealPaymentCreateHold(dealId, userId, deal, escrow);
    }

    private Optional<Map<String, Object>> initiateDealPaymentCreateHold(
            UUID dealId, UUID userId, Deal deal, DealEscrow escrow) {
        UUID fundOwnerId = resolveFundOwnerUserId(deal, escrow);
        if (fundOwnerId != null
                && !escrowProperties.isPaygineProvider()
                && escrowProperties.sberConfigured()
                && !beneficiaryService.isActivated(fundOwnerId)) {
            return Optional.empty();
        }
        UUID payoutRecipientId = resolvePayoutRecipientUserId(deal);

        String returnUrl = frontendUrl.replaceAll("/$", "")
                + ("rental".equals(deal.getDealType())
                ? "/app/rentals/active/" + dealId + "?escrow=done"
                : "family".equals(deal.getDealType())
                ? "/app/family?escrow=done"
                : "/app/deals/" + dealId + "?escrow=done");
        Map<String, String> meta = new HashMap<>();
        meta.put("deal_id", dealId.toString());
        meta.put("payer_id", userId.toString());
        if (RentalCardPaymentService.isPaygineSbp(deal.getPaymentRail())) {
            meta.put("pay_method", "sbp");
        } else {
            meta.put("pay_method", "card");
        }
        if (fundOwnerId != null) {
            meta.put("beneficiary_user_id", fundOwnerId.toString());
        }
        if (payoutRecipientId != null) {
            meta.put("payout_recipient_user_id", payoutRecipientId.toString());
        }
        String desc = "task".equals(deal.getDealType())
                ? "Гарант оплаты задания NADOO"
                : "family".equals(deal.getDealType())
                ? "Семейное поручение NADOO"
                : "Оплата аренды NADOO";

        EscrowPaymentProvider provider = escrowProvider();
        Optional<EscrowPaymentProvider.HoldResult> hold = provider.createHold(
                dealId, userId, escrow.getAmountRub(), returnUrl, desc, meta);
        if (hold.isEmpty()) {
            if (escrowProperties.isPaygineProvider()) {
                String err = lastPaygineError();
                if (err == null || err.isBlank()) {
                    err = paygineKubyshkaClient.lastError();
                }
                log.warn("Paygine createHold empty for deal {}: {}", dealId, err);
            }
            return Optional.empty();
        }
        EscrowPaymentProvider.HoldResult h = hold.get();
        escrow.setExternalPaymentId(h.externalPaymentId());
        if (h.externalDealId() != null) {
            escrow.setExternalDealId(h.externalDealId());
        }
        if (fundOwnerId != null && escrow.getBeneficiaryUserId() == null) {
            escrow.setBeneficiaryUserId(fundOwnerId);
        }
        dealEscrowRepository.save(escrow);

        if (provider.isStubMode()) {
            onHoldSucceeded(dealId, h.externalPaymentId());
            escrow = dealEscrowRepository.findByDealId(dealId).orElse(escrow);
            return Optional.of(paymentResultMap(escrow, deal, h.confirmationUrl()));
        }
        if ("held".equalsIgnoreCase(h.status()) || "authorized".equalsIgnoreCase(h.status())) {
            onHoldSucceeded(dealId, h.externalPaymentId(), h.status());
            // СБП-тест: Paygine иногда отдаёт COMPLETED с задержкой после SBPTestCase.
            if (RentalCardPaymentService.isPaygineSbp(deal.getPaymentRail())
                    && escrowProperties.paygineSbpSimulateAllowed()) {
                confirmPaygineOrderIfPaidWithRetry(dealId, 6);
            }
            escrow = dealEscrowRepository.findByDealId(dealId).orElse(escrow);
            deal = dealRepository.findById(dealId).orElse(deal);
            Map<String, Object> charged = paymentResultMap(escrow, deal, null);
            charged.put("charged", true);
            charged.put("escrow_status", h.status());
            cardPaymentsService.resolvePaygineChargeCard(userId)
                    .map(CardPaymentsService.SavedPaygineCharge::last4)
                    .filter(last4 -> last4 != null && !last4.isBlank())
                    .ifPresent(last4 -> charged.put("charged_card_last4", last4));
            return Optional.of(charged);
        }
        // Fallback: pending СБП на тесте — дожать SBPTestCase без confirmation_url.
        if (RentalCardPaymentService.isPaygineSbp(deal.getPaymentRail())
                && escrowProperties.paygineSbpSimulateAllowed()) {
            Optional<Map<String, Object>> auto = tryAutoCompletePaygineSbpTest(dealId, userId, deal, escrow);
            if (auto.isPresent()) {
                return auto;
            }
        }
        Map<String, Object> out = paymentResultMap(escrow, deal, h.confirmationUrl());
        if (h.confirmationUrl() != null && !h.confirmationUrl().isBlank()) {
            browserDebitIssuedOrder.put(dealId, h.externalPaymentId() != null ? h.externalPaymentId() : "");
            out.put("confirmation_url", h.confirmationUrl());
        }
        if (h.hasAutoPost()) {
            Map<String, Object> auto = new HashMap<>();
            auto.put("action", h.autoPostAction());
            auto.put("fields", h.autoPostFields());
            out.put("paygine_auto_post", auto);
        }
        enrichPaygineSbpTestFlags(out, deal);
        return Optional.of(out);
    }

    /**
     * Тест СБП: Register уже был → SDPayInSBP warmup + SBPTestCase → charged без окна банков.
     */
    private Optional<Map<String, Object>> tryAutoCompletePaygineSbpTest(
            UUID dealId, UUID userId, Deal deal, DealEscrow escrow) {
        if (!escrowProperties.paygineSbpSimulateAllowed()
                || deal == null
                || !RentalCardPaymentService.isPaygineSbp(deal.getPaymentRail())
                || escrow == null) {
            return Optional.empty();
        }
        String orderId = escrow.getExternalPaymentId();
        if (orderId == null || orderId.isBlank()) {
            return Optional.empty();
        }
        if ("held".equals(escrow.getStatus()) || "settled".equals(escrow.getStatus())
                || "authorized".equalsIgnoreCase(escrow.getStatus())) {
            onHoldSucceeded(dealId, orderId,
                    "authorized".equalsIgnoreCase(escrow.getStatus()) ? "authorized" : null);
            escrow = dealEscrowRepository.findByDealId(dealId).orElse(escrow);
            deal = dealRepository.findById(dealId).orElse(deal);
            Map<String, Object> done = paymentResultMap(escrow, deal, null);
            done.put("charged", true);
            return Optional.of(done);
        }
        String sdRef = escrow.getExternalDealId() != null && !escrow.getExternalDealId().isBlank()
                ? escrow.getExternalDealId() : dealId.toString();
        int caseId = escrowProperties.paygineSbpTestCaseId();
        boolean simulated = paygineKubyshkaClient.runSbpTestCase(orderId, caseId, sdRef, true);
        boolean confirmed = false;
        if (simulated || paygineKubyshkaClient.orderLooksPaid(orderId)) {
            confirmed = confirmPaygineOrderIfPaidWithRetry(dealId, 8);
        }
        if (!confirmed) {
            log.warn("Paygine auto-SBPTestCase not confirmed deal {} order {} case={} err={}",
                    dealId, orderId, caseId, paygineKubyshkaClient.lastError());
            return Optional.empty();
        }
        escrow = dealEscrowRepository.findByDealId(dealId).orElse(escrow);
        deal = dealRepository.findById(dealId).orElse(deal);
        Map<String, Object> charged = paymentResultMap(escrow, deal, null);
        charged.put("charged", true);
        charged.put("simulated", true);
        charged.put("case_id", caseId);
        log.info("Paygine auto-SBPTestCase charged deal {} order {} case={} user={}",
                dealId, orderId, caseId, userId);
        return Optional.of(charged);
    }

    /**
     * Тестовая имитация СБП-оплаты (Paygine SBPTestCase). Только test.best2pay.net и paygine_sbp.
     */
    @Transactional
    public Optional<Map<String, Object>> simulatePaygineSbpTestCase(UUID dealId, UUID userId) {
        if (!escrowProperties.paygineSbpSimulateAllowed()
                || !escrowProperties.isPaygineProvider()
                || !paygineKubyshkaClient.isConfigured()) {
            return Optional.empty();
        }
        Deal deal = dealRepository.findById(dealId).orElse(null);
        if (deal == null) {
            return Optional.empty();
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null || escrow.getPayerUserId() == null || !escrow.getPayerUserId().equals(userId)) {
            return Optional.empty();
        }
        if (!RentalCardPaymentService.isPaygineSbp(deal.getPaymentRail())) {
            return Optional.empty();
        }
        String orderId = escrow.getExternalPaymentId();
        if (orderId == null || orderId.isBlank()) {
            Optional<Map<String, Object>> pay = initiateDealPayment(dealId, userId);
            escrow = dealEscrowRepository.findByDealId(dealId).orElse(escrow);
            orderId = escrow != null ? escrow.getExternalPaymentId() : null;
            if (orderId == null || orderId.isBlank()) {
                Map<String, Object> fail = new HashMap<>();
                fail.put("simulated", false);
                fail.put("need_open_form", false);
                if (pay.isPresent() && pay.get().get("confirmation_url") != null) {
                    fail.put("sbp_page_url", pay.get().get("confirmation_url"));
                }
                String err = paygineKubyshkaClient.lastError();
                fail.put("paygine_error", err);
                fail.put("paygine_error_code", paygineKubyshkaClient.lastErrorCode());
                fail.put("message", (err == null || err.isBlank()
                        ? "Paygine не зарегистрировал заказ."
                        : err)
                        + " Имитация невозможна, пока шлюз не примет /webapi/Register.");
                return Optional.of(fail);
            }
        }
        if ("held".equals(escrow.getStatus()) || "settled".equals(escrow.getStatus())) {
            confirmPaygineOrderIfPaid(dealId);
            Map<String, Object> done = new HashMap<>();
            done.put("simulated", true);
            done.put("already_paid", true);
            done.put("deal_status", dealRepository.findById(dealId).map(Deal::getStatus).orElse(deal.getStatus()));
            return Optional.of(done);
        }
        if (escrowProvider() instanceof PaygineKubyshkaEscrowProvider paygine) {
            paygine.clearLastFailReason();
        }
        String sdRef = escrow.getExternalDealId() != null && !escrow.getExternalDealId().isBlank()
                ? escrow.getExternalDealId() : dealId.toString();
        int caseId = escrowProperties.paygineSbpTestCaseId();
        boolean simulated = paygineKubyshkaClient.runSbpTestCase(orderId, caseId, sdRef);
        String sbpPageUrl = paygineSbpPageUrl(dealId, escrow);
        boolean confirmed = false;
        if (simulated) {
            // Paygine переводит заказ в COMPLETED через ~3-5 с после «emulation started»
            confirmed = confirmPaygineOrderIfPaidWithRetry(dealId, 8);
        }
        Map<String, Object> out = new HashMap<>();
        out.put("simulated", simulated);
        out.put("case_id", caseId);
        out.put("order_id", orderId);
        out.put("sbp_page_url", sbpPageUrl);
        out.put("sbp_test_case_url", paygineKubyshkaClient.sbpTestCaseUrl(orderId, caseId));
        Map<String, Object> auto = new HashMap<>();
        auto.put("action", paygineKubyshkaClient.sbpTestCaseAction());
        auto.put("fields", paygineKubyshkaClient.sbpTestCaseAutoPostFields(orderId, caseId));
        out.put("sbp_test_case_auto_post", auto);
        String errCode = paygineKubyshkaClient.lastErrorCode();
        out.put("paygine_error_code", errCode);
        out.put("need_browser_invoke", !simulated && !"403".equals(errCode));
        out.put("confirmed", confirmed);
        out.put("deal_status", dealRepository.findById(dealId).map(Deal::getStatus).orElse(deal.getStatus()));
        if (simulated && confirmed) {
            out.put("message", "Тестовая оплата СБП прошла. Бронь активирована.");
        } else if (simulated) {
            out.put("message",
                    "SBPTestCase отправлен. Если бронь не активировалась — нажмите «Я оплатил — проверить».");
        } else {
            String err = paygineKubyshkaClient.lastError();
            out.put("paygine_error", err);
            out.put("message", (err == null || err.isBlank()
                    ? "Сервер NADOO не смог вызвать test/SBPTestCase."
                    : err)
                    + ("403".equals(errCode)
                    ? " Скажите Paygine: пусть в allowlist будет IP, с которого туннель ходит на test.best2pay.net."
                    : " Откройте форму СБП и имитируйте ещё раз."));
        }
        return Optional.of(out);
    }

    private Optional<Map<String, Object>> existingPaygineSbpForm(Deal deal, DealEscrow escrow) {
        if (deal == null || escrow == null || !RentalCardPaymentService.isPaygineSbp(deal.getPaymentRail())) {
            return Optional.empty();
        }
        if (escrow.getExternalPaymentId() == null || escrow.getExternalPaymentId().isBlank()) {
            return Optional.empty();
        }
        // Только локальная ссылка SDPayInSBP — без QRLink/probe на каждый poll /escrow/pay
        // (иначе туннель и Tomcat-потоки забиваются, сайт «тупит»).
        String url = paygineSbpPageUrl(deal.getId(), escrow);
        if (url == null || url.isBlank()) {
            return Optional.empty();
        }
        Map<String, Object> out = paymentResultMap(escrow, deal, url);
        enrichPaygineSbpTestFlags(out, deal);
        return Optional.of(out);
    }

    /**
     * Карточный рельс: повтор /escrow/pay не должен открывать новый Debit (задвоение списания).
     * Если order уже AUTHORIZED/COMPLETED — фиксируем холд; иначе отдаём ту же Anna-страницу CVV.
     */
    private Optional<Map<String, Object>> existingPaygineCardHold(Deal deal, DealEscrow escrow) {
        if (deal == null || escrow == null || RentalCardPaymentService.isPaygineSbp(deal.getPaymentRail())) {
            return Optional.empty();
        }
        if (!RentalCardPaymentService.isPaygineRail(deal.getPaymentRail())) {
            return Optional.empty();
        }
        String orderId = escrow.getExternalPaymentId();
        if (orderId == null || orderId.isBlank() || orderId.regionMatches(true, 0, "sim", 0, 3)) {
            return Optional.empty();
        }
        if (!(escrowProvider() instanceof PaygineKubyshkaEscrowProvider paygine) || !paygine.isConfigured()) {
            return Optional.empty();
        }
        // QA sim*-холд: в B2P ордера нет — сразу активируем.
        if (isSimulatedPaygineOrderId(orderId)) {
            onHoldSucceeded(deal.getId(), orderId, "authorized");
            escrow = dealEscrowRepository.findByDealId(deal.getId()).orElse(escrow);
            deal = dealRepository.findById(deal.getId()).orElse(deal);
            Map<String, Object> charged = paymentResultMap(escrow, deal, null);
            charged.put("charged", true);
            charged.put("escrow_status", "authorized");
            charged.put("reused_order", true);
            browserDebitIssuedOrder.remove(deal.getId());
            return Optional.of(charged);
        }
        Optional<PaygineKubyshkaClient.OrderInfo> info = paygineKubyshkaClient.fetchOrder(orderId);
        if (info.isEmpty()) {
            // Не сбрасываем order id на сетевом сбое — иначе второй Register/Debit.
            log.warn("Paygine booking order {} fetch failed deal {}, keep order (retry)",
                    orderId, deal.getId());
            Map<String, Object> wait = paymentResultMap(escrow, deal, null);
            wait.put("awaiting_browser", true);
            wait.put("charged", false);
            wait.put("reused_order", true);
            return Optional.of(wait);
        }
        String state = info.get().state() == null ? "" : info.get().state();
        String stUp = state.trim().toUpperCase(java.util.Locale.ROOT);
        if (info.get().paid()) {
            // AUTHORIZED — холд брони; COMPLETED — уже в Кубышке.
            boolean authorizedOnly = stUp.contains("AUTHORIZ");
            onHoldSucceeded(deal.getId(), orderId, authorizedOnly ? "authorized" : "held");
            escrow = dealEscrowRepository.findByDealId(deal.getId()).orElse(escrow);
            deal = dealRepository.findById(deal.getId()).orElse(deal);
            Map<String, Object> charged = paymentResultMap(escrow, deal, null);
            charged.put("charged", true);
            charged.put("escrow_status", authorizedOnly ? "authorized" : "held");
            charged.put("reused_order", true);
            browserDebitIssuedOrder.remove(deal.getId());
            log.info("Paygine reuse paid booking order deal {} order {} state={}",
                    deal.getId(), orderId, state);
            return Optional.of(charged);
        }
        if (stUp.contains("EXPIRED") || stUp.contains("REJECT") || stUp.contains("DECLIN")
                || stUp.contains("CANCELED") || stUp.contains("CANCELLED") || stUp.contains("ERROR")) {
            log.warn("Paygine booking order {} dead state={}, new Register allowed deal {}",
                    orderId, state, deal.getId());
            browserDebitIssuedOrder.remove(deal.getId());
            escrow.setExternalPaymentId(null);
            dealEscrowRepository.save(escrow);
            return Optional.empty();
        }
        // Перед повтором формы — ещё одна тихая попытка (вдруг CVV уже прошёл, Order лагает).
        Optional<CardPaymentsService.SavedPaygineCharge> saved =
                cardPaymentsService.resolvePaygineChargeCard(escrow.getPayerUserId());
        if (saved.isPresent() && saved.get().canCharge()) {
            Optional<PaygineKubyshkaClient.PayInChargeResult> silent = paygineKubyshkaClient.debitWithSavedCard(
                    orderId, deal.getId().toString(), null,
                    saved.get().token(), saved.get().testPan(), saved.get().parentOrderId(),
                    escrowProperties.paygineApiUrl(), "sha256");
            if ((silent.isPresent() && silent.get().paid()) || paygineKubyshkaClient.orderLooksPaid(orderId)) {
                onHoldSucceeded(deal.getId(), orderId, "authorized");
                browserDebitIssuedOrder.remove(deal.getId());
                escrow = dealEscrowRepository.findByDealId(deal.getId()).orElse(escrow);
                deal = dealRepository.findById(deal.getId()).orElse(deal);
                Map<String, Object> charged = paymentResultMap(escrow, deal, null);
                charged.put("charged", true);
                charged.put("escrow_status", "authorized");
                return Optional.of(charged);
            }
        }
        // Тест: REGISTERED без AUTHORIZED — QA sim-холд (пакет Anna 19.11).
        if (escrowProperties.paygineTestCardHoldSimulateAllowed()) {
            String simId = orderId != null && orderId.regionMatches(true, 0, "sim", 0, 3)
                    ? orderId : ("sim" + orderId);
            onHoldSucceeded(deal.getId(), simId, "authorized");
            browserDebitIssuedOrder.remove(deal.getId());
            escrow = dealEscrowRepository.findByDealId(deal.getId()).orElse(escrow);
            deal = dealRepository.findById(deal.getId()).orElse(deal);
            Map<String, Object> charged = paymentResultMap(escrow, deal, null);
            charged.put("charged", true);
            charged.put("escrow_status", "authorized");
            charged.put("test_simulated", true);
            log.warn("Paygine TEST simulate AUTHORIZED on reuse deal {} order {}", deal.getId(), simId);
            return Optional.of(charged);
        }
        // Prod: один раз отдать Debit; дальше poll без цикла формы.
        String already = browserDebitIssuedOrder.get(deal.getId());
        if (orderId.equals(already)) {
            Map<String, Object> wait = paymentResultMap(escrow, deal, null);
            wait.put("awaiting_browser", true);
            wait.put("charged", false);
            wait.put("reused_order", true);
            log.info("Paygine reuse pending Debit WAIT (no re-open) deal {} order {} state={}",
                    deal.getId(), orderId, state);
            return Optional.of(wait);
        }
        String token = saved.map(CardPaymentsService.SavedPaygineCharge::token).orElse(null);
        if (token != null && !token.isBlank()) {
            String page = paygineKubyshkaClient.debitBoundCardPageUrl(
                    orderId, token, escrowProperties.paygineApiUrl(), "sha256");
            if (page != null && !page.isBlank()) {
                browserDebitIssuedOrder.put(deal.getId(), orderId);
                Map<String, Object> out = paymentResultMap(escrow, deal, page);
                out.put("confirmation_url", page);
                out.put("reused_order", true);
                log.info("Paygine reuse pending Debit page (first) deal {} order {} state={}",
                        deal.getId(), orderId, state);
                return Optional.of(out);
            }
        }
        log.warn("Paygine booking order {} not reusable deal {} state={}, will Register again",
                orderId, deal.getId(), state);
        browserDebitIssuedOrder.remove(deal.getId());
        escrow.setExternalPaymentId(null);
        dealEscrowRepository.save(escrow);
        return Optional.empty();
    }

    private String paygineSbpPageUrl(UUID dealId, DealEscrow escrow) {
        if (escrow == null || escrow.getExternalPaymentId() == null || escrow.getExternalPaymentId().isBlank()) {
            return null;
        }
        String sdRef = escrow.getExternalDealId() != null && !escrow.getExternalDealId().isBlank()
                ? escrow.getExternalDealId() : dealId.toString();
        // Локальная сборка URL без HTTP к Best2Pay — безопасно для poll/escrow info.
        return paygineKubyshkaClient.payInSbpRedirectUrl(
                escrow.getExternalPaymentId(), sdRef, null, null, null,
                escrowProperties.paygineApiUrl(), "sha256");
    }

    private void enrichPaygineSbpTestFlags(Map<String, Object> out, Deal deal) {
        if (!escrowProperties.paygineSbpSimulateAllowed()) {
            return;
        }
        if (deal != null && RentalCardPaymentService.isPaygineSbp(deal.getPaymentRail())) {
            out.put("paygine_sbp_test", true);
            out.put("paygine_sbp_test_case_id", escrowProperties.paygineSbpTestCaseId());
        }
    }

    public boolean sbpSimulateAllowed() {
        return escrowProperties.paygineSbpSimulateAllowed();
    }

    @Transactional(readOnly = true)
    public boolean isPaygineSbpTestDeal(Deal deal) {
        return deal != null
                && escrowProperties.paygineSbpSimulateAllowed()
                && RentalCardPaymentService.isPaygineSbp(deal.getPaymentRail());
    }

    @Transactional
    public boolean onHoldSucceeded(UUID dealId, String externalPaymentId) {
        return onHoldSucceeded(dealId, externalPaymentId, null);
    }

    @Transactional
    public boolean onHoldSucceeded(UUID dealId, String externalPaymentId, String holdStatus) {
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null) {
            return false;
        }
        if ("held".equals(escrow.getStatus()) || "authorized".equals(escrow.getStatus())
                || "settled".equals(escrow.getStatus())) {
            Deal already = dealRepository.findById(dealId).orElse(null);
            if (already != null && "cancelled".equals(already.getStatus())) {
                refundLatePayAfterUnpaidCancel(dealId, escrow, externalPaymentId);
                return false;
            }
            // Debit AUTHORIZED → Complete позже; если webhook пришёл COMPLETED — поднимаем до held.
            if ("authorized".equals(escrow.getStatus()) && "held".equalsIgnoreCase(holdStatus)) {
                escrow.setStatus("held");
                if (escrow.getHeldAt() == null) {
                    escrow.setHeldAt(Instant.now());
                }
                dealEscrowRepository.save(escrow);
            }
            tryIdentifyAcquiringPayment(escrow, externalPaymentId);
            activateDealAfterEscrowHold(already);
            savePayginePayerCard(dealId, null);
            savePayginePayerSbp(already);
            return true;
        }
        Deal deal = dealRepository.findById(dealId).orElse(null);
        if (deal == null) {
            return false;
        }
        if ("cancelled".equals(deal.getStatus()) || "completed".equals(deal.getStatus())) {
            if ("cancelled".equals(deal.getStatus())) {
                refundLatePayAfterUnpaidCancel(dealId, escrow, externalPaymentId);
            }
            return false;
        }
        if (externalPaymentId != null && escrow.getExternalPaymentId() != null
                && !externalPaymentId.equals(escrow.getExternalPaymentId())) {
            return false;
        }
        String status = "authorized".equalsIgnoreCase(holdStatus) ? "authorized" : "held";
        // Карта без явного статуса: если рельс card и ещё нет баланса — считаем authorized.
        if (!"authorized".equals(status) && deal != null
                && RentalCardPaymentService.RAIL_PAYGINE.equals(deal.getPaymentRail())
                && "authorized".equalsIgnoreCase(holdStatus)) {
            status = "authorized";
        }
        escrow.setStatus(status);
        escrow.setHeldAt(Instant.now());
        if (externalPaymentId != null) {
            escrow.setExternalPaymentId(externalPaymentId);
        }
        if (escrow.getBeneficiaryUserId() == null) {
            escrow.setBeneficiaryUserId(resolveFundOwnerUserId(deal, escrow));
        }
        dealEscrowRepository.save(escrow);

        attachInternalEscrowLedger(deal, escrow);
        activateDealAfterEscrowHold(deal);
        log.info("Deal {} escrow {}: {} RUB (provider={})", dealId, status, escrow.getAmountRub(), escrow.getProviderId());
        tryIdentifyAcquiringPayment(escrow, externalPaymentId);
        savePayginePayerCard(dealId, null);
        savePayginePayerSbp(deal);
        return true;
    }

    /** Оплата пришла после «Назад» / отмены неоплаченной брони — вернуть, сделку не активировать. */
    private void refundLatePayAfterUnpaidCancel(UUID dealId, DealEscrow escrow, String externalPaymentId) {
        if (escrow == null || "settled".equals(escrow.getStatus())) {
            return;
        }
        if (remainingOf(escrow).compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        if (externalPaymentId != null && !externalPaymentId.isBlank()) {
            escrow.setExternalPaymentId(externalPaymentId);
        }
        if (!"held".equals(escrow.getStatus())) {
            escrow.setStatus("held");
            escrow.setHeldAt(Instant.now());
        }
        dealEscrowRepository.save(escrow);
        refundHeldEscrow(dealId, remainingOf(escrow), "Возврат: бронь отменена до активации");
    }

    private void activateDealAfterEscrowHold(Deal deal) {
        if (deal == null) {
            return;
        }
        if ("cancelled".equals(deal.getStatus()) || "completed".equals(deal.getStatus())) {
            return;
        }
        // Уже active, но окно брони не выставили (частичный commit) — восстановить таймеры UI.
        if ("active".equals(deal.getStatus()) && "rental".equals(deal.getDealType())
                && deal.getBookingFreeUntilAt() == null
                && deal.getTenantReportedHandoverArrivalAt() == null
                && deal.getLandlordHandoverConfirmedAt() == null
                && deal.getTenantReceiptConfirmedAt() == null) {
            Instant now = Instant.now();
            // Часы брони — с активации холда, не с черновика createDeal.
            deal.setStartedAt(now);
            deal.setBookingFreeUntilAt(now.plus(60, java.time.temporal.ChronoUnit.MINUTES));
            dealRepository.save(deal);
            return;
        }
        boolean becameActive = false;
        if ("pending_escrow".equals(deal.getStatus()) || "draft".equals(deal.getStatus())
                || "pending_payment".equals(deal.getStatus())) {
            deal.setStatus("active");
            becameActive = true;
            if ("task".equals(deal.getDealType()) && deal.getExecutorId() == null && deal.getTaskListingId() != null) {
                deal.setStatus("guaranteed");
                becameActive = false;
                taskListingRepository.findById(deal.getTaskListingId()).ifPresent(t -> {
                    String st = t.getListingStatus() != null ? t.getListingStatus() : "";
                    if ("pending_payment".equals(st) || "open".equals(st) || "pending_selection".equals(st)) {
                        t.setListingStatus("open");
                        taskListingRepository.save(t);
                    }
                });
            } else if ("task".equals(deal.getDealType()) && deal.getTaskListingId() != null) {
                taskListingRepository.findById(deal.getTaskListingId()).ifPresent(t -> {
                    String st = t.getListingStatus() != null ? t.getListingStatus() : "open";
                    if ("open".equals(st) || "pending_selection".equals(st)) {
                        t.setListingStatus("active");
                        t.setExecutorSelectionDeadlineAt(null);
                        taskListingRepository.save(t);
                    }
                });
            } else if ("family".equals(deal.getDealType())) {
                childTaskRepository.findByDealId(deal.getId()).ifPresent(t -> {
                    if ("pending_payment".equals(t.getStatus())) {
                        t.setStatus("pending");
                        childTaskRepository.save(t);
                        notificationService.notifyFamilyChildNewTask(
                                t.getChildId(), t.getParentId(), t.getId(),
                                t.getDescription() != null ? t.getDescription() : "");
                    }
                });
            }
            if ("rental".equals(deal.getDealType())) {
                Instant now = Instant.now();
                // Часы брони и отмены стартуют с оплаты, а не с черновика сделки.
                deal.setStartedAt(now);
                deal.setBookingFreeUntilAt(now.plus(60, java.time.temporal.ChronoUnit.MINUTES));
                // Первый час/сутки — только после акта приёма-передачи.
                deal.setRentalNextChargeAt(null);
                rentalListingAvailabilityService.markBooked(deal.getRentalListingId());
            }
            dealRepository.save(deal);
        }
        if (becameActive && "rental".equals(deal.getDealType())
                && deal.getTenantId() != null && deal.getLandlordId() != null) {
            String title = deal.getRentalListingId() == null ? "Аренда"
                    : rentalListingRepository.findById(deal.getRentalListingId())
                    .map(r -> r.getTitle() != null ? r.getTitle() : "Аренда")
                    .orElse("Аренда");
            notificationService.notifyRentalBooked(
                    deal.getTenantId(), deal.getLandlordId(), deal.getId(),
                    deal.getRentalListingId(), title);
        }
    }

    public void savePayginePayerCard(UUID dealId, String panHint) {
        if (!escrowProperties.isPaygineProvider() || dealId == null) {
            return;
        }
        Deal deal = dealRepository.findById(dealId).orElse(null);
        UUID payerId = deal == null ? null : (deal.getTenantId() != null ? deal.getTenantId() : deal.getCustomerId());
        if (payerId == null) {
            return;
        }
        try {
            String last4 = PaygineKubyshkaClient.last4FromPan(panHint);
            String brand = PaygineKubyshkaClient.brandFromPan(panHint);
            String token = null;
            DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
            String orderId = escrow != null ? escrow.getExternalPaymentId() : null;
            if (orderId != null && !orderId.isBlank()) {
                Optional<PaygineKubyshkaClient.OrderInfo> info = paygineKubyshkaClient.fetchOrder(orderId);
                if (info.isPresent()) {
                    token = info.get().token();
                    if (info.get().card() != null) {
                        if (last4 == null || last4.isBlank()) {
                            last4 = info.get().card().last4();
                        }
                        if (brand == null || brand.isBlank() || "card".equals(brand)) {
                            brand = info.get().card().brand();
                        }
                    }
                    if ((token == null || token.isBlank())
                            && info.get().approvedOperationId() != null
                            && !info.get().approvedOperationId().isBlank()) {
                        // Order на тесте не отдаёт токен — просим его у webapi/Operation get_token=1.
                        token = paygineKubyshkaClient
                                .fetchOperationToken(orderId, info.get().approvedOperationId())
                                .orElse(null);
                    }
                }
            }
            if (last4 == null || last4.isBlank()) {
                return;
            }
            String methodId = (orderId != null && !orderId.isBlank())
                    ? CardPaymentsService.paygineBindMethodId(orderId)
                    : "paygine-" + last4;
            cardPaymentsService.upsertPaygineCard(payerId, last4, methodId, brand, true, token);
        } catch (Exception e) {
            log.warn("Paygine payer card save skipped for deal {}: {}", dealId, e.getMessage());
        }
    }

    private void savePayginePayerSbp(Deal deal) {
        UUID payerId = deal == null ? null : (deal.getTenantId() != null ? deal.getTenantId() : deal.getCustomerId());
        if (payerId == null) {
            return;
        }
        if (!RentalCardPaymentService.isPaygineSbp(deal.getPaymentRail())) {
            return;
        }
        try {
            cardPaymentsService.saveSbpAfterPayIn(payerId);
        } catch (Exception e) {
            log.warn("Paygine payer SBP save skipped for deal {}: {}", deal.getId(), e.getMessage());
        }
    }

    /**
     * После успешной оплаты ЮKassa: привязать неразнесённое пополнение номинального счёта
     * к смарт-контракту (POST /transactions/undefined/{id}/identify).
     * Пропускаем внутренние wallet-freeze — там нет банковского зачисления.
     */
    void tryIdentifyAcquiringPayment(DealEscrow escrow, String yookassaPaymentId) {
        if (escrow == null || !escrowProperties.sberConfigured() || !escrowProperties.sberNominalAccountConfigured()) {
            return;
        }
        if (escrow.getSberIdentifiedTxId() != null && !escrow.getSberIdentifiedTxId().isBlank()) {
            return;
        }
        String externalDealId = escrow.getExternalDealId();
        if (externalDealId == null || externalDealId.isBlank()) {
            return;
        }
        String paymentId = yookassaPaymentId != null ? yookassaPaymentId : escrow.getExternalPaymentId();
        if (paymentId == null || paymentId.startsWith("wallet-freeze") || paymentId.startsWith("wallet-listing")) {
            return;
        }
        try {
            String hint = paymentId;
            if (escrow.getDealId() != null) {
                hint = paymentId + " " + escrow.getDealId();
            }
            Optional<String> undefinedTxId = sberNominalAccountClient.findMatchingUndefinedTransaction(
                    escrow.getAmountRub(), hint);
            if (undefinedTxId.isEmpty()) {
                log.info("Sber identify pending: no undefined tx for deal {} amount {} RUB (payment {})",
                        escrow.getDealId(), escrow.getAmountRub(), paymentId);
                return;
            }
            if (sberNominalAccountClient.identifyAcquiringPayment(undefinedTxId.get(), externalDealId)) {
                escrow.setSberIdentifiedTxId(undefinedTxId.get());
                dealEscrowRepository.save(escrow);
                log.info("Sber identify ok: deal {} tx {} -> contract {}",
                        escrow.getDealId(), undefinedTxId.get(), externalDealId);
            }
        } catch (Exception e) {
            log.warn("Sber identify failed for deal {}: {}", escrow.getDealId(), e.getMessage());
        }
    }

    @Transactional
    public boolean settleHeldEscrow(UUID dealId, UUID payoutRecipientUserId, BigDecimal grossRub) {
        return settleHeldEscrow(dealId, payoutRecipientUserId, grossRub, "out");
    }

    @Transactional
    public boolean settleHeldEscrow(UUID dealId, UUID payoutRecipientUserId, BigDecimal grossRub, String uniqueKind) {
        return settleHeldEscrow(dealId, payoutRecipientUserId, grossRub, uniqueKind, false);
    }

    /** Приоритет поддержки: снять backoff, выровнять остаток по живой Кубышке и сразу выплатить. */
    @Transactional
    public boolean settleHeldEscrowPriority(UUID dealId, UUID payoutRecipientUserId, BigDecimal grossRub,
                                           String uniqueKind) {
        preparePaygineSplit(dealId, true);
        return settleHeldEscrow(dealId, payoutRecipientUserId, grossRub, uniqueKind, true);
    }

    @Transactional
    public boolean settleHeldEscrow(UUID dealId, UUID payoutRecipientUserId, BigDecimal grossRub,
                                   String uniqueKind, boolean supportPriority) {
        if (grossRub == null || grossRub.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null) {
            return true;
        }
        // Complete и при ложном held (webhook AUTHORIZE без Complete) — иначе SDPayOut 245.
        if (("authorized".equalsIgnoreCase(escrow.getStatus())
                || "held".equalsIgnoreCase(escrow.getStatus())
                || "pending_payment".equalsIgnoreCase(escrow.getStatus()))
                && !completeAuthorizedPeriodHold(dealId)) {
            log.warn("Paygine SDComplete before settle failed deal {}", dealId);
            return false;
        }
        EscrowPaymentProvider provider = escrowProvider();
        if (provider instanceof PaygineKubyshkaEscrowProvider paygine) {
            synchronized (paygine.dealLock(dealId)) {
                return settleHeldEscrowLocked(dealId, payoutRecipientUserId, grossRub, uniqueKind,
                        supportPriority, paygine);
            }
        }
        return settleHeldEscrowLocked(dealId, payoutRecipientUserId, grossRub, uniqueKind,
                supportPriority, provider);
    }

    private boolean settleHeldEscrowLocked(UUID dealId, UUID payoutRecipientUserId, BigDecimal grossRub,
                                           String uniqueKind, boolean supportPriority,
                                           EscrowPaymentProvider provider) {
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null) {
            return true;
        }
        Deal deal = dealRepository.findById(dealId).orElse(null);
        String kind = uniqueKind == null || uniqueKind.isBlank() ? "out" : uniqueKind;
        String outKey = PaygineKubyshkaEscrowProvider.uniqueKey(dealId, kind);
        if (outKey != null && outKey.equals(escrow.getExternalSettlementId())) {
            log.info("Paygine settle skipped, split already stored deal {} kind={}", dealId, kind);
            return true;
        }
        BigDecimal already = nz(escrow.getSettledGrossRub());
        BigDecimal remaining = remainingOf(escrow);
        if (remaining.compareTo(BigDecimal.ZERO) <= 0) {
            if (!"settled".equals(escrow.getStatus()) && !"refunded".equals(escrow.getStatus())) {
                escrow.setStatus(nz(escrow.getRefundedGrossRub()).compareTo(BigDecimal.ZERO) > 0
                        && already.compareTo(BigDecimal.ZERO) <= 0 ? "refunded" : "settled");
                escrow.setSettledAt(Instant.now());
                dealEscrowRepository.save(escrow);
            }
            if ("out".equals(kind) || "fee".equals(kind)) {
                return true;
            }
            return already.compareTo(grossRub.setScale(2, RoundingMode.HALF_UP)) >= 0;
        }
        if (!"held".equals(escrow.getStatus())) {
            escrow.setStatus("held");
            dealEscrowRepository.save(escrow);
        }
        grossRub = grossRub.setScale(2, RoundingMode.HALF_UP);
        BigDecimal portion = grossRub.min(remaining);
        BigDecimal fee = financeProperties.commissionOf(portion);
        Optional<EscrowPaymentProvider.SettlementResult> result;
        UUID fundOwnerId = deal != null ? resolveFundOwnerUserId(deal, escrow) : escrow.getBeneficiaryUserId();
        if (provider instanceof SberNominalEscrowProvider sber) {
            result = sber.captureAndSettleWithExternalDeal(
                    escrow.getExternalDealId(), dealId, fundOwnerId, payoutRecipientUserId, portion, fee);
        } else if (provider instanceof PaygineKubyshkaEscrowProvider paygine) {
            result = paygine.captureAndSettle(dealId, payoutRecipientUserId, portion, fee, "NADOO settle",
                    kind, supportPriority);
        } else {
            result = provider.captureAndSettle(dealId, payoutRecipientUserId, portion, fee, "NADOO settle");
        }
        if (result.isEmpty()) {
            return false;
        }
        escrow = dealEscrowRepository.findByDealId(dealId).orElse(escrow);
        String settledId = result.get().externalSettlementId();
        BigDecimal liveSettled = nz(escrow.getSettledGrossRub());
        BigDecimal targetSettled = already.add(portion);
        if (settledId != null && settledId.equals(escrow.getExternalSettlementId())
                && liveSettled.compareTo(targetSettled.subtract(new BigDecimal("0.01"))) >= 0) {
            log.info("Deal {} escrow settle already applied kind={} settled={}", dealId, kind, liveSettled);
            return true;
        }
        BigDecimal newSettled = liveSettled.max(targetSettled);
        boolean bumpLedger = liveSettled.compareTo(already.add(new BigDecimal("0.01"))) < 0;
        escrow.setSettledGrossRub(newSettled);
        if (bumpLedger) {
            escrow.setCommissionRub(nz(escrow.getCommissionRub()).add(fee));
        }
        escrow.setExternalSettlementId(settledId);
        if (fundOwnerId != null) {
            escrow.setBeneficiaryUserId(fundOwnerId);
        }
        if (newSettled.add(nz(escrow.getRefundedGrossRub())).compareTo(escrow.getAmountRub()) >= 0) {
            escrow.setStatus("settled");
            escrow.setSettledAt(Instant.now());
        }
        dealEscrowRepository.saveAndFlush(escrow);
        log.info("Deal {} escrow settle portion {} RUB (total settled {})", dealId, portion, newSettled);
        if (bumpLedger && provider instanceof PaygineKubyshkaEscrowProvider
                && deal != null && payoutRecipientUserId != null) {
            if ("task".equals(deal.getDealType())) {
                walletService.recordPaygineTaskEarn(
                        payoutRecipientUserId, portion, dealId, deal.getTaskListingId());
            } else {
                walletService.recordPaygineLandlordEarn(
                        payoutRecipientUserId, portion, dealId, deal.getRentalListingId(), kind, "аренда");
            }
        }
        return true;
    }

    /** Выплата из холда без комиссии площадки (удержание залога арендодателю). */
    @Transactional
    public boolean payoutHeldNoCommission(UUID dealId, UUID recipientUserId, BigDecimal amountRub) {
        return payoutHeldNoCommission(dealId, recipientUserId, amountRub, null);
    }

    @Transactional
    public boolean payoutHeldNoCommission(UUID dealId, UUID recipientUserId, BigDecimal amountRub, String uniqueKey) {
        if (amountRub == null || amountRub.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        EscrowPaymentProvider provider = escrowProvider();
        if (provider instanceof PaygineKubyshkaEscrowProvider paygine) {
            return uniqueKey != null && !uniqueKey.isBlank()
                    ? paygine.payFromPiggy(dealId, recipientUserId, amountRub, "NADOO deposit penalty", uniqueKey)
                    : paygine.payFromPiggy(dealId, recipientUserId, amountRub, "NADOO deposit penalty");
        }
        if (provider.isStubMode()) {
            return true;
        }
        return false;
    }

    @Transactional
    public boolean refundHeldEscrow(UUID dealId, BigDecimal amountRub, String reason) {
        return refundHeldEscrow(dealId, amountRub, reason, null);
    }

    @Transactional
    public boolean refundHeldEscrowPriority(UUID dealId, BigDecimal amountRub, String reason, String uniqueKey) {
        preparePaygineSplit(dealId, true);
        return refundHeldEscrow(dealId, amountRub, reason, uniqueKey);
    }

    @Transactional
    public boolean refundHeldEscrow(UUID dealId, BigDecimal amountRub, String reason, String uniqueKey) {
        return refundHeldEscrow(dealId, amountRub, reason, uniqueKey, null);
    }

    /**
     * rail: {@code card} — остаток залога только на карту, {@code sbp} — только СБП.
     * Пустое значение оставляет обычный порядок возврата.
     */
    @Transactional
    public boolean refundHeldEscrow(UUID dealId, BigDecimal amountRub, String reason, String uniqueKey, String rail) {
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null) {
            return true;
        }
        // Подтянуть живой PayIn залога вместо sim-order (после зависания списания на осмотре).
        promoteAuthorizedIfPiggyFunded(dealId);
        escrow = dealEscrowRepository.findByDealId(dealId).orElse(escrow);
        if ("authorized".equalsIgnoreCase(escrow.getStatus())) {
            // Деньги уже могли лежать в Кубышке (arrival SDPayIn) — нельзя «simulate release».
            Optional<BigDecimal> live = livePiggyBalanceRub(dealId);
            if (live.isPresent() && live.get().compareTo(BigDecimal.ZERO) > 0) {
                escrow.setStatus("held");
                if (remainingOf(escrow).compareTo(live.get()) < 0) {
                    escrow.setAmountRub(nz(escrow.getAmountRub()).add(live.get().subtract(remainingOf(escrow))));
                }
                dealEscrowRepository.save(escrow);
            } else {
                EscrowPaymentProvider p = escrowProvider();
                if (p instanceof PaygineKubyshkaEscrowProvider paygine) {
                    return paygine.releaseAuthorizedHold(dealId);
                }
            }
        }
        if (remainingOf(escrow).compareTo(BigDecimal.ZERO) <= 0
                && ("refunded".equals(escrow.getStatus()) || "settled".equals(escrow.getStatus()))) {
            // Ещё раз сверим с живой копилки — иначе админ «успешно» вернёт при деньгах в B2P.
            Optional<BigDecimal> live = livePiggyBalanceRub(dealId);
            if (live.isEmpty() || live.get().compareTo(BigDecimal.ZERO) <= 0) {
                return true;
            }
            escrow.setStatus("held");
            escrow.setAmountRub(nz(escrow.getAmountRub()).add(live.get()));
            dealEscrowRepository.save(escrow);
        }
        if (!"held".equals(escrow.getStatus()) && !"pending_payment".equals(escrow.getStatus())
                && !"authorized".equals(escrow.getStatus())) {
            if (remainingOf(escrow).compareTo(BigDecimal.ZERO) <= 0) {
                return true;
            }
            escrow.setStatus("held");
            dealEscrowRepository.save(escrow);
        }
        amountRub = amountRub != null ? amountRub.setScale(2, RoundingMode.HALF_UP) : remainingOf(escrow);
        BigDecimal remaining = remainingOf(escrow);
        if (remaining.compareTo(BigDecimal.ZERO) <= 0) {
            if (!"settled".equals(escrow.getStatus()) && !"refunded".equals(escrow.getStatus())) {
                escrow.setStatus(nz(escrow.getSettledGrossRub()).compareTo(BigDecimal.ZERO) > 0 ? "settled" : "refunded");
                escrow.setRefundedAt(Instant.now());
                dealEscrowRepository.save(escrow);
            }
            return true;
        }
        BigDecimal toRefund = amountRub.min(remaining);
        EscrowPaymentProvider provider = escrowProvider();
        Optional<EscrowPaymentProvider.RefundResult> result;
        if (provider instanceof SberNominalEscrowProvider sber) {
            result = sber.refundWithExternalDeal(escrow.getExternalDealId(), dealId,
                    escrow.getBeneficiaryUserId(), toRefund, reason);
        } else if (uniqueKey != null && !uniqueKey.isBlank()
                && provider instanceof PaygineKubyshkaEscrowProvider paygine) {
            result = rail != null && !rail.isBlank()
                    ? paygine.refund(dealId, toRefund, reason, uniqueKey, rail)
                    : paygine.refund(dealId, toRefund, reason, uniqueKey);
        } else {
            result = provider.refund(dealId, toRefund, reason);
        }
        if (result.isEmpty() && !provider.isStubMode()) {
            return false;
        }
        String refundId = result.map(EscrowPaymentProvider.RefundResult::externalRefundId).orElse("");
        // piggy-empty = в B2P уже 0; нельзя накручивать refundedGrossRub на запрошенную сумму.
        if ("piggy-empty".equals(refundId)) {
            if (remainingOf(escrow).compareTo(BigDecimal.ZERO) <= 0) {
                if (!"settled".equals(escrow.getStatus()) && !"refunded".equals(escrow.getStatus())) {
                    escrow.setStatus(nz(escrow.getSettledGrossRub()).compareTo(BigDecimal.ZERO) > 0
                            ? "settled" : "refunded");
                    escrow.setRefundedAt(Instant.now());
                    dealEscrowRepository.save(escrow);
                }
            }
            log.info("Deal {} refund no-op (piggy empty), requested {} — {}", dealId, toRefund, reason);
            return true;
        }
        escrow.setRefundedGrossRub(nz(escrow.getRefundedGrossRub()).add(toRefund));
        if (remainingOf(escrow).compareTo(BigDecimal.ZERO) <= 0) {
            escrow.setStatus(nz(escrow.getSettledGrossRub()).compareTo(BigDecimal.ZERO) > 0 ? "settled" : "refunded");
            escrow.setRefundedAt(Instant.now());
        } else {
            escrow.setStatus("held");
        }
        dealEscrowRepository.save(escrow);
        log.info("Deal {} escrow refunded: {} RUB — {}", dealId, toRefund, reason);
        return true;
    }

    /**
     * Неоплаченная бронь (форма Best2Pay закрыта, назад, ошибка): снять сделку,
     * чтобы объявление снова можно было забронировать. Если ПЦ уже списал — активируем.
     */
    @Transactional
    public boolean cancelUnpaidPendingEscrow(Deal deal, String reason) {
        if (deal == null || !"rental".equals(deal.getDealType())) {
            return false;
        }
        if (!List.of("pending_escrow", "draft").contains(deal.getStatus())) {
            return false;
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(deal.getId()).orElse(null);
        if (escrow != null && ("held".equals(escrow.getStatus()) || "authorized".equals(escrow.getStatus())
                || "settled".equals(escrow.getStatus()))) {
            activateDealAfterEscrowHold(deal);
            return false;
        }
        String orderId = escrow != null ? escrow.getExternalPaymentId() : null;
        if (orderId != null && !orderId.isBlank()
                && escrowProperties.isPaygineProvider()
                && paygineKubyshkaClient.orderLooksPaid(orderId)) {
            Optional<PaygineKubyshkaClient.OrderInfo> live = paygineKubyshkaClient.fetchOrder(orderId);
            String st = live.map(PaygineKubyshkaClient.OrderInfo::state).orElse("");
            String stUp = st == null ? "" : st.trim().toUpperCase(java.util.Locale.ROOT);
            onHoldSucceeded(deal.getId(), orderId, stUp.contains("AUTHORIZ") ? "authorized" : "held");
            return false;
        }
        // Неоплаченный pending — не дергать Paygine refund, только снять бронь.
        if (escrow != null && !"refunded".equals(escrow.getStatus()) && !"settled".equals(escrow.getStatus())) {
            if ("pending_payment".equals(escrow.getStatus()) || "failed".equals(escrow.getStatus())) {
        escrow.setStatus("refunded");
        escrow.setRefundedAt(Instant.now());
        dealEscrowRepository.save(escrow);
            } else {
                abandonOpenEscrow(deal.getId(), reason != null ? reason : "Оплата не завершена");
            }
        }
        Deal latest = dealRepository.findById(deal.getId()).orElse(deal);
        if ("cancelled".equals(latest.getStatus()) || "completed".equals(latest.getStatus())
                || "active".equals(latest.getStatus())) {
            return "cancelled".equals(latest.getStatus());
        }
        latest.setStatus("cancelled");
        latest.setCompletedAt(Instant.now());
        dealRepository.save(latest);
        rentalListingAvailabilityService.reopenIfIdle(latest.getRentalListingId());
        log.info("Cancelled unpaid pending escrow deal {} ({})", latest.getId(), reason);
        return true;
    }

    /**
     * Закрыть открытый эскроу: сначала реальный возврат, если не вышло — пометить refunded,
     * чтобы вебхук не активировал уже отменённую сделку.
     */
    @Transactional
    public void abandonOpenEscrow(UUID dealId, String reason) {
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null) {
            return;
        }
        if ("refunded".equals(escrow.getStatus()) || "settled".equals(escrow.getStatus())) {
            return;
        }
        if (refundHeldEscrow(dealId, escrow.getAmountRub(), reason)) {
            return;
        }
        DealEscrow e = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (e == null || "refunded".equals(e.getStatus()) || "settled".equals(e.getStatus())) {
            return;
        }
        e.setStatus("refunded");
        e.setRefundedAt(Instant.now());
        dealEscrowRepository.save(e);
        log.warn("Deal {} escrow force-closed after refund fail ({})", dealId, reason);
    }

    @Transactional(readOnly = true)
    public Optional<DealEscrow> findByDealId(UUID dealId) {
        return dealEscrowRepository.findByDealId(dealId);
    }

    /**
     * @deprecated Legacy Wallet-холд отключён. Публикация заданий — только через Paygine Кубышку.
     */
    @Transactional
    public boolean holdFromWalletForTaskListing(UUID userId, BigDecimal amount, UUID taskListingId, String ledgerTitle) {
        log.warn("holdFromWalletForTaskListing refused (legacy Wallet disabled) listing={}", taskListingId);
        return false;
    }

    /**
     * @deprecated Legacy Wallet-разморозка отключена. Возврат — через Paygine SDReverse/settle.
     */
    @Transactional
    public void releaseTaskListingHold(UUID userId, UUID taskListingId, BigDecimal amount, String reason) {
        log.warn("releaseTaskListingHold no-op (legacy Wallet disabled) listing={} reason={}",
                taskListingId, reason);
    }

    /**
     * @deprecated Legacy Wallet-бронь аренды отключена. Бронь — только Paygine card rail.
     */
    @Transactional
    public boolean holdFromWalletForRentalBooking(Deal deal, UUID tenantId, UUID landlordId,
                                                  BigDecimal deposit, BigDecimal firstPeriod, BigDecimal delivery,
                                                  UUID rentalListingId, String title) {
        log.warn("holdFromWalletForRentalBooking refused (legacy Wallet disabled) deal={}",
                deal != null ? deal.getId() : null);
        return false;
    }

    /** Назначить исполнителя бенефициаром уже созданного Paygine-эскроу задания. */
    @Transactional
    public void assignTaskEscrowBeneficiary(UUID dealId, UUID executorId) {
        if (dealId == null || executorId == null) {
            return;
        }
        dealEscrowRepository.findByDealId(dealId).ifPresent(e -> {
            e.setBeneficiaryUserId(executorId);
            dealEscrowRepository.save(e);
        });
    }

    /**
     * Сделка по заданию: средства уже заморожены при публикации — только привязываем deal_escrow.
     */
    @Transactional
    public void attachWalletHeldEscrowToTaskDeal(UUID dealId, UUID customerId, UUID executorId,
                                                 UUID taskListingId, BigDecimal amount) {
        final BigDecimal escrowAmount = nz(amount).setScale(2, RoundingMode.HALF_UP);
        if (escrowAmount.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElseGet(() -> dealEscrowRepository.save(
                DealEscrow.builder()
                        .dealId(dealId)
                        .payerUserId(customerId)
                        .beneficiaryUserId(executorId)
                        .amountRub(escrowAmount)
                        .depositRub(BigDecimal.ZERO)
                        .rentOrTaskRub(escrowAmount)
                        .deliveryRub(BigDecimal.ZERO)
                        .status("held")
                        .heldAt(Instant.now())
                        .externalPaymentId("wallet-listing-" + taskListingId)
                        .providerId(escrowProvider().providerId())
                        .createdAt(Instant.now())
                        .build()));
        if (!"held".equals(escrow.getStatus()) && !"settled".equals(escrow.getStatus())) {
            escrow.setStatus("held");
            escrow.setHeldAt(Instant.now());
            if (escrow.getBeneficiaryUserId() == null) {
                escrow.setBeneficiaryUserId(executorId);
            }
            dealEscrowRepository.save(escrow);
        }
        if (escrow.getExternalDealId() == null) {
            syncNominalDealHold(dealId, executorId, escrowAmount, escrow);
        }
    }

    private DealEscrow registerHeldEscrowFromWallet(UUID dealId, UUID payerId, UUID beneficiaryUserId,
                                                    BigDecimal total, BigDecimal deposit, BigDecimal rentOrTask,
                                                    BigDecimal delivery) {
        final BigDecimal totalAmount = nz(total).setScale(2, RoundingMode.HALF_UP);
        return dealEscrowRepository.findByDealId(dealId).orElseGet(() -> dealEscrowRepository.save(
                DealEscrow.builder()
                        .dealId(dealId)
                        .payerUserId(payerId)
                        .beneficiaryUserId(beneficiaryUserId)
                        .amountRub(totalAmount)
                        .depositRub(nz(deposit).setScale(2, RoundingMode.HALF_UP))
                        .rentOrTaskRub(nz(rentOrTask).setScale(2, RoundingMode.HALF_UP))
                        .deliveryRub(nz(delivery).setScale(2, RoundingMode.HALF_UP))
                        .status("held")
                        .heldAt(Instant.now())
                        .externalPaymentId("wallet-freeze-" + dealId)
                        .providerId(escrowProvider().providerId())
                        .createdAt(Instant.now())
                        .build()));
    }

    private void registerNominalListingHold(UUID taskListingId, UUID payerId, BigDecimal amount) {
        if (!escrowAvailable()) {
            return;
        }
        Map<String, String> meta = new HashMap<>();
        meta.put("source", "wallet_listing_freeze");
        meta.put("payer_id", payerId.toString());
        sberNominalAccountClient.createDeal(taskListingId, null, null, amount, meta)
                .ifPresent(r -> log.info("Nominal listing hold {} -> {} ({} RUB)",
                        taskListingId, r.externalDealId(), amount));
    }

    private void syncNominalDealHold(UUID dealId, UUID beneficiaryUserId, BigDecimal amount, DealEscrow escrow) {
        if (!escrowAvailable()) {
            return;
        }
        String sberBenId = null;
        if (beneficiaryUserId != null) {
            sberBenId = beneficiaryService.sberBeneficiaryId(beneficiaryUserId).orElse(null);
        }
        Map<String, String> meta = new HashMap<>();
        meta.put("source", "wallet_freeze");
        sberNominalAccountClient.createDeal(dealId, beneficiaryUserId, sberBenId, amount, meta)
                .ifPresent(r -> {
                    escrow.setExternalDealId(r.externalDealId());
                    dealEscrowRepository.save(escrow);
                    log.info("Nominal deal hold {} -> {} ({} RUB)", dealId, r.externalDealId(), amount);
                });
    }

    @Transactional(readOnly = true)
    public boolean isEscrowHeld(UUID dealId) {
        return dealEscrowRepository.findByDealId(dealId)
                .map(e -> "held".equals(e.getStatus()) || "authorized".equals(e.getStatus()))
                .orElse(false);
    }

    /**
     * Частичная компенсация из холда (cancelSplit + payoutHeldNoCommission) возможна только когда
     * средства уже в Кубышке ({@code held} + live piggy &gt; 0). AUTHORIZED-only (деньги ещё на карте)
     * даёт только полный SDReverse без 50% — без изменения платёжной инфраструктуры.
     */
    @Transactional(readOnly = true)
    public boolean canDistributeCancelPenaltyFromHold(UUID dealId) {
        if (dealId == null) {
            return false;
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null || !"held".equalsIgnoreCase(normEscrowStatus(escrow.getStatus()))) {
            return false;
        }
        Optional<BigDecimal> live = livePiggyBalanceRub(dealId);
        return live.filter(v -> v.compareTo(new BigDecimal("0.01")) >= 0).isPresent();
    }

    @Transactional(readOnly = true)
    public Optional<String> escrowStatusOf(UUID dealId) {
        if (dealId == null) {
            return Optional.empty();
        }
        return dealEscrowRepository.findByDealId(dealId).map(e -> normEscrowStatus(e.getStatus()));
    }

    /** Статусы сделки, при которых archive/delete объявления запрещены. */
    public static final List<String> LISTING_ARCHIVE_BLOCKING_DEAL_STATUSES = List.of(
            "pending_escrow", "pending_payment", "guaranteed", "draft", "active",
            "pending_confirmation", "dispute", "return_requested");

    /** Статусы deal_escrow с незакрытым финансовым обязательством (факт кода). */
    public static final List<String> OPEN_ESCROW_STATUSES = List.of(
            "pending_payment", "authorized", "held");

    /**
     * Незакрытое финансовое обязательство по объявлению задания:
     * блокирующие статусы сделок и/или открытый deal_escrow / живой piggy / legacy wallet-listing hold.
     * Не инициирует finance close.
     */
    @Transactional(readOnly = true)
    public boolean taskListingHasOpenFinancialObligation(UUID taskListingId) {
        if (taskListingId == null) {
            return false;
        }
        for (Deal d : dealRepository.findByTaskListingId(taskListingId)) {
            if (d == null) {
                continue;
            }
            String st = d.getStatus() != null ? d.getStatus().trim() : "";
            if (LISTING_ARCHIVE_BLOCKING_DEAL_STATUSES.contains(st)) {
                return true;
            }
            if (dealHasOpenFinancialObligation(d.getId())) {
                return true;
            }
        }
        return dealEscrowRepository.findByExternalPaymentId("wallet-listing-" + taskListingId)
                .map(e -> OPEN_ESCROW_STATUSES.contains(normEscrowStatus(e.getStatus())))
                .orElse(false);
    }

    /**
     * Незакрытое финансовое обязательство по объявлению аренды.
     */
    @Transactional(readOnly = true)
    public boolean rentalListingHasOpenFinancialObligation(UUID rentalListingId) {
        if (rentalListingId == null) {
            return false;
        }
        for (Deal d : dealRepository.findByRentalListingId(rentalListingId)) {
            if (d == null) {
                continue;
            }
            String st = d.getStatus() != null ? d.getStatus().trim() : "";
            if (LISTING_ARCHIVE_BLOCKING_DEAL_STATUSES.contains(st)) {
                return true;
            }
            if (dealHasOpenFinancialObligation(d.getId())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Открытый escrow/piggy по сделке (в т.ч. cancelled с незакрытым холдом).
     */
    @Transactional(readOnly = true)
    public boolean dealHasOpenFinancialObligation(UUID dealId) {
        if (dealId == null) {
            return false;
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow != null) {
            String est = normEscrowStatus(escrow.getStatus());
            if (OPEN_ESCROW_STATUSES.contains(est)) {
                return true;
            }
            if (("settled".equals(est) || "refunded".equals(est) || "failed".equals(est))
                    && remainingOf(escrow).compareTo(BigDecimal.ZERO) > 0) {
                return true;
            }
        }
        Optional<BigDecimal> live = livePiggyBalanceRub(dealId);
        return live.filter(v -> v.compareTo(BigDecimal.ZERO) > 0).isPresent();
    }

    private static String normEscrowStatus(String status) {
        return status == null ? "" : status.trim().toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * Эскроу только в внутреннем балансе (публикация задания с freeze), без заказа Best2Pay.
     * Такие строки нельзя settle’ить через Paygine SDPayOut.
     */
    @Transactional(readOnly = true)
    public boolean isWalletLedgerEscrow(UUID dealId) {
        return dealEscrowRepository.findByDealId(dealId)
                .map(e -> {
                    String id = e.getExternalPaymentId();
                    if (id == null || id.isBlank()) {
                        return false;
                    }
                    String low = id.trim().toLowerCase(java.util.Locale.ROOT);
                    return low.startsWith("wallet-") || low.startsWith("sim-wallet");
                })
                .orElse(false);
    }

    /** Пометить wallet-эскроу разобранным после payExecutorFromTaskEscrow. */
    @Transactional
    public void markWalletEscrowSettled(UUID dealId, BigDecimal settledRub) {
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null || !isWalletLedgerEscrow(dealId)) {
            return;
        }
        BigDecimal amount = settledRub != null ? settledRub.setScale(2, RoundingMode.HALF_UP) : nz(escrow.getAmountRub());
        escrow.setSettledGrossRub(nz(escrow.getSettledGrossRub()).max(amount));
        escrow.setStatus("settled");
        if (escrow.getSettledAt() == null) {
            escrow.setSettledAt(Instant.now());
        }
        dealEscrowRepository.save(escrow);
    }

    /** Дожим Debit-холда периода перед выплатой / Complete. */
    @Transactional
    public boolean completeAuthorizedPeriodHold(UUID dealId) {
        EscrowPaymentProvider p = escrowProvider();
        if (!(p instanceof PaygineKubyshkaEscrowProvider paygine)) {
            return true;
        }
        return paygine.completeAuthorizedHold(dealId);
    }

    /**
     * Карточный Debit → деньги в Кубышку: SDComplete; на тесте после QA-sim — silent SDPayIn.
     * СБП / уже {@code held} — no-op. Нужно при старте задания и при подтверждении семейного поручения.
     */
    @Transactional
    public boolean materializeAuthorizedHoldToPiggy(UUID dealId) {
        if (dealId == null) {
            return true;
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null) {
            return true;
        }
        if (!"authorized".equalsIgnoreCase(escrow.getStatus())) {
            return true;
        }
        Optional<BigDecimal> liveBefore = livePiggyBalanceRub(dealId);
        if (liveBefore.isPresent() && liveBefore.get().compareTo(new BigDecimal("0.01")) > 0) {
            promoteAuthorizedIfPiggyFunded(dealId);
            return dealEscrowRepository.findByDealId(dealId)
                    .map(e -> "held".equalsIgnoreCase(e.getStatus()))
                    .orElse(false);
        }
        EscrowPaymentProvider p = escrowProvider();
        if (!(p instanceof PaygineKubyshkaEscrowProvider paygine)) {
            escrow.setStatus("held");
            if (escrow.getHeldAt() == null) {
                escrow.setHeldAt(Instant.now());
            }
            dealEscrowRepository.save(escrow);
            return true;
        }
        if (completeAuthorizedPeriodHold(dealId)) {
            return true;
        }
        // Прод: Complete обязателен. Тест sim* / Register-only HOLD_SIMULATE — материализуем Debit.
        String failWhy = paygine.lastFailReason();
        boolean simNeedsPayin = isSimulatedPaygineOrderId(escrow.getExternalPaymentId())
                || (failWhy != null && failWhy.contains("simulated_hold_needs_payin"));
        if (!simNeedsPayin) {
            log.warn("Paygine materialize: SDComplete failed deal {}", dealId);
            return false;
        }
        Deal deal = dealRepository.findById(dealId).orElse(null);
        UUID payer = escrow.getPayerUserId();
        if (payer == null && deal != null) {
            payer = deal.getTenantId() != null ? deal.getTenantId() : deal.getCustomerId();
        }
        if (payer == null) {
            log.warn("Paygine materialize: no payer deal {}", dealId);
            return false;
        }
        BigDecimal amount = remainingOf(escrow);
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            amount = nz(escrow.getAmountRub());
        }
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        synchronized (paygine.dealLock(dealId)) {
            escrow = dealEscrowRepository.findByDealId(dealId).orElse(escrow);
            if (!"authorized".equalsIgnoreCase(escrow.getStatus())) {
                return true;
            }
            Optional<PaygineKubyshkaEscrowProvider.PiggyChargeResult> charged =
                    paygine.chargeSavedCardToPiggyDetailed(dealId, payer, amount, "mat", null, null);
            if (charged.isEmpty() || !charged.get().paid()) {
                log.warn("Paygine materialize SDPayIn failed deal {} amount {}", dealId, amount);
                return false;
            }
            String orderId = charged.get().orderId();
            if (orderId != null && orderId.matches("\\d{5,}")) {
                String cur = escrow.getExternalPaymentId();
                if (cur == null || cur.isBlank() || cur.regionMatches(true, 0, "sim", 0, 3)) {
                    escrow.setExternalPaymentId(orderId);
                }
            }
            escrow.setStatus("held");
            if (escrow.getHeldAt() == null) {
                escrow.setHeldAt(Instant.now());
            }
            dealEscrowRepository.save(escrow);
            log.info("Paygine TEST materialize authorized→held deal {} order {} amount {}",
                    dealId, orderId, amount);
            return true;
        }
    }

    /** Остаток в эскроу: сумма − выплачено − возвращено. */
    @Transactional(readOnly = true)
    public BigDecimal escrowRemainingRub(UUID dealId) {
        return dealEscrowRepository.findByDealId(dealId).map(EscrowPaymentService::remainingOf).orElse(BigDecimal.ZERO);
    }

    @Transactional(readOnly = true)
    public BigDecimal settledGrossRub(UUID dealId) {
        return dealEscrowRepository.findByDealId(dealId)
                .map(e -> nz(e.getSettledGrossRub()))
                .orElse(BigDecimal.ZERO)
                .setScale(2, RoundingMode.HALF_UP);
    }

    @Transactional(readOnly = true)
    public Optional<BigDecimal> livePiggyBalanceRub(UUID dealId) {
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow != null && remainingOf(escrow).compareTo(BigDecimal.ZERO) <= 0
                && ("settled".equals(escrow.getStatus()) || "refunded".equals(escrow.getStatus()))) {
            return Optional.of(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        }
        EscrowPaymentProvider p = escrowProvider();
        if (p instanceof PaygineKubyshkaEscrowProvider paygine) {
            return paygine.piggyBalanceRub(dealId);
        }
        return Optional.empty();
    }

    public static final String PAYGINE_NO_PIGGY_MARK = "b2p-nopiggy";

    public boolean paygineSdRefMissing() {
        return paygineKubyshkaClient.lastErrorIsSdRefMissing();
    }

    public boolean isPaygineNoPiggyMarked(DealEscrow escrow) {
        String id = escrow == null ? null : escrow.getExternalSettlementId();
        return id != null && id.startsWith(PAYGINE_NO_PIGGY_MARK);
    }

    @Transactional
    public void markPaygineNoPiggy(DealEscrow escrow) {
        if (escrow == null || isPaygineNoPiggyMarked(escrow)) {
            return;
        }
        if (escrow.getExternalSettlementId() != null && !escrow.getExternalSettlementId().isBlank()) {
            return;
        }
        escrow.setExternalSettlementId(PAYGINE_NO_PIGGY_MARK);
        dealEscrowRepository.save(escrow);
    }

    /**
     * Списание залога + сбор за залог после осмотра (второй платёж в ту же Кубышку).
     * NOT_SUPPORTED: нельзя держать TX на deals через Register→Debit→Complete —
     * иначе savePendingOrder(REQUIRES_NEW) ждёт row-lock и Debit даже не стартует (кнопка крутится,
     * в B2P только REGISTERED). Короткие записи — через DepositChargeCommitter / repo.save.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    public Optional<Map<String, Object>> chargeDepositAtHandover(Deal deal) {
        if (deal == null || deal.getId() == null || deal.getTenantId() == null) {
            return Optional.empty();
        }
        BigDecimal deposit = nz(deal.getEscrowDepositRub()).setScale(2, RoundingMode.HALF_UP);
        if (deposit.compareTo(BigDecimal.ZERO) <= 0) {
            deal.setDepositMethod("none");
            deal.setDepositHoldStatus("none");
            deal.setDepositConfirmedAt(Instant.now());
            dealRepository.save(deal);
            return Optional.of(Map.of("confirmed", true, "charged", true));
        }
        String st = deal.getDepositHoldStatus() != null ? deal.getDepositHoldStatus().trim().toLowerCase() : "";
        if ("held".equals(st) || "captured".equals(st) || deal.getDepositConfirmedAt() != null) {
            return Optional.of(Map.of("confirmed", true, "charged", true, "already", true));
        }
        boolean cardRail = RentalCardPaymentService.RAIL_PAYGINE.equals(deal.getPaymentRail());
        BigDecimal holdFee = financeProperties.holdFeeOf(deposit);
        BigDecimal payerBase = deposit.add(holdFee);
        BigDecimal cover = PaygineFeeMath.lossCoverRub(holdFee, payerBase, new BigDecimal[]{deposit}, cardRail);
        BigDecimal charge = payerBase.add(cover).setScale(2, RoundingMode.HALF_UP);
        // Возврат после ACS / СБП QR (?deposit=done) или повтор кнопки: деньги уже в Кубышке.
        if (markDepositPaidIfPending(deal.getId())) {
            refreshDealFromDb(deal);
            captureDepositHoldFeeViaPurchase(deal, holdFee.add(cover));
            refreshDealFromDb(deal);
            return Optional.of(Map.of("confirmed", true, "charged", true, "synced_from_piggy", true));
        }
        // Есть незакрытый order — сначала resume ACS / проверка оплаты, не плодим второе списание.
        String pendingOrder = deal.getDepositHoldPaymentId();
        if (pendingOrder != null && !pendingOrder.isBlank()) {
            if (paygineKubyshkaClient.isConfigured()
                    && paygineKubyshkaClient.orderLooksPaid(pendingOrder)) {
                DealEscrow escrowRow = dealEscrowRepository.findByDealId(deal.getId()).orElse(null);
                boolean simulated = escrowRow != null
                        && "authorized".equalsIgnoreCase(escrowRow.getStatus())
                        && isSimulatedPaygineOrderId(escrowRow.getExternalPaymentId());
                boolean sbpRail = RentalCardPaymentService.isPaygineSbp(deal.getPaymentRail());
                // Карта Debit: SDComplete. СБП (SDPayInSBP/QRLink) уже COMPLETED — Complete не нужен.
                BigDecimal completeAmt = deposit;
                BigDecimal periodPartSync = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
                if (simulated && escrowRow != null) {
                    periodPartSync = nz(escrowRow.getAmountRub());
                    completeAmt = periodPartSync.add(deposit);
                }
                if (!sbpRail) {
                    paygineKubyshkaClient.complete(pendingOrder, deal.getId().toString(), completeAmt);
                }
                depositChargeCommitter.commitCharged(
                        deal.getId(), deposit, deposit, periodPartSync, simulated, pendingOrder);
                refreshDealFromDb(deal);
                if (!simulated && !sbpRail) {
                    completeAuthorizedPeriodHold(deal.getId());
                }
                captureDepositHoldFeeViaPurchase(deal, holdFee.add(cover));
                return Optional.of(Map.of("confirmed", true, "charged", true, "synced_from_order", true));
            }
            // СБП: не ACS карты — отдаём страницу того же order (без QRLink на каждый poll).
            if (RentalCardPaymentService.isPaygineSbp(deal.getPaymentRail())) {
                String sbpUrl = paygineKubyshkaClient.payInSbpRedirectUrl(
                        pendingOrder, deal.getId().toString(), null, null, null,
                        escrowProperties.paygineApiUrl(), "sha256");
                Map<String, Object> wait = new HashMap<>();
                wait.put("confirmed", false);
                wait.put("charged", false);
                wait.put("pending_order", pendingOrder);
                wait.put("amount_rub", deposit.toPlainString());
                wait.put("deposit_rub", deposit.toPlainString());
                wait.put("error", "paygine_sbp_pending");
                wait.put("message", "Оплатите залог по СБП и нажмите «Я оплатил».");
                if (sbpUrl != null && !sbpUrl.isBlank()) {
                    wait.put("confirmation_url", sbpUrl);
                    wait.put("sbp_page_url", sbpUrl);
                }
                return Optional.of(wait);
            }
            Optional<Map<String, Object>> resumed = resumePendingCardDepositAcs(deal, pendingOrder, deposit);
            if (resumed.isPresent()) {
                if (Boolean.TRUE.equals(resumed.get().get("charged"))) {
                    DealEscrow escrowRow = dealEscrowRepository.findByDealId(deal.getId()).orElse(null);
                    boolean simulated = escrowRow != null
                            && "authorized".equalsIgnoreCase(escrowRow.getStatus())
                            && isSimulatedPaygineOrderId(escrowRow.getExternalPaymentId());
                    if (escrowRow != null) {
                        if (simulated) {
                            escrowRow.setAmountRub(nz(escrowRow.getAmountRub()).add(deposit));
                            escrowRow.setStatus("held");
                            if (escrowRow.getHeldAt() == null) {
                                escrowRow.setHeldAt(Instant.now());
                            }
                        } else {
                            escrowRow.setAmountRub(nz(escrowRow.getAmountRub()).add(deposit));
                        }
                        escrowRow.setDepositRub(deposit);
                        dealEscrowRepository.save(escrowRow);
                    }
                    markDepositCharged(deal, deposit);
                    if (!simulated) {
                        completeAuthorizedPeriodHold(deal.getId());
                    }
                    captureDepositHoldFeeViaPurchase(deal, holdFee.add(cover));
                    return Optional.of(Map.of("confirmed", true, "charged", true, "resumed_silent", true));
                }
                return resumed;
            }
            Optional<PaygineKubyshkaClient.OrderInfo> live =
                    paygineKubyshkaClient.isConfigured()
                            ? paygineKubyshkaClient.fetchOrder(pendingOrder) : Optional.empty();
            String liveState = live.map(PaygineKubyshkaClient.OrderInfo::state).orElse("");
            String stUp = liveState == null ? "" : liveState.trim().toUpperCase(java.util.Locale.ROOT);
            boolean orderDead = live.isEmpty()
                    || stUp.contains("EXPIRED") || stUp.contains("REJECT") || stUp.contains("DECLIN")
                    || stUp.contains("CANCELED") || stUp.contains("CANCELLED") || stUp.contains("ERROR");
            // REGISTERED после silent Debit HTML — обычно resume того же order.
            // 109 / «неверная подпись» / явный fail холда: order уже «отравлен» повторными Debit —
            // разрешаем новый Register+Debit в этом же confirm (иначе UI залипает на 109).
            if (!orderDead) {
                String why = escrowProvider() instanceof PaygineKubyshkaEscrowProvider p
                        && p.lastFailReason() != null && !p.lastFailReason().isBlank()
                        ? p.lastFailReason()
                        : (paygineKubyshkaClient.lastError() != null && !paygineKubyshkaClient.lastError().isBlank()
                        ? paygineKubyshkaClient.lastError()
                        : "Тихий SDPayIn по привязанной карте не подтвердил оплату (заказ ещё REGISTERED).");
                String whyLow = why == null ? "" : why.toLowerCase(java.util.Locale.ROOT);
                boolean reopenFresh = "109".equals(paygineKubyshkaClient.lastErrorCode())
                        || whyLow.contains("цифров")
                        || whyLow.contains("неверная")
                        || why.contains("не подтвердил холд")
                        || why.contains("не удалось захолдировать");
                if (!reopenFresh) {
                    log.warn("Paygine deposit keep pending order {} deal {} state={} — no second Register: {}",
                            pendingOrder, deal.getId(), liveState, why);
                    Map<String, Object> wait = new HashMap<>();
                    wait.put("confirmed", false);
                    wait.put("charged", false);
                    wait.put("pending_order", pendingOrder);
                    wait.put("amount_rub", deposit.toPlainString());
                    wait.put("error", "paygine_payin_registered");
                    wait.put("message", why);
                    return Optional.of(wait);
                }
                log.warn("Paygine deposit pending order {} deal {} state={} — new Register after silent fail: {}",
                        pendingOrder, deal.getId(), liveState, why);
            }
            log.warn("Paygine deposit pending order {} state={}, new Register+Debit allowed deal {}",
                    pendingOrder, liveState, deal.getId());
            deal.setDepositHoldPaymentId(null);
            dealRepository.save(deal);
        }
        deal.setDepositMethod("platform");
        deal.setHoldFeeRub(holdFee.add(cover).setScale(2, RoundingMode.HALF_UP));
        deal.setDepositHoldFeeStatus("pending");
        dealRepository.save(deal);

        // Карта: order залога = только deposit (полный SDReverse как у Анны).
        // Сбор за залог — отдельный добор + SDPurchase (P2P), не в сумму залогового order.
        if (cardRail) {
            Optional<Map<String, Object>> card = chargeCardDepositAtHandover(deal, deposit, deposit);
            if (card.isPresent() && Boolean.TRUE.equals(card.get().get("charged"))) {
                captureDepositHoldFeeViaPurchase(deal, holdFee.add(cover));
                refreshDealFromDb(deal);
                card.get().put("hold_fee_rub", nz(deal.getHoldFeeRub()).toPlainString());
            }
            return card;
        }
        // СБП: форма/редирект через createHold(purpose=deposit) — только сумма залога.
        EscrowPaymentProvider provider = escrowProvider();
        if (!(provider instanceof PaygineKubyshkaEscrowProvider paygine) || !paygine.isConfigured()) {
            return Optional.empty();
        }
        String returnUrl = frontendUrl.replaceAll("/$", "")
                + "/app/rentals/active/" + deal.getId() + "?deposit=done";
        Map<String, String> meta = new HashMap<>();
        meta.put("deal_id", deal.getId().toString());
        meta.put("pay_method", "sbp");
        meta.put("purpose", "deposit");
        Optional<EscrowPaymentProvider.HoldResult> hold = paygine.createHold(
                deal.getId(), deal.getTenantId(), deposit, returnUrl,
                "Залог NADOO", meta);
        if (hold.isEmpty()) {
            return Optional.empty();
        }
        if (hold.get().externalPaymentId() != null) {
            deal.setDepositHoldPaymentId(hold.get().externalPaymentId());
            dealRepository.save(deal);
        }
        Map<String, Object> out = new HashMap<>();
        out.put("confirmed", false);
        out.put("charged", false);
        out.put("amount_rub", deposit.toPlainString());
        out.put("deposit_rub", deposit.toPlainString());
        out.put("hold_fee_rub", deal.getHoldFeeRub().toPlainString());
        if (hold.get().confirmationUrl() != null) {
            out.put("confirmation_url", hold.get().confirmationUrl());
        }
        if (hold.get().hasAutoPost()) {
            Map<String, Object> auto = new HashMap<>();
            auto.put("action", hold.get().autoPostAction());
            auto.put("fields", hold.get().autoPostFields());
            out.put("paygine_auto_post", auto);
        }
        if ("held".equalsIgnoreCase(hold.get().status())) {
            DealEscrow escrow = dealEscrowRepository.findByDealId(deal.getId()).orElse(null);
            if (escrow != null) {
                escrow.setAmountRub(nz(escrow.getAmountRub()).add(deposit));
                escrow.setDepositRub(deposit);
                dealEscrowRepository.save(escrow);
            }
            markDepositCharged(deal, deposit);
            completeAuthorizedPeriodHold(deal.getId());
            captureDepositHoldFeeViaPurchase(deal, holdFee.add(cover));
            out.put("confirmed", true);
            out.put("charged", true);
        }
        return Optional.of(out);
    }

    /** Webhook / повторный poll: залог уже в копилке. */
    @Transactional
    public boolean markDepositPaidIfPending(UUID dealId) {
        Deal deal = dealRepository.findById(dealId).orElse(null);
        if (deal == null || deal.getDepositConfirmedAt() != null) {
            return deal != null && deal.getDepositConfirmedAt() != null;
        }
        String st = deal.getDepositHoldStatus() != null ? deal.getDepositHoldStatus().trim().toLowerCase() : "";
        if ("held".equals(st) || "captured".equals(st) || "cash_acked".equals(st)) {
            return true;
        }
        if (!"platform".equalsIgnoreCase(nzStr(deal.getDepositMethod()))
                && !"pending".equalsIgnoreCase(nzStr(deal.getDepositMethod()))) {
            return false;
        }
        // Деньги могли уже лежать в Кубышке (ACS / повтор кнопки), даже если order id ещё не записан.
        Optional<BigDecimal> live = livePiggyBalanceRub(dealId);
        BigDecimal depositNeed = nz(deal.getEscrowDepositRub());
        BigDecimal period = nz(deal.getTotalAmountRub());
        if (live.isPresent() && live.get().compareTo(period.add(depositNeed).multiply(new BigDecimal("0.85"))) >= 0) {
            DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
            boolean simulated = escrow != null
                    && "authorized".equalsIgnoreCase(escrow.getStatus())
                    && isSimulatedPaygineOrderId(escrow.getExternalPaymentId());
            if (escrow != null) {
                if (simulated || nz(escrow.getDepositRub()).compareTo(BigDecimal.ZERO) <= 0) {
                    // После browser Debit залога: amount = max(ledger, live).
                    BigDecimal target = live.get().max(nz(escrow.getAmountRub()).add(
                            nz(escrow.getDepositRub()).compareTo(BigDecimal.ZERO) <= 0
                                    ? depositNeed : BigDecimal.ZERO));
                    escrow.setAmountRub(target);
                    escrow.setDepositRub(nz(deal.getEscrowDepositRub()));
                    escrow.setStatus("held");
                    if (escrow.getHeldAt() == null) {
                        escrow.setHeldAt(Instant.now());
                    }
                    dealEscrowRepository.save(escrow);
                }
            }
            markDepositCharged(deal, depositNeed);
            if (!simulated) {
                completeAuthorizedPeriodHold(dealId);
            }
            return true;
        }
        return false;
    }

    /**
     * Осмотр: залог в Кубышку = Debit→Complete на сумму deposit (без сборов).
     * Сбор за залог — {@link #captureDepositHoldFeeViaPurchase} отдельно.
     */
    private Optional<Map<String, Object>> chargeCardDepositAtHandover(Deal deal, BigDecimal deposit,
                                                                      BigDecimal depositCharge) {
        EscrowPaymentProvider provider = escrowProvider();
        if (!(provider instanceof PaygineKubyshkaEscrowProvider paygine) || !paygine.isConfigured()) {
            return Optional.empty();
        }
        // Один поток на сделку: повтор кнопки во время длинного PayIn не стартует второе списание.
        synchronized (paygine.dealLock(deal.getId())) {
            return chargeCardDepositAtHandoverLocked(deal, deposit, depositCharge, paygine);
        }
    }

    private Optional<Map<String, Object>> chargeCardDepositAtHandoverLocked(
            Deal deal, BigDecimal deposit, BigDecimal depositCharge,
            PaygineKubyshkaEscrowProvider paygine) {
        // После REQUIRES_NEW pending/held — не перезаписывать устаревшей managed-сущностью.
        refreshDealFromDb(deal);
        if (deal.getDepositConfirmedAt() != null) {
            String st = deal.getDepositHoldStatus() != null
                    ? deal.getDepositHoldStatus().trim().toLowerCase() : "";
            if ("held".equals(st) || "captured".equals(st)) {
                return Optional.of(Map.of("confirmed", true, "charged", true, "already", true));
            }
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(deal.getId()).orElse(null);
        // sim*-ордера или Register-only HOLD_SIMULATE (живой id без Debit) — без SDComplete.
        boolean simulatedHold = escrow != null
                && "authorized".equalsIgnoreCase(escrow.getStatus())
                && isSimulatedPaygineOrderId(escrow.getExternalPaymentId());
        BigDecimal periodPart = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        if (simulatedHold) {
            periodPart = nz(escrow.getAmountRub()).setScale(2, RoundingMode.HALF_UP);
        } else if (escrow != null && "authorized".equalsIgnoreCase(escrow.getStatus())) {
            if (!completeAuthorizedPeriodHold(deal.getId())) {
                String why = paygine.lastFailReason();
                if (why != null && why.contains("simulated_hold_needs_payin")) {
                    simulatedHold = true;
                    periodPart = nz(escrow.getAmountRub()).setScale(2, RoundingMode.HALF_UP);
                    log.warn("Deal {} deposit: Register-only sim hold → materialize period+deposit Debit",
                            deal.getId());
                } else {
                    return Optional.empty();
                }
            } else {
                escrow = dealEscrowRepository.findByDealId(deal.getId()).orElse(escrow);
            }
        }
        // В order залога только deposit (+ period на sim-холде). Сборы — не сюда.
        BigDecimal depositOnly = nz(deposit).setScale(2, RoundingMode.HALF_UP);
        BigDecimal payIn = periodPart.add(depositOnly).setScale(2, RoundingMode.HALF_UP);
        String returnUrl = frontendUrl.replaceAll("/$", "")
                + "/app/rentals/active/" + deal.getId() + "?deposit=done";
        String failUrl = frontendUrl.replaceAll("/$", "")
                + "/app/rentals/active/" + deal.getId() + "?deposit=fail";
        String suffix = simulatedHold ? "arr" : "dep";
        // Order id сразу в отдельной tx — если HTTP оборвётся, повтор кнопки подхватит оплату.
        Optional<PaygineKubyshkaEscrowProvider.PiggyChargeResult> charged = paygine.chargeSavedCardToPiggyDetailed(
                deal.getId(), deal.getTenantId(), payIn, suffix, returnUrl, failUrl,
                orderId -> {
                    depositChargeCommitter.savePendingOrder(deal.getId(), orderId);
                    refreshDealFromDb(deal);
                });
        if (charged.isEmpty()) {
            // Не затираем pending order: могли успеть оплатить в Б2П до таймаута ответа.
            refreshDealFromDb(deal);
            String pending = deal.getDepositHoldPaymentId();
            if (pending != null && !pending.isBlank()
                    && paygineKubyshkaClient.isConfigured()
                    && paygineKubyshkaClient.orderLooksPaid(pending)) {
                depositChargeCommitter.commitCharged(deal.getId(), depositOnly, depositOnly, periodPart,
                        simulatedHold, pending);
                refreshDealFromDb(deal);
                Map<String, Object> synced = new HashMap<>();
                synced.put("confirmed", true);
                synced.put("charged", true);
                synced.put("synced_after_empty", true);
                synced.put("amount_rub", payIn.toPlainString());
                return Optional.of(synced);
            }
            if (markDepositPaidIfPending(deal.getId())) {
                refreshDealFromDb(deal);
                return Optional.of(Map.of("confirmed", true, "charged", true, "synced_from_piggy", true));
            }
            // Pending order уже в БД через REQUIRES_NEW — подтянуть, чтобы outer flush не затёр.
            refreshDealFromDb(deal);
            Map<String, Object> fail = new HashMap<>();
            fail.put("confirmed", false);
            fail.put("charged", false);
            String why = paygine.lastFailReason() != null && !paygine.lastFailReason().isBlank()
                    ? paygine.lastFailReason()
                    : (paygineKubyshkaClient.lastError() != null && !paygineKubyshkaClient.lastError().isBlank()
                    ? paygineKubyshkaClient.lastError()
                    : "Тихий Debit→Complete по привязанной карте не прошёл. Проверьте карту и ответ ПЦ.");
            if (why.contains("insufficient_funds") || paygineKubyshkaClient.looksLikeInsufficientFunds()) {
                deal.setDepositHoldStatus("card_insufficient");
                dealRepository.save(deal);
                fail.put("error", "insufficient_funds");
                fail.put("cash_offer", true);
                fail.put("message",
                        "На карте недостаточно средств для залога. Передайте залог наличными — арендодатель подтвердит получение.");
            } else {
                fail.put("error", "paygine_payin_failed");
                fail.put("message", why);
            }
            if (pending != null && !pending.isBlank()) {
                fail.put("pending_order", pending);
            }
            return Optional.of(fail);
        }
        PaygineKubyshkaEscrowProvider.PiggyChargeResult r = charged.get();
        if (r.paid()) {
            try {
                // Отдельный commit: статус «held» не откатится, если внешний запрос оборвётся.
                depositChargeCommitter.commitCharged(deal.getId(), depositOnly, depositOnly, periodPart,
                        simulatedHold, r.orderId());
            } catch (RuntimeException ex) {
                log.error("Deal {} deposit commitCharged failed after B2P paid order {}: {}",
                        deal.getId(), r.orderId(), ex.getMessage(), ex);
                // Повторная попытка зафиксировать — деньги уже в B2P.
                try {
                    depositChargeCommitter.commitCharged(deal.getId(), depositOnly, depositOnly, periodPart,
                            simulatedHold, r.orderId());
                } catch (RuntimeException ex2) {
                    log.error("Deal {} deposit commitCharged retry failed: {}", deal.getId(), ex2.getMessage());
                }
            }
            refreshDealFromDb(deal);
            Map<String, Object> ok = new HashMap<>();
            ok.put("confirmed", true);
            ok.put("charged", true);
            ok.put("amount_rub", payIn.toPlainString());
            ok.put("deposit_rub", depositOnly.toPlainString());
            ok.put("hold_fee_rub", deal.getHoldFeeRub() != null
                    ? deal.getHoldFeeRub().toPlainString() : "");
            ok.put("period_materialized_rub", periodPart.toPlainString());
            return Optional.of(ok);
        }
        // Bound-card: залог только silent Debit→Complete. Browser CVV/URL не отдаём —
        // фронт ошибочно воспринимал это как «нужно перепривязать карту».
        refreshDealFromDb(deal);
        if (r.needsBrowser()) {
            Map<String, Object> fail = new HashMap<>();
            fail.put("confirmed", false);
            fail.put("charged", false);
            fail.put("error", "deposit_acs");
            fail.put("bound_card_acs", true);
            fail.put("amount_rub", payIn.toPlainString());
            fail.put("confirmation_url", r.confirmationUrl());
            fail.put("message",
                    "Банк просит подтвердить списание залога с привязанной карты. После подтверждения вернём вас в бронь.");
            if (r.orderId() != null && !r.orderId().isBlank()) {
                fail.put("pending_order", r.orderId());
            }
            return Optional.of(fail);
        }
        return Optional.empty();
    }

    /**
     * После DepositChargeCommitter (REQUIRES_NEW) 1-level cache иначе перезапишет held/pending
     * null-ами при commit внешней @Transactional.
     */
    private void refreshDealFromDb(Deal deal) {
        if (deal == null || deal.getId() == null || entityManager == null) {
            return;
        }
        try {
            if (entityManager.contains(deal)) {
                entityManager.refresh(deal);
            } else {
                Deal fresh = dealRepository.findById(deal.getId()).orElse(null);
                if (fresh != null) {
                    deal.setDepositHoldPaymentId(fresh.getDepositHoldPaymentId());
                    deal.setDepositHoldStatus(fresh.getDepositHoldStatus());
                    deal.setDepositConfirmedAt(fresh.getDepositConfirmedAt());
                    deal.setDepositMethod(fresh.getDepositMethod());
                    deal.setDepositHoldFeeStatus(fresh.getDepositHoldFeeStatus());
                    deal.setHoldFeeRub(fresh.getHoldFeeRub());
                }
            }
            dealEscrowRepository.findByDealId(deal.getId()).ifPresent(escrow -> {
                if (entityManager.contains(escrow)) {
                    try {
                        entityManager.refresh(escrow);
                    } catch (RuntimeException ignored) {
                        /* detach ok */
                    }
                }
            });
        } catch (RuntimeException ex) {
            log.warn("Deal {} refresh after deposit commit failed: {}", deal.getId(), ex.getMessage());
        }
    }

    /**
     * Повтор кнопки залога: тот же Register-order ещё не оплачен — отдать ACS auto-post снова.
     */
    private Optional<Map<String, Object>> resumePendingCardDepositAcs(Deal deal, String orderId,
                                                                      BigDecimal charge) {
        EscrowPaymentProvider provider = escrowProvider();
        if (!(provider instanceof PaygineKubyshkaEscrowProvider paygine) || !paygine.isConfigured()) {
            return Optional.empty();
        }
        Optional<PaygineKubyshkaEscrowProvider.PiggyChargeResult> again =
                paygine.buildBrowserPayInForExistingOrder(deal.getId(), deal.getTenantId(), orderId);
        if (again.isEmpty()) {
            return Optional.empty();
        }
        PaygineKubyshkaEscrowProvider.PiggyChargeResult r = again.get();
        if (r.paid()) {
            Map<String, Object> ok = new HashMap<>();
            ok.put("confirmed", true);
            ok.put("charged", true);
            ok.put("pending_order", orderId);
            ok.put("amount_rub", charge.toPlainString());
            return Optional.of(ok);
        }
        if (r.needsBrowser()) {
            Map<String, Object> out = new HashMap<>();
            out.put("confirmed", false);
            out.put("charged", false);
            out.put("pending_order", orderId);
            out.put("amount_rub", charge.toPlainString());
            if (r.confirmationUrl() != null && !r.confirmationUrl().isBlank()) {
                out.put("confirmation_url", r.confirmationUrl());
            }
            if (r.autoPostAction() != null && !r.autoPostAction().isBlank()
                    && r.autoPostFields() != null && !r.autoPostFields().isEmpty()) {
                Map<String, Object> auto = new HashMap<>();
                auto.put("action", r.autoPostAction());
                auto.put("fields", r.autoPostFields());
                out.put("paygine_auto_post", auto);
            }
            return Optional.of(out);
        }
        return Optional.empty();
    }

    private void applyArrivalPiggyCredit(Deal deal, DealEscrow escrow, BigDecimal deposit,
                                         BigDecimal depositCharge, BigDecimal periodPart,
                                         boolean simulatedHold) {
        applyArrivalPiggyCredit(deal, escrow, deposit, depositCharge, periodPart, simulatedHold, null);
    }

    private void applyArrivalPiggyCredit(Deal deal, DealEscrow escrow, BigDecimal deposit,
                                         BigDecimal depositCharge, BigDecimal periodPart,
                                         boolean simulatedHold, String paidOrderId) {
        if (escrow == null) {
            escrow = dealEscrowRepository.findByDealId(deal.getId()).orElse(null);
        }
        if (escrow != null) {
            if (simulatedHold) {
                // periodPart уже в amountRub; добавляем только залог+сбор.
                escrow.setAmountRub(nz(escrow.getAmountRub()).add(depositCharge));
                escrow.setStatus("held");
                if (escrow.getHeldAt() == null) {
                    escrow.setHeldAt(Instant.now());
                }
            } else {
                escrow.setAmountRub(nz(escrow.getAmountRub()).add(depositCharge));
                if (!"held".equals(escrow.getStatus())) {
                    escrow.setStatus("held");
                }
            }
            escrow.setDepositRub(deposit);
            // Anna SDReverse: подменить sim/пустой escrow order на живой PayIn залога.
            String cur = escrow.getExternalPaymentId();
            boolean curBad = cur == null || cur.isBlank()
                    || cur.regionMatches(true, 0, "sim", 0, 3);
            if (paidOrderId != null && paidOrderId.matches("\\d{5,}") && curBad) {
                escrow.setExternalPaymentId(paidOrderId);
                log.info("Deal {} escrow order id → {} (arrival PayIn for SDReverse)",
                        deal.getId(), paidOrderId);
            }
            dealEscrowRepository.save(escrow);
        }
        markDepositCharged(deal, depositCharge);
        log.info("Deal {} arrival piggy credit period={} depositCharge={} simulatedHold={}",
                deal.getId(), periodPart, depositCharge, simulatedHold);
    }

    private void markDepositCharged(Deal deal, BigDecimal charge) {
        deal.setDepositHoldStatus("held");
        deal.setDepositConfirmedAt(Instant.now());
        // Сбор за залог — отдельный SDPurchase; не помечаем succeeded здесь.
        if (deal.getDepositHoldFeeStatus() == null || deal.getDepositHoldFeeStatus().isBlank()) {
            deal.setDepositHoldFeeStatus("pending");
        }
        deal.setDepositMethod("platform");
        dealRepository.save(deal);
        DealEscrow escrow = dealEscrowRepository.findByDealId(deal.getId()).orElse(null);
        if (escrow != null) {
            escrow.setDepositRub(nz(deal.getEscrowDepositRub()));
            dealEscrowRepository.save(escrow);
        }
        log.info("Deal {} deposit charged {} RUB", deal.getId(), charge);
    }

    /**
     * Сбор за залог (+ lossCover): отдельный добор в копилку, затем SDPurchase на ИП.
     * Карта — Debit→Complete; СБП — SDPayInSBP/QRLink (+ SBPTestCase на тесте).
     * Не смешиваем с order залога — иначе partial Reverse и 217/296.
     */
    private void captureDepositHoldFeeViaPurchase(Deal deal, BigDecimal feeRub) {
        if (deal == null || deal.getId() == null || deal.getTenantId() == null) {
            return;
        }
        BigDecimal fee = nz(feeRub).setScale(2, RoundingMode.HALF_UP);
        if (fee.compareTo(BigDecimal.ZERO) <= 0) {
            deal.setDepositHoldFeeStatus("none");
            dealRepository.save(deal);
            return;
        }
        if ("succeeded".equalsIgnoreCase(nzStr(deal.getDepositHoldFeeStatus()))) {
            return;
        }
        EscrowPaymentProvider provider = escrowProvider();
        if (!(provider instanceof PaygineKubyshkaEscrowProvider paygine) || !paygine.isConfigured()) {
            return;
        }
        boolean sbpRail = RentalCardPaymentService.isPaygineSbp(deal.getPaymentRail());
        boolean topped;
        if (sbpRail) {
            topped = paygine.chargeSbpToPiggy(deal.getId(), deal.getTenantId(), fee, "hfee");
            if (!topped) {
                // Запасной путь: карта из ЛК, если арендатор привязал и карту.
                topped = paygine.chargeSavedCardToPiggy(deal.getId(), deal.getTenantId(), fee, "hfee");
            }
        } else {
            topped = paygine.chargeSavedCardToPiggy(deal.getId(), deal.getTenantId(), fee, "hfee");
        }
        if (!topped) {
            log.warn("Deal {} hold-fee top-up failed rail={} ({}): {}",
                    deal.getId(), deal.getPaymentRail(), fee, paygine.lastFailReason());
            deal.setDepositHoldFeeStatus("pending");
            dealRepository.save(deal);
            return;
        }
        boolean purchased = paygine.capturePlatformFeeExact(deal.getId(), fee, "hfee");
        if (purchased) {
            deal.setDepositHoldFeeStatus("succeeded");
            deal.setHoldFeeRub(fee);
            dealRepository.save(deal);
            log.info("Deal {} hold-fee SDPurchase ok {} RUB", deal.getId(), fee);
        } else {
            log.warn("Deal {} hold-fee top-up ok but SDPurchase failed ({}): {}",
                    deal.getId(), fee, paygine.lastFailReason());
            deal.setDepositHoldFeeStatus("pending");
            dealRepository.save(deal);
        }
    }

    /** Сброс незавершённого PayIn залога (ACS fail / ?deposit=fail), чтобы арендатор мог повторить. */
    @Transactional
    public void abortPendingDepositCharge(UUID dealId) {
        Deal deal = dealRepository.findById(dealId).orElse(null);
        if (deal == null || deal.getDepositConfirmedAt() != null) {
            return;
        }
        String st = deal.getDepositHoldStatus() != null ? deal.getDepositHoldStatus().trim().toLowerCase() : "";
        if ("held".equals(st) || "captured".equals(st) || "cash_acked".equals(st)) {
            return;
        }
        if (deal.getDepositHoldPaymentId() != null) {
            log.info("Deal {} abort pending deposit order {}", dealId, deal.getDepositHoldPaymentId());
            deal.setDepositHoldPaymentId(null);
            deal.setDepositHoldFeeStatus("pending");
            dealRepository.save(deal);
        }
    }

    private static String nzStr(String s) {
        return s != null ? s.trim() : "";
    }

    @Transactional
    public boolean topUpPayginePiggyFromSavedCard(UUID dealId, UUID payerUserId, BigDecimal amountRub,
                                                 String referenceSuffix) {
        EscrowPaymentProvider p = escrowProvider();
        if (!(p instanceof PaygineKubyshkaEscrowProvider paygine)) {
            return false;
        }
        Deal deal = dealRepository.findById(dealId).orElse(null);
        boolean ok;
        if (deal != null && RentalCardPaymentService.isPaygineSbp(deal.getPaymentRail())) {
            ok = paygine.chargeSbpToPiggy(dealId, payerUserId, amountRub, referenceSuffix)
                    || paygine.chargeSavedCardToPiggy(dealId, payerUserId, amountRub, referenceSuffix);
        } else {
            ok = paygine.chargeSavedCardToPiggy(dealId, payerUserId, amountRub, referenceSuffix);
        }
        if (!ok) {
            return false;
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow != null && amountRub != null && amountRub.compareTo(BigDecimal.ZERO) > 0) {
            escrow.setAmountRub(nz(escrow.getAmountRub()).add(amountRub.setScale(2, RoundingMode.HALF_UP)));
            if (!"held".equals(escrow.getStatus())) {
                escrow.setStatus("held");
            }
            dealEscrowRepository.save(escrow);
        }
        return true;
    }

    /**
     * Перед догоном Кубышки: снять backoff и вернуть held, если в копилке ещё есть деньги,
     * а статус ошибочно refunded/settled.
     */
    @Transactional
    public void preparePaygineSplit(UUID dealId, boolean urgent) {
        EscrowPaymentProvider p = escrowProvider();
        if (!(p instanceof PaygineKubyshkaEscrowProvider paygine)) {
            return;
        }
        if (urgent) {
            paygine.clearSplitBackoff(dealId);
        }
        promoteAuthorizedIfPiggyFunded(dealId);
        paygine.reopenHeldIfPiggyHasFunds(dealId);
    }

    /**
     * После QA-имитации Debit + реального SDPayIn на осмотре escrow часто остаётся
     * {@code authorized}+sim, а деньги уже в Кубышке. Админский возврат обязан идти через
     * SDReverse/PayOut по живому order, а не через fake simulate-release.
     */
    @Transactional
    public void promoteAuthorizedIfPiggyFunded(UUID dealId) {
        if (dealId == null) {
            return;
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null) {
            return;
        }
        Deal deal = dealRepository.findById(dealId).orElse(null);
        String depositOid = deal != null ? deal.getDepositHoldPaymentId() : null;
        boolean depositLive = depositOid != null && depositOid.matches("\\d{5,}");
        String cur = escrow.getExternalPaymentId();
        boolean curBad = cur == null || cur.isBlank() || cur.regionMatches(true, 0, "sim", 0, 3);
        if (depositLive && curBad) {
            escrow.setExternalPaymentId(depositOid);
            log.info("Deal {} escrow order id ← deposit PayIn {} (admin/refund sync)", dealId, depositOid);
        }
        Optional<BigDecimal> live = livePiggyBalanceRub(dealId);
        boolean piggyHas = live.isPresent() && live.get().compareTo(BigDecimal.ZERO) > 0;
        if ("authorized".equalsIgnoreCase(escrow.getStatus()) && (piggyHas || depositLive)) {
            escrow.setStatus("held");
            if (escrow.getHeldAt() == null) {
                escrow.setHeldAt(Instant.now());
            }
            if (piggyHas) {
                BigDecimal rem = remainingOf(escrow);
                if (live.get().compareTo(rem) > 0) {
                    escrow.setAmountRub(nz(escrow.getAmountRub()).add(live.get().subtract(rem)));
                }
            }
            log.info("Deal {} authorized→held for real piggy refund (depositOid={}, live={})",
                    dealId, depositOid, live.orElse(null));
        }
        dealEscrowRepository.save(escrow);
    }

    /** Полный возврат живого остатка Кубышки арендатору (админ, включая залог). */
    @Transactional
    public boolean refundFullPiggyToTenantPriority(UUID dealId, String reason) {
        preparePaygineSplit(dealId, true);
        Optional<BigDecimal> live = livePiggyBalanceRub(dealId);
        BigDecimal amount = live.filter(v -> v.compareTo(BigDecimal.ZERO) > 0)
                .orElse(nz(escrowRemainingRub(dealId)));
        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        return refundHeldEscrowPriority(dealId, amount, reason,
                PaygineKubyshkaEscrowProvider.uniqueKey(dealId, "adf"));
    }

    private static BigDecimal remainingOf(DealEscrow e) {
        if (e == null || e.getAmountRub() == null) {
            return BigDecimal.ZERO;
        }
        return nz(e.getAmountRub())
                .subtract(nz(e.getSettledGrossRub()))
                .subtract(nz(e.getRefundedGrossRub()))
                .max(BigDecimal.ZERO)
                .setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Комиссия NADOO в копилки: guest + hold + host с уже выплаченных аренды/доставки.
     * Эти деньги нельзя возвращать арендатору и нельзя отдавать как «следующий период».
     */
    public BigDecimal platformFeesDueRub(Deal d) {
        if (d == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        // Hold-fee при успехе уже списан с карты (hfee Debit→Purchase), в копилке его нет.
        BigDecimal due = nz(d.getGuestFeeRub());
        if (!"succeeded".equalsIgnoreCase(nzStr(d.getDepositHoldFeeStatus()))) {
            due = due.add(nz(d.getHoldFeeRub()));
        }
        if (d.isFirstPeriodPaidToLandlord()) {
            due = due.add(financeProperties.hostFeeOf(nz(d.getEscrowFirstPeriodRub())));
        }
        if (d.isDeliveryFeePaidToLandlord()) {
            due = due.add(financeProperties.hostFeeOf(nz(d.getDeliveryFeeRub())));
        }
        return due.setScale(2, RoundingMode.HALF_UP);
    }

    /** Первая аренда уже ушла арендодателю (идемпотентный unique_key p0). */
    @Transactional(readOnly = true)
    public boolean isPaygineP0Settled(UUID dealId) {
        if (dealId == null) {
            return false;
        }
        return dealEscrowRepository.findByDealId(dealId)
                .map(e -> {
                    String sid = e.getExternalSettlementId();
                    if (sid == null || sid.isBlank()) {
                        return false;
                    }
                    return sid.equals(PaygineKubyshkaEscrowProvider.uniqueKey(dealId, "p0"))
                            || sid.equals(PaygineKubyshkaEscrowProvider.uniqueKey(dealId, "out"));
                })
                .orElse(false);
    }

    /** Guest 5% + сбор за залог: при отмене брони не возвращаются арендатору. */
    public BigDecimal platformKeepOnCancelRub(Deal d) {
        if (d == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return nz(d.getGuestFeeRub()).add(nz(d.getHoldFeeRub())).setScale(2, RoundingMode.HALF_UP);
    }

    /** Возврат арендатору при отмене: всё кроме сборов площадки и штрафа. */
    public BigDecimal tenantRefundOnCancelRub(Deal d, BigDecimal penalty) {
        if (d == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        return nz(d.getTotalAmountRub())
                .subtract(platformKeepOnCancelRub(d))
                .subtract(nz(penalty))
                .max(BigDecimal.ZERO)
                .setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Что можно вернуть арендатору с Кубышки: живой остаток минус залог/недоставленная
     * доставка (пока сделка жива) и минус комиссия площадки.
     * Отмена до выплаты арендодателю — остаток минус guest/hold (сборы за помещение в Кубышку).
     */
    public BigDecimal paygineTenantRefundableRub(Deal d) {
        if (d == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        Optional<BigDecimal> live = livePiggyBalanceRub(d.getId());
        BigDecimal ledger = nz(escrowRemainingRub(d.getId()));
        BigDecimal piggy = live.filter(v -> v.compareTo(BigDecimal.ZERO) > 0).orElse(ledger);
        boolean done = "completed".equals(d.getStatus()) || d.getCompletedAt() != null
                || "cancelled".equals(d.getStatus());
        BigDecimal reserved = platformFeesDueRub(d);
        if (!done) {
            String method = d.getDepositMethod() != null ? d.getDepositMethod().trim().toLowerCase() : "platform";
            String depStatus = d.getDepositHoldStatus() != null ? d.getDepositHoldStatus().trim().toLowerCase() : "";
            // Пока залог не списан на акте — в копилке его нет.
            if ("platform".equals(method) && ("held".equals(depStatus) || "captured".equals(depStatus))) {
                reserved = reserved.add(nz(d.getEscrowDepositRub()));
            }
            if (!d.isDeliveryFeePaidToLandlord()) {
                reserved = reserved.add(nz(d.getDeliveryFeeRub()));
            }
        } else if (!d.isDeliveryFeePaidToLandlord() && !"cancelled".equals(d.getStatus())) {
            reserved = reserved.add(nz(d.getDeliveryFeeRub()));
        }
        return piggy.subtract(reserved).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
    }

    /** SDPurchase произвольной суммы комиссии (guest/cover продления и т.п.). */
    @Transactional
    public boolean capturePaygineFeeAmount(UUID dealId, BigDecimal amountRub, String uniqueKind) {
        if (dealId == null || amountRub == null || amountRub.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        EscrowPaymentProvider p = escrowProvider();
        if (!(p instanceof PaygineKubyshkaEscrowProvider paygine)) {
            return true;
        }
        return paygine.capturePlatformFee(dealId, amountRub.setScale(2, RoundingMode.HALF_UP), uniqueKind);
    }

    /** Догнать SDPurchase комиссии, если при выплате аренды р/с ещё не был задан. */
    @Transactional
    public boolean capturePayginePlatformFees(Deal d) {
        if (d == null || !d.isFirstPeriodPaidToLandlord()) {
            return true;
        }
        EscrowPaymentProvider p = escrowProvider();
        if (!(p instanceof PaygineKubyshkaEscrowProvider paygine)) {
            return true;
        }
        boolean ok = true;
        // Арендатор: guest (5%). Hold-fee уже уходит отдельным SDPurchase (hfee) при списании залога.
        BigDecimal tenantFees = nz(d.getGuestFeeRub()).setScale(2, RoundingMode.HALF_UP);
        if (!"succeeded".equalsIgnoreCase(nzStr(d.getDepositHoldFeeStatus()))) {
            tenantFees = tenantFees.add(nz(d.getHoldFeeRub())).setScale(2, RoundingMode.HALF_UP);
        }
        if (tenantFees.compareTo(BigDecimal.ZERO) > 0) {
            ok = paygine.capturePlatformFee(d.getId(), tenantFees, "g0") && ok;
        }
        BigDecimal hostFirst = financeProperties.hostFeeOf(nz(d.getEscrowFirstPeriodRub()))
                .setScale(2, RoundingMode.HALF_UP);
        if (hostFirst.compareTo(BigDecimal.ZERO) > 0) {
            ok = paygine.capturePlatformFee(d.getId(), hostFirst, "h0") && ok;
        }
        if (d.isDeliveryFeePaidToLandlord()) {
            BigDecimal delFee = financeProperties.hostFeeOf(nz(d.getDeliveryFeeRub()))
                    .setScale(2, RoundingMode.HALF_UP);
            if (delFee.compareTo(BigDecimal.ZERO) > 0) {
                ok = paygine.capturePlatformFee(d.getId(), delFee, "hdel") && ok;
            }
        }
        return ok;
    }

    /**
     * Комиссия банка за второй перевод залога. Если она уже ушла из Кубышки,
     * повторно не списываем остаток арендатора.
     * Вызывать до keep/back выплат: после SDPayOut баланс часто busy.
     */
    @Transactional
    public boolean captureDepositTransferFee(Deal d, BigDecimal fee, BigDecimal tenantNet) {
        if (d == null || fee == null || fee.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        EscrowPaymentProvider p = escrowProvider();
        if (p instanceof PaygineKubyshkaEscrowProvider paygine) {
            paygineKubyshkaClient.resetTunnelCooldown();
        }
        Optional<BigDecimal> bal = livePiggyBalanceRub(d.getId());
        if (bal != null && bal.isPresent()
                && bal.get().add(new BigDecimal("0.05")).compareTo(fee) < 0) {
            // Меньше fee, но хватает на net арендатора — комиссия уже учтена/ушла.
            if (bal.get().add(new BigDecimal("0.05")).compareTo(nz(tenantNet)) >= 0) {
                log.info("Paygine deposit transfer fee skip: piggy covers tenantNet deal {} bal {} fee {}",
                        d.getId(), bal.get(), fee);
                return true;
            }
            log.warn("Paygine deposit transfer fee: piggy {} < fee {} deal {}", bal.get(), fee, d.getId());
            return false;
        }
        // Balance unknown (busy/cooldown) — всё равно пробуем exact Purchase; он сам ретраит.
        if (p instanceof PaygineKubyshkaEscrowProvider paygine) {
            return paygine.capturePlatformFeeExact(d.getId(), fee, "dsfee");
        }
        return p.isStubMode();
    }

    /** Списать указанную комиссию площадки из Кубышки сделки. */
    @Transactional
    public boolean capturePayginePlatformFeesAmount(Deal d, BigDecimal amount) {
        if (d == null || amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        EscrowPaymentProvider p = escrowProvider();
        if (p instanceof PaygineKubyshkaEscrowProvider paygine) {
            return paygine.capturePlatformFee(d.getId(), amount, "ff");
        }
        return p.isStubMode();
    }

    /** Удержать guest+hold при отмене до выплаты арендодателю (SDPurchase). */
    @Transactional
    public boolean capturePaygineKeepFeesOnCancel(Deal d) {
        if (d == null) {
            return true;
        }
        BigDecimal keep = platformKeepOnCancelRub(d);
        if (keep.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        EscrowPaymentProvider p = escrowProvider();
        if (!(p instanceof PaygineKubyshkaEscrowProvider paygine)) {
            return true;
        }
        return paygine.capturePlatformFee(d.getId(), keep, "cx");
    }

    /**
     * Отмена аренды до выплаты арендодателю: SDReverse всего, кроме договорных 5%
     * с периода (и 4,5% залога, только если залог уже списан). Надбавка lossCover
     * и минимум 30 ₽ карточного вывода здесь не удерживаются — выплаты на карту не было.
     */
    private void settleRentalCancelBeforePayout(Deal d, BigDecimal live) {
        BigDecimal service = nz(d.getEscrowFirstPeriodRub()).add(nz(d.getDeliveryFeeRub()));
        BigDecimal keep = nz(financeProperties.guestFeeOf(service));
        String dep = d.getDepositHoldStatus() == null ? "" : d.getDepositHoldStatus().trim().toLowerCase();
        if ("held".equals(dep) || "captured".equals(dep)) {
            keep = keep.add(financeProperties.holdFeeOf(nz(d.getEscrowDepositRub())));
        }
        keep = nz(keep).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP).min(live);
        BigDecimal party = nz(d.getTaskCancelPenaltyRub()).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        if (keep.add(party).compareTo(live) > 0) {
            party = live.subtract(keep).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal refund = live.subtract(keep).subtract(party).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        log.info("Paygine rental cancel before payout deal {} live {} keep {} penalty {} refund {}",
                d.getId(), live, keep, party, refund);
        if (keep.compareTo(BigDecimal.ZERO) > 0) {
            EscrowPaymentProvider provider = escrowProvider();
            if (provider instanceof PaygineKubyshkaEscrowProvider paygine) {
                paygine.capturePlatformFee(d.getId(), keep, "cx");
            }
        }
        if (party.compareTo(BigDecimal.ZERO) > 0 && d.getLandlordId() != null) {
            payoutHeldNoCommission(d.getId(), d.getLandlordId(), party,
                    PaygineKubyshkaEscrowProvider.uniqueKey(d.getId(), "pen"));
        }
        if (refund.compareTo(BigDecimal.ZERO) > 0) {
            refundHeldEscrow(d.getId(), refund, "Возврат брони до передачи",
                    PaygineKubyshkaEscrowProvider.uniqueKey(d.getId(), "rfc"));
        }
    }

    /**
     * После отмены брони: списать guest+hold один раз, если они ещё в копилке,
     * затем вернуть арендатору весь живой остаток. Идемпотентно для шедулера.
     */
    @Transactional
    public void settlePaygineCancelKeepFeesAndRefund(UUID dealId) {
        if (dealId == null) {
            return;
        }
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null || !"cancelled".equals(d.getStatus())) {
            return;
        }
        if (!RentalCardPaymentService.isPaygineRail(d.getPaymentRail())) {
            return;
        }
        Instant now = Instant.now();
        Instant backoffUntil = piggyUnknownBackoffUntil.get(dealId);
        if (backoffUntil != null && now.isBefore(backoffUntil)) {
            return;
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        // AUTHORIZED Debit ещё на карте (копилка пуста) — снять холд SDReverse / sim-release.
        if (escrow != null && "authorized".equalsIgnoreCase(escrow.getStatus())) {
            Optional<BigDecimal> piggyProbe = livePiggyBalanceRub(dealId);
            boolean piggyEmpty = piggyProbe.isPresent()
                    && piggyProbe.get().compareTo(new BigDecimal("0.01")) < 0;
            if (piggyProbe.isEmpty() || piggyEmpty) {
                if (isSimulatedPaygineOrderId(escrow.getExternalPaymentId())
                        || (escrowProvider() instanceof PaygineKubyshkaEscrowProvider p
                        && p.releaseAuthorizedHold(dealId))) {
                    if (isSimulatedPaygineOrderId(escrow.getExternalPaymentId())) {
                        escrow.setStatus("refunded");
                        escrow.setRefundedAt(Instant.now());
                        dealEscrowRepository.save(escrow);
                    }
                    log.info("Paygine cancel released AUTHORIZED hold deal {}", dealId);
                    return;
                }
            }
        }
        Optional<BigDecimal> liveOpt = livePiggyBalanceRub(dealId);
        if (liveOpt.isEmpty()) {
            piggyUnknownBackoffUntil.put(dealId, now.plus(PIGGY_UNKNOWN_BACKOFF));
            log.warn("Paygine cancel settle skip: piggy balance unknown deal {}", dealId);
            return;
        }
        piggyUnknownBackoffUntil.remove(dealId);
        BigDecimal live = liveOpt.get().max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        if (live.compareTo(new BigDecimal("0.01")) < 0 && escrow != null) {
            String orderId = escrow.getExternalPaymentId();
            if (orderId != null && !orderId.isBlank() && paygineKubyshkaClient.isConfigured()) {
                Optional<PaygineKubyshkaClient.OrderInfo> info = paygineKubyshkaClient.fetchOrder(orderId);
                String stUp = info.map(PaygineKubyshkaClient.OrderInfo::state).orElse("");
                stUp = stUp == null ? "" : stUp.trim().toUpperCase(java.util.Locale.ROOT);
                if (stUp.contains("AUTHORIZ")) {
                    escrow.setStatus("authorized");
                    dealEscrowRepository.save(escrow);
                    EscrowPaymentProvider provider = escrowProvider();
                    if (provider instanceof PaygineKubyshkaEscrowProvider paygine
                            && paygine.releaseAuthorizedHold(dealId)) {
                        log.info("Paygine cancel full-released card hold deal {}", dealId);
                        return;
                    }
                }
            }
        }
        // До выплаты арендодателю SDReverse не стоит 30 ₽ карточного вывода.
        // В guestFeeRub сидит lossCover под эту выплату — на отмене его возвращаем.
        // Удерживаем только договорные 5% с периода, не надбавку и не «1 ₽ после налога».
        if ("rental".equals(d.getDealType()) && !d.isFirstPeriodPaidToLandlord()) {
            settleRentalCancelBeforePayout(d, live);
            return;
        }
        boolean cardRail = !RentalCardPaymentService.isPaygineSbp(d.getPaymentRail());
        PaygineFeeMath.CancelSplit split = PaygineFeeMath.cancelSplit(
                platformKeepOnCancelRub(d), live, nz(d.getTaskCancelPenaltyRub()), cardRail);
        if (split.keep().compareTo(BigDecimal.ZERO) > 0) {
            EscrowPaymentProvider provider = escrowProvider();
            if (provider instanceof PaygineKubyshkaEscrowProvider paygine) {
                paygine.capturePlatformFee(d.getId(), split.keep(), "cx");
            }
        }
        if (split.counterparty().compareTo(BigDecimal.ZERO) > 0) {
            UUID recipient = "task".equals(d.getDealType()) ? d.getExecutorId() : d.getLandlordId();
            if (recipient != null) {
                payoutHeldNoCommission(dealId, recipient, split.counterparty(),
                        PaygineKubyshkaEscrowProvider.uniqueKey(dealId, "pen"));
            }
        }
        if (split.refund().compareTo(BigDecimal.ZERO) > 0) {
            refundHeldEscrow(dealId, split.refund(), "Возврат Кубышка после отмены",
                    PaygineKubyshkaEscrowProvider.uniqueKey(dealId, "rfc"));
        }
    }

    @Async
    @Transactional
    public void settlePaygineCancelKeepFeesAndRefundAsync(UUID dealId) {
        try {
            settlePaygineCancelKeepFeesAndRefund(dealId);
        } catch (Exception e) {
            log.warn("Paygine cancel settlement failed deal {}: {}", dealId, e.getMessage());
        }
    }

    @Transactional(readOnly = true)
    public Optional<Map<String, Object>> getDealEscrowInfo(UUID dealId) {
        return dealEscrowRepository.findByDealId(dealId).map(e -> {
            Map<String, Object> m = new HashMap<>();
            m.put("deal_id", e.getDealId().toString());
            m.put("status", e.getStatus());
            m.put("amount_rub", e.getAmountRub().toPlainString());
            m.put("provider", e.getProviderId() != null ? e.getProviderId() : "");
            m.put("held_at", e.getHeldAt() != null ? e.getHeldAt().toString() : null);
            m.put("settled_at", e.getSettledAt() != null ? e.getSettledAt().toString() : null);
            if (escrowProperties.paygineSbpSimulateAllowed()) {
                dealRepository.findById(dealId).ifPresent(deal -> {
                    if (RentalCardPaymentService.isPaygineSbp(deal.getPaymentRail())) {
                        m.put("paygine_sbp_test", true);
                        m.put("paygine_sbp_test_case_id", escrowProperties.paygineSbpTestCaseId());
                        String sbpUrl = paygineSbpPageUrl(dealId, e);
                        if (sbpUrl != null && !sbpUrl.isBlank()) {
                            m.put("sbp_page_url", sbpUrl);
                        }
                    }
                });
            }
            return m;
        });
    }

    /**
     * Владелец средств на номинальном счёте (beneficiaryId в API Сбера).
     * customer: арендатор / заказчик задания; executor: исполнитель / арендодатель.
     */
    private UUID resolveFundOwnerUserId(Deal deal, DealEscrow escrow) {
        if (escrow.getBeneficiaryUserId() != null) {
            return escrow.getBeneficiaryUserId();
        }
        if (escrowProperties.isCustomerScheme()) {
            return escrow.getPayerUserId();
        }
        return resolvePayoutRecipientUserId(deal);
    }

    /** Получатель выплаты после исполнения сделки. */
    private UUID resolvePayoutRecipientUserId(Deal deal) {
        if (deal == null) {
            return null;
        }
        if ("task".equals(deal.getDealType())) {
            return deal.getExecutorId();
        }
        if ("rental".equals(deal.getDealType())) {
            return deal.getLandlordId();
        }
        return null;
    }

    private void attachInternalEscrowLedger(Deal deal, DealEscrow escrow) {
        String extPay = escrow.getExternalPaymentId();
        if (extPay != null && extPay.startsWith("wallet-")) {
            return;
        }
        UUID payer = escrow.getPayerUserId();
        if ("task".equals(deal.getDealType()) && deal.getTaskListingId() != null) {
            walletService.secureNominalEscrowForTask(
                    payer, escrow.getAmountRub(), deal.getId(), deal.getTaskListingId(),
                    "Эскроу (номинальный счёт): задание");
        } else if ("rental".equals(deal.getDealType()) && deal.getRentalListingId() != null) {
            walletService.secureNominalEscrowForRental(
                    payer,
                    nz(escrow.getDepositRub()),
                    nz(escrow.getRentOrTaskRub()),
                    nz(escrow.getDeliveryRub()),
                    deal.getId(), deal.getRentalListingId(),
                    "Эскроу (номинальный счёт): аренда");
        }
    }

    private Map<String, Object> paymentResultMap(DealEscrow escrow, Deal deal, String confirmationUrl) {
        Map<String, Object> m = new HashMap<>();
        m.put("deal_id", deal.getId().toString());
        m.put("escrow_status", escrow.getStatus());
        m.put("amount_rub", escrow.getAmountRub().toPlainString());
        m.put("deal_status", deal.getStatus());
        if (confirmationUrl != null && !confirmationUrl.isBlank()) {
            m.put("confirmation_url", confirmationUrl);
        }
        return m;
    }
}
