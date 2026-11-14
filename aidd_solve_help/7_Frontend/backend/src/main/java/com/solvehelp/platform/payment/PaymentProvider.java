package com.solvehelp.platform.payment;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;

/**
 * Абстракция платёжного провайдера (ЮKassa и т.п.).
 *
 * Реализация: {@link YooKassaPaymentProvider}.
 * TODO(owner): подключить ЮKassa — заполнить env YUKASSA_SHOP_ID, YUKASSA_SECRET_KEY, YUKASSA_WEBHOOK_SECRET.
 */
public interface PaymentProvider {

    /** Провайдер настроен реальными ключами и готов проводить платежи. */
    boolean isConfigured();

    /** Stub-режим (только dev-профиль): платежи имитируются без реального провайдера. */
    boolean isStubMode();

    /**
     * Создать платёж на пополнение/оплату. Возвращает id платежа и URL подтверждения (redirect).
     */
    Optional<CreatedPayment> createPayment(BigDecimal amountRub,
                                           String returnUrl,
                                           String description,
                                           Map<String, String> metadata);

    /**
     * Создать выплату (payout) на карту/СБП.
     *
     * @param destinationType "card" | "sbp"
     * @param destination     номер карты / телефон СБП
     */
    Optional<CreatedPayout> createPayout(BigDecimal amountRub,
                                         String destinationType,
                                         String destination,
                                         String description,
                                         Map<String, String> metadata);

    /** Текущий статус платежа у провайдера: "succeeded", "pending", "canceled" и т.п. */
    Optional<String> checkPaymentStatus(String paymentId);

    /** Сохранённая карта из успешного платежа (если save_payment_method). */
    default Optional<SavedPaymentMethod> extractSavedPaymentMethod(String paymentId) {
        return Optional.empty();
    }

    /** Подтвердить холд (полное или частичное списание). amountRub=null — вся сумма. */
    default boolean capturePayment(String paymentId, BigDecimal amountRub) {
        return false;
    }

    /** Отменить холд / платёж. */
    default boolean cancelPayment(String paymentId) {
        return false;
    }

    /** Источник webhook-запроса доверенный (IP из официальных диапазонов провайдера). */
    boolean isTrustedWebhookSource(String remoteIp);

    record CreatedPayment(String paymentId, String confirmationUrl) {}

    record CreatedPayout(String payoutId, String status) {}

    record SavedPaymentMethod(String id, String type, String last4, String title) {}
}
