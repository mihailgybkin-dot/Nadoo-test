package com.solvehelp.platform.web.payments;

import com.solvehelp.platform.payment.PaymentProvider;
import com.solvehelp.platform.service.DealsService;
import com.solvehelp.platform.service.EscrowPaymentService;
import com.solvehelp.platform.service.SubscriptionService;
import com.solvehelp.platform.service.WalletPaymentsService;
import com.solvehelp.platform.payment.SberNominalEscrowProvider;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/**
 * Принимает вебхуки от ЮKassa при смене статуса платежа.
 * Документация: https://yookassa.ru/developers/using-api/webhooks
 *
 * Защита (работает сразу после заполнения ключей, без изменений кода):
 * 1) если провайдер не настроен (нет YUKASSA_SHOP_ID/YUKASSA_SECRET_KEY и stub выключен) — 503;
 * 2) запрос принимается только с официальных IP-диапазонов ЮKassa (с учётом X-Forwarded-For);
 * 3) перед любым действием статус платежа перепроверяется запросом к API ЮKassa —
 *    поддельный payload без реального succeeded-платежа эффекта не имеет.
 *
 * TODO(owner): подключить ЮKassa — заполнить env YUKASSA_SHOP_ID, YUKASSA_SECRET_KEY,
 * YUKASSA_WEBHOOK_SECRET и зарегистрировать URL вебхука в личном кабинете ЮKassa.
 */
@Slf4j
@RestController
@RequestMapping("/payments")
@RequiredArgsConstructor
public class YooKassaWebhookController {

    private final DealsService dealsService;
    private final EscrowPaymentService escrowPaymentService;
    private final SubscriptionService subscriptionService;
    private final WalletPaymentsService walletPaymentsService;
    private final PaymentProvider paymentProvider;

    @PostMapping("/yookassa-webhook")
    public ResponseEntity<Void> yookassaWebhook(@RequestBody Map<String, Object> payload,
                                                HttpServletRequest request) {
        // 1. Провайдер не настроен — эндпоинт закрыт.
        if (!paymentProvider.isConfigured() && !paymentProvider.isStubMode()) {
            log.warn("YooKassa webhook rejected: provider is not configured");
            return ResponseEntity.status(503).build();
        }

        // 2. Источник запроса — только официальные IP ЮKassa.
        String remoteIp = resolveClientIp(request);
        if (!paymentProvider.isTrustedWebhookSource(remoteIp)) {
            log.warn("YooKassa webhook rejected: untrusted source IP {}", remoteIp);
            return ResponseEntity.status(403).build();
        }

        try {
            String event = (String) payload.get("event");
            if (!"payment.succeeded".equals(event)) {
                return ResponseEntity.ok().build();
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> object = (Map<String, Object>) payload.get("object");
            if (object == null) return ResponseEntity.ok().build();
            String paymentId = object.get("id") != null ? object.get("id").toString() : null;
            if (paymentId == null || paymentId.isBlank()) {
                return ResponseEntity.ok().build();
            }

            // 3. Перепроверка статуса платежа у провайдера: верим только API, не payload.
            String verifiedStatus = paymentProvider.checkPaymentStatus(paymentId).orElse(null);
            if (!"succeeded".equals(verifiedStatus)) {
                log.warn("YooKassa webhook ignored: payment {} status {} (not succeeded)", paymentId, verifiedStatus);
                return ResponseEntity.ok().build();
            }

            @SuppressWarnings("unchecked")
            Map<String, Object> metadata = (Map<String, Object>) object.get("metadata");
            if (metadata == null) return ResponseEntity.ok().build();

            // Пополнение кошелька.
            Object topUpIdObj = metadata.get("top_up_id");
            if (topUpIdObj != null) {
                if (walletPaymentsService.onTopUpPaymentSucceeded(paymentId)) {
                    log.info("Wallet top-up credited after YooKassa payment {}", paymentId);
                }
                return ResponseEntity.ok().build();
            }

            // Подписка уровня 3 (premium; legacy: legal_entity).
            Object subscriptionFlag = metadata.get("subscription");
            if ("premium".equals(subscriptionFlag) || "legal_entity".equals(subscriptionFlag)) {
                Object userIdObj = metadata.get("user_id");
                if (userIdObj != null) {
                    UUID userId = UUID.fromString(userIdObj.toString());
                    subscriptionService.activateFromPayment(userId, paymentId);
                    log.info("Premium subscription activated for user {} after YooKassa payment", userId);
                }
                return ResponseEntity.ok().build();
            }

            // Оплата сделки через номинальный эскроу (ЮKassa → номинальный счёт).
            Object flow = metadata.get("flow");
            Object dealIdObj = metadata.get("deal_id");
            if (dealIdObj != null && SberNominalEscrowProvider.METADATA_FLOW.equals(flow)) {
                UUID dealId = UUID.fromString(dealIdObj.toString());
                if (escrowPaymentService.onHoldSucceeded(dealId, paymentId)) {
                    log.info("Deal {} escrow held after YooKassa payment {}", dealId, paymentId);
                }
                return ResponseEntity.ok().build();
            }

            // Legacy: прямая оплата сделки (устарело).
            if (dealIdObj == null) return ResponseEntity.ok().build();

            UUID dealId = UUID.fromString(dealIdObj.toString());
            if (dealsService.onYooKassaPaymentSucceeded(dealId, paymentId)) {
                log.info("Deal {} activated after YooKassa payment", dealId);
            }
        } catch (Exception e) {
            log.warn("YooKassa webhook parse error", e);
        }
        return ResponseEntity.ok().build();
    }

    /** Реальный IP клиента: первый адрес X-Forwarded-For (за nginx) либо remote address. */
    private static String resolveClientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
