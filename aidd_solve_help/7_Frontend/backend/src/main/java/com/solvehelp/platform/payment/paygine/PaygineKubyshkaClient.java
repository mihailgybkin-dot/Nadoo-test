package com.solvehelp.platform.payment.paygine;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;
import org.w3c.dom.Document;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * HTTP-клиент Best2Pay (Кубышка): Register, SDPayIn, SDPayInDebit, SDComplete, SDReverse, SDPurchase, SDPayOut, SDPayOutSBP, SDGetBalance.
 */
@Slf4j
@Component
public class PaygineKubyshkaClient {

    /** Reverse-tunnel через ПК: 4 с часто даёт «Платёжный сервис недоступен». */
    private static final int FALLBACK_CONNECT_MS = 12_000;
    private static final int READ_MS = 25_000;
    /** Текст позиции чека SDPurchase (ОФД). */
    public static final String FISCAL_SERVICE_FEE_TEXT = "Сервисный сбор Nadoo";
    /** Поставщик в fiscaldata (Anna 04.12.2026) — ИП Nadoo. */
    public static final String FISCAL_SUPPLIER_INN = "190402023103";
    public static final String FISCAL_SUPPLIER_NAME = "ИП Губкин Михаил Александрович";
    /** Временно; позже заменить на рабочий номер. */
    public static final String FISCAL_SUPPLIER_PHONE = "+79230158888";

    /** Фоновый SDGetBalance — короткий, иначе душит SDPayIn/SDPayOut. */
    private static final int BALANCE_READ_MS = 2_500;
    /** Тихий SDPayIn: короткий — ACS HTML через туннель иначе ждёт весь read. */
    private static final int PAY_IN_READ_MS = 8_000;
    private static final int PAY_IN_CONNECT_RETRIES = 1;
    /** После connect/timeout не дёргаем balance N мс — освобождаем туннель под PayIn/PayOut. */
    private static final long TUNNEL_COOLDOWN_MS = 60_000L;
    /** Лимит фоновых SDGetBalance: иначе планировщик держит туннель минутами. */
    private static final int BALANCE_BURST_MAX = 6;
    private static final long BALANCE_BURST_WINDOW_MS = 30_000L;
    /**
     * ACS на тесте часто отвечает дольше 12с; короткий read давал ложный
     * «сервис недоступен», хотя Register/Order по туннелю живы.
     */
    private static final int DEBIT_READ_MS = 28_000;
    /** SDReverse на тесте часто >25с; ответ может потеряться, хотя op уже в кабинете. */
    private static final int REVERSE_READ_MS = 45_000;
    /** SDPayOut keep/удержание из залога на тесте часто >25с (Read timed out при живом APPROVED). */
    private static final int PAYOUT_READ_MS = 45_000;

    private final EscrowPaymentProperties properties;
    private volatile String lastError;
    private volatile String lastErrorCode;
    /** Банк явно отказал из‑за нехватки средств. Не затирается общим текстом «привяжите карту». */
    private volatile boolean lastInsufficientFunds;
    /** Последнее не-XML тело (Notify Redirect / страница ошибки) — для дожима Notify. */
    private volatile String lastRawBody;
    private volatile long tunnelCooldownUntilMs;
    private final long[] balanceCallTimes = new long[BALANCE_BURST_MAX];
    private int balanceCallIdx;
    /** Один Register на unique_key: иначе каждый ретрай плодит «Registered» в кабинете Б2П. */
    private final ConcurrentHashMap<String, String> payoutOrderByKey = new ConcurrentHashMap<>();
    /** Reverse-туннель однополосный: бронь/PayIn ждут, фоновый balance не конкурирует. */
    private final ReentrantLock tunnelLock = new ReentrantLock(true);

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

    /** Register с email плательщика для OFD-чека (касса сектора). */
    public Optional<RegisteredOrder> register(BigDecimal amountRub, String description, String reference,
                                              String returnUrl, String failUrl, String sdRef, boolean recurrent,
                                              boolean serverMode, String customerContact) {
        return register(amountRub, description, reference, returnUrl, failUrl, sdRef, recurrent, serverMode,
                false, customerContact);
    }

    /**
     * Заказ на вывод вознаграждения площадки. Фискальные данные только здесь:
     * полный расчёт на сумму, которая уходит на счёт ИП. На вход денег чека нет.
     */
    Optional<RegisteredOrder> registerPlatformFee(BigDecimal amountRub, String reference, String sdRef,
                                                  String customerContact) {
        return registerPlatformFee(amountRub, reference, sdRef, customerContact, true);
    }

    Optional<RegisteredOrder> registerPlatformFee(BigDecimal amountRub, String reference, String sdRef,
                                                  String customerContact, boolean feeFiscalDataOnRegister) {
        return register(amountRub, "NADOO", reference, null, null, sdRef, false, false, true,
                customerContact, feeFiscalDataOnRegister);
    }

    private Optional<RegisteredOrder> register(BigDecimal amountRub, String description, String reference,
                                               String returnUrl, String failUrl, String sdRef, boolean recurrent,
                                               boolean serverMode, boolean platformFee, String customerContact) {
        return register(amountRub, description, reference, returnUrl, failUrl, sdRef, recurrent, serverMode,
                platformFee, customerContact, true);
    }

    private Optional<RegisteredOrder> register(BigDecimal amountRub, String description, String reference,
                                               String returnUrl, String failUrl, String sdRef, boolean recurrent,
                                               boolean serverMode, boolean platformFee, String customerContact,
                                               boolean feeFiscalDataOnRegister) {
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
                sector, currency, platformFee, customerContact, feeFiscalDataOnRegister);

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
        if (platformFee) {
            // Anna: в логах без маскировки — acc_number / fiscaldata / email как ушли в ПЦ.
            log.info("Paygine Register ok orderId={} state={} ref={} amountKop={} platformFee=true acc_number={} email={} fiscaldata={}",
                    id, state, reference, kopecks,
                    form.getOrDefault("acc_number", ""),
                    form.getOrDefault("email", ""),
                    form.getOrDefault("fiscaldata", ""));
        } else {
            log.info("Paygine Register ok orderId={} state={} ref={} amountKop={}", id, state, reference, kopecks);
        }
        return Optional.of(new RegisteredOrder(id, state, sdRef, baseUrl(), "sha256"));
    }

    Map<String, String> buildRegisterForm(long kopecks, String description, String reference,
                                          String returnUrl, String failUrl, String sdRef,
                                          boolean recurrent, boolean serverMode,
                                          String sector, String currency) {
        return buildRegisterForm(kopecks, description, reference, returnUrl, failUrl, sdRef,
                recurrent, serverMode, sector, currency, false, null, true);
    }

    Map<String, String> buildRegisterForm(long kopecks, String description, String reference,
                                          String returnUrl, String failUrl, String sdRef,
                                          boolean recurrent, boolean serverMode,
                                          String sector, String currency,
                                          boolean platformFee, String customerContact) {
        return buildRegisterForm(kopecks, description, reference, returnUrl, failUrl, sdRef,
                recurrent, serverMode, sector, currency, platformFee, customerContact, true);
    }

    Map<String, String> buildRegisterForm(long kopecks, String description, String reference,
                                          String returnUrl, String failUrl, String sdRef,
                                          boolean recurrent, boolean serverMode,
                                          String sector, String currency,
                                          boolean platformFee, String customerContact,
                                          boolean feeFiscalDataOnRegister) {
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
            // Anna 10.12.2026 + B2P Fiscalization 2.4.2: JSON fiscaldata → base64, без fiscal_positions.
            if (feeFiscalDataOnRegister) {
                putFiscalDataField(form, platformFeeFiscalData(kopecks, customerContact, FISCAL_SERVICE_FEE_TEXT));
            }
            String acc = properties.payginePlatformAccount();
            if (acc != null && !acc.isBlank()) {
                form.put("acc_number", acc.replaceAll("\\D", ""));
            }
        } else {
            // На PayIn/залог НЕ ставим fiscaldata/acc_number/email — иначе OFD на всю сумму входа.
            // fiscal_positions на fee Register убран (дока 2.3+); на вход оставляем короткий ASCII
            // только если сектор без поля отвечает 139.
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
        // Email только на Register комиссии: иначе OFD шлёт чек арендатору на залог/PayIn.
        if (platformFee) {
            String contact = feeContact(customerContact);
            if (contact != null && contact.contains("@")) {
                form.put("email", contact);
            }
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
     * Исходящие SDPayOut / SDPurchase без нового заказа дают 139.
     * Нельзя передавать id заказа пополнения — ПЦ спишет всю сумму входа.
     * Fee Register: fiscaldata + acc_number (без fiscal_positions). PayIn/прочее: короткий fiscal_positions.
     * Один и тот же unique_key → тот же order id (без пачки Registered).
     */
    Optional<String> registerPayoutOrderId(String sdRef, BigDecimal amountRub, String referenceHint) {
        return registerPayoutOrderId(sdRef, amountRub, referenceHint, false, null);
    }

    Optional<String> registerPayoutOrderId(String sdRef, BigDecimal amountRub, String referenceHint,
                                           boolean platformFee, String customerContact) {
        return registerPayoutOrderId(sdRef, amountRub, referenceHint, platformFee, customerContact, true);
    }

    Optional<String> registerPayoutOrderId(String sdRef, BigDecimal amountRub, String referenceHint,
                                           boolean platformFee, String customerContact,
                                           boolean feeFiscalDataOnRegister) {
        String uk = sanitizeUniqueKey(referenceHint);
        String cacheKey = (sdRef == null ? "" : sdRef.trim()) + "|" + (uk == null ? "" : uk)
                + (platformFee ? "|fee" : "")
                + (platformFee && !feeFiscalDataOnRegister ? "|short" : "");
        String cached = payoutOrderByKey.get(cacheKey);
        if (cached != null && !cached.isBlank()) {
            log.info("Paygine payout Register reused orderId={} key={}", cached, cacheKey);
            return Optional.of(cached);
        }
        String hint = uk == null ? "po" : uk;
        String ref = truncate(hint, 100);
        Optional<String> id = (platformFee
                ? registerPlatformFee(amountRub, ref, sdRef, customerContact, feeFiscalDataOnRegister)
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
        String base = (sdRef == null ? "" : sdRef.trim()) + "|" + (uk == null ? "" : uk);
        payoutOrderByKey.remove(base);
        payoutOrderByKey.remove(base + "|fee");
        payoutOrderByKey.remove(base + "|fee|short");
    }

    public boolean orderLooksPaid(String orderId) {
        return fetchOrder(orderId).map(OrderInfo::paid).orElse(false);
    }

    /** После ACS/Debit timeout: коротко переспрашиваем Order (туннель мог дрогнуть на одном запросе). */
    private boolean waitOrderLooksPaid(String orderId, int attempts, long sleepMs) {
        for (int i = 0; i < Math.max(1, attempts); i++) {
            if (orderLooksPaid(orderId)) {
                return true;
            }
            if (i + 1 >= attempts) {
                break;
            }
            try {
                Thread.sleep(Math.max(200L, sleepMs));
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return orderLooksPaid(orderId);
            }
            resetTunnelCooldown();
        }
        return false;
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
        log.info("Paygine Operation request: POST {} sector={} id={} operation={} get_token=1 signParts=sector+id+operation",
                PaygineApiPaths.OPERATION, sector, orderId.trim(), operationId.trim());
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
        String opState = firstNonBlank(xml.get(), "state");
        String opType = firstNonBlank(xml.get(), "type");
        String opPan = firstNonBlank(xml.get(), "pan");
        if (token.isBlank()) {
            log.info("Paygine Operation response without token: order={} op={} type={} state={} pan={}",
                    orderId, operationId, opType, opState, opPan);
            return Optional.empty();
        }
        String t = token.trim();
        String maskedTok = t.length() > 8 ? t.substring(0, 4) + "..." + t.substring(t.length() - 4) : "***";
        log.info("Paygine Operation token received: order={} op={} type={} state={} pan={} token={} (len={})",
                orderId, operationId, opType, opState, opPan, maskedTok, t.length());
        return Optional.of(t);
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
        String orderState = PaygineXml.child(doc, "state");
        boolean paid = isPaidOrderState(orderState);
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
                if (orderState == null || orderState.isBlank()
                        || "REGISTERED".equalsIgnoreCase(orderState)) {
                    orderState = st;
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
        long amountKop = parseOrderAmountKop(doc);
        return new OrderInfo(paid, card, approvedOpId, reference, sdRef, blankToNull(token), amountKop,
                blankToNull(orderState));
    }

    static long parseOrderAmountKop(Document doc) {
        String raw = firstNonBlank(doc, "amount", "sum");
        if (raw.isBlank()) {
            raw = PaygineXml.descendant(doc, "amount");
        }
        if (raw.isBlank()) {
            return 0L;
        }
        try {
            return Long.parseLong(raw.replaceAll("\\D", ""));
        } catch (NumberFormatException e) {
            return 0L;
        }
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
                            String reference, String sdRef, String token, long amountKop,
                            String state) {
        public OrderInfo(boolean paid, OrderCard card, String approvedOperationId,
                         String reference, String sdRef) {
            this(paid, card, approvedOperationId, reference, sdRef, null, 0L, null);
        }

        public OrderInfo(boolean paid, OrderCard card, String approvedOperationId,
                         String reference, String sdRef, String token) {
            this(paid, card, approvedOperationId, reference, sdRef, token, 0L, null);
        }

        public OrderInfo(boolean paid, OrderCard card, String approvedOperationId,
                         String reference, String sdRef, String token, long amountKop) {
            this(paid, card, approvedOperationId, reference, sdRef, token, amountKop, null);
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

    /** Отказ банка: на карте не хватает суммы (не путать с 3DS и «привяжите карту»). */
    public boolean looksLikeInsufficientFunds() {
        if (lastInsufficientFunds) {
            return true;
        }
        return insufficientFundsText(lastErrorCode, lastError);
    }

    static boolean insufficientFundsText(String code, String description) {
        String c = code == null ? "" : code.trim();
        String text = description == null ? "" : description.toLowerCase(java.util.Locale.ROOT);
        if ("51".equals(c) || "116".equals(c)) {
            return true;
        }
        return text.contains("недостаточно")
                || text.contains("insufficient")
                || text.contains("not enough")
                || text.contains("не хватает")
                || text.contains("превышен лимит")
                || text.contains("limit exceeded")
                || text.contains("exceeds balance");
    }

    private void noteInsufficientFunds(String code, String description) {
        if (insufficientFundsText(code, description)) {
            lastInsufficientFunds = true;
        }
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

    /** URL формы двухстадийного холда карты (SDPayInDebit). */
    public String debitRedirectUrl(String orderId, String sdRef, String returnUrl, String failUrl, String payerId,
                                   String apiBase, String signKind) {
        return payInPageUrl(PaygineApiPaths.SD_PAY_IN_DEBIT, orderId, sdRef, null, apiBase, signKind);
    }

    /**
     * Anna etalon: браузерный SDPayInDebit с привязанной картой.
     * {@code GET ?sector&id&token&signature} — без sd_ref (иначе 109).
     * На странице карта ····XXXX уже подставлена, арендатор вводит только CVV.
     */
    public String debitBoundCardPageUrl(String orderId, String cardToken, String apiBase, String signKind) {
        if (orderId == null || orderId.isBlank() || cardToken == null || cardToken.isBlank()) {
            return "";
        }
        String sector = properties.paygineSector().trim();
        String tok = cardToken.trim();
        String base = (apiBase == null || apiBase.isBlank()) ? baseUrl() : apiBase.replaceAll("/+$", "");
        String signature = PaygineSignature.signWith(normalizeSignKind(signKind), properties.payginePassword(),
                sector, orderId.trim(), tok);
        return UriComponentsBuilder
                .fromUriString(base + PaygineApiPaths.SD_PAY_IN_DEBIT)
                .queryParam("sector", sector)
                .queryParam("id", orderId.trim())
                .queryParam("token", tok)
                .queryParam("signature", signature)
                .build()
                .encode()
                .toUriString();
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
     * Ссылка/payload QR для СБП (письмо Paygine: {@code SDPayInSBP} или {@code SDPayInSBPQRLink}).
     * Сначала QRLink; если пусто — страница SDPayInSBP.
     */
    public record SbpPayInLink(String pageUrl, String qrPayloadUrl, String qrcId) {
        public String bestOpenUrl() {
            if (qrPayloadUrl != null && !qrPayloadUrl.isBlank()) {
                return qrPayloadUrl.trim();
            }
            return pageUrl == null ? "" : pageUrl.trim();
        }

        public boolean hasQr() {
            return qrPayloadUrl != null && !qrPayloadUrl.isBlank();
        }
    }

    public SbpPayInLink resolveSbpPayInLink(String orderId, String sdRef, String apiBase, String signKind) {
        String page = payInSbpRedirectUrl(orderId, sdRef, null, null, null, apiBase, signKind);
        Optional<SbpPayInLink> qr = requestSbpPayInQrLink(orderId, sdRef, apiBase, signKind);
        if (qr.isPresent() && qr.get().hasQr()) {
            return new SbpPayInLink(page, qr.get().qrPayloadUrl(), qr.get().qrcId());
        }
        return new SbpPayInLink(page, null, qr.map(SbpPayInLink::qrcId).orElse(null));
    }

    /**
     * {@code POST/GET SDPayInSBPQRLink}: sector, id, sd_ref, signature (+ mode=1 на тесте).
     */
    public Optional<SbpPayInLink> requestSbpPayInQrLink(String orderId, String sdRef, String apiBase,
                                                        String signKind) {
        if (!isConfigured() || orderId == null || orderId.isBlank()
                || sdRef == null || sdRef.isBlank()) {
            return Optional.empty();
        }
        String sector = properties.paygineSector().trim();
        String base = (apiBase == null || apiBase.isBlank()) ? baseUrl() : apiBase.replaceAll("/+$", "");
        Map<String, String> form = new LinkedHashMap<>();
        form.put("sector", sector);
        form.put("id", orderId.trim());
        form.put("sd_ref", sdRef.trim());
        if (isTestPaygineHost(base)) {
            form.put("mode", "1");
        }
        form.put("signature", PaygineSignature.signWith(normalizeSignKind(signKind), properties.payginePassword(),
                sector, orderId.trim(), sdRef.trim()));
        Optional<Document> xml = postTo(base, PaygineApiPaths.SD_PAY_IN_SBP_QR, form, PAY_IN_READ_MS);
        if (xml.isEmpty()) {
            xml = getFormTo(base, PaygineApiPaths.SD_PAY_IN_SBP_QR, form, PAY_IN_READ_MS);
        }
        if (xml.isEmpty() || PaygineXml.isError(xml.get())) {
            if (xml.isPresent() && PaygineXml.isError(xml.get())) {
                log.warn("Paygine SDPayInSBPQRLink error order={} code={} msg={}",
                        orderId, PaygineXml.child(xml.get(), "code"),
                        PaygineXml.child(xml.get(), "description"));
            }
            return Optional.empty();
        }
        Document doc = xml.get();
        String payload = firstNonBlank(doc, "payload", "payload_url", "url", "qr_link", "link", "qr");
        if (payload.isBlank()) {
            payload = PaygineXml.descendant(doc, "payload");
        }
        if (payload.isBlank()) {
            payload = PaygineXml.descendant(doc, "payload_url");
        }
        String qrc = firstNonBlank(doc, "qrc_id", "qrcId");
        if (payload.isBlank() && qrc.isBlank()) {
            log.warn("Paygine SDPayInSBPQRLink empty payload order={}", orderId);
            return Optional.empty();
        }
        log.info("Paygine SDPayInSBPQRLink ok order={} qrc={} payloadLen={}",
                orderId, qrc, payload.length());
        return Optional.of(new SbpPayInLink(null, payload.isBlank() ? null : payload, qrc.isBlank() ? null : qrc));
    }

    /**
     * Имитация оплаты СБП на тестовом стенде (инструкция Paygine: Register → SDPayInSBP → SBPTestCase).
     * Сначала открываем сессию SDPayInSBP, затем test/SBPTestCase.
     * case_id на SDPayInSBP не шлём: на тесте это ломает форму («внутренняя ошибка»).
     */
    public boolean runSbpTestCase(String orderId, int caseId) {
        return runSbpTestCase(orderId, caseId, null, true);
    }

    public boolean runSbpTestCase(String orderId, int caseId, String sdRef) {
        return runSbpTestCase(orderId, caseId, sdRef, true);
    }

    /**
     * @param warmup если true — сначала GET SDPayInSBP (нужно для кнопки «имитировать СБП» в ЛК).
     *               Для тихого залога в Кубышку на тесте warmup часто не нужен и жжёт туннель ~10–30с.
     */
    public boolean runSbpTestCase(String orderId, int caseId, String sdRef, boolean warmup) {
        if (!isConfigured() || !properties.paygineTestApi()) {
            log.warn("Paygine SBPTestCase skipped: test API only");
            return false;
        }
        if (orderId == null || orderId.isBlank() || caseId <= 0) {
            return false;
        }
        String sector = properties.paygineSector().trim();
        String id = orderId.trim();
        if (warmup) {
            warmupSbpPayInPage(id, sdRef);
        }
        Map<String, String> form = buildSbpTestCaseForm(id, caseId, sector, properties.payginePassword());
        Optional<Document> xml = post(PaygineApiPaths.SBP_TEST_CASE, form);
        if (xml.isEmpty()) {
            xml = getForm(PaygineApiPaths.SBP_TEST_CASE, form);
        }
        if (xml.isPresent() && !PaygineXml.isError(xml.get())) {
            lastError = null;
            lastErrorCode = null;
            log.info("Paygine SBPTestCase ok order={} case={} warmup={}", id, caseId, warmup);
            return true;
        }
        if (xml.isPresent() && PaygineXml.isError(xml.get())) {
            lastError = PaygineXml.child(xml.get(), "description");
            lastErrorCode = PaygineXml.child(xml.get(), "code");
            if (lastError.isBlank()) {
                lastError = lastErrorCode;
            }
            log.warn("Paygine SBPTestCase error order={} case={} warmup={} code={} msg={}",
                    id, caseId, warmup, lastErrorCode, lastError);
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
        // На тесте pan+mode=1 чаще даёт XML APPROVED сервером; token часто отвечает HTML-страницей.
        // На проде сначала token из ЛК, затем pan, затем parent.
        List<String> vias = new ArrayList<>();
        if (properties.paygineTestApi()) {
            if (panDigits.length() >= 16) {
                vias.add("pan");
            }
            if (!token.isBlank()) {
                vias.add("token");
            }
            if (parent.matches("\\d{5,}")) {
                vias.add("parent");
            }
        } else {
            if (!token.isBlank()) {
                vias.add("token");
            }
            if (panDigits.length() >= 16) {
                vias.add("pan");
            }
            if (parent.matches("\\d{5,}")) {
                vias.add("parent");
            }
        }
        for (String via : vias) {
            Optional<PayInChargeResult> attempt = postSdPayInSilent(
                    orderId, sdRef, null,
                    "token".equals(via) ? token : null,
                    "pan".equals(via) ? panDigits : null,
                    "parent".equals(via) ? parent : null,
                    null, null, base, signKind);
            if (attempt.isPresent() && attempt.get().paid()) {
                return attempt;
            }
            // ACS/redirect в браузер не отдаём — только тихий PayIn.
            // После connect/timeout не дергаем Order API — туннель и так перегружен.
            if (!"connect".equals(lastErrorCode) && orderLooksPaid(orderId)) {
                lastError = null;
                lastErrorCode = null;
                return Optional.of(new PayInChargeResult(true, null));
            }
            if ("connect".equals(lastErrorCode)) {
                log.warn("Paygine saved-card {} not charged order {} code={} err={}",
                        via, orderId, lastErrorCode, lastError);
                break;
            }
            // HTML после token — пробуем следующую via (pan). Останавливаемся только если pan уже пробовали.
            if (properties.paygineTestApi() && ("html".equals(lastErrorCode) || isBrowserPayPage())
                    && "pan".equals(via)) {
                log.warn("Paygine saved-card PayIn stop after pan HTML order {} code={} err={}",
                        orderId, lastErrorCode, lastError);
                break;
            }
            log.warn("Paygine saved-card {} not charged order {} code={} err={}",
                    via, orderId, lastErrorCode, lastError);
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
        Optional<PayInChargeResult> first = Optional.empty();
        for (int attempt = 1; attempt <= PAY_IN_CONNECT_RETRIES; attempt++) {
            // Как Debit: сначала GET, затем POST — на тесте token иногда иначе отвечает.
            first = readPayInResult(
                    getFormTo(apiBase, PaygineApiPaths.SD_PAY_IN, serverForm, PAY_IN_READ_MS), orderId);
            if ((first.isEmpty() || (!first.get().paid() && first.get().redirectUrl() == null))
                    && !"connect".equals(lastErrorCode)) {
                first = readPayInResult(
                        postTo(apiBase, PaygineApiPaths.SD_PAY_IN, serverForm, PAY_IN_READ_MS), orderId);
            }
            if (first.isPresent() && (first.get().paid() || first.get().redirectUrl() != null)) {
                clearTunnelCooldown();
                return first;
            }
            if (followNotifyRedirectIfPresent(orderId) || orderLooksPaid(orderId)) {
                lastError = null;
                lastErrorCode = null;
                clearTunnelCooldown();
                return Optional.of(new PayInChargeResult(true, null));
            }
            if (!"connect".equals(lastErrorCode) && !"busy".equals(lastErrorCode)) {
                break;
            }
            if (attempt < PAY_IN_CONNECT_RETRIES) {
                log.warn("Paygine SDPayIn retry {}/{} order {} code={}",
                        attempt, PAY_IN_CONNECT_RETRIES, orderId, lastErrorCode);
                try {
                    Thread.sleep(1_500L * attempt);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        if ("html".equals(lastErrorCode) || isBrowserPayPage()) {
            lastError = "Тихий SDPayIn по карте вернул HTML без COMPLETED (заказ REGISTERED). "
                    + "На секторе 9778 token/recurrent часто не создаёт операцию без браузера.";
            lastErrorCode = "html";
        }
        return first;
    }

    private boolean isNotifyRedirectHtml(String html) {
        if (html == null || html.isBlank()) {
            return false;
        }
        String low = html.toLowerCase(java.util.Locale.ROOT);
        return low.contains("notify redirect") || low.contains("notifyform");
    }

    /** Notify Redirect после SDPayIn/Debit: один POST /webapi/Notify, затем опрос Order. */
    private boolean followNotifyRedirectIfPresent(String orderId) {
        String html = lastRawBody;
        if (html == null || orderId == null || orderId.isBlank()) {
            return false;
        }
        if (!isNotifyRedirectHtml(html)) {
            return false;
        }
        java.util.regex.Matcher act = java.util.regex.Pattern
                .compile("action=[\"']([^\"']+)", java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(html);
        if (!act.find()) {
            return false;
        }
        String action = act.group(1).trim();
        if (!action.startsWith("http")) {
            return false;
        }
        Map<String, String> fields = new LinkedHashMap<>();
        java.util.regex.Matcher inputs = java.util.regex.Pattern
                .compile("<input[^>]+>", java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(html);
        while (inputs.find()) {
            String tag = inputs.group();
            java.util.regex.Matcher n = java.util.regex.Pattern
                    .compile("name=[\"']([^\"']+)", java.util.regex.Pattern.CASE_INSENSITIVE)
                    .matcher(tag);
            java.util.regex.Matcher v = java.util.regex.Pattern
                    .compile("value=[\"']([^\"']*)", java.util.regex.Pattern.CASE_INSENSITIVE)
                    .matcher(tag);
            if (n.find()) {
                fields.put(n.group(1), v.find() ? v.group(1) : "");
            }
        }
        if (fields.isEmpty()) {
            return false;
        }
        try {
            URI uri = URI.create(action);
            String path = uri.getRawPath() == null ? "/" : uri.getRawPath();
            if (uri.getRawQuery() != null && !uri.getRawQuery().isBlank()) {
                path = path + "?" + uri.getRawQuery();
            }
            log.info("Paygine follow Notify Redirect order {} → {} fields={}",
                    orderId, path, fields.keySet());
            postTo(baseUrl(), path.startsWith("/") ? path : "/" + path, fields, PAY_IN_READ_MS);
        } catch (Exception e) {
            log.warn("Paygine follow Notify failed order {}: {}", orderId, e.getMessage());
            return false;
        }
        // Notify часто асинхронный: сразу после POST Order ещё REGISTERED.
        if (waitOrderLooksPaid(orderId, 10, 1500L)) {
            return true;
        }
        log.warn("Paygine Notify followed but order {} still not AUTHORIZED/COMPLETED", orderId);
        return false;
    }

    /**
     * Тихий SDPayInDebit без браузерной формы.
     * Anna: GET sector+id+token+signature (без sd_ref в запросе — иначе 109).
     * Тихий путь: {@code action=pay} (Anna 24.11.2026). При неуспехе — empty (caller откроет форму).
     */
    public Optional<PayInChargeResult> debitWithSavedCard(String orderId, String sdRef, String payerId,
                                                          String cardToken, String pan, String parentOrderId,
                                                          String apiBase, String signKind) {
        return debitWithSavedCard(orderId, sdRef, payerId, cardToken, pan, parentOrderId, apiBase, signKind, null);
    }

    /** Тот же Debit; {@code cofInd} (например MITR) — признак сохранённых реквизитов, в подписи. */
    public Optional<PayInChargeResult> debitWithSavedCard(String orderId, String sdRef, String payerId,
                                                          String cardToken, String pan, String parentOrderId,
                                                          String apiBase, String signKind, String cofInd) {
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
        // Token first; на тесте после одного отказа token сразу pan (+cvc) — часто AUTHORIZED на 9778.
        List<String> vias = new ArrayList<>();
        if (!token.isBlank()) {
            vias.add("token");
        }
        if (panDigits.length() >= 16) {
            vias.add("pan");
        }
        if (parent.matches("\\d{5,}")) {
            vias.add("parent");
        }
        if (vias.isEmpty()) {
            return Optional.empty();
        }
        lastInsufficientFunds = false;
        log.info("Paygine SDPayInDebit order {} vias={} panLen={} token={} parent={}",
                orderId, vias, panDigits.length(), !token.isBlank(), parent.matches("\\d{5,}"));
        for (String via : vias) {
            String useToken = "token".equals(via) ? token : "";
            String usePan = "pan".equals(via) ? panDigits : "";
            String useParent = "parent".equals(via) ? parent : "";
            boolean stopThisVia = false;
            // Anna 11.12.2026: cof_ind=MITR не передаём.
            String useCof = null;
            for (String[] signParts : debitSignatureVariants(useToken, usePan, useParent, sdRef, useCof)) {
                Map<String, String> form = buildDebitCardForm(
                        orderId, sdRef, useToken, usePan, useParent, signKind, signParts, useCof);
                if (form.isEmpty()) {
                    continue;
                }
                String tokMask = useToken.length() > 8
                        ? useToken.substring(0, 4) + "..." + useToken.substring(useToken.length() - 4)
                        : (useToken.isEmpty() ? "" : "***");
                log.info("Paygine saved-card SDPayInDebit request: GET {} sector={} id={} action={} token={} (len={}) sign={}",
                        PaygineApiPaths.SD_PAY_IN_DEBIT, form.get("sector"), orderId, form.get("action"),
                        tokMask, useToken.length(), String.join("+", signParts));
                // Anna 23.11.2026: рабочий пример — GET ?sector&id&token&signature
                Optional<PayInChargeResult> first = readPayInResult(
                        getFormTo(base, PaygineApiPaths.SD_PAY_IN_DEBIT, form, DEBIT_READ_MS), orderId);
                // Notify Redirect после GET: сразу дожимаем Notify. Повторный POST Debit
                // на том же order даёт AUTHORIZE REJECTED «Order expired».
                if (isNotifyRedirectHtml(lastRawBody) && followNotifyRedirectIfPresent(orderId)) {
                    lastError = null;
                    lastErrorCode = null;
                    log.info("Paygine SDPayInDebit {} order {} authorized after GET Notify", via, orderId);
                    return Optional.of(new PayInChargeResult(true, null));
                }
                // POST только если GET не дал Notify и не «лёг» по туннелю.
                if (!isNotifyRedirectHtml(lastRawBody)
                        && (first.isEmpty() || (!first.get().paid() && first.get().redirectUrl() == null))
                        && !"connect".equals(lastErrorCode)) {
                    first = readPayInResult(
                            postTo(base, PaygineApiPaths.SD_PAY_IN_DEBIT, form, DEBIT_READ_MS), orderId);
                }
                if (first.isPresent() && first.get().paid()) {
                    return first;
                }
                // Anna: Notify Redirect после Debit — дожимаем /webapi/Notify, затем Order.
                if (("html".equals(lastErrorCode) || isBrowserPayPage() || isNotifyRedirectHtml(lastRawBody))
                        && followNotifyRedirectIfPresent(orderId)) {
                    lastError = null;
                    lastErrorCode = null;
                    log.info("Paygine SDPayInDebit {} order {} authorized after Notify", via, orderId);
                    return Optional.of(new PayInChargeResult(true, null));
                }
                if (!"connect".equals(lastErrorCode) && orderLooksPaid(orderId)) {
                    lastError = null;
                    lastErrorCode = null;
                    return Optional.of(new PayInChargeResult(true, null));
                }
                // Read timeout: Debit часто уже прошёл на стороне ПЦ (Anna), ответ не успел.
                if ("connect".equals(lastErrorCode) || "http".equals(lastErrorCode)) {
                    if (waitOrderLooksPaid(orderId, 8, 2000L)) {
                        lastError = null;
                        lastErrorCode = null;
                        log.info("Paygine SDPayInDebit {} order {} authorized after timeout",
                                via, orderId);
                        return Optional.of(new PayInChargeResult(true, null));
                    }
                    lastErrorCode = "debit_timeout";
                    lastError = "Банк не подтвердил списание вовремя. Повторите через минуту — карту заново привязывать не нужно.";
                }
                if ("connect".equals(lastErrorCode)) {
                    log.warn("Paygine SDPayInDebit {} order {} connect timeout — next via",
                            via, orderId);
                    stopThisVia = true;
                    break;
                }
                if (isSignatureReject() || "html".equals(lastErrorCode) || isBrowserPayPage()) {
                    log.warn("Paygine SDPayInDebit {} order {} code={} err={} — try next sign/via",
                            via, orderId, lastErrorCode, lastError);
                    if (("html".equals(lastErrorCode) || isBrowserPayPage())
                            && ("token".equals(via) || "pan".equals(via))) {
                        // После Notify дожима ещё ждём Order — ACS мог дойти асинхронно.
                        if (waitOrderLooksPaid(orderId, 6, 2000L)) {
                            lastError = null;
                            lastErrorCode = null;
                            log.info("Paygine SDPayInDebit {} order {} authorized after HTML/Notify wait",
                                    via, orderId);
                            return Optional.of(new PayInChargeResult(true, null));
                        }
                        if ("token".equals(via)) {
                            stopThisVia = true;
                            break;
                        }
                    }
                    continue;
                }
                log.warn("Paygine SDPayInDebit not authorized order {} via {} code={} err={}",
                        orderId, via, lastErrorCode, lastError);
                stopThisVia = true;
                break;
            }
            if (stopThisVia) {
                // Туннель: не жжём pan/parent после token HTML/timeout (длинный wait рвёт канал).
                // Прямой API (CONNECT_HOST пуст): pan/parent — штатный silent fallback.
                // Карту из‑за HTML на token перепривязывать не нужно.
                if (!properties.paygineConnectHost().isBlank()) {
                    break;
                }
                log.info("Paygine SDPayInDebit order {} token via exhausted on direct — try next via",
                        orderId);
            }
        }
        if (lastError == null || lastError.isBlank()
                || "html".equals(lastErrorCode)
                || "109".equals(lastErrorCode)
                || isSignatureReject()
                || (lastError != null && (lastError.contains("страница оплаты")
                || lastError.toLowerCase(java.util.Locale.ROOT).contains("цифров")))) {
            // Общий fallback SDPayInDebit (бронь, залог, доплата) — без слова «залог».
            lastError = "Не удалось списать с привязанной карты. Платёжный центр не подтвердил списание. Привяжите карту заново в кошельке и повторите.";
            lastErrorCode = "debit";
        }
        return Optional.empty();
    }

    /**
     * Варианты полей подписи SDPayInDebit.
     * Anna etalon: sector+id+token — и в form только эти поля (+signature). Лишний sd_ref → 109.
     */
    /** Варианты подписи с {@code cof_ind} в конце (порядок Best2Pay: ..., sd_ref, unique_key, cof_ind, password). */
    static List<String[]> debitSignatureVariants(String token, String panDigits, String parent, String sdRef,
                                                 String cofInd) {
        List<String[]> base = debitSignatureVariants(token, panDigits, parent, sdRef);
        if (cofInd == null || cofInd.isBlank() || token == null || token.isBlank()) {
            return base;
        }
        List<String[]> out = new ArrayList<>();
        for (String[] v : base) {
            String[] withCof = Arrays.copyOf(v, v.length + 1);
            withCof[v.length] = "cof_ind";
            out.add(withCof);
        }
        return out;
    }

    static List<String[]> debitSignatureVariants(String token, String panDigits, String parent, String sdRef) {
        String tok = token == null ? "" : token.trim();
        String pan = panDigits == null ? "" : panDigits.replaceAll("\\D", "");
        String par = parent == null ? "" : parent.trim();
        String sd = sdRef == null ? "" : sdRef.trim();
        List<String[]> out = new ArrayList<>();
        if (!tok.isBlank()) {
            // Anna URL: sector&id&token&signature — без sd_ref.
            out.add(new String[]{"id", "token"});
            if (!sd.isBlank()) {
                out.add(new String[]{"id", "token", "sd_ref"});
            }
        } else if (pan.length() >= 16) {
            // pan в теле, в подпись не входит (id+pan → 109 на тесте).
            out.add(new String[]{"id"});
            if (!sd.isBlank()) {
                out.add(new String[]{"id", "sd_ref"});
            }
        } else if (par.matches("\\d{5,}")) {
            // recurrent_id в теле, в подпись не входит (как pan → иначе 109 «неверная подпись»).
            out.add(new String[]{"id"});
            if (!sd.isBlank()) {
                out.add(new String[]{"id", "sd_ref"});
            }
        } else if (!sd.isBlank()) {
            out.add(new String[]{"id", "sd_ref"});
        } else {
            out.add(new String[]{"id"});
        }
        return out;
    }

    /**
     * Тело тихого SDPayInDebit с картой.
     * Anna 24.11.2026: {@code action=pay} — попытка без платёжной формы (не в подписи).
     */
    Map<String, String> buildDebitCardForm(String orderId, String sdRef,
                                           String token, String panDigits, String parentOrderId,
                                           String signKind) {
        return buildDebitCardForm(orderId, sdRef, token, panDigits, parentOrderId, signKind,
                new String[]{"id", "sd_ref"});
    }

    Map<String, String> buildDebitCardForm(String orderId, String sdRef,
                                           String token, String panDigits, String parentOrderId,
                                           String signKind, String[] signParts) {
        return buildDebitCardForm(orderId, sdRef, token, panDigits, parentOrderId, signKind, signParts, null);
    }

    Map<String, String> buildDebitCardForm(String orderId, String sdRef,
                                           String token, String panDigits, String parentOrderId,
                                           String signKind, String[] signParts, String cofInd) {
        if (orderId == null || orderId.isBlank()) {
            return Map.of();
        }
        String sector = properties.paygineSector().trim();
        Map<String, String> form = new LinkedHashMap<>();
        form.put("sector", sector);
        form.put("id", orderId);
        String tok = token == null ? "" : token.trim();
        boolean withCof = cofInd != null && !cofInd.isBlank() && !tok.isBlank()
                && signParts != null && Arrays.asList(signParts).contains("cof_ind");
        if (withCof) {
            form.put("cof_ind", cofInd.trim());
        }
        String pan = panDigits == null ? "" : panDigits.replaceAll("\\D", "");
        String parent = parentOrderId == null ? "" : parentOrderId.trim();
        boolean signHasSdRef = signParts == null || signParts.length == 0
                || Arrays.asList(signParts).contains("sd_ref");
        // Anna: sector+id+token без sd_ref. Лишний sd_ref в query → «неверная цифровая подпись».
        if (signHasSdRef && sdRef != null && !sdRef.isBlank()) {
            form.put("sd_ref", sdRef.trim());
        }
        if (!tok.isBlank()) {
            form.put("token", tok);
        } else if (pan.length() >= 16) {
            form.put("pan", pan);
            form.put("month", "12");
            form.put("year", "2030");
            form.put("cvc", "123");
            form.put("holder", "NADOO TEST");
        } else if (parent.matches("\\d{5,}")) {
            form.put("recurrent_id", parent);
        } else {
            return Map.of();
        }
        // Anna 24.11.2026: action=pay — попытка без платёжной формы (не в подписи).
        // Эталон Debit 23.11: sector+id+token+signature (+ action=pay). mode не передаём.
        form.put("action", "pay");
        List<String> signVals = new ArrayList<>();
        signVals.add(sector);
        if (signParts == null || signParts.length == 0) {
            signVals.add(orderId);
            if (sdRef != null && !sdRef.isBlank()) {
                signVals.add(sdRef.trim());
            }
        } else {
            for (String part : signParts) {
                if ("id".equals(part)) {
                    signVals.add(orderId);
                } else if ("token".equals(part) && !tok.isBlank()) {
                    signVals.add(tok);
                } else if ("pan".equals(part) && pan.length() >= 16) {
                    signVals.add(pan);
                } else if ("recurrent_id".equals(part) && parent.matches("\\d{5,}")) {
                    signVals.add(parent);
                } else if ("sd_ref".equals(part) && sdRef != null && !sdRef.isBlank()) {
                    signVals.add(sdRef.trim());
                } else if ("cof_ind".equals(part) && withCof) {
                    signVals.add(cofInd.trim());
                }
            }
        }
        form.put("signature", PaygineSignature.signWith(normalizeSignKind(signKind),
                properties.payginePassword(), signVals.toArray(String[]::new)));
        return form;
    }

    /**
     * Дожим холда: SDComplete на сумму брони (период+сбор) → деньги в Кубышку.
     * Anna 23.11.2026: на тесте сработал {@code /webapi/sd/SDComplete} (sector+id).
     */
    public Optional<String> complete(String orderId, String sdRef, BigDecimal amountRub) {
        if (!isConfigured() || orderId == null || orderId.isBlank()) {
            return Optional.empty();
        }
        String sector = properties.paygineSector().trim();
        long kop = amountRub != null && amountRub.compareTo(BigDecimal.ZERO) > 0
                ? toKopecks(amountRub) : 0;
        String sd = sdRef != null ? sdRef.trim() : "";
        // 1) Anna etalon: /webapi/sd/SDComplete, подпись sector+id
        // 2) тот же path + amount
        // 3) b2puser SDComplete с sd_ref/amount (кубышка)
        List<CompleteAttempt> attempts = new ArrayList<>();
        attempts.add(new CompleteAttempt(PaygineApiPaths.SD_COMPLETE_CLASSIC,
                List.of(sector, orderId), false, false));
        if (kop > 0) {
            attempts.add(new CompleteAttempt(PaygineApiPaths.SD_COMPLETE_CLASSIC,
                    List.of(sector, orderId, Long.toString(kop), "643"), true, false));
        }
        if (!sd.isBlank()) {
            attempts.add(new CompleteAttempt(PaygineApiPaths.SD_COMPLETE,
                    List.of(sector, orderId, sd), false, true));
            if (kop > 0) {
                attempts.add(new CompleteAttempt(PaygineApiPaths.SD_COMPLETE,
                        List.of(sector, orderId, sd, Long.toString(kop), "643"), true, true));
            }
        } else if (kop > 0) {
            attempts.add(new CompleteAttempt(PaygineApiPaths.SD_COMPLETE,
                    List.of(sector, orderId, Long.toString(kop), "643"), true, false));
        } else {
            attempts.add(new CompleteAttempt(PaygineApiPaths.SD_COMPLETE,
                    List.of(sector, orderId), false, false));
        }
        // Уже COMPLETED (браузерный Debit / повтор) — Complete не нужен, деньги в Кубышке.
        Optional<OrderInfo> before = fetchOrder(orderId);
        if (before.isPresent()) {
            String st = before.get().state() == null ? "" : before.get().state().trim().toUpperCase(java.util.Locale.ROOT);
            if ("COMPLETED".equals(st) || "P2P_COMPLETED".equals(st) || "APPROVED".equals(st)) {
                lastError = null;
                lastErrorCode = null;
                log.info("Paygine SDComplete skip — order {} already {}", orderId, st);
                return Optional.of(orderId);
            }
        }
        for (CompleteAttempt a : attempts) {
            Map<String, String> form = new LinkedHashMap<>();
            form.put("sector", sector);
            form.put("id", orderId);
            if (a.withSdRef && !sd.isBlank()) {
                form.put("sd_ref", sd);
            }
            if (a.withAmount && kop > 0) {
                form.put("amount", Long.toString(kop));
                form.put("currency", "643");
            }
            form.put("signature", PaygineSignature.signWith("sha256",
                    properties.payginePassword(), a.signParts.toArray(String[]::new)));
            form.put("mode", "1");
            Optional<Document> xml = postTo(baseUrl(), a.path, form);
            if (xml.isEmpty()) {
                log.warn("Paygine SDComplete failed order {} path={} code={} err={}",
                        orderId, a.path, lastErrorCode, lastError);
                if ("connect".equals(lastErrorCode)) {
                    Optional<OrderInfo> live = fetchOrder(orderId);
                    if (live.isPresent() && isCompletedState(live.get().state())) {
                        lastError = null;
                        lastErrorCode = null;
                        return Optional.of(orderId);
                    }
                }
                continue;
            }
            Document doc = xml.get();
            if (PaygineXml.isError(doc)) {
                lastErrorCode = PaygineXml.child(doc, "code");
                lastError = PaygineXml.child(doc, "description");
                log.warn("Paygine SDComplete error order {} path={} code={} err={}",
                        orderId, a.path, lastErrorCode, lastError);
                // 133: не AUTHORIZED (часто уже COMPLETED) — не долбим 4 пути по 25с (кружок залога).
                if ("133".equals(lastErrorCode)) {
                    Optional<OrderInfo> live = fetchOrder(orderId);
                    if (live.isPresent() && isCompletedState(live.get().state())) {
                        lastError = null;
                        lastErrorCode = null;
                        log.info("Paygine SDComplete treat 133 as ok — order {} already {}",
                                orderId, live.get().state());
                        return Optional.of(orderId);
                    }
                    break;
                }
                // 132: нет Debit/origin — дальше только чужие подписи → 109 Invalid signature.
                if ("132".equals(lastErrorCode)) {
                    break;
                }
                continue;
            }
            String op = firstNonBlank(doc, "id", "operation", "order_id");
            lastError = null;
            lastErrorCode = null;
            log.info("Paygine SDComplete ok order {} path={} op={}", orderId, a.path, op);
            return Optional.of(op.isBlank() ? orderId : op);
        }
        return Optional.empty();
    }

    private static boolean isCompletedState(String state) {
        if (state == null || state.isBlank()) {
            return false;
        }
        String s = state.trim().toUpperCase(java.util.Locale.ROOT);
        return "COMPLETED".equals(s) || "P2P_COMPLETED".equals(s) || "APPROVED".equals(s);
    }

    private record CompleteAttempt(String path, List<String> signParts,
                                   boolean withAmount, boolean withSdRef) {}

    public Map<String, String> buildSilentPayInForm(String orderId, String sdRef, String payerId,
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
            // mode=1: иначе браузерный POST с token открывает пустую форму ввода карты.
            form.put("mode", "1");
        } else if (pan.length() >= 16) {
            credential = pan;
            form.put("pan", pan);
            // PAN сюда попадает только если явно передан вызывающим кодом (не из last4).
            form.put("month", "12");
            form.put("year", "2030");
            form.put("cvc", "123");
            form.put("holder", "NADOO");
            // mode=1: иначе браузерный POST с pan открывает пустую форму ввода карты.
            form.put("mode", "1");
        } else if (parentOrderId != null && parentOrderId.matches("\\d{5,}")) {
            credential = parentOrderId;
            form.put("recurrent_id", parentOrderId);
            form.put("mode", "1");
        }
        if (credential == null) {
            return Map.of();
        }
        form.put("signature", signSdPayIn(normalizeSignKind(signKind), properties.payginePassword(),
                sector, orderId, credential, payerId, sdRef));
        return form;
    }

    /**
     * Серверный SDPayIn. {@code mode=1} и {@code action=pay} не входят в подпись (Anna 24.11.2026).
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
        form.put("action", "pay");
        return form;
    }

    private boolean isBrowserPayPage() {
        if (lastError == null) {
            return false;
        }
        String e = lastError.toLowerCase(java.util.Locale.ROOT);
        return e.contains("страница оплаты") || e.contains("notify") || e.contains("результат операции");
    }

    /**
     * Последний ответ Debit — ACS/3DS2 или страница с уже подставленной картой (нужен код/CVV в браузере).
     * Не считаем это «пустой» pan-формой: браузер открываем только с token ({@link #debitBoundCardPageUrl}).
     */
    public boolean lastResponseNeedsBoundCardAcs() {
        String body = lastRawBody;
        if (body != null && !body.isBlank()) {
            String low = body.toLowerCase(java.util.Locale.ROOT);
            if (low.contains("3ds") || low.contains("acs") || low.contains("cvv") || low.contains("cvc")) {
                return true;
            }
            if (low.contains("страница оплаты") && !low.contains(">ошибка<") && !low.contains("title>ошибка")) {
                return true;
            }
        }
        String code = lastErrorCode == null ? "" : lastErrorCode;
        String err = lastError == null ? "" : lastError.toLowerCase(java.util.Locale.ROOT);
        return "html".equals(code)
                || "debit".equals(code)
                || err.contains("страница оплаты")
                || err.contains("3ds")
                || err.contains("html");
    }

    private Optional<PayInChargeResult> readPayInResult(Optional<Document> xml, String orderId) {
        if (xml.isEmpty()) {
            return Optional.empty();
        }
        Document doc = xml.get();
        if (PaygineXml.isError(doc)) {
            lastErrorCode = PaygineXml.child(doc, "code");
            lastError = PaygineXml.child(doc, "description");
            noteInsufficientFunds(lastErrorCode, lastError);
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
        return reverse(orderId, sdRef, amountRub, null, null);
    }

    public Optional<String> reverse(String orderId, String sdRef, BigDecimal amountRub, String uniqueKey) {
        return reverse(orderId, sdRef, amountRub, uniqueKey, null);
    }

    public Optional<String> reverse(String orderId, String sdRef, BigDecimal amountRub, String uniqueKey,
                                    String customerContact) {
        if (!isConfigured() || orderId == null || orderId.isBlank()) {
            return Optional.empty();
        }
        long kop = (amountRub != null && amountRub.compareTo(BigDecimal.ZERO) > 0) ? toKopecks(amountRub) : 0;
        // Кап по сумме order, не по piggy: иначе частичный Reverse (≈187 ₽) при живом PayIn залога,
        // а остаток уходит через piggy PayOut — в кабинете B2P «реверса» почти не видно.
        Optional<OrderInfo> orderInfo = fetchOrder(orderId);
        long orderKop = orderInfo.map(OrderInfo::amountKop).orElse(0L);
        if (orderKop > 0 && (kop <= 0 || kop > orderKop)) {
            log.info("Paygine reverse amount capped to order {} kop (requested {})", orderKop, kop);
            kop = orderKop;
        }
        boolean partial = orderKop > 0 && kop > 0 && kop < orderKop;
        // Anna (письмо по 16024530/16024539):
        // полный amount=order → SDReverse без fiscal — OK;
        // частичный → 217 даже с fiscaldata/positions → classic Reverse 296 → caller делает PayOut из копилки.
        if (!partial && orderKop > 0 && kop == orderKop) {
            log.info("Paygine reverse full order {} kop={} (no fiscal on full deposit reverse)", orderId, orderKop);
        }
        // 1) без fiscaldata (как успешный полный / первый запрос частичного)
        Optional<String> op = sdReverseOnce(orderId, sdRef, kop, true, false, customerContact);
        if (op.isPresent()) {
            return op;
        }
        // Timeout: ПЦ часто уже провёл Reverse (видно в кабинете), HTTP оборвался —
        // не идём в fiscal/classic/piggy, сначала подтверждаем через Order.
        if (connectFailed() || "http".equals(lastErrorCode)) {
            Optional<String> confirmed = confirmReverseViaOrder(orderId, kop);
            if (confirmed.isPresent()) {
                return confirmed;
            }
            return Optional.empty();
        }
        // 2) с fiscaldata на остаток (частичный 217 «No fiscal data»)
        if (partial || "217".equals(lastErrorCode)) {
            log.warn("Paygine SDReverse no-fiscal failed order {} code={} err={}, retry with fiscaldata remain",
                    orderId, lastErrorCode, lastError);
            op = sdReverseOnce(orderId, sdRef, kop, true, true, customerContact);
            if (op.isPresent()) {
                return op;
            }
            if (connectFailed() || "http".equals(lastErrorCode)) {
                Optional<String> confirmed = confirmReverseViaOrder(orderId, kop);
                if (confirmed.isPresent()) {
                    return confirmed;
                }
                return Optional.empty();
            }
        }
        // 3) classic Reverse (часто 296 Originator forbidden) — затем piggy PayOut снаружи
        log.warn("Paygine SDReverse failed order {} code={} err={}, trying webapi/Reverse",
                orderId, lastErrorCode, lastError);
        op = classicReverse(orderId, kop, "id");
        if (op.isPresent()) {
            return op;
        }
        if (connectFailed() || "http".equals(lastErrorCode)) {
            Optional<String> confirmed = confirmReverseViaOrder(orderId, kop);
            if (confirmed.isPresent()) {
                return confirmed;
            }
            return Optional.empty();
        }
        if (uniqueKey != null && !uniqueKey.isBlank()) {
            log.debug("Paygine reverse skipped unique_key");
        }
        return Optional.empty();
    }

    private boolean lastErrorLooksLikeTimeout() {
        String code = lastErrorCode == null ? "" : lastErrorCode.trim().toLowerCase(java.util.Locale.ROOT);
        if ("debit_timeout".equals(code) || "timeout".equals(code)) {
            return true;
        }
        String err = lastError == null ? "" : lastError.toLowerCase(java.util.Locale.ROOT);
        return err.contains("timed out") || err.contains("timeout") || err.contains("вовремя");
    }

    /**
     * После Read timed out на SDPayOut: Order COMPLETED/APPROVED = деньги ушли (keep из залога).
     */
    private Optional<String> confirmPayoutViaOrder(String orderId) {
        if (orderId == null || orderId.isBlank()) {
            return Optional.empty();
        }
        resetTunnelCooldown();
        if (waitOrderLooksPaid(orderId, 6, 2_000L)) {
            lastError = null;
            lastErrorCode = null;
            log.info("Paygine SDPayOut order {} confirmed via Order after timeout", orderId);
            return Optional.of(orderId.trim());
        }
        log.warn("Paygine SDPayOut timeout not confirmed on Order {}", orderId);
        return Optional.empty();
    }

    /**
     * После Read timed out на SDReverse: опрос Order — если есть APPROVED Reverse на сумму,
     * считаем успехом (как Debit «authorized after timeout»).
     */
    private Optional<String> confirmReverseViaOrder(String orderId, long amountKop) {
        resetTunnelCooldown();
        for (int i = 0; i < 6; i++) {
            Optional<Document> xml = fetchOrderXml(orderId);
            if (xml.isPresent()) {
                Optional<String> opId = findApprovedReverseOpId(xml.get(), amountKop);
                if (opId.isPresent()) {
                    lastError = null;
                    lastErrorCode = null;
                    log.info("Paygine SDReverse order {} confirmed via Order after timeout op={} amount={}",
                            orderId, opId.get(), amountKop);
                    return opId;
                }
            }
            if (i + 1 >= 6) {
                break;
            }
            try {
                Thread.sleep(2_000L);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            }
            resetTunnelCooldown();
        }
        log.warn("Paygine SDReverse timeout not confirmed on Order {} amount={}", orderId, amountKop);
        return Optional.empty();
    }

    private Optional<Document> fetchOrderXml(String orderId) {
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
            return Optional.empty();
        }
        return xml;
    }

    static Optional<String> findApprovedReverseOpId(Document doc, long amountKop) {
        if (doc == null) {
            return Optional.empty();
        }
        var ops = doc.getElementsByTagName("operation");
        String bestId = "";
        for (int i = 0; i < ops.getLength(); i++) {
            if (!(ops.item(i) instanceof org.w3c.dom.Element el)) {
                continue;
            }
            String type = PaygineXml.elementChild(el, "type");
            String name = PaygineXml.elementChild(el, "name");
            String reason = PaygineXml.elementChild(el, "reason");
            String state = PaygineXml.elementChild(el, "state");
            String blob = (type + " " + name + " " + reason).toUpperCase(java.util.Locale.ROOT);
            boolean reverseLike = blob.contains("REVERSE") || blob.contains("ВОЗВРАТ")
                    || "REVERSED".equalsIgnoreCase(state);
            if (!reverseLike) {
                continue;
            }
            if (!isSuccessfulSdState(state) && !"REVERSED".equalsIgnoreCase(state)
                    && state != null && !state.isBlank()) {
                // пустой state у SD часто = ok; явный fail — skip
                String s = state.trim().toUpperCase(java.util.Locale.ROOT);
                if ("DECLINED".equals(s) || "REJECTED".equals(s) || "ERROR".equals(s)
                        || "FAILED".equals(s) || "TIMEOUT".equals(s)) {
                    continue;
                }
            }
            long opKop = 0L;
            String amountRaw = PaygineXml.elementChild(el, "amount");
            if (!amountRaw.isBlank()) {
                try {
                    opKop = Long.parseLong(amountRaw.replaceAll("\\D", ""));
                } catch (NumberFormatException ignored) {
                    opKop = 0L;
                }
            }
            if (amountKop > 0 && opKop > 0 && opKop != amountKop) {
                continue;
            }
            String id = PaygineXml.elementChild(el, "id");
            if (!id.isBlank()) {
                bestId = id;
            }
        }
        return bestId.isBlank() ? Optional.empty() : Optional.of(bestId);
    }

    private boolean connectFailed() {
        return "connect".equals(lastErrorCode);
    }

    private Optional<String> sdReverseOnce(String orderId, String sdRef, long kop, boolean includeAmount) {
        return sdReverseOnce(orderId, sdRef, kop, includeAmount, true, null);
    }

    private Optional<String> sdReverseOnce(String orderId, String sdRef, long kop,
                                           boolean includeAmount, boolean withFiscal) {
        return sdReverseOnce(orderId, sdRef, kop, includeAmount, withFiscal, null);
    }

    private Optional<String> sdReverseOnce(String orderId, String sdRef, long kop,
                                           boolean includeAmount, boolean withFiscal,
                                           String customerContact) {
        String sector = properties.paygineSector().trim();
        String currency = properties.paygineCurrency();
        Map<String, String> form = new LinkedHashMap<>();
        form.put("sector", sector);
        form.put("id", orderId);
        // Anna: amount = сумма возврата; fiscaldata только если на заказе что-то остаётся
        // или сектор требует чек (withFiscal). Полный reverse залога — без fiscaldata.
        // customerContact в fiscaldata — чтобы ОФД отправил чек на email.
        long remainKop = 0L;
        long orderKop = 0L;
        if (includeAmount && kop > 0) {
            orderKop = fetchOrder(orderId).map(OrderInfo::amountKop).orElse(0L);
            if (orderKop > 0) {
                remainKop = Math.max(0L, orderKop - kop);
            }
            form.put("amount", Long.toString(kop));
            form.put("currency", currency);
            if (withFiscal && remainKop > 0) {
                putFiscalDataField(form, platformFeeFiscalData(remainKop, customerContact, "NADOO"));
            } else if (withFiscal && remainKop == 0) {
                // Часть секторов хочет fiscal даже на полный возврат.
                putFiscalDataField(form, platformFeeFiscalData(kop, customerContact, "NADOO refund"));
            }
        }
        if (sdRef != null && !sdRef.isBlank()) {
            form.put("sd_ref", sdRef);
        }
        form.put("signature", PaygineSignature.sign(properties.payginePassword(),
                sector, orderId, form.get("amount"), form.get("currency"), form.get("sd_ref")));
        if (includeAmount && kop > 0) {
            log.info("Paygine SDReverse request order={} orderKop={} amountRefund={} remainFiscal={} "
                            + "withFiscal={} sd_ref={} fiscaldata={} signature={}",
                    orderId, orderKop, kop, remainKop,
                    withFiscal, form.getOrDefault("sd_ref", ""),
                    form.getOrDefault("fiscaldata", ""),
                    form.getOrDefault("signature", ""));
        }
        // Anna: на SDReverse / SDPurchase — только fiscaldata, без fiscal_positions.
        return postSd(PaygineApiPaths.SD_REVERSE, form, orderId, REVERSE_READ_MS);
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
     * Комиссия / доля площадки: Register → SDPurchase (acc_number + FiscalData).
     * Чек: только {@code fiscaldata} (Anna) — без {@code fiscal_positions}.
     * Подпись: sector, id, amount, currency, sd_ref, unique_key, password.
     */
    public Optional<String> purchaseFromPiggy(String sdRef, BigDecimal amountRub, String uniqueKey) {
        return purchaseFromPiggy(sdRef, amountRub, uniqueKey, null);
    }

    public Optional<String> purchaseFromPiggy(String sdRef, BigDecimal amountRub, String uniqueKey,
                                              String customerContact) {
        return purchaseFromPiggy(sdRef, amountRub, uniqueKey, customerContact, FISCAL_SERVICE_FEE_TEXT);
    }

    /**
     * Комиссия площадки с отдельным текстом позиции чека (guest / host).
     * Чек уходит на {@code customerContact} — арендатор или арендодатель.
     */
    public Optional<String> purchaseFromPiggy(String sdRef, BigDecimal amountRub, String uniqueKey,
                                              String customerContact, String fiscalItemText) {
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
        String itemText = sanitizeFiscalName(fiscalItemText == null || fiscalItemText.isBlank()
                ? FISCAL_SERVICE_FEE_TEXT : fiscalItemText);
        Optional<String> orderId = registerPayoutOrderId(sdRef, amountRub, uk, true, customerContact, true);
        if (orderId.isEmpty() && isFiscalLengthReject()) {
            // Anna: fiscaldata на Register; если ПЦ режет length — retry только acc_number+email.
            log.warn("Paygine fee Register fiscal length reject, retry without fiscaldata sd_ref={}", sdRef);
            forgetPayoutOrder(sdRef, uk);
            orderId = registerPayoutOrderId(sdRef, amountRub, uk, true, customerContact, false);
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
        form.put("description", itemText);
        if (uk != null) {
            form.put("unique_key", uk);
        }
        form.put("acc_number", acc);
        String mode = properties.payginePurchaseFiscalMode();
        applySdPurchaseFiscal(form, kop, customerContact, itemText, mode);
        form.put("signature", PaygineSignature.sign(properties.payginePassword(),
                sector, orderId.get(), amountKop, currency, sdRef, form.get("unique_key")));
        // Anna: без маскировки — полный acc_number и contact как в запросе.
        log.info("Paygine SDPurchase acc_number={} amountKop={} item={} customerContact={} fiscalMode={}",
                acc, amountKop, itemText, customerContact == null ? "" : customerContact, mode);
        String fd = form.get("fiscaldata");
        if (fd != null && !fd.isBlank()) {
            log.info("Paygine SDPurchase fiscaldata={}", fd);
        } else {
            log.info("Paygine SDPurchase fiscaldata=absent positions={}", form.get("fiscal_positions"));
        }
        Optional<String> paid = postSd(PaygineApiPaths.SD_PURCHASE, form, orderId.get());
        if (paid.isPresent()) {
            log.info("Paygine SDPurchase APPROVED order={} op={}", orderId.get(), paid.get());
        } else {
            log.warn("Paygine SDPurchase REJECTED order={} code={} err={}",
                    orderId.get(), lastErrorCode, lastError);
        }
        return paid;
    }

    /**
     * Anna / B2P Fiscalization 2.4.2: на SDPurchase — fiscaldata = JSON в base64, без fiscal_positions.
     * mode={@code positions}/{@code both} — legacy для теста.
     */
    static void applySdPurchaseFiscal(Map<String, String> form, long kopecks, String customerContact,
                                      String itemText, String mode) {
        form.remove("fiscal_positions");
        form.remove("fiscaldata");
        String text = sanitizeFiscalName(itemText == null || itemText.isBlank() ? FISCAL_SERVICE_FEE_TEXT : itemText);
        String m = mode == null ? "fiscaldata" : mode.trim().toLowerCase(java.util.Locale.ROOT);
        if ("positions".equals(m) || "fiscal_positions".equals(m)) {
            form.put("fiscal_positions", fiscalPositions(Math.max(0, kopecks), text));
            return;
        }
        String json = platformFeeFiscalData(Math.max(0, kopecks), customerContact, text);
        if ("both".equals(m)) {
            form.put("fiscal_positions", fiscalPositions(Math.max(0, kopecks), text));
        }
        putFiscalDataField(form, json);
    }

    /** B2P: fiscalData = JSON, кодированный в base64 (затем form-urlencoded). */
    static String encodeFiscalDataJson(String json) {
        if (json == null || json.isBlank()) {
            return "";
        }
        return Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    static void putFiscalDataField(Map<String, String> form, String json) {
        if (form == null) {
            return;
        }
        String encoded = encodeFiscalDataJson(json);
        if (!encoded.isBlank()) {
            form.put("fiscaldata", encoded);
        }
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
        Optional<String> first = postSd(PaygineApiPaths.SD_PAY_OUT, form, orderId.get(), PAYOUT_READ_MS);
        if (first.isPresent()) {
            return first;
        }
        // 113 = альтернативная раскладка подписи; 171 = битый/чужой token (часто после СБП-оплаты,
        // когда в ЛК лежит токен другой привязки) — на том же заказе пробуем только PAN.
        if ("113".equals(lastErrorCode)) {
            form.put("signature", PaygineSignature.sign(properties.payginePassword(),
                    sector, orderId.get(), panDigits.length() >= 16 ? panDigits : tok,
                    amountKop, currency, sdRef, uk));
            first = postSd(PaygineApiPaths.SD_PAY_OUT, form, orderId.get(), PAYOUT_READ_MS);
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
            first = postSd(PaygineApiPaths.SD_PAY_OUT, form, orderId.get(), PAYOUT_READ_MS);
            if (first.isPresent()) {
                return first;
            }
        }
        // Read timed out: выплата часто уже APPROVED в ПЦ — не forget и не плодим второй keep.
        if (lastErrorLooksLikeTimeout()) {
            Optional<String> confirmed = confirmPayoutViaOrder(orderId.get());
            if (confirmed.isPresent()) {
                return confirmed;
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
        // Письмо Paygine: сначала SDPayOutSBPPrecheck (тест: phone 70115110123, bank_id 1crt88888881),
        // затем SDPayOutSBP с полученным precheck_id.
        Map<String, String> preForm = buildSbpPrecheckForm(
                sdRef, registeredId, phoneDigits, bank, amountKop, currency);
        log.info("Paygine SDPayOutSBPPrecheck sd_ref={} order={} phone={} bank_id={} amount={}",
                sdRef, registeredId, phoneDigits, bank, amountKop);
        Optional<Document> preXml = post(PaygineApiPaths.SD_PAY_OUT_SBP_PRECHECK, preForm);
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
        log.info("Paygine SDPayOutSBP sd_ref={} order={} precheck_id={}", sdRef, orderId, precheckId);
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
        return postSd(path, form, fallbackId, READ_MS);
    }

    private Optional<String> postSd(String path, Map<String, String> form, String fallbackId, int readTimeoutMs) {
        Optional<Document> xml = postTo(baseUrl(), path, form, readTimeoutMs);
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
        if (System.currentTimeMillis() < tunnelCooldownUntilMs) {
            lastErrorCode = "cooldown";
            lastError = "Платёжный туннель в паузе после ошибки связи";
            return Optional.empty();
        }
        if (!allowBalanceCall()) {
            lastErrorCode = "busy";
            lastError = "Платёжный сервис занят интерактивной операцией";
            return Optional.empty();
        }
        String sector = properties.paygineSector().trim();
        Map<String, String> form = new LinkedHashMap<>();
        form.put("sector", sector);
        form.put("sd_ref", sdRef);
        form.put("signature", PaygineSignature.sign(properties.payginePassword(), sector, sdRef));
        Optional<Document> xml = postTo(baseUrl(), PaygineApiPaths.SD_GET_BALANCE, form, BALANCE_READ_MS);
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
        return postTo(apiBase, path, fields, READ_MS);
    }

    Optional<Document> postTo(String apiBase, String path, Map<String, String> fields, int readTimeoutMs) {
        URI uri = URI.create(apiBase.replaceAll("/+$", "") + path);
        return exchange("POST", path, uri, encodeForm(fields), readTimeoutMs);
    }

    Optional<Document> getForm(String path, Map<String, String> fields) {
        return getFormTo(baseUrl(), path, fields, READ_MS);
    }

    Optional<Document> getFormTo(String apiBase, String path, Map<String, String> fields, int readTimeoutMs) {
        String base = (apiBase == null || apiBase.isBlank()) ? baseUrl() : apiBase.replaceAll("/+$", "");
        UriComponentsBuilder b = UriComponentsBuilder.fromUriString(base + path);
        if (fields != null) {
            fields.forEach((k, v) -> {
                if (v != null) {
                    b.queryParam(k, v);
                }
            });
        }
        return exchange("GET", path, b.build().encode().toUri(), null, readTimeoutMs);
    }

    private String getRaw(URI uri) throws Exception {
        String connectHost = properties.paygineConnectHost();
        if (!connectHost.isBlank()) {
            return PaygineHttps.get(uri, FALLBACK_CONNECT_MS, 15_000, connectHost, properties.paygineConnectPort());
        }
        return PaygineHttps.getUrlConnection(uri, FALLBACK_CONNECT_MS, 15_000);
    }

    private Optional<Document> exchange(String method, String path, URI uri, String formBody) {
        return exchange(method, path, uri, formBody, READ_MS);
    }

    private Optional<Document> exchange(String method, String path, URI uri, String formBody, int readTimeoutMs) {
        int readMs = Math.max(1_000, readTimeoutMs);
        String connectHost = properties.paygineConnectHost();
        boolean backgroundBalance = path != null && path.contains("SDGetBalance");
        boolean locked = false;
        try {
            if (!connectHost.isBlank()) {
                if (backgroundBalance) {
                    if (System.currentTimeMillis() < tunnelCooldownUntilMs || !tunnelLock.tryLock()) {
                        lastErrorCode = "busy";
                        lastError = "Платёжный сервис занят интерактивной операцией";
                        return Optional.empty();
                    }
                    locked = true;
                } else {
                    // Ждём освобождения после фонового balance (до ~connect+read).
                    if (!tunnelLock.tryLock(FALLBACK_CONNECT_MS + Math.min(readMs, 20_000) + 1_000L,
                            TimeUnit.MILLISECONDS)) {
                        lastErrorCode = "busy";
                        lastError = "Платёжный сервис сейчас недоступен. Попробуйте ещё раз через минуту.";
                        return Optional.empty();
                    }
                    locked = true;
                }
            }
            String body;
            if (!connectHost.isBlank()) {
                int connectPort = properties.paygineConnectPort();
                log.info("Paygine {} {} via {}:{} SNI {}", method, path, connectHost, connectPort, uri.getHost());
                if ("GET".equalsIgnoreCase(method)) {
                    body = PaygineHttps.get(uri, FALLBACK_CONNECT_MS, readMs, connectHost, connectPort);
                } else {
                    body = PaygineHttps.post(uri, formBody == null ? "" : formBody, FALLBACK_CONNECT_MS, readMs,
                            connectHost, connectPort);
                }
            } else {
                log.info("Paygine {} {} {}", method, path, uri.getHost());
                if ("GET".equalsIgnoreCase(method)) {
                    body = PaygineHttps.getUrlConnection(uri, FALLBACK_CONNECT_MS, readMs);
                } else {
                    body = PaygineHttps.postUrlConnection(uri, formBody == null ? "" : formBody,
                            FALLBACK_CONNECT_MS, readMs);
                }
            }
            if (!backgroundBalance) {
                dumpPaygineRaw(method, path, uri, formBody, body);
            }
            clearTunnelCooldown();
            return parseResponse(path, body);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            // Фоновый balance не ставит cooldown — иначе 2 мин режет бронь/залог.
            if (!backgroundBalance) {
                markTunnelCooldown();
            }
            lastErrorCode = "connect";
            lastError = "Платёжный сервис сейчас недоступен. Попробуйте ещё раз через минуту.";
            return Optional.empty();
        } catch (Exception e) {
            // pay.best2pay.net отвечает на тестовый сектор 109. Это не запасной путь:
            // подпись тестового сектора он не принимает, а форма из такого ответа не открывается.
            log.warn("Paygine {} {} failed: {}", method, path, e.getMessage());
            if (!backgroundBalance) {
                dumpPaygineRaw(method, path, uri, formBody, "EXCEPTION: " + e.getClass().getSimpleName()
                        + ": " + e.getMessage());
            }
            boolean down = PaygineHttps.isConnectFailure(e) || PaygineHttps.isTlsFailure(e);
            // Read timed out на Debit/Order после ACS — туннель жив; 60с cooldown режет бронь.
            String msg = e.getMessage() == null ? "" : e.getMessage().toLowerCase(java.util.Locale.ROOT);
            // Read timeout ≠ туннель мёртв: 60с cooldown режет dsfee/keep сразу после fee Purchase.
            boolean readStall = msg.contains("timed out") && path != null
                    && (path.contains("SDPayInDebit") || path.contains("/webapi/Order")
                    || path.contains("/webapi/Reverse") || path.contains("SDReverse")
                    || path.contains("SDPurchase") || path.contains("SDPayOut")
                    || path.contains("SDComplete") || path.contains("/webapi/Register"));
            if (down && !backgroundBalance && !readStall) {
                markTunnelCooldown();
            }
            lastErrorCode = down ? (readStall ? "debit_timeout" : "connect") : "http";
            // Read timeout ≠ «шлюз мёртв»: иначе крупный Debit (prepaid duration>1) врёт UI.
            lastError = readStall
                    ? "Банк не подтвердил списание вовремя. Повторите через минуту — карту заново привязывать не нужно."
                    : (down
                    ? "Платёжный сервис сейчас недоступен. Попробуйте ещё раз через минуту."
                    : PaygineHttps.humanize(e));
            return Optional.empty();
        } finally {
            if (locked) {
                tunnelLock.unlock();
            }
        }
    }

    private void markTunnelCooldown() {
        tunnelCooldownUntilMs = System.currentTimeMillis() + TUNNEL_COOLDOWN_MS;
        log.warn("Paygine tunnel cooldown {} ms after connect failure", TUNNEL_COOLDOWN_MS);
    }

    private void clearTunnelCooldown() {
        if (tunnelCooldownUntilMs != 0L) {
            tunnelCooldownUntilMs = 0L;
        }
    }

    /** Сброс паузы после Reverse timeout — иначе fallback SDPayOut сразу видит «piggy empty». */
    public void resetTunnelCooldown() {
        clearTunnelCooldown();
    }

    /** Не больше BALANCE_BURST_MAX опросов баланса за окно — иначе SDPayOut/Register не пробиваются. */
    private synchronized boolean allowBalanceCall() {
        long now = System.currentTimeMillis();
        int inWindow = 0;
        for (long t : balanceCallTimes) {
            if (t > 0 && now - t < BALANCE_BURST_WINDOW_MS) {
                inWindow++;
            }
        }
        if (inWindow >= BALANCE_BURST_MAX) {
            return false;
        }
        balanceCallTimes[balanceCallIdx % BALANCE_BURST_MAX] = now;
        balanceCallIdx++;
        return true;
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
        // Как SDPayInDebit page: sector+id+sd_ref. PAN/token в подпись не входит —
        // иначе test.best2pay.net отдаёт «Ошибка» вместо страницы/списания.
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

    private static final int PAYGINE_RAW_MAX = 8_000;
    private static final Pattern PAYGINE_XML_SECRET = Pattern.compile(
            "<(token|card_token|signature|pan|cvc|cvv)>([^<]*)</\\1>", Pattern.CASE_INSENSITIVE);

    /**
     * Сырой запрос и ответ Paygine для передачи Анне (PAYGINE_RAW в логах).
     * Токен, подпись, PAN и CVC маскируются; пароль сектора в запрос не входит.
     */
    private void dumpPaygineRaw(String method, String path, URI uri, String formBody, String response) {
        try {
            String req = "GET".equalsIgnoreCase(method)
                    ? (uri == null ? "" : String.valueOf(uri.getRawQuery()))
                    : (formBody == null ? "" : formBody);
            log.info("PAYGINE_RAW {} {} sector={} REQUEST: {}", method, path,
                    properties.paygineSector(), maskPaygineForm(req));
            log.info("PAYGINE_RAW {} {} RESPONSE: {}", method, path, maskPaygineXml(compactRaw(response)));
        } catch (Exception e) {
            log.warn("PAYGINE_RAW dump failed {} {}: {}", method, path, e.getMessage());
        }
    }

    static String compactRaw(String body) {
        if (body == null) {
            return "";
        }
        String s = body.replaceAll(">\\s+<", "><").replaceAll("\\s*\\r?\\n\\s*", " ").trim();
        if (s.length() > PAYGINE_RAW_MAX) {
            s = s.substring(0, PAYGINE_RAW_MAX) + "...(обрезано, всего " + s.length() + " симв.)";
        }
        return s;
    }

    static String maskPaygineForm(String form) {
        if (form == null || form.isBlank()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (String part : form.split("&")) {
            if (part.isEmpty()) {
                continue;
            }
            int eq = part.indexOf('=');
            if (out.length() > 0) {
                out.append('&');
            }
            if (eq < 0) {
                out.append(part);
                continue;
            }
            String k = URLDecoder.decode(part.substring(0, eq), StandardCharsets.UTF_8);
            String v = URLDecoder.decode(part.substring(eq + 1), StandardCharsets.UTF_8);
            out.append(k).append('=').append(maskPaygineValue(k, v));
        }
        return out.toString();
    }

    static String maskPaygineValue(String key, String value) {
        String k = key == null ? "" : key.toLowerCase(Locale.ROOT);
        if ("signature".equals(k)) {
            return "***(len=" + (value == null ? 0 : value.length()) + ")";
        }
        if (k.contains("token")) {
            return maskTail(value);
        }
        if ("pan".equals(k) || "card".equals(k)) {
            return maskPan(value);
        }
        if ("cvc".equals(k) || "cvv".equals(k)) {
            return "***";
        }
        return value;
    }

    static String maskPaygineXml(String body) {
        if (body == null || body.isEmpty()) {
            return "";
        }
        Matcher m = PAYGINE_XML_SECRET.matcher(body);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String tag = m.group(1).toLowerCase(Locale.ROOT);
            String val = m.group(2);
            String masked;
            if ("signature".equals(tag)) {
                masked = "***(len=" + val.length() + ")";
            } else if (tag.contains("token")) {
                masked = maskTail(val);
            } else if ("pan".equals(tag)) {
                masked = maskPan(val);
            } else {
                masked = "***";
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(
                    "<" + m.group(1) + ">" + masked + "</" + m.group(1) + ">"));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    static String maskTail(String v) {
        if (v == null || v.length() <= 8) {
            return "***";
        }
        return v.substring(0, 4) + "..." + v.substring(v.length() - 4);
    }

    static String maskPan(String v) {
        if (v == null) {
            return "";
        }
        String d = v.replaceAll("\\D", "");
        if (d.length() < 10) {
            return "***";
        }
        return d.substring(0, 6) + "******" + d.substring(d.length() - 4);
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
            lastRawBody = body;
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
        } else {
            lastRawBody = null;
        }
        return doc;
    }

    /** Публичный API base для браузерного auto-post (ACS). */
    public String baseUrlPublic() {
        return baseUrl();
    }

    private String baseUrl() {
        String u = properties.paygineApiUrl();
        if (u == null || u.isBlank()) {
            return "https://test.best2pay.net";
        }
        return u.replaceAll("/+$", "");
    }

    static String fiscalPositions(long kopecks) {
        return fiscalPositions(kopecks, "NADOO");
    }

    static String fiscalPositions(long kopecks, String itemText) {
        return "1;" + Math.max(0, kopecks) + ";6;" + sanitizeFiscalName(
                itemText == null || itemText.isBlank() ? "NADOO" : itemText);
    }

    static String platformFeeFiscalData(long kopecks, String customerContact) {
        return platformFeeFiscalData(kopecks, customerContact, FISCAL_SERVICE_FEE_TEXT);
    }

    /**
     * Эталон Anna 04.12.2026: предоплата 100% на кассе Paygine; закрывающий чек — на кассе Nadoo.
     * paymentMethodType=1, paymentSubjectType=1, taxationSystem=0, supplierINN/supplierInfo обязательны.
     * customerContact — опционально, для email ОФД стороне сделки.
     */
    static String platformFeeFiscalData(long kopecks, String customerContact, String itemText) {
        long price = Math.max(0, kopecks);
        String contact = feeContact(customerContact);
        String contactJson = contact == null ? "" : "\"customerContact\":\"" + contact + "\",";
        String text = sanitizeFiscalName(itemText == null || itemText.isBlank()
                ? FISCAL_SERVICE_FEE_TEXT : itemText)
                .replace("\"", "");
        String supplierName = FISCAL_SUPPLIER_NAME.replace("\"", "");
        return "{"
                + "\"type\":1,"
                + contactJson
                + "\"items\":[{"
                + "\"itemId\":1,"
                + "\"quantity\":1,"
                + "\"price\":" + price + ","
                + "\"tax\":6,"
                + "\"text\":\"" + text + "\","
                + "\"paymentMethodType\":1,"
                + "\"paymentSubjectType\":1,"
                + "\"supplierINN\":\"" + FISCAL_SUPPLIER_INN + "\","
                + "\"supplierInfo\":{"
                + "\"phones\":[\"" + FISCAL_SUPPLIER_PHONE + "\"],"
                + "\"name\":\"" + supplierName + "\""
                + "}"
                + "}],"
                + "\"receiptClose\":{"
                + "\"taxationSystem\":0,"
                + "\"payments\":[{\"type\":2,\"amount\":" + price + "}]"
                + "}}";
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

    /** Ошибки чека / fiscal-параметров — можно пробовать legacy fiscal_positions. */
    private boolean isFiscalRelatedReject() {
        if (isFiscalLengthReject()) {
            return true;
        }
        String code = lastErrorCode == null ? "" : lastErrorCode.trim();
        if ("139".equals(code) || "191".equals(code) || "113".equals(code) || "109".equals(code)) {
            // 109 иногда на кривом fiscal payload; 139 — missing fiscal field.
            String err = lastError == null ? "" : lastError.toLowerCase();
            if ("139".equals(code) || "191".equals(code) || "113".equals(code)) {
                return true;
            }
            return err.contains("fiscal");
        }
        String err = lastError == null ? "" : lastError.toLowerCase();
        return err.contains("fiscal");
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
