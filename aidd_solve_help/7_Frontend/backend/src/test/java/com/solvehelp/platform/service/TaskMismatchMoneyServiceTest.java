package com.solvehelp.platform.service;

import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.SupportIncident;
import com.solvehelp.platform.domain.TaskListing;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.TaskListingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Денежный mismatch: только из существующего холда; AUTHORIZED без копилки → blocked_hold_state.
 * Реальных платежей нет (моки).
 */
@ExtendWith(MockitoExtension.class)
class TaskMismatchMoneyServiceTest {

    @Mock DealRepository dealRepository;
    @Mock TaskListingRepository taskListingRepository;
    @Mock EscrowPaymentService escrowPaymentService;
    @Mock PlatformFinanceProperties financeProperties;

    DealsService dealsService;

    @BeforeEach
    void setUp() {
        try {
            var ctor = DealsService.class.getDeclaredConstructors()[0];
            Object[] args = new Object[ctor.getParameterCount()];
            dealsService = (DealsService) ctor.newInstance(args);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        ReflectionTestUtils.setField(dealsService, "dealRepository", dealRepository);
        ReflectionTestUtils.setField(dealsService, "taskListingRepository", taskListingRepository);
        ReflectionTestUtils.setField(dealsService, "escrowPaymentService", escrowPaymentService);
        ReflectionTestUtils.setField(dealsService, "financeProperties", financeProperties);
    }

    @Test
    void applyConfirmedMismatchMoney_blocksWhenAuthorizedOnly_keepsDisputeNoReverse() {
        UUID dealId = UUID.randomUUID();
        Deal d = Deal.builder()
                .id(dealId)
                .dealType("task")
                .status("dispute")
                .paymentRail("paygine")
                .customerId(UUID.randomUUID())
                .executorId(UUID.randomUUID())
                .taskListingId(UUID.randomUUID())
                .totalAmountRub(new BigDecimal("1000.00"))
                .build();
        TaskListing listing = TaskListing.builder()
                .id(d.getTaskListingId())
                .rewardAmount(new BigDecimal("1000.00"))
                .listingStatus("taken")
                .build();
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(d));
        when(taskListingRepository.findById(d.getTaskListingId())).thenReturn(Optional.of(listing));
        when(financeProperties.cancellationPenaltyOf(any())).thenReturn(new BigDecimal("500.00"));
        when(escrowPaymentService.canDistributeCancelPenaltyFromHold(dealId)).thenReturn(false);
        when(escrowPaymentService.escrowStatusOf(dealId)).thenReturn(Optional.of("authorized"));

        Map<String, Object> out = dealsService.applyConfirmedMismatchMoney(dealId);

        assertEquals(SupportIncident.MONEY_BLOCKED_HOLD, out.get("money_status"));
        assertEquals("dispute", d.getStatus());
        assertEquals("dispute", out.get("deal_status"));
        verify(dealRepository, never()).save(any());
        verify(escrowPaymentService, never()).settlePaygineCancelKeepFeesAndRefundAsync(any());
    }

    @Test
    void applyConfirmedMismatchMoney_schedulesExistingSettleWhenPiggyHeld() {
        UUID dealId = UUID.randomUUID();
        Deal d = Deal.builder()
                .id(dealId)
                .dealType("task")
                .status("dispute")
                .paymentRail("paygine")
                .customerId(UUID.randomUUID())
                .executorId(UUID.randomUUID())
                .taskListingId(UUID.randomUUID())
                .totalAmountRub(new BigDecimal("1000.00"))
                .build();
        TaskListing listing = TaskListing.builder()
                .id(d.getTaskListingId())
                .rewardAmount(new BigDecimal("1000.00"))
                .listingStatus("taken")
                .build();
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(d));
        when(taskListingRepository.findById(d.getTaskListingId())).thenReturn(Optional.of(listing));
        when(financeProperties.cancellationPenaltyOf(any())).thenReturn(new BigDecimal("500.00"));
        when(escrowPaymentService.canDistributeCancelPenaltyFromHold(dealId)).thenReturn(true);
        when(dealRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(taskListingRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> out = dealsService.applyConfirmedMismatchMoney(dealId);

        assertEquals(SupportIncident.MONEY_PENDING, out.get("money_status"));
        assertEquals("cancelled", d.getStatus());
        assertEquals(0, new BigDecimal("500.00").compareTo(d.getTaskCancelPenaltyRub()));
        verify(escrowPaymentService).settlePaygineCancelKeepFeesAndRefundAsync(dealId);
    }

    @Test
    void applyConfirmedMismatchMoney_idempotentWhenAlreadyCancelledWithPenalty() {
        UUID dealId = UUID.randomUUID();
        Deal d = Deal.builder()
                .id(dealId)
                .dealType("task")
                .status("cancelled")
                .taskCancelPenaltyRub(new BigDecimal("500.00"))
                .build();
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(d));

        Map<String, Object> out = dealsService.applyConfirmedMismatchMoney(dealId);

        assertEquals(SupportIncident.MONEY_SUCCEEDED, out.get("money_status"));
        verify(escrowPaymentService, never()).canDistributeCancelPenaltyFromHold(any());
    }

    @Test
    void applyConfirmedCustomerNoshowMoney_usesSamePiggySettlePath() {
        UUID dealId = UUID.randomUUID();
        Deal d = Deal.builder()
                .id(dealId)
                .dealType("task")
                .status("active")
                .paymentRail("paygine")
                .customerId(UUID.randomUUID())
                .executorId(UUID.randomUUID())
                .taskListingId(UUID.randomUUID())
                .totalAmountRub(new BigDecimal("800.00"))
                .build();
        TaskListing listing = TaskListing.builder()
                .id(d.getTaskListingId())
                .rewardAmount(new BigDecimal("800.00"))
                .listingStatus("taken")
                .build();
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(d));
        when(taskListingRepository.findById(d.getTaskListingId())).thenReturn(Optional.of(listing));
        when(financeProperties.cancellationPenaltyOf(any())).thenReturn(new BigDecimal("400.00"));
        when(escrowPaymentService.canDistributeCancelPenaltyFromHold(dealId)).thenReturn(true);
        when(dealRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(taskListingRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Map<String, Object> out = dealsService.applyConfirmedCustomerNoshowMoney(dealId);

        assertEquals(SupportIncident.MONEY_PENDING, out.get("money_status"));
        assertEquals("cancelled", d.getStatus());
        assertEquals("cust_noshow_confirmed", listing.getArchivedReason());
        verify(escrowPaymentService).settlePaygineCancelKeepFeesAndRefundAsync(dealId);
    }

    @Test
    void applyConfirmedMismatchMoney_nonPaygine_doesNotCallWallet() {
        UUID dealId = UUID.randomUUID();
        Deal d = Deal.builder()
                .id(dealId)
                .dealType("task")
                .status("dispute")
                .paymentRail("wallet")
                .taskListingId(UUID.randomUUID())
                .totalAmountRub(new BigDecimal("1000.00"))
                .build();
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(d));
        when(taskListingRepository.findById(d.getTaskListingId())).thenReturn(Optional.of(
                TaskListing.builder().id(d.getTaskListingId()).rewardAmount(new BigDecimal("1000.00")).build()));
        when(financeProperties.cancellationPenaltyOf(any())).thenReturn(new BigDecimal("500.00"));

        Map<String, Object> out = dealsService.applyConfirmedMismatchMoney(dealId);

        assertEquals(SupportIncident.MONEY_BLOCKED_HOLD, out.get("money_status"));
        assertEquals("dispute", d.getStatus());
        verify(dealRepository, never()).save(any());
    }
}
