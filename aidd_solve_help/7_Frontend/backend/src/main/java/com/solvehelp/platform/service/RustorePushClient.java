package com.solvehelp.platform.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.Map;

/**
 * Отправка пуша через RuStore. Без project id и сервисного токена из консоли ничего не уходит.
 */
@Slf4j
@Component
public class RustorePushClient {

    private final RestTemplate restTemplate = new RestTemplate();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${app.push.rustore.project-id:}")
    private String projectId;

    @Value("${app.push.rustore.service-token:}")
    private String serviceToken;

    public boolean isConfigured() {
        return projectId != null && !projectId.isBlank()
                && serviceToken != null && !serviceToken.isBlank();
    }

    public void send(String deviceToken, String title, String body) {
        if (!isConfigured() || deviceToken == null || deviceToken.isBlank()) {
            return;
        }
        String url = "https://vkpns.rustore.ru/v1/projects/" + projectId.trim() + "/messages:send";
        Map<String, Object> payload = Map.of(
                "message", Map.of(
                        "token", deviceToken.trim(),
                        "notification", Map.of(
                                "title", title == null ? "Nadoo" : title,
                                "body", body == null ? "" : body
                        )
                )
        );
        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.setBearerAuth(serviceToken.trim());
            restTemplate.postForEntity(url, new HttpEntity<>(objectMapper.writeValueAsString(payload), headers), String.class);
        } catch (Exception e) {
            log.warn("RuStore push failed: {}", e.getMessage());
        }
    }
}
