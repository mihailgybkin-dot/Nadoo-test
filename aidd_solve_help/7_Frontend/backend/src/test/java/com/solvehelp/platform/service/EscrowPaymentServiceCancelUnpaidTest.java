package com.solvehelp.platform.service;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.DealEscrow;
import com.solvehelp.platform.payment.EscrowPaymentProvider;
import com.solvehelp.platform.payment.EscrowProviderSelector;
import com.solvehelp.platform.payment.PaygineKubyshkaEscrowProvider;
import com.solvehelp.platform.payment.SberNominalAccountClient;
import com.solvehelp.platform.payment.YooKassaClient;
import com.solvehelp.platform.payment.paygine.PaygineKubyshkaClient;
import com.solvehelp.platform.repository.DealEscrowRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.RentalListingRepository;
import com.solvehelp.platform.repository.TaskListingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EscrowPaymentServiceCancelUnpaidTest {

    @Mock EscrowProviderSelector escrowProviderSelector;
    @Mock EscrowPaymentProperties escrowProperties;
    @Mock PlatformFinanceProperties financeProperties;
    @Mock DealEscrowRepository dealEscrowRepository;
    @Mock DealRepository dealRepository;
    @Mock TaskListingRepository taskListingRepository;
    @Mock WalletService walletService;
    @Mock BeneficiaryService beneficiaryService;
    @Mock SberNominalAccountClient sberNominalAccountClient;
    @Mock YooKassaClient yooKassaClient;
    @Mock PaygineKubyshkaClient paygineKubyshkaClient;
    @Mock NotificationService notificationService;
    @Mock RentalListingRepository rentalListingRepository;
    @Mock CardPaymentsService cardPaymentsService;
    @Mock com.solvehelp.platform.repository.ChildTaskRepository childTaskRepository;
    @Mock RentalListingAvailabilityService rentalListingAvailabilityService;
    @Mock DepositChargeCommitter depositChargeCommitter;

    @InjectMocks EscrowPaymentService service;

    @Test
    void cancelUnpaidPendingEscrowReleasesListing() {
        UUID dealId = UUID.randomUUID();
        Deal deal = new Deal();
        deal.setId(dealId);
        deal.setDealType("rental");
        deal.setStatus("pending_escrow");

        DealEscrow escrow = new DealEscrow();
        escrow.setDealId(dealId);
        escrow.setStatus("pending_payment");
        escrow.setAmountRub(new BigDecimal("150.00"));
        escrow.setExternalPaymentId("449420");

        when(dealEscrowRepository.findByDealId(dealId)).thenReturn(Optional.of(escrow));
        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(escrowProperties.isPaygineProvider()).thenReturn(true);
        when(paygineKubyshkaClient.orderLooksPaid("449420")).thenReturn(false);

        assertTrue(service.cancelUnpaidPendingEscrow(deal, "Оплата не завершена"));

        ArgumentCaptor<DealEscrow> escrowCap = ArgumentCaptor.forClass(DealEscrow.class);
        verify(dealEscrowRepository).save(escrowCap.capture());
        assertEquals("refunded", escrowCap.getValue().getStatus());

        ArgumentCaptor<Deal> dealCap = ArgumentCaptor.forClass(Deal.class);
        verify(dealRepository).save(dealCap.capture());
        assertEquals("cancelled", dealCap.getValue().getStatus());
        assertEquals("cancelled", deal.getStatus());
    }

    @Test
    void cancelUnpaidPendingEscrowActivatesIfAlreadyHeld() {
        UUID dealId = UUID.randomUUID();
        Deal deal = new Deal();
        deal.setId(dealId);
        deal.setDealType("rental");
        deal.setStatus("pending_escrow");

        DealEscrow escrow = new DealEscrow();
        escrow.setDealId(dealId);
        escrow.setStatus("held");
        escrow.setAmountRub(new BigDecimal("150.00"));

        when(dealEscrowRepository.findByDealId(dealId)).thenReturn(Optional.of(escrow));
        when(dealRepository.save(any(Deal.class))).thenAnswer(inv -> inv.getArgument(0));

        assertFalse(service.cancelUnpaidPendingEscrow(deal, "Оплата не завершена"));
        assertEquals("active", deal.getStatus());
        verify(paygineKubyshkaClient, never()).orderLooksPaid(any());
    }

    @Test
    void cancelledUnpaidKeepsGuestAndHoldFees() {
        UUID dealId = UUID.randomUUID();
        Deal deal = new Deal();
        deal.setId(dealId);
        deal.setStatus("cancelled");
        deal.setGuestFeeRub(new BigDecimal("15.00"));
        deal.setHoldFeeRub(new BigDecimal("49.00"));
        deal.setTotalAmountRub(new BigDecimal("364.00"));

        DealEscrow escrow = new DealEscrow();
        escrow.setDealId(dealId);
        escrow.setAmountRub(new BigDecimal("364.00"));
        escrow.setSettledGrossRub(BigDecimal.ZERO);
        escrow.setRefundedGrossRub(BigDecimal.ZERO);

        when(dealEscrowRepository.findByDealId(dealId)).thenReturn(Optional.of(escrow));
        when(escrowProviderSelector.active()).thenReturn(mock(EscrowPaymentProvider.class));

        assertEquals(new BigDecimal("300.00"), service.tenantRefundOnCancelRub(deal, BigDecimal.ZERO));
        assertEquals(new BigDecimal("300.00"), service.paygineTenantRefundableRub(deal));
        assertEquals(new BigDecimal("64.00"), service.platformKeepOnCancelRub(deal));
    }

    @Test
    void settleCancelRefundsLivePiggyWhenKeepAlreadyCaptured() {
        UUID dealId = UUID.randomUUID();
        Deal deal = cancelledPaygineDeal(dealId);
        DealEscrow escrow = heldEscrow(dealId, new BigDecimal("5960.00"));
        PaygineKubyshkaEscrowProvider paygine = mock(PaygineKubyshkaEscrowProvider.class);

        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(escrowProviderSelector.active()).thenReturn(paygine);
        when(paygine.piggyBalanceRub(dealId)).thenReturn(Optional.of(new BigDecimal("5700.00")));
        when(dealEscrowRepository.findByDealId(dealId)).thenReturn(Optional.of(escrow));
        when(paygine.capturePlatformFee(eq(dealId), eq(new BigDecimal("260.00")), eq("cx"))).thenReturn(true);
        when(paygine.refund(eq(dealId), any(), any(),
                eq(PaygineKubyshkaEscrowProvider.uniqueKey(dealId, "rfc"))))
                .thenReturn(Optional.of(new EscrowPaymentProvider.RefundResult("op", "succeeded")));

        service.settlePaygineCancelKeepFeesAndRefund(dealId);

        // platformKeepOnCancelRub ещё видит guest+hold fee — settle делает capture + refund остатка.
        verify(paygine).capturePlatformFee(eq(dealId), eq(new BigDecimal("260.00")), eq("cx"));
        verify(paygine).refund(eq(dealId), eq(new BigDecimal("5440.00")), any(),
                eq(PaygineKubyshkaEscrowProvider.uniqueKey(dealId, "rfc")));
    }

    @Test
    void settleCancelCapturesKeepOnceThenRefundsRemainder() {
        UUID dealId = UUID.randomUUID();
        Deal deal = cancelledPaygineDeal(dealId);
        DealEscrow escrow = heldEscrow(dealId, new BigDecimal("5960.00"));
        PaygineKubyshkaEscrowProvider paygine = mock(PaygineKubyshkaEscrowProvider.class);

        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(escrowProviderSelector.active()).thenReturn(paygine);
        when(paygine.piggyBalanceRub(dealId))
                .thenReturn(Optional.of(new BigDecimal("5960.00")), Optional.of(new BigDecimal("5700.00")));
        when(paygine.capturePlatformFee(eq(dealId), eq(new BigDecimal("260.00")), eq("cx"))).thenReturn(true);
        when(dealEscrowRepository.findByDealId(dealId)).thenReturn(Optional.of(escrow));
        when(paygine.refund(eq(dealId), eq(new BigDecimal("5700.00")), any(),
                eq(PaygineKubyshkaEscrowProvider.uniqueKey(dealId, "rfc"))))
                .thenReturn(Optional.of(new EscrowPaymentProvider.RefundResult("op", "succeeded")));

        service.settlePaygineCancelKeepFeesAndRefund(dealId);

        verify(paygine).capturePlatformFee(eq(dealId), eq(new BigDecimal("260.00")), eq("cx"));
        verify(paygine).refund(eq(dealId), eq(new BigDecimal("5700.00")), any(),
                eq(PaygineKubyshkaEscrowProvider.uniqueKey(dealId, "rfc")));
    }

    @Test
    void rentalCancelBeforePayoutRefundsCoverNotOneRuble() {
        UUID dealId = UUID.randomUUID();
        Deal deal = new Deal();
        deal.setId(dealId);
        deal.setDealType("rental");
        deal.setStatus("cancelled");
        deal.setPaymentRail(RentalCardPaymentService.RAIL_PAYGINE);
        deal.setEscrowFirstPeriodRub(new BigDecimal("1.00"));
        deal.setGuestFeeRub(new BigDecimal("34.03"));
        deal.setHoldFeeRub(new BigDecimal("20.00"));
        deal.setDepositHoldStatus("pending");
        deal.setTotalAmountRub(new BigDecimal("35.03"));
        DealEscrow escrow = heldEscrow(dealId, new BigDecimal("35.03"));
        PaygineKubyshkaEscrowProvider paygine = mock(PaygineKubyshkaEscrowProvider.class);

        when(dealRepository.findById(dealId)).thenReturn(Optional.of(deal));
        when(escrowProviderSelector.active()).thenReturn(paygine);
        when(paygine.piggyBalanceRub(dealId)).thenReturn(Optional.of(new BigDecimal("35.03")));
        when(dealEscrowRepository.findByDealId(dealId)).thenReturn(Optional.of(escrow));
        when(financeProperties.guestFeeOf(any())).thenReturn(new BigDecimal("0.05"));
        when(paygine.capturePlatformFee(eq(dealId), eq(new BigDecimal("0.05")), eq("cx"))).thenReturn(true);
        when(paygine.refund(eq(dealId), eq(new BigDecimal("34.98")), any(),
                eq(PaygineKubyshkaEscrowProvider.uniqueKey(dealId, "rfc"))))
                .thenReturn(Optional.of(new EscrowPaymentProvider.RefundResult("op", "succeeded")));

        service.settlePaygineCancelKeepFeesAndRefund(dealId);

        verify(paygine).capturePlatformFee(eq(dealId), eq(new BigDecimal("0.05")), eq("cx"));
        verify(paygine).refund(eq(dealId), eq(new BigDecimal("34.98")), any(),
                eq(PaygineKubyshkaEscrowProvider.uniqueKey(dealId, "rfc")));
    }

    private static Deal cancelledPaygineDeal(UUID dealId) {
        Deal deal = new Deal();
        deal.setId(dealId);
        deal.setStatus("cancelled");
        deal.setPaymentRail(RentalCardPaymentService.RAIL_PAYGINE_SBP);
        deal.setGuestFeeRub(new BigDecimal("35.00"));
        deal.setHoldFeeRub(new BigDecimal("225.00"));
        deal.setTotalAmountRub(new BigDecimal("5960.00"));
        return deal;
    }

    private static DealEscrow heldEscrow(UUID dealId, BigDecimal amount) {
        DealEscrow escrow = new DealEscrow();
        escrow.setDealId(dealId);
        escrow.setStatus("held");
        escrow.setAmountRub(amount);
        escrow.setSettledGrossRub(BigDecimal.ZERO);
        escrow.setRefundedGrossRub(BigDecimal.ZERO);
        return escrow;
    }
}
