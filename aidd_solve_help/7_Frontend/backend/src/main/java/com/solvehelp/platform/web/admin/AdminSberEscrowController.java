package com.solvehelp.platform.web.admin;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import com.solvehelp.platform.payment.SberNominalAccountClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Админ-операции для подключения Sber «Безопасные сделки» (signup / проверка).
 */
@Slf4j
@RestController
@RequestMapping("/admin/escrow/sber")
@RequiredArgsConstructor
@PreAuthorize("hasRole('ADMIN')")
public class AdminSberEscrowController {

    private final SberNominalAccountClient sberClient;
    private final EscrowPaymentProperties properties;

    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("configured", sberClient.isConfigured());
        m.put("stub_mode", sberClient.isStubMode());
        m.put("can_sign", sberClient.canSignPosts());
        m.put("scheme", properties.sberScheme());
        m.put("client_id", properties.sberClientId());
        m.put("api_url", properties.sberApiUrl());
        m.put("nominal_account_id", properties.sberNominalAccountId());
        m.put("cert_path", properties.sberCertPath());
        m.put("cert_exists", properties.sberCertPath() != null
                && Files.exists(Path.of(properties.sberCertPath())));
        return ResponseEntity.ok(m);
    }

    /**
     * Разовая регистрация площадки на стенде.
     * Body optional: { "nominal_account_number": "40702810..." }
     * На IFT можно сгенерировать тестовый номер (маска р/с).
     */
    @PostMapping("/signup")
    public ResponseEntity<Map<String, Object>> signup(@AuthenticationPrincipal UUID adminId,
                                                      @RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> m = new LinkedHashMap<>();
        if (adminId == null) {
            return ResponseEntity.status(401).build();
        }
        String accountNumber = body != null && body.get("nominal_account_number") != null
                ? body.get("nominal_account_number").toString().replaceAll("\\D", "")
                : "";
        if (accountNumber.length() < 20) {
            // Тестовый номер: 40702 + clientId padded + random-ish digits (маска р/с)
            String cid = properties.sberClientId() != null ? properties.sberClientId().replaceAll("\\D", "") : "26690";
            String base = ("40702810" + cid + "000000000000").substring(0, 20);
            accountNumber = base;
        }
        try {
            var result = sberClient.signup(accountNumber);
            if (result.isEmpty()) {
                m.put("ok", false);
                m.put("error", "signup_empty");
                m.put("message", "Sber signup вернул пустой ответ. Проверьте токен/подпись/логи.");
                m.put("account_number_used", accountNumber);
                return ResponseEntity.status(502).body(m);
            }
            String nominalId = result.get();
            m.put("ok", true);
            m.put("nominal_account_id", nominalId);
            m.put("account_number_used", accountNumber);
            m.put("message", "Сохраните nominal_account_id в SBER_NOMINAL_ACCOUNT_ID и перезапустите backend.");
            log.info("Sber signup by admin {} -> nominalAccountId={}", adminId, nominalId);
            return ResponseEntity.ok(m);
        } catch (Exception e) {
            log.warn("Sber signup failed: {}", e.getMessage());
            m.put("ok", false);
            m.put("error", "signup_failed");
            m.put("message", e.getMessage());
            m.put("account_number_used", accountNumber);
            return ResponseEntity.status(502).body(m);
        }
    }
}
