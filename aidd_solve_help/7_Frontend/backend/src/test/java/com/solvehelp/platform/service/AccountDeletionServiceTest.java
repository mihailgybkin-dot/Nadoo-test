package com.solvehelp.platform.service;

import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AccountDeletionServiceTest {

    @Mock UserRepository userRepository;
    @Mock DealRepository dealRepository;
    @Mock WalletPayoutRequestRepository walletPayoutRequestRepository;
    @Mock RefreshTokenRepository refreshTokenRepository;
    @Mock AccountDeletionLogRepository accountDeletionLogRepository;
    @Mock PushNotificationService pushNotificationService;
    @InjectMocks AccountDeletionService accountDeletionService;

    @Test
    void validateDeletion_blocksOpenDeals() {
        UUID userId = UUID.randomUUID();
        User user = User.builder().id(userId).role("USER").accountStatus("active").build();
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(dealRepository.countOpenDealsForUser(userId)).thenReturn(2L);

        Optional<AccountDeletionService.DeletionBlocker> blocker = accountDeletionService.validateDeletion(userId);
        assertTrue(blocker.isPresent());
        assertEquals("open_deals", blocker.get().code());
    }

    @Test
    void validateDeletion_blocksFrozenFunds() {
        UUID userId = UUID.randomUUID();
        User user = User.builder()
                .id(userId)
                .role("USER")
                .accountStatus("active")
                .frozenBalanceRub(new BigDecimal("10"))
                .build();
        when(userRepository.findById(userId)).thenReturn(Optional.of(user));
        when(dealRepository.countOpenDealsForUser(userId)).thenReturn(0L);

        Optional<AccountDeletionService.DeletionBlocker> blocker = accountDeletionService.validateDeletion(userId);
        assertTrue(blocker.isPresent());
        assertEquals("frozen_funds", blocker.get().code());
    }
}
