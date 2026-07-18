package com.solvehelp.platform.web.payments;

import com.solvehelp.platform.service.EscrowPaymentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/**
 * Webhook номинального счёта Сбера («Безопасные сделки»).
 * TODO(owner): проверка подписи после подключения Sber API.
 */
@Slf4j
@RestController
@RequestMapping("/payments")
@RequiredArgsConstructor
public class SberEscrowWebhookController {

    private final EscrowPaymentService escrowPaymentService;

    @PostMapping("/sber-escrow-webhook")
    public ResponseEntity<Void> webhook(@RequestBody Map<String, Object> payload) {
        Object dealIdObj = payload.get("deal_id");
        Object paymentIdObj = payload.get("payment_id");
        Object statusObj = payload.get("status");
        if (dealIdObj == null) {
            return ResponseEntity.badRequest().build();
        }
        String status = statusObj != null ? statusObj.toString() : "";
        if ("held".equalsIgnoreCase(status) || "RUN".equalsIgnoreCase(status)
                || "succeeded".equalsIgnoreCase(status) || "DONE".equalsIgnoreCase(status)) {
            UUID dealId = UUID.fromString(dealIdObj.toString());
            String paymentId = paymentIdObj != null ? paymentIdObj.toString() : null;
            if (escrowPaymentService.onHoldSucceeded(dealId, paymentId)) {
                return ResponseEntity.ok().build();
            }
        }
        return ResponseEntity.ok().build();
    }
}
