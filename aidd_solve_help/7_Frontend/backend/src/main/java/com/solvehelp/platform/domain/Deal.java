package com.solvehelp.platform.domain;

import jakarta.persistence.*;
import lombok.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "deals")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Deal {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "deal_type", nullable = false, length = 20)
    private String dealType;

    @Column(nullable = false, length = 30)
    private String status;

    @Column(name = "rental_listing_id")
    private UUID rentalListingId;

    @Column(name = "task_listing_id")
    private UUID taskListingId;

    @Column(name = "tenant_id")
    private UUID tenantId;

    @Column(name = "landlord_id")
    private UUID landlordId;

    @Column(name = "customer_id")
    private UUID customerId;

    @Column(name = "executor_id")
    private UUID executorId;

    @Column(name = "chat_id")
    private UUID chatId;

    @Column(name = "started_at")
    private Instant startedAt;

    /**
     * Конец бесплатного окна брони (60 минут с активации сделки).
     * Зачисление арендодателю за первый период и доставку — только после передачи вещи арендатору.
     * Если окно (плюс льготное время) истекло и передача не началась — бронь автоотменяется
     * с полным возвратом заморозки арендатору.
     */
    @Column(name = "booking_free_until_at")
    private Instant bookingFreeUntilAt;

    /** Арендатор попросил продлить бесплатную бронь (ожидает решения арендодателя). */
    @Column(name = "booking_extension_requested_at")
    private Instant bookingExtensionRequestedAt;

    /** Суммарно добавлено минут бесплатной брони арендодателем (для аудита/ограничений). */
    @Column(name = "booking_extension_total_minutes", nullable = false)
    @Builder.Default
    private int bookingExtensionTotalMinutes = 0;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "yookassa_payment_id", length = 100)
    private String yookassaPaymentId;

    /** Фото при передаче вещи арендатору (URL, из Supabase Storage или внешние). */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "pickup_photo_urls", columnDefinition = "jsonb")
    private List<String> pickupPhotoUrls;

    /** Фото при передаче вещи, загруженные арендатором (до подтверждения арендодателя). */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "tenant_handover_photo_urls", columnDefinition = "jsonb")
    private List<String> tenantHandoverPhotoUrls;

    /** Арендатор на месте передачи — запускает окно осмотра 10 мин. */
    @Column(name = "tenant_reported_handover_arrival_at")
    private Instant tenantReportedHandoverArrivalAt;

    /** Арендатор подтвердил получение и подписал акт (до передачи арендодателем). */
    @Column(name = "tenant_receipt_confirmed_at")
    private Instant tenantReceiptConfirmedAt;

    /** Арендодатель подтвердил передачу и подписал акт — после этого перечисляется период и стартует аренда. */
    @Column(name = "landlord_handover_confirmed_at")
    private Instant landlordHandoverConfirmedAt;

    /**
     * Конец 10-минутного окна осмотра после «Я на месте».
     * По истечении — автоподтверждение получения арендатором (без списания до акта арендодателя).
     */
    @Column(name = "handover_inspection_ends_at")
    private Instant handoverInspectionEndsAt;

    /** Фото дефектов / осмотра при выдаче (арендатор, после передачи арендодателем). */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "inspection_photo_urls", columnDefinition = "jsonb")
    private List<String> inspectionPhotoUrls;

    /** Фото при возврате от арендатора. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "return_photo_urls", columnDefinition = "jsonb")
    private List<String> returnPhotoUrls;

    @Column(name = "return_note", columnDefinition = "TEXT")
    private String returnNote;

    @Column(name = "return_requested_at")
    private Instant returnRequestedAt;

    /** Фото осмотра при возврате (арендодатель, при приёмке вещи). */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "landlord_return_photo_urls", columnDefinition = "jsonb")
    private List<String> landlordReturnPhotoUrls;

    /** Фото выполнения задания (исполнитель) — URL (Supabase Storage или внешние). */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "task_completion_photo_urls", columnDefinition = "jsonb")
    private List<String> taskCompletionPhotoUrls;

    /** Начало окна «время на дорогу» (обычно автоматически при назначении исполнителя). */
    @Column(name = "task_travel_started_at")
    private Instant taskTravelStartedAt;

    /** Конец окна на дорогу (по умолчанию 60 минут с начала). */
    @Column(name = "task_travel_free_until_at")
    private Instant taskTravelFreeUntilAt;

    /** Исполнитель нажал «Приступить к выполнению» / «Я уже у заказчика» — ждём подтверждения заказчика. */
    @Column(name = "task_executor_reported_arrival_at")
    private Instant taskExecutorReportedArrivalAt;

    /** Заказчик подтвердил прибытие — официальный старт работы у заказчика; можно отмечать выполнение. */
    @Column(name = "task_execution_started_at")
    private Instant taskExecutionStartedAt;

    @Column(name = "customer_identity_confirmed_at")
    private Instant customerIdentityConfirmedAt;

    @Column(name = "executor_identity_confirmed_at")
    private Instant executorIdentityConfirmedAt;

    /** Исполнитель попросил увеличить время на дорогу (ожидает решения заказчика). */
    @Column(name = "task_travel_extension_requested_at")
    private Instant taskTravelExtensionRequestedAt;

    /** Сколько минут всего добавлено к окну на дорогу (лимит 180, как в аренде). */
    @Column(name = "task_travel_extension_total_minutes", nullable = false)
    @Builder.Default
    private int taskTravelExtensionTotalMinutes = 0;

    /** Штраф (руб.) при отмене исполнителем после начала поездки (для отображения/аудита). */
    @Column(name = "task_cancel_penalty_rub", precision = 12, scale = 2)
    private BigDecimal taskCancelPenaltyRub;

    /** Комментарий исполнителя при отмене задания по несоответствию описанию (без штрафа). */
    @Column(name = "task_mismatch_cancel_comment", columnDefinition = "TEXT")
    private String taskMismatchCancelComment;

    /** Фото/видео с места при отмене по несоответствию описанию. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "task_mismatch_cancel_media_urls", columnDefinition = "jsonb")
    private List<String> taskMismatchCancelMediaUrls;

    /** daily | hourly */
    @Column(name = "rental_period_mode", length = 16)
    private String rentalPeriodMode;

    /** pickup | delivery_city | delivery_out_of_city */
    @Column(name = "delivery_choice", length = 32)
    private String deliveryChoice;

    @Column(name = "delivery_fee_rub", precision = 12, scale = 2)
    @Builder.Default
    private BigDecimal deliveryFeeRub = BigDecimal.ZERO;

    @Column(name = "buyout_requested", nullable = false)
    @Builder.Default
    private boolean buyoutRequested = false;

    @Column(name = "first_period_paid_to_landlord", nullable = false)
    @Builder.Default
    private boolean firstPeriodPaidToLandlord = false;

    /** Доставка перечислена арендодателю (после фактической передачи вещи арендатору). */
    @Column(name = "delivery_fee_paid_to_landlord", nullable = false)
    @Builder.Default
    private boolean deliveryFeePaidToLandlord = false;

    @Column(name = "escrow_deposit_rub", precision = 12, scale = 2)
    private BigDecimal escrowDepositRub;

    @Column(name = "escrow_first_period_rub", precision = 12, scale = 2)
    private BigDecimal escrowFirstPeriodRub;

    /** Заморозка при брони: залог + первый период + доставка (если есть). */
    @Column(name = "total_amount_rub", precision = 12, scale = 2)
    private BigDecimal totalAmountRub;

    /** Следующее автосписание продления аренды (почасовая / посуточная) с доступного баланса арендатора. */
    @Column(name = "rental_next_charge_at")
    private Instant rentalNextChargeAt;

    // --- Спор по сделке ---

    /** Когда открыт спор (статус сделки = dispute, средства заморожены до решения админа). */
    @Column(name = "dispute_opened_at")
    private Instant disputeOpenedAt;

    /** Кто открыл спор (участник сделки). */
    @Column(name = "dispute_opened_by")
    private UUID disputeOpenedBy;

    /** Причина спора, указанная участником. */
    @Column(name = "dispute_reason", columnDefinition = "TEXT")
    private String disputeReason;

    /** Статус сделки до открытия спора (для возврата при отклонении спора). */
    @Column(name = "status_before_dispute", length = 30)
    private String statusBeforeDispute;

    /** Когда спор решён админом. */
    @Column(name = "dispute_resolved_at")
    private Instant disputeResolvedAt;

    /** Решение по спору: in_favor_of_initiator | in_favor_of_respondent | rejected. */
    @Column(name = "dispute_resolution", length = 40)
    private String disputeResolution;

    /** Комментарий админа к решению спора. */
    @Column(name = "dispute_resolution_comment", columnDefinition = "TEXT")
    private String disputeResolutionComment;

    // --- Подписание договора аренды (ПЭП) ---

    /** Арендатор подписал договор аренды (ПЭП). */
    @Column(name = "contract_signed_tenant_at")
    private Instant contractSignedTenantAt;

    /** Арендодатель подписал договор аренды (ПЭП). */
    @Column(name = "contract_signed_landlord_at")
    private Instant contractSignedLandlordAt;

    /**
     * Рельс оплаты аренды: card_hold (≤7 дней, ЮKassa: аренда списание + залог холд)
     * или sber_safe (&gt;7 дней, безопасные сделки Сбера).
     */
    @Column(name = "payment_rail", length = 32)
    private String paymentRail;

    /** Заявленная длительность аренды в днях (для выбора рельса). */
    @Column(name = "rental_duration_days")
    private Integer rentalDurationDays;

    @Column(name = "rent_payment_id", length = 100)
    private String rentPaymentId;

    @Column(name = "deposit_hold_payment_id", length = 100)
    private String depositHoldPaymentId;

    /** pending | succeeded | failed */
    @Column(name = "rent_payment_status", length = 32)
    private String rentPaymentStatus;

    /** none | pending | held | cash_acked | canceled | captured | failed */
    @Column(name = "deposit_hold_status", length = 32)
    private String depositHoldStatus;

    /** Арендатор отметил получение наличного залога на встрече. */
    @Column(name = "deposit_cash_tenant_acked_at")
    private Instant depositCashTenantAckedAt;

    /** Арендодатель отметил получение наличного залога на встрече. */
    @Column(name = "deposit_cash_landlord_acked_at")
    private Instant depositCashLandlordAckedAt;

    /** Залог зафиксирован (карта списана или наличка подтверждена обеими сторонами). */
    @Column(name = "deposit_confirmed_at")
    private Instant depositConfirmedAt;

    /** Последний успешный платёж автопродления (идемпотентность webhook). */
    @Column(name = "rental_last_renewal_payment_id", length = 100)
    private String rentalLastRenewalPaymentId;

    /** Платёж продления в ожидании (pending) — не создавать второй. */
    @Column(name = "rental_pending_renewal_payment_id", length = 100)
    private String rentalPendingRenewalPaymentId;

    /** platform | cash | pending | none — способ залога (pending = выбрать на акте). */
    @Column(name = "deposit_method", length = 16)
    private String depositMethod;

    @Column(name = "guest_fee_rub", precision = 12, scale = 2)
    private BigDecimal guestFeeRub;

    @Column(name = "host_fee_rub", precision = 12, scale = 2)
    private BigDecimal hostFeeRub;

    @Column(name = "hold_fee_rub", precision = 12, scale = 2)
    private BigDecimal holdFeeRub;

    @Column(name = "deposit_hold_fee_payment_id", length = 100)
    private String depositHoldFeePaymentId;

    /** pending | succeeded | skipped | failed */
    @Column(name = "deposit_hold_fee_status", length = 32)
    private String depositHoldFeeStatus;

    /** Арендатор подтвердил готовность подписать доп. документы на встрече. */
    @Column(name = "meetup_extra_docs_accepted", nullable = false)
    @Builder.Default
    private boolean meetupExtraDocsAccepted = false;

    /** Арендатор нажал «Ознакомлен» с правилами отмены до оплаты. */
    @Column(name = "cancel_terms_accepted", nullable = false)
    @Builder.Default
    private boolean cancelTermsAccepted = false;

    /** Скрыть завершённую сделку из списков арендодателя / заказчика. */
    @Column(name = "hidden_from_landlord_list", nullable = false)
    @Builder.Default
    private boolean hiddenFromLandlordList = false;

    /** Скрыть завершённую сделку из списков арендатора / исполнителя. */
    @Column(name = "hidden_from_tenant_list", nullable = false)
    @Builder.Default
    private boolean hiddenFromTenantList = false;
}
