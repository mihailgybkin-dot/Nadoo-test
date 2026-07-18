package com.solvehelp.platform.service;

import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.*;
import com.solvehelp.platform.payment.PaymentProvider;
import com.solvehelp.platform.repository.*;
import com.solvehelp.platform.util.RentalDescriptionMeta;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

@Slf4j
@Service
@RequiredArgsConstructor
public class DealsService {

    /** Результат завершения оплаты по заданию (демо-перевод вознаграждения). */
    public enum TaskDealCompletionResult {
        SUCCESS,
        INVALID,
        INSUFFICIENT_FUNDS
    }

    private final DealRepository dealRepository;
    private final RentalListingRepository rentalListingRepository;
    private final TaskListingRepository taskListingRepository;
    private final UserRepository userRepository;
    private final OfferRepository offerRepository;
    private final DealChatRepository dealChatRepository;
    private final PaymentProvider paymentProvider;
    private final NotificationService notificationService;
    private final WalletService walletService;
    private final VerificationLevelService verificationLevelService;
    private final PlatformFinanceProperties financeProperties;
    private final EscrowPaymentService escrowPaymentService;
    private final ConsentService consentService;

    public static final String CONSENT_TASK_IDENTITY_CUSTOMER = "task_identity_confirm_customer";
    public static final String CONSENT_TASK_IDENTITY_EXECUTOR = "task_identity_confirm_executor";
    public static final String CONSENT_DOCS_VERSION = "1.1";

    /** Окно осмотра вещи арендатором после «Подтвердить передачу» (минуты). */
    private static final int HANDOVER_INSPECTION_MINUTES = 10;

    /** Окно на дорогу до места выполнения задания (минуты). */
    private static final int TASK_TRAVEL_MINUTES = 60;
    /**
     * После назначения исполнителя: бесплатная отмена и ожидание без таймера «дорога» (минуты).
     * По истечении автоматически открывается окно на дорогу ({@link #TASK_TRAVEL_MINUTES} мин).
     */
    private static final int TASK_EXECUTOR_GRACE_MINUTES = 10;
    /**
     * Если окно на дорогу так и не открылось спустя льготу + дорогу + запас — аномалия (минуты от {@code startedAt}).
     */
    private static final int TASK_ANOMALY_NO_TRAVEL_AFTER_MINUTES =
            TASK_EXECUTOR_GRACE_MINUTES + TASK_TRAVEL_MINUTES + 30;

    /**
     * Льготное время после конца бесплатной брони: если передача вещи так и не началась,
     * бронь автоотменяется с полным возвратом заморозки арендатору (минуты).
     */
    private static final int BOOKING_EXPIRY_GRACE_MINUTES = 60;

    /** Для бронирования аренды, откликов на задания и чата — уровень 2+. */
    public boolean canCreateDeal(UUID userId) {
        return verificationLevelService.canRespondToListing(userId);
    }

    public record DealCreateResult(Optional<Deal> deal, String error, String message) {
        public static DealCreateResult ok(Deal d) {
            return new DealCreateResult(Optional.of(d), null, null);
        }

        public static DealCreateResult fail(String error, String message) {
            return new DealCreateResult(Optional.empty(), error, message);
        }

        public boolean isOk() {
            return deal.isPresent();
        }
    }

    @Transactional
    public Optional<Deal> createDeal(UUID userId, String dealType, UUID listingId) {
        return createDealDetailed(userId, dealType, listingId, null).deal();
    }

    @Transactional
    public DealCreateResult createDealDetailed(UUID userId, String dealType, UUID listingId, Map<String, Object> body) {
        if (userId == null || userRepository.findById(userId).isEmpty()) {
            return DealCreateResult.fail("unauthorized", "Требуется вход в аккаунт");
        }
        if ("rental".equals(dealType)) {
            return createRentalDeal(userId, listingId, body);
        }
        if (!canCreateDeal(userId)) {
            return DealCreateResult.fail("verification_required",
                    "Для отклика на задание пройдите верификацию уровня 2 (документ, email, оферта и согласие на ПЭП)");
        }
        if ("task".equals(dealType)) {
            if (!ChildProfilePolicy.isPublicTaskExecutorEligible(userRepository.findById(userId).orElse(null))) {
                return DealCreateResult.fail("executor_ineligible",
                        "Исполнителем публичного задания может быть только совершеннолетний верифицированный пользователь");
            }
            return taskListingRepository.findById(listingId)
                    .map(t -> {
                        BigDecimal reward = nz(t.getRewardAmount()).setScale(2, RoundingMode.HALF_UP);
                        Deal d = Deal.builder()
                                .dealType("task")
                                .status("active")
                                .taskListingId(listingId)
                                .customerId(t.getCustomerId())
                                .executorId(userId)
                                .totalAmountRub(reward.compareTo(BigDecimal.ZERO) > 0 ? reward : null)
                                .startedAt(Instant.now())
                                .build();
                        Deal saved = dealRepository.save(d);
                        if (reward.compareTo(BigDecimal.ZERO) > 0) {
                            escrowPaymentService.attachWalletHeldEscrowToTaskDeal(
                                    saved.getId(), t.getCustomerId(), userId, listingId, reward);
                        }
                        activateTaskListingIfOpen(t);
                        Deal out = dealRepository.findById(saved.getId()).orElse(saved);
                        return DealCreateResult.ok(out);
                    })
                    .orElse(DealCreateResult.fail("listing_not_found", "Объявление не найдено"));
        }
        return DealCreateResult.fail("invalid_request", "Некорректный тип сделки");
    }

    private DealCreateResult createRentalDeal(UUID userId, UUID listingId, Map<String, Object> body) {
        if (!canCreateDeal(userId)) {
            return DealCreateResult.fail("verification_required",
                    "Для бронирования аренды пройдите верификацию уровня 2: документ, email, оферта и согласие на ПЭП");
        }
        Optional<RentalListing> opt = rentalListingRepository.findById(listingId);
        if (opt.isEmpty()) {
            return DealCreateResult.fail("listing_not_found", "Объявление не найдено");
        }
        RentalListing r = opt.get();
        if (userId.equals(r.getOwnerId())) {
            return DealCreateResult.fail("own_listing", "Нельзя забронировать собственное объявление");
        }
        if (dealRepository.existsByRentalListingIdAndStatusIn(listingId,
                List.of("draft", "active", "return_requested"))) {
            return DealCreateResult.fail("listing_unavailable", "Объявление уже забронировано");
        }
        String desc = r.getDescription() != null ? r.getDescription() : "";
        String periodMode = "daily";
        String deliveryChoice = "pickup";
        if (body != null) {
            if (body.get("rental_period_mode") != null) {
                periodMode = body.get("rental_period_mode").toString().trim().toLowerCase();
            }
            if (body.get("delivery_choice") != null) {
                deliveryChoice = body.get("delivery_choice").toString().trim().toLowerCase();
            }
        }
        if (!"hourly".equals(periodMode) && !"daily".equals(periodMode)) {
            periodMode = "daily";
        }
        String dm = RentalDescriptionMeta.deliveryMode(desc);
        BigDecimal cityFeeCheck = RentalDescriptionMeta.cityDeliveryFeeRub(desc);
        if ("pickup".equals(deliveryChoice)) {
            if ("delivery".equals(dm)) {
                return DealCreateResult.fail("delivery_not_available", "Для этого объявления доступна только доставка");
            }
        } else if ("delivery_city".equals(deliveryChoice)) {
            boolean cityOk = "delivery".equals(dm) || "both".equals(dm)
                    || cityFeeCheck.compareTo(BigDecimal.ZERO) > 0
                    || RentalDescriptionMeta.hasCityDeliveryLine(desc);
            if (!cityOk) {
                return DealCreateResult.fail("delivery_not_available", "Доставка по городу недоступна для этого объявления");
            }
        } else if ("delivery_out_of_city".equals(deliveryChoice)) {
            if (!RentalDescriptionMeta.outOfCityNegotiated(desc)) {
                return DealCreateResult.fail("delivery_not_available", "Доставка за город недоступна");
            }
        } else {
            deliveryChoice = "pickup";
        }

        BigDecimal deposit = RentalDescriptionMeta.depositRub(desc).max(BigDecimal.ZERO);
        BigDecimal firstPeriod;
        if ("hourly".equals(periodMode)) {
            firstPeriod = RentalDescriptionMeta.hourlyRateRub(desc);
            if (firstPeriod.compareTo(BigDecimal.ZERO) <= 0) {
                return DealCreateResult.fail("invalid_period", "Почасовая аренда для этого объявления не настроена");
            }
        } else {
            firstPeriod = r.getPricePerPeriod() != null ? r.getPricePerPeriod() : BigDecimal.ZERO;
        }
        firstPeriod = firstPeriod.setScale(2, RoundingMode.HALF_UP);

        BigDecimal deliveryFee = BigDecimal.ZERO;
        if ("delivery_city".equals(deliveryChoice)) {
            deliveryFee = RentalDescriptionMeta.cityDeliveryFeeRub(desc).setScale(2, RoundingMode.HALF_UP);
        }

        BigDecimal total = deposit.add(firstPeriod).add(deliveryFee).setScale(2, RoundingMode.HALF_UP);

        Deal d = Deal.builder()
                .dealType("rental")
                .status("draft")
                .rentalListingId(listingId)
                .tenantId(userId)
                .landlordId(r.getOwnerId())
                .startedAt(Instant.now())
                .rentalPeriodMode(periodMode)
                .deliveryChoice(deliveryChoice)
                .deliveryFeeRub(deliveryFee)
                .escrowDepositRub(deposit)
                .escrowFirstPeriodRub(firstPeriod)
                .totalAmountRub(total)
                .build();
        d = dealRepository.save(d);

        String title = "Бронь: " + (r.getTitle().length() > 80 ? r.getTitle().substring(0, 77) + "..." : r.getTitle());
        if (total.compareTo(BigDecimal.ZERO) > 0) {
            if (!escrowPaymentService.holdFromWalletForRentalBooking(
                    d, userId, r.getOwnerId(), deposit, firstPeriod, deliveryFee, listingId, title)) {
                dealRepository.delete(d);
                return DealCreateResult.fail("insufficient_balance",
                        "Недостаточно средств на кошельке для бронирования. Пополните баланс в разделе «Кошелёк».");
            }
            d.setStatus("active");
            d.setBookingFreeUntilAt(Instant.now().plus(60, ChronoUnit.MINUTES));
            d = dealRepository.save(d);
        } else {
            d.setStatus("active");
            d.setBookingFreeUntilAt(Instant.now().plus(60, ChronoUnit.MINUTES));
            d = dealRepository.save(d);
        }
        notificationService.notifyRentalBooked(userId, r.getOwnerId(), d.getId(), listingId, r.getTitle());
        return DealCreateResult.ok(d);
    }

    /**
     * Customer selects a specific executor from task responses.
     */
    @Transactional
    public Optional<Deal> createTaskDealWithExecutor(UUID customerId, UUID listingId, UUID executorId) {
        if (!canCreateDeal(customerId)) return Optional.empty();
        if (executorId == null) return Optional.empty();
        User executor = userRepository.findById(executorId).orElse(null);
        if (executor == null || !ChildProfilePolicy.isPublicTaskExecutorEligible(executor)) {
            return Optional.empty();
        }
        return taskListingRepository.findById(listingId)
                .filter(t -> customerId.equals(t.getCustomerId()))
                .flatMap(t -> {
                    boolean hasOpenDeal = dealRepository.findByTaskListingId(listingId).stream()
                            .anyMatch(d -> "draft".equals(d.getStatus()) || "active".equals(d.getStatus())
                                    || "pending_escrow".equals(d.getStatus()));
                    if (hasOpenDeal) return Optional.empty();
                    BigDecimal reward = nz(t.getRewardAmount()).setScale(2, RoundingMode.HALF_UP);
                    Deal d = Deal.builder()
                            .dealType("task")
                            .status("active")
                            .taskListingId(listingId)
                            .customerId(customerId)
                            .executorId(executorId)
                            .totalAmountRub(reward.compareTo(BigDecimal.ZERO) > 0 ? reward : null)
                            .startedAt(Instant.now())
                            .build();
                    Deal saved = dealRepository.save(d);
                    if (reward.compareTo(BigDecimal.ZERO) > 0) {
                        escrowPaymentService.attachWalletHeldEscrowToTaskDeal(
                                saved.getId(), customerId, executorId, listingId, reward);
                    }
                    activateTaskListingIfOpen(t);
                    notificationService.notifyTaskExecutorSelected(
                            executorId, customerId, listingId, saved.getId());
                    return Optional.of(dealRepository.findById(saved.getId()).orElse(saved));
                });
    }

    /**
     * Старт окна «время на дорогу» (после льготы {@link #TASK_EXECUTOR_GRACE_MINUTES} мин с момента {@code startedAt}).
     * Идемпотентно: если уже задано — не меняем.
     */
    private void openTaskTravelWindow(Deal deal) {
        if (deal == null) return;
        if (!"task".equals(deal.getDealType())) return;
        if (deal.getTaskTravelStartedAt() != null) return;
        Instant now = Instant.now();
        deal.setTaskTravelStartedAt(now);
        deal.setTaskTravelFreeUntilAt(now.plus(TASK_TRAVEL_MINUTES, ChronoUnit.MINUTES));
        deal.setTaskTravelExtensionRequestedAt(null);
        dealRepository.save(deal);
    }

    /**
     * Открываем таймер «дорога» для сделок, у которых прошла 10-минутная льгота после назначения исполнителя.
     */
    private void repairTaskDealsMissingTravelWindow() {
        Instant eligibleBefore = Instant.now().minus(TASK_EXECUTOR_GRACE_MINUTES, ChronoUnit.MINUTES);
        List<Deal> broken;
        try {
            broken = dealRepository.findTaskDealsEligibleToOpenTravel(eligibleBefore);
        } catch (Exception e) {
            log.warn("findTaskDealsEligibleToOpenTravel failed: {}", e.getMessage());
            return;
        }
        for (Deal d : broken) {
            try {
                openTaskTravelWindow(d);
            } catch (Exception e) {
                log.warn("repair task travel for deal {} failed: {}", d.getId(), e.getMessage());
            }
        }
    }

    private void activateTaskListingIfOpen(TaskListing t) {
        if (t == null) return;
        String st = t.getListingStatus() != null ? t.getListingStatus() : "open";
        if ("open".equals(st) || "pending_selection".equals(st)) {
            t.setListingStatus("active");
            t.setExecutorSelectionDeadlineAt(null);
            taskListingRepository.save(t);
        }
    }

    private void archiveTaskListingCompleted(UUID taskListingId) {
        taskListingRepository.findById(taskListingId).ifPresent(t -> {
            t.setListingStatus("archived");
            t.setArchivedReason("completed");
            taskListingRepository.save(t);
        });
    }

    private void archiveRentalListingCompleted(UUID rentalListingId) {
        rentalListingRepository.findById(rentalListingId).ifPresent(r -> {
            r.setListingStatus("archived");
            r.setArchivedReason("completed");
            rentalListingRepository.save(r);
        });
    }

    public Optional<Deal> getLatestTaskDeal(UUID listingId) {
        return dealRepository.findFirstByTaskListingIdOrderByStartedAtDesc(listingId);
    }

    public Optional<Deal> getDeal(UUID dealId) {
        return dealRepository.findById(dealId);
    }

    /** Сделка только для участника (IDOR-защита). */
    public Optional<Deal> getDealForParticipant(UUID dealId, UUID userId) {
        return dealRepository.findById(dealId)
                .filter(d -> isParticipant(d, userId));
    }

    public List<Deal> getDealsForUser(UUID userId) {
        return dealRepository.findByTenantIdOrLandlordIdOrCustomerIdOrExecutorId(userId, userId, userId, userId);
    }

    /**
     * Регламентные операции по сделкам. Автосписания аренды по таймеру брони НЕТ:
     * первый период и доставка перечисляются только после фактической передачи вещи арендатору.
     * Если бесплатная бронь истекла (плюс льготное время) и передача так и не началась —
     * бронь автоотменяется с полным возвратом заморозки арендатору.
     */
    @Transactional
    public void processExpiredRentalBookings(Instant now) {
        processHandoverInspectionTimeouts(now);
        processRentalBookingGraceExpirations(now);
        processExecutorSelectionTimeouts(now);
        repairTaskDealsMissingTravelWindow();
        processExpiredTaskDeals(now);
    }

    /**
     * Автоотмена просроченных броней: бесплатное окно + {@link #BOOKING_EXPIRY_GRACE_MINUTES} мин
     * прошло, ни одна из сторон не начала передачу (нет «Я на месте», подтверждений получения/передачи,
     * нет ожидающего запроса продления) — полный возврат заморозки арендатору, объявление снова доступно.
     */
    @Transactional
    public void processRentalBookingGraceExpirations(Instant now) {
        Instant cutoff = now.minus(BOOKING_EXPIRY_GRACE_MINUTES, ChronoUnit.MINUTES);
        List<Deal> due;
        try {
            due = dealRepository.findRentalBookingsExpiredWithoutHandover(cutoff);
        } catch (Exception e) {
            log.warn("processRentalBookingGraceExpirations query failed: {}", e.getMessage());
            return;
        }
        for (Deal d : due) {
            try {
                if (d.getTenantId() == null || d.getRentalListingId() == null) {
                    continue;
                }
                BigDecimal total = nz(d.getTotalAmountRub());
                if (total.compareTo(BigDecimal.ZERO) > 0) {
                    escrowPaymentService.refundHeldEscrow(d.getId(), total, "Автоотмена брони");
                    if (!walletService.releaseRentalEscrowFullRefundToTenant(
                            d.getTenantId(), total, d.getId(), d.getRentalListingId(),
                            "Автоотмена брони: вещь не передана в срок")) {
                        log.warn("booking expiry: refund failed for deal {}", d.getId());
                        continue;
                    }
                }
                d.setStatus("cancelled");
                d.setCompletedAt(now);
                d.setBookingFreeUntilAt(null);
                d.setRentalNextChargeAt(null);
                d.setHandoverInspectionEndsAt(null);
                dealRepository.save(d);
                rentalListingRepository.findById(d.getRentalListingId()).ifPresent(listing ->
                        notificationService.notifyRentalBookingExpired(
                                d.getTenantId(), d.getLandlordId(), d.getId(),
                                d.getRentalListingId(), listing.getTitle()));
            } catch (Exception e) {
                log.warn("booking expiry failed for deal {}: {}", d.getId(), e.getMessage());
            }
        }
    }

    /**
     * Режим «выбор исполнителя»: если заказчик не выбрал за 30 минут с первого отклика — назначается первый откликнувшийся,
     * сделка создаётся; таймер «дорога» ({@link #TASK_TRAVEL_MINUTES} мин) открывается автоматически через {@link #TASK_EXECUTOR_GRACE_MINUTES} минут после назначения.
     */
    @Transactional
    public void processExecutorSelectionTimeouts(Instant now) {
        List<TaskListing> due;
        try {
            due = taskListingRepository.findByListingStatusAndExecutorSelectionDeadlineAtIsNotNullAndExecutorSelectionDeadlineAtBefore(
                    "pending_selection", now);
        } catch (Exception e) {
            log.warn("processExecutorSelectionTimeouts query failed: {}", e.getMessage());
            return;
        }
        for (TaskListing t : due) {
            try {
                autoAssignFirstResponderIfTimedOut(t);
            } catch (Exception e) {
                log.warn("autoAssignFirstResponder failed listing {}: {}", t.getId(), e.getMessage());
            }
        }
    }

    private void autoAssignFirstResponderIfTimedOut(TaskListing t) {
        UUID listingId = t.getId();
        boolean hasOpenDeal = dealRepository.findByTaskListingId(listingId).stream()
                .anyMatch(d -> "task".equals(d.getDealType())
                        && ("draft".equals(d.getStatus()) || "active".equals(d.getStatus())
                        || "pending_confirmation".equals(d.getStatus()) || "pending_payment".equals(d.getStatus())
                        || "pending_escrow".equals(d.getStatus())));
        if (hasOpenDeal) {
            t.setExecutorSelectionDeadlineAt(null);
            taskListingRepository.save(t);
            return;
        }
        List<DealChat> chats = dealChatRepository.findByTaskListingIdOrderByCreatedAtAsc(listingId);
        if (chats.isEmpty()) {
            t.setExecutorSelectionDeadlineAt(null);
            taskListingRepository.save(t);
            return;
        }
        UUID firstResponderId = chats.get(0).getResponderId();
        Optional<Deal> created = createTaskDealWithExecutor(t.getCustomerId(), listingId, firstResponderId);
        if (created.isEmpty()) {
            log.warn("autoAssign: could not create deal for listing {} responder {}", listingId, firstResponderId);
            t.setExecutorSelectionDeadlineAt(null);
            taskListingRepository.save(t);
            return;
        }
        Deal d = created.get();
        notificationService.notifyTaskExecutorAutoAssigned(t.getCustomerId(), firstResponderId, listingId, d.getId());
    }

    /**
     * Автосанкции по заданиям:
     * - сделка создана, но не стартовало окно на дорогу в течение TASK_ANOMALY_NO_TRAVEL_AFTER_MINUTES (аномалия) → штраф 50% и перевыставление
     * - окно на дорогу истекло, исполнитель не подтвердил прибытие («Приступить к выполнению») → штраф 50% и перевыставление
     *
     * Важно: объявление остаётся опубликованным (эскроу остаётся замороженным), чтобы другой исполнитель мог взять задание.
     */
    @Transactional
    public void processExpiredTaskDeals(Instant now) {
        try {
            Instant before = now.minus(TASK_ANOMALY_NO_TRAVEL_AFTER_MINUTES, ChronoUnit.MINUTES);
            List<Deal> noStart = dealRepository.findTaskDealsStartTimedOut(before);
            for (Deal d : noStart) {
                try {
                    applyTaskNoShowPenaltyAndRelist(d, now, "no_start_timeout");
                } catch (Exception e) {
                    log.warn("task no-start timeout failed for deal {}: {}", d.getId(), e.getMessage());
                }
            }
        } catch (Exception e) {
            log.warn("processExpiredTaskDeals no-start batch failed: {}", e.getMessage());
        }
        try {
            List<Deal> travel = dealRepository.findTaskDealsTravelTimedOut(now);
            for (Deal d : travel) {
                try {
                    applyTaskNoShowPenaltyAndRelist(d, now, "travel_timeout");
                } catch (Exception e) {
                    log.warn("task travel timeout failed for deal {}: {}", d.getId(), e.getMessage());
                }
            }
        } catch (Exception e) {
            log.warn("processExpiredTaskDeals travel batch failed: {}", e.getMessage());
        }
    }

    private void applyTaskNoShowPenaltyAndRelist(Deal d, Instant now, String reason) {
        if (d == null) return;
        if (!"task".equals(d.getDealType())) return;
        if (!("active".equals(d.getStatus()) || "draft".equals(d.getStatus()))) return;
        if (d.getTaskListingId() == null || d.getCustomerId() == null || d.getExecutorId() == null) return;

        TaskListing t = taskListingRepository.findById(d.getTaskListingId()).orElse(null);
        if (t == null) return;

        BigDecimal reward = nz(t.getRewardAmount()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal penalty = financeProperties.cancellationPenaltyOf(reward);

        BigDecimal taken = walletService.transferTaskCancelPenaltyToCustomer(
                d.getExecutorId(), d.getCustomerId(), penalty, d.getId(), d.getTaskListingId(),
                "Штраф исполнителя: не приступил/просрочил (" + reason + ")");
        d.setTaskCancelPenaltyRub(taken);
        d.setStatus("cancelled");
        d.setCompletedAt(now);
        dealRepository.save(d);

        // Перевыставляем объявление, чтобы другие могли откликнуться.
        // Эскроу НЕ размораживаем — вознаграждение уже было заморожено при публикации.
        if (!"archived".equals(t.getListingStatus())) {
            t.setListingStatus("open");
            t.setArchivedReason(null);
            taskListingRepository.save(t);
        }
    }

    /**
     * Заказчик снимает активное задание с публикации.
     * Если исполнитель уже в пути или у заказчика (окно на дорогу началось) — штраф 50% в пользу исполнителя.
     * После снятия: сделка отменяется, объявление архивируется, остаток эскроу возвращается заказчику.
     */
    @Transactional
    public boolean customerUnpublishTaskListing(UUID listingId, UUID customerId) {
        if (listingId == null || customerId == null) return false;
        TaskListing t = taskListingRepository.findById(listingId).orElse(null);
        if (t == null || !customerId.equals(t.getCustomerId())) return false;
        if ("archived".equals(t.getListingStatus())) return false;

        Deal active = dealRepository.findByTaskListingId(listingId).stream()
                .filter(d -> "task".equals(d.getDealType()))
                .filter(d -> List.of("draft", "active", "pending_confirmation", "pending_payment", "pending_escrow").contains(d.getStatus()))
                .findFirst()
                .orElse(null);

        BigDecimal reward = nz(t.getRewardAmount()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal penalty = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        UUID executorId = active != null ? active.getExecutorId() : null;

        if (active != null && executorId != null) {
            boolean executorInProgress = active.getTaskTravelStartedAt() != null;
            if (executorInProgress) {
                penalty = financeProperties.cancellationPenaltyOf(reward);
                // Платим штраф из заморозки/баланса заказчика исполнителю (без комиссии).
                if (!walletService.payExecutorPenaltyFromTaskEscrowNoFee(
                        customerId, executorId, penalty, active.getId(), listingId,
                        "Штраф заказчика: снятие задания с публикации во время поездки")) {
                    return false;
                }
                active.setTaskCancelPenaltyRub(penalty);
            } else {
                active.setTaskCancelPenaltyRub(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
            }
            active.setStatus("cancelled");
            active.setCompletedAt(Instant.now());
            dealRepository.save(active);
        }

        // Возвращаем остаток эскроу (вознаграждение уже было заморожено на user.frozenBalance).
        BigDecimal refund = reward.subtract(penalty).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        walletService.unfreezeTaskEscrow(customerId, refund, listingId, "Снятие задания с публикации");

        t.setListingStatus("archived");
        t.setArchivedReason("cancelled");
        taskListingRepository.save(t);
        return true;
    }

    /**
     * По истечении 10 минут после «Я на месте»: автоподтверждение получения арендатором (без списания).
     * Списание и старт аренды — только после подтверждения передачи арендодателем.
     */
    @Transactional
    public void processHandoverInspectionTimeouts(Instant now) {
        List<Deal> due = dealRepository.findRentalActiveHandoverInspectionTimedOut(now);
        for (Deal d : due) {
            try {
                if (d.getTenantReceiptConfirmedAt() != null) {
                    d.setHandoverInspectionEndsAt(null);
                    dealRepository.save(d);
                    continue;
                }
                d.setTenantReceiptConfirmedAt(Instant.now());
                d.setHandoverInspectionEndsAt(null);
                dealRepository.save(d);
                if (d.getLandlordId() != null && d.getRentalListingId() != null) {
                    rentalListingRepository.findById(d.getRentalListingId()).ifPresent(listing ->
                            notificationService.notifyTenantConfirmedReceipt(
                                    d.getLandlordId(), d.getId(), d.getRentalListingId(), listing.getTitle()));
                }
            } catch (Exception e) {
                log.warn("handover inspection timeout failed for deal {}: {}", d.getId(), e.getMessage());
            }
        }
    }

    private static boolean isRentalHandoverPayoutComplete(Deal d) {
        if (!d.isFirstPeriodPaidToLandlord()) {
            return false;
        }
        if (nz(d.getDeliveryFeeRub()).compareTo(BigDecimal.ZERO) > 0) {
            return d.isDeliveryFeePaidToLandlord();
        }
        return true;
    }

    /** Результат подтверждения оплаты по сделке. */
    public enum PaymentConfirmResult {
        CONFIRMED,
        NOT_PAID,
        PAYMENTS_UNAVAILABLE,
        NOT_FOUND
    }

    /**
     * Активация сделки строго по подтверждённому платежу: статус платежа проверяется
     * у провайдера (PaymentProvider.checkPaymentStatus). Без succeeded-платежа сделка
     * в active не переводится.
     */
    @Transactional
    public PaymentConfirmResult confirmDealPayment(UUID dealId, UUID userId) {
        Deal d = dealRepository.findById(dealId)
                .filter(x -> isParticipant(x, userId))
                .orElse(null);
        if (d == null) {
            return PaymentConfirmResult.NOT_FOUND;
        }
        if ("active".equals(d.getStatus()) || "completed".equals(d.getStatus())) {
            return PaymentConfirmResult.CONFIRMED;
        }
        var escrowOpt = escrowPaymentService.findByDealId(dealId);
        if (escrowOpt.isPresent()) {
            DealEscrow escrow = escrowOpt.get();
            if ("held".equals(escrow.getStatus()) || "settled".equals(escrow.getStatus())) {
                if ("pending_escrow".equals(d.getStatus()) || "draft".equals(d.getStatus())) {
                    d.setStatus("active");
                    dealRepository.save(d);
                }
                return PaymentConfirmResult.CONFIRMED;
            }
            String paymentId = escrow.getExternalPaymentId();
            if (paymentId != null && !paymentId.isBlank()) {
                if (!paymentProvider.isConfigured() && !paymentProvider.isStubMode()) {
                    return PaymentConfirmResult.PAYMENTS_UNAVAILABLE;
                }
                String status = paymentProvider.checkPaymentStatus(paymentId).orElse(null);
                if ("succeeded".equals(status) && escrowPaymentService.onHoldSucceeded(dealId, paymentId)) {
                    return PaymentConfirmResult.CONFIRMED;
                }
            }
            return PaymentConfirmResult.NOT_PAID;
        }
        String paymentId = d.getYookassaPaymentId();
        if (paymentId == null || paymentId.isBlank()) {
            return PaymentConfirmResult.NOT_PAID;
        }
        if (!paymentProvider.isConfigured() && !paymentProvider.isStubMode()) {
            return PaymentConfirmResult.PAYMENTS_UNAVAILABLE;
        }
        String status = paymentProvider.checkPaymentStatus(paymentId).orElse(null);
        if (!"succeeded".equals(status)) {
            return PaymentConfirmResult.NOT_PAID;
        }
        d.setStatus("active");
        dealRepository.save(d);
        return PaymentConfirmResult.CONFIRMED;
    }

    /**
     * Исполнитель отмечает задание как выполненное → статус pending_confirmation.
     * Заказчик увидит кнопку подтверждения.
     */
    @Transactional
    public boolean executorMarkDone(UUID dealId, UUID executorId) {
        return dealRepository.findById(dealId)
                .filter(d -> "task".equals(d.getDealType()))
                .filter(d -> executorId.equals(d.getExecutorId()))
                .filter(d -> d.getTaskExecutionStartedAt() != null)
                .filter(d -> "active".equals(d.getStatus()) || "draft".equals(d.getStatus()))
                .map(d -> {
                    d.setStatus("pending_confirmation");
                    dealRepository.save(d);
                    if (d.getCustomerId() != null && d.getTaskListingId() != null) {
                        notificationService.notifyTaskMarkedDoneByExecutor(
                                d.getCustomerId(), d.getId(), d.getTaskListingId(), executorId);
                    }
                    return true;
                })
                .orElse(false);
    }

    /**
     * Старт окна «время на дорогу» (60 мин) — вызывается автоматически при назначении исполнителя;
     * повторный вызов безопасен (поля уже заданы — не меняем).
     */
    @Transactional
    public boolean executorStartTaskTravel(UUID dealId, UUID executorId) {
        return dealRepository.findById(dealId)
                .filter(d -> "task".equals(d.getDealType()))
                .filter(d -> executorId.equals(d.getExecutorId()))
                .filter(d -> "active".equals(d.getStatus()) || "draft".equals(d.getStatus()))
                .map(d -> {
                    openTaskTravelWindow(d);
                    return true;
                })
                .orElse(false);
    }

    /**
     * Исполнитель у заказчика: «Приступить к выполнению» — после окончания окна на дорогу
     * или досрочно с флагом {@code early_arrival} в теле запроса. Фиксирует прибытие;
     * старт работы для «выполнено» — только после {@link #customerConfirmExecutorArrival}.
     */
    @Transactional
    public boolean executorBeginTaskExecution(UUID dealId, UUID executorId, Map<String, Object> body,
                                            String ip, String userAgent) {
        boolean earlyArrival = body != null && Boolean.TRUE.equals(body.get("early_arrival"));
        boolean identityConfirmed = body != null && Boolean.TRUE.equals(body.get("identity_confirmed"));
        if (!identityConfirmed) {
            return false;
        }
        Optional<Deal> opt = dealRepository.findById(dealId)
                .filter(d -> "task".equals(d.getDealType()))
                .filter(d -> executorId.equals(d.getExecutorId()))
                .filter(d -> "active".equals(d.getStatus()) || "draft".equals(d.getStatus()));
        if (opt.isEmpty()) {
            return false;
        }
        Deal d = opt.get();
        if (d.getTaskExecutorReportedArrivalAt() != null) {
            return true;
        }
        if (d.getTaskTravelStartedAt() == null) {
            return false;
        }
        Instant freeUntil = d.getTaskTravelFreeUntilAt();
        if (freeUntil == null) {
            freeUntil = d.getTaskTravelStartedAt().plus(TASK_TRAVEL_MINUTES, ChronoUnit.MINUTES);
        }
        Instant now = Instant.now();
        if (now.isBefore(freeUntil) && !earlyArrival) {
            return false;
        }
        consentService.accept(executorId, CONSENT_TASK_IDENTITY_EXECUTOR, CONSENT_DOCS_VERSION, ip, userAgent);
        d.setExecutorIdentityConfirmedAt(now);
        d.setTaskExecutorReportedArrivalAt(now);
        dealRepository.save(d);
        if (d.getCustomerId() != null && d.getTaskListingId() != null) {
            notificationService.notifyTaskExecutorArrivalReported(
                    d.getCustomerId(), executorId, d.getId(), d.getTaskListingId());
        }
        return true;
    }

    /**
     * Заказчик подтверждает прибытие исполнителя — после этого открывается «Задание выполнено» у исполнителя.
     */
    @Transactional
    public boolean customerConfirmExecutorArrival(UUID dealId, UUID customerId, Map<String, Object> body,
                                                  String ip, String userAgent) {
        boolean identityConfirmed = body != null && Boolean.TRUE.equals(body.get("identity_confirmed"));
        if (!identityConfirmed) {
            return false;
        }
        Optional<Deal> opt = dealRepository.findById(dealId)
                .filter(d -> "task".equals(d.getDealType()))
                .filter(d -> customerId.equals(d.getCustomerId()))
                .filter(d -> "active".equals(d.getStatus()) || "draft".equals(d.getStatus()));
        if (opt.isEmpty()) {
            return false;
        }
        Deal d = opt.get();
        if (d.getTaskExecutorReportedArrivalAt() == null) {
            return false;
        }
        if (d.getTaskExecutionStartedAt() != null) {
            return true;
        }
        Instant now = Instant.now();
        consentService.accept(customerId, CONSENT_TASK_IDENTITY_CUSTOMER, CONSENT_DOCS_VERSION, ip, userAgent);
        d.setCustomerIdentityConfirmedAt(now);
        d.setTaskExecutionStartedAt(now);
        dealRepository.save(d);
        if (d.getExecutorId() != null && d.getTaskListingId() != null) {
            notificationService.notifyTaskCustomerConfirmedArrival(
                    d.getExecutorId(), customerId, d.getId(), d.getTaskListingId());
        }
        return true;
    }

    /**
     * Исполнитель просит увеличить время на дорогу (видит заказчик).
     */
    @Transactional
    public boolean requestTaskTravelExtension(UUID dealId, UUID executorId) {
        final int MAX_TOTAL_EXTENSION_MINUTES = 180;
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null) return false;
        if (!"task".equals(d.getDealType())) return false;
        if (d.getExecutorId() == null || !d.getExecutorId().equals(executorId)) return false;
        if (!("active".equals(d.getStatus()) || "draft".equals(d.getStatus()))) return false;
        if (d.getTaskTravelStartedAt() == null) return false;
        if (d.getTaskExecutorReportedArrivalAt() != null) return false;
        int used = Math.max(0, d.getTaskTravelExtensionTotalMinutes());
        if (used >= MAX_TOTAL_EXTENSION_MINUTES) return false;
        if (d.getTaskTravelExtensionRequestedAt() != null) return true;
        d.setTaskTravelExtensionRequestedAt(Instant.now());
        dealRepository.save(d);
        if (d.getCustomerId() != null && d.getTaskListingId() != null) {
            notificationService.notifyTaskTravelExtensionRequested(
                    d.getCustomerId(), executorId, d.getId(), d.getTaskListingId());
        }
        return true;
    }

    /**
     * Заказчик увеличивает время на дорогу на N минут (30/60/90), лимит 180 минут суммарно.
     */
    @Transactional
    public boolean grantTaskTravelExtension(UUID dealId, UUID customerId, int minutes) {
        final int MAX_TOTAL_EXTENSION_MINUTES = 180;
        if (minutes != 30 && minutes != 60 && minutes != 90) return false;
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null) return false;
        if (!"task".equals(d.getDealType())) return false;
        if (d.getCustomerId() == null || !d.getCustomerId().equals(customerId)) return false;
        if (!("active".equals(d.getStatus()) || "draft".equals(d.getStatus()))) return false;
        if (d.getTaskTravelStartedAt() == null) return false;
        if (d.getTaskExecutorReportedArrivalAt() != null) return false;
        if (d.getTaskTravelExtensionRequestedAt() == null) return false;
        int used = Math.max(0, d.getTaskTravelExtensionTotalMinutes());
        if (used + minutes > MAX_TOTAL_EXTENSION_MINUTES) return false;
        Instant base = d.getTaskTravelFreeUntilAt();
        if (base == null) {
            base = d.getTaskTravelStartedAt().plus(TASK_TRAVEL_MINUTES, ChronoUnit.MINUTES);
        }
        Instant start = base.isAfter(Instant.now()) ? base : Instant.now();
        d.setTaskTravelFreeUntilAt(start.plus(minutes, ChronoUnit.MINUTES));
        d.setTaskTravelExtensionRequestedAt(null);
        d.setTaskTravelExtensionTotalMinutes(used + minutes);
        dealRepository.save(d);
        if (d.getExecutorId() != null && d.getTaskListingId() != null) {
            notificationService.notifyTaskTravelExtensionGranted(
                    d.getExecutorId(), customerId, d.getId(), d.getTaskListingId(), minutes);
        }
        return true;
    }

    /** Результат отмены задания исполнителем. */
    public record ExecutorCancelOutcome(Deal deal, String error, String message) {
        public boolean ok() {
            return deal != null;
        }
        static ExecutorCancelOutcome ok(Deal d) {
            return new ExecutorCancelOutcome(d, null, null);
        }
        static ExecutorCancelOutcome fail(String error, String message) {
            return new ExecutorCancelOutcome(null, error, message);
        }
    }

    /**
     * Исполнитель отменяет задание.
     * Первые {@link #TASK_EXECUTOR_GRACE_MINUTES} минут после назначения — без штрафа (дорога ещё не открыта).
     * После старта «дороги» или выполнения у заказчика — штраф (доля по конфигу) от вознаграждения.
     * Штраф удерживается строго полностью (с баланса, при нехватке — с заморозки);
     * если средств не хватает — отмена блокируется до пополнения кошелька.
     * Вознаграждение (эскроу) возвращается заказчику полностью.
     */
    @Transactional
    public ExecutorCancelOutcome cancelTaskDealByExecutor(UUID dealId, UUID executorId) {
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null) return ExecutorCancelOutcome.fail("not_found", "Сделка не найдена");
        if (!"task".equals(d.getDealType())) return ExecutorCancelOutcome.fail("invalid_state", "Не сделка задания");
        if (d.getExecutorId() == null || !d.getExecutorId().equals(executorId)) {
            return ExecutorCancelOutcome.fail("forbidden", "Вы не исполнитель по этой сделке");
        }
        if (!("active".equals(d.getStatus()) || "draft".equals(d.getStatus()))) {
            return ExecutorCancelOutcome.fail("invalid_state", "Сделку в текущем статусе отменить нельзя");
        }
        if (d.getTaskListingId() == null || d.getCustomerId() == null) {
            return ExecutorCancelOutcome.fail("invalid_state", "Некорректные данные сделки");
        }

        TaskListing t = taskListingRepository.findById(d.getTaskListingId()).orElse(null);
        if (t == null) return ExecutorCancelOutcome.fail("not_found", "Задание не найдено");

        BigDecimal reward = nz(t.getRewardAmount()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal penalty = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        Instant assigned = d.getStartedAt();
        Instant graceEnd = assigned != null
                ? assigned.plus(TASK_EXECUTOR_GRACE_MINUTES, ChronoUnit.MINUTES)
                : null;
        boolean inFreeCancelGrace = d.getTaskTravelStartedAt() == null
                && graceEnd != null
                && Instant.now().isBefore(graceEnd);
        if (inFreeCancelGrace) {
            penalty = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        } else if (d.getTaskTravelStartedAt() != null || d.getTaskExecutionStartedAt() != null
                || d.getTaskExecutorReportedArrivalAt() != null) {
            penalty = financeProperties.cancellationPenaltyOf(reward);
        } else {
            // Льгота истекла, окно на дорогу ещё не записано (лаг обработки) — всё равно считаем отказом исполнителя.
            penalty = financeProperties.cancellationPenaltyOf(reward);
        }

        // Штраф исполнителя → заказчику: строго полностью, иначе отмена блокируется.
        if (penalty.compareTo(BigDecimal.ZERO) > 0) {
            if (!walletService.transferTaskCancelPenaltyToCustomerStrict(
                    d.getExecutorId(), d.getCustomerId(), penalty, d.getId(), d.getTaskListingId(),
                    "Штраф исполнителя: отмена задания")) {
                return ExecutorCancelOutcome.fail("insufficient_penalty_funds",
                        "Для отмены требуется оплатить штраф " + penalty.toPlainString()
                                + " ₽. Недостаточно средств на балансе — пополните кошелёк.");
            }
            d.setTaskCancelPenaltyRub(penalty);
        } else {
            d.setTaskCancelPenaltyRub(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        }

        // Возврат эскроу заказчику (полностью).
        walletService.unfreezeTaskEscrow(d.getCustomerId(), reward, d.getTaskListingId(),
                "Возврат заморозки: отмена исполнителем");

        d.setStatus("cancelled");
        d.setCompletedAt(Instant.now());
        Deal saved = dealRepository.save(d);

        // Снова в общую ленту: при active объявление не попадало в bbox; эскроу после unfreeze — заморозить снова.
        if (!"archived".equals(t.getListingStatus())) {
            t.setListingStatus("open");
            t.setArchivedReason(null);
            t.setExecutorSelectionDeadlineAt(null);
            taskListingRepository.save(t);
            String ledgerTitle = taskListingFirstLineTitle(t.getDescription());
            if (!walletService.freezeTaskEscrow(d.getCustomerId(), reward, t.getId(),
                    "Заморозка: задание снова в ленте — " + ledgerTitle)) {
                log.warn("cancelTaskDealByExecutor: re-freeze failed for listing {} customer {}", t.getId(), d.getCustomerId());
            }
        }
        if (d.getCustomerId() != null && d.getExecutorId() != null && d.getTaskListingId() != null) {
            notificationService.notifyTaskExecutorCancelled(
                    d.getCustomerId(), d.getTaskListingId(), saved.getId(), d.getExecutorId());
        }
        return ExecutorCancelOutcome.ok(saved);
    }

    /**
     * Исполнитель отменяет задание по несоответствию описанию после прибытия к заказчику — без штрафа.
     * Обязателен непустой комментарий; фото/видео опциональны.
     */
    @Transactional
    public Optional<Deal> cancelTaskDueToDescriptionMismatch(
            UUID dealId, UUID executorId, String comment, List<String> mediaUrls) {
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null) return Optional.empty();
        if (!"task".equals(d.getDealType())) return Optional.empty();
        if (d.getExecutorId() == null || !d.getExecutorId().equals(executorId)) return Optional.empty();
        if (!("active".equals(d.getStatus()) || "draft".equals(d.getStatus()))) return Optional.empty();
        if (d.getTaskListingId() == null || d.getCustomerId() == null) return Optional.empty();

        String trimmedComment = comment != null ? comment.trim() : "";
        if (trimmedComment.isEmpty()) return Optional.empty();

        boolean arrived = d.getTaskExecutorReportedArrivalAt() != null
                || d.getTaskExecutionStartedAt() != null;
        if (!arrived) return Optional.empty();

        TaskListing t = taskListingRepository.findById(d.getTaskListingId()).orElse(null);
        if (t == null) return Optional.empty();

        BigDecimal reward = nz(t.getRewardAmount()).setScale(2, RoundingMode.HALF_UP);

        walletService.unfreezeTaskEscrow(d.getCustomerId(), reward, d.getTaskListingId(),
                "Возврат заморозки: задание не соответствует описанию");

        d.setTaskCancelPenaltyRub(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        d.setTaskMismatchCancelComment(trimmedComment);
        List<String> urls = mediaUrls != null
                ? mediaUrls.stream().filter(u -> u != null && !u.isBlank()).map(String::trim).toList()
                : List.of();
        d.setTaskMismatchCancelMediaUrls(urls.isEmpty() ? null : urls);
        d.setStatus("cancelled");
        d.setCompletedAt(Instant.now());
        Deal saved = dealRepository.save(d);

        if (!"archived".equals(t.getListingStatus())) {
            t.setListingStatus("open");
            t.setArchivedReason(null);
            t.setExecutorSelectionDeadlineAt(null);
            taskListingRepository.save(t);
            String ledgerTitle = taskListingFirstLineTitle(t.getDescription());
            if (!walletService.freezeTaskEscrow(d.getCustomerId(), reward, t.getId(),
                    "Заморозка: задание снова в ленте — " + ledgerTitle)) {
                log.warn("cancelTaskDueToDescriptionMismatch: re-freeze failed for listing {} customer {}",
                        t.getId(), d.getCustomerId());
            }
        }
        if (d.getCustomerId() != null && d.getExecutorId() != null && d.getTaskListingId() != null) {
            notificationService.notifyTaskExecutorCancelled(
                    d.getCustomerId(), d.getTaskListingId(), saved.getId(), d.getExecutorId());
        }
        return Optional.of(saved);
    }

    private static String taskListingFirstLineTitle(String description) {
        if (description == null) {
            return "Задание";
        }
        String line = description.split("\\R", 2)[0].trim();
        if (line.length() > 120) {
            return line.substring(0, 117) + "...";
        }
        return line.isEmpty() ? "Задание" : line;
    }

    /**
     * Заказчик подтвердил, что работа принята (после исполнителя) → готов к «оплате»/закрытию.
     */
    @Transactional
    public boolean customerAcknowledgeTaskDone(UUID dealId, UUID customerId) {
        return dealRepository.findById(dealId)
                .filter(d -> "task".equals(d.getDealType()))
                .filter(d -> customerId.equals(d.getCustomerId()))
                .filter(d -> "pending_confirmation".equals(d.getStatus()))
                .map(d -> {
                    d.setStatus("pending_payment");
                    dealRepository.save(d);
                    return true;
                })
                .orElse(false);
    }

    /**
     * Заказчик нажимает «Оплатить задание» (из pending_payment → completed).
     * Демо: списание вознаграждения с заморозки заказчика и зачисление исполнителю.
     * Для аренды завершение идёт через acceptRentalReturn.
     */
    @Transactional
    public TaskDealCompletionResult completeTaskDeal(UUID dealId, UUID userId) {
        Optional<Deal> opt = dealRepository.findById(dealId)
                .filter(d -> "task".equals(d.getDealType()))
                .filter(d -> userId.equals(d.getCustomerId()))
                .filter(d -> "pending_payment".equals(d.getStatus()));
        if (opt.isEmpty()) {
            return TaskDealCompletionResult.INVALID;
        }
        Deal d = opt.get();
        int transfer = transferTaskRewardDemo(d);
        if (transfer < 0) {
            return TaskDealCompletionResult.INSUFFICIENT_FUNDS;
        }
        if (transfer == 0) {
            return TaskDealCompletionResult.INVALID;
        }
        d.setStatus("completed");
        d.setCompletedAt(Instant.now());
        dealRepository.save(d);
        if (d.getTaskListingId() != null) {
            archiveTaskListingCompleted(d.getTaskListingId());
        }
        if (d.getExecutorId() != null && d.getTaskListingId() != null) {
            taskListingRepository.findById(d.getTaskListingId()).ifPresent(t -> {
                java.math.BigDecimal gross = t.getRewardAmount() != null
                        ? t.getRewardAmount().setScale(2, java.math.RoundingMode.HALF_UP)
                        : java.math.BigDecimal.ZERO;
                java.math.BigDecimal fee = financeProperties.commissionOf(gross);
                java.math.BigDecimal netToExecutor = gross.subtract(fee);
                notificationService.notifyTaskPayoutReleased(
                        d.getExecutorId(), d.getId(), d.getTaskListingId(), netToExecutor);
            });
        }
        return TaskDealCompletionResult.SUCCESS;
    }

    /**
     * Перевод вознаграждения: с заморозки заказчика (демо-эскроу) исполнителю.
     *
     * @return 1 если ок (в т.ч. сумма 0 — без движения средств); 0 при ошибке данных; -1 при нехватке средств
     */
    private int transferTaskRewardDemo(Deal d) {
        if (d.getTaskListingId() == null || d.getCustomerId() == null || d.getExecutorId() == null) {
            return 1;
        }
        TaskListing task = taskListingRepository.findById(d.getTaskListingId()).orElse(null);
        if (task == null) {
            return 0;
        }
        BigDecimal amount = task.getRewardAmount();
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            return 1;
        }
        if (escrowPaymentService.isEscrowHeld(d.getId())) {
            if (!escrowPaymentService.settleHeldEscrow(d.getId(), d.getExecutorId(), amount)) {
                return -1;
            }
        }
        String line = task.getDescription() != null ? task.getDescription().split("\\R", 2)[0].trim() : "Задание";
        if (line.length() > 120) {
            line = line.substring(0, 117) + "...";
        }
        if (!walletService.payExecutorFromTaskEscrow(
                d.getCustomerId(), d.getExecutorId(), amount,
                d.getId(), d.getTaskListingId(),
                "Оплата исполнителю: " + line,
                "Вознаграждение: " + line)) {
            return -1;
        }
        return 1;
    }

    private void startRentalPeriodTimer(Deal d) {
        String mode = d.getRentalPeriodMode() != null ? d.getRentalPeriodMode() : "daily";
        Duration period = "hourly".equals(mode) ? Duration.ofHours(1) : Duration.ofHours(24);
        d.setRentalNextChargeAt(Instant.now().plus(period));
    }

    /**
     * После подтверждения получения арендатором: первый период + доставка (что ещё не удержано с заморозки).
     */
    private void applyHandoverPayoutsIfNeeded(Deal d) {
        BigDecimal first = nz(d.getEscrowFirstPeriodRub());
        BigDecimal del = nz(d.getDeliveryFeeRub());
        if (d.isFirstPeriodPaidToLandlord() && (d.isDeliveryFeePaidToLandlord() || del.compareTo(BigDecimal.ZERO) <= 0)) {
            return;
        }
        if (d.getTenantId() == null || d.getLandlordId() == null || d.getRentalListingId() == null) {
            return;
        }
        RentalListing listing = rentalListingRepository.findById(d.getRentalListingId()).orElse(null);
        String shortTitle = listing != null ? listing.getTitle() : "аренда";

        boolean rentDue = !d.isFirstPeriodPaidToLandlord();
        boolean delDue = !d.isDeliveryFeePaidToLandlord() && del.compareTo(BigDecimal.ZERO) > 0;

        if (rentDue && delDue) {
            BigDecimal gross = first.add(del);
            if (escrowPaymentService.isEscrowHeld(d.getId())
                    && !escrowPaymentService.settleHeldEscrow(d.getId(), d.getLandlordId(), gross)) {
                return;
            }
            boolean ok = walletService.payLandlordFromRentalFrozenSplit(
                    d.getTenantId(), d.getLandlordId(), first, del, d.getId(), d.getRentalListingId(), shortTitle);
            if (!ok) {
                return;
            }
            d.setFirstPeriodPaidToLandlord(true);
            d.setDeliveryFeePaidToLandlord(true);
            if (listing != null) {
                notificationService.notifyRentalFirstPayout(
                        d.getTenantId(), d.getLandlordId(), d.getId(), d.getRentalListingId(),
                        first, del, listing.getTitle());
            }
            startRentalPeriodTimer(d);
            return;
        }
        if (rentDue) {
            if (first.compareTo(BigDecimal.ZERO) > 0) {
                if (escrowPaymentService.isEscrowHeld(d.getId())
                        && !escrowPaymentService.settleHeldEscrow(d.getId(), d.getLandlordId(), first)) {
                    return;
                }
                boolean ok = walletService.payLandlordFromRentalFrozenSplit(
                        d.getTenantId(), d.getLandlordId(), first, BigDecimal.ZERO,
                        d.getId(), d.getRentalListingId(), shortTitle);
                if (!ok) {
                    return;
                }
                if (listing != null) {
                    notificationService.notifyRentalFirstPayout(
                            d.getTenantId(), d.getLandlordId(), d.getId(), d.getRentalListingId(),
                            first, BigDecimal.ZERO, listing.getTitle());
                }
            }
            d.setFirstPeriodPaidToLandlord(true);
            if (del.compareTo(BigDecimal.ZERO) <= 0) {
                d.setDeliveryFeePaidToLandlord(true);
            }
            startRentalPeriodTimer(d);
            return;
        }
        if (delDue) {
            if (escrowPaymentService.isEscrowHeld(d.getId())
                    && !escrowPaymentService.settleHeldEscrow(d.getId(), d.getLandlordId(), del)) {
                return;
            }
            boolean ok = walletService.payLandlordFromRentalFrozenSplit(
                    d.getTenantId(), d.getLandlordId(), BigDecimal.ZERO, del,
                    d.getId(), d.getRentalListingId(), shortTitle);
            if (!ok) {
                return;
            }
            d.setDeliveryFeePaidToLandlord(true);
            if (listing != null) {
                notificationService.notifyRentalDeliveryPayout(
                        d.getTenantId(), d.getLandlordId(), d.getId(), d.getRentalListingId(),
                        del, listing.getTitle());
            }
        }
    }

    /**
     * Арендатор подтверждает получение и подписывает акт.
     * Самовывоз: списание и старт аренды — после акта арендодателя.
     * Доставка: арендодатель уже подтвердил отправку первым, поэтому списание и старт — здесь.
     */
    @Transactional
    public Optional<Deal> tenantConfirmHandover(UUID dealId, UUID tenantId) {
        return dealRepository.findById(dealId)
                .filter(d -> "rental".equals(d.getDealType()))
                .filter(d -> tenantId.equals(d.getTenantId()))
                .filter(d -> "active".equals(d.getStatus()))
                .filter(DealsService::canTenantConfirmReceipt)
                .map(d -> {
                    d.setTenantReceiptConfirmedAt(Instant.now());
                    d.setHandoverInspectionEndsAt(null);
                    if (d.getLandlordHandoverConfirmedAt() != null) {
                        // Доставка: оба подтверждения получены — перечисляем первый период/доставку.
                        applyHandoverPayoutsIfNeeded(d);
                        d.setBookingExtensionRequestedAt(null);
                    }
                    Deal saved = dealRepository.save(d);
                    if (saved.getLandlordId() != null && saved.getRentalListingId() != null) {
                        rentalListingRepository.findById(saved.getRentalListingId()).ifPresent(listing ->
                                notificationService.notifyTenantConfirmedReceipt(
                                        saved.getLandlordId(), saved.getId(), saved.getRentalListingId(), listing.getTitle()));
                    }
                    return saved;
                });
    }

    /** Получение: самовывоз — после «Я на месте»; доставка — без ожидания акта арендодателя. */
    private static boolean canTenantConfirmReceipt(Deal d) {
        if (d.getTenantReceiptConfirmedAt() != null) {
            return false;
        }
        if (isRentalPickupDeal(d)) {
            return d.getTenantReportedHandoverArrivalAt() != null;
        }
        return d.getLandlordHandoverConfirmedAt() != null || hasLegacyPickupPhotos(d);
    }

    private static boolean isRentalPickupDeal(Deal d) {
        String dc = d.getDeliveryChoice();
        return dc == null || dc.isBlank() || "pickup".equalsIgnoreCase(dc.trim());
    }

    private static boolean hasLegacyPickupPhotos(Deal d) {
        return d.getPickupPhotoUrls() != null && !d.getPickupPhotoUrls().isEmpty();
    }

    /** Арендатор прикрепляет фото при передаче вещи (до подтверждения арендодателем). */
    @Transactional
    public boolean setTenantHandoverPhotos(UUID dealId, UUID userId, List<String> photoUrls) {
        List<String> urls = normalizePhotoUrls(photoUrls);
        if (urls.isEmpty()) return false;
        Optional<Deal> opt = dealRepository.findById(dealId)
                .filter(deal -> "rental".equals(deal.getDealType()))
                .filter(deal -> userId.equals(deal.getTenantId()))
                .filter(deal -> "active".equals(deal.getStatus()));
        if (opt.isEmpty()) {
            return false;
        }
        Deal d = opt.get();
        if (d.isFirstPeriodPaidToLandlord() || d.getTenantReceiptConfirmedAt() != null) {
            return false;
        }
        d.setTenantHandoverPhotoUrls(urls);
        dealRepository.save(d);
        return true;
    }

    /**
     * Арендатор на месте передачи — запускает окно осмотра (10 мин).
     */
    @Transactional
    public Optional<Deal> tenantReportHandoverArrival(UUID dealId, UUID tenantId) {
        return dealRepository.findById(dealId)
                .filter(d -> "rental".equals(d.getDealType()))
                .filter(d -> tenantId.equals(d.getTenantId()))
                .filter(d -> "active".equals(d.getStatus()))
                .filter(d -> d.getTenantReceiptConfirmedAt() == null)
                .filter(d -> !isRentalHandoverPayoutComplete(d))
                .map(d -> {
                    if (d.getTenantReportedHandoverArrivalAt() == null) {
                        Instant t = Instant.now();
                        d.setTenantReportedHandoverArrivalAt(t);
                    }
                    if (d.getHandoverInspectionEndsAt() == null) {
                        Instant base = d.getTenantReportedHandoverArrivalAt() != null
                                ? d.getTenantReportedHandoverArrivalAt()
                                : Instant.now();
                        d.setHandoverInspectionEndsAt(base.plus(HANDOVER_INSPECTION_MINUTES, ChronoUnit.MINUTES));
                    }
                    Deal saved = dealRepository.save(d);
                    if (saved.getLandlordId() != null && saved.getRentalListingId() != null) {
                        rentalListingRepository.findById(saved.getRentalListingId()).ifPresent(listing ->
                                notificationService.notifyTenantReportedHandoverArrival(
                                        saved.getLandlordId(), saved.getId(), saved.getRentalListingId(), listing.getTitle()));
                    }
                    return saved;
                });
    }

    /**
     * Арендодатель подтверждает передачу и подписывает акт.
     * Самовывоз: строго после подтверждения получения арендатором — затем списание и старт аренды.
     * Доставка: арендодатель подтверждает отправку ПЕРВЫМ (до получения арендатором);
     * списание произойдёт после подтверждения получения арендатором (однонаправленный порядок, без взаимной блокировки).
     */
    @Transactional
    public Optional<Deal> landlordConfirmHandoverTransfer(UUID dealId, UUID landlordId) {
        return dealRepository.findById(dealId)
                .filter(d -> "rental".equals(d.getDealType()))
                .filter(d -> landlordId.equals(d.getLandlordId()))
                .filter(d -> "active".equals(d.getStatus()))
                .filter(d -> d.getLandlordHandoverConfirmedAt() == null)
                .filter(d -> !isRentalPickupDeal(d) || d.getTenantReceiptConfirmedAt() != null)
                .map(d -> {
                    Instant t = Instant.now();
                    d.setLandlordHandoverConfirmedAt(t);
                    if (d.getTenantReceiptConfirmedAt() != null) {
                        applyHandoverPayoutsIfNeeded(d);
                        d.setHandoverInspectionEndsAt(null);
                        d.setBookingExtensionRequestedAt(null);
                    }
                    Deal saved = dealRepository.save(d);
                    if (saved.getTenantId() != null && saved.getRentalListingId() != null) {
                        rentalListingRepository.findById(saved.getRentalListingId()).ifPresent(listing ->
                                notificationService.notifyLandlordHandoverConfirmed(
                                        saved.getTenantId(), saved.getId(), saved.getRentalListingId(), listing.getTitle()));
                    }
                    return saved;
                });
    }

    /** Арендатор: фото дефектов при осмотре (5 мин после передачи арендодателем). */
    @Transactional
    public boolean setInspectionPhotos(UUID dealId, UUID tenantId, List<String> photoUrls) {
        List<String> urls = normalizePhotoUrls(photoUrls);
        if (urls.isEmpty()) {
            return false;
        }
        Optional<Deal> opt = dealRepository.findById(dealId)
                .filter(d -> "rental".equals(d.getDealType()))
                .filter(d -> tenantId.equals(d.getTenantId()))
                .filter(d -> "active".equals(d.getStatus()))
                .filter(d -> d.getTenantReportedHandoverArrivalAt() != null
                        || d.getTenantReceiptConfirmedAt() != null)
                .filter(d -> !isRentalHandoverPayoutComplete(d));
        if (opt.isEmpty()) {
            return false;
        }
        Deal d = opt.get();
        List<String> cur = d.getInspectionPhotoUrls() != null
                ? new ArrayList<>(d.getInspectionPhotoUrls()) : new ArrayList<>();
        cur.addAll(urls);
        d.setInspectionPhotoUrls(cur);
        dealRepository.save(d);
        if (d.getLandlordId() != null && d.getRentalListingId() != null) {
            rentalListingRepository.findById(d.getRentalListingId()).ifPresent(listing ->
                    notificationService.notifyRentalInspectionPhotos(
                            d.getLandlordId(), d.getId(), d.getRentalListingId(), listing.getTitle()));
        }
        return true;
    }

    /** Арендодатель фиксирует фото при выдаче вещи (устаревший поток; выплата — только после подтверждения получения арендатором). */
    @Transactional
    public boolean setPickupPhotos(UUID dealId, UUID userId, List<String> photoUrls) {
        List<String> urls = normalizePhotoUrls(photoUrls);
        if (urls.isEmpty()) return false;
        Optional<Deal> opt = dealRepository.findById(dealId)
                .filter(d -> "rental".equals(d.getDealType()))
                .filter(d -> userId.equals(d.getLandlordId()))
                .filter(d -> "active".equals(d.getStatus()));
        if (opt.isEmpty()) {
            return false;
        }
        Deal d = opt.get();
        d.setPickupPhotoUrls(urls);
        dealRepository.save(d);
        if (d.getTenantId() != null && d.getRentalListingId() != null) {
            rentalListingRepository.findById(d.getRentalListingId()).ifPresent(listing ->
                    notificationService.notifyRentalPickupPhotos(
                            d.getTenantId(), d.getId(), d.getRentalListingId(), listing.getTitle()));
        }
        return true;
    }

    /** Арендатор завершает аренду (возврат): фото необязательны, комментарий — по желанию. */
    @Transactional
    public boolean requestRentalReturn(UUID dealId, UUID userId, List<String> photoUrls, String note) {
        List<String> urls = normalizePhotoUrls(photoUrls);
        return dealRepository.findById(dealId)
                .filter(d -> "rental".equals(d.getDealType()))
                .filter(d -> userId.equals(d.getTenantId()))
                .filter(d -> "active".equals(d.getStatus()))
                .filter(d -> d.isFirstPeriodPaidToLandlord())
                .map(d -> {
                    d.setReturnPhotoUrls(urls.isEmpty() ? new ArrayList<>() : new ArrayList<>(urls));
                    d.setReturnNote(note != null && !note.isBlank() ? note.trim() : null);
                    d.setReturnRequestedAt(Instant.now());
                    d.setStatus("return_requested");
                    d.setRentalNextChargeAt(null);
                    dealRepository.save(d);
                    if (d.getLandlordId() != null && d.getRentalListingId() != null) {
                        rentalListingRepository.findById(d.getRentalListingId()).ifPresent(listing ->
                                notificationService.notifyRentalReturnRequested(
                                        d.getLandlordId(), d.getId(), d.getRentalListingId(), listing.getTitle()));
                    }
                    return true;
                })
                .orElse(false);
    }

    /** Арендодатель подтверждает возврат после осмотра. Возвращает сохранённую сущность (без повторного read). */
    @Transactional
    public Optional<Deal> acceptRentalReturn(UUID dealId, UUID userId, List<String> landlordPhotoUrls) {
        List<String> urls = normalizePhotoUrls(landlordPhotoUrls);
        return dealRepository.findById(dealId)
                .filter(d -> "rental".equals(d.getDealType()))
                .filter(d -> userId.equals(d.getLandlordId()))
                .filter(d -> "return_requested".equals(d.getStatus()))
                .map(d -> {
                    if (!urls.isEmpty()) {
                        d.setLandlordReturnPhotoUrls(new ArrayList<>(urls));
                    }
                    BigDecimal dep = nz(d.getEscrowDepositRub());
                    if (dep.compareTo(BigDecimal.ZERO) > 0 && d.getTenantId() != null && d.getRentalListingId() != null) {
                        walletService.releaseRentalDepositToTenant(
                                d.getTenantId(), dep, d.getId(), d.getRentalListingId(),
                                "Возврат залога после приёмки");
                    }
                    d.setStatus("completed");
                    d.setCompletedAt(Instant.now());
                    Deal saved = dealRepository.save(d);
                    if (saved.getRentalListingId() != null) {
                        archiveRentalListingCompleted(saved.getRentalListingId());
                    }
                    if (saved.getTenantId() != null && saved.getRentalListingId() != null) {
                        rentalListingRepository.findById(saved.getRentalListingId()).ifPresent(listing ->
                                notificationService.notifyRentalReturnAccepted(
                                        saved.getTenantId(), saved.getId(), saved.getRentalListingId(), listing.getTitle()));
                    }
                    return saved;
                });
    }

    /**
     * Выкуп вещи арендатором: оплата выкупа арендодателю, разморозка остатка эскроу.
     */
    @Transactional
    public Optional<Deal> completeRentalBuyout(UUID dealId, UUID tenantId) {
        Optional<Deal> opt = dealRepository.findById(dealId)
                .filter(d -> "rental".equals(d.getDealType()))
                .filter(d -> tenantId.equals(d.getTenantId()))
                .filter(d -> "active".equals(d.getStatus()) || "return_requested".equals(d.getStatus()));
        if (opt.isEmpty()) {
            return Optional.empty();
        }
        Deal d = opt.get();
        if (d.getRentalListingId() == null || d.getLandlordId() == null) {
            return Optional.empty();
        }
        RentalListing listing = rentalListingRepository.findById(d.getRentalListingId()).orElse(null);
        if (listing == null) {
            return Optional.empty();
        }
        BigDecimal buyout = RentalDescriptionMeta.buyoutPriceRub(listing.getDescription());
        if (buyout.compareTo(BigDecimal.ZERO) <= 0) {
            return Optional.empty();
        }
        BigDecimal frozenRemaining;
        if (!d.isFirstPeriodPaidToLandlord()) {
            frozenRemaining = nz(d.getTotalAmountRub());
        } else {
            frozenRemaining = nz(d.getEscrowDepositRub());
            if (!d.isDeliveryFeePaidToLandlord()) {
                frozenRemaining = frozenRemaining.add(nz(d.getDeliveryFeeRub()));
            }
        }
        String shortTitle = listing.getTitle();
        if (!walletService.rentalBuyout(
                tenantId, d.getLandlordId(), buyout, frozenRemaining,
                d.getId(), d.getRentalListingId(), shortTitle)) {
            return Optional.empty();
        }
        d.setBuyoutRequested(true);
        d.setStatus("completed");
        d.setCompletedAt(Instant.now());
        Deal saved = dealRepository.save(d);
        if (d.getRentalListingId() != null) {
            archiveRentalListingCompleted(d.getRentalListingId());
        }
        return Optional.of(saved);
    }

    /** Результат отмены аренды: сделка и удержание с арендодателя (самовывоз, мин. 11–60 мин). */
    public record RentalCancelOutcome(Deal deal, BigDecimal penaltyLandlordRub) {}

    /**
     * Отмена активной аренды до зачисления первого периода арендодателю.
     * Самовывоз — только арендатор, в первые 60 мин: 0–10 мин без штрафа; 11–60 мин — до 50% стоимости периода с баланса арендодателя.
     * Доставка (город / за город) — только арендодатель, полный возврат заморозки арендатору.
     */
    @Transactional
    public Optional<RentalCancelOutcome> cancelRentalDeal(UUID dealId, UUID userId) {
        Optional<Deal> opt = dealRepository.findById(dealId);
        if (opt.isEmpty()) {
            return Optional.empty();
        }
        Deal d = opt.get();
        if (!"rental".equals(d.getDealType()) || !"active".equals(d.getStatus())) {
            return Optional.empty();
        }
        if (d.isFirstPeriodPaidToLandlord()) {
            return Optional.empty();
        }
        if (d.getTenantId() == null || d.getRentalListingId() == null) {
            return Optional.empty();
        }

        String dc = d.getDeliveryChoice() != null ? d.getDeliveryChoice() : "pickup";
        boolean pickup = "pickup".equals(dc);
        boolean delivery = "delivery_city".equals(dc) || "delivery_out_of_city".equals(dc);
        if (!pickup && !delivery) {
            return Optional.empty();
        }

        BigDecimal penaltyCharged = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal total = nz(d.getTotalAmountRub());

        if (pickup) {
            boolean isTenant = userId.equals(d.getTenantId());
            boolean isLandlord = d.getLandlordId() != null && userId.equals(d.getLandlordId());
            if (!isTenant && !isLandlord) {
                return Optional.empty();
            }
            Instant start = d.getStartedAt();
            if (start == null) {
                return Optional.empty();
            }
            long minutes = ChronoUnit.MINUTES.between(start, Instant.now());
            if (minutes > 60) {
                return Optional.empty();
            }
            if (isLandlord && minutes > 10) {
                return Optional.empty();
            }
            BigDecimal penalty = BigDecimal.ZERO;
            if (isTenant && minutes > 10) {
                penalty = financeProperties.cancellationPenaltyOf(nz(d.getEscrowFirstPeriodRub()));
            }
            escrowPaymentService.refundHeldEscrow(d.getId(), total.subtract(penalty), "Отмена аренды (самовывоз)");
            if (!walletService.releaseRentalEscrowFullRefundToTenant(
                    d.getTenantId(), total, d.getId(), d.getRentalListingId(), "Отмена сделки (самовывоз)")) {
                return Optional.empty();
            }
            if (penalty.compareTo(BigDecimal.ZERO) > 0 && d.getLandlordId() != null) {
                penaltyCharged = walletService.chargeLandlordCancelPenalty(
                        d.getLandlordId(), penalty, d.getId(), d.getRentalListingId(),
                        "Удержание при отмене самовывоза (50% стоимости периода)");
            }
        } else {
            if (!userId.equals(d.getLandlordId())) {
                return Optional.empty();
            }
            escrowPaymentService.refundHeldEscrow(d.getId(), total, "Отмена аренды (доставка)");
            if (!walletService.releaseRentalEscrowFullRefundToTenant(
                    d.getTenantId(), total, d.getId(), d.getRentalListingId(), "Отмена сделки (доставка)")) {
                return Optional.empty();
            }
        }

        d.setStatus("cancelled");
        d.setCompletedAt(Instant.now());
        d.setBookingFreeUntilAt(null);
        d.setRentalNextChargeAt(null);
        d.setHandoverInspectionEndsAt(null);
        Deal saved = dealRepository.save(d);

        rentalListingRepository.findById(saved.getRentalListingId()).ifPresent(listing ->
                notificationService.notifyRentalDealCancelled(
                        saved.getTenantId(), saved.getLandlordId(), saved.getId(),
                        saved.getRentalListingId(), pickup, listing.getTitle()));

        return Optional.of(new RentalCancelOutcome(saved, penaltyCharged));
    }

    /**
     * Арендатор просит продлить бесплатную бронь (до получения вещи) — запрос увидит арендодатель.
     * Работает только для active rental, пока первый период не перечислен арендодателю.
     */
    @Transactional
    public Optional<Deal> requestBookingExtension(UUID dealId, UUID tenantId) {
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null) return Optional.empty();
        if (!"rental".equals(d.getDealType()) || !"active".equals(d.getStatus())) return Optional.empty();
        if (d.isFirstPeriodPaidToLandlord()) return Optional.empty();
        if (d.getTenantId() == null || !d.getTenantId().equals(tenantId)) return Optional.empty();
        if (d.getBookingFreeUntilAt() == null) return Optional.empty();
        if (d.getBookingExtensionRequestedAt() != null) return Optional.of(d);
        d.setBookingExtensionRequestedAt(Instant.now());
        Deal saved = dealRepository.save(d);
        if (saved.getLandlordId() != null && saved.getRentalListingId() != null) {
            rentalListingRepository.findById(saved.getRentalListingId()).ifPresent(listing ->
                    notificationService.notifyBookingExtensionRequested(
                            saved.getTenantId(), saved.getLandlordId(), saved.getId(), saved.getRentalListingId(), listing.getTitle()));
        }
        return Optional.of(saved);
    }

    /**
     * Арендодатель продлевает бесплатную бронь на N минут (30/60/90) после запроса арендатора.
     */
    @Transactional
    public Optional<Deal> extendBookingFreeWindow(UUID dealId, UUID landlordId, int minutes) {
        final int MAX_TOTAL_EXTENSION_MINUTES = 180;
        if (minutes != 30 && minutes != 60 && minutes != 90) return Optional.empty();
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null) return Optional.empty();
        if (!"rental".equals(d.getDealType()) || !"active".equals(d.getStatus())) return Optional.empty();
        if (d.isFirstPeriodPaidToLandlord()) return Optional.empty();
        if (d.getLandlordId() == null || !d.getLandlordId().equals(landlordId)) return Optional.empty();
        if (d.getBookingFreeUntilAt() == null) return Optional.empty();
        if (d.getBookingExtensionRequestedAt() == null) return Optional.empty();
        int used = Math.max(0, d.getBookingExtensionTotalMinutes());
        if (used + minutes > MAX_TOTAL_EXTENSION_MINUTES) return Optional.empty();

        Instant base = d.getBookingFreeUntilAt();
        Instant start = base.isAfter(Instant.now()) ? base : Instant.now();
        d.setBookingFreeUntilAt(start.plus(minutes, ChronoUnit.MINUTES));
        d.setBookingExtensionRequestedAt(null);
        d.setBookingExtensionTotalMinutes(d.getBookingExtensionTotalMinutes() + minutes);
        Deal saved = dealRepository.save(d);
        if (saved.getTenantId() != null && saved.getRentalListingId() != null) {
            rentalListingRepository.findById(saved.getRentalListingId()).ifPresent(listing ->
                    notificationService.notifyBookingExtensionGranted(
                            saved.getTenantId(), saved.getLandlordId(), saved.getId(), saved.getRentalListingId(), minutes, listing.getTitle()));
        }
        return Optional.of(saved);
    }

    /**
     * Позиции заморозки по аренде для арендатора: залог / период / доставка (по полям сделки).
     */
    public List<Map<String, Object>> frozenRentalHoldsForTenant(UUID tenantId) {
        List<Deal> deals = dealRepository.findByTenantIdAndDealType(tenantId, "rental");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Deal d : deals) {
            String st = d.getStatus();
            if (!"active".equals(st) && !"draft".equals(st) && !"return_requested".equals(st)) {
                continue;
            }
            BigDecimal remaining;
            if (!d.isFirstPeriodPaidToLandlord()) {
                remaining = nz(d.getTotalAmountRub());
            } else {
                remaining = nz(d.getEscrowDepositRub());
                if (!d.isDeliveryFeePaidToLandlord()) {
                    remaining = remaining.add(nz(d.getDeliveryFeeRub()));
                }
            }
            if (remaining.compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            RentalListing listing = d.getRentalListingId() != null
                    ? rentalListingRepository.findById(d.getRentalListingId()).orElse(null)
                    : null;
            String title = listing != null && listing.getTitle() != null ? listing.getTitle() : "Аренда";
            Map<String, Object> m = new HashMap<>();
            m.put("kind", "rental_escrow");
            m.put("deal_id", d.getId().toString());
            if (d.getRentalListingId() != null) {
                m.put("rental_listing_id", d.getRentalListingId().toString());
            }
            m.put("amount_rub", remaining.toPlainString());
            m.put("title", title);
            m.put("deposit_rub", nz(d.getEscrowDepositRub()).toPlainString());
            m.put("first_period_rub", nz(d.getEscrowFirstPeriodRub()).toPlainString());
            m.put("delivery_rub", nz(d.getDeliveryFeeRub()).toPlainString());
            m.put("first_period_paid", d.isFirstPeriodPaidToLandlord());
            m.put("delivery_fee_paid", d.isDeliveryFeePaidToLandlord());
            out.add(m);
        }
        return out;
    }

    private static BigDecimal nz(BigDecimal b) {
        return b != null ? b : BigDecimal.ZERO;
    }

    private static List<String> normalizePhotoUrls(List<String> photoUrls) {
        if (photoUrls == null) return List.of();
        return photoUrls.stream()
                .map(s -> s != null ? s.trim() : "")
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toCollection(ArrayList::new));
    }

    /**
     * Текст договора аренды с реальными данными сделки. Доступен только участникам сделки.
     */
    public Optional<String> getContractDraft(UUID dealId, UUID userId) {
        return dealRepository.findById(dealId)
                .filter(d -> "rental".equals(d.getDealType()))
                .filter(d -> isParticipant(d, userId))
                .map(this::buildRentalContractText);
    }

    private String buildRentalContractText(Deal d) {
        RentalListing listing = d.getRentalListingId() != null
                ? rentalListingRepository.findById(d.getRentalListingId()).orElse(null)
                : null;
        User tenant = d.getTenantId() != null ? userRepository.findById(d.getTenantId()).orElse(null) : null;
        User landlord = d.getLandlordId() != null ? userRepository.findById(d.getLandlordId()).orElse(null) : null;

        String item = listing != null && listing.getTitle() != null ? listing.getTitle() : "предмет аренды";
        String periodMode = "hourly".equals(d.getRentalPeriodMode()) ? "почасовая" : "посуточная";
        String delivery = switch (d.getDeliveryChoice() != null ? d.getDeliveryChoice() : "pickup") {
            case "delivery_city" -> "доставка по городу";
            case "delivery_out_of_city" -> "доставка за город (по договорённости)";
            default -> "самовывоз";
        };

        StringBuilder sb = new StringBuilder();
        sb.append("ДОГОВОР АРЕНДЫ ДВИЖИМОГО ИМУЩЕСТВА № ").append(d.getId()).append('\n');
        sb.append("(заключается в электронной форме с использованием простой электронной подписи, ")
                .append("в соответствии с Пользовательским соглашением и Соглашением о ПЭП платформы NADOO)\n\n");
        sb.append("Дата сделки: ").append(d.getStartedAt() != null ? d.getStartedAt() : Instant.now()).append('\n');
        sb.append("Арендодатель: ").append(displayName(landlord)).append('\n');
        sb.append("Арендатор: ").append(displayName(tenant)).append("\n\n");
        sb.append("1. ПРЕДМЕТ ДОГОВОРА\n");
        sb.append("1.1. Арендодатель передаёт Арендатору во временное владение и пользование: ")
                .append(item).append(".\n");
        if (listing != null && listing.getDescription() != null && !listing.getDescription().isBlank()) {
            String desc = listing.getDescription().strip();
            if (desc.length() > 600) {
                desc = desc.substring(0, 597) + "...";
            }
            sb.append("1.2. Описание: ").append(desc).append('\n');
        }
        sb.append("\n2. ЦЕНА И РАСЧЁТЫ\n");
        sb.append("2.1. Тарификация: ").append(periodMode).append(".\n");
        sb.append("2.2. Стоимость первого периода: ")
                .append(nz(d.getEscrowFirstPeriodRub()).toPlainString()).append(" руб.\n");
        sb.append("2.3. Обеспечительный платёж (залог): ")
                .append(nz(d.getEscrowDepositRub()).toPlainString()).append(" руб.\n");
        sb.append("2.4. Способ получения: ").append(delivery);
        if (nz(d.getDeliveryFeeRub()).compareTo(BigDecimal.ZERO) > 0) {
            sb.append(", стоимость доставки: ").append(nz(d.getDeliveryFeeRub()).toPlainString()).append(" руб.");
        }
        sb.append(".\n");
        sb.append("2.5. Общая сумма, замороженная на счёте Арендатора при бронировании: ")
                .append(nz(d.getTotalAmountRub()).toPlainString()).append(" руб.\n");
        sb.append("2.6. Расчёты проводятся через платформу NADOO (эскроу): первый период и доставка ")
                .append("перечисляются Арендодателю после фактической передачи вещи; залог возвращается ")
                .append("Арендатору после приёмки возврата вещи Арендодателем.\n");
        sb.append("\n3. ПЕРЕДАЧА И ВОЗВРАТ\n");
        sb.append("3.1. Передача вещи подтверждается обеими сторонами в приложении (акт передачи).\n");
        sb.append("3.2. Возврат вещи подтверждается Арендодателем после осмотра (акт возврата).\n");
        sb.append("3.3. Продление аренды списывается с доступного баланса Арендатора за каждый следующий период.\n");
        sb.append("\n4. ОТВЕТСТВЕННОСТЬ И СПОРЫ\n");
        sb.append("4.1. При повреждении или утрате вещи стороны фиксируют факт фотографиями в приложении; ")
                .append("компенсация может удерживаться из залога, в том числе по решению администрации платформы по спору.\n");
        sb.append("4.2. Споры рассматриваются администрацией платформы; средства по сделке блокируются до решения.\n");
        sb.append("\n5. ПОДПИСИ СТОРОН (ПЭП)\n");
        sb.append("Арендатор: ").append(d.getContractSignedTenantAt() != null
                ? "подписано " + d.getContractSignedTenantAt() : "не подписано").append('\n');
        sb.append("Арендодатель: ").append(d.getContractSignedLandlordAt() != null
                ? "подписано " + d.getContractSignedLandlordAt() : "не подписано").append('\n');
        return sb.toString();
    }

    private static String displayName(User u) {
        if (u == null) {
            return "—";
        }
        String fn = u.getFirstName() != null ? u.getFirstName().strip() : "";
        String ln = u.getLastName() != null ? u.getLastName().strip() : "";
        String name = (fn + " " + ln).strip();
        return name.isEmpty() ? "Пользователь " + u.getId() : name;
    }

    /**
     * Подписание договора аренды стороной сделки (ПЭП): фиксируется отметка времени подписи
     * соответствующей стороны. Доступно только участникам сделки аренды.
     */
    @Transactional
    public boolean signContract(UUID dealId, UUID userId) {
        return dealRepository.findById(dealId)
                .filter(d -> "rental".equals(d.getDealType()))
                .filter(d -> isParticipant(d, userId))
                .map(d -> {
                    boolean changed = false;
                    if (userId.equals(d.getTenantId()) && d.getContractSignedTenantAt() == null) {
                        d.setContractSignedTenantAt(Instant.now());
                        changed = true;
                    }
                    if (userId.equals(d.getLandlordId()) && d.getContractSignedLandlordAt() == null) {
                        d.setContractSignedLandlordAt(Instant.now());
                        changed = true;
                    }
                    if (changed) {
                        dealRepository.save(d);
                    }
                    return true;
                })
                .orElse(false);
    }

    // --- Споры по сделкам ---

    /** Статусы, из которых участник может открыть спор. */
    private static final List<String> DISPUTABLE_STATUSES =
            List.of("active", "return_requested", "pending_confirmation", "pending_payment", "pending_escrow");

    /**
     * Участник открывает спор: сделка переводится в статус dispute, все автосписания
     * останавливаются, средства остаются замороженными до решения администратора.
     */
    @Transactional
    public Optional<Deal> openDispute(UUID dealId, UUID userId, String reason) {
        String trimmed = reason != null ? reason.trim() : "";
        if (trimmed.isEmpty()) {
            return Optional.empty();
        }
        return dealRepository.findById(dealId)
                .filter(d -> isParticipant(d, userId))
                .filter(d -> DISPUTABLE_STATUSES.contains(d.getStatus()))
                .map(d -> {
                    d.setStatusBeforeDispute(d.getStatus());
                    d.setStatus("dispute");
                    d.setDisputeOpenedAt(Instant.now());
                    d.setDisputeOpenedBy(userId);
                    d.setDisputeReason(trimmed);
                    d.setRentalNextChargeAt(null);
                    Deal saved = dealRepository.save(d);
                    UUID respondent = disputeRespondent(saved, userId);
                    notificationService.notifyDisputeOpened(userId, respondent, saved.getId(), dealShortTitle(saved));
                    return saved;
                });
    }

    /** Вторая сторона спора (не инициатор). */
    private static UUID disputeRespondent(Deal d, UUID initiatorId) {
        if ("rental".equals(d.getDealType())) {
            return initiatorId.equals(d.getTenantId()) ? d.getLandlordId() : d.getTenantId();
        }
        return initiatorId.equals(d.getCustomerId()) ? d.getExecutorId() : d.getCustomerId();
    }

    private String dealShortTitle(Deal d) {
        if (d.getRentalListingId() != null) {
            return rentalListingRepository.findById(d.getRentalListingId())
                    .map(RentalListing::getTitle).orElse("Аренда");
        }
        if (d.getTaskListingId() != null) {
            return taskListingRepository.findById(d.getTaskListingId())
                    .map(t -> taskListingFirstLineTitle(t.getDescription())).orElse("Задание");
        }
        return "Сделка";
    }

    public boolean isYooKassaConfigured() {
        return paymentProvider.isConfigured();
    }

    /**
     * Исполнитель прикрепляет фото выполнения задания (URL после /v1/upload).
     * Доступно только участнику-исполнителю по сделке задания (в т.ч. после завершения — для истории).
     */
    @Transactional
    public boolean setTaskCompletionPhotos(UUID dealId, UUID executorId, List<String> photoUrls) {
        List<String> urls = normalizePhotoUrls(photoUrls);
        if (urls.isEmpty()) return false;
        Optional<Deal> opt = dealRepository.findById(dealId)
                .filter(d -> "task".equals(d.getDealType()))
                .filter(d -> executorId.equals(d.getExecutorId()));
        if (opt.isEmpty()) {
            return false;
        }
        Deal d = opt.get();
        List<String> cur = d.getTaskCompletionPhotoUrls() != null
                ? new ArrayList<>(d.getTaskCompletionPhotoUrls())
                : new ArrayList<>();
        for (String u : urls) {
            if (!cur.contains(u)) cur.add(u);
        }
        d.setTaskCompletionPhotoUrls(cur);
        dealRepository.save(d);
        return true;
    }

    /**
     * Создаёт платёж в ЮKassa для сделки. Сумма берётся ТОЛЬКО с сервера —
     * total_amount_rub сделки; клиентское значение не принимается.
     * Сохраняет yookassa_payment_id в сделке.
     *
     * @return confirmation_url для редиректа пользователя, или empty если оплата недоступна/ошибка
     */
    @Transactional
    public Optional<String> createYooKassaPayment(UUID dealId, UUID userId, String returnUrl) {
        return escrowPaymentService.initiateDealPayment(dealId, userId)
                .map(m -> m.get("confirmation_url") != null ? m.get("confirmation_url").toString() : null)
                .filter(url -> url != null && !url.isBlank());
    }

    /**
     * Вызывается вебхуком ЮKassa при успешной оплате. Активирует сделку, только если
     * payment_id совпадает с сохранённым при создании платежа.
     */
    @Transactional
    public boolean onYooKassaPaymentSucceeded(UUID dealId, String paymentId) {
        return dealRepository.findById(dealId)
                .filter(d -> paymentId != null
                        && paymentId.equals(d.getYookassaPaymentId()))
                .map(d -> {
                    if (!"active".equals(d.getStatus()) && !"completed".equals(d.getStatus())) {
                        d.setStatus("active");
                        dealRepository.save(d);
                    }
                    return true;
                })
                .orElse(false);
    }

    private boolean isParticipant(Deal d, UUID userId) {
        return userId.equals(d.getTenantId()) || userId.equals(d.getLandlordId())
                || userId.equals(d.getCustomerId()) || userId.equals(d.getExecutorId());
    }
}
