package com.solvehelp.platform.web.auth;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * OAuth redirect_uri для Sber API: https://api.nadoo.ru/v1/auth/sber/callback
 * Принимает authorization code и обменивает на access/refresh (логирует факт успеха без секретов).
 */
@Slf4j
@RestController
@RequestMapping("/auth/sber")
@RequiredArgsConstructor
public class SberAuthCallbackController {

    private final EscrowPaymentProperties properties;

    @GetMapping("/callback")
    public ResponseEntity<?> callback(@RequestParam(required = false) String code,
                                      @RequestParam(required = false) String state,
                                      @RequestParam(required = false) String error,
                                      @RequestParam(value = "error_description", required = false) String errorDescription) {
        Map<String, Object> body = new LinkedHashMap<>();
        if (error != null && !error.isBlank()) {
            body.put("ok", false);
            body.put("error", error);
            body.put("error_description", errorDescription);
            return ResponseEntity.badRequest().body(body);
        }
        if (code == null || code.isBlank()) {
            body.put("ok", true);
            body.put("message", "Sber redirect_uri активен. Передайте ?code=... после авторизации в СберБизнес.");
            body.put("client_id", properties.sberClientId());
            return ResponseEntity.ok(body);
        }

        if (properties.sberClientSecret() == null || properties.sberClientSecret().isBlank()) {
            body.put("ok", false);
            body.put("error", "missing_client_secret");
            body.put("message", "SBER_CLIENT_SECRET не задан на сервере — обмен code→token невозможен.");
            body.put("code_received", true);
            body.put("state", state);
            return ResponseEntity.status(503).body(body);
        }

        try {
            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("grant_type", "authorization_code");
            form.add("code", code);
            form.add("client_id", properties.sberClientId());
            form.add("client_secret", properties.sberClientSecret());
            form.add("redirect_uri", "https://api.nadoo.ru/v1/auth/sber/callback");

            String rq = UUID.randomUUID().toString().replace("-", "");
            String raw = RestClient.builder().build()
                    .post()
                    .uri(properties.sberTokenUrl())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .accept(MediaType.APPLICATION_JSON)
                    .header("RqUID", rq)
                    .body(form)
                    .retrieve()
                    .body(String.class);

            boolean hasAccess = raw != null && raw.contains("access_token");
            log.info("Sber OAuth code exchange ok={} RqUID={} state={}", hasAccess, rq, state);
            body.put("ok", hasAccess);
            body.put("message", hasAccess
                    ? "Токены получены. Сохраните access/refresh из ответа кабинета или обновите SBER_ACCESS_TOKEN на сервере."
                    : "Ответ token endpoint без access_token");
            body.put("rq_uid", rq);
            // Не возвращаем сами токены в HTTP-ответ наружу.
            return ResponseEntity.ok(body);
        } catch (Exception e) {
            log.warn("Sber OAuth callback exchange failed: {}", e.getMessage());
            body.put("ok", false);
            body.put("error", "token_exchange_failed");
            body.put("message", e.getMessage());
            return ResponseEntity.status(502).body(body);
        }
    }
}
