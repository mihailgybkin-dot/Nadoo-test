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

    @Value("${app.frontend-url:http://localhost:3000}")
    private String frontendUrl;

    /** Повторный опрос Кубышки, если баланс неизвестен, не чаще раза в 10 минут на сделку. */
    private final Map<UUID, Instant> piggyUnknownBackoffUntil = new ConcurrentHashMap<>();
    private static final Duration PIGGY_UNKNOWN_BACKOFF = Duration.ofMinutes(10);

    private EscrowPaymentProvider escrowProvider() {
        return escrowProviderSelector.active();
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
        if (t.contains("non-xml") || t.contains("empty http") || t.contains("empty HTTP".toLowerCase())) {
            return "Не удалось списать с привязанной карты. Откройте оплату ещё раз или введите карту на форме Best2Pay.";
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
        if ("held".equals(escrow.getStatus()) || "settled".equals(escrow.getStatus())) {
            return onHoldSucceeded(dealId, escrow.getExternalPaymentId());
        }
        if (!paygineKubyshkaClient.orderLooksPaid(escrow.getExternalPaymentId())) {
            return false;
        }
        return onHoldSucceeded(dealId, escrow.getExternalPaymentId());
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
            return "Paygine ещё не видит оплату по заказу. Нажмите «Имитировать оплату СБП», "
                    + "затем «Я оплатил — проверить».";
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

    @Transactional
    public Optional<Map<String, Object>> initiateDealPayment(UUID dealId, UUID userId) {
        Deal deal = dealRepository.findById(dealId).orElse(null);
        if (deal == null) {
            return Optional.empty();
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null || !escrow.getPayerUserId().equals(userId)) {
            return Optional.empty();
        }
        if ("held".equals(escrow.getStatus()) || "settled".equals(escrow.getStatus())) {
            return Optional.of(paymentResultMap(escrow, deal, null));
        }
        if (!"pending_payment".equals(escrow.getStatus())) {
            return Optional.empty();
        }
        Optional<Map<String, Object>> existingSbp = existingPaygineSbpForm(deal, escrow);
        if (existingSbp.isPresent()) {
            return existingSbp;
        }
        if (!escrowAvailable()) {
            return Optional.empty();
        }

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
                log.warn("Paygine createHold empty for deal {}: {}", dealId, paygineKubyshkaClient.lastError());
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
        if ("held".equalsIgnoreCase(h.status())) {
            onHoldSucceeded(dealId, h.externalPaymentId());
            escrow = dealEscrowRepository.findByDealId(dealId).orElse(escrow);
            deal = dealRepository.findById(dealId).orElse(deal);
            Map<String, Object> charged = paymentResultMap(escrow, deal, null);
            charged.put("charged", true);
            cardPaymentsService.resolvePaygineChargeCard(userId)
                    .map(CardPaymentsService.SavedPaygineCharge::last4)
                    .filter(last4 -> last4 != null && !last4.isBlank())
                    .ifPresent(last4 -> charged.put("charged_card_last4", last4));
            return Optional.of(charged);
        }
        Map<String, Object> out = paymentResultMap(escrow, deal, h.confirmationUrl());
        if (h.confirmationUrl() != null && !h.confirmationUrl().isBlank()) {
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
        String url = paygineSbpPageUrl(deal.getId(), escrow);
        if (url == null || url.isBlank()) {
            return Optional.empty();
        }
        if (paygineKubyshkaClient.sbpPayInPageLooksBroken(url)) {
            log.warn("Paygine SDPayInSBP broken for deal {} order {}, will Register again",
                    deal.getId(), escrow.getExternalPaymentId());
            escrow.setExternalPaymentId(null);
            dealEscrowRepository.save(escrow);
            return Optional.empty();
        }
        Map<String, Object> out = paymentResultMap(escrow, deal, url);
        enrichPaygineSbpTestFlags(out, deal);
        return Optional.of(out);
    }

    private String paygineSbpPageUrl(UUID dealId, DealEscrow escrow) {
        if (escrow == null || escrow.getExternalPaymentId() == null || escrow.getExternalPaymentId().isBlank()) {
            return null;
        }
        String sdRef = escrow.getExternalDealId() != null && !escrow.getExternalDealId().isBlank()
                ? escrow.getExternalDealId() : dealId.toString();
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
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null) {
            return false;
        }
        if ("held".equals(escrow.getStatus()) || "settled".equals(escrow.getStatus())) {
            Deal already = dealRepository.findById(dealId).orElse(null);
            if (already != null && "cancelled".equals(already.getStatus())) {
                refundLatePayAfterUnpaidCancel(dealId, escrow, externalPaymentId);
                return false;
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
        escrow.setStatus("held");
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
        log.info("Deal {} escrow held: {} RUB (provider={})", dealId, escrow.getAmountRub(), escrow.getProviderId());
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
            // Первый период уже в settled_gross — не считаем это новой ошибкой выплаты.
            return already.compareTo(grossRub.setScale(2, RoundingMode.HALF_UP)) >= 0;
        }
        if (!"held".equals(escrow.getStatus())) {
            escrow.setStatus("held");
            dealEscrowRepository.save(escrow);
        }
        grossRub = grossRub.setScale(2, RoundingMode.HALF_UP);
        BigDecimal portion = grossRub.min(remaining);
        BigDecimal fee = financeProperties.commissionOf(portion);
        EscrowPaymentProvider provider = escrowProvider();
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
        BigDecimal newSettled = already.add(portion);
        escrow.setSettledGrossRub(newSettled);
        escrow.setCommissionRub(nz(escrow.getCommissionRub()).add(fee));
        escrow.setExternalSettlementId(result.get().externalSettlementId());
        if (fundOwnerId != null) {
            escrow.setBeneficiaryUserId(fundOwnerId);
        }
        if (newSettled.add(nz(escrow.getRefundedGrossRub())).compareTo(escrow.getAmountRub()) >= 0) {
            escrow.setStatus("settled");
            escrow.setSettledAt(Instant.now());
        }
        dealEscrowRepository.save(escrow);
        log.info("Deal {} escrow settle portion {} RUB (total settled {})", dealId, portion, newSettled);
        if (provider instanceof PaygineKubyshkaEscrowProvider && deal != null && payoutRecipientUserId != null) {
            walletService.recordPaygineLandlordEarn(
                    payoutRecipientUserId, portion, dealId, deal.getRentalListingId(), kind, "аренда");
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
        if (remainingOf(escrow).compareTo(BigDecimal.ZERO) <= 0
                && ("refunded".equals(escrow.getStatus()) || "settled".equals(escrow.getStatus()))) {
            return true;
        }
        if (!"held".equals(escrow.getStatus()) && !"pending_payment".equals(escrow.getStatus())) {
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
        if (escrow != null && ("held".equals(escrow.getStatus()) || "settled".equals(escrow.getStatus()))) {
            activateDealAfterEscrowHold(deal);
            return false;
        }
        String orderId = escrow != null ? escrow.getExternalPaymentId() : null;
        if (orderId != null && !orderId.isBlank()
                && escrowProperties.isPaygineProvider()
                && paygineKubyshkaClient.orderLooksPaid(orderId)) {
            onHoldSucceeded(deal.getId(), orderId);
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
     * Заморозка с доступного баланса при публикации задания + учёт на номинальном счёте.
     */
    @Transactional
    public boolean holdFromWalletForTaskListing(UUID userId, BigDecimal amount, UUID taskListingId, String ledgerTitle) {
        if (!walletService.freezeTaskEscrow(userId, amount, taskListingId, ledgerTitle)) {
            return false;
        }
        registerNominalListingHold(taskListingId, userId, amount);
        return true;
    }

    /**
     * Разморозка при снятии объявления с публикации (без активной сделки).
     */
    @Transactional
    public void releaseTaskListingHold(UUID userId, UUID taskListingId, BigDecimal amount, String reason) {
        walletService.unfreezeTaskEscrow(userId, amount, taskListingId, reason);
        if (amount != null && amount.compareTo(BigDecimal.ZERO) > 0 && escrowAvailable()) {
            sberNominalAccountClient.refundDeal("sber-listing-" + taskListingId, amount, reason);
        }
    }

    /**
     * Бронь аренды: заморозка с кошелька + запись эскроу в статусе held.
     */
    @Transactional
    public boolean holdFromWalletForRentalBooking(Deal deal, UUID tenantId, UUID landlordId,
                                                  BigDecimal deposit, BigDecimal firstPeriod, BigDecimal delivery,
                                                  UUID rentalListingId, String title) {
        if (!walletService.freezeRentalBookingSplit(
                tenantId, deposit, firstPeriod, delivery, deal.getId(), rentalListingId, title)) {
            return false;
        }
        BigDecimal total = nz(deposit).add(nz(firstPeriod)).add(nz(delivery)).setScale(2, RoundingMode.HALF_UP);
        DealEscrow escrow = registerHeldEscrowFromWallet(
                deal.getId(), tenantId, landlordId, total, deposit, firstPeriod, delivery);
        syncNominalDealHold(deal.getId(), landlordId, total, escrow);
        return true;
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
                .map(e -> "held".equals(e.getStatus()))
                .orElse(false);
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

    @Transactional
    public boolean topUpPayginePiggyFromSavedCard(UUID dealId, UUID payerUserId, BigDecimal amountRub,
                                                 String referenceSuffix) {
        EscrowPaymentProvider p = escrowProvider();
        if (!(p instanceof PaygineKubyshkaEscrowProvider paygine)) {
            return false;
        }
        if (!paygine.chargeSavedCardToPiggy(dealId, payerUserId, amountRub, referenceSuffix)) {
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
        paygine.reopenHeldIfPiggyHasFunds(dealId);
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
        BigDecimal due = nz(d.getGuestFeeRub()).add(nz(d.getHoldFeeRub()));
        if (d.isFirstPeriodPaidToLandlord()) {
            due = due.add(financeProperties.hostFeeOf(nz(d.getEscrowFirstPeriodRub())));
        }
        if (d.isDeliveryFeePaidToLandlord()) {
            due = due.add(financeProperties.hostFeeOf(nz(d.getDeliveryFeeRub())));
        }
        return due.setScale(2, RoundingMode.HALF_UP);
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
            if ("platform".equals(method)) {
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
        BigDecimal first = nz(d.getGuestFeeRub()).add(nz(d.getHoldFeeRub()))
                .add(financeProperties.hostFeeOf(nz(d.getEscrowFirstPeriodRub())))
                .setScale(2, RoundingMode.HALF_UP);
        if (first.compareTo(BigDecimal.ZERO) > 0) {
            ok = paygine.capturePlatformFee(d.getId(), first, "f0") && ok;
        }
        if (d.isDeliveryFeePaidToLandlord()) {
            BigDecimal delFee = financeProperties.hostFeeOf(nz(d.getDeliveryFeeRub()))
                    .setScale(2, RoundingMode.HALF_UP);
            if (delFee.compareTo(BigDecimal.ZERO) > 0) {
                ok = paygine.capturePlatformFee(d.getId(), delFee, "fee") && ok;
            }
        }
        return ok;
    }

    /**
     * Комиссия банка за второй перевод залога. Если она уже ушла из Кубышки,
     * повторно не списываем остаток арендатора.
     */
    @Transactional
    public boolean captureDepositTransferFee(Deal d, BigDecimal fee, BigDecimal tenantNet) {
        if (d == null || fee == null || fee.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        Optional<BigDecimal> bal = livePiggyBalanceRub(d.getId());
        if (bal != null && bal.isPresent()
                && bal.get().add(new BigDecimal("0.05")).compareTo(fee) < 0) {
            return bal.get().add(new BigDecimal("0.05")).compareTo(nz(tenantNet)) >= 0;
        }
        EscrowPaymentProvider p = escrowProvider();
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
        Optional<BigDecimal> liveOpt = livePiggyBalanceRub(dealId);
        if (liveOpt.isEmpty()) {
            piggyUnknownBackoffUntil.put(dealId, now.plus(PIGGY_UNKNOWN_BACKOFF));
            log.warn("Paygine cancel settle skip: piggy balance unknown deal {}", dealId);
            return;
        }
        piggyUnknownBackoffUntil.remove(dealId);
        BigDecimal live = liveOpt.get().max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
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
