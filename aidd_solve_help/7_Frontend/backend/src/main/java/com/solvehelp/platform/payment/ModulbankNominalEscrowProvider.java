package com.solvehelp.platform.payment;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Интеграция с номинальным счётом Modulbank.
 * TODO(owner): после получения API — реализовать POST hold/capture/refund/payout.
 * Документация Modulbank marketplace/nominal — подключить по договору.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ModulbankNominalEscrowProvider implements EscrowPaymentProvider {

    private final EscrowPaymentProperties properties;

    @Override
    public String providerId() {
        return "modulbank";
    }

    @Override
    public boolean isConfigured() {
        return properties.enabled() && properties.modulbankConfigured();
    }

    @Override
    public boolean isStubMode() {
        return properties.enabled() && !isConfigured() && properties.stubEnabled();
    }

    @Override
    public Optional<HoldResult> createHold(UUID dealId, UUID payerUserId, BigDecimal amountRub,
                                           String returnUrl, String description, Map<String, String> metadata) {
        if (!properties.enabled()) {
            log.warn("Escrow disabled — hold unavailable for deal {}", dealId);
            return Optional.empty();
        }
        if (isStubMode()) {
            String stubId = "modulbank-stub-hold-" + dealId;
            log.warn("Modulbank escrow STUB hold deal {} amount {} RUB", dealId, amountRub);
            return Optional.of(new HoldResult(stubId, returnUrl, "held"));
        }
        if (!isConfigured()) {
            log.warn("Modulbank not configured — fill MODULBANK_ESCROW_API_URL, MODULBANK_ESCROW_API_KEY, MODULBANK_NOMINAL_ACCOUNT_ID");
            return Optional.empty();
        }
        // TODO(owner): Modulbank API — create payment hold on nominal account
        log.error("Modulbank createHold not implemented yet for deal {}", dealId);
        return Optional.empty();
    }

    @Override
    public Optional<SettlementResult> captureAndSettle(UUID dealId, UUID beneficiaryUserId,
                                                      BigDecimal grossRub, BigDecimal commissionRub,
                                                      String description) {
        if (isStubMode()) {
            return Optional.of(new SettlementResult("modulbank-stub-settle-" + dealId, "succeeded"));
        }
        if (!isConfigured()) {
            return Optional.empty();
        }
        // TODO(owner): Modulbank API — split settlement
        log.error("Modulbank captureAndSettle not implemented for deal {}", dealId);
        return Optional.empty();
    }

    @Override
    public Optional<RefundResult> refund(UUID dealId, BigDecimal amountRub, String reason) {
        if (isStubMode()) {
            return Optional.of(new RefundResult("modulbank-stub-refund-" + dealId, "succeeded"));
        }
        if (!isConfigured()) {
            return Optional.empty();
        }
        // TODO(owner): Modulbank API — refund to payer
        log.error("Modulbank refund not implemented for deal {}", dealId);
        return Optional.empty();
    }

    @Override
    public Optional<PayoutResult> payoutToUser(UUID userId, BigDecimal amountRub,
                                                String destinationType, String destination, String description) {
        if (isStubMode()) {
            return Optional.of(new PayoutResult("modulbank-stub-payout-" + userId, "succeeded"));
        }
        if (!isConfigured()) {
            return Optional.empty();
        }
        // TODO(owner): Modulbank API — payout from nominal to beneficiary card/sbp
        log.error("Modulbank payout not implemented for user {}", userId);
        return Optional.empty();
    }
}
