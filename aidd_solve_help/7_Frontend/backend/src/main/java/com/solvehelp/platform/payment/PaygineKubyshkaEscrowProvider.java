package com.solvehelp.platform.payment;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.DealEscrow;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.domain.UserBeneficiary;
import com.solvehelp.platform.payment.paygine.PaygineApiPaths;
import com.solvehelp.platform.payment.paygine.PaygineKubyshkaClient;
import com.solvehelp.platform.repository.DealEscrowRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.UserBeneficiaryRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.service.CardPaymentsService;
import com.solvehelp.platform.service.InstantPayoutService;
import com.solvehelp.platform.service.RentalCardPaymentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Paygine «Кубышка»: Register → SDPayIn → hold;
 * split: SDPayOut / SDPayOutSBP / SDPurchase на р/с; возврат SDReverse.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaygineKubyshkaEscrowProvider implements EscrowPaymentProvider {

    private final EscrowPaymentProperties properties;
    private final PlatformFinanceProperties financeProperties;
    private final PaygineKubyshkaClient client;
    private final DealEscrowRepository dealEscrowRepository;
    private final DealRepository dealRepository;
    private final InstantPayoutService instantPayoutService;
    private final UserBeneficiaryRepository userBeneficiaryRepository;
    private final UserRepository userRepository;
    private final CardPaymentsService cardPaymentsService;
    private final ConcurrentHashMap<UUID, Instant> splitBackoffUntil = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Instant> sbpOutBackoffUntil = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Object> dealLocks = new ConcurrentHashMap<>();
    /** Успешные split kind (dealId|kind) — защита от гонки до commit externalSettlementId. */
    private final ConcurrentHashMap<String, Boolean> completedSplitKeys = new ConcurrentHashMap<>();
    /** Успешные SDPurchase fee unique_key — не плодить h0r/g0r после уже принятого чека. */
    private final ConcurrentHashMap<String, Boolean> completedFeeKeys = new ConcurrentHashMap<>();
    private volatile String lastFailReason;

    /**
     * На test.best2pay.net SDPayOutSBP 2000 ₽ даёт CREDIT_BY_QR Approved (08.09.2026, заказ 14252651).
     * 5700 одним куском — Precheck 303.
     */
    /** Fallback-чанки на тесте, если единый SDPayOutSBP не прошёл. */
    static final BigDecimal TEST_SBP_PAYOUT_CHUNK_RUB = new BigDecimal("5000.00");

    @org.springframework.beans.factory.annotation.Value("${app.frontend-url:https://app.nadoo.ru}")
    private String frontendUrl;

    public String lastFailReason() {
        return lastFailReason;
    }

    public void clearLastFailReason() {
        lastFailReason = null;
    }

    private void clearFailReason() {
        lastFailReason = null;
    }

    private void failReason(String message) {
        lastFailReason = message != null && !message.isBlank() ? message.trim() : lastFailReason;
    }

    /**
     * На тесте бронь — QA-имитация Debit (ACS без браузера не даёт AUTHORIZED).
     * Реальные деньги в Кубышку появляются при осмотре (SDPayIn периода+залога).
     * На проде этот флаг выключен: бронь = реальный Debit, осмотр = SDComplete + SDPayIn залога.
     */
    public boolean isTestSimulatedCardHold() {
        return properties.paygineTestCardHoldSimulateAllowed();
    }

    private String payerContact(Deal deal) {
        if (deal == null) {
            return null;
        }
        // Аренда: tenant. Задание / семья: customer (заказчик / родитель).
        UUID id = deal.getTenantId() != null ? deal.getTenantId() : deal.getCustomerId();
        return payerContact(id);
    }

    private String payerContactForDeal(UUID dealId) {
        if (dealId == null) {
            return null;
        }
        Deal deal = dealRepository.findById(dealId).orElse(null);
        if (deal != null) {
            UUID id = deal.getTenantId() != null ? deal.getTenantId() : deal.getCustomerId();
            if (id != null) {
                return payerContact(id);
            }
        }
        return dealEscrowRepository.findByDealId(dealId)
                .map(DealEscrow::getPayerUserId)
                .map(this::payerContact)
                .orElse(null);
    }

    private String payerContact(UUID userId) {
        if (userId == null) {
            return null;
        }
        User user = userRepository.findById(userId).orElse(null);
        if (user == null) {
            return null;
        }
        String email = user.getEmail();
        if (email != null && email.contains("@")) {
            return email.trim();
        }
        String phone = user.getPhone();
        return phone == null || phone.isBlank() ? null : phone.trim();
    }

    private String landlordContact(Deal deal) {
        if (deal == null) {
            return null;
        }
        // Аренда: landlord. Задание / семья: executor (исполнитель / ребёнок).
        UUID id = deal.getLandlordId() != null ? deal.getLandlordId() : deal.getExecutorId();
        return payerContact(id);
    }

    private String landlordContactForDeal(UUID dealId) {
        if (dealId == null) {
            return null;
        }
        return dealRepository.findById(dealId)
                .map(this::landlordContact)
                .orElse(null);
    }

    @Override
    public String providerId() {
        return "paygine";
    }

    @Override
    public boolean isConfigured() {
        return properties.enabled() && properties.paygineConfigured();
    }

    @Override
    public boolean isStubMode() {
        return properties.enabled() && !isConfigured() && properties.stubEnabled();
    }

    @Override
    public Optional<HoldResult> createHold(UUID dealId, UUID payerUserId, BigDecimal amountRub,
                                           String returnUrl, String description, Map<String, String> metadata) {
        if (!properties.enabled()) {
            log.warn("Escrow disabled — Paygine hold unavailable for deal {}", dealId);
            return Optional.empty();
        }
        if (isStubMode()) {
            String stubId = "paygine-stub-hold-" + dealId;
            log.warn("Paygine Kubyshka STUB hold deal {} amount {} RUB", dealId, amountRub);
            return Optional.of(new HoldResult(stubId, returnUrl, "held", stubId));
        }
        if (!isConfigured()) {
            log.warn("Paygine not configured — set PAYGINE_API_URL, PAYGINE_SECTOR, PAYGINE_PASSWORD");
            return Optional.empty();
        }
        String sdRef = dealId.toString();
        String failUrl = returnUrl != null && returnUrl.contains("escrow=done")
                ? returnUrl.replace("escrow=done", "escrow=fail")
                : frontendUrl.replaceAll("/$", "") + "/app/deals/" + dealId + "?escrow=fail";
        boolean sbp = metadata != null && "sbp".equalsIgnoreCase(blankToEmpty(metadata.get("pay_method")));
        boolean depositTopUp = metadata != null
                && "deposit".equalsIgnoreCase(blankToEmpty(metadata.get("purpose")));
        // Карта: бронь = Debit hold; залог на акте = Debit→Complete (Anna 23.11). СБП отдельно.
        boolean useDebit = !sbp && !depositTopUp;
        if (useDebit && payerUserId != null) {
            Optional<CardPaymentsService.SavedPaygineCharge> saved =
                    cardPaymentsService.resolvePaygineChargeCard(payerUserId);
            if (saved != null && saved.isPresent() && saved.get().canCharge()) {
                CardPaymentsService.SavedPaygineCharge charge = saved.get();
                Optional<HoldResult> debit = tryBoundCardDebit(
                        dealId, payerUserId, amountRub, description, sdRef, returnUrl, failUrl, charge);
                if (debit.isPresent()) {
                    return debit;
                }
                log.warn("Paygine attached card Debit failed deal {} last4={} err={}",
                        dealId, charge.last4(), client.lastError());
                failReason(client.lastError() != null && !client.lastError().isBlank()
                        ? client.lastError()
                        : "Не удалось открыть оплату привязанной карты. Попробуйте ещё раз.");
                return Optional.empty();
            }
            // Нет рабочей привязки — не открываем пустую форму Best2Pay.
            failReason("Привяжите карту в кошельке, затем повторите оплату.");
            log.warn("Paygine createHold refused empty card form deal {} (no bound chargeable card)", dealId);
            return Optional.empty();
        } else if (depositTopUp && !sbp && payerUserId != null) {
            Optional<CardPaymentsService.SavedPaygineCharge> saved =
                    cardPaymentsService.resolvePaygineChargeCard(payerUserId);
            if (saved.isPresent() && saved.get().canCharge()) {
                Optional<PiggyChargeResult> top = chargeSavedCardToPiggyDetailed(
                        dealId, payerUserId, amountRub, "dep", returnUrl, failUrl);
                if (top.isPresent() && top.get().paid()) {
                    return Optional.of(new HoldResult(top.get().orderId(), null, "held", sdRef));
                }
                if (top.isPresent() && top.get().needsBrowser()) {
                    return Optional.of(new HoldResult(
                            top.get().orderId(), top.get().confirmationUrl(), "pending", sdRef,
                            top.get().autoPostAction(), top.get().autoPostFields()));
                }
                failReason(client.lastError() != null && !client.lastError().isBlank()
                        ? client.lastError()
                        : "Не удалось списать залог с привязанной карты. Попробуйте ещё раз.");
                return Optional.empty();
            }
            failReason("Привяжите карту в кошельке, затем повторите оплату залога.");
            return Optional.empty();
        }
        // СБП (письмо Paygine): Register → SDPayInSBP / SDPayInSBPQRLink.
        // url/failurl на Register ломают подпись страницы СБП — возврат через webhook + «я оплатил».
        if (!sbp) {
            failReason("Привяжите карту в кошельке, затем повторите оплату.");
            return Optional.empty();
        }
        String refSuffix = depositTopUp ? dealId + "-dep" : dealId.toString();
        Optional<PaygineKubyshkaClient.RegisteredOrder> order = client.register(
                amountRub, description, refSuffix,
                null, null, sdRef, true, false, payerContact(payerUserId));
        if (order.isEmpty()) {
            return Optional.empty();
        }
        String orderId = order.get().orderId();
        // Тест (Anna): Register → SDPayInSBP warmup → SBPTestCase(case_id) — без окна банков.
        if (properties.paygineSbpSimulateAllowed()) {
            int caseId = properties.paygineSbpTestCaseId();
            boolean simulated = client.runSbpTestCase(orderId, caseId, sdRef, true);
            if (simulated || client.orderLooksPaid(orderId)) {
                persistEscrowOrderId(dealId, orderId, sdRef);
                log.info("Paygine createHold SBP auto-SBPTestCase ok deal {} order {} case={}",
                        dealId, orderId, caseId);
                return Optional.of(new HoldResult(orderId, null, "held", sdRef));
            }
            log.warn("Paygine createHold SBP auto-SBPTestCase failed deal {} order {} case={} err={}",
                    dealId, orderId, caseId, client.lastError());
            failReason(client.lastError() != null && !client.lastError().isBlank()
                    ? client.lastError()
                    : "Тестовая имитация СБП не прошла (SBPTestCase).");
            return Optional.empty();
        }
        PaygineKubyshkaClient.SbpPayInLink link = client.resolveSbpPayInLink(
                orderId, sdRef, order.get().apiBase(), order.get().signKind());
        // Браузеру — страница SDPayInSBP, не сырой qr.nspk.ru (иначе «ссылка на весь экран»).
        String page = link.pageUrl();
        String confirmationUrl = (page != null && !page.isBlank()) ? page.trim() : link.bestOpenUrl();
        if (confirmationUrl == null || confirmationUrl.isBlank()) {
            failReason(client.lastError() != null && !client.lastError().isBlank()
                    ? client.lastError()
                    : "Не удалось открыть оплату СБП. Попробуйте ещё раз через минуту.");
            log.warn("Paygine createHold SBP empty URL deal {} order {} err={}",
                    dealId, orderId, client.lastError());
            return Optional.empty();
        }
        log.info("Paygine createHold deal {} order {} form {} qr={}",
                dealId, orderId,
                link.hasQr() ? "SDPayInSBP+QR" : "SDPayInSBP",
                link.hasQr());
        return Optional.of(new HoldResult(orderId, confirmationUrl, "pending", sdRef));
    }

    /**
     * Anna 23.11: Register → SDPayInDebit(token) → AUTHORIZED.
     * Anna 24.11: action=pay — без платёжной формы. url/failurl на Register не ставим (ломают silent).
     * Карта только из ЛК (token/parent); полный PAN не выдумываем.
     * При HTML/протухшем token — remint + новый Register (как на залоге), старый order не долбим.
     */
    private Optional<HoldResult> tryBoundCardDebit(UUID dealId, UUID payerUserId, BigDecimal amountRub,
                                                    String description, String sdRef,
                                                    String returnUrl, String failUrl,
                                                    CardPaymentsService.SavedPaygineCharge saved) {
        // Пакет Anna 19.11 (стенд 9778): после Register — QA-sim AUTHORIZED без ACS Debit.
        // Префикс sim* — иначе на осмотре уходит SDComplete по REGISTERED → 132/109 Invalid signature.
        if (properties.paygineTestCardHoldSimulateAllowed()) {
            Optional<PaygineKubyshkaClient.RegisteredOrder> registered = client.register(
                    amountRub, description, dealId.toString() + "-s", null, null, sdRef, true, true,
                    payerContact(payerUserId));
            if (registered.isEmpty()) {
                log.warn("Paygine Debit Register failed deal {}: {}", dealId, client.lastError());
                failReason(client.lastError());
                return Optional.empty();
            }
            String orderId = registered.get().orderId();
            String simId = orderId.regionMatches(true, 0, "sim", 0, 3) ? orderId : ("sim" + orderId);
            persistEscrowOrderId(dealId, simId, sdRef);
            log.warn("Paygine TEST simulate card hold deal {} order {} last4={} (test API, no browser Debit)",
                    dealId, simId, saved.last4());
            return Optional.of(new HoldResult(simId, null, "authorized", sdRef));
        }

        CardPaymentsService.SavedPaygineCharge charge = saved;
        // Anna 11.12.2026: cof_ind=MITR не передаём.
        Optional<HoldResult> first = boundCardDebitOnce(
                dealId, payerUserId, amountRub, description, sdRef, charge, dealId + "-s",
                returnUrl, failUrl, null);
        if (first.isPresent()) {
            return first;
        }
        String failCode = client.lastErrorCode() != null ? client.lastErrorCode() : "";
        if ("html".equals(failCode) || "debit".equals(failCode) || isBrowserPayPageErr()) {
            Optional<CardPaymentsService.SavedPaygineCharge> reminted =
                    cardPaymentsService.remintPaygineChargeCard(payerUserId);
            if (reminted.isPresent() && reminted.get().canCharge()) {
                charge = reminted.get();
                client.resetTunnelCooldown();
                String retryRef = dealId + "-sr-" + Long.toHexString(System.currentTimeMillis());
                log.warn("Paygine booking Debit retry after remint deal {} last4={}", dealId, charge.last4());
                Optional<HoldResult> retry = boundCardDebitOnce(
                        dealId, payerUserId, amountRub, description, sdRef, charge, retryRef,
                        returnUrl, failUrl, null);
                if (retry.isPresent()) {
                    return retry;
                }
            }
        }
        String err = client.lastError() != null ? client.lastError() : "";
        String errCode = client.lastErrorCode() != null ? client.lastErrorCode() : "";
        log.warn("Paygine saved-card Debit failed deal {} last4={} code={} err={} (no browser)",
                dealId, charge.last4(), errCode, err);
        failReason(err.isBlank()
                ? "Не удалось списать с привязанной карты. Повторите через минуту."
                : err);
        return Optional.empty();
    }

    /** Один цикл Register → SDPayInDebit(token) для холда брони. */
    private Optional<HoldResult> boundCardDebitOnce(UUID dealId, UUID payerUserId, BigDecimal amountRub,
                                                    String description, String sdRef,
                                                    CardPaymentsService.SavedPaygineCharge charge,
                                                    String reference, String returnUrl, String failUrl,
                                                    String cofInd) {
        Optional<PaygineKubyshkaClient.RegisteredOrder> registered = client.register(
                amountRub, description, reference, null, null, sdRef, true, true,
                payerContact(payerUserId));
        if (registered.isEmpty()) {
            log.warn("Paygine Debit Register failed deal {}: {}", dealId, client.lastError());
            failReason(client.lastError());
            return Optional.empty();
        }
        String orderId = registered.get().orderId();
        persistEscrowOrderId(dealId, orderId, sdRef);
        Optional<PaygineKubyshkaClient.PayInChargeResult> charged = client.debitWithSavedCard(
                orderId, sdRef, null, charge.token(), charge.testPan(), charge.parentOrderId(),
                registered.get().apiBase(), registered.get().signKind(), cofInd);
        log.info("Paygine booking Debit deal {} order {} cof_ind={} paid={} redirect={} code={}",
                dealId, orderId, cofInd, charged.map(PaygineKubyshkaClient.PayInChargeResult::paid).orElse(false),
                charged.map(PaygineKubyshkaClient.PayInChargeResult::redirectUrl).orElse(null),
                client.lastErrorCode());
        if (charged.isPresent() && charged.get().paid()) {
            log.info("Paygine createHold Debit authorized (action=pay) deal {} order {} last4={}",
                    dealId, orderId, charge.last4());
            return Optional.of(new HoldResult(orderId, null, "authorized", sdRef));
        }
        boolean bankRedirect = charged.isPresent()
                && charged.get().redirectUrl() != null
                && !charged.get().redirectUrl().isBlank();
        String tok = charge.token();
        boolean needsAcs = tok != null && !tok.isBlank() && client.lastResponseNeedsBoundCardAcs();
        // Тихий Register без url: после 3DS у банка нет кнопки «вернуться на сайт».
        // Новый заказ уже с url/failurl, страница — SDPayInDebit с token (не пустая pan/cvc-форма).
        if (bankRedirect || needsAcs) {
            Optional<HoldResult> withReturn = openBoundCardBrowserHold(
                    dealId, payerUserId, amountRub, description, sdRef, charge, reference, returnUrl, failUrl);
            if (withReturn.isPresent()) {
                return withReturn;
            }
        }
        if (bankRedirect) {
            log.info("Paygine createHold Debit ACS redirect deal {} order {} last4={}",
                    dealId, orderId, charge.last4());
            return Optional.of(new HoldResult(orderId, charged.get().redirectUrl().trim(), "pending", sdRef));
        }
        if (needsAcs) {
            String acsPage = client.debitBoundCardPageUrl(
                    orderId, tok, registered.get().apiBase(), registered.get().signKind());
            if (acsPage != null && !acsPage.isBlank()) {
                log.info("Paygine createHold Debit needs 3DS deal {} order {} last4={}",
                        dealId, orderId, charge.last4());
                return Optional.of(new HoldResult(orderId, acsPage, "pending", sdRef));
            }
        }
        log.warn("Paygine saved-card Debit attempt failed deal {} order {} last4={} code={} err={}",
                dealId, orderId, charge.last4(), client.lastErrorCode(), client.lastError());
        return Optional.empty();
    }

    /**
     * 3DS по привязанной карте с возвратом в приложение.
     * Тихий Register остаётся без url (иначе шлюз не списывает). Этот заказ — только для браузера.
     */
    private Optional<HoldResult> openBoundCardBrowserHold(UUID dealId, UUID payerUserId, BigDecimal amountRub,
                                                          String description, String sdRef,
                                                          CardPaymentsService.SavedPaygineCharge charge,
                                                          String reference, String returnUrl, String failUrl) {
        String tok = charge == null ? null : charge.token();
        if (returnUrl == null || returnUrl.isBlank() || tok == null || tok.isBlank()) {
            return Optional.empty();
        }
        String fail = failUrl == null || failUrl.isBlank() ? returnUrl : failUrl;
        String ref = (reference == null || reference.isBlank() ? dealId.toString() : reference) + "b";
        Optional<PaygineKubyshkaClient.RegisteredOrder> registered = client.register(
                amountRub, description, ref, returnUrl, fail, sdRef, true, false,
                payerContact(payerUserId));
        if (registered.isEmpty()) {
            log.warn("Paygine 3DS return Register failed deal {}: {}", dealId, client.lastError());
            return Optional.empty();
        }
        String orderId = registered.get().orderId();
        persistEscrowOrderId(dealId, orderId, sdRef);
        String acsPage = client.debitBoundCardPageUrl(
                orderId, tok, registered.get().apiBase(), registered.get().signKind());
        if (acsPage == null || acsPage.isBlank()) {
            return Optional.empty();
        }
        log.info("Paygine 3DS with return url deal {} order {} last4={}", dealId, orderId, charge.last4());
        return Optional.of(new HoldResult(orderId, acsPage, "pending", sdRef));
    }

    private void persistEscrowOrderId(UUID dealId, String orderId, String sdRef) {
        if (dealId == null || orderId == null || orderId.isBlank()) {
            return;
        }
        dealEscrowRepository.findByDealId(dealId).ifPresent(e -> {
            e.setExternalPaymentId(orderId);
            if (e.getExternalDealId() == null || e.getExternalDealId().isBlank()) {
                e.setExternalDealId(sdRef);
            }
            dealEscrowRepository.save(e);
        });
    }

    /**
     * Дожим холда периода (SDComplete) перед выплатой арендодателю.
     * Для СБП / уже COMPLETED в B2P — no-op.
     * Чинит ложный {@code held} после webhook AUTHORIZE без Complete (деньги ещё не в Кубышке).
     */
    public boolean completeAuthorizedHold(UUID dealId) {
        synchronized (lockFor(dealId)) {
            DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
            if (escrow == null) {
                return true;
            }
            String local = escrow.getStatus() == null ? "" : escrow.getStatus().trim().toLowerCase(java.util.Locale.ROOT);
            if (!"authorized".equals(local) && !"held".equals(local) && !"pending_payment".equals(local)) {
                return true;
            }
            if (isStubMode()) {
                escrow.setStatus("held");
                escrow.setHeldAt(Instant.now());
                dealEscrowRepository.save(escrow);
                return true;
            }
            String orderId = escrow.getExternalPaymentId();
            String sdRef = sdRefOf(escrow, dealId);
            if (orderId == null || orderId.isBlank()) {
                failReason("Нет order id для SDComplete");
                return false;
            }
            // QA sim*-холд (в т.ч. sim16134969): Complete не вызываем — иначе 132/109.
            if (isSimulatedOrderId(orderId)) {
                if ("held".equals(local)) {
                    return true;
                }
                log.warn("Paygine TEST skip SDComplete deal {} order {} (sim hold; materialize on arrival)",
                        dealId, orderId);
                failReason("simulated_hold_needs_payin");
                return false;
            }
            Optional<PaygineKubyshkaClient.OrderInfo> before = client.fetchOrder(orderId);
            String beforeSt = before.map(PaygineKubyshkaClient.OrderInfo::state).orElse("");
            String beforeUp = beforeSt == null ? "" : beforeSt.trim().toUpperCase(java.util.Locale.ROOT);
            boolean alreadyCompleted = beforeUp.contains("COMPLETED") || "P2P_COMPLETED".equals(beforeUp);
            boolean stillAuthorized = beforeUp.contains("AUTHORIZ");
            // Ложный held / pending без AUTHORIZED в B2P — Complete не нужен.
            if ("held".equals(local) && !stillAuthorized) {
                return true;
            }
            if (alreadyCompleted) {
                if (!"held".equals(local)) {
                    escrow.setStatus("held");
                    if (escrow.getHeldAt() == null) {
                        escrow.setHeldAt(Instant.now());
                    }
                    dealEscrowRepository.save(escrow);
                }
                return true;
            }
            if (!stillAuthorized && !"authorized".equals(local)) {
                return true;
            }
            Optional<String> op = client.complete(orderId, sdRef, escrow.getAmountRub());
            if (op.isEmpty()) {
                Optional<PaygineKubyshkaClient.OrderInfo> live = client.fetchOrder(orderId);
                String st = live.map(PaygineKubyshkaClient.OrderInfo::state).orElse("");
                String stUp = st == null ? "" : st.trim().toUpperCase(java.util.Locale.ROOT);
                alreadyCompleted = stUp.contains("COMPLETED") || "P2P_COMPLETED".equals(stUp);
                if (alreadyCompleted) {
                    log.info("Paygine SDComplete skip deal {} order {} already state={}",
                            dealId, orderId, st);
                    escrow.setStatus("held");
                    if (escrow.getHeldAt() == null) {
                        escrow.setHeldAt(Instant.now());
                    }
                    dealEscrowRepository.save(escrow);
                    return true;
                }
                // Старые сделки: HOLD_SIMULATE оставил живой REGISTERED id без Debit → 132.
                if (properties.paygineTestCardHoldSimulateAllowed()) {
                    boolean noDebit = stUp.isBlank() || "REGISTERED".equals(stUp) || "EXPIRED".equals(stUp)
                            || "132".equals(client.lastErrorCode());
                    if (noDebit) {
                        log.warn("Paygine TEST skip SDComplete deal {} order {} state={} code={} (Register-only sim hold)",
                                dealId, orderId, st, client.lastErrorCode());
                        failReason("simulated_hold_needs_payin");
                        return false;
                    }
                }
                failReason(client.lastError());
                return false;
            }
            escrow.setStatus("held");
            if (escrow.getHeldAt() == null) {
                escrow.setHeldAt(Instant.now());
            }
            dealEscrowRepository.save(escrow);
            log.info("Paygine SDComplete deal {} order {} → held (was local={})", dealId, orderId, local);
            return true;
        }
    }

    /** Отмена авторизации (Debit без Complete): SDReverse. */
    public boolean releaseAuthorizedHold(UUID dealId) {
        synchronized (lockFor(dealId)) {
            DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
            if (escrow == null || !"authorized".equalsIgnoreCase(escrow.getStatus())) {
                return true;
            }
            if (isStubMode()) {
                escrow.setStatus("refunded");
                escrow.setRefundedAt(Instant.now());
                dealEscrowRepository.save(escrow);
                return true;
            }
            String orderId = escrow.getExternalPaymentId();
            String sdRef = sdRefOf(escrow, dealId);
            // Если в Кубышке уже лежат деньги (arrival PayIn) — нельзя fake-release на тесте.
            Optional<BigDecimal> piggy = piggyBalanceRub(dealId);
            if (piggy.isPresent() && piggy.get().compareTo(BigDecimal.ZERO) > 0) {
                log.warn("Paygine release authorized refused: piggy still has {} on deal {}",
                        piggy.get(), dealId);
                failReason("В Кубышке ещё есть деньги — нужен реальный возврат (SDReverse/PayOut), не снятие sim-холда");
                return false;
            }
            Optional<String> op = client.reverse(orderId, sdRef, escrow.getAmountRub(),
                    uniqueKey(dealId, "rel"), payerContactForDeal(dealId));
            if (op.isEmpty()) {
                if (properties.paygineTestCardHoldSimulateAllowed()
                        && (orderId == null || orderId.regionMatches(true, 0, "sim", 0, 3))) {
                    log.warn("Paygine TEST simulate release authorized deal {} (err={})",
                            dealId, client.lastError());
                    escrow.setStatus("refunded");
                    escrow.setRefundedAt(Instant.now());
                    escrow.setRefundedGrossRub(nz(escrow.getAmountRub()));
                    dealEscrowRepository.save(escrow);
                    return true;
                }
                log.warn("Paygine release authorized failed deal {}: {}", dealId, client.lastError());
                failReason(client.lastError());
                return false;
            }
            escrow.setStatus("refunded");
            escrow.setRefundedAt(Instant.now());
            escrow.setRefundedGrossRub(nz(escrow.getAmountRub()));
            dealEscrowRepository.save(escrow);
            log.info("Paygine released authorized hold deal {} order {}", dealId, orderId);
            return true;
        }
    }

    @Override
    public Optional<SettlementResult> captureAndSettle(UUID dealId, UUID beneficiaryUserId,
                                                       BigDecimal grossRub, BigDecimal commissionRub,
                                                       String description) {
        return captureAndSettle(dealId, beneficiaryUserId, grossRub, commissionRub, description, "out");
    }

    public Optional<SettlementResult> captureAndSettle(UUID dealId, UUID beneficiaryUserId,
                                                       BigDecimal grossRub, BigDecimal commissionRub,
                                                       String description, String uniqueKind) {
        return captureAndSettle(dealId, beneficiaryUserId, grossRub, commissionRub, description, uniqueKind, false);
    }

    public Optional<SettlementResult> captureAndSettle(UUID dealId, UUID beneficiaryUserId,
                                                       BigDecimal grossRub, BigDecimal commissionRub,
                                                       String description, String uniqueKind, boolean urgent) {
        synchronized (lockFor(dealId)) {
            return captureAndSettleLocked(dealId, beneficiaryUserId, grossRub, commissionRub,
                    description, uniqueKind, urgent);
        }
    }

    /** Общий lock сделки: settleHeldEscrow + captureAndSettle без гонки между потоками. */
    public Object dealLock(UUID dealId) {
        return lockFor(dealId);
    }

    private Object lockFor(UUID dealId) {
        UUID key = dealId != null ? dealId : UUID.fromString("00000000-0000-0000-0000-000000000000");
        return dealLocks.computeIfAbsent(key, k -> new Object());
    }

    private Optional<SettlementResult> captureAndSettleLocked(UUID dealId, UUID beneficiaryUserId,
                                                              BigDecimal grossRub, BigDecimal commissionRub,
                                                              String description, String uniqueKind,
                                                              boolean urgentOverride) {
        clearFailReason();
        if (isStubMode()) {
            return Optional.of(new SettlementResult("paygine-stub-settle-" + dealId, "succeeded"));
        }
        if (!isConfigured()) {
            failReason("Paygine не настроен");
            return Optional.empty();
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null) {
            log.warn("Paygine settle: no escrow deal {}", dealId);
            failReason("Нет эскроу по сделке для выплаты из Кубышки");
            return Optional.empty();
        }
        String kind = sanitizeKind(uniqueKind);
        String doneKey = uniqueKey(dealId, kind);
        String splitKey = dealId + "|" + kind;
        // Перечитываем под lock: другой поток мог уже записать id и отпустить synchronized.
        escrow = dealEscrowRepository.findByDealId(dealId).orElse(escrow);
        if ((doneKey != null && doneKey.equals(escrow.getExternalSettlementId()))
                || completedSplitKeys.containsKey(splitKey)) {
            log.info("Paygine split already recorded deal {} kind={}", dealId, kind);
            completedSplitKeys.put(splitKey, Boolean.TRUE);
            return Optional.of(new SettlementResult(doneKey != null ? doneKey : uniqueKey(dealId, kind), "succeeded"));
        }
        Instant backoff = splitBackoffUntil.get(dealId);
        Deal dealForBackoff = dealRepository.findById(dealId).orElse(null);
        boolean urgent = urgentOverride
                || "p0".equals(kind)
                || "del".equals(kind)
                || (dealForBackoff != null && (
                "completed".equals(dealForBackoff.getStatus())
                        || dealForBackoff.getCompletedAt() != null
                        || "cancelled".equals(dealForBackoff.getStatus())
                        || "return_requested".equals(dealForBackoff.getStatus())
                        || "active".equals(dealForBackoff.getStatus())));
        if (!urgent && backoff != null && Instant.now().isBefore(backoff)) {
            log.warn("Paygine split backoff deal {} until {}", dealId, backoff);
            failReason("Повтор выплаты отложен до " + backoff);
            return Optional.empty();
        }
        if (urgent) {
            splitBackoffUntil.remove(dealId);
        }
        String sdRef = sdRefOf(escrow, dealId);
        BigDecimal gross = nz(grossRub);
        BigDecimal fee = nz(commissionRub).min(gross);
        BigDecimal net = gross.subtract(fee).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        boolean ok = true;
        if (net.compareTo(BigDecimal.ZERO) > 0) {
            ok = payoutToBeneficiary(sdRef, net, beneficiaryUserId, uniqueKey(dealId, kind),
                    description != null ? description : "NADOO landlord");
            if (!ok) {
                log.warn("Paygine SDPayOut failed deal {} kind {} net {} — no merchant SDPurchase fallback",
                        dealId, kind, net);
                if (lastFailReason == null || lastFailReason.isBlank()) {
                    failReason(client.lastError());
                }
            }
        }
        if (ok) {
            // Два чека: арендатору — guest (+ hold только если ещё не списан отдельным hfee),
            // арендодателю — host с его выплаты. Залог в SDPurchase не входит.
            boolean firstSplit = "p0".equals(kind) || "out".equals(kind);
            BigDecimal tenantFees = BigDecimal.ZERO;
            if (firstSplit && dealForBackoff != null) {
                tenantFees = nz(dealForBackoff.getGuestFeeRub());
                String holdSt = dealForBackoff.getDepositHoldFeeStatus();
                if (holdSt == null || holdSt.isBlank()
                        || !"succeeded".equalsIgnoreCase(holdSt.trim())) {
                    tenantFees = tenantFees.add(nz(dealForBackoff.getHoldFeeRub()));
                }
                tenantFees = tenantFees.setScale(2, RoundingMode.HALF_UP);
            }
            BigDecimal hostFees = fee.setScale(2, RoundingMode.HALF_UP);
            // Пауза после PayOut и между guest/host: на 9778 два SDPurchase+fiscal подряд
            // (часто сразу после hold-fee на тот же email) Taxcom помечает чек ошибкой,
            // хотя Purchase APPROVED — у e3088e71 20/40 так, 10,69 через ~45с ок.
            pauseBetweenFeePurchases();
            if (tenantFees.compareTo(BigDecimal.ZERO) > 0) {
                purchaseFeePart(sdRef, dealId, guestFeeKindOf(kind), tenantFees,
                        payerContact(dealForBackoff), PaygineKubyshkaClient.FISCAL_SERVICE_FEE_TEXT);
            }
            if (hostFees.compareTo(BigDecimal.ZERO) > 0) {
                if (tenantFees.compareTo(BigDecimal.ZERO) > 0) {
                    pauseBetweenFeePurchases();
                }
                purchaseFeePart(sdRef, dealId, hostFeeKindOf(kind), hostFees,
                        landlordContact(dealForBackoff), PaygineKubyshkaClient.FISCAL_SERVICE_FEE_TEXT);
            }
        }
        if (!ok) {
            // Короткий backoff: повтор через 5 с (цель ≤10 с после актов).
            splitBackoffUntil.put(dealId, Instant.now().plusSeconds(5));
            return Optional.empty();
        }
        splitBackoffUntil.remove(dealId);
        String settledId = doneKey != null ? doneKey : uniqueKey(dealId, kind);
        // Критично: зафиксировать id ДО отпуска lock, иначе второй поток снова сделает SDPayOut.
        completedSplitKeys.put(splitKey, Boolean.TRUE);
        escrow.setExternalSettlementId(settledId);
        dealEscrowRepository.saveAndFlush(escrow);
        log.info("Paygine split ok deal {} kind {} net {} platformFee {}", dealId, kind, net, fee);
        return Optional.of(new SettlementResult(settledId, "succeeded"));
    }

    /**
     * Результат пополнения Кубышки с привязанной карты.
     * {@code paid=true} — деньги уже в sd_ref; иначе браузерный auto-post / redirect на ACS.
     */
    public record PiggyChargeResult(boolean paid, String orderId, String confirmationUrl,
                                    String autoPostAction, Map<String, String> autoPostFields) {
        public boolean needsBrowser() {
            return !paid && ((autoPostAction != null && !autoPostAction.isBlank()
                    && autoPostFields != null && !autoPostFields.isEmpty())
                    || (confirmationUrl != null && !confirmationUrl.isBlank()));
        }
    }

    /**
     * Пополнение Кубышки с привязанной карты (залог / продление).
     * Anna 23.11 etalon: Register → SDPayInDebit(token, action=pay) → SDComplete → COMPLETED.
     * Reverse потом работает на этом же заказе (не на одностадийном SDPayIn / SBPTestCase).
     */
    public boolean chargeSavedCardToPiggy(UUID dealId, UUID payerUserId, BigDecimal amountRub, String referenceSuffix) {
        Optional<PiggyChargeResult> r = chargeSavedCardToPiggyDetailed(
                dealId, payerUserId, amountRub, referenceSuffix, null, null);
        return r.isPresent() && r.get().paid();
    }

    /**
     * Пополнение Кубышки по СБП (письмо Paygine: Register → SDPayInSBP / QRLink).
     * На тесте после Register — {@code SBPTestCase} (как у Anna для стенда); иначе нужен QR в браузере.
     */
    public boolean chargeSbpToPiggy(UUID dealId, UUID payerUserId, BigDecimal amountRub, String referenceSuffix) {
        Optional<PiggyChargeResult> r = chargeSbpToPiggyDetailed(dealId, payerUserId, amountRub, referenceSuffix);
        return r.isPresent() && r.get().paid();
    }

    public Optional<PiggyChargeResult> chargeSbpToPiggyDetailed(UUID dealId, UUID payerUserId,
                                                               BigDecimal amountRub, String referenceSuffix) {
        clearFailReason();
        if (!isConfigured() || dealId == null || amountRub == null
                || amountRub.compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.empty();
        }
        String sdRef = dealId.toString();
        String suffix = "t" + (referenceSuffix == null || referenceSuffix.isBlank() ? "s" : referenceSuffix);
        String reference = dealId + "-" + suffix + "-" + Long.toHexString(System.currentTimeMillis());
        Optional<PaygineKubyshkaClient.RegisteredOrder> order = client.register(
                amountRub, "NADOO SBP", reference, null, null, sdRef, true, false,
                payerContact(payerUserId));
        if (order.isEmpty()) {
            failReason(client.lastError());
            return Optional.empty();
        }
        String orderId = order.get().orderId();
        // Тест: Register → SDPayInSBP → SBPTestCase без QR в браузере.
        if (properties.paygineSbpSimulateAllowed()) {
            int caseId = properties.paygineSbpTestCaseId();
            boolean simulated = client.runSbpTestCase(orderId, caseId, sdRef, true);
            if (simulated || client.orderLooksPaid(orderId)) {
                log.info("Paygine SBP top-up auto-SBPTestCase ok deal {} order {} case={}",
                        dealId, orderId, caseId);
                return Optional.of(new PiggyChargeResult(true, orderId, null, null, null));
            }
            failReason(client.lastError() != null && !client.lastError().isBlank()
                    ? client.lastError()
                    : "Тестовая имитация СБП (top-up) не прошла");
            return Optional.empty();
        }
        PaygineKubyshkaClient.SbpPayInLink link = client.resolveSbpPayInLink(
                orderId, sdRef, order.get().apiBase(), order.get().signKind());
        String url = link.bestOpenUrl();
        if (url == null || url.isBlank()) {
            failReason(client.lastError() != null && !client.lastError().isBlank()
                    ? client.lastError()
                    : "Не удалось открыть оплату СБП");
            return Optional.empty();
        }
        log.info("Paygine SBP top-up needs QR deal {} order {} via {}",
                dealId, orderId, link.hasQr() ? "QRLink" : "SDPayInSBP");
        return Optional.of(new PiggyChargeResult(false, orderId, url, null, null));
    }

    /**
     * Повтор по уже зарегистрированному order залога: Debit → Complete (Anna).
     * Браузерную форму pan/cvc не открываем (bound-card rule).
     */
    public Optional<PiggyChargeResult> buildBrowserPayInForExistingOrder(
            UUID dealId, UUID payerUserId, String orderId) {
        clearFailReason();
        if (!isConfigured() || dealId == null || payerUserId == null
                || orderId == null || orderId.isBlank()) {
            return Optional.empty();
        }
        Optional<CardPaymentsService.SavedPaygineCharge> savedOpt =
                cardPaymentsService.resolvePaygineChargeCard(payerUserId);
        if (savedOpt.isEmpty() || !savedOpt.get().canCharge()) {
            failReason("Нет привязанной карты арендатора для доплаты в Кубышку");
            return Optional.empty();
        }
        CardPaymentsService.SavedPaygineCharge saved = savedOpt.get();
        String sdRef = dealId.toString();
        Optional<BigDecimal> amount = dealEscrowRepository.findByDealId(dealId)
                .map(e -> e.getDepositRub() != null ? e.getDepositRub() : e.getAmountRub());
        if (finishAnnaDebitComplete(orderId, sdRef, amount.orElse(null), saved, client.baseUrlPublic(), "sha256")) {
            log.info("Paygine resume Debit→Complete paid deal {} order {}", dealId, orderId);
            return Optional.of(new PiggyChargeResult(true, orderId, null, null, null));
        }
        failReason(client.lastError() != null && !client.lastError().isBlank()
                ? client.lastError()
                : "Не удалось тихо списать залог с привязанной карты. Проверьте карту и туннель.");
        return Optional.empty();
    }

    public Optional<PiggyChargeResult> chargeSavedCardToPiggyDetailed(
            UUID dealId, UUID payerUserId, BigDecimal amountRub, String referenceSuffix,
            String returnUrl, String failUrl) {
        return chargeSavedCardToPiggyDetailed(dealId, payerUserId, amountRub, referenceSuffix,
                returnUrl, failUrl, null);
    }

    public Optional<PiggyChargeResult> chargeSavedCardToPiggyDetailed(
            UUID dealId, UUID payerUserId, BigDecimal amountRub, String referenceSuffix,
            String returnUrl, String failUrl, java.util.function.Consumer<String> onOrderRegistered) {
        clearFailReason();
        if (!isConfigured() || dealId == null || payerUserId == null
                || amountRub == null || amountRub.compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.empty();
        }
        Optional<CardPaymentsService.SavedPaygineCharge> savedOpt =
                cardPaymentsService.resolvePaygineChargeCard(payerUserId);
        if (savedOpt.isEmpty() || !savedOpt.get().canCharge()) {
            log.warn("Paygine top-up: no saved card deal {}", dealId);
            failReason("Нет привязанной карты арендатора для доплаты в Кубышку");
            return Optional.empty();
        }
        // Anna 23.11: Register → SDPayInDebit(token) → SDComplete. Не SDPayIn / не SBPTestCase.
        // Только привязанная карта из ЛК (token/parent), без synthetic PAN.
        CardPaymentsService.SavedPaygineCharge raw = savedOpt.get();
        String sdRef = dealId.toString();
        String suffix = "t" + (referenceSuffix == null || referenceSuffix.isBlank() ? "r" : referenceSuffix);
        String reference = dealId + "-" + suffix + "-" + Long.toHexString(System.currentTimeMillis());
        String regDesc = (referenceSuffix != null && referenceSuffix.matches("(?i)p\\d.*"))
                ? "NADOO renewal" : "NADOO deposit";
        Optional<PaygineKubyshkaClient.RegisteredOrder> order = client.register(
                amountRub, regDesc, reference, null, null, sdRef, true, true,
                payerContact(payerUserId));
        if (order.isEmpty()) {
            failReason(client.lastError());
            return Optional.empty();
        }
        String orderId = order.get().orderId();
        // Сразу фиксируем pending (короткая TX снаружи) — потом Debit; иначе при обрыве HTTP нет order id.
        if (onOrderRegistered != null) {
            try {
                onOrderRegistered.accept(orderId);
            } catch (RuntimeException ex) {
                log.warn("Paygine top-up onOrderRegistered failed deal {} order {}: {}",
                        dealId, orderId, ex.getMessage());
            }
        }
        log.info("Paygine top-up Debit→Complete start deal {} order {} last4={} amount {}",
                dealId, orderId, raw.last4(), amountRub);
        CardPaymentsService.SavedPaygineCharge charge = raw;
        // Anna 11.12.2026: cof_ind=MITR не передаём.
        if (finishAnnaDebitComplete(orderId, sdRef, amountRub, charge,
                order.get().apiBase(), order.get().signKind(), null)) {
            log.info("Paygine top-up Debit→Complete deal {} last4={} amount {} order {}",
                    dealId, charge.last4(), amountRub, orderId);
            return Optional.of(new PiggyChargeResult(true, orderId, null, null, null));
        }
        // Протухший token / сорванный Notify: на старом order уже REJECTED «Order expired».
        // Remint token + новый Register, не долбим мёртвый order.
        String failCode = client.lastErrorCode() != null ? client.lastErrorCode() : "";
        if ("html".equals(failCode) || "debit".equals(failCode) || isBrowserPayPageErr()) {
            Optional<CardPaymentsService.SavedPaygineCharge> reminted =
                    cardPaymentsService.remintPaygineChargeCard(payerUserId);
            if (reminted.isPresent() && reminted.get().canCharge()) {
                charge = reminted.get();
                client.resetTunnelCooldown();
                String retryRef = dealId + "-" + suffix + "r-" + Long.toHexString(System.currentTimeMillis());
                Optional<PaygineKubyshkaClient.RegisteredOrder> retryOrder = client.register(
                        amountRub, regDesc, retryRef, null, null, sdRef, true, true,
                        payerContact(payerUserId));
                if (retryOrder.isPresent()) {
                    String retryId = retryOrder.get().orderId();
                    if (onOrderRegistered != null) {
                        try {
                            onOrderRegistered.accept(retryId);
                        } catch (RuntimeException ex) {
                            log.warn("Paygine top-up retry onOrderRegistered failed deal {} order {}: {}",
                                    dealId, retryId, ex.getMessage());
                        }
                    }
                    log.warn("Paygine top-up retry after remint deal {} oldOrder={} newOrder={} last4={}",
                            dealId, orderId, retryId, charge.last4());
                    if (finishAnnaDebitComplete(retryId, sdRef, amountRub, charge,
                            retryOrder.get().apiBase(), retryOrder.get().signKind())) {
                        log.info("Paygine top-up Debit→Complete after remint deal {} last4={} order {}",
                                dealId, charge.last4(), retryId);
                        return Optional.of(new PiggyChargeResult(true, retryId, null, null, null));
                    }
                    orderId = retryId;
                }
            }
        }
        // Ещё одна волна: ACS мог дожать после нашего read-timeout.
        client.resetTunnelCooldown();
        if (client.orderLooksPaid(orderId)
                && finishAnnaDebitComplete(orderId, sdRef, amountRub, charge,
                order.get().apiBase(), order.get().signKind())) {
            log.info("Paygine top-up Debit→Complete late OK deal {} last4={} order {}",
                    dealId, charge.last4(), orderId);
            return Optional.of(new PiggyChargeResult(true, orderId, null, null, null));
        }
        if (client.looksLikeInsufficientFunds()) {
            log.warn("Paygine top-up insufficient funds deal {} last4={} err={}",
                    dealId, charge.last4(), client.lastError());
            failReason("insufficient_funds");
            return Optional.empty();
        }
        // Залог: если банк просит 3DS, открываем Debit с token и возвратом в бронь.
        // Пустую pan/cvc-форму не отдаём. Продление остаётся тихим.
        if (referenceSuffix != null && "dep".equalsIgnoreCase(referenceSuffix.trim())
                && returnUrl != null && !returnUrl.isBlank()
                && charge.token() != null && !charge.token().isBlank()
                && client.lastResponseNeedsBoundCardAcs()) {
            String browserRef = dealId + "-depacs-" + Long.toHexString(System.currentTimeMillis());
            Optional<PaygineKubyshkaClient.RegisteredOrder> browser = client.register(
                    amountRub, regDesc, browserRef, returnUrl, failUrl, sdRef, true, false,
                    payerContact(payerUserId));
            if (browser.isPresent()) {
                String browserId = browser.get().orderId();
                if (onOrderRegistered != null) {
                    try {
                        onOrderRegistered.accept(browserId);
                    } catch (RuntimeException ex) {
                        log.warn("Paygine deposit ACS onOrderRegistered failed deal {} order {}: {}",
                                dealId, browserId, ex.getMessage());
                    }
                }
                String acs = client.debitBoundCardPageUrl(
                        browserId, charge.token(), browser.get().apiBase(), browser.get().signKind());
                if (acs != null && !acs.isBlank()) {
                    log.info("Paygine deposit 3DS with return url deal {} order {} last4={}",
                            dealId, browserId, charge.last4());
                    return Optional.of(new PiggyChargeResult(false, browserId, acs, null, null));
                }
            }
        }
        // Без SBPTestCase: залог = отдельный order + Debit→Complete (Anna). Не QR / не test-case.
        log.warn("Paygine top-up Debit→Complete failed deal {} last4={} err={} (no browser / no SBPTestCase)",
                dealId, charge.last4(), client.lastError());
        failReason(client.lastError() != null && !client.lastError().isBlank()
                ? client.lastError()
                : "Не удалось тихо списать залог с привязанной карты. Повторите через минуту.");
        return Optional.empty();
    }

    private boolean isBrowserPayPageErr() {
        String err = client.lastError();
        if (err == null) {
            return false;
        }
        String low = err.toLowerCase(java.util.Locale.ROOT);
        return low.contains("страница оплаты") || low.contains("html");
    }

    /**
     * Anna: SDPayInDebit(token, action=pay) → AUTHORIZED → SDComplete → COMPLETED в Кубышке.
     * AUTHORIZED без Complete — ещё не залог в piggy (orderLooksPaid=true, но денег нет).
     */
    private boolean finishAnnaDebitComplete(
            String orderId, String sdRef, BigDecimal amountRub,
            CardPaymentsService.SavedPaygineCharge saved, String apiBase, String signKind) {
        return finishAnnaDebitComplete(orderId, sdRef, amountRub, saved, apiBase, signKind, null);
    }

    private boolean finishAnnaDebitComplete(
            String orderId, String sdRef, BigDecimal amountRub,
            CardPaymentsService.SavedPaygineCharge saved, String apiBase, String signKind, String cofInd) {
        Optional<PaygineKubyshkaClient.OrderInfo> live = client.fetchOrder(orderId);
        String state = live.map(PaygineKubyshkaClient.OrderInfo::state).orElse("");
        String st = state == null ? "" : state.trim().toUpperCase(java.util.Locale.ROOT);
        if ("COMPLETED".equals(st) || "P2P_COMPLETED".equals(st) || "APPROVED".equals(st)) {
            return true;
        }
        if (!"AUTHORIZED".equals(st)) {
            Optional<PaygineKubyshkaClient.PayInChargeResult> debit = client.debitWithSavedCard(
                    orderId, sdRef, null, saved.token(), saved.testPan(), saved.parentOrderId(),
                    apiBase, signKind, cofInd);
            live = client.fetchOrder(orderId);
            st = live.map(o -> o.state() == null ? "" : o.state().trim().toUpperCase(java.util.Locale.ROOT))
                    .orElse("");
            if (debit.isPresent() && debit.get().paid() && st.isBlank()) {
                st = "AUTHORIZED";
            }
            if ("COMPLETED".equals(st) || "P2P_COMPLETED".equals(st) || "APPROVED".equals(st)) {
                return true;
            }
            if (!"AUTHORIZED".equals(st) && (debit.isEmpty() || !debit.get().paid())) {
                return false;
            }
            if (!"AUTHORIZED".equals(st)) {
                return false;
            }
        }
        Optional<String> done = client.complete(orderId, sdRef, amountRub);
        if (done.isPresent()) {
            return true;
        }
        live = client.fetchOrder(orderId);
        st = live.map(o -> o.state() == null ? "" : o.state().trim().toUpperCase(java.util.Locale.ROOT))
                .orElse("");
        return "COMPLETED".equals(st) || "P2P_COMPLETED".equals(st) || "APPROVED".equals(st);
    }

    private static String sanitizeKind(String uniqueKind) {
        String k = uniqueKind == null ? "" : uniqueKind.replaceAll("[^0-9A-Za-z]", "");
        if (k.isBlank()) {
            return "out";
        }
        return k.length() <= 8 ? k : k.substring(0, 8);
    }

    private static String feeKindOf(String payoutKind) {
        if (payoutKind != null && payoutKind.length() >= 2 && payoutKind.charAt(0) == 'p') {
            return "f" + payoutKind.substring(1);
        }
        return "fee";
    }

    /** unique_key чека guest/hold (арендатор). */
    private static String guestFeeKindOf(String payoutKind) {
        if (payoutKind != null && payoutKind.length() >= 2 && payoutKind.charAt(0) == 'p') {
            return "g" + payoutKind.substring(1);
        }
        if ("del".equals(payoutKind)) {
            return "gdel";
        }
        return "gfee";
    }

    /** unique_key чека host (арендодатель). */
    private static String hostFeeKindOf(String payoutKind) {
        if (payoutKind != null && payoutKind.length() >= 2 && payoutKind.charAt(0) == 'p') {
            return "h" + payoutKind.substring(1);
        }
        if ("del".equals(payoutKind)) {
            return "hdel";
        }
        return "hfee";
    }

    private static void pauseBetweenFeePurchases() {
        try {
            Thread.sleep(4_000L);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Один SDPurchase на долю комиссии с контактом стороны сделки.
     * Ошибка чека не откатывает уже ушедшую аренду (как раньше).
     */
    private boolean purchaseFeePart(String sdRef, UUID dealId, String feeKind, BigDecimal amount,
                                    String customerContact, String fiscalItemText) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        String primaryUk = uniqueKey(dealId, feeKind);
        if (primaryUk != null && completedFeeKeys.containsKey(primaryUk)) {
            log.info("Paygine SDPurchase skip duplicate fee deal {} kind {}", dealId, feeKind);
            return true;
        }
        boolean feeOk = client.purchaseFromPiggy(
                sdRef, amount, primaryUk, customerContact, fiscalItemText).isPresent();
        if (!feeOk) {
            String err = client.lastError() != null ? client.lastError().toLowerCase() : "";
            String code = client.lastErrorCode() != null ? client.lastErrorCode() : "";
            // Уже оплаченный Register (reuse APPROVED) — не открывать новый order через *r.
            if (err.contains("incorrect order state") || "133".equals(code)) {
                log.warn("Paygine SDPurchase treat as done (order state) deal {} kind {} err={}",
                        dealId, feeKind, client.lastError());
                feeOk = true;
            } else if (err.contains("tunnel") || err.contains("недоступен") || "connect".equals(code)) {
                String retryKind = feeKind.length() < 8 ? feeKind + "r" : "fee";
                String retryUk = uniqueKey(dealId, retryKind);
                if (retryUk != null && completedFeeKeys.containsKey(retryUk)) {
                    feeOk = true;
                } else {
                    log.warn("Paygine SDPurchase fee retry new key deal {} kind {} amount {} item={}",
                            dealId, retryKind, amount, fiscalItemText);
                    feeOk = client.purchaseFromPiggy(
                            sdRef, amount, retryUk, customerContact, fiscalItemText).isPresent();
                    if (feeOk && retryUk != null) {
                        completedFeeKeys.put(retryUk, Boolean.TRUE);
                    }
                }
            }
        }
        if (!feeOk) {
            log.warn("Paygine SDPurchase {} failed deal {} amount {} lastError={} — rent already sent",
                    fiscalItemText, dealId, amount, client.lastError());
        } else {
            if (primaryUk != null) {
                completedFeeKeys.put(primaryUk, Boolean.TRUE);
            }
            log.info("Paygine SDPurchase {} ok deal {} amount {}", fiscalItemText, dealId, amount);
        }
        return feeOk;
    }

    @Override
    public Optional<RefundResult> refund(UUID dealId, BigDecimal amountRub, String reason) {
        return refund(dealId, amountRub, reason, uniqueKey(dealId, "rfc"));
    }

    public Optional<RefundResult> refund(UUID dealId, BigDecimal amountRub, String reason, String uniqueKey) {
        return refund(dealId, amountRub, reason, uniqueKey, null);
    }

    /** rail: card — только карта, sbp — только СБП, null — как при обычном возврате. */
    public Optional<RefundResult> refund(UUID dealId, BigDecimal amountRub, String reason, String uniqueKey, String rail) {
        synchronized (lockFor(dealId)) {
            return refundLocked(dealId, amountRub, reason, uniqueKey, rail);
        }
    }

    private Optional<RefundResult> refundLocked(UUID dealId, BigDecimal amountRub, String reason, String uniqueKey, String rail) {
        if (isStubMode()) {
            return Optional.of(new RefundResult("paygine-stub-refund-" + dealId, "succeeded"));
        }
        if (!isConfigured()) {
            return Optional.empty();
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null) {
            log.warn("Paygine refund: no escrow for deal {}", dealId);
            return Optional.empty();
        }
        String sdRef = sdRefOf(escrow, dealId);
        String uk = uniqueKey != null && !uniqueKey.isBlank() ? uniqueKey : uniqueKey(dealId, "rfc");
        String refundMode = properties.paygineRefundMode();
        // Anna: возврат через SDReverse по живому order (залог → depositHoldPaymentId).
        if ("sd_reverse".equals(refundMode)) {
            String orderId = resolveReverseOrderId(dealId, escrow, reason);
            if (orderId == null || orderId.isBlank() || isSimulatedOrderId(orderId)) {
                log.warn("Paygine SDReverse skipped: no real order id deal {} escrowOid={} reason={}",
                        dealId, escrow.getExternalPaymentId(), reason);
                failReason("Нет живого order Best2Pay для SDReverse (нужна реальная оплата, не sim-холд)");
                // На тесте с piggy fallback всё равно можно вернуть с Кубышки на карту.
                if (!properties.paygineRefundPiggyFallback()) {
                    return Optional.empty();
                }
            } else {
                if (escrow.getExternalPaymentId() == null || escrow.getExternalPaymentId().isBlank()
                        || isSimulatedOrderId(escrow.getExternalPaymentId())) {
                    escrow.setExternalPaymentId(orderId);
                    dealEscrowRepository.save(escrow);
                }
                Optional<String> reversed = client.reverse(
                        orderId, sdRef, amountRub, uk, payerContactForDeal(dealId));
                if (reversed.isPresent()) {
                    log.info("Paygine refund SDReverse deal {} order {} op {} reason={}",
                            dealId, orderId, reversed.get(), reason);
                    return Optional.of(new RefundResult(reversed.get(), "succeeded"));
                }
                if (!properties.paygineRefundPiggyFallback()) {
                    log.warn("Paygine SDReverse failed deal {} order {} code={} err={} (piggy fallback off)",
                            dealId, orderId, client.lastErrorCode(), client.lastError());
                    failReason(client.lastError());
                    return Optional.empty();
                }
                // Fallback PayOut не виден в кабинете как Reverse — только если Reverse реально недоступен.
                log.warn("Paygine SDReverse failed deal {} order {} code={} err={}, fallback piggy payout "
                                + "(в кабинете B2P будет PayOut, не Reverse)",
                        dealId, orderId, client.lastErrorCode(), client.lastError());
                client.resetTunnelCooldown();
            }
        }
        // Legacy: PAYGINE_REFUND_MODE=piggy_payout или явный piggy-fallback после Reverse.
        Optional<Long> piggyKop = client.getBalanceKopecks(sdRef);
        if (piggyKop.isEmpty()
                && ("cooldown".equals(client.lastErrorCode()) || "connect".equals(client.lastErrorCode())
                || "403".equals(client.lastErrorCode()) || "html".equals(client.lastErrorCode()))) {
            client.resetTunnelCooldown();
            piggyKop = client.getBalanceKopecks(sdRef);
        }
        if (piggyKop.isPresent() && piggyKop.get() <= 0) {
            log.info("Paygine refund skipped, piggy empty deal {} reason={}", dealId, reason);
            return Optional.of(new RefundResult("piggy-empty", "succeeded"));
        }
        Optional<String> opId = refundViaPiggyPayout(sdRef, amountRub, dealId, piggyKop, uk, rail);
        if (opId.isEmpty()) {
            log.warn("Paygine refund failed deal {} code={} err={}",
                    dealId, client.lastErrorCode(), client.lastError());
            return Optional.empty();
        }
        log.info("Paygine refund deal {} op {} reason={} mode={}", dealId, opId.get(), reason, refundMode);
        return Optional.of(new RefundResult(opId.get(), "succeeded"));
    }

    public static boolean isSimulatedOrderId(String orderId) {
        return orderId != null && orderId.regionMatches(true, 0, "sim", 0, 3);
    }

    private static boolean isNumericB2pOrderId(String orderId) {
        return orderId != null && orderId.matches("\\d{5,}");
    }

    /**
     * Order для SDReverse: на возврат залога — PayIn залога ({@code depositHoldPaymentId});
     * иначе живой escrow order (не sim).
     */
    private String resolveReverseOrderId(UUID dealId, DealEscrow escrow, String reason) {
        Deal deal = dealRepository.findById(dealId).orElse(null);
        String depositOid = deal != null ? deal.getDepositHoldPaymentId() : null;
        String escrowOid = escrow != null ? escrow.getExternalPaymentId() : null;
        String reasonLow = reason == null ? "" : reason.toLowerCase();
        boolean depositRefund = reasonLow.contains("залог") || reasonLow.contains("deposit")
                || reasonLow.contains("dfull") || reasonLow.contains("остат");
        if (depositRefund && isNumericB2pOrderId(depositOid)) {
            return depositOid;
        }
        if (isNumericB2pOrderId(escrowOid) && !isSimulatedOrderId(escrowOid)) {
            return escrowOid;
        }
        if (isNumericB2pOrderId(depositOid)) {
            return depositOid;
        }
        return escrowOid;
    }

    /**
     * Legacy-возврат: деньги с Кубышки на карту/СБП плательщика (SDPayOut / SDPayOutSBP).
     * Использовался, пока SDReverse на 9778 давал 167/296. Включён как fallback /
     * {@code PAYGINE_REFUND_MODE=piggy_payout}.
     */
    private Optional<String> refundViaPiggyPayout(String sdRef, BigDecimal amountRub, UUID dealId,
                                                  Optional<Long> piggyKop, String uniqueKey, String rail) {
        BigDecimal amt = amountRub == null ? BigDecimal.ZERO : amountRub.setScale(2, RoundingMode.HALF_UP);
        Optional<Long> liveKop = piggyKop.isPresent() ? piggyKop : client.getBalanceKopecks(sdRef);
        if (liveKop.isEmpty()
                && ("cooldown".equals(client.lastErrorCode()) || "connect".equals(client.lastErrorCode())
                || "403".equals(client.lastErrorCode()) || "html".equals(client.lastErrorCode()))) {
            client.resetTunnelCooldown();
            liveKop = client.getBalanceKopecks(sdRef);
        }
        if (liveKop.isPresent() && liveKop.get() <= 0) {
            log.warn("Paygine refund skip: piggy empty sd_ref={} — no payout Register", sdRef);
            return Optional.of("piggy-empty");
        }
        if (liveKop.isPresent()) {
            BigDecimal piggy = PaygineKubyshkaClient.fromKopecks(liveKop.get());
            if (amt.compareTo(BigDecimal.ZERO) <= 0 || piggy.compareTo(amt) < 0) {
                amt = piggy;
            }
        } else {
            // Баланс недоступен (туннель/403) — не считаем копилку пустой; платим запрошенную сумму.
            log.warn("Paygine refund: balance unavailable sd_ref={} code={} — payout requested amount {}",
                    sdRef, client.lastErrorCode(), amt);
            client.resetTunnelCooldown();
        }
        if (amt.compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.of("piggy-empty");
        }
        String uk = uniqueKey != null && !uniqueKey.isBlank() ? uniqueKey : uniqueKey(dealId, "rfc");
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        Deal deal = dealRepository.findById(dealId).orElse(null);
        UUID payerId = escrow != null ? escrow.getPayerUserId() : null;
        if (payerId == null) {
            payerId = deal != null ? deal.getTenantId() : null;
        }
        boolean sbpPaid = deal != null && RentalCardPaymentService.isPaygineSbp(deal.getPaymentRail());
        boolean forceCard = "card".equalsIgnoreCase(rail);
        boolean forceSbp = "sbp".equalsIgnoreCase(rail);
        // Карточный rail / forceCard: сначала карта из ЛК, потом СБП.
        // СБП-rail: сначала СБП, карта — запасной путь (заказ после SBPTestCase без pan).
        if ((forceCard || (!forceSbp && !sbpPaid)) && payerId != null && cardOutAllowed(amt)) {
            Optional<String> cardRefund = refundToBoundCards(sdRef, amt, dealId, payerId, uk);
            if (cardRefund.isPresent()) {
                return cardRefund;
            }
        }
        if (!forceCard && sbpOutBackoffActive(dealId)) {
            log.warn("Paygine SBP refund backoff deal {} amount {}", dealId, amt);
            failReason("Вывод СБП: Best2Pay/НСПК временно недоступны (303). Попробуйте ещё раз через минуту.");
            return Optional.empty();
        }
        if (sbpPayoutConfigured() && payerId != null && !forceCard) {
            Optional<String> sbpRefund = refundViaSbpDests(sdRef, amt, dealId, payerId, uk);
            if (sbpRefund.isPresent()) {
                return sbpRefund;
            }
        }
        // forceCard, но карта не приняла — добить СБП из кошелька, чтобы не зависать на акте.
        if (forceCard && sbpPayoutConfigured() && payerId != null && !sbpOutBackoffActive(dealId)) {
            Optional<String> sbpFallback = refundViaSbpDests(sdRef, amt, dealId, payerId, altUniqueKey(uk, "sf"));
            if (sbpFallback.isPresent()) {
                return sbpFallback;
            }
        }
        if (forceSbp) {
            // СБП не прошёл — ещё раз карта (заказ мог быть без pan после теста).
            if (payerId != null && cardOutAllowed(amt)) {
                Optional<String> cardFallback = refundToBoundCards(sdRef, amt, dealId, payerId, altUniqueKey(uk, "cf"));
                if (cardFallback.isPresent()) {
                    return cardFallback;
                }
            }
            log.warn("Paygine deposit remainder SBP failed deal {} amount {}", dealId, amt);
            if (lastFailReason == null || lastFailReason.isBlank()) {
                failReason("Остаток залога по СБП не ушёл. Проверьте СБП или карту в кошельке.");
            }
            return Optional.empty();
        }
        if (sbpPaid && (lastFailReason == null || lastFailReason.isBlank())) {
            failReason("Возврат по СБП не прошёл. Проверьте телефон СБП в кошельке или карту.");
        }
        if (payerId != null && !cardOutAllowed(amt) && (lastFailReason == null || lastFailReason.isBlank())) {
            failReason("Возврат на карту от " + financeProperties.cardPayoutMinRub().toPlainString()
                    + " ₽. Нужен СБП у плательщика.");
        }
        if (lastFailReason == null || lastFailReason.isBlank()) {
            failReason("Нет привязанной карты или СБП у арендатора для возврата из Кубышки");
        }
        return Optional.empty();
    }

    private Optional<String> refundViaSbpDests(String sdRef, BigDecimal amt, UUID dealId,
                                               UUID payerId, String uk) {
        Optional<CardPaymentsService.SbpPayout> sbp = cardPaymentsService.resolveSbpForRefund(payerId);
        if (sbp.isPresent() && sbp.get().canPayout()) {
            CardPaymentsService.SbpPayout dest = sbp.get();
            if (trySbpPayout(sdRef, amt, dest.phone(), dest.bankId(), uk)
                    || trySbpPayout(sdRef, amt, dest.phone(), dest.bankId(), altUniqueKey(uk, "s"))) {
                log.info("Paygine refund SDPayOutSBP deal {} amount {}", dealId, amt);
                sbpOutBackoffUntil.remove(dealId);
                return Optional.of(uk);
            }
        }
        Optional<InstantPayoutService.Dest> walletSbp = instantPayoutService.resolveSbpDestination(payerId);
        if (walletSbp.isPresent()
                && (sbp.isEmpty() || !samePhone(sbp.map(CardPaymentsService.SbpPayout::phone).orElse(null),
                walletSbp.get().raw()))
                && trySbpPayout(sdRef, amt, walletSbp.get().raw(), walletSbp.get().bankId(),
                altUniqueKey(uk, "w"))) {
            log.info("Paygine refund SDPayOutSBP wallet dest deal {} amount {}", dealId, amt);
            sbpOutBackoffUntil.remove(dealId);
            return Optional.of(altUniqueKey(uk, "w"));
        }
        if (properties.paygineTestApi() && sbp.isEmpty() && walletSbp.isEmpty()) {
            String testPhone = properties.paygineTestSbpPhone();
            if (trySbpPayout(sdRef, amt, testPhone, SbpBanks.TEST_BANK_ID, uk)) {
                log.info("Paygine refund SDPayOutSBP test dest deal {} amount {}", dealId, amt);
                sbpOutBackoffUntil.remove(dealId);
                return Optional.of(uk);
            }
        }
        noteSbpOutFailure(dealId);
        if (client.lastError() != null && !client.lastError().isBlank()) {
            failReason(client.lastError());
        }
        return Optional.empty();
    }

    private Optional<String> refundToBoundCards(String sdRef, BigDecimal amt, UUID dealId,
                                                 UUID payerId, String uk) {
        java.util.List<CardPaymentsService.PayginePayoutDest> cards =
                new java.util.ArrayList<>(cardPaymentsService.listPayginePayoutDests(payerId));
        CardPaymentsService.PayginePayoutDest fromOrder = resolveRefundDest(dealId);
        if (fromOrder != null && fromOrder.canPayout()
                && !CardPaymentsService.isBlockedPayoutLast4(fromOrder.last4())) {
            cards.add(0, fromOrder);
        }
        if (cards.isEmpty()) {
            log.warn("Paygine refund no bound card dests deal {} payer {}", dealId, payerId);
            failReason("Нет привязанной карты арендатора для возврата залога");
            return Optional.empty();
        }
        String tokenFailMsg = null;
        int cardIdx = 0;
        for (CardPaymentsService.PayginePayoutDest dest : cards) {
            if (dest == null || !dest.canPayout()
                    || CardPaymentsService.isBlockedPayoutLast4(dest.last4())) {
                continue;
            }
            cardIdx++;
            String cardUk = cardIdx == 1 ? uk : altUniqueKey(uk, "c" + cardIdx);
            log.info("Paygine refund SDPayOut to bound last4={} deal {} amount {} #{}/{}",
                    dest.last4(), dealId, amt, cardIdx, cards.size());
            Optional<String> cardOp = client.payOutToCard(sdRef, amt, dest.pan(), dest.token(), cardUk);
            if (cardOp.isPresent()) {
                return cardOp;
            }
            if (isTokenError(client.lastError(), client.lastErrorCode())) {
                tokenFailMsg = "Токен карты ····" + dest.last4()
                        + " недействителен. Привяжите карту заново в кошельке.";
                failReason(tokenFailMsg);
            } else if (client.lastError() != null && !client.lastError().isBlank()) {
                failReason(client.lastError());
            }
        }
        if (tokenFailMsg != null) {
            Optional<CardPaymentsService.PayginePayoutDest> refreshed =
                    cardPaymentsService.refreshPayginePayoutDest(payerId)
                            .filter(d -> !CardPaymentsService.isBlockedPayoutLast4(d.last4()));
            if (refreshed.isPresent()) {
                CardPaymentsService.PayginePayoutDest fresh = refreshed.get();
                log.info("Paygine refund retry after token mint/refresh last4={} deal {}",
                        fresh.last4(), dealId);
                Optional<String> again = client.payOutToCard(
                        sdRef, amt, fresh.pan(), fresh.token(), altUniqueKey(uk, "t"));
                if (again.isPresent()) {
                    return again;
                }
                failReason(client.lastError() != null && !client.lastError().isBlank()
                        ? client.lastError() : tokenFailMsg);
            }
        }
        if (lastFailReason == null || lastFailReason.isBlank()) {
            failReason("Не удалось вернуть залог на привязанную карту");
        }
        return Optional.empty();
    }

    private CardPaymentsService.PayginePayoutDest resolveRefundDest(UUID dealId) {
        DealEscrow row = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (row != null && row.getExternalPaymentId() != null && !row.getExternalPaymentId().isBlank()) {
            Optional<PaygineKubyshkaClient.OrderInfo> info = client.fetchOrder(row.getExternalPaymentId());
            if (info.isPresent()) {
                PaygineKubyshkaClient.OrderCard card = info.get().card();
                String last4 = card != null ? card.last4() : null;
                // Только token из order / ЛК — masked pan не разворачиваем в полный номер.
                String token = info.get().token();
                CardPaymentsService.PayginePayoutDest dest =
                        new CardPaymentsService.PayginePayoutDest(last4, null, token);
                if (dest.canPayout() && !CardPaymentsService.isBlockedPayoutLast4(last4)) {
                    return dest;
                }
                log.warn("Paygine refund skips junk/unusable payer last4={} deal {}", last4, dealId);
            }
        }
        Deal deal = dealRepository.findById(dealId).orElse(null);
        if (deal != null && deal.getTenantId() != null) {
            Optional<CardPaymentsService.SavedPaygineCharge> charge =
                    cardPaymentsService.resolvePaygineChargeCard(deal.getTenantId());
            if (charge.isPresent()) {
                CardPaymentsService.PayginePayoutDest dest = new CardPaymentsService.PayginePayoutDest(
                        charge.get().last4(), null, charge.get().token());
                if (dest.canPayout() && !CardPaymentsService.isBlockedPayoutLast4(charge.get().last4())) {
                    return dest;
                }
            }
        }
        return null;
    }

    @Override
    public Optional<PayoutResult> payoutToUser(UUID userId, BigDecimal amountRub,
                                               String destinationType, String destination, String description) {
        if (isStubMode()) {
            return Optional.of(new PayoutResult("paygine-stub-payout-" + userId, "succeeded"));
        }
        if (!isConfigured() || userId == null || amountRub == null || amountRub.compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.empty();
        }
        String sdRef = userId.toString();
        boolean ok = payoutToBeneficiary(sdRef, amountRub, userId, uniqueKey(userId, "usr"), description);
        return ok ? Optional.of(new PayoutResult(uniqueKey(userId, "usr"), "succeeded")) : Optional.empty();
    }

    public boolean payFromPiggy(UUID dealId, UUID userId, BigDecimal amountRub, String purpose) {
        return payFromPiggy(dealId, userId, amountRub, purpose, uniqueKey(dealId, "dep"));
    }

    public boolean payFromPiggy(UUID dealId, UUID userId, BigDecimal amountRub, String purpose, String uniqueKey) {
        if (dealId == null || userId == null || amountRub == null || amountRub.compareTo(BigDecimal.ZERO) <= 0) {
            return amountRub == null || amountRub.compareTo(BigDecimal.ZERO) <= 0;
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null) {
            failReason("Нет эскроу по сделке для выплаты из Кубышки");
            return false;
        }
        clearFailReason();
        String sdRef = sdRefOf(escrow, dealId);
        String uk = uniqueKey != null && !uniqueKey.isBlank() ? uniqueKey : uniqueKey(dealId, "dep");
        java.util.Optional<BigDecimal> piggyBefore = client.getBalanceKopecks(sdRef)
                .map(PaygineKubyshkaClient::fromKopecks);
        boolean ok = payoutToBeneficiary(sdRef, amountRub, userId, uk, purpose);
        if (!ok) {
            log.warn("Paygine deposit payout failed deal {}", dealId);
            if (lastFailReason == null || lastFailReason.isBlank()) {
                failReason(client.lastError());
            }
            return false;
        }
        java.util.Optional<BigDecimal> piggyAfter = client.getBalanceKopecks(sdRef)
                .map(PaygineKubyshkaClient::fromKopecks);
        boolean piggyUnchanged = piggyBefore.isPresent() && piggyAfter.isPresent()
                && piggyAfter.get().compareTo(piggyBefore.get()) >= 0;
        if (piggyUnchanged) {
            log.info("Paygine deposit payout idempotent deal {} amount {} key={}", dealId, amountRub, uk);
            return true;
        }
        BigDecimal settled = nz(escrow.getSettledGrossRub()).add(amountRub.setScale(2, RoundingMode.HALF_UP));
        escrow.setSettledGrossRub(settled);
        if (escrow.getAmountRub() != null && settled.compareTo(escrow.getAmountRub()) >= 0) {
            escrow.setStatus("settled");
            escrow.setSettledAt(java.time.Instant.now());
        }
        dealEscrowRepository.save(escrow);
        return true;
    }

    /** SDPurchase одной доли комиссии (по умолчанию — чек арендатору / guest). */
    public boolean capturePlatformFee(UUID dealId, BigDecimal amountRub) {
        return capturePlatformFee(dealId, amountRub, "g0", payerContactForDeal(dealId),
                PaygineKubyshkaClient.FISCAL_SERVICE_FEE_TEXT);
    }

    public boolean capturePlatformFee(UUID dealId, BigDecimal amountRub, String uniqueKind) {
        boolean host = uniqueKind != null && (uniqueKind.startsWith("h") || "fee".equals(uniqueKind));
        String contact = host ? landlordContactForDeal(dealId) : payerContactForDeal(dealId);
        String item = PaygineKubyshkaClient.FISCAL_SERVICE_FEE_TEXT;
        return capturePlatformFee(dealId, amountRub, uniqueKind, contact, item);
    }

    public boolean capturePlatformFee(UUID dealId, BigDecimal amountRub, String uniqueKind,
                                      String customerContact, String fiscalItemText) {
        if (dealId == null || amountRub == null || amountRub.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        if (!isConfigured()) {
            failReason("Paygine не настроен");
            return false;
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null) {
            failReason("Нет эскроу по сделке для комиссии Кубышки");
            return false;
        }
        clearFailReason();
        String sdRef = sdRefOf(escrow, dealId);
        String kind = uniqueKind == null || uniqueKind.isBlank() ? "g0" : uniqueKind;
        BigDecimal amt = amountRub.setScale(2, RoundingMode.HALF_UP);
        Optional<Long> liveKop = client.getBalanceKopecks(sdRef);
        if (liveKop.isEmpty()) {
            if (client.lastErrorIsSdRefMissing()) {
                log.info("Paygine platform fee skip: no piggy deal {} kind {}", dealId, kind);
                return true;
            }
            log.warn("Paygine platform fee skip: balance unknown deal {} kind {} code={} — no Register",
                    dealId, kind, client.lastErrorCode());
            failReason(client.lastError());
            return false;
        }
        if (liveKop.get() <= 0) {
            // Не закрываем leftover «вслепую»: пустая копилка бывает и после возврата арендатору.
            log.info("Paygine platform fee skip: piggy empty deal {} kind {}", dealId, kind);
            return true;
        }
        BigDecimal live = PaygineKubyshkaClient.fromKopecks(liveKop.get());
        if (live.compareTo(amt) < 0) {
            log.warn("Paygine platform fee reduce deal {} kind {} due {} live {}",
                    dealId, kind, amt, live);
            amt = live;
        }
        String uk = uniqueKey(dealId, kind);
        if (uk != null && completedFeeKeys.containsKey(uk)) {
            log.info("Paygine platform fee skip duplicate deal {} kind {}", dealId, kind);
            return true;
        }
        String item = fiscalItemText == null || fiscalItemText.isBlank() ? "NADOO" : fiscalItemText;
        boolean ok = client.purchaseFromPiggy(
                sdRef, amt, uk, customerContact, item).isPresent();
        if (!ok && piggyDroppedBy(sdRef, liveKop.get(), amt)) {
            log.info("Paygine platform fee assumed ok, piggy already dropped deal {} kind {}", dealId, kind);
            if (uk != null) {
                completedFeeKeys.put(uk, Boolean.TRUE);
            }
            applyFeeSettledToLedger(escrow, amt);
            return true;
        }
        if (!ok) {
            String err = client.lastError() != null ? client.lastError().toLowerCase() : "";
            String code = client.lastErrorCode() != null ? client.lastErrorCode() : "";
            // Тот же unique_key уже APPROVED (чек на первом split) — НЕ открывать g0r/h0r,
            // иначе повторное списание комиссии (лог: 22.97 через g0r после 133).
            if (err.contains("incorrect order state") || "133".equals(code)) {
                log.warn("Paygine platform fee treat as done (order state) deal {} kind {} err={}",
                        dealId, kind, client.lastError());
                if (uk != null) {
                    completedFeeKeys.put(uk, Boolean.TRUE);
                }
                applyFeeSettledToLedger(escrow, amt);
                return true;
            }
            // Туннель/занятость: один мягкий ретрай ТОЛЬКО тем же unique_key, без нового kind.
            if (err.contains("tunnel") || err.contains("недоступен") || err.contains("занят")
                    || "connect".equals(code) || "busy".equals(code)) {
                try {
                    Thread.sleep(1200L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
                ok = client.purchaseFromPiggy(sdRef, amt, uk, customerContact, item).isPresent();
                if (!ok && (errContainsOrderState() || piggyDroppedBy(sdRef, liveKop.orElse(0L), amt))) {
                    if (uk != null) {
                        completedFeeKeys.put(uk, Boolean.TRUE);
                    }
                    applyFeeSettledToLedger(escrow, amt);
                    return true;
                }
            }
        }
        if (!ok) {
            log.warn("Paygine platform fee SDPurchase failed deal {} amount {} err={}",
                    dealId, amountRub, client.lastError());
            failReason(client.lastError());
        } else {
            if (uk != null) {
                completedFeeKeys.put(uk, Boolean.TRUE);
            }
            applyFeeSettledToLedger(escrow, amt);
        }
        return ok;
    }

    /** SDPurchase комиссии уменьшает живую Кубышку — отражаем в settled_gross, иначе leftover крутится вечно. */
    private void applyFeeSettledToLedger(DealEscrow escrow, BigDecimal feeRub) {
        if (escrow == null || feeRub == null || feeRub.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        BigDecimal rem = nz(escrow.getAmountRub())
                .subtract(nz(escrow.getSettledGrossRub()))
                .subtract(nz(escrow.getRefundedGrossRub()));
        if (rem.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        BigDecimal add = feeRub.min(rem).setScale(2, RoundingMode.HALF_UP);
        escrow.setSettledGrossRub(nz(escrow.getSettledGrossRub()).add(add));
        dealEscrowRepository.save(escrow);
    }

    private boolean errContainsOrderState() {
        String err = client.lastError() != null ? client.lastError().toLowerCase() : "";
        String code = client.lastErrorCode() != null ? client.lastErrorCode() : "";
        return err.contains("incorrect order state") || "133".equals(code);
    }

    /**
     * Списать из Кубышки ровно указанную сумму. Не уменьшает сумму до остатка
     * и не открывает второй ключ: иначе можно забрать возврат арендатора.
     */
    public boolean capturePlatformFeeExact(UUID dealId, BigDecimal amountRub, String uniqueKind) {
        if (dealId == null || amountRub == null || amountRub.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        if (!isConfigured()) {
            failReason("Paygine не настроен");
            return false;
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null) {
            failReason("Нет эскроу по сделке для комиссии Кубышки");
            return false;
        }
        clearFailReason();
        // После timeout соседнего SDPurchase cooldown 60с — иначе GetBalance/Purchase сразу «недоступен».
        client.resetTunnelCooldown();
        String sdRef = sdRefOf(escrow, dealId);
        String kind = uniqueKind == null || uniqueKind.isBlank() ? "dsfee" : uniqueKind;
        BigDecimal amt = amountRub.setScale(2, RoundingMode.HALF_UP);
        String uk = uniqueKey(dealId, kind);
        Optional<Long> liveKop = Optional.empty();
        for (int attempt = 1; attempt <= 5; attempt++) {
            liveKop = client.getBalanceKopecks(sdRef);
            if (liveKop.isPresent()) {
                break;
            }
            String code = client.lastErrorCode() != null ? client.lastErrorCode() : "";
            String err = client.lastError() != null ? client.lastError().toLowerCase() : "";
            boolean transientBal = "busy".equals(code) || "connect".equals(code) || "cooldown".equals(code)
                    || err.contains("занят") || err.contains("недоступен") || err.contains("tunnel");
            if (!transientBal || attempt == 5) {
                failReason(client.lastError());
                return false;
            }
            log.warn("Paygine exact fee balance retry {}/5 deal {} kind {} code={}",
                    attempt, dealId, kind, code);
            client.resetTunnelCooldown();
            try {
                Thread.sleep(1500L * attempt);
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                failReason(client.lastError());
                return false;
            }
        }
        BigDecimal live = PaygineKubyshkaClient.fromKopecks(liveKop.get());
        if (live.compareTo(amt) < 0) {
            log.warn("Paygine exact fee refused deal {} kind {} due {} live {}", dealId, kind, amt, live);
            failReason("В Кубышке не хватает суммы комиссии за второй перевод.");
            return false;
        }
        // dsfee часто третий чек на тот же email после hold+guest — пауза снижает ошибку Taxcom.
        if ("dsfee".equals(kind)) {
            pauseBetweenFeePurchases();
            pauseBetweenFeePurchases();
        }
        boolean ok = client.purchaseFromPiggy(
                sdRef, amt, uk, payerContactForDeal(dealId)).isPresent();
        if (!ok) {
            String err = client.lastError() != null ? client.lastError().toLowerCase() : "";
            String code = client.lastErrorCode() != null ? client.lastErrorCode() : "";
            if (err.contains("tunnel") || err.contains("недоступен") || err.contains("занят")
                    || "connect".equals(code) || "busy".equals(code)) {
                try {
                    Thread.sleep(1200L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
                ok = client.purchaseFromPiggy(sdRef, amt, uk, payerContactForDeal(dealId)).isPresent();
            }
        }
        if (!ok && piggyDroppedBy(sdRef, liveKop.orElse(0L), amt)) {
            return true;
        }
        if (!ok) {
            failReason(client.lastError());
        }
        return ok;
    }

    public void clearSplitBackoff(UUID dealId) {
        if (dealId != null) {
            splitBackoffUntil.remove(dealId);
        }
    }

    /** Не трогаем ledger: остаток залога в Кубышке — норма, а не «надо догнать сплит». */
    public void reopenHeldIfPiggyHasFunds(UUID dealId) {
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null) {
            return;
        }
        Optional<BigDecimal> piggyOpt = piggyBalanceRub(dealId);
        if (piggyOpt.isEmpty() || piggyOpt.get().compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        BigDecimal live = piggyOpt.get().setScale(2, RoundingMode.HALF_UP);
        BigDecimal remaining = nz(escrow.getAmountRub())
                .subtract(nz(escrow.getSettledGrossRub()))
                .subtract(nz(escrow.getRefundedGrossRub()))
                .max(BigDecimal.ZERO);
        boolean changed = false;
        if (live.compareTo(remaining) > 0) {
            escrow.setAmountRub(nz(escrow.getAmountRub()).add(live.subtract(remaining)));
            changed = true;
            log.info("Paygine ledger aligned to live piggy deal {} live={} wasRemaining={}",
                    dealId, live, remaining);
        }
        if ("refunded".equals(escrow.getStatus()) || "settled".equals(escrow.getStatus())) {
            BigDecimal after = nz(escrow.getAmountRub())
                    .subtract(nz(escrow.getSettledGrossRub()))
                    .subtract(nz(escrow.getRefundedGrossRub()))
                    .max(BigDecimal.ZERO);
            if (after.compareTo(BigDecimal.ZERO) > 0) {
                escrow.setStatus("held");
                changed = true;
                log.info("Paygine piggy still has funds deal {} status=held remaining={}", dealId, after);
            }
        }
        if (changed) {
            dealEscrowRepository.save(escrow);
        }
    }

    public Optional<BigDecimal> piggyBalanceRub(UUID dealId) {
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null) {
            return Optional.empty();
        }
        return client.getBalanceKopecks(sdRefOf(escrow, dealId)).map(PaygineKubyshkaClient::fromKopecks);
    }

    private static String blankToEmpty(String s) {
        return s == null ? "" : s.trim();
    }

    private boolean sbpPayoutConfigured() {
        if (properties.paygineTestApi()) {
            return true;
        }
        String id = properties.paygineSbpBankId();
        return id != null && !id.isBlank();
    }

    private boolean sbpOutBackoffActive(UUID dealId) {
        Instant until = dealId == null ? null : sbpOutBackoffUntil.get(dealId);
        return until != null && Instant.now().isBefore(until);
    }

    private void noteSbpOutFailure(UUID dealId) {
        String code = client.lastErrorCode();
        if (dealId != null && ("303".equals(code) || "130".equals(code) || "connect".equals(code))) {
            sbpOutBackoffUntil.put(dealId, Instant.now().plusSeconds(900));
            log.warn("Paygine SBP out backoff 15m deal {} code={}", dealId, code);
        }
    }

    private boolean piggyDroppedBy(String sdRef, long beforeKop, BigDecimal expectedRub) {
        Optional<Long> after = client.getBalanceKopecks(sdRef);
        if (after.isEmpty() || after.get() >= beforeKop) {
            return false;
        }
        BigDecimal dropped = PaygineKubyshkaClient.fromKopecks(beforeKop - after.get());
        BigDecimal minDrop = expectedRub.multiply(new BigDecimal("0.90")).setScale(2, RoundingMode.DOWN);
        return dropped.compareTo(minDrop) >= 0;
    }

    /**
     * Выплата из Кубышки может быть любой суммы: минимум 30 ₽ банка уже заложен в оплату.
     * Порог 3000 ₽ остаётся только на вывод из кабинета.
     */
    private boolean cardOutAllowed(BigDecimal amount) {
        return amount != null && amount.compareTo(BigDecimal.ZERO) > 0;
    }

    private boolean payoutToBeneficiary(String sdRef, BigDecimal amount, UUID userId, String uniqueKey, String purpose) {
        if (userId == null) {
            log.warn("Paygine payout: no beneficiary user sd_ref={}", sdRef);
            return false;
        }
        // Выплата строго на ОСНОВНОЙ способ из ЛК (is_primary): карта или СБП.
        // Переключил основной в кошельке → следующий payout идёт туда. Без молчаливого
        // fallback карта↔СБП (это и уводило на SDPayOutSBP после timeout карты).
        Optional<CardPaymentsService.SbpPayout> primarySbp = cardPaymentsService.resolvePrimarySbp(userId);
        if (primarySbp.isPresent()) {
            CardPaymentsService.SbpPayout sbp = primarySbp.get();
            if (!sbp.canPayout()) {
                failReason("Основной СБП в кошельке неполный (телефон/банк). Исправьте в ЛК.");
                return false;
            }
            log.info("Paygine payout user {} via primary wallet SBP bank={}", userId, sbp.bankId());
            if (trySbpPayout(sdRef, amount, sbp.phone(), sbp.bankId(), uniqueKey)
                    || trySbpPayout(sdRef, amount, sbp.phone(), sbp.bankId(), altUniqueKey(uniqueKey, "s"))) {
                return true;
            }
            failReason(client.lastError() != null && !client.lastError().isBlank()
                    ? client.lastError()
                    : "Не удалось выплатить на основной СБП из кошелька.");
            log.warn("Paygine primary SBP payout failed user {}: {}", userId, lastFailReason);
            return false;
        }

        // Основной способ — карта (не СБП): только SDPayOut, без fallback на СБП.
        Optional<InstantPayoutService.Dest> walletPrimary = instantPayoutService.resolveDestination(userId);
        boolean primaryIsCard = walletPrimary.isPresent() && "card".equals(walletPrimary.get().type());
        Optional<CardPaymentsService.PayginePayoutDest> primaryCard =
                cardPaymentsService.resolvePayginePayoutDest(userId);
        if (primaryIsCard || primaryCard.isPresent()) {
            if (!cardOutAllowed(amount)) {
                failReason("Вывод на карту от " + financeProperties.cardPayoutMinRub().toPlainString()
                        + " ₽. Сумма меньше минимума.");
                return false;
            }
            if (primaryCard.isEmpty()) {
                failReason("Основная карта в кошельке без токена/PAN. Перепривяжите карту.");
                return false;
            }
            return payoutToBoundCardOnly(sdRef, amount, userId, uniqueKey, primaryCard.get());
        }

        // Нет основного card/SBP в кошельке — явный тип в beneficiary (р/с / карта / СБП).
        Optional<UserBeneficiary> ben = userBeneficiaryRepository.findById(userId);
        if (ben.isPresent()) {
            UserBeneficiary b = ben.get();
            String type = b.getPayoutType() != null ? b.getPayoutType().trim().toLowerCase() : "";
            if ("account".equals(type)) {
                String name = ((nzStr(b.getLastName()) + " " + nzStr(b.getFirstName()) + " " + nzStr(b.getMiddleName())).trim());
                Optional<String> op = client.purchaseToAccount(sdRef, amount, uniqueKey,
                        name.isBlank() ? "NADOO recipient" : name,
                        b.getInn(), b.getBankBic(), b.getAccountNumber(), purpose);
                if (op.isPresent()) {
                    return true;
                }
                failReason(client.lastError());
                return false;
            }
            if ("card".equals(type) && cardOutAllowed(amount)) {
                String pan = b.getPayoutDestination() == null ? "" : b.getPayoutDestination().replaceAll("\\D", "");
                if (pan.length() >= 16) {
                    log.info("Paygine payout user {} via beneficiary card PAN last4={}",
                            userId, pan.substring(pan.length() - 4));
                    if (client.payOutToCard(sdRef, amount, pan, null, altUniqueKey(uniqueKey, "bp")).isPresent()
                            || client.payOutToCard(sdRef, amount, pan, null, altUniqueKey(uniqueKey, "bpr")).isPresent()) {
                        return true;
                    }
                    failReason(client.lastError());
                    return false;
                }
            }
            if ("sbp".equals(type) && b.getPayoutDestination() != null) {
                if (trySbpPayout(sdRef, amount, b.getPayoutDestination(), properties.paygineSbpBankId(),
                        altUniqueKey(uniqueKey, "b"))) {
                    return true;
                }
                failReason(client.lastError());
                return false;
            }
        }
        log.warn("Paygine payout failed: no primary wallet method for user {} amount {}", userId, amount);
        if (lastFailReason == null || lastFailReason.isBlank()) {
            failReason("Выберите основной способ выплаты в кошельке (карта или СБП).");
        }
        return false;
    }

    /** SDPayOut только на основную/привязанную карту — без ухода в СБП. */
    private boolean payoutToBoundCardOnly(String sdRef, BigDecimal amount, UUID userId, String uniqueKey,
                                         CardPaymentsService.PayginePayoutDest first) {
        java.util.List<CardPaymentsService.PayginePayoutDest> cards = new java.util.ArrayList<>();
        cards.add(first);
        for (CardPaymentsService.PayginePayoutDest d : cardPaymentsService.listPayginePayoutDests(userId)) {
            if (d.last4() != null && d.last4().equals(first.last4())) {
                continue;
            }
            cards.add(d);
        }
        String tokenFailMsg = null;
        int cardIdx = 0;
        for (CardPaymentsService.PayginePayoutDest destCard : cards) {
            cardIdx++;
            log.info("Paygine payout user {} last4={} token={} via primary/bound card #{}/{}",
                    userId, destCard.last4(), destCard.token() != null && !destCard.token().isBlank(),
                    cardIdx, cards.size());
            boolean ok = client.payOutToCard(sdRef, amount, destCard.pan(), destCard.token(),
                    cardIdx == 1 ? uniqueKey : altUniqueKey(uniqueKey, "c" + cardIdx)).isPresent();
            if (!ok && isRetryablePayoutError(client.lastError(), client.lastErrorCode())) {
                ok = client.payOutToCard(sdRef, amount, destCard.pan(), destCard.token(),
                        altUniqueKey(uniqueKey, "r" + cardIdx)).isPresent();
            }
            if (ok) {
                return true;
            }
            log.warn("Paygine SDPayOut to bound last4={} failed: {}",
                    destCard.last4(), client.lastError());
            if (isTokenError(client.lastError(), client.lastErrorCode())) {
                tokenFailMsg = "Токен карты ····" + destCard.last4()
                        + " недействителен. Обновляем токен по привязке из кошелька…";
                failReason(tokenFailMsg);
            } else {
                failReason(client.lastError());
            }
        }
        if (tokenFailMsg != null || isTokenError(client.lastError(), client.lastErrorCode())) {
            Optional<CardPaymentsService.PayginePayoutDest> refreshed =
                    cardPaymentsService.refreshPayginePayoutDest(userId)
                            .filter(d -> !CardPaymentsService.isBlockedPayoutLast4(d.last4()));
            if (refreshed.isPresent()) {
                CardPaymentsService.PayginePayoutDest fresh = refreshed.get();
                log.info("Paygine payout retry after token mint/refresh user {} last4={}",
                        userId, fresh.last4());
                if (client.payOutToCard(sdRef, amount, fresh.pan(), fresh.token(),
                        altUniqueKey(uniqueKey, "t")).isPresent()) {
                    return true;
                }
                if (isTokenError(client.lastError(), client.lastErrorCode())) {
                    failReason("Токен карты ····" + fresh.last4()
                            + " недействителен. Привяжите карту заново в кошельке.");
                } else {
                    failReason(client.lastError());
                }
            } else if (tokenFailMsg != null) {
                failReason("Не удалось обновить токен карты из кошелька. Привяжите карту заново.");
            }
        }
        log.warn("Paygine payout stop: primary is card, no SBP fallback user {} amount {}", userId, amount);
        if (lastFailReason == null || lastFailReason.isBlank()) {
            failReason("Не удалось выплатить на основную карту. Повторите или перепривяжите карту в кошельке.");
        }
        return false;
    }

    private boolean trySbpPayout(String sdRef, BigDecimal amount, String phone, String bankId, String uniqueKey) {
        String bank = bankId != null && !bankId.isBlank() ? bankId.trim() : properties.paygineSbpBankId();
        if (phone == null || phone.replaceAll("\\D", "").length() < 10
                || bank == null || bank.isBlank()) {
            return false;
        }
        BigDecimal left = amount == null ? BigDecimal.ZERO : amount.setScale(2, RoundingMode.HALF_UP);
        if (left.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        // На тесте раньше резали по 2000 ₽ (много последовательных SDPayOutSBP) —
        // для скорости пробуем одним платежом; при отказе — чанки.
        if (client.payOutSbp(sdRef, left, phone, bank, uniqueKey).isPresent()) {
            return true;
        }
        if (properties.paygineTestApi() && left.compareTo(TEST_SBP_PAYOUT_CHUNK_RUB) > 0) {
            log.warn("Paygine test SBP single shot failed, chunking amount {} err={}",
                    left, client.lastError());
            int i = 0;
            BigDecimal remaining = left;
            while (remaining.compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal chunk = remaining.min(TEST_SBP_PAYOUT_CHUNK_RUB);
                String chunkKey = altUniqueKey(uniqueKey, Integer.toString(i));
                log.info("Paygine test SBP chunk {} amount {} of remaining {}", i, chunk, remaining);
                if (!client.payOutSbp(sdRef, chunk, phone, bank, chunkKey).isPresent()) {
                    return false;
                }
                remaining = remaining.subtract(chunk);
                i++;
            }
            return true;
        }
        return false;
    }

    private static boolean samePhone(String a, String b) {
        String da = a == null ? "" : a.replaceAll("\\D", "");
        String db = b == null ? "" : b.replaceAll("\\D", "");
        return !da.isBlank() && da.equals(db);
    }

    private static boolean isTokenError(String err, String code) {
        if ("171".equals(code)) {
            return true;
        }
        String t = err == null ? "" : err.toLowerCase();
        return t.contains("token") || t.contains("токен");
    }

    /** unique_key уже был на неуспешном SDPayOut — нужен новый Register. */
    private static boolean isRetryablePayoutError(String err, String code) {
        if (isTokenError(err, code) || "299".equals(code) || "139".equals(code) || "state".equals(code)) {
            return true;
        }
        String t = err == null ? "" : err.toLowerCase();
        return t.contains("duplicate") || t.contains("incorrect order state") || t.contains("state=");
    }

    private static String altUniqueKey(String uniqueKey, String suffix) {
        String base = uniqueKey == null ? "" : uniqueKey;
        return PaygineKubyshkaClient.sanitizeUniqueKey(base + suffix);
    }

    private static String sdRefOf(DealEscrow escrow, UUID dealId) {
        if (escrow.getExternalDealId() != null && !escrow.getExternalDealId().isBlank()) {
            return escrow.getExternalDealId();
        }
        return dealId.toString();
    }

    public static String uniqueKey(UUID id, String kind) {
        String hex = id.toString().replace("-", "");
        return PaygineKubyshkaClient.sanitizeUniqueKey("n" + hex.substring(0, 12) + kind);
    }

    private static String panDigits(String raw) {
        if (raw == null || raw.startsWith("yk:")) {
            return "";
        }
        return raw.replaceAll("\\D", "");
    }

    private static BigDecimal nz(BigDecimal b) {
        return b != null ? b : BigDecimal.ZERO;
    }

    private static String nzStr(String s) {
        return s != null ? s.trim() : "";
    }
}
