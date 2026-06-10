package com.solvehelp.platform.web.payments;

import com.solvehelp.platform.service.DealsService;
import com.solvehelp.platform.service.SubscriptionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/**
 * Принимает вебхуки от ЮKassa при смене статуса платежа.
 * Документация: https://yookassa.ru/developers/using-api/webhooks
 */
@Slf4j
@RestController
@RequestMapping("/payments")
@RequiredArgsConstructor
public class YooKassaWebhookController {

    private final DealsService dealsService;
    private final SubscriptionService subscriptionService;

    @PostMapping("/yookassa-webhook")
    public ResponseEntity<Void> yookassaWebhook(@RequestBody Map<String, Object> payload) {
        try {
            String event = (String) payload.get("event");
            if (!"payment.succeeded".equals(event)) {
                return ResponseEntity.ok().build();
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> object = (Map<String, Object>) payload.get("object");
            if (object == null) return ResponseEntity.ok().build();
            String status = (String) object.get("status");
            if (!"succeeded".equals(status)) return ResponseEntity.ok().build();
            String paymentId = object.get("id") != null ? object.get("id").toString() : null;

            @SuppressWarnings("unchecked")
            Map<String, Object> metadata = (Map<String, Object>) object.get("metadata");
            if (metadata == null) return ResponseEntity.ok().build();

            Object subscriptionFlag = metadata.get("subscription");
            if ("legal_entity".equals(subscriptionFlag)) {
                Object userIdObj = metadata.get("user_id");
                if (userIdObj != null) {
                    UUID userId = UUID.fromString(userIdObj.toString());
                    subscriptionService.activateFromPayment(userId, paymentId);
                    log.info("Legal subscription activated for user {} after YooKassa payment", userId);
                }
                return ResponseEntity.ok().build();
            }

            Object dealIdObj = metadata.get("deal_id");
            if (dealIdObj == null) return ResponseEntity.ok().build();

            UUID dealId = UUID.fromString(dealIdObj.toString());
            if (dealsService.onYooKassaPaymentSucceeded(dealId)) {
                log.info("Deal {} activated after YooKassa payment", dealId);
            }
        } catch (Exception e) {
            log.warn("YooKassa webhook parse error", e);
        }
        return ResponseEntity.ok().build();
    }
}
