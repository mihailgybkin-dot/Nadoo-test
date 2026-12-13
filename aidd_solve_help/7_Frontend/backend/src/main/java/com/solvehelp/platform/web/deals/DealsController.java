package com.solvehelp.platform.web.deals;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.service.DealReviewService;
import com.solvehelp.platform.service.DealsService;
import com.solvehelp.platform.service.DisciplineService;
import com.solvehelp.platform.service.EscrowPaymentService;
import com.solvehelp.platform.web.user.UserDisplayName;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/deals")
@RequiredArgsConstructor
public class DealsController {

    private static final Set<String> LEGAL_FIO_DEAL_STATUSES = Set.of(
            "active", "return_requested", "disputed", "completed");

    private final DealsService dealsService;
    private final DealReviewService dealReviewService;
    private final EscrowPaymentService escrowPaymentService;
    private final com.solvehelp.platform.service.RentalCardPaymentService rentalCardPaymentService;
    private final com.solvehelp.platform.service.HandoverActEmailService handoverActEmailService;
    private final UserRepository userRepository;

    @PostMapping
    public ResponseEntity<Map<String, Object>> create(@AuthenticationPrincipal UUID userId,
                                                      @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        String dealType = (String) body.get("deal_type");
        Object lid = body.get("listing_id");
        if (dealType == null || lid == null) return ResponseEntity.badRequest().build();
        UUID listingId = UUID.fromString(lid.toString());
        var result = dealsService.createDealDetailed(userId, dealType, listingId, body);
        if (result.isOk()) {
            Map<String, Object> bodyOut = dealToMap(result.deal().orElseThrow(), userId);
            if (result.payment() != null) {
                bodyOut.putAll(result.payment());
            }
            return ResponseEntity.status(201).body(bodyOut);
        }
        Map<String, Object> err = new HashMap<>();
        if (result.error() != null) {
            err.put("error", result.error());
        }
        err.put("message", result.message() != null ? result.message() : "Не удалось создать сделку");
        return ResponseEntity.badRequest().body(err);
    }

    /** Отмена аренды до зачисления первого периода. Самовывоз и доставка: те же окна 10/60 мин. */
    @PostMapping("/{id}/cancel-rental")
    public ResponseEntity<Map<String, Object>> cancelRental(@AuthenticationPrincipal UUID userId,
                                                            @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return dealsService.cancelRentalDeal(id, userId)
                .map(out -> {
                    Map<String, Object> m = dealToMap(out.deal(), userId);
                    m.put("penalty_landlord_rub", out.penaltyLandlordRub().toPlainString());
                    return ResponseEntity.ok(m);
                })
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "error", "cancel_forbidden",
                        "message", "Отмена недоступна: прошло более 60 минут с начала брони, арендодатель может отменить только в первые 10 минут, либо аренда уже оплачена арендодателю.")));
    }

    /** Запрос увеличить бесплатную бронь: самовывоз — арендатор, доставка — арендодатель. */
    @PostMapping("/{id}/request-booking-extension")
    public ResponseEntity<Map<String, Object>> requestBookingExtension(@AuthenticationPrincipal UUID userId,
                                                                       @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return dealsService.requestBookingExtension(id, userId)
                .map(d -> ResponseEntity.ok(dealToMap(d, userId)))
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "error", "forbidden_or_invalid_state",
                        "message", "Запрос продления: при самовывозе — арендатор, при доставке — арендодатель, пока вещь не передана.")));
    }

    /** Продление бесплатной брони на 30/60/90 минут: самовывоз — арендодатель, доставка — арендатор. */
    @PostMapping("/{id}/extend-booking-free")
    public ResponseEntity<Map<String, Object>> extendBookingFree(@AuthenticationPrincipal UUID userId,
                                                                 @PathVariable UUID id,
                                                                 @RequestBody(required = false) Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        int minutes = 0;
        if (body != null && body.get("minutes") instanceof Number n) {
            minutes = n.intValue();
        }
        final int m = minutes;
        return dealsService.extendBookingFreeWindow(id, userId, m)
                .map(d -> ResponseEntity.ok(dealToMap(d, userId)))
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "error", "forbidden_or_invalid_state",
                        "message", "Продление: при самовывозе — арендодатель после запроса арендатора, при доставке — арендатор после запроса арендодателя (30/60/90 минут, суммарно до 180).")));
    }

    /** Арендатор: выкуп вещи по цене из объявления. */
    @PostMapping("/{id}/buyout")
    public ResponseEntity<Map<String, Object>> buyout(@AuthenticationPrincipal UUID userId,
                                                       @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return dealsService.completeRentalBuyout(id, userId)
                .map(d -> ResponseEntity.ok(dealToMap(d, userId)))
                .orElse(ResponseEntity.badRequest().build());
    }

    /**
     * Customer explicitly selects executor for task listing.
     */
    @PostMapping("/task-selection")
    public ResponseEntity<Map<String, Object>> selectExecutor(@AuthenticationPrincipal UUID userId,
                                                              @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        Object listingIdRaw = body.get("listing_id");
        Object executorIdRaw = body.get("executor_id");
        if (listingIdRaw == null || executorIdRaw == null) return ResponseEntity.badRequest().build();
        UUID listingId = UUID.fromString(listingIdRaw.toString());
        UUID executorId = UUID.fromString(executorIdRaw.toString());
        Optional<String> customerDiscipline = dealsService.taskCustomerDisciplineBlockReason(userId);
        if (customerDiscipline.isPresent()) {
            Map<String, Object> err = new HashMap<>();
            err.put("error", DisciplineService.ERR_DISCIPLINE_BLOCKED);
            err.put("message", customerDiscipline.get());
            return ResponseEntity.badRequest().body(err);
        }
        Optional<Deal> selected = dealsService.createTaskDealWithExecutor(userId, listingId, executorId);
        if (selected.isPresent()) {
            return ResponseEntity.status(201).body(dealToMap(selected.get(), userId));
        }
        Optional<String> executorBlock = dealsService.taskSelectionBlockReason(executorId);
        Map<String, Object> err = new HashMap<>();
        if (executorBlock.filter(m -> m.contains("дисциплины")).isPresent()) {
            err.put("error", DisciplineService.ERR_DISCIPLINE_BLOCKED);
        } else {
            err.put("error", "executor_unavailable");
        }
        err.put("message", executorBlock.orElse("Не удалось назначить исполнителя"));
        return ResponseEntity.badRequest().body(err);
    }

    /** Арендатор не завершил оплату Best2Pay — снять бронь и освободить объявление. */
    @PostMapping("/{id}/escrow/abandon")
    public ResponseEntity<?> abandonEscrow(@AuthenticationPrincipal UUID userId, @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return dealsService.abandonUnpaidRentalBooking(id, userId)
                .<ResponseEntity<?>>map(d -> {
                    Map<String, Object> m = dealToMap(d, userId);
                    m.put("abandoned", true);
                    if (d.getRentalListingId() != null) {
                        m.put("listing_id", d.getRentalListingId().toString());
                    }
                    return ResponseEntity.ok(m);
                })
                .orElseGet(() -> ResponseEntity.badRequest().body(Map.of(
                        "error", "abandon_failed",
                        "message", "Нельзя снять бронь: оплата уже прошла или это не ваша сделка.")));
    }

    /** Оплата сделки (Paygine / Сбер). */
    @PostMapping("/{id}/escrow/pay")
    public ResponseEntity<?> payEscrow(@AuthenticationPrincipal UUID userId, @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return escrowPaymentService.initiateDealPayment(id, userId)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.badRequest().body(Map.of(
                        "error", "escrow_payment_failed",
                        "message", "Не удалось открыть оплату. Попробуйте ещё раз.")));
    }

    /** Тест: имитация СБП-оплаты через Paygine SBPTestCase. На живом сервере выключено. */
    @PostMapping("/{id}/escrow/sbp-simulate")
    public ResponseEntity<?> simulatePaygineSbp(@AuthenticationPrincipal UUID userId, @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        if (!escrowPaymentService.sbpSimulateAllowed()) {
            return ResponseEntity.notFound().build();
        }
        return escrowPaymentService.simulatePaygineSbpTestCase(id, userId)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> {
                    String err = escrowPaymentService.lastPaygineClientError();
                    if (err == null || err.isBlank()
                            || err.toLowerCase().contains("not enough money")
                            || err.toLowerCase().contains("sdref")) {
                        err = "Не удалось имитировать оплату СБП. Сначала откройте форму СБП, затем нажмите «Имитировать» ещё раз.";
                    }
                    return ResponseEntity.badRequest().body(Map.of(
                            "error", "sbp_simulate_failed",
                            "message", err));
                });
    }

    /** После оплаты аренды картой — холд залога / синхронизация статусов. */
    @PostMapping("/{id}/card-payment/continue")
    public ResponseEntity<?> continueCardPayment(@AuthenticationPrincipal UUID userId, @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return rentalCardPaymentService.continueCardPayment(id, userId)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.badRequest().body(Map.of(
                        "error", "card_payment_continue_failed",
                        "message", "Сначала оплатите аренду картой, затем заблокируем залог.")));
    }

    @PostMapping("/{id}/card-payment/sync")
    public ResponseEntity<?> syncCardPayment(@AuthenticationPrincipal UUID userId, @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return rentalCardPaymentService.syncCardPayments(id, userId)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.badRequest().body(Map.of(
                        "error", "card_payment_sync_failed",
                        "message", "Не удалось синхронизировать оплату.")));
    }

    @GetMapping("/{id}/escrow")
    public ResponseEntity<?> getEscrow(@AuthenticationPrincipal UUID userId, @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return escrowPaymentService.getDealEscrowInfo(id)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> list(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        List<Deal> list = dealsService.getDealsForUser(userId);
        List<Map<String, Object>> resp = list.stream().map(d -> dealToMap(d, userId)).toList();
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/{id}")
    public ResponseEntity<Map<String, Object>> get(@AuthenticationPrincipal UUID userId,
                                                   @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return dealsService.getDealForParticipant(id, userId)
                .map(d -> dealToMap(d, userId))
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    /** Текст договора аренды с данными сделки — только для участников. */
    @GetMapping("/{id}/contract-draft")
    public ResponseEntity<String> contractDraft(@AuthenticationPrincipal UUID userId,
                                                @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return dealsService.getContractDraft(id, userId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    /** PDF акта приёма-передачи после подписи обеих сторон. */
    @GetMapping("/{id}/handover-act.pdf")
    public ResponseEntity<byte[]> handoverActPdf(@AuthenticationPrincipal UUID userId,
                                                 @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        Deal deal = dealsService.getDealForParticipant(id, userId).orElse(null);
        if (deal == null
                || deal.getLandlordHandoverConfirmedAt() == null
                || deal.getTenantReceiptConfirmedAt() == null) {
            return ResponseEntity.notFound().build();
        }
        byte[] pdf = handoverActEmailService.buildPdf(deal);
        if (pdf == null || pdf.length == 0) {
            return ResponseEntity.status(500).build();
        }
        return ResponseEntity.ok()
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                        "inline; filename=\"akt-priema-peredachi.pdf\"")
                .contentType(org.springframework.http.MediaType.APPLICATION_PDF)
                .body(pdf);
    }

    /** PDF закрывающего акта возврата после завершения аренды. */
    @GetMapping("/{id}/return-act.pdf")
    public ResponseEntity<byte[]> returnActPdf(@AuthenticationPrincipal UUID userId,
                                               @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        Deal deal = dealsService.getDealForReturnAct(id, userId).orElse(null);
        if (deal == null) {
            return ResponseEntity.notFound().build();
        }
        byte[] pdf = handoverActEmailService.buildReturnPdf(deal);
        if (pdf == null || pdf.length == 0) {
            return ResponseEntity.status(500).build();
        }
        return ResponseEntity.ok()
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                        "inline; filename=\"akt-vozvrata.pdf\"")
                .contentType(org.springframework.http.MediaType.APPLICATION_PDF)
                .body(pdf);
    }

    /** Таймлайн, расчёт и проводки сделки для арендатора и арендодателя. */
    @GetMapping("/{id}/history")
    public ResponseEntity<Map<String, Object>> dealHistory(@AuthenticationPrincipal UUID userId,
                                                           @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return dealsService.getDealHistory(id, userId)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    /** Подписание договора аренды стороной сделки (ПЭП): фиксируется отметка времени подписи. */
    @PutMapping("/{id}/contract")
    public ResponseEntity<Void> signContract(@AuthenticationPrincipal UUID userId,
                                             @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        boolean ok = dealsService.signContract(id, userId);
        return ok ? ResponseEntity.ok().build() : ResponseEntity.notFound().build();
    }

    /**
     * Создать платёж по сделке. Сумма берётся ТОЛЬКО с сервера (total_amount_rub сделки),
     * клиентская сумма не принимается. Возвращает URL для редиректа на оплату.
     */
    @PostMapping("/{id}/payment")
    public ResponseEntity<Map<String, String>> createPayment(@AuthenticationPrincipal UUID userId,
                                                             @PathVariable UUID id,
                                                             @RequestBody(required = false) Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        String returnUrl = body != null && body.get("return_url") != null ? body.get("return_url").toString() : null;
        return dealsService.createYooKassaPayment(id, userId, returnUrl != null ? returnUrl : "")
                .map(url -> ResponseEntity.status(201).body(Map.of("confirmation_url", url)))
                .orElse(ResponseEntity.status(503).body(Map.of(
                        "error", "payment_create_failed",
                        "message", "Платёжный сервис недоступен или сделка не найдена")));
    }

    /**
     * Подтверждение оплаты по сделке: сделка активируется ТОЛЬКО если платёж
     * подтверждён провайдером (статус succeeded). Без платежа активация невозможна.
     */
    @PostMapping("/{id}/deposit")
    public ResponseEntity<?> deposit(@AuthenticationPrincipal UUID userId,
                                     @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        DealsService.PaymentConfirmResult r = dealsService.confirmDealPayment(id, userId);
        return switch (r) {
            case CONFIRMED -> ResponseEntity.ok(Map.of("ok", true));
            case NOT_PAID -> ResponseEntity.status(409).body(Map.of(
                    "error", "payment_not_confirmed",
                    "message", escrowPaymentService.unpaidConfirmHint(id)));
            case PAYMENTS_UNAVAILABLE -> ResponseEntity.status(503).body(Map.of(
                    "error", "payments_unavailable",
                    "message", "Платёжный сервис пока не подключён"));
            case NOT_FOUND -> ResponseEntity.notFound().build();
        };
    }

    @PostMapping("/{id}/confirm-completion")
    public ResponseEntity<?> confirmCompletion(@AuthenticationPrincipal UUID userId,
                                               @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return taskDealCompletionResponse(dealsService.completeTaskDeal(id, userId));
    }

    @PostMapping("/{id}/mark-done")
    public ResponseEntity<Void> markDone(@AuthenticationPrincipal UUID userId,
                                         @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return dealsService.executorMarkDone(id, userId)
                ? ResponseEntity.ok().build()
                : ResponseEntity.badRequest().build();
    }

    /** Исполнитель: сообщил о прибытии к заказчику (после дороги или досрочно). Заказчик затем подтверждает прибытие. */
    @PostMapping("/{id}/task-start")
    public ResponseEntity<Void> taskStart(@AuthenticationPrincipal UUID userId,
                                          @PathVariable UUID id,
                                          @RequestBody(required = false) Map<String, Object> body,
                                          HttpServletRequest request) {
        if (userId == null) return ResponseEntity.status(401).build();
        String ip = clientIp(request);
        String ua = request.getHeader("User-Agent");
        return dealsService.executorBeginTaskExecution(id, userId, body != null ? body : Map.of(), ip, ua)
                ? ResponseEntity.ok().build()
                : ResponseEntity.badRequest().build();
    }

    /** Заказчик: подтвердить прибытие исполнителя — после этого исполнитель может отметить «Задание выполнено». */
    @PostMapping("/{id}/task-customer-confirm-arrival")
    public ResponseEntity<Void> taskCustomerConfirmArrival(@AuthenticationPrincipal UUID userId,
                                                           @PathVariable UUID id,
                                                           @RequestBody(required = false) Map<String, Object> body,
                                                           HttpServletRequest request) {
        if (userId == null) return ResponseEntity.status(401).build();
        String ip = clientIp(request);
        String ua = request.getHeader("User-Agent");
        return dealsService.customerConfirmExecutorArrival(id, userId, body != null ? body : Map.of(), ip, ua)
                ? ResponseEntity.ok().build()
                : ResponseEntity.badRequest().build();
    }

    /** Исполнитель: вручную открыть окно «время на дорогу» до окончания 10 мин бесплатной отмены. */
    @PostMapping("/{id}/task-travel-start")
    public ResponseEntity<Void> taskTravelStart(@AuthenticationPrincipal UUID userId,
                                                @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return dealsService.executorStartTaskTravel(id, userId)
                ? ResponseEntity.ok().build()
                : ResponseEntity.badRequest().build();
    }

    /** Исполнитель: попросить увеличить время на дорогу. */
    @PostMapping("/{id}/task-travel-extension/request")
    public ResponseEntity<Void> taskTravelRequest(@AuthenticationPrincipal UUID userId,
                                                  @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return dealsService.requestTaskTravelExtension(id, userId)
                ? ResponseEntity.ok().build()
                : ResponseEntity.badRequest().build();
    }

    /** Заказчик: увеличить время на дорогу на 30/60/90 минут. */
    @PostMapping("/{id}/task-travel-extension/grant")
    public ResponseEntity<Void> taskTravelGrant(@AuthenticationPrincipal UUID userId,
                                                @PathVariable UUID id,
                                                @RequestBody(required = false) Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        int minutes = 0;
        if (body != null && body.get("minutes") instanceof Number n) {
            minutes = n.intValue();
        }
        return dealsService.grantTaskTravelExtension(id, userId, minutes)
                ? ResponseEntity.ok().build()
                : ResponseEntity.badRequest().build();
    }

    /** Исполнитель: отменить задание (возможен штраф; без полной оплаты штрафа отмена недоступна). */
    @PostMapping("/{id}/task-cancel-by-executor")
    public ResponseEntity<Map<String, Object>> taskCancelByExecutor(@AuthenticationPrincipal UUID userId,
                                                                    @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        DealsService.ExecutorCancelOutcome out = dealsService.cancelTaskDealByExecutor(id, userId);
        if (out.ok()) {
            return ResponseEntity.ok(dealToMap(out.deal(), userId));
        }
        Map<String, Object> err = new HashMap<>();
        err.put("error", out.error() != null ? out.error() : "cancel_failed");
        err.put("message", out.message() != null ? out.message() : "Отмена недоступна");
        return ResponseEntity.badRequest().body(err);
    }

    /** Исполнитель: отмена по несоответствию описанию (без штрафа, обязателен comment). */
    @PostMapping("/{id}/task-cancel-description-mismatch")
    public ResponseEntity<Map<String, Object>> taskCancelDescriptionMismatch(
            @AuthenticationPrincipal UUID userId,
            @PathVariable UUID id,
            @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        String comment = body != null && body.get("comment") != null ? body.get("comment").toString() : "";
        List<String> mediaUrls = extractPhotoUrls(body);
        if (comment == null || comment.trim().isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "comment_required",
                    "message", "Укажите комментарий: что не соответствует описанию задания."));
        }
        return dealsService.cancelTaskDueToDescriptionMismatch(id, userId, comment, mediaUrls)
                .map(d -> ResponseEntity.ok(dealToMap(d, userId)))
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "error", "forbidden_or_invalid_state",
                        "message", "Доступно исполнителю после прибытия к заказчику, пока сделка активна или в споре mismatch.")));
    }

    /** Исполнитель: заказчик не встретил на месте — только инцидент для поддержки (без авто-strike). */
    @PostMapping("/{id}/task-report-customer-noshow")
    public ResponseEntity<Map<String, Object>> taskReportCustomerNoshow(
            @AuthenticationPrincipal UUID userId,
            @PathVariable UUID id,
            @RequestBody(required = false) Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        String comment = body != null && body.get("comment") != null ? body.get("comment").toString() : "";
        if (comment == null || comment.trim().isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "comment_required",
                    "message", "Укажите обстоятельства: заказчик не встретил."));
        }
        return dealsService.reportTaskCustomerNoShow(id, userId, comment)
                .map(r -> {
                    Map<String, Object> m = new HashMap<>(dealToMap(r.deal(), userId));
                    m.put("incident_created", r.incidentCreated());
                    m.put("incident_type", "task_cust_noshow_review");
                    m.put("message", r.incidentCreated()
                            ? "Обращение отправлено в поддержку. Отметка заказчику начисляется только после проверки."
                            : "Обращение по этой сделке уже есть у поддержки. Повторная отправка не создала дубликат.");
                    return ResponseEntity.ok(m);
                })
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "error", "forbidden_or_invalid_state",
                        "message",
                        "Доступно исполнителю после «Я на месте», пока заказчик не подтвердил встречу и сделка активна.")));
    }

    /** Заказчик: «Задание выполнено» (после исполнителя) → pending_payment. */
    @PostMapping("/{id}/customer-acknowledge")
    public ResponseEntity<Void> customerAcknowledge(@AuthenticationPrincipal UUID userId,
                                                    @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return dealsService.customerAcknowledgeTaskDone(id, userId)
                ? ResponseEntity.ok().build()
                : ResponseEntity.badRequest().build();
    }

    @PostMapping("/{id}/complete")
    public ResponseEntity<?> complete(@AuthenticationPrincipal UUID userId,
                                      @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return taskDealCompletionResponse(dealsService.completeTaskDeal(id, userId));
    }

    private ResponseEntity<?> taskDealCompletionResponse(DealsService.TaskDealCompletionResult r) {
        return switch (r) {
            case SUCCESS -> ResponseEntity.ok().build();
            case INSUFFICIENT_FUNDS -> ResponseEntity.badRequest().body(Map.of(
                    "error", "insufficient_balance",
                    "message", "Недостаточно средств (заморозка + баланс) для оплаты задания."));
            case INVALID -> ResponseEntity.badRequest().build();
        };
    }

    /** Участник сделки открывает спор: средства блокируются до решения администратора. */
    @PostMapping("/{id}/dispute")
    public ResponseEntity<Map<String, Object>> openDispute(@AuthenticationPrincipal UUID userId,
                                                           @PathVariable UUID id,
                                                           @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        String reason = body != null && body.get("reason") != null ? body.get("reason").toString() : "";
        if (reason.trim().isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "reason_required",
                    "message", "Опишите причину спора"));
        }
        return dealsService.openDispute(id, userId, reason)
                .map(d -> ResponseEntity.ok(dealToMap(d, userId)))
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "error", "forbidden_or_invalid_state",
                        "message", "Спор можно открыть только участнику по активной сделке")));
    }

    /**
     * После осмотра, до актов: зафиксировать залог (platform / cash ack).
     */
    @PostMapping("/{id}/deposit/confirm")
    public ResponseEntity<Map<String, Object>> confirmDeposit(@AuthenticationPrincipal UUID userId,
                                                              @PathVariable UUID id,
                                                              @RequestBody(required = false) Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        DealsService.DepositConfirmResult r = dealsService.confirmDepositStep(id, userId, body != null ? body : Map.of());
        if (!r.ok()) {
            int code = "not_found".equals(r.error()) ? 404
                    : "forbidden".equals(r.error()) || "tenant_only".equals(r.error()) ? 403 : 400;
            return ResponseEntity.status(code).body(Map.of(
                    "error", r.error() != null ? r.error() : "deposit_failed",
                    "message", r.message() != null ? r.message() : "Не удалось зафиксировать залог"));
        }
        Map<String, Object> m = dealToMap(r.deal(), userId);
        if (r.payload() != null) {
            m.putAll(r.payload());
        }
        return ResponseEntity.ok(m);
    }

    /**
     * Арендодатель: подтвердить передачу.
     * Самовывоз — после получения арендатором; доставка — первым (отправка).
     */
    @PostMapping("/{id}/handover/landlord-confirm")
    public ResponseEntity<Map<String, Object>> confirmHandoverLandlord(@AuthenticationPrincipal UUID userId,
                                                                       @PathVariable UUID id,
                                                                       @RequestBody(required = false) Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        List<String> photos = body != null ? extractPhotoUrls(body) : List.of();
        return dealsService.landlordConfirmHandoverTransfer(id, userId, photos)
                .map(d -> ResponseEntity.ok(dealToMap(d, userId)))
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "error", "forbidden_or_invalid_state",
                        "message", "Подтверждение передачи недоступно: при самовывозе сначала арендатор подтверждает получение; при доставке отправка уже подтверждена или сделка неактивна. Залог должен быть зафиксирован до актов.")));
    }

    /** Арендатор: подтвердил получение вещи — зачисление арендодателю первого периода. */
    @PostMapping("/{id}/confirm-handover")
    public ResponseEntity<Map<String, Object>> confirmHandover(@AuthenticationPrincipal UUID userId,
                                                             @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return dealsService.tenantConfirmHandover(id, userId)
                .map(d -> ResponseEntity.ok(dealToMap(d, userId)))
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "error", "forbidden_or_invalid_state",
                        "message", "Подтверждение получения недоступно: нужен осмотр и зафиксированный залог; при самовывозе — «Я на месте»; при доставке — сначала отправка арендодателем.")));
    }

    /** Арендатор: фото при передаче вещи (до подтверждения арендодателем). */
    @PostMapping("/{id}/handover-photos")
    public ResponseEntity<Map<String, Object>> tenantHandoverPhotos(@AuthenticationPrincipal UUID userId,
                                                                    @PathVariable UUID id,
                                                                    @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        List<String> urls = extractPhotoUrls(body);
        if (urls.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "empty_urls",
                    "message", "Укажите хотя бы один URL в photo_urls"));
        }
        boolean ok = dealsService.setTenantHandoverPhotos(id, userId, urls);
        if (!ok) return ResponseEntity.badRequest().body(Map.of(
                "error", "forbidden_or_invalid_state",
                "message", "Доступно арендатору до подтверждения передачи арендодателем"));
        return dealsService.getDealForParticipant(id, userId)
                .map(d -> ResponseEntity.ok(dealToMap(d, userId)))
                .orElse(ResponseEntity.notFound().build());
    }

    /** Арендатор: фото дефектов при осмотре (после «Я на месте», до подписания акта). */
    @PostMapping("/{id}/inspection-photos")
    public ResponseEntity<Map<String, Object>> inspectionPhotos(@AuthenticationPrincipal UUID userId,
                                                                @PathVariable UUID id,
                                                                @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        List<String> urls = extractPhotoUrls(body);
        if (urls.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "empty_urls",
                    "message", "Укажите хотя бы один URL в photo_urls"));
        }
        boolean ok = dealsService.setInspectionPhotos(id, userId, urls);
        if (!ok) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "forbidden_or_invalid_state",
                    "message", "Доступно арендатору после «Я на месте» (самовывоз) или после отправки арендодателем (доставка), пока получение не подтверждено"));
        }
        return dealsService.getDealForParticipant(id, userId)
                .map(d -> ResponseEntity.ok(dealToMap(d, userId)))
                .orElse(ResponseEntity.notFound().build());
    }

    /** Исполнитель: фото выполнения задания (URL). */
    @PostMapping("/{id}/task-completion-photos")
    public ResponseEntity<Map<String, Object>> taskCompletionPhotos(@AuthenticationPrincipal UUID userId,
                                                                    @PathVariable UUID id,
                                                                    @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        List<String> urls = extractPhotoUrls(body);
        if (urls.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "empty_urls",
                    "message", "Укажите хотя бы один URL в photo_urls"));
        }
        boolean ok = dealsService.setTaskCompletionPhotos(id, userId, urls);
        if (!ok) return ResponseEntity.badRequest().body(Map.of(
                "error", "forbidden_or_invalid_state",
                "message", "Доступно только исполнителю по сделке задания"));
        return dealsService.getDealForParticipant(id, userId)
                .map(d -> ResponseEntity.ok(dealToMap(d, userId)))
                .orElse(ResponseEntity.notFound().build());
    }

    /** Арендатор: на месте передачи — запускает окно осмотра (10 мин). После холда брони (active). */
    @PostMapping("/{id}/report-handover-arrival")
    public ResponseEntity<Map<String, Object>> reportHandoverArrival(@AuthenticationPrincipal UUID userId,
                                                                     @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return dealsService.tenantReportHandoverArrival(id, userId)
                .map(d -> ResponseEntity.ok(dealToMap(d, userId)))
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "error", "forbidden_or_invalid_state",
                        "message", "Доступно только арендатору в активной брони до передачи вещи.")));
    }

    /** Арендодатель: фото при передаче вещи (URL). */
    @PostMapping("/{id}/pickup-photos")
    public ResponseEntity<Map<String, Object>> pickupPhotos(@AuthenticationPrincipal UUID userId,
                                                              @PathVariable UUID id,
                                                              @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        List<String> urls = extractPhotoUrls(body);
        if (urls.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "empty_urls",
                    "message", "Укажите хотя бы один URL в photo_urls"));
        }
        boolean ok = dealsService.setPickupPhotos(id, userId, urls);
        if (!ok) return ResponseEntity.badRequest().body(Map.of(
                "error", "forbidden_or_invalid_state",
                "message", "Доступно только арендодателю для активной аренды"));
        return dealsService.getDealForParticipant(id, userId)
                .map(d -> ResponseEntity.ok(dealToMap(d, userId)))
                .orElse(ResponseEntity.notFound().build());
    }

    /** Арендатор: завершить аренду (возврат); фото необязательны. */
    @PostMapping("/{id}/return")
    public ResponseEntity<Map<String, Object>> requestReturn(@AuthenticationPrincipal UUID userId,
                                                             @PathVariable UUID id,
                                                             @RequestBody(required = false) Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        List<String> urls = extractPhotoUrls(body);
        String note = body != null && body.get("note") != null ? body.get("note").toString() : null;
        boolean ok = dealsService.requestRentalReturn(id, userId, urls, note);
        if (!ok) return ResponseEntity.badRequest().body(Map.of(
                "error", "forbidden_or_invalid_state",
                "message", "Завершить аренду может только арендатор после подписания акта передачи обеими сторонами"));
        return dealsService.getDealForParticipant(id, userId)
                .map(d -> ResponseEntity.ok(dealToMap(d, userId)))
                .orElse(ResponseEntity.notFound().build());
    }

    /** Отзыв и оценка по завершённой сделке (влияет на рейтинг получателя). */
    @PostMapping("/{id}/review")
    public ResponseEntity<?> submitDealReview(@AuthenticationPrincipal UUID userId,
                                            @PathVariable UUID id,
                                            @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        if (body == null) return ResponseEntity.badRequest().body(Map.of("error", "body_required"));
        Object tid = body.get("target_user_id");
        Object starsObj = body.get("stars");
        if (tid == null || starsObj == null) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "invalid",
                    "message", "Укажите target_user_id и stars (1–5)"));
        }
        UUID target = UUID.fromString(tid.toString());
        int stars = ((Number) starsObj).intValue();
        String comment = body.get("comment") != null ? body.get("comment").toString() : null;
        return dealReviewService.submitReview(id, userId, target, stars, comment)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "error", "invalid_review",
                        "message", "Отзыв недоступен (уже оставлен, не ваша сделка или не завершена).")));
    }

    /** Убрать завершённую сделку из «Завершённых» (у владельца — во «Удалённые»). */
    @PostMapping("/{id}/hide-from-list")
    public ResponseEntity<Map<String, Object>> hideFromList(@AuthenticationPrincipal UUID userId,
                                                            @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        if (!dealsService.hideFinishedDealFromUserList(id, userId)) {
            return ResponseEntity.status(409).body(Map.of(
                    "error", "cannot_hide",
                    "message", "Скрыть можно только свою завершённую или отменённую сделку."));
        }
        return ResponseEntity.ok(Map.of("ok", true));
    }

    /** Арендодатель: подтвердить возврат. */
    @PostMapping("/{id}/accept-return")
    public ResponseEntity<Map<String, Object>> acceptReturn(@AuthenticationPrincipal UUID userId,
                                                            @PathVariable UUID id,
                                                            @RequestBody(required = false) Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        List<String> urls = extractPhotoUrls(body);
        String depositReturn = body != null && body.get("deposit_return") != null
                ? body.get("deposit_return").toString() : null;
        DealsService.AcceptReturnResult r = dealsService.acceptRentalReturn(id, userId, urls, depositReturn);
        if (r.deal() != null) {
            return ResponseEntity.ok(dealToMap(r.deal(), userId));
        }
        return ResponseEntity.badRequest().body(Map.of(
                "error", r.error() != null ? r.error() : "forbidden_or_invalid_state",
                "message", r.message() != null ? r.message()
                        : "Доступно только арендодателю при статусе «ожидает возврата»"));
    }

    @SuppressWarnings("unchecked")
    private static List<String> extractPhotoUrls(Map<String, Object> body) {
        if (body == null) return List.of();
        Object raw = body.get("photo_urls");
        if (raw instanceof List<?>) {
            List<String> out = new ArrayList<>();
            for (Object o : (List<?>) raw) {
                if (o != null) out.add(o.toString());
            }
            return out;
        }
        return List.of();
    }

    private Map<String, Object> dealToMap(Deal d, UUID viewerId) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", d.getId().toString());
        m.put("deal_type", d.getDealType());
        m.put("status", d.getStatus());
        m.put("rental_listing_id", d.getRentalListingId() != null ? d.getRentalListingId().toString() : "");
        m.put("task_listing_id", d.getTaskListingId() != null ? d.getTaskListingId().toString() : "");
        m.put("tenant_id", d.getTenantId() != null ? d.getTenantId().toString() : "");
        m.put("landlord_id", d.getLandlordId() != null ? d.getLandlordId().toString() : "");
        m.put("customer_id", d.getCustomerId() != null ? d.getCustomerId().toString() : "");
        m.put("executor_id", d.getExecutorId() != null ? d.getExecutorId().toString() : "");
        m.put("started_at", d.getStartedAt() != null ? d.getStartedAt().toString() : "");
        m.put("booking_free_until_at", d.getBookingFreeUntilAt() != null ? d.getBookingFreeUntilAt().toString() : "");
        m.put("booking_extension_requested_at", d.getBookingExtensionRequestedAt() != null ? d.getBookingExtensionRequestedAt().toString() : "");
        m.put("booking_extension_total_minutes", d.getBookingExtensionTotalMinutes());
        m.put("completed_at", d.getCompletedAt() != null ? d.getCompletedAt().toString() : "");
        m.put("pickup_photo_urls", d.getPickupPhotoUrls() != null ? d.getPickupPhotoUrls() : List.of());
        m.put("tenant_handover_photo_urls", d.getTenantHandoverPhotoUrls() != null ? d.getTenantHandoverPhotoUrls() : List.of());
        m.put("tenant_reported_handover_arrival_at", d.getTenantReportedHandoverArrivalAt() != null ? d.getTenantReportedHandoverArrivalAt().toString() : "");
        m.put("tenant_receipt_confirmed_at", d.getTenantReceiptConfirmedAt() != null ? d.getTenantReceiptConfirmedAt().toString() : "");
        m.put("landlord_handover_confirmed_at", d.getLandlordHandoverConfirmedAt() != null ? d.getLandlordHandoverConfirmedAt().toString() : "");
        m.put("handover_inspection_ends_at", d.getHandoverInspectionEndsAt() != null ? d.getHandoverInspectionEndsAt().toString() : "");
        m.put("inspection_photo_urls", d.getInspectionPhotoUrls() != null ? d.getInspectionPhotoUrls() : List.of());
        m.put("return_photo_urls", d.getReturnPhotoUrls() != null ? d.getReturnPhotoUrls() : List.of());
        m.put("return_note", d.getReturnNote() != null ? d.getReturnNote() : "");
        m.put("return_requested_at", d.getReturnRequestedAt() != null ? d.getReturnRequestedAt().toString() : "");
        m.put("landlord_return_photo_urls", d.getLandlordReturnPhotoUrls() != null ? d.getLandlordReturnPhotoUrls() : List.of());
        m.put("task_completion_photo_urls", d.getTaskCompletionPhotoUrls() != null ? d.getTaskCompletionPhotoUrls() : List.of());
        m.put("task_travel_started_at", d.getTaskTravelStartedAt() != null ? d.getTaskTravelStartedAt().toString() : "");
        m.put("task_travel_free_until_at", d.getTaskTravelFreeUntilAt() != null ? d.getTaskTravelFreeUntilAt().toString() : "");
        m.put("task_executor_reported_arrival_at", d.getTaskExecutorReportedArrivalAt() != null ? d.getTaskExecutorReportedArrivalAt().toString() : "");
        m.put("task_execution_started_at", d.getTaskExecutionStartedAt() != null ? d.getTaskExecutionStartedAt().toString() : "");
        m.put("customer_identity_confirmed_at", d.getCustomerIdentityConfirmedAt() != null ? d.getCustomerIdentityConfirmedAt().toString() : "");
        m.put("executor_identity_confirmed_at", d.getExecutorIdentityConfirmedAt() != null ? d.getExecutorIdentityConfirmedAt().toString() : "");
        m.put("total_amount_rub", d.getTotalAmountRub() != null ? d.getTotalAmountRub().toPlainString() : "");
        escrowPaymentService.getDealEscrowInfo(d.getId()).ifPresent(escrow -> m.put("escrow", escrow));
        m.put("task_travel_extension_requested_at", d.getTaskTravelExtensionRequestedAt() != null ? d.getTaskTravelExtensionRequestedAt().toString() : "");
        m.put("task_travel_extension_total_minutes", d.getTaskTravelExtensionTotalMinutes());
        m.put("task_cancel_penalty_rub", d.getTaskCancelPenaltyRub() != null ? d.getTaskCancelPenaltyRub().toPlainString() : "");
        m.put("task_mismatch_cancel_comment", d.getTaskMismatchCancelComment() != null ? d.getTaskMismatchCancelComment() : "");
        m.put("task_mismatch_cancel_media_urls",
                d.getTaskMismatchCancelMediaUrls() != null ? d.getTaskMismatchCancelMediaUrls() : List.of());
        m.put("rental_period_mode", d.getRentalPeriodMode() != null ? d.getRentalPeriodMode() : "");
        m.put("delivery_choice", d.getDeliveryChoice() != null ? d.getDeliveryChoice() : "");
        m.put("delivery_fee_rub", d.getDeliveryFeeRub() != null ? d.getDeliveryFeeRub().toPlainString() : "0");
        m.put("buyout_requested", d.isBuyoutRequested());
        m.put("first_period_paid_to_landlord", d.isFirstPeriodPaidToLandlord());
        m.put("delivery_fee_paid_to_landlord", d.isDeliveryFeePaidToLandlord());
        m.put("escrow_deposit_rub", d.getEscrowDepositRub() != null ? d.getEscrowDepositRub().toPlainString() : "");
        m.put("escrow_first_period_rub", d.getEscrowFirstPeriodRub() != null ? d.getEscrowFirstPeriodRub().toPlainString() : "");
        m.put("total_amount", d.getTotalAmountRub() != null ? d.getTotalAmountRub().toPlainString() : "");
        m.put("rental_next_charge_at", d.getRentalNextChargeAt() != null ? d.getRentalNextChargeAt().toString() : "");
        m.put("dispute_opened_at", d.getDisputeOpenedAt() != null ? d.getDisputeOpenedAt().toString() : "");
        m.put("dispute_opened_by", d.getDisputeOpenedBy() != null ? d.getDisputeOpenedBy().toString() : "");
        m.put("dispute_reason", d.getDisputeReason() != null ? d.getDisputeReason() : "");
        m.put("dispute_resolved_at", d.getDisputeResolvedAt() != null ? d.getDisputeResolvedAt().toString() : "");
        m.put("dispute_resolution", d.getDisputeResolution() != null ? d.getDisputeResolution() : "");
        m.put("contract_signed_tenant_at", d.getContractSignedTenantAt() != null ? d.getContractSignedTenantAt().toString() : "");
        m.put("contract_signed_landlord_at", d.getContractSignedLandlordAt() != null ? d.getContractSignedLandlordAt().toString() : "");
        m.put("payment_rail", d.getPaymentRail() != null ? d.getPaymentRail() : "");
        if (escrowPaymentService.isPaygineSbpTestDeal(d)) {
            m.put("paygine_sbp_test", true);
        }
        dealsService.putListingPreview(d, m);
        m.put("rental_duration_days", d.getRentalDurationDays() != null ? d.getRentalDurationDays() : "");
        m.put("rent_payment_status", d.getRentPaymentStatus() != null ? d.getRentPaymentStatus() : "");
        m.put("deposit_hold_status", d.getDepositHoldStatus() != null ? d.getDepositHoldStatus() : "");
        m.put("deposit_method", d.getDepositMethod() != null ? d.getDepositMethod() : "");
        m.put("deposit_confirmed_at", d.getDepositConfirmedAt() != null ? d.getDepositConfirmedAt().toString() : "");
        m.put("deposit_cash_tenant_acked_at",
                d.getDepositCashTenantAckedAt() != null ? d.getDepositCashTenantAckedAt().toString() : "");
        m.put("deposit_cash_landlord_acked_at",
                d.getDepositCashLandlordAckedAt() != null ? d.getDepositCashLandlordAckedAt().toString() : "");
        m.put("deposit_step_complete", DealsService.isDepositStepComplete(d));
        m.put("guest_fee_rub", d.getGuestFeeRub() != null ? d.getGuestFeeRub().toPlainString() : "");
        m.put("host_fee_rub", d.getHostFeeRub() != null ? d.getHostFeeRub().toPlainString() : "");
        m.put("hold_fee_rub", d.getHoldFeeRub() != null ? d.getHoldFeeRub().toPlainString() : "");
        m.put("deposit_hold_fee_status", d.getDepositHoldFeeStatus() != null ? d.getDepositHoldFeeStatus() : "");
        m.put("meetup_extra_docs_accepted", d.isMeetupExtraDocsAccepted());
        m.put("hidden_from_landlord_list", d.isHiddenFromLandlordList());
        m.put("hidden_from_tenant_list", d.isHiddenFromTenantList());
        putLegalFioForActivatedRental(d, viewerId, m);
        dealReviewService.appendReviewFields(d, viewerId, m);
        return m;
    }

    /**
     * После активации аренды стороны видят паспортные ФИО друг друга (без серии/номера —
     * серия и номер только в PDF акта).
     */
    private void putLegalFioForActivatedRental(Deal d, UUID viewerId, Map<String, Object> m) {
        if (d == null || viewerId == null || !"rental".equalsIgnoreCase(d.getDealType())) {
            return;
        }
        String st = d.getStatus() != null ? d.getStatus().trim().toLowerCase(Locale.ROOT) : "";
        if (!LEGAL_FIO_DEAL_STATUSES.contains(st)) {
            return;
        }
        boolean party = viewerId.equals(d.getLandlordId()) || viewerId.equals(d.getTenantId());
        if (!party) {
            return;
        }
        if (d.getLandlordId() != null) {
            userRepository.findById(d.getLandlordId())
                    .map(UserDisplayName::legalFio)
                    .filter(s -> !s.isBlank())
                    .ifPresent(fio -> m.put("landlord_legal_fio", fio));
        }
        if (d.getTenantId() != null) {
            userRepository.findById(d.getTenantId())
                    .map(UserDisplayName::legalFio)
                    .filter(s -> !s.isBlank())
                    .ifPresent(fio -> m.put("tenant_legal_fio", fio));
        }
    }

    private static String clientIp(HttpServletRequest request) {
        String xff = request.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            return xff.split(",")[0].trim();
        }
        return request.getRemoteAddr() != null ? request.getRemoteAddr() : "";
    }
}
