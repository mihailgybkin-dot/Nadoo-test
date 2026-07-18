package com.solvehelp.platform.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.solvehelp.platform.config.SmsProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Отправка SMS-кодов через <a href="https://sms.ru/api">SMS.ru</a>.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnExpression("${app.sms.enabled:false} == true && ${app.sms.stub-mode:false} == false")
public class SmsRuGateway implements SmsGateway {

    private final RestTemplate restTemplate;
    private final SmsProperties smsProperties;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Override
    public void sendCode(String phone, String code) {
        if (!smsProperties.isConfigured()) {
            throw new SmsNotConfiguredException();
        }
        String to = normalizePhone(phone);
        String message = "Код подтверждения Nadoo: " + code;
        String baseUrl = smsProperties.getApiUrl().replaceAll("/+$", "");
        UriComponentsBuilder builder = UriComponentsBuilder
                .fromUriString(baseUrl + "/sms/send")
                .queryParam("api_id", smsProperties.getApiKey())
                .queryParam("to", to)
                .queryParam("msg", message)
                .queryParam("json", 1);
        if (smsProperties.getSender() != null && !smsProperties.getSender().isBlank()) {
            builder.queryParam("from", smsProperties.getSender().trim());
        }
        String url = builder.build().encode().toUriString();
        try {
            String body = restTemplate.getForObject(url, String.class);
            if (!isSuccess(body, to)) {
                log.error("SMS.ru rejected send to {}: {}", maskPhone(to), body);
                throw new RuntimeException("Не удалось отправить SMS");
            }
            log.info("SMS code sent via SMS.ru to {}", maskPhone(to));
        } catch (RestClientException e) {
            log.error("SMS.ru request failed for {}", maskPhone(to), e);
            throw new RuntimeException("Не удалось отправить SMS", e);
        }
    }

    private boolean isSuccess(String body, String to) {
        if (body == null || body.isBlank()) {
            return false;
        }
        try {
            JsonNode root = objectMapper.readTree(body);
            String status = root.path("status").asText("");
            if ("OK".equalsIgnoreCase(status) && root.path("status_code").asInt(0) == 100) {
                JsonNode perPhone = root.path("sms").path(to);
                if (perPhone.isMissingNode()) {
                    return true;
                }
                return "OK".equalsIgnoreCase(perPhone.path("status").asText())
                        && perPhone.path("status_code").asInt(0) == 100;
            }
            return false;
        } catch (Exception e) {
            log.warn("Unexpected SMS.ru response: {}", body);
            return false;
        }
    }

    static String normalizePhone(String phone) {
        if (phone == null) {
            throw new IllegalArgumentException("phone required");
        }
        String digits = phone.replaceAll("\\D", "");
        if (digits.length() == 11 && digits.startsWith("8")) {
            digits = "7" + digits.substring(1);
        }
        if (digits.length() == 10) {
            digits = "7" + digits;
        }
        if (digits.length() < 10 || digits.length() > 15) {
            throw new IllegalArgumentException("invalid phone");
        }
        return digits;
    }

    private static String maskPhone(String phone) {
        if (phone == null || phone.length() < 4) {
            return "***";
        }
        return phone.substring(0, Math.min(4, phone.length())) + "***" + phone.substring(phone.length() - 2);
    }
}
