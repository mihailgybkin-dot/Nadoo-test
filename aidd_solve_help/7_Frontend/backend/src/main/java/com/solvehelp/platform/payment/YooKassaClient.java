package com.solvehelp.platform.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Клиент API ЮKassa (YooKassa) v3 для создания платежей.
 * Документация: https://yookassa.ru/developers/api
 * Чеки 54-ФЗ: https://yookassa.ru/developers/payment-acceptance/receipts/54fz/yoomoney/payments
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

    /**
     * Stub-режим разрешён ТОЛЬКО в dev-профиле (application-dev.yml).
     * В prod при незаполненных ключах платежи недоступны (503), а не имитируются.
     */
    @Value("${app.payment.stub-enabled:false}")
    private boolean stubEnabled;

    /** Код ставки НДС для чека (1 = без НДС). */
    @Value("${app.payment.yookassa.vat-code:1}")
    private int vatCode;

    /** Система налогообложения (2 = УСН доходы). */
    @Value("${app.payment.yookassa.tax-system-code:2}")
    private int taxSystemCode;

    public boolean isConfigured() {
        return paymentEnabled
                && shopId != null && !shopId.isBlank()
                && secretKey != null && !secretKey.isBlank();
    }

    public boolean isStubMode() {
        return !isConfigured() && stubEnabled;
    }

    /**
     * Создаёт платёж в ЮKassa. Возвращает URL для редиректа пользователя на оплату.
     *
     * @param amountRub   сумма в рублях
     * @param returnUrl   URL возврата после оплаты
     * @param description описание платежа
     * @param metadata    метаданные (например deal_id для вебхука);
     *                    для чека: customer_email и/или customer_phone
     * @return confirmation_url или empty при ошибке/отключённой оплате
     */
    public Optional<YooKassaPaymentResult> createPayment(
            BigDecimal amountRub,
            String returnUrl,
            String description,
            Map<String, String> metadata) {
        if (!isConfigured()) {
            if (!stubEnabled) {
                log.warn("YooKassa not configured and stub disabled — payment unavailable.");
                return Optional.empty();
            }
            String dealId = metadata != null ? metadata.getOrDefault("deal_id", "") : "";
            String stubPaymentId = "stub-" + UUID.randomUUID();
            String stubUrl = buildStubConfirmationUrl(returnUrl, dealId, stubPaymentId);
            log.warn("YooKassa not configured (dev stub mode). Returning STUB payment URL.");
            return Optional.of(new YooKassaPaymentResult(stubPaymentId, stubUrl));
        }
        String valueStr = amountRub.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
        String desc = description != null && !description.isBlank() ? description : "Оплата";
        if (desc.length() > 128) {
            desc = desc.substring(0, 128);
        }

        ObjectNode body = objectMapper.createObjectNode();
        body.putObject("amount")
                .put("value", valueStr)
                .put("currency", "RUB");
        body.putObject("confirmation")
                .put("type", "redirect")
                .put("return_url", returnUrl);
        body.put("description", desc);
        body.put("capture", true);
        boolean saveMethod = metadata != null && "true".equalsIgnoreCase(metadata.get("save_payment_method"));
        if (saveMethod) {
            body.put("save_payment_method", true);
        }
        String paymentMethodId = metadata != null ? metadata.get("payment_method_id") : null;
        if (paymentMethodId != null && !paymentMethodId.isBlank()) {
            body.put("payment_method_id", paymentMethodId);
        }
        if (metadata != null && !metadata.isEmpty()) {
            ObjectNode meta = body.putObject("metadata");
            metadata.forEach((k, v) -> {
                if (k == null || v == null) return;
                if ("save_payment_method".equals(k)
                        || "payment_method_id".equals(k)
                        || "customer_email".equals(k)
                        || "customer_phone".equals(k)
                        || "receipt_description".equals(k)) {
                    return;
                }
                meta.put(k, v);
            });
        }

        Optional<ObjectNode> receipt = buildReceipt(amountRub, valueStr, desc, metadata);
        if (receipt.isEmpty()) {
            log.error("YooKassa payment rejected locally: receipt requires customer_email or customer_phone");
            return Optional.empty();
        }
        body.set("receipt", receipt.get());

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
            log.error("YooKassa createPayment unexpected response: {}", response.getBody());
        } catch (HttpStatusCodeException e) {
            log.error("YooKassa createPayment HTTP {}: {}", e.getStatusCode().value(), e.getResponseBodyAsString());
        } catch (Exception e) {
            log.error("YooKassa createPayment failed", e);
        }
        return Optional.empty();
    }

    /**
     * Чек 54-ФЗ для онлайн-кассы ЮKassa.
     * Нужен email или телефон покупателя.
     */
    private Optional<ObjectNode> buildReceipt(BigDecimal amountRub, String valueStr,
                                              String description, Map<String, String> metadata) {
        String email = metadata != null ? trimToNull(metadata.get("customer_email")) : null;
        String phone = metadata != null ? trimToNull(metadata.get("customer_phone")) : null;
        if (phone != null) {
            phone = phone.replaceAll("\\D", "");
            if (phone.length() == 11 && phone.startsWith("8")) {
                phone = "7" + phone.substring(1);
            }
            if (!(phone.length() == 11 && phone.startsWith("7"))) {
                phone = null;
            }
        }
        if (email == null && phone == null) {
            return Optional.empty();
        }

        String itemDesc = metadata != null ? trimToNull(metadata.get("receipt_description")) : null;
        if (itemDesc == null) {
            itemDesc = description;
        }
        if (itemDesc.length() > 128) {
            itemDesc = itemDesc.substring(0, 128);
        }

        ObjectNode receipt = objectMapper.createObjectNode();
        ObjectNode customer = receipt.putObject("customer");
        if (email != null) {
            customer.put("email", email);
        }
        if (phone != null) {
            customer.put("phone", phone);
        }
        receipt.put("tax_system_code", taxSystemCode);

        ArrayNode items = receipt.putArray("items");
        ObjectNode item = items.addObject();
        item.put("description", itemDesc);
        item.put("quantity", "1.00");
        item.putObject("amount")
                .put("value", valueStr)
                .put("currency", "RUB");
        item.put("vat_code", vatCode);
        item.put("payment_mode", "full_payment");
        item.put("payment_subject", "service");
        return Optional.of(receipt);
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    /**
     * Проверяет статус платежа в ЮKassa (GET /payments/{id}).
     * Для stub-платежей в dev возвращает "succeeded".
     */
    public Optional<String> checkPaymentStatus(String paymentId) {
        return getPayment(paymentId).map(p -> p.path("status").asText(null));
    }

    /** Данные сохранённого способа оплаты из платежа (если save_payment_method=true). */
    public Optional<SavedPaymentMethod> extractSavedPaymentMethod(String paymentId) {
        return getPayment(paymentId).flatMap(root -> {
            JsonNode pm = root.path("payment_method");
            if (pm.isMissingNode() || pm.isNull()) {
                return Optional.empty();
            }
            boolean saved = pm.path("saved").asBoolean(false);
            String id = pm.path("id").asText(null);
            if (!saved || id == null || id.isBlank()) {
                return Optional.empty();
            }
            String type = pm.path("type").asText("bank_card");
            String last4 = pm.path("card").path("last4").asText(null);
            String title = pm.path("title").asText(null);
            if ((title == null || title.isBlank()) && last4 != null) {
                title = "Карта ···· " + last4;
            }
            return Optional.of(new SavedPaymentMethod(id, type, last4, title));
        });
    }

    private Optional<JsonNode> getPayment(String paymentId) {
        if (paymentId == null || paymentId.isBlank()) {
            return Optional.empty();
        }
        if (paymentId.startsWith("stub-")) {
            if (!stubEnabled) return Optional.empty();
            ObjectNode stub = objectMapper.createObjectNode();
            stub.put("status", "succeeded");
            ObjectNode pm = stub.putObject("payment_method");
            pm.put("id", "stub-pm-" + paymentId.substring(Math.max(0, paymentId.length() - 8)));
            pm.put("saved", true);
            pm.put("type", "bank_card");
            pm.put("title", "Тестовая карта ···· 4444");
            pm.putObject("card").put("last4", "4444");
            return Optional.of(stub);
        }
        if (!isConfigured()) {
            return Optional.empty();
        }
        String url = apiUrl.replaceAll("/$", "") + PAYMENTS_PATH + "/" + paymentId;
        HttpHeaders headers = new HttpHeaders();
        headers.setBasicAuth(shopId, secretKey);
        try {
            ResponseEntity<JsonNode> response = restTemplate.exchange(
                    url, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
            if (response.getStatusCode().is2xxSuccessful() && response.getBody() != null) {
                return Optional.of(response.getBody());
            }
        } catch (Exception e) {
            log.error("YooKassa getPayment failed for {}", paymentId, e);
        }
        return Optional.empty();
    }

    public record SavedPaymentMethod(String id, String type, String last4, String title) {}

    /**
     * Создаёт выплату (payout).
     *
     * TODO(owner): подключить ЮKassa Выплаты — нужен отдельный шлюз выплат (agent_id/ключи),
     * заполнить env YUKASSA_SHOP_ID, YUKASSA_SECRET_KEY и реализовать вызов POST /payouts
     * (https://yookassa.ru/developers/payouts). До подключения выплаты выполняются вручную,
     * заявки копятся в wallet_payout_requests (статус pending).
     */
    public Optional<YooKassaPayoutResult> createPayout(BigDecimal amountRub,
                                                       String destinationType,
                                                       String destination,
                                                       String description) {
        if (isStubMode()) {
            return Optional.of(new YooKassaPayoutResult("stub-payout-" + UUID.randomUUID(), "succeeded"));
        }
        log.warn("YooKassa payouts are not connected yet — payout request stays pending.");
        return Optional.empty();
    }

    public record YooKassaPayoutResult(String payoutId, String status) {}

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
