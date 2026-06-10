package com.solvehelp.platform.web.deals;

import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.service.DealReviewService;
import com.solvehelp.platform.service.DealsService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/deals")
@RequiredArgsConstructor
public class DealsController {

    private final DealsService dealsService;
    private final DealReviewService dealReviewService;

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
            return ResponseEntity.status(201).body(dealToMap(result.deal().orElseThrow(), userId));
        }
        Map<String, Object> err = new HashMap<>();
        if (result.error() != null) {
            err.put("error", result.error());
        }
        err.put("message", result.message() != null ? result.message() : "Не удалось создать сделку");
        return ResponseEntity.badRequest().body(err);
    }

    /** Отмена аренды до зачисления первого периода (самовывоз — арендатор; доставка — арендодатель). */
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
                        "message", "Отмена недоступна: не ваш тип доставки, прошло более 60 минут с начала или аренда уже оплачена арендодателю.")));
    }

    /** Арендатор просит увеличить бесплатную бронь. */
    @PostMapping("/{id}/request-booking-extension")
    public ResponseEntity<Map<String, Object>> requestBookingExtension(@AuthenticationPrincipal UUID userId,
                                                                       @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return dealsService.requestBookingExtension(id, userId)
                .map(d -> ResponseEntity.ok(dealToMap(d, userId)))
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "error", "forbidden_or_invalid_state",
                        "message", "Запрос продления доступен только арендатору в активной броне до получения вещи.")));
    }

    /** Арендодатель продлевает бесплатную бронь на 30/60/90 минут. */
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
                        "message", "Продление доступно только арендодателю после запроса арендатора (30/60/90 минут) и в пределах лимита (до 180 минут суммарно).")));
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
        return dealsService.createTaskDealWithExecutor(userId, listingId, executorId)
                .map(d -> ResponseEntity.status(201).body(dealToMap(d, userId)))
                .orElse(ResponseEntity.badRequest().build());
    }

    @GetMapping
    public ResponseEntity<List<Map<String, Object>>> list(@AuthenticationPrincipal UUID userId) {
        if (userId == null) return ResponseEntity.status(401).build();
        dealsService.processExpiredRentalBookings(Instant.now());
        List<Deal> list = dealsService.getDealsForUser(userId);
        List<Map<String, Object>> resp = list.stream().map(d -> dealToMap(d, userId)).toList();
        return ResponseEntity.ok(resp);
    }

    @GetMapping("/{id}")
    public ResponseEntity<Map<String, Object>> get(@AuthenticationPrincipal UUID userId,
                                                   @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        dealsService.processExpiredRentalBookings(Instant.now());
        return dealsService.getDeal(id)
                .map(d -> dealToMap(d, userId))
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @GetMapping("/{id}/contract-draft")
    public ResponseEntity<String> contractDraft(@AuthenticationPrincipal UUID userId,
                                                @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return dealsService.getContractDraft(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PutMapping("/{id}/contract")
    public ResponseEntity<Void> signContract(@AuthenticationPrincipal UUID userId,
                                             @PathVariable UUID id,
                                             @RequestBody(required = false) Map<String, String> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        String st = body != null ? body.get("signature_tenant") : null;
        String sl = body != null ? body.get("signature_landlord") : null;
        boolean ok = dealsService.signContract(id, userId, st, sl);
        return ok ? ResponseEntity.ok().build() : ResponseEntity.notFound().build();
    }

    /** Создать платёж ЮKassa по сделке. Возвращает URL для редиректа на оплату. */
    @PostMapping("/{id}/payment")
    public ResponseEntity<Map<String, String>> createPayment(@AuthenticationPrincipal UUID userId,
                                                             @PathVariable UUID id,
                                                             @RequestBody Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        Object amountObj = body != null ? body.get("amount") : null;
        String returnUrl = body != null && body.get("return_url") != null ? body.get("return_url").toString() : null;
        if (amountObj == null) return ResponseEntity.badRequest().body(Map.of(
                "error", "invalid_amount",
                "message", "Сумма платежа обязательна"));
        if (!(amountObj instanceof Number)) return ResponseEntity.badRequest().body(Map.of(
                "error", "invalid_amount_type",
                "message", "Сумма должна быть числом"));
        BigDecimal amount = BigDecimal.valueOf(((Number) amountObj).doubleValue());
        if (amount.compareTo(BigDecimal.ZERO) <= 0) return ResponseEntity.badRequest().body(Map.of(
                "error", "invalid_amount",
                "message", "Сумма должна быть больше 0"));
        return dealsService.createYooKassaPayment(id, userId, amount, returnUrl != null ? returnUrl : "")
                .map(url -> ResponseEntity.status(201).body(Map.of("confirmation_url", url)))
                .orElse(ResponseEntity.status(502).body(Map.of(
                        "error", "payment_create_failed",
                        "message", "Не удалось создать платёж в ЮKassa. Проверьте настройки и доступ к API")));
    }

    @PostMapping("/{id}/deposit")
    public ResponseEntity<Void> deposit(@AuthenticationPrincipal UUID userId,
                                       @PathVariable UUID id,
                                       @RequestBody(required = false) Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        Object a = body != null ? body.get("amount") : null;
        BigDecimal amount = a != null ? BigDecimal.valueOf(((Number) a).doubleValue()) : BigDecimal.ZERO;
        boolean ok = dealsService.deposit(id, userId, amount);
        return ok ? ResponseEntity.ok().build() : ResponseEntity.notFound().build();
    }

    @PutMapping("/{id}/status")
    public ResponseEntity<Void> updateStatus(@AuthenticationPrincipal UUID userId,
                                            @PathVariable UUID id,
                                            @RequestBody Map<String, String> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok().build();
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
                                          @RequestBody(required = false) Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        return dealsService.executorBeginTaskExecution(id, userId, body != null ? body : Map.of())
                ? ResponseEntity.ok().build()
                : ResponseEntity.badRequest().build();
    }

    /** Заказчик: подтвердить прибытие исполнителя — после этого исполнитель может отметить «Задание выполнено». */
    @PostMapping("/{id}/task-customer-confirm-arrival")
    public ResponseEntity<Void> taskCustomerConfirmArrival(@AuthenticationPrincipal UUID userId,
                                                           @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return dealsService.customerConfirmExecutorArrival(id, userId)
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

    /** Исполнитель: отменить задание (возможен штраф). */
    @PostMapping("/{id}/task-cancel-by-executor")
    public ResponseEntity<Map<String, Object>> taskCancelByExecutor(@AuthenticationPrincipal UUID userId,
                                                                    @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return dealsService.cancelTaskDealByExecutor(id, userId)
                .map(d -> ResponseEntity.ok(dealToMap(d, userId)))
                .orElse(ResponseEntity.badRequest().build());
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
                        "message", "Доступно исполнителю после прибытия к заказчику, пока сделка активна.")));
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

    @PostMapping("/{id}/force-complete")
    public ResponseEntity<?> forceComplete(@AuthenticationPrincipal UUID userId,
                                           @PathVariable UUID id,
                                           @RequestBody(required = false) Map<String, String> body) {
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

    @PostMapping("/{id}/damage-photos")
    public ResponseEntity<Void> damagePhotos(@AuthenticationPrincipal UUID userId,
                                             @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return ResponseEntity.status(201).build();
    }

    /**
     * Арендодатель: подтвердить передачу — только после подтверждения получения арендатором.
     * Путь без префикса confirm-handover*, иначе Spring может сопоставить с confirm-handover арендатора.
     */
    @PostMapping("/{id}/handover/landlord-confirm")
    public ResponseEntity<Map<String, Object>> confirmHandoverLandlord(@AuthenticationPrincipal UUID userId,
                                                                       @PathVariable UUID id) {
        if (userId == null) return ResponseEntity.status(401).build();
        return dealsService.landlordConfirmHandoverTransfer(id, userId)
                .map(d -> ResponseEntity.ok(dealToMap(d, userId)))
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "error", "forbidden_or_invalid_state",
                        "message", "Подтверждение передачи недоступно: сначала арендатор должен подтвердить получение после осмотра, либо передача уже подтверждена.")));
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
                        "message", "Подтверждение получения недоступно: для самовывоза сначала нажмите «Я на месте», либо сделка уже завершена по передаче")));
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
        return dealsService.getDeal(id)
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
                    "message", "Доступно арендатору после «Я на месте», пока получение не подтверждено полностью"));
        }
        return dealsService.getDeal(id)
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
        return dealsService.getDeal(id)
                .map(d -> ResponseEntity.ok(dealToMap(d, userId)))
                .orElse(ResponseEntity.notFound().build());
    }

    /** Арендатор: на месте передачи — запускает окно осмотра (10 мин). */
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
        return dealsService.getDeal(id)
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
                "message", "Доступно только арендатору при активной аренде"));
        return dealsService.getDeal(id)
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

    /** Арендодатель: подтвердить возврат. */
    @PostMapping("/{id}/accept-return")
    public ResponseEntity<Map<String, Object>> acceptReturn(@AuthenticationPrincipal UUID userId,
                                                            @PathVariable UUID id,
                                                            @RequestBody(required = false) Map<String, Object> body) {
        if (userId == null) return ResponseEntity.status(401).build();
        List<String> urls = extractPhotoUrls(body);
        return dealsService.acceptRentalReturn(id, userId, urls)
                .map(d -> ResponseEntity.ok(dealToMap(d, userId)))
                .orElse(ResponseEntity.badRequest().body(Map.of(
                        "error", "forbidden_or_invalid_state",
                        "message", "Доступно только арендодателю при статусе «ожидает возврата»")));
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
        dealReviewService.appendReviewFields(d, viewerId, m);
        return m;
    }
}
