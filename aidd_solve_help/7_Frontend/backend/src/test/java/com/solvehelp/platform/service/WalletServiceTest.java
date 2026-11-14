package com.solvehelp.platform.service;

import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.Deal;
import com.solvehelp.platform.domain.DepositPenaltyClaim;
import com.solvehelp.platform.domain.PlatformAccount;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.DealRepository;
import com.solvehelp.platform.repository.DepositPenaltyClaimRepository;
import com.solvehelp.platform.repository.PlatformAccountRepository;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.repository.WalletLedgerEntryRepository;
import org.junit.jupiter.api.BeforeEach;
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
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WalletServiceTest {

    @Mock UserRepository userRepository;
    @Mock WalletLedgerService walletLedgerService;
    @Mock WalletLedgerEntryRepository walletLedgerEntryRepository;
    @Mock NadoMarketService nadoMarketService;
    @Mock PlatformAccountRepository platformAccountRepository;
    @Mock PlatformFinanceProperties financeProperties;
    @Mock InstantPayoutService instantPayoutService;
    @Mock DealRepository dealRepository;
    @Mock DepositPenaltyClaimRepository depositPenaltyClaimRepository;

    @InjectMocks WalletService walletService;

    private UUID userId;
    private User user;

    @BeforeEach
    void setUp() {
        userId = UUID.randomUUID();
        user = User.builder()
                .id(userId)
                .balanceRub(new BigDecimal("1000.00"))
                .frozenBalanceRub(BigDecimal.ZERO)
                .build();
    }

    @Test
    void freezeTaskEscrow_movesBalanceToFrozen() {
        when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(user));
        assertTrue(walletService.freezeTaskEscrow(userId, new BigDecimal("300"), UUID.randomUUID(), "test"));
        assertEquals(new BigDecimal("700.00"), user.getBalanceRub());
        assertEquals(new BigDecimal("300.00"), user.getFrozenBalanceRub());
        verify(walletLedgerService).record(eq(userId), any(), eq("DEBIT"), eq("TASK_ESCROW_FREEZE"), any(), isNull(), any());
    }

    @Test
    void freezeTaskEscrow_insufficientBalance_returnsFalse() {
        when(userRepository.findByIdForUpdate(userId)).thenReturn(Optional.of(user));
        assertFalse(walletService.freezeTaskEscrow(userId, new BigDecimal("1500"), UUID.randomUUID(), "test"));
        assertEquals(new BigDecimal("1000.00"), user.getBalanceRub());
    }

    @Test
    void payExecutorFromTaskEscrow_idempotentWhenAlreadyRecorded() {
        UUID dealId = UUID.randomUUID();
        when(walletLedgerEntryRepository.existsByDealIdAndCategory(dealId, "TASK_PAY_OUT")).thenReturn(true);
        assertTrue(walletService.payExecutorFromTaskEscrow(
                userId, UUID.randomUUID(), new BigDecimal("100"), dealId, UUID.randomUUID(), "c", "e"));
        verify(userRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void recordPaygineLandlordEarnWritesLedgerWithoutPayoutQueue() {
        UUID landlordId = UUID.randomUUID();
        UUID dealId = UUID.randomUUID();
        when(financeProperties.hostFeeOf(any())).thenReturn(new BigDecimal("50.00"));
        when(walletLedgerEntryRepository.existsByDealIdAndCategory(dealId, "RENTAL_EARN_RENT")).thenReturn(false);
        when(platformAccountRepository.findByIdForUpdate(PlatformAccount.PLATFORM_ACCOUNT_ID))
                .thenReturn(Optional.of(PlatformAccount.builder()
                        .id(PlatformAccount.PLATFORM_ACCOUNT_ID)
                        .balanceRub(BigDecimal.ZERO)
                        .build()));

        walletService.recordPaygineLandlordEarn(landlordId, new BigDecimal("500.00"), dealId, null, "p0", "дрель");

        verify(walletLedgerService).record(eq(landlordId), eq(new BigDecimal("450.00")), eq("CREDIT"),
                eq("RENTAL_EARN_RENT"), anyString(), eq(dealId), isNull(), isNull());
        verify(instantPayoutService, never()).payNow(any(), any(), any(), any());
    }

    @Test
    void backfillMissingDealEarningsWritesHistoricRentWithoutPlatformFee() {
        UUID landlordId = UUID.randomUUID();
        UUID dealId = UUID.randomUUID();
        Deal deal = Deal.builder()
                .id(dealId)
                .dealType("rental")
                .landlordId(landlordId)
                .firstPeriodPaidToLandlord(true)
                .escrowFirstPeriodRub(new BigDecimal("1000.00"))
                .build();
        when(dealRepository.findByLandlordId(landlordId)).thenReturn(List.of(deal));
        when(dealRepository.findByExecutorId(landlordId)).thenReturn(List.of());
        when(financeProperties.hostFeeOf(any())).thenReturn(new BigDecimal("100.00"));
        when(walletLedgerEntryRepository.existsByDealIdAndCategory(dealId, "RENTAL_EARN_RENT")).thenReturn(false);

        walletService.backfillMissingDealEarnings(landlordId);

        verify(walletLedgerService).record(eq(landlordId), eq(new BigDecimal("900.00")), eq("CREDIT"),
                eq("RENTAL_EARN_RENT"), anyString(), eq(dealId), isNull(), isNull());
        verify(walletLedgerService, never()).record(any(), any(), eq("DEBIT"), eq("SERVICE_FEE"),
                anyString(), any(), any(), any());
    }

    @Test
    void recordPaygineDepositWithholdWritesLandlordCreditWithoutPayout() {
        UUID landlordId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        UUID dealId = UUID.randomUUID();
        when(walletLedgerEntryRepository.existsByDealIdAndCategory(dealId, "RENTAL_DEPOSIT_CLAIM")).thenReturn(false);
        when(walletLedgerEntryRepository.findByDealIdOrderByCreatedAtAsc(dealId)).thenReturn(List.of());

        walletService.recordPaygineDepositWithhold(landlordId, tenantId, new BigDecimal("300.00"), dealId, null);

        verify(walletLedgerService).record(eq(landlordId), eq(new BigDecimal("300.00")), eq("CREDIT"),
                eq("RENTAL_DEPOSIT_CLAIM"), eq("Удержание из залога"), eq(dealId), isNull(), isNull());
        verify(walletLedgerService).record(eq(tenantId), eq(new BigDecimal("300.00")), eq("DEBIT"),
                eq("RENTAL_DEPOSIT_WITHHELD"), anyString(), eq(dealId), isNull(), isNull());
        verify(instantPayoutService, never()).payNow(any(), any(), any(), any());
        verify(userRepository, never()).findByIdForUpdate(any());
    }

    @Test
    void backfillMissingDealEarningsIncludesDepositWithhold() {
        UUID landlordId = UUID.randomUUID();
        UUID tenantId = UUID.randomUUID();
        UUID dealId = UUID.randomUUID();
        UUID claimId = UUID.randomUUID();
        Deal deal = Deal.builder()
                .id(dealId)
                .dealType("rental")
                .landlordId(landlordId)
                .tenantId(tenantId)
                .escrowDepositRub(new BigDecimal("1000.00"))
                .build();
        DepositPenaltyClaim claim = DepositPenaltyClaim.builder()
                .id(claimId)
                .dealId(dealId)
                .claimantUserId(landlordId)
                .respondentUserId(tenantId)
                .claimedAmountRub(new BigDecimal("300.00"))
                .approvedAmountRub(new BigDecimal("300.00"))
                .status("resolved")
                .resolvedAt(java.time.Instant.now())
                .build();
        when(dealRepository.findByLandlordId(landlordId)).thenReturn(List.of(deal));
        when(dealRepository.findByExecutorId(landlordId)).thenReturn(List.of());
        when(depositPenaltyClaimRepository.findByDealIdOrderByCreatedAtDesc(dealId)).thenReturn(List.of(claim));
        when(walletLedgerEntryRepository.existsByDealIdAndCategory(dealId, "RENTAL_DEPOSIT_CLAIM")).thenReturn(false);
        when(walletLedgerEntryRepository.existsByDealIdAndCategory(dealId, "RENTAL_DEPOSIT_RELEASE")).thenReturn(false);
        when(walletLedgerEntryRepository.findByDealIdOrderByCreatedAtAsc(dealId)).thenReturn(List.of());

        walletService.backfillMissingDealEarnings(landlordId);

        verify(walletLedgerService).record(eq(landlordId), eq(new BigDecimal("300.00")), eq("CREDIT"),
                eq("RENTAL_DEPOSIT_CLAIM"), anyString(), eq(dealId), isNull(), isNull());
        verify(walletLedgerService).record(eq(tenantId), eq(new BigDecimal("700.00")), eq("CREDIT"),
                eq("RENTAL_DEPOSIT_RELEASE"), anyString(), eq(dealId), isNull(), isNull());
    }
}
