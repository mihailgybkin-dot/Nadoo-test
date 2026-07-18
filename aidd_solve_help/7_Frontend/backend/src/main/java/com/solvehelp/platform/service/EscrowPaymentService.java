package com.solvehelp.platform.service;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.DealEscrow;
import com.solvehelp.platform.payment.EscrowPaymentProvider;
import com.solvehelp.platform.payment.EscrowProviderSelector;
import com.solvehelp.platform.payment.SberNominalAccountClient;
import com.solvehelp.platform.payment.SberNominalEscrowProvider;
import com.solvehelp.platform.payment.YooKassaClient;
import com.solvehelp.platform.repository.DealEscrowRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.TaskListingRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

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

    @Value("${app.frontend-url:http://localhost:3000}")
    private String frontendUrl;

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
        m.put("wallet_topup_disabled", false);
        m.put("message", p.isConfigured()
                ? "Пополнение кошелька — ЮKassa; эскроу — номинальный счёт Сбера"
                : p.isStubMode()
                ? "Dev: пополнение и эскроу в stub-режиме (подключите SBER_* и YUKASSA_* для prod)"
                : "Подключите API номинального счёта Сбера и ключи ЮKassa");
        if (!escrowProperties.sberSigningConfigured()) {
            m.put("warning", "Нет SBER_SIGN_URL / SBER_SIGN_COMMAND / ГОСТ PKCS12 — POST в Сбер (подпись) недоступны");
        }
        if (!escrowProperties.sberNominalAccountConfigured()) {
            m.put("warning_nominal", "SBER_NOMINAL_ACCOUNT_ID пуст — укажите ID номинального счёта");
        }
        return m;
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
        if (!escrowAvailable()) {
            return Optional.empty();
        }

        UUID fundOwnerId = resolveFundOwnerUserId(deal, escrow);
        if (fundOwnerId != null && escrowProperties.sberConfigured()
                && !beneficiaryService.isActivated(fundOwnerId)) {
            return Optional.empty();
        }
        UUID payoutRecipientId = resolvePayoutRecipientUserId(deal);

        String returnUrl = frontendUrl.replaceAll("/$", "") + "/app/deals/" + dealId + "?escrow=done";
        Map<String, String> meta = new HashMap<>();
        meta.put("deal_id", dealId.toString());
        meta.put("payer_id", userId.toString());
        if (fundOwnerId != null) {
            meta.put("beneficiary_user_id", fundOwnerId.toString());
        }
        if (payoutRecipientId != null) {
            meta.put("payout_recipient_user_id", payoutRecipientId.toString());
        }
        String desc = "task".equals(deal.getDealType())
                ? "Оплата задания NADOO"
                : "Оплата аренды NADOO";

        EscrowPaymentProvider provider = escrowProvider();
        Optional<EscrowPaymentProvider.HoldResult> hold = provider.createHold(
                dealId, userId, escrow.getAmountRub(), returnUrl, desc, meta);
        if (hold.isEmpty()) {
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
        Map<String, Object> out = paymentResultMap(escrow, deal, h.confirmationUrl());
        out.put("confirmation_url", h.confirmationUrl());
        return Optional.of(out);
    }

    @Transactional
    public boolean onHoldSucceeded(UUID dealId, String externalPaymentId) {
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null) {
            return false;
        }
        if ("held".equals(escrow.getStatus()) || "settled".equals(escrow.getStatus())) {
            tryIdentifyAcquiringPayment(escrow, externalPaymentId);
            return true;
        }
        if (externalPaymentId != null && escrow.getExternalPaymentId() != null
                && !externalPaymentId.equals(escrow.getExternalPaymentId())) {
            return false;
        }
        Deal deal = dealRepository.findById(dealId).orElse(null);
        if (deal == null) {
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

        if ("pending_escrow".equals(deal.getStatus()) || "draft".equals(deal.getStatus())) {
            deal.setStatus("active");
            if ("task".equals(deal.getDealType()) && deal.getTaskListingId() != null) {
                taskListingRepository.findById(deal.getTaskListingId()).ifPresent(t -> {
                    String st = t.getListingStatus() != null ? t.getListingStatus() : "open";
                    if ("open".equals(st) || "pending_selection".equals(st)) {
                        t.setListingStatus("active");
                        t.setExecutorSelectionDeadlineAt(null);
                        taskListingRepository.save(t);
                    }
                });
            }
            if ("rental".equals(deal.getDealType()) && deal.getBookingFreeUntilAt() == null) {
                deal.setBookingFreeUntilAt(Instant.now().plus(60, java.time.temporal.ChronoUnit.MINUTES));
            }
            dealRepository.save(deal);
        }
        log.info("Deal {} escrow held: {} RUB (provider={})", dealId, escrow.getAmountRub(), escrow.getProviderId());
        tryIdentifyAcquiringPayment(escrow, externalPaymentId);
        return true;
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
        if (grossRub == null || grossRub.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null) {
            return true;
        }
        if ("settled".equals(escrow.getStatus())) {
            return true;
        }
        if (!"held".equals(escrow.getStatus())) {
            return false;
        }
        grossRub = grossRub.setScale(2, RoundingMode.HALF_UP);
        BigDecimal already = nz(escrow.getSettledGrossRub());
        BigDecimal remaining = escrow.getAmountRub().subtract(already);
        if (remaining.compareTo(BigDecimal.ZERO) <= 0) {
            escrow.setStatus("settled");
            escrow.setSettledAt(Instant.now());
            dealEscrowRepository.save(escrow);
            return true;
        }
        BigDecimal portion = grossRub.min(remaining);
        BigDecimal fee = financeProperties.commissionOf(portion);
        EscrowPaymentProvider provider = escrowProvider();
        Optional<EscrowPaymentProvider.SettlementResult> result;
        Deal deal = dealRepository.findById(dealId).orElse(null);
        UUID fundOwnerId = deal != null ? resolveFundOwnerUserId(deal, escrow) : escrow.getBeneficiaryUserId();
        if (provider instanceof SberNominalEscrowProvider sber) {
            result = sber.captureAndSettleWithExternalDeal(
                    escrow.getExternalDealId(), dealId, fundOwnerId, payoutRecipientUserId, portion, fee);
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
        if (newSettled.compareTo(escrow.getAmountRub()) >= 0) {
            escrow.setStatus("settled");
            escrow.setSettledAt(Instant.now());
        }
        dealEscrowRepository.save(escrow);
        log.info("Deal {} escrow settle portion {} RUB (total settled {})", dealId, portion, newSettled);
        return true;
    }

    @Transactional
    public boolean refundHeldEscrow(UUID dealId, BigDecimal amountRub, String reason) {
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null) {
            return true;
        }
        if ("refunded".equals(escrow.getStatus())) {
            return true;
        }
        if (!"held".equals(escrow.getStatus()) && !"pending_payment".equals(escrow.getStatus())) {
            return false;
        }
        amountRub = amountRub != null ? amountRub.setScale(2, RoundingMode.HALF_UP) : escrow.getAmountRub();
        EscrowPaymentProvider provider = escrowProvider();
        Optional<EscrowPaymentProvider.RefundResult> result;
        if (provider instanceof SberNominalEscrowProvider sber) {
            result = sber.refundWithExternalDeal(escrow.getExternalDealId(), dealId,
                    escrow.getBeneficiaryUserId(), amountRub, reason);
        } else {
            result = provider.refund(dealId, amountRub, reason);
        }
        if (result.isEmpty() && !provider.isStubMode()) {
            return false;
        }
        escrow.setStatus("refunded");
        escrow.setRefundedAt(Instant.now());
        dealEscrowRepository.save(escrow);
        log.info("Deal {} escrow refunded: {} RUB — {}", dealId, amountRub, reason);
        return true;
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
                .map(e -> "held".equals(e.getStatus()) || "settled".equals(e.getStatus()))
                .orElse(false);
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
