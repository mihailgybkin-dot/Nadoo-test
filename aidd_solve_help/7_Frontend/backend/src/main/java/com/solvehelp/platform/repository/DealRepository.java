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

    List<Deal> findByTenantIdOrLandlordIdOrCustomerIdOrExecutorId(UUID t, UUID l, UUID c, UUID e);
    List<Deal> findByTaskListingId(UUID taskListingId);
    Optional<Deal> findFirstByTaskListingIdOrderByStartedAtDesc(UUID taskListingId);

    Optional<Deal> findFirstByRentalListingIdOrderByStartedAtDesc(UUID rentalListingId);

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
     * Бронь аренды: бесплатное окно (+льготное время) истекло, передача вещи не начиналась —
     * кандидаты на автоотмену с полным возвратом заморозки арендатору.
     */
    @Query("SELECT d FROM Deal d WHERE d.dealType = 'rental' AND d.status = 'active' "
            + "AND d.firstPeriodPaidToLandlord = false "
            + "AND d.bookingFreeUntilAt IS NOT NULL AND d.bookingFreeUntilAt <= :cutoff "
            + "AND d.tenantReportedHandoverArrivalAt IS NULL "
            + "AND d.tenantReceiptConfirmedAt IS NULL "
            + "AND d.landlordHandoverConfirmedAt IS NULL "
            + "AND d.bookingExtensionRequestedAt IS NULL")
    List<Deal> findRentalBookingsExpiredWithoutHandover(@Param("cutoff") Instant cutoff);

    long countByStatus(String status);

    @Query("SELECT COUNT(d) FROM Deal d WHERE d.status NOT IN ('completed', 'cancelled') "
            + "AND (d.tenantId = :uid OR d.landlordId = :uid OR d.customerId = :uid OR d.executorId = :uid)")
    long countOpenDealsForUser(@Param("uid") UUID userId);

    @Query("SELECT d FROM Deal d WHERE "
            + "(:status IS NULL OR :status = '' OR d.status = :status) AND "
            + "(:dealType IS NULL OR :dealType = '' OR d.dealType = :dealType) "
            + "ORDER BY d.startedAt DESC NULLS LAST, d.completedAt DESC NULLS LAST")
    Page<Deal> findAdminFiltered(@Param("status") String status, @Param("dealType") String dealType, Pageable pageable);
}
