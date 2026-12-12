package com.solvehelp.platform.web.wallet;

import com.solvehelp.platform.service.CardPaymentsService;
import com.solvehelp.platform.service.InstantPayoutService;
import com.solvehelp.platform.service.WalletPaymentsService;
import com.solvehelp.platform.service.WalletService;
import com.solvehelp.platform.repository.WalletLedgerEntryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Кошелёк: карта для оплаты/выплат и счётчик заработка.
 * Баланс не хранит деньги пользователей — выплаты уходят сразу на карту/СБП.
 */
@RestController
@RequestMapping("/wallet")
@RequiredArgsConstructor
public class WalletController {

    private static final ZoneId MOSCOW = ZoneId.of("Europe/Moscow");

    private final WalletPaymentsService walletPaymentsService;
    private final CardPaymentsService cardPaymentsService;
    private final WalletService walletService;
    private final InstantPayoutService instantPayoutService;
    private final WalletLedgerEntryRepository ledgerRepository;

    @GetMapping("/card")
    public ResponseEntity<?> card(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(cardPaymentsService.primaryCard(userId));
    }

    @GetMapping("/cards")
    public ResponseEntity<?> cards(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        List<Map<String, Object>> list = cardPaymentsService.listCards(userId);
        return ResponseEntity.ok(Map.of("cards", list, "count", list.size()));
    }

    @GetMapping("/sbp-banks")
    public ResponseEntity<?> sbpBanks(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(Map.of("banks", cardPaymentsService.listSbpBanks()));
    }

    @PostMapping("/sbp")
    public ResponseEntity<?> saveSbp(@AuthenticationPrincipal UUID userId,
                                     @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        String phone = body != null && body.get("phone") != null ? body.get("phone").toString() : "";
        String bankId = body != null && body.get("bank_id") != null ? body.get("bank_id").toString() : "";
        boolean makePrimary = body == null || body.get("make_primary") == null
                || Boolean.parseBoolean(body.get("make_primary").toString());
        Map<String, Object> result = cardPaymentsService.upsertSbp(userId, phone, bankId, makePrimary);
        if (result.get("error") != null) {
            return ResponseEntity.badRequest().body(result);
        }
        return ResponseEntity.ok(result);
    }

    /** Привязка карты (Best2Pay без ЮKassa; иначе 1 ₽ + сохранение способа оплаты). */
    @PostMapping("/card/bind")
    public ResponseEntity<?> bindCard(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        if (!cardPaymentsService.walletBindAvailable()) {
            return ResponseEntity.status(503).body(Map.of(
                    "error", "payments_unavailable",
                    "message", "Платёжный сервис не подключён."));
        }
        return cardPaymentsService.startBindCard(userId)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> {
                    String hint = cardPaymentsService.lastBindError();
                    return ResponseEntity.status(503).body(Map.of(
                            "error", "bind_failed",
                            "message", hint != null && !hint.isBlank()
                                    ? hint
                                    : "Не удалось начать привязку. Укажите email или телефон в профиле."));
                });
    }

    /** После возврата с формы Best2Pay: сохранить карту по order id. */
    @PostMapping("/card/bind/complete")
    public ResponseEntity<?> completeBindCard(@AuthenticationPrincipal UUID userId,
                                              @RequestBody(required = false) Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        Object raw = body != null ? body.get("order_id") : null;
        if (raw == null && body != null) {
            raw = body.get("id");
        }
        if (raw == null && body != null) {
            raw = body.get("paygine_order");
        }
        String orderId = raw == null ? "" : raw.toString().trim();
        Map<String, Object> result = cardPaymentsService.completePaygineBind(userId, orderId);
        if (result.get("error") != null) {
            return ResponseEntity.badRequest().body(result);
        }
        return ResponseEntity.ok(result);
    }

    /** Привязка СБП через форму Best2Pay SDPayInSBP (1 ₽ с возвратом). */
    @PostMapping("/sbp/bind")
    public ResponseEntity<?> bindSbp(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        if (!cardPaymentsService.walletBindAvailable()) {
            return ResponseEntity.status(503).body(Map.of(
                    "error", "payments_unavailable",
                    "message", "Платёжный сервис не подключён."));
        }
        return cardPaymentsService.startBindSbp(userId)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> {
                    String hint = cardPaymentsService.lastBindError();
                    return ResponseEntity.status(503).body(Map.of(
                            "error", "bind_failed",
                            "message", hint != null && !hint.isBlank()
                                    ? hint
                                    : "Не удалось открыть форму СБП Best2Pay."));
                });
    }

    /** После возврата с формы СБП Best2Pay: сохранить СБП по order id. */
    @PostMapping("/sbp/bind/complete")
    public ResponseEntity<?> completeBindSbp(@AuthenticationPrincipal UUID userId,
                                             @RequestBody(required = false) Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        Object raw = body != null ? body.get("order_id") : null;
        if (raw == null && body != null) {
            raw = body.get("id");
        }
        if (raw == null && body != null) {
            raw = body.get("paygine_order");
        }
        String orderId = raw == null ? "" : raw.toString().trim();
        Map<String, Object> result = cardPaymentsService.completePaygineSbpBind(userId, orderId);
        if (result.get("error") != null) {
            return ResponseEntity.badRequest().body(result);
        }
        return ResponseEntity.ok(result);
    }

    @PostMapping("/cards/{id}/primary")
    public ResponseEntity<?> setPrimary(@AuthenticationPrincipal UUID userId, @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        if (!cardPaymentsService.setPrimary(userId, id)) {
            return ResponseEntity.badRequest().body(Map.of("error", "not_found", "message", "Карта не найдена"));
        }
        return ResponseEntity.ok(Map.of("ok", true));
    }

    @DeleteMapping("/cards/{id}")
    public ResponseEntity<?> detach(@AuthenticationPrincipal UUID userId, @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        if (!cardPaymentsService.detach(userId, id)) {
            return ResponseEntity.badRequest().body(Map.of("error", "not_found", "message", "Карта не найдена"));
        }
        return ResponseEntity.ok(Map.of("ok", true));
    }

    /** Создать заявку на пополнение → confirmation_url платёжного провайдера. */
    @PostMapping("/top-up")
    public ResponseEntity<?> topUp(@AuthenticationPrincipal UUID userId,
                                   @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        if (walletPaymentsService.topUpDisabled()) {
            return ResponseEntity.status(503).body(Map.of(
                    "error", "topup_disabled",
                    "message", "Пополнение отключено. Оплачивайте аренду картой при брони; залог блокируется отдельно. Длинная аренда — через Сбер."));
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

    /**
     * Счётчик заработка за день / неделю / месяц + автовывод старого остатка баланса.
     */
    @GetMapping("/earnings")
    public ResponseEntity<?> earnings(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        // Старые остатки на балансе — сразу в очередь выплаты
        walletService.flushAndPayoutUser(userId);
        walletService.backfillMissingDealEarnings(userId);

        Instant now = Instant.now();
        LocalDate today = LocalDate.now(MOSCOW);
        Instant dayStart = today.atStartOfDay(MOSCOW).toInstant();
        Instant weekStart = today.minusDays(6).atStartOfDay(MOSCOW).toInstant();
        Instant monthStart = today.withDayOfMonth(1).atStartOfDay(MOSCOW).toInstant();

        BigDecimal day = nz(ledgerRepository.sumEarningsInRange(userId, dayStart, now));
        BigDecimal week = nz(ledgerRepository.sumEarningsInRange(userId, weekStart, now));
        BigDecimal month = nz(ledgerRepository.sumEarningsInRange(userId, monthStart, now));
        BigDecimal allTime = nz(ledgerRepository.sumEarningsAllTime(userId));

        boolean hasDest = instantPayoutService.resolveDestination(userId).isPresent();
        Map<String, Object> out = new HashMap<>();
        out.put("earned_today_rub", day.toPlainString());
        out.put("earned_week_rub", week.toPlainString());
        out.put("earned_month_rub", month.toPlainString());
        out.put("earned_all_time_rub", allTime.toPlainString());
        out.put("payout_destination_ok", hasDest);
        out.put("card_payment_min_rub", walletPaymentsService.cardPaymentMinRub().toPlainString());
        out.put("card_payout_min_rub", walletPaymentsService.cardPayoutMinRub().toPlainString());
        out.put("hint", hasDest
                ? ""
                : "Укажите карту или СБП в реквизитах выплат — иначе заработок встанет в очередь до заполнения реквизитов.");
        return ResponseEntity.ok(out);
    }

    /** Создать заявку на вывод средств — отключено: выплаты автоматические. */
    @PostMapping("/withdraw")
    public ResponseEntity<?> withdraw(@AuthenticationPrincipal UUID userId,
                                      @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        boolean flushed = walletService.flushAndPayoutUser(userId);
        return ResponseEntity.ok(Map.of(
                "ok", flushed,
                "auto_payout", true,
                "message", "Ручной вывод не нужен: деньги по сделкам уходят сразу на карту/СБП. "
                        + "Если был старый остаток — он отправлен в выплату."));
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
                        "message", "Вывод недоступен: нужна карта/СБП от родителя, достаточный баланс. "
                                + "На карту — от " + walletPaymentsService.cardPayoutMinRub().toPlainString()
                                + " ₽ (меньше — только СБП).")));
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

    private static BigDecimal nz(BigDecimal b) {
        return b != null ? b : BigDecimal.ZERO;
    }
}
