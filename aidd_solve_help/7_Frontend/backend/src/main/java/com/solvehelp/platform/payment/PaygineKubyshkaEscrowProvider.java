package com.solvehelp.platform.payment;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.DealEscrow;
import com.solvehelp.platform.domain.UserBeneficiary;
import com.solvehelp.platform.payment.paygine.PaygineKubyshkaClient;
import com.solvehelp.platform.repository.DealEscrowRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.UserBeneficiaryRepository;
import com.solvehelp.platform.service.CardPaymentsService;
import com.solvehelp.platform.service.InstantPayoutService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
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
    private final CardPaymentsService cardPaymentsService;
    private final ConcurrentHashMap<UUID, Instant> splitBackoffUntil = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, Object> dealLocks = new ConcurrentHashMap<>();
    private volatile String lastFailReason;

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
        // Тихий SDPayIn с сервера держит кнопку брони 30–60 с (туннель + планировщик)
        // и при ошибке подписи всё равно открывает форму. Для оплаты сразу Register + GET.
        // СБП: url/failurl на Register ПЦ потом подмешивает в SDPayInSBP — страница отвечает
        // «неверная цифровая подпись». Возврат на сайт для СБП — webhook + ручной «я оплатил».
        Optional<PaygineKubyshkaClient.RegisteredOrder> order = client.register(
                amountRub, description, dealId.toString(),
                sbp ? null : returnUrl, sbp ? null : failUrl, sdRef, true, false);
        if (order.isEmpty()) {
            return Optional.empty();
        }
        String payerId = payerUserId != null ? payerUserId.toString() : null;
        String confirmationUrl = sbp
                ? client.payInSbpRedirectUrl(
                        order.get().orderId(), sdRef, null, null, null,
                        order.get().apiBase(), order.get().signKind())
                : client.payInRedirectUrl(
                        order.get().orderId(), sdRef, returnUrl, failUrl, payerId,
                        order.get().apiBase(), order.get().signKind());
        log.info("Paygine createHold deal {} order {} form", dealId, order.get().orderId());
        return Optional.of(new HoldResult(order.get().orderId(), confirmationUrl, "pending", sdRef));
    }

    /**
     * Тихое списание: Register + POST SDPayIn с токеном / PAN.
     * Если ПЦ отвечает HTML (форма только в браузере) — отдаём auto-post на тот же заказ,
     * без второго Register и без пустой страницы ввода карты.
     */
    private Optional<HoldResult> trySilentSavedCardHold(UUID dealId, UUID payerUserId, BigDecimal amountRub,
                                                        String description, String sdRef,
                                                        String returnUrl, String failUrl,
                                                        CardPaymentsService.SavedPaygineCharge saved) {
        Optional<PaygineKubyshkaClient.RegisteredOrder> silent = client.register(
                amountRub, description, dealId.toString() + "-s", returnUrl, failUrl, sdRef, true, true);
        if (silent.isEmpty()) {
            log.warn("Paygine silent Register failed deal {}, will open form: {}",
                    dealId, client.lastError());
            return Optional.empty();
        }
        String payerId = payerUserId != null ? payerUserId.toString() : null;
        Optional<PaygineKubyshkaClient.PayInChargeResult> charged = client.payInWithSavedCard(
                silent.get().orderId(),
                sdRef,
                payerId,
                saved.token(),
                saved.testPan(),
                saved.parentOrderId(),
                returnUrl,
                failUrl,
                silent.get().apiBase(),
                silent.get().signKind());
        if (charged.isPresent() && charged.get().paid()) {
            log.info("Paygine createHold charged saved card deal {} order {} last4={}",
                    dealId, silent.get().orderId(), saved.last4());
            return Optional.of(new HoldResult(silent.get().orderId(), null, "held", sdRef));
        }
        if (charged.isPresent() && charged.get().redirectUrl() != null
                && !charged.get().redirectUrl().isBlank()) {
            log.info("Paygine createHold saved card needs 3DS deal {} order {}",
                    dealId, silent.get().orderId());
            return Optional.of(new HoldResult(
                    silent.get().orderId(), charged.get().redirectUrl(), "pending", sdRef));
        }
        if (charged.isPresent() && charged.get().hasAutoPost()) {
            log.info("Paygine createHold browser auto-post deal {} order {} last4={}",
                    dealId, silent.get().orderId(), saved.last4());
            return Optional.of(new HoldResult(
                    silent.get().orderId(), null, "pending", sdRef,
                    charged.get().autoPostAction(), charged.get().autoPostFields()));
        }
        log.warn("Paygine saved-card silent charge failed deal {}, opening form: {}",
                dealId, client.lastError());
        return Optional.empty();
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
        if (doneKey != null && doneKey.equals(escrow.getExternalSettlementId())) {
            log.info("Paygine split already recorded deal {} kind={}", dealId, kind);
            return Optional.of(new SettlementResult(doneKey, "succeeded"));
        }
        Instant backoff = splitBackoffUntil.get(dealId);
        Deal dealForBackoff = dealRepository.findById(dealId).orElse(null);
        boolean urgent = urgentOverride || (dealForBackoff != null && ("completed".equals(dealForBackoff.getStatus())
                || dealForBackoff.getCompletedAt() != null
                || "cancelled".equals(dealForBackoff.getStatus())));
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
            boolean firstSplit = "p0".equals(kind) || "out".equals(kind);
            BigDecimal extras = BigDecimal.ZERO;
            if (firstSplit && dealForBackoff != null) {
                extras = nz(dealForBackoff.getGuestFeeRub()).add(nz(dealForBackoff.getHoldFeeRub()));
            }
            BigDecimal platform = fee.add(extras).setScale(2, RoundingMode.HALF_UP);
            if (platform.compareTo(BigDecimal.ZERO) > 0) {
                String feeKind = feeKindOf(kind);
                boolean feeOk = client.purchaseFromPiggy(sdRef, platform, uniqueKey(dealId, feeKind)).isPresent();
                if (!feeOk) {
                    log.warn("Paygine SDPurchase platform fee failed deal {} kind {} amount {} lastError={} — rent already sent",
                            dealId, feeKind, platform, client.lastError());
                }
            }
        }
        if (!ok) {
            splitBackoffUntil.put(dealId, Instant.now().plusSeconds(300));
            return Optional.empty();
        }
        splitBackoffUntil.remove(dealId);
        log.info("Paygine split ok deal {} kind {} net {} platformFee {}", dealId, kind, net, fee);
        return Optional.of(new SettlementResult(doneKey != null ? doneKey : uniqueKey(dealId, kind), "succeeded"));
    }

    /**
     * Доп. списание с привязанной карты в ту же Кубышку (продление часа/суток).
     */
    public boolean chargeSavedCardToPiggy(UUID dealId, UUID payerUserId, BigDecimal amountRub, String referenceSuffix) {
        clearFailReason();
        if (!isConfigured() || dealId == null || payerUserId == null
                || amountRub == null || amountRub.compareTo(BigDecimal.ZERO) <= 0) {
            return false;
        }
        Optional<CardPaymentsService.SavedPaygineCharge> saved =
                cardPaymentsService.resolvePaygineChargeCard(payerUserId);
        if (saved.isEmpty()) {
            log.warn("Paygine top-up: no saved card deal {}", dealId);
            failReason("Нет привязанной карты арендатора для доплаты в Кубышку");
            return false;
        }
        String sdRef = dealId.toString();
        String suffix = "t" + (referenceSuffix == null || referenceSuffix.isBlank() ? "r" : referenceSuffix);
        Optional<PaygineKubyshkaClient.RegisteredOrder> order = client.register(
                amountRub, "NADOO rent", dealId + "-" + suffix, null, null, sdRef, true, false);
        if (order.isEmpty()) {
            return false;
        }
        Optional<PaygineKubyshkaClient.PayInChargeResult> charged = client.payInWithSavedCard(
                order.get().orderId(),
                sdRef,
                payerUserId.toString(),
                saved.get().token(),
                saved.get().testPan(),
                saved.get().parentOrderId(),
                order.get().apiBase(),
                order.get().signKind());
        if (charged.isPresent() && charged.get().paid()) {
            log.info("Paygine top-up charged deal {} last4={} amount {}",
                    dealId, saved.get().last4(), amountRub);
            return true;
        }
        log.warn("Paygine top-up failed deal {}: {}", dealId, client.lastError());
        failReason(client.lastError());
        return false;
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

    @Override
    public Optional<RefundResult> refund(UUID dealId, BigDecimal amountRub, String reason) {
        return refund(dealId, amountRub, reason, uniqueKey(dealId, "rfc"));
    }

    public Optional<RefundResult> refund(UUID dealId, BigDecimal amountRub, String reason, String uniqueKey) {
        synchronized (lockFor(dealId)) {
            return refundLocked(dealId, amountRub, reason, uniqueKey);
        }
    }

    private Optional<RefundResult> refundLocked(UUID dealId, BigDecimal amountRub, String reason, String uniqueKey) {
        if (isStubMode()) {
            return Optional.of(new RefundResult("paygine-stub-refund-" + dealId, "succeeded"));
        }
        if (!isConfigured()) {
            return Optional.empty();
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        if (escrow == null || escrow.getExternalPaymentId() == null || escrow.getExternalPaymentId().isBlank()) {
            log.warn("Paygine refund: no order id for deal {}", dealId);
            return Optional.empty();
        }
        String sdRef = sdRefOf(escrow, dealId);
        Optional<Long> piggyKop = client.getBalanceKopecks(sdRef);
        if (piggyKop.isPresent() && piggyKop.get() <= 0) {
            log.info("Paygine refund skipped, piggy empty deal {} reason={}", dealId, reason);
            return Optional.of(new RefundResult("piggy-empty", "succeeded"));
        }
        Optional<String> opId = client.reverse(
                escrow.getExternalPaymentId(), sdRef, amountRub, uniqueKey(dealId, "rev"));
        if (opId.isEmpty()) {
            opId = refundViaPiggyPayout(sdRef, amountRub, dealId, piggyKop,
                    uniqueKey != null && !uniqueKey.isBlank() ? uniqueKey : uniqueKey(dealId, "rfc"));
        }
        if (opId.isEmpty()) {
            log.warn("Paygine refund failed deal {} code={} err={}",
                    dealId, client.lastErrorCode(), client.lastError());
            return Optional.empty();
        }
        log.info("Paygine refund deal {} op {} reason={}", dealId, opId.get(), reason);
        return Optional.of(new RefundResult(opId.get(), "succeeded"));
    }

    /**
     * Сектор 9778: SDReverse = 167 (метод не включён), webapi/Reverse = 296
     * (для P2PTRANSFER отправитель не может сделать Reverse). На тесте возвращаем
     * деньги с Кубышки на тестовую карту / СБП — Anna подтвердила, что вывод доступен.
     */
    private Optional<String> refundViaPiggyPayout(String sdRef, BigDecimal amountRub, UUID dealId,
                                                  Optional<Long> piggyKop, String uniqueKey) {
        BigDecimal amt = amountRub == null ? BigDecimal.ZERO : amountRub.setScale(2, RoundingMode.HALF_UP);
        Optional<Long> liveKop = piggyKop.isPresent() ? piggyKop : client.getBalanceKopecks(sdRef);
        if (liveKop.isEmpty() || liveKop.get() <= 0) {
            log.warn("Paygine refund skip: piggy missing/empty sd_ref={} code={} — no payout Register",
                    sdRef, client.lastErrorCode());
            return liveKop.isPresent() && liveKop.get() <= 0
                    ? Optional.of("piggy-empty")
                    : Optional.empty();
        }
        BigDecimal piggy = PaygineKubyshkaClient.fromKopecks(liveKop.get());
        if (amt.compareTo(BigDecimal.ZERO) <= 0 || piggy.compareTo(amt) < 0) {
            amt = piggy;
        }
        if (amt.compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.of("piggy-empty");
        }
        String uk = uniqueKey != null && !uniqueKey.isBlank() ? uniqueKey : uniqueKey(dealId, "rfc");
        DealEscrow escrow = dealEscrowRepository.findByDealId(dealId).orElse(null);
        UUID payerId = escrow != null ? escrow.getPayerUserId() : null;
        if (payerId == null) {
            Deal deal = dealRepository.findById(dealId).orElse(null);
            payerId = deal != null ? deal.getTenantId() : null;
        }
        if (sbpPayoutConfigured() && payerId != null) {
            Optional<InstantPayoutService.Dest> sbp = instantPayoutService.resolveSbpDestination(payerId);
            if (sbp.isPresent()) {
                Optional<String> sbpOp = client.payOutSbp(sdRef, amt, sbp.get().raw(),
                        properties.paygineSbpBankId(), uk);
                if (sbpOp.isPresent()) {
                    log.info("Paygine refund SDPayOutSBP deal {} amount {}", dealId, amt);
                    return sbpOp;
                }
            }
            // Тест: телефон из профиля на стенде СБП не проходит (precheck 130) — пробуем номер из письма Paygine.
            if (properties.paygineTestApi()) {
                Optional<String> testSbp = client.payOutSbp(sdRef, amt, properties.paygineTestSbpPhone(),
                        properties.paygineSbpBankId(), uk);
                if (testSbp.isPresent()) {
                    log.info("Paygine refund SDPayOutSBP test-phone deal {} amount {}", dealId, amt);
                    return testSbp;
                }
            }
        }
        CardPaymentsService.PayginePayoutDest dest = resolveRefundDest(dealId);
        if (dest != null && dest.canPayout() && cardOutAllowed(amt)) {
            log.warn("Paygine refund SDPayOut to payer last4={} deal {} amount {} after reverse code={}",
                    dest.last4(), dealId, amt, client.lastErrorCode());
            Optional<String> cardOp = client.payOutToCard(sdRef, amt, dest.pan(), dest.token(), uk);
            if (cardOp.isPresent()) {
                return cardOp;
            }
        } else if (dest != null && dest.canPayout() && !cardOutAllowed(amt)) {
            log.warn("Paygine refund skip card last4={} amount {} < card payout min", dest.last4(), amt);
            failReason("Возврат на карту от " + financeProperties.cardPayoutMinRub().toPlainString()
                    + " ₽. Нужен СБП у плательщика.");
        }
        // СБП-оплата в кубышку не даёт pan/token заказа; на тесте возвращаем на официальную MIR ····0007.
        // Новый unique_key: предыдущий SDPayOut с битым token мог «сжечь» dfull в Registered.
        if (properties.paygineTestApi()) {
            String testPan = properties.paygineTestPayoutPan();
            String testUk = uk != null && uk.length() < 60 ? uk + "t" : uniqueKey(dealId, "dft");
            log.warn("Paygine refund fallback test PAN deal {} amount {} key={}", dealId, amt, testUk);
            Optional<String> testOp = client.payOutToCard(sdRef, amt, testPan, null, testUk);
            if (testOp.isPresent()) {
                return testOp;
            }
        } else if (dest == null || !dest.canPayout()) {
            log.warn("Paygine refund aborted: no payer card/SBP for deal {}", dealId);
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
                String pan = cardPaymentsService.resolveTestPanForLast4(last4).orElse(null);
                if (pan == null && card != null) {
                    String digits = panDigits(card.panMasked());
                    if (digits.length() >= 16) {
                        pan = digits;
                    }
                }
                String token = info.get().token();
                CardPaymentsService.PayginePayoutDest dest =
                        new CardPaymentsService.PayginePayoutDest(last4, pan, token);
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
                String pan = charge.get().testPan();
                if (pan == null || pan.replaceAll("\\D", "").length() < 16) {
                    pan = cardPaymentsService.resolveTestPanForLast4(charge.get().last4()).orElse(null);
                }
                CardPaymentsService.PayginePayoutDest dest = new CardPaymentsService.PayginePayoutDest(
                        charge.get().last4(), pan, charge.get().token());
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

    /** SDPurchase комиссии площадки (guest + hold + host). unique_key f0 — тот же, что у первого сплита. */
    public boolean capturePlatformFee(UUID dealId, BigDecimal amountRub) {
        return capturePlatformFee(dealId, amountRub, "f0");
    }

    public boolean capturePlatformFee(UUID dealId, BigDecimal amountRub, String uniqueKind) {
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
        String kind = uniqueKind == null || uniqueKind.isBlank() ? "f0" : uniqueKind;
        boolean ok = client.purchaseFromPiggy(sdRef, amountRub.setScale(2, RoundingMode.HALF_UP),
                uniqueKey(dealId, kind)).isPresent();
        if (!ok) {
            log.warn("Paygine platform fee SDPurchase failed deal {} amount {} err={}",
                    dealId, amountRub, client.lastError());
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
        String id = properties.paygineSbpBankId();
        return id != null && !id.isBlank();
    }

    /** Карта out: min 30 ₽ до 3000. На test.best2pay.net порог не режем. */
    private boolean cardOutAllowed(BigDecimal amount) {
        if (properties.paygineTestApi()) {
            return true;
        }
        return financeProperties.cardPayoutAllowed(amount);
    }

    private boolean payoutToBeneficiary(String sdRef, BigDecimal amount, UUID userId, String uniqueKey, String purpose) {
        if (userId == null) {
            log.warn("Paygine payout: no beneficiary user sd_ref={}", sdRef);
            return false;
        }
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
            }
        }
        if (sbpPayoutConfigured()) {
            if (ben.isPresent()) {
                UserBeneficiary b = ben.get();
                String type = b.getPayoutType() != null ? b.getPayoutType().trim().toLowerCase() : "";
                if ("sbp".equals(type) && b.getPayoutDestination() != null) {
                    Optional<String> op = client.payOutSbp(sdRef, amount, b.getPayoutDestination(),
                            properties.paygineSbpBankId(), uniqueKey);
                    if (op.isPresent()) {
                        return true;
                    }
                }
            }
            Optional<InstantPayoutService.Dest> sbp = instantPayoutService.resolveSbpDestination(userId);
            if (sbp.isPresent()) {
                Optional<String> op = client.payOutSbp(sdRef, amount, sbp.get().raw(),
                        properties.paygineSbpBankId(), uniqueKey);
                if (op.isPresent()) {
                    return true;
                }
            }
        }
        if (!cardOutAllowed(amount)) {
            log.warn("Paygine card payout blocked user {} amount {} < min {}",
                    userId, amount, financeProperties.cardPayoutMinRub());
            failReason("Вывод на карту от " + financeProperties.cardPayoutMinRub().toPlainString()
                    + " ₽ (min 30 ₽ у Paygine). Укажите СБП.");
            return false;
        }
        Optional<CardPaymentsService.PayginePayoutDest> bound = cardPaymentsService.resolvePayginePayoutDest(userId)
                .filter(d -> !CardPaymentsService.isBlockedPayoutLast4(d.last4()));
        if (bound.isPresent()) {
            CardPaymentsService.PayginePayoutDest destCard = bound.get();
            log.info("Paygine payout user {} last4={} token={} via bound card",
                    userId, destCard.last4(), destCard.token() != null && !destCard.token().isBlank());
            boolean ok = client.payOutToCard(sdRef, amount, destCard.pan(), destCard.token(), uniqueKey).isPresent();
            if (!ok) {
                log.warn("Paygine SDPayOut to bound last4={} failed: {}",
                        destCard.last4(), client.lastError());
                failReason(client.lastError());
            }
            return ok;
        }
        if (ben.isPresent()) {
            UserBeneficiary b = ben.get();
            String type = b.getPayoutType() != null ? b.getPayoutType().trim().toLowerCase() : "";
            if ("card".equals(type) && isOfficialTestPan(b.getPayoutDestination())) {
                Optional<String> op = client.payOutCard(sdRef, amount,
                        CardPaymentsService.PAYGINE_TEST_PAN, null, uniqueKey);
                if (op.isPresent()) {
                    return true;
                }
            }
        }
        Optional<InstantPayoutService.Dest> dest = instantPayoutService.resolveDestination(userId);
        if (dest.isPresent() && "card".equals(dest.get().type()) && isOfficialTestPan(dest.get().raw())) {
            Optional<String> op = client.payOutCard(sdRef, amount,
                    CardPaymentsService.PAYGINE_TEST_PAN, null, uniqueKey);
            if (op.isPresent()) {
                return true;
            }
        }
        log.warn("Paygine payout failed: no card/SBP/account for user {} amount {}", userId, amount);
        failReason("Нет привязанной карты или реквизитов у получателя для выплаты из Кубышки");
        return false;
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

    private static boolean isOfficialTestPan(String raw) {
        return CardPaymentsService.PAYGINE_TEST_PAN.equals(panDigits(raw));
    }

    private static BigDecimal nz(BigDecimal b) {
        return b != null ? b : BigDecimal.ZERO;
    }

    private static String nzStr(String s) {
        return s != null ? s.trim() : "";
    }
}
