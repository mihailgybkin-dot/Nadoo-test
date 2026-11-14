package com.solvehelp.platform.payment;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Эскроу через номинальный счёт (Modulbank и др.).
 * Клиентские средства не проходят через расчётный счёт ИП; комиссия платформы — отдельным переводом.
 */
public interface EscrowPaymentProvider {

    String providerId();

    boolean isConfigured();

    /** Dev: имитация hold без API банка. */
    boolean isStubMode();

    /**
     * Создать hold под сделку на номинальном счёте.
     *
     * @return payment_id / external_id для webhook и redirect
     */
    Optional<HoldResult> createHold(UUID dealId, UUID payerUserId, BigDecimal amountRub,
                                    String returnUrl, String description, Map<String, String> metadata);

    /** Завершение: net получателю + commission на ИП. */
    Optional<SettlementResult> captureAndSettle(UUID dealId, UUID beneficiaryUserId,
                                                 BigDecimal grossRub, BigDecimal commissionRub,
                                                 String description);

    /** Отмена / спор: возврат плательщику. */
    Optional<RefundResult> refund(UUID dealId, BigDecimal amountRub, String reason);

    /** Вывод заработанного исполнителю (не эскроу). */
    Optional<PayoutResult> payoutToUser(UUID userId, BigDecimal amountRub,
                                       String destinationType, String destination, String description);

    record HoldResult(String externalPaymentId, String confirmationUrl, String status, String externalDealId,
                      String autoPostAction, Map<String, String> autoPostFields) {
        public HoldResult(String externalPaymentId, String confirmationUrl, String status, String externalDealId) {
            this(externalPaymentId, confirmationUrl, status, externalDealId, null, null);
        }

        public HoldResult(String externalPaymentId, String confirmationUrl, String status) {
            this(externalPaymentId, confirmationUrl, status, null, null, null);
        }

        public boolean hasAutoPost() {
            return autoPostAction != null && !autoPostAction.isBlank()
                    && autoPostFields != null && !autoPostFields.isEmpty();
        }
    }

    record SettlementResult(String externalSettlementId, String status) {}

    record RefundResult(String externalRefundId, String status) {}

    record PayoutResult(String externalPayoutId, String status) {}
}
