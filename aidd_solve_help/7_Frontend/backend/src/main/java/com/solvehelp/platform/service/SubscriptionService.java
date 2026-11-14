package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.Subscription;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.payment.PaymentProvider;
import com.solvehelp.platform.payment.paygine.PaygineKubyshkaClient;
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

    public static final BigDecimal PREMIUM_SUBSCRIPTION_RUB = new BigDecimal("199.00");

    private final SubscriptionRepository subscriptionRepository;
    private final UserRepository userRepository;
    private final PaymentProvider paymentProvider;
    private final PaygineKubyshkaClient paygineKubyshkaClient;
    private final VerificationLevelService verificationLevelService;

    @Value("${app.frontend-url:http://localhost:3000}")
    private String frontendUrl;

    @Transactional
    public Optional<Map<String, Object>> startLegalSubscription(UUID userId) {
        User u = userRepository.findById(userId).orElse(null);
        if (u == null) return Optional.empty();
        int level = u.getVerificationLevel() != null ? u.getVerificationLevel() : 1;
        if (level < VerificationLevelService.LEVEL_IDENTIFIED) {
            return Optional.of(Map.of(
                    "ok", false,
                    "error", "verification_required",
                    "message", "Сначала пройдите верификацию уровня 2, затем оформите подписку"
            ));
        }
        if (verificationLevelService.hasActiveLegalSubscription(userId)) {
            return Optional.of(Map.of(
                    "ok", true,
                    "has_active_subscription", true,
                    "message", "Подписка уже активна",
                    "verification_level", Math.max(level, VerificationLevelService.LEVEL_LEGAL)
            ));
        }
        Map<String, String> meta = new HashMap<>();
        meta.put("subscription", "premium");
        meta.put("user_id", userId.toString());
        meta.put("receipt_description", "Подписка Nadoo 199 руб/мес");
        if (u.getEmail() != null && !u.getEmail().isBlank()) {
            meta.put("customer_email", u.getEmail().trim());
        }
        if (u.getPhone() != null && !u.getPhone().isBlank()) {
            meta.put("customer_phone", u.getPhone().trim());
        }
        if (!meta.containsKey("customer_email") && !meta.containsKey("customer_phone")) {
            return Optional.of(Map.of(
                    "ok", false,
                    "error", "customer_contact_required",
                    "message", "Для оплаты укажите email или телефон в профиле (нужен для чека 54-ФЗ)"
            ));
        }
        if (!paygineKubyshkaClient.isConfigured()) {
            return Optional.of(Map.of(
                    "ok", false,
                    "error", "paygine_required",
                    "message", "Оплата подписки сейчас только через Paygine"
            ));
        }
        String returnUrl = frontendUrl.replaceAll("/$", "") + "/app/profile?subscription=done";
        String failUrl = frontendUrl.replaceAll("/$", "") + "/app/profile?subscription=fail";
        var registered = paygineKubyshkaClient.register(
                PREMIUM_SUBSCRIPTION_RUB,
                "Nadoo subscription 199 RUB",
                "sub-" + userId,
                returnUrl,
                failUrl,
                null);
        if (registered.isEmpty()) {
            return Optional.empty();
        }
        String orderId = registered.get().orderId();
        Subscription sub = subscriptionRepository.save(Subscription.builder()
                .userId(userId)
                .status("pending")
                .amountRub(PREMIUM_SUBSCRIPTION_RUB)
                .yookassaPaymentId(orderId)
                .createdAt(Instant.now())
                .build());
        return Optional.of(Map.of(
                "ok", true,
                "subscription_id", sub.getId().toString(),
                "confirmation_url", paygineKubyshkaClient.purchaseRedirectUrl(orderId),
                "amount_rub", PREMIUM_SUBSCRIPTION_RUB.toPlainString()
        ));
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

    /**
     * Подтверждение после возврата с ЮKassa (return URL).
     * Подписка активируется ТОЛЬКО если платёж реально подтверждён провайдером.
     */
    @Transactional
    public Map<String, Object> confirmPendingPayment(UUID userId, String paymentId) {
        var active = subscriptionRepository.findFirstByUserIdAndStatusOrderByCreatedAtDesc(userId, "active");
        if (active.isPresent()) {
            return subscriptionStatus(userId);
        }
        subscriptionRepository.findFirstByUserIdAndStatusOrderByCreatedAtDesc(userId, "pending")
                .ifPresent(sub -> {
                    String pid = sub.getYookassaPaymentId();
                    if (pid == null || pid.isBlank()) {
                        return;
                    }
                    if (paymentId != null && !paymentId.isBlank() && !paymentId.equals(pid)) {
                        return;
                    }
                    boolean paid = paygineKubyshkaClient.orderLooksPaid(pid)
                            || "succeeded".equals(paymentProvider.checkPaymentStatus(pid).orElse(null));
                    if (paid) {
                        activateSubscription(sub, userId);
                    }
                });
        return subscriptionStatus(userId);
    }

    public Map<String, Object> subscriptionStatus(UUID userId) {
        verificationLevelService.syncLegalLevelFromSubscription(userId);
        Map<String, Object> m = new HashMap<>();
        m.put("has_active_subscription", verificationLevelService.hasActiveLegalSubscription(userId));
        m.put("price_rub", PREMIUM_SUBSCRIPTION_RUB.toPlainString());
        m.put("monthly_listing_limit", VerificationLevelService.MONTHLY_LISTING_LIMIT);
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
            int level = u.getVerificationLevel() != null ? u.getVerificationLevel() : 1;
            if (level >= VerificationLevelService.LEVEL_IDENTIFIED) {
                u.setVerificationLevel(VerificationLevelService.LEVEL_LEGAL);
                userRepository.save(u);
            }
        });
    }
}
