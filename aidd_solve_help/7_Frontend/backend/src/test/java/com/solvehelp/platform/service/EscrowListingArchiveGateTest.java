package com.solvehelp.platform.service;

import com.solvehelp.platform.config.EscrowPaymentProperties;
import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.DealEscrow;
import com.solvehelp.platform.payment.EscrowProviderSelector;
import com.solvehelp.platform.payment.SberNominalAccountClient;
import com.solvehelp.platform.payment.YooKassaClient;
import com.solvehelp.platform.payment.paygine.PaygineKubyshkaClient;
import com.solvehelp.platform.repository.ChildTaskRepository;
import com.solvehelp.platform.repository.DealEscrowRepository;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.RentalListingRepository;
import com.solvehelp.platform.repository.TaskListingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EscrowListingArchiveGateTest {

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
    @Mock ChildTaskRepository childTaskRepository;
    @Mock RentalListingAvailabilityService rentalListingAvailabilityService;
    @Mock DepositChargeCommitter depositChargeCommitter;

    @InjectMocks EscrowPaymentService service;

    @Test
    void taskArchiveBlocked_byGuaranteedStatus() {
        UUID listingId = UUID.randomUUID();
        Deal d = Deal.builder().id(UUID.randomUUID()).status("guaranteed").build();
        when(dealRepository.findByTaskListingId(listingId)).thenReturn(List.of(d));

        assertTrue(service.taskListingHasOpenFinancialObligation(listingId));
        verify(dealEscrowRepository, never()).findByDealId(any());
    }

    @Test
    void taskArchiveBlocked_byAuthorizedEscrowEvenIfCancelled() {
        UUID listingId = UUID.randomUUID();
        UUID dealId = UUID.randomUUID();
        Deal d = Deal.builder().id(dealId).status("cancelled").build();
        when(dealRepository.findByTaskListingId(listingId)).thenReturn(List.of(d));
        when(dealEscrowRepository.findByDealId(dealId)).thenReturn(Optional.of(DealEscrow.builder()
                .dealId(dealId)
                .status("authorized")
                .amountRub(new BigDecimal("100.00"))
                .build()));

        assertTrue(service.taskListingHasOpenFinancialObligation(listingId));
    }

    @Test
    void taskArchiveBlocked_byLegacyListingHold() {
        UUID listingId = UUID.randomUUID();
        when(dealRepository.findByTaskListingId(listingId)).thenReturn(List.of());
        when(dealEscrowRepository.findByExternalPaymentId("wallet-listing-" + listingId))
                .thenReturn(Optional.of(DealEscrow.builder()
                        .status("held")
                        .amountRub(new BigDecimal("50.00"))
                        .build()));

        assertTrue(service.taskListingHasOpenFinancialObligation(listingId));
    }

    @Test
    void rentalArchiveBlocked_byActiveDeal() {
        UUID listingId = UUID.randomUUID();
        when(dealRepository.findByRentalListingId(listingId)).thenReturn(List.of(
                Deal.builder().id(UUID.randomUUID()).status("active").build()));
        assertTrue(service.rentalListingHasOpenFinancialObligation(listingId));
    }

    @Test
    void rentalArchiveAllowed_whenOnlyCompleted() {
        UUID listingId = UUID.randomUUID();
        UUID dealId = UUID.randomUUID();
        when(dealRepository.findByRentalListingId(listingId)).thenReturn(List.of(
                Deal.builder().id(dealId).status("completed").build()));
        when(dealEscrowRepository.findByDealId(dealId)).thenReturn(Optional.of(DealEscrow.builder()
                .dealId(dealId)
                .status("settled")
                .amountRub(new BigDecimal("100.00"))
                .settledGrossRub(new BigDecimal("100.00"))
                .refundedGrossRub(BigDecimal.ZERO)
                .build()));
        assertFalse(service.rentalListingHasOpenFinancialObligation(listingId));
    }
}
