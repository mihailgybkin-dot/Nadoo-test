package com.solvehelp.platform.web.payments;

import com.solvehelp.platform.service.EscrowPaymentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/**
 * Webhook номинального счёта Modulbank (заглушка до подключения API).
 */
@Slf4j
@RestController
@RequestMapping("/payments")
@RequiredArgsConstructor
public class ModulbankEscrowWebhookController {

    private final EscrowPaymentService escrowPaymentService;

    /**
     * POST /payments/modulbank-escrow-webhook
     * TODO(owner): проверка подписи Modulbank после получения документации API.
     */
    @PostMapping("/modulbank-escrow-webhook")
    public ResponseEntity<Void> webhook(@RequestBody Map<String, Object> payload) {
        Object dealIdObj = payload.get("deal_id");
        Object paymentIdObj = payload.get("payment_id");
        Object statusObj = payload.get("status");
        if (dealIdObj == null || paymentIdObj == null) {
            return ResponseEntity.badRequest().build();
        }
        String status = statusObj != null ? statusObj.toString() : "";
        if ("held".equalsIgnoreCase(status) || "succeeded".equalsIgnoreCase(status)) {
            UUID dealId = UUID.fromString(dealIdObj.toString());
            if (escrowPaymentService.onHoldSucceeded(dealId, paymentIdObj.toString())) {
                return ResponseEntity.ok().build();
            }
        }
        return ResponseEntity.ok().build();
    }
}
