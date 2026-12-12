package com.solvehelp.platform.service;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.*;
import com.solvehelp.platform.payment.PaygineFeeMath;
import com.solvehelp.platform.payment.PaymentProvider;
import com.solvehelp.platform.repository.*;
import com.solvehelp.platform.util.RentalDescriptionMeta;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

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
    private final EscrowPaymentProperties escrowPaymentProperties;
    private final RentalCardPaymentService rentalCardPaymentService;
    private final ConsentService consentService;
    private final HandoverActEmailService handoverActEmailService;
    private final WalletLedgerEntryRepository walletLedgerEntryRepository;
    private final DealEscrowRepository dealEscrowRepository;
    private final DepositPenaltyService depositPenaltyService;
    private final RentalRenewalService rentalRenewalService;
    private final RentalListingAvailabilityService rentalListingAvailabilityService;
    private final RentalBookingCommitter rentalBookingCommitter;
    private final TaskPublishCommitter taskPublishCommitter;
    private final DisciplineService disciplineService;
    private final SupportIncidentRepository supportIncidentRepository;
    private final PlatformTransactionManager transactionManager;

    /** Один досыл PDF-актов за последние 3 дня после деплоя (письма без вложения). */
    private final AtomicBoolean recentActPdfResend = new AtomicBoolean(false);

    @PersistenceContext
    private EntityManager entityManager;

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
     * бронь автоотменяется с возвратом заморозки арендатору без сборов площадки (минуты).
     */
    private static final int BOOKING_EXPIRY_GRACE_MINUTES = 60;

    /** Для бронирования аренды, откликов на задания и чата — уровень 2+. */
    public boolean canCreateDeal(UUID userId) {
        return verificationLevelService.canRespondToListing(userId);
    }

    public record DealCreateResult(Optional<Deal> deal, String error, String message, Map<String, Object> payment) {
        public static DealCreateResult ok(Deal d) {
            return new DealCreateResult(Optional.of(d), null, null, null);
        }

        public static DealCreateResult ok(Deal d, Map<String, Object> payment) {
            return new DealCreateResult(Optional.of(d), null, null, payment);
        }

        public static DealCreateResult fail(String error, String message) {
            return new DealCreateResult(Optional.empty(), error, message, null);
        }

        public boolean isOk() {
            return deal.isPresent();
        }
    }

    public Optional<Deal> createDeal(UUID userId, String dealType, UUID listingId) {
        return createDealDetailed(userId, dealType, listingId, null).deal();
    }

    /**
     * Аренда: без внешней TX на весь Register/Debit (см. {@link RentalBookingCommitter}).
     * Задания — короткая TX через {@link TransactionTemplate}.
     */
    public DealCreateResult createDealDetailed(UUID userId, String dealType, UUID listingId, Map<String, Object> body) {
        if (userId == null || userRepository.findById(userId).isEmpty()) {
            return DealCreateResult.fail("unauthorized", "Требуется вход в аккаунт");
        }
        if ("rental".equals(dealType)) {
            return createRentalDeal(userId, listingId, body);
        }
        DealCreateResult taskResult = new TransactionTemplate(transactionManager)
                .execute(status -> createNonRentalDeal(userId, dealType, listingId));
        return taskResult != null ? taskResult
                : DealCreateResult.fail("invalid_request", "Некорректный тип сделки");
    }

    private DealCreateResult createNonRentalDeal(UUID userId, String dealType, UUID listingId) {
        if (!canCreateDeal(userId)) {
            return DealCreateResult.fail("verification_required",
                    "Для отклика на задание пройдите верификацию уровня 2 (документ, email, оферта и согласие на ПЭП)");
        }
        if ("task".equals(dealType)) {
            if (!ChildProfilePolicy.isPublicTaskExecutorEligible(userRepository.findById(userId).orElse(null))) {
                return DealCreateResult.fail("executor_ineligible",
                        "Исполнителем публичного задания может быть только совершеннолетний верифицированный пользователь");
            }
            Optional<String> block = taskSelectionBlockReason(userId);
            if (block.isPresent()) {
                return DealCreateResult.fail("executor_blocked", block.get());
            }
            return taskListingRepository.findById(listingId)
                    .map(t -> {
                        // Уже взял это задание — не плодить вторую сделку.
                        Deal existingMine = dealRepository.findByTaskListingId(listingId).stream()
                                .filter(d -> "task".equals(d.getDealType()))
                                .filter(d -> userId.equals(d.getExecutorId()))
                                .filter(d -> List.of("active", "draft", "pending_payment", "pending_confirmation")
                                        .contains(d.getStatus()))
                                .findFirst()
                                .orElse(null);
                        if (existingMine != null) {
                            return DealCreateResult.ok(existingMine);
                        }
                        boolean otherBusy = dealRepository.findByTaskListingId(listingId).stream()
                                .anyMatch(d -> "task".equals(d.getDealType())
                                        && "active".equals(d.getStatus())
                                        && d.getExecutorId() != null
                                        && !userId.equals(d.getExecutorId()));
                        if (otherBusy) {
                            return DealCreateResult.fail("busy", "Задание уже взято другим исполнителем");
                        }
                        // Холд Paygine уже на guaranteed при публикации — ту же сделку, не wallet-listing.
                        Deal guarantee = findTaskGuaranteeDeal(listingId, t.getCustomerId());
                        if (guarantee != null) {
                            Deal saved = promoteTaskGuaranteeToActive(guarantee, userId, t);
                            return DealCreateResult.ok(saved);
                        }
                        // Legacy Wallet-холд при публикации снят: без Paygine-гаранта сделку не создаём.
                        return DealCreateResult.fail("paygine_guarantee_required",
                                "Задание без гарантии Кубышки. Заказчику нужно опубликовать задание с оплатой картой.");
                    })
                    .orElse(DealCreateResult.fail("listing_not_found", "Объявление не найдено"));
        }
        return DealCreateResult.fail("invalid_request", "Некорректный тип сделки");
    }

    private Deal findTaskGuaranteeDeal(UUID listingId, UUID customerId) {
        return dealRepository.findByTaskListingId(listingId).stream()
                .filter(d -> "task".equals(d.getDealType()))
                .filter(d -> "guaranteed".equals(d.getStatus()))
                .filter(d -> customerId == null || customerId.equals(d.getCustomerId()))
                .findFirst()
                .orElse(null);
    }

    /**
     * Протокол задания: холд при публикации → active с тем же dealId/эскроу →
     * materialize в Кубышку при старте → SDPayOut при завершении / SDReverse при снятии.
     */
    private Deal promoteTaskGuaranteeToActive(Deal guarantee, UUID executorId, TaskListing t) {
        guarantee.setExecutorId(executorId);
        guarantee.setStatus("active");
        guarantee.setStartedAt(Instant.now());
        guarantee.setTaskTravelStartedAt(null);
        guarantee.setTaskTravelFreeUntilAt(null);
        guarantee.setTaskTravelExtensionRequestedAt(null);
        guarantee.setTaskExecutorReportedArrivalAt(null);
        guarantee.setTaskExecutionStartedAt(null);
        guarantee.setCompletedAt(null);
        Deal saved = dealRepository.save(guarantee);
        escrowPaymentService.assignTaskEscrowBeneficiary(saved.getId(), executorId);
        activateTaskListingIfOpen(t);
        if (t != null && t.getCustomerId() != null) {
            notificationService.notifyTaskExecutorSelected(
                    executorId, t.getCustomerId(), t.getId(), saved.getId());
        }
        return dealRepository.findById(saved.getId()).orElse(saved);
    }

    private DealCreateResult createRentalDeal(UUID userId, UUID listingId, Map<String, Object> body) {
        if (!canCreateDeal(userId)) {
            return DealCreateResult.fail("verification_required",
                    "Для бронирования аренды пройдите верификацию уровня 2: документ, email, оферта и согласие на ПЭП");
        }
        Optional<String> tenantBlocked = disciplineService.rentalBlockReason(userId);
        if (tenantBlocked.isPresent()) {
            return DealCreateResult.fail(DisciplineService.ERR_DISCIPLINE_BLOCKED, tenantBlocked.get());
        }
        Optional<RentalListing> opt = rentalListingRepository.findById(listingId);
        if (opt.isEmpty()) {
            return DealCreateResult.fail("listing_not_found", "Объявление не найдено");
        }
        RentalListing r = opt.get();
        if (userId.equals(r.getOwnerId())) {
            return DealCreateResult.fail("own_listing", "Нельзя забронировать собственное объявление");
        }
        // Новые брони на объявления заблокированного арендодателя не принимаются.
        Optional<String> landlordBlocked = disciplineService.rentalBlockReason(r.getOwnerId());
        if (landlordBlocked.isPresent()) {
            return DealCreateResult.fail(DisciplineService.ERR_DISCIPLINE_BLOCKED,
                    "Арендодатель временно не принимает новые бронирования из‑за ограничений дисциплины");
        }
        // Снять свою незавершённую оплату и просроченные чужие pending — иначе ложное «уже забронировано».
        rentalCardPaymentService.releaseBlockingPendingBookings(listingId, userId);
        // Неоплаченный pending_escrow объявление не блокирует: бронь в каталоге только после оплаты.
        if (dealRepository.existsByRentalListingIdAndStatusIn(listingId,
                List.of("active", "return_requested"))) {
            return DealCreateResult.fail("listing_unavailable", "Объявление уже забронировано");
        }
        String desc = r.getDescription() != null ? r.getDescription() : "";
        String periodMode = "daily";
        String deliveryChoice = "pickup";
        int durationDays = 1;
        if (body != null) {
            if (body.get("rental_period_mode") != null) {
                periodMode = body.get("rental_period_mode").toString().trim().toLowerCase();
            }
            if (body.get("delivery_choice") != null) {
                deliveryChoice = body.get("delivery_choice").toString().trim().toLowerCase();
            }
            if (body.get("rental_duration_days") != null) {
                try {
                    durationDays = Integer.parseInt(body.get("rental_duration_days").toString().trim());
                } catch (NumberFormatException ignored) {
                    durationDays = 1;
                }
            }
        }
        if (durationDays < 1) {
            durationDays = 1;
        }
        if ("hourly".equals(periodMode) && durationDays > 72) {
            durationDays = 72;
        }
        if (!"hourly".equals(periodMode) && durationDays > 365) {
            durationDays = 365;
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
        if (!financeProperties.depositWithinMax(deposit)) {
            return DealCreateResult.fail("deposit_too_high",
                    "Залог превышает максимум " + financeProperties.depositMaxRub().toPlainString() + " ₽");
        }
        boolean cashDepositAllowed = RentalDescriptionMeta.cashDepositAllowed(desc);
        boolean meetupExtraDocs = RentalDescriptionMeta.meetupExtraDocs(desc);
        // Залог списывается после осмотра, до актов. При брони — только период+сбор.
        String depositMethod = "pending";
        boolean meetupExtraDocsAccepted = false;
        if (body != null) {
            Object acceptedObj = body.get("meetup_extra_docs_accepted");
            if (acceptedObj instanceof Boolean b) {
                meetupExtraDocsAccepted = b;
            } else if (acceptedObj != null) {
                meetupExtraDocsAccepted = "true".equalsIgnoreCase(acceptedObj.toString().trim())
                        || "1".equals(acceptedObj.toString().trim());
            }
        }
        if (deposit.compareTo(BigDecimal.ZERO) <= 0) {
            depositMethod = "none";
        } else if (!cashDepositAllowed) {
            depositMethod = "platform";
        } else {
            depositMethod = "pending";
        }
        if (meetupExtraDocs && !meetupExtraDocsAccepted) {
            return DealCreateResult.fail("meetup_extra_docs_required",
                    "Подтвердите готовность подписать дополнительные документы на встрече");
        }
        boolean cancelTermsAccepted = false;
        if (body != null && body.get("cancel_terms_accepted") != null) {
            Object terms = body.get("cancel_terms_accepted");
            cancelTermsAccepted = terms instanceof Boolean b
                    ? b
                    : "true".equalsIgnoreCase(terms.toString().trim()) || "1".equals(terms.toString().trim());
        }
        if (!cancelTermsAccepted) {
            return DealCreateResult.fail("cancel_terms_required",
                    "Подтвердите правила отмены: 10 минут без выплаты арендодателю, дальше 50% периода ему, сбор за платёж не возвращается");
        }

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

        // Сутки × выбранные дни / часы × выбранные часы списываем сразу.
        boolean longSafe = !RentalCardPaymentService.isShortDuration(periodMode, durationDays);
        BigDecimal rentTotal = RentalCardPaymentService.rentForDuration(firstPeriod, periodMode, durationDays);
        BigDecimal serviceBase = rentTotal.add(deliveryFee).setScale(2, RoundingMode.HALF_UP);
        BigDecimal guestFee = financeProperties.guestFeeOf(serviceBase);
        BigDecimal hostFee = financeProperties.hostFeeOf(serviceBase);
        // Сбор за залог и сам залог — после осмотра; при брони holdFee = 0.
        BigDecimal holdFee = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        boolean paygine = escrowPaymentProperties.isPaygineProvider()
                && escrowPaymentProperties.paygineConfigured();
        if (!paygine) {
            return DealCreateResult.fail("paygine_required",
                    "Оплата сейчас только через Paygine. ЮKassa и безопасные сделки Сбера временно не используются.");
        }
        String payMethod = "card";
        if (body != null && body.get("pay_method") != null) {
            payMethod = body.get("pay_method").toString().trim().toLowerCase();
        }
        if (!"sbp".equals(payMethod) && !"paygine_sbp".equals(payMethod) && !"card".equals(payMethod)) {
            payMethod = "card";
        }
        boolean paygineSbp = paygine && ("sbp".equals(payMethod) || "paygine_sbp".equals(payMethod));
        String paymentRail = paygine
                ? (paygineSbp ? RentalCardPaymentService.RAIL_PAYGINE_SBP : RentalCardPaymentService.RAIL_PAYGINE)
                : (longSafe
                ? RentalCardPaymentService.RAIL_SBER_SAFE
                : RentalCardPaymentService.RAIL_CARD_HOLD);
        // Бронь: только период + доставка + сервисный сбор (+ lossCover). Залог — на акте.
        BigDecimal total;
        if (RentalCardPaymentService.isPaygineRail(paymentRail)) {
            BigDecimal payerBase = serviceBase.add(guestFee);
            BigDecimal landlordNet = serviceBase.subtract(hostFee).max(BigDecimal.ZERO);
            BigDecimal cover = com.solvehelp.platform.payment.PaygineFeeMath.lossCoverRub(
                    guestFee.add(hostFee), payerBase, new BigDecimal[]{landlordNet}, !paygineSbp);
            guestFee = guestFee.add(cover);
            total = payerBase.add(cover).setScale(2, RoundingMode.HALF_UP);
        } else if (RentalCardPaymentService.RAIL_CARD_HOLD.equals(paymentRail)) {
            total = financeProperties.customerChargeOf(serviceBase).setScale(2, RoundingMode.HALF_UP);
        } else {
            total = rentTotal.add(deliveryFee).setScale(2, RoundingMode.HALF_UP);
        }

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
                .escrowFirstPeriodRub(rentTotal)
                .totalAmountRub(total)
                .paymentRail(paymentRail)
                .rentalDurationDays(durationDays)
                .depositMethod(depositMethod)
                .depositHoldStatus(deposit.compareTo(BigDecimal.ZERO) > 0 ? "pending" : "none")
                .guestFeeRub(guestFee)
                .hostFeeRub(hostFee)
                .holdFeeRub(holdFee)
                .meetupExtraDocsAccepted(meetupExtraDocsAccepted)
                .cancelTermsAccepted(true)
                .build();
        String title = "Бронь: " + (r.getTitle().length() > 80 ? r.getTitle().substring(0, 77) + "..." : r.getTitle());
        User tenant = userRepository.findById(userId).orElse(null);
        if (tenant == null) {
            return DealCreateResult.fail("unauthorized", "Требуется вход в аккаунт");
        }

        if (total.compareTo(BigDecimal.ZERO) <= 0) {
            d.setStatus("active");
            d.setBookingFreeUntilAt(Instant.now().plus(60, ChronoUnit.MINUTES));
            d = rentalBookingCommitter.saveAndRun(d, saved ->
                    rentalListingAvailabilityService.markBooked(listingId));
            notificationService.notifyRentalBooked(userId, r.getOwnerId(), d.getId(), listingId, r.getTitle());
            return DealCreateResult.ok(d);
        }

        if (RentalCardPaymentService.RAIL_CARD_HOLD.equals(paymentRail)) {
            d = rentalBookingCommitter.saveAndRun(d, null);
            Optional<Map<String, Object>> pay = rentalCardPaymentService.startCardHoldBooking(d, tenant, title);
            if (pay.isEmpty()) {
                rentalBookingCommitter.deleteDeal(d.getId());
                return DealCreateResult.fail("payment_create_failed",
                        "Не удалось создать оплату. Укажите email или телефон в профиле и привяжите карту в кабинете.");
            }
            d = dealRepository.findById(d.getId()).orElse(d);
            Map<String, Object> extras = new HashMap<>(pay.get());
            extras.put("payment_rail", paymentRail);
            extras.put("rental_duration_days", durationDays);
            notificationService.notifyRentalPaymentStarted(userId, r.getOwnerId(), d.getId(), listingId, r.getTitle());
            return DealCreateResult.ok(d, extras);
        }

        // Paygine/Сбер: сначала коммит сделки+escrow, затем HTTP createHold вне TX
        // (иначе row-lock + туннель → «Платёжный сервис недоступен», чаще при duration>1).
        d = rentalBookingCommitter.savePendingEscrowBooking(d, userId, total, rentTotal, deliveryFee);
        Optional<Map<String, Object>> sberPay = escrowPaymentService.initiateDealPayment(d.getId(), userId);
        if (sberPay.isEmpty()) {
            rentalBookingCommitter.deleteDeal(d.getId());
            String paygineErr = escrowPaymentService.lastPaygineError();
            return DealCreateResult.fail("sber_payment_failed",
                    paygine
                            ? (paygineErr != null && !paygineErr.isBlank()
                            ? "Не удалось открыть оплату Best2Pay: " + paygineErr
                            : "Не удалось открыть оплату Best2Pay. Попробуйте ещё раз.")
                            : "Для аренды более 7 дней нужна безопасная сделка Сбера. Завершите верификацию выплат (бенефициар) и попробуйте снова.");
        }
        d = dealRepository.findById(d.getId()).orElse(d);
        if (Boolean.TRUE.equals(sberPay.get().get("charged"))) {
            rentalListingAvailabilityService.markBooked(listingId);
        }
        Map<String, Object> extras = new HashMap<>(sberPay.get());
        extras.put("payment_rail", paymentRail);
        extras.put("rental_duration_days", durationDays);
        extras.put("sber_confirmation_url", extras.getOrDefault("confirmation_url", extras.get("payment_url")));
        notificationService.notifyRentalPaymentStarted(userId, r.getOwnerId(), d.getId(), listingId, r.getTitle());
        return DealCreateResult.ok(d, extras);
    }

    /** Блокировка заказчика по шкале task (публикация/назначение). */
    public Optional<String> taskCustomerDisciplineBlockReason(UUID customerId) {
        return disciplineService.taskBlockReason(customerId);
    }

    /**
     * Почему исполнителя нельзя назначить. Пусто — препятствия нет.
     */
    public Optional<String> taskSelectionBlockReason(UUID executorId) {
        if (executorId == null) {
            return Optional.of("Исполнитель не выбран");
        }
        User executor = userRepository.findById(executorId).orElse(null);
        if (executor == null || !ChildProfilePolicy.isPublicTaskExecutorEligible(executor)) {
            return Optional.of("Этот исполнитель не может взять задание");
        }
        // Источник истины — DisciplineService (legacy task_accept_blocked_until не OR-ится).
        Optional<String> disciplineBlock = disciplineService.taskBlockReason(executorId);
        if (disciplineBlock.isPresent()) {
            return disciplineBlock;
        }
        boolean busy = dealRepository.findByExecutorId(executorId).stream()
                .anyMatch(d -> "task".equals(d.getDealType()) && "active".equals(d.getStatus()));
        if (busy) {
            return Optional.of("У исполнителя уже есть задание в работе");
        }
        return Optional.empty();
    }

    /**
     * Customer selects a specific executor from task responses.
     * Гарант уже лежит в Кубышке с момента публикации — карта второй раз не списывается.
     */
    @Transactional
    public Optional<Deal> createTaskDealWithExecutor(UUID customerId, UUID listingId, UUID executorId) {
        if (!canCreateDeal(customerId)) return Optional.empty();
        if (disciplineService.isBlocked(customerId, UserDisciplineState.SCALE_TASK)) {
            return Optional.empty();
        }
        if (taskSelectionBlockReason(executorId).isPresent()) return Optional.empty();
        return taskListingRepository.findById(listingId)
                .filter(t -> customerId.equals(t.getCustomerId()))
                .flatMap(t -> {
                    Deal guarantee = findTaskGuaranteeDeal(listingId, customerId);
                    if (guarantee != null) {
                        return Optional.of(promoteTaskGuaranteeToActive(guarantee, executorId, t));
                    }
                    // Без Paygine-гаранта исполнителя не назначаем (legacy Wallet отключён).
                    return Optional.empty();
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

    /** Название и обложка объявления — чтобы арендатор видел их без отдельного GET listing. */
    public void putListingPreview(Deal d, Map<String, Object> m) {
        if (d == null || d.getRentalListingId() == null) {
            m.put("listing_title", "");
            m.put("listing_primary_image_url", "");
            m.put("listing_status", "");
            m.put("listing_archived_reason", "");
            return;
        }
        rentalListingRepository.findById(d.getRentalListingId()).ifPresentOrElse(r -> {
            m.put("listing_title", r.getTitle() != null ? r.getTitle() : "");
            String img = r.getPrimaryImageUrl() != null ? r.getPrimaryImageUrl().trim() : "";
            m.put("listing_primary_image_url", img);
            m.put("listing_price_per_period", r.getPricePerPeriod() != null ? r.getPricePerPeriod().toPlainString() : "");
            m.put("listing_status", r.getListingStatus() != null ? r.getListingStatus() : "open");
            m.put("listing_archived_reason",
                    r.getArchivedReason() != null ? r.getArchivedReason() : "");
        }, () -> {
            m.put("listing_title", "");
            m.put("listing_primary_image_url", "");
            m.put("listing_status", "");
            m.put("listing_archived_reason", "");
        });
    }

    /** Сделка только для участника (IDOR-защита). Без Paygine/почты — иначе каждый GET тормозит UI. */
    @Transactional(readOnly = true)
    public Optional<Deal> getDealForParticipant(UUID dealId, UUID userId) {
        return dealRepository.findById(dealId)
                .filter(d -> isParticipant(d, userId));
    }

    /** Если оба акта уже подписаны, а выплата/таймер не стартовали (Paygine без кошелька) — догоняем. */
    private void repairHandoverPayoutIfStuck(Deal d) {
        if (!"rental".equals(d.getDealType()) || !"active".equals(d.getStatus())) {
            return;
        }
        if (d.getLandlordHandoverConfirmedAt() == null || d.getTenantReceiptConfirmedAt() == null) {
            return;
        }
        boolean timerMissing = d.getRentalNextChargeAt() == null;
        boolean payoutMissing = !d.isFirstPeriodPaidToLandlord();
        if (!timerMissing && !payoutMissing) {
            return;
        }
        applyHandoverPayoutsIfNeeded(d);
        // Не полный save: иначе stale status затирает return_requested после длинного Paygine.
        saveHandoverPayoutFlags(d);
    }

    /**
     * Догон Кубышки: один период аренды (не весь остаток с залогом), доставка после актов,
     * после закрытия — возврат остатка арендатору.
     * Важно: после accept-return статус уже completed — первый период всё равно догоняем
     * через forceChargePeriod (иначе аренда/комиссия зависают в копилке).
     */
    private void repairPaygineKubyshkaSplit(Deal d) {
        if (d == null || !"rental".equals(d.getDealType())) {
            return;
        }
        if (!RentalCardPaymentService.isPaygineRail(d.getPaymentRail())) {
            return;
        }
        DealEscrow escrow = dealEscrowRepository.findByDealId(d.getId()).orElse(null);
        if (paygineLedgerClosed(escrow)) {
            boolean actsClosed = d.getLandlordHandoverConfirmedAt() != null
                    && d.getTenantReceiptConfirmedAt() != null;
            if (!d.isFirstPeriodPaidToLandlord() && actsClosed && !"cancelled".equals(d.getStatus())
                    && nz(escrow.getSettledGrossRub()).compareTo(nz(d.getEscrowFirstPeriodRub())) >= 0) {
                rentalRenewalService.forceChargePeriod(d.getId());
            }
            return;
        }
        boolean done = "completed".equals(d.getStatus()) || d.getCompletedAt() != null
                || "cancelled".equals(d.getStatus());
        boolean acts = d.getLandlordHandoverConfirmedAt() != null && d.getTenantReceiptConfirmedAt() != null;
        if (!d.isFirstPeriodPaidToLandlord() && acts && !"cancelled".equals(d.getStatus())) {
            if ("active".equals(d.getStatus())) {
                rentalRenewalService.renewOne(d.getId());
            } else if ("return_requested".equals(d.getStatus())
                    || "completed".equals(d.getStatus())
                    || d.getCompletedAt() != null) {
                Instant next = d.getRentalNextChargeAt();
                boolean due = next == null || !next.isAfter(Instant.now());
                boolean completed = "completed".equals(d.getStatus()) || d.getCompletedAt() != null;
                // Закрытая сделка: сверка флага с settled_gross не ждёт backoff,
                // иначе админка час за часом получает «недостаточно средств».
                if (due || completed) {
                    rentalRenewalService.forceChargePeriod(d.getId());
                }
            }
            d = dealRepository.findById(d.getId()).orElse(d);
        }
        BigDecimal del = nz(d.getDeliveryFeeRub());
        if (acts && d.isFirstPeriodPaidToLandlord() && !d.isDeliveryFeePaidToLandlord()
                && del.compareTo(BigDecimal.ZERO) > 0 && !"cancelled".equals(d.getStatus())) {
            RentalListing listing = d.getRentalListingId() == null ? null
                    : rentalListingRepository.findById(d.getRentalListingId()).orElse(null);
            String title = listing != null ? listing.getTitle() : "аренда";
            if (payoutHandoverAmount(d, BigDecimal.ZERO, del, title, del)) {
                d.setDeliveryFeePaidToLandlord(true);
                dealRepository.save(d);
            }
        }
        if (done) {
            if ("cancelled".equals(d.getStatus()) && !d.isFirstPeriodPaidToLandlord()) {
                escrowPaymentService.settlePaygineCancelKeepFeesAndRefund(d.getId());
                return;
            }
            if (d.isFirstPeriodPaidToLandlord()) {
                escrowPaymentService.capturePayginePlatformFees(d);
            }
            BigDecimal leftover = escrowPaymentService.paygineTenantRefundableRub(d);
            if (leftover.compareTo(BigDecimal.ZERO) > 0 && canRefundPaygineLeftover(d)) {
                String reason = "cancelled".equals(d.getStatus())
                        ? "Возврат Кубышка после отмены"
                        : "Возврат остатка Кубышка после закрытия сделки";
                if (!escrowPaymentService.refundHeldEscrow(d.getId(), leftover, reason)) {
                    log.warn("Paygine Kubyshka leftover refund still pending for deal {} amount {}", d.getId(), leftover);
                }
            }
        }
    }

    /** Эскроу полностью разобран по книге: в B2P ходить незачем. */
    private boolean paygineLedgerClosed(DealEscrow escrow) {
        if (escrow == null || escrow.getAmountRub() == null) {
            return false;
        }
        BigDecimal remaining = nz(escrow.getAmountRub())
                .subtract(nz(escrow.getSettledGrossRub()))
                .subtract(nz(escrow.getRefundedGrossRub()));
        if (remaining.compareTo(BigDecimal.ZERO) > 0) {
            return false;
        }
        String st = escrow.getStatus();
        return "settled".equals(st) || "refunded".equals(st);
    }

    /**
     * Не создаём исходящий Register, если в Б2П нет копилки (261) или бронь так и не оплатили.
     * Иначе шедулер каждую минуту плодит «Registered» в ЛК.
     */
    private boolean canRefundPaygineLeftover(Deal d) {
        DealEscrow escrow = dealEscrowRepository.findByDealId(d.getId()).orElse(null);
        if (escrow == null) {
            return false;
        }
        if ("pending_payment".equals(escrow.getStatus()) || "failed".equals(escrow.getStatus())) {
            log.info("Paygine leftover skip unpaid/failed escrow deal {}", d.getId());
            return false;
        }
        if (depositPenaltyService.hasUnsettledClaim(d.getId())) {
            log.info("Paygine leftover skip: unsettled deposit claim deal {}", d.getId());
            return false;
        }
        boolean actsDone = d.getLandlordHandoverConfirmedAt() != null && d.getTenantReceiptConfirmedAt() != null;
        if (actsDone && !d.isFirstPeriodPaidToLandlord()) {
            // В остатке лежит невыплаченная аренда арендодателя — возвращать её арендатору нельзя.
            log.info("Paygine leftover skip: landlord first period unpaid deal {}", d.getId());
            return false;
        }
        if (escrowPaymentService.isPaygineNoPiggyMarked(escrow)) {
            return false;
        }
        Optional<BigDecimal> live = escrowPaymentService.livePiggyBalanceRub(d.getId());
        if (live.isPresent() && live.get().compareTo(BigDecimal.ZERO) > 0) {
            return true;
        }
        if (live.isPresent() && live.get().compareTo(BigDecimal.ZERO) <= 0) {
            log.info("Paygine leftover skip empty piggy deal {}", d.getId());
            escrowPaymentService.markPaygineNoPiggy(escrow);
            return false;
        }
        if (escrowPaymentService.paygineSdRefMissing()) {
            log.warn("Paygine leftover skip: sd_ref not found deal {} — no payout Register", d.getId());
            escrowPaymentService.markPaygineNoPiggy(escrow);
            return false;
        }
        return false;
    }

    @Transactional(readOnly = true)
    public List<Deal> getDealsForUser(UUID userId) {
        return dealRepository.findByTenantIdOrLandlordIdOrCustomerIdOrExecutorId(userId, userId, userId, userId);
    }

    /**
     * Убрать завершённую/отменённую сделку из «Завершённых» у текущего пользователя.
     * У владельца объявления карточка также уходит во вкладку «Удалённые».
     * Если с карточки пришёл id активной сделки по тому же объявлению — скрываем все
     * завершённые сделки этой стороны по объявлению (иначе удаление «не срабатывает»).
     */
    @Transactional
    public boolean hideFinishedDealFromUserList(UUID dealId, UUID userId) {
        if (dealId == null || userId == null) {
            return false;
        }
        Deal seed = dealRepository.findById(dealId).orElse(null);
        if (seed == null || !isParticipant(seed, userId)) {
            return false;
        }
        List<Deal> related;
        if (seed.getRentalListingId() != null) {
            related = dealRepository.findByRentalListingId(seed.getRentalListingId());
        } else if (seed.getTaskListingId() != null) {
            related = dealRepository.findByTaskListingId(seed.getTaskListingId());
        } else {
            related = List.of(seed);
        }
        boolean any = false;
        boolean ownerSide = false;
        Deal ownerSample = null;
        for (Deal d : related) {
            if (!isParticipant(d, userId) || !isFinishedDeal(d)) {
                continue;
            }
            boolean tenantSide = userId.equals(d.getTenantId()) || userId.equals(d.getExecutorId());
            boolean thisOwner = userId.equals(d.getLandlordId()) || userId.equals(d.getCustomerId());
            if (!tenantSide && !thisOwner) {
                continue;
            }
            if (tenantSide) {
                d.setHiddenFromTenantList(true);
            }
            if (thisOwner) {
                d.setHiddenFromLandlordList(true);
                ownerSide = true;
                ownerSample = d;
            }
            dealRepository.save(d);
            any = true;
        }
        if (ownerSide && ownerSample != null) {
            hideOwnerListingAfterFinishedDeal(ownerSample);
        }
        return any;
    }

    private static boolean isFinishedDeal(Deal d) {
        String st = d.getStatus() != null ? d.getStatus() : "";
        return "completed".equals(st) || "cancelled".equals(st) || d.getCompletedAt() != null;
    }

    private void hideOwnerListingAfterFinishedDeal(Deal d) {
        if (d.getRentalListingId() != null) {
            rentalListingRepository.findById(d.getRentalListingId()).ifPresent(r -> {
                boolean blocked = dealRepository.existsByRentalListingIdAndStatusIn(r.getId(),
                        List.of("draft", "active", "return_requested", "pending_payment", "pending_escrow"));
                if (!blocked && !"archived".equals(r.getListingStatus())) {
                    r.setListingStatus("archived");
                    r.setArchivedReason("completed".equals(d.getStatus()) ? "completed" : "cancelled");
                }
                if (!blocked || "archived".equals(r.getListingStatus())) {
                    r.setHiddenFromOwnerList(true);
                    rentalListingRepository.save(r);
                }
            });
            for (Deal other : dealRepository.findByRentalListingId(d.getRentalListingId())) {
                if (d.getLandlordId() != null && d.getLandlordId().equals(other.getLandlordId())
                        && ("completed".equals(other.getStatus()) || other.getCompletedAt() != null
                        || "cancelled".equals(other.getStatus()))) {
                    other.setHiddenFromLandlordList(true);
                    dealRepository.save(other);
                }
            }
        }
        if (d.getTaskListingId() != null) {
            taskListingRepository.findById(d.getTaskListingId()).ifPresent(t -> {
                boolean blocked = dealRepository.existsByTaskListingIdAndStatusIn(t.getId(),
                        List.of("draft", "active", "pending_confirmation", "pending_payment", "pending_escrow"));
                if (!blocked && !"archived".equals(t.getListingStatus())) {
                    t.setListingStatus("archived");
                    t.setArchivedReason("completed".equals(d.getStatus()) ? "completed" : "cancelled");
                }
                if (!blocked || "archived".equals(t.getListingStatus())) {
                    t.setHiddenFromOwnerList(true);
                    taskListingRepository.save(t);
                }
            });
            for (Deal other : dealRepository.findByTaskListingId(d.getTaskListingId())) {
                if (d.getCustomerId() != null && d.getCustomerId().equals(other.getCustomerId())
                        && ("completed".equals(other.getStatus()) || other.getCompletedAt() != null
                        || "cancelled".equals(other.getStatus()))) {
                    other.setHiddenFromLandlordList(true);
                    dealRepository.save(other);
                }
            }
        }
    }

    /**
     * История сделки для участника: таймлайн, длительность, расчёт (в т.ч. оценка Best2Pay), проводки зрителя.
     */
    public Optional<Map<String, Object>> getDealHistory(UUID dealId, UUID userId) {
        return getDealForParticipant(dealId, userId).map(d -> buildDealHistory(d, userId));
    }

    /** Закрывающий акт возврата — PDF, только участнику завершённой (или принятой) аренды. */
    public Optional<Deal> getDealForReturnAct(UUID dealId, UUID userId) {
        return getDealForParticipant(dealId, userId)
                .filter(d -> "rental".equals(d.getDealType()))
                .filter(d -> "completed".equals(d.getStatus()) || d.getCompletedAt() != null);
    }

    private Map<String, Object> buildDealHistory(Deal d, UUID viewerId) {
        Map<String, Object> out = new HashMap<>();
        out.put("deal_id", d.getId().toString());
        out.put("status", d.getStatus());
        out.put("role", viewerId.equals(d.getLandlordId()) ? "landlord"
                : viewerId.equals(d.getTenantId()) ? "tenant" : "participant");
        out.put("payment_rail", d.getPaymentRail() != null ? d.getPaymentRail() : "");

        List<Map<String, Object>> timeline = new ArrayList<>();
        addTimeline(timeline, d.getStartedAt(), "booked");
        escrowPaymentService.getDealEscrowInfo(d.getId()).ifPresent(escrow -> {
            out.put("escrow", escrow);
            Object held = escrow.get("held_at");
            if (held instanceof String s && !s.isBlank()) {
                try {
                    addTimeline(timeline, Instant.parse(s), "paid");
                } catch (Exception ignored) {
                    addTimeline(timeline, d.getStartedAt(), "paid");
                }
            }
        });
        if (!timeline.stream().anyMatch(e -> "paid".equals(e.get("code")))
                && d.getRentPaymentStatus() != null
                && "succeeded".equalsIgnoreCase(d.getRentPaymentStatus())) {
            addTimeline(timeline, d.getStartedAt(), "paid");
        }
        addTimeline(timeline, d.getTenantReceiptConfirmedAt(), "tenant_receipt");
        addTimeline(timeline, d.getLandlordHandoverConfirmedAt(), "landlord_handover");
        Instant rentalStart = later(d.getTenantReceiptConfirmedAt(), d.getLandlordHandoverConfirmedAt());
        addTimeline(timeline, rentalStart, "rental_started");
        addTimeline(timeline, d.getReturnRequestedAt(), "return_requested");
        addTimeline(timeline, d.getCompletedAt(), "completed");
        addTimeline(timeline, d.getDisputeOpenedAt(), "dispute");

        BigDecimal rent = nz(d.getEscrowFirstPeriodRub());
        BigDecimal delivery = nz(d.getDeliveryFeeRub());
        BigDecimal serviceBase = rent.add(delivery);
        BigDecimal guestFee = d.getGuestFeeRub() != null ? d.getGuestFeeRub() : financeProperties.guestFeeOf(serviceBase);
        BigDecimal hostFee = d.getHostFeeRub() != null ? d.getHostFeeRub() : financeProperties.hostFeeOf(serviceBase);
        String depositMethod = d.getDepositMethod() != null ? d.getDepositMethod().trim().toLowerCase() : "platform";
        boolean platformDeposit = "platform".equals(depositMethod) && nz(d.getEscrowDepositRub()).compareTo(BigDecimal.ZERO) > 0;
        BigDecimal deposit = nz(d.getEscrowDepositRub());
        BigDecimal holdFee = platformDeposit
                ? (d.getHoldFeeRub() != null ? d.getHoldFeeRub() : financeProperties.holdFeeOf(deposit))
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal charged = nz(d.getTotalAmountRub());
        if (charged.compareTo(BigDecimal.ZERO) <= 0) {
            charged = financeProperties.customerChargeOf(serviceBase).add(platformDeposit ? deposit.add(holdFee) : BigDecimal.ZERO)
                    .setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal landlordPayout = financeProperties.hostPayoutOf(serviceBase);
        BigDecimal paygineIn = PaygineFeeMath.cardInCost(charged);

        Map<String, Object> settlement = new HashMap<>();
        settlement.put("rent_rub", money(rent));
        settlement.put("delivery_rub", money(delivery));
        settlement.put("guest_fee_rub", money(guestFee));
        settlement.put("host_fee_rub", money(hostFee));
        settlement.put("hold_fee_rub", money(holdFee));
        settlement.put("deposit_rub", money(deposit));
        settlement.put("deposit_method", depositMethod);
        settlement.put("charged_total_rub", money(charged));
        settlement.put("landlord_payout_rub", money(landlordPayout));
        settlement.put("nadoo_keep_rub", money(guestFee.add(hostFee).add(holdFee)));
        settlement.put("paygine_in_estimate_rub", money(paygineIn));
        settlement.put("paygine_in_note", "b2p_full_hold");
        Map<String, Object> depositOutcome = depositPenaltyService.depositOutcome(d);
        settlement.put("deposit_outcome", depositOutcome.get("outcome"));
        settlement.put("deposit_withheld_rub", depositOutcome.get("withheld_rub"));
        settlement.put("deposit_refunded_rub", depositOutcome.get("refunded_rub"));
        BigDecimal withheld = parseMoney(depositOutcome.get("withheld_rub"));
        // Итого получено арендодателем: net аренды/доставки + удержание из залога.
        settlement.put("landlord_received_total_rub", money(landlordPayout.add(withheld)));
        // Итого оплачено арендатором с карты (включая залог и сборы).
        settlement.put("tenant_paid_total_rub", money(charged));
        if (depositOutcome.get("settled_at") instanceof String settledAt && !settledAt.isBlank()) {
            try {
                addTimeline(timeline, Instant.parse(settledAt),
                        "partial_return".equals(depositOutcome.get("outcome")) ? "deposit_partial"
                                : "full_keep".equals(depositOutcome.get("outcome")) ? "deposit_kept"
                                : "deposit_returned");
            } catch (Exception ignored) {
                addTimeline(timeline, d.getCompletedAt(), "deposit_returned");
            }
        }
        out.put("settlement", settlement);
        out.put("deposit", depositOutcome);
        if (d.getRentalListingId() != null) {
            rentalListingRepository.findById(d.getRentalListingId())
                    .ifPresent(r -> out.put("listing_title", r.getTitle() != null ? r.getTitle() : ""));
        }

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> claims = (List<Map<String, Object>>) depositOutcome.get("claims");
        if (claims != null) {
            for (Map<String, Object> claim : claims) {
                Object created = claim.get("created_at");
                if (created instanceof String createdAt && !createdAt.isBlank()) {
                    try {
                        addTimeline(timeline, Instant.parse(createdAt), "deposit_claim");
                    } catch (Exception ignored) {
                        // skip malformed claim timestamp
                    }
                }
            }
        }

        timeline.sort((a, b) -> String.valueOf(a.get("at")).compareTo(String.valueOf(b.get("at"))));
        List<Map<String, Object>> shortTimeline = new ArrayList<>();
        for (Map<String, Object> ev : timeline) {
            String code = String.valueOf(ev.get("code"));
            if ("rental_started".equals(code) || "completed".equals(code)) {
                shortTimeline.add(ev);
            }
        }
        if (shortTimeline.isEmpty() && d.getStartedAt() != null) {
            addTimeline(shortTimeline, d.getStartedAt(), "rental_started");
        }
        if (shortTimeline.stream().noneMatch(e -> "completed".equals(e.get("code")))
                && ("completed".equals(d.getStatus()) || d.getCompletedAt() != null)) {
            addTimeline(shortTimeline, d.getCompletedAt() != null ? d.getCompletedAt() : Instant.now(), "completed");
        }
        out.put("timeline", shortTimeline);

        List<Map<String, Object>> ledger = new ArrayList<>();
        for (WalletLedgerEntry e : walletLedgerEntryRepository.findByDealIdOrderByCreatedAtAsc(d.getId())) {
            if (e.getUserId() == null || !e.getUserId().equals(viewerId)) {
                continue;
            }
            Map<String, Object> row = new HashMap<>();
            row.put("at", e.getCreatedAt() != null ? e.getCreatedAt().toString() : "");
            row.put("direction", e.getDirection() != null ? e.getDirection() : "");
            row.put("category", e.getCategory() != null ? e.getCategory() : "");
            row.put("title", e.getTitle() != null ? e.getTitle() : "");
            row.put("amount_rub", money(nz(e.getAmountRub())));
            ledger.add(row);
        }
        out.put("ledger", ledger);

        Map<String, Object> acts = new HashMap<>();
        boolean handoverReady = d.getLandlordHandoverConfirmedAt() != null && d.getTenantReceiptConfirmedAt() != null;
        boolean returnReady = "completed".equals(d.getStatus()) || d.getCompletedAt() != null;
        acts.put("handover_pdf", handoverReady);
        acts.put("return_pdf", returnReady);
        out.put("acts", acts);
        return out;
    }

    private void maybeCatchUpReturnAct(Deal d) {
        if (d == null || !"rental".equals(d.getDealType())) {
            return;
        }
        if (!"completed".equals(d.getStatus()) && d.getCompletedAt() == null) {
            return;
        }
        sendReturnActOnce(d);
    }

    private void sendReturnActOnce(Deal d) {
        if (d == null || d.getTenantId() == null || d.getId() == null) {
            return;
        }
        if (notificationService.returnActAlreadySent(d.getTenantId(), d.getId())) {
            return;
        }
        handoverActEmailService.sendReturnAct(d);
        notificationService.markReturnActSent(d.getTenantId(), d.getId());
    }

    private static void addTimeline(List<Map<String, Object>> timeline, Instant at, String code) {
        if (at == null || code == null) {
            return;
        }
        Map<String, Object> row = new HashMap<>();
        row.put("at", at.toString());
        row.put("code", code);
        timeline.add(row);
    }

    private static Instant later(Instant a, Instant b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return a.isAfter(b) ? a : b;
    }

    private static String money(BigDecimal v) {
        return nz(v).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private static BigDecimal parseMoney(Object raw) {
        if (raw instanceof BigDecimal bd) {
            return bd;
        }
        if (raw == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        try {
            return new BigDecimal(raw.toString().trim().replace(',', '.')).setScale(2, RoundingMode.HALF_UP);
        } catch (Exception e) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
    }

    /**
     * Регламентные операции по сделкам.
     * Первый час/сутки — после акта приёма-передачи, дальше каждый период;
     * залог в Кубышке не трогаем. Доставка — тоже после актов.
     * Если бесплатная бронь истекла (плюс льготное время) и передача так и не началась —
     * бронь автоотменяется с возвратом заморозки арендатору (сборы площадки не возвращаются).
     */
    @Transactional
    public void processExpiredRentalBookings(Instant now) {
        processHandoverInspectionTimeouts(now);
        processRentalBookingGraceExpirations(now);
        rentalCardPaymentService.processAbandonedPendingPayments(now);
        processAbandonedUnpaidTaskPublishes(now);
        processExecutorSelectionTimeouts(now);
        repairTaskDealsMissingTravelWindow();
        processExpiredTaskDeals(now);
        repairStuckHandoverPayouts();
    }

    /**
     * Неоплаченная публикация задания (pending_escrow + listing pending_payment):
     * откат через {@link TaskPublishCommitter#rollbackTask}, иначе карточки висят в «Активных».
     */
    @Transactional
    public int processAbandonedUnpaidTaskPublishes(Instant now) {
        Instant cutoff = now.minus(30, ChronoUnit.MINUTES);
        int n = 0;
        for (Deal d : dealRepository.findAbandonedTaskPublishPendingEscrow(cutoff)) {
            try {
                UUID listingId = d.getTaskListingId();
                if (listingId == null) {
                    continue;
                }
                TaskListing t = taskListingRepository.findById(listingId).orElse(null);
                if (t == null || !"pending_payment".equals(t.getListingStatus())) {
                    continue;
                }
                DealEscrow escrow = dealEscrowRepository.findByDealId(d.getId()).orElse(null);
                if (escrow != null && ("held".equals(escrow.getStatus()) || "authorized".equals(escrow.getStatus())
                        || "settled".equals(escrow.getStatus()))) {
                    continue;
                }
                taskPublishCommitter.rollbackTask(listingId, d.getId());
                n++;
                log.info("Rolled back abandoned unpaid task publish listing={} deal={}", listingId, d.getId());
            } catch (Exception e) {
                log.warn("abandon unpaid task publish failed for deal {}: {}", d.getId(), e.getMessage());
            }
        }
        return n;
    }

    @Transactional
    public void repairStuckHandoverPayouts() {
        // Сначала живые сделки без выплаты — им нужен туннель. Массовый обход completed/held
        // раньше держал SDGetBalance десятки раз подряд и срывал SDPayOut.
        for (Deal d : dealRepository.findRentalActiveBothActsWithoutPayout()) {
            repairHandoverPayoutIfStuck(d);
            repairPaygineKubyshkaSplit(d);
        }
        try {
            int budget = 5;
            for (Deal d : dealRepository.findByStatus("return_requested")) {
                if (budget-- <= 0) {
                    break;
                }
                if (RentalCardPaymentService.isPaygineRail(d.getPaymentRail())) {
                    repairPaygineKubyshkaSplit(d);
                }
            }
            for (Deal d : dealRepository.findByStatus("completed")) {
                maybeCatchUpReturnAct(d);
            }
            scheduleRecentActPdfResend();
            // Дожим guest/host SDPurchase+чеков за последние 2 суток (acc_number 86650).
            int feeBudget = 5;
            Instant feeSince = Instant.now().minus(2, ChronoUnit.DAYS);
            for (Deal d : dealRepository.findCompletedPaygineWithEscrowLeftover(feeSince)) {
                if (feeBudget-- <= 0) {
                    break;
                }
                repairPaygineKubyshkaSplit(d);
            }
        } catch (Exception ex) {
            log.warn("repairPaygineKubyshkaSplit scan failed: {}", ex.getMessage());
        }
    }

    /**
     * Автоотмена просроченных броней: бесплатное окно + {@link #BOOKING_EXPIRY_GRACE_MINUTES} мин
     * прошло, акт передачи арендодателем не подтверждён. Если с арендатора/арендодателя ещё
     * ничего не списано (залог не в копилке, период не выплачен) — штраф арендатору с карты
     * или долг на балансе; иначе возврат остатка заморозки.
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
                boolean nothingCharged = !rentalDepositHeld(d)
                        && !d.isFirstPeriodPaidToLandlord()
                        && !d.isDeliveryFeePaidToLandlord();
                BigDecimal penalty = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
                if (nothingCharged) {
                    penalty = financeProperties.cancellationPenaltyOf(nz(d.getEscrowFirstPeriodRub()))
                            .max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
                    penalty = applyTenantHangPenalty(d, penalty);
                    escrowPaymentService.abortPendingDepositCharge(d.getId());
                }
                BigDecimal refund = escrowPaymentService.tenantRefundOnCancelRub(d, penalty);
                if (RentalCardPaymentService.isPaygineRail(d.getPaymentRail())) {
                    d.setStatus("cancelled");
                    d.setCompletedAt(now);
                    d.setBookingFreeUntilAt(null);
                    d.setRentalNextChargeAt(null);
                    d.setHandoverInspectionEndsAt(null);
                    if (d.getDepositHoldStatus() != null
                            && !"held".equalsIgnoreCase(d.getDepositHoldStatus())
                            && !"captured".equalsIgnoreCase(d.getDepositHoldStatus())) {
                        d.setDepositHoldStatus("cancelled");
                    }
                    dealRepository.save(d);
                    schedulePaygineCancelSettlement(d.getId());
                } else if (refund.compareTo(BigDecimal.ZERO) > 0) {
                    escrowPaymentService.refundHeldEscrow(d.getId(), refund, "Автоотмена брони");
                }
                    if (!walletService.releaseRentalEscrowFullRefundToTenant(
                        d.getTenantId(), refund, d.getId(), d.getRentalListingId(),
                        nothingCharged
                                ? "Автоотмена брони со штрафом арендатора"
                                : "Автоотмена брони: вещь не передана в срок")) {
                    if (!RentalCardPaymentService.isPaygineRail(d.getPaymentRail())) {
                        log.warn("booking expiry: refund failed for deal {}", d.getId());
                        continue;
                    }
                }
                if (!"cancelled".equals(d.getStatus())) {
                d.setStatus("cancelled");
                d.setCompletedAt(now);
                d.setBookingFreeUntilAt(null);
                d.setRentalNextChargeAt(null);
                d.setHandoverInspectionEndsAt(null);
                dealRepository.save(d);
                }
                rentalListingAvailabilityService.reopenIfIdle(d.getRentalListingId());
                BigDecimal notifyPenalty = penalty;
                rentalListingRepository.findById(d.getRentalListingId()).ifPresent(listing ->
                        notificationService.notifyRentalBookingExpired(
                                d.getTenantId(), d.getLandlordId(), d.getId(),
                                d.getRentalListingId(), listing.getTitle(), notifyPenalty));
            } catch (Exception e) {
                log.warn("booking expiry failed for deal {}: {}", d.getId(), e.getMessage());
            }
        }
    }

    /** Залог реально в копилке / подтверждён — не «пустой» hang без списаний. */
    private boolean rentalDepositHeld(Deal d) {
        if (d == null) {
            return false;
        }
        if (d.getDepositConfirmedAt() != null) {
            return true;
        }
        String st = d.getDepositHoldStatus() == null ? "" : d.getDepositHoldStatus().trim().toLowerCase();
        if ("held".equals(st) || "captured".equals(st) || "succeeded".equals(st) || "cash_acked".equals(st)) {
            return true;
        }
        return dealEscrowRepository.findByDealId(d.getId())
                .map(e -> nz(e.getDepositRub()).compareTo(BigDecimal.ZERO) > 0
                        && e.getStatus() != null
                        && ("held".equalsIgnoreCase(e.getStatus())
                        || "authorized".equalsIgnoreCase(e.getStatus())))
                .orElse(false);
    }

    /**
     * Штраф за зависание брони по вине арендатора, когда ещё ничего не списано:
     * карта → Кубышка + {@code taskCancelPenaltyRub} (settlement удержит);
     * иначе долг на балансе (без двойного keep из копилки).
     *
     * @return фактическая сумма штрафа для уведомления
     */
    private BigDecimal applyTenantHangPenalty(Deal d, BigDecimal penalty) {
        if (d == null || d.getTenantId() == null
                || penalty == null || penalty.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        boolean topped = false;
        if (RentalCardPaymentService.isPaygineRail(d.getPaymentRail())) {
            topped = escrowPaymentService.topUpPayginePiggyFromSavedCard(
                    d.getId(), d.getTenantId(), penalty, "nopen");
            if (topped) {
                d.setTaskCancelPenaltyRub(penalty);
                dealRepository.save(d);
                log.info("Deal {} no-show penalty topped from bound card {}", d.getId(), penalty);
                recordTenantRentalPenaltyStrike(
                        d,
                        UserDisciplineEvent.REASON_TENANT_BOOKING_NOSHOW,
                        "Автоотмена брони: арендатор не забрал вещь в срок");
                return penalty;
            }
            log.warn("Deal {} no-show penalty card charge failed: {}",
                    d.getId(), escrowPaymentService.lastPaygineError());
        }
        // Legacy Wallet-долг отключён: без успешного Paygine top-up штраф не имитируем на балансе.
        d.setTaskCancelPenaltyRub(null);
        dealRepository.save(d);
        log.warn("Deal {} no-show penalty not applied (Paygine charge failed / non-Paygine; Wallet retired)",
                d.getId());
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    /** Страйк шкалы аренды при подтверждённом штрафе арендатора (идемпотентно по deal). */
    private void recordTenantRentalPenaltyStrike(Deal d, String reasonCode, String comment) {
        if (d == null || d.getTenantId() == null || d.getId() == null || reasonCode == null) {
            return;
        }
        boolean noshow = UserDisciplineEvent.REASON_TENANT_BOOKING_NOSHOW.equals(reasonCode);
        String family = noshow
                ? DisciplineService.familyKeyTenantBookingNoshow(d.getId())
                : DisciplineService.familyKeyTenantCancelPenalty(d.getId());
        String idem = reasonCode + ":" + d.getId();
        disciplineService.recordConfirmedStrike(
                d.getTenantId(),
                UserDisciplineState.SCALE_RENTAL,
                UserDisciplineEvent.ROLE_TENANT,
                reasonCode,
                family,
                d.getId(),
                d.getRentalListingId(),
                null,
                comment != null ? comment : reasonCode,
                idem);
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

        // Finance path unchanged; discipline only after support confirm (timeout review incident).
        ensureTaskTimeoutReviewIncident(d, reason);
        if (taskGuaranteeStays(d)) {
            releaseExecutorKeepGuarantee(d, t);
            return;
        }
        d.setTaskCancelPenaltyRub(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        d.setStatus("cancelled");
        d.setCompletedAt(now);
        dealRepository.save(d);
        if (!"archived".equals(t.getListingStatus())) {
            t.setListingStatus("open");
            t.setArchivedReason(null);
            taskListingRepository.save(t);
        }
    }

    /** Кубышка задания остаётся на объявлении, исполнитель снимается без денежного штрафа. */
    private boolean taskGuaranteeStays(Deal d) {
        return d != null && ("guaranteed".equals(d.getStatus()) || "active".equals(d.getStatus()))
                && (RentalCardPaymentService.isPaygineRail(d.getPaymentRail()) || escrowPaymentService.isEscrowHeld(d.getId()));
    }

    private void releaseExecutorKeepGuarantee(Deal d, TaskListing t) {
        d.setExecutorId(null);
        d.setStatus("guaranteed");
        d.setTaskTravelStartedAt(null);
        d.setTaskTravelFreeUntilAt(null);
        d.setTaskTravelExtensionRequestedAt(null);
        d.setTaskExecutorReportedArrivalAt(null);
        d.setTaskExecutionStartedAt(null);
        d.setTaskCancelPenaltyRub(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        d.setCompletedAt(null);
        dealRepository.save(d);
        if (t != null && !"archived".equals(t.getListingStatus())) {
            t.setListingStatus("open");
            t.setArchivedReason(null);
            t.setExecutorSelectionDeadlineAt(null);
            taskListingRepository.save(t);
        }
    }

    /**
     * Legacy no-op: страйки только через DisciplineService после confirm собственной вины (этап 1).
     * Поля users.task_drop_* сохраняются, но не увеличиваются отсюда.
     */
    private void noteExecutorDrop(UUID executorId) {
        // intentionally empty — see DisciplineService
    }

    private static final List<String> TASK_REVIEW_OPEN_STATUSES = List.of(
            SupportIncident.STATUS_OPEN,
            SupportIncident.STATUS_IN_PROGRESS,
            SupportIncident.STATUS_NEEDS_INFO);

    /**
     * Идемпотентный review-инцидент по таймауту задания. Не меняет finance и не начисляет strike.
     */
    private void ensureTaskTimeoutReviewIncident(Deal d, String reason) {
        ensureTaskReviewIncident(
                d,
                SupportIncident.TYPE_TASK_TIMEOUT_REVIEW,
                "Таймаут задания: " + (reason != null ? reason : "review"),
                d != null ? d.getExecutorId() : null,
                UserDisciplineEvent.ROLE_EXECUTOR,
                UserDisciplineEvent.REASON_EXEC_NOSHOW_CONFIRMED,
                SupportIncident.MONEY_NOT_APPLICABLE,
                "Автотаймаут создаёт инцидент; отметка только после confirm поддержки",
                null,
                null);
    }

    /** @return true если создан новый инцидент; false если уже был открытый (идемпотентно). */
    private boolean ensureTaskReviewIncident(
            Deal d,
            String incidentType,
            String title,
            UUID subjectUserId,
            String subjectRole,
            String reasonCode,
            String moneyStatus,
            String moneyDetail,
            UUID openedByUserId,
            String evidenceJson) {
        if (d == null || d.getId() == null || incidentType == null) {
            return false;
        }
        if (supportIncidentRepository
                .findFirstByDealIdAndIncidentTypeAndStatusInOrderByCreatedAtDesc(
                        d.getId(), incidentType, TASK_REVIEW_OPEN_STATUSES)
                .isPresent()) {
            return false;
        }
        String t = title != null ? title : incidentType;
        if (t.length() > 300) {
            t = t.substring(0, 300);
        }
        Instant now = Instant.now();
        supportIncidentRepository.save(SupportIncident.builder()
                .incidentType(incidentType)
                .status(SupportIncident.STATUS_OPEN)
                .title(t)
                .dealId(d.getId())
                .chatId(d.getChatId())
                .openedByUserId(openedByUserId)
                .subjectUserId(subjectUserId)
                .subjectRole(subjectRole)
                .reasonCode(reasonCode)
                .moneyStatus(moneyStatus != null ? moneyStatus : SupportIncident.MONEY_NONE)
                .moneyDetail(moneyDetail)
                .evidenceJson(evidenceJson)
                .amountRub(d.getTotalAmountRub())
                .createdAt(now)
                .updatedAt(now)
                .build());
        return true;
    }

    public record TaskCustomerNoshowReport(Deal deal, boolean incidentCreated) {}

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
                .filter(d -> List.of("draft", "active", "guaranteed", "pending_confirmation", "pending_payment", "pending_escrow").contains(d.getStatus()))
                .findFirst()
                .orElse(null);

        BigDecimal reward = nz(t.getRewardAmount()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal penalty = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        UUID executorId = active != null ? active.getExecutorId() : null;

        boolean afterTravel = active != null && executorId != null && active.getTaskTravelStartedAt() != null;
        if (afterTravel) {
                penalty = financeProperties.cancellationPenaltyOf(reward);
        }
        String moneyStatus = SupportIncident.MONEY_NOT_APPLICABLE;
        String moneyDetail = "Отмена без компенсации исполнителю";
        if (afterTravel) {
            moneyStatus = SupportIncident.MONEY_PENDING;
            moneyDetail = "Компенсация 50% из холда сделки (существующий cancel settlement)";
        }
        if (active != null) {
            active.setTaskCancelPenaltyRub(penalty);
            active.setStatus("cancelled");
            active.setCompletedAt(Instant.now());
            dealRepository.save(active);
            // Снятие с публикации всегда гасит Paygine-холд публикации (AUTHORIZED/held),
            // в т.ч. guaranteed без исполнителя и pending_* с уже созданным ордером.
            boolean paygineOrHeld = RentalCardPaymentService.isPaygineRail(active.getPaymentRail())
                    || escrowPaymentService.isEscrowHeld(active.getId());
            if (paygineOrHeld) {
                schedulePaygineCancelSettlement(active.getId());
                if (afterTravel
                        && penalty.compareTo(BigDecimal.ZERO) > 0
                        && RentalCardPaymentService.isPaygineRail(active.getPaymentRail())
                        && !escrowPaymentService.canDistributeCancelPenaltyFromHold(active.getId())) {
                    moneyStatus = SupportIncident.MONEY_BLOCKED_HOLD;
                    moneyDetail = "AUTHORIZED/пустая копилка: частичные 50% из холда недоступны без изменения платёжной инфраструктуры; полный reverse по существующему settle";
                }
            } else if (penalty.compareTo(BigDecimal.ZERO) > 0) {
                moneyStatus = SupportIncident.MONEY_FAILED;
                moneyDetail = "Rail не Paygine: компенсация 50% через Кубышку недоступна (legacy Wallet отключён)";
            }
        }

        if (afterTravel && active != null) {
            ensureTaskReviewIncident(
                    active,
                    SupportIncident.TYPE_TASK_CUST_CANCEL_REVIEW,
                    "Заказчик отменил после старта дороги исполнителя",
                    customerId,
                    UserDisciplineEvent.ROLE_CUSTOMER,
                    UserDisciplineEvent.REASON_CUST_CANCEL_AFTER_TRAVEL,
                    moneyStatus,
                    moneyDetail,
                    customerId,
                    null);
        }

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
                // Без оплаченного платформенного залога не авто-подписываем получение —
                // иначе кнопка списания пропадает, а аренда не стартует.
                if (!platformDepositReadyForAutoReceipt(d)) {
                    log.info("handover inspection timeout: wait deposit deal {}", d.getId());
                    continue;
                }
                d.setTenantReceiptConfirmedAt(Instant.now());
                d.setHandoverInspectionEndsAt(null);
                if (d.getLandlordHandoverConfirmedAt() != null) {
                    applyHandoverPayoutsIfNeeded(d);
                    d.setBookingExtensionRequestedAt(null);
                }
                dealRepository.save(d);
                if (d.getLandlordId() != null && d.getRentalListingId() != null) {
                    rentalListingRepository.findById(d.getRentalListingId()).ifPresent(listing ->
                            notificationService.notifyTenantConfirmedReceipt(
                                    d.getLandlordId(), d.getId(), d.getRentalListingId(), listing.getTitle()));
                }
                if (d.getLandlordHandoverConfirmedAt() != null && d.getTenantReceiptConfirmedAt() != null) {
                    handoverActEmailService.sendHandoverAct(d);
                }
            } catch (Exception e) {
                log.warn("handover inspection timeout failed for deal {}: {}", d.getId(), e.getMessage());
            }
        }
    }

    /** Авто-акт получения только если залог не блокирует старт (нет / наличные ack / held). */
    private static boolean platformDepositReadyForAutoReceipt(Deal d) {
        BigDecimal dep = nz(d.getEscrowDepositRub());
        if (dep.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        String method = d.getDepositMethod() == null ? "" : d.getDepositMethod().trim().toLowerCase();
        String hold = d.getDepositHoldStatus() == null ? "" : d.getDepositHoldStatus().trim().toLowerCase();
        if ("cash".equals(method)) {
            return d.getDepositCashTenantAckedAt() != null || "cash_acked".equals(hold);
        }
        if ("none".equals(hold) || dep.compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        return d.getDepositConfirmedAt() != null
                || "held".equals(hold)
                || "captured".equals(hold)
                || "cash_acked".equals(hold);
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
        if ("completed".equals(d.getStatus())) {
            return PaymentConfirmResult.CONFIRMED;
        }
        if ("active".equals(d.getStatus())) {
            // Дожать booking_free_until, если холд прошёл, а окно брони не выставили.
            var escrowRepair = escrowPaymentService.findByDealId(dealId);
            if (escrowRepair.isPresent()) {
                DealEscrow e = escrowRepair.get();
                if ("held".equals(e.getStatus()) || "settled".equals(e.getStatus())
                        || "authorized".equalsIgnoreCase(e.getStatus())) {
                    escrowPaymentService.onHoldSucceeded(dealId, e.getExternalPaymentId(),
                            "authorized".equalsIgnoreCase(e.getStatus()) ? "authorized" : null);
                }
            }
            return PaymentConfirmResult.CONFIRMED;
        }
        var escrowOpt = escrowPaymentService.findByDealId(dealId);
        if (escrowOpt.isPresent()) {
            DealEscrow escrow = escrowOpt.get();
            // AUTHORIZED (холд брони Anna) тоже активирует сделку — иначе UI без «Я на месте».
            if ("held".equals(escrow.getStatus()) || "settled".equals(escrow.getStatus())
                    || "authorized".equalsIgnoreCase(escrow.getStatus())) {
                escrowPaymentService.onHoldSucceeded(dealId, escrow.getExternalPaymentId(),
                        "authorized".equalsIgnoreCase(escrow.getStatus()) ? "authorized" : null);
                return PaymentConfirmResult.CONFIRMED;
            }
            String paymentId = escrow.getExternalPaymentId();
            if (paymentId != null && !paymentId.isBlank()) {
                if (escrowPaymentProperties.isPaygineProvider()) {
                    return escrowPaymentService.confirmPaygineOrderIfPaid(dealId)
                            ? PaymentConfirmResult.CONFIRMED
                            : PaymentConfirmResult.NOT_PAID;
                }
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
        // Старт работы: Debit-холд → Кубышка (SDComplete / на тесте SDPayIn).
        // Не завязываем только на paymentRail: иначе при сбое rail холд не материализуется.
        if (!escrowPaymentService.isWalletLedgerEscrow(d.getId())
                && !escrowPaymentService.materializeAuthorizedHoldToPiggy(d.getId())) {
            log.warn("Task materialize hold→piggy failed deal {}", dealId);
            return false;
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
     * Отмена исполнителем до «Еду» (нет travel/execution/arrival) — без дисциплины и без денежного штрафа.
     * После «Еду» — инцидент поддержки; страйк только после confirm вины. Денежный штраф с исполнителя не берём.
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

        // Strike только после confirm собственной вины поддержкой — не по факту кнопки.
        // Денежное удержание с исполнителя не вводим (источник — холд заказчика).
        boolean afterTravel = d.getTaskTravelStartedAt() != null
                || d.getTaskExecutionStartedAt() != null
                || d.getTaskExecutorReportedArrivalAt() != null;
        if (afterTravel) {
            ensureTaskReviewIncident(
                    d,
                    SupportIncident.TYPE_TASK_EXEC_CANCEL_REVIEW,
                    "Исполнитель отменил после старта дороги",
                    executorId,
                    UserDisciplineEvent.ROLE_EXECUTOR,
                    UserDisciplineEvent.REASON_EXEC_CANCEL_AFTER_TRAVEL,
                    SupportIncident.MONEY_NOT_APPLICABLE,
                    "Денежное удержание с исполнителя не предусмотрено",
                    executorId,
                    null);
        }

        if (taskGuaranteeStays(d)) {
            releaseExecutorKeepGuarantee(d, t);
            Deal saved = dealRepository.findById(d.getId()).orElse(d);
            if (d.getCustomerId() != null && executorId != null && d.getTaskListingId() != null) {
                notificationService.notifyTaskExecutorCancelled(
                        d.getCustomerId(), d.getTaskListingId(), saved.getId(), executorId);
            }
            return ExecutorCancelOutcome.ok(saved);
        }

        // Без Paygine-гаранта: только статусы. Legacy freeze/unfreeze Wallet не вызываем.
        d.setTaskCancelPenaltyRub(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        d.setStatus("cancelled");
        d.setCompletedAt(Instant.now());
        Deal saved = dealRepository.save(d);
        if (!"archived".equals(t.getListingStatus())) {
            t.setListingStatus("open");
            t.setArchivedReason(null);
            t.setExecutorSelectionDeadlineAt(null);
            taskListingRepository.save(t);
        }
        if (d.getCustomerId() != null && d.getExecutorId() != null && d.getTaskListingId() != null) {
            notificationService.notifyTaskExecutorCancelled(
                    d.getCustomerId(), d.getTaskListingId(), saved.getId(), d.getExecutorId());
        }
        return ExecutorCancelOutcome.ok(saved);
    }

    /**
     * Исполнитель сообщает о несоответствии описанию после прибытия.
     * Холд и исполнитель сохраняются; сделка уходит в {@code dispute} до решения поддержки.
     * Отметка и компенсация 50% — только после confirm_mismatch.
     */
    @Transactional
    public Optional<Deal> cancelTaskDueToDescriptionMismatch(
            UUID dealId, UUID executorId, String comment, List<String> mediaUrls) {
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null) return Optional.empty();
        if (!"task".equals(d.getDealType())) return Optional.empty();
        if (d.getExecutorId() == null || !d.getExecutorId().equals(executorId)) return Optional.empty();
        if (!("active".equals(d.getStatus()) || "draft".equals(d.getStatus()) || "dispute".equals(d.getStatus()))) {
            return Optional.empty();
        }
        if (d.getTaskListingId() == null || d.getCustomerId() == null) return Optional.empty();

        String trimmedComment = comment != null ? comment.trim() : "";
        if (trimmedComment.isEmpty()) return Optional.empty();

        boolean arrived = d.getTaskExecutorReportedArrivalAt() != null
                || d.getTaskExecutionStartedAt() != null;
        if (!arrived) return Optional.empty();

        TaskListing t = taskListingRepository.findById(d.getTaskListingId()).orElse(null);
        if (t == null) return Optional.empty();

        List<String> urls = mediaUrls != null
                ? mediaUrls.stream().filter(u -> u != null && !u.isBlank()).map(String::trim).toList()
                : List.of();
        d.setTaskMismatchCancelComment(trimmedComment);
        d.setTaskMismatchCancelMediaUrls(urls.isEmpty() ? null : urls);
        if (!"dispute".equals(d.getStatus())) {
            d.setStatusBeforeDispute(d.getStatus());
            d.setStatus("dispute");
            d.setDisputeOpenedAt(Instant.now());
            d.setDisputeOpenedBy(executorId);
            d.setDisputeReason("mismatch: " + trimmedComment);
        }
        Deal saved = dealRepository.save(d);

        String evidence = "{\"comment\":"
                + jsonQuote(trimmedComment)
                + ",\"media_urls\":"
                + urls.stream().map(DealsService::jsonQuote).collect(java.util.stream.Collectors.joining(",", "[", "]"))
                + "}";
        ensureTaskReviewIncident(
                saved,
                SupportIncident.TYPE_TASK_MISMATCH_REVIEW,
                "Несоответствие задания описанию",
                saved.getCustomerId(),
                UserDisciplineEvent.ROLE_CUSTOMER,
                UserDisciplineEvent.REASON_MISMATCH_CONFIRMED,
                SupportIncident.MONEY_PENDING,
                "Ожидает решения поддержки: 50% из холда при confirm, если копилка позволяет",
                executorId,
                evidence);
        if (saved.getCustomerId() != null && executorId != null && saved.getTaskListingId() != null) {
            notificationService.notifyTaskExecutorCancelled(
                    saved.getCustomerId(), saved.getTaskListingId(), saved.getId(), executorId);
        }
        return Optional.of(saved);
    }

    /**
     * Исполнитель сообщает, что заказчик не встретил его на месте — только инцидент для поддержки.
     * Finance и strike не меняются до confirm_cust_noshow. Повторный вызов не дублирует инцидент.
     */
    @Transactional
    public Optional<TaskCustomerNoshowReport> reportTaskCustomerNoShow(
            UUID dealId, UUID executorId, String comment) {
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null) return Optional.empty();
        if (!"task".equals(d.getDealType())) return Optional.empty();
        if (d.getExecutorId() == null || !d.getExecutorId().equals(executorId)) return Optional.empty();
        if (!("active".equals(d.getStatus()) || "draft".equals(d.getStatus()))) return Optional.empty();
        if (d.getTaskExecutorReportedArrivalAt() == null) return Optional.empty();
        if (d.getTaskExecutionStartedAt() != null) return Optional.empty();
        String trimmed = comment != null ? comment.trim() : "";
        if (trimmed.isEmpty()) return Optional.empty();

        boolean created = ensureTaskReviewIncident(
                d,
                SupportIncident.TYPE_TASK_CUST_NOSHOW_REVIEW,
                "Заказчик не встретил исполнителя",
                d.getCustomerId(),
                UserDisciplineEvent.ROLE_CUSTOMER,
                UserDisciplineEvent.REASON_CUST_NOSHOW_CONFIRMED,
                SupportIncident.MONEY_PENDING,
                "Ожидает confirm: 50% из холда заказчика исполнителю (существующий cancel settle)",
                executorId,
                "{\"comment\":" + jsonQuote(trimmed) + "}");
        return Optional.of(new TaskCustomerNoshowReport(d, created));
    }

    /**
     * Подтверждённая неявка заказчика: 50% из холда через существующий settle (как mismatch/cust-cancel).
     */
    @Transactional
    public Map<String, Object> applyConfirmedCustomerNoshowMoney(UUID dealId) {
        return applyTaskHoldCancelPenaltyFromPiggy(dealId, "cust_noshow_confirmed",
                "Компенсация исполнителю: подтверждённая неявка заказчика");
    }

    /**
     * Подтверждённый mismatch: дисциплина снаружи; здесь — попытка 50% из текущего холда
     * через существующий {@code settlePaygineCancelKeepFeesAndRefund}.
     * Если AUTHORIZED без копилки — компенсация не имитируется ({@code blocked_hold_state}).
     */
    @Transactional
    public Map<String, Object> applyConfirmedMismatchMoney(UUID dealId) {
        return applyTaskHoldCancelPenaltyFromPiggy(dealId, "mismatch_confirmed",
                "Компенсация исполнителю: подтверждённое несоответствие описания");
    }

    /**
     * Общий путь 50% из Paygine-piggy (cancelSplit). Без новых Wallet-операций.
     */
    private Map<String, Object> applyTaskHoldCancelPenaltyFromPiggy(
            UUID dealId, String archivedReason, String walletTitleIfLegacy) {
        Map<String, Object> out = new LinkedHashMap<>();
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null || !"task".equals(d.getDealType())) {
            out.put("money_status", SupportIncident.MONEY_FAILED);
            out.put("money_detail", "Сделка задания не найдена");
            return out;
        }
        if (d.getTaskCancelPenaltyRub() != null
                && d.getTaskCancelPenaltyRub().compareTo(BigDecimal.ZERO) > 0
                && "cancelled".equals(d.getStatus())) {
            out.put("money_status", SupportIncident.MONEY_SUCCEEDED);
            out.put("money_detail", "Компенсация уже зафиксирована (идемпотентно)");
            out.put("penalty_rub", d.getTaskCancelPenaltyRub().toPlainString());
            return out;
        }
        TaskListing t = d.getTaskListingId() != null
                ? taskListingRepository.findById(d.getTaskListingId()).orElse(null)
                : null;
        BigDecimal reward = nz(t != null ? t.getRewardAmount() : d.getTotalAmountRub())
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal penalty = financeProperties.cancellationPenaltyOf(reward);

        if (RentalCardPaymentService.isPaygineRail(d.getPaymentRail())) {
            if (!escrowPaymentService.canDistributeCancelPenaltyFromHold(d.getId())) {
                out.put("money_status", SupportIncident.MONEY_BLOCKED_HOLD);
                out.put("money_detail",
                        "Холд в состоянии, где частичные 50% из копилки недоступны (обычно AUTHORIZED без piggy). "
                                + "Сделка не закрыта автоматически; авто-SDReverse и доп. списания не выполняются.");
                out.put("penalty_rub", penalty.toPlainString());
                out.put("escrow_status", escrowPaymentService.escrowStatusOf(d.getId()).orElse(""));
                out.put("deal_status", d.getStatus());
                return out;
            }
            d.setTaskCancelPenaltyRub(penalty);
            d.setStatus("cancelled");
            d.setCompletedAt(Instant.now());
            dealRepository.save(d);
            if (t != null && !"archived".equals(t.getListingStatus())) {
                t.setListingStatus("archived");
                t.setArchivedReason(archivedReason);
            taskListingRepository.save(t);
            }
            schedulePaygineCancelSettlement(d.getId());
            out.put("money_status", SupportIncident.MONEY_PENDING);
            out.put("money_detail",
                    "Запланирован существующий settlePaygineCancelKeepFeesAndRefund (cancelSplit + payoutHeldNoCommission).");
            out.put("penalty_rub", penalty.toPlainString());
            return out;
        }

        // Non-Paygine: не создаём новых Wallet-операций (legacy выводится из эксплуатации).
        out.put("money_status", SupportIncident.MONEY_BLOCKED_HOLD);
        out.put("money_detail",
                "Rail не Paygine: компенсация 50% только через Кубышку. "
                        + (walletTitleIfLegacy != null ? walletTitleIfLegacy + " — Wallet-путь отключён. " : "")
                        + "Нужна ручная сверка.");
        out.put("deal_status", d.getStatus());
        out.put("penalty_rub", penalty.toPlainString());
        return out;
    }

    /**
     * Отклонение mismatch: отметка не начисляется, сделка возвращается к работе, холд сохраняется.
     */
    @Transactional
    public Optional<Deal> rejectTaskMismatchKeepHold(UUID dealId) {
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null || !"task".equals(d.getDealType())) {
            return Optional.empty();
        }
        if (!"dispute".equals(d.getStatus())) {
            return Optional.of(d);
        }
        String prev = d.getStatusBeforeDispute();
        d.setStatus(prev != null && !prev.isBlank() ? prev : "active");
        d.setStatusBeforeDispute(null);
        d.setDisputeOpenedAt(null);
        d.setDisputeOpenedBy(null);
        d.setDisputeReason(null);
        return Optional.of(dealRepository.save(d));
    }

    private static String jsonQuote(String s) {
        if (s == null) {
            return "\"\"";
        }
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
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
                java.math.BigDecimal netToExecutor = financeProperties.hostPayoutOf(gross);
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
        boolean paygineHeld = escrowPaymentService.isEscrowHeld(d.getId())
                && !escrowPaymentService.isWalletLedgerEscrow(d.getId());
        if (paygineHeld) {
            // Карточный AUTHORIZED → Кубышка, иначе SDPayOut пустой.
            if (!escrowPaymentService.materializeAuthorizedHoldToPiggy(d.getId())) {
                log.warn("Task complete: materialize hold failed deal {}", d.getId());
                return -1;
            }
            if (!escrowPaymentService.settleHeldEscrow(d.getId(), d.getExecutorId(), amount, "out")) {
            return -1;
        }
            if (d.getExecutorId() != null) {
                userRepository.findById(d.getExecutorId()).ifPresent(executor -> {
                    executor.setTaskDropStrikes(0);
                    executor.setTaskAcceptBlockedUntil(null);
                    userRepository.save(executor);
                });
            }
        return 1;
    }
        // Legacy Wallet-выплата снята: завершение задания только через Paygine Кубышку.
        log.warn("Task complete refused: no Paygine hold for deal {} (legacy Wallet disabled)", d.getId());
        return -1;
    }

    /**
     * После обоих актов приёма-передачи: первый час/сутки, затем доставка.
     * Залог в Кубышке не входит в эти выплаты.
     */
    private void applyHandoverPayoutsIfNeeded(Deal d) {
        boolean bothActs = d.getLandlordHandoverConfirmedAt() != null && d.getTenantReceiptConfirmedAt() != null;
        if (!bothActs) {
            return;
        }
        BigDecimal del = nz(d.getDeliveryFeeRub());
        if (d.isFirstPeriodPaidToLandlord() && (d.isDeliveryFeePaidToLandlord() || del.compareTo(BigDecimal.ZERO) <= 0)) {
            return;
        }
        if (d.getTenantId() == null || d.getLandlordId() == null || d.getRentalListingId() == null) {
            return;
        }
        // Дожим Debit-холда периода перед первой выплатой.
        if (RentalCardPaymentService.isPaygineRail(d.getPaymentRail())) {
            escrowPaymentService.completeAuthorizedPeriodHold(d.getId());
        }
        if (!d.isFirstPeriodPaidToLandlord()) {
            clearShortFirstPeriodBackoff(d.getId());
            // Сразу после актов (без 2-мин backoff). Если копилка ещё не готова — дожим после commit ≤10 с.
            rentalRenewalService.forceChargePeriod(d.getId());
            // REQUIRES_NEW уже закоммитил флаг — сбросить L1, иначе save внешней TX затрёт true→false.
            syncDealAfterNestedPaygineTx(d);
            if (!d.isFirstPeriodPaidToLandlord()) {
                scheduleUrgentFirstPeriodRetries(d.getId());
                return;
            }
        }
        boolean delDue = !d.isDeliveryFeePaidToLandlord() && del.compareTo(BigDecimal.ZERO) > 0;
        if (!delDue) {
                return;
            }
        RentalListing listing = rentalListingRepository.findById(d.getRentalListingId()).orElse(null);
        String shortTitle = listing != null ? listing.getTitle() : "аренда";
        if (!payoutHandoverAmount(d, BigDecimal.ZERO, del, shortTitle, del)) {
                return;
            }
            d.setDeliveryFeePaidToLandlord(true);
            if (listing != null) {
            notificationService.notifyRentalDeliveryPayout(
                        d.getTenantId(), d.getLandlordId(), d.getId(), d.getRentalListingId(),
                    del, listing.getTitle());
        }
    }

    private void clearShortFirstPeriodBackoff(UUID dealId) {
        Deal clear = dealRepository.findById(dealId).orElse(null);
        if (clear == null || clear.getRentalNextChargeAt() == null) {
            return;
        }
        if (clear.getRentalNextChargeAt().isAfter(Instant.now())
                && Duration.between(Instant.now(), clear.getRentalNextChargeAt()).compareTo(Duration.ofMinutes(1)) <= 0) {
            clear.setRentalNextChargeAt(null);
            dealRepository.save(clear);
        }
    }

    /**
     * После {@code REQUIRES_NEW} выплаты: сбросить L1 и перенести флаги на сущность внешней TX,
     * иначе {@code save} затрёт уже закоммиченный {@code firstPeriodPaidToLandlord=true}.
     * Также подтягиваем статус возврата — иначе фоновый save после актов откатывает
     * {@code return_requested} → {@code active} и арендатору снова показывают «Завершить».
     */
    private void syncDealAfterNestedPaygineTx(Deal d) {
        if (d == null || d.getId() == null) {
                    return;
                }
        if (entityManager != null) {
            try {
                entityManager.flush();
                entityManager.clear();
            } catch (RuntimeException ignored) {
                /* best-effort */
            }
        }
        Deal fresh = dealRepository.findById(d.getId()).orElse(null);
        if (fresh == null) {
                    return;
                }
        d.setFirstPeriodPaidToLandlord(fresh.isFirstPeriodPaidToLandlord());
        d.setDeliveryFeePaidToLandlord(fresh.isDeliveryFeePaidToLandlord());
        d.setRentalNextChargeAt(fresh.getRentalNextChargeAt());
        d.setStatus(fresh.getStatus());
        d.setCompletedAt(fresh.getCompletedAt());
        d.setReturnRequestedAt(fresh.getReturnRequestedAt());
        d.setReturnPhotoUrls(fresh.getReturnPhotoUrls());
        d.setReturnNote(fresh.getReturnNote());
        d.setLandlordReturnPhotoUrls(fresh.getLandlordReturnPhotoUrls());
        d.setDepositHoldStatus(fresh.getDepositHoldStatus());
        d.setDepositHoldFeeStatus(fresh.getDepositHoldFeeStatus());
        d.setHoldFeeRub(fresh.getHoldFeeRub());
    }

    /**
     * Сохранить только флаги выплат после длинного Paygine-вызова.
     * Нельзя {@code save(staleDeal)} целиком: параллельный {@code requestRentalReturn}
     * уже мог выставить {@code return_requested}.
     */
    private void saveHandoverPayoutFlags(Deal stale) {
        if (stale == null || stale.getId() == null) {
            return;
        }
        Deal fresh = dealRepository.findById(stale.getId()).orElse(null);
        if (fresh == null) {
            return;
        }
        String st = fresh.getStatus() != null ? fresh.getStatus() : "";
        if ("completed".equals(st) || "cancelled".equals(st) || "dispute".equals(st)) {
            return;
        }
        boolean dirty = false;
        if (stale.isFirstPeriodPaidToLandlord() && !fresh.isFirstPeriodPaidToLandlord()) {
            fresh.setFirstPeriodPaidToLandlord(true);
            dirty = true;
        }
        if (stale.isDeliveryFeePaidToLandlord() && !fresh.isDeliveryFeePaidToLandlord()) {
            fresh.setDeliveryFeePaidToLandlord(true);
            dirty = true;
        }
        if (stale.getRentalNextChargeAt() == null && fresh.getRentalNextChargeAt() != null
                && ("return_requested".equals(st) || "completed".equals(st))) {
            fresh.setRentalNextChargeAt(null);
            dirty = true;
        }
        if (dirty) {
            dealRepository.save(fresh);
        }
    }

    /**
     * Выплаты/дожим холда после обоих актов — в фоне после commit.
     * Иначе HTTP «подписать акт» ждёт Paygine (Complete + период + доставка) и UI
     * показывает таймер аренды уже с минутой+ на часах.
     */
    private void scheduleHandoverPayoutsAfterCommit(UUID dealId) {
        if (dealId == null) {
                return;
            }
        Runnable run = () -> {
            try {
                Deal cur = dealRepository.findById(dealId).orElse(null);
                if (cur == null) {
                return;
            }
                applyHandoverPayoutsIfNeeded(cur);
                saveHandoverPayoutFlags(cur);
            } catch (Exception e) {
                log.warn("Async handover payouts failed deal {}: {}", dealId, e.getMessage());
                scheduleUrgentFirstPeriodRetries(dealId);
            }
        };
        runAfterCommit(dealId, "handover-payout-now-", run);
    }

    /** Письма актов за 3 дня — ещё раз, уже с PDF. Не крутится на каждом тике ремонта. */
    private void scheduleRecentActPdfResend() {
        if (!recentActPdfResend.compareAndSet(false, true)) {
            return;
        }
        Thread t = new Thread(this::resendRecentActPdfs, "act-pdf-catchup");
        t.setDaemon(true);
        t.start();
    }

    private void resendRecentActPdfs() {
        try {
            Instant since = Instant.now().minus(3, ChronoUnit.DAYS);
            List<Deal> deals = new ArrayList<>();
            new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                for (String st : List.of("active", "return_requested", "completed")) {
                    for (Deal d : dealRepository.findByStatus(st)) {
                        if (d == null || !"rental".equals(d.getDealType())) {
                            continue;
                        }
                        if (d.getLandlordHandoverConfirmedAt() == null || d.getTenantReceiptConfirmedAt() == null) {
                            continue;
                        }
                        Instant mark = d.getCompletedAt() != null
                                ? d.getCompletedAt()
                                : d.getLandlordHandoverConfirmedAt();
                        if (mark != null && !mark.isBefore(since)) {
                            deals.add(d);
                        }
                    }
                }
            });
            for (Deal d : deals) {
                try {
                    handoverActEmailService.sendHandoverAct(d);
                    if ("completed".equals(d.getStatus()) || d.getCompletedAt() != null) {
                        handoverActEmailService.sendReturnAct(d);
                    }
                    log.info("Resent act emails with PDF for deal {}", d.getId());
                } catch (Exception e) {
                    log.warn("Resend act PDF failed deal {}: {}", d.getId(), e.getMessage());
                }
            }
        } catch (Exception e) {
            log.warn("Recent act PDF resend failed: {}", e.getMessage());
        }
    }

    /** PDF/SMTP акта не должны блокировать ответ «подписать акт». */
    private void scheduleHandoverActEmailAfterCommit(UUID dealId) {
        if (dealId == null) {
            return;
        }
        Runnable run = () -> {
            try {
                Deal cur = dealRepository.findById(dealId).orElse(null);
                if (cur == null) {
                return;
            }
                if (cur.getLandlordHandoverConfirmedAt() == null || cur.getTenantReceiptConfirmedAt() == null) {
                return;
            }
                handoverActEmailService.sendHandoverAct(cur);
            } catch (Exception e) {
                log.warn("Async handover act email failed deal {}: {}", dealId, e.getMessage());
            }
        };
        runAfterCommit(dealId, "handover-act-mail-", run);
    }

    private void runAfterCommit(UUID dealId, String threadPrefix, Runnable run) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    Thread t = new Thread(run, threadPrefix + dealId);
                    t.setDaemon(true);
                    t.start();
                }
            });
        } else {
            Thread t = new Thread(run, threadPrefix + dealId);
            t.setDaemon(true);
            t.start();
        }
    }

    /** До 3 быстрых повторов после commit (2+2+2 с) — выплата не ждёт poll 60 с. */
    private void scheduleUrgentFirstPeriodRetries(UUID dealId) {
        if (dealId == null) {
            return;
        }
        Runnable run = () -> {
            for (int attempt = 0; attempt < 3; attempt++) {
                try {
                    Thread.sleep(2000L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return;
                }
                Deal cur = dealRepository.findById(dealId).orElse(null);
                // Первый час уже выплачен (синхронно / scheduler) — не вызывать forceChargePeriod:
                // он обходит rentalNextChargeAt и списывает СЛЕДУЮЩИЙ час сразу (баг ~1–2 мин).
                if (cur != null && cur.isFirstPeriodPaidToLandlord()) {
                    applyHandoverPayoutsIfNeeded(cur);
                    saveHandoverPayoutFlags(cur);
            return;
        }
                clearShortFirstPeriodBackoff(dealId);
                if (rentalRenewalService.forceChargePeriod(dealId)) {
                    Deal paid = dealRepository.findById(dealId).orElse(null);
                    if (paid != null && paid.isFirstPeriodPaidToLandlord()) {
                        applyHandoverPayoutsIfNeeded(paid);
                        saveHandoverPayoutFlags(paid);
                    }
                return;
            }
            }
            log.warn("Urgent first-period payout still pending after retries deal {}", dealId);
        };
        runAfterCommit(dealId, "handover-payout-", run);
    }

    /**
     * Paygine Кубышка не замораживает кошелёк Nadoo — wallet-split там всегда false.
     * После успешного settle (или если холда нет, но рельс paygine) таймер аренды всё равно стартует.
     */
    private boolean payoutHandoverAmount(Deal d, BigDecimal rent, BigDecimal delivery,
                                         String shortTitle, BigDecimal settleAmount) {
        boolean paygine = RentalCardPaymentService.isPaygineRail(d.getPaymentRail());
        if (escrowPaymentService.isEscrowHeld(d.getId())) {
            String kind = rent.compareTo(BigDecimal.ZERO) > 0 ? "p0" : "del";
            boolean settled = paygine
                    ? escrowPaymentService.settleHeldEscrowPriority(d.getId(), d.getLandlordId(), settleAmount, kind)
                    : escrowPaymentService.settleHeldEscrow(d.getId(), d.getLandlordId(), settleAmount, kind);
            if (!settled) {
                log.warn("Escrow settle failed for deal {} (paygine={})", d.getId(), paygine);
                return false;
            }
            if (paygine) {
                return true;
            }
        } else if (paygine) {
            return true;
        }
        return walletService.payLandlordFromRentalFrozenSplit(
                d.getTenantId(), d.getLandlordId(), rent, delivery,
                    d.getId(), d.getRentalListingId(), shortTitle);
    }

    /** Залог зафиксирован (списан / наличка / не требуется). */
    public static boolean isDepositStepComplete(Deal d) {
        if (d == null) {
            return true;
        }
        if (nz(d.getEscrowDepositRub()).compareTo(BigDecimal.ZERO) <= 0) {
            return true;
        }
        String method = d.getDepositMethod() != null ? d.getDepositMethod().trim().toLowerCase() : "";
        if ("none".equals(method)) {
            return true;
        }
        if (d.getDepositConfirmedAt() != null) {
            return true;
        }
        String st = d.getDepositHoldStatus() != null ? d.getDepositHoldStatus().trim().toLowerCase() : "";
        return "held".equals(st) || "captured".equals(st) || "cash_acked".equals(st);
    }

    /** Акт арендатора: для наличных достаточно его ack (арендодатель подтвердит своей кнопкой). */
    public static boolean isDepositReadyForTenantAct(Deal d) {
        if (isDepositStepComplete(d)) {
            return true;
        }
        if (d == null) {
            return false;
        }
        String method = d.getDepositMethod() != null ? d.getDepositMethod().trim().toLowerCase() : "";
        return "cash".equals(method) && d.getDepositCashTenantAckedAt() != null;
    }

    /**
     * После прибытия / осмотра, до актов: зафиксировать залог (platform Debit или cash ack).
     * Холд брони (период) уже прошёл при активации сделки — это отдельный шаг.
     */
    @Transactional
    public DepositConfirmResult confirmDepositStep(UUID dealId, UUID userId, Map<String, Object> body) {
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null || !"rental".equals(d.getDealType()) || !"active".equals(d.getStatus())) {
            return DepositConfirmResult.fail("not_found", "Сделка не найдена");
        }
        if (!userId.equals(d.getTenantId()) && !userId.equals(d.getLandlordId())) {
            return DepositConfirmResult.fail("forbidden", "Только участник сделки");
        }
        if (isDepositStepComplete(d)) {
            return DepositConfirmResult.ok(d, Map.of("already_confirmed", true));
        }
        boolean inInspection = d.getTenantReportedHandoverArrivalAt() != null
                || d.getLandlordHandoverConfirmedAt() != null
                || (!isRentalPickupDeal(d) && d.getLandlordHandoverConfirmedAt() != null);
        if (!inInspection && isRentalPickupDeal(d) && d.getTenantReportedHandoverArrivalAt() == null) {
            return DepositConfirmResult.fail("inspection_required",
                    "Сначала отметьте прибытие («Я на месте»), затем зафиксируйте залог");
        }
        String method = body != null && body.get("method") != null
                ? body.get("method").toString().trim().toLowerCase()
                : "";
        String current = d.getDepositMethod() != null ? d.getDepositMethod().trim().toLowerCase() : "pending";
        if ("platform".equals(current) && !"cash".equals(method)) {
            method = "platform";
        } else if ("cash".equals(method) || "platform".equals(method)) {
            // ok
        } else if ("pending".equals(current)) {
            return DepositConfirmResult.fail("method_required", "Выберите способ залога: platform или cash");
        } else {
            method = current;
        }
        if ("cash".equals(method)) {
            RentalListing listing = d.getRentalListingId() != null
                    ? rentalListingRepository.findById(d.getRentalListingId()).orElse(null) : null;
            boolean cashOk = listing != null
                    && RentalDescriptionMeta.cashDepositAllowed(listing.getDescription());
            boolean cardShort = "card_insufficient".equalsIgnoreCase(
                    d.getDepositHoldStatus() == null ? "" : d.getDepositHoldStatus().trim());
            boolean cashFallback = body != null && Boolean.TRUE.equals(body.get("insufficient_fallback"));
            if (!cashOk && !"cash".equals(current) && !cardShort && !cashFallback) {
                return DepositConfirmResult.fail("cash_deposit_not_allowed",
                        "Наличный залог для этого объявления недоступен");
            }
            Instant now = Instant.now();
            boolean isTenant = userId.equals(d.getTenantId());
            boolean isLandlord = userId.equals(d.getLandlordId());
            // Способ «наличные» выбирает только арендатор; арендодатель только подтверждает получение.
            if (isLandlord) {
                if (!"cash".equals(current) && d.getDepositCashTenantAckedAt() == null) {
                    return DepositConfirmResult.fail("tenant_method_first",
                            "Сначала арендатор подтверждает передачу залога наличными");
                }
                d.setDepositCashLandlordAckedAt(now);
                d.setDepositMethod("cash");
            } else if (isTenant) {
                d.setDepositCashTenantAckedAt(now);
                d.setDepositMethod("cash");
                d.setHoldFeeRub(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
            } else {
                return DepositConfirmResult.fail("forbidden", "Только участник сделки");
            }
            if (!"cash".equals(d.getDepositMethod())) {
                d.setDepositMethod("cash");
            }
            if (d.getHoldFeeRub() == null || isTenant) {
                d.setHoldFeeRub(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
            }
            if (d.getDepositCashTenantAckedAt() != null && d.getDepositCashLandlordAckedAt() != null) {
                d.setDepositHoldStatus("cash_acked");
                d.setDepositConfirmedAt(now);
            } else {
                d.setDepositHoldStatus("pending");
            }
            Deal saved = dealRepository.save(d);
            Map<String, Object> extra = new HashMap<>();
            extra.put("deposit_method", "cash");
            extra.put("tenant_acked", saved.getDepositCashTenantAckedAt() != null);
            extra.put("landlord_acked", saved.getDepositCashLandlordAckedAt() != null);
            extra.put("confirmed", isDepositStepComplete(saved));
            return DepositConfirmResult.ok(saved, extra);
        }
        // platform: списывает только арендатор
        if (!userId.equals(d.getTenantId())) {
            return DepositConfirmResult.fail("tenant_only",
                    "Залог через Nadoo списывает арендатор");
        }
        if (body != null && Boolean.TRUE.equals(body.get("abort_pending"))) {
            escrowPaymentService.abortPendingDepositCharge(d.getId());
            return DepositConfirmResult.ok(dealRepository.findById(dealId).orElse(d),
                    Map.of("aborted", true, "confirmed", false));
        }
        Optional<Map<String, Object>> pay = escrowPaymentService.chargeDepositAtHandover(d);
        // После REQUIRES_NEW charge — сбросить L1 cache, иначе flush внешней TX затрёт held.
        if (entityManager != null) {
            try {
                entityManager.flush();
                entityManager.clear();
            } catch (RuntimeException ignored) {
                /* best-effort */
            }
        }
        d = dealRepository.findById(dealId).orElse(d);
        if (pay.isEmpty()) {
            // B2P мог списать, а ответ оборвался — подтянуть held из БД / order.
            if (d != null && isDepositStepComplete(d)) {
                return DepositConfirmResult.ok(d, Map.of("confirmed", true, "charged", true, "synced_after_empty", true));
            }
            String err = escrowPaymentService.lastPaygineError();
            return DepositConfirmResult.fail("payment_failed",
                    err != null && !err.isBlank() ? err : "Не удалось списать залог");
        }
        Map<String, Object> payMap = pay.get();
        return DepositConfirmResult.ok(d, payMap);
    }

    public record DepositConfirmResult(Deal deal, String error, String message, Map<String, Object> payload) {
        public static DepositConfirmResult ok(Deal deal, Map<String, Object> payload) {
            return new DepositConfirmResult(deal, null, null, payload != null ? payload : Map.of());
        }
        public static DepositConfirmResult fail(String error, String message) {
            return new DepositConfirmResult(null, error, message, Map.of());
        }
        public boolean ok() {
            return error == null;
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
                .filter(DealsService::isDepositReadyForTenantAct)
                .map(d -> {
                    d.setTenantReceiptConfirmedAt(Instant.now());
                    d.setHandoverInspectionEndsAt(null);
                    boolean bothActs = d.getLandlordHandoverConfirmedAt() != null;
                    if (bothActs) {
                        // Доставка: оба акта есть — выплаты в фоне, ответ сразу для таймера аренды.
                        d.setBookingExtensionRequestedAt(null);
                        scheduleHandoverPayoutsAfterCommit(d.getId());
                    }
                    Deal saved = dealRepository.save(d);
                    if (saved.getLandlordId() != null && saved.getRentalListingId() != null) {
                        rentalListingRepository.findById(saved.getRentalListingId()).ifPresent(listing ->
                                notificationService.notifyTenantConfirmedReceipt(
                                        saved.getLandlordId(), saved.getId(), saved.getRentalListingId(), listing.getTitle()));
                    }
                    if (bothActs) {
                        scheduleHandoverActEmailAfterCommit(saved.getId());
                    }
                    return saved;
                });
    }

    /** Получение: самовывоз — после «Я на месте»; доставка — после отправки арендодателем. */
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
        d.setTenantHandoverPhotoUrls(mergePhotoUrls(d.getTenantHandoverPhotoUrls(), urls));
        dealRepository.save(d);
        return true;
    }

    /**
     * Арендатор на месте передачи — запускает окно осмотра (10 мин).
     * Доступно после холда брони (сделка active). Залог списывается уже на осмотре.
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
        return landlordConfirmHandoverTransfer(dealId, landlordId, null);
    }

    @Transactional
    public Optional<Deal> landlordConfirmHandoverTransfer(UUID dealId, UUID landlordId, List<String> photoUrls) {
        List<String> urls = normalizePhotoUrls(photoUrls);
        return dealRepository.findById(dealId)
                .filter(d -> "rental".equals(d.getDealType()))
                .filter(d -> landlordId.equals(d.getLandlordId()))
                .filter(d -> "active".equals(d.getStatus()))
                .filter(d -> d.getLandlordHandoverConfirmedAt() == null)
                .filter(d -> !isRentalPickupDeal(d) || d.getTenantReceiptConfirmedAt() != null)
                .filter(d -> !isRentalPickupDeal(d) || isDepositStepComplete(d))
                .map(d -> {
                    if (!urls.isEmpty()) {
                        d.setPickupPhotoUrls(mergePhotoUrls(d.getPickupPhotoUrls(), urls));
                    }
                    Instant t = Instant.now();
                    d.setLandlordHandoverConfirmedAt(t);
                    if (!isRentalPickupDeal(d) && d.getHandoverInspectionEndsAt() == null
                            && d.getTenantReceiptConfirmedAt() == null) {
                        d.setHandoverInspectionEndsAt(t.plus(HANDOVER_INSPECTION_MINUTES, ChronoUnit.MINUTES));
                    }
                    boolean bothActs = d.getTenantReceiptConfirmedAt() != null;
                    if (bothActs) {
                        // Самовывоз: акт арендодателя закрывает осмотр; Paygine — после commit.
                        d.setHandoverInspectionEndsAt(null);
                        d.setBookingExtensionRequestedAt(null);
                        scheduleHandoverPayoutsAfterCommit(d.getId());
                    }
                    Deal saved = dealRepository.save(d);
                    if (saved.getTenantId() != null && saved.getRentalListingId() != null) {
                        rentalListingRepository.findById(saved.getRentalListingId()).ifPresent(listing ->
                                notificationService.notifyLandlordHandoverConfirmed(
                                        saved.getTenantId(), saved.getId(), saved.getRentalListingId(), listing.getTitle()));
                    }
                    if (bothActs) {
                        scheduleHandoverActEmailAfterCommit(saved.getId());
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
                        || d.getLandlordHandoverConfirmedAt() != null
                        || d.getTenantReceiptConfirmedAt() != null)
                .filter(d -> !isRentalHandoverPayoutComplete(d));
        if (opt.isEmpty()) {
            return false;
        }
        Deal d = opt.get();
        List<String> cur = d.getInspectionPhotoUrls() != null
                ? new ArrayList<>(d.getInspectionPhotoUrls()) : new ArrayList<>();
        d.setInspectionPhotoUrls(mergePhotoUrls(cur, urls));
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
        d.setPickupPhotoUrls(mergePhotoUrls(d.getPickupPhotoUrls(), urls));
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
        Optional<Deal> opt = dealRepository.findById(dealId)
                .filter(d -> "rental".equals(d.getDealType()))
                .filter(d -> userId.equals(d.getTenantId()));
        if (opt.isEmpty()) {
            return false;
        }
        Deal d = opt.get();
        // Уже ждём осмотр — идемпотентно (после гонки stale-save UI мог снова показать «Завершить»).
        if ("return_requested".equals(d.getStatus())) {
            if (!urls.isEmpty()) {
                d.setReturnPhotoUrls(mergePhotoUrls(d.getReturnPhotoUrls(), urls));
            }
            if (note != null && !note.isBlank()) {
                d.setReturnNote(note.trim());
            }
            if (d.getReturnRequestedAt() == null) {
                d.setReturnRequestedAt(Instant.now());
            }
            d.setRentalNextChargeAt(null);
            dealRepository.save(d);
            return true;
        }
        if (!"active".equals(d.getStatus())) {
            return false;
        }
        if (!d.isFirstPeriodPaidToLandlord()
                && (d.getLandlordHandoverConfirmedAt() == null || d.getTenantReceiptConfirmedAt() == null)) {
            return false;
        }
        d.setReturnPhotoUrls(mergePhotoUrls(d.getReturnPhotoUrls(), urls));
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
    }

    /** Арендодатель подтверждает возврат после осмотра. */
    public record AcceptReturnResult(Deal deal, String error, String message) {
        static AcceptReturnResult ok(Deal deal) {
            return new AcceptReturnResult(deal, null, null);
        }
        static AcceptReturnResult fail(String error, String message) {
            return new AcceptReturnResult(null, error, message);
        }
    }

    @Transactional
    public AcceptReturnResult acceptRentalReturn(UUID dealId, UUID userId, List<String> landlordPhotoUrls,
                                                 String depositReturnMode) {
        List<String> urls = normalizePhotoUrls(landlordPhotoUrls);
        Optional<Deal> opt = dealRepository.findById(dealId)
                .filter(d -> "rental".equals(d.getDealType()))
                .filter(d -> userId.equals(d.getLandlordId()))
                .filter(d -> "return_requested".equals(d.getStatus()));
        if (opt.isEmpty()) {
            return AcceptReturnResult.fail("forbidden_or_invalid_state",
                    "Доступно только арендодателю при статусе «ожидает возврата»");
        }
        Deal d = opt.get();
                    if (!urls.isEmpty()) {
            List<String> cur = d.getLandlordReturnPhotoUrls() != null
                    ? new ArrayList<>(d.getLandlordReturnPhotoUrls()) : new ArrayList<>();
            d.setLandlordReturnPhotoUrls(mergePhotoUrls(cur, urls));
        }
        Optional<String> block = depositPenaltyService.blockReturnAct(d, depositReturnMode);
        if (block.isPresent()) {
            return AcceptReturnResult.fail("deposit_return", block.get());
        }
        d.setRentalNextChargeAt(null);
        d = dealRepository.save(d);
        // Сначала аренда + комиссия из копилки (пока в ней ещё лежит залог и его резерв корректен),
        // потом возврат залога — иначе reservedInPiggy «съедает» сумму аренды после refund.
        repairPaygineKubyshkaSplit(d);
        syncDealAfterNestedPaygineTx(d);
        // После сбоя туннеля/токена деньги могли уже уйти (settled_gross / p0), а флаг ещё false.
        if (!d.isFirstPeriodPaidToLandlord()
                && d.getLandlordHandoverConfirmedAt() != null
                && d.getTenantReceiptConfirmedAt() != null
                && RentalCardPaymentService.isPaygineRail(d.getPaymentRail())) {
            BigDecimal need = nz(d.getEscrowFirstPeriodRub());
            boolean settledEnough = need.compareTo(BigDecimal.ZERO) > 0
                    && nz(escrowPaymentService.settledGrossRub(d.getId())).compareTo(need) >= 0;
            if (settledEnough || escrowPaymentService.isPaygineP0Settled(d.getId())) {
                rentalRenewalService.forceChargePeriod(d.getId());
                syncDealAfterNestedPaygineTx(d);
            }
        }
        if (!d.isFirstPeriodPaidToLandlord()
                && d.getLandlordHandoverConfirmedAt() != null
                && d.getTenantReceiptConfirmedAt() != null
                && RentalCardPaymentService.isPaygineRail(d.getPaymentRail())) {
            String err = escrowPaymentService.lastPaygineError();
            String hint = err != null && !err.isBlank() ? (" " + err.trim()) : "";
            String low = hint.toLowerCase();
            String advice;
            if (low.contains("недоступен") || low.contains("connect") || low.contains("отложен")
                    || low.contains("минуту") || low.contains("tunnel") || low.contains("cooldown")
                    || low.contains("busy") || low.contains("занят") || low.contains("интерактивн")) {
                advice = " Платёжный шлюз временно недоступен — подождите минуту и повторите подтверждение возврата.";
            } else if (low.contains("токен") || low.contains("token") || low.contains("171")) {
                advice = " Токен карты арендодателя устарел — привяжите карту или СБП заново в кошельке и повторите.";
            } else {
                advice = " Проверьте карту или СБП арендодателя в кошельке и повторите подтверждение возврата.";
            }
            return AcceptReturnResult.fail("landlord_payout",
                    "Не удалось перечислить аренду арендодателю." + hint + advice);
        }
        Optional<String> settleErr = depositPenaltyService.settleDepositOnReturn(d, depositReturnMode);
        if (settleErr.isPresent()) {
            return AcceptReturnResult.fail("deposit_settle", settleErr.get());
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
        sendReturnActOnce(saved);
        repairPaygineKubyshkaSplit(saved);
        return AcceptReturnResult.ok(saved);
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

    /** Арендатор закрыл форму Best2Pay без оплаты — снять бронь и освободить объявление. */
    @Transactional
    public Optional<Deal> abandonUnpaidRentalBooking(UUID dealId, UUID userId) {
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null || !"rental".equals(d.getDealType())) {
            return Optional.empty();
        }
        if (userId == null || !userId.equals(d.getTenantId())) {
            return Optional.empty();
        }
        if (!List.of("pending_escrow", "draft", "pending_payment").contains(d.getStatus())) {
            return Optional.empty();
        }
        if ("pending_escrow".equals(d.getStatus())) {
            if (!escrowPaymentService.cancelUnpaidPendingEscrow(d, "Оплата не завершена")) {
                return dealRepository.findById(dealId).filter(x -> "cancelled".equals(x.getStatus()));
            }
            return dealRepository.findById(dealId);
        }
        if (rentalCardPaymentService.cancelAbandonedPendingBooking(d, "Оплата не завершена")) {
            return dealRepository.findById(dealId);
        }
        return Optional.empty();
    }

    /**
     * Отмена активной аренды до зачисления первого периода арендодателю.
     * Самовывоз и доставка одинаково: арендатор — первые 60 мин (0–10 без штрафа, 11–60 — до 50% периода с арендодателя);
     * арендодатель — только первые 10 мин без штрафа.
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

            boolean isTenant = userId.equals(d.getTenantId());
            boolean isLandlord = d.getLandlordId() != null && userId.equals(d.getLandlordId());
            if (!isTenant && !isLandlord) {
                return Optional.empty();
            }
        Instant start = rentalBookingClockStart(d);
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
            BigDecimal periodBase = nz(d.getEscrowFirstPeriodRub());
            Integer dur = d.getRentalDurationDays();
            if (dur != null && dur > 1 && "daily".equals(d.getRentalPeriodMode())) {
                periodBase = periodBase.divide(BigDecimal.valueOf(dur), 2, RoundingMode.HALF_UP);
            }
            penalty = financeProperties.cancellationPenaltyOf(periodBase);
        }
        String cancelKind = pickup ? "самовывоз" : "доставка";
        BigDecimal refund = escrowPaymentService.tenantRefundOnCancelRub(d, penalty);
        boolean paygine = RentalCardPaymentService.isPaygineRail(d.getPaymentRail());
        if (!paygine) {
            if (!escrowPaymentService.refundHeldEscrow(d.getId(), refund, "Отмена аренды (" + cancelKind + ")")) {
                log.warn("Escrow refund pending after {} cancel deal {}", cancelKind, d.getId());
            }
        }
        boolean walletOk = walletService.releaseRentalEscrowFullRefundToTenant(
                d.getTenantId(), refund, d.getId(), d.getRentalListingId(), "Отмена сделки (" + cancelKind + ")");
        if (!walletOk && !paygine) {
                return Optional.empty();
            }
            if (penalty.compareTo(BigDecimal.ZERO) > 0) {
                d.setTaskCancelPenaltyRub(penalty);
                penaltyCharged = penalty;
            } else {
                d.setTaskCancelPenaltyRub(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        }

        d.setStatus("cancelled");
        d.setCompletedAt(Instant.now());
        d.setBookingFreeUntilAt(null);
        d.setRentalNextChargeAt(null);
        d.setHandoverInspectionEndsAt(null);
        Deal saved = dealRepository.save(d);
        if (isTenant && penaltyCharged.compareTo(BigDecimal.ZERO) > 0) {
            recordTenantRentalPenaltyStrike(
                    saved,
                    UserDisciplineEvent.REASON_TENANT_CANCEL_WITH_PENALTY,
                    "Отмена аренды арендатором со штрафом");
        }
        rentalListingAvailabilityService.reopenIfIdle(saved.getRentalListingId());
        if (paygine) {
            schedulePaygineCancelSettlement(saved.getId());
        }

        rentalListingRepository.findById(saved.getRentalListingId()).ifPresent(listing ->
                notificationService.notifyRentalDealCancelled(
                        saved.getTenantId(), saved.getLandlordId(), saved.getId(),
                        saved.getRentalListingId(), pickup, listing.getTitle()));

        return Optional.of(new RentalCancelOutcome(saved, penaltyCharged));
    }

    /** Возврат Кубышки после commit, чтобы кнопка отмены не ждала Paygine. */
    private void schedulePaygineCancelSettlement(UUID dealId) {
        if (dealId == null) {
            return;
        }
        Runnable run = () -> escrowPaymentService.settlePaygineCancelKeepFeesAndRefundAsync(dealId);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    run.run();
                }
            });
        } else {
            run.run();
        }
    }

    /**
     * Запрос продлить бесплатную бронь до передачи вещи.
     * Самовывоз — арендатор (дорога на встречу); доставка — арендодатель (время на привоз).
     */
    @Transactional
    public Optional<Deal> requestBookingExtension(UUID dealId, UUID userId) {
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null) return Optional.empty();
        if (!"rental".equals(d.getDealType()) || !"active".equals(d.getStatus())) return Optional.empty();
        if (d.isFirstPeriodPaidToLandlord()) return Optional.empty();
        if (d.getBookingFreeUntilAt() == null) return Optional.empty();
        boolean pickup = isRentalPickupDeal(d);
        if (pickup) {
            if (d.getTenantId() == null || !d.getTenantId().equals(userId)) return Optional.empty();
        } else {
            if (d.getLandlordId() == null || !d.getLandlordId().equals(userId)) return Optional.empty();
            if (d.getLandlordHandoverConfirmedAt() != null) return Optional.empty();
        }
        if (d.getBookingExtensionRequestedAt() != null) return Optional.of(d);
        d.setBookingExtensionRequestedAt(Instant.now());
        Deal saved = dealRepository.save(d);
        if (saved.getTenantId() != null && saved.getLandlordId() != null && saved.getRentalListingId() != null) {
            rentalListingRepository.findById(saved.getRentalListingId()).ifPresent(listing ->
                    notificationService.notifyBookingExtensionRequested(
                            saved.getTenantId(), saved.getLandlordId(), saved.getId(), saved.getRentalListingId(),
                            listing.getTitle(), pickup));
        }
        return Optional.of(saved);
    }

    /**
     * Вторая сторона продлевает бесплатную бронь на 30/60/90 минут после запроса.
     * Самовывоз — арендодатель; доставка — арендатор.
     */
    @Transactional
    public Optional<Deal> extendBookingFreeWindow(UUID dealId, UUID userId, int minutes) {
        final int MAX_TOTAL_EXTENSION_MINUTES = 180;
        if (minutes != 30 && minutes != 60 && minutes != 90) return Optional.empty();
        Deal d = dealRepository.findById(dealId).orElse(null);
        if (d == null) return Optional.empty();
        if (!"rental".equals(d.getDealType()) || !"active".equals(d.getStatus())) return Optional.empty();
        if (d.isFirstPeriodPaidToLandlord()) return Optional.empty();
        boolean pickup = isRentalPickupDeal(d);
        if (pickup) {
            if (d.getLandlordId() == null || !d.getLandlordId().equals(userId)) return Optional.empty();
        } else {
            if (d.getTenantId() == null || !d.getTenantId().equals(userId)) return Optional.empty();
        }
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
                            saved.getTenantId(), saved.getLandlordId(), saved.getId(), saved.getRentalListingId(),
                            minutes, listing.getTitle(), pickup));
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

    public static final int MAX_DEAL_PHOTOS = 10;

    private static List<String> normalizePhotoUrls(List<String> photoUrls) {
        if (photoUrls == null) return List.of();
        List<String> out = new ArrayList<>();
        for (String raw : photoUrls) {
            String s = raw != null ? raw.trim() : "";
            if (s.isEmpty() || out.contains(s)) {
                continue;
            }
            out.add(s);
            if (out.size() >= MAX_DEAL_PHOTOS) {
                break;
            }
        }
        return out;
    }

    private static List<String> mergePhotoUrls(List<String> existing, List<String> incoming) {
        List<String> out = new ArrayList<>();
        if (existing != null) {
            out.addAll(normalizePhotoUrls(existing));
        }
        for (String s : normalizePhotoUrls(incoming)) {
            if (!out.contains(s)) {
                out.add(s);
            }
            if (out.size() >= MAX_DEAL_PHOTOS) {
                break;
            }
        }
        return out;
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

    private Instant rentalBookingClockStart(Deal d) {
        if (d.getBookingFreeUntilAt() != null) {
            return d.getBookingFreeUntilAt().minus(60, ChronoUnit.MINUTES);
        }
        return d.getStartedAt();
    }

    private boolean isParticipant(Deal d, UUID userId) {
        return userId.equals(d.getTenantId()) || userId.equals(d.getLandlordId())
                || userId.equals(d.getCustomerId()) || userId.equals(d.getExecutorId());
    }
}
