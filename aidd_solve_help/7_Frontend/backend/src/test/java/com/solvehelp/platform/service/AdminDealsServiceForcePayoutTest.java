package com.solvehelp.platform.service;

import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.RentalListing;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.RentalListingRepository;
import com.solvehelp.platform.repository.SupportIncidentRepository;
import com.solvehelp.platform.repository.TaskListingRepository;
import com.solvehelp.platform.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminDealsServiceForcePayoutTest {

    @Mock DealRepository dealRepository;
    @Mock TaskListingRepository taskListingRepository;
    @Mock RentalListingRepository rentalListingRepository;
    @Mock WalletService walletService;
    @Mock DealsService dealsService;
    @Mock AdminAuditService adminAuditService;
    @Mock NotificationService notificationService;
    @Mock DepositPenaltyService depositPenaltyService;
    @Mock EscrowPaymentService escrowPaymentService;
    @Mock RentalRenewalService rentalRenewalService;
    @Mock PlatformFinanceProperties financeProperties;
    @Mock UserRepository userRepository;
    @Mock CardPaymentsService cardPaymentsService;
    @Mock SupportIncidentRepository supportIncidentRepository;

    @InjectMocks AdminDealsService service;

    private UUID adminId;
    private UUID dealId;
    private Deal deal;
    private RentalListing listing;

    @BeforeEach
    void setUp() {
        adminId = UUID.randomUUID();
        dealId = UUID.randomUUID();
        UUID listingId = UUID.randomUUID();
        deal = Deal.builder()
                .id(dealId)
                .dealType("rental")
                .status("active")
                .tenantId(UUID.randomUUID())
                .landlordId(UUID.randomUUID())
                .rentalListingId(listingId)
                .paymentRail(RentalCardPaymentService.RAIL_PAYGINE)
                .depositMethod("platform")
                .escrowDepositRub(new BigDecimal("1000.00"))
                .firstPeriodPaidToLandlord(false)
                .build();
        listing = RentalListing.builder()
                .id(listingId)
                .ownerId(deal.getLandlordId())
                .title("Дрель")
                .description("")
                .pricePerPeriod(new BigDecimal("360.00"))
                .latitude(BigDecimal.ZERO)
                .longitude(BigDecimal.ZERO)
                .build();
    }

    @Test
    void forceLandlordPeriodUsesPaygineNotWallet() {
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(rentalListingRepository.findById(deal.getRentalListingId())).thenReturn(Optional.of(listing));
        when(rentalRenewalService.forceChargePeriod(dealId)).thenReturn(true);
        when(escrowPaymentService.livePiggyBalanceRub(dealId))
                .thenReturn(Optional.of(new BigDecimal("5285.00")));
        when(escrowPaymentService.escrowRemainingRub(dealId)).thenReturn(new BigDecimal("5285.00"));

        Map<String, Object> r = service.forcePayout(adminId, dealId, "landlord_period", "зависла выплата");

        assertTrue(Boolean.TRUE.equals(r.get("ok")));
        verify(rentalRenewalService).forceChargePeriod(dealId);
        verify(walletService, never()).payLandlordFromRentalFrozenSplit(
                any(), any(), any(), any(), any(), any(), any());
        verify(adminAuditService).log(eq(adminId), eq("force_payout_landlord_period"),
                eq(dealId), eq(deal.getLandlordId()), any(), eq("зависла выплата"), eq(null));
    }

    @Test
    void forceLandlordPeriodDoesNotUseWalletWhenPaygineFails() {
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(rentalListingRepository.findById(deal.getRentalListingId())).thenReturn(Optional.of(listing));
        when(rentalRenewalService.forceChargePeriod(dealId)).thenReturn(false);
        when(escrowPaymentService.lastPaygineError()).thenReturn("Нет привязанной карты");
        when(escrowPaymentService.livePiggyBalanceRub(dealId))
                .thenReturn(Optional.of(new BigDecimal("5645.00")));
        when(escrowPaymentService.escrowRemainingRub(dealId)).thenReturn(new BigDecimal("5645.00"));

        Map<String, Object> r = service.forcePayout(adminId, dealId, "landlord_period", "повтор");

        assertEquals(false, r.get("ok"));
        assertTrue(String.valueOf(r.get("message")).contains("Нет привязанной карты"));
        verify(walletService, never()).payLandlordFromRentalFrozenSplit(
                any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void adminCompleteForceClosesEvenWhenPayginePayoutFails() {
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(dealRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(rentalRenewalService.forceChargePeriod(dealId)).thenReturn(false);
        when(escrowPaymentService.lastPaygineError()).thenReturn("Нет привязанной карты");
        when(escrowPaymentService.livePiggyBalanceRub(dealId))
                .thenReturn(Optional.of(new BigDecimal("5285.00")));
        when(escrowPaymentService.escrowRemainingRub(dealId)).thenReturn(new BigDecimal("5285.00"));
        when(escrowPaymentService.platformFeesDueRub(any())).thenReturn(BigDecimal.ZERO);
        when(escrowPaymentService.capturePayginePlatformFees(any())).thenReturn(true);
        when(escrowPaymentService.refundHeldEscrowPriority(any(), any(), any(), any())).thenReturn(true);

        Map<String, Object> r = service.adminComplete(adminId, dealId, "закрыть");

        assertEquals(true, r.get("ok"));
        assertEquals(true, r.get("forced"));
        assertEquals("completed", deal.getStatus());
        assertTrue(String.valueOf(r.get("message")).contains("Выплата арендодателю не прошла"));
        verify(adminAuditService).log(eq(adminId), eq("deal_complete_rental"),
                eq(dealId), eq(deal.getTenantId()), any(), eq("закрыть"), eq(null));
    }

    @Test
    void adminCompleteRefundsLeftoverWhenLandlordPaid() {
        deal.setFirstPeriodPaidToLandlord(true);
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(escrowPaymentService.livePiggyBalanceRub(dealId))
                .thenReturn(Optional.of(new BigDecimal("1000.00")));
        when(escrowPaymentService.platformFeesDueRub(any())).thenReturn(BigDecimal.ZERO);
        when(escrowPaymentService.capturePayginePlatformFees(any())).thenReturn(true);
        when(escrowPaymentService.refundHeldEscrowPriority(any(), any(), any(), any())).thenReturn(true);
        when(dealRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> r = service.adminComplete(adminId, dealId, "закрыть");

        assertEquals(true, r.get("ok"));
        assertEquals("completed", deal.getStatus());
        verify(escrowPaymentService).refundHeldEscrowPriority(
                eq(dealId), eq(new BigDecimal("1000.00")), any(), any());
        verify(adminAuditService).log(eq(adminId), eq("deal_complete_rental"),
                eq(dealId), eq(deal.getTenantId()), any(), eq("закрыть"), eq(null));
    }

    @Test
    void adminCompleteDoesNotRefundPlatformFeeLeftoverToTenant() {
        deal.setFirstPeriodPaidToLandlord(true);
        deal.setGuestFeeRub(new BigDecimal("160.00"));
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(escrowPaymentService.livePiggyBalanceRub(dealId))
                .thenReturn(Optional.of(new BigDecimal("160.00")));
        when(escrowPaymentService.platformFeesDueRub(any())).thenReturn(new BigDecimal("160.00"));
        when(escrowPaymentService.capturePayginePlatformFees(any())).thenReturn(true);
        when(dealRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> r = service.adminComplete(adminId, dealId, "закрыть");

        assertEquals(true, r.get("ok"));
        assertEquals("completed", deal.getStatus());
        verify(escrowPaymentService).capturePayginePlatformFees(deal);
        verify(escrowPaymentService, never()).refundHeldEscrowPriority(any(), any(), any(), any());
    }

    @Test
    void adminCompleteForceClosesEvenWhenTenantRefundFails() {
        deal.setFirstPeriodPaidToLandlord(true);
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(dealRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(escrowPaymentService.livePiggyBalanceRub(dealId))
                .thenReturn(Optional.of(new BigDecimal("1000.00")));
        when(escrowPaymentService.platformFeesDueRub(any())).thenReturn(BigDecimal.ZERO);
        when(escrowPaymentService.capturePayginePlatformFees(any())).thenReturn(true);
        when(escrowPaymentService.refundHeldEscrowPriority(any(), any(), any(), any())).thenReturn(false);
        when(escrowPaymentService.lastPaygineError()).thenReturn("tunnel down");
        when(escrowPaymentService.escrowRemainingRub(dealId)).thenReturn(new BigDecimal("1000.00"));

        Map<String, Object> r = service.adminComplete(adminId, dealId, "закрыть");

        assertEquals(true, r.get("ok"));
        assertEquals(true, r.get("forced"));
        assertEquals("completed", deal.getStatus());
        assertTrue(String.valueOf(r.get("message")).contains("Возврат арендатору не прошёл"));
    }

    @Test
    void listIncludesListingTitleAndDepositOutcome() {
        when(dealRepository.findAdminFiltered(isNull(), isNull(), eq(PageRequest.of(0, 20))))
                .thenReturn(new PageImpl<>(List.of(deal)));
        when(rentalListingRepository.findAllById(any())).thenReturn(List.of(listing));
        when(userRepository.findAllById(any())).thenReturn(List.of(
                User.builder().id(deal.getTenantId()).firstName("Иван").lastName("Арендатор").build(),
                User.builder().id(deal.getLandlordId()).firstName("Пётр").lastName("Хозяин").build()));
        when(depositPenaltyService.depositOutcome(deal)).thenReturn(Map.of(
                "outcome", "partial_return",
                "withheld_rub", "300.00",
                "refunded_rub", "700.00"));

        Map<String, Object> out = service.list(null, null, 0, 20);

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) out.get("items");
        assertEquals(1, items.size());
        assertEquals("Дрель", items.get(0).get("listing_title"));
        assertEquals("Иван Арендатор", items.get(0).get("tenant_name"));
        assertEquals("partial_return", items.get(0).get("deposit_outcome"));
        assertEquals("300.00", items.get(0).get("deposit_withheld_rub"));
    }
}
