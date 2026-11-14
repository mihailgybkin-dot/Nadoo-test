package com.solvehelp.platform.service;

import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.RentalListing;
import com.solvehelp.platform.payment.PaygineFeeMath;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.RentalListingRepository;
import com.solvehelp.platform.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RentalRenewalServiceTest {

    @Mock DealRepository dealRepository;
    @Mock RentalListingRepository rentalListingRepository;
    @Mock UserRepository userRepository;
    @Mock WalletService walletService;
    @Mock NotificationService notificationService;
    @Mock RentalCardPaymentService rentalCardPaymentService;
    @Mock EscrowPaymentService escrowPaymentService;
    @Mock ClientErrorReportService clientErrorReportService;
    @Mock PlatformFinanceProperties financeProperties;

    @InjectMocks RentalRenewalService service;

    private UUID dealId;
    private UUID tenantId;
    private UUID landlordId;
    private UUID listingId;
    private Deal deal;
    private RentalListing listing;

    @BeforeEach
    void setUp() {
        dealId = UUID.randomUUID();
        tenantId = UUID.randomUUID();
        landlordId = UUID.randomUUID();
        listingId = UUID.randomUUID();
        deal = Deal.builder()
                .id(dealId)
                .dealType("rental")
                .status("active")
                .tenantId(tenantId)
                .landlordId(landlordId)
                .rentalListingId(listingId)
                .paymentRail(RentalCardPaymentService.RAIL_PAYGINE)
                .depositMethod("platform")
                .escrowDepositRub(new BigDecimal("1000.00"))
                .rentalPeriodMode("daily")
                .startedAt(Instant.now())
                .firstPeriodPaidToLandlord(false)
                .landlordHandoverConfirmedAt(Instant.now())
                .tenantReceiptConfirmedAt(Instant.now())
                .build();
        listing = RentalListing.builder()
                .id(listingId)
                .ownerId(landlordId)
                .title("Дрель")
                .description("")
                .pricePerPeriod(new BigDecimal("360.00"))
                .latitude(BigDecimal.ZERO)
                .longitude(BigDecimal.ZERO)
                .build();
    }

    @Test
    void firstPeriodOnPaygineSettlesOneDayNotWholePiggy() {
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(rentalListingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        when(escrowPaymentService.livePiggyBalanceRub(dealId))
                .thenReturn(Optional.of(new BigDecimal("5645.00")));
        when(escrowPaymentService.settleHeldEscrow(eq(dealId), eq(landlordId),
                eq(new BigDecimal("360.00")), eq("p0")))
                .thenReturn(true);
        when(dealRepository.save(any(Deal.class))).thenAnswer(inv -> inv.getArgument(0));

        service.renewOne(dealId);

        verify(escrowPaymentService).settleHeldEscrow(
                dealId, landlordId, new BigDecimal("360.00"), "p0");
        verify(escrowPaymentService, never()).topUpPayginePiggyFromSavedCard(any(), any(), any(), any());
        ArgumentCaptor<Deal> saved = ArgumentCaptor.forClass(Deal.class);
        verify(dealRepository).save(saved.capture());
        assertTrue(saved.getValue().isFirstPeriodPaidToLandlord());
        verify(notificationService).notifyRentalFirstPayout(
                eq(tenantId), eq(landlordId), eq(dealId), eq(listingId),
                eq(new BigDecimal("360.00")), eq(BigDecimal.ZERO), eq("Дрель"));
    }

    @Test
    void firstPeriodPaygineFailureGoesToAdminJournal() {
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(rentalListingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        when(escrowPaymentService.livePiggyBalanceRub(dealId))
                .thenReturn(Optional.of(new BigDecimal("5645.00")));
        when(escrowPaymentService.settleHeldEscrow(eq(dealId), eq(landlordId),
                eq(new BigDecimal("360.00")), eq("p0")))
                .thenReturn(false);
        when(escrowPaymentService.lastPaygineError()).thenReturn("Нет привязанной карты");
        when(dealRepository.save(any(Deal.class))).thenAnswer(inv -> inv.getArgument(0));

        service.renewOne(dealId);

        verify(clientErrorReportService).reportPaymentFailure(
                eq("rental.period"),
                eq("Не удалось перечислить 1 сутки аренды арендодателю"),
                eq(landlordId),
                eq(dealId),
                eq("Нет привязанной карты"));
        assertEquals(false, deal.isFirstPeriodPaidToLandlord());
        verify(notificationService, never()).notifyRentalRenewalFailed(any(), any(), any(), any(), any(), any());
    }

    @Test
    void supportForceChargesFirstPeriodWithoutActs() {
        deal.setLandlordHandoverConfirmedAt(null);
        deal.setTenantReceiptConfirmedAt(null);
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(rentalListingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        when(escrowPaymentService.livePiggyBalanceRub(dealId))
                .thenReturn(Optional.of(new BigDecimal("5645.00")));
        when(escrowPaymentService.settleHeldEscrowPriority(eq(dealId), eq(landlordId),
                eq(new BigDecimal("360.00")), eq("p0")))
                .thenReturn(true);
        when(dealRepository.save(any(Deal.class))).thenAnswer(inv -> inv.getArgument(0));

        assertTrue(service.forceChargePeriod(dealId));

        verify(escrowPaymentService).preparePaygineSplit(dealId, true);
        verify(escrowPaymentService).settleHeldEscrowPriority(
                dealId, landlordId, new BigDecimal("360.00"), "p0");
        assertTrue(deal.isFirstPeriodPaidToLandlord());
    }

    @Test
    void firstPeriodWaitsForHandoverActs() {
        deal.setLandlordHandoverConfirmedAt(null);
        deal.setTenantReceiptConfirmedAt(null);
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));

        service.renewOne(dealId);

        verify(escrowPaymentService, never()).settleHeldEscrow(any(), any(), any(), any());
        verify(escrowPaymentService, never()).topUpPayginePiggyFromSavedCard(any(), any(), any(), any());
        assertEquals(false, deal.isFirstPeriodPaidToLandlord());
    }

    @Test
    void firstPeriodDoesNotSettleFromDeposit() {
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(rentalListingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        when(escrowPaymentService.livePiggyBalanceRub(dealId))
                .thenReturn(Optional.of(new BigDecimal("1000.00")));
        when(dealRepository.save(any(Deal.class))).thenAnswer(inv -> inv.getArgument(0));

        service.renewOne(dealId);

        verify(escrowPaymentService, never()).settleHeldEscrow(any(), any(), any(), any());
        verify(escrowPaymentService, never()).topUpPayginePiggyFromSavedCard(any(), any(), any(), any());
        verify(clientErrorReportService).reportPaymentFailure(
                eq("rental.period"),
                eq("Недостаточно средств аренды без залога"),
                eq(landlordId),
                eq(dealId),
                any());
        assertEquals(false, deal.isFirstPeriodPaidToLandlord());
        verify(notificationService, never()).notifyRentalRenewalFailed(any(), any(), any(), any(), any(), any());
    }

    @Test
    void completedDealMarksFirstPeriodPaidWhenEscrowAlreadySettled() {
        deal.setStatus("completed");
        deal.setCompletedAt(Instant.now());
        deal.setRentalNextChargeAt(Instant.now().plus(Duration.ofHours(2)));
        deal.setEscrowFirstPeriodRub(new BigDecimal("400.00"));
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(rentalListingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        when(escrowPaymentService.settledGrossRub(dealId)).thenReturn(new BigDecimal("400.00"));
        when(dealRepository.save(any(Deal.class))).thenAnswer(inv -> inv.getArgument(0));

        assertTrue(service.forceChargePeriod(dealId));

        verify(escrowPaymentService, never()).preparePaygineSplit(any(), anyBoolean());
        verify(escrowPaymentService, never()).settleHeldEscrowPriority(any(), any(), any(), any());
        verify(escrowPaymentService, never()).settleHeldEscrow(any(), any(), any(), any());
        verify(clientErrorReportService, never()).reportPaymentFailure(any(), any(), any(), any(), any());
        verify(notificationService, never()).notifyRentalFirstPayout(any(), any(), any(), any(), any(), any(), any());
        assertTrue(deal.isFirstPeriodPaidToLandlord());
    }

    @Test
    void completedEmptyPiggyDoesNotReportWhenNothingLeftToPay() {
        deal.setStatus("completed");
        deal.setCompletedAt(Instant.now());
        deal.setEscrowFirstPeriodRub(new BigDecimal("400.00"));
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(rentalListingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        when(escrowPaymentService.settledGrossRub(dealId)).thenReturn(BigDecimal.ZERO);
        when(escrowPaymentService.livePiggyBalanceRub(dealId)).thenReturn(Optional.of(BigDecimal.ZERO));
        when(escrowPaymentService.escrowRemainingRub(dealId)).thenReturn(BigDecimal.ZERO);
        when(dealRepository.save(any(Deal.class))).thenAnswer(inv -> inv.getArgument(0));

        assertEquals(false, service.forceChargePeriod(dealId));

        verify(clientErrorReportService, never()).reportPaymentFailure(any(), any(), any(), any(), any());
        verify(escrowPaymentService, never()).settleHeldEscrowPriority(any(), any(), any(), any());
        assertEquals(false, deal.isFirstPeriodPaidToLandlord());
        assertTrue(deal.getRentalNextChargeAt().isAfter(Instant.now().plus(Duration.ofDays(6))));
    }

    @Test
    void laterPeriodTopsUpWhenOnlyDepositRemains() {
        deal.setFirstPeriodPaidToLandlord(true);
        deal.setRentalNextChargeAt(Instant.now().minus(Duration.ofHours(1)));
        PaygineFeeMath.CoveredCharge covered = new PaygineFeeMath.CoveredCharge(
                new BigDecimal("378.00"),
                new BigDecimal("18.00"),
                new BigDecimal("36.00"),
                new BigDecimal("324.00"),
                BigDecimal.ZERO.setScale(2));
        when(financeProperties.rentalOrTaskCover(eq(new BigDecimal("360.00")), eq(true)))
                .thenReturn(covered);
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(rentalListingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        when(escrowPaymentService.livePiggyBalanceRub(dealId))
                .thenReturn(Optional.of(new BigDecimal("1000.00")));
        when(escrowPaymentService.topUpPayginePiggyFromSavedCard(
                eq(dealId), eq(tenantId), eq(new BigDecimal("378.00")), eq("p1")))
                .thenReturn(true);
        when(escrowPaymentService.settleHeldEscrow(eq(dealId), eq(landlordId),
                eq(new BigDecimal("360.00")), eq("p1")))
                .thenReturn(true);
        when(escrowPaymentService.capturePaygineFeeAmount(
                eq(dealId), eq(new BigDecimal("18.00")), eq("r1")))
                .thenReturn(true);
        when(dealRepository.save(any(Deal.class))).thenAnswer(inv -> inv.getArgument(0));

        service.renewOne(dealId);

        verify(escrowPaymentService).topUpPayginePiggyFromSavedCard(
                dealId, tenantId, new BigDecimal("378.00"), "p1");
        verify(escrowPaymentService).settleHeldEscrow(
                dealId, landlordId, new BigDecimal("360.00"), "p1");
        verify(escrowPaymentService).capturePaygineFeeAmount(
                dealId, new BigDecimal("18.00"), "r1");
        verify(notificationService).notifyRentalRenewalCharged(
                eq(tenantId), eq(landlordId), eq(dealId), eq(listingId),
                eq(new BigDecimal("360.00")), eq("1 сутки"), eq("Дрель"));
    }

    @Test
    void forceChargeOnCompletedIgnoresDepositReserve() {
        deal.setStatus("completed");
        deal.setCompletedAt(Instant.now());
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(rentalListingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        // После возврата залога в копилке остались аренда+комиссия; escrowDepositRub в сделке ещё 1000.
        when(escrowPaymentService.livePiggyBalanceRub(dealId))
                .thenReturn(Optional.of(new BigDecimal("1099.00")));
        when(escrowPaymentService.platformFeesDueRub(deal)).thenReturn(new BigDecimal("100.00"));
        when(escrowPaymentService.settleHeldEscrowPriority(eq(dealId), eq(landlordId),
                eq(new BigDecimal("360.00")), eq("p0")))
                .thenReturn(true);
        when(dealRepository.save(any(Deal.class))).thenAnswer(inv -> inv.getArgument(0));

        assertTrue(service.forceChargePeriod(dealId));

        verify(escrowPaymentService).settleHeldEscrowPriority(
                dealId, landlordId, new BigDecimal("360.00"), "p0");
        assertTrue(deal.isFirstPeriodPaidToLandlord());
        verify(notificationService, never()).notifyRentalRenewalFailed(any(), any(), any(), any(), any(), any());
    }

    @Test
    void completedForceChargeFailureDoesNotNotifyUsers() {
        deal.setStatus("completed");
        deal.setCompletedAt(Instant.now());
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(rentalListingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        when(escrowPaymentService.livePiggyBalanceRub(dealId))
                .thenReturn(Optional.of(new BigDecimal("100.00")));
        when(dealRepository.save(any(Deal.class))).thenAnswer(inv -> inv.getArgument(0));

        service.forceChargePeriod(dealId);

        verify(notificationService, never()).notifyRentalRenewalFailed(any(), any(), any(), any(), any(), any());
        verify(notificationService, never()).notifyRentalFirstPayout(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void prepaidHoursPayoutAllThenNextChargeAfterThoseHours() {
        deal.setRentalPeriodMode("hourly");
        deal.setRentalDurationDays(3);
        deal.setEscrowFirstPeriodRub(new BigDecimal("1500.00"));
        listing.setDescription("ЦенаЧас: 500");
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(rentalListingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        when(escrowPaymentService.livePiggyBalanceRub(dealId))
                .thenReturn(Optional.of(new BigDecimal("4000.00")));
        when(escrowPaymentService.settleHeldEscrow(eq(dealId), eq(landlordId),
                eq(new BigDecimal("1500.00")), eq("p0")))
                .thenReturn(true);
        when(dealRepository.save(any(Deal.class))).thenAnswer(inv -> inv.getArgument(0));

        service.renewOne(dealId);

        verify(escrowPaymentService).settleHeldEscrow(
                dealId, landlordId, new BigDecimal("1500.00"), "p0");
        verify(escrowPaymentService, never()).topUpPayginePiggyFromSavedCard(any(), any(), any(), any());
        ArgumentCaptor<Deal> saved = ArgumentCaptor.forClass(Deal.class);
        verify(dealRepository).save(saved.capture());
        assertTrue(saved.getValue().isFirstPeriodPaidToLandlord());
        Instant next = saved.getValue().getRentalNextChargeAt();
        assertTrue(next.isAfter(Instant.now().plus(Duration.ofHours(2).plusMinutes(50))));
        assertTrue(!next.isAfter(Instant.now().plus(Duration.ofHours(3).plusMinutes(1))));
    }

    @Test
    void afterPrepaidHoursOverageChargesOneHourFromCard() {
        deal.setRentalPeriodMode("hourly");
        deal.setRentalDurationDays(2);
        deal.setEscrowFirstPeriodRub(new BigDecimal("1000.00"));
        deal.setFirstPeriodPaidToLandlord(true);
        deal.setRentalNextChargeAt(Instant.now().minus(Duration.ofMinutes(1)));
        listing.setDescription("ЦенаЧас: 500");
        PaygineFeeMath.CoveredCharge covered = new PaygineFeeMath.CoveredCharge(
                new BigDecimal("525.00"),
                new BigDecimal("25.00"),
                new BigDecimal("50.00"),
                new BigDecimal("450.00"),
                BigDecimal.ZERO.setScale(2));
        when(financeProperties.rentalOrTaskCover(eq(new BigDecimal("500.00")), eq(true)))
                .thenReturn(covered);
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(rentalListingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        when(escrowPaymentService.livePiggyBalanceRub(dealId))
                .thenReturn(Optional.of(new BigDecimal("1000.00")));
        when(escrowPaymentService.topUpPayginePiggyFromSavedCard(
                eq(dealId), eq(tenantId), eq(new BigDecimal("525.00")), eq("p1")))
                .thenReturn(true);
        when(escrowPaymentService.settleHeldEscrow(eq(dealId), eq(landlordId),
                eq(new BigDecimal("500.00")), eq("p1")))
                .thenReturn(true);
        when(escrowPaymentService.capturePaygineFeeAmount(
                eq(dealId), eq(new BigDecimal("25.00")), eq("r1")))
                .thenReturn(true);
        when(dealRepository.save(any(Deal.class))).thenAnswer(inv -> inv.getArgument(0));

        service.renewOne(dealId);

        verify(escrowPaymentService).topUpPayginePiggyFromSavedCard(
                dealId, tenantId, new BigDecimal("525.00"), "p1");
        verify(escrowPaymentService).settleHeldEscrow(
                dealId, landlordId, new BigDecimal("500.00"), "p1");
        verify(escrowPaymentService).capturePaygineFeeAmount(
                dealId, new BigDecimal("25.00"), "r1");
        verify(notificationService).notifyRentalRenewalCharged(
                eq(tenantId), eq(landlordId), eq(dealId), eq(listingId),
                eq(new BigDecimal("500.00")), eq("1 час"), eq("Дрель"));
    }

    @Test
    void prepaidDaysPayoutAllThenNextChargeAfterThoseDays() {
        deal.setRentalDurationDays(2);
        deal.setEscrowFirstPeriodRub(new BigDecimal("720.00"));
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(rentalListingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        when(escrowPaymentService.livePiggyBalanceRub(dealId))
                .thenReturn(Optional.of(new BigDecimal("4000.00")));
        when(escrowPaymentService.settleHeldEscrow(eq(dealId), eq(landlordId),
                eq(new BigDecimal("720.00")), eq("p0")))
                .thenReturn(true);
        when(dealRepository.save(any(Deal.class))).thenAnswer(inv -> inv.getArgument(0));

        service.renewOne(dealId);

        verify(escrowPaymentService).settleHeldEscrow(
                dealId, landlordId, new BigDecimal("720.00"), "p0");
        ArgumentCaptor<Deal> saved = ArgumentCaptor.forClass(Deal.class);
        verify(dealRepository).save(saved.capture());
        Instant next = saved.getValue().getRentalNextChargeAt();
        assertTrue(next.isAfter(Instant.now().plus(Duration.ofHours(47))));
        assertTrue(!next.isAfter(Instant.now().plus(Duration.ofHours(49))));
    }
}
