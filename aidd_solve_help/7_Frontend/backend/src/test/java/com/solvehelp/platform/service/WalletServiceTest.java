package com.solvehelp.platform.service;

import com.solvehelp.platform.config.PlatformFinanceProperties;
import com.solvehelp.platform.domain.User;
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
}
