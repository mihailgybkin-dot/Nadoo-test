package com.solvehelp.platform.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Клиент API ЮKassa (YooKassa) v3 для создания платежей.
 * Документация: https://yookassa.ru/developers/api
 */
@Slf4j
@Component
public class YooKassaClient {

    private static final String PAYMENTS_PATH = "/payments";

    private final RestTemplate restTemplate = new RestTemplate();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${app.payment.yookassa.shop-id:}")
    private String shopId;

    @Value("${app.payment.yookassa.secret-key:}")
    private String secretKey;

    @Value("${app.payment.yookassa.api-url:https://api.yookassa.ru/v3}")
    private String apiUrl;

    @Value("${app.payment.enabled:true}")
    private boolean paymentEnabled;

    public boolean isConfigured() {
        return paymentEnabled
                && shopId != null && !shopId.isBlank()
                && secretKey != null && !secretKey.isBlank();
    }

    public boolean isStubMode() {
        return !isConfigured();
    }

    /**
     * Создаёт платёж в ЮKassa. Возвращает URL для редиректа пользователя на оплату.
     *
     * @param amountRub   сумма в рублях
     * @param returnUrl   URL возврата после оплаты
     * @param description описание платежа
     * @param metadata    метаданные (например deal_id для вебхука)
     * @return confirmation_url или empty при ошибке/отключённой оплате
     */
    public Optional<YooKassaPaymentResult> createPayment(
            BigDecimal amountRub,
            String returnUrl,
            String description,
            Map<String, String> metadata) {
        if (!isConfigured()) {
            String dealId = metadata != null ? metadata.getOrDefault("deal_id", "") : "";
            String stubPaymentId = "stub-" + UUID.randomUUID();
            String stubUrl = buildStubConfirmationUrl(returnUrl, dealId, stubPaymentId);
            log.warn("YooKassa not configured (shop_id or secret_key empty). Returning STUB payment URL.");
            return Optional.of(new YooKassaPaymentResult(stubPaymentId, stubUrl));
        }
        String valueStr = amountRub.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
        ObjectNode body = objectMapper.createObjectNode();
        body.putObject("amount")
                .put("value", valueStr)
                .put("currency", "RUB");
        body.putObject("confirmation")
                .put("type", "redirect")
                .put("return_url", returnUrl);
        body.put("description", description != null ? description : "Оплата");
        if (metadata != null && !metadata.isEmpty()) {
            ObjectNode meta = body.putObject("metadata");
            metadata.forEach(meta::put);
        }

        String url = apiUrl.replaceAll("/$", "") + PAYMENTS_PATH;
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("Idempotence-Key", UUID.randomUUID().toString());
        headers.setBasicAuth(shopId, secretKey);

        try {
            ResponseEntity<JsonNode> response = restTemplate.exchange(
                    url,
                    HttpMethod.POST,
                    new HttpEntity<>(objectMapper.writeValueAsString(body), headers),
                    JsonNode.class);
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                JsonNode root = response.getBody();
                String paymentId = root.path("id").asText(null);
                String confirmationUrl = root.path("confirmation").path("confirmation_url").asText(null);
                if (paymentId != null && confirmationUrl != null) {
                    return Optional.of(new YooKassaPaymentResult(paymentId, confirmationUrl));
                }
            }
        } catch (Exception e) {
            log.error("YooKassa createPayment failed", e);
        }
        return Optional.empty();
    }

    private String buildStubConfirmationUrl(String returnUrl, String dealId, String paymentId) {
        String base = returnUrl;
        if (base == null || base.isBlank()) {
            if (dealId != null && !dealId.isBlank()) {
                base = "http://localhost:3000/app/deals/" + dealId;
            } else {
                base = "http://localhost:3000/app/deals";
            }
        }
        String delimiter = base.contains("?") ? "&" : "?";
        return base + delimiter + "stub_payment=success&stub_payment_id=" + paymentId;
    }

    public record YooKassaPaymentResult(String paymentId, String confirmationUrl) {}
}
