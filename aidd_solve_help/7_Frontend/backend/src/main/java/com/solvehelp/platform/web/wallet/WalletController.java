package com.solvehelp.platform.web.wallet;

import com.solvehelp.platform.service.WalletPaymentsService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/**
 * Пополнение и вывод средств кошелька.
 * Реальный платёжный провайдер подключается через интерфейс PaymentProvider
 * (env: YUKASSA_SHOP_ID, YUKASSA_SECRET_KEY, YUKASSA_WEBHOOK_SECRET).
 */
@RestController
@RequestMapping("/wallet")
@RequiredArgsConstructor
public class WalletController {

    private final WalletPaymentsService walletPaymentsService;

    @GetMapping("/card")
    public ResponseEntity<?> card(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(walletPaymentsService.walletCardInfo(userId));
    }

    /** Создать заявку на пополнение → confirmation_url платёжного провайдера. */
    @PostMapping("/top-up")
    public ResponseEntity<?> topUp(@AuthenticationPrincipal UUID userId,
                                   @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        if (walletPaymentsService.topUpDisabled()) {
            return ResponseEntity.status(503).body(Map.of(
                    "error", "topup_disabled",
                    "message", "Пополнение кошелька отключено. Оплата — при создании сделки через номинальный счёт Сбера (ЮKassa)."));
        }
        if (!walletPaymentsService.paymentsAvailable()) {
            return ResponseEntity.status(503).body(Map.of(
                    "error", "payments_unavailable",
                    "message", "Платёжный сервис пока не подключён. Пополнение станет доступно позже."));
        }
        BigDecimal amount = parseAmount(body.get("amount_rub"));
        if (amount == null
                || amount.compareTo(WalletPaymentsService.MIN_TOP_UP_RUB) < 0
                || amount.compareTo(WalletPaymentsService.MAX_TOP_UP_RUB) > 0) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_amount",
                    "message", "Сумма пополнения: от " + WalletPaymentsService.MIN_TOP_UP_RUB
                            + " до " + WalletPaymentsService.MAX_TOP_UP_RUB + " ₽"));
        }
        return walletPaymentsService.createTopUp(userId, amount)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(503).body(Map.of(
                        "error", "payment_create_failed",
                        "message", "Не удалось создать платёж. Убедитесь, что в профиле указан email или телефон (нужны для чека), и попробуйте снова.")));
    }

    /** Создать заявку на вывод средств (sbp | card). Сумма удерживается с баланса сразу. */
    @PostMapping("/withdraw")
    public ResponseEntity<?> withdraw(@AuthenticationPrincipal UUID userId,
                                      @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        BigDecimal amount = parseAmount(body.get("amount_rub"));
        String type = body.get("destination_type") != null ? body.get("destination_type").toString() : null;
        String destination = body.get("destination") != null ? body.get("destination").toString() : null;
        if (amount == null || amount.compareTo(WalletPaymentsService.MIN_PAYOUT_RUB) < 0) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_amount",
                    "message", "Минимальная сумма вывода — " + WalletPaymentsService.MIN_PAYOUT_RUB + " ₽"));
        }
        return walletPaymentsService.createPayoutRequest(userId, amount, type, destination)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.badRequest().body(Map.of(
                        "error", "payout_create_failed",
                        "message", "Не удалось создать заявку: проверьте сумму, реквизиты и доступный баланс.")));
    }

    /**
     * Вывод ребёнка на карту/СБП, привязанные родителем. Body: amount_rub.
     * Надлики не выводятся — только рубли с семейных заданий.
     */
    @PostMapping("/child-withdraw")
    public ResponseEntity<?> childWithdraw(@AuthenticationPrincipal UUID userId,
                                           @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        BigDecimal amount = parseAmount(body.get("amount_rub"));
        if (amount == null || amount.compareTo(WalletPaymentsService.MIN_PAYOUT_RUB) < 0) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid_amount",
                    "message", "Минимальная сумма вывода — " + WalletPaymentsService.MIN_PAYOUT_RUB + " ₽"));
        }
        return walletPaymentsService.createChildPayoutRequest(userId, amount)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.badRequest().body(Map.of(
                        "error", "child_payout_failed",
                        "message", "Вывод недоступен: нужна карта от родителя, сумма ≥ "
                                + WalletPaymentsService.MIN_PAYOUT_RUB + " ₽ и достаточный рублёвый баланс.")));
    }

    /** Отменить свою заявку на вывод (только pending). */
    @PostMapping("/withdraw/{id}/cancel")
    public ResponseEntity<?> cancelWithdraw(@AuthenticationPrincipal UUID userId, @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        if (!walletPaymentsService.cancelPayoutRequest(userId, id)) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "cancel_failed",
                    "message", "Заявку нельзя отменить (уже обработана или не найдена)."));
        }
        return ResponseEntity.ok(Map.of("ok", true));
    }

    /** История заявок пользователя: пополнения и выводы. */
    @GetMapping("/requests")
    public ResponseEntity<Map<String, Object>> requests(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(walletPaymentsService.listRequests(userId));
    }

    private static BigDecimal parseAmount(Object v) {
        if (v == null) return null;
        try {
            return new BigDecimal(v.toString().trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
