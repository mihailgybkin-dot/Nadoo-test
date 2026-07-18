package com.solvehelp.platform.payment;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.service.BeneficiaryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Эскроу через номинальный счёт Сбера.
 * Приём оплаты — через ЮKassa (агрегатор); hold/settle/refund — через API Сбера.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SberNominalEscrowProvider implements EscrowPaymentProvider {

    public static final String METADATA_FLOW = "nominal_escrow";

    private final EscrowPaymentProperties properties;
    private final SberNominalAccountClient sberClient;
    private final YooKassaClient yooKassaClient;
    private final BeneficiaryService beneficiaryService;
    private final UserRepository userRepository;

    @Override
    public String providerId() {
        return "sber";
    }

    @Override
    public boolean isConfigured() {
        return properties.enabled() && (sberClient.isConfigured() || yooKassaClient.isConfigured());
    }

    @Override
    public boolean isStubMode() {
        return properties.enabled()
                && !sberClient.isConfigured()
                && (properties.stubEnabled() || yooKassaClient.isStubMode());
    }

    @Override
    public Optional<HoldResult> createHold(UUID dealId, UUID payerUserId, BigDecimal amountRub,
                                           String returnUrl, String description, Map<String, String> metadata) {
        if (!properties.enabled()) {
            return Optional.empty();
        }
        amountRub = amountRub.setScale(2, RoundingMode.HALF_UP);
        UUID beneficiaryUserId = parseUuid(metadata != null ? metadata.get("beneficiary_user_id") : null);

        String externalDealId = null;
        if (sberClient.isConfigured() || sberClient.isStubMode()) {
            String sberBenId = beneficiaryUserId != null
                    ? beneficiaryService.sberBeneficiaryId(beneficiaryUserId).orElse(null)
                    : null;
            Map<String, String> dealMeta = metadata != null ? new HashMap<>(metadata) : new HashMap<>();
            dealMeta.put("deal_id", dealId.toString());
            dealMeta.put("payer_id", payerUserId.toString());
            Optional<SberNominalAccountClient.DealResult> deal = sberClient.createDeal(
                    dealId, beneficiaryUserId, sberBenId, amountRub, dealMeta);
            if (deal.isEmpty() && sberClient.isConfigured()) {
                return Optional.empty();
            }
            externalDealId = deal.map(SberNominalAccountClient.DealResult::externalDealId).orElse(null);
        }

        Map<String, String> payMeta = new HashMap<>();
        payMeta.put("deal_id", dealId.toString());
        payMeta.put("flow", METADATA_FLOW);
        payMeta.put("payer_id", payerUserId.toString());
        if (beneficiaryUserId != null) {
            payMeta.put("beneficiary_user_id", beneficiaryUserId.toString());
        }
        if (externalDealId != null) {
            payMeta.put("external_deal_id", externalDealId);
        }
        if (metadata != null) {
            metadata.forEach((k, v) -> {
                if (v != null && !payMeta.containsKey(k)) {
                    payMeta.put(k, v);
                }
            });
        }
        if (!payMeta.containsKey("customer_email") && !payMeta.containsKey("customer_phone")) {
            User payer = userRepository.findById(payerUserId).orElse(null);
            if (payer != null) {
                if (payer.getEmail() != null && !payer.getEmail().isBlank()) {
                    payMeta.put("customer_email", payer.getEmail().trim());
                }
                if (payer.getPhone() != null && !payer.getPhone().isBlank()) {
                    payMeta.put("customer_phone", payer.getPhone().trim());
                }
            }
        }
        if (description != null && !payMeta.containsKey("receipt_description")) {
            payMeta.put("receipt_description", description.length() > 128
                    ? description.substring(0, 128) : description);
        }

        Optional<YooKassaClient.YooKassaPaymentResult> payment = yooKassaClient.createPayment(
                amountRub, returnUrl, description, payMeta);
        if (payment.isEmpty()) {
            if (isStubMode()) {
                String stubId = "sber-stub-hold-" + dealId;
                return Optional.of(new HoldResult(stubId, returnUrl, "held", externalDealId));
            }
            return Optional.empty();
        }
        YooKassaClient.YooKassaPaymentResult p = payment.get();
        return Optional.of(new HoldResult(p.paymentId(), p.confirmationUrl(), "pending_payment", externalDealId));
    }

    @Override
    public Optional<SettlementResult> captureAndSettle(UUID dealId, UUID beneficiaryUserId,
                                                      BigDecimal grossRub, BigDecimal commissionRub,
                                                      String description) {
        grossRub = grossRub.setScale(2, RoundingMode.HALF_UP);
        commissionRub = commissionRub != null ? commissionRub.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        BigDecimal net = grossRub.subtract(commissionRub).max(BigDecimal.ZERO);

        String sberBenId = beneficiaryService.sberBeneficiaryId(beneficiaryUserId).orElse(null);
        if (sberBenId == null && sberClient.isConfigured()) {
            log.warn("Settlement blocked: beneficiary {} not registered in Sber", beneficiaryUserId);
            return Optional.empty();
        }

        String externalDealId = null; // caller passes via EscrowPaymentService from deal_escrow row
        Optional<SberNominalAccountClient.SettlementResult> result = sberClient.executeDeal(
                externalDealId != null ? externalDealId : "deal-" + dealId,
                sberBenId, net, commissionRub,
                beneficiaryService.sberPayerProfile(beneficiaryUserId).orElse(null));
        if (result.isPresent()) {
            return Optional.of(new SettlementResult(result.get().externalSettlementId(), result.get().status()));
        }
        if (isStubMode()) {
            return Optional.of(new SettlementResult("sber-stub-settle-" + dealId, "succeeded"));
        }
        return Optional.empty();
    }

    /**
     * Исполнение с известным external_deal_id (из deal_escrow).
     */
    public Optional<SettlementResult> captureAndSettleWithExternalDeal(String externalDealId, UUID dealId,
                                                                       UUID fundOwnerUserId, UUID payeeUserId,
                                                                       BigDecimal grossRub, BigDecimal commissionRub) {
        grossRub = grossRub.setScale(2, RoundingMode.HALF_UP);
        commissionRub = commissionRub != null ? commissionRub.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        BigDecimal net = grossRub.subtract(commissionRub).max(BigDecimal.ZERO);
        String sberFundOwnerId = fundOwnerUserId != null
                ? beneficiaryService.sberBeneficiaryId(fundOwnerUserId).orElse(null)
                : null;
        if (sberFundOwnerId == null && sberClient.isConfigured()) {
            return Optional.empty();
        }
        String dealRef = externalDealId != null && !externalDealId.isBlank()
                ? externalDealId : "deal-" + dealId;
        Optional<SberNominalAccountClient.SettlementResult> result =
                sberClient.executeDeal(dealRef, sberFundOwnerId, net, commissionRub,
                        payeeUserId != null
                                ? beneficiaryService.sberPayerProfile(payeeUserId).orElse(null)
                                : null);
        if (result.isPresent()) {
            return Optional.of(new SettlementResult(result.get().externalSettlementId(), result.get().status()));
        }
        if (isStubMode()) {
            return Optional.of(new SettlementResult("sber-stub-settle-" + dealId, "succeeded"));
        }
        return Optional.empty();
    }

    @Override
    public Optional<RefundResult> refund(UUID dealId, BigDecimal amountRub, String reason) {
        return refundWithExternalDeal(null, dealId, null, amountRub, reason);
    }

    public Optional<RefundResult> refundWithExternalDeal(String externalDealId, UUID dealId,
                                                          UUID beneficiaryUserId,
                                                          BigDecimal amountRub, String reason) {
        String dealRef = externalDealId != null && !externalDealId.isBlank()
                ? externalDealId : "deal-" + dealId;
        String sberBenId = beneficiaryUserId != null
                ? beneficiaryService.sberBeneficiaryId(beneficiaryUserId).orElse(null)
                : null;
        Optional<SberNominalAccountClient.RefundResult> result =
                sberClient.refundDeal(dealRef, sberBenId, amountRub, reason);
        if (result.isPresent()) {
            return Optional.of(new RefundResult(result.get().externalRefundId(), result.get().status()));
        }
        if (isStubMode()) {
            return Optional.of(new RefundResult("sber-stub-refund-" + dealId, "succeeded"));
        }
        return Optional.empty();
    }

    @Override
    public Optional<PayoutResult> payoutToUser(UUID userId, BigDecimal amountRub,
                                                String destinationType, String destination, String description) {
        Optional<String> sberBenId = beneficiaryService.sberBeneficiaryId(userId);
        if (sberBenId.isEmpty() && sberClient.isConfigured()) {
            return Optional.empty();
        }
        Optional<SberNominalAccountClient.PayoutResult> result = sberClient.payoutFromNominal(
                sberBenId.orElse(userId.toString()), amountRub, destinationType, destination, description,
                beneficiaryService.sberPayerProfile(userId).orElse(null));
        if (result.isPresent()) {
            return Optional.of(new PayoutResult(result.get().externalPayoutId(), result.get().status()));
        }
        if (isStubMode()) {
            return Optional.of(new PayoutResult("sber-stub-payout-" + userId, "succeeded"));
        }
        return Optional.empty();
    }

    private static UUID parseUuid(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
