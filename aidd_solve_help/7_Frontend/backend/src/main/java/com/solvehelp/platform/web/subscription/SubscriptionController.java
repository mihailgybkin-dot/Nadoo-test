package com.solvehelp.platform.web.subscription;

import com.solvehelp.platform.service.SubscriptionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/subscriptions")
@RequiredArgsConstructor
public class SubscriptionController {

    private final SubscriptionService subscriptionService;

    @PostMapping("/legal/start")
    public ResponseEntity<Map<String, Object>> startLegal(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        return subscriptionService.startLegalSubscription(userId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.badRequest().body(Map.of("ok", false, "message", "Не удалось создать платёж")));
    }

    @GetMapping("/legal/status")
    public ResponseEntity<Map<String, Object>> legalStatus(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(subscriptionService.subscriptionStatus(userId));
    }

    @PostMapping("/legal/confirm")
    public ResponseEntity<Map<String, Object>> confirmLegal(@AuthenticationPrincipal UUID userId,
                                                            @RequestBody(required = false) Map<String, String> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        String paymentId = body != null ? body.get("payment_id") : null;
        return ResponseEntity.ok(subscriptionService.confirmPendingPayment(userId, paymentId));
    }
}
