package com.solvehelp.platform.payment.paygine;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import com.solvehelp.platform.domain.DealEscrow;
import com.solvehelp.platform.repository.DealEscrowRepository;
import com.solvehelp.platform.service.CardPaymentsService;
import com.solvehelp.platform.service.EscrowPaymentService;
import com.solvehelp.platform.service.SubscriptionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.w3c.dom.Document;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Колбэки Best2Pay: XML POST, ответ text/plain {@code ok}.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PaygineEscrowWebhookService {

    private final EscrowPaymentProperties properties;
    private final EscrowPaymentService escrowPaymentService;
    private final DealEscrowRepository dealEscrowRepository;
    private final CardPaymentsService cardPaymentsService;
    private final SubscriptionService subscriptionService;

    public enum Result {
        OK,
        BAD_SIGNATURE,
        IGNORED
    }

    public Result handleRaw(String rawBody) {
        if (!properties.paygineConfigured()) {
            return Result.IGNORED;
        }
        Optional<Document> parsed = PaygineXml.parse(rawBody);
        if (parsed.isEmpty()) {
            log.warn("Paygine webhook: not XML, bytes={}", rawBody == null ? 0 : rawBody.length());
            return Result.IGNORED;
        }
        Document doc = parsed.get();
        if (!PaygineXml.signatureValid(doc, properties.payginePassword())) {
            log.warn("Paygine webhook: bad signature root={}", PaygineXml.rootName(doc));
            return Result.BAD_SIGNATURE;
        }
        String root = PaygineXml.rootName(doc);
        if ("SdBalanceChange".equalsIgnoreCase(root)) {
            return handleBalanceChange(doc);
        }
        return handleOperation(doc);
    }

    private Result handleOperation(Document doc) {
        String state = first(PaygineXml.child(doc, "state"), PaygineXml.child(doc, "operation_state"));
        String orderState = PaygineXml.child(doc, "order_state");
        String reason = PaygineXml.child(doc, "reason_code");
        String orderId = first(PaygineXml.child(doc, "order_id"), PaygineXml.child(doc, "id"));
        String reference = PaygineXml.child(doc, "reference");
        boolean approved = "APPROVED".equalsIgnoreCase(state)
                && (reason.isBlank() || "1".equals(reason));
        boolean completed = orderState.isBlank()
                || "COMPLETED".equalsIgnoreCase(orderState)
                || "AUTHORIZED".equalsIgnoreCase(orderState);
        if (!approved || !completed) {
            log.info("Paygine webhook op skipped state={} order_state={} reason={} order={}",
                    state, orderState, reason, orderId);
            return Result.OK;
        }
        if (completeCardBindFromWebhook(doc)) {
            return Result.OK;
        }
        if (reference.startsWith("sub-") && reference.length() > 4) {
            try {
                subscriptionService.activateFromPayment(UUID.fromString(reference.substring(4)), orderId);
            } catch (IllegalArgumentException ex) {
                log.warn("Paygine webhook: bad subscription reference {}", reference);
            }
            return Result.OK;
        }
        Optional<DealEscrow> escrow = resolveEscrow(reference, orderId, PaygineXml.child(doc, "sd_ref"));
        if (escrow.isEmpty()) {
            log.info("Paygine webhook: no escrow for ref={} order={}", reference, orderId);
            return Result.OK;
        }
        DealEscrow e = escrow.get();
        if (!isPaygineEscrow(e)) {
            return Result.OK;
        }
        String paymentId = !PaygineXml.child(doc, "order_id").isBlank()
                ? PaygineXml.child(doc, "order_id")
                : e.getExternalPaymentId();
        // Debit/AUTHORIZE → только холд на карте (authorized). Complete/Purchase → деньги в Кубышке (held).
        // Пустой order_state после 3DS раньше давал held → SDPayOut 245 без SDComplete.
        String opType = PaygineXml.child(doc, "type");
        String typeUp = opType == null ? "" : opType.trim().toUpperCase(Locale.ROOT);
        boolean authorizeOp = typeUp.contains("AUTHORIZE") && !typeUp.contains("COMPLETE");
        String holdStatus;
        if ("AUTHORIZED".equalsIgnoreCase(orderState) || authorizeOp) {
            holdStatus = "authorized";
        } else {
            holdStatus = "held";
        }
        escrowPaymentService.onHoldSucceeded(e.getDealId(), paymentId, holdStatus);
        // Второй платёж (залог на акте) по тому же sd_ref.
        escrowPaymentService.markDepositPaidIfPending(e.getDealId());
        String pan = first(
                PaygineXml.descendant(doc, "pan"),
                first(PaygineXml.descendant(doc, "pan4"), PaygineXml.child(doc, "pan")));
        if (!pan.isBlank()) {
            escrowPaymentService.savePayginePayerCard(e.getDealId(), pan);
        }
        return Result.OK;
    }

    private Result handleBalanceChange(Document doc) {
        String opState = PaygineXml.child(doc, "operation_state");
        if (!"APPROVED".equalsIgnoreCase(opState)) {
            return Result.OK;
        }
        String impact = PaygineXml.child(doc, "impact");
        // Пополнение Кубышки — impact > 0
        if (impact.startsWith("-")) {
            return Result.OK;
        }
        String sdRef = PaygineXml.child(doc, "sd_ref");
        if (completeCardBindFromWebhook(doc)) {
            return Result.OK;
        }
        Optional<DealEscrow> escrow = resolveEscrow(sdRef, null, sdRef);
        if (escrow.isEmpty() || !isPaygineEscrow(escrow.get())) {
            return Result.OK;
        }
        escrowPaymentService.onHoldSucceeded(escrow.get().getDealId(), escrow.get().getExternalPaymentId());
        escrowPaymentService.markDepositPaidIfPending(escrow.get().getDealId());
        return Result.OK;
    }

    private boolean completeCardBindFromWebhook(Document doc) {
        String reference = PaygineXml.child(doc, "reference");
        String sdRef = PaygineXml.child(doc, "sd_ref");
        String orderId = first(PaygineXml.child(doc, "order_id"), PaygineXml.child(doc, "id"));
        Optional<UUID> userId = CardPaymentsService.parseCardBindUserId(reference)
                .or(() -> CardPaymentsService.parseCardBindUserId(sdRef));
        if (userId.isEmpty() || orderId.isBlank()) {
            return false;
        }
        try {
            String pan = first(
                    PaygineXml.descendant(doc, "pan"),
                    first(PaygineXml.descendant(doc, "pan4"), PaygineXml.child(doc, "pan")));
            Map<String, Object> saved = cardPaymentsService.completePaygineBind(userId.get(), orderId, pan);
            log.info("Paygine card bind webhook user {} order {} attached={}",
                    userId.get(), orderId, saved.get("attached"));
            return true;
        } catch (Exception e) {
            log.warn("Paygine card bind webhook failed order {}: {}", orderId, e.getMessage());
            return true;
        }
    }

    private Optional<DealEscrow> resolveEscrow(String reference, String orderId, String sdRef) {
        UUID dealId = parseUuid(reference);
        if (dealId == null) {
            dealId = parseUuid(sdRef);
        }
        if (dealId != null) {
            Optional<DealEscrow> byDeal = dealEscrowRepository.findByDealId(dealId);
            if (byDeal.isPresent()) {
                return byDeal;
            }
        }
        if (orderId != null && !orderId.isBlank()) {
            Optional<DealEscrow> byPay = dealEscrowRepository.findByExternalPaymentId(orderId);
            if (byPay.isPresent()) {
                return byPay;
            }
        }
        if (sdRef != null && !sdRef.isBlank()) {
            return dealEscrowRepository.findByExternalDealId(sdRef);
        }
        return Optional.empty();
    }

    private boolean isPaygineEscrow(DealEscrow e) {
        String pid = e.getProviderId();
        if (pid == null || pid.isBlank()) {
            String p = properties.provider() == null ? "" : properties.provider().trim().toLowerCase(Locale.ROOT);
            return "paygine".equals(p) || "best2pay".equals(p) || "kubyshka".equals(p);
        }
        String n = pid.trim().toLowerCase(Locale.ROOT);
        return "paygine".equals(n) || "best2pay".equals(n) || "kubyshka".equals(n);
    }

    private static String first(String a, String b) {
        return a != null && !a.isBlank() ? a : (b == null ? "" : b);
    }

    private static UUID parseUuid(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(s.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
