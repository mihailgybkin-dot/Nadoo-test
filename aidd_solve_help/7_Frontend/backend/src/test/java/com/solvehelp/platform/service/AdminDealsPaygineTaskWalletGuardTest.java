package com.solvehelp.platform.service;

import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.SupportIncident;
import com.solvehelp.platform.domain.TaskListing;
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

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminDealsPaygineTaskWalletGuardTest {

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
    private UUID customerId;
    private UUID listingId;
    private Deal paygineDispute;

    @BeforeEach
    void setUp() {
        adminId = UUID.randomUUID();
        dealId = UUID.randomUUID();
        customerId = UUID.randomUUID();
        listingId = UUID.randomUUID();
        paygineDispute = Deal.builder()
                .id(dealId)
                .dealType("task")
                .status("dispute")
                .paymentRail(RentalCardPaymentService.RAIL_PAYGINE)
                .customerId(customerId)
                .executorId(UUID.randomUUID())
                .taskListingId(listingId)
                .statusBeforeDispute("active")
                .build();
        lenient().when(dealRepository.findById(dealId)).thenReturn(Optional.of(paygineDispute));
        lenient().when(taskListingRepository.findById(listingId)).thenReturn(Optional.of(
                TaskListing.builder().id(listingId).rewardAmount(new BigDecimal("1000.00")).build()));
        lenient().when(financeProperties.customerChargeOf(any())).thenReturn(new BigDecimal("1150.00"));
        lenient().when(supportIncidentRepository.findByDealIdOrderByCreatedAtDesc(dealId)).thenReturn(List.of());
    }

    @Test
    void resolveDispute_paygineBlockedHold_noWallet_disputeStays() {
        when(escrowPaymentService.dealHasOpenFinancialObligation(dealId)).thenReturn(false);
        when(escrowPaymentService.isEscrowHeld(dealId)).thenReturn(false);
        when(supportIncidentRepository.findByDealIdOrderByCreatedAtDesc(dealId)).thenReturn(List.of(
                SupportIncident.builder()
                        .id(UUID.randomUUID())
                        .dealId(dealId)
                        .moneyStatus(SupportIncident.MONEY_BLOCKED_HOLD)
                        .build()));

        Map<String, Object> out = service.resolveDisputeResult(
                adminId, dealId, "refund_initiator", "попытка wallet");

        assertEquals(false, out.get("ok"));
        assertEquals(AdminDealsService.ERR_PAYGINE_TASK_WALLET_FORBIDDEN, out.get("error"));
        assertEquals("dispute", paygineDispute.getStatus());
        verify(walletService, never()).unfreezeTaskEscrow(any(), any(), any(), any());
        verify(walletService, never()).payExecutorFromTaskEscrow(any(), any(), any(), any(), any(), any(), any());
        verify(dealRepository, never()).save(any());
    }

    @Test
    void resolveDispute_paygineOpenEscrow_noWallet() {
        when(escrowPaymentService.dealHasOpenFinancialObligation(dealId)).thenReturn(true);

        Map<String, Object> out = service.resolveDisputeResult(
                adminId, dealId, "payout_respondent", "попытка payout");

        assertEquals(false, out.get("ok"));
        assertEquals(AdminDealsService.ERR_PAYGINE_TASK_WALLET_FORBIDDEN, out.get("error"));
        assertEquals("dispute", paygineDispute.getStatus());
        verify(walletService, never()).payExecutorFromTaskEscrow(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void resolveDispute_payginePendingMoney_noWallet() {
        when(escrowPaymentService.dealHasOpenFinancialObligation(dealId)).thenReturn(false);
        when(escrowPaymentService.isEscrowHeld(dealId)).thenReturn(false);
        when(supportIncidentRepository.findByDealIdOrderByCreatedAtDesc(dealId)).thenReturn(List.of(
                SupportIncident.builder()
                        .moneyStatus(SupportIncident.MONEY_PENDING)
                        .dealId(dealId)
                        .build()));

        Map<String, Object> out = service.resolveDisputeResult(
                adminId, dealId, "refund_initiator", "pending");

        assertEquals(false, out.get("ok"));
        assertEquals(AdminDealsService.ERR_PAYGINE_TASK_WALLET_FORBIDDEN, out.get("error"));
        verify(walletService, never()).unfreezeTaskEscrow(any(), any(), any(), any());
    }

    @Test
    void adminCancel_paygine_usesSettleNotWallet() {
        paygineDispute.setStatus("active");
        when(dealRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> out = service.adminCancel(adminId, dealId, "full", "cancel try");

        assertEquals(true, out.get("ok"));
        assertEquals("cancelled", paygineDispute.getStatus());
        verify(escrowPaymentService).settlePaygineCancelKeepFeesAndRefund(dealId);
        verify(walletService, never()).unfreezeTaskEscrow(any(), any(), any(), any());
    }

    @Test
    void adminCancel_legacyRail_blocked() {
        paygineDispute.setStatus("active");
        paygineDispute.setPaymentRail("wallet");

        Map<String, Object> out = service.adminCancel(adminId, dealId, "full", "cancel try");

        assertEquals(false, out.get("ok"));
        assertEquals(AdminDealsService.ERR_LEGACY_WALLET_RETIRED, out.get("error"));
        assertEquals("active", paygineDispute.getStatus());
        verify(walletService, never()).unfreezeTaskEscrow(any(), any(), any(), any());
    }

    @Test
    void resolveDispute_legacyWallet_withoutPaygine_retired() {
        paygineDispute.setPaymentRail("wallet");

        Map<String, Object> out = service.resolveDisputeResult(
                adminId, dealId, "refund_initiator", "legacy blocked");

        assertEquals(false, out.get("ok"));
        assertEquals(AdminDealsService.ERR_LEGACY_WALLET_RETIRED, out.get("error"));
        assertEquals("dispute", paygineDispute.getStatus());
        verify(walletService, never()).unfreezeTaskEscrow(any(), any(), any(), any());
    }

    @Test
    void resolveDispute_paygineSettled_noWalletClose() {
        when(escrowPaymentService.dealHasOpenFinancialObligation(dealId)).thenReturn(false);
        when(escrowPaymentService.isEscrowHeld(dealId)).thenReturn(false);

        Map<String, Object> out = service.resolveDisputeResult(
                adminId, dealId, "refund_initiator", "no wallet");

        assertEquals(false, out.get("ok"));
        assertEquals(AdminDealsService.ERR_LEGACY_WALLET_RETIRED, out.get("error"));
        verify(walletService, never()).unfreezeTaskEscrow(any(), any(), any(), any());
    }

    @Test
    void resolveDispute_rejected_allowedEvenForPaygine() {
        when(dealRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> out = service.resolveDisputeResult(
                adminId, dealId, "rejected", "описание ок");

        assertEquals(true, out.get("ok"));
        assertEquals("active", paygineDispute.getStatus());
        verify(walletService, never()).unfreezeTaskEscrow(any(), any(), any(), any());
    }

    @Test
    void resolveDispute_paygineBlocked_idempotentNoRepeatWallet() {
        when(escrowPaymentService.isEscrowHeld(dealId)).thenReturn(true);
        service.resolveDisputeResult(adminId, dealId, "refund_initiator", "1");
        service.resolveDisputeResult(adminId, dealId, "refund_initiator", "2");
        verify(walletService, never()).unfreezeTaskEscrow(any(), any(), any(), any());
        assertEquals("dispute", paygineDispute.getStatus());
    }
}
