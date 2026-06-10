package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Subscription;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.payment.YooKassaClient;
import com.solvehelp.platform.repository.SubscriptionRepository;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class SubscriptionService {

    private static final BigDecimal LEGAL_SUBSCRIPTION_RUB = new BigDecimal("299.00");

    private final SubscriptionRepository subscriptionRepository;
    private final UserRepository userRepository;
    private final YooKassaClient yooKassaClient;
    private final VerificationLevelService verificationLevelService;

    @Value("${app.frontend-url:http://localhost:3000}")
    private String frontendUrl;

    @Transactional
    public Optional<Map<String, Object>> startLegalSubscription(UUID userId) {
        User u = userRepository.findById(userId).orElse(null);
        if (u == null) return Optional.empty();
        Map<String, String> meta = new HashMap<>();
        meta.put("subscription", "legal_entity");
        meta.put("user_id", userId.toString());
        String returnUrl = frontendUrl.replaceAll("/$", "") + "/app/profile?subscription=done";
        return yooKassaClient.createPayment(
                LEGAL_SUBSCRIPTION_RUB,
                returnUrl,
                "Подписка Nadoo — кабинет юрлица (299 ₽/мес)",
                meta
        ).map(r -> {
            Subscription sub = subscriptionRepository.save(Subscription.builder()
                    .userId(userId)
                    .status("pending")
                    .amountRub(LEGAL_SUBSCRIPTION_RUB)
                    .yookassaPaymentId(r.paymentId())
                    .createdAt(Instant.now())
                    .build());
            return Map.<String, Object>of(
                    "subscription_id", sub.getId().toString(),
                    "confirmation_url", r.confirmationUrl(),
                    "amount_rub", LEGAL_SUBSCRIPTION_RUB.toPlainString()
            );
        });
    }

    @Transactional
    public void activateFromPayment(UUID userId, String paymentId) {
        subscriptionRepository.findFirstByUserIdAndStatusOrderByCreatedAtDesc(userId, "pending")
                .ifPresent(sub -> {
                    if (paymentId != null && sub.getYookassaPaymentId() != null
                            && !paymentId.equals(sub.getYookassaPaymentId())) {
                        return;
                    }
                    activateSubscription(sub, userId);
                });
    }

    /** Подтверждение после возврата с ЮKassa (return URL) или stub-режима dev. */
    @Transactional
    public Map<String, Object> confirmPendingPayment(UUID userId, String paymentId) {
        var active = subscriptionRepository.findFirstByUserIdAndStatusOrderByCreatedAtDesc(userId, "active");
        if (active.isPresent()) {
            return subscriptionStatus(userId);
        }
        subscriptionRepository.findFirstByUserIdAndStatusOrderByCreatedAtDesc(userId, "pending")
                .ifPresent(sub -> {
                    if (paymentId == null || paymentId.isBlank()
                            || sub.getYookassaPaymentId() == null
                            || paymentId.equals(sub.getYookassaPaymentId())
                            || (sub.getYookassaPaymentId() != null && sub.getYookassaPaymentId().startsWith("stub-"))) {
                        activateSubscription(sub, userId);
                    }
                });
        return subscriptionStatus(userId);
    }

    public Map<String, Object> subscriptionStatus(UUID userId) {
        Map<String, Object> m = new HashMap<>();
        m.put("has_active_subscription", verificationLevelService.hasActiveLegalSubscription(userId));
        subscriptionRepository.findFirstByUserIdAndStatusOrderByCreatedAtDesc(userId, "active")
                .ifPresent(sub -> {
                    m.put("status", sub.getStatus());
                    m.put("period_end", sub.getPeriodEnd() != null ? sub.getPeriodEnd().toString() : null);
                    m.put("amount_rub", sub.getAmountRub() != null ? sub.getAmountRub().toPlainString() : null);
                });
        if (!m.containsKey("status")) {
            subscriptionRepository.findFirstByUserIdAndStatusOrderByCreatedAtDesc(userId, "pending")
                    .ifPresent(sub -> m.put("status", sub.getStatus()));
        }
        userRepository.findById(userId).ifPresent(u -> {
            m.put("verification_level", u.getVerificationLevel() != null ? u.getVerificationLevel() : 1);
            m.put("account_type", u.getAccountType() != null ? u.getAccountType() : "individual");
        });
        return m;
    }

    private void activateSubscription(Subscription sub, UUID userId) {
        Instant now = Instant.now();
        sub.setStatus("active");
        sub.setPeriodStart(now);
        sub.setPeriodEnd(now.plus(30, ChronoUnit.DAYS));
        subscriptionRepository.save(sub);
        userRepository.findById(userId).ifPresent(u -> {
            u.setAccountType("legal_entity");
            u.setVerificationLevel(VerificationLevelService.LEVEL_LEGAL);
            userRepository.save(u);
        });
    }
}
