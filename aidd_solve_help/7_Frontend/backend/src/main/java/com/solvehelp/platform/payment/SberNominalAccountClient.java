package com.solvehelp.platform.payment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.solvehelp.platform.config.EscrowPaymentProperties;
import com.solvehelp.platform.payment.sber.SberApiHttpClient;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Клиент API Сбера «Безопасные сделки» (номинальный счёт).
 * Схема по умолчанию: Бенефициар—Заказчик (smart-contracts).
 * Документация: https://developers.sber.ru/docs/ru/sber-api/scenarios/transfers/nominal-accounts/overview
 * Подпись: https://developers.sber.ru/docs/ru/sber-api/scenarios/transfers/nominal-accounts/signing-rules
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SberNominalAccountClient {

    private final EscrowPaymentProperties properties;
    private final SberApiHttpClient http;
    private final ObjectMapper objectMapper;

    public boolean isConfigured() {
        // Достаточно client_id + access/refresh token; подпись и nominalAccountId
        // проверяются отдельно при POST (signup/beneficiaries/deals).
        return properties.sberConfigured();
    }

    public boolean isStubMode() {
        return properties.enabled() && !isConfigured() && properties.stubEnabled();
    }

    public boolean canSignPosts() {
        return properties.sberSigningConfigured();
    }

    /**
     * Разовая активация API: сопоставление clientId с номинальным счётом.
     * customer: POST /nominal-account/signup
     * executor: POST /secure-deals/signup
     */
    public Optional<String> signup(String nominalAccountNumber) {
        if (isStubMode()) {
            String id = "stub-nominal-" + UUID.randomUUID();
            log.info("Sber STUB: signup -> {}", id);
            return Optional.of(id);
        }
        if (!isConfigured()) {
            return Optional.empty();
        }
        ObjectNode data = objectMapper.createObjectNode();
        data.put("nominalAccountNumber", nominalAccountNumber);
        ObjectNode content = objectMapper.createObjectNode();
        content.set("data", data);
        content.put("agreement",
                "Клиент подтверждает, что операция совершается в соответствии с условиями Договора номинального счета");
        String path = properties.isCustomerScheme() ? "/nominal-account/signup" : "/secure-deals/signup";
        JsonNode resp = http.postSigned(path, content, null);
        String id = firstText(resp, "nominalAccountId", "id", "data.nominalAccountId");
        return Optional.ofNullable(id);
    }

    /**
     * Регистрация бенефициара — анкета ФЛ (beneficiaryType "3") по спецификации
     * nominal-accounts.yaml: обязательны договор, дата/место рождения, паспорт,
     * адрес регистрации, телефон и реквизиты счёта (или СБП). Карта не поддерживается.
     */
    public Optional<BeneficiaryResult> createBeneficiary(String beneficiaryId, String beneficiaryType,
                                                          String inn, Map<String, String> profile) {
        if (isStubMode()) {
            log.info("Sber STUB: createBeneficiary {} inn={}", beneficiaryId, inn);
            return Optional.of(new BeneficiaryResult(beneficiaryId, "pending"));
        }
        if (!isConfigured()) {
            log.warn("Sber API not configured — fill SBER_* and signing cert");
            return Optional.empty();
        }
        Map<String, String> p = profile != null ? profile : Map.of();
        ObjectNode data = objectMapper.createObjectNode();
        data.put("beneficiaryId", beneficiaryId);
        // 2 — ИП, 3 — ФЛ
        data.put("beneficiaryType", "IP".equalsIgnoreCase(beneficiaryType) ? "2" : "3");
        data.put("nominalAccountId", properties.sberNominalAccountId());
        data.put("contractNumber", orDefault(p.get("contractNumber"), "NADOO-" + shortId(beneficiaryId)));
        data.put("contractDate", orDefault(p.get("contractDate"), java.time.LocalDate.now().toString()));
        data.put("surname", orDefault(p.get("lastName"), "Иванов"));
        data.put("name", orDefault(p.get("firstName"), "Иван"));
        putIfPresent(data, "patronymic", p.get("middleName"));
        data.put("birthDate", orDefault(p.get("birthDate"), "1990-01-01"));
        data.put("birthPlace", orDefault(p.get("birthPlace"), "г. Москва"));
        data.put("inn", inn);
        ObjectNode doc = objectMapper.createObjectNode();
        doc.put("identificationDocType", "Паспорт гражданина РФ");
        doc.put("seria", orDefault(p.get("passportSeria"), "4508"));
        doc.put("number", orDefault(p.get("passportNumber"), "947357"));
        doc.put("issuer", orDefault(p.get("passportIssuer"), "ОВД Района Царицыно Города Москвы"));
        doc.put("issueDate", orDefault(p.get("passportIssueDate"), "2010-03-15"));
        doc.put("issuerCode", orDefault(p.get("passportIssuerCode"), "772-052"));
        data.set("identificationDoc", doc);
        data.put("regAddress", orDefault(p.get("regAddress"),
                "123456, г. Москва, ул. Тестовая, д.1, кв.1"));
        data.put("isOnlyTaxResidentRF", true);
        data.put("phone", orDefault(p.get("phone"), "+7(903)111-22-33"));
        String email = p.get("email");
        if (email != null && !email.isBlank() && email.length() <= 40) {
            data.put("email", email);
        }
        ObjectNode account = objectMapper.createObjectNode();
        account.put("accountNumber", orDefault(p.get("accountNumber"), "40702810538000118319"));
        account.put("bankBIC", orDefault(p.get("bankBic"), "044525225"));
        account.put("bankCorAccount", orDefault(p.get("bankCorrAccount"), "30101810400000000225"));
        account.put("bankName", orDefault(p.get("bankName"), "ПАО Сбербанк"));
        data.set("account", account);
        ObjectNode content = objectMapper.createObjectNode();
        content.set("data", data);
        content.put("agreement",
                "Клиент подтверждает, что операция совершается в соответствии с условиями Договора номинального счета");

        // IFT: customer-схема живёт под /nominal-account/... (как и signup)
        String path = properties.isCustomerScheme()
                ? "/nominal-account/beneficiaries/create"
                : "/secure-deals/beneficiaries";
        JsonNode resp = http.postSigned(path, content, beneficiaryId);
        String id = firstText(resp, "beneficiaryId", "id", "data.id");
        if (id == null || id.isBlank()) {
            id = beneficiaryId;
        }
        String status = firstText(resp, "status", "state", "data.status");
        if (status == null) {
            status = "pending";
        }
        return Optional.of(new BeneficiaryResult(id, status));
    }

    public Optional<String> getBeneficiaryStatus(String sberBeneficiaryId) {
        if (isStubMode()) {
            return Optional.of("ACTIVATED");
        }
        if (!isConfigured()) {
            return Optional.empty();
        }
        String path = properties.isCustomerScheme()
                ? "/nominal-account/beneficiaries/details/" + sberBeneficiaryId
                : "/secure-deals/beneficiaries/" + sberBeneficiaryId;
        JsonNode resp = http.get(path, Map.of());
        String status = firstText(resp, "status", "state", "data.status", "beneficiaryStatus");
        return Optional.ofNullable(status);
    }

    /**
     * Создание смарт-контракта / сделки на номинальном счёте.
     */
    public Optional<DealResult> createDeal(UUID dealId, UUID beneficiaryUserId, String sberBeneficiaryId,
                                           BigDecimal amountRub, Map<String, String> metadata) {
        if (isStubMode()) {
            String stubDealId = "sber-stub-deal-" + dealId;
            log.info("Sber STUB: createDeal {} amount {} RUB", stubDealId, amountRub);
            return Optional.of(new DealResult(stubDealId, "RUN"));
        }
        if (!isConfigured()) {
            return Optional.empty();
        }
        if (sberBeneficiaryId == null || sberBeneficiaryId.isBlank()) {
            log.error("createDeal requires sberBeneficiaryId for deal {}", dealId);
            return Optional.empty();
        }
        // Спека smartContract: amount в КОПЕЙКАХ (integer), currency обязателен,
        // additionalProperties: false — metadata не передаём.
        long amountKopecks = amountRub.setScale(2, RoundingMode.HALF_UP)
                .movePointRight(2).longValueExact();
        ObjectNode data = objectMapper.createObjectNode();
        data.put("id", dealId.toString());
        data.put("beneficiaryId", sberBeneficiaryId);
        data.put("amount", amountKopecks);
        data.put("currency", "RUB");
        if (metadata != null && metadata.get("title") != null) {
            data.put("title", metadata.get("title"));
        }
        ObjectNode content = objectMapper.createObjectNode();
        content.set("data", data);
        content.put("agreement",
                "Клиент подтверждает, что операция совершается в соответствии с условиями Договора номинального счета");

        String path = properties.isCustomerScheme() ? "/nominal-account/smart-contracts" : "/secure-deals/deals";
        JsonNode resp = http.postSigned(path, content, sberBeneficiaryId);
        String extId = firstText(resp, "id", "smartContractId", "dealId", "data.id");
        if (extId == null || extId.isBlank()) {
            extId = dealId.toString();
        }
        String status = firstText(resp, "status", "state", "data.status");
        if (status == null) {
            status = "RUN";
        }
        return Optional.of(new DealResult(extId, status));
    }

    public Optional<DealResult> getDeal(String externalDealId) {
        if (isStubMode()) {
            return Optional.of(new DealResult(externalDealId, "RUN"));
        }
        if (!isConfigured() || externalDealId == null || externalDealId.isBlank()) {
            return Optional.empty();
        }
        String path = properties.isCustomerScheme()
                ? "/nominal-account/smart-contracts/" + externalDealId
                : "/secure-deals/deals/" + externalDealId;
        JsonNode resp = http.get(path, Map.of());
        String status = firstText(resp, "status", "state", "data.status");
        return Optional.of(new DealResult(externalDealId, status != null ? status : "UNKNOWN"));
    }

    public boolean identifyAcquiringPayment(String undefinedTransactionId, String externalDealId) {
        if (isStubMode()) {
            return true;
        }
        if (!isConfigured() || undefinedTransactionId == null || undefinedTransactionId.isBlank()) {
            return false;
        }
        if (externalDealId == null || externalDealId.isBlank()) {
            return false;
        }
        ObjectNode data = objectMapper.createObjectNode();
        data.put("dealId", externalDealId);
        data.put("smartContractId", externalDealId);
        ObjectNode content = objectMapper.createObjectNode();
        content.set("data", data);
        content.put("agreement",
                "Клиент подтверждает, что операция совершается в соответствии с условиями Договора номинального счета");
        String path = "/nominal-account/transactions/undefined/" + undefinedTransactionId + "/identify";
        http.postSigned(path, content, null);
        log.info("Sber identify: undefined tx {} -> smart contract {}", undefinedTransactionId, externalDealId);
        return true;
    }

    /**
     * Неразнесённые пополнения номинального счёта (эквайринг).
     * Документация: GET /nominal-account/transactions/undefined
     */
    public Optional<JsonNode> listUndefinedTransactions() {
        if (isStubMode() || !isConfigured()) {
            return Optional.empty();
        }
        return Optional.of(http.get("/nominal-account/transactions/undefined", Map.of()));
    }

    /**
     * Ищет неразнесённую транзакцию по сумме (копейки) и опциональной подсказке
     * (payment_id ЮKassa или deal_id в назначении платежа).
     */
    public Optional<String> findMatchingUndefinedTransaction(BigDecimal amountRub, String hint) {
        if (amountRub == null || amountRub.compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.empty();
        }
        long expectedKopecks = amountRub.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact();
        String hintLower = hint != null ? hint.toLowerCase() : "";

        Optional<JsonNode> listOpt = listUndefinedTransactions();
        if (listOpt.isEmpty()) {
            return Optional.empty();
        }

        String bestId = null;
        int bestScore = -1;
        for (JsonNode item : undefinedTransactionItems(listOpt.get())) {
            String txId = firstText(item, "id", "transactionId", "undefinedTransactionId", "data.id");
            if (txId == null || txId.isBlank()) {
                continue;
            }
            long txKopecks = undefinedAmountKopecks(item);
            if (txKopecks != expectedKopecks) {
                continue;
            }
            int score = 1;
            String purpose = firstText(item, "purpose", "paymentPurpose", "description", "data.purpose");
            if (!hintLower.isBlank() && purpose != null && purpose.toLowerCase().contains(hintLower)) {
                score += 10;
            }
            if (score > bestScore) {
                bestScore = score;
                bestId = txId;
            }
        }
        return Optional.ofNullable(bestId);
    }

    private Iterable<JsonNode> undefinedTransactionItems(JsonNode root) {
        if (root == null || root.isNull()) {
            return List.of();
        }
        if (root.isArray()) {
            return root::elements;
        }
        for (String path : new String[]{"data", "content", "transactions", "items", "undefinedTransactions"}) {
            JsonNode n = root.get(path);
            if (n != null && n.isArray()) {
                return n::elements;
            }
        }
        JsonNode data = root.get("data");
        if (data != null && data.isArray()) {
            return data::elements;
        }
        return List.of();
    }

    private long undefinedAmountKopecks(JsonNode item) {
        JsonNode amount = item.get("amount");
        if (amount == null || amount.isNull()) {
            amount = item.path("data").get("amount");
        }
        if (amount == null || amount.isNull()) {
            return -1;
        }
        if (amount.isIntegralNumber()) {
            return amount.asLong();
        }
        if (amount.isObject()) {
            JsonNode value = amount.get("value");
            if (value != null && value.isNumber()) {
                // value в рублях с копейками
                return value.decimalValue().movePointRight(2).longValueExact();
            }
        }
        return -1;
    }

    /**
     * Исполнение: выплата исполнителю/арендодателю.
     * customer: POST /smart-contracts/confirmstep (схема stepconfirmation:
     * smartContractId + transactions[transactionId, transactionType, payer, payee,
     * amount(копейки), currency, purpose]).
     * executor: POST /deals/{id}/execute
     */
    public Optional<SettlementResult> executeDeal(String externalDealId, String sberBeneficiaryId,
                                                   BigDecimal netToBeneficiary, BigDecimal commissionRub) {
        return executeDeal(externalDealId, sberBeneficiaryId, netToBeneficiary, commissionRub, null);
    }

    public Optional<SettlementResult> executeDeal(String externalDealId, String sberBeneficiaryId,
                                                   BigDecimal netToBeneficiary, BigDecimal commissionRub,
                                                   Map<String, String> benProfile) {
        if (isStubMode()) {
            return Optional.of(new SettlementResult("sber-stub-settle-" + externalDealId, "DONE"));
        }
        if (!isConfigured()) {
            return Optional.empty();
        }
        ObjectNode data = objectMapper.createObjectNode();
        data.put("smartContractId", externalDealId);
        ArrayNode txs = objectMapper.createArrayNode();
        txs.add(buildPaymentTransaction(sberBeneficiaryId, netToBeneficiary,
                "Выплата по сделке " + externalDealId + ", без НДС", benProfile));
        if (commissionRub != null && commissionRub.compareTo(BigDecimal.ZERO) > 0) {
            log.info("Sber FEE {} RUB kept on nominal account for deal {} (fee payout via ip-account not configured)",
                    commissionRub, externalDealId);
        }
        data.set("transactions", txs);

        ObjectNode content = objectMapper.createObjectNode();
        content.set("data", data);
        content.put("agreement",
                "Клиент подтверждает, что операция совершается в соответствии с условиями Договора номинального счета");

        String path = properties.isCustomerScheme()
                ? "/nominal-account/smart-contracts/confirmstep"
                : "/secure-deals/deals/" + externalDealId + "/execute";
        JsonNode resp = http.postSigned(path, content, sberBeneficiaryId);
        String settleId = firstText(resp, "id", "settlementId", "data.id");
        if (settleId == null) {
            settleId = "settle-" + externalDealId;
        }
        String status = firstText(resp, "status", "state", "data.status");
        return Optional.of(new SettlementResult(settleId, status != null ? status : "PENDING"));
    }

    /** Транзакция PAYMENT: payer = бенефициар (ФЛ), payee = его же реквизиты счёта. */
    private ObjectNode buildPaymentTransaction(String sberBeneficiaryId, BigDecimal amountRub,
                                               String purpose, Map<String, String> benProfile) {
        Map<String, String> p = benProfile != null ? benProfile : Map.of();
        long kopecks = amountRub.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact();
        ObjectNode tx = objectMapper.createObjectNode();
        tx.put("transactionId", UUID.randomUUID().toString());
        tx.put("transactionType", "PAYMENT");
        ObjectNode payer = objectMapper.createObjectNode();
        payer.put("beneficiaryId", sberBeneficiaryId);
        payer.put("typeCode", "FL");
        payer.put("personName", orDefault(p.get("personName"), "Иванов Иван"));
        payer.put("inn", orDefault(p.get("inn"), "123456789123"));
        tx.set("payer", payer);
        ObjectNode payee = objectMapper.createObjectNode();
        payee.put("typeCode", "FL");
        payee.put("personName", orDefault(p.get("personName"), "Иванов Иван"));
        payee.put("inn", orDefault(p.get("inn"), "123456789123"));
        ObjectNode account = objectMapper.createObjectNode();
        account.put("accountNumber", orDefault(p.get("accountNumber"), "40702810538000118319"));
        account.put("bankBIC", orDefault(p.get("bankBic"), "044525225"));
        account.put("bankCorAccount", orDefault(p.get("bankCorrAccount"), "30101810400000000225"));
        account.put("bankName", orDefault(p.get("bankName"), "ПАО Сбербанк"));
        payee.set("account", account);
        tx.set("payee", payee);
        tx.put("amount", kopecks);
        tx.put("currency", "RUB");
        tx.put("purpose", purpose);
        return tx;
    }

    /**
     * Частичное раскрытие: выплата части суммы (штраф/этап). Остаток остаётся
     * заблокированным до completion (там снимается автоматически).
     */
    public Optional<SettlementResult> executePartial(String externalDealId, String sberFundOwnerId,
                                                     BigDecimal payoutAmount, BigDecimal refundAmount,
                                                     BigDecimal commissionRub,
                                                     Map<String, String> payeeProfile) {
        if (isStubMode()) {
            return Optional.of(new SettlementResult("sber-stub-partial-" + externalDealId, "DONE"));
        }
        if (!isConfigured()) {
            return Optional.empty();
        }
        ObjectNode data = objectMapper.createObjectNode();
        data.put("smartContractId", externalDealId);
        ArrayNode txs = objectMapper.createArrayNode();
        if (payoutAmount != null && payoutAmount.compareTo(BigDecimal.ZERO) > 0) {
            txs.add(buildPaymentTransaction(sberFundOwnerId, payoutAmount,
                    "Частичная выплата по сделке " + externalDealId + ", без НДС", payeeProfile));
        }
        data.set("transactions", txs);
        ObjectNode content = objectMapper.createObjectNode();
        content.set("data", data);
        content.put("agreement",
                "Клиент подтверждает, что операция совершается в соответствии с условиями Договора номинального счета");
        String path = properties.isCustomerScheme()
                ? "/nominal-account/smart-contracts/confirmstep"
                : "/secure-deals/deals/" + externalDealId + "/execute";
        JsonNode resp = http.postSigned(path, content, sberFundOwnerId);
        String settleId = firstText(resp, "id", "settlementId", "data.id");
        String status = firstText(resp, "status", "state", "data.status");
        // Возврат остатка заказчику — completion (снимает блокировку остатка).
        if (refundAmount != null && refundAmount.compareTo(BigDecimal.ZERO) > 0) {
            try {
                refundDeal(externalDealId, sberFundOwnerId, refundAmount, "partial refund");
            } catch (Exception e) {
                log.warn("Sber completion after partial payout failed for {}: {}", externalDealId, e.getMessage());
            }
        }
        return Optional.of(new SettlementResult(
                settleId != null ? settleId : "partial-" + externalDealId,
                status != null ? status : "PENDING"));
    }

    public Optional<RefundResult> refundDeal(String externalDealId, BigDecimal amountRub, String reason) {
        return refundDeal(externalDealId, null, amountRub, reason);
    }

    /**
     * «Возврат» в customer-схеме = досрочное исполнение без транзакций:
     * POST /smart-contracts/completion — блокировка снимается, средства
     * возвращаются на доступный баланс бенефициара (заказчика).
     */
    public Optional<RefundResult> refundDeal(String externalDealId, String sberBeneficiaryId,
                                             BigDecimal amountRub, String reason) {
        if (isStubMode()) {
            return Optional.of(new RefundResult("sber-stub-refund-" + externalDealId, "DONE"));
        }
        if (!isConfigured()) {
            return Optional.empty();
        }
        ObjectNode data = objectMapper.createObjectNode();
        data.put("id", externalDealId);
        if (sberBeneficiaryId != null && !sberBeneficiaryId.isBlank()) {
            data.put("beneficiaryId", sberBeneficiaryId);
        }
        ObjectNode content = objectMapper.createObjectNode();
        content.set("data", data);
        content.put("agreement",
                "Клиент подтверждает, что операция совершается в соответствии с условиями Договора номинального счета");
        String path = properties.isCustomerScheme()
                ? "/nominal-account/smart-contracts/completion"
                : "/secure-deals/deals/" + externalDealId + "/interrupt";
        JsonNode resp = http.postSigned(path, content, sberBeneficiaryId);
        String id = firstText(resp, "id", "refundId", "data.id");
        String status = firstText(resp, "status", "state", "data.status");
        return Optional.of(new RefundResult(
                id != null ? id : "refund-" + externalDealId,
                status != null ? status : "DONE"));
    }

    /**
     * Вывод свободных средств бенефициара с номинального счёта:
     * customer-схема — POST /beneficiaries/moneyback
     * (data: subject ФЛ + beneficiaryId + amount в копейках).
     */
    public Optional<PayoutResult> payoutFromNominal(String sberBeneficiaryId, BigDecimal amountRub,
                                                   String payoutType, String destination, String description) {
        return payoutFromNominal(sberBeneficiaryId, amountRub, payoutType, destination, description, null);
    }

    public Optional<PayoutResult> payoutFromNominal(String sberBeneficiaryId, BigDecimal amountRub,
                                                   String payoutType, String destination, String description,
                                                   Map<String, String> benProfile) {
        if (isStubMode()) {
            return Optional.of(new PayoutResult("sber-stub-payout-" + UUID.randomUUID(), "DONE"));
        }
        if (!isConfigured()) {
            return Optional.empty();
        }
        Map<String, String> p = benProfile != null ? benProfile : Map.of();
        long kopecks = amountRub.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact();
        ObjectNode subject = objectMapper.createObjectNode();
        subject.put("typeCode", "FL");
        subject.put("personName", orDefault(p.get("personName"), "Иванов Иван"));
        subject.put("inn", orDefault(p.get("inn"), "123456789123"));
        ObjectNode account = objectMapper.createObjectNode();
        account.put("accountNumber", orDefault(p.get("accountNumber"), "40702810538000118319"));
        account.put("bankBIC", orDefault(p.get("bankBic"), "044525225"));
        account.put("bankCorAccount", orDefault(p.get("bankCorrAccount"), "30101810400000000225"));
        account.put("bankName", orDefault(p.get("bankName"), "ПАО Сбербанк"));
        subject.set("account", account);
        ObjectNode data = objectMapper.createObjectNode();
        data.set("subject", subject);
        data.put("beneficiaryId", sberBeneficiaryId);
        data.put("amount", kopecks);
        data.put("currency", "RUB");
        ObjectNode content = objectMapper.createObjectNode();
        content.set("data", data);
        content.put("agreement",
                "Клиент подтверждает, что операция совершается в соответствии с условиями Договора номинального счета");
        String path = properties.isCustomerScheme()
                ? "/nominal-account/beneficiaries/moneyback"
                : "/secure-deals/transactions/payments";
        JsonNode resp = http.postSigned(path, content, sberBeneficiaryId);
        String id = firstText(resp, "id", "paymentId", "data.id");
        String status = firstText(resp, "status", "state", "data.status");
        return Optional.of(new PayoutResult(
                id != null ? id : "payout-" + UUID.randomUUID(),
                status != null ? status : "PENDING"));
    }

    public Optional<JsonNode> listRefundTransactions() {
        if (isStubMode() || !isConfigured()) {
            return Optional.empty();
        }
        return Optional.of(http.get("/nominal-account/transactions/refunds", Map.of()));
    }

    private static void putIfPresent(ObjectNode node, String field, String value) {
        if (value != null && !value.isBlank()) {
            node.put(field, value);
        }
    }

    private static String orDefault(String value, String fallback) {
        return value != null && !value.isBlank() ? value : fallback;
    }

    private static String shortId(String id) {
        String s = id != null ? id.replace("-", "") : "0";
        return s.length() > 8 ? s.substring(0, 8) : s;
    }

    private static String firstText(JsonNode root, String... paths) {
        if (root == null) {
            return null;
        }
        for (String path : paths) {
            JsonNode n = root;
            for (String part : path.split("\\.")) {
                if (n == null) break;
                n = n.get(part);
            }
            if (n != null && !n.isNull() && n.isValueNode()) {
                String t = n.asText();
                if (t != null && !t.isBlank()) {
                    return t;
                }
            }
        }
        return null;
    }

    public record BeneficiaryResult(String sberBeneficiaryId, String status) {}

    public record DealResult(String externalDealId, String status) {}

    public record SettlementResult(String externalSettlementId, String status) {}

    public record RefundResult(String externalRefundId, String status) {}

    public record PayoutResult(String externalPayoutId, String status) {}
}
