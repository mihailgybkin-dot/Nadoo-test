package com.solvehelp.platform.service;

import com.solvehelp.platform.config.EmailProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

/**
 * Отправка email через HTTPS-релей на REG.RU (когда VPS блокирует исходящий SMTP).
 */
@Slf4j
@Component
@Profile("!dev")
@RequiredArgsConstructor
@ConditionalOnProperty(prefix = "app.email", name = "relay-url")
public class RelayEmailSender {

    private final RestTemplate restTemplate;
    private final EmailProperties emailProperties;

    public void sendVerificationCode(String toEmail, String code) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(emailProperties.getRelaySecret());
        HttpEntity<Map<String, String>> request = new HttpEntity<>(Map.of(
                "to", toEmail,
                "code", code
        ), headers);
        try {
            ResponseEntity<Map> response = restTemplate.postForEntity(
                    emailProperties.getRelayUrl(),
                    request,
                    Map.class
            );
            Object ok = response.getBody() != null ? response.getBody().get("ok") : null;
            if (!response.getStatusCode().is2xxSuccessful() || !Boolean.TRUE.equals(ok)) {
                throw new EmailDeliveryException("Не удалось отправить письмо на email. Попробуйте позже.");
            }
            log.info("Verification email relayed to {}", maskEmail(toEmail));
        } catch (RestClientException e) {
            log.error("Email relay failed for {}", maskEmail(toEmail), e);
            throw new EmailDeliveryException("Не удалось отправить письмо на email. Попробуйте позже.", e);
        }
    }

    private static String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 1) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
