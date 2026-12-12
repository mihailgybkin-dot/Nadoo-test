package com.solvehelp.platform.repository;

import com.solvehelp.platform.domain.Deal;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface DealRepository extends JpaRepository<Deal, UUID> {
    List<Deal> findByTenantIdAndDealType(UUID tenantId, String dealType);

    List<Deal> findByLandlordId(UUID landlordId);

    List<Deal> findByExecutorId(UUID executorId);

    List<Deal> findByTenantIdOrLandlordIdOrCustomerIdOrExecutorId(UUID t, UUID l, UUID c, UUID e);
    List<Deal> findByTaskListingId(UUID taskListingId);
    Optional<Deal> findFirstByTaskListingIdOrderByStartedAtDesc(UUID taskListingId);

    Optional<Deal> findFirstByRentalListingIdOrderByStartedAtDesc(UUID rentalListingId);

    List<Deal> findByRentalListingId(UUID rentalListingId);

    List<Deal> findByRentalListingIdAndStatusIn(UUID rentalListingId, Collection<String> statuses);

    boolean existsByTaskListingIdAndStatusIn(UUID taskListingId, Collection<String> statuses);

    boolean existsByRentalListingIdAndStatusIn(UUID rentalListingId, Collection<String> statuses);

    @Query("SELECT CASE WHEN COUNT(d) > 0 THEN true ELSE false END FROM Deal d WHERE d.rentalListingId = :rid "
            + "AND (d.tenantId = :uid OR d.landlordId = :uid)")
    boolean isUserInRentalDeal(@Param("rid") UUID rentalListingId, @Param("uid") UUID userId);

    @Query("SELECT d FROM Deal d WHERE d.dealType = 'rental' AND d.status = 'active' "
            + "AND d.rentalNextChargeAt IS NOT NULL AND d.rentalNextChargeAt <= :before")
    List<Deal> findRentalActiveDueRenewal(@Param("before") Instant before);

    /** Истекло окно осмотра 10 мин — автоподтверждение получения арендатором. */
    @Query("SELECT d FROM Deal d WHERE d.dealType = 'rental' AND d.status = 'active' "
            + "AND d.handoverInspectionEndsAt IS NOT NULL AND d.handoverInspectionEndsAt <= :now "
            + "AND d.tenantReceiptConfirmedAt IS NULL")
    List<Deal> findRentalActiveHandoverInspectionTimedOut(@Param("now") Instant now);

    /** Исполнитель назначен, но не нажал «Приступить» вовремя. */
    @Query("SELECT d FROM Deal d WHERE d.dealType = 'task' AND d.executorId IS NOT NULL "
            + "AND d.taskTravelStartedAt IS NULL AND d.startedAt IS NOT NULL "
            + "AND d.status IN ('draft','active') AND d.startedAt <= :before")
    List<Deal> findTaskDealsStartTimedOut(@Param("before") Instant before);

    /** Окно на дорогу истекло, исполнитель не сообщил о прибытии. */
    @Query("SELECT d FROM Deal d WHERE d.dealType = 'task' AND d.executorId IS NOT NULL "
            + "AND d.taskTravelStartedAt IS NOT NULL AND d.taskTravelFreeUntilAt IS NOT NULL "
            + "AND d.taskExecutorReportedArrivalAt IS NULL "
            + "AND d.status IN ('draft','active') AND d.taskTravelFreeUntilAt <= :now")
    List<Deal> findTaskDealsTravelTimedOut(@Param("now") Instant now);

    /**
     * Задание: исполнитель назначен, окно на дорогу ещё не открыто, но с момента {@code startedAt}
     * прошло не меньше льготы — пора автоматически открыть таймер дороги.
     */
    @Query("SELECT d FROM Deal d WHERE d.dealType = 'task' AND d.executorId IS NOT NULL "
            + "AND d.taskTravelStartedAt IS NULL AND d.startedAt IS NOT NULL "
            + "AND d.status IN ('draft','active') "
            + "AND d.startedAt <= :eligibleBefore")
    List<Deal> findTaskDealsEligibleToOpenTravel(@Param("eligibleBefore") Instant eligibleBefore);

    /**
     * Бронь аренды: бесплатное окно (+льготное время) истекло, акт передачи арендодателем
     * не подтверждён — кандидат на автоотмену (в т.ч. «Я на месте» без залога / зависание).
     */
    @Query("SELECT d FROM Deal d WHERE d.dealType = 'rental' AND d.status = 'active' "
            + "AND d.firstPeriodPaidToLandlord = false "
            + "AND d.bookingFreeUntilAt IS NOT NULL AND d.bookingFreeUntilAt <= :cutoff "
            + "AND d.tenantReceiptConfirmedAt IS NULL "
            + "AND d.landlordHandoverConfirmedAt IS NULL "
            + "AND d.bookingExtensionRequestedAt IS NULL")
    List<Deal> findRentalBookingsExpiredWithoutHandover(@Param("cutoff") Instant cutoff);

    /** Оба акта подписаны, но первый период ещё не отмечен — зависшая выплата/таймер. */
    @Query("SELECT d FROM Deal d WHERE d.dealType = 'rental' AND d.status = 'active' "
            + "AND d.firstPeriodPaidToLandlord = false "
            + "AND d.landlordHandoverConfirmedAt IS NOT NULL "
            + "AND d.tenantReceiptConfirmedAt IS NOT NULL")
    List<Deal> findRentalActiveBothActsWithoutPayout();

    @Query("SELECT d FROM Deal d WHERE d.dealType = 'rental' "
            + "AND d.status IN ('active', 'return_requested') "
            + "AND d.firstPeriodPaidToLandlord = false "
            + "AND d.landlordHandoverConfirmedAt IS NOT NULL "
            + "AND d.tenantReceiptConfirmedAt IS NOT NULL")
    List<Deal> findRentalActiveAwaitingFirstPeriod();

    /**
     * Свежие закрытые Paygine-сделки с leftover — дожим SDPurchase комиссий/чеков (не старше 2 суток).
     */
    @Query("SELECT d FROM Deal d, DealEscrow e WHERE e.dealId = d.id "
            + "AND d.dealType = 'rental' AND d.status = 'completed' "
            + "AND d.firstPeriodPaidToLandlord = true "
            + "AND d.completedAt IS NOT NULL AND d.completedAt >= :since "
            + "AND (d.paymentRail = 'paygine' OR d.paymentRail = 'paygine_sbp') "
            + "AND (COALESCE(e.amountRub, 0) - COALESCE(e.settledGrossRub, 0) - COALESCE(e.refundedGrossRub, 0)) >= 0.01 "
            + "ORDER BY d.completedAt DESC")
    List<Deal> findCompletedPaygineWithEscrowLeftover(@Param("since") Instant since);

    long countByStatus(String status);

    List<Deal> findByStatus(String status);

    @Query("SELECT d FROM Deal d WHERE d.dealType = 'rental' AND d.paymentRail = :rail "
            + "AND d.status IN ('pending_payment', 'draft') "
            + "AND (d.rentPaymentStatus IS NULL OR d.rentPaymentStatus = 'pending' OR d.rentPaymentStatus = 'canceled') "
            + "AND d.startedAt IS NOT NULL AND d.startedAt <= :cutoff")
    List<Deal> findAbandonedCardHoldPendingPayments(@Param("rail") String rail, @Param("cutoff") Instant cutoff);

    /** Неоплаченный эскроу (форма Best2Pay закрыта / оплата не прошла) — объявление снова должно быть свободно. */
    @Query("SELECT d FROM Deal d WHERE d.dealType = 'rental' AND d.status = 'pending_escrow' "
            + "AND d.startedAt IS NOT NULL AND d.startedAt <= :cutoff")
    List<Deal> findAbandonedPendingEscrow(@Param("cutoff") Instant cutoff);

    /**
     * Неоплаченная публикация задания: холд так и не прошёл, исполнитель ещё не выбран.
     * Такие сделки иначе вечно висят в «Активных» с listing_status=pending_payment.
     */
    @Query("SELECT d FROM Deal d WHERE d.dealType = 'task' AND d.status = 'pending_escrow' "
            + "AND d.executorId IS NULL AND d.taskListingId IS NOT NULL "
            + "AND d.startedAt IS NOT NULL AND d.startedAt <= :cutoff")
    List<Deal> findAbandonedTaskPublishPendingEscrow(@Param("cutoff") Instant cutoff);

    /**
     * Card-hold deals with pending rent or deposit-hold-fee payment older than cutoff (startedAt).
     */
    @Query("SELECT d FROM Deal d WHERE d.paymentRail = :rail "
            + "AND (d.rentPaymentStatus = 'pending' OR d.depositHoldFeeStatus = 'pending') "
            + "AND d.startedAt IS NOT NULL AND d.startedAt <= :cutoff "
            + "AND d.status NOT IN ('completed', 'cancelled')")
    List<Deal> findCardHoldPaymentStuck(@Param("rail") String rail, @Param("cutoff") Instant cutoff);

    @Query("SELECT COUNT(d) FROM Deal d WHERE d.status NOT IN ('completed', 'cancelled') "
            + "AND (d.tenantId = :uid OR d.landlordId = :uid OR d.customerId = :uid OR d.executorId = :uid)")
    long countOpenDealsForUser(@Param("uid") UUID userId);

    @Query("SELECT d FROM Deal d WHERE "
            + "(:status IS NULL OR :status = '' OR d.status = :status) AND "
            + "(:dealType IS NULL OR :dealType = '' OR d.dealType = :dealType) "
            + "ORDER BY d.startedAt DESC NULLS LAST, d.completedAt DESC NULLS LAST")
    Page<Deal> findAdminFiltered(@Param("status") String status, @Param("dealType") String dealType, Pageable pageable);

    @Query("SELECT d FROM Deal d WHERE "
            + "(:status IS NULL OR :status = '' OR d.status = :status) AND "
            + "(:dealType IS NULL OR :dealType = '' OR d.dealType = :dealType) AND "
            + "("
            + " (:exactId IS NOT NULL AND d.id = :exactId) "
            + " OR d.rentalListingId IN (SELECT r.id FROM RentalListing r WHERE LOWER(r.title) LIKE LOWER(CONCAT('%', :q, '%'))) "
            + " OR d.taskListingId IN (SELECT t.id FROM TaskListing t WHERE LOWER(t.description) LIKE LOWER(CONCAT('%', :q, '%'))) "
            + ") "
            + "ORDER BY d.startedAt DESC NULLS LAST, d.completedAt DESC NULLS LAST")
    Page<Deal> findAdminFilteredSearch(@Param("status") String status,
                                       @Param("dealType") String dealType,
                                       @Param("q") String q,
                                       @Param("exactId") UUID exactId,
                                       Pageable pageable);
}
