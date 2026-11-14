package com.solvehelp.platform.service;

import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.domain.WalletPayoutRequest;
import com.solvehelp.platform.domain.WalletTopUpRequest;
import com.solvehelp.platform.payment.PaymentProvider;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.repository.WalletPayoutRequestRepository;
import com.solvehelp.platform.repository.WalletTopUpRequestRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Пополнение и вывод средств кошелька.
 *
 * Пополнение: заявка → платёж у провайдера ({@link PaymentProvider}) → webhook/подтверждение →
 * зачисление на баланс (идемпотентно по payment_id).
 * Вывод: заявка с немедленным удержанием суммы с доступного баланса → выплата через провайдера
 * (или вручную админом до подключения выплат) → completed; при отмене/отклонении — возврат.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WalletPaymentsService {

    public static final BigDecimal MIN_TOP_UP_RUB = new BigDecimal("50");
    public static final BigDecimal MAX_TOP_UP_RUB = new BigDecimal("300000");
    public static final BigDecimal MIN_PAYOUT_RUB = new BigDecimal("100");

    private final WalletTopUpRequestRepository topUpRepository;
    private final WalletPayoutRequestRepository payoutRepository;
    private final AdminAuditService adminAuditService;
    private final UserRepository userRepository;
    private final WalletLedgerService walletLedgerService;
    private final PaymentProvider paymentProvider;
    private final InstantPayoutService instantPayoutService;
    private final PlatformFinanceProperties financeProperties;

    @Value("${app.frontend-url:http://localhost:3000}")
    private String frontendUrl;

    public BigDecimal cardPaymentMinRub() {
        return financeProperties.cardPaymentMinRub();
    }

    public BigDecimal cardPayoutMinRub() {
        return financeProperties.cardPayoutMinRub();
    }

    private static BigDecimal nz(BigDecimal b) {
        return b != null ? b : BigDecimal.ZERO;
    }

    public boolean paymentsAvailable() {
        return paymentProvider.isConfigured() || paymentProvider.isStubMode();
    }

    public boolean topUpDisabled() {
        // Пополнение «на будущее» отключено: оплата аренды/залога — при брони (карта / Сбер).
        return true;
    }

    /** Пополнение кошелька через ЮKassa; зачисление — по webhook. */
    @Transactional
    public Optional<Map<String, Object>> createTopUp(UUID userId, BigDecimal amountRub) {
        if (!paymentsAvailable() || amountRub == null) {
            return Optional.empty();
        }
        BigDecimal amount = amountRub.setScale(2, RoundingMode.HALF_UP);
        if (amount.compareTo(MIN_TOP_UP_RUB) < 0 || amount.compareTo(MAX_TOP_UP_RUB) > 0) {
            return Optional.empty();
        }
        WalletTopUpRequest req = topUpRepository.save(WalletTopUpRequest.builder()
                .userId(userId)
                .amountRub(amount)
                .status("pending")
                .createdAt(Instant.now())
                .build());
        String returnUrl = frontendUrl.replaceAll("/$", "") + "/app/wallet?topup=done";
        User user = userRepository.findById(userId).orElse(null);
        Map<String, String> meta = new HashMap<>();
        meta.put("top_up_id", req.getId().toString());
        putCustomerContacts(meta, user);
        meta.put("receipt_description", "Пополнение кошелька Nadoo");
        if (!financeProperties.cardPaymentAllowed(amount)) {
            meta.put("sbp_only", "true");
        }
        // Не передаём save_payment_method: у магазина нет прав на автоплатежи.
        Optional<Map<String, Object>> created = paymentProvider.createPayment(
                        amount, returnUrl, "Пополнение кошелька NADOO", meta)
                .map(p -> {
                    req.setPaymentId(p.paymentId());
                    topUpRepository.save(req);
                    Map<String, Object> m = new HashMap<>();
                    m.put("top_up_id", req.getId().toString());
                    m.put("confirmation_url", p.confirmationUrl());
                    m.put("amount_rub", amount.toPlainString());
                    m.put("status", "pending");
                    if (!financeProperties.cardPaymentAllowed(amount)) {
                        m.put("sbp_only", true);
                        m.put("card_payment_min_rub", financeProperties.cardPaymentMinRub().toPlainString());
                    }
                    return m;
                });
        if (created.isEmpty()) {
            req.setStatus("failed");
            topUpRepository.save(req);
        }
        return created;
    }

    private static void putCustomerContacts(Map<String, String> meta, User user) {
        if (user == null) return;
        if (user.getEmail() != null && !user.getEmail().isBlank()) {
            meta.put("customer_email", user.getEmail().trim());
        }
        if (user.getPhone() != null && !user.getPhone().isBlank()) {
            meta.put("customer_phone", user.getPhone().trim());
        }
    }

    /** Зачисление по успешному платежу (webhook/подтверждение). Идемпотентно по payment_id. */
    @Transactional
    public boolean onTopUpPaymentSucceeded(String paymentId) {
        if (paymentId == null || paymentId.isBlank()) {
            return false;
        }
        Optional<WalletTopUpRequest> opt = topUpRepository.findByPaymentId(paymentId);
        if (opt.isEmpty()) {
            return false;
        }
        WalletTopUpRequest req = opt.get();
        if ("succeeded".equals(req.getStatus())) {
            return true;
        }
        return settleTopUp(req);
    }

    private boolean settleTopUp(WalletTopUpRequest req) {
        User u = userRepository.findByIdForUpdate(req.getUserId()).orElse(null);
        if (u == null) {
            return false;
        }
        u.setBalanceRub(nz(u.getBalanceRub()).add(req.getAmountRub()));
        attachSavedCardFromPayment(u, req.getPaymentId());
        userRepository.save(u);
        req.setStatus("succeeded");
        req.setCompletedAt(Instant.now());
        topUpRepository.save(req);
        walletLedgerService.record(req.getUserId(), req.getAmountRub(), "CREDIT", "WALLET_TOPUP",
                "Пополнение кошелька", null, null);
        log.info("Top-up {} succeeded for user {}: +{} RUB", req.getId(), req.getUserId(), req.getAmountRub());
        return true;
    }

    private void attachSavedCardFromPayment(User u, String paymentId) {
        if (u == null || paymentId == null || paymentId.isBlank()) {
            return;
        }
        paymentProvider.extractSavedPaymentMethod(paymentId).ifPresent(pm -> {
            u.setWalletPaymentMethodId(pm.id());
            if (pm.last4() != null && !pm.last4().isBlank()) {
                u.setWalletCardLast4(pm.last4());
            }
            if (pm.type() != null && !pm.type().isBlank()) {
                u.setWalletCardType(pm.type());
            }
            if (pm.title() != null && !pm.title().isBlank()) {
                u.setWalletCardTitle(pm.title());
            } else if (u.getWalletCardLast4() != null) {
                u.setWalletCardTitle("Карта ···· " + u.getWalletCardLast4());
            }
        });
    }

    public Map<String, Object> walletCardInfo(UUID userId) {
        Map<String, Object> m = new HashMap<>();
        User u = userRepository.findById(userId).orElse(null);
        if (u == null || u.getWalletPaymentMethodId() == null || u.getWalletPaymentMethodId().isBlank()) {
            m.put("attached", false);
            return m;
        }
        m.put("attached", true);
        m.put("payment_method_id", u.getWalletPaymentMethodId());
        m.put("last4", u.getWalletCardLast4());
        m.put("card_type", u.getWalletCardType());
        m.put("title", u.getWalletCardTitle() != null ? u.getWalletCardTitle()
                : (u.getWalletCardLast4() != null ? "Карта ···· " + u.getWalletCardLast4() : "Карта"));
        return m;
    }

    /** Заявка на вывод: сумма сразу удерживается с доступного баланса. */
    @Transactional
    public Optional<Map<String, Object>> createPayoutRequest(UUID userId, BigDecimal amountRub,
                                                             String destinationType, String destination) {
        if (amountRub == null || destinationType == null) {
            return Optional.empty();
        }
        BigDecimal amount = amountRub.setScale(2, RoundingMode.HALF_UP);
        if (amount.compareTo(MIN_PAYOUT_RUB) < 0) {
            return Optional.empty();
        }
        String type = destinationType.trim().toLowerCase();
        if (!"card".equals(type) && !"sbp".equals(type)) {
            return Optional.empty();
        }
        if ("card".equals(type) && !financeProperties.cardPayoutAllowed(amount)) {
            log.warn("Card payout blocked: {} < min {}", amount, financeProperties.cardPayoutMinRub());
            return Optional.empty();
        }
        User u = userRepository.findByIdForUpdate(userId).orElse(null);
        if (u == null) {
            return Optional.empty();
        }
        // Дети не выводят на произвольные реквизиты — только через createChildPayoutRequest.
        if (ChildProfilePolicy.isChildAccount(u)) {
            return Optional.empty();
        }
        String dest = destination != null ? destination.trim() : "";
        if ("card".equals(type) && (dest.isBlank() || dest.length() < 4) && u.getWalletCardLast4() != null) {
            dest = u.getWalletCardLast4();
        }
        if ("card".equals(type) && dest.isBlank() && u.getWalletPaymentMethodId() != null) {
            dest = u.getWalletPaymentMethodId();
        }
        if (dest == null || dest.length() < 4 || dest.length() > 64) {
            return Optional.empty();
        }
        return holdAndCreatePayout(u, amount, type, dest);
    }

    /**
     * Вывод рублей ребёнка (семейные задания) только на карту/СБП, привязанные родителем.
     * Надлики не выводятся.
     */
    @Transactional
    public Optional<Map<String, Object>> createChildPayoutRequest(UUID childId, BigDecimal amountRub) {
        if (amountRub == null) {
            return Optional.empty();
        }
        BigDecimal amount = amountRub.setScale(2, RoundingMode.HALF_UP);
        if (amount.compareTo(MIN_PAYOUT_RUB) < 0) {
            return Optional.empty();
        }
        User u = userRepository.findByIdForUpdate(childId).orElse(null);
        if (u == null || !ChildProfilePolicy.isChildAccount(u)) {
            return Optional.empty();
        }
        if (u.getParentId() == null) {
            return Optional.empty();
        }
        if (!u.isChildCardParentApproved()
                || u.getChildPayoutDestination() == null
                || u.getChildPayoutDestination().isBlank()
                || u.getChildPayoutType() == null
                || u.getChildPayoutType().isBlank()) {
            return Optional.empty();
        }
        String type = u.getChildPayoutType().trim().toLowerCase();
        String dest = u.getChildPayoutDestination().trim();
        if (!"card".equals(type) && !"sbp".equals(type)) {
            return Optional.empty();
        }
        if ("card".equals(type) && !financeProperties.cardPayoutAllowed(amount)) {
            log.warn("Child card payout blocked: {} < min {}", amount, financeProperties.cardPayoutMinRub());
            return Optional.empty();
        }
        // Карта через ЮKassa родителя: destination = yk:<payment_method_id>
        return holdAndCreatePayout(u, amount, type, dest);
    }

    private Optional<Map<String, Object>> holdAndCreatePayout(User u, BigDecimal amount, String type, String dest) {
        if (u.isPayoutCurrentlyPaused()) {
            return Optional.empty();
        }
        UUID userId = u.getId();
        BigDecimal bal = nz(u.getBalanceRub());
        if (bal.compareTo(amount) < 0) {
            return Optional.empty();
        }
        // Chargeback buffer: leave recent earnings (see platform.payout-hold-hours) — soft: require balance after amount still >= 0;
        // processing delay is operational; document in tariffs. Hard block if amount > bal is already above.
        u.setBalanceRub(bal.subtract(amount));
        if ("card".equals(type) && dest.matches("\\d{13,19}")) {
            String last4 = dest.substring(dest.length() - 4);
            u.setWalletCardLast4(last4);
            u.setWalletCardType("bank_card");
            u.setWalletCardTitle("Карта ···· " + last4);
        }
        userRepository.save(u);
        WalletPayoutRequest req = payoutRepository.save(WalletPayoutRequest.builder()
                .userId(userId)
                .amountRub(amount)
                .destinationType(type)
                .destination(maskDestination(type, dest))
                .status("pending")
                .createdAt(Instant.now())
                .build());
        walletLedgerService.record(userId, amount, "DEBIT", "WALLET_PAYOUT_HOLD",
                "Заявка на вывод средств", null, null);
        // Stub-режим (dev): выплата завершается сразу.
        if (paymentProvider.isStubMode()) {
            paymentProvider.createPayout(amount, type, dest, "Вывод средств NADOO", Map.of(
                            "payout_request_id", req.getId().toString()))
                    .ifPresent(p -> {
                        req.setPayoutId(p.payoutId());
                        req.setStatus("completed");
                        req.setProcessedAt(Instant.now());
                        payoutRepository.save(req);
                    });
        }
        return Optional.of(payoutToMap(req));
    }

    /** Пользователь отменяет свою заявку (только pending) — возврат удержанной суммы. */
    @Transactional
    public boolean cancelPayoutRequest(UUID userId, UUID requestId) {
        WalletPayoutRequest req = payoutRepository.findById(requestId).orElse(null);
        if (req == null || !req.getUserId().equals(userId) || !"pending".equals(req.getStatus())) {
            return false;
        }
        refundPayout(req, "cancelled", null);
        return true;
    }

    /** Админ: завершить выплату через провайдера с реальными реквизитами из профиля. */
    @Transactional
    public boolean adminCompletePayout(UUID adminId, UUID requestId) {
        boolean ok = instantPayoutService.completePending(requestId);
        if (ok && adminId != null) {
            WalletPayoutRequest req = payoutRepository.findById(requestId).orElse(null);
            if (req != null) {
                adminAuditService.log(adminId, "payout_complete", null, req.getUserId(), req.getAmountRub(), null,
                        req.getId().toString());
            }
        }
        return ok;
    }

    /** Админ: отклонить заявку — возврат удержанной суммы. */
    @Transactional
    public boolean adminRejectPayout(UUID adminId, UUID requestId, String comment) {
        WalletPayoutRequest req = payoutRepository.findById(requestId).orElse(null);
        if (req == null || !("pending".equals(req.getStatus()) || "processing".equals(req.getStatus()))) {
            return false;
        }
        refundPayout(req, "rejected", comment);
        if (adminId != null) {
            adminAuditService.log(adminId, "payout_reject", null, req.getUserId(), req.getAmountRub(), comment,
                    req.getId().toString());
        }
        return true;
    }

    private void refundPayout(WalletPayoutRequest req, String newStatus, String comment) {
        User u = userRepository.findByIdForUpdate(req.getUserId()).orElse(null);
        if (u != null) {
            u.setBalanceRub(nz(u.getBalanceRub()).add(req.getAmountRub()));
            userRepository.save(u);
            walletLedgerService.record(req.getUserId(), req.getAmountRub(), "CREDIT", "WALLET_PAYOUT_REFUND",
                    "rejected".equals(newStatus) ? "Возврат: заявка на вывод отклонена" : "Возврат: заявка на вывод отменена",
                    null, null);
        }
        req.setStatus(newStatus);
        req.setProcessedAt(Instant.now());
        if (comment != null && !comment.isBlank()) {
            req.setComment(comment.trim());
        }
        payoutRepository.save(req);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> listRequests(UUID userId) {
        List<Map<String, Object>> topUps = new ArrayList<>();
        for (WalletTopUpRequest r : topUpRepository.findByUserIdOrderByCreatedAtDesc(userId)) {
            Map<String, Object> m = new HashMap<>();
            m.put("id", r.getId().toString());
            m.put("amount_rub", r.getAmountRub().toPlainString());
            m.put("status", r.getStatus());
            m.put("created_at", r.getCreatedAt().toString());
            m.put("completed_at", r.getCompletedAt() != null ? r.getCompletedAt().toString() : null);
            topUps.add(m);
        }
        List<Map<String, Object>> payouts = new ArrayList<>();
        for (WalletPayoutRequest r : payoutRepository.findByUserIdOrderByCreatedAtDesc(userId)) {
            payouts.add(payoutToMap(r));
        }
        Map<String, Object> out = new HashMap<>();
        out.put("top_ups", topUps);
        out.put("payouts", payouts);
        return out;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listPendingPayoutsForAdmin() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (WalletPayoutRequest r : payoutRepository.findByStatusOrderByCreatedAtAsc("pending")) {
            Map<String, Object> m = payoutToMap(r);
            m.put("user_id", r.getUserId().toString());
            out.add(m);
        }
        return out;
    }

    private static Map<String, Object> payoutToMap(WalletPayoutRequest r) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", r.getId().toString());
        m.put("amount_rub", r.getAmountRub().toPlainString());
        m.put("destination_type", r.getDestinationType());
        m.put("destination", r.getDestination());
        m.put("status", r.getStatus());
        m.put("comment", r.getComment() != null ? r.getComment() : "");
        m.put("created_at", r.getCreatedAt().toString());
        m.put("processed_at", r.getProcessedAt() != null ? r.getProcessedAt().toString() : null);
        return m;
    }

    /** Реквизиты храним маскированными: только последние 4 символа. */
    private static String maskDestination(String type, String destination) {
        if (destination != null && destination.startsWith("yk:")) {
            String id = destination.substring(3);
            if (id.length() <= 8) return "ЮKassa " + id;
            return "ЮKassa …" + id.substring(id.length() - 4);
        }
        String digits = destination.replaceAll("[^0-9+]", "");
        if (digits.length() <= 4) {
            return digits;
        }
        String tail = digits.substring(digits.length() - 4);
        return ("card".equals(type) ? "**** " : "***") + tail;
    }
}
