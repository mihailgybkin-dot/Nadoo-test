package com.solvehelp.platform.service;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.domain.UserPaymentMethod;
import com.solvehelp.platform.payment.PaymentProvider;
import com.solvehelp.platform.payment.SbpBanks;
import com.solvehelp.platform.payment.paygine.PaygineKubyshkaClient;
import com.solvehelp.platform.repository.UserPaymentMethodRepository;
import com.solvehelp.platform.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Привязка и управление картами в кошельке (Best2Pay / ЮKassa).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CardPaymentsService {

    public static final BigDecimal BIND_AMOUNT_RUB = new BigDecimal("1.00");
    /**
     * Устаревший seed «paygine-test-mir-0007» (автоподстановка в ЛК) — не используем для операций.
     * Реальные тестовые карты Paygine привязываются один раз через форму B2P; дальше только token/parent.
     */
    public static final String PAYGINE_SEED_METHOD_ID = "paygine-test-mir-0007";
    public static final String PAYGINE_SEED_LAST4 = "0007";
    /** @deprecated только для детекта старого seed в БД; полный PAN в коде не храним и не выдумываем. */
    @Deprecated
    public static final String PAYGINE_TEST_PAN = "";
    @Deprecated
    public static final String PAYGINE_TEST_LAST4 = PAYGINE_SEED_LAST4;
    @Deprecated
    public static final String PAYGINE_TEST_METHOD_ID = PAYGINE_SEED_METHOD_ID;
    /** Тестовая «мусорная» MIR Best2Pay — никогда не списываем и не выплачиваем на неё. */
    public static final String BLOCKED_PAYOUT_LAST4 = "0105";
    /** sd_ref / reference привязки карты: cbind-{userUuid} */
    public static final String PAYGINE_BIND_PREFIX = "cbind-";
    public static final String SBP_PROVIDER = "paygine_sbp";
    public static final String SBP_METHOD_PREFIX = "sbp:";

    private final UserPaymentMethodRepository paymentMethodRepository;
    private final UserRepository userRepository;
    private final PaymentProvider paymentProvider;
    private final EscrowPaymentProperties escrowPaymentProperties;
    private final PaygineKubyshkaClient paygineKubyshkaClient;

    @Value("${app.frontend-url:http://localhost:3000}")
    private String frontendUrl;

    private volatile String lastBindError;
    /** orderId → userId, пока Best2Pay не вернул карту (и если в Order нет reference). */
    private final ConcurrentHashMap<String, UUID> pendingPaygineBinds = new ConcurrentHashMap<>();

    public boolean paymentsAvailable() {
        return paymentProvider.isConfigured() || paymentProvider.isStubMode();
    }

    public boolean walletBindAvailable() {
        return escrowPaymentProperties.isPaygineProvider() || paymentsAvailable();
    }

    /**
     * Раньше на ApplicationReady снова вешали MIR ····0007 владельцам «Для Теста» —
     * после «Отвязать» карта возвращалась при каждом рестарте. Больше не автоподставляем.
     * Тестовую карту можно добавить только явно (локальный stub bind без ключей Paygine).
     */

    public List<Map<String, Object>> listCards(UUID userId) {
        List<UserPaymentMethod> rows = paymentMethodRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(userId);
        if (rows.isEmpty()) {
            migrateLegacyCardIfNeeded(userId);
            rows = paymentMethodRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(userId);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (UserPaymentMethod pm : rows) {
            out.add(toMap(pm));
        }
        return out;
    }

    public Map<String, Object> primaryCard(UUID userId) {
        listCards(userId); // migrate legacy if needed
        return paymentMethodRepository.findFirstByUserIdAndPrimaryTrue(userId)
                .map(this::toMap)
                .orElseGet(() -> {
                    Map<String, Object> m = new HashMap<>();
                    m.put("attached", false);
                    return m;
                });
    }

    /** Перенос карты из старых полей users.wallet_* в таблицу карт. */
    private void migrateLegacyCardIfNeeded(UUID userId) {
        User u = userRepository.findById(userId).orElse(null);
        if (u == null || u.getWalletPaymentMethodId() == null || u.getWalletPaymentMethodId().isBlank()) {
            return;
        }
        if (paymentMethodRepository.findByUserIdAndPaymentMethodId(userId, u.getWalletPaymentMethodId()).isPresent()) {
            return;
        }
        UserPaymentMethod row = UserPaymentMethod.builder()
                .userId(userId)
                .provider("yookassa")
                .paymentMethodId(u.getWalletPaymentMethodId())
                .cardLast4(u.getWalletCardLast4())
                .cardType(u.getWalletCardType())
                .title(u.getWalletCardTitle() != null ? u.getWalletCardTitle()
                        : (u.getWalletCardLast4() != null ? "Карта ···· " + u.getWalletCardLast4() : "Карта"))
                .primary(true)
                .createdAt(Instant.now())
                .build();
        paymentMethodRepository.save(row);
    }

    /** Старт привязки карты: платёж 1 ₽ с save_payment_method. */
    @Transactional
    public Optional<Map<String, Object>> startBindCard(UUID userId) {
        return startBindCard(userId, "/app/wallet?card_bind=done");
    }

    public String lastBindError() {
        return lastBindError;
    }

    /** Старт привязки с произвольным return path (относительный путь фронта). */
    @Transactional
    public Optional<Map<String, Object>> startBindCard(UUID userId, String returnPath) {
        lastBindError = null;
        if (escrowPaymentProperties.isPaygineProvider()) {
            if (paygineKubyshkaClient.isConfigured()) {
                return startPaygineBindCard(userId, returnPath);
            }
            lastBindError = "Paygine не настроен: привязка карты недоступна. Не подставляем выдуманные тестовые карты.";
            return Optional.empty();
        }
        if (!paymentsAvailable()) {
            lastBindError = "Платёжный сервис не подключён.";
            return Optional.empty();
        }
        User user = userRepository.findById(userId).orElse(null);
        if (user == null) {
            return Optional.empty();
        }
        String path = (returnPath != null && !returnPath.isBlank()) ? returnPath.trim() : "/app/wallet?card_bind=done";
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        String returnUrl = frontendUrl.replaceAll("/$", "") + path;
        Map<String, String> meta = new HashMap<>();
        meta.put("flow", "card_bind");
        meta.put("user_id", userId.toString());
        meta.put("save_payment_method", "true");
        meta.put("capture", "true");
        putCustomerContacts(meta, user);
        meta.put("receipt_description", "Привязка карты Nadoo");
        Optional<Map<String, Object>> created = paymentProvider.createPayment(
                        BIND_AMOUNT_RUB, returnUrl, "Привязка карты Nadoo", meta)
                .map(p -> {
                    Map<String, Object> m = new HashMap<>();
                    m.put("confirmation_url", p.confirmationUrl());
                    m.put("payment_id", p.paymentId());
                    m.put("amount_rub", BIND_AMOUNT_RUB.toPlainString());
                    return m;
                });
        if (created.isEmpty()) {
            lastBindError = "Не удалось начать привязку. Укажите email или телефон в профиле.";
        }
        return created;
    }

    /**
     * Best2Pay: Register 1 ₽ + форма SDPayIn. Каждая успешная оплата — отдельная карта
     * (не перезаписываем paygine-test-mir-0007).
     */
    Optional<Map<String, Object>> startPaygineBindCard(UUID userId, String returnPath) {
        if (userId == null) {
            lastBindError = "Нужна авторизация.";
            return Optional.empty();
        }
        String path = normalizeReturnPath(returnPath);
        String returnUrl = frontendUrl.replaceAll("/$", "") + path;
        String failPath = path.contains("card_bind=done")
                ? path.replace("card_bind=done", "card_bind=fail")
                : (path.contains("?") ? path + "&card_bind=fail" : path + "?card_bind=fail");
        String failUrl = frontendUrl.replaceAll("/$", "") + failPath;
        String sdRef = paygineBindSdRef(userId);
        Optional<PaygineKubyshkaClient.RegisteredOrder> order = paygineKubyshkaClient.register(
                BIND_AMOUNT_RUB, "NADOO card bind", sdRef, returnUrl, failUrl, sdRef, true);
        if (order.isEmpty()) {
            lastBindError = paygineKubyshkaClient.lastError();
            if (lastBindError == null || lastBindError.isBlank()) {
                lastBindError = "Не удалось открыть форму Best2Pay. Попробуйте ещё раз.";
            }
            log.warn("Paygine card bind Register failed user {}: {}", userId, lastBindError);
            return Optional.empty();
        }
        String orderId = order.get().orderId();
        pendingPaygineBinds.put(orderId, userId);
        String doneUrl = withQuery(returnUrl, "paygine_order", orderId);
        String confirmationUrl = paygineKubyshkaClient.payInRedirectUrl(
                orderId,
                sdRef,
                doneUrl,
                failUrl,
                userId.toString(),
                order.get().apiBase(),
                order.get().signKind());
        Map<String, Object> m = new HashMap<>();
        m.put("confirmation_url", confirmationUrl);
        m.put("payment_id", orderId);
        m.put("amount_rub", BIND_AMOUNT_RUB.toPlainString());
        log.info("Paygine card bind started user {} order {}", userId, orderId);
        return Optional.of(m);
    }

    @Transactional
    public Map<String, Object> completePaygineBind(UUID userId, String orderIdRaw) {
        return completePaygineBind(userId, orderIdRaw, null);
    }

    /**
     * После возврата с формы Best2Pay / webhook: сохранить карту с уникальным payment_method_id.
     * {@code panHint} — PAN из колбэка, если Order API недоступен.
     */
    @Transactional
    public Map<String, Object> completePaygineBind(UUID userId, String orderIdRaw, String panHint) {
        Map<String, Object> out = new HashMap<>();
        String orderId = orderIdRaw == null ? "" : orderIdRaw.trim();
        if (userId == null || orderId.isBlank()) {
            out.put("error", "invalid_order");
            out.put("message", "Нет номера заказа привязки карты.");
            return out;
        }
        Optional<PaygineKubyshkaClient.OrderInfo> fetched = paygineKubyshkaClient.fetchOrder(orderId);
        String last4 = null;
        String brand = "card";
        String panMasked = panHint;
        String cardToken = null;
        boolean paid = false;
        String reference = "";
        String sdRefFromOrder = "";
        if (fetched.isPresent()) {
            PaygineKubyshkaClient.OrderInfo info = fetched.get();
            paid = info.paid();
            reference = info.reference() == null ? "" : info.reference();
            sdRefFromOrder = info.sdRef() == null ? "" : info.sdRef();
            cardToken = info.token();
            if (!isUsablePaygineCardToken(cardToken)) {
                cardToken = null;
            }
            if (info.card() != null) {
                last4 = info.card().last4();
                brand = info.card().brand();
                panMasked = info.card().panMasked();
            }
        }
        if ((last4 == null || last4.isBlank()) && panHint != null && !panHint.isBlank()) {
            last4 = PaygineKubyshkaClient.last4FromPan(panHint);
            brand = PaygineKubyshkaClient.brandFromPan(panHint);
            paid = true;
        }
        Optional<UUID> fromOrder = parseCardBindUserId(reference);
        if (fromOrder.isEmpty()) {
            fromOrder = parseCardBindUserId(sdRefFromOrder);
        }
        UUID pendingUser = pendingPaygineBinds.get(orderId);
        UUID owner = fromOrder.orElse(pendingUser);
        if (owner != null && !owner.equals(userId)) {
            out.put("error", "forbidden");
            out.put("message", "Этот платёж не относится к вашей привязке карты.");
            return out;
        }
        if (owner == null) {
            if (panHint != null && !panHint.isBlank()) {
                owner = userId;
            } else {
                out.put("pending", true);
                out.put("attached", false);
                out.put("message", "Платёж привязки ещё подтверждается. Обновите список карт через несколько секунд.");
                return out;
            }
        }
        if (!paid && fetched.isEmpty()) {
            out.put("pending", true);
            out.put("attached", false);
            out.put("message", "Платёж ещё не найден. Если вы оплатили — обновите страницу через несколько секунд.");
            return out;
        }
        if (!paid) {
            out.put("pending", true);
            out.put("attached", false);
            out.put("message", "Оплата карты ещё не подтверждена.");
            return out;
        }
        if (last4 == null || last4.isBlank()) {
            out.put("error", "no_card");
            out.put("message", "Платёжный центр не вернул номер карты. Попробуйте другую карту.");
            return out;
        }
        if ((cardToken == null || cardToken.isBlank()) && fetched.isPresent()
                && fetched.get().approvedOperationId() != null
                && !fetched.get().approvedOperationId().isBlank()) {
            // Order на тесте не отдаёт токен — берём его через webapi/Operation get_token=1.
            cardToken = paygineKubyshkaClient
                    .fetchOperationToken(orderId, fetched.get().approvedOperationId())
                    .orElse(null);
        }
        String methodId = paygineBindMethodId(orderId);
        upsertPaygineCard(userId, last4, methodId, brand, true, cardToken);
        pendingPaygineBinds.remove(orderId);
        refundBindCharge(orderId, paygineBindSdRef(userId), panMasked, cardToken);
        final String savedLast4 = last4;
        final String savedBrand = brand;
        return paymentMethodRepository.findByUserIdAndPaymentMethodId(userId, methodId)
                .map(this::toMap)
                .orElseGet(() -> {
                    Map<String, Object> m = toMapPlaceholder(savedLast4, savedBrand);
                    m.put("payment_method_id", methodId);
                    return m;
                });
    }

    /** Старт привязки СБП через форму Best2Pay SDPayInSBP (1 ₽ с возвратом). */
    @Transactional
    public Optional<Map<String, Object>> startBindSbp(UUID userId) {
        return startBindSbp(userId, "/app/wallet?sbp_bind=done");
    }

    @Transactional
    public Optional<Map<String, Object>> startBindSbp(UUID userId, String returnPath) {
        lastBindError = null;
        if (userId == null) {
            lastBindError = "Нужна авторизация.";
            return Optional.empty();
        }
        if (!escrowPaymentProperties.isPaygineProvider() || !paygineKubyshkaClient.isConfigured()) {
            lastBindError = "Paygine не настроен: привязка СБП недоступна.";
            return Optional.empty();
        }
        String path = (returnPath != null && !returnPath.isBlank()) ? returnPath.trim() : "/app/wallet?sbp_bind=done";
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        String returnUrl = frontendUrl.replaceAll("/$", "") + path;
        String failPath = path.contains("sbp_bind=done")
                ? path.replace("sbp_bind=done", "sbp_bind=fail")
                : (path.contains("?") ? path + "&sbp_bind=fail" : path + "?sbp_bind=fail");
        String failUrl = frontendUrl.replaceAll("/$", "") + failPath;
        String sdRef = paygineSbpBindSdRef(userId);
        Optional<PaygineKubyshkaClient.RegisteredOrder> order = paygineKubyshkaClient.register(
                BIND_AMOUNT_RUB, "NADOO SBP bind", sdRef, returnUrl, failUrl, sdRef, true);
        if (order.isEmpty()) {
            lastBindError = paygineKubyshkaClient.lastError();
            if (lastBindError == null || lastBindError.isBlank()) {
                lastBindError = "Не удалось открыть форму СБП Best2Pay. Попробуйте ещё раз.";
            }
            log.warn("Paygine SBP bind Register failed user {}: {}", userId, lastBindError);
            return Optional.empty();
        }
        String orderId = order.get().orderId();
        pendingPaygineBinds.put(orderId, userId);
        String doneUrl = withQuery(returnUrl, "paygine_order", orderId);
        String confirmationUrl = paygineKubyshkaClient.payInSbpRedirectUrl(
                orderId,
                sdRef,
                doneUrl,
                failUrl,
                userId.toString(),
                order.get().apiBase(),
                order.get().signKind());
        Map<String, Object> m = new HashMap<>();
        m.put("confirmation_url", confirmationUrl);
        m.put("payment_id", orderId);
        m.put("amount_rub", BIND_AMOUNT_RUB.toPlainString());
        log.info("Paygine SBP bind started user {} order {}", userId, orderId);
        return Optional.of(m);
    }

    @Transactional
    public Map<String, Object> completePaygineSbpBind(UUID userId, String orderIdRaw) {
        Map<String, Object> out = new HashMap<>();
        String orderId = orderIdRaw == null ? "" : orderIdRaw.trim();
        if (userId == null || orderId.isBlank()) {
            out.put("error", "invalid_order");
            out.put("message", "Нет номера заказа привязки СБП.");
            return out;
        }
        Optional<PaygineKubyshkaClient.OrderInfo> fetched = paygineKubyshkaClient.fetchOrder(orderId);
        boolean paid = false;
        String reference = "";
        String sdRefFromOrder = "";
        if (fetched.isPresent()) {
            PaygineKubyshkaClient.OrderInfo info = fetched.get();
            paid = info.paid();
            reference = info.reference() == null ? "" : info.reference();
            sdRefFromOrder = info.sdRef() == null ? "" : info.sdRef();
        }
        UUID pendingUser = pendingPaygineBinds.get(orderId);
        Optional<UUID> fromOrder = parseSbpBindUserId(reference);
        if (fromOrder.isEmpty()) {
            fromOrder = parseSbpBindUserId(sdRefFromOrder);
        }
        UUID owner = fromOrder.orElse(pendingUser);
        if (owner != null && !owner.equals(userId)) {
            out.put("error", "forbidden");
            out.put("message", "Этот платёж не относится к вашей привязке СБП.");
            return out;
        }
        if (fetched.isEmpty() || !paid) {
            out.put("pending", true);
            out.put("attached", false);
            out.put("message", "Оплата СБП ещё подтверждается. Обновите страницу через несколько секунд.");
            return out;
        }
        String rawMethodId = "sbp-order-" + orderId;
        final String methodId = rawMethodId.length() > 64 ? rawMethodId.substring(0, 64) : rawMethodId;
        User u = userRepository.findById(userId).orElse(null);
        String phone = normalizeSbpPhone(u != null ? u.getPhone() : null);
        String last4 = phone.length() >= 4 ? phone.substring(phone.length() - 4) : "СБП";
        UserPaymentMethod row = paymentMethodRepository.findByUserIdAndPaymentMethodId(userId, methodId)
                .orElseGet(UserPaymentMethod::new);
        row.setUserId(userId);
        row.setProvider(SBP_PROVIDER);
        row.setPaymentMethodId(methodId);
        row.setCardType("sbp");
        row.setCardLast4(last4);
        row.setTitle("СБП");
        row.setPrimary(true);
        if (row.getCreatedAt() == null) {
            row.setCreatedAt(Instant.now());
        }
        paymentMethodRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(userId).forEach(other -> {
            if (!methodId.equals(other.getPaymentMethodId()) && other.isPrimary()) {
                other.setPrimary(false);
                paymentMethodRepository.save(other);
            }
        });
        paymentMethodRepository.save(row);
        pendingPaygineBinds.remove(orderId);
        try {
            paygineKubyshkaClient.reverse(orderId, paygineSbpBindSdRef(userId), BIND_AMOUNT_RUB);
        } catch (Exception e) {
            log.warn("Paygine SBP bind reverse skipped order={}: {}", orderId, e.getMessage());
        }
        return toMap(row);
    }

    public static String paygineSbpBindSdRef(UUID userId) {
        return "sbpbind-" + userId;
    }

    private static Optional<UUID> parseSbpBindUserId(String raw) {
        if (raw == null || !raw.startsWith("sbpbind-")) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(raw.substring("sbpbind-".length()).trim()));
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    public static String paygineBindSdRef(UUID userId) {
        return PAYGINE_BIND_PREFIX + userId;
    }

    public static String paygineBindMethodId(String orderId) {
        String id = "paygine-" + (orderId == null ? "" : orderId.trim());
        return id.length() <= 64 ? id : id.substring(0, 64);
    }

    /** Best2Pay order id из payment_method_id вида paygine-449420. */
    public static Optional<String> paygineParentOrderId(String paymentMethodId) {
        if (paymentMethodId == null || paymentMethodId.isBlank()) {
            return Optional.empty();
        }
        String t = paymentMethodId.trim();
        if (PAYGINE_TEST_METHOD_ID.equalsIgnoreCase(t)) {
            return Optional.empty();
        }
        if (!t.regionMatches(true, 0, "paygine-", 0, 8)) {
            return Optional.empty();
        }
        String rest = t.substring(8);
        if (rest.matches("\\d{5,}")) {
            return Optional.of(rest);
        }
        return Optional.empty();
    }

    public record SavedPaygineCharge(String last4, String parentOrderId, String token, String testPan) {
        public boolean canCharge() {
            return (token != null && !token.isBlank())
                    || (testPan != null && testPan.replaceAll("\\D", "").length() >= 16)
                    || (parentOrderId != null && parentOrderId.matches("\\d{5,}"));
        }
    }

    /**
     * Карта для списания без формы: живая привязка из ЛК (token / parent).
     * На test.best2pay.net после отказа token сразу пробуем известный test-PAN (не форму).
     * Seed без parent и ····0105 не используем.
     */
    public Optional<SavedPaygineCharge> resolvePaygineChargeCard(UUID userId) {
        if (userId == null) {
            return Optional.empty();
        }
        listCards(userId);
        List<UserPaymentMethod> cards = paymentMethodRepository
                .findByUserIdOrderByPrimaryDescCreatedAtDesc(userId).stream()
                .filter(this::isPaygineMethod)
                .filter(pm -> !isBlockedPayoutLast4(pm.getCardLast4()))
                .filter(pm -> !isSeededFakeTestCard(pm))
                .toList();
        for (UserPaymentMethod pm : orderedChargeCandidates(cards)) {
            Optional<SavedPaygineCharge> charge = chargeFromMethod(pm);
            if (charge.isPresent()) {
                return charge;
            }
        }
        return Optional.empty();
    }

    private List<UserPaymentMethod> orderedChargeCandidates(List<UserPaymentMethod> cards) {
        java.util.LinkedHashSet<UserPaymentMethod> ordered = new java.util.LinkedHashSet<>();
        cards.stream().filter(UserPaymentMethod::isPrimary).findFirst().ifPresent(ordered::add);
        cards.stream().filter(pm -> pm.getCardToken() != null && !pm.getCardToken().isBlank()).forEach(ordered::add);
        ordered.addAll(cards);
        return List.copyOf(ordered);
    }

    private Optional<SavedPaygineCharge> chargeFromMethod(UserPaymentMethod pm) {
        if (pm == null || isBlockedPayoutLast4(pm.getCardLast4()) || isSeededFakeTestCard(pm)) {
            return Optional.empty();
        }
        String parentOrder = paygineParentOrderId(pm.getPaymentMethodId()).orElse(null);
        String token = pm.getCardToken();
        if (!isUsablePaygineCardToken(token)) {
            token = null;
        }
        if ((token == null || token.isBlank()) && parentOrder != null) {
            token = fetchAndStoreCardToken(pm, parentOrder);
            if (!isUsablePaygineCardToken(token)) {
                token = null;
            }
        }
        // Только token / parent из привязки. PAN в коде не подставляем.
        SavedPaygineCharge charge = new SavedPaygineCharge(pm.getCardLast4(), parentOrder, token, null);
        return charge.canCharge() ? Optional.of(charge) : Optional.empty();
    }

    /**
     * Обновить token без перепривязки карты в ЛК.
     * Старый token после ряда операций на тесте перестаёт давать тихий AUTHORIZED
     * (SDPayInDebit → HTML «Страница оплаты») — mint 1 ₽ по parent/recurrent даёт новый token.
     */
    @Transactional
    public Optional<SavedPaygineCharge> remintPaygineChargeCard(UUID userId) {
        if (userId == null) {
            return Optional.empty();
        }
        List<UserPaymentMethod> cards = paymentMethodRepository
                .findByUserIdOrderByPrimaryDescCreatedAtDesc(userId).stream()
                .filter(this::isPaygineMethod)
                .filter(pm -> !isBlockedPayoutLast4(pm.getCardLast4()))
                .filter(pm -> !isSeededFakeTestCard(pm))
                .toList();
        for (UserPaymentMethod pm : orderedChargeCandidates(cards)) {
            String parent = paygineParentOrderId(pm.getPaymentMethodId()).orElse(null);
            if (parent == null) {
                continue;
            }
            // Сначала mint (новый token), не get_token со старого parent — тот же протухший token.
            String token = mintPayoutTokenViaRecurrent(pm, parent);
            if (!isUsablePaygineCardToken(token)) {
                token = fetchAndStoreCardToken(pm, parent);
            }
            if (!isUsablePaygineCardToken(token)) {
                continue;
            }
            SavedPaygineCharge charge = new SavedPaygineCharge(pm.getCardLast4(), parent, token, null);
            if (charge.canCharge()) {
                log.info("Paygine charge token reminted user {} last4={} parent={}",
                        userId, pm.getCardLast4(), parent);
                return Optional.of(charge);
            }
        }
        return Optional.empty();
    }

    public record PayginePayoutDest(String last4, String pan, String token) {
        public boolean canPayout() {
            return (pan != null && pan.replaceAll("\\D", "").length() >= 16)
                    || (token != null && !token.isBlank());
        }
    }

    /**
     * Карта получателя на момент выплаты: текущая основная из ЛК,
     * иначе последняя реальная привязка. Не зашиваем last4 сделки.
     */
    public Optional<PayginePayoutDest> resolvePayginePayoutDest(UUID userId) {
        if (userId == null) {
            return Optional.empty();
        }
        List<UserPaymentMethod> cards = paymentMethodRepository
                .findByUserIdOrderByPrimaryDescCreatedAtDesc(userId).stream()
                .filter(this::isPaygineMethod)
                .filter(pm -> !isBlockedPayoutLast4(pm.getCardLast4()))
                .toList();
        java.util.LinkedHashSet<UserPaymentMethod> ordered = new java.util.LinkedHashSet<>();
        UserPaymentMethod picked = pickPayoutCard(cards);
        if (picked != null) {
            ordered.add(picked);
        }
        ordered.addAll(cards);
        boolean hasRealBind = cards.stream()
                .anyMatch(pm -> paygineParentOrderId(pm.getPaymentMethodId()).isPresent());
        for (UserPaymentMethod chosen : ordered) {
            if (isSeededFakeTestCard(chosen)) {
                continue;
            }
            Optional<PayginePayoutDest> dest = destFromMethod(chosen);
            if (dest.isPresent()) {
                return dest;
            }
        }
        return Optional.empty();
    }

    private Optional<PayginePayoutDest> destFromMethod(UserPaymentMethod chosen) {
        if (chosen == null || isBlockedPayoutLast4(chosen.getCardLast4())) {
            return Optional.empty();
        }
        String token = chosen.getCardToken();
        // UUID из Order.parameters — не card token Best2Pay; SDPayOut отвечает 171 Invalid token.
        if (!isUsablePaygineCardToken(token)) {
            token = null;
        }
        String parent = paygineParentOrderId(chosen.getPaymentMethodId()).orElse(null);
        if ((token == null || token.isBlank()) && parent != null) {
            token = fetchAndStoreCardToken(chosen, parent);
            if (!isUsablePaygineCardToken(token)) {
                token = null;
            }
        }
        // Выплата только по token привязки — полный PAN из last4 не собираем.
        PayginePayoutDest dest = new PayginePayoutDest(chosen.getCardLast4(), null, token);
        return dest.canPayout() ? Optional.of(dest) : Optional.empty();
    }

    /**
     * Токен из webapi/Operation get_token=1. На секторе 9778 Best2Pay отдаёт UUID-вид —
     * это нормальный card token, не «мусор» из Order.parameters.
     */
    public static boolean isUsablePaygineCardToken(String token) {
        return token != null && token.trim().length() >= 8;
    }

    /**
     * Все карты ЛК для выплаты (primary → остальные), без автоподставленной 0007
     * если есть реальная привязка.
     */
    public List<PayginePayoutDest> listPayginePayoutDests(UUID userId) {
        if (userId == null) {
            return List.of();
        }
        List<UserPaymentMethod> cards = paymentMethodRepository
                .findByUserIdOrderByPrimaryDescCreatedAtDesc(userId).stream()
                .filter(this::isPaygineMethod)
                .filter(pm -> !isBlockedPayoutLast4(pm.getCardLast4()))
                .toList();
        boolean hasRealBind = cards.stream()
                .anyMatch(pm -> paygineParentOrderId(pm.getPaymentMethodId()).isPresent());
        java.util.LinkedHashSet<UserPaymentMethod> ordered = new java.util.LinkedHashSet<>();
        UserPaymentMethod picked = pickPayoutCard(cards);
        if (picked != null) {
            ordered.add(picked);
        }
        ordered.addAll(cards);
        List<PayginePayoutDest> out = new java.util.ArrayList<>();
        for (UserPaymentMethod chosen : ordered) {
            if (isSeededFakeTestCard(chosen)) {
                continue;
            }
            destFromMethod(chosen).ifPresent(out::add);
        }
        return List.copyOf(out);
    }

    /**
     * После 171 Invalid token — заново взять token по заказу привязки.
     * Если у заказа привязки уже нет операций (после старого Reverse) — mint через recurrent_id.
     * Чужой seed MIR ····0007 не подставляем.
     */
    @Transactional
    public Optional<PayginePayoutDest> refreshPayginePayoutDest(UUID userId) {
        if (userId == null) {
            return Optional.empty();
        }
        List<UserPaymentMethod> cards = paymentMethodRepository
                .findByUserIdOrderByPrimaryDescCreatedAtDesc(userId).stream()
                .filter(this::isPaygineMethod)
                .filter(pm -> !isBlockedPayoutLast4(pm.getCardLast4()))
                .toList();
        for (UserPaymentMethod chosen : cards) {
            if (isSeededFakeTestCard(chosen)) {
                continue;
            }
            String parent = paygineParentOrderId(chosen.getPaymentMethodId()).orElse(null);
            if (parent == null) {
                continue;
            }
            chosen.setCardToken(null);
            paymentMethodRepository.save(chosen);
            String token = fetchAndStoreCardToken(chosen, parent);
            if (token == null || token.isBlank()) {
                token = mintPayoutTokenViaRecurrent(chosen, parent);
            }
            if (token == null || token.isBlank()) {
                continue;
            }
            Optional<PayginePayoutDest> dest = destFromMethod(chosen);
            if (dest.isPresent()) {
                return dest;
            }
        }
        return Optional.empty();
    }

    /**
     * Живой токен для SDPayOut: тихий SDPayIn 1 ₽ по recurrent_id привязки → get_token=1.
     * Reverse заказа привязки раньше убивал токен (171) — mint восстанавливает карту ЛК.
     */
    @Transactional
    public String mintPayoutTokenViaRecurrent(UserPaymentMethod pm, String parentOrderId) {
        if (pm == null || parentOrderId == null || !parentOrderId.matches("\\d{5,}")) {
            return null;
        }
        String sdRef = "tmint-" + pm.getUserId();
        String reference = "tmint-" + pm.getUserId() + "-" + Long.toHexString(System.currentTimeMillis());
        Optional<PaygineKubyshkaClient.RegisteredOrder> order = paygineKubyshkaClient.register(
                BIND_AMOUNT_RUB, "NADOO card token mint", reference, null, null, sdRef, false, true);
        if (order.isEmpty()) {
            log.warn("Paygine token mint Register failed user {} last4={} err={}",
                    pm.getUserId(), pm.getCardLast4(), paygineKubyshkaClient.lastError());
            return null;
        }
        String orderId = order.get().orderId();
        Optional<PaygineKubyshkaClient.PayInChargeResult> charged = paygineKubyshkaClient.payInWithSavedCard(
                orderId, sdRef, null, null, null, parentOrderId,
                order.get().apiBase(), order.get().signKind());
        if (charged.isEmpty() || !charged.get().paid()) {
            // На тесте после Reverse привязки recurrent иногда молчит — SBPTestCase не даёт card token.
            log.warn("Paygine token mint PayIn miss user {} last4={} parent={} err={}",
                    pm.getUserId(), pm.getCardLast4(), parentOrderId, paygineKubyshkaClient.lastError());
            return null;
        }
        String token = paygineKubyshkaClient.fetchCardTokenByOrder(orderId).orElse(null);
        if (token == null || token.isBlank()) {
            log.warn("Paygine token mint no get_token user {} order {}", pm.getUserId(), orderId);
            return null;
        }
        pm.setCardToken(token);
        paymentMethodRepository.save(pm);
        log.info("Paygine payout token minted user {} last4={} via order {} parent={}",
                pm.getUserId(), pm.getCardLast4(), orderId, parentOrderId);
        // Вернуть 1 ₽ на ту же карту новым токеном — без Reverse (Reverse снова убьёт token).
        try {
            paygineKubyshkaClient.payOutToCard(sdRef, BIND_AMOUNT_RUB, null, token, "tmr" + orderId);
        } catch (Exception e) {
            log.warn("Paygine token mint refund 1₽ skipped order {}: {}", orderId, e.getMessage());
        }
        return token;
    }

    public Optional<String> resolvePayginePayoutPan(UUID userId) {
        return resolvePayginePayoutDest(userId)
                .map(PayginePayoutDest::pan)
                .filter(p -> p != null && p.replaceAll("\\D", "").length() >= 16);
    }

    /**
     * Токен карты по заказу привязки/оплаты: Order → webapi/Operation get_token=1.
     * Найденный токен сохраняем в способе оплаты — дальше выплаты и списания идут без формы.
     */
    private String fetchAndStoreCardToken(UserPaymentMethod pm, String parentOrderId) {
        Optional<String> fetched = paygineKubyshkaClient.fetchCardTokenByOrder(parentOrderId);
        if (fetched.isEmpty()) {
            return null;
        }
        String token = fetched.get();
        pm.setCardToken(token);
        paymentMethodRepository.save(pm);
        log.info("Paygine card token stored user {} last4={} via order {}",
                pm.getUserId(), pm.getCardLast4(), parentOrderId);
        return token;
    }

    /** Больше не отдаём зашитый PAN — только token/parent с привязки в ЛК. */
    public Optional<String> resolveTestPanForLast4(String last4) {
        return Optional.empty();
    }

    /** @deprecated PAN в коде не храним. */
    @Deprecated
    public static String testPanForLast4(String last4) {
        return null;
    }

    private static String normalizeLast4(String last4) {
        if (last4 == null || last4.isBlank()) {
            return "";
        }
        String d = last4.replaceAll("\\D", "");
        return d.length() >= 4 ? d.substring(d.length() - 4) : "";
    }

    public static boolean isBlockedPayoutLast4(String last4) {
        return BLOCKED_PAYOUT_LAST4.equals(normalizeLast4(last4));
    }

    /**
     * Основная карта ЛК, если это не автоподставленная 0007 и не мусорная 0105.
     * Иначе последняя реальная привязка с токеном. Список уже primary → created desc.
     */
    static UserPaymentMethod pickPayoutCard(List<UserPaymentMethod> cards) {
        if (cards == null || cards.isEmpty()) {
            return null;
        }
        List<UserPaymentMethod> usable = cards.stream()
                .filter(pm -> !isBlockedPayoutLast4(pm.getCardLast4()))
                .toList();
        if (usable.isEmpty()) {
            return null;
        }
        UserPaymentMethod primary = usable.stream()
                .filter(UserPaymentMethod::isPrimary)
                .findFirst()
                .orElse(null);
        Optional<UserPaymentMethod> realBindWithToken = usable.stream()
                .filter(pm -> paygineParentOrderId(pm.getPaymentMethodId()).isPresent())
                .filter(pm -> pm.getCardToken() != null && !pm.getCardToken().isBlank())
                .findFirst();
        Optional<UserPaymentMethod> realBind = usable.stream()
                .filter(pm -> paygineParentOrderId(pm.getPaymentMethodId()).isPresent())
                .findFirst();
        if (primary != null && !isSeededFakeTestCard(primary) && !isBlockedPayoutLast4(primary.getCardLast4())) {
            if (primary.getCardToken() != null && !primary.getCardToken().isBlank()) {
                return primary;
            }
            if (realBindWithToken.isPresent()) {
                return realBindWithToken.get();
            }
            return primary;
        }
        return realBindWithToken.orElse(realBind.orElse(primary != null ? primary : usable.get(0)));
    }

    /** Старый автоseed без parent-order — не карта из реальной привязки B2P. */
    private static boolean isSeededFakeTestCard(UserPaymentMethod pm) {
        if (pm == null) {
            return false;
        }
        if (PAYGINE_SEED_METHOD_ID.equalsIgnoreCase(pm.getPaymentMethodId())) {
            return true;
        }
        // ····0007 без parent order = бывший seed, не привязка из ЛК.
        return PAYGINE_SEED_LAST4.equals(normalizeLast4(pm.getCardLast4()))
                && paygineParentOrderId(pm.getPaymentMethodId()).isEmpty();
    }

    /** @deprecated используйте {@link #isSeededFakeTestCard}. */
    @Deprecated
    private static boolean isOfficialTestCard(UserPaymentMethod pm) {
        return isSeededFakeTestCard(pm);
    }

    private boolean isPaygineMethod(UserPaymentMethod pm) {
        if (pm == null) {
            return false;
        }
        if (pm.getProvider() != null && "paygine".equalsIgnoreCase(pm.getProvider().trim())) {
            return true;
        }
        String id = pm.getPaymentMethodId();
        return id != null && id.regionMatches(true, 0, "paygine-", 0, 8);
    }

    private boolean canUsePaygineTestPan(UserPaymentMethod pm) {
        return false;
    }

    public static Optional<UUID> parseCardBindUserId(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String t = raw.trim();
        if (t.length() < PAYGINE_BIND_PREFIX.length() + 36) {
            return Optional.empty();
        }
        if (!t.regionMatches(true, 0, PAYGINE_BIND_PREFIX, 0, PAYGINE_BIND_PREFIX.length())) {
            return Optional.empty();
        }
        String rest = t.substring(PAYGINE_BIND_PREFIX.length());
        if (rest.length() < 36) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(rest.substring(0, 36)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    @Transactional
    public boolean onCardBindPaymentSucceeded(String paymentId, UUID userIdHint) {
        Optional<PaymentProvider.SavedPaymentMethod> saved = paymentProvider.extractSavedPaymentMethod(paymentId);
        if (saved.isEmpty()) {
            log.warn("Card bind payment {} succeeded but no saved payment_method", paymentId);
            return false;
        }
        UUID userId = userIdHint;
        if (userId == null) {
            return false;
        }
        PaymentProvider.SavedPaymentMethod pm = saved.get();
        upsertCard(userId, pm, true);
        return true;
    }

    @Transactional
    public void upsertCard(UUID userId, PaymentProvider.SavedPaymentMethod pm, boolean makePrimary) {
        upsertCard(userId, pm, makePrimary, "yookassa");
    }

    /** Больше не сидим выдуманную MIR ····0007 в ЛК — только реальная привязка через B2P. */
    @Transactional
    public Map<String, Object> attachPaygineTestCard(UUID userId) {
        Map<String, Object> m = new HashMap<>();
        m.put("attached", false);
        m.put("error", "seed_disabled");
        m.put("message", "Автоподстановка тестовой карты отключена. Привяжите карту Paygine в кошельке.");
        return m;
    }

    @Transactional
    public void upsertPaygineCard(UUID userId, String last4, String paymentMethodId, String cardType, boolean makePrimary) {
        upsertPaygineCard(userId, last4, paymentMethodId, cardType, makePrimary, null);
    }

    @Transactional
    public void upsertPaygineCard(UUID userId, String last4, String paymentMethodId, String cardType,
                                  boolean makePrimary, String cardToken) {
        if (userId == null || last4 == null || last4.isBlank()) {
            return;
        }
        String last = last4.length() <= 4 ? last4 : last4.substring(last4.length() - 4);
        String methodId = (paymentMethodId != null && !paymentMethodId.isBlank())
                ? paymentMethodId
                : ("paygine-" + last);
        String type = (cardType != null && !cardType.isBlank()) ? cardType : "card";
        String title = "Карта ···· " + last;
        UserPaymentMethod row = paymentMethodRepository.findByUserIdAndPaymentMethodId(userId, methodId)
                .orElseGet(() -> paymentMethodRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(userId).stream()
                        .filter(pm -> last.equals(pm.getCardLast4()) && "paygine".equalsIgnoreCase(pm.getProvider()))
                        .findFirst()
                        .orElse(null));
        if (row == null) {
            row = UserPaymentMethod.builder()
                    .userId(userId)
                    .provider("paygine")
                    .paymentMethodId(methodId)
                    .createdAt(Instant.now())
                    .build();
        }
        row.setProvider("paygine");
        row.setPaymentMethodId(methodId);
        row.setCardLast4(last);
        row.setCardType(type);
        row.setTitle(title);
        if (cardToken != null && !cardToken.isBlank()) {
            row.setCardToken(cardToken.trim());
        }
        boolean noPrimary = paymentMethodRepository.findFirstByUserIdAndPrimaryTrue(userId).isEmpty();
        if (makePrimary || noPrimary) {
            clearPrimary(userId);
            row.setPrimary(true);
        }
        paymentMethodRepository.save(row);
        syncLegacyUserColumns(userId);
    }

    @Transactional
    public void upsertCard(UUID userId, PaymentProvider.SavedPaymentMethod pm, boolean makePrimary, String provider) {
        if (userId == null || pm == null || pm.id() == null || pm.id().isBlank()) {
            return;
        }
        UserPaymentMethod row = paymentMethodRepository
                .findByUserIdAndPaymentMethodId(userId, pm.id())
                .orElseGet(() -> UserPaymentMethod.builder()
                        .userId(userId)
                        .provider(provider != null && !provider.isBlank() ? provider : "yookassa")
                        .paymentMethodId(pm.id())
                        .createdAt(Instant.now())
                        .build());
        if (provider != null && !provider.isBlank()) {
            row.setProvider(provider);
        }
        row.setCardLast4(pm.last4());
        row.setCardType(pm.type());
        row.setTitle(pm.title() != null ? pm.title()
                : (pm.last4() != null ? "Карта ···· " + pm.last4() : "Карта"));
        boolean noPrimary = paymentMethodRepository.findFirstByUserIdAndPrimaryTrue(userId).isEmpty();
        if (makePrimary || noPrimary) {
            clearPrimary(userId);
            row.setPrimary(true);
        }
        paymentMethodRepository.save(row);
        syncLegacyUserColumns(userId);
    }

    @Transactional
    public boolean setPrimary(UUID userId, UUID cardId) {
        UserPaymentMethod row = paymentMethodRepository.findByIdAndUserId(cardId, userId).orElse(null);
        if (row == null) {
            return false;
        }
        clearPrimary(userId);
        row.setPrimary(true);
        paymentMethodRepository.save(row);
        syncLegacyUserColumns(userId);
        return true;
    }

    @Transactional
    public boolean detach(UUID userId, UUID cardId) {
        UserPaymentMethod row = paymentMethodRepository.findByIdAndUserId(cardId, userId).orElse(null);
        if (row == null) {
            return false;
        }
        boolean wasPrimary = row.isPrimary();
        paymentMethodRepository.delete(row);
        if (wasPrimary) {
            paymentMethodRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(userId).stream()
                    .findFirst()
                    .ifPresent(next -> {
                        next.setPrimary(true);
                        paymentMethodRepository.save(next);
                    });
        }
        syncLegacyUserColumns(userId);
        return true;
    }

    private void clearPrimary(UUID userId) {
        for (UserPaymentMethod pm : paymentMethodRepository.findByUserIdOrderByPrimaryDescCreatedAtDesc(userId)) {
            if (pm.isPrimary()) {
                pm.setPrimary(false);
                paymentMethodRepository.save(pm);
            }
        }
    }

    private void syncLegacyUserColumns(UUID userId) {
        User u = userRepository.findById(userId).orElse(null);
        if (u == null) {
            return;
        }
        Optional<UserPaymentMethod> primary = paymentMethodRepository.findFirstByUserIdAndPrimaryTrue(userId);
        if (primary.isEmpty()) {
            u.setWalletPaymentMethodId(null);
            u.setWalletCardLast4(null);
            u.setWalletCardType(null);
            u.setWalletCardTitle(null);
        } else {
            UserPaymentMethod pm = primary.get();
            u.setWalletPaymentMethodId(pm.getPaymentMethodId());
            u.setWalletCardLast4(pm.getCardLast4());
            u.setWalletCardType(pm.getCardType());
            u.setWalletCardTitle(pm.getTitle());
        }
        userRepository.save(u);
    }

    public record SbpPayout(String phone, String bankId, String bankName) {
        public boolean canPayout() {
            return phone != null && phone.replaceAll("\\D", "").length() >= 10
                    && bankId != null && !bankId.isBlank();
        }
    }

    public static boolean isSbpMethod(UserPaymentMethod pm) {
        if (pm == null) {
            return false;
        }
        if (SBP_PROVIDER.equalsIgnoreCase(pm.getProvider())) {
            return true;
        }
        String id = pm.getPaymentMethodId();
        return id != null && id.regionMatches(true, 0, SBP_METHOD_PREFIX, 0, SBP_METHOD_PREFIX.length());
    }

    public static String sbpMethodId(String phone, String bankId) {
        return SBP_METHOD_PREFIX + normalizeSbpPhone(phone) + ":" + (bankId == null ? "" : bankId.trim());
    }

    public static String normalizeSbpPhone(String raw) {
        String d = raw == null ? "" : raw.replaceAll("\\D", "");
        if (d.length() == 10) {
            d = "7" + d;
        }
        if (d.startsWith("8") && d.length() == 11) {
            d = "7" + d.substring(1);
        }
        return d;
    }

    public static Optional<SbpPayout> parseSbp(UserPaymentMethod pm) {
        if (!isSbpMethod(pm) || pm.getPaymentMethodId() == null) {
            return Optional.empty();
        }
        String rest = pm.getPaymentMethodId().substring(SBP_METHOD_PREFIX.length());
        int colon = rest.indexOf(':');
        String phone = colon >= 0 ? rest.substring(0, colon) : rest;
        String bankId = colon >= 0 ? rest.substring(colon + 1) : "";
        phone = normalizeSbpPhone(phone);
        if (phone.length() < 10) {
            return Optional.empty();
        }
        String name = pm.getTitle() != null && !pm.getTitle().isBlank()
                ? pm.getTitle() : SbpBanks.nameOf(bankId);
        return Optional.of(new SbpPayout(phone, bankId, name));
    }

    public List<Map<String, Object>> listSbpBanks() {
        return SbpBanks.toMaps(escrowPaymentProperties.paygineSbpBankId(), escrowPaymentProperties.paygineTestApi());
    }

    public Optional<SbpPayout> resolvePrimarySbp(UUID userId) {
        if (userId == null) {
            return Optional.empty();
        }
        return paymentMethodRepository.findFirstByUserIdAndPrimaryTrue(userId)
                .flatMap(CardPaymentsService::parseSbp);
    }

    /**
     * Куда вернуть оплату СБП: на тесте Best2Pay — только тестовый телефон/банк из письма Paygine
     * (реальный СБП даёт 303 на Precheck). В проде — сохранённый СБП или телефон профиля.
     */
    @Transactional(readOnly = true)
    public Optional<SbpPayout> resolveSbpForRefund(UUID userId) {
        if (userId == null) {
            return Optional.empty();
        }
        if (escrowPaymentProperties.paygineTestApi()) {
            String bank = escrowPaymentProperties.paygineSbpBankId();
            if (bank == null || bank.isBlank()) {
                bank = "1crt88888881";
            }
            String phone = normalizeSbpPhone(escrowPaymentProperties.paygineTestSbpPhone());
            if (phone.length() >= 10) {
                return Optional.of(new SbpPayout(phone, bank, SbpBanks.nameOf(bank)));
            }
        }
        Optional<SbpPayout> saved = paymentMethodRepository
                .findByUserIdOrderByPrimaryDescCreatedAtDesc(userId).stream()
                .map(CardPaymentsService::parseSbp)
                .flatMap(Optional::stream)
                .filter(SbpPayout::canPayout)
                .findFirst();
        if (saved.isPresent()) {
            return saved;
        }
        String bank = escrowPaymentProperties.paygineSbpBankId();
        if (bank == null || bank.isBlank()) {
            return Optional.empty();
        }
        User u = userRepository.findById(userId).orElse(null);
        String phone = normalizeSbpPhone(u != null ? u.getPhone() : null);
        if (phone.length() < 10) {
            return Optional.empty();
        }
        return Optional.of(new SbpPayout(phone, bank, SbpBanks.nameOf(bank)));
    }

    @Transactional
    public Map<String, Object> upsertSbp(UUID userId, String phone, String bankId, boolean makePrimary) {
        Map<String, Object> err = new HashMap<>();
        String digits = normalizeSbpPhone(phone);
        String bank = bankId == null ? "" : bankId.trim();
        if (userId == null || digits.length() < 10 || bank.isBlank()) {
            err.put("error", "invalid_sbp");
            err.put("message", "Укажите телефон СБП и банк.");
            return err;
        }
        String methodId = sbpMethodId(digits, bank);
        if (methodId.length() > 64) {
            err.put("error", "invalid_sbp");
            err.put("message", "Слишком длинный идентификатор СБП.");
            return err;
        }
        String name = SbpBanks.nameOf(bank);
        UserPaymentMethod row = paymentMethodRepository
                .findByUserIdAndPaymentMethodId(userId, methodId)
                .orElseGet(() -> UserPaymentMethod.builder()
                        .userId(userId)
                        .createdAt(Instant.now())
                        .build());
        row.setProvider(SBP_PROVIDER);
        row.setPaymentMethodId(methodId);
        row.setCardType("sbp");
        row.setCardLast4(digits.length() >= 4 ? digits.substring(digits.length() - 4) : digits);
        row.setTitle(name.length() > 64 ? name.substring(0, 64) : name);
        boolean noPrimary = paymentMethodRepository.findFirstByUserIdAndPrimaryTrue(userId).isEmpty();
        if (makePrimary || noPrimary) {
            clearPrimary(userId);
            row.setPrimary(true);
        }
        paymentMethodRepository.save(row);
        syncLegacyUserColumns(userId);
        return toMap(row);
    }

    /** После оплаты СБП в Кубышку — сохранить способ в кошельке как основной. */
    @Transactional
    public void saveSbpAfterPayIn(UUID userId) {
        if (userId == null) {
            return;
        }
        boolean alreadySaved = paymentMethodRepository
                .findByUserIdOrderByPrimaryDescCreatedAtDesc(userId).stream()
                .anyMatch(CardPaymentsService::isSbpMethod);
        if (alreadySaved) {
            return;
        }
        String bank = escrowPaymentProperties.paygineSbpBankId();
        if (bank == null || bank.isBlank()) {
            return;
        }
        String phone = null;
        if (escrowPaymentProperties.paygineTestApi()) {
            phone = escrowPaymentProperties.paygineTestSbpPhone();
        }
        if (phone == null || phone.replaceAll("\\D", "").length() < 10) {
            User u = userRepository.findById(userId).orElse(null);
            phone = u != null ? u.getPhone() : null;
        }
        if (phone == null || phone.replaceAll("\\D", "").length() < 10) {
            return;
        }
        upsertSbp(userId, phone, bank, true);
    }

    private Map<String, Object> toMap(UserPaymentMethod pm) {
        Map<String, Object> m = new HashMap<>();
        m.put("attached", true);
        m.put("id", pm.getId().toString());
        m.put("payment_method_id", pm.getPaymentMethodId());
        m.put("last4", pm.getCardLast4());
        m.put("card_type", pm.getCardType());
        boolean sbp = isSbpMethod(pm);
        m.put("kind", sbp ? "sbp" : "card");
        Optional<SbpPayout> sbpRow = parseSbp(pm);
        if (sbpRow.isPresent()) {
            SbpPayout s = sbpRow.get();
            m.put("phone", s.phone());
            m.put("bank_id", s.bankId());
            m.put("bank_name", s.bankName());
            m.put("bank_color", SbpBanks.colorOf(s.bankId()));
            m.put("title", "СБП " + s.bankName());
        } else {
            m.put("title", pm.getTitle() != null ? pm.getTitle()
                    : (pm.getCardLast4() != null ? "Карта ···· " + pm.getCardLast4() : "Карта"));
        }
        m.put("is_primary", pm.isPrimary());
        return m;
    }

    private static Map<String, Object> toMapPlaceholder(String last4, String brand) {
        Map<String, Object> m = new HashMap<>();
        m.put("attached", true);
        m.put("last4", last4);
        m.put("card_type", brand);
        m.put("title", last4 != null ? "Карта ···· " + last4 : "Карта");
        m.put("is_primary", false);
        return m;
    }

    /**
     * Вернуть 1 ₽ проверки на ту же карту. Нельзя делать Reverse по заказу привязки:
     * Best2Pay помечает token операции недействительным (171 Invalid token), и дальше
     * SDPayOut/списания с карты ЛК ломаются. Seed MIR ····0007 сюда не подставляем.
     */
    private void refundBindCharge(String orderId, String sdRef, String panMasked, String knownToken) {
        try {
            String tok = (knownToken != null && !knownToken.isBlank())
                    ? knownToken.trim()
                    : paygineKubyshkaClient.fetchCardTokenByOrder(orderId).orElse(null);
            if (tok == null || tok.isBlank()) {
                log.info("Paygine card-bind keep 1₽ hold order {}: no token for SDPayOut refund", orderId);
                return;
            }
            Optional<String> op = paygineKubyshkaClient.payOutToCard(
                    sdRef, BIND_AMOUNT_RUB, null, tok, "cbr" + orderId);
            if (op.isPresent()) {
                log.info("Paygine card-bind 1₽ refund via token ok order {} op={} last4={}",
                        orderId, op.get(), PaygineKubyshkaClient.last4FromPan(panMasked));
            } else {
                log.warn("Paygine card-bind 1₽ refund via token failed order {} last4={} err={}",
                        orderId, PaygineKubyshkaClient.last4FromPan(panMasked),
                        paygineKubyshkaClient.lastError());
            }
        } catch (Exception e) {
            log.warn("Paygine card-bind refund skipped order {}: {}", orderId, e.getMessage());
        }
    }

    static String normalizeReturnPath(String returnPath) {
        String path = (returnPath != null && !returnPath.isBlank()) ? returnPath.trim() : "/app/wallet?card_bind=done";
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        return path;
    }

    static String withQuery(String url, String key, String value) {
        if (url == null || key == null || value == null || value.isBlank()) {
            return url;
        }
        String sep = url.contains("?") ? "&" : "?";
        return url + sep + URLEncoder.encode(key, StandardCharsets.UTF_8)
                + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static void putCustomerContacts(Map<String, String> meta, User user) {
        if (user == null) return;
        if (user.getEmail() != null && !user.getEmail().isBlank()) {
            meta.put("customer_email", user.getEmail().trim());
        }
        if (user.getPhone() != null && !user.getPhone().isBlank()) {
            meta.put("customer_phone", user.getPhone().trim());
        }
    }
}
