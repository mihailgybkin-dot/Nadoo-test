package com.solvehelp.platform.web.payments;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import com.solvehelp.platform.payment.SberNominalAccountClient;
import com.solvehelp.platform.service.EscrowPaymentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
@RestController
@RequestMapping("/escrow")
@RequiredArgsConstructor
public class EscrowController {

    private final EscrowPaymentService escrowPaymentService;
    private final SberNominalAccountClient sberNominalAccountClient;
    private final EscrowPaymentProperties escrowProperties;

    /** Публичный статус интеграции (без секретов) — для проверки деплоя. */
    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> status() {
        return ResponseEntity.ok(escrowPaymentService.escrowStatus());
    }

    /**
     * Одноразовый bootstrap signup на тестовом стенде (только ADMIN JWT).
     * После получения ID сохраните его в env и перезапустите backend.
     */
    @PostMapping("/sber/bootstrap-signup")
    public ResponseEntity<Map<String, Object>> bootstrapSignup(
            @RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (escrowProperties.sberNominalAccountConfigured()) {
            m.put("ok", false);
            m.put("error", "already_configured");
            m.put("nominal_account_id", escrowProperties.sberNominalAccountId());
            m.put("message", "SBER_NOMINAL_ACCOUNT_ID уже задан.");
            return ResponseEntity.badRequest().body(m);
        }
        String accountNumber = body != null && body.get("nominal_account_number") != null
                ? body.get("nominal_account_number").toString().replaceAll("\\D", "")
                : "";
        if (accountNumber.length() < 20) {
            String cid = escrowProperties.sberClientId() != null
                    ? escrowProperties.sberClientId().replaceAll("\\D", "") : "26690";
            accountNumber = ("40702810" + cid + "000000000000").substring(0, 20);
        }
        try {
            var result = sberNominalAccountClient.signup(accountNumber);
            if (result.isEmpty()) {
                m.put("ok", false);
                m.put("error", "signup_empty");
                m.put("account_number_used", accountNumber);
                return ResponseEntity.status(502).body(m);
            }
            m.put("ok", true);
            m.put("nominal_account_id", result.get());
            m.put("account_number_used", accountNumber);
            m.put("message", "Сохраните nominal_account_id в SBER_NOMINAL_ACCOUNT_ID");
            log.info("Sber bootstrap signup -> {}", result.get());
            return ResponseEntity.ok(m);
        } catch (Exception e) {
            log.warn("Sber bootstrap signup failed: {}", e.getMessage());
            m.put("ok", false);
            m.put("error", "signup_failed");
            m.put("message", e.getMessage());
            m.put("account_number_used", accountNumber);
            return ResponseEntity.status(502).body(m);
        }
    }
}
