package com.solvehelp.platform.payment.paygine;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;
import org.w3c.dom.Document;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * HTTP-клиент Best2Pay (Кубышка): Register, SDPayIn, SDReverse, SDPurchase, SDPayOut, SDPayOutSBP, SDGetBalance.
 */
@Slf4j
@Component
public class PaygineKubyshkaClient {

    private static final int FALLBACK_CONNECT_MS = 4_000;
    private static final int READ_MS = 10_000;

    private final EscrowPaymentProperties properties;
    private volatile String lastError;
    private volatile String lastErrorCode;
    /** Один Register на unique_key: иначе каждый ретрай плодит «Registered» в кабинете Б2П. */
    private final ConcurrentHashMap<String, String> payoutOrderByKey = new ConcurrentHashMap<>();

    public PaygineKubyshkaClient(EscrowPaymentProperties properties) {
        this.properties = properties;
    }

    public boolean isConfigured() {
        return properties.paygineConfigured();
    }

    public Optional<RegisteredOrder> register(BigDecimal amountRub, String description, String reference,
                                              String returnUrl, String failUrl, String sdRef) {
        return register(amountRub, description, reference, returnUrl, failUrl, sdRef, false);
    }

    public Optional<RegisteredOrder> register(BigDecimal amountRub, String description, String reference,
                                              String returnUrl, String failUrl, String sdRef, boolean recurrent) {
        return register(amountRub, description, reference, returnUrl, failUrl, sdRef, recurrent, false);
    }

    /**
     * @param serverMode {@code mode=1} — без платёжной страницы (списание по токену / тестовой карте).
     */
    public Optional<RegisteredOrder> register(BigDecimal amountRub, String description, String reference,
                                              String returnUrl, String failUrl, String sdRef, boolean recurrent,
                                              boolean serverMode) {
        return register(amountRub, description, reference, returnUrl, failUrl, sdRef, recurrent, serverMode,
                false, null);
    }

    /**
     * Заказ на вывод вознаграждения площадки. Фискальные данные только здесь:
     * полный расчёт на сумму, которая уходит на счёт ИП. На вход денег чека нет.
     */
    Optional<RegisteredOrder> registerPlatformFee(BigDecimal amountRub, String reference, String sdRef,
                                                  String customerContact) {
        return register(amountRub, "NADOO", reference, null, null, sdRef, false, false, true, customerContact);
    }

    private Optional<RegisteredOrder> register(BigDecimal amountRub, String description, String reference,
                                               String returnUrl, String failUrl, String sdRef, boolean recurrent,
                                               boolean serverMode, boolean platformFee, String customerContact) {
        if (!isConfigured()) {
            log.warn("Paygine Register skipped: not configured");
            return Optional.empty();
        }
        long kopecks = toKopecks(amountRub);
        if (kopecks <= 0) {
            log.warn("Paygine Register skipped: amount {} kopecks", kopecks);
            return Optional.empty();
        }
        String sector = properties.paygineSector().trim();
        String currency = properties.paygineCurrency();
        Map<String, String> form = buildRegisterForm(
                kopecks, description, reference, returnUrl, failUrl, sdRef, recurrent, serverMode,
                sector, currency, platformFee, customerContact);

        Optional<Document> xml = post(PaygineApiPaths.REGISTER, form);
        if (xml.isEmpty()) {
            log.warn("Paygine Register empty/unparsed response amount={} ref={}", kopecks, reference);
            return Optional.empty();
        }
        Document doc = xml.get();
        if (PaygineXml.isError(doc)) {
            log.warn("Paygine Register error: {} {}", PaygineXml.child(doc, "code"), PaygineXml.child(doc, "description"));
            lastError = friendlyPaygineError(PaygineXml.child(doc, "code"), PaygineXml.child(doc, "description"));
            lastErrorCode = PaygineXml.child(doc, "code");
            if (lastError.isBlank()) {
                lastError = lastErrorCode;
            }
            return Optional.empty();
        }
        String id = PaygineXml.child(doc, "id");
        String state = PaygineXml.child(doc, "state");
        if (id.isBlank()) {
            log.warn("Paygine Register: empty order id, root={}", PaygineXml.rootName(doc));
            return Optional.empty();
        }
        lastError = null;
        log.info("Paygine Register ok orderId={} state={} ref={} amountKop={}", id, state, reference, kopecks);
        return Optional.of(new RegisteredOrder(id, state, sdRef, baseUrl(), "sha256"));
    }

    Map<String, String> buildRegisterForm(long kopecks, String description, String reference,
                                          String returnUrl, String failUrl, String sdRef,
                                          boolean recurrent, boolean serverMode,
                                          String sector, String currency) {
        return buildRegisterForm(kopecks, description, reference, returnUrl, failUrl, sdRef,
                recurrent, serverMode, sector, currency, false, null);
    }

    Map<String, String> buildRegisterForm(long kopecks, String description, String reference,
                                          String returnUrl, String failUrl, String sdRef,
                                          boolean recurrent, boolean serverMode,
                                          String sector, String currency,
                                          boolean platformFee, String customerContact) {
        String desc = truncate(description, 1000);
        String signature = PaygineSignature.sign(properties.payginePassword(), sector,
                Long.toString(kopecks), currency);
        Map<String, String> form = new LinkedHashMap<>();
        form.put("sector", sector);
        form.put("amount", Long.toString(kopecks));
        form.put("currency", currency);
        form.put("description", desc == null || desc.isBlank() ? "NADOO" : asciiDescription(desc));
        if (reference != null && !reference.isBlank()) {
            form.put("reference", truncate(reference, 100));
        }
        if (platformFee) {
            // fiscaldata — только на SDPurchase; на Register длинный JSON даёт length reject.
            form.put("fiscal_positions", platformFeeFiscalPositions(kopecks));
        } else {
            // Сектор отвечает 139, если поля нет. Это не чек: признака полного расчёта здесь нет.
            form.put("fiscal_positions", fiscalPositions(kopecks));
        }
        if (sdRef != null && !sdRef.isBlank()) {
            form.put("sd_ref", sdRef.trim());
        }
        if (recurrent) {
            form.put("recurrent", "1");
        }
        if (serverMode) {
            form.put("mode", "1");
        }
        if (returnUrl != null && !returnUrl.isBlank()) {
            form.put("url", returnUrl.trim());
        }
        if (failUrl != null && !failUrl.isBlank()) {
            form.put("failurl", failUrl.trim());
        }
        form.put("signature", signature);
        return form;
    }

    private static String friendlyPaygineError(String code, String description) {
        String text = description == null ? "" : description.trim();
        if ("109".equals(code)
                || text.toLowerCase().contains("invalid signature")
                || text.toLowerCase().contains("цифров")) {
            return "Платёжный сервис не принял запрос. Попробуйте ещё раз через минуту.";
        }
        return text;
    }

    /**
     * Сектор 9778 требует fiscal_positions на Register. Исходящие SDPayOut / SDPurchase
     * без нового заказа дают 139. Нельзя передавать id заказа пополнения — ПЦ спишет всю сумму входа.
     * Один и тот же unique_key → тот же order id (без пачки Registered).
     */
    Optional<String> registerPayoutOrderId(String sdRef, BigDecimal amountRub, String referenceHint) {
        return registerPayoutOrderId(sdRef, amountRub, referenceHint, false, null);
    }

    Optional<String> registerPayoutOrderId(String sdRef, BigDecimal amountRub, String referenceHint,
                                           boolean platformFee, String customerContact) {
        String uk = sanitizeUniqueKey(referenceHint);
        String cacheKey = (sdRef == null ? "" : sdRef.trim()) + "|" + (uk == null ? "" : uk)
                + (platformFee ? "|fee" : "");
        String cached = payoutOrderByKey.get(cacheKey);
        if (cached != null && !cached.isBlank()) {
            log.info("Paygine payout Register reused orderId={} key={}", cached, cacheKey);
            return Optional.of(cached);
        }
        String hint = uk == null ? "po" : uk;
        String ref = truncate(hint, 100);
        Optional<String> id = (platformFee
                ? registerPlatformFee(amountRub, ref, sdRef, customerContact)
                : register(amountRub, "NADOO", ref, null, null, sdRef))
                .map(RegisteredOrder::orderId);
        id.ifPresent(orderId -> {
            payoutOrderByKey.put(cacheKey, orderId);
            log.info("Paygine payout Register orderId={} sd_ref={} amount={} hint={}",
                    orderId, sdRef, amountRub, referenceHint);
        });
        return id;
    }

    /** Неуспешный SDPayOut/SBP — не переиспользовать тот же Register. */
    void forgetPayoutOrder(String sdRef, String uniqueKey) {
        String uk = sanitizeUniqueKey(uniqueKey);
        String cacheKey = (sdRef == null ? "" : sdRef.trim()) + "|" + (uk == null ? "" : uk);
        payoutOrderByKey.remove(cacheKey);
    }

    public boolean orderLooksPaid(String orderId) {
        return fetchOrder(orderId).map(OrderInfo::paid).orElse(false);
    }

    public Optional<OrderCard> fetchOrderCard(String orderId) {
        return fetchOrder(orderId).map(OrderInfo::card).filter(c -> c != null && c.last4() != null && !c.last4().isBlank());
    }

    /**
     * Токен карты операции: webapi/Operation + get_token=1 (P2PMarket, «Вспомогательные сервисы»).
     * Токен нужен для SDPayOut на карту из ЛК и для Purchase без платёжной формы.
     */
    public Optional<String> fetchOperationToken(String orderId, String operationId) {
        if (!isConfigured() || orderId == null || orderId.isBlank()
                || operationId == null || operationId.isBlank()) {
            return Optional.empty();
        }
        String sector = properties.paygineSector().trim();
        Map<String, String> form = new LinkedHashMap<>();
        form.put("sector", sector);
        form.put("id", orderId.trim());
        form.put("operation", operationId.trim());
        form.put("get_token", "1");
        form.put("signature", PaygineSignature.sign(properties.payginePassword(),
                sector, orderId.trim(), operationId.trim()));
        Optional<Document> xml = post(PaygineApiPaths.OPERATION, form);
        if (xml.isEmpty() || PaygineXml.isError(xml.get())) {
            if (xml.isPresent()) {
                log.warn("Paygine Operation error order {} op {}: {} {}", orderId, operationId,
                        PaygineXml.child(xml.get(), "code"), PaygineXml.child(xml.get(), "description"));
            }
            return Optional.empty();
        }
        String token = firstNonBlank(xml.get(), "token");
        if (token.isBlank()) {
            token = PaygineXml.descendant(xml.get(), "token");
        }
        if (token.isBlank()) {
            log.info("Paygine Operation without token order {} op {}", orderId, operationId);
            return Optional.empty();
        }
        log.info("Paygine Operation token received order {} op {}", orderId, operationId);
        return Optional.of(token.trim());
    }

    /** Токен карты по заказу: Order → APPROVED-операция → webapi/Operation get_token=1. */
    public Optional<String> fetchCardTokenByOrder(String orderId) {
        Optional<OrderInfo> info = fetchOrder(orderId);
        if (info.isEmpty()) {
            return Optional.empty();
        }
        if (info.get().token() != null && !info.get().token().isBlank()) {
            return Optional.of(info.get().token().trim());
        }
        String opId = info.get().approvedOperationId();
        if (opId == null || opId.isBlank()) {
            return Optional.empty();
        }
        return fetchOperationToken(orderId, opId);
    }

    public Optional<OrderInfo> fetchOrder(String orderId) {
        if (!isConfigured() || orderId == null || orderId.isBlank()) {
            return Optional.empty();
        }
        String sector = properties.paygineSector().trim();
        Map<String, String> form = new LinkedHashMap<>();
        form.put("sector", sector);
        form.put("id", orderId.trim());
        form.put("signature", PaygineSignature.sign(properties.payginePassword(), sector, orderId.trim()));
        Optional<Document> xml = post(PaygineApiPaths.ORDER, form);
        if (xml.isEmpty() || PaygineXml.isError(xml.get())) {
            if (xml.isPresent()) {
                log.warn("Paygine Order error: {} {}",
                        PaygineXml.child(xml.get(), "code"), PaygineXml.child(xml.get(), "description"));
            }
            return Optional.empty();
        }
        return Optional.of(parseOrder(xml.get()));
    }

    static OrderInfo parseOrder(Document doc) {
        boolean paid = isPaidOrderState(PaygineXml.child(doc, "state"));
        String pan = firstNonBlank(doc, "pan", "pan4");
        if (pan.isBlank()) {
            pan = PaygineXml.descendant(doc, "pan");
            if (pan.isBlank()) {
                pan = PaygineXml.descendant(doc, "pan4");
            }
        }
        String approvedOpId = "";
        var ops = doc.getElementsByTagName("operation");
        for (int i = 0; i < ops.getLength(); i++) {
            if (!(ops.item(i) instanceof org.w3c.dom.Element el)) {
                continue;
            }
            String st = PaygineXml.elementChild(el, "state");
            if (isPaidOrderState(st) || "APPROVED".equalsIgnoreCase(st)) {
                paid = true;
                if (approvedOpId.isBlank()) {
                    approvedOpId = PaygineXml.elementChild(el, "id");
                }
            }
            if (pan.isBlank()) {
                String opPan = PaygineXml.elementChild(el, "pan");
                if (opPan.isBlank()) {
                    opPan = PaygineXml.elementChild(el, "pan4");
                }
                if (!opPan.isBlank()) {
                    pan = opPan;
                }
            }
        }
        String last4 = last4FromPan(pan);
        String brand = brandFromPan(pan);
        OrderCard card = last4 == null ? null : new OrderCard(last4, brand, pan);
        String reference = PaygineXml.child(doc, "reference");
        String sdRef = PaygineXml.child(doc, "sd_ref");
        String token = firstNonBlank(doc, "token");
        if (token.isBlank()) {
            token = PaygineXml.descendant(doc, "token");
        }
        return new OrderInfo(paid, card, approvedOpId, reference, sdRef, blankToNull(token));
    }

    static boolean isPaidOrderState(String state) {
        if (state == null || state.isBlank()) {
            return false;
        }
        String s = state.trim().toUpperCase(java.util.Locale.ROOT);
        return "COMPLETED".equals(s) || "AUTHORIZED".equals(s) || "P2P_COMPLETED".equals(s)
                || "APPROVED".equals(s);
    }

    static boolean isExplicitPayInSuccess(String state) {
        if (state == null || state.isBlank()) {
            return false;
        }
        String s = state.trim().toUpperCase(java.util.Locale.ROOT);
        return "COMPLETE".equals(s) || "SUCCESS".equals(s) || "SUCCEEDED".equals(s);
    }

    static boolean isSuccessfulSdState(String state) {
        if (isPaidOrderState(state)) {
            return true;
        }
        if (state == null || state.isBlank()) {
            return true;
        }
        String s = state.trim().toUpperCase(java.util.Locale.ROOT);
        return "COMPLETE".equals(s) || "SUCCESS".equals(s) || "SUCCEEDED".equals(s);
    }

    public static String last4FromPan(String pan) {
        if (pan == null || pan.isBlank()) {
            return null;
        }
        String digits = pan.replaceAll("\\D", "");
        if (digits.length() >= 4) {
            return digits.substring(digits.length() - 4);
        }
        String t = pan.replaceAll("[^0-9A-Za-z]", "");
        return t.length() >= 4 ? t.substring(t.length() - 4) : null;
    }

    public static String brandFromPan(String pan) {
        if (pan == null || pan.isBlank()) {
            return "card";
        }
        String digits = pan.replaceAll("\\D", "");
        if (digits.startsWith("2")) {
            return "mir";
        }
        if (digits.startsWith("4")) {
            return "visa";
        }
        if (digits.startsWith("5")) {
            return "mastercard";
        }
        return "card";
    }

    public record OrderCard(String last4, String brand, String panMasked) {}

    public record OrderInfo(boolean paid, OrderCard card, String approvedOperationId,
                            String reference, String sdRef, String token) {
        public OrderInfo(boolean paid, OrderCard card, String approvedOperationId,
                         String reference, String sdRef) {
            this(paid, card, approvedOperationId, reference, sdRef, null);
        }
    }

    public record PayInChargeResult(boolean paid, String redirectUrl,
                                   String autoPostAction, Map<String, String> autoPostFields) {
        public PayInChargeResult(boolean paid, String redirectUrl) {
            this(paid, redirectUrl, null, null);
        }

        public boolean hasAutoPost() {
            return autoPostAction != null && !autoPostAction.isBlank()
                    && autoPostFields != null && !autoPostFields.isEmpty();
        }
    }

    /** Последняя ошибка Register/SD (для ответа API). */
    public String lastError() {
        return lastError;
    }

    public String lastErrorCode() {
        return lastErrorCode;
    }

    /** Копилки с таким sd_ref в секторе нет — повторный SDPayOut только плодит Registered. */
    public boolean lastErrorIsSdRefMissing() {
        return "261".equals(lastErrorCode);
    }

    /**
     * URL платёжной формы SDPayIn (GET, как webapi/Purchase в общей инструкции).
     * Подпись: sector, id, payer_id, sd_ref + password — только переданные из списка API.
     */
    /** Обычная оплата без Кубышки: Register без sd_ref, затем страница /webapi/Purchase. */
    public String purchaseRedirectUrl(String orderId) {
        String sector = properties.paygineSector().trim();
        String signature = PaygineSignature.sign(properties.payginePassword(), sector, orderId);
        return UriComponentsBuilder
                .fromUriString(baseUrl() + PaygineApiPaths.PURCHASE)
                .queryParam("sector", sector)
                .queryParam("id", orderId)
                .queryParam("signature", signature)
                .build()
                .encode()
                .toUriString();
    }

    public String payInRedirectUrl(String orderId, String sdRef, String returnUrl, String failUrl, String payerId,
                                   String apiBase, String signKind) {
        // payer_id в адресе формы Best2Pay отвечает «неверная цифровая подпись» и форму не показывает.
        return payInPageUrl(PaygineApiPaths.SD_PAY_IN, orderId, sdRef, null, apiBase, signKind);
    }

    /**
     * URL формы SDPayInSBP (оплата СБП в Кубышку).
     * Подпись при наличии id: sector, id, sd_ref + password.
     * На test.best2pay.net Paygine просит также {@code mode=1} (как у Register, не входит в подпись).
     * {@code payer_id}/{@code url}/{@code failurl} в query дают «неверная цифровая подпись».
     */
    public String payInSbpRedirectUrl(String orderId, String sdRef, String returnUrl, String failUrl, String payerId,
                                      String apiBase, String signKind) {
        return payInPageUrl(PaygineApiPaths.SD_PAY_IN_SBP, orderId, sdRef, null, apiBase, signKind);
    }

    /**
     * Имитация оплаты СБП на тестовом стенде (инструкция Paygine: Register → SDPayInSBP → SBPTestCase).
     * Сначала открываем сессию SDPayInSBP, затем test/SBPTestCase.
     * case_id на SDPayInSBP не шлём: на тесте это ломает форму («внутренняя ошибка»).
     */
    public boolean runSbpTestCase(String orderId, int caseId) {
        return runSbpTestCase(orderId, caseId, null);
    }

    public boolean runSbpTestCase(String orderId, int caseId, String sdRef) {
        if (!isConfigured() || !properties.paygineTestApi()) {
            log.warn("Paygine SBPTestCase skipped: test API only");
            return false;
        }
        if (orderId == null || orderId.isBlank() || caseId <= 0) {
            return false;
        }
        String sector = properties.paygineSector().trim();
        String id = orderId.trim();
        warmupSbpPayInPage(id, sdRef);
        Map<String, String> form = buildSbpTestCaseForm(id, caseId, sector, properties.payginePassword());
        Optional<Document> xml = post(PaygineApiPaths.SBP_TEST_CASE, form);
        if (xml.isEmpty()) {
            xml = getForm(PaygineApiPaths.SBP_TEST_CASE, form);
        }
        if (xml.isPresent() && !PaygineXml.isError(xml.get())) {
            lastError = null;
            lastErrorCode = null;
            log.info("Paygine SBPTestCase ok order={} case={}", id, caseId);
            return true;
        }
        if (xml.isPresent() && PaygineXml.isError(xml.get())) {
            lastError = PaygineXml.child(xml.get(), "description");
            lastErrorCode = PaygineXml.child(xml.get(), "code");
            if (lastError.isBlank()) {
                lastError = lastErrorCode;
            }
            log.warn("Paygine SBPTestCase error order={} case={} code={} msg={}",
                    id, caseId, lastErrorCode, lastError);
        }
        // Не POST-им case_id на SDPayInSBP: на тестовом шлюзе это ломает форму
        // («Упс! … внутренняя ошибка») при том же order id.
        if (orderLooksPaid(id)) {
            lastError = null;
            lastErrorCode = null;
            return true;
        }
        if (lastError == null || lastError.isBlank()) {
            lastError = "SBPTestCase не принят Paygine";
        }
        return false;
    }

    public Map<String, String> sbpTestCaseAutoPostFields(String orderId, int caseId) {
        return buildSbpTestCaseForm(orderId, caseId, properties.paygineSector().trim(), properties.payginePassword());
    }

    public String sbpTestCaseUrl(String orderId, int caseId) {
        Map<String, String> form = sbpTestCaseAutoPostFields(orderId, caseId);
        UriComponentsBuilder b = UriComponentsBuilder.fromUriString(baseUrl() + PaygineApiPaths.SBP_TEST_CASE);
        form.forEach(b::queryParam);
        return b.build().encode().toUriString();
    }

    public String sbpTestCaseAction() {
        return baseUrl() + PaygineApiPaths.SBP_TEST_CASE;
    }

    /**
     * Форма {@code /test/SBPTestCase}. Заказ передаётся как {@code order_id} (параметр {@code id} шлюз игнорирует
     * и отвечает 101 «неправильный ID заказа»), подпись — sector + case_id + order_id + password
     * (именно в этом порядке; sector + order_id + case_id даёт 109). Подобрано на test.best2pay.net 07.09.2026:
     * ответ {@code <SBPTestCase><qrc_id>…</qrc_id><message>150 test case emulation started</message>}.
     */
    Map<String, String> buildSbpTestCaseForm(String orderId, int caseId, String sector, String password) {
        String id = orderId.trim();
        String caseStr = Integer.toString(caseId);
        Map<String, String> form = new LinkedHashMap<>();
        form.put("sector", sector);
        form.put("order_id", id);
        form.put("case_id", caseStr);
        form.put("mode", "1");
        form.put("signature", PaygineSignature.sign(password, sector, caseStr, id));
        return form;
    }

    Map<String, String> buildSbpPayInWithCaseForm(String orderId, String sdRef, int caseId,
                                                  String sector, String password, String signMode) {
        String id = orderId.trim();
        String caseStr = Integer.toString(caseId);
        String ref = sdRef == null ? "" : sdRef.trim();
        String signature = switch (signMode == null ? "page" : signMode) {
            case "id-case" -> PaygineSignature.sign(password, sector, id, caseStr);
            case "page-case" -> PaygineSignature.sign(password, sector, id, ref, caseStr);
            default -> PaygineSignature.sign(password, sector, id, ref);
        };
        Map<String, String> form = new LinkedHashMap<>();
        form.put("sector", sector);
        form.put("id", id);
        if (!ref.isBlank()) {
            form.put("sd_ref", ref);
        }
        form.put("case_id", caseStr);
        form.put("signature", signature);
        return form;
    }

    /** Register с mode=1 иногда отвечает голым номером заказа, это успех. */
    static Optional<Document> plainOrderDocument(String body) {
        if (body == null) {
            return Optional.empty();
        }
        String id = body.trim();
        if (!id.matches("\\d{5,}")) {
            return Optional.empty();
        }
        return PaygineXml.parse("<?xml version=\"1.0\" encoding=\"UTF-8\"?><order><id>"
                + id + "</id><state>REGISTERED</state></order>");
    }

    static String describeNonXml(String path, String body) {
        if (body == null || body.isBlank()) {
            return "empty HTTP body";
        }
        if (isHtmlSignatureError(body)) {
            return "неверная цифровая подпись";
        }
        String low = body.toLowerCase();
        if (low.contains("403 forbidden") || low.contains("<h1>forbidden</h1>")
                || low.contains("you don't have permission to access")) {
            if (path != null && path.toLowerCase().contains("sbptestcase")) {
                return "Paygine закрыл " + path + " (403 Forbidden). Рабочий адрес имитации — "
                        + "https://test.best2pay.net/test/SBPTestCase (в корне, не под /webapi).";
            }
            return "Paygine закрыл " + path + " (403 Forbidden). С нашего адреса шлюз не пускает webapi — "
                    + "нужен allowlist IP, с которого NADOO ходит на test.best2pay.net.";
        }
        if (low.contains("оплата заказа") || low.contains("страница оплаты") || low.contains("data-sbp")) {
            return "Пришла страница оплаты Best2Pay вместо ответа " + path;
        }
        return "non-xml response";
    }

    private void warmupSbpPayInPage(String orderId, String sdRef) {
        if (sdRef == null || sdRef.isBlank()) {
            return;
        }
        try {
            String url = payInSbpRedirectUrl(orderId, sdRef, null, null, null, baseUrl(), "sha256");
            String body = getRaw(URI.create(url));
            log.info("Paygine SDPayInSBP warmup order={} bytes={}", orderId,
                    body == null ? 0 : body.length());
        } catch (Exception e) {
            log.warn("Paygine SDPayInSBP warmup failed order={}: {}", orderId, e.getMessage());
        }
    }

    /** Страница SDPayInSBP с «Упс / внутренняя ошибка» — заказ уже нельзя открыть, нужен новый Register. */
    public boolean sbpPayInPageLooksBroken(String pageUrl) {
        if (pageUrl == null || pageUrl.isBlank()) {
            return true;
        }
        try {
            String body = getRaw(URI.create(pageUrl.trim()));
            return isSbpPayInErrorHtml(body);
        } catch (Exception e) {
            log.warn("Paygine SDPayInSBP probe failed: {}", e.getMessage());
            return false;
        }
    }

    static boolean isSbpPayInErrorHtml(String body) {
        if (body == null || body.isBlank()) {
            return true;
        }
        String low = body.toLowerCase();
        if (low.contains("data-sbp") || low.contains("nspk") || low.contains("qrc")) {
            return false;
        }
        return low.contains("внутренняя ошибка")
                || low.contains("internal error")
                || low.contains("что-то пошло не так")
                || (low.contains("<title>") && low.contains("ошибка"));
    }

    /**
     * Только поля из подписи. {@code url}/{@code failurl} в query ломают проверку на СБП-странице.
     */
    private String payInPageUrl(String path, String orderId, String sdRef, String payerId,
                                String apiBase, String signKind) {
        String sector = properties.paygineSector().trim();
        String base = (apiBase == null || apiBase.isBlank()) ? baseUrl() : apiBase.replaceAll("/+$", "");
        boolean sbpTestMode = PaygineApiPaths.SD_PAY_IN_SBP.equals(path) && isTestPaygineHost(base);
        String signature = PaygineSignature.signWith(normalizeSignKind(signKind), properties.payginePassword(),
                sector, orderId, blankToNull(payerId), sdRef);
        UriComponentsBuilder b = UriComponentsBuilder
                .fromUriString(base + path)
                .queryParam("sector", sector)
                .queryParam("id", orderId)
                .queryParam("sd_ref", sdRef);
        if (payerId != null && !payerId.isBlank()) {
            b.queryParam("payer_id", payerId);
        }
        if (sbpTestMode) {
            b.queryParam("mode", "1");
        }
        b.queryParam("signature", signature);
        return b.build().encode().toUriString();
    }

    static boolean isTestPaygineHost(String apiBase) {
        if (apiBase == null) {
            return false;
        }
        return apiBase.toLowerCase().contains("test.");
    }

    /**
     * Списание сохранённой карты в Кубышку.
     * {@code webapi/Purchase} / {@code Recurring} на секторе 9778 дают 167 — не вызываем.
     * SDPayIn — браузерная страница: серверный POST часто отвечает HTML. Тогда возвращаем
     * {@code autoPost*} — фронт отправляет ту же форму с устройства пользователя.
     */
    public Optional<PayInChargeResult> payInWithSavedCard(String orderId, String sdRef, String payerId,
                                                         String cardToken, String pan,
                                                         String apiBase, String signKind) {
        return payInWithSavedCard(orderId, sdRef, payerId, cardToken, pan, null, null, null, apiBase, signKind);
    }

    public Optional<PayInChargeResult> payInWithSavedCard(String orderId, String sdRef, String payerId,
                                                         String cardToken, String pan, String parentOrderId,
                                                         String apiBase, String signKind) {
        return payInWithSavedCard(orderId, sdRef, payerId, cardToken, pan, parentOrderId, null, null, apiBase, signKind);
    }

    public Optional<PayInChargeResult> payInWithSavedCard(String orderId, String sdRef, String payerId,
                                                         String cardToken, String pan, String parentOrderId,
                                                         String returnUrl, String failUrl,
                                                         String apiBase, String signKind) {
        if (!isConfigured() || orderId == null || orderId.isBlank()) {
            return Optional.empty();
        }
        String token = cardToken == null ? "" : cardToken.trim();
        String panDigits = pan == null ? "" : pan.replaceAll("\\D", "");
        String parent = parentOrderId == null ? "" : parentOrderId.trim();
        if (token.isBlank() && panDigits.length() < 16 && !parent.matches("\\d{5,}")) {
            return Optional.empty();
        }
        String base = (apiBase == null || apiBase.isBlank()) ? baseUrl() : apiBase.replaceAll("/+$", "");
        // Только XML/редирект 3DS = успех. После неудачи token не гоняем pan/parent:
        // на тесте это HTML без операции и +20–30 с до формы; на проде хватает одной попытки.
        if (!token.isBlank()) {
            Optional<PayInChargeResult> byToken = postSdPayInSilent(
                    orderId, sdRef, null, token, null, null, null, null, base, signKind);
            if (byToken.isPresent() && (byToken.get().paid() || byToken.get().redirectUrl() != null)) {
                return byToken;
            }
            if (orderLooksPaid(orderId)) {
                lastError = null;
                lastErrorCode = null;
                return Optional.of(new PayInChargeResult(true, null));
            }
            log.warn("Paygine saved-card token not charged order {} code={} err={}",
                    orderId, lastErrorCode, lastError);
            return Optional.empty();
        }
        if (panDigits.length() >= 16) {
            Optional<PayInChargeResult> byPan = postSdPayInSilent(
                    orderId, sdRef, null, null, panDigits, null, null, null, base, signKind);
            if (byPan.isPresent() && (byPan.get().paid() || byPan.get().redirectUrl() != null)) {
                return byPan;
            }
            if (orderLooksPaid(orderId)) {
                lastError = null;
                lastErrorCode = null;
                return Optional.of(new PayInChargeResult(true, null));
            }
            log.warn("Paygine saved-card pan not charged order {} code={} err={}",
                    orderId, lastErrorCode, lastError);
            return Optional.empty();
        }
        if (parent.matches("\\d{5,}")) {
            Optional<PayInChargeResult> byParent = postSdPayInSilent(
                    orderId, sdRef, null, null, null, parent, null, null, base, signKind);
            if (byParent.isPresent() && (byParent.get().paid() || byParent.get().redirectUrl() != null)) {
                return byParent;
            }
            if (orderLooksPaid(orderId)) {
                lastError = null;
                lastErrorCode = null;
                return Optional.of(new PayInChargeResult(true, null));
            }
            log.warn("Paygine saved-card parent not charged order {} code={} err={}",
                    orderId, lastErrorCode, lastError);
        }
        return Optional.empty();
    }

    /**
     * Тихий SDPayIn: в форме и в подписи ровно один реквизит (token / pan / recurrent_id).
     */
    private Optional<PayInChargeResult> postSdPayInSilent(String orderId, String sdRef, String payerId,
                                                          String token, String panDigits, String parentOrderId,
                                                          String returnUrl, String failUrl,
                                                          String apiBase, String signKind) {
        Map<String, String> form = buildSilentPayInForm(
                orderId, sdRef, payerId, token, panDigits, parentOrderId, returnUrl, failUrl, signKind);
        if (form.isEmpty()) {
            return Optional.empty();
        }
        boolean hasToken = token != null && !token.isBlank();
        log.info("Paygine saved-card SDPayIn order {} via {} recurrent={}",
                orderId, hasToken ? "token" : (panDigits != null && panDigits.length() >= 16 ? "pan" : "parent"),
                parentOrderId != null && !parentOrderId.isBlank());
        // mode=1 и без url/failurl: иначе тестовый шлюз отвечает пустым телом (редирект
        // на failurl) и браузер открывает экран «оплата не прошла», не списав карту.
        Map<String, String> serverForm = serverSilentPayInForm(form);
        Optional<PayInChargeResult> first = readPayInResult(
                postTo(apiBase, PaygineApiPaths.SD_PAY_IN, serverForm), orderId);
        if (first.isPresent() && (first.get().paid() || first.get().redirectUrl() != null)) {
            return first;
        }
        if (orderLooksPaid(orderId)) {
            lastError = null;
            lastErrorCode = null;
            return Optional.of(new PayInChargeResult(true, null));
        }
        return first;
    }

    Map<String, String> buildSilentPayInForm(String orderId, String sdRef, String payerId,
                                             String token, String panDigits, String parentOrderId,
                                             String returnUrl, String failUrl, String signKind) {
        if (orderId == null || orderId.isBlank()) {
            return Map.of();
        }
        String sector = properties.paygineSector().trim();
        Map<String, String> form = new LinkedHashMap<>();
        form.put("sector", sector);
        form.put("id", orderId);
        if (sdRef != null && !sdRef.isBlank()) {
            form.put("sd_ref", sdRef.trim());
        }
        if (payerId != null && !payerId.isBlank()) {
            form.put("payer_id", payerId.trim());
        }
        if (returnUrl != null && !returnUrl.isBlank()) {
            form.put("url", returnUrl.trim());
        }
        if (failUrl != null && !failUrl.isBlank()) {
            form.put("failurl", failUrl.trim());
        }
        boolean hasToken = token != null && !token.isBlank();
        String pan = panDigits == null ? "" : panDigits.replaceAll("\\D", "");
        String credential = null;
        if (hasToken) {
            credential = token.trim();
            form.put("token", credential);
        } else if (pan.length() >= 16) {
            credential = pan;
            form.put("pan", pan);
            form.put("month", "12");
            form.put("year", "2030");
            form.put("cvc", "123");
            form.put("holder", "NADOO TEST");
        } else if (parentOrderId != null && parentOrderId.matches("\\d{5,}")) {
            credential = parentOrderId;
            form.put("recurrent_id", parentOrderId);
        }
        if (credential == null) {
            return Map.of();
        }
        form.put("signature", signSdPayIn(normalizeSignKind(signKind), properties.payginePassword(),
                sector, orderId, credential, payerId, sdRef));
        return form;
    }

    /**
     * Серверный SDPayIn. {@code mode=1} не входит в подпись.
     * {@code url}/{@code failurl} убираем: с ними шлюз отвечает пустым телом и уводит на экран отказа.
     */
    static Map<String, String> serverSilentPayInForm(Map<String, String> browserForm) {
        if (browserForm == null || browserForm.isEmpty()) {
            return Map.of();
        }
        Map<String, String> form = new LinkedHashMap<>(browserForm);
        form.remove("url");
        form.remove("failurl");
        form.put("mode", "1");
        return form;
    }

    private boolean isBrowserPayPage() {
        return lastError != null && lastError.contains("страница оплаты");
    }

    private Optional<PayInChargeResult> readPayInResult(Optional<Document> xml, String orderId) {
        if (xml.isEmpty()) {
            return Optional.empty();
        }
        Document doc = xml.get();
        if (PaygineXml.isError(doc)) {
            lastErrorCode = PaygineXml.child(doc, "code");
            lastError = PaygineXml.child(doc, "description");
            log.warn("Paygine saved-card pay-in error order {} code={} err={}",
                    orderId, lastErrorCode, lastError);
            return Optional.empty();
        }
        String state = firstNonBlank(doc, "state", "order_state");
        if (state.isBlank()) {
            state = PaygineXml.descendant(doc, "state");
        }
        if (isPaidOrderState(state) || isExplicitPayInSuccess(state)) {
            lastError = null;
            lastErrorCode = null;
            log.info("Paygine saved-card pay-in approved order {} state={}", orderId, state);
            return Optional.of(new PayInChargeResult(true, null));
        }
        if (state.isBlank() && orderLooksPaid(orderId)) {
            lastError = null;
            lastErrorCode = null;
            log.info("Paygine saved-card pay-in confirmed via Order API order {}", orderId);
            return Optional.of(new PayInChargeResult(true, null));
        }
        String redirect = firstNonBlank(doc, "redirect", "url", "acs_url", "redirect_url");
        if (redirect.isBlank()) {
            redirect = PaygineXml.descendant(doc, "redirect");
        }
        if (redirect.startsWith("http")) {
            lastError = null;
            lastErrorCode = null;
            log.info("Paygine saved-card pay-in needs redirect order {} state={}", orderId, state);
            return Optional.of(new PayInChargeResult(false, redirect));
        }
        lastError = state.isBlank() ? "saved card pay-in not approved" : "state=" + state;
        lastErrorCode = "state";
        log.warn("Paygine saved-card pay-in not approved order {} state={}", orderId, state);
        return Optional.empty();
    }

    public Optional<String> reverse(String orderId, String sdRef, BigDecimal amountRub) {
        return reverse(orderId, sdRef, amountRub, null);
    }

    public Optional<String> reverse(String orderId, String sdRef, BigDecimal amountRub, String uniqueKey) {
        if (!isConfigured() || orderId == null || orderId.isBlank()) {
            return Optional.empty();
        }
        long kop = (amountRub != null && amountRub.compareTo(BigDecimal.ZERO) > 0) ? toKopecks(amountRub) : 0;
        if (sdRef != null && !sdRef.isBlank()) {
            Optional<Long> piggy = getBalanceKopecks(sdRef);
            if (piggy.isPresent() && piggy.get() > 0 && (kop <= 0 || piggy.get() < kop)) {
                log.info("Paygine reverse amount capped to piggy {} kop (requested {})", piggy.get(), kop);
                kop = piggy.get();
            }
        }
        Optional<String> op = sdReverseOnce(orderId, sdRef, kop, true);
        if (op.isPresent() || connectFailed()) {
            return op;
        }
        log.warn("Paygine SDReverse failed order {} code={} err={}, trying webapi/Reverse",
                orderId, lastErrorCode, lastError);
        op = classicReverse(orderId, kop, "id");
        if (op.isPresent() || connectFailed()) {
            return op;
        }
        if (uniqueKey != null && !uniqueKey.isBlank()) {
            log.debug("Paygine reverse skipped unique_key");
        }
        return Optional.empty();
    }

    private boolean connectFailed() {
        return "connect".equals(lastErrorCode);
    }

    private Optional<String> sdReverseOnce(String orderId, String sdRef, long kop, boolean includeAmount) {
        String sector = properties.paygineSector().trim();
        String currency = properties.paygineCurrency();
        Map<String, String> form = new LinkedHashMap<>();
        form.put("sector", sector);
        form.put("id", orderId);
        if (includeAmount && kop > 0) {
            form.put("amount", Long.toString(kop));
            form.put("currency", currency);
        }
        if (sdRef != null && !sdRef.isBlank()) {
            form.put("sd_ref", sdRef);
        }
        form.put("signature", PaygineSignature.sign(properties.payginePassword(),
                sector, orderId, form.get("amount"), form.get("currency"), form.get("sd_ref")));
        Optional<String> op = postSd(PaygineApiPaths.SD_REVERSE, form, orderId);
        if (op.isPresent() || connectFailed() || !"139".equals(lastErrorCode) || !(includeAmount && kop > 0)) {
            return op;
        }
        form.put("fiscal_positions", fiscalPositions(kop));
        return postSd(PaygineApiPaths.SD_REVERSE, form, orderId);
    }

    private Optional<String> classicReverse(String orderId, long kop, String idField) {
        String sector = properties.paygineSector().trim();
        String currency = properties.paygineCurrency();
        Map<String, String> form = new LinkedHashMap<>();
        form.put("sector", sector);
        form.put(idField, orderId);
        if (kop > 0) {
            form.put("amount", Long.toString(kop));
            form.put("currency", currency);
        }
        form.put("signature", PaygineSignature.sign(properties.payginePassword(),
                sector, orderId, form.get("amount"), form.get("currency")));
        log.info("Paygine classic Reverse field={}", idField);
        Optional<String> op = postSd(PaygineApiPaths.REVERSE, form, orderId);
        if (op.isPresent() || connectFailed() || !"139".equals(lastErrorCode) || kop <= 0) {
            return op;
        }
        form.put("fiscal_positions", fiscalPositions(kop));
        return postSd(PaygineApiPaths.REVERSE, form, orderId);
    }

    /**
     * Комиссия / доля площадки: Register → SDPurchase (acc_number + fiscal_positions по схеме Кубышки).
     * Подпись: sector, id, amount, currency, sd_ref, unique_key, password.
     */
    public Optional<String> purchaseFromPiggy(String sdRef, BigDecimal amountRub, String uniqueKey) {
        return purchaseFromPiggy(sdRef, amountRub, uniqueKey, null);
    }

    public Optional<String> purchaseFromPiggy(String sdRef, BigDecimal amountRub, String uniqueKey,
                                              String customerContact) {
        if (!isConfigured() || sdRef == null || sdRef.isBlank() || amountRub == null
                || amountRub.compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.empty();
        }
        String acc = properties.payginePlatformAccount();
        if (acc.isBlank()) {
            log.warn("Paygine SDPurchase skipped: no PAYGINE_PLATFORM_ACCOUNT / SBER_IP_ACCOUNT_NUMBER");
            return Optional.empty();
        }
        String uk = sanitizeUniqueKey(uniqueKey);
        Optional<String> orderId = registerPayoutOrderId(sdRef, amountRub, uk, true, customerContact);
        if (orderId.isEmpty() && isFiscalLengthReject()) {
            log.warn("Paygine fee Register fiscal length reject, retry short fiscal sd_ref={}", sdRef);
            forgetPayoutOrder(sdRef, uk);
            orderId = registerPayoutOrderId(sdRef, amountRub, uk, false, null);
        }
        if (orderId.isEmpty()) {
            return Optional.empty();
        }
        long kop = toKopecks(amountRub);
        String sector = properties.paygineSector().trim();
        String currency = properties.paygineCurrency();
        String amountKop = Long.toString(kop);
        Map<String, String> form = new LinkedHashMap<>();
        form.put("sector", sector);
        form.put("id", orderId.get());
        form.put("amount", amountKop);
        form.put("currency", currency);
        form.put("sd_ref", sdRef);
        form.put("description", "NADOO");
        if (uk != null) {
            form.put("unique_key", uk);
        }
        form.put("fiscal_positions", platformFeeFiscalPositions(kop));
        form.put("fiscaldata", platformFeeFiscalData(kop, customerContact));
        form.put("acc_number", acc);
        form.put("signature", PaygineSignature.sign(properties.payginePassword(),
                sector, orderId.get(), amountKop, currency, sdRef, form.get("unique_key")));
        log.info("Paygine SDPurchase platform acc last4={} amountKop={}",
                acc.substring(acc.length() - 4), amountKop);
        Optional<String> paid = postSd(PaygineApiPaths.SD_PURCHASE, form, orderId.get());
        if (paid.isPresent() || !isFiscalLengthReject()) {
            return paid;
        }
        // Стенд отклоняет длинный fiscaldata — повторяем только с коротким fiscal_positions.
        log.warn("Paygine SDPurchase fiscal length reject, retry short fiscal order {}", orderId.get());
        form.remove("fiscaldata");
        form.put("fiscal_positions", fiscalPositions(kop));
        return postSd(PaygineApiPaths.SD_PURCHASE, form, orderId.get());
    }

    /**
     * Выплата с Кубышки на карту: Register (fiscal) → SDPayOut с id нового заказа.
     * Подпись: sector, id, token, client_ref, to_client_ref_stock, pan, amount, currency, sd_ref, unique_key.
     */
    public Optional<String> payOutCard(String sdRef, BigDecimal amountRub, String pan, String clientRef,
                                       String uniqueKey) {
        return payOutToCard(sdRef, amountRub, pan, null, uniqueKey);
    }

    /**
     * SDPayOut: полный PAN (тест) и/или token привязанной карты.
     * Подпись как в схеме Кубышки: sector, id, token, pan, amount, currency, sd_ref, unique_key.
     */
    public Optional<String> payOutToCard(String sdRef, BigDecimal amountRub, String pan, String token,
                                         String uniqueKey) {
        if (!isConfigured() || sdRef == null || sdRef.isBlank() || amountRub == null
                || amountRub.compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.empty();
        }
        String panDigits = pan == null ? "" : pan.replaceAll("\\D", "");
        String tok = token == null ? "" : token.trim();
        if (panDigits.length() < 16 && tok.isBlank()) {
            log.warn("Paygine SDPayOut skipped: no pan/token sd_ref={}", sdRef);
            return Optional.empty();
        }
        String uk = sanitizeUniqueKey(uniqueKey);
        Optional<String> orderId = registerPayoutOrderId(sdRef, amountRub, uk);
        if (orderId.isEmpty()) {
            return Optional.empty();
        }
        String sector = properties.paygineSector().trim();
        String currency = properties.paygineCurrency();
        String amountKop = Long.toString(toKopecks(amountRub));
        Map<String, String> form = new LinkedHashMap<>();
        form.put("sector", sector);
        form.put("id", orderId.get());
        if (!tok.isBlank()) {
            form.put("token", tok);
        }
        if (panDigits.length() >= 16) {
            form.put("pan", panDigits);
        }
        form.put("amount", amountKop);
        form.put("currency", currency);
        form.put("sd_ref", sdRef);
        if (uk != null) {
            form.put("unique_key", uk);
        }
        form.put("signature", signPayOut(sector, orderId.get(), tok, panDigits, amountKop, currency, sdRef, uk));
        Optional<String> first = postSd(PaygineApiPaths.SD_PAY_OUT, form, orderId.get());
        if (first.isPresent()) {
            return first;
        }
        // 113 = альтернативная раскладка подписи; 171 = битый/чужой token (часто после СБП-оплаты,
        // когда в ЛК лежит токен другой привязки) — на том же заказе пробуем только PAN.
        if ("113".equals(lastErrorCode)) {
            form.put("signature", PaygineSignature.sign(properties.payginePassword(),
                    sector, orderId.get(), panDigits.length() >= 16 ? panDigits : tok,
                    amountKop, currency, sdRef, uk));
            first = postSd(PaygineApiPaths.SD_PAY_OUT, form, orderId.get());
            if (first.isPresent()) {
                return first;
            }
        }
        if (!tok.isBlank() && panDigits.length() >= 16
                && ("171".equals(lastErrorCode)
                || (lastError != null && lastError.toLowerCase().contains("token")))) {
            log.warn("Paygine SDPayOut retry PAN-only after token reject order={} code={}",
                    orderId.get(), lastErrorCode);
            form.remove("token");
            form.put("signature", signPayOut(sector, orderId.get(), "", panDigits, amountKop, currency, sdRef, uk));
            first = postSd(PaygineApiPaths.SD_PAY_OUT, form, orderId.get());
            if (first.isPresent()) {
                return first;
            }
        }
        forgetPayoutOrder(sdRef, uk);
        return Optional.empty();
    }

    private String signPayOut(String sector, String orderId, String token, String pan,
                              String amountKop, String currency, String sdRef, String uniqueKey) {
        if (token != null && !token.isBlank() && pan != null && pan.length() >= 16) {
            return PaygineSignature.sign(properties.payginePassword(),
                    sector, orderId, token, pan, amountKop, currency, sdRef, uniqueKey);
        }
        if (token != null && !token.isBlank()) {
            return PaygineSignature.sign(properties.payginePassword(),
                    sector, orderId, token, amountKop, currency, sdRef, uniqueKey);
        }
        return PaygineSignature.sign(properties.payginePassword(),
                sector, orderId, pan, amountKop, currency, sdRef, uniqueKey);
    }

    /**
     * Выплата на р/с (SDPurchase с реквизитами платёжки). Подпись как у SDPurchase.
     */
    public Optional<String> purchaseToAccount(String sdRef, BigDecimal amountRub, String uniqueKey,
                                              String recipientName, String inn, String bic, String account,
                                              String purpose) {
        if (!isConfigured() || sdRef == null || sdRef.isBlank() || amountRub == null
                || amountRub.compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.empty();
        }
        String bicDigits = bic == null ? "" : bic.replaceAll("\\D", "");
        String accDigits = account == null ? "" : account.replaceAll("\\D", "");
        if (bicDigits.length() != 9 || accDigits.length() != 20) {
            log.warn("Paygine SDPurchase to account skipped: bic/acc invalid sd_ref={}", sdRef);
            return Optional.empty();
        }
        String uk = sanitizeUniqueKey(uniqueKey);
        Optional<String> orderId = registerPayoutOrderId(sdRef, amountRub, uk);
        if (orderId.isEmpty()) {
            return Optional.empty();
        }
        String sector = properties.paygineSector().trim();
        String currency = properties.paygineCurrency();
        String amountKop = Long.toString(toKopecks(amountRub));
        Map<String, String> form = new LinkedHashMap<>();
        form.put("sector", sector);
        form.put("id", orderId.get());
        form.put("amount", amountKop);
        form.put("currency", currency);
        form.put("sd_ref", sdRef);
        form.put("description", asciiDescription(purpose != null ? purpose : "NADOO payout"));
        if (uk != null) {
            form.put("unique_key", uk);
        }
        form.put("acc_number", accDigits);
        form.put("fiscal_positions", fiscalPositions(toKopecks(amountRub)));
        if (recipientName != null && !recipientName.isBlank()) {
            form.put("P016", truncate(recipientName, 160));
            form.put("fio", truncate(recipientName, 160));
        }
        form.put("P014", bicDigits);
        form.put("P017", accDigits);
        if (inn != null && inn.replaceAll("\\D", "").length() >= 10) {
            form.put("P061", inn.replaceAll("\\D", ""));
        }
        form.put("P018", "01");
        form.put("P021", "5");
        form.put("P024", asciiDescription(purpose != null ? purpose : "NADOO"));
        form.put("signature", PaygineSignature.sign(properties.payginePassword(),
                sector, orderId.get(), amountKop, currency, sdRef, form.get("unique_key")));
        return postSd(PaygineApiPaths.SD_PURCHASE, form, orderId.get());
    }

    public Optional<String> payOutSbp(String sdRef, BigDecimal amountRub, String phone, String bankId,
                                      String uniqueKey) {
        if (!isConfigured() || sdRef == null || sdRef.isBlank() || amountRub == null
                || amountRub.compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.empty();
        }
        String phoneDigits = phone == null ? "" : phone.replaceAll("\\D", "");
        if (phoneDigits.length() < 10 || bankId == null || bankId.isBlank()) {
            log.warn("Paygine SDPayOutSBP skipped: phone/bank_id missing sd_ref={}", sdRef);
            return Optional.empty();
        }
        if (phoneDigits.length() == 10) {
            phoneDigits = "7" + phoneDigits;
        }
        String bank = bankId.trim();
        String uk = sanitizeUniqueKey(uniqueKey);
        String currency = properties.paygineCurrency();
        String amountKop = Long.toString(toKopecks(amountRub));
        // Как успешный CREDIT_BY_QR 2000 ₽ 08.09 (заказ 14252651): сначала Register, потом Precheck с id.
        Optional<String> registered = registerPayoutOrderId(sdRef, amountRub, uk);
        if (registered.isEmpty()) {
            return Optional.empty();
        }
        String registeredId = registered.get();
        Optional<Document> preXml = post(PaygineApiPaths.SD_PAY_OUT_SBP_PRECHECK,
                buildSbpPrecheckForm(sdRef, registeredId, phoneDigits, bank, amountKop, currency));
        rememberPrecheckError(preXml);
        if (precheckFailed(preXml)) {
            forgetPayoutOrder(sdRef, uk);
            return Optional.empty();
        }
        String precheckId = firstNonBlank(preXml.get(), "precheck_id");
        String orderId = firstNonBlank(preXml.get(), "order_id");
        if (orderId.isBlank()) {
            orderId = registeredId;
        }
        if (precheckId.isBlank()) {
            log.warn("Paygine SDPayOutSBPPrecheck missing precheck_id sd_ref={}", sdRef);
            forgetPayoutOrder(sdRef, uk);
            return Optional.empty();
        }
        String sector = properties.paygineSector().trim();
        Map<String, String> pay = new LinkedHashMap<>();
        pay.put("sector", sector);
        pay.put("id", orderId);
        pay.put("precheck_id", precheckId);
        pay.put("sd_ref", sdRef);
        if (uk != null) {
            pay.put("unique_key", uk);
        }
        // sector, id, sd_ref, precheck_id, unique_key, password
        pay.put("signature", PaygineSignature.sign(properties.payginePassword(),
                sector, orderId, sdRef, precheckId, pay.get("unique_key")));
        Optional<String> paid = postSd(PaygineApiPaths.SD_PAY_OUT_SBP, pay, orderId);
        if (paid.isEmpty()) {
            forgetPayoutOrder(sdRef, uk);
        }
        return paid;
    }

    /**
     * Подпись Precheck: sector, id, token, phone, bank_id, amount, fee, currency — только
     * переданные поля. Без id: amount/currency обязательны. С id: сумма берётся из заказа.
     */
    Map<String, String> buildSbpPrecheckForm(String sdRef, String orderId, String phoneDigits, String bankId,
                                            String amountKop, String currency) {
        String sector = properties.paygineSector().trim();
        String bank = bankId == null ? "" : bankId.trim();
        Map<String, String> pre = new LinkedHashMap<>();
        pre.put("sector", sector);
        pre.put("sd_ref", sdRef);
        pre.put("phone", phoneDigits);
        pre.put("bank_id", bank);
        if (orderId != null && !orderId.isBlank()) {
            pre.put("id", orderId);
            pre.put("amount", amountKop);
            pre.put("currency", currency);
            pre.put("description", "NADOO");
            pre.put("signature", PaygineSignature.sign(properties.payginePassword(),
                    sector, orderId, phoneDigits, bank, amountKop, currency));
        } else {
            pre.put("amount", amountKop);
            pre.put("currency", currency);
            pre.put("description", "NADOO");
            pre.put("signature", PaygineSignature.sign(properties.payginePassword(),
                    sector, phoneDigits, bank, amountKop, currency));
        }
        return pre;
    }

    private void rememberPrecheckError(Optional<Document> preXml) {
        if (preXml.isEmpty()) {
            return;
        }
        if (!PaygineXml.isError(preXml.get())) {
            lastError = null;
            lastErrorCode = null;
            return;
        }
        lastErrorCode = PaygineXml.child(preXml.get(), "code");
        lastError = PaygineXml.child(preXml.get(), "description");
        log.warn("Paygine SDPayOutSBPPrecheck error: {} {}", lastErrorCode, lastError);
    }

    private static boolean precheckFailed(Optional<Document> preXml) {
        return preXml.isEmpty() || PaygineXml.isError(preXml.get());
    }

    static boolean sbpPrecheckNeedsRegisteredOrder(String errorCode) {
        return "139".equals(errorCode) || "130".equals(errorCode);
    }

    private Optional<String> postSd(String path, Map<String, String> form, String fallbackId) {
        Optional<Document> xml = post(path, form);
        if (xml.isEmpty()) {
            lastErrorCode = lastErrorCode == null ? "empty" : lastErrorCode;
            return Optional.empty();
        }
        Document doc = xml.get();
        if (PaygineXml.isError(doc)) {
            String code = PaygineXml.child(doc, "code");
            lastErrorCode = code;
            if ("299".equals(code)) {
                String dupState = PaygineXml.descendant(doc, "state");
                if (!dupState.isBlank() && !isSuccessfulSdState(dupState)) {
                    log.warn("Paygine {} duplicate unique_key not approved state={}", path, dupState);
                    lastError = "duplicate state=" + dupState;
                    return Optional.empty();
                }
                String dupId = PaygineXml.descendant(doc, "id");
                log.info("Paygine {} duplicate unique_key, treating as success id={}", path, dupId);
                lastError = null;
                lastErrorCode = null;
                return Optional.of(dupId.isBlank() ? fallbackId : dupId);
            }
            log.warn("Paygine {} error: {} {}", path, code, PaygineXml.child(doc, "description"));
            lastError = PaygineXml.child(doc, "description");
            return Optional.empty();
        }
        String opId = firstNonBlank(doc, "id", "order_id");
        String state = firstNonBlank(doc, "state", "order_state");
        if (!state.isBlank() && !isSuccessfulSdState(state)) {
            log.warn("Paygine {} not approved: state={} id={}", path, state, opId);
            lastError = "state=" + state;
            lastErrorCode = "state";
            return Optional.empty();
        }
        lastError = null;
        lastErrorCode = null;
        return Optional.of(opId.isBlank() ? fallbackId : opId);
    }

    public static String sanitizeUniqueKey(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String t = raw.replaceAll("[^0-9A-Za-z_-]", "");
        return t.isBlank() ? null : (t.length() <= 64 ? t : t.substring(0, 64));
    }

    public Optional<Long> getBalanceKopecks(String sdRef) {
        if (!isConfigured() || sdRef == null || sdRef.isBlank()) {
            return Optional.empty();
        }
        String sector = properties.paygineSector().trim();
        Map<String, String> form = new LinkedHashMap<>();
        form.put("sector", sector);
        form.put("sd_ref", sdRef);
        form.put("signature", PaygineSignature.sign(properties.payginePassword(), sector, sdRef));
        Optional<Document> xml = post(PaygineApiPaths.SD_GET_BALANCE, form);
        if (xml.isEmpty()) {
            return Optional.empty();
        }
        if (PaygineXml.isError(xml.get())) {
            lastErrorCode = PaygineXml.child(xml.get(), "code");
            lastError = PaygineXml.child(xml.get(), "description");
            if (lastError == null || lastError.isBlank()) {
                lastError = lastErrorCode;
            }
            log.warn("Paygine SDGetBalance error: {} {} sd_ref={}", lastErrorCode, lastError, sdRef);
            return Optional.empty();
        }
        String bal = firstNonBlank(xml.get(), "available", "availableBalance", "balance", "amount");
        if (bal.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Long.parseLong(bal.replaceAll("[^0-9-]", "")));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    Optional<Document> post(String path, Map<String, String> fields) {
        return postTo(baseUrl(), path, fields);
    }

    Optional<Document> postTo(String apiBase, String path, Map<String, String> fields) {
        URI uri = URI.create(apiBase.replaceAll("/+$", "") + path);
        return exchange("POST", path, uri, encodeForm(fields));
    }

    Optional<Document> getForm(String path, Map<String, String> fields) {
        UriComponentsBuilder b = UriComponentsBuilder.fromUriString(baseUrl() + path);
        if (fields != null) {
            fields.forEach((k, v) -> {
                if (v != null) {
                    b.queryParam(k, v);
                }
            });
        }
        return exchange("GET", path, b.build().encode().toUri(), null);
    }

    private String getRaw(URI uri) throws Exception {
        String connectHost = properties.paygineConnectHost();
        if (!connectHost.isBlank()) {
            return PaygineHttps.get(uri, FALLBACK_CONNECT_MS, 15_000, connectHost, properties.paygineConnectPort());
        }
        return PaygineHttps.getUrlConnection(uri, FALLBACK_CONNECT_MS, 15_000);
    }

    private Optional<Document> exchange(String method, String path, URI uri, String formBody) {
        String connectHost = properties.paygineConnectHost();
        try {
            String body;
            if (!connectHost.isBlank()) {
                int connectPort = properties.paygineConnectPort();
                log.info("Paygine {} {} via {}:{} SNI {}", method, path, connectHost, connectPort, uri.getHost());
                if ("GET".equalsIgnoreCase(method)) {
                    body = PaygineHttps.get(uri, FALLBACK_CONNECT_MS, READ_MS, connectHost, connectPort);
                } else {
                    body = PaygineHttps.post(uri, formBody == null ? "" : formBody, FALLBACK_CONNECT_MS, READ_MS,
                            connectHost, connectPort);
                }
            } else {
                log.info("Paygine {} {} {}", method, path, uri.getHost());
                if ("GET".equalsIgnoreCase(method)) {
                    body = PaygineHttps.getUrlConnection(uri, FALLBACK_CONNECT_MS, READ_MS);
                } else {
                    body = PaygineHttps.postUrlConnection(uri, formBody == null ? "" : formBody,
                            FALLBACK_CONNECT_MS, READ_MS);
                }
            }
            return parseResponse(path, body);
        } catch (Exception e) {
            // pay.best2pay.net отвечает на тестовый сектор 109. Это не запасной путь:
            // подпись тестового сектора он не принимает, а форма из такого ответа не открывается.
            log.warn("Paygine {} {} failed: {}", method, path, e.getMessage());
            boolean down = PaygineHttps.isConnectFailure(e) || PaygineHttps.isTlsFailure(e);
            lastErrorCode = down ? "connect" : "http";
            lastError = down
                    ? "Платёжный сервис сейчас недоступен. Попробуйте ещё раз через минуту."
                    : PaygineHttps.humanize(e);
            return Optional.empty();
        }
    }

    private static String encodeForm(Map<String, String> fields) {
        StringBuilder encoded = new StringBuilder();
        if (fields == null) {
            return "";
        }
        fields.forEach((k, v) -> {
            if (v == null) {
                return;
            }
            if (encoded.length() > 0) {
                encoded.append('&');
            }
            encoded.append(URLEncoder.encode(k, StandardCharsets.UTF_8))
                    .append('=')
                    .append(URLEncoder.encode(v, StandardCharsets.UTF_8));
        });
        return encoded.toString();
    }

    private static String normalizeSignKind(String kind) {
        if (kind == null || kind.isBlank() || "sha256-fiscal".equals(kind)) {
            return "sha256";
        }
        return kind;
    }

    static String signSdPayIn(String kind, String password, String sector, String orderId,
                              String credential, String payerId, String sdRef) {
        if (credential != null && !credential.isBlank()) {
            return PaygineSignature.signWith(kind, password, sector, orderId, credential,
                    blankToNull(payerId), blankToNull(sdRef));
        }
        return PaygineSignature.signWith(kind, password, sector, orderId,
                blankToNull(payerId), blankToNull(sdRef));
    }

    private boolean isSignatureReject() {
        return "109".equals(lastErrorCode)
                || (lastError != null && lastError.toLowerCase().contains("цифров"));
    }

    static boolean isHtmlSignatureError(String body) {
        if (body == null || body.isBlank()) {
            return false;
        }
        String low = body.toLowerCase();
        return low.contains("неверная цифровая подпись")
                || low.contains("invalid signature")
                || low.contains("invalid digital signature");
    }

    private Optional<Document> parseResponse(String path, String body) {
        if (body == null || body.isBlank()) {
            String statusNote = PaygineHttps.consumeStatus();
            log.warn("Paygine {} empty body {}", path, statusNote);
            lastError = "Платёжный центр не подтвердил списание с привязанной карты";
            lastErrorCode = "empty";
            return Optional.empty();
        }
        Optional<Document> plainId = plainOrderDocument(body);
        if (plainId.isPresent()) {
            lastError = null;
            lastErrorCode = null;
            log.info("Paygine {} plain order id", path);
            return plainId;
        }
        Optional<Document> doc = PaygineXml.parse(body);
        if (doc.isEmpty()) {
            String preview = body.replaceAll("\\s+", " ");
            if (preview.length() > 240) {
                preview = preview.substring(0, 240);
            }
            log.warn("Paygine {} non-XML preview={}", path, preview);
            lastError = describeNonXml(path, body);
            if (isHtmlSignatureError(body)) {
                lastErrorCode = "109";
            } else if (lastError != null && lastError.contains("403")) {
                lastErrorCode = "403";
            } else {
                lastErrorCode = "html";
            }
        }
        return doc;
    }

    private String baseUrl() {
        String u = properties.paygineApiUrl();
        if (u == null || u.isBlank()) {
            return "https://test.best2pay.net";
        }
        return u.replaceAll("/+$", "");
    }

    static String fiscalPositions(long kopecks) {
        return "1;" + Math.max(0, kopecks) + ";6;" + sanitizeFiscalName("NADOO");
    }

    /**
     * На Register сектор 9778 отклоняет суффикс ;4;4 (код 191 length).
     * Полный расчёт (paymentMethodType 4) — только в fiscaldata на SDPurchase.
     */
    static String platformFeeFiscalPositions(long kopecks) {
        return fiscalPositions(kopecks);
    }

    static String platformFeeFiscalData(long kopecks, String customerContact) {
        long price = Math.max(0, kopecks);
        String contact = feeContact(customerContact);
        String contactJson = contact == null ? "" : "\"customerContact\":\"" + contact + "\",";
        return "{" + contactJson
                + "\"items\":[{\"quantity\":1.000,\"price\":" + price
                + ",\"tax\":6,\"text\":\"NADOO\",\"paymentMethodType\":4,\"paymentSubjectType\":4}]}";
    }

    static String feeContact(String raw) {
        if (raw == null) {
            return null;
        }
        String t = raw.trim();
        if (t.contains("@") && t.length() <= 64 && t.matches("[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+")) {
            return t;
        }
        String digits = t.replaceAll("\\D", "");
        if (digits.length() >= 10 && digits.length() <= 15) {
            return digits;
        }
        return null;
    }

    private boolean isFiscalLengthReject() {
        return lastError != null && lastError.toLowerCase().contains("fiscal")
                && lastError.toLowerCase().contains("length");
    }

    static String sanitizeFiscalName(String name) {
        String t = name.replace(';', ' ').replace('|', ' ').replaceAll("\\s+", " ").trim();
        if (t.isEmpty()) {
            t = "NADOO";
        }
        return t.length() <= 120 ? t : t.substring(0, 120);
    }

    static long toKopecks(BigDecimal amountRub) {
        if (amountRub == null) {
            return 0;
        }
        return amountRub.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValueExact();
    }

    public static BigDecimal fromKopecks(long kopecks) {
        return BigDecimal.valueOf(kopecks).movePointLeft(2).setScale(2, RoundingMode.HALF_UP);
    }

    static String asciiDescription(String s) {
        String t = s.replaceAll("[^\\p{ASCII}]", " ").replaceAll("\\s+", " ").trim();
        return t.isEmpty() ? "NADOO" : truncate(t, 200);
    }

    static String truncate(String s, int max) {
        if (s == null) {
            return null;
        }
        String t = s.trim();
        return t.length() <= max ? t : t.substring(0, max);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static String firstNonBlank(Document doc, String... tags) {
        for (String t : tags) {
            String v = PaygineXml.child(doc, t);
            if (v != null && !v.isBlank()) {
                return v;
            }
        }
        return "";
    }

    public record RegisteredOrder(String orderId, String state, String sdRef, String apiBase, String signKind) {}
}
